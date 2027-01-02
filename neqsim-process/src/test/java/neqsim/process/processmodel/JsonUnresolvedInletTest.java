package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.StreamInterface;

/**
 * A flowsheet with a missing connection must not be run as if it were complete (Colab #979).
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class JsonUnresolvedInletTest extends neqsim.NeqSimTest {
  /** Methane with two feeds of 1000 and 3000 kg/h. */
  private static final String FEEDS = "\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":20.0,"
      + "\"mixingRule\":\"classic\",\"components\":{\"methane\":1.0}},\"process\":["
      + "{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[1000,\"kg/hr\"]}},"
      + "{\"type\":\"Stream\",\"name\":\"second\",\"properties\":{\"flowRate\":[3000,\"kg/hr\"]}}";

  /**
   * Creates a definition from the two feeds and more units.
   *
   * @param rootFields fields before the fluid, each followed by a comma
   * @param units unit definitions separated by commas
   * @return JSON definition
   */
  private static String definition(String rootFields, String units) {
    return "{" + rootFields + FEEDS + "," + units + "]}";
  }

  /**
   * Checks that a run is refused with one error for each missing inlet.
   *
   * @param units unit definitions separated by commas
   * @param unitNames names of the units that must be reported, in order
   * @return the refused result
   */
  private static SimulationResult assertRefused(String units, String... unitNames) {
    SimulationResult result = ProcessSystem.fromJsonAndRun(definition("", units));
    assertTrue(result.isError(), result::toJson);
    assertNull(result.getReportJson(), "a disconnected flowsheet must not give a report");
    assertNotNull(result.getProcessSystem(), "the connected part can still be inspected");
    List<String> reported = result.getErrors().stream().map(SimulationResult.ErrorDetail::getUnit)
        .collect(Collectors.toList());
    assertEquals(List.of(unitNames), reported, result::toJson);
    assertTrue(result.getErrors().stream().allMatch(error -> "UNRESOLVED_INLET".equals(error.getCode())),
        result::toJson);
    return result;
  }

  /**
   * A misspelled source is an error for equipment with one inlet and for a stream that names an outlet.
   *
   * @param unit definition of the unit with the misspelled source
   */
  @ParameterizedTest
  @ValueSource(strings = {"{\"type\":\"Compressor\",\"name\":\"user\",\"inlet\":\"fed\"}",
      "{\"type\":\"Stream\",\"name\":\"user\",\"inlet\":\"fed\"}",
      "{\"type\":\"Separator\",\"name\":\"user\",\"inlets\":[\"fed\"]}",
      "{\"type\":\"Stream\",\"name\":\"user\",\"outletOf\":\"fed\"}"})
  void misspelledSourceIsAnError(String unit) {
    SimulationResult result = assertRefused(unit, "user");
    assertTrue(result.getErrors().get(0).getMessage().contains("'fed'"), result::toJson);
  }

  /** The units after a disconnected unit have no feed either, and each of them is named. */
  @Test
  void everyUnitOfADisconnectedBranchIsReported() {
    assertRefused("{\"type\":\"Compressor\",\"name\":\"K1\",\"inlet\":\"fed\"},"
        + "{\"type\":\"Cooler\",\"name\":\"E1\",\"inlet\":\"K1\"}", "K1", "E1");
  }

  /** A mixer without one of its feeds ran with 1000 instead of 4000 kg/h before. */
  @Test
  void mixerWithOneMissingFeedIsAnError() {
    assertRefused("{\"type\":\"Mixer\",\"name\":\"mix\",\"inlets\":[\"feed\",\"secnd\"]}", "mix");
  }

  /** The same flowsheet with the right names still runs, also when the source is defined later. */
  @Test
  void forwardReferenceIsNotAnError() {
    SimulationResult result = ProcessSystem.fromJsonAndRun(definition("",
        "{\"type\":\"Mixer\",\"name\":\"mix\",\"inlets\":[\"feed\",\"valve\"]},"
            + "{\"type\":\"ThrottlingValve\",\"name\":\"valve\",\"inlet\":\"second\","
            + "\"properties\":{\"outletPressure\":20.0}}"));
    assertTrue(result.isSuccess(), result::toJson);
    assertEquals(4000.0, mixedFlow(result), 1e-6);
  }

  /** An importer of an incomplete model can ask for the connected part, and is still told what is missing. */
  @Test
  void connectedPartRunsOnRequest() {
    String mixer = "{\"type\":\"Mixer\",\"name\":\"mix\",\"inlets\":[\"feed\",\"secnd\"]}";
    SimulationResult result = ProcessSystem.fromJsonAndRun(definition("\"allowUnresolvedInlets\":true,", mixer));
    assertTrue(result.isSuccess(), result::toJson);
    assertEquals(1000.0, mixedFlow(result), 1e-6);
    assertTrue(result.getWarnings().stream().anyMatch(text -> text.contains("secnd")), result::toJson);
  }

  /**
   * Only the value true accepts an incomplete flowsheet.
   *
   * @param value JSON value of the field
   */
  @ParameterizedTest
  @ValueSource(strings = {"false", "null", "\"yes\"", "1", "{}"})
  void otherValuesDoNotAllowMissingInlets(String value) {
    SimulationResult result = ProcessSystem.fromJsonAndRun(definition("\"allowUnresolvedInlets\":" + value + ",",
        "{\"type\":\"Compressor\",\"name\":\"user\",\"inlet\":\"fed\"}"));
    assertTrue(result.isError(), result::toJson);
  }

  /** Building without a run keeps the warnings, so that code can complete the flowsheet. */
  @Test
  void buildWithoutRunKeepsWarnings() {
    SimulationResult result = ProcessSystem
        .fromJson(definition("", "{\"type\":\"Compressor\",\"name\":\"user\",\"inlet\":\"fed\"}"));
    assertTrue(result.isSuccess(), result::toJson);
    assertTrue(result.getWarnings().stream().anyMatch(text -> text.startsWith("Unresolved inlet 'fed'")),
        result::toJson);
  }

  /** A builder that is used again does not report the missing inlets of the flowsheet before. */
  @Test
  void reusedBuilderForgetsEarlierFlowsheet() {
    JsonProcessBuilder builder = new JsonProcessBuilder();
    String mixer = "{\"type\":\"Mixer\",\"name\":\"mix\",\"inlets\":[\"feed\",\"%s\"]}";
    assertTrue(builder.build(definition("\"autoRun\":true,", String.format(mixer, "secnd"))).isError());
    SimulationResult second = builder.build(definition("\"autoRun\":true,", String.format(mixer, "second")));
    assertTrue(second.isSuccess(), second::toJson);
    assertFalse(second.hasWarnings(), second::toJson);
  }

  /**
   * Reads the total flow of the mixer.
   *
   * @param result solved process
   * @return mixed flow in kg/h
   */
  private static double mixedFlow(SimulationResult result) {
    StreamInterface mixed = result.getProcessSystem().getUnit("mix").getOutletStreams().get(0);
    return mixed.getFlowRate("kg/hr");
  }
}

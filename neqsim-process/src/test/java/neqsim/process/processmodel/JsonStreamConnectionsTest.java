package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.EquipmentFactory;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.absorber.SimpleAmineAbsorber;
import neqsim.process.equipment.absorber.SimpleAmineRegenerator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests that a process JSON never loses a feed and never reads another outlet than the one that was asked for.
 *
 * @author NeqSim
 * @version 1.0
 */
class JsonStreamConnectionsTest {
  /** Sour and lean streams of the amine cases. The lean fluid has its own composition. */
  private static final String AMINE_FEEDS = "{\"type\":\"Stream\",\"name\":\"sour\","
      + "\"properties\":{\"flowRate\":[100000,\"kg/hr\"]}},"
      + "{\"type\":\"Stream\",\"name\":\"lean\",\"fluidRef\":\"amine\","
      + "\"properties\":{\"flowRate\":[250000,\"kg/hr\"]}}";

  /** Feeds "gas A" (100 t/h) and "gas B" (50 t/h). */
  private static final String FEEDS = "{\"type\":\"Stream\",\"name\":\"gas A\","
      + "\"properties\":{\"flowRate\":[100000,\"kg/hr\"]}},"
      + "{\"type\":\"Stream\",\"name\":\"gas B\",\"properties\":{\"flowRate\":[50000,\"kg/hr\"]}}";

  /** Separator and membrane fed with gas A. */
  private static final String SEPARATION = "{\"type\":\"Separator\",\"name\":\"sep\",\"inlet\":\"gas A\"},"
      + "{\"type\":\"MembraneSeparator\",\"name\":\"mem\",\"inlet\":\"gas B\","
      + "\"properties\":{\"defaultPermeateFraction\":0.1}}";

  /**
   * Builds and runs a flowsheet with a two-phase feed fluid.
   *
   * @param units comma-separated unit definitions
   * @return build and run result
   */
  private static SimulationResult run(String units) {
    return new JsonProcessBuilder().build("{\"autoRun\":true,\"fluid\":{\"model\":\"SRK\",\"temperature\":313.15,"
        + "\"pressure\":60.0,\"components\":{\"methane\":0.85,\"CO2\":0.05,\"n-heptane\":0.10}},\"process\":[" + units
        + "]}");
  }

  /**
   * Builds and runs a flowsheet with sour gas and lean MDEA.
   *
   * @param units comma-separated unit definitions after the feeds
   * @return build and run result
   */
  private static SimulationResult runAmine(String units) {
    return new JsonProcessBuilder().build("{\"autoRun\":true,\"fluid\":{\"model\":\"SRK\",\"temperature\":313.15,"
        + "\"pressure\":60.0,\"components\":{\"methane\":0.94,\"CO2\":0.06}},\"fluids\":{\"amine\":{\"model\":\"SRK\","
        + "\"temperature\":318.15,\"pressure\":60.0,\"components\":{\"CO2\":0.0013133,\"water\":0.86867,"
        + "\"MDEA\":0.13133}}},\"process\":[" + AMINE_FEEDS + "," + units + "]}");
  }

  /**
   * Gets the feed rate of a unit in a finished run.
   *
   * @param result run result
   * @param unit unit name
   * @return total feed in t/h
   */
  private static double feed(SimulationResult result, String unit) {
    assertTrue(result.isSuccess(), result::toJson);
    return result.getProcessSystem().getUnit(unit).getInletStreams().stream()
        .mapToDouble(stream -> stream.getFlowRate("kg/hr")).sum() / 1000.0;
  }

  /**
   * Checks the only error of a failed build.
   *
   * @param code expected error code
   * @param result build result
   * @return the error
   */
  private static SimulationResult.ErrorDetail onlyError(String code, SimulationResult result) {
    assertTrue(result.isError(), result::toJson);
    assertEquals(1, result.getErrors().size(), result::toJson);
    assertEquals(code, result.getErrors().get(0).getCode());
    return result.getErrors().get(0);
  }

  @ParameterizedTest
  @ValueSource(strings = {"Cooler", "Heater", "Compressor", "Expander", "ThrottlingValve", "Pump", "PipeBeggsAndBrills",
      "Splitter", "MembraneSeparator", "Stream"})
  void twoFeedsToUnitWithOneInletAreRefused(String type) {
    SimulationResult.ErrorDetail error = onlyError("TOO_MANY_INLETS",
        run(FEEDS + ",{\"type\":\"" + type + "\",\"name\":\"unit\",\"inlets\":[\"gas A\",\"gas B\"]}"));

    assertEquals("unit", error.getUnit());
    assertTrue(error.getMessage().contains("gas A, gas B"), error.getMessage());
    assertTrue(error.getRemediation().contains("Mixer"), error.getRemediation());
  }

  @ParameterizedTest
  @ValueSource(strings = {"Separator", "ThreePhaseSeparator", "GasScrubber", "Tank", "Mixer", "Manifold"})
  void unitsThatCollectFeedsKeepBoth(String type) {
    SimulationResult result = run(
        FEEDS + ",{\"type\":\"" + type + "\",\"name\":\"unit\",\"inlets\":[\"gas A\",\"gas B\"]}");

    assertEquals(150.0, feed(result, "unit"), 1e-6);
  }

  @Test
  void oneFeedInTheInletsArrayIsAccepted() {
    SimulationResult result = run(FEEDS + ",{\"type\":\"Cooler\",\"name\":\"unit\",\"inlets\":[\"gas B\"],"
        + "\"properties\":{\"outTemperature\":[30,\"C\"]}}");

    assertEquals(50.0, feed(result, "unit"), 1e-6);
  }

  @ParameterizedTest
  @ValueSource(strings = {"sep.oilOut", "sep.waterOut", "sep.condensate", "sep.bottoms", "sep.liquid_out", "sep.split0",
      "sep.hx0", "sep.", "mem.gasOut", "gas A.gasOut"})
  void unknownPortIsRefused(String port) {
    SimulationResult.ErrorDetail error = onlyError("UNKNOWN_OUTLET_PORT",
        run(FEEDS + "," + SEPARATION + ",{\"type\":\"Mixer\",\"name\":\"user\",\"inlets\":[\"" + port + "\"]}"));

    assertEquals("user", error.getUnit());
    assertTrue(error.getMessage().contains("'" + port + "'"), error.getMessage());
  }

  @Test
  void unknownPortErrorListsThePortsOfTheUnit() {
    SimulationResult result = run(
        FEEDS + "," + SEPARATION + ",{\"type\":\"Mixer\",\"name\":\"user\",\"inlets\":[\"sep.oilOut\",\"mem.gas\"]}");

    assertEquals(2, result.getErrors().size(), result::toJson);
    assertEquals("Use one of: sep.gasOut, sep.liquidOut", result.getErrors().get(0).getRemediation());
    assertEquals("Use one of: mem.permeate, mem.retentate", result.getErrors().get(1).getRemediation());
  }

  @Tag("slow")
  @ParameterizedTest
  @CsvSource({"sep,0", "sep.outlet,0", "sep.out,0", "sep.outStream,0", "sep.gas,0", "sep.gasOut,0", "sep.GASOUT,0",
      "sep.gasOutStream,0", "sep.outlet0,0", "sep.liquid,1", "sep.liquidOut,1", "sep.liquidOutStream,1",
      "sep.outlet1,1", "mem,0", "mem.permeate,0", "mem.permeateOut,0", "mem.retentate,1", "mem.outlet1,1"})
  void knownPortGivesItsOwnOutlet(String port, int outlet) {
    SimulationResult result = run(FEEDS + "," + SEPARATION + ",{\"type\":\"Cooler\",\"name\":\"user\",\"inlet\":\""
        + port + "\",\"properties\":{\"outTemperature\":[30,\"C\"]}}");

    ProcessEquipmentInterface source = result.getProcessSystem().getUnit(port.split("\\.")[0]);
    assertEquals(source.getOutletStreams().get(outlet).getFlowRate("kg/hr") / 1000.0, feed(result, "user"), 1e-9);
  }

  @Test
  void numberBeyondTheLastOutletIsNotConnected() {
    for (String port : Arrays.asList("sep.outlet2", "sep.outlet99999999999")) {
      SimulationResult result = run(
          FEEDS + "," + SEPARATION + ",{\"type\":\"Mixer\",\"name\":\"user\",\"inlets\":[\"" + port + "\"]}");

      assertNull(result.getProcessSystem().getUnit("user"), port);
      assertTrue(result.getWarnings().stream().anyMatch(text -> text.startsWith("Unresolved inlet '" + port)),
          result::toJson);
    }
  }

  @Test
  void amineAbsorberGivesTheSameStreamsAsTheJavaClass() {
    SimulationResult result = runAmine(
        "{\"type\":\"SimpleAmineAbsorber\",\"name\":\"abs\",\"inlets\":[\"sour\",\"lean\"],"
            + "\"properties\":{\"CO2RemovalEfficiency\":0.8}},"
            + "{\"type\":\"Mixer\",\"name\":\"sweet\",\"inlets\":[\"abs.gasOut\"]},"
            + "{\"type\":\"SimpleAmineRegenerator\",\"name\":\"reg\",\"inlet\":\"abs.richAmine\"},"
            + "{\"type\":\"Mixer\",\"name\":\"regenerated\",\"inlets\":[\"reg.leanAmine\"]},"
            + "{\"type\":\"Mixer\",\"name\":\"acid\",\"inlets\":[\"reg.acidGasOut\"]}");
    SimpleAmineAbsorber expected = new SimpleAmineAbsorber("abs");
    expected.setSourGasInStream(stream(100000.0, 313.15, "methane", 0.94, "CO2", 0.06));
    expected.setLeanAmineInStream(stream(250000.0, 318.15, "CO2", 0.0013133, "water", 0.86867, "MDEA", 0.13133));
    expected.setCO2RemovalEfficiency(0.8);
    expected.run();
    SimpleAmineRegenerator regenerator = new SimpleAmineRegenerator("reg", expected.getRichAmineOutStream());
    regenerator.run();

    assertEquals(expected.getSweetGasOutStream().getFlowRate("kg/hr") / 1000.0, feed(result, "sweet"), 1e-6);
    assertEquals(expected.getRichAmineOutStream().getFlowRate("kg/hr") / 1000.0, feed(result, "reg"), 1e-6);
    assertEquals(regenerator.getLeanAmineOutStream().getFlowRate("kg/hr") / 1000.0, feed(result, "regenerated"), 1e-6);
    assertEquals(regenerator.getAcidGasOutStream().getFlowRate("kg/hr") / 1000.0, feed(result, "acid"), 1e-6);
    assertEquals(350.0, feed(result, "sweet") + feed(result, "reg"), 1e-3);
    assertTrue(feed(result, "sweet") < 90.0, "CO2 must be removed");
  }

  @ParameterizedTest
  @ValueSource(strings = {"\"inlet\":\"sour\"", "\"inlets\":[\"sour\"]", "\"inlets\":[\"sour\",\"lean\",\"sour\"]"})
  void absorberNeedsGasAndSolvent(String feeds) {
    for (String type : Arrays.asList("SimpleAmineAbsorber", "SimpleTEGAbsorber")) {
      onlyError("INVALID_ABSORBER_INLETS", runAmine("{\"type\":\"" + type + "\",\"name\":\"abs\"," + feeds + "}"));
    }
  }

  @Test
  void exportKeepsAllFeedsAndNamedOutlets() {
    SimulationResult first = run(FEEDS + ",{\"type\":\"Separator\",\"name\":\"sep\",\"inlets\":[\"gas A\",\"gas B\"]},"
        + "{\"type\":\"MembraneSeparator\",\"name\":\"mem\",\"inlet\":\"sep.gasOut\","
        + "\"properties\":{\"defaultPermeateFraction\":0.1}},"
        + "{\"type\":\"Mixer\",\"name\":\"user\",\"inlets\":[\"mem.retentate\"]}");
    JsonObject export = JsonParser.parseString(new JsonProcessExporter().toJson(first.getProcessSystem()))
        .getAsJsonObject();

    assertEquals(2, unit(export, "sep").getAsJsonArray("inlets").size());
    assertEquals("mem.retentate", unit(export, "user").getAsJsonArray("inlets").get(0).getAsString());
  }

  @Test
  void exportedAmineAbsorberRunsAgainWithTheSameResult() {
    SimulationResult first = runAmine(
        "{\"type\":\"SimpleAmineAbsorber\",\"name\":\"abs\",\"inlets\":[\"sour\",\"lean\"],"
            + "\"properties\":{\"CO2RemovalEfficiency\":0.8}},"
            + "{\"type\":\"SimpleAmineRegenerator\",\"name\":\"reg\",\"inlet\":\"abs.liquidOut\","
            + "\"properties\":{\"regenerationEfficiency\":0.7}},"
            + "{\"type\":\"Mixer\",\"name\":\"acid\",\"inlets\":[\"reg.acidGas\"]}");
    SimulationResult second = ProcessSystem.fromJsonAndRun(new JsonProcessExporter().toJson(first.getProcessSystem()));

    assertEquals(feed(first, "reg"), feed(second, "reg"), 1e-3);
    assertEquals(feed(first, "acid"), feed(second, "acid"), 1e-3);
  }

  @Test
  void definitionIsCheckedWithoutBuildingIt() {
    JsonArray process = JsonParser.parseString("[" + FEEDS + "," + SEPARATION + ",7,{\"type\":\"NoSuchType\","
        + "\"inlets\":[\"gas A\",\"gas B\"]},{\"type\":\"Cooler\",\"inlets\":[\"gas A\",\"gas B\"]},"
        + "{\"type\":\"Cooler\",\"name\":\"oil\",\"inlet\":\"sep.oilOut\"},"
        + "{\"type\":\"Stream\",\"name\":\"product\",\"outletOf\":\"sep.water\"},"
        + "{\"type\":\"Cooler\",\"name\":\"open\",\"inlet\":\"missing.port\"}]").getAsJsonArray();

    List<SimulationResult.ErrorDetail> problems = JsonStreamConnections.check(process);

    assertEquals(3, problems.size());
    assertEquals("TOO_MANY_INLETS", problems.get(0).getCode());
    assertEquals("Cooler_7", problems.get(0).getUnit());
    assertEquals("oil", problems.get(1).getUnit());
    assertEquals("product", problems.get(2).getUnit());
  }

  @Test
  void unusedFeedIsFound() {
    String definition = "{\"process\":[" + FEEDS + ",{\"type\":\"Separator\",\"name\":\"sep\",\"inlet\":\"gas A\"}%s]}";
    JsonObject unused = JsonParser.parseString(String.format(definition, "")).getAsJsonObject();
    JsonObject used = JsonParser
        .parseString(String.format(definition, ",{\"type\":\"Heater\",\"inlet\":\"gas B.outlet\"}")).getAsJsonObject();
    JsonObject streamsOnly = JsonParser.parseString("{\"process\":[" + FEEDS + "]}").getAsJsonObject();

    assertEquals(Collections.singletonList("gas B"),
        JsonStreamConnections.findUnusedFeeds(unused.getAsJsonArray("process"), unused));
    assertTrue(JsonStreamConnections.findUnusedFeeds(used.getAsJsonArray("process"), used).isEmpty());
    assertTrue(JsonStreamConnections.findUnusedFeeds(streamsOnly.getAsJsonArray("process"), streamsOnly).isEmpty());
  }

  /** Every type the factory can make either keeps both feeds or gives a message. */
  @Test
  void noEquipmentTypeLosesAFeedSilently() {
    int connected = 0;
    int refused = 0;
    List<String> lost = new ArrayList<>();
    for (String type : EquipmentFactory.getConstructibleEquipmentTypes()) {
      SimulationResult result = new JsonProcessBuilder().build("{\"fluid\":{\"model\":\"SRK\",\"temperature\":313.15,"
          + "\"pressure\":60.0,\"components\":{\"methane\":1.0}},\"process\":[" + FEEDS + ",{\"type\":\"" + type
          + "\",\"name\":\"unit\",\"inlets\":[\"gas A\",\"gas B\"]}]}");
      if (result.isError() || result.getWarnings().stream().anyMatch(text -> text.contains("unit"))) {
        refused++;
        continue;
      }
      ProcessEquipmentInterface unit = result.getProcessSystem().getUnit("unit");
      if (unit.getInletStreams().size() == 2) {
        connected++;
      } else {
        lost.add(type);
      }
    }
    // The LNG exchanger holds its feeds in a waiting list and shows them only after the run.
    assertEquals(Collections.singletonList("LNGHeatExchanger"), lost);
    assertTrue(connected > 20 && refused > 20, connected + " connected, " + refused + " refused");
  }

  /**
   * Finds a unit in an exported definition.
   *
   * @param export exported process
   * @param name unit name
   * @return unit definition
   */
  private static JsonObject unit(JsonObject export, String name) {
    for (com.google.gson.JsonElement element : export.getAsJsonArray("process")) {
      if (name.equals(element.getAsJsonObject().get("name").getAsString())) {
        return element.getAsJsonObject();
      }
    }
    throw new AssertionError("No unit " + name);
  }

  /**
   * Creates a solved SRK stream at 60 bara.
   *
   * @param flow flow in kg/h
   * @param temperature temperature in K
   * @param composition component names and mole fractions in turn
   * @return the stream
   */
  private static StreamInterface stream(double flow, double temperature, Object... composition) {
    SystemInterface fluid = new SystemSrkEos(temperature, 60.0);
    for (int i = 0; i < composition.length; i += 2) {
      fluid.addComponent((String) composition[i], (Double) composition[i + 1]);
    }
    fluid.setMixingRule("classic");
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(flow, "kg/hr");
    stream.run();
    assertNotNull(stream.getThermoSystem());
    assertFalse(Double.isNaN(stream.getFlowRate("kg/hr")));
    return stream;
  }
}

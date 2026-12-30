package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.electrolyzer.Electrolyzer;
import neqsim.process.equipment.stream.StreamInterface;

/**
 * Regression for the water electrolyzer's material topology in process JSON (Colab #979).
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class JsonElectrolyzerConnectionsTest extends neqsim.NeqSimTest {
  /** The 5 MW PEM example with a water-demand inlet. */
  private static final String DEFINITION = "{\"fluid\":{\"model\":\"SRK\",\"components\":{\"water\":1},"
      + "\"temperature\":298.15,\"pressure\":10,\"mixingRule\":\"classic\"},\"process\":["
      + "{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[1000,\"kg/hr\"]}},"
      + "{\"type\":\"Electrolyzer\",\"name\":\"PEM unit\",\"inlet\":\"feed\",\"properties\":"
      + "{\"technology\":\"PEM\",\"availablePower\":5000000,\"stackActiveArea\":1388888.8888888889}},";

  /**
   * Both physically distinct products must be connected at the solved state, including conventional aliases.
   *
   * @param port hydrogen product reference
   */
  @ParameterizedTest
  @ValueSource(strings = {"PEM unit.hydrogen", "PEM unit.hydrogenOut", "PEM unit.hydrogenOutStream", "PEM unit",
      "PEM unit.outlet0"})
  void connectsHydrogenAndOxygen(String port) {
    SimulationResult result = ProcessSystem
        .fromJsonAndRun(DEFINITION + "{\"type\":\"Stream\",\"name\":\"hydrogen out\",\"inlet\":\"" + port + "\"},"
            + "{\"type\":\"Stream\",\"name\":\"oxygen out\",\"inlet\":\"PEM unit.oxygen\"}]}");
    assertTrue(result.isSuccess(), result::toJson);
    assertFalse(result.getWarnings().stream().anyMatch(warning -> warning.contains("Unresolved inlet")),
        result::toJson);
    ProcessSystem process = result.getProcessSystem();
    Electrolyzer stack = (Electrolyzer) process.getUnit("PEM unit");
    StreamInterface h2 = (StreamInterface) process.getUnit("hydrogen out");
    StreamInterface o2 = (StreamInterface) process.getUnit("oxygen out");
    assertNotNull(h2);
    assertNotNull(o2);
    assertSame(process.getUnit("feed"), stack.getInletStreams().get(0));
    assertSame(stack.getHydrogenOutStream(), stack.getOutletStreams().get(0));
    assertSame(stack.getOxygenOutStream(), stack.getOutletStreams().get(1));
    assertEquals(5000.0, stack.getStackPower() / 1000.0, 1e-6);
    assertEquals(67.9067, h2.getFlowRate("kg/hr"), 0.001);
    assertEquals(538.9252, o2.getFlowRate("kg/hr"), 0.001);
    assertEquals(h2.getFlowRate("mole/sec"), 2.0 * o2.getFlowRate("mole/sec"), 1e-8);
    assertEquals(h2.getFlowRate("mole/sec"), stack.getInletStreams().get(0).getFlowRate("mole/sec"), 1e-8);
  }

  /** Native stream lists are empty before wiring, with no synthetic stream or null member. */
  @Test
  void unwiredStackHasNoMaterialPorts() {
    Electrolyzer stack = new Electrolyzer("PEM unit");
    assertTrue(stack.getInletStreams().isEmpty());
    assertTrue(stack.getOutletStreams().isEmpty());
  }

  /** An unknown named port must not silently substitute either product. */
  @Test
  void unknownNamedProductFails() {
    SimulationResult result = ProcessSystem
        .fromJsonAndRun(DEFINITION + "{\"type\":\"Stream\",\"name\":\"product\",\"inlet\":\"PEM unit.methane\"}]}");
    assertFalse(result.isSuccess(), result::toJson);
    assertTrue(result.getErrors().stream().anyMatch(error -> "UNKNOWN_OUTLET_PORT".equals(error.getCode())),
        result::toJson);
  }
}

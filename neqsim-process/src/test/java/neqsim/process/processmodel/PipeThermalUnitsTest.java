package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;

/**
 * Checks thermal boundaries through the public process JSON entry point.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class PipeThermalUnitsTest {
  /** Unit pairs reproduce scalar cooling and increasing U lowers the outlet temperature. */
  @Test
  void appliesThermalUnits() {
    double scalar = outlet("277.15", "3");
    assertEquals(scalar, outlet("[4,\"C\"]", "[3,\"W/m2K\"]"), 1e-6);
    assertTrue(outlet("[277.15,\"K\"]", "[50,\"W/m2K\"]") < scalar - 1.0);
  }

  /**
   * Run a hot methane line.
   *
   * @param ambient JSON temperature
   * @param coefficient JSON overall heat transfer coefficient
   * @return outlet temperature in kelvin
   */
  private double outlet(String ambient, String coefficient) {
    SimulationResult result = simulate(ambient, coefficient);
    PipeBeggsAndBrills pipe = (PipeBeggsAndBrills) result.getProcessSystem().getUnit("pipe");
    assertEquals(277.15, pipe.getConstantSurfaceTemperature(), 1e-9);
    return pipe.getOutletStream().getTemperature("K");
  }

  /** Unsupported thermal units and outlet specifications must reach the caller. */
  @Test
  void warnsOnUnsupportedSettings() {
    SimulationResult result = simulate("[4,'C']", "[3,'unknown'],'outTemperature':[4,'C']");
    assertTrue(result.getWarnings().stream().anyMatch(message -> message.contains("heatTransferCoefficient")));
    assertTrue(result.getWarnings().stream().anyMatch(message -> message.contains("outTemperature")));
  }

  /**
   * Run a JSON flowline.
   *
   * @param ambient JSON temperature
   * @param coefficient coefficient and optional extra properties
   * @return simulation with warnings
   */
  private SimulationResult simulate(String ambient, String coefficient) {
    String json = "{'fluid':{'model':'SRK','components':{'methane':1.0}},'process':["
        + "{'type':'Stream','name':'feed','properties':{'temperature':[80,'C'],'pressure':[60,'bara'],"
        + "'flowRate':[20000,'kg/hr']}},{'type':'PipeBeggsAndBrills','name':'pipe','inlet':'feed',"
        + "'properties':{'length':5000,'diameter':0.3,'numberOfIncrements':10,'heatTransferMode':'SPECIFIED_U',"
        + "'ambientTemperature':" + ambient + ",'heatTransferCoefficient':" + coefficient + "}}]}";
    SimulationResult result = ProcessSystem.fromJsonAndRun(json.replace('\'', '"'));
    assertTrue(result.isSuccess(), result::toJson);
    return result;
  }
}

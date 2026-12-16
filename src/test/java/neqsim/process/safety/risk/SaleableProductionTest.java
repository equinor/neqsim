package neqsim.process.safety.risk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Collections;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.optimizer.DegradedOperationOptimizer;
import neqsim.process.util.optimizer.DegradedOperationResult;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks saleable throughput and outage accounting for the compressor trip in NeqSim-Colab #465.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class SaleableProductionTest {
  private static final String COMPRESSOR = "Export Compressor";
  private OperationalRiskSimulator simulator;
  private DegradedOperationOptimizer optimizer;

  /** Build an export path whose gas still flows at 55 bara when the 120 bara compressor trips. */
  @BeforeEach
  void setUp() {
    SystemSrkEos fluid = new SystemSrkEos(308.15, 55.0);
    fluid.addComponent("methane", 0.86);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.035);
    fluid.addComponent("n-butane", 0.015);
    fluid.addComponent("CO2", 0.01);
    fluid.setMixingRule("classic");
    ProcessSystem process = new ProcessSystem();
    Stream feed = new Stream("Well Feed", fluid);
    feed.setFlowRate(100000.0, "kg/hr");
    process.add(feed);
    Separator separator = new Separator("Inlet Separator", feed);
    process.add(separator);
    Compressor compressor = new Compressor(COMPRESSOR, separator.getGasOutStream());
    compressor.setOutletPressure(120.0, "bara");
    process.add(compressor);
    process.add(new Stream("Export Gas", compressor.getOutletStream()));
    process.run();
    simulator = new OperationalRiskSimulator(process).setFeedStreamName("Well Feed").setProductStreamName("Export Gas");
    simulator.setRandomSeed(42);
    simulator.addEquipmentMtbf(COMPRESSOR, 25000.0, 72.0);
    optimizer = new DegradedOperationOptimizer(process, "Well Feed", "Export Gas");
  }

  /** Unresolved nominal throughput must not be credited automatically or exceed the simulation horizon. */
  @Test
  void unresolvedOutageDoesNotEarnFullCredit() {
    OperationalRiskResult result = simulator.runSimulation(1000, 365);
    assertTrue(result.getMeanAvailability() < 100.0);
    assertTrue(result.getProductionEfficiency() < 100.0);
    assertTrue(result.getMaxProduction() <= result.getMaxPossibleProduction());
    assertEquals(Collections.singletonList(COMPRESSOR), result.getUnresolvedEquipment());
    assertTrue(result.toJson().contains("unresolvedEquipment"));
    assertFalse(optimizer.optimizeWithEquipmentDown(COMPRESSOR).isConverged());
  }

  /** Pressure limits apply to every search point and a changed threshold invalidates the previous case. */
  @Test
  void pressureControlsWhichGasCanBeSold() {
    simulator.setMinimumProductPressure(100.0, "bara");
    optimizer.setMinimumProductPressure(10000.0, "kPa");
    OperationalRiskResult result = simulator.runSimulation(1000, 365);
    assertTrue(result.getUnresolvedEquipment().isEmpty());
    assertEquals(result.getMeanAvailability(), result.getProductionEfficiency(), 1e-9);
    assertEquals(result.getMaxPossibleProduction() - result.getMeanDowntimeHours() * result.getBaselineProductionRate(),
        result.getMeanProduction(), 1e-4);
    DegradedOperationResult outage = optimizer.optimizeWithEquipmentDown(COMPRESSOR);
    assertTrue(outage.isConverged());
    assertEquals(0.0, outage.getOptimalProduction());
    assertEquals(0.0, outage.getCapacityFactor());
    assertEquals(0.0,
        optimizer.optimizeWithMultipleFailures(Collections.singletonList(COMPRESSOR)).getCapacityFactor());

    // A contract exactly at the bypass pressure accepts the same physical flow.
    optimizer.setMinimumProductPressure(55.0, "bara");
    simulator.setMinimumProductPressure(55.0, "bara");
    assertEquals(1.0, optimizer.optimizeWithEquipmentDown(COMPRESSOR).getCapacityFactor(), 1e-9);
    OperationalRiskResult bypass = simulator.runSimulation(1000, 365);
    assertEquals(result.getMeanAvailability(), bypass.getMeanAvailability());
    assertEquals(100.0, bypass.getProductionEfficiency(), 1e-9);
    assertTrue(bypass.getMaxProduction() <= bypass.getMaxPossibleProduction());
  }

  /** Repairs longer than the entire observation period overlap from the first failure onward. */
  @Test
  void countsOverlappingRepairsOnceAndStopsAtHorizon() {
    simulator.addEquipmentMtbf(COMPRESSOR, 1.0, 72.0);
    simulator.setMinimumProductPressure(100.0, "bara");
    OperationalRiskResult result = simulator.runSimulation(1, 1);
    double firstFailure = -Math.log(1.0 - new java.util.Random(42).nextDouble());
    assertTrue(result.getMeanFailureCount() > 1);
    assertEquals(24.0 - firstFailure, result.getMeanDowntimeHours(), 1e-10);
    assertEquals(firstFailure * result.getBaselineProductionRate(), result.getMeanProduction(), 1e-6);
    assertEquals(100.0 * firstFailure / 24.0, result.getProductionEfficiency(), 1e-10);
  }

  /** Off-specification baselines cannot establish a reference for saleable production. */
  @Test
  void rejectsInvalidPressureAndOffSpecBaseline() {
    assertThrows(IllegalArgumentException.class, () -> simulator.setMinimumProductPressure(Double.NaN, "bara"));
    assertThrows(IllegalArgumentException.class, () -> optimizer.setMinimumProductPressure(0.0, "bara"));
    simulator.setMinimumProductPressure(130.0, "bara");
    assertThrows(IllegalStateException.class, () -> simulator.runSimulation(1, 1));
    optimizer.setMinimumProductPressure(130.0, "bara");
    assertFalse(optimizer.optimizeWithEquipmentDown(COMPRESSOR).isConverged());
  }
}

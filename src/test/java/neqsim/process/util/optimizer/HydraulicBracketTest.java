package neqsim.process.util.optimizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonParser;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.optimizer.FlowRateOptimizationResult.Status;
import neqsim.thermo.system.SystemSrkEos;

/** Pipeline pressure-domain regressions for Colab issue 809. */
class HydraulicBracketTest {
  private ProcessSystem line() {
    SystemSrkEos gas = new SystemSrkEos(303.15, 100.0);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.07);
    gas.addComponent("propane", 0.03);
    gas.setMixingRule("classic");
    Stream feed = new Stream("in", gas);
    feed.setFlowRate(5.0e6, "Sm3/day");
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipe", feed);
    pipe.setLength(30000.0);
    pipe.setElevation(100.0);
    pipe.setDiameter(0.35);
    pipe.setPipeWallRoughness(3.0e-5);
    pipe.setNumberOfIncrements(20);
    ProcessSystem system = new ProcessSystem();
    system.add(feed);
    system.add(pipe);
    system.add(new Stream("out", pipe.getOutletStream()));
    system.run();
    return system;
  }

  @Test
  void defaultBoundsRecoverFlowAndRespectImpossibleTarget() {
    ProcessSystem system = line();
    Stream feed = (Stream) system.getUnit("in");
    double kgPerHour = feed.getFlowRate("kg/hr");
    FlowRateOptimizer optimizer = new FlowRateOptimizer(system, "in", "out");
    FlowRateOptimizationResult result = optimizer.findFlowRate(100.0, 70.0, "bara");
    assertEquals(Status.OPTIMAL, result.getStatus(), result.getInfeasibilityReason());
    assertEquals(7.12, result.getFlowRate() / kgPerHour * 5.0, 0.01);
    ProcessSystem replay = line();
    ((Stream) replay.getUnit("in")).setFlowRate(result.getFlowRate(), "kg/hr");
    replay.run();
    assertEquals(70.0, ((Stream) replay.getUnit("out")).getPressure("bara"), 0.01);
    assertEquals(Status.INFEASIBLE_PRESSURE, optimizer.findFlowRate(100.0, 110.0, "bara").getStatus());
  }

  @Test
  void liftTableRetainsOnlyVelocityLimitedHole() {
    ProcessSystem system = line();
    double kgPerHour = ((Stream) system.getUnit("in")).getFlowRate("kg/hr");
    LiftCurveGenerator generator = new LiftCurveGenerator(system, "in", "out");
    LiftCurveTable table = generator.generateTable(new double[] {0.3 * kgPerHour, kgPerHour, 1.5 * kgPerHour},
        new double[] {40.0, 70.0, 100.0}, "bara", "kg/hr");
    assertEquals(65.1, table.getBHP(1, 0), 0.1);
    assertEquals(102.6, table.getBHP(2, 1), 0.1);
    assertEquals(8, table.countFeasiblePoints());
    assertTrue(Double.isNaN(table.getBHP(2, 0)));
    String reason = table.getInfeasibilityReason(2, 0);
    assertTrue(reason.contains("INFEASIBLE_CONSTRAINT"), reason);
    assertTrue(table.toDiagnosticTable().contains(reason));
    assertEquals(reason, JsonParser.parseString(table.toJson()).getAsJsonObject().getAsJsonArray("infeasibilityReasons")
        .get(2).getAsJsonArray().get(0).getAsString());
    for (int i = 0; i < 3; i++) {
      for (int j = 0; j < 3; j++) {
        if (i > 0 && !(i == 2 && j == 0)) {
          assertTrue(table.getBHP(i, j) > table.getBHP(i - 1, j));
        }
        if (j > 0 && !(i == 2 && j == 1)) {
          assertTrue(table.getBHP(i, j) > table.getBHP(i, j - 1));
        }
      }
    }
  }

  @Test
  void exhaustedBudgetAndInvalidModelCannotBecomeFeasiblePoints() {
    ProcessSystem system = line();
    FlowRateOptimizer optimizer = new FlowRateOptimizer(system, "in", "out");
    optimizer.setMaxIterations(1);
    assertEquals(Status.NOT_CONVERGED, optimizer.findInletPressure(150000.0, "kg/hr", 40.0, "bara").getStatus());
    assertEquals(Status.NOT_CONVERGED, optimizer.findFlowRate(100.0, 70.0, "bara").getStatus());
    LiftCurveGenerator invalid = new LiftCurveGenerator(system, "missing", "out");
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> invalid.generateTable(new double[] {100.0}, new double[] {50.0}, "bara", "kg/hr"));
    assertTrue(error.getMessage().contains("Inlet stream not found"));
  }

  @Test
  void wrappedSetupErrorIsNotAHydraulicTrial() {
    ProcessSystem system = new ProcessSystem() {
      private static final long serialVersionUID = 1L;

      @Override
      public void run(UUID id) {
        throw new IllegalStateException("Failed to run unit operation pipe",
            new IllegalArgumentException("Missing mixing rule"));
      }
    };
    system.add(line().getUnit("in"));
    FlowRateOptimizer optimizer = new FlowRateOptimizer(system, "in", "in");
    FlowRateOptimizationResult result = optimizer.findFlowRate(100.0, 70.0, "bara");
    assertEquals(Status.ERROR, result.getStatus());
    assertTrue(result.getInfeasibilityReason().contains("Missing mixing rule"), result.getInfeasibilityReason());
  }
}

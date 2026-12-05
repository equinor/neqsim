package neqsim.process.equipment.distillation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

class PreferredAutoReuseTest {
  private DistillationColumn column(double temperature) {
    SystemSrkEos fluid = new SystemSrkEos(320.0, 10.0);
    fluid.addComponent("propane", 0.5);
    fluid.addComponent("n-butane", 0.5);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    DistillationColumn column = new DistillationColumn("fractionator", 4, true, true);
    column.addFeedStream(feed, 2);
    column.setTopPressure(10.0);
    column.setBottomPressure(10.0);
    column.setCondenserRefluxRatio(2.0);
    column.setReboilerTemperature(temperature);
    column.setSolverType(DistillationColumn.SolverType.AUTO);
    return column;
  }

  @Test
  void unchangedPreferredResultRetainsOwnershipButChangedSpecificationDoesNot() {
    DistillationColumn column = column(338.0);
    column.run();
    assertEquals(DistillationColumn.SolverType.NAPHTALI_SANDHOLM, column.getLastSolverTypeUsed());
    column.run();
    assertTrue(column.wasNaphtaliSandholmWarmStateReused());
    assertEquals(0, column.getLastIterationCount());
    column.setReboilerTemperature(339.0);
    column.run();
    assertFalse(column.wasNaphtaliSandholmWarmStateReused());
    assertEquals(DistillationColumn.SolveStatus.RIGOROUS_CONVERGED, column.getLastSolveStatus());
    DistillationColumn reference = column(339.0);
    reference.run();
    assertEquals(reference.getGasOutStream().getFlowRate("kg/hr"), column.getGasOutStream().getFlowRate("kg/hr"),
        1.0e-4);
  }
}

package neqsim.process.equipment.distillation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

class PreferredAutoReuseTest {
  private DistillationColumn column(double temperature) {
    DistillationColumn column = configuredColumn(temperature);
    column.addFeedStream(feed("feed", 320.0, 1000.0), 2);
    return column;
  }

  private Stream feed(String name, double temperature, double rate) {
    SystemSrkEos fluid = new SystemSrkEos(temperature, 10.0);
    fluid.addComponent("propane", 0.5);
    fluid.addComponent("n-butane", 0.5);
    fluid.setMixingRule("classic");
    Stream feed = new Stream(name, fluid);
    feed.setFlowRate(rate, "kg/hr");
    feed.run();
    return feed;
  }

  private DistillationColumn configuredColumn(double temperature) {
    DistillationColumn column = new DistillationColumn("fractionator", 4, true, true);
    column.setTopPressure(10.0);
    column.setBottomPressure(10.0);
    column.setCondenserRefluxRatio(2.0);
    column.setReboilerTemperature(temperature);
    column.setSolverType(DistillationColumn.SolverType.AUTO);
    return column;
  }

  @Test
  void redistributingFeedAtConstantTotalMustInvalidateExactReuse() {
    Stream lower = feed("lower", 310.0, 650.0);
    Stream upper = feed("upper", 330.0, 350.0);
    DistillationColumn column = configuredColumn(338.0);
    column.addFeedStream(lower, 1);
    column.addFeedStream(upper, 3);
    column.run();
    double previousRate = column.getGasOutStream().getFlowRate("kg/hr");
    column.run();
    assertTrue(column.wasNaphtaliSandholmWarmStateReused());
    lower.setFlowRate(550.0, "kg/hr");
    upper.setFlowRate(450.0, "kg/hr");
    lower.run();
    upper.run();
    column.run();
    assertFalse(column.wasNaphtaliSandholmWarmStateReused());
    assertTrue(Math.abs(column.getGasOutStream().getFlowRate("kg/hr") - previousRate) > 1.0);
    DistillationColumn reference = configuredColumn(338.0);
    reference.addFeedStream(feed("lower", 310.0, 550.0), 1);
    reference.addFeedStream(feed("upper", 330.0, 450.0), 3);
    reference.run();
    assertEquals(DistillationColumn.SolveStatus.RIGOROUS_CONVERGED, column.getLastSolveStatus());
    assertEquals(DistillationColumn.SolveStatus.RIGOROUS_CONVERGED, reference.getLastSolveStatus());
    assertEquals(reference.getGasOutStream().getFlowRate("kg/hr"), column.getGasOutStream().getFlowRate("kg/hr"),
        1.0e-4);
    assertEquals(reference.getGasOutStream().getFluid().getMolarComposition()[0],
        column.getGasOutStream().getFluid().getMolarComposition()[0], 1.0e-7);
    assertEquals(reference.getReboiler().getDuty(), column.getReboiler().getDuty(), 0.1);
    assertEquals(reference.getCondenser().getDuty(), column.getCondenser().getDuty(), 0.1);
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

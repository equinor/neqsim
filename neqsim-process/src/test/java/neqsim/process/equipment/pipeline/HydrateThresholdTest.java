package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.reporting.TwoFluidPipeReport;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.monitor.TwoFluidPipeResponse;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Distinguish unreachable and already crossed thresholds.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class HydrateThresholdTest {
  /** Check inlet and section estimates, including the asymptotic limit. */
  @Test
  void ambientLimit() {
    SystemSrkEos fluid = new SystemSrkEos(320.0, 90.0);
    fluid.addComponent("methane", 1.0);
    TwoFluidPipe pipe = new TwoFluidPipe("tieback", new Stream("feed", fluid));
    pipe.setSurfaceTemperature(4.0, "C");
    assertFalse(pipe.hasHydrateFormationTemperature());
    for (double target : new double[] {3.7, 4.0, 50.0}) {
      pipe.setHydrateFormationTemperature(target, "C");
      double hours = target > 4.0 ? 0.0 : Double.POSITIVE_INFINITY;
      assertEquals(hours, pipe.calculateHydrateCooldownTime());
      assertEquals(hours, pipe.calculateColdestSectionHydrateCooldownTime());
    }
  }

  /** A pipe without thresholds has no hydrate or wax answer in the response and the reports. */
  @Test
  void unsetThresholdsAreNotAssessed() {
    TwoFluidPipe pipe = solvedPipe(true);
    assertFalse(pipe.hasWaxAppearanceTemperature());
    TwoFluidPipeResponse response = new TwoFluidPipeResponse(pipe);
    assertFalse(response.hydrateRiskAssessed);
    assertFalse(response.waxRiskAssessed);
    assertNull(response.hydrateRiskSectionCount);
    assertNull(response.distanceToHydrateRiskM);
    assertNull(response.hasWaxRisk);
    assertTrue(TwoFluidPipeReport.toSummaryText(pipe).contains("Hydrate risk sections: not assessed"));
    assertTrue(TwoFluidPipeReport.toSummaryText(pipe).contains("Wax risk: not assessed"));
    String events = TwoFluidPipeReport.toSlugAndFlowAssuranceCsv(pipe);
    assertTrue(events.contains("hydrate_risk_count,,,count,Not assessed"), events);
    assertTrue(events.contains("wax_risk,,,flag,Not assessed"), events);
  }

  /** A threshold that is set after the calculation is compared with the solved profile, and can be changed again. */
  @Test
  void thresholdAfterTheRunUsesTheSolvedProfile() {
    TwoFluidPipe pipe = solvedPipe(true);
    double[] temperature = pipe.getTemperatureProfile();
    double between = 0.5 * (temperature[2] + temperature[3]);
    pipe.setHydrateFormationTemperature(between, "K");
    pipe.setWaxAppearanceTemperature(between, "K");
    TwoFluidPipeResponse response = new TwoFluidPipeResponse(pipe);
    assertEquals(2, response.hydrateRiskSectionCount);
    assertEquals(pipe.getPositionProfile()[3], response.distanceToHydrateRiskM, 1e-9);
    assertTrue(response.hasWaxRisk);
    assertTrue(TwoFluidPipeReport.toSummaryText(pipe).contains("Hydrate risk sections: 2"));
    assertTrue(TwoFluidPipeReport.toSlugAndFlowAssuranceCsv(pipe).contains("hydrate_risk_count,,2"));

    pipe.setHydrateFormationTemperature(200.0, "K");
    pipe.setWaxAppearanceTemperature(200.0, "K");
    response = new TwoFluidPipeResponse(pipe);
    assertEquals(0, response.hydrateRiskSectionCount);
    assertEquals(-1.0, response.distanceToHydrateRiskM);
    assertFalse(response.hasWaxRisk);
  }

  /** The inlet section counts too, also in a line without any thermal calculation. */
  @Test
  void coldInletIsFlagged() {
    for (boolean thermal : new boolean[] {true, false}) {
      TwoFluidPipe pipe = solvedPipe(thermal);
      pipe.setHydrateFormationTemperature(330.0, "K");
      pipe.setWaxAppearanceTemperature(330.0, "K");
      pipe.run();
      assertEquals(5, pipe.getHydrateRiskSectionCount());
      assertEquals(0, pipe.getFirstHydrateRiskSection());
      assertTrue(pipe.hasWaxRisk());
    }
  }

  /** An exported process keeps the thresholds. */
  @Test
  void exportKeepsTheThresholds() {
    TwoFluidPipe pipe = solvedPipe(true);
    pipe.setHydrateFormationTemperature(290.0, "K");
    ProcessSystem process = new ProcessSystem();
    process.add(pipe.getInletStream());
    process.add(pipe);
    ProcessSystem restored = ProcessSystem.fromJson(process.toJson()).getProcessSystem();
    TwoFluidPipe copy = (TwoFluidPipe) restored.getUnit("line");
    assertEquals(290.0, copy.getHydrateFormationTemperature(), 1e-9);
    assertFalse(copy.hasWaxAppearanceTemperature());
  }

  /**
   * Solve a short gas line with five sections.
   *
   * @param thermal whether heat loss and expansion cooling are calculated
   * @return solved pipe without thresholds
   */
  private static TwoFluidPipe solvedPipe(boolean thermal) {
    SystemSrkEos fluid = new SystemSrkEos(320.0, 90.0);
    fluid.addComponent("methane", 0.95);
    fluid.addComponent("n-heptane", 0.05);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(5.0, "kg/sec");
    feed.run();
    TwoFluidPipe pipe = new TwoFluidPipe("line", feed);
    pipe.setLength(2000.0);
    pipe.setDiameter(0.2);
    pipe.setNumberOfSections(5);
    if (thermal) {
      pipe.setSurfaceTemperature(4.0, "C");
      pipe.setHeatTransferCoefficient(10.0);
    } else {
      pipe.setEnableJouleThomson(false);
    }
    pipe.run();
    return pipe;
  }
}

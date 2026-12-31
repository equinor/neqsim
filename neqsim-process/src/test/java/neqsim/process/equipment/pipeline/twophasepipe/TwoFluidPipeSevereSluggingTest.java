package neqsim.process.equipment.pipeline.twophasepipe;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.apache.commons.lang3.SerializationUtils;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport.Phase;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.TimeIntegrator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Steady screening, sustained pressure and liquid response, and handoff on one pipe. Tengesdal (2002), Figure 5-6,
 * inlet trace as digitized by SevereSluggingExperimentalBenchmarkTest. The gas space is the fitted input of PR 6320.
 * This is a regression, not independent validation.
 *
 * @author NeqSim
 * @version 1.0
 */
class TwoFluidPipeSevereSluggingTest {
  private static final double GAS_SPACE_M3 = 0.0784;

  /**
   * Use the same oil surrogate and feed as the existing benchmark, with a face at the bend.
   *
   * @param count number of cells
   * @param space upstream gas volume in m3
   * @return initialized pipe
   */
  private static TwoFluidPipe pipe(int count, double space) {
    return rig(count, space, 0.50, 1.00, -3.0, 0.0);
  }

  /**
   * Tengesdal (2002) large facility, identical surrogate assumptions to the existing benchmark. Air at 1.204 kg/m3 is
   * represented by nitrogen and Crystex by a 220 g/mol TBP fraction.
   *
   * @param count cell count
   * @param space external gas volume in m3
   * @param liquid superficial liquid velocity in m/s
   * @param gas standard superficial gas velocity in m/s
   * @param angle flowline inclination in degrees
   * @param water additional synthetic water in kg/s for the three-phase conservation test
   * @return solved steady pipe
   */
  private static TwoFluidPipe rig(int count, double space, double liquid, double gas, double angle, double water) {
    double area = Math.PI * 0.0762 * 0.0762 / 4.0;
    double gasRate = gas * area * 1.204;
    double oilRate = liquid * area * 856.0;
    var fluid = new SystemSrkEos(298.15, 2.3);
    fluid.addComponent("nitrogen", gasRate / 0.0280134);
    fluid.addTBPfraction("Crystex", oilRate / 0.220, 0.220, 0.856);
    if (water > 0.0) {
      fluid.addComponent("water", water / 0.018015);
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("Feed", fluid);
    feed.setFlowRate(oilRate + gasRate + water, "kg/sec");
    feed.run();
    TwoFluidPipe pipe = new TwoFluidPipe("Flowline and riser", feed);
    pipe.setLength(34.75);
    pipe.setDiameter(0.0762);
    pipe.setRoughness(1.5e-6);
    int bend = (int) Math.round(count * 19.81 / 34.75);
    double[] lengths = new double[count];
    double[] elevations = new double[count + 1];
    for (int i = 0; i < count; i++) {
      lengths[i] = i < bend ? 19.81 / bend : 14.94 / (count - bend);
      elevations[i + 1] = elevations[i] + lengths[i] * (i < bend ? Math.sin(Math.toRadians(angle)) : 1.0);
    }
    pipe.setSectionLengths(lengths);
    pipe.setCellFaceElevationProfile(elevations);
    pipe.setOutletPressure(1.01325, "bara");
    pipe.setSteadyStateMaxWallClockTime(Double.POSITIVE_INFINITY);
    pipe.configureSevereSlugging(space);
    pipe.run();
    return pipe;
  }

  /** Check the fitted case against the original 30 percent period and swing bands on two meshes. */
  @Test
  void sustainedResponseConservesGasIncludingStorageAndResolvesRepeatedUnloading() {
    for (int cells : new int[] {16, 24}) {
      TwoFluidPipe pipe = pipe(cells, GAS_SPACE_M3);
      var screen = pipe.evaluateSevereSluggingSystem();
      assertTrue(screen.getPressureBuildUpRatio() < 1.0);
      assertEquals(29.88, screen.getRiserFillingTimeSeconds(), 0.5);
      assertEquals(101325.0, screen.getEffectiveTopPressurePa(), 0.01);
      double initialGas = GAS_SPACE_M3 * pipe.getSectionSnapshots()[0].getGasDensity();
      double feed = pipe.getInletStream().getFlowRate("kg/sec");
      double initialInventory = pipe.getTotalMassInventory();
      var outlet = pipe.getOutletStream();
      UUID id = UUID.randomUUID();
      pipe.runTransient(600.0, id);
      var result = pipe.analyzeSevereSlugging(20.0);
      var pressure = result.inletPressure();
      assertEquals(38.0, pressure.getPeriodSeconds(), 0.30 * 38.0);
      assertEquals(98000.0, pressure.getMedianCyclePeakToPeak(), 0.30 * 98000.0);
      assertTrue(pressure.getCompletedCycleCount() >= 10);
      assertTrue(pressure.getP10ToP90Band() > 50000.0);
      assertTrue(result.minimumLiquidRateKgPerS() < 0.75 * feed);
      assertTrue(result.maximumLiquidRateKgPerS() > 1.25 * feed);
      assertTrue(result.peakLiquidSurgeKg() > 0.0);
      assertTrue(result.liquidBlowouts() >= 10);
      assertSame(outlet, pipe.getOutletStream());
      assertEquals(id, pipe.getCalculationIdentifier());
      assertEquals(600.0, pipe.getSimulationTime(), 1.0e-8);
      var balance = pipe.getLastMassBalanceReport();
      assertEquals(600.0, balance.getElapsedTimeSeconds(), 1.0e-10);
      assertEquals(0, balance.getRejectedAttempts());
      assertTrue(balance.getAcceptedSubsteps() < 20000);
      assertEquals(balance.getOutletMassKg(Phase.TOTAL), outlet.getFlowRate("kg/sec") * 600.0, 1.0e-7);
      double finalGas = GAS_SPACE_M3 * pipe.getSectionSnapshots()[0].getGasDensity();
      assertEquals(600.0 * feed, balance.getOutletMassKg(Phase.TOTAL) + pipe.getTotalMassInventory() - initialInventory
          + finalGas - initialGas, 1.0e-7);
      for (Phase phase : Phase.values()) {
        assertTrue(balance.getRelativeResidual(phase) < 1.0e-9);
        assertTrue(balance.getFinalMassKg(phase) >= 0.0);
      }
      assertTrue(pipe.getMaximumRelativeCellVolumeResidual() < 1.0e-9);
      assertTrue(pipe.isSimulationValid());
    }
  }

  /**
   * Change the inclination and both rates without refitting the gas space. Pressure extrema and periods are the
   * digitizations of Tengesdal Figures 5-5 and 5-7 in PR 6320, tengesdal_2002_cycles.csv. Use the same broad regression
   * bands as the Test 3 comparison.
   */
  @Test
  void adjacentOperatingPointsRetainTheMeasuredPeriodAndSwingScale() {
    double[][] cases = {{0.20, 0.68, -1.0, 63.9, 210604.0 - 115541.0}, {0.51, 1.01, -5.0, 38.4, 217440.0 - 119574.0}};
    for (double[] point : cases) {
      TwoFluidPipe pipe = rig(24, GAS_SPACE_M3, point[0], point[1], point[2], 0.0);
      pipe.runTransient(600.0, UUID.randomUUID());
      var report = pipe.analyzeSevereSlugging(20.0);
      assertEquals(point[3], report.inletPressure().getPeriodSeconds(), 0.30 * point[3]);
      assertEquals(point[4], report.inletPressure().getMedianCyclePeakToPeak(), 0.30 * point[4]);
      assertTrue(report.liquidBlowouts() >= 5);
      assertEquals(0, pipe.getLastMassBalanceReport().getRejectedAttempts());
    }
  }

  /** A synthetic water feed checks independent phase inventories, without a three-phase prediction claim. */
  @Test
  void waterAndOilRetainTheirOwnMassBalances() {
    TwoFluidPipe pipe = rig(24, GAS_SPACE_M3, 0.5, 1.0, -3.0, 0.22);
    assertEquals(SevereSluggingSystemDiagnostic.Status.NOT_VALIDATED_THREE_PHASE,
        pipe.evaluateSevereSluggingSystem().getStatus());
    pipe.runTransient(60.0, UUID.randomUUID());
    var balance = pipe.getLastMassBalanceReport();
    for (Phase phase : new Phase[] {Phase.GAS, Phase.OIL, Phase.WATER}) {
      assertTrue(balance.getFinalMassKg(phase) > 0.0);
      assertTrue(balance.getRelativeResidual(phase) < 1.0e-9);
    }
  }

  /** A decaying perturbation must not be turned into a sustained cycle by the screening result. */
  @Test
  void noGasSpaceControlSettlesAndReinitializationClearsHistory() {
    TwoFluidPipe pipe = pipe(16, 0.0);
    assertTrue(pipe.evaluateSevereSluggingSystem().getPressureBuildUpRatio() > 1.0);
    assertThrows(IllegalStateException.class, () -> pipe.analyzeSevereSlugging(0.0));
    pipe.runTransient(600.0, UUID.randomUUID());
    var result = pipe.analyzeSevereSlugging(300.0);
    assertTrue(result.inletPressure().getP10ToP90Band() < 1000.0);
    assertEquals(0, result.liquidBlowouts());
    assertTrue(result.maximumLiquidRateKgPerS() - result.minimumLiquidRateKgPerS() < 0.1);
    assertThrows(IllegalArgumentException.class, () -> pipe.analyzeSevereSlugging(600.0));
    pipe.run();
    assertEquals(0.0, pipe.getSimulationTime());
    assertThrows(IllegalStateException.class, () -> pipe.analyzeSevereSlugging(0.0));
    pipe.setTimeIntegrationMethod(TimeIntegrator.Method.RK4);
    assertFalse(pipe.isSevereSluggingConfigured());
    pipe.run();
    assertEquals(0.0, pipe.getSimulationTime());
  }

  /** Repeated accepted steps reproduce the same pressures after cloning or rolling back a transaction. */
  @Test
  void repeatedStepRetainsFaceHistoryAndRollback() {
    TwoFluidPipe pipe = pipe(16, GAS_SPACE_M3);
    pipe.runTransient(2.0, UUID.randomUUID());
    TwoFluidPipe copy = SerializationUtils.clone(pipe);
    var outlet = pipe.getOutletStream();
    UUID id = UUID.randomUUID();
    var candidate = pipe.prepareTransientCandidate(1.0, id);
    pipe.acceptTransientCandidate(candidate);
    double[] pressure = pipe.getPressureProfile().clone();
    pipe.rollbackTransientCandidate(candidate);
    assertEquals(2.0, pipe.getSimulationTime(), 1.0e-12);
    assertSame(outlet, pipe.getOutletStream());
    pipe.runTransient(1.0, id);
    copy.runTransient(1.0, id);
    assertArrayEquals(pressure, pipe.getPressureProfile(), 1.0e-8);
    assertArrayEquals(pressure, copy.getPressureProfile(), 1.0e-8);
    pipe.setTransactionalTransientEnabled(true);
    pipe.setMaximumTransientSubsteps(1);
    assertThrows(IllegalStateException.class, () -> pipe.runTransient(1.0, id));
    assertArrayEquals(pressure, pipe.getPressureProfile(), 0.0);
    assertSame(outlet, pipe.getOutletStream());
  }

  /** A detached transaction publishes the full history and outlet even with several subcycles. */
  @Test
  void detachedSubcyclesPublishOneConsistentInterval() {
    TwoFluidPipe pipe = pipe(16, GAS_SPACE_M3);
    var candidate = pipe.prepareTransientCandidate(4.0, UUID.randomUUID(), 4);
    pipe.acceptTransientCandidate(candidate);
    var balance = pipe.getLastMassBalanceReport();
    assertEquals(4.0, balance.getElapsedTimeSeconds(), 1.0e-10);
    assertEquals(0, balance.getRejectedAttempts());
    assertEquals(balance.getOutletMassKg(Phase.TOTAL), 4.0 * pipe.getOutletStream().getFlowRate("kg/sec"), 1.0e-8);
    assertTrue(Double.isFinite(pipe.analyzeSevereSlugging(2.0).maximumLiquidRateKgPerS()));
  }

  /** A change in the feed phase composition requires a fresh frozen-property basis. */
  @Test
  void changedCompositionFailsBeforeAnyTransport() {
    TwoFluidPipe pipe = pipe(16, GAS_SPACE_M3);
    var feed = pipe.getInletStream();
    feed.setPressure(4.0, "bara");
    feed.run();
    assertThrows(IllegalStateException.class, () -> pipe.runTransient(1.0, UUID.randomUUID()));
    assertEquals(0.0, pipe.getSimulationTime());
    pipe.run();
    pipe.runTransient(1.0, UUID.randomUUID());
    assertEquals(1.0, pipe.getSimulationTime(), 1.0e-10);
  }

  /** Reject bad configuration without publishing stale or partial results. */
  @Test
  void invalidConfigurationsAreRejected() {
    TwoFluidPipe pipe = pipe(16, GAS_SPACE_M3);
    assertThrows(IllegalArgumentException.class, () -> pipe.configureSevereSlugging(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> pipe.configureSevereSlugging(-1.0));
    pipe.setIncludeMassTransfer(true);
    assertThrows(IllegalStateException.class, () -> pipe.runTransient(1.0, UUID.randomUUID()));
    assertEquals(0.0, pipe.getSimulationTime());
    pipe.configureSevereSlugging();
    assertThrows(IllegalStateException.class, () -> pipe.runTransient(1.0, UUID.randomUUID()));
    pipe.run();
    pipe.setDiameter(0.08);
    assertThrows(IllegalStateException.class, () -> pipe.runTransient(1.0, UUID.randomUUID()));
  }
}

package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Checks the severe-slugging study on the 2.54 cm rig of Taitel et al. (1990) and Jansen et al. (1996).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SevereSluggingStudyTest {
  private static SevereSluggingStudy.Result severe;

  /**
   * Study of the rig with a 10 m gas buffer at a severe-slugging point of Jansen et al. (1996), Table 1.
   *
   * @return configured study with 0.25 m cells and 300 s of simulated time
   */
  private static SevereSluggingStudy study() {
    SluggingPipeGeometry geometry = SluggingPipeGeometry.flowlineRiser(9.1, -1.0, 3.0, 0.0254, 0.25);
    SevereSluggingStudy study = new SevereSluggingStudy(geometry,
        ConstantSluggingFluid.airAndLiquid(293.15, 998.0, 1.0e-3));
    study.setInletSuperficialVelocities(0.0753, 0.0959, 0.0, 1.204);
    study.setOutletPressure(101325.0);
    study.setUpstreamGasVolume(10.0 * geometry.getArea());
    study.setSimulationTime(300.0);
    return study;
  }

  /** Run the base case once for the tests that read it. */
  @BeforeAll
  static void runBaseCase() {
    severe = study().run();
  }

  /** The unchoked case is severe slugging with a blocked riser base, and the run is conservative. */
  @Test
  void findsSevereSluggingWithoutMitigation() {
    SluggingCycleAnalysis.Result analysis = severe.getAnalysis();
    assertTrue(
        analysis.getType() == SluggingType.SEVERE_SLUGGING_1 || analysis.getType() == SluggingType.SEVERE_SLUGGING_2,
        "type " + analysis.getType());
    assertTrue(analysis.getBlockedTimeFraction() > 0.2, "blocked " + analysis.getBlockedTimeFraction());
    assertTrue(analysis.getRelativeAmplitude() > 0.4, "relative amplitude " + analysis.getRelativeAmplitude());
    assertTrue(analysis.getPeriodSeconds() > 20.0 && analysis.getPeriodSeconds() < 90.0,
        "period " + analysis.getPeriodSeconds());
    assertTrue(analysis.getLiquidSurgeVolumeM3() > 0.0);
    assertTrue(analysis.getPeakOutletLiquidRateKgPerS() > 2.0 * analysis.getMeanOutletLiquidRateKgPerS());
    assertEquals(998.0 * SlugFlowClosures.GRAVITY * 3.0, severe.getRiserLiquidHeadPa(), 1.0);
    assertEquals(0, severe.getRejectedSteps());
    for (double residual : severe.getMassBalanceResidualsKg()) {
      assertEquals(0.0, residual, 1.0e-8);
    }
    assertEquals(600, severe.getTimeSeries().size(), 2);
    assertEquals(0.0959, severe.getLiquidSuperficialVelocityMPerS(), 1.0e-6);
    assertEquals(0.0753, severe.getGasSuperficialVelocityStandardMPerS(), 1.0e-4);
    assertTrue(severe.getPotsNumber() < 1.0, "Pots number " + severe.getPotsNumber());
    assertTrue(severe.getBoeCriticalLiquidVelocityMPerS() < 0.0959);
  }

  /** The JSON report carries the cycle statistics, the screening numbers and the run diagnostics. */
  @Test
  void writesAJsonReport() {
    String json = severe.toJson();
    for (String key : new String[] {"type", "periodSeconds", "pressureAmplitudePa", "blockedTimeFraction",
        "liquidSurgeVolumeM3", "potsNumber", "massBalanceResidualsKg"}) {
      assertTrue(json.contains(key), "missing " + key + " in " + json);
    }
  }

  /** Closing a riser-top choke reduces the pressure swing and finally stabilises the flow. */
  @Test
  void aChokeStabilisesTheFlow() {
    double jansen = SevereSluggingStudy.chokeLossCoefficientFromJansen(120000.0, 998.0);
    assertEquals(2.0 * 120000.0 / 998.0, jansen, 1.0e-9);
    List<SevereSluggingStudy.SweepPoint> sweep = study().runChokeSweep(new double[] {0.0, jansen, 1000.0});
    assertEquals(3, sweep.size());
    for (SevereSluggingStudy.SweepPoint point : sweep) {
      assertTrue(point.isSuccessful(), point.getFailureMessage());
    }
    // Measured 2026-12-23: relative amplitude 0.85 open, 0.40 with the choke of Jansen et al. (1996), whose period of
    // 49 s compares with their measured 46.6 s, and stable flow at a loss coefficient of 1000.
    double open = sweep.get(0).getAnalysis().getRelativeAmplitude();
    double choked = sweep.get(1).getAnalysis().getRelativeAmplitude();
    assertTrue(choked < 0.6 * open, "open " + open + " choked " + choked);
    assertEquals(46.6, sweep.get(1).getAnalysis().getPeriodSeconds(), 0.15 * 46.6);
    assertEquals(SluggingType.STABLE, sweep.get(2).getAnalysis().getType());
    assertTrue(SevereSluggingStudy.sweepToJson(sweep).contains("relativeAmplitude"));
  }

  /** Riser-base gas lift removes the blockage of the riser base. */
  @Test
  void gasLiftRemovesTheBlockage() {
    SevereSluggingStudy study = study();
    double liftRate = 4.0 * study.getGeometry().getArea() * 1.204;
    study.setGasLift(Double.NaN, 0.0);
    assertEquals(study.getGeometry().getRiserBaseCell(), study.getGasLiftCell());
    List<SevereSluggingStudy.SweepPoint> sweep = study.runGasLiftSweep(new double[] {0.0, liftRate});
    assertTrue(sweep.get(0).getAnalysis().getBlockedTimeFraction() > 0.2);
    assertTrue(sweep.get(1).getAnalysis().getBlockedTimeFraction() < 0.02,
        "blocked with gas lift " + sweep.get(1).getAnalysis().getBlockedTimeFraction());
    assertFalse(sweep.get(1).getAnalysis().getType().isSevere());
  }

  /** A smaller upstream gas volume shortens the cycle, and a flow map returns one point per rate pair. */
  @Test
  void sweepsTheUpstreamVolumeAndTheFlowMap() {
    SevereSluggingStudy study = study();
    double area = study.getGeometry().getArea();
    List<SevereSluggingStudy.SweepPoint> volumes = study.runUpstreamVolumeSweep(new double[] {5.0 * area, 10.0 * area});
    assertTrue(volumes.get(0).getAnalysis().getPeriodSeconds() < volumes.get(1).getAnalysis().getPeriodSeconds());

    study.setSimulationTime(150.0);
    List<SevereSluggingStudy.FlowMapPoint> map = study.runFlowMap(
        new double[] {0.0753 * area * 1.204, 2.0 * area * 1.204}, new double[] {0.0959 * area * 998.0}, 0.0);
    assertEquals(2, map.size());
    assertTrue(map.get(0).isSuccessful() && map.get(1).isSuccessful());
    assertTrue(map.get(1).getAnalysis().getRelativeAmplitude() < map.get(0).getAnalysis().getRelativeAmplitude());
    assertFalse(SevereSluggingStudy.flowMapToJson(map).isEmpty());
  }

  /** A gas-lift position given at the riser base lands in the first riser cell on every mesh. */
  @Test
  void gasLiftAtTheBendGoesIntoTheRiser() {
    for (double cellLength : new double[] {1.0, 0.5, 0.2, 0.1}) {
      SluggingPipeGeometry geometry = SluggingPipeGeometry.flowlineRiser(19.81, -3.0, 14.94, 0.0762, cellLength);
      SevereSluggingStudy study = new SevereSluggingStudy(geometry,
          ConstantSluggingFluid.airAndLiquid(298.15, 856.0, 0.020));
      study.setGasLift(19.81, 0.001);
      assertEquals(geometry.getRiserBaseCell(), study.getGasLiftCell(), "cell length " + cellLength);
    }
  }

  /** Invalid settings are rejected. */
  @Test
  void rejectsInvalidSettings() {
    SevereSluggingStudy study = study();
    assertThrows(IllegalArgumentException.class, () -> new SevereSluggingStudy(null, null));
    assertThrows(IllegalArgumentException.class, () -> study.setInletMassFlowRates(-1.0, 0.0, 0.0));
    assertThrows(IllegalArgumentException.class, () -> study.setSimulationTime(0.0));
    assertThrows(IllegalArgumentException.class, () -> study.setSampleInterval(-1.0));
    assertThrows(IllegalArgumentException.class, () -> study.setInitialLiquidHoldup(2.0));
    assertThrows(IllegalArgumentException.class, () -> study.runChokeSweep(null));
  }
}

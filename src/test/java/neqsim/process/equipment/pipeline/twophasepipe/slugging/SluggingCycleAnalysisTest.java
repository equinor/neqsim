package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/**
 * Checks the cycle statistics and the flow-type classification on synthetic signals.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SluggingCycleAnalysisTest {
  private static final double HEAD = 100.0e3;
  private static final double GAS_RATE = 0.01;
  private static final double DENSITY = 800.0;

  /**
   * Build a series whose riser-base pressure is a sine wave.
   *
   * @param amplitudePa half the peak-to-peak swing in Pa
   * @param periodSeconds period in s
   * @param blocked whether the gas rate into the riser is zero during the rising half of each cycle
   * @param fullRiser whether the riser holdup reaches one
   * @return series of 400 s sampled every 0.5 s
   */
  private static SluggingTimeSeries sine(double amplitudePa, double periodSeconds, boolean blocked, boolean fullRiser) {
    SluggingTimeSeries series = new SluggingTimeSeries();
    for (int i = 0; i <= 800; i++) {
      double time = 0.5 * i;
      double phase = 2.0 * Math.PI * time / periodSeconds;
      double pressure = 2.0e5 + amplitudePa * Math.sin(phase);
      double gasIn = blocked && Math.cos(phase) > 0.0 ? 0.0 : 2.0 * GAS_RATE;
      double liquidOut = Math.sin(phase) > 0.5 ? 6.0 : 0.0;
      series.add(time, pressure + 1000.0, pressure, liquidOut, GAS_RATE, gasIn,
          fullRiser ? 0.6 + 0.4 * Math.max(0.0, Math.sin(phase)) : 0.5, 0.3, blocked ? 2.0 : 0.0, 50.0);
    }
    return series;
  }

  /** Period, extremes and amplitude of a sine wave are recovered. */
  @Test
  void recoversPeriodAndAmplitudeOfASineWave() {
    SluggingCycleAnalysis.Result result = SluggingCycleAnalysis.analyze(sine(40.0e3, 50.0, true, true), 100.0, HEAD,
        GAS_RATE, DENSITY);
    assertEquals(50.0, result.getPeriodSeconds(), 0.5);
    assertTrue(result.getCompletedCycles() >= 4);
    assertTrue(result.isCycleConfirmed());
    assertEquals(2.4e5, result.getRiserBasePressureMaximumPa(), 50.0);
    assertEquals(1.6e5, result.getRiserBasePressureMinimumPa(), 50.0);
    assertEquals(80.0e3, result.getPressureAmplitudePa(), 100.0);
    assertEquals(0.8, result.getRelativeAmplitude(), 0.002);
    assertEquals(2.41e5, result.getInletPressureMaximumPa(), 50.0);
    assertEquals(0.5, result.getBlockedTimeFraction(), 0.02);
    assertEquals(1.0, result.getMaximumRiserHoldup(), 1.0e-3);
    assertEquals(2.0, result.getMaximumLiquidPenetrationM(), 0.0);
    assertEquals(6.0, result.getPeakOutletLiquidRateKgPerS(), 0.0);
    assertEquals(SluggingType.SEVERE_SLUGGING_1, result.getType());
    assertTrue(result.toJson().contains("SEVERE_SLUGGING_1"));
  }

  /** The surge volume is the liquid delivered above the mean rate in one cycle. */
  @Test
  void integratesTheLiquidSurgeOfOneCycle() {
    SluggingCycleAnalysis.Result result = SluggingCycleAnalysis.analyze(sine(40.0e3, 60.0, true, true), 100.0, HEAD,
        GAS_RATE, DENSITY);
    // The liquid rate is 6 kg/s for one third of each cycle, so the mean is 2 kg/s and the surge 4 kg/s for 20 s.
    assertEquals(2.0, result.getMeanOutletLiquidRateKgPerS(), 0.1);
    assertEquals(4.0 * 20.0 / DENSITY, result.getLiquidSurgeVolumeM3(), 0.01);
    assertEquals(40.0, result.getLongestNoProductionSeconds(), 1.5);
  }

  /** The flow type follows blockage, riser filling and amplitude. */
  @Test
  void classifiesTheFlowTypes() {
    assertEquals(SluggingType.SEVERE_SLUGGING_2,
        SluggingCycleAnalysis.analyze(sine(30.0e3, 50.0, true, false), 100.0, HEAD, GAS_RATE, DENSITY).getType());
    assertEquals(SluggingType.SEVERE_SLUGGING_3,
        SluggingCycleAnalysis.analyze(sine(30.0e3, 50.0, false, false), 100.0, HEAD, GAS_RATE, DENSITY).getType());
    assertEquals(SluggingType.OSCILLATION,
        SluggingCycleAnalysis.analyze(sine(10.0e3, 50.0, false, false), 100.0, HEAD, GAS_RATE, DENSITY).getType());
    assertEquals(SluggingType.STABLE,
        SluggingCycleAnalysis.analyze(sine(1.0e3, 50.0, false, false), 100.0, HEAD, GAS_RATE, DENSITY).getType());
    assertEquals(SluggingType.STABLE, SluggingCycleAnalysis.classify(0.01, 0.01, 0.0, 0.5));
    assertEquals(SluggingType.SEVERE_SLUGGING_1, SluggingCycleAnalysis.classify(0.9, 0.9, 0.5, 1.0));
    assertEquals(SluggingType.SEVERE_SLUGGING_2, SluggingCycleAnalysis.classify(0.6, 0.6, 0.5, 0.8));
    assertEquals(SluggingType.SEVERE_SLUGGING_3, SluggingCycleAnalysis.classify(0.6, 0.6, 0.0, 0.8));
    assertEquals(SluggingType.OSCILLATION, SluggingCycleAnalysis.classify(0.2, 0.2, 0.0, 0.8));
    assertEquals(SluggingType.OSCILLATION, SluggingCycleAnalysis.classify(0.1, 0.1, 0.5, 1.0));
  }

  /** A constant signal is stable and has no period. */
  @Test
  void aFlatSignalIsStable() {
    SluggingTimeSeries series = new SluggingTimeSeries();
    for (int i = 0; i <= 400; i++) {
      series.add(0.5 * i, 2.0e5, 1.9e5, 1.0, GAS_RATE, GAS_RATE, 0.5, 0.3, 0.0, 10.0);
    }
    SluggingCycleAnalysis.Result result = SluggingCycleAnalysis.analyze(series, 50.0, HEAD, GAS_RATE, DENSITY);
    assertEquals(SluggingType.STABLE, result.getType());
    assertTrue(Double.isNaN(result.getPeriodSeconds()));
    assertFalse(result.isCycleConfirmed());
    assertEquals(0.0, result.getPressureAmplitudePa(), 0.0);
    assertEquals(0.0, result.getLiquidSurgeVolumeM3(), 1.0e-12);
  }

  /** A transient that dies out during the settled window is stable. */
  @Test
  void aDecayingTransientIsStable() {
    SluggingTimeSeries series = new SluggingTimeSeries();
    for (int i = 0; i <= 1200; i++) {
      double time = 0.5 * i;
      double pressure = 2.0e5 + 40.0e3 * Math.exp(-time / 40.0) * Math.sin(2.0 * Math.PI * time / 30.0);
      series.add(time, pressure, pressure, 1.0, GAS_RATE, GAS_RATE, 0.5, 0.3, 0.0, 10.0);
    }
    assertEquals(SluggingType.STABLE, SluggingCycleAnalysis.analyze(series, 100.0, HEAD, GAS_RATE, DENSITY).getType());
  }

  /** A drift without completed cycles is reported as not settled. */
  @Test
  void aDriftIsNotSettled() {
    SluggingTimeSeries series = new SluggingTimeSeries();
    for (int i = 0; i <= 400; i++) {
      double pressure = 2.0e5 + 200.0 * i;
      series.add(0.5 * i, pressure, pressure, 1.0, GAS_RATE, GAS_RATE, 0.5, 0.3, 0.0, 10.0);
    }
    SluggingCycleAnalysis.Result result = SluggingCycleAnalysis.analyze(series, 50.0, HEAD, GAS_RATE, DENSITY);
    assertEquals(SluggingType.NOT_SETTLED, result.getType());
    assertFalse(result.getType().isSevere());
    assertTrue(Double.isNaN(result.getPeriodSeconds()));
  }

  /** A window that ends on the flat, blocked build-up of a slow cycle is not called stable. */
  @Test
  void aBlockedFlatWindowIsNotStable() {
    SluggingTimeSeries series = new SluggingTimeSeries();
    for (int i = 0; i <= 400; i++) {
      double time = 0.5 * i;
      double pressure = time < 60.0 ? 1.5e5 + 500.0 * time : 1.8e5;
      series.add(time, pressure, pressure, 0.0, GAS_RATE, 0.0, 1.0, 0.6, 3.0, 20.0);
    }
    SluggingCycleAnalysis.Result result = SluggingCycleAnalysis.analyze(series, 0.0, HEAD, GAS_RATE, DENSITY);
    assertEquals(1.0, result.getBlockedTimeFraction(), 1.0e-9);
    assertEquals(SluggingType.NOT_SETTLED, result.getType());
  }

  /** Invalid arguments are rejected. */
  @Test
  void rejectsInvalidArguments() {
    SluggingTimeSeries series = sine(10.0e3, 50.0, false, false);
    assertThrows(IllegalArgumentException.class,
        () -> SluggingCycleAnalysis.analyze(null, 0.0, HEAD, GAS_RATE, DENSITY));
    assertThrows(IllegalArgumentException.class,
        () -> SluggingCycleAnalysis.analyze(series, Double.NaN, HEAD, GAS_RATE, DENSITY));
    assertThrows(IllegalArgumentException.class,
        () -> SluggingCycleAnalysis.analyze(series, 0.0, 0.0, GAS_RATE, DENSITY));
    assertThrows(IllegalArgumentException.class, () -> SluggingCycleAnalysis.analyze(series, 0.0, HEAD, -1.0, DENSITY));
    assertThrows(IllegalArgumentException.class, () -> SluggingCycleAnalysis.analyze(series, 0.0, HEAD, GAS_RATE, 0.0));
    assertThrows(IllegalArgumentException.class,
        () -> SluggingCycleAnalysis.analyze(series, 1.0e6, HEAD, GAS_RATE, DENSITY));
    assertThrows(IllegalArgumentException.class, () -> series.add(1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0));
  }

  /** The series keeps its samples and writes them as CSV. */
  @Test
  void timeSeriesKeepsSamplesAndWritesCsv() {
    SluggingTimeSeries series = new SluggingTimeSeries();
    series.add(0.0, 1.0, 2.0, 3.0, 4.0, 5.0, 0.6, 0.7, 8.0, 9.0);
    series.add(1.0, 1.5, 2.5, 3.5, 4.5, 5.5, 0.65, 0.75, 8.5, 9.5);
    assertEquals(2, series.size());
    assertEquals(1.0, series.getTimeSeconds()[1], 0.0);
    assertEquals(1.5, series.getInletPressurePa()[1], 0.0);
    assertEquals(2.5, series.getRiserBasePressurePa()[1], 0.0);
    assertEquals(3.5, series.getOutletLiquidMassRateKgPerS()[1], 0.0);
    assertEquals(4.5, series.getOutletGasMassRateKgPerS()[1], 0.0);
    assertEquals(5.5, series.getRiserGasMassRateKgPerS()[1], 0.0);
    assertEquals(0.65, series.getRiserLiquidHoldup()[1], 0.0);
    assertEquals(0.75, series.getUpstreamLiquidHoldup()[1], 0.0);
    assertEquals(8.5, series.getLiquidPenetrationLengthM()[1], 0.0);
    assertEquals(9.5, series.getLiquidInventoryKg()[1], 0.0);
    String[] lines = series.toCsv().split("\\R");
    assertEquals(3, lines.length);
    assertTrue(lines[0].startsWith("time"));
  }
}

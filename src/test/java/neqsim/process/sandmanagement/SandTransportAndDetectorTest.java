package neqsim.process.sandmanagement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link SandTransportCalculator} and {@link AcousticSandDetector}.
 *
 * @author NeqSim
 * @version 1.0
 */
public class SandTransportAndDetectorTest {

  private SandTransportCalculator waterSand() {
    SandTransportCalculator c = new SandTransportCalculator();
    c.setPipeDiameter(0.1);
    c.setCarrierProperties(1000.0, 1.0e-3);
    c.setParticleProperties(250.0e-6, 2650.0);
    c.setSolidsVolumeFraction(1.0e-3);
    return c;
  }

  @Test
  void settlingVelocityOfFineSandInWaterIsPhysical() {
    double vs = waterSand().terminalSettlingVelocity();
    assertTrue(vs > 0.02 && vs < 0.06, "vs=" + vs);
  }

  @Test
  void settlingVelocityFollowsStokesForVerySmallParticles() {
    SandTransportCalculator c = waterSand();
    c.setParticleProperties(20.0e-6, 2650.0);
    double stokes = 9.80665 * 20.0e-6 * 20.0e-6 * 1650.0 / (18.0 * 1.0e-3);
    assertEquals(stokes, c.terminalSettlingVelocity(), 0.02 * stokes);
  }

  @Test
  void criticalVelocityIsOfOrderOneMetrePerSecondAndGrowsWithConcentration() {
    SandTransportCalculator c = waterSand();
    double vc = c.criticalVelocityOroskarTurian();
    assertTrue(vc > 0.4 && vc < 2.0, "vc=" + vc);
    c.setSolidsVolumeFraction(1.0e-2);
    assertTrue(c.criticalVelocityOroskarTurian() > vc);
  }

  @Test
  void assessmentClassifiesRegimes() {
    SandTransportCalculator c = waterSand();
    assertTrue(c.assess(5.0).get("regime").toString().startsWith("suspended"));
    assertTrue(c.assess(0.05).get("regime").toString().startsWith("deposition"));
    assertTrue((Boolean) c.assess(0.5).get("belowIso13703LiquidMinimum_1_m_per_s"));
    assertTrue(c.rouseNumber(0.5) > c.rouseNumber(5.0));
    assertTrue(c.bedMobilisationVelocity() < c.criticalVelocityOroskarTurian() * 1.5);
  }

  @Test
  void detectorCalibrationRecoversSensitivityAndQuantifies() {
    AcousticSandDetector d = new AcousticSandDetector();
    d.setBackground(2.0, 0.1);
    d.setVelocityScaling(10.0, 2.0);
    double k = 50.0;
    double[] rate = {0.1, 0.5, 1.0, 2.0};
    double[] vel = {10.0, 10.0, 10.0, 10.0};
    double[] sig = new double[4];
    for (int i = 0; i < 4; i++) {
      sig[i] = 2.0 + k * rate[i];
    }
    assertEquals(k, d.calibrate(rate, sig, vel), 1e-9);
    assertEquals(0.75, d.quantifySandRateGPerS(2.0 + k * 0.75, 10.0), 1e-9);
    assertEquals(0.75, d.quantifySandRateGPerS(2.0 + k * 0.75 * 4.0, 20.0), 1e-9);
    assertEquals(0.0, d.quantifySandRateGPerS(1.9, 10.0), 1e-12);
    assertEquals(3.0 * 0.1 / k, d.detectionLimitGPerS(10.0, 3.0), 1e-12);
  }

  @Test
  void velocityExponentIsFittedFromInjectionPoints() {
    AcousticSandDetector d = new AcousticSandDetector();
    d.setBackground(1.0, 0.05);
    d.setVelocityScaling(10.0, 1.0);
    double[] rate = {1.0, 1.0, 1.0};
    double[] vel = {5.0, 10.0, 20.0};
    double[] sig = new double[3];
    for (int i = 0; i < 3; i++) {
      sig[i] = 1.0 + 30.0 * Math.pow(vel[i] / 10.0, 2.4) * rate[i];
    }
    assertEquals(2.4, d.fitVelocityExponent(rate, sig, vel), 1e-9);
    assertEquals(30.0, d.getSensitivity(), 1e-6);
  }

  @Test
  void accumulatedSandIntegratesTimeSeries() {
    AcousticSandDetector d = new AcousticSandDetector();
    d.setBackground(0.0, 0.0);
    d.setVelocityScaling(10.0, 0.0);
    d.setSensitivity(10.0);
    double[] t = {0.0, 100.0, 200.0};
    double[] s = {10.0, 10.0, 10.0};
    double[] v = {10.0, 10.0, 10.0};
    assertEquals(0.2, d.accumulatedSandKg(t, s, v), 1e-12);
  }

  @Test
  void uncalibratedDetectorRefusesToQuantify() {
    assertThrows(IllegalStateException.class, () -> new AcousticSandDetector().quantifySandRateGPerS(5.0, 10.0));
  }

  /** The low-Re drag product has a finite Stokes limit even below Re = 1e-6. */
  @Test
  void subMicronSettlingHasNoArtificialDragFloor() {
    SandTransportCalculator c = waterSand();
    double diameter = 0.5e-6;
    c.setParticleProperties(diameter, 2650.0);
    double stokes = 9.80665 * diameter * diameter * 1650.0 / (18.0 * 1e-3);
    assertEquals(stokes, c.terminalSettlingVelocity(), stokes * 1e-5);
  }

  /** Drag at high Reynolds number gives an independent analytical root above the old upper bound. */
  @Test
  void newtonLimitHasNoArtificialVelocityCeiling() {
    SandTransportCalculator c = waterSand();
    c.setCarrierProperties(neqsim.thermo.phase.PhaseType.GAS, 1.2, 1.8e-5);
    c.setParticleProperties(0.01, 2650.0);
    double newton = Math.sqrt(4.0 * 9.80665 * 0.01 * (2650.0 - 1.2) / (3.0 * 1.2 * 0.44));
    assertEquals(newton, c.terminalSettlingVelocity(), newton * 1e-10);
  }

  /** A stopped line has no turbulence scale. Keep that distinct from zero sand feed. */
  @Test
  void stoppedLineEmitsNullRouseAndStrictJson() {
    SandTransportCalculator c = waterSand();
    String json = c.assessToJson(0);
    assertTrue(!json.contains("Infinity") && !json.contains("NaN"));
    com.google.gson.JsonObject data = new com.google.gson.Gson().fromJson(json, com.google.gson.JsonObject.class);
    assertTrue(data.get("rouseNumber").isJsonNull());
    assertTrue(data.get("regime").getAsString().startsWith("deposition"));
    c.setSolidsVolumeFraction(0);
    assertTrue(c.assess(0).get("regime").toString().startsWith("no solids"));
  }

  /** Dilution cannot override the bed-motion criterion. */
  @Test
  void diluteSlurryBelowPickupDoesNotReportSuspension() {
    SandTransportCalculator c = waterSand();
    c.setSolidsVolumeFraction(1.0e-14);
    double v = c.bedMobilisationVelocity() * 0.9;
    assertTrue(c.criticalVelocityOroskarTurian() < v);
    assertTrue(c.assess(v).get("regime").toString().startsWith("deposition"));
  }

  /** A threshold in the laminar-turbulent transition must solve the reported wall stress. */
  @Test
  void bedThresholdClosesShearBalanceInTransition() {
    SandTransportCalculator c = waterSand();
    c.setPipeDiameter(0.013);
    double v = c.bedMobilisationVelocity();
    double target = c.criticalShieldsParameter() * 1650.0 * 9.80665 * 250e-6;
    assertEquals(target, 1000.0 * c.frictionFactor(v) * v * v / 8.0, target * 1e-9);
  }

  /** Guard signs, nonfinite inputs and cross-property constraints. */
  @Test
  void invalidTransportInputsFailBeforeAssessment() {
    SandTransportCalculator c = waterSand();
    assertThrows(IllegalArgumentException.class, () -> c.setSolidsVolumeFraction(1));
    assertThrows(IllegalArgumentException.class, () -> c.setPipeDiameter(0));
    assertThrows(IllegalArgumentException.class, () -> c.setCarrierProperties(1, Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> c.setWallRoughness(-1));
    assertThrows(IllegalArgumentException.class, () -> c.assess(-1));
    assertThrows(IllegalArgumentException.class, () -> c.assess(Double.POSITIVE_INFINITY));
    c.setParticleProperties(1e-4, 900);
    assertThrows(IllegalArgumentException.class, c::terminalSettlingVelocity);
    assertThrows(IllegalArgumentException.class, c::criticalVelocityOroskarTurian);
  }

  /** Failed fits and invalid settings preserve the existing calibration. */
  @Test
  void invalidCalibrationCannotReplaceGoodParameters() {
    AcousticSandDetector d = new AcousticSandDetector();
    d.setSensitivity(10);
    double[] rate = {1, 1};
    double[] vel = {5, 10};
    assertThrows(IllegalArgumentException.class, () -> d.calibrate(rate, new double[] {-1, -1}, vel));
    assertThrows(IllegalArgumentException.class, () -> d.calibrate(rate, new double[] {1, Double.NaN}, vel));
    assertThrows(IllegalArgumentException.class, () -> d.fitVelocityExponent(rate, new double[] {2, 1}, vel));
    assertThrows(IllegalArgumentException.class, () -> d.fitVelocityExponent(rate, rate, rate));
    assertThrows(IllegalArgumentException.class, () -> d.setBackground(3, -1));
    assertThrows(IllegalArgumentException.class, () -> d.setSensitivity(Double.POSITIVE_INFINITY));
    assertThrows(IllegalArgumentException.class, () -> d.setVelocityScaling(0, 2));
    assertThrows(IllegalArgumentException.class, () -> d.quantifySandRateGPerS(10, 0));
    assertThrows(IllegalArgumentException.class, () -> d.detectionLimitGPerS(10, -3));
    assertEquals(2.0, d.getVelocityExponent());
    assertEquals(1.0, d.quantifySandRateGPerS(10, 10));
    d.setVelocityScaling(10, 2);
    d.setBackground(0, 0.2);
    assertEquals(1.0, d.quantifySandRateGPerS(10, 10));
    d.setVelocityScaling(10, Math.nextUp(2.0));
    assertThrows(IllegalStateException.class, () -> d.quantifySandRateGPerS(10, 10));
    d.setVelocityScaling(10, 2);
    d.setSensitivity(10);
    d.setVelocityScaling(20, 2);
    assertThrows(IllegalStateException.class, () -> d.quantifySandRateGPerS(10, 10));
    d.setSensitivity(10);
    d.setBackground(1, 0);
    assertThrows(IllegalStateException.class, () -> d.quantifySandRateGPerS(10, 10));
  }

  /** Integrate irregular intervals once each and reject ambiguous timestamps and array shapes. */
  @Test
  void integrationRequiresAlignedFiniteOrderedSamples() {
    AcousticSandDetector d = new AcousticSandDetector();
    d.setSensitivity(1);
    double[] signals = {1, 2, 4};
    double[] v = {10, 10, 10};
    assertEquals(0.012, d.accumulatedSandKg(new double[] {0, 2, 5}, signals, v), 1e-12);
    for (double[] time : new double[][] {null, {0}, {0, 0, 2}, {0, 2, 1}, {0, 1, Double.NaN}}) {
      assertThrows(IllegalArgumentException.class, () -> d.accumulatedSandKg(time, signals, v));
    }
    assertThrows(IllegalArgumentException.class, () -> d.accumulatedSandKg(signals, signals, new double[] {10, 0, 10}));
  }

  /** Explicit phase selection gates all slurry calculations including direct entry points. */
  @Test
  void gasCarrierCannotUseLiquidThresholds() {
    SandTransportCalculator c = waterSand();
    c.setCarrierProperties(neqsim.thermo.phase.PhaseType.GAS, 100, 1e-5);
    assertThrows(IllegalStateException.class, () -> c.assess(5));
    assertThrows(IllegalStateException.class, c::criticalVelocityOroskarTurian);
    assertThrows(IllegalStateException.class, c::criticalShieldsParameter);
    assertThrows(IllegalStateException.class, c::bedMobilisationVelocity);
    assertThrows(IllegalStateException.class, () -> c.rouseNumber(5));
    assertTrue(c.terminalSettlingVelocity() > 0);
    c.setCarrierProperties(neqsim.thermo.phase.PhaseType.AQUEOUS, 1000, 1e-3);
    assertEquals(waterSand().criticalVelocityOroskarTurian(), c.criticalVelocityOroskarTurian(), 1e-12);
  }
}

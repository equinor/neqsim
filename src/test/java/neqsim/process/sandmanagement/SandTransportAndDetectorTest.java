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
}

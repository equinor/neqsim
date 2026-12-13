package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.StatoilElectrolyteProfile.Salt;

class StatoilNaClJointFitTest {
  @Test
  void reproducesMixedSolventRegressionWithoutChangingLegacy() {
    StatoilElectrolyteProfile fit = StatoilElectrolyteProfile.EXPERIMENTAL_JOINT;
    assertEquals(0.486514125, potassiumGamma(fit), 1e-7);
    assertEquals(0.551930109, potassiumGamma(StatoilElectrolyteProfile.LEGACY), 1e-7);
    assertEquals(defaultDensity(), StatoilNaClJointFit.calculate(1, StatoilElectrolyteProfile.LEGACY).getEosDensity(),
        1e-8);
    PhaseInterface mixture = fit.liquid(Salt.MAGNESIUM_CHLORIDE, 3.2, 0.6, 0, 1.01);
    PhaseInterface water = fit.liquid(Salt.MAGNESIUM_CHLORIDE, 0, 0, 0, 1.01);
    assertEquals(0.643182801,
        mixture.getComponent(0).getx() * Math.exp(
            mixture.getComponent(0).getLogFugacityCoefficient() - water.getComponent(0).getLogFugacityCoefficient()),
        1e-7);
    assertThrows(IllegalArgumentException.class, () -> fit.liquid(Salt.SODIUM_CHLORIDE, 1, 0, 0.1, 1));
    assertThrows(IllegalArgumentException.class,
        () -> StatoilElectrolyteProfile.NACL_JOINT.liquid(Salt.POTASSIUM_CHLORIDE, 1, 0, 0, 1));
  }

  private double potassiumGamma(StatoilElectrolyteProfile profile) {
    return Math.exp(logFactor(profile, 1.2796) - 2 * logFactor(profile, 1e-8) + logFactor(profile, 4e-8));
  }

  private double logFactor(StatoilElectrolyteProfile profile, double m) {
    PhaseInterface p = profile.liquid(Salt.POTASSIUM_CHLORIDE, m, 0, 0.4, 1.01);
    return Math.log(p.getComponent(0).getx() + p.getComponent(1).getx())
        + 0.5 * (p.getComponent(2).getLogFugacityCoefficient() + p.getComponent(3).getLogFugacityCoefficient());
  }

  @Test
  void matchesJointFitOnWithheldHamerWuPointsAndDensityTargets() {
    double[] m = {0.01, 0.1, 0.5, 1, 2, 3, 4, 5, 6};
    double[] phi = {0.968, 0.933, 0.921, 0.936, 0.984, 1.045, 1.116, 1.191, 1.270};
    double[] gamma = {0.903, 0.779, 0.681, 0.657, 0.668, 0.714, 0.783, 0.874, 0.986};
    double[] rho = {1001.16, 1017.09, 1036.21, 1072.27, 1137.09, 1194.12};
    int[] densityRows = {1, 2, 3, 4, 6, 8};
    double phiError = 0.0;
    double gammaError = 0.0;
    double waterError = 0.0;
    double densityError = 0.0;
    int k = 0;
    for (int i = 0; i < m.length; i++) {
      StatoilNaClJointFit result = StatoilNaClJointFit.calculate(m[i]);
      phiError += Math.pow(result.getOsmoticCoefficient() - phi[i], 2);
      gammaError += Math.pow(result.getMeanIonicActivityCoefficient() - gamma[i], 2);
      waterError += Math.pow(result.getWaterActivity() - Math.exp(-0.03603 * m[i] * phi[i]), 2);
      if (i == densityRows[k]) {
        densityError += Math.pow(result.getEosDensity() - rho[k++], 2);
      }
    }
    assertEquals(rho.length, k);
    assertEquals(0.02973989, Math.sqrt(phiError / m.length), 1e-6);
    assertEquals(0.02652667, Math.sqrt(gammaError / m.length), 1e-6);
    assertEquals(0.00456522, Math.sqrt(waterError / m.length), 1e-6);
    assertEquals(20.08951, Math.sqrt(densityError / k), 1e-3);
  }

  @Test
  void leavesDefaultSystemsUnchanged() {
    double before = defaultDensity();
    assertEquals(1017.35159, before, 1e-3);
    double fitted = StatoilNaClJointFit.calculate(1.0).getEosDensity();
    assertTrue(Math.abs(fitted - 1036.21) < Math.abs(before - 1036.21));
    assertEquals(before, defaultDensity(), 1e-8);
    assertEquals(fitted, StatoilNaClJointFit.calculate(1.0).getEosDensity(), 1e-8);
  }

  private double defaultDensity() {
    SystemElectrolyteCPAstatoil system = new SystemElectrolyteCPAstatoil(298.15, 1.0);
    system.addComponent("water", 1.0 / 0.018015);
    system.addComponent("Na+", 1.0);
    system.addComponent("Cl-", 1.0);
    system.setMixingRule(10);
    system.init(0);
    system.setNumberOfPhases(1);
    system.setPhaseType(0, PhaseType.AQUEOUS);
    system.init(1);
    return system.getPhase(0).getDensity();
  }

  @Test
  void enforcesCalibrationRange() {
    assertTrue(StatoilNaClJointFit.calculate(0.001).getMeanIonicActivityCoefficient() > 0.0);
    for (double m : new double[] {-1, 0, 0.00099, 6.001, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> StatoilNaClJointFit.calculate(m));
    }
  }
}

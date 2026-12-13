package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseElectrolyteCPAstatoil;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.StatoilElectrolyteProfile.Salt;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

class StatoilNaClJointFitTest {
  @Test
  void reproducesMixedSolventRegressionWithoutChangingLegacy() {
    StatoilElectrolyteProfile fit = StatoilElectrolyteProfile.EXPERIMENTAL_JOINT;
    assertEquals(0.486514125, potassiumGamma(fit), 1e-7);
    assertEquals(0.551930109, potassiumGamma(StatoilElectrolyteProfile.LEGACY), 1e-7);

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
      PhaseInterface phase = brine(m[i]).getPhase(0);
      assertEquals(result.getEosDensity(), phase.getDensity(), 1e-7);
      assertEquals(result.getOsmoticCoefficient(), phase.getOsmoticCoefficientOfWaterMolality(), 1e-6);
      // The phase API uses finite dilution while the helper extrapolates to zero.
      assertEquals(result.getMeanIonicActivityCoefficient(), phase.getMolalMeanIonicActivity(1, 2), 3e-5);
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
  void selectsFitOnceAndPreservesLegacyComparison() {
    double legacy = StatoilNaClJointFit.calculate(1, StatoilElectrolyteProfile.LEGACY).getEosDensity();
    assertEquals(1017.35159, legacy, 1e-3);
    SystemElectrolyteCPAstatoil system = brine(1);
    double fitted = system.getPhase(0).getDensity();
    assertTrue(Math.abs(fitted - 1036.21) < Math.abs(legacy - 1036.21));
    system.setMixingRule(10);
    system.init(0);
    system.setNumberOfPhases(1);
    system.setPhaseType(0, PhaseType.AQUEOUS);
    ((PhaseElectrolyteCPAstatoil) system.getPhase(0)).reInitFurstParam();
    system.init(1);
    assertEquals(fitted, system.getPhase(0).getDensity(), 1e-8);
  }

  @Test
  void componentOrderAndSpeciesChangesSelectConsistentParameters() {
    SystemElectrolyteCPAstatoil system = new SystemElectrolyteCPAstatoil();
    system.addComponent("Cl-", 1.0);
    system.addComponent("Na+", 1.0);
    system.addComponent("water", 1.0 / 0.018015);
    system.autoSelectMixingRule();
    system.init(0);
    system.setNumberOfPhases(1);
    system.setPhaseType(0, PhaseType.AQUEOUS);
    system.init(1);
    assertEquals(brine(1).getPhase(0).getDensity(), system.getPhase(0).getDensity(), 1e-7);
    SystemElectrolyteCPAstatoil original = system;
    system = original.clone();
    system.addComponent("methane", 0.01);
    system.setMixingRule(10);
    system.init(0);
    original.init(1);
    assertEquals(1034.64560, original.getPhase(0).getDensity(), 1e-4);
    PhaseInterface nativeBrine = StatoilElectrolyteProfile.LEGACY.liquid(Salt.SODIUM_CHLORIDE, 1, 0, 0, 1);
    assertEquals(nativeBrine.getComponent("Na+").getLennardJonesMolecularDiameter(),
        system.getPhase(0).getComponent("Na+").getLennardJonesMolecularDiameter(), 1e-12);
  }

  private SystemElectrolyteCPAstatoil brine(double molality) {
    SystemElectrolyteCPAstatoil system = new SystemElectrolyteCPAstatoil();
    system.addComponent("water", 1.0 / 0.018015);
    system.addComponent("Na+", molality);
    system.addComponent("Cl-", molality);
    system.autoSelectMixingRule();
    system.init(0);
    system.setNumberOfPhases(1);
    system.setPhaseType(0, PhaseType.AQUEOUS);
    system.init(1);
    return system;
  }

  @Test
  void flashesWithoutManualParameterOrRuleSelection() {
    SystemElectrolyteCPAstatoil fluid = new SystemElectrolyteCPAstatoil();
    fluid.addComponent("water", 1.0 / 0.018015);
    fluid.addComponent("Na+", 1);
    fluid.addComponent("Cl-", 1);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    assertEquals(10, fluid.getMixingRule().getValue());
    assertEquals(1, fluid.getNumberOfPhases());
    PhaseInterface aqueous = fluid.getPhase("aqueous");
    assertEquals(1034.64560, aqueous.getDensity(), 1e-4);
    assertEquals(0.63304, aqueous.getMolalMeanIonicActivity(1, 2), 1e-5);
  }

  @Test
  void enforcesCalibrationRange() {
    assertTrue(StatoilNaClJointFit.calculate(0.001).getMeanIonicActivityCoefficient() > 0.0);
    for (double m : new double[] {-1, 0, 0.00099, 6.001, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> StatoilNaClJointFit.calculate(m));
    }
  }
}

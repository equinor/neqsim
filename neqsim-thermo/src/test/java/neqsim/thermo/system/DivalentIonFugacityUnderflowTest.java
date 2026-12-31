package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.ThermodynamicModelTest;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM.IonSolventModel;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks the properties of divalent ions whose fugacity coefficient is smaller than the smallest double.
 *
 * <p>
 * The logarithm of the coefficient of Mg++ in electrolyte CPA-MM is about -765 at 298.15 K, and {@code Math.exp}
 * returns zero below about -745. Code that takes the logarithm of the coefficient then gets minus infinity, although
 * the component still holds the correct logarithm.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class DivalentIonFugacityUnderflowTest {
  /** Allowed error of the analytic identities. */
  private static final double IDENTITY_TOLERANCE = 1.0e-6;
  /** Allowed scaled difference between analytic and numerical derivatives. */
  private static final double DERIVATIVE_TOLERANCE = 1.0e-3;

  /**
   * Creates and flashes a 1 mol/kg chloride brine.
   *
   * @param model ion-solvent model
   * @param cation divalent cation name
   * @param temperature temperature in kelvin
   * @param withGas whether methane and CO2 are added, so that a gas phase forms
   * @return flashed fluid with composition derivatives
   */
  private static SystemInterface brine(IonSolventModel model, String cation, double temperature, boolean withGas) {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(temperature, withGas ? 50.0 : 10.0);
    fluid.setIonSolventModel(model);
    if (withGas) {
      fluid.addComponent("methane", 20.0);
      fluid.addComponent("CO2", 2.0);
    }
    fluid.addComponent("water", 55.508);
    fluid.addComponent(cation, 1.0);
    fluid.addComponent("Cl-", 2.0);
    fluid.setMixingRule(10);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    return fluid;
  }

  /**
   * Checks that every consistency check passes when the coefficient itself is zero.
   *
   * @param model ion-solvent model
   * @param cation divalent cation name
   * @param temperature temperature in kelvin
   */
  @ParameterizedTest
  @CsvSource({"HURON_VIDAL, Mg++, 273.15", "HURON_VIDAL, Mg++, 298.15", "SHORT_RANGE, Mg++, 298.15",
      "SHORT_RANGE, Ca++, 298.15"})
  void consistencyChecksAcceptUnderflowedCoefficient(IonSolventModel model, String cation, double temperature) {
    SystemInterface fluid = brine(model, cation, temperature, false);
    ComponentInterface ion = fluid.getPhase(0).getComponent(cation);
    assertEquals(0.0, ion.getFugacityCoefficient(), 0.0, "the case must cover the underflow");
    assertTrue(ion.getLogFugacityCoefficient() < -745.0);

    ThermodynamicModelTest check = new ThermodynamicModelTest(fluid);
    check.setMaxError(IDENTITY_TOLERANCE);
    assertTrue(check.checkFugacityCoefficients(), "Euler relation");
    assertTrue(check.checkFugacityCoefficientsDn(), "composition identity");
    assertTrue(check.checkFugacityCoefficientsDn2(), "composition symmetry");
    assertTrue(check.checkFugacityCoefficientsDP(), "pressure identity");
    assertTrue(check.checkFugacityCoefficientsDT(), "temperature identity");
    check.setMaxError(DERIVATIVE_TOLERANCE);
    assertTrue(check.checkNumerically(), "numerical derivatives");
  }

  /** Checks that the residual Gibbs energies of the components add up to that of each phase of gas and brine. */
  @Test
  void componentResidualGibbsEnergyAddsUpToThePhaseValue() {
    SystemInterface fluid = brine(IonSolventModel.HURON_VIDAL, "Mg++", 298.15, true);
    assertEquals(2, fluid.getNumberOfPhases());
    double thermalEnergy = ThermodynamicConstantsInterface.R * fluid.getTemperature();
    for (int phaseIndex = 0; phaseIndex < fluid.getNumberOfPhases(); phaseIndex++) {
      PhaseInterface phase = fluid.getPhase(phaseIndex);
      double sum = 0.0;
      for (int i = 0; i < phase.getNumberOfComponents(); i++) {
        ComponentInterface component = phase.getComponent(i);
        sum += component.getNumberOfMolesInPhase() * component.getGresTP(fluid.getTemperature());
        assertTrue(Double.isFinite(component.getSresTP(fluid.getTemperature())), component.getComponentName());
      }
      assertEquals(phase.getGresTP() / thermalEnergy, sum / thermalEnergy, IDENTITY_TOLERANCE);
    }
    ThermodynamicModelTest check = new ThermodynamicModelTest(fluid);
    check.setMaxError(IDENTITY_TOLERANCE);
    assertTrue(check.checkFugacityCoefficients());
  }

  /** Checks that both numerical initializations give the analytic derivatives for Mg++ instead of NaN. */
  @Test
  void numericalInitializationGivesFiniteIonDerivatives() {
    SystemInterface analytic = brine(IonSolventModel.HURON_VIDAL, "Mg++", 298.15, true);
    SystemInterface numeric = analytic.clone();
    numeric.initNumeric();
    assertIonDerivatives(analytic, numeric);

    SystemInterface numericByType = analytic.clone();
    ((SystemThermo) numericByType).initNumeric(3);
    assertIonDerivatives(analytic, numericByType);
  }

  /**
   * Compares the logarithmic fugacity derivatives of Mg++ in the aqueous phase.
   *
   * @param expected fluid with analytic derivatives
   * @param actual fluid with numerical derivatives
   */
  private static void assertIonDerivatives(SystemInterface expected, SystemInterface actual) {
    ComponentInterface reference = expected.getPhase(1).getComponent("Mg++");
    ComponentInterface ion = actual.getPhase(1).getComponent("Mg++");
    assertEquals(0.0, ion.getFugacityCoefficient(), 0.0, "the case must cover the underflow");
    assertEquals(reference.getdfugdt(), ion.getdfugdt(), 1.0e-5);
    assertEquals(reference.getdfugdp(), ion.getdfugdp(), 1.0e-5);
    for (int i = 0; i < expected.getPhase(1).getNumberOfComponents(); i++) {
      double tolerance = 1.0e-4 * Math.max(1.0, Math.abs(reference.getdfugdn(i)));
      assertEquals(reference.getdfugdn(i), ion.getdfugdn(i), tolerance, "derivative with component " + i);
    }
  }

  /** Checks that a coefficient without a finite logarithm still fails the Euler check. */
  @Test
  void coefficientWithoutFiniteLogarithmIsStillRejected() {
    for (double invalid : new double[] {0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      SystemInterface gas = new SystemSrkEos(298.15, 10.0);
      gas.addComponent("methane", 1.0);
      gas.addComponent("ethane", 0.1);
      gas.setMixingRule("classic");
      new ThermodynamicOperations(gas).TPflash();
      gas.init(3);
      ThermodynamicModelTest check = new ThermodynamicModelTest(gas);
      check.setMaxError(IDENTITY_TOLERANCE);
      assertTrue(check.checkFugacityCoefficients());
      gas.getPhase(0).getComponent("methane").setFugacityCoefficient(invalid);
      assertFalse(check.checkFugacityCoefficients(), "coefficient " + invalid);
    }
  }
}

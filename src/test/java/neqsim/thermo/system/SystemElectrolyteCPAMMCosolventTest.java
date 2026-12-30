package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.ThermodynamicModelTest;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM.IonSolventModel;
import neqsim.thermo.util.constants.IonParametersMM.HuronVidalSolventEnergy;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks the Huron-Vidal interaction energy between an ion and a neutral component other than water.
 *
 * <p>
 * The trial energies used here come from a trial fit to a few hydrate points. They show that the term works and are not
 * parameters recommended for use.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SystemElectrolyteCPAMMCosolventTest extends neqsim.NeqSimTest {
  /** Temperature parameter used with a constant energy; it has no effect when the amplitude is zero. */
  private static final double T_ALPHA = 2668.7;

  /**
   * Creates one kilogram of aqueous solution.
   *
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @param solvent MEG or methanol
   * @param solventMass solvent mass fraction
   * @param cation Na+ or Mg++
   * @param saltMass chloride mass fraction
   * @param methane amount of methane in mol, zero for none
   * @return fluid with mixing rule 10, not flashed
   */
  private static SystemElectrolyteCPAMM solution(double temperature, double pressure, String solvent,
      double solventMass, String cation, double saltMass, double methane) {
    boolean sodium = "Na+".equals(cation);
    double salt = 1000.0 * saltMass / (sodium ? 58.443 : 95.21);
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(temperature, pressure);
    if (methane > 0.0) {
      fluid.addComponent("methane", methane);
    }
    fluid.addComponent("water", 1000.0 * (1.0 - solventMass - saltMass) / 18.01528);
    fluid.addComponent(solvent, 1000.0 * solventMass / ("MEG".equals(solvent) ? 62.068 : 32.042));
    fluid.addComponent(cation, salt);
    fluid.addComponent("Cl-", (sodium ? 1.0 : 2.0) * salt);
    fluid.setMixingRule(10);
    return fluid;
  }

  /**
   * Flashes a fluid and returns the logarithm of the water fugacity coefficient.
   *
   * @param fluid fluid to flash
   * @return natural logarithm of the fugacity coefficient of water in the first phase
   */
  private static double waterLogFugacityCoefficient(SystemElectrolyteCPAMM fluid) {
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    return Math.log(fluid.getPhase(0).getComponent("water").getFugacityCoefficient());
  }

  /** Without a setting there is no energy, and an explicit zero gives the same result. */
  @Test
  void defaultEnergyIsZero() {
    SystemElectrolyteCPAMM unset = solution(278.15, 50.0, "MEG", 0.3, "Na+", 0.05, 0.0);
    assertNull(unset.getIonCosolventEnergy("Na+", "MEG"));
    SystemElectrolyteCPAMM zero = solution(278.15, 50.0, "MEG", 0.3, "Na+", 0.05, 0.0);
    zero.setIonCosolventEnergy("Na+", "MEG", 0.0, T_ALPHA, 0.0);
    zero.setIonCosolventEnergy("Cl-", "MEG", 0.0, T_ALPHA, 0.0);
    assertNotNull(zero.getIonCosolventEnergy("Na+", "MEG"));
    assertEquals(waterLogFugacityCoefficient(unset), waterLogFugacityCoefficient(zero), 1.0e-14);
  }

  /** Attraction between the ions and the co-solvent frees water, so the water fugacity rises. */
  @Test
  void attractionToCosolventRaisesWaterFugacity() {
    SystemElectrolyteCPAMM unset = solution(278.15, 50.0, "MEG", 0.3, "Na+", 0.05, 0.0);
    SystemElectrolyteCPAMM attracted = solution(278.15, 50.0, "MEG", 0.3, "Na+", 0.05, 0.0);
    attracted.setIonCosolventEnergy("Na+", "MEG", -1491.0, T_ALPHA, 0.0);
    attracted.setIonCosolventEnergy("Cl-", "MEG", -1491.0, T_ALPHA, 0.0);
    assertTrue(waterLogFugacityCoefficient(attracted) > waterLogFugacityCoefficient(unset) + 0.005);
  }

  /**
   * All derivative relations of the fugacity coefficients hold with energies that depend on temperature.
   *
   * <p>
   * The Euler relation is left out for Mg++. Its fugacity coefficient is below the smallest double at 298.15 K, with
   * and without a co-solvent energy, so the logarithm in that check is not finite.
   * </p>
   *
   * @param solvent MEG or methanol
   * @param cation cation of the chloride
   */
  @ParameterizedTest
  @CsvSource({"MEG, Na+", "methanol, Na+", "methanol, Mg++"})
  void fugacityCoefficientsAreThermodynamicallyConsistent(String solvent, String cation) {
    SystemElectrolyteCPAMM fluid = solution(298.15, 10.0, solvent, 0.3, cation, 0.08, 0.0);
    fluid.setIonCosolventEnergy(cation, solvent, -1500.0, T_ALPHA, 9000.0);
    fluid.setIonCosolventEnergy("Cl-", solvent, -700.0, T_ALPHA, -4000.0);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    ThermodynamicModelTest consistency = new ThermodynamicModelTest(fluid);
    consistency.setMaxError(1.0e-6);
    if (!"Mg++".equals(cation)) {
      assertTrue(consistency.checkFugacityCoefficients(), "Euler relation");
    }
    assertTrue(consistency.checkFugacityCoefficientsDn(), "Gibbs-Duhem relation");
    assertTrue(consistency.checkFugacityCoefficientsDn2(), "Symmetry of amount derivatives");
    assertTrue(consistency.checkFugacityCoefficientsDP(), "Pressure derivative");
    assertTrue(consistency.checkFugacityCoefficientsDT(), "Temperature derivative");
  }

  /** The temperature derivatives of the energy agree with central differences. */
  @Test
  void energyDerivativesMatchFiniteDifferences() {
    HuronVidalSolventEnergy energy = new HuronVidalSolventEnergy(-1500.0, T_ALPHA, 9000.0);
    assertEquals(-1500.0, energy.getInteractionEnergy(298.15), 1.0e-9);
    double step = 0.5;
    double slope = (energy.getInteractionEnergy(280.0 + step) - energy.getInteractionEnergy(280.0 - step))
        / (2.0 * step);
    double curvature = (energy.getInteractionEnergydT(280.0 + step) - energy.getInteractionEnergydT(280.0 - step))
        / (2.0 * step);
    assertEquals(slope, energy.getInteractionEnergydT(280.0), 1.0e-8);
    assertEquals(curvature, energy.getInteractionEnergydTdT(), 1.0e-10);
  }

  /**
   * Methane hydrate at a measured point. Without an energy the temperature is far too low; with the trial energies it
   * is within the stated limit.
   *
   * <p>
   * Methanol and MgCl2: Semenov et al. (2024), DOI 10.1016/j.dib.2024.110138, points 131 and 129. The trial energies
   * were fitted to other compositions (10 and 20 mass% methanol).
   * </p>
   *
   * @param pressure pressure in bara
   * @param measured measured temperature in kelvin
   * @throws Exception if a hydrate calculation fails
   */
  @ParameterizedTest
  @CsvSource({"50.3, 252.10", "73.5, 255.49"})
  void trialEnergiesCorrectMeasuredHydrateTemperature(double pressure, double measured) throws Exception {
    SystemElectrolyteCPAMM unset = solution(280.0, pressure, "methanol", 0.30, "Mg++", 0.0961, 5.0);
    assertTrue(hydrateTemperature(unset) < measured - 9.0, "without an ion-methanol energy");
    SystemElectrolyteCPAMM trial = solution(280.0, pressure, "methanol", 0.30, "Mg++", 0.0961, 5.0);
    trial.setIonCosolventEnergy("Mg++", "methanol", -2979.0, T_ALPHA, 0.0);
    trial.setIonCosolventEnergy("Cl-", "methanol", -730.0, T_ALPHA, 0.0);
    assertEquals(measured, hydrateTemperature(trial), 1.5, "with trial energies");
  }

  /**
   * Calculates the hydrate formation temperature.
   *
   * @param fluid fluid with a gas and an aqueous solution
   * @return temperature in kelvin
   * @throws Exception if the calculation fails
   */
  private static double hydrateTemperature(SystemElectrolyteCPAMM fluid) throws Exception {
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);
    new ThermodynamicOperations(fluid).hydrateFormationTemperature();
    return fluid.getTemperature();
  }

  /** A clone takes the setting along, and a later change stays in the fluid it was made in. */
  @Test
  void cloneKeepsIndependentSetting() {
    SystemElectrolyteCPAMM fluid = solution(278.15, 50.0, "MEG", 0.3, "Na+", 0.05, 0.0);
    fluid.setIonCosolventEnergy("Na+", "MEG", -1000.0, T_ALPHA, 0.0);
    SystemElectrolyteCPAMM copy = fluid.clone();
    assertEquals(-1000.0, copy.getIonCosolventEnergy("Na+", "MEG").uRef);
    copy.setIonCosolventEnergy("Na+", "MEG", -2000.0, T_ALPHA, 0.0);
    copy.setIonCosolventEnergy("Cl-", "MEG", -2000.0, T_ALPHA, 0.0);
    assertEquals(-1000.0, fluid.getIonCosolventEnergy("Na+", "MEG").uRef);
    assertNull(fluid.getIonCosolventEnergy("Cl-", "MEG"));
    assertNotEquals(waterLogFugacityCoefficient(fluid), waterLogFugacityCoefficient(copy));
  }

  /** Settings that would have no effect or no meaning are rejected. */
  @Test
  void invalidSettingsAreRejected() {
    SystemElectrolyteCPAMM fluid = solution(278.15, 50.0, "MEG", 0.3, "Na+", 0.05, 0.0);
    assertThrows(IllegalArgumentException.class, () -> fluid.setIonCosolventEnergy("K+", "MEG", 0.0, T_ALPHA, 0.0));
    assertThrows(IllegalArgumentException.class, () -> fluid.setIonCosolventEnergy("MEG", "MEG", 0.0, T_ALPHA, 0.0));
    assertThrows(IllegalArgumentException.class,
        () -> fluid.setIonCosolventEnergy("Na+", "methanol", 0.0, T_ALPHA, 0.0));
    assertThrows(IllegalArgumentException.class, () -> fluid.setIonCosolventEnergy("Na+", "Cl-", 0.0, T_ALPHA, 0.0));
    assertThrows(IllegalArgumentException.class, () -> fluid.setIonCosolventEnergy("Na+", "water", 0.0, T_ALPHA, 0.0));
    assertThrows(IllegalArgumentException.class, () -> fluid.setIonCosolventEnergy("Na+", "MEG", 0.0, 0.0, 0.0));
    assertThrows(IllegalArgumentException.class,
        () -> fluid.setIonCosolventEnergy("Na+", "MEG", Double.NaN, T_ALPHA, 0.0));
    fluid.setIonSolventModel(IonSolventModel.SHORT_RANGE);
    assertThrows(IllegalStateException.class, () -> fluid.setIonCosolventEnergy("Na+", "MEG", 0.0, T_ALPHA, 0.0));
  }

  /**
   * The fitted energies, which were not fitted to hydrate data, bring the hydrate temperature near the measurement.
   *
   * @param solvent MEG or methanol
   * @param solventMass solvent mass fraction
   * @param cation cation of the chloride
   * @param saltMass chloride mass fraction
   * @param pressure pressure in bara
   * @param measured measured hydrate temperature in kelvin
   * @throws Exception if the hydrate calculation fails
   */
  @ParameterizedTest
  @CsvSource({"MEG,0.3001,Na+,0.0302,152.37,277.1", "methanol,0.092,Na+,0.0831,135.55,278.7",
      "methanol,0.2,Mg++,0.0962,74.3,264.52", "methanol,0.4,Mg++,0.048,73.1,253.61"})
  void fittedEnergiesPredictMeasuredHydrateTemperature(String solvent, double solventMass, String cation,
      double saltMass, double pressure, double measured) throws Exception {
    SystemElectrolyteCPAMM fluid = solution(measured, pressure, solvent, solventMass, cation, saltMass, 5.0);
    assertTrue(fluid.useFittedIonCosolventEnergies().isEmpty());
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);
    new ThermodynamicOperations(fluid).hydrateFormationTemperature();
    assertEquals(measured, fluid.getTemperature(), 1.2);
  }

  /** The fitted set covers the documented pairs, reports the missing one and leaves its setting alone. */
  @Test
  void fittedEnergiesReportMissingPairs() {
    SystemElectrolyteCPAMM fluid = solution(278.15, 50.0, "MEG", 0.3, "Mg++", 0.05, 0.0);
    fluid.setIonCosolventEnergy("Mg++", "MEG", -100.0, T_ALPHA, 0.0);
    List<String> missing = fluid.useFittedIonCosolventEnergies();
    assertEquals(Collections.singletonList("Mg++|MEG"), missing);
    assertEquals(-100.0, fluid.getIonCosolventEnergy("Mg++", "MEG").uRef, 0.0);
    assertEquals(-1092.6, fluid.getIonCosolventEnergy("Cl-", "MEG").uRef, 0.0);
    assertEquals(11523.2, fluid.getIonCosolventEnergy("Cl-", "MEG").alpha, 0.0);
  }

  /** The fitted set belongs to the default Huron-Vidal form only. */
  @Test
  void fittedEnergiesNeedDefaultHuronVidalForm() {
    SystemElectrolyteCPAMM fluid = solution(278.15, 50.0, "MEG", 0.3, "Na+", 0.05, 0.0);
    fluid.setIonSolventModel(IonSolventModel.HURON_VIDAL_DENSITY);
    assertThrows(IllegalStateException.class, fluid::useFittedIonCosolventEnergies);
    fluid.setIonSolventModel(IonSolventModel.SHORT_RANGE);
    assertThrows(IllegalStateException.class, fluid::useFittedIonCosolventEnergies);
  }
}

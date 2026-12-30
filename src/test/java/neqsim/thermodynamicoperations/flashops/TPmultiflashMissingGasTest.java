package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.NeqSimTest;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests that the gas is found beside oil and brine, and that the hydrate temperature does not depend on the start.
 *
 * <p>
 * All feeds are invented. The flash used to return oil and brine only, with an oil supersaturated with methane.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class TPmultiflashMissingGasTest extends NeqSimTest {
  /** Hydrocarbons of all feeds. */
  private static final String[] HYDROCARBONS = {"methane", "ethane", "propane", "n-heptane", "nC10"};
  /** Composition of the hydrocarbons in the feeds with a specified total amount. */
  private static final double[] LIVE_OIL = {0.70, 0.07, 0.05, 0.10, 0.08};

  /**
   * Creates hydrocarbons and brine without a flash.
   *
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @param hydrocarbonMoles amount of each hydrocarbon in mol
   * @param waterMoles amount of water in mol
   * @param cation cation of the chloride
   * @param saltMoles amount of the chloride in mol
   * @param inhibitor MEG, methanol or none
   * @param inhibitorMoles amount of the inhibitor in mol
   * @return fluid with mixing rule and multiphase check
   */
  private static SystemInterface fluid(double temperature, double pressure, double[] hydrocarbonMoles,
      double waterMoles, String cation, double saltMoles, String inhibitor, double inhibitorMoles) {
    SystemInterface fluid = new SystemElectrolyteCPAMM(temperature, pressure);
    for (int i = 0; i < HYDROCARBONS.length; i++) {
      fluid.addComponent(HYDROCARBONS[i], hydrocarbonMoles[i]);
    }
    fluid.addComponent("water", waterMoles);
    fluid.addComponent(cation, saltMoles);
    if (!"none".equals(inhibitor)) {
      fluid.addComponent(inhibitor, inhibitorMoles);
    }
    fluid.addComponent("Cl-", ("Na+".equals(cation) ? 1.0 : 2.0) * saltMoles);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Creates the live oil beside one kilogram of brine with methanol, as in the two reported cases.
   *
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @param hydrocarbonMoles total amount of hydrocarbons in mol
   * @param cation cation of the chloride
   * @param cationMolarMass molar mass of the chloride salt in g/mol
   * @param saltPercent salt in the brine in wt%
   * @param methanolPercent methanol in the brine in wt%
   * @return fluid with mixing rule and multiphase check
   */
  private static SystemInterface methanolBrine(double temperature, double pressure, double hydrocarbonMoles,
      String cation, double cationMolarMass, double saltPercent, double methanolPercent) {
    double[] moles = new double[LIVE_OIL.length];
    for (int i = 0; i < moles.length; i++) {
      moles[i] = hydrocarbonMoles * LIVE_OIL[i];
    }
    return fluid(temperature, pressure, moles, 10.0 * (100.0 - saltPercent - methanolPercent) / 18.01528, cation,
        10.0 * saltPercent / cationMolarMass, "methanol", 10.0 * methanolPercent / 32.042);
  }

  /**
   * Checks that gas, oil and brine hold the feed and that every molecule has the same fugacity in all phases.
   *
   * @param fluid flashed fluid
   */
  private static void assertThreePhaseEquilibrium(SystemInterface fluid) {
    fluid.init(1);
    assertEquals(3, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertTrue(fluid.hasPhaseType(PhaseType.OIL));
    assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS));
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      double recovered = 0.0;
      for (int phase = 0; phase < 3; phase++) {
        ComponentInterface component = fluid.getPhase(phase).getComponent(i);
        recovered += fluid.getBeta(phase) * component.getx();
        if (component.getIonicCharge() == 0) {
          assertEquals(1.0, fluid.getPhase(phase).getFugacity(i) / fluid.getPhase(0).getFugacity(i), 1.0e-6,
              component.getComponentName());
        }
      }
      assertEquals(fluid.getPhase(0).getComponent(i).getz(), recovered, 1.0e-9);
    }
  }

  /**
   * The gas was lost from 271 to 274 K. The gas fraction now rises steadily with temperature.
   */
  @Test
  void gasFractionRisesSteadilyWithTemperature() {
    double previous = 0.010065 - 1.0e-6;
    for (double temperature = 269.0; temperature <= 276.0; temperature += 1.0) {
      SystemInterface fluid = methanolBrine(temperature, 48.94, 0.858, "Mg++", 95.211, 7.22, 17.05);
      new ThermodynamicOperations(fluid).TPflash();
      assertThreePhaseEquilibrium(fluid);
      double increase = fluid.getBeta(0) - previous;
      assertTrue(increase > 0.0 && increase < 7.0e-5, "at " + temperature + " K the gas fraction rose " + increase);
      previous = fluid.getBeta(0);
    }
  }

  /**
   * Gas beside brine with MEG, with methanol and without inhibitor. Each of these gave oil and brine only.
   *
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @param methane methane in the feed in mol
   * @param ethane ethane in the feed in mol
   * @param propane propane in the feed in mol
   * @param heptane n-heptane in the feed in mol
   * @param decane n-decane in the feed in mol
   * @param water water in the feed in mol
   * @param cation cation of the chloride
   * @param salt chloride salt in the feed in mol
   * @param inhibitor MEG, methanol or none
   * @param inhibitorMoles inhibitor in the feed in mol
   * @param gasFraction expected mole fraction of gas
   */
  @ParameterizedTest
  @CsvSource({"281.0, 15.0, 3.0, 0.6, 0.71, 1.4, 3.4, 34.0, Mg++, 1.8, MEG, 3.4, 0.058010",
      "253.0, 18.0, 1.6, 0.11, 0.15, 0.77, 0.39, 33.0, Na+, 1.4, MEG, 5.1, 0.033473",
      "257.0, 51.0, 0.28, 0.035, 0.02, 0.12, 0.014, 28.0, Na+, 2.9, methanol, 10.0, 0.001151",
      "261.0, 110.0, 0.31, 0.011, 0.0032, 0.079, 0.094, 50.0, Ca++, 0.93, none, 0.0, 0.000859",
      "335.0, 130.0, 0.19, 0.03, 0.02, 0.12, 0.029, 49.0, Ca++, 1.0, none, 0.0, 0.000615"})
  void gasIsFoundBesideOilAndBrine(double temperature, double pressure, double methane, double ethane, double propane,
      double heptane, double decane, double water, String cation, double salt, String inhibitor, double inhibitorMoles,
      double gasFraction) {
    SystemInterface fluid = fluid(temperature, pressure, new double[] {methane, ethane, propane, heptane, decane},
        water, cation, salt, inhibitor, inhibitorMoles);
    new ThermodynamicOperations(fluid).TPflash();
    assertThreePhaseEquilibrium(fluid);
    assertEquals(gasFraction, fluid.getBeta(0), 2.0e-6);

    // A second flash of the same fluid starts from three phases and gives the same split.
    new ThermodynamicOperations(fluid).TPflash();
    assertThreePhaseEquilibrium(fluid);
    assertEquals(gasFraction, fluid.getBeta(0), 2.0e-6);
  }

  /** Above the bubble point there is no gas, and the check must not add one. */
  @Test
  void noGasAboveTheBubblePoint() {
    SystemInterface fluid = methanolBrine(270.0, 300.0, 0.858, "Mg++", 95.211, 7.22, 17.05);
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(2, fluid.getNumberOfPhases());
    assertFalse(fluid.hasPhaseType(PhaseType.GAS));
  }

  /**
   * The hydrate temperature was 274.24 K, because the flash without gas gave a methane fugacity that is too high.
   *
   * @param start temperature in kelvin where the search starts
   * @throws Exception if the hydrate calculation fails
   */
  @ParameterizedTest
  @ValueSource(doubles = {255.0, 271.0, 274.0, 290.0})
  void hydrateTemperatureDoesNotDependOnTheStart(double start) throws Exception {
    SystemInterface fluid = methanolBrine(start, 48.94, 0.858, "Mg++", 95.211, 7.22, 17.05);
    fluid.setHydrateCheck(true);
    new ThermodynamicOperations(fluid).hydrateFormationTemperature();
    assertEquals(271.1075, fluid.getTemperature(), 1.0e-3);
    assertEquals(3, fluid.getNumberOfPhases());
  }

  /**
   * With much methanol the search ended without a result, because the gas was lost just below 240 K and the hydrate
   * residual jumped past zero there.
   *
   * @throws Exception if the hydrate calculation fails
   */
  @Test
  void hydrateTemperatureWithHalfMethanol() throws Exception {
    SystemInterface fluid = methanolBrine(280.0, 60.0, 1.0, "Na+", 58.443, 10.0, 50.0);
    fluid.setHydrateCheck(true);
    new ThermodynamicOperations(fluid).hydrateFormationTemperature();
    assertEquals(239.9225, fluid.getTemperature(), 1.0e-3);
    assertEquals(3, fluid.getNumberOfPhases());
  }

  /** The gas fraction solves the Rachford-Rice equation, and stays inside its limits when no such solution exists. */
  @Test
  void gasFractionOfALiquid() {
    // 0.5 (3 - 1) / (1 + 2 V) + 0.5 (0.2 - 1) / (1 - 0.8 V) = 0 gives V = 0.375.
    assertEquals(0.375, TPmultiflash.solveGasFraction(new double[] {0.5, 0.5}, new double[] {3.0, 0.2}), 1.0e-9);
    assertEquals(0.99, TPmultiflash.solveGasFraction(new double[] {0.5, 0.5}, new double[] {3.0, 2.0}), 1.0e-9);
    assertEquals(1.0e-6, TPmultiflash.solveGasFraction(new double[] {0.5, 0.5}, new double[] {0.5, 0.2}), 1.0e-9);
  }
}

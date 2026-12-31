package neqsim.thermo.mixingrule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.NeqSimTest;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.saturationops.FreezingPointResult;

/**
 * Checks the composition-dependent SRK-CPA water–MEG pair (INTER row 7227) against binary water + MEG measurements and
 * one methane hydrate point.
 *
 * <p>
 * The pair has a water-rich limit {@code cpakijx_SRK = -0.1101} and a MEG-rich limit {@code cpakjix_SRK = -0.1386},
 * fitted to ASHRAE freezing points, Fujita and Kikuchi (1989) total pressures and Kamihama et al. (2012) boiling
 * temperatures (see {@code devtools/assess_srk_cpa_meg.py}). Each check has a regression value and a tolerance against
 * the measurement.
 * </p>
 *
 * @author HaidarAlg
 * @version 1.0
 */
class CpaWaterMegInteractionTest extends NeqSimTest {
  private static final double MW_WATER = 0.01801528;
  private static final double MW_MEG = 0.06206784;

  private static SystemInterface waterMeg(double temperature, double pressure, double megMassFraction) {
    SystemInterface fluid = new SystemSrkCPAstatoil(temperature, pressure);
    fluid.addComponent("water", (1.0 - megMassFraction) / MW_WATER);
    fluid.addComponent("MEG", megMassFraction / MW_MEG);
    fluid.setMixingRule(10);
    return fluid;
  }

  /**
   * The asymmetric water-MEG limits make rule 10 select the composition-dependent CPA rule, and the symmetric
   * {@code cpakij_SRK} entry keeps its value for rules that read it.
   */
  @Test
  void ruleTenSelectsCompositionDependentPair() {
    SystemInterface fluid = waterMeg(273.15, 1.0, 0.3);
    fluid.init(0);
    EosMixingRulesInterface rule = (EosMixingRulesInterface) fluid.getPhase(0).getMixingRule();
    assertEquals("classic-CPA_Tx", rule.getName());
    int water = fluid.getPhase(0).getComponent("water").getComponentNumber();
    int meg = fluid.getPhase(0).getComponent("MEG").getComponentNumber();
    assertEquals(-0.115, rule.getBinaryInteractionParameter(water, meg), 1e-12);
  }

  /**
   * Freezing point of water + MEG at 1 atm against ASHRAE Handbook 2017, ch. 31, Table 4. The previous symmetric pair
   * was 0.4-2.4 K too cold.
   *
   * @param megMassFraction MEG mass fraction
   * @param measuredC measured freezing point in degC
   * @param expectedK regression value in K
   * @throws Exception if the freezing-point flash fails
   */
  @ParameterizedTest
  @CsvSource({"0.10, -3.2, 269.6244", "0.30, -14.1, 258.7861", "0.40, -22.3, 250.7655", "0.60, -48.3, 224.6439"})
  void freezingPointMatchesAshrae(double megMassFraction, double measuredC, double expectedK) throws Exception {
    SystemInterface fluid = waterMeg(273.15 + measuredC, 1.01325, megMassFraction);
    fluid.setMultiPhaseCheck(true);
    fluid.setSolidPhaseCheck("water");
    FreezingPointResult result = new ThermodynamicOperations(fluid).freezingPointTemperatureFlashResult();
    assertTrue(result.isConverged());
    double calculated = result.getTemperature("K");
    assertEquals(expectedK, calculated, 0.01);
    assertEquals(273.15 + measuredC, calculated, 0.7);
  }

  /**
   * Bubble temperature at 101.3 kPa against Kamihama et al. (2012), J. Chem. Eng. Data 57, 339.
   *
   * @param waterMoleFraction liquid water mole fraction
   * @param measuredK measured bubble temperature in K
   * @param expectedK regression value in K
   * @throws Exception if the bubble-point flash fails
   */
  @ParameterizedTest
  @CsvSource({"0.104, 438.69, 438.6203", "0.250, 415.27, 414.9288", "0.501, 393.53, 394.0040",
      "0.797, 379.47, 380.2752"})
  void boilingTemperatureMatchesKamihama(double waterMoleFraction, double measuredK, double expectedK)
      throws Exception {
    SystemInterface fluid = new SystemSrkCPAstatoil(measuredK, 1.013);
    fluid.addComponent("water", waterMoleFraction);
    fluid.addComponent("MEG", 1.0 - waterMoleFraction);
    fluid.setMixingRule(10);
    new ThermodynamicOperations(fluid).bubblePointTemperatureFlash();
    assertEquals(expectedK, fluid.getTemperature(), 0.01);
    assertEquals(measuredK, fluid.getTemperature(), 1.0);
  }

  /**
   * Methane hydrate at 30 mass% MEG and 78.6 bara (Robinson and Ng 1986, measured 274.36 K). The previous pair gave
   * 273.31 K.
   *
   * @throws Exception if the hydrate flash fails
   */
  @Test
  void methaneHydrateWithThirtyPercentMeg() throws Exception {
    SystemInterface fluid = new SystemSrkCPAstatoil(274.36, 78.6);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("water", 0.7 / MW_WATER);
    fluid.addComponent("MEG", 0.3 / MW_MEG);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);
    new ThermodynamicOperations(fluid).hydrateFormationTemperature();
    assertEquals(273.7447, fluid.getTemperature(), 0.01);
    assertEquals(274.36, fluid.getTemperature(), 1.0);
  }

  /**
   * The pair is read in the INTER row's own component order, so adding MEG before water gives the same result.
   *
   * @throws Exception if a flash fails
   */
  @Test
  void resultsDoNotDependOnComponentOrder() throws Exception {
    double[] waterFirst = waterMegResults(false);
    double[] megFirst = waterMegResults(true);
    for (int i = 0; i < waterFirst.length; i++) {
      assertEquals(waterFirst[i], megFirst[i], 1e-6);
    }
  }

  /**
   * Checks that the fitted water–MEG pair gives practically the same ion-free hydrate temperature.
   *
   * @throws Exception if a hydrate flash fails
   */
  @Test
  void ionFreeElectrolyteCpaApproachesSrkCpaForWaterMeg() throws Exception {
    assertEquals(hydrate(new SystemSrkCPAstatoil(274.36, 78.6)), hydrate(new SystemElectrolyteCPAstatoil(274.36, 78.6)),
        0.01);
  }

  /**
   * The water–MEG pair selects the composition-dependent rule, but the TEG–methane limit remains the legacy symmetric
   * value even in the presence of MEG.
   */
  @Test
  void waterMegDoesNotActivateTegMethaneAsymmetry() {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(298.15, 60.0);
    fluid.addComponent("TEG", 0.35);
    fluid.addComponent("MEG", 0.02);
    fluid.addComponent("water", 0.02);
    fluid.addComponent("methane", 0.61);
    fluid.setMixingRule(10);
    fluid.init(0);
    PhaseInterface phase = fluid.getPhase(0);
    EosMixingRuleHandler.ClassicSRKT2x rule = (EosMixingRuleHandler.ClassicSRKT2x) phase.getMixingRule();
    int teg = phase.getComponent("TEG").getComponentNumber();
    int methane = phase.getComponent("methane").getComponentNumber();
    assertEquals(0.13, rule.getkij(phase, 298.15, teg, methane), 1e-12);
  }

  /**
   * Preserves the legacy Statoil e-CPA results in the dry TEG cases of Trancoso et al., Table 5 (DOI
   * 10.1021/acs.jced.2c00597, runs 4 and 9). The tighter values are model regressions, not measurement tolerances.
   *
   * @param temperature equilibrium temperature in kelvin
   * @param pressure absolute pressure in bar
   * @param teg feed mole fraction of TEG
   * @param water feed mole fraction of water
   * @param methane feed mole fraction of methane
   * @param measuredMethane measured liquid methane mole fraction
   * @param legacyMethane reference liquid methane mole fraction
   * @param legacyWater reference gas-phase water mole fraction
   */
  @ParameterizedTest
  @CsvSource({"298.35, 59.7, 0.3530, 0.0126, 0.6344, 0.0267, 0.02653869, 1.2364045e-5",
      "298.15, 124.7, 0.1959, 0.0067, 0.7974, 0.0460, 0.04653132, 7.1166197e-6"})
  void dryTegMethaneSolubilityDoesNotRegress(double temperature, double pressure, double teg, double water,
      double methane, double measuredMethane, double legacyMethane, double legacyWater) {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(temperature, pressure);
    fluid.addComponent("TEG", teg);
    fluid.addComponent("water", water);
    fluid.addComponent("methane", methane);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(2, fluid.getNumberOfPhases());
    double dissolvedMethane = fluid.getPhase("aqueous").getComponent("methane").getx();
    assertEquals(legacyMethane, dissolvedMethane, 1e-8);
    assertEquals(measuredMethane, dissolvedMethane, 0.02 * measuredMethane);
    assertEquals(legacyWater, fluid.getPhase("gas").getComponent("water").getx(), 1e-10);
  }

  private static double[] waterMegResults(boolean megFirst) throws Exception {
    String[] names = megFirst ? new String[] {"MEG", "water"} : new String[] {"water", "MEG"};
    double[] moles = megFirst ? new double[] {0.3 / MW_MEG, 0.7 / MW_WATER}
        : new double[] {0.7 / MW_WATER, 0.3 / MW_MEG};
    SystemInterface ice = new SystemSrkCPAstatoil(259.0, 1.01325);
    SystemInterface bubble = new SystemSrkCPAstatoil(393.5, 1.013);
    SystemInterface hydrate = new SystemSrkCPAstatoil(274.36, 78.6);
    if (!megFirst) {
      hydrate.addComponent("methane", 5.0);
    }
    for (int i = 0; i < names.length; i++) {
      ice.addComponent(names[i], moles[i]);
      bubble.addComponent(names[i], 0.5);
      hydrate.addComponent(names[i], moles[i]);
    }
    if (megFirst) {
      hydrate.addComponent("methane", 5.0);
    }
    ice.setMixingRule(10);
    ice.setMultiPhaseCheck(true);
    ice.setSolidPhaseCheck("water");
    double freezing = new ThermodynamicOperations(ice).freezingPointTemperatureFlashResult().getTemperature("K");
    bubble.setMixingRule(10);
    new ThermodynamicOperations(bubble).bubblePointTemperatureFlash();
    hydrate.setMixingRule(10);
    hydrate.setMultiPhaseCheck(true);
    hydrate.setHydrateCheck(true);
    new ThermodynamicOperations(hydrate).hydrateFormationTemperature();
    return new double[] {freezing, bubble.getTemperature(), hydrate.getTemperature()};
  }

  private static double hydrate(SystemInterface fluid) throws Exception {
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("water", 0.7 / MW_WATER);
    fluid.addComponent("MEG", 0.3 / MW_MEG);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);
    new ThermodynamicOperations(fluid).hydrateFormationTemperature();
    return fluid.getTemperature();
  }

}

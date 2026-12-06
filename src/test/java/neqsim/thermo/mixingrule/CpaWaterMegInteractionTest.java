package neqsim.thermo.mixingrule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.NeqSimTest;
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
}

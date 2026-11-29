package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;

/**
 * Audits the neutral-component dielectric convention and its electrostatic prefactors in the independent Kamps CO2-KCl
 * envelope.
 *
 * <p>
 * This test freezes current model semantics and quantifies a bounded water-only counterfactual. It does not change the
 * dielectric rule, remove a component from derivative bookkeeping, fit an interaction, or qualify the physical model.
 * </p>
 *
 * @author OpenAI
 * @version 1.0
 */
class FurstNeutralDielectricConventionAuditTest {
  private static final double WATER_MOLES_PER_KILOGRAM = 1.0 / 0.01801528;

  /**
   * Confirms that dissolved CO2 enters the default neutral molar-average dielectric and reports the resulting
   * long-range and Born prefactor shifts.
   *
   * @param temperature temperature in kelvin
   * @param pressure total pressure in bara
   * @param kclMolality KCl molality
   * @param co2Molality dissolved-CO2 molality used to construct the single aqueous state
   */
  @ParameterizedTest
  @CsvSource({"313.15, 4.0, 2.0, 0.05", "433.15, 94.0, 4.0, 1.0"})
  void neutralMembershipCouplesCo2ToElectrostaticPrefactors(double temperature, double pressure, double kclMolality,
      double co2Molality) {
    PhaseModifiedFurstElectrolyteEos phase = phase(fluid(temperature, pressure, kclMolality, co2Molality));

    int co2 = phase.getComponent("CO2").getComponentNumber();
    int water = phase.getComponent("water").getComponentNumber();
    int potassium = phase.getComponent("K+").getComponentNumber();
    int chloride = phase.getComponent("Cl-").getComponentNumber();

    double neutralMoles = 0.0;
    double neutralDielectricSum = 0.0;
    for (int component = 0; component < phase.getNumberOfComponents(); component++) {
      if (phase.getComponent(component).getIonicCharge() == 0) {
        double moles = phase.getComponent(component).getNumberOfMolesInPhase();
        neutralMoles += moles;
        neutralDielectricSum += moles * phase.getComponent(component).getDielectricConstant(temperature);
      }
    }

    double currentSolventDielectric = phase.getSolventDiElectricConstant();
    double expectedNeutralAverage = neutralDielectricSum / neutralMoles;
    double waterDielectric = phase.getComponent(water).getDielectricConstant(temperature);
    double co2Dielectric = phase.getComponent(co2).getDielectricConstant(temperature);

    assertEquals(expectedNeutralAverage, currentSolventDielectric,
        1.0e-12 * Math.max(1.0, Math.abs(expectedNeutralAverage)), "default dielectric includes every neutral species");
    assertTrue(co2Dielectric < waterDielectric, "CO2 and water dielectric ordering");
    assertTrue(currentSolventDielectric > co2Dielectric && currentSolventDielectric < waterDielectric,
        "CO2 lowers the current neutral-average dielectric relative to water-only");

    double pottelFactor = (1.0 - phase.getEpsIonic()) / (1.0 + phase.getEpsIonic() / 2.0);
    double waterOnlyEffectiveDielectric = 1.0 + (waterDielectric - 1.0) * pottelFactor;
    double currentEffectiveDielectric = phase.getDielectricConstant();
    assertEquals(1.0 + (currentSolventDielectric - 1.0) * pottelFactor, currentEffectiveDielectric,
        1.0e-12 * Math.max(1.0, Math.abs(currentEffectiveDielectric)), "Pottel dielectric closure");

    double longRangeCurrentOverWaterOnly = waterOnlyEffectiveDielectric / currentEffectiveDielectric;
    double bornMagnitudeCurrentOverWaterOnly = Math.abs(1.0 / currentSolventDielectric - 1.0)
        / Math.abs(1.0 / waterDielectric - 1.0);
    assertTrue(longRangeCurrentOverWaterOnly > 1.0,
        "neutral CO2 increases the inverse-dielectric long-range prefactor");
    assertTrue(bornMagnitudeCurrentOverWaterOnly < 1.0,
        "neutral CO2 decreases the magnitude of the Born solvent-dielectric factor");

    double co2PotassiumWij = phase.electrolyteMixingRule.getWij(co2, potassium, temperature);
    double co2ChlorideWij = phase.electrolyteMixingRule.getWij(co2, chloride, temperature);
    assertEquals(-2.2981e-4, co2PotassiumWij, 1.0e-12, "Onda-based CO2-K+ override");
    assertTrue(Double.isFinite(co2ChlorideWij), "CO2-Cl- interaction finite");

    System.out.printf(Locale.ROOT,
        "CO2_KCL_DIELECTRIC_AUDIT,T_K=%.2f,P_bara=%.2f,KCl_molal=%.6f,CO2_molal=%.6f,"
            + "eps_neutral_current=%.12g,eps_water_only=%.12g,eps_CO2=%.12g,"
            + "eps_effective_current=%.12g,eps_effective_water_only=%.12g,"
            + "LR_prefactor_current_over_water_only=%.12g,Born_factor_current_over_water_only=%.12g,"
            + "Wij_CO2_K=%.12g,Wij_CO2_Cl=%.12g%n",
        temperature, pressure, kclMolality, co2Molality, currentSolventDielectric, waterDielectric, co2Dielectric,
        currentEffectiveDielectric, waterOnlyEffectiveDielectric, longRangeCurrentOverWaterOnly,
        bornMagnitudeCurrentOverWaterOnly, co2PotassiumWij, co2ChlorideWij);
  }

  private static SystemInterface fluid(double temperature, double pressure, double kclMolality, double co2Molality) {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(temperature, pressure);
    fluid.addComponent("CO2", co2Molality);
    fluid.addComponent("water", WATER_MOLES_PER_KILOGRAM);
    fluid.addComponent("K+", kclMolality);
    fluid.addComponent("Cl-", kclMolality);
    fluid.setMixingRule(10);
    fluid.setForceSinglePhase(PhaseType.AQUEOUS);
    fluid.init(3);
    return fluid;
  }

  private static PhaseModifiedFurstElectrolyteEos phase(SystemInterface fluid) {
    return (PhaseModifiedFurstElectrolyteEos) fluid.getPhase(0);
  }
}

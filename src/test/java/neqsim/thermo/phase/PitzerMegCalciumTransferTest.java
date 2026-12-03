package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import neqsim.thermo.system.SystemPitzer;
import org.junit.jupiter.api.Test;

/**
 * Frozen 298.15 K mixed-solvent candidate screens for issue 5448. Candidate rows are local to each test phase.
 *
 * @author NeqSim
 * @version 1.0
 */
class PitzerMegCalciumTransferTest {
  private static final double MEG_KG_PER_MOL = 0.06206784;
  private static final double WATER_KG_PER_MOL = 0.01801528;
  private static final double CALCIUM_CHLORIDE_KG_PER_MOL = 0.110984;

  /** Checks the unmodified aqueous salt reference against Guendouzi et al., Table 9. */
  @Test
  void waterOnlyCalciumChlorideControls() {
    double[][] measured = {{0.5, 0.9756}, {1.5, 0.908}, {3.0, 0.750}};
    for (double[] point : measured) {
      PhasePitzer phase = calciumSolution(1.0, 0.0, point[0], "Cl-", 1.01325, 0.0, 0.0, 0.0);
      assertEquals(point[1], waterActivity(phase), 0.002, "CaCl2 mol/kg water = " + point[0]);
    }
  }

  /** Tests whether any constant MEG-Ca lambda and MEG-Ca-Cl zeta can represent both reserved Chapoy measurements. */
  @Test
  void fixedBrineRequiresDifferentEffectiveInteractionsAtTwoMegContents() {
    double[] lowMeg = compatibleChlorideInteraction(0.10, 0.882);
    double[] highMeg = compatibleChlorideInteraction(0.25, 0.834);
    assertTrue(lowMeg[1] < highMeg[0], "The intervals overlap: revisit the v1 calcium transfer assessment");
  }

  /**
   * Uses the calculated log-activity response to a unit lambda. At fixed m(Cl), zeta is indistinguishable from a lambda
   * increment of m(Cl) times zeta in this observable. The Table 5 uncertainty is +/-0.002 in water activity.
   *
   * @param megFraction MEG mass fraction in the final solution
   * @param measured observed water activity at 15 wt% CaCl2 in the starting brine
   * @return lower and upper bounds on the effective lambda, kg/mol
   */
  private static double[] compatibleChlorideInteraction(double megFraction, double measured) {
    double brineKg = 1.0 - megFraction;
    double waterKg = brineKg * 0.85;
    double calciumMol = brineKg * 0.15 / CALCIUM_CHLORIDE_KG_PER_MOL;
    double megMol = megFraction / MEG_KG_PER_MOL;
    double baseline = waterActivity(calciumSolution(waterKg, megMol, calciumMol, "Cl-", 1.01325, 0, 0, 0));
    double unitLambda = waterActivity(calciumSolution(waterKg, megMol, calciumMol, "Cl-", 1.01325, 1, 0, 0));
    double unitZeta = waterActivity(calciumSolution(waterKg, megMol, calciumMol, "Cl-", 1.01325, 0, 0, 1));
    double slope = Math.log(unitLambda / baseline);
    assertTrue(slope < 0.0);
    assertEquals(2 * calciumMol / waterKg * slope, Math.log(unitZeta / baseline), 1e-9);
    return new double[] {Math.log((measured + 0.002) / baseline) / slope,
        Math.log((measured - 0.002) / baseline) / slope};
  }

  /** Checks the dilute-limit projection of Sandengen's Ca and bicarbonate terms against independent Penha isobars. */
  @Test
  void projectedCarbonatePairDoesNotExplainMeasuredSolubilityShift() {
    // pCO2 in kPa, water-only and mixed-solvent solubilities in mmol/kg, salt-free MEG mass fraction.
    double[][] isobars = {{101.3, 8.95, 6.141, 0.191}, {161.3, 11.17, 7.251, 0.202}, {188.0, 12.34, 7.883, 0.202},
        {214.6, 13.14, 8.402, 0.202}};
    for (double[] isobar : isobars) {
      double pressureBar = isobar[0] / 100.0;
      // Move both measured solubilities two reported standard uncertainties toward agreement.
      double lowWaterQuotient = carbonateQuotient(pressureBar, 0.0, isobar[1] - 2 * 0.15);
      double highMixedQuotient = carbonateQuotient(pressureBar, isobar[3], isobar[2] + 2 * 0.15);
      assertTrue(highMixedQuotient > 0.0 && highMixedQuotient < lowWaterQuotient,
          "Incompatible with the frozen projection assessment at " + isobar[0] + " kPa");
    }
  }

  /**
   * Evaluates a(Ca) a(HCO3)^2 / a(w) on the bicarbonate-dominant dissolution basis; compare only at equal pCO2.
   *
   * @param pressureBar nominal CO2 pressure in bar
   * @param megFraction salt-free MEG mass fraction
   * @param solubility analytical CaCO3 in mmol per kg, treated on a kg mixed-solvent basis at this dilution
   * @return reduced dissolution activity quotient without the common gas term
   */
  private static double carbonateQuotient(double pressureBar, double megFraction, double solubility) {
    // First derivative of ln(gamma_water) = ln(1-w) + ln(gamma_solvent) at infinite ion dilution and zero MEG.
    double lambdaCa = (WATER_KG_PER_MOL * -1.0841 - MEG_KG_PER_MOL) / 2.0;
    double bicarbonateSlope = 3.4648 + 0.020977 * (298.15 - 298.0);
    double lambdaBicarbonate = (WATER_KG_PER_MOL * bicarbonateSlope - MEG_KG_PER_MOL) / 2.0;
    PhasePitzer phase = calciumSolution(1.0 - megFraction, megFraction / MEG_KG_PER_MOL, solubility / 1000.0, "HCO3-",
        pressureBar, lambdaCa, lambdaBicarbonate, 0.0);
    double ca = phase.getComponent(1).getMolality(phase) * phase.getActivityCoefficient(1);
    double bicarbonate = phase.getComponent(2).getMolality(phase) * phase.getActivityCoefficient(2);
    return ca * bicarbonate * bicarbonate / waterActivity(phase);
  }

  /**
   * Builds an isolated single liquid with the explicit aqueous PHREEQC scale-carbonate rows and test-only MEG terms.
   *
   * @param waterKg solvent water mass, kg
   * @param megMol amount of MEG, mol
   * @param calciumMol amount of Ca++, mol
   * @param anion chloride or bicarbonate
   * @param pressureBar pressure in bar absolute
   * @param lambdaCa test MEG-calcium lambda, kg/mol
   * @param lambdaAnion test MEG-anion lambda, kg/mol (zero for chloride by the v1 convention)
   * @param zeta test ternary coefficient, kg squared per mol squared
   * @return initialized aqueous phase
   */
  private static PhasePitzer calciumSolution(double waterKg, double megMol, double calciumMol, String anion,
      double pressureBar, double lambdaCa, double lambdaAnion, double zeta) {
    SystemPitzer system = new SystemPitzer(298.15, pressureBar);
    system.addComponent("water", 1.0);
    system.addComponent("water", waterKg / system.getComponent("water").getMolarMass() - 1.0);
    system.addComponent("Ca++", calciumMol);
    system.addComponent(anion, 2.0 * calciumMol);
    PhasePitzer phase = (PhasePitzer) system.getGeLiquidPhase();
    PitzerParameterDatasets.applyPhreeqcScaleCarbonate(phase);
    if (megMol > 0.0) {
      system.addComponent("MEG", megMol);
      phase.setLambda(3, 1, lambdaCa);
      phase.setLambda(3, 2, lambdaAnion);
      phase.setZeta(3, 1, 2, zeta);
      PitzerMegParameters.apply(phase);
    }
    system.setMixingRule("classic");
    system.init(0);
    system.setNumberOfPhases(1);
    system.setPhaseIndex(0, 1);
    system.setPhaseType(0, PhaseType.AQUEOUS);
    system.setBeta(0, 1.0);
    system.init(1);
    return phase;
  }

  /**
   * Extracts dimensionless water activity from the aqueous mole-fraction standard state.
   *
   * @param phase initialized Pitzer liquid with water at component index zero
   * @return water activity
   */
  private static double waterActivity(PhasePitzer phase) {
    return phase.getActivityCoefficient(0) * phase.getComponent(0).getx();
  }
}

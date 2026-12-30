package neqsim.thermodynamicoperations.flashops.saturationops;

import java.sql.ResultSet;
import java.sql.SQLException;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM;
import neqsim.thermo.phase.PhaseElectrolyteCPAstatoil;
import neqsim.thermo.phase.PhaseInterface;

/**
 * COMPSALT equilibrium expression shared by aqueous scale screening and ion dosing.
 *
 * @author ESOL
 * @version 1.0
 */
final class ScaleSaltEquilibrium {
  private static final Logger logger = LogManager.getLogger(ScaleSaltEquilibrium.class);
  private static final double LN_SR_CLAMP = 69.0;
  private static final double MIN_MOLALITY = 1e-30;
  final String name;
  final String first;
  final String second;
  private final double firstPower;
  private final double secondPower;
  private final double waterPower;
  private final double vDelta;
  private final double a, b, c, d, e;

  /**
   * Reads one mineral and its temperature/pressure correlation.
   *
   * @param row positioned COMPSALT record
   * @throws SQLException if the record cannot be read
   */
  ScaleSaltEquilibrium(ResultSet row) throws SQLException {
    name = row.getString("SaltName").trim();
    first = row.getString("ion1").trim();
    second = row.getString("ion2").trim();
    firstPower = row.getDouble("stoc1");
    secondPower = row.getDouble("stoc2");
    waterPower = row.getDouble("waterstoc");
    vDelta = row.getDouble("Vdelta");
    a = row.getDouble("Kspwater");
    b = row.getDouble("Kspwater2");
    c = row.getDouble("Kspwater3");
    d = row.getDouble("Kspwater4");
    e = row.getDouble("Kspwater5");
  }

  /**
   * Checks that the phase contains the species needed by this equilibrium.
   *
   * @param phase trial aqueous phase
   * @return whether the mineral can be evaluated
   */
  boolean applicable(PhaseInterface phase) {
    return phase.hasComponent(first) && phase.hasComponent(second) && phase.hasComponent("water")
        && (!"FeS".equals(name) || phase.hasComponent("H3O+"));
  }

  /**
   * Evaluates the effective equilibrium constant at the trial state, including the historical FeS pH convention.
   *
   * @param phase trial aqueous phase
   * @return pressure-corrected effective solubility product
   */
  double solubilityProduct(PhaseInterface phase) {
    double t = phase.getTemperature();
    double ksp;
    if ("NaCl".equals(name)) {
      ksp = 92.78 - 0.407 * t + 0.000747 * t * t;
    } else if ("CaCO3".equals(name)) {
      ksp = Math.pow(10.0, -171.9065 - 0.077993 * t + 2839.319 / t + 71.595 * Math.log10(t));
    } else if ("FeCO3".equals(name)) {
      ksp = Math.pow(10.0, -59.3498 - 0.041377 * t - 2.1963 / t + 24.5724 * Math.log10(t));
    } else {
      ksp = Math.exp(a / t + b + Math.log(t) * c + t * d + e / (t * t));
    }
    if ("FeS".equals(name)) {
      ksp *= phase.getComponent("H3O+").getx()
          / (phase.getComponent("water").getx() * phase.getComponent("water").getMolarMass());
    }
    if (Math.abs(vDelta) > 1e-10 && phase.getPressure() > 1.013) {
      double lnCorrection = -vDelta * (phase.getPressure() - 1.01325) / (83.1446 * t);
      ksp *= Math.exp(Math.max(-LN_SR_CLAMP, Math.min(LN_SR_CLAMP, lnCorrection)));
    }
    return ksp;
  }

  /**
   * Evaluates the saturation ratio for this phase on the native scale screening convention.
   *
   * @param phase trial aqueous phase
   * @param ksp effective solubility product evaluated on the same phase
   * @return activity product divided by the equilibrium constant, or NaN for invalid solvent or constant
   */
  double saturationRatio(PhaseInterface phase, double ksp) {
    int water = phase.getComponent("water").getComponentNumber();
    double solvent = phase.getComponent(water).getx() * phase.getComponent(water).getMolarMass();
    if (!(solvent > 0.0) || !(ksp > 0.0) || !Double.isFinite(ksp)) {
      return Double.NaN;
    }
    int i = phase.getComponent(first).getComponentNumber();
    int j = phase.getComponent(second).getComponentNumber();
    double m1 = phase.getComponent(i).getx() / solvent;
    double m2 = phase.getComponent(j).getx() / solvent;
    if ("hydromagnesite (3MgCO3-Mg(OH)2-3H2O)".equals(name)) {
      return computeHydromagnesiteSR(phase, m1, m2, i, j, water, solvent, firstPower, secondPower, ksp);
    }
    return computeSRLogSpace(phase, m1, m2, i, j, water, firstPower, secondPower, waterPower, ksp);
  }

  /**
   * Tells whether the activity coefficients of a phase are on the mole-fraction scale.
   *
   * <p>
   * These phases give the coefficient of an ion relative to infinite dilution in water, and that of water relative to
   * pure water, both for mole fractions. The solubility products in COMPSALT are for molalities, so the ion
   * coefficients must be converted.
   * </p>
   *
   * @param phase aqueous phase
   * @return true for electrolyte CPA in its Statoil and CPA-MM forms
   */
  private static boolean usesMoleFractionStandardStates(PhaseInterface phase) {
    // CPA-Advanced subclasses the Statoil phase; retain its existing scale convention.
    return phase.getClass() == PhaseElectrolyteCPAstatoil.class || phase instanceof PhaseElectrolyteCPAMM;
  }

  /**
   * Returns the coefficient that turns the molality of an ion into its activity.
   *
   * @param phase aqueous phase
   * @param ion component number of the ion
   * @param water component number of water
   * @return activity coefficient, on the molality scale for the phases that are converted
   */
  static double ionCoefficient(PhaseInterface phase, int ion, int water) {
    double gamma = phase.getActivityCoefficient(ion, water);
    // The electrolyte CPA reference is phi_i at infinite dilution in water, on the mole-fraction scale.
    // Since x_i = m_i M_water x_water, gamma_i(m) = x_water gamma_i(x).
    return usesMoleFractionStandardStates(phase) ? phase.getComponent(water).getx() * gamma : gamma;
  }

  /**
   * Returns the activity of the water that enters a hydrated mineral.
   *
   * @param phase aqueous phase
   * @param water component number of water
   * @return water activity relative to pure water, or the mole fraction for phases without such a coefficient
   */
  static double crystallizationWaterActivity(PhaseInterface phase, int water) {
    double activity = phase.getComponent(water).getx();
    if (usesMoleFractionStandardStates(phase) || phase.getComponent(water).calcActivity()) {
      activity *= phase.getActivityCoefficient(water, water);
    }
    return activity;
  }

  /**
   * Compute the saturation ratio (SR = IAP/Ksp) in log-space to avoid numerical underflow/overflow when ion molalities
   * or activity coefficients are very small or large.
   *
   * @param phase trial aqueous phase
   * @param m1 molality of ion 1 (mol/kg water)
   * @param m2 molality of ion 2 (mol/kg water)
   * @param compNumb1 component number of ion 1
   * @param compNumb2 component number of ion 2
   * @param waterCompNumb component number of water
   * @param stoc1 stoichiometric coefficient of ion 1
   * @param stoc2 stoichiometric coefficient of ion 2
   * @param waterstoc crystallization-water stoichiometry per mineral formula unit
   * @param ksp solubility product constant
   * @return saturation ratio (SR), clamped to [0, exp(LN_SR_CLAMP)]
   */
  private static double computeSRLogSpace(PhaseInterface phase, double m1, double m2, int compNumb1, int compNumb2,
      int waterCompNumb, double stoc1, double stoc2, double waterstoc, double ksp) {
    if (m1 < MIN_MOLALITY || m2 < MIN_MOLALITY) {
      return 0.0;
    }

    double gamma1 = ionCoefficient(phase, compNumb1, waterCompNumb);
    double gamma2 = ionCoefficient(phase, compNumb2, waterCompNumb);

    if (gamma1 <= 0.0 || gamma2 <= 0.0 || Double.isNaN(gamma1) || Double.isNaN(gamma2) || Double.isInfinite(gamma1)
        || Double.isInfinite(gamma2)) {
      logger.warn("Invalid activity coefficient: gamma1=" + gamma1 + ", gamma2=" + gamma2);
      return 0.0;
    }

    // Compute ln(IAP) = stoc1*ln(gamma1*m1) + stoc2*ln(gamma2*m2)
    double lnIAP = stoc1 * Math.log(gamma1 * m1) + stoc2 * Math.log(gamma2 * m2);
    if (waterstoc > 0.0) {
      double waterActivity = crystallizationWaterActivity(phase, waterCompNumb);
      if (!(waterActivity > 0.0) || !Double.isFinite(waterActivity)) {
        return 0.0;
      }
      lnIAP += waterstoc * Math.log(waterActivity);
    }
    double lnKsp = Math.log(ksp);
    double lnSR = lnIAP - lnKsp;

    // Clamp to prevent extreme values
    if (lnSR < -LN_SR_CLAMP) {
      return 0.0;
    } else if (lnSR > LN_SR_CLAMP) {
      return Math.exp(LN_SR_CLAMP);
    }
    return Math.exp(lnSR);
  }

  /**
   * Compute the saturation ratio for hydromagnesite in log-space. Hydromagnesite (3MgCO3-Mg(OH)2-3H2O) has a complex
   * IAP involving four ion terms.
   *
   * @param phase trial aqueous phase
   * @param m1 molality of Mg++ (mol/kg water)
   * @param m2 molality of CO3-- (mol/kg water)
   * @param compNumb1 component number of Mg++
   * @param compNumb2 component number of CO3--
   * @param waterCompNumb component number of water
   * @param waterDenom denominator for molality conversion (xWater * MWwater)
   * @param stoc1 stoichiometric coefficient of Mg++ (4)
   * @param stoc2 stoichiometric coefficient of CO3-- (3)
   * @param ksp solubility product constant
   * @return saturation ratio (SR), clamped to [0, exp(LN_SR_CLAMP)]
   */
  private static double computeHydromagnesiteSR(PhaseInterface phase, double m1, double m2, int compNumb1,
      int compNumb2, int waterCompNumb, double waterDenom, double stoc1, double stoc2, double ksp) {
    if (m1 < MIN_MOLALITY || m2 < MIN_MOLALITY) {
      return 0.0;
    }

    // Crystallization water uses a pure-liquid reference in electrolyte CPA, not a solute molality.
    double waterFactor = phase.getComponent(waterCompNumb).getx();
    if (!usesMoleFractionStandardStates(phase)) {
      waterFactor /= waterDenom;
    }
    if (!phase.hasComponent("OH-")) {
      return 0.0;
    }
    double m4 = phase.getComponent("OH-").getx() / waterDenom;
    if (waterFactor < MIN_MOLALITY || m4 < MIN_MOLALITY) {
      return 0.0;
    }

    double gamma1 = ionCoefficient(phase, compNumb1, waterCompNumb);
    double gamma2 = ionCoefficient(phase, compNumb2, waterCompNumb);
    double gamma3 = phase.getActivityCoefficient(waterCompNumb, waterCompNumb);
    int ohCompNumb = phase.getComponent("OH-").getComponentNumber();
    double gamma4 = ionCoefficient(phase, ohCompNumb, waterCompNumb);

    if (gamma1 <= 0.0 || gamma2 <= 0.0 || gamma3 <= 0.0 || gamma4 <= 0.0) {
      return 0.0;
    }

    double lnIAP = stoc1 * Math.log(gamma1 * m1) + stoc2 * Math.log(gamma2 * m2) + 3.0 * Math.log(gamma3 * waterFactor)
        + 2.0 * Math.log(gamma4 * m4);
    double lnKsp = Math.log(ksp);
    double lnSR = lnIAP - lnKsp;

    if (lnSR < -LN_SR_CLAMP) {
      return 0.0;
    } else if (lnSR > LN_SR_CLAMP) {
      return Math.exp(LN_SR_CLAMP);
    }
    return Math.exp(lnSR);
  }

}

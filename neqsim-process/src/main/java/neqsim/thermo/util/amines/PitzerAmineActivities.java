package neqsim.thermo.util.amines;

import java.util.Arrays;
import neqsim.thermo.phase.PhasePitzer;
import neqsim.thermo.phase.PitzerAttenuation;
import neqsim.thermo.util.amines.AmineSystem.AmineType;

/**
 * Molal Pitzer excess Gibbs energy and its derivatives for one aqueous amine. The ordered sums and the H+ reference
 * follow Ermatchkov, Pérez-Salado Kamps and Maurer (2006), Appendix I, https://doi.org/10.1021/ie0604270. The fitted
 * neutral-ion strength dependence and repeated-ion triplets differ from the generic salt catalog. Each instance is
 * scratch storage for one speciation solve.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
final class PitzerAmineActivities implements AmineActivities {
  // Put the four carbon-free species first so unloaded solvent can be solved without trace carbon.
  static final int HYDROGEN = 0;
  static final int HYDROXIDE = 1;
  static final int AMINE = 2;
  static final int PROTONATED = 3;
  static final int CO2 = 4;
  static final int BICARBONATE = 5;
  static final int CARBONATE = 6;
  static final int CARBAMATE = 7;
  static final double WATER_KG_PER_MOL = 0.01801528;
  private static final int[] CHARGE_SQUARED = {1, 1, 0, 1, 0, 1, 4, 1};
  private final double[] logGamma = new double[8];
  private final double[] molality = new double[8];
  private final boolean primary;
  private final double inverseT;
  private final double aPhi;
  private double excess;
  private double strengthDerivative;
  private double attenuation;
  private double derivative;
  private double ionicStrength;

  /**
   * Sets the common NeqSim Pitzer water reference and the solvent parameter family.
   *
   * @param type MEA or MDEA
   * @param temperature temperature in K
   */
  PitzerAmineActivities(AmineType type, double temperature) {
    primary = type == AmineType.MEA;
    inverseT = 1.0 / temperature;
    aPhi = PhasePitzer.getDebyeHuckelAphi(temperature);
  }

  /**
   * Evaluates the derivative with respect to each solute and the solvent at the same composition.
   *
   * @param logMolality natural logs of active molalities, referenced to 1 mol/kg of free water
   * @return natural log of water activity
   */
  @Override
  public double evaluate(double[] logMolality) {
    Arrays.fill(logGamma, 0.0);
    ionicStrength = 0.0;
    for (int i = 0; i < logMolality.length; i++) {
      molality[i] = Math.exp(logMolality[i]);
      ionicStrength += 0.5 * CHARGE_SQUARED[i] * molality[i];
    }
    double root = Math.sqrt(ionicStrength);
    double b = 1.2;
    double logarithm = Math.log1p(b * root);
    // G^ex/(RT kg water) and its partial derivative with respect to I.
    excess = -4.0 * aPhi * ionicStrength * logarithm / b;
    strengthDerivative = -2.0 * aPhi * (root / (1.0 + b * root) + 2.0 * logarithm / b);
    if (primary) {
      meaInteractions();
    } else {
      attenuation = PitzerAttenuation.value(2.0 * root);
      derivative = PitzerAttenuation.scaledDerivative(2.0 * root) / ionicStrength;
      mdeaInteractions();
    }
    // Solvent derivative, including the ideal molal contribution and all implicit I dependence.
    double solvent = excess;
    for (int i = 0; i < logMolality.length; i++) {
      logGamma[i] += 0.5 * CHARGE_SQUARED[i] * strengthDerivative;
      solvent -= molality[i] * (1.0 + logGamma[i]);
    }
    return WATER_KG_PER_MOL * solvent;
  }

  /**
   * Adds Wagner et al. (2013), Table 13, https://doi.org/10.1021/je301030z. Coefficients use T in K, fitted at 313 to
   * 393 K. Unlisted virials are zero within this specific regression.
   */
  private void meaInteractions() {
    pair(AMINE, AMINE, -0.06998 + 30.55 * inverseT, 0.0);
    pair(CO2, PROTONATED, -0.06982 + 42.08 * inverseT, 0.0);
    pair(CO2, CARBAMATE, 0.29872 - 49.92 * inverseT, 0.0);
    pair(AMINE, PROTONATED, -0.02361 + 50.94 * inverseT, 0.0);
    pair(AMINE, CARBAMATE, 0.22865 - 104.45 * inverseT, 0.0);
    pair(BICARBONATE, PROTONATED, 0.04352 - 14.39 * inverseT, 0.0);
    pair(PROTONATED, CARBAMATE, 0.19653 - 44.05 * inverseT, 0.0);
    triple(CO2, BICARBONATE, PROTONATED, -0.02131 + 5.888 * inverseT);
  }

  /**
   * Adds Ermatchkov et al. (2006), Table 4, set II, 313 to 413 K. In particular the neutral MDEA/bicarbonate
   * interaction also has a nonzero beta1.
   */
  private void mdeaInteractions() {
    pair(CO2, PROTONATED, -0.35768 + 115.81 * inverseT, 0.0);
    pair(AMINE, BICARBONATE, -0.41932 + 188.06 * inverseT, 0.37998 - 100.93 * inverseT);
    pair(AMINE, CARBONATE, -0.070261 + 61.638 * inverseT, 0.0);
    pair(PROTONATED, BICARBONATE, 0.12200 - 31.004 * inverseT, 2.0452 - 606.01 * inverseT);
    pair(PROTONATED, CARBONATE, 0.11972, 1.5220 - 745.62 * inverseT);
    triple(PROTONATED, BICARBONATE, BICARBONATE, 0.00013069);
    triple(PROTONATED, CARBONATE, CARBONATE, -0.0049667);
    triple(CO2, PROTONATED, BICARBONATE, 0.0079139 - 2.7936 * inverseT);
  }

  /**
   * Adds both permutations of an unlike pair or one self interaction, including the chain rule for g(2 sqrt(I)).
   *
   * @param i first species
   * @param j second species
   * @param beta0 constant term in kg/mol
   * @param beta1 attenuated term in kg/mol
   */
  private void pair(int i, int j, double beta0, double beta1) {
    double count = i == j ? 1.0 : 2.0;
    double coefficient = count * (beta0 + beta1 * attenuation);
    double product = molality[i] * molality[j];
    excess += coefficient * product;
    strengthDerivative += count * beta1 * derivative * product;
    logGamma[i] += coefficient * molality[j];
    logGamma[j] += coefficient * molality[i];
  }

  /**
   * Adds the six distinct permutations or three when the final two indices coincide.
   *
   * @param i first species, distinct from both others
   * @param j second species
   * @param k third species
   * @param mu third virial coefficient in kg squared per mol squared
   */
  private void triple(int i, int j, int k, double mu) {
    double coefficient = (j == k ? 3.0 : 6.0) * mu;
    excess += coefficient * molality[i] * molality[j] * molality[k];
    logGamma[i] += coefficient * molality[j] * molality[k];
    logGamma[j] += coefficient * molality[i] * molality[k];
    logGamma[k] += coefficient * molality[i] * molality[j];
  }

  /**
   * Reads a species concentration after evaluation.
   *
   * @param species index
   * @return mol/kg of free water
   */
  @Override
  public double molality(int species) {
    return molality[species];
  }

  /**
   * Reads a solute chemical potential contribution after evaluation.
   *
   * @param species index
   * @return natural log of the molal activity coefficient
   */
  @Override
  public double logGamma(int species) {
    return logGamma[species];
  }

  /**
   * Reads the most recent ionic strength.
   *
   * @return ionic strength in mol/kg of free water
   */
  @Override
  public double ionicStrength() {
    return ionicStrength;
  }
}

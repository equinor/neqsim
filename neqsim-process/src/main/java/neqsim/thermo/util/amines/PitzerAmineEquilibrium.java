package neqsim.thermo.util.amines;

import static neqsim.thermo.util.amines.PitzerAmineActivities.AMINE;
import static neqsim.thermo.util.amines.PitzerAmineActivities.BICARBONATE;
import static neqsim.thermo.util.amines.PitzerAmineActivities.CARBAMATE;
import static neqsim.thermo.util.amines.PitzerAmineActivities.CARBONATE;
import static neqsim.thermo.util.amines.PitzerAmineActivities.CO2;
import static neqsim.thermo.util.amines.PitzerAmineActivities.HYDROGEN;
import static neqsim.thermo.util.amines.PitzerAmineActivities.HYDROXIDE;
import static neqsim.thermo.util.amines.PitzerAmineActivities.PROTONATED;
import static neqsim.thermo.util.amines.PitzerAmineActivities.WATER_KG_PER_MOL;

import java.util.function.DoubleUnaryOperator;
import org.ejml.data.DMatrixRMaj;
import org.ejml.dense.row.CommonOps_DDRM;
import neqsim.thermo.util.amines.AmineSystem.AmineType;
import neqsim.thermo.util.humidair.HumidAir;
import neqsim.util.constants.PhysicalConstants;

/**
 * Speciation and CO2 fugacity over aqueous MEA or MDEA on a molal Pitzer basis. This is an isothermal liquid
 * calculation at specified total loading. It does not flash the gas, predict rates or compute caloric properties.
 * Compare its fugacity with gas-phase yCO2 times the fugacity coefficient times absolute pressure.
 *
 * <p>
 * Sources: Wagner et al. (2013), J. Chem. Eng. Data 58, 883–895, Tables 9–13, https://doi.org/10.1021/je301030z (MEA),
 * and Ermatchkov et al. (2006), Ind. Eng. Chem. Res. 45, 6081–6091, set II and Appendix I,
 * https://doi.org/10.1021/ie0604270 (MDEA). Interaction fits start at 313 K. MEA carbamate formation above 333 K
 * extrapolates the equilibrium constant as in Wagner. The numerical input limits are not accuracy guarantees.
 * Concentrated, rich MDEA under methane can have large errors. See the amine solubility guide for comparisons.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class PitzerAmineEquilibrium {
  /**
   * Maximum loading used for direct and inverse calculations. The MEA fit can turn over outside the measured
   * composition range. Keep only the increasing branch, with margin across the temperature range.
   *
   * @param type MEA or MDEA
   * @return upper numerical bound in mol CO2 per mol amine
   */
  public static double maximumLoading(AmineType type) {
    if (type == AmineType.MEA) {
      return 0.80;
    }
    if (type == AmineType.MDEA) {
      return 1.20;
    }
    throw new IllegalArgumentException("Pitzer CO2 equilibrium requires MEA or MDEA without promoters");
  }

  /** Choice of liquid activity model for the common reaction balances. */
  enum Model {
    PITZER, CPA_MM, CPA_MM_FITTED
  }

  private final AmineActivities activities;
  private final double totalAmine;
  private final double totalCarbon;
  private final double logWaterK;
  private final double logCarbonK;
  private final double logBicarbonateK;
  private final double logAmineK;
  private final double logCarbamateK;
  private final double henryBar;
  private final int size;
  private double logWaterActivity;
  private double freeWater;
  private int iterations;

  /**
   * A single liquid state. All species concentrations and ionic strength use mol per kg of remaining free water.
   * Multiply by freeWaterKg to obtain moles per kg of initial water. The pH uses the fitted single-ion convention.
   *
   * @param co2FugacityBar CO2 fugacity in bar
   * @param pH negative base-ten logarithm of hydrogen ion activity
   * @param waterActivity water activity relative to pure liquid
   * @param freeWaterKg kg of remaining water per kg of initial water
   * @param ionicStrength ionic strength
   * @param freeAmine unprotonated amine
   * @param protonatedAmine MEAH+ or MDEAH+
   * @param molecularCO2 free dissolved CO2
   * @param bicarbonate HCO3-
   * @param carbonate CO3(2-)
   * @param carbamate MEACOO-, exactly zero for MDEA
   * @param hydrogen H+
   * @param hydroxide OH-
   * @param iterations accepted Newton steps
   * @param maxLogResidual largest absolute natural-log reaction or balance residual
   */
  public record Result(double co2FugacityBar, double pH, double waterActivity, double freeWaterKg, double ionicStrength,
      double freeAmine, double protonatedAmine, double molecularCO2, double bicarbonate, double carbonate,
      double carbamate, double hydrogen, double hydroxide, int iterations, double maxLogResidual) {
  }

  /**
   * Calculates liquid equilibrium, including amine hydrolysis in an initially carbon-free solvent.
   *
   * @param type MEA or MDEA
   * @param temperatureK temperature in K, 293.15 to 393.15
   * @param pressureBar total absolute pressure in bar, 0.1 to 100
   * @param amineMassFraction kg amine per kg of CO2-free solvent, 0.10 to 0.35 for MEA or 0.50 for MDEA
   * @param loading mol total CO2 per mol amine, 0 to 0.80 for MEA or 1.20 for MDEA
   * @return equilibrated liquid on a one kg initial water basis
   * @throws IllegalArgumentException for unsupported feeds or nonfinite or out-of-range inputs
   * @throws IllegalStateException when the equilibrium equations do not converge
   */
  public static Result calculate(AmineType type, double temperatureK, double pressureBar, double amineMassFraction,
      double loading) {
    return speciate(type, temperatureK, pressureBar, amineMassFraction, loading, Model.PITZER);
  }

  /**
   * Solves the same molal reaction balances with either liquid model.
   *
   * @param type amine identity
   * @param temperatureK temperature in K
   * @param pressureBar pressure in bara
   * @param amineMassFraction unloaded mass fraction
   * @param loading total CO2 per mole of amine
   * @param model liquid activity model
   * @return equilibrium species and fugacity
   */
  static Result speciate(AmineType type, double temperatureK, double pressureBar, double amineMassFraction,
      double loading, Model model) {
    double limit = maximumLoading(type);
    double maxFraction = type == AmineType.MEA ? 0.35 : 0.50;
    if (!(temperatureK >= 293.15 && temperatureK <= 393.15 && pressureBar >= 0.1 && pressureBar <= 100.0
        && amineMassFraction >= 0.10 && amineMassFraction <= maxFraction && loading >= 0.0 && loading <= limit)) {
      throw new IllegalArgumentException("Expected 293.15-393.15 K, 0.1-100 bara, amine mass fraction 0.10 to "
          + maxFraction + " and CO2 loading 0 to " + limit);
    }
    return new PitzerAmineEquilibrium(type, temperatureK, pressureBar, amineMassFraction, loading, model).solve();
  }

  /**
   * Inverts the isothermal liquid isotherm for an imposed gas CO2 fugacity.
   *
   * @param type MEA or MDEA
   * @param temperatureK temperature in K
   * @param pressureBar total absolute pressure in bar
   * @param amineMassFraction amine mass fraction on a CO2-free basis
   * @param fugacityBar nonnegative CO2 fugacity in bar
   * @return loading in mol total CO2 per mol amine
   * @throws IllegalArgumentException if the state or target is outside the supported range
   */
  public static double loadingAtFugacity(AmineType type, double temperatureK, double pressureBar,
      double amineMassFraction, double fugacityBar) {
    return equilibriumLoading(type, temperatureK, pressureBar, amineMassFraction, maximumLoading(type),
        loading -> fugacityBar);
  }

  /**
   * Matches liquid fugacity to the gas remaining after a finite transfer of CO2. The gas function must return a
   * continuous non-increasing fugacity over the permitted inventory. The bracket never extrapolates beyond the
   * available carbon. Bisection every third step prevents stagnation of the secant at a steep part of the isotherm.
   *
   * @param type MEA or MDEA
   * @param temperatureK common temperature in K
   * @param pressureBar total pressure in bara
   * @param amineMassFraction amine mass fraction excluding CO2
   * @param availableLoading maximum mol CO2 per mol amine from the combined gas and liquid feed
   * @param gasFugacityBar gas CO2 fugacity in bar as a function of liquid loading
   * @return equilibrium loading in mol CO2 per mol amine
   * @throws IllegalArgumentException for invalid inputs or an equilibrium outside the supported loading range
   * @throws IllegalStateException if the fugacity match fails to converge
   */
  public static double equilibriumLoading(AmineType type, double temperatureK, double pressureBar,
      double amineMassFraction, double availableLoading, DoubleUnaryOperator gasFugacityBar) {
    if (!Double.isFinite(availableLoading) || availableLoading < 0.0) {
      throw new IllegalArgumentException("Expected finite nonnegative CO2 inventory");
    }
    DoubleUnaryOperator residual = loading -> {
      double vapour = gasFugacityBar.applyAsDouble(loading);
      if (!Double.isFinite(vapour) || vapour < 0.0) {
        throw new IllegalArgumentException("Expected finite nonnegative gas CO2 fugacity in bar");
      }
      return calculate(type, temperatureK, pressureBar, amineMassFraction, loading).co2FugacityBar() - vapour;
    };
    double lower = 0.0;
    double upper = Math.min(maximumLoading(type), availableLoading);
    double lowValue = residual.applyAsDouble(lower);
    if (lowValue == 0.0) {
      return lower;
    }
    double highValue = residual.applyAsDouble(upper);
    if (highValue < 0.0) {
      throw new IllegalArgumentException("CO2 equilibrium lies beyond the available or supported loading");
    }
    double tolerance = 1e-11 * Math.min(1.0, -lowValue);
    for (int step = 1; step <= 120; step++) {
      double weight = step % 3 == 0 ? 0.5 : -lowValue / (highValue - lowValue);
      double candidate = lower + weight * (upper - lower);
      double difference = residual.applyAsDouble(candidate);
      if (Math.abs(difference) <= tolerance) {
        return candidate;
      }
      if (difference < 0.0) {
        lower = candidate;
        lowValue = difference;
      } else {
        upper = candidate;
        highValue = difference;
      }
    }
    throw new IllegalStateException("Pitzer contact did not close the CO2 fugacity balance");
  }

  /**
   * Prepares the equilibrium constants on the 1 mol/kg standard state. Natural logs use T in kelvin.
   *
   * @param type MEA or MDEA
   * @param t temperature in K
   * @param pressure total pressure in bara
   * @param fraction unloaded amine mass fraction
   * @param loading CO2/amine molar ratio
   * @param model liquid activity model
   */
  private PitzerAmineEquilibrium(AmineType type, double t, double pressure, double fraction, double loading,
      Model model) {
    boolean mea = type == AmineType.MEA;

    // Molar masses in kg/mol from NeqSim COMP.csv, matching the process feed.
    totalAmine = fraction / ((1.0 - fraction) * (mea ? 0.0610831 : 0.1191632));
    totalCarbon = loading * totalAmine;
    size = loading == 0.0 ? 4 : (mea ? 8 : 7);
    activities = model == Model.PITZER ? new PitzerAmineActivities(type, t)
        : new CpaAmineActivities(type, t, pressure, size, model == Model.CPA_MM_FITTED);
    double logT = Math.log(t);
    // Wagner Table 9, I-V. K_IV is for protonated amine dissociation. For MDEA use Kamps and Maurer (1996),
    // https://doi.org/10.1021/je960141+ as tabulated by Dicko et al. (2010),
    // https://doi.org/10.1016/j.fluid.2009.11.012.
    logWaterK = 140.932 - 13445.9 / t - 22.4773 * logT;
    logCarbonK = -1203.01 + 68359.6 / t + 188.444 * logT - 0.206424 * t - 4712910.0 / (t * t);
    logBicarbonateK = 175.36 - 7230.6 / t - 30.6509 * logT + 0.01315 * t - 372805.0 / (t * t);
    logAmineK = mea ? -1.73782 - 6092.85 / t + 0.001157 * t : -79.474 - 819.7 / t + 10.9756 * logT;
    logCarbamateK = mea ? -5.9680 + 2888.6 / t : Double.NEGATIVE_INFINITY;
    // Wagner Eq. 2 and Table 10: MPa to bar. V at infinite dilution in cm3/mol from Villafáfila García (2005),
    // Measurement and Modeling of Scaling Minerals, Eq. 2-23. One bar cm3 is 0.1 J.
    double volume = 77.83350021 - 0.3278959231 * t + 0.0005948558514 * t * t;
    double deltaBar = pressure - HumidAir.saturationPressureWater(t) * 1e-5;
    henryBar = 10.0 * Math
        .exp(192.876 - 9624.4 / t - 28.749 * logT + 0.01441 * t + 0.1 * volume * deltaBar / (PhysicalConstants.R * t));
  }

  /**
   * Brackets charge balance for an ideal initial estimate. For a specified H+ concentration, free amine and bicarbonate
   * scale with their respective non-carbamate inventories. Thus carbamate x satisfies x = k (A - x)(C - x). Use the
   * smaller root in cancellation-free form. Only the initial estimate assumes unit activity coefficients and neglects
   * water consumption.
   *
   * @return natural logs of nonzero starting molalities
   */
  private double[] initialEstimate() {
    double lower = -40.0;
    double upper = 0.0;
    double[] m = new double[8];
    for (int iteration = 0; iteration < 36; iteration++) {
      double logH = 0.5 * (lower + upper);
      double protonation = Math.exp(logH - logAmineK);
      double molecular = Math.exp(logH - logCarbonK);
      double carbonate = Math.exp(logBicarbonateK - logH);
      double denominator = 1.0 + molecular + carbonate;
      double k = Math.exp(logCarbamateK) / ((1.0 + protonation) * denominator);
      double sum = 1.0 + k * (totalAmine + totalCarbon);
      m[CARBAMATE] = 2.0 * k * totalAmine * totalCarbon
          / (sum + Math.sqrt(sum * sum - 4.0 * k * k * totalAmine * totalCarbon));
      m[AMINE] = (totalAmine - m[CARBAMATE]) / (1.0 + protonation);
      m[PROTONATED] = protonation * m[AMINE];
      m[BICARBONATE] = (totalCarbon - m[CARBAMATE]) / denominator;
      m[CO2] = molecular * m[BICARBONATE];
      m[CARBONATE] = carbonate * m[BICARBONATE];
      m[HYDROGEN] = Math.exp(logH);
      m[HYDROXIDE] = Math.exp(logWaterK - logH);
      if (m[HYDROGEN] + m[PROTONATED] > m[HYDROXIDE] + m[BICARBONATE] + 2.0 * m[CARBONATE] + m[CARBAMATE]) {
        upper = logH;
      } else {
        lower = logH;
      }
    }
    double[] start = new double[size];
    for (int i = 0; i < size; i++) {
      start[i] = Math.log(m[i]);
    }
    return start;
  }

  /**
   * Solves the small coupled system in log molalities. A backtracked Newton step keeps all active species positive and
   * must decrease the largest log error. No unconverged or ideal estimate is returned.
   *
   * @return converged speciation
   */
  private Result solve() {
    double[] state = initialEstimate();
    double error = refine(state);
    if (!(error < 1e-10)) {
      throw new IllegalStateException("Amine speciation failed, maximum log residual " + error);
    }
    double fugacity = henryBar * activities.molality(CO2) * Math.exp(activities.logGamma(CO2));
    double ph = -(state[HYDROGEN] + activities.logGamma(HYDROGEN)) / Math.log(10.0);
    return new Result(fugacity, ph, Math.exp(logWaterActivity), freeWater, activities.ionicStrength(),
        activities.molality(AMINE), activities.molality(PROTONATED), activities.molality(CO2),
        activities.molality(BICARBONATE), activities.molality(CARBONATE), activities.molality(CARBAMATE),
        activities.molality(HYDROGEN), activities.molality(HYDROXIDE), iterations, error);
  }

  /**
   * Updates the current estimate in place at the requested concentration.
   *
   * @param state current log molalities
   * @return final maximum absolute log discrepancy
   */
  private double refine(double[] state) {
    double[] trial = new double[size];
    double[] probe = new double[size];
    DMatrixRMaj jacobian = new DMatrixRMaj(size, size);
    DMatrixRMaj residual = new DMatrixRMaj(size, 1);
    DMatrixRMaj step = new DMatrixRMaj(size, 1);
    double error = evaluate(state, residual.data);
    for (int iteration = 0; iteration < 30 && error >= 1e-10; iteration++) {
      // Forward differences in log space give the same relative perturbation for trace and bulk species.
      double delta = 1e-6;
      for (int j = 0; j < size; j++) {
        double saved = state[j];
        state[j] += delta;
        evaluate(state, probe);
        state[j] = saved;
        for (int i = 0; i < size; i++) {
          jacobian.set(i, j, (probe[i] - residual.data[i]) / delta);
        }
      }
      if (!CommonOps_DDRM.solve(jacobian, residual, step)) {
        break;
      }
      // Do not exponentiate a near-singular Newton direction. Bound the trial change to four log units.
      double factorLimit = 1.0;
      for (double change : step.data) {
        factorLimit = Math.min(factorLimit, 4.0 / Math.abs(change));
      }
      double candidate = Double.POSITIVE_INFINITY;
      for (double factor = factorLimit; factor >= 1e-6; factor *= 0.5) {
        for (int i = 0; i < size; i++) {
          trial[i] = state[i] - factor * step.data[i];
        }
        candidate = evaluate(trial, probe);
        if (candidate < error) {
          break;
        }
      }
      if (!(candidate < error)) {
        break;
      }
      iterations++;
      error = candidate;
      System.arraycopy(trial, 0, state, 0, size);
      System.arraycopy(probe, 0, residual.data, 0, size);
    }
    return error;
  }

  /**
   * Evaluates reaction quotients and charge and material balances using the same iterate. On the H+ convention each
   * hydroxide, bicarbonate and carbonate consumes one water. Carbamate formation from bicarbonate returns it.
   *
   * @param state natural logs of active molalities
   * @param residual destination for log discrepancies
   * @return infinity norm
   */
  private double evaluate(double[] state, double[] residual) {
    logWaterActivity = activities.evaluate(state);
    double hydroxide = activities.molality(HYDROXIDE);
    double bicarbonate = activities.molality(BICARBONATE);
    double carbonate = activities.molality(CARBONATE);
    double carbamate = activities.molality(CARBAMATE);
    double protonated = activities.molality(PROTONATED);
    freeWater = 1.0 / (1.0 + WATER_KG_PER_MOL * (hydroxide + bicarbonate + carbonate));
    double logH = state[HYDROGEN] + activities.logGamma(HYDROGEN);
    double logAmine = state[AMINE] + activities.logGamma(AMINE);
    // H2O = H+ + OH- and AH+ = A + H+.
    residual[0] = logH + state[HYDROXIDE] + activities.logGamma(HYDROXIDE) - logWaterActivity - logWaterK;
    residual[1] = logH + logAmine - state[PROTONATED] - activities.logGamma(PROTONATED) - logAmineK;
    residual[2] = Math.log(freeWater * (activities.molality(AMINE) + protonated + carbamate) / totalAmine);
    residual[3] = Math
        .log((activities.molality(HYDROGEN) + protonated) / (hydroxide + bicarbonate + 2.0 * carbonate + carbamate));
    if (size > CO2) {
      // CO2 + H2O = H+ + HCO3- and HCO3- = H+ + CO3(2-).
      double logBicarbonate = state[BICARBONATE] + activities.logGamma(BICARBONATE);
      residual[4] = logH + logBicarbonate - state[CO2] - activities.logGamma(CO2) - logWaterActivity - logCarbonK;
      residual[5] = logH + state[CARBONATE] + activities.logGamma(CARBONATE) - logBicarbonate - logBicarbonateK;
      residual[6] = Math
          .log(freeWater * (activities.molality(CO2) + bicarbonate + carbonate + carbamate) / totalCarbon);
      if (size > CARBAMATE) {
        // MEA + HCO3- = MEACOO- + H2O.
        residual[7] = state[CARBAMATE] + activities.logGamma(CARBAMATE) + logWaterActivity - logAmine - logBicarbonate
            - logCarbamateK;
      }
    }
    double maximum = 0.0;
    for (double value : residual) {
      maximum = Math.max(maximum, Math.abs(value));
    }
    return maximum;
  }
}

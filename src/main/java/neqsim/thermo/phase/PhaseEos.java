/*
 * PhaseEos.java
 *
 * Created on 3. juni 2000, 14:38
 */

package neqsim.thermo.phase;

import java.util.Arrays;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicModelSettings;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.mixingrule.EosMixingRuleHandler;
import neqsim.thermo.mixingrule.EosMixingRuleType;
import neqsim.thermo.mixingrule.EosMixingRulesInterface;
import neqsim.thermo.mixingrule.MixingRuleTypeInterface;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Abstract class PhaseEos.
 *
 * @author Even Solbraa
 */
public abstract class PhaseEos extends Phase implements PhaseEosInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(PhaseEos.class);
  /** Double-precision round-off used in the discriminant error estimates of Wolters [5]. */
  private static final double ROOT_ROUND_OFF = Math.ulp(1.0);
  /** Magnitude ratio for refining the smaller roots, from Wolters [5], Section V. */
  private static final double ROOT_REFINEMENT_RATIO = 0.345;

  private double loc_A;
  private double loc_AT;
  private double loc_ATT;
  private double loc_B;
  private double f_loc = 0;
  private double g = 0;
  public double delta1 = 0;
  public double delta2 = 0;

  protected EosMixingRuleHandler mixSelect = new EosMixingRuleHandler();
  protected EosMixingRulesInterface mixRule = null;
  double uEOS = 0;
  double wEOS = 0;
  // Class methods

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseEos clone() {
    PhaseEos clonedPhase = null;
    try {
      clonedPhase = (PhaseEos) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseEos", ex);
    }

    // Detach standard HV parameters and retained calculation state together. Other
    // rules retain their existing sharing contract; no general concurrency promise is made.
    if (mixSelect.canCopyHuronVidalRule(mixRule)) {
      clonedPhase.mixSelect = mixSelect.clone();
      clonedPhase.mixRule = clonedPhase.mixSelect.copyHuronVidalRule(mixRule, clonedPhase);
    }
    return clonedPhase;
  }

  /** {@inheritDoc} */
  @Override
  public void removeComponent(String name, double moles, double molesInPhase) {
    // Specialized phases (including electrolytes) can own additional species-indexed state and stale-state guards.
    boolean standardCubic = getClass() == PhaseSrkEos.class || getClass() == PhasePrEos.class;
    if (standardCubic && mixingRuleType == EosMixingRuleType.CLASSIC && mixSelect.intparam != null
        && mixSelect.intparam.length == getNumberOfComponents()) {
      int removed = getComponent(name).getComponentNumber();
      mixSelect = mixSelect.withoutComponent(removed);
      resetMixingRule(mixingRuleType);
    }
    super.removeComponent(name, moles, molesInPhase);
  }

  /**
   * Constructor for PhaseEos.
   */
  public PhaseEos() {
    componentArray = new ComponentEosInterface[ThermodynamicModelSettings.MAX_NUMBER_OF_COMPONENTS];
    mixRule = mixSelect.getMixingRule(1);
    // solver = new newtonRhapson();
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayInteractionCoefficients(String intType) {
    mixSelect.displayInteractionCoefficients(intType, this);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Calls component.init(initType)
   * </p>
   */
  @Override
  public void init(double totalNumberOfMoles, int numberOfComponents, int initType, PhaseType pt, double beta) {
    if (pt != PhaseType.GAS) {
      pt = PhaseType.LIQUID;
    }
    if (!isMixingRuleDefined()) {
      setMixingRule(EosMixingRuleType.NO);
    }

    super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);

    if (initType != 0) {
      loc_B = calcB(this, temperature, pressure, numberOfComponents);
      loc_A = calcA(this, temperature, pressure, numberOfComponents);
    }

    if (isConstantPhaseVolume()) {
      setMolarVolume(getTotalVolume() / getNumberOfMolesInPhase());
      pressure = calcPressure();
    }

    if (initType != 0) {
      if (calcMolarVolume) {
        try {
          molarVolume = molarVolume(pressure, temperature, getA() / numberOfMolesInPhase / numberOfMolesInPhase,
              getB() / numberOfMolesInPhase, pt);
        } catch (Exception ex) {
          if (getNumberOfMolesInPhase() < 1e-10) {
            // Degenerate phase with near-zero moles: use ideal gas fallback
            molarVolume = R * temperature / pressure;
          } else {
            throw new RuntimeException(ex);
          }
        }
      }

      Z = pressure * getMolarVolume() / (R * temperature);
      initVolumeDependentState(pt);
      for (int i = 0; i < numberOfComponents; i++) {
        componentArray[i].Finit(this, temperature, pressure, totalNumberOfMoles, beta, numberOfComponents, initType);
      }

      f_loc = calcf();
      g = calcg();

      if (initType >= 2) {
        loc_AT = calcAT(this, temperature, pressure, numberOfComponents);
        loc_ATT = calcATT(this, temperature, pressure, numberOfComponents);
      }

      if (getVolume() / getB() > 1.75) {
        setType(PhaseType.GAS);
      } else {
        double sumHydrocarbons = 0.0;
        double sumAqueous = 0.0;
        for (int i = 0; i < numberOfComponents; i++) {
          if ((getComponent(i).isHydrocarbon() || getComponent(i).isInert() || getComponent(i).isIsTBPfraction())
              && !getComponent(i).getName().equals("water") && !getComponent(i).getName().equals("water_PC")) {
            sumHydrocarbons += getComponent(i).getx();
          } else {
            sumAqueous += getComponent(i).getx();
          }
        }
        setType(sumHydrocarbons > sumAqueous ? PhaseType.OIL : PhaseType.AQUEOUS);
      }

      // if ((hasComponent("water") && getVolume() / getB() < 1.75 &&
      // getComponent("water").getx() > 0.1) || (hasComponent("MEG") && getVolume() /
      // getB() < 1.75 && getComponent("MEG").getx() > 0.1) || (hasComponent("TEG") &&
      // getComponent("TEG").getx() > 0.1) || (hasComponent("DEG") &&
      // getComponent("DEG").getx() > 0.1) || (hasComponent("methanol") &&
      // getComponent("methanol").getx() > 0.5 || (hasComponent("ethanol") &&
      // getComponent("ethanol").getx() > 0.5))) {
      // setType(PhaseType.AQUEOUS);
      // }
    }
  }

  /**
   * Updates model-specific state at the calculated volume before evaluating component derivatives.
   *
   * @param phaseType phase root requested for this initialization
   */
  void initVolumeDependentState(PhaseType phaseType) {
    // Cubic equations use the mixture parameters directly.
  }

  /** {@inheritDoc} */
  @Override
  public EosMixingRulesInterface getMixingRule() {
    return mixRule;
  }

  /** {@inheritDoc} */
  @Override
  public EosMixingRulesInterface getEosMixingRule() {
    return mixRule;
  }

  /** {@inheritDoc} */
  @Override
  public void setMixingRule(MixingRuleTypeInterface mr) {
    if (!(mr == null) && !EosMixingRuleType.class.isInstance(mr)) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException(this, "setMixingRule", "mr"));
    }
    mixingRuleType = mr;
    if (mr == null) {
      mixRule = null;
    } else {
      mixRule = mixSelect.getMixingRule(mr.getValue(), this);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setMixingRuleGEModel(String name) {
    if (mixRule == null) {
      // do nothing or initialize?
      logger.debug("mixRule is null");
    } else {
      mixRule.setMixingRuleGEModel(name);
    }
    mixSelect.setMixingRuleGEModel(name);
  }

  /** {@inheritDoc} */
  @Override
  public void resetMixingRule(MixingRuleTypeInterface mr) {
    if (!(mr == null) && !EosMixingRuleType.class.isInstance(mr)) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException(this, "resetMixingRule", "mr"));
    }
    mixingRuleType = mr;
    if (mr == null) {
      mixRule = null;
    } else {
      mixRule = mixSelect.resetMixingRule(mr.getValue(), this);
    }
  }

  /**
   * molarVolume2.
   *
   * @param pressure a double
   * @param temperature a double
   * @param A a double
   * @param B a double
   * @param pt the PhaseType of the phase
   * @return a double
   * @throws neqsim.util.exception.IsNaNException if any.
   * @throws neqsim.util.exception.TooManyIterationsException if any.
   */
  public double molarVolume2(double pressure, double temperature, double A, double B, PhaseType pt)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    double BonV = pt == PhaseType.GAS ? pressure * getB() / (numberOfMolesInPhase * temperature * R)
        : 2.0 / (2.0 + temperature / getPseudoCriticalTemperature());
    BonV = Math.max(1.0e-4, Math.min(1.0 - 1.0e-4, BonV));

    double BonVold = BonV;
    double Btemp = getB();
    double Dtemp = getA();

    setMolarVolume(1.0 / BonV * Btemp / numberOfMolesInPhase);
    int iterations = 0;
    int maxIterations = 1000;
    do {
      iterations++;
      BonVold = BonV;
      double h = BonV + Btemp * gV() + Btemp * Dtemp / (numberOfMolesInPhase * temperature) * fv()
          - pressure * Btemp / (numberOfMolesInPhase * R * temperature);
      double dh = 1.0
          - Btemp / (BonV * BonV) * (Btemp * gVV() + Btemp * Dtemp * fVV() / (numberOfMolesInPhase * temperature));
      double fvvv = 1.0 / (R * Btemp * (delta1 - delta2))
          * (2.0 / Math.pow(numberOfMolesInPhase * getMolarVolume() + Btemp * delta1, 3.0)
              - 2.0 / Math.pow(numberOfMolesInPhase * getMolarVolume() + Btemp * delta2, 3.0));
      double gvvv = 2.0 / Math.pow(numberOfMolesInPhase * getMolarVolume() - Btemp, 3.0)
          - 2.0 / Math.pow(numberOfMolesInPhase * getMolarVolume(), 3.0);
      double dhh = 2.0 * Btemp / Math.pow(BonV, 3.0)
          * (Btemp * gVV() + Btemp * Dtemp / (numberOfMolesInPhase * temperature) * fVV())
          + Btemp * Btemp / Math.pow(BonV, 4.0)
              * (Btemp * gvvv + Btemp * Dtemp / (numberOfMolesInPhase * temperature) * fvvv);

      double d1 = -h / dh;
      double d2 = -dh / dhh;

      if (Math.abs(d1 / d2) <= 1.0) {
        BonV += d1 * (1.0 + 0.5 * d1 / d2);
      } else if (d1 / d2 < -1) {
        BonV += d1 * (1.0 + 0.5 * -1.0);
      } else if (d1 / d2 > 1) {
        BonV += d2;
        double hnew = h + d2 * dh;
        if (Math.abs(hnew) > Math.abs(h)) {
          BonV += 0;
        }
      }

      if (BonV > 1) {
        BonV = 1.0 - 1.0e-16;
        BonVold = 10;
      }
      if (BonV < 0) {
        BonV = 1.0e-16;
        BonVold = 10;
      }

      setMolarVolume(1.0 / BonV * Btemp / numberOfMolesInPhase);
      Z = pressure * getMolarVolume() / (R * temperature);
    } while (Math.abs(BonV - BonVold) > 1.0e-9 && iterations < maxIterations);
    // molarVolume = 1.0/BonV*Btemp/numberOfMolesInPhase;
    // Z = pressure*molarVolume/(R*temperature);
    // logger.info("BonV: " + BonV + " " + h + " " +dh + " B " + Btemp + " D " +
    // Dtemp + " gv" + gV() + " fv " + fv() + " fvv" + fVV());
    // logger.info("BonV: " + BonV + " "+" itert: " + iterations +" " +h + " " +dh +
    // " B " + Btemp + " D " + Dtemp + " gv" + gV() + " fv " + fv() + " fvv" +
    // fVV());
    if (iterations >= maxIterations) {
      // Fallback to analytic cubic solver if numerical solver fails
      return molarVolumeAnalytical(pressure, temperature, pt);
    }
    if (Double.isNaN(getMolarVolume())) {
      throw new neqsim.util.exception.IsNaNException(this, "molarVolume2", "Molar volume");
      // logger.info("BonV: " + BonV + " "+" itert: " + iterations +" " +h + " " +dh +
      // " B " + Btemp + " D " + Dtemp + " gv" + gV() + " fv " + fv() + " fvv" +
      // fVV());
    }
    return getMolarVolume();
  }

  /**
   * Analytic molar volume solver for cubic equations of state. Used as a fallback when the numerical solver does not
   * converge.
   *
   * @param pressure system pressure
   * @param temperature system temperature
   * @param pt phase type (gas or liquid)
   * @return molar volume [m3/mol * 1e5]
   * @throws neqsim.util.exception.IsNaNException if no real roots are found
   */
  protected double molarVolumeAnalytical(double pressure, double temperature, PhaseType pt)
      throws neqsim.util.exception.IsNaNException {
    double a = geta();
    double b = getb();
    double A = a * pressure / (R * R * temperature * temperature);
    double B = b * pressure / (R * temperature);
    double e = delta1 + delta2;
    double f = delta1 * delta2;

    // Coefficients for Z^3 + c2*Z^2 + c1*Z + c0 = 0
    double c2 = (e - 1.0) * B - 1.0;
    double c1 = A + f * B * B - e * B - e * B * B;
    double c0 = -f * B * B * (1.0 + B) - A * B;

    double[] roots = solveCubic(c2, c1, c0);
    double z = Double.NaN;
    for (double r : roots) {
      if (Double.isFinite(r) && r > Math.max(0.0, B)) {
        if (Double.isNaN(z)) {
          z = r;
        } else if (pt == PhaseType.GAS && r > z) {
          z = r;
        } else if (pt != PhaseType.GAS && r < z) {
          z = r;
        }
      }
    }

    if (Double.isNaN(z)) {
      throw new neqsim.util.exception.IsNaNException(this, "molarVolumeAnalytical", "compressibility factor");
    }

    setMolarVolume(z * R * temperature / pressure);
    Z = z;
    return getMolarVolume();
  }

  /**
   * Solves a monic cubic, accounting for round-off near repeated roots and when undoing the cubic shift.
   *
   * <p>
   * Uses the formulas in [1] and the multiplicity and small-root corrections in [5]. A discriminant indistinguishable
   * from zero at the precision of the coefficients can represent a repeated root. Small roots are recovered from the
   * original coefficients using the product identity or backward deflation by a dominant real root.
   *
   * <p>
   * References:
   *
   * <ul>
   * <li>[1] D. J. Wolters, <a href="https://quarticequations.com/Cubic.pdf">Practical Algorithm for Solving the Cubic
   * Equation</a>, July 15, 2026.</li>
   * <li>[2] W. H. Press et al., <a href="https://numerical.recipes/book.html"><em>Numerical Recipes: The Art of
   * Scientific Computing</em></a>, 3rd ed., Cambridge University Press, 2007, Sections 5.6 and 9.5.</li>
   * <li>[3] J. F. Blinn, <a href="https://doi.org/10.1109/MCG.2007.60">How to Solve a Cubic Equation, Part 5: Back to
   * Numerics</a>, <em>IEEE Computer Graphics and Applications</em>, vol. 27, no. 3, pp. 78-89, 2007.</li>
   * <li>[4] R. W. D. Nickalls, <a href="https://www.nickalls.org/dick/papers/maths/descartes2006.pdf">Viete, Descartes
   * and the cubic equation</a>, <em>The Mathematical Gazette</em>, vol. 90, no. 518, pp. 203-208, 2006.</li>
   * <li>[5] D. J. Wolters, <a href="https://quarticequations.com/Round_Off%20Error.pdf#page=21">Round-Off Error
   * Mitigation in Solving Cubic and Quartic Equations</a>, July 15, 2026, Sections III-V.</li>
   * </ul>
   *
   * @param c2 coefficient for z^2
   * @param c1 coefficient for z
   * @param c0 constant term
   * @return three roots in descending real value, with NaN entries for non-real roots or non-finite input
   */
  static double[] solveCubic(double c2, double c1, double c0) {
    double[] roots = {Double.NaN, Double.NaN, Double.NaN};
    if (!Double.isFinite(c2) || !Double.isFinite(c1) || !Double.isFinite(c0)) {
      return roots;
    }
    if (c0 == 0.0) {
      // Wolters [5], Figure 9, Special Case 1: factor out the exact zero root.
      roots[0] = 0.0;
      if (solveQuadratic(c2, c1, Math.abs(c2) * ROOT_ROUND_OFF, Math.abs(c1) * ROOT_ROUND_OFF, roots)) {
        sortRealRoots(roots);
      }
      return roots;
    }

    // The discriminant contains sixth powers of the root scale. Leave headroom for those powers even after
    // cancellation, by substituting z = x * 2^scale for extreme inputs. Refine using the original coefficients.
    int rootExponent = Math.max(Math.getExponent(c2),
        Math.max(Math.floorDiv(Math.getExponent(c1), 2), Math.floorDiv(Math.getExponent(c0), 3)));
    int scale = Math.abs(rootExponent) > 128 ? rootExponent : 0;
    double a2 = c2;
    double a1 = c1;
    double a0 = c0;
    if (scale != 0) {
      a2 = Math.scalb(c2, -scale);
      a1 = Math.scalb(c1, -2 * scale);
      a0 = Math.scalb(c0, -3 * scale);
    }

    // Wolters [1], Equations (2), (4), and (5): t = x + a2/3, with t^3 + 3*q*t - 2*r = 0.
    double shift = a2 / 3.0;
    double a2SquaredOverNine = a2 * a2 / 9.0;
    double q = a1 / 3.0 - a2SquaredOverNine;
    // Keep the established evaluation order for the depressed constant in near-incipient flashes.
    double r = -0.5 * (2.0 * a2 * a2 * a2 / 27.0 - a2 * a1 / 3.0 + a0);
    // Wolters [5], Figure 9: propagate coefficient round-off to q, r, and the discriminant.
    double qError = ROOT_ROUND_OFF * (Math.abs(a1 / 3.0) + 2.0 * a2SquaredOverNine);
    double rError = ROOT_ROUND_OFF
        * (Math.abs(a1 / 6.0 - a2SquaredOverNine) * Math.abs(a2) + Math.abs(a2 * a1) / 6.0 + Math.abs(a0) / 2.0);
    if (Math.abs(q) < qError) {
      q = 0.0;
    }
    if (Math.abs(r) < rError) {
      r = 0.0;
    }
    double discriminant = r * r + q * q * q;
    // A double but nontriple root requires q < 0. The r == 0 case is factored explicitly below.
    if (q < 0.0 && Math.abs(discriminant) <= 2.0 * Math.abs(r) * rError + 3.0 * q * q * qError) {
      discriminant = 0.0;
    }
    if (discriminant > 0.0) {
      roots[0] = solveSingleRealRoot(q, r, discriminant, shift, scale, c0);
      return roots;
    }
    calculateThreeRealRoots(q, r, discriminant, shift, roots);
    if (scale != 0) {
      for (int i = 0; i < roots.length; i++) {
        roots[i] = Math.scalb(roots[i], scale);
      }
    }
    refineRealCubicRoots(c2, c1, c0, discriminant < 0.0, roots);
    return roots;
  }

  /**
   * Calculates the three real roots of the scaled cubic, in descending order.
   *
   * @param q one third of the linear coefficient of the depressed cubic
   * @param r minus half the constant term of the depressed cubic
   * @param discriminant nonpositive discriminant of the depressed cubic
   * @param shift translation used to depress the cubic
   * @param roots output array for the three real roots
   */
  private static void calculateThreeRealRoots(double q, double r, double discriminant, double shift, double[] roots) {
    if (r == 0.0) {
      // Wolters [5], Figure 9, Special Cases 2 and 4 (symmetric roots, including the triple root).
      double offset = Math.sqrt(-3.0 * q);
      roots[0] = offset - shift;
      roots[1] = -shift;
      roots[2] = -offset - shift;
      return;
    }
    double turningPoint = Math.sqrt(-q);
    if (discriminant == 0.0) {
      // Wolters [5], Equations (23)-(24): evaluate the repeated root directly.
      roots[0] = (r > 0.0 ? 2.0 * turningPoint : turningPoint) - shift;
      roots[1] = Math.copySign(turningPoint, -r) - shift;
      roots[2] = (r > 0.0 ? -turningPoint : -2.0 * turningPoint) - shift;
      return;
    }
    // Viete's cosine solution: Wolters [1], Equations (21), (23)-(26), with the clamp in [5], Figure 9.
    // Nickalls [4], Equation (2), gives the equivalent sine form.
    double acosArg = r / (-q * turningPoint);
    double phi = Math.acos(Math.max(-1.0, Math.min(1.0, acosArg))) / 3.0;
    double magnitude = 2.0 * turningPoint;
    roots[0] = magnitude * Math.cos(phi) - shift;
    roots[1] = magnitude * Math.cos(phi - 2.0 * Math.PI / 3.0) - shift;
    roots[2] = magnitude * Math.cos(phi + 2.0 * Math.PI / 3.0) - shift;
  }

  /**
   * Calculates the single real root using Wolters [1], Equations (12)-(13) and (16)-(19), and the product check in
   * Wolters [5], Section V. The resolved positive discriminant guarantees that the other roots are complex.
   *
   * @param q one third of the linear coefficient of the depressed cubic
   * @param r minus half the constant term of the depressed cubic
   * @param discriminant positive discriminant of the depressed cubic
   * @param shift translation used to depress the cubic
   * @param scale exponent of the power-of-two substitution
   * @param c0 original constant coefficient
   * @return real root of the original polynomial
   */
  private static double solveSingleRealRoot(double q, double r, double discriminant, double shift, int scale,
      double c0) {
    // Choose the larger cube-root term and recover its partner from uv = -q (Numerical Recipes [2], Section 5.6).
    double u = Math.copySign(Math.cbrt(Math.abs(r) + Math.sqrt(discriminant)), r);
    double v = -q / u;
    // La Porte's formula via Blinn [3] avoids cancellation in u + v when q > 0.
    double t = q <= 0.0 ? u + v : 2.0 * r / (u * u + v * v + q);
    double realRoot = t - shift;
    double conjugateReal = -0.5 * t - shift;
    double conjugateImaginary = (Math.sqrt(3.0) / 2.0) * (u - v);
    double conjugateMagnitude = Math.sqrt(conjugateReal * conjugateReal + conjugateImaginary * conjugateImaginary);
    if (Math.abs(realRoot) < ROOT_REFINEMENT_RATIO * conjugateMagnitude) {
      // If the complex pair dominates, use its product to recover the small real root (Wolters [5], Eq. (54)).
      double magnitude = scale == 0 ? conjugateMagnitude : Math.scalb(conjugateMagnitude, scale);
      return (-c0 / magnitude) / magnitude;
    }
    return scale == 0 ? realRoot : Math.scalb(realRoot, scale);
  }

  /**
   * Refines small real roots using the magnitude tests in Wolters [5], Section V. The initial roots are in descending
   * value, so one of the endpoints has the greatest magnitude. The deflated quadratic can resolve a real or complex
   * pair when the cubic discriminant was within round-off (common at low EOS pressures).
   *
   * @param c2 original quadratic coefficient
   * @param c1 original linear coefficient
   * @param c0 original constant coefficient
   * @param distinct whether the cubic discriminant resolved three distinct real roots
   * @param roots three real root estimates to refine in place
   */
  private static void refineRealCubicRoots(double c2, double c1, double c0, boolean distinct, double[] roots) {
    int dominant = Math.abs(roots[0]) >= Math.abs(roots[2]) ? 0 : 2;
    int otherEndpoint = 2 - dominant;
    int next = Math.abs(roots[1]) >= Math.abs(roots[otherEndpoint]) ? 1 : otherEndpoint;
    int smallest = next == 1 ? otherEndpoint : 1;
    double pivot = roots[dominant];
    double refinementLimit = ROOT_REFINEMENT_RATIO * Math.abs(pivot);
    if (Math.abs(roots[smallest]) >= refinementLimit) {
      return;
    }
    double product = -c0 / pivot;
    if (Math.abs(roots[next]) >= refinementLimit) {
      roots[smallest] = product / roots[next]; // Wolters [5], Eq. (54).
    } else if (deflateSmallCubicRoots(c2, c1, c0, pivot, product, roots)) {
      roots[0] = pivot;
    } else if (!distinct) {
      roots[0] = pivot;
      roots[1] = Double.NaN;
      roots[2] = Double.NaN;
      return;
    }
    sortRealRoots(roots);
  }

  /**
   * Applies backward deflation (Press et al. [2], Section 9.5; Wolters [5], Equations (56)-(61)). For a standalone
   * cubic, the deflated linear coefficient can be zero when the small roots have opposite signs.
   *
   * @param c2 original quadratic coefficient
   * @param c1 original linear coefficient
   * @param c0 original nonzero constant coefficient
   * @param pivot dominant real root
   * @param product product of the other two roots, computed as {@code -c0/pivot}
   * @param roots cubic root array; the two quadratic roots, if real, replace its last two elements
   * @return whether two real roots were stored
   */
  private static boolean deflateSmallCubicRoots(double c2, double c1, double c0, double pivot, double product,
      double[] roots) {
    double linear = (product - c1) / pivot;
    double pivotRelativeError = ROOT_ROUND_OFF * Math.max(1.0, Math.abs(c2 / pivot));
    double productRelativeError = ROOT_ROUND_OFF + pivotRelativeError;
    if (Math.abs(product) < Double.MIN_NORMAL) {
      // A subnormal product can lose significant bits. Its square root can still set the scale of the small roots.
      double rootScale = Math.sqrt(Math.abs(c0)) / Math.sqrt(Math.abs(pivot));
      double scaledLinear = linear / rootScale;
      double scaledProduct = Math.copySign(1.0, -c0) * Math.copySign(1.0, pivot);
      if (!solveQuadratic(scaledLinear, scaledProduct, Math.abs(scaledLinear) * productRelativeError,
          productRelativeError, roots)) {
        return false;
      }
      roots[1] *= rootScale;
      roots[2] *= rootScale;
      return true;
    }
    double productOverPivot = product / pivot;
    double linearError = ROOT_ROUND_OFF * (Math.abs(c1 / pivot) + Math.abs(productOverPivot))
        + Math.abs(linear + productOverPivot) * pivotRelativeError;
    return solveQuadratic(linear, product, linearError, Math.abs(product) * productRelativeError, roots);
  }

  /**
   * Solves a monic quadratic with the cancellation-resistant formula in Numerical Recipes [2], Equations (5.6.4)-
   * (5.6.5), and the discriminant guard in Wolters [5], Figure 8.
   *
   * @param linear linear coefficient
   * @param constant constant coefficient
   * @param linearError absolute round-off estimate for the linear coefficient
   * @param constantError absolute round-off estimate for the constant coefficient
   * @param roots cubic root array; the two quadratic roots, if real, replace its last two elements
   * @return whether two real roots were stored
   */
  private static boolean solveQuadratic(double linear, double constant, double linearError, double constantError,
      double[] roots) {
    if (!Double.isFinite(linear) || !Double.isFinite(constant)) {
      return false;
    }
    if (constant == 0.0) {
      roots[1] = linear == 0.0 ? 0.0 : -linear;
      roots[2] = 0.0;
      return true;
    }

    int rootExponent = Math.max(Math.getExponent(linear), Math.floorDiv(Math.getExponent(constant), 2));
    int scale = Math.abs(rootExponent) > 450 ? rootExponent : 0;
    double halfLinear = 0.5 * linear;
    if (scale != 0) {
      halfLinear = 0.5 * Math.scalb(linear, -scale);
      linearError = Math.scalb(linearError, -scale);
      constantError = Math.scalb(constantError, -2 * scale);
    }
    double scaledConstant = scale == 0 ? constant : Math.scalb(constant, -2 * scale);
    double discriminant = halfLinear * halfLinear - scaledConstant;
    if (Math.abs(discriminant) <= Math.abs(halfLinear) * linearError + constantError) {
      double repeated = -halfLinear;
      roots[1] = scale == 0 ? repeated : Math.scalb(repeated, scale);
      roots[2] = roots[1];
      return true;
    }
    if (discriminant < 0.0) {
      return false;
    }
    double largerMagnitude = -halfLinear - Math.copySign(Math.sqrt(discriminant), halfLinear);
    roots[1] = scale == 0 ? largerMagnitude : Math.scalb(largerMagnitude, scale);
    roots[2] = constant / roots[1];
    return true;
  }

  /**
   * Orders the three real roots from greatest to least by value.
   *
   * @param roots real roots to sort in place
   */
  private static void sortRealRoots(double[] roots) {
    Arrays.sort(roots);
    double least = roots[0];
    roots[0] = roots[2];
    roots[2] = least;
  }

  /** {@inheritDoc} */
  @Override
  public double molarVolume(double pressure, double temperature, double A, double B, PhaseType pt)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    // Composition is fixed during this volume solve; calculate the liquid seed only when needed.
    double liquidBonV = pt == PhaseType.GAS ? Double.NaN : 2.0 / (2.0 + temperature / getPseudoCriticalTemperature());
    double BonV = pt == PhaseType.GAS ? pressure * getB() / (numberOfMolesInPhase * temperature * R) : liquidBonV;
    BonV = Math.max(1.0e-4, Math.min(1.0 - 1.0e-4, BonV));

    double BonVold = BonV;

    double Btemp = getB();
    double h;
    double dh;
    double dhh;
    double d1;
    double d2;
    double BonV2;
    if (Btemp < 0) {
      logger.info("b negative in volume calc");
    }
    setMolarVolume(1.0 / BonV * Btemp / numberOfMolesInPhase);
    boolean changeFase = false;
    double error = 1.0;
    double errorOld = 1.0e10;
    int iterations = 0;
    int maxIterations = 300;
    do {
      errorOld = error;
      iterations++;
      BonVold = BonV;
      BonV2 = BonV * BonV;
      h = BonV - Btemp / numberOfMolesInPhase * dFdV() - pressure * Btemp / (numberOfMolesInPhase * R * temperature);
      dh = 1.0 + Btemp / (BonV2) * (Btemp / numberOfMolesInPhase * dFdVdV());
      dhh = -2.0 * Btemp / (BonV2 * BonV) * (Btemp / numberOfMolesInPhase * dFdVdV())
          - Btemp * Btemp / (BonV2 * BonV2) * (Btemp / numberOfMolesInPhase * dFdVdVdV());

      d1 = -h / dh;
      d2 = -dh / dhh;

      if (Math.abs(d1 / d2) <= 1.0) {
        BonV += d1 * (1.0 + 0.5 * d1 / d2);
      } else if (d1 / d2 < -1) {
        BonV += d1 * (1.0 + 0.5 * -1.0);
      } else if (d1 > d2) {
        BonV += d2;
        double hnew = h + d2 * dh;
        if (Math.abs(hnew) > Math.abs(h)) {
          if (pt == PhaseType.GAS && Double.isNaN(liquidBonV)) {
            liquidBonV = 2.0 / (2.0 + temperature / getPseudoCriticalTemperature());
          }
          BonV = pt == PhaseType.GAS ? liquidBonV : pressure * getB() / (numberOfMolesInPhase * temperature * R);
        }
      } else {
        BonV += d1 * (0.1);
      }

      if (BonV > 1) {
        BonV = 1.0 - 1.0e-6;
        BonVold = 100;
      }
      if (BonV < 0) {
        BonV = BonVold / 2;
        BonVold = 10;
      }

      error = Math.abs((BonV - BonVold) / BonVold);
      // logger.info("error " + error);

      if (iterations > 150 && error > errorOld && !changeFase) {
        changeFase = true;
        BonVold = 10.0;
        if (pt == PhaseType.GAS && Double.isNaN(liquidBonV)) {
          liquidBonV = 2.0 / (2.0 + temperature / getPseudoCriticalTemperature());
        }
        BonV = pt == PhaseType.GAS ? liquidBonV : pressure * getB() / (numberOfMolesInPhase * temperature * R);
      }

      setMolarVolume(1.0 / BonV * Btemp / numberOfMolesInPhase);
      Z = pressure * getMolarVolume() / (R * temperature);
      // logger.info("Math.abs((BonV - BonVold)) " + Math.abs((BonV - BonVold)));
    } while (error > 1.0e-10 && iterations < maxIterations);
    // A tiny update can also indicate a stalled spinodal iteration. Inspect the final pressure only when the
    // previous residual is suspect, avoiding another evaluation on the ordinary converged path. A large previous
    // residual alone is not a failure if the last update solved the equation.
    if (iterations >= maxIterations || !Double.isFinite(h) || (Math.abs(h) > 1.0e-10
        && Math.abs(calcPressure() - pressure) > 1.0e-8 * Math.max(1.0, Math.abs(pressure)))) {
      return molarVolumeAnalytical(pressure, temperature, pt);
    }
    if (Double.isNaN(getMolarVolume())) {
      double analyticalVolume = molarVolumeAnalytical(pressure, temperature, pt);
      if (Double.isNaN(analyticalVolume) || analyticalVolume <= 0.0 || !Double.isFinite(analyticalVolume)) {
        throw new neqsim.util.exception.IsNaNException(this, "molarVolume", "Molar volume");
      }
      setMolarVolume(analyticalVolume);
    }
    return getMolarVolume();
  }

  /** {@inheritDoc} */
  @Override
  public double getPressureRepulsive() {
    double presrep = R * temperature / (getMolarVolume() - getb());
    return presrep;
  }

  /** {@inheritDoc} */
  @Override
  public double getPressureAttractive() {
    double presrep = R * temperature / (getMolarVolume() - getb());
    double presatr = pressure - presrep;
    // presatr = getaT()/((molarVolume+delta1)*(molarVolume+delta2));
    // double prestot = Z*R*temperature/molarVolume;
    return presatr;
  }

  /** {@inheritDoc} */
  @Override
  public String getMixingRuleName() {
    return mixRule == null ? "none" : mixRule.getName();
  }

  /** {@inheritDoc} */
  @Override
  public double calcA(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    loc_A = mixRule.calcA(phase, temperature, pressure, numbcomp);
    return loc_A;
  }

  /** {@inheritDoc} */
  @Override
  public double calcB(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    loc_B = mixRule.calcB(phase, temperature, pressure, numbcomp);
    return loc_B;
  }

  /** {@inheritDoc} */
  @Override
  public double calcAi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    return mixRule.calcAi(compNumb, phase, temperature, pressure, numbcomp);
  }

  /**
   * calcAT.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param temperature a double
   * @param pressure a double
   * @param numbcomp a int
   * @return a double
   */
  public double calcAT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    loc_AT = mixRule.calcAT(phase, temperature, pressure, numbcomp);
    return loc_AT;
  }

  /**
   * calcATT.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param temperature a double
   * @param pressure a double
   * @param numbcomp a int
   * @return a double
   */
  public double calcATT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    loc_ATT = mixRule.calcATT(phase, temperature, pressure, numbcomp);
    return loc_ATT;
  }

  /** {@inheritDoc} */
  @Override
  public double calcAiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    return mixRule.calcAiT(compNumb, phase, temperature, pressure, numbcomp);
  }

  /** {@inheritDoc} */
  @Override
  public double calcAij(int compNumb, int j, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    return mixRule.calcAij(compNumb, j, phase, temperature, pressure, numbcomp);
  }

  /** {@inheritDoc} */
  @Override
  public double calcBij(int compNumb, int j, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    return mixRule.calcBij(compNumb, j, phase, temperature, pressure, numbcomp);
  }

  /** {@inheritDoc} */
  @Override
  public double calcBi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    if (mixRule == null) {
      return 0;
    }
    return mixRule.calcBi(compNumb, phase, temperature, pressure, numbcomp);
  }

  /** {@inheritDoc} */
  @Override
  public double geta(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    return calcA(phase, temperature, pressure, numbcomp) / numberOfMolesInPhase / numberOfMolesInPhase;
  }

  /**
   * Get a.
   *
   * @return double
   */
  double geta() {
    return loc_A / numberOfMolesInPhase / numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getA() {
    return loc_A;
  }

  /**
   * getb.
   *
   * @return double
   */
  double getb() {
    return loc_B / numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getb(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    return calcB(phase, temperature, pressure, numbcomp) / numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getB() {
    return loc_B;
  }

  /** {@inheritDoc} */
  @Override
  public double getAT() {
    return loc_AT;
  }

  /** {@inheritDoc} */
  @Override
  public double getATT() {
    return loc_ATT;
  }

  /** {@inheritDoc} */
  @Override
  public double getAresTV() {
    return getF() * R * temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double getGresTP() {
    return getAresTV() + pressure * numberOfMolesInPhase * getMolarVolume()
        - numberOfMolesInPhase * R * temperature * (1.0 + Math.log(Z));
  }

  /** {@inheritDoc} */
  @Override
  public double getSresTV() {
    return (-temperature * dFdT() - getF()) * R;
  }

  /** {@inheritDoc} */
  @Override
  public double getSresTP() {
    return getSresTV() + numberOfMolesInPhase * R * Math.log(Z);
  }

  /** {@inheritDoc} */
  @Override
  public double getHresTP() {
    return getAresTV() + temperature * getSresTV() + pressure * numberOfMolesInPhase * getMolarVolume()
        - numberOfMolesInPhase * R * temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double getHresdP() {
    return getVolume() + temperature * getdPdTVn() / getdPdVTn();
  }

  /** {@inheritDoc} */
  @Override
  public double getCvres() {
    return (-temperature * temperature * dFdTdT() - 2.0 * temperature * dFdT()) * R;
  }

  /** {@inheritDoc} */
  @Override
  public double getCpres() {
    return getCvres() + R * (-temperature / R * Math.pow(getdPdTVn(), 2.0) / getdPdVTn() - numberOfMolesInPhase);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * method to return real gas isentropic exponent (kappa = - Cp/Cv*(v/p)*dp/dv
   * </p>
   */
  @Override
  public double getKappa() {
    return -getCp() / getCv() * getVolume() / pressure * getdPdVTn();
  }

  /** {@inheritDoc} */
  @Override
  public double getJouleThomsonCoefficient() {
    return -1.0 / getCp() * (getMolarVolume() * numberOfMolesInPhase + temperature * getdPdTVn() / getdPdVTn());
  }

  /** {@inheritDoc} */
  @Override
  public double getdPdTVn() {
    return -R * temperature * dFdTdV() + pressure / temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double getdPdVTn() {
    return -R * temperature * dFdVdV()
        - numberOfMolesInPhase * R * temperature / Math.pow(numberOfMolesInPhase * getMolarVolume(), 2.0);
  }

  /** {@inheritDoc} */
  @Override
  public double getdPdrho() {
    return getdPdVTn() * getdVdrho() * 1e5;
  }

  /** {@inheritDoc} */
  @Override
  public double getdrhodP() {
    return 1.0 / getdPdrho();
  }

  /** {@inheritDoc} */
  @Override
  public double getdrhodT() {
    return -getdPdTVn() / getdPdrho();
  }

  /** {@inheritDoc} */
  @Override
  public double getdrhodN() {
    return this.getMolarMass();
  }

  /**
   * getdVdrho.
   *
   * @return a double
   */
  public double getdVdrho() {
    return -1.0 * numberOfMolesInPhase * this.getMolarMass() / Math.pow(this.getDensity(), 2.0);
  }

  /** {@inheritDoc} */
  @Override
  public double getg() {
    return g;
  }

  /**
   * Getter for the field <code>f_loc</code>.
   *
   * @return a double
   */
  public double getf_loc() {
    return f_loc;
  }

  /**
   * calcg.
   *
   * @return a double
   */
  public double calcg() {
    return Math.log(1.0 - getb() / molarVolume);
  }

  /**
   * calcf.
   *
   * @return a double
   */
  public double calcf() {
    return (1.0 / (R * loc_B * (delta1 - delta2))
        * Math.log((1.0 + delta1 * getb() / molarVolume) / (1.0 + delta2 * getb() / (molarVolume))));
  }

  /**
   * getF.
   *
   * @return a double
   */
  public double getF() {
    return -numberOfMolesInPhase * getg() - getA() / temperature * getf_loc();
  }

  /** {@inheritDoc} */
  @Override
  public double F() {
    return getF();
  }

  /** {@inheritDoc} */
  @Override
  public double Fn() {
    return -getg();
  }

  /** {@inheritDoc} */
  @Override
  public double FT() {
    return getA() * getf_loc() / (temperature * temperature);
  }

  /** {@inheritDoc} */
  @Override
  public double FV() {
    return -numberOfMolesInPhase * gV() - getA() / temperature * fv();
  }

  /** {@inheritDoc} */
  @Override
  public double FD() {
    return -getf_loc() / temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double FB() {
    return -numberOfMolesInPhase * gb() - getA() / temperature * fb();
  }

  /** {@inheritDoc} */
  @Override
  public double gb() {
    return -1.0 / (numberOfMolesInPhase * molarVolume - loc_B);
  }

  /** {@inheritDoc} */
  @Override
  public double fb() {
    return -(f_loc + numberOfMolesInPhase * molarVolume * fv()) / loc_B;
  }

  /** {@inheritDoc} */
  @Override
  public double gV() {
    return getb() / (molarVolume * (numberOfMolesInPhase * molarVolume - loc_B));
    // 1/(numberOfMolesInPhase*getMolarVolume()-getB())-1/(numberOfMolesInPhase*getMolarVolume());
  }

  /** {@inheritDoc} */
  @Override
  public double fv() {
    return -1.0 / (R * (numberOfMolesInPhase * molarVolume + delta1 * loc_B)
        * (numberOfMolesInPhase * molarVolume + delta2 * loc_B));
  }

  // NYE metoder fredag 25.08.public double dFdN(PhaseInterface phase, int
  // numberOfComponents, double temperature, double pressure, PhaseType pt){
  /** {@inheritDoc} */
  @Override
  public double FnV() {
    return -gV();
  }

  /** {@inheritDoc} */
  @Override
  public double FnB() {
    return -gb();
  }

  /** {@inheritDoc} */
  @Override
  public double FTT() {
    return -2.0 / temperature * FT();
  }

  /** {@inheritDoc} */
  @Override
  public double FBT() {
    return getA() * fb() / temperature / temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double FDT() {
    return getf_loc() / temperature / temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double FBV() {
    return -numberOfMolesInPhase * gBV() - getA() * fBV() / temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double FBB() {
    return -numberOfMolesInPhase * gBB() - getA() * fBB() / temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double FDV() {
    return -fv() / temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double FBD() {
    return -fb() / temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double FTV() {
    return getA() * fv() / temperature / temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double FVV() {
    return -numberOfMolesInPhase * gVV() - getA() * fVV() / temperature;
  }

  /**
   * FVVV.
   *
   * @return a double
   */
  public double FVVV() {
    return -numberOfMolesInPhase * gVVV() - getA() * fVVV() / temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double gVV() {
    double val1 = numberOfMolesInPhase * getMolarVolume();
    double val2 = val1 - getB();
    return -1.0 / (val2 * val2) + 1.0 / (val1 * val1);
  }

  /**
   * gVVV.
   *
   * @return a double
   */
  public double gVVV() {
    double val1 = numberOfMolesInPhase * getMolarVolume();
    double val2 = val1 - getB();
    return 2.0 / (val2 * val2 * val2) - 2.0 / (val1 * val1 * val1);
  }

  /** {@inheritDoc} */
  @Override
  public double gBV() {
    double val = numberOfMolesInPhase * getMolarVolume() - getB();
    return 1.0 / (val * val);
  }

  /** {@inheritDoc} */
  @Override
  public double gBB() {
    double val = numberOfMolesInPhase * getMolarVolume() - getB();
    return -1.0 / (val * val);
  }

  /** {@inheritDoc} */
  @Override
  public double fVV() {
    double val1 = (numberOfMolesInPhase * molarVolume + delta1 * loc_B);
    double val2 = (numberOfMolesInPhase * molarVolume + delta2 * loc_B);
    return 1.0 / (R * loc_B * (delta1 - delta2)) * (-1.0 / (val1 * val1) + 1.0 / (val2 * val2));
  }

  /**
   * fVVV.
   *
   * @return a double
   */
  public double fVVV() {
    double val1 = numberOfMolesInPhase * molarVolume + getB() * delta1;
    double val2 = numberOfMolesInPhase * molarVolume + getB() * delta2;
    return 1.0 / (R * getB() * (delta1 - delta2)) * (2.0 / (val1 * val1 * val1) - 2.0 / (val2 * val2 * val2));
  }

  /** {@inheritDoc} */
  @Override
  public double fBV() {
    return -(2.0 * fv() + numberOfMolesInPhase * molarVolume * fVV()) / getB();
  }

  /** {@inheritDoc} */
  @Override
  public double fBB() {
    return -(2.0 * fb() + numberOfMolesInPhase * molarVolume * fBV()) / getB();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdT() {
    return FT() + FD() * getAT();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdV() {
    return FV();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdV() {
    return FTV() + FDV() * getAT();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdVdV() {
    return FVV();
  }

  /**
   * dFdVdVdV.
   *
   * @return a double
   */
  public double dFdVdVdV() {
    return FVVV();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdT() {
    return FTT() + 2.0 * FDT() * getAT() + FD() * getATT();
  }

  /** {@inheritDoc} */
  @Override
  public double calcPressure() {
    return -R * temperature * dFdV() + getNumberOfMolesInPhase() * R * temperature / getTotalVolume();
  }

  /** {@inheritDoc} */
  @Override
  public double calcPressuredV() {
    return -R * temperature * dFdVdV() - getNumberOfMolesInPhase() * R * temperature / Math.pow(getTotalVolume(), 2.0);
  }

  /** {@inheritDoc} */
  @Override
  public double getSoundSpeed() {
    double bs = -1.0 / getVolume() * getCv() / getCp() / getdPdVTn();
    double Mw = getNumberOfMolesInPhase() * getMolarMass();
    return Math.sqrt(getVolume() / Mw / bs);
  }

  /**
   * getdUdSVn.
   *
   * @return a double
   */
  public double getdUdSVn() {
    return getTemperature();
  }

  /**
   * getdUdVSn.
   *
   * @return a double
   */
  public double getdUdVSn() {
    return -getPressure();
  }

  /**
   * getdUdSdSVn.
   *
   * @return a double
   */
  public double getdUdSdSVn() {
    return 1.0 / (FTT() * R * getTemperature()); // noe feil her
  }

  /**
   * getdUdVdVSn.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a double
   */
  public double getdUdVdVSn(PhaseInterface phase) {
    return -FVV() * 1.0 / FTT();
  }

  /**
   * getdUdSdVn.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a double
   */
  public double getdUdSdVn(PhaseInterface phase) {
    return -1.0 / FTT() * FTV();
  }

  // getdTVndSVn() needs to be implemented
  /**
   * getdTVndSVnJaobiMatrix.
   *
   * @return an array of type double
   */
  public double[][] getdTVndSVnJaobiMatrix() {
    double[][] jacobiMatrix = new double[2 + numberOfComponents][2 + numberOfComponents];

    jacobiMatrix[0][0] = FTT();
    jacobiMatrix[1][0] = FTT();
    jacobiMatrix[2][0] = FTT();

    for (int i = 0; i < numberOfComponents; i++) {
      for (int j = 0; j < numberOfComponents; j++) {
        jacobiMatrix[2][0] = FTT();
      }
    }

    return jacobiMatrix;
  }

  /**
   * getGradientVector.
   *
   * @return an array of type double
   */
  public double[] getGradientVector() {
    double[] gradientVector = new double[2 + numberOfComponents];
    return gradientVector;
  }

  // getdTVndSVn() needs to be implemented
  // symetrisk matrise
  /**
   * getUSVHessianMatrix.
   *
   * @return an array of type double
   */
  public double[][] getUSVHessianMatrix() {
    double[][] jacobiMatrix = new double[2 + numberOfComponents][2 + numberOfComponents];

    jacobiMatrix[0][0] = FTT();
    jacobiMatrix[1][0] = FTT();
    jacobiMatrix[2][0] = FTT();

    for (int i = 0; i < numberOfComponents; i++) {
      for (int j = 0; j < numberOfComponents; j++) {
        jacobiMatrix[2][0] = FTT();
      }
    }

    return jacobiMatrix;
  }

  /**
   * dFdxMatrixSimple.
   *
   * @return an array of type double
   */
  public double[] dFdxMatrixSimple() {
    double[] matrix = new double[numberOfComponents + 2];
    double Fn = Fn();
    double FB = FB();
    double FD = FD();
    double[] Bi = new double[numberOfComponents];
    double[] Ai = new double[numberOfComponents];
    ComponentEosInterface[] componentArray = (ComponentEosInterface[]) this.componentArray;

    for (int i = 0; i < numberOfComponents; i++) {
      Bi[i] = componentArray[i].getBi();
      Ai[i] = componentArray[i].getAi();
    }

    for (int i = 0; i < numberOfComponents; i++) {
      matrix[i] = Fn + FB * Bi[i] + FD * Ai[i];
    }

    matrix[numberOfComponents] = dFdT();
    matrix[numberOfComponents + 1] = dFdV();

    return matrix;
  }

  /**
   * dFdxMatrix.
   *
   * @return an array of type double
   */
  public double[] dFdxMatrix() {
    double[] matrix = new double[numberOfComponents + 2];

    matrix[0] = dFdT();
    matrix[1] = dFdV();

    for (int i = 0; i < numberOfComponents; i++) {
      matrix[i + 2] = dFdN(i);
    }
    return matrix;
  }

  /**
   * dFdxdxMatrixSimple.
   *
   * @return an array of type double
   */
  public double[][] dFdxdxMatrixSimple() {
    double[][] matrix = new double[numberOfComponents + 2][numberOfComponents + 2];

    double FDV = FDV();
    double FBV = FBV();
    double FnV = FnV();
    double FnB = FnB();
    double FBD = FBD();
    double FB = FB();
    double FBB = FBB();
    double FD = FD();
    double FBT = FBT();
    double AT = getAT();
    double FDT = FDT();
    ComponentEosInterface[] componentArray = (ComponentEosInterface[]) this.componentArray;

    double[] Bi = new double[numberOfComponents];
    double[] Ai = new double[numberOfComponents];
    for (int i = 0; i < numberOfComponents; i++) {
      Bi[i] = componentArray[i].getBi();
      Ai[i] = componentArray[i].getAi();
    }

    for (int i = 0; i < numberOfComponents; i++) {
      for (int j = i; j < numberOfComponents; j++) {
        matrix[i][j] = FnB * (Bi[i] + Bi[j]) + FBD * (Bi[i] * Ai[j] + Bi[j] * Ai[i]) + FB * componentArray[i].getBij(j)
            + FBB * Bi[i] * Bi[j] + FD * componentArray[i].getAij(j);
        matrix[j][i] = matrix[i][j];
      }
    }

    for (int i = 0; i < numberOfComponents; i++) {
      matrix[i][numberOfComponents] = (FBT + FBD * AT) * Bi[i] + FDT * Ai[i] + FD * componentArray[i].getAiT(); // dFdndT
      matrix[numberOfComponents][i] = matrix[i][numberOfComponents];

      matrix[i][numberOfComponents + 1] = FnV + FBV * Bi[i] + FDV * Ai[i]; // dFdndV
      matrix[numberOfComponents + 1][i] = matrix[i][numberOfComponents + 1];
    }
    return matrix;
  }

  /**
   * dFdxdxMatrix.
   *
   * @return an array of type double
   */
  public double[][] dFdxdxMatrix() {
    double[][] matrix = new double[numberOfComponents + 2][numberOfComponents + 2];

    matrix[0][0] = dFdTdT();
    matrix[1][0] = dFdTdV();
    matrix[0][1] = matrix[1][0];
    matrix[1][1] = dFdVdV();

    for (int i = 0; i < numberOfComponents; i++) {
      matrix[i + 2][0] = dFdNdT(i);
      matrix[0][i + 2] = matrix[i + 2][0];
    }

    for (int i = 0; i < numberOfComponents; i++) {
      matrix[i + 2][1] = dFdNdV(i);
      matrix[1][i + 2] = matrix[i + 2][1];
    }

    for (int i = 0; i < numberOfComponents; i++) {
      for (int j = i; j < numberOfComponents; j++) {
        matrix[i + 2][j + 2] = dFdNdN(i, j);
        matrix[j + 2][i + 2] = matrix[i + 2][j + 2];
      }
    }
    return matrix;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdN(int i) {
    return ((ComponentEosInterface) getComponent(i)).dFdN(this, this.getNumberOfComponents(), temperature, pressure);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdN(int i, int j) {
    return ((ComponentEosInterface) getComponent(i)).dFdNdN(j, this, this.getNumberOfComponents(), temperature,
        pressure);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdV(int i) {
    return ((ComponentEosInterface) getComponent(i)).dFdNdV(this, this.getNumberOfComponents(), temperature, pressure);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdT(int i) {
    return ((ComponentEosInterface) getComponent(i)).dFdNdT(this, this.getNumberOfComponents(), temperature, pressure);
  }

  /** {@inheritDoc} */
  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (obj == null || getClass() != obj.getClass()) {
      return false;
    }
    PhaseEos other = (PhaseEos) obj;
    if (Double.compare(loc_A, other.loc_A) != 0) {
      return false;
    }
    if (Double.compare(loc_AT, other.loc_AT) != 0) {
      return false;
    }
    if (Double.compare(loc_ATT, other.loc_ATT) != 0) {
      return false;
    }
    if (Double.compare(loc_B, other.loc_B) != 0) {
      return false;
    }
    if (Double.compare(f_loc, other.f_loc) != 0) {
      return false;
    }
    if (Double.compare(g, other.g) != 0) {
      return false;
    }
    if (Double.compare(delta1, other.delta1) != 0) {
      return false;
    }
    if (Double.compare(delta2, other.delta2) != 0) {
      return false;
    }
    if (Double.compare(uEOS, other.uEOS) != 0) {
      return false;
    }
    if (Double.compare(wEOS, other.wEOS) != 0) {
      return false;
    }
    if (mixRule == null) {
      if (other.mixRule != null) {
        return false;
      }
    } else if (!mixRule.equals(other.mixRule)) {
      return false;
    }
    if (mixSelect == null) {
      if (other.mixSelect != null) {
        return false;
      }
    } else if (!mixSelect.equals(other.mixSelect)) {
      return false;
    }
    // Compare superclass fields
    if (!super.equals(obj)) {
      return false;
    }
    return true;
  }
}

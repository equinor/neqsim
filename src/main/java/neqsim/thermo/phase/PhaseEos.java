/*
 * PhaseEos.java
 *
 * Created on 3. juni 2000, 14:38
 */

package neqsim.thermo.phase;

import java.math.BigDecimal;
import java.math.MathContext;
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
  /**
   * Relative roundoff allowance for the cubic solver. The factor of 8 leaves room for rounding across several
   * operations. Each check scales it to the quantities involved. This is a heuristic rather than a bound on the total
   * error.
   */
  private static final double CUBIC_ROUNDOFF = 8.0 * Math.ulp(1.0);
  /** Precision used only when a cubic root classification remains unresolved in double precision. */
  private static final MathContext CUBIC_EXACT_CONTEXT = MathContext.DECIMAL128;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(PhaseEos.class);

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

    double[] roots = solveMonicCubic(c2, c1, c0);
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
   * Finds the real roots of the monic cubic {@code x^3 + c2*x^2 + c1*x + c0 = 0}.
   *
   * <p>
   * Computes the first root using Cardano's real cube-root formula or, when the square-root radicand is negative,
   * Viète's trigonometric formula for the largest real root. A clearly positive radicand identifies a sole real root,
   * which is checked against the unshifted polynomial before returning. See R. W. D. Nickalls,
   * <a href="https://www.nickalls.org/dick/papers/maths/cubic1993.pdf">A new approach to solving the cubic: Cardan's
   * solution revealed</a> (1993), equations (2) through (5), with {@code x_N = -c2/3}, {@code y_N = yN} and
   * {@code delta^2 = -p/3}.
   *
   * <p>
   * For a single root, the scaled residual is the relative backward error in
   * <a href="https://arxiv.org/html/2001.05281v1#S2.E4">Tisseur and Van Barel, equation (2.4)</a>. The same sum of term
   * magnitudes bounds roundoff in Horner's rule up to a roundoff factor (see
   * <a href="https://epubs.siam.org/doi/10.1137/1.9780898718027">Higham, section 5.1, equation (5.3)</a>).
   *
   * <p>
   * When additional real roots are possible, forms the remaining quadratic by backward deflation and recovers its real
   * roots using the sign-selected quadratic formula and the root product. See W. Kahan,
   * <a href="https://people.eecs.berkeley.edu/~wkahan/Math128/Cubic.pdf#page=6">To Solve a Real Cubic Equation</a>
   * (1986), p. 6, sections 3 and 4 (procedure QDRTC).
   *
   * <p>
   * A positive Cardano discriminant inside its existing roundoff allowance is classified from fused stationary-value
   * evaluations. Only when those signs remain unresolved is the polynomial discriminant evaluated from the exact binary
   * coefficients with {@link BigDecimal}. Clearly separated roots keep the established all-double path.
   *
   * @param c2 coefficient for x^2
   * @param c1 coefficient for x
   * @param c0 constant term
   * @return array containing real roots (non-real roots returned as NaN)
   */
  static double[] solveMonicCubic(double c2, double c1, double c0) {
    double p = (3.0 * c1 - c2 * c2) / 3.0;
    double yN = (2.0 * c2 * c2 * c2 - 9.0 * c2 * c1 + 27.0 * c0) / 27.0;
    double yNSquaredTerm = yN * yN / 4.0;
    double pCubedTerm = p * p * p / 27.0;
    double disc = yNSquaredTerm + pCubedTerm;
    double xN = -c2 / 3.0;
    double[] roots = {Double.NaN, Double.NaN, Double.NaN};

    if (disc >= 0.0) {
      double sqrtDisc = Math.sqrt(disc);
      double u = Math.cbrt(-yN / 2.0 + sqrtDisc);
      double v = Math.cbrt(-yN / 2.0 - sqrtDisc);
      roots[0] = u + v + xN;
      double discAllowance = CUBIC_ROUNDOFF * Math.max(yNSquaredTerm, Math.abs(pCubedTerm));
      if (disc <= discAllowance) {
        return solveAmbiguousMonicCubic(c2, c1, c0);
      }
      if (c0 == 0.0) {
        roots[0] = 0.0;
        return roots;
      }
      double root = roots[0];
      double residual = evaluateMonicCubic(root, c2, c1, c0);
      double scale = evaluateMonicCubic(Math.abs(root), Math.abs(c2), Math.abs(c1), Math.abs(c0));
      if (Double.isFinite(scale) && Math.abs(residual) <= CUBIC_ROUNDOFF * scale) {
        return roots;
      }
      roots[0] = refineSingleCubicRoot(c2, c1, c0, root, residual, scale);
      return roots;
    } else {
      if (-disc <= CUBIC_ROUNDOFF * Math.max(yNSquaredTerm, Math.abs(pCubedTerm))) {
        return solveAmbiguousMonicCubic(c2, c1, c0);
      }
      double r = Math.sqrt(-pCubedTerm);
      double acosArg = -yN / (2.0 * r);
      double phi = Math.acos(acosArg);
      double m = 2.0 * Math.cbrt(r);
      roots[0] = m * Math.cos(phi / 3.0) + xN;
    }

    deflateCubicRoots(c2, c1, c0, roots);
    return roots;
  }

  /** Resolves an EOS cubic whose double-precision discriminant is within its roundoff allowance. */
  private static double[] solveAmbiguousMonicCubic(double c2, double c1, double c0) {
    double[] roots = {Double.NaN, Double.NaN, Double.NaN};
    if (!Double.isFinite(c2) || !Double.isFinite(c1) || !Double.isFinite(c0)) {
      return roots;
    }
    if (c0 == 0.0) {
      roots[0] = 0.0;
      double quadraticDiscriminant = c2 * c2 - 4.0 * c1;
      if (quadraticDiscriminant >= 0.0) {
        double quadraticRoot = -0.5 * (c2 + Math.copySign(Math.sqrt(quadraticDiscriminant), c2));
        if (quadraticRoot != 0.0) {
          roots[1] = quadraticRoot;
          roots[2] = c1 / quadraticRoot;
        } else if (c1 == 0.0) {
          roots[1] = 0.0;
          roots[2] = -c2;
        }
      }
      return roots;
    }
    double p = (3.0 * c1 - c2 * c2) / 3.0;
    double yN = (2.0 * c2 * c2 * c2 - 9.0 * c2 * c1 + 27.0 * c0) / 27.0;
    double disc = yN * yN / 4.0 + p * p * p / 27.0;
    double xN = -c2 / 3.0;
    int discriminantSign = classifyFromStationaryValues(c2, c1, c0);
    if (discriminantSign == 0) {
      ExactCubicClassification exact = classifyCubicExactly(c2, c1, c0);
      discriminantSign = exact.discriminantSign;
      p = exact.depressedLinear;
      yN = exact.depressedConstant;
      disc = exact.cardanoDiscriminant;
    }

    if (discriminantSign < 0) {
      double sqrtDisc = Math.sqrt(Math.max(0.0, disc));
      double r = -yN / 2.0;
      double u = Math.copySign(Math.cbrt(Math.abs(r) + sqrtDisc), r);
      double v = u == 0.0 ? 0.0 : -p / (3.0 * u);
      roots[0] = (p > 0.0 ? -yN / (u * u + v * v - u * v) : u + v) + xN;
      double residual = evaluateMonicCubic(roots[0], c2, c1, c0);
      double scale = evaluateMonicCubic(Math.abs(roots[0]), Math.abs(c2), Math.abs(c1), Math.abs(c0));
      if (!(Double.isFinite(scale) && Math.abs(residual) <= CUBIC_ROUNDOFF * scale)) {
        roots[0] = refineSingleCubicRoot(c2, c1, c0, roots[0], residual, scale);
      }
      return roots;
    }
    if (discriminantSign == 0) {
      double delta = Math.sqrt(Math.max(0.0, -p / 3.0));
      if (yN < 0.0) {
        roots[0] = xN + 2.0 * delta;
        roots[1] = xN - delta;
        roots[2] = roots[1];
      } else if (yN > 0.0) {
        roots[0] = xN + delta;
        roots[1] = roots[0];
        roots[2] = xN - 2.0 * delta;
      } else {
        roots[0] = xN;
        roots[1] = xN;
        roots[2] = xN;
      }
      return roots;
    }

    double magnitude = 2.0 * Math.sqrt(-p / 3.0);
    double phi = Math.atan2(Math.sqrt(Math.max(0.0, -disc)), -yN / 2.0);
    if (phi <= Math.PI / 2.0) {
      double angle = phi / 3.0;
      double cosine = Math.cos(angle);
      double pairCenter = xN - 0.5 * magnitude * cosine;
      double pairGap = 0.5 * Math.sqrt(3.0) * magnitude * Math.sin(angle);
      roots[0] = xN + magnitude * cosine;
      roots[1] = pairCenter + pairGap;
      roots[2] = pairCenter - pairGap;
    } else {
      double angle = (Math.PI - phi) / 3.0;
      double cosine = Math.cos(angle);
      double pairCenter = xN + 0.5 * magnitude * cosine;
      double pairGap = 0.5 * Math.sqrt(3.0) * magnitude * Math.sin(angle);
      roots[0] = pairCenter + pairGap;
      roots[1] = pairCenter - pairGap;
      roots[2] = xN - magnitude * cosine;
    }
    deflateCubicRoots(c2, c1, c0, roots);
    return roots;
  }

  /** Recovers the smaller real roots by backward deflation from the largest root. */
  private static void deflateCubicRoots(double c2, double c1, double c0, double[] roots) {
    double largest = roots[0];
    if (Double.isFinite(largest) && largest != 0.0) {
      double product = -c0 / largest;
      double linear = (product - c1) / largest;
      double quadraticDiscriminant = linear * linear - 4.0 * product;
      if (quadraticDiscriminant >= 0.0) {
        double quadraticRoot = -0.5 * (linear + Math.copySign(Math.sqrt(quadraticDiscriminant), linear));
        if (quadraticRoot != 0.0) {
          roots[1] = quadraticRoot;
          roots[2] = product / quadraticRoot;
        }
      }
    }
  }

  /**
   * Classifies a nearly degenerate cubic from its stationary values when they are clearly separated from zero.
   *
   * @return positive for three distinct real roots, negative for one real root, or zero when unresolved
   */
  private static int classifyFromStationaryValues(double c2, double c1, double c0) {
    double derivativeDiscriminant = Math.fma(c2, c2, -3.0 * c1);
    double derivativeScale = Math.abs(c2 * c2) + Math.abs(3.0 * c1);
    double derivativeAllowance = 4.0 * Math.ulp(derivativeScale);
    if (derivativeDiscriminant < -derivativeAllowance) {
      return -1;
    }
    if (derivativeDiscriminant <= derivativeAllowance) {
      return 0;
    }
    double offset = Math.sqrt(derivativeDiscriminant);
    double left = (-c2 - offset) / 3.0;
    double right = (-c2 + offset) / 3.0;
    double leftValue = evaluateMonicCubicFma(left, c2, c1, c0);
    double rightValue = evaluateMonicCubicFma(right, c2, c1, c0);
    double leftAllowance = stationaryValueAllowance(left, c2, c1, c0);
    double rightAllowance = stationaryValueAllowance(right, c2, c1, c0);
    if (leftValue > leftAllowance && rightValue < -rightAllowance) {
      return 1;
    }
    if (leftValue < -leftAllowance || rightValue > rightAllowance) {
      return -1;
    }
    return 0;
  }

  /** Evaluates the monic cubic using fused multiply-add operations. */
  private static double evaluateMonicCubicFma(double z, double c2, double c1, double c0) {
    return Math.fma(Math.fma(z + c2, z, c1), z, c0);
  }

  /** Conservative roundoff allowance for a stationary-value sign check. */
  private static double stationaryValueAllowance(double z, double c2, double c1, double c0) {
    double magnitude = evaluateMonicCubic(Math.abs(z), Math.abs(c2), Math.abs(c1), Math.abs(c0));
    return 4.0 * Math.ulp(magnitude);
  }

  /** Evaluates the discriminant and depressed coefficients from the exact binary input coefficients. */
  private static ExactCubicClassification classifyCubicExactly(double c2, double c1, double c0) {
    BigDecimal a = new BigDecimal(c2);
    BigDecimal b = new BigDecimal(c1);
    BigDecimal c = new BigDecimal(c0);
    BigDecimal aSquared = a.multiply(a);
    BigDecimal discriminant = aSquared.multiply(b.multiply(b))
        .subtract(b.multiply(b).multiply(b).multiply(BigDecimal.valueOf(4)))
        .subtract(aSquared.multiply(a).multiply(c).multiply(BigDecimal.valueOf(4)))
        .subtract(c.multiply(c).multiply(BigDecimal.valueOf(27)))
        .add(a.multiply(b).multiply(c).multiply(BigDecimal.valueOf(18)));
    BigDecimal three = BigDecimal.valueOf(3);
    BigDecimal twentySeven = BigDecimal.valueOf(27);
    BigDecimal depressedLinear = b.subtract(aSquared.divide(three, CUBIC_EXACT_CONTEXT));
    BigDecimal depressedConstant = a.multiply(aSquared).multiply(BigDecimal.valueOf(2))
        .divide(twentySeven, CUBIC_EXACT_CONTEXT).subtract(a.multiply(b).divide(three, CUBIC_EXACT_CONTEXT)).add(c);
    BigDecimal cardanoDiscriminant = discriminant.negate().divide(BigDecimal.valueOf(108), CUBIC_EXACT_CONTEXT);
    return new ExactCubicClassification(discriminant.signum(), depressedLinear.doubleValue(),
        depressedConstant.doubleValue(), cardanoDiscriminant.doubleValue());
  }

  /** Exact root-count classification and high-precision depressed coefficients for an ambiguous cubic. */
  private static final class ExactCubicClassification {
    private final int discriminantSign;
    private final double depressedLinear;
    private final double depressedConstant;
    private final double cardanoDiscriminant;

    private ExactCubicClassification(int discriminantSign, double depressedLinear, double depressedConstant,
        double cardanoDiscriminant) {
      this.discriminantSign = discriminantSign;
      this.depressedLinear = depressedLinear;
      this.depressedConstant = depressedConstant;
      this.cardanoDiscriminant = cardanoDiscriminant;
    }
  }

  /**
   * Evaluates the monic cubic {@code z^3 + c2*z^2 + c1*z + c0} using Horner's method.
   *
   * <p>
   * Horner's method is a fast algorithm for evaluating a polynomial by rewriting it in nested form.
   *
   * @param z point at which to evaluate the cubic
   * @param c2 quadratic coefficient
   * @param c1 linear coefficient
   * @param c0 constant term
   * @return value of the cubic at {@code z}
   */
  private static double evaluateMonicCubic(double z, double c2, double c1, double c0) {
    return ((z + c2) * z + c1) * z + c0;
  }

  /**
   * Refines a sole real root without the cancellation introduced by shifting the cubic.
   *
   * <p>
   * For evaluation of the original cubic and the Newton step, see W. Kahan,
   * <a href="https://people.eecs.berkeley.edu/~wkahan/Math128/Cubic.pdf#page=4">To Solve a Real Cubic Equation</a>
   * (1986), section 3, pp. 4–5.
   *
   * @param c2 quadratic coefficient of the monic cubic
   * @param c1 linear coefficient of the monic cubic
   * @param c0 constant coefficient of the monic cubic
   * @param root first estimate from Cardano's formula
   * @param residual value of the original cubic at the first estimate
   * @param scale sum of the original cubic's term magnitudes at the first estimate
   * @return the linear approximation or the best root estimate found by Newton refinement
   */
  private static double refineSingleCubicRoot(double c2, double c1, double c0, double root, double residual,
      double scale) {
    // Kahan, sections 8 and 9: use -c0/c1 when the higher-order terms are negligible.
    double linearRoot = -c0 / c1;
    double absLinearRoot = Math.abs(linearRoot);
    double nonlinearRatio = (Math.abs(c2) + absLinearRoot) * absLinearRoot / Math.abs(c1);
    if (nonlinearRatio <= CUBIC_ROUNDOFF) {
      return linearRoot;
    }

    // Use Newton's method on the original cubic to improve Cardano's estimate
    // (Kahan, 1986, section 3). Each step tries to bring the polynomial value
    // closer to zero. Stop once it is close enough or a step fails to improve it.
    // Cap the loop at eight steps to limit the work if convergence is slow.
    for (int i = 0; i < 8; i++) {
      if (!Double.isFinite(scale) || Math.abs(residual) <= CUBIC_ROUNDOFF * scale) {
        break;
      }
      double derivative = (3.0 * root + 2.0 * c2) * root + c1;
      if (!Double.isFinite(derivative) || derivative == 0.0) {
        break;
      }
      double next = root - residual / derivative;
      double nextResidual = evaluateMonicCubic(next, c2, c1, c0);
      if (!(Math.abs(nextResidual) < Math.abs(residual))) {
        break;
      }
      root = next;
      residual = nextResidual;
      scale = evaluateMonicCubic(Math.abs(root), Math.abs(c2), Math.abs(c1), Math.abs(c0));
    }
    return root;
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

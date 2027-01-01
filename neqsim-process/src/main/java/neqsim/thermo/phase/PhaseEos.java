/*
 * PhaseEos.java
 *
 * Created on 3. juni 2000, 14:38
 */

package neqsim.thermo.phase;

import java.math.BigDecimal;
import java.math.MathContext;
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
  /**
   * Relative roundoff allowance for the cubic solver. The factor of 8 leaves room for rounding across several
   * operations. Each check scales it to the quantities involved. This is a heuristic rather than a bound on the total
   * error.
   */
  private static final double CUBIC_ROUNDOFF = 8.0 * Math.ulp(1.0);
  /** Crossover for compensated evaluation. Losing half the significand leaves about eight decimal digits. */
  private static final double CUBIC_CANCELLATION = Math.sqrt(Math.ulp(1.0));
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
  /**
   * True when a configured component was removed but the interaction matrices still have its row. The matrices then no
   * longer follow the order of the components and cannot be extended.
   */
  private boolean interactionOrderLost = false;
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

    // Detach HV parameters and retained calculation state together, for both NRTL and UNIFAC (PSRK, UMR-PRU) activity
    // models. Units of a process run in parallel on copies of one fluid, so a shared rule would mix up their results.
    // Other rules retain their existing sharing contract; no general concurrency promise is made.
    // A rule that lacks components added later is not usable yet. The copy gets its own rule at its next
    // initialization.
    if (!mixSelect.lacksAddedComponents(getNumberOfComponents()) && mixSelect.canCopyHuronVidalRule(mixRule)) {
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
    int configuredCount = mixSelect.intparam == null ? 0 : mixSelect.intparam.length;
    int removed = hasComponent(name) ? getComponent(name).getComponentNumber() : configuredCount;
    // A component that was added after the last configuration has no row in the matrices yet.
    if (removed < configuredCount) {
      if (standardCubic && mixingRuleType == EosMixingRuleType.CLASSIC && configuredCount <= getNumberOfComponents()) {
        mixSelect = mixSelect.withoutComponent(removed);
        resetMixingRule(mixingRuleType);
      } else {
        interactionOrderLost = true;
      }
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

    if (initType != 0) {
      includeAddedComponents();
    }

    super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);

    if (initType != 0) {
      loc_B = calcB(this, temperature, pressure, numberOfComponents);
      loc_A = calcA(this, temperature, pressure, numberOfComponents);
    }

    if (isConstantPhaseVolume()) {
      setMolarVolume(getTotalVolume() / getNumberOfMolesInPhase());
      if (initType != 0) {
        initSpecifiedVolume();
      }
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

      double volumeOverB = getVolume() / getB();
      if (volumeOverB > 1.75 && !isSubcriticalLiquidRoot(volumeOverB)) {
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
   * Brings the mixing rule up to date when components were added after it was configured.
   *
   * <p>
   * {@code addComponent} changes only the component list. This method runs at the next {@code init(1)} or higher, when
   * all properties of the new components are set, and reads the interaction parameters once for all new components. On
   * an unchanged component list it costs one comparison.
   * </p>
   *
   * @throws IllegalStateException if the mixing rule cannot be extended and must be set again
   */
  final void includeAddedComponents() {
    if (!mixSelect.lacksAddedComponents(getNumberOfComponents())) {
      return;
    }
    if (interactionOrderLost && (mixingRuleType != EosMixingRuleType.NO || mixSelect.hasInteractionParameters())) {
      // The parameters would be given to the wrong components. Without parameters the order does not matter.
      mixSelect.requireCurrentComponentCount(this);
    }
    extendMixingRule();
  }

  /**
   * Extends the interaction parameters to the components that were added last, and keeps the parameters of all other
   * pairs. Models with more data per component pair must extend these data too, or refuse the extension.
   *
   * @throws IllegalStateException if this model needs the mixing rule to be set again
   */
  void extendMixingRule() {
    int rule = mixingRuleType.getValue();
    mixSelect = mixSelect.withAddedComponents(rule, this);
    mixRule = mixSelect.resetMixingRule(rule, this);
    // The methods for transport properties hold matrices for the earlier number of components.
    resetPhysicalProperties();
  }

  /**
   * Allows a model to recognize a liquid root above the generic volume-to-covolume cutoff.
   *
   * @param volumeOverB unshifted phase volume divided by the phase covolume
   * @return true when the model identifies the solved volume as a subcritical liquid
   */
  boolean isSubcriticalLiquidRoot(double volumeOverB) {
    return false;
  }

  /**
   * Decide whether a solved root of a two-parameter cubic equation lies on its dense (liquid) side.
   *
   * <p>
   * With x = v/b and q = a(T)/(bRT) the equation is Pb/(RT) = 1/(x-1) - q/[(x+delta1)(x+delta2)]. Its first two
   * derivatives with respect to x vanish together at one point (xc, qc), which depends only on delta1 and delta2. For q
   * &gt; qc the isotherm has a loop, and the stable dense branch lies below xc. This also holds when both trial types
   * select the same compressed liquid. For a pure component it recovers v &lt; vc below Tc. For mixtures it identifies
   * the mechanical branch only. If the isotherm has no loop, {@link #isDenseMixtureBranch(double, double, double)} is
   * tried.
   * </p>
   *
   * @param volumeOverB unshifted phase volume divided by the phase covolume
   * @param criticalVolumeOverB xc of the equation
   * @param criticalAttraction qc of the equation
   * @return true when the root is identified as a liquid, false when it is a gas or when the tests are inconclusive
   */
  final boolean isDenseCubicRoot(double volumeOverB, double criticalVolumeOverB, double criticalAttraction) {
    // The negated comparison also rejects NaN.
    if (!(volumeOverB < criticalVolumeOverB)) {
      return false;
    }
    if (!isOnDenseSideOfLoop(volumeOverB, criticalVolumeOverB, criticalAttraction)
        && !isDenseMixtureBranch(volumeOverB, criticalVolumeOverB, attractionScale())) {
      return false;
    }
    // A real water inventory can introduce two distinct dense liquids. An empty component slot cannot.
    return !hasComponent("water", false) || getComponent("water").getz() == 0.0;
  }

  /**
   * Checks that the isotherm of a two-parameter cubic equation has a loop and that a root lies on its dense side. See
   * {@link #isDenseCubicRoot(double, double, double)} for the equation and the meaning of the critical constants.
   *
   * @param volumeOverB unshifted phase volume divided by the phase covolume
   * @param criticalVolumeOverB xc of the equation
   * @param criticalAttraction qc of the equation
   * @return true when the root lies on the dense side of a loop
   */
  final boolean isOnDenseSideOfLoop(double volumeOverB, double criticalVolumeOverB, double criticalAttraction) {
    return volumeOverB < criticalVolumeOverB && getA() > criticalAttraction * attractionScale();
  }

  /**
   * Returns the scale that makes the attraction parameter dimensionless.
   *
   * @return n B R T in the units of the extensive attraction parameter A
   */
  private double attractionScale() {
    return getB() * numberOfMolesInPhase * R * temperature;
  }

  /**
   * Identify the dense side when composition fluctuations destabilize a mixture even though its fixed-composition
   * isotherm is monotone. See Heidemann and Khalil (1980), "The calculation of critical points",
   * <a href="https://doi.org/10.1002/aic.690260510">AIChE J. 26, 769-779</a>, for the fixed-T,V Helmholtz stability
   * matrix. The following single-direction test is a NeqSim adaptation.
   *
   * <p>
   * Consider expansion at fixed composition to the volume where the majority component alone has its pure critical
   * molar density, V* = n_i b_i x_c. A negative diagonal of the Helmholtz matrix there proves an unstable intermediate
   * state. The solved volume must lie on the denser side. A nonnegative diagonal is inconclusive and leaves the default
   * label unchanged. This test only labels the root. The TP stability calculation decides whether the feed actually
   * splits.
   * </p>
   *
   * @param volumeOverB unshifted phase volume divided by total covolume B
   * @param criticalVolumeOverB critical volume of the equation divided by the covolume
   * @param attractionScale n B R T in the units of the extensive attraction parameter A
   * @return true if a majority-component fluctuation identifies the dense branch
   */
  private boolean isDenseMixtureBranch(double volumeOverB, double criticalVolumeOverB, double attractionScale) {
    // Only the classical quadratic attraction and linear covolume have the derivatives used below.
    if (numberOfComponents < 2 || mixingRuleType != EosMixingRuleType.CLASSIC || mixRule.getBmixType() != 0) {
      return false;
    }
    // At most one component can exceed half the mixture. Only that component defines V*.
    for (int i = 0; i < numberOfComponents; i++) {
      ComponentEosInterface component = (ComponentEosInterface) componentArray[i];
      double fraction = component.getx();
      if (fraction > 0.5) {
        return isDenseSideOfInstability(component, fraction, volumeOverB, criticalVolumeOverB, attractionScale);
      }
    }
    return false;
  }

  /**
   * Test the majority component's Helmholtz curvature at the reference volume V* defined above.
   *
   * @param component majority component in the trial phase
   * @param fraction mole fraction of this component
   * @param volumeOverB solved phase volume divided by total covolume B
   * @param criticalVolumeOverB critical volume of the equation divided by the covolume
   * @param attractionScale n B R T in the units of the extensive attraction parameter A
   * @return true if expansion from the solved volume reaches a negative curvature at V*
   */
  private boolean isDenseSideOfInstability(ComponentEosInterface component, double fraction, double volumeOverB,
      double criticalVolumeOverB, double attractionScale) {
    if (fraction >= 1.0 || temperature >= component.getTC()) {
      return false;
    }
    double relativeCovolume = component.getBi() * numberOfMolesInPhase / getB();
    double referenceVolume = criticalVolumeOverB * fraction * relativeCovolume;
    if (!(referenceVolume > volumeOverB)) {
      return false;
    }
    // At constant V*, differentiate sum(n_j ln n_j) - n ln(V* - B) - A L(B/V*)/(BRT) twice in n_i, where
    // L(u) = ln[(1 + delta1 u)/(1 + delta2 u)]/(delta1 - delta2) is the attraction term of the cubic.
    // Here B_i=b_i, B_ii=0 and A_ii=2a_i(T). ComponentEos.Finit already supplied B_i and A_i.
    // Scaling the diagonal by n gives a dimensionless, flow-independent curvature.
    double packing = relativeCovolume / (referenceVolume - 1.0);
    double density = 1.0 / referenceVolume;
    double logTerm = (Math.log1p(delta1 * density) - Math.log1p(delta2 * density)) / (delta1 - delta2);
    double slope = density / ((1.0 + delta1 * density) * (1.0 + delta2 * density)); // u L'(u)
    double bend = slope * slope * (delta1 + delta2 + 2.0 * delta1 * delta2 * density); // -u^2 L''(u)
    double difference = logTerm - slope;
    double pureAttraction = component.getaT() * numberOfMolesInPhase * numberOfMolesInPhase / attractionScale;
    double gradient = component.getAi() * numberOfMolesInPhase / attractionScale;
    double curvature = 1.0 / fraction + packing * (2.0 + packing) - 2.0 * logTerm * pureAttraction
        + 2.0 * difference * relativeCovolume * gradient
        - (2.0 * difference - bend) * relativeCovolume * relativeCovolume * getA() / attractionScale;
    return curvature < 0.0;
  }

  /**
   * Updates model-specific state at a specified volume, before the pressure is calculated from temperature and volume.
   */
  void initSpecifiedVolume() {
    // The pressure of cubic equations depends on the volume and the mixture parameters only.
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
      mixSelect = handlerForNewRule();
      mixRule = mixSelect.getMixingRule(mr.getValue(), this);
      interactionOrderLost = false;
    }
  }

  /**
   * Gives the handler that the parameters of a newly selected mixing rule are loaded into.
   *
   * <p>
   * Clones of a fluid share the handler of their source. A new handler makes sure that selecting a rule on a clone does
   * not replace the parameters of the source, which can be fitted or belong to other components.
   * </p>
   *
   * @return handler for the new rule; this implementation returns one that no other phase uses
   */
  EosMixingRuleHandler handlerForNewRule() {
    return mixSelect.withoutParameters();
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
   * @param pressure absolute pressure in bar
   * @param temperature temperature in kelvin
   * @param pt phase type (gas or liquid)
   * @return molar volume [m3/mol * 1e5]
   * @throws neqsim.util.exception.IsNaNException if no finite real root lies above the covolume
   */
  protected double molarVolumeAnalytical(double pressure, double temperature, PhaseType pt)
      throws neqsim.util.exception.IsNaNException {
    double a = geta();
    double b = getb();
    double A = a * pressure / (R * R * temperature * temperature);
    double B = b * pressure / (R * temperature);
    double z = selectCubicZ(A, B, pt);

    if (Double.isNaN(z)) {
      throw new neqsim.util.exception.IsNaNException(this, "molarVolumeAnalytical", "compressibility factor");
    }

    setMolarVolume(z * R * temperature / pressure);
    Z = z;
    return getMolarVolume();
  }

  /**
   * Selects the largest admissible gas root or smallest admissible liquid root at fixed composition. A single physical
   * root serves both requests. This branch choice does not establish phase equilibrium.
   *
   * <p>
   * Write the attractive denominator as (v + delta1*b)(v + delta2*b). Clearing denominators yields the dimensionless
   * polynomial below. See Soave (1972), <a href="https://doi.org/10.1016/0009-2509(72)80096-4">Eq. (4)</a> for SRK and
   * Peng and Robinson (1976), <a href="https://doi.org/10.1021/i160057a011">Eqs. (4)-(5)</a> for PR. Preserve the order
   * of the shape-factor products near spinodals, where one ulp can change root count.
   *
   * @param A reduced attraction a(T)*P/(R*T)^2
   * @param B reduced covolume b*P/(R*T)
   * @param pt requested phase type
   * @return selected compressibility Z = P*v/(R*T), or NaN when no physical root exists
   */
  double selectCubicZ(double A, double B, PhaseType pt) {
    double e = delta1 + delta2;
    double f = delta1 * delta2;
    double c2 = (e - 1.0) * B - 1.0;
    double c1 = A + f * B * B - e * B - e * B * B;
    double c0 = -f * B * B * (1.0 + B) - A * B;
    return solveCubicBranch(c2, c1, c0, Math.max(0.0, B), pt == PhaseType.GAS, null);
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
   * Near zero, cancellation can flip the sign of Cardano's radicand in either direction. For a nonzero constant term,
   * check the stationary values with compensated Horner evaluation. If unresolved, compute the discriminant from the
   * exact binary inputs with {@link BigDecimal}. The polynomial discriminant equals {@code -108 * disc}.
   *
   * <p>
   * A small residual does not certify multiplicity. In particular, a rounded quadratic discriminant can merge two
   * distinct liquid-like roots. See Monroy-Loperena (2026),
   * <a href="https://doi.org/10.1016/j.ctta.2026.100397">Topology-aware residual consistency and conditioning</a>. The
   * extra checks below run only in the uncertainty band.
   *
   * @param c2 coefficient for x^2
   * @param c1 coefficient for x
   * @param c0 constant term
   * @return array containing real roots (non-real roots returned as NaN)
   */
  static double[] solveMonicCubic(double c2, double c1, double c0) {
    double[] roots = {Double.NaN, Double.NaN, Double.NaN};
    solveCubicBranch(c2, c1, c0, Double.NEGATIVE_INFINITY, false, roots);
    return roots;
  }

  /**
   * Runs the same polynomial kernel for EOS branch requests and all-root diagnostics. The ordinary volume path needs
   * only one scalar and allocates no root array. For the angular ordering, see Monroy-Loperena (2026),
   * <a href="https://doi.org/10.1016/j.nxcen.2026.100054">single-root Cardano method, Appendix C.4</a>. Here we recover
   * a small liquid root by backward deflation to retain precision at low pressure.
   *
   * @param c2 quadratic coefficient
   * @param c1 linear coefficient
   * @param c0 constant coefficient
   * @param lowerBound exclusive lower bound on Z, normally the reduced covolume
   * @param gas true to select the largest admissible root
   * @param allRoots optional diagnostic output, initially filled with NaNs
   * @return requested endpoint, or NaN if no admissible root exists
   */
  private static double solveCubicBranch(double c2, double c1, double c0, double lowerBound, boolean gas,
      double[] allRoots) {
    if (c0 == 0.0) {
      // The largest root itself can be zero. Factoring it first avoids division by zero during deflation.
      double[] roots = allRoots == null ? new double[3] : allRoots;
      factorZeroRoot(c2, c1, roots);
      return selectEndpoint(roots, lowerBound, gas);
    }
    // Nickalls (1993) writes f(x) = a*x^3 + b*x^2 + c*x + d.
    // Here a = 1, b = c2, c = c1, and d = c0.
    // Substitute x = z + x_N, where x_N = -b/(3*a) = -c2/3.
    // Page 2 defines delta^2 = (b^2 - 3*a*c)/(9*a^2).
    // Equation (2) on p. 3 gives g(z) = a*z^3 - 3*a*delta^2*z + y_N = 0.
    // With a = 1, the linear coefficient is p = -3*delta^2 = (3*c1 - c2^2)/3
    // and the constant term is yN = y_N = f(x_N) (footnote 10).
    double p = (3.0 * c1 - c2 * c2) / 3.0;
    double yN = (2.0 * c2 * c2 * c2 - 9.0 * c2 * c1 + 27.0 * c0) / 27.0;

    // For a = 1, equation (3) on p. 4 gives the term sqrt(y_N^2 - h^2)/2.
    // Moving 1/2 inside the square root gives the radicand (y_N^2 - h^2)/4.
    // Since h^2 = 4*delta^6 and p = -3*delta^2, -h^2/4 = p^3/27.
    double yNSquaredTerm = yN * yN / 4.0;
    double pCubedTerm = p * p * p / 27.0;
    // In exact arithmetic, yNSquaredTerm = y_N^2/4 and pCubedTerm = -h^2/4,
    // so their sum is (y_N^2 - h^2)/4. It has the same sign as the geometric
    // discriminant in Nickalls (1993, pp. 4-5): positive means one real root,
    // negative means three distinct real roots, and zero means a repeated root.
    double disc = yNSquaredTerm + pCubedTerm;

    // Screen before allocating the result or taking cube roots. Both signs can be wrong when forming p or yN
    // loses digits, even if the final addition looks well conditioned. See the scale derivation below.
    double linearScale = c2 * c2 + Math.abs(c1);
    double discScale = linearScale * linearScale * linearScale + 2.0 * c0 * c0;
    if (Math.abs(disc) <= CUBIC_ROUNDOFF * discScale) {
      double[] roots = allRoots == null ? new double[3] : allRoots;
      solveAmbiguousMonicCubic(c2, c1, c0, p, yN, roots);
      return selectEndpoint(roots, lowerBound, gas);
    }

    if (disc > 0.0) {
      double root = singleCubicRoot(c2, c1, c0, p, yN, disc);
      if (allRoots != null) {
        allRoots[0] = root;
      }
      return root > lowerBound && Double.isFinite(root) ? root : Double.NaN;
    }

    // A negative radicand would require complex cube roots. Nickalls (1993), Eqs. (4)-(5), gives the
    // largest root at angle phi/3. Use the same pCubedTerm as in the sign test to keep |cos(phi)| <= 1.
    double r = Math.sqrt(-pCubedTerm);
    double phi = Math.acos(-yN / (2.0 * r));
    // Since r = (-p/3)^(3/2), sqrt(-p/3) replaces cbrt(r) on every ordinary three-root solve.
    double magnitude = 2.0 * Math.sqrt(-p / 3.0);
    double largest = magnitude * Math.cos(phi / 3.0) - c2 / 3.0;
    if (gas && allRoots == null) {
      // The largest real root is already known. No quadratic, sort or secondary phase calculation is needed.
      return largest > lowerBound && Double.isFinite(largest) ? largest : Double.NaN;
    }
    if (allRoots != null) {
      allRoots[0] = largest;
    }
    return deflateCubicRoots(c1, c0, largest, lowerBound, allRoots);
  }

  /**
   * Filters all roots only when the classification required a full root set.
   *
   * @param roots unsorted real candidates with NaNs for missing roots
   * @param lowerBound exclusive lower bound on compressibility
   * @param gas true to select the largest admissible root
   * @return requested endpoint or NaN
   */
  private static double selectEndpoint(double[] roots, double lowerBound, boolean gas) {
    double selected = Double.NaN;
    for (double root : roots) {
      if (!Double.isFinite(root) || root <= lowerBound) {
        continue;
      }
      if (Double.isNaN(selected) || (gas ? root > selected : root < selected)) {
        selected = root;
      }
    }
    return selected;
  }

  /**
   * Evaluates Cardano's real branch and checks the unshifted equation.
   *
   * @param c2 quadratic coefficient
   * @param c1 linear coefficient
   * @param c0 constant coefficient
   * @param p linear coefficient after shifting to the inflection point
   * @param yN value of the cubic at the inflection point
   * @param disc positive Cardano radicand
   * @return real root, refined when the scaled residual warrants it
   */
  private static double singleCubicRoot(double c2, double c1, double c0, double p, double yN, double disc) {
    // Nickalls (1993), Eq. (3). Since u*v = -p/3, for p <= 0 the terms have the same sign. Compute
    // the larger cube root and recover its partner without subtracting nearly equal arguments.
    double half = -0.5 * yN;
    double squareRoot = Math.sqrt(disc);
    double shifted;
    if (p <= 0.0) {
      double u = Math.copySign(Math.cbrt(Math.abs(half) + squareRoot), half);
      shifted = u == 0.0 ? 0.0 : u - p / (3.0 * u);
    } else {
      // With opposite signs keep the direct Cardano sum. Reconstructing the partner by division changes
      // the rounding of sensitive SRK incipient-vapour states. Check the result against F below.
      shifted = Math.cbrt(half + squareRoot) + Math.cbrt(half - squareRoot);
    }
    double root = shifted - c2 / 3.0;

    // Tisseur and Van Barel, Eq. (2.4) above. Sum the absolute monomial magnitudes so they cannot cancel.
    double residual = evaluateMonicCubic(root, c2, c1, c0);
    double scale = evaluateMonicCubic(Math.abs(root), Math.abs(c2), Math.abs(c1), Math.abs(c0));
    if (Double.isFinite(scale) && Math.abs(residual) <= CUBIC_ROUNDOFF * scale) {
      return root;
    }
    return refineSingleCubicRoot(c2, c1, c0, root, residual, scale);
  }

  /**
   * Removes an exact zero factor, leaving a quadratic that may itself have a nearly repeated root.
   *
   * @param c2 quadratic coefficient of the cubic
   * @param c1 linear coefficient of the cubic
   * @param roots array receiving zero and the remaining real roots
   */
  private static void factorZeroRoot(double c2, double c1, double[] roots) {
    roots[1] = Double.NaN;
    roots[2] = Double.NaN;
    roots[0] = 0.0;
    // Factor x out exactly. Apply Kahan's QDRTC sign choice (1986, p. 6) to
    // x^2 + c2*x + c1, then use the product c1 to recover the smaller magnitude root.
    double square = c2 * c2;
    double quadraticDiscriminant = square - 4.0 * c1;
    if (quadraticDiscriminant == 0.0) {
      // Kahan (1986), DISC, p. 11. Multiplication by four is exact in the normal range. If the rounded
      // square cancels it, the discarded tail of that square decides whether the two roots coincide.
      quadraticDiscriminant = productError(c2, c2, square);
    }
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
  }

  /**
   * Resolves roots near a spinodal without paying for higher precision on every volume solve.
   *
   * <p>
   * NeqSim screening rule derived from the absolute sums of the terms forming the depressed cubic. With
   * {@code L = c2^2 + abs(c1)}, those sums are at most L for p and {@code L^(3/2)/3 + abs(c0)} for yN. Squaring the
   * second bound gives at most {@code 2*L^3/9 + 2*c0^2}. Thus one cheap scale {@code L^3 + 2*c0^2} covers both the cube
   * and square terms even when p or yN nearly vanishes. This follows the rounding-error model in Higham, Accuracy and
   * Stability of Numerical Algorithms, 2nd ed. (2002), <a href="https://doi.org/10.1137/1.9780898718027.ch3">section
   * 3.1, Lemma 3.1</a>. The multiplier is a conservative engineering screen for ordinary finite EOS coefficients, not a
   * sign proof.
   *
   * @param c2 quadratic coefficient
   * @param c1 linear coefficient
   * @param c0 constant coefficient
   * @param p shifted linear coefficient
   * @param yN shifted constant coefficient
   * @param roots output including multiplicities, with NaN for non-real entries
   */
  private static void solveAmbiguousMonicCubic(double c2, double c1, double c0, double p, double yN, double[] roots) {
    Arrays.fill(roots, Double.NaN);
    if (!Double.isFinite(c2) || !Double.isFinite(c1) || !Double.isFinite(c0)) {
      return;
    }
    double disc = stationaryRadicand(c2, c1, c0);
    if (disc > 0.0 && Double.isFinite(disc)) {
      roots[0] = singleCubicRoot(c2, c1, c0, p, yN, disc);
      return;
    }
    if (disc < 0.0 && Double.isFinite(disc)) {
      recoverDistinctRoots(c2, c1, c0, p, yN, disc, roots);
      if (consistentRootSet(c2, c1, c0, roots)) {
        return;
      }
    }

    // Resolve uncertain signs or a failed coefficient check from the original inputs once. Keep the exact
    // sign separate from the double radicand so a rounded zero does not imply an exact repeated root.
    ExactCubicClassification exact = classifyCubicExactly(c2, c1, c0);
    p = exact.depressedLinear;
    yN = exact.depressedConstant;
    disc = exact.cardanoDiscriminant;
    double xN = -c2 / 3.0;
    if (exact.discriminantSign < 0) {
      roots[0] = singleCubicRoot(c2, c1, c0, p, yN, disc);
      roots[1] = Double.NaN;
      roots[2] = Double.NaN;
    } else if (exact.discriminantSign == 0) {
      // At tangency, z^3 - 3*delta^2*z + yN factors as (z-delta)^2*(z+2*delta)
      // for yN = 2*delta^3. Reverse the signs for negative yN. At delta = 0 all roots coincide.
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
    } else {
      recoverDistinctRoots(c2, c1, c0, p, yN, disc, roots);
    }
  }

  /**
   * Checks Viète's three symmetric functions for an ambiguous three-real-root set. The residual at a duplicated root
   * can be tiny even if the set is wrong. Distinctness is tested explicitly before reconstructing coefficients.
   *
   * <p>
   * Selective correction follows the principle of Monroy-Loperena (2024),
   * <a href="https://doi.org/10.1016/j.fluid.2024.114123">Enhancing cubic polynomial solutions, section 5</a>, and
   * Ganti, Annamareddi and Gopinathan (online 2026), <a href="https://doi.org/10.1016/j.fluid.2026.114854">A refined
   * Lagrange's method</a>. NeqSim scales each discrepancy by the sum of the magnitudes in that identity and allows 64
   * ulps at unity. This local policy triggers a recomputation of the depressed coefficients instead of solving an
   * ill-conditioned coupled Newton system near a double root. The routine only returns real roots.
   *
   * @param c2 quadratic coefficient
   * @param c1 linear coefficient
   * @param c0 constant coefficient
   * @param roots three estimates for a strictly positive polynomial discriminant
   * @return true when the distinct roots reproduce all three coefficients to working precision
   */
  private static boolean consistentRootSet(double c2, double c1, double c0, double[] roots) {
    double x = roots[0];
    double y = roots[1];
    double z = roots[2];
    if (x == y || x == z || y == z) {
      return false;
    }
    double tolerance = 64.0 * Math.ulp(1.0);
    double sumScale = Math.abs(x) + Math.abs(y) + Math.abs(z);
    double pairScale = Math.abs(x * y) + Math.abs(y * z) + Math.abs(z * x);
    return Math.abs(x + y + z + c2) <= tolerance * sumScale
        && Math.abs(x * y + y * z + z * x - c1) <= tolerance * pairScale
        && Math.abs(x * y * z + c0) <= tolerance * Math.abs(c0);
  }

  /**
   * Resolves a close pair using the trigonometric half-gap, avoiding cancellation in the quadratic discriminant.
   *
   * @param c2 quadratic coefficient
   * @param c1 linear coefficient
   * @param c0 constant coefficient
   * @param p linear coefficient of the depressed cubic
   * @param yN value of the cubic at the inflection point
   * @param disc negative Cardano radicand
   * @param roots array receiving the three roots
   */
  private static void recoverDistinctRoots(double c2, double c1, double c0, double p, double yN, double disc,
      double[] roots) {
    double xN = -c2 / 3.0;
    // Nickalls (1993), Eqs. (4)-(5). Reflect the angle before dividing by three so even the upper pair
    // uses a small angle directly. Subtracting two angles near pi would discard the gap we just resolved.
    double magnitude = 2.0 * Math.sqrt(-p / 3.0);
    double angle = Math.atan2(Math.sqrt(-disc), Math.abs(yN) / 2.0) / 3.0;
    double separation = magnitude * Math.cos(angle);
    double halfGap = 0.5 * Math.sqrt(3.0) * magnitude * Math.sin(angle);
    if (yN > 0.0) {
      double center = xN + 0.5 * separation;
      roots[0] = center + halfGap;
      roots[1] = center - halfGap;
      roots[2] = xN - separation;
      // Preserve a small isolated root by Viète's product when undoing the shift would cancel it.
      if (Math.abs(roots[2]) < Math.min(Math.abs(roots[0]), Math.abs(roots[1]))) {
        roots[2] = -c0 / (roots[0] * roots[1]);
      }
    } else {
      roots[0] = xN + separation;
      double center = xN - 0.5 * separation;
      roots[1] = center + halfGap;
      roots[2] = center - halfGap;
      if (Math.abs(roots[0]) > Math.abs(center)) {
        // Backward deflation accurately gives the sum of the two small roots. Near coalescence its
        // quadratic discriminant can round to zero. Keep the independently computed trigonometric gap.
        center = (c1 + c0 / roots[0]) / (2.0 * roots[0]);
        if (halfGap <= 0.5 * Math.abs(center)) {
          roots[1] = center + halfGap;
          roots[2] = center - halfGap;
        } else {
          // When subtraction would lose the smaller root, recover it from the product instead.
          deflateCubicRoots(c1, c0, roots[0], Double.NEGATIVE_INFINITY, roots);
        }
      }
    }
  }

  /**
   * Recovers the two remaining roots by backward deflation from the largest root.
   *
   * @param c1 linear coefficient
   * @param c0 constant coefficient
   * @param largest first real root
   * @param lowerBound exclusive lower bound on Z
   * @param roots optional diagnostic output, with the first root already set
   * @return smallest admissible root, including the largest when the other two are excluded
   */
  private static double deflateCubicRoots(double c1, double c0, double largest, double lowerBound, double[] roots) {
    // Deflation uses a root r we've already found. Factoring out (x - r)
    // drops the polynomial's degree from three to two, leaving a quadratic
    // to solve for the remaining roots.
    //
    // In Nickalls (1993, section 3, p. 9), the first root is 4, so
    // x^3 - 7*x^2 + 14*x - 8 = (x - 4)*(x^2 - 3*x + 2).
    // Solving the quadratic gives 1 and 2. The first root, 4, stays in roots[0].
    //
    // At low pressure, undoing the shift in the trigonometric formula can lose
    // the small liquid roots. Deflation finds them from the original coefficients.
    if (Double.isFinite(largest) && largest != 0.0) {
      // Kahan (1986, section 3, p. 6): factor out the first root X using
      // C2 = -D/X and B1 = (C2 - C)/X, where X = largest, D = c0, and C = c1.
      // Computing B1 from c1 avoids cancellation in c2 + largest at low pressure.
      double product = -c0 / largest;
      double linear = (product - c1) / largest;
      // The remaining quadratic is x^2 + B*x + C = 0, with B = linear and C = product.
      // Kahan (1986, section 4, p. 6, QDRTC) uses q = (-B/2)^2 - C.
      // We use the full discriminant D = B^2 - 4*C = 4*q. In exact arithmetic,
      // this gives the same sign test, and the 1/2 in the root formula gives sqrt(D)/2 = sqrt(q).
      // Squaring B directly can preserve tiny values that would round away when
      // squaring B/2, but it can also overflow sooner for large B.
      double quadraticDiscriminant = linear * linear - 4.0 * product;
      if (quadraticDiscriminant >= 0.0) {
        // As in QDRTC, choose the sign that avoids cancellation for the first quadratic root,
        // then use the product for the other.
        double quadraticRoot = -0.5 * (linear + Math.copySign(Math.sqrt(quadraticDiscriminant), linear));
        if (quadraticRoot != 0.0) {
          double partner = product / quadraticRoot;
          if (roots != null) {
            roots[1] = quadraticRoot;
            roots[2] = partner;
          }
          // At high pressure two algebraic roots can lie below B. Never substitute one of them for a liquid.
          double smaller = Math.min(quadraticRoot, partner);
          if (smaller > lowerBound) {
            return smaller;
          }
          double other = Math.max(quadraticRoot, partner);
          if (other > lowerBound && Double.isFinite(other)) {
            return other;
          }
        }
      }
    }
    return largest > lowerBound && Double.isFinite(largest) ? largest : Double.NaN;
  }

  /**
   * Reconstructs Cardano's radicand from the extrema of the original cubic, avoiding cancellation in p and yN.
   *
   * @param c2 quadratic coefficient
   * @param c1 linear coefficient
   * @param c0 constant coefficient
   * @return one quarter of the stationary-value product, or NaN if the sign needs exact arithmetic
   */
  private static double stationaryRadicand(double c2, double c1, double c0) {
    // Nickalls (1993), Eqs. (2)-(3). At the stationary points F takes the values yN +/- h, so their
    // product is yN^2 - h^2 = 4*disc. Only one of these local values usually needs extra precision.
    double offsetSquared = c2 * c2 - 3.0 * c1;
    double derivativeScale = c2 * c2 + Math.abs(3.0 * c1);
    if (offsetSquared <= CUBIC_CANCELLATION * derivativeScale) {
      // Very close to a triple root the extrema themselves are ill-conditioned.
      return Double.NaN;
    }
    double offset = Math.sqrt(offsetSquared);
    // Solve F'(z)=3z^2+2*c2*z+c1 by Kahan's sign choice and the product of its roots (section 4).
    double far = (-c2 - Math.copySign(offset, c2)) / 3.0;
    double near = c1 / (3.0 * far);
    double ratio = derivativeScale / offsetSquared;
    return 0.25 * stationaryValue(near, c2, c1, c0, ratio) * stationaryValue(far, c2, c1, c0, ratio);
  }

  /**
   * Evaluates a stationary value, compensating rounding in the Horner recurrence when terms nearly cancel. See Langlois
   * and Louvet (2006), <a href="https://arxiv.org/abs/cs/0610122">Faithful Polynomial Evaluation with Compensated
   * Horner Algorithm</a>, Algorithms 5 and 6.
   *
   * @param z stationary abscissa
   * @param c2 quadratic coefficient
   * @param c1 linear coefficient
   * @param c0 constant coefficient
   * @param ratio sensitivity of the derivative discriminant to perturbations of its terms
   * @return signed value, or NaN when too close to zero to use its sign
   */
  private static double stationaryValue(double z, double c2, double c1, double c0, double ratio) {
    double scale = evaluateMonicCubic(Math.abs(z), Math.abs(c2), Math.abs(c1), Math.abs(c0));
    double first = z + c2;
    double firstProduct = first * z;
    double second = firstProduct + c1;
    double secondProduct = second * z;
    double value = secondProduct + c0;
    if (Math.abs(value) > CUBIC_CANCELLATION * scale) {
      return value;
    }
    // Each multiply and add contributes its lost low bits to a second polynomial. Accumulate those terms
    // in the same Horner order. The leading coefficient is one, so its first multiplication is exact.
    double correction = sumError(z, c2, first);
    correction = correction * z + (productError(first, z, firstProduct) + sumError(firstProduct, c1, second));
    correction = correction * z + (productError(second, z, secondProduct) + sumError(secondProduct, c0, value));
    double corrected = value + correction;
    // At an extremum the first-order position error vanishes. Allow for second-order displacement and
    // rounding of the correction. This NeqSim margin sends uncertain signs to the exact discriminant.
    double allowance = CUBIC_ROUNDOFF * CUBIC_ROUNDOFF * ratio * scale;
    return Math.abs(corrected) > allowance ? corrected : Double.NaN;
  }

  /**
   * Returns the rounding error of a binary64 addition (TwoSum, Algorithm 3.1 in Ogita, Rump and Oishi,
   * <a href="https://doi.org/10.1137/030601818">Accurate Sum and Dot Product</a>, 2005).
   *
   * @param a first addend
   * @param b second addend
   * @param sum rounded sum
   * @return low part of the sum
   */
  private static double sumError(double a, double b, double sum) {
    double recovered = sum - a;
    return (a - (sum - recovered)) + (b - recovered);
  }

  /**
   * Recovers the low product without a fused multiply-add. See Ogita, Rump and Oishi (2005), Algorithms 3.2-3.3 and
   * Theorem 3.4. The factor 2^27 + 1 splits the 53-bit significand. Preserve the operation order.
   *
   * @param a first factor
   * @param b second factor
   * @param product rounded product
   * @return low part of the product for normal, non-overflowing intermediate results
   */
  private static double productError(double a, double b, double product) {
    double splitA = 134217729.0 * a;
    double splitB = 134217729.0 * b;
    double highA = splitA - (splitA - a);
    double highB = splitB - (splitB - b);
    double lowA = a - highA;
    double lowB = b - highB;
    return lowA * lowB - (((product - highA * highB) - lowA * highB) - highA * lowB);
  }

  /**
   * Evaluates the polynomial discriminant exactly for the represented binary coefficients.
   *
   * @param c2 quadratic coefficient
   * @param c1 linear coefficient
   * @param c0 constant coefficient
   * @return exact sign and rounded parameters for root recovery
   */
  private static ExactCubicClassification classifyCubicExactly(double c2, double c1, double c0) {
    // BigDecimal(double) preserves the binary input, including its last bit.
    // Expand -108*disc in the original coefficients (a,b,c) = (c2,c1,c0):
    // a^2*b^2 - 4*b^3 - 4*a^3*c - 27*c^2 + 18*a*b*c.
    // Only the later divisions for root estimates use DECIMAL128. The sign is exact.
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
    BigDecimal depressedLinear = three.multiply(b).subtract(aSquared).divide(three, CUBIC_EXACT_CONTEXT);
    BigDecimal depressedConstant = a.multiply(aSquared).multiply(BigDecimal.valueOf(2))
        .subtract(BigDecimal.valueOf(9).multiply(a).multiply(b)).add(twentySeven.multiply(c))
        .divide(twentySeven, CUBIC_EXACT_CONTEXT);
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

    /**
     * Retains the exact sign even when rounding the radicand to double would produce zero.
     *
     * @param discriminantSign sign of the polynomial discriminant
     * @param depressedLinear shifted linear coefficient
     * @param depressedConstant value at the inflection point
     * @param cardanoDiscriminant Cardano radicand, with the opposite sign to the polynomial discriminant
     */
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

  /**
   * {@inheritDoc}
   *
   * <p>
   * Evaluated directly from the ideal-gas Gibbs energy and {@link #getGresTP()} rather than
   * {@code getEnthalpy() - temperature * getEntropy()}. The enthalpy and entropy residuals share a
   * {@code -R * T^2 * dFdT()} term that cancels algebraically, so subtracting them at init level 1 (where temperature
   * derivatives are not updated) can suffer catastrophic cancellation if {@code dFdT()} is stale from a different molar
   * scale.
   * </p>
   */
  @Override
  public double getGibbsEnergy() {
    return getHID() * numberOfMolesInPhase - temperature * getIdealGasEntropy() + getGresTP();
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

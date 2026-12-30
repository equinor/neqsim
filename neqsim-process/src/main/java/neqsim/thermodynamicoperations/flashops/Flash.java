/*
 * Flash.java
 *
 * Created on 2. oktober 2000, 22:22
 */

package neqsim.thermodynamicoperations.flashops;

import static neqsim.thermo.ThermodynamicModelSettings.phaseFractionMinimumLimit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.mathlib.linearalgebra.EjmlLinearAlgebra;
import neqsim.mathlib.linearalgebra.LinearAlgebraOperations;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseEosInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.BaseOperation;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Abstract base class for all flash classes.
 *
 * @author Even Solbraa
 */
public abstract class Flash extends BaseOperation {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Flash.class);
  private static final LinearAlgebraOperations ALGEBRA = new EjmlLinearAlgebra();

  /**
   * Euclidean norm for a stability trial, preserving the legacy non-finite recovery semantics.
   *
   * <p>
   * Stability analysis inspects the residual before a solve has validated it. Trace-component trial states can produce
   * a NaN residual; returning NaN keeps the convergence and worsening comparisons false so successive substitution can
   * recover on the next iteration instead of aborting the flash through strict linear-algebra input validation.
   * </p>
   *
   * @param vector residual vector to measure
   * @return the overflow-safe Euclidean norm, or NaN when any entry is NaN
   */
  static double stabilityResidualNorm(double[] vector) {
    double norm = 0.0;
    for (double value : vector) {
      norm = Math.hypot(norm, value);
    }
    return norm;
  }

  /**
   * Sum of absolute values, summed in index order like Jama's column-matrix norm1.
   *
   * @param vector values to sum
   * @return the 1-norm of the vector, NaN if any entry is NaN
   */
  private static double oneNorm(double[] vector) {
    double sum = 0.0;
    for (double value : vector) {
      sum += Math.abs(value);
    }
    return sum;
  }

  SystemInterface system;
  SystemInterface minimumGibbsEnergySystem;

  public double[] minGibsPhaseLogZ;
  public double[] minGibsLogFugCoef;
  int i = 0;
  int j = 0;
  int iterations = 0;
  int maxNumberOfIterations = 50;
  double gibbsEnergy = 0;
  double gibbsEnergyOld = 0;
  double Kold = 0;
  double deviation = 0;
  double g0 = 0;
  double g1 = 0;
  double[] lnOldOldOldK;
  double[] lnOldOldK;
  double[] lnK;
  double[] lnOldK;
  double[] oldoldDeltalnK;
  double[] oldDeltalnK;
  double[] deltalnK;
  double[] tm;
  double tmLimit = -1e-8;

  /** Verified feed/trial ratios for use only if the established supplementary trials miss a split. */
  private transient double[] incipientVleRatios;
  /** True only while solving the split established by the direct tangent-plane trial. */
  transient boolean usingDirectVleSeed;
  private static final double LOG_MIN_EXP = Math.log(Double.MIN_NORMAL);
  private static final double LOG_MAX_EXP = Math.log(Double.MAX_VALUE);
  private static final double SUPPLEMENTARY_TPD_NUMERICAL_FLOOR = -1.0e-6;
  private static final String STABILITY_OUTCOME_NOT_EVALUATED = "not evaluated";
  private String lastStabilityOutcome = STABILITY_OUTCOME_NOT_EVALUATED;
  private boolean lastStabilityAnalysisFailed = false;
  private String lastStabilityAnalysisFailureMessage = "";
  private double[] lastTangentPlaneDistances = new double[0];

  protected double safeExp(double value) {
    if (Double.isNaN(value)) {
      return Double.NaN;
    }
    if (value < LOG_MIN_EXP) {
      return Double.MIN_NORMAL;
    }
    if (value > LOG_MAX_EXP) {
      return Double.MAX_VALUE;
    }
    return Math.exp(value);
  }

  /**
   * Normalizes non-negative stability weights without overflowing their sum.
   *
   * @param phase trial phase receiving the normalized composition
   * @param weights finite trial weights in component order
   * @throws IllegalStateException if the trial has invalid weights or no positive weight
   */
  static void normalizeStabilityTrial(neqsim.thermo.phase.PhaseInterface phase, double[] weights) {
    double largestWeight = 0.0;
    for (double weight : weights) {
      if (!Double.isFinite(weight) || weight < 0.0) {
        throw new IllegalStateException("Invalid stability trial weight");
      }
      largestWeight = Math.max(largestWeight, weight);
    }
    if (!(largestWeight > 0.0)) {
      throw new IllegalStateException("Stability trial has no positive weight");
    }
    double scaledSum = 0.0;
    for (double weight : weights) {
      scaledSum += weight / largestWeight;
    }
    for (int component = 0; component < weights.length; component++) {
      phase.getComponent(component).setx((weights[component] / largestWeight) / scaledSum);
    }
  }

  /**
   * Resets the diagnostic fields before a new stability decision is attempted.
   */
  protected void resetStabilityDiagnostics() {
    usingDirectVleSeed = false;
    lastStabilityOutcome = STABILITY_OUTCOME_NOT_EVALUATED;
    lastStabilityAnalysisFailed = false;
    lastStabilityAnalysisFailureMessage = "";
    lastTangentPlaneDistances = new double[0];
  }

  /**
   * Records the high-level outcome of the most recent stability decision.
   *
   * @param outcome short text describing the stability path and decision
   */
  protected void recordStabilityOutcome(String outcome) {
    lastStabilityOutcome = outcome == null ? STABILITY_OUTCOME_NOT_EVALUATED : outcome;
  }

  /**
   * Records that a stability calculation failed and stores its diagnostic message.
   *
   * @param exception exception raised during stability analysis or stability gating
   */
  protected void recordStabilityAnalysisFailure(Exception exception) {
    lastStabilityAnalysisFailed = true;
    lastStabilityAnalysisFailureMessage = exception == null ? "" : exception.getMessage();
  }

  /**
   * Stores the current tangent-plane-distance values for diagnostics.
   */
  protected void recordTangentPlaneDistances() {
    if (tm == null) {
      lastTangentPlaneDistances = new double[0];
    } else {
      lastTangentPlaneDistances = Arrays.copyOf(tm, tm.length);
    }
  }

  /**
   * Gets the high-level outcome of the most recent stability decision.
   *
   * @return stability outcome text
   */
  public String getLastStabilityOutcome() {
    return lastStabilityOutcome;
  }

  /**
   * Checks whether the most recent stability analysis failed before reaching a decision.
   *
   * @return true if the last stability analysis or stability gate threw an exception
   */
  public boolean hasLastStabilityAnalysisFailed() {
    return lastStabilityAnalysisFailed;
  }

  /**
   * Gets the failure message from the most recent failed stability analysis.
   *
   * @return failure message, or an empty string if no failure has been recorded
   */
  public String getLastStabilityAnalysisFailureMessage() {
    return lastStabilityAnalysisFailureMessage;
  }

  /**
   * Gets the tangent-plane-distance values from the most recent stability analysis.
   *
   * @return copy of the recorded tangent-plane-distance values
   */
  public double[] getLastTangentPlaneDistances() {
    return Arrays.copyOf(lastTangentPlaneDistances, lastTangentPlaneDistances.length);
  }

  int lowestGibbsEnergyPhase = 0;
  SysNewtonRhapsonTPflash secondOrderSolver;

  /**
   * Discards the cached second-order TP solver, so that the next run of this operation seeds its Newton stage from the
   * system's current phase split rather than from the split of its previous run.
   *
   * <p>
   * Within one run the cached solver carries the accepted Newton step from call to call. Across runs its unknowns
   * describe the previous flash, at another pressure, temperature or phase pair. An outer flash that re-runs one inner
   * TP operation at many states, and needs each inner result to be independent of the previous one, calls this first.
   * </p>
   */
  void discardSecondOrderSolver() {
    secondOrderSolver = null;
  }

  /** Set true to do solid phase check and calculations. */
  protected boolean solidCheck = false;
  protected boolean stabilityCheck = false;
  protected boolean findLowestGibbsPhaseIsChecked = false;

  /**
   * findLowestGibbsEnergyPhase.
   *
   * @return a int
   */
  public int findLowestGibbsEnergyPhase() {
    if (!findLowestGibbsPhaseIsChecked) {
      // Trial system for the tangent-plane analysis: only its thermodynamic state is used.
      minimumGibbsEnergySystem = system.cloneThermoOnly();
      minimumGibbsEnergySystem.init(0);
      if (minimumGibbsEnergySystem.getTotalNumberOfMoles() < 1e-20) {
        minimumGibbsEnergySystem.setTotalNumberOfMoles(1.0);
      }
      minimumGibbsEnergySystem.init(1);
      if ((minimumGibbsEnergySystem.getPhase(0).getGibbsEnergy() * (1.0
          - Math.signum(minimumGibbsEnergySystem.getPhase(0).getGibbsEnergy()) * 1e-8)) < minimumGibbsEnergySystem
              .getPhase(1).getGibbsEnergy()) {
        lowestGibbsEnergyPhase = 0;
      } else {
        lowestGibbsEnergyPhase = 1;
      }
      findLowestGibbsPhaseIsChecked = true;
    }
    return lowestGibbsEnergyPhase;
  }

  /**
   * Checks for a low-pressure hydrocarbon feed where a trace heavy tail can be hidden by a methane-rich homogeneous
   * reference.
   *
   * <p>
   * This gate is deliberately narrow. It requires at least four active hydrocarbon or inert components, a methane-rich
   * feed, at least one mole percent of components whose critical temperature is well above the system temperature, and
   * a broad critical-temperature span. The supplementary tangent-plane trials still have to establish a negative
   * tangent-plane distance before a split is accepted.
   * </p>
   *
   * @return true when the feed qualifies for the low-pressure high-volatility stability retry
   */
  private boolean isLowPressureHighVolatilityHydrocarbonFeed() {
    double pressureBar = system.getPressure();
    if (!(pressureBar > 0.0 && pressureBar < 50.0) || system.doMultiPhaseCheck() || solidCheck
        || system.doSolidPhaseCheck() || system.getHydrateCheck() || system.isMultiphaseWaxCheck()
        || system.isForcePhaseTypes() || !system.allowPhaseShift()
        || !system.isImplementedCompositionDeriativesofFugacity() || !(system.getPhase(0) instanceof PhaseEosInterface)
        || !(Math.abs(pressureBar - system.getPhase(1).getPressure()) < 1.0e-5)) {
      return false;
    }

    int activeComponents = 0;
    double methaneFraction = 0.0;
    double condensableFraction = 0.0;
    double minimumCriticalTemperature = Double.POSITIVE_INFINITY;
    double maximumCriticalTemperature = Double.NEGATIVE_INFINITY;
    double temperatureK = system.getTemperature();

    for (int componentIndex = 0; componentIndex < system.getPhase(0).getNumberOfComponents(); componentIndex++) {
      ComponentInterface component = system.getPhase(0).getComponent(componentIndex);
      double feedFraction = component.getz();
      if (feedFraction <= 1.0e-8) {
        continue;
      }
      if ((!component.isHydrocarbon() && !component.isInert()) || component.getIonicCharge() != 0
          || component.isIsIon()) {
        return false;
      }

      activeComponents++;
      if ("methane".equalsIgnoreCase(component.getComponentName())) {
        methaneFraction += feedFraction;
      }
      double criticalTemperature = component.getTC();
      if (Double.isFinite(criticalTemperature) && criticalTemperature > 0.0) {
        minimumCriticalTemperature = Math.min(minimumCriticalTemperature, criticalTemperature);
        maximumCriticalTemperature = Math.max(maximumCriticalTemperature, criticalTemperature);
        if (criticalTemperature > temperatureK + 80.0) {
          condensableFraction += feedFraction;
        }
      }
    }

    return activeComponents >= 4 && methaneFraction >= 0.5 && condensableFraction >= 1.0e-2
        && maximumCriticalTemperature - minimumCriticalTemperature >= 300.0;
  }

  /**
   * Retry stability analysis with amplified Wilson K-values using an independent system clone. Called when the standard
   * stability analysis declares the system stable, to catch near-critical instability (e.g. near the cricondenbar where
   * Wilson K values approach 1 and standard trials converge to trivial solutions).
   *
   * <p>
   * Runs at moderate-to-high pressure, or below 50 bar for feeds containing more than one mole percent hydrogen or a
   * narrowly qualified methane-rich hydrocarbon feed with a condensable heavy tail. It only proceeds when the Wilson
   * K-value sums, tangent-plane result, or strongly separated low-pressure Wilson trial indicate a missed phase
   * boundary. The existing tangent-plane acceptance and non-physical-state rollback gates avoid false positives in
   * clearly single-phase systems.
   *
   * @param lowPressureHighVolatilityFeed whether the feed qualifies for the low-pressure hydrocarbon search
   * @return true if instability was found (K-values on system are updated)
   */
  private boolean amplifiedKStabilityRetry(boolean lowPressureHighVolatilityFeed) {
    int numComp = system.getPhase(0).getNumberOfComponents();
    double tempK = system.getTemperature();
    double presBar = system.getPressure();

    // Detect trivial solution: standard analysis set tm ≈ 0 instead of finding
    // a meaningful stationary point. Bypass all pre-screening gates in this case.
    // Exception: nearly-pure systems (max z > 0.999) legitimately have tm ≈ 0
    // because a single dominant component is genuinely stable — not a trivial
    // convergence failure — so skip the bypass for those systems.
    double maxZ = 0.0;
    for (int i = 0; i < numComp; i++) {
      double zi = system.getPhase(0).getComponent(i).getz();
      if (zi > maxZ) {
        maxZ = zi;
      }
    }
    boolean nearlyPure = maxZ > 0.999;
    boolean trivialSolution = !nearlyPure && ((Math.abs(tm[0]) < 1e-12) || (Math.abs(tm[1]) < 1e-12));

    boolean hydrogenRichFeed = false;
    for (int i = 0; i < numComp; i++) {
      ComponentInterface component = system.getPhase(0).getComponent(i);
      if ("hydrogen".equalsIgnoreCase(component.getComponentName()) && component.getz() > 1.0e-2) {
        hydrogenRichFeed = true;
        break;
      }
    }

    // Most supplementary retries target moderate-to-high-pressure near-critical VLE. Hydrogen
    // binaries and narrowly qualified methane-rich feeds with a condensable heavy tail can have
    // equally difficult, highly asymmetric boundaries below 50 bar, so retain the later
    // tangent-plane screens instead of rejecting them only on pressure.
    boolean needsLowPressureHydrocarbonRetry = presBar < 50.0 && !hydrogenRichFeed;
    if (needsLowPressureHydrocarbonRetry && !lowPressureHighVolatilityFeed) {
      return false;
    }

    double sumwVapor = 0.0;
    double sumwLiquid = 0.0;
    double[] wilsonK = new double[numComp];
    for (int i = 0; i < numComp; i++) {
      double zi = system.getPhase(0).getComponent(i).getz();
      if (zi < 1e-100 || system.getPhase(0).getComponent(i).getIonicCharge() != 0) {
        wilsonK[i] = 1.0;
        continue;
      }
      double tc = system.getPhase(0).getComponent(i).getTC();
      double pc = system.getPhase(0).getComponent(i).getPC();
      double omega = system.getPhase(0).getComponent(i).getAcentricFactor();
      wilsonK[i] = (pc / presBar) * Math.exp(5.373 * (1.0 + omega) * (1.0 - tc / tempK));
      sumwVapor += zi * wilsonK[i];
      if (wilsonK[i] > 1e-30) {
        sumwLiquid += zi / wilsonK[i];
      }
    }
    // Only retry when Wilson K sums indicate proximity to a phase boundary.
    // At the bubble point sum(z*K)=1; at the dew point sum(z/K)=1.
    // Use range [0.7, 2.4] to catch near-cricondenbar (sumw ≈ 0.7-1.8)
    // while excluding supercritical single-component systems (e.g. CO2 at
    // 100 bar, 298K gives sumwVapor ≈ 0.65) and well-separated phases.
    boolean nearBubblePoint = (sumwVapor > 0.7 && sumwVapor < 2.4);
    boolean nearDewPoint = (sumwLiquid > 0.7 && sumwLiquid < 2.4);
    // Also retry when standard stability analysis produced marginal tm values
    // (|tm| < 0.1). This catches cases where Wilson K sums are outside [0.7, 2.4]
    // due to highly asymmetric K-values (e.g. methane/n-heptane) but the stability
    // result is genuinely uncertain. Wilson K is only an approximation — the actual
    // EOS K-values can differ significantly for asymmetric systems.
    boolean tmNearZero = (Math.abs(tm[0]) < 0.1 || Math.abs(tm[1]) < 0.1);
    if (needsLowPressureHydrocarbonRetry ? !(sumwVapor > 2.4 && sumwLiquid > 2.4)
        : !trivialSolution && !nearBubblePoint && !nearDewPoint && !tmNearZero) {
      return false;
    }
    // Skip retry for near-pure component systems: for a single component,
    // sumwVapor * sumwLiquid = K * (1/K) = 1. For multicomponent mixtures
    // near a phase boundary, this product is >> 1 due to K-value spread.
    // A threshold of 2.0 reliably discriminates the two cases.
    // However, when Wilson K ≈ 1 for all components (very near-critical),
    // sumwVapor * sumwLiquid can drop below 2.0 even for multicomponent
    // mixtures. Detect this and skip the filter when K-values show no spread.
    double maxLnK = 0.0;
    for (int i = 0; i < numComp; i++) {
      double zi = system.getPhase(0).getComponent(i).getz();
      if (zi > 1e-100 && system.getPhase(0).getComponent(i).getIonicCharge() == 0) {
        maxLnK = Math.max(maxLnK, Math.abs(Math.log(wilsonK[i])));
      }
    }
    boolean wilsonKNearUnity = maxLnK < 0.5;
    if (sumwVapor * sumwLiquid < 2.0 && !wilsonKNearUnity) {
      return false;
    }

    // Compute reference chemical potentials (d vector)
    double[] d = new double[numComp];
    for (int i = 0; i < numComp; i++) {
      d[i] = minGibsPhaseLogZ[i] + minGibsLogFugCoef[i];
    }

    // Reuse the existing clone from findLowestGibbsEnergyPhase() instead of creating
    // a second clone. stabilityAnalysis() has already run on this system, but
    // amplifiedKStabilityRetry sets its own trial compositions and re-initializes,
    // so the prior state doesn't matter. The calling code (stabilityCheck) always
    // reinitializes the original system after this method returns.
    SystemInterface testSystem = minimumGibbsEnergySystem;

    // Determine if we need composition-perturbation trials.
    // When Wilson K ≈ 1 for all components (near-critical), simple amplification
    // of ln(K) ≈ 0 produces trivial initial guesses. In this case, use
    // heavy/light component weighting to generate non-trivial trial compositions.
    boolean useCompositionPerturbation = wilsonKNearUnity || trivialSolution || needsLowPressureHydrocarbonRetry;

    // Number of trials: 2 standard (amplified K vapor/liquid) + 2 perturbation
    // (heavy-enriched / light-enriched) when near-critical or trivial solution
    // + 1 near-pure heaviest component trial for dew-point detection
    int numTrials = useCompositionPerturbation ? 5 : 2;

    for (int trial = 0; trial < numTrials; trial++) {
      double[] Wi = new double[numComp];
      double[] logWi = new double[numComp];
      double[] oldlogw = new double[numComp];

      double sumwTrial = 0.0;

      if (trial < 2) {
        // Standard amplified Wilson K-value trials
        for (int i = 0; i < numComp; i++) {
          double zi = testSystem.getPhase(0).getComponent(i).getz();
          if (zi < 1e-100 || testSystem.getPhase(0).getComponent(i).getIonicCharge() != 0) {
            Wi[i] = 1e-50;
            logWi[i] = Math.log(Wi[i]);
            oldlogw[i] = logWi[i];
            sumwTrial += Wi[i];
            continue;
          }
          double tc = testSystem.getPhase(0).getComponent(i).getTC();
          double pc = testSystem.getPhase(0).getComponent(i).getPC();
          double omega = testSystem.getPhase(0).getComponent(i).getAcentricFactor();
          double lnKwilson = Math.log(pc / presBar) + 5.373 * (1.0 + omega) * (1.0 - tc / tempK);
          // Use stronger amplification factor (4.0 instead of 2.5) when near-critical
          double ampFactor = useCompositionPerturbation ? 4.0 : 2.5;
          double amplifiedLnK = ampFactor * lnKwilson;

          if (trial == 0) {
            Wi[i] = zi * Math.exp(amplifiedLnK);
          } else {
            Wi[i] = zi * Math.exp(-amplifiedLnK);
          }
          logWi[i] = Math.log(Wi[i]);
          oldlogw[i] = logWi[i];
          sumwTrial += Wi[i];
        }
      } else if (trial <= 3) {
        // Composition-perturbation trials for near-critical systems.
        // Trial 2: heavy-enriched (weight by Tc — higher Tc components get more)
        // Trial 3: light-enriched (weight by 1/Tc — lower Tc components get more)
        double maxTc = 0.0;
        for (int i = 0; i < numComp; i++) {
          double tc = testSystem.getPhase(0).getComponent(i).getTC();
          if (tc > maxTc) {
            maxTc = tc;
          }
        }
        if (maxTc < 1.0) {
          maxTc = 1.0;
        }

        for (int i = 0; i < numComp; i++) {
          double zi = testSystem.getPhase(0).getComponent(i).getz();
          if (zi < 1e-100 || testSystem.getPhase(0).getComponent(i).getIonicCharge() != 0) {
            Wi[i] = 1e-50;
            logWi[i] = Math.log(Wi[i]);
            oldlogw[i] = logWi[i];
            sumwTrial += Wi[i];
            continue;
          }
          double tc = testSystem.getPhase(0).getComponent(i).getTC();
          double tcNorm = tc / maxTc;
          if (trial == 2) {
            // Heavy-enriched: boost components with high Tc (liquid-like)
            Wi[i] = zi * Math.pow(tcNorm, 3.0);
          } else {
            // Light-enriched: boost components with low Tc (vapor-like)
            Wi[i] = zi * Math.pow(1.0 / (tcNorm + 0.01), 3.0);
          }
          logWi[i] = Math.log(Wi[i]);
          oldlogw[i] = logWi[i];
          sumwTrial += Wi[i];
        }
      } else {
        // Trial 4: near-pure heaviest component trial for dew-point detection.
        int heaviestIdx = 0;
        double heaviestTc = 0.0;
        for (int i = 0; i < numComp; i++) {
          double zi = testSystem.getPhase(0).getComponent(i).getz();
          if (zi < 1e-100) {
            continue;
          }
          double tc = testSystem.getPhase(0).getComponent(i).getTC();
          if (tc > heaviestTc) {
            heaviestTc = tc;
            heaviestIdx = i;
          }
        }
        for (int i = 0; i < numComp; i++) {
          if (testSystem.getPhase(0).getComponent(i).getz() < 1e-100
              || testSystem.getPhase(0).getComponent(i).getIonicCharge() != 0) {
            Wi[i] = 1e-50;
          } else if (i == heaviestIdx) {
            Wi[i] = 1.0;
          } else {
            Wi[i] = 1e-6;
          }
          logWi[i] = Math.log(Wi[i]);
          oldlogw[i] = logWi[i];
          sumwTrial += Wi[i];
        }
      }

      // Normalize and set trial composition on phase 1 of the test system
      for (int i = 0; i < numComp; i++) {
        testSystem.getPhase(1).getComponent(i).setx(Wi[i] / sumwTrial);
      }

      // Successive substitution iteration with DEM acceleration
      int maxiter = 100;
      int accelInterval = 5;
      double err;
      double[] f = new double[numComp];
      double fNorm = 1e10;
      double fNormOld;
      boolean converged = false;
      double[] prevDelta = new double[numComp];
      for (int iter = 1; iter <= maxiter; iter++) {
        err = 0.0;
        System.arraycopy(logWi, 0, oldlogw, 0, numComp);

        try {
          testSystem.init(1, 1);
        } catch (Exception ex) {
          break; // NaN or other error in molar volume — abandon this trial
        }
        fNormOld = fNorm;
        for (int i = 0; i < numComp; i++) {
          f[i] = Math.sqrt(Wi[i])
              * (Math.log(Wi[i]) + testSystem.getPhase(1).getComponent(i).getLogFugacityCoefficient() - d[i]);
        }
        fNorm = stabilityResidualNorm(f);
        if (fNorm > fNormOld && iter > 3) {
          if (iter > 10) {
            break;
          }
        }

        // Standard successive substitution step
        for (int i = 0; i < numComp; i++) {
          logWi[i] = d[i] - testSystem.getPhase(1).getComponent(i).getLogFugacityCoefficient();
          Wi[i] = safeExp(logWi[i]);
        }

        double[] curDelta = new double[numComp];
        for (int i = 0; i < numComp; i++) {
          curDelta[i] = logWi[i] - oldlogw[i];
        }

        // DEM acceleration every accelInterval steps
        if (iter % accelInterval == 0 && fNorm < fNormOld && iter > accelInterval) {
          double dot1 = 0.0;
          double dot2 = 0.0;
          for (int i = 0; i < numComp; i++) {
            dot1 += curDelta[i] * prevDelta[i];
            dot2 += prevDelta[i] * prevDelta[i];
          }
          if (dot2 > 1e-20) {
            double lambda = dot1 / dot2;
            if (lambda > 0.0 && lambda < 1.0) {
              double accelFactor = lambda / (1.0 - lambda);
              for (int i = 0; i < numComp; i++) {
                logWi[i] += accelFactor * curDelta[i];
                Wi[i] = safeExp(logWi[i]);
              }
            }
          }
        }

        // Track SSI step delta for next acceleration (use raw, not accelerated)
        for (int i = 0; i < numComp; i++) {
          prevDelta[i] = curDelta[i];
          err += Math.abs(curDelta[i]);
        }

        sumwTrial = 0.0;
        for (int i = 0; i < numComp; i++) {
          sumwTrial += Wi[i];
        }
        for (int i = 0; i < numComp; i++) {
          testSystem.getPhase(1).getComponent(i).setx(Wi[i] / sumwTrial);
        }

        if (oneNorm(f) < 1e-6 && err < 1e-6) {
          converged = true;
          break;
        }

        // Early termination: if sum(Wi) is well below 1 after enough iterations,
        // the system is clearly stable — no phase split. Skip remaining iterations.
        if (iter > 5 && sumwTrial < 0.8) {
          break;
        }
      }

      // Compute tm = 1 - sum(Wi)
      double tmVal = 1.0;
      for (int i = 0; i < numComp; i++) {
        tmVal -= Wi[i];
      }

      // If first standard trial converged to clearly stable (tmVal > 0.1),
      // skip the second standard trial — both directions agree on stability.
      if (trial == 0 && converged && tmVal > 0.1) {
        // Jump to perturbation trials if near-critical, otherwise done
        if (useCompositionPerturbation) {
          trial = 1; // Will increment to 2 on next loop iteration
          continue;
        } else {
          break;
        }
      }

      // Only accept instability if its reduced TPD also exceeds the numerical resolution of
      // this supplementary SSI solve. Its residual and step convergence limits are both 1e-6,
      // so smaller negative values cannot be distinguished reliably from solver noise.
      double tmThreshold = Math.min(tmLimit, SUPPLEMENTARY_TPD_NUMERICAL_FLOOR);
      if (converged && tmVal < tmThreshold) {
        // Verify non-trivial: trial composition different from feed
        double dot = 0.0;
        double nW = 0.0;
        double nF = 0.0;
        for (int i = 0; i < numComp; i++) {
          double xT = testSystem.getPhase(1).getComponent(i).getx();
          double xF = testSystem.getPhase(0).getComponent(i).getz();
          dot += xT * xF;
          nW += xT * xT;
          nF += xF * xF;
        }
        double cos = dot / (Math.sqrt(nW) * Math.sqrt(nF) + 1e-100);
        if (cos < 0.9999) {
          if (needsLowPressureHydrocarbonRetry) {
            if (seedLowPressureHydrocarbonSplit(testSystem.getPhase(1).getMolarComposition())) {
              return true;
            }
            continue;
          }
          // Found genuine instability — set K-values on the system
          for (int i = 0; i < numComp; i++) {
            double xTrial = testSystem.getPhase(1).getComponent(i).getx();
            double zFeed = testSystem.getPhase(0).getComponent(i).getz();
            if (zFeed > 1e-100 && xTrial > 1e-100) {
              double kVal = zFeed / xTrial;
              system.getPhase(0).getComponent(i).setK(kVal);
              system.getPhase(1).getComponent(i).setK(kVal);
            }
          }
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Converts an unstable liquid trial into a feasible, converged seed for the ordinary TP iteration.
   *
   * <p>
   * Using the normalized trial directly as {@code K = z / xTrial} fixes the Rachford–Rice root at beta = 1. The
   * unnormalized tangent-plane weights can instead put every K below unity. Withdraw a quarter of the maximum feasible
   * amount of the liquid trial from the feed and relax that interior split using a fresh Gibbs-energy Newton solver.
   * Allow a decrease in the fugacity residual to guide Newton steps once Gibbs-energy changes are at floating-point
   * resolution. Only transfer K-values from a distinct, balanced, lower-Gibbs equilibrium.
   * </p>
   *
   * @param trialComposition normalized composition of the unstable liquid trial
   * @return true if the converged candidate supplied K-values
   */
  private boolean seedLowPressureHydrocarbonSplit(double[] trialComposition) {
    double[] feed = system.getzvector();
    double maximumLiquidFraction = 1.0;
    for (int component = 0; component < feed.length; component++) {
      if (!(feed[component] > 2.0e-15) || !(trialComposition[component] > 0.0)) {
        return false;
      }
      maximumLiquidFraction = Math.min(maximumLiquidFraction, feed[component] / trialComposition[component]);
    }
    double liquidFraction = 0.25 * maximumLiquidFraction;
    double vaporFraction = 1.0 - liquidFraction;
    if (liquidFraction <= phaseFractionMinimumLimit) {
      return false;
    }

    try {
      SystemInterface candidate = system.cloneThermoOnly();
      candidate.init(0);
      candidate.init(1);
      double referenceGibbs = Math.min(candidate.getPhase(0).getGibbsEnergy(), candidate.getPhase(1).getGibbsEnergy());
      candidate.setBeta(vaporFraction);
      for (int component = 0; component < feed.length; component++) {
        double liquidComposition = trialComposition[component];
        candidate.getPhase(1).getComponent(component).setx(liquidComposition);
        candidate.getPhase(0).getComponent(component)
            .setx((feed[component] - liquidFraction * liquidComposition) / vaporFraction);
      }
      candidate.init(1);
      SysNewtonRhapsonTPflash solver = new SysNewtonRhapsonTPflash(candidate, 2, feed.length);
      for (int step = 0; step < 24; step++) {
        double change = solver.solveWithResidualFallback();
        if (!Double.isFinite(change)) {
          return false;
        }
        if (change < 1.0e-12) {
          break;
        }
      }
      solver.initForSeedValidation();
      double candidateGibbs = candidate.getGibbsEnergy();
      if (!Double.isFinite(candidateGibbs) || !Double.isFinite(referenceGibbs)
          || candidateGibbs >= referenceGibbs - Math.abs(referenceGibbs) * 1.0e-8
          || !TPflash.isBalancedEquilibriumCandidate(candidate)) {
        return false;
      }
      for (int component = 0; component < feed.length; component++) {
        double k = candidate.getPhase(0).getComponent(component).getK();
        system.getPhase(0).getComponent(component).setK(k);
        system.getPhase(1).getComponent(component).setK(k);
      }
      return true;
    } catch (Exception ex) {
      logger.debug("Low-pressure hydrocarbon stability seed did not converge: {}", ex.getMessage());
      return false;
    }
  }

  /**
   * Limit the binary stability trial to molecular ammonia and water with the qualified cubic models. Subclasses may
   * have different association, reaction or liquid-phase models.
   *
   * @return true when a vapor-liquid split may be seeded from the binary trial
   */
  private boolean isAmmoniaWaterVleTrial() {
    return (system.getClass() == SystemPrEos.class || system.getClass() == SystemSrkEos.class)
        && system.hasComponent("ammonia") && system.hasComponent("water")
        && system.getPhase(0).getComponent("ammonia").getz() > 0.0
        && system.getPhase(0).getComponent("water").getz() > 0.0 && !solidCheck && !system.doSolidPhaseCheck()
        && !system.isChemicalSystem() && !system.isForcePhaseTypes() && system.allowPhaseShift();
  }

  /**
   * Evaluates ordinary trial phases in homogeneous-reference order.
   *
   * <p>
   * Enhanced and automatic-LLE filtering contexts visit vapor then liquid for a liquid reference, and liquid then vapor
   * for a gas reference. The legacy traversal and tangent-plane reset policy remain unchanged. A bounded trial search
   * is not a proof of global stability.
   *
   * @throws neqsim.util.exception.IsNaNException if any.
   * @throws neqsim.util.exception.TooManyIterationsException if any.
   */
  public void stabilityAnalysis()
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    double[] logWi = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] deltalogWi = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] oldDeltalogWi = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] oldoldDeltalogWi = new double[system.getPhases()[0].getNumberOfComponents()];
    double[][] Wi = new double[2][system.getPhases()[0].getNumberOfComponents()];

    boolean secondOrderStabilityAnalysis = false;
    double[] oldlogw = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] oldoldlogw = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] oldoldoldlogw = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] d = new double[system.getPhases()[0].getNumberOfComponents()];
    double[][] x = new double[2][system.getPhases()[0].getNumberOfComponents()];
    double[] error = new double[2];
    tm = new double[2];
    double[] alpha = null;
    double[] f = new double[system.getPhases()[0].getNumberOfComponents()];
    double[][] df = null;
    // Reduced from 100 - Wilson K-value initialization converges faster
    int maxiterations = 50;
    // Acceleration interval reduced from 7 to 5 for faster convergence
    int accelerateInterval = 5;
    double fNorm = 1.0e10;
    double fNormOld = 0.0;
    SystemInterface clonedSystem = minimumGibbsEnergySystem;
    double[] sumw = new double[2];
    sumw[1] = 0.0;
    sumw[0] = 0.0;
    for (int i = 0; i < clonedSystem.getPhase(0).getNumberOfComponents(); i++) {
      // Skip ions in sumw calculation - they don't participate in VLE
      if (clonedSystem.getPhase(0).getComponent(i).getK() < 1e-30) {
        continue;
      }
      sumw[1] += clonedSystem.getPhase(0).getComponent(i).getz() / clonedSystem.getPhase(0).getComponent(i).getK();
      if (clonedSystem.getPhase(0).getComponent(i).getz() > 0) {
        sumw[0] += clonedSystem.getPhase(0).getComponent(i).getK() * clonedSystem.getPhase(0).getComponent(i).getz();
      }
    }

    int start = 0;
    int end = 1;
    int mult = 1;

    if (lowestGibbsEnergyPhase == 0) {
      start = end;
      end = 0;
      mult = -1;
    }

    for (int i = 0; i < clonedSystem.getPhase(0).getNumberOfComponents(); i++) {
      // For ions (K < 1e-30), keep them entirely in liquid phase
      if (clonedSystem.getPhase(0).getComponent(i).getK() < 1e-30) {
        clonedSystem.getPhase(1).getComponent(i).setx(clonedSystem.getPhase(0).getComponent(i).getz());
        clonedSystem.getPhase(0).getComponent(i).setx(1e-50);
        continue;
      }
      clonedSystem.getPhase(1).getComponent(i).setx(
          clonedSystem.getPhase(0).getComponent(i).getz() / clonedSystem.getPhase(0).getComponent(i).getK() / sumw[1]);
      clonedSystem.getPhase(0).getComponent(i).setx(
          clonedSystem.getPhase(0).getComponent(i).getK() * clonedSystem.getPhase(0).getComponent(i).getz() / sumw[0]);
    }

    // Enhanced/LLE contexts retain nontrivial tangent-plane results. A liquid reference visits
    // vapor then liquid in ascending index order; the descending comparison otherwise skips both.
    boolean useNonTrivialFiltering = shouldApplyEnhancedMultiPhaseCheck() || shouldRunAutomaticLLECheck();
    // Keep the existing dry CO2 trials. A resolved gas and oil trial pair can also expose
    // incipient VLE in a CO2-free feed. Avoid extra trials for ordinary gas-only states.
    boolean checkVle = !useNonTrivialFiltering && !system.doMultiPhaseCheck() && !system.isChemicalSystem()
        && !solidCheck && system.supportsDirectTpdStabilitySeed()
        && (!system.hasComponent("water") || system.getPhase(0).getComponent("water").getz() == 0.0)
        && !system.isForcePhaseTypes() && system.allowPhaseShift() && (system.hasComponent("CO2")
            || (system.getPhase(0).getType() == PhaseType.GAS && system.getPhase(1).getType() == PhaseType.OIL));
    for (int component = 0; component < d.length; component++) {
      d[component] = minGibsPhaseLogZ[component] + minGibsLogFugCoef[component];
    }
    if (checkVle) {
      // Try the Wilson direction with the larger Rachford-Rice endpoint excess first. A
      // retained seed returns immediately, avoiding a second full stability iteration.
      start = sumw[1] > sumw[0] ? 0 : 1;
      end = 1 - start;
      mult = end > start ? 1 : -1;
    } else if (d.length == 2 && isAmmoniaWaterVleTrial()) {
      // Strong ammonia-water attraction can leave a dense feed with a downhill ammonia-rich
      // vapor trial. Keep the reference-based order and verify the normalized TPD directly
      // before the legacy reset discards the trial (Michelsen, Fluid Phase Equilibria 9, 1982).
      checkVle = true;
    }
    boolean ascendingTrials = (useNonTrivialFiltering || checkVle) && mult > 0;
    for (int j = start; ascendingTrials ? j <= end : j >= end; j += mult) {
      for (int i = 0; i < clonedSystem.getPhases()[0].getNumberOfComponents(); i++) {
        Wi[j][i] = clonedSystem.getPhase(j).getComponent(i).getx();
        if (Wi[j][i] == 0.0) {
          // Keep the log-space trial finite. Feed amounts and final compositions stay zero.
          Wi[j][i] = Double.MIN_NORMAL;
        }
        logWi[i] = Math.log(Wi[j][i]);
      }
      iterations = 0;
      fNorm = 1.0e10;
      boolean acceleration = true;
      double olderror = 1.0e10;

      do {
        iterations++;
        error[j] = 0.0;

        for (int i = 0; i < clonedSystem.getPhases()[0].getNumberOfComponents(); i++) {
          oldoldoldlogw[i] = oldoldlogw[i];
          oldoldlogw[i] = oldlogw[i];
          oldlogw[i] = logWi[i];

          oldoldDeltalogWi[i] = oldoldlogw[i] - oldoldoldlogw[i];
          oldDeltalogWi[i] = oldlogw[i] - oldoldlogw[i];
        }

        if ((iterations <= maxiterations - 10) || !system.isImplementedCompositionDeriativesofFugacity()) {
          try {
            clonedSystem.init(1, j);
          } catch (Exception e) {
            logger.debug("Stability analysis init(1) failed: {}", e.getMessage());
            break;
          }
          fNormOld = fNorm;
          for (int i = 0; i < clonedSystem.getPhases()[0].getNumberOfComponents(); i++) {
            f[i] = Math.sqrt(Wi[j][i])
                * (Math.log(Wi[j][i]) + clonedSystem.getPhase(j).getComponent(i).getLogFugacityCoefficient() - d[i]);
          }
          fNorm = stabilityResidualNorm(f);
          if (fNorm > fNormOld && iterations > 3 && (iterations - 1) % accelerateInterval != 0) {
            if (iterations > 10) {
              break;
            }
          }
          if (iterations % accelerateInterval == 0 && fNorm < fNormOld && !secondOrderStabilityAnalysis
              && acceleration) {
            // DEM acceleration (Michelsen 1982b, Risnes et al. 1981)
            // Dominant eigenvalue estimate: λ = (Δg_n · Δg_{n-1}) / (Δg_{n-1} ·
            // Δg_{n-1})
            double prod1 = 0.0;
            double prod2 = 0.0;
            for (i = 0; i < clonedSystem.getPhases()[0].getNumberOfComponents(); i++) {
              prod1 += deltalogWi[i] * oldDeltalogWi[i];
              prod2 += oldDeltalogWi[i] * oldDeltalogWi[i];
            }

            if (prod2 > 1e-20) {
              double lambda = prod1 / prod2;
              // Only accelerate if 0 < λ < 1 (convergent regime)
              if (lambda > 0.0 && lambda < 1.0) {
                double accelFactor = lambda / (1.0 - lambda);
                for (i = 0; i < clonedSystem.getPhases()[0].getNumberOfComponents(); i++) {
                  logWi[i] += accelFactor * deltalogWi[i];
                  error[j] += Math.abs((logWi[i] - oldlogw[i]) / oldlogw[i]);
                  Wi[j][i] = safeExp(logWi[i]);
                }
              }
            }
            if (error[j] > olderror) {
              acceleration = false;
            }
          } else {
            // successive substitution
            for (int i = 0; i < clonedSystem.getPhases()[0].getNumberOfComponents(); i++) {
              logWi[i] = d[i] - clonedSystem.getPhase(j).getComponent(i).getLogFugacityCoefficient();
              error[j] += Math.abs((logWi[i] - oldlogw[i]) / oldlogw[i]);
              Wi[j][i] = safeExp(logWi[i]);
            }
          }
        } else {
          if (!secondOrderStabilityAnalysis) {
            alpha = new double[system.getPhases()[0].getNumberOfComponents()];
            df = new double[system.getPhases()[0].getNumberOfComponents()][system.getPhases()[0]
                .getNumberOfComponents()];
            secondOrderStabilityAnalysis = true;
          }

          try {
            clonedSystem.init(3, j);
          } catch (Exception e) {
            logger.debug("Stability analysis init(3) failed: {}", e.getMessage());
            break;
          }
          for (int i = 0; i < clonedSystem.getPhases()[0].getNumberOfComponents(); i++) {
            alpha[i] = 2.0 * Math.sqrt(Wi[j][i]);
          }

          for (int i = 0; i < clonedSystem.getPhases()[0].getNumberOfComponents(); i++) {
            f[i] = Math.sqrt(Wi[j][i])
                * (Math.log(Wi[j][i]) + clonedSystem.getPhase(j).getComponent(i).getLogFugacityCoefficient() - d[i]);
            for (int k = 0; k < clonedSystem.getPhases()[0].getNumberOfComponents(); k++) {
              double kronDelt = (i == k) ? 1.5 : 0.0;
              df[i][k] = kronDelt
                  + Math.sqrt(Wi[j][k] * Wi[j][i]) * clonedSystem.getPhase(j).getComponent(i).getdfugdn(k);
            }
          }

          double[] dx = ALGEBRA.scale(ALGEBRA.solve(df, f), -1.0);
          for (int i = 0; i < clonedSystem.getPhases()[0].getNumberOfComponents(); i++) {
            Wi[j][i] = Math.pow((alpha[i] + dx[i]) / 2.0, 2.0);
            logWi[i] = Math.log(Wi[j][i]);
            error[j] += Math.abs((logWi[i] - oldlogw[i]) / oldlogw[i]);
          }

        }

        sumw[j] = 0.0;
        for (int i = 0; i < clonedSystem.getPhases()[0].getNumberOfComponents(); i++) {
          sumw[j] += Wi[j][i];
        }

        for (int i = 0; i < clonedSystem.getPhases()[0].getNumberOfComponents(); i++) {
          deltalogWi[i] = logWi[i] - oldlogw[i];
        }
        normalizeStabilityTrial(clonedSystem.getPhase(j), Wi[j]);
        olderror = error[j];
      } while ((oneNorm(f) > 1e-3 && error[j] > 1e-3 && iterations < maxiterations)
          || (iterations % accelerateInterval) == 0 || iterations < 3);

      if (iterations >= maxiterations) {
        throw new neqsim.util.exception.TooManyIterationsException("too many iterations", null, maxiterations);
      }

      tm[j] = 1.0;
      for (int i = 0; i < clonedSystem.getPhases()[0].getNumberOfComponents(); i++) {
        tm[j] -= Wi[j][i];
        x[j][i] = clonedSystem.getPhase(j).getComponent(i).getx();
      }

      if (checkVle) {
        // 1 - sum(W) is only a screening estimate. Verify the normalized TPD before
        // retaining any seed, including the interval missed by the coarser SSI cutoff.
        boolean candidate = tm[j] < tmLimit;
        // A slow trial can stop with 1 - sum(W) slightly positive while the stationary TPD is negative.
        // Near stationarity the energy error is quadratic in the residual. Allow one decade for a flat
        // mode. This budgets two bounded corrections without changing the physical acceptance tests.
        if (!candidate && !secondOrderStabilityAnalysis && iterations > 2 * accelerateInterval && fNorm < 1.0e-3
            && tm[j] < 10.0 * fNorm * fNorm) {
          candidate = refineMarginalVleTrial(clonedSystem, j, d, logWi, deltalogWi, Wi[j], fNorm);
        }
        tm[j] = 0.0;
        if (candidate && retainIncipientVleSeed(clonedSystem, j, d)) {
          return;
        }
        continue;
      }
      if (tm[j] < tmLimit && error[j] < 1e-6) {
        break;
      } else {
        tm[j] = 1.0;
      }
    }

    // Improved trivial solution detection using cosine similarity.
    // Use strict compatibility gating: enable non-trivial filtering for enhanced/LLE-auto
    // contexts, keep legacy tm-reset behavior for baseline default mode.
    if (useNonTrivialFiltering) {
      for (int trialPhase = 0; trialPhase < 2; trialPhase++) {
        double dotProduct = 0.0;
        double normW = 0.0;
        double normFeed = 0.0;
        for (int i = 0; i < clonedSystem.getPhase(0).getNumberOfComponents(); i++) {
          double xTrial = x[trialPhase][i];
          double xFeed = minimumGibbsEnergySystem.getPhase(lowestGibbsEnergyPhase).getComponent(i).getx();
          dotProduct += xTrial * xFeed;
          normW += xTrial * xTrial;
          normFeed += xFeed * xFeed;
        }
        double cosineSimilarity = dotProduct / (Math.sqrt(normW) * Math.sqrt(normFeed) + 1e-100);
        // If cosine similarity > 0.9999, compositions are nearly identical (trivial solution).
        if (cosineSimilarity > 0.9999) {
          tm[trialPhase] = 0.0;
        }
      }
    } else {
      tm[0] = 0.0;
      tm[1] = 0.0;
    }

    if (((tm[0] < tmLimit) || (tm[1] < tmLimit)) && !(Double.isNaN(tm[0]) || (Double.isNaN(tm[1])))) {
      for (int i = 0; i < clonedSystem.getPhases()[0].getNumberOfComponents(); i++) {
        if (system.getPhase(0).getComponent(i).getx() < 1e-100) {
          continue;
        }
        if (tm[0] < tmLimit) {
          system.getPhases()[1].getComponent(i)
              .setK(clonedSystem.getPhase(0).getComponent(i).getx() / clonedSystem.getPhase(1).getComponent(i).getx());
          system.getPhases()[0].getComponent(i)
              .setK(clonedSystem.getPhase(0).getComponent(i).getx() / clonedSystem.getPhase(1).getComponent(i).getx());
        } else if (tm[1] < tmLimit) {
          system.getPhases()[1].getComponent(i)
              .setK(clonedSystem.getPhase(0).getComponent(i).getx() / clonedSystem.getPhase(1).getComponent(i).getx());
          system.getPhases()[0].getComponent(i)
              .setK(clonedSystem.getPhase(0).getComponent(i).getx() / clonedSystem.getPhase(1).getComponent(i).getx());
        } else {
          logger.info("error in stability analysis");
          system.init(0);
        }

        if (Double.isNaN(tm[j])) {
          tm[j] = 0;
        }
      }
    }
  }

  /**
   * Refines a marginal stability trial in log weights before the normalized TPD check.
   *
   * <p>
   * This is a bounded adaptation of dominant eigenvalue acceleration for successive substitution (Michelsen, 1982, "The
   * isothermal flash problem. Part I. Stability", doi:10.1016/0378-3812(82)85001-2). For a contracting mode, successive
   * increments satisfy deltaNext = lambda * deltaPrevious. Least-squares projection estimates lambda and the remaining
   * geometric sum is deltaNext / (1 - lambda). The existing trial work arrays are reused.
   * </p>
   *
   * @param trial working stability system
   * @param phase trial phase index
   * @param d feed log composition plus log fugacity coefficient
   * @param logWeights current unnormalized log weights
   * @param delta previous log-weight increment, overwritten with the new increment
   * @param weights trial weight workspace
   * @param residual norm of the last square-root-weighted stationarity residual
   * @return true if the extrapolated trial is ready for independent stability verification
   */
  private boolean refineMarginalVleTrial(SystemInterface trial, int phase, double[] d, double[] logWeights,
      double[] delta, double[] weights, double residual) {
    // Skip trials whose composition is already close to the feed on the scale of the last
    // substitution. This factor of ten limits the work spent resolving nearly trivial trials.
    double distance = 0.0;
    for (int i = 0; i < d.length; i++) {
      ComponentInterface component = trial.getPhase(phase).getComponent(i);
      distance += Math.abs(component.getx() - component.getz());
    }
    if (!(distance > 10.0 * residual)) {
      return false;
    }
    trial.init(1, phase);
    double projection = 0.0;
    double normSquared = 0.0;
    for (int i = 0; i < d.length; i++) {
      ComponentInterface component = trial.getPhase(phase).getComponent(i);
      if (component.getz() == 0.0) {
        delta[i] = 0.0;
        continue;
      }
      double increment = d[i] - component.getLogFugacityCoefficient() - logWeights[i];
      projection += increment * delta[i];
      normSquared += delta[i] * delta[i];
      delta[i] = increment;
    }
    if (!(projection > 0.0 && projection < normSquared)) {
      return false;
    }
    // Cap the extrapolation by the original iteration budget when the estimated mode approaches unity.
    double factor = Math.min(50.0, normSquared / (normSquared - projection));
    for (int i = 0; i < d.length; i++) {
      weights[i] = safeExp(logWeights[i] + factor * delta[i]);
    }
    normalizeStabilityTrial(trial.getPhase(phase), weights);
    // Evaluate a fresh substitution at the extrapolated composition. The geometric estimate
    // alone can undershoot a flat minimum near the bubble or dew point.
    trial.init(1, phase);
    // With a step f times the first increment, the projected ratio r of the new increment
    // to the first one is approximately 1 - f(1 - lambda). Thus f/(1-r) estimates the
    // remaining acceleration. Take the plain substitution if the projection is unreliable.
    double correlation = 0.0;
    double stepSquared = 0.0;
    for (int i = 0; i < d.length; i++) {
      ComponentInterface component = trial.getPhase(phase).getComponent(i);
      logWeights[i] += factor * delta[i];
      weights[i] = component.getz() == 0.0 ? 0.0 : d[i] - component.getLogFugacityCoefficient() - logWeights[i];
      correlation += weights[i] * delta[i];
      stepSquared += delta[i] * delta[i];
    }
    if (correlation >= 0.0 && correlation < stepSquared) {
      factor = Math.min(50.0, factor * stepSquared / (stepSquared - correlation));
    } else {
      factor = 1.0;
    }
    for (int i = 0; i < d.length; i++) {
      weights[i] = trial.getPhase(phase).getComponent(i).getz() == 0.0 ? 0.0
          : safeExp(logWeights[i] + factor * weights[i]);
    }
    normalizeStabilityTrial(trial.getPhase(phase), weights);
    return true;
  }

  /**
   * Verifies the normalized tangent-plane distance directly, without assuming stationarity of the substitution iterate.
   * Use the feed as the other phase and retain the fugacity ratio scale so Rachford-Rice starts inside the interval
   * even near a dew point.
   *
   * <p>
   * Michelsen (1982), "The isothermal flash problem. Part I. Stability", doi:10.1016/0378-3812(82)85001-2. A single
   * normalized composition with sum(x_i (ln(x_i) + ln(phi_i) - d_i)) below the ordinary stability limit proves
   * instability. This direct test does not require a stationary trial, unlike the reduced 1 - sum(W) approximation used
   * by the supplementary iterations.
   * </p>
   *
   * @param trial working stability system
   * @param phase trial phase index
   * @param d feed log composition plus log fugacity coefficient
   * @return true if a downhill trial with an interior split was retained
   */
  private boolean retainIncipientVleSeed(SystemInterface trial, int phase, double[] d) {
    trial.init(1, phase);
    double tpd = 0.0;
    double sumK = 0.0;
    double sumInverseK = 0.0;
    double[] ratios = new double[d.length];
    for (int i = 0; i < d.length; i++) {
      double z = trial.getPhase(phase).getComponent(i).getz();
      double x = trial.getPhase(phase).getComponent(i).getx();
      double logPhi = trial.getPhase(phase).getComponent(i).getLogFugacityCoefficient();
      if (z == 0.0) {
        // The limit of x ln(x) is zero. Any finite K is immaterial to Rachford-Rice for z = 0.
        ratios[i] = 1.0;
        continue;
      }
      if (z < 0.0 || x <= 0.0) {
        return false;
      }
      tpd += x * (Math.log(x) + logPhi - d[i]);
      double logRatio = minGibsLogFugCoef[i] - logPhi;
      ratios[i] = Math.exp(phase == 0 ? logRatio : -logRatio);
      sumK += z * ratios[i];
      sumInverseK += z / ratios[i];
    }
    if (!(tpd < tmLimit && sumK > 1.0 && sumInverseK > 1.0 && Double.isFinite(sumK + sumInverseK))) {
      return false;
    }
    incipientVleRatios = ratios;
    return true;
  }

  /**
   * Tries pure-component trial phases to detect liquid-liquid equilibrium (LLE) instability.
   *
   * <p>
   * The standard {@link #stabilityAnalysis()} uses Wilson K-value based initial guesses, which assume gas-liquid
   * equilibrium (GLE). At temperatures well below the critical temperature of the lightest component, Wilson K-values
   * converge to values less than 1 for all components, making them ineffective for detecting LLE. This method
   * complements the standard analysis by initializing trial phases as nearly-pure heaviest and lightest components,
   * which is the same approach used by {@link TPmultiflash}.
   * </p>
   *
   * @return true if LLE instability was detected and K-values have been set on the system
   */
  protected boolean pureComponentStabilityTrials() {
    int numComp = system.getPhase(0).getNumberOfComponents();
    if (numComp <= 1) {
      return false;
    }

    // Reference chemical potentials from the lowest Gibbs energy phase
    double[] d = new double[numComp];
    for (int ic = 0; ic < numComp; ic++) {
      d[ic] = minGibsPhaseLogZ[ic] + minGibsLogFugCoef[ic];
    }

    SystemInterface clonedSystem = minimumGibbsEnergySystem;
    int trialPhaseIdx = 1; // Use phase index 1 for trial composition

    // Find the heaviest and lightest hydrocarbon components for targeted trials
    double mMax = 0.0;
    double mMin = 1e10;
    int heavyComp = -1;
    int lightComp = -1;
    for (int ic = 0; ic < numComp; ic++) {
      if (clonedSystem.getPhase(0).getComponent(ic).getz() < 1e-50) {
        continue;
      }
      double mw = clonedSystem.getPhase(0).getComponent(ic).getMolarMass();
      if (mw > mMax) {
        mMax = mw;
        heavyComp = ic;
      }
      if (mw < mMin) {
        mMin = mw;
        lightComp = ic;
      }
    }

    LinkedHashSet<Integer> trialSet = new LinkedHashSet<Integer>();
    if (heavyComp >= 0) {
      trialSet.add(Integer.valueOf(heavyComp));
    }
    if (lightComp >= 0) {
      trialSet.add(Integer.valueOf(lightComp));
    }
    if (shouldApplyEnhancedMultiPhaseCheck()) {
      int dominantComp = -1;
      double dominantZ = -1.0;
      for (int ic = 0; ic < numComp; ic++) {
        double zi = clonedSystem.getPhase(0).getComponent(ic).getz();
        if (zi > dominantZ) {
          dominantZ = zi;
          dominantComp = ic;
        }
      }
      if (dominantComp >= 0) {
        trialSet.add(Integer.valueOf(dominantComp));
      }
    }
    ArrayList<Integer> trialComponents = new ArrayList<Integer>(trialSet);
    for (int ti = 0; ti < trialComponents.size(); ti++) {
      int jc = trialComponents.get(ti).intValue();

      // Set trial phase to nearly pure component jc
      double[] logWi = new double[numComp];
      for (int ic = 0; ic < numComp; ic++) {
        double nomb = (ic == jc) ? 1.0 : 1.0e-12;
        if (clonedSystem.getPhase(0).getComponent(ic).getz() < 1e-100) {
          nomb = 0.0;
        }
        logWi[ic] = (nomb > 1e-100) ? Math.log(nomb) : -10000.0;
        clonedSystem.getPhase(trialPhaseIdx).getComponent(ic).setx(nomb > 0 ? nomb : 1e-50);
      }

      // Ensure the trial phase uses the liquid root of the cubic EOS.
      clonedSystem.setPhaseType(trialPhaseIdx, PhaseType.LIQUID);

      // Successive substitution iteration with DEM acceleration
      int maxIter = 80;
      int accelInterval = 5;
      double err = 1.0e10;
      boolean converged = false;
      double[] oldLogWi = new double[numComp];
      double[] prevDelta = new double[numComp];
      for (int iter = 0; iter < maxIter; iter++) {
        double errOld = err;
        err = 0.0;
        System.arraycopy(logWi, 0, oldLogWi, 0, numComp);

        try {
          clonedSystem.init(1, trialPhaseIdx);
        } catch (Exception ex) {
          break;
        }

        // Standard SSI step
        for (int ic = 0; ic < numComp; ic++) {
          if (clonedSystem.getPhase(0).getComponent(ic).getz() > 1e-100 && !Double
              .isInfinite(clonedSystem.getPhase(trialPhaseIdx).getComponent(ic).getLogFugacityCoefficient())) {
            logWi[ic] = d[ic] - clonedSystem.getPhase(trialPhaseIdx).getComponent(ic).getLogFugacityCoefficient();
          }
        }

        // DEM acceleration (Michelsen 1982b) every accelInterval steps
        if (iter > 0 && iter % accelInterval == 0 && err < errOld) {
          double dot1 = 0.0;
          double dot2 = 0.0;
          for (int ic = 0; ic < numComp; ic++) {
            double curDelta = logWi[ic] - oldLogWi[ic];
            dot1 += curDelta * prevDelta[ic];
            dot2 += prevDelta[ic] * prevDelta[ic];
          }
          if (dot2 > 1e-20) {
            double lambda = dot1 / dot2;
            if (lambda > 0.0 && lambda < 1.0) {
              double accelFactor = lambda / (1.0 - lambda);
              for (int ic = 0; ic < numComp; ic++) {
                logWi[ic] += accelFactor * (logWi[ic] - oldLogWi[ic]);
              }
            }
          }
        }

        // Track step delta for next acceleration
        for (int ic = 0; ic < numComp; ic++) {
          prevDelta[ic] = logWi[ic] - oldLogWi[ic];
          err += Math.abs(prevDelta[ic]);
        }

        // Update trial phase composition
        double sumW = 0.0;
        for (int ic = 0; ic < numComp; ic++) {
          double wi = safeExp(logWi[ic]);
          sumW += wi;
        }
        for (int ic = 0; ic < numComp; ic++) {
          double wi = safeExp(logWi[ic]);
          clonedSystem.getPhase(trialPhaseIdx).getComponent(ic).setx(wi / sumW);
        }

        if (err < 1e-9) {
          converged = true;
          break;
        }
        if (iter > 10 && err > errOld * 2.0) {
          break; // diverging badly
        }
        // Early termination: clearly stable (sum(Wi) well below 1)
        if (iter > 5 && sumW < 0.8) {
          break;
        }
      }

      if (!converged) {
        logger.debug("Pure-component trial (comp {}) did not converge after {} iterations", jc, maxIter);
        continue;
      }

      // Calculate tangent plane distance
      double tmVal = 1.0;
      for (int ic = 0; ic < numComp; ic++) {
        if (clonedSystem.getPhase(0).getComponent(ic).getz() > 1e-100) {
          tmVal -= safeExp(logWi[ic]);
        }
      }

      // Check trivial solution using L1-norm (same approach as TPmultiflash)
      double xL1Diff = 0.0;
      for (int ic = 0; ic < numComp; ic++) {
        double xTrial = clonedSystem.getPhase(trialPhaseIdx).getComponent(ic).getx();
        double xFeed = clonedSystem.getPhase(0).getComponent(ic).getx();
        xL1Diff += Math.abs(xTrial - xFeed);
      }
      if (xL1Diff < 1e-4) {
        continue; // trivial solution
      }

      if (tmVal < tmLimit) {
        // Instability detected - set K-values from trial composition
        logger.debug("LLE instability detected via pure-component trial (comp {})", jc);
        for (int ic = 0; ic < numComp; ic++) {
          double xTrial = clonedSystem.getPhase(trialPhaseIdx).getComponent(ic).getx();
          double xFeed = clonedSystem.getPhase(0).getComponent(ic).getx();
          double kVal = (xFeed > 1e-100 && xTrial > 1e-100) ? xFeed / xTrial : 1.0;
          system.getPhase(0).getComponent(ic).setK(kVal);
          system.getPhase(1).getComponent(ic).setK(kVal);
        }
        return true;
      } else {
        logger.debug("Pure-component trial (comp {}) converged: tmVal={}, xL1Diff={}", jc, tmVal, xL1Diff);
      }
    }
    return false;
  }

  /**
   * Determine whether automatic LLE supplementary stability checks should be enabled.
   *
   * <p>
   * Automatic checks are enabled for systems where LLE/VLLE is common even if users have not explicitly turned on
   * {@code setMultiPhaseCheck(true)}.
   * </p>
   *
   * @return true if automatic LLE checks should run
   */
  protected boolean shouldRunAutomaticLLECheck() {
    if (system == null || system.getPhase(0).getNumberOfComponents() <= 1) {
      return false;
    }
    // If the user explicitly disabled multi-phase check, respect that
    if (!system.doMultiPhaseCheck() && !system.doEnhancedMultiPhaseCheck()) {
      return false;
    }
    String modelName = system.getModelName() == null ? "" : system.getModelName();
    String lowerModelName = modelName.toLowerCase();
    if (modelName.contains("CPA") || lowerModelName.contains("electrolyte") || lowerModelName.contains("pitzer")) {
      return true;
    }
    // Keep water-triggered automatic LLE checks compatibility-safe by requiring either
    // enhanced mode or explicit user opt-in for LLE checks.
    if (system.hasComponent("water")) {
      return system.doEnhancedMultiPhaseCheck();
    }

    return system.isChemicalSystem() && system.doEnhancedMultiPhaseCheck();
  }

  /**
   * Determines whether enhanced multiphase stability numerics should be applied.
   *
   * <p>
   * Enhanced checks are intended for systems where ordinary Wilson K-value stability analysis is known to miss polar,
   * associating, electrolyte, or sour-fluid liquid splits. Hydrocarbon-only PR/SRK mixtures are handled by the ordinary
   * multiphase flash path; applying the enhanced numerical filters there can create isolated phase-map artifacts near
   * phase boundaries.
   * </p>
   *
   * @return true if enhanced stability checks are enabled and the active mixture contains components that need the
   * enhanced path
   */
  protected boolean shouldApplyEnhancedMultiPhaseCheck() {
    if (system == null || !system.doEnhancedMultiPhaseCheck()) {
      return false;
    }
    if (system.isChemicalSystem()) {
      return true;
    }
    String modelName = system.getModelName() == null ? "" : system.getModelName();
    String lowerModelName = modelName.toLowerCase();
    if (modelName.contains("CPA") || lowerModelName.contains("electrolyte") || lowerModelName.contains("pitzer")) {
      return true;
    }
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      ComponentInterface component = system.getPhase(0).getComponent(i);
      if (component.getz() < 1.0e-50) {
        continue;
      }
      String componentName = component.getComponentName();
      if (componentName == null) {
        continue;
      }
      String lowerComponentName = componentName.toLowerCase();
      if (isEnhancedStabilityComponent(lowerComponentName)) {
        return true;
      }
      if (!component.isHydrocarbon() && !component.isInert()) {
        return true;
      }
    }
    return false;
  }

  /**
   * Checks whether a component name is associated with enhanced multiphase stability behavior.
   *
   * @param lowerComponentName component name converted to lower case
   * @return true if the component should keep enhanced multiphase stability checks active
   */
  private boolean isEnhancedStabilityComponent(String lowerComponentName) {
    return lowerComponentName.equals("water") || lowerComponentName.equals("co2")
        || lowerComponentName.equals("carbon dioxide") || lowerComponentName.equals("h2s")
        || lowerComponentName.equals("hydrogen sulfide") || lowerComponentName.equals("methanol")
        || lowerComponentName.equals("ethanol") || lowerComponentName.equals("meg") || lowerComponentName.equals("deg")
        || lowerComponentName.equals("teg") || lowerComponentName.equals("mea") || lowerComponentName.equals("dea")
        || lowerComponentName.equals("mdea") || lowerComponentName.equals("ammonia") || lowerComponentName.equals("nh3")
        || lowerComponentName.equals("so2");
  }

  /**
   * stabilityCheck.
   *
   * @return a boolean
   */
  public boolean stabilityCheck() {
    resetStabilityDiagnostics();
    incipientVleRatios = null;
    boolean stable = false;
    lowestGibbsEnergyPhase = findLowestGibbsEnergyPhase();
    if (system.getPhase(lowestGibbsEnergyPhase).getNumberOfComponents() > 1) {
      try {
        stabilityAnalysis();
        recordTangentPlaneDistances();
      } catch (Exception ex) {
        logger.debug("Stability analysis did not converge: {}", ex.getMessage());
        recordStabilityAnalysisFailure(ex);
        if (tm == null || tm.length < 2) {
          recordStabilityOutcome("stability analysis failed - continuing TPflash iteration");
          return false;
        }
        recordTangentPlaneDistances();
      }
    }
    if (tm[0] > tmLimit && tm[1] > tmLimit && shouldRetainIonicPhaseEstimate()) {
      recordStabilityOutcome("deferred to ionic multiphase stability");
      return false;
    }
    if (tm[0] > tmLimit && tm[1] > tmLimit && !system.isChemicalSystem()
        || system.getPhase(0).getNumberOfComponents() == 1) {
      // Standard analysis declares stable. Try supplementary stability trials.
      boolean retryFoundInstability = false;
      boolean ambiguousStability = Math.abs(tm[0]) < 5e-2 || Math.abs(tm[1]) < 5e-2;
      boolean doLLESupplementaryCheck = shouldRunAutomaticLLECheck();
      // Save K-vector BEFORE running supplementary trials, since the trial
      // functions themselves may commit non-physical K-values to the system
      // phases (e.g. K~5e5 for methane near cricondenbar). If post-trial init
      // throws NaN we revert to these pre-trial K-values, not the corrupted
      // post-trial ones. The trials always run (they catch legitimate
      // near-cricondenbar VLE that the standard analysis misses); the revert
      // logic below is the safety net for non-physical trial seeds.
      double[] preTrialKvector = null;
      try {
        preTrialKvector = system.getKvector();
        if (preTrialKvector != null) {
          preTrialKvector = preTrialKvector.clone();
        }
      } catch (Exception ignored) {
        preTrialKvector = null;
      }
      // Amplified K-value trials catch near-critical VLE instability (near cricondenbar) and
      // narrowly qualified low-pressure high-volatility hydrocarbon splits.
      boolean lowPressureHighVolatilityFeed = isLowPressureHighVolatilityHydrocarbonFeed();
      if ((tm[0] < 0.5 || tm[1] < 0.5 || ambiguousStability || lowPressureHighVolatilityFeed)
          && !system.getModelName().contains("CPA")) {
        retryFoundInstability = amplifiedKStabilityRetry(lowPressureHighVolatilityFeed);
      }
      // Pure-component trials catch LLE instability (Wilson K fails at T << Tc).
      // Skip when standard stability analysis gives a clear "stable" verdict
      // (both tm values comfortably positive), since the expensive trials
      // (3 components x 80 iterations x init(1) each) rarely find instability
      // in that regime.
      if (!retryFoundInstability && doLLESupplementaryCheck && (tm[0] < 1.0 || tm[1] < 1.0 || ambiguousStability)) {
        retryFoundInstability = pureComponentStabilityTrials();
      }
      // Preserve previously successful roots and use the same rollback checks for the fallback.
      if (!retryFoundInstability && incipientVleRatios != null) {
        usingDirectVleSeed = true;
        for (int i = 0; i < incipientVleRatios.length; i++) {
          system.getPhase(0).getComponent(i).setK(incipientVleRatios[i]);
          system.getPhase(1).getComponent(i).setK(incipientVleRatios[i]);
        }
        retryFoundInstability = true;
      }
      if (retryFoundInstability) {
        // Supplementary trial found instability. The trial-seeded K-values may
        // produce a non-physical state (PR cubic with no real Z root → NaN in
        // molarVolumeAnalytical). If init(1) throws, restore the PRE-trial
        // K-vector and revert to the single-phase declaration.
        double[] savedKvector = preTrialKvector;
        try {
          RachfordRice rachfordRice = new RachfordRice();
          try {
            system.setBeta(rachfordRice.calcBeta(system.getKvector(), system.getzvector()));
          } catch (Exception ex) {
            if (!Double.isNaN(rachfordRice.getBeta()[0])) {
              system.setBeta(rachfordRice.getBeta()[0]);
            } else {
              system.setBeta(Double.NaN);
            }
          }
          system.calc_x_y();
          system.init(1);
          recordStabilityOutcome("unstable - supplementary stability trial");
          stable = false;
        } catch (Exception ex) {
          usingDirectVleSeed = false;
          // Supplementary trial seeded a non-physical 2-phase split. Revert.
          logger.debug("Supplementary trial K-values produced non-physical state ({}); reverting to stable",
              ex.getMessage());
          if (savedKvector != null) {
            int nComp = system.getPhase(0).getNumberOfComponents();
            for (int i = 0; i < nComp && i < savedKvector.length; i++) {
              system.getPhase(0).getComponent(i).setK(savedKvector[i]);
              system.getPhase(1).getComponent(i).setK(savedKvector[i]);
            }
          }
          recordStabilityOutcome("stable - supplementary trial reverted (non-physical state)");
          stable = true;
          system.init(0);
          system.setNumberOfPhases(1);
          if (lowestGibbsEnergyPhase == 0) {
            system.setPhaseType(0, PhaseType.GAS);
          } else {
            system.setPhaseType(0, PhaseType.LIQUID);
          }
          system.init(1);
          if (solidCheck && !system.doMultiPhaseCheck()) {
            this.solidPhaseFlash();
          }
        }
      } else {
        if (lastStabilityAnalysisFailed) {
          recordStabilityOutcome("stable after supplementary fallback");
        } else {
          recordStabilityOutcome("stable");
        }
        stable = true;
        system.init(0);
        system.setNumberOfPhases(1);
        if (lowestGibbsEnergyPhase == 0) {
          system.setPhaseType(0, PhaseType.GAS);
        } else {
          system.setPhaseType(0, PhaseType.LIQUID);
        }
        system.init(1);
        if (solidCheck && !system.doMultiPhaseCheck()) {
          this.solidPhaseFlash();
        }
      }
    } else {
      recordStabilityOutcome("unstable - tangent plane distance");
      RachfordRice rachfordRice = new RachfordRice();
      try {
        system.setBeta(rachfordRice.calcBeta(system.getKvector(), minimumGibbsEnergySystem.getzvector()));
      } catch (Exception ex) {
        if (!Double.isNaN(rachfordRice.getBeta()[0])) {
          system.setBeta(rachfordRice.getBeta()[0]);
          logger.error(ex.getMessage(), ex);
        } else {
          system.setBeta(phaseFractionWithBoundedKValues());
        }
      }
      system.calc_x_y();
      system.init(1);
    }

    return stable;
  }

  /**
   * Finds the start phase fraction again when a stability trial gave equilibrium ratios that overflow the solver.
   *
   * <p>
   * A trial phase can end with almost nothing of a component, and the ratio to the other phase is then as large as
   * 1e178. The Rachford-Rice equation squares it, so the phase fraction was NaN, and so were the phase amounts and the
   * volume in all later steps. The ratios are limited to the same range as in the successive substitution. The ratios
   * of ions are far below that range on purpose, since they keep the ions in the liquid, and are not changed.
   * </p>
   *
   * @return phase fraction for the limited ratios, or one half when the equation still has no solution
   */
  private double phaseFractionWithBoundedKValues() {
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      ComponentInterface component = system.getPhase(0).getComponent(i);
      if (component.getIonicCharge() == 0 && !component.isIsIon()) {
        double ratio = Math.max(1.0e-50, Math.min(1.0e50, component.getK()));
        component.setK(ratio);
        system.getPhase(1).getComponent(i).setK(ratio);
      }
    }
    try {
      return new RachfordRice().calcBeta(system.getKvector(), minimumGibbsEnergySystem.getzvector());
    } catch (Exception ex) {
      logger.debug("No start phase fraction from the stability trial: {}", ex.getMessage());
      return 0.5;
    }
  }

  /**
   * Preserves an interior aqueous split for the ion-aware multiphase flash.
   *
   * <p>
   * The ordinary tangent-plane trials have not established an instability of the homogeneous reference. For
   * non-reactive electrolyte CPA, the supplementary pure-component trials can treat ions as independent species,
   * replacing a useful two-phase estimate with K-values that do not respect aqueous ion confinement. Continue the
   * two-phase iteration from the current estimate so that the multiphase solver can assess additional phases and
   * restore the conserved ion inventory. The existing homogeneous and specialized flash paths retain their
   * phase-selection logic.
   * </p>
   *
   * @return true when the current estimate is an interior aqueous split with multiphase checking enabled
   */
  private boolean shouldRetainIonicPhaseEstimate() {
    if (!(system instanceof SystemElectrolyteCPAstatoil) || !system.doMultiPhaseCheck() || system.isChemicalSystem()
        || !system.hasIons() || system.isForcePhaseTypes() || !system.allowPhaseShift() || solidCheck
        || system.doSolidPhaseCheck() || system.getHydrateCheck() || system.isMultiphaseWaxCheck()
        || system.getNumberOfPhases() != 2) {
      return false;
    }
    PhaseType first = system.getPhase(0).getType();
    PhaseType second = system.getPhase(1).getType();
    double beta = system.getBeta();
    double minimumBeta = 1.1 * phaseFractionMinimumLimit;
    return (first == PhaseType.AQUEOUS) != (second == PhaseType.AQUEOUS) && beta > minimumBeta
        && beta < 1.0 - minimumBeta;
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    system.display();
  }

  /**
   * solidPhaseFlash.
   */
  public void solidPhaseFlash() {
    boolean solidPhase = false;
    double frac = 0;
    int solid = 0;
    double[] tempVar = new double[system.getPhases()[0].getNumberOfComponents()];

    if (!system.hasSolidPhase()) {
      system.setNumberOfPhases(system.getNumberOfPhases() + 1);
      system.setPhaseIndex(system.getNumberOfPhases() - 1, 3);
    }
    system.init(1);

    for (int k = 0; k < system.getPhase(0).getNumberOfComponents(); k++) {
      if (system.getPhase(0).getComponent(k).doSolidCheck()) {
        tempVar[k] = system.getPhase(0).getComponent(k).getz();
        for (int i = 0; i < system.getNumberOfPhases() - 1; i++) {
          tempVar[k] -= system.getBeta(i) * system.getPhase(PhaseType.SOLID).getComponent(k).getFugacityCoefficient()
              / system.getPhase(i).getComponent(k).getFugacityCoefficient();
        }

        if (tempVar[k] > 0.0 && tempVar[k] > frac) {
          solidPhase = true;
          solid = k;
          frac = tempVar[k];
          for (int p = 0; p < system.getPhases()[0].getNumberOfComponents(); p++) {
            system.getPhase(PhaseType.SOLID).getComponent(p).setx(1.0e-20);
          }
          system.getPhase(PhaseType.SOLID).getComponents()[solid].setx(1.0);
        }
        // logger.info("tempVar: " + tempVar[k]);
      }
    }

    if (solidPhase) {
      if (frac < system.getPhases()[0].getComponents()[solid].getz() + 1e10) {
        for (int i = 0; i < system.getNumberOfPhases() - 1; i++) {
          // system.getPhases()[i].getComponents()[solid].setx(1.0e-10);
        }
        system.init(1);
        // logger.info("solid phase will form..." + system.getNumberOfPhases());
        // logger.info("freezing component " + solid);
        system.setBeta(system.getNumberOfPhases() - 1, frac);
        system.initBeta();
        system.setBeta(system.getNumberOfPhases() - 1,
            system.getPhase(PhaseType.SOLID).getComponent(solid).getNumberOfmoles() / system.getNumberOfMoles());
        // double phasetot=0.0;
        // for(int ph=0;ph<system.getNumberOfPhases();ph++){
        // phasetot += system.getPhase(ph).getBeta();
        // }
        // for(int ph=0;ph<system.getNumberOfPhases();ph++){
        // system.setBeta(ph, system.getPhase(ph).getBeta()/phasetot);
        // }
        system.init(1);
        // for(int ph=0;ph<system.getNumberOfPhases();ph++){
        // logger.info("beta " + system.getPhase(ph).getBeta());
        // }
        // TPmultiflash operation = new TPmultiflash(system, true);
        // operation.run();
        SolidFlash solflash = new SolidFlash(system);
        solflash.setSolidComponent(solid);
        solflash.run();
      } else {
        // logger.info("all liquid will freeze out - removing liquid phase..");
        // int phasesNow = system.getNumberOfPhases()-1;
        // system.init(0);
        // system.setNumberOfPhases(phasesNow);
        // system.setNumberOfPhases(system.getNumberOfPhases()-1);
        // system.setPhaseIndex(system.getNumberOfPhases()-1, 3);
        // system.setBeta(1-system.getPhases()[0].getComponents()[solid].getz());
        // system.init(1);
        // system.init_x_y();
        // system.init(1);
        // solidPhaseFlash();
        // solid-vapor flash
      }
    } else {
      // system.setPhaseIndex(system.getNumberOfPhases() - 1,
      // system.getNumberOfPhases() - 1);
      system.setNumberOfPhases(system.getNumberOfPhases() - 1);
      // logger.info("no solid phase will form..");
    }
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }

  /** {@inheritDoc} */
  @Override
  public double[][] getPoints(int i) {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public String[][] getResultTable() {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public void addData(String name, double[][] data) {
  }
}

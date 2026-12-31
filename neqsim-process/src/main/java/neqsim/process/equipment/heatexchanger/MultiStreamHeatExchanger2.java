/*
 * MultiStreamHeatExchanger2.java
 *
 * Created on [Date]
 */

package neqsim.process.equipment.heatexchanger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.util.monitor.MultiStreamHeatExchanger2Response;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

// ================================================================
// ---- UNIT INITIATION ----
// ================================================================

/**
 * MultiStreamHeatExchanger2 class.
 *
 * @author esol
 */
public class MultiStreamHeatExchanger2 extends Heater implements MultiStreamHeatExchangerInterface {
  private static final long serialVersionUID = 1000;

  /**
   * Outcome of the last {@link #run(UUID)} call.
   */
  public enum SolverStatus {
    /** The exchanger has not been run, or was reset. */
    NOT_RUN,
    /** All specifications (energy balance and, when used, approach temperature) are met. */
    CONVERGED,
    /**
     * Specifications are met, but the pinch is set only by streams with fixed outlet temperatures, so the solved outlet
     * temperatures are not unique.
     */
    DEGENERATE,
    /**
     * The requested approach temperature cannot be met because fixed outlet temperatures leave less room than the
     * approach. The two-unknown mode attempts a best-effort result; the three-unknown mode throws without solving.
     */
    INFEASIBLE,
    /** The solver returned a best-effort result that does not meet every active specification. */
    FALLBACK,
    /** The calculation failed before a valid outlet result could be published. */
    FAILED
  }

  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(MultiStreamHeatExchanger2.class);

  SystemInterface thermoSystem;

  private double tolerance = 1e-3;
  private int maxIterations = 1000;
  private double jacobiDelta = 1e-4;

  /** Message used when the Jacobian is singular. */
  private static final String SINGULAR_JACOBIAN_MSG = "Jacobian determinant is zero";

  private final double extremeEnergy = 0.3;
  private final double extremeUA = 2.0;
  private final int extremeAttempts = 1000;

  private List<Double> prevOutletTemps = null;
  private int stallCounter = 0;
  private final int stallLimit = 50;
  private double localRange = 5.0;
  private double damping = 1.0;
  private Double approachTemperature = 5.0;
  private Double UA = null;

  private SolverStatus solverStatus = SolverStatus.NOT_RUN;
  private String solverMessage = "";
  private double maximumFeasibleApproach = Double.NaN;
  private boolean fixedOutletLimitsApproach;
  private boolean throwOnUnmetSpecification = false;

  private double hotLoad;
  private double coldLoad;
  private java.util.Map<String, java.util.List<java.util.Map<String, Object>>> compositeCurvePoints = new java.util.HashMap<>();
  private List<Double> hInlet = new ArrayList<>();
  private List<SystemInterface> fluidInlet = new ArrayList<>();
  /** Mutable per-stream flash states, kept separate from the inlet snapshots to preserve solver warm starts. */
  private List<SystemInterface> flashStates;

  private List<Double> allLoad = new ArrayList<>();
  private List<Double> hotTempAll = new ArrayList<>();
  private List<Double> coldTempAll = new ArrayList<>();
  private List<Double> tempDiff = new ArrayList<>();

  private List<StreamInterface> inStreams = new ArrayList<>();
  private List<StreamInterface> outStreams = new ArrayList<>();
  private List<String> streamTypes = new ArrayList<>();
  private List<Double> inletTemps = new ArrayList<>();
  private List<Double> outletTemps = new ArrayList<>();
  private List<Boolean> unknownOutlets = new ArrayList<>();
  private List<Double> pressures = new ArrayList<>();
  private List<Double> massFlows = new ArrayList<>();
  private List<Double> streamLoads = new ArrayList<>();

  /**
   * Constructor for MultiStreamHeatExchanger2.
   *
   * @param name Name of the heat exchanger
   */
  public MultiStreamHeatExchanger2(String name) {
    super(name);
  }

  /** {@inheritDoc} */
  @Override
  public void addInStream(StreamInterface inStream) {
    addInStreamMSHE(inStream, inStreams.isEmpty() ? "hot" : "cold", null);
  }

  /**
   * Adds an inlet stream to the multi-stream heat exchanger.
   *
   * @param inStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   * @param streamType a {@link java.lang.String} object
   * @param outletTemp a {@link java.lang.Double} object
   */
  public void addInStreamMSHE(StreamInterface inStream, String streamType, Double outletTemp) {
    addStreamState(inStream, streamType, outletTemp);
  }

  /**
   * Returns the UA supplied to the solver independently of the calculated UA.
   *
   * @return specified UA or null when none was supplied
   */
  public Double getSpecifiedUA() {
    return UA;
  }

  /**
   * Returns the thermal role of a side.
   *
   * @param index zero-based side index
   * @return hot or cold
   */
  public String getStreamType(int index) {
    return streamTypes.get(index);
  }

  /**
   * Returns the specified outlet temperature independently of a solved free outlet.
   *
   * @param index zero-based side index
   * @return specified Celsius temperature, or null for a free outlet
   */
  public Double getSpecifiedOutletTemperatureC(int index) {
    return unknownOutlets.get(index) ? null : outletTemps.get(index);
  }

  /** {@inheritDoc} */
  @Override
  protected boolean usesExternalMedium() {
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getInletStreams() {
    return new ArrayList<>(inStreams);
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getOutletStreams() {
    return new ArrayList<>(outStreams);
  }

  private void addStreamState(StreamInterface inStream, String streamType, Double outletTemp) {
    this.inStreams.add(inStream);
    StreamInterface outStream = inStream.clone();
    outStreams.add(outStream);
    streamTypes.add(streamType);
    inletTemps.add(inStream.getFluid().getTemperature("C"));
    outletTemps.add(outletTemp);
    unknownOutlets.add(outletTemp == null);
    pressures.add(inStream.getFluid().getPressure("bara"));
    massFlows.add(inStream.getFlowRate("kg/sec"));
    streamLoads.add(0.0);
  }

  private void updateStreamState(int index, StreamInterface inStream) {
    if (index < 0 || index >= inStreams.size()) {
      throw new IndexOutOfBoundsException("Stream index out of bounds.");
    }
    this.inStreams.set(index, inStream);
    StreamInterface outStream = inStream.clone();
    outStreams.set(index, outStream);
    inletTemps.set(index, inStream.getFluid().getTemperature("C"));
    pressures.set(index, inStream.getFluid().getPressure("bara"));
    massFlows.set(index, inStream.getFlowRate("kg/sec"));
    streamLoads.set(index, 0.0);
  }

  /**
   * Sets the requested minimum approach temperature.
   *
   * @param temperatureApproach finite, non-negative temperature difference in Celsius degrees
   * @throws IllegalArgumentException if the temperature difference is negative or non-finite
   */
  public void setTemperatureApproach(double temperatureApproach) {
    if (!Double.isFinite(temperatureApproach) || temperatureApproach < 0.0) {
      throw new IllegalArgumentException("Approach temperature must be finite and non-negative");
    }
    this.approachTemperature = temperatureApproach;
  }

  /** {@inheritDoc} */
  @Override
  public void setUAvalue(double UAvalue) {
    this.UA = UAvalue;
  }

  // ================================================================
  // ---- RUN SOLVER SELECTION ----
  // ================================================================

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    solverStatus = SolverStatus.NOT_RUN;
    solverMessage = "";
    maximumFeasibleApproach = Double.NaN;
    fixedOutletLimitsApproach = false;
    try {
      runCalculation(id);
    } catch (RuntimeException ex) {
      if (solverStatus != SolverStatus.INFEASIBLE && solverStatus != SolverStatus.FALLBACK) {
        solverStatus = SolverStatus.FAILED;
        solverMessage = getName() + ": calculation failed before publishing a result: " + ex.getMessage();
      }
      throw ex;
    }
  }

  /**
   * Solves, publishes and classifies the current exchanger state.
   *
   * @param id calculation identifier
   * @throws IllegalStateException for unsupported specifications or an unmet strict-mode specification
   */
  private void runCalculation(UUID id) {
    hInlet.clear();
    fluidInlet.clear();
    flashStates = new ArrayList<>();
    prevOutletTemps = null;
    stallCounter = 0;

    // Calculate inlet state caches from the current connected streams.
    for (int i = 0; i < inStreams.size(); i++) {
      SystemInterface fluid = inStreams.get(i).getFluid().clone();
      fluid.initThermoProperties();
      inletTemps.set(i, fluid.getTemperature("C"));
      pressures.set(i, fluid.getPressure("bara"));
      massFlows.set(i, inStreams.get(i).getFlowRate("kg/sec"));
      hInlet.add(fluid.getEnthalpy("kJ/kg"));
      fluidInlet.add(fluid);
      flashStates.add(fluid.clone());
    }

    int undefinedCount = 0;
    for (Boolean unknownOutlet : unknownOutlets) {
      if (unknownOutlet) {
        undefinedCount++;
      }
    }
    if (undefinedCount == 0) {
      logger.debug("No Unknown Temperatures to Solve");
    } else if (undefinedCount == 1) {
      oneUnknown();
    } else if (undefinedCount == 2) {
      checkApproachFeasibility();
      twoUnknowns();
    } else if (undefinedCount == 3) {
      checkApproachFeasibility();
      if (solverStatus == SolverStatus.INFEASIBLE) {
        solverMessage += " No best-effort result is available for the three-unknown UA solve.";
        throw new IllegalStateException(solverMessage);
      }
      if (UA == null || !Double.isFinite(UA) || UA <= 0.0) {
        throw new IllegalStateException("Three unknown outlets require a finite, positive UA specification");
      }
      threeUnknowns();
    } else {
      throw new IllegalStateException("At most three unknown outlet temperatures are supported");
    }

    for (int i = 0; i < outStreams.size(); i++) {
      outStreams.get(i).setFluid(inStreams.get(i).getFluid().clone());
      outStreams.get(i).setTemperature(outletTemps.get(i), "C");
      outStreams.get(i).setPressure(inStreams.get(i).getPressure("bara"), "bara");
      outStreams.get(i).run();
      logger.debug("Outlet temps before solving: " + outletTemps);
      logger.debug("Unknown flags: " + unknownOutlets);
    }
    if (undefinedCount == 2) {
      classifyTwoUnknownResult();
    } else {
      classifyActiveResiduals(undefinedCount);
    }
    publishHeatDuty();
    setCalculationIdentifier(id);
    if (throwOnUnmetSpecification && !isSpecificationMet()) {
      throw new IllegalStateException(solverMessage);
    }
  }

  /**
   * Publishes recoverable exchanger duty to the inherited calculated heat port.
   */
  private void publishHeatDuty() {
    if (getEnergyPort("heatDuty").isConnected()
        && getEnergyPort("heatDuty").getMode() == neqsim.process.equipment.stream.EnergyPortMode.CALCULATED) {
      getEnergyPort("heatDuty").setDuty(getDuty());
    }
  }

  // ================================================================
  // ---- ONE UNKNOWN ----
  // ================================================================

  /**
   * Calculates the outlet temperatures for the heat exchanger when there is one unknown.
   */
  public void oneUnknown() {
    List<Integer> unknownIndices = new ArrayList<>();
    int idx = -1;
    for (int i = 0; i < unknownOutlets.size(); i++) {
      if ((Boolean) unknownOutlets.get(i)) {
        idx = i;
        unknownIndices.add(i);
        break;
      }
    }
    outletTemps.set(idx, initializeOutletGuess(idx));
    for (int iteration = 0; iteration < maxIterations; iteration++) {
      boolean stalled = stallDetection(unknownIndices);
      resetOfExtremesAndStalls(unknownIndices, stalled, false);
      double[] residuals = residualFunctionOneUnknown();
      if (Math.abs(residuals[0]) < tolerance) {
        return;
      }
      double[][] jacobian = numericalJacobiOneUnknown(unknownIndices);
      double[] delta;
      try {
        delta = linearSystemOneUnknown(jacobian, residuals);
      } catch (ArithmeticException e) {
        logger.debug("Restarting one-unknown exchanger solve after singular Jacobian", e);
        resetOfExtremesAndStalls(unknownIndices, true, false);
        continue;
      }

      outletTemps.set(idx, outletTemps.get(idx) - damping * delta[0]);
    }

    throw new RuntimeException("oneUnknown(): Failed to converge after maxIterations.");
  }

  private double[] residualFunctionOneUnknown() {
    return new double[] {energyDiff()};
  }

  private double[][] numericalJacobiOneUnknown(List<Integer> unknownIndices) {
    List<Double> baseTemps = new ArrayList<>();
    for (int idx : unknownIndices) {
      baseTemps.add(outletTemps.get(idx));
    }
    double[] baseResiduals = residualFunctionOneUnknown();
    List<double[]> J = new ArrayList<>();
    for (int i = 0; i < unknownIndices.size(); i++) {
      int idx = unknownIndices.get(i);
      outletTemps.set(idx, baseTemps.get(i) + jacobiDelta);
      double[] perturbed = residualFunctionOneUnknown();
      double[] column = new double[1];
      column[0] = (perturbed[0] - baseResiduals[0]) / jacobiDelta;
      J.add(column);
      outletTemps.set(idx, baseTemps.get(i));
    }
    // Transpose manually
    double[][] jacobian = new double[1][J.size()];
    for (int i = 0; i < J.size(); i++) {
      jacobian[0][i] = J.get(i)[0];
    }
    return jacobian;
  }

  private double[] linearSystemOneUnknown(double[][] A, double[] b) {
    if (Math.abs(A[0][0]) < 1e-12) {
      throw new ArithmeticException(SINGULAR_JACOBIAN_MSG);
    }
    return new double[] {b[0] / A[0][0]};
  }

  // ================================================================
  // ---- TWO UNKNOWN ----
  // ================================================================

  /**
   * Calculates the outlet temperatures for the heat exchanger when there are two unknowns.
   */
  public void twoUnknowns() {
    List<Integer> unknownIndices = new ArrayList<>();
    for (int i = 0; i < unknownOutlets.size(); i++) {
      if ((Boolean) unknownOutlets.get(i)) {
        unknownIndices.add(i);
        outletTemps.set(i, initializeOutletGuess(i));
      }
    }
    if (solveTwoUnknownsOnEnergyManifold(unknownIndices)) {
      logger.debug("Two-unknown exchanger solve converged on the energy-balance manifold with outlet temperatures {}",
          outletTemps);
      return;
    }

    // The manifold scan leaves the closest energy-balanced (smallest pinch residual) outlet
    // temperatures in outletTemps. Preserve them so that, if the safeguarded Newton refinement
    // below cannot reach the design pinch, an intermediate recycle pass falls back to this
    // physically consistent estimate instead of aborting the whole flowsheet.
    double[] bestEffortTemps = new double[unknownIndices.size()];
    for (int i = 0; i < unknownIndices.size(); i++) {
      bestEffortTemps[i] = outletTemps.get(unknownIndices.get(i));
    }

    if (solverStatus != SolverStatus.INFEASIBLE && refineTwoUnknownsWithNewton(unknownIndices)) {
      return;
    }

    // Fall back to the best energy-balanced estimate from the manifold scan instead of
    // throwing. Energy conservation is preserved; only the design pinch may be missed on this
    // pass. The enclosing recycle refines the inlet state and a later pass reaches the pinch
    // root exactly through the deterministic manifold scan above.
    restoreUnknownTemperatures(unknownIndices, bestEffortTemps);
    balanceEnergyAtRestart(unknownIndices);
    double[] finalResiduals = residualFunctionTwoUnknowns();
    if (Math.max(Math.abs(finalResiduals[0]), Math.abs(finalResiduals[1])) >= tolerance) {
      logger.debug(
          "twoUnknowns(): using best energy-balanced fall-back (energy residual {} kW, "
              + "pinch residual {} C, inlet temperatures {}, outlet temperatures {}).",
          finalResiduals[0], finalResiduals[1], inletTemps, outletTemps);
    }
  }

  /**
   * Refines the two-unknown solution with a safeguarded Newton iteration.
   *
   * @param unknownIndices the two unknown outlet-temperature indices
   * @return true when both energy and pinch residuals converge
   */
  private boolean refineTwoUnknownsWithNewton(List<Integer> unknownIndices) {
    try {
      resetOfExtremesAndStalls(unknownIndices, false, false);
      for (int iteration = 0; iteration < maxIterations; iteration++) {
        double[] residuals = residualFunctionTwoUnknowns();
        if (Math.max(Math.abs(residuals[0]), Math.abs(residuals[1])) < tolerance) {
          logger.debug("Two-unknown exchanger solve converged with outlet temperatures {}", outletTemps);
          return true;
        }
        double[] delta;
        try {
          double[][] jacobian = numericalJacobiTwoUnknowns(unknownIndices);
          delta = linearSystemTwoUnknowns(jacobian, residuals);
        } catch (ArithmeticException e) {
          logger.debug("Restarting two-unknown exchanger solve after singular Jacobian", e);
          resetOfExtremesAndStalls(unknownIndices, true, false);
          continue;
        }

        if (!applyBacktrackingTwoUnknownStep(unknownIndices, delta, residuals)) {
          logger.debug("Restarting two-unknown exchanger solve after rejected Newton step");
          resetOfExtremesAndStalls(unknownIndices, true, false);
        }
      }
    } catch (RuntimeException ex) {
      logger.debug("Two-unknown exchanger Newton refinement failed; using best energy-balanced fall-back", ex);
    }
    return false;
  }

  /**
   * Solves the two-unknown problem as a bounded one-dimensional root problem.
   *
   * <p>
   * For each trial value of one outlet temperature, the other outlet is first moved onto the energy-balance manifold by
   * bisection. The remaining pinch residual is then bracketed and bisected along that manifold. This avoids asking a
   * numerical two-dimensional Jacobian to cross the piecewise-smooth points where the active pinch location changes.
   * </p>
   *
   * @param unknownIndices the two unknown outlet-temperature indices
   * @return true when both energy and pinch residuals converge
   */
  private boolean solveTwoUnknownsOnEnergyManifold(List<Integer> unknownIndices) {
    if (unknownIndices.size() != 2) {
      return false;
    }

    if (scanEnergyManifoldForPinchRoot(unknownIndices.get(0), unknownIndices.get(1))) {
      return true;
    }
    return scanEnergyManifoldForPinchRoot(unknownIndices.get(1), unknownIndices.get(0));
  }

  private boolean scanEnergyManifoldForPinchRoot(int outerIndex, int energyBalancedIndex) {
    double[] bounds = restartBounds(outerIndex);
    double span = bounds[1] - bounds[0];
    double endpointInset = Math.max(1.0e-6, span * 1.0e-8);
    double lower = bounds[0] + endpointInset;
    double upper = bounds[1] - endpointInset;
    if (!Double.isFinite(span) || lower >= upper) {
      return false;
    }

    final int scanSegments = 32;
    double previousTemperature = Double.NaN;
    double previousResidual = Double.NaN;
    double[] bestTemperatures = null;
    double bestResidual = Double.POSITIVE_INFINITY;
    int bestSegment = -1;
    double[] sampleTemperatures = new double[scanSegments + 1];
    boolean[] validSamples = new boolean[scanSegments + 1];

    for (int segment = 0; segment <= scanSegments; segment++) {
      double trialTemperature = lower + (upper - lower) * segment / scanSegments;
      sampleTemperatures[segment] = trialTemperature;
      outletTemps.set(outerIndex, trialTemperature);
      if (!balanceEnergyForIndex(energyBalancedIndex)) {
        continue;
      }

      double pinchResidual = pinch() - approachTemperature;
      if (!Double.isFinite(pinchResidual)) {
        continue;
      }
      validSamples[segment] = true;
      if (Math.abs(pinchResidual) < bestResidual) {
        bestResidual = Math.abs(pinchResidual);
        bestSegment = segment;
        bestTemperatures = new double[] {outletTemps.get(outerIndex), outletTemps.get(energyBalancedIndex)};
      }
      if (Math.abs(pinchResidual) < tolerance) {
        return true;
      }

      if (Double.isFinite(previousResidual) && oppositeSigns(previousResidual, pinchResidual)
          && bisectPinchOnEnergyManifold(outerIndex, energyBalancedIndex, previousTemperature, trialTemperature,
              previousResidual)) {
        return true;
      }
      previousTemperature = trialTemperature;
      previousResidual = pinchResidual;
    }

    if (bestTemperatures != null) {
      int lowerSegment = bestSegment;
      while (lowerSegment > 0 && !validSamples[lowerSegment - 1]) {
        lowerSegment--;
      }
      if (lowerSegment > 0) {
        lowerSegment--;
      }
      int upperSegment = bestSegment;
      while (upperSegment < scanSegments && !validSamples[upperSegment + 1]) {
        upperSegment++;
      }
      if (upperSegment < scanSegments) {
        upperSegment++;
      }
      if (lowerSegment < upperSegment && validSamples[lowerSegment] && validSamples[upperSegment]) {
        return minimizePinchResidualOnEnergyManifold(outerIndex, energyBalancedIndex, sampleTemperatures[lowerSegment],
            sampleTemperatures[upperSegment], bestTemperatures, bestResidual);
      }
      outletTemps.set(outerIndex, bestTemperatures[0]);
      outletTemps.set(energyBalancedIndex, bestTemperatures[1]);
    }
    return false;
  }

  private boolean minimizePinchResidualOnEnergyManifold(int outerIndex, int energyBalancedIndex, double lower,
      double upper, double[] initialBestTemperatures, double initialBestResidual) {
    double bestResidual = initialBestResidual;
    double bestOuterTemperature = initialBestTemperatures[0];
    double bestBalancedTemperature = initialBestTemperatures[1];
    double goldenRatio = 0.5 * (Math.sqrt(5.0) - 1.0);
    double left = lower;
    double right = upper;
    double leftInterior = right - goldenRatio * (right - left);
    double rightInterior = left + goldenRatio * (right - left);
    double leftResidual = evaluatePinchResidualOnEnergyManifold(outerIndex, energyBalancedIndex, leftInterior);
    double leftObjective = Double.isFinite(leftResidual) ? Math.abs(leftResidual) : Double.POSITIVE_INFINITY;
    double leftBalancedTemperature = outletTemps.get(energyBalancedIndex);
    double rightResidual = evaluatePinchResidualOnEnergyManifold(outerIndex, energyBalancedIndex, rightInterior);
    double rightObjective = Double.isFinite(rightResidual) ? Math.abs(rightResidual) : Double.POSITIVE_INFINITY;
    double rightBalancedTemperature = outletTemps.get(energyBalancedIndex);

    for (int iteration = 0; iteration < 80; iteration++) {
      if (Double.isFinite(leftObjective) && leftObjective < bestResidual) {
        bestResidual = leftObjective;
        bestOuterTemperature = leftInterior;
        bestBalancedTemperature = leftBalancedTemperature;
      }
      if (Double.isFinite(rightObjective) && rightObjective < bestResidual) {
        bestResidual = rightObjective;
        bestOuterTemperature = rightInterior;
        bestBalancedTemperature = rightBalancedTemperature;
      }
      if (bestResidual < tolerance) {
        outletTemps.set(outerIndex, bestOuterTemperature);
        outletTemps.set(energyBalancedIndex, bestBalancedTemperature);
        return true;
      }

      if (leftObjective <= rightObjective) {
        right = rightInterior;
        rightInterior = leftInterior;
        rightObjective = leftObjective;
        rightBalancedTemperature = leftBalancedTemperature;
        leftInterior = right - goldenRatio * (right - left);
        leftResidual = evaluatePinchResidualOnEnergyManifold(outerIndex, energyBalancedIndex, leftInterior);
        leftObjective = Double.isFinite(leftResidual) ? Math.abs(leftResidual) : Double.POSITIVE_INFINITY;
        leftBalancedTemperature = outletTemps.get(energyBalancedIndex);
      } else {
        left = leftInterior;
        leftInterior = rightInterior;
        leftObjective = rightObjective;
        leftBalancedTemperature = rightBalancedTemperature;
        rightInterior = left + goldenRatio * (right - left);
        rightResidual = evaluatePinchResidualOnEnergyManifold(outerIndex, energyBalancedIndex, rightInterior);
        rightObjective = Double.isFinite(rightResidual) ? Math.abs(rightResidual) : Double.POSITIVE_INFINITY;
        rightBalancedTemperature = outletTemps.get(energyBalancedIndex);
      }
    }

    outletTemps.set(outerIndex, bestOuterTemperature);
    outletTemps.set(energyBalancedIndex, bestBalancedTemperature);
    return false;
  }

  private double evaluatePinchResidualOnEnergyManifold(int outerIndex, int energyBalancedIndex,
      double outerTemperature) {
    outletTemps.set(outerIndex, outerTemperature);
    if (!balanceEnergyForIndex(energyBalancedIndex)) {
      return Double.NaN;
    }
    return pinch() - approachTemperature;
  }

  private boolean bisectPinchOnEnergyManifold(int outerIndex, int energyBalancedIndex, double lower, double upper,
      double lowerResidual) {
    for (int iteration = 0; iteration < 80; iteration++) {
      double midpoint = 0.5 * (lower + upper);
      outletTemps.set(outerIndex, midpoint);
      if (!balanceEnergyForIndex(energyBalancedIndex)) {
        return false;
      }

      double midpointResidual = pinch() - approachTemperature;
      if (!Double.isFinite(midpointResidual)) {
        return false;
      }
      if (Math.abs(midpointResidual) < tolerance) {
        return true;
      }
      if (oppositeSigns(lowerResidual, midpointResidual)) {
        upper = midpoint;
      } else {
        lower = midpoint;
        lowerResidual = midpointResidual;
      }
    }
    return false;
  }

  private boolean oppositeSigns(double first, double second) {
    return (first < 0.0 && second > 0.0) || (first > 0.0 && second < 0.0);
  }

  private double[] residualFunctionTwoUnknowns() {
    return new double[] {energyDiff(), pinch() - approachTemperature};
  }

  private double[][] numericalJacobiTwoUnknowns(List<Integer> unknownIndices) {
    double[] baseTemps = new double[2];
    for (int i = 0; i < 2; i++) {
      baseTemps[i] = outletTemps.get(unknownIndices.get(i));
    }
    double[] baseResiduals = residualFunctionTwoUnknowns();
    double[][] J = new double[2][2];
    for (int i = 0; i < 2; i++) {
      int idx = unknownIndices.get(i);
      double[] bounds = restartBounds(idx);
      double roomBelow = baseTemps[i] - bounds[0];
      double roomAbove = bounds[1] - baseTemps[i];
      double perturbation;
      if (roomAbove >= roomBelow) {
        perturbation = Math.min(jacobiDelta, 0.5 * roomAbove);
      } else {
        perturbation = -Math.min(jacobiDelta, 0.5 * roomBelow);
      }
      if (!Double.isFinite(perturbation) || Math.abs(perturbation) < 1.0e-12) {
        throw new ArithmeticException("No bounded temperature perturbation available");
      }
      try {
        outletTemps.set(idx, baseTemps[i] + perturbation);
        double[] perturbed = residualFunctionTwoUnknowns();
        for (int j = 0; j < 2; j++) {
          J[j][i] = (perturbed[j] - baseResiduals[j]) / perturbation;
        }
      } catch (NullPointerException | ClassCastException | IndexOutOfBoundsException | IllegalStateException ex) {
        throw ex;
      } catch (RuntimeException ex) {
        ArithmeticException wrapped = new ArithmeticException("Jacobian evaluation failed");
        wrapped.initCause(ex);
        throw wrapped;
      } finally {
        outletTemps.set(idx, baseTemps[i]);
      }
    }
    residualFunctionTwoUnknowns();
    return J;
  }

  private double[] linearSystemTwoUnknowns(double[][] A, double[] b) {
    double det = A[0][0] * A[1][1] - A[0][1] * A[1][0];
    if (Math.abs(det) < 1e-12) {
      // Add a small regularisation to the diagonal to avoid singular matrices
      double eps = 1e-8;
      A[0][0] += eps;
      A[1][1] += eps;
      det = A[0][0] * A[1][1] - A[0][1] * A[1][0];
      if (Math.abs(det) < 1e-12) {
        throw new ArithmeticException("Jacobian determinant is zero");
      }
    }
    double dx = b[0] * A[1][1] - b[1] * A[0][1];
    double dy = A[0][0] * b[1] - A[1][0] * b[0];
    return new double[] {dx / det, dy / det};
  }

  /**
   * Applies a damped Newton step only when it improves the scaled two-equation residual.
   *
   * <p>
   * The energy residual is measured in kW while the pinch residual is measured in degrees Celsius. Scaling the energy
   * term by the current exchanger duty prevents either equation from dominating the line search solely because of its
   * units. Trial temperatures are kept inside the physical heat-flow bounds.
   * </p>
   *
   * @param unknownIndices outlet-temperature indices solved by Newton's method
   * @param delta proposed Newton correction
   * @param residuals residual vector at the current temperatures
   * @return true when an improving trial step was accepted
   */
  private boolean applyBacktrackingTwoUnknownStep(List<Integer> unknownIndices, double[] delta, double[] residuals) {
    double energyScale = Math.max(1.0, Math.max(Math.abs(hotLoad), Math.abs(coldLoad)));
    double currentMerit = twoUnknownMerit(residuals, energyScale);
    if (!Double.isFinite(currentMerit)) {
      return false;
    }

    double[] baseTemperatures = new double[unknownIndices.size()];
    double largestCorrection = 0.0;
    for (int i = 0; i < unknownIndices.size(); i++) {
      baseTemperatures[i] = outletTemps.get(unknownIndices.get(i));
      if (!Double.isFinite(delta[i])) {
        return false;
      }
      largestCorrection = Math.max(largestCorrection, Math.abs(delta[i]));
    }

    double stepScale = largestCorrection > 25.0 ? 25.0 / largestCorrection : 1.0;
    for (int lineSearchIteration = 0; lineSearchIteration < 16; lineSearchIteration++) {
      boolean changed = false;
      for (int i = 0; i < unknownIndices.size(); i++) {
        int index = unknownIndices.get(i);
        double candidate = baseTemperatures[i] - damping * stepScale * delta[i];
        candidate = clampToRestartBounds(index, candidate);
        outletTemps.set(index, candidate);
        changed = changed || Math.abs(candidate - baseTemperatures[i]) > 1.0e-12;
      }

      if (changed) {
        try {
          double[] trialResiduals = residualFunctionTwoUnknowns();
          double trialMerit = twoUnknownMerit(trialResiduals, energyScale);
          if (Double.isFinite(trialMerit) && trialMerit < currentMerit) {
            return true;
          }
        } catch (NullPointerException | ClassCastException | IndexOutOfBoundsException | IllegalStateException ex) {
          throw ex;
        } catch (RuntimeException ex) {
          logger.debug("Rejected invalid two-unknown exchanger trial step", ex);
        }
      }

      restoreUnknownTemperatures(unknownIndices, baseTemperatures);
      stepScale *= 0.5;
    }

    restoreUnknownTemperatures(unknownIndices, baseTemperatures);
    return false;
  }

  private double twoUnknownMerit(double[] residuals, double energyScale) {
    double scaledEnergyResidual = residuals[0] / energyScale;
    double scaledPinchResidual = residuals[1] / Math.max(1.0, Math.abs(approachTemperature));
    return Math.sqrt(scaledEnergyResidual * scaledEnergyResidual + scaledPinchResidual * scaledPinchResidual);
  }

  private void restoreUnknownTemperatures(List<Integer> unknownIndices, double[] temperatures) {
    for (int i = 0; i < unknownIndices.size(); i++) {
      outletTemps.set(unknownIndices.get(i), temperatures[i]);
    }
  }

  private double clampToRestartBounds(int index, double temperature) {
    double[] bounds = restartBounds(index);
    double span = bounds[1] - bounds[0];
    if (!Double.isFinite(span) || span <= 0.0) {
      throw new IllegalStateException(
          String.format("Invalid restart bounds for stream %d: [%.3f, %.3f]", index, bounds[0], bounds[1]));
    }
    double inset = Math.max(1.0e-6, span * 1.0e-8);
    return Math.max(bounds[0] + inset, Math.min(bounds[1] - inset, temperature));
  }

  // ================================================================
  // ---- THREE UNKNOWN ----
  // ================================================================

  /**
   * Calculates the outlet temperatures for the heat exchanger when there are three unknowns.
   */
  public void threeUnknowns() {
    List<Integer> unknownIndices = new ArrayList<>();
    for (int i = 0; i < unknownOutlets.size(); i++) {
      if ((Boolean) unknownOutlets.get(i)) {
        unknownIndices.add(i);
        outletTemps.set(i, initializeOutletGuess(i));
      }
    }
    logger.debug("Outlet temps before solving: " + outletTemps);
    logger.debug("Unknown flags: " + unknownOutlets);
    for (int iteration = 0; iteration < maxIterations; iteration++) {
      boolean stalled = stallDetection(unknownIndices);
      resetOfExtremesAndStalls(unknownIndices, stalled, true);
      double[] residuals = residualFunctionThreeUnknowns();
      if (Math.max(Math.max(Math.abs(residuals[0]), Math.abs(residuals[1])), Math.abs(residuals[2])) < tolerance) {
        return;
      }

      double[][] jacobian = numericalJacobiThreeUnknowns(unknownIndices);
      double[] delta;
      try {
        delta = linearSystemThreeUnknowns(jacobian, residuals);
      } catch (ArithmeticException e) {
        logger.debug("Restarting three-unknown exchanger solve after singular Jacobian", e);
        resetOfExtremesAndStalls(unknownIndices, true, true);
        continue;
      }

      for (int i = 0; i < unknownIndices.size(); i++) {
        int idx = unknownIndices.get(i);
        outletTemps.set(idx, outletTemps.get(idx) - damping * delta[i]);
      }
    }

    throw new RuntimeException("threeUnknowns(): Failed to converge after maxIterations.");
  }

  private double[] residualFunctionThreeUnknowns() {
    return new double[] {energyDiff(), pinch() - approachTemperature, calculateUA() - UA};
  }

  private double[][] numericalJacobiThreeUnknowns(List<Integer> unknownIndices) {
    double[] baseTemps = new double[3];
    for (int i = 0; i < 3; i++) {
      baseTemps[i] = outletTemps.get(unknownIndices.get(i));
    }

    double[] baseResiduals = residualFunctionThreeUnknowns();
    double[][] J = new double[3][3];

    for (int i = 0; i < 3; i++) {
      int idx = unknownIndices.get(i);
      outletTemps.set(idx, baseTemps[i] + jacobiDelta);
      double[] perturbed = residualFunctionThreeUnknowns();
      for (int j = 0; j < 3; j++) {
        J[j][i] = (perturbed[j] - baseResiduals[j]) / jacobiDelta;
      }
      outletTemps.set(idx, baseTemps[i]);
    }

    return J;
  }

  private double[] linearSystemThreeUnknowns(double[][] A, double[] b) {
    double D = A[0][0] * (A[1][1] * A[2][2] - A[1][2] * A[2][1]) - A[0][1] * (A[1][0] * A[2][2] - A[1][2] * A[2][0])
        + A[0][2] * (A[1][0] * A[2][1] - A[1][1] * A[2][0]);
    if (Math.abs(D) < 1e-12) {
      throw new ArithmeticException(SINGULAR_JACOBIAN_MSG);
    }

    double Dx = b[0] * (A[1][1] * A[2][2] - A[1][2] * A[2][1]) - A[0][1] * (b[1] * A[2][2] - A[1][2] * b[2])
        + A[0][2] * (b[1] * A[2][1] - A[1][1] * b[2]);

    double Dy = A[0][0] * (b[1] * A[2][2] - A[1][2] * b[2]) - b[0] * (A[1][0] * A[2][2] - A[1][2] * A[2][0])
        + A[0][2] * (A[1][0] * b[2] - b[1] * A[2][0]);

    double Dz = A[0][0] * (A[1][1] * b[2] - b[1] * A[2][1]) - A[0][1] * (A[1][0] * b[2] - b[1] * A[2][0])
        + b[0] * (A[1][0] * A[2][1] - A[1][1] * A[2][0]);

    return new double[] {Dx / D, Dy / D, Dz / D};
  }

  // ================================================================
  // ---- KEY METHODS ----
  // ================================================================

  /**
   * Calculates the energy difference between the inlet and outlet streams.
   *
   * @return a double representing the total energy difference
   */
  public double energyDiff() {
    hotLoad = 0.0;
    coldLoad = 0.0;
    for (int i = 0; i < inStreams.size(); i++) {
      double hIn = hInlet.get(i);
      double hOut = enthalpyTPFlash(i, pressures.get(i), outletTemps.get(i));
      double load = (hOut - hIn) * massFlows.get(i);
      streamLoads.set(i, load);
      if ("hot".equals(streamTypes.get(i))) {
        hotLoad += load;
      } else if ("cold".equals(streamTypes.get(i))) {
        coldLoad += load;
      }
    }
    return hotLoad + coldLoad;
  }

  /**
   * Calculates the minimum approach temperature for the heat exchanger.
   *
   * @return a double
   */
  public double pinch() {
    /* --- build the composite curves ------------------------------------ */
    compositeCurve(); // fills compositeCurvePoints

    /* --- gather every distinct load on either curve -------------------- */
    java.util.Set<Double> loadSet = new java.util.TreeSet<>();
    for (String t : new String[] {"hot", "cold"}) {
      for (Map<String, Object> p : compositeCurvePoints.get(t)) {
        loadSet.add((Double) p.get("load")); // cast because Map<String,Object>
      }
    }

    /* --- compress nearly-identical loads (<0.001 kW apart) ------------- */
    List<Double> sortedLoads = new ArrayList<>(loadSet);
    allLoad = new ArrayList<>();
    allLoad.add(sortedLoads.get(0));
    for (int i = 1; i < sortedLoads.size(); i++) {
      if (Math.abs(sortedLoads.get(i) - sortedLoads.get(i - 1)) > 1e-3) {
        allLoad.add(sortedLoads.get(i));
      }
    }

    /* --- temperatures at every common load ----------------------------- */
    hotTempAll = new ArrayList<>();
    coldTempAll = new ArrayList<>();

    for (double load : allLoad) {
      for (int j = 0; j < 2; j++) {
        String curveKey = j == 0 ? "hot" : "cold";
        List<Map<String, Object>> points = compositeCurvePoints.get(curveKey);
        List<Double> target = j == 0 ? hotTempAll : coldTempAll;

        Double exact = null;
        for (Map<String, Object> p : points) {
          if (Math.abs((Double) p.get("load") - load) < 1e-3) {
            exact = (Double) p.get("temperature");
            break;
          }
        }
        target.add(exact != null ? exact : interpolateTemperature(points, load));
      }
    }

    /* --- ΔT profile and minimum approach -------------------------------- */
    tempDiff = new ArrayList<>();
    for (int i = 0; i < hotTempAll.size(); i++) {
      tempDiff.add(hotTempAll.get(i) - coldTempAll.get(i));
    }

    double minDT = Collections.min(tempDiff);
    logger.debug("Minimum Approach Temperature = {}", minDT); // or logger.debug(...)
    return minDT;
  }

  /**
   * Calculates the overall heat transfer coefficient (UA) for the heat exchanger.
   *
   * @return the overall heat transfer coefficient (UA) value in W/K
   */
  public double calculateUA() {
    double UAvalue = 0.0;
    compositeCurve();
    pinch();

    for (int i = 1; i < allLoad.size(); i++) {
      double HIn = hotTempAll.get(i - 1);
      double CIn = coldTempAll.get(i - 1);
      double HOut = hotTempAll.get(i);
      double COut = coldTempAll.get(i);

      double deltaT1 = HIn - CIn;
      double deltaT2 = HOut - COut;
      double deltaQ = allLoad.get(i) - allLoad.get(i - 1);

      double LMTD;
      double UAinterval;

      if (Math.abs(deltaT1 - deltaT2) < 1e-4) {
        LMTD = (deltaT1 + deltaT2) / 2.0;
        UAinterval = 1000.0 * deltaQ / LMTD; // 1000 * kW/K -> W/K
      } else {
        LMTD = (deltaT1 - deltaT2) / Math.log(deltaT1 / deltaT2);
        if (LMTD < 0.01) {
          UAinterval = 0.0;
        } else {
          UAinterval = 1000.0 * deltaQ / LMTD; // 1000 * kW/K -> W/K
        }
      }

      UAvalue += UAinterval;
    }

    return UAvalue;
  }

  // ================================================================
  // ---- METHODS ----
  // ================================================================

  private double enthalpyTPFlash(int index, double pressure, double temperature) {
    // Rebuild scratch states lazily for models saved before the flash-state cache was added.
    // Never flash the captured inlet states.
    if (flashStates == null) {
      flashStates = new ArrayList<>();
      for (SystemInterface inlet : fluidInlet) {
        flashStates.add(inlet.clone());
      }
    }
    SystemInterface thermoSystem = flashStates.get(index);
    thermoSystem.setPressure(pressure, "bara");
    thermoSystem.setTemperature(temperature, "C");

    ThermodynamicOperations testOps = new ThermodynamicOperations(thermoSystem);

    testOps.TPflash();
    thermoSystem.initThermoProperties();
    return thermoSystem.getEnthalpy("kJ/kg");
  }

  /**
   * Calculates the composite curve data for the heat exchanger.
   *
   * @return a {@link java.util.Map} object
   */
  public java.util.Map<String, java.util.List<java.util.Map<String, Object>>> compositeCurve() {
    /* fresh container ----------------------------------------------- */
    compositeCurvePoints = new java.util.HashMap<String, java.util.List<java.util.Map<String, Object>>>();

    /* build one curve for "hot" and one for "cold" ------------------- */
    for (String t : new String[] {"hot", "cold"}) {
      /* ---- collect every unique temperature seen on this curve ---- */
      java.util.Set<Double> tempSet = new java.util.HashSet<>();
      for (int i = 0; i < streamTypes.size(); i++) {
        if (t.equals(streamTypes.get(i))) {
          tempSet.add(inletTemps.get(i));
          tempSet.add(outletTemps.get(i));
        }
      }

      java.util.List<Double> tempPoints = new java.util.ArrayList<>(tempSet);
      java.util.Collections.sort(tempPoints); // ascending

      /* ---- find the true lowest temperature on this curve --------- */
      double minTemp = Double.MAX_VALUE; // ← FIX: no default 0 °C
      for (int i = 0; i < streamTypes.size(); i++) {
        if (t.equals(streamTypes.get(i))) {
          double candidate = t.equals("hot") ? outletTemps.get(i) // coldest point of a
                                                                  // hot stream
              : inletTemps.get(i); // coldest point of a cold stream
          if (candidate < minTemp) {
            minTemp = candidate;
          }
        }
      }
      if (minTemp == Double.MAX_VALUE && !tempPoints.isEmpty()) {
        /* should never happen, but fall back gracefully */
        minTemp = tempPoints.get(0);
      }

      /* ---- initialise the curve with (load=0 kW, temperature=min) -- */
      double cumulativeLoad = 0.0;
      java.util.List<java.util.Map<String, Object>> curveData = new java.util.ArrayList<>();

      java.util.Map<String, Object> initialPoint = new java.util.HashMap<>();
      initialPoint.put("temperature", minTemp);
      initialPoint.put("load", 0.0);
      curveData.add(initialPoint);

      /* ---- walk each temperature interval, accumulate its load ----- */
      for (int p = 0; p < tempPoints.size() - 1; p++) {
        double tStart = tempPoints.get(p);
        double tEnd = tempPoints.get(p + 1);

        double intervalLoad = 0.0;
        for (int j = 0; j < streamTypes.size(); j++) {
          if (t.equals(streamTypes.get(j))) {
            double inlet = inletTemps.get(j);
            double outlet = outletTemps.get(j);
            double low = Math.min(inlet, outlet);
            double high = Math.max(inlet, outlet);

            /* does this stream span the entire [tStart, tEnd] window? */
            if (tStart >= low && tEnd <= high) {
              intervalLoad += intervalLoad(j, tStart, tEnd);
            }
          }
        }

        cumulativeLoad += intervalLoad;

        java.util.Map<String, Object> point = new java.util.HashMap<>();
        point.put("temperature", tEnd);
        point.put("load", cumulativeLoad);
        curveData.add(point);
      }

      /* ---- save the finished curve -------------------------------- */
      compositeCurvePoints.put(t, curveData);
    }
    return compositeCurvePoints;
  }

  private double initializeOutletGuess(int i) {
    String type = streamTypes.get(i);
    double inletTemp = inletTemps.get(i);
    if ("hot".equals(type)) {
      return inletTemp - approachTemperature;
    } else {
      return inletTemp + approachTemperature;
    }
  }

  private double intervalLoad(int i, double tempStart, double tempEnd) {
    double deltaT = Math.abs(tempEnd - tempStart);
    double fullDeltaT = Math.abs(inletTemps.get(i) - outletTemps.get(i));
    if (fullDeltaT < 1e-8) {
      return 0.0;
    }

    double interpolationFactor = deltaT / fullDeltaT;
    return Math.abs(streamLoads.get(i) * interpolationFactor);
  }

  private double calculateIntervalTemp(double loadStart, double targetLoad, double loadEnd, double tempStart,
      double tempEnd) {
    double factor = Math.abs(targetLoad - loadStart) / Math.abs(loadEnd - loadStart);
    return tempStart + (tempEnd - tempStart) * factor;
  }

  private double interpolateTemperature(List<Map<String, Object>> points, double load) {
    List<Map<String, Object>> below = new ArrayList<>();
    List<Map<String, Object>> above = new ArrayList<>();

    for (Map<String, Object> point : points) {
      double l = (Double) point.get("load");
      if (l < load) {
        below.add(point);
      }
      if (l > load) {
        above.add(point);
      }
    }

    if (below.isEmpty()) {
      return (Double) above.get(0).get("temperature");
    }
    if (above.isEmpty()) {
      return (Double) below.get(below.size() - 1).get("temperature");
    }

    double lo = (Double) below.get(below.size() - 1).get("load");
    double hi = (Double) above.get(0).get("load");

    double tLo = (Double) below.get(below.size() - 1).get("temperature");
    double tHi = (Double) above.get(0).get("temperature");

    return calculateIntervalTemp(lo, load, hi, tLo, tHi);
  }

  private void resetOfExtremesAndStalls(List<Integer> unknownIndices, boolean localMin, boolean UATest) {
    int attempt = 0;
    List<String> msgs = new ArrayList<>();

    while (attempt < extremeAttempts) {
      attempt++;
      msgs.clear();

      boolean directionOk = true;
      boolean energyOk = true;
      boolean heatFeasible = true;

      // 1. Check stream direction
      for (int i : unknownIndices) {
        double inT = inletTemps.get(i);
        double outT = outletTemps.get(i);
        String type = streamTypes.get(i);
        if (type.equals("hot") && outT >= inT) {
          directionOk = false;
          msgs.add("hot outlet ≥ inlet");
        } else if (type.equals("cold") && outT <= inT) {
          directionOk = false;
          msgs.add("cold outlet ≤ inlet");
        }
      }

      // 2. Energy balance check (only if direction is OK)
      if (directionOk) {
        try {
          energyDiff(); // may throw
          double imbalance = Math.abs(hotLoad / coldLoad);
          energyOk = (1 - extremeEnergy) <= imbalance && imbalance <= (1 + extremeEnergy);
          if (!energyOk) {
            msgs.add(String.format("energy ratio = %.3f", imbalance));
          }
        } catch (Exception e) {
          energyOk = false;
          msgs.add("energyDiff() raised " + e.getClass().getSimpleName());
        }
      } else {
        energyOk = false;
      }

      // 3. LMTD / pinch check (only if previous two are OK)
      if (directionOk && energyOk) {
        pinch();
        for (int i = 1; i < allLoad.size(); i++) {
          double dT1 = hotTempAll.get(i - 1) - coldTempAll.get(i - 1);
          double dT2 = hotTempAll.get(i) - coldTempAll.get(i);
          if (dT1 <= tolerance || dT2 <= tolerance) {
            heatFeasible = false;
            msgs.add(String.format("segment %d: ΔT1=%.2f °C, ΔT2=%.2f °C (must be > 0)", i, dT1, dT2));
          }
        }
      } else {
        heatFeasible = false;
      }

      // 4. UA check (only if everything else is OK)
      boolean uaOk = true;
      if (UATest && directionOk && energyOk && heatFeasible) {
        double uaVal = calculateUA();
        double uaTol = UA * extremeUA;
        uaOk = Math.abs(uaVal - UA) < uaTol;
        if (!uaOk) {
          msgs.add(String.format("UA = %.2f (target %.2f ± %.2f)", uaVal, UA, uaTol));
        }
      } else {
        uaOk = false;
      }

      // The two-unknown solve uses pinch as a residual, so a crossed intermediate
      // composite curve must be allowed to reach the safeguarded Newton line search.
      boolean heatFeasibleForRestart = heatFeasible || (!UATest && unknownIndices.size() == 2);

      // 5. Final condition
      if (directionOk && energyOk && heatFeasibleForRestart && (!UATest || uaOk) && !localMin) {
        logger.debug("No exchanger reset required on attempt {} with outlet temperatures {}", attempt, outletTemps);
        return;
      } else {
        logger.debug("Resetting exchanger on attempt {}: {}", attempt, String.join("; ", msgs));

        boolean validBounds = true;
        double[] restartTemperatures = new double[unknownIndices.size()];
        for (int position = 0; position < unknownIndices.size(); position++) {
          int idx = unknownIndices.get(position);
          double[] bounds = restartBounds(idx);
          double span = bounds[1] - bounds[0];
          double inset = Math.max(1.0e-6, span * 1.0e-8);
          double lower = bounds[0] + inset;
          double upper = bounds[1] - inset;
          if (!Double.isFinite(span) || lower >= upper) {
            validBounds = false;
            msgs.add(String.format("stream %d has invalid restart bounds [%.3f, %.3f]", idx, bounds[0], bounds[1]));
            break;
          }
          restartTemperatures[position] = ThreadLocalRandom.current().nextDouble(lower, upper);
        }
        if (validBounds) {
          for (int position = 0; position < unknownIndices.size(); position++) {
            outletTemps.set(unknownIndices.get(position), restartTemperatures[position]);
          }
          boolean balanced = balanceEnergyAtRestart(unknownIndices);
          logger.debug("Energy-balance bracketing {} on restart attempt {}", balanced ? "succeeded" : "failed",
              attempt);
        }
        // A detected stall forces exactly one new starting point. Keeping this flag true
        // makes the acceptance condition unreachable and exhausts every restart attempt.
        localMin = false;

        logger.debug("Restart outlet temperatures {} for unknown flags {}", outletTemps, unknownOutlets);
      }
    }

    // If all attempts fail
    throw new RuntimeException(
        "resetOfExtremes: gave up after " + extremeAttempts + " attempts - last issues: " + String.join("; ", msgs));
  }

  private double[] restartBounds(int index) {
    double coldestColdInlet = Double.POSITIVE_INFINITY;
    double hottestHotInlet = Double.NEGATIVE_INFINITY;
    for (int i = 0; i < streamTypes.size(); i++) {
      if ("cold".equals(streamTypes.get(i))) {
        coldestColdInlet = Math.min(coldestColdInlet, inletTemps.get(i));
      } else if ("hot".equals(streamTypes.get(i))) {
        hottestHotInlet = Math.max(hottestHotInlet, inletTemps.get(i));
      }
    }

    double inlet = inletTemps.get(index);
    if ("hot".equals(streamTypes.get(index))) {
      return new double[] {coldestColdInlet + approachTemperature, inlet};
    }
    return new double[] {inlet, hottestHotInlet - approachTemperature};
  }

  /**
   * Moves one unknown outlet temperature onto the energy-balance manifold by bisection.
   *
   * @param unknownIndices unknown outlet-temperature indices
   * @return true when an energy-balance root was bracketed
   */
  private boolean balanceEnergyAtRestart(List<Integer> unknownIndices) {
    for (int position = unknownIndices.size() - 1; position >= 0; position--) {
      int index = unknownIndices.get(position);
      if (balanceEnergyForIndex(index)) {
        return true;
      }
    }
    return false;
  }

  private boolean balanceEnergyForIndex(int index) {
    double originalTemperature = outletTemps.get(index);
    double[] bounds = restartBounds(index);
    double span = bounds[1] - bounds[0];
    double endpointInset = Math.max(1.0e-6, span * 1.0e-8);
    double lower = bounds[0] + endpointInset;
    double upper = bounds[1] - endpointInset;
    if (!Double.isFinite(span) || lower >= upper) {
      return false;
    }

    try {
      outletTemps.set(index, lower);
      double lowerResidual = energyDiff();
      if (Math.abs(lowerResidual) < tolerance) {
        return true;
      }
      outletTemps.set(index, upper);
      double upperResidual = energyDiff();
      if (Math.abs(upperResidual) < tolerance) {
        return true;
      }
      if (!Double.isFinite(lowerResidual) || !Double.isFinite(upperResidual)
          || !oppositeSigns(lowerResidual, upperResidual)) {
        outletTemps.set(index, originalTemperature);
        return false;
      }

      for (int iteration = 0; iteration < 80; iteration++) {
        double midpoint = 0.5 * (lower + upper);
        outletTemps.set(index, midpoint);
        double midpointResidual = energyDiff();
        if (!Double.isFinite(midpointResidual)) {
          outletTemps.set(index, originalTemperature);
          return false;
        }
        if (Math.abs(midpointResidual) < tolerance) {
          return true;
        }
        if (oppositeSigns(lowerResidual, midpointResidual)) {
          upper = midpoint;
        } else {
          lower = midpoint;
          lowerResidual = midpointResidual;
        }
      }
    } catch (NullPointerException | ClassCastException | IndexOutOfBoundsException | IllegalStateException ex) {
      throw ex;
    } catch (RuntimeException ex) {
      logger.debug("Unable to bracket exchanger energy balance using stream {}", index, ex);
    }
    outletTemps.set(index, originalTemperature);
    return false;
  }

  private boolean stallDetection(List<Integer> unknownIndices) {
    if (prevOutletTemps != null) {
      double maxDelta = 0.0;
      for (int i = 0; i < unknownIndices.size(); i++) {
        int idx = unknownIndices.get(i);
        double delta = Math.abs(outletTemps.get(idx) - prevOutletTemps.get(i));
        if (delta > maxDelta) {
          maxDelta = delta;
        }
      }

      if (maxDelta <= localRange) {
        stallCounter++;
      } else {
        stallCounter = 0;
      }

      if (stallCounter >= stallLimit) {
        logger.warn("Local Minimum Detected! Stall counter reached limit.");
        stallCounter = 0;
        return true;
      }
    }

    // Update previous outlet temperatures
    prevOutletTemps = new ArrayList<>();
    for (int idx : unknownIndices) {
      prevOutletTemps.add(outletTemps.get(idx));
    }

    return false;
  }

  // ================================================================
  // ---- OUTPUT METHODS ----
  // ================================================================
  /**
   * Returns hot and cold composite curves.
   *
   * @return a {@link java.util.Map} object
   */
  public Map<String, List<Map<String, Object>>> getCompositeCurve() {
    logger.debug("Composite Curve Points: " + compositeCurve());
    return compositeCurve();
  }

  /**
   * getUA.
   *
   * @return a double
   */
  public double getUA() {
    return calculateUA();
  }

  /**
   * getTemperatureApproach.
   *
   * @return a double
   */
  public double getTemperatureApproach() {
    return pinch();
  }

  /**
   * Returns the specified (requested) approach temperature. Note that {@link #getTemperatureApproach()} returns the
   * achieved minimum approach of the last solution.
   *
   * @return the specified approach temperature in Celsius degrees
   */
  public double getSpecifiedTemperatureApproach() {
    return approachTemperature;
  }

  /**
   * Returns the outcome of the last {@link #run(UUID)} call.
   *
   * @return the solver status
   */
  public SolverStatus getSolverStatus() {
    return solverStatus;
  }

  /**
   * Returns a human-readable explanation of the last solver outcome; empty when the solve converged normally.
   *
   * @return the solver message
   */
  public String getSolverMessage() {
    return solverMessage;
  }

  /**
   * Returns whether the last solution meets every active equation: energy balance in all modes, approach temperature
   * with two or three unknowns, and UA with three unknowns. An approach specification is not enforced with fewer than
   * two unknown outlets.
   *
   * @return true when the solver status is {@link SolverStatus#CONVERGED} or {@link SolverStatus#DEGENERATE}
   */
  public boolean isSpecificationMet() {
    return solverStatus == SolverStatus.CONVERGED || solverStatus == SolverStatus.DEGENERATE;
  }

  /**
   * Returns an upper bound on the approach temperature from the fixed outlets and inlets. Passing this bound is
   * necessary but not sufficient for feasibility: internal pinches, energy balance and UA can be more restrictive.
   * Evaluated when two or more outlet temperatures are unknown; NaN otherwise.
   *
   * @return the approach upper bound in Celsius degrees, or NaN when not evaluated
   */
  public double getMaximumFeasibleApproach() {
    return maximumFeasibleApproach;
  }

  /**
   * Sets whether {@link #run(UUID)} throws an {@link IllegalStateException} after publishing a best-effort result that
   * does not meet every active equation. When false (default), the outcome is reported through
   * {@link #getSolverStatus()} and {@link #getSolverMessage()}. Numerical failures and infeasible three-unknown UA
   * solves still throw in either mode because no valid best-effort result is available.
   *
   * @param throwOnUnmetSpecification true to throw when the specification is not met
   */
  public void setThrowOnUnmetSpecification(boolean throwOnUnmetSpecification) {
    this.throwOnUnmetSpecification = throwOnUnmetSpecification;
  }

  /**
   * Returns whether {@link #run(UUID)} throws after publishing a result with an unmet active specification.
   *
   * @return true when strict mode is enabled
   */
  public boolean isThrowOnUnmetSpecification() {
    return throwOnUnmetSpecification;
  }

  /**
   * Computes an approach upper bound from the fixed outlet temperatures and the inlet temperatures, and reports
   * {@link SolverStatus#INFEASIBLE} when the specified approach exceeds it.
   *
   * <p>
   * With energy balance the hot and cold composite curves end at the same load, so the warm-end difference is at most
   * the hottest hot inlet minus any fixed cold outlet, and the cold-end difference is at most any fixed hot outlet
   * minus the coldest cold inlet. No choice of the unknown outlets can raise the minimum approach above these limits.
   * </p>
   */
  private void checkApproachFeasibility() {
    double hottestHotInlet = Double.NEGATIVE_INFINITY;
    double coldestColdInlet = Double.POSITIVE_INFINITY;
    for (int i = 0; i < streamTypes.size(); i++) {
      if ("hot".equals(streamTypes.get(i))) {
        hottestHotInlet = Math.max(hottestHotInlet, inletTemps.get(i));
      } else if ("cold".equals(streamTypes.get(i))) {
        coldestColdInlet = Math.min(coldestColdInlet, inletTemps.get(i));
      }
    }
    double limit = hottestHotInlet - coldestColdInlet;
    String limitingDescription = String.format(Locale.ROOT,
        "the hottest hot inlet (%.3f C) and the coldest cold inlet (%.3f C)", hottestHotInlet, coldestColdInlet);
    for (int i = 0; i < streamTypes.size(); i++) {
      if (unknownOutlets.get(i)) {
        continue;
      }
      double room;
      String description;
      if ("cold".equals(streamTypes.get(i))) {
        room = hottestHotInlet - outletTemps.get(i);
        description = String.format(Locale.ROOT,
            "the fixed outlet of cold stream %d (%.3f C) and the hottest hot inlet (%.3f C)", i, outletTemps.get(i),
            hottestHotInlet);
      } else {
        room = outletTemps.get(i) - coldestColdInlet;
        description = String.format(Locale.ROOT,
            "the fixed outlet of hot stream %d (%.3f C) and the coldest cold inlet (%.3f C)", i, outletTemps.get(i),
            coldestColdInlet);
      }
      if (room <= limit) {
        limit = room;
        limitingDescription = description;
        fixedOutletLimitsApproach = true;
      }
    }
    maximumFeasibleApproach = limit;
    if (approachTemperature > limit + tolerance) {
      reportUnmetSpecification(SolverStatus.INFEASIBLE,
          String.format(Locale.ROOT,
              "%s: specified approach temperature %.3f C cannot be met; %s leave only %.3f C. Maximum feasible approach"
                  + " is at most %.3f C.",
              getName(), approachTemperature, limitingDescription, limit, limit));
    }
  }

  /**
   * Classifies the result of {@link #twoUnknowns()} as converged, degenerate or fall-back.
   */
  private void classifyTwoUnknownResult() {
    double[] residuals = residualFunctionTwoUnknowns();
    if (solverStatus == SolverStatus.INFEASIBLE) {
      solverMessage += String.format(Locale.ROOT,
          " Best-effort result: achieved approach %.3f C, energy residual %.3g kW.", residuals[1] + approachTemperature,
          residuals[0]);
      return;
    }
    List<Integer> unknownIndices = new ArrayList<>();
    for (int i = 0; i < unknownOutlets.size(); i++) {
      if (unknownOutlets.get(i)) {
        unknownIndices.add(i);
      }
    }
    if (!residualsConverged(residuals)) {
      reportUnmetSpecification(SolverStatus.FALLBACK,
          String.format(Locale.ROOT,
              "%s: solver did not meet the specified approach temperature %.3f C (achieved %.3f C, energy residual %.3g"
                  + " kW). Returning a best-effort result; inspect both residuals.",
              getName(), approachTemperature, residuals[1] + approachTemperature, residuals[0]));
    } else if (isPinchSetByFixedStreams(unknownIndices)) {
      solverStatus = SolverStatus.DEGENERATE;
      solverMessage = String.format(Locale.ROOT,
          "%s: the approach temperature %.3f C is limited by fixed outlets and locally insensitive along the energy"
              + " balance; the solved outlet temperatures are not unique within numerical tolerance.",
          getName(), approachTemperature);
      logger.warn(solverMessage);
    } else {
      solverStatus = SolverStatus.CONVERGED;
    }
  }

  /**
   * Checks the active equations for modes other than the two-unknown solve.
   *
   * @param unknownCount number of unknown outlet temperatures
   */
  private void classifyActiveResiduals(int unknownCount) {
    double[] residuals = unknownCount == 3 ? residualFunctionThreeUnknowns() : residualFunctionOneUnknown();
    if (residualsConverged(residuals)) {
      solverStatus = SolverStatus.CONVERGED;
    } else {
      reportUnmetSpecification(SolverStatus.FALLBACK, String.format(Locale.ROOT,
          "%s: active specifications were not met (energy residual %.3g kW%s)."
              + " Returning a best-effort result; energy balance is not guaranteed.",
          getName(), residuals[0],
          unknownCount == 3
              ? String.format(Locale.ROOT, ", pinch residual %.3g C, UA residual %.3g W/K", residuals[1], residuals[2])
              : ""));
    }
  }

  /**
   * Checks finite residuals against the solver tolerance.
   *
   * @param residuals residuals in the native units of the active equations
   * @return true only when every residual is finite and within tolerance
   */
  private boolean residualsConverged(double[] residuals) {
    for (double residual : residuals) {
      if (!Double.isFinite(residual) || Math.abs(residual) >= tolerance) {
        return false;
      }
    }
    return true;
  }

  /**
   * Checks for a nearby distinct energy-balanced solution with the same fixed-outlet pinch. Recomputes heat loads for
   * every trial and restores temperatures, loads and composite curves even when a trial fails.
   *
   * @param unknownIndices unknown outlet-temperature indices
   * @return true when a bounded perturbation along the energy balance preserves the fixed-outlet pinch
   */
  private boolean isPinchSetByFixedStreams(List<Integer> unknownIndices) {
    if (!fixedOutletLimitsApproach || Math.abs(maximumFeasibleApproach - approachTemperature) >= tolerance) {
      return false;
    }
    double basePinch = pinch();
    double[] temperatures = {outletTemps.get(unknownIndices.get(0)), outletTemps.get(unknownIndices.get(1))};
    try {
      for (int position = 0; position < unknownIndices.size(); position++) {
        int index = unknownIndices.get(position);
        int balancedIndex = unknownIndices.get(1 - position);
        double[] bounds = restartBounds(index);
        double step = Math.max(1.0e-2, (bounds[1] - bounds[0]) * 1.0e-4);
        for (int direction : new int[] {-1, 1}) {
          restoreUnknownTemperatures(unknownIndices, temperatures);
          double trialTemperature = temperatures[position] + direction * step;
          if (trialTemperature <= bounds[0] || trialTemperature >= bounds[1]) {
            continue;
          }
          outletTemps.set(index, trialTemperature);
          if (balanceEnergyForIndex(balancedIndex)) {
            double[] residuals = residualFunctionTwoUnknowns();
            if (residualsConverged(residuals) && Math.abs(pinch() - basePinch) < 1.0e-6) {
              return true;
            }
          }
        }
      }
      return false;
    } finally {
      restoreUnknownTemperatures(unknownIndices, temperatures);
      residualFunctionTwoUnknowns();
    }
  }

  /**
   * Records and logs an unmet specification. Strict mode throws after the final result has been published.
   *
   * @param status the solver status to record
   * @param message the explanation to record
   */
  private void reportUnmetSpecification(SolverStatus status, String message) {
    solverStatus = status;
    solverMessage = message;
    logger.warn(message);
  }

  /** {@inheritDoc} */
  @Override
  public StreamInterface getOutStream(int i) {
    if (i < 0 || i >= outStreams.size()) {
      throw new IndexOutOfBoundsException("Invalid outStream index: " + i);
    }
    return outStreams.get(i);
  }

  // ================================================================
  // ---- STREAM ACCESS METHODS ----
  // ================================================================
  /** {@inheritDoc} */
  @Override
  public StreamInterface getInStream(int i) {
    if (i < 0 || i >= inStreams.size()) {
      throw new IndexOutOfBoundsException("Invalid inStream index: " + i);
    }
    return inStreams.get(i);
  }

  /** {@inheritDoc} */
  @Override
  public double getInTemperature(int i) {
    if (i < 0 || i >= inletTemps.size()) {
      return 0.0;
    }
    return inletTemps.get(i);
  }

  /**
   * Get a clone of the inlet thermodynamic state captured for the current exchanger calculation.
   *
   * @param index zero-based stream index
   * @return cloned inlet state
   * @throws IndexOutOfBoundsException if the index is invalid or no calculation state is available
   */
  protected final SystemInterface getInletFluidForCalculation(int index) {
    if (index < 0 || index >= fluidInlet.size()) {
      throw new IndexOutOfBoundsException("No captured inlet state for stream index " + index);
    }
    return fluidInlet.get(index).clone();
  }

  /**
   * Get the pressure captured for a stream in the current exchanger calculation.
   *
   * @param index zero-based stream index
   * @return inlet pressure in bara
   * @throws IndexOutOfBoundsException if the index is invalid or no calculation state is available
   */
  protected final double getInletPressureForCalculation(int index) {
    if (index < 0 || index >= pressures.size()) {
      throw new IndexOutOfBoundsException("No captured inlet pressure for stream index " + index);
    }
    return pressures.get(index);
  }

  /**
   * Get the mass flow captured for a stream in the current exchanger calculation.
   *
   * @param index zero-based stream index
   * @return inlet mass flow in kg/s
   * @throws IndexOutOfBoundsException if the index is invalid or no calculation state is available
   */
  protected final double getMassFlowForCalculation(int index) {
    if (index < 0 || index >= massFlows.size()) {
      throw new IndexOutOfBoundsException("No captured mass flow for stream index " + index);
    }
    return massFlows.get(index);
  }

  /**
   * Get a stream's solved enthalpy load from the current exchanger calculation.
   *
   * @param index zero-based stream index
   * @return signed stream load in kW, positive for heating
   * @throws IndexOutOfBoundsException if the index is invalid or no calculation state is available
   */
  protected final double getStreamLoadForCalculationKW(int index) {
    if (index < 0 || index >= streamLoads.size()) {
      throw new IndexOutOfBoundsException("No captured stream load for stream index " + index);
    }
    return streamLoads.get(index);
  }

  /** {@inheritDoc} */
  @Override
  public double getOutTemperature(int i) {
    if (i < 0 || i >= outletTemps.size() || outletTemps.get(i) == null) {
      return 0.0;
    }
    return outletTemps.get(i);
  }

  /** {@inheritDoc} */
  @Override
  public double getDuty() {
    return Math.max(Math.abs(hotLoad), Math.abs(coldLoad)) * 1000.0;
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
  }

  /** {@inheritDoc} */
  @Override
  public void runConditionAnalysis() {
  }

  /** {@inheritDoc} */
  @Override
  public double getGuessOutTemperature() {
    return 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public void setGuessOutTemperature(double temp) {
  }

  /** {@inheritDoc} */
  @Override
  public void setGuessOutTemperature(double temp, String unit) {
  }

  /** {@inheritDoc} */
  @Override
  public void setFlowArrangement(String arrangement) {
  }

  /** {@inheritDoc} */
  @Override
  public String getFlowArrangement() {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public void setThermalEffectiveness(double effectiveness) {
  }

  /** {@inheritDoc} */
  @Override
  public double getThermalEffectiveness() {
    return 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public double getHotColdDutyBalance() {
    return 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public void setHotColdDutyBalance(double value) {
  }

  /** {@inheritDoc} */
  @Override
  public double calcThermalEffectiveness(double NTU, double Cr) {
    return 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public void setUseDeltaT(boolean use) {
  }

  /** {@inheritDoc} */
  @Override
  public void setFeedStream(int index, StreamInterface stream) {
    updateStreamState(index, stream);
  }

  /** {@inheritDoc} */
  @Override
  public void setDeltaT(double dT) {
  }

  /** {@inheritDoc} */
  @Override
  public double getDeltaT() {
    return 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public double getUAvalue() {
    return 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create()
        .toJson(new MultiStreamHeatExchanger2Response(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    MultiStreamHeatExchanger2Response res = new MultiStreamHeatExchanger2Response(this);
    res.applyConfig(cfg);
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }
}

package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import neqsim.process.equipment.TwoPortInterface;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Equilibrium isentropic decompression curve for an initially stationary, homogeneous fluid.
 *
 * <p>
 * Andreasen, Sousa and Agustsson (2022), "An Open Source Tool for Calculating CO2 Pipeline Decompression Wave Speed",
 * DOI:10.11128/sne.32.tn.10622, equations (1)--(4), give {@code c = sqrt((dP/drho)_s)},
 * {@code u(P) = integral(P, P0, dP/(rho*c))}, and {@code W = c-u}. This implementation uses independent equilibrium PS
 * flashes for the density derivative and a trapezoidal quadrature on a logarithmic pressure grid. The quadrature and
 * one-sided derivative near a phase transition are NeqSim numerical choices, not additional physical models.
 * </p>
 *
 * <p>
 * Sound speed here is the equilibrium derivative of the whole fluid. It is neither a volume-weighted phase sound speed
 * nor a frozen-composition Wood mixture speed. The model neglects slip, delayed nucleation, friction, heat transfer and
 * pipe-wall compliance. It describes an infinite-pipe simple wave before reflected waves return; it is not a
 * finite-length blowdown history. EOS and phase-equilibrium uncertainty remain with the supplied fluid model.
 * Reactions, forced phases, solids and hydrates are excluded.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class PipelineDecompressionCurve implements Serializable {
  private static final long serialVersionUID = 1000L;
  /** Verified source of the equilibrium simple-wave equations. */
  public static final String REFERENCE = "Andreasen et al. (2022), equations 1-4, https://doi.org/10.11128/sne.32.tn.10622";
  private final List<Point> points;
  private final Map<String, Double> initialMoleFractions;
  private final String equationOfState;
  private final String mixingRule;
  private final double minimumPressureRequestedPa;
  private final double derivativeRelativeStep;
  private final double maximumEntropyDeviationJPerKgK;
  private final int psFlashCount;
  private final String initialStateSelection;
  private final Double firstTwoPhaseLowerPressurePa;
  private final Double firstTwoPhaseUpperPressurePa;

  /**
   * Captures a completed calculation without retaining the mutable source fluid.
   *
   * @param samples pressure-ordered samples
   * @param evaluator numerical evaluation evidence
   * @param minimumPressure minimum requested absolute pressure in Pa
   * @param step relative pressure perturbation for the acoustic derivative
   * @param selection source of the initial pressure and temperature
   * @param lower first two-phase transition bracket's low-pressure end, or null
   * @param upper first two-phase transition bracket's high-pressure end, or null
   */
  private PipelineDecompressionCurve(List<Point> samples, Evaluator evaluator, double minimumPressure, double step,
      String selection, Double lower, Double upper) {
    points = Collections.unmodifiableList(new ArrayList<Point>(samples));
    initialMoleFractions = Collections.unmodifiableMap(new LinkedHashMap<String, Double>(evaluator.composition));
    equationOfState = evaluator.initial.getModelName();
    mixingRule = evaluator.initial.getMixingRuleName();
    minimumPressureRequestedPa = minimumPressure;
    derivativeRelativeStep = step;
    maximumEntropyDeviationJPerKgK = evaluator.maximumEntropyDeviation;
    psFlashCount = evaluator.psFlashes;
    initialStateSelection = selection;
    firstTwoPhaseLowerPressurePa = lower;
    firstTwoPhaseUpperPressurePa = upper;
  }

  /**
   * Calculates a curve with a relative acoustic pressure perturbation of 0.0001.
   *
   * @param initialFluid initial pressure, temperature, composition, EOS and mixing rule
   * @param minimumPressurePa minimum requested absolute pressure in Pa
   * @param intervals number of logarithmic pressure intervals, from 8 to 10000
   * @return immutable equilibrium curve, stopping at the first nonpositive wave speed
   */
  public static PipelineDecompressionCurve calculate(SystemInterface initialFluid, double minimumPressurePa,
      int intervals) {
    return calculate(initialFluid, minimumPressurePa, intervals, 1.0e-4);
  }

  /**
   * Calculates a curve with an explicit derivative step for a numerical sensitivity study.
   *
   * @param initialFluid initial state; it is cloned and never changed
   * @param minimumPressurePa minimum requested absolute pressure in Pa
   * @param intervals number of logarithmic pressure intervals, from 8 to 10000
   * @param derivativeRelativeStep acoustic perturbation divided by pressure, in [1e-6, 0.01]
   * @return immutable equilibrium curve
   * @throws IllegalArgumentException if inputs are invalid
   * @throws IllegalStateException if an isentrope or positive equilibrium density derivative cannot be obtained
   * @throws UnsupportedOperationException if an excluded fluid or phase model is requested
   */
  public static PipelineDecompressionCurve calculate(SystemInterface initialFluid, double minimumPressurePa,
      int intervals, double derivativeRelativeStep) {
    return calculate(initialFluid, minimumPressurePa, intervals, derivativeRelativeStep, "SUPPLIED_INITIAL_STATE", 0L);
  }

  /**
   * Calculates both actual endpoint states, preserving each endpoint's own composition, pressure and temperature.
   *
   * <p>
   * The two curves are candidates for a subsequent fracture assessment with the same material inputs. They do not
   * establish which state governs by pressure alone, and they do not inspect extrema between endpoints. To compare
   * operating cases or an internal profile, calculate each named physical state and compare its assessment results.
   * </p>
   *
   * @param pipe equipment with initialized endpoint fluids
   * @param minimumPressurePa common pressure floor below both endpoint pressures, in Pa absolute
   * @param intervals logarithmic pressure intervals for each candidate
   * @return immutable inlet-then-outlet candidate curves with state-selection provenance
   */
  public static List<PipelineDecompressionCurve> forPipeEndpoints(TwoPortInterface pipe, double minimumPressurePa,
      int intervals) {
    requireEndpoints(pipe);
    List<PipelineDecompressionCurve> candidates = new ArrayList<PipelineDecompressionCurve>();
    candidates.add(calculate(pipe.getInletStream().getFluid(), minimumPressurePa, intervals, 1.0e-4,
        "ACTUAL_PIPE_INLET_STATE", 0L));
    candidates.add(calculate(pipe.getOutletStream().getFluid(), minimumPressurePa, intervals, 1.0e-4,
        "ACTUAL_PIPE_OUTLET_STATE", 0L));
    return Collections.unmodifiableList(candidates);
  }

  /**
   * Uses the maximum endpoint pressure and minimum endpoint temperature as an explicit screening envelope.
   *
   * <p>
   * Only the inlet and outlet are inspected. This envelope combines those two extrema with inlet composition; it is not
   * a claim that the combination is a realized operating state or governs every internal pipe location. For design
   * limits, intermediate extrema or different compositions, calculate those states separately.
   * </p>
   *
   * @param pipe equipment exposing an initialized inlet and outlet
   * @param minimumPressurePa minimum decompression pressure in Pa absolute
   * @param intervals pressure intervals
   * @return curve at the endpoint pressure/temperature envelope
   */
  public static PipelineDecompressionCurve forPipeEnvelope(TwoPortInterface pipe, double minimumPressurePa,
      int intervals) {
    requireEndpoints(pipe);
    StreamInterface inlet = pipe.getInletStream();
    StreamInterface outlet = pipe.getOutletStream();
    SystemInterface envelope = inlet.getFluid().clone();
    envelope.setPressure(Math.max(inlet.getPressure("Pa"), outlet.getPressure("Pa")), "Pa");
    envelope.setTemperature(Math.min(inlet.getTemperature("K"), outlet.getTemperature("K")), "K");
    return calculate(envelope, minimumPressurePa, intervals, 1.0e-4,
        "EXPLICIT_MAX_ENDPOINT_PRESSURE_MIN_ENDPOINT_TEMPERATURE_ENVELOPE", 0L);
  }

  /**
   * Validates endpoint availability without running equipment.
   *
   * @param pipe equipment being inspected
   */
  private static void requireEndpoints(TwoPortInterface pipe) {
    if (pipe == null || pipe.getInletStream() == null || pipe.getOutletStream() == null
        || pipe.getInletStream().getFluid() == null || pipe.getOutletStream().getFluid() == null) {
      throw new IllegalArgumentException("Pipe must expose two initialized endpoint fluids");
    }
  }

  /**
   * Applies the static JSON adapter's cooperative computation deadline.
   *
   * @param fluid FluidBuilder state
   * @param minimumPressure minimum pressure in Pa absolute
   * @param intervals bounded pressure intervals
   * @param relativeStep acoustic derivative step
   * @param deadlineNanos monotonic deadline checked between individual flash calls
   * @return complete curve, or an exception without a partial accepted result
   */
  static PipelineDecompressionCurve calculateBounded(SystemInterface fluid, double minimumPressure, int intervals,
      double relativeStep, long deadlineNanos) {
    return calculate(fluid, minimumPressure, intervals, relativeStep, "SUPPLIED_STATIC_FLUIDBUILDER_STATE",
        deadlineNanos);
  }

  /**
   * Performs the equilibrium path and quadrature.
   *
   * @param fluid supplied fluid
   * @param minimumPressure minimum absolute pressure in Pa
   * @param intervals grid intervals
   * @param relativeStep derivative perturbation
   * @param selection initial-state provenance
   * @param deadlineNanos cooperative monotonic deadline, or zero for no time limit
   * @return immutable result
   */
  private static PipelineDecompressionCurve calculate(SystemInterface fluid, double minimumPressure, int intervals,
      double relativeStep, String selection, long deadlineNanos) {
    if (fluid == null || intervals < 8 || intervals > 10000 || !Double.isFinite(relativeStep) || relativeStep < 1.0e-6
        || relativeStep > 0.01) {
      throw new IllegalArgumentException(
          "Supply a fluid, 8-10000 pressure intervals and derivative step in [1e-6,0.01]");
    }
    positive(minimumPressure, "minimum pressure");
    Evaluator evaluator = new Evaluator(fluid, deadlineNanos);
    double initialPressure = evaluator.initial.getPressure("Pa");
    if (minimumPressure >= initialPressure) {
      throw new IllegalArgumentException("Minimum pressure must be below the initial absolute pressure");
    }
    List<Point> samples = new ArrayList<Point>();
    SystemInterface state = evaluator.initial;
    double sound = evaluator.sound(state, relativeStep);
    Point previous = new Point(state, sound, 0.0);
    samples.add(previous);
    Double lower = state.getNumberOfPhases() > 1 ? Double.valueOf(initialPressure) : null;
    Double upper = lower;
    double logPressureRatio = Math.log(minimumPressure / initialPressure);
    for (int index = 1; index <= intervals; index++) {
      double pressure = index == intervals ? minimumPressure
          : initialPressure * Math.exp(logPressureRatio * index / intervals);
      state = evaluator.atPressure(state, pressure);
      sound = evaluator.sound(state, relativeStep);
      double density = density(state);
      double velocity = previous.outflowVelocityMPerS + 0.5 * (previous.pressurePa - pressure)
          * (1.0 / (previous.densityKgPerM3 * previous.soundSpeedMPerS) + 1.0 / (density * sound));
      Point point = new Point(state, sound, velocity);
      if (lower == null && point.getNumberOfPhases() > 1) {
        lower = point.pressurePa;
        upper = previous.pressurePa;
      }
      samples.add(point);
      if (point.waveSpeedMPerS <= 0.0) {
        break;
      }
      previous = point;
    }
    return new PipelineDecompressionCurve(samples, evaluator, minimumPressure, relativeStep, selection, lower, upper);
  }

  /** @return immutable pressure-ordered samples, including the initial state */
  public List<Point> getPoints() {
    return points;
  }

  /** @return captured initial component mole fractions */
  public Map<String, Double> getInitialMoleFractions() {
    return initialMoleFractions;
  }

  /** @return whether the sampled curve reaches zero or negative propagation speed before its pressure floor */
  public boolean hasReachedSonicState() {
    return points.get(points.size() - 1).waveSpeedMPerS <= 0.0;
  }

  /** @return low-pressure side of the first observed two-phase transition, or null if none was sampled */
  public Double getFirstTwoPhaseLowerPressurePa() {
    return firstTwoPhaseLowerPressurePa;
  }

  /** @return high-pressure side of the transition bracket, or null if none was sampled */
  public Double getFirstTwoPhaseUpperPressurePa() {
    return firstTwoPhaseUpperPressurePa;
  }

  /** @return largest absolute entropy deviation over all PS evaluations, in J/(kg K) */
  public double getMaximumEntropyDeviationJPerKgK() {
    return maximumEntropyDeviationJPerKgK;
  }

  /** @return number of equilibrium PS flashes, including acoustic perturbations */
  public int getPsFlashCount() {
    return psFlashCount;
  }

  /** @return initial-state selection provenance */
  public String getInitialStateSelection() {
    return initialStateSelection;
  }

  /** @return deterministic JSON-ready curve and numerical evidence */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("model", "HOMOGENEOUS_EQUILIBRIUM_ISENTROPIC_SIMPLE_WAVE");
    result.put("reference", REFERENCE);
    result.put("initialStateSelection", initialStateSelection);
    result.put("initialMoleFractions", initialMoleFractions);
    result.put("equationOfState", equationOfState);
    result.put("mixingRule", mixingRule);
    result.put("minimumPressureRequestedPa", minimumPressureRequestedPa);
    result.put("derivativeRelativeStep", derivativeRelativeStep);
    result.put("maximumEntropyDeviationJPerKgK", maximumEntropyDeviationJPerKgK);
    result.put("psFlashCount", psFlashCount);
    result.put("reachedSonicState", hasReachedSonicState());
    result.put("firstTwoPhaseLowerPressurePa", firstTwoPhaseLowerPressurePa);
    result.put("firstTwoPhaseUpperPressurePa", firstTwoPhaseUpperPressurePa);
    List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
    for (Point point : points) {
      rows.add(point.toMap());
    }
    result.put("points", rows);
    result.put("engineeringApprovalRequired", Boolean.TRUE);
    return result;
  }

  /**
   * One independently equilibrated state and its accumulated simple-wave velocity.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Point implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double pressurePa;
    private final double temperatureK;
    private final double densityKgPerM3;
    private final double soundSpeedMPerS;
    private final double outflowVelocityMPerS;
    private final double waveSpeedMPerS;
    private final List<String> phaseTypes;
    private final List<Double> phaseMoleFractions;

    /**
     * Captures a state without retaining its fluid.
     *
     * @param state equilibrated state
     * @param sound equilibrium acoustic speed in m/s
     * @param velocity outward fluid speed in m/s
     */
    private Point(SystemInterface state, double sound, double velocity) {
      pressurePa = state.getPressure("Pa");
      temperatureK = state.getTemperature("K");
      densityKgPerM3 = density(state);
      soundSpeedMPerS = sound;
      outflowVelocityMPerS = velocity;
      waveSpeedMPerS = sound - velocity;
      List<String> types = new ArrayList<String>();
      List<Double> fractions = new ArrayList<Double>();
      for (int index = 0; index < state.getNumberOfPhases(); index++) {
        types.add(state.getPhase(index).getPhaseTypeName());
        fractions.add(state.getBeta(index));
      }
      phaseTypes = Collections.unmodifiableList(types);
      phaseMoleFractions = Collections.unmodifiableList(fractions);
    }

    /** @return absolute pressure in Pa */
    public double getPressurePa() {
      return pressurePa;
    }

    /** @return equilibrium temperature in K */
    public double getTemperatureK() {
      return temperatureK;
    }

    /** @return whole-fluid density in kg/m3 */
    public double getDensityKgPerM3() {
      return densityKgPerM3;
    }

    /** @return equilibrium isentropic sound speed in m/s */
    public double getSoundSpeedMPerS() {
      return soundSpeedMPerS;
    }

    /** @return outward simple-wave fluid speed in m/s */
    public double getOutflowVelocityMPerS() {
      return outflowVelocityMPerS;
    }

    /** @return sound minus outflow speed in m/s; the final sample may be negative */
    public double getWaveSpeedMPerS() {
      return waveSpeedMPerS;
    }

    /** @return active phase count */
    public int getNumberOfPhases() {
      return phaseTypes.size();
    }

    /** @return active phase types, in fluid phase-index order */
    public List<String> getPhaseTypes() {
      return phaseTypes;
    }

    /** @return phase mole fractions corresponding to the phase-type list */
    public List<Double> getPhaseMoleFractions() {
      return phaseMoleFractions;
    }

    /** @return explicit-unit sample */
    public Map<String, Object> toMap() {
      Map<String, Object> row = new LinkedHashMap<String, Object>();
      row.put("pressurePa", pressurePa);
      row.put("temperatureK", temperatureK);
      row.put("densityKgPerM3", densityKgPerM3);
      row.put("soundSpeedMPerS", soundSpeedMPerS);
      row.put("outflowVelocityMPerS", outflowVelocityMPerS);
      row.put("waveSpeedMPerS", waveSpeedMPerS);
      row.put("phaseTypes", phaseTypes);
      row.put("phaseMoleFractions", phaseMoleFractions);
      return row;
    }
  }

  /**
   * Reads EOS density from the total mass and volume, without transport-property correlations.
   *
   * @param fluid initialized equilibrium fluid
   * @return density in kg/m3
   */
  private static double density(SystemInterface fluid) {
    return positive(fluid.getMass("kg") / fluid.getVolume("m3"), "equilibrium density");
  }

  /**
   * Validates a positive finite physical value.
   *
   * @param value value to check
   * @param name physical quantity
   * @return checked value
   */
  private static double positive(double value, String name) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be finite and positive");
    }
    return value;
  }

  /** Local state owner for independent equilibrium evaluations and numerical evidence. */
  private static final class Evaluator {
    private final SystemInterface initial;
    private final double entropy;
    private final double mass;
    private final long deadlineNanos;
    private final Map<String, Double> composition = new LinkedHashMap<String, Double>();
    private double maximumEntropyDeviation;
    private int psFlashes;

    /**
     * Initializes a private copy of the supplied equilibrium model.
     *
     * @param fluid source state and model
     * @param deadlineNanos cooperative monotonic deadline, or zero for no time limit
     */
    private Evaluator(SystemInterface fluid, long deadlineNanos) {
      this.deadlineNanos = deadlineNanos;
      checkBudget();
      if (fluid.isChemicalSystem() || fluid.isForcePhaseTypes() || fluid.doSolidPhaseCheck()
          || fluid.getHydrateCheck()) {
        throw new UnsupportedOperationException("Reactive, forced-phase, solid and hydrate decompression are excluded");
      }
      positive(fluid.getTotalNumberOfMoles(), "fluid amount");
      initial = fluid.clone();
      initial.setMultiPhaseCheck(true);
      new ThermodynamicOperations(initial).TPflash();
      checkBudget();
      initial.init(3);
      requireFluidPhases(initial);
      entropy = initial.getEntropy();
      mass = positive(initial.getMass("kg"), "fluid mass");
      positive(initial.getPressure("Pa"), "initial pressure");
      for (int index = 0; index < initial.getNumberOfComponents(); index++) {
        composition.put(initial.getComponent(index).getComponentName(), initial.getComponent(index).getz());
      }
    }

    /**
     * Performs an independent constant-entropy flash using the preceding state only as an initial guess.
     *
     * @param seed equilibrium starting guess
     * @param pressure target absolute pressure in Pa
     * @return new equilibrated fluid
     */
    private SystemInterface atPressure(SystemInterface seed, double pressure) {
      checkBudget();
      SystemInterface state = seed.clone();
      state.setPressure(pressure, "Pa");
      new ThermodynamicOperations(state).PSflash(entropy);
      checkBudget();
      psFlashes++;
      state.init(3);
      requireFluidPhases(state);
      double deviation = Math.abs(state.getEntropy() - entropy) / mass;
      maximumEntropyDeviation = Math.max(maximumEntropyDeviation, deviation);
      if (!Double.isFinite(deviation) || deviation > 1.0e-5 * Math.max(1.0, Math.abs(entropy / mass))) {
        throw new IllegalStateException("PS flash did not retain entropy at pressure " + pressure + " Pa");
      }
      return state;
    }

    /** Stops at a safe call boundary when the adapter deadline or thread cancellation is observed. */
    private void checkBudget() {
      if (Thread.currentThread().isInterrupted() || (deadlineNanos != 0L && System.nanoTime() - deadlineNanos >= 0L)) {
        throw new CancellationException(
            "Decompression computation budget exhausted; use the native API for a larger study");
      }
    }

    /**
     * Differentiates equilibrium density along the isentrope, respecting the side of a phase transition.
     *
     * @param state equilibrium point
     * @param relativeStep relative pressure perturbation
     * @return equilibrium acoustic speed in m/s
     */
    private double sound(SystemInterface state, double relativeStep) {
      double pressure = state.getPressure("Pa");
      double delta = pressure * relativeStep;
      SystemInterface low = atPressure(state, pressure - delta);
      SystemInterface high = atPressure(state, pressure + delta);
      double densityDifference;
      double pressureDifference;
      int phases = state.getNumberOfPhases();
      if (low.getNumberOfPhases() == phases && high.getNumberOfPhases() == phases) {
        densityDifference = density(high) - density(low);
        pressureDifference = 2.0 * delta;
      } else if (low.getNumberOfPhases() == phases) {
        densityDifference = density(state) - density(low);
        pressureDifference = delta;
      } else if (high.getNumberOfPhases() == phases) {
        densityDifference = density(high) - density(state);
        pressureDifference = delta;
      } else {
        throw new IllegalStateException("Acoustic perturbation cannot resolve the phase state at " + pressure + " Pa");
      }
      if (!Double.isFinite(densityDifference) || densityDifference <= 0.0) {
        throw new IllegalStateException("Nonpositive isentropic density derivative at " + pressure + " Pa");
      }
      return positive(Math.sqrt(pressureDifference / densityDifference), "equilibrium sound speed");
    }

    /**
     * Rejects phases outside the homogeneous fluid model.
     *
     * @param state equilibrated fluid
     */
    private static void requireFluidPhases(SystemInterface state) {
      for (int index = 0; index < state.getNumberOfPhases(); index++) {
        PhaseType type = state.getPhase(index).getType();
        if (type != PhaseType.GAS && type != PhaseType.OIL && type != PhaseType.AQUEOUS) {
          throw new UnsupportedOperationException("Decompression encountered unsupported phase " + type);
        }
      }
    }
  }
}

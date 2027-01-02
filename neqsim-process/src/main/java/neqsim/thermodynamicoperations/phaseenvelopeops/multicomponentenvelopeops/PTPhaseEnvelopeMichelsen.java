/*
 * PTPhaseEnvelopeMichelsen.java
 *
 * Unified phase envelope calculation using the Michelsen continuation method. Replaces the
 * fragmented implementations (PTphaseEnvelope1, PTphaseEnvelopeMay, PTphaseEnvelopeNew,
 * PTphaseEnvelopeNew2) with a single robust algorithm. Note: PTphaseEnvelopeNew3 (grid-based) and
 * PTphaseEnvelope (base class for CricondenBarFlash/CricondenThermFlash) are retained separately.
 *
 * Algorithm: Michelsen (1980) natural parameter continuation with: - 3rd-order polynomial predictor
 * through last 4 converged points - Adaptive step size control based on Newton iteration count -
 * Automatic specification variable selection (most sensitive variable) - Iterative (non-recursive)
 * restart with automatic branch switching - Controlled critical-point passage (landing, mirrored jump,
 * interpolation at ln K = 0) - Dynamic ArrayList storage for arbitrary-length envelopes
 *
 * References: - Michelsen, M.L. (1980). "Calculation of phase envelopes and critical points for
 * multicomponent mixtures." Fluid Phase Equilibria, 4, 1-10. - Michelsen, M.L. and Mollerup, J.M.
 * (2004). "Thermodynamic Models: Fundamentals &amp; Computational Aspects." Tie-Line Publications.
 */

package neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.BaseOperation;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.CriticalPointFlash;
import neqsim.thermodynamicoperations.flashops.CriticalPointFlash.CriticalPoint;

/**
 * Unified PT phase envelope calculation using the Michelsen continuation method.
 *
 * <p>
 * This implementation traces the two-phase boundary (bubble and dew point curves) in pressure-temperature space for
 * multicomponent mixtures. The algorithm uses a predictor-corrector approach with natural parameter continuation to
 * follow the envelope through the critical point region.
 * </p>
 *
 * <p>
 * The algorithm traces from one end of the envelope (dew or bubble side at low pressure), through the cricondenbar and
 * cricondentherm, across the critical point, and back down the other side. If the trace crashes before completing the
 * full envelope, it automatically restarts from the opposite side to fill in the gap.
 * </p>
 *
 * <p>
 * Key improvements over legacy implementations:
 * </p>
 * <ul>
 * <li>Non-recursive restart (no stack overflow risk)</li>
 * <li>Dynamic ArrayList storage (no fixed 10,000-point limit)</li>
 * <li>Configurable step limits and pressure bounds</li>
 * <li>K-value reset and independent opposite-side restart</li>
 * <li>Dew and bubble branches share the critical point as end point</li>
 * <li>Clean separated data output for bubble and dew point branches</li>
 * </ul>
 *
 * @author asmund
 * @version 2.0
 */
public class PTPhaseEnvelopeMichelsen extends BaseOperation {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(PTPhaseEnvelopeMichelsen.class);

  /** Constant in the Wilson K-value correlation (5.373). */
  private static final double WILSON_CONST = 5.373;
  /** Overall mole fractions below this value are excluded from phase-envelope tracing. */
  private static final double ZERO_FRACTION_THRESHOLD = 1.0e-12;
  /** Maximum Newton iterations for Wilson temperature estimate. */
  private static final int MAX_WILSON_ITERATIONS = 1000;
  /** Maximum number of attempts when estimating the first point. */
  private static final int FIRST_POINT_ATTEMPTS = 5;
  /** Temperature step (K) used when searching for the first point. */
  private static final double FIRST_POINT_STEP = 2.0;
  /** Maximum envelope points per branch to prevent infinite loops. */
  private static final int MAX_ENVELOPE_ITERATIONS = 9980;
  /** Consecutive points without measurable movement after which a pass is abandoned. */
  private static final int STALL_POINTS = 10;
  /** Movement between two points, in K and in bar, below which a pass is not progressing. */
  private static final double STALL_STEP = 1.0e-3;
  /** Maximum points per quality line. */
  private static final int MAX_QUALITY_LINE_POINTS = 5000;
  /**
   * Multiple of the maximum continuation step ({@code dTmax}/{@code dPmax}) above which two consecutive points are
   * treated as belonging to disjoint branch segments. A NaN break is inserted between them so plotters do not draw a
   * spurious straight chord across a discontinuity (e.g. between a near-critical sub-branch and the low-pressure tail).
   */
  private static final double JUMP_BREAK_FACTOR = 3.0;
  /**
   * Multiple of the highest dew point pressure that the pressure limit must have before a bubble line that reaches the
   * limit is called open. With a lower limit the line can still turn down again just above it. With a light gas, much
   * nitrogen or a little heavy oil in methane the dew line itself rises very high, and the pressure at the highest dew
   * point temperature is used instead.
   */
  private static final double OPEN_LINE_PRESSURE_RATIO = 2.0;
  /**
   * Highest critical temperature in K of the gases for which a rising bubble line is cut at a low temperature:
   * hydrogen, helium and neon. They are far above their critical temperature along the whole line, so the line gives
   * the pressure that keeps them dissolved. Without such a gas the rising line is a boundary between two liquids, and
   * it is followed to the pressure limit.
   */
  private static final double LIGHT_GAS_CRITICAL_TEMPERATURE = 60.0;
  /** Components that form an aqueous liquid of their own beside a hydrocarbon or CO2 liquid. */
  private static final List<String> AQUEOUS_COMPONENTS = Collections
      .unmodifiableList(java.util.Arrays.asList("water", "methanol", "ethanol", "MEG", "DEG", "TEG"));

  // --- Configuration ---
  private double maxPressure = 1000.0;
  private double minPressure = 1.0;
  /** Temperature in K where a bubble line that rises towards low temperature is cut. */
  private double minOpenLineTemperature = 100.0;
  private double lowPres = 1.0;
  private double dTmax = 10.0;
  private double dPmax = 10.0;
  private double phaseFraction = 1e-10;
  private boolean bubblePointFirst = true;

  // --- System reference ---
  private SystemInterface system;

  // --- State tracking ---
  /** True while adding points to dew lists; false for bubble lists. */
  private volatile boolean isDewPhase = true;

  /** True if a configured trace limit prevented completion. */
  private volatile boolean reachedTraceLimit = false;
  private String traceLimitDetails = "";
  /** True only when the caller requested the initial dew branch and the trace turned back. */
  private volatile boolean stoppedAtDewTurn;
  /** Temperature in K where a rising bubble line was cut, or NaN when the bubble line is not open. */
  private volatile double openBubbleLineTemperature = Double.NaN;
  /** Temperature in K where a rising dew line was cut, or NaN when the dew line is not open. */
  private volatile double openDewLineTemperature = Double.NaN;

  // --- Aqueous dew line, traced apart from the hydrocarbon envelope ---
  /** Fluid of the caller while {@link #system} is a copy without the aqueous components, otherwise null. */
  private SystemInterface feedWithAqueousComponents;
  /** Components that were left out of the hydrocarbon envelope. */
  private List<String> separatedComponents = Collections.emptyList();
  private double[] aqueousDewTemperatures = new double[0];
  private double[] aqueousDewPressures = new double[0];

  // --- Results: dynamic storage ---
  private ArrayList<Double> dewPointTemperatures = new ArrayList<Double>();
  private ArrayList<Double> dewPointPressures = new ArrayList<Double>();
  private ArrayList<Double> bubblePointTemperatures = new ArrayList<Double>();
  private ArrayList<Double> bubblePointPressures = new ArrayList<Double>();
  private ArrayList<Double> dewPointEnthalpies = new ArrayList<Double>();
  private ArrayList<Double> bubblePointEnthalpies = new ArrayList<Double>();
  private ArrayList<Double> dewPointDensities = new ArrayList<Double>();
  private ArrayList<Double> bubblePointDensities = new ArrayList<Double>();
  private ArrayList<Double> dewPointEntropies = new ArrayList<Double>();
  private ArrayList<Double> bubblePointEntropies = new ArrayList<Double>();

  // --- Output arrays (built after run) ---
  private double[] dewTempArray = new double[0];
  private double[] dewPresArray = new double[0];
  private double[] dewEnthalpyArray = new double[0];
  private double[] dewDensityArray = new double[0];
  private double[] dewEntropyArray = new double[0];
  private double[] bubTempArray = new double[0];
  private double[] bubPresArray = new double[0];
  private double[] bubEnthalpyArray = new double[0];
  private double[] bubDensityArray = new double[0];
  private double[] bubEntropyArray = new double[0];

  /** Structured per-branch view of the envelope (built after run). */
  private List<EnvelopeSegment> segments = Collections.emptyList();

  // --- Critical point and characteristic points ---
  private double[] cricondenTherm = new double[3];
  private double[] cricondenBar = new double[3];
  // Sized to the component count when results are cleared; these hold one mole fraction
  // per component, so a fixed length caps the number of components the envelope
  // can handle.
  private double[] cricondenThermX = new double[0];
  private double[] cricondenThermY = new double[0];
  private double[] cricondenBarX = new double[0];
  private double[] cricondenBarY = new double[0];

  // --- Saved first-pass data for merging after restart ---
  private double[] cricondenThermFirst = new double[3];
  private double[] cricondenBarFirst = new double[3];
  private double[] cricondenThermXFirst = new double[0];
  private double[] cricondenThermYFirst = new double[0];
  private double[] cricondenBarXFirst = new double[0];
  private double[] cricondenBarYFirst = new double[0];

  // --- Critical points (supports multiple CPs for complex mixtures) ---
  private ArrayList<double[]> criticalPoints = new ArrayList<double[]>();
  /** Critical points confirmed by local fixed-volume refinement. */
  private BitSet refinedCriticalPoints = new BitSet();

  // --- Quality line data (keyed by "qualityT_0.5", "qualityP_0.5", etc.) ---
  private Map<String, double[]> qualityLineData = new HashMap<String, double[]>();
  /** Traced quality line beta values. */
  private double[] qualityBetaValues = new double[0];

  // --- Three-phase stability analysis results ---
  /** Temperatures of envelope points where 3+ phases detected. */
  private double[] threePhaseRegionT = new double[0];
  /** Pressures of envelope points where 3+ phases detected. */
  private double[] threePhaseRegionP = new double[0];

  /**
   * Default constructor.
   */
  public PTPhaseEnvelopeMichelsen() {
  }

  /**
   * Constructor for PTPhaseEnvelopeMichelsen.
   *
   * @param system the thermodynamic system
   * @param name output file name (unused, kept for API compatibility)
   * @param phaseFraction initial phase fraction (near 0 = bubble, near 1 = dew)
   * @param lowPres starting low pressure in bara
   * @param bubfirst if true, trace bubble point curve first
   */
  public PTPhaseEnvelopeMichelsen(SystemInterface system, String name, double phaseFraction, double lowPres,
      boolean bubfirst) {
    this.system = system;
    this.phaseFraction = phaseFraction;
    this.lowPres = lowPres;
    this.bubblePointFirst = bubfirst;
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem() {
    return system;
  }

  /**
   * Remove components with negligible overall mole fractions from a private clone of the working system. These
   * components make the continuation Jacobian singular because its equations contain terms divided by the overall mole
   * fraction.
   *
   * @return {@code true} if one or more components were removed
   */
  private boolean filterZeroFractionComponents() {
    List<String> componentNames = new ArrayList<String>();
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      if (system.getComponent(i).getz() < ZERO_FRACTION_THRESHOLD) {
        componentNames.add(system.getComponent(i).getComponentName());
      }
    }
    if (componentNames.isEmpty()) {
      return false;
    }

    logger.warn("Phase envelope: removing {} component(s) with z < {}: {}", componentNames.size(),
        ZERO_FRACTION_THRESHOLD, componentNames);
    SystemInterface filteredSystem = system.clone();
    for (String componentName : componentNames) {
      filteredSystem.removeComponent(componentName);
    }
    system = filteredSystem;
    return true;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Traces the phase envelope using a two-pass approach. The primary pass traces from the starting side (dew or bubble)
   * through the full envelope. If it crashes, a second pass traces from the opposite side to fill in the gap. This
   * avoids the recursive restart used in legacy implementations.
   * </p>
   *
   * @throws IllegalStateException if no point converges, or if a pressure or point limit cuts the trace in another
   * place than on an open line, see {@link #isBubbleLineOpen()} and {@link #isDewLineOpen()}
   */
  @Override
  public void run() {
    resetAqueousSeparation();
    traceEnvelope(false);
  }

  /**
   * Trace as in {@link #run()}, optionally ending the first dew pass at a joint temperature and pressure minimum. In
   * that case only the initial segment is retained and no global extrema are reported.
   *
   * @throws IllegalStateException if no point converges or a pressure or point limit truncates the trace
   */
  public void runUntilDewTurn() {
    resetAqueousSeparation();
    traceEnvelope(true);
  }

  /**
   * Whether the last trace retained only the initial dew branch at a joint minimum.
   *
   * @return true for this partial result. A false result alone does not establish closure.
   */
  public boolean isStoppedAtDewTurn() {
    return stoppedAtDewTurn;
  }

  /**
   * Tells if the bubble line rises towards low temperature and does not close. This is normal for mixtures with
   * hydrogen, helium or neon, and for mixtures that split into two liquids at low temperature, such as methane with
   * n-decane or a hydrocarbon liquid with much nitrogen. The line can still close far above the pressure limit. The dew
   * line, the critical point and the cricondentherm are complete. The cricondenbar is the highest pressure before the
   * last rise, and NaN when the bubble line rises all the way from the critical point.
   *
   * @return true if the bubble line was cut while it was rising
   */
  public boolean isBubbleLineOpen() {
    return Double.isFinite(openBubbleLineTemperature);
  }

  /**
   * Gets the temperature where an open bubble line was cut.
   *
   * @return temperature in K, or NaN when the bubble line is not open
   */
  public double getOpenBubbleLineTemperature() {
    return openBubbleLineTemperature;
  }

  /**
   * Tells if the dew line rises to the pressure limit without closing. This is normal for mixtures with more than about
   * 40 % hydrogen or much helium, neon or nitrogen, and for methane with a few percent of a heavy component or much
   * hydrogen sulfide. The dew line up to the limit and the cricondentherm are complete. The cricondenbar is NaN,
   * because there are two phases above the highest traced pressure. Usually there is no critical point below the limit;
   * a higher limit can still find one. A bubble line at low temperature, where the whole fluid is liquid, is given as
   * far as it could be traced.
   *
   * @return true if the dew line was cut at the pressure limit while it was rising
   */
  public boolean isDewLineOpen() {
    return Double.isFinite(openDewLineTemperature);
  }

  /**
   * Gets the temperature where an open dew line was cut.
   *
   * @return temperature in K, or NaN when the dew line is not open
   */
  public double getOpenDewLineTemperature() {
    return openDewLineTemperature;
  }

  /**
   * Tells if water, methanol, ethanol or a glycol was left out of the envelope. Such a component condenses as a liquid
   * of its own, on a dew line that usually rises to the pressure limit and never meets the critical point of the gas.
   * The dew and bubble points, the critical point and the extrema then describe the fluid without these components,
   * which is where a hydrocarbon or CO2 liquid forms beside the aqueous one. The aqueous dew line is given by
   * {@link #getAqueousDewLineTemperatures()} and {@link #getAqueousDewLinePressures()}.
   *
   * @return true if the envelope is for the fluid without {@link #getSeparatedComponents()}
   */
  public boolean isAqueousDewLineSeparated() {
    return !separatedComponents.isEmpty();
  }

  /**
   * Gets the components that were left out of the envelope, see {@link #isAqueousDewLineSeparated()}.
   *
   * @return unmodifiable list of component names, empty when the envelope is for the whole fluid
   */
  public List<String> getSeparatedComponents() {
    return separatedComponents;
  }

  /**
   * Gets the temperatures where the first aqueous liquid forms, in the order they were traced from low pressure. The
   * line ends at the pressure limit, or where the gas itself condenses or the trace could not continue. Nothing is
   * known about aqueous liquid above the last pressure.
   *
   * @return temperatures in K, empty when no aqueous dew line was traced separately
   */
  public double[] getAqueousDewLineTemperatures() {
    return aqueousDewTemperatures.clone();
  }

  /**
   * Gets the pressures that belong to {@link #getAqueousDewLineTemperatures()}.
   *
   * @return pressures in bara, empty when no aqueous dew line was traced separately
   */
  public double[] getAqueousDewLinePressures() {
    return aqueousDewPressures.clone();
  }

  /** Goes back to the fluid of the caller, so that a repeated run finds the aqueous dew line again. */
  private void resetAqueousSeparation() {
    if (feedWithAqueousComponents != null) {
      system = feedWithAqueousComponents;
      feedWithAqueousComponents = null;
    }
    separatedComponents = Collections.emptyList();
    aqueousDewTemperatures = new double[0];
    aqueousDewPressures = new double[0];
  }

  /**
   * Checks if a component can form a liquid of its own outside the hydrocarbon envelope, as water, alcohols and glycols
   * can.
   *
   * @param componentName name of the component
   * @return true if the component is left out of the hydrocarbon envelope
   */
  public static boolean isAqueousComponent(String componentName) {
    return AQUEOUS_COMPONENTS.contains(componentName);
  }

  /**
   * Finds the components that can be left out to trace the hydrocarbon envelope.
   *
   * @return names of the aqueous components, or an empty list when there are none, when the fluid has ions, or when
   * fewer than two other components would remain
   */
  private List<String> findSeparableComponents() {
    List<String> aqueous = new ArrayList<String>();
    int others = 0;
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      if (system.getPhase(0).getComponent(i).getIonicCharge() != 0) {
        return Collections.emptyList();
      }
      // The mole fractions are not set before the fluid is initialized, so the moles are used.
      if (system.getComponent(i).getNumberOfmoles() < ZERO_FRACTION_THRESHOLD * system.getTotalNumberOfMoles()) {
        continue;
      }
      if (isAqueousComponent(system.getComponent(i).getComponentName())) {
        aqueous.add(system.getComponent(i).getComponentName());
      } else {
        others++;
      }
    }
    return others < 2 ? Collections.<String>emptyList() : Collections.unmodifiableList(aqueous);
  }

  /**
   * Checks if the first drop of liquid on the dew line is aqueous, in a pass that started on the dew side.
   *
   * @param aqueousComponents names of the aqueous components in the fluid
   * @return true if they make up more than half of the moles in the incipient phase
   */
  private boolean isFirstLiquidAqueous(List<String> aqueousComponents) {
    double fraction = 0.0;
    for (String name : aqueousComponents) {
      fraction += system.getPhase(1).getComponent(name).getx();
    }
    return fraction > 0.5;
  }

  /**
   * The dew points and extrema of one pass of the trace, kept to compare the aqueous dew line with the rest of the
   * envelope.
   */
  private static final class TracedPass {
    /** Index of the first dew point of the pass. */
    private final int firstDewPoint;
    /** Index after the last dew point of the pass. */
    private final int endDewPoint;
    /** True if the pass went from low pressure over the critical point and back to low pressure. */
    private final boolean complete;
    /** Highest temperature of the pass in K. */
    private final double highestTemperature;
    /** Highest pressure of the pass in bara. */
    private final double highestPressure;

    /**
     * Records the pass that has just ended.
     *
     * @param envelope tracer that holds the results of the pass
     * @param firstDewPoint index of the first dew point of the pass
     * @param complete true if the pass went over the critical point and back to low pressure
     */
    private TracedPass(PTPhaseEnvelopeMichelsen envelope, int firstDewPoint, boolean complete) {
      this.firstDewPoint = firstDewPoint;
      this.endDewPoint = envelope.dewPointTemperatures.size();
      this.complete = complete;
      this.highestTemperature = envelope.cricondenTherm[0];
      this.highestPressure = envelope.cricondenBar[1];
    }

    /**
     * Checks if this pass through the critical point gives the extrema of the whole fluid. That is so when the pass is
     * complete and the aqueous line stays inside its extrema. A pass that ended early can have missed the highest
     * temperature.
     *
     * @param aqueous pass along the aqueous dew line
     * @return true if the extrema of this pass are those of the whole fluid
     */
    private boolean isWholeWith(TracedPass aqueous) {
      return complete && aqueous.highestTemperature <= highestTemperature && aqueous.highestPressure <= highestPressure;
    }
  }

  /**
   * Keeps the dew points of one pass as the aqueous dew line, and traces the envelope again without the aqueous
   * components. One two-phase trace cannot give both: the aqueous line does not lead to the critical point of the gas,
   * and extrema taken from the two curves together belong to neither of them.
   *
   * @param feed copy of the fluid from before the trace
   * @param aqueousComponents components to leave out
   * @param aqueousPass pass along the aqueous dew line
   */
  private void separateAqueousDewLine(SystemInterface feed, List<String> aqueousComponents, TracedPass aqueousPass) {
    // Where the gas itself condenses, the trace turns back towards low pressure along states that are not stable.
    int firstPoint = aqueousPass.firstDewPoint;
    int end = firstPoint;
    while (end < aqueousPass.endDewPoint
        && (end == firstPoint || dewPointPressures.get(end) > dewPointPressures.get(end - 1))) {
      end++;
    }
    aqueousDewTemperatures = toDoubleArray(new ArrayList<Double>(dewPointTemperatures.subList(firstPoint, end)));
    aqueousDewPressures = toDoubleArray(new ArrayList<Double>(dewPointPressures.subList(firstPoint, end)));
    separatedComponents = aqueousComponents;

    feedWithAqueousComponents = system;
    system = feed;
    for (String name : aqueousComponents) {
      system.removeComponent(name);
    }
    traceEnvelope(false);

    // Callers read the critical point from their own fluid, and index the compositions by its components.
    feedWithAqueousComponents.setTC(system.getTC());
    feedWithAqueousComponents.setPC(system.getPC());
    feedWithAqueousComponents.setTemperature(system.getTemperature());
    feedWithAqueousComponents.setPressure(system.getPressure());
    cricondenBarX = toFeedComponents(cricondenBarX);
    cricondenBarY = toFeedComponents(cricondenBarY);
    cricondenThermX = toFeedComponents(cricondenThermX);
    cricondenThermY = toFeedComponents(cricondenThermY);
  }

  /**
   * Places mole fractions of the traced fluid at the component numbers of the fluid of the caller.
   *
   * @param fractions one mole fraction for each component of the traced fluid
   * @return one mole fraction for each component of the caller's fluid, zero for those that were left out
   */
  private double[] toFeedComponents(double[] fractions) {
    double[] result = new double[feedWithAqueousComponents.getNumberOfComponents()];
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      String name = system.getComponent(i).getComponentName();
      result[feedWithAqueousComponents.getPhase(0).getComponent(name).getComponentNumber()] = fractions[i];
    }
    return result;
  }

  /**
   * Allocate the cricondentherm and cricondenbar composition arrays for the current fluid.
   *
   * <p>
   * Each array holds one mole fraction per component, and the tracking loops index them with the component counter, so
   * the length has to follow the fluid rather than a fixed constant. They were previously declared with length 100,
   * which threw {@code ArrayIndexOutOfBoundsException} for any fluid with more than 100 components.
   * </p>
   */
  private void allocateCricondenCompositions() {
    int numberOfComponents = system.getPhase(0).getNumberOfComponents();
    cricondenThermX = new double[numberOfComponents];
    cricondenThermY = new double[numberOfComponents];
    cricondenBarX = new double[numberOfComponents];
    cricondenBarY = new double[numberOfComponents];
  }

  /** Clear previous results so a failed repeat cannot expose an earlier envelope or extrema. */
  private void clearResults() {
    clearTraceLimit();
    stoppedAtDewTurn = false;
    openBubbleLineTemperature = Double.NaN;
    openDewLineTemperature = Double.NaN;
    dewPointTemperatures.clear();
    dewPointPressures.clear();
    bubblePointTemperatures.clear();
    bubblePointPressures.clear();
    dewPointEnthalpies.clear();
    bubblePointEnthalpies.clear();
    dewPointDensities.clear();
    bubblePointDensities.clear();
    dewPointEntropies.clear();
    bubblePointEntropies.clear();
    criticalPoints.clear();
    if (refinedCriticalPoints == null) {
      refinedCriticalPoints = new BitSet();
    }
    refinedCriticalPoints.clear();
    qualityLineData.clear();
    qualityBetaValues = new double[0];
    threePhaseRegionT = new double[0];
    threePhaseRegionP = new double[0];
    cricondenTherm = new double[3];
    cricondenBar = new double[3];
    allocateCricondenCompositions();
    buildOutputArrays();
  }

  /**
   * Trace the phase envelope after model-specific calculation state has been configured.
   *
   * @param stopAtDewTurn whether to stop at a joint minimum on the initial dew branch
   */
  private void traceEnvelope(boolean stopAtDewTurn) {
    clearResults();
    List<String> aqueousComponents = stopAtDewTurn ? Collections.<String>emptyList() : findSeparableComponents();
    SystemInterface untracedFeed = aqueousComponents.isEmpty() ? null : system.clone();
    // A restart reverses the phase split for this trace only. Keep the configured starting side for later runs.
    // An aqueous dew line is only seen from the dew side, and a trace from the bubble side can run into it unnoticed.
    boolean startFromBubble = bubblePointFirst && aqueousComponents.isEmpty();
    double beta = startFromBubble == bubblePointFirst ? phaseFraction : 1.0 - phaseFraction;
    int referenceComponent = 0;
    // isDewPhase determines which list receives each traced point.
    // When starting from dew side (startFromBubble=false, beta~1),
    // points go to dew lists. At CP, they switch to bubble lists.
    isDewPhase = !startFromBubble;

    boolean needRestart = false;
    // Passes that decide whether the dew line of an aqueous liquid belongs to the envelope.
    TracedPass aqueousPass = null;
    TracedPass criticalPass = null;

    // === Two-pass loop: primary trace + optional restart ===
    for (int pass = 0; pass < 2; pass++) {
      if (pass == 1) {
        if (!needRestart) {
          break;
        }

        // Save first-pass cricondentherm/bar for later merge
        cricondenThermFirst = cricondenTherm.clone();
        cricondenBarFirst = cricondenBar.clone();
        cricondenThermXFirst = cricondenThermX.clone();
        cricondenThermYFirst = cricondenThermY.clone();
        cricondenBarXFirst = cricondenBarX.clone();
        cricondenBarYFirst = cricondenBarY.clone();

        // Reset tracking for second pass
        cricondenTherm = new double[3];
        cricondenBar = new double[3];
        allocateCricondenCompositions();

        // Flip conditions for second pass
        beta = 1.0 - beta;
        startFromBubble = !startFromBubble;
        isDewPhase = !startFromBubble;

        // Insert NaN "break" markers so plotters do not draw a straight line
        // from the last first-pass point to the first second-pass point
        // (the two passes cover disjoint parts of the envelope and must be
        // rendered as separate polylines).
        addBranchBreak();

        // Reset K-values using Wilson correlation
        resetKValuesWithWilson(beta, referenceComponent);
      }

      // === Standard initialization ===
      referenceComponent = 0;
      system.init(0);
      if (pass == 0 && filterZeroFractionComponents()) {
        system.init(0);
      }

      for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
        if (system.getComponent(i).getz() < 1e-10) {
          continue;
        }
        if (system.getPhase(0).getComponent(i).getIonicCharge() == 0) {
          if (startFromBubble && system.getPhase(0).getComponent(referenceComponent).getTC() > system.getPhase(0)
              .getComponent(i).getTC()) {
            referenceComponent = system.getPhase(0).getComponent(i).getComponentNumber();
          }
          if (!startFromBubble && system.getPhase(0).getComponent(referenceComponent).getTC() < system.getPhase(0)
              .getComponent(i).getTC()) {
            referenceComponent = system.getPhase(0).getComponent(i).getComponentNumber();
          }
        }
      }

      // Estimate initial temperature using Wilson correlation
      double temp = tempKWilson(beta, lowPres);
      if (Double.isNaN(temp)) {
        temp = system.getPhase(0).getComponent(referenceComponent).getTC() - 20.0;
      }
      system.setTemperature(temp);
      system.setPressure(lowPres);

      // Converge first point using saturation flash
      boolean firstPointConverged = false;
      for (int attempt = 0; attempt < FIRST_POINT_ATTEMPTS; attempt++) {
        try {
          // A failed saturation flash may leave pressure non-finite; restore the retry state.
          system.setPressure(lowPres);
          if (beta < 0.5) {
            temp += attempt * FIRST_POINT_STEP;
            system.setTemperature(temp);
            EnvelopeStartPoint.solve(system, true);
          } else {
            temp += attempt * FIRST_POINT_STEP;
            system.setTemperature(temp);
            EnvelopeStartPoint.solve(system, false);
          }
        } catch (Exception ex) {
          continue;
        }
        double tempNy = system.getTemperature();
        if (Double.isFinite(tempNy) && tempNy > 0.0) {
          temp = tempNy;
          firstPointConverged = true;
          break;
        }
      }
      if (!firstPointConverged) {
        if (!startFromBubble && !aqueousComponents.isEmpty()) {
          aqueousPass = new TracedPass(this, dewPointTemperatures.size(), false);
        }
        logger.warn("Could not converge first envelope point for pass={}, beta={}", pass, beta);
        needRestart = pass == 0;
        continue;
      }

      // Set up for continuation
      logger.debug("Phase envelope seed: pass={}, T={} K, P={} bara", pass, temp, lowPres);
      system.setBeta(beta);
      system.setPressure(lowPres);
      system.setTemperature(temp);

      SysNewtonRhapsonPhaseEnvelope nonLinSolver = new SysNewtonRhapsonPhaseEnvelope(system, 2,
          system.getPhase(0).getNumberOfComponents());
      nonLinSolver.dTmax = this.dTmax;
      nonLinSolver.dPmax = this.dPmax;
      nonLinSolver.setCriticalPassage(true);
      nonLinSolver.setu();
      boolean passedCricoT = false;
      int stalledPoints = 0;
      double previousT = Double.NaN;
      double previousP = Double.NaN;
      boolean bubbleLineFalls = false;
      double[][] barBeforeRise = null;
      boolean hasLightGas = hasLightGas();
      boolean firstLiquidAqueous = false;
      int firstDewPoint = dewPointTemperatures.size();

      // === Main continuation loop ===
      int np;
      for (np = 1; np < MAX_ENVELOPE_ITERATIONS; np++) {
        try {
          nonLinSolver.calcInc(np);
          refineExtrema(nonLinSolver, np, previousT, previousP);
          nonLinSolver.solve(np);
        } catch (Exception e0) {
          logger.debug("Phase envelope pass {} stopped at point {}: {}", pass, np, e0.getMessage());
          if (nonLinSolver.hasCriticalPassageFailed()) {
            addCriticalPoint(nonLinSolver.getCriticalTemperature(), nonLinSolver.getCriticalPressure(), false, 0.0);
          }
          if (pass == 0) {
            // Primary trace crashed: schedule restart from opposite side
            needRestart = true;
          }
          np = np - 1;
          break;
        }

        double currentT = system.getTemperature();
        double currentP = system.getPressure();

        // === Critical point passage ===
        // The solver lands beside a critical point and jumps to the mirrored state, so a passage is known exactly
        // rather than inferred from K-values near unity. Both branches end in the interpolated critical point. The jump
        // can cover more than 100 bar where the envelope is steep, so it is handled before the pressure limit: the
        // critical point can lie below the limit when the landing point does not.
        if (nonLinSolver.hasCrossedCriticalPoint()
            && Math.min(currentP, nonLinSolver.getCriticalPressure()) <= maxPressure) {
          nonLinSolver.npCrit = np;
          nonLinSolver.etterCP = true;
          double criticalT = nonLinSolver.getCriticalTemperature();
          double criticalP = nonLinSolver.getCriticalPressure();
          if (pass == 1 && findCriticalPoint(criticalT, criticalP) != null) {
            // The first pass reached this critical point from the other side, so the branch beyond it is stored.
            addCriticalPoint(criticalT, criticalP, false, 0.0);
            break;
          }
          addCriticalPoint(criticalT, criticalP, true, nonLinSolver.getCriticalJumpFraction());
        }

        // === Bubble line that rises towards low temperature ===
        // The line past the critical point can rise without end. Everything before the rise is complete, so this is a
        // result and not a failed trace. The pressure limit must be well above the dew line to tell it from a normal
        // cricondenbar above the limit.
        boolean onBubbleLine = !isDewPhase && !criticalPoints.isEmpty();
        boolean rises = onBubbleLine && currentP > previousP;
        boolean cools = currentT < previousT;
        // The cricondenbar is the maximum before a minimum that is passed while the temperature falls. The line between
        // two liquids can also fold back towards higher temperature. The top of such a fold is not a cricondenbar.
        if (rises && cools && bubbleLineFalls) {
          barBeforeRise = new double[][] {cricondenBar.clone(), cricondenBarX.clone(), cricondenBarY.clone()};
        }
        bubbleLineFalls = onBubbleLine && currentP < previousP;
        if (rises && (hasLightGas && cools && currentT < minOpenLineTemperature
            || currentP > maxPressure && (maxPressure > OPEN_LINE_PRESSURE_RATIO * maximumDewPressure()
                || isFarAboveCricondentherm(criticalPoints.get(0)[1])))) {
          // The last stored point is the critical point itself when the jump across it ends above the limit.
          openBubbleLineTemperature = bubblePointTemperatures.get(bubblePointTemperatures.size() - 1);
          useCricondenBarBeforeRise(barBeforeRise);
          needRestart = false;
          break;
        }
        // === Dew line that rises to the pressure limit ===
        // With much hydrogen or nitrogen, or a little heavy oil in methane, the line has not closed at the limit. The
        // cricondentherm has been passed at a much lower pressure, so the part up to the limit is a result. Usually no
        // critical point has been found. After two critical points the line is a dew line again and can also rise.
        if (currentP > maxPressure && isDewPhase && isFarAboveCricondentherm(maxPressure)) {
          openDewLineTemperature = previousT;
          clearTraceLimit();
          // Nitrogen or methane with a heavier component also has a bubble line, at low temperature. A light gas has
          // none, because it does not condense at the start pressure.
          needRestart = pass == 0 && !hasLightGas;
          break;
        }
        if (currentP > maxPressure && isDewLineOpen()) {
          // The dew line and the cricondentherm are complete. This pass only adds the bubble line at low temperature.
          break;
        }
        if (currentP > maxPressure) {
          recordTraceLimit("pressure ceiling " + maxPressure + " bara");
          needRestart = pass == 0 || needRestart;
          break;
        }

        // A reversal in the PT projection of Michelsen continuation does not establish K = 1 or loss of stability.
        // Only the opt-in trace stops here. Keep the previous converged point and discard the confirming step.
        if (stopAtDewTurn && pass == 0 && isDewPhase && criticalPoints.isEmpty() && !reachedTraceLimit
            && isDewTurn(currentT, currentP)) {
          stoppedAtDewTurn = true;
          invalidateExtrema();
          buildOutputArrays();
          return;
        }

        // === Stalled trace ===
        // A corrector that only converges for vanishing steps makes no progress; the opposite pass covers the rest.
        if (Math.abs(currentT - previousT) < STALL_STEP && Math.abs(currentP - previousP) < STALL_STEP) {
          if (++stalledPoints >= STALL_POINTS) {
            logger.debug("Phase envelope pass {} stalled at T={} K, P={} bara", pass, currentT, currentP);
            needRestart = pass == 0 || needRestart;
            break;
          }
        } else {
          stalledPoints = 0;
        }
        previousT = currentT;
        previousP = currentP;

        // === Cricondentherm (maximum temperature) and cricondenbar (maximum pressure) tracking ===
        if (!recordExtrema(currentT, currentP)) {
          nonLinSolver.ettercricoT = true;
          passedCricoT = true;
        }

        // === Exit criteria ===
        if (currentP < minPressure && passedCricoT) {
          // A dew line of a fluid that can form two liquids may turn back along states that are not stable, and return
          // to low pressure without a critical point. The top of the envelope is then reached from the other side. An
          // aqueous dew line that ends this way is traced apart from the envelope instead.
          boolean returnedWithoutTop = criticalPoints.isEmpty() && aqueousComponents.isEmpty()
              && system.getPhase(0).getNumberOfComponents() > 1;
          needRestart = needRestart || pass == 0 && returnedWithoutTop;
          break;
        }

        // === Store the point ===
        if (currentT > 1e-6 && currentP > 1e-6 && Double.isFinite(currentT) && Double.isFinite(currentP)) {
          double enthalpy = system.getPhase(1).getEnthalpy() / system.getPhase(1).getNumberOfMolesInPhase()
              / system.getPhase(1).getMolarMass() / 1e3;
          double density = system.getPhase(1).getDensity();
          double entropy = system.getPhase(1).getEntropy() / system.getPhase(1).getNumberOfMolesInPhase()
              / system.getPhase(1).getMolarMass() / 1e3;

          addPoint(currentT, currentP, enthalpy, density, entropy);
          firstLiquidAqueous = !startFromBubble && isFirstLiquidAqueous(aqueousComponents);
        }
      }

      boolean dewLineMissing = !aqueousComponents.isEmpty() && dewPointTemperatures.size() == firstDewPoint;
      if (!startFromBubble && !nonLinSolver.etterCP && (firstLiquidAqueous || dewLineMissing)) {
        aqueousPass = new TracedPass(this, firstDewPoint, false);
        if (reachedTraceLimit || isDewLineOpen()) {
          break;
        }
      } else if (nonLinSolver.etterCP) {
        criticalPass = new TracedPass(this, firstDewPoint, previousP < minPressure);
      }

      if (np >= MAX_ENVELOPE_ITERATIONS) {
        recordTraceLimit("continuation iteration limit " + MAX_ENVELOPE_ITERATIONS);
        needRestart = pass == 0 || needRestart;
      }

      // Set critical point on the system
      system.setTemperature(system.getTC());
      system.setPressure(system.getPC());
    }

    if (aqueousPass != null
        && (reachedTraceLimit || isDewLineOpen() || criticalPass == null || !criticalPass.isWholeWith(aqueousPass))) {
      separateAqueousDewLine(untracedFeed, aqueousComponents, aqueousPass);
      return;
    }

    // === Merge cricondentherm/bar from first and second passes ===
    if (needRestart) {
      if (cricondenThermFirst[0] > cricondenTherm[0]) {
        cricondenTherm = cricondenThermFirst;
        cricondenThermX = cricondenThermXFirst;
        cricondenThermY = cricondenThermYFirst;
      }
      if (cricondenBarFirst[1] > cricondenBar[1]) {
        cricondenBar = cricondenBarFirst;
        cricondenBarX = cricondenBarXFirst;
        cricondenBarY = cricondenBarYFirst;
      }
    }
    if (isDewLineOpen()) {
      // The dew line goes on above the limit, so the highest traced pressure is no cricondenbar.
      useCricondenBarBeforeRise(null);
    }

    if (dewPointTemperatures.stream().noneMatch(Double::isFinite)
        && bubblePointTemperatures.stream().noneMatch(Double::isFinite)) {
      cricondenBar = new double[] {Double.NaN, Double.NaN, Double.NaN};
      cricondenTherm = new double[] {Double.NaN, Double.NaN, Double.NaN};
      throw new IllegalStateException("Phase envelope tracing failed: no converged equilibrium points");
    }

    // Convert ArrayLists to output arrays
    buildOutputArrays();
    if (reachedTraceLimit) {
      cricondenBar = new double[] {Double.NaN, Double.NaN, Double.NaN};
      cricondenTherm = new double[] {Double.NaN, Double.NaN, Double.NaN};
      throw new TraceLimitException(traceLimitDetails);
    }
    if (isTopMissing()) {
      logger.warn("Phase envelope: no critical point was reached. The lines end at {} K and {} bara at most, and the "
          + "real cricondentherm and cricondenbar can be much higher", cricondenTherm[0], cricondenBar[1]);
    }
  }

  /**
   * Retains the limiting condition and the active branch, including limits on both continuation passes.
   *
   * @param reason pressure or iteration limit reached
   */
  private void recordTraceLimit(String reason) {
    reachedTraceLimit = true;
    String detail = reason + " on " + (isDewPhase ? "dew" : "bubble") + " trace";
    if (!traceLimitDetails.contains(detail)) {
      traceLimitDetails += (traceLimitDetails.isEmpty() ? "" : "; ") + detail;
    }
  }

  /** Forgets a limit of an earlier pass, because the envelope turned out to be complete up to that limit. */
  private void clearTraceLimit() {
    reachedTraceLimit = false;
    traceLimitDetails = "";
  }

  /**
   * Indicates that a trace limit was reached after finite equilibrium points were retained.
   */
  public static final class TraceLimitException extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    /**
     * Creates a failure describing the observed limiting conditions.
     *
     * @param details limits and active branches
     */
    private TraceLimitException(String details) {
      super("Phase envelope tracing reached its pressure or point limit (" + details + "); "
          + "the retained segments are incomplete and cannot define envelope extrema");
    }
  }

  /**
   * Check for two descending coordinates followed by two ascending coordinates at the same dew point. A pressure or
   * temperature extremum alone is a normal feature of a gas envelope.
   *
   * @param temperature next converged temperature in K
   * @param pressure next converged pressure in bara
   * @return true if the preceding sample is a strict minimum in both coordinates
   */
  private boolean isDewTurn(double temperature, double pressure) {
    int last = dewPointTemperatures.size() - 1;
    return last > 0 && temperature > dewPointTemperatures.get(last) && pressure > dewPointPressures.get(last)
        && dewPointTemperatures.get(last) < dewPointTemperatures.get(last - 1)
        && dewPointPressures.get(last) < dewPointPressures.get(last - 1);
  }

  /** Withhold both the global extrema and their associated compositions on an incomplete trace. */
  private void invalidateExtrema() {
    for (double[] values : new double[][] {cricondenBar, cricondenTherm, cricondenBarX, cricondenBarY, cricondenThermX,
        cricondenThermY}) {
      java.util.Arrays.fill(values, Double.NaN);
    }
  }

  /**
   * Checks if the fluid has a gas for which a rising bubble line is cut at a low temperature.
   *
   * @return true with hydrogen, helium or neon
   */
  private boolean hasLightGas() {
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      if (system.getComponent(i).getz() > 1e-10
          && system.getPhase(0).getComponent(i).getTC() < LIGHT_GAS_CRITICAL_TEMPERATURE) {
        return true;
      }
    }
    return false;
  }

  /**
   * Finds the highest pressure of the dew line.
   *
   * @return pressure in bara, or infinity when there are too few points for a dew line
   */
  private double maximumDewPressure() {
    java.util.DoubleSummaryStatistics pressures = dewPointPressures.stream().filter(Double::isFinite)
        .mapToDouble(Double::doubleValue).summaryStatistics();
    return pressures.getCount() < 3 ? Double.POSITIVE_INFINITY : pressures.getMax();
  }

  /**
   * Checks if a pressure on the envelope is so high that the line can be called open. An ordinary gas has its critical
   * point and cricondenbar close to the pressure of the cricondentherm. Where the dew line goes on to more than twice
   * that pressure, the line has become the boundary between two dense fluids, for example nitrogen and oil, and the
   * cricondentherm lies far behind.
   *
   * @param pressure pressure of the critical point, or the pressure limit when there is no critical point, in bara
   * @return true if both the pressure and the pressure limit are more than {@link #OPEN_LINE_PRESSURE_RATIO} times the
   * pressure at the highest dew point temperature
   */
  private boolean isFarAboveCricondentherm(double pressure) {
    int hottest = -1;
    int count = 0;
    for (int i = 0; i < dewPointTemperatures.size(); i++) {
      if (Double.isFinite(dewPointTemperatures.get(i))) {
        count++;
        if (hottest < 0 || dewPointTemperatures.get(i) > dewPointTemperatures.get(hottest)) {
          hottest = i;
        }
      }
    }
    return count >= 3 && Math.min(pressure, maxPressure) > OPEN_LINE_PRESSURE_RATIO * dewPointPressures.get(hottest);
  }

  /**
   * Puts back the cricondenbar from before the open part of the bubble line.
   *
   * @param values point and phase compositions, or {@code null} when the line rises from the critical point
   */
  private void useCricondenBarBeforeRise(double[][] values) {
    if (values == null) {
      cricondenBar = new double[] {Double.NaN, Double.NaN, Double.NaN};
      java.util.Arrays.fill(cricondenBarX, Double.NaN);
      java.util.Arrays.fill(cricondenBarY, Double.NaN);
      return;
    }
    cricondenBar = values[0];
    cricondenBarX = values[1];
    cricondenBarY = values[2];
  }

  /**
   * Tells if the trace of a mixture ended before it found a critical point, although neither line is open. The dew and
   * bubble lines then end somewhere below the top of the envelope. The points are valid, but the cricondentherm and
   * cricondenbar are only the highest values of the part that was traced, and the real ones can be much higher.
   *
   * @return true if the top of the envelope is missing
   */
  public boolean isTopMissing() {
    return criticalPoints.isEmpty() && !stoppedAtDewTurn && !reachedTraceLimit && !isBubbleLineOpen()
        && !isDewLineOpen() && system.getPhase(0).getNumberOfComponents() > 1
        && dewTempArray.length + bubTempArray.length > 0;
  }

  /**
   * Check whether the phase envelope is closed, meaning both dew and bubble branches have been successfully traced with
   * at least 3 points each and meet in a critical point.
   *
   * @return true if both branches have at least 3 points, neither line is open, and the top is not missing
   */
  public boolean isEnvelopeClosed() {
    return !stoppedAtDewTurn && !reachedTraceLimit && !isBubbleLineOpen() && !isDewLineOpen() && !isTopMissing()
        && java.util.Arrays.stream(dewTempArray).filter(Double::isFinite).count() >= 3
        && java.util.Arrays.stream(bubTempArray).filter(Double::isFinite).count() >= 3;
  }

  /**
   * Returns the number of critical points detected on the phase envelope. Typical mixtures have exactly one critical
   * point. Highly asymmetric mixtures (e.g., CH4 + nC16+, CO2 + heavy hydrocarbons) may exhibit two or more critical
   * points where the K-values converge to unity.
   *
   * @return number of detected critical points (0 if none detected)
   */
  public int getNumberOfCriticalPoints() {
    return criticalPoints.size();
  }

  /**
   * Reports whether a critical point was refined with the fixed-volume stability equations.
   *
   * @param index zero-based index of the recorded critical point
   * @return true when a stable refined point was accepted, false for a trace estimate
   */
  public boolean isCriticalPointRefined(int index) {
    return index >= 0 && index < criticalPoints.size() && refinedCriticalPoints != null
        && refinedCriticalPoints.get(index);
  }

  /**
   * Trace quality lines (constant vapor fraction curves) inside the two-phase region. Each quality line is traced using
   * the same continuation method as the phase boundary, but with a fixed molar vapor fraction beta. At each point, the
   * volume fraction and mass fraction are also computed.
   *
   * <p>
   * Results are stored internally and accessible via {@link #get(String)} with keys:
   * </p>
   * <ul>
   * <li>{@code "qualityT_X"} - temperatures (K) along quality line at molar fraction X</li>
   * <li>{@code "qualityP_X"} - pressures (bara) along quality line at molar fraction X</li>
   * <li>{@code "qualityVolFrac_X"} - volume vapor fractions along the line</li>
   * <li>{@code "qualityMassFrac_X"} - mass vapor fractions along the line</li>
   * </ul>
   *
   * @param betaValues array of molar vapor fractions to trace (between 0 and 1 exclusive)
   */
  public void calcQualityLines(double[] betaValues) {
    this.qualityBetaValues = betaValues.clone();
    double maxEnvelopeP = Math.max(cricondenBar[1], 1.0);

    for (double beta : betaValues) {
      if (beta <= 0.0 || beta >= 1.0) {
        continue;
      }

      SystemInterface clonedSystem = system.clone();

      // Estimate initial temperature at low pressure for this beta
      double temp = tempKWilsonForSystem(clonedSystem, beta, lowPres);
      if (Double.isNaN(temp)) {
        continue;
      }
      clonedSystem.setTemperature(temp);
      clonedSystem.setPressure(lowPres);

      // Converge first point using saturation flash
      boolean converged = false;
      for (int attempt = 0; attempt < FIRST_POINT_ATTEMPTS; attempt++) {
        try {
          // A failed saturation flash may leave pressure non-finite; restore the retry state.
          clonedSystem.setPressure(lowPres);
          double tempAttempt = temp + attempt * FIRST_POINT_STEP;
          clonedSystem.setTemperature(tempAttempt);
          if (beta < 0.5) {
            EnvelopeStartPoint.solve(clonedSystem, true);
          } else {
            EnvelopeStartPoint.solve(clonedSystem, false);
          }
        } catch (Exception ex) {
          continue;
        }
        double tempNy = clonedSystem.getTemperature();
        if (Double.isFinite(tempNy) && tempNy > 0.0) {
          temp = tempNy;
          converged = true;
          break;
        }
      }
      if (!converged) {
        logger.debug("Could not converge first quality line point for beta={}", beta);
        continue;
      }

      clonedSystem.setBeta(beta);
      clonedSystem.setPressure(lowPres);
      clonedSystem.setTemperature(temp);

      SysNewtonRhapsonPhaseEnvelope solver = new SysNewtonRhapsonPhaseEnvelope(clonedSystem, 2,
          clonedSystem.getPhase(0).getNumberOfComponents());
      solver.dTmax = this.dTmax;
      solver.dPmax = this.dPmax;
      solver.setu();

      ArrayList<Double> qTemps = new ArrayList<Double>();
      ArrayList<Double> qPress = new ArrayList<Double>();
      ArrayList<Double> qVolFracs = new ArrayList<Double>();
      ArrayList<Double> qMassFracs = new ArrayList<Double>();

      boolean pastPeak = false;
      double peakP = 0.0;

      for (int np = 1; np < MAX_QUALITY_LINE_POINTS; np++) {
        try {
          solver.calcInc(np);
          solver.solve(np);
        } catch (Exception e) {
          break;
        }

        double currentT = clonedSystem.getTemperature();
        double currentP = clonedSystem.getPressure();

        if (Double.isNaN(currentT) || Double.isNaN(currentP) || currentT < 1e-6 || currentP < 1e-6) {
          break;
        }

        // Track pressure peak for exit criteria
        if (currentP > peakP) {
          peakP = currentP;
        } else {
          pastPeak = true;
        }

        // Exit if pressure exceeds envelope maximum
        if (currentP > maxEnvelopeP * 1.05) {
          break;
        }
        // Exit if pressure drops below minimum after passing peak
        if (pastPeak && currentP < minPressure) {
          break;
        }

        qTemps.add(currentT);
        qPress.add(currentP);

        // Compute volume fraction: betaV = beta * Vm_vap / (beta * Vm_vap + (1-beta) * Vm_liq)
        double mwVap = clonedSystem.getPhase(0).getMolarMass();
        double mwLiq = clonedSystem.getPhase(1).getMolarMass();
        double densVap = clonedSystem.getPhase(0).getDensity();
        double densLiq = clonedSystem.getPhase(1).getDensity();

        double volFrac = 0.5;
        if (densVap > 1e-10 && densLiq > 1e-10) {
          double vmVap = mwVap / densVap;
          double vmLiq = mwLiq / densLiq;
          volFrac = beta * vmVap / (beta * vmVap + (1.0 - beta) * vmLiq);
        }
        qVolFracs.add(volFrac);

        // Compute mass fraction: betaW = beta * Mw_vap / (beta * Mw_vap + (1-beta) * Mw_liq)
        double massFrac = beta * mwVap / (beta * mwVap + (1.0 - beta) * mwLiq);
        qMassFracs.add(massFrac);
      }

      if (!qTemps.isEmpty()) {
        String betaKey = formatBetaKey(beta);
        qualityLineData.put("qualityT_" + betaKey, toDoubleArray(qTemps));
        qualityLineData.put("qualityP_" + betaKey, toDoubleArray(qPress));
        qualityLineData.put("qualityVolFrac_" + betaKey, toDoubleArray(qVolFracs));
        qualityLineData.put("qualityMassFrac_" + betaKey, toDoubleArray(qMassFracs));
      }
    }
  }

  /**
   * Format a beta value as a clean string key (e.g. 0.5 becomes "0.5", 0.25 becomes "0.25").
   *
   * @param beta the molar vapor fraction
   * @return formatted string key
   */
  private String formatBetaKey(double beta) {
    if (beta == (int) beta) {
      return String.valueOf((int) beta);
    }
    String s = String.valueOf(beta);
    // Remove trailing zeros but keep at least one decimal
    while (s.endsWith("0") && !s.endsWith(".0")) {
      s = s.substring(0, s.length() - 1);
    }
    return s;
  }

  /**
   * Estimate the initial temperature using Wilson correlation for a given system.
   *
   * @param sys the thermodynamic system to use
   * @param beta overall vapor fraction
   * @param pressure pressure in bara
   * @return estimated temperature in Kelvin
   */
  private double tempKWilsonForSystem(SystemInterface sys, double beta, double pressure) {
    int numberOfComponents = sys.getPhase(0).getNumberOfComponents();
    int lcIdx = 0;
    int hcIdx = 0;
    double minTc = 1e10;
    double maxTc = 0;

    for (int i = 0; i < numberOfComponents; i++) {
      if (sys.getPhase(0).getComponent(i).getTC() > maxTc) {
        maxTc = sys.getPhase(0).getComponent(i).getTC();
        hcIdx = i;
      }
      if (sys.getPhase(0).getComponent(i).getTC() < minTc) {
        minTc = sys.getPhase(0).getComponent(i).getTC();
        lcIdx = i;
      }
    }

    int refIdx = beta <= 0.5 ? lcIdx : hcIdx;
    double refTc = sys.getPhase(0).getComponent(refIdx).getTC();
    double refPc = sys.getPhase(0).getComponent(refIdx).getPC();
    double refAc = sys.getPhase(0).getComponent(refIdx).getAcentricFactor();

    double lnPr = Math.log(pressure / refPc);
    double tEst = refTc * WILSON_CONST * (1 + refAc) / (WILSON_CONST * (1 + refAc) - lnPr);
    double tOld = 0;

    try {
      double[] kw = new double[numberOfComponents];
      for (int iter = 0; iter < MAX_WILSON_ITERATIONS; iter++) {
        double f = 0;
        double df = 0;
        for (int j = 0; j < numberOfComponents; j++) {
          kw[j] = sys.getPhase(0).getComponent(j).getPC() / pressure
              * Math.exp(WILSON_CONST * (1.0 + sys.getPhase(0).getComponent(j).getAcentricFactor())
                  * (1.0 - sys.getPhase(0).getComponent(j).getTC() / tEst));
        }
        for (int j = 0; j < numberOfComponents; j++) {
          double zj = sys.getPhase(0).getComponent(j).getz();
          double tc = sys.getPhase(0).getComponent(j).getTC();
          double ac = sys.getPhase(0).getComponent(j).getAcentricFactor();
          if (beta < 0.5) {
            f += zj * kw[j];
            df += zj * kw[j] * WILSON_CONST * (1 + ac) * tc / (tEst * tEst);
          } else {
            f += zj / kw[j];
            df -= zj / kw[j] * WILSON_CONST * (1 + ac) * tc / (tEst * tEst);
          }
        }
        f -= 1.0;
        if (Math.abs(f / df) > 0.1 * tEst) {
          tEst -= 0.001 * f / df;
        } else {
          tEst -= f / df;
        }
        if (Math.abs(tEst - tOld) < 1e-5) {
          return tEst;
        }
        tOld = tEst;
      }
    } catch (Exception ex) {
      lnPr = Math.log(pressure / refPc);
      tEst = refTc * WILSON_CONST * (1 + refAc) / (WILSON_CONST * (1 + refAc) - lnPr);
    }

    if (Double.isNaN(tEst) || Double.isInfinite(tEst)) {
      tEst = refTc * WILSON_CONST * (1 + refAc) / (WILSON_CONST * (1 + refAc) - Math.log(pressure / refPc));
    }
    return tEst;
  }

  /**
   * Get the list of quality line beta values that were traced.
   *
   * @return array of molar vapor fraction values
   */
  public double[] getQualityBetaValues() {
    return qualityBetaValues;
  }

  /**
   * Get data for a specific quality line.
   *
   * @param beta the molar vapor fraction of the quality line
   * @return array of [temperatures(K), pressures(bara), volumeFractions, massFractions], or null if not traced
   */
  public double[][] getQualityLine(double beta) {
    String key = formatBetaKey(beta);
    double[] qT = qualityLineData.get("qualityT_" + key);
    double[] qP = qualityLineData.get("qualityP_" + key);
    double[] qV = qualityLineData.get("qualityVolFrac_" + key);
    double[] qM = qualityLineData.get("qualityMassFrac_" + key);
    if (qT == null) {
      return null;
    }
    return new double[][] {qT, qP, qV, qM};
  }

  /**
   * Perform stability analysis along the traced phase envelope to detect potential three-phase (VLLE) regions. At each
   * sampled point on the envelope, a multi-phase TP flash is performed with the system's overall composition z to check
   * if more than two equilibrium phases exist.
   *
   * <p>
   * This is a post-processing step that should be called after the envelope has been traced (after {@link #run()}). It
   * detects three-phase regions such as:
   * </p>
   * <ul>
   * <li>Vapor-liquid-liquid equilibrium (VLLE) — common in water + hydrocarbon or CO2 systems</li>
   * <li>Systems approaching liquid-liquid boundaries embedded within the VLE region</li>
   * </ul>
   *
   * <p>
   * Results are accessible via {@link #get(String)} with keys {@code "threePhaseT"} and {@code "threePhaseP"}, or via
   * {@link #getThreePhaseRegionT()} and {@link #getThreePhaseRegionP()}.
   * </p>
   *
   * <p>
   * Reference: Cismondi &amp; Michelsen, "Global calculation of phase equilibrium", Fluid Phase Equilibria, 259,
   * 228-234 (2007).
   * </p>
   */
  public void checkStabilityAlongEnvelope() {
    ArrayList<Double> threePhaseTemps = new ArrayList<Double>();
    ArrayList<Double> threePhasePress = new ArrayList<Double>();

    // Sample up to 100 points from each branch to keep computation tractable
    int dewStep = Math.max(1, dewTempArray.length / 50);
    int bubStep = Math.max(1, bubTempArray.length / 50);

    // Check dew curve points
    for (int i = 0; i < dewTempArray.length; i += dewStep) {
      int phases = checkPhaseCount(dewTempArray[i], dewPresArray[i]);
      if (phases > 2) {
        threePhaseTemps.add(dewTempArray[i]);
        threePhasePress.add(dewPresArray[i]);
      }
    }

    // Check bubble curve points
    for (int i = 0; i < bubTempArray.length; i += bubStep) {
      int phases = checkPhaseCount(bubTempArray[i], bubPresArray[i]);
      if (phases > 2) {
        threePhaseTemps.add(bubTempArray[i]);
        threePhasePress.add(bubPresArray[i]);
      }
    }

    threePhaseRegionT = toDoubleArray(threePhaseTemps);
    threePhaseRegionP = toDoubleArray(threePhasePress);
  }

  /**
   * Check how many equilibrium phases exist at a given (T, P) for the system's overall composition. Uses a multi-phase
   * TP flash with stability analysis enabled.
   *
   * @param temperature temperature in Kelvin
   * @param pressure pressure in bara
   * @return number of equilibrium phases (1, 2, or 3+), or -1 if the flash failed
   */
  public int checkPhaseCount(double temperature, double pressure) {
    try {
      SystemInterface testSys = (feedWithAqueousComponents != null ? feedWithAqueousComponents : system).clone();
      testSys.setTemperature(temperature);
      testSys.setPressure(pressure);
      testSys.setMultiPhaseCheck(true);
      ThermodynamicOperations testOps = new ThermodynamicOperations(testSys);
      testOps.TPflashForModel();
      return testSys.getNumberOfPhases();
    } catch (Exception e) {
      return -1;
    }
  }

  /**
   * Get temperatures of envelope points where three or more phases were detected. Requires
   * {@link #checkStabilityAlongEnvelope()} to have been called first.
   *
   * @return array of temperatures (K) at three-phase points, empty if none found
   */
  public double[] getThreePhaseRegionT() {
    return threePhaseRegionT;
  }

  /**
   * Get pressures of envelope points where three or more phases were detected. Requires
   * {@link #checkStabilityAlongEnvelope()} to have been called first.
   *
   * @return array of pressures (bara) at three-phase points, empty if none found
   */
  public double[] getThreePhaseRegionP() {
    return threePhaseRegionP;
  }

  /**
   * Reset K-values on the system using the Wilson correlation at the configured low pressure. Called before the restart
   * pass to ensure fresh initial estimates after a crash.
   *
   * @param beta vapor fraction for the restart
   * @param referenceComponent component selected in the first pass for the temperature fallback
   */
  private void resetKValuesWithWilson(double beta, int referenceComponent) {
    double restartTemp = tempKWilson(beta, lowPres);
    if (Double.isNaN(restartTemp)) {
      restartTemp = system.getPhase(0).getComponent(referenceComponent).getTC() - 20.0;
    }
    for (int ic = 0; ic < system.getPhase(0).getNumberOfComponents(); ic++) {
      double Kwil = system.getPhase(0).getComponent(ic).getPC() / lowPres
          * Math.exp(WILSON_CONST * (1.0 + system.getPhase(0).getComponent(ic).getAcentricFactor())
              * (1.0 - system.getPhase(0).getComponent(ic).getTC() / restartTemp));
      system.getPhase(0).getComponent(ic).setK(Kwil);
      system.getPhase(1).getComponent(ic).setK(Kwil);
    }
  }

  /**
   * Update the cricondentherm and cricondenbar with the state that the system holds.
   *
   * @param temperature temperature of the state in Kelvin
   * @param pressure pressure of the state in bara
   * @return true if the state is the highest temperature so far
   */
  private boolean recordExtrema(double temperature, double pressure) {
    int numberOfComponents = system.getPhase(0).getNumberOfComponents();
    if (pressure > cricondenBar[1]) {
      cricondenBar[0] = temperature;
      cricondenBar[1] = pressure;
      for (int i = 0; i < numberOfComponents; i++) {
        cricondenBarX[i] = system.getPhase(1).getComponent(i).getx();
        cricondenBarY[i] = system.getPhase(0).getComponent(i).getx();
      }
    }
    if (!(temperature > cricondenTherm[0])) {
      return false;
    }
    cricondenTherm[0] = temperature;
    cricondenTherm[1] = pressure;
    for (int i = 0; i < numberOfComponents; i++) {
      cricondenThermX[i] = system.getPhase(1).getComponent(i).getx();
      cricondenThermY[i] = system.getPhase(0).getComponent(i).getx();
    }
    return true;
  }

  /**
   * Converge the cricondentherm and the cricondenbar when they lie between the last two traced points, and store each
   * as a point of the branch. The highest traced point alone is off by up to several tenths of a kelvin or bar,
   * depending on where the points happen to fall.
   *
   * @param solver continuation solver, after the tangent at the last traced point has been computed
   * @param np number of the point that is about to be solved
   * @param lastT temperature of the last traced point in Kelvin
   * @param lastP pressure of the last traced point in bara
   */
  private void refineExtrema(SysNewtonRhapsonPhaseEnvelope solver, int np, double lastT, double lastP) {
    ArrayList<Double> temperatures = isDewPhase ? dewPointTemperatures : bubblePointTemperatures;
    ArrayList<Double> pressures = isDewPhase ? dewPointPressures : bubblePointPressures;
    int last = temperatures.size() - 1;
    // The extremum is stored before the last traced point, which must be the last entry of the branch.
    if (last < 1 || temperatures.get(last) != lastT || pressures.get(last) != lastP) {
      return;
    }
    double firstPosition = Double.NaN;
    for (int coordinate = 0; coordinate < 2; coordinate++) {
      try {
        if (!solver.solveExtremum(np, coordinate == 1)) {
          continue;
        }
      } catch (RuntimeException ex) {
        logger.debug("Envelope extremum not converged near point {}: {}", np, ex.getMessage());
        continue;
      }
      double temperature = system.getTemperature();
      double pressure = system.getPressure();
      // A refined extremum can exceed the pressure limit even when both traced endpoints are below it.
      if (pressure > maxPressure) {
        recordTraceLimit("pressure ceiling " + maxPressure + " bara");
        return;
      }
      PhaseInterface incipient = system.getPhase(1);
      double mass = incipient.getNumberOfMolesInPhase() * incipient.getMolarMass() * 1e3;
      recordExtrema(temperature, pressure);
      // Both extrema can lie between the same two points; keep them in the order of the trace.
      int index = solver.getExtremumPosition() > firstPosition ? last + 1 : last;
      firstPosition = solver.getExtremumPosition();
      temperatures.add(index, temperature);
      pressures.add(index, pressure);
      (isDewPhase ? dewPointEnthalpies : bubblePointEnthalpies).add(index, incipient.getEnthalpy() / mass);
      (isDewPhase ? dewPointDensities : bubblePointDensities).add(index, incipient.getDensity());
      (isDewPhase ? dewPointEntropies : bubblePointEntropies).add(index, incipient.getEntropy() / mass);
    }
  }

  /**
   * Append a point to the branch that is currently being traced.
   *
   * @param temperature temperature in Kelvin
   * @param pressure pressure in bara
   * @param enthalpy mass enthalpy of the incipient phase
   * @param density mass density of the incipient phase
   * @param entropy mass entropy of the incipient phase
   */
  private void addPoint(double temperature, double pressure, double enthalpy, double density, double entropy) {
    if (isDewPhase) {
      dewPointTemperatures.add(temperature);
      dewPointPressures.add(pressure);
      dewPointEnthalpies.add(enthalpy);
      dewPointDensities.add(density);
      dewPointEntropies.add(entropy);
    } else {
      bubblePointTemperatures.add(temperature);
      bubblePointPressures.add(pressure);
      bubblePointEnthalpies.add(enthalpy);
      bubblePointDensities.add(density);
      bubblePointEntropies.add(entropy);
    }
  }

  /**
   * Find a recorded critical point within one continuation step of the given state.
   *
   * @param temperature temperature in Kelvin
   * @param pressure pressure in bara
   * @return the recorded critical point as {T, P}, or null if none is that close
   */
  private double[] findCriticalPoint(double temperature, double pressure) {
    for (double[] known : criticalPoints) {
      if (Math.abs(known[0] - temperature) <= dTmax && Math.abs(known[1] - pressure) <= dPmax) {
        return known;
      }
    }
    return null;
  }

  /**
   * Whether a stored envelope point is a recorded critical point.
   *
   * @param temperature temperature in Kelvin
   * @param pressure pressure in bara
   * @return true if the point is exactly one of the recorded critical points
   */
  private boolean isCriticalPoint(double temperature, double pressure) {
    for (double[] known : criticalPoints) {
      if (known[0] == temperature && known[1] == pressure) {
        return true;
      }
    }
    return false;
  }

  /**
   * Record a critical point and make it the shared end point of the dew and bubble curves. It ends the branch that is
   * currently being traced and, if the trace has passed it, starts the opposite branch. A critical point already found
   * within one continuation step is reused, which makes the two passes of a restarted trace meet in the same point.
   *
   * @param temperature critical temperature in Kelvin
   * @param pressure critical pressure in bara
   * @param passed true if the system holds the first point past the critical point, false if the trace stopped before
   * it
   * @param beyondWeight interpolation weight of the point past the critical point, between 0 and 1
   */
  private void addCriticalPoint(double temperature, double pressure, boolean passed, double beyondWeight) {
    if (!(temperature > 0.0 && pressure > 0.0) || !Double.isFinite(temperature) || !Double.isFinite(pressure)) {
      return;
    }
    if (pressure > maxPressure) {
      recordTraceLimit("pressure ceiling " + maxPressure + " bara");
      return;
    }
    double[] critical = findCriticalPoint(temperature, pressure);
    if (critical == null) {
      CriticalPoint refined = passed ? refineCriticalPoint(temperature, pressure) : null;
      if (refined != null) {
        refinedCriticalPoints.set(criticalPoints.size());
        critical = new double[] {refined.getTemperature(), refined.getPressure()};
      } else {
        critical = new double[] {temperature, pressure};
      }
      criticalPoints.add(critical);
      system.setTC(critical[0]);
      system.setPC(critical[1]);
    }

    // The incipient phase becomes the feed at the critical point and its properties vary smoothly through it, so
    // they are interpolated between the adjoining points. Evaluating the equation of state there would require
    // choosing between volume roots that coincide only at the critical point of a pure fluid.
    ArrayList<Double> densities = isDewPhase ? dewPointDensities : bubblePointDensities;
    ArrayList<Double> enthalpies = isDewPhase ? dewPointEnthalpies : bubblePointEnthalpies;
    ArrayList<Double> entropies = isDewPhase ? dewPointEntropies : bubblePointEntropies;
    int last = densities.size() - 1;
    double density = last < 0 ? Double.NaN : densities.get(last);
    double enthalpy = last < 0 ? Double.NaN : enthalpies.get(last);
    double entropy = last < 0 ? Double.NaN : entropies.get(last);
    if (passed) {
      PhaseInterface beyond = system.getPhase(1);
      double mass = beyond.getNumberOfMolesInPhase() * beyond.getMolarMass() * 1e3;
      if (Double.isFinite(density)) {
        density += beyondWeight * (beyond.getDensity() - density);
        enthalpy += beyondWeight * (beyond.getEnthalpy() / mass - enthalpy);
        entropy += beyondWeight * (beyond.getEntropy() / mass - entropy);
      } else {
        density = beyond.getDensity();
        enthalpy = beyond.getEnthalpy() / mass;
        entropy = beyond.getEntropy() / mass;
      }
    }

    // The critical point is on the envelope and is its highest temperature or pressure when the envelope is narrow.
    int numberOfComponents = system.getPhase(0).getNumberOfComponents();
    if (critical[0] > cricondenTherm[0]) {
      cricondenTherm[0] = critical[0];
      cricondenTherm[1] = critical[1];
      for (int i = 0; i < numberOfComponents; i++) {
        cricondenThermX[i] = system.getPhase(0).getComponent(i).getz();
        cricondenThermY[i] = cricondenThermX[i];
      }
    }
    if (critical[1] > cricondenBar[1]) {
      cricondenBar[0] = critical[0];
      cricondenBar[1] = critical[1];
      for (int i = 0; i < numberOfComponents; i++) {
        cricondenBarX[i] = system.getPhase(0).getComponent(i).getz();
        cricondenBarY[i] = cricondenBarX[i];
      }
    }
    addPoint(critical[0], critical[1], enthalpy, density, entropy);
    if (passed) {
      isDewPhase = !isDewPhase;
      addBranchBreak();
      addPoint(critical[0], critical[1], enthalpy, density, entropy);
    }
  }

  /**
   * Confirms the traced state without changing the continuation state or searching remote density branches.
   *
   * @param temperature interpolated temperature in Kelvin
   * @param pressure interpolated pressure in bara
   * @return a stable fixed-volume solution within one continuation step, or null
   */
  private CriticalPoint refineCriticalPoint(double temperature, double pressure) {
    double molarVolume = 0.5 * (system.getPhase(0).getMolarVolume() + system.getPhase(1).getMolarVolume()) * 1.0e-5;
    try {
      CriticalPoint candidate = new CriticalPointFlash(system).refineNear(temperature, molarVolume);
      if (candidate != null && candidate.isStable() && candidate.getPressure() <= maxPressure
          && Math.abs(candidate.getTemperature() - temperature) <= dTmax
          && Math.abs(candidate.getPressure() - pressure) <= dPmax) {
        return candidate;
      }
    } catch (RuntimeException e) {
      logger.debug("Critical-point refinement unavailable at {} K and {} bara: {}", temperature, pressure,
          e.getMessage());
    }
    return null;
  }

  /**
   * Insert a NaN sentinel into every per-point list so that plotting libraries render the dew and bubble curves as
   * disjoint polylines across branch transitions (primary-to-restart pass and critical-point crossings). Without this
   * break plotters draw a spurious straight line across the two-phase region.
   */
  private void addBranchBreak() {
    dewPointTemperatures.add(Double.NaN);
    dewPointPressures.add(Double.NaN);
    dewPointEnthalpies.add(Double.NaN);
    dewPointDensities.add(Double.NaN);
    dewPointEntropies.add(Double.NaN);
    bubblePointTemperatures.add(Double.NaN);
    bubblePointPressures.add(Double.NaN);
    bubblePointEnthalpies.add(Double.NaN);
    bubblePointDensities.add(Double.NaN);
    bubblePointEntropies.add(Double.NaN);
  }

  /**
   * Convert all ArrayList results to primitive arrays for efficient access via get(), and build the structured
   * per-branch segment list.
   */
  private void buildOutputArrays() {
    dewTempArray = toDoubleArray(dewPointTemperatures);
    dewPresArray = toDoubleArray(dewPointPressures);
    dewEnthalpyArray = toDoubleArray(dewPointEnthalpies);
    dewDensityArray = toDoubleArray(dewPointDensities);
    dewEntropyArray = toDoubleArray(dewPointEntropies);

    bubTempArray = toDoubleArray(bubblePointTemperatures);
    bubPresArray = toDoubleArray(bubblePointPressures);
    bubEnthalpyArray = toDoubleArray(bubblePointEnthalpies);
    bubDensityArray = toDoubleArray(bubblePointDensities);
    bubEntropyArray = toDoubleArray(bubblePointEntropies);

    // Re-break each branch wherever consecutive points jump much further than a single
    // continuation step can travel. The tracer already inserts NaN sentinels at
    // critical-point crossings and restart passes, but a disjoint sub-branch (e.g. a
    // near-critical segment separated from the low-pressure tail) can still leave two far
    // apart points adjacent in the same list; without a break a plotter draws a straight
    // chord across the gap. Inserting NaN here makes get()/getSegments() robust regardless
    // of how the caller renders the curve.
    insertJumpBreaks();

    segments = buildSegments();
  }

  /**
   * Insert NaN break sentinels into both branches wherever consecutive non-NaN points are separated by more than
   * {@link #JUMP_BREAK_FACTOR} times the maximum continuation step. This guarantees that disjoint sub-branches are
   * rendered as separate polylines even when the tracer stored them adjacently in the same list.
   */
  private void insertJumpBreaks() {
    double dTbreak = JUMP_BREAK_FACTOR * dTmax;
    double dPbreak = JUMP_BREAK_FACTOR * dPmax;

    double[][] dew = insertJumpBreaks(dTbreak, dPbreak, dewTempArray, dewPresArray, dewEnthalpyArray, dewDensityArray,
        dewEntropyArray);
    dewTempArray = dew[0];
    dewPresArray = dew[1];
    dewEnthalpyArray = dew[2];
    dewDensityArray = dew[3];
    dewEntropyArray = dew[4];

    double[][] bub = insertJumpBreaks(dTbreak, dPbreak, bubTempArray, bubPresArray, bubEnthalpyArray, bubDensityArray,
        bubEntropyArray);
    bubTempArray = bub[0];
    bubPresArray = bub[1];
    bubEnthalpyArray = bub[2];
    bubDensityArray = bub[3];
    bubEntropyArray = bub[4];
  }

  /**
   * Copy a single branch's parallel arrays, inserting a NaN sentinel into every array at the same index wherever the
   * temperature or pressure step between two consecutive non-NaN points exceeds the supplied thresholds. A step to or
   * from a critical point is never a discontinuity: the point is interpolated between its neighbours, which can lie far
   * apart in pressure where the envelope is steep.
   *
   * @param dTbreak temperature jump (K) above which a break is inserted
   * @param dPbreak pressure jump (bara) above which a break is inserted
   * @param T temperatures (may already contain NaN sentinels)
   * @param P pressures, same length as T
   * @param H mass enthalpies, same length as T
   * @param D mass densities, same length as T
   * @param S mass entropies, same length as T
   * @return five new arrays {T, P, H, D, S} with NaN breaks inserted at large discontinuities
   */
  private double[][] insertJumpBreaks(double dTbreak, double dPbreak, double[] T, double[] P, double[] H, double[] D,
      double[] S) {
    int n = T.length;
    ArrayList<Double> oT = new ArrayList<Double>(n);
    ArrayList<Double> oP = new ArrayList<Double>(n);
    ArrayList<Double> oH = new ArrayList<Double>(n);
    ArrayList<Double> oD = new ArrayList<Double>(n);
    ArrayList<Double> oS = new ArrayList<Double>(n);
    for (int i = 0; i < n; i++) {
      if (i > 0 && !Double.isNaN(T[i]) && !Double.isNaN(T[i - 1])
          && (Math.abs(T[i] - T[i - 1]) > dTbreak || Math.abs(P[i] - P[i - 1]) > dPbreak)
          && !isCriticalPoint(T[i], P[i]) && !isCriticalPoint(T[i - 1], P[i - 1])) {
        oT.add(Double.NaN);
        oP.add(Double.NaN);
        oH.add(Double.NaN);
        oD.add(Double.NaN);
        oS.add(Double.NaN);
      }
      oT.add(T[i]);
      oP.add(P[i]);
      oH.add(H[i]);
      oD.add(D[i]);
      oS.add(S[i]);
    }
    return new double[][] {toDoubleArray(oT), toDoubleArray(oP), toDoubleArray(oH), toDoubleArray(oD),
        toDoubleArray(oS)};
  }

  /**
   * Split the NaN-delimited per-point arrays into contiguous branch segments.
   *
   * @return unmodifiable list of dew and bubble segments in the order they were traced
   */
  private List<EnvelopeSegment> buildSegments() {
    ArrayList<EnvelopeSegment> out = new ArrayList<EnvelopeSegment>();
    extractSegmentsInto(out, EnvelopeSegment.PhaseType.DEW, dewTempArray, dewPresArray, dewEnthalpyArray,
        dewDensityArray, dewEntropyArray);
    extractSegmentsInto(out, EnvelopeSegment.PhaseType.BUBBLE, bubTempArray, bubPresArray, bubEnthalpyArray,
        bubDensityArray, bubEntropyArray);
    return Collections.unmodifiableList(out);
  }

  /**
   * Append every contiguous non-NaN run of a flat branch array as a segment.
   *
   * @param out list to append to
   * @param type phase type for the segments being extracted
   * @param T temperatures (possibly containing NaN break sentinels)
   * @param P pressures, same length as T
   * @param H mass enthalpies, same length as T
   * @param D mass densities, same length as T
   * @param S mass entropies, same length as T
   */
  private static void extractSegmentsInto(ArrayList<EnvelopeSegment> out, EnvelopeSegment.PhaseType type, double[] T,
      double[] P, double[] H, double[] D, double[] S) {
    int i = 0;
    int n = T.length;
    while (i < n) {
      // skip leading NaN sentinels
      while (i < n && Double.isNaN(T[i])) {
        i++;
      }
      int start = i;
      while (i < n && !Double.isNaN(T[i])) {
        i++;
      }
      int len = i - start;
      if (len <= 0) {
        continue;
      }
      double[] segT = new double[len];
      double[] segP = new double[len];
      double[] segH = new double[len];
      double[] segD = new double[len];
      double[] segS = new double[len];
      System.arraycopy(T, start, segT, 0, len);
      System.arraycopy(P, start, segP, 0, len);
      System.arraycopy(H, start, segH, 0, len);
      System.arraycopy(D, start, segD, 0, len);
      System.arraycopy(S, start, segS, 0, len);
      out.add(new EnvelopeSegment(type, segT, segP, segH, segD, segS));
    }
  }

  /**
   * Convert an ArrayList of Double to a primitive double array.
   *
   * @param list the list to convert
   * @return primitive double array
   */
  private double[] toDoubleArray(ArrayList<Double> list) {
    double[] result = new double[list.size()];
    for (int i = 0; i < list.size(); i++) {
      result[i] = list.get(i).doubleValue();
    }
    return result;
  }

  /**
   * Estimate the initial temperature using the Wilson correlation.
   *
   * <p>
   * Iteratively solves for the temperature at which the Wilson K-value correlation satisfies the Rachford-Rice equation
   * for the given phase fraction and pressure.
   * </p>
   *
   * @param beta overall vapor fraction
   * @param P pressure in bara
   * @return estimated temperature in Kelvin
   */
  private double tempKWilson(double beta, double P) {
    int numberOfComponents = system.getPhase(0).getNumberOfComponents();
    int lc = 0;
    int hc = 0;
    double min = 1e10;
    double max = 0;

    for (int i = 0; i < numberOfComponents; i++) {
      if (system.getPhase(0).getComponent(i).getTC() > max) {
        max = system.getPhase(0).getComponent(i).getTC();
        hc = i;
      }
      if (system.getPhase(0).getComponent(i).getTC() < min) {
        min = system.getPhase(0).getComponent(i).getTC();
        lc = i;
      }
    }

    double initTc;
    double initPc;
    double initAc;
    if (beta <= 0.5) {
      initTc = system.getPhase(0).getComponent(lc).getTC();
      initPc = system.getPhase(0).getComponent(lc).getPC();
      initAc = system.getPhase(0).getComponent(lc).getAcentricFactor();
    } else {
      initTc = system.getPhase(0).getComponent(hc).getTC();
      initPc = system.getPhase(0).getComponent(hc).getPC();
      initAc = system.getPhase(0).getComponent(hc).getAcentricFactor();
    }

    double lnPratio = Math.log(P / initPc);
    double Tstart = initTc * WILSON_CONST * (1 + initAc) / (WILSON_CONST * (1 + initAc) - lnPratio);
    double Tstartold = 0;

    try {
      double[] Kwil = new double[numberOfComponents];
      for (int i = 0; i < MAX_WILSON_ITERATIONS; i++) {
        double initT = 0;
        double dinitT = 0;
        for (int j = 0; j < numberOfComponents; j++) {
          Kwil[j] = system.getPhase(0).getComponent(j).getPC() / P
              * Math.exp(WILSON_CONST * (1.0 + system.getPhase(0).getComponent(j).getAcentricFactor())
                  * (1.0 - system.getPhase(0).getComponent(j).getTC() / Tstart));
        }

        for (int j = 0; j < numberOfComponents; j++) {
          if (beta < 0.5) {
            initT += system.getPhase(0).getComponent(j).getz() * Kwil[j];
            dinitT += system.getPhase(0).getComponent(j).getz() * Kwil[j] * WILSON_CONST
                * (1 + system.getPhase(0).getComponent(j).getAcentricFactor())
                * system.getPhase(0).getComponent(j).getTC() / (Tstart * Tstart);
          } else {
            initT += system.getPhase(0).getComponent(j).getz() / Kwil[j];
            dinitT -= system.getPhase(0).getComponent(j).getz() / Kwil[j] * WILSON_CONST
                * (1 + system.getPhase(0).getComponent(j).getAcentricFactor())
                * system.getPhase(0).getComponent(j).getTC() / (Tstart * Tstart);
          }
        }

        initT -= 1.0;
        if (Math.abs(initT / dinitT) > 0.1 * Tstart) {
          Tstart -= 0.001 * initT / dinitT;
        } else {
          Tstart -= initT / dinitT;
        }
        if (Math.abs(Tstart - Tstartold) < 1e-5) {
          return Tstart;
        }
        Tstartold = Tstart;
      }
    } catch (Exception ex) {
      lnPratio = Math.log(P / initPc);
      Tstart = initTc * WILSON_CONST * (1 + initAc) / (WILSON_CONST * (1 + initAc) - lnPratio);
    }

    if (Double.isNaN(Tstart) || Double.isInfinite(Tstart)) {
      lnPratio = Math.log(P / initPc);
      Tstart = initTc * WILSON_CONST * (1 + initAc) / (WILSON_CONST * (1 + initAc) - lnPratio);
    }
    return Tstart;
  }

  // ==================== Configuration setters ====================

  /**
   * Set the maximum pressure limit for the phase envelope.
   *
   * @param maxPressure maximum pressure in bara
   */
  public void setMaxPressure(double maxPressure) {
    this.maxPressure = maxPressure;
  }

  /**
   * Set the minimum pressure limit for the phase envelope.
   *
   * @param minPressure minimum pressure in bara
   */
  public void setMinPressure(double minPressure) {
    this.minPressure = minPressure;
  }

  /**
   * Sets the temperature where a bubble line that rises towards low temperature is cut in a fluid with hydrogen, helium
   * or neon. It has no effect on a line that falls, so envelopes of cold gases are traced to the end, or on fluids
   * without these gases, where a rising line is followed to the pressure limit.
   *
   * @param temperature temperature in K, 100 K by default
   */
  public void setMinOpenLineTemperature(double temperature) {
    this.minOpenLineTemperature = temperature;
  }

  /**
   * Set the maximum temperature step per iteration.
   *
   * @param dTmax max temperature change in K per step
   */
  public void setDTmax(double dTmax) {
    this.dTmax = dTmax;
  }

  /**
   * Set the maximum pressure step per iteration.
   *
   * @param dPmax max pressure change in bar per step
   */
  public void setDPmax(double dPmax) {
    this.dPmax = dPmax;
  }

  // ==================== Result getters ====================

  /**
   * Get the dew point temperatures in Kelvin.
   *
   * @return array of dew point temperatures
   */
  public double[] getDewPointTemperatures() {
    return dewTempArray;
  }

  /**
   * Get the dew point pressures in bara.
   *
   * @return array of dew point pressures
   */
  public double[] getDewPointPressures() {
    return dewPresArray;
  }

  /**
   * Get the bubble point temperatures in Kelvin.
   *
   * @return array of bubble point temperatures
   */
  public double[] getBubblePointTemperatures() {
    return bubTempArray;
  }

  /**
   * Get the bubble point pressures in bara.
   *
   * @return array of bubble point pressures
   */
  public double[] getBubblePointPressures() {
    return bubPresArray;
  }

  /**
   * Get the cricondentherm values.
   *
   * @return array [T(K), P(bara), 0] at max temperature on envelope
   */
  public double[] getCricondenTherm() {
    return cricondenTherm;
  }

  /**
   * Get the cricondenbar values.
   *
   * @return array [T(K), P(bara), 0] at max pressure on envelope
   */
  public double[] getCricondenBar() {
    return cricondenBar;
  }

  /**
   * Get the critical point temperature.
   *
   * @return critical temperature in Kelvin
   */
  public double getCriticalTemperature() {
    return stoppedAtDewTurn ? Double.NaN : system.getTC();
  }

  /**
   * Get the critical point pressure.
   *
   * @return critical pressure in bara
   */
  public double getCriticalPressure() {
    return stoppedAtDewTurn ? Double.NaN : system.getPC();
  }

  // ==================== OperationInterface implementation ====================

  /** {@inheritDoc} */
  @Override
  public void displayResult() {
    // No GUI display - use get() methods to retrieve data
  }

  /** {@inheritDoc} */
  @Override
  public double[][] getPoints(int i) {
    return new double[][] {dewTempArray, dewPresArray, bubTempArray, bubPresArray};
  }

  /**
   * Return the envelope as a list of contiguous branch segments.
   *
   * <p>
   * Preferred over the flat {@link #get(String)} arrays for plotting, machine-readable export, and any code that needs
   * to reason about individual dew / bubble branches. Each segment is a polyline with uniform phase type (dew or
   * bubble) and never contains NaN.
   * </p>
   *
   * <p>
   * The flat arrays returned by {@code get("dewT")}, {@code get("dewP")}, etc. remain available for backward
   * compatibility and use NaN sentinels as branch-break markers.
   * </p>
   *
   * @return unmodifiable list of segments (possibly empty if the envelope trace produced no points)
   */
  public List<EnvelopeSegment> getSegments() {
    return segments;
  }

  /** {@inheritDoc} */
  @Override
  public double[] get(String name) {
    if (name.equals("dewT")) {
      return dewTempArray;
    }
    if (name.equals("dewP")) {
      return dewPresArray;
    }
    if (name.equals("bubT")) {
      return bubTempArray;
    }
    if (name.equals("bubP")) {
      return bubPresArray;
    }
    if (name.equals("dewH")) {
      return dewEnthalpyArray;
    }
    if (name.equals("dewDens")) {
      return dewDensityArray;
    }
    if (name.equals("dewS")) {
      return dewEntropyArray;
    }
    if (name.equals("bubH")) {
      return bubEnthalpyArray;
    }
    if (name.equals("bubDens")) {
      return bubDensityArray;
    }
    if (name.equals("bubS")) {
      return bubEntropyArray;
    }
    if (name.equals("aqueousDewT")) {
      return aqueousDewTemperatures;
    }
    if (name.equals("aqueousDewP")) {
      return aqueousDewPressures;
    }
    if (name.equals("cricondentherm")) {
      return cricondenTherm;
    }
    if (name.equals("cricondenthermX")) {
      return cricondenThermX;
    }
    if (name.equals("cricondenthermY")) {
      return cricondenThermY;
    }
    if (name.equals("cricondenbar")) {
      return cricondenBar;
    }
    if (name.equals("cricondenbarX")) {
      return cricondenBarX;
    }
    if (name.equals("cricondenbarY")) {
      return cricondenBarY;
    }
    if (name.equals("dewT2") || name.equals("dewP2") || name.equals("bubT2") || name.equals("bubP2")) {
      // Return null to match legacy PTphaseEnvelope behavior when no second pass exists.
      // The Michelsen method merges all points into dewT/dewP/bubT/bubP, so separate
      // "pass 2" arrays are not applicable. Returning null ensures downstream consumers
      // (e.g., NeqSimAPI's SPhaseopt.calculate_cricondenbar) correctly fall back to dewP.
      return null;
    }
    if (name.equals("criticalPoint1")) {
      if (!criticalPoints.isEmpty()) {
        return criticalPoints.get(0);
      }
      return new double[] {getCriticalTemperature(), getCriticalPressure()};
    }
    if (name.equals("criticalPoint2")) {
      if (criticalPoints.size() >= 2) {
        return criticalPoints.get(1);
      }
      return new double[] {0, 0};
    }
    if (name.equals("criticalPoint3")) {
      if (criticalPoints.size() >= 3) {
        return criticalPoints.get(2);
      }
      return new double[] {0, 0};
    }
    // Quality line keys: qualityT_X, qualityP_X, qualityVolFrac_X, qualityMassFrac_X
    if (name.startsWith("quality")) {
      return qualityLineData.get(name);
    }
    // Three-phase stability analysis results
    if (name.equals("threePhaseT")) {
      return threePhaseRegionT;
    }
    if (name.equals("threePhaseP")) {
      return threePhaseRegionP;
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public String[][] getResultTable() {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }
}

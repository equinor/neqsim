package neqsim.process.util.report;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.component.ComponentNameResolver;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Immutable component mass-flow snapshot over the external boundary of a process.
 *
 * <p>
 * Read a solved, stationary process with {@link #forProcess(ProcessSystem, String)}. Discovery uses the equipment's
 * declared inlet and outlet streams and their object identities. Internal recycles and stream wrappers are not external
 * feeds or products. Distinct streams with equal names or equal fluid states remain distinct. Equipment without
 * declared material ports is listed for the caller to review; use {@link #forBoundary(List, List, String)} when
 * selecting a different boundary or covering equipment without that port contract.
 * </p>
 *
 * <p>
 * Every stream total and every active phase amount is read independently. For a NeqSim process stream, a component's
 * mole inventory is its rate in mol/s, so the component rate in kg/h is {@code n * molarMass * 3600}. The phase rate
 * uses that phase's {@code getNumberOfMolesInPhase()}, not the overall inventory. The signed closure error is the inlet
 * sum minus the outlet sum. These are unit conversion and conservation identities; no fitted partition model or
 * balancing outlet is introduced. A stream's phase closure error separately exposes disagreement between its overall
 * and phase inventories.
 * </p>
 *
 * <p>
 * The report does not flash, initialise, run, mutate, or retain references to the process. Call it after convergence
 * and without concurrent process mutation. It reports the current state and cannot certify convergence, reaction
 * stoichiometry, transient accumulation, equilibrium accuracy, or the completeness of a custom port implementation. The
 * component must exist in the thermodynamic fluid to carry material; an unmodelled passive tracer is not added by this
 * reporting API. An absent component is explicitly marked and contributes zero.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class ComponentFateReport implements Serializable {
  private static final long serialVersionUID = 1000L;

  /** Component name after standard database alias resolution. */
  private final String componentName;
  /** Independent external feed rows. */
  private final List<StreamResult> feeds;
  /** Independent external product rows. */
  private final List<StreamResult> products;
  /** Equipment whose material connectivity requires caller review. */
  private final List<String> unitsWithoutDeclaredStreams;
  /** Registered streams unrelated to material equipment in this boundary. */
  private final List<String> unconnectedStreams;
  /** Sum of external component inflows in kg/h. */
  private final double totalInletKgPerHour;
  /** Sum of external component outflows in kg/h. */
  private final double totalOutletKgPerHour;
  /** Whether any sampled boundary fluid actually contains the requested component. */
  private final boolean componentPresent;

  /**
   * Captures the complete result without retaining a mutable simulation object.
   *
   * @param boundary validated process boundary
   * @param component requested component name
   */
  private ComponentFateReport(ProcessStreamBoundary boundary, String component) {
    if (component == null || component.trim().isEmpty()) {
      throw new IllegalArgumentException("Component name must not be blank");
    }
    componentName = ComponentNameResolver.resolve(component.trim());
    List<Sample> inletSamples = sample(boundary.getFeeds(), componentName);
    List<Sample> outletSamples = sample(boundary.getProducts(), componentName);
    totalInletKgPerHour = sum(inletSamples);
    totalOutletKgPerHour = sum(outletSamples);
    feeds = rows(inletSamples, "feed", totalInletKgPerHour);
    products = rows(outletSamples, "product", totalInletKgPerHour);
    unitsWithoutDeclaredStreams = Collections
        .unmodifiableList(new ArrayList<String>(boundary.getUnitsWithoutDeclaredStreams()));
    unconnectedStreams = Collections.unmodifiableList(new ArrayList<String>(boundary.getUnconnectedStreams()));
    componentPresent = containsComponent(inletSamples) || containsComponent(outletSamples);
  }

  /**
   * Captures one component over the automatically discovered process boundary.
   *
   * @param process solved process with declared material ports
   * @param componentName thermodynamic component name or standard database alias
   * @return immutable report in kg/h
   * @throws IllegalArgumentException if inputs, topology, fluid state, or sampled rates are invalid
   */
  public static ComponentFateReport forProcess(ProcessSystem process, String componentName) {
    return new ComponentFateReport(ProcessStreamBoundary.discover(process), componentName);
  }

  /**
   * Captures an explicitly selected boundary without automatically adding any streams.
   *
   * @param feeds external feeds, which may be empty
   * @param products external products, which may be empty
   * @param componentName thermodynamic component name or standard database alias
   * @return immutable report in kg/h
   * @throws IllegalArgumentException if streams repeat, are invalid, or contain unusable flow values
   */
  public static ComponentFateReport forBoundary(List<? extends StreamInterface> feeds,
      List<? extends StreamInterface> products, String componentName) {
    return new ComponentFateReport(ProcessStreamBoundary.explicit(feeds, products), componentName);
  }

  /** @return resolved component name */
  public String getComponentName() {
    return componentName;
  }

  /** @return immutable feed rows in topology encounter order */
  public List<StreamResult> getFeeds() {
    return feeds;
  }

  /** @return immutable product rows in topology encounter order */
  public List<StreamResult> getProducts() {
    return products;
  }

  /** @return units with neither declared inlets nor declared outlets, including non-material controllers */
  public List<String> getUnitsWithoutDeclaredStreams() {
    return unitsWithoutDeclaredStreams;
  }

  /** @return registered streams not connected to material equipment and excluded from both totals */
  public List<String> getUnconnectedStreams() {
    return unconnectedStreams;
  }

  /** @return independently summed component inflow in kg/h */
  public double getTotalInletKgPerHour() {
    return totalInletKgPerHour;
  }

  /** @return independently summed component outflow in kg/h */
  public double getTotalOutletKgPerHour() {
    return totalOutletKgPerHour;
  }

  /** @return inlet minus outlet component flow in kg/h; a loss is positive */
  public double getClosureErrorKgPerHour() {
    return totalInletKgPerHour - totalOutletKgPerHour;
  }

  /** @return signed closure error as a percentage of total inlet, or null when the inlet is zero */
  public Double getClosureErrorPercent() {
    return percentOfInlet(getClosureErrorKgPerHour(), totalInletKgPerHour);
  }

  /** @return signed residual divided by the larger boundary total; zero when both totals are zero */
  public double getRelativeClosureError() {
    double scale = Math.max(totalInletKgPerHour, totalOutletKgPerHour);
    return scale == 0.0 ? 0.0 : getClosureErrorKgPerHour() / scale;
  }

  /** @return true when at least one boundary fluid contains the component, including an explicit zero amount */
  public boolean isComponentPresent() {
    return componentPresent;
  }

  /**
   * Checks only numerical boundary closure with caller-supplied tolerances.
   *
   * <p>
   * The accepted absolute error is {@code absoluteTolerance + relativeTolerance * max(inlet, outlet)}. This does not
   * validate topology coverage, phase-inventory consistency, recycle convergence, or reaction/accumulation terms.
   * </p>
   *
   * @param absoluteToleranceKgPerHour nonnegative finite absolute tolerance in kg/h
   * @param relativeTolerance nonnegative finite relative tolerance as a fraction
   * @return true when the absolute closure error is within the combined tolerance
   * @throws IllegalArgumentException if a tolerance is negative or non-finite
   */
  public boolean isWithinTolerance(double absoluteToleranceKgPerHour, double relativeTolerance) {
    requireRate(absoluteToleranceKgPerHour, "absolute tolerance");
    requireRate(relativeTolerance, "relative tolerance");
    double scale = Math.max(totalInletKgPerHour, totalOutletKgPerHour);
    return Math.abs(getClosureErrorKgPerHour()) <= absoluteToleranceKgPerHour + relativeTolerance * scale;
  }

  /**
   * Serializes the snapshot without rounding trace values or omitting undefined percentages.
   *
   * @return JSON containing the immutable stream and phase records
   */
  public String toJson() {
    Gson gson = new GsonBuilder().serializeNulls().setPrettyPrinting().create();
    JsonObject result = gson.toJsonTree(this).getAsJsonObject();
    result.addProperty("closureErrorKgPerHour", getClosureErrorKgPerHour());
    result.addProperty("relativeClosureError", getRelativeClosureError());
    result.addProperty("closureErrorPercent", getClosureErrorPercent());
    return gson.toJson(result);
  }

  /** One independently sampled boundary stream, with a report-local identity separate from its label. */
  public static final class StreamResult implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String boundaryId;
    private final String streamName;
    private final boolean componentPresent;
    private final double massFlowKgPerHour;
    private final Double percentOfInlet;
    private final List<PhaseResult> phases;
    private final double phaseClosureErrorKgPerHour;

    /**
     * Finalizes a stream sample after the independent feed sum is known.
     *
     * @param id report-local stream identity
     * @param sample sampled stream values
     * @param inlet independent inlet total in kg/h
     */
    private StreamResult(String id, Sample sample, double inlet) {
      boundaryId = id;
      streamName = sample.name;
      componentPresent = sample.present;
      massFlowKgPerHour = sample.mass;
      percentOfInlet = percentOfInlet(sample.mass, inlet);
      phases = Collections.unmodifiableList(new ArrayList<PhaseResult>(sample.phases));
      double phaseSum = 0.0;
      for (PhaseResult phase : phases) {
        phaseSum += phase.massFlowKgPerHour;
      }
      requireRate(phaseSum, "phase sum for '" + streamName + "'");
      phaseClosureErrorKgPerHour = massFlowKgPerHour - phaseSum;
    }

    /** @return unique identity within this report, such as feed-1 or product-2 */
    public String getBoundaryId() {
      return boundaryId;
    }

    /** @return captured stream name, which need not be unique */
    public String getStreamName() {
      return streamName;
    }

    /** @return whether the stream's component slate contains the component */
    public boolean isComponentPresent() {
      return componentPresent;
    }

    /** @return component mass flow in kg/h from the stream's overall inventory */
    public double getMassFlowKgPerHour() {
      return massFlowKgPerHour;
    }

    /** @return share of total inlet in percent, or null when the denominator is zero or the ratio overflows */
    public Double getPercentOfInlet() {
      return percentOfInlet;
    }

    /** @return immutable active-phase rows; repeated phase types remain separate by index */
    public List<PhaseResult> getPhases() {
      return phases;
    }

    /** @return overall component flow minus independently summed phase flow in kg/h */
    public double getPhaseClosureErrorKgPerHour() {
      return phaseClosureErrorKgPerHour;
    }
  }

  /** One active phase, identified by both its index and physical type. */
  public static final class PhaseResult implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final int phaseIndex;
    private final String phaseType;
    private final double massFlowKgPerHour;

    /**
     * Captures one phase rate.
     *
     * @param index phase index in the sampled fluid
     * @param type phase type name
     * @param mass component mass flow in kg/h
     */
    private PhaseResult(int index, String type, double mass) {
      phaseIndex = index;
      phaseType = type;
      massFlowKgPerHour = mass;
    }

    /** @return phase index in the captured fluid */
    public int getPhaseIndex() {
      return phaseIndex;
    }

    /** @return physical phase type, for example gas, oil, or aqueous */
    public String getPhaseType() {
      return phaseType;
    }

    /** @return independently sampled phase component flow in kg/h */
    public double getMassFlowKgPerHour() {
      return massFlowKgPerHour;
    }
  }

  /**
   * Reads each boundary stream once without initializing or changing its fluid.
   *
   * @param streams boundary streams
   * @param component component name
   * @return independent samples
   * @throws IllegalArgumentException if a fluid is absent or a sampled flow is unusable
   */
  private static List<Sample> sample(List<StreamInterface> streams, String component) {
    List<Sample> result = new ArrayList<Sample>();
    for (StreamInterface stream : streams) {
      SystemInterface fluid = stream.getFluid();
      if (fluid == null || fluid.getNumberOfPhases() == 0) {
        throw new IllegalArgumentException("Stream '" + stream.getName() + "' has no initialized fluid phases");
      }
      boolean present = fluid.hasComponent(component);
      double mass = present ? massFlow(fluid.getComponent(component), false) : 0.0;
      requireRate(mass, "component flow in '" + stream.getName() + "'");
      List<PhaseResult> phases = new ArrayList<PhaseResult>();
      for (int phaseIndex = 0; phaseIndex < fluid.getNumberOfPhases(); phaseIndex++) {
        PhaseInterface phase = fluid.getPhase(phaseIndex);
        double phaseMass = phase.hasComponent(component) ? massFlow(phase.getComponent(component), true) : 0.0;
        requireRate(phaseMass, "phase component flow in '" + stream.getName() + "'");
        phases.add(new PhaseResult(phaseIndex, phase.getPhaseTypeName(), phaseMass));
      }
      result.add(new Sample(stream.getName(), present, mass, phases));
    }
    return result;
  }

  /**
   * Converts the sampled mole rate to kg/h without deriving one phase by difference.
   *
   * @param component molecular component
   * @param inPhase true for the phase inventory, false for the overall inventory
   * @return mass rate in kg/h
   */
  private static double massFlow(ComponentInterface component, boolean inPhase) {
    double moles = inPhase ? component.getNumberOfMolesInPhase() : component.getNumberOfmoles();
    return moles * component.getMolarMass() * 3600.0;
  }

  /**
   * Adds independently sampled nonnegative rates and rejects overflow.
   *
   * @param samples one side of the process boundary
   * @return total component rate in kg/h
   */
  private static double sum(List<Sample> samples) {
    double result = 0.0;
    for (Sample sample : samples) {
      result += sample.mass;
    }
    requireRate(result, "boundary total");
    return result;
  }

  /**
   * Creates immutable rows once their shared inlet denominator is available.
   *
   * @param samples independently captured values
   * @param direction stable identity prefix
   * @param inlet inlet total in kg/h
   * @return immutable report rows
   */
  private static List<StreamResult> rows(List<Sample> samples, String direction, double inlet) {
    List<StreamResult> result = new ArrayList<StreamResult>();
    for (int index = 0; index < samples.size(); index++) {
      result.add(new StreamResult(direction + "-" + (index + 1), samples.get(index), inlet));
    }
    return Collections.unmodifiableList(result);
  }

  /**
   * Checks whether the component exists in any sampled fluid, independently of its rate.
   *
   * @param samples sampled streams
   * @return true when a component slate contains the requested name
   */
  private static boolean containsComponent(List<Sample> samples) {
    for (Sample sample : samples) {
      if (sample.present) {
        return true;
      }
    }
    return false;
  }

  /**
   * Computes a percentage only when an inlet basis exists.
   *
   * @param mass signed or unsigned component rate in kg/h
   * @param inlet total inlet rate in kg/h
   * @return percentage, or null for a zero inlet or a nonrepresentable ratio
   */
  private static Double percentOfInlet(double mass, double inlet) {
    if (inlet == 0.0) {
      return null;
    }
    double result = mass / inlet * 100.0;
    return Double.isFinite(result) ? Double.valueOf(result) : null;
  }

  /**
   * Rejects unusable flow data without clipping or silently converting it to zero.
   *
   * @param value sampled flow or tolerance
   * @param description diagnostic context
   * @throws IllegalArgumentException if the value is negative or non-finite
   */
  private static void requireRate(double value, String description) {
    if (!Double.isFinite(value) || value < 0.0) {
      throw new IllegalArgumentException(description + " must be finite and nonnegative: " + value);
    }
  }

  /** Temporary sample used only while constructing an immutable report. */
  private static final class Sample {
    private final String name;
    private final boolean present;
    private final double mass;
    private final List<PhaseResult> phases;

    /**
     * Creates one independently read stream sample.
     *
     * @param name stream label
     * @param present whether the component is in the slate
     * @param mass total component rate in kg/h
     * @param phases independent phase component rates
     */
    private Sample(String name, boolean present, double mass, List<PhaseResult> phases) {
      this.name = name;
      this.present = present;
      this.mass = mass;
      this.phases = phases;
    }
  }
}

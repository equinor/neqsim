package neqsim.thermo.tracer;

import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Immutable extensive amounts of passive, nonvolatile aqueous tracers on a fluid's material basis.
 *
 * <p>
 * The amounts are kilograms for a fluid inventory. A process stream interprets the same material basis as kilograms per
 * second, just as its thermodynamic mole inventory is molar flow. Tracers do not enter the EOS component list, fluid
 * mass, equilibrium calculation or physical-property model. Sources identify original measurements or assumptions;
 * transport combines those finite source sets instead of appending an unbounded iteration history.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class AqueousTracerState implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Shared immutable state containing no tracer identities. */
  private static final AqueousTracerState EMPTY = new AqueousTracerState(Collections.<String, Amount>emptyMap());

  /** Immutable tracer amounts keyed by their exact identities. */
  private final Map<String, Amount> tracers;

  /**
   * Takes an immutable copy of complete tracer records.
   *
   * @param values extensive tracer amounts and source references
   */
  private AqueousTracerState(Map<String, Amount> values) {
    tracers = Collections.unmodifiableMap(new LinkedHashMap<String, Amount>(values));
  }

  /**
   * Returns a shared empty immutable state without allocating on the ordinary no-tracer path.
   *
   * @return state containing no tracer identities
   */
  public static AqueousTracerState empty() {
    return EMPTY;
  }

  /**
   * Returns whether no tracer identity has been supplied.
   *
   * @return true for an absent tracer inventory
   */
  public boolean isEmpty() {
    return tracers.isEmpty();
  }

  /**
   * Returns whether any tracer has strictly positive mass, without a trace-size cutoff.
   *
   * @return true for any positive tracer amount
   */
  public boolean hasPositiveMass() {
    for (Amount amount : tracers.values()) {
      if (amount.massKg > 0.0) {
        return true;
      }
    }
    return false;
  }

  /**
   * Returns immutable named amounts; an explicitly zero entry remains distinguishable from absence.
   *
   * @return immutable insertion-ordered identity map
   */
  public Map<String, Amount> getTracers() {
    return tracers;
  }

  /**
   * Reads one extensive amount without manufacturing an unknown tracer identity.
   *
   * @param name exact nonblank tracer name
   * @return mass in kg on the fluid basis, or zero when absent
   */
  public double getMassKg(String name) {
    Amount amount = tracers.get(requireText(name, "tracer name"));
    return amount == null ? 0.0 : amount.massKg;
  }

  /**
   * Replaces one identity's amount and its original provenance.
   *
   * @param name nonblank tracer identity, independent of EOS component names
   * @param massKg nonnegative finite extensive mass in kg on the fluid basis
   * @param source nonblank measurement or explicit project-assumption reference
   * @return new immutable state
   */
  public AqueousTracerState with(String name, double massKg, String source) {
    String identity = requireText(name, "tracer name");
    requireNonnegative(massKg, "tracer mass");
    Set<String> sources = new LinkedHashSet<String>();
    sources.add(requireText(source, "tracer source"));
    Map<String, Amount> result = new LinkedHashMap<String, Amount>(tracers);
    result.put(identity, new Amount(massKg, sources));
    return new AqueousTracerState(result);
  }

  /**
   * Removes an explicitly selected tracer identity.
   *
   * @param name exact nonblank tracer name
   * @return new state, or this state when the identity was already absent
   */
  public AqueousTracerState without(String name) {
    String identity = requireText(name, "tracer name");
    if (!tracers.containsKey(identity)) {
      return this;
    }
    Map<String, Amount> result = new LinkedHashMap<String, Amount>(tracers);
    result.remove(identity);
    return result.isEmpty() ? EMPTY : new AqueousTracerState(result);
  }

  /**
   * Scales every tracer with the same transported material fraction.
   *
   * @param factor nonnegative finite material fraction or flow-scale ratio
   * @return independently owned immutable amounts; zero identities are retained
   */
  public AqueousTracerState scaled(double factor) {
    requireNonnegative(factor, "tracer scaling factor");
    if (factor == 1.0 || isEmpty()) {
      return this;
    }
    Map<String, Amount> result = new LinkedHashMap<String, Amount>();
    for (Map.Entry<String, Amount> entry : tracers.entrySet()) {
      Amount value = entry.getValue();
      double mass = value.massKg * factor;
      requireNonnegative(mass, "scaled tracer mass");
      result.put(entry.getKey(), new Amount(mass, value.sources));
    }
    return new AqueousTracerState(result);
  }

  /**
   * Scales a material inventory while retaining explicit zero tracer identities at zero flow.
   *
   * @param previous previous total molar inventory
   * @param current current total molar inventory
   * @return tracer amounts on the current flow/inventory basis
   */
  public AqueousTracerState rescaled(double previous, double current) {
    requireNonnegative(previous, "previous material inventory");
    requireNonnegative(current, "current material inventory");
    if (isEmpty() || previous == current) {
      return this;
    }
    if (previous == 0.0) {
      if (hasPositiveMass()) {
        throw new IllegalStateException("A positive aqueous tracer cannot be rescaled from an empty carrier inventory");
      }
      return this;
    }
    double ratio = current / previous;
    if (Double.isFinite(ratio)) {
      return scaled(ratio);
    }
    Map<String, Amount> result = new LinkedHashMap<String, Amount>();
    for (Map.Entry<String, Amount> entry : tracers.entrySet()) {
      Amount value = entry.getValue();
      double mass = value.massKg / previous * current;
      requireNonnegative(mass, "rescaled tracer mass");
      result.put(entry.getKey(), new Amount(mass, value.sources));
    }
    return new AqueousTracerState(result);
  }

  /**
   * Adds incoming tracer inventories by identity, independently of thermodynamic composition.
   *
   * @param incoming another complete extensive state
   * @return summed amounts with the union of original provenance references
   */
  public AqueousTracerState plus(AqueousTracerState incoming) {
    if (incoming == null) {
      throw new IllegalArgumentException("Incoming tracer state is required");
    }
    if (incoming.isEmpty()) {
      return this;
    }
    if (isEmpty()) {
      return incoming;
    }
    Map<String, Amount> result = new LinkedHashMap<String, Amount>(tracers);
    for (Map.Entry<String, Amount> entry : incoming.tracers.entrySet()) {
      Amount previous = result.get(entry.getKey());
      if (previous == null) {
        result.put(entry.getKey(), entry.getValue());
        continue;
      }
      double mass = previous.massKg + entry.getValue().massKg;
      requireNonnegative(mass, "mixed tracer mass");
      Set<String> sources = new LinkedHashSet<String>(previous.sources);
      sources.addAll(entry.getValue().sources);
      result.put(entry.getKey(), new Amount(mass, sources));
    }
    return new AqueousTracerState(result);
  }

  /**
   * Returns deterministic primitive data without exposing mutable state.
   *
   * @return named mass/provenance rows on the fluid inventory basis
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    for (Map.Entry<String, Amount> entry : tracers.entrySet()) {
      Map<String, Object> row = new LinkedHashMap<String, Object>();
      row.put("massKgOnFluidBasis", entry.getValue().massKg);
      row.put("sources", entry.getValue().sources);
      result.put(entry.getKey(), row);
    }
    return result;
  }

  /** {@inheritDoc} */
  @Override
  public boolean equals(Object other) {
    return this == other
        || (other instanceof AqueousTracerState && tracers.equals(((AqueousTracerState) other).tracers));
  }

  /** {@inheritDoc} */
  @Override
  public int hashCode() {
    return tracers.hashCode();
  }

  /**
   * Requires a finite nonnegative extensive quantity.
   *
   * @param value scalar quantity
   * @param name quantity description
   */
  private static void requireNonnegative(double value, String name) {
    if (!Double.isFinite(value) || value < 0.0) {
      throw new IllegalArgumentException(name + " must be finite and nonnegative");
    }
  }

  /**
   * Normalizes an explicit tracer identifier or provenance label.
   *
   * @param value input text
   * @param name input description
   * @return trimmed nonblank text
   */
  private static String requireText(String value, String name) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(name + " is required");
    }
    return value.trim();
  }

  /**
   * One immutable tracer amount and its finite original provenance set.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Amount implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;

    /** Extensive tracer mass on the fluid material basis. */
    private final double massKg;

    /** Original measurement or assumption references for this amount. */
    private final Set<String> sources;

    /**
     * Captures one previously validated amount.
     *
     * @param mass extensive mass on the fluid basis
     * @param references original provenance references
     */
    private Amount(double mass, Set<String> references) {
      massKg = mass;
      sources = Collections.unmodifiableSet(new LinkedHashSet<String>(references));
    }

    /**
     * Returns the extensive mass on the fluid basis.
     *
     * @return mass in kg, interpreted as kg/s by a process stream
     */
    public double getMassKg() {
      return massKg;
    }

    /**
     * Returns immutable original measurement/assumption references.
     *
     * @return source references
     */
    public Set<String> getSources() {
      return sources;
    }

    /** {@inheritDoc} */
    @Override
    public boolean equals(Object other) {
      if (this == other) {
        return true;
      }
      if (!(other instanceof Amount)) {
        return false;
      }
      Amount value = (Amount) other;
      return Double.compare(massKg, value.massKg) == 0 && sources.equals(value.sources);
    }

    /** {@inheritDoc} */
    @Override
    public int hashCode() {
      long bits = Double.doubleToLongBits(massKg);
      return 31 * sources.hashCode() + (int) (bits ^ (bits >>> 32));
    }
  }
}

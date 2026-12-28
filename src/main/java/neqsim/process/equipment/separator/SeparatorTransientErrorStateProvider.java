package neqsim.process.equipment.separator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.dynamics.TransientErrorStateBinding;
import neqsim.process.dynamics.TransientErrorStateProvider;
import neqsim.process.dynamics.TransientErrorStateVariable;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Read-only component, phase-inventory and thermal error state for an initialized equilibrium separator.
 *
 * <p>
 * This provider plugs into the existing full-step versus two-half-step adaptive mechanism. It does not choose a
 * timestep, disable stability subdivision or change any flash. Caller-selected tolerances are explicit in physical
 * units. Other process participants and attached controllers still require their own numerical providers.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SeparatorTransientErrorStateProvider implements TransientErrorStateProvider {
  /** Serialization version. */
  private static final long serialVersionUID = 1000L;
  /** Stable supported phase schema, including absent phases with zero inventory. */
  private static final List<String> PHASES = Collections.unmodifiableList(Arrays.asList("gas", "oil", "aqueous"));
  /** Required physical scales; no implicit tolerance is inferred from pressure or liquid level. */
  private static final List<String> UNITS = Collections
      .unmodifiableList(Arrays.asList("mol", "mol/s", "m3", "J", "W", "Pa", "K", "1"));
  /** Exact live transaction participant. */
  private final Separator separator;
  /** Stable owner identity captured at configuration. */
  private final String owner;
  /** Stable component schema captured after initialization. */
  private final List<String> components;
  /** Explicit absolute tolerances by physical unit. */
  private final Map<String, Double> absoluteTolerances;
  /** Explicit dimensionless relative tolerance. */
  private final double relativeTolerance;

  /**
   * Bind all vessel component/phase inventories, energy, pressure, temperature and outlet transport rates.
   *
   * @param separator exact concrete Separator or ThreePhaseSeparator, initialized in dynamic mode
   * @param absoluteTolerances positive finite scales for mol, mol/s, m3, J, W, Pa, K and 1
   * @param relativeTolerance finite nonnegative relative error scale
   * @throws IllegalArgumentException if a participant type, scale or tolerance is invalid
   * @throws IllegalStateException if dynamic inventory has not been initialized
   */
  public SeparatorTransientErrorStateProvider(Separator separator, Map<String, Double> absoluteTolerances,
      double relativeTolerance) {
    if (separator == null
        || separator.getClass() != Separator.class && separator.getClass() != ThreePhaseSeparator.class
        || absoluteTolerances == null || absoluteTolerances.size() != UNITS.size()
        || !Double.isFinite(relativeTolerance) || relativeTolerance < 0.0) {
      throw new IllegalArgumentException("Use an audited separator and explicit finite physical error scales");
    }
    Map<String, Double> copy = new LinkedHashMap<String, Double>();
    for (String unit : UNITS) {
      Double scale = absoluteTolerances.get(unit);
      if (scale == null || !Double.isFinite(scale) || scale <= 0.0) {
        throw new IllegalArgumentException("Missing positive absolute tolerance for " + unit);
      }
      copy.put(unit, scale);
    }
    this.separator = separator;
    this.absoluteTolerances = Collections.unmodifiableMap(copy);
    this.relativeTolerance = relativeTolerance;
    requireInitialized();
    owner = separator.getTransientStateIdentity();
    List<String> names = new ArrayList<String>();
    SystemInterface inventory = separator.getThermoSystem();
    for (int component = 0; component < inventory.getNumberOfComponents(); component++) {
      names.add(inventory.getComponent(component).getComponentName());
    }
    if (names.isEmpty()) {
      throw new IllegalArgumentException("An initialized separator must declare its component basis");
    }
    components = Collections.unmodifiableList(names);
  }

  /**
   * Create the existing adaptive API's participant/provider association.
   *
   * @return numerical binding for this exact separator
   */
  public TransientErrorStateBinding asBinding() {
    return new TransientErrorStateBinding(separator, this);
  }

  /** {@inheritDoc} */
  @Override
  public List<TransientErrorStateVariable> getTransientErrorState() {
    requireInitialized();
    SystemInterface inventory = separator.getThermoSystem();
    if (inventory.getNumberOfComponents() != components.size()) {
      throw new IllegalStateException("Separator component basis changed during adaptive execution");
    }
    for (int component = 0; component < components.size(); component++) {
      if (!components.get(component).equals(inventory.getComponent(component).getComponentName())) {
        throw new IllegalStateException("Separator component identity changed during adaptive execution");
      }
    }
    List<TransientErrorStateVariable> values = new ArrayList<TransientErrorStateVariable>();
    addFluid(values, "inventory", inventory, true);
    add(values, "geometry/gasVolume", "m3", separator.gasVolume);
    add(values, "geometry/liquidVolume", "m3", separator.liquidVolume);
    addOutlet(values, "gasOutlet", separator.getGasOutStream());
    addOutlet(values, "liquidOutlet", separator.getLiquidOutStream());
    if (separator instanceof ThreePhaseSeparator) {
      ThreePhaseSeparator threePhase = (ThreePhaseSeparator) separator;
      addOutlet(values, "waterOutlet", threePhase.getWaterOutStream());
      add(values, "gasOutlet/fraction", "1", threePhase.getGasOutletFlowFraction());
      add(values, "oilOutlet/fraction", "1", threePhase.getOilOutletFlowFraction());
      add(values, "waterOutlet/fraction", "1", threePhase.getWaterOutletFlowFraction());
    }
    return Collections.unmodifiableList(values);
  }

  /** Require inventory units rather than a steady throughput system masquerading as vessel moles. */
  private void requireInitialized() {
    if (!separator.isInitTransient || separator.getCalculateSteadyState() || separator.getThermoSystem() == null) {
      throw new IllegalStateException("Initialize the separator in dynamic mode before binding its numerical state");
    }
  }

  /**
   * Read an outlet without running or flashing it.
   *
   * @param values accumulated numerical state
   * @param identity outlet identity within this vessel
   * @param outlet current outlet object
   */
  private void addOutlet(List<TransientErrorStateVariable> values, String identity, StreamInterface outlet) {
    if (outlet == null || outlet.getFluid() == null) {
      throw new IllegalStateException("Separator outlet is unavailable: " + identity);
    }
    addFluid(values, identity, outlet.getFluid(), false);
  }

  /**
   * Include every component and phase amount with fixed identities when a phase disappears or reappears.
   *
   * @param values accumulated numerical state
   * @param identity inventory or outlet identity
   * @param fluid current read-only thermodynamic state
   * @param inventory true for physical mole inventories, false for molar throughput rates
   */
  private void addFluid(List<TransientErrorStateVariable> values, String identity, SystemInterface fluid,
      boolean inventory) {
    for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
      if (!components.contains(fluid.getComponent(component).getComponentName())) {
        throw new IllegalStateException(
            "Unexpected component in " + identity + ": " + fluid.getComponent(component).getComponentName());
      }
    }
    add(values, identity + "/pressure", "Pa", fluid.getPressure("Pa"));
    add(values, identity + "/temperature", "K", fluid.getTemperature());
    add(values, identity + (inventory ? "/energy" : "/enthalpyRate"), inventory ? "J" : "W",
        inventory ? fluid.getInternalEnergy() : fluid.getEnthalpy());
    String unit = inventory ? "mol" : "mol/s";
    Map<String, PhaseInterface> phases = new LinkedHashMap<String, PhaseInterface>();
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      PhaseInterface current = fluid.getPhase(phase);
      String type = current.getPhaseTypeName();
      if (!PHASES.contains(type) || phases.put(type, current) != null) {
        throw new IllegalStateException("Numerical separator state requires one gas/oil/aqueous phase of each type");
      }
    }
    for (String type : PHASES) {
      PhaseInterface phase = phases.get(type);
      if (inventory) {
        add(values, identity + "/" + type + "/volume", "m3", phase == null ? 0.0 : phase.getVolume("m3"));
      }
      for (String component : components) {
        double amount = phase == null || !phase.hasComponent(component) ? 0.0
            : phase.getComponent(component).getNumberOfMolesInPhase();
        add(values, identity + "/" + type + "/" + component, unit, amount);
      }
    }
    for (String component : components) {
      add(values, identity + "/total/" + component, unit,
          fluid.hasComponent(component) ? fluid.getComponent(component).getNumberOfmoles() : 0.0);
    }
  }

  /**
   * Append a finite state value with the immutable caller-selected tolerance policy.
   *
   * @param values accumulated numerical state
   * @param identity stable variable identity within the owner
   * @param unit explicit physical unit
   * @param value current value in that unit
   */
  private void add(List<TransientErrorStateVariable> values, String identity, String unit, double value) {
    values.add(
        new TransientErrorStateVariable(owner, identity, unit, value, absoluteTolerances.get(unit), relativeTolerance));
  }
}

package neqsim.thermo.tracer;

import java.util.Arrays;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.StateOfMatter;
import neqsim.thermo.system.SystemInterface;

/**
 * Native passive-material transport during an algebraic phase split and mechanical entrainment.
 *
 * <p>
 * A new partition is captured after equilibrium and before entrainment. Tracers initially follow free aqueous phase
 * mass; if no free aqueous phase exists, they remain as dry residue on the liquid inventory. Subsequent donor transfers
 * move tracer and originating carrier by the same actual material fraction, including transfers from a receiver which
 * has itself already been entrained. The partition is local to one operation and is never a process-external transport
 * ledger.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class AqueousTracerPartition {
  /** Source fluid whose phase transfers are being tracked. */
  private final SystemInterface fluid;
  /** Complete tracer state captured before phase transfers. */
  private final AqueousTracerState initial;
  /** Tracer state allocated to each logical phase. */
  private final AqueousTracerState[] phases;
  /** Carrier mass allocated to each logical phase. */
  private final double[] carrier;
  /** Total carrier mass before phase transfers. */
  private final double initialCarrier;
  /** Initial water-component mass before phase transfers. */
  private final double initialWater;
  /** Basis used to allocate tracer mass among phases. */
  private final String carrierBasis;

  /**
   * Captures an equilibrium material allocation without changing EOS species or phase inventories.
   *
   * @param source equilibrium fluid before mechanical phase transfers
   */
  private AqueousTracerPartition(SystemInterface source) {
    fluid = source;
    initial = source.getAqueousTracerState();
    carrier = carrierMasses(source);
    initialCarrier = sum(carrier);
    initialWater = waterMass(source);
    carrierBasis = hasAqueousCarrier(source) ? "FREE_AQUEOUS_PHASE_MASS" : "DRY_LIQUID_RESIDUE";
    if (initialCarrier == 0.0 && initial.hasPositiveMass()) {
      throw new UnsupportedOperationException(
          "A tracer-bearing separator requires free aqueous or liquid carrier; gas/solid residue separation is unqualified");
    }
    phases = new AqueousTracerState[carrier.length];
    for (int phase = 0; phase < phases.length; phase++) {
      phases[phase] = initial.scaled(initialCarrier == 0.0 ? 0.0 : carrier[phase] / initialCarrier);
    }
  }

  /**
   * Captures a partition only when tracer identities exist, preserving the ordinary no-tracer path.
   *
   * @param fluid equilibrium fluid before entrainment
   * @return operation-local partition, or null for a fluid with no tracer identities
   */
  public static AqueousTracerPartition capture(SystemInterface fluid) {
    return fluid.getAqueousTracerState().isEmpty() ? null : new AqueousTracerPartition(fluid);
  }

  /**
   * Applies the existing native mechanical transfer and moves passive material with its donor.
   *
   * @param fluid fluid whose phase inventories are being transferred
   * @param partition captured passive material, or null for the ordinary path
   * @param fraction requested entrainment fraction
   * @param basis mole, mass or volume interpretation
   * @param specifiedStream feed or product interpretation
   * @param from donor phase name
   * @param to receiver phase name
   */
  public static void transfer(SystemInterface fluid, AqueousTracerPartition partition, double fraction, String basis,
      String specifiedStream, String from, String to) {
    if (partition == null) {
      fluid.addPhaseFractionToPhase(fraction, basis, specifiedStream, from, to);
      return;
    }
    if (partition.fluid != fluid) {
      throw new IllegalArgumentException("A tracer partition belongs to one native phase-transfer operation");
    }
    if (!fluid.hasPhaseType(from) || !fluid.hasPhaseType(to) || fraction < 1e-30) {
      return;
    }
    int donor = fluid.getPhaseNumberOfPhase(from);
    int receiver = fluid.getPhaseNumberOfPhase(to);
    double actual = fluid.transferPhaseFractionToPhase(fraction, basis, specifiedStream, from, to);
    if (!Double.isFinite(actual) || actual < 0.0 || actual > 1.0) {
      throw new IllegalStateException("Native phase transfer must return a finite donor fraction in [0, 1]");
    }
    if (actual == 0.0 || donor == receiver) {
      return;
    }
    AqueousTracerState donorState = partition.phases[donor];
    partition.phases[receiver] = partition.phases[receiver].plus(donorState.scaled(actual));
    partition.phases[donor] = donorState.scaled(1.0 - actual);
    double donorCarrier = partition.carrier[donor];
    partition.carrier[receiver] += donorCarrier * actual;
    partition.carrier[donor] = donorCarrier * (1.0 - actual);
  }

  /**
   * Suppresses a second equilibrium allocation while native product extraction copies EOS phases.
   *
   * <p>
   * The operation-local partition already owns every transported amount. Each product is assigned from it before
   * exposure or reflash; the source is restored after all product extraction.
   * </p>
   */
  public void prepareProductExtraction() {
    fluid.setAqueousTracerState(AqueousTracerState.empty());
  }

  /** Restores the complete source material after product extraction and passive assignment. */
  public void restoreSourceState() {
    fluid.setAqueousTracerState(initial);
  }

  /**
   * Assigns a product's complete native tracer state before any product reflash.
   *
   * @param product extracted product fluid
   * @param selection phase name, or liquid for all liquid phases
   */
  public void assign(SystemInterface product, String selection) {
    AqueousTracerState result = initial.scaled(0.0);
    for (int phase : selectedPhases(fluid, selection)) {
      result = result.plus(phases[phase]);
    }
    product.setAqueousTracerState(result);
  }

  /**
   * Reads every final outlet independently after product initialization and freezes a balance.
   *
   * @param names distinct outlet labels
   * @param selections disjoint phase selectors used to extract each outlet
   * @param products actual initialized product fluids in the same order
   * @return immutable native tracer, originating-carrier and water-component balance
   */
  public AqueousTracerBalance snapshot(String[] names, String[] selections, SystemInterface[] products) {
    if (names.length != selections.length || names.length != products.length) {
      throw new IllegalArgumentException("One name and phase selection are required for every product");
    }
    boolean[] accounted = new boolean[phases.length];
    double[] productCarrier = new double[products.length];
    for (int product = 0; product < products.length; product++) {
      for (int phase : selectedPhases(fluid, selections[product])) {
        if (accounted[phase]) {
          throw new IllegalArgumentException("Product phase selections overlap");
        }
        accounted[phase] = true;
        productCarrier[product] += carrier[phase];
      }
    }
    for (int phase = 0; phase < accounted.length; phase++) {
      if (!accounted[phase] && (carrier[phase] > 0.0 || phases[phase].hasPositiveMass())) {
        throw new UnsupportedOperationException("A tracer-carrying phase has no supported separator outlet");
      }
    }
    return new AqueousTracerBalance(initial, initialCarrier, initialWater, carrierBasis, names, productCarrier,
        products);
  }

  /**
   * Selects equilibrium passive material for native phase extraction outside a separator transfer.
   *
   * @param fluid source fluid before extraction
   * @param selected zero-based logical phase indices, each occurring at most once
   * @return selected immutable extensive amounts
   */
  public static AqueousTracerState equilibriumSelection(SystemInterface fluid, int... selected) {
    AqueousTracerState state = fluid.getAqueousTracerState();
    if (state.isEmpty()) {
      return state;
    }
    double[] masses = carrierMasses(fluid);
    double total = sum(masses);
    boolean[] seen = new boolean[masses.length];
    double selectedMass = 0.0;
    for (int phase : selected) {
      if (phase < 0 || phase >= masses.length || seen[phase]) {
        throw new IllegalArgumentException("Tracer phase selection must contain distinct active phase indices");
      }
      seen[phase] = true;
      selectedMass += masses[phase];
    }
    if (total > 0.0) {
      return state.scaled(selectedMass / total);
    }
    if (!state.hasPositiveMass()) {
      return state;
    }
    // A complete material copy retains unresolved nonvolatile residue even if the carrier is vapor.
    // A partial vapor/solid split has no qualified rule for transport of that residue.
    for (int phase = 0; phase < masses.length; phase++) {
      if (!seen[phase] && fluid.getPhase(phase).getNumberOfMolesInPhase() > 0.0) {
        throw new UnsupportedOperationException("Cannot partition nonvolatile residue without a liquid carrier");
      }
    }
    return state;
  }

  /**
   * Rejects unqualified dynamic-vessel use before its inventory can be mutated.
   *
   * @param fluid material whose passive transport is requested
   */
  public static void requireSteadyVessel(SystemInterface fluid) {
    if (fluid != null && !fluid.getAqueousTracerState().isEmpty()) {
      throw new UnsupportedOperationException(
          "Native aqueous tracers support algebraic steady transport; dynamic vessel tracer inventories are not implemented");
    }
  }

  /**
   * Resolves the same phase selection used by native stream extraction.
   *
   * @param fluid source fluid
   * @param selection named phase, or liquid for every liquid phase
   * @return logical indices in source order
   */
  public static int[] selectedPhases(SystemInterface fluid, String selection) {
    int[] result = new int[fluid.getNumberOfPhases()];
    int count = 0;
    for (int phase = 0; phase < result.length; phase++) {
      boolean match = "liquid".equals(selection) ? StateOfMatter.isLiquid(fluid.getPhase(phase).getType())
          : selection.equals(fluid.getPhase(phase).getType().getDesc());
      if (match) {
        result[count++] = phase;
        if (!"liquid".equals(selection)) {
          break;
        }
      }
    }
    return Arrays.copyOf(result, count);
  }

  /**
   * Reads the complete native water-component inventory independently of phase carrier allocation.
   *
   * @param fluid product or inlet fluid
   * @return water-component mass in kg on the fluid basis, including dissolved and vapor water
   */
  static double waterMass(SystemInterface fluid) {
    if (fluid.getNumberOfComponents() == 0 || !fluid.getPhase(0).hasComponent("water")) {
      return 0.0;
    }
    double mass = fluid.getPhase(0).getComponent("water").getNumberOfmoles()
        * fluid.getPhase(0).getComponent("water").getMolarMass();
    requireMass(mass);
    return mass;
  }

  /**
   * Returns equilibrium carrier masses, preferring free aqueous material over dry liquid residue.
   *
   * @param fluid equilibrium fluid
   * @return nonnegative finite carrier mass by logical phase
   */
  private static double[] carrierMasses(SystemInterface fluid) {
    boolean aqueous = hasAqueousCarrier(fluid);
    double[] masses = new double[fluid.getNumberOfPhases()];
    for (int phase = 0; phase < masses.length; phase++) {
      PhaseType type = fluid.getPhase(phase).getType();
      if (aqueous ? type == PhaseType.AQUEOUS : StateOfMatter.isLiquid(type)) {
        masses[phase] = fluid.getPhase(phase).getMass();
        requireMass(masses[phase]);
      }
    }
    return masses;
  }

  /**
   * Tests for positive free aqueous carrier rather than merely an allocated phase slot.
   *
   * @param fluid equilibrium fluid
   * @return whether a positive aqueous mass exists
   */
  private static boolean hasAqueousCarrier(SystemInterface fluid) {
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      if (fluid.getPhase(phase).getType() == PhaseType.AQUEOUS && fluid.getPhase(phase).getMass() > 0.0) {
        return true;
      }
    }
    return false;
  }

  /**
   * Adds independently measured carrier quantities and checks numerical validity.
   *
   * @param values masses to add
   * @return total mass
   */
  private static double sum(double[] values) {
    double result = 0.0;
    for (double value : values) {
      result += value;
    }
    requireMass(result);
    return result;
  }

  /**
   * Rejects a nonphysical carrier quantity without hiding it by clipping.
   *
   * @param value material mass
   */
  private static void requireMass(double value) {
    if (!Double.isFinite(value) || value < 0.0) {
      throw new IllegalStateException("Aqueous tracer transport requires finite nonnegative carrier masses");
    }
  }
}

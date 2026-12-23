package neqsim.process.processmodel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.mixer.StaticMixer;
import neqsim.process.processmodel.graph.ProcessEdge;
import neqsim.process.processmodel.graph.ProcessGraph;
import neqsim.process.processmodel.graph.ProcessNode;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Saves compressor calculations while recycle loops converge.
 *
 * <p>
 * A compressor with a specified outlet pressure, followed by a cooler with a specified outlet temperature, does not
 * influence the return streams: the state after the cooler follows from the two specifications. The compressor work is
 * only needed in the final result. The same holds when the compressed gas is mixed with other gas before the cooler.
 * </p>
 *
 * <p>
 * The loop is therefore solved in three steps:
 * </p>
 * <ol>
 * <li>The first pass runs every unit. It gives the discharge temperature of each compressor.</li>
 * <li>Later passes replace the compressor by an estimate: the new inlet composition and flow at the specified pressure
 * and the discharge temperature of the first pass. This costs one TP flash.</li>
 * <li>When the loops have converged, one or more passes run every unit again. Only a pass without estimates can end the
 * solve, so an estimate never remains in the result. If the real compressor does not behave as assumed, for example
 * because it misses its pressure, the iteration simply goes on with the real compressor.</li>
 * </ol>
 *
 * <p>
 * An instance belongs to one solve and is not thread safe.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class LoopCompressorDeferral {
  /** Largest relative difference between the specified and the calculated outlet pressure for using an estimate. */
  private static final double PRESSURE_TOLERANCE = 1.0e-6;

  /** Compressors that can be estimated. */
  private final Set<ProcessEquipmentInterface> compressors = newIdentitySet();

  /** The compressors and the units up to and including the cooler, in execution order. */
  private final List<ProcessEquipmentInterface> affectedUnits = new ArrayList<ProcessEquipmentInterface>();

  /** Compressors with an estimate, and not a calculated result, in the outlet stream. */
  private final Set<ProcessEquipmentInterface> estimated = newIdentitySet();

  /** Units that must run in the current pass to replace results that were based on an estimate. */
  private final Set<ProcessEquipmentInterface> pendingRuns = newIdentitySet();

  /** True as long as estimates may be used. */
  private boolean estimating;

  /**
   * Finds the compressors of an iterative section that can be estimated.
   *
   * @param graph process graph
   * @param iterativeUnits units that are run in each pass, in execution order
   */
  LoopCompressorDeferral(ProcessGraph graph, List<ProcessEquipmentInterface> iterativeUnits) {
    Set<ProcessEquipmentInterface> affected = newIdentitySet();
    for (ProcessEquipmentInterface unit : iterativeUnits) {
      if (unit.getClass() == Compressor.class && ((Compressor) unit).isOutletPressureSpecified()) {
        List<ProcessEquipmentInterface> path = findPathToCooler(graph.getNode(unit));
        if (!path.isEmpty()) {
          compressors.add(unit);
          affected.addAll(path);
        }
      }
    }
    for (ProcessEquipmentInterface unit : iterativeUnits) {
      if (affected.contains(unit)) {
        affectedUnits.add(unit);
      }
    }
    // A path that leaves the iterative section could not be recalculated here.
    estimating = !compressors.isEmpty() && affectedUnits.size() == affected.size();
  }

  /** Creates an instance that never uses estimates. */
  LoopCompressorDeferral() {
    estimating = false;
  }

  /**
   * Follows the compressed gas to the cooler that resets its temperature.
   *
   * @param compressorNode graph node of the compressor
   * @return the compressor, any mixers and the cooler; empty if the discharge temperature reaches another unit
   */
  private static List<ProcessEquipmentInterface> findPathToCooler(ProcessNode compressorNode) {
    List<ProcessEquipmentInterface> path = new ArrayList<ProcessEquipmentInterface>();
    ProcessNode node = compressorNode;
    while (node != null && !path.contains(node.getEquipment())) {
      ProcessEquipmentInterface unit = node.getEquipment();
      path.add(unit);
      if (isCoolerWithOutletTemperature(unit)) {
        return path;
      }
      boolean passesGasOn = node == compressorNode || unit.getClass() == Mixer.class
          || unit.getClass() == StaticMixer.class;
      node = passesGasOn ? getOnlyConsumer(node) : null;
    }
    return Collections.emptyList();
  }

  /**
   * Checks for a cooler or heater whose outlet temperature does not depend on its inlet temperature.
   *
   * @param unit the unit to check
   * @return true if the outlet temperature is specified
   */
  private static boolean isCoolerWithOutletTemperature(ProcessEquipmentInterface unit) {
    return (unit.getClass() == Cooler.class || unit.getClass() == Heater.class)
        && ((Heater) unit).isOutletTemperatureSpecified();
  }

  /**
   * Gets the unit that receives the outlet of a unit.
   *
   * @param node graph node of the unit
   * @return the consumer, or null if there is none, more than one, or another connection than a material stream
   */
  private static ProcessNode getOnlyConsumer(ProcessNode node) {
    List<ProcessEdge> outgoing = node.getOutgoingEdges();
    if (outgoing.size() != 1 || outgoing.get(0).getEdgeType() != ProcessEdge.EdgeType.MATERIAL) {
      return null;
    }
    return outgoing.get(0).getTarget();
  }

  /**
   * Replaces a compressor calculation by an estimate if that is possible in this pass.
   *
   * @param unit the unit that is next in the pass
   * @param pass pass number, starting at one
   * @param id calculation identifier
   * @return true if the outlet of the unit has been estimated and the unit must not be run
   */
  boolean estimate(ProcessEquipmentInterface unit, int pass, UUID id) {
    if (!estimating || pass == 1 || !compressors.contains(unit)) {
      return false;
    }
    Compressor compressor = (Compressor) unit;
    boolean hasUsableResult = compressor.isActive() && !compressor.isLockedInactive()
        && compressor.getInletStream().getFlowRate("kg/hr") >= compressor.getMinimumFlow()
        && (estimated.contains(unit) || deliversSpecifiedPressure(compressor));
    if (!hasUsableResult) {
      return false;
    }
    // The compressor compares its inlet with its last calculation, so that result is only reused before any estimate.
    if (estimated.contains(unit) || compressor.needRecalculation()) {
      setEstimatedOutlet(compressor, id);
      estimated.add(unit);
    }
    return true;
  }

  /**
   * Checks that the last calculation reached the specified pressure.
   *
   * @param compressor a compressor with a calculated result
   * @return true if the outlet pressure is as specified
   */
  private static boolean deliversSpecifiedPressure(Compressor compressor) {
    double specified = compressor.getOutletPressureSpecification("bara");
    double calculated = compressor.getOutletStream().getPressure("bara");
    return Math.abs(calculated - specified) <= PRESSURE_TOLERANCE * specified;
  }

  /**
   * Sets the outlet to the inlet material at the specified pressure and the last known discharge temperature.
   *
   * @param compressor the compressor
   * @param id calculation identifier
   */
  private static void setEstimatedOutlet(Compressor compressor, UUID id) {
    double dischargeTemperature = compressor.getOutletStream().getTemperature("K");
    SystemInterface fluid = compressor.getInletStream().getThermoSystem().clone();
    fluid.setPressure(compressor.getOutletPressureSpecification("bara"), "bara");
    fluid.setTemperature(dischargeTemperature);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(2); // a downstream mixer reads the enthalpy
    compressor.getOutletStream().setThermoSystem(fluid);
    compressor.getOutletStream().setCalculationIdentifier(id);
  }

  /**
   * Checks whether a unit must run although its inlet has not changed since its last calculation.
   *
   * @param unit the unit that is next in the pass
   * @return true if the last result was based on an estimate
   */
  boolean mustRun(ProcessEquipmentInterface unit) {
    return pendingRuns.remove(unit);
  }

  /**
   * Requires a pass without estimates before convergence is accepted.
   *
   * @param converged true if all loops are converged after this pass
   * @return true if the loops are converged and no result depends on an estimate
   */
  boolean confirmConvergence(boolean converged) {
    if (!converged || estimated.isEmpty()) {
      return converged;
    }
    stopEstimating();
    return false;
  }

  /** Lets the real compressors take over from the next pass. */
  private void stopEstimating() {
    estimating = false;
    estimated.clear();
    pendingRuns.addAll(affectedUnits);
  }

  /**
   * Gets the units to run when the iteration ended before a pass without estimates, for example at the iteration limit.
   *
   * @return affected units in execution order, empty if no result depends on an estimate
   */
  List<ProcessEquipmentInterface> takeUnfinishedUnits() {
    if (!estimated.isEmpty()) {
      stopEstimating();
    }
    List<ProcessEquipmentInterface> unfinished = new ArrayList<ProcessEquipmentInterface>();
    for (ProcessEquipmentInterface unit : affectedUnits) {
      if (pendingRuns.remove(unit)) {
        unfinished.add(unit);
      }
    }
    return unfinished;
  }

  /**
   * Creates a set that compares by identity, because units compare by value.
   *
   * @return an empty set
   */
  private static Set<ProcessEquipmentInterface> newIdentitySet() {
    return Collections.newSetFromMap(new IdentityHashMap<ProcessEquipmentInterface, Boolean>());
  }
}

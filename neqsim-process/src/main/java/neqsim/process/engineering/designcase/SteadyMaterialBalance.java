package neqsim.process.engineering.designcase;

import static neqsim.process.engineering.designcase.SteadyStateIntake.check;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Measures live steady intake streams without exporting or rebuilding a model. Stream identity distinguishes
 * equal-valued phases and collapses the two names of each recycle tear.
 *
 * @author NeqSim development team
 * @version 1.0
 */
final class SteadyMaterialBalance {
  private final Map<StreamInterface, String> names = new IdentityHashMap<>();
  private final Map<StreamInterface, List<StreamInterface>> neighbors = new IdentityHashMap<>();
  private final Set<StreamInterface> consumed = Collections.newSetFromMap(new IdentityHashMap<>());
  private final Set<StreamInterface> produced = Collections.newSetFromMap(new IdentityHashMap<>());
  private final List<StreamInterface> streams = new ArrayList<>();

  /**
   * Indexes the material ports and checks each connected train. Use one instance per verification.
   *
   * @param process solved steady train
   * @param floor active flow floor in kg/h
   * @param tolerance dimensionless mass balance tolerance
   * @return detached boundary evidence
   */
  JsonObject verify(ProcessSystem process, double floor, double tolerance) {
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof StreamInterface stream) {
        register(stream, unit.getName());
      } else {
        index(unit);
      }
    }
    JsonObject evidence = new JsonObject();
    evidence.addProperty("minimumActiveKgPerHour", floor);
    evidence.addProperty("relativeTolerance", tolerance);
    JsonArray trains = new JsonArray();
    Set<StreamInterface> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    for (StreamInterface stream : streams) {
      if (seen.add(stream)) {
        trains.add(measure(stream, seen, floor, tolerance));
      }
    }
    check(!trains.isEmpty(), "No material boundaries");
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      check(unit.isActive() && !unit.isLockedInactive(), unit.getName() + ": inactive equipment");
    }
    evidence.add("trains", trains);
    return evidence;
  }

  /**
   * Retains declaration order including forward references to tear streams.
   *
   * @param stream live material object
   * @param name canonical port or stream name
   */
  private void register(StreamInterface stream, String name) {
    if (names.putIfAbsent(stream, name) == null) {
      streams.add(stream);
    }
  }

  /**
   * Connects all ports to the first inlet. An undirected star partitions independent trains in linear time without
   * forming all pairs at a mixer. A recycle produces its named tear, which is therefore internal.
   *
   * @param unit non-stream equipment from the strict profile
   */
  private void index(ProcessEquipmentInterface unit) {
    String name = unit.getName();
    List<StreamInterface> inputs = unit.getInletStreams();
    List<StreamInterface> outputs = unit.getOutletStreams();
    check(!inputs.isEmpty() && !outputs.isEmpty(), name + ": incomplete material ports");
    StreamInterface first = inputs.get(0);
    for (StreamInterface input : inputs) {
      check(consumed.add(input), name + ": duplicate material input");
      connect(first, input);
    }
    for (StreamInterface output : outputs) {
      check(produced.add(output), name + ": duplicate material output");
      register(output, portName(unit, output));
      connect(first, output);
    }
  }

  /**
   * Links two streams for boundary accounting, without changing their process connections.
   *
   * @param first first inlet
   * @param other another inlet or outlet
   */
  private void connect(StreamInterface first, StreamInterface other) {
    if (first != other) {
      neighbors.computeIfAbsent(first, key -> new ArrayList<>()).add(other);
      neighbors.computeIfAbsent(other, key -> new ArrayList<>()).add(first);
    }
  }

  /**
   * Identifies actual separator phases without relying on list order or stream display names.
   *
   * @param unit source equipment
   * @param output live outlet
   * @return canonical port name
   */
  private static String portName(ProcessEquipmentInterface unit, StreamInterface output) {
    String name = unit.getName();
    if (unit instanceof Recycle) {
      return output.getName();
    }
    if (unit instanceof Separator separator) {
      if (output == separator.getGasOutStream()) {
        return name + ".gasOut";
      }
      if (separator instanceof ThreePhaseSeparator three) {
        return name + (output == three.getOilOutStream() ? ".oilOut" : ".waterOut");
      }
      return name + ".liquidOut";
    }
    return name + ".outlet";
  }

  /**
   * Sums fresh inputs and terminal products once. Internal transfers cancel in the steady total mass balance. A
   * positive signed residual means that measured input exceeds measured output.
   *
   * @param seed first stream of this train
   * @param seen streams already queued across the process
   * @param floor active flow floor in kg/h
   * @param tolerance maximum absolute residual divided by total fresh feed
   * @return rates and signed residual for this train
   */
  private JsonObject measure(StreamInterface seed, Set<StreamInterface> seen, double floor, double tolerance) {
    ArrayDeque<StreamInterface> pending = new ArrayDeque<>();
    pending.add(seed);
    JsonObject feeds = new JsonObject();
    JsonObject products = new JsonObject();
    double incoming = 0;
    double outgoing = 0;
    while (!pending.isEmpty()) {
      StreamInterface stream = pending.remove();
      String name = names.get(stream);
      check(name != null, "Unregistered material inlet");
      double rate = stream.getFlowRate("kg/hr");
      check(Double.isFinite(rate) && rate >= 0, name + ": invalid material flow");
      if (!produced.contains(stream)) {
        // A standalone feed would otherwise also appear as its own product and always balance.
        check(consumed.contains(stream), name + ": fresh feed has no consumer");
        incoming += rate;
        feeds.addProperty(name, rate);
      }
      if (consumed.contains(stream)) {
        if (rate <= floor) {
          throw new IllegalArgumentException(
              name + ": connected flow " + rate + " kg/h must exceed " + floor + " kg/h");
        }
      } else {
        outgoing += rate;
        products.addProperty(name, rate);
      }
      for (StreamInterface other : neighbors.getOrDefault(stream, Collections.emptyList())) {
        if (seen.add(other)) {
          pending.add(other);
        }
      }
    }
    check(Double.isFinite(incoming) && incoming > 0 && Double.isFinite(outgoing), "Invalid train boundary rates");
    double residual = incoming - outgoing;
    double error = Math.abs(residual) / incoming;
    if (error > tolerance) {
      throw new IllegalArgumentException(names.get(seed) + ": external mass residual " + residual
          + " kg/h, relative error " + error + " exceeds " + tolerance);
    }
    JsonObject result = new JsonObject();
    result.add("feedsKgPerHour", feeds);
    result.add("productsKgPerHour", products);
    result.addProperty("residualKgPerHour", residual);
    result.addProperty("relativeError", error);
    return result;
  }
}

package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.valve.ControlValve;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Validated, boundary-sampled manual valve commands. A demand never affects the preceding interval.
 *
 * @author NeqSim
 * @version 1.0
 */
final class DynamicValveEvents {
  private final List<Move> moves = new ArrayList<>();
  private final JsonObject openings = new JsonObject();
  private final Map<String, ThrottlingValve> valves = new LinkedHashMap<>();
  private final TreeSet<Double> grid = new TreeSet<>();

  /**
   * Validates all commands before applying any and inserts their endpoints into the integration grid.
   *
   * @param process initialized process
   * @param events commands in submission order
   * @param times requested time grid
   */
  DynamicValveEvents(ProcessSystem process, JsonArray events, double[] times) {
    for (double t : times) {
      grid.add(t);
    }
    if (events.size() > 1000) {
      throw new IllegalArgumentException("At most 1000 valve events are supported");
    }
    for (JsonElement item : events) {
      JsonObject event = item.getAsJsonObject();
      ProcessEquipmentInterface unit = process.getUnit(DynamicInput.string(event, "unit", "events.unit",
          "Give the name of the valve in unit, for example {\"time_seconds\": 30, \"unit\": \"XV\", "
              + "\"action\": \"close\"}."));
      if (!(unit instanceof ESDValve || unit instanceof ControlValve
          || unit != null && unit.getClass() == ThrottlingValve.class)) {
        throw new IllegalArgumentException("Expected an ESD or throttling valve: " + event.get("unit"));
      }
      Move move = new Move((ThrottlingValve) unit, event);
      if (move.end > times[times.length - 1]) {
        throw new IllegalArgumentException("Valve event beyond duration: " + unit.getName());
      }
      for (Move earlier : moves) {
        if (earlier.valve == unit
            && (move.start < earlier.end || move.start == earlier.start || unit instanceof ESDValve)) {
          throw new IllegalArgumentException("Overlapping, repeated trip or unordered events: " + unit.getName());
        }
      }
      valves.put(unit.getName(), move.valve);
      moves.add(move);
      grid.add(move.start);
      grid.add(move.end);
      openings.add(unit.getName(), new JsonArray());
    }
    if (grid.size() > 10001) {
      throw new IllegalArgumentException("Events exceed 10000 integration steps");
    }
  }

  /**
   * Returns the integration boundaries.
   *
   * @return sorted time samples in seconds
   */
  double[] times() {
    return grid.stream().mapToDouble(Double::doubleValue).toArray();
  }

  /**
   * Applies due changes and records actual travel once per valve.
   *
   * @param time accepted sample time in seconds
   */
  void sample(double time) {
    for (Move move : moves) {
      if (time >= move.start && time <= move.end) {
        move.apply(time);
      }
    }
    valves.forEach((name, valve) -> openings.getAsJsonArray(name).add(valve.getPercentValveOpening()));
  }

  /**
   * Returns the aligned actual openings.
   *
   * @return histories keyed by valve name
   */
  JsonObject openings() {
    return openings;
  }

  /**
   * One move, with the initial travel captured at demand rather than at construction.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class Move {
    private final ThrottlingValve valve;
    private final double start;
    private final double end;
    private final double target;
    private double initial;

    /**
     * Parses a trip or an opening demand.
     *
     * @param valve live valve
     * @param event JSON event
     */
    Move(ThrottlingValve valve, JsonObject event) {
      this.valve = valve;
      start = DynamicControlPhilosophy.number(event, "time_seconds");
      double duration = event.has("rampSeconds") ? DynamicControlPhilosophy.number(event, "rampSeconds") : 0;
      end = BigDecimal.valueOf(start).add(BigDecimal.valueOf(duration)).doubleValue();
      if (start < 0 || duration < 0 || duration > 0 && end <= start) {
        throw new IllegalArgumentException("Invalid valve event time or rampSeconds");
      }
      if (event.has("action") && "close".equals(event.get("action").getAsString()) && !event.has("property")
          && !event.has("value")) {
        target = 0;
      } else if (!event.has("action") && event.has("property")
          && "percentValveOpening".equals(event.get("property").getAsString())) {
        target = DynamicControlPhilosophy.number(event, "value");
      } else {
        throw new IllegalArgumentException("Use action close or property percentValveOpening and value");
      }
      if (valve instanceof ESDValve ? target != 0 || duration != 0
          : target < valve.getMinimumValveOpening() || target > valve.getMaximumValveOpening()) {
        throw new IllegalArgumentException("Use an instantaneous ESD trip or a target within valve travel");
      }
    }

    /**
     * Applies a latched ESD trip or takes manual ownership of a normal valve.
     *
     * @param time sample time in seconds
     */
    void apply(double time) {
      if (valve instanceof ESDValve) {
        ((ESDValve) valve).trip();
        return;
      }
      if (time == start) {
        initial = valve.getPercentValveOpening();
      }
      double value = time == end ? target : initial + (target - initial) * ((time - start) / (end - start));
      if (valve.getController() != null) {
        valve.getController().setMode(ControllerDeviceInterface.ControllerMode.MANUAL);
        valve.getController().setManualOutput(value);
      }
      valve.setPercentValveOpening(value);
    }
  }
}

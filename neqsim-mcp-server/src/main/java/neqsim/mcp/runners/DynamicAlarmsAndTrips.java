package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.process.alarm.AlarmConfig;
import neqsim.process.alarm.AlarmEvent;
import neqsim.process.alarm.AlarmLevel;
import neqsim.process.alarm.AlarmStatusSnapshot;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Runs the alarms and the latched trips of a control philosophy.
 *
 * <p>
 * Alarms use the native {@link AlarmConfig} and only report. A trip has its own transmitter. It closes its valves when
 * the value has been past the limit for the whole delay, and it keeps them closed for the rest of the run.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class DynamicAlarmsAndTrips {
  /** Alarm limits in rising order. */
  private static final List<String> LIMITS = Arrays.asList("lowLow", "low", "high", "highHigh");
  /** Fields accepted in each alarm definition. */
  private static final List<String> ALARM_FIELDS = Arrays.asList("tag", "measurement", "source", "description",
      "lowLow", "low", "high", "highHigh", "deadband", "delay_seconds");
  /** Fields accepted in each trip definition. */
  private static final List<String> TRIP_FIELDS = Arrays.asList("tag", "measurement", "source", "description", "low",
      "high", "delay_seconds", "close");
  /** JSON path containing alarm definitions. */
  private static final String ALARMS = "controlPhilosophy.alarms";
  /** JSON path containing trip definitions. */
  private static final String TRIPS = "controlPhilosophy.trips";
  /** Shape guidance for alarm definitions. */
  private static final String ALARM_SHAPE = "Give at least one limit, for example {\"tag\": \"LT-101\", "
      + "\"measurement\": \"oilLevel_m\", \"source\": \"V-101\", \"low\": 0.8, \"high\": 1.6, \"deadband\": 0.02, "
      + "\"delay_seconds\": 2}. The limits are lowLow, low, high and highHigh.";
  /** Shape guidance for trip definitions. */
  private static final String TRIP_SHAPE = "Give low or high and the valves to close, for example {\"tag\": "
      + "\"LAHH-101\", \"measurement\": \"oilLevel_m\", \"source\": \"V-101\", \"high\": 1.9, \"delay_seconds\": 2, "
      + "\"close\": [\"XV-101\"]}.";
  /** Rounding allowance in seconds when a delay ends exactly on a sample. */
  private static final double TIME_TOLERANCE = 1.0e-9;

  /** Process system whose alarms and trips are monitored. */
  private final ProcessSystem process;
  /** Start time of the transient run. */
  private final double startTime;
  /** Alarm transmitters indexed by tag. */
  private final Map<String, MeasurementDeviceInterface> alarms = new LinkedHashMap<>();
  /** Configured trips. */
  private final List<Trip> trips = new ArrayList<>();
  /** Valves that have latched closed after a trip. */
  private final Set<ThrottlingValve> latched = new LinkedHashSet<>();

  /** Creates a registered transmitter for an alarm or a trip. */
  @FunctionalInterface
  interface TransmitterFactory {
    /**
     * Creates and registers a transmitter.
     *
     * @param entry definition with tag, measurement and source
     * @return transmitter with the tag as its name
     */
    MeasurementDeviceInterface create(JsonObject entry);
  }

  /**
   * Binds all alarms and trips.
   *
   * @param process initialized process
   * @param philosophy checked control philosophy, or null
   * @param transmitters source of the transmitters
   */
  DynamicAlarmsAndTrips(ProcessSystem process, JsonObject philosophy, TransmitterFactory transmitters) {
    this.process = process;
    startTime = process.getTime();
    if (philosophy != null && philosophy.has("alarms")) {
      for (JsonElement element : philosophy.getAsJsonArray("alarms")) {
        JsonObject entry = element.getAsJsonObject();
        MeasurementDeviceInterface transmitter = transmitters.create(entry);
        transmitter.setAlarmConfig(alarmConfig(entry, transmitter.getUnit()));
        alarms.put(transmitter.getName(), transmitter);
      }
    }
    if (philosophy != null && philosophy.has("trips")) {
      for (JsonElement element : philosophy.getAsJsonArray("trips")) {
        JsonObject entry = element.getAsJsonObject();
        MeasurementDeviceInterface transmitter = transmitters.create(entry);
        List<ThrottlingValve> valves = new ArrayList<>();
        for (JsonElement name : entry.getAsJsonArray("close")) {
          valves.add(DynamicValveEvents.closableValve(process, name.getAsString()));
        }
        trips.add(new Trip(entry, transmitter, valves));
      }
    }
  }

  /**
   * Checks both lists before the steady-state solve. An unknown field is refused, because a misspelled limit would
   * leave the vessel without the alarm or the trip.
   *
   * @param philosophy control philosophy
   */
  static void checkShape(JsonObject philosophy) {
    if (philosophy.has("alarms")) {
      for (JsonElement element : DynamicInput.array(philosophy, "alarms", ALARMS, ALARM_SHAPE)) {
        checkAlarm(checkEntry(element, ALARMS, ALARM_FIELDS, ALARM_SHAPE));
      }
    }
    if (philosophy.has("trips")) {
      for (JsonElement element : DynamicInput.array(philosophy, "trips", TRIPS, TRIP_SHAPE)) {
        checkTrip(checkEntry(element, TRIPS, TRIP_FIELDS, TRIP_SHAPE));
      }
    }
  }

  /**
   * Checks the fields that alarms and trips have in common.
   *
   * @param element submitted entry
   * @param label path of the list
   * @param known fields of an entry
   * @param shape the right shape
   * @return the entry
   */
  private static JsonObject checkEntry(JsonElement element, String label, List<String> known, String shape) {
    JsonObject entry = DynamicInput.requireObject(element, label + " entry", shape);
    DynamicInput.requireKnownFields(entry, label, known, shape);
    for (String key : Arrays.asList("tag", "measurement", "source")) {
      DynamicInput.string(entry, key, label + "." + key, shape);
    }
    if (entry.has("delay_seconds")
        && DynamicInput.number(entry, "delay_seconds", label + ".delay_seconds", shape) < 0) {
      throw new DynamicInput.InvalidField(label + ".delay_seconds must not be negative", shape);
    }
    return entry;
  }

  /**
   * Checks that the alarm limits rise from lowLow to highHigh, and that the alarm can clear between them.
   *
   * @param entry alarm definition
   */
  private static void checkAlarm(JsonObject entry) {
    String tag = entry.get("tag").getAsString();
    double previous = Double.NEGATIVE_INFINITY;
    double highestLow = Double.NEGATIVE_INFINITY;
    double lowestHigh = Double.POSITIVE_INFINITY;
    for (String limit : LIMITS) {
      if (!entry.has(limit)) {
        continue;
      }
      double value = DynamicInput.number(entry, limit, ALARMS + "." + limit, ALARM_SHAPE);
      if (value <= previous) {
        throw new DynamicInput.InvalidField(ALARMS + ": the limits of " + tag + " must rise from lowLow to highHigh",
            ALARM_SHAPE);
      }
      previous = value;
      if (limit.startsWith("low")) {
        highestLow = value;
      } else {
        lowestHigh = Math.min(lowestHigh, value);
      }
    }
    if (previous == Double.NEGATIVE_INFINITY) {
      throw new DynamicInput.InvalidField(ALARMS + ": " + tag + " has no limit", ALARM_SHAPE);
    }
    double deadband = entry.has("deadband") ? DynamicInput.number(entry, "deadband", ALARMS + ".deadband", ALARM_SHAPE)
        : 0.0;
    if (deadband < 0.0 || deadband >= lowestHigh - highestLow) {
      throw new DynamicInput.InvalidField(
          ALARMS + ": the deadband of " + tag + " must be zero or more, and smaller than the normal range",
          ALARM_SHAPE);
    }
  }

  /**
   * Checks that a trip has one limit and names its valves.
   *
   * @param entry trip definition
   */
  private static void checkTrip(JsonObject entry) {
    String tag = entry.get("tag").getAsString();
    if (entry.has("low") == entry.has("high")) {
      throw new DynamicInput.InvalidField(TRIPS + ": give either low or high for " + tag, TRIP_SHAPE);
    }
    String limit = entry.has("low") ? "low" : "high";
    DynamicInput.number(entry, limit, TRIPS + "." + limit, TRIP_SHAPE);
    JsonArray valves = DynamicInput.array(entry, "close", TRIPS + ".close", TRIP_SHAPE);
    if (valves.size() == 0) {
      throw new DynamicInput.InvalidField(TRIPS + ".close of " + tag + " has no valve", TRIP_SHAPE);
    }
    for (JsonElement valve : valves) {
      if (!valve.isJsonPrimitive()) {
        throw new DynamicInput.InvalidField(TRIPS + ".close must hold valve names", TRIP_SHAPE);
      }
    }
  }

  /**
   * Builds the native alarm configuration.
   *
   * @param entry checked alarm definition
   * @param unit unit of the transmitter
   * @return configuration
   */
  private static AlarmConfig alarmConfig(JsonObject entry, String unit) {
    return AlarmConfig.builder().lowLowLimit(optional(entry, "lowLow")).lowLimit(optional(entry, "low"))
        .highLimit(optional(entry, "high")).highHighLimit(optional(entry, "highHigh"))
        .deadband(entry.has("deadband") ? entry.get("deadband").getAsDouble() : 0.0)
        .delay(entry.has("delay_seconds") ? entry.get("delay_seconds").getAsDouble() : 0.0).unit(unit).build();
  }

  /**
   * Reads a number that can be left out.
   *
   * @param entry definition
   * @param key field name
   * @return value or null
   */
  private static Double optional(JsonObject entry, String key) {
    return entry.has(key) ? Double.valueOf(entry.get(key).getAsDouble()) : null;
  }

  /**
   * Tests every trip at an accepted sample. A trip acts on the next interval.
   *
   * @param time sample time in seconds
   */
  void sample(double time) {
    for (Trip trip : trips) {
      if (trip.demanded(time)) {
        for (ThrottlingValve valve : trip.valves) {
          if (latched.add(valve)) {
            DynamicValveEvents.close(valve);
          }
        }
      }
    }
  }

  /**
   * Gets the valves that a trip has closed. No other command may move them.
   *
   * @return live set of latched valves
   */
  Set<ThrottlingValve> latchedValves() {
    return latched;
  }

  /** Records the actual opening of the valves of each trip. */
  void record() {
    for (Trip trip : trips) {
      for (ThrottlingValve valve : trip.valves) {
        trip.openings.getAsJsonArray(valve.getName()).add(valve.getPercentValveOpening());
      }
    }
  }

  /**
   * Adds the alarm events and the trip results.
   *
   * @param data dynamic result
   */
  void addResults(JsonObject data) {
    if (!alarms.isEmpty()) {
      JsonObject result = new JsonObject();
      result.add("events", alarmEvents());
      result.add("activeAtEnd", activeAlarms());
      data.add("alarms", result);
    }
    if (!trips.isEmpty()) {
      JsonArray result = new JsonArray();
      trips.forEach(trip -> result.add(trip.result()));
      data.add("trips", result);
    }
  }

  /**
   * Lists every alarm that was raised or cleared, in the order of time.
   *
   * @return alarm events
   */
  private JsonArray alarmEvents() {
    JsonArray events = new JsonArray();
    for (AlarmEvent event : process.getAlarmManager().getHistory()) {
      MeasurementDeviceInterface transmitter = alarms.get(event.getSource());
      if (transmitter != null) {
        JsonObject row = new JsonObject();
        row.addProperty("time_seconds", event.getTimestamp() - startTime);
        row.addProperty("tag", event.getSource());
        row.addProperty("level", levelName(event.getLevel()));
        row.addProperty("event", event.getType().name());
        row.addProperty("value", event.getValue());
        row.addProperty("unit", transmitter.getUnit());
        events.add(row);
      }
    }
    return events;
  }

  /**
   * Lists the alarms that are active after the last step.
   *
   * @return tag and level of each alarm
   */
  private JsonArray activeAlarms() {
    JsonArray active = new JsonArray();
    for (AlarmStatusSnapshot alarm : process.getAlarmManager().getActiveAlarms()) {
      if (alarms.containsKey(alarm.getSource())) {
        JsonObject row = new JsonObject();
        row.addProperty("tag", alarm.getSource());
        row.addProperty("level", levelName(alarm.getLevel()));
        active.add(row);
      }
    }
    return active;
  }

  /**
   * Gives the field name of an alarm level, so that an event can be compared with the request.
   *
   * @param level native alarm level
   * @return lowLow, low, high or highHigh
   */
  private static String levelName(AlarmLevel level) {
    switch (level) {
    case LOLO:
      return "lowLow";
    case LO:
      return "low";
    case HI:
      return "high";
    default:
      return "highHigh";
    }
  }

  /**
   * One latched trip.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class Trip {
    /** Checked input definition for this trip. */
    private final JsonObject definition;
    /** Measurement device monitored by the trip. */
    private final MeasurementDeviceInterface transmitter;
    /** Valves closed when the trip is demanded. */
    private final List<ThrottlingValve> valves;
    /** Whether the trip uses a high limit rather than a low limit. */
    private final boolean high;
    /** Configured trip threshold. */
    private final double limit;
    /** Required time beyond the threshold before tripping, in seconds. */
    private final double delay;
    /** Recorded opening history for each controlled valve. */
    private final JsonObject openings = new JsonObject();
    /** Time when the transmitter first crossed the trip threshold. */
    private Double demandTime;
    /** Time when the trip latched, or null when not tripped. */
    private Double tripTime;
    /** Transmitter value when the trip latched. */
    private double tripValue;

    /**
     * Creates an armed trip.
     *
     * @param definition checked definition
     * @param transmitter own transmitter of the trip
     * @param valves valves to close
     */
    Trip(JsonObject definition, MeasurementDeviceInterface transmitter, List<ThrottlingValve> valves) {
      this.definition = definition;
      this.transmitter = transmitter;
      this.valves = valves;
      high = definition.has("high");
      limit = definition.get(high ? "high" : "low").getAsDouble();
      delay = definition.has("delay_seconds") ? definition.get("delay_seconds").getAsDouble() : 0.0;
      valves.forEach(valve -> openings.add(valve.getName(), new JsonArray()));
    }

    /**
     * Tests the limit and the delay. The delay counts from the first sample past the limit, and starts again when the
     * value comes back before it has ended.
     *
     * @param time sample time in seconds
     * @return true from the moment of the trip
     */
    boolean demanded(double time) {
      if (tripTime != null) {
        return true;
      }
      double value = transmitter.getMeasuredValue();
      if (!Double.isFinite(value)) {
        throw new IllegalStateException("Trip " + transmitter.getName() + " has a measurement that is not finite");
      }
      if (high ? value < limit : value > limit) {
        demandTime = null;
        return false;
      }
      if (demandTime == null) {
        demandTime = time;
      }
      if (time - demandTime < delay - TIME_TOLERANCE) {
        return false;
      }
      tripTime = time;
      tripValue = value;
      return true;
    }

    /**
     * Describes the trip after the run.
     *
     * @return result
     */
    JsonObject result() {
      JsonObject result = definition.deepCopy();
      result.addProperty("unit", transmitter.getUnit());
      result.addProperty("tripped", tripTime != null);
      if (tripTime != null) {
        result.addProperty("limitReached_seconds", demandTime);
        result.addProperty("tripTime_seconds", tripTime);
        result.addProperty("valueAtTrip", tripValue);
      }
      result.add("opening_percent", openings);
      return result;
    }
  }
}

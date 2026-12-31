package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Reads the blocks of a runDynamic request and reports a wrong JSON shape with the field name and the right shape.
 *
 * <p>
 * Gson casts an element without a check, so a list in place of an object ends in a ClassCastException that names only
 * Java classes. Each reader here checks the element first and throws {@link InvalidField} instead.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class DynamicInput {
  /** Fields that runDynamic reads beside the process definition. */
  private static final List<String> FIELDS = Collections
      .unmodifiableList(Arrays.asList("processJson", "duration_seconds", "timeStep_seconds", "tuning",
          "boundarySchedule", "events", "initialLevels", "dynamicPreparation", "antiSurgeSystems"));

  /** Fields that belong in the process definition, where they are read. */
  private static final List<String> PROCESS_FIELDS = Collections
      .unmodifiableList(Arrays.asList("controlPhilosophy", "highPressureTrip"));

  /** Free text that a caller may add to a request. It does not change the calculation. */
  private static final List<String> NOTES = Collections
      .unmodifiableList(Arrays.asList("name", "description", "title", "comment", "notes"));

  /** Controller types that can be tuned. */
  static final List<String> TUNING_FIELDS = Collections
      .unmodifiableList(Arrays.asList("pressure", "level", "flow", "temperature"));

  /** Value series of a feed schedule. */
  private static final List<String> SCHEDULE_SERIES = Collections
      .unmodifiableList(Arrays.asList("time_seconds", "pressure_bara", "massFlow_kg_h"));

  /** Input-shape guidance for a scheduled feed boundary. */
  private static final String SCHEDULE_SHAPE = "Give one object with a feed stream name and lists of equal length, "
      + "for example {\"stream\": \"feed\", \"time_seconds\": [0, 120], \"massFlow_kg_h\": [60000, 30000]}.";

  /** Input-shape guidance for controller tuning settings. */
  private static final String TUNING_SHAPE = "Give an object with kp and ti for each controller type, for example "
      + "{\"pressure\": {\"kp\": 1.0, \"ti\": 50.0}}. The types are pressure, level, flow and temperature.";

  /** Input-shape guidance for transient valve events. */
  private static final String EVENTS_SHAPE = "Give a list, for example "
      + "[{\"time_seconds\": 30, \"unit\": \"XV\", \"action\": \"close\"}].";

  /** Utility class. */
  private DynamicInput() {
  }

  /** A request field with a missing value or a wrong JSON shape. */
  static final class InvalidField extends IllegalArgumentException {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;
    /** Suggested valid shape for the invalid field. */
    private final String remediation;

    /**
     * Creates the error.
     *
     * @param message what is wrong, with the field name
     * @param remediation the shape to use
     */
    InvalidField(String message, String remediation) {
      super(message);
      this.remediation = remediation;
    }

    /**
     * Gets the shape to use.
     *
     * @return advice for the reply
     */
    String getRemediation() {
      return remediation;
    }
  }

  /**
   * Checks the blocks of a request before the steady-state solve, so that a typing error costs no calculation time.
   *
   * <p>
   * A field with the value null counts as left out. The schedule is rewritten to the form with parallel lists.
   * </p>
   *
   * @param input request, changed in place
   */
  static void normalize(JsonObject input) {
    for (String field : new ArrayList<String>(input.keySet())) {
      if (input.get(field).isJsonNull()) {
        input.remove(field);
      }
    }
    for (String field : Arrays.asList("duration_seconds", "timeStep_seconds")) {
      if (input.has(field) && !input.get(field).isJsonPrimitive()) {
        throw wrongShape(input.get(field), field, "a finite number", "Give the time in seconds, for example 60.");
      }
    }
    if (input.has("boundarySchedule")) {
      input.add("boundarySchedule", schedule(input.get("boundarySchedule")));
    }
    if (input.has("tuning")) {
      checkTuning(object(input, "tuning", "tuning", TUNING_SHAPE));
    }
    if (input.has("events")) {
      for (JsonElement event : array(input, "events", "events", EVENTS_SHAPE)) {
        requireObject(event, "events entry", EVENTS_SHAPE);
      }
    }
    if (input.has("initialLevels")) {
      DynamicInitialLevels.checkShape(input);
    }
    if (input.has("dynamicPreparation")) {
      object(input, "dynamicPreparation", "dynamicPreparation",
          "Give an object, for example {\"autoSize\": true, \"proposeControls\": true}.");
    }
    if (input.has("antiSurgeSystems")) {
      antiSurgeSystems(input);
    }
  }

  /**
   * Checks the tuning of each controller type.
   *
   * @param tuning tuning block
   */
  private static void checkTuning(JsonObject tuning) {
    for (String type : TUNING_FIELDS) {
      if (tuning.has(type)) {
        JsonObject gains = object(tuning, type, "tuning." + type, TUNING_SHAPE);
        number(gains, "kp", "tuning." + type + ".kp", TUNING_SHAPE);
        number(gains, "ti", "tuning." + type + ".ti", TUNING_SHAPE);
      }
    }
  }

  /**
   * Reads the anti-surge systems of a request or of a process definition.
   *
   * @param owner object with the field
   * @return the systems
   */
  static JsonArray antiSurgeSystems(JsonObject owner) {
    return array(owner, "antiSurgeSystems", "antiSurgeSystems",
        "Give a list, for example [{\"name\": \"Export\", \"stages\": [{\"compressor\": \"K-101\", ...}]}].");
  }

  /**
   * Names every field that the run does not read.
   *
   * @param input request
   * @param warnings receives one text for each field
   */
  static void warnUnusedFields(JsonObject input, JsonArray warnings) {
    for (String field : input.keySet()) {
      if (PROCESS_FIELDS.contains(field)) {
        warnings.add("'" + field + "' was not used, because it stands beside processJson. Put it inside processJson.");
      } else if (!FIELDS.contains(field) && !NOTES.contains(field)) {
        warnings.add("'" + field + "' is not a field of runDynamic and was not used. The fields are "
            + String.join(", ", FIELDS) + ".");
      }
    }
    if (input.has("tuning")) {
      warnUnused(input.getAsJsonObject("tuning"), "tuning", TUNING_FIELDS, warnings);
    }
    if (input.has("boundarySchedule")) {
      List<String> known = new ArrayList<String>(SCHEDULE_SERIES);
      known.add("stream");
      warnUnused(input.getAsJsonObject("boundarySchedule"), "boundarySchedule", known, warnings);
    }
  }

  /**
   * Names the unread fields of one block.
   *
   * @param block block to check
   * @param label name of the block
   * @param known fields that are read
   * @param warnings receives one text for each field
   */
  private static void warnUnused(JsonObject block, String label, List<String> known, JsonArray warnings) {
    for (String field : block.keySet()) {
      if (!known.contains(field) && !NOTES.contains(field)) {
        warnings.add("'" + label + "." + field + "' is not a known field and was not used. The fields are "
            + String.join(", ", known) + ".");
      }
    }
  }

  /**
   * Refuses an entry with an unknown field. Used where a misspelled field would change the study without notice.
   *
   * @param entry entry to check
   * @param label path of the entry
   * @param known fields that are read
   * @param shape the right shape
   */
  static void requireKnownFields(JsonObject entry, String label, List<String> known, String shape) {
    for (String field : entry.keySet()) {
      if (!known.contains(field) && !NOTES.contains(field)) {
        throw new InvalidField(
            label + "." + field + " is not a known field. The fields are " + String.join(", ", known), shape);
      }
    }
  }

  /**
   * Reads a feed schedule in either form: one object with parallel lists, or a list with one object for each point.
   *
   * @param element submitted schedule
   * @return object with parallel lists
   */
  private static JsonObject schedule(JsonElement element) {
    JsonObject schedule = element.isJsonArray() ? schedulePoints(element.getAsJsonArray())
        : requireObject(element, "boundarySchedule", SCHEDULE_SHAPE);
    string(schedule, "stream", "boundarySchedule.stream", SCHEDULE_SHAPE);
    for (String series : SCHEDULE_SERIES) {
      if (schedule.has(series) || "time_seconds".equals(series)) {
        JsonArray values = array(schedule, series, "boundarySchedule." + series, SCHEDULE_SHAPE);
        for (JsonElement value : values) {
          requireNumber(value, "boundarySchedule." + series, SCHEDULE_SHAPE);
        }
      }
    }
    return schedule;
  }

  /**
   * Turns a list of points into parallel lists.
   *
   * <p>
   * All points must describe the same stream and give the same quantities. A quantity that is missing in some points is
   * refused, because a guess for the gap would change the disturbance without notice. The stream name can be left out
   * after the first point.
   * </p>
   *
   * @param points submitted points
   * @return object with parallel lists
   */
  private static JsonObject schedulePoints(JsonArray points) {
    if (points.size() == 0) {
      throw new InvalidField("boundarySchedule has no points", SCHEDULE_SHAPE);
    }
    JsonObject first = requireObject(points.get(0), "boundarySchedule[0]", SCHEDULE_SHAPE);
    JsonObject schedule = first.deepCopy();
    for (String series : SCHEDULE_SERIES) {
      if (first.has(series)) {
        schedule.add(series, new JsonArray());
      }
    }
    for (int i = 0; i < points.size(); i++) {
      String label = "boundarySchedule[" + i + "]";
      JsonObject point = requireObject(points.get(i), label, SCHEDULE_SHAPE);
      if (point.has("stream") && !point.get("stream").equals(first.get("stream"))) {
        throw new InvalidField(label + ".stream differs from the first point. One feed stream can be scheduled",
            SCHEDULE_SHAPE);
      }
      for (String field : point.keySet()) {
        if (!first.has(field)) {
          throw new InvalidField(label + "." + field + " is missing in the first point. Give it in every point",
              SCHEDULE_SHAPE);
        }
      }
      for (String series : SCHEDULE_SERIES) {
        if (first.has(series)) {
          number(point, series, label + "." + series, SCHEDULE_SHAPE);
          schedule.getAsJsonArray(series).add(point.get(series));
        }
      }
    }
    return schedule;
  }

  /**
   * Reads a required JSON object.
   *
   * @param parent object with the field
   * @param key field name
   * @param label field name for the message, with its path
   * @param shape the right shape
   * @return the object
   */
  static JsonObject object(JsonObject parent, String key, String label, String shape) {
    return requireObject(parent.get(key), label, shape);
  }

  /**
   * Checks that an element is a JSON object.
   *
   * @param element element, or null when it is missing
   * @param label field name for the message
   * @param shape the right shape
   * @return the object
   */
  static JsonObject requireObject(JsonElement element, String label, String shape) {
    if (element == null || !element.isJsonObject()) {
      throw wrongShape(element, label, "a JSON object", shape);
    }
    return element.getAsJsonObject();
  }

  /**
   * Reads a required JSON list.
   *
   * @param parent object with the field
   * @param key field name
   * @param label field name for the message, with its path
   * @param shape the right shape
   * @return the list
   */
  static JsonArray array(JsonObject parent, String key, String label, String shape) {
    JsonElement element = parent.get(key);
    if (element == null || !element.isJsonArray()) {
      throw wrongShape(element, label, "a JSON list", shape);
    }
    return element.getAsJsonArray();
  }

  /**
   * Reads a required name or other text.
   *
   * @param parent object with the field
   * @param key field name
   * @param label field name for the message, with its path
   * @param shape the right shape
   * @return the text
   */
  static String string(JsonObject parent, String key, String label, String shape) {
    JsonElement element = parent.get(key);
    if (element == null || !element.isJsonPrimitive()) {
      throw wrongShape(element, label, "a text", shape);
    }
    return element.getAsString();
  }

  /**
   * Reads a required finite number.
   *
   * @param parent object with the field
   * @param key field name
   * @param label field name for the message, with its path
   * @param shape the right shape
   * @return the number
   */
  static double number(JsonObject parent, String key, String label, String shape) {
    return requireNumber(parent.get(key), label, shape);
  }

  /**
   * Checks that an element is a finite number. A number written as text is accepted, as Gson does.
   *
   * @param element element, or null when it is missing
   * @param label field name for the message
   * @param shape the right shape
   * @return the number
   */
  private static double requireNumber(JsonElement element, String label, String shape) {
    double value = Double.NaN;
    if (element != null && element.isJsonPrimitive()) {
      try {
        value = element.getAsDouble();
      } catch (NumberFormatException e) {
        value = Double.NaN;
      }
    }
    if (!Double.isFinite(value)) {
      throw wrongShape(element, label, "a finite number", shape);
    }
    return value;
  }

  /**
   * Describes a wrong shape.
   *
   * @param element submitted element, or null when it is missing
   * @param label field name
   * @param expected the expected kind
   * @param shape the right shape
   * @return error to throw
   */
  private static InvalidField wrongShape(JsonElement element, String label, String expected, String shape) {
    String given;
    if (element == null || element.isJsonNull()) {
      given = "it is missing";
    } else if (element.isJsonArray()) {
      given = "a list was given";
    } else if (element.isJsonObject()) {
      given = "an object was given";
    } else {
      given = "a single value was given";
    }
    return new InvalidField(label + " must be " + expected + "; " + given, shape);
  }
}

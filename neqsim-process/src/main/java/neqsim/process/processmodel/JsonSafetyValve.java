package neqsim.process.processmodel;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.valve.ReliefSizingBasis;
import neqsim.process.equipment.valve.ReliefSizingBasis.CaseType;
import neqsim.process.equipment.valve.ReliefSizingBasis.ReliefCase;
import neqsim.process.equipment.valve.SafetyValve;

/**
 * Reads and writes the relief cases of a {@link SafetyValve} in process JSON. An unknown field is an error, because a
 * misspelled input would otherwise give a valve that is sized for something else.
 *
 * @author ESOL
 * @version 1.0
 */
final class JsonSafetyValve {
  /** Property with the relief cases. */
  static final String RELIEF_SIZING = "reliefSizing";
  /** Joules per second in one kW. */
  private static final double W_PER_KW = 1000.0;
  /** Seconds in one hour. */
  private static final double SECONDS_PER_HOUR = 3600.0;
  /** Offset between degrees Celsius and kelvin. */
  private static final double KELVIN_AT_0_C = 273.15;
  /** Field for the highest allowable working pressure. */
  private static final String MAWP = "maximumAllowableWorkingPressure_bara";
  /** Field for the back pressure. */
  private static final String BACK_PRESSURE = "backPressure_bara";
  /** Field for the list of cases. */
  private static final String CASES = "cases";
  /** Field for the relief rate. */
  private static final String RELIEF_RATE = "reliefRate_kg_h";
  /** Field for the relieving temperature. */
  private static final String TEMPERATURE = "relievingTemperature_C";
  /** Field for the wetted area. */
  private static final String WETTED_AREA = "wettedArea_m2";
  /** Field for the heat input. */
  private static final String HEAT_INPUT = "heatInput_kW";
  /** Field for the drainage and firefighting credit. */
  private static final String DRAINAGE = "drainageAndFirefighting";
  /** Field for the protected vessel. */
  private static final String VESSEL = "vessel";

  /** Utility class. */
  private JsonSafetyValve() {
  }

  /**
   * Applies the settings that the general property setters do not cover.
   *
   * <p>
   * A valve with a set pressure is closed below it unless {@code closedBelowSetPressure} is given. Without a set
   * pressure, the steady-state valve passes its inlet stream as before.
   * </p>
   *
   * @param valve valve to configure, after wiring
   * @param properties properties of the unit
   * @param equipment all named units of the flowsheet
   * @throws IllegalArgumentException if the relief cases are not valid
   */
  static void configure(SafetyValve valve, JsonObject properties, Map<String, ProcessEquipmentInterface> equipment) {
    if (properties.has("pressureSpec") && !properties.has("closedBelowSetPressure")) {
      valve.setClosedBelowSetPressure(true);
    }
    if (!properties.has(RELIEF_SIZING)) {
      return;
    }
    if (!properties.has("pressureSpec")) {
      throw new IllegalArgumentException("reliefSizing needs the set pressure pressureSpec in bara");
    }
    valve.setReliefSizingBasis(read(properties.get(RELIEF_SIZING), equipment));
  }

  /**
   * Reads the relief cases.
   *
   * @param element value of {@code reliefSizing}
   * @param equipment all named units of the flowsheet
   * @return relief cases
   */
  private static ReliefSizingBasis read(JsonElement element, Map<String, ProcessEquipmentInterface> equipment) {
    JsonObject input = object(element, RELIEF_SIZING);
    requireKnownFields(input, Arrays.asList(MAWP, BACK_PRESSURE, CASES), RELIEF_SIZING);
    ReliefSizingBasis sizing = new ReliefSizingBasis();
    if (input.has(MAWP)) {
      sizing.setMaximumAllowableWorkingPressureBara(number(input, MAWP));
    }
    if (input.has(BACK_PRESSURE)) {
      sizing.setBackPressureBara(number(input, BACK_PRESSURE));
    }
    if (!input.has(CASES) || !input.get(CASES).isJsonArray() || input.getAsJsonArray(CASES).size() == 0) {
      throw new IllegalArgumentException("reliefSizing needs at least one entry in cases");
    }
    for (JsonElement entry : input.getAsJsonArray(CASES)) {
      sizing.addCase(readCase(object(entry, CASES), equipment));
    }
    return sizing;
  }

  /**
   * Reads one relief case.
   *
   * @param input case definition
   * @param equipment all named units of the flowsheet
   * @return relief case
   */
  private static ReliefCase readCase(JsonObject input, Map<String, ProcessEquipmentInterface> equipment) {
    if (!input.has("type")) {
      throw new IllegalArgumentException("a relief case needs a type: fire, blockedOutlet or thermalExpansion");
    }
    CaseType type = CaseType.fromLabel(input.get("type").getAsString());
    requireKnownFields(input, fields(type), "relief case " + type.getLabel());
    ReliefCase reliefCase = new ReliefCase(input.has("name") ? input.get("name").getAsString() : type.getLabel(), type);
    if (input.has(TEMPERATURE)) {
      reliefCase.setRelievingTemperatureK(number(input, TEMPERATURE) + KELVIN_AT_0_C);
    }
    if (input.has(RELIEF_RATE)) {
      reliefCase.setReliefRateKgPerS(number(input, RELIEF_RATE) / SECONDS_PER_HOUR);
    }
    if (input.has(WETTED_AREA)) {
      reliefCase.setWettedAreaM2(number(input, WETTED_AREA));
    }
    if (input.has(HEAT_INPUT)) {
      reliefCase.setHeatInputW(number(input, HEAT_INPUT) * W_PER_KW);
    }
    if (input.has(DRAINAGE)) {
      if (!input.get(DRAINAGE).isJsonPrimitive() || !input.getAsJsonPrimitive(DRAINAGE).isBoolean()) {
        throw new IllegalArgumentException(DRAINAGE + " must be true or false");
      }
      reliefCase.setDrainageAndFirefighting(input.get(DRAINAGE).getAsBoolean());
    }
    if (input.has(VESSEL)) {
      String vessel = input.get(VESSEL).getAsString();
      if (!(equipment.get(vessel) instanceof Separator)) {
        throw new IllegalArgumentException("vessel '" + vessel + "' is not a separator in this process");
      }
      reliefCase.setVessel((Separator) equipment.get(vessel));
    }
    return reliefCase;
  }

  /**
   * Lists the fields that a case type uses.
   *
   * @param type case type
   * @return field names
   */
  private static List<String> fields(CaseType type) {
    switch (type) {
    case FIRE:
      return Arrays.asList("name", "type", TEMPERATURE, WETTED_AREA, DRAINAGE, VESSEL);
    case THERMAL_EXPANSION:
      return Arrays.asList("name", "type", TEMPERATURE, HEAT_INPUT);
    default:
      return Arrays.asList("name", "type", TEMPERATURE, RELIEF_RATE);
    }
  }

  /**
   * Writes the relief cases in the same form as they are read.
   *
   * @param sizing relief cases
   * @return value for {@code reliefSizing}
   */
  static JsonObject write(ReliefSizingBasis sizing) {
    JsonObject output = new JsonObject();
    addFinite(output, MAWP, sizing.getMaximumAllowableWorkingPressureBara());
    addFinite(output, BACK_PRESSURE, sizing.getBackPressureBara());
    JsonArray cases = new JsonArray();
    for (ReliefCase reliefCase : sizing.getCases()) {
      JsonObject entry = new JsonObject();
      entry.addProperty("name", reliefCase.getName());
      entry.addProperty("type", reliefCase.getType().getLabel());
      List<String> used = fields(reliefCase.getType());
      addFinite(entry, TEMPERATURE, reliefCase.getRelievingTemperatureK() - KELVIN_AT_0_C);
      if (used.contains(RELIEF_RATE)) {
        addFinite(entry, RELIEF_RATE, reliefCase.getReliefRateKgPerS() * SECONDS_PER_HOUR);
      }
      if (used.contains(HEAT_INPUT)) {
        addFinite(entry, HEAT_INPUT, reliefCase.getHeatInputW() / W_PER_KW);
      }
      if (used.contains(DRAINAGE)) {
        addFinite(entry, WETTED_AREA, reliefCase.getWettedAreaM2());
        entry.addProperty(DRAINAGE, reliefCase.isDrainageAndFirefighting());
        if (reliefCase.getVessel() != null) {
          entry.addProperty(VESSEL, reliefCase.getVessel().getName());
        }
      }
      cases.add(entry);
    }
    output.add(CASES, cases);
    return output;
  }

  /**
   * Adds a number that is set.
   *
   * @param target object to extend
   * @param key field name
   * @param value number, or NaN when not set
   */
  private static void addFinite(JsonObject target, String key, double value) {
    if (Double.isFinite(value)) {
      target.addProperty(key, value);
    }
  }

  /**
   * Checks that an element is an object.
   *
   * @param element element to check
   * @param label name for the message
   * @return the object
   */
  private static JsonObject object(JsonElement element, String label) {
    if (!element.isJsonObject()) {
      throw new IllegalArgumentException(label + " must hold a JSON object");
    }
    return element.getAsJsonObject();
  }

  /**
   * Reads a number.
   *
   * @param input object with the field
   * @param key field name, which ends with the unit
   * @return number
   */
  private static double number(JsonObject input, String key) {
    JsonElement value = input.get(key);
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
      throw new IllegalArgumentException(key + " must be a number in the unit of its name");
    }
    return value.getAsDouble();
  }

  /**
   * Rejects fields that would be ignored.
   *
   * @param input object to check
   * @param known fields that are used
   * @param label name for the message
   */
  private static void requireKnownFields(JsonObject input, List<String> known, String label) {
    for (String key : input.keySet()) {
      if (!known.contains(key)) {
        throw new IllegalArgumentException("unknown field '" + key + "' in " + label + ". Use " + known);
      }
    }
  }
}

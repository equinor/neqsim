package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Checks the input of the analysis {@code shutInRestart} before any calculation.
 *
 * <p>
 * The whole input is checked in one pass, and all missing and invalid fields are reported in one message. A caller who
 * does not know the field names therefore needs one call to learn them, and not one call for each field.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class ShutInRestartInput {
  /** Lower limit of a temperature in C. */
  private static final double ABSOLUTE_ZERO_C = -273.15;

  /** Fewest pipe sections. */
  private static final int MIN_SECTIONS = 3;

  /** Most pipe sections. */
  private static final int MAX_SECTIONS = 100;

  /**
   * One number in the input.
   *
   * @param name field name
   * @param meaning what the number is, for the message about a missing field
   * @param lowerLimit the value must be above this limit
   * @param required true when the analysis has no default for the field
   */
  private record NumberField(String name, String meaning, double lowerLimit, boolean required) {
  }

  /** All numbers that the analysis reads, in the order of the message. */
  private static final List<NumberField> NUMBERS = List.of(
      new NumberField("temperature_C", "fluid temperature at the inlet", ABSOLUTE_ZERO_C, true),
      new NumberField("pressure_bara", "inlet pressure", 0.0, true),
      new NumberField("flow_kg_s", "mass flow before the shut-in", 0.0, true),
      new NumberField("length_m", "pipe length", 0.0, true),
      new NumberField("internalDiameter_m", "inner diameter of the pipe", 0.0, true),
      new NumberField("sections", "number of pipe sections, 3 to 100", 0.0, true),
      new NumberField("ambientTemperature_C", "temperature around the pipe", ABSOLUTE_ZERO_C, true),
      new NumberField("overallUValue_W_m2K", "overall heat transfer coefficient", 0.0, true),
      new NumberField("shutIn_s", "duration of the shut-in", 0.0, true),
      new NumberField("restart_s", "duration of the restart", 0.0, true),
      new NumberField("restart_kg_s", "mass flow in the restart", 0.0, true),
      new NumberField("restartPressure_bara", "outlet pressure in the restart", 0.0, true),
      new NumberField("sample_s", "time between the reported profiles", 0.0, true),
      new NumberField("wax_C", "wax appearance temperature", ABSOLUTE_ZERO_C, true),
      new NumberField("hydrate_C", "fixed hydrate temperature", ABSOLUTE_ZERO_C, false),
      new NumberField("depressurizeTo_bara", "outlet pressure in the shut-in", 0.0, false),
      new NumberField("wallThickness_m", "wall thickness", 0.0, false),
      new NumberField("wallDensity_kg_m3", "density of the wall", 0.0, false),
      new NumberField("wallHeatCapacity_J_kgK", "heat capacity of the wall", 0.0, false));

  /** Names in {@code runPipeline}, and the name of the same quantity in this analysis. */
  private static final Map<String, String> PIPELINE_NAMES = Map.of("diameter_m", "internalDiameter_m",
      "heatTransferCoefficient_W_m2K", "overallUValue_W_m2K", "surfaceTemperature_C", "ambientTemperature_C");

  /** Utility class. */
  private ShutInRestartInput() {
  }

  /**
   * Checks the input and gives every field the name that the analysis reads.
   *
   * @param input input of the tool, which is not changed
   * @return copy of the input with the main field names and valid numbers
   * @throws InputProblemException if fields are missing or not valid, with all of them in the message
   */
  static JsonObject check(JsonObject input) {
    JsonObject checked = input.deepCopy();
    List<String> missing = new ArrayList<>();
    List<String> invalid = new ArrayList<>();
    renamePipelineFields(checked, invalid);

    JsonElement components = checked.get("components");
    if (isMissing(components)) {
      missing.add("components (composition map)");
    } else if (!components.isJsonObject() || components.getAsJsonObject().size() == 0) {
      invalid.add("components must be a map from component name to mole fraction");
    } else if (isMissing(checked.get("hydrate_C")) && !components.getAsJsonObject().has("water")) {
      invalid
          .add("components has no water, so the hydrate temperature cannot be calculated: add water or give hydrate_C");
    }
    for (NumberField field : NUMBERS) {
      JsonElement value = checked.get(field.name());
      if (isMissing(value)) {
        if (field.required()) {
          missing.add(field.name() + " (" + field.meaning() + ")");
        }
        checked.remove(field.name());
      } else {
        String problem = problemOf(field, value);
        if (problem != null) {
          invalid.add(problem);
        }
      }
    }
    if (!missing.isEmpty() || !invalid.isEmpty()) {
      throw problem(missing, invalid, checked.has("pipe"));
    }
    return checked;
  }

  /**
   * Replaces the names of {@code runPipeline}. A quantity that is given with both names is refused, because one of the
   * values would be ignored.
   *
   * @param input input to change
   * @param invalid list of problems to extend
   */
  private static void renamePipelineFields(JsonObject input, List<String> invalid) {
    for (Map.Entry<String, String> names : PIPELINE_NAMES.entrySet()) {
      if (!input.has(names.getKey())) {
        continue;
      }
      if (input.has(names.getValue())) {
        invalid.add(names.getKey() + " and " + names.getValue() + " are the same quantity, give only one of them");
      } else {
        input.add(names.getValue(), input.remove(names.getKey()));
      }
    }
  }

  /**
   * Checks one number.
   *
   * @param field expected number
   * @param value value in the input
   * @return the problem, or null when the value is valid
   */
  private static String problemOf(NumberField field, JsonElement value) {
    double number = numberOf(value);
    if (!Double.isFinite(number)) {
      return field.name() + " must be a finite number, not " + value;
    }
    if ("sections".equals(field.name())) {
      boolean valid = number == Math.rint(number) && number >= MIN_SECTIONS && number <= MAX_SECTIONS;
      return valid ? null
          : "sections must be a whole number from " + MIN_SECTIONS + " to " + MAX_SECTIONS + ", not " + value;
    }
    return number > field.lowerLimit() ? null
        : field.name() + " must be above " + field.lowerLimit() + ", not " + value;
  }

  /**
   * Reads a number, also when it is written as text.
   *
   * @param value value in the input
   * @return the number, or NaN when the value is no number
   */
  private static double numberOf(JsonElement value) {
    try {
      return value.isJsonPrimitive() ? value.getAsDouble() : Double.NaN;
    } catch (NumberFormatException e) {
      return Double.NaN;
    }
  }

  /**
   * Tells whether a field has no value.
   *
   * @param value value in the input, or null when the field is not there
   * @return true for a missing field and for a JSON null
   */
  private static boolean isMissing(JsonElement value) {
    return value == null || value.isJsonNull();
  }

  /**
   * Collects all problems in one exception.
   *
   * @param missing missing fields with their meaning
   * @param invalid sentences about the values that are not valid
   * @param hasPipe true when the input has a {@code pipe} object, as in {@code runPipeline}
   * @return exception to throw
   */
  private static InputProblemException problem(List<String> missing, List<String> invalid, boolean hasPipe) {
    List<String> sentences = new ArrayList<>();
    if (!missing.isEmpty()) {
      sentences.add("shutInRestart needs these missing fields: " + String.join(", ", missing));
    }
    sentences.addAll(invalid);
    if (hasPipe) {
      sentences.add("The fields in 'pipe' are not read, give them at the top level");
    }
    return new InputProblemException(String.join(". ", sentences) + ".",
        "Give the named fields at the top level of the input. getExample with category flow-assurance and name "
            + "shut-in-restart returns an input that runs.");
  }
}

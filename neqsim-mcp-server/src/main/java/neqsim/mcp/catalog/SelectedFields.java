package neqsim.mcp.catalog;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import neqsim.mcp.runners.StandardsRunner;

/**
 * Names the input fields that the selected calculation of a tool reads.
 *
 * <p>
 * Some tools have one input schema for several calculations. A field that is right for one of them has no effect in
 * another: a compressor has no orientation, and only ISO 6976 has a combustion reference temperature. This class reads
 * the field that selects the calculation, and returns the part of the schema that belongs to it.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class SelectedFields {
  /** Name of the flow assurance tool. */
  private static final String FLOW_ASSURANCE = "run_flow_assurance";

  /** Name of the PVT tool. */
  private static final String PVT = "run_pvt";

  /** Name of the standards tool. */
  private static final String STANDARD = "calculate_standard";

  /** Name of the equipment sizing tool. */
  private static final String SIZING = "size_equipment";

  /** Name of the reservoir tool. */
  private static final String RESERVOIR = "run_reservoir";

  /** Object with the options of a standard. */
  private static final String CONFIG = "standardConfig";

  /** Options that only the two editions of ISO 6976 read at the top level. */
  private static final List<String> ISO_6976 = Arrays.asList("volumeReferenceTemperature_C",
      "energyReferenceTemperature_C", "calculationType");

  /** Fields that only a separator has. */
  private static final List<String> SEPARATOR = Arrays.asList("orientation", "liquidRetentionTime_min");

  /** Fields that only a compressor has. */
  private static final List<String> COMPRESSOR = Arrays.asList("outletPressure_bara", "polytropicEfficiency");

  /**
   * Utility class.
   */
  private SelectedFields() {
  }

  /**
   * The fields of one calculation.
   *
   * @param properties schemas of the fields that the calculation reads at the top level
   * @param description the calculation as it is written in a message, such as {@code in the analysis erosion}
   */
  record Selection(JsonObject properties, String description) {
  }

  /**
   * Tells whether the input of a tool is read as it is written, and can depend on a selected calculation.
   *
   * @param toolName snake_case tool name
   * @return true for the tools of this class
   */
  static boolean covers(String toolName) {
    return Set.of(FLOW_ASSURANCE, PVT, STANDARD, SIZING, RESERVOIR).contains(toolName);
  }

  /**
   * Finds the fields of the calculation that the input selects.
   *
   * @param toolName snake_case tool name
   * @param input input of the tool
   * @param all schemas of all top-level fields of the tool
   * @return fields of the calculation, or null when the whole schema counts. That is so for an unknown calculation,
   * which the runner refuses, and for the PVT tool, where the runner itself refuses an option of another experiment
   */
  static Selection of(String toolName, JsonObject input, JsonObject all) {
    switch (toolName) {
    case FLOW_ASSURANCE:
      String analysis = text(input, "analysis");
      Set<String> read = FlowAssuranceFields.of(analysis);
      return read.isEmpty() ? null : new Selection(only(all, read), "in the analysis " + analysis);
    case STANDARD:
      String standard = text(input, "standard");
      return StandardsRunner.getSupportedStandards().contains(standard)
          ? new Selection(ofStandard(all, standard), "with the standard " + standard)
          : null;
    case RESERVOIR:
      String calculation = ReservoirFields.selected(input);
      Set<String> used = ReservoirFields.of(calculation);
      return used.isEmpty() ? null : new Selection(only(all, used), ReservoirFields.describe(calculation));
    case SIZING:
      String equipment = text(input, "equipmentType");
      if ("separator".equals(equipment)) {
        return new Selection(allExcept(all, COMPRESSOR), "for a separator");
      }
      return "compressor".equals(equipment) ? new Selection(allExcept(all, SEPARATOR), "for a compressor") : null;
    default:
      return null;
    }
  }

  /**
   * Reads a text field.
   *
   * @param input input of the tool
   * @param name field name
   * @return value, or an empty text when the field is missing or is no single value
   */
  static String text(JsonObject input, String name) {
    JsonElement value = input.get(name);
    return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
  }

  /**
   * Finds the fields of a standard. Each standard has its own options in {@code standardConfig}, and only ISO 6976 also
   * reads its options at the top level.
   *
   * @param all schemas of all fields
   * @param standard supported standard
   * @return schemas of the fields that this standard reads
   */
  private static JsonObject ofStandard(JsonObject all, String standard) {
    boolean iso6976 = standard.startsWith("ISO6976");
    Set<String> options = new LinkedHashSet<>();
    if (iso6976) {
      options.addAll(ISO_6976);
    }
    // An exclamation mark after the name tells that the option is required.
    StandardsRunner.getConfigFields(standard).forEach(field -> options.add(field.replace("!", "")));
    JsonObject config = all.getAsJsonObject(CONFIG).deepCopy();
    config.add("properties", only(config.getAsJsonObject("properties"), options));
    JsonObject fields = iso6976 ? only(all, all.keySet()) : allExcept(all, ISO_6976);
    fields.add(CONFIG, config);
    return fields;
  }

  /**
   * Keeps some of the fields.
   *
   * @param all schemas by field name
   * @param names fields to keep
   * @return schemas of the fields to keep
   */
  private static JsonObject only(JsonObject all, Set<String> names) {
    JsonObject kept = new JsonObject();
    for (String name : names) {
      kept.add(name, all.get(name));
    }
    return kept;
  }

  /**
   * Removes the fields of the other calculations.
   *
   * @param all schemas by field name
   * @param others fields that the selected calculation does not read
   * @return schemas of the remaining fields in the same order
   */
  private static JsonObject allExcept(JsonObject all, List<String> others) {
    JsonObject kept = only(all, all.keySet());
    others.forEach(kept::remove);
    return kept;
  }
}

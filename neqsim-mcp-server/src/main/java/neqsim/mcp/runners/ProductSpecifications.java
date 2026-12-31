package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.List;
import neqsim.mcp.model.ApiEnvelope;

/**
 * Published product limits that a product check can use by name, and the table with the result of a product check.
 *
 * <p>
 * The limits are a starting point for a study. The limits that apply to a product are those in its sales or transport
 * agreement.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
final class ProductSpecifications {
  /** Names of the sets of limits. */
  static final List<String> NAMES = Arrays.asList("easeeGasH", "northDakotaCrude");

  /** Fields of the specification record in a study. */
  private static final List<String> FIELDS = Arrays.asList("set", "path", "outletIndex", "leaveOut");

  /** Utility class. */
  private ProductSpecifications() {
  }

  /**
   * Adds the limits of a named set to the constraints of a study.
   *
   * @param study study definition, which is changed when it has a specification record
   * @throws IllegalArgumentException if the record has an unknown field, set or method, or no unit
   */
  static void expand(JsonObject study) {
    if (!study.has("specification")) {
      return;
    }
    if (!study.get("specification").isJsonObject()) {
      throw new IllegalArgumentException("Give specification as {set, path, outletIndex, leaveOut}. Sets: " + NAMES);
    }
    JsonObject specification = study.getAsJsonObject("specification");
    for (String field : specification.keySet()) {
      if (!FIELDS.contains(field)) {
        throw new IllegalArgumentException(
            "Unknown field '" + field + "' in specification. Allowed fields: " + String.join(", ", FIELDS));
      }
    }
    if (!specification.has("set") || !specification.has("path")) {
      throw new IllegalArgumentException("A specification needs set and path (the unit). Sets: " + NAMES);
    }
    JsonArray limits = limits(specification.get("set").getAsString());
    if (specification.has("leaveOut")) {
      for (JsonElement name : specification.getAsJsonArray("leaveOut")) {
        if (!removeMethod(limits, name.getAsString())) {
          throw new IllegalArgumentException("The set has no method " + name.getAsString());
        }
      }
    }
    JsonArray constraints = study.has("constraints") ? study.getAsJsonArray("constraints") : new JsonArray();
    for (JsonElement limit : limits) {
      limit.getAsJsonObject().add("path", specification.get("path"));
      if (specification.has("outletIndex")) {
        limit.getAsJsonObject().add("outletIndex", specification.get("outletIndex"));
      }
      constraints.add(limit);
    }
    study.add("constraints", constraints);
  }

  /**
   * Removes the limit with a method from a set.
   *
   * @param limits set of limits, which is changed
   * @param method method to remove
   * @return true when the set had the method
   */
  private static boolean removeMethod(JsonArray limits, String method) {
    for (int i = 0; i < limits.size(); i++) {
      if (method.equals(limits.get(i).getAsJsonObject().get("method").getAsString())) {
        limits.remove(i);
        return true;
      }
    }
    return false;
  }

  /**
   * Gives the limits of a set.
   *
   * @param name name of the set
   * @return constraints without a unit path
   */
  private static JsonArray limits(String name) {
    JsonArray limits = new JsonArray();
    if ("easeeGasH".equals(name)) {
      String source = "EASEE-gas CBP 2005-001, in ISO 13686:2013 annex H";
      // 13.60 and 15.81 kWh/m3 with combustion at 25 C, times 3.6 and 1.001 for combustion at 15 C.
      limits.add(limit("Gross Wobbe index", "ISO6976_WI_MJ_m3_0_15", 49.01, 56.97, source + ", 13.60 to 15.81 kWh/m3"));
      limits.add(limit("CO2", "CO2_molPct", Double.NaN, 2.5, source));
      limits.add(limit("Hydrocarbon dew point, highest at any pressure", "CCT_C", Double.NaN, -2.0,
          source + ", 1 to 70 bara"));
      JsonObject water = limit("Water dew point at 70 bara", "waterDew_C", Double.NaN, -8.0, source);
      water.addProperty("pressureBara", 70.0);
      limits.add(water);
    } else if ("northDakotaCrude".equals(name)) {
      JsonObject vapourPressure = limit("Vapour pressure VPCR4 at 37.8 C", "VPCR4_37_8Bara", Double.NaN, 0.9446,
          "North Dakota Industrial Commission order 25417 (2014), 13.7 psi");
      limits.add(vapourPressure);
    } else {
      throw new IllegalArgumentException("Unknown specification set '" + name + "'. Sets: " + NAMES);
    }
    return limits;
  }

  /**
   * Creates one named product constraint with optional minimum and maximum bounds.
   *
   * @param name display name of the constraint
   * @param method property-calculation identifier
   * @param min minimum allowed value, omitted when {@code NaN}
   * @param max maximum allowed value, omitted when {@code NaN}
   * @param source source and basis description for the constraint
   * @return JSON object containing the constraint metadata
   */
  private static JsonObject limit(String name, String method, double min, double max, String source) {
    JsonObject limit = new JsonObject();
    limit.addProperty("name", name);
    limit.addProperty("method", method);
    if (!Double.isNaN(min)) {
      limit.addProperty("min", min);
    }
    if (!Double.isNaN(max)) {
      limit.addProperty("max", max);
    }
    limit.addProperty("description", source);
    return limit;
  }

  /**
   * Writes the answer of a product check: is the product on specification, and one row for each limit.
   *
   * <p>
   * A limit whose property could not be calculated does not hide the others. The product is off specification if one
   * limit is broken, whatever the missing ones are. It is on specification only if every limit was calculated and met.
   * Otherwise {@code onSpec} is left out.
   * </p>
   *
   * @param study validated study without variables
   * @param result result of the study, with one evaluated point
   */
  static void report(JsonObject study, JsonObject result) {
    JsonObject point = result.getAsJsonArray("history").get(0).getAsJsonObject();
    if (point.has("error") || !point.has("readings")) {
      result.addProperty("error", "The product could not be checked");
      return;
    }
    JsonArray table = new JsonArray();
    JsonArray notCalculated = new JsonArray();
    JsonArray basisWarnings = new JsonArray();
    boolean broken = false;
    boolean unknown = false;
    for (JsonElement element : point.getAsJsonArray("readings")) {
      JsonObject reading = element.getAsJsonObject();
      JsonObject row = tableRow(reading);
      table.add(row);
      broken = broken || "fail".equals(row.get("result").getAsString());
      if (reading.has("sampleBasisWarning")) {
        basisWarnings.add(reading.get("sampleBasisWarning"));
        unknown = unknown
            || "screening only".equals(row.get("result").getAsString()) && (reading.has("min") || reading.has("max"));
      }
      if (reading.has("notCalculated")) {
        notCalculated.add(reading.get("notCalculated"));
        unknown = unknown || reading.has("min") || reading.has("max");
      }
    }
    if (table.size() > 0 && notCalculated.size() == table.size() && !broken) {
      result.addProperty("error", "The product could not be checked");
      result.add("reason", notCalculated.get(0));
      result.remove("constraintSummary");
      if (basisWarnings.size() > 0) {
        result.add("specificationTable", table);
        result.add("warnings", basisWarnings);
      }
      return;
    }
    result.addProperty("status", "success");
    for (String field : new String[] {"error", "reason", "constraintSummary"}) {
      result.remove(field);
    }
    if (FlowsheetStudyRequest.hasLimit(study)) {
      addConclusion(result, broken, unknown);
    }
    if (basisWarnings.size() > 0) {
      notCalculated.addAll(basisWarnings);
    }
    if (notCalculated.size() > 0) {
      result.add("warnings", notCalculated);
    }
    if (basisWarnings.size() > 0 && !broken && !unknown) {
      result.add("qualityGate", ApiEnvelope.qualityGate("warning", "Confirm vapour pressure sample basis", true));
    }
    result.add("specificationTable", table);
    if (study.has("specification")
        && "easeeGasH".equals(study.getAsJsonObject("specification").get("set").getAsString())) {
      result.addProperty("notChecked",
          "Relative density, sulphur components and oxygen are in the published set, " + "but not checked here");
    }
  }

  /**
   * Writes one limit with its value and result.
   *
   * @param reading reading of the study, with a value or with the reason why there is none
   * @return row with the result pass, fail, read only or not calculated
   */
  private static JsonObject tableRow(JsonObject reading) {
    JsonObject row = new JsonObject();
    row.add("name", reading.has("name") ? reading.get("name") : reading.get("method"));
    for (String field : new String[] {"path", "outletIndex", "method", "pressureBara", "value", "lowestPossibleValue",
        "lowestPossibleValueBasis", "unit", "min", "max", "sourcePhaseCount", "sourceHasGas", "sampleBasis",
        "sampleBasisWarning"}) {
      if (reading.has(field)) {
        row.add(field, reading.get(field));
      }
    }
    double margin = FlowsheetStudy.smallestSlack(reading);
    if (Double.isInfinite(margin)) {
      row.addProperty("result", reading.has("notCalculated") ? "not calculated"
          : reading.has("sourceHasGas") && reading.get("sourceHasGas").getAsBoolean() ? "screening only" : "read only");
    } else {
      row.addProperty("margin", margin);
      row.addProperty("result", margin < 0.0 ? "fail" : "pass");
    }
    if (reading.has("notCalculated")) {
      row.add("note", reading.get("notCalculated"));
    }
    if (reading.has("description")) {
      row.add("source", reading.get("description"));
    }
    return row;
  }

  /**
   * Writes the conclusion, and a quality gate that does not say passed for a product that is not on specification.
   *
   * @param result result of the study
   * @param broken true if at least one limit is broken
   * @param unknown true if at least one limit has no value
   */
  private static void addConclusion(JsonObject result, boolean broken, boolean unknown) {
    if (broken || !unknown) {
      result.addProperty("onSpec", !broken);
    }
    result.addProperty("specificationResult",
        broken ? "off specification" : unknown ? "not fully checked" : "on specification");
    if (broken) {
      result.add("qualityGate", ApiEnvelope.qualityGate("warning", "The product is off specification", true));
    } else if (unknown) {
      result.add("qualityGate", ApiEnvelope.qualityGate("warning", "Some limits could not be checked", true));
    }
  }
}

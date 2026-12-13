package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.JsonProcessBuilder;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Deterministic bounded screening for single-area process JSON. Every trial has independent state.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class FlowsheetStudy {
  /** Utility class. */
  private FlowsheetStudy() {
  }

  /**
   * Runs a Cartesian search or one evaluation with no variables.
   *
   * @param json study definition
   * @return compact result and rejected candidates
   */
  public static String run(String json) {
    JsonObject input = JsonParser.parseString(json).getAsJsonObject();
    JsonObject model = input.getAsJsonObject("model");
    JsonArray vars = input.has("variables") ? input.getAsJsonArray("variables") : new JsonArray();
    if (model == null || !model.has("process")
        || (input.has("algorithm") && !"grid".equals(input.get("algorithm").getAsString()))) {
      throw new IllegalArgumentException("Expected single-area model and grid algorithm");
    }
    if (vars.size() > 0 && (!input.has("objective") || input.getAsJsonArray("objective").size() == 0))
      throw new IllegalArgumentException("Expected nonempty objective");
    if (vars.size() == 0 && (!input.has("constraints") || input.getAsJsonArray("constraints").size() == 0))
      throw new IllegalArgumentException("Supply product checks");
    int count = 1;
    java.util.Set<String> keys = new java.util.HashSet<String>();
    for (JsonElement v : vars) {
      JsonObject spec = v.getAsJsonObject();
      int n = spec.get("points").getAsInt();
      String path = spec.get("path").getAsString();
      if (!keys.add(path) || n < 2 || n > 256 / count || n != spec.get("points").getAsDouble()
          || !(number(spec, "min") < number(spec, "max"))) {
        throw new IllegalArgumentException(
            "Use unique paths, finite increasing bounds and 2–256 grid points (256 trials maximum)");
      }
      property(model, path);
      count *= n;
    }
    JsonObject result = new JsonObject();
    JsonArray history = new JsonArray();
    result.add("history", history);
    if (input.has("utilities")) {
      JsonObject utilities = input.getAsJsonObject("utilities").deepCopy();
      if (!utilities.has("status"))
        utilities.addProperty("status", "assumed");
      if (!utilities.get("status").getAsString().matches("assumed|confirmed"))
        throw new IllegalArgumentException("Unknown utility status");
      result.add("utilities", utilities);
    }
    double best = Double.POSITIVE_INFINITY;
    for (int i = 0; i < count; i++) {
      JsonObject trial = model.deepCopy();
      JsonObject row = new JsonObject();
      history.add(row);
      JsonArray bounds = new JsonArray();
      row.add("atBounds", bounds);
      JsonObject settings = new JsonObject();
      row.add("settings", settings);
      int index = i;
      for (JsonElement v : vars) {
        JsonObject spec = v.getAsJsonObject();
        String path = spec.get("path").getAsString();
        int n = spec.get("points").getAsInt();
        int k = index % n;
        index /= n;
        double x = number(spec, "min") + (number(spec, "max") - number(spec, "min")) * k / (n - 1);
        if (k == 0 || k == n - 1)
          bounds.add(path);
        JsonArray value = property(trial, path);
        value.set(0, new com.google.gson.JsonPrimitive(x));
        settings.add(path, value);
      }
      try {
        if (!JsonParser.parseString(Validator.validate(trial.toString())).getAsJsonObject().get("valid").getAsBoolean())
          throw new IllegalArgumentException("Invalid process definition");
        SimulationResult simulation = JsonProcessBuilder.buildAndRun(trial.toString());
        ProcessSystem process = simulation.getProcessSystem();
        if (!simulation.getWarnings().isEmpty()) {
          throw new IllegalArgumentException("Review simulation warnings: " + simulation.getWarnings().get(0));
        }
        if (!simulation.isSuccess() || !simulation.getErrors().isEmpty() || process == null || !process.solved()
            || !process.getRunStatus().isSuccess() || !process.getRunStatus().isCompleted()
            || SimulationResult.buildMassBalanceEvidence(process).get("failedUnitCount").getAsInt() > 0) {
          throw new IllegalArgumentException("Incomplete simulation or failed balance");
        }
        JsonArray active = new JsonArray();
        row.add("activeConstraints", active);
        JsonArray readings = new JsonArray();
        row.add("readings", readings);
        boolean feasible = true;
        if (input.has("constraints")) {
          for (JsonElement element : input.getAsJsonArray("constraints")) {
            JsonObject spec = element.getAsJsonObject();
            double actual = measure(process, spec);
            JsonObject reading = spec.deepCopy();
            reading.addProperty("value", actual);
            readings.add(reading);
            for (String side : new String[] {"min", "max"}) {
              if (spec.has(side)) {
                double limit = number(spec, side);
                double slack = (actual - limit) * ("min".equals(side) ? 1 : -1);
                reading.addProperty(side + "Slack", slack);
                if (slack < 0)
                  feasible = false;
                if (Math.abs(slack) <= 1e-7 * Math.max(1, Math.abs(limit)))
                  active.add(spec.get("path"));
              }
            }
          }
        }
        double score = 0;
        JsonArray contributions = new JsonArray();
        row.add("contributions", contributions);
        if (input.has("objective")) {
          for (JsonElement element : input.getAsJsonArray("objective")) {
            JsonObject spec = element.getAsJsonObject();
            double actual = measure(process, spec);
            double weight = spec.has("priceKey")
                ? number(input.getAsJsonObject("utilities"), spec.get("priceKey").getAsString())
                : number(spec, "weight");
            if (!Double.isFinite(actual * weight))
              throw new IllegalArgumentException("Objective term overflow");
            JsonObject contribution = spec.deepCopy();
            contribution.addProperty("value", actual);
            contribution.addProperty("weighted", actual * weight);
            contributions.add(contribution);
            score += actual * weight;
          }
        } else if (vars.size() > 0)
          throw new IllegalArgumentException("Supply objective terms");
        if (!Double.isFinite(score))
          throw new IllegalArgumentException("Invalid objective");
        row.addProperty("objective", score);
        row.addProperty("feasible", feasible);
        if (feasible && score < best) {
          best = score;
          result.add("best", row);
        }
      } catch (Exception ex) {
        row.addProperty("feasible", false);
        row.addProperty("error", ex.toString());
      }
    }
    result.addProperty("status", result.has("best") ? "success" : "error");
    if (!result.has("best"))
      result.addProperty("error", "No feasible evaluated point");
    else if (result.getAsJsonObject("best").getAsJsonArray("atBounds").size() > 0)
      result.addProperty("warning", "Best sampled point lies on a variable bound. Review bounds before extrapolating.");
    return result.toString();
  }

  /**
   * Reads a required finite number.
   *
   * @param obj input record
   * @param key property
   * @return finite value
   */
  private static double number(JsonObject obj, String key) {
    if (obj == null || !obj.has(key) || !obj.getAsJsonPrimitive(key).isNumber()
        || !Double.isFinite(obj.get(key).getAsDouble()))
      throw new IllegalArgumentException("Missing or non-finite " + key);
    return obj.get(key).getAsDouble();
  }

  /**
   * Locates an existing numeric setting and preserves its units.
   *
   * @param model process definition
   * @param path unit.property
   * @return mutable property array
   */
  private static JsonArray property(JsonObject model, String path) {
    int dot = path.lastIndexOf('.');
    for (JsonElement e : model.getAsJsonArray("process")) {
      JsonObject unit = e.getAsJsonObject();
      if (dot > 0 && unit.get("name").getAsString().equals(path.substring(0, dot)) && unit.has("properties")) {
        JsonElement field = unit.getAsJsonObject("properties").get(path.substring(dot + 1));
        if (field != null && field.isJsonArray() && field.getAsJsonArray().size() == 2
            && field.getAsJsonArray().get(0).getAsJsonPrimitive().isNumber())
          return field.getAsJsonArray();
      }
    }
    throw new IllegalArgumentException("Expected existing [value,unit] at " + path);
  }

  /**
   * Reads a process variable or a named product property in fixed units.
   *
   * @param process solved flowsheet
   * @param spec measurement definition
   * @return value in requested units or units encoded in the method
   * @throws Exception on unresolved thermodynamics
   */
  private static double measure(ProcessSystem process, JsonObject spec) throws Exception {
    String path = spec.get("path").getAsString();
    double value;
    if (!spec.has("method")) {
      value = process.getAutomation().getVariableValue(path, spec.get("unit").getAsString());
    } else {
      ProcessEquipmentInterface u = process.getUnit(path);
      if (u == null)
        throw new IllegalArgumentException("Unknown unit " + path);
      String method = spec.get("method").getAsString();
      if ("shaftKW".equals(method))
        value = ((Compressor) u).getPower("kW");
      else if ("pressureRatio".equals(method)) {
        Compressor k = (Compressor) u;
        value = k.getOutletStream().getPressure("bara") / k.getInletStream().getPressure("bara");
      } else if ("dischargeC".equals(method))
        value = ((Compressor) u).getOutletStream().getTemperature("C");
      else if ("dutyKW".equals(method))
        value = Math.abs(((Heater) u).getDuty("kW"));
      else if ("reboilerKW".equals(method))
        value = Math.abs(((DistillationColumn) u).getReboiler().getDuty("kW"));
      else {
        StreamInterface s = u instanceof StreamInterface ? (StreamInterface) u
            : u.getOutletStreams().get(spec.has("outletIndex") ? spec.get("outletIndex").getAsInt() : 0);
        if (!(s.getFlowRate("kg/hr") > 0))
          throw new IllegalArgumentException("Empty product " + path);
        SystemInterface fluid = s.getFluid();
        if ((method.equals("HCdew_C") || method.equals("waterDew_C")) && number(spec, "pressureBara") <= 0)
          throw new IllegalArgumentException("Expected positive pressureBara");
        switch (method) {
        case "TVP37_8Bara":
          value = s.getTVP(37.8, "C", "bara");
          break;
        case "VPCR4_37_8Bara":
          value = s.getRVP(37.8, "C", "bara", "VPCR4");
          break;
        case "CCT_C":
          value = s.CCT("C");
          break;
        case "CCB_bara":
          value = s.CCB("bara");
          break;
        case "ISO6976_WI_MJ_m3_0_15":
          value = s.getWI("volume", 0, 15) / 1e6;
          break;
        case "CO2_molPct":
          value = fluid.hasComponent("CO2") ? 100 * fluid.getComponent("CO2").getz() : 0;
          break;
        case "flowKgHr":
          value = s.getFlowRate("kg/hr");
          break;
        case "HCdew_C":
          value = s.getHydrocarbonDewPoint("C", number(spec, "pressureBara"), "bara");
          break;
        case "waterDew_C":
          SystemInterface copy = fluid.clone();
          if (!copy.hasComponent("water"))
            throw new IllegalArgumentException("Missing water");
          copy.setPressure(number(spec, "pressureBara"), "bara");
          new ThermodynamicOperations(copy).waterDewPointTemperatureFlash();
          value = copy.getTemperature("C");
          break;
        default:
          throw new IllegalArgumentException("Unknown method " + method);
        }
        if ((method.contains("Bara") || method.contains("bara") || method.startsWith("ISO")) && !(value > 0))
          throw new IllegalArgumentException("Unresolved " + method);
      }
    }
    if (!Double.isFinite(value))
      throw new IllegalArgumentException("Unresolved " + path);
    return value;
  }
}

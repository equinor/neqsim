package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.stream.Stream;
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
  /** Pressures in bara where the hydrocarbon dew point is read when the phase envelope can not be completed. */
  private static final double[] DEW_POINT_PRESSURES = {10, 20, 30, 40, 50, 60, 70};

  /** Utility class. */
  private FlowsheetStudy() {
  }

  /** A product property that has no result, for a flowsheet that is solved. The other properties can still be read. */
  private static final class PropertyNotCalculatedException extends IllegalArgumentException {
    /** Serialization identifier for property-calculation failures. */
    private static final long serialVersionUID = 1L;

    /**
     * Names the property, the unit and the reason.
     *
     * @param property method or variable that was read
     * @param unit unit name
     * @param reason why there is no result
     * @param cause error from the calculation, or null
     */
    private PropertyNotCalculatedException(String property, String unit, String reason, Throwable cause) {
      super(property + " of " + unit + " could not be calculated: " + reason, cause);
    }
  }

  /**
   * Runs a Cartesian search or one evaluation with no variables.
   *
   * @param json study definition
   * @return compact result and rejected candidates
   */
  public static String run(String json) {
    JsonObject input = JsonParser.parseString(json).getAsJsonObject();
    ProductSpecifications.expand(input);
    FlowsheetStudyRequest.validate(input);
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
      JsonArray setting = property(model, path);
      // Bounds are written into the existing [value, unit] setting. Bounds in another unit would be misread.
      if (spec.has("unit") && !spec.get("unit").equals(setting.get(1))) {
        throw new IllegalArgumentException("Bounds of " + path + " use the unit of the model setting, " + setting.get(1)
            + ", not " + spec.get("unit"));
      }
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
    int invalidTrials = 0;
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
            || !process.getRunStatus().isSuccess() || !process.getRunStatus().isCompleted()) {
          throw new IllegalArgumentException("Incomplete simulation");
        }
        // An impossible point, such as a valve that raises the pressure, often has the best objective. Reject it here,
        // before the objective is read, so that it can not be chosen.
        SolvedProcessChecks checks = SolvedProcessChecks.of(process);
        if (!checks.isValid()) {
          row.addProperty("feasible", false);
          row.addProperty("error", checks.getSummary());
          row.add("issues", checks.issuesToJson());
          invalidTrials++;
          continue;
        }
        JsonArray active = new JsonArray();
        row.add("activeConstraints", active);
        JsonArray readings = new JsonArray();
        row.add("readings", readings);
        boolean feasible = true;
        if (input.has("constraints")) {
          for (JsonElement element : input.getAsJsonArray("constraints")) {
            JsonObject spec = element.getAsJsonObject();
            double actual;
            try {
              actual = measure(process, spec);
            } catch (PropertyNotCalculatedException ex) {
              // A product check reports the other limits. An optimum must meet every limit, so reject a grid point.
              if (vars.size() > 0)
                throw ex;
              readings.add(readingWithoutValue(process, spec, ex.getMessage()));
              feasible = false;
              continue;
            }
            JsonObject reading = spec.deepCopy();
            reading.addProperty("value", actual);
            reading.addProperty("unit", FlowsheetStudyRequest.reportedUnit(spec));
            readings.add(reading);
            // Whole-stream vapour pressure may be useful for screening but cannot certify a liquid product.
            if (vars.size() == 0 && addVapourPressureBasis(process, spec, reading)
                && (spec.has("min") || spec.has("max"))) {
              feasible = false;
              continue;
            }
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
        boolean utilitiesFeasible = evaluateObjective(input, process, row);
        feasible = feasible && utilitiesFeasible;
        double score = row.get("objective").getAsDouble();
        row.addProperty("feasible", feasible);
        if (feasible && score < best) {
          best = score;
          result.add("best", row);
        }
      } catch (PropertyNotCalculatedException ex) {
        row.addProperty("feasible", false);
        row.addProperty("error", ex.getMessage());
      } catch (Exception ex) {
        row.addProperty("feasible", false);
        row.addProperty("error", ex.toString());
      }
    }
    result.addProperty("status", result.has("best") ? "success" : "error");
    result.addProperty("invalidTrialCount", invalidTrials);
    if (!result.has("best")) {
      result.addProperty("error", "No feasible evaluated point");
      result.addProperty("reason", firstRejectionReason(history));
      if (FlowsheetStudyRequest.hasLimit(input))
        result.add("constraintSummary", summarizeConstraints(history));
    } else if (vars.size() == 0 && !FlowsheetStudyRequest.hasLimit(input))
      result.addProperty("warning", "Values were only read. No limit was given, so no product limit was checked.");
    else if (result.getAsJsonObject("best").getAsJsonArray("atBounds").size() > 0)
      result.addProperty("warning", "Best sampled point lies on a variable bound. Review bounds before extrapolating.");
    if (vars.size() == 0) {
      ProductSpecifications.report(input, result);
    }
    return result.toString();
  }

  /**
   * Shows which limits stopped a study without a feasible point, and how close the trials came.
   *
   * @param history evaluated trials. Trials that failed before all limits were read are left out
   * @return for each constraint the evaluated and failed trials, and the reading nearest to the allowed range
   */
  private static JsonArray summarizeConstraints(JsonArray history) {
    JsonArray summary = new JsonArray();
    for (JsonElement element : history) {
      JsonObject row = element.getAsJsonObject();
      if (row.has("error") || !row.has("readings"))
        continue;
      JsonArray readings = row.getAsJsonArray("readings");
      for (int i = 0; i < readings.size(); i++) {
        JsonObject reading = readings.get(i).getAsJsonObject();
        if (summary.size() <= i) {
          JsonObject entry = reading.deepCopy();
          for (String field : new String[] {"value", "minSlack", "maxSlack"})
            entry.remove(field);
          entry.addProperty("evaluatedTrials", 0);
          entry.addProperty("failedTrials", 0);
          summary.add(entry);
        }
        JsonObject entry = summary.get(i).getAsJsonObject();
        double slack = smallestSlack(reading);
        entry.addProperty("evaluatedTrials", entry.get("evaluatedTrials").getAsInt() + 1);
        if (slack < 0)
          entry.addProperty("failedTrials", entry.get("failedTrials").getAsInt() + 1);
        if (Double.isFinite(slack) && (!entry.has("closestSlack") || slack > entry.get("closestSlack").getAsDouble())) {
          entry.add("closestValue", reading.get("value"));
          entry.addProperty("closestSlack", slack);
        }
      }
    }
    return summary;
  }

  /**
   * Gives the distance from a reading to its nearest limit.
   *
   * @param reading measured value with slack for each limit
   * @return smallest slack, negative outside the limits and infinite without a limit
   */
  static double smallestSlack(JsonObject reading) {
    double slack = Double.POSITIVE_INFINITY;
    for (String side : new String[] {"minSlack", "maxSlack"}) {
      if (reading.has(side))
        slack = Math.min(slack, reading.get(side).getAsDouble());
    }
    return slack;
  }

  /**
   * Explains why a study found no feasible point.
   *
   * @param history evaluated trials, none of them feasible
   * @return message of the first trial that was rejected before its limits were compared, or a statement that the
   * limits were not met
   */
  private static String firstRejectionReason(JsonArray history) {
    for (JsonElement element : history) {
      JsonObject row = element.getAsJsonObject();
      if (row.has("error")) {
        return row.get("error").getAsString();
      }
    }
    return "No point met all constraints and utility approaches. See readings and contributions in history";
  }

  /**
   * Records the objective even when a terminal approach rules out the point.
   *
   * @param input study definition
   * @param process solved flowsheet
   * @param row trial results
   * @return whether every priced utility satisfies the requested approach
   * @throws Exception if a measurement cannot be resolved
   */
  private static boolean evaluateObjective(JsonObject input, ProcessSystem process, JsonObject row) throws Exception {
    boolean feasible = true;
    double score = 0;
    JsonArray contributions = new JsonArray();
    row.add("contributions", contributions);
    if (input.has("objective")) {
      for (JsonElement element : input.getAsJsonArray("objective")) {
        JsonObject spec = element.getAsJsonObject();
        double actual = measure(process, spec);
        JsonObject contribution = objectiveTerm(input, process, spec, actual);
        if (contribution.has("approachSlackK")) {
          double slack = contribution.get("approachSlackK").getAsDouble();
          if (slack < 0)
            feasible = false;
          if (Math.abs(slack) <= 1e-7)
            row.getAsJsonArray("activeConstraints").add(spec.get("path"));
        }
        contributions.add(contribution);
        score += contribution.get("weighted").getAsDouble();
      }
    }
    if (!Double.isFinite(score))
      throw new IllegalArgumentException("Invalid objective");
    row.addProperty("objective", score);
    return feasible;
  }

  /**
   * Prices one term, retaining numeric prices for studies without a thermal utility definition.
   *
   * @param input study definition
   * @param process solved flowsheet
   * @param spec objective term
   * @param actual measured value in the term's units
   * @return measured value, cost and optional temperature margins
   */
  private static JsonObject objectiveTerm(JsonObject input, ProcessSystem process, JsonObject spec, double actual) {
    JsonObject term = spec.deepCopy();
    term.remove("approachSlackK");
    term.remove("supplyApproachK");
    term.remove("returnApproachK");
    double weight;
    if (spec.has("priceKey")) {
      String key = spec.get("priceKey").getAsString();
      JsonObject utilities = input.getAsJsonObject("utilities");
      if (utilities != null && utilities.has(key) && utilities.get(key).isJsonObject()) {
        JsonObject utility = utilities.getAsJsonObject(key);
        weight = number(utility, "price");
        if (!spec.has("method") || !"dutyKW".equals(spec.get("method").getAsString())) {
          throw new IllegalArgumentException("Thermal utility " + key + " requires dutyKW");
        }
        Heater unit = (Heater) process.getUnit(spec.get("path").getAsString());
        if (unit.getClass() != Heater.class && unit.getClass() != Cooler.class)
          throw new IllegalArgumentException("Thermal utility requires a single-stream Heater or Cooler");
        thermalMargins(unit, utility, term);
      } else {
        weight = number(utilities, key);
      }
    } else {
      weight = number(spec, "weight");
    }
    if (!Double.isFinite(actual * weight))
      throw new IllegalArgumentException("Objective term overflow");
    term.addProperty("value", actual);
    term.addProperty("weighted", actual * weight);
    return term;
  }

  /**
   * Screens both countercurrent terminals. The supply meets the process outlet.
   *
   * @param unit solved heater or cooler
   * @param utility temperature and service definition
   * @param term contribution receiving terminal differences and limiting slack
   */
  private static void thermalMargins(Heater unit, JsonObject utility, JsonObject term) {
    String service = utility.has("service") ? utility.get("service").getAsString() : "";
    if (!"heating".equals(service) && !"cooling".equals(service))
      throw new IllegalArgumentException("Expected heating or cooling service");
    if (!utility.has("medium") || !utility.getAsJsonPrimitive("medium").isString()
        || utility.get("medium").getAsString().trim().isEmpty())
      throw new IllegalArgumentException("Expected utility medium");
    double sign = "heating".equals(service) ? 1 : -1;
    double supply = number(utility, "supplyC");
    double returned = number(utility, "returnC");
    double minimum = number(utility, "minApproachK");
    if (supply <= -273.15 || returned <= -273.15 || minimum < 0 || sign * (supply - returned) < 0)
      throw new IllegalArgumentException("Invalid utility temperatures or minimum approach");
    double duty = unit.getDuty("kW");
    if (sign * duty < 0)
      throw new IllegalArgumentException("Utility service contradicts signed duty for " + unit.getName());
    if (duty == 0)
      return;
    double atSupply = sign * (supply - unit.getOutletStream().getTemperature("C"));
    double atReturn = sign * (returned - unit.getInletStream().getTemperature("C"));
    double slack = Math.min(atSupply, atReturn) - minimum;
    if (!Double.isFinite(atSupply) || !Double.isFinite(atReturn) || !Double.isFinite(slack))
      throw new IllegalArgumentException("Unresolved utility approach for " + unit.getName());
    term.addProperty("supplyApproachK", atSupply);
    term.addProperty("returnApproachK", atReturn);
    term.addProperty("approachSlackK", slack);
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
      else
        value = streamProperty(productStream(process, spec), spec);
    }
    if (!Double.isFinite(value))
      throw new PropertyNotCalculatedException(spec.has("method") ? spec.get("method").getAsString() : "the variable",
          path, "the result is not a finite number", null);
    return spec.has("method") ? FlowsheetStudyRequest.toReportedUnit(spec, value) : value;
  }

  /**
   * Finds the stream that a product property is read from.
   *
   * @param process solved flowsheet
   * @param spec measurement definition with a method
   * @return the unit itself if it is a stream, else its outlet
   */
  private static StreamInterface productStream(ProcessSystem process, JsonObject spec) {
    String path = spec.get("path").getAsString();
    ProcessEquipmentInterface unit = process.getUnit(path);
    StreamInterface stream = unit instanceof StreamInterface ? (StreamInterface) unit
        : unit.getOutletStreams().get(spec.has("outletIndex") ? spec.get("outletIndex").getAsInt() : 0);
    if (!(stream.getFlowRate("kg/hr") > 0))
      throw new IllegalArgumentException("Empty product " + path);
    return stream;
  }

  /**
   * Records the source phase inventory for the two available vapour-pressure methods.
   *
   * @param process solved flowsheet
   * @param spec measurement definition
   * @param reading result row
   * @return true if gas is present and the reported whole-stream value cannot certify a liquid sample
   */
  private static boolean addVapourPressureBasis(ProcessSystem process, JsonObject spec, JsonObject reading) {
    if (!spec.has("method"))
      return false;
    String method = spec.get("method").getAsString();
    if (!"TVP37_8Bara".equals(method) && !"VPCR4_37_8Bara".equals(method))
      return false;
    SystemInterface fluid = productStream(process, spec).getFluid();
    boolean hasGas = fluid.hasPhaseType("gas");
    int phaseCount = fluid.getNumberOfPhases();
    reading.addProperty("sourcePhaseCount", phaseCount);
    reading.addProperty("sourceHasGas", hasGas);
    reading.addProperty("sampleBasis", "whole selected stream composition; no laboratory sample conditioning");
    if (hasGas) {
      reading.addProperty("sampleBasisWarning",
          "Source stream contains gas (" + phaseCount + " phase(s)). This whole-stream vapour pressure is screening "
              + "only; select a representative separated liquid sample before comparing a liquid-product limit.");
    } else if (phaseCount > 1) {
      reading.addProperty("sampleBasisWarning",
          "Source stream has " + phaseCount + " phases without gas. Confirm the whole-stream water and liquid "
              + "sample basis matches the specified method and product agreement.");
    }
    return hasGas;
  }

  /**
   * Reads a product property and names the property when it has no result.
   *
   * @param stream product with flow
   * @param spec measurement definition with a method
   * @return finite value in the unit of the method
   */
  private static double streamProperty(StreamInterface stream, JsonObject spec) {
    String method = spec.get("method").getAsString();
    String path = spec.get("path").getAsString();
    double value;
    try {
      value = calculateStreamProperty(stream, method, spec);
      boolean envelopeExtremum = "CCT_C".equals(method) || "CCB_bara".equals(method);
      if (envelopeExtremum && Double.isFinite(value) && stream instanceof Stream
          && ((Stream) stream).isCricondenEnvelopeAqueousSeparated()) {
        throw new IllegalStateException("the traced extremum excludes aqueous components from the product composition");
      }
    } catch (Exception ex) {
      throw new PropertyNotCalculatedException(method, path, ex.getMessage() == null ? ex.toString() : ex.getMessage(),
          ex);
    }
    // Pressures and heating values must also be positive. Some solvers give zero when they find no solution.
    boolean mustBePositive = method.contains("Bara") || method.contains("bara") || method.startsWith("ISO");
    if (!Double.isFinite(value) || mustBePositive && !(value > 0))
      throw new PropertyNotCalculatedException(method, path,
          method.startsWith("CC") ? "the phase envelope could not be completed" : "the solver found no solution", null);
    return value;
  }

  /**
   * Calculates a product property.
   *
   * @param s product with flow
   * @param method measurement method
   * @param spec measurement definition with the pressure of a dew point
   * @return value in the unit of the method, which can be NaN
   * @throws Exception on unresolved thermodynamics
   */
  private static double calculateStreamProperty(StreamInterface s, String method, JsonObject spec) throws Exception {
    switch (method) {
    case "TVP37_8Bara":
      return s.getTVP(37.8, "C", "bara");
    case "VPCR4_37_8Bara":
      return s.getRVP(37.8, "C", "bara", "VPCR4");
    case "CCT_C":
      return s.CCT("C");
    case "CCB_bara":
      return s.CCB("bara");
    case "ISO6976_WI_MJ_m3_0_15":
      return s.getWI("volume", 0, 15) / 1e6;
    case "CO2_molPct":
      SystemInterface fluid = s.getFluid();
      return fluid.hasComponent("CO2") ? 100 * fluid.getComponent("CO2").getz() : 0;
    case "flowKgHr":
      return s.getFlowRate("kg/hr");
    case "HCdew_C":
      return s.getHydrocarbonDewPoint("C", number(spec, "pressureBara"), "bara");
    case "waterDew_C":
      SystemInterface copy = s.getFluid().clone();
      if (!copy.hasComponent("water"))
        throw new IllegalArgumentException("Missing water. The fluid has no water component");
      copy.setPressure(number(spec, "pressureBara"), "bara");
      new ThermodynamicOperations(copy).waterDewPointTemperatureFlash();
      return copy.getTemperature("C");
    default:
      throw new IllegalArgumentException("Unknown method " + method);
    }
  }

  /**
   * Records a limit that could not be compared with a value.
   *
   * <p>
   * A missing cricondentherm can still prove that a gas is off specification. It is the highest hydrocarbon dew point
   * at any pressure, so it is not lower than the dew point at a single pressure. If one of these is above the limit,
   * the cricondentherm is too. The opposite is not proven, and such a limit stays without a result.
   * </p>
   *
   * @param process solved flowsheet
   * @param spec constraint
   * @param reason message of the failed calculation
   * @return reading without a value. It has a negative slack only when the limit is broken for certain
   */
  private static JsonObject readingWithoutValue(ProcessSystem process, JsonObject spec, String reason) {
    JsonObject reading = spec.deepCopy();
    reading.addProperty("unit", FlowsheetStudyRequest.reportedUnit(spec));
    reading.addProperty("notCalculated", reason);
    addVapourPressureBasis(process, spec, reading);
    if (!spec.has("method") || !"CCT_C".equals(spec.get("method").getAsString()))
      return reading;
    StreamInterface product = productStream(process, spec);
    double highest = Double.NEGATIVE_INFINITY;
    double atPressure = 0;
    for (double pressure : DEW_POINT_PRESSURES) {
      try {
        double dewPoint = product.getHydrocarbonDewPoint("C", pressure, "bara");
        if (Double.isFinite(dewPoint) && dewPoint > highest) {
          highest = dewPoint;
          atPressure = pressure;
        }
      } catch (RuntimeException noDewPoint) {
        // There is no dew point at this pressure, for example above the cricondenbar. The other pressures decide.
        continue;
      }
    }
    if (highest == Double.NEGATIVE_INFINITY)
      return reading;
    double lowestPossible = FlowsheetStudyRequest.toReportedUnit(spec, highest);
    reading.addProperty("lowestPossibleValue", lowestPossible);
    reading.addProperty("lowestPossibleValueBasis",
        "Highest hydrocarbon dew point of those at 10, 20 ... 70 bara, found at " + (int) atPressure + " bara");
    if (spec.has("max") && lowestPossible > number(spec, "max"))
      reading.addProperty("maxSlack", number(spec, "max") - lowestPossible);
    return reading;
  }
}

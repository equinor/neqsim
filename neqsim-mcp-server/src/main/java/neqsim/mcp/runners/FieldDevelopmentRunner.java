package neqsim.mcp.runners;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.mcp.model.ResultProvenance;
import neqsim.process.fielddevelopment.economics.CashFlowEngine;
import neqsim.process.fielddevelopment.economics.CashFlowEngine.AnnualCashFlow;
import neqsim.process.fielddevelopment.economics.CashFlowEngine.CashFlowResult;
import neqsim.process.fielddevelopment.economics.FiscalParameters;
import neqsim.process.fielddevelopment.economics.ProductionProfileGenerator;
import neqsim.process.fielddevelopment.economics.ProductionProfileGenerator.DeclineType;

/**
 * Stateless field development economics runner for MCP integration.
 *
 * <p>
 * Supports cash flow analysis with the fiscal regimes in {@code TaxModelRegistry}, production profile generation with
 * exponential/hyperbolic/harmonic decline, and breakeven analysis.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class FieldDevelopmentRunner {

  /** Shared Gson instance used to parse field development inputs and serialize results. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();

  /**
   * Private constructor — all methods are static.
   */
  private FieldDevelopmentRunner() {
  }

  /**
   * Runs a field development economics calculation from a JSON input.
   *
   * <p>
   * Supports two modes:
   * </p>
   * <ul>
   * <li>"cashflow" — full NPV/IRR/payback analysis with annual cash flow breakdown</li>
   * <li>"productionProfile" — generate decline curve production profiles</li>
   * </ul>
   *
   * @param json the JSON field development specification
   * @return a JSON string with the economics results
   */
  public static String run(String json) {
    if (json == null || json.trim().isEmpty()) {
      return errorJson("INPUT_ERROR", "JSON input is null or empty",
          "Provide a valid JSON field development specification");
    }

    JsonObject input;
    try {
      input = JsonParser.parseString(json).getAsJsonObject();
    } catch (Exception e) {
      return errorJson("JSON_PARSE_ERROR", "Failed to parse JSON: " + e.getMessage(), "Ensure the JSON is well-formed");
    }

    String mode = input.has("mode") ? input.get("mode").getAsString().toLowerCase() : "cashflow";

    switch (mode) {
    case "productionprofile":
      return runProductionProfile(input);
    case "cashflow":
    default:
      return runCashFlow(input);
    }
  }

  /**
   * Runs a full cash flow analysis.
   *
   * @param input the JSON input object
   * @return the cash flow results as JSON
   */
  private static String runCashFlow(JsonObject input) {
    long startTime = System.currentTimeMillis();
    try {
      // Validate the screening input before constructing or running the cash flow engine.
      double discountRate;
      try {
        discountRate = input.has("discountRate") ? nonnegativeNumber(input.get("discountRate")) : 0.08;
        if (discountRate > 1.0) {
          throw new IllegalArgumentException("Discount rate exceeds the screening range");
        }
      } catch (IllegalArgumentException ex) {
        return errorJson("INVALID_DISCOUNT_RATE", "discountRate must be a finite fraction from 0 to 1.",
            "Use 0.09 for 9%, not 9. This screening tool accepts nonnegative rates up to 100%.");
      }
      for (String field : new String[] {"oilPrice_usdPerBbl", "gasPrice_usdPerSm3", "nglPrice_usdPerBbl"}) {
        if (input.has(field)) {
          try {
            nonnegativeNumber(input.get(field));
          } catch (IllegalArgumentException ex) {
            return errorJson("INVALID_PRICE", field + " must be a finite nonnegative number.",
                "Supply a nonnegative commodity price in the units given by the field name.");
          }
        }
      }

      // --- Create cash flow engine ---
      String country = input.has("country") ? input.get("country").getAsString() : "NO";
      CashFlowEngine engine = new CashFlowEngine(country);

      if (input.has("capex")) {
        try {
          applyCapex(input.get("capex").getAsJsonObject(), engine);
        } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException ex) {
          return errorJson("INVALID_CAPEX",
              "CAPEX requires nonnegative finite amounts in a schedule or totalMusd and an integer year.",
              "Supply nonnegative investment costs in MUSD keyed by year or a total and its investment year.");
        }
      }

      // --- OPEX ---
      if (input.has("opex")) {
        JsonObject opex = input.getAsJsonObject("opex");
        if (opex.has("percentOfCapex")) {
          engine.setOpexPercentOfCapex(opex.get("percentOfCapex").getAsDouble());
        }
        if (opex.has("fixedPerYearMusd")) {
          engine.setFixedOpexPerYear(opex.get("fixedPerYearMusd").getAsDouble());
        }
        if (opex.has("variablePerBoe")) {
          engine.setVariableOpexPerBoe(opex.get("variablePerBoe").getAsDouble());
        }
        if (opex.has("startYear")) {
          engine.setFixedOpexStartYear(opex.get("startYear").getAsInt());
          engine.setOpexPercentStartYear(opex.get("startYear").getAsInt());
        }
      }

      // --- Prices ---
      if (input.has("oilPrice_usdPerBbl")) {
        engine.setOilPrice(input.get("oilPrice_usdPerBbl").getAsDouble());
      }
      if (input.has("gasPrice_usdPerSm3")) {
        engine.setGasPrice(input.get("gasPrice_usdPerSm3").getAsDouble());
      }
      if (input.has("nglPrice_usdPerBbl")) {
        engine.setNglPrice(input.get("nglPrice_usdPerBbl").getAsDouble());
      }
      if (input.has("gasTariff_usdPerSm3")) {
        engine.setGasTariff(input.get("gasTariff_usdPerSm3").getAsDouble());
      }
      if (input.has("oilTariff_usdPerBbl")) {
        engine.setOilTariff(input.get("oilTariff_usdPerBbl").getAsDouble());
      }

      // --- Production ---
      if (input.has("production")) {
        JsonObject prod = input.getAsJsonObject("production");
        if (prod.has("oil") || prod.has("gas")) {
          Map<Integer, Double> oilProfile = prod.has("oil") ? parseYearProfile(prod.getAsJsonObject("oil")) : null;
          Map<Integer, Double> gasProfile = prod.has("gas") ? parseYearProfile(prod.getAsJsonObject("gas")) : null;
          Map<Integer, Double> nglProfile = prod.has("ngl") ? parseYearProfile(prod.getAsJsonObject("ngl")) : null;
          engine.setProductionProfile(oilProfile, gasProfile, nglProfile);
        }
      }

      // --- Calculate ---
      CashFlowResult result = engine.calculate(discountRate);

      // --- Build response ---
      JsonObject data = new JsonObject();
      data.addProperty("npv_Musd", result.getNpv());
      List<String> notes = new ArrayList<String>();
      List<String> warnings = new ArrayList<String>();
      List<String> unused = unusedCashFlowInputs(input);
      JsonArray unusedInputs = new JsonArray();
      for (String field : unused) {
        unusedInputs.add(field);
        warnings.add("Input '" + field + "' was not used; check spelling and data.assumptions for defaults.");
      }
      data.add("unusedInputs", unusedInputs);
      addIfFound(data, "irr", result.getIrr(), warnings,
          "There is no internal rate of return. No root was found between -99% and 1000%.");
      if (result.hasSeveralRatesOfReturn()) {
        warnings.add("The project has more than one internal rate of return. The one nearest to the discount rate is "
            + "given. Use the NPV to compare projects.");
      }
      addIfFound(data, "paybackYears", result.getPaybackYears(), warnings,
          "There is no payback time. The cash flow never becomes positive in total.");
      data.addProperty("totalRevenue_Musd", result.getTotalRevenue());
      data.addProperty("totalCapex_Musd", result.getTotalCapex());
      data.addProperty("totalTax_Musd", result.getTotalTax());
      data.addProperty("projectDuration_years", result.getProjectDuration());
      data.addProperty("country", country);
      data.addProperty("discountRate", discountRate);
      data.addProperty("discountConvention", "endOfYear");
      data.addProperty("firstDiscountPeriod", 1);
      addFiscalTerms(data, engine, warnings);
      data.add("assumptions", listAssumptions(input, engine));
      double totalTariff = 0.0;
      double totalRoyalty = 0.0;
      double totalStateShare = 0.0;

      // Annual cash flows
      JsonArray cashflows = new JsonArray();
      for (AnnualCashFlow acf : result.getAnnualCashFlows()) {
        JsonObject row = new JsonObject();
        row.addProperty("year", acf.getYear());
        row.addProperty("grossRevenue_Musd", acf.getGrossRevenue());
        row.addProperty("tariff_Musd", acf.getTariff());
        row.addProperty("royalty_Musd", acf.getRoyalty());
        row.addProperty("stateProfitShare_Musd", acf.getStateProfitShare());
        totalTariff += acf.getTariff();
        totalRoyalty += acf.getRoyalty();
        totalStateShare += acf.getStateProfitShare();
        row.addProperty("capex_Musd", acf.getCapex());
        row.addProperty("opex_Musd", acf.getOpex());
        row.addProperty("depreciation_Musd", acf.getDepreciation());
        row.addProperty("corporateTax_Musd", acf.getCorporateTax());
        row.addProperty("petroleumTax_Musd", acf.getPetroleumTax());
        row.addProperty("totalTax_Musd", acf.getTotalTax());
        row.addProperty("afterTaxCashFlow_Musd", acf.getAfterTaxCashFlow());
        row.addProperty("cumulativeCashFlow_Musd", acf.getCumulativeCashFlow());
        row.addProperty("discountedCashFlow_Musd", acf.getDiscountedCashFlow());
        cashflows.add(row);
      }
      data.add("annualCashFlows", cashflows);
      data.addProperty("totalTariff_Musd", totalTariff);
      data.addProperty("totalRoyalty_Musd", totalRoyalty);
      data.addProperty("totalStateProfitShare_Musd", totalStateShare);

      // --- Breakeven prices ---
      if (input.has("calculateBreakeven") && input.get("calculateBreakeven").getAsBoolean()) {
        boolean hasOil = hasProduction(engine.getOilProductionProfile());
        addIfFound(data, "breakevenOilPrice_usdPerBbl", engine.calculateBreakevenOilPrice(discountRate),
            hasOil ? warnings : notes, "There is no break-even oil price: "
                + (hasOil ? "no oil price gives a net present value of zero." : "the project has no oil."));
        boolean hasGas = hasProduction(engine.getGasProductionProfile());
        addIfFound(data, "breakevenGasPrice_usdPerSm3", engine.calculateBreakevenGasPrice(discountRate),
            hasGas ? warnings : notes, "There is no break-even gas price: "
                + (hasGas ? "no gas price gives a net present value of zero." : "the project has no gas."));
      }

      JsonObject response = new JsonObject();
      response.addProperty("status", "success");
      response.add("data", data);

      ResultProvenance provenance = new ResultProvenance();
      provenance.setCalculationType("field development economics (NPV/IRR)");
      provenance.setConverged(true);
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      response.add("provenance", GSON.toJsonTree(provenance));
      JsonArray messages = new JsonArray();
      warnings.forEach(messages::add);
      notes.forEach(messages::add);
      response.add("warnings", messages);
      ApiEnvelope.applyStandardFields(response, "runFieldEconomics", provenance,
          ApiEnvelope.validationStatus(true, "economics", "Cash flow calculation completed"),
          ApiEnvelope.qualityGate(warnings.isEmpty() ? "passed" : "warning",
              warnings.isEmpty() ? "Cash flow calculation completed" : warnings.get(0), true));

      return GSON.toJson(response);
    } catch (Exception e) {
      return errorJson("ECONOMICS_ERROR", "Cash flow calculation failed: " + e.getMessage(),
          "Check CAPEX, production, and price inputs");
    }
  }

  /**
   * Identifies cash-flow inputs that the runner does not consume. Year keys inside schedules and production profiles
   * are data, not property names.
   *
   * @param input request
   * @return unused field paths
   */
  private static List<String> unusedCashFlowInputs(JsonObject input) {
    List<String> unused = new ArrayList<>();
    collectUnused(input, "",
        List.of("mode", "country", "discountRate", "capex", "opex", "oilPrice_usdPerBbl", "gasPrice_usdPerSm3",
            "nglPrice_usdPerBbl", "oilTariff_usdPerBbl", "gasTariff_usdPerSm3", "production", "calculateBreakeven"),
        unused);
    if (input.has("capex") && input.get("capex").isJsonObject()) {
      JsonObject capex = input.getAsJsonObject("capex");
      collectUnused(capex, "capex.", capex.has("schedule") ? List.of("schedule") : List.of("totalMusd", "year"),
          unused);
    }
    if (input.has("opex") && input.get("opex").isJsonObject()) {
      collectUnused(input.getAsJsonObject("opex"), "opex.",
          List.of("percentOfCapex", "fixedPerYearMusd", "variablePerBoe", "startYear"), unused);
    }
    if (input.has("production") && input.get("production").isJsonObject()) {
      JsonObject production = input.getAsJsonObject("production");
      collectUnused(production, "production.", List.of("oil", "gas", "ngl"), unused);
      if (production.has("ngl") && !production.has("oil") && !production.has("gas")) {
        unused.add("production.ngl");
      }
    }
    return unused;
  }

  /**
   * Records input keys that do not occur in a runner's consumed-field list.
   *
   * @param object JSON object at the relevant input level
   * @param prefix field path prefix
   * @param consumed recognized field names
   * @param unused output list
   */
  private static void collectUnused(JsonObject object, String prefix, List<String> consumed, List<String> unused) {
    for (String field : object.keySet()) {
      if (!consumed.contains(field)) {
        unused.add(prefix + field);
      }
    }
  }

  /**
   * Reads the investment schedule or amount before evaluating a forecast.
   *
   * @param capex capital expenditure input
   * @param engine cash flow engine
   */
  private static void applyCapex(JsonObject capex, CashFlowEngine engine) {
    if (capex.has("schedule")) {
      Map<Integer, Double> schedule = new HashMap<>();
      for (Map.Entry<String, JsonElement> entry : capex.getAsJsonObject("schedule").entrySet()) {
        schedule.put(Integer.parseInt(entry.getKey()), nonnegativeNumber(entry.getValue()));
      }
      engine.setCapexSchedule(schedule);
    } else {
      if (!capex.has("totalMusd") || !capex.has("year")) {
        throw new IllegalArgumentException("Incomplete single-year CAPEX");
      }
      int year;
      try {
        year = capex.get("year").getAsBigDecimal().intValueExact();
      } catch (ArithmeticException ex) {
        throw new IllegalArgumentException("CAPEX year must be an integer", ex);
      }
      engine.setCapex(nonnegativeNumber(capex.get("totalMusd")), year);
    }
  }

  /**
   * Reads a finite nonnegative JSON number without coercing strings or changing signs.
   *
   * @param value numeric input
   * @return parsed number
   */
  private static double nonnegativeNumber(JsonElement value) {
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
      throw new IllegalArgumentException("A numeric JSON value is required");
    }
    double amount = value.getAsDouble();
    if (!Double.isFinite(amount) || amount < 0.0) {
      throw new IllegalArgumentException("A finite nonnegative number is required");
    }
    return amount;
  }

  /**
   * Adds the name and the main terms of the fiscal regime.
   *
   * @param data result data
   * @param engine cash flow engine
   * @param warnings warnings about terms that are not calculated
   */
  private static void addFiscalTerms(JsonObject data, CashFlowEngine engine, List<String> warnings) {
    FiscalParameters terms = engine.getTaxModel().getParameters();
    JsonObject regime = new JsonObject();
    regime.addProperty("code", terms.getCountryCode());
    regime.addProperty("description", terms.getDescription());
    regime.addProperty("validFromYear", terms.getValidFromYear());
    regime.addProperty("corporateTaxRate", terms.getCorporateTaxRate());
    regime.addProperty("resourceTaxRate", terms.getResourceTaxRate());
    regime.addProperty("royaltyRate", terms.getRoyaltyRate());
    if (terms.isPscSystem()) {
      regime.addProperty("costRecoveryLimit", terms.getCostRecoveryLimit());
      regime.addProperty("stateShareOfProfit", terms.getProfitShareGovernment());
    }
    if (terms.isCashFlowResourceTax()) {
      regime.addProperty("lossRefundDelayYears", terms.getRefundDelayYears());
    }
    data.add("fiscalRegime", regime);
    if (terms.getStateParticipation() > 0.0) {
      warnings.add("The State participates with " + Math.round(100.0 * terms.getStateParticipation())
          + " % in this regime. The cash flow is for 100 % of the project");
    }
  }

  /**
   * Adds a result that does not always exist.
   *
   * @param data results
   * @param name name of the result
   * @param value value, or NaN when it does not exist
   * @param messages list that gets the reason when it does not exist
   * @param reason reason
   */
  private static void addIfFound(JsonObject data, String name, double value, List<String> messages, String reason) {
    if (Double.isFinite(value)) {
      data.addProperty(name, value);
    } else {
      messages.add(reason);
    }
  }

  /**
   * Lists the inputs that were not given, with the default value that was used.
   *
   * @param input request
   * @param engine cash flow engine after the inputs are set
   * @return default values by input name
   */
  private static JsonObject listAssumptions(JsonObject input, CashFlowEngine engine) {
    JsonObject defaults = new JsonObject();
    defaults.addProperty("oilPrice_usdPerBbl", engine.getOilPrice());
    defaults.addProperty("gasPrice_usdPerSm3", engine.getGasPrice());
    defaults.addProperty("nglPrice_usdPerBbl", engine.getNglPrice());
    defaults.addProperty("oilTariff_usdPerBbl", engine.getOilTariff());
    defaults.addProperty("gasTariff_usdPerSm3", engine.getGasTariff());
    defaults.addProperty("discountRate", 0.08);
    defaults.addProperty("country", engine.getCountryCode());
    defaults.keySet().removeAll(input.keySet());
    if (!input.has("opex") || !input.getAsJsonObject("opex").has("percentOfCapex")) {
      defaults.addProperty("opex.percentOfCapex", engine.getOpexPercentOfCapex());
    }
    return defaults;
  }

  /**
   * Checks if a product is produced.
   *
   * @param profile production by year
   * @return true when at least one year has production
   */
  private static boolean hasProduction(Map<Integer, Double> profile) {
    return profile.values().stream().anyMatch(volume -> volume > 0.0);
  }

  /**
   * Generates a production profile using decline curve analysis.
   *
   * @param input the JSON input object
   * @return the production profile as JSON
   */
  private static String runProductionProfile(JsonObject input) {
    long startTime = System.currentTimeMillis();
    try {
      ProductionProfileGenerator gen = new ProductionProfileGenerator();
      String declineTypeStr = input.has("declineType") ? input.get("declineType").getAsString().toUpperCase()
          : "EXPONENTIAL";
      double initialRate = input.has("initialRate_bblPerDay") ? input.get("initialRate_bblPerDay").getAsDouble()
          : 10000.0;
      double declineRate = input.has("annualDeclineRate") ? input.get("annualDeclineRate").getAsDouble() : 0.10;
      int startYear = input.has("startYear") ? input.get("startYear").getAsInt() : 2025;
      int totalYears = input.has("totalYears") ? input.get("totalYears").getAsInt() : 20;
      double economicLimit = input.has("economicLimit_bblPerDay") ? input.get("economicLimit_bblPerDay").getAsDouble()
          : 100.0;

      // Plateau
      boolean hasPlateau = input.has("plateauYears") && input.get("plateauYears").getAsInt() > 0;

      DeclineType declineType;
      switch (declineTypeStr) {
      case "HYPERBOLIC":
        declineType = DeclineType.HYPERBOLIC;
        break;
      case "HARMONIC":
        declineType = DeclineType.HARMONIC;
        break;
      default:
        declineType = DeclineType.EXPONENTIAL;
        break;
      }

      Map<Integer, Double> profile;
      if (hasPlateau) {
        int plateauYears = input.get("plateauYears").getAsInt();
        double bFactor = input.has("bFactor") ? input.get("bFactor").getAsDouble() : 0.5;
        profile = gen.generateWithPlateau(initialRate, plateauYears, declineRate, bFactor, declineType, startYear,
            totalYears, economicLimit);
      } else {
        switch (declineTypeStr) {
        case "HYPERBOLIC": {
          double bFactor = input.has("bFactor") ? input.get("bFactor").getAsDouble() : 0.5;
          profile = gen.generateHyperbolicDecline(initialRate, declineRate, bFactor, startYear, totalYears,
              economicLimit);
          break;
        }
        case "HARMONIC":
          profile = gen.generateHarmonicDecline(initialRate, declineRate, startYear, totalYears, economicLimit);
          break;
        default:
          profile = gen.generateExponentialDecline(initialRate, declineRate, startYear, totalYears, economicLimit);
          break;
        }
      }

      // Build result
      JsonObject data = new JsonObject();
      data.addProperty("declineType", declineTypeStr);
      data.addProperty("initialRate_bblPerDay", initialRate);
      data.addProperty("annualDeclineRate", declineRate);

      JsonArray years = new JsonArray();
      JsonArray volumes = new JsonArray();
      double totalVolume = 0;
      for (Map.Entry<Integer, Double> entry : profile.entrySet()) {
        years.add(entry.getKey());
        volumes.add(entry.getValue());
        totalVolume += entry.getValue();
      }
      data.add("years", years);
      data.add("annualVolumes_bbl", volumes);
      data.addProperty("totalVolume_bbl", totalVolume);
      data.addProperty("totalVolume_MMbbl", totalVolume / 1e6);

      JsonObject response = new JsonObject();
      response.addProperty("status", "success");
      response.add("data", data);

      ResultProvenance provenance = new ResultProvenance();
      provenance.setCalculationType("production profile (decline curve analysis)");
      provenance.setConverged(true);
      provenance.setComputationTimeMs(System.currentTimeMillis() - startTime);
      response.add("provenance", GSON.toJsonTree(provenance));

      return GSON.toJson(response);
    } catch (Exception e) {
      return errorJson("PROFILE_ERROR", "Production profile generation failed: " + e.getMessage(),
          "Check decline parameters");
    }
  }

  /**
   * Parses a JSON object of year:value pairs into a Map.
   *
   * @param obj the JSON object
   * @return the year-to-value map
   */
  private static Map<Integer, Double> parseYearProfile(JsonObject obj) {
    Map<Integer, Double> map = new HashMap<Integer, Double>();
    for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
      map.put(Integer.parseInt(entry.getKey()), entry.getValue().getAsDouble());
    }
    return map;
  }

  /**
   * Creates a standard error JSON string.
   *
   * @param code the error code
   * @param message the error message
   * @param remediation the fix suggestion
   * @return the error JSON string
   */
  private static String errorJson(String code, String message, String remediation) {
    JsonObject error = new JsonObject();
    error.addProperty("status", "error");
    JsonArray errors = new JsonArray();
    JsonObject err = new JsonObject();
    err.addProperty("code", code);
    err.addProperty("message", message);
    err.addProperty("remediation", remediation);
    errors.add(err);
    error.add("errors", errors);
    return GSON.toJson(error);
  }
}

package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;

/**
 * Tests for {@link FieldDevelopmentRunner}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class FieldDevelopmentRunnerTest {

  @Test
  void testNorwegianNCS() {
    String result = FieldDevelopmentRunner.run(ExampleCatalog.economicsNorwegianNCS());
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "NCS economics failed: " + result);
  }

  @Test
  void testDeclineCurve() {
    String result = FieldDevelopmentRunner.run(ExampleCatalog.economicsDeclineCurve());
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "Decline curve failed: " + result);
  }

  /** An incomplete CAPEX record must not be silently converted to a zero-investment forecast. */
  @Test
  void rejectsIncompleteCapexAtPreflightAndRuntime() {
    JsonObject input = JsonParser.parseString(ExampleCatalog.economicsNorwegianNCS()).getAsJsonObject();
    JsonObject capex = new JsonObject();
    capex.addProperty("totalMusd", 500.0);
    input.add("capex", capex);
    org.junit.jupiter.api.Assertions
        .assertFalse(neqsim.mcp.catalog.SchemaChecker.checkToolInput("run_field_economics", input).isEmpty());
    JsonObject response = JsonParser.parseString(FieldDevelopmentRunner.run(input.toString())).getAsJsonObject();
    assertEquals("error", response.get("status").getAsString());
    assertEquals("INVALID_CAPEX", response.getAsJsonArray("errors").get(0).getAsJsonObject().get("code").getAsString());

    capex.addProperty("year", 2026);
    org.junit.jupiter.api.Assertions
        .assertTrue(neqsim.mcp.catalog.SchemaChecker.checkToolInput("run_field_economics", input).isEmpty());
    assertEquals("success", JsonParser.parseString(FieldDevelopmentRunner.run(input.toString())).getAsJsonObject()
        .get("status").getAsString());
  }

  @Test
  void testNullInput() {
    String result = FieldDevelopmentRunner.run(null);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  /**
   * Runs a project of NeqSim-Colab issue 783.
   *
   * @param capex investment in MUSD
   * @param price field with the price of the product
   * @param product oil or gas
   * @param first production in the first year. It falls by 14 % per year
   * @return response
   */
  private static JsonObject project(double capex, String price, String product, double first) {
    StringBuilder production = new StringBuilder();
    for (int i = 0; i < 8; i++) {
      production.append(i == 0 ? "" : ",").append("'").append(2027 + i).append("':").append(first * Math.pow(0.86, i));
    }
    String json = "{'mode':'cashflow','country':'UK','capex':{'totalMusd':" + capex + ",'year':2026},"
        + "'opex':{'percentOfCapex':0.0,'fixedPerYearMusd':20,'variablePerBoe':5}," + price
        + ",'discountRate':0.08,'calculateBreakeven':true,'production':{'" + product + "':{" + production + "}}}";
    return JsonParser.parseString(FieldDevelopmentRunner.run(json.replace('\'', '"'))).getAsJsonObject();
  }

  /** The net present value must be zero at the break-even price, and a price without a product must not be given. */
  @Test
  void breakevenPricesGiveZeroNetPresentValue() {
    JsonObject good = project(500.0, "'oilPrice_usdPerBbl':70", "oil", 3.0e6);
    assertEquals("passed", good.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(67.98, good.getAsJsonObject("data").get("breakevenOilPrice_usdPerBbl").getAsDouble(), 0.02);
    assertEquals(0.090, good.getAsJsonObject("data").get("irr").getAsDouble(), 0.001);
    org.junit.jupiter.api.Assertions.assertFalse(good.getAsJsonObject("data").has("breakevenGasPrice_usdPerSm3"));

    JsonObject poor = project(4000.0, "'oilPrice_usdPerBbl':70", "oil", 3.0e6);
    double price = poor.getAsJsonObject("data").get("breakevenOilPrice_usdPerBbl").getAsDouble();
    assertEquals(411.5, price, 0.2);
    assertEquals(0.0, project(4000.0, "'oilPrice_usdPerBbl':" + price, "oil", 3.0e6).getAsJsonObject("data")
        .get("npv_Musd").getAsDouble(), 0.1);
    org.junit.jupiter.api.Assertions.assertTrue(poor.getAsJsonObject("data").get("irr").getAsDouble() < 0.0);
    assertEquals("warning", poor.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /** A project that never earns money has no rate of return. */
  @Test
  void projectWithoutIncomeHasNoRateOfReturn() {
    JsonObject result = project(900.0, "'gasPrice_usdPerSm3':0.25", "gas", 1.0e8);
    JsonObject data = result.getAsJsonObject("data");
    org.junit.jupiter.api.Assertions.assertFalse(data.has("irr"), data.toString());
    org.junit.jupiter.api.Assertions.assertFalse(data.has("paybackYears"));
    org.junit.jupiter.api.Assertions.assertFalse(data.has("breakevenOilPrice_usdPerBbl"));
    assertEquals(3.06, data.get("breakevenGasPrice_usdPerSm3").getAsDouble(), 0.02);
    org.junit.jupiter.api.Assertions
        .assertTrue(result.get("warnings").toString().contains("no internal rate of return"));
    org.junit.jupiter.api.Assertions.assertTrue(result.get("warnings").toString().contains("has no oil"));
  }

  private static JsonObject ncsReference() {
    JsonObject input = new JsonObject();
    input.addProperty("mode", "cashflow");
    input.addProperty("country", "NO");
    JsonObject capex = new JsonObject();
    capex.addProperty("totalMusd", 1200.0);
    capex.addProperty("year", 2027);
    input.add("capex", capex);
    JsonObject opex = new JsonObject();
    opex.addProperty("percentOfCapex", 0.0);
    opex.addProperty("fixedPerYearMusd", 60.0);
    opex.addProperty("variablePerBoe", 4.0);
    input.add("opex", opex);
    input.addProperty("oilPrice_usdPerBbl", 70.0);
    input.addProperty("gasPrice_usdPerSm3", 0.30);
    input.addProperty("discountRate", 0.08);
    JsonObject production = new JsonObject();
    JsonObject oil = new JsonObject();
    JsonObject gas = new JsonObject();
    for (int year = 2029; year <= 2038; year++) {
      oil.addProperty(Integer.toString(year), 8.0e6);
      gas.addProperty(Integer.toString(year), 1.2e9);
    }
    production.add("oil", oil);
    production.add("gas", gas);
    input.add("production", production);
    return input;
  }

  private static JsonObject run(JsonObject input) {
    return JsonParser.parseString(FieldDevelopmentRunner.run(input.toString())).getAsJsonObject();
  }

  private static void assertRejected(JsonObject input, String code, String field) {
    JsonObject response = run(input);
    assertEquals("error", response.get("status").getAsString(), response.toString());
    assertFalse(response.has("data"), "Invalid economics input must not publish cash flow");
    JsonObject error = response.getAsJsonArray("errors").get(0).getAsJsonObject();
    assertEquals(code, error.get("code").getAsString());
    assertTrue(error.get("message").getAsString().contains(field), error.toString());
  }

  @Test
  void rejectsAmbiguousOrInvalidDiscountRate() {
    for (String value : new String[] {"8", "9", "900", "-1.5", "-1.0", "-0.999", "-0.5", "1.01", "1e999", "null",
        "\"0.08\"", "[]"}) {
      JsonObject input = ncsReference();
      input.add("discountRate", JsonParser.parseString(value));
      assertRejected(input, "INVALID_DISCOUNT_RATE", "discountRate");
    }
  }

  @Test
  void rejectsNegativeOrNonfinitePricesAndInvestmentCosts() {
    for (String field : new String[] {"oilPrice_usdPerBbl", "gasPrice_usdPerSm3", "nglPrice_usdPerBbl"}) {
      for (String value : new String[] {"-0.3", "1e999", "\"70\"", "null"}) {
        JsonObject input = ncsReference();
        input.add(field, JsonParser.parseString(value));
        assertRejected(input, "INVALID_PRICE", field);
      }
    }
    for (String capex : new String[] {"{\"totalMusd\":-1200,\"year\":2027}", "{\"schedule\":{\"2027\":-1200}}",
        "{\"totalMusd\":1e999,\"year\":2027}", "{\"schedule\":{\"2027\":1e999}}"}) {
      JsonObject input = ncsReference();
      input.add("capex", JsonParser.parseString(capex));
      assertRejected(input, "INVALID_CAPEX", "CAPEX");
    }
  }

  /** The field name says percent, but the value is a fraction. 4 would charge four times the investment per year. */
  @Test
  void refusesPercentageGivenAsShareOfCapex() {
    JsonObject input = ncsReference();
    JsonObject opex = new JsonObject();
    opex.addProperty("percentOfCapex", 4.0);
    input.add("opex", opex);
    assertRejected(input, "ECONOMICS_ERROR", "fraction");
  }

  @Test
  void validCashFlowsRetainTheirEndOfYearDiscountConvention() {
    double[] rates = {0.0, 0.08, 0.20, 1.0};
    // Replayed from the unchanged engine with the bundled fiscal parameter resource.
    double[] expected = {1376.5292747009164, 611.4750964966054, 87.79050523819826, -364.87305835891027};
    for (int i = 0; i < rates.length; i++) {
      JsonObject input = ncsReference();
      input.addProperty("discountRate", rates[i]);
      JsonObject response = run(input);
      assertEquals("success", response.get("status").getAsString(), response.toString());
      JsonObject data = response.getAsJsonObject("data");
      assertEquals("endOfYear", data.get("discountConvention").getAsString());
      assertEquals(1, data.get("firstDiscountPeriod").getAsInt());
      assertEquals(9200.0, data.get("totalRevenue_Musd").getAsDouble(), 1e-6);
      double npv = 0.0;
      int period = 1;
      for (JsonElement row : data.getAsJsonArray("annualCashFlows")) {
        double cash = row.getAsJsonObject().get("afterTaxCashFlow_Musd").getAsDouble();
        npv += cash / Math.pow(1.0 + rates[i], period++);
      }
      assertEquals(npv, data.get("npv_Musd").getAsDouble(), 1e-8);
      assertEquals(expected[i], npv, 0.001);
    }
  }

  @Test
  void schemaDocumentsScreeningBounds() {
    JsonObject fields = JsonParser.parseString(neqsim.mcp.catalog.SchemaCatalog.fieldEconomicsInputSchema())
        .getAsJsonObject().getAsJsonObject("properties");
    assertEquals(0, fields.getAsJsonObject("discountRate").get("minimum").getAsInt());
    assertEquals(1, fields.getAsJsonObject("discountRate").get("maximum").getAsInt());
    assertEquals(0, fields.getAsJsonObject("gasPrice_usdPerSm3").get("minimum").getAsInt());
    assertTrue(fields.has("calculateBreakeven"));
    assertTrue(fields.getAsJsonObject("production").getAsJsonObject("properties").has("oil"));
    assertTrue(fields.getAsJsonObject("opex").getAsJsonObject("properties").has("startYear"));
    assertTrue(fields.has("declineType"));
  }

  @Test
  void warnsWhenMisspelledPriceUsesDefault() {
    JsonObject input = ncsReference();
    input.remove("oilPrice_usdPerBbl");
    input.addProperty("oilPrice_usdPerBarrel", 70.0);
    JsonObject response = run(input);
    assertEquals("success", response.get("status").getAsString());
    assertEquals("warning", response.getAsJsonObject("qualityGate").get("verdict").getAsString());
    JsonObject data = response.getAsJsonObject("data");
    assertEquals(1, data.getAsJsonArray("unusedInputs").size());
    assertEquals("oilPrice_usdPerBarrel", data.getAsJsonArray("unusedInputs").get(0).getAsString());
    assertTrue(response.getAsJsonArray("warnings").toString().contains("oilPrice_usdPerBarrel"));
    assertEquals(75.0, data.getAsJsonObject("assumptions").get("oilPrice_usdPerBbl").getAsDouble(), 0.0);
    input.remove("oilPrice_usdPerBarrel");
    JsonObject omitted = run(input).getAsJsonObject("data");
    assertEquals(omitted.get("npv_Musd").getAsDouble(), data.get("npv_Musd").getAsDouble(), 1e-9);
    assertEquals(662.091, data.get("npv_Musd").getAsDouble(), 0.001);
    assertEquals(0, omitted.getAsJsonArray("unusedInputs").size());
    JsonObject correct = run(ncsReference());
    assertEquals("passed", correct.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(611.4750964966054, correct.getAsJsonObject("data").get("npv_Musd").getAsDouble(), 0.001);
    assertEquals(0.2359, correct.getAsJsonObject("data").get("irr").getAsDouble(), 0.0001);
    assertEquals(0, correct.getAsJsonObject("data").getAsJsonArray("unusedInputs").size());
  }

  @Test
  void identifiesUnusedNestedFieldsWithoutWarningOnCalendarYearKeys() {
    JsonObject input = ncsReference();
    input.getAsJsonObject("opex").addProperty("fixedPerYearMUSD", 99.0);
    input.getAsJsonObject("production").add("oill", new JsonObject());
    JsonObject capex = input.getAsJsonObject("capex");
    JsonObject schedule = new JsonObject();
    schedule.addProperty("2027", 1200.0);
    capex.add("schedule", schedule);
    JsonObject response = run(input);
    assertEquals("warning", response.getAsJsonObject("qualityGate").get("verdict").getAsString());
    String unused = response.getAsJsonObject("data").getAsJsonArray("unusedInputs").toString();
    assertTrue(unused.contains("opex.fixedPerYearMUSD"));
    assertTrue(unused.contains("production.oill"));
    assertTrue(unused.contains("capex.totalMusd"));
    assertTrue(unused.contains("capex.year"));
    assertFalse(unused.contains("2027"));
    assertFalse(unused.contains("2029"));
    assertEquals(611.4750964966054, response.getAsJsonObject("data").get("npv_Musd").getAsDouble(), 0.001);
  }
}

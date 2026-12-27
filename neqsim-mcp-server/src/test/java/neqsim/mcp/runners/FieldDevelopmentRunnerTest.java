package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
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
}

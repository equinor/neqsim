package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;

/**
 * A completed engineering review can find a failed requirement without a numerical failure.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ReviewVerdictTest {
  /** A dry line that passes the review also passes the standard response gate. */
  @Test
  void dryMaterialsCasePasses() {
    String result = MaterialsReviewRunner.run("{\"materialsRegister\":[{\"tag\":\"DRY-1\","
        + "\"existingMaterial\":\"Carbon Steel\",\"service\":{\"temperature_C\":45,\"co2_mole_fraction\":0.03,"
        + "\"free_water\":false,\"pressure_bara\":70,\"nominal_wall_thickness_mm\":10,"
        + "\"current_wall_thickness_mm\":10,\"minimum_required_thickness_mm\":8}}]}");
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();
    ApiEnvelope.applyStandardFields(root, null, null, null, null);
    assertEquals("PASS", root.get("overallVerdict").getAsString());
    assertEquals("passed", root.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /** A missing safeguard must be reported as a review finding. */
  @Test
  void hazardousDrainWithoutProtection() {
    checkFailure(OpenDrainReviewRunner.run("{\"openDrainAreas\":[{\"areaId\":\"A1\",\"drainSystemType\":\"hazardous\","
        + "\"hasOpenDrainMeasures\":false,\"sourceHasFlammableOrHazardousLiquid\":true,\"standards\":\"NORSOK S-001\","
        + "\"fireWaterCoverage\":true,\"backflowPrevented\":false,\"vented\":false}]}"));
  }

  /** The PSD takes longer than the required response time. */
  @Test
  void delayedShutdown() {
    checkFailure(NorsokS001Clause10ReviewRunner.run("{\"items\":[{\"tag\":\"PSD-1\",\"functionType\":\"PSD\","
        + "\"requiredResponseTimeSeconds\":10,\"actualResponseTimeSeconds\":30,\"requiredSil\":2,\"achievedSil\":1}]}"));
  }

  /** An estimated pH warning must not obscure a failed materials check. */
  @Test
  void materialsFailureWithEstimatedPH() {
    String result = MaterialsReviewRunner.run("{\"materialsRegister\":[{\"tag\":\"DEMO-1\","
        + "\"existingMaterial\":\"Carbon Steel\",\"service\":{\"temperature_C\":60,\"co2_mole_fraction\":0.02,"
        + "\"free_water\":true,\"pressure_bara\":100}}]}");
    assertTrue(JsonParser.parseString(result).getAsJsonObject().getAsJsonArray("warnings").size() > 0);
    checkFailure(result);
  }

  /**
   * Checks the runner response after applying the shared MCP response fields.
   *
   * @param result completed review JSON
   */
  private static void checkFailure(String result) {
    JsonObject root = JsonParser.parseString(result).getAsJsonObject();
    ApiEnvelope.applyStandardFields(root, null, null, null, null);
    assertEquals("success", root.get("status").getAsString());
    assertEquals("FAIL", root.get("overallVerdict").getAsString());
    JsonObject provenance = root.getAsJsonObject("provenance");
    assertTrue(provenance.get("converged").getAsBoolean());
    assertTrue(provenance.getAsJsonObject("convergence").get("converged").getAsBoolean());
    JsonObject gate = root.getAsJsonObject("qualityGate");
    assertEquals("warning", gate.get("verdict").getAsString());
    assertTrue(gate.get("summary").getAsString().contains("FAIL"));
    assertTrue(gate.get("summary").getAsString().contains("Failed items: " + root.get("failedItems").getAsInt()));
    assertTrue(gate.get("summary").getAsString().contains(root.has("items") ? "See items" : "See results"));
    assertTrue(gate.get("engineeringReviewRequired").getAsBoolean());
  }
}

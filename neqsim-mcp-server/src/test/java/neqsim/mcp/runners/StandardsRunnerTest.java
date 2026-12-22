package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.catalog.ExampleCatalog;

/**
 * Tests for {@link StandardsRunner}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class StandardsRunnerTest {
  private static final String GAS = "{\"standard\":\"ISO6976_2016\",\"model\":\"SRK\",\"components\":{"
      + "\"methane\":0.88,\"ethane\":0.06,\"propane\":0.025,\"n-butane\":0.007,\"i-butane\":0.005,"
      + "\"n-pentane\":0.002,\"nitrogen\":0.01,\"CO2\":0.011}";

  /** Compare the reported gas against direct ISO 6976 calculations at each reference basis. */
  @Test
  void isoReferenceConditions() {
    JsonObject defaults = JsonParser.parseString(StandardsRunner.run(GAS + "}")).getAsJsonObject()
        .getAsJsonObject("data");
    assertEquals(2016, defaults.get("edition").getAsInt());
    assertEquals(41361.44, defaults.get("superiorCalorificValue_kJ_Sm3").getAsDouble(), 0.01);
    assertEquals(51.51551, defaults.get("superiorWobbeIndex_MJ_Sm3").getAsDouble(), 1e-5);
    assertEquals(0.997330, defaults.get("compressionFactor").getAsDouble(), 1e-6);
    String refs = "\"volumeReferenceTemperature_C\":0,\"energyReferenceTemperature_C\":25";
    JsonObject normal = JsonParser.parseString(StandardsRunner.run(GAS + ",\"standardConfig\":{" + refs + "}}"))
        .getAsJsonObject().getAsJsonObject("data");
    assertEquals(43612.12, normal.get("superiorCalorificValue_kJ_Nm3").getAsDouble(), 0.01);
    assertFalse(normal.has("superiorCalorificValue_kJ_Sm3"));
    assertEquals(normal,
        JsonParser.parseString(StandardsRunner.run(GAS + "," + refs + "}")).getAsJsonObject().get("data"));
    JsonObject mass = JsonParser.parseString(StandardsRunner.run(GAS + ",\"calculationType\":\"mass\"}"))
        .getAsJsonObject().getAsJsonObject("data");
    assertEquals(52355.25, mass.get("superiorCalorificValue_kJ_kg").getAsDouble(), 0.01);
    assertEquals("kJ/kg", mass.get("energyUnit").getAsString());
    assertFalse(mass.has("superiorWobbeIndex_MJ_Sm3"));
    JsonObject older = JsonParser.parseString(StandardsRunner.run(GAS.replace("_2016", "") + "}")).getAsJsonObject()
        .getAsJsonObject("data");
    assertEquals(41364.12, older.get("superiorCalorificValue_kJ_Sm3").getAsDouble(), 0.01);
  }

  /** Ambiguous or unsupported options must not silently fall back to volume at 15 C. */
  @Test
  void invalidIsoConfiguration() {
    for (String option : new String[] {"\"standardConfig\":{\"typo\":0}", "\"calculationType\":\"invalid\"",
        "\"calculationType\":\"mass\",\"standardConfig\":{\"calculationType\":\"volume\"}"}) {
      assertEquals("error", JsonParser.parseString(StandardsRunner.run(GAS + "," + option + "}")).getAsJsonObject()
          .get("status").getAsString());
    }
  }

  @Test
  void testISO6976() {
    String result = StandardsRunner.run(ExampleCatalog.standardISO6976());
    assertNotNull(result);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString(), "ISO6976 failed: " + result);
  }

  @Test
  void testNullInput() {
    String result = StandardsRunner.run(null);
    JsonObject obj = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }
}

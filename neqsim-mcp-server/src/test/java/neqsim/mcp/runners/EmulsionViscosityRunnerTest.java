package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

/** The emulsion viscosity tool gives a usable number or an error. */
class EmulsionViscosityRunnerTest {

  private static JsonObject run(String fields) {
    return JsonParser.parseString(FlowAssuranceRunner
        .run(("{'analysis':'emulsionViscosity','components':{}," + "'waterViscosity_cP':0.5," + fields + "}")
            .replace('\'', '"')))
        .getAsJsonObject();
  }

  private static double viscosity(String fields) {
    return run(fields).getAsJsonObject("data").getAsJsonObject("results").get("effectiveViscosity_cP").getAsDouble();
  }

  @Test
  void mediumOilHasNoJump() {
    assertTrue(viscosity("'oilViscosity_cP':100,'waterCut':0.20") < 200.0);
    assertTrue(viscosity("'oilViscosity_cP':100,'waterCut':0.25") < 300.0);
    JsonObject data = run("'oilViscosity_cP':100,'waterCut':0.25").getAsJsonObject("data");
    assertEquals(21, data.getAsJsonArray("viscosityCurve").size());
  }

  @Test
  void thermodynamicModelIsNotTheViscosityEquation() {
    String input = "'oilViscosity_cP':30,'waterCut':0.15,";
    assertEquals(viscosity(input + "'model':'SRK'"), viscosity(input + "'emulsionModel':'pal_rhodes'"), 1e-9);
    assertEquals(viscosity(input + "'model':'woelflin'"), viscosity(input + "'emulsionModel':'woelflin'"), 1e-9);
    assertEquals(54.7, viscosity(input + "'emulsionModel':'woelflin'"), 0.05);
  }

  @Test
  void wrongInputGivesAnErrorThatNamesTheField() {
    String[][] cases = {{"'oilViscosity_cP':30,'waterCut':30", "waterCut"},
        {"'oilViscosity_cP':-5,'waterCut':0.2", "oilViscosity"},
        {"'oilViscosity_cP':30,'waterCut':0.2,'emulsionModel':'unknown'", "pal_rhodes"},
        {"'oilViscosity_cP':30,'waterCut':0.8,'inversionWaterCut':0.85", "0.80 of the volume"}};
    for (String[] wrong : cases) {
      JsonObject reply = run(wrong[0]);
      assertEquals("error", reply.get("status").getAsString());
      assertTrue(reply.get("errors").toString().contains(wrong[1]), reply.toString());
    }
  }
}

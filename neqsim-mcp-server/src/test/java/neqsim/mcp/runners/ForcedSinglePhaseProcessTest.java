package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Checks that runProcess and validateInput know the fluid option that holds an amine solvent as liquid.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ForcedSinglePhaseProcessTest {
  /**
   * Pump a hot lean MDEA solution from 1.8 to 70 bara.
   *
   * @param option extra fluid field that ends with a comma, with single quotes, or an empty text
   * @return process definition
   */
  private static String pump(String option) {
    return ("{'fluid':{" + option + "'model':'CPA','temperature':393.15,'pressure':1.8,'mixingRule':'10',"
        + "'components':{'CO2':0.0039,'water':0.8653,'MDEA':0.1307}},'process':["
        + "{'type':'Stream','name':'lean','properties':{'flowRate':[314000.0,'kg/hr']}},"
        + "{'type':'Pump','name':'pump','inlet':'lean','properties':{'outletPressure':[70.0,'bara'],"
        + "'isentropicEfficiency':0.75}}]}").replace('\'', '"');
  }

  /**
   * Parse a reply.
   *
   * @param json reply
   * @return parsed reply
   */
  private static JsonObject parse(String json) {
    return JsonParser.parseString(json).getAsJsonObject();
  }

  /** The option is a known field, and the solved lean amine has no gas. */
  @Test
  void leanAmineIsHeldAsLiquid() {
    String held = pump("'forceSinglePhase':'aqueous',");
    assertTrue(parse(Validator.validate(held)).get("valid").getAsBoolean(), Validator.validate(held));
    JsonObject reply = parse(ProcessRunner.run(held));
    assertEquals("success", reply.get("status").getAsString(), reply.toString());
    assertTrue(ProcessRunner.run(pump("")).contains("\"gas\""));
    assertTrue(!reply.get("data").toString().contains("\"gas\""), reply.toString());
  }

  /** A phase that does not exist gives an error that names the field. */
  @Test
  void unknownPhaseIsRefused() {
    String reply = ProcessRunner.run(pump("'forceSinglePhase':'solvent',"));
    assertEquals("error", parse(reply).get("status").getAsString());
    assertTrue(reply.contains("forceSinglePhase must be one of"), reply);
  }
}

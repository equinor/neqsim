package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** A changed model gives a changed state, and the comparison tells what changed. */
class StateComparisonTest {
  private static final String MODEL = "{'fluid':{'model':'SRK','temperature':300.0,'pressure':5.0,"
      + "'mixingRule':'classic','components':{'methane':0.85,'ethane':0.10,'propane':0.05}},'process':["
      + "{'type':'Stream','name':'feed','properties':{'flowRate':[100000.0,'kg/hr']}},"
      + "{'type':'Compressor','name':'K1','inlet':'feed','properties':{'outletPressure':20.0,"
      + "'isentropicEfficiency':0.75}},"
      + "{'type':'Cooler','name':'E1','inlet':'K1.outlet','properties':{'outletTemperature':300.0}}]}";

  private static String state(String model) {
    JsonObject reply = JsonParser.parseString(AutomationRunner.saveState(model.replace('\'', '"'), "case", "1"))
        .getAsJsonObject();
    return reply.getAsJsonObject("state").toString();
  }

  private static JsonObject compare(String first, String second) {
    return JsonParser.parseString(AutomationRunner.compareStates(first, second)).getAsJsonObject();
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', quoteCharacter = '~', value = {
      "'outletPressure':20.0 | 'outletPressure':25.0 | K1.outletPressure | 20.0 | 25.0",
      "'isentropicEfficiency':0.75 | 'isentropicEfficiency':0.80 | K1.isentropicEfficiency | 0.75 | 0.80",
      "100000.0 | 200000.0 | feed.flowRate | 100000.0 | 200000.0",
      "'pressure':5.0 | 'pressure':8.0 | feed.pressure | 5.0 | 8.0",
      "'temperature':300.0 | 'temperature':330.0 | feed.temperature | 300.0 | 330.0",
      "'propane':0.05 | 'propane':0.20 | feed.fluid.composition.propane | 0.05 | 0.173913",
      "'outletTemperature':300.0 | 'outletTemperature':280.0 | E1.outletTemperature | 300.0 | 280.0"})
  void findsTheChangedValue(String text, String replacement, String address, double oldValue, double newValue) {
    JsonObject reply = compare(state(MODEL), state(MODEL.replace(text, replacement)));

    assertEquals("success", reply.get("status").getAsString());
    assertTrue(reply.get("hasChanges").getAsBoolean());
    JsonArray changes = reply.getAsJsonObject("diff").getAsJsonArray("changes");
    for (JsonElement element : changes) {
      JsonObject change = element.getAsJsonObject();
      if (address.equals(change.get("equipment").getAsString() + "." + change.get("property").getAsString())) {
        assertEquals(oldValue, change.get("oldValue").getAsDouble(), 1e-5 * oldValue);
        assertEquals(newValue, change.get("newValue").getAsDouble(), 1e-5 * newValue);
        return;
      }
    }
    throw new AssertionError(address + " not found in " + changes);
  }

  @Test
  void findsRenamedAndAddedUnits() {
    JsonObject renamed = compare(state(MODEL), state(MODEL.replace("K1", "K2"))).getAsJsonObject("diff");
    assertEquals("[\"K2\"]", renamed.get("addedEquipment").toString());
    assertEquals("[\"K1\"]", renamed.get("removedEquipment").toString());

    JsonObject added = compare(state(MODEL),
        state(MODEL.substring(0, MODEL.length() - 2) + ",{'type':'Separator','name':'V1','inlet':'E1.outlet'}]}"));
    assertEquals("[\"V1\"]", added.getAsJsonObject("diff").get("addedEquipment").toString());
    assertEquals("[]", added.getAsJsonObject("diff").get("changes").toString());
  }

  @Test
  void twoRunsOfTheSameCaseAreEqual() {
    assertFalse(compare(state(MODEL), state(MODEL)).get("hasChanges").getAsBoolean());
  }

  @Test
  void otherJsonIsRefused() {
    for (String other : new String[] {"{}", "[]", "{\"processStates\":{}}"}) {
      JsonObject reply = compare(state(MODEL), other);
      assertEquals("error", reply.get("status").getAsString());
      assertEquals("INPUT_ERROR", reply.get("code").getAsString());
    }
    assertEquals("error", compare("{}", "{}").get("status").getAsString());
  }
}

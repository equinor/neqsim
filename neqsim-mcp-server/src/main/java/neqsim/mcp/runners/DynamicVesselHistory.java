package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Sampled vessel inventory and boundary rates, not an integrated conservation claim.
 *
 * @author NeqSim
 * @version 1.0
 */
final class DynamicVesselHistory {
  /** Time-series data sampled for each tracked separator. */
  private final Map<Separator, JsonObject> vessels = new LinkedHashMap<>();

  /**
   * Binds history to physical separators.
   *
   * @param process executing process
   * @param enabled whether to collect histories
   */
  DynamicVesselHistory(ProcessSystem process, boolean enabled) {
    if (enabled) {
      for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
        if (unit instanceof Separator) {
          ((Separator) unit).initializeTransientCalculation();
          JsonObject data = new JsonObject();
          data.add("inventory_kg", new JsonArray());
          data.add("netInflow_kg_s", new JsonArray());
          data.add("pressure_bara", new JsonArray());
          vessels.put((Separator) unit, data);
        }
      }
    }
  }

  /** Samples each vessel after the accepted step. */
  void record() {
    vessels.forEach((vessel, data) -> {
      double p = vessel.getGasOutStream().getPressure("bara");
      double mass = vessel.getFluid().getMass("kg");
      double rate = -vessel.getMassBalance("kg/sec");
      if (!Double.isFinite(p) || !Double.isFinite(mass) || !Double.isFinite(rate)) {
        throw new IllegalStateException("Non-finite vessel history: " + vessel.getName());
      }
      data.getAsJsonArray("pressure_bara").add(p);
      data.getAsJsonArray("inventory_kg").add(mass);
      data.getAsJsonArray("netInflow_kg_s").add(rate);
      if (!data.has("peakPressure_bara") || p > data.get("peakPressure_bara").getAsDouble()) {
        data.addProperty("peakPressure_bara", p);
      }
    });
  }

  /**
   * Collects aligned traces by unit name.
   *
   * @return vessel histories
   */
  JsonObject results() {
    JsonObject result = new JsonObject();
    vessels.forEach((vessel, data) -> result.add(vessel.getName(), data));
    return result;
  }
}

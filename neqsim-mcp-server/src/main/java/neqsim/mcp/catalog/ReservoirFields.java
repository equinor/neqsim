package neqsim.mcp.catalog;

import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Names the input fields that each action of {@code runReservoir} reads.
 *
 * <p>
 * The tool has one input schema for five calculations: a material balance without an {@code action}, and the actions
 * for lift tables, reservoir coupling, production forecasts and subsea screening. A lift table for a water injector
 * reads only a few of the fields of a producer, so it has its own list. The list of the selected calculation is needed
 * to tell a caller that a field had no effect.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class ReservoirFields {
  /** The name of the material balance in the lists. The input selects it by leaving out {@code action}. */
  static final String MATERIAL_BALANCE = "";

  /** The name of a lift table for a water injector in the lists. In the input it is the action {@code vfp}. */
  static final String INJECTION_TABLE = "vfp waterInjector";

  /** Fluid of the reservoir at its initial condition. */
  private static final List<String> RESERVOIR_FLUID = Arrays.asList("action", "model", "mixingRule", "components",
      "reservoirTemperature_C", "reservoirPressure_bara");

  /** Surface fluids, tubing and tieback of a producer. */
  private static final List<String> PRODUCER = Arrays.asList("action", "wellType", "model", "mixingRule",
      "gasComposition", "liquidComposition", "includeWater", "datumDepth_m", "survey", "tvd_m", "innerDiameter_m",
      "bottomholeTemperature_C", "wellheadTemperature_C", "numberOfSegments", "roughness_m", "correlation", "flowline");

  /** Fields by calculation. */
  private static final Map<String, Set<String>> BY_ACTION = Map.of(MATERIAL_BALANCE,
      join(RESERVOIR_FLUID, "gasInPlace_GSm3", "oilInPlace_MSm3", "gasVolume_m3", "oilVolume_m3", "waterVolume_m3",
          "gasVolume_Sm3", "oilVolume_Sm3", "waterVolume_Sm3", "volumeBasis", "simulationYears", "timeSteps",
          "timeStepDays", "lowPressureLimit_bara", "producers"),
      "vfp",
      join(PRODUCER, "tableNumber", "unitSystem", "title", "provenance", "axes", "rateCap", "failurePolicy",
          "zeroRatioFloor"),
      INJECTION_TABLE,
      join(Collections.emptyList(), "action", "wellType", "tableNumber", "unitSystem", "tvd_m", "innerDiameter_m",
          "wellheadTemperature_C", "bottomholeTemperature_C", "axes"),
      "productionForecast", join(PRODUCER, "wellCount", "oilPI_Sm3d_bar", "host_bara", "maxLiquid_Sm3d", "years"),
      "exportReservoirCoupling",
      join(RESERVOIR_FLUID, "unitSystem", "pressures_bara", "waterPvt", "producer", "injector"), "subsea",
      join(RESERVOIR_FLUID, "architecture", "wellCount", "waterDepth_m", "gasEquivalentSm3dPerWell", "wellhead_bara",
          "wellhead_C", "tieback_km", "seabed_C", "u_W_m2K", "diameter_in"));

  /**
   * Utility class.
   */
  private ReservoirFields() {
  }

  /**
   * Lists the fields that a calculation reads at the top level of its input.
   *
   * @param calculation value of the field {@code action}, {@link #MATERIAL_BALANCE} or {@link #INJECTION_TABLE}
   * @return field names, empty for an action that does not exist
   */
  static Set<String> of(String calculation) {
    return BY_ACTION.getOrDefault(calculation, Collections.emptySet());
  }

  /**
   * Lists the calculations.
   *
   * @return names of the calculations
   */
  static Set<String> calculations() {
    return BY_ACTION.keySet();
  }

  /**
   * Finds the calculation that an input selects.
   *
   * @param input input of the tool
   * @return name of the calculation, which can be an action that does not exist
   */
  static String selected(JsonObject input) {
    if (!input.has("action")) {
      return MATERIAL_BALANCE;
    }
    String action = SelectedFields.text(input, "action");
    if (action.isEmpty()) {
      // The runner refuses an action that is empty or no text. It must not count as a material balance.
      return "unknown";
    }
    return "vfp".equals(action) && "waterInjector".equals(SelectedFields.text(input, "wellType")) ? INJECTION_TABLE
        : action;
  }

  /**
   * Describes a calculation for a message.
   *
   * @param calculation name of the calculation
   * @return text such as {@code in the action subsea}
   */
  static String describe(String calculation) {
    if (MATERIAL_BALANCE.equals(calculation)) {
      return "in the material balance, which has no action";
    }
    return INJECTION_TABLE.equals(calculation) ? "in the action vfp for a waterInjector"
        : "in the action " + calculation;
  }

  /**
   * Joins field names.
   *
   * @param shared fields that several calculations read
   * @param own fields that only this calculation reads
   * @return all names in this order
   */
  private static Set<String> join(List<String> shared, String... own) {
    Set<String> fields = new LinkedHashSet<>(shared);
    fields.addAll(Arrays.asList(own));
    return Collections.unmodifiableSet(fields);
  }
}

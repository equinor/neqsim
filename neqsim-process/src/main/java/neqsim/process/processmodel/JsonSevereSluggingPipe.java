package neqsim.process.processmodel;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.Set;
import neqsim.process.equipment.pipeline.TwoFluidPipe;

/**
 * Explicit SI geometry and initialization for a native severe-slugging pipe in process JSON.
 *
 * <p>
 * Do not apply these coupled mesh setters by generic reflection: length must be set before the mesh and elevations, and
 * an invalid closure selection must not fall back to an ordinary pipe.
 * </p>
 */
final class JsonSevereSluggingPipe {
  private static final Set<String> PROPERTIES = Set.of("diameter_m", "roughness_m", "outletPressure_bara",
      "sectionLengths_m", "cellFaceElevationProfile_m", "severeSlugging");

  private JsonSevereSluggingPipe() {
  }

  /**
   * Set the native pipe's geometry and select its existing severe-slugging mode.
   *
   * @param pipe pipe to configure
   * @param properties JSON property block
   */
  static void configure(TwoFluidPipe pipe, JsonObject properties) {
    for (String key : properties.keySet()) {
      if (!PROPERTIES.contains(key)) {
        throw new IllegalArgumentException("Unsupported severe-slugging pipe property: " + key);
      }
    }
    JsonObject slugging = properties.getAsJsonObject("severeSlugging");
    if (slugging == null || !slugging.keySet().equals(Set.of("upstreamGasVolume_m3"))) {
      throw new IllegalArgumentException("severeSlugging requires only upstreamGasVolume_m3");
    }
    double diameter = nonnegative(properties.get("diameter_m"), "diameter_m", true);
    double pressure = nonnegative(properties.get("outletPressure_bara"), "outletPressure_bara", true);
    double volume = nonnegative(slugging.get("upstreamGasVolume_m3"), "upstreamGasVolume_m3", false);
    double[] lengths = values(properties.get("sectionLengths_m"), "sectionLengths_m");
    double[] elevations = values(properties.get("cellFaceElevationProfile_m"), "cellFaceElevationProfile_m");
    if (lengths.length < 2 || lengths.length > 1000 || elevations.length != lengths.length + 1) {
      throw new IllegalArgumentException("Use 2 to 1000 section lengths and N+1 face elevations");
    }
    for (double length : lengths) {
      if (!(length > 0.0)) {
        throw new IllegalArgumentException("Section lengths must be positive");
      }
    }
    // Match the native validator's summation order, including nonuniform meshes.
    double totalLength = Arrays.stream(lengths).reduce(0.0, (total, cell) -> total + cell);
    if (!Double.isFinite(totalLength)) {
      throw new IllegalArgumentException("Total section length must be finite");
    }
    pipe.setLength(totalLength);
    pipe.setDiameter(diameter);
    if (properties.has("roughness_m")) {
      pipe.setRoughness(nonnegative(properties.get("roughness_m"), "roughness_m", false));
    }
    pipe.setSectionLengths(lengths);
    pipe.setCellFaceElevationProfile(elevations);
    pipe.setOutletPressure(pressure, "bara");
    pipe.configureSevereSlugging(volume);
  }

  private static double[] values(JsonElement element, String field) {
    if (element == null || !element.isJsonArray()) {
      throw new IllegalArgumentException(field + " must be a numeric array");
    }
    JsonArray array = element.getAsJsonArray();
    double[] result = new double[array.size()];
    for (int i = 0; i < array.size(); i++) {
      result[i] = finite(array.get(i), field);
    }
    return result;
  }

  private static double finite(JsonElement element, String field) {
    if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()
        || !Double.isFinite(element.getAsDouble())) {
      throw new IllegalArgumentException(field + " must be finite and numeric");
    }
    return element.getAsDouble();
  }

  private static double nonnegative(JsonElement element, String field, boolean positive) {
    double value = finite(element, field);
    if (value < 0.0 || (positive && value == 0.0)) {
      throw new IllegalArgumentException(field + (positive ? " must be positive" : " must be nonnegative"));
    }
    return value;
  }
}

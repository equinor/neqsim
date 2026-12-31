package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Input of the two scale equilibrium analyses of {@link ChemistryRunner}.
 *
 * <p>
 * The water is given in mol as {@code components}, or as a laboratory analysis in mg/L. All fields are read before
 * anything stops, so that one error names everything that is missing.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class ScaleEquilibriumRequest {
  /** Difference in pH that is smaller than the uncertainty of a measured pH. */
  private static final double SAME_PH = 0.1;

  /** Input that works, shown in the error for an incomplete input. */
  private static final String EXAMPLE = "{\"analysis\":\"%s\",\"temperature_C\":80,\"pressure_bara\":50,%s,"
      + "\"na_mgL\":20000,\"ca_mgL\":2000,\"ba_mgL\":100,\"cl_mgL\":34000,\"so4_mgL\":100}";

  /** Original JSON input for the scale-equilibrium request. */
  private final JsonObject input;
  /** Requested water temperature in kelvin. */
  private final double temperatureK;
  /** Requested system pressure in bara. */
  private final double pressureBara;
  /** Ion component amounts in moles. */
  private final Map<String, Double> components;
  /** Mineral names included in the calculation. */
  private final List<String> minerals;
  /** Parsed laboratory water analysis, if supplied. */
  private final WaterAnalysisInput analysis;
  /** Non-blocking input normalization and quality warnings. */
  private final List<String> warnings = new ArrayList<>();

  /**
   * Reads the input.
   *
   * @param supplied input from {@link WaterAnalysisInput#forChemistry(JsonObject)}
   * @param several true when the analysis takes several minerals
   * @throws IllegalArgumentException with all missing and unusable fields
   */
  ScaleEquilibriumRequest(JsonObject supplied, boolean several) {
    input = supplied.deepCopy();
    List<String> problems = new ArrayList<>();
    Double temperature = readOrNote(() -> WaterAnalysisInput.temperatureK(input), problems);
    Double pressure = readOrNote(() -> requiredFinitePositive(input, "pressure_bara"), problems);
    boolean inMol = WaterAnalysisInput.hasValue(input, "components");
    boolean inMilligram = WaterAnalysisInput.isGiven(input);
    analysis = !inMol && inMilligram ? readOrNote(() -> WaterAnalysisInput.read(input), problems) : null;
    Map<String, Double> water = analysis != null ? analysis.getComponents() : null;
    if (inMol) {
      water = readOrNote(() -> componentsWithWater(input), problems);
    } else if (!inMilligram) {
      problems.add("Missing the water: give the ions in mg/L, such as 'na_mgL' and 'cl_mgL', or 'components' as a JSON "
          + "object of component moles");
    }
    Map<String, Double> supplyForMinerals = water;
    List<String> names = readOrNote(() -> several ? severalMinerals(supplyForMinerals) : oneMineral(supplyForMinerals),
        problems);
    if (!problems.isEmpty()) {
      throw new IllegalArgumentException(describe(problems, several));
    }
    temperatureK = temperature;
    pressureBara = pressure;
    components = water;
    minerals = names;
    if (inMol && inMilligram) {
      warnings.add("The ions in mg/L are not used, because the water is given in mol as 'components'");
    }
    if (analysis != null && !WaterAnalysisInput.hasValue(input, "chargeBalanceIon")) {
      // Rounding alone leaves a charge in a laboratory analysis, so it can never pass as electroneutral.
      input.addProperty("chargeBalanceIon", "Cl-");
    }
  }

  /**
   * Returns the input for the other settings of the calculation.
   *
   * @return input, with a charge balance ion when the water is given in mg/L
   */
  JsonObject getInput() {
    return input;
  }

  /**
   * Returns the temperature.
   *
   * @return temperature in K
   */
  double getTemperatureK() {
    return temperatureK;
  }

  /**
   * Returns the pressure.
   *
   * @return pressure in bara
   */
  double getPressureBara() {
    return pressureBara;
  }

  /**
   * Returns the water.
   *
   * @return amounts in mol
   */
  Map<String, Double> getComponents() {
    return components;
  }

  /**
   * Returns the minerals.
   *
   * @return COMPSALT names
   */
  List<String> getMinerals() {
    return minerals;
  }

  /**
   * Writes the conversion of the water, and what the calculation did not use, in the reply.
   *
   * @param data data of the reply
   */
  void report(JsonObject data) {
    if (analysis != null) {
      analysis.report(data);
    }
    List<String> all = new ArrayList<>(warnings);
    addUnusedGasOrPH(data, all);
    if (all.isEmpty()) {
      return;
    }
    if (!data.has("warnings")) {
      data.add("warnings", new JsonArray());
    }
    all.forEach(data.getAsJsonArray("warnings")::add);
  }

  /**
   * Warns when a pH or a CO2 pressure is given, since these calculations use neither.
   *
   * <p>
   * The carbonate calculation finds the pH from the charge balance. A water with a lower measured pH holds more CO2
   * than the analysis shows, and then calcite is overestimated.
   * </p>
   *
   * @param data data of the reply
   * @param target warnings to extend
   */
  private void addUnusedGasOrPH(JsonObject data, List<String> target) {
    if (WaterAnalysisInput.hasValue(input, "pCO2_bar")) {
      target.add("'pCO2_bar' is not used: no gas is in contact with the water. Give dissolved CO2 as "
          + (analysis != null ? "'co2_mgL'" : "'CO2' in 'components'") + ", or use analysis multiMineralScale");
    }
    if (!WaterAnalysisInput.hasValue(input, "pH")) {
      return;
    }
    if (!data.has("initialPH")) {
      target.add("'pH' is not used: this calculation has no carbonate reactions, so HCO3- has a fixed amount");
      return;
    }
    double measured = input.get("pH").getAsDouble();
    double calculated = data.get("initialPH").getAsDouble();
    if (Math.abs(measured - calculated) > SAME_PH) {
      target.add(String.format(Locale.ROOT, "'pH' %.2f is not used: the charge balance gives pH %.2f. %s", measured,
          calculated,
          measured < calculated
              ? "The water then has more dissolved CO2 than the input, and the calcite here is too high. Add "
                  + (analysis != null ? "'co2_mgL'" : "'CO2' in 'components'") + " until 'initialPH' is the measured pH"
              : "The calcite here is too low if the measured pH is right"));
    }
  }

  /**
   * Reads the minerals of the analysis that takes several.
   *
   * @param water amounts in mol, null when the water cannot be read
   * @return names from the input, or for a water in mg/L all that its ions can form in one calculation
   */
  private List<String> severalMinerals(Map<String, Double> water) {
    if (WaterAnalysisInput.hasValue(input, "minerals") || analysis == null) {
      return mineralNames(input);
    }
    Map<String, Double> used = withoutIgnoredIons(water);
    List<String> possible = WaterAnalysisInput.possibleMinerals(used);
    if (possible.isEmpty()) {
      throw new IllegalArgumentException("None of BaSO4, SrSO4, CaSO4_A, CaSO4_G and CaCO3 can form from the ions in "
          + "the water. Give 'minerals', for example [\"NaCl\"]");
    }
    if (WaterAnalysisInput.canFormCalcite(used) && !possible.contains("CaCO3")) {
      warnings
          .add("CaCO3 can also form, but no calculation takes it together with Ba++ or Sr++. Ask for it in a second "
              + "call with 'ignoreIons': [\"Ba++\", \"Sr++\"], or use analysis multiMineralScale");
    }
    return possible;
  }

  /**
   * Reads the mineral of the analysis that takes one.
   *
   * @param water amounts in mol, null when the water cannot be read
   * @return the name
   */
  private List<String> oneMineral(Map<String, Double> water) {
    String name = WaterAnalysisInput.hasValue(input, "mineral") ? input.get("mineral").getAsString().trim() : "";
    if (name.isEmpty()) {
      List<String> possible = water == null ? Collections.emptyList()
          : WaterAnalysisInput.possibleMinerals(withoutIgnoredIons(water));
      throw new IllegalArgumentException("A non-empty COMPSALT 'mineral' name is required"
          + (possible.isEmpty() ? "" : ", for this water one of " + String.join(", ", possible)));
    }
    return Collections.singletonList(name);
  }

  /**
   * Returns the ions that take part in the calculation.
   *
   * @param water amounts in mol
   * @return copy without the names in {@code ignoreIons}
   */
  private Map<String, Double> withoutIgnoredIons(Map<String, Double> water) {
    Map<String, Double> used = new TreeMap<>(water);
    if (input.has("ignoreIons") && input.get("ignoreIons").isJsonArray()) {
      for (JsonElement ion : input.getAsJsonArray("ignoreIons")) {
        if (ion.isJsonPrimitive()) {
          used.remove(ion.getAsString().trim());
        }
      }
    }
    return used;
  }

  /**
   * Writes one message for all problems.
   *
   * @param problems messages
   * @param several true when the analysis takes several minerals
   * @return the message itself for one problem, otherwise a numbered list with an input that works
   */
  private static String describe(Collection<String> problems, boolean several) {
    if (problems.size() == 1) {
      return problems.iterator().next();
    }
    StringBuilder message = new StringBuilder("The input has ").append(problems.size()).append(" problems.");
    int number = 0;
    for (String problem : problems) {
      message.append(" (").append(++number).append(") ").append(problem).append('.');
    }
    String example = several
        ? String.format(EXAMPLE, "electrolyteMultiScaleEquilibrium", "\"minerals\":[\"BaSO4\",\"CaSO4_A\"]")
        : String.format(EXAMPLE, "electrolyteScaleEquilibrium", "\"mineral\":\"BaSO4\"");
    return message.append(" Example: ").append(example).toString();
  }

  /**
   * Reads a value, and notes the message instead of stopping when it is unusable.
   *
   * @param reader reads the value
   * @param problems list to extend
   * @param <T> type of the value
   * @return value, or null when it is unusable
   */
  private static <T> T readOrNote(Supplier<T> reader, List<String> problems) {
    try {
      return reader.get();
    } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException exception) {
      problems.add(exception.getMessage());
      return null;
    }
  }

  /**
   * Reads a number that must be given.
   *
   * @param input analysis input
   * @param key field name
   * @return finite value above zero
   */
  static double requiredFinitePositive(JsonObject input, String key) {
    if (!WaterAnalysisInput.hasValue(input, key)) {
      throw new IllegalArgumentException("Missing required '" + key + "'");
    }
    double value;
    try {
      value = input.get(key).getAsDouble();
    } catch (RuntimeException exception) {
      throw new IllegalArgumentException("'" + key + "' must be a number", exception);
    }
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException("'" + key + "' must be finite and positive");
    }
    return value;
  }

  /**
   * Reads the water in mol.
   *
   * @param input analysis input
   * @return amounts, with zeros
   */
  private static Map<String, Double> componentsWithWater(JsonObject input) {
    if (!input.get("components").isJsonObject()) {
      throw new IllegalArgumentException("'components' must be a JSON object of component moles");
    }
    Map<String, Double> components = new TreeMap<>();
    for (Map.Entry<String, JsonElement> entry : input.getAsJsonObject("components").entrySet()) {
      String name = "water".equalsIgnoreCase(entry.getKey().trim()) ? "water" : entry.getKey().trim();
      if (name.isEmpty() || entry.getValue().isJsonNull()) {
        throw new IllegalArgumentException("Electrolyte component names and amounts must not be empty");
      }
      double amount;
      try {
        amount = entry.getValue().getAsDouble();
      } catch (RuntimeException exception) {
        throw new IllegalArgumentException("Component '" + name + "' amount must be a number", exception);
      }
      if (!Double.isFinite(amount) || amount < 0.0) {
        throw new IllegalArgumentException("Component '" + name + "' amount must be finite and non-negative mol");
      }
      components.put(name, amount);
    }
    if (!(components.getOrDefault("water", 0.0) > 0.0)) {
      throw new IllegalArgumentException("'components' requires a positive 'water' amount in mol");
    }
    return components;
  }

  /**
   * Reads the array of minerals.
   *
   * @param input analysis input
   * @return names
   */
  private static List<String> mineralNames(JsonObject input) {
    if (!input.has("minerals") || !input.get("minerals").isJsonArray()
        || input.getAsJsonArray("minerals").size() == 0) {
      throw new IllegalArgumentException("'minerals' must be a non-empty JSON array of COMPSALT names");
    }
    JsonArray requested = input.getAsJsonArray("minerals");
    String[] names = new String[requested.size()];
    for (int index = 0; index < names.length; index++) {
      names[index] = requested.get(index).isJsonPrimitive() ? requested.get(index).getAsString().trim() : "";
      if (names[index].isEmpty()) {
        throw new IllegalArgumentException("COMPSALT mineral names cannot be null or blank");
      }
    }
    return Arrays.asList(names);
  }
}

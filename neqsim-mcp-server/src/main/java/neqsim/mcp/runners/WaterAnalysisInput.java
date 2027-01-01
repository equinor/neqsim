package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.pvtsimulation.util.WaterPropertyCorrelations;

/**
 * A laboratory water analysis in mg/L, as the scale tools read it.
 *
 * <p>
 * {@code runChemistry} and {@code scalePrediction} in {@code runFlowAssurance} name the same ions differently, and the
 * equilibrium analyses calculate with mol and kelvin where the screening analyses use mg/L and Celsius. This class
 * gives all of them one input: it accepts both spellings and both temperature units, and it converts the ions to mol.
 * Two fields for the same quantity with different values are refused, since one of them would be ignored.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class WaterAnalysisInput {
  /** Difference between two temperatures, in kelvin, that counts as rounding. */
  private static final double SAME_TEMPERATURE = 0.01;

  /** Lowest temperature in kelvin that is read as intended. The most salty brines freeze at about 220 K. */
  private static final double COLDEST_BRINE_K = 220.0;

  /** Temperature in kelvin where a laboratory measures the volume of the sample. */
  private static final double LABORATORY_TEMPERATURE_K = 293.15;

  /** Pressure in bara where a laboratory measures the volume of the sample. */
  private static final double LABORATORY_PRESSURE_BARA = 1.01325;

  /** Highest mass fraction of salt in the density correlation. */
  private static final double HIGHEST_SALT_FRACTION = 0.30;

  /** Molar mass of chloride in g/mol. */
  private static final double CHLORIDE_GRAM_PER_MOL = 35.453;

  /** Molar mass of water in g/mol. */
  private static final double WATER_GRAM_PER_MOL = 18.01528;

  /** One ion of the analysis with its names in the tools. */
  private enum Ion {
    /** Calcium ion. */
    CALCIUM("Ca++", 40.078, "ca_mgL", "calcium_mgL"),
    /** Barium ion. */
    BARIUM("Ba++", 137.327, "ba_mgL", "barium_mgL"),
    /** Strontium ion. */
    STRONTIUM("Sr++", 87.62, "sr_mgL", "strontium_mgL"),
    /** Magnesium ion. */
    MAGNESIUM("Mg++", 24.305, "mg_mgL", "magnesium_mgL"),
    /** Sodium ion. */
    SODIUM("Na+", 22.98977, "na_mgL", "sodium_mgL"),
    /** Potassium ion. */
    POTASSIUM("K+", 39.0983, "k_mgL", "potassium_mgL"),
    /** Iron ion. */
    IRON("Fe++", 55.845, "fe_mgL", "iron_mgL"),
    /** Chloride ion. */
    CHLORIDE("Cl-", CHLORIDE_GRAM_PER_MOL, "cl_mgL", "chloride_mgL"),
    /** Sulfate ion. */
    SULFATE("SO4--", 96.06, "so4_mgL", "sulphate_mgL", "sulfate_mgL"),
    /** Bicarbonate ion. */
    BICARBONATE("HCO3-", 61.0168, "hco3_mgL", "bicarbonate_mgL"),
    /** Carbonate ion. */
    CARBONATE("CO3--", 60.0089, "co3_mgL", "carbonate_mgL"),
    /** Dissolved carbon dioxide. */
    CARBON_DIOXIDE("CO2", 44.0095, "co2_mgL");

    /** NeqSim component name for the ion. */
    private final String component;
    /** Molar mass of the ion, in g/mol. */
    private final double gramPerMol;
    /** Accepted input field names, in priority order. */
    private final String[] fields;

    /**
     * Creates an ion.
     *
     * @param component component name in NeqSim
     * @param gramPerMol molar mass in g/mol
     * @param fields accepted input field names: first in runChemistry, then in runFlowAssurance, then others
     */
    Ion(String component, double gramPerMol, String... fields) {
      this.component = component;
      this.gramPerMol = gramPerMol;
      this.fields = fields;
    }
  }

  /** Other fields with two names: first in runChemistry, then in runFlowAssurance. */
  private static final String[][] OTHER_FIELDS = {{"tds_mgL", "TDS_mgL"}, {"pCO2_bar", "CO2PartialPressure_bara"}};

  /** Component molar amounts derived from the analysis, in mol/kg water. */
  private final Map<String, Double> components;
  /** Water mass in one litre of sample, in kg/L. */
  private final double waterKgPerL;
  /** Whether the water mass was supplied explicitly rather than estimated. */
  private final boolean waterIsSupplied;

  /**
   * Stores the normalized components and water mass.
   *
   * @param components component molar amounts in mol/kg water
   * @param waterKgPerL water mass in one litre of sample, in kg/L
   * @param waterIsSupplied whether the water mass was supplied explicitly
   */
  private WaterAnalysisInput(Map<String, Double> components, double waterKgPerL, boolean waterIsSupplied) {
    this.components = components;
    this.waterKgPerL = waterKgPerL;
    this.waterIsSupplied = waterIsSupplied;
  }

  /**
   * Gives a water analysis the field names and the temperature unit of {@code runChemistry}.
   *
   * @param input analysis input, which is not changed. The waters and stations inside it are converted too
   * @return copy with one name for each quantity, and with {@code temperature_C} when a temperature is given
   * @throws IllegalArgumentException if two fields disagree or a concentration is impossible
   */
  static JsonObject forChemistry(JsonObject input) {
    JsonObject unified = unify(input, 0);
    for (String water : new String[] {"formationWater", "injectionWater"}) {
      if (unified.has(water) && unified.get(water).isJsonObject()) {
        unified.add(water, unify(unified.getAsJsonObject(water), 0));
      }
    }
    if (unified.has("profilePoints") && unified.get("profilePoints").isJsonArray()) {
      com.google.gson.JsonArray stations = new com.google.gson.JsonArray();
      for (JsonElement station : unified.getAsJsonArray("profilePoints")) {
        stations.add(station.isJsonObject() ? unify(station.getAsJsonObject(), 0) : station);
      }
      unified.add("profilePoints", stations);
    }
    return unified;
  }

  /**
   * Gives a water analysis the field names of {@code scalePrediction} in {@code runFlowAssurance}.
   *
   * @param input analysis input, which is not changed
   * @return copy with one name for each quantity, and with {@code temperature_C} when a temperature is given
   * @throws IllegalArgumentException if two fields disagree or a concentration is impossible
   */
  static JsonObject forFlowAssurance(JsonObject input) {
    return unify(input, 1);
  }

  /**
   * Returns the other names that {@code runChemistry} accepts for its own fields.
   *
   * @return name in {@code runChemistry} for each other name
   */
  static Map<String, String> otherNames() {
    Map<String, String> names = new TreeMap<>();
    for (Ion ion : Ion.values()) {
      addOtherNames(ion.fields, names);
    }
    for (String[] fields : OTHER_FIELDS) {
      addOtherNames(fields, names);
    }
    return names;
  }

  /**
   * Adds aliases to the map of accepted field names.
   *
   * @param fields input field names in priority order
   * @param names map from alias to canonical field name
   */
  private static void addOtherNames(String[] fields, Map<String, String> names) {
    for (int i = 1; i < fields.length; i++) {
      names.put(fields[i], fields[0]);
    }
  }

  /**
   * Tells whether the input has the concentration of an ion.
   *
   * @param input input from {@link #forChemistry(JsonObject)}
   * @return true with at least one ion in mg/L
   */
  static boolean isGiven(JsonObject input) {
    return Arrays.stream(Ion.values()).anyMatch(ion -> hasValue(input, ion.fields[0]));
  }

  /**
   * Converts the ions in one litre of the sample to mol.
   *
   * <p>
   * A concentration in mg/L is for a litre of brine, while the activity models need the amount for each kg of water.
   * The mass of water in the litre is the density of the brine minus the dissolved salt. The density is from the
   * correlation of Batzle and Wang (1992) at 20 °C, where the salt fraction depends on the density, so the two are
   * found by iteration. {@code solventKgPerL} replaces the calculated mass of water.
   * </p>
   *
   * @param input input from {@link #forChemistry(JsonObject)}
   * @return the water in mol
   * @throws IllegalArgumentException if the litre has too much salt or an impossible mass of water
   */
  static WaterAnalysisInput read(JsonObject input) {
    Map<String, Double> components = new TreeMap<>();
    double saltGramPerL = 0.0;
    double netCharge = 0.0;
    for (Ion ion : Ion.values()) {
      if (hasValue(input, ion.fields[0])) {
        double gramPerL = input.get(ion.fields[0]).getAsDouble() / 1000.0;
        double mol = gramPerL / ion.gramPerMol;
        components.put(ion.component, mol);
        saltGramPerL += gramPerL;
        netCharge += ScaleWaterInput.charge(ion.component) * mol;
      }
    }
    // Chloride that the analysis lacks is added later to balance the charge, and it takes up volume too.
    saltGramPerL += Math.max(0.0, netCharge) * CHLORIDE_GRAM_PER_MOL;
    if (hasValue(input, "tds_mgL")) {
      saltGramPerL = Math.max(saltGramPerL, input.get("tds_mgL").getAsDouble() / 1000.0);
    }
    boolean supplied = hasValue(input, "solventKgPerL");
    double waterKg = supplied ? number(input, "solventKgPerL") : waterKgPerL(saltGramPerL);
    if (!(waterKg > 0.5 && waterKg <= 1.1)) {
      throw new IllegalArgumentException(
          "'solventKgPerL' is the kg of water in one litre of brine. It must be above 0.5 " + "and at most 1.1, but is "
              + waterKg);
    }
    components.put("water", waterKg * 1000.0 / WATER_GRAM_PER_MOL);
    return new WaterAnalysisInput(components, waterKg, supplied);
  }

  /**
   * Returns the amounts.
   *
   * @return mol in one litre of the sample, with water
   */
  Map<String, Double> getComponents() {
    return components;
  }

  /**
   * Writes how the water was converted in the reply.
   *
   * @param data data of the reply
   */
  void report(JsonObject data) {
    JsonObject water = new JsonObject();
    water.addProperty("basis", "1 litre of brine at 20 °C, so mol and g in this reply are per litre");
    water.addProperty("waterKgPerL", waterKgPerL);
    water.addProperty("waterKgPerLSource",
        waterIsSupplied ? "solventKgPerL in the input" : "Batzle and Wang (1992) density minus the dissolved salt");
    JsonObject amounts = new JsonObject();
    components.forEach(amounts::addProperty);
    water.add("components_mol", amounts);
    data.add("waterAnalysis", water);
  }

  /**
   * Reads the temperature of an analysis that calculates in kelvin.
   *
   * @param input analysis input with {@code temperature_K} or {@code temperature_C}
   * @return temperature in kelvin
   * @throws IllegalArgumentException if there is none, or it is not above absolute zero
   */
  static double temperatureK(JsonObject input) {
    boolean kelvin = hasValue(input, "temperature_K");
    if (!kelvin && !hasValue(input, "temperature_C")) {
      throw new IllegalArgumentException("Missing required 'temperature_K' or 'temperature_C'");
    }
    double value = kelvin ? number(input, "temperature_K") : number(input, "temperature_C") + 273.15;
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException("The temperature must be finite and above 0 K");
    }
    return value;
  }

  /**
   * Finds the scale minerals that the ions of a water can form together in one calculation.
   *
   * <p>
   * The sulfate calculation has no carbonate reactions, and the carbonate calculation has no barium or strontium. With
   * both kinds in the water, the sulfates are chosen, and the caller must say that calcite is missing.
   * </p>
   *
   * @param components amounts in mol
   * @return COMPSALT names, empty when no mineral can form
   */
  static List<String> possibleMinerals(Map<String, Double> components) {
    List<String> minerals = new ArrayList<>();
    boolean bariumOrStrontium = isPresent(components, "Ba++") || isPresent(components, "Sr++");
    if (isPresent(components, "SO4--")) {
      if (isPresent(components, "Ba++")) {
        minerals.add("BaSO4");
      }
      if (isPresent(components, "Sr++")) {
        minerals.add("SrSO4");
      }
      if (isPresent(components, "Ca++")) {
        Collections.addAll(minerals, "CaSO4_A", "CaSO4_G");
      }
    }
    if (canFormCalcite(components) && (minerals.isEmpty() || !bariumOrStrontium)) {
      minerals.add("CaCO3");
    }
    return minerals;
  }

  /**
   * Tells whether a water has the ions of calcite.
   *
   * @param components amounts in mol
   * @return true with calcium and carbonate in any form
   */
  static boolean canFormCalcite(Map<String, Double> components) {
    return isPresent(components, "Ca++") && ScaleWaterInput.hasCarbonate(components);
  }

  /**
   * Tells whether a field has a value.
   *
   * @param input input object
   * @param field field name
   * @return false when the field is absent or null
   */
  static boolean hasValue(JsonObject input, String field) {
    return input.has(field) && !input.get(field).isJsonNull();
  }

  /**
   * Gives each quantity one name, checks the concentrations, and adds the temperature in Celsius.
   *
   * @param input object with an analysis or a station
   * @param target index of the wanted name: 0 for runChemistry and 1 for runFlowAssurance
   * @return converted copy
   */
  private static JsonObject unify(JsonObject input, int target) {
    JsonObject unified = input.deepCopy();
    for (Ion ion : Ion.values()) {
      String field = useOneName(unified, ion.fields, target);
      if (hasValue(unified, field)) {
        double value = number(unified, field);
        if (!Double.isFinite(value) || value < 0.0) {
          throw new IllegalArgumentException("'" + field + "' must be zero or more mg/L, but is " + value);
        }
      }
    }
    for (String[] fields : OTHER_FIELDS) {
      useOneName(unified, fields, target);
    }
    addCelsius(unified);
    return unified;
  }

  /**
   * Moves the value of a quantity to the wanted field name.
   *
   * @param input object to change
   * @param fields names of the quantity
   * @param target index of the wanted name. The last name is used when there are fewer
   * @return the wanted name
   * @throws IllegalArgumentException if two names have different values
   */
  private static String useOneName(JsonObject input, String[] fields, int target) {
    String wanted = fields[Math.min(target, fields.length - 1)];
    for (String field : fields) {
      if (field.equals(wanted) || !hasValue(input, field)) {
        continue;
      }
      if (hasValue(input, wanted) && number(input, wanted) != number(input, field)) {
        throw new IllegalArgumentException(
            "'" + wanted + "' and '" + field + "' are the same quantity, but have different values. Give one of them");
      }
      input.add(wanted, input.remove(field));
    }
    return wanted;
  }

  /**
   * Adds {@code temperature_C} to an object that has only {@code temperature_K}.
   *
   * @param input object to change
   * @throws IllegalArgumentException if the two temperatures differ, or kelvin looks like Celsius
   */
  private static void addCelsius(JsonObject input) {
    if (!hasValue(input, "temperature_K")) {
      return;
    }
    double kelvin = number(input, "temperature_K");
    if (!hasValue(input, "temperature_C")) {
      if (kelvin > 0.0 && kelvin < COLDEST_BRINE_K) {
        throw new IllegalArgumentException(String.format(Locale.ROOT,
            "'temperature_K' is %.6g K, which is %.6g °C. Use 'temperature_C' for a temperature in Celsius", kelvin,
            kelvin - 273.15));
      }
      input.addProperty("temperature_C", kelvin - 273.15);
    } else if (!(Math.abs(number(input, "temperature_C") + 273.15 - kelvin) <= SAME_TEMPERATURE)) {
      throw new IllegalArgumentException(String.format(Locale.ROOT,
          "'temperature_C' is %.6g and 'temperature_K' is %.6g, which are different temperatures. Give one of them",
          number(input, "temperature_C"), kelvin));
    }
  }

  /**
   * Calculates the mass of water in one litre of brine.
   *
   * @param saltGramPerL dissolved salt in g per litre of brine
   * @return kg water per litre
   * @throws IllegalArgumentException if the brine has more salt than the correlation covers
   */
  private static double waterKgPerL(double saltGramPerL) {
    double density = 1000.0;
    // The density changes by less than 0.8 kg/m3 for each kg/m3 of salt, so a few steps are enough.
    for (int step = 0; step < 50; step++) {
      double saltFraction = saltGramPerL / density;
      if (!(saltFraction <= HIGHEST_SALT_FRACTION)) {
        throw new IllegalArgumentException(String.format(Locale.ROOT,
            "The water has %.0f g/L of dissolved salt, more than the density correlation covers. Check that the ions "
                + "are in mg/L, or give 'solventKgPerL'",
            saltGramPerL));
      }
      double next = WaterPropertyCorrelations.brineDensityBatzleWang(LABORATORY_TEMPERATURE_K, LABORATORY_PRESSURE_BARA,
          saltFraction);
      boolean converged = Math.abs(next - density) < 1.0e-9 * density;
      density = next;
      if (converged) {
        return (density - saltGramPerL) / 1000.0;
      }
    }
    throw new IllegalStateException("The density of the brine did not converge. Give 'solventKgPerL'");
  }

  /**
   * Reads a number.
   *
   * @param input input object
   * @param field name of a field that has a value
   * @return value
   * @throws IllegalArgumentException if the value is no number
   */
  private static double number(JsonObject input, String field) {
    try {
      return input.get(field).getAsDouble();
    } catch (RuntimeException exception) {
      throw new IllegalArgumentException("'" + field + "' must be a number, but is " + input.get(field), exception);
    }
  }

  /**
   * Checks whether the component has a positive amount.
   *
   * @param components normalized component amounts
   * @param name component name
   * @return whether the component amount is positive
   */
  private static boolean isPresent(Map<String, Double> components, String name) {
    return components.getOrDefault(name, 0.0) > 0.0;
  }
}

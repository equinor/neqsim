package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Checks the input of {@link FluidCharacterizationRunner} before a fluid is built.
 *
 * <p>
 * An unknown field is refused, because a user who asks for another split model or misspells a field would otherwise get
 * the default answer without knowing it. The density of each cut is compared with its molar mass through the Watson
 * characterization factor, which shows typing errors that a fixed density range does not.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
final class CharacterizationRequest {
  /** Largest number of groups for the plus fraction. */
  static final int MAX_GROUPS = 40;
  /** Highest carbon number of the Pedersen split, plus one. */
  private static final int CARBON_NUMBER_LIMIT = 80;
  /** Highest molar mass that the standard Pedersen split takes, in g/mol. */
  static final double MAX_PLUS_MASS = 605.0;

  /** Accepted top-level field names in a characterization request. */
  private static final List<String> FIELDS = Arrays.asList("eos", "temperatureC", "groups", "componentsMolPct", "tbp",
      "plus", "kij", "lab", "fit", "flashLabMolPct", "source", "name", "description");

  /** Accepted fields for each TBP cut. */
  private static final List<String> CUT_FIELDS = Arrays.asList("name", "molPct", "gMol", "densityGcm3", "massSource",
      "source", "description");

  /** Accepted fields in the laboratory target record. */
  private static final List<String> LAB_FIELDS = Arrays.asList("pbBara", "gor", "bo", "pbDensityKgM3",
      "stockDensityKgM3", "gasGravity");

  /** Accepted fields in the EOS fitting request. */
  private static final List<String> FIT_FIELDS = Arrays.asList("minGmol", "maxGmol", "minKij", "maxKij");

  /** Accepted fields in the flash laboratory composition record. */
  private static final List<String> FLASH_FIELDS = Arrays.asList("oilMolPct", "gasMolPct");

  /**
   * Watson factors that no hydrocarbon cut has. The 226 hydrocarbons from C6 with a density in the NeqSim component
   * database are between 9.3 (naphthalene) and 13.7 (n-octacosane) with the correlation used here.
   */
  private static final double LOWEST_POSSIBLE_WATSON = 8.5;
  /** Upper plausibility bound for a hydrocarbon cut's Watson factor. */
  private static final double HIGHEST_POSSIBLE_WATSON = 14.5;
  /** Range of most petroleum cuts. Outside it the cut is nearly pure aromatic or nearly pure n-paraffin. */
  private static final double LOWEST_USUAL_WATSON = 11.0;
  /** Upper Watson factor boundary for a typical petroleum cut. */
  private static final double HIGHEST_USUAL_WATSON = 13.0;

  /** Utility class. */
  private CharacterizationRequest() {
  }

  /**
   * Checks field names, model, temperature, group count and the density of each cut.
   *
   * @param input laboratory data
   * @throws IllegalArgumentException if a field is unknown, missing or can not be used. The message names the field
   */
  static void validate(JsonObject input) {
    FlowsheetStudyRequest.checkFields("the characterization input", input, FIELDS);
    for (String field : new String[] {"componentsMolPct", "plus"}) {
      if (!input.has(field) || !input.get(field).isJsonObject()) {
        throw new IllegalArgumentException("Give " + field + " as an object");
      }
    }
    checkOptionalRecord(input, "lab", LAB_FIELDS);
    checkOptionalRecord(input, "fit", FIT_FIELDS);
    checkOptionalRecord(input, "flashLabMolPct", FLASH_FIELDS);
    checkModel(input);
    if (input.has("tbp")) {
      if (!input.get("tbp").isJsonArray()) {
        throw new IllegalArgumentException("Give tbp as a list of cuts");
      }
      for (JsonElement cut : input.getAsJsonArray("tbp")) {
        if (!cut.isJsonObject()) {
          throw new IllegalArgumentException("Each tbp cut must be an object");
        }
        checkCut(cut.getAsJsonObject(), "a tbp cut");
      }
    }
    checkCut(input.getAsJsonObject("plus"), "plus");
    checkPlusFraction(input);
  }

  /**
   * Checks the fields of a record that can be left out.
   *
   * @param input laboratory data
   * @param name field name of the record
   * @param allowed field names in the record
   */
  private static void checkOptionalRecord(JsonObject input, String name, List<String> allowed) {
    if (!input.has(name)) {
      return;
    }
    if (!input.get(name).isJsonObject()) {
      throw new IllegalArgumentException("Give " + name + " as an object");
    }
    FlowsheetStudyRequest.checkFields(name, input.getAsJsonObject(name), allowed);
  }

  /**
   * Checks the equation of state, the temperature and the number of groups.
   *
   * @param input laboratory data
   */
  private static void checkModel(JsonObject input) {
    String eos = text(input, "eos");
    if (!"PR".equals(eos) && !"SRK".equals(eos)) {
      throw new IllegalArgumentException("eos must be PR or SRK, got " + eos);
    }
    if (FluidCharacterizationRunner.value(input, "temperatureC") <= -273.15) {
      throw new IllegalArgumentException("temperatureC is below the absolute zero");
    }
    double groups = FluidCharacterizationRunner.value(input, "groups");
    if (groups < 1 || groups > MAX_GROUPS || groups != Math.rint(groups)) {
      throw new IllegalArgumentException(
          "groups must be a whole number from 1 to " + MAX_GROUPS + ", got " + input.get("groups"));
    }
  }

  /**
   * Checks one cut: positive numbers, and a density that a hydrocarbon of this molar mass can have.
   *
   * @param cut TBP or plus cut
   * @param label name of the record in messages about field names
   */
  private static void checkCut(JsonObject cut, String label) {
    FlowsheetStudyRequest.checkFields(label, cut, CUT_FIELDS);
    String name = text(cut, "name");
    for (String field : new String[] {"molPct", "gMol", "densityGcm3"}) {
      if (FluidCharacterizationRunner.value(cut, field) <= 0) {
        throw new IllegalArgumentException(field + " of " + name + " must be positive");
      }
    }
    double mass = FluidCharacterizationRunner.value(cut, "gMol");
    double density = FluidCharacterizationRunner.value(cut, "densityGcm3");
    double watson = watsonFactor(mass, density);
    if (watson < LOWEST_POSSIBLE_WATSON || watson > HIGHEST_POSSIBLE_WATSON) {
      throw new IllegalArgumentException(String.format(Locale.ROOT,
          "densityGcm3 %s of %s is not possible for a hydrocarbon cut of %s g/mol, "
              + "which is between %.2f and %.2f g/cm3.%s",
          cut.get("densityGcm3"), name, cut.get("gMol"), densityFor(mass, HIGHEST_POSSIBLE_WATSON),
          densityFor(mass, LOWEST_POSSIBLE_WATSON),
          density > 100 ? " The value looks like kg/m3, divide it by 1000." : " Check the density and gMol."));
    }
  }

  /**
   * Checks that the plus fraction can be split into the requested number of groups.
   *
   * @param input laboratory data
   */
  private static void checkPlusFraction(JsonObject input) {
    JsonObject plus = input.getAsJsonObject("plus");
    String name = text(plus, "name");
    if (!name.matches("C[0-9]{1,2}[+]?") || firstCarbonNumber(plus) < 6) {
      throw new IllegalArgumentException("The plus fraction needs a name such as C7+ or C10+, from C6+, got " + name);
    }
    int groups = input.get("groups").getAsInt();
    int available = CARBON_NUMBER_LIMIT - firstCarbonNumber(plus);
    if (groups > available) {
      throw new IllegalArgumentException(
          name + " has " + available + " carbon numbers in the split. Use fewer groups than " + groups);
    }
    if (FluidCharacterizationRunner.value(plus, "gMol") > MAX_PLUS_MASS) {
      throw new IllegalArgumentException(
          "gMol of " + name + " is above " + MAX_PLUS_MASS + " g/mol, the highest value for the Pedersen split");
    }
  }

  /**
   * Reads the first carbon number of the plus fraction.
   *
   * @param plus plus fraction with a checked name
   * @return 10 for C10+
   */
  static int firstCarbonNumber(JsonObject plus) {
    return Integer.parseInt(plus.get("name").getAsString().replaceAll("[^0-9]", ""));
  }

  /**
   * Lists the cuts with a possible but unusual density.
   *
   * @param input checked laboratory data
   * @param plusMass molar mass used for the plus fraction in g/mol, which a fit can have changed
   * @return one message for each cut, empty for an ordinary oil or gas condensate
   */
  static JsonArray unusualDensities(JsonObject input, double plusMass) {
    JsonArray messages = new JsonArray();
    if (input.has("tbp")) {
      for (JsonElement element : input.getAsJsonArray("tbp")) {
        JsonObject cut = element.getAsJsonObject();
        addIfUnusual(messages, cut, cut.get("gMol").getAsDouble());
      }
    }
    addIfUnusual(messages, input.getAsJsonObject("plus"), plusMass);
    return messages;
  }

  /**
   * Adds a message if the Watson factor of a cut is outside the range of most petroleum cuts.
   *
   * @param messages list to add to
   * @param cut TBP or plus cut
   * @param mass molar mass in g/mol
   */
  private static void addIfUnusual(JsonArray messages, JsonObject cut, double mass) {
    double watson = watsonFactor(mass, cut.get("densityGcm3").getAsDouble());
    if (watson < LOWEST_USUAL_WATSON || watson > HIGHEST_USUAL_WATSON) {
      messages.add(String.format(Locale.ROOT,
          "Unusual density %s g/cm3 of %s at %.1f g/mol: Watson factor %.1f, where most petroleum cuts have 11 to 13 "
              + "(%.2f to %.2f g/cm3). Check the laboratory report.",
          cut.get("densityGcm3"), cut.get("name").getAsString(), mass, watson, densityFor(mass, HIGHEST_USUAL_WATSON),
          densityFor(mass, LOWEST_USUAL_WATSON)));
    }
  }

  /**
   * Estimates the Watson characterization factor from molar mass and density.
   *
   * <p>
   * The factor is the cube root of the boiling point in Rankine divided by the specific gravity. It is about 12.5 to
   * 13.5 for paraffins and 9 to 11 for aromatics. The boiling point is seldom reported for a plus fraction, so it is
   * replaced by the correlation Kw = 4.5579 M^0.15178 SG^-0.84573 of Whitson (SPE Journal, August 1983), which follows
   * from the Riazi-Daubert molar mass correlation.
   * </p>
   *
   * @param mass molar mass in g/mol
   * @param density density at standard conditions in g/cm3, used as specific gravity
   * @return Watson factor
   */
  static double watsonFactor(double mass, double density) {
    return 4.5579 * Math.pow(mass, 0.15178) * Math.pow(density, -0.84573);
  }

  /**
   * Solves {@link #watsonFactor(double, double)} for the density.
   *
   * @param mass molar mass in g/mol
   * @param watson Watson factor
   * @return density in g/cm3
   */
  private static double densityFor(double mass, double watson) {
    return Math.pow(4.5579 * Math.pow(mass, 0.15178) / watson, 1.0 / 0.84573);
  }

  /**
   * Reads a required text.
   *
   * @param record input record
   * @param field field name
   * @return text
   */
  private static String text(JsonObject record, String field) {
    JsonElement value = record.get(field);
    if (value == null || !value.isJsonPrimitive() || value.getAsString().trim().isEmpty()) {
      throw new IllegalArgumentException("Missing or invalid " + field);
    }
    return value.getAsString();
  }
}

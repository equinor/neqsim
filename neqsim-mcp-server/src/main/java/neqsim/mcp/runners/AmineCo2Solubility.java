package neqsim.mcp.runners;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.DoubleUnaryOperator;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import neqsim.thermo.util.amines.AmineKentEisenberg;
import neqsim.thermo.util.amines.AmineSystem;
import neqsim.thermo.util.amines.PitzerAmineEquilibrium;

/**
 * Equilibrium between CO2 and a loaded amine solution, for the analysis {@code amineCO2Solubility} of
 * {@code runChemistry}.
 *
 * <p>
 * The CO2 pressure follows from the loading, or the loading from the CO2 pressure. Both models are in NeqSim core: the
 * Pitzer model for MEA and MDEA, and the Kent-Eisenberg correlation for MEA, DEA and MDEA. This class selects the
 * model, checks the input and says when a state is outside the data that the model was compared with.
 * </p>
 *
 * <p>
 * There is no automatic change of model. A state outside the range of the selected model is refused with a message that
 * names the range, so that one series of calculations never mixes two models without the caller knowing it.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
final class AmineCo2Solubility {
  /** Molal Pitzer model with speciation. Its CO2 pressure is a fugacity. */
  static final String PITZER = "pitzer";
  /** Kent-Eisenberg correlation. Its CO2 pressure is a partial pressure. */
  static final String KENT_EISENBERG = "kent-eisenberg";
  /** Accepted values of the field {@code amineModel}. */
  static final List<String> MODELS = Collections.unmodifiableList(Arrays.asList(PITZER, KENT_EISENBERG));
  /** Accepted values of the field {@code amine}. */
  static final List<String> AMINES = Collections.unmodifiableList(Arrays.asList("MEA", "DEA", "MDEA"));

  /** Total pressure in bara above which the fugacity coefficient of CO2 in the gas cannot be neglected. */
  private static final double IDEAL_GAS_LIMIT_BARA = 10.0;
  /** Lowest temperature in K of the data behind the Pitzer interaction parameters. */
  private static final double PITZER_LOWEST_FITTED_K = 313.0;
  /** Steps that halve the loading interval. 60 steps reach the resolution of a double. */
  private static final int BISECTION_STEPS = 60;

  private final AmineSystem.AmineType amine;
  private final String model;
  private final double temperatureK;
  private final double pressureBara;
  private final double massFraction;
  private final JsonArray warnings = new JsonArray();

  /**
   * Reads and checks the solvent and its state.
   *
   * @param input analysis input with the temperature in degC
   * @throws IllegalArgumentException if a field is missing, unknown or outside the range of the model
   */
  private AmineCo2Solubility(JsonObject input) {
    amine = AmineSystem.AmineType.valueOf(choice(input, "amine", AMINES, null));
    // No Pitzer parameters exist for DEA, so that amine has only one possible model.
    model = choice(input, "amineModel", MODELS, amine == AmineSystem.AmineType.DEA ? KENT_EISENBERG : PITZER);
    if (amine == AmineSystem.AmineType.DEA && PITZER.equals(model)) {
      throw new IllegalArgumentException(
          "The Pitzer model has no parameters for DEA. Use amineModel " + KENT_EISENBERG);
    }
    temperatureK = number(input, "temperature_C") + 273.15;
    pressureBara = number(input, "pressure_bara");
    double weightPercent = number(input, "amine_wtPct");
    if (!(pressureBara > 0.0)) {
      throw new IllegalArgumentException("pressure_bara must be above 0, got " + pressureBara);
    }
    requireRange("amine_wtPct (per cent, CO2-free basis)", weightPercent, 10.0, highestWeightPercent());
    requireRange("temperature_C", temperatureK - 273.15, 20.0, isPitzer() ? 120.0 : 170.0);
    massFraction = weightPercent / 100.0;
  }

  /**
   * Runs the analysis.
   *
   * @param input analysis input with {@code amine}, {@code amine_wtPct}, {@code temperature_C}, {@code pressure_bara}
   * and either {@code co2Loading_molPerMol} or {@code pCO2_bar}
   * @return equilibrium state, with the applicability limits in {@code warnings}
   * @throws IllegalArgumentException if the input is incomplete, contradictory or outside the range of the model
   */
  static JsonObject run(JsonObject input) {
    boolean fromLoading = present(input, "co2Loading_molPerMol");
    if (fromLoading == present(input, "pCO2_bar")) {
      throw new IllegalArgumentException("Give either co2Loading_molPerMol, to calculate the CO2 pressure, or "
          + "pCO2_bar, to calculate the loading");
    }
    AmineCo2Solubility state = new AmineCo2Solubility(input);
    double loading = fromLoading ? state.checkedLoading(number(input, "co2Loading_molPerMol"))
        : state.loadingAt(number(input, "pCO2_bar"));
    return state.result(loading, fromLoading);
  }

  /**
   * Inverts the isotherm. The CO2 pressure rises with the loading in the range of both models, so there is one answer.
   *
   * @param co2PressureBar CO2 fugacity for the Pitzer model, or partial pressure for Kent-Eisenberg, in bar
   * @return loading in mol CO2 per mol amine
   * @throws IllegalArgumentException if the pressure is impossible or needs a loading outside the range of the model
   */
  private double loadingAt(double co2PressureBar) {
    requireRange("pCO2_bar (not above pressure_bara)", co2PressureBar, 0.0, pressureBara);
    double highest = highestLoading();
    double reachable = co2Pressure(highest);
    if (co2PressureBar > reachable) {
      throw new IllegalArgumentException(String.format(Locale.ROOT,
          "A CO2 pressure of %.4g bar needs a loading above %.2f mol/mol, which is the limit of the %s model for %s "
              + "(%.4g bar at this state)",
          co2PressureBar, highest, model, amine, reachable));
    }
    if (isPitzer()) {
      return PitzerAmineEquilibrium.loadingAtFugacity(amine, temperatureK, pressureBara, massFraction, co2PressureBar);
    }
    return bisect(this::co2Pressure, co2PressureBar, highest);
  }

  /**
   * Finds the loading of a rising isotherm by halving the interval.
   *
   * @param isotherm CO2 pressure in bar as a function of the loading
   * @param target wanted CO2 pressure in bar, not above the value at the upper limit
   * @param upperLimit highest loading
   * @return loading in mol CO2 per mol amine
   */
  private static double bisect(DoubleUnaryOperator isotherm, double target, double upperLimit) {
    double lower = 0.0;
    double upper = upperLimit;
    for (int step = 0; step < BISECTION_STEPS; step++) {
      double middle = 0.5 * (lower + upper);
      if (isotherm.applyAsDouble(middle) < target) {
        lower = middle;
      } else {
        upper = middle;
      }
    }
    return 0.5 * (lower + upper);
  }

  /**
   * Calculates the CO2 pressure over the solution with the selected model.
   *
   * @param loading loading in mol CO2 per mol amine
   * @return CO2 fugacity or partial pressure in bar
   */
  private double co2Pressure(double loading) {
    return isPitzer() ? speciation(loading).co2FugacityBar() : kentEisenbergPressure(loading);
  }

  /**
   * Calculates the Kent-Eisenberg CO2 pressure with the same molar mass and density as the amine equipment.
   *
   * @param loading loading in mol CO2 per mol amine
   * @return CO2 partial pressure in bar
   */
  private double kentEisenbergPressure(double loading) {
    AmineSystem solvent = new AmineSystem(amine, temperatureK, pressureBara);
    solvent.setAmineConcentration(massFraction);
    solvent.setCO2Loading(loading);
    return solvent.getCO2PartialPressure();
  }

  /**
   * Calculates the Pitzer speciation.
   *
   * @param loading loading in mol CO2 per mol amine
   * @return converged liquid state
   */
  private PitzerAmineEquilibrium.Result speciation(double loading) {
    return PitzerAmineEquilibrium.calculate(amine, temperatureK, pressureBara, massFraction, loading);
  }

  /**
   * Builds the reply for a solved state.
   *
   * @param loading loading in mol CO2 per mol amine
   * @param fromLoading true when the loading was given and the CO2 pressure calculated
   * @return data of the reply
   */
  private JsonObject result(double loading, boolean fromLoading) {
    JsonObject data = new JsonObject();
    data.addProperty("amine", amine.name());
    data.addProperty("amine_wtPct", 100.0 * massFraction);
    data.addProperty("temperature_C", temperatureK - 273.15);
    data.addProperty("pressure_bara", pressureBara);
    data.addProperty("amineModel", model);
    data.addProperty("calculated", fromLoading ? "pCO2_bar" : "co2Loading_molPerMol");
    data.addProperty("co2Loading_molPerMol", loading);
    if (isPitzer()) {
      PitzerAmineEquilibrium.Result liquid = speciation(loading);
      data.addProperty("pCO2_bar", liquid.co2FugacityBar());
      data.addProperty("pCO2Basis", "CO2 fugacity");
      data.add("liquid", liquidState(liquid));
    } else {
      data.addProperty("pCO2_bar", kentEisenbergPressure(loading));
      data.addProperty("pCO2Basis", "CO2 partial pressure");
    }
    addApplicabilityWarnings(loading);
    data.add("warnings", warnings);
    return data;
  }

  /**
   * Reports the speciation. All amounts are per kg of free water, as in the core model.
   *
   * @param liquid converged liquid state
   * @return pH, activity and species of the solution
   */
  private static JsonObject liquidState(PitzerAmineEquilibrium.Result liquid) {
    JsonObject row = new JsonObject();
    row.addProperty("pH", liquid.pH());
    row.addProperty("waterActivity", liquid.waterActivity());
    row.addProperty("ionicStrength_molPerKgWater", liquid.ionicStrength());
    JsonObject species = new JsonObject();
    species.addProperty("freeAmine", liquid.freeAmine());
    species.addProperty("protonatedAmine", liquid.protonatedAmine());
    species.addProperty("carbamate", liquid.carbamate());
    species.addProperty("bicarbonate", liquid.bicarbonate());
    species.addProperty("carbonate", liquid.carbonate());
    species.addProperty("molecularCO2", liquid.molecularCO2());
    row.add("species_molPerKgWater", species);
    return row;
  }

  /**
   * Names the states where the model was not compared with measurements, or is known to deviate. The limits are those
   * of the guide {@code docs/thermo/amine_co2_solubility.md}.
   *
   * @param loading loading in mol CO2 per mol amine
   */
  private void addApplicabilityWarnings(double loading) {
    double temperatureC = temperatureK - 273.15;
    if (pressureBara > IDEAL_GAS_LIMIT_BARA) {
      warnings.add(String.format(Locale.ROOT,
          "pCO2_bar is the CO2 %s. At %.4g bara it differs from mole fraction times pressure in the gas. Multiply by "
              + "the fugacity coefficient of CO2, or use SimpleAmineAbsorber with usePitzerEquilibrium in runProcess",
          isPitzer() ? "fugacity" : "pressure of an ideal gas", pressureBara));
    }
    if (isPitzer()) {
      if (temperatureK < PITZER_LOWEST_FITTED_K) {
        warnings.add("The Pitzer parameters are fitted from 40 C. This temperature is an extrapolation");
      }
      if (amine == AmineSystem.AmineType.MDEA && massFraction > 0.40 && loading > 0.70) {
        warnings.add("Rich, concentrated MDEA: at 50 wt%, 50 C and a loading of 0.886 the CO2 fugacity is twice the "
            + "measured value. Use measured data for design");
      }
      return;
    }
    if (amine == AmineSystem.AmineType.DEA) {
      warnings.add("The Kent-Eisenberg constants of DEA are not compared with measured data. Use only for trends");
    } else if (amine == AmineSystem.AmineType.MEA && loading > 0.0 && loading < 0.20) {
      warnings.add("Below a loading of 0.2 the Kent-Eisenberg CO2 pressure over MEA is up to four times too low. "
          + "Use amineModel " + PITZER);
    } else if (amine == AmineSystem.AmineType.MDEA && Math.abs(temperatureC - 40.0) > 5.0) {
      warnings.add("The Kent-Eisenberg constants of MDEA are compared with measured data only at 40 C. Use amineModel "
          + PITZER);
    }
    if (amine == AmineSystem.AmineType.MEA && temperatureC < 40.0) {
      warnings.add("The Kent-Eisenberg constants of MEA are fitted from 40 C. This temperature is an extrapolation");
    }
  }

  /**
   * Checks a given loading against the range of the model.
   *
   * @param loading loading in mol CO2 per mol amine
   * @return the same loading
   * @throws IllegalArgumentException if it is outside the range
   */
  private double checkedLoading(double loading) {
    requireRange("co2Loading_molPerMol", loading, 0.0, highestLoading());
    return loading;
  }

  /**
   * Gives the highest loading of the selected model.
   *
   * @return loading in mol CO2 per mol amine
   */
  private double highestLoading() {
    if (isPitzer()) {
      return PitzerAmineEquilibrium.maximumLoading(amine);
    }
    return amine == AmineSystem.AmineType.MEA ? 1.3 : 1.0;
  }

  /**
   * Gives the highest amine concentration of the selected model.
   *
   * @return concentration in weight per cent
   */
  private double highestWeightPercent() {
    if (amine == AmineSystem.AmineType.MEA) {
      return isPitzer() ? 35.0 : 44.0;
    }
    return 50.0;
  }

  /**
   * Tells which model is selected.
   *
   * @return true for the Pitzer model
   */
  private boolean isPitzer() {
    return PITZER.equals(model);
  }

  /**
   * Tells if a field has a value.
   *
   * @param input analysis input
   * @param field field name
   * @return true if the field is there and is not null
   */
  private static boolean present(JsonObject input, String field) {
    return input.has(field) && !input.get(field).isJsonNull();
  }

  /**
   * Reads a required number.
   *
   * @param input analysis input
   * @param field field name
   * @return finite value
   * @throws IllegalArgumentException if the field is missing or is not a finite number
   */
  private static double number(JsonObject input, String field) {
    if (!present(input, field)) {
      throw new IllegalArgumentException("amineCO2Solubility needs the field " + field);
    }
    double value;
    try {
      value = input.get(field).getAsDouble();
    } catch (NumberFormatException | UnsupportedOperationException | IllegalStateException ex) {
      throw new IllegalArgumentException(field + " must be a number, got " + input.get(field), ex);
    }
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException(field + " must be finite, got " + value);
    }
    return value;
  }

  /**
   * Reads a name from a fixed list, in upper or lower case.
   *
   * @param input analysis input
   * @param field field name
   * @param allowed accepted names
   * @param standard value when the field is absent, or null when the field is required
   * @return name as it is written in the list
   * @throws IllegalArgumentException if the field is missing or the name is not in the list
   */
  private static String choice(JsonObject input, String field, List<String> allowed, String standard) {
    if (!present(input, field) && standard != null) {
      return standard;
    }
    String given = present(input, field) ? input.get(field).getAsString().trim() : "nothing";
    for (String name : allowed) {
      if (name.equalsIgnoreCase(given)) {
        return name;
      }
    }
    throw new IllegalArgumentException(field + " must be one of " + allowed + ", got " + given);
  }

  /**
   * Refuses a value outside a closed range.
   *
   * @param name quantity for the message
   * @param value value to check
   * @param low lowest accepted value
   * @param high highest accepted value
   * @throws IllegalArgumentException if the value is outside the range
   */
  private static void requireRange(String name, double value, double low, double high) {
    // The tolerance only removes rounding from the change between degC and K.
    double tolerance = 1.0e-9 * Math.max(1.0, Math.abs(high));
    if (!(value >= low - tolerance && value <= high + tolerance)) {
      throw new IllegalArgumentException(
          String.format(Locale.ROOT, "%s must be from %.4g to %.4g, got %.6g", name, low, high, value));
    }
  }
}

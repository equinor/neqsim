package neqsim.pvtsimulation.flowassurance;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleUnaryOperator;

/**
 * Scale from a closed water with carbonate: calcite, gypsum and anhydrite, with the pH from the charge balance.
 *
 * <p>
 * The aqueous chemistry is that of {@link ReactiveScaleEquilibrium}, which works at a fixed pH. Here the pH is found
 * where the ions have electrical balance, first for the water before scale forms, and then for the water after. No gas
 * leaves the water. All amounts are in mol per kg water in the feed.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class ClosedScaleEquilibrium implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final double CHARGE_TOLERANCE = 1.0e-11;
  private static final double LOWEST_PH = 2.0;
  private static final double HIGHEST_PH = 13.0;
  private static final List<String> SUPPORTED = Collections
      .unmodifiableList(Arrays.asList("Na+", "K+", "Ca++", "Mg++", "Cl-", "SO4--", "HCO3-", "CO3--", "CO2"));

  private final double feedPH;
  private final double finalPH;
  private final Map<String, Double> feedSaturationIndices;
  private final ReactiveScaleEquilibrium equilibrium;
  private final List<String> limitations;

  private ClosedScaleEquilibrium(double feedPH, double finalPH, ReactiveScaleEquilibrium feed,
      ReactiveScaleEquilibrium equilibrium, List<String> limitations) {
    this.feedPH = feedPH;
    this.finalPH = finalPH;
    this.feedSaturationIndices = feed.getInitialSaturationIndices();
    this.equilibrium = equilibrium;
    this.limitations = Collections.unmodifiableList(limitations);
  }

  /**
   * Tells whether all components of a water can be used.
   *
   * @param components component names, with or without water
   * @return true when the model has all of them
   */
  public static boolean supports(Iterable<String> components) {
    for (String name : components) {
      if (!"water".equals(name) && !SUPPORTED.contains(name)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Calculates the scale that forms.
   *
   * @param model activity model
   * @param temperatureK temperature in K
   * @param pressureBara pressure in bara
   * @param molalities analysis in mol per kg water: Na+, K+, Ca++, Mg++, Cl-, SO4--, HCO3-, CO3-- and CO2
   * @return equilibrium with the pH before and after
   * @throws IllegalArgumentException if a component is not supported or the ions do not have electrical balance
   * @throws IllegalStateException if no pH gives electrical balance
   */
  public static ClosedScaleEquilibrium solve(ScaleBrineActivities.Model model, double temperatureK, double pressureBara,
      Map<String, Double> molalities) {
    if (!supports(molalities.keySet())) {
      throw new IllegalArgumentException(
          "Scale from water with carbonate covers " + SUPPORTED + ", not all of " + molalities.keySet());
    }
    double potassium = amount(molalities, "K+");
    double sodium = amount(molalities, "Na+") + potassium;
    double calcium = amount(molalities, "Ca++");
    double magnesium = amount(molalities, "Mg++");
    double chloride = amount(molalities, "Cl-");
    double sulfate = amount(molalities, "SO4--");
    double bicarbonate = amount(molalities, "HCO3-");
    double carbonate = amount(molalities, "CO3--");
    double positive = sodium + 2.0 * (calcium + magnesium);
    double negative = chloride + 2.0 * (sulfate + carbonate) + bicarbonate;
    if (Math.abs(positive - negative) > 1.0e-6 * Math.max(positive, 1.0e-6)) {
      throw new IllegalArgumentException(
          "The ions do not have electrical balance: " + positive + " and " + negative + " equivalents per kg water");
    }
    // A last rounding error goes to chloride, so that the pH search has an exact target.
    double balancedChloride = Math.max(0.0, chloride + positive - negative);
    double carbon = bicarbonate + carbonate + amount(molalities, "CO2");

    ScalePredictionCalculator water = new ScalePredictionCalculator();
    water.setTemperatureCelsius(temperatureK - 273.15);
    water.setPressureBara(pressureBara);
    water.setCalciumConcentration(calcium * 40078.0);
    water.setMagnesiumConcentration(magnesium * 24305.0);
    water.setSodiumConcentration(sodium * 22989.77);
    water.setSulphateConcentration(sulfate * 96060.0);
    double feed = balancedPH(pH -> feedCharge(
        ReactiveScaleEquilibrium.solve(model, water, pH, 1.0, balancedChloride, carbon).getInitialSpeciesMolalities()));
    double end = balancedPH(pH -> ReactiveScaleEquilibrium.solve(model, water, pH, 1.0, balancedChloride, carbon)
        .getChargeResidualEqPerL());

    ReactiveScaleEquilibrium equilibrium = ReactiveScaleEquilibrium.solve(model, water, end, 1.0, balancedChloride,
        carbon);
    List<String> notes = new ArrayList<>();
    notes.add("Closed water: no CO2 leaves or enters. The pH is from the charge balance");
    if (potassium > 0.0) {
      notes.add("Potassium is counted as sodium");
    }
    for (String note : equilibrium.getLimitations()) {
      if (!note.startsWith("Fixed proton activity")) {
        notes.add(note);
      }
    }
    return new ClosedScaleEquilibrium(feed, end,
        ReactiveScaleEquilibrium.solve(model, water, feed, 1.0, balancedChloride, carbon), equilibrium, notes);
  }

  private static double amount(Map<String, Double> molalities, String name) {
    double value = molalities.getOrDefault(name, 0.0);
    if (!Double.isFinite(value) || value < 0.0) {
      throw new IllegalArgumentException("The amount of " + name + " must be zero or more, but is " + value);
    }
    return value;
  }

  private static double feedCharge(Map<String, Double> species) {
    double charge = 0.0;
    for (Map.Entry<String, Double> entry : species.entrySet()) {
      String name = entry.getKey();
      long plus = name.chars().filter(c -> c == '+').count();
      long minus = name.chars().filter(c -> c == '-').count();
      charge += (plus - minus) * entry.getValue();
    }
    return charge;
  }

  /**
   * Finds the pH without net charge. The charge goes down when the pH goes up.
   *
   * @param charge net charge as a function of pH, in equivalents per kg water
   * @return pH
   */
  private static double balancedPH(DoubleUnaryOperator charge) {
    double low = 7.0;
    double lowCharge = charge.applyAsDouble(low);
    double high = low;
    double highCharge = lowCharge;
    while (lowCharge < 0.0 && low > LOWEST_PH) {
      high = low;
      highCharge = lowCharge;
      low -= 1.0;
      lowCharge = charge.applyAsDouble(low);
    }
    while (highCharge > 0.0 && high < HIGHEST_PH) {
      low = high;
      lowCharge = highCharge;
      high += 1.0;
      highCharge = charge.applyAsDouble(high);
    }
    if (lowCharge < 0.0 || highCharge > 0.0) {
      throw new IllegalStateException(
          "No pH between " + LOWEST_PH + " and " + HIGHEST_PH + " gives electrical balance in the water");
    }
    if (lowCharge == 0.0) {
      return low;
    }
    int side = 0;
    double pH = high;
    for (int i = 0; i < 100 && high - low > 1.0e-13; i++) {
      pH = i % 10 == 9 ? 0.5 * (low + high) : (low * highCharge - high * lowCharge) / (highCharge - lowCharge);
      double value = charge.applyAsDouble(pH);
      if (Math.abs(value) <= CHARGE_TOLERANCE) {
        return pH;
      }
      if (value > 0.0) {
        low = pH;
        lowCharge = value;
        highCharge = side > 0 ? 0.5 * highCharge : highCharge;
        side = 1;
      } else {
        high = pH;
        highCharge = value;
        lowCharge = side < 0 ? 0.5 * lowCharge : lowCharge;
        side = -1;
      }
    }
    return pH;
  }

  /** @return pH of the water before scale forms */
  public double getFeedPH() {
    return feedPH;
  }

  /** @return pH of the water after scale has formed */
  public double getFinalPH() {
    return finalPH;
  }

  /** @return saturation indices of the water before scale forms */
  public Map<String, Double> getFeedSaturationIndices() {
    return new LinkedHashMap<>(feedSaturationIndices);
  }

  /** @return water and solids after scale has formed, on the basis of 1 kg water in the feed */
  public ReactiveScaleEquilibrium getEquilibrium() {
    return equilibrium;
  }

  /** @return limits of the calculation */
  public List<String> getLimitations() {
    return new ArrayList<>(limitations);
  }
}

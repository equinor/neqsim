package neqsim.pvtsimulation.flowassurance;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Activity coefficients of the scale ions in salty water, where the Davies equation does not hold.
 *
 * <p>
 * Uses the Pitzer model with the PHREEQC parameters in {@link ScaleBrineActivities}. A water analysis is seldom
 * complete, so the class fills in what is missing: sodium chloride up to the dissolved solids, and chloride for the
 * charge balance. The carbonate parameters have no barium and strontium, and the sulfate parameters no magnesium.
 * Barium and strontium therefore come from the sulfate parameters with magnesium counted as calcium. There are no
 * parameters for iron, which gets the coefficient of magnesium.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class SaltyWaterActivities {
  /** Molality of an ion that is absent, so that it still gets an activity coefficient. */
  private static final double TRACE = 1.0e-9;
  private static final double SODIUM_G_PER_MOL = 22.990;
  private static final double CHLORIDE_G_PER_MOL = 35.453;

  private final double solventKgPerL;
  private final double chlorideMolPerL;
  private final double addedSodiumChlorideMgPerL;
  private final double waterActivity;
  private final Map<String, Double> coefficients = new LinkedHashMap<String, Double>();
  private final double sulphateWithBarium;

  /**
   * Calculates the activity coefficients.
   *
   * @param temperatureK temperature in K
   * @param pressureBara pressure in bara
   * @param ions total amounts of Na+, Ca++, Mg++, Ba++, Sr++, Fe++, SO4--, HCO3- and CO3-- in mol/L
   * @param knownMgPerL mass of these ions in mg/L
   * @param tdsMgPerL total dissolved solids in mg/L
   */
  SaltyWaterActivities(double temperatureK, double pressureBara, Map<String, Double> ions, double knownMgPerL,
      double tdsMgPerL) {
    double charge = ions.get("Na+") + 2.0 * (ions.get("Ca++") + ions.get("Mg++") + ions.get("Ba++") + ions.get("Sr++")
        + ions.get("Fe++") - ions.get("SO4--") - ions.get("CO3--")) - ions.get("HCO3-");
    double sodium = ions.get("Na+") + Math.max(0.0, -charge);
    double chloride = Math.max(0.0, charge);
    double known = knownMgPerL + 1000.0 * (CHLORIDE_G_PER_MOL * chloride + SODIUM_G_PER_MOL * Math.max(0.0, -charge));
    addedSodiumChlorideMgPerL = Math.max(0.0, tdsMgPerL - known);
    double added = addedSodiumChlorideMgPerL / 1000.0 / (SODIUM_G_PER_MOL + CHLORIDE_G_PER_MOL);
    chlorideMolPerL = chloride + added;
    double salt = Math.max(known, tdsMgPerL) / 1.0e6;
    // Density of water with sodium chloride at 25 C in kg/L, less the salt.
    solventKgPerL = 0.9970 + 0.665 * salt - salt;

    Map<String, Double> molality = new LinkedHashMap<String, Double>();
    molality.put("Na+", (sodium + added) / solventKgPerL + TRACE);
    molality.put("Ca++", ions.get("Ca++") / solventKgPerL + TRACE);
    molality.put("Mg++",
        (ions.get("Mg++") + ions.get("Fe++") + ions.get("Ba++") + ions.get("Sr++")) / solventKgPerL + TRACE);
    molality.put("SO4--", ions.get("SO4--") / solventKgPerL + TRACE);
    molality.put("HCO3-", ions.get("HCO3-") / solventKgPerL + TRACE);
    molality.put("CO3--", ions.get("CO3--") / solventKgPerL + TRACE);
    ScaleBrineActivities carbonate = ScaleBrineActivities.evaluateReactive(ScaleBrineActivities.Model.PITZER,
        temperatureK, pressureBara, balanced(molality));
    waterActivity = carbonate.getWaterActivity();
    for (String ion : new String[] {"Na+", "Ca++", "Mg++", "SO4--", "HCO3-", "CO3--", "Cl-"}) {
      coefficients.put(ion, carbonate.getActivityCoefficient(ion));
    }
    coefficients.put("Fe++", coefficients.get("Mg++"));

    molality.put("Ca++", (ions.get("Ca++") + ions.get("Mg++") + ions.get("Fe++")) / solventKgPerL + TRACE);
    molality.remove("Mg++");
    molality.remove("CO3--");
    molality.remove("HCO3-");
    molality.put("Ba++", ions.get("Ba++") / solventKgPerL + TRACE);
    molality.put("Sr++", ions.get("Sr++") / solventKgPerL + TRACE);
    ScaleBrineActivities sulphate = ScaleBrineActivities.evaluate(ScaleBrineActivities.Model.PITZER, temperatureK,
        pressureBara, balanced(molality));
    coefficients.put("Ba++", sulphate.getActivityCoefficient("Ba++"));
    coefficients.put("Sr++", sulphate.getActivityCoefficient("Sr++"));
    sulphateWithBarium = sulphate.getActivityCoefficient("SO4--");
  }

  /**
   * Adds chloride, or sodium when there are more anions than cations, so that the charges are balanced.
   *
   * @param molality molality of each ion except chloride
   * @return copy with chloride
   */
  private static Map<String, Double> balanced(Map<String, Double> molality) {
    double charge = 0.0;
    for (Map.Entry<String, Double> ion : molality.entrySet()) {
      String name = ion.getKey();
      int size = name.endsWith("++") || name.endsWith("--") ? 2 : 1;
      charge += (name.endsWith("+") ? size : -size) * ion.getValue();
    }
    Map<String, Double> result = new LinkedHashMap<String, Double>(molality);
    if (charge < TRACE) {
      result.put("Na+", result.get("Na+") + TRACE - charge);
      charge = TRACE;
    }
    result.put("Cl-", charge);
    return result;
  }

  /**
   * Gets the factor that changes the product of two amounts in mol/L to the product of the two activities.
   *
   * @param cation cation of the mineral
   * @param anion anion of the mineral
   * @return product of the activity coefficients, divided by the square of the water in kg/L
   */
  double activityProduct(String cation, String anion) {
    boolean fromSulphateSet = "Ba++".equals(cation) || "Sr++".equals(cation);
    double anionCoefficient = fromSulphateSet && "SO4--".equals(anion) ? sulphateWithBarium : coefficients.get(anion);
    return coefficients.get(cation) * anionCoefficient / (solventKgPerL * solventKgPerL);
  }

  /**
   * Gets one activity coefficient.
   *
   * @param ion name of the ion
   * @return molal activity coefficient
   */
  double coefficient(String ion) {
    return coefficients.get(ion);
  }

  /** @return water in kg for each litre of brine */
  double getSolventKgPerL() {
    return solventKgPerL;
  }

  /** @return activity of the water */
  double getWaterActivity() {
    return waterActivity;
  }

  /** @return chloride from the charge balance and the added salt in mg/L */
  double getChlorideMgPerL() {
    return chlorideMolPerL * CHLORIDE_G_PER_MOL * 1000.0;
  }

  /** @return sodium chloride that was added to reach the dissolved solids in mg/L */
  double getAddedSodiumChlorideMgPerL() {
    return addedSodiumChlorideMgPerL;
  }
}

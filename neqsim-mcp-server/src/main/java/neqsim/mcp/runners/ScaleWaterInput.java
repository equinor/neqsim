package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.pvtsimulation.flowassurance.ClosedScaleEquilibrium;
import neqsim.thermo.phase.PitzerParameterDatasets;

/**
 * The water of a scale equilibrium analysis: which ions are used, how it gets electrical balance, and which calculation
 * can take it.
 *
 * <p>
 * No calculation takes every ion of a produced water. The sulfate parameters have no carbonate reactions, and the
 * carbonate calculation has no barium or strontium. This class finds the ions and minerals that stop a calculation
 * before it starts, so that the message can say what to change. It also leaves out the ions in {@code ignoreIons} and
 * restores the electrical balance with one ion. Each change is written in the reply.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class ScaleWaterInput {
  /** Ion that restores the balance when ions are left out and the user names no other. */
  private static final String DEFAULT_BALANCE_ION = "Cl-";

  /** Error in the electrical balance of a water analysis, in per cent, that is common to accept. */
  private static final double ACCEPTED_IMBALANCE_PERCENT = 5.0;

  /** Relative charge that counts as rounding. The limit of the calculation itself is 1e-12. */
  private static final double ROUNDING = 1.0e-14;

  /** Ion component amounts used by the equilibrium calculation, in moles. */
  private final Map<String, Double> components;
  /** JSON object describing changes made to the supplied water analysis. */
  private final JsonObject changes = new JsonObject();
  /** Non-blocking warnings about the supplied water analysis. */
  private final List<String> warnings = new ArrayList<>();

  /**
   * Prepares the water.
   *
   * @param input analysis input, with the optional fields {@code ignoreIons} and {@code chargeBalanceIon}
   * @param supplied amounts in mol that the user gave
   * @param minerals names of the minerals that the user asked for
   * @throws IllegalArgumentException if an ion cannot be left out or cannot restore the balance
   */
  ScaleWaterInput(JsonObject input, Map<String, Double> supplied, Collection<String> minerals) {
    components = new TreeMap<>(supplied);
    // A component without amount changes no result, but could make a calculation refuse the water.
    components.values().removeIf(amount -> amount == 0.0);
    double imbalance = imbalancePercent(components);

    List<String> ignored = ignoredIons(input, supplied);
    leaveOut(ignored, minerals);
    boolean named = input.has("chargeBalanceIon") && !input.get("chargeBalanceIon").isJsonNull();
    if (named || !ignored.isEmpty()) {
      String ion = named ? input.get("chargeBalanceIon").getAsString().trim() : DEFAULT_BALANCE_ION;
      if (ignored.contains(ion)) {
        throw new IllegalArgumentException(
            ion + " is in 'ignoreIons', so it cannot restore the electrical balance. Set 'chargeBalanceIon' to an ion "
                + "that stays in the water");
      }
      balanceWith(ion, minerals);
      if (imbalance > ACCEPTED_IMBALANCE_PERCENT) {
        warnings.add(String.format(Locale.ROOT,
            "The water had an error of %.1f %% in the electrical balance before %s was changed. Above %.0f %% the "
                + "analysis can have a wrong or missing ion",
            imbalance, ion, ACCEPTED_IMBALANCE_PERCENT));
      }
    }
  }

  /**
   * Returns the ion amounts used in the calculation, excluding zero-valued components.
   *
   * @return ion amounts in moles
   */
  Map<String, Double> getComponents() {
    return components;
  }

  /**
   * Writes the changes of the water, and their warnings, in the reply.
   *
   * @param data data of the reply
   */
  void report(JsonObject data) {
    if (changes.size() > 0) {
      data.add("waterChanges", changes);
    }
    if (warnings.isEmpty()) {
      return;
    }
    if (!data.has("warnings")) {
      data.add("warnings", new JsonArray());
    }
    warnings.forEach(data.getAsJsonArray("warnings")::add);
  }

  /**
   * Stops a calculation that has no parameters for this water, and says which ions and minerals are the reason.
   *
   * <p>
   * Call this when the water with carbonate cannot go to {@link ClosedScaleEquilibrium}. Calcite is refused for both
   * activity models. The general electrolyte CPA calculation finds far too little carbonate, so it would show no
   * calcite in a water that is much oversaturated.
   * </p>
   *
   * @param minerals names of the minerals that the user asked for
   * @param carbonateMinerals names of the minerals in the carbonate calculation
   * @param model activity model
   * @param dataset Pitzer parameters
   * @throws IllegalArgumentException if the calculation cannot take the water
   */
  void requireSolvable(Collection<String> minerals, Collection<String> carbonateMinerals, String model,
      String dataset) {
    boolean pitzer = "pitzer".equals(model);
    if (!pitzer && !"electrolyte-cpa".equals(model)) {
      return;
    }
    requireIonsOfSulfateMinerals(minerals);
    if (hasCarbonate(components) && minerals.contains("CaCO3")) {
      throw new IllegalArgumentException(calciteMessage(minerals, carbonateMinerals));
    }
    if (pitzer) {
      requireCarbonateIon(minerals);
    }
    if (pitzer && "phreeqc-scale-sulfate".equals(dataset)) {
      List<String> outside = new ArrayList<>(components.keySet());
      outside.remove("water");
      outside.removeAll(PitzerParameterDatasets.getScaleSulfateIons());
      if (!outside.isEmpty()) {
        throw new IllegalArgumentException("The Pitzer parameters phreeqc-scale-sulfate do not cover " + names(outside)
            + ". They cover " + names(PitzerParameterDatasets.getScaleSulfateIons()) + ". Leave out " + names(outside)
            + " with 'ignoreIons': " + quoted(outside) + ", or use model electrolyte-cpa");
      }
    }
    if (!pitzer) {
      warnAboutCarbonateMinerals(minerals);
    }
  }

  /**
   * Adds what the sulfate parameters leave out for a water with bicarbonate.
   *
   * @param data data of the reply
   * @param dataset Pitzer parameters
   */
  void reportFixedBicarbonate(JsonObject data, String dataset) {
    if ("phreeqc-scale-sulfate".equals(dataset) && components.containsKey("HCO3-")) {
      data.getAsJsonArray("qualificationLimitations").add("HCO3- has a fixed amount: it changes the activity of the "
          + "other ions, but pH, CO2 and calcite are not calculated");
    }
  }

  /**
   * Tells whether a water has carbonate.
   *
   * @param components amounts in mol
   * @return true with HCO3-, CO3-- or CO2
   */
  static boolean hasCarbonate(Map<String, Double> components) {
    return components.getOrDefault("HCO3-", 0.0) + components.getOrDefault("CO3--", 0.0)
        + components.getOrDefault("CO2", 0.0) > 0.0;
  }

  /**
   * Returns the charge that the name of a component shows.
   *
   * @param name component name, for example Ca++
   * @return charge number, 0 for a neutral component
   */
  static int charge(String name) {
    int end = name.length();
    int charge = 0;
    while (end > 0 && (name.charAt(end - 1) == '+' || name.charAt(end - 1) == '-')) {
      charge += name.charAt(--end) == '+' ? 1 : -1;
    }
    return charge;
  }

  /**
   * Reads the ions to leave out.
   *
   * @param input analysis input
   * @param supplied amounts in mol that the user gave
   * @return names, empty when the user leaves out none
   * @throws IllegalArgumentException if the field is no array or has a name that is not in the water
   */
  private static List<String> ignoredIons(JsonObject input, Map<String, Double> supplied) {
    if (!input.has("ignoreIons") || input.get("ignoreIons").isJsonNull()) {
      return Collections.emptyList();
    }
    if (!input.get("ignoreIons").isJsonArray()) {
      throw new IllegalArgumentException("'ignoreIons' must be a JSON array of component names, for example [\"K+\"]");
    }
    List<String> ignored = new ArrayList<>();
    for (JsonElement element : input.getAsJsonArray("ignoreIons")) {
      String name = element.isJsonPrimitive() ? element.getAsString().trim() : "";
      if ("water".equalsIgnoreCase(name) || !supplied.containsKey(name)) {
        throw new IllegalArgumentException("'ignoreIons' has " + element
            + ", which is not an ion in 'components'. Use names from " + names(supplied.keySet()));
      }
      if (!ignored.contains(name)) {
        ignored.add(name);
      }
    }
    return ignored;
  }

  /**
   * Removes ions from the water, with a warning for each.
   *
   * @param ignored ions to leave out
   * @param minerals minerals that the user asked for
   */
  private void leaveOut(List<String> ignored, Collection<String> minerals) {
    double equivalents = equivalents(components);
    JsonObject removed = new JsonObject();
    for (String ion : ignored) {
      for (String mineral : minerals) {
        if (isPartOf(ion, mineral)) {
          throw new IllegalArgumentException(ion + " is part of " + mineral + ", so it cannot be in 'ignoreIons'");
        }
      }
      Double amount = components.remove(ion);
      if (amount == null) {
        continue;
      }
      removed.addProperty(ion, amount);
      double share = equivalents > 0.0 ? 100.0 * Math.abs(charge(ion)) * amount / equivalents : 0.0;
      warnings.add(String.format(Locale.ROOT,
          "%s is left out as asked: %.4g mol, %.2g %% of the charge in the water. Its effect on the result is not "
              + "calculated",
          ion, amount, share));
    }
    if (removed.size() > 0) {
      changes.add("ignored_mol", removed);
    }
  }

  /**
   * Changes the amount of one ion until the water has no net charge.
   *
   * @param ion ion to change. It can be absent from the water
   * @param minerals minerals that the user asked for
   */
  private void balanceWith(String ion, Collection<String> minerals) {
    int charge = charge(ion);
    if (charge == 0) {
      throw new IllegalArgumentException("'chargeBalanceIon' must be an ion such as Cl- or Na+, but is '" + ion + "'");
    }
    double residual = netCharge(components);
    if (Math.abs(residual) <= ROUNDING * equivalents(components)) {
      return;
    }
    double before = components.getOrDefault(ion, 0.0);
    double after = before - residual / charge;
    if (after < 0.0) {
      throw new IllegalArgumentException(String.format(Locale.ROOT,
          "%s cannot restore the electrical balance: %.4g mol must be removed, but the water has %.4g mol. Set "
              + "'chargeBalanceIon' to an ion with the opposite charge",
          ion, before - after, before));
    }
    components.put(ion, after);
    for (String mineral : minerals) {
      if (isPartOf(ion, mineral) && Math.abs(after - before) > 0.01 * ACCEPTED_IMBALANCE_PERCENT * before) {
        warnings.add(String.format(Locale.ROOT,
            "%s is part of %s and was changed from %.4g to %.4g mol to restore the electrical balance, which changes "
                + "the result. Use an ion that is not in the mineral",
            ion, mineral, before, after));
      }
    }
    JsonObject balance = new JsonObject();
    balance.addProperty("ion", ion);
    balance.addProperty("supplied_mol", before);
    balance.addProperty("used_mol", after);
    balance.addProperty("chargeBefore_mol", residual);
    changes.add("chargeBalance", balance);
  }

  /**
   * Stops barite and celestite in a water without one of their ions.
   *
   * @param minerals minerals that the user asked for
   * @throws IllegalArgumentException if an ion is missing
   */
  private void requireIonsOfSulfateMinerals(Collection<String> minerals) {
    for (String mineral : minerals) {
      String cation = "BaSO4".equals(mineral) ? "Ba++" : "SrSO4".equals(mineral) ? "Sr++" : null;
      if (cation == null) {
        continue;
      }
      for (String ion : new String[] {cation, "SO4--"}) {
        if (!components.containsKey(ion)) {
          throw new IllegalArgumentException(mineral + " cannot form, because the water has no " + ion + ". Leave "
              + mineral + " out of the minerals");
        }
      }
    }
  }

  /**
   * Stops carbonate minerals in a water without CO3--. The Pitzer calculation here has no reaction that makes CO3--
   * from HCO3-, so it would show a water far below saturation.
   *
   * @param minerals minerals that the user asked for
   * @throws IllegalArgumentException if a carbonate mineral is asked for and the water has no CO3--
   */
  private void requireCarbonateIon(Collection<String> minerals) {
    if (components.containsKey("CO3--")) {
      return;
    }
    for (String mineral : minerals) {
      if (mineral.contains("CO3") && !mineral.contains("HCO3")) {
        throw new IllegalArgumentException(mineral + " needs CO3--, and the water has none. Model pitzer calculates "
            + "CO3-- from HCO3- and CO2 only when all the minerals are CaCO3, CaSO4_A or CaSO4_G");
      }
    }
  }

  /**
   * Explains why calcite cannot be calculated in this water, and how to ask instead.
   *
   * @param minerals minerals that the user asked for
   * @param carbonateMinerals minerals in the carbonate calculation
   * @return message with the ions and minerals that are not covered
   */
  private String calciteMessage(Collection<String> minerals, Collection<String> carbonateMinerals) {
    List<String> ions = new ArrayList<>();
    for (String name : components.keySet()) {
      if (!ClosedScaleEquilibrium.supports(Collections.singletonList(name))) {
        ions.add(name);
      }
    }
    List<String> others = new ArrayList<>(minerals);
    others.removeAll(carbonateMinerals);
    List<String> outside = new ArrayList<>(ions);
    outside.addAll(others);
    StringBuilder message = new StringBuilder("CaCO3 needs the calculation with carbonate, which does not cover ")
        .append(names(outside)).append(". Ask for CaCO3");
    if (!others.isEmpty()) {
      message.append(" without ").append(names(others));
    }
    if (!ions.isEmpty()) {
      message.append(" with 'ignoreIons': ").append(quoted(ions));
    }
    if (!others.isEmpty()) {
      message.append(", and for ").append(names(others)).append(" in a second call without CaCO3");
    }
    message.append(". To screen all minerals of a produced water together, in mg/L, use analysis multiMineralScale");
    return message.toString();
  }

  /**
   * Adds a warning for each carbonate mineral that is calculated with electrolyte CPA.
   *
   * @param minerals minerals that the user asked for
   */
  private void warnAboutCarbonateMinerals(Collection<String> minerals) {
    if (!hasCarbonate(components)) {
      return;
    }
    for (String mineral : minerals) {
      if (mineral.contains("CO3")) {
        warnings.add("The saturation of " + mineral + " is not reliable: electrolyte CPA finds too little carbonate in "
            + "this calculation, so it can show no scale where scale forms");
      }
    }
  }

  /**
   * Tells whether an ion is part of a mineral, from the two names.
   *
   * @param ion component name
   * @param mineral COMPSALT name
   * @return true for Ba++ in BaSO4, and for each form of carbonate in CaCO3
   */
  private static boolean isPartOf(String ion, String mineral) {
    if ("HCO3-".equals(ion) || "CO2".equals(ion)) {
      return mineral.contains("CO3");
    }
    String symbol = ion.replaceAll("[+-]+$", "");
    // The next letter must not be small, so that F- is not found in FeCO3.
    return mineral.matches(".*" + java.util.regex.Pattern.quote(symbol) + "(?![a-z]).*");
  }

  /**
   * Adds the charges in the water.
   *
   * @param components amounts in mol
   * @return net charge in mol, positive with too many cations
   */
  private static double netCharge(Map<String, Double> components) {
    double sum = 0.0;
    for (Map.Entry<String, Double> entry : components.entrySet()) {
      sum += charge(entry.getKey()) * entry.getValue();
    }
    return sum;
  }

  /**
   * Adds the charges in the water without their sign.
   *
   * @param components amounts in mol
   * @return equivalents of cations and anions together
   */
  private static double equivalents(Map<String, Double> components) {
    double sum = 0.0;
    for (Map.Entry<String, Double> entry : components.entrySet()) {
      sum += Math.abs(charge(entry.getKey())) * entry.getValue();
    }
    return sum;
  }

  /**
   * Returns the error in the electrical balance in the way laboratories report it.
   *
   * @param components amounts in mol
   * @return net charge in per cent of all the charges
   */
  private static double imbalancePercent(Map<String, Double> components) {
    double equivalents = equivalents(components);
    return equivalents > 0.0 ? 100.0 * Math.abs(netCharge(components)) / equivalents : 0.0;
  }

  /**
   * Writes names for a message.
   *
   * @param names names
   * @return names with commas
   */
  private static String names(Collection<String> names) {
    return String.join(", ", names);
  }

  /**
   * Writes names as a JSON array, ready to copy into the input.
   *
   * @param names names
   * @return JSON array
   */
  private static String quoted(Collection<String> names) {
    return "[\"" + String.join("\", \"", names) + "\"]";
  }
}

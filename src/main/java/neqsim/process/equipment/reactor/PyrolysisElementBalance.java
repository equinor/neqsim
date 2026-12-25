package neqsim.process.equipment.reactor;

import java.util.Locale;
import neqsim.thermo.characterization.BiomassCharacterization;

/**
 * Distributes the mass and the elements of dry biomass over char, bio-oil and pyrolysis gas.
 *
 * <p>
 * The yields fix the mass of each product. The composition of char and bio-oil is assumed, and the gas gets the
 * elements that are left. Mass and elements are therefore conserved by construction:
 * </p>
 *
 * <ol>
 * <li>The ultimate analysis is scaled to a sum of 100 %, so that the elements carry the whole organic mass.</li>
 * <li>Char gets all ash. Its organic part has the fixed composition of a typical wood char.</li>
 * <li>Bio-oil is one quarter water. Its dry part starts from a typical composition.</li>
 * <li>The gas gets the rest. Pyrolysis gas is rich in CO and CO2, so it needs at least one oxygen atom per carbon atom.
 * If less oxygen is left, the assumed oil holds too much oxygen for this feed and these yields. Carbon is then moved
 * from gas to oil and the same mass of oxygen from oil to gas until the ratio is one. The yields do not change.</li>
 * </ol>
 *
 * <p>
 * Yields that cannot be combined with the elements of the feed are rejected.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class PyrolysisElementBalance {
  /** Mass fraction of water in the bio-oil. */
  static final double OIL_WATER_FRACTION = 0.25;

  /** Molar mass of carbon in g/mol. */
  private static final double MW_C = 12.011;
  /** Molar mass of hydrogen atoms in g/mol. */
  private static final double MW_H = 1.008;
  /** Molar mass of oxygen atoms in g/mol. */
  private static final double MW_O = 15.999;
  /** Molar mass of nitrogen atoms in g/mol. */
  private static final double MW_N = 14.007;
  /** Molar mass of sulfur in g/mol. */
  private static final double MW_S = 32.065;
  /** Molar mass of water in g/mol. */
  private static final double MW_WATER = 2.0 * MW_H + MW_O;
  /** Grams per kilogram. */
  private static final double GRAMS_PER_KG = 1000.0;

  /** Mass fraction of carbon in ash-free char. A char with 7 % ash then has 80 % C, 3 % H and 10 % O. */
  private static final double CHAR_CARBON = 80.0 / 93.0;
  /** Mass fraction of hydrogen in ash-free char. */
  private static final double CHAR_HYDROGEN = 3.0 / 93.0;
  /** Mass fraction of oxygen in ash-free char. */
  private static final double CHAR_OXYGEN = 10.0 / 93.0;

  /** Assumed mass fraction of carbon in dry bio-oil. */
  private static final double OIL_CARBON = 0.55;
  /** Assumed mass fraction of hydrogen in dry bio-oil. */
  private static final double OIL_HYDROGEN = 0.07;
  /** Assumed mass fraction of oxygen in dry bio-oil. */
  private static final double OIL_OXYGEN = 0.37;
  /** Assumed mass fraction of nitrogen in dry bio-oil, if the biomass holds that much. */
  private static final double OIL_NITROGEN = 0.01;

  /** Ash in the char in kg/hr. */
  private final double ashKg;
  /** Ash-free char in kg/hr. */
  private final double charOrganicKg;
  /** Bio-oil in kg/hr, including its water. */
  private final double oilKg;
  /** Carbon in the bio-oil in kg/hr. */
  private double oilCarbonKg;
  /** Hydrogen in the dry part of the bio-oil in kg/hr. */
  private double oilHydrogenKg;
  /** Oxygen in the dry part of the bio-oil in kg/hr. */
  private double oilOxygenKg;
  /** Nitrogen in the bio-oil in kg/hr. */
  private double oilNitrogenKg;
  /** Carbon in the gas in kg/hr. */
  private double gasCarbonKg;
  /** Hydrogen in the gas in kg/hr. */
  private double gasHydrogenKg;
  /** Oxygen in the gas in kg/hr. */
  private double gasOxygenKg;
  /** Nitrogen in the gas in kg/hr. */
  private double gasNitrogenKg;
  /** Sulfur in the gas in kg/hr. */
  private double gasSulfurKg;

  /**
   * Creates the balance.
   *
   * @param biomass feedstock with a valid ultimate and proximate analysis
   * @param dryFeedKg dry biomass in kg/hr
   * @param charYield char including ash, as a fraction of the dry biomass
   * @param oilYield bio-oil including its water, as a fraction of the dry biomass
   * @throws IllegalStateException if the yields cannot be combined with the elements and the ash of the feed
   */
  PyrolysisElementBalance(BiomassCharacterization biomass, double dryFeedKg, double charYield, double oilYield) {
    ashKg = dryFeedKg * biomass.getAsh() / 100.0;
    charOrganicKg = dryFeedKg * charYield - ashKg;
    oilKg = dryFeedKg * oilYield;
    // The tolerance covers rounding when the char consists of ash only.
    if (charOrganicKg < -1.0e-9 * dryFeedKg) {
      throw new IllegalStateException("The char yield " + charYield + " is below the ash content "
          + biomass.getAsh() / 100.0 + " of the dry biomass. All ash leaves with the char, so increase the char yield");
    }
    distributeElements(biomass, dryFeedKg - ashKg);
    limitCarbonInGas();
    requirePossibleGas();
  }

  /**
   * Adds up the ultimate analysis. Chlorine is not included, because no product carries it.
   *
   * @param biomass feedstock
   * @return sum of carbon, hydrogen, oxygen, nitrogen and sulfur in wt%
   */
  static double analysisSum(BiomassCharacterization biomass) {
    return biomass.getCarbonWt() + biomass.getHydrogenWt() + biomass.getOxygenWt() + biomass.getNitrogenWt()
        + biomass.getSulfurWt();
  }

  /**
   * Gives char and bio-oil their assumed composition and leaves the remaining elements for the gas.
   *
   * @param biomass feedstock
   * @param organicKg dry-ash-free biomass in kg/hr
   */
  private void distributeElements(BiomassCharacterization biomass, double organicKg) {
    double kgPerPercent = organicKg / analysisSum(biomass);
    double nitrogenKg = biomass.getNitrogenWt() * kgPerPercent;

    double oilWaterKg = oilKg * OIL_WATER_FRACTION;
    double oilDryKg = oilKg - oilWaterKg;
    // Wood often holds less nitrogen than the typical oil. Carbon, hydrogen and oxygen then fill the difference.
    oilNitrogenKg = Math.min(oilDryKg * OIL_NITROGEN, nitrogenKg);
    double oilScale = (oilDryKg - oilNitrogenKg) / (OIL_CARBON + OIL_HYDROGEN + OIL_OXYGEN);
    oilCarbonKg = oilScale * OIL_CARBON;
    oilHydrogenKg = oilScale * OIL_HYDROGEN;
    oilOxygenKg = oilScale * OIL_OXYGEN;

    gasCarbonKg = biomass.getCarbonWt() * kgPerPercent - charOrganicKg * CHAR_CARBON - oilCarbonKg;
    gasHydrogenKg = biomass.getHydrogenWt() * kgPerPercent - charOrganicKg * CHAR_HYDROGEN - oilHydrogenKg
        - oilWaterKg * 2.0 * MW_H / MW_WATER;
    gasOxygenKg = biomass.getOxygenWt() * kgPerPercent - charOrganicKg * CHAR_OXYGEN - oilOxygenKg
        - oilWaterKg * MW_O / MW_WATER;
    gasNitrogenKg = nitrogenKg - oilNitrogenKg;
    gasSulfurKg = biomass.getSulfurWt() * kgPerPercent;
  }

  /**
   * Exchanges carbon in the gas for the same mass of oxygen in the oil until the gas has one oxygen atom per carbon
   * atom. The exchanged mass x follows from (C - x) / MW_C = (O + x) / MW_O.
   */
  private void limitCarbonInGas() {
    double excessCarbon = gasCarbonKg / MW_C - gasOxygenKg / MW_O;
    if (excessCarbon <= 0.0) {
      return;
    }
    double exchangedKg = excessCarbon / (1.0 / MW_C + 1.0 / MW_O);
    if (exchangedKg > oilOxygenKg) {
      throw new IllegalStateException("The product yields leave more carbon for the gas than its oxygen can bind. "
          + "Increase the char yield or lower the gas yield");
    }
    oilCarbonKg += exchangedKg;
    oilOxygenKg -= exchangedKg;
    gasCarbonKg -= exchangedKg;
    gasOxygenKg += exchangedKg;
  }

  /**
   * Checks that the elements left for the gas can form a gas without free oxygen.
   *
   * @throws IllegalStateException if an element is short or if oxygen is in excess
   */
  private void requirePossibleGas() {
    if (gasCarbonKg <= 0.0 || gasHydrogenKg <= 0.0 || gasOxygenKg <= 0.0) {
      throw new IllegalStateException(String.format(Locale.ROOT,
          "The product yields do not fit the ultimate analysis: carbon, hydrogen and oxygen left for the gas are "
              + "%.4g, %.4g and %.4g kg/hr, and all must be positive. Lower the char or the bio-oil yield",
          gasCarbonKg, gasHydrogenKg, gasOxygenKg));
    }
    if (getGasOxygen() >= 2.0 * getGasCarbon() + getGasHydrogen() / 2.0) {
      throw new IllegalStateException("The product yields leave more oxygen for the gas than its carbon and hydrogen "
          + "can bind. Lower the char or the bio-oil yield");
    }
  }

  /**
   * Returns the carbon in the gas.
   *
   * @return carbon atoms in mol/hr
   */
  double getGasCarbon() {
    return gasCarbonKg * GRAMS_PER_KG / MW_C;
  }

  /**
   * Returns the hydrogen in the gas, without the moisture of the biomass.
   *
   * @return hydrogen atoms in mol/hr
   */
  double getGasHydrogen() {
    return gasHydrogenKg * GRAMS_PER_KG / MW_H;
  }

  /**
   * Returns the oxygen in the gas, without the moisture of the biomass.
   *
   * @return oxygen atoms in mol/hr
   */
  double getGasOxygen() {
    return gasOxygenKg * GRAMS_PER_KG / MW_O;
  }

  /**
   * Returns the nitrogen gas.
   *
   * @return N2 in mol/hr
   */
  double getGasNitrogen() {
    return gasNitrogenKg * GRAMS_PER_KG / MW_N / 2.0;
  }

  /**
   * Returns the sulfur in the gas.
   *
   * @return sulfur atoms in mol/hr
   */
  double getGasSulfur() {
    return gasSulfurKg * GRAMS_PER_KG / MW_S;
  }

  /**
   * Returns the carbon content of the dry bio-oil.
   *
   * @return mass fraction, or the assumed value if no bio-oil is made
   */
  double getDryOilCarbonFraction() {
    return oilKg > 0.0 ? oilCarbonKg / (oilKg * (1.0 - OIL_WATER_FRACTION)) : OIL_CARBON;
  }

  /**
   * Returns the higher heating value of the char, including its ash.
   *
   * @return heating value in MJ/kg, zero if no char is made
   */
  double getCharHHV() {
    return higherHeatingValue(charOrganicKg * CHAR_CARBON, charOrganicKg * CHAR_HYDROGEN, charOrganicKg * CHAR_OXYGEN,
        0.0, ashKg, charOrganicKg + ashKg);
  }

  /**
   * Returns the higher heating value of the bio-oil, including its water.
   *
   * @return heating value in MJ/kg, zero if no bio-oil is made
   */
  double getOilHHV() {
    return higherHeatingValue(oilCarbonKg, oilHydrogenKg, oilOxygenKg, oilNitrogenKg, 0.0, oilKg);
  }

  /**
   * Estimates a heating value with the Channiwala-Parikh correlation, which {@link BiomassCharacterization} uses for
   * the feed. The same correlation on both sides keeps the energy yield consistent with the element balance.
   *
   * @param carbonKg carbon in kg/hr
   * @param hydrogenKg hydrogen in kg/hr, without water
   * @param oxygenKg oxygen in kg/hr, without water
   * @param nitrogenKg nitrogen in kg/hr
   * @param ashMassKg ash in kg/hr
   * @param productKg product in kg/hr, including water and ash
   * @return higher heating value in MJ per kg product, zero without product
   */
  private static double higherHeatingValue(double carbonKg, double hydrogenKg, double oxygenKg, double nitrogenKg,
      double ashMassKg, double productKg) {
    if (productKg <= 0.0) {
      return 0.0;
    }
    double energyMJ = 34.91 * carbonKg + 117.83 * hydrogenKg - 10.34 * oxygenKg - 1.51 * nitrogenKg - 2.11 * ashMassKg;
    return Math.max(0.0, energyMJ / productKg);
  }
}

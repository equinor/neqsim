package neqsim.process.equipment.flare;

import java.util.HashMap;
import java.util.Map;
import neqsim.thermo.atomelement.MoleculeAtoms;

/**
 * Mass flow of each gas that leaves a flare, from a balance of the carbon, hydrogen and sulfur atoms.
 *
 * <p>
 * A part of the fuel, one minus the combustion efficiency, leaves unburnt. Of the carbon in the rest, a small part ends
 * as methane and CO and the remainder as CO2. Hydrogen that is not in that methane becomes water. Gas in the feed that
 * can not burn, such as CO2, leaves as it came. The carbon in CO2, CO and unburnt gas is therefore always equal to the
 * carbon in the feed.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class FlareEmissions {
  /** Molar mass of CO2, g/mol. */
  private static final double CO2_MASS = MoleculeAtoms.CARBON_MASS + 2.0 * MoleculeAtoms.OXYGEN_MASS;
  /** Molar mass of CO, g/mol. */
  private static final double CO_MASS = MoleculeAtoms.CARBON_MASS + MoleculeAtoms.OXYGEN_MASS;
  /** Molar mass of methane, g/mol. */
  private static final double METHANE_MASS = MoleculeAtoms.CARBON_MASS + 4.0 * MoleculeAtoms.HYDROGEN_MASS;
  /** Molar mass of water, g/mol. */
  private static final double WATER_MASS = 2.0 * MoleculeAtoms.HYDROGEN_MASS + MoleculeAtoms.OXYGEN_MASS;
  /** Molar mass of SO2, g/mol. */
  private static final double SO2_MASS = MoleculeAtoms.SULFUR_MASS + 2.0 * MoleculeAtoms.OXYGEN_MASS;
  /** Molar mass of O2, g/mol. */
  static final double O2_MASS = 2.0 * MoleculeAtoms.OXYGEN_MASS;

  /** CO2, kg/s. */
  private final double co2;
  /** Water vapour, kg/s. */
  private final double water;
  /** SO2, kg/s. */
  private final double so2;
  /** NOx, kg/s. */
  private final double nox;
  /** CO, kg/s. */
  private final double co;
  /** Unburnt gas as methane with the same amount of carbon, kg/s. */
  private final double unburnt;
  /** Oxygen taken from air, kmol/s. */
  private final double oxygenUsed;
  /** Everything that leaves, kg/s, without the air that is not used and without NOx, which is made from that air. */
  private final double totalMass;

  /**
   * Calculates the emissions.
   *
   * @param gas analysis of the gas to the flare
   * @param kmolPerSecond molar flow of the gas, kmol/s
   * @param efficiency part of the fuel that burns, 0 to 1
   * @param methaneFraction part of the burnt carbon that ends as methane
   * @param monoxideFraction part of the burnt carbon that ends as CO
   * @param so2Fraction part of the burnt sulfur that ends as SO2
   * @param noxGramPerMJ NOx factor in g per MJ of gross heat
   */
  FlareEmissions(FlareGasCombustion gas, double kmolPerSecond, double efficiency, double methaneFraction,
      double monoxideFraction, double so2Fraction, double noxGramPerMJ) {
    double burnt = efficiency * kmolPerSecond;
    double notBurnt = (1.0 - efficiency) * kmolPerSecond;

    // Products of the fuel that burns, kmol/s. CO holds no hydrogen, so it does not become methane.
    double toMethane = burnt * methaneFraction * (gas.fuel.getCarbon() - gas.carbonInMonoxide);
    double toMonoxide = burnt * monoxideFraction * gas.fuel.getCarbon();
    double toCo2 = burnt * gas.fuel.getCarbon() - toMethane - toMonoxide;
    double toWater = Math.max(0.0, 0.5 * (burnt * gas.fuel.getHydrogen() - 4.0 * toMethane));
    double toSo2 = burnt * so2Fraction * gas.fuel.getSulfur();

    co2 = (toCo2 + kmolPerSecond * gas.passing.getCarbon()) * CO2_MASS;
    water = (toWater + 0.5 * kmolPerSecond * gas.passing.getHydrogen()) * WATER_MASS;
    so2 = (toSo2 + kmolPerSecond * gas.passing.getSulfur()) * SO2_MASS;
    co = (toMonoxide + notBurnt * gas.carbonInMonoxide) * CO_MASS;
    unburnt = (toMethane + notBurnt * (gas.fuel.getCarbon() - gas.carbonInMonoxide)) * METHANE_MASS;
    // J/mol * kmol/s = kW, and g/MJ * kW = 1e-6 kg/s.
    nox = noxGramPerMJ * gas.higherHeatingValue * burnt * 1.0e-6;

    oxygenUsed = toCo2 + 0.5 * toMonoxide + 0.5 * toWater + toSo2 - 0.5 * burnt * gas.fuel.getOxygen();
    double sulfurLeft = burnt * gas.fuel.getSulfur() - toSo2;
    totalMass = kmolPerSecond * gas.passingMass + notBurnt * gas.fuelMass + toCo2 * CO2_MASS + toMonoxide * CO_MASS
        + toMethane * METHANE_MASS + toWater * WATER_MASS + toSo2 * SO2_MASS + sulfurLeft * MoleculeAtoms.SULFUR_MASS
        + burnt * gas.fuel.getNitrogen() * MoleculeAtoms.NITROGEN_MASS;
  }

  /**
   * Gives the emissions by name.
   *
   * @return emissions in kg/hr
   */
  Map<String, Double> toMapKgPerHr() {
    Map<String, Double> emissions = new HashMap<>();
    emissions.put("CO2_kg_h", co2 * 3600.0);
    emissions.put("H2O_kg_h", water * 3600.0);
    emissions.put("SO2_kg_h", so2 * 3600.0);
    emissions.put("NOx_kg_h", nox * 3600.0);
    emissions.put("CO_kg_h", co * 3600.0);
    emissions.put("THC_kg_h", unburnt * 3600.0);
    return emissions;
  }

  /**
   * Gives the oxygen the flame takes from air.
   *
   * @return oxygen in kg/s
   */
  double getOxygenUsedKgPerSec() {
    return oxygenUsed * O2_MASS;
  }

  /**
   * Gives the mass that leaves the flare, without air that is not used.
   *
   * @return mass flow in kg/s
   */
  double getTotalMassKgPerSec() {
    return totalMass;
  }
}

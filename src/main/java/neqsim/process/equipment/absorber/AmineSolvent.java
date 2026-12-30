package neqsim.process.equipment.absorber;

import java.util.Locale;
import java.util.Optional;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.SolventDegradationCheck;
import neqsim.thermo.util.amines.AmineHeatOfAbsorption;
import neqsim.thermo.util.amines.AmineKentEisenberg;

/**
 * Amine solvents that the shortcut absorber and regenerator can calculate.
 *
 * <p>
 * Each entry connects the solvent name with its NeqSim components, its heat of absorption correlation and, where one
 * exists, its CO2 equilibrium model. Keeping this in one place makes both units use the same solvent, and lets them
 * refuse a name that has no data instead of calculating it as another amine.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
enum AmineSolvent {
  /** Monoethanolamine. */
  MEA(AmineHeatOfAbsorption.AmineType.MEA, AmineKentEisenberg.AmineType.MEA, "MEA"),
  /** Diethanolamine. */
  DEA(AmineHeatOfAbsorption.AmineType.DEA, AmineKentEisenberg.AmineType.DEA, "DEA"),
  /** Methyldiethanolamine. */
  MDEA(AmineHeatOfAbsorption.AmineType.MDEA, AmineKentEisenberg.AmineType.MDEA, "MDEA"),
  /** Methyldiethanolamine activated with piperazine. No CO2 equilibrium model is available for the blend. */
  AMDEA(AmineHeatOfAbsorption.AmineType.AMDEA, null, "MDEA", "Piperazine");

  /** Highest loading in mol/mol for which the heat of absorption correlations are used. */
  private static final double MAX_CORRELATION_LOADING = 1.0;

  /** Heat of absorption correlation for the solvent. */
  private final AmineHeatOfAbsorption.AmineType heatType;
  /** CO2 equilibrium model, or null when there is none. */
  private final AmineKentEisenberg.AmineType equilibriumType;
  /** NeqSim component names of the amines in the solvent. */
  private final String[] componentNames;

  /**
   * Connects a solvent with its data.
   *
   * @param heatType heat of absorption correlation
   * @param equilibriumType CO2 equilibrium model, or null when there is none
   * @param componentNames NeqSim component names of the amines
   */
  AmineSolvent(AmineHeatOfAbsorption.AmineType heatType, AmineKentEisenberg.AmineType equilibriumType,
      String... componentNames) {
    this.heatType = heatType;
    this.equilibriumType = equilibriumType;
    this.componentNames = componentNames;
  }

  /**
   * Finds the solvent for a name. Upper and lower case are equal.
   *
   * @param name solvent name from the user
   * @return the matching solvent
   * @throws IllegalArgumentException if there is no data for the name
   */
  static AmineSolvent fromName(String name) {
    if (name != null) {
      String wanted = name.trim().toUpperCase(Locale.ROOT);
      for (AmineSolvent solvent : values()) {
        if (solvent.name().equals(wanted)) {
          return solvent;
        }
      }
    }
    throw new IllegalArgumentException(
        "Unknown amine type '" + name + "'. Supported types are MEA, DEA, MDEA and AMDEA (MDEA with piperazine).");
  }

  /**
   * Counts the molecular amine of this solvent in all phases.
   *
   * @param fluid solvent fluid
   * @return amine in moles
   */
  double amineMoles(SystemInterface fluid) {
    double moles = 0.0;
    for (String component : componentNames) {
      moles += componentMoles(fluid, component);
    }
    return moles;
  }

  /**
   * Calculates the mass of the molecular amine of this solvent in all phases.
   *
   * @param fluid solvent fluid
   * @return amine in kg
   */
  double amineMass(SystemInterface fluid) {
    double mass = 0.0;
    for (String component : componentNames) {
      mass += componentMass(fluid, component);
    }
    return mass;
  }

  /**
   * Calculates the heat released when acid gas is absorbed, which is also the heat needed to drive it out again. The
   * loading is limited to the range of the correlations, because their straight lines would otherwise reach zero.
   *
   * @param co2Moles CO2 amount or flow in mol or mol/s
   * @param h2sMoles H2S amount or flow in mol or mol/s
   * @param amineMassFraction amine mass fraction in the solution
   * @param co2Loading CO2 loading in mol per mol amine
   * @param temperatureK temperature in K
   * @return heat in kJ, or in kW when the amounts are flows in mol/s
   */
  double heatOfAbsorption(double co2Moles, double h2sMoles, double amineMassFraction, double co2Loading,
      double temperatureK) {
    double loading = Math.min(MAX_CORRELATION_LOADING, Math.max(0.0, co2Loading));
    AmineHeatOfAbsorption heat = new AmineHeatOfAbsorption(heatType, amineMassFraction, loading, temperatureK);
    return Math.abs(heat.calcHeatOfAbsorptionCO2()) * co2Moles + Math.abs(heat.calcHeatOfAbsorptionH2S()) * h2sMoles;
  }

  /**
   * Compares a reboiler temperature with the limit of this solvent. A blend has the limit of its main amine.
   *
   * @param reboilerTemperatureC reboiler temperature in degC
   * @return the finding, or empty when the temperature is within the limit
   */
  Optional<SolventDegradationCheck.Finding> degradationAt(double reboilerTemperatureC) {
    return SolventDegradationCheck.find(componentNames[0], reboilerTemperatureC);
  }

  /**
   * Tells if a CO2 equilibrium model exists for this solvent.
   *
   * @return true if {@link #equilibriumCO2Pressure} can be used
   */
  boolean hasEquilibriumModel() {
    return equilibriumType != null;
  }

  /**
   * Tells whether the CO2 pressure is compared with measured data, so that it can decide if a removal is possible.
   *
   * @return true for MEA and MDEA
   */
  boolean hasValidatedEquilibrium() {
    return equilibriumType == AmineKentEisenberg.AmineType.MEA || equilibriumType == AmineKentEisenberg.AmineType.MDEA;
  }

  /**
   * Calculates the CO2 pressure that is in equilibrium with a loaded solution, from the Kent-Eisenberg model.
   *
   * @param fluid solvent fluid with amine and water
   * @param co2Loading CO2 loading in mol per mol amine
   * @param temperatureK temperature in K
   * @return CO2 partial pressure in bara, or NaN if there is no model or no amine solution
   */
  double equilibriumCO2Pressure(SystemInterface fluid, double co2Loading, double temperatureK) {
    double amineMoles = amineMoles(fluid);
    double amineMass = amineMass(fluid);
    if (equilibriumType == null || !(amineMoles > 0.0)) {
      return Double.NaN;
    }
    double massFraction = amineMass / (amineMass + componentMass(fluid, "water"));
    double gramPerMol = 1000.0 * amineMass / amineMoles;
    double molarity = AmineKentEisenberg.amineMolarity(massFraction, gramPerMol);
    return AmineKentEisenberg.partialPressureCO2Bara(equilibriumType, temperatureK, molarity,
        Math.max(0.0, co2Loading));
  }

  /**
   * Reads the total amount of a component in all phases.
   *
   * @param fluid fluid to read
   * @param component component name
   * @return amount in moles, zero when the fluid does not have the component
   */
  static double componentMoles(SystemInterface fluid, String component) {
    return fluid.hasComponent(component) ? fluid.getComponent(component).getNumberOfmoles() : 0.0;
  }

  /**
   * Calculates the total mass of a component in all phases.
   *
   * @param fluid fluid to read
   * @param component component name
   * @return mass in kg, zero when the fluid does not have the component
   */
  private static double componentMass(SystemInterface fluid, String component) {
    return fluid.hasComponent(component)
        ? fluid.getComponent(component).getNumberOfmoles() * fluid.getComponent(component).getMolarMass()
        : 0.0;
  }
}

package neqsim.thermo.system;

import java.util.Locale;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermInterface;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermSoreideWhitson;
import neqsim.thermo.mixingrule.SoreideWhitsonParameterization;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseSoreideWhitson;
import neqsim.thermo.phase.PhaseType;

/**
 * This class defines a thermodynamic system using the Søreide-Whitson Peng-Robinson EoS (modified alpha and mixing
 * rule).
 *
 * @author sviat
 */
public class SystemSoreideWhitson extends SystemPrEos1978 {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Accumulated salt amount on the mol/s basis used by addSalinity. */
  private double salinity = 0.0; // salinity in mole/sec
  /** Selected aqueous CO2 interaction parameterization. */
  private SoreideWhitsonParameterization aqueousCO2Parameterization = SoreideWhitsonParameterization.LEGACY;

  /**
   * Default constructor: 298.15 K, 1.0 bara, no solid check.
   */
  public SystemSoreideWhitson() {
    this(298.15, 1.0, false);
  }

  /**
   * Constructor with temperature and pressure.
   *
   * @param T temperature in Kelvin
   * @param P pressure in bara
   */
  public SystemSoreideWhitson(double T, double P) {
    this(T, P, false);
  }

  /**
   * Full constructor.
   *
   * @param T temperature in Kelvin
   * @param P pressure in bara
   * @param checkForSolids check for solids
   */
  public SystemSoreideWhitson(double T, double P, boolean checkForSolids) {
    super(T, P, checkForSolids);
    modelName = "Soreide-Whitson-PR-EoS";
    attractiveTermNumber = 20;

    for (int i = 0; i < numberOfPhases; i++) {
      phaseArray[i] = new neqsim.thermo.phase.PhaseSoreideWhitson();
      phaseArray[i].setTemperature(T);
      phaseArray[i].setPressure(P);
    }
  }

  /**
   * Add the salinity value.
   *
   * @param value the salinity value
   * @param unit the unit of the value ("mole/hr" or "mole/sec")
   */
  public void addSalinity(double value, String unit) {
    if (unit == null) {
      throw new IllegalArgumentException("Unit cannot be null");
    }
    switch (unit.toLowerCase()) {
    case "mole/hr":
      this.salinity = this.salinity + value / 3600.0;
      break;
    case "mole/sec":
      this.salinity = this.salinity + value;
      break;
    default:
      throw new IllegalArgumentException("Unsupported unit: " + unit);
    }
  }

  /**
   * Add a supported salt flow to the NaCl-equivalent salinity. Salt formulas are matched without regard to case or
   * surrounding whitespace.
   *
   * @param saltType one of "Na2SO4", "MgSO4", "Mg(NO3)2", "NaCl", "NaNO3", "KCl", or "KNO3"
   * @param value the salt molar flow before applying the NaCl-equivalent conversion factor
   * @param unit the unit of the value ("mole/hr" or "mole/sec")
   * @throws IllegalArgumentException if the salt type or unit is null or unsupported
   */
  public void addSalinity(String saltType, double value, String unit) {
    if (saltType == null) {
      throw new IllegalArgumentException("Salt type cannot be null");
    }
    if (unit == null) {
      throw new IllegalArgumentException("Unit cannot be null");
    }
    double valueInMoleSec;
    switch (unit.toLowerCase()) {
    case "mole/hr":
      valueInMoleSec = value / 3600.0;
      break;
    case "mole/sec":
      valueInMoleSec = value;
      break;
    default:
      throw new IllegalArgumentException("Unsupported unit: " + unit);
    }
    switch (saltType.trim().toUpperCase(Locale.ROOT)) {
    case "NA2SO4":
      this.salinity = this.salinity + 3.0 * valueInMoleSec;
      break;
    case "MGSO4":
      this.salinity = this.salinity + 2.75 * valueInMoleSec;
      break;
    case "MG(NO3)2":
      this.salinity = this.salinity + 1.3 * valueInMoleSec;
      break;
    case "NACL":
      this.salinity = this.salinity + 1.0 * valueInMoleSec;
      break;
    case "NANO3":
      this.salinity = this.salinity + 0.6 * valueInMoleSec;
      break;
    case "KCL":
      this.salinity = this.salinity + 0.5 * valueInMoleSec;
      break;
    case "KNO3":
      this.salinity = this.salinity + 0.3 * valueInMoleSec;
      break;
    default:
      throw new IllegalArgumentException("Unsupported salt type: " + saltType);
    }
  }

  /**
   * Set the salinity value.
   *
   * @param value the salinity value
   * @param unit the unit of the value ("mole/hr" or "mole/sec")
   */
  public void setSalinity(double value, String unit) {
    if (unit == null) {
      throw new IllegalArgumentException("Unit cannot be null");
    }
    switch (unit.toLowerCase()) {
    case "mole/hr":
      this.salinity = value / 3600.0;
      break;
    case "mole/sec":
      this.salinity = value;
      break;
    default:
      throw new IllegalArgumentException("Unsupported unit: " + unit);
    }
  }

  /**
   * Get the salinity value in mole/sec.
   *
   * @return salinity in mole/sec
   */
  public double getSalinity() {
    return this.salinity;
  }

  /**
   * Select the Soreide-Whitson binary-interaction parameterization.
   *
   * <p>
   * The default is {@link SoreideWhitsonParameterization#LEGACY}, which selects the original binary-interaction
   * correlation. Select {@link SoreideWhitsonParameterization#CHABAB_2019} explicitly for the modified CO2 correlation
   * published by Chabab et al. (2019), or {@link SoreideWhitsonParameterization#BURGOYNE_NIELSEN_2026} for the 2026
   * drop-in water-gas parameter set.
   *
   * @param parameterization parameterization to use
   * @throws IllegalArgumentException if {@code parameterization} is null
   */
  public void setSoreideWhitsonParameterization(SoreideWhitsonParameterization parameterization) {
    if (parameterization == null) {
      throw new IllegalArgumentException("Soreide-Whitson parameterization cannot be null");
    }
    aqueousCO2Parameterization = parameterization;
    for (int phaseNumber = 0; phaseNumber < phaseArray.length; phaseNumber++) {
      if (phaseArray[phaseNumber] instanceof PhaseSoreideWhitson) {
        ((PhaseSoreideWhitson) phaseArray[phaseNumber]).setSoreideWhitsonParameterization(parameterization);
      }
    }
  }

  /**
   * Select the Soreide-Whitson binary-interaction parameterization by name.
   *
   * <p>
   * This overload is convenient for Python/JPype callers.
   *
   * @param parameterizationName {@code LEGACY}, {@code CHABAB_2019}, {@code BURGOYNE_NIELSEN_2026}, or a supported
   * alias
   * @throws IllegalArgumentException if the name is null or unsupported
   */
  public void setSoreideWhitsonParameterization(String parameterizationName) {
    setSoreideWhitsonParameterization(SoreideWhitsonParameterization.byName(parameterizationName));
  }

  /**
   * Get the selected Soreide-Whitson binary-interaction parameterization.
   *
   * @return selected parameterization
   */
  public SoreideWhitsonParameterization getSoreideWhitsonParameterization() {
    return aqueousCO2Parameterization;
  }

  /**
   * Select the aqueous CO2-water parameterization using the historical API name.
   *
   * @param parameterization parameterization to use
   */
  public void setAqueousCO2Parameterization(SoreideWhitsonParameterization parameterization) {
    setSoreideWhitsonParameterization(parameterization);
  }

  /**
   * Select the parameterization by name using the historical API name.
   *
   * @param parameterizationName parameterization name
   */
  public void setAqueousCO2Parameterization(String parameterizationName) {
    setSoreideWhitsonParameterization(parameterizationName);
  }

  /**
   * Get the parameterization using the historical API name.
   *
   * @return selected parameterization
   */
  public SoreideWhitsonParameterization getAqueousCO2Parameterization() {
    return getSoreideWhitsonParameterization();
  }

  /** {@inheritDoc} */
  @Override
  public void clearAll() {
    super.clearAll();
    setSoreideWhitsonParameterization(aqueousCO2Parameterization);
  }

  /**
   * Update the aqueous concentration and propagate it to the water attractive terms in every phase.
   *
   * <p>
   * Molality is the NaCl-equivalent salt flow divided by the mass flow of water in the aqueous phase, excluding
   * dissolved gases. Zero salt or absence of aqueous water clears stored concentrations, including in cached phases.
   *
   * @return true when another flash is required because a concentration changed by more than 1e-6 mol/kg
   */
  public boolean calcSalinity() {
    PhaseInterface aqueousPhase = hasPhaseType(PhaseType.AQUEOUS) ? getPhase(PhaseType.AQUEOUS) : null;
    double concentration = 0.0;
    if (salinity > 0.0 && aqueousPhase != null && aqueousPhase.hasComponent("water")) {
      ComponentInterface water = aqueousPhase.getComponent("water");
      double waterMassFlow = water.getNumberOfMolesInPhase() * water.getMolarMass();
      if (waterMassFlow > 0.0) {
        concentration = salinity / waterMassFlow;
      }
    }

    boolean updatedSalinity = false;
    for (PhaseInterface phase : phaseArray) {
      if (!(phase instanceof PhaseSoreideWhitson)) {
        continue;
      }
      PhaseSoreideWhitson swPhase = (PhaseSoreideWhitson) phase;
      // Saline aqueous BIPs apply only to the aqueous phase. The water alpha uses
      // the same aqueous salinity in every phase, including cached phase objects.
      double phaseConcentration = phase == aqueousPhase ? concentration : 0.0;
      updatedSalinity |= Math.abs(swPhase.getSalinityConcentration() - phaseConcentration) > 1e-6;
      swPhase.setSalinityConcentration(phaseConcentration);
      for (int componentNumber = 0; componentNumber < phase.getNumberOfComponents(); componentNumber++) {
        ComponentInterface component = phase.getComponent(componentNumber);
        if (component instanceof ComponentEosInterface) {
          AttractiveTermInterface term = component.getAttractiveTerm();
          if (term instanceof AttractiveTermSoreideWhitson) {
            AttractiveTermSoreideWhitson swTerm = (AttractiveTermSoreideWhitson) term;
            updatedSalinity |= Math.abs(swTerm.getSalinityFromPhase() - concentration) > 1e-6;
            swTerm.setSalinityFromPhase(concentration);
          }
        }
      }
    }
    return updatedSalinity;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public SystemSoreideWhitson clone() {
    SystemSoreideWhitson clonedSystem = null;
    try {
      clonedSystem = (SystemSoreideWhitson) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of SystemSoreideWhitson", ex);
    }
    return clonedSystem;
  }
}

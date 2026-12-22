package neqsim.thermo.system;

import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionConcentrationBasis;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionDataSource;
import neqsim.thermo.phase.PhaseElectrolyteCPAstatoil;
import neqsim.thermo.phase.PhaseType;

/**
 * This class defines a thermodynamic system using the electrolyte CPA EoS Statoil model.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class SystemElectrolyteCPAstatoil extends SystemFurstElectrolyteEos {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Water and carbonate products, the NaCl pair and the light gas feed covered by the standard inventory solve. */
  private static final java.util.List<String> STANDARD_BRINE_COMPONENTS = java.util.Arrays.asList("water", "Na+", "Cl-",
      "H3O+", "OH-", "CO2", "HCO3-", "CO3--", "methane", "ethane", "propane", "nitrogen");

  /** Whether carbonate chemistry uses the molality-based reaction data. */
  private boolean useMolalCarbonateChemistry;

  /** An isolated TP solver trial; the outer operation owns its endpoint validation. */
  transient boolean reactiveMegFlashTrial;

  /**
   * Constructor for SystemElectrolyteCPAstatoil.
   */
  public SystemElectrolyteCPAstatoil() {
    this(298.15, 1.0);
  }

  /**
   * Constructor for SystemElectrolyteCPAstatoil.
   *
   * @param T The temperature in unit Kelvin
   * @param P The pressure in unit bara (absolute pressure)
   */
  public SystemElectrolyteCPAstatoil(double T, double P) {
    this(T, P, null);
  }

  /**
   * Construct a fluid with automatic selection or a specific liquid calibration for comparison.
   *
   * @param T temperature in K
   * @param P pressure in bara
   * @param profile explicit liquid profile, or null for automatic selection
   */
  SystemElectrolyteCPAstatoil(double T, double P, StatoilElectrolyteProfile profile) {
    super(T, P);
    modelName = "Electrolyte-CPA-EOS-statoil";
    attractiveTermNumber = 15;

    for (int i = 0; i < numberOfPhases; i++) {
      phaseArray[i] = new PhaseElectrolyteCPAstatoil(profile);
      phaseArray[i].setTemperature(T);
      phaseArray[i].setPressure(P);
    }
    this.useVolumeCorrection(true);
  }

  /**
   * The isolated petroleum cut has no ions or association sites. Its reference volume therefore follows the molecular
   * SRK-CPA equation with the same attractive term (15). Evaluating the electrolyte derivatives with the placeholder
   * cut's zero permittivity can instead give an ideal-gas volume and a negative Rackett parameter.
   *
   * @return neutral model for the pure cut only, leaving the mixture and its electrolyte profile unchanged
   */
  @Override
  SystemInterface newTbpReferenceSystem() {
    return new SystemSrkCPAstatoil();
  }

  /**
   * Select the experimental nonreactive CO2 solubility fit for NaCl, KCl, CaCl2 and MgCl2 in water. See
   * docs/thermo/ElectrolyteCPAModel.md for the transfer tests and limits.
   *
   * @param temperature temperature in K
   * @param pressure total pressure in bara
   * @return empty fluid with automatic CPA mixing rule selection
   */
  public static SystemElectrolyteCPAstatoil forCO2ChlorideBrine(double temperature, double pressure) {
    return new SystemElectrolyteCPAstatoil(temperature, pressure, StatoilElectrolyteProfile.CO2_CHLORIDE);
  }

  /** Select CPA interactions after the feed has been built, unless the caller selected a rule. */
  private void ensureCpaMixingRule() {
    if (getMixingRule() == null && getNumberOfComponents() > 0) {
      autoSelectMixingRule();
    }
  }

  /** {@inheritDoc} */
  @Override
  public void init(int initType) {
    ensureCpaMixingRule();
    super.init(initType);
  }

  /** {@inheritDoc} */
  @Override
  public void init(int initType, int phaseNumber) {
    ensureCpaMixingRule();
    super.init(initType, phaseNumber);
  }

  /**
   * Select the caloric-data-fitted water alpha for this electrolyte CPA system.
   *
   * <p>
   * The default is legacy CPA. The selection can be made before or after component and reaction initialization. Apply
   * the mixing rule after the last species is added. Reflash and initialize properties after switching alpha. The water
   * attraction changes in all fluid phases and in their aqueous reference states. See docs/thermo/cpa_water_caloric.md
   * for the brine comparison and property-specific validation limits.
   * </p>
   *
   * @param enabled true to use the caloric water alpha, false to restore the legacy alpha
   */
  public void setUseCaloricWaterAlpha(boolean enabled) {
    setAttractiveTermAndInvalidateReferences(enabled ? 23 : 15);
  }

  /**
   * Report whether the caloric water alpha is selected.
   *
   * @return true if the caloric water alpha is selected
   */
  public boolean isUsingCaloricWaterAlpha() {
    return attractiveTermNumber == 23;
  }

  /** {@inheritDoc} */
  @Override
  public SystemElectrolyteCPAstatoil clone() {
    SystemElectrolyteCPAstatoil clonedSystem = null;
    try {
      clonedSystem = (SystemElectrolyteCPAstatoil) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
    }

    return clonedSystem;
  }

  /**
   * Check whether an existing gas and NaCl brine split can use the conservative aqueous inventory with standard
   * mole-fraction reactions. The phase check excludes single-liquid states and duplicate aqueous stability seeds.
   * Evaluate before the multiphase stability trial temporarily strips ions from the feed.
   *
   * @return true for a reactive methane and CO2 gas over NaCl brine, optionally containing ethane, propane or nitrogen
   */
  public boolean supportsStandardBrineInventory() {
    if (useMolalCarbonateChemistry || !isChemicalSystem() || getHydrateCheck() || !doMultiPhaseCheck()
        || getNumberOfPhases() != 2 || !hasPhaseType(PhaseType.GAS) || !hasPhaseType(PhaseType.AQUEOUS)) {
      return false;
    }
    for (String name : getComponentNames()) {
      if (!STANDARD_BRINE_COMPONENTS.contains(name)) {
        return false;
      }
    }
    return hasComponent("HCO3-") && hasPositiveFeed("water") && hasPositiveFeed("Na+") && hasPositiveFeed("Cl-")
        && hasPositiveFeed("CO2") && hasPositiveFeed("methane");
  }

  /**
   * Check that a named feed component is present in a material amount.
   *
   * @param name component name
   * @return true when the overall mole fraction exceeds the numerical trace threshold
   */
  private boolean hasPositiveFeed(String name) {
    return hasComponent(name) && getComponent(name).getz() > 1.0e-30;
  }

  /**
   * Select the aqueous water and carbonate reaction set on a molality standard state.
   *
   * <p>
   * Select it before calling {@link #chemicalReactionInit()}. After a change, rebuild chemistry, the component database
   * and the mixing rule before reflashing. This option covers water autoprotolysis and the two carbon dioxide
   * dissociations. It is intended for water-solvent carbonate brines. Use the default reaction set for workflows
   * requiring other reactions. See docs/thermo/ElectrolyteCPAModel.md for the comparison envelope.
   * </p>
   *
   * @param enabled true to use the molality carbonate data, false to select the legacy reaction data
   */
  public void setUseMolalCarbonateChemistry(boolean enabled) {
    if (useMolalCarbonateChemistry == enabled) {
      return;
    }
    useMolalCarbonateChemistry = enabled;
    markChemicalReactionStateStale();
    for (int i = 0; i < getMaxNumberOfPhases(); i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAstatoil) {
        ((PhaseElectrolyteCPAstatoil) phaseArray[i]).setUseMolalCarbonateChemistry(enabled);
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public ChemicalReactionConcentrationBasis getChemicalReactionConcentrationBasis() {
    return useMolalCarbonateChemistry ? ChemicalReactionConcentrationBasis.SOLUTE_MOLALITY
        : ChemicalReactionConcentrationBasis.MOLE_FRACTION;
  }

  /** {@inheritDoc} */
  @Override
  public ChemicalReactionDataSource getChemicalReactionDataSource() {
    return useMolalCarbonateChemistry ? ChemicalReactionDataSource.MOLAL_CARBONATE
        : ChemicalReactionDataSource.STANDARD;
  }
}

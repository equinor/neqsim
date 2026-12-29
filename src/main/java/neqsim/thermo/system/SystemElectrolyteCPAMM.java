/*
 * SystemElectrolyteCPAMM.java
 *
 * Thermodynamic system using the Maribo-Mogensen electrolyte CPA model.
 */

package neqsim.thermo.system;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionDataSource;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.component.ComponentSrkCPAMM;
import neqsim.thermo.mixingrule.HVMixingRulesInterface;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM;
import neqsim.thermo.phase.PhaseEos;
import neqsim.thermo.util.constants.IonParametersMM;

/**
 * Electrolyte CPA system (CPA-MM): SRK-CPA with a Debye-Hückel term, a Born term and an ion-water interaction.
 *
 * <p>
 * Use it for chloride brines of Na+, K+, Ca2+ and Mg2+ in equilibrium with gas, oil, MEG or gas hydrate. Without ions
 * it is {@link SystemSrkCPAs}. The guide {@code docs/thermo/electrolyte_cpa_mm.md} gives the equations, the origin of
 * every parameter, the measured deviations and the limits.
 * </p>
 *
 * <p>
 * The ion-water interaction has two forms, see {@link PhaseElectrolyteCPAMM.IonSolventModel}. The form follows the ions
 * of the fluid: the Huron-Vidal form of Olsen et al. (2021, 2023) when every ion has Huron-Vidal parameters, otherwise
 * the short-range form. {@link #setIonSolventModel(PhaseElectrolyteCPAMM.IonSolventModel)} selects one explicitly. The
 * short-range parameters of Na+, K+, Mg2+, Ca2+, Sr2+, Ba2+, Cl- and SO4-2 are fitted to or compared with activity
 * data. Those of all other ions are not: a warning is logged and {@link #getUncheckedShortRangeIons()} lists them.
 * </p>
 *
 * <p>
 * For near-ambient liquid heat capacities, {@link #setUseCaloricWaterAlpha(boolean)} selects a pure-water calibration.
 * It also changes water fugacity and phase equilibria. The default retains the original SRK alpha.
 * </p>
 *
 * <p>
 * Measured with NeqSim on 2026-11-29: NaCl activity and osmotic coefficients to 3 mol/kg within 2 to 5 % and 1 to 3 %
 * between 273 and 423 K; 43 of 57 measured CO2 hydrate temperatures in NaCl and mixed chloride brines within 1 K.
 * </p>
 *
 * <p>
 * Not tested with chemical reactions, scale or salt precipitation. MEG, methanol and dissolved gases have no fitted
 * interaction with the ions.
 * </p>
 *
 * <pre>
 * SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, 50.0);
 * fluid.addComponent("methane", 5.0);
 * fluid.addComponent("water", 55.508);
 * fluid.addComponent("Na+", 1.0);
 * fluid.addComponent("Cl-", 1.0);
 * fluid.setMixingRule(10);
 * fluid.setMultiPhaseCheck(true);
 * new ThermodynamicOperations(fluid).TPflash();
 * </pre>
 *
 * <p>
 * References: Maribo-Mogensen, PhD thesis, Technical University of Denmark (2014); Olsen, Kontogeorgis, Liang and von
 * Solms, Fluid Phase Equilib. 548 (2021) 113167; Olsen, Kontogeorgis, de Hemptinne, Liang and von Solms, Fluid Phase
 * Equilib. 571 (2023) 113804.
 * </p>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class SystemElectrolyteCPAMM extends SystemSrkCPA {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Logger of the parameter warning, enabled by name in log4j2.properties because NeqSim logging is off by default. */
  private static final Logger PARAMETER_LOGGER = LogManager.getLogger(SystemElectrolyteCPAMM.class);

  /**
   * Ion combinations already reported as unchecked. Shared by all fluids, because flashes, scale calculations and
   * process models create many short-lived fluids with the same ions.
   */
  private static final Set<List<String>> REPORTED_UNCHECKED_IONS = ConcurrentHashMap.newKeySet();

  /** Prevents repeated qualification warnings from internal reactive clones and reinitialization. */
  private boolean reactiveQualificationWarningIssued;

  /** Net charge added as reaction-species seeds per total mole, retained until a candidate is accepted. */
  private double reactionInitializationChargeFraction;

  /** Isolated reactive TP trial; its outer operation owns endpoint validation and commit. */
  transient boolean reactiveFlashTrial;

  /**
   * Constructor for SystemElectrolyteCPAMM with default conditions (298.15 K, 1 bar).
   */
  public SystemElectrolyteCPAMM() {
    this(298.15, 1.0);
  }

  /**
   * Constructor for SystemElectrolyteCPAMM.
   *
   * @param T temperature in Kelvin
   * @param P pressure in bar (absolute)
   */
  public SystemElectrolyteCPAMM(double T, double P) {
    super(T, P);
    modelName = "Electrolyte-CPA-MM";
    attractiveTermNumber = 0;

    for (int i = 0; i < numberOfPhases; i++) {
      phaseArray[i] = new PhaseElectrolyteCPAMM();
      phaseArray[i].setTemperature(T);
      phaseArray[i].setPressure(P);
    }

    // Disable volume correction for electrolyte systems by default
    this.useVolumeCorrection(false);
  }

  /**
   * Constructor for SystemElectrolyteCPAMM with specified number of phases.
   *
   * @param T temperature in Kelvin
   * @param P pressure in bar (absolute)
   * @param checkForSolids whether to include solid phase check
   */
  public SystemElectrolyteCPAMM(double T, double P, boolean checkForSolids) {
    this(T, P);
    setNumberOfPhases(2);
    if (checkForSolids) {
      solidPhaseCheck = true;
    }
  }

  /**
   * Select the caloric CPA water attraction function, retaining the CPA-MM SRK term for all other components.
   *
   * <p>
   * The calibration covers pure liquid water at 278.15 to 333.15 K near 1 bar. It changes the full EOS, including phase
   * equilibrium. Reinitialize or reflash after switching. No ion parameters are changed.
   * </p>
   *
   * @param enabled true for the caloric water alpha, false for the original CPA-MM alpha
   */
  public void setUseCaloricWaterAlpha(boolean enabled) {
    setAttractiveTermAndInvalidateReferences(enabled ? ComponentSrkCPAMM.CALORIC_WATER_ALPHA : 0);
  }

  /**
   * Report whether the caloric water alpha is selected.
   *
   * @return true if the caloric water alpha is selected
   */
  public boolean isUsingCaloricWaterAlpha() {
    return attractiveTermNumber == ComponentSrkCPAMM.CALORIC_WATER_ALPHA;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public SystemElectrolyteCPAMM clone() {
    SystemElectrolyteCPAMM clonedSystem = null;
    try {
      clonedSystem = (SystemElectrolyteCPAMM) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of SystemElectrolyteCPAMM", ex);
    }
    return clonedSystem;
  }

  /**
   * Initializes the existing experimental reaction path and reports its scientific qualification boundary.
   *
   * <p>
   * Reactive ions can change automatic ion-solvent selection from Huron-Vidal to the unqualified short-range form. No
   * reaction constants, parameter values or equilibrium equations are changed by this diagnostic. A model pinned to
   * Huron-Vidal retains its existing rejection of unsupported ions.
   * </p>
   */
  @Override
  public void chemicalReactionInit() {
    List<String> originalComponents = new ArrayList<String>(java.util.Arrays.asList(getComponentNames()));
    double seedCharge = reactionInitializationChargeFraction * getTotalNumberOfMoles();
    super.chemicalReactionInit();
    for (int index = 0; index < getNumberOfComponents(); index++) {
      ComponentInterface component = getComponent(index);
      if (!originalComponents.contains(component.getComponentName())) {
        seedCharge += component.getNumberOfmoles() * component.getIonicCharge();
      }
    }
    reactionInitializationChargeFraction = getTotalNumberOfMoles() > 0.0 ? seedCharge / getTotalNumberOfMoles() : 0.0;
    if (isChemicalSystem() && !reactiveQualificationWarningIssued) {
      logger.warn(getReactiveEquilibriumQualification().formatDiagnostic());
      reactiveQualificationWarningIssued = true;
    }
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * This model evaluates reactions with mole fractions. The carbonate rows of the shared STANDARD table are on other
   * scales, which gave about 50 times too much H3O+ in a bicarbonate brine (EvenSol/NeqSim-Colab issue 887).
   * </p>
   */
  @Override
  public ChemicalReactionDataSource getChemicalReactionDataSource() {
    return ChemicalReactionDataSource.CPA_MM;
  }

  /** {@inheritDoc} */
  @Override
  public void clearAll() {
    super.clearAll();
    reactionInitializationChargeFraction = 0.0;
    reactiveQualificationWarningIssued = false;
  }

  /**
   * Returns the charge allowance attributable to identified numerical species seeds, scaled with total flow.
   *
   * @return absolute initialization charge in moles
   */
  double getReactionInitializationChargeAllowance() {
    return Math.abs(reactionInitializationChargeFraction * getTotalNumberOfMoles());
  }

  /** Clears the pending seed allowance after an accepted electroneutral endpoint is committed. */
  void clearReactionInitializationChargeAllowance() {
    reactionInitializationChargeFraction = 0.0;
  }

  /**
   * Inspects reactive support without initializing reactions or changing the ion-solvent model.
   *
   * @return immutable setup and qualification snapshot
   * @throws IllegalStateException when the reaction state is stale after a component-identity change
   */
  public ElectrolyteCPAMMReactiveQualification getReactiveEquilibriumQualification() {
    List<String> unqualifiedIons = new ArrayList<String>();
    for (int index = 0; index < phaseArray[0].getNumberOfComponents(); index++) {
      ComponentInterface component = phaseArray[0].getComponent(index);
      if (component.getIonicCharge() != 0
          && IonParametersMM.getHuronVidalIonData(component.getComponentName()) == null) {
        unqualifiedIons.add(component.getComponentName());
      }
    }
    return new ElectrolyteCPAMMReactiveQualification(isChemicalSystem(), getIonSolventModel(),
        getChemicalReactionDataSource(), getChemicalReactionConcentrationBasis(), unqualifiedIons);
  }

  /**
   * Switches all CPA-MM phases to screening each ion at its own diameter. This is an experimental option using the
   * existing parameters. Set before initialization or flash.
   *
   * @param enabled true to average screening functions, false to average diameters (default)
   */
  public void setIonSpecificDebyeHuckel(boolean enabled) {
    for (int i = 0; i < phaseArray.length; i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) phaseArray[i]).setIonSpecificDebyeHuckel(enabled);
      }
    }
  }

  /**
   * Enable or disable the Debye-Hückel electrostatic term.
   *
   * @param on true to enable, false to disable
   */
  public void setDebyeHuckelOn(boolean on) {
    for (int i = 0; i < phaseArray.length; i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) phaseArray[i]).setDebyeHuckelOn(on);
      }
    }
  }

  /**
   * Enable or disable the Born solvation term.
   *
   * @param on true to enable, false to disable
   */
  public void setBornOn(boolean on) {
    for (int i = 0; i < phaseArray.length; i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) phaseArray[i]).setBornOn(on);
      }
    }
  }

  /**
   * Get the Debye screening length for the specified phase.
   *
   * @param phaseNumber phase index
   * @return Debye length in meters
   */
  public double getDebyeLength(int phaseNumber) {
    if (phaseArray[phaseNumber] instanceof PhaseElectrolyteCPAMM) {
      return ((PhaseElectrolyteCPAMM) phaseArray[phaseNumber]).getDebyeLength();
    }
    return Double.NaN;
  }

  /**
   * Get the solvent permittivity (dielectric constant) for the specified phase.
   *
   * @param phaseNumber phase index
   * @return solvent permittivity (dimensionless)
   */
  public double getSolventPermittivity(int phaseNumber) {
    if (phaseArray[phaseNumber] instanceof PhaseElectrolyteCPAMM) {
      return ((PhaseElectrolyteCPAMM) phaseArray[phaseNumber]).getSolventPermittivity();
    }
    return Double.NaN;
  }

  /**
   * Get the mixture permittivity including ion effects for the specified phase.
   *
   * @param phaseNumber phase index
   * @return mixture permittivity (dimensionless)
   */
  public double getMixturePermittivity(int phaseNumber) {
    if (phaseArray[phaseNumber] instanceof PhaseElectrolyteCPAMM) {
      return ((PhaseElectrolyteCPAMM) phaseArray[phaseNumber]).getMixturePermittivity();
    }
    return Double.NaN;
  }

  /**
   * Set the dielectric constant mixing rule for all phases.
   *
   * <p>
   * Available mixing rules:
   * </p>
   * <ul>
   * <li>{@code MOLAR_AVERAGE} - Simple molar-weighted average (default)</li>
   * <li>{@code VOLUME_AVERAGE} - Volume-weighted average, better for water-glycol</li>
   * <li>{@code LOOYENGA} - Theoretical basis for polar mixtures</li>
   * <li>{@code OSTER} - Designed for water-alcohol mixtures</li>
   * <li>{@code LICHTENECKER} - Logarithmic mixing rule</li>
   * </ul>
   *
   * @param rule the dielectric mixing rule to use
   */
  public void setDielectricMixingRule(PhaseElectrolyteCPAMM.DielectricMixingRule rule) {
    for (int i = 0; i < phaseArray.length; i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) phaseArray[i]).setDielectricMixingRule(rule);
      }
    }
  }

  /**
   * Set the dielectric constant mixing rule by name for all phases.
   *
   * @param ruleName the name of the mixing rule: "MOLAR_AVERAGE", "VOLUME_AVERAGE", "LOOYENGA", "OSTER", or
   * "LICHTENECKER"
   */
  public void setDielectricMixingRule(String ruleName) {
    PhaseElectrolyteCPAMM.DielectricMixingRule rule = PhaseElectrolyteCPAMM.DielectricMixingRule
        .valueOf(ruleName.toUpperCase());
    setDielectricMixingRule(rule);
  }

  /**
   * Enable or disable the short-range ion-solvent term.
   *
   * @param on true to enable, false to disable
   */
  public void setShortRangeOn(boolean on) {
    for (int i = 0; i < phaseArray.length; i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) phaseArray[i]).setShortRangeOn(on);
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  protected void validateNewDatabaseComponent(String name) {
    super.validateNewDatabaseComponent(name);
    for (int phase = 0; phase < getMaxNumberOfPhases(); phase++) {
      if (getPhase(phase) instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) getPhase(phase)).validateNewIonSolventComponent(name);
      }
    }
  }

  /**
   * Selects the form of the ion-solvent interaction for all phases.
   *
   * <p>
   * Without a call to this method the form follows the ions of the fluid: {@code HURON_VIDAL} when every ion has
   * Huron-Vidal parameters (Na+, K+, Ca2+, Mg2+ and Cl-), otherwise {@code SHORT_RANGE}. {@code HURON_VIDAL} places the
   * ion-water interaction in the SRK term through the Huron-Vidal mixing rule, as in published e-CPA; see
   * {@link IonParametersMM.HuronVidalIonData}. A form selected here is kept when components are added later, and can be
   * selected before or after the components are added.
   * </p>
   *
   * @param model the ion-solvent interaction model
   * @throws IllegalStateException if the Huron-Vidal form is selected and an ion of the fluid has no parameters for it
   */
  public void setIonSolventModel(PhaseElectrolyteCPAMM.IonSolventModel model) {
    for (int i = 0; i < phaseArray.length; i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) phaseArray[i]).validateIonSolventModel(model);
      }
    }
    for (int i = 0; i < phaseArray.length; i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) phaseArray[i]).setIonSolventModel(model);
      }
    }
  }

  /**
   * Get the form of the ion-solvent interaction in use.
   *
   * @return the ion-solvent interaction model of the first phase
   */
  public PhaseElectrolyteCPAMM.IonSolventModel getIonSolventModel() {
    return ((PhaseElectrolyteCPAMM) phaseArray[0]).getIonSolventModel();
  }

  /**
   * Lists the ions of this fluid whose parameters were never compared with measured activity data.
   *
   * <p>
   * The list is about the short-range form, which is used when an ion has no Huron-Vidal parameters or when it is
   * selected explicitly. With such ions the water activity, the activity coefficients and everything that follows from
   * them, such as mineral saturation, can be far from measured values. Ions with zero amount are included, because they
   * also decide which form is used. An empty list does not cover mixed solvents or states outside the documented
   * ranges.
   * </p>
   *
   * @return names in component order, empty if every ion is checked or the Huron-Vidal form is in use
   */
  public List<String> getUncheckedShortRangeIons() {
    List<String> uncheckedIons = new ArrayList<String>();
    if (getIonSolventModel() != PhaseElectrolyteCPAMM.IonSolventModel.SHORT_RANGE) {
      return uncheckedIons;
    }
    for (int index = 0; index < getNumberOfComponents(); index++) {
      ComponentInterface component = getPhase(0).getComponent(index);
      if (component.getIonicCharge() != 0
          && !IonParametersMM.isShortRangeCheckedAgainstData(component.getComponentName())) {
        uncheckedIons.add(component.getComponentName());
      }
    }
    return uncheckedIons;
  }

  /** {@inheritDoc} */
  @Override
  public void init(int initType) {
    if (initType == 0) {
      warnAboutUncheckedIons();
    }
    super.init(initType);
  }

  /**
   * Logs a warning the first time a combination of unchecked ions is initialized in this process.
   *
   * <p>
   * Only initialization type 0 calls this method. It starts every calculation and is outside the iteration loops, so
   * the check costs nothing measurable.
   * </p>
   */
  private void warnAboutUncheckedIons() {
    List<String> uncheckedIons = getUncheckedShortRangeIons();
    if (!uncheckedIons.isEmpty() && REPORTED_UNCHECKED_IONS.add(uncheckedIons)) {
      PARAMETER_LOGGER.warn("The parameters of {} are not checked against measured activity data. "
          + "Water activity, activity coefficients and mineral saturation can be wrong. Use "
          + "SystemElectrolyteCPAstatoil or SystemPitzer for this brine.", uncheckedIons);
    }
  }

  /**
   * Sets the Huron-Vidal interaction energy between an ion and a neutral component other than water, such as MEG or
   * methanol, in this fluid.
   *
   * <p>
   * {@code ΔU(T)/R = uRef + alpha [(1 - T/tAlpha)² - (1 - 298.15/tAlpha)²]}, the function used for water. Without a
   * setting the energy is zero, and the hydrate temperature of a fluid with salt and MEG or methanol comes out too low.
   * {@link #useFittedIonCosolventEnergies()} sets the fitted values. The setting belongs to this fluid and its clones.
   * Add both components first. It is used by the Huron-Vidal forms only, and is therefore rejected while the
   * short-range form is in use.
   * </p>
   *
   * @param ionName component name of an ion in the fluid, for example "Na+"
   * @param solventName component name of a neutral component in the fluid, for example "MEG"
   * @param uRef interaction energy over R at 298.15 K in kelvin
   * @param tAlpha temperature parameter in kelvin, above zero
   * @param alpha amplitude of the temperature dependence in kelvin, zero for a constant energy
   * @throws IllegalArgumentException if a component is missing or of the wrong kind, or a value is not valid
   * @throws IllegalStateException if the fluid uses the short-range form
   */
  public void setIonCosolventEnergy(String ionName, String solventName, double uRef, double tAlpha, double alpha) {
    if (!hasComponent(ionName, false) || getComponent(ionName).getIonicCharge() == 0) {
      throw new IllegalArgumentException("The fluid has no ion named " + ionName);
    }
    if (!hasComponent(solventName, false) || getComponent(solventName).getIonicCharge() != 0) {
      throw new IllegalArgumentException("The fluid has no neutral component named " + solventName);
    }
    if (getIonSolventModel() == PhaseElectrolyteCPAMM.IonSolventModel.SHORT_RANGE) {
      throw new IllegalStateException("The short-range ion-solvent model does not use Huron-Vidal energies");
    }
    IonParametersMM.HuronVidalSolventEnergy energy = new IonParametersMM.HuronVidalSolventEnergy(uRef, tAlpha, alpha);
    for (int i = 0; i < phaseArray.length; i++) {
      if (phaseArray[i] instanceof PhaseElectrolyteCPAMM) {
        ((PhaseElectrolyteCPAMM) phaseArray[i]).setIonCosolventEnergy(ionName, solventName, energy);
      }
    }
  }

  /**
   * Sets the fitted ion-MEG and ion-methanol energies for all such pairs in the fluid.
   *
   * <p>
   * Call it after all components are added. Use it for hydrate and freezing temperatures of brines with MEG or
   * methanol, up to about 15 wt% salt and 40 wt% inhibitor. It lowers the vapour pressure of methanol-water-NaCl
   * further below measurements. See docs/thermo/electrolyte_cpa_mm.md for the data and the deviations.
   * </p>
   *
   * @return pairs of an ion and MEG or methanol in the fluid that have no fitted value and keep their setting, each as
   * ion name, vertical bar and solvent name; empty if all pairs are covered
   * @throws IllegalStateException if the fluid does not use the default Huron-Vidal form, for which the values were
   * fitted
   */
  public List<String> useFittedIonCosolventEnergies() {
    if (getIonSolventModel() != PhaseElectrolyteCPAMM.IonSolventModel.HURON_VIDAL) {
      throw new IllegalStateException("The fitted ion-solvent energies need the HURON_VIDAL ion-solvent model");
    }
    List<String> missing = new ArrayList<String>();
    for (String solvent : new String[] {IonParametersMM.MEG, IonParametersMM.METHANOL}) {
      if (!hasComponent(solvent, false)) {
        continue;
      }
      for (int i = 0; i < getNumberOfComponents(); i++) {
        ComponentInterface ion = phaseArray[0].getComponent(i);
        if (ion.getIonicCharge() == 0) {
          continue;
        }
        IonParametersMM.HuronVidalSolventEnergy energy = IonParametersMM
            .getFittedCosolventEnergy(ion.getComponentName(), solvent);
        if (energy == null) {
          missing.add(ion.getComponentName() + "|" + solvent);
        } else {
          setIonCosolventEnergy(ion.getComponentName(), solvent, energy.uRef, energy.tAlpha, energy.alpha);
        }
      }
    }
    return missing;
  }

  /**
   * Get the Huron-Vidal interaction energy between an ion and a neutral component other than water.
   *
   * @param ionName component name of the ion
   * @param solventName component name of the neutral component
   * @return the interaction energy, or null if none is set and zero is used
   */
  public IonParametersMM.HuronVidalSolventEnergy getIonCosolventEnergy(String ionName, String solventName) {
    return ((PhaseElectrolyteCPAMM) phaseArray[0]).getIonCosolventEnergy(ionName, solventName);
  }

  /**
   * Initialize Huron-Vidal parameters for ion-solvent interactions.
   *
   * <p>
   * This method sets up the NRTL parameters in the Huron-Vidal mixing rule using the ion-solvent interaction parameters
   * from the Maribo-Mogensen thesis (Table 6.11). Call this method AFTER setting mixing rule 4 or 7 (Huron-Vidal).
   * </p>
   *
   * <p>
   * The ion-solvent interaction energy follows: ΔU_iw(T) = u0 + uT × (T - T_ref) and we need τ(T) = ΔU_iw(T) / T. The
   * HV NRTL uses τ = Dij/T + DijT, so we set: Dij = u0 - uT × T_ref and DijT = uT.
   * </p>
   *
   * @param alphaValue the NRTL non-randomness parameter (typically 0.2 for electrolytes)
   */
  public void initHuronVidalIonParameters(double alphaValue) {
    for (int phaseNum = 0; phaseNum < numberOfPhases; phaseNum++) {
      if (!(phaseArray[phaseNum] instanceof PhaseEos)) {
        continue;
      }
      PhaseEos phase = (PhaseEos) phaseArray[phaseNum];
      if (!(phase.getEosMixingRule() instanceof HVMixingRulesInterface)) {
        continue;
      }
      HVMixingRulesInterface hvRule = (HVMixingRulesInterface) phase.getEosMixingRule();

      int nComp = phase.getNumberOfComponents();
      for (int i = 0; i < nComp; i++) {
        String name_i = phase.getComponent(i).getComponentName();
        int charge_i = (int) Math.round(phase.getComponent(i).getIonicCharge());

        for (int j = 0; j < nComp; j++) {
          String name_j = phase.getComponent(j).getComponentName();
          int charge_j = (int) Math.round(phase.getComponent(j).getIonicCharge());

          // Set ion-solvent parameters (ion i with solvent j)
          if (charge_i != 0 && charge_j == 0) {
            IonParametersMM.IonData ionData = IonParametersMM.getIonData(name_i);
            if (ionData != null) {
              double u0 = IonParametersMM.getU0(name_i, name_j);
              double uT = IonParametersMM.getUT(name_i, name_j);

              // Convert MM parameters to HV NRTL format:
              // MM: ΔU(T) = u0 + uT*(T - T_ref), τ = ΔU/T
              // HV: τ = Dij/T + DijT
              // Matching: Dij = u0 - uT*T_ref, DijT = uT
              double hvDij = u0 - uT * IonParametersMM.T_REF;
              hvRule.setHVDijParameter(i, j, hvDij);
              hvRule.setHVDijTParameter(i, j, uT);
              hvRule.setHValphaParameter(i, j, alphaValue);
              hvRule.setClassicOrHV(i, j, "HV");
            }
          }
          // Set solvent-ion parameters (solvent i with ion j)
          else if (charge_i == 0 && charge_j != 0) {
            IonParametersMM.IonData ionData = IonParametersMM.getIonData(name_j);
            if (ionData != null) {
              double u0 = IonParametersMM.getU0(name_j, name_i);
              double uT = IonParametersMM.getUT(name_j, name_i);

              // Convert MM parameters to HV NRTL format (same conversion)
              double hvDij = u0 - uT * IonParametersMM.T_REF;
              hvRule.setHVDijParameter(i, j, hvDij);
              hvRule.setHVDijTParameter(i, j, uT);
              hvRule.setHValphaParameter(i, j, alphaValue);
              hvRule.setClassicOrHV(i, j, "HV");
            }
          }
        }
      }
    }
  }

  /**
   * Initialize Huron-Vidal parameters with default alpha = 0.2.
   */
  public void initHuronVidalIonParameters() {
    initHuronVidalIonParameters(0.2);
  }
}

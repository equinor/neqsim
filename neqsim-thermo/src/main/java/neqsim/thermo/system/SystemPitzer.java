package neqsim.thermo.system;

import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionConcentrationBasis;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionDataSource;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePitzer;
import neqsim.thermo.phase.PitzerGasSolubilityDiagnostic;
import neqsim.thermo.phase.PitzerParameterDatasets;
import neqsim.thermo.phase.PitzerParameterQualification;
import neqsim.thermo.phase.PitzerParameterQualification.ValidationTarget;
import neqsim.thermo.phase.PhaseSrkEos;

/**
 * Thermodynamic system using the Pitzer GE model for the aqueous phase and SRK EOS for gas and optional oil phases.
 *
 * <p>
 * Supports vapor-liquid-liquid equilibrium (VLLE) with creation-order roles {@code phaseArray[0]} = SRK gas,
 * {@code phaseArray[1]} = Pitzer aqueous and {@code phaseArray[2]} = SRK oil. Enable the dedicated hybrid strategy by
 * calling {@code setMultiPhaseCheck(true)} before running the flash. Without that check the ordinary two-phase flash
 * runs first, and the hybrid strategy takes over when liquid water ends in the SRK model or when the brine is
 * oversaturated. Phase disappearance only changes the active mapping; repeated flashes, cloning and serialization
 * retain the role objects. Systems initialized through {@code chemicalReactionInit()} alternate fixed-role phase
 * equilibrium with chemical equilibrium in the Pitzer aqueous phase, enabling reactive gas-aqueous and gas-oil-aqueous
 * scale-potential calculations.
 * </p>
 *
 * <p>
 * The hybrid TP strategy supports fluid phases only. Incipient hydrate temperature, pressure and equilibrium curves are
 * available through ThermodynamicOperations using a Pitzer-consistent liquid-water reference and a bounded outer
 * search. This does not compute hydrate amounts. Solid and wax checks are rejected explicitly when the hybrid TP
 * strategy is active.
 * </p>
 *
 * @author esol
 */
public class SystemPitzer extends SystemEosGE {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Default constructor.
   */
  public SystemPitzer() {
    this(298.15, 1.0, false);
  }

  /**
   * Constructor for SystemPitzer.
   *
   * @param T temperature in K
   * @param P pressure in bara
   */
  public SystemPitzer(double T, double P) {
    this(T, P, false);
  }

  /**
   * Constructor for SystemPitzer.
   *
   * @param T temperature in K
   * @param P pressure in bara
   * @param checkForSolids include solid phase
   */
  public SystemPitzer(double T, double P, boolean checkForSolids) {
    super(T, P, checkForSolids);
    modelName = "Pitzer-GE-model";
    attractiveTermNumber = 0;

    configureHybridEosGePhases(T, P, new PhaseSrkEos(), new PhasePitzer(), new PhaseSrkEos());
  }

  /**
   * Initializes chemical reactions and enables the bounded automatic acid-base parameter selector.
   *
   * <p>
   * Supported Na/K/Ca chloride-sulfate topologies with carbonate, bisulfate and first H2S dissociation load their
   * pinned source definitions lazily. Sulfur oxidation states remain separate. Other topologies, explicit legacy
   * policy, and named manual datasets retain their existing selection.
   * </p>
   */
  @Override
  public void chemicalReactionInit() {
    super.chemicalReactionInit();
    if (isChemicalSystem()) {
      // The aqueous phase takes the first slot after a gas phase has disappeared.
      for (PhaseInterface phase : phaseArray) {
        if (phase instanceof PhasePitzer) {
          ((PhasePitzer) phase).prepareAutomaticReactiveCarbonateSelection();
        }
      }
    }
  }

  /**
   * Selects legacy Pitzer parameter loading for compatibility with historical calculations.
   *
   * <p>
   * The default is to use the bundled PHREEQC catalog whenever it contains every interaction required by the active
   * aqueous topology. Call this method before the first activity or property evaluation only when reproducing a legacy
   * result is required.
   * </p>
   */
  public void useLegacyPitzerParameters() {
    ((PhasePitzer) phaseArray[1]).setUsePhreeqcCatalogByDefault(false);
  }

  /**
   * Loads the PHREEQC CO2/chloride family with explicitly supplied missing neutral ternary interactions.
   *
   * @param co2ChlorideZeta constant zeta keyed by each present cation name; no default values are assumed
   * @see PitzerParameterDatasets#applyPhreeqcCo2ChlorideParameters(PhasePitzer, java.util.Map)
   */
  public void applyPhreeqcCo2ChlorideParameters(java.util.Map<String, Double> co2ChlorideZeta) {
    PitzerParameterDatasets.applyPhreeqcCo2ChlorideParameters((PhasePitzer) phaseArray[1], co2ChlorideZeta);
  }

  /**
   * Loads the CO2/chloride family with explicit missing zeta and potassium-magnesium theta interactions.
   *
   * @param co2ChlorideZeta constant zeta keyed by each present cation name
   * @param potassiumMagnesiumTheta finite constant K+-Mg++ theta in kg/mol; no default is assumed
   * @see PitzerParameterDatasets#applyPhreeqcCo2ChlorideParameters(PhasePitzer, java.util.Map, double)
   */
  public void applyPhreeqcCo2ChlorideParameters(java.util.Map<String, Double> co2ChlorideZeta,
      double potassiumMagnesiumTheta) {
    PitzerParameterDatasets.applyPhreeqcCo2ChlorideParameters((PhasePitzer) phaseArray[1], co2ChlorideZeta,
        potassiumMagnesiumTheta);
  }

  /**
   * Reports whether automatic parameter loading prefers the bundled PHREEQC catalog.
   *
   * @return {@code true} for the default catalog-first policy
   */
  public boolean isUsingPhreeqcPitzerParametersByDefault() {
    return ((PhasePitzer) phaseArray[1]).isUsePhreeqcCatalogByDefault();
  }

  /**
   * Refreshes catalog-first parameter selection after the active aqueous topology changes.
   *
   * <p>
   * Component identities can be added after an earlier property evaluation selected the legacy fallback for a
   * water-only topology. This method re-runs the complete catalog audit for the now-active species without changing an
   * explicit {@link #useLegacyPitzerParameters()} selection. Missing catalog rows leave the existing coherent fallback
   * untouched.
   * </p>
   *
   * @return {@code true} when the complete PHREEQC catalog was applied to the active topology
   */
  public boolean refreshDefaultPitzerParameterSelection() {
    if (!isUsingPhreeqcPitzerParametersByDefault()) {
      return false;
    }
    return PitzerParameterDatasets.tryApplyCompletePhreeqcPitzerCatalog((PhasePitzer) phaseArray[1]);
  }

  /**
   * Reports all missing rows in the automatic PHREEQC catalog candidate without changing the selected dataset.
   *
   * <p>
   * After adding components or changing composition, call {@code init(0)} before this read-only preflight. The result
   * describes the pinned source catalog, not user-supplied parameters or the legacy fallback. An empty list is not
   * scientific qualification and does not establish mineral saturation or precipitation accuracy.
   * </p>
   *
   * @return immutable sorted missing-row descriptions
   * @see PitzerParameterDatasets#getMissingPhreeqcPitzerCatalogRows(PhasePitzer)
   */
  public java.util.List<String> getMissingPhreeqcPitzerCatalogRows() {
    return PitzerParameterDatasets.getMissingPhreeqcPitzerCatalogRows((PhasePitzer) phaseArray[1]);
  }

  /**
   * Returns scientific qualification metadata for the selected Pitzer parameter dataset.
   *
   * <p>
   * Calling this method completes lazy dataset selection and the active ionic-topology coverage audit. It does not run
   * a flash or enter ordinary property kernels.
   * </p>
   *
   * @return immutable qualification metadata for the selected dataset identity
   */
  public PitzerParameterQualification getPitzerParameterQualification() {
    PhasePitzer aqueousPhase = (PhasePitzer) phaseArray[1];
    aqueousPhase.getPitzerParameterCoverage();
    return PitzerParameterDatasets.getQualification(aqueousPhase.getParameterDatasetId());
  }

  /**
   * Reports the selected aqueous gas reference, missing interaction rows and gas-solubility qualification boundary.
   *
   * <p>
   * This completes lazy parameter selection but does not run a flash. Call {@code init(0)} after changing amounts. A
   * fitted IAPWS temperature range or complete salt parameters do not establish gas-brine VLE accuracy or a pressure
   * validity range. The returned snapshot exposes the absence of an aqueous pressure correction explicitly.
   * </p>
   *
   * @param componentName name of a present non-water neutral solute
   * @return immutable gas-solubility diagnostic at the current state
   * @throws IllegalArgumentException when water or the requested neutral solute is absent
   * @throws IllegalStateException when automatic parameter selection rejects an unsupported topology
   */
  public PitzerGasSolubilityDiagnostic getGasSolubilityDiagnostic(String componentName) {
    return PitzerGasSolubilityDiagnostic.assess((PhasePitzer) phaseArray[1], componentName);
  }

  /**
   * Requires complete interaction coverage and complete scientific qualification of the named Pitzer dataset.
   *
   * <p>
   * This is an explicit publication gate. A broad dataset with only partially validated subsystems is rejected even
   * when it covers the active topology. A successful result still requires the caller to check the appropriate
   * subsystem-specific temperature and molality range helper. This legacy gate does not select an observable; use
   * {@link #requirePitzerDatasetValidationFor(ValidationTarget)} before publishing a property-specific calculation.
   * </p>
   *
   * @return immutable qualification metadata for the accepted dataset
   * @throws IllegalStateException when interaction coverage is incomplete or the complete dataset is not validated
   */
  public PitzerParameterQualification requireCompletePitzerDatasetQualification() {
    PitzerParameterQualification qualification = qualificationWithCompleteInteractionCoverage();
    qualification.requireCompleteDatasetQualification();
    return qualification;
  }

  /**
   * Requires complete interaction coverage and independent qualification for one scientific target.
   *
   * <p>
   * This explicit publication gate does not run a flash and does not check whether the current temperature, pressure,
   * or composition lies inside the evidence envelope. Callers must also use the applicable dataset-specific range
   * helper in {@link PitzerParameterDatasets}.
   * </p>
   *
   * @param target requested property or equilibrium target
   * @return immutable qualification metadata for the accepted dataset and target
   * @throws IllegalArgumentException when {@code target} is null
   * @throws IllegalStateException when coverage is incomplete or the target lacks independent qualification
   */
  public PitzerParameterQualification requirePitzerDatasetValidationFor(ValidationTarget target) {
    if (target == null) {
      throw new IllegalArgumentException("Pitzer validation target must not be null");
    }
    PitzerParameterQualification qualification = qualificationWithCompleteInteractionCoverage();
    qualification.requireValidationFor(target);
    return qualification;
  }

  /**
   * Checks the selected ion and neutral-solute rows before checking experimental qualification. A selection attempt may
   * already have loaded the carrier salt rows before it reported missing mixed-solvent interactions.
   *
   * @return qualification record for the selected dataset
   * @throws IllegalStateException when the active interaction set is incomplete
   */
  private PitzerParameterQualification qualificationWithCompleteInteractionCoverage() {
    PhasePitzer aqueous = (PhasePitzer) phaseArray[1];
    aqueous.requireCompletePitzerParameterCoverage();
    if (aqueous.hasNeutralPitzerInteractions()) {
      aqueous.requireCompleteNeutralPitzerParameterCoverage();
    }
    return PitzerParameterDatasets.getQualification(aqueous.getParameterDatasetId());
  }

  /** {@inheritDoc} */
  @Override
  public void setMixingRule(String typename) {
    super.setMixingRule(neqsim.thermo.mixingrule.EosMixingRuleType.byName(typename.replace("-", "_")));
    for (int i = 1; i < numberOfPhases; i++) {
      phaseArray[i].initRefPhases(false);
    }
  }

  /** {@inheritDoc} */
  @Override
  public ChemicalReactionConcentrationBasis getChemicalReactionConcentrationBasis() {
    return ChemicalReactionConcentrationBasis.SOLUTE_MOLALITY;
  }

  /** {@inheritDoc} */
  @Override
  public ChemicalReactionDataSource getChemicalReactionDataSource() {
    return ChemicalReactionDataSource.PITZER;
  }

  /**
   * Applies the qualified public-domain PHREEQC CO2-Na2SO4 parameter subset to this system's Pitzer aqueous role.
   *
   * <p>
   * The dataset is intentionally fail-closed: additional active species require explicit companion interactions. See
   * {@link PitzerParameterDatasets#applyPhreeqcCo2SodiumSulfate(PhasePitzer)} for source identity and validation scope.
   * </p>
   */
  public void applyPhreeqcCo2SodiumSulfateParameters() {
    PitzerParameterDatasets.applyPhreeqcCo2SodiumSulfate((PhasePitzer) phaseArray[1]);
  }

  /**
   * Applies the qualified public-domain PHREEQC Na-K-Cl parameter subset to this system's Pitzer aqueous role.
   *
   * <p>
   * The dataset contains both binary families and their same-sign and ternary mixed-ion companions. It is intentionally
   * fail-closed if another active ionic or neutral species lacks a qualified interaction. See
   * {@link PitzerParameterDatasets#applyPhreeqcSodiumPotassiumChloride(PhasePitzer)} for source identity and validation
   * scope.
   * </p>
   */
  public void applyPhreeqcSodiumPotassiumChlorideParameters() {
    PitzerParameterDatasets.applyPhreeqcSodiumPotassiumChloride((PhasePitzer) phaseArray[1]);
  }

  /**
   * Applies exact-source PHREEQC semantics for reactive aqueous NaCl, CO2, and carbonate species.
   *
   * <p>
   * Call after all components have been added and, for reactive calculations, after {@code chemicalReactionInit()}, but
   * before the first flash. This explicit mode maps NeqSim H3O+ to PHREEQC H+ and represents rows omitted by the pinned
   * PHREEQC source as explicit zeros. It accepts only the documented NaCl-CO2-carbonate topology; automatic catalog
   * selection remains fail-closed and unchanged.
   * </p>
   *
   * @see PitzerParameterDatasets#applyPhreeqcReactiveSodiumChlorideCarbonate(PhasePitzer)
   */
  public void applyPhreeqcReactiveSodiumChlorideCarbonateParameters() {
    PitzerParameterDatasets.applyPhreeqcReactiveSodiumChlorideCarbonate((PhasePitzer) phaseArray[1]);
  }

  /**
   * Applies the complete explicit PHREEQC Pitzer subset required by this system's active aqueous species.
   *
   * <p>
   * The bundled source catalog is broad, but activation remains fail-closed: every required binary, same-sign, ternary,
   * and neutral interaction for the active aqueous topology must exist explicitly. Gas and oil remain on their EOS role
   * phases and do not invoke the catalog.
   * </p>
   */
  public void applyCompletePhreeqcPitzerCatalogParameters() {
    PitzerParameterDatasets.applyCompletePhreeqcPitzerCatalog((PhasePitzer) phaseArray[1]);
  }

  /**
   * Applies the complete qualified PHREEQC Ca-Mg-Cl-SO4 family to this system's Pitzer aqueous role.
   */
  public void applyPhreeqcCalciumMagnesiumChlorideSulfateParameters() {
    PitzerParameterDatasets.applyPhreeqcCalciumMagnesiumChlorideSulfate((PhasePitzer) phaseArray[1]);
  }

  /** {@inheritDoc} */
  @Override
  public int getAqueousPhaseSlot() {
    return 1;
  }

  /** {@inheritDoc} */
  @Override
  public boolean needsCoupledReactionCheck() {
    return true;
  }

  /** {@inheritDoc} */
  @Override
  public SystemPitzer clone() {
    SystemPitzer clonedSystem = null;
    try {
      clonedSystem = (SystemPitzer) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
    }
    return clonedSystem;
  }
}

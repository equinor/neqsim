package neqsim.thermo.phase;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Coherent, versioned Pitzer parameter datasets whose equation conventions and public provenance have been mapped to
 * {@link PhasePitzer}.
 *
 * <p>
 * A dataset method configures only the named species system and marks that phase as manually populated so the legacy
 * NeqSim table is not mixed into it. Additional active species remain subject to the normal fail-closed binary,
 * mixed-ion, and neutral-family coverage diagnostics.
 * </p>
 */
public final class PitzerParameterDatasets {
  /** PHREEQC chloride rows supplemented by explicitly supplied CO2-cation-chloride zeta coefficients. */
  public static final String PHREEQC_CO2_CHLORIDE_USER_ZETA_ID = "usgs-phreeqc-pitzer-co2-chlorides-user-zeta-v1";

  /** Chloride rows supplemented by explicit CO2 zeta and K-Mg theta coefficients. */
  public static final String PHREEQC_CO2_CHLORIDE_USER_THETA_ZETA_ID = "usgs-phreeqc-pitzer-co2-chlorides-user-theta-zeta-v1";

  /** Exact-source PHREEQC semantics for the reactive NaCl-CO2-carbonate topology. */
  public static final String PHREEQC_REACTIVE_NACL_CARBONATE_ID = "usgs-phreeqc-pitzer-b0b3be767158ccc3322d2c816625cf470045e67e-reactive-nacl-carbonate-exact-source-v1";

  /** Automatically selected, reviewed PHREEQC Na/K/Ca chloride-sulfate acid-base parameter definition set. */
  public static final String PHREEQC_AUTOMATIC_REACTIVE_CARBONATE_ID = "usgs-phreeqc-pitzer-"
      + PhreeqcPitzerParameterCatalog.SOURCE_COMMIT + "-reactive-nakca-clso4-carbonate-sulfide-auto-v2";

  /** Exact-source PHREEQC free-ion dataset used by the sulfate scale screen. */
  public static final String PHREEQC_SCALE_SULFATE_ID = "usgs-phreeqc-pitzer-"
      + PhreeqcPitzerParameterCatalog.SOURCE_COMMIT + "-nakcamgbasr-clso4hco3-exact-source-v2";

  /** Ions of the sulfate scale dataset. */
  private static final List<String> SCALE_SULFATE_IONS = Collections
      .unmodifiableList(Arrays.asList("Na+", "K+", "Ca++", "Mg++", "Ba++", "Sr++", "Cl-", "SO4--", "HCO3-"));

  /**
   * Returns the ions of the sulfate scale dataset, so that a caller can check a water before the calculation.
   *
   * @return unmodifiable list of component names
   */
  public static List<String> getScaleSulfateIons() {
    return SCALE_SULFATE_IONS;
  }

  /**
   * Sets the pinned PHREEQC ion terms for a water-only solvent containing Na, K, Ca, Mg, Ba, Sr, Cl, sulfate and
   * bicarbonate ions. Bicarbonate is an ion with a fixed amount here. It changes the activity of the other ions, but it
   * does not react to CO2 or carbonate, so the dataset is not for calcite. The caller explicitly opts into the PHREEQC
   * convention that an absent interaction contributes zero. In particular the source omits the Ba-sulfate binary rows.
   * These zeros reproduce a database choice and have no independent experimental status. Call on a fresh phase after
   * setting its components and before evaluation. The ordinary catalog selector and scientific qualification gate
   * retain their existing rules.
   *
   * @param phase newly constructed aqueous role
   * @throws IllegalArgumentException if the topology contains unsupported species or lacks water
   */
  public static void applyPhreeqcScaleSulfate(PhasePitzer phase) {
    if (phase == null || !phase.hasComponent("water")) {
      throw new IllegalArgumentException("A Pitzer phase with water solvent is required");
    }
    List<Integer> ions = new ArrayList<Integer>();
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      String name = phase.getComponent(i).getComponentName();
      if ("water".equals(name)) {
        continue;
      }
      if (!SCALE_SULFATE_IONS.contains(name)) {
        throw new IllegalArgumentException(
            "PHREEQC sulfate scale dataset does not cover " + name + ". It covers " + SCALE_SULFATE_IONS);
      }
      ions.add(i);
    }
    applyExactSourceIonRows(phase, PhreeqcPitzerParameterCatalog.getInstance(), ions, null);
    phase.setParameterDatasetId(PHREEQC_SCALE_SULFATE_ID);
    phase.enablePhreeqcCommonIonTerms();
    phase.markManualParameterDatasetLoaded();
    phase.requireCompletePitzerParameterCoverage();
  }

  /** Pinned PHREEQC free-species dataset for Ca/Mg/Na/chloride/sulfate/carbonate brines. */
  public static final String PHREEQC_SCALE_CARBONATE_ID = "usgs-phreeqc-pitzer-"
      + PhreeqcPitzerParameterCatalog.SOURCE_COMMIT + "-namgca-clso4-carbonate-exact-source-v1";

  /**
   * Installs the full aqueous interaction set for the specified source carbonate species. Source omissions contribute
   * zero, including every interaction involving neutral MgCO3. The source enables MgOH+ and MgCO3(aq) and disables
   * CaCO3(aq). Calcium/magnesium chloride and sulfate interactions are implicit in the Pitzer model.
   *
   * @param phase fresh, single aqueous Pitzer phase; proton may be named H+ or H3O+
   * @throws IllegalArgumentException if a species outside the mapped subset is present
   */
  public static void applyPhreeqcScaleCarbonate(PhasePitzer phase) {
    if (phase == null || !phase.hasComponent("water")) {
      throw new IllegalArgumentException("A Pitzer phase with water solvent is required");
    }
    List<String> supported = Arrays.asList("Na+", "Ca++", "Mg++", "Cl-", "SO4--", "CO3--", "HCO3-", "CO2", "H3O+", "H+",
        "OH-", "HSO4-", "MgOH+", "MgCO3");
    List<Integer> ions = new ArrayList<>();
    List<Integer> neutrals = new ArrayList<>();
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      String name = phase.getComponent(i).getComponentName();
      if ("water".equals(name)) {
        continue;
      }
      if (!supported.contains(name)) {
        throw new IllegalArgumentException("PHREEQC scale carbonate dataset does not cover " + name);
      }
      if (phase.getComponent(i).getIonicCharge() == 0) {
        neutrals.add(i);
      } else {
        ions.add(i);
      }
    }
    PhreeqcPitzerParameterCatalog source = PhreeqcPitzerParameterCatalog.getInstance();
    applyExactSourceIonRows(phase, source, ions, null);
    applyExactSourceNeutralRows(phase, source, ions, neutrals, null);
    phase.setParameterDatasetId(PHREEQC_SCALE_CARBONATE_ID);
    phase.enablePhreeqcCommonIonTerms();
    phase.markManualParameterDatasetLoaded();
    phase.requireCompletePitzerParameterCoverage();
    phase.requireCompleteNeutralPitzerParameterCoverage();
  }

  /**
   * Tries the reviewed automatic carbonate dataset after chemical reaction initialization.
   *
   * <p>
   * Only water, CO2/H2S, Na/K/Ca, chloride/sulfate/bisulfate, carbonate/water/HS reaction ions, and EOS-role
   * hydrocarbons are accepted. Sulfate and sulfide are separate oxidation-state inventories; no redox, elemental
   * sulfur, sulfide second dissociation, aqueous ion pairs, H2S dimer or mineral reaction is introduced. Source-omitted
   * zeros must have an explicit entry in the bundled, version-pinned definition list; omissions in every other topology
   * remain unsupported.
   * </p>
   *
   * @param phase aqueous role to configure
   * @return true when the complete supported definition set was applied
   */
  static boolean tryApplyAutomaticReactiveCarbonate(PhasePitzer phase) {
    List<String> required = Arrays.asList("water", "H3O+", "OH-");
    List<String> supported = Arrays.asList("water", "CO2", "Na+", "K+", "Ca++", "Cl-", "H3O+", "OH-", "HCO3-", "CO3--",
        "SO4--", "HSO4-", "H2S", "HS-");
    for (String name : required) {
      if (!phase.hasComponent(name)) {
        return false;
      }
    }
    if ((!phase.hasComponent("Na+") && !phase.hasComponent("K+") && !phase.hasComponent("Ca++"))
        || (!phase.hasComponent("CO2") && !phase.hasComponent("H2S") && !phase.hasComponent("SO4--")
            && !phase.hasComponent("HSO4-"))) {
      return false;
    }
    List<Integer> ions = new ArrayList<Integer>();
    List<Integer> neutrals = new ArrayList<Integer>();
    for (int index = 0; index < phase.getNumberOfComponents(); index++) {
      String name = phase.getComponent(index).getComponentName();
      if (PitzerMegParameters.isMeg(phase.getComponent(index))) {
        continue;
      }
      if (!supported.contains(name) && !isHydrocarbonForAutomaticCatalog(phase.getComponent(index))) {
        return false;
      }
      if (supported.contains(name)) {
        double expectedCharge = "Na+".equals(name) || "K+".equals(name) || "H3O+".equals(name) ? 1.0
            : "Ca++".equals(name) ? 2.0
                : "CO3--".equals(name) || "SO4--".equals(name) ? -2.0
                    : "Cl-".equals(name) || "OH-".equals(name) || "HCO3-".equals(name) || "HSO4-".equals(name)
                        || "HS-".equals(name) ? -1.0 : 0.0;
        requireComponentCharge(phase, index, expectedCharge);
      }
      if (Math.abs(phase.getComponent(index).getIonicCharge()) > 0.5) {
        ions.add(index);
      } else if ("CO2".equals(name) || "H2S".equals(name)) {
        neutrals.add(index);
      }
    }
    List<String> sourceZeros = new ArrayList<String>();
    PhreeqcPitzerParameterCatalog catalog = PhreeqcPitzerParameterCatalog.getInstance();
    phase.setExcludeHydrocarbonsFromNeutralPitzerTopology(true);
    applyExactSourceIonRows(phase, catalog, ions, sourceZeros);
    applyExactSourceNeutralRows(phase, catalog, ions, neutrals, sourceZeros);
    phase.setParameterDatasetId(PHREEQC_AUTOMATIC_REACTIVE_CARBONATE_ID);
    phase.setReactiveCarbonateSourceZeroDefinitions(sourceZeros);
    phase.enablePhreeqcCommonIonTerms();
    phase.markManualParameterDatasetLoaded();
    // MEG is not in the PHREEQC catalog; its rows come from the NeqSim MEG dataset.
    PitzerMegParameters.apply(phase);
    phase.requireCompletePitzerParameterCoverage();
    phase.requireCompletePitzerReactionParameterCoverage();
    phase.requireCompleteNeutralPitzerParameterCoverage();
    return true;
  }

  /**
   * Applies exact PHREEQC source semantics to the reactive NaCl-CO2-carbonate topology.
   *
   * <p>
   * This opt-in mapping is deliberately narrower than the automatic catalog selector. It accepts only water, CO2, Na+,
   * Cl-, H3O+, OH-, HCO3-, and CO3--, maps NeqSim H3O+ to the PHREEQC H+ catalog identity, and installs an explicit
   * six-term zero for a row omitted by the pinned PHREEQC source. PHREEQC executable source treats such absent tuples
   * as zero. The strict generic catalog remains unchanged. Automatic reactive selection instead uses a finite, reviewed
   * source-zero definition list for the supported Na/K/Ca chloride-sulfate acid-base family.
   * </p>
   *
   * <p>
   * Call after adding all components and after {@code chemicalReactionInit()} when reactions are used, but before the
   * first flash or property evaluation. The mapping uses public-domain PHREEQC commit
   * {@code b0b3be767158ccc3322d2c816625cf470045e67e}, database blob {@code 324f852784be84650b77bd7f07f8316aafd8188b},
   * its molality standard state, and its common-ion terms. It introduces no fitted coefficient. Independent IPhreeqc
   * implementation parity for ten frozen states is a regression contract, not universal experimental qualification.
   * </p>
   *
   * @param phase Pitzer aqueous role containing exactly the supported topology
   * @throws IllegalArgumentException when the phase is null, incomplete, or contains another species
   */
  public static void applyPhreeqcReactiveSodiumChlorideCarbonate(PhasePitzer phase) {
    if (phase == null) {
      throw new IllegalArgumentException("Pitzer phase is required");
    }
    List<String> supported = Arrays.asList("water", "CO2", "Na+", "Cl-", "H3O+", "OH-", "HCO3-", "CO3--");
    for (int component = 0; component < phase.getNumberOfComponents(); component++) {
      String name = phase.getComponent(component).getComponentName();
      if (!supported.contains(name)) {
        throw new IllegalArgumentException("Reactive PHREEQC NaCl-carbonate dataset does not cover " + name);
      }
    }

    requiredComponentIndex(phase, "water");
    int co2 = requiredComponentIndex(phase, "CO2");
    int sodium = requiredComponentIndex(phase, "Na+");
    int chloride = requiredComponentIndex(phase, "Cl-");
    int hydronium = requiredComponentIndex(phase, "H3O+");
    int hydroxide = requiredComponentIndex(phase, "OH-");
    int bicarbonate = requiredComponentIndex(phase, "HCO3-");
    int carbonate = requiredComponentIndex(phase, "CO3--");
    requireComponentCharge(phase, sodium, 1.0);
    requireComponentCharge(phase, chloride, -1.0);
    requireComponentCharge(phase, hydronium, 1.0);
    requireComponentCharge(phase, hydroxide, -1.0);
    requireComponentCharge(phase, bicarbonate, -1.0);
    requireComponentCharge(phase, carbonate, -2.0);

    List<Integer> ions = Arrays.asList(sodium, chloride, hydronium, hydroxide, bicarbonate, carbonate);
    List<Integer> neutrals = Collections.singletonList(co2);
    PhreeqcPitzerParameterCatalog catalog = PhreeqcPitzerParameterCatalog.getInstance();

    phase.setParameterDatasetId(PHREEQC_REACTIVE_NACL_CARBONATE_ID);
    phase.setExcludeHydrocarbonsFromNeutralPitzerTopology(false);
    applyExactSourceIonRows(phase, catalog, ions, null);
    applyExactSourceNeutralRows(phase, catalog, ions, neutrals, null);
    phase.enablePhreeqcCommonIonTerms();
    phase.markManualParameterDatasetLoaded();
    // MEG is not in the PHREEQC catalog; its rows come from the NeqSim MEG dataset.
    PitzerMegParameters.apply(phase);
    phase.requireCompletePitzerParameterCoverage();
    phase.requireCompletePitzerReactionParameterCoverage();
    phase.requireCompleteNeutralPitzerParameterCoverage();
  }

  /**
   * Applies PHREEQC Na/K/Ca/Mg chloride and CO2 lambda rows with caller-supplied constant zeta values.
   *
   * <p>
   * The bundled source has no explicit CO2-cation-Cl zeta rows. This method never supplies those missing values:
   * callers must provide a finite value for every present cation, keyed by NeqSim ion name. A caller may explicitly
   * adopt zero as a screening assumption, which is not an experimentally fitted interaction. All binary, theta, psi and
   * lambda coefficients come from the pinned public-domain catalog without refitting. This is a manual, unqualified
   * dataset; ordinary automatic catalog selection and its fail-closed policy are unchanged. Only water, CO2 and these
   * four chloride salts are supported. Mixtures containing both K+ and Mg++ also lack a source theta row and require
   * the overload with an explicit potassium-magnesium theta coefficient. Call on a fresh system after adding all
   * components, before flashing or defining custom interaction families. This method overwrites the named rows, not
   * unrelated custom interaction terms.
   * </p>
   *
   * @param phase Pitzer aqueous role
   * @param co2ChlorideZeta constant zeta for each present cation (Na+, K+, Ca++, Mg++)
   * @throws IllegalArgumentException for unsupported species, missing source rows or missing supplied zeta
   */
  public static void applyPhreeqcCo2ChlorideParameters(PhasePitzer phase, Map<String, Double> co2ChlorideZeta) {
    applyCo2ChlorideParameters(phase, co2ChlorideZeta, null);
  }

  /**
   * Applies the chloride dataset with an explicit coefficient for the missing K+-Mg++ theta row.
   *
   * <p>
   * The supplied constant is used only when both ions are present. Like the supplied zeta values, a zero theta is an
   * explicit screening assumption, not a fitted coefficient or a qualification of mixed brines.
   * </p>
   *
   * @param phase Pitzer aqueous role
   * @param co2ChlorideZeta constant zeta for each present cation
   * @param potassiumMagnesiumTheta finite constant K+-Mg++ theta in kg/mol
   * @see #applyPhreeqcCo2ChlorideParameters(PhasePitzer, Map)
   */
  public static void applyPhreeqcCo2ChlorideParameters(PhasePitzer phase, Map<String, Double> co2ChlorideZeta,
      double potassiumMagnesiumTheta) {
    if (!Double.isFinite(potassiumMagnesiumTheta)) {
      throw new IllegalArgumentException("Supply a finite explicit K+-Mg++ theta coefficient");
    }
    applyCo2ChlorideParameters(phase, co2ChlorideZeta, potassiumMagnesiumTheta);
  }

  private static void applyCo2ChlorideParameters(PhasePitzer phase, Map<String, Double> co2ChlorideZeta,
      Double potassiumMagnesiumTheta) {
    if (phase == null || co2ChlorideZeta == null) {
      throw new IllegalArgumentException("Pitzer phase and explicit CO2-chloride zeta values are required");
    }
    int co2 = requiredComponentIndex(phase, "CO2");
    int chloride = requiredComponentIndex(phase, "Cl-");
    List<Integer> ions = new ArrayList<Integer>();
    List<Integer> cations = new ArrayList<Integer>();
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      String name = phase.getComponent(i).getComponentName();
      if ("water".equals(name) || "CO2".equals(name)) {
        continue;
      }
      if (!Arrays.asList("Na+", "K+", "Ca++", "Mg++", "Cl-").contains(name)) {
        throw new IllegalArgumentException("CO2-chloride dataset does not cover " + name);
      }
      ions.add(i);
      if (phase.getComponent(i).getIonicCharge() > 0.0) {
        Double zeta = co2ChlorideZeta.get(name);
        if (zeta == null || !Double.isFinite(zeta)) {
          throw new IllegalArgumentException("Supply an explicit CO2-" + name + "-Cl- zeta coefficient");
        }
        cations.add(i);
      }
    }
    if (cations.isEmpty()) {
      throw new IllegalArgumentException("CO2-chloride dataset requires at least one supported cation");
    }
    PhreeqcPitzerParameterCatalog catalog = PhreeqcPitzerParameterCatalog.getInstance();
    validateCatalogTopology(phase, catalog, ions, Collections.<Integer>emptyList(), potassiumMagnesiumTheta);
    catalog.require(PhreeqcPitzerParameterCatalog.Family.LAMBDA, "CO2", "CO2");
    for (int ion : ions) {
      catalog.require(PhreeqcPitzerParameterCatalog.Family.LAMBDA, "CO2", phase.getComponent(ion).getComponentName());
    }
    // Validate every required row before changing the named parameter families.
    phase.setParameterDatasetId(
        potassiumMagnesiumTheta == null ? PHREEQC_CO2_CHLORIDE_USER_ZETA_ID : PHREEQC_CO2_CHLORIDE_USER_THETA_ZETA_ID);
    phase.setExcludeHydrocarbonsFromNeutralPitzerTopology(false);
    applyCatalogIonRows(phase, catalog, ions, potassiumMagnesiumTheta);
    phase.setLambdaTemperatureCoefficients(co2, co2, PHREEQC_REFERENCE_TEMPERATURE_K,
        catalog.require(PhreeqcPitzerParameterCatalog.Family.LAMBDA, "CO2", "CO2"));
    for (int ion : ions) {
      phase.setLambdaTemperatureCoefficients(co2, ion, PHREEQC_REFERENCE_TEMPERATURE_K, catalog
          .require(PhreeqcPitzerParameterCatalog.Family.LAMBDA, "CO2", phase.getComponent(ion).getComponentName()));
    }
    for (int cation : cations) {
      phase.setZetaTemperatureCoefficients(co2, cation, chloride, PHREEQC_REFERENCE_TEMPERATURE_K,
          new double[] {co2ChlorideZeta.get(phase.getComponent(cation).getComponentName()), 0, 0, 0, 0, 0});
    }
    phase.enablePhreeqcCommonIonTerms();
    phase.markManualParameterDatasetLoaded();
  }

  /**
   * Exact source identity for the public-domain PHREEQC CO2-Na2SO4 subset.
   */
  public static final String PHREEQC_CO2_NA2SO4_ID = "usgs-phreeqc-pitzer-b0b3be767158ccc3322d2c816625cf470045e67e-co2-na2so4-v1";

  /** Exact source identity for the public-domain PHREEQC Na-K-Cl subset. */
  public static final String PHREEQC_NA_K_CL_ID = "usgs-phreeqc-pitzer-b0b3be767158ccc3322d2c816625cf470045e67e-na-k-cl-v1";

  /** Exact source identity for the bundled public-domain PHREEQC Pitzer interaction catalog. */
  public static final String PHREEQC_PITZER_CATALOG_ID = "usgs-phreeqc-pitzer-b0b3be767158ccc3322d2c816625cf470045e67e-catalog-v1";

  /** Reference temperature of the PHREEQC six-term functions, in K. */
  public static final double PHREEQC_REFERENCE_TEMPERATURE_K = 298.15;

  /**
   * Lower temperature of the independent CO2-Na2SO4 experimental trend validation, in K.
   *
   * <p>
   * This is not a generic extrapolation limit for every PHREEQC row.
   * </p>
   */
  public static final double CO2_NA2SO4_VALIDATION_MIN_TEMPERATURE_K = 303.15;

  /**
   * Upper temperature of both the PHREEQC CO2-CO2 row comment and independent CO2-Na2SO4 experimental validation, in K.
   */
  public static final double CO2_NA2SO4_VALIDATION_MAX_TEMPERATURE_K = 423.15;

  /** Lowest independently validated Na2SO4 molality, in mol/kg water. */
  public static final double CO2_NA2SO4_VALIDATION_MIN_SALT_MOLALITY = 1.0;

  /** Highest independently validated Na2SO4 molality, in mol/kg water. */
  public static final double CO2_NA2SO4_VALIDATION_MAX_SALT_MOLALITY = 2.0;

  /** Lowest temperature checked against independent IPhreeqc Na-K-Cl calculations, in K. */
  public static final double NA_K_CL_VALIDATION_MIN_TEMPERATURE_K = 298.15;

  /** Highest temperature checked against independent IPhreeqc Na-K-Cl calculations, in K. */
  public static final double NA_K_CL_VALIDATION_MAX_TEMPERATURE_K = 423.15;

  /** Lowest total chloride molality checked for the Na-K-Cl subset, in mol/kg water. */
  public static final double NA_K_CL_VALIDATION_MIN_CHLORIDE_MOLALITY = 0.1;

  /** Highest total chloride molality checked for the Na-K-Cl subset, in mol/kg water. */
  public static final double NA_K_CL_VALIDATION_MAX_CHLORIDE_MOLALITY = 3.0;

  /** Lowest independently checked binary CaCl2 or MgCl2 molality, in mol/kg water. */
  public static final double CA_MG_CL_SO4_BINARY_VALIDATION_MIN_MOLALITY = 0.1;

  /** Highest independently checked binary CaCl2 or MgCl2 molality, in mol/kg water. */
  public static final double CA_MG_CL_SO4_BINARY_VALIDATION_MAX_MOLALITY = 2.0;

  /** Lowest temperature in the independent SrCl2 ThermoML validation matrix, in K. */
  public static final double SR_CL_BINARY_VALIDATION_MIN_TEMPERATURE_K = 283.15;

  /** Highest temperature in the independent SrCl2 ThermoML validation matrix, in K. */
  public static final double SR_CL_BINARY_VALIDATION_MAX_TEMPERATURE_K = 333.15;

  /** Lowest SrCl2 molality in the independent ThermoML validation matrix, in mol/kg water. */
  public static final double SR_CL_BINARY_VALIDATION_MIN_MOLALITY = 0.01;

  /** Highest SrCl2 molality in the independent ThermoML validation matrix, in mol/kg water. */
  public static final double SR_CL_BINARY_VALIDATION_MAX_MOLALITY = 3.52;

  /** Lowest total formula-unit molality in the checked CaCl2-MgCl2 validation matrix. */
  public static final double CA_MG_CL_MIXTURE_VALIDATION_MIN_TOTAL_MOLALITY = 0.548;

  /** Highest total formula-unit molality in the checked CaCl2-MgCl2 validation matrix. */
  public static final double CA_MG_CL_MIXTURE_VALIDATION_MAX_TOTAL_MOLALITY = 2.161;

  /** Lowest CaCl2 fraction of total salt in the checked CaCl2-MgCl2 validation matrix. */
  public static final double CA_MG_CL_MIXTURE_VALIDATION_MIN_CALCIUM_FRACTION = 0.25;

  /** Highest CaCl2 fraction of total salt in the checked CaCl2-MgCl2 validation matrix. */
  public static final double CA_MG_CL_MIXTURE_VALIDATION_MAX_CALCIUM_FRACTION = 0.75;

  /** Boundary tolerance for fractions reconstructed from the rounded mixed-chloride fixture. */
  private static final double CA_MG_CL_MIXTURE_CALCIUM_FRACTION_TOLERANCE = 1.0e-12;

  /** Lowest total formula-unit molality in the mixed MgCl2-MgSO4 water-activity evidence. */
  public static final double MG_CL_SO4_WATER_ACTIVITY_VALIDATION_MIN_TOTAL_MOLALITY = 0.35;

  /** Highest total formula-unit molality in the mixed MgCl2-MgSO4 water-activity evidence. */
  public static final double MG_CL_SO4_WATER_ACTIVITY_VALIDATION_MAX_TOTAL_MOLALITY = 3.80;

  private static final double MG_CL_SO4_IONIC_STRENGTH_FRACTION_TOLERANCE = 3.0e-3;
  private static final double MG_CL_SO4_MOLALITY_BOUNDARY_TOLERANCE = 1.0e-12;

  /** Utility class. */
  private PitzerParameterDatasets() {
  }

  /**
   * Applies the exact public-domain PHREEQC CO2-Na2SO4 parameter subset audited at commit
   * {@code b0b3be767158ccc3322d2c816625cf470045e67e}, database blob {@code 324f852784be84650b77bd7f07f8316aafd8188b}.
   *
   * <p>
   * The configured molality-scale families are Na+/SO4-- beta0, beta1, and Cphi (PHREEQC C0); CO2/CO2, CO2/Na+, and
   * CO2/SO4-- lambda; and CO2/Na+/SO4-- zeta. The 1-2 binary uses the standard alpha1=2 Pitzer branch and has no beta2
   * term. Values are passed in PHREEQC six-term order without fitting or conversion.
   * </p>
   *
   * @param phase Pitzer aqueous phase containing CO2, Na+, and SO4--
   * @throws IllegalArgumentException if a required component is absent or has the wrong charge role
   */
  public static void applyPhreeqcCo2SodiumSulfate(PhasePitzer phase) {
    if (phase == null) {
      throw new IllegalArgumentException("Pitzer phase must not be null");
    }
    int carbonDioxide = requiredComponentIndex(phase, "CO2");
    int sodium = requiredComponentIndex(phase, "Na+");
    int sulfate = requiredComponentIndex(phase, "SO4--");
    if (Math.abs(phase.getComponent(carbonDioxide).getIonicCharge()) >= 0.5
        || phase.getComponent(sodium).getIonicCharge() <= 0.0 || phase.getComponent(sulfate).getIonicCharge() >= 0.0) {
      throw new IllegalArgumentException("PHREEQC CO2-Na2SO4 dataset species have incompatible charge roles");
    }

    phase.setParameterDatasetId(PHREEQC_CO2_NA2SO4_ID);
    phase.setPhreeqcBinaryTemperatureCoefficients(sodium, sulfate, PHREEQC_REFERENCE_TEMPERATURE_K,
        new double[] {2.73e-2, 0.0, -5.8, 9.89e-3, 0.0, -1.563e5},
        new double[] {0.956, 2.663e3, 0.0, 1.158e-2, 0.0, -3.194e5},
        new double[] {3.418e-3, -384.0, 0.0, -8.451e-4, 0.0, 5.177e4});
    phase.setLambdaTemperatureCoefficients(carbonDioxide, carbonDioxide, PHREEQC_REFERENCE_TEMPERATURE_K,
        new double[] {-1.34e-2, 348.0, 0.803, 0.0, 0.0, 0.0});
    phase.setLambda(carbonDioxide, sodium, 0.085);
    phase.setLambda(carbonDioxide, sulfate, 0.075);
    phase.setZeta(carbonDioxide, sodium, sulfate, -0.015);
    phase.enablePhreeqcCommonIonTerms();
    phase.markManualParameterDatasetLoaded();
  }

  /**
   * Applies the coherent public-domain PHREEQC Na-K-Cl parameter subset audited at commit
   * {@code b0b3be767158ccc3322d2c816625cf470045e67e}, database blob {@code 324f852784be84650b77bd7f07f8316aafd8188b}.
   *
   * <p>
   * The subset contains the complete binary {@code B0}, {@code B1}, and {@code C0} six-term temperature functions for
   * Na+/Cl- and K+/Cl-, the K+/Na+ {@code theta} interaction, and the Cl-/K+/Na+ {@code psi} six-term function. PHREEQC
   * {@code C0} maps directly to NeqSim {@code Cphi} before the common charge normalization. Both binaries use
   * {@code alpha1=2}; neither has a {@code B2} term. Values are passed without fitting, scale conversion, or mixing
   * with the legacy NeqSim dataset.
   * </p>
   *
   * @param phase Pitzer aqueous phase containing Na+, K+, and Cl-
   * @throws IllegalArgumentException if a required component is absent or has the wrong charge role
   */
  public static void applyPhreeqcSodiumPotassiumChloride(PhasePitzer phase) {
    if (phase == null) {
      throw new IllegalArgumentException("Pitzer phase must not be null");
    }
    int sodium = requiredComponentIndex(phase, "Na+");
    int potassium = requiredComponentIndex(phase, "K+");
    int chloride = requiredComponentIndex(phase, "Cl-");
    if (phase.getComponent(sodium).getIonicCharge() <= 0.0 || phase.getComponent(potassium).getIonicCharge() <= 0.0
        || phase.getComponent(chloride).getIonicCharge() >= 0.0) {
      throw new IllegalArgumentException("PHREEQC Na-K-Cl dataset species have incompatible charge roles");
    }

    phase.setParameterDatasetId(PHREEQC_NA_K_CL_ID);
    phase.setPhreeqcBinaryTemperatureCoefficients(sodium, chloride, PHREEQC_REFERENCE_TEMPERATURE_K,
        new double[] {7.534e-2, 9598.4, 35.48, -5.8731e-2, 1.798e-5, -5.0e5},
        new double[] {0.2769, 1.377e4, 46.8, -6.9512e-2, 2.0e-5, -7.4823e5},
        new double[] {1.48e-3, -120.5, -0.2081, 0.0, 1.166e-7, 11121.0});
    phase.setPhreeqcBinaryTemperatureCoefficients(potassium, chloride, PHREEQC_REFERENCE_TEMPERATURE_K,
        new double[] {0.04808, -758.48, -4.7062, 0.010072, -3.7599e-6, 0.0},
        new double[] {0.2168, 0.0, -6.895, 2.262e-2, -9.293e-6, -1.0e5},
        new double[] {-7.88e-4, 91.27, 0.58643, -1.298e-3, 4.9567e-7, 0.0});
    phase.setThetaTemperatureCoefficients(potassium, sodium, PHREEQC_REFERENCE_TEMPERATURE_K,
        new double[] {-0.012, 0.0, 0.0, 0.0, 0.0, 0.0});
    phase.setPsiTemperatureCoefficients(potassium, sodium, chloride, PHREEQC_REFERENCE_TEMPERATURE_K,
        new double[] {-0.0015, 0.0, 0.0, 1.8e-5, 0.0, 0.0});
    phase.enablePhreeqcCommonIonTerms();
    phase.markManualParameterDatasetLoaded();
  }

  /**
   * Tries to apply every explicit PHREEQC row required by the active aqueous topology.
   *
   * <p>
   * Validation completes before any phase mutation. Hydrocarbons are excluded because they remain on the EOS gas/oil
   * role phases; non-hydrocarbon aqueous neutrals still require complete lambda and zeta coverage. A missing source row
   * returns {@code false}, allowing the caller to retain the legacy single-salt dataset. Mixed legacy topologies still
   * fail through the ordinary coverage gate rather than receiving silent zero interactions.
   * </p>
   *
   * @param phase Pitzer aqueous role
   * @return {@code true} when the complete source topology was found and applied
   */
  public static boolean tryApplyCompletePhreeqcPitzerCatalog(PhasePitzer phase) {
    if (phase == null) {
      throw new IllegalArgumentException("Pitzer phase must not be null");
    }
    PhreeqcPitzerParameterCatalog catalog = PhreeqcPitzerParameterCatalog.getInstance();
    List<Integer> ions = activeIons(phase);
    if (ions.isEmpty()) {
      return false;
    }
    List<Integer> neutrals = activeAqueousNeutrals(phase, true);
    try {
      validateCatalogTopology(phase, catalog, ions, neutrals);
    } catch (IllegalArgumentException missingSourceRow) {
      if (missingSourceRow.getMessage() != null && missingSourceRow.getMessage().contains("no explicit")) {
        return false;
      }
      throw missingSourceRow;
    }
    phase.setExcludeHydrocarbonsFromNeutralPitzerTopology(true);
    applyValidatedCatalog(phase, catalog, ions, neutrals);
    return true;
  }

  /**
   * Lists all explicit source rows missing from the automatic PHREEQC catalog candidate.
   *
   * <p>
   * This read-only preflight uses the same topology traversal as catalog selection, including neutral lambda and zeta
   * requirements and the automatic EOS-hydrocarbon exclusion. It neither selects a dataset nor runs a flash. Call
   * {@code init(0)} after changing the system composition before auditing the aqueous role. An empty list establishes
   * only source-row coverage; it does not qualify activities, mineral equilibria, or the current temperature and
   * pressure. Optional beta2/alpha rows and higher-order neutral families are not required by automatic selection.
   * </p>
   *
   * @param phase aqueous Pitzer role phase
   * @return immutable sorted entries in the form {@code FAMILY:[sorted species names]}
   * @throws IllegalArgumentException if the phase is null
   */
  public static List<String> getMissingPhreeqcPitzerCatalogRows(PhasePitzer phase) {
    if (phase == null) {
      throw new IllegalArgumentException("Pitzer phase must not be null");
    }
    List<String> missing = new ArrayList<String>();
    validateCatalogTopology(phase, PhreeqcPitzerParameterCatalog.getInstance(), activeIons(phase),
        activeAqueousNeutrals(phase, true), null, missing);
    Collections.sort(missing);
    return Collections.unmodifiableList(missing);
  }

  /**
   * Applies every explicit PHREEQC Pitzer row required by the phase's active species topology.
   *
   * <p>
   * The exact public-domain source catalog is loaded lazily. Opposite-sign ion pairs require explicit {@code B0},
   * {@code B1}, and {@code C0} rows; same-sign pairs require {@code THETA}; mixed-ion triples require {@code PSI}; and
   * active neutral solutes require all applicable {@code LAMBDA} and {@code ZETA} rows. An absent required row fails
   * before the phase is mutated. {@code B2} is applied when explicitly present, including PHREEQC's 2-1 CaCl2 term.
   * Thus catalog breadth never turns an unqualified omitted coefficient into a silent zero.
   * </p>
   *
   * @param phase Pitzer aqueous phase whose active species define the requested catalog subset
   * @throws IllegalArgumentException if a required explicit source row is absent
   */
  public static void applyCompletePhreeqcPitzerCatalog(PhasePitzer phase) {
    if (phase == null) {
      throw new IllegalArgumentException("Pitzer phase must not be null");
    }
    PhreeqcPitzerParameterCatalog catalog = PhreeqcPitzerParameterCatalog.getInstance();
    List<Integer> ions = activeIons(phase);
    List<Integer> neutrals = activeAqueousNeutrals(phase, false);
    phase.setExcludeHydrocarbonsFromNeutralPitzerTopology(false);
    validateCatalogTopology(phase, catalog, ions, neutrals);
    applyValidatedCatalog(phase, catalog, ions, neutrals);
  }

  /**
   * Applies the complete Ca-Mg-Cl-SO4 family from the bundled PHREEQC catalog.
   *
   * @param phase aqueous Pitzer phase containing Ca++, Mg++, Cl-, and SO4--
   */
  public static void applyPhreeqcCalciumMagnesiumChlorideSulfate(PhasePitzer phase) {
    if (phase == null) {
      throw new IllegalArgumentException("Pitzer phase must not be null");
    }
    int calcium = requiredComponentIndex(phase, "Ca++");
    int magnesium = requiredComponentIndex(phase, "Mg++");
    int chloride = requiredComponentIndex(phase, "Cl-");
    int sulfate = requiredComponentIndex(phase, "SO4--");
    if (phase.getComponent(calcium).getIonicCharge() < 1.5 || phase.getComponent(magnesium).getIonicCharge() < 1.5
        || phase.getComponent(chloride).getIonicCharge() > -0.5
        || phase.getComponent(sulfate).getIonicCharge() > -1.5) {
      throw new IllegalArgumentException("PHREEQC Ca-Mg-Cl-SO4 dataset species have incompatible charge roles");
    }
    applyCompletePhreeqcPitzerCatalog(phase);
  }

  private static List<Integer> activeIons(PhasePitzer phase) {
    List<Integer> ions = new ArrayList<Integer>();
    for (int component = 0; component < phase.getNumberOfComponents(); component++) {
      if (phase.getComponent(component).getNumberOfMolesInPhase() > 1.0e-20
          && Math.abs(phase.getComponent(component).getIonicCharge()) >= 0.5) {
        ions.add(component);
      }
    }
    return ions;
  }

  private static List<Integer> activeAqueousNeutrals(PhasePitzer phase, boolean excludeHydrocarbons) {
    List<Integer> neutrals = new ArrayList<Integer>();
    for (int component = 0; component < phase.getNumberOfComponents(); component++) {
      if (phase.getComponent(component).getNumberOfMolesInPhase() <= 1.0e-20
          || Math.abs(phase.getComponent(component).getIonicCharge()) >= 0.5
          || "water".equalsIgnoreCase(phase.getComponent(component).getComponentName())
          || PitzerMegParameters.isMeg(phase.getComponent(component))
          || (excludeHydrocarbons && isHydrocarbonForAutomaticCatalog(phase.getComponent(component)))) {
        continue;
      }
      neutrals.add(component);
    }
    return neutrals;
  }

  /**
   * Identifies EOS-role hydrocarbons without relying only on the mutable component-type flag.
   *
   * <p>
   * Normal database components such as methane can retain component type {@code normal} in a GE phase. Their molecular
   * formula remains an unambiguous discriminator: a pure hydrocarbon contains carbon and hydrogen only. Explicit
   * neutral Pitzer datasets are unaffected; this helper is used only by automatic catalog selection.
   * </p>
   */
  static boolean isHydrocarbonForAutomaticCatalog(neqsim.thermo.component.ComponentInterface component) {
    if (component.isHydrocarbon() || component.isIsTBPfraction()) {
      return true;
    }
    String formula = component.getFormulae();
    if (formula == null || formula.isEmpty()) {
      return false;
    }
    boolean carbon = false;
    boolean hydrogen = false;
    for (int index = 0; index < formula.length(); index++) {
      char character = formula.charAt(index);
      if (character == 'C') {
        carbon = true;
      } else if (character == 'H') {
        hydrogen = true;
      } else if (!Character.isDigit(character)) {
        return false;
      }
    }
    return carbon && hydrogen;
  }

  private static void applyValidatedCatalog(PhasePitzer phase, PhreeqcPitzerParameterCatalog catalog,
      List<Integer> ions, List<Integer> neutrals) {
    phase.setParameterDatasetId(PHREEQC_PITZER_CATALOG_ID);
    applyCatalogIonRows(phase, catalog, ions);
    applyCatalogNeutralRows(phase, catalog, ions, neutrals);
    phase.enablePhreeqcCommonIonTerms();
    phase.markManualParameterDatasetLoaded();
    // MEG is not in the PHREEQC catalog; its rows come from the NeqSim MEG dataset.
    PitzerMegParameters.apply(phase);
    phase.requireCompletePitzerParameterCoverage();
    phase.requireCompleteNeutralPitzerParameterCoverage();
  }

  private static void validateCatalogTopology(PhasePitzer phase, PhreeqcPitzerParameterCatalog catalog,
      List<Integer> ions, List<Integer> neutrals) {
    validateCatalogTopology(phase, catalog, ions, neutrals, null);
  }

  private static void validateCatalogTopology(PhasePitzer phase, PhreeqcPitzerParameterCatalog catalog,
      List<Integer> ions, List<Integer> neutrals, Double potassiumMagnesiumTheta) {
    validateCatalogTopology(phase, catalog, ions, neutrals, potassiumMagnesiumTheta, null);
  }

  /**
   * Traverses the selection requirements, either failing fast or collecting every absent source row.
   *
   * @param phase aqueous phase
   * @param catalog immutable source catalog
   * @param ions active ion indexes
   * @param neutrals active aqueous neutral indexes
   * @param potassiumMagnesiumTheta optional explicit compatibility override
   * @param missing optional diagnostic collector; null preserves fail-fast selection
   */
  private static void validateCatalogTopology(PhasePitzer phase, PhreeqcPitzerParameterCatalog catalog,
      List<Integer> ions, List<Integer> neutrals, Double potassiumMagnesiumTheta, List<String> missing) {
    for (int first = 0; first < ions.size(); first++) {
      int firstIndex = ions.get(first);
      for (int second = first + 1; second < ions.size(); second++) {
        int secondIndex = ions.get(second);
        String firstName = phase.getComponent(firstIndex).getComponentName();
        String secondName = phase.getComponent(secondIndex).getComponentName();
        if (phase.getComponent(firstIndex).getIonicCharge() * phase.getComponent(secondIndex).getIonicCharge() < 0.0) {
          requireCatalogRow(catalog, missing, PhreeqcPitzerParameterCatalog.Family.B0, firstName, secondName);
          requireCatalogRow(catalog, missing, PhreeqcPitzerParameterCatalog.Family.B1, firstName, secondName);
          requireCatalogRow(catalog, missing, PhreeqcPitzerParameterCatalog.Family.C0, firstName, secondName);
        } else {
          if (missing == null) {
            catalogTheta(catalog, firstName, secondName, potassiumMagnesiumTheta);
          } else {
            requireCatalogRow(catalog, missing, PhreeqcPitzerParameterCatalog.Family.THETA, firstName, secondName);
          }
        }
      }
    }
    validateCatalogPsiTopology(phase, catalog, ions, missing);
    for (int neutralPosition = 0; neutralPosition < neutrals.size(); neutralPosition++) {
      int neutral = neutrals.get(neutralPosition);
      String neutralName = phase.getComponent(neutral).getComponentName();
      for (int second = neutralPosition; second < neutrals.size(); second++) {
        requireCatalogRow(catalog, missing, PhreeqcPitzerParameterCatalog.Family.LAMBDA, neutralName,
            phase.getComponent(neutrals.get(second)).getComponentName());
      }
      for (int ion : ions) {
        requireCatalogRow(catalog, missing, PhreeqcPitzerParameterCatalog.Family.LAMBDA, neutralName,
            phase.getComponent(ion).getComponentName());
      }
      for (int cation : ions) {
        if (phase.getComponent(cation).getIonicCharge() <= 0.0) {
          continue;
        }
        for (int anion : ions) {
          if (phase.getComponent(anion).getIonicCharge() < 0.0) {
            requireCatalogRow(catalog, missing, PhreeqcPitzerParameterCatalog.Family.ZETA, neutralName,
                phase.getComponent(cation).getComponentName(), phase.getComponent(anion).getComponentName());
          }
        }
      }
    }
  }

  /**
   * Checks all distinct mixed-charge triples for a source psi row.
   *
   * @param phase aqueous phase
   * @param catalog source catalog
   * @param ions active ion indexes
   * @param missing optional diagnostic collector
   */
  private static void validateCatalogPsiTopology(PhasePitzer phase, PhreeqcPitzerParameterCatalog catalog,
      List<Integer> ions, List<String> missing) {
    for (int first = 0; first < ions.size(); first++) {
      for (int second = first + 1; second < ions.size(); second++) {
        for (int third = second + 1; third < ions.size(); third++) {
          int firstIndex = ions.get(first);
          int secondIndex = ions.get(second);
          int thirdIndex = ions.get(third);
          int positives = (phase.getComponent(firstIndex).getIonicCharge() > 0.0 ? 1 : 0)
              + (phase.getComponent(secondIndex).getIonicCharge() > 0.0 ? 1 : 0)
              + (phase.getComponent(thirdIndex).getIonicCharge() > 0.0 ? 1 : 0);
          if (positives == 1 || positives == 2) {
            requireCatalogRow(catalog, missing, PhreeqcPitzerParameterCatalog.Family.PSI,
                phase.getComponent(firstIndex).getComponentName(), phase.getComponent(secondIndex).getComponentName(),
                phase.getComponent(thirdIndex).getComponentName());
          }
        }
      }
    }
  }

  /**
   * Checks one source row without treating an omitted row as an explicitly defined zero.
   *
   * @param catalog source catalog
   * @param missing collector, or null to retain the existing fail-fast exception
   * @param family required interaction family
   * @param species species names in NeqSim notation
   */
  private static void requireCatalogRow(PhreeqcPitzerParameterCatalog catalog, List<String> missing,
      PhreeqcPitzerParameterCatalog.Family family, String... species) {
    if (missing == null) {
      catalog.require(family, species);
    } else if (catalog.find(family, species) == null) {
      String[] sorted = species.clone();
      Arrays.sort(sorted);
      missing.add(family.name() + ":" + Arrays.toString(sorted));
    }
  }

  private static void applyCatalogIonRows(PhasePitzer phase, PhreeqcPitzerParameterCatalog catalog,
      List<Integer> ions) {
    applyCatalogIonRows(phase, catalog, ions, null);
  }

  private static double[] catalogTheta(PhreeqcPitzerParameterCatalog catalog, String first, String second,
      Double potassiumMagnesiumTheta) {
    if (potassiumMagnesiumTheta != null
        && (("K+".equals(first) && "Mg++".equals(second)) || ("Mg++".equals(first) && "K+".equals(second)))) {
      return new double[] {potassiumMagnesiumTheta, 0, 0, 0, 0, 0};
    }
    return catalog.require(PhreeqcPitzerParameterCatalog.Family.THETA, first, second);
  }

  private static void applyCatalogIonRows(PhasePitzer phase, PhreeqcPitzerParameterCatalog catalog, List<Integer> ions,
      Double potassiumMagnesiumTheta) {
    for (int first = 0; first < ions.size(); first++) {
      int firstIndex = ions.get(first);
      for (int second = first + 1; second < ions.size(); second++) {
        int secondIndex = ions.get(second);
        String firstName = phase.getComponent(firstIndex).getComponentName();
        String secondName = phase.getComponent(secondIndex).getComponentName();
        if (phase.getComponent(firstIndex).getIonicCharge() * phase.getComponent(secondIndex).getIonicCharge() < 0.0) {
          phase.setPhreeqcBinaryTemperatureCoefficients(firstIndex, secondIndex, PHREEQC_REFERENCE_TEMPERATURE_K,
              catalog.require(PhreeqcPitzerParameterCatalog.Family.B0, firstName, secondName),
              catalog.require(PhreeqcPitzerParameterCatalog.Family.B1, firstName, secondName),
              catalog.require(PhreeqcPitzerParameterCatalog.Family.C0, firstName, secondName));
          double[] beta2 = catalog.find(PhreeqcPitzerParameterCatalog.Family.B2, firstName, secondName);
          if (beta2 != null) {
            phase.setBeta2TemperatureCoefficients(firstIndex, secondIndex, PHREEQC_REFERENCE_TEMPERATURE_K, beta2);
          }
        } else {
          phase.setThetaTemperatureCoefficients(firstIndex, secondIndex, PHREEQC_REFERENCE_TEMPERATURE_K,
              catalogTheta(catalog, firstName, secondName, potassiumMagnesiumTheta));
        }
      }
    }
    for (int first = 0; first < ions.size(); first++) {
      for (int second = first + 1; second < ions.size(); second++) {
        for (int third = second + 1; third < ions.size(); third++) {
          int firstIndex = ions.get(first);
          int secondIndex = ions.get(second);
          int thirdIndex = ions.get(third);
          int positives = (phase.getComponent(firstIndex).getIonicCharge() > 0.0 ? 1 : 0)
              + (phase.getComponent(secondIndex).getIonicCharge() > 0.0 ? 1 : 0)
              + (phase.getComponent(thirdIndex).getIonicCharge() > 0.0 ? 1 : 0);
          if (positives == 1 || positives == 2) {
            int sameFirst;
            int sameSecond;
            int opposite;
            if (phase.getComponent(firstIndex).getIonicCharge()
                * phase.getComponent(secondIndex).getIonicCharge() > 0.0) {
              sameFirst = firstIndex;
              sameSecond = secondIndex;
              opposite = thirdIndex;
            } else if (phase.getComponent(firstIndex).getIonicCharge()
                * phase.getComponent(thirdIndex).getIonicCharge() > 0.0) {
              sameFirst = firstIndex;
              sameSecond = thirdIndex;
              opposite = secondIndex;
            } else {
              sameFirst = secondIndex;
              sameSecond = thirdIndex;
              opposite = firstIndex;
            }
            phase.setPsiTemperatureCoefficients(sameFirst, sameSecond, opposite, PHREEQC_REFERENCE_TEMPERATURE_K,
                catalog.require(PhreeqcPitzerParameterCatalog.Family.PSI,
                    phase.getComponent(firstIndex).getComponentName(),
                    phase.getComponent(secondIndex).getComponentName(),
                    phase.getComponent(thirdIndex).getComponentName()));
          }
        }
      }
    }
  }

  private static void applyCatalogNeutralRows(PhasePitzer phase, PhreeqcPitzerParameterCatalog catalog,
      List<Integer> ions, List<Integer> neutrals) {
    for (int neutralPosition = 0; neutralPosition < neutrals.size(); neutralPosition++) {
      int neutral = neutrals.get(neutralPosition);
      String neutralName = phase.getComponent(neutral).getComponentName();
      for (int second = neutralPosition; second < neutrals.size(); second++) {
        int secondNeutral = neutrals.get(second);
        phase.setLambdaTemperatureCoefficients(neutral, secondNeutral, PHREEQC_REFERENCE_TEMPERATURE_K,
            catalog.require(PhreeqcPitzerParameterCatalog.Family.LAMBDA, neutralName,
                phase.getComponent(secondNeutral).getComponentName()));
      }
      for (int ion : ions) {
        phase.setLambdaTemperatureCoefficients(neutral, ion, PHREEQC_REFERENCE_TEMPERATURE_K, catalog.require(
            PhreeqcPitzerParameterCatalog.Family.LAMBDA, neutralName, phase.getComponent(ion).getComponentName()));
      }
      for (int cation : ions) {
        if (phase.getComponent(cation).getIonicCharge() <= 0.0) {
          continue;
        }
        for (int anion : ions) {
          if (phase.getComponent(anion).getIonicCharge() < 0.0) {
            phase.setZetaTemperatureCoefficients(neutral, cation, anion, PHREEQC_REFERENCE_TEMPERATURE_K,
                catalog.require(PhreeqcPitzerParameterCatalog.Family.ZETA, neutralName,
                    phase.getComponent(cation).getComponentName(), phase.getComponent(anion).getComponentName()));
          }
        }
      }
    }
  }

  /**
   * Reports whether temperature and Na2SO4 molality are inside the independent experimental validation envelope
   * recorded for this dataset subset.
   *
   * @param temperature temperature in K
   * @param sodiumSulfateMolality formula-unit molality in mol/kg water
   * @return {@code true} within the inclusive validation envelope
   */
  public static boolean isWithinCo2SodiumSulfateValidationRange(double temperature, double sodiumSulfateMolality) {
    return Double.isFinite(temperature) && Double.isFinite(sodiumSulfateMolality)
        && temperature >= CO2_NA2SO4_VALIDATION_MIN_TEMPERATURE_K
        && temperature <= CO2_NA2SO4_VALIDATION_MAX_TEMPERATURE_K
        && sodiumSulfateMolality >= CO2_NA2SO4_VALIDATION_MIN_SALT_MOLALITY
        && sodiumSulfateMolality <= CO2_NA2SO4_VALIDATION_MAX_SALT_MOLALITY;
  }

  /**
   * Reports whether a Na-K-Cl aqueous state is inside the independently checked IPhreeqc envelope.
   *
   * <p>
   * This is an implementation-comparison envelope, not a universal empirical validity claim for every composition or
   * pressure.
   * </p>
   *
   * @param temperature temperature in K
   * @param sodiumMolality sodium molality in mol/kg water
   * @param potassiumMolality potassium molality in mol/kg water
   * @param chlorideMolality chloride molality in mol/kg water
   * @return {@code true} when inputs are finite, non-negative, charge balanced, and inside the checked envelope
   */
  public static boolean isWithinSodiumPotassiumChlorideValidationRange(double temperature, double sodiumMolality,
      double potassiumMolality, double chlorideMolality) {
    if (!Double.isFinite(temperature) || !Double.isFinite(sodiumMolality) || !Double.isFinite(potassiumMolality)
        || !Double.isFinite(chlorideMolality) || sodiumMolality < 0.0 || potassiumMolality < 0.0
        || chlorideMolality < NA_K_CL_VALIDATION_MIN_CHLORIDE_MOLALITY
        || chlorideMolality > NA_K_CL_VALIDATION_MAX_CHLORIDE_MOLALITY) {
      return false;
    }
    double chargeScale = Math.max(1.0, chlorideMolality);
    return temperature >= NA_K_CL_VALIDATION_MIN_TEMPERATURE_K && temperature <= NA_K_CL_VALIDATION_MAX_TEMPERATURE_K
        && Math.abs(sodiumMolality + potassiumMolality - chlorideMolality) <= 1.0e-12 * chargeScale;
  }

  /**
   * Returns reviewed scientific qualification metadata for a named built-in dataset.
   *
   * <p>
   * Complete interaction coverage does not imply experimental qualification. In particular, the broad PHREEQC catalog
   * has exact public-domain source provenance while only named subsystems have independent experimental evidence.
   * Unknown/manual identities fail closed as {@link PitzerParameterQualification.Level#UNQUALIFIED}.
   * </p>
   *
   * @param datasetId stable dataset identity reported by {@link PhasePitzer#getParameterDatasetId()}
   * @return immutable qualification metadata
   */
  public static PitzerParameterQualification getQualification(String datasetId) {
    if (PHREEQC_SCALE_SULFATE_ID.equals(datasetId) || PHREEQC_SCALE_CARBONATE_ID.equals(datasetId)) {
      return new PitzerParameterQualification(datasetId, PitzerParameterQualification.Level.SOURCE_MAPPED,
          Arrays.asList("Explicit molal PHREEQC source conventions for opt-in single-liquid scale screening"),
          Arrays.asList("An omitted interaction contributes zero under the selected source convention",
              "Independent activity comparisons are inter-model evidence; no general mineral or pressure envelope"));
    }
    if (PHREEQC_CO2_NA2SO4_ID.equals(datasetId)) {
      return new PitzerParameterQualification(datasetId,
          PitzerParameterQualification.Level.VALIDATED_WITHIN_DECLARED_ENVELOPE,
          Arrays.asList("CO2-Na2SO4 activity, mean ionic activity, osmotic coefficient, and salting-out trend"),
          Arrays.asList("303.15-423.15 K; 1-2 mol/kg Na2SO4 for activity and water-property evidence",
              "Gas-aqueous VLE is not qualified: six held-out NIST ThermoML bubble pressures are underpredicted by 32.6-43.8%"),
          Arrays.asList(PitzerParameterQualification.ValidationTarget.AQUEOUS_ACTIVITY_COEFFICIENTS,
              PitzerParameterQualification.ValidationTarget.WATER_ACTIVITY_AND_OSMOTIC_COEFFICIENT));
    }
    if (PHREEQC_NA_K_CL_ID.equals(datasetId)) {
      return new PitzerParameterQualification(datasetId,
          PitzerParameterQualification.Level.VALIDATED_WITHIN_DECLARED_ENVELOPE,
          Arrays.asList("NaCl and KCl mean activity", "Na-K-Cl activity and water properties versus IPhreeqc"),
          Arrays.asList("298.15-423.15 K implementation matrix; mixed-salt experimental evidence remains limited"),
          Arrays.asList(PitzerParameterQualification.ValidationTarget.AQUEOUS_ACTIVITY_COEFFICIENTS,
              PitzerParameterQualification.ValidationTarget.WATER_ACTIVITY_AND_OSMOTIC_COEFFICIENT));
    }
    if (PHREEQC_AUTOMATIC_REACTIVE_CARBONATE_ID.equals(datasetId)) {
      return new PitzerParameterQualification(datasetId,
          PitzerParameterQualification.Level.PARTIALLY_EXPERIMENTALLY_VALIDATED,
          Arrays.asList("Independent IPhreeqc comparison for acidic NaCl/KCl/carbonate aqueous states",
              "Independent IPhreeqc free-species activity comparison for calcium/sulfate/bisulfate/H2S/HS states",
              "NaCl conditional carbonate dissociation comparison with Millero et al. (2007)"),
          Arrays.asList(
              "Automatic coverage uses a finite reviewed source-zero definition list, not inferred missing data",
              "Calcium/sulfur activity comparison is implementation evidence, not experimental reactive-speciation qualification",
              "No sulfate-sulfide redox, elemental sulfur, S--, H2S dimer, ion-pair or mineral reactions are added",
              "The full mixed-brine reactive-speciation, gas/oil VLE, pressure, mineral and hydrate ranges are not qualified",
              "NaCl dissociation discrepancies grow to approximately 0.22 pK at 323.15 K and 5 mol/kg; full qualification remains closed"));
    }
    if (PHREEQC_REACTIVE_NACL_CARBONATE_ID.equals(datasetId)) {
      return new PitzerParameterQualification(datasetId, PitzerParameterQualification.Level.UNQUALIFIED,
          Arrays.asList("Exact-source IPhreeqc implementation comparison for reactive NaCl-CO2-carbonate states"),
          Arrays.asList("Ten frozen 293.15/323.15 K states compare pH and water activity only",
              "One 293.15 K gas-aqueous flash checks coupled speciation and dissolved CO2",
              "No universal experimental, hydrate, mixed-salt, mineral, or extrapolation qualification"));
    }
    if (PHREEQC_PITZER_CATALOG_ID.equals(datasetId)) {
      return new PitzerParameterQualification(datasetId,
          PitzerParameterQualification.Level.PARTIALLY_EXPERIMENTALLY_VALIDATED,
          Arrays.asList("CaCl2 mean activity at 298.15 K", "MgCl2 mean activity at 298.15 K",
              "SrCl2 mean activity at 283.15-333.15 K",
              "CaCl2-MgCl2 osmotic coefficient and water activity at 298.15 K",
              "MgCl2-MgSO4 water activity at 298.15 K"),
          Arrays.asList("Other catalog species, including BaCl2, are source-mapped, not independently qualified",
              "Quaternary Ca-Mg-Cl-SO4 activity and sulfate-mineral thermodynamics remain unqualified"));
    }
    String identity = datasetId == null || datasetId.trim().isEmpty() ? "unknown" : datasetId;
    return new PitzerParameterQualification(identity, PitzerParameterQualification.Level.UNQUALIFIED,
        Collections.<String>emptyList(), Arrays.asList("No reviewed qualification record is registered"));
  }

  /**
   * Reports whether a binary CaCl2 or MgCl2 state is inside the held-out experimental envelope.
   *
   * @param temperature temperature in K
   * @param saltMolality formula-unit molality in mol/kg water
   * @return {@code true} for finite states from 0.1 to 2.0 mol/kg at 298.15 K
   */
  public static boolean isWithinCalciumMagnesiumChlorideBinaryValidationRange(double temperature, double saltMolality) {
    return Double.isFinite(temperature) && Double.isFinite(saltMolality)
        && Math.abs(temperature - PHREEQC_REFERENCE_TEMPERATURE_K) <= 1.0e-9
        && saltMolality >= CA_MG_CL_SO4_BINARY_VALIDATION_MIN_MOLALITY
        && saltMolality <= CA_MG_CL_SO4_BINARY_VALIDATION_MAX_MOLALITY;
  }

  /**
   * Reports whether an SrCl2 state is inside the independent NIST ThermoML validation envelope.
   *
   * <p>
   * The archive contains 22 values at 298.15 K from 0.01 to 3.52 mol/kg and 36 temperature-dependent values from 283.15
   * to 333.15 K at 0.01 to 0.30 mol/kg. This helper describes the enclosing rectangle; callers needing the exact
   * measured state set must consult the stored validation fixture.
   * </p>
   *
   * @param temperature temperature in K
   * @param strontiumChlorideMolality SrCl2 formula-unit molality in mol/kg water
   * @return {@code true} for finite states inside the inclusive validation envelope
   */
  public static boolean isWithinStrontiumChlorideValidationRange(double temperature, double strontiumChlorideMolality) {
    return Double.isFinite(temperature) && Double.isFinite(strontiumChlorideMolality)
        && temperature >= SR_CL_BINARY_VALIDATION_MIN_TEMPERATURE_K
        && temperature <= SR_CL_BINARY_VALIDATION_MAX_TEMPERATURE_K
        && strontiumChlorideMolality >= SR_CL_BINARY_VALIDATION_MIN_MOLALITY
        && strontiumChlorideMolality <= SR_CL_BINARY_VALIDATION_MAX_MOLALITY;
  }

  /**
   * Reports whether a mixed CaCl2-MgCl2 state is inside the independently checked isopiestic envelope.
   *
   * <p>
   * The public-domain NBS evidence covers 298.15 K, total formula-unit molality 0.548-2.161 mol/kg water, and CaCl2
   * fractions 0.25-0.75. This helper describes that rectangular evidence envelope; it does not qualify sulfate-bearing
   * mixtures or extrapolation beyond the underlying three isopiestic levels.
   * </p>
   *
   * @param temperature temperature in K
   * @param calciumChlorideMolality CaCl2 formula-unit molality in mol/kg water
   * @param magnesiumChlorideMolality MgCl2 formula-unit molality in mol/kg water
   * @return {@code true} for finite, non-negative inputs inside the checked mixed-chloride envelope
   */
  public static boolean isWithinCalciumMagnesiumChlorideMixtureValidationRange(double temperature,
      double calciumChlorideMolality, double magnesiumChlorideMolality) {
    if (!Double.isFinite(temperature) || !Double.isFinite(calciumChlorideMolality)
        || !Double.isFinite(magnesiumChlorideMolality) || calciumChlorideMolality < 0.0
        || magnesiumChlorideMolality < 0.0 || Math.abs(temperature - PHREEQC_REFERENCE_TEMPERATURE_K) > 1.0e-9) {
      return false;
    }
    double totalMolality = calciumChlorideMolality + magnesiumChlorideMolality;
    if (totalMolality < CA_MG_CL_MIXTURE_VALIDATION_MIN_TOTAL_MOLALITY
        || totalMolality > CA_MG_CL_MIXTURE_VALIDATION_MAX_TOTAL_MOLALITY) {
      return false;
    }
    double calciumFraction = calciumChlorideMolality / totalMolality;
    return calciumFraction >= CA_MG_CL_MIXTURE_VALIDATION_MIN_CALCIUM_FRACTION
        - CA_MG_CL_MIXTURE_CALCIUM_FRACTION_TOLERANCE
        && calciumFraction <= CA_MG_CL_MIXTURE_VALIDATION_MAX_CALCIUM_FRACTION
            + CA_MG_CL_MIXTURE_CALCIUM_FRACTION_TOLERANCE;
  }

  /**
   * Reports whether a mixed MgCl2-MgSO4 state is inside the independently checked water-activity envelope.
   *
   * <p>
   * The evidence contains three composition lines at MgCl2 ionic-strength fractions 0.20, 0.50, and 0.80. The
   * line-specific total formula-unit molality ranges are 0.60-2.96, 0.35-3.50, and 0.95-3.80 mol/kg water,
   * respectively. The small fraction tolerance represents the source table's two-decimal composition rounding; this
   * method does not qualify interpolation between the three composition lines.
   * </p>
   *
   * @param temperature temperature in K
   * @param magnesiumChlorideMolality MgCl2 formula-unit molality in mol/kg water
   * @param magnesiumSulfateMolality MgSO4 formula-unit molality in mol/kg water
   * @return {@code true} for finite, non-negative inputs on a checked composition line and inside its molality range
   */
  public static boolean isWithinMagnesiumChlorideSulfateWaterActivityValidationRange(double temperature,
      double magnesiumChlorideMolality, double magnesiumSulfateMolality) {
    if (!Double.isFinite(temperature) || !Double.isFinite(magnesiumChlorideMolality)
        || !Double.isFinite(magnesiumSulfateMolality) || magnesiumChlorideMolality < 0.0
        || magnesiumSulfateMolality < 0.0 || Math.abs(temperature - PHREEQC_REFERENCE_TEMPERATURE_K) > 1.0e-9) {
      return false;
    }
    double totalMolality = magnesiumChlorideMolality + magnesiumSulfateMolality;
    double ionicStrength = 3.0 * magnesiumChlorideMolality + 4.0 * magnesiumSulfateMolality;
    if (totalMolality <= 0.0 || ionicStrength <= 0.0) {
      return false;
    }
    double magnesiumChlorideIonicStrengthFraction = 3.0 * magnesiumChlorideMolality / ionicStrength;
    if (Math.abs(magnesiumChlorideIonicStrengthFraction - 0.20) <= MG_CL_SO4_IONIC_STRENGTH_FRACTION_TOLERANCE) {
      return totalMolality >= 0.60 - MG_CL_SO4_MOLALITY_BOUNDARY_TOLERANCE
          && totalMolality <= 2.96 + MG_CL_SO4_MOLALITY_BOUNDARY_TOLERANCE;
    }
    if (Math.abs(magnesiumChlorideIonicStrengthFraction - 0.50) <= MG_CL_SO4_IONIC_STRENGTH_FRACTION_TOLERANCE) {
      return totalMolality >= MG_CL_SO4_WATER_ACTIVITY_VALIDATION_MIN_TOTAL_MOLALITY
          - MG_CL_SO4_MOLALITY_BOUNDARY_TOLERANCE && totalMolality <= 3.50 + MG_CL_SO4_MOLALITY_BOUNDARY_TOLERANCE;
    }
    return Math.abs(magnesiumChlorideIonicStrengthFraction - 0.80) <= MG_CL_SO4_IONIC_STRENGTH_FRACTION_TOLERANCE
        && totalMolality >= 0.95 - MG_CL_SO4_MOLALITY_BOUNDARY_TOLERANCE
        && totalMolality <= MG_CL_SO4_WATER_ACTIVITY_VALIDATION_MAX_TOTAL_MOLALITY
            + MG_CL_SO4_MOLALITY_BOUNDARY_TOLERANCE;
  }

  private static void requireComponentCharge(PhasePitzer phase, int component, double expectedCharge) {
    double charge = phase.getComponent(component).getIonicCharge();
    if (Math.abs(charge - expectedCharge) > 1.0e-12) {
      throw new IllegalArgumentException(
          "Unexpected charge for " + phase.getComponent(component).getComponentName() + ": " + charge);
    }
  }

  /**
   * Maps NeqSim proton and redox-uncoupled sulfide identities to the pinned source names.
   *
   * @param componentName NeqSim component identity
   * @return equivalent PHREEQC aqueous identity
   */
  private static String phreeqcReactiveSourceName(String componentName) {
    if ("H3O+".equals(componentName)) {
      return "H+";
    }
    if ("H2S".equals(componentName)) {
      return "H2Sg";
    }
    return "HS-".equals(componentName) ? "HSg-" : componentName;
  }

  /**
   * Resolves a mapped source row or an explicitly reviewed zero for automatic selection.
   *
   * @param catalog pinned source catalog
   * @param sourceZeros recorded automatic definitions, or null for the established explicit compatibility mode
   * @param family parameter family
   * @param componentNames NeqSim species names
   * @return six source temperature coefficients
   */
  private static double[] exactSourceRowOrZero(PhreeqcPitzerParameterCatalog catalog, List<String> sourceZeros,
      PhreeqcPitzerParameterCatalog.Family family, String... componentNames) {
    String[] sourceNames = new String[componentNames.length];
    for (int i = 0; i < componentNames.length; i++) {
      sourceNames[i] = phreeqcReactiveSourceName(componentNames[i]);
    }
    double[] values = catalog.find(family, sourceNames);
    if (values != null) {
      return values;
    }
    if (sourceZeros == null) {
      return new double[6];
    }
    double[] declaredZero = catalog.requireReactiveCarbonate(family, sourceNames);
    Arrays.sort(sourceNames);
    sourceZeros.add(family + ":" + String.join("|", sourceNames));
    return declaredZero;
  }

  /**
   * Configures binary and mixed-ion terms using the selected source-definition policy.
   *
   * @param phase target aqueous role
   * @param catalog pinned catalog
   * @param ions declared ionic component indexes
   * @param sourceZeros automatic source-zero audit, or null for the explicit compatibility mode
   */
  private static void applyExactSourceIonRows(PhasePitzer phase, PhreeqcPitzerParameterCatalog catalog,
      List<Integer> ions, List<String> sourceZeros) {
    for (int firstPosition = 0; firstPosition < ions.size(); firstPosition++) {
      int first = ions.get(firstPosition);
      for (int secondPosition = firstPosition + 1; secondPosition < ions.size(); secondPosition++) {
        int second = ions.get(secondPosition);
        String firstName = phase.getComponent(first).getComponentName();
        String secondName = phase.getComponent(second).getComponentName();
        if (phase.getComponent(first).getIonicCharge() * phase.getComponent(second).getIonicCharge() < 0.0) {
          phase.setPhreeqcBinaryTemperatureCoefficients(first, second, PHREEQC_REFERENCE_TEMPERATURE_K,
              exactSourceRowOrZero(catalog, sourceZeros, PhreeqcPitzerParameterCatalog.Family.B0, firstName,
                  secondName),
              exactSourceRowOrZero(catalog, sourceZeros, PhreeqcPitzerParameterCatalog.Family.B1, firstName,
                  secondName),
              exactSourceRowOrZero(catalog, sourceZeros, PhreeqcPitzerParameterCatalog.Family.C0, firstName,
                  secondName));
          phase.setBeta2TemperatureCoefficients(first, second, PHREEQC_REFERENCE_TEMPERATURE_K, exactSourceRowOrZero(
              catalog, sourceZeros, PhreeqcPitzerParameterCatalog.Family.B2, firstName, secondName));
        } else {
          phase.setThetaTemperatureCoefficients(first, second, PHREEQC_REFERENCE_TEMPERATURE_K, exactSourceRowOrZero(
              catalog, sourceZeros, PhreeqcPitzerParameterCatalog.Family.THETA, firstName, secondName));
        }
      }
    }

    for (int firstPosition = 0; firstPosition < ions.size(); firstPosition++) {
      int first = ions.get(firstPosition);
      for (int secondPosition = firstPosition + 1; secondPosition < ions.size(); secondPosition++) {
        int second = ions.get(secondPosition);
        for (int thirdPosition = secondPosition + 1; thirdPosition < ions.size(); thirdPosition++) {
          int third = ions.get(thirdPosition);
          int positiveCount = 0;
          positiveCount += phase.getComponent(first).getIonicCharge() > 0.0 ? 1 : 0;
          positiveCount += phase.getComponent(second).getIonicCharge() > 0.0 ? 1 : 0;
          positiveCount += phase.getComponent(third).getIonicCharge() > 0.0 ? 1 : 0;
          if (positiveCount != 1 && positiveCount != 2) {
            continue;
          }
          int sameFirst;
          int sameSecond;
          int opposite;
          if (phase.getComponent(first).getIonicCharge() * phase.getComponent(second).getIonicCharge() > 0.0) {
            sameFirst = first;
            sameSecond = second;
            opposite = third;
          } else if (phase.getComponent(first).getIonicCharge() * phase.getComponent(third).getIonicCharge() > 0.0) {
            sameFirst = first;
            sameSecond = third;
            opposite = second;
          } else {
            sameFirst = second;
            sameSecond = third;
            opposite = first;
          }
          phase.setPsiTemperatureCoefficients(sameFirst, sameSecond, opposite, PHREEQC_REFERENCE_TEMPERATURE_K,
              exactSourceRowOrZero(catalog, sourceZeros, PhreeqcPitzerParameterCatalog.Family.PSI,
                  phase.getComponent(first).getComponentName(), phase.getComponent(second).getComponentName(),
                  phase.getComponent(third).getComponentName()));
        }
      }
    }
  }

  /**
   * Configures neutral-ion terms using the selected source-definition policy.
   *
   * @param phase target aqueous role
   * @param catalog pinned catalog
   * @param ions ionic component indexes
   * @param neutrals neutral solute component indexes
   * @param sourceZeros automatic source-zero audit, or null for the explicit compatibility mode
   */
  private static void applyExactSourceNeutralRows(PhasePitzer phase, PhreeqcPitzerParameterCatalog catalog,
      List<Integer> ions, List<Integer> neutrals, List<String> sourceZeros) {
    for (int neutralPosition = 0; neutralPosition < neutrals.size(); neutralPosition++) {
      int neutral = neutrals.get(neutralPosition);
      String neutralName = phase.getComponent(neutral).getComponentName();
      for (int secondPosition = neutralPosition; secondPosition < neutrals.size(); secondPosition++) {
        int secondNeutral = neutrals.get(secondPosition);
        phase.setLambdaTemperatureCoefficients(neutral, secondNeutral, PHREEQC_REFERENCE_TEMPERATURE_K,
            exactSourceRowOrZero(catalog, sourceZeros, PhreeqcPitzerParameterCatalog.Family.LAMBDA, neutralName,
                phase.getComponent(secondNeutral).getComponentName()));
      }
      for (int ion : ions) {
        phase.setLambdaTemperatureCoefficients(neutral, ion, PHREEQC_REFERENCE_TEMPERATURE_K,
            exactSourceRowOrZero(catalog, sourceZeros, PhreeqcPitzerParameterCatalog.Family.LAMBDA, neutralName,
                phase.getComponent(ion).getComponentName()));
      }
      for (int cation : ions) {
        if (phase.getComponent(cation).getIonicCharge() <= 0.0) {
          continue;
        }
        for (int anion : ions) {
          if (phase.getComponent(anion).getIonicCharge() >= 0.0) {
            continue;
          }
          phase.setZetaTemperatureCoefficients(neutral, cation, anion, PHREEQC_REFERENCE_TEMPERATURE_K,
              exactSourceRowOrZero(catalog, sourceZeros, PhreeqcPitzerParameterCatalog.Family.ZETA, neutralName,
                  phase.getComponent(cation).getComponentName(), phase.getComponent(anion).getComponentName()));
        }
      }
    }
  }

  private static int requiredComponentIndex(PhasePitzer phase, String componentName) {
    if (!phase.hasComponent(componentName)) {
      throw new IllegalArgumentException("PHREEQC Pitzer dataset requires component '" + componentName + "'");
    }
    return phase.getComponent(componentName).getComponentNumber();
  }
}

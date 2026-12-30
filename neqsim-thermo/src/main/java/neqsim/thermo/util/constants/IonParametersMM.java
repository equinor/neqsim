/*
 * IonParametersMM.java
 *
 * Ion parameters from the Maribo-Mogensen PhD thesis:
 * "Development of an Electrolyte CPA Equation of State for Mixed Solvent Electrolytes" Technical
 * University of Denmark, 2014
 */

package neqsim.thermo.util.constants;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ion parameters from the Maribo-Mogensen PhD thesis (Tables 6.6, 6.11).
 *
 * <p>
 * Contains temperature-dependent ion-solvent interaction parameters and Born radii for common ions in multiple
 * solvents. This class supports the Maribo-Mogensen e-CPA model for mixed solvent electrolyte systems.
 * </p>
 *
 * <h2>Ion-Solvent Interaction Energy</h2>
 * <p>
 * The ion-solvent interaction energy follows a linear temperature dependence:
 * </p>
 *
 * <pre>
 * ΔU_iw(T) = u⁰_iw + uᵀ_iw × (T - 298.15)
 * </pre>
 *
 * <h2>Refitted ion-water parameters of the short-range form</h2>
 * <p>
 * The thesis parameters belong to the Huron-Vidal/NRTL form of e-CPA. NeqSim's short-range form uses them in the
 * short-range term {@code F = W / (nT T (1 - η))}, and with the thermodynamically consistent amount derivatives of that
 * term they do not reproduce activity data. The parameters of Na+, K+, Ca2+ and Mg2+ were therefore refitted on
 * 2026-11-29, with Cl- kept at its thesis value: u⁰ at 298.15 K and uᵀ at 323.15 K, each by least squares on the
 * logarithm of the molality-scale mean ionic activity coefficient ({@code getMolalMeanIonicActivity}) and on the
 * osmotic coefficient of the chloride at 0.1, 0.25, 0.5, 1, 1.5, 2 and 3 mol/kg. The reference is the PHREEQC
 * pitzer.dat parameter set as implemented and qualified in {@code PitzerParameterDatasets}. Average absolute deviations
 * at 298.15 K: NaCl 2.0 % in γ± and 1.2 % in φ, KCl 1.4 % and 0.8 %, CaCl2 7.1 % and 4.4 %, MgCl2 8.1 % and 4.7 %.
 * </p>
 *
 * <p>
 * Sr2+, Ba2+ and SO4-2 were refitted the same way on 2026-12-29, with the ion diameters unchanged and Cl- and Na+ kept
 * at the values above: Sr2+ on SrCl2 and SO4-2 on Na2SO4, at 0.1 to 3 mol/kg against the same reference. Ba2+ was
 * fitted on BaCl2 at 298.15 K and 0.1 to 1.5 mol/kg against Pitzer and Mayorga (1973), because the osmotic coefficient
 * of the pitzer.dat row falls above 1 mol/kg where measured values rise. No traceable reference for BaCl2 at other
 * temperatures was found, so uᵀ of Ba2+ is unchanged. Average absolute deviations at 298.15 K: SrCl2 7.1 % in γ± and
 * 4.4 % in φ, BaCl2 7.7 % and 4.6 %, Na2SO4 3.4 % and 3.6 %. All other ions keep their thesis or estimated values and
 * have not been checked against data in this form, see {@link #isShortRangeCheckedAgainstData(String)}.
 * </p>
 *
 * <h2>Huron-Vidal form</h2>
 * <p>
 * {@link HuronVidalIonData} holds the parameters of the published form of e-CPA, in which the ion-water interaction is
 * part of the SRK term. Those of Na+ and Cl- are the published salt-specific values for NaCl (Olsen et al. 2023, Table
 * 8, scenario 1, Zuo-Furst permittivity) and are not refitted. Those of K+, Ca2+ and Mg2+ were fitted on 2026-11-29
 * with Na+ and Cl- kept at the NaCl values: ion diameter and reference energy at 298.15 K and the temperature amplitude
 * at 323.15 K (with the temperature parameter of NaCl), by least squares on the logarithm of the molality-scale mean
 * ionic activity coefficients and on the osmotic coefficient. Each fit uses the chloride alone (0.1 to 3 mol/kg, 2
 * mol/kg for Ca2+ and Mg2+) and six mixtures of it with NaCl, because a fit to the single salt alone gave up to 16 % in
 * the activity coefficients of mixed NaCl-KCl at 3 mol/kg. The reference is the PHREEQC pitzer.dat catalogue in
 * {@code PitzerParameterDatasets}. Average absolute deviations at 298.15 K, single salt and mixtures with NaCl: KCl 2.5
 * % in γ± and 0.6 % in φ, 2.2 % and 1.9 %; CaCl2 3.1 % and 2.2 %, 1.6 % and 1.7 %; MgCl2 3.7 % and 2.4 %, 1.6 % and 1.9
 * %. Density was not part of the fit for these three ions, so their default diameters are effective values. The
 * optional density fit is documented separately.
 * </p>
 *
 * <h2>Born Radius Correlations (Maribo-Mogensen Table 6.6)</h2>
 * <ul>
 * <li>Cations: R_Born = 0.5σ + 0.1 Å</li>
 * <li>Anions: R_Born = 0.5σ + 0.85 Å</li>
 * </ul>
 *
 * <h2>Supported Solvents</h2>
 * <ul>
 * <li>Water (default)</li>
 * <li>Methanol</li>
 * <li>Ethanol</li>
 * <li>MEG (monoethylene glycol)</li>
 * <li>DEG (diethylene glycol)</li>
 * <li>TEG (triethylene glycol)</li>
 * <li>MDEA (methyldiethanolamine)</li>
 * </ul>
 *
 * <h2>References</h2>
 * <ul>
 * <li>Maribo-Mogensen, B. (2014). PhD Thesis, DTU Chemical Engineering.</li>
 * <li>Maribo-Mogensen et al., Ind. Eng. Chem. Res. 2012, 51, 5353-5363</li>
 * <li>Zuber et al., Fluid Phase Equilibria 2014, 376, 116-123</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public final class IonParametersMM {
  /** Reference temperature for ion-solvent interaction parameters [K]. */
  public static final double T_REF = 298.15;

  /** Solvent identifier for water. */
  public static final String WATER = "water";
  /** Solvent identifier for methanol. */
  public static final String METHANOL = "methanol";
  /** Solvent identifier for ethanol. */
  public static final String ETHANOL = "ethanol";
  /** Solvent identifier for monoethylene glycol. */
  public static final String MEG = "MEG";
  /** Solvent identifier for diethylene glycol. */
  public static final String DEG = "DEG";
  /** Solvent identifier for triethylene glycol. */
  public static final String TEG = "TEG";
  /** Solvent identifier for methyldiethanolamine. */
  public static final String MDEA = "MDEA";

  /** List of supported solvents. */
  public static final List<String> SUPPORTED_SOLVENTS = Arrays.asList(WATER, METHANOL, ETHANOL, MEG, DEG, TEG, MDEA);

  /** Map of ion name to parameters (water as default solvent). */
  private static final Map<String, IonData> ION_DATA = new HashMap<String, IonData>();

  /** Ion parameters of the Huron-Vidal form of e-CPA, by ion name. */
  private static final Map<String, HuronVidalIonData> HURON_VIDAL_DATA = new HashMap<String, HuronVidalIonData>();

  /** Experimental joint fit of aqueous CaCl2 density and Pitzer activities. */
  private static final HuronVidalIonData DENSITY_CA = new HuronVidalIonData(2.6616, 1.73, -5480.8, 2668.7, 1307.5);
  /** Experimental joint fit of aqueous MgCl2 density and Pitzer activities. */
  private static final HuronVidalIonData DENSITY_MG = new HuronVidalIonData(2.4967, 1.46, -8240.8, 2668.7, -7068.4);

  /** Fitted Huron-Vidal energies of ions with MEG and methanol, by ion name, a vertical bar and the solvent name. */
  private static final Map<String, HuronVidalSolventEnergy> HURON_VIDAL_COSOLVENT_DATA = new HashMap<String, HuronVidalSolventEnergy>();

  /** Ions whose short-range ion-water parameters were compared with activity data, with all their names. */
  private static final Set<String> SHORT_RANGE_CHECKED_IONS = Collections
      .unmodifiableSet(new HashSet<String>(Arrays.asList("Na+", "K+", "Mg2+", "Mg++", "Ca2+", "Ca++", "Sr2+", "Sr++",
          "Ba2+", "Ba++", "Cl-", "SO4-2", "SO42-", "SO4--")));

  /** Map of (ion + solvent) key to solvent-specific interaction parameters. */
  private static final Map<String, SolventInteractionData> SOLVENT_SPECIFIC_DATA = new HashMap<String, SolventInteractionData>();

  static {
    // ===========================================================================
    // Data from Maribo-Mogensen thesis Table 6.11 (Ion-Water parameters)
    // Parameters: sigma [Å], u0_iw [K], uT_iw [K/K], ionic charge
    // ===========================================================================

    // Huron-Vidal form of e-CPA, NaCl. Olsen et al. (2023), Table 8, scenario 1 with the Zuo-Furst
    // (temperature-only) permittivity: salt-specific energy, the same for both ions; Born radii are half
    // the Born diameters of their Table 3.
    HURON_VIDAL_DATA.put("Na+", new HuronVidalIonData(1.909, 1.6655, -1245.9, 2668.7, 11523.2));
    HURON_VIDAL_DATA.put("Cl-", new HuronVidalIonData(3.523, 1.8285, -1245.9, 2668.7, 11523.2));

    // K+, Ca2+ and Mg2+: diameter and energy fitted 2026-11-29 at 298.15 K, temperature amplitude at 323.15 K, to the
    // chloride and its mixtures with NaCl, with Na+ and Cl- kept at the values above; see the class comment. Born radii
    // from Schlaikjer, Thomsen and
    // Kontogeorgis, Fluid Phase Equilibria 470 (2018) 176-187, Table 4 (fitted to the enthalpy of hydration).
    HURON_VIDAL_DATA.put("K+", new HuronVidalIonData(2.237, 2.04, 176.5, 2668.7, 7492.1));
    HURON_VIDAL_DATA.put("Ca2+", new HuronVidalIonData(3.756, 1.73, -1478.0, 2668.7, -8675.1));
    HURON_VIDAL_DATA.put("Ca++", new HuronVidalIonData(3.756, 1.73, -1478.0, 2668.7, -8675.1)); // NeqSim alias
    HURON_VIDAL_DATA.put("Mg2+", new HuronVidalIonData(3.749, 1.46, -2154.9, 2668.7, -14650.4));
    HURON_VIDAL_DATA.put("Mg++", new HuronVidalIonData(3.749, 1.46, -2154.9, 2668.7, -14650.4)); // NeqSim alias

    // Ion-MEG and ion-methanol energies, fitted 2026-12-28 with the ion-water values above fixed. Only the energy at
    // 298.15 K is fitted; the temperature amplitude is that of the ion with water. Na+ and Cl- share one value. No
    // hydrate data were used. Data and deviations: docs/thermo/electrolyte_cpa_mm.md. Mg2+ with MEG has no data.
    putCosolventEnergy("Na+", "MEG", -1092.6);
    putCosolventEnergy("Cl-", "MEG", -1092.6);
    putCosolventEnergy("K+", "MEG", 277.0);
    putCosolventEnergy("Ca2+", "MEG", -4648.4);
    putCosolventEnergy("Ca++", "MEG", -4648.4); // NeqSim alias
    putCosolventEnergy("Na+", "methanol", -863.6);
    putCosolventEnergy("Cl-", "methanol", -863.6);
    putCosolventEnergy("K+", "methanol", 987.0);
    putCosolventEnergy("Ca2+", "methanol", -3095.5);
    putCosolventEnergy("Ca++", "methanol", -3095.5); // NeqSim alias
    putCosolventEnergy("Mg2+", "methanol", -3760.8);
    putCosolventEnergy("Mg++", "methanol", -3760.8); // NeqSim alias

    // Monovalent cations - Maribo-Mogensen Table 6.11
    ION_DATA.put("Li+", new IonData(1.800, -1070.0, -8.94, 1));
    // Na+ and K+: u0 and uT refitted 2026-11-29 with Cl- fixed (thesis values 241.5/-12.62 and 1247.0/-7.387);
    // see the class comment.
    ION_DATA.put("Na+", new IonData(2.356, -163.5, -9.286, 1));
    ION_DATA.put("K+", new IonData(2.798, -62.1, -8.514, 1));
    ION_DATA.put("Rb+", new IonData(3.036, 1622.0, -6.52, 1));
    ION_DATA.put("Cs+", new IonData(3.368, 2060.0, -4.58, 1));
    ION_DATA.put("H+", new IonData(2.000, -500.0, -10.0, 1)); // Estimated
    ION_DATA.put("NH4+", new IonData(2.960, 800.0, -5.0, 1)); // Estimated
    ION_DATA.put("H3O+", new IonData(2.400, -800.0, -12.0, 1)); // Hydronium

    // Monovalent anions - Maribo-Mogensen Table 6.11
    ION_DATA.put("F-", new IonData(2.640, -3568.0, 6.79, -1));
    ION_DATA.put("Cl-", new IonData(3.187, -1911.0, 4.489, -1));
    ION_DATA.put("Br-", new IonData(3.464, -1436.0, 3.52, -1));
    ION_DATA.put("I-", new IonData(3.820, -879.0, 2.35, -1));
    ION_DATA.put("OH-", new IonData(2.800, -2500.0, 5.0, -1)); // Estimated
    ION_DATA.put("NO3-", new IonData(3.400, -1200.0, 3.0, -1)); // Estimated
    ION_DATA.put("HCO3-", new IonData(3.500, -1500.0, 4.0, -1)); // Estimated
    ION_DATA.put("HS-", new IonData(3.400, -1600.0, 3.5, -1)); // Bisulfide
    ION_DATA.put("HCOO-", new IonData(3.300, -1400.0, 3.0, -1)); // Formate
    ION_DATA.put("CH3COO-", new IonData(4.000, -1100.0, 2.5, -1)); // Acetate

    // Divalent cations - Maribo-Mogensen Table 6.11
    // Mg2+ and Ca2+: u0 and uT refitted 2026-11-29 with Cl- fixed (thesis values 2800.0/-40.0 and 3768.0/-33.13);
    // see the class comment.
    ION_DATA.put("Mg2+", new IonData(2.100, -3289.7, -14.378, 2));
    ION_DATA.put("Mg++", new IonData(2.100, -3289.7, -14.378, 2)); // NeqSim alias
    ION_DATA.put("Ca2+", new IonData(2.374, -2697.6, -17.185, 2));
    ION_DATA.put("Ca++", new IonData(2.374, -2697.6, -17.185, 2)); // NeqSim alias
    // Sr2+: u0 and uT refitted 2026-12-29 on SrCl2 (before: 4200.0/-28.0). Ba2+: u0 refitted 2026-12-29 on BaCl2 at
    // 298.15 K (before: 4800.0), uT unchanged. See the class comment.
    ION_DATA.put("Sr2+", new IonData(2.680, -2558.9, -30.927, 2));
    ION_DATA.put("Sr++", new IonData(2.680, -2558.9, -30.927, 2)); // NeqSim alias
    ION_DATA.put("Ba2+", new IonData(2.920, -2170.0, -25.0, 2));
    ION_DATA.put("Ba++", new IonData(2.920, -2170.0, -25.0, 2)); // NeqSim alias
    ION_DATA.put("Fe2+", new IonData(2.280, 3200.0, -35.0, 2)); // Ferrous
    ION_DATA.put("Fe++", new IonData(2.280, 3200.0, -35.0, 2)); // NeqSim alias
    ION_DATA.put("Zn2+", new IonData(2.200, 3400.0, -36.0, 2)); // Zinc
    ION_DATA.put("Zn++", new IonData(2.200, 3400.0, -36.0, 2)); // NeqSim alias

    // Divalent anions
    // SO4-2: u0 and uT refitted 2026-12-29 on Na2SO4 (before: -4500.0/8.0); see the class comment.
    ION_DATA.put("SO4-2", new IonData(3.800, -1783.8, 11.262, -2));
    ION_DATA.put("SO42-", new IonData(3.800, -1783.8, 11.262, -2)); // Alternative name
    ION_DATA.put("SO4--", new IonData(3.800, -1783.8, 11.262, -2)); // NeqSim alias
    ION_DATA.put("CO3-2", new IonData(3.600, -5000.0, 9.0, -2));
    ION_DATA.put("CO32-", new IonData(3.600, -5000.0, 9.0, -2)); // Alternative name
    ION_DATA.put("CO3--", new IonData(3.600, -5000.0, 9.0, -2)); // NeqSim alias
    ION_DATA.put("S2-", new IonData(3.500, -5200.0, 9.5, -2)); // Sulfide
    ION_DATA.put("S--", new IonData(3.500, -5200.0, 9.5, -2)); // NeqSim alias

    // Trivalent ions
    ION_DATA.put("Fe3+", new IonData(2.000, 5500.0, -50.0, 3)); // Ferric
    ION_DATA.put("Fe+++", new IonData(2.000, 5500.0, -50.0, 3)); // NeqSim alias
    ION_DATA.put("Al3+", new IonData(1.800, 6000.0, -55.0, 3)); // Aluminum
    ION_DATA.put("Al+++", new IonData(1.800, 6000.0, -55.0, 3)); // NeqSim alias
    ION_DATA.put("PO4-3", new IonData(4.000, -6500.0, 12.0, -3)); // Phosphate
    ION_DATA.put("PO43-", new IonData(4.000, -6500.0, 12.0, -3)); // Alternative
    ION_DATA.put("PO4---", new IonData(4.000, -6500.0, 12.0, -3)); // NeqSim alias

    // ===========================================================================
    // Solvent-specific ion interaction parameters (Maribo-Mogensen Table 6.12)
    // These are RELATIVE to water parameters (multiply by scaling factor)
    // Format: u0_scale, uT_scale (relative to water)
    // ===========================================================================

    // Ion-Methanol parameters (estimated from Marcus solvation data)
    SOLVENT_SPECIFIC_DATA.put("Na+-methanol", new SolventInteractionData(350.0, -10.0));
    SOLVENT_SPECIFIC_DATA.put("K+-methanol", new SolventInteractionData(1400.0, -6.0));
    SOLVENT_SPECIFIC_DATA.put("Li+-methanol", new SolventInteractionData(-900.0, -7.0));
    SOLVENT_SPECIFIC_DATA.put("Cl--methanol", new SolventInteractionData(-1700.0, 4.0));
    SOLVENT_SPECIFIC_DATA.put("Br--methanol", new SolventInteractionData(-1300.0, 3.0));

    // Ion-MEG (monoethylene glycol) parameters
    // From Maribo-Mogensen thesis and Fosbøl et al. (2009)
    SOLVENT_SPECIFIC_DATA.put("Na+-MEG", new SolventInteractionData(400.0, -15.0));
    SOLVENT_SPECIFIC_DATA.put("K+-MEG", new SolventInteractionData(1500.0, -9.0));
    SOLVENT_SPECIFIC_DATA.put("Li+-MEG", new SolventInteractionData(-800.0, -10.0));
    SOLVENT_SPECIFIC_DATA.put("Ca2+-MEG", new SolventInteractionData(4500.0, -40.0));
    SOLVENT_SPECIFIC_DATA.put("Ca++-MEG", new SolventInteractionData(4500.0, -40.0));
    SOLVENT_SPECIFIC_DATA.put("Mg2+-MEG", new SolventInteractionData(3500.0, -45.0));
    SOLVENT_SPECIFIC_DATA.put("Mg++-MEG", new SolventInteractionData(3500.0, -45.0));
    SOLVENT_SPECIFIC_DATA.put("Cl--MEG", new SolventInteractionData(-1600.0, 5.0));
    SOLVENT_SPECIFIC_DATA.put("Br--MEG", new SolventInteractionData(-1200.0, 4.0));
    SOLVENT_SPECIFIC_DATA.put("HCO3--MEG", new SolventInteractionData(-1300.0, 4.5));

    // Ion-DEG parameters (estimated)
    SOLVENT_SPECIFIC_DATA.put("Na+-DEG", new SolventInteractionData(450.0, -14.0));
    SOLVENT_SPECIFIC_DATA.put("K+-DEG", new SolventInteractionData(1550.0, -8.5));
    SOLVENT_SPECIFIC_DATA.put("Cl--DEG", new SolventInteractionData(-1550.0, 4.8));

    // Ion-TEG parameters (estimated)
    SOLVENT_SPECIFIC_DATA.put("Na+-TEG", new SolventInteractionData(500.0, -13.0));
    SOLVENT_SPECIFIC_DATA.put("K+-TEG", new SolventInteractionData(1600.0, -8.0));
    SOLVENT_SPECIFIC_DATA.put("Cl--TEG", new SolventInteractionData(-1500.0, 4.5));

    // Ion-MDEA parameters (from Hessen et al. 2010)
    SOLVENT_SPECIFIC_DATA.put("Na+-MDEA", new SolventInteractionData(600.0, -18.0));
    SOLVENT_SPECIFIC_DATA.put("K+-MDEA", new SolventInteractionData(1700.0, -12.0));
    SOLVENT_SPECIFIC_DATA.put("HCO3--MDEA", new SolventInteractionData(-1200.0, 5.0));
    SOLVENT_SPECIFIC_DATA.put("HS--MDEA", new SolventInteractionData(-1400.0, 4.0));

    // Ion-Ethanol parameters (estimated from Marcus data)
    SOLVENT_SPECIFIC_DATA.put("Na+-ethanol", new SolventInteractionData(380.0, -11.0));
    SOLVENT_SPECIFIC_DATA.put("K+-ethanol", new SolventInteractionData(1450.0, -6.5));
    SOLVENT_SPECIFIC_DATA.put("Cl--ethanol", new SolventInteractionData(-1650.0, 4.2));
  }

  /**
   * Private constructor to prevent instantiation.
   */
  private IonParametersMM() {
  }

  /**
   * Stores a fitted ion-solvent energy with the temperature function of the ion-water energy.
   *
   * @param ionName ion name, already present in the Huron-Vidal table
   * @param solventName component name of the solvent
   * @param uRef interaction energy over R at 298.15 K in kelvin
   */
  private static void putCosolventEnergy(String ionName, String solventName, double uRef) {
    HuronVidalIonData water = HURON_VIDAL_DATA.get(ionName);
    HURON_VIDAL_COSOLVENT_DATA.put(ionName + "|" + solventName,
        new HuronVidalSolventEnergy(uRef, water.tAlpha, water.alpha));
  }

  /**
   * Get the fitted Huron-Vidal energy between an ion and MEG or methanol.
   *
   * <p>
   * The values belong to the default Huron-Vidal ion parameters, not to the density fit.
   * </p>
   *
   * @param ionName component name of the ion
   * @param solventName component name of the solvent
   * @return the fitted energy, or null if there is none
   */
  public static HuronVidalSolventEnergy getFittedCosolventEnergy(String ionName, String solventName) {
    return HURON_VIDAL_COSOLVENT_DATA.get(ionName + "|" + solventName);
  }

  /**
   * Get ion data for a given ion name.
   *
   * @param ionName the name of the ion (e.g., "Na+", "Cl-", "Ca2+")
   * @return IonData object or null if not found
   */
  public static IonData getIonData(String ionName) {
    return ION_DATA.get(ionName);
  }

  /**
   * Tells whether the short-range ion-water parameters of an ion were compared with activity and osmotic coefficients.
   *
   * <p>
   * The class comment gives the salts, the ranges and the deviations. For any other ion the parameters are thesis or
   * estimated values, and results can be wrong in sign as well as in size.
   * </p>
   *
   * @param ionName component name of the ion, for example "SO4--"
   * @return true for Na+, K+, Mg2+, Ca2+, Sr2+, Ba2+, Cl- and SO4-2 under any of their names, false otherwise
   */
  public static boolean isShortRangeCheckedAgainstData(String ionName) {
    return SHORT_RANGE_CHECKED_IONS.contains(ionName);
  }

  /**
   * Get the ion parameters of the Huron-Vidal form of e-CPA.
   *
   * @param ionName the name of the ion (e.g., "Na+", "Cl-")
   * @return the parameters, or null if the ion has none
   */
  public static HuronVidalIonData getHuronVidalIonData(String ionName) {
    return HURON_VIDAL_DATA.get(ionName);
  }

  /**
   * Selects the optional joint fit for divalent chlorides without modifying the shared parameter table. The diameter,
   * reference energy and amplitude replace the activity-only fit for Ca and Mg. The Born radius and characteristic
   * temperature remain fixed. See docs/thermo/electrolyte_cpa_mm.md for data, objective and transfer limits.
   *
   * @param ionName ion name or database alias
   * @param densityFit true to use the joint activity and density calibration
   * @return immutable parameters or null for an unsupported ion
   */
  public static HuronVidalIonData getHuronVidalIonData(String ionName, boolean densityFit) {
    if (densityFit) {
      if ("Ca++".equals(ionName) || "Ca2+".equals(ionName)) {
        return DENSITY_CA;
      }
      if ("Mg++".equals(ionName) || "Mg2+".equals(ionName)) {
        return DENSITY_MG;
      }
    }
    return getHuronVidalIonData(ionName);
  }

  /**
   * Interaction energy between an ion and a neutral component other than water in the Huron-Vidal form of e-CPA.
   *
   * <p>
   * The temperature function is that of the water-ion energy, see {@link HuronVidalIonData}. An amplitude of zero gives
   * a constant energy. Without an explicit setting in the fluid the energy is zero. Fitted values for MEG and methanol
   * are returned by {@link #getFittedCosolventEnergy}.
   * </p>
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class HuronVidalSolventEnergy implements java.io.Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;
    /** Interaction energy over R at 298.15 K [K]. */
    public final double uRef;
    /** Temperature parameter of the interaction energy [K]. */
    public final double tAlpha;
    /** Amplitude of the temperature dependence of the interaction energy [K]. */
    public final double alpha;

    /**
     * Constructor for HuronVidalSolventEnergy.
     *
     * @param uRef interaction energy over R at 298.15 K in kelvin
     * @param tAlpha temperature parameter in kelvin, above zero
     * @param alpha amplitude of the temperature dependence in kelvin
     * @throws IllegalArgumentException if a value is not finite or the temperature parameter is not positive
     */
    public HuronVidalSolventEnergy(double uRef, double tAlpha, double alpha) {
      if (!Double.isFinite(uRef) || !Double.isFinite(alpha) || !Double.isFinite(tAlpha) || tAlpha <= 0.0) {
        throw new IllegalArgumentException(
            "Ion-solvent energy needs finite uRef and alpha and a finite tAlpha above zero");
      }
      this.uRef = uRef;
      this.tAlpha = tAlpha;
      this.alpha = alpha;
    }

    /**
     * Calculate the interaction energy over R.
     *
     * @param temperature temperature in kelvin
     * @return interaction energy over R in kelvin
     */
    public double getInteractionEnergy(double temperature) {
      double current = 1.0 - temperature / tAlpha;
      double reference = 1.0 - T_REF / tAlpha;
      return uRef + alpha * (current * current - reference * reference);
    }

    /**
     * Calculate the temperature derivative of the interaction energy over R.
     *
     * @param temperature temperature in kelvin
     * @return derivative in K/K
     */
    public double getInteractionEnergydT(double temperature) {
      return -2.0 * alpha * (1.0 - temperature / tAlpha) / tAlpha;
    }

    /**
     * Calculate the second temperature derivative of the interaction energy over R.
     *
     * @return second derivative in 1/K
     */
    public double getInteractionEnergydTdT() {
      return 2.0 * alpha / (tAlpha * tAlpha);
    }
  }

  /**
   * Ion parameters of e-CPA with the ion-water interaction in the Huron-Vidal mixing rule of the SRK term.
   *
   * <p>
   * The model form is that of Olsen, Kontogeorgis, Liang and von Solms, Fluid Phase Equilibria 548 (2021) 113167, and
   * Olsen, Kontogeorgis, de Hemptinne, Liang and von Solms, Fluid Phase Equilibria 571 (2023) 113804: the ion has no
   * SRK energy parameter, its co-volume is that of a sphere of the ion diameter, {@code b = N_A π σ³ / 6}, and the
   * water-ion interaction energy of the mixing rule is
   * </p>
   *
   * <pre>
   * ΔU(T)/R = uRef + alpha [(1 - T/tAlpha)² - (1 - T_REF/tAlpha)²]
   * </pre>
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static class HuronVidalIonData implements java.io.Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;
    /** Ion diameter of the Debye-Hückel term and of the co-volume [Å]. */
    public final double sigma;
    /** Radius of the Born cavity [Å]. */
    public final double bornRadius;
    /** Water-ion interaction energy over R at 298.15 K [K]. */
    public final double uRef;
    /** Temperature parameter of the interaction energy [K]. */
    public final double tAlpha;
    /** Amplitude of the temperature dependence of the interaction energy [K]. */
    public final double alpha;

    /**
     * Constructor for HuronVidalIonData.
     *
     * @param sigma ion diameter in Ångströms
     * @param bornRadius Born radius in Ångströms
     * @param uRef water-ion interaction energy over R at 298.15 K in kelvin
     * @param tAlpha temperature parameter in kelvin
     * @param alpha amplitude of the temperature dependence in kelvin
     */
    public HuronVidalIonData(double sigma, double bornRadius, double uRef, double tAlpha, double alpha) {
      this.sigma = sigma;
      this.bornRadius = bornRadius;
      this.uRef = uRef;
      this.tAlpha = tAlpha;
      this.alpha = alpha;
    }

    /**
     * Calculate the co-volume of the ion, the volume of a sphere of the ion diameter per mole.
     *
     * @return co-volume in m3/mol
     */
    public double getCovolume() {
      double diameter = sigma * 1.0e-10;
      return neqsim.thermo.ThermodynamicConstantsInterface.avagadroNumber * Math.PI / 6.0 * diameter * diameter
          * diameter;
    }

    /**
     * Calculate the water-ion interaction energy over R.
     *
     * @param temperature temperature in kelvin
     * @return interaction energy over R in kelvin
     */
    public double getInteractionEnergy(double temperature) {
      double current = 1.0 - temperature / tAlpha;
      double reference = 1.0 - T_REF / tAlpha;
      return uRef + alpha * (current * current - reference * reference);
    }

    /**
     * Calculate the temperature derivative of the water-ion interaction energy over R.
     *
     * @param temperature temperature in kelvin
     * @return derivative in K/K
     */
    public double getInteractionEnergydT(double temperature) {
      return -2.0 * alpha * (1.0 - temperature / tAlpha) / tAlpha;
    }

    /**
     * Calculate the second temperature derivative of the water-ion interaction energy over R.
     *
     * @return second derivative in 1/K
     */
    public double getInteractionEnergydTdT() {
      return 2.0 * alpha / (tAlpha * tAlpha);
    }
  }

  /**
   * Check if ion parameters exist for the given ion.
   *
   * @param ionName the name of the ion
   * @return true if parameters exist
   */
  public static boolean hasIonData(String ionName) {
    return ION_DATA.containsKey(ionName);
  }

  /**
   * Get the Lennard-Jones diameter (sigma) for an ion.
   *
   * @param ionName the name of the ion
   * @return sigma in Ångströms, or 0 if not found
   */
  public static double getSigma(String ionName) {
    IonData data = ION_DATA.get(ionName);
    return data != null ? data.sigma : 0.0;
  }

  /**
   * Get the ion-solvent interaction energy at a given temperature for water.
   *
   * <pre>
   * ΔU_iw(T) = u⁰_iw + uᵀ_iw × (T - 298.15)
   * </pre>
   *
   * @param ionName the name of the ion
   * @param temperature temperature in Kelvin
   * @return interaction energy in Kelvin, or 0 if not found
   */
  public static double getInteractionEnergy(String ionName, double temperature) {
    IonData data = ION_DATA.get(ionName);
    if (data == null) {
      return 0.0;
    }
    return data.u0_iw + data.uT_iw * (temperature - T_REF);
  }

  /**
   * Get the ion-solvent interaction energy at a given temperature for a specific solvent.
   *
   * <p>
   * If solvent-specific parameters are not available, falls back to water parameters.
   * </p>
   *
   * @param ionName the name of the ion
   * @param solventName the name of the solvent (use constants: WATER, METHANOL, MEG, etc.)
   * @param temperature temperature in Kelvin
   * @return interaction energy in Kelvin, or 0 if not found
   */
  public static double getInteractionEnergy(String ionName, String solventName, double temperature) {
    // Check for solvent-specific parameters first
    String key = ionName + "-" + solventName;
    SolventInteractionData solventData = SOLVENT_SPECIFIC_DATA.get(key);
    if (solventData != null) {
      return solventData.u0_is + solventData.uT_is * (temperature - T_REF);
    }
    // Fall back to water parameters
    return getInteractionEnergy(ionName, temperature);
  }

  /**
   * Get the temperature derivative of the ion-solvent interaction energy.
   *
   * @param ionName the name of the ion
   * @return dΔU_iw/dT in K/K, or 0 if not found
   */
  public static double getInteractionEnergydT(String ionName) {
    IonData data = ION_DATA.get(ionName);
    return data != null ? data.uT_iw : 0.0;
  }

  /**
   * Get the temperature derivative of the ion-solvent interaction energy for a specific solvent.
   *
   * @param ionName the name of the ion
   * @param solventName the name of the solvent
   * @return dΔU_is/dT in K/K, or 0 if not found
   */
  public static double getInteractionEnergydT(String ionName, String solventName) {
    String key = ionName + "-" + solventName;
    SolventInteractionData solventData = SOLVENT_SPECIFIC_DATA.get(key);
    if (solventData != null) {
      return solventData.uT_is;
    }
    return getInteractionEnergydT(ionName);
  }

  /**
   * Get the u0 (interaction energy at reference temperature) for an ion-solvent pair.
   *
   * <p>
   * This is the NRTL τ parameter at T_ref = 298.15 K.
   * </p>
   *
   * @param ionName the name of the ion
   * @param solventName the name of the solvent
   * @return u0 in Kelvin, or 0 if not found
   */
  public static double getU0(String ionName, String solventName) {
    // Check for solvent-specific parameters first
    String key = ionName + "-" + solventName;
    SolventInteractionData solventData = SOLVENT_SPECIFIC_DATA.get(key);
    if (solventData != null) {
      return solventData.u0_is;
    }
    // Fall back to water parameters
    IonData data = ION_DATA.get(ionName);
    return data != null ? data.u0_iw : 0.0;
  }

  /**
   * Get the uT (temperature coefficient) for an ion-solvent pair.
   *
   * <p>
   * τ(T) = u0 + uT × (T - 298.15)
   * </p>
   *
   * @param ionName the name of the ion
   * @param solventName the name of the solvent
   * @return uT in K/K, or 0 if not found
   */
  public static double getUT(String ionName, String solventName) {
    String key = ionName + "-" + solventName;
    SolventInteractionData solventData = SOLVENT_SPECIFIC_DATA.get(key);
    if (solventData != null) {
      return solventData.uT_is;
    }
    // Fall back to water parameters
    IonData data = ION_DATA.get(ionName);
    return data != null ? data.uT_iw : 0.0;
  }

  /**
   * Check if solvent-specific parameters exist for an ion-solvent pair.
   *
   * @param ionName the name of the ion
   * @param solventName the name of the solvent
   * @return true if solvent-specific parameters exist
   */
  public static boolean hasSolventSpecificData(String ionName, String solventName) {
    String key = ionName + "-" + solventName;
    return SOLVENT_SPECIFIC_DATA.containsKey(key);
  }

  /**
   * Calculate the Born radius for an ion.
   *
   * <p>
   * Using Maribo-Mogensen empirical correlations:
   * </p>
   * <ul>
   * <li>Cations: R_Born = 0.5σ + 0.1 Å</li>
   * <li>Anions: R_Born = 0.5σ + 0.85 Å</li>
   * </ul>
   *
   * @param ionName the name of the ion
   * @return Born radius in Ångströms, or 0 if not found
   */
  public static double getBornRadius(String ionName) {
    IonData data = ION_DATA.get(ionName);
    if (data == null) {
      return 0.0;
    }
    if (data.charge > 0) {
      return 0.5 * data.sigma + 0.1;
    } else {
      return 0.5 * data.sigma + 0.85;
    }
  }

  /**
   * Get the ionic charge for an ion.
   *
   * @param ionName the name of the ion
   * @return ionic charge (positive for cations, negative for anions)
   */
  public static int getCharge(String ionName) {
    IonData data = ION_DATA.get(ionName);
    return data != null ? data.charge : 0;
  }

  /**
   * Get all available ion names.
   *
   * @return array of ion names
   */
  public static String[] getAvailableIons() {
    return ION_DATA.keySet().toArray(new String[0]);
  }

  /**
   * Check if a solvent is supported.
   *
   * @param solventName the name of the solvent
   * @return true if the solvent is supported
   */
  public static boolean isSupportedSolvent(String solventName) {
    return SUPPORTED_SOLVENTS.contains(solventName);
  }

  /**
   * Data class to hold ion parameters (for water as default solvent).
   */
  public static class IonData {
    /** Lennard-Jones diameter [Å]. */
    public final double sigma;
    /** Ion-solvent interaction at reference temperature [K]. */
    public final double u0_iw;
    /** Temperature coefficient of ion-solvent interaction [K/K]. */
    public final double uT_iw;
    /** Ionic charge. */
    public final int charge;

    /**
     * Constructor for IonData.
     *
     * @param sigma Lennard-Jones diameter in Ångströms
     * @param u0_iw ion-solvent interaction at 298.15 K in Kelvin
     * @param uT_iw temperature coefficient of interaction in K/K
     * @param charge ionic charge
     */
    public IonData(double sigma, double u0_iw, double uT_iw, int charge) {
      this.sigma = sigma;
      this.u0_iw = u0_iw;
      this.uT_iw = uT_iw;
      this.charge = charge;
    }

    /**
     * Calculate ion-solvent interaction energy at given temperature.
     *
     * @param temperature temperature in Kelvin
     * @return interaction energy in Kelvin
     */
    public double getInteractionEnergy(double temperature) {
      return u0_iw + uT_iw * (temperature - T_REF);
    }

    /**
     * Calculate Born radius using Maribo-Mogensen correlation.
     *
     * @return Born radius in Ångströms
     */
    public double getBornRadius() {
      if (charge > 0) {
        return 0.5 * sigma + 0.1;
      } else {
        return 0.5 * sigma + 0.85;
      }
    }
  }

  /**
   * Data class to hold solvent-specific ion interaction parameters.
   */
  public static class SolventInteractionData {
    /** Ion-solvent interaction at reference temperature for specific solvent [K]. */
    public final double u0_is;
    /** Temperature coefficient of ion-solvent interaction for specific solvent [K/K]. */
    public final double uT_is;

    /**
     * Constructor for SolventInteractionData.
     *
     * @param u0_is ion-solvent interaction at 298.15 K in Kelvin
     * @param uT_is temperature coefficient of interaction in K/K
     */
    public SolventInteractionData(double u0_is, double uT_is) {
      this.u0_is = u0_is;
      this.uT_is = uT_is;
    }

    /**
     * Calculate ion-solvent interaction energy at given temperature.
     *
     * @param temperature temperature in Kelvin
     * @return interaction energy in Kelvin
     */
    public double getInteractionEnergy(double temperature) {
      return u0_is + uT_is * (temperature - T_REF);
    }
  }
}

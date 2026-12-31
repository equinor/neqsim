package neqsim.thermo.util.sulfur;

import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Thermodynamic correlations for elemental sulfur used by sulfur-recovery equipment.
 *
 * <p>
 * Gas-phase sulfur is treated as an ideal reacting mixture of {@code S2} through {@code S8}. The equilibrium
 * calculation minimizes the ideal-gas Gibbs energy subject to a single sulfur-atom balance. Reference enthalpies and
 * entropies are from the NIST-JANAF Thermochemical Tables, fourth edition (Chase, 1998). Heat capacities for
 * {@code S3-S7} are constant reference values, {@code S2} uses the NASA polynomial in {@link ClausGasSpecies} and
 * {@code S8} uses the NIST Shomate correlation. This is a considerably better representation than treating all sulfur
 * vapour as {@code S8}, while keeping the calculation independent of cubic-EOS pseudo-component parameters.
 * </p>
 *
 * <p>
 * The vapour-pressure correlation interpolates the reviewed sulfur vapour-pressure table reported by Meyer (1976),
 * based on Jensen, Baker, and Rau. Interpolation is linear in {@code ln(P)} versus {@code 1/T}, which is locally
 * consistent with the Clausius-Clapeyron equation. No extrapolation is performed beyond 312.15-1308.15 K.
 * </p>
 *
 * @author esol
 * @version 1.0
 */
public final class SulfurThermodynamics {
  /** Universal gas constant [J/(mol K)]. */
  private static final double R = 8.31446261815324;

  /** Reference temperature [K]. */
  private static final double REFERENCE_TEMPERATURE_K = 298.15;

  /** Standard pressure [bar]. */
  private static final double STANDARD_PRESSURE_BAR = 1.0;

  /** Lower validity limit of the vapour-pressure table [K]. */
  private static final double MIN_VAPOUR_PRESSURE_TEMPERATURE_K = 312.15;

  /** Upper validity limit of the vapour-pressure table [K]. */
  private static final double MAX_VAPOUR_PRESSURE_TEMPERATURE_K = 1308.15;

  /** Sulfur vapour-pressure anchor temperatures [K]. */
  private static final double[] VAPOUR_PRESSURE_TEMPERATURE_K = {312.15, 331.95, 354.25, 380.05, 414.15, 459.15, 518.05,
      601.15, 717.76, 768.15, 847.15, 917.15, 994.15, 1073.15, 1106.15, 1209.15, 1308.15};

  /** Sulfur vapour-pressure anchors [bar]. */
  private static final double[] VAPOUR_PRESSURE_BAR = {1.33322e-8, 1.33322e-7, 1.33322e-6, 1.33322e-5, 1.33322e-4,
      1.33322e-3, 1.33322e-2, 1.33322e-1, 1.01325, 2.02650, 5.06625, 10.1325, 20.2650, 40.5300, 50.6625, 101.325,
      202.650};

  /** Bisection steps for the chemical potential, enough for the resolution of a double. */
  static final int POTENTIAL_ITERATIONS = 60;

  /** Melting point where the liquid polynomial starts [K]. */
  private static final double LIQUID_MIN_TEMPERATURE_K = 388.36;

  /** Temperature where the liquid polynomial ends [K]. */
  private static final double LIQUID_MAX_TEMPERATURE_K = 1000.0;

  /** NASA coefficients a1 to a6 of liquid sulfur, per mole of atoms. */
  private static final double[] LIQUID_COEFFICIENTS = {-72.7405684, 0.481222534, -0.00107842233, 1.03257728e-06,
      -3.5888449e-10, 8291.34856};

  /** NIST-JANAF reference data for S2-S8. */
  private static final SpeciesData[] SPECIES = {new SpeciesData(2, 128600.0, 228.165, 32.1),
      new SpeciesData(3, 141500.0, 269.5, 57.8), new SpeciesData(4, 145800.0, 310.6, 70.0),
      new SpeciesData(5, 109400.0, 308.6, 89.5), new SpeciesData(6, 101900.0, 354.1, 111.6),
      new SpeciesData(7, 113700.0, 407.7, 133.5), new SpeciesData(8, 100420.0, 430.31, 155.0)};

  /** Utility class; do not instantiate. */
  private SulfurThermodynamics() {
  }

  /**
   * Calculate equilibrium mole fractions of sulfur vapour allotropes.
   *
   * <p>
   * The supplied pressure is the total partial pressure of elemental sulfur vapour, not the total process pressure. The
   * returned fractions therefore sum to one over {@code S2-S8}.
   * </p>
   *
   * @param temperatureK temperature [K]
   * @param sulfurPartialPressureBar total elemental-sulfur vapour partial pressure [bar]
   * @return unmodifiable map keyed by {@code S2} through {@code S8}
   */
  public static Map<String, Double> calculateAllotropeMoleFractions(double temperatureK,
      double sulfurPartialPressureBar) {
    requirePositiveFinite(temperatureK, "temperatureK");
    requirePositiveFinite(sulfurPartialPressureBar, "sulfurPartialPressureBar");

    double[] gibbs = reducedGibbsEnergies(temperatureK);
    double targetPressure = sulfurPartialPressureBar / STANDARD_PRESSURE_BAR;
    double upper = upperPotential(gibbs, targetPressure);
    double lower = lowerPotential(gibbs, targetPressure);
    for (int iteration = 0; iteration < POTENTIAL_ITERATIONS; iteration++) {
      double potential = 0.5 * (lower + upper);
      if (sumPressures(gibbs, potential, false) > targetPressure) {
        upper = potential;
      } else {
        lower = potential;
      }
    }

    double potential = 0.5 * (lower + upper);
    double calculatedPressure = sumPressures(gibbs, potential, false);
    Map<String, Double> fractions = new LinkedHashMap<String, Double>();
    for (int i = 0; i < SPECIES.length; i++) {
      fractions.put(SPECIES[i].getName(), Math.exp(SPECIES[i].sulfurAtoms * potential - gibbs[i]) / calculatedPressure);
    }
    return Collections.unmodifiableMap(fractions);
  }

  /**
   * Calculate the mean number of sulfur atoms per vapour molecule.
   *
   * @param temperatureK temperature [K]
   * @param sulfurPartialPressureBar elemental-sulfur partial pressure [bar]
   * @return average sulfur atoms per molecule
   */
  public static double calculateMeanSulfurAtomsPerMolecule(double temperatureK, double sulfurPartialPressureBar) {
    Map<String, Double> fractions = calculateAllotropeMoleFractions(temperatureK, sulfurPartialPressureBar);
    double meanAtoms = 0.0;
    for (SpeciesData species : SPECIES) {
      meanAtoms += species.sulfurAtoms * fractions.get(species.getName());
    }
    return meanAtoms;
  }

  /**
   * Calculate equilibrium vapour pressure of elemental sulfur.
   *
   * @param temperatureK temperature [K], valid from 312.15 to 1308.15 K
   * @return vapour pressure [bar]
   */
  public static double calculateVapourPressureBar(double temperatureK) {
    if (!Double.isFinite(temperatureK) || temperatureK < MIN_VAPOUR_PRESSURE_TEMPERATURE_K
        || temperatureK > MAX_VAPOUR_PRESSURE_TEMPERATURE_K) {
      throw new IllegalArgumentException("temperatureK must be within " + MIN_VAPOUR_PRESSURE_TEMPERATURE_K + "-"
          + MAX_VAPOUR_PRESSURE_TEMPERATURE_K + " K");
    }

    for (int i = 0; i < VAPOUR_PRESSURE_TEMPERATURE_K.length - 1; i++) {
      double lowerTemperature = VAPOUR_PRESSURE_TEMPERATURE_K[i];
      double upperTemperature = VAPOUR_PRESSURE_TEMPERATURE_K[i + 1];
      if (temperatureK <= upperTemperature) {
        double inverseTemperature = 1.0 / temperatureK;
        double inverseLower = 1.0 / lowerTemperature;
        double inverseUpper = 1.0 / upperTemperature;
        double interpolationFraction = (inverseTemperature - inverseLower) / (inverseUpper - inverseLower);
        double logPressure = Math.log(VAPOUR_PRESSURE_BAR[i])
            + interpolationFraction * (Math.log(VAPOUR_PRESSURE_BAR[i + 1]) - Math.log(VAPOUR_PRESSURE_BAR[i]));
        return Math.exp(logPressure);
      }
    }
    return VAPOUR_PRESSURE_BAR[VAPOUR_PRESSURE_BAR.length - 1];
  }

  /**
   * Calculate sulfur dew-point temperature from elemental-sulfur partial pressure.
   *
   * @param sulfurPartialPressureBar elemental-sulfur partial pressure [bar]
   * @return dew-point temperature [K]
   */
  public static double calculateDewPointTemperatureK(double sulfurPartialPressureBar) {
    requirePositiveFinite(sulfurPartialPressureBar, "sulfurPartialPressureBar");
    double minimumPressure = VAPOUR_PRESSURE_BAR[0];
    double maximumPressure = VAPOUR_PRESSURE_BAR[VAPOUR_PRESSURE_BAR.length - 1];
    if (sulfurPartialPressureBar < minimumPressure || sulfurPartialPressureBar > maximumPressure) {
      throw new IllegalArgumentException(
          "sulfurPartialPressureBar must be within " + minimumPressure + "-" + maximumPressure + " bar");
    }

    double lowerTemperature = MIN_VAPOUR_PRESSURE_TEMPERATURE_K;
    double upperTemperature = MAX_VAPOUR_PRESSURE_TEMPERATURE_K;
    for (int iteration = 0; iteration < 100; iteration++) {
      double trialTemperature = 0.5 * (lowerTemperature + upperTemperature);
      if (calculateVapourPressureBar(trialTemperature) > sulfurPartialPressureBar) {
        upperTemperature = trialTemperature;
      } else {
        lowerTemperature = trialTemperature;
      }
    }
    return 0.5 * (lowerTemperature + upperTemperature);
  }

  /**
   * Calculate the NIST Shomate ideal-gas heat capacity of {@code S8}.
   *
   * @param temperatureK temperature [K], valid from 298 to 6000 K
   * @return heat capacity [J/(mol K)] on an S8 molecular basis
   */
  public static double calculateS8IdealGasHeatCapacityJPerMolK(double temperatureK) {
    if (!Double.isFinite(temperatureK) || temperatureK < 298.0 || temperatureK > 6000.0) {
      throw new IllegalArgumentException("temperatureK must be within 298-6000 K");
    }
    double reducedTemperature = temperatureK / 1000.0;
    return 180.6697 + 1.918988 * reducedTemperature - 0.520130 * reducedTemperature * reducedTemperature
        + 0.044394 * reducedTemperature * reducedTemperature * reducedTemperature
        - 2.270155 / (reducedTemperature * reducedTemperature);
  }

  /**
   * Return immutable reference data for an allotrope.
   *
   * @param sulfurAtoms atom count, 2 through 8
   * @return species data
   */
  public static SpeciesData getSpeciesData(int sulfurAtoms) {
    for (SpeciesData species : SPECIES) {
      if (species.sulfurAtoms == sulfurAtoms) {
        return species;
      }
    }
    throw new IllegalArgumentException("sulfurAtoms must be in the range 2-8");
  }

  /**
   * Calculate the sulfur molecules in a gas that also has other species.
   *
   * <p>
   * All pressures follow from one unknown, the chemical potential of a sulfur atom. A higher potential always gives
   * more sulfur atoms in the gas, so bisection finds the only solution.
   * </p>
   *
   * @param temperatureK gas temperature [K]
   * @param totalPressureBar total gas pressure [bar]
   * @param otherMoles moles of all other species, positive
   * @param sulfurAtomMoles moles of sulfur atoms in elemental sulfur
   * @return amount, partial pressure and enthalpy of the sulfur vapour
   */
  public static SulfurVapourState calculateVapourState(double temperatureK, double totalPressureBar, double otherMoles,
      double sulfurAtomMoles) {
    requirePositiveFinite(temperatureK, "temperatureK");
    requirePositiveFinite(totalPressureBar, "totalPressureBar");
    requirePositiveFinite(otherMoles, "otherMoles");
    if (!Double.isFinite(sulfurAtomMoles) || sulfurAtomMoles < 0.0) {
      throw new IllegalArgumentException("sulfurAtomMoles must be finite and not negative");
    }
    if (sulfurAtomMoles == 0.0) {
      return new SulfurVapourState(0.0, 0.0, 0.0);
    }
    double[] gibbs = reducedGibbsEnergies(temperatureK);
    double targetRatio = sulfurAtomMoles / otherMoles;
    double upper = upperPotential(gibbs, totalPressureBar);
    double lower = lowerPotential(gibbs, Math.min(1.0, targetRatio) * totalPressureBar);
    for (int iteration = 0; iteration < POTENTIAL_ITERATIONS; iteration++) {
      double potential = 0.5 * (lower + upper);
      if (atomsPerOtherMolecule(gibbs, potential, totalPressureBar) > targetRatio) {
        upper = potential;
      } else {
        lower = potential;
      }
    }
    double potential = 0.5 * (lower + upper);
    double atomPressure = sumPressures(gibbs, potential, true);
    double moleculePressure = sumPressures(gibbs, potential, false);
    double enthalpyPressure = 0.0;
    for (int i = 0; i < SPECIES.length; i++) {
      enthalpyPressure += Math.exp(SPECIES[i].sulfurAtoms * potential - gibbs[i])
          * SPECIES[i].enthalpyJPerMol(temperatureK);
    }
    // Scale with the known number of atoms, so that the sulfur balance is exact.
    double molesPerBar = sulfurAtomMoles / atomPressure;
    return new SulfurVapourState(moleculePressure * molesPerBar, moleculePressure, enthalpyPressure * molesPerBar);
  }

  /**
   * Calculate the enthalpy of liquid sulfur from the NASA polynomial (McBride, Gordon and Reno, 1993).
   *
   * @param temperatureK temperature [K]; the heat capacity is constant below the melting point and above 1000 K
   * @return enthalpy relative to orthorhombic sulfur at 298.15 K [J per mol of sulfur atoms]
   */
  public static double calculateLiquidEnthalpyJPerMolAtoms(double temperatureK) {
    requirePositiveFinite(temperatureK, "temperatureK");
    double t = Math.max(LIQUID_MIN_TEMPERATURE_K, Math.min(LIQUID_MAX_TEMPERATURE_K, temperatureK));
    double[] a = LIQUID_COEFFICIENTS;
    double heatCapacity = R * (a[0] + t * (a[1] + t * (a[2] + t * (a[3] + t * a[4]))));
    double enthalpy = R * (a[5] + t * (a[0] + t * (a[1] / 2.0 + t * (a[2] / 3.0 + t * (a[3] / 4.0 + t * a[4] / 5.0)))));
    return enthalpy + heatCapacity * (temperatureK - t);
  }

  /**
   * Calculate the standard Gibbs energy of every allotrope divided by RT.
   *
   * @param temperatureK temperature [K]
   * @return dimensionless Gibbs energies of S2 to S8
   */
  static double[] reducedGibbsEnergies(double temperatureK) {
    double[] gibbs = new double[SPECIES.length];
    for (int i = 0; i < gibbs.length; i++) {
      gibbs[i] = SPECIES[i].gibbsEnergyJPerMol(temperatureK) / (R * temperatureK);
    }
    return gibbs;
  }

  /**
   * Sum the equilibrium pressures of the allotropes.
   *
   * @param gibbs reduced Gibbs energies of S2 to S8
   * @param potential chemical potential of a sulfur atom divided by RT
   * @param countAtoms true to multiply each pressure with the atoms in the molecule
   * @return sum [bar]
   */
  private static double sumPressures(double[] gibbs, double potential, boolean countAtoms) {
    double sum = 0.0;
    for (int i = 0; i < SPECIES.length; i++) {
      int atoms = SPECIES[i].sulfurAtoms;
      sum += (countAtoms ? atoms : 1.0) * Math.exp(atoms * potential - gibbs[i]);
    }
    return sum;
  }

  /**
   * Calculate how many sulfur atoms are in the gas for each molecule of the other species.
   *
   * @param gibbs reduced Gibbs energies of S2 to S8
   * @param potential chemical potential of a sulfur atom divided by RT
   * @param totalPressureBar total gas pressure [bar]
   * @return ratio, infinite when sulfur alone would exceed the total pressure
   */
  static double atomsPerOtherMolecule(double[] gibbs, double potential, double totalPressureBar) {
    double otherPressure = otherPressure(gibbs, potential, totalPressureBar);
    return otherPressure > 0.0 ? sumPressures(gibbs, potential, true) / otherPressure : Double.POSITIVE_INFINITY;
  }

  /**
   * Calculate the pressure that is left for the other species.
   *
   * @param gibbs reduced Gibbs energies of S2 to S8
   * @param potential chemical potential of a sulfur atom divided by RT
   * @param totalPressureBar total gas pressure [bar]
   * @return pressure [bar], negative when sulfur alone would exceed the total pressure
   */
  static double otherPressure(double[] gibbs, double potential, double totalPressureBar) {
    return totalPressureBar - sumPressures(gibbs, potential, false);
  }

  /**
   * Find a potential where one allotrope alone reaches a pressure, so that the sum is at least this pressure.
   *
   * @param gibbs reduced Gibbs energies of S2 to S8
   * @param pressureBar pressure [bar]
   * @return upper limit for the potential of a sulfur atom divided by RT
   */
  static double upperPotential(double[] gibbs, double pressureBar) {
    double limit = Double.POSITIVE_INFINITY;
    for (int i = 0; i < gibbs.length; i++) {
      limit = Math.min(limit, (Math.log(pressureBar) + gibbs[i]) / SPECIES[i].sulfurAtoms);
    }
    return limit;
  }

  /**
   * Find a potential where all allotropes together stay below a pressure, also when each is counted with its atoms.
   *
   * @param gibbs reduced Gibbs energies of S2 to S8
   * @param pressureBar pressure [bar]
   * @return lower limit for the potential of a sulfur atom divided by RT
   */
  static double lowerPotential(double[] gibbs, double pressureBar) {
    // Seven allotropes with at most eight atoms each: 100 times less for each one keeps the sum below the pressure.
    return upperPotential(gibbs, pressureBar / 100.0);
  }

  /** Validate a positive finite input. */
  private static void requirePositiveFinite(double value, String name) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be positive and finite");
    }
  }

  /** Immutable reference thermochemistry for one sulfur vapour allotrope. */
  public static final class SpeciesData implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;

    /** Number of sulfur atoms in the molecule. */
    private final int sulfurAtoms;

    /** Standard enthalpy relative to orthorhombic sulfur at 298.15 K [J/mol]. */
    private final double enthalpyJPerMolAt298K;

    /** Absolute ideal-gas entropy at 298.15 K and 1 bar [J/(mol K)]. */
    private final double entropyJPerMolKAt298K;

    /** Reference ideal-gas heat capacity [J/(mol K)]. */
    private final double heatCapacityJPerMolK;

    /** Create a species-data record. */
    private SpeciesData(int sulfurAtoms, double enthalpyJPerMolAt298K, double entropyJPerMolKAt298K,
        double heatCapacityJPerMolK) {
      this.sulfurAtoms = sulfurAtoms;
      this.enthalpyJPerMolAt298K = enthalpyJPerMolAt298K;
      this.entropyJPerMolKAt298K = entropyJPerMolKAt298K;
      this.heatCapacityJPerMolK = heatCapacityJPerMolK;
    }

    /** @return component name, for example {@code S8} */
    public String getName() {
      return "S" + sulfurAtoms;
    }

    /** @return number of sulfur atoms */
    public int getSulfurAtoms() {
      return sulfurAtoms;
    }

    /** @return enthalpy at 298.15 K [J/mol] */
    public double getEnthalpyJPerMolAt298K() {
      return enthalpyJPerMolAt298K;
    }

    /** @return absolute entropy at 298.15 K [J/(mol K)] */
    public double getEntropyJPerMolKAt298K() {
      return entropyJPerMolKAt298K;
    }

    /** @return reference heat capacity [J/(mol K)] */
    public double getHeatCapacityJPerMolK() {
      return heatCapacityJPerMolK;
    }

    /**
     * Calculate ideal-gas Gibbs energy on the common JANAF reference basis.
     *
     * @param temperatureK temperature [K]
     * @return Gibbs energy [J/mol]
     */
    private double gibbsEnergyJPerMol(double temperatureK) {
      if (sulfurAtoms == 2) {
        return s2GibbsEnergyJPerMol(temperatureK);
      }
      double entropy = entropyJPerMolKAt298K;
      if (sulfurAtoms == 8) {
        entropy += calculateS8EntropyIncrementJPerMolK(boundS8Temperature(temperatureK));
      } else {
        entropy += heatCapacityJPerMolK * Math.log(temperatureK / REFERENCE_TEMPERATURE_K);
      }
      return enthalpyJPerMol(temperatureK) - temperatureK * entropy;
    }

    /**
     * Calculate ideal-gas enthalpy relative to orthorhombic sulfur at 298.15 K.
     *
     * @param temperatureK temperature [K]
     * @return enthalpy [J/mol]
     */
    private double enthalpyJPerMol(double temperatureK) {
      double increment;
      if (sulfurAtoms == 2) {
        increment = ClausGasSpecies.S2.enthalpyJPerMol(temperatureK)
            - ClausGasSpecies.S2.enthalpyJPerMol(REFERENCE_TEMPERATURE_K);
      } else if (sulfurAtoms == 8) {
        increment = calculateS8EnthalpyIncrementJPerMol(boundS8Temperature(temperatureK));
      } else {
        increment = heatCapacityJPerMolK * (temperatureK - REFERENCE_TEMPERATURE_K);
      }
      return enthalpyJPerMolAt298K + increment;
    }

    /**
     * Calculate the Gibbs energy of S2 from its NASA polynomial, moved to the reference values of this class.
     *
     * @param temperatureK temperature [K]
     * @return Gibbs energy [J/mol]
     */
    private double s2GibbsEnergyJPerMol(double temperatureK) {
      double entropyIncrement = ClausGasSpecies.S2.entropyJPerMolK(temperatureK)
          - ClausGasSpecies.S2.entropyJPerMolK(REFERENCE_TEMPERATURE_K);
      return enthalpyJPerMol(temperatureK) - temperatureK * (entropyJPerMolKAt298K + entropyIncrement);
    }

    /**
     * Keep the temperature inside the range of the S8 correlation.
     *
     * @param temperatureK temperature [K]
     * @return temperature between 298 and 6000 K
     */
    private static double boundS8Temperature(double temperatureK) {
      return Math.max(298.0, Math.min(6000.0, temperatureK));
    }

    /** Integrate the S8 Shomate heat capacity from 298.15 K to the requested temperature. */
    private double calculateS8EnthalpyIncrementJPerMol(double temperatureK) {
      double temperature = temperatureK / 1000.0;
      double reference = REFERENCE_TEMPERATURE_K / 1000.0;
      return 1000.0
          * (180.6697 * (temperature - reference) + 1.918988 / 2.0 * (temperature * temperature - reference * reference)
              - 0.520130 / 3.0 * (Math.pow(temperature, 3.0) - Math.pow(reference, 3.0))
              + 0.044394 / 4.0 * (Math.pow(temperature, 4.0) - Math.pow(reference, 4.0))
              - 2.270155 * (1.0 / reference - 1.0 / temperature));
    }

    /** Integrate Cp/T for S8 from 298.15 K to the requested temperature. */
    private double calculateS8EntropyIncrementJPerMolK(double temperatureK) {
      double temperature = temperatureK / 1000.0;
      double reference = REFERENCE_TEMPERATURE_K / 1000.0;
      return 180.6697 * Math.log(temperature / reference) + 1.918988 * (temperature - reference)
          - 0.520130 / 2.0 * (temperature * temperature - reference * reference)
          + 0.044394 / 3.0 * (Math.pow(temperature, 3.0) - Math.pow(reference, 3.0))
          + 2.270155 / 2.0 * (1.0 / (temperature * temperature) - 1.0 / (reference * reference));
    }
  }
}

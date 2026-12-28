package neqsim.thermo.util.sulfur;

/**
 * Ideal-gas enthalpy and Gibbs energy of the molecules in a Claus sulfur-recovery gas, with heats of formation.
 *
 * <p>
 * The heat-capacity polynomials in the component database are fitted at moderate temperatures. They are far off at the
 * temperature of a Claus furnace: SO2 gets more than twice the right heat capacity at 1300 &deg;C, and COS has none.
 * This class uses the seven-coefficient NASA polynomials instead (McBride, Gordon and Reno, NASA TM-4513, 1993), which
 * are valid to 5000 K. The values are those in the public species file {@code nasa_gas.yaml} of Cantera.
 * </p>
 *
 * <p>
 * The zero point of enthalpy is the elements in their stable form at 298.15 K. Heats of reaction and changes in
 * temperature are therefore both included in a difference between two enthalpies. {@link SulfurThermodynamics} uses the
 * same zero point for sulfur vapour.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public enum ClausGasSpecies {
  /** Hydrogen sulfide. */
  H2S("H2S", new int[] {2, 0, 0, 0, 1},
      new double[] {3.9323476, -0.00050260905, 4.5928473e-06, -3.1807214e-09, 6.6497561e-13, -3650.5359, 2.3157905},
      new double[] {2.7452199, 0.0040434607, -1.538451e-06, 2.7520249e-10, -1.8592095e-14, -3419.9444, 8.0546745}),

  /** Sulfur dioxide. */
  SO2("SO2", new int[] {0, 2, 0, 0, 1},
      new double[] {3.2665338, 0.0053237902, 6.8437552e-07, -5.2810047e-09, 2.5590454e-12, -36908.148, 9.66465108},
      new double[] {5.2451364, 0.0019704204, -8.0375769e-07, 1.5149969e-10, -1.0558004e-14, -37558.227, -1.07404892}),

  /** Carbonyl sulfide. */
  COS("COS", new int[] {0, 1, 0, 1, 1},
      new double[] {2.4625321, 0.011947992, -1.379437e-05, 8.0707736e-09, -1.8327653e-12, -17803.987, 10.8058688},
      new double[] {5.2392, 0.0024100584, -9.6064522e-07, 1.7778347e-10, -1.2235704e-14, -18480.455, -3.07773889}),

  /** Carbon disulfide. */
  CS2("CS2", new int[] {0, 0, 0, 1, 2},
      new double[] {2.8326013, 0.013290791, -1.8144694e-05, 1.2831681e-08, -3.6800609e-12, 12766.782, 9.22219411},
      new double[] {5.925261, 0.0018252996, -7.558538e-07, 1.4605073e-10, -1.0438595e-14, 12048.071, -6.05893229}),

  /** Water vapour. */
  WATER("water", new int[] {2, 1, 0, 0, 0},
      new double[] {4.19864056, -0.0020364341, 6.52040211e-06, -5.48797062e-09, 1.77197817e-12, -30293.7267,
          -0.849032208},
      new double[] {2.67703787, 0.00297318329, -7.7376969e-07, 9.44336689e-11, -4.26900959e-15, -29885.8938,
          6.88255571}),

  /** Oxygen. */
  OXYGEN("oxygen", new int[] {0, 2, 0, 0, 0},
      new double[] {3.78245636, -0.00299673415, 9.847302e-06, -9.68129508e-09, 3.24372836e-12, -1063.94356, 3.65767573},
      new double[] {3.66096083, 0.000656365523, -1.41149485e-07, 2.05797658e-11, -1.29913248e-15, -1215.97725,
          3.41536184}),

  /** Nitrogen. */
  NITROGEN("nitrogen", new int[] {0, 0, 2, 0, 0},
      new double[] {3.53100528, -0.000123660987, -5.02999437e-07, 2.43530612e-09, -1.40881235e-12, -1046.97628,
          2.96747468},
      new double[] {2.95257626, 0.00139690057, -4.92631691e-07, 7.86010367e-11, -4.60755321e-15, -923.948645,
          5.87189252}),

  /** Hydrogen. */
  HYDROGEN("hydrogen", new int[] {2, 0, 0, 0, 0},
      new double[] {2.34433112, 0.00798052075, -1.9478151e-05, 2.01572094e-08, -7.37611761e-12, -917.935173,
          0.683010238},
      new double[] {2.93286579, 0.000826607967, -1.46402335e-07, 1.54100359e-11, -6.88804432e-16, -813.065597,
          -1.02432887}),

  /** Carbon monoxide. */
  CO("CO", new int[] {0, 1, 0, 1, 0},
      new double[] {3.57953347, -0.00061035368, 1.01681433e-06, 9.07005884e-10, -9.04424499e-13, -14344.086,
          3.50840928},
      new double[] {3.04848583, 0.00135172818, -4.85794075e-07, 7.88536486e-11, -4.69807489e-15, -14266.1171,
          6.0170979}),

  /** Carbon dioxide. */
  CO2("CO2", new int[] {0, 2, 0, 1, 0},
      new double[] {2.35677352, 0.00898459677, -7.12356269e-06, 2.45919022e-09, -1.43699548e-13, -48371.9697,
          9.90105222},
      new double[] {4.63659493, 0.00274131991, -9.95828531e-07, 1.60373011e-10, -9.16103468e-15, -49024.9341,
          -1.93534855}),

  /** Methane. */
  METHANE("methane", new int[] {4, 0, 0, 1, 0},
      new double[] {5.14987613, -0.0136709788, 4.91800599e-05, -4.84743026e-08, 1.66693956e-11, -10246.6476,
          -4.64130376},
      new double[] {1.63552643, 0.0100842795, -3.36916254e-06, 5.34958667e-10, -3.15518833e-14, -10005.6455,
          9.99313326}),

  /** Ammonia. */
  AMMONIA("ammonia", new int[] {3, 0, 1, 0, 0},
      new double[] {4.30177808, -0.0047712733, 2.19341619e-05, -2.29856489e-08, 8.28992268e-12, -6748.06394,
          -0.690644393},
      new double[] {2.71709692, 0.00556856338, -1.76886396e-06, 2.6741726e-10, -1.52731419e-14, -6584.51989,
          6.09289837}),

  /** Diatomic sulfur, the main form of sulfur vapour in the furnace. */
  S2("S2", new int[] {0, 0, 0, 0, 2},
      new double[] {2.8585754, 0.0051758355, -6.5493434e-06, 3.3998643e-09, -4.0156766e-13, 14412.402, 9.89127849},
      new double[] {3.9886069, 0.00055775051, -5.0189278e-08, -1.5470319e-11, 2.6661771e-15, 14198.015, 4.49119159});

  /** Elements in the order used by {@link #getAtoms(int)}: H, O, N, C and S. */
  static final int NUMBER_OF_ELEMENTS = 5;

  /** Universal gas constant [J/(mol K)]. */
  private static final double R = 8.31446261815324;

  /** Temperature where the low and high polynomials meet [K]. */
  private static final double SWITCH_TEMPERATURE_K = 1000.0;

  /** Gibbs energy change from the reference pressure of the polynomials, 1 atm, to 1 bar, divided by RT. */
  private static final double ATMOSPHERE_TO_BAR = -Math.log(1.01325);

  /** Name in the NeqSim component database. */
  private final String componentName;

  /** Number of H, O, N, C and S atoms in the molecule. */
  private final int[] atoms;

  /** NASA coefficients a1 to a7 below 1000 K. */
  private final double[] lowCoefficients;

  /** NASA coefficients a1 to a7 above 1000 K. */
  private final double[] highCoefficients;

  /**
   * Creates a species.
   *
   * @param componentName name in the NeqSim component database
   * @param atoms number of H, O, N, C and S atoms
   * @param lowCoefficients NASA coefficients a1 to a7 below 1000 K
   * @param highCoefficients NASA coefficients a1 to a7 above 1000 K
   */
  ClausGasSpecies(String componentName, int[] atoms, double[] lowCoefficients, double[] highCoefficients) {
    this.componentName = componentName;
    this.atoms = atoms;
    this.lowCoefficients = lowCoefficients;
    this.highCoefficients = highCoefficients;
  }

  /**
   * Returns the name used in the component database.
   *
   * @return NeqSim component name
   */
  public String getComponentName() {
    return componentName;
  }

  /**
   * Returns the number of atoms of one element.
   *
   * @param element index in the order H, O, N, C, S
   * @return atoms per molecule
   */
  int getAtoms(int element) {
    return atoms[element];
  }

  /**
   * Calculates the enthalpy, with the heat of formation at 298.15 K.
   *
   * @param temperatureK temperature [K]
   * @return ideal-gas enthalpy [J/mol]
   */
  public double enthalpyJPerMol(double temperatureK) {
    double t = temperatureK;
    double[] a = coefficients(t);
    return R * (a[5] + t * (a[0] + t * (a[1] / 2.0 + t * (a[2] / 3.0 + t * (a[3] / 4.0 + t * a[4] / 5.0)))));
  }

  /**
   * Calculates the entropy at the reference pressure of the polynomials, 1 atm.
   *
   * @param temperatureK temperature [K]
   * @return ideal-gas entropy [J/(mol K)]
   */
  double entropyJPerMolK(double temperatureK) {
    double t = temperatureK;
    double[] a = coefficients(t);
    return R * (a[0] * Math.log(t) + t * (a[1] + t * (a[2] / 2.0 + t * (a[3] / 3.0 + t * a[4] / 4.0))) + a[6]);
  }

  /**
   * Calculates the standard Gibbs energy at 1 bar divided by RT.
   *
   * @param temperatureK temperature [K]
   * @return dimensionless standard Gibbs energy
   */
  double reducedGibbsEnergy(double temperatureK) {
    return enthalpyJPerMol(temperatureK) / (R * temperatureK) - entropyJPerMolK(temperatureK) / R + ATMOSPHERE_TO_BAR;
  }

  /**
   * Selects the polynomial for a temperature.
   *
   * @param temperatureK temperature [K]
   * @return NASA coefficients a1 to a7
   */
  private double[] coefficients(double temperatureK) {
    return temperatureK < SWITCH_TEMPERATURE_K ? lowCoefficients : highCoefficients;
  }
}

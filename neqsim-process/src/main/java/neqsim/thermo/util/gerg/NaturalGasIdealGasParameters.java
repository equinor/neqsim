package neqsim.thermo.util.gerg;

import org.netlib.util.doubleW;

/**
 * Shared 21-component ideal-gas Helmholtz-energy parameters and evaluation routines for AGA-8 DETAIL and GERG-2008
 * family equations of state.
 *
 * <p>
 * Both AGA-8 DETAIL (Starling and Savidge, 1992) and GERG-2008 (Kunz and Wagner, 2012) share the same Jaeschke and
 * Schley (1995) raw ideal-gas parameters ({@code n0i[1..21][1..7]} and {@code th0i[1..21][4..7]}) for the 21 natural
 * gas components in GERG slot order, referenced to 298.15 K and 101.325 kPa with {@code R_s = 8.31451 J/(mol K)}.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
final class NaturalGasIdealGasParameters {
  /** Number of standard natural gas components shared by AGA-8 DETAIL and GERG-2008. */
  static final int NATURAL_GAS_FLUIDS = 21;

  /** Ideal-gas reference temperature in K. */
  static final double REFERENCE_TEMPERATURE_K = 298.15;

  /** Ideal-gas reference pressure in kPa. */
  static final double REFERENCE_PRESSURE_KPA = 101.325;

  /** Reference gas constant used to fit the shared ideal-gas parameters, in J/(mol K). */
  static final double REFERENCE_GAS_CONSTANT = 8.31451;

  /**
   * Raw ideal-gas parameters for fluid slots 1–21 before reference-state transformation.
   *
   * <p>
   * Row index {@code slot - 1} corresponds to 1-based GERG/DETAIL fluid slots 1–21. Columns are ordered as
   * {@code {n0_1, n0_2, n0_3, n0_4, n0_5, n0_6, n0_7, th0_4, th0_5, th0_6, th0_7}}. The leading constants {@code n0_1}
   * and {@code n0_2} are precomputed from the published AGA-8/GERG tables so that ideal-gas enthalpy and entropy are
   * zero ({@code h^0 = 0}, {@code s^0 = 0}) at the reference state (298.15 K, 101.325 kPa).
   * </p>
   */
  private static final double[][] RAW_PARAMETERS = {
      // 1: Methane
      {29.83843397, -15999.69151, 4.00088, 0.76315, 0.0046, 8.74432, -4.46921, 820.659, 178.41, 1062.82, 1090.53},
      // 2: Nitrogen
      {17.56770785, -2801.729072, 3.50031, 0.13732, -0.1466, 0.90066, 0, 662.738, 680.562, 1740.06, 0},
      // 3: Carbon dioxide
      {20.65844696, -4902.171516, 3.50002, 2.04452, -1.06044, 2.03366, 0.01393, 919.306, 865.07, 483.553, 341.109},
      // 4: Ethane
      {36.73005938, -23639.65301, 4.00263, 4.33939, 1.23722, 13.1974, -6.01989, 559.314, 223.284, 1031.38, 1071.29},
      // 5: Propane
      {44.70909619, -31236.63551, 4.02939, 6.60569, 3.197, 19.1921, -8.37267, 479.856, 200.893, 955.312, 1027.29},
      // 6: Isobutane
      {34.30180349, -38525.50276, 4.06714, 8.97575, 5.25156, 25.1423, 16.1388, 438.27, 198.018, 1905.02, 893.765},
      // 7: n-Butane
      {36.53237783, -38957.80933, 4.33944, 9.44893, 6.89406, 24.4618, 14.7824, 468.27, 183.636, 1914.1, 903.185},
      // 8: Isopentane
      {43.17218626, -51198.30946, 4, 11.7618, 20.1101, 33.1688, 0, 292.503, 910.237, 1919.37, 0},
      // 9: n-Pentane
      {42.67837089, -45215.83, 4, 8.95043, 21.836, 33.4032, 0, 178.67, 840.538, 1774.25, 0},
      // 10: n-Hexane
      {46.99717188, -52746.83318, 4, 11.6977, 26.8142, 38.6164, 0, 182.326, 859.207, 1826.59, 0},
      // 11: n-Heptane
      {52.07631631, -57104.81056, 4, 13.7266, 30.4707, 43.5561, 0, 169.789, 836.195, 1760.46, 0},
      // 12: n-Octane
      {57.25830934, -60546.76385, 4, 15.6865, 33.8029, 48.1731, 0, 158.922, 815.064, 1693.07, 0},
      // 13: n-Nonane
      {62.09646901, -66600.12837, 4, 18.0241, 38.1235, 53.3415, 0, 156.854, 814.882, 1693.79, 0},
      // 14: n-Decane
      {65.93909154, -74131.45483, 4, 21.0069, 43.4931, 58.3657, 0, 164.947, 836.264, 1750.24, 0},
      // 15: Hydrogen
      {13.07520288, -5836.943696, 2.47906, 0.95806, 0.45444, 1.56039, -1.3756, 228.734, 326.843, 1651.71, 1671.69},
      // 16: Oxygen
      {16.8017173, -2318.32269, 3.50146, 1.07558, 1.01334, 0, 0, 2235.71, 1116.69, 0, 0},
      // 17: Carbon monoxide
      {17.45786899, -2635.244116, 3.50055, 1.02865, 0.00493, 0, 0, 1550.45, 704.525, 0, 0},
      // 18: Water
      {21.57882705, -7766.733078, 4.00392, 0.01059, 0.98763, 3.06904, 0, 268.795, 1141.41, 2507.37, 0},
      // 19: Hydrogen sulfide
      {21.5830944, -6069.035869, 4, 3.11942, 1.00243, 0, 0, 1833.63, 847.181, 0, 0},
      // 20: Helium
      {10.04639507, -745.375, 2.5, 0, 0, 0, 0, 0, 0, 0, 0},
      // 21: Argon
      {10.04639507, -745.375, 2.5, 0, 0, 0, 0, 0, 0, 0, 0},};

  /** Utility class. */
  private NaturalGasIdealGasParameters() {
  }

  /**
   * Populate the 1-based {@code n0i[1..21][1..7]} and {@code th0i[1..21][4..7]} tables with the raw ideal-gas
   * parameters before reference-state transformation.
   *
   * @param n0i destination ideal-gas coefficient matrix
   * @param th0i destination ideal-gas characteristic temperature matrix
   */
  static void loadRawParameters(double[][] n0i, double[][] th0i) {
    for (int i = 1; i <= NATURAL_GAS_FLUIDS; ++i) {
      double[] row = RAW_PARAMETERS[i - 1];
      for (int j = 1; j <= 7; ++j) {
        n0i[i][j] = row[j - 1];
      }
      for (int j = 4; j <= 7; ++j) {
        th0i[i][j] = row[j + 3];
      }
    }
  }

  /**
   * Apply the unscaled AGA-8 DETAIL ideal-gas reference-state shift for slots {@code 1..numFluids}.
   *
   * @param n0i ideal-gas coefficient matrix to transform in place
   * @param numFluids highest 1-based fluid slot to transform
   * @param gasConstant molar gas constant in J/(mol K)
   */
  static void transformDetailReferenceStates(double[][] n0i, int numFluids, double gasConstant) {
    double logD0 = Math.log(REFERENCE_PRESSURE_KPA / gasConstant / REFERENCE_TEMPERATURE_K);
    for (int i = 1; i <= numFluids; ++i) {
      n0i[i][3] = n0i[i][3] - 1;
      n0i[i][1] = n0i[i][1] - logD0;
    }
  }

  /**
   * Apply the GERG-2008 ideal-gas reference-state shift and gas-constant ratio scaling to one fluid slot.
   *
   * @param n0 ideal-gas coefficient row ({@code n0[1..7]}) to transform in place
   * @param gasConstant equation-of-state molar gas constant in J/(mol K)
   * @param idealGasConstant reference gas constant used for the raw ideal-gas parameters, in J/(mol K)
   */
  static void transformGergReferenceState(double[] n0, double gasConstant, double idealGasConstant) {
    double rsr = idealGasConstant / gasConstant;
    double d0 = REFERENCE_PRESSURE_KPA / gasConstant / REFERENCE_TEMPERATURE_K;
    n0[3] = n0[3] - 1;
    n0[2] = n0[2] + REFERENCE_TEMPERATURE_K;
    for (int j = 1; j <= 7; ++j) {
      n0[j] = rsr * n0[j];
    }
    n0[2] = n0[2] - REFERENCE_TEMPERATURE_K;
    n0[1] = n0[1] - Math.log(d0);
  }

  /**
   * Evaluate the dimensionless ideal-gas Helmholtz energy and its temperature derivatives for the Jaeschke and Schley
   * functional form.
   *
   * <p>
   * When {@code temperatureDerivative} is {@code true} (AGA-8 DETAIL convention), {@code a0[1]} receives
   * {@code (1/R) * partial(a0_dim)/partial(T)}. When {@code false} (GERG-2008 convention), {@code a0[1]} receives
   * {@code tau * partial(alpha0)/partial(tau)}. In both modes {@code a0[0]} is dimensionless {@code alpha0 = a0/(RT)}
   * and {@code a0[2]} is {@code tau^2 * partial^2(alpha0)/partial(tau)^2 = (T/R) * partial^2(a0_dim)/partial(T)^2}.
   * </p>
   *
   * @param temperature temperature in K
   * @param density molar density in mol/L
   * @param composition 1-based mole-fraction array
   * @param numFluids highest 1-based fluid slot to sum
   * @param n0i transformed ideal-gas coefficients
   * @param th0i ideal-gas characteristic temperatures in K
   * @param densityEpsilon lower density floor for {@code log(D)}
   * @param activeThreshold minimum mole fraction and characteristic temperature considered active
   * @param temperatureDerivative {@code true} for DETAIL's {@code partial/partial(T)} form, {@code false} for
   * GERG-2008's {@code tau * partial/partial(tau)} form
   * @param a0 destination array of at least length 3 receiving {@code a0[0..2]}
   */
  static void evaluateHelmholtz(double temperature, double density, double[] composition, int numFluids, double[][] n0i,
      double[][] th0i, double densityEpsilon, double activeThreshold, boolean temperatureDerivative, doubleW[] a0) {
    a0[0].val = 0;
    a0[1].val = 0;
    a0[2].val = 0;
    double logD = density > densityEpsilon ? Math.log(density) : Math.log(densityEpsilon);
    double logT = Math.log(temperature);

    for (int i = 1; i <= numFluids; ++i) {
      if (composition[i] > activeThreshold) {
        double logxD = logD + Math.log(composition[i]);
        double sumHyp0 = 0;
        double sumHyp1 = 0;
        double sumHyp2 = 0;
        for (int j = 4; j <= 7; ++j) {
          if (th0i[i][j] > activeThreshold) {
            double th0T = th0i[i][j] / temperature;
            double ep = Math.exp(th0T);
            double em = 1 / ep;
            double hsn = (ep - em) / 2;
            double hcn = (ep + em) / 2;
            double n0 = n0i[i][j];
            if (j == 4 || j == 6) {
              double logHyp = Math.log(Math.abs(hsn));
              sumHyp0 += n0 * logHyp;
              if (temperatureDerivative) {
                sumHyp1 += n0 * (logHyp - th0T * hcn / hsn);
                double ratio = th0T / hsn;
                double ratioSquared = ratio * ratio;
                sumHyp2 += n0 * ratioSquared;
              } else {
                sumHyp1 += n0 * th0T * hcn / hsn;
                sumHyp2 += n0 * (th0T / hsn) * (th0T / hsn);
              }
            } else {
              double logHyp = Math.log(Math.abs(hcn));
              sumHyp0 -= n0 * logHyp;
              if (temperatureDerivative) {
                sumHyp1 += -n0 * (logHyp - th0T * hsn / hcn);
                double ratio = th0T / hcn;
                double ratioSquared = ratio * ratio;
                sumHyp2 += n0 * ratioSquared;
              } else {
                sumHyp1 -= n0 * th0T * hsn / hcn;
                sumHyp2 += n0 * (th0T / hcn) * (th0T / hcn);
              }
            }
          }
        }
        a0[0].val += composition[i] * (logxD + n0i[i][1] + n0i[i][2] / temperature - n0i[i][3] * logT + sumHyp0);
        if (temperatureDerivative) {
          a0[1].val += composition[i] * (logxD + n0i[i][1] - n0i[i][3] * (1 + logT) + sumHyp1);
        } else {
          a0[1].val += composition[i] * (n0i[i][3] + n0i[i][2] / temperature + sumHyp1);
        }
        a0[2].val += -composition[i] * (n0i[i][3] + sumHyp2);
      }
    }
  }
}

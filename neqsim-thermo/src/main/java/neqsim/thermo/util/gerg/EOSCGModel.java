package neqsim.thermo.util.gerg;

import java.util.Arrays;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.netlib.util.StringW;
import org.netlib.util.doubleW;
import org.netlib.util.intW;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * EOS-CG-2021 multi-fluid Helmholtz equation of state kernel.
 *
 * <p>
 * Extends the 21-component {@link GERG2008} base kernel with the EOS-CG-2021 gas constant, seven additional CCS and
 * amine pure-fluid equations (slots 22–28: SO2, NH3, Cl2, HCl, MEA, DEA, MDEA), pure-fluid Gaussian bell-shaped
 * residual terms, the SO2 ideal-gas term, and the EOS-CG-2021 Table 4 binary reducing parameters.
 * </p>
 *
 * @author esol
 * @version $Id: $Id
 */
public class EOSCGModel extends GERG2008 {
  private static final Logger logger = LogManager.getLogger(EOSCGModel.class);

  /** Total number of 1-based fluid slots supported by EOS-CG-2021. */
  private static final int EOSCG_FLUIDS = 28;
  /** First 1-based fluid slot added beyond GERG-2008. */
  private static final int FIRST_EOSCG_SLOT = 22;
  /** 1-based fluid slot for sulfur dioxide (SO2). */
  private static final int SO2_SLOT = 22;
  /** EOS-CG-2021 molar gas constant in J/(mol K). */
  private static final double EOSCG_GAS_CONSTANT = 8.314462618;

  /**
   * Critical properties for added EOS-CG pure-fluid slots 22–28.
   *
   * <p>
   * Row order matches slots 22–28 (SO2, NH3, Cl2, HCl, MEA, DEA, MDEA). Columns: {@code {MM [g/mol], Dc [mol/L], Tc
   * [K]}}.
   * </p>
   */
  private static final double[][] ADDED_FLUID_CRITICAL = {
      // MM [g/mol], Dc [mol/L], Tc [K]
      {64.0638, 8.195, 430.64}, // 22: SO2
      {17.03052, 13.696, 405.56}, // 23: NH3
      {70.906, 8.060, 416.8654}, // 24: Cl2
      {36.4609, 11.870, 324.68}, // 25: HCl
      {61.0831, 5.390, 671.4}, // 26: MEA
      {105.1356, 3.300, 736.5}, // 27: DEA
      {119.1622, 2.720, 741.0}, // 28: MDEA (Neumann et al. 2022)
  };

  /**
   * Scalar ideal-gas reference parameters for added EOS-CG pure-fluid slots 22–28.
   *
   * <p>
   * Row order matches {@code ADDED_FLUID_CRITICAL}. Columns: {@code {a0_1, a0_2, c0, n0_7, th0_7}}, where {@code c0} is
   * {@code n0i[slot][3]} and {@code (n0_7, th0_7)} stores the optional slot-7 ideal-gas term (used by SO2 for its
   * {@code n * tau^-1} contribution).
   * </p>
   */
  private static final double[][] ADDED_FLUID_IDEAL_SCALARS = {
      // a0_1, a0_2, c0, n0_7, th0_7
      {-4.5414235721, 4.4732289572, 3.0, -0.0159272204, -1.0}, // 22: SO2
      {0.0, 0.0, 3.0, 0.0, 0.0}, // 23: NH3
      {0.0, 0.0, 2.5, 0.0, 0.0}, // 24: Cl2
      {-4.069044527, 4.0257768311, 2.5, 0.0, 0.0}, // 25: HCl
      {0.0, 0.0, 3.0, 0.0, 0.0}, // 26: MEA
      {0.0, 0.0, 3.0, 0.0, 0.0}, // 27: DEA
      {0.0, 0.0, 3.0, 0.0, 0.0}, // 28: MDEA
  };

  /**
   * Ideal-gas Planck-Einstein vibrational modes for added EOS-CG pure-fluid slots 22–28.
   *
   * <p>
   * Outer index matches {@code ADDED_FLUID_CRITICAL}. Each mode row has columns {@code {v_k, theta_k [K]}}; the loader
   * converts them to GERG-2008 {@code sinh(theta_k / (2 T))} form.
   * </p>
   */
  private static final double[][][] ADDED_FLUID_IDEAL_MODES = {
      // {v_k, theta_k [K]}
      {{1.0875, 783.0}, {1.916, 1864.0}}, // 22: SO2
      {{2.224, 1646.0}, {3.148, 3965.0}, {0.9579, 7231.0}}, // 23: NH3
      {{1.0256, 800.0}, {0.067756, 3000.0}, {0.14068, 8200.0}}, // 24: Cl2
      {{0.0033327, 0.924 * 324.68}, {0.935243, 12.32 * 324.68}, {0.209996, 19.41 * 324.68}}, // 25: HCl
      {{13.7, 970.0}, {11.1, 3380.0}}, // 26: MEA
      {{4.25, 96.0}, {37.7, 1165.0}}, // 27: DEA
      {{31.94, 800.0}, {29.98, 2382.0}}, // 28: MDEA
  };

  // Residual Helmholtz terms for slots 22–28 in normalized column order:
  // - Power terms (3 cols): {n, d, t}
  // - Exponential terms (4 cols): {n, d, t, c}
  // - Gaussian terms (7 cols): {n, d, t, eta, beta, gamma, epsilon}

  /** Residual terms for SO2 (slot 22): 5 power, 5 exponential, 6 Gaussian. */
  private static final double[][] SO2_RESIDUAL_TERMS = {
      // Power: {n, d, t}
      {0.01744413, 4, 1.0}, {1.814878, 1, 0.45}, {-2.246338, 1, 0.9994}, {-0.4602906, 2, 1.0}, {0.1097049, 3, 0.45},
      // Exponential: {n, d, t, c}
      {-0.9485769, 1, 2.907, 2}, {-0.8751541, 3, 2.992, 2}, {0.4228777, 2, 0.87, 1}, {-0.4174962, 2, 3.302, 2},
      {-0.002903451, 7, 1.002, 1},
      // Gaussian: {n, d, t, eta, beta, gamma, epsilon}
      {1.64041, 1, 1.15, 1.061, 0.967, 1.276, 0.832}, {-0.4103535, 1, 0.997, 0.945, 2.538, 0.738, 0.69},
      {-0.08316597, 3, 1.36, 1.741, 2.758, 0.71, 0.35}, {-0.2728126, 2, 2.086, 1.139, 1.062, 0.997, 0.961},
      {-0.1075782, 2, 0.855, 1.644, 1.039, 1.35, 0.981}, {-0.4348434, 1, 0.785, 0.647, 0.41, 0.919, 0.333}};

  /** Residual terms for NH3 (slot 23): 5 power, 3 exponential, 10 Gaussian. */
  private static final double[][] NH3_RESIDUAL_TERMS = {
      // Power: {n, d, t}
      {0.006132232, 4, 1.0}, {1.7395866, 1, 0.382}, {-2.2261792, 1, 1.0}, {-0.30127553, 2, 1.0}, {0.08967023, 3, 0.677},
      // Exponential: {n, d, t, c}
      {-0.076387037, 3, 2.915, 2}, {-0.84063963, 2, 3.51, 2}, {-0.27026327, 3, 1.063, 1},
      // Gaussian: {n, d, t, eta, beta, gamma, epsilon}
      {6.212578, 1, 0.655, 0.42776, 1.708, 1.036, -0.0726}, {-5.7844357, 1, 1.3, 0.6424, 1.4865, 1.2777, -0.1274},
      {2.4817542, 1, 3.1, 0.8175, 2.0915, 1.083, 0.7527}, {-2.3739168, 2, 1.4395, 0.7995, 2.43, 1.2906, 0.57},
      {0.01493697, 2, 1.623, 0.91, 0.488, 0.928, 2.2}, {-3.7749264, 1, 0.643, 0.3574, 1.1, 0.934, -0.243},
      {0.0006254348, 3, 1.13, 1.21, 0.85, 0.919, 2.96}, {-1.7359e-05, 3, 4.5, 4.14, 1.14, 1.852, 3.02},
      {-0.13462033, 1, 1.0, 22.56, 945.64, 1.05897, 0.9574}, {0.07749072839, 1, 4.0, 22.68, 993.85, 1.05277, 0.9576}};

  /** Residual terms for Cl2 (slot 24): 5 power, 5 exponential, 5 Gaussian. */
  private static final double[][] CL2_RESIDUAL_TERMS = {
      // Power: {n, d, t}
      {0.0245017, 4, 1.0}, {0.9132904, 1, 0.196}, {-1.72309, 1, 1.0}, {-0.3359344, 2, 1.08}, {0.1200495, 3, 0.39},
      // Exponential: {n, d, t, c}
      {-1.214889, 1, 1.64, 2}, {-0.10167, 3, 3.2, 2}, {0.6196819, 2, 1.32, 1}, {-0.6578512, 2, 2.163, 2},
      {-0.009159452, 7, 0.93, 1},
      // Gaussian: {n, d, t, eta, beta, gamma, epsilon}
      {1.909418, 1, 0.872, 0.969, 1.22, 1.142, 0.88}, {-0.07163412, 1, 2.08, 1.89, 6.8, 1.22, 0.73},
      {-0.1893345, 3, 1.6, 1.32, 3.5, 1.552, 0.28}, {-0.5698469, 2, 1.37, 1.012, 1.276, 1.135, 0.863},
      {-0.8964496, 2, 1.05, 0.98, 1.6, 0.754, 0.554}};

  /** Residual terms for HCl (slot 25): 5 power, 5 exponential, 5 Gaussian. */
  private static final double[][] HCL_RESIDUAL_TERMS = {
      // Power: {n, d, t}
      {0.01952802, 4, 1.0}, {1.926809, 1, 0.553}, {-2.835744, 1, 1.037}, {-0.2276121, 2, 0.817}, {0.08843713, 3, 0.378},
      // Exponential: {n, d, t, c}
      {-2.433471, 1, 1.523, 2}, {-0.2636625, 3, 2.656, 2}, {0.6307008, 2, 1.338, 1}, {-0.6382638, 2, 2.828, 2},
      {-0.006851438, 7, 0.75, 1},
      // Gaussian: {n, d, t, eta, beta, gamma, epsilon}
      {7.363661, 1, 0.644, 1.141, 0.95, 1.56, 0.855}, {-1.262993, 1, 2.892, 1.162, 0.92, 1.14, 0.91},
      {-0.006539739, 3, 0.76, 34.6, 1550, 1.06, 0.942}, {-0.8752692, 2, 1.323, 1.175, 1.2, 0.94, 0.702},
      {-3.224835, 2, 0.693, 0.99, 0.89, 1.25, 0.487}};

  /** Residual terms for MEA (slot 26): 5 power, 5 exponential, 4 Gaussian. */
  private static final double[][] MEA_RESIDUAL_TERMS = {
      // Power: {n, d, t}
      {0.034371657, 4, 1.0}, {2.804815, 1, 0.53}, {-3.5328022, 1, 1.146}, {-0.26052106, 2, 0.95},
      {0.073728099, 3, 0.35},
      // Exponential: {n, d, t, c}
      {-0.9232864, 1, 1.47, 2}, {-0.15243636, 3, 2.8, 2}, {0.44837938, 2, 0.9, 1}, {-0.17517565, 2, 3.0, 2},
      {-0.012936362, 7, 0.83, 1},
      // Gaussian: {n, d, t, eta, beta, gamma, epsilon}
      {1.0823719, 1, 1.03, 0.71, 1.82, 1.04, 0.84}, {-0.56755523, 1, 0.76, 1.16, 1.5, 1.04, 0.77},
      {-0.38808402, 3, 0.7, 0.733, 1.74, 1.04, 0.6}, {-6.7388446, 3, 1.04, 4.08, 57.0, 1.37, 0.59}};

  /** Residual terms for DEA (slot 27): 5 power, 5 exponential, 5 Gaussian. */
  private static final double[][] DEA_RESIDUAL_TERMS = {
      // Power: {n, d, t}
      {0.066088158, 4, 1.0}, {6.1059245, 1, 0.507}, {-7.0526968, 1, 0.907}, {-0.29739545, 2, 1.22},
      {0.11592105, 3, 0.649},
      // Exponential: {n, d, t, c}
      {-1.8616953, 1, 2.14, 2}, {-0.97392153, 3, 2.89, 2}, {0.14690655, 2, 1.54, 1}, {-0.63284478, 2, 3.34, 2},
      {-0.037820123, 7, 0.998, 1},
      // Gaussian: {n, d, t, eta, beta, gamma, epsilon}
      {2.774726, 1, 0.92, 0.8971, 0.9691, 1.216, 0.6694}, {-1.0230468, 1, 1.16, 1.499, 1.518, 0.6775, 0.6466},
      {-0.19552536, 3, 1.43, 1.681, 1.328, 0.7815, 0.6669}, {-0.14997584, 2, 1.24, 1.661, 1.23, 0.8796, 1.189},
      {-0.23421918, 2, 0.801, 1.245, 1.112, 1.357, 1.248}};

  /** Residual terms for MDEA (slot 28, Neumann et al. 2022): 5 power, 5 exponential, 5 Gaussian. */
  private static final double[][] MDEA_RESIDUAL_TERMS = {
      // Power: {n, d, t}
      {0.05001068, 4, 1.0}, {1.629696, 1, 0.24}, {-2.307822, 1, 0.98}, {-0.6606441, 2, 1.18}, {0.2677026, 3, 0.38},
      // Exponential: {n, d, t, c}
      {-1.858733, 1, 2.9, 2}, {-1.686275, 3, 3.03, 2}, {0.3534702, 2, 0.67, 1}, {-2.007864, 2, 3.0, 2},
      {-0.03826392, 7, 0.72, 1},
      // Gaussian: {n, d, t, eta, beta, gamma, epsilon}
      {4.058964, 1, 1.63, 1.22, 1.02, 1.4, 0.846}, {-0.009984452, 1, 2.1, 19.6, 1000.0, 1.08, 0.93},
      {-0.2906544, 3, 1.91, 1.5, 1.3, 1.38, 0.98}, {-0.6089361, 2, 1.92, 1.36, 1.3, 1.19, 0.699},
      {-0.6822699, 2, 2.0, 1.6, 1.19, 1.02, 0.698}};

  /** Residual term tables indexed in {@code ADDED_FLUID_CRITICAL} order (slots 22–28). */
  private static final double[][][] ADDED_FLUID_RESIDUAL_TERMS = {SO2_RESIDUAL_TERMS, NH3_RESIDUAL_TERMS,
      CL2_RESIDUAL_TERMS, HCL_RESIDUAL_TERMS, MEA_RESIDUAL_TERMS, DEA_RESIDUAL_TERMS, MDEA_RESIDUAL_TERMS};

  int[] kgauss = new int[EOSCG_FLUIDS + 1];
  double[][] eta_pure = new double[EOSCG_FLUIDS + 1][MaxTrmP + 1];
  double[][] beta_pure = new double[EOSCG_FLUIDS + 1][MaxTrmP + 1];
  double[][] gamma_pure = new double[EOSCG_FLUIDS + 1][MaxTrmP + 1];
  double[][] epsilon_pure = new double[EOSCG_FLUIDS + 1][MaxTrmP + 1];

  /**
   * Default constructor for the 28-component EOS-CG multi-fluid kernel.
   */
  public EOSCGModel() {
    super(EOSCG_FLUIDS);
    NcGERG = EOSCG_FLUIDS;
  }

  /** {@inheritDoc} */
  @Override
  double gasConstant() {
    return EOSCG_GAS_CONSTANT;
  }

  /** {@inheritDoc} */
  @Override
  double idealGasConstant() {
    return EOSCG_GAS_CONSTANT;
  }

  /**
   * Calculate molar mass of the mixture.
   *
   * @param x mole-fraction array in 1-based EOS-CG fluid order
   * @param Mm receives the molar mass in g/mol
   */
  public void MolarMassEOSCG(double[] x, doubleW Mm) {
    MolarMassGERG(x, Mm);
  }

  /**
   * Calculate pressure and compressibility factor at a given temperature, density, and composition.
   *
   * @param T temperature in K
   * @param D molar density in mol/L
   * @param x mole-fraction array in 1-based EOS-CG fluid order
   * @param P receives the pressure in kPa
   * @param Z receives the compressibility factor
   */
  public void PressureEOSCG(double T, double D, double[] x, doubleW P, doubleW Z) {
    PressureGERG(T, D, x, P, Z);
  }

  /**
   * Calculate molar density as a function of temperature and pressure.
   *
   * @param iFlag solver mode flag (0 gas, 1 gas with stability check, 2 liquid search)
   * @param T temperature in K
   * @param P pressure in kPa
   * @param x mole-fraction array in 1-based EOS-CG fluid order
   * @param D receives the molar density in mol/L (negative input provides a liquid initial guess)
   * @param ierr receives the error code (0 on success)
   * @param herr receives the error message when {@code ierr.val != 0}
   */
  public void DensityEOSCG(int iFlag, double T, double P, double[] x, doubleW D, intW ierr, StringW herr) {
    DensityGERG(iFlag, T, P, x, D, ierr, herr);
  }

  /**
   * Calculate thermodynamic properties as a function of temperature, density, and composition.
   *
   * @param T temperature in K
   * @param D molar density in mol/L
   * @param x mole-fraction array in 1-based EOS-CG fluid order
   * @param P receives pressure in kPa
   * @param Z receives compressibility factor
   * @param dPdD receives first density derivative of pressure in kPa/(mol/L)
   * @param d2PdD2 receives second density derivative of pressure in kPa/(mol/L)^2
   * @param d2PdTD receives mixed temperature-density derivative of pressure in kPa/(mol/L)/K
   * @param dPdT receives temperature derivative of pressure in kPa/K
   * @param U receives molar internal energy in J/mol
   * @param H receives molar enthalpy in J/mol
   * @param S receives molar entropy in J/(mol K)
   * @param Cv receives molar isochoric heat capacity in J/(mol K)
   * @param Cp receives molar isobaric heat capacity in J/(mol K)
   * @param W receives speed of sound in m/s
   * @param G receives molar Gibbs energy in J/mol
   * @param JT receives Joule-Thomson coefficient in K/kPa
   * @param Kappa receives isentropic exponent
   * @param A receives molar Helmholtz energy in J/mol
   */
  public void PropertiesEOSCG(double T, double D, double[] x, doubleW P, doubleW Z, doubleW dPdD, doubleW d2PdD2,
      doubleW d2PdTD, doubleW dPdT, doubleW U, doubleW H, doubleW S, doubleW Cv, doubleW Cp, doubleW W, doubleW G,
      doubleW JT, doubleW Kappa, doubleW A) {
    PropertiesGERG(T, D, x, P, Z, dPdD, d2PdD2, d2PdTD, dPdT, U, H, S, Cv, Cp, W, G, JT, Kappa, A);
  }

  /**
   * Initialize all constants and parameters of the EOS-CG-2021 model.
   */
  public void SetupEOSCG() {
    SetupGERG();
  }

  /**
   * Calculate the dimensionless ideal-gas Helmholtz energy and its temperature derivatives.
   *
   * @param T temperature in K
   * @param D molar density in mol/L
   * @param x mole-fraction array in 1-based EOS-CG fluid order
   * @param a0 receives ideal-gas Helmholtz energy and derivatives
   */
  void Alpha0EOSCG(double T, double D, double[] x, doubleW[] a0) {
    Alpha0GERG(T, D, x, a0);
  }

  /**
   * Calculate the dimensionless residual Helmholtz energy and its derivatives with respect to tau and delta.
   *
   * @param itau set greater than 0 to compute tau derivatives
   * @param idelta highest density derivative order requested (reserved)
   * @param T temperature in K
   * @param D molar density in mol/L
   * @param x mole-fraction array in 1-based EOS-CG fluid order
   * @param ar receives residual Helmholtz energy and derivatives
   */
  void AlpharEOSCG(int itau, int idelta, double T, double D, double[] x, doubleW[][] ar) {
    AlpharGERG(itau, idelta, T, D, x, ar);
  }

  /**
   * Calculate the pseudo-critical point as the mole-fraction average of critical temperatures and volumes.
   *
   * @param x mole-fraction array in 1-based EOS-CG fluid order
   * @param Tcx receives pseudo-critical temperature in K
   * @param Dcx receives pseudo-critical density in mol/L
   */
  void PseudoCriticalPointEOSCG(double[] x, doubleW Tcx, doubleW Dcx) {
    PseudoCriticalPointGERG(x, Tcx, Dcx);
  }

  /** {@inheritDoc} */
  @Override
  void Alpha0GERG(double T, double D, double[] x, doubleW[] a0) {
    super.Alpha0GERG(T, D, x, a0);
    if (x[SO2_SLOT] > epsilon && th0i[SO2_SLOT][7] < -0.5) {
      // Special term n * tau^-1 = n * T / Tc
      double term = n0i[SO2_SLOT][7] * T / Tc[SO2_SLOT];
      a0[0].val += x[SO2_SLOT] * term;
      a0[1].val += x[SO2_SLOT] * (-term);
      a0[2].val += x[SO2_SLOT] * 2 * term;
    }
  }

  /** {@inheritDoc} */
  @Override
  void tTermsGERG(double lntau, double[] x) {
    super.tTermsGERG(lntau, x);
    for (int i = FIRST_EOSCG_SLOT; i <= NcGERG; ++i) {
      if (x[i] > epsilon) {
        for (int k = 1 + kpol[i] + kexp[i]; k <= kpol[i] + kexp[i] + kgauss[i]; ++k) {
          taup[i][k] = noik[i][k] * Math.exp(toik[i][k] * lntau);
        }
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  void AlpharGERG(int itau, int idelta, double T, double D, double[] x, doubleW[][] ar) {
    super.AlpharGERG(itau, idelta, T, D, x, ar);
    boolean hasGaussianComponent = false;
    for (int i = FIRST_EOSCG_SLOT; i <= NcGERG; ++i) {
      if (x[i] > epsilon && kgauss[i] > 0) {
        hasGaussianComponent = true;
        break;
      }
    }
    if (!hasGaussianComponent) {
      return;
    }

    // The base evaluation has cached the reducing point for this exact composition.
    double del = D / Drold;
    double tau = Trold / T;
    double[] delp = new double[7 + 1];
    delp[1] = del;
    for (int p = 2; p <= 7; ++p) {
      delp[p] = delp[p - 1] * del;
    }

    for (int i = FIRST_EOSCG_SLOT; i <= NcGERG; ++i) {
      if (x[i] > epsilon) {
        for (int k = 1 + kpol[i] + kexp[i]; k <= kpol[i] + kexp[i] + kgauss[i]; ++k) {
          double delta = del;
          double tau_val = tau;
          double d_val = doik[i][k];
          double t_val = toik[i][k];
          double eta = eta_pure[i][k];
          double eps = epsilon_pure[i][k];
          double beta = beta_pure[i][k];
          double gam = gamma_pure[i][k];
          double Delta = delta - eps;
          double Theta = tau_val - gam;
          double exp_val = Math.exp(-eta * Delta * Delta - beta * Theta * Theta);
          double ndt = x[i] * delp[(int) d_val] * taup[i][k] * exp_val;

          double term_d = d_val - 2 * eta * delta * Delta;
          ar[0][1].val += ndt * term_d;

          double delta_term_d_prime = -2 * eta * delta * (2 * delta - eps);
          double term_d2 = term_d * term_d - term_d + delta_term_d_prime;
          ar[0][2].val += ndt * term_d2;

          if (itau > 0) {
            ar[0][0].val += ndt;

            double term_t = t_val - 2 * beta * tau_val * Theta;
            ar[1][0].val += ndt * term_t;

            double tau_term_t_prime = -2 * beta * tau_val * (2 * tau_val - gam);
            double term_t2 = term_t * term_t - term_t + tau_term_t_prime;
            ar[2][0].val += ndt * term_t2;

            ar[1][1].val += ndt * term_t * term_d;
            ar[1][2].val += ndt * term_t * term_d2;

            double delta2_term_d_double_prime = -4 * eta * delta * delta;
            double delta_B_prime = 2 * term_d * delta_term_d_prime + delta2_term_d_double_prime;
            double term_d3 = term_d * term_d2 + delta_B_prime - 2 * term_d2;
            ar[0][3].val += ndt * term_d3;
          }
        }
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  void configureMixture() {
    NcGERG = EOSCG_FLUIDS;
    Arrays.fill(kgauss, 0);
    configureAddedPureFluids();
    applyEOSCG2021ReducingParameters();
  }

  /**
   * Populate pure-fluid critical, residual, and ideal-gas parameters for EOS-CG slots 22–28.
   */
  private void configureAddedPureFluids() {
    for (int idx = 0; idx < ADDED_FLUID_CRITICAL.length; idx++) {
      int slot = FIRST_EOSCG_SLOT + idx;
      loadPureFluid(slot, ADDED_FLUID_CRITICAL[idx], ADDED_FLUID_RESIDUAL_TERMS[idx], ADDED_FLUID_IDEAL_SCALARS[idx],
          ADDED_FLUID_IDEAL_MODES[idx]);
    }
  }

  /**
   * Load one added EOS-CG pure fluid into the GERG/EOS-CG parameter arrays.
   *
   * <p>
   * Residual rows are ordered as power terms {@code {n, d, t}}, exponential terms {@code {n, d, t, c}}, and Gaussian
   * terms {@code {n, d, t, eta, beta, gamma, epsilon}}. Ideal-gas Planck-Einstein vibrational modes {@code {v_k,
   * theta_k}} are converted to GERG-2008 {@code sinh(theta_k / (2 T))} form.
   * </p>
   *
   * @param slot 1-based EOS-CG fluid slot (22–28)
   * @param critical critical constants {@code {MM [g/mol], Dc [mol/L], Tc [K]}}
   * @param residualTerms residual Helmholtz term rows
   * @param idealScalars scalar ideal-gas parameters {@code {a0_1, a0_2, c0, n0_7, th0_7}}
   * @param idealModes Planck-Einstein vibrational mode rows {@code {v_k, theta_k [K]}}
   */
  private void loadPureFluid(int slot, double[] critical, double[][] residualTerms, double[] idealScalars,
      double[][] idealModes) {
    MMiGERG[slot] = critical[0];
    Dc[slot] = critical[1];
    Tc[slot] = critical[2];

    int polCount = 0;
    int expCount = 0;
    int gaussCount = 0;
    int k = 1;
    for (double[] term : residualTerms) {
      noik[slot][k] = term[0];
      doik[slot][k] = (int) term[1];
      toik[slot][k] = term[2];
      if (term.length == 3) {
        coik[slot][k] = 0;
        polCount++;
      } else if (term.length == 4) {
        coik[slot][k] = (int) term[3];
        expCount++;
      } else if (term.length == 7) {
        eta_pure[slot][k] = term[3];
        beta_pure[slot][k] = term[4];
        gamma_pure[slot][k] = term[5];
        epsilon_pure[slot][k] = term[6];
        gaussCount++;
      } else {
        throw new IllegalStateException("Unsupported EOS-CG residual term length " + term.length + " for slot " + slot);
      }
      k++;
    }
    kpol[slot] = polCount;
    kexp[slot] = expCount;
    kgauss[slot] = gaussCount;

    for (int j = 4; j <= 7; j++) {
      n0i[slot][j] = 0.0;
      th0i[slot][j] = 0.0;
    }
    double a01 = idealScalars[0];
    double a02 = idealScalars[1];
    double c0 = idealScalars[2];
    double tc = critical[2];
    double sumV = 0.0;
    double sumVTheta = 0.0;
    for (int m = 0; m < idealModes.length; m++) {
      double v = idealModes[m][0];
      double theta = idealModes[m][1];
      n0i[slot][4 + m] = v;
      th0i[slot][4 + m] = theta / 2.0;
      sumV += v;
      sumVTheta += v * theta;
    }
    n0i[slot][1] = a01 + c0 * Math.log(tc) + sumV * Math.log(2.0);
    n0i[slot][2] = a02 * tc - sumVTheta / 2.0;
    n0i[slot][3] = c0;
    n0i[slot][7] = idealScalars[3];
    th0i[slot][7] = idealScalars[4];
  }

  /**
   * Apply binary reducing parameters and departure weights from EOS-CG-2021 Table 4.
   */
  private void applyEOSCG2021ReducingParameters() {
    // EOS-CG-2021 Table 4: beta_T, gamma_T, beta_v, gamma_v, and F_ij.
    setReducingParameter(3, 18, 1.030538, 0.828472, 1.021392, 0.895156, 1.000000); // CO2 + H2O
    setReducingParameter(27, 21, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // DEA + Ar
    setReducingParameter(2, 3, 1.005895, 1.107654, 0.977795, 1.047578, 1.000000); // N2 + CO2
    setReducingParameter(25, 21, 1.000000, 1.074563, 1.000000, 1.001236, 0.000000); // HCl + Ar
    setReducingParameter(3, 16, 1.000000, 1.031986, 1.000000, 1.084460, 0.000000); // CO2 + O2
    setReducingParameter(24, 21, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // Cl2 + Ar
    setReducingParameter(3, 21, 0.998705, 1.039675, 1.003766, 1.013833, 1.000000); // CO2 + Ar
    setReducingParameter(21, 23, 1.146326, 0.998353, 0.756526, 1.041113, 1.000000); // Ar + NH3
    setReducingParameter(3, 17, 0.989782, 1.162130, 1.033802, 1.000162, 1.000000); // CO2 + CO
    setReducingParameter(28, 21, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MDEA + Ar
    setReducingParameter(3, 15, 0.979000, 1.961000, 1.198000, 0.842000, 1.000000); // CO2 + H2
    setReducingParameter(17, 15, 1.078000, 1.105000, 1.037000, 1.040000, 1.000000); // CO + H2
    setReducingParameter(1, 3, 1.022624, 0.975665, 0.999518, 1.002807, 1.000000); // CH4 + CO2
    setReducingParameter(1, 17, 0.987412, 0.987473, 0.997341, 1.006103, 0.000000); // CH4 + CO
    setReducingParameter(3, 19, 1.016035, 0.926019, 0.906631, 1.024086, 0.000000); // CO2 + H2S
    setReducingParameter(17, 19, 1.025537, 1.022750, 0.795660, 1.101731, 0.000000); // CO + H2S
    setReducingParameter(3, 22, 1.020063, 1.007975, 0.889865, 1.005778, 0.000000); // CO2 + SO2
    setReducingParameter(22, 17, 1.000000, 1.177903, 1.000000, 1.007241, 0.000000); // SO2 + CO
    setReducingParameter(26, 3, 1.000000, 1.070000, 1.000000, 1.000000, 0.000000); // MEA + CO2
    setReducingParameter(26, 17, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MEA + CO
    setReducingParameter(27, 3, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // DEA + CO2
    setReducingParameter(27, 17, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // DEA + CO
    setReducingParameter(25, 3, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // HCl + CO2
    setReducingParameter(25, 17, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // HCl + CO
    setReducingParameter(24, 3, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // Cl2 + CO2
    setReducingParameter(24, 17, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // Cl2 + CO
    setReducingParameter(23, 3, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // NH3 + CO2
    setReducingParameter(17, 23, 1.057512, 0.952705, 0.739937, 1.707000, 0.000000); // CO + NH3
    setReducingParameter(28, 3, 1.081000, 1.386000, 1.000000, 1.000000, 0.000000); // MDEA + CO2
    setReducingParameter(28, 17, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MDEA + CO
    setReducingParameter(2, 18, 1.048054, 0.805147, 0.926245, 0.733443, 1.000000); // N2 + H2O
    setReducingParameter(1, 15, 1.010000, 1.440000, 1.086000, 0.804000, 1.000000); // CH4 + H2
    setReducingParameter(16, 18, 1.253060, 0.807842, 1.028197, 0.873460, 0.601700); // O2 + H2O
    setReducingParameter(15, 19, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // H2 + H2S
    setReducingParameter(18, 21, 0.679104, 0.921000, 0.940398, 1.050952, 0.000000); // H2O + Ar
    setReducingParameter(22, 15, 1.000000, 1.940852, 1.000000, 1.035171, 0.000000); // SO2 + H2
    setReducingParameter(17, 18, 0.956090, 0.823984, 0.940426, 0.766756, 0.989700); // CO + H2O
    setReducingParameter(26, 15, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MEA + H2
    setReducingParameter(15, 18, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // H2 + H2O
    setReducingParameter(27, 15, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // DEA + H2
    setReducingParameter(1, 18, 1.263000, 0.748000, 1.176000, 1.038000, 1.000000); // CH4 + H2O
    setReducingParameter(25, 15, 1.000000, 1.724556, 1.000000, 1.005948, 0.000000); // HCl + H2
    setReducingParameter(19, 18, 0.960526, 0.924026, 0.945818, 1.189702, 1.000000); // H2S + H2O
    setReducingParameter(24, 15, 1.000000, 1.914078, 1.000000, 1.035410, 0.000000); // Cl2 + H2
    setReducingParameter(22, 18, 1.019562, 0.916311, 1.094032, 0.962547, 0.000000); // SO2 + H2O
    setReducingParameter(15, 23, 0.988240, 1.126600, 1.010300, 0.729800, 1.000000); // H2 + NH3
    setReducingParameter(26, 18, 1.004000, 0.957300, 1.007600, 1.089160, 1.000000); // MEA + H2O
    setReducingParameter(28, 15, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MDEA + H2
    setReducingParameter(27, 18, 0.993200, 0.973400, 1.006000, 1.123000, 1.000000); // DEA + H2O
    setReducingParameter(1, 19, 1.011090, 0.961156, 1.012599, 1.040161, 0.000000); // CH4 + H2S
    setReducingParameter(25, 18, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // HCl + H2O
    setReducingParameter(22, 1, 0.999432, 1.115714, 1.315534, 1.119543, 0.000000); // SO2 + CH4
    setReducingParameter(24, 18, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // Cl2 + H2O
    setReducingParameter(26, 1, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MEA + CH4
    setReducingParameter(23, 18, 0.933585, 1.015826, 1.044759, 1.189754, 1.000000); // NH3 + H2O
    setReducingParameter(27, 1, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // DEA + CH4
    setReducingParameter(28, 18, 0.970000, 1.010000, 0.980000, 1.268700, 1.000000); // MDEA + H2O
    setReducingParameter(25, 1, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // HCl + CH4
    setReducingParameter(2, 16, 0.997191, 0.995157, 0.999522, 0.997082, 0.000000); // N2 + O2
    setReducingParameter(24, 1, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // Cl2 + CH4
    setReducingParameter(2, 21, 0.999442, 0.989311, 1.006697, 1.001549, 0.000000); // N2 + Ar
    setReducingParameter(1, 23, 1.022371, 0.940156, 1.006058, 1.069834, 0.000000); // CH4 + NH3
    setReducingParameter(2, 17, 1.002409, 0.994100, 1.000000, 1.001317, 0.000000); // N2 + CO
    setReducingParameter(28, 1, 1.000000, 1.625000, 1.074000, 1.000000, 0.000000); // MDEA + CH4
    setReducingParameter(2, 15, 1.027000, 1.240000, 0.993000, 0.773000, 1.000000); // N2 + H2
    setReducingParameter(22, 19, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // SO2 + H2S
    setReducingParameter(1, 2, 0.998099, 0.979273, 0.998721, 1.013950, 1.000000); // CH4 + N2
    setReducingParameter(26, 19, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MEA + H2S
    setReducingParameter(2, 19, 1.004692, 0.960174, 0.910394, 1.256844, 0.000000); // N2 + H2S
    setReducingParameter(27, 19, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // DEA + H2S
    setReducingParameter(22, 2, 1.045874, 1.194659, 0.903625, 1.215581, 0.000000); // SO2 + N2
    setReducingParameter(25, 19, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // HCl + H2S
    setReducingParameter(26, 2, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MEA + N2
    setReducingParameter(24, 19, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // Cl2 + H2S
    setReducingParameter(27, 2, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // DEA + N2
    setReducingParameter(23, 19, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // NH3 + H2S
    setReducingParameter(25, 2, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // HCl + N2
    setReducingParameter(28, 19, 1.000000, 1.059430, 1.000000, 1.140800, 0.000000); // MDEA + H2S
    setReducingParameter(24, 2, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // Cl2 + N2
    setReducingParameter(26, 22, 1.021293, 1.200045, 1.000000, 1.000000, 0.000000); // MEA + SO2
    setReducingParameter(2, 23, 1.057512, 0.952705, 0.739937, 1.447261, 0.000000); // N2 + NH3
    setReducingParameter(27, 22, 1.021293, 1.200045, 1.000000, 1.000000, 0.000000); // DEA + SO2
    setReducingParameter(28, 2, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MDEA + N2
    setReducingParameter(22, 25, 1.002605, 1.048380, 1.000000, 1.000000, 0.000000); // SO2 + HCl
    setReducingParameter(16, 21, 0.999039, 0.988822, 1.006502, 1.001341, 0.000000); // O2 + Ar
    setReducingParameter(24, 22, 1.015678, 0.927820, 1.024354, 1.016621, 0.000000); // Cl2 + SO2
    setReducingParameter(16, 17, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // O2 + CO
    setReducingParameter(23, 22, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // NH3 + SO2
    setReducingParameter(15, 16, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // H2 + O2
    setReducingParameter(28, 22, 1.000000, 1.037046, 1.000000, 1.097897, 0.000000); // MDEA + SO2
    setReducingParameter(1, 16, 1.000000, 0.950000, 1.000000, 1.000000, 0.000000); // CH4 + O2
    setReducingParameter(27, 26, 1.015703, 1.020484, 0.766762, 0.852448, 0.000000); // DEA + MEA
    setReducingParameter(16, 19, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // O2 + H2S
    setReducingParameter(26, 25, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MEA + HCl
    setReducingParameter(22, 16, 0.927961, 1.035878, 1.219246, 1.660632, 0.000000); // SO2 + O2
    setReducingParameter(26, 24, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MEA + Cl2
    setReducingParameter(26, 16, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MEA + O2
    setReducingParameter(23, 26, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // NH3 + MEA
    setReducingParameter(27, 16, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // DEA + O2
    setReducingParameter(28, 26, 1.000000, 0.805000, 1.000000, 1.000000, 0.000000); // MDEA + MEA
    setReducingParameter(25, 16, 1.000000, 1.069638, 1.000000, 1.001592, 0.000000); // HCl + O2
    setReducingParameter(27, 25, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // DEA + HCl
    setReducingParameter(24, 16, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // Cl2 + O2
    setReducingParameter(27, 24, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // DEA + Cl2
    setReducingParameter(23, 16, 1.000000, 1.118566, 1.000000, 1.000002, 0.000000); // NH3 + O2
    setReducingParameter(23, 27, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // NH3 + DEA
    setReducingParameter(28, 16, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MDEA + O2
    setReducingParameter(28, 27, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MDEA + DEA
    setReducingParameter(17, 21, 1.000000, 0.954216, 1.000000, 1.159721, 0.000000); // CO + Ar
    setReducingParameter(24, 25, 1.007373, 0.968865, 0.928100, 0.917288, 0.000000); // Cl2 + HCl
    setReducingParameter(15, 21, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // H2 + Ar
    setReducingParameter(23, 25, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // NH3 + HCl
    setReducingParameter(1, 21, 0.990954, 0.989843, 1.034630, 1.014679, 0.000000); // CH4 + Ar
    setReducingParameter(28, 25, 1.000000, 1.086325, 1.000000, 1.173873, 0.000000); // MDEA + HCl
    setReducingParameter(19, 21, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // H2S + Ar
    setReducingParameter(23, 24, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // NH3 + Cl2
    setReducingParameter(22, 21, 1.000000, 1.141020, 1.000000, 1.021291, 0.000000); // SO2 + Ar
    setReducingParameter(28, 24, 1.000000, 1.041648, 1.000000, 1.096224, 0.000000); // MDEA + Cl2
    setReducingParameter(26, 21, 1.000000, 1.000000, 1.000000, 1.000000, 0.000000); // MEA + Ar
    setReducingParameter(28, 23, 1.000000, 1.045755, 1.000000, 1.207629, 0.000000); // MDEA + NH3
  }

  /**
   * Store raw binary reducing parameters and departure weight in upper-triangular fluid index order.
   *
   * @param i first 1-based fluid index
   * @param j second 1-based fluid index
   * @param betaT temperature reducing asymmetry parameter
   * @param gammaT temperature reducing factor
   * @param betaV volume reducing asymmetry parameter
   * @param gammaV volume reducing factor
   * @param departureWeight departure function scaling factor F_ij
   */
  private void setReducingParameter(int i, int j, double betaT, double gammaT, double betaV, double gammaV,
      double departureWeight) {
    int row = Math.min(i, j);
    int col = Math.max(i, j);
    btij[row][col] = betaT;
    gtij[row][col] = gammaT;
    bvij[row][col] = betaV;
    gvij[row][col] = gammaV;
    fij[row][col] = departureWeight;
    fij[col][row] = departureWeight;
  }

  /**
   * Standalone verification entry point for EOS-CG.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    EOSCGModel test = new EOSCGModel();
    test.SetupEOSCG();

    double T = 400;
    doubleW D = new doubleW(12.79828626082062);
    doubleW P = new doubleW(50000.0d);
    intW ierr = new intW(0);
    doubleW Mm = new doubleW(0.0d);
    doubleW Z = new doubleW(0.0d);
    int iFlag = 0;
    StringW herr = new StringW("");

    double[] x = {0.0, 0.77824, 0.02, 0.06, 0.08, 0.03, 0.0015, 0.003, 0.0005, 0.00165, 0.00215, 0.00088, 0.00024,
        0.00015, 0.00009, 0.004, 0.005, 0.002, 0.0001, 0.0025, 0.007, 0.001, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0};

    test.MolarMassEOSCG(x, Mm);
    test.PressureEOSCG(T, D.val, x, P, Z);
    logger.info("pressure {}", P.val);
    logger.info("Z {}", Z.val);

    test.DensityEOSCG(iFlag, T, P.val, x, D, ierr, herr);
    logger.info("density {}", D.val);

    doubleW dPdD = new doubleW(0.0d);
    doubleW d2PdD2 = new doubleW(0.0d);
    doubleW d2PdTD = new doubleW(0.0d);
    doubleW dPdT = new doubleW(0.0d);
    doubleW U = new doubleW(0.0d);
    doubleW H = new doubleW(0.0d);
    doubleW S = new doubleW(0.0d);
    doubleW A = new doubleW(0.0d);
    doubleW Cv = new doubleW(0.0d);
    doubleW Cp = new doubleW(0.0d);
    doubleW W = new doubleW(0.0d);
    doubleW G = new doubleW(0.0d);
    doubleW JT = new doubleW(0.0d);
    doubleW Kappa = new doubleW(0.0d);
    test.PropertiesEOSCG(T, D.val, x, P, Z, dPdD, d2PdD2, d2PdTD, dPdT, U, H, S, Cv, Cp, W, G, JT, Kappa, A);

    logger.info("Molar mass [g/mol]: {}", Mm.val);
    logger.info("Molar density [mol/l]: {}", D.val);
    logger.info("Pressure [kPa]: {}", P.val);
    logger.info("Compressibility factor: {}", Z.val);
    logger.info("d(P)/d(rho) [kPa/(mol/l)]: {}", dPdD.val);
    logger.info("d^2(P)/d(rho)^2 [kPa/(mol/l)^2]: {}", d2PdD2.val);
    logger.info("d(P)/d(T) [kPa/K]: {}", dPdT.val);
    logger.info("Energy [J/mol]: {}", U.val);
    logger.info("Enthalpy [J/mol]: {}", H.val);
    logger.info("Entropy [J/mol-K]: {}", S.val);
    logger.info("Isochoric heat capacity [J/mol-K]: {}", Cv.val);
    logger.info("Isobaric heat capacity [J/mol-K]: {}", Cp.val);
    logger.info("Speed of sound [m/s]: {}", W.val);
    logger.info("Gibbs energy [J/mol]: {}", G.val);
    logger.info("Joule-Thomson coefficient [K/kPa]: {}", JT.val);
    logger.info("Isentropic exponent: {}", Kappa.val);
  }
}

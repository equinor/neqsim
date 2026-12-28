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
      a0[2].val += x[SO2_SLOT] * (2 * term);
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
    // SO2
    MMiGERG[22] = 64.0638;
    Dc[22] = 8.195;
    Tc[22] = 430.64;
    kpol[22] = 5;
    kexp[22] = 5;
    kgauss[22] = 6;

    // Power terms
    noik[22][1] = 0.01744413;
    toik[22][1] = 1.0;
    doik[22][1] = 4;
    coik[22][1] = 0;
    noik[22][2] = 1.814878;
    toik[22][2] = 0.45;
    doik[22][2] = 1;
    coik[22][2] = 0;
    noik[22][3] = -2.246338;
    toik[22][3] = 0.9994;
    doik[22][3] = 1;
    coik[22][3] = 0;
    noik[22][4] = -0.4602906;
    toik[22][4] = 1.0;
    doik[22][4] = 2;
    coik[22][4] = 0;
    noik[22][5] = 0.1097049;
    toik[22][5] = 0.45;
    doik[22][5] = 3;
    coik[22][5] = 0;

    // Exponential terms
    noik[22][6] = -0.9485769;
    toik[22][6] = 2.907;
    doik[22][6] = 1;
    coik[22][6] = 2;
    noik[22][7] = -0.8751541;
    toik[22][7] = 2.992;
    doik[22][7] = 3;
    coik[22][7] = 2;
    noik[22][8] = 0.4228777;
    toik[22][8] = 0.87;
    doik[22][8] = 2;
    coik[22][8] = 1;
    noik[22][9] = -0.4174962;
    toik[22][9] = 3.302;
    doik[22][9] = 2;
    coik[22][9] = 2;
    noik[22][10] = -0.002903451;
    toik[22][10] = 1.002;
    doik[22][10] = 7;
    coik[22][10] = 1;

    // Gaussian terms
    noik[22][11] = 1.64041;
    toik[22][11] = 1.15;
    doik[22][11] = 1;
    beta_pure[22][11] = 0.967;
    gamma_pure[22][11] = 1.276;
    epsilon_pure[22][11] = 0.832;
    eta_pure[22][11] = 1.061;
    noik[22][12] = -0.4103535;
    toik[22][12] = 0.997;
    doik[22][12] = 1;
    beta_pure[22][12] = 2.538;
    gamma_pure[22][12] = 0.738;
    epsilon_pure[22][12] = 0.69;
    eta_pure[22][12] = 0.945;
    noik[22][13] = -0.08316597;
    toik[22][13] = 1.36;
    doik[22][13] = 3;
    beta_pure[22][13] = 2.758;
    gamma_pure[22][13] = 0.71;
    epsilon_pure[22][13] = 0.35;
    eta_pure[22][13] = 1.741;
    noik[22][14] = -0.2728126;
    toik[22][14] = 2.086;
    doik[22][14] = 2;
    beta_pure[22][14] = 1.062;
    gamma_pure[22][14] = 0.997;
    epsilon_pure[22][14] = 0.961;
    eta_pure[22][14] = 1.139;
    noik[22][15] = -0.1075782;
    toik[22][15] = 0.855;
    doik[22][15] = 2;
    beta_pure[22][15] = 1.039;
    gamma_pure[22][15] = 1.35;
    epsilon_pure[22][15] = 0.981;
    eta_pure[22][15] = 1.644;
    noik[22][16] = -0.4348434;
    toik[22][16] = 0.785;
    doik[22][16] = 1;
    beta_pure[22][16] = 0.41;
    gamma_pure[22][16] = 0.919;
    epsilon_pure[22][16] = 0.333;
    eta_pure[22][16] = 0.647;

    // Alpha0
    n0i[22][1] = -4.5414235721 + 3.0 * Math.log(430.64) + 1.0875 * Math.log(2.0) + 1.916 * Math.log(2.0);
    n0i[22][2] = 4.4732289572 * 430.64 - 1.0875 * 783.0 / 2.0 - 1.916 * 1864.0 / 2.0;
    n0i[22][3] = 3.0;
    n0i[22][4] = 1.0875;
    th0i[22][4] = 783.0 / 2.0;
    n0i[22][5] = 1.916;
    th0i[22][5] = 1864.0 / 2.0;
    n0i[22][7] = -0.0159272204;
    th0i[22][7] = -1.0;

    // Ammonia (23)
    MMiGERG[23] = 17.03052;
    Dc[23] = 13.696;
    Tc[23] = 405.56;
    kpol[23] = 5;
    kexp[23] = 3;
    kgauss[23] = 10;
    noik[23][1] = 0.006132232;
    doik[23][1] = 4;
    toik[23][1] = 1.0;
    coik[23][1] = 0;
    noik[23][2] = 1.7395866;
    doik[23][2] = 1;
    toik[23][2] = 0.382;
    coik[23][2] = 0;
    noik[23][3] = -2.2261792;
    doik[23][3] = 1;
    toik[23][3] = 1.0;
    coik[23][3] = 0;
    noik[23][4] = -0.30127553;
    doik[23][4] = 2;
    toik[23][4] = 1.0;
    coik[23][4] = 0;
    noik[23][5] = 0.08967023;
    doik[23][5] = 3;
    toik[23][5] = 0.677;
    coik[23][5] = 0;
    noik[23][6] = -0.076387037;
    doik[23][6] = 3;
    toik[23][6] = 2.915;
    coik[23][6] = 2;
    noik[23][7] = -0.84063963;
    doik[23][7] = 2;
    toik[23][7] = 3.51;
    coik[23][7] = 2;
    noik[23][8] = -0.27026327;
    doik[23][8] = 3;
    toik[23][8] = 1.063;
    coik[23][8] = 1;
    int k = 9;
    noik[23][k] = 6.212578;
    doik[23][k] = 1;
    toik[23][k] = 0.655;
    eta_pure[23][k] = 0.42776;
    beta_pure[23][k] = 1.708;
    gamma_pure[23][k] = 1.036;
    epsilon_pure[23][k] = -0.0726;
    k++;
    noik[23][k] = -5.7844357;
    doik[23][k] = 1;
    toik[23][k] = 1.3;
    eta_pure[23][k] = 0.6424;
    beta_pure[23][k] = 1.4865;
    gamma_pure[23][k] = 1.2777;
    epsilon_pure[23][k] = -0.1274;
    k++;
    noik[23][k] = 2.4817542;
    doik[23][k] = 1;
    toik[23][k] = 3.1;
    eta_pure[23][k] = 0.8175;
    beta_pure[23][k] = 2.0915;
    gamma_pure[23][k] = 1.083;
    epsilon_pure[23][k] = 0.7527;
    k++;
    noik[23][k] = -2.3739168;
    doik[23][k] = 2;
    toik[23][k] = 1.4395;
    eta_pure[23][k] = 0.7995;
    beta_pure[23][k] = 2.43;
    gamma_pure[23][k] = 1.2906;
    epsilon_pure[23][k] = 0.57;
    k++;
    noik[23][k] = 0.01493697;
    doik[23][k] = 2;
    toik[23][k] = 1.623;
    eta_pure[23][k] = 0.91;
    beta_pure[23][k] = 0.488;
    gamma_pure[23][k] = 0.928;
    epsilon_pure[23][k] = 2.2;
    k++;
    noik[23][k] = -3.7749264;
    doik[23][k] = 1;
    toik[23][k] = 0.643;
    eta_pure[23][k] = 0.3574;
    beta_pure[23][k] = 1.1;
    gamma_pure[23][k] = 0.934;
    epsilon_pure[23][k] = -0.243;
    k++;
    noik[23][k] = 0.0006254348;
    doik[23][k] = 3;
    toik[23][k] = 1.13;
    eta_pure[23][k] = 1.21;
    beta_pure[23][k] = 0.85;
    gamma_pure[23][k] = 0.919;
    epsilon_pure[23][k] = 2.96;
    k++;
    noik[23][k] = -1.7359e-05;
    doik[23][k] = 3;
    toik[23][k] = 4.5;
    eta_pure[23][k] = 4.14;
    beta_pure[23][k] = 1.14;
    gamma_pure[23][k] = 1.852;
    epsilon_pure[23][k] = 3.02;
    k++;
    noik[23][k] = -0.13462033;
    doik[23][k] = 1;
    toik[23][k] = 1.0;
    eta_pure[23][k] = 22.56;
    beta_pure[23][k] = 945.64;
    gamma_pure[23][k] = 1.05897;
    epsilon_pure[23][k] = 0.9574;
    k++;
    noik[23][k] = 0.07749072839;
    doik[23][k] = 1;
    toik[23][k] = 4.0;
    eta_pure[23][k] = 22.68;
    beta_pure[23][k] = 993.85;
    gamma_pure[23][k] = 1.05277;
    epsilon_pure[23][k] = 0.9576;
    k++;
    n0i[23][3] = 3.0;
    n0i[23][4] = 2.224;
    th0i[23][4] = 1646.0 / 2.0;
    n0i[23][5] = 3.148;
    th0i[23][5] = 3965.0 / 2.0;
    n0i[23][6] = 0.9579;
    th0i[23][6] = 7231.0 / 2.0;
    n0i[23][1] = 0.0 + 3.0 * Math.log(405.56) + (2.224 + 3.148 + 0.9579) * Math.log(2.0);
    n0i[23][2] = 0.0 * 405.56 - (2.224 * 1646.0 + 3.148 * 3965.0 + 0.9579 * 7231.0) / 2.0;

    // Chlorine (24)
    MMiGERG[24] = 70.906;
    Dc[24] = 8.060;
    Tc[24] = 416.8654;
    kpol[24] = 5;
    kexp[24] = 5;
    kgauss[24] = 5;
    noik[24][1] = 0.0245017;
    doik[24][1] = 4;
    toik[24][1] = 1.0;
    coik[24][1] = 0;
    noik[24][2] = 0.9132904;
    doik[24][2] = 1;
    toik[24][2] = 0.196;
    coik[24][2] = 0;
    noik[24][3] = -1.72309;
    doik[24][3] = 1;
    toik[24][3] = 1.0;
    coik[24][3] = 0;
    noik[24][4] = -0.3359344;
    doik[24][4] = 2;
    toik[24][4] = 1.08;
    coik[24][4] = 0;
    noik[24][5] = 0.1200495;
    doik[24][5] = 3;
    toik[24][5] = 0.39;
    coik[24][5] = 0;
    noik[24][6] = -1.214889;
    doik[24][6] = 1;
    toik[24][6] = 1.64;
    coik[24][6] = 2;
    noik[24][7] = -0.10167;
    doik[24][7] = 3;
    toik[24][7] = 3.2;
    coik[24][7] = 2;
    noik[24][8] = 0.6196819;
    doik[24][8] = 2;
    toik[24][8] = 1.32;
    coik[24][8] = 1;
    noik[24][9] = -0.6578512;
    doik[24][9] = 2;
    toik[24][9] = 2.163;
    coik[24][9] = 2;
    noik[24][10] = -0.009159452;
    doik[24][10] = 7;
    toik[24][10] = 0.93;
    coik[24][10] = 1;
    k = 11;
    noik[24][k] = 1.909418;
    doik[24][k] = 1;
    toik[24][k] = 0.872;
    eta_pure[24][k] = 0.969;
    beta_pure[24][k] = 1.22;
    gamma_pure[24][k] = 1.142;
    epsilon_pure[24][k] = 0.88;
    k++;
    noik[24][k] = -0.07163412;
    doik[24][k] = 1;
    toik[24][k] = 2.08;
    eta_pure[24][k] = 1.89;
    beta_pure[24][k] = 6.8;
    gamma_pure[24][k] = 1.22;
    epsilon_pure[24][k] = 0.73;
    k++;
    noik[24][k] = -0.1893345;
    doik[24][k] = 3;
    toik[24][k] = 1.6;
    eta_pure[24][k] = 1.32;
    beta_pure[24][k] = 3.5;
    gamma_pure[24][k] = 1.552;
    epsilon_pure[24][k] = 0.28;
    k++;
    noik[24][k] = -0.5698469;
    doik[24][k] = 2;
    toik[24][k] = 1.37;
    eta_pure[24][k] = 1.012;
    beta_pure[24][k] = 1.276;
    gamma_pure[24][k] = 1.135;
    epsilon_pure[24][k] = 0.863;
    k++;
    noik[24][k] = -0.8964496;
    doik[24][k] = 2;
    toik[24][k] = 1.05;
    eta_pure[24][k] = 0.98;
    beta_pure[24][k] = 1.6;
    gamma_pure[24][k] = 0.754;
    epsilon_pure[24][k] = 0.554;
    k++;
    n0i[24][3] = 2.5;
    n0i[24][4] = 1.0256;
    th0i[24][4] = 800.0 / 2.0;
    n0i[24][5] = 0.067756;
    th0i[24][5] = 3000.0 / 2.0;
    n0i[24][6] = 0.14068;
    th0i[24][6] = 8200.0 / 2.0;
    n0i[24][1] = 0.0 + 2.5 * Math.log(416.8654) + (1.0256 + 0.067756 + 0.14068) * Math.log(2.0);
    n0i[24][2] = 0.0 * 416.8654 - (1.0256 * 800.0 + 0.067756 * 3000.0 + 0.14068 * 8200.0) / 2.0;

    // HCl (25)
    MMiGERG[25] = 36.4609;
    Dc[25] = 11.870;
    Tc[25] = 324.68;
    kpol[25] = 5;
    kexp[25] = 5;
    kgauss[25] = 5;
    noik[25][1] = 0.01952802;
    doik[25][1] = 4;
    toik[25][1] = 1.0;
    coik[25][1] = 0;
    noik[25][2] = 1.926809;
    doik[25][2] = 1;
    toik[25][2] = 0.553;
    coik[25][2] = 0;
    noik[25][3] = -2.835744;
    doik[25][3] = 1;
    toik[25][3] = 1.037;
    coik[25][3] = 0;
    noik[25][4] = -0.2276121;
    doik[25][4] = 2;
    toik[25][4] = 0.817;
    coik[25][4] = 0;
    noik[25][5] = 0.08843713;
    doik[25][5] = 3;
    toik[25][5] = 0.378;
    coik[25][5] = 0;
    noik[25][6] = -2.433471;
    doik[25][6] = 1;
    toik[25][6] = 1.523;
    coik[25][6] = 2;
    noik[25][7] = -0.2636625;
    doik[25][7] = 3;
    toik[25][7] = 2.656;
    coik[25][7] = 2;
    noik[25][8] = 0.6307008;
    doik[25][8] = 2;
    toik[25][8] = 1.338;
    coik[25][8] = 1;
    noik[25][9] = -0.6382638;
    doik[25][9] = 2;
    toik[25][9] = 2.828;
    coik[25][9] = 2;
    noik[25][10] = -0.006851438;
    doik[25][10] = 7;
    toik[25][10] = 0.75;
    coik[25][10] = 1;
    k = 11;
    noik[25][k] = 7.363661;
    doik[25][k] = 1;
    toik[25][k] = 0.644;
    eta_pure[25][k] = 1.141;
    beta_pure[25][k] = 0.95;
    gamma_pure[25][k] = 1.56;
    epsilon_pure[25][k] = 0.855;
    k++;
    noik[25][k] = -1.262993;
    doik[25][k] = 1;
    toik[25][k] = 2.892;
    eta_pure[25][k] = 1.162;
    beta_pure[25][k] = 0.92;
    gamma_pure[25][k] = 1.14;
    epsilon_pure[25][k] = 0.91;
    k++;
    noik[25][k] = -0.006539739;
    doik[25][k] = 3;
    toik[25][k] = 0.76;
    eta_pure[25][k] = 34.6;
    beta_pure[25][k] = 1550;
    gamma_pure[25][k] = 1.06;
    epsilon_pure[25][k] = 0.942;
    k++;
    noik[25][k] = -0.8752692;
    doik[25][k] = 2;
    toik[25][k] = 1.323;
    eta_pure[25][k] = 1.175;
    beta_pure[25][k] = 1.2;
    gamma_pure[25][k] = 0.94;
    epsilon_pure[25][k] = 0.702;
    k++;
    noik[25][k] = -3.224835;
    doik[25][k] = 2;
    toik[25][k] = 0.693;
    eta_pure[25][k] = 0.99;
    beta_pure[25][k] = 0.89;
    gamma_pure[25][k] = 1.25;
    epsilon_pure[25][k] = 0.487;
    k++;
    n0i[25][3] = 2.5;
    n0i[25][4] = 0.0033327;
    th0i[25][4] = 0.924 * 324.68 / 2.0;
    n0i[25][5] = 0.935243;
    th0i[25][5] = 12.32 * 324.68 / 2.0;
    n0i[25][6] = 0.209996;
    th0i[25][6] = 19.41 * 324.68 / 2.0;
    n0i[25][1] = -4.069044527 + 2.5 * Math.log(324.68) + (0.0033327 + 0.935243 + 0.209996) * Math.log(2.0);
    n0i[25][2] = 4.0257768311 * 324.68
        - (0.0033327 * 0.924 * 324.68 + 0.935243 * 12.32 * 324.68 + 0.209996 * 19.41 * 324.68) / 2.0;

    // MEA (26)
    MMiGERG[26] = 61.0831;
    Dc[26] = 5.390;
    Tc[26] = 671.4;
    kpol[26] = 5;
    kexp[26] = 5;
    kgauss[26] = 4;
    noik[26][1] = 0.034371657;
    doik[26][1] = 4;
    toik[26][1] = 1.0;
    coik[26][1] = 0;
    noik[26][2] = 2.804815;
    doik[26][2] = 1;
    toik[26][2] = 0.53;
    coik[26][2] = 0;
    noik[26][3] = -3.5328022;
    doik[26][3] = 1;
    toik[26][3] = 1.146;
    coik[26][3] = 0;
    noik[26][4] = -0.26052106;
    doik[26][4] = 2;
    toik[26][4] = 0.95;
    coik[26][4] = 0;
    noik[26][5] = 0.073728099;
    doik[26][5] = 3;
    toik[26][5] = 0.35;
    coik[26][5] = 0;
    noik[26][6] = -0.9232864;
    doik[26][6] = 1;
    toik[26][6] = 1.47;
    coik[26][6] = 2;
    noik[26][7] = -0.15243636;
    doik[26][7] = 3;
    toik[26][7] = 2.8;
    coik[26][7] = 2;
    noik[26][8] = 0.44837938;
    doik[26][8] = 2;
    toik[26][8] = 0.9;
    coik[26][8] = 1;
    noik[26][9] = -0.17517565;
    doik[26][9] = 2;
    toik[26][9] = 3.0;
    coik[26][9] = 2;
    noik[26][10] = -0.012936362;
    doik[26][10] = 7;
    toik[26][10] = 0.83;
    coik[26][10] = 1;
    k = 11;
    noik[26][k] = 1.0823719;
    doik[26][k] = 1;
    toik[26][k] = 1.03;
    eta_pure[26][k] = 0.71;
    beta_pure[26][k] = 1.82;
    gamma_pure[26][k] = 1.04;
    epsilon_pure[26][k] = 0.84;
    k++;
    noik[26][k] = -0.56755523;
    doik[26][k] = 1;
    toik[26][k] = 0.76;
    eta_pure[26][k] = 1.16;
    beta_pure[26][k] = 1.5;
    gamma_pure[26][k] = 1.04;
    epsilon_pure[26][k] = 0.77;
    k++;
    noik[26][k] = -0.38808402;
    doik[26][k] = 3;
    toik[26][k] = 0.7;
    eta_pure[26][k] = 0.733;
    beta_pure[26][k] = 1.74;
    gamma_pure[26][k] = 1.04;
    epsilon_pure[26][k] = 0.6;
    k++;
    noik[26][k] = -6.7388446;
    doik[26][k] = 3;
    toik[26][k] = 1.04;
    eta_pure[26][k] = 4.08;
    beta_pure[26][k] = 57.0;
    gamma_pure[26][k] = 1.37;
    epsilon_pure[26][k] = 0.59;
    k++;
    n0i[26][3] = 3.0;
    n0i[26][4] = 13.7;
    th0i[26][4] = 970.0 / 2.0;
    n0i[26][5] = 11.1;
    th0i[26][5] = 3380.0 / 2.0;
    n0i[26][1] = 0.0 + 3.0 * Math.log(671.4) + (13.7 + 11.1) * Math.log(2.0);
    n0i[26][2] = 0.0 * 671.4 - (13.7 * 970.0 + 11.1 * 3380.0) / 2.0;

    // DEA (27)
    MMiGERG[27] = 105.1356;
    Dc[27] = 3.300;
    Tc[27] = 736.5;
    kpol[27] = 5;
    kexp[27] = 5;
    kgauss[27] = 5;
    noik[27][1] = 0.066088158;
    doik[27][1] = 4;
    toik[27][1] = 1.0;
    coik[27][1] = 0;
    noik[27][2] = 6.1059245;
    doik[27][2] = 1;
    toik[27][2] = 0.507;
    coik[27][2] = 0;
    noik[27][3] = -7.0526968;
    doik[27][3] = 1;
    toik[27][3] = 0.907;
    coik[27][3] = 0;
    noik[27][4] = -0.29739545;
    doik[27][4] = 2;
    toik[27][4] = 1.22;
    coik[27][4] = 0;
    noik[27][5] = 0.11592105;
    doik[27][5] = 3;
    toik[27][5] = 0.649;
    coik[27][5] = 0;
    noik[27][6] = -1.8616953;
    doik[27][6] = 1;
    toik[27][6] = 2.14;
    coik[27][6] = 2;
    noik[27][7] = -0.97392153;
    doik[27][7] = 3;
    toik[27][7] = 2.89;
    coik[27][7] = 2;
    noik[27][8] = 0.14690655;
    doik[27][8] = 2;
    toik[27][8] = 1.54;
    coik[27][8] = 1;
    noik[27][9] = -0.63284478;
    doik[27][9] = 2;
    toik[27][9] = 3.34;
    coik[27][9] = 2;
    noik[27][10] = -0.037820123;
    doik[27][10] = 7;
    toik[27][10] = 0.998;
    coik[27][10] = 1;
    k = 11;
    noik[27][k] = 2.774726;
    doik[27][k] = 1;
    toik[27][k] = 0.92;
    eta_pure[27][k] = 0.8971;
    beta_pure[27][k] = 0.9691;
    gamma_pure[27][k] = 1.216;
    epsilon_pure[27][k] = 0.6694;
    k++;
    noik[27][k] = -1.0230468;
    doik[27][k] = 1;
    toik[27][k] = 1.16;
    eta_pure[27][k] = 1.499;
    beta_pure[27][k] = 1.518;
    gamma_pure[27][k] = 0.6775;
    epsilon_pure[27][k] = 0.6466;
    k++;
    noik[27][k] = -0.19552536;
    doik[27][k] = 3;
    toik[27][k] = 1.43;
    eta_pure[27][k] = 1.681;
    beta_pure[27][k] = 1.328;
    gamma_pure[27][k] = 0.7815;
    epsilon_pure[27][k] = 0.6669;
    k++;
    noik[27][k] = -0.14997584;
    doik[27][k] = 2;
    toik[27][k] = 1.24;
    eta_pure[27][k] = 1.661;
    beta_pure[27][k] = 1.23;
    gamma_pure[27][k] = 0.8796;
    epsilon_pure[27][k] = 1.189;
    k++;
    noik[27][k] = -0.23421918;
    doik[27][k] = 2;
    toik[27][k] = 0.801;
    eta_pure[27][k] = 1.245;
    beta_pure[27][k] = 1.112;
    gamma_pure[27][k] = 1.357;
    epsilon_pure[27][k] = 1.248;
    k++;
    n0i[27][3] = 3.0;
    n0i[27][4] = 4.25;
    th0i[27][4] = 96.0 / 2.0;
    n0i[27][5] = 37.7;
    th0i[27][5] = 1165.0 / 2.0;
    n0i[27][1] = 0.0 + 3.0 * Math.log(736.5) + (4.25 + 37.7) * Math.log(2.0);
    n0i[27][2] = 0.0 * 736.5 - (4.25 * 96.0 + 37.7 * 1165.0) / 2.0;

    // MDEA (28) - Neumann et al. (2022), included in EOS-CG-2021.
    MMiGERG[28] = 119.1622;
    Dc[28] = 2.720;
    Tc[28] = 741.0;
    kpol[28] = 5;
    kexp[28] = 5;
    kgauss[28] = 5;
    noik[28][1] = 0.05001068;
    doik[28][1] = 4;
    toik[28][1] = 1.0;
    coik[28][1] = 0;
    noik[28][2] = 1.629696;
    doik[28][2] = 1;
    toik[28][2] = 0.24;
    coik[28][2] = 0;
    noik[28][3] = -2.307822;
    doik[28][3] = 1;
    toik[28][3] = 0.98;
    coik[28][3] = 0;
    noik[28][4] = -0.6606441;
    doik[28][4] = 2;
    toik[28][4] = 1.18;
    coik[28][4] = 0;
    noik[28][5] = 0.2677026;
    doik[28][5] = 3;
    toik[28][5] = 0.38;
    coik[28][5] = 0;
    noik[28][6] = -1.858733;
    doik[28][6] = 1;
    toik[28][6] = 2.9;
    coik[28][6] = 2;
    noik[28][7] = -1.686275;
    doik[28][7] = 3;
    toik[28][7] = 3.03;
    coik[28][7] = 2;
    noik[28][8] = 0.3534702;
    doik[28][8] = 2;
    toik[28][8] = 0.67;
    coik[28][8] = 1;
    noik[28][9] = -2.007864;
    doik[28][9] = 2;
    toik[28][9] = 3.0;
    coik[28][9] = 2;
    noik[28][10] = -0.03826392;
    doik[28][10] = 7;
    toik[28][10] = 0.72;
    coik[28][10] = 1;
    k = 11;
    noik[28][k] = 4.058964;
    doik[28][k] = 1;
    toik[28][k] = 1.63;
    eta_pure[28][k] = 1.22;
    beta_pure[28][k] = 1.02;
    gamma_pure[28][k] = 1.4;
    epsilon_pure[28][k] = 0.846;
    k++;
    noik[28][k] = -0.009984452;
    doik[28][k] = 1;
    toik[28][k] = 2.1;
    eta_pure[28][k] = 19.6;
    beta_pure[28][k] = 1000.0;
    gamma_pure[28][k] = 1.08;
    epsilon_pure[28][k] = 0.93;
    k++;
    noik[28][k] = -0.2906544;
    doik[28][k] = 3;
    toik[28][k] = 1.91;
    eta_pure[28][k] = 1.5;
    beta_pure[28][k] = 1.3;
    gamma_pure[28][k] = 1.38;
    epsilon_pure[28][k] = 0.98;
    k++;
    noik[28][k] = -0.6089361;
    doik[28][k] = 2;
    toik[28][k] = 1.92;
    eta_pure[28][k] = 1.36;
    beta_pure[28][k] = 1.3;
    gamma_pure[28][k] = 1.19;
    epsilon_pure[28][k] = 0.699;
    k++;
    noik[28][k] = -0.6822699;
    doik[28][k] = 2;
    toik[28][k] = 2.0;
    eta_pure[28][k] = 1.6;
    beta_pure[28][k] = 1.19;
    gamma_pure[28][k] = 1.02;
    epsilon_pure[28][k] = 0.698;
    k++;
    n0i[28][3] = 3.0;
    n0i[28][4] = 31.94;
    th0i[28][4] = 800.0 / 2.0;
    n0i[28][5] = 29.98;
    th0i[28][5] = 2382.0 / 2.0;
    n0i[28][1] = 0.0 + 3.0 * Math.log(741.0) + (31.94 + 29.98) * Math.log(2.0);
    n0i[28][2] = 0.0 * 741.0 - (31.94 * 800.0 + 29.98 * 2382.0) / 2.0;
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

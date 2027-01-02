package neqsim.thermo.phase;

import java.util.Arrays;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentSAFTVRMie;

/**
 * Phase class for the SAFT-VR Mie equation of state following Lafitte et al. (2013).
 *
 * <p>
 * Implements the Helmholtz free energy as: A = A_ideal + A_mono + A_chain where A_mono comprises hard-sphere reference
 * plus first-order (a1) and second-order (a2) Barker-Henderson perturbation terms for the Mie potential, and A_chain is
 * the chain-connectivity correction. The perturbation terms use the Sutherland mean-field energy a1S with effective
 * packing fraction mapping and the B correction, following the exact formulation of Lafitte et al. J. Chem. Phys. 139,
 * 154504 (2013).
 * </p>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class PhaseSAFTVRMie extends PhaseSrkEos {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(PhaseSAFTVRMie.class);

  /** Highest derivative with respect to the packing fraction that the Helmholtz energy needs. */
  private static final int DENSITY_DERIVATIVES = 3;
  /** Highest derivative with respect to the packing fraction that the volume solver needs. */
  private static final int SOLVER_DENSITY_DERIVATIVES = 2;
  /** Lowest packing fraction for which the perturbation expansion of the contact value is used. */
  private static final double MIN_CHAIN_PACKING = 1.0e-10;
  /** Highest packing fraction for which the perturbation expansion of the contact value is used. */
  private static final double MAX_CHAIN_PACKING = 0.55;
  /** Relative step for the numerical second derivatives of the association energy. */
  private static final double ASSOCIATION_STEP = 2.0e-4;

  /** Whether the volume solver runs, which needs neither temperature derivatives nor the third volume derivative. */
  private transient boolean solvingVolume = false;

  /** Cached molar volume for successive initial guess. */
  private transient double cachedMolarVolume = -1.0;

  /** Controls whether g_Mie perturbation corrections are used in chain term. */
  private transient boolean gMieCorrectionEnabled = true;

  /**
   * Blending fraction for g_Mie perturbation correction in chain term. 0.0 = g_HS(x0) only, 1.0 = full g_Mie. Used by
   * the continuation/homotopy solver.
   */
  private transient double gMieBlendFraction = 1.0;

  /** Toggle hard-sphere plus chain contribution (1 = on, 0 = off). */
  int useHS = 1;
  /** Toggle dispersion contribution (1 = on, 0 = off). */
  int useDISP = 1;

  // Core SAFT variables
  double volumeSAFT = 1.0;
  double nSAFT = 0.0;
  double dSAFT = 0.0;
  double dmeanSAFT = 0.0;
  double mSAFT = 1.0;
  double mmin1SAFT = 0.0;
  double ghsSAFT = 1.0;
  double aHSSAFT = 0.0;

  // Volume derivatives of packing fraction (w.r.t. V_m3, NO 1e-5 factor)
  double dnSAFTdV = 0.0;
  double dnSAFTdVdV = 0.0;

  // Hard-sphere derivatives w.r.t. eta
  double daHSSAFTdN = 0.0;
  double daHSSAFTdNdN = 0.0;
  double dgHSSAFTdN = 0.0;
  double d3aHSSAFTdN3 = 0.0;

  // Temperature derivatives of packing fraction
  double dNSAFTdT = 0.0;
  double dNSAFTdTdT = 0.0;
  double dNSAFTdTdV = 0.0;

  // Lafitte 2013 first-order perturbation (a1 per NkT)
  double a1Disp = 0.0;
  double da1DispDeta = 0.0;

  // Lafitte 2013 second-order perturbation (a2 per NkT)
  double a2Disp = 0.0;
  double da2DispDeta = 0.0;

  // Lafitte 2013 third-order perturbation (a3 per NkT)
  double a3Disp = 0.0;
  double da3DispDeta = 0.0;

  // Higher derivatives of the total dispersion energy a1 + a2 + a3 per segment
  double d2aDispDeta2 = 0.0;
  double d3aDispDeta3 = 0.0;
  double daDispDT = 0.0;
  double d2aDispDT2 = 0.0;
  double d2aDispDetaDT = 0.0;

  /** Dispersion energy a1 + a2 + a3 of each pair of components. */
  private double[][] pairDispersion = null;
  /** Derivative of aDispPerComp with respect to the packing fraction. */
  private double[] daDispPerCompDeta = null;
  /** Logarithm of the contact value that bonds the segments of each component. */
  private double[] logContact = null;
  /** Derivative of the logarithm of the contact values with respect to the packing fraction. */
  private double[] dLogContactDeta = null;
  /** Sum of x_i (m_i - 1) ln g_ii and its derivatives with respect to the packing fraction. */
  private double[] chainSum = new double[DENSITY_DERIVATIVES + 1];

  /**
   * Per-component weighted pair-sum of dispersion terms: aDispPerComp[i] = sum_l xs_l * (a1_il+a2_il+a3_il). Used for
   * analytical dF_DISP/dNi computation.
   */
  double[] aDispPerComp = null;

  // ===== Association (CPA-style) fields =====
  /** Toggle association contribution (1 = on, 0 = off). */
  int useASSOC = 0;

  /** Total number of association sites across all components. */
  int totalNumberOfAssociationSites = 0;

  /** Site offset for component i: first site of comp i is siteOffset[i]. */
  int[] siteOffset = null;

  /**
   * Self-association scheme indicator. selfAssocScheme[comp][siteA][siteB] = 1 if site A can bond with site B on the
   * same component (0 otherwise).
   */
  int[][][] selfAssocScheme = null;

  /**
   * Cross-association scheme indicator. crossAssocScheme[compI][compJ][siteA][siteB] = 1 if site A on comp I can bond
   * with site B on comp J.
   */
  int[][][][] crossAssocScheme = null;

  /**
   * Association strength delta[siteI][siteJ] between flattened sites (global indexing). Delta = scheme *
   * (exp(eps_HB/RT) - 1) * sigma_ij^3 * NA * 1e5 * kappa_ij * g_HS.
   */
  double[][] deltaAssoc = null;

  /** Temperature derivative of delta. */
  double[][] deltadTAssoc = null;

  /** Sum of (1-XA)*ni over all sites: hcpatot = sum_i ni * sum_A (1 - X_Ai). */
  double hcpatot = 0.0;
  /** Temperature derivatives of the reduced association Helmholtz energy at fixed volume. */
  private transient double assocT;
  private transient double assocTT;
  private transient double assocTV;
  private transient boolean assocTemperatureValid;

  /** Association g (hard-sphere RDF used in delta). For SAFT-VR Mie this equals ghsSAFT. */
  double gcpaAssoc = 1.0;
  /** Fall of the association energy with the reduced density of the association integral. */
  private double assocDensitySensitivity = 0.0;

  /** Cached F_ASSOC value from volInit. */
  double cachedFAssoc = 0.0;
  /** Cached dF_ASSOC/dV_SI from volInit (m^-3). */
  double cacheddFAssocDV = 0.0;
  /** Second derivatives of the association energy with respect to moles. */
  private transient double[][] assocNN;
  /** Second derivatives of the association energy with respect to moles and volume in m^3. */
  private transient double[] assocNV;
  /** Second derivative of the association energy with respect to the volume in m^3. */
  private transient double assocVV;
  /** Third derivative of the association energy with respect to the volume in m^3. */
  private transient double assocVVV;
  /** Whether the second derivatives of the association energy belong to the current state. */
  private transient boolean assocSecondDerivativesValid;

  /**
   * Effective packing fraction parameterization coefficients from Lafitte 2013. c_i(lambda) = A[i][0] +
   * A[i][1]/(lambda-3) + A[i][2]/(lambda-3)^2 + A[i][3]/(lambda-3)^3 Rows: c1, c2, c3, c4.
   */
  static final double[][] etaEffCoeffs = {{0.81096, 1.7888, -37.578, 92.284}, {1.0205, -19.341, 151.26, -463.50},
      {-1.9057, 22.845, -228.14, 973.92}, {1.08850, -6.1962, 106.98, -677.64}};

  /**
   * Pad\u00e9 coefficient matrix for f1-f6 functions (Lafitte 2013 Table 3).
   *
   * <p>
   * Each column m (0-5) corresponds to function f_{m+1}. Rows 0-3: numerator coefficients (alpha^0 to alpha^3). Rows
   * 4-6: denominator coefficients (alpha^1 to alpha^3; alpha^0 = 1). f_m(alpha) = (phi[0][m] + phi[1][m]*alpha +
   * phi[2][m]*alpha^2 + phi[3][m]*alpha^3) / (1 + phi[4][m]*alpha + phi[5][m]*alpha^2 + phi[6][m]*alpha^3).
   * </p>
   */
  static final double[][] phiPade = {{7.5365557, -359.440, 1550.9, -1.199320, -1911.2800, 9236.9},
      {-37.604630, 1825.60, -5070.1, 9.063632, 21390.175, -129430.0},
      {71.745953, -3168.00, 6534.6, -17.94820, -51320.700, 357230.0},
      {-46.835520, 1884.20, -3288.7, 11.34027, 37064.540, -315530.0},
      {-2.4679820, -0.82376, -2.7171, 20.52142, 1103.7420, 1390.2},
      {-0.5027200, -3.19350, 2.0883, -56.63770, -3264.6100, -4518.2},
      {8.0956883, 3.70900, 0.0000, 40.53683, 2556.1810, 4241.6}};

  /**
   * Dufal 2015 association integral I(T*, rho*) coefficient matrix.
   *
   * <p>
   * From Dufal et al. (2015) Mol. Phys. 113(9-10), 948-984, Table A-1. I(Tr, rhoStar) = sum_n sum_m c[n][m] * Tr^m *
   * rhoStar^n, where Tr = T / (epsilon/kB) and rhoStar = rhoS * sigma^3. The matrix is upper-triangular: for row n, m
   * runs from 0 to 10-n. Row index n = power of rhoStar (0..10). Column index m = power of Tr (0..10).
   * </p>
   */
  static final double[][] DUFAL_C = {
      {0.0756425183020431, -0.128667137050961, 0.128350632316055, -0.0725321780970292, 0.0257782547511452,
          -0.00601170055221687, 0.000933363147191978, -9.55607377143667e-05, 6.19576039900837e-06,
          -2.30466608213628e-07, 3.74605718435540e-09},
      {0.134228218276565, -0.182682168504886, 0.0771662412959262, -0.000717458641164565, -0.00872427344283170,
          0.00297971836051287, -0.000484863997651451, 4.35262491516424e-05, -2.07789181640066e-06, 4.13749349344802e-08,
          0},
      {-0.565116428942893, 1.00930692226792, -0.660166945915607, 0.214492212294301, -0.0388462990166792,
          0.00406016982985030, -0.000239515566373142, 7.25488368831468e-06, -8.58904640281928e-08, 0, 0},
      {-0.387336382687019, -0.211614570109503, 0.450442894490509, -0.176931752538907, 0.0317171522104923,
          -0.00291368915845693, 0.000130193710011706, -2.14505500786531e-06, 0, 0, 0},
      {2.13713180911797, -2.02798460133021, 0.336709255682693, 0.00118106507393722, -0.00600058423301506,
          0.000626343952584415, -2.03636395699819e-05, 0, 0, 0, 0},
      {-0.300527494795524, 2.89920714512243, -0.567134839686498, 0.0518085125423494, -0.00239326776760414,
          4.15107362643844e-05, 0, 0, 0, 0, 0},
      {-6.21028065719194, -1.92883360342573, 0.284109761066570, -0.0157606767372364, 0.000368599073256615, 0, 0, 0, 0,
          0, 0},
      {11.6083532818029, 0.742215544511197, -0.0823976531246117, 0.00186167650098254, 0, 0, 0, 0, 0, 0, 0},
      {-10.2632535542427, -0.125035689035085, 0.0114299144831867, 0, 0, 0, 0, 0, 0, 0, 0},
      {4.65297446837297, -0.00192518067137033, 0, 0, 0, 0, 0, 0, 0, 0, 0},
      {-0.867296219639940, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}};

  /**
   * Evaluates the Dufal 2015 association integral I(Tr, rhoStar).
   *
   * <p>
   * I = sum_{n=0}^{10} sum_{m=0}^{10-n} c[n][m] * Tr^m * rhoStar^n
   * </p>
   *
   * @param Tr reduced temperature T / (epsilon/kB)
   * @param rhoStar reduced segment density rhoS * sigma^3
   * @return value of the I integral
   */
  public static double calcDufalI(double Tr, double rhoStar) {
    double result = 0.0;
    double rhoN = 1.0;
    for (int n = 0; n <= 10; n++) {
      double sumM = 0.0;
      double TrM = 1.0;
      int mMax = 10 - n;
      for (int m = 0; m <= mMax; m++) {
        sumM += DUFAL_C[n][m] * TrM;
        TrM *= Tr;
      }
      result += sumM * rhoN;
      rhoN *= rhoStar;
    }
    return result;
  }

  /**
   * Evaluates the partial derivative dI/d(rhoStar) of the Dufal 2015 association integral.
   *
   * @param Tr reduced temperature T / (epsilon/kB)
   * @param rhoStar reduced segment density rhoS * sigma^3
   * @return dI/d(rhoStar)
   */
  public static double calcDufalIdRhoStar(double Tr, double rhoStar) {
    double result = 0.0;
    double rhoNm1 = 1.0;
    for (int n = 1; n <= 10; n++) {
      double sumM = 0.0;
      double TrM = 1.0;
      int mMax = 10 - n;
      for (int m = 0; m <= mMax; m++) {
        sumM += DUFAL_C[n][m] * TrM;
        TrM *= Tr;
      }
      result += n * sumM * rhoNm1;
      rhoNm1 *= rhoStar;
    }
    return result;
  }

  /**
   * Evaluates the partial derivative dI/dTr of the Dufal 2015 association integral.
   *
   * @param Tr reduced temperature T / (epsilon/kB)
   * @param rhoStar reduced segment density rhoS * sigma^3
   * @return dI/dTr
   */
  public static double calcDufalIdTr(double Tr, double rhoStar) {
    double result = 0.0;
    double rhoN = 1.0;
    for (int n = 0; n <= 10; n++) {
      double sumM = 0.0;
      double TrM = 1.0;
      int mMax = 10 - n;
      for (int m = 1; m <= mMax; m++) {
        sumM += m * DUFAL_C[n][m] * TrM;
        TrM *= Tr;
      }
      result += sumM * rhoN;
      rhoN *= rhoStar;
    }
    return result;
  }

  /**
   * Constructor for PhaseSAFTVRMie.
   */
  public PhaseSAFTVRMie() {
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseSAFTVRMie clone() {
    PhaseSAFTVRMie clonedPhase = null;
    try {
      clonedPhase = (PhaseSAFTVRMie) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseSAFTVRMie", ex);
    }
    return clonedPhase;
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, molesInPhase, compNumber);
    componentArray[compNumber] = new ComponentSAFTVRMie(name, moles, molesInPhase, compNumber);
  }

  /** {@inheritDoc} */
  @Override
  public void init(double totalNumberOfMoles, int numberOfComponents, int initType, PhaseType pt, double beta) {
    if (initType == 0) {
      initAssociationSchemes(numberOfComponents);
    } else {
      SaftSegmentParameterCheck.requireParameters(this, numberOfComponents, "SAFT-VR Mie");
    }

    // Note: PhaseEos.init() (via super) calls molarVolume() then Finit() for each component.
    // Do NOT call Finit() here before super.init() because the SAFT state (eta, aDisp, etc.)
    // has not been updated for the current composition/volume. The second Finit inside
    // PhaseEos.init() runs with correct state after molarVolume/volInit.
    super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);

    // Override phase type classification using SAFT packing fraction (eta).
    // PhaseEos.init() uses V/b > 1.75, which is a cubic EOS heuristic that
    // doesn't work for SAFT-VR Mie where getB() has different physical meaning.
    // Instead use eta: gas has eta < 0.15, liquid has eta > 0.15.
    if (initType != 0 && nSAFT > 0) {
      if (nSAFT < 0.15) {
        setType(PhaseType.GAS);
      }
      // For liquid/oil/aqueous, keep the classification from PhaseEos
      // (it correctly distinguishes OIL vs AQUEOUS by composition)
    }
  }

  /**
   * Detects associating components and builds the site-site bonding scheme arrays. Called once at initType=0. Sets
   * useASSOC=1 if any component has association sites.
   *
   * @param numberOfComponents number of components
   */
  private void initAssociationSchemes(int numberOfComponents) {
    // Count total association sites
    totalNumberOfAssociationSites = 0;
    siteOffset = new int[numberOfComponents];
    for (int i = 0; i < numberOfComponents; i++) {
      siteOffset[i] = totalNumberOfAssociationSites;
      // Only count sites for components that have VR Mie params AND association params
      if (hasAssociationParams(i)) {
        totalNumberOfAssociationSites += getComponent(i).getNumberOfAssociationSites();
      }
    }

    if (totalNumberOfAssociationSites == 0) {
      useASSOC = 0;
      return;
    }
    useASSOC = 1;

    // Build self-association scheme
    selfAssocScheme = new int[numberOfComponents][][];
    for (int i = 0; i < numberOfComponents; i++) {
      int nSitesI = hasAssociationParams(i) ? getComponent(i).getNumberOfAssociationSites() : 0;
      selfAssocScheme[i] = new int[nSitesI][nSitesI];
      if (nSitesI > 0) {
        setupAssociationScheme(selfAssocScheme[i], getComponent(i).getAssociationScheme(), nSitesI);
      }
    }

    // Build cross-association scheme
    crossAssocScheme = new int[numberOfComponents][numberOfComponents][][];
    for (int i = 0; i < numberOfComponents; i++) {
      for (int j = 0; j < numberOfComponents; j++) {
        int nSitesI = hasAssociationParams(i) ? getComponent(i).getNumberOfAssociationSites() : 0;
        int nSitesJ = hasAssociationParams(j) ? getComponent(j).getNumberOfAssociationSites() : 0;
        crossAssocScheme[i][j] = new int[nSitesI][nSitesJ];
        if (i == j) {
          // Self interaction: copy self scheme
          for (int a = 0; a < nSitesI; a++) {
            for (int b = 0; b < nSitesJ; b++) {
              crossAssocScheme[i][j][a][b] = selfAssocScheme[i][a][b];
            }
          }
        } else if (nSitesI > 0 && nSitesJ > 0) {
          // Cross-association: use CR-1 combining rule
          setupCrossAssociationScheme(crossAssocScheme[i][j], getComponent(i).getAssociationScheme(), nSitesI,
              getComponent(j).getAssociationScheme(), nSitesJ);
        }
      }
    }

    // Allocate delta arrays (global site indexing)
    deltaAssoc = new double[totalNumberOfAssociationSites][totalNumberOfAssociationSites];
    deltadTAssoc = new double[totalNumberOfAssociationSites][totalNumberOfAssociationSites];

    // Initialize XA=1.0 on each component
    for (int i = 0; i < numberOfComponents; i++) {
      ComponentSAFTVRMie ci = (ComponentSAFTVRMie) getComponent(i);
      int nSites = hasAssociationParams(i) ? getComponent(i).getNumberOfAssociationSites() : 0;
      ci.initAssociationArrays(nSites);
    }
  }

  /**
   * Checks whether component i has valid SAFT-VR Mie association parameters (both VR Mie segment params and association
   * energy/volume must be set).
   *
   * @param compIndex component index
   * @return true if component has association params
   */
  private boolean hasAssociationParams(int compIndex) {
    ComponentSAFTVRMie c = (ComponentSAFTVRMie) getComponent(compIndex);
    return c.getNumberOfAssociationSites() > 0 && c.getAssociationEnergySAFTVRMie() != 0.0
        && (c.getAssociationVolumeSAFTVRMie() > 0 || c.getAssociationVolumeSAFT() != 0.0) && c.getSigmaSAFTVRMie() > 0;
  }

  /**
   * Sets up self-association scheme matrix for a given scheme type. Following the standard CPA/SAFT convention: sites
   * are split into electron donors and acceptors.
   *
   * @param scheme output matrix [nSites][nSites] to fill with 0/1
   * @param schemeName scheme name from database: "4C", "2B", "3B", "1A", "2A"
   * @param nSites number of sites
   */
  private void setupAssociationScheme(int[][] scheme, String schemeName, int nSites) {
    if (schemeName == null) {
      return;
    }

    if ("4C".equals(schemeName) && nSites >= 4) {
      // Sites 0,1 = electron donors (e.g. H), sites 2,3 = acceptors (e.g. lone pairs)
      // Donors bond with acceptors only
      scheme[0][2] = 1;
      scheme[0][3] = 1;
      scheme[1][2] = 1;
      scheme[1][3] = 1;
      scheme[2][0] = 1;
      scheme[2][1] = 1;
      scheme[3][0] = 1;
      scheme[3][1] = 1;
    } else if ("2B".equals(schemeName) && nSites >= 2) {
      // Site 0 = donor, site 1 = acceptor
      scheme[0][1] = 1;
      scheme[1][0] = 1;
    } else if ("3B".equals(schemeName) && nSites >= 3) {
      // Sites 0,1 = donors, site 2 = acceptor; donor-acceptor bonding
      scheme[0][2] = 1;
      scheme[1][2] = 1;
      scheme[2][0] = 1;
      scheme[2][1] = 1;
    } else if ("1A".equals(schemeName) && nSites >= 1) {
      // Single site: self-bonds
      scheme[0][0] = 1;
    } else if ("2A".equals(schemeName) && nSites >= 2) {
      // Two identical sites: all bond with all
      scheme[0][0] = 1;
      scheme[0][1] = 1;
      scheme[1][0] = 1;
      scheme[1][1] = 1;
    }
  }

  /**
   * Sets up cross-association scheme between two components using CR-1 combining rule. Donors on one component bond
   * with acceptors on the other.
   *
   * @param scheme output matrix [nSitesI][nSitesJ]
   * @param schemeI scheme name of component I
   * @param nSitesI number of sites on I
   * @param schemeJ scheme name of component J
   * @param nSitesJ number of sites on J
   */
  private void setupCrossAssociationScheme(int[][] scheme, String schemeI, int nSitesI, String schemeJ, int nSitesJ) {
    // Simple approach: identify donor/acceptor sites for each component
    // and allow cross donor-acceptor bonding
    boolean[] donorsI = getSiteDonors(schemeI, nSitesI);
    boolean[] acceptorsI = getSiteAcceptors(schemeI, nSitesI);
    boolean[] donorsJ = getSiteDonors(schemeJ, nSitesJ);
    boolean[] acceptorsJ = getSiteAcceptors(schemeJ, nSitesJ);

    for (int a = 0; a < nSitesI; a++) {
      for (int b = 0; b < nSitesJ; b++) {
        if ((donorsI[a] && acceptorsJ[b]) || (acceptorsI[a] && donorsJ[b])) {
          scheme[a][b] = 1;
        }
      }
    }
  }

  /**
   * Returns donor mask for sites of a given scheme type.
   *
   * @param schemeName scheme name
   * @param nSites number of sites
   * @return boolean array where true = donor
   */
  private boolean[] getSiteDonors(String schemeName, int nSites) {
    boolean[] donors = new boolean[nSites];
    if ("4C".equals(schemeName) && nSites >= 4) {
      donors[0] = true;
      donors[1] = true; // sites 0,1 are donors
    } else if ("2B".equals(schemeName) && nSites >= 2) {
      donors[0] = true;
    } else if ("3B".equals(schemeName) && nSites >= 3) {
      donors[0] = true;
      donors[1] = true;
    } else if ("1A".equals(schemeName) && nSites >= 1) {
      donors[0] = true;
    } else if ("2A".equals(schemeName) && nSites >= 2) {
      donors[0] = true;
      donors[1] = true;
    }
    return donors;
  }

  /**
   * Returns acceptor mask for sites of a given scheme type.
   *
   * @param schemeName scheme name
   * @param nSites number of sites
   * @return boolean array where true = acceptor
   */
  private boolean[] getSiteAcceptors(String schemeName, int nSites) {
    boolean[] acceptors = new boolean[nSites];
    if ("4C".equals(schemeName) && nSites >= 4) {
      acceptors[2] = true;
      acceptors[3] = true; // sites 2,3 are acceptors
    } else if ("2B".equals(schemeName) && nSites >= 2) {
      acceptors[1] = true;
    } else if ("3B".equals(schemeName) && nSites >= 3) {
      acceptors[2] = true;
    } else if ("1A".equals(schemeName) && nSites >= 1) {
      acceptors[0] = true;
    } else if ("2A".equals(schemeName) && nSites >= 2) {
      acceptors[0] = true;
      acceptors[1] = true;
    }
    return acceptors;
  }

  // ===== Volume initialization =====

  /** {@inheritDoc} */
  @Override
  void initSpecifiedVolume() {
    volInit();
  }

  /**
   * Initializes all SAFT variables for the current molar volume. Called at each iteration of the volume solver and
   * after volume is converged.
   */
  public void volInit() {
    volumeSAFT = getVolume() * 1.0e-5;
    dmeanSAFT = calcdmeanSAFT();
    dSAFT = calcdSAFT();
    mSAFT = calcmSAFT();
    mmin1SAFT = calcmmin1SAFT();

    double nMoles = getNumberOfMolesInPhase();
    double naConst = ThermodynamicConstantsInterface.avagadroNumber;
    double piOver6 = ThermodynamicConstantsInterface.pi / 6.0;

    // Packing fraction eta = pi/6 * N_A * n_seg / V * d^3
    // where dSAFT = sum(xi * mi * di^3)
    nSAFT = piOver6 * naConst * nMoles / volumeSAFT * dSAFT;

    // Volume derivatives (w.r.t. V_m3, NO 1e-5 conversion)
    dnSAFTdV = -piOver6 * naConst * nMoles / (volumeSAFT * volumeSAFT) * dSAFT;
    dnSAFTdVdV = 2.0 * piOver6 * naConst * nMoles / Math.pow(volumeSAFT, 3.0) * dSAFT;

    // Temperature derivatives of packing fraction (through d(T))
    double dDdT = getdDSAFTdT();
    dNSAFTdT = piOver6 * naConst * nMoles / volumeSAFT * dDdT;
    dNSAFTdTdV = -piOver6 * naConst * nMoles / (volumeSAFT * volumeSAFT) * dDdT;
    dNSAFTdTdT = piOver6 * naConst * nMoles / volumeSAFT * getd2DSAFTdTdT();

    computeHardSphereTerms();
    computePairTerms();

    // Association: compute g derivatives and delta for current volume, solve XA, compute hcpatot
    if (useASSOC > 0) {
      refreshAssociation();
      cachedFAssoc = F_ASSOC_SAFT();
      assocSecondDerivativesValid = false;
      assocTemperatureValid = false;
    }
  }

  /**
   * Calculates the hard-sphere energy per segment and its derivatives with respect to the packing fraction.
   */
  private void computeHardSphereTerms() {
    PackingFractionSeries hardSphere = MiePairPerturbation
        .hardSphereEnergy(PackingFractionSeries.variable(nSAFT, DENSITY_DERIVATIVES));
    aHSSAFT = hardSphere.derivative(0);
    daHSSAFTdN = hardSphere.derivative(1);
    daHSSAFTdNdN = hardSphere.derivative(2);
    d3aHSSAFTdN3 = hardSphere.derivative(3);
  }

  /**
   * Calculates the contact value that bonds the segments of one component, as used in the chain term.
   *
   * <p>
   * The perturbation expansion is only valid for fluid densities. Outside them the hard-sphere value is used, so that
   * the volume solver can pass through such states.
   * </p>
   *
   * @param component the component
   * @param eta packing fraction, one order higher than the result
   * @param trialTemperature temperature in K
   * @param diameter effective segment diameter at that temperature in m
   * @return ln g(sigma) of the component with its derivatives with respect to the packing fraction
   */
  private PackingFractionSeries calcLogContact(ComponentSAFTVRMie component, PackingFractionSeries eta,
      double trialTemperature, double diameter) {
    if (eta.value() > MIN_CHAIN_PACKING && eta.value() < MAX_CHAIN_PACKING) {
      double blend = gMieCorrectionEnabled ? gMieBlendFraction : 0.0;
      PackingFractionSeries logContact = createPair(component, component, eta, trialTemperature, diameter)
          .logContactValue(blend);
      if (logContact.isFinite()) {
        return logContact;
      }
    }
    return MiePairPerturbation.hardSphereContact(eta).log();
  }

  /**
   * Creates the perturbation terms for a pair of components with the combining rules of Lafitte et al. (2013).
   *
   * @param first first component
   * @param second second component
   * @param eta packing fraction of the mixture
   * @param trialTemperature temperature in K
   * @param diameter effective hard-sphere diameter of the pair in m, or a value that is not positive to calculate it
   * @return the perturbation terms of the pair
   */
  private static MiePairPerturbation createPair(ComponentSAFTVRMie first, ComponentSAFTVRMie second,
      PackingFractionSeries eta, double trialTemperature, double diameter) {
    double sigma1 = first.getSigmaSAFTi();
    double sigma2 = second.getSigmaSAFTi();
    double sigma = 0.5 * (sigma1 + sigma2);
    double volumeRatio = Math.pow(sigma1 * sigma2, 1.5) / (sigma * sigma * sigma);
    double epsilon = Math.sqrt(first.getEpsikSAFT() * second.getEpsikSAFT()) * volumeRatio;
    double lambdaR = 3.0 + Math.sqrt((first.getLambdaRSAFTVRMie() - 3.0) * (second.getLambdaRSAFTVRMie() - 3.0));
    double lambdaA = 3.0 + Math.sqrt((first.getLambdaASAFTVRMie() - 3.0) * (second.getLambdaASAFTVRMie() - 3.0));
    // The diameter follows from the cross potential. It is not the average of the pure diameters.
    double d = diameter > 0.0 ? diameter
        : ComponentSAFTVRMie.calcEffectiveDiameter(sigma, epsilon, trialTemperature, lambdaR, lambdaA);
    double x0 = d > 0.0 ? sigma / d : 1.0;
    return new MiePairPerturbation(eta, eta.times(x0 * x0 * x0), lambdaR, lambdaA, epsilon / trialTemperature,
        ComponentSAFTVRMie.calcMiePrefactor(lambdaR, lambdaA), x0);
  }

  // ===== Lafitte 2013 Effective Packing Fraction =====

  /**
   * Effective packing fraction coefficient c_i(lambda) (Lafitte 2013 Table 5). c_i(lambda) = A[i][0] + A[i][1]/lambda +
   * A[i][2]/lambda^2 + A[i][3]/lambda^3.
   *
   * @param i coefficient index (0-3 for c1-c4)
   * @param lambda Mie exponent
   * @return c_i(lambda)
   */
  static double calcEtaEffCoeff(int i, double lambda) {
    double invL = 1.0 / lambda;
    return etaEffCoeffs[i][0] + etaEffCoeffs[i][1] * invL + etaEffCoeffs[i][2] * invL * invL
        + etaEffCoeffs[i][3] * invL * invL * invL;
  }

  /**
   * Full first-order Mie perturbation a1/(NkT) at a given eta value (Lafitte 2013 Eq. 40).
   *
   * @param eta packing fraction
   * @param lambdaR repulsive exponent
   * @param lambdaA attractive exponent
   * @param epsOverKT epsilon/(kT)
   * @param cMie Mie prefactor
   * @param x0 sigma/d ratio
   * @return a1_Mie (dimensionless)
   */
  public static double calcA1MieAtEta(double eta, double lambdaR, double lambdaA, double epsOverKT, double cMie,
      double x0) {
    return createPair(eta, eta * x0 * x0 * x0, lambdaR, lambdaA, epsOverKT, cMie, x0).firstOrder().value();
  }

  /**
   * Creates the perturbation terms at one state for the methods that return a single value.
   *
   * @param eta packing fraction
   * @param zetaSt sigma-based packing fraction
   * @param lambdaR repulsive exponent
   * @param lambdaA attractive exponent
   * @param epsOverKT epsilon/(kT)
   * @param cMie Mie prefactor
   * @param x0 sigma/d ratio
   * @return the perturbation terms
   */
  private static MiePairPerturbation createPair(double eta, double zetaSt, double lambdaR, double lambdaA,
      double epsOverKT, double cMie, double x0) {
    // The corrections of the contact value contain a first density derivative.
    return new MiePairPerturbation(PackingFractionSeries.variable(eta, 1), PackingFractionSeries.constant(zetaSt, 1),
        lambdaR, lambdaA, epsOverKT, cMie, x0);
  }

  // ===== Lafitte 2013 Second-Order Perturbation =====

  /**
   * Hard-sphere isothermal compressibility KHS = (1-eta)^4 / (1+4eta+4eta^2-4eta^3+eta^4).
   *
   * @param eta packing fraction
   * @return KHS
   */
  public static double calcKHS(double eta) {
    return MiePairPerturbation.hardSphereCompressibility(PackingFractionSeries.variable(eta, 0)).value();
  }

  /**
   * Alpha parameter for the Mie potential: alpha = C * [1/(lam_a-3) - 1/(lam_r-3)].
   *
   * @param lambdaR repulsive exponent
   * @param lambdaA attractive exponent
   * @return alpha
   */
  public static double calcMieAlpha(double lambdaR, double lambdaA) {
    double cMie = ComponentSAFTVRMie.calcMiePrefactor(lambdaR, lambdaA);
    return cMie * (1.0 / (lambdaA - 3.0) - 1.0 / (lambdaR - 3.0));
  }

  /**
   * Padé approximant function f_m(alpha) from Lafitte 2013 Table 3.
   *
   * @param funcIndex function index: 0=f1, 1=f2, 2=f3, 3=f4, 4=f5, 5=f6
   * @param alpha Mie alpha parameter
   * @return f_m(alpha)
   */
  public static double calcPadeF(int funcIndex, double alpha) {
    double a2 = alpha * alpha;
    double a3 = a2 * alpha;
    double num = phiPade[0][funcIndex] + phiPade[1][funcIndex] * alpha + phiPade[2][funcIndex] * a2
        + phiPade[3][funcIndex] * a3;
    double den = 1.0 + phiPade[4][funcIndex] * alpha + phiPade[5][funcIndex] * a2 + phiPade[6][funcIndex] * a3;
    return num / den;
  }

  /**
   * Full second-order Mie perturbation a2/(NkT) at a given eta value.
   *
   * @param eta packing fraction (d-based)
   * @param zetaSt sigma-based packing fraction
   * @param lambdaR repulsive exponent
   * @param lambdaA attractive exponent
   * @param epsOverKT epsilon/(kT)
   * @param cMie Mie prefactor
   * @param x0 sigma/d ratio
   * @return a2_Mie (dimensionless)
   */
  public static double calcA2MieAtEta(double eta, double zetaSt, double lambdaR, double lambdaA, double epsOverKT,
      double cMie, double x0) {
    return createPair(eta, zetaSt, lambdaR, lambdaA, epsOverKT, cMie, x0).secondOrder().value();
  }

  /**
   * Third-order Mie perturbation a3/(NkT) (Lafitte 2013 Eq. 50). a3 = -(eps/kT)^3 * f4(alpha) * zetaSt * exp(f5(alpha)
   * * zetaSt + f6(alpha) * zetaSt^2).
   *
   * @param zetaSt sigma-based packing fraction
   * @param lambdaR repulsive exponent
   * @param lambdaA attractive exponent
   * @param epsOverKT epsilon/(kT)
   * @return a3 (dimensionless)
   */
  public static double calcA3Mie(double zetaSt, double lambdaR, double lambdaA, double epsOverKT) {
    double alpha = calcMieAlpha(lambdaR, lambdaA);
    double f4 = calcPadeF(3, alpha);
    double f5 = calcPadeF(4, alpha);
    double f6 = calcPadeF(5, alpha);
    return -Math.pow(epsOverKT, 3.0) * f4 * zetaSt * Math.exp(f5 * zetaSt + f6 * zetaSt * zetaSt);
  }

  // ===== Chain contribution: g_Mie(σ) following Lafitte 2013 Eqs. 35-39 =====

  /**
   * Bare first-order Sutherland mean-field (without 12*eps*eta/kT prefactor). Following Clapeyron convention: aS1_bare
   * = -1/(lambda-3) * gCS(zetaEff).
   *
   * @param eta packing fraction
   * @param lambda Mie exponent
   * @return aS1 bare (dimensionless)
   */
  public static double calcAS1Bare(double eta, double lambda) {
    return MiePairPerturbation.sutherlandEnergy(PackingFractionSeries.variable(eta, 0), lambda).value();
  }

  /**
   * Bare B correction (without 12*eps*eta/kT prefactor). Following Clapeyron convention.
   *
   * @param eta packing fraction
   * @param lambda Mie exponent
   * @param x0 sigma/d ratio
   * @return B bare (dimensionless)
   */
  public static double calcBBare(double eta, double lambda, double x0) {
    return MiePairPerturbation.rangeCorrection(PackingFractionSeries.variable(eta, 0), lambda, x0).value();
  }

  /**
   * Hard-sphere RDF at separation x0 = sigma/d using the parametric form from Lafitte 2013. At x0=1 this approximates
   * the CS contact value. At x0 &gt; 1 it gives the correct RDF at sigma.
   *
   * @param eta packing fraction
   * @param x0 sigma/d ratio
   * @return g_d^HS(sigma)
   */
  public static double calcGHS_x0(double eta, double x0) {
    return Math.exp(MiePairPerturbation.hardSphereLogContact(PackingFractionSeries.variable(eta, 0), x0).value());
  }

  /**
   * First-order perturbation correction g1 for the chain RDF at sigma (Lafitte 2013 Eq. 37). Uses the bare
   * (Clapeyron-convention) perturbation terms.
   *
   * @param eta packing fraction
   * @param lambdaR repulsive exponent
   * @param lambdaA attractive exponent
   * @param cMie Mie prefactor
   * @param x0 sigma/d ratio
   * @return g1 (dimensionless)
   */
  public static double calcG1Chain(double eta, double lambdaR, double lambdaA, double cMie, double x0) {
    // g1 does not depend on the temperature or on the sigma-based packing fraction.
    return createPair(eta, eta, lambdaR, lambdaA, 1.0, cMie, x0).contactCorrection1().value();
  }

  /**
   * Second-order perturbation correction g2 for the chain RDF at sigma (Lafitte 2013 Eq. 38). Uses the bare
   * perturbation terms and gamma_c correction.
   *
   * @param eta packing fraction
   * @param zetaSt sigma-based packing fraction
   * @param lambdaR repulsive exponent
   * @param lambdaA attractive exponent
   * @param epsOverKT epsilon/(kT)
   * @param cMie Mie prefactor
   * @param x0 sigma/d ratio
   * @return g2 (dimensionless)
   */
  public static double calcG2Chain(double eta, double zetaSt, double lambdaR, double lambdaA, double epsOverKT,
      double cMie, double x0) {
    return createPair(eta, zetaSt, lambdaR, lambdaA, epsOverKT, cMie, x0).contactCorrection2().value();
  }

  /**
   * Full Mie-corrected RDF at distance sigma for the chain contribution (Lafitte 2013 Eq. 35). g_Mie(sigma) = g_HS(x0;
   * eta) * exp(tau * g1/g0 + tau^2 * g2/g0).
   *
   * @param eta packing fraction
   * @param zetaSt sigma-based packing fraction
   * @param lambdaR repulsive exponent
   * @param lambdaA attractive exponent
   * @param epsOverKT epsilon/(kT)
   * @param cMie Mie prefactor
   * @param x0 sigma/d ratio
   * @return g_Mie(sigma)
   */
  public static double calcGMie(double eta, double zetaSt, double lambdaR, double lambdaA, double epsOverKT,
      double cMie, double x0) {
    // Safety bounds - g_MIE only valid for physical packing fractions
    if (eta < 1.0e-10 || eta > 0.7 || !Double.isFinite(eta)) {
      // Fall back to CS contact value for extreme eta
      double om = 1.0 - Math.max(eta, 0.0);
      return (1.0 - Math.max(eta, 0.0) / 2.0) / (om * om * om);
    }
    return Math.exp(createPair(eta, zetaSt, lambdaR, lambdaA, epsOverKT, cMie, x0).logContactValue(1.0).value());
  }

  // ===== Main dispersion computation =====

  /**
   * Calculates the dispersion and chain terms for all pairs of components, with the derivatives that the Helmholtz
   * energy needs.
   *
   * <p>
   * The dispersion energy per segment is the sum of x_s,i x_s,j a_ij over all pairs, where x_s,i is the segment
   * fraction and a_ij = a1 + a2 + a3 of the pair (Lafitte 2013 Eqs. 37-40). The chain term is the sum of n_i (m_i - 1)
   * ln g_ii. The contact value is that of each component, so the terms of the components are stored separately for the
   * composition derivatives.
   * </p>
   */
  private void computePairTerms() {
    // One order more than needed, because the contact value contains a density derivative.
    int derivatives = solvingVolume ? SOLVER_DENSITY_DERIVATIVES : DENSITY_DERIVATIVES;
    PackingFractionSeries eta = PackingFractionSeries.variable(nSAFT, derivatives + 1);
    double[] segmentFractions = calcSegmentFractions();
    PackingFractionSeries[] sums = new PackingFractionSeries[3];
    Arrays.fill(sums, PackingFractionSeries.constant(0.0, derivatives));
    pairDispersion = new double[numberOfComponents][numberOfComponents];
    aDispPerComp = new double[numberOfComponents];
    daDispPerCompDeta = new double[numberOfComponents];

    for (int i = 0; i < numberOfComponents; i++) {
      for (int j = i; j < numberOfComponents; j++) {
        MiePairPerturbation pair = createPair((ComponentSAFTVRMie) getComponent(i),
            (ComponentSAFTVRMie) getComponent(j), eta, temperature, 0.0);
        PackingFractionSeries[] terms = {pair.firstOrder(), pair.secondOrder(), pair.thirdOrder()};
        double weight = (i == j ? 1.0 : 2.0) * segmentFractions[i] * segmentFractions[j];
        double energy = 0.0;
        double slope = 0.0;
        for (int k = 0; k < terms.length; k++) {
          sums[k] = sums[k].plus(weight, terms[k]);
          energy += terms[k].derivative(0);
          slope += terms[k].derivative(1);
        }
        pairDispersion[i][j] = energy;
        pairDispersion[j][i] = energy;
        aDispPerComp[i] += segmentFractions[j] * energy;
        daDispPerCompDeta[i] += segmentFractions[j] * slope;
        if (i != j) {
          aDispPerComp[j] += segmentFractions[i] * energy;
          daDispPerCompDeta[j] += segmentFractions[i] * slope;
        }
      }
    }
    a1Disp = sums[0].derivative(0);
    a2Disp = sums[1].derivative(0);
    a3Disp = sums[2].derivative(0);
    da1DispDeta = sums[0].derivative(1);
    da2DispDeta = sums[1].derivative(1);
    da3DispDeta = sums[2].derivative(1);
    PackingFractionSeries total = sums[0].plus(1.0, sums[1]).plus(1.0, sums[2]);
    d2aDispDeta2 = total.derivative(2);
    computeChainTerms(eta, derivatives);
    if (!solvingVolume) {
      d3aDispDeta3 = total.derivative(3);
      computeDispersionTemperatureDerivatives(segmentFractions, total.value());
    }
  }

  /**
   * Calculates the fraction of all segments that belongs to each component.
   *
   * @return segment fractions
   */
  private double[] calcSegmentFractions() {
    double[] fractions = new double[numberOfComponents];
    for (int i = 0; i < numberOfComponents; i++) {
      fractions[i] = getComponent(i).getNumberOfMolesInPhase() * getComponent(i).getmSAFTi()
          / (getNumberOfMolesInPhase() * mSAFT);
    }
    return fractions;
  }

  /**
   * Calculates the contact value of each component and the sums of the chain term.
   *
   * @param eta packing fraction, one order higher than the derivatives that are needed
   * @param derivatives highest derivative that is needed
   */
  private void computeChainTerms(PackingFractionSeries eta, int derivatives) {
    logContact = new double[numberOfComponents];
    dLogContactDeta = new double[numberOfComponents];
    PackingFractionSeries sum = PackingFractionSeries.constant(0.0, derivatives);
    for (int i = 0; i < numberOfComponents; i++) {
      ComponentSAFTVRMie component = (ComponentSAFTVRMie) getComponent(i);
      double bonds = component.getmSAFTi() - 1.0;
      if (bonds == 0.0) {
        continue;
      }
      PackingFractionSeries contact = calcLogContact(component, eta, temperature, component.getdSAFTi());
      logContact[i] = contact.derivative(0);
      dLogContactDeta[i] = contact.derivative(1);
      sum = sum.plus(component.getNumberOfMolesInPhase() / getNumberOfMolesInPhase() * bonds, contact);
    }
    chainSum = new double[DENSITY_DERIVATIVES + 1];
    for (int degree = 0; degree <= derivatives; degree++) {
      chainSum[degree] = sum.derivative(degree);
    }
    // Mean contact value for the methods that report it. It is the hard-sphere value for a fluid without chains.
    PackingFractionSeries mean = mmin1SAFT > 1.0e-10 ? sum.times(1.0 / mmin1SAFT).exp()
        : MiePairPerturbation.hardSphereContact(eta);
    ghsSAFT = mean.derivative(0);
    dgHSSAFTdN = mean.derivative(1);
  }

  /**
   * Calculates the temperature derivatives of the dispersion energy per segment at constant packing fraction.
   *
   * <p>
   * The effective diameter of a pair is an integral that is calculated numerically, so these derivatives are central
   * differences. The density derivatives inside them are exact.
   * </p>
   *
   * @param segmentFractions segment fractions of the components
   * @param energy the dispersion energy per segment at the current temperature
   */
  private void computeDispersionTemperatureDerivatives(double[] segmentFractions, double energy) {
    double step = temperature * 1.0e-5;
    PackingFractionSeries warmer = calcDispersionEnergy(segmentFractions, temperature + step);
    PackingFractionSeries cooler = calcDispersionEnergy(segmentFractions, temperature - step);
    daDispDT = (warmer.value() - cooler.value()) / (2.0 * step);
    d2aDispDT2 = (warmer.value() - 2.0 * energy + cooler.value()) / (step * step);
    d2aDispDetaDT = (warmer.derivative(1) - cooler.derivative(1)) / (2.0 * step);
  }

  /**
   * Calculates the dispersion energy per segment at the current packing fraction and another temperature.
   *
   * @param segmentFractions segment fractions of the components
   * @param trialTemperature temperature in K
   * @return the energy and its first derivative with respect to the packing fraction
   */
  private PackingFractionSeries calcDispersionEnergy(double[] segmentFractions, double trialTemperature) {
    PackingFractionSeries eta = PackingFractionSeries.variable(nSAFT, 1);
    PackingFractionSeries sum = PackingFractionSeries.constant(0.0, 1);
    for (int i = 0; i < numberOfComponents; i++) {
      for (int j = i; j < numberOfComponents; j++) {
        double weight = (i == j ? 1.0 : 2.0) * segmentFractions[i] * segmentFractions[j];
        if (weight < 1.0e-30) {
          continue;
        }
        MiePairPerturbation pair = createPair((ComponentSAFTVRMie) getComponent(i),
            (ComponentSAFTVRMie) getComponent(j), eta, trialTemperature, 0.0);
        sum = sum.plus(weight, pair.firstOrder()).plus(weight, pair.secondOrder()).plus(weight, pair.thirdOrder());
      }
    }
    return sum;
  }

  // ===== Association contribution (SAFT-VR Mie) =====

  /**
   * Returns the mean cube of the pair diameter from a segment of one component to all segments of the phase.
   *
   * @param component component index
   * @return the sum over j of x_s,j sigma_ij^3 in m^3, where x_s,j is the segment fraction
   */
  private double calcMeanPairSigmaCubed(int component) {
    double sigma = ((ComponentSAFTVRMie) getComponent(component)).getSigmaSAFTi();
    double sum = 0.0;
    for (int j = 0; j < numberOfComponents; j++) {
      double pairSigma = 0.5 * (sigma + ((ComponentSAFTVRMie) getComponent(j)).getSigmaSAFTi());
      sum += getComponent(j).getNumberOfMolesInPhase() * getComponent(j).getmSAFTi() * pairSigma * pairSigma
          * pairSigma;
    }
    return sum / calcSegmentMoles();
  }

  /**
   * Returns the mean of sigma cubed that the reduced density of the association integral uses.
   *
   * @return the sum over all pairs of x_s,i x_s,j sigma_ij^3 in m^3, where x_s is the segment fraction
   */
  private double calcAssociationSigmaCubed() {
    double sum = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      sum += getComponent(i).getNumberOfMolesInPhase() * getComponent(i).getmSAFTi() * calcMeanPairSigmaCubed(i);
    }
    return sum / calcSegmentMoles();
  }

  /**
   * Returns the number of moles of segments in the phase.
   *
   * @return the sum of n_i m_i in mol
   */
  private double calcSegmentMoles() {
    double segments = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      segments += getComponent(i).getNumberOfMolesInPhase() * getComponent(i).getmSAFTi();
    }
    return segments;
  }

  /**
   * Returns the reduced segment density of the association integral by Dufal et al. (2015).
   *
   * @return the reduced density
   */
  private double calcAssociationDensity() {
    return ThermodynamicConstantsInterface.avagadroNumber * calcSegmentMoles() / volumeSAFT
        * calcAssociationSigmaCubed();
  }

  /**
   * Returns the reduced temperature of the association integral for a pair of components.
   *
   * @param first index of the first component
   * @param second index of the second component
   * @return temperature divided by the geometric mean of the dispersion energies
   */
  private double calcAssociationTemperature(int first, int second) {
    return temperature / Math.sqrt(((ComponentSAFTVRMie) getComponent(first)).getEpsikSAFT()
        * ((ComponentSAFTVRMie) getComponent(second)).getEpsikSAFT());
  }

  /**
   * Returns the number of association sites that are active on a component.
   *
   * @param component component index
   * @return number of sites, zero for a component without association parameters
   */
  private int countSites(int component) {
    return hasAssociationParams(component) ? getComponent(component).getNumberOfAssociationSites() : 0;
  }

  /**
   * Computes the association strength delta for all site-site pairs using Dufal 2015 I polynomial. Association cross
   * parameters: epsilon_HB_ij = (eps_i + eps_j)/2 (CR-1), K_HB_ij = sqrt(K_HB_i * K_HB_j) (geometric mean).
   *
   * <p>
   * Uses delta = (exp(eps_HB/RT) - 1) * NA * K_HB * I(Tr, rho*) where I is the orientationally averaged association
   * kernel from Dufal et al. (2015) Mol. Phys. 113(9-10), 948-984. The pair-specific reduced temperature Tr_ij = T /
   * eps_disp_ij uses the dispersion cross epsilon.
   * </p>
   */
  private void computeDeltaAssoc() {
    if (useASSOC == 0) {
      return;
    }
    double NA = ThermodynamicConstantsInterface.avagadroNumber;
    double RGas = ThermodynamicConstantsInterface.R;

    double rhoStar = calcAssociationDensity();

    for (int i = 0; i < numberOfComponents; i++) {
      int nSitesI = hasAssociationParams(i) ? getComponent(i).getNumberOfAssociationSites() : 0;
      for (int j = 0; j < numberOfComponents; j++) {
        int nSitesJ = hasAssociationParams(j) ? getComponent(j).getNumberOfAssociationSites() : 0;
        if (nSitesI == 0 || nSitesJ == 0) {
          continue;
        }

        // Association cross parameters (CR-1 combining rule)
        double epsHBI = getComponent(i).getAssociationEnergySAFTVRMie(); // J/mol
        double epsHBJ = getComponent(j).getAssociationEnergySAFTVRMie();
        double epsHBIJ = (epsHBI + epsHBJ) / 2.0;

        // K_HB bond volume (m^3); geometric mean for cross
        double khbI = getComponent(i).getAssociationVolumeSAFTVRMie();
        double khbJ = getComponent(j).getAssociationVolumeSAFTVRMie();
        double khbIJ = Math.sqrt(Math.abs(khbI) * Math.abs(khbJ));

        // Per-pair Dufal I using cross dispersion epsilon
        double Tr_ij = calcAssociationTemperature(i, j);
        double epsDispIJ = temperature / Tr_ij;
        double I_ij = calcDufalI(Tr_ij, rhoStar);

        // Delta = (exp(eps_HB/RT) - 1) * NA * K_HB * I
        double expTerm = Math.exp(epsHBIJ / (RGas * temperature)) - 1.0;
        double deltaBase = expTerm * NA * khbIJ * I_ij;

        // Temperature derivative: d(delta)/dT = dF/dT * NA * K_HB * I + F * NA * K_HB * dI/dT
        double dExpTermDT = -epsHBIJ / (RGas * temperature * temperature) * Math.exp(epsHBIJ / (RGas * temperature));
        double dIdT_ij = calcDufalIdTr(Tr_ij, rhoStar) / epsDispIJ;
        double deltadTBase = dExpTermDT * NA * khbIJ * I_ij + expTerm * NA * khbIJ * dIdT_ij;

        // Fill global site arrays with scheme indicator
        for (int a = 0; a < nSitesI; a++) {
          for (int b = 0; b < nSitesJ; b++) {
            int globalA = siteOffset[i] + a;
            int globalB = siteOffset[j] + b;
            deltaAssoc[globalA][globalB] = crossAssocScheme[i][j][a][b] * deltaBase;
            deltadTAssoc[globalA][globalB] = crossAssocScheme[i][j][a][b] * deltadTBase;
          }
        }
      }
    }
  }

  /**
   * Solves the association fraction X_A for all sites using successive substitution. X_A = 1 / (1 + (1/V) * sum_j nj *
   * sum_B delta_AB * X_B).
   *
   * @return true if converged
   */
  private boolean solveAssociation() {
    if (useASSOC == 0) {
      return true;
    }

    int maxIter = 500;
    // Resolve site fractions tightly enough for second differences of the association energy.
    double tol = 1.0e-14;

    for (int iter = 0; iter < maxIter; iter++) {
      double maxChange = 0.0;

      for (int i = 0; i < numberOfComponents; i++) {
        ComponentSAFTVRMie ci = (ComponentSAFTVRMie) getComponent(i);
        int nSitesI = hasAssociationParams(i) ? getComponent(i).getNumberOfAssociationSites() : 0;

        for (int a = 0; a < nSitesI; a++) {
          double sum = 0.0;
          for (int j = 0; j < numberOfComponents; j++) {
            ComponentSAFTVRMie cj = (ComponentSAFTVRMie) getComponent(j);
            int nSitesJ = hasAssociationParams(j) ? getComponent(j).getNumberOfAssociationSites() : 0;
            double nj = cj.getNumberOfMolesInPhase();
            for (int b = 0; b < nSitesJ; b++) {
              int globalA = siteOffset[i] + a;
              int globalB = siteOffset[j] + b;
              sum += nj / volumeSAFT * deltaAssoc[globalA][globalB] * cj.getXsiteAssoc()[b];
            }
          }
          double xNew = 1.0 / (1.0 + sum);
          double xOld = ci.getXsiteAssoc()[a];
          maxChange = Math.max(maxChange, Math.abs(xNew - xOld));
          ci.setXsiteAssoc(a, xNew);
        }
      }

      if (maxChange < tol) {
        return true;
      }
    }
    return false; // Did not converge
  }

  /**
   * Calculates hcpatot = sum_i ni * sum_A (1 - X_Ai).
   */
  private void calcAssocHCPA() {
    if (useASSOC == 0) {
      hcpatot = 0.0;
      return;
    }

    hcpatot = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      ComponentSAFTVRMie ci = (ComponentSAFTVRMie) getComponent(i);
      int nSites = hasAssociationParams(i) ? getComponent(i).getNumberOfAssociationSites() : 0;
      double ni = ci.getNumberOfMolesInPhase();
      for (int a = 0; a < nSites; a++) {
        hcpatot += ni * (1.0 - ci.getXsiteAssoc()[a]);
      }
    }
  }

  /**
   * Differentiate the full association energy, including the logarithms of the unbonded site fractions. Re-equilibrate
   * the sites at fixed composition and SI volume. Differencing the volume derivative at the same two states includes
   * the temperature dependence of the Dufal integral.
   */
  private void updateAssociationTemperatureDerivatives() {
    if (assocTemperatureValid) {
      return;
    }
    double step = temperature * 2.0e-4;
    PhaseSAFTVRMie trial = createAssociationTrial();
    trial.temperature = temperature + step;
    trial.refreshAssociation();
    double plus = trial.F_ASSOC_SAFT();
    double volumePlus = trial.cacheddFAssocDV;
    trial.temperature = temperature - step;
    trial.refreshAssociation();
    double minus = trial.F_ASSOC_SAFT();
    assocT = (plus - minus) / (2.0 * step);
    assocTT = (plus - 2.0 * cachedFAssoc + minus) / (step * step);
    assocTV = (volumePlus - trial.cacheddFAssocDV) / (2.0 * step);
    assocTemperatureValid = true;
  }

  /**
   * Solves the site balance for the current moles, temperature and SI volume and updates the first derivatives.
   *
   * <p>
   * The unbonded site fractions make the association energy stationary. Its first derivatives are therefore the
   * explicit derivatives at constant site fractions (Michelsen and Hendriks 2001). The bond strength depends on volume
   * and composition only through the reduced density of the association integral.
   * </p>
   */
  private void refreshAssociation() {
    computeDeltaAssoc();
    solveAssociation();
    calcAssocHCPA();
    double rhoStar = calcAssociationDensity();
    assocDensitySensitivity = calcAssociationDensitySensitivity(rhoStar);
    cacheddFAssocDV = (0.5 * hcpatot + assocDensitySensitivity * rhoStar) / volumeSAFT;
  }

  /**
   * Calculates how much the association energy falls when the reduced density of the association integral rises, at
   * constant volume, moles and site fractions.
   *
   * @param rhoStar reduced density of the association integral
   * @return the sum over all pairs of sites of n_i n_j X_A X_B dDelta/drhoStar, divided by 2V
   */
  private double calcAssociationDensitySensitivity(double rhoStar) {
    double sum = 0.0;
    gcpaAssoc = 1.0;
    boolean first = true;
    for (int i = 0; i < numberOfComponents; i++) {
      for (int j = 0; j < numberOfComponents; j++) {
        double bonds = calcBondStrength(i, j);
        if (bonds == 0.0) {
          continue;
        }
        double reducedTemperature = calcAssociationTemperature(i, j);
        double integral = calcDufalI(reducedTemperature, rhoStar);
        if (first) {
          gcpaAssoc = integral;
          first = false;
        }
        // The strength is proportional to the integral, so its derivative is scaled with the relative change.
        sum += bonds * calcDufalIdRhoStar(reducedTemperature, rhoStar) / integral;
      }
    }
    return 0.5 * sum / volumeSAFT;
  }

  /**
   * Sums the bonds between two components.
   *
   * @param i index of the first component
   * @param j index of the second component
   * @return the sum over the sites of n_i n_j X_A X_B Delta_AB
   */
  private double calcBondStrength(int i, int j) {
    double[] fractionsI = ((ComponentSAFTVRMie) getComponent(i)).getXsiteAssoc();
    double[] fractionsJ = ((ComponentSAFTVRMie) getComponent(j)).getXsiteAssoc();
    double sum = 0.0;
    for (int a = 0; a < countSites(i); a++) {
      for (int b = 0; b < countSites(j); b++) {
        sum += fractionsI[a] * fractionsJ[b] * deltaAssoc[siteOffset[i] + a][siteOffset[j] + b];
      }
    }
    return sum * getComponent(i).getNumberOfMolesInPhase() * getComponent(j).getNumberOfMolesInPhase();
  }

  /**
   * Derivative of the association energy with respect to the moles of a component at constant temperature and volume.
   *
   * <p>
   * The second term also applies to components without sites, because they change the density of the association
   * integral.
   * </p>
   *
   * @param component component index
   * @return the derivative in 1/mol
   */
  public double dF_ASSOC_SAFTdN(int component) {
    if (useASSOC == 0) {
      return 0.0;
    }
    ComponentSAFTVRMie target = (ComponentSAFTVRMie) getComponent(component);
    double sumLogFractions = 0.0;
    for (int a = 0; a < countSites(component); a++) {
      sumLogFractions += Math.log(target.getXsiteAssoc()[a]);
    }
    // rhoStar is proportional to sum(s_i s_j sigma_ij^3)/sum(s_i), with s_i = n_i m_i.
    double densityDerivative = ThermodynamicConstantsInterface.avagadroNumber * target.getmSAFTi() / volumeSAFT
        * (2.0 * calcMeanPairSigmaCubed(component) - calcAssociationSigmaCubed());
    return sumLogFractions - assocDensitySensitivity * densityDerivative;
  }

  /**
   * Creates a copy of the phase whose association can be solved for other moles, temperature or volume.
   *
   * @return the copy
   */
  private PhaseSAFTVRMie createAssociationTrial() {
    PhaseSAFTVRMie trial = clone();
    trial.deltaAssoc = new double[totalNumberOfAssociationSites][totalNumberOfAssociationSites];
    trial.deltadTAssoc = new double[totalNumberOfAssociationSites][totalNumberOfAssociationSites];
    return trial;
  }

  /**
   * Calculates the second derivatives of the association energy with respect to moles and volume, and the third volume
   * derivative.
   *
   * <p>
   * The site balance is solved again with the moles or the volume changed by a relative step of 2e-4, and the exact
   * first derivatives are differenced. Only the association is calculated for the trial states. The site fractions are
   * converged to 1e-14, so neither roundoff nor truncation is above about 1e-7.
   * </p>
   */
  private void updateAssociationSecondDerivatives() {
    if (assocSecondDerivativesValid) {
      return;
    }
    PhaseSAFTVRMie trial = createAssociationTrial();
    double volume = volumeSAFT;
    double volumeStep = volume * ASSOCIATION_STEP;
    trial.volumeSAFT = volume + volumeStep;
    trial.refreshAssociation();
    double slopePlus = trial.cacheddFAssocDV;
    double[] upper = trial.calcAssociationMoleDerivatives();
    trial.volumeSAFT = volume - volumeStep;
    trial.refreshAssociation();
    double slopeMinus = trial.cacheddFAssocDV;
    assocVV = (slopePlus - slopeMinus) / (2.0 * volumeStep);
    assocVVV = (slopePlus - 2.0 * cacheddFAssocDV + slopeMinus) / (volumeStep * volumeStep);
    assocNV = difference(upper, trial.calcAssociationMoleDerivatives(), 2.0 * volumeStep);

    trial.volumeSAFT = volume;
    assocNN = new double[numberOfComponents][];
    for (int j = 0; j < numberOfComponents; j++) {
      assocNN[j] = calcAssociationMoleSecondDerivatives(trial, j);
    }
    assocSecondDerivativesValid = true;
  }

  /**
   * Calculates the change of all mole derivatives of the association energy with the moles of one component.
   *
   * @param trial copy of this phase, which is used for the trial states and restored afterwards
   * @param j the component whose moles are changed
   * @return second derivatives with respect to the moles of each component and of component j
   */
  private double[] calcAssociationMoleSecondDerivatives(PhaseSAFTVRMie trial, int j) {
    ComponentSAFTVRMie changed = (ComponentSAFTVRMie) trial.getComponent(j);
    double moles = changed.getNumberOfMolesInPhase();
    // A trace component gets a step that is small compared with the phase, and only upwards.
    double step = Math.max(moles, 1.0e-3 * getNumberOfMolesInPhase()) * ASSOCIATION_STEP;
    changed.setMolesInPhase(moles + step);
    trial.refreshAssociation();
    double[] first = trial.calcAssociationMoleDerivatives();
    double[] result;
    if (moles > step) {
      changed.setMolesInPhase(moles - step);
      trial.refreshAssociation();
      result = difference(first, trial.calcAssociationMoleDerivatives(), 2.0 * step);
    } else {
      changed.setMolesInPhase(moles + 2.0 * step);
      trial.refreshAssociation();
      double[] second = trial.calcAssociationMoleDerivatives();
      double[] base = calcAssociationMoleDerivatives();
      result = new double[numberOfComponents];
      for (int i = 0; i < numberOfComponents; i++) {
        result[i] = (4.0 * first[i] - 3.0 * base[i] - second[i]) / (2.0 * step);
      }
    }
    changed.setMolesInPhase(moles);
    return result;
  }

  /**
   * Returns the mole derivatives of the association energy of all components.
   *
   * @return derivatives in 1/mol
   */
  private double[] calcAssociationMoleDerivatives() {
    double[] derivatives = new double[numberOfComponents];
    for (int i = 0; i < numberOfComponents; i++) {
      derivatives[i] = dF_ASSOC_SAFTdN(i);
    }
    return derivatives;
  }

  /**
   * Divides the difference of two arrays by a step.
   *
   * @param upper values at the upper state
   * @param lower values at the lower state
   * @param distance distance between the states
   * @return the difference quotients
   */
  private static double[] difference(double[] upper, double[] lower, double distance) {
    double[] result = new double[upper.length];
    for (int i = 0; i < result.length; i++) {
      result[i] = (upper[i] - lower[i]) / distance;
    }
    return result;
  }

  /**
   * Association Helmholtz free energy following PCSAFTa/CPA convention. F_ASSOC = sum_i ni * sum_A [ln(X_Ai) - X_Ai/2 +
   * 1/2].
   *
   * @return F_ASSOC
   */
  public double F_ASSOC_SAFT() {
    if (useASSOC == 0) {
      return 0.0;
    }
    double sum = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      ComponentSAFTVRMie ci = (ComponentSAFTVRMie) getComponent(i);
      int nSites = hasAssociationParams(i) ? getComponent(i).getNumberOfAssociationSites() : 0;
      double ni = ci.getNumberOfMolesInPhase();
      for (int a = 0; a < nSites; a++) {
        double xa = ci.getXsiteAssoc()[a];
        sum += ni * (Math.log(xa) - xa / 2.0 + 0.5);
      }
    }
    return sum;
  }

  /**
   * dF_ASSOC/dV (w.r.t. V_m3). Returns cached value computed during volInit.
   *
   * @return dF_ASSOC/dV_m3
   */
  public double dF_ASSOC_SAFTdV() {
    if (useASSOC == 0) {
      return 0.0;
    }
    return cacheddFAssocDV;
  }

  /**
   * Second volume derivative of the association energy, including the response of the site fractions.
   *
   * @return second volume derivative in SI units (m^-6)
   */
  public double dF_ASSOC_SAFTdVdV() {
    if (useASSOC == 0) {
      return 0.0;
    }
    updateAssociationSecondDerivatives();
    return assocVV;
  }

  /**
   * Third volume derivative of the association energy, including the response of the site fractions.
   *
   * @return third volume derivative in SI units (m^-9)
   */
  public double dF_ASSOC_SAFTdVdVdV() {
    if (useASSOC == 0) {
      return 0.0;
    }
    updateAssociationSecondDerivatives();
    return assocVVV;
  }

  /**
   * dF_ASSOC/dT.
   *
   * @return temperature derivative
   */
  public double dF_ASSOC_SAFTdT() {
    if (useASSOC == 0) {
      return 0.0;
    }
    updateAssociationTemperatureDerivatives();
    return assocT;
  }

  /**
   * d2F_ASSOC/dT2.
   *
   * @return second temperature derivative
   */
  public double dF_ASSOC_SAFTdTdT() {
    if (useASSOC == 0) {
      return 0.0;
    }
    updateAssociationTemperatureDerivatives();
    return assocTT;
  }

  /**
   * d2F_ASSOC/dTdV (w.r.t. V_m3). Numerical via central difference.
   *
   * @return cross derivative
   */
  public double dF_ASSOC_SAFTdTdV() {
    if (useASSOC == 0) {
      return 0.0;
    }
    updateAssociationTemperatureDerivatives();
    return assocTV;
  }

  /**
   * Returns total number of association sites in this phase.
   *
   * @return total sites
   */
  public int getTotalNumberOfAssociationSites() {
    return totalNumberOfAssociationSites;
  }

  /**
   * Returns association toggle.
   *
   * @return useASSOC
   */
  public int getUseASSOC() {
    return useASSOC;
  }

  /**
   * Returns hcpatot (sum of (1-XA)*n over all sites).
   *
   * @return hcpatot
   */
  public double getHcpatot() {
    return hcpatot;
  }

  /**
   * Returns association g (hard-sphere contact RDF used in delta).
   *
   * @return gcpaAssoc
   */
  public double getGcpaAssoc() {
    return gcpaAssoc;
  }

  /**
   * Returns the cross-association scheme indicator between sites of two components.
   *
   * @param comp1 component 1 index
   * @param comp2 component 2 index
   * @param site1 site index on comp1
   * @param site2 site index on comp2
   * @return 1 if sites can bond, 0 otherwise
   */
  public int getCrossAssociationScheme(int comp1, int comp2, int site1, int site2) {
    if (crossAssocScheme == null || comp1 >= crossAssocScheme.length || comp2 >= crossAssocScheme[comp1].length
        || site1 >= crossAssocScheme[comp1][comp2].length || site2 >= crossAssocScheme[comp1][comp2][site1].length) {
      return 0;
    }
    return crossAssocScheme[comp1][comp2][site1][site2];
  }

  /**
   * Returns the global delta between two sites (global indexing).
   *
   * @param globalSiteA global site index A
   * @param globalSiteB global site index B
   * @return delta value
   */
  public double getDeltaAssoc(int globalSiteA, int globalSiteB) {
    if (deltaAssoc == null) {
      return 0.0;
    }
    return deltaAssoc[globalSiteA][globalSiteB];
  }

  /**
   * Returns the site offset for component i (first global site index of component i).
   *
   * @param compIndex component index
   * @return site offset
   */
  public int getSiteOffset(int compIndex) {
    if (siteOffset == null) {
      return 0;
    }
    return siteOffset[compIndex];
  }

  // ===== Helmholtz free energy and derivatives =====

  /** {@inheritDoc} */
  @Override
  public double getF() {
    return useHS * F_HC_SAFT() + useDISP * F_DISP_SAFT() + useASSOC * F_ASSOC_SAFT();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdV() {
    return (useHS * dF_HC_SAFTdV() + useDISP * dF_DISP_SAFTdV() + useASSOC * dF_ASSOC_SAFTdV()) * 1.0e-5;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdVdV() {
    return (useHS * dF_HC_SAFTdVdV() + useDISP * dF_DISP_SAFTdVdV() + useASSOC * dF_ASSOC_SAFTdVdV()) * 1.0e-10;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdVdVdV() {
    return (useHS * dF_HC_SAFTdVdVdV() + useDISP * dF_DISP_SAFTdVdVdV() + useASSOC * dF_ASSOC_SAFTdVdVdV()) * 1.0e-15;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdT() {
    return useHS * dF_HC_SAFTdT() + useDISP * dF_DISP_SAFTdT() + useASSOC * dF_ASSOC_SAFTdT();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdT() {
    return useHS * dF_HC_SAFTdTdT() + useDISP * dF_DISP_SAFTdTdT() + useASSOC * dF_ASSOC_SAFTdTdT();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdV() {
    return (useHS * dF_HC_SAFTdTdV() + useDISP * dF_DISP_SAFTdTdV() + useASSOC * dF_ASSOC_SAFTdTdV()) * 1.0e-5;
  }

  // ===== Hard-chain contribution =====

  /**
   * Hard-chain Helmholtz free energy. F_HC = n * [m * a_HS - (m-1) * ln(g_HS)]
   *
   * @return F_HC
   */
  public double F_HC_SAFT() {
    return getNumberOfMolesInPhase() * (mSAFT * aHSSAFT - chainSum[0]);
  }

  /**
   * dF_HC/dV (w.r.t. V_m3).
   *
   * @return derivative
   */
  public double dF_HC_SAFTdV() {
    return volumeDerivative1(mSAFT * daHSSAFTdN - chainSum[1]);
  }

  /**
   * d2F_HC/dV2 (w.r.t. V_m3).
   *
   * @return derivative
   */
  public double dF_HC_SAFTdVdV() {
    return volumeDerivative2(mSAFT * daHSSAFTdN - chainSum[1], mSAFT * daHSSAFTdNdN - chainSum[2]);
  }

  /**
   * Third volume derivative of the hard-chain energy.
   *
   * @return derivative with respect to the volume in m^3
   */
  public double dF_HC_SAFTdVdVdV() {
    return volumeDerivative3(mSAFT * daHSSAFTdN - chainSum[1], mSAFT * daHSSAFTdNdN - chainSum[2],
        mSAFT * d3aHSSAFTdN3 - chainSum[3]);
  }

  /**
   * Converts a derivative with respect to the packing fraction to one with respect to the volume.
   *
   * @param first first derivative of an energy per mole with respect to the packing fraction
   * @return first volume derivative of the energy of the phase
   */
  private double volumeDerivative1(double first) {
    return getNumberOfMolesInPhase() * first * dnSAFTdV;
  }

  /**
   * Converts derivatives with respect to the packing fraction to the second volume derivative with the chain rule.
   *
   * @param first first derivative of an energy per mole with respect to the packing fraction
   * @param second second derivative
   * @return second volume derivative of the energy of the phase
   */
  private double volumeDerivative2(double first, double second) {
    return getNumberOfMolesInPhase() * (second * dnSAFTdV * dnSAFTdV + first * dnSAFTdVdV);
  }

  /**
   * Converts derivatives with respect to the packing fraction to the third volume derivative with the chain rule.
   *
   * @param first first derivative of an energy per mole with respect to the packing fraction
   * @param second second derivative
   * @param third third derivative
   * @return third volume derivative of the energy of the phase
   */
  private double volumeDerivative3(double first, double second, double third) {
    // The packing fraction is inversely proportional to the volume.
    double dnSAFTdVdVdV = -3.0 * dnSAFTdVdV / volumeSAFT;
    return getNumberOfMolesInPhase()
        * (third * dnSAFTdV * dnSAFTdV * dnSAFTdV + 3.0 * second * dnSAFTdV * dnSAFTdVdV + first * dnSAFTdVdVdV);
  }

  /**
   * dF_HC/dT.
   *
   * @return derivative
   */
  public double dF_HC_SAFTdT() {
    double step = Math.max(0.01, temperature * 2e-4);
    return (hardChainAt(temperature - 2 * step, volumeSAFT) - 8 * hardChainAt(temperature - step, volumeSAFT)
        + 8 * hardChainAt(temperature + step, volumeSAFT) - hardChainAt(temperature + 2 * step, volumeSAFT))
        / (12 * step);
  }

  /**
   * Second temperature derivative of the complete hard-chain energy at fixed volume and composition. Includes the
   * Barker-Henderson diameter curvature and explicit contact-value temperature dependence.
   *
   * @return derivative in K^-2
   */
  public double dF_HC_SAFTdTdT() {
    double step = Math.max(0.05, temperature * 1e-3);
    return (hardChainAt(temperature + step, volumeSAFT) - 2 * hardChainAt(temperature, volumeSAFT)
        + hardChainAt(temperature - step, volumeSAFT)) / (step * step);
  }

  /**
   * Mixed temperature/volume derivative of the complete hard-chain energy at fixed composition.
   *
   * @return derivative with respect to K and total volume in m^3
   */
  public double dF_HC_SAFTdTdV() {
    double stepT = Math.max(0.05, temperature * 1e-3);
    double stepV = volumeSAFT * 5e-4;
    return (hardChainAt(temperature + stepT, volumeSAFT + stepV) - hardChainAt(temperature + stepT, volumeSAFT - stepV)
        - hardChainAt(temperature - stepT, volumeSAFT + stepV) + hardChainAt(temperature - stepT, volumeSAFT - stepV))
        / (4 * stepT * stepV);
  }

  /**
   * Computes hard-chain energy for a thermal finite-difference stencil. Each diameter and the explicit epsilon/(kT)
   * contact term use the same trial temperature; the receiver is unchanged.
   *
   * @param trialTemperature temperature in K
   * @param trialVolume total volume in m^3
   * @return dimensionless hard-chain Helmholtz energy
   */
  private double hardChainAt(double trialTemperature, double trialVolume) {
    double[] diameters = new double[numberOfComponents];
    double moment = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      ComponentSAFTVRMie component = (ComponentSAFTVRMie) getComponent(i);
      diameters[i] = ComponentSAFTVRMie.calcEffectiveDiameter(component.getSigmaSAFTi(), component.getEpsikSAFT(),
          trialTemperature, component.getLambdaRSAFTVRMie(), component.getLambdaASAFTVRMie());
      moment += component.getNumberOfMolesInPhase() * component.getmSAFTi() * Math.pow(diameters[i], 3.0);
    }
    PackingFractionSeries packing = PackingFractionSeries
        .variable(Math.PI / 6.0 * ThermodynamicConstantsInterface.avagadroNumber * moment / trialVolume, 1);
    double chain = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      ComponentSAFTVRMie component = (ComponentSAFTVRMie) getComponent(i);
      double bonds = component.getNumberOfMolesInPhase() * (component.getmSAFTi() - 1.0);
      if (bonds != 0.0) {
        chain += bonds * calcLogContact(component, packing, trialTemperature, diameters[i]).value();
      }
    }
    return getNumberOfMolesInPhase() * mSAFT * MiePairPerturbation.hardSphereEnergy(packing).value() - chain;
  }

  // ===== Dispersion contribution (Lafitte 2013) =====

  /**
   * Total dispersion Helmholtz free energy. F_disp = n * m_bar * (a1 + a2 + a3) where m_bar is the mean segment number.
   *
   * @return F_DISP
   */
  public double F_DISP_SAFT() {
    return getNumberOfMolesInPhase() * mSAFT * (a1Disp + a2Disp + a3Disp);
  }

  /**
   * dF_DISP/dV (w.r.t. V_m3).
   *
   * @return derivative
   */
  public double dF_DISP_SAFTdV() {
    return volumeDerivative1(mSAFT * (da1DispDeta + da2DispDeta + da3DispDeta));
  }

  /**
   * d2F_DISP/dV2 (w.r.t. V_m3).
   *
   * @return derivative
   */
  public double dF_DISP_SAFTdVdV() {
    return volumeDerivative2(mSAFT * (da1DispDeta + da2DispDeta + da3DispDeta), mSAFT * d2aDispDeta2);
  }

  /**
   * Third volume derivative of the dispersion energy.
   *
   * @return derivative with respect to the volume in m^3
   */
  public double dF_DISP_SAFTdVdVdV() {
    return volumeDerivative3(mSAFT * (da1DispDeta + da2DispDeta + da3DispDeta), mSAFT * d2aDispDeta2,
        mSAFT * d3aDispDeta3);
  }

  /**
   * dF_DISP/dT.
   *
   * @return derivative
   */
  public double dF_DISP_SAFTdT() {
    return getNumberOfMolesInPhase() * mSAFT * (daDispDT + (da1DispDeta + da2DispDeta + da3DispDeta) * dNSAFTdT);
  }

  /**
   * d2F_DISP/dT2.
   *
   * @return derivative
   */
  public double dF_DISP_SAFTdTdT() {
    return getNumberOfMolesInPhase() * mSAFT * (d2aDispDT2 + 2.0 * d2aDispDetaDT * dNSAFTdT
        + d2aDispDeta2 * dNSAFTdT * dNSAFTdT + (da1DispDeta + da2DispDeta + da3DispDeta) * dNSAFTdTdT);
  }

  /**
   * d2F_DISP/dTdV.
   *
   * @return derivative
   */
  public double dF_DISP_SAFTdTdV() {
    return getNumberOfMolesInPhase() * mSAFT * (d2aDispDetaDT * dnSAFTdV + d2aDispDeta2 * dNSAFTdT * dnSAFTdV
        + (da1DispDeta + da2DispDeta + da3DispDeta) * dNSAFTdTdV);
  }

  // ===== Composition derivatives of the terms without association =====

  /**
   * Derivative of the packing fraction with respect to the moles of a component at constant volume.
   *
   * @param component component index
   * @return the derivative in 1/mol
   */
  private double packingDerivative(int component) {
    ComponentSAFTVRMie target = (ComponentSAFTVRMie) getComponent(component);
    double diameter = target.getdSAFTi();
    return ThermodynamicConstantsInterface.pi / 6.0 * ThermodynamicConstantsInterface.avagadroNumber
        * target.getmSAFTi() * diameter * diameter * diameter / volumeSAFT;
  }

  /**
   * Derivative of the hard-chain energy with respect to the moles of a component.
   *
   * <p>
   * The chain term of a component contains its own contact value. The mean contact value of the mixture would only give
   * the right sum over the components, not the right value for each of them.
   * </p>
   *
   * @param component component index
   * @return the derivative at constant temperature and volume in 1/mol
   */
  public double dF_HC_SAFTdN(int component) {
    double segments = getComponent(component).getmSAFTi();
    return segments * aHSSAFT - (segments - 1.0) * logContact[component]
        + getNumberOfMolesInPhase() * (mSAFT * daHSSAFTdN - chainSum[1]) * packingDerivative(component);
  }

  /**
   * Derivative of the dispersion energy with respect to the moles of a component.
   *
   * @param component component index
   * @return the derivative at constant temperature and volume in 1/mol
   */
  public double dF_DISP_SAFTdN(int component) {
    return getComponent(component).getmSAFTi() * (2.0 * aDispPerComp[component] - a1Disp - a2Disp - a3Disp)
        + getNumberOfMolesInPhase() * mSAFT * (da1DispDeta + da2DispDeta + da3DispDeta) * packingDerivative(component);
  }

  /**
   * Derivative of {@link #dF_HC_SAFTdN(int)} plus {@link #dF_DISP_SAFTdN(int)} with respect to the packing fraction at
   * constant moles, without the part from the packing derivative.
   *
   * @param component component index
   * @return the derivative in 1/mol
   */
  private double explicitMoleDerivativeSlope(int component) {
    double segments = getComponent(component).getmSAFTi();
    return segments * (daHSSAFTdN + 2.0 * daDispPerCompDeta[component] - da1DispDeta - da2DispDeta - da3DispDeta)
        - (segments - 1.0) * dLogContactDeta[component];
  }

  /**
   * Second derivative of the residual Helmholtz energy with respect to the moles of two components.
   *
   * <p>
   * All terms depend on the moles directly and through the packing fraction &eta;, which is linear in the moles. With
   * subscripts i and j for the direct derivatives, the chain rule gives
   * </p>
   *
   * <pre>
   * F_ij + F_i,eta eta_j + F_j,eta eta_i + F_eta,eta eta_i eta_j
   * </pre>
   *
   * <p>
   * Only the dispersion energy has a direct second derivative F_ij, since it contains products of segment fractions.
   * </p>
   *
   * @param i index of the first component
   * @param j index of the second component
   * @return the derivative at constant temperature and volume in 1/mol^2
   */
  public double dFdNdN(int i, int j) {
    double segmentMoles = getNumberOfMolesInPhase() * mSAFT;
    double direct = 2.0 * getComponent(i).getmSAFTi() * getComponent(j).getmSAFTi() / segmentMoles
        * (pairDispersion[i][j] - aDispPerComp[i] - aDispPerComp[j] + a1Disp + a2Disp + a3Disp);
    double packingI = packingDerivative(i);
    double packingJ = packingDerivative(j);
    double result = direct + explicitMoleDerivativeSlope(i) * packingJ + explicitMoleDerivativeSlope(j) * packingI
        + getNumberOfMolesInPhase() * (mSAFT * (daHSSAFTdNdN + d2aDispDeta2) - chainSum[2]) * packingI * packingJ;
    if (useASSOC > 0) {
      updateAssociationSecondDerivatives();
      // The two orders of differentiation differ only by the error of the numerical step.
      result += 0.5 * (assocNN[i][j] + assocNN[j][i]);
    }
    return result;
  }

  /**
   * Second derivative of the residual Helmholtz energy with respect to the moles of a component and the volume.
   *
   * @param component component index
   * @return the derivative at constant temperature, with the volume in the unit of NeqSim (1e-5 m^3)
   */
  public double dFdNdV(int component) {
    double packing = packingDerivative(component);
    double slope = getNumberOfMolesInPhase()
        * (mSAFT * (daHSSAFTdN + da1DispDeta + da2DispDeta + da3DispDeta) - chainSum[1]);
    double curvature = getNumberOfMolesInPhase() * (mSAFT * (daHSSAFTdNdN + d2aDispDeta2) - chainSum[2]);
    // The packing derivative is inversely proportional to the volume.
    double result = (explicitMoleDerivativeSlope(component) + curvature * packing) * dnSAFTdV
        - slope * packing / volumeSAFT;
    if (useASSOC > 0) {
      updateAssociationSecondDerivatives();
      result += assocNV[component];
    }
    return result * 1.0e-5;
  }

  // ===== Molar volume solver =====

  /**
   * {@inheritDoc}
   *
   * <p>
   * The solver only calculates what the pressure and its volume derivative need. All other terms are calculated once,
   * for the volume that was found.
   * </p>
   */
  @Override
  public double molarVolume(double pressure, double temperature, double A, double B, PhaseType pt)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    solvingVolume = true;
    try {
      solveMolarVolume(pressure, temperature, pt);
    } finally {
      solvingVolume = false;
    }
    volInit();
    return getMolarVolume();
  }

  /**
   * Finds the molar volume for a pressure and sets it in the phase.
   *
   * @param pressure pressure in bara
   * @param temperature temperature in K
   * @param pt phase type, which selects the gas or the liquid root
   * @throws neqsim.util.exception.IsNaNException if no finite volume is found
   * @throws neqsim.util.exception.TooManyIterationsException if the solver does not converge
   */
  private void solveMolarVolume(double pressure, double temperature, PhaseType pt)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    // SAFT-specific initial guess using segment diameter and packing fraction.
    // The SRK-based BonV guess doesn't work well for SAFT-VR Mie near spinodals.
    double initialVmNeqsim = -1.0;

    if (cachedMolarVolume > 1.0e-10) {
      // Validate cached volume is consistent with requested phase type.
      // Estimate eta from cached volume to check if liquid-like or gas-like.
      double dCheck = 0.0;
      double nMolesCheck = getNumberOfMolesInPhase();
      for (int i = 0; i < numberOfComponents; i++) {
        double xi = getComponent(i).getNumberOfMolesInPhase() / nMolesCheck;
        double di = 0.0;
        if (getComponent(i) instanceof ComponentSAFTVRMie) {
          di = ((ComponentSAFTVRMie) getComponent(i)).getdSAFTi();
        }
        if (di < 1.0e-15) {
          di = getComponent(i).getSigmaSAFTi();
        }
        if (di > 1.0e-15) {
          dCheck += xi * getComponent(i).getmSAFTi() * Math.pow(di, 3.0);
        }
      }
      double segVolCheck = Math.PI / 6.0 * 6.023e23 * dCheck;
      double VmSI_cached = cachedMolarVolume * 1.0e-5;
      double etaCached = (VmSI_cached > 0 && segVolCheck > 0) ? segVolCheck / VmSI_cached : -1.0;
      // Gas should have eta < 0.1, liquid should have eta > 0.15
      boolean cacheMatchesType = (pt == PhaseType.GAS && etaCached < 0.15) || (pt != PhaseType.GAS && etaCached > 0.1);
      if (cacheMatchesType) {
        initialVmNeqsim = cachedMolarVolume;
      }
      // If cache doesn't match, fall through to generate fresh initial guess
    } else {
      // Compute SAFT-based initial molar volume from target packing fraction.
      // eta = pi/6 * N_A * m * d^3 / Vm_SI => Vm_SI = pi/6 * N_A * m * d^3 / eta
      double dAvg = 0.0;
      double nMoles = getNumberOfMolesInPhase();
      for (int i = 0; i < numberOfComponents; i++) {
        double xi = getComponent(i).getNumberOfMolesInPhase() / nMoles;
        double di = 0.0;
        if (getComponent(i) instanceof ComponentSAFTVRMie) {
          di = ((ComponentSAFTVRMie) getComponent(i)).getdSAFTi();
        }
        if (di < 1.0e-15) {
          // BH diameter not yet computed — use sigma as fallback
          di = getComponent(i).getSigmaSAFTi();
        }
        if (di > 1.0e-15) {
          dAvg += xi * getComponent(i).getmSAFTi() * Math.pow(di, 3.0);
        }
      }
      double segVol = Math.PI / 6.0 * 6.023e23 * dAvg; // N_A * sum(xi*mi*di^3) * pi/6
      if (segVol > 1.0e-15 && pt != PhaseType.GAS) {
        // Liquid: target eta ~ 0.35 (typical liquid packing)
        double targetEta = 0.35;
        double VmSI = segVol / targetEta; // m3/mol
        initialVmNeqsim = VmSI * 1.0e5;
      } else if (segVol > 1.0e-15 && pt == PhaseType.GAS) {
        // Gas: use ideal gas as starting point, then fall back to SRK if needed
        double VmSI_ideal = R * temperature / (pressure * 1.0e5); // R*T/P in m3/mol
        initialVmNeqsim = VmSI_ideal * 1.0e5 * nMoles;
      }
    }

    if (initialVmNeqsim < 1.0e-10) {
      // Fallback to SRK-based initial guess
      double BonV = pt == PhaseType.GAS ? pressure * getB() / (numberOfMolesInPhase * temperature * R)
          : 2.0 / (2.0 + temperature / getPseudoCriticalTemperature());
      BonV = Math.max(1.0e-4, Math.min(1.0 - 1.0e-4, BonV));
      double Btemp = getB();
      if (Btemp <= 0) {
        logger.info("b negative in SAFT-VR Mie volume calc");
      }
      initialVmNeqsim = 1.0 / BonV * Btemp / numberOfMolesInPhase;
    }

    setMolarVolume(initialVmNeqsim);

    // Volume solver for SAFT-VR Mie.
    // For chain molecules (m > 1) or associated fluids, use scan+bisect for robustness.
    // Gas roots and non-associated monomer (m=1) fluids use homotopy continuation + Newton.
    boolean needsChainCorrection = mmin1SAFT > 1.0e-10 || calcmmin1SAFT() > 1.0e-10;
    boolean needsScanBisect = needsChainCorrection || useASSOC > 0;
    gMieCorrectionEnabled = true;

    // Compute SAFT segment volume for packing fraction (eta) calculations
    double segVolForCheck = 0.0;
    {
      double nMolesCheck2 = getNumberOfMolesInPhase();
      for (int i = 0; i < numberOfComponents; i++) {
        double xi = getComponent(i).getNumberOfMolesInPhase() / nMolesCheck2;
        double di = 0.0;
        if (getComponent(i) instanceof ComponentSAFTVRMie) {
          di = ((ComponentSAFTVRMie) getComponent(i)).getdSAFTi();
        }
        if (di < 1.0e-15) {
          di = getComponent(i).getSigmaSAFTi();
        }
        if (di > 1.0e-15) {
          segVolForCheck += xi * getComponent(i).getmSAFTi() * Math.pow(di, 3.0);
        }
      }
      segVolForCheck *= Math.PI / 6.0 * 6.023e23;
    }

    if (needsScanBisect && pt != PhaseType.GAS && segVolForCheck > 1e-15) {
      // --- LIQUID ROOT for chain molecules or associated fluids: scan + bisect ---
      gMieBlendFraction = 1.0;

      // Scan P(V) from dense (eta=0.52) to dilute (eta=0.05) to find liquid bracket
      int nScan = 40;
      double logVLo = Math.log(segVolForCheck / 0.52 * 1.0e5);
      double logVHi = Math.log(segVolForCheck / 0.05 * 1.0e5);
      double dLogV = (logVHi - logVLo) / nScan;

      double prevP = Double.NaN;
      double prevLogV = Double.NaN;
      double bracketLo = Double.NaN;
      double bracketHi = Double.NaN;

      for (int i = 0; i <= nScan; i++) {
        double logV = logVLo + i * dLogV;
        setMolarVolume(Math.exp(logV));
        this.volInit();
        double pScan = calcPressure();

        if (!Double.isNaN(prevP)) {
          // First crossing: P drops from above target to below (liquid branch)
          if (prevP >= pressure && pScan < pressure) {
            bracketLo = prevLogV;
            bracketHi = logV;
            break;
          }
        }
        prevP = pScan;
        prevLogV = logV;
      }

      if (!Double.isNaN(bracketLo)) {
        // Bisect in log-V space to machine precision
        for (int bisIter = 0; bisIter < 60; bisIter++) {
          double logVMid = 0.5 * (bracketLo + bracketHi);
          setMolarVolume(Math.exp(logVMid));
          this.volInit();
          double pMid = calcPressure();

          if (pMid > pressure) {
            bracketLo = logVMid;
          } else {
            bracketHi = logVMid;
          }
          if (bracketHi - bracketLo < 1.0e-13) {
            break;
          }
        }
        double logVFinal = 0.5 * (bracketLo + bracketHi);
        setMolarVolume(Math.exp(logVFinal));
        this.volInit();
        Z = pressure * getMolarVolume() / (R * temperature);
      } else {
        // No bracket found (P below spinodal minimum — no liquid root at this P).
        // Fall back to homotopy: best-effort volume for the VLE solver.
        setMolarVolume(initialVmNeqsim);
        double[] alphaStepsFb = new double[] {0.0, 0.1, 0.2, 0.3, 0.5, 0.7, 0.9, 1.0};
        for (double alpha : alphaStepsFb) {
          gMieBlendFraction = alpha;
          double logVm = Math.log(getMolarVolume());
          double oldLogVm = logVm;
          int iter = 0;
          do {
            iter++;
            this.volInit();
            oldLogVm = logVm;
            double Vtotal = getMolarVolume() * numberOfMolesInPhase;
            double pCalc = calcPressure();
            double dPdVtotal = calcPressuredV();
            double h = pressure - pCalc;
            if (Math.abs(dPdVtotal) < 1.0e-100) {
              break;
            }
            double deltaLogV = h / (Vtotal * dPdVtotal);
            deltaLogV = Math.max(-2.0, Math.min(2.0, deltaLogV));
            logVm = logVm + 0.9 * deltaLogV;
            setMolarVolume(Math.exp(logVm));
            Z = pressure * getMolarVolume() / (R * temperature);
          } while (Math.abs(logVm - oldLogVm) > 1.0e-8 && iter < 300);
        }
      }
    } else if (needsScanBisect && pt == PhaseType.GAS && segVolForCheck > 1e-15) {
      // --- GAS ROOT for chain molecules or associated fluids: scan + bisect ---
      gMieBlendFraction = 1.0;

      // Scan P(V) from dilute (large V) to moderate density.
      // Gas branch: P increases as V decreases until the gas spinodal.
      // Restrict to gas-like densities (eta < 0.10) to avoid unstable region.
      // The upper volume bound must encompass the ideal gas solution:
      // V_ideal = n*R*T/P (in NeqSim units). Use 2x ideal gas as safety margin.
      int nScan = 50;
      double logVLo = Math.log(segVolForCheck / 0.10 * 1.0e5); // moderate gas density
      double idealGasVol = R * temperature / pressure; // per-mole ideal gas V in NeqSim units
      double logVFromEta = Math.log(segVolForCheck / 0.001 * 1.0e5);
      double logVFromIdeal = Math.log(idealGasVol * 2.0); // 2x ideal gas
      double logVHi = Math.max(logVFromEta, logVFromIdeal); // take the larger bound
      double dLogV = (logVHi - logVLo) / nScan;

      double prevP = Double.NaN;
      double prevLogV = Double.NaN;
      double bracketLo = Double.NaN;
      double bracketHi = Double.NaN;

      // Track the gas spinodal (max P on gas branch) for fallback
      double maxPScan = -1e30;
      double logVAtMaxP = logVHi;

      // Scan from dilute (high V, high index) to dense (low V, low index)
      for (int i = nScan; i >= 0; i--) {
        double logV = logVLo + i * dLogV;
        setMolarVolume(Math.exp(logV));
        this.volInit();
        double pScan = calcPressure();

        if (pScan > maxPScan) {
          maxPScan = pScan;
          logVAtMaxP = logV;
        }

        if (!Double.isNaN(prevP)) {
          // Gas root crossing: P rises through target as V decreases
          if (prevP <= pressure && pScan > pressure) {
            bracketHi = prevLogV; // larger V, lower P
            bracketLo = logV; // smaller V, higher P
            break;
          }
        }
        prevP = pScan;
        prevLogV = logV;
      }

      if (!Double.isNaN(bracketLo)) {
        // Bisect: bracketLo has P > target (smaller V), bracketHi has P < target (larger V)
        for (int bisIter = 0; bisIter < 60; bisIter++) {
          double logVMid = 0.5 * (bracketLo + bracketHi);
          setMolarVolume(Math.exp(logVMid));
          this.volInit();
          double pMid = calcPressure();

          if (pMid > pressure) {
            bracketLo = logVMid;
          } else {
            bracketHi = logVMid;
          }
          if (bracketHi - bracketLo < 1.0e-13) {
            break;
          }
        }
        double logVFinal = 0.5 * (bracketLo + bracketHi);
        setMolarVolume(Math.exp(logVFinal));
        this.volInit();
        Z = pressure * getMolarVolume() / (R * temperature);
      } else {
        // No gas root found: P > gas spinodal max (above Psat).
        // Use the gas spinodal volume as fallback. This gives a physically
        // meaningful gas-like state whose fugacity coefficient properly reflects
        // that the pressure is too high for a gas to exist, driving the VLE
        // solver to reduce pressure.
        setMolarVolume(Math.exp(logVAtMaxP));
        this.volInit();
        Z = pressure * getMolarVolume() / (R * temperature);
      }
    } else {
      // --- Non-associated MONOMER (m=1): homotopy continuation + Newton ---
      double[] alphaSteps = needsChainCorrection ? new double[] {0.0, 0.1, 0.2, 0.3, 0.5, 0.7, 0.9, 1.0}
          : new double[] {0.0};
      double logVmTol = needsChainCorrection ? 1.0e-8 : 1.0e-10;

      for (double alpha : alphaSteps) {
        gMieBlendFraction = alpha;

        double logVm = Math.log(getMolarVolume());
        double oldLogVm = logVm;
        int iterations = 0;
        int maxIterations = 300;

        do {
          iterations++;
          this.volInit();
          oldLogVm = logVm;
          double Vtotal = getMolarVolume() * numberOfMolesInPhase;
          double pCalc = calcPressure();
          double dPdVtotal = calcPressuredV();
          double h = pressure - pCalc;

          if (Math.abs(dPdVtotal) < 1.0e-100) {
            break;
          }

          double deltaLogV = h / (Vtotal * dPdVtotal);
          deltaLogV = Math.max(-2.0, Math.min(2.0, deltaLogV));

          logVm = logVm + 0.9 * deltaLogV;
          setMolarVolume(Math.exp(logVm));
          Z = pressure * getMolarVolume() / (R * temperature);
        } while (Math.abs(logVm - oldLogVm) > logVmTol && iterations < maxIterations);

        if (iterations >= maxIterations) {
          throw new neqsim.util.exception.TooManyIterationsException(this, "molarVolume", maxIterations);
        }
      }
    }

    // Ensure full g_Mie is active for subsequent property calculations
    gMieBlendFraction = 1.0;

    if (Double.isNaN(getMolarVolume())) {
      throw new neqsim.util.exception.IsNaNException(this, "molarVolume", "Molar volume");
    }
    cachedMolarVolume = getMolarVolume();
  }

  // ===== Composition helpers =====

  /**
   * Calculates mean segment number m-bar = sum(xi * mi).
   *
   * @return mean segment number
   */
  public double calcmSAFT() {
    double temp = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      temp += getComponent(i).getNumberOfMolesInPhase() / getNumberOfMolesInPhase() * getComponent(i).getmSAFTi();
    }
    return temp;
  }

  /**
   * Calculates sum(xi * (mi - 1)).
   *
   * @return m-1 average
   */
  public double calcmmin1SAFT() {
    double temp = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      temp += getComponent(i).getNumberOfMolesInPhase() / getNumberOfMolesInPhase()
          * (getComponent(i).getmSAFTi() - 1.0);
    }
    return temp;
  }

  /**
   * Calculates sum(xi * mi * di^3).
   *
   * @return d^3 weighted sum
   */
  public double calcdSAFT() {
    double temp = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      temp += getComponent(i).getNumberOfMolesInPhase() / getNumberOfMolesInPhase() * getComponent(i).getmSAFTi()
          * Math.pow(((ComponentSAFTVRMie) getComponent(i)).getdSAFTi(), 3.0);
    }
    return temp;
  }

  /**
   * Calculates mean diameter from (sum ni*mi*di^3 / sum ni*mi)^(1/3).
   *
   * @return mean diameter in m
   */
  public double calcdmeanSAFT() {
    double num = 0.0;
    double den = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      num += getComponent(i).getNumberOfMolesInPhase() * getComponent(i).getmSAFTi()
          * Math.pow(((ComponentSAFTVRMie) getComponent(i)).getdSAFTi(), 3.0);
      den += getComponent(i).getNumberOfMolesInPhase() * getComponent(i).getmSAFTi();
    }
    if (den < 1.0e-100) {
      return 0.0;
    }
    return Math.pow(num / den, 1.0 / 3.0);
  }

  /**
   * Temperature derivative of dSAFT = sum(xi * mi * 3*di^2 * ddi/dT).
   *
   * @return d(dSAFT)/dT
   */
  public double getdDSAFTdT() {
    double temp = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      ComponentSAFTVRMie comp = (ComponentSAFTVRMie) getComponent(i);
      double ddi = comp.getdSAFTi();
      double ddidT = comp.getDdSAFTidT();
      temp += getComponent(i).getNumberOfMolesInPhase() / getNumberOfMolesInPhase() * getComponent(i).getmSAFTi() * 3.0
          * ddi * ddi * ddidT;
    }
    return temp;
  }

  /**
   * Second temperature derivative of the segment-diameter moment, evaluated from the BH quadrature.
   *
   * @return d2(dSAFT)/dT2
   */
  public double getd2DSAFTdTdT() {
    double step = Math.max(0.01, temperature * 1e-3);
    double result = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      ComponentSAFTVRMie component = (ComponentSAFTVRMie) getComponent(i);
      double sigma = component.getSigmaSAFTi();
      double epsilon = component.getEpsikSAFT();
      double repulsive = component.getLambdaRSAFTVRMie();
      double attractive = component.getLambdaASAFTVRMie();
      double plus = ComponentSAFTVRMie.calcEffectiveDiameter(sigma, epsilon, temperature + step, repulsive, attractive);
      double center = ComponentSAFTVRMie.calcEffectiveDiameter(sigma, epsilon, temperature, repulsive, attractive);
      double minus = ComponentSAFTVRMie.calcEffectiveDiameter(sigma, epsilon, temperature - step, repulsive,
          attractive);
      result += component.getNumberOfMolesInPhase() / getNumberOfMolesInPhase() * component.getmSAFTi()
          * (Math.pow(plus, 3.0) - 2 * Math.pow(center, 3.0) + Math.pow(minus, 3.0)) / (step * step);
    }
    return result;
  }

  // ===== Legacy / compatibility getters needed by ComponentSAFTVRMie =====

  /**
   * Returns the d^3 weighted sum for component access.
   *
   * @return dSAFT
   */
  public double getDSAFT() {
    return dSAFT;
  }

  /**
   * Returns daHS/deta.
   *
   * @return daHSSAFTdN
   */
  public double getDaHSSAFTdN() {
    return daHSSAFTdN;
  }

  /**
   * Returns dgHS/deta.
   *
   * @return dgHSSAFTdN
   */
  public double getDgHSSAFTdN() {
    return dgHSSAFTdN;
  }

  /**
   * Returns the SAFT volume in m3.
   *
   * @return volumeSAFT
   */
  public double getVolumeSAFT() {
    return volumeSAFT;
  }

  /**
   * Returns the packing fraction.
   *
   * @return nSAFT (eta)
   */
  public double getNSAFT() {
    return nSAFT;
  }

  /**
   * Returns mean segment number.
   *
   * @return m-bar
   */
  public double getmSAFT() {
    return mSAFT;
  }

  /**
   * Returns the per-component weighted dispersion sum: aDispPerComp[i] = sum_l xs_l * (a1_il+a2_il+a3_il). Used for
   * analytical dF_DISP/dNi. Returns 0 if not computed (single component).
   *
   * @param compIndex component index
   * @return per-component dispersion sum
   */
  public double getADispPerComp(int compIndex) {
    if (aDispPerComp != null && compIndex >= 0 && compIndex < aDispPerComp.length) {
      return aDispPerComp[compIndex];
    }
    return a1Disp + a2Disp + a3Disp; // For pure component, equals total aDisp
  }

  /**
   * Returns hard-sphere RDF at contact.
   *
   * @return ghs
   */
  public double getGhsSAFT() {
    return ghsSAFT;
  }

  /**
   * Returns hard-sphere Helmholtz energy per mole.
   *
   * @return aHS
   */
  public double getAHSSAFT() {
    return aHSSAFT;
  }

  /**
   * Returns sum(xi*(mi-1)).
   *
   * @return mmin1SAFT
   */
  public double getMmin1SAFT() {
    return mmin1SAFT;
  }

  /**
   * Returns useHS toggle.
   *
   * @return useHS
   */
  public int getUseHS() {
    return useHS;
  }

  /**
   * Returns useDISP toggle.
   *
   * @return useDISP
   */
  public int getUseDISP() {
    return useDISP;
  }

  /**
   * Returns first-order dispersion perturbation a1/(NkT).
   *
   * @return a1Disp
   */
  public double getA1Disp() {
    return a1Disp;
  }

  /**
   * Returns second-order dispersion perturbation a2/(NkT).
   *
   * @return a2Disp
   */
  public double getA2Disp() {
    return a2Disp;
  }

  /**
   * Returns third-order dispersion perturbation a3/(NkT).
   *
   * @return a3Disp
   */
  public double getA3Disp() {
    return a3Disp;
  }

  /**
   * Returns da1Disp/deta derivative.
   *
   * @return da1Disp/deta
   */
  public double getDa1DispDeta() {
    return da1DispDeta;
  }

  /**
   * Returns da2Disp/deta derivative.
   *
   * @return da2Disp/deta
   */
  public double getDa2DispDeta() {
    return da2DispDeta;
  }

  /**
   * Returns da3Disp/deta derivative.
   *
   * @return da3Disp/deta
   */
  public double getDa3DispDeta() {
    return da3DispDeta;
  }

  /**
   * Returns the d(dSAFT)/dN_i helper for composition differentiation.
   *
   * @param mi segment number of component i
   * @param di diameter of component i
   * @param nMoles total moles
   * @return d(dSAFT)/dN_i contribution (partial through d^3 sum)
   */
  public double getdDSAFTdTprime(double mi, double di, double nMoles) {
    return mi * Math.pow(di, 3.0) / nMoles - dSAFT / nMoles;
  }

  // ===== Legacy dispersion getters (stubs for ComponentSAFTVRMie compatibility) =====
  // These are used by ComponentSAFTVRMie.Finit() in the old decomposed derivative approach.
  // With the new Lafitte formulation, dFdN is computed numerically in the component.

  /**
   * Returns the dispersion volume term (legacy, stub).
   *
   * @return 0.0
   */
  public double getF1dispVolTerm() {
    return 0.0;
  }

  /**
   * Returns F1 dispersion sum term (legacy, stub).
   *
   * @return 0.0
   */
  public double getF1dispSumTerm() {
    return 0.0;
  }

  /**
   * Returns F2 dispersion sum term (legacy, stub).
   *
   * @return 0.0
   */
  public double getF2dispSumTerm() {
    return 0.0;
  }

  /**
   * Returns I1 integral derivative w.r.t. eta (legacy, stub).
   *
   * @return 0.0
   */
  public double calcF1dispI1dN() {
    return 0.0;
  }

  /**
   * Returns I1 integral derivative w.r.t. m (legacy, stub).
   *
   * @return 0.0
   */
  public double calcF1dispI1dm() {
    return 0.0;
  }

  /**
   * Returns I2 integral derivative w.r.t. eta (legacy, stub).
   *
   * @return 0.0
   */
  public double calcF2dispI2dN() {
    return 0.0;
  }

  /**
   * Returns I2 integral derivative w.r.t. m (legacy, stub).
   *
   * @return 0.0
   */
  public double calcF2dispI2dm() {
    return 0.0;
  }

  /**
   * Returns the ZHC factor (legacy, stub returns 1.0 to avoid division by zero).
   *
   * @return 1.0
   */
  public double getF2dispZHC() {
    return 1.0;
  }
}

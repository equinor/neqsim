package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentCPAInterface;
import neqsim.thermo.component.ComponentSrkCPA;
import neqsim.util.exception.IsNaNException;

/**
 * Association site-space representation, component site I/O, volume finalization, and reduced-dimension CPA volume
 * derivative evaluation shared by accelerated SRK-CPA phase solvers.
 *
 * <p>
 * Represents both full site space ({@code p = n_s} with identity mapping and unit multiplicities) and symmetry-reduced
 * site space ({@code p <= n_s} grouping equivalent sites on the same component with identical {@code deltaNog} rows).
 * Owned via a {@code private transient} field on each phase so clones and deserialized instances never share mutable
 * scratch arrays.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class CpaSiteSpace {
  /** Tolerance for matching {@code deltaNog} rows when grouping symmetric sites. */
  private static final double SYMMETRY_TOL = 1.0e-30;

  /** Number of unique site unknowns in the current mapping ({@code -1} when not prepared). */
  private int numTypes = -1;
  /** Maps individual site index {@code 0..ns-1} to unknown index {@code 0..p-1}. */
  private int[] siteToType;
  /** Representative individual site index for each unknown {@code 0..p-1}. */
  private int[] typeRepSite;
  /** Multiplicity (number of equivalent individual sites) for each unknown {@code 0..p-1}. */
  private int[] typeMult;
  /** Component index owning each unknown {@code 0..p-1}. */
  private int[] typeCompIdx;
  /** Cached flat buffer for reading all individual component site fractions. */
  private double[] workXSiteFull;

  // --- Cached work arrays for reduced initCPAMatrix(1) ---
  /** Reduced interaction matrix {@code K_red}. */
  private double[][] workKlk;
  /** Row-major reduced association Hessian. */
  private double[] workHessFlat;
  /** Row-major LU factors of the reduced Hessian. */
  private double[] workHessLU;
  /** Pivot indices for {@link #workHessLU}. */
  private int[] workHessPivot;
  /** Power-of-two row scales used when equilibrating the reduced Hessian. */
  private double[] workHessScale;
  /** Reduced site-fraction vector. */
  private double[] workKsi;
  /** Reduced component mole vector (with dilute floor for zero-mole rows). */
  private double[] workM;
  /** Product {@code K_red * X}. */
  private double[] workKlkKsi;
  /** Reduced site-fraction volume derivatives {@code dX / dV}. */
  private double[] workXV;
  /** Dimension for which reduced {@code initCPAMatrix(1)} work arrays are allocated. */
  private int workP = 0;

  /**
   * When {@code true}, {@link #initReducedCPAMatrix(PhaseSrkCPA, int)} skips refreshing {@code delta} because the
   * caller's outer loop just updated it for the current volume.
   */
  private boolean skipDeltaUpdateInInitCPA = false;

  /**
   * Create an empty site-space workspace.
   */
  CpaSiteSpace() {
  }

  /**
   * Invalidate the current site-type mapping after component or mixing-rule changes.
   */
  void invalidate() {
    numTypes = -1;
  }

  /**
   * Set whether {@link #initReducedCPAMatrix(PhaseSrkCPA, int)} should skip
   * {@link #updateDeltaWithG(PhaseSrkCPA, int)}.
   *
   * @param skip {@code true} when the caller already refreshed {@code delta} at the current volume
   */
  void setSkipDeltaUpdateInInitCPA(boolean skip) {
    this.skipDeltaUpdateInInitCPA = skip;
  }

  /**
   * Get the number of unique site unknowns in the current mapping.
   *
   * @return number of site types, or {@code -1} if invalid
   */
  int getNumTypes() {
    return numTypes;
  }

  /**
   * Get the representative individual site indices for each unknown.
   *
   * @return representative site index array
   */
  int[] getTypeRepSite() {
    return typeRepSite;
  }

  /**
   * Get the site multiplicities for each unknown.
   *
   * @return multiplicity array
   */
  int[] getTypeMult() {
    return typeMult;
  }

  /**
   * Prepare an identity (full-space) mapping where each individual site is its own unknown with multiplicity 1.
   *
   * @param phase CPA phase whose {@code moleculeNumber} array defines site ownership
   * @param ns total number of individual association sites
   * @return {@code ns}
   */
  int prepareFull(PhaseSrkCPA phase, int ns) {
    ensureMapCapacity(ns);
    int[] molNum = phase.moleculeNumber;
    for (int i = 0; i < ns; i++) {
      siteToType[i] = i;
      typeRepSite[i] = i;
      typeMult[i] = 1;
      typeCompIdx[i] = molNum[i];
    }
    numTypes = ns;
    return ns;
  }

  /**
   * Prepare a symmetry-reduced site mapping by grouping equivalent sites on the same component with identical
   * {@code deltaNog} rows. Reuses existing mapping arrays to avoid per-call allocations while staying fresh across
   * active-component or mixing-rule changes.
   *
   * @param phase CPA phase whose {@code moleculeNumber} and {@code deltaNog} define site symmetry
   * @param ns total number of individual association sites
   * @return number of unique site types {@code p}
   */
  int prepareReduced(PhaseSrkCPA phase, int ns) {
    ensureMapCapacity(ns);
    int[] molNum = phase.moleculeNumber;
    double[][] deltaNog = phase.deltaNog;
    int count = 0;

    for (int i = 0; i < ns; i++) {
      boolean matched = false;
      double[] rowI = deltaNog[i];
      for (int t = 0; t < count; t++) {
        int rep = typeRepSite[t];
        if (molNum[i] != molNum[rep]) {
          continue;
        }
        double[] rowRep = deltaNog[rep];
        boolean identical = true;
        for (int j = 0; j < ns; j++) {
          if (Math.abs(rowI[j] - rowRep[j]) > SYMMETRY_TOL) {
            identical = false;
            break;
          }
        }
        if (identical) {
          siteToType[i] = t;
          typeMult[t]++;
          matched = true;
          break;
        }
      }
      if (!matched) {
        typeRepSite[count] = i;
        siteToType[i] = count;
        typeMult[count] = 1;
        typeCompIdx[count] = molNum[i];
        count++;
      }
    }
    numTypes = count;
    return count;
  }

  /**
   * Read site fractions from component objects into {@code xOut} (length at least {@code p}).
   *
   * @param phase CPA phase owning the components
   * @param xOut output array receiving site fractions per unknown
   * @param p number of active unknowns
   * @param ns total number of individual association sites
   */
  void readSiteFractions(PhaseSrkCPA phase, double[] xOut, int p, int ns) {
    if (p == ns) {
      int idx = 0;
      for (int i = 0; i < phase.numberOfComponents; i++) {
        int sites = phase.componentArray[i].getNumberOfAssociationSites();
        if (sites == 0) {
          continue;
        }
        double[] compX = ((ComponentSrkCPA) phase.componentArray[i]).getXsite();
        for (int j = 0; j < sites; j++) {
          xOut[idx++] = compX[j];
        }
      }
      return;
    }

    ensureFullXBuffer(ns);
    int idx = 0;
    for (int i = 0; i < phase.numberOfComponents; i++) {
      int sites = phase.componentArray[i].getNumberOfAssociationSites();
      if (sites == 0) {
        continue;
      }
      double[] compX = ((ComponentSrkCPA) phase.componentArray[i]).getXsite();
      for (int j = 0; j < sites; j++) {
        workXSiteFull[idx++] = compX[j];
      }
    }
    for (int t = 0; t < p; t++) {
      xOut[t] = workXSiteFull[typeRepSite[t]];
    }
  }

  /**
   * Expand and write site fractions from {@code xIn} onto all individual component association sites.
   *
   * @param phase CPA phase owning the components
   * @param xIn site fractions per unknown (length at least {@code numTypes})
   */
  void writeSiteFractions(PhaseSrkCPA phase, double[] xIn) {
    int idx = 0;
    for (int i = 0; i < phase.numberOfComponents; i++) {
      int sites = phase.componentArray[i].getNumberOfAssociationSites();
      if (sites == 0) {
        continue;
      }
      ComponentCPAInterface comp = (ComponentCPAInterface) phase.componentArray[i];
      for (int j = 0; j < sites; j++) {
        comp.setXsite(j, xIn[siteToType[idx++]]);
      }
    }
  }

  /**
   * Populate component mole counts per unknown.
   *
   * @param phase CPA phase owning the components
   * @param molesOut output mole array (length at least {@code p})
   * @param p number of active unknowns
   */
  void fillMoles(PhaseSrkCPA phase, double[] molesOut, int p) {
    for (int t = 0; t < p; t++) {
      molesOut[t] = phase.componentArray[typeCompIdx[t]].getNumberOfMolesInPhase();
    }
  }

  /**
   * Initialize site fractions before entering a volume solver loop, running a 10-step successive substitution warm-up
   * either unconditionally or on cold start.
   *
   * @param phase CPA phase
   * @param xOut output site fractions per unknown
   * @param p number of active unknowns
   * @param ns total number of individual association sites
   * @param alwaysWarmup {@code true} to run {@code solveX2(10)} unconditionally; {@code false} to warm up only if any
   * site fraction is outside {@code (1e-15, 1.0)} or non-finite
   */
  void initializeSiteFractions(PhaseSrkCPA phase, double[] xOut, int p, int ns, boolean alwaysWarmup) {
    if (alwaysWarmup) {
      phase.solveX2(10);
      readSiteFractions(phase, xOut, p, ns);
      return;
    }

    readSiteFractions(phase, xOut, p, ns);
    boolean needsInit = false;
    for (int t = 0; t < p; t++) {
      double val = xOut[t];
      if (!(val > 1.0e-15 && val < 1.0)) {
        needsInit = true;
        break;
      }
    }
    if (needsInit) {
      for (int t = 0; t < p; t++) {
        xOut[t] = 0.5;
      }
      writeSiteFractions(phase, xOut);
      phase.solveX2(10);
      readSiteFractions(phase, xOut, p, ns);
    }
  }

  /**
   * Evaluate reduced-dimension CPA volume derivatives ({@code FCPA}, {@code dFCPAdV}, {@code dFCPAdVdV},
   * {@code dFCPAdVdVdV}) for {@code type <= 1} when symmetry reduction is active.
   *
   * <p>
   * Uses {@link PhaseSrkCPA}'s negative-definite symmetric factorization with row-equilibrated LU fallback so trace
   * associating components are preserved without precision loss.
   * </p>
   *
   * @param phase CPA phase to update
   * @param type derivative initialization level
   * @return {@code true} if handled completely; {@code false} if the caller should delegate to
   * {@code super.initCPAMatrix(type)}
   */
  boolean initReducedCPAMatrix(PhaseSrkCPA phase, int type) {
    int ns = phase.getTotalNumberOfAccociationSites();
    if (ns == 0) {
      zeroCpaDerivatives(phase);
      return true;
    }

    if (type > 1) {
      phase.solveX();
      return false;
    }

    if (numTypes < 1 || numTypes >= ns) {
      return false;
    }

    int p = numTypes;
    ensureReducedMatrixWork(p);

    double totalVolume = phase.getTotalVolume();
    double invV = 1.0 / totalVolume;
    double invV2 = invV * invV;
    double invV3 = invV2 * invV;

    if (!skipDeltaUpdateInInitCPA) {
      updateDeltaWithG(phase, ns);
    }

    double fV = phase.getGcpav() - invV;
    double gvvTerm = phase.gcpavv + invV2;
    double fVV = fV * fV + gvvTerm;
    double fVVV = fV * fV * fV + 3.0 * fV * gvvTerm + (phase.gcpavvv - 2.0 * invV3);

    readSiteFractions(phase, workKsi, p, ns);
    double diluteFloor = phase.numberOfMolesInPhase * 1.0e-50;
    for (int t = 0; t < p; t++) {
      double rawMoles = phase.componentArray[typeCompIdx[t]].getNumberOfMolesInPhase();
      workM[t] = rawMoles == 0.0 ? diluteFloor : rawMoles;
    }

    // Build reduced K matrix: K_red[a][b] = mult_a * mult_b * n_a * n_b * delta(rep_a, rep_b) / V
    double[][] delta = phase.delta;
    for (int a = 0; a < p; a++) {
      double maInvV = typeMult[a] * workM[a] * invV;
      int repA = typeRepSite[a];
      for (int b = a; b < p; b++) {
        double k = maInvV * typeMult[b] * workM[b] * delta[repA][typeRepSite[b]];
        workKlk[a][b] = k;
        workKlk[b][a] = k;
      }
    }

    // K_red * X and flat row-major symmetric reduced Hessian
    for (int a = 0; a < p; a++) {
      double s = 0.0;
      double[] kRow = workKlk[a];
      int ap = a * p;
      for (int b = 0; b < p; b++) {
        double kab = kRow[b];
        s += kab * workKsi[b];
        workHessFlat[ap + b] = -kab;
      }
      workKlkKsi[a] = s;
      workHessFlat[ap + a] -= typeMult[a] * workM[a] / (workKsi[a] * workKsi[a]);
      workXV[a] = fV * s;
    }

    // Solve H_red * XV = fV * K_red * X with trace-preserving factorization
    boolean equilibrated = false;
    if (!PhaseSrkCPA.symmetricFactor(workHessFlat, workHessLU, workHessPivot, p)) {
      equilibrated = PhaseSrkCPA.equilibrateRows(workHessFlat, workHessLU, workHessScale, p);
      PhaseSrkCPA.luFactor(workHessLU, workHessPivot, p);
    }
    if (equilibrated) {
      for (int a = 0; a < p; a++) {
        workXV[a] *= workHessScale[a];
      }
    }
    PhaseSrkCPA.luSolve(workHessLU, workHessPivot, p, workXV);

    double dotKsiKlkKsi = 0.0;
    double dotKlkKsiXV = 0.0;
    double fcpa = 0.0;
    double dotXVKlkXV = 0.0;
    double thirdOrder = 0.0;
    for (int a = 0; a < p; a++) {
      double x = workKsi[a];
      double xv = workXV[a];
      double kx = workKlkKsi[a];
      double multM = typeMult[a] * workM[a];

      dotKsiKlkKsi += x * kx;
      dotKlkKsiXV += kx * xv;
      fcpa += multM * (Math.log(x) - 0.5 * x + 0.5);

      double s = 0.0;
      double[] kRow = workKlk[a];
      for (int b = 0; b < p; b++) {
        s += kRow[b] * workXV[b];
      }
      dotXVKlkXV += xv * s;
      thirdOrder += 2.0 * multM / (x * x * x) * xv * xv * xv;
    }

    phase.FCPA = fcpa;
    phase.dFCPAdV = -0.5 * fV * dotKsiKlkKsi;
    phase.dFCPAdVdV = -0.5 * fVV * dotKsiKlkKsi - fV * dotKlkKsiXV;
    phase.dFCPAdVdVdV = -0.5 * fVVV * dotKsiKlkKsi - 3.0 * fVV * dotKlkKsiXV - 3.0 * fV * dotXVKlkXV + thirdOrder;
    return true;
  }

  /**
   * Update {@code delta = deltaNog * gcpa} symmetrically for all individual association sites.
   *
   * @param phase CPA phase
   * @param ns total number of individual association sites
   */
  static void updateDeltaWithG(PhaseSrkCPA phase, int ns) {
    double g = phase.gcpa;
    double[][] delta = phase.delta;
    double[][] deltaNog = phase.deltaNog;
    for (int i = 0; i < ns; i++) {
      double[] dRow = delta[i];
      double[] nogRow = deltaNog[i];
      for (int j = i; j < ns; j++) {
        double val = nogRow[j] * g;
        dRow[j] = val;
        delta[j][i] = val;
      }
    }
  }

  /**
   * Reset all CPA Helmholtz energy and derivative fields to zero when no association sites are active.
   *
   * @param phase CPA phase
   */
  static void zeroCpaDerivatives(PhaseSrkCPA phase) {
    phase.FCPA = 0.0;
    phase.dFCPAdTdV = 0.0;
    phase.dFCPAdTdT = 0.0;
    phase.dFCPAdT = 0.0;
    phase.dFCPAdV = 0.0;
    phase.dFCPAdVdV = 0.0;
    phase.dFCPAdVdVdV = 0.0;
  }

  /**
   * Finalize a converged molar volume root, updating radial distribution derivatives, {@code hcpatot},
   * {@code initCPAMatrix(1)}, and {@code dFdNtemp}.
   *
   * @param phase CPA phase
   * @param pressure pressure in bara
   * @param temperature temperature in K
   * @param bTemp extensive co-volume parameter {@code B}
   * @param zeta converged {@code B / (n * V)}
   * @param xToWrite optional site fractions to expand onto components, or {@code null} if already written
   * @param space site-space mapping used when {@code xToWrite != null}
   * @return finalized molar volume
   * @throws IsNaNException if the finalized molar volume is NaN
   */
  static double finalizeVolume(PhaseSrkCPA phase, double pressure, double temperature, double bTemp, double zeta,
      double[] xToWrite, CpaSiteSpace space) throws IsNaNException {
    double finalMolarVol = bTemp / (phase.numberOfMolesInPhase * zeta);
    phase.setMolarVolume(finalMolarVol);
    phase.Z = pressure * finalMolarVol / (phase.R * temperature);
    if (xToWrite != null && space != null) {
      space.writeSiteFractions(phase, xToWrite);
    }

    phase.gcpa = phase.calc_g();
    phase.gcpav = phase.calc_lngV();
    phase.gcpavv = phase.calc_lngVV();
    phase.gcpavvv = phase.calc_lngVVV();
    phase.hcpatot = phase.calc_hCPA();

    phase.initCPAMatrix(1);
    phase.dFdNtemp = phase.calcdFdNtemp();

    if (Double.isNaN(phase.getMolarVolume())) {
      throw new IsNaNException(phase, "molarVolume", "Molar volume");
    }
    return phase.getMolarVolume();
  }

  /**
   * Ensure mapping arrays can hold at least {@code ns} individual sites.
   *
   * @param ns total number of individual association sites
   */
  private void ensureMapCapacity(int ns) {
    if (siteToType == null || siteToType.length < ns) {
      siteToType = new int[ns];
      typeRepSite = new int[ns];
      typeMult = new int[ns];
      typeCompIdx = new int[ns];
    }
  }

  /**
   * Ensure flat site-fraction read buffer can hold at least {@code ns} individual sites.
   *
   * @param ns total number of individual association sites
   */
  private void ensureFullXBuffer(int ns) {
    if (workXSiteFull == null || workXSiteFull.length < ns) {
      workXSiteFull = new double[ns];
    }
  }

  /**
   * Ensure reduced {@code initCPAMatrix(1)} work arrays are allocated for {@code p} site types.
   *
   * @param p number of unique site types
   */
  private void ensureReducedMatrixWork(int p) {
    if (workP != p) {
      workKlk = new double[p][p];
      workHessFlat = new double[p * p];
      workHessLU = new double[p * p];
      workHessPivot = new int[p];
      workHessScale = new double[p];
      workKsi = new double[p];
      workM = new double[p];
      workKlkKsi = new double[p];
      workXV = new double[p];
      workP = p;
    }
  }
}

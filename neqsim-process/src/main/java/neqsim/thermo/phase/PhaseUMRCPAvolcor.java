/*
 * PhaseUMRCPAvolcor.java
 */

package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentUMRCPAvolcor;

/**
 * PhaseUMRCPAvolcor class.
 *
 * <p>
 * Volume-translated UMR-CPA phase. It keeps the full UMR-CPA solve pipeline (PR physical term with UMR/UNIFAC mixing,
 * Mathias-Copeman alpha and the Wertheim association term) inherited from {@link PhaseUMRCPA} and adds a consistent
 * per-component Peneloux volume translation by delegating the cubic translation primitives and derivative caches to
 * {@link PhaseVolumeTranslatedInterface} and {@link CubicVolumeTranslation}.
 * </p>
 *
 * <p>
 * The translation parameter C (extensive) is introduced into the cubic g- and f-functions and into every
 * volume/temperature/mole derivative used by the solver and property routines. Because {@link PhaseEos#getF()} reads
 * the cached g and f values that are populated from the overridden {@link #calcg()} and {@link #calcf()} during
 * {@code init}, the translation propagates automatically into the residual Helmholtz energy. The temperature
 * derivatives are augmented explicitly with the C-temperature cross terms (FC, FTC, FCC, FCD) and the CPA contribution,
 * so density, fugacity coefficients and density-derived caloric/acoustic properties are all consistent with the
 * translated volume.
 * </p>
 *
 * <p>
 * The translation acts only on the cubic part (Option A): the association term is evaluated on the physical co-volume b
 * and on the (translated) physical molar volume returned by the solver. The per-component translation c equals the
 * inherited UMR-CPA Peneloux shift (PR shift for non-associating compounds, zero for associating compounds until a
 * UMR-CPA Rackett Z is regressed).
 * </p>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class PhaseUMRCPAvolcor extends PhaseUMRCPA implements PhaseVolumeTranslatedInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Extensive volume translation parameter C [m^3]. */
  double loc_C = 0;
  /** Temperature derivative of the extensive translation parameter dC/dT. */
  private double CT;
  /** Extensive volume translation parameter (mixing-rule result). */
  public double C;
  /** Total extensive volume translation parameter. */
  public double Ctot = 0;
  /** Lazily allocated transient cache of mole-number translation derivatives. */
  private transient CubicVolumeTranslation translationCache;

  /**
   * Creates new PhaseUMRCPAvolcor.
   */
  public PhaseUMRCPAvolcor() {
    thermoPropertyModelName = "UMR-CPA-volcorr";
  }

  /**
   * Returns the lazily allocated mole-number derivative cache owned by this phase instance.
   *
   * @return derivative cache for {@code C_i}, {@code C_iT}, and {@code C_ij}
   */
  private CubicVolumeTranslation translationCache() {
    if (translationCache == null) {
      translationCache = new CubicVolumeTranslation();
    }
    return translationCache;
  }

  /** {@inheritDoc} */
  @Override
  public void init(double totalNumberOfMoles, int numberOfComponents, int initType, PhaseType pt, double beta) {
    if (translationCache != null) {
      translationCache.invalidate();
    }
    super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);
    if (initType == 0) {
      // Level zero initializes component amounts but does not call calcB.
      loc_C = calcC(this, temperature, pressure, numberOfComponents);
      CT = calcCT(this, temperature, pressure, numberOfComponents);
    }
  }

  /**
   * Refresh translation after component initialization, before the inherited volume and fugacity calculations.
   *
   * @param phase phase whose co-volume is calculated
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param numberOfComponents number of components
   * @return extensive mixture co-volume
   */
  @Override
  public double calcB(PhaseInterface phase, double temperature, double pressure, int numberOfComponents) {
    loc_C = calcC(this, temperature, pressure, numberOfComponents);
    CT = calcCT(this, temperature, pressure, numberOfComponents);
    return super.calcB(phase, temperature, pressure, numberOfComponents);
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, molesInPhase, compNumber);
    componentArray[compNumber] = new ComponentUMRCPAvolcor(name, moles, molesInPhase, compNumber);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseUMRCPAvolcor clone() {
    PhaseUMRCPAvolcor clonedPhase = null;
    try {
      clonedPhase = (PhaseUMRCPAvolcor) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseUMRCPAvolcor", ex);
    }
    clonedPhase.translationCache = null;
    return clonedPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getC() {
    return loc_C;
  }

  /** {@inheritDoc} */
  @Override
  public double getCT() {
    return CT;
  }

  /** {@inheritDoc} */
  @Override
  public double calcC(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    C = CubicVolumeTranslation.calcC(this, phase, numbcomp, getClass() == PhaseUMRCPAvolcor.class);
    Ctot = C;
    loc_C = C;
    return C;
  }

  /** {@inheritDoc} */
  @Override
  public double calcCT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    return CubicVolumeTranslation.calcCT(this, phase, numbcomp, getClass() == PhaseUMRCPAvolcor.class);
  }

  /** {@inheritDoc} */
  @Override
  public double calcCi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    return translationCache().calcCi(this, compNumb, numbcomp, getClass() == PhaseUMRCPAvolcor.class);
  }

  /** {@inheritDoc} */
  @Override
  public double calcCiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    return translationCache().calcCiT(this, compNumb, numbcomp, getClass() == PhaseUMRCPAvolcor.class);
  }

  /** {@inheritDoc} */
  @Override
  public double calcCij(int compNumb, int compNumbj, PhaseInterface phase, double temperature, double pressure,
      int numbcomp) {
    return translationCache().calcCij(this, compNumb, compNumbj, numbcomp, getClass() == PhaseUMRCPAvolcor.class);
  }

  /** {@inheritDoc} */
  @Override
  public double calcg() {
    return CubicVolumeTranslation.calcG(this, getc());
  }

  /** {@inheritDoc} */
  @Override
  public double calcf() {
    return CubicVolumeTranslation.calcF(this, getc());
  }

  /** {@inheritDoc} */
  @Override
  public double gV() {
    return CubicVolumeTranslation.calcGv(this, getC(), getc());
  }

  /** {@inheritDoc} */
  @Override
  public double gVV() {
    return CubicVolumeTranslation.calcGvv(this, getC());
  }

  /** {@inheritDoc} */
  @Override
  public double gVVV() {
    return CubicVolumeTranslation.calcGvvv(this, getC());
  }

  /** {@inheritDoc} */
  @Override
  public double fv() {
    return CubicVolumeTranslation.calcFv(this, getC());
  }

  /** {@inheritDoc} */
  @Override
  public double fVV() {
    return CubicVolumeTranslation.calcFvv(this, getC());
  }

  /** {@inheritDoc} */
  @Override
  public double fVVV() {
    return CubicVolumeTranslation.calcFvvv(this, getC());
  }

  /** {@inheritDoc} */
  @Override
  public double gb() {
    return CubicVolumeTranslation.calcGb(this, getC());
  }

  /** {@inheritDoc} */
  @Override
  public double fb() {
    return CubicVolumeTranslation.calcFb(this, getC());
  }

  /** {@inheritDoc} */
  @Override
  public double fBV() {
    return CubicVolumeTranslation.calcFbv(this, getC());
  }

  /** {@inheritDoc} */
  @Override
  public double fBB() {
    return CubicVolumeTranslation.calcFbb(this, getC());
  }

  /** {@inheritDoc} */
  @Override
  public double gBV() {
    return CubicVolumeTranslation.calcGbv(this, getC());
  }

  /** {@inheritDoc} */
  @Override
  public double gBB() {
    return CubicVolumeTranslation.calcGbb(this, getC());
  }

  /** {@inheritDoc} */
  @Override
  public double dFdT() {
    return CubicVolumeTranslation.calcDfDt(this) + cpaon * dFCPAdT();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdV() {
    return CubicVolumeTranslation.calcDfDtDv(this) + cpaon * dFCPAdTdV();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdT() {
    return CubicVolumeTranslation.calcDfDtDt(this) + cpaon * dFCPAdTdT();
  }
}

/*
 * PhasePrEosvolcor.java
 *
 * Created on 3. juni 2000, 14:38
 */

package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentPRvolcor;
import neqsim.util.exception.IsNaNException;
import neqsim.util.exception.TooManyIterationsException;

/**
 * Volume-translated Peng-Robinson equation-of-state phase.
 *
 * <p>
 * Applies a consistent per-component Pénéloux volume translation inside the reduced residual Helmholtz energy, sharing
 * its translation primitives, derivative caches, and analytical translated root solver with other translated cubic
 * phases via {@link PhaseVolumeTranslatedInterface} and {@link CubicVolumeTranslation}.
 * </p>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class PhasePrEosvolcor extends PhasePrEos implements PhaseVolumeTranslatedInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Extensive volume translation parameter {@code C}. */
  double loc_C = 0;
  /** Temperature derivative {@code dC/dT} of the extensive translation parameter. */
  private double CT;
  /** Extensive volume translation parameter (mixing-rule result). */
  public double C;
  /** Total extensive volume translation parameter. */
  public double Ctot = 0;
  /** Lazily allocated transient cache of mole-number translation derivatives. */
  private transient CubicVolumeTranslation translationCache;

  /**
   * Creates a new volume-translated Peng-Robinson phase.
   */
  public PhasePrEosvolcor() {
    thermoPropertyModelName = "PR-EoS-volcorr";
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
      // PhaseEos skips calcB at level zero, but component translation inputs are already initialized.
      loc_C = calcC(this, temperature, pressure, numberOfComponents);
      CT = calcCT(this, temperature, pressure, numberOfComponents);
    }
  }

  /**
   * Refresh translation properties after component initialization, before the volume and fugacity calculations in
   * {@link PhaseEos#init(double, int, int, PhaseType, double)} use them.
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

  /**
   * Solve the PR cubic in the untranslated volume, then apply the mixture translation. A translated liquid volume can
   * be smaller than the co-volume B/n, so the standard solver's B/V &lt; 1 bound must not be applied to that volume.
   *
   * @param pressure pressure in bara
   * @param temperature temperature in K
   * @param A molar attraction parameter
   * @param B molar co-volume parameter
   * @param pt requested vapor or liquid root
   * @return translated molar volume in NeqSim internal units
   * @throws IsNaNException if the translated root is non-finite or non-positive
   * @throws TooManyIterationsException if the cubic solver fails
   */
  @Override
  public double molarVolume(double pressure, double temperature, double A, double B, PhaseType pt)
      throws IsNaNException, TooManyIterationsException {
    return CubicVolumeTranslation.calcMolarVolume(this, pressure, temperature, pt, loc_C);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * The liquid test is valid for the root of the cubic, so the translation is removed from the phase volume first.
   * </p>
   */
  @Override
  boolean isSubcriticalLiquidRoot(double volumeOverB) {
    return getClass() == PhasePrEosvolcor.class && isPrLiquidRoot(volumeOverB + loc_C / getB());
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

  /**
   * Returns the second temperature derivative of the pair translation mixing rule.
   *
   * @param compi first component
   * @param compj second component
   * @return second temperature derivative of {@code c_ij} (zero for the linear mixing rule)
   */
  public double getcijTT(ComponentPRvolcor compi, ComponentPRvolcor compj) {
    return 0;
  }

  /** {@inheritDoc} */
  @Override
  public double calcC(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    C = CubicVolumeTranslation.calcC(this, phase, numbcomp, getClass() == PhasePrEosvolcor.class);
    Ctot = C;
    loc_C = C;
    return C;
  }

  /** {@inheritDoc} */
  @Override
  public double calcCT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    return CubicVolumeTranslation.calcCT(this, phase, numbcomp, getClass() == PhasePrEosvolcor.class);
  }

  /** {@inheritDoc} */
  @Override
  public double calcCi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    return translationCache().calcCi(this, compNumb, numbcomp, getClass() == PhasePrEosvolcor.class);
  }

  /** {@inheritDoc} */
  @Override
  public double calcCiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    return translationCache().calcCiT(this, compNumb, numbcomp, getClass() == PhasePrEosvolcor.class);
  }

  /** {@inheritDoc} */
  @Override
  public double calcCij(int compNumb, int compNumbj, PhaseInterface phase, double temperature, double pressure,
      int numbcomp) {
    return translationCache().calcCij(this, compNumb, compNumbj, numbcomp, getClass() == PhasePrEosvolcor.class);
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
    return CubicVolumeTranslation.calcDfDt(this);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdV() {
    return CubicVolumeTranslation.calcDfDtDv(this);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdT() {
    return CubicVolumeTranslation.calcDfDtDt(this);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhasePrEosvolcor clone() {
    PhasePrEosvolcor clonedPhase = null;
    try {
      clonedPhase = (PhasePrEosvolcor) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhasePrEosvolcor", ex);
    }
    clonedPhase.translationCache = null;
    return clonedPhase;
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, molesInPhase, compNumber);
    componentArray[compNumber] = new ComponentPRvolcor(name, moles, molesInPhase, compNumber);
  }
}

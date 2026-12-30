package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentPR;

/**
 * PhasePrEos class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class PhasePrEos extends PhaseEos {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Critical PR volume divided by covolume, about 3.9514, from the stationary inflection of the isotherm. */
  private static final double CRITICAL_VOLUME_OVER_B = 1.0 + Math.cbrt(4.0 + 2.0 * Math.sqrt(2.0))
      + Math.cbrt(4.0 - 2.0 * Math.sqrt(2.0));
  /** Critical value of a(T)/(bRT) at fixed composition, about 5.8774 (0.457236/0.077796). */
  private static final double CRITICAL_ATTRACTION = criticalAttraction(CRITICAL_VOLUME_OVER_B);

  /**
   * Constructor for PhasePrEos.
   */
  public PhasePrEos() {
    thermoPropertyModelName = "PR-EoS";
    uEOS = 2;
    wEOS = -1;
    delta1 = 1.0 + Math.sqrt(2.0);
    delta2 = 1.0 - Math.sqrt(2.0);
  }

  /**
   * Calculate a/(bRT) at the critical point from the zero slope of Pb/(RT) = 1/(x-1) - q/(x^2+2x-1).
   *
   * @param x critical volume divided by covolume
   * @return q with a horizontal isotherm at x
   */
  private static double criticalAttraction(double x) {
    double denominator = x * x + 2.0 * x - 1.0;
    return denominator * denominator / (2.0 * (x + 1.0) * (x - 1.0) * (x - 1.0));
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * The saturated liquid of the equation in Peng and Robinson (1976), <a href="https://doi.org/10.1021/i160057a011">A
   * new two-constant equation of state</a>, passes the generic cutoff v/b = 1.75 near 0.88 Tc, although a liquid exists
   * up to v/b = 3.95 at Tc. Derived models with other pressure terms must decide for themselves.
   * </p>
   */
  @Override
  boolean isSubcriticalLiquidRoot(double volumeOverB) {
    return getClass() == PhasePrEos.class && isPrLiquidRoot(volumeOverB);
  }

  /**
   * Test an untranslated root of the PR equation. For derived classes that only add terms which are zero in the current
   * state.
   *
   * @param volumeOverB untranslated phase volume divided by the phase covolume
   * @return true when the root is identified as a liquid
   */
  final boolean isPrLiquidRoot(double volumeOverB) {
    return isDenseCubicRoot(volumeOverB, CRITICAL_VOLUME_OVER_B, CRITICAL_ATTRACTION);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhasePrEos clone() {
    PhasePrEos clonedPhase = null;
    try {
      clonedPhase = (PhasePrEos) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhasePrEos", ex);
    }

    return clonedPhase;
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, molesInPhase, compNumber);
    componentArray[compNumber] = new ComponentPR(name, moles, molesInPhase, compNumber);
  }
}

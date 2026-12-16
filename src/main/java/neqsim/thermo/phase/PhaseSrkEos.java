/*
 * PhaseSrkEos.java
 *
 * Created on 3. juni 2000, 14:38
 */

package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentSrk;

/**
 * PhaseSrkEos class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class PhaseSrkEos extends PhaseEos {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Critical SRK volume divided by covolume, from the stationary inflection below. */
  private static final double CRITICAL_VOLUME_OVER_B = 1.0 / (Math.cbrt(2.0) - 1.0);
  /** Critical value of a(T)/(bRT) at fixed composition. */
  private static final double CRITICAL_ATTRACTION = CRITICAL_VOLUME_OVER_B * CRITICAL_VOLUME_OVER_B / 3.0;

  /**
   * Constructor for PhaseSrkEos.
   */
  public PhaseSrkEos() {
    // mixRule = mixSelect.getMixingRule(2);
    thermoPropertyModelName = "SRK-EoS";
    uEOS = 1;
    wEOS = 0;
    delta1 = 1;
    delta2 = 0;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * With x = v/b and q = a(T)/(bRT), the equation in Soave (1972),
   * <a href="https://doi.org/10.1016/0009-2509(72)80096-4">Equilibrium constants from a modified Redlich-Kwong equation
   * of state</a>, becomes Pb/(RT) = 1/(x-1) - q/[x(x+1)]. At fixed composition the first two derivatives with respect
   * to x vanish together at xc = 1/(cbrt(2)-1), qc = xc^2/3. For q &gt; qc, the stable dense branch lies below xc, even
   * when both trial types select the same compressed liquid. For pure CO2 this recovers v &lt; RTc/(3Pc) below Tc. For
   * mixtures this identifies the mechanical branch only. Phase stability still requires a flash.
   * </p>
   */
  @Override
  boolean isSubcriticalLiquidRoot(double volumeOverB) {
    // Exclude derived models such as CPA. Use cached A = n^2 a and B = n b without further mixing-rule calls.
    // This branch criterion is qualified for dry VLE. A water-bearing system can have
    // two dense phases with different roles. Retain its existing gas/aqueous root policy.
    return volumeOverB < CRITICAL_VOLUME_OVER_B && getClass() == PhaseSrkEos.class
        && getA() > CRITICAL_ATTRACTION * getB() * numberOfMolesInPhase * R * temperature
        && (!hasComponent("water", false) || getComponent("water").getz() == 0.0);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseSrkEos clone() {
    PhaseSrkEos clonedPhase = null;
    try {
      clonedPhase = (PhaseSrkEos) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseSrkEos", ex);
    }

    return clonedPhase;
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, molesInPhase, compNumber);
    componentArray[compNumber] = new ComponentSrk(name, moles, molesInPhase, compNumber);
  }
}

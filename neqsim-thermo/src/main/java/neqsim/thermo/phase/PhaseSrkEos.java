/*
 * PhaseSrkEos.java
 *
 * Created on 3. juni 2000, 14:38
 */

package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.component.ComponentSrk;
import neqsim.thermo.mixingrule.EosMixingRuleType;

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
    if (!(volumeOverB < CRITICAL_VOLUME_OVER_B) || getClass() != PhaseSrkEos.class) {
      return false;
    }
    double attractionScale = getB() * numberOfMolesInPhase * R * temperature;
    if (!(getA() > CRITICAL_ATTRACTION * attractionScale) && !isDenseMixtureBranch(volumeOverB, attractionScale)) {
      return false;
    }
    // A real water inventory can introduce two distinct dense liquids. An empty component slot cannot.
    return !hasComponent("water", false) || getComponent("water").getz() == 0.0;
  }

  /**
   * Identify the dense side when composition fluctuations destabilize a mixture even though its fixed-composition SRK
   * isotherm is monotone. See Heidemann and Khalil (1980), "The calculation of critical points",
   * <a href="https://doi.org/10.1002/aic.690260510">AIChE J. 26, 769-779</a>, for the fixed-T,V Helmholtz stability
   * matrix. The following single-direction test is a NeqSim adaptation.
   *
   * <p>
   * Consider expansion at fixed composition to the volume where the majority component alone has its pure SRK critical
   * molar density, V* = n_i b_i x_c. A negative diagonal of the Helmholtz matrix there proves an unstable intermediate
   * state. The solved volume must lie on the denser side. A nonnegative diagonal is inconclusive and leaves the default
   * label unchanged. This test only labels the root. The TP stability calculation decides whether the feed actually
   * splits.
   * </p>
   *
   * @param volumeOverB unshifted phase volume divided by total covolume B
   * @param attractionScale n B R T in the units of the extensive attraction parameter A
   * @return true if a majority-component fluctuation identifies the dense branch
   */
  private boolean isDenseMixtureBranch(double volumeOverB, double attractionScale) {
    // Only the classical quadratic attraction and linear covolume have the derivatives used below.
    if (numberOfComponents < 2 || mixingRuleType != EosMixingRuleType.CLASSIC || mixRule.getBmixType() != 0) {
      return false;
    }
    // At most one component can exceed half the mixture. Only that component defines V*.
    for (int i = 0; i < numberOfComponents; i++) {
      ComponentEosInterface component = (ComponentEosInterface) componentArray[i];
      double fraction = component.getx();
      if (fraction > 0.5) {
        return isDenseSideOfInstability(component, fraction, volumeOverB, attractionScale);
      }
    }
    return false;
  }

  /**
   * Test the majority component's Helmholtz curvature at the reference volume V* defined above.
   *
   * @param component majority component in the trial phase
   * @param fraction mole fraction of this component
   * @param volumeOverB solved phase volume divided by total covolume B
   * @param attractionScale n B R T in the units of the extensive attraction parameter A
   * @return true if expansion from the solved volume reaches a negative curvature at V*
   */
  private boolean isDenseSideOfInstability(ComponentEosInterface component, double fraction, double volumeOverB,
      double attractionScale) {
    if (fraction >= 1.0 || temperature >= component.getTC()) {
      return false;
    }
    double relativeCovolume = component.getBi() * numberOfMolesInPhase / getB();
    double referenceVolume = CRITICAL_VOLUME_OVER_B * fraction * relativeCovolume;
    if (!(referenceVolume > volumeOverB)) {
      return false;
    }
    // At constant V*, differentiate sum(n_j ln n_j) - n ln(V* - B) - A ln(1+B/V*)/(BRT) twice in n_i.
    // Here B_i=b_i, B_ii=0 and A_ii=2a_i(T). ComponentEos.Finit already supplied B_i and A_i.
    // Scaling the diagonal by n gives a dimensionless, flow-independent curvature.
    double packing = relativeCovolume / (referenceVolume - 1.0);
    double logTerm = Math.log1p(1.0 / referenceVolume);
    double inverse = 1.0 / (1.0 + referenceVolume);
    double difference = logTerm - inverse;
    double pureAttraction = component.getaT() * numberOfMolesInPhase * numberOfMolesInPhase / attractionScale;
    double gradient = component.getAi() * numberOfMolesInPhase / attractionScale;
    double curvature = 1.0 / fraction + packing * (2.0 + packing) - 2.0 * logTerm * pureAttraction
        + 2.0 * difference * relativeCovolume * gradient
        - (2.0 * difference - inverse * inverse) * relativeCovolume * relativeCovolume * getA() / attractionScale;
    return curvature < 0.0;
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

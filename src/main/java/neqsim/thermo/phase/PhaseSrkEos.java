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
   * For subcritical pure CO2, the generic volume-to-covolume cutoff can label the dense SRK root as gas. Classify the
   * solved root using the unshifted SRK critical volume (Zc = 1/3). Keep the existing classification for mixtures,
   * other components and models derived from this class.
   * </p>
   */
  @Override
  public void init(double totalNumberOfMoles, int numberOfComponents, int initType, PhaseType pt, double beta) {
    super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);
    if (initType > 0 && numberOfComponents == 1 && getClass() == PhaseSrkEos.class && getType() == PhaseType.GAS
        && "CO2".equals(componentArray[0].getName())) {
      double tc = componentArray[0].getTC();
      if (temperature < tc && molarVolume > 0.0 && molarVolume < R * tc / (3.0 * componentArray[0].getPC())) {
        setType(PhaseType.OIL);
      }
    }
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

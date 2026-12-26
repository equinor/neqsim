package neqsim.thermo.component;

import neqsim.thermo.component.attractiveeosterm.AttractiveTermSrk;

/**
 * Component for SRK with the Peneloux volume correction.
 *
 * <p>
 * The correction only shifts the volume that is used for density. It is not part of the covolume, so vapor pressures
 * and phase compositions are the same as with SRK.
 * </p>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class ComponentSrkPeneloux extends ComponentSrk {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for ComponentSrkPeneloux.
   *
   * @param name Name of component.
   * @param moles Total number of moles of component.
   * @param molesInPhase Number of moles in phase.
   * @param compIndex Index number of component in phase object component array.
   */
  public ComponentSrkPeneloux(String name, double moles, double molesInPhase, int compIndex) {
    super(name, moles, molesInPhase, compIndex);

    a = 1.0 / (9.0 * (Math.pow(2.0, 1.0 / 3.0) - 1.0)) * R * R * criticalTemperature * criticalTemperature
        / criticalPressure;
    b = (Math.pow(2.0, 1.0 / 3.0) - 1.0) / 3.0 * R * criticalTemperature / criticalPressure;
    // double volCorr = getVolumeCorrection() / 1.0e5 * 0.0;
    // b -= volCorr;
    delta1 = 1.0;
    delta2 = 0.0;
    // System.out.println("a " + a);
    // attractiveParameter = new AttractiveTermSchwartzentruber(this);
    setAttractiveParameter(new AttractiveTermSrk(this));

    double[] surfTensInfluenceParamtemp = {-0.7708158524, 0.4990571549, 0.8645478315, -0.3509810630, -0.1611763157};
    this.surfTensInfluenceParam = surfTensInfluenceParamtemp;
  }

  /**
   * Constructor for ComponentSrkPeneloux.
   *
   * @param number a int. Not used.
   * @param TC Critical temperature [K]
   * @param PC Critical pressure [bara]
   * @param M Molar mass
   * @param a Acentric factor
   * @param moles Total number of moles of component.
   */
  public ComponentSrkPeneloux(int number, double TC, double PC, double M, double a, double moles) {
    super(number, TC, PC, M, a, moles);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public ComponentSrkPeneloux clone() {
    ComponentSrkPeneloux clonedComponent = null;
    try {
      clonedComponent = (ComponentSrkPeneloux) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of ComponentSrkPeneloux", ex);
    }

    return clonedComponent;
  }
}

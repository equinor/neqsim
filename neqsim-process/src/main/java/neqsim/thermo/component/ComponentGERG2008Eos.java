package neqsim.thermo.component;

import neqsim.thermo.phase.PhaseGERG2008Eos;
import neqsim.thermo.phase.PhaseInterface;

/**
 * ComponentGERG2008 class.
 *
 * @author victorigi
 * @version $Id: $Id
 */
public class ComponentGERG2008Eos extends ComponentEos {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for ComponentGERG2008.
   *
   * @param name Name of component.
   * @param moles Total number of moles of component.
   * @param molesInPhase Number of moles in phase.
   * @param compIndex Index number of component in phase object component array.
   */
  public ComponentGERG2008Eos(String name, double moles, double molesInPhase, int compIndex) {
    super(name, moles, molesInPhase, compIndex);
  }

  /**
   * Constructor for ComponentGERG2008.
   *
   * @param number a int. Not used.
   * @param TC Critical temperature [K]
   * @param PC Critical pressure [bara]
   * @param M Molar mass
   * @param a Acentric factor
   * @param moles Total number of moles of component.
   */
  public ComponentGERG2008Eos(int number, double TC, double PC, double M, double a, double moles) {
    super(number, TC, PC, M, a, moles);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public ComponentGERG2008Eos clone() {
    ComponentGERG2008Eos clonedComponent = null;
    try {
      clonedComponent = (ComponentGERG2008Eos) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of ComponentGERG2008Eos", ex);
    }

    return clonedComponent;
  }

  /** {@inheritDoc} */
  @Override
  public double getVolumeCorrection() {
    if (hasVolumeCorrection()) {
      return super.getVolumeCorrection();
    }
    return 0.0;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * A multi-fluid Helmholtz model has no cubic attraction and covolume parameters. The partial molar volume is set with
   * the fugacity coefficient, from the derivatives of the phase state.
   * </p>
   */
  @Override
  public void Finit(PhaseInterface phase, double T, double p, double totalNumberOfMoles, double beta,
      int numberOfComponents, int initType) {
  }

  /** {@inheritDoc} */
  @Override
  public double calca() {
    return 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public double calcb() {
    return 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public double alpha(double temperature) {
    return 1;
  }

  /** {@inheritDoc} */
  @Override
  public double diffaT(double temperature) {
    return 1;
  }

  /** {@inheritDoc} */
  @Override
  public double diffdiffaT(double temperature) {
    return 1;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    PhaseGERG2008Eos ph = (PhaseGERG2008Eos) phase;
    return ph.getResidualChemicalPotential(getComponentNumber());
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdN(int i, PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhaseGERG2008Eos) phase).getResidualChemicalPotentialdN(getComponentNumber(), i);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhaseGERG2008Eos) phase).getResidualChemicalPotentialdV(getComponentNumber());
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhaseGERG2008Eos) phase).getResidualChemicalPotentialdT(getComponentNumber());
  }

  /** {@inheritDoc} */
  @Override
  public double fugcoef(PhaseInterface phase) {
    PhaseGERG2008Eos ph = (PhaseGERG2008Eos) phase;
    fugacityCoefficient = Math.exp(ph.getLogFugacityCoefficient(getComponentNumber()));
    voli = ph.getPartialMolarVolume(getComponentNumber());
    return fugacityCoefficient;
  }

  /** {@inheritDoc} */
  @Override
  public double logfugcoefdT(PhaseInterface phase) {
    // The model has its own gas constant; the phase supplies the derivative in a form free of it.
    dfugdt = ((PhaseGERG2008Eos) phase).getLogFugacityCoefficientdT(getComponentNumber());
    return dfugdt;
  }
}

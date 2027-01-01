package neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops;

import neqsim.thermo.system.SystemInterface;

/**
 * Refines the traced cricondentherm using the local phase-envelope tangent.
 *
 * @author asmund
 * @version 1.0
 */
public class CricondenThermFlash extends PTphaseEnvelope {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Thermodynamic system whose cricondentherm is refined. */
  private SystemInterface system;

  /** Vapor phase fraction used by the refinement. */
  private double betaVal;

  /**
   * Constructor for CricondenThermFlash.
   *
   * @param system the thermodynamic system
   * @param name name identifier
   * @param phaseFraction vapor phase fraction (typically 1 - 1e-10 for dew point)
   * @param cricondenTherm array of length 3: [T_K, P_bar, ...] initial estimate and output
   * @param cricondenThermX tracer phase-one mole fractions at the cricondentherm estimate
   * @param cricondenThermY tracer phase-zero mole fractions at the cricondentherm estimate
   */
  public CricondenThermFlash(SystemInterface system, String name, double phaseFraction, double[] cricondenTherm,
      double[] cricondenThermX, double[] cricondenThermY) {
    this.system = system;
    this.cricondenTherm = cricondenTherm;
    this.cricondenThermX = cricondenThermX;
    this.cricondenThermY = cricondenThermY;
    this.betaVal = phaseFraction;
    bubblePointFirst = false;
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    EnvelopeExtremum.refine(system, betaVal, cricondenTherm, cricondenThermX, cricondenThermY, false);
  }
}

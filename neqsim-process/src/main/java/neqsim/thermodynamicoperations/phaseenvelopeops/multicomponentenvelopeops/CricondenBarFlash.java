package neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops;

import neqsim.thermo.system.SystemInterface;

/**
 * Refines the traced cricondenbar using the local phase-envelope tangent.
 *
 * @author asmund
 * @version 1.0
 */
public class CricondenBarFlash extends PTphaseEnvelope {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Thermodynamic system whose cricondenbar is refined. */
  private SystemInterface system;

  /** Vapor phase fraction used by the refinement. */
  private double betaVal;

  /**
   * Constructor for CricondenBarFlash.
   *
   * @param system the thermodynamic system
   * @param name name identifier
   * @param phaseFraction vapor phase fraction (typically 1 - 1e-10 for dew point)
   * @param cricondenBar array of length 3: [T_K, P_bar, ...] initial estimate and output
   * @param cricondenBarX tracer phase-one mole fractions at the cricondenbar estimate
   * @param cricondenBarY tracer phase-zero mole fractions at the cricondenbar estimate
   */
  public CricondenBarFlash(SystemInterface system, String name, double phaseFraction, double[] cricondenBar,
      double[] cricondenBarX, double[] cricondenBarY) {
    this.system = system;
    this.cricondenBar = cricondenBar;
    this.cricondenBarX = cricondenBarX;
    this.cricondenBarY = cricondenBarY;
    this.betaVal = phaseFraction;
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    EnvelopeExtremum.refine(system, betaVal, cricondenBar, cricondenBarX, cricondenBarY, true);
  }
}

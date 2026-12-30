package neqsim.thermo.system;

import neqsim.thermo.phase.PhaseCSPsrkEos;
import neqsim.thermo.phase.PhaseHydrate;
import neqsim.thermo.phase.PhasePureComponentSolid;

/**
 * This class defines a thermodynamic system using the CSP SRK equation of state.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class SystemCSPsrkEos extends SystemSrkEos {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for SystemCSPsrkEos.
   */
  public SystemCSPsrkEos() {
    this(298.15, 1.0, false);
  }

  /**
   * Constructor for SystemCSPsrkEos.
   *
   * @param T The temperature in unit Kelvin
   * @param P The pressure in unit bara (absolute pressure)
   */
  public SystemCSPsrkEos(double T, double P) {
    this(T, P, false);
  }

  /**
   * Constructor for SystemCSPsrkEos.
   *
   * @param T The temperature in unit Kelvin
   * @param P The pressure in unit bara (absolute pressure)
   * @param checkForSolids Set true to do solid phase check and calculations
   */
  public SystemCSPsrkEos(double T, double P, boolean checkForSolids) {
    super(T, P, checkForSolids);
    modelName = "CSPsrk-EOS";
    attractiveTermNumber = 0;

    // Recreates phases created in super constructor SystemSrkEos
    for (int i = 0; i < numberOfPhases; i++) {
      phaseArray[i] = new PhaseCSPsrkEos();
      phaseArray[i].setTemperature(T);
      phaseArray[i].setPressure(P);
    }

    if (solidPhaseCheck) {
      setNumberOfPhases(5);
      phaseArray[numberOfPhases - 1] = new PhasePureComponentSolid();
      phaseArray[numberOfPhases - 1].setTemperature(T);
      phaseArray[numberOfPhases - 1].setPressure(P);
      phaseArray[numberOfPhases - 1].setRefPhase(phaseArray[1].getRefPhase());
    }

    if (hydrateCheck) {
      phaseArray[numberOfPhases - 1] = new PhaseHydrate();
      phaseArray[numberOfPhases - 1].setTemperature(T);
      phaseArray[numberOfPhases - 1].setPressure(P);
      phaseArray[numberOfPhases - 1].setRefPhase(phaseArray[1].getRefPhase());
    }
  }

  /** {@inheritDoc} */
  @Override
  public void initAnalytic(int type) {
    if (type == 0 && getMaxNumberOfPhases() == 1) {
      // Only the configured phase has a composition from which to map a methane reference.
      setNumberOfPhases(1);
      initAnalytic(0, 0);
      return;
    }
    super.initAnalytic(type);
  }

  /** {@inheritDoc} */
  @Override
  public SystemCSPsrkEos clone() {
    SystemCSPsrkEos clonedSystem = null;
    try {
      clonedSystem = (SystemCSPsrkEos) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
    }

    return clonedSystem;
  }
}

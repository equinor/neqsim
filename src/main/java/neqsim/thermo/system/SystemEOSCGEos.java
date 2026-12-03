package neqsim.thermo.system;

import neqsim.thermo.phase.PhaseEOSCGEos;
import neqsim.thermo.phase.PhaseGERG2008Eos;
import neqsim.thermo.phase.PhaseHydrate;
import neqsim.thermo.phase.PhasePureComponentSolid;
import neqsim.thermo.phase.PhaseType;

/** Thermodynamic system using the EOS-CG equation of state. */
public class SystemEOSCGEos extends SystemEos {
  /** Serialization version. */
  private static final long serialVersionUID = 1000;

  /** Constructs an EOS-CG system at 298.15 K and 1 bara. */
  public SystemEOSCGEos() {
    this(298.15, 1.0, false);
  }

  /**
   * Constructs an EOS-CG system without a solid phase.
   *
   * @param T temperature in K
   * @param P pressure in bara
   */
  public SystemEOSCGEos(double T, double P) {
    this(T, P, false);
  }

  /**
   * Constructs an EOS-CG system.
   *
   * @param T temperature in K
   * @param P pressure in bara
   * @param checkForSolids whether to enable the solid-phase check
   */
  public SystemEOSCGEos(double T, double P, boolean checkForSolids) {
    super(T, P, checkForSolids);
    modelName = "EOS-CG";

    for (int i = 0; i < numberOfPhases; i++) {
      phaseArray[i] = new PhaseEOSCGEos();
      phaseArray[i].setTemperature(T);
      phaseArray[i].setPressure(P);
    }
    phaseArray[0].setType(PhaseType.GAS);
    if (numberOfPhases > 1) {
      phaseArray[1].setType(PhaseType.LIQUID);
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
    this.useVolumeCorrection(false);
    commonInitialization();
  }

  /** {@inheritDoc} */
  @Override
  public SystemEOSCGEos clone() {
    return (SystemEOSCGEos) super.clone();
  }

  /** Marks fugacity derivatives as not implemented analytically. */
  public void commonInitialization() {
    setImplementedCompositionDeriativesofFugacity(false);
    setImplementedPressureDeriativesofFugacity(false);
    setImplementedTemperatureDeriativesofFugacity(false);
  }

  /** {@inheritDoc} */
  @Override
  public void init(int initType) {
    if (requiresNumericPhaseEnvelopeDerivatives(initType)) {
      initNumeric(initType);
    } else {
      super.init(initType);
    }
  }

  /**
   * Determines whether numerical fugacity derivatives are needed during phase-envelope tracing.
   *
   * @param initType requested thermodynamic initialization level
   * @return true when the active phase-envelope tracer requires numerical derivatives
   */
  private boolean requiresNumericPhaseEnvelopeDerivatives(int initType) {
    return initType >= 2 && getPhase(0) instanceof PhaseGERG2008Eos
        && ((PhaseGERG2008Eos) getPhase(0)).isPhaseEnvelopeCalculation();
  }
}

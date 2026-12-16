package neqsim.thermo.system;

import neqsim.thermo.phase.PhaseEOSCGEos;
import neqsim.thermo.phase.PhaseHydrate;
import neqsim.thermo.phase.PhasePureComponentSolid;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.util.gerg.ReferenceFluidMapping;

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
    setDirectTpdStabilitySeedSupported(getClass() == SystemEOSCGEos.class);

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
  protected void validateNewDatabaseComponent(String name) {
    super.validateNewDatabaseComponent(name);
    ReferenceFluidMapping.checkEosCgComponent(name);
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

}

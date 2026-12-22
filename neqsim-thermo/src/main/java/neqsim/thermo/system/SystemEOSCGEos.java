package neqsim.thermo.system;

import neqsim.thermo.phase.PhaseEOSCGEos;
import neqsim.thermo.phase.PhaseHydrate;
import neqsim.thermo.phase.PhaseInterface;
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

  /**
   * Seed pure CO2 coexistence with the Span and Wagner (1996, doi:10.1063/1.555991) vapor-pressure ancillary, then
   * enforce equality of the EOS-CG fugacities on two stable density roots.
   *
   * @param fixedTemperature true for a pressure calculation at fixed temperature
   * @return true for pure CO2 pressure calculations, false to delegate other specifications
   * @throws neqsim.util.exception.IsNaNException outside the fluid saturation range or if coexistence is unresolved
   */
  @Override
  public boolean tryDirectBubblePoint(boolean fixedTemperature) throws neqsim.util.exception.IsNaNException {
    if (!fixedTemperature || getNumberOfComponents() != 1 || !"CO2".equals(getComponent(0).getComponentName())) {
      return false;
    }
    double temperature = getTemperature();
    if (!(temperature >= 216.592 && temperature < 304.1282)) {
      throw new neqsim.util.exception.IsNaNException(this, "tryDirectBubblePoint",
          "CO2 requires 216.592 K <= T < 304.1282 K");
    }
    double pressureGuess = neqsim.thermo.util.spanwagner.NeqSimSpanWagner.getSaturationPressure(temperature) / 1.0e5;
    setPressure(pressureGuess);
    init(0);
    setBeta(1.0e-10);
    PhaseInterface vapor = getPhase(0);
    PhaseInterface liquid = getPhase(1);
    vapor.getComponent(0).setK(1.0);
    liquid.getComponent(0).setK(1.0);
    for (int iteration = 0; iteration < 8; iteration++) {
      setPressure(pressureGuess);
      init(1);
      double gap = vapor.getZ() - liquid.getZ();
      // Either density request may fall back to the other root. Coincident roots cannot establish saturation.
      if (!(gap > 1.0e-8 && liquid.getZ() > 0.0 && vapor.getdPdVTn() < 0.0 && liquid.getdPdVTn() < 0.0)) {
        break;
      }
      // At fixed T, d(mu)/dP = V gives d ln(phiL/phiV)/d ln(P) = ZL - ZV.
      double correction = (liquid.getComponent(0).getLogFugacityCoefficient()
          - vapor.getComponent(0).getLogFugacityCoefficient()) / gap;
      // This is a local refinement of the ancillary. Reject steps beyond 1% in log pressure.
      if (!Double.isFinite(correction) || Math.abs(correction) > 0.01) {
        break;
      }
      if (Math.abs(correction) <= 1e-9) {
        return true;
      }
      pressureGuess *= Math.exp(correction);
    }
    throw new neqsim.util.exception.IsNaNException(this, "tryDirectBubblePoint",
        "Could not resolve two EOS-CG CO2 saturation roots");
  }

  /** Marks fugacity derivatives as not implemented analytically. */
  public void commonInitialization() {
    setImplementedCompositionDeriativesofFugacity(false);
    setImplementedPressureDeriativesofFugacity(false);
    setImplementedTemperatureDeriativesofFugacity(false);
  }

}

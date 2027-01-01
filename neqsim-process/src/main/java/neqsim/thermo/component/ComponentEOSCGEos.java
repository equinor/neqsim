package neqsim.thermo.component;

/** Component implementation for EOS-CG mirroring the GERG-2008 component behaviour. */
public class ComponentEOSCGEos extends ComponentGERG2008Eos {
  /** Serialization version. */
  private static final long serialVersionUID = 1000;

  /**
   * Creates an EOS-CG component from its name and phase composition.
   *
   * @param name component name
   * @param moles total component amount
   * @param molesInPhase component amount in the phase
   * @param compIndex component index in the phase
   */
  public ComponentEOSCGEos(String name, double moles, double molesInPhase, int compIndex) {
    super(name, moles, molesInPhase, compIndex);
  }

  /**
   * Creates an EOS-CG component from its pure-component properties.
   *
   * @param number component number
   * @param TC critical temperature
   * @param PC critical pressure
   * @param M molar mass
   * @param a EOS attraction parameter
   * @param moles total component amount
   */
  public ComponentEOSCGEos(int number, double TC, double PC, double M, double a, double moles) {
    super(number, TC, PC, M, a, moles);
  }

  @Override
  public ComponentEOSCGEos clone() {
    return (ComponentEOSCGEos) super.clone();
  }
}

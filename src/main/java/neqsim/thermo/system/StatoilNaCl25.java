package neqsim.thermo.system;

import neqsim.thermo.component.ComponentElectrolyteCPAstatoil;
import neqsim.thermo.phase.PhaseElectrolyteCPAstatoil;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;

/**
 * Opt-in single aqueous root for sodium chloride at 298.15 K and 1 bar.
 * Not a flash, caloric model or general electrolyte mixing rule.
 */
public final class StatoilNaCl25 extends SystemElectrolyteCPAstatoil {
  private static final long serialVersionUID = 1L;
  private static final double MW = 0.018015;
  private static final double B2 = 0.03372568149032851;
  private static final double B3 = -0.006356961973476782;

  private StatoilNaCl25() {
    super(298.15, 1.0);
    for (int i = 0; i < numberOfPhases; i++) {
      phaseArray[i] = new Brine();
      phaseArray[i].setTemperature(298.15);
      phaseArray[i].setPressure(1.0);
    }
  }

  /**
   * Calculate a fresh aqueous phase. Treat the returned phase as read-only.
   *
   * @param molality mol salt per kg water, zero through six; below 0.001 for reference states only
   * @return initialized aqueous phase in water, sodium, chloride order (pure water at zero)
   */
  public static PhaseElectrolyteCPAstatoil aqueous(double molality) {
    if (!(molality >= 0 && molality <= 6)) {
      throw new IllegalArgumentException("Expected 0 to 6 mol/kg");
    }
    StatoilNaCl25 system = new StatoilNaCl25();
    system.addComponent("water", 1 / MW);
    if (molality > 0) {
      system.addComponent("Na+", molality);
      system.addComponent("Cl-", molality);
    }
    system.setMixingRule(10);
    system.init(0);
    system.setNumberOfPhases(1);
    system.setPhaseType(0, PhaseType.AQUEOUS);
    system.init(1);
    Brine phase = (Brine) system.getPhase(0);
    if (phase.getType() != PhaseType.AQUEOUS || !(phase.getMolarVolume() > 1 && phase.getMolarVolume() < 3)) {
      throw new IllegalStateException("Expected a liquid water root");
    }
    return phase;
  }

  private static final class Brine extends PhaseElectrolyteCPAstatoil {
    private static final long serialVersionUID = 1L;

    @Override
    public void addComponent(String name, double total, double local, int index) {
      super.addComponent(name, total, local, index);
      componentArray[index] = new Species(name, total, local, index);
    }

    @Override
    public double getF() {
      double m = concentration(this);
      return super.getF() + 2 * waterKg(this) * m * m * (B2 + B3 * m);
    }
  }

  private static double waterKg(PhaseInterface phase) {
    return MW * phase.getComponent(0).getNumberOfMolesInPhase();
  }

  private static double concentration(PhaseInterface phase) {
    if (phase.getNumberOfComponents() == 1) {
      return 0;
    }
    // Symmetric continuation away from neutrality for the composition Hessian.
    return (phase.getComponent(1).getNumberOfMolesInPhase()
        + phase.getComponent(2).getNumberOfMolesInPhase()) / (2 * waterKg(phase));
  }

  private static final class Species extends ComponentElectrolyteCPAstatoil {
    private static final long serialVersionUID = 1L;

    Species(String name, double total, double local, int index) {
      super(name, total, local, index);
    }

    @Override
    public double dFdN(PhaseInterface phase, int count, double t, double p) {
      double m = concentration(phase);
      double increment = getComponentNumber() == 0 ? -2 * MW * m * m * (B2 + 2 * B3 * m)
          : m * (2 * B2 + 3 * B3 * m);
      return super.dFdN(phase, count, t, p) + increment;
    }

    @Override
    public double dFdNdN(int j, PhaseInterface phase, int count, double t, double p) {
      double m = concentration(phase);
      double left = getComponentNumber() == 0 ? -MW * m : 0.5;
      double right = j == 0 ? -MW * m : 0.5;
      return super.dFdNdN(j, phase, count, t, p) + (4 * B2 + 12 * B3 * m) * left * right / waterKg(phase);
    }
  }
}

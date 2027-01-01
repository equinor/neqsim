package neqsim.process.equipment.separator;

import java.io.Serializable;
import neqsim.thermo.phase.PhaseInterface;

/**
 * Sum of the gas that left a separator through its inlet since the start of a dynamic run.
 *
 * <p>
 * The separator gives gas of its own composition. The source can store the same mass with another composition, because
 * a {@link neqsim.process.equipment.pipeline.TwoFluidPipe} with severe slugging keeps the phase compositions of its
 * feed. The total mass is then exact, and the difference per component is kept here so that a component balance over
 * both units can be closed. The object does not change after it is made.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class ReturnGasLedger implements Serializable {
  private static final long serialVersionUID = 1L;

  private final double massKg;
  private final double[] takenKg;
  private final double[] storedKg;

  /**
   * Creates an empty ledger.
   *
   * @param numberOfComponents number of components in the separator
   */
  ReturnGasLedger(int numberOfComponents) {
    this(0.0, new double[numberOfComponents], new double[numberOfComponents]);
  }

  /**
   * Creates a ledger from its sums.
   *
   * @param massKg total mass in kg
   * @param takenKg mass of each component taken from the separator in kg
   * @param storedKg mass of each component that the source stored in kg
   */
  private ReturnGasLedger(double massKg, double[] takenKg, double[] storedKg) {
    this.massKg = massKg;
    this.takenKg = takenKg;
    this.storedKg = storedKg;
  }

  /**
   * Adds the gas of one time step.
   *
   * @param gas gas phase of the separator at the start of the step
   * @param stepMassKg mass of gas that went back in the step in kg
   * @param source equipment that took the gas
   * @return new ledger with the step included
   */
  ReturnGasLedger plus(PhaseInterface gas, double stepMassKg, ReturnGasSource source) {
    double[] taken = takenKg.clone();
    double[] stored = storedKg.clone();
    for (int i = 0; i < taken.length; i++) {
      double massFraction = gas.getComponent(i).getx() * gas.getComponent(i).getMolarMass() / gas.getMolarMass();
      taken[i] += stepMassKg * massFraction;
      stored[i] += stepMassKg * source.getReturnGasMassFraction(gas.getComponent(i).getComponentName());
    }
    return new ReturnGasLedger(massKg + stepMassKg, taken, stored);
  }

  /**
   * Gets the total mass of gas that went back.
   *
   * @return mass in kg
   */
  public double getMassKg() {
    return massKg;
  }

  /**
   * Gets the mass of each component taken from the separator.
   *
   * @return masses in kg, in the component order of the separator
   */
  public double[] getComponentMassKg() {
    return takenKg.clone();
  }

  /**
   * Gets the mass taken from the separator minus the mass stored by the source, for each component. A component balance
   * over both units is wrong by this amount. The values add up to zero when the source has no other components.
   *
   * @return differences in kg, in the component order of the separator
   */
  public double[] getCompositionDifferenceKg() {
    double[] difference = takenKg.clone();
    for (int i = 0; i < difference.length; i++) {
      difference[i] -= storedKg[i];
    }
    return difference;
  }
}

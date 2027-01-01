package neqsim.thermo.util.amines;

import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.util.amines.AmineSystem.AmineType;

/**
 * Experimental CPA-MM liquid activities for the molal amine reactions. Water uses the pure liquid reference. All
 * solutes, including neutral amine, use infinite dilution in water.
 *
 * @author NeqSim
 * @version 1.0
 */
final class CpaAmineActivities implements AmineActivities {
  private final SystemElectrolyteCPAMM fluid;
  private final double[] reference;
  private final double[] composition;
  private final double[] amounts = new double[8];
  private final double[] gamma = new double[8];
  private double strength;

  /**
   * Evaluates the dilute reference once at the requested state.
   * 
   * @param type MEA or MDEA
   * @param temperature kelvin
   * @param pressure bara
   * @param size number of active solutes
   */
  CpaAmineActivities(AmineType type, double temperature, double pressure, int size) {
    fluid = new SystemElectrolyteCPAMM(temperature, pressure);
    String[] names = {"H+", "OH-", type.name(), type.name() + "+", "CO2", "HCO3-", "CO3--", "MEACOO-"};
    reference = new double[size + 1];
    composition = new double[size + 1];
    fluid.addComponent("water", 1.0);
    for (int i = 0; i < size; i++) {
      fluid.addComponent(names[i], 1.0e-14);
    }
    // COMP gives MEACOO- four sites but scheme zero. Treat this ion as nonassociating only in this trial.
    if (size > PitzerAmineActivities.CARBAMATE
        && "0".equals(fluid.getPhase(0).getComponent("MEACOO-").getAssociationScheme())) {
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        fluid.getPhase(phase).getComponent("MEACOO-").setAssociationSites(0, "0");
      }
    }
    fluid.setMixingRule(10);
    fluid.setForceSinglePhase(PhaseType.AQUEOUS);
    fluid.init(0);
    fluid.init(1);
    for (int i = 0; i <= size; i++) {
      reference[i] = fluid.getPhase(0).getComponent(i).getLogFugacityCoefficient();
    }
  }

  /** {@inheritDoc} */
  @Override
  public double evaluate(double[] logMolality) {
    double total = 1.0 / PitzerAmineActivities.WATER_KG_PER_MOL;
    composition[0] = total;
    strength = 0.0;
    for (int i = 0; i < logMolality.length; i++) {
      amounts[i] = Math.exp(logMolality[i]);
      composition[i + 1] = amounts[i];
      total += amounts[i];
      double charge = fluid.getPhase(0).getComponent(i + 1).getIonicCharge();
      strength += 0.5 * amounts[i] * charge * charge;
    }
    for (int i = 0; i < composition.length; i++) {
      composition[i] /= total;
    }
    double logWater = Math.log(composition[0]);
    fluid.setMolarComposition(composition);
    fluid.init(1);
    for (int i = 1; i < composition.length; i++) {
      gamma[i - 1] = logWater + fluid.getPhase(0).getComponent(i).getLogFugacityCoefficient() - reference[i];
    }
    return logWater + fluid.getPhase(0).getComponent(0).getLogFugacityCoefficient() - reference[0];
  }

  /** {@inheritDoc} */
  @Override
  public double molality(int species) {
    return amounts[species];
  }

  /** {@inheritDoc} */
  @Override
  public double logGamma(int species) {
    return gamma[species];
  }

  /** {@inheritDoc} */
  @Override
  public double ionicStrength() {
    return strength;
  }
}

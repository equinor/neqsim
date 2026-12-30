package neqsim.thermodynamicoperations.flashops;

import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * Finds how much of one component of a mixture freezes out at a given temperature and pressure.
 *
 * <p>
 * Take an amount of the component out of the mixture as solid and flash the rest as a fluid. The fugacity of the
 * component in that fluid falls when more is taken out, because a stable fluid has a chemical potential that never
 * decreases with the amount of the component. So only one amount gives the same fugacity in fluid and solid, and that
 * amount is the answer. The search keeps an interval around it and always narrows it.
 * </p>
 *
 * <p>
 * The ordinary flash decides the number of fluid phases for each trial amount, and the material balance is closed by
 * construction. The method needs about ten fluid flashes. {@link SolidFlash1} therefore first uses its faster method,
 * and {@link #confirms} checks that answer with one fluid flash. The search runs only when the answer does not hold the
 * feed, does not have equal fugacities, or has lost a fluid phase.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class PureSolidPrecipitation {
  /** Largest accepted error of the material balance and of ln(fugacity) before the answer is replaced. */
  private static final double ACCEPTED_ERROR = 1.0e-6;
  /** Difference in ln(fugacity) at which the search stops. */
  private static final double FUGACITY_TOLERANCE = 1.0e-9;
  /**
   * Largest difference in ln(fugacity) of a final answer. It is only used when the interval has closed. The amount of
   * solid is then known, and what is left is the noise of the fluid flash.
   */
  private static final double LARGEST_FINAL_ERROR = 1.0e-3;
  /** Relative width of the interval at which the search stops. */
  private static final double INTERVAL_TOLERANCE = 1.0e-13;
  private static final int MAXIMUM_ITERATIONS = 100;
  /** Mole fraction below which a component does not count in the comparison of fugacities. */
  private static final double TRACE = 1.0e-12;

  private final SystemInterface system;
  private final int component;
  private final double[] feed;
  /** Fluid without the solid, flashed at each trial. */
  private final SystemInterface fluid;
  private final double solidFugacityCoefficient;

  /**
   * Prepare the calculation for one component.
   *
   * @param system fluid with a solid phase in storage slot 3, at the temperature and pressure of interest
   * @param component index of the component that freezes
   */
  private PureSolidPrecipitation(SystemInterface system, int component) {
    this.system = system;
    this.component = component;
    int count = system.getNumberOfComponents();
    this.feed = new double[count];
    PhaseInterface solid = system.getPhases()[3];
    for (int i = 0; i < count; i++) {
      feed[i] = system.getPhase(0).getComponent(i).getz();
      solid.getComponent(i).setx(i == component ? 1.0 : 1.0e-50);
    }
    this.solidFugacityCoefficient = solid.getComponent(component).fugcoef(solid);
    this.fluid = system.clone();
    this.fluid.setSolidPhaseCheck(false);
  }

  /**
   * Tells whether the method can be used. A pure component has no fluid left to carry it, and the composition of a
   * fluid with ions or reactions cannot be changed for one component alone.
   *
   * @param system fluid to check
   * @return true for a neutral mixture without reactions
   */
  static boolean supports(SystemInterface system) {
    return system.getNumberOfComponents() > 1 && !system.isChemicalSystem() && !system.hasIons();
  }

  /**
   * Tells whether a result with one solid holds the feed and has the same fugacities in all phases.
   *
   * @param system result with initialized phases and the solid as the last phase
   * @param component index of the component that freezes
   * @return true when the largest error is within the limit
   */
  private static boolean isSolved(SystemInterface system, int component) {
    int fluids = system.getNumberOfPhases() - 1;
    if (fluids < 1 || system.getPhase(fluids).getType() != PhaseType.SOLID) {
      return false;
    }
    double solidCoefficient = system.getPhase(fluids).getComponent(component).getFugacityCoefficient();
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      double amount = i == component ? system.getBeta(fluids) : 0.0;
      double reference = i == component ? solidCoefficient : Double.NaN;
      for (int phase = 0; phase < fluids; phase++) {
        double fraction = system.getPhase(phase).getComponent(i).getx();
        amount += system.getBeta(phase) * fraction;
        double fugacity = fraction * system.getPhase(phase).getComponent(i).getFugacityCoefficient();
        if (Double.isNaN(reference)) {
          reference = fugacity;
        } else if (fraction > TRACE && !(Math.abs(Math.log(fugacity / reference)) <= ACCEPTED_ERROR)) {
          return false;
        }
      }
      if (!(Math.abs(amount - system.getPhase(0).getComponent(i).getz()) <= ACCEPTED_ERROR)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Checks an answer of a faster method with one fluid flash of what is left when the solid is taken out.
   *
   * <p>
   * Equal fugacities alone are not enough. Gas and solid can have equal fugacities while a liquid is missing, and that
   * state has a higher Gibbs energy. The fluid flash finds the missing phase.
   * </p>
   *
   * @param system result with initialized phases and the solid as the last phase
   * @param component index of the component that freezes
   * @return true when the answer is the stable state
   */
  static boolean confirms(SystemInterface system, int component) {
    if (!isSolved(system, component)) {
      return false;
    }
    int fluids = system.getNumberOfPhases() - 1;
    double left = 0.0;
    for (int phase = 0; phase < fluids; phase++) {
      left += system.getBeta(phase) * system.getPhase(phase).getComponent(component).getx();
    }
    PureSolidPrecipitation check = new PureSolidPrecipitation(system, component);
    double error = check.fugacityError(left / check.feed[component]);
    return Math.abs(error) <= ACCEPTED_ERROR && check.fluid.getNumberOfPhases() == fluids;
  }

  /**
   * Solve the solid and fluid phases and store them in the system.
   *
   * @param system fluid with a solid phase in storage slot 3; the overall composition is read from its first phase
   * @param component index of the component that freezes
   * @throws IllegalStateException if no amount of solid gives equal fugacities
   */
  static void solve(SystemInterface system, int component) {
    new PureSolidPrecipitation(system, component).run();
  }

  /**
   * Search the fraction of the component that stays in the fluid.
   *
   * <p>
   * In a dilute fluid the fugacity is proportional to the amount that is left, so ln(fugacity) is a line in ln(amount).
   * The next trial is therefore interpolated in logarithms. A bisection replaces it every third time, since the curve
   * has a bend where a fluid phase disappears.
   * </p>
   *
   * @throws IllegalStateException if no amount of solid gives equal fugacities
   */
  private void run() {
    double upper = 1.0;
    double upperError = fugacityError(upper);
    if (!(upperError > 0.0)) {
      storeFluid();
      return;
    }
    double lower = Math.exp(-upperError);
    double error = fugacityError(lower);
    double lowerError = error;
    while (lowerError > 0.0) {
      upper = lower;
      upperError = lowerError;
      lower *= 0.5 * Math.exp(-lowerError);
      if (!(lower > 1.0e-60)) {
        throw notSolved(lowerError);
      }
      error = fugacityError(lower);
      lowerError = error;
    }
    double left = lower;
    for (int i = 0; i < MAXIMUM_ITERATIONS && Math.abs(error) > FUGACITY_TOLERANCE
        && upper - lower > INTERVAL_TOLERANCE * upper; i++) {
      double width = Math.log(upper / lower);
      double step = i % 3 == 2 ? 0.5 : -lowerError / (upperError - lowerError);
      double trial = lower * Math.exp(step * width);
      if (!(trial > lower && trial < upper)) {
        trial = 0.5 * (lower + upper);
      }
      left = trial;
      error = fugacityError(left);
      if (error > 0.0) {
        upper = left;
        upperError = error;
      } else {
        lower = left;
        lowerError = error;
      }
    }
    if (!(Math.abs(error) <= LARGEST_FINAL_ERROR)) {
      throw notSolved(error);
    }
    store(feed[component] * (1.0 - left));
  }

  /**
   * Flash the fluid with a part of the component left in it.
   *
   * @param left part of the component that stays in the fluid, from 0 to 1
   * @return ln(fugacity in the fluid / fugacity of the solid), positive when more must freeze
   * @throws IllegalStateException if the fugacity is not finite and positive
   */
  private double fugacityError(double left) {
    double[] composition = feed.clone();
    composition[component] *= left;
    fluid.setMolarComposition(composition);
    fluid.setNumberOfPhases(1);
    new TPflash(fluid, false).run();
    fluid.init(1);
    int largest = 0;
    for (int i = 1; i < fluid.getNumberOfPhases(); i++) {
      largest = fluid.getBeta(i) > fluid.getBeta(largest) ? i : largest;
    }
    double error = Math.log(fluid.getPhase(largest).getComponent(component).getx()
        * fluid.getPhase(largest).getComponent(component).getFugacityCoefficient() / solidFugacityCoefficient);
    if (!Double.isFinite(error)) {
      throw notSolved(error);
    }
    return error;
  }

  /** Copy the fluid phases to the system without a solid. */
  private void storeFluid() {
    copyFluidPhases(1.0);
    system.init(1);
  }

  /**
   * Copy the fluid phases to the system and add the solid as the last phase.
   *
   * @param solidFraction moles of solid per mole of feed
   */
  private void store(double solidFraction) {
    int fluids = fluid.getNumberOfPhases();
    copyFluidPhases(1.0 - solidFraction);
    system.setNumberOfPhases(fluids + 1);
    system.setPhaseIndex(fluids, 3);
    system.setPhaseType(fluids, PhaseType.SOLID);
    system.setBeta(fluids, solidFraction);
    for (int i = 0; i < feed.length; i++) {
      system.getPhase(fluids).getComponent(i).setz(feed[i]);
      system.getPhase(fluids).getComponent(i).setx(i == component ? 1.0 : 1.0e-50);
    }
    system.init(1);
  }

  /**
   * Copy type, amount and composition of the fluid phases to the first storage slots of the system.
   *
   * @param fluidFraction moles of fluid per mole of feed
   */
  private void copyFluidPhases(double fluidFraction) {
    int fluids = fluid.getNumberOfPhases();
    system.setNumberOfPhases(fluids);
    for (int phase = 0; phase < fluids; phase++) {
      system.setPhaseIndex(phase, phase);
      system.setPhaseType(phase, fluid.getPhase(phase).getType() == PhaseType.GAS ? PhaseType.GAS : PhaseType.LIQUID);
      system.setBeta(phase, fluidFraction * fluid.getBeta(phase));
      for (int i = 0; i < feed.length; i++) {
        system.getPhase(phase).getComponent(i).setz(feed[i]);
        system.getPhase(phase).getComponent(i).setx(fluid.getPhase(phase).getComponent(i).getx());
      }
    }
  }

  /**
   * Describe a search that failed.
   *
   * @param error last difference in ln(fugacity)
   * @return exception with component, temperature and pressure
   */
  private IllegalStateException notSolved(double error) {
    return new IllegalStateException("The amount of solid " + system.getPhase(0).getComponent(component).getName()
        + " was not found at " + system.getTemperature() + " K and " + system.getPressure()
        + " bara. The last error in ln(fugacity) is " + error);
  }
}

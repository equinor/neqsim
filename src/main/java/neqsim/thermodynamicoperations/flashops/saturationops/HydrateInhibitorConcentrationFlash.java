package neqsim.thermodynamicoperations.flashops.saturationops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;
import neqsim.util.exception.IsNaNException;

/**
 * Finds the amount of an inhibitor that gives a fluid the asked hydrate formation temperature.
 *
 * <p>
 * More inhibitor always gives a lower hydrate temperature, so there is one answer. The search keeps the largest amount
 * known to be too small and the smallest amount known to be too large, and takes secant steps between them. A step that
 * would leave this interval is replaced by its midpoint. The search therefore never removes more inhibitor than the
 * fluid has, and it changes no other component.
 * </p>
 *
 * @author asmund
 * @version $Id: $Id
 */
public class HydrateInhibitorConcentrationFlash extends ConstantDutyTemperatureFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(HydrateInhibitorConcentrationFlash.class);
  /** Largest accepted difference between the calculated and the asked hydrate temperature in K. */
  private static final double TEMPERATURE_TOLERANCE = 1.0e-3;
  /** Largest number of hydrate temperature calculations. */
  private static final int MAX_ITERATIONS = 60;
  /** Rough amount of inhibitor for 1 K lower hydrate temperature, in mol per mol water. Used for the first step. */
  private static final double INHIBITOR_PER_WATER_AND_KELVIN = 0.015;
  /** The search stops when there is this many times more inhibitor than all other components together. */
  private static final double MAX_INHIBITOR_TO_FEED = 10.0;

  double hydT = 273.15;
  String inhibitor = "MEG";

  /**
   * Constructor for HydrateInhibitorConcentrationFlash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param inhibitor a {@link java.lang.String} object
   * @param hydrateTemperature a double
   */
  public HydrateInhibitorConcentrationFlash(SystemInterface system, String inhibitor, double hydrateTemperature) {
    super(system);
    hydT = hydrateTemperature;
    this.inhibitor = inhibitor;
  }

  /**
   * stop.
   */
  public void stop() {
    system = null;
  }

  /**
   * Changes the amount of inhibitor until the hydrate temperature is the asked one. When the fluid has a lower hydrate
   * temperature than asked also without inhibitor, the amount becomes zero and the fluid gets that lower temperature.
   *
   * @throws IllegalArgumentException if the target is not a positive number, or the fluid lacks water or the inhibitor
   * @throws IllegalStateException if no amount is found. The amount of inhibitor and the temperature are then the same
   * as before the call.
   */
  @Override
  public void run() {
    validateInput();
    double startAmount = getInhibitorMoles();
    double startTemperature = system.getTemperature();
    try {
      solve();
    } catch (RuntimeException ex) {
      system.setTemperature(startTemperature);
      setInhibitorMoles(startAmount);
      if (ex instanceof IllegalStateException) {
        throw ex;
      }
      throw new IllegalStateException("The search for the amount of " + inhibitor + " failed: " + ex.getMessage(), ex);
    }
  }

  /**
   * Checks what the search needs before the fluid is changed.
   *
   * @throws IllegalArgumentException if the target is not a positive number, or the fluid lacks water or the inhibitor
   */
  private void validateInput() {
    if (!Double.isFinite(hydT) || hydT <= 0.0) {
      throw new IllegalArgumentException("Target hydrate temperature must be a positive number of kelvin: " + hydT);
    }
    if (!system.getPhase(0).hasComponent(inhibitor)) {
      throw new IllegalArgumentException(
          "Add a small amount of " + inhibitor + " to the fluid before its concentration is calculated");
    }
    if (!system.getPhase(0).hasComponent("water")
        || !(system.getPhase(0).getComponent("water").getNumberOfmoles() > 0.0)) {
      throw new IllegalArgumentException("The hydrate inhibitor calculation needs water in the fluid");
    }
  }

  /**
   * Searches for the amount of inhibitor with secant steps inside a shrinking interval.
   *
   * @throws IllegalStateException if the target can not be reached or the search does not converge
   */
  private void solve() {
    double water = system.getPhase(0).getComponent("water").getNumberOfmoles();
    double maximum = MAX_INHIBITOR_TO_FEED * (system.getTotalNumberOfMoles() - getInhibitorMoles());
    double tooLittle = Double.NEGATIVE_INFINITY;
    double tooMuch = Double.POSITIVE_INFINITY;
    double slope = -1.0 / (INHIBITOR_PER_WATER_AND_KELVIN * water);
    double amount = getInhibitorMoles();
    double error = temperatureAboveTarget();
    if (!Double.isFinite(error)) {
      throw new IllegalStateException("No hydrate temperature was found for the fluid with its present amount of "
          + inhibitor + ", so the needed amount can not be calculated");
    }

    for (int iteration = 1; iteration < MAX_ITERATIONS; iteration++) {
      if (Math.abs(error) <= TEMPERATURE_TOLERANCE || (amount <= 0.0 && error < 0.0)) {
        return;
      }
      if (!Double.isFinite(error) && amount <= 0.0) {
        break;
      }
      if (error > 0.0) {
        tooLittle = amount;
      } else {
        // Also used when a trial has no hydrate temperature: that happens with very much inhibitor.
        tooMuch = amount;
      }
      double next = nextAmount(amount, error, slope, tooLittle, tooMuch, water);
      if (next > maximum) {
        break;
      }
      setInhibitorMoles(next);
      double nextError = temperatureAboveTarget();
      if (Double.isFinite(nextError) && Double.isFinite(error)) {
        double newSlope = (nextError - error) / (next - amount);
        if (Double.isFinite(newSlope) && newSlope < 0.0) {
          slope = newSlope;
        }
      }
      amount = next;
      error = nextError;
    }
    throw new IllegalStateException("No amount of " + inhibitor + " was found that gives a hydrate temperature of "
        + hydT + " K. The last trial had " + amount + " mol and " + (hydT + error) + " K");
  }

  /**
   * Chooses the next amount to try.
   *
   * @param amount present amount in mol
   * @param error present hydrate temperature minus target in K, NaN when there is none
   * @param slope change in hydrate temperature per mol inhibitor, always negative
   * @param tooLittle largest amount known to be too small in mol, minus infinity when not known
   * @param tooMuch smallest amount known to be too large in mol, infinite when not known
   * @param water water in the fluid in mol
   * @return amount in mol
   */
  private static double nextAmount(double amount, double error, double slope, double tooLittle, double tooMuch,
      double water) {
    double next = amount - error / slope;
    if (Double.isInfinite(tooMuch)) {
      // Without an upper limit, a too flat slope could give an enormous step.
      return Math.min(next, 3.0 * amount + 0.5 * water);
    }
    if (next <= 0.0 && Double.isInfinite(tooLittle)) {
      // Zero has not been tried yet. It tells if inhibitor is needed at all.
      return 0.0;
    }
    double lowest = Math.max(0.0, tooLittle);
    return next > lowest && next < tooMuch ? next : 0.5 * (lowest + tooMuch);
  }

  /**
   * Calculates how far the hydrate temperature is above the target.
   *
   * @return difference in K, or NaN if the hydrate calculation finds no temperature
   */
  private double temperatureAboveTarget() {
    system.init(0);
    system.init(1);
    try {
      boolean converged = new ThermodynamicOperations(system).hydrateFormationTemperatureWithDiagnostics()
          .isConverged();
      return converged ? system.getTemperature() - hydT : Double.NaN;
    } catch (IsNaNException ex) {
      logger.debug("No hydrate temperature with {} mol {}", getInhibitorMoles(), inhibitor, ex);
      return Double.NaN;
    }
  }

  /**
   * Reads the overall amount of inhibitor.
   *
   * @return amount in mol
   */
  private double getInhibitorMoles() {
    return system.getPhase(0).getComponent(inhibitor).getNumberOfmoles();
  }

  /**
   * Gives the fluid an amount of inhibitor.
   *
   * @param moles wanted amount in mol
   */
  private void setInhibitorMoles(double moles) {
    system.addComponent(inhibitor, moles - getInhibitorMoles());
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    SystemInterface testSystem = new SystemSrkCPAstatoil(273.15 + 0, 100.0);

    ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);

    testSystem.addComponent("methane", 1.0);
    testSystem.addComponent("ethane", 0.10);
    testSystem.addComponent("propane", 0.050);
    testSystem.addComponent("i-butane", 0.0050);
    testSystem.addComponent("MEG", 0.1);
    testSystem.addComponent("water", 1.0);
    testSystem.createDatabase(true);
    testSystem.setMixingRule(9);

    testSystem.init(0);
    testSystem.setMultiPhaseCheck(true);
    testSystem.setHydrateCheck(true);

    try {
      testOps.hydrateInhibitorConcentration("MEG", 270.9);
      double cons = 100 * testSystem.getPhase(0).getComponent("MEG").getNumberOfmoles()
          * testSystem.getPhase(0).getComponent("MEG").getMolarMass()
          / (testSystem.getPhase(0).getComponent("MEG").getNumberOfmoles()
              * testSystem.getPhase(0).getComponent("MEG").getMolarMass()
              + testSystem.getPhase(0).getComponent("water").getNumberOfmoles()
                  * testSystem.getPhase(0).getComponent("water").getMolarMass());
      logger.info("hydrate inhibitor concentration " + cons + " wt%");
    } catch (Exception ex) {
      ex.toString();
    }
    testSystem.display();
  }
}

package neqsim.thermodynamicoperations.flashops;

import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.thermo.system.SystemInterface;

/**
 * Temperature-volume flash where the wanted volume includes the volume correction.
 *
 * <p>
 * {@link TVflash} works with the volume of the equation of state. A cubic equation gives a liquid volume that is about
 * 10 % wrong, and the density that NeqSim reports is therefore corrected. A measured volume, or a volume calculated
 * from a reported density, belongs to the corrected density. This flash finds the state where mass divided by the
 * reported density is the wanted volume, so that a volume from a TP flash gives the pressure of that flash back.
 * </p>
 *
 * <p>
 * The correction in m3 per mole is nearly constant. It is therefore taken from a TP flash at the present pressure, and
 * gives a first volume of the equation of state that is close to the solution. The next step moves that volume by the
 * remaining difference. Later steps use the slope between the two last trials (secant method), which takes care of a
 * correction that changes with the amount of gas.
 * </p>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class CorrectedVolumeTVflash extends Flash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Largest number of TV flashes. */
  private static final int MAXIMUM_TRIALS = 50;
  /** Relative volume difference that ends the search. */
  private static final double CONVERGED_ERROR = 1.0e-9;
  /** Largest relative volume difference of an accepted result. */
  private static final double ACCEPTED_ERROR = 1.0e-6;
  /** Largest relative change of the trial volume in one step. */
  private static final double MAXIMUM_RELATIVE_STEP = 0.5;
  /** Largest increase of the first trial volume when the fluid can not be compressed to it. */
  private static final double MAXIMUM_FIRST_INCREASE = 2.0;

  /** Wanted total volume with volume correction in internal units (1e-5 m3). */
  private final double targetVolume;

  /**
   * Constructor for CorrectedVolumeTVflash.
   *
   * @param system fluid at the wanted temperature
   * @param targetVolume wanted total volume with volume correction in internal units (100000 per cubic metre)
   */
  public CorrectedVolumeTVflash(SystemInterface system, double targetVolume) {
    this.system = system;
    this.targetVolume = targetVolume;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalArgumentException if the wanted volume is not finite and positive
   * @throws IllegalStateException if no state with the wanted volume is found
   */
  @Override
  public void run() {
    if (!Double.isFinite(targetVolume) || targetVolume <= 0.0) {
      throw new IllegalArgumentException("Flash volume must be finite and positive");
    }
    double trialVolume = firstFeasibleVolume(estimateEquationOfStateVolume());
    double error = correctedVolumeError();
    double previousVolume = Double.NaN;
    double previousError = Double.NaN;
    for (int trial = 1; trial < MAXIMUM_TRIALS && Math.abs(error) > CONVERGED_ERROR * targetVolume; trial++) {
      double slope = (error - previousError) / (trialVolume - previousVolume);
      // The corrected volume always grows with the volume of the equation of state. Other slopes are only noise.
      double step = slope > 0.0 && Double.isFinite(slope) ? -error / slope : -error;
      double largestStep = MAXIMUM_RELATIVE_STEP * trialVolume;
      previousVolume = trialVolume;
      previousError = error;
      trialVolume += Math.max(-largestStep, Math.min(largestStep, step));
      if (trialVolume == previousVolume) {
        break;
      }
      new TVflash(system, trialVolume).run();
      error = correctedVolumeError();
    }
    if (!(Math.abs(error) <= ACCEPTED_ERROR * targetVolume)) {
      throw new IllegalStateException("TVflash with volume correction did not converge: the corrected volume is "
          + (targetVolume + error) * 1.0e-5 + " m3, and the specified volume is " + targetVolume * 1.0e-5 + " m3");
    }
  }

  /**
   * Estimates the volume of the equation of state from the volume correction at the present pressure.
   *
   * @return estimate in internal units, or the wanted volume when the correction is not usable
   */
  private double estimateEquationOfStateVolume() {
    new TPflash(system).run();
    system.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    double estimate = targetVolume - (system.getCorrectedVolume() * 1.0e5 - system.getVolume());
    boolean usable = Math.abs(estimate - targetVolume) <= MAXIMUM_RELATIVE_STEP * targetVolume;
    return usable ? estimate : targetVolume;
  }

  /**
   * Finds the state at a volume, which is increased until the equation of state has a solution for it.
   *
   * <p>
   * For a dense liquid the wanted volume can be smaller than the molecules themselves in the equation of state, for
   * example for water with SRK. No pressure is then high enough. The search has to start from a larger volume.
   * </p>
   *
   * @param volume first volume in internal units
   * @return the volume of the state that the system holds afterwards, in internal units
   * @throws IllegalStateException if no such volume is found
   */
  private double firstFeasibleVolume(double volume) {
    double trialVolume = volume;
    while (true) {
      try {
        new TVflash(system, trialVolume).run();
        return trialVolume;
      } catch (IllegalStateException ex) {
        trialVolume *= 1.1;
        if (trialVolume > MAXIMUM_FIRST_INCREASE * volume) {
          throw ex;
        }
      }
    }
  }

  /**
   * Compares the corrected volume of the present state with the wanted one.
   *
   * @return corrected volume minus wanted volume in internal units
   * @throws IllegalStateException if the state has no valid density
   */
  private double correctedVolumeError() {
    system.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    double error = system.getCorrectedVolume() * 1.0e5 - targetVolume;
    if (!Double.isFinite(error)) {
      throw new IllegalStateException("The fluid has no valid density at " + system.getPressure() + " bara");
    }
    return error;
  }

  /** {@inheritDoc} */
  @Override
  public org.jfree.chart.JFreeChart getJFreeChart(String name) {
    return null;
  }
}

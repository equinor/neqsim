package neqsim.pvtsimulation.simulation;

import neqsim.thermo.system.SystemInterface;

/**
 * Shared search for the upper saturation pressure of a fluid at its current temperature.
 *
 * <p>
 * All PVT experiments use this class, so that they agree on the saturation point and on what happens when there is
 * none. The number of phases is evaluated with TP flashes on a pressure grid (1, 11, 21, ... 991 and 1000 bara). A
 * two-phase grid point with a single-phase point above it brackets the boundary, and bisection then narrows the
 * bracket. When the grid has no bracket, a few extra points between 1 and 11 bara are tried, because the bubble point
 * of an oil with little gas can lie in a two-phase region that is narrower than one grid step. A boundary is never
 * assumed: without a bracket the result is {@link SaturationPointType#NOT_FOUND}.
 * </p>
 *
 * <p>
 * A two-phase region narrower than the 10 bar grid step above 11 bara can be missed, for example close to the
 * cricondentherm.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class SaturationPressureSearch {
  /** Lowest searched pressure, in bara. */
  static final double MINIMUM_PRESSURE_BARA = 1.0;
  /** Highest searched pressure, in bara. */
  static final double MAXIMUM_PRESSURE_BARA = 1000.0;
  /** Distance between grid points, in bar. */
  private static final double GRID_STEP_BAR = 10.0;
  /** Extra trial pressures inside the lowest grid step, in bara, from high to low. */
  private static final double[] LOW_PRESSURE_TRIALS_BARA = {8.0, 6.0, 4.0, 3.0, 2.0, 1.5};
  /** Width of the bracket at which bisection stops, in bar. */
  private static final double PRESSURE_TOLERANCE_BAR = 1.0e-5;
  /**
   * Single-phase grid points needed above a two-phase point before an upward scan stops. More than one is used because
   * a single flash close to a critical point can miss the second phase.
   */
  private static final int CONFIRMING_POINTS = 3;

  private final SystemInterface system;
  private final Runnable flash;
  private double twoPhaseGridPressure = Double.NaN;
  private double singlePhaseGridPressure = Double.NaN;
  private double saturationPressure = Double.NaN;
  private SaturationPointType type = SaturationPointType.NOT_FOUND;

  /**
   * Prepares a search on a fluid that is changed in place.
   *
   * @param system fluid at the wanted temperature
   * @param flash runs a TP flash on that fluid
   */
  SaturationPressureSearch(SystemInterface system, Runnable flash) {
    this.system = system;
    this.flash = flash;
  }

  /**
   * Scans downwards from the highest pressure and finds the uppermost boundary, also when there are several separate
   * two-phase regions. It normally needs about 100 flashes.
   *
   * @return true when a boundary was found; the fluid is then at the single-phase side of it
   */
  boolean findUppermost() {
    int highestIndex = gridSize() - 1;
    boolean higherIsTwoPhase = isTwoPhaseAt(gridPressure(highestIndex));
    for (int i = highestIndex - 1; i >= 0; i--) {
      boolean isTwoPhase = isTwoPhaseAt(gridPressure(i));
      if (isTwoPhase && !higherIsTwoPhase) {
        return refine(gridPressure(i), gridPressure(i + 1));
      }
      higherIsTwoPhase = isTwoPhase;
    }
    return searchLowPressures();
  }

  /**
   * Scans upwards from the lowest pressure and finds the upper boundary of the first two-phase region. It stops after
   * that region, and therefore needs only a third to a half of the flashes of {@link #findUppermost()} for ordinary
   * reservoir fluids. This matters in regression, where every data point starts a new experiment.
   *
   * @return true when a boundary was found; the fluid is then at the single-phase side of it
   */
  boolean findFromBelow() {
    int lastTwoPhaseIndex = -1;
    for (int i = 0; i < gridSize(); i++) {
      if (isTwoPhaseAt(gridPressure(i))) {
        lastTwoPhaseIndex = i;
      } else if (lastTwoPhaseIndex >= 0 && i - lastTwoPhaseIndex >= CONFIRMING_POINTS) {
        break;
      }
    }
    if (lastTwoPhaseIndex < 0) {
      return searchLowPressures();
    }
    if (lastTwoPhaseIndex == gridSize() - 1) {
      return false;
    }
    return refine(gridPressure(lastTwoPhaseIndex), gridPressure(lastTwoPhaseIndex + 1));
  }

  /**
   * Looks for a two-phase region that lies completely between the two lowest grid points.
   *
   * @return true when a boundary was found
   */
  private boolean searchLowPressures() {
    double higherPressure = gridPressure(1);
    // Both neighbours must be single phase, otherwise the low region is only part of one that has no upper end.
    if (isTwoPhaseAt(higherPressure)) {
      return false;
    }
    for (double trialPressure : LOW_PRESSURE_TRIALS_BARA) {
      if (isTwoPhaseAt(trialPressure)) {
        return refine(trialPressure, higherPressure);
      }
      higherPressure = trialPressure;
    }
    return false;
  }

  /**
   * Narrows a bracket by bisection, classifies the boundary and leaves the fluid at the single-phase side.
   *
   * @param twoPhasePressure lower end of the bracket, with more than one phase, in bara
   * @param singlePhasePressure upper end of the bracket, with one phase, in bara
   * @return always true
   */
  private boolean refine(double twoPhasePressure, double singlePhasePressure) {
    twoPhaseGridPressure = twoPhasePressure;
    singlePhaseGridPressure = singlePhasePressure;
    double lower = twoPhasePressure;
    double upper = singlePhasePressure;
    while (upper - lower > PRESSURE_TOLERANCE_BAR) {
      double middle = (lower + upper) / 2.0;
      if (isTwoPhaseAt(middle)) {
        lower = middle;
      } else {
        upper = middle;
      }
    }
    isTwoPhaseAt(lower);
    type = SaturationPointType.classify(system);
    // Finish on the single-phase side: just below the boundary the new phase can be stored as phase 0.
    isTwoPhaseAt(upper);
    saturationPressure = upper;
    return true;
  }

  /**
   * Counts the phases at a trial pressure.
   *
   * @param pressure trial pressure in bara
   * @return true when the flash gives more than one phase
   */
  private boolean isTwoPhaseAt(double pressure) {
    system.setPressure(pressure);
    flash.run();
    return system.getNumberOfPhases() > 1;
  }

  /**
   * Returns the number of grid points.
   *
   * @return number of points from the lowest to the highest pressure, both included
   */
  private static int gridSize() {
    return (int) Math.ceil((MAXIMUM_PRESSURE_BARA - MINIMUM_PRESSURE_BARA) / GRID_STEP_BAR) + 1;
  }

  /**
   * Returns a grid pressure.
   *
   * @param index point number, from zero at the lowest pressure
   * @return pressure in bara
   */
  private static double gridPressure(int index) {
    return Math.min(MAXIMUM_PRESSURE_BARA, MINIMUM_PRESSURE_BARA + index * GRID_STEP_BAR);
  }

  /**
   * Returns the refined boundary.
   *
   * @return saturation pressure in bara, or NaN when none was found
   */
  double getSaturationPressure() {
    return saturationPressure;
  }

  /**
   * Returns what kind of boundary was found.
   *
   * @return boundary type, {@link SaturationPointType#NOT_FOUND} without a boundary
   */
  SaturationPointType getType() {
    return type;
  }

  /**
   * Returns the lower end of the grid bracket.
   *
   * @return pressure in bara with more than one phase, or NaN when no boundary was found
   */
  double getTwoPhaseGridPressure() {
    return twoPhaseGridPressure;
  }

  /**
   * Returns the upper end of the grid bracket.
   *
   * @return pressure in bara with one phase, or NaN when no boundary was found
   */
  double getSinglePhaseGridPressure() {
    return singlePhaseGridPressure;
  }
}

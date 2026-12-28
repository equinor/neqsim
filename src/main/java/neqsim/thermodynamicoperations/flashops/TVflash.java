/*
 * TVflash.java
 *
 * Created on 8. mars 2001, 10:56
 */

package neqsim.thermodynamicoperations.flashops;

import neqsim.thermo.system.SystemInterface;

/**
 * Temperature-Volume flash calculation.
 *
 * <p>
 * Finds the pressure and the phases of a fluid with a given temperature and volume, for example in a closed vessel. The
 * volume is the one of the equation of state, {@link SystemInterface#getVolume()}, without volume correction. The
 * search has three steps:
 * </p>
 * <ol>
 * <li>A pure fluid that boils has the same pressure for every gas fraction, so it is solved from its vapour pressure
 * ({@link PureComponentBoilingTVFlash}).</li>
 * <li>All other states use a fast Newton iteration on pressure.</li>
 * <li>The volume of the result is checked. When the fast search stopped too early, which happens where the volume
 * changes very fast with pressure (nearly pure fluids, LPG, LNG), the pressure is enclosed between a too low and a too
 * high value and the interval is made smaller. The volume of a stable fluid always falls with pressure, so this is
 * safe.</li>
 * </ol>
 *
 * <p>
 * A state with a wrong volume is never returned. The flash throws an exception instead. Overall component inventories
 * are retained when negligible phases disappear during the pressure trials.
 * </p>
 *
 * @author even solbraa
 * @version $Id: $Id
 */
public class TVflash extends Flash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Specified total volume in internal units. */
  private double Vspec = 0;
  /** TPflash operation used for phase equilibrium. */
  private Flash tpFlash;
  /** Maximum number of iterations. */
  private static final int MAX_ITERATIONS = 500;
  /** Convergence tolerance for volume error. */
  private static final double TOLERANCE = 1e-9;
  /** Largest relative volume error of the fast search that is not improved by the enclosed search. */
  private static final double FAST_SEARCH_TOLERANCE = 1.0e-8;
  /** Relative volume error where the enclosed search stops. */
  private static final double ENCLOSED_SEARCH_TOLERANCE = 1.0e-11;
  /** Largest relative volume error of a returned state. */
  private static final double ACCEPTED_VOLUME_ERROR = 1.0e-6;
  /** Highest pressure of the search in bara. */
  private static final double MAXIMUM_PRESSURE = 5000.0;
  /** Lowest pressure of the search in bara. */
  private static final double MINIMUM_PRESSURE = 1.0e-10;
  /** Maximum number of trials in the enclosed search. */
  private static final int MAXIMUM_ENCLOSED_TRIALS = 200;

  /**
   * Constructor for TVflash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param Vspec total volume in internal units (100000 per cubic metre)
   */
  public TVflash(SystemInterface system, double Vspec) {
    this.system = system;
    TPflash volumeConstrainedFlash = new TPflash(system);
    volumeConstrainedFlash.setPreserveFeedInventoryOnPhaseRemoval(true);
    this.tpFlash = volumeConstrainedFlash;
    this.Vspec = Vspec;
  }

  /**
   * Calculate dV/dP at constant T and n (derivative of volume with respect to pressure).
   *
   * <p>
   * For multiphase systems, the total derivative is the sum of individual phase derivatives.
   * </p>
   *
   * @return dV/dP in internal volume units per bar
   */
  public double calcdQdVdP() {
    double dQdVP = 0.0;
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      double dPdV = system.getPhase(i).getdPdVTn();
      // Check for near-zero derivative (can happen near critical point)
      if (Math.abs(dPdV) > 1e-20) {
        dQdVP += 1.0 / dPdV;
      }
    }
    return dQdVP;
  }

  /**
   * Calculate volume residual (current volume - specified volume).
   *
   * @return volume residual in internal units
   */
  public double calcdQdV() {
    return system.getVolume() - Vspec;
  }

  /**
   * Compute an initial pressure estimate using the TV specification approach.
   *
   * <p>
   * Uses a clone of the system set to TV mode (constant volume, single-phase). The EOS then computes pressure
   * analytically from the Helmholtz free energy derivative ({@code P = -dF/dV + nRT/V}) without iterating on volume.
   * This is the same approach used by gradient theory for interfacial tension calculations.
   * </p>
   *
   * <p>
   * This only works reliably for single-phase systems. For two-phase states the EOS will compute a pressure
   * corresponding to the metastable single-phase root, but this still provides a much better initial guess than the
   * arbitrary starting pressure.
   * </p>
   *
   * @return estimated pressure in bar, or -1 if the estimate is invalid
   */
  private double estimatePressureFromTV() {
    try {
      // Use a clone to avoid mutating the original system state
      SystemInterface tvSystem = system.clone();
      tvSystem.setNumberOfPhases(1);
      tvSystem.setUseTVasIndependentVariables(true);
      tvSystem.getPhase(0).setTotalVolume(Vspec / 1.0e5);
      tvSystem.useVolumeCorrection(false);
      tvSystem.init(3);
      double estimatedPressure = tvSystem.getPressure();

      if (estimatedPressure > 0 && !Double.isNaN(estimatedPressure) && !Double.isInfinite(estimatedPressure)
          && estimatedPressure < 5000.0) {
        return estimatedPressure;
      }
    } catch (Exception ex) {
      // TV estimate failed — fall back to normal iteration
    }
    return -1.0;
  }

  /**
   * Solve for pressure that gives the specified volume using Newton iteration.
   *
   * <p>
   * The algorithm first attempts a fast single-phase pressure estimate using the TV specification approach (same as
   * gradient theory): given T and V, the EOS computes P analytically via {@code calcPressure()} on a clone. If the
   * system turns out to be single-phase, this converges in 1-2 iterations. For two-phase systems, it provides a good
   * initial guess for the Newton iteration.
   * </p>
   *
   * <p>
   * The Newton loop uses 1/10 damped analytical dV/dP derivatives with 2x max step safety bounds. Early termination
   * when error starts growing ({@code error &lt; errorOld}) prevents oscillation near phase boundaries. The result can
   * therefore have a wrong volume, which {@link #run()} checks.
   * </p>
   *
   * @return last pressure in bar
   */
  public double solveQ() {
    // --- Fast path: estimate P directly from EOS using TV specification ---
    double tvEstimate = estimatePressureFromTV();
    if (tvEstimate > 0) {
      system.setPressure(tvEstimate);
    }

    double oldPres = system.getPressure();
    double nyPres = system.getPressure();
    double initialPressure = system.getPressure();
    iterations = 0;
    double error = 100.0;
    double errorOld = error;

    // Absolute upper pressure limit for safety
    double maxPressure = Math.min(5000.0, Math.max(1000.0, initialPressure * 10.0));

    do {
      iterations++;
      oldPres = nyPres;

      system.init(3);

      // Newton step with 1/10 damping on analytical dV/dP derivative
      nyPres = oldPres - (1.0 / 10.0) * calcdQdV() / calcdQdVdP();

      // Pressure safety bounds
      if (nyPres <= 0.0) {
        nyPres = oldPres / 2.0;
      }
      if (nyPres >= oldPres * 2) {
        nyPres = oldPres * 2.0;
      }
      if (nyPres > maxPressure) {
        nyPres = maxPressure;
      }

      system.setPressure(nyPres);
      tpFlash.run();
      errorOld = error;
      error = Math.abs(calcdQdV());

    } while ((error > TOLERANCE && iterations < MAX_ITERATIONS && error < errorOld) || iterations < 3);

    // If the fast loop terminated with significant error (e.g. near phase boundary),
    // continue iterating with a stall counter to allow the solver to find a better solution
    if (error > Vspec * 0.01 && iterations < MAX_ITERATIONS) {
      double bestError = error;
      double bestPressure = nyPres;
      int stallCount = 0;

      while (error > TOLERANCE && iterations < MAX_ITERATIONS && stallCount < 10) {
        iterations++;
        oldPres = nyPres;

        system.init(3);
        nyPres = oldPres - (1.0 / 10.0) * calcdQdV() / calcdQdVdP();

        if (nyPres <= 0.0) {
          nyPres = oldPres / 2.0;
        }
        if (nyPres >= oldPres * 2) {
          nyPres = oldPres * 2.0;
        }
        if (nyPres > maxPressure) {
          nyPres = maxPressure;
        }

        system.setPressure(nyPres);
        tpFlash.run();
        error = Math.abs(calcdQdV());

        if (error < bestError) {
          bestError = error;
          bestPressure = nyPres;
          stallCount = 0;
        } else {
          stallCount++;
        }
      }

      // Restore the best solution found during retry
      if (bestError < error) {
        system.setPressure(bestPressure);
        tpFlash.run();
      }
    }

    return nyPres;
  }

  /**
   * Calculates the relative difference between the volume of the present state and the wanted volume.
   *
   * @return difference divided by the wanted volume, positive when the volume is too large
   */
  private double relativeVolumeError() {
    return calcdQdV() / Vspec;
  }

  /**
   * Flashes the fluid at a trial pressure.
   *
   * @param logPressure logarithm of the trial pressure in bara
   * @return logarithm of the volume divided by the wanted volume, which falls when the pressure rises
   */
  private double logVolumeRatioAt(double logPressure) {
    // Rounding in the logarithm must not take the pressure outside the limits.
    double pressure = Math.max(MINIMUM_PRESSURE, Math.min(MAXIMUM_PRESSURE, Math.exp(logPressure)));
    iterations++;
    system.setPressure(pressure);
    tpFlash.run();
    double ratio = Math.log(system.getVolume() / Vspec);
    if (!Double.isFinite(ratio)) {
      throw new IllegalStateException("TVflash found no valid volume at " + pressure + " bara");
    }
    return ratio;
  }

  /**
   * Finds the pressure by enclosing it between a too low and a too high value.
   *
   * <p>
   * The search first walks from the start pressure, with steps that grow, until the volume passes the wanted one. Then
   * it makes the interval smaller with the Illinois form of the false position method. The logarithms of pressure and
   * volume are used, because they make the curve of a gas a straight line. Every third trial is the midpoint, so that
   * the interval always shrinks also where the curve has a sharp bend at a phase boundary.
   * </p>
   *
   * @param startPressure pressure in bara where the search starts
   * @throws IllegalStateException if no pressure between the limits gives the wanted volume
   */
  private void solveEnclosed(double startPressure) {
    double start = Double.isFinite(startPressure) ? startPressure : 1.0;
    double low = Math.log(Math.max(MINIMUM_PRESSURE, Math.min(MAXIMUM_PRESSURE, start)));
    double lowError = logVolumeRatioAt(low);
    double high = low;
    double highError = lowError;
    double direction = Math.signum(lowError);
    for (double step = 0.01; lowError * highError > 0.0; step *= 2.0) {
      double pressureLimit = direction > 0.0 ? MAXIMUM_PRESSURE : MINIMUM_PRESSURE;
      double limit = Math.log(pressureLimit);
      if (high == limit) {
        throw new IllegalStateException(
            "TVflash reached the pressure limit of " + pressureLimit + " bara without matching the specified volume");
      }
      low = high;
      lowError = highError;
      high = direction > 0.0 ? Math.min(limit, low + step) : Math.max(limit, low - step);
      highError = logVolumeRatioAt(high);
    }

    // "low" and "high" are the two ends of the interval, in any order. "high" is always the last trial.
    double best = Math.abs(lowError) < Math.abs(highError) ? low : high;
    double bestError = Math.min(Math.abs(lowError), Math.abs(highError));
    for (int trial = 1; trial <= MAXIMUM_ENCLOSED_TRIALS && bestError > ENCLOSED_SEARCH_TOLERANCE; trial++) {
      double middle = 0.5 * (low + high);
      double next = trial % 3 == 0 ? middle : high - highError * (high - low) / (highError - lowError);
      if (!(next > Math.min(low, high) && next < Math.max(low, high))) {
        next = middle;
      }
      if (next == low || next == high) {
        break;
      }
      double nextError = logVolumeRatioAt(next);
      if (nextError * highError < 0.0) {
        low = high;
        lowError = highError;
      } else {
        lowError *= 0.5;
      }
      high = next;
      highError = nextError;
      if (Math.abs(nextError) < bestError) {
        best = next;
        bestError = Math.abs(nextError);
      }
    }
    if (high != best) {
      logVolumeRatioAt(best);
    }
  }

  /**
   * Stops when the state does not have the wanted volume, so that it is never taken as the answer.
   *
   * @throws IllegalStateException if the volume differs from the wanted volume
   */
  private void checkVolume() {
    double error = relativeVolumeError();
    if (!(Math.abs(error) <= ACCEPTED_VOLUME_ERROR)) {
      throw new IllegalStateException("TVflash did not converge: the volume at " + system.getPressure() + " bara is "
          + system.getVolume() * 1.0e-5 + " m3, and the specified volume is " + Vspec * 1.0e-5 + " m3");
    }
  }

  /**
   * Get the number of iterations from the last calculation.
   *
   * @return number of iterations
   */
  public int getIterations() {
    return iterations;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalArgumentException if the specified volume is not finite and positive
   * @throws IllegalStateException if no state with the specified volume is found
   */
  @Override
  public void run() {
    if (!Double.isFinite(Vspec) || Vspec <= 0.0) {
      throw new IllegalArgumentException("Flash volume must be finite and positive");
    }
    iterations = 0;
    if (new PureComponentBoilingTVFlash(system, Vspec).solve()) {
      checkVolume();
      return;
    }
    // First TPflash runs COLD (Wilson K) to avoid bias from stale K-values
    // left by a previous unrelated flash. Warm-start is then enabled for the
    // subsequent inner TPflash iterations — safe because the outer loop
    // converges on P via volume residual.
    boolean prevWarm = neqsim.thermo.ThermodynamicModelSettings.isUseWarmStartKValues();
    try {
      neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(false);
      tpFlash.run();
      neqsim.thermo.ThermodynamicModelSettings
          .setUseWarmStartKValues(neqsim.thermo.ThermodynamicModelSettings.isInnerFlashWarmStartSafe(system));
      solveQ();
      if (!(Math.abs(relativeVolumeError()) <= FAST_SEARCH_TOLERANCE)) {
        // Cold flashes make the volume depend on the pressure only, and not on the previous trial.
        neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(false);
        solveEnclosed(system.getPressure());
      }
      checkVolume();
    } finally {
      neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(prevWarm);
    }
  }

  /** {@inheritDoc} */
  @Override
  public org.jfree.chart.JFreeChart getJFreeChart(String name) {
    return null;
  }
}

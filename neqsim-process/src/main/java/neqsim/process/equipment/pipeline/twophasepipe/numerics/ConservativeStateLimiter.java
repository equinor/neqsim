package neqsim.process.equipment.pipeline.twophasepipe.numerics;

/**
 * Conservative state limiters for transient two-fluid numerics.
 */
public final class ConservativeStateLimiter {
  /** Threshold used when checking whether a cell has a positive mass inventory. */
  private static final double EPS = 1e-12;

  /**
   * Prevents creation of utility-class instances.
   */
  private ConservativeStateLimiter() {
  }

  /**
   * Enforce non-negative gas, oil, and water masses while preserving total mass whenever the incoming cell state has a
   * positive total inventory.
   *
   * <p>
   * Momentum is scaled with the phase mass correction so phase velocities are preserved. If the total mass is
   * non-positive, positivity and conservation cannot both be satisfied; the method then falls back to the previous
   * finite state when available.
   * </p>
   *
   * @param state conservative cell state [gasMass, oilMass, waterMass, gasMom, oilMom, waterMom, energy]
   * @param fallback previous finite conservative state, or {@code null}
   */
  public static void enforceThreePhaseMassPositivity(double[] state, double[] fallback) {
    if (state == null || state.length == 0) {
      return;
    }

    if (hasNonFinite(state)) {
      restoreFiniteFallback(state, fallback);
    }

    int massCount = Math.min(3, state.length);
    double totalMass = 0.0;
    double positiveMass = 0.0;
    boolean hasNegativeMass = false;

    for (int i = 0; i < massCount; i++) {
      double mass = state[i];
      if (!Double.isFinite(mass)) {
        restoreFiniteFallback(state, fallback);
        return;
      }
      totalMass += mass;
      if (mass < 0.0) {
        hasNegativeMass = true;
      } else {
        positiveMass += mass;
      }
    }

    if (!hasNegativeMass) {
      return;
    }

    if (totalMass > EPS && positiveMass > EPS) {
      redistributePositiveMass(state, massCount, totalMass, positiveMass);
      return;
    }

    if (fallbackHasPositiveMass(fallback, massCount)) {
      restoreFiniteFallback(state, fallback);
    } else {
      zeroMassAndMomentum(state, massCount);
    }
  }

  /**
   * Checks whether any conservative state entry is not finite.
   *
   * @param state conservative cell state
   * @return {@code true} if any entry is non-finite
   */
  private static boolean hasNonFinite(double[] state) {
    for (double value : state) {
      if (!Double.isFinite(value)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Restores a finite fallback state, or replaces non-finite entries with zero.
   *
   * @param state state to repair in place
   * @param fallback previous state to restore when it is finite
   */
  private static void restoreFiniteFallback(double[] state, double[] fallback) {
    if (fallback != null) {
      int n = Math.min(state.length, fallback.length);
      boolean fallbackFinite = true;
      for (int i = 0; i < n; i++) {
        if (!Double.isFinite(fallback[i])) {
          fallbackFinite = false;
          break;
        }
      }
      if (fallbackFinite) {
        System.arraycopy(fallback, 0, state, 0, n);
        for (int i = n; i < state.length; i++) {
          if (!Double.isFinite(state[i])) {
            state[i] = 0.0;
          }
        }
        return;
      }
    }

    for (int i = 0; i < state.length; i++) {
      if (!Double.isFinite(state[i])) {
        state[i] = 0.0;
      }
    }
  }

  /**
   * Redistributes positive phase mass proportionally and adjusts momentum to preserve phase velocity.
   *
   * @param state conservative cell state to update
   * @param massCount number of phase-mass entries
   * @param totalMass total mass before limiting
   * @param positiveMass sum of positive phase masses before limiting
   */
  private static void redistributePositiveMass(double[] state, int massCount, double totalMass, double positiveMass) {
    double massScale = totalMass / positiveMass;

    for (int i = 0; i < massCount; i++) {
      double oldMass = state[i];
      double newMass = oldMass > 0.0 ? oldMass * massScale : 0.0;
      int momentumIndex = i + 3;

      if (momentumIndex < state.length) {
        if (oldMass > EPS && Double.isFinite(state[momentumIndex])) {
          state[momentumIndex] *= newMass / oldMass;
        } else {
          state[momentumIndex] = 0.0;
        }
      }

      state[i] = newMass;
    }
  }

  /**
   * Checks whether a fallback contains finite, nonnegative phase masses with a positive total.
   *
   * @param fallback previous conservative state
   * @param massCount number of phase-mass entries
   * @return {@code true} if the fallback has positive finite mass
   */
  private static boolean fallbackHasPositiveMass(double[] fallback, int massCount) {
    if (fallback == null || fallback.length < massCount) {
      return false;
    }

    double totalMass = 0.0;
    for (int i = 0; i < massCount; i++) {
      if (!Double.isFinite(fallback[i]) || fallback[i] < 0.0) {
        return false;
      }
      totalMass += fallback[i];
    }
    return totalMass > EPS;
  }

  /**
   * Zeros all phase masses and their corresponding momentum entries.
   *
   * @param state conservative cell state to update
   * @param massCount number of phase-mass entries
   */
  private static void zeroMassAndMomentum(double[] state, int massCount) {
    for (int i = 0; i < massCount; i++) {
      state[i] = 0.0;
      int momentumIndex = i + 3;
      if (momentumIndex < state.length) {
        state[momentumIndex] = 0.0;
      }
    }
  }
}

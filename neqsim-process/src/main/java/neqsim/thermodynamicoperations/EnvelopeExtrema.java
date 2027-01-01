package neqsim.thermodynamicoperations;

import neqsim.mathlib.linearalgebra.LinearAlgebraException;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.PTPhaseEnvelopeMichelsen;

/**
 * Two local maxima of a mixture vapor-liquid envelope.
 *
 * @author Even Solbraa
 * @version 1.0
 * @param cricondenbar maximum pressure in bara
 * @param temperatureAtCricondenbar corresponding temperature in K
 * @param cricondentherm maximum temperature in K
 * @param pressureAtCricondentherm corresponding pressure in bara
 * @param usedEnvelopeTrace whether direct initialization required a trace fallback
 */
public record EnvelopeExtrema(double cricondenbar, double temperatureAtCricondenbar, double cricondentherm,
    double pressureAtCricondentherm, boolean usedEnvelopeTrace) {
  /**
   * Solve on a detached fluid so a failed attempt cannot change the feed.
   *
   * @param fluid original mixture
   * @return stationary points with consistent ordering
   */
  static EnvelopeExtrema calculate(SystemInterface fluid) {
    SystemInterface work = fluid.clone();
    work.init(0);
    EnvelopeExtrema direct = searchDirectly(work);
    if (direct != null) {
      return direct;
    }
    ThermodynamicOperations ops = new ThermodynamicOperations(work);
    ThermodynamicOperations trace = new ThermodynamicOperations(fluid.clone());
    trace.calcPTphaseEnvelope();
    double[] bar = trace.get("cricondenbar").clone();
    double[] therm = trace.get("cricondentherm").clone();
    // An envelope without water, methanol or glycol has no equilibrium with the whole feed to refine against. The trace
    // has already converged its extrema.
    if (!((PTPhaseEnvelopeMichelsen) trace.getOperation()).isAqueousDewLineSeparated()) {
      ops.calcCricoP(bar, trace.get("cricondenbarX"), trace.get("cricondenbarY"));
      ops.calcCricoT(therm, trace.get("cricondenthermX"), trace.get("cricondenthermY"));
    }
    if (!ordered(bar, therm)) {
      throw new IllegalStateException("Inconsistent phase-envelope maxima");
    }
    return new EnvelopeExtrema(bar[1], bar[0], therm[0], therm[1], true);
  }

  /**
   * Solve on a detached fluid without the envelope trace, which can take seconds for a fluid with many components.
   *
   * @param fluid original mixture
   * @return stationary points with consistent ordering, or null when the direct search fails
   */
  static EnvelopeExtrema calculateWithoutTrace(SystemInterface fluid) {
    SystemInterface work = fluid.clone();
    work.init(0);
    return searchDirectly(work);
  }

  /**
   * Search for both maxima from estimates based on the weighted critical point.
   *
   * @param work detached, initialized mixture
   * @return stationary points with consistent ordering, or null when no estimate leads to a consistent pair
   */
  private static EnvelopeExtrema searchDirectly(SystemInterface work) {
    double tc = 0.0;
    double pc = 0.0;
    double maxZ = 0.0;
    int active = 0;
    for (int i = 0; i < work.getNumberOfComponents(); i++) {
      ComponentInterface c = work.getComponent(i);
      if (c.getz() > 0.0) {
        active++;
        tc += c.getz() * c.getTC();
        pc += c.getz() * c.getPC();
        maxZ = Math.max(maxZ, c.getz());
      }
    }
    if (active < 2) {
      throw new IllegalArgumentException("Envelope extrema require at least two active components");
    }
    ThermodynamicOperations ops = new ThermodynamicOperations(work);
    double spread = wilsonDewTemperature(work, pc) - tc;
    double[] bar = pressureMaximum(ops, tc, pc, spread, maxZ > 0.6);
    if (bar != null) {
      double[] therm = attempt(ops, tc + 0.78 * spread, 1.1 * pc, true, false);
      if (therm == null) {
        therm = attempt(ops, tc + 0.25 * spread, 1.04 * pc, true, false);
      }
      if (therm != null && ordered(bar, therm)) {
        return new EnvelopeExtrema(bar[1], bar[0], therm[0], therm[1], false);
      }
    }
    return null;
  }

  /**
   * Check that each maximum bounds the other point.
   *
   * @param bar pressure maximum
   * @param therm temperature maximum
   * @return whether the pair is finite, positive and ordered
   */
  private static boolean ordered(double[] bar, double[] therm) {
    return bar[1] >= therm[1] && therm[0] >= bar[0] && Double.isFinite(bar[1]) && Double.isFinite(therm[0])
        && bar[0] > 0.0 && therm[1] > 0.0;
  }

  /**
   * Try both bulk phases with bounded retries. Pressure predictors use bara per kelvin of spread.
   *
   * @param ops operations on the detached fluid
   * @param tc weighted critical temperature in K
   * @param pc weighted critical pressure in bara
   * @param spread Wilson dew temperature minus tc in K
   * @param dewFirst whether to try bulk vapor first
   * @return pressure maximum or null when all seeds fail
   */
  private static double[] pressureMaximum(ThermodynamicOperations ops, double tc, double pc, double spread,
      boolean dewFirst) {
    for (int branch = 0; branch < 2; branch++) {
      boolean dew = branch == 0 ? dewFirst : !dewFirst;
      double[] point = attempt(ops, tc + 0.48 * spread, pc + 0.62 * spread, dew, true);
      if (point != null) {
        return point;
      }
      if (spread < 50.0) {
        point = attempt(ops, tc + 0.55 * spread, pc + 0.7 * spread, dew, true);
        if (point != null) {
          return point;
        }
      }
      double fraction = dew ? 0.25 : 0.75;
      point = attempt(ops, tc + fraction * spread, pc + (dew ? 0.25 : 0.6) * spread, dew, true);
      if (point != null) {
        return point;
      }
    }
    return null;
  }

  /**
   * Correct one local predictor.
   *
   * @param ops detached operations
   * @param temperature seed in K
   * @param pressure seed in bara
   * @param dew whether to start with bulk vapor
   * @param maxPressure whether to maximize pressure
   * @return corrected point or null on numerical failure
   */
  private static double[] attempt(ThermodynamicOperations ops, double temperature, double pressure, boolean dew,
      boolean maxPressure) {
    double[] point = {temperature, pressure};
    try {
      if (maxPressure) {
        ops.calcCricoP(point, dew);
      } else {
        ops.calcCricoT(point, dew);
      }
      return point;
    } catch (IllegalStateException | IllegalArgumentException | LinearAlgebraException failure) {
      // A singular tangent or collapsed tie line invalidates this seed only.
      return null;
    }
  }

  /**
   * Estimate a dew temperature by bisection on the Wilson phase sum without EOS calls.
   *
   * @param fluid initialized mixture
   * @param pressure weighted critical pressure in bara
   * @return estimated temperature in K
   */
  private static double wilsonDewTemperature(SystemInterface fluid, double pressure) {
    double low = 20.0;
    double high = 1500.0;
    for (int step = 0; step < 20; step++) {
      double temperature = 0.5 * (low + high);
      double sum = 0.0;
      for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
        ComponentInterface c = fluid.getComponent(i);
        if (c.getz() > 0.0) {
          sum += c.getz() * pressure / c.getPC()
              * Math.exp(5.373 * (1.0 + c.getAcentricFactor()) * (c.getTC() / temperature - 1.0));
        }
      }
      if (sum > 1.0) {
        low = temperature;
      } else {
        high = temperature;
      }
    }
    return 0.5 * (low + high);
  }
}

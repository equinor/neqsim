package neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops;

import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.saturationops.BubblePointTemperatureNoDer;
import neqsim.thermodynamicoperations.flashops.saturationops.ConstantDutyTemperatureFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.DewPointTemperatureFlash;
import neqsim.util.exception.IsNaNException;

/**
 * Finds the first point of a phase envelope trace.
 *
 * <p>
 * The trace follows equal fugacities, also where the fluid is not stable. At the low start pressure a fluid with a
 * heavy tail can split into two liquids before the first gas forms, so that no stable bubble point exists. The ordinary
 * bubble and dew temperature calls refuse such a point, but the trace needs it.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class EnvelopeStartPoint {
  /** Not used. */
  private EnvelopeStartPoint() {
  }

  /**
   * Solve the bubble or dew temperature at the pressure of the fluid without a stability check.
   *
   * @param system fluid with pressure and start temperature; receives the solution
   * @param bubble true for the bubble point, false for the dew point
   * @throws IsNaNException if no solution is found
   */
  static void solve(SystemInterface system, boolean bubble) throws IsNaNException {
    if (system.getPhase(0).getNumberOfComponents() == 1) {
      ThermodynamicOperations operations = new ThermodynamicOperations(system);
      if (bubble) {
        operations.bubblePointTemperatureFlash();
      } else {
        operations.dewPointTemperatureFlash();
      }
      return;
    }
    ConstantDutyTemperatureFlash solver = bubble ? new BubblePointTemperatureNoDer(system, false)
        : new DewPointTemperatureFlash(system, false);
    solver.run();
    if (!Double.isFinite(system.getTemperature()) || system.getTemperature() <= 0.0 || solver.isSuperCritical()) {
      throw new IsNaNException("EnvelopeStartPoint", "solve", "No start point found for the phase envelope");
    }
  }
}

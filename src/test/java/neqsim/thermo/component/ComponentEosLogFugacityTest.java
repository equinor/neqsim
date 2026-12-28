package neqsim.thermo.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseSrkEos;

/**
 * Checks the logarithm of a fugacity coefficient that is too small for double precision.
 *
 * @author NeqSim
 * @version 1.0
 */
class ComponentEosLogFugacityTest extends neqsim.NeqSimTest {
  /**
   * Evaluate a component whose equation of state gives a fixed logarithmic fugacity coefficient.
   *
   * @param name component name
   * @param logFugacity value given by the equation of state
   * @return value returned to a flash
   */
  private static double evaluate(String name, double logFugacity) {
    ComponentSrk component = new ComponentSrk(name, 1.0, 1.0, 0) {
      private static final long serialVersionUID = 1L;

      @Override
      public double dFdN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
        return logFugacity;
      }
    };
    // At the ideal gas volume the compressibility term is zero.
    PhaseInterface phase = new PhaseSrkEos();
    phase.setTemperature(300.0);
    phase.setPressure(1.0);
    phase.setMolarVolume(ThermodynamicConstantsInterface.R * 300.0);
    component.fugcoef(phase);
    return component.getLogFugacityCoefficient();
  }

  /** An ion keeps its value. A neutral species gives negative infinity, which the stability tests use to skip it. */
  @Test
  void onlyIonsKeepTheLogarithmAfterUnderflow() {
    assertEquals(-800.0, evaluate("Ca++", -800.0), 0.0);
    assertEquals(Double.NEGATIVE_INFINITY, evaluate("nC12", -800.0), 0.0);
    assertEquals(-5.0, evaluate("Ca++", -5.0), 1.0e-14);
    assertEquals(-5.0, evaluate("nC12", -5.0), 1.0e-14);
  }
}

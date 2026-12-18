package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemAmmoniaEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Tests the ammonia viscosity correlation. */
public class PhaseAmmoniaViscosityTest {
  @Test
  public void testGasViscosityAt5bar20C() {
    PhaseAmmoniaEos phase = new PhaseAmmoniaEos();
    phase.setTemperature(293.15);
    phase.setPressure(5.0);
    phase.setType(PhaseType.GAS);
    double visc = phase.getViscosity();
    assertEquals(9.795936875e-6, visc, 1e-10);
  }

  @Test
  public void testLiquidViscosityAt10bar20C() {
    PhaseAmmoniaEos phase = new PhaseAmmoniaEos();
    phase.setTemperature(293.15);
    phase.setPressure(10.0);
    phase.setType(PhaseType.LIQUID);
    double visc = phase.getViscosity();
    // Monogenidou et al. (2018) evaluated with HEOS ammonia in CoolProp 8.1.0.
    assertEquals(1.3385052065192882e-4, visc, 1.0e-9);
  }

  /** Compare to Table 7 of Monogenidou et al. (2018), in microPascal seconds, rounded to 0.01. */
  @Test
  void referenceLiquidAndVapor() {
    assertViscosity(200.0, 1.0, 516.21, 0.04);
    assertViscosity(300.0, 1.0, 10.16, 0.01);
    assertViscosity(600.0, 1.0, 21.43, 0.01);
    assertViscosity(700.0, 1.0, 24.92, 0.01);
    assertViscosity(300.0, 100.0, 132.88, 0.02);
  }

  /** Compare with CoolProp 8.1 HEOS. The last point tests extrapolation beyond the 725 K limit. */
  @Test
  void superheatedVaporAtThirtyBar() {
    assertViscosity(400.0, 30.0, 13.9367, 0.001);
    assertViscosity(500.0, 30.0, 17.9128, 0.001);
    assertViscosity(600.0, 30.0, 21.6522, 0.001);
    assertViscosity(700.0, 30.0, 25.1448, 0.001);
    assertViscosity(773.15, 30.0, 27.5411, 0.001);
  }

  /**
   * Exercise the public flash and phase viscosity paths.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param expected reference viscosity in microPascal seconds
   * @param tolerance absolute tolerance in microPascal seconds
   */
  private void assertViscosity(double temperature, double pressure, double expected, double tolerance) {
    SystemAmmoniaEos system = new SystemAmmoniaEos(temperature, pressure);
    new ThermodynamicOperations(system).TPflash();
    system.initProperties();
    assertEquals(expected, 1.0e6 * system.getPhase(0).getViscosity("kg/msec"), tolerance);
  }
}

package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemAmmoniaEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * TP flashes with the ammonia reference equation of state must return the physical density root and a matching phase
 * label over the fluid region, including compressed liquid and states close to the critical temperature.
 */
class AmmoniaDensityRootTest {
  /** Critical temperature of the reference equation in K. */
  private static final double CRITICAL_TEMPERATURE = 405.56;

  /** Critical mass density of the reference equation in kg/m3. */
  private static final double CRITICAL_DENSITY = 233.25;

  /**
   * Flash ammonia at a specified temperature and pressure.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return the flashed system with initialized properties
   */
  private static SystemAmmoniaEos flash(double temperature, double pressure) {
    SystemAmmoniaEos system = new SystemAmmoniaEos(temperature, pressure);
    new ThermodynamicOperations(system).TPflash();
    system.initProperties();
    return system;
  }

  /**
   * Density, entropy and phase label are compared with independent reference values calculated with CoolProp 8.1.0,
   * which implements the same reference equation. The states cover compressed liquid, dense supercritical fluid, vapour
   * just below the critical temperature and superheated vapour.
   */
  @Test
  void tpFlashMatchesReferenceValues() {
    // temperature K, pressure bara, density kg/m3, entropy J/(kg K), 1.0 for liquid below the critical temperature
    double[][] cases = {{230.0, 20.0, 694.476657, 704.1406, 1.0}, {260.0, 100.0, 661.922724, 1229.5247, 1.0},
        {220.0, 200.0, 713.643844, 467.6119, 1.0}, {300.0, 50.0, 603.949689, 1904.6109, 1.0},
        {400.0, 120.0, 382.638601, 3494.1894, 1.0}, {300.0, 1.0, 0.689759, 7104.9732, 0.0},
        {387.15, 2.0, 1.066412, 7322.9531, 0.0}, {405.15, 1.0, 0.507229, 7769.9765, 0.0},
        {450.0, 50.0, 25.830809, 5947.6223, 0.0}, {420.0, 200.0, 372.399634, 3665.4304, 0.0}};
    for (double[] c : cases) {
      SystemAmmoniaEos system = flash(c[0], c[1]);
      String state = "T=" + c[0] + " K, P=" + c[1] + " bara";
      assertEquals(1, system.getNumberOfPhases(), state);
      assertEquals(c[2], system.getDensity("kg/m3"), c[2] * 1.0e-4, state);
      assertEquals(c[3], system.getEntropy("J/kgK"), 1.0, state);
      if (c[0] < CRITICAL_TEMPERATURE) {
        PhaseType expected = c[4] > 0.5 ? PhaseType.LIQUID : PhaseType.GAS;
        assertEquals(expected, system.getPhase(0).getType(), state);
      }
    }
  }

  /**
   * Along isobars from 0.5 to 500 bara every flash must give a finite positive density and an entropy that increases
   * with temperature, and the phase label below the critical temperature must match the side of the critical density.
   */
  @Test
  void isobarsAreFiniteMonotoneAndConsistentlyLabelled() {
    double[] pressures = {0.5, 1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0, 500.0};
    for (double pressure : pressures) {
      double previousEntropy = Double.NEGATIVE_INFINITY;
      for (double temperature = 213.15; temperature <= 573.15; temperature += 3.0) {
        SystemAmmoniaEos system = flash(temperature, pressure);
        String state = "T=" + temperature + " K, P=" + pressure + " bara";
        double density = system.getDensity("kg/m3");
        double entropy = system.getEntropy("J/kgK");
        assertTrue(density > 0.0 && !Double.isInfinite(density), state + " density " + density);
        assertTrue(!Double.isNaN(entropy) && !Double.isInfinite(entropy), state + " entropy " + entropy);
        assertTrue(entropy > previousEntropy, state + " entropy " + entropy + " after " + previousEntropy);
        previousEntropy = entropy;
        if (temperature < CRITICAL_TEMPERATURE) {
          PhaseType expected = density > CRITICAL_DENSITY ? PhaseType.LIQUID : PhaseType.GAS;
          assertEquals(expected, system.getPhase(0).getType(), state);
        }
      }
    }
  }

  /**
   * A phase that is asked for a branch that does not exist at the specified pressure must return the root of the
   * existing branch instead of a density from the unstable region.
   */
  @Test
  void requestedBranchWithoutRootFallsBackToTheExistingRoot() {
    SystemAmmoniaEos compressed = new SystemAmmoniaEos(230.0, 100.0);
    compressed.setNumberOfPhases(1);
    compressed.setMaxNumberOfPhases(1);
    compressed.setForcePhaseTypes(true);
    compressed.init(0);
    compressed.setPhaseType(0, PhaseType.GAS);
    compressed.init(3);
    assertTrue(compressed.getPhase(0).getDensity() > 2.5 * CRITICAL_DENSITY, "vapour request above spinodal pressure");
    assertEquals(PhaseType.LIQUID, ((PhaseAmmoniaEos) compressed.getPhase(0)).getDensityRootType());

    SystemAmmoniaEos superheated = new SystemAmmoniaEos(378.15, 0.5);
    superheated.setNumberOfPhases(1);
    superheated.setMaxNumberOfPhases(1);
    superheated.setForcePhaseTypes(true);
    superheated.init(0);
    superheated.setPhaseType(0, PhaseType.LIQUID);
    superheated.init(3);
    double density = superheated.getPhase(0).getDensity();
    assertTrue(density > 0.0 && density < 1.0, "liquid request below spinodal pressure gave " + density);
    assertEquals(PhaseType.GAS, ((PhaseAmmoniaEos) superheated.getPhase(0)).getDensityRootType());
  }
}

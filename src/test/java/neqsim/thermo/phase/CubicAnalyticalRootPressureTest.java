package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.lang.reflect.Method;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks published polynomial roots and physical pressure closure for the cubic EOS fallback.
 *
 * <p>
 * The polynomial examples come from section 3 and footnote 17 of
 * <a href="https://www.nickalls.org/dick/papers/maths/cubic1993.pdf">Nickalls (1993), revised paper</a>, and sections 9
 * and 10 of <a href="https://people.eecs.berkeley.edu/~wkahan/Math128/Cubic.pdf#page=16">Kahan (1986)</a>.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class CubicAnalyticalRootPressureTest {
  /**
   * Checks requested cubic roots at three inventory scales without relying on a flash phase-count label.
   *
   * @param pr whether to use PR
   * @param component pure component
   * @param temperature temperature in kelvin
   * @throws Exception if the cubic fallback fails
   */
  @ParameterizedTest
  @CsvSource({"false,water,373.15", "false,CO2,280", "false,methane,150", "false,nC16,350", "true,water,373.15",
      "true,CO2,280", "true,methane,150", "true,nC16,350"})
  void selectedRootsSatisfyPressureAndExcludedVolume(boolean pr, String component, double temperature)
      throws Exception {
    for (double amount : new double[] {1.0e-6, 1.0, 1000.0}) {
      for (double pressure : new double[] {1.0e-10, 1.0e-8, 1.0e-6, 1.0e-4, 0.01, 1.0, 50.0, 200.0}) {
        SystemInterface fluid = pr ? new SystemPrEos(temperature, pressure) : new SystemSrkEos(temperature, pressure);
        fluid.addComponent(component, amount);
        fluid.setMixingRule(2);
        fluid.init(3);
        PhaseEos phase = (PhaseEos) fluid.getPhase(0);
        double gasVolume = phase.molarVolumeAnalytical(pressure, temperature, PhaseType.GAS);
        assertPhysicalRoot(phase, pressure);
        double liquidVolume = phase.molarVolumeAnalytical(pressure, temperature, PhaseType.LIQUID);
        assertPhysicalRoot(phase, pressure);
        assertTrue(liquidVolume <= gasVolume, "requested roots must retain their volume order");
        for (PhaseType requested : new PhaseType[] {PhaseType.GAS, PhaseType.LIQUID}) {
          fluid.setForceSinglePhase(requested);
          fluid.init(3);
          assertPhysicalRoot((PhaseEos) fluid.getPhase(0), pressure);
        }
        if (!"CO2".equals(component) && pressure <= 0.01) {
          assertTrue(gasVolume > 1000.0 * liquidVolume,
              "the low-pressure metastable liquid root must not disappear through cancellation");
        }
      }
    }
  }

  /**
   * Checks the three distinct roots of {@code z^3 - 7*z^2 + 14*z - 8 = 0} from Nickalls (1993), section 3.
   *
   * @throws ReflectiveOperationException if the private solver cannot be invoked
   */
  @Test
  void returnsThreeDistinctRealRoots() throws ReflectiveOperationException {
    assertPublishedRoots(-7.0, 14.0, -8.0, 1.0, 2.0, 4.0);
  }

  /**
   * Checks the sole real root of {@code z^3 - 3*z - 52 = 0} from footnote 17 of the revised Nickalls (1993) paper.
   *
   * @throws ReflectiveOperationException if the private solver cannot be invoked
   */
  @Test
  void returnsOneRealRootAndTwoNaNs() throws ReflectiveOperationException {
    assertPublishedRoots(0.0, -3.0, -52.0, 4.0, Double.NaN, Double.NaN);
  }

  /**
   * Checks the zero root of {@code z^3 - 3*z^2 + 2*z = 0} from Kahan (1986), section 9, p. 16.
   *
   * @throws ReflectiveOperationException if the private solver cannot be invoked
   */
  @Test
  void preservesExactZeroRoot() throws ReflectiveOperationException {
    assertPublishedRoots(-3.0, 2.0, 0.0, 0.0, 1.0, 2.0);
  }

  /**
   * Checks the double root of {@code (z + 1)*(z - 1)^2 = 0} from Kahan (1986), section 9, p. 16.
   *
   * @throws ReflectiveOperationException if the private solver cannot be invoked
   */
  @Test
  void preservesDoubleRootMultiplicity() throws ReflectiveOperationException {
    assertPublishedRoots(-1.0, -1.0, 1.0, -1.0, 1.0, 1.0);
  }

  /**
   * Checks {@code (z - 8)*(z - 1)^2 = 0}, where rounding makes the Cardano radicand slightly positive.
   *
   * @throws ReflectiveOperationException if the private solver cannot be invoked
   */
  @Test
  void preservesDoubleRootWhenRadicandRoundsPositive() throws ReflectiveOperationException {
    assertPublishedRoots(-10.0, 17.0, -8.0, 1.0, 1.0, 8.0);
  }

  /**
   * Checks the triple root of {@code (z + 1)^3 = 0} from Kahan (1986), section 9, p. 16.
   *
   * @throws ReflectiveOperationException if the private solver cannot be invoked
   */
  @Test
  void preservesTripleRootMultiplicity() throws ReflectiveOperationException {
    assertPublishedRoots(3.0, 3.0, 1.0, -1.0, -1.0, -1.0);
  }

  /**
   * Checks the separated roots of {@code (z + 2)*(z - 1)*(z - 8e9) = 0} from Kahan (1986), section 10, p. 17.
   *
   * @throws ReflectiveOperationException if the private solver cannot be invoked
   */
  @Test
  void recoversWidelySeparatedRealRoots() throws ReflectiveOperationException {
    assertPublishedRoots(-7_999_999_999.0, -8_000_000_002.0, 1.6e10, -2.0, 1.0, 8.0e9);
  }

  /**
   * Checks the tiny nonzero root of {@code z^3 - 3*z^2 + 2*z + 2.34e-89 = 0} from Kahan (1986), section 10, p. 17.
   *
   * @throws ReflectiveOperationException if the private solver cannot be invoked
   */
  @Test
  void preservesTinyNonzeroRoot() throws ReflectiveOperationException {
    assertPublishedRoots(-3.0, 2.0, 2.34e-89, -1.17e-89, 1.0, 2.0);
  }

  /**
   * Checks the sole real root of {@code z^3 - 30*z^2 + 299*z - t = 0} from Kahan (1986), section 9, p. 16.
   *
   * @throws ReflectiveOperationException if the private solver cannot be invoked
   */
  @Test
  void recoversSingleRealRootNearZero() throws ReflectiveOperationException {
    double t = 1.0e-20;
    // The higher-order terms are negligible at double precision for this root.
    assertPublishedRoots(-30.0, 299.0, -t, t / 299.0, Double.NaN, Double.NaN);
  }

  /**
   * Checks {@code (z - r)*(z^2 - 30*z + 299) = 0} with a small real root that needs Newton refinement.
   *
   * @throws ReflectiveOperationException if the private solver cannot be invoked
   */
  @Test
  void refinesSingleRealRootNearZeroWhenLinearApproximationIsInsufficient() throws ReflectiveOperationException {
    double root = 0x1.0p-34;
    assertPublishedRoots(-30.0 - root, 299.0 + 30.0 * root, -299.0 * root, root, Double.NaN, Double.NaN);
  }

  /**
   * Compares the returned roots with the reference values in ascending order, with NaNs last.
   *
   * @param c2 quadratic coefficient of the monic cubic
   * @param c1 linear coefficient of the monic cubic
   * @param c0 constant coefficient of the monic cubic
   * @param expectedRoots sorted expected roots including NaNs
   * @throws ReflectiveOperationException if the private solver cannot be invoked
   */
  private static void assertPublishedRoots(double c2, double c1, double c0, double... expectedRoots)
      throws ReflectiveOperationException {
    Method solveCubic = PhaseEos.class.getDeclaredMethod("solveCubic", double.class, double.class, double.class);
    solveCubic.setAccessible(true);
    double[] roots = (double[]) solveCubic.invoke(new PhaseSrkEos(), c2, c1, c0);
    Arrays.sort(roots);

    assertEquals(expectedRoots.length, roots.length);
    for (int i = 0; i < expectedRoots.length; i++) {
      double expectedRoot = expectedRoots[i];
      // A relative tolerance makes replacing the tiny nonzero root with zero fail.
      double tolerance = Double.isNaN(expectedRoot) ? 0.0 : 1.0e-12 * Math.abs(expectedRoot);
      assertEquals(expectedRoot, roots[i], tolerance, "sorted root " + (i + 1));
    }
  }

  /**
   * Checks pressure and mechanical stability independently of the cubic polynomial.
   *
   * @param phase phase whose volume was just set by the fallback
   * @param pressure requested pressure in bara
   */
  private static void assertPhysicalRoot(PhaseEos phase, double pressure) {
    assertTrue(Double.isFinite(phase.getMolarVolume()) && phase.getMolarVolume() > phase.getb());
    assertEquals(pressure, phase.calcPressure(), 1.0e-8 * Math.max(1.0, pressure));
    assertTrue(phase.calcPressuredV() < 0.0, "the selected endpoint root must be mechanically stable");
  }
}

package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.math.BigDecimal;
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
   */
  @Test
  void returnsThreeDistinctRealRoots() {
    assertPublishedRoots(-7.0, 14.0, -8.0, 1.0, 2.0, 4.0);
  }

  /**
   * Checks the sole real root of {@code z^3 - 3*z - 52 = 0} from footnote 17 of the revised Nickalls (1993) paper.
   */
  @Test
  void returnsOneRealRootAndTwoNaNs() {
    assertPublishedRoots(0.0, -3.0, -52.0, 4.0, Double.NaN, Double.NaN);
  }

  /**
   * Checks that zero is returned exactly when {@code z*(z^2 - 30*z + 299) = 0} has no other real roots.
   */
  @Test
  void preservesExactZeroAsOnlyRealRoot() {
    assertPublishedRoots(-30.0, 299.0, 0.0, 0.0, Double.NaN, Double.NaN);
  }

  /**
   * Checks the zero root of {@code z^3 - 3*z^2 + 2*z = 0} from Kahan (1986), section 9, p. 16.
   */
  @Test
  void preservesExactZeroRoot() {
    assertPublishedRoots(-3.0, 2.0, 0.0, 0.0, 1.0, 2.0);
  }

  /**
   * Checks the double root of {@code (z + 1)*(z - 1)^2 = 0} from Kahan (1986), section 9, p. 16.
   */
  @Test
  void preservesDoubleRootMultiplicity() {
    assertPublishedRoots(-1.0, -1.0, 1.0, -1.0, 1.0, 1.0);
  }

  /**
   * Checks {@code (z - 8)*(z - 1)^2 = 0}, where rounding makes the Cardano radicand slightly positive.
   */
  @Test
  void preservesDoubleRootWhenRadicandRoundsPositive() {
    assertPublishedRoots(-10.0, 17.0, -8.0, 1.0, 1.0, 8.0);
  }

  /**
   * Checks the triple root of {@code (z + 1)^3 = 0} from Kahan (1986), section 9, p. 16.
   */
  @Test
  void preservesTripleRootMultiplicity() {
    assertPublishedRoots(3.0, 3.0, 1.0, -1.0, -1.0, -1.0);
  }

  /**
   * Checks the separated roots of {@code (z + 2)*(z - 1)*(z - 8e9) = 0} from Kahan (1986), section 10, p. 17.
   */
  @Test
  void recoversWidelySeparatedRealRoots() {
    assertPublishedRoots(-7_999_999_999.0, -8_000_000_002.0, 1.6e10, -2.0, 1.0, 8.0e9);
  }

  /**
   * Checks the tiny nonzero root of {@code z^3 - 3*z^2 + 2*z + 2.34e-89 = 0} from Kahan (1986), section 10, p. 17.
   */
  @Test
  void preservesTinyNonzeroRoot() {
    assertPublishedRoots(-3.0, 2.0, 2.34e-89, -1.17e-89, 1.0, 2.0);
  }

  /**
   * Checks the sole real root of {@code z^3 - 30*z^2 + 299*z - t = 0} from Kahan (1986), section 9, p. 16.
   */
  @Test
  void recoversSingleRealRootNearZero() {
    double t = 1.0e-20;
    // The higher-order terms are negligible at double precision for this root.
    assertPublishedRoots(-30.0, 299.0, -t, t / 299.0, Double.NaN, Double.NaN);
  }

  /**
   * Checks {@code (z - r)*(z^2 - 30*z + 299) = 0} with a small real root that needs Newton refinement.
   */
  @Test
  void refinesSingleRealRootNearZeroWhenLinearApproximationIsInsufficient() {
    double root = 0x1.0p-34;
    assertPublishedRoots(-30.0 - root, 299.0 + 30.0 * root, -299.0 * root, root, Double.NaN, Double.NaN);
  }

  /**
   * Checks the exact represented root count around ten SRK and PR spinodal boundaries.
   *
   * <p>
   * Each boundary contributes 511 consecutive binary64 attraction parameters. The reference discriminant uses the exact
   * binary coefficients, so the check distinguishes a numerical root-selection failure from a change in EOS parameters
   * or model assumptions.
   */
  @Test
  void retainsRepresentedEosRootsAcrossSpinodalBoundaries() {
    int checked = 0;
    for (boolean pr : new boolean[] {false, true}) {
      for (double b : new double[] {0x1.0p-7, 0x1.0p-6, 0x1.0p-5, 0x1.0p-4, 0x1.0p-3}) {
        double attraction = locateDiscriminantTransition(pr, b);
        for (int i = 0; i < 255; i++) {
          attraction = Math.nextDown(attraction);
        }
        for (int i = 0; i < 511; i++) {
          if (i > 0) {
            attraction = Math.nextUp(attraction);
          }
          double[] coefficients = eosCoefficients(pr, attraction, b);
          int discriminantSign = exactDiscriminantSign(coefficients);
          double[] roots = PhaseEos.solveMonicCubic(coefficients[0], coefficients[1], coefficients[2]);
          long realRoots = Arrays.stream(roots).filter(Double::isFinite).count();
          assertEquals(discriminantSign < 0 ? 1 : 3, realRoots, "represented polynomial root count");
          for (double root : roots) {
            if (Double.isFinite(root)) {
              double residual = ((root + coefficients[0]) * root + coefficients[1]) * root + coefficients[2];
              double scale = ((Math.abs(root) + Math.abs(coefficients[0])) * Math.abs(root) + Math.abs(coefficients[1]))
                  * Math.abs(root) + Math.abs(coefficients[2]);
              assertTrue(Math.abs(residual) <= 1.0e-11 * scale, "represented polynomial residual");
            }
          }
          checked++;
        }
      }
    }
    assertEquals(5110, checked);
  }

  /** Finds the lower binary64 attraction coefficient adjacent to a discriminant sign change. */
  private static double locateDiscriminantTransition(boolean pr, double b) {
    double previousAttraction = 0.0;
    int previousSign = exactDiscriminantSign(eosCoefficients(pr, previousAttraction, b));
    for (int i = 1; i <= 20000; i++) {
      double attraction = 2.0 * i / 20000.0;
      int sign = exactDiscriminantSign(eosCoefficients(pr, attraction, b));
      if (sign != previousSign) {
        double lower = previousAttraction;
        double upper = attraction;
        for (int iteration = 0; iteration < 80; iteration++) {
          double middle = 0.5 * (lower + upper);
          if (exactDiscriminantSign(eosCoefficients(pr, middle, b)) == previousSign) {
            lower = middle;
          } else {
            upper = middle;
          }
        }
        return lower;
      }
      previousAttraction = attraction;
      previousSign = sign;
    }
    throw new AssertionError("no discriminant transition");
  }

  /** Returns the SRK or PR compressibility-polynomial coefficients for reduced attraction and covolume. */
  private static double[] eosCoefficients(boolean pr, double attraction, double b) {
    if (pr) {
      return new double[] {b - 1.0, attraction - 2.0 * b - 3.0 * b * b, b * b * (1.0 + b) - attraction * b};
    }
    return new double[] {-1.0, attraction - b - b * b, -attraction * b};
  }

  /** Returns the exact sign of the discriminant of the represented monic cubic. */
  private static int exactDiscriminantSign(double[] coefficients) {
    BigDecimal c2 = new BigDecimal(coefficients[0]);
    BigDecimal c1 = new BigDecimal(coefficients[1]);
    BigDecimal c0 = new BigDecimal(coefficients[2]);
    BigDecimal c2Squared = c2.multiply(c2);
    return c2Squared.multiply(c1.multiply(c1)).subtract(c1.multiply(c1).multiply(c1).multiply(BigDecimal.valueOf(4)))
        .subtract(c2Squared.multiply(c2).multiply(c0).multiply(BigDecimal.valueOf(4)))
        .subtract(c0.multiply(c0).multiply(BigDecimal.valueOf(27)))
        .add(c2.multiply(c1).multiply(c0).multiply(BigDecimal.valueOf(18))).signum();
  }

  /**
   * Compares the returned roots with the reference values in ascending order, with NaNs last.
   *
   * @param c2 quadratic coefficient of the monic cubic
   * @param c1 linear coefficient of the monic cubic
   * @param c0 constant coefficient of the monic cubic
   * @param expectedRoots sorted expected roots including NaNs
   */
  private static void assertPublishedRoots(double c2, double c1, double c0, double... expectedRoots) {
    double[] roots = PhaseEos.solveMonicCubic(c2, c1, c0);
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

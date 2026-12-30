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
    // Reflect Kahan's roots about zero. The largest is now zero, so dividing by it would lose the other two.
    assertPublishedRoots(3.0, 2.0, 0.0, -2.0, -1.0, 0.0);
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
   * Checks the exact represented root count around ten SRK and PR algebraic discriminant transitions.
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

  /**
   * Checks the actual gas and liquid requests against independently solved PR and SRK cubics. The propane example uses
   * the unrounded PR76 parameters from Monroy-Loperena (2026),
   * <a href="https://doi.org/10.1016/j.nxcen.2026.100054">Appendix C</a>, reproduced from the given T, P, critical
   * constants and acentric factor. The other dimensionless inputs deliberately put two algebraic roots below B,
   * including a positive PR root. References use 90-digit mpmath polyroots on the binary64 coefficients from
   * phaseCoefficients, with 160 extra bits. Only the outer admissible roots are requested.
   */
  @Test
  void choosesOnlyTheOuterRootsAboveTheCovolume() {
    PhasePrEos pr = new PhasePrEos();
    double attraction = 0.3343238101789503;
    double covolume = 0.04022551200564972;
    assertEquals(0.06043826615393074, pr.selectCubicZ(attraction, covolume, PhaseType.LIQUID), 1.0e-14);
    assertEquals(0.5364852820138996, pr.selectCubicZ(attraction, covolume, PhaseType.GAS), 1.0e-14);

    // At A=0.01 and B=0.125 the second PR root is positive (0.049787), but its volume is below b.
    PhaseSrkEos srk = new PhaseSrkEos();
    for (PhaseType request : new PhaseType[] {PhaseType.LIQUID, PhaseType.GAS}) {
      assertEquals(1.1184421863544033, pr.selectCubicZ(0.01, 0.125, request), 1.0e-14);
      assertEquals(1.1178537159317245, srk.selectCubicZ(0.01, 0.125, request), 1.0e-14);
    }
  }

  /**
   * Exercises the two opposite count errors found by sweeping 32 adjacent binary64 values on either side of a vapour
   * spinodal. The reference is the exact discriminant of the stored coefficients, not a rounded Cardano radicand. These
   * dimensionless PR inputs use the operation order of {@link PhaseEos#molarVolumeAnalytical}.
   *
   * @param b reduced covolume
   * @param attraction reduced attraction
   * @param sign expected polynomial discriminant sign
   */
  @ParameterizedTest
  @CsvSource({"0.0625,0.40456726320958225,-1", "0.075,0.44653492308056036,1"})
  void distinguishesVapourRootsWhenDepressedCoefficientsCancel(double b, double attraction, int sign) {
    PhaseEos phase = new PhasePrEos();
    double[] coefficients = phaseCoefficients(phase, attraction, b);
    assertEquals(sign, exactDiscriminantSign(coefficients));
    assertSpinodalRoots(phase, attraction, b);
  }

  /**
   * After factoring Z out, both quadratic discriminants round to zero in a direct binary64 subtraction. In
   * <a href="https://people.eecs.berkeley.edu/~wkahan/Math128/Cubic.pdf#page=6">Kahan (1986), p. 6, QDRTC</a>, the sign
   * of DISC(1, -c2/2, c1) selects the branch. These test inputs have opposite exact signs. The real pair was computed
   * from the stored coefficients with mpmath at 90 decimal digits.
   */
  @Test
  void distinguishesQuadraticBranchesAfterFactoringZeroRoot() {
    assertEquals(-1, exactDiscriminantSign(new double[] {-0.95, 0.225625, 0.0}));
    assertPublishedRoots(-0.95, 0.225625, 0.0, 0.0, Double.NaN, Double.NaN);

    assertEquals(1, exactDiscriminantSign(new double[] {-0.99, 0.245025, 0.0}));
    assertPublishedRoots(-0.99, 0.245025, 0.0, 0.0, 0.4949999983273488, 0.4950000016726512);
  }

  /**
   * Checks forward accuracy for two resolvable pairs that collapse to duplicates in binary64 backward deflation. The
   * inputs come from the lower physical spinodal windows below. Reference Z values were computed with mpmath polyroots
   * at 80 decimal digits, using 200 extra bits and the exact binary64 values of the coefficients returned by
   * phaseCoefficients. Each reference is rounded to binary64 only after solving.
   */
  @Test
  void retainsSeparatedRootsWhenQuadraticDiscriminantRoundsToZero() {
    double[] pr = phaseCoefficients(new PhasePrEos(), 0.44483527825688207, 0.075);
    assertEquals(1, exactDiscriminantSign(pr));
    assertPublishedRoots(pr[0], pr[1], pr[2], 0.2591803210351508, 0.2591803263078331, 0.40663935265701615);

    double[] srk = phaseCoefficients(new PhaseSrkEos(), 0.045025566158262524, 0x1.0p-7);
    assertEquals(1, exactDiscriminantSign(srk));
    assertPublishedRoots(srk[0], srk[1], srk[2], 0.019124643331066984, 0.019124643636066113, 0.9617507130328669);
  }

  /**
   * Checks both physical boundaries for each EOS, including the approach to its critical covolume. A scan starting from
   * zero attraction finds an earlier algebraic transition where the merging roots are outside Z &gt; B. To target
   * physical branches, start from a three-root state and bisect towards either one-root state instead.
   *
   * <p>
   * For the inflection point z = -c2/3 (Nickalls 1993, Eq. 2), F(z,A) = F(z,0) + A(z-B). Choosing A to put the
   * inflection point on the axis gives three separated roots for these subcritical covolumes. The brackets 2B and 1 are
   * specific to this test grid. The exact discriminant checks both ends before each bisection.
   */
  @Test
  void resolvesBothPositiveVolumeSpinodals() {
    for (PhaseEos phase : new PhaseEos[] {new PhasePrEos(), new PhaseSrkEos()}) {
      double nearCritical = phase instanceof PhasePrEos ? 0.07779 : 0.08663;
      for (double b : new double[] {0x1.0p-7, 0x1.0p-6, 0x1.0p-5, 0x1.0p-4, 0.070, 0.075, 0.077, 0.0777,
          nearCritical}) {
        double[] zero = phaseCoefficients(phase, 0.0, b);
        double z = -zero[0] / 3.0;
        double inside = -(((z + zero[0]) * z + zero[1]) * z + zero[2]) / (z - b);
        assertTrue(exactDiscriminantSign(phaseCoefficients(phase, inside, b)) > 0);
        checkSpinodalWindow(phase, b, inside, 2.0 * b);
        checkSpinodalWindow(phase, b, inside, 1.0);
      }
    }
  }

  /**
   * Bisects to adjacent attraction values, then checks 65 consecutive binary64 inputs around the transition.
   *
   * @param phase phase defining the EOS shape constants
   * @param b reduced covolume
   * @param inside attraction with three distinct roots
   * @param outside attraction with one real root
   */
  private static void checkSpinodalWindow(PhaseEos phase, double b, double inside, double outside) {
    assertTrue(exactDiscriminantSign(phaseCoefficients(phase, outside, b)) < 0);
    while (Math.nextUp(Math.min(inside, outside)) < Math.max(inside, outside)) {
      double middle = (inside + outside) / 2.0;
      if (exactDiscriminantSign(phaseCoefficients(phase, middle, b)) < 0) {
        outside = middle;
      } else {
        inside = middle;
      }
    }
    double boundary = Math.min(inside, outside);
    for (int offset = -32; offset <= 32; offset++) {
      // Each window lies strictly inside one binary exponent range, so the spacing is constant.
      assertSpinodalRoots(phase, boundary + offset * Math.ulp(boundary), b);
    }
  }

  /**
   * Uses the same factorization and floating-point evaluation order as {@link PhaseEos#molarVolumeAnalytical}.
   * Expanding the PR shape factors as exact integers can change the last bit of a coefficient at a tangency.
   *
   * @param phase phase defining the EOS shape constants
   * @param attraction reduced attraction A
   * @param b reduced covolume B
   * @return coefficients c2, c1, c0 of the monic polynomial in Z
   */
  private static double[] phaseCoefficients(PhaseEos phase, double attraction, double b) {
    double e = phase.delta1 + phase.delta2;
    double f = phase.delta1 * phase.delta2;
    return new double[] {(e - 1.0) * b - 1.0, attraction + f * b * b - e * b - e * b * b,
        -f * b * b * (1.0 + b) - attraction * b};
  }

  /**
   * Compares real-root count and multiplicity with the exact sign, then checks the rational EOS and Viète's coefficient
   * identities independently. These are algebraic tests of represented cubics at fixed composition.
   *
   * @param phase phase defining the EOS shape constants
   * @param attraction reduced attraction A
   * @param b reduced covolume B
   */
  private static void assertSpinodalRoots(PhaseEos phase, double attraction, double b) {
    double[] coeff = phaseCoefficients(phase, attraction, b);
    int sign = exactDiscriminantSign(coeff);
    double[] roots = PhaseEos.solveMonicCubic(coeff[0], coeff[1], coeff[2]);
    Arrays.sort(roots);
    String state = phase.getClass().getSimpleName() + " A=" + attraction + " B=" + b;
    int expected = sign < 0 ? 1 : 3;
    assertEquals(expected, Arrays.stream(roots).filter(Double::isFinite).count(), state);
    // Exercise the scalar path separately. The EOS asks for outer roots even at the last representable
    // attraction value before coalescence. With only one real root both requests must identify the same volume.
    assertEquals(roots[0], phase.selectCubicZ(attraction, b, PhaseType.LIQUID), 0.0, state);
    assertEquals(roots[expected - 1], phase.selectCubicZ(attraction, b, PhaseType.GAS), 0.0, state);
    for (int i = 0; i < expected; i++) {
      double root = roots[i];
      assertTrue(root > b, state);
      // P(EOS)/P = 1/(Z-B) - A/[(Z+delta1*B)(Z+delta2*B)]. Scale by both opposing terms.
      double repulsion = 1.0 / (root - b);
      double attractionTerm = attraction / ((root + phase.delta1 * b) * (root + phase.delta2 * b));
      assertEquals(1.0, repulsion - attractionTerm, 1.0e-12 * (1.0 + repulsion + attractionTerm), state);
    }
    if (sign >= 0) {
      double x = roots[0];
      double y = roots[1];
      double z = roots[2];
      // All positive-discriminant pairs in these windows are resolvable in binary64. A rounded quadratic
      // discriminant of zero during deflation must not silently turn two nearby simple roots into a double root.
      if (sign > 0) {
        assertTrue(x < y && y < z, state);
      }
      assertEquals(-coeff[0], x + y + z, 1.0e-12 * Math.abs(coeff[0]), state);
      assertEquals(coeff[1], x * y + x * z + y * z, 1.0e-12 * Math.abs(coeff[1]), state);
      assertEquals(-coeff[2], x * y * z, 1.0e-12 * Math.abs(coeff[2]), state);
    }
  }

  /**
   * Finds the lower binary64 attraction coefficient adjacent to the first discriminant sign change.
   *
   * @param pr true for Peng-Robinson, false for Soave-Redlich-Kwong
   * @param b reduced covolume
   * @return last attraction value before the first transition
   */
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

  /**
   * Forms the expanded SRK or PR cubic for the original algebraic regression panel.
   *
   * @param pr true for Peng-Robinson, false for Soave-Redlich-Kwong
   * @param attraction reduced attraction
   * @param b reduced covolume
   * @return quadratic, linear and constant coefficients
   */
  private static double[] eosCoefficients(boolean pr, double attraction, double b) {
    if (pr) {
      return new double[] {b - 1.0, attraction - 2.0 * b - 3.0 * b * b, b * b * (1.0 + b) - attraction * b};
    }
    return new double[] {-1.0, attraction - b - b * b, -attraction * b};
  }

  /**
   * Expands the polynomial discriminant using exact representations of all three binary64 coefficients.
   *
   * @param coefficients quadratic, linear and constant coefficients
   * @return negative for one real root, positive for three distinct real roots, zero for multiplicity
   */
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

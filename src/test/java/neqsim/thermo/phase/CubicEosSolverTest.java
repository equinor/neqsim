package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Reference and round-off cases for the cubic EOS polynomial solver.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class CubicEosSolverTest {
  /**
   * Checks Wolters' published repeated- and small-root examples, from
   * <a href="https://quarticequations.com/Round_Off%20Error.pdf">Round-Off Error Mitigation in Solving Cubic and
   * Quartic Equations</a>, Table I Example 1 and Section V (pp. 43-45), plus factored cubics for the special cases in
   * Figures 8-9. The exact liquid-spinodal polynomial was supplied in maintainer review.
   *
   * @param source published example or exact factorization
   * @param c2 quadratic coefficient
   * @param c1 linear coefficient
   * @param c0 constant coefficient
   * @param first largest root
   * @param second middle root, or NaN
   * @param third smallest root, or NaN
   */
  @ParameterizedTest(name = "{0}")
  @CsvSource({"'Table I Example 1, repeated root', -5, 8, -4, 2, 2, 1",
      "'Section V page 43, one small root', -3, 2, -2e-17, 2, 1, 1e-17",
      "'Section V page 45, two small roots', 3, -9e-17, 6e-34, 2e-17, 1e-17, -3",
      "(z-1)(z-0.1)^2, -1.2, 0.21, -0.01, 1, 0.1, 0.1", "(z-1)^2(z-0.01), -2.01, 1.02, -0.01, 1, 1, 0.01",
      "(z-0.26953125)^2(z-0.4609375), -1, 0.3211212158203125, -0.03348577022552490234375, 0.4609375, 0.26953125, 0.26953125",
      "(z-1/3)^3, -1, 0.3333333333333333, -0.037037037037037035, 0.3333333333333333, 0.3333333333333333, 0.3333333333333333",
      "z^2(z-1), -1, 0, 0, 1, 0, 0", "z(z+1)(z+2), 3, 2, 0, 0, -1, -2", "z(z^2+1), 0, 1, 0, 0, NaN, NaN",
      "(z-10)(z-1e-8)(z+1e-8), -10, -1e-16, 1e-15, 10, 1e-8, -1e-8",
      "(z-1)(z^2+1e-20), -1, 1e-20, -1e-20, 1, NaN, NaN"})
  void solvesReferenceAndFactoredCubics(String source, double c2, double c1, double c0, double first, double second,
      double third) {
    double[] roots = PhaseEos.solveCubic(c2, c1, c0);
    assertRoot(first, roots[0], source + ": largest root");
    assertRoot(second, roots[1], source + ": middle root");
    assertRoot(third, roots[2], source + ": smallest root");
  }

  /**
   * Checks Wolters' <a href="https://quarticequations.com/Cubic.pdf">Practical Algorithm</a>, Equations (16)-(19). The
   * first two rows use small q and opposite signs of r; the last row uses small r and positive q. The reference roots
   * were computed by high-precision Newton iteration on the original cubic starting at the cube root of {@code -c0} or,
   * for small r, at {@code -c0/c1}.
   *
   * @param c1 linear coefficient of the depressed cubic
   * @param c0 constant coefficient of the depressed cubic
   * @param expected reference real root
   */
  @ParameterizedTest
  @CsvSource({"3e-7, -2, 1.2599209705248207", "-3e-7, 2, -1.2599211292649257", "3, -2e-20, 6.666666666666667e-21"})
  void avoidsCancellationInCardanoBranches(double c1, double c0, double expected) {
    double[] roots = PhaseEos.solveCubic(0.0, c1, c0);
    assertRoot(expected, roots[0], "single real root");
    assertRoot(Double.NaN, roots[1], "complex conjugate pair");
    assertRoot(Double.NaN, roots[2], "complex conjugate pair");
  }

  /**
   * Checks Wolters' Section V product correction with a conjugate pair and a small liquid root. The SRK polynomial has
   * A = 0.5 and c2 = -1, c1 = A - B - B^2, c0 = -A*B. The reference is an 80-digit Newton solve on that polynomial,
   * starting at B; its discriminant confirms that the other roots are complex.
   *
   * @param covolume excluded-volume parameter B
   * @param expected reference real root
   */
  @ParameterizedTest
  @CsvSource({"1e-3, 0.0010040241611607725", "1e-7, 1.0000004000002399e-7", "1e-9, 1.000000004e-9",
      "1e-11, 1.00000000004e-11"})
  void retainsOnlyTheRealRootInSubcooledSrk(double covolume, double expected) {
    double[] roots = PhaseEos.solveCubic(-1.0, 0.5 - covolume - covolume * covolume, -0.5 * covolume);
    assertRoot(expected, roots[0], "SRK liquid root");
    assertTrue(roots[0] > covolume, "liquid root must exceed the covolume");
    assertRoot(Double.NaN, roots[1], "complex conjugate pair");
    assertRoot(Double.NaN, roots[2], "complex conjugate pair");
  }

  /** Checks high-B Peng-Robinson, where the most negative root exceeds the physical root in absolute value. */
  @Test
  void solvesHighPressurePengRobinsonCubic() {
    // PR A = 1, B = 2 gives z^3 + z^2 - 15z + 10. Reference roots: Decimal Newton iterations from 3, 1, and -5.
    double[] roots = PhaseEos.solveCubic(1.0, -15.0, 10.0);
    assertRoot(2.9426261840538497, roots[0], "physical PR root");
    assertRoot(0.7276497205482287, roots[1], "excluded-volume PR root");
    assertRoot(-4.670275904602079, roots[2], "negative PR root");
  }

  /**
   * Checks arithmetic range limits. The references use exact factors, roots obtained by substitution or scaling, and a
   * 120-digit Newton solve for the cubic with a subnormal constant term.
   *
   * @param c2 quadratic coefficient
   * @param c1 linear coefficient
   * @param c0 constant coefficient
   * @param first largest root
   * @param second middle root, or NaN
   * @param third smallest root, or NaN
   */
  @ParameterizedTest
  @CsvSource({"0, 1e-110, 0, 0, NaN, NaN", "0, 1e-110, -2e-165, 1e-55, NaN, NaN", "0, -1e-220, 0, 1e-110, 0, -1e-110",
      "0, -1e-220, -1e-320, 2.1544268497464747e-107, NaN, NaN", "0, 0, -1e-200, 2.1544346900318838e-67, NaN, NaN",
      "0, 1e200, -2e300, 1e100, NaN, NaN", "-1e160, 0, -1, 1e160, NaN, NaN",
      "-1e160, 0, 1e-160, 1e160, 1e-160, -1e-160"})
  void solvesCubicsWhoseDiscriminantWouldUnderflowOrOverflow(double c2, double c1, double c0, double first,
      double second, double third) {
    double[] roots = PhaseEos.solveCubic(c2, c1, c0);
    assertRoot(first, roots[0], "largest root");
    assertRoot(second, roots[1], "middle root");
    assertRoot(third, roots[2], "smallest root");
  }

  /**
   * Rejects non-finite coefficients before selecting any root.
   *
   * @param c2 quadratic coefficient
   * @param c1 linear coefficient
   * @param c0 constant coefficient
   */
  @ParameterizedTest
  @CsvSource({"NaN, 1, 1", "0, Infinity, 0", "1, 1, -Infinity"})
  void rejectsNonFiniteCoefficients(double c2, double c1, double c0) {
    assertArrayEquals(new double[] {Double.NaN, Double.NaN, Double.NaN}, PhaseEos.solveCubic(c2, c1, c0));
  }

  /**
   * Checks relative accuracy even for roots far below one, and handles exact zero and NaN without a tolerance.
   *
   * @param expected reference root, or NaN for a non-real root
   * @param actual solver root
   * @param message description of the root being checked
   */
  private static void assertRoot(double expected, double actual, String message) {
    double tolerance = Double.isFinite(expected) ? Math.abs(expected) * 1.0e-13 : 0.0;
    assertEquals(expected, actual, tolerance, message);
  }
}

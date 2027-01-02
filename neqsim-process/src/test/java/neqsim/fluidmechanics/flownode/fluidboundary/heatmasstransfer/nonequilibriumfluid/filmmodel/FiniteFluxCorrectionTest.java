package neqsim.fluidmechanics.flownode.fluidboundary.heatmasstransfer.nonequilibriumfluid.filmmodel;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;

/** Checks the finite-flux correction of the coupled film against closed-form values. */
class FiniteFluxCorrectionTest {
  /** Zero flux needs no correction. */
  @Test
  void zeroFluxGivesTheIdentity() {
    double[][] correction = KrishnaStandartFilmModel.finiteFluxCorrection(new double[2][2]);
    assertArrayEquals(new double[] {1.0, 0.0}, correction[0], 0.0);
    assertArrayEquals(new double[] {0.0, 1.0}, correction[1], 0.0);
  }

  /** Uncoupled components follow the scalar film correction z / (1 - exp(-z)) from small to large flux. */
  @Test
  void diagonalMatrixFollowsTheScalarCorrection() {
    for (double z : new double[] {-30.0, -3.0, -0.2, -1.0e-9, 1.0e-9, 0.2, 3.0, 30.0, 500.0}) {
      double[][] correction = KrishnaStandartFilmModel.finiteFluxCorrection(new double[][] {{z, 0.0}, {0.0, 0.5}});
      double expected = z / -Math.expm1(-z);
      assertEquals(expected, correction[0][0], 1.0e-11 * expected, "z=" + z);
      assertEquals(0.5 / -Math.expm1(-0.5), correction[1][1], 1.0e-12);
      assertEquals(0.0, correction[0][1], 0.0);
    }
  }

  /**
   * A conjugate pair a +- ib belongs to the block [[a, b], [-b, a]]. Its correction has the real and imaginary parts of
   * w / (1 - exp(-w)) with w = a + ib.
   */
  @Test
  void conjugatePairFollowsTheComplexCorrection() {
    double a = 0.7;
    double b = 1.3;
    double denominatorReal = 1.0 - Math.exp(-a) * Math.cos(b);
    double denominatorImaginary = Math.exp(-a) * Math.sin(b);
    double square = denominatorReal * denominatorReal + denominatorImaginary * denominatorImaginary;
    double real = (a * denominatorReal + b * denominatorImaginary) / square;
    double imaginary = (b * denominatorReal - a * denominatorImaginary) / square;
    double[][] correction = KrishnaStandartFilmModel.finiteFluxCorrection(new double[][] {{a, b}, {-b, a}});
    assertArrayEquals(new double[] {real, imaginary}, correction[0], 1.0e-13);
    assertArrayEquals(new double[] {-imaginary, real}, correction[1], 1.0e-13);
  }

  /** The correction does not jump where two real eigenvalues merge and become a conjugate pair. */
  @Test
  void correctionIsContinuousWhereRealEigenvaluesMerge() {
    double[][] realPair = KrishnaStandartFilmModel
        .finiteFluxCorrection(new double[][] {{-0.35, 1.0}, {1.0e-10, -0.35}});
    double[][] complexPair = KrishnaStandartFilmModel
        .finiteFluxCorrection(new double[][] {{-0.35, 1.0}, {-1.0e-10, -0.35}});
    for (int row = 0; row < 2; row++) {
      assertArrayEquals(realPair[row], complexPair[row], 1.0e-9);
    }
  }

  /** A flux without a finite correction is an error and not a silent value. */
  @Test
  void overflowIsRejected() {
    assertThrows(IllegalStateException.class,
        () -> KrishnaStandartFilmModel.finiteFluxCorrection(new double[][] {{-1.0e5}}));
  }
}

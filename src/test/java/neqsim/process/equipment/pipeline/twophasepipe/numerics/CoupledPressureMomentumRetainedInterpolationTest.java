package neqsim.process.equipment.pipeline.twophasepipe.numerics;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.util.util.ArrayUtils;

/**
 * Momentum interpolation of the coupled pressure correction with the face flow carried from step to step.
 */
class CoupledPressureMomentumRetainedInterpolationTest {
  private static final int CELLS = 6;
  private static final double AREA = 0.8;
  private static final double LENGTH = 1000.0;
  private static final double GAS_DENSITY = 100.0;
  private static final double SOUND_SPEED = 400.0;

  /** Without a retained flow the correction is the one proportional to the step and keeps nothing. */
  @Test
  void correctionWithoutRetainedFlowKeepsNothing() {
    CoupledPressureMomentumSolver.Result result = correct(solver(), gasState(), 0.5, alternatingPressure(), null, null);
    assertTrue(result.isConverged());
    assertNull(result.getRetainedFaceMassFlow());
  }

  /**
   * Starting from no retained flow and without friction, single-phase gas gets the same transfers as the correction
   * proportional to the step, and the faces keep {@code -dt * A * defect} of the corrected pressure.
   */
  @Test
  void firstStepEqualsTheStepProportionalCorrectionAndKeepsItsFaceFlow() {
    double step = 0.5;
    double[] pressure = alternatingPressure();
    CoupledPressureMomentumSolver.Result legacy = correct(solver(), gasState(), step, pressure, null, null);
    CoupledPressureMomentumSolver.Result retained = correct(solver(), gasState(), step, pressure,
        new double[CELLS + 1][3], null);
    assertTrue(legacy.isConverged() && retained.isConverged());
    assertTrue(Math.abs(legacy.getPhaseMassCorrectionsKg()[3][0]) > 1.0e-3,
        "The alternating pressure must drive a face transfer");
    for (int cell = 0; cell < CELLS; cell++) {
      assertArrayEquals(legacy.getState()[cell], retained.getState()[cell], 1.0e-9);
      assertEquals(legacy.getPressure()[cell], retained.getPressure()[cell], 1.0e-6);
    }
    double[] defect = defect(retained.getPressure());
    double[][] kept = retained.getRetainedFaceMassFlow();
    assertEquals(CELLS + 1, kept.length);
    assertArrayEquals(new double[3], kept[0], 0.0);
    assertArrayEquals(new double[3], kept[CELLS], 0.0);
    for (int face = 1; face < CELLS; face++) {
      assertEquals(-step * AREA * defect[face], kept[face][0], 1.0e-9 * Math.abs(step * AREA * defect[face]) + 1.0e-12);
      assertEquals(0.0, kept[face][1], 0.0);
      assertEquals(0.0, kept[face][2], 0.0);
    }
  }

  /**
   * The kept flow is {@code R * (D_old - dt * alpha * A * defect(p_new))} with the friction relaxation of the cell the
   * flow leaves.
   */
  @Test
  void keptFlowAddsThePressureDefectAndRelaxesWithTheFrictionOfTheDonorCell() {
    double step = 0.5;
    double[][] previous = new double[CELLS + 1][3];
    for (int face = 1; face < CELLS; face++) {
      previous[face][0] = 0.002 * face;
    }
    double[][][] relaxation = new double[CELLS][3][3];
    for (int cell = 0; cell < CELLS; cell++) {
      relaxation[cell][0][0] = 0.3 + 0.1 * cell;
    }
    CoupledPressureMomentumSolver.Result result = correct(solver(), gasState(), step, alternatingPressure(), previous,
        relaxation);
    assertTrue(result.isConverged());
    double[] defect = defect(result.getPressure());
    double[][] kept = result.getRetainedFaceMassFlow();
    int rightward = 0;
    int leftward = 0;
    for (int face = 1; face < CELLS; face++) {
      double driven = previous[face][0] - step * AREA * defect[face];
      double expected = (driven >= 0.0 ? relaxation[face - 1][0][0] : relaxation[face][0][0]) * driven;
      assertEquals(expected, kept[face][0], 1.0e-9 * Math.abs(expected) + 1.0e-12);
      if (driven > 0.0) {
        rightward++;
      } else if (driven < 0.0) {
        leftward++;
      }
    }
    assertTrue(rightward > 0 && leftward > 0, "The case must hold flows in both directions");
  }

  /**
   * An alternating cell pressure in gas at rest is invisible to the cell momenta; only the face flow removes it. With
   * the face flow carried from step to step and relaxed by friction, the pressure difference decays at the rate set by
   * sound speed, cell length and friction, whatever the step. With the correction proportional to the step the decay
   * rate itself is proportional to the step.
   */
  @Test
  void alternatingPressureDecaysAtTheSameRateForEveryStep() {
    double duration = 5.0;
    double coarse = remainingAlternatingFraction(0.25, duration, true);
    double fine = remainingAlternatingFraction(0.125, duration, true);
    double finest = remainingAlternatingFraction(0.0625, duration, true);
    assertTrue(coarse > 0.2 && coarse < 0.8, "Fraction left after " + duration + " s: " + coarse);
    assertEquals(fine, coarse, 0.03, "halving the step from 0.25 s");
    assertEquals(finest, fine, 0.015, "halving the step from 0.125 s");
    assertTrue(Math.abs(finest - fine) < Math.abs(fine - coarse), "The difference must shrink with the step");

    // The correction proportional to the step: halving the step halves the decay rate.
    double legacyCoarse = remainingAlternatingFraction(0.25, duration, false);
    double legacyFine = remainingAlternatingFraction(0.125, duration, false);
    assertTrue(legacyFine - legacyCoarse > 0.15,
        "Without a retained face flow: " + legacyCoarse + " and " + legacyFine + " left");
  }

  /**
   * Advance gas at rest with an alternating pressure by repeated corrections and wall friction.
   *
   * @param step step in s
   * @param duration total time in s
   * @param retained true to carry the face flow from step to step
   * @return alternating pressure amplitude at the end divided by the initial one
   */
  private static double remainingAlternatingFraction(double step, double duration, boolean retained) {
    double frictionRate = 4.0;
    double factor = 1.0 / (1.0 + step * frictionRate);
    CoupledPressureMomentumSolver solver = solver();
    double[][] state = gasState();
    double[] pressure = ArrayUtils.filledArray(CELLS, 5.0e6);
    double[] gasDensity = ArrayUtils.filledArray(CELLS, GAS_DENSITY);
    for (int cell = 0; cell < CELLS; cell++) {
      double densityOffset = cell % 2 == 0 ? 0.05 : -0.05;
      gasDensity[cell] += densityOffset;
      pressure[cell] += densityOffset * SOUND_SPEED * SOUND_SPEED;
      state[cell][0] = gasDensity[cell] * AREA;
    }
    double initial = alternatingAmplitude(pressure);
    double[][][] relaxation = new double[CELLS][3][3];
    for (int cell = 0; cell < CELLS; cell++) {
      relaxation[cell][0][0] = factor;
    }
    double[][] kept = retained ? new double[CELLS + 1][3] : null;
    double[] liquidSoundSpeed = ArrayUtils.filledArray(CELLS, 1200.0);
    int steps = (int) Math.round(duration / step);
    for (int count = 0; count < steps; count++) {
      CoupledPressureMomentumSolver.Result result = solver.correct(state, step, pressure,
          ArrayUtils.filledArray(CELLS, AREA), ArrayUtils.filledArray(CELLS, LENGTH), gasDensity,
          ArrayUtils.filledArray(CELLS, 800.0), ArrayUtils.filledArray(CELLS, 1000.0),
          ArrayUtils.filledArray(CELLS, SOUND_SPEED), liquidSoundSpeed, liquidSoundSpeed, 5.0e6, false,
          new boolean[] {true, true, true}, kept, retained ? relaxation : null);
      assertTrue(result.isConverged(), "step " + count);
      state = result.getState();
      for (int cell = 0; cell < CELLS; cell++) {
        state[cell][3] *= factor;
      }
      pressure = result.getPressure();
      gasDensity = result.getGasDensity();
      if (retained) {
        kept = result.getRetainedFaceMassFlow();
      }
    }
    return alternatingAmplitude(pressure) / initial;
  }

  /**
   * Amplitude of the cell-to-cell alternating part of a pressure field.
   *
   * @param pressure cell pressure in Pa
   * @return mean of the pressure with alternating sign in Pa
   */
  private static double alternatingAmplitude(double[] pressure) {
    double sum = 0.0;
    for (int cell = 0; cell < pressure.length; cell++) {
      sum += cell % 2 == 0 ? pressure[cell] : -pressure[cell];
    }
    return sum / pressure.length;
  }

  /** Configuring the next step must not retain mutable caller-owned friction relaxation rows. */
  @Test
  void integratorOwnsConfiguredCellRelaxation() {
    TimeIntegrator integrator = new TimeIntegrator(TimeIntegrator.Method.EULER);
    integrator.setCoupledPressureMomentumCheckerboardCorrectionEnabled(true);
    integrator.setCoupledPressureMomentumMaximumIterations(60);
    double[] pressure = alternatingPressure();
    double[] liquidSoundSpeed = ArrayUtils.filledArray(CELLS, 1200.0);
    integrator.setCoupledPressureMomentumProperties(pressure, ArrayUtils.filledArray(CELLS, AREA),
        ArrayUtils.filledArray(CELLS, LENGTH), ArrayUtils.filledArray(CELLS, GAS_DENSITY),
        ArrayUtils.filledArray(CELLS, 800.0), ArrayUtils.filledArray(CELLS, 1000.0),
        ArrayUtils.filledArray(CELLS, SOUND_SPEED), liquidSoundSpeed, liquidSoundSpeed, 5.0e6, false, true);
    double[][][] relaxation = new double[CELLS][3][3];
    for (int cell = 0; cell < CELLS; cell++) {
      relaxation[cell][0][0] = 0.5;
    }
    double[][] expected = correct(solver(), gasState(), 0.5, pressure, new double[CELLS + 1][3], relaxation)
        .getRetainedFaceMassFlow();
    integrator.setCoupledRetainedMomentumInterpolation(true, relaxation);
    for (int cell = 0; cell < CELLS; cell++) {
      relaxation[cell][0][0] = 0.0;
    }
    integrator.step(gasState(), (state, time) -> new double[CELLS][7], 0.5);
    assertTrue(integrator.isCoupledPressureMomentumConverged());
    integrator.acceptCoupledFaceMassFlow();
    double[][] actual = integrator.getCoupledRetainedFaceMassFlow();
    for (int face = 0; face <= CELLS; face++) {
      assertArrayEquals(expected[face], actual[face], 1.0e-10);
    }
  }

  /** A phase that the donor cell does not hold gets no flow from the pressure defect. */
  @Test
  void absentPhaseKeepsNoFlow() {
    double[][][] relaxation = new double[CELLS][3][3];
    for (int cell = 0; cell < CELLS; cell++) {
      for (int phase = 0; phase < 3; phase++) {
        relaxation[cell][phase][phase] = 1.0;
      }
    }
    CoupledPressureMomentumSolver.Result result = correct(solver(), gasState(), 0.5, alternatingPressure(),
        new double[CELLS + 1][3], relaxation);
    for (int face = 0; face <= CELLS; face++) {
      assertEquals(0.0, result.getRetainedFaceMassFlow()[face][1], 0.0);
      assertEquals(0.0, result.getRetainedFaceMassFlow()[face][2], 0.0);
    }
    for (int cell = 0; cell < CELLS; cell++) {
      assertEquals(0.0, result.getState()[cell][1], 0.0);
      assertEquals(0.0, result.getState()[cell][2], 0.0);
    }
  }

  /** The retained flow is used only with the momentum interpolation enabled, and its shape is checked. */
  @Test
  void retainedFlowNeedsTheInterpolationAndTheRightShape() {
    CoupledPressureMomentumSolver disabled = solver();
    disabled.setCheckerboardCorrectionEnabled(false);
    assertNull(correct(disabled, gasState(), 0.5, alternatingPressure(), new double[CELLS + 1][3], null)
        .getRetainedFaceMassFlow());
    assertThrows(IllegalArgumentException.class,
        () -> correct(solver(), gasState(), 0.5, alternatingPressure(), new double[CELLS][3], null));
    assertThrows(IllegalArgumentException.class,
        () -> correct(solver(), gasState(), 0.5, alternatingPressure(), null, new double[CELLS][3][3]));
    assertThrows(IllegalArgumentException.class, () -> correct(solver(), gasState(), 0.5, alternatingPressure(),
        new double[CELLS + 1][3], new double[CELLS + 1][3][3]));
    assertThrows(IllegalArgumentException.class, () -> correct(solver(), gasState(), 0.5, alternatingPressure(),
        new double[CELLS + 1][3], new double[CELLS][3][2]));
    double[][] notFinite = new double[CELLS + 1][3];
    notFinite[2][0] = Double.NaN;
    assertThrows(IllegalArgumentException.class,
        () -> correct(solver(), gasState(), 0.5, alternatingPressure(), notFinite, null));
  }

  /**
   * Run one coupled correction on the uniform test mesh with no fixed outlet pressure.
   *
   * @param solver solver to use
   * @param state provisional conservative state
   * @param step step in s
   * @param pressure cell pressure in Pa
   * @param retained face flow kept from the previous step in kg/s, or null
   * @param relaxation friction relaxation of the cells, or null
   * @return result of the correction
   */
  private static CoupledPressureMomentumSolver.Result correct(CoupledPressureMomentumSolver solver, double[][] state,
      double step, double[] pressure, double[][] retained, double[][][] relaxation) {
    double[] liquidSoundSpeed = ArrayUtils.filledArray(CELLS, 1200.0);
    return solver.correct(state, step, pressure, ArrayUtils.filledArray(CELLS, AREA),
        ArrayUtils.filledArray(CELLS, LENGTH), ArrayUtils.filledArray(CELLS, GAS_DENSITY),
        ArrayUtils.filledArray(CELLS, 800.0), ArrayUtils.filledArray(CELLS, 1000.0),
        ArrayUtils.filledArray(CELLS, SOUND_SPEED), liquidSoundSpeed, liquidSoundSpeed, 5.0e6, false,
        new boolean[] {true, true, true}, retained, relaxation);
  }

  /** @return solver with the momentum interpolation enabled */
  private static CoupledPressureMomentumSolver solver() {
    CoupledPressureMomentumSolver solver = new CoupledPressureMomentumSolver();
    solver.setCheckerboardCorrectionEnabled(true);
    solver.setMaximumIterations(60);
    return solver;
  }

  /** @return volume-filling single-phase gas at rest */
  private static double[][] gasState() {
    double[][] state = new double[CELLS][7];
    for (int cell = 0; cell < CELLS; cell++) {
      state[cell][0] = GAS_DENSITY * AREA;
      state[cell][6] = 1.0e6;
    }
    return state;
  }

  /** @return pressure in Pa with an alternating part that only a compact face gradient sees */
  private static double[] alternatingPressure() {
    double[] pressure = new double[CELLS];
    for (int cell = 0; cell < CELLS; cell++) {
      pressure[cell] = 5.0e6 - 20.0 * cell + (cell % 2 == 0 ? 40.0 : -40.0);
    }
    return pressure;
  }

  /**
   * Compact face pressure gradient less the mean of the two cell gradients, written out independently of the solver.
   *
   * @param pressure cell pressure in Pa
   * @return defect in Pa/m by face; zero at the two boundary faces
   */
  private static double[] defect(double[] pressure) {
    double[] cellGradient = new double[CELLS];
    cellGradient[0] = (pressure[1] - pressure[0]) / LENGTH;
    cellGradient[CELLS - 1] = (pressure[CELLS - 1] - pressure[CELLS - 2]) / LENGTH;
    for (int cell = 1; cell < CELLS - 1; cell++) {
      cellGradient[cell] = (pressure[cell + 1] - pressure[cell - 1]) / (2.0 * LENGTH);
    }
    double[] defect = new double[CELLS + 1];
    for (int face = 1; face < CELLS; face++) {
      defect[face] = (pressure[face] - pressure[face - 1]) / LENGTH
          - 0.5 * (cellGradient[face - 1] + cellGradient[face]);
    }
    return defect;
  }
}

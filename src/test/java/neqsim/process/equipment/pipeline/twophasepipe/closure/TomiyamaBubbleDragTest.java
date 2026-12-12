package neqsim.process.equipment.pipeline.twophasepipe.closure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.pipeline.twophasepipe.PipeSection.FlowRegime;
import neqsim.process.equipment.pipeline.twophasepipe.closure.InterfacialFriction.BubbleDragModel;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.DispersedBubbleDragSolver;

/** Single-bubble data, force limits and implicit source checks for the corrected force. */
class TomiyamaBubbleDragTest {
  private static final double DIAMETER = 0.004;
  private static final double AREA = Math.PI * 0.1 * 0.1 / 4.0;
  private static final double GAS_FRACTION = 0.125;

  /**
   * Evaluate the force with a prescribed diameter and dimensionless groups from the experiment.
   *
   * @param model drag law
   * @param re Reynolds number
   * @param eo Eotvos number
   * @return dimensionless drag coefficient recovered from force per length
   */
  private double coefficient(BubbleDragModel model, double re, double eo) {
    InterfacialFriction law = new InterfacialFriction();
    law.setBubbleDragModel(model);
    law.getBubbleSizeClosure().setPrescribedDiameter(DIAMETER);
    law.getBubbleSizeClosure().setUseLocalSurfaceTension(true);
    double sigma = 9.81 * 999.0 * DIAMETER * DIAMETER / eo;
    double slip = re * 0.001 / (1000.0 * DIAMETER);
    double force = law.calcCorrectedBubbleDragForce(FlowRegime.BUBBLE, slip, 0.0, 1.0, 1000.0, 1.8e-5, 0.001,
        1.0 - GAS_FRACTION, 0.1, sigma);
    return force * DIAMETER / (0.75 * 1000.0 * GAS_FRACTION * AREA * slip * slip);
  }

  /** Marine Technology V (2003), p. 156, SC-1 through SC-21 in order. No fitting. */
  @Test
  void seawaterDragCoefficientErrorFallsOnPublishedSeries() {
    // https://www.witpress.com/Secure/elibrary/papers/MT03/MT03014FU.pdf#page=12
    // Reported Re, Eo, Cd. These are rounded dimensionless data, not reconstructed fluid properties.
    double[][] series = {{271, 0.35, 1}, {360, 0.45, 0.8}, {295, 0.33, 0.8}, {293, 0.32, 0.8}, {318, 0.36, 0.8},
        {303, 0.34, 0.8}, {459, 0.54, 0.7}, {556, 0.79, 0.8}, {541, 0.79, 1}, {571, 0.8, 0.9}, {759, 1.3, 1.1},
        {760, 1.3, 1}, {788, 1.4, 1.1}, {1069, 2.4, 1.3}, {1038, 2.3, 1.3}, {1055, 2.3, 1.3}, {1060, 2.3, 1.3},
        {1396, 3.6, 1.4}, {1304, 3.5, 1.6}, {1306, 3.5, 1.6}, {1432, 4.1, 1.6}};
    double rigid = 0.0;
    double deformed = 0.0;
    for (double[] row : series) {
      rigid += Math.abs(coefficient(BubbleDragModel.SCHILLER_NAUMANN, row[0], row[1]) - row[2]);
      deformed += Math.abs(coefficient(BubbleDragModel.TOMIYAMA_CONTAMINATED, row[0], row[1]) - row[2]);
    }
    assertEquals(0.559775, rigid / series.length, 1e-6);
    assertEquals(0.271255, deformed / series.length, 1e-6);
    assertTrue(deformed < 0.5 * rigid);
  }

  /** Check the mobility caps, the uncapped viscous branch and the common deformation limit. */
  @Test
  void interfaceMobilityAndDeformationSelectDistinctBranches() {
    assertEquals(0.48, coefficient(BubbleDragModel.TOMIYAMA_PURE, 100, 0.1), 1e-14);
    assertEquals(0.72, coefficient(BubbleDragModel.TOMIYAMA_SLIGHTLY_CONTAMINATED, 100, 0.1), 1e-14);
    assertEquals(27.6, coefficient(BubbleDragModel.TOMIYAMA_CONTAMINATED, 1, 0.1), 1e-12);
    assertEquals(18.4, coefficient(BubbleDragModel.TOMIYAMA_PURE, 1, 0.1), 1e-12);
    for (BubbleDragModel model : BubbleDragModel.values()) {
      if (model != BubbleDragModel.SCHILLER_NAUMANN) {
        assertEquals(4.0 / 3.0, coefficient(model, 1000, 4.0), 1e-14);
      }
    }
  }

  /** The deformed branch reproduces the analytic terminal speed from a buoyancy balance. */
  @Test
  void terminalSpeedBalancesBuoyancyWithFixedSurfaceTension() {
    InterfacialFriction law = new InterfacialFriction();
    law.setBubbleDragModel(BubbleDragModel.TOMIYAMA_PURE);
    law.setUseCorrectedBubbleDrag(true);
    law.getBubbleSizeClosure().setPrescribedDiameter(DIAMETER);
    law.getBubbleSizeClosure().setSurfaceTension(0.072);
    double speed = Math.sqrt(2.0 * 0.072 / (1000 * DIAMETER) + 0.5 * 9.81 * DIAMETER * 0.999);
    InterfacialFriction.InterfacialFrictionResult drag = law.calculateBubbleWithGasHoldup(speed, 0.0, 1.0, 1000.0,
        1.8e-5, 0.001, GAS_FRACTION, 0.1, 0.01);
    assertEquals(999.0 * 9.81 * GAS_FRACTION * AREA, drag.interfacialShear * drag.interfacialAreaPerLength, 1e-13);
  }

  /** Verify signed backward Euler residuals at low and high slip with both liquids active. */
  @Test
  void implicitStepConservesMomentumAndRelaxesSubThresholdSlip() {
    InterfacialFriction law = new InterfacialFriction();
    law.getBubbleSizeClosure().setPrescribedDiameter(DIAMETER);
    double[] mass = {1.0, 2.0, 3.0};
    for (BubbleDragModel model : BubbleDragModel.values()) {
      if (model == BubbleDragModel.SCHILLER_NAUMANN) {
        continue;
      }
      law.setBubbleDragModel(model);
      for (double initial : new double[] {-1.0, -1e-12, 0.0, 1e-12, 1.0}) {
        double dt = 0.1;
        double[] result = DispersedBubbleDragSolver.relax(FlowRegime.DISPERSED_BUBBLE, mass,
            new double[] {initial, 0.0, 0.0}, 1, 1000, 1.8e-5, 0.001, 0.875, 0.1, 0.072, dt, law);
        double slip = result[0] - (result[1] + result[2]) / 5.0;
        double force = law.calcCorrectedBubbleDragForce(FlowRegime.BUBBLE, slip, 0.0, 1, 1000, 1.8e-5, 0.001, 0.875,
            0.1, 0.072);
        double tolerance = Math.abs(initial) * 1e-12;
        assertEquals(initial, result[0] + result[1] + result[2], tolerance);
        assertEquals(initial, slip + dt * 1.2 * force, tolerance);
        assertEquals(result[1] / 2, result[2] / 3, tolerance);
        assertTrue(initial == 0.0 ? slip == 0.0 : slip / initial > 0.0 && slip / initial < 1.0);
        assertTrue(result[0] * result[0] + result[1] * result[1] / 2 + result[2] * result[2] / 3 <= initial * initial);
      }
    }
  }

  /** Check that configuration alone does not activate the stiff source. */
  @Test
  void diameterIsBoundedAndModelIsOptIn() {
    TwoFluidPipe pipe = new TwoFluidPipe("bubble drag");
    assertEquals(BubbleDragModel.SCHILLER_NAUMANN, pipe.getBubbleDragModel());
    pipe.setBubbleDragModel(BubbleDragModel.TOMIYAMA_CONTAMINATED);
    assertFalse(pipe.isStiffBubbleDragEnabled());
    pipe.setEnableStiffBubbleDrag(true);
    assertEquals(BubbleDragModel.TOMIYAMA_CONTAMINATED, pipe.getBubbleDragModel());
    BubbleSizeClosure size = pipe.getBubbleSizeClosure();
    double original = size.estimateDiameter(0.1, 1000, 1, 9.81);
    size.setPrescribedDiameter(0.05);
    assertEquals(0.02, size.estimateDiameter(0.1, 1000, 1, 9.81), 1e-15);
    size.setPrescribedDiameter(0.0);
    assertEquals(original, size.estimateDiameter(0.1, 1000, 1, 9.81));
    assertThrows(IllegalArgumentException.class, () -> size.setPrescribedDiameter(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> size.setPrescribedDiameter(-0.01));
    assertThrows(IllegalArgumentException.class, () -> pipe.setBubbleDragModel(null));
  }
}

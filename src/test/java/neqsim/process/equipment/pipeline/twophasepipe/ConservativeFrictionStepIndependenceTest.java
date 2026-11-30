package neqsim.process.equipment.pipeline.twophasepipe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.PipeSection.FlowRegime;
import neqsim.process.equipment.pipeline.twophasepipe.closure.InterfacialFriction;
import neqsim.process.equipment.pipeline.twophasepipe.closure.WallFriction;

/**
 * The balance between a constant driving force and friction in the conservative friction step must not depend on the
 * step, and the friction relaxation of a face mass flow must be the linear friction step of the cell it leaves.
 */
class ConservativeFrictionStepIndependenceTest {
  /**
   * A gas cell is pushed by a constant force and held back by wall friction. With the resistance taken at the
   * frictionless predictor the balance velocity fell with the step: 6.955 m/s at 0.01 s, then 6.894, 6.360 and 3.108
   * m/s at the three steps used here.
   */
  @Test
  void gasForceBalanceIsTheSameForEveryStep() {
    TwoFluidSection section = section(120.0, 0.0, 8.0, 0.0);
    section.setFlowRegime(FlowRegime.SINGLE_PHASE_GAS);
    double[] force = {30.0, 0.0};
    double reference = balanceVelocities(section, force, 0.01)[0];
    assertTrue(reference > 1.0, "The reference balance velocity is " + reference + " m/s");
    for (double step : new double[] {0.5, 5.0, 50.0}) {
      double velocity = balanceVelocities(section, force, step)[0];
      assertEquals(reference, velocity, 1.0e-7 * reference, "step " + step + " s");
    }
  }

  /** Gas and a liquid film, each with its own driving force, coupled by interfacial drag. */
  @Test
  void gasAndFilmForceBalanceIsTheSameForEveryStep() {
    TwoFluidSection section = section(118.0, 4.0, 8.0, 1.0);
    double[] force = {30.0, 0.5};
    double[] reference = balanceVelocities(section, force, 0.01);
    assertTrue(reference[0] > 1.0 && reference[1] > 0.0,
        "The reference balance velocities are " + reference[0] + " and " + reference[1] + " m/s");
    for (double step : new double[] {0.5, 5.0, 50.0}) {
      double[] velocity = balanceVelocities(section, force, step);
      assertEquals(reference[0], velocity[0], 1.0e-6 * reference[0], "gas, step " + step + " s");
      assertEquals(reference[1], velocity[1], 1.0e-6 * reference[1], "liquid, step " + step + " s");
    }
  }

  /**
   * One step far longer than the friction time is the backward-Euler step with the wall force of the velocity it ends
   * with: it neither overshoots nor reverses.
   */
  @Test
  void longStepIsBackwardEulerWithTheWallForceOfTheEndVelocity() {
    TwoFluidSection section = section(120.0, 0.0, 0.0, 0.0);
    section.setFlowRegime(FlowRegime.SINGLE_PHASE_GAS);
    double mass = 120.0;
    double start = 40.0;
    double step = 1000.0;
    double[] state = section.getStateVector();
    state[3] = mass * start;
    double[] after = equations().applyConservativeFriction(new double[][] {state}, new TwoFluidSection[] {section},
        step)[0];
    double velocity = after[3] / after[0];
    assertTrue(velocity > 0.0 && velocity < 0.1 * start, "Velocity after the step: " + velocity + " m/s");
    double wallForce = new WallFriction().calculate(FlowRegime.SINGLE_PHASE_GAS, velocity, 0.0, section.getGasDensity(),
        section.getLiquidDensity(), section.getGasViscosity(), section.getLiquidViscosity(), 0.0, section.getDiameter(),
        section.getRoughness()).gasWallForcePerLength;
    assertEquals(0.0, mass * (velocity - start) + step * wallForce, 1.0e-7 * mass * start);
  }

  /** The evaluation velocity moves between the geometric mean and the velocity the resistance produced. */
  @Test
  void nextEvaluationVelocityIsBoundedByGeometricMeanAndSolution() {
    assertEquals(Math.sqrt(8.0 * 2.0),
        TwoFluidConservationEquations.nextFrictionEvaluationVelocity(8.0, 2.0, Double.NaN, Double.NaN), 1.0e-14);
    assertEquals(-Math.sqrt(8.0 * 2.0),
        TwoFluidConservationEquations.nextFrictionEvaluationVelocity(-8.0, -2.0, Double.NaN, Double.NaN), 1.0e-14);
    // A resistance independent of speed produced the same velocity twice: take that velocity.
    assertEquals(2.0, TwoFluidConservationEquations.nextFrictionEvaluationVelocity(4.0, 2.0, 8.0, 2.0), 1.0e-14);
    // A produced velocity that falls faster than the inverse of the evaluation velocity is treated as inverse.
    assertEquals(Math.sqrt(4.0 * 1.0), TwoFluidConservationEquations.nextFrictionEvaluationVelocity(4.0, 1.0, 2.0, 8.0),
        1.0e-14);
    // Opposite signs or rest: arithmetic mean.
    assertEquals(1.0, TwoFluidConservationEquations.nextFrictionEvaluationVelocity(3.0, -1.0, Double.NaN, Double.NaN),
        0.0);
    assertEquals(0.5, TwoFluidConservationEquations.nextFrictionEvaluationVelocity(0.0, 1.0, Double.NaN, Double.NaN),
        0.0);
  }

  /** The cell relaxation is the linear friction step of the cell; a phase the cell does not hold keeps no flow. */
  @Test
  void cellRelaxationIsTheLinearFrictionStepAndDropsAbsentPhases() {
    TwoFluidSection gasCell = section(120.0, 0.0, 8.0, 0.0);
    gasCell.setFlowRegime(FlowRegime.SINGLE_PHASE_GAS);
    TwoFluidSection wetCell = section(118.0, 4.0, 8.0, 1.0);
    TwoFluidSection[] sections = {gasCell, wetCell};
    double[][] state = {gasCell.getStateVector(), wetCell.getStateVector()};
    TwoFluidConservationEquations equations = equations();
    double step = 5.0;
    double[][][] relaxation = equations.calcConservativeFrictionCellRelaxation(state, sections, step);
    assertEquals(2, relaxation.length);
    for (int index = 0; index < 3; index++) {
      assertEquals(0.0, relaxation[0][1][index], 0.0, "the dry cell holds no oil");
      assertEquals(0.0, relaxation[0][index][1], 0.0, "the dry cell holds no oil");
      assertEquals(0.0, relaxation[0][2][index], 0.0, "water is absent");
      assertEquals(0.0, relaxation[1][2][index], 0.0, "water is absent");
      assertEquals(0.0, relaxation[1][index][2], 0.0, "water is absent");
    }
    assertTrue(relaxation[0][0][0] > 0.0 && relaxation[0][0][0] < 1.0, "Gas-cell relaxation " + relaxation[0][0][0]);
    assertTrue(relaxation[1][0][0] > 0.0 && relaxation[1][0][0] < 1.0);
    assertTrue(relaxation[1][1][1] > 0.0 && relaxation[1][1][1] < 1.0);
    // The gas drags the film and the film holds the gas back.
    assertTrue(relaxation[1][1][0] > 0.0 && relaxation[1][0][1] > 0.0);

    // The matrix is the friction step of the cell with its resistance held at the cell state.
    double[] wet = wetCell.getStateVector();
    double[] expected = TwoFluidConservationEquations.solveConservativeBulkFriction(new double[] {wet[0], wet[1]},
        new double[] {3.0, 0.2}, wallOf(wetCell), wetCell.getLiquidHoldup(), interfaceResistanceOf(wetCell), step);
    assertEquals(expected[0], relaxation[1][0][0] * 3.0 + relaxation[1][0][1] * 0.2, 1.0e-12);
    assertEquals(expected[1], relaxation[1][1][0] * 3.0 + relaxation[1][1][1] * 0.2, 1.0e-12);

    double[][][] none = equations.calcConservativeFrictionCellRelaxation(state, sections, 0.0);
    assertEquals(1.0, none[1][0][0], 0.0);
    assertEquals(1.0, none[1][1][1], 0.0);
    assertEquals(0.0, none[1][0][1], 0.0);
    assertEquals(0.0, none[0][1][1], 0.0);
    assertThrows(IllegalArgumentException.class,
        () -> equations.calcConservativeFrictionCellRelaxation(state, sections, -1.0));
    assertThrows(IllegalArgumentException.class,
        () -> equations.calcConservativeFrictionCellRelaxation(state, new TwoFluidSection[] {gasCell}, 1.0));
  }

  /**
   * In a balance between a driving force and friction, the friction step removes the momentum the force adds, and the
   * cell relaxation of that state is the same linear step.
   */
  @Test
  void cellRelaxationMatchesTheFrictionStepAtTheForceBalance() {
    TwoFluidSection section = section(120.0, 0.0, 8.0, 0.0);
    section.setFlowRegime(FlowRegime.SINGLE_PHASE_GAS);
    double step = 5.0;
    double force = 30.0;
    double velocity = balanceVelocities(section, new double[] {force, 0.0}, step)[0];
    double[] state = section.getStateVector();
    state[3] = state[0] * velocity;
    double[][][] relaxation = equations().calcConservativeFrictionCellRelaxation(new double[][] {state},
        new TwoFluidSection[] {section}, step);
    // balance: momentum = R * (momentum + step * force)
    assertEquals(state[3], relaxation[0][0][0] * (state[3] + step * force), 1.0e-6 * state[3]);
  }

  /**
   * Above about 1.9 m/s the wall resistance of a thin oil film leaves its constant laminar value and rises nearly four
   * times as fast as its speed. The fixed-point iteration, which assumes at most proportional growth, left the film 2 %
   * from the velocity its resistance was evaluated at. The step must end at a velocity that reproduces itself.
   */
  @Test
  void steeplyRisingFilmResistanceIsEvaluatedAtTheVelocityTheStepEndsWith() {
    TwoFluidSection section = section(120.0, 0.0045, 8.3, 5.0);
    double step = 6.25;
    double[] state = section.getStateVector();
    double[] end = endVelocities(section, step);
    assertTrue(end[1] > 1.9 && end[1] < 2.1, "The film ends at " + end[1] + " m/s");
    double[] reproduced = producedVelocities(section, state, end[0], end[1], step);
    assertEquals(end[0], reproduced[0], 1.0e-8 * end[0], "gas");
    assertEquals(end[1], reproduced[1], 1.0e-8 * end[0], "film");
  }

  /**
   * The smooth-interface friction factor jumps where the gas layer turns turbulent, so no gas velocity reproduces
   * itself: the laminar resistance produces a velocity above the jump and the turbulent one a velocity below it. The
   * step must end at the jump. Before, it ended 10 % below it, at a velocity both of whose neighbours produced 6.6 m/s.
   */
  @Test
  void frictionFactorJumpEndsTheStepAtTheJump() {
    TwoFluidSection section = thinGasLayer(20.0, 0.65);
    double step = 0.1;
    double[] state = section.getStateVector();
    double[] end = endVelocities(section, step);
    double[] below = producedVelocities(section, state, end[0] * (1.0 - 1.0e-6), end[1], step);
    double[] above = producedVelocities(section, state, end[0] * (1.0 + 1.0e-6), end[1], step);
    assertTrue(below[0] - above[0] > 0.1 * end[0],
        "No jump at " + end[0] + " m/s: " + below[0] + " and " + above[0] + " m/s");
    assertTrue(above[0] < end[0] && end[0] < below[0],
        "The gas ends at " + end[0] + " m/s, not between " + above[0] + " and " + below[0] + " m/s");
    assertTrue(Math.min(below[1], above[1]) <= end[1] && end[1] <= Math.max(below[1], above[1]),
        "The liquid ends at " + end[1] + " m/s, outside " + below[1] + " and " + above[1] + " m/s");
  }

  /**
   * Apply one friction step to the state of a cell.
   *
   * @param section cell whose state is the predictor
   * @param step step in seconds
   * @return gas and liquid velocity in m/s after the step
   */
  private static double[] endVelocities(TwoFluidSection section, double step) {
    double[] state = section.getStateVector();
    double[] after = equations().applyConservativeFriction(new double[][] {state}, new TwoFluidSection[] {section},
        step)[0];
    assertEquals(state[0], after[0], 0.0);
    assertEquals(state[1], after[1], 0.0);
    return new double[] {after[3] / after[0], after[4] / after[1]};
  }

  /**
   * Solve the linear friction step of a predictor with the resistances of given phase velocities, evaluated
   * independently of the equations.
   *
   * @param section cell that supplies geometry, properties and regime
   * @param predictor conservative state before the friction step
   * @param gasVelocity gas velocity in m/s at which the resistances are evaluated
   * @param liquidVelocity liquid velocity in m/s at which the resistances are evaluated
   * @param step step in seconds
   * @return gas and liquid velocity in m/s those resistances produce
   */
  private static double[] producedVelocities(TwoFluidSection section, double[] predictor, double gasVelocity,
      double liquidVelocity, double step) {
    TwoFluidSection evaluation = section.clone();
    evaluation.setGasVelocity(gasVelocity);
    evaluation.setLiquidVelocity(liquidVelocity);
    evaluation.setOilVelocity(liquidVelocity);
    double[] momenta = TwoFluidConservationEquations.solveConservativeBulkFriction(
        new double[] {predictor[0], predictor[1]}, new double[] {predictor[3], predictor[4]}, wallOf(evaluation),
        evaluation.getLiquidHoldup(), interfaceResistanceOf(evaluation), step);
    return new double[] {momenta[0] / predictor[0], momenta[1] / predictor[1]};
  }

  /**
   * Wall resistances of a cell at its own velocities, evaluated independently of the equations.
   *
   * @param section cell state
   * @return wall friction of the regime of the cell
   */
  private static WallFriction.WallFrictionResult wallOf(TwoFluidSection section) {
    return new WallFriction().calculate(section.getFlowRegime(), section.getGasVelocity(), section.getLiquidVelocity(),
        section.getGasDensity(), section.getLiquidDensity(), section.getGasViscosity(), section.getLiquidViscosity(),
        section.getLiquidHoldup(), section.getDiameter(), section.getRoughness());
  }

  /**
   * Gas-liquid resistance of a cell at its own slip, evaluated independently of the equations.
   *
   * @param section cell state
   * @return interfacial force per length divided by the slip in kg/(m s)
   */
  private static double interfaceResistanceOf(TwoFluidSection section) {
    InterfacialFriction.InterfacialFrictionResult drag = new InterfacialFriction().calculate(section.getFlowRegime(),
        section.getGasVelocity(), section.getLiquidVelocity(), section.getGasDensity(), section.getLiquidDensity(),
        section.getGasViscosity(), section.getLiquidViscosity(), section.getLiquidHoldup(), section.getDiameter(),
        section.getSurfaceTension());
    return drag.interfacialShear * drag.interfacialAreaPerLength
        / (section.getGasVelocity() - section.getLiquidVelocity());
  }

  /**
   * Repeat "add the force, then apply friction" until the phase velocities stop changing.
   *
   * @param section closure state of the cell
   * @param force gas and liquid driving force in N/m
   * @param step step in seconds
   * @return gas and liquid velocity in m/s at the balance
   */
  private static double[] balanceVelocities(TwoFluidSection section, double[] force, double step) {
    TwoFluidConservationEquations equations = equations();
    TwoFluidSection[] sections = {section};
    double[] state = section.getStateVector();
    double liquidMass = state[1] + state[2];
    double time = 0.0;
    double[] previous = {Double.NaN, Double.NaN};
    for (int iteration = 0; iteration < 2000000; iteration++) {
      double[] pushed = state.clone();
      pushed[3] += step * force[0];
      pushed[4] += step * force[1];
      state = equations.applyConservativeFriction(new double[][] {pushed}, sections, step)[0];
      time += step;
      double[] velocity = {state[3] / state[0], liquidMass > 0.0 ? state[4] / liquidMass : 0.0};
      if (time > 20.0 && Math.abs(velocity[0] - previous[0]) <= 1.0e-13 * Math.abs(velocity[0])
          && Math.abs(velocity[1] - previous[1]) <= 1.0e-13 * Math.abs(velocity[1])) {
        return velocity;
      }
      previous = velocity;
    }
    throw new IllegalStateException("No force balance was reached with a step of " + step + " s");
  }

  /** @return equations with the conservative friction step selected */
  private static TwoFluidConservationEquations equations() {
    TwoFluidConservationEquations equations = new TwoFluidConservationEquations();
    equations.setConservativeFrictionEnabled(true);
    return equations;
  }

  /**
   * Create one cell of a 1.01 m pipe at 100 bara with gas and, optionally, an oil film.
   *
   * @param gasMass gas mass per length in kg/m
   * @param oilMass oil mass per length in kg/m
   * @param gasVelocity gas velocity in m/s
   * @param oilVelocity oil velocity in m/s
   * @return cell with consistent conservative and primitive state
   */
  private static TwoFluidSection section(double gasMass, double oilMass, double gasVelocity, double oilVelocity) {
    TwoFluidSection section = new TwoFluidSection(5.0, 10.0, 1.0128, 0.0);
    section.setRoughness(45.0e-6);
    section.setGasDensity(150.0);
    section.setOilDensity(500.0);
    section.setWaterDensity(1000.0);
    section.setLiquidDensity(500.0);
    section.setGasViscosity(1.5e-5);
    section.setLiquidViscosity(2.0e-4);
    section.setOilViscosity(2.0e-4);
    section.setWaterViscosity(1.0e-3);
    section.setSurfaceTension(0.01);
    section.setPressure(1.0e7);
    section.setTemperature(277.15);
    section.setFlowRegime(FlowRegime.STRATIFIED_WAVY);
    return withState(section, gasMass, oilMass, gasVelocity, oilVelocity);
  }

  /**
   * Create one nearly liquid-filled cell of a 76 mm pipe in smooth stratified flow: 1 % low-pressure gas over oil.
   *
   * @param gasVelocity gas velocity in m/s
   * @param oilVelocity oil velocity in m/s
   * @return cell with consistent conservative and primitive state
   */
  private static TwoFluidSection thinGasLayer(double gasVelocity, double oilVelocity) {
    double diameter = 0.0762;
    double area = Math.PI * diameter * diameter / 4.0;
    TwoFluidSection section = new TwoFluidSection(5.0, 10.0, diameter, 0.0);
    section.setRoughness(45.0e-6);
    section.setGasDensity(2.5);
    section.setOilDensity(856.0);
    section.setWaterDensity(1000.0);
    section.setLiquidDensity(856.0);
    section.setGasViscosity(1.8e-5);
    section.setLiquidViscosity(0.02);
    section.setOilViscosity(0.02);
    section.setWaterViscosity(1.0e-3);
    section.setSurfaceTension(0.01);
    section.setPressure(1.0e7);
    section.setTemperature(277.15);
    section.setFlowRegime(FlowRegime.STRATIFIED_SMOOTH);
    return withState(section, 0.01 * area * 2.5, 0.99 * area * 856.0, gasVelocity, oilVelocity);
  }

  /**
   * Give a cell its conservative state, phase velocities, stratified geometry and interfacial shear.
   *
   * @param section cell with geometry, properties and regime
   * @param gasMass gas mass per length in kg/m
   * @param oilMass oil mass per length in kg/m
   * @param gasVelocity gas velocity in m/s
   * @param oilVelocity oil velocity in m/s
   * @return the same cell
   */
  private static TwoFluidSection withState(TwoFluidSection section, double gasMass, double oilMass, double gasVelocity,
      double oilVelocity) {
    section.setRegimeWeights(null);
    section
        .setStateVector(new double[] {gasMass, oilMass, 0.0, gasMass * gasVelocity, oilMass * oilVelocity, 0.0, 1.0e6});
    section.extractPrimitiveVariables();
    section.setGasVelocity(gasVelocity);
    section.setOilVelocity(oilVelocity);
    section.setWaterVelocity(0.0);
    section.setLiquidVelocity(oilVelocity);
    section.updateStratifiedGeometry();
    InterfacialFriction.InterfacialFrictionResult drag = new InterfacialFriction().calculate(section.getFlowRegime(),
        gasVelocity, oilVelocity, section.getGasDensity(), section.getLiquidDensity(), section.getGasViscosity(),
        section.getLiquidViscosity(), section.getLiquidHoldup(), section.getDiameter(), section.getSurfaceTension());
    section.setInterfacialShear(drag.interfacialShear);
    section.setInterfacialWidth(drag.interfacialAreaPerLength);
    return section;
  }
}

package neqsim.fluidmechanics.flowsystem.twophaseflowsystem.twophasepipeflowsystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import neqsim.fluidmechanics.flownode.FlowNodeInterface;
import neqsim.fluidmechanics.flowsolver.twophaseflowsolver.twophasepipeflowsolver.TwoPhaseFixedStaggeredGridSolver;
import neqsim.fluidmechanics.flowsolver.twophaseflowsolver.twophasepipeflowsolver.TwoPhaseFixedStaggeredGridSolver.MassTransferMode;
import neqsim.fluidmechanics.geometrydefinitions.pipe.PipeData;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Steady gas lift with a separately injected gas stream and a live oil.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class VerticalGasLiftTest {
  private static final String[] NAMES = {"CO2", "methane", "ethane", "propane", "n-butane", "n-pentane", "n-hexane",
      "n-heptane", "n-octane", "nC10"};
  private static final double[] FEED = {2, 42, 7, 5, 4, 4, 4, 5, 5, 22};
  // CO2 absorption and hydrocarbon evaporation coexist, exercising both signs of the film rate.
  private static final double[] GAS = {0.12, 0.88, 0, 0, 0, 0, 0, 0, 0, 0};

  /**
   * Flash the reservoir stream alone, then inject lift gas without re-equilibrating the feed.
   *
   * @param lift lift gas in mol/s
   * @return phase-specific inlet
   */
  private SystemInterface feed(double lift) {
    SystemInterface reservoir = new SystemSrkEos(363.15, 120.0);
    for (int c = 0; c < NAMES.length; c++) {
      reservoir.addComponent(NAMES[c], FEED[c]);
    }
    reservoir.setMixingRule(2);
    new ThermodynamicOperations(reservoir).TPflash();
    SystemInterface fluid = new SystemSrkEos(363.15, 120.0);
    for (int c = 0; c < NAMES.length; c++) {
      double gas = reservoir.getPhase("gas").getComponent(c).getNumberOfMolesInPhase();
      fluid.addComponent(NAMES[c], gas + lift * GAS[c], 0);
      fluid.addComponent(NAMES[c], FEED[c] - gas, 1);
    }
    fluid.setMixingRule(2);
    fluid.initProperties();
    return fluid;
  }

  /**
   * Use explicit coordinates without a flow pattern or angle override.
   *
   * @param fluid inlet
   * @param length rise in metres
   * @param nodes number of interior cells
   * @return initialized tubing
   */
  private TwoPhasePipeFlowSystem tubing(SystemInterface fluid, double length, int nodes) {
    TwoPhasePipeFlowSystem pipe = new TwoPhasePipeFlowSystem();
    pipe.setInletThermoSystem(fluid);
    pipe.setNumberOfLegs(1);
    pipe.setNumberOfNodesInLeg(nodes);
    pipe.setEquipmentGeometry(new PipeData[] {new PipeData(0.1), new PipeData(0.1)});
    pipe.setLegPositions(new double[] {0, length});
    pipe.setLegHeights(new double[] {0, length});
    // Exercise both the fully specified JPype case and implicit adiabatic boundaries on refined grids.
    if (nodes == 20) {
      pipe.setLegOuterTemperatures(new double[] {363.15, 363.15});
      pipe.setLegOuterHeatTransferCoefficients(new double[2]);
      pipe.setLegWallHeatTransferCoefficients(new double[2]);
    }
    pipe.createSystem();
    pipe.init();
    pipe.enableNonEquilibriumMassTransfer();
    return pipe;
  }

  /**
   * Check every node against the independent feed, including the outlet boundary.
   *
   * @param pipe tubing
   * @param lift lift gas in mol/s
   * @return outlet pressure in bara
   */
  private double checkProfile(TwoPhasePipeFlowSystem pipe, double lift) {
    double[] pressures = pipe.getPressureProfile();
    double[] holdup = pipe.getLiquidHoldupProfile();
    double[] transfer = pipe.getMassTransferProfile(1);
    double[] gasVelocity = pipe.getSuperficialVelocityProfile(0);
    double[] positions = pipe.getPositionProfile();
    assertEquals(pipe.getSystemLength(), positions[positions.length - 1], 1e-10);
    assertEquals(pipe.getTotalPressureDrop(), pipe.getFrictionalPressureDrop() + pipe.getGravitationalPressureDrop(),
        1e-7);
    assertEquals(0.0, pipe.getEnergyBalanceError(), 1e-7);
    assertEquals(120.0, pressures[0], 1e-8);
    assertEquals(0.0, transfer[0], 1e-9);
    for (int i = 0; i < pressures.length; i++) {
      FlowNodeInterface node = pipe.getNode(i);
      SystemInterface fluid = node.getBulkSystem();
      assertTrue(pressures[i] > 1.0 && (i == 0 || pressures[i] < pressures[i - 1]), "Pressure at " + i);
      assertTrue(holdup[i] > 0.1 && holdup[i] < 0.98, "Liquid holdup at " + i);
      assertTrue(i == 0 || Math.abs(holdup[i] - holdup[i - 1]) < 0.08, "Holdup jump at " + i);
      assertTrue(node.getVelocity(0) > node.getVelocity(1) && node.getVelocity(0) < 30.0);
      assertEquals(node.getVelocity(0) * (1 - holdup[i]), gasVelocity[i], 1e-9);
      assertEquals(pipe.getTotalMolarMassTransferRate(1, i), transfer[i], 1e-9);
      for (int c = 0; c < NAMES.length; c++) {
        double gas = fluid.getPhase(0).getComponent(c).getNumberOfMolesInPhase();
        double liquid = fluid.getPhase(1).getComponent(c).getNumberOfMolesInPhase();
        assertTrue(gas >= 0 && liquid >= 0);
        assertEquals(FEED[c] + lift * GAS[c], gas + liquid, 1e-8, "Balance of " + NAMES[c] + " at " + i);
      }
    }
    assertEquals(0.0, pipe.getMassBalanceError(), 1e-9);
    return pressures[pressures.length - 1];
  }

  /**
   * Check mode restrictions on the applied flows, including the legacy JPype entry point.
   *
   * @param mode direction of permitted transfer
   */
  @ParameterizedTest
  @EnumSource(MassTransferMode.class)
  void transfersWithoutChangingFeed(MassTransferMode mode) {
    SystemInterface fluid = feed(40);
    TwoPhasePipeFlowSystem pipe = tubing(fluid, 300, 20);
    pipe.setMassTransferMode(mode);
    pipe.solveSteadyState(2);
    double outlet = checkProfile(pipe, 40);
    assertTrue(outlet > 100 && outlet < 119);
    TwoPhaseFixedStaggeredGridSolver solver = (TwoPhaseFixedStaggeredGridSolver) pipe.getSolver();
    double exchanged = 0.0;
    for (int c = 0; c < NAMES.length; c++) {
      double inlet = fluid.getPhase(1).getComponent(c).getNumberOfMolesInPhase();
      assertEquals(inlet, pipe.getNode(0).getBulkSystem().getPhase(1).getComponent(c).getNumberOfMolesInPhase(), 1e-9);
      assertEquals(pipe.getTotalMassTransferRate(c), solver.getCumulativeMassTransfer(c), 1e-9);
      double last = 0;
      for (double amount : pipe.getMassTransferProfile(c)) {
        assertTrue(mode != MassTransferMode.DISSOLUTION_ONLY || amount >= last - 1e-10);
        assertTrue(mode != MassTransferMode.EVAPORATION_ONLY || amount <= last + 1e-10);
        exchanged += Math.abs(amount - last);
        last = amount;
      }
    }
    assertTrue(exchanged > 1e-4, "Film transfer must not be disabled");
    assertEquals(0.0, pipe.getTotalHeatLoss(), 1e-8);
    if (mode == MassTransferMode.DISSOLUTION_ONLY) {
      TwoPhasePipeFlowSystem fine = tubing(feed(40), 300, 60);
      fine.setMassTransferMode(mode);
      fine.solve();
      assertEquals(outlet, checkProfile(fine, 40), 0.2);
      assertEquals(pipe.getTotalMassTransferRate(0), fine.getTotalMassTransferRate(0), 0.02);
    }
    if (mode == MassTransferMode.BIDIRECTIONAL) {
      assertTrue(pipe.getTotalMassTransferRate(0) > 0.1);
      assertTrue(pipe.getTotalMassTransferRate(1) < -0.1);
    }
  }

  /** A short contact transfers less CO2 than instantaneous equilibrium at the inlet. */
  @Test
  void finiteRateAtShortContact() {
    SystemInterface fluid = feed(40);
    TwoPhasePipeFlowSystem pipe = tubing(fluid, 0.1, 4);
    pipe.solve();
    double initial = fluid.getPhase(1).getComponent(0).getNumberOfMolesInPhase();
    new ThermodynamicOperations(fluid).TPflash();
    double equilibrium = fluid.getPhase("oil").getComponent(0).getNumberOfMolesInPhase() - initial;
    double applied = pipe.getTotalMassTransferRate(0);
    assertTrue(applied > 0.0 && applied < equilibrium * 0.5);
  }

  /** Check the gas-lift trend, grid sensitivity, deep tubing and repeatability. */
  @Test
  void gridAndLiftSensitivity() {
    double previous = 0.0;
    for (double lift : new double[] {0, 5, 40}) {
      TwoPhasePipeFlowSystem pipe = tubing(feed(lift), 300, 20);
      pipe.solve();
      double pressure = checkProfile(pipe, lift);
      assertTrue(pressure > previous);
      previous = pressure;
    }
    TwoPhasePipeFlowSystem fine = tubing(feed(40), 300, 60);
    fine.solve();
    assertEquals(previous, checkProfile(fine, 40), 0.2);
    TwoPhasePipeFlowSystem deep = tubing(feed(40), 1500, 60);
    deep.solve();
    double outlet = checkProfile(deep, 40);
    assertTrue(outlet > 30 && outlet < 100);
    deep.solve();
    assertEquals(outlet, checkProfile(deep, 40), 1e-5);
  }

  /** Check that the factory solves and invalid geometry and impossible heads fail explicitly. */
  @Test
  void verticalFactoryAndPressureLimit() {
    SystemInterface fluid = feed(40);
    assertThrows(IllegalArgumentException.class, () -> TwoPhasePipeFlowSystem.verticalPipe(fluid, 1500, 0.1, 20, true));
    TwoPhasePipeFlowSystem pipe = TwoPhasePipeFlowSystem.verticalPipe(fluid, 0.1, 300, 20, true);
    pipe.solveWithMassTransfer();
    checkProfile(pipe, 40);
    TwoPhasePipeFlowSystem impossible = tubing(fluid, 100000, 3);
    IllegalStateException error = assertThrows(IllegalStateException.class, impossible::solve);
    assertTrue(error.getMessage().contains("pressure") && error.getMessage().contains("node"));
  }
}

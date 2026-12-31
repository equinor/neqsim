package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.util.monitor.HXResponse;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemWaterIF97;

/**
 * Checks of the optional second-order cell scheme and the homogeneous-equilibrium thermal cells.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class HeatExchangerEquilibriumCellsTest {
  /**
   * Builds an equal-capacity water exchanger with a known counterflow effectiveness.
   *
   * @param cells number of thermal cells
   * @param secondOrder true to select the second-order cell scheme
   * @return exchanger initialized at its steady state
   */
  private HeatExchanger waterExchanger(int cells, boolean secondOrder) {
    SystemWaterIF97 first = new SystemWaterIF97(353.15, 5.0);
    first.setTotalFlowRate(1.0, "kg/sec");
    SystemWaterIF97 second = new SystemWaterIF97(293.15, 3.0);
    second.setTotalFlowRate(1.0, "kg/sec");
    Stream hot = new Stream("HOT", first);
    Stream cold = new Stream("COLD", second);
    hot.run();
    cold.run();
    HeatExchanger exchanger = new HeatExchanger("E-101", hot, cold);
    exchanger.setDynamicModelEnabled(true);
    exchanger.setThermalCellCount(cells);
    exchanger.setThermalSecondOrderCellsEnabled(secondOrder);
    exchanger.setWallMass(250.0);
    exchanger.setWallCp(500.0);
    exchanger.setShellHoldupVolume(0.20);
    exchanger.setTubeHoldupVolume(0.15);
    exchanger.setHeatTransferArea(10.0);
    exchanger.setShellSideHtc(2000.0);
    exchanger.setTubeSideHtc(2000.0);
    exchanger.run();
    return exchanger;
  }

  /**
   * Builds a wet-gas cooler whose gas passes its water dew point when enough coolant flows.
   *
   * @param coolantKgPerSecond coolant mass flow in kg/s
   * @param cells number of thermal cells
   * @param equilibrium true to accept equilibrium phase change in the cells
   * @return configured exchanger that has not been run
   */
  private HeatExchanger wetGasCooler(double coolantKgPerSecond, int cells, boolean equilibrium) {
    SystemSrkEos gas = new SystemSrkEos(423.15, 100.0);
    gas.addComponent("methane", 0.93);
    gas.addComponent("ethane", 0.05);
    gas.addComponent("water", 0.02);
    gas.setMixingRule("classic");
    gas.setTotalFlowRate(1.0, "kg/sec");
    SystemWaterIF97 coolant = new SystemWaterIF97(300.15, 10.0);
    coolant.setTotalFlowRate(coolantKgPerSecond, "kg/sec");
    Stream hot = new Stream("WET GAS", gas);
    Stream cold = new Stream("COOLANT", coolant);
    hot.run();
    cold.run();
    HeatExchanger exchanger = new HeatExchanger("E-201", hot, cold);
    exchanger.setDynamicModelEnabled(true);
    exchanger.setThermalCellCount(cells);
    exchanger.setThermalSecondOrderCellsEnabled(true);
    exchanger.setThermalPhaseEquilibriumEnabled(equilibrium);
    exchanger.setWallMass(250.0);
    exchanger.setWallCp(500.0);
    exchanger.setShellHoldupVolume(0.20);
    exchanger.setTubeHoldupVolume(0.15);
    exchanger.setHeatTransferArea(10.0);
    exchanger.setShellSideHtc(2000.0);
    exchanger.setTubeSideHtc(2000.0);
    return exchanger;
  }

  /**
   * Calculates the heat released by one side from its connected stream enthalpies.
   *
   * @param exchanger solved exchanger
   * @param side stream index
   * @return inlet minus outlet enthalpy flow in W
   */
  private double enthalpyRelease(HeatExchanger exchanger, int side) {
    StreamInterface inlet = exchanger.getInStream(side);
    StreamInterface outlet = exchanger.getOutStream(side);
    // Stream fluids carry their flow, so the total enthalpy is an enthalpy flow in W and is zero at zero flow.
    return inlet.getFluid().getEnthalpy() - outlet.getFluid().getEnthalpy();
  }

  /**
   * Checks an accepted interval against its first-law receipt, relative to the energy passed through both sides.
   *
   * <p>
   * The net boundary energy vanishes at steady state, so the gross enthalpy throughput of the interval is the scale.
   * The absolute term covers the solver bound of 1e-5 W per node over the interval.
   * </p>
   *
   * @param exchanger exchanger after an accepted transient interval
   * @param seconds interval duration in seconds
   */
  private void assertClosedInterval(HeatExchanger exchanger, double seconds) {
    double throughput = seconds * (Math.abs(enthalpyRelease(exchanger, 0)) + Math.abs(enthalpyRelease(exchanger, 1)));
    double solverBound = 3.0 * exchanger.getThermalCellCount() * 1.0e-5 * seconds;
    assertEquals(0.0, exchanger.getLastThermalBalance().getResidualJ(), 1.0e-6 * throughput + solverBound + 1.0e-4);
  }

  /** The second-order scheme must halve its cell size error by about four and beat first order with fewer cells. */
  @Test
  void secondOrderCellsRefineQuadraticallyTowardsAnalyticalEffectiveness() {
    double ntu = 10000.0 / 4182.0;
    double expected = 353.15 - 60.0 * ntu / (1.0 + ntu);
    double[] outlet = new double[3];
    int[] counts = {8, 16, 32};
    for (int index = 0; index < counts.length; index++) {
      HeatExchanger exchanger = waterExchanger(counts[index], true);
      outlet[index] = exchanger.getOutStream(0).getTemperature();
      assertEquals(enthalpyRelease(exchanger, 0), -enthalpyRelease(exchanger, 1), 1.0e-4);
      assertEquals(enthalpyRelease(exchanger, 0), exchanger.getDuty(), 1.0e-4);
    }
    assertTrue(Math.abs(outlet[2] - outlet[1]) < 0.35 * Math.abs(outlet[1] - outlet[0]));
    double firstOrderError = Math.abs(waterExchanger(32, false).getOutStream(0).getTemperature() - expected);
    assertTrue(Math.abs(outlet[0] - expected) < 0.5 * firstOrderError);
    assertTrue(Math.abs(outlet[2] - expected) < 0.2);
  }

  /** A stagnant side must relax to the wall and a nearly stagnant side must not overshoot the hot inlet. */
  @Test
  void secondOrderCellsStayMonotoneAtZeroAndLowFlow() {
    HeatExchanger exchanger = waterExchanger(8, true);
    exchanger.getInStream(1).setFlowRate(0.0, "kg/sec");
    exchanger.getInStream(1).run();
    for (int step = 0; step < 100; step++) {
      exchanger.runTransient(50.0, UUID.randomUUID());
      assertClosedInterval(exchanger, 50.0);
      for (int side = 0; side < 2; side++) {
        double temperature = exchanger.getOutStream(side).getTemperature();
        assertTrue(temperature >= 293.15 - 1.0e-6 && temperature <= 353.15 + 1.0e-6);
      }
    }
    assertEquals(353.15, exchanger.getOutStream(0).getTemperature(), 0.05);
    assertEquals(353.15, exchanger.getOutStream(1).getTemperature(), 0.05);

    HeatExchanger trickle = waterExchanger(8, true);
    trickle.getInStream(1).setFlowRate(0.001, "kg/sec");
    trickle.getInStream(1).run();
    trickle.run();
    assertTrue(trickle.getOutStream(1).getTemperature() <= 353.15 + 1.0e-6);
    assertEquals(353.15, trickle.getOutStream(1).getTemperature(), 0.05);
    assertEquals(enthalpyRelease(trickle, 0), -enthalpyRelease(trickle, 1), 1.0e-4);
  }

  /** The default contract still rejects condensation, while equilibrium cells solve it with a closed balance. */
  @Test
  void equilibriumCellsCondenseWetGasWithClosedBalanceAndCellRefinement() {
    HeatExchanger guarded = wetGasCooler(1.0, 8, false);
    assertEquals(1, guarded.getInStream(0).getFluid().getNumberOfPhases());
    assertThrows(IllegalArgumentException.class, () -> guarded.run());

    double[] outlet = new double[3];
    int[] counts = {8, 16, 32};
    for (int index = 0; index < counts.length; index++) {
      HeatExchanger exchanger = wetGasCooler(1.0, counts[index], true);
      exchanger.run();
      StreamInterface gasOut = exchanger.getOutStream(0);
      assertEquals(2, gasOut.getFluid().getNumberOfPhases());
      assertTrue(gasOut.getFluid().hasPhaseType("aqueous"));
      double released = enthalpyRelease(exchanger, 0);
      assertTrue(released > 0.0);
      assertEquals(released, -enthalpyRelease(exchanger, 1), 1.0e-6 * released);
      assertEquals(released, exchanger.getDuty(), 1.0e-6 * released);
      assertTrue(gasOut.getTemperature() > exchanger.getInStream(1).getTemperature());
      assertTrue(exchanger.getOutStream(1).getTemperature() < exchanger.getInStream(0).getTemperature());
      outlet[index] = gasOut.getTemperature();
    }
    assertTrue(Math.abs(outlet[1] - outlet[0]) < 0.1);
    assertTrue(Math.abs(outlet[2] - outlet[1]) < 0.5 * Math.abs(outlet[1] - outlet[0]) + 1.0e-3);
  }

  /** A dry stream must give the same result with and without the equilibrium option. */
  @Test
  void equilibriumOptionDoesNotChangeSinglePhaseResult() {
    HeatExchanger singlePhase = wetGasCooler(0.02, 8, false);
    HeatExchanger equilibrium = wetGasCooler(0.02, 8, true);
    singlePhase.run();
    equilibrium.run();
    assertEquals(1, equilibrium.getOutStream(0).getFluid().getNumberOfPhases());
    for (int side = 0; side < 2; side++) {
      assertEquals(singlePhase.getOutStream(side).getTemperature(), equilibrium.getOutStream(side).getTemperature(),
          1.0e-6);
    }
    singlePhase.runTransient(5.0, UUID.randomUUID());
    equilibrium.runTransient(5.0, UUID.randomUUID());
    assertEquals(singlePhase.getThermalInventoryEnergyJ(), equilibrium.getThermalInventoryEnergyJ(),
        1.0e-9 * Math.abs(singlePhase.getThermalInventoryEnergyJ()));
  }

  /** Condensation must appear and disappear during transients and return to the independent steady states. */
  @Test
  void equilibriumTransientCrossesDewPointBothWaysAndConserves() {
    HeatExchanger exchanger = wetGasCooler(0.02, 8, true);
    exchanger.run();
    double dryOutlet = exchanger.getOutStream(0).getTemperature();
    assertEquals(1, exchanger.getOutStream(0).getFluid().getNumberOfPhases());

    exchanger.getInStream(1).setFlowRate(1.0, "kg/sec");
    exchanger.getInStream(1).run();
    boolean condensed = false;
    for (int step = 0; step < 150; step++) {
      exchanger.runTransient(20.0, UUID.randomUUID());
      assertClosedInterval(exchanger, 20.0);
      condensed |= exchanger.getOutStream(0).getFluid().getNumberOfPhases() == 2;
    }
    assertTrue(condensed);
    HeatExchanger wetSteady = wetGasCooler(1.0, 8, true);
    wetSteady.run();
    assertEquals(2, exchanger.getOutStream(0).getFluid().getNumberOfPhases());
    assertEquals(wetSteady.getOutStream(0).getTemperature(), exchanger.getOutStream(0).getTemperature(), 0.02);
    assertEquals(wetSteady.getOutStream(1).getTemperature(), exchanger.getOutStream(1).getTemperature(), 0.02);

    exchanger.getInStream(1).setFlowRate(0.02, "kg/sec");
    exchanger.getInStream(1).run();
    for (int step = 0; step < 200; step++) {
      exchanger.runTransient(500.0, UUID.randomUUID());
      assertClosedInterval(exchanger, 500.0);
    }
    assertEquals(1, exchanger.getOutStream(0).getFluid().getNumberOfPhases());
    assertEquals(dryOutlet, exchanger.getOutStream(0).getTemperature(), 0.02);
  }

  /** Mole-fraction round-off from rescaled stream flows is accepted; a real composition change is still rejected. */
  @Test
  void acceptsMoleFractionRoundOffButRejectsCompositionChange() {
    HeatExchanger exchanger = wetGasCooler(1.0, 4, true);
    exchanger.run();
    exchanger.runTransient(5.0, UUID.randomUUID());
    exchanger.getInStream(0).getFluid().setMolarComposition(new double[] {0.93 + 2.0e-11, 0.05, 0.02 - 2.0e-11});
    exchanger.getInStream(0).run();
    exchanger.runTransient(5.0, UUID.randomUUID());
    assertEquals(10.0, exchanger.getTime(), 0.0);

    double energy = exchanger.getThermalInventoryEnergyJ();
    exchanger.getInStream(0).getFluid().setMolarComposition(new double[] {0.93 + 1.0e-6, 0.05, 0.02 - 1.0e-6});
    exchanger.getInStream(0).run();
    assertThrows(IllegalArgumentException.class, () -> exchanger.runTransient(5.0, UUID.randomUUID()));
    assertEquals(energy, exchanger.getThermalInventoryEnergyJ(), 0.0);
    assertEquals(10.0, exchanger.getTime(), 0.0);
  }

  /** The selected options are part of the reported model, the snapshot, the copy and the inventory contract. */
  @Test
  void optionsAreReportedRestoredCopiedAndRequireReinitializationWhenChanged() {
    HeatExchanger exchanger = wetGasCooler(1.0, 4, true);
    exchanger.run();
    assertEquals("HOMOGENEOUS_EQUILIBRIUM_FIXED_COMPOSITION_FIXED_PRESSURE_COUNTERFLOW_CELLS_AND_WALL"
        + "_FLOW_WEIGHTED_FILM_TEMPERATURE", new HXResponse(exchanger).getThermalModel());
    assertEquals(Boolean.TRUE, exchanger.getThermalConfiguration().get("phaseEquilibriumEnabled"));
    assertEquals(Boolean.TRUE, exchanger.getThermalConfiguration().get("secondOrderCellsEnabled"));
    HeatExchanger.Snapshot snapshot = exchanger.captureTransientState();
    exchanger.getInStream(0).setTemperature(400.0);
    exchanger.getInStream(0).run();
    exchanger.runTransient(5.0, UUID.randomUUID());
    double accepted = exchanger.getThermalInventoryEnergyJ();

    exchanger.setThermalPhaseEquilibriumEnabled(false);
    assertThrows(IllegalArgumentException.class, () -> exchanger.runTransient(5.0, UUID.randomUUID()));
    assertEquals(accepted, exchanger.getThermalInventoryEnergyJ(), 0.0);
    exchanger.setThermalPhaseEquilibriumEnabled(true);
    exchanger.setThermalSecondOrderCellsEnabled(false);
    assertThrows(IllegalArgumentException.class, () -> exchanger.runTransient(5.0, UUID.randomUUID()));
    assertEquals(accepted, exchanger.getThermalInventoryEnergyJ(), 0.0);

    exchanger.restoreTransientState(snapshot);
    assertTrue(exchanger.isThermalPhaseEquilibriumEnabled());
    assertTrue(exchanger.isThermalSecondOrderCellsEnabled());
    exchanger.runTransient(5.0, UUID.randomUUID());
    assertEquals(accepted, exchanger.getThermalInventoryEnergyJ(), 1.0e-9 * Math.abs(accepted));

    HeatExchanger copy = exchanger.copy();
    assertTrue(copy.isThermalPhaseEquilibriumEnabled());
    assertTrue(copy.isThermalSecondOrderCellsEnabled());
    exchanger.runTransient(5.0, UUID.randomUUID());
    copy.runTransient(5.0, UUID.randomUUID());
    assertEquals(exchanger.getOutStream(0).getTemperature(), copy.getOutStream(0).getTemperature(), 1.0e-9);

    HeatExchanger defaults = waterExchanger(4, false);
    assertFalse(defaults.isThermalPhaseEquilibriumEnabled());
    assertFalse(defaults.isThermalSecondOrderCellsEnabled());
    assertEquals("SINGLE_PHASE_FIXED_PRESSURE_COUNTERFLOW_CELLS_AND_WALL", new HXResponse(defaults).getThermalModel());
  }
}

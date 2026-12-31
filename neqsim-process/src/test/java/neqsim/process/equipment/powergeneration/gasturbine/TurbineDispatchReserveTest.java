package neqsim.process.equipment.powergeneration.gasturbine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;
import org.junit.jupiter.api.Test;

/**
 * Static N+1 fleet capacity regression using synthetic ISO-rated turbines (Colab issue 930).
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
class TurbineDispatchReserveTest {
  /**
   * Create a synthetic turbine at ISO site conditions using the issue's natural-gas composition.
   *
   * @param name turbine name
   * @param ratedMW nominal power in MW
   * @return configured turbine
   */
  private GasTurbineUnit unit(String name, double ratedMW) {
    SystemSrkEos fluid = new SystemSrkEos(288.15, 30.0);
    fluid.addComponent("methane", 0.92);
    fluid.addComponent("ethane", 0.05);
    fluid.addComponent("propane", 0.02);
    fluid.addComponent("nitrogen", 0.01);
    fluid.setMixingRule(2);
    Stream fuel = new Stream(name + " fuel", fluid);
    fuel.setFlowRate(5000, "kg/hr");
    fuel.run();
    GasTurbineSpec spec = new GasTurbineSpec(name + "-spec", GasTurbineSpec.TurbineType.AERODERIVATIVE, ratedMW * 1e6,
        9500, ratedMW * 2.8, 760, 25, 30, "synthetic regression");
    GasTurbineUnit unit = new GasTurbineUnit(name, fuel, spec);
    unit.setAmbientTemperatureC(15);
    return unit;
  }

  /**
   * Check the actual residual capacity after losing any selected running turbine.
   *
   * @param result the dispatch result
   * @return worst surviving capacity in W
   */
  private double survivingCapacity(TurbineDispatchOptimizer.DispatchResult result) {
    double worst = Double.POSITIVE_INFINITY;
    List<GasTurbineUnit> fleet = new ArrayList<>(result.runningUnits);
    fleet.addAll(result.spareUnits);
    for (GasTurbineUnit lost : result.runningUnits) {
      double surviving = fleet.stream().filter(unit -> unit != lost).mapToDouble(GasTurbineUnit::getAvailablePowerW)
          .sum();
      worst = Math.min(worst, surviving);
    }
    return worst;
  }

  /**
   * The small spare cannot make up the shortfall, but normal dispatch is feasible.
   */
  @Test
  void rejectsUndersizedSpareWithoutRejectingNormalDispatch() {
    List<GasTurbineUnit> fleet = Arrays.asList(unit("A", 30), unit("B", 30), unit("C", 5));
    TurbineDispatchOptimizer optimizer = new TurbineDispatchOptimizer(3, 1500);
    assertFalse(optimizer.dispatch(fleet, 45e6).feasible);
    optimizer.setRequireNplusOne(false);
    TurbineDispatchOptimizer.DispatchResult normal = optimizer.dispatch(fleet, 45e6);
    assertTrue(normal.feasible, normal.reason);
    assertEquals(35e6, survivingCapacity(normal), 1e-6);
    assertEquals(5e6, normal.spareAvailablePowerW, 1e-6);
    assertEquals(35e6, normal.postContingencyAvailablePowerW, 1e-6);
    assertEquals(-10e6, normal.nPlusOneMarginW, 1e-6);
  }

  /**
   * Fully sized reserve is valid, including exact equality at the post-outage capacity.
   */
  @Test
  void acceptsSufficientReserveAndBoundary() {
    List<GasTurbineUnit> fleet = Arrays.asList(unit("A", 30), unit("B", 30), unit("C", 30));
    TurbineDispatchOptimizer optimizer = new TurbineDispatchOptimizer(3, 1500);
    for (double demand : new double[] {45e6, 60e6}) {
      TurbineDispatchOptimizer.DispatchResult result = optimizer.dispatch(fleet, demand);
      assertTrue(result.feasible, result.reason);
      assertEquals(60e6, survivingCapacity(result), 1e-6);
      assertEquals(30e6, result.spareAvailablePowerW, 1e-6);
      assertEquals(60e6, result.postContingencyAvailablePowerW, 1e-6);
      assertEquals(60e6 - demand, result.nPlusOneMarginW, 1e-6);
    }
    assertFalse(optimizer.dispatch(fleet, 60e6 + 1).feasible);
    for (GasTurbineUnit unit : fleet) {
      assertEquals(0, unit.getShaftPowerW(), 1e-6);
    }
  }

  /**
   * The merit-order path must evaluate all stopped units.
   */
  @Test
  void meritOrderUsesActualSpareCapacity() {
    List<GasTurbineUnit> fleet = new ArrayList<>();
    for (int i = 0; i < 9; i++) {
      fleet.add(unit("U" + i, 10));
    }
    TurbineDispatchOptimizer optimizer = new TurbineDispatchOptimizer(3, 1500);
    TurbineDispatchOptimizer.DispatchResult result = optimizer.dispatch(fleet, 50e6);
    assertTrue(result.feasible, result.reason);
    assertEquals(5, result.runningUnits.size());
    assertEquals(4, result.spareUnits.size());
    for (GasTurbineUnit spare : result.spareUnits) {
      assertEquals(10e6, spare.getAvailablePowerW(), 1e-6);
    }
    assertEquals(80e6, survivingCapacity(result), 1e-6);
    assertEquals(40e6, result.spareAvailablePowerW, 1e-6);
    assertEquals(80e6, result.postContingencyAvailablePowerW, 1e-6);
    assertEquals(30e6, result.nPlusOneMarginW, 1e-6);
  }

  /**
   * The large-fleet heuristic also rejects a shortfall without excluding normal dispatch.
   */
  @Test
  void meritOrderRejectsInsufficientReserve() {
    TurbineDispatchOptimizer optimizer = new TurbineDispatchOptimizer(3, 1500);
    List<GasTurbineUnit> mixed = new ArrayList<>(Arrays.asList(unit("A", 30), unit("B", 30)));
    for (int i = 0; i < 7; i++) {
      mixed.add(unit("S" + i, 1));
    }
    assertFalse(optimizer.dispatch(mixed, 45e6).feasible);
    optimizer.setRequireNplusOne(false);
    TurbineDispatchOptimizer.DispatchResult normal = optimizer.dispatch(mixed, 45e6);
    assertTrue(normal.feasible, normal.reason);
    assertEquals(37e6, normal.postContingencyAvailablePowerW, 1e-6);
    assertEquals(-8e6, normal.nPlusOneMarginW, 1e-6);
  }

  /**
   * Site-corrected capacity, not the stopped unit's ISO rated power, must set the margin.
   */
  @Test
  void respectsSiteDeratingOfStandbyUnit() {
    GasTurbineUnit spare = unit("C", 30);
    spare.getPerformanceMap().setSiteRatingTable(new double[] {288.15, 328.15}, new double[] {1, 0.4});
    spare.setAmbientTemperatureC(55);
    List<GasTurbineUnit> fleet = Arrays.asList(unit("A", 30), unit("B", 30), spare);
    TurbineDispatchOptimizer optimizer = new TurbineDispatchOptimizer(3, 1500);
    assertFalse(optimizer.dispatch(fleet, 45e6).feasible);
    optimizer.setRequireNplusOne(false);
    TurbineDispatchOptimizer.DispatchResult result = optimizer.dispatch(fleet, 45e6);
    assertTrue(result.feasible, result.reason);
    assertEquals(12e6, spare.getAvailablePowerW(), 1e-6);
    assertEquals(42e6, survivingCapacity(result), 1e-6);
    assertEquals(12e6, result.spareAvailablePowerW, 1e-6);
    assertEquals(42e6, result.postContingencyAvailablePowerW, 1e-6);
    assertEquals(-3e6, result.nPlusOneMarginW, 1e-6);
  }

  /**
   * Returned running and stopped unit states must represent the selected combination, not the last trial.
   */
  @Test
  void selectedUnitStatesMatchDispatchResult() {
    List<GasTurbineUnit> fleet = Arrays.asList(unit("A", 30), unit("B", 30), unit("C", 30));
    TurbineDispatchOptimizer.DispatchResult result = new TurbineDispatchOptimizer(3, 1500).dispatch(fleet, 45e6);
    assertTrue(result.feasible, result.reason);
    assertEquals(45e6, result.runningUnits.stream().mapToDouble(GasTurbineUnit::getShaftPowerW).sum(), 1e-6);
    assertEquals(result.totalFuelKgPerHr,
        3600 * result.runningUnits.stream().mapToDouble(GasTurbineUnit::getFuelMassFlowKgPerS).sum(), 1e-8);
    for (GasTurbineUnit spare : result.spareUnits) {
      assertEquals(0, spare.getShaftPowerW(), 1e-6);
      assertEquals(0, spare.getFuelMassFlowKgPerS(), 1e-12);
    }
  }
}

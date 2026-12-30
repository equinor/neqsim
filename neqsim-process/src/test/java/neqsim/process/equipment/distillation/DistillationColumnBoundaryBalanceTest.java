package neqsim.process.equipment.distillation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;

/**
 * Tests that a column is only solved when its products, feeds and duties fit together, and when the reflux ratio is the
 * one that was specified.
 *
 * @author NeqSim
 * @version 1.0
 */
class DistillationColumnBoundaryBalanceTest {
  /** Pressure of all columns in bara. */
  private static final double PRESSURE = 17.0;

  /**
   * Creates 50 t/h of light hydrocarbons.
   *
   * @return feed that has been run
   */
  private static Stream createFeed() {
    SystemInterface fluid = new SystemPrEos(318.15, PRESSURE);
    fluid.addComponent("methane", 0.02);
    fluid.addComponent("ethane", 0.15);
    fluid.addComponent("propane", 0.45);
    fluid.addComponent("n-butane", 0.26);
    fluid.addComponent("n-pentane", 0.12);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(50000.0, "kg/hr");
    feed.run();
    return feed;
  }

  /**
   * Creates a column with a reboiler at 100 C.
   *
   * @param feed column feed
   * @param condenser true for a condenser with reflux ratio 1.5 and a feed in the middle, false for a stripper with the
   * feed on top
   * @return column that has not been run
   */
  private static DistillationColumn createColumn(StreamInterface feed, boolean condenser) {
    DistillationColumn column = new DistillationColumn("column", 8, true, condenser);
    column.addFeedStream(feed, condenser ? 4 : 8);
    column.setTopPressure(PRESSURE);
    column.setBottomPressure(PRESSURE);
    column.getReboiler().setOutletTemperature(373.15);
    if (condenser) {
      column.setCondenserRefluxRatio(1.5);
    }
    return column;
  }

  /**
   * Calculates the enthalpy of a stream independently of the column.
   *
   * @param stream solved stream
   * @return enthalpy rate in W
   */
  private static double enthalpy(StreamInterface stream) {
    SystemInterface fluid = stream.getThermoSystem().clone();
    fluid.init(3);
    return fluid.getEnthalpy();
  }

  /** The balance over the column is the same as a calculation by hand, and closes for a solved column. */
  @Test
  void solvedColumnClosesItsEnergyBalance() {
    Stream feed = createFeed();
    DistillationColumn column = createColumn(feed, true);
    column.run();

    double byHand = enthalpy(column.getGasOutStream()) + enthalpy(column.getLiquidOutStream()) - enthalpy(feed)
        - column.getReboiler().getDuty() - column.getCondenser().getDuty();
    double duties = Math.abs(column.getReboiler().getDuty()) + Math.abs(column.getCondenser().getDuty());
    assertTrue(column.solved(), column.getConvergenceDiagnostics());
    assertEquals(byHand, column.getExternalEnergyImbalance(), 1.0e-6 * duties);
    assertTrue(column.getExternalEnergyBalanceError() < 1.0e-3, column.getConvergenceDiagnostics());
    assertNull(column.describeBoundaryMismatch());
  }

  /** Heat that is added on a tray, and heat removed by a pumparound, belong to the balance. */
  @Test
  void trayHeatAndPumparoundAreCounted() {
    DistillationColumn heated = createColumn(createFeed(), false);
    heated.getTray(3).setHeatInput(2.0e5);
    heated.run();
    assertTrue(heated.solved(), heated.getConvergenceDiagnostics());
    assertTrue(heated.getExternalEnergyBalanceError() < 0.01, heated.getConvergenceDiagnostics());

    DistillationColumn cooled = createColumn(createFeed(), false);
    cooled.addLiquidPumparound("pumparound", 5, 7, 0.1, 10.0);
    cooled.run();
    assertTrue(cooled.getExternalEnergyBalanceError() < 0.02, cooled.getConvergenceDiagnostics());
  }

  /**
   * The Murphree correction changes the vapour of a tray and not its liquid. In a stripper the products then miss a
   * large part of the reboiler duty. The tray residuals do not show it, so the column was reported as solved.
   */
  @Test
  void openEnergyBalanceIsNotSolved() {
    DistillationColumn column = createColumn(createFeed(), false);
    column.setMurphreeEfficiency(0.8);
    column.run();

    assertTrue(column.getExternalEnergyBalanceError() > 0.1, column.getConvergenceDiagnostics());
    assertFalse(column.solved());
    assertEquals(DistillationColumn.SolveStatus.FAILED, column.getLastSolveStatus());
    assertTrue(column.getLastSolveStatusReason().contains("energy balance"), column.getLastSolveStatusReason());
    assertTrue(column.getConvergenceDiagnostics().contains("energy over the whole column"));
  }

  /** A looser tolerance that the user has set also applies to the whole column. */
  @Test
  void looserUserToleranceIsKept() {
    DistillationColumn column = createColumn(createFeed(), false);
    column.setMurphreeEfficiency(0.8);
    column.setEnthalpyBalanceTolerance(0.9);
    column.run();

    assertNull(column.describeBoundaryMismatch());
    assertTrue(column.solved(), column.getConvergenceDiagnostics());
  }

  /** A reflux ratio that differs from the specified one is named, with both values. */
  @Test
  void refluxRatioMustMatchTheSpecification() {
    DistillationColumn column = createColumn(createFeed(), true);
    column.run();
    assertNull(column.describeBoundaryMismatch());

    column.getCondenser().setRefluxRatio(1.6);
    assertEquals("Condenser reflux ratio is 1.500, but 1.600 was specified", column.describeBoundaryMismatch());
    column.setMassBalanceTolerance(0.1);
    assertNull(column.describeBoundaryMismatch());
  }

  /** Without a solve, or with reactions, there is no balance to compare. */
  @Test
  void balanceIsNotANumberWhenItHasNoMeaning() {
    DistillationColumn empty = new DistillationColumn("empty", 3, true, false);
    assertTrue(Double.isNaN(empty.getExternalEnergyImbalance()));
    DistillationColumn notRun = createColumn(createFeed(), true);
    assertTrue(Double.isNaN(notRun.getExternalEnergyBalanceError()));

    DistillationColumn reactive = createColumn(createFeed(), false);
    reactive.run();
    reactive.setReactive(true);
    assertTrue(Double.isNaN(reactive.getExternalEnergyImbalance()));
  }
}

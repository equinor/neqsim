package neqsim.process.equipment.distillation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.distillation.DistillationColumn.SideDrawPhase;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemPrEos;

/** Check published product closure independently of the tray iteration tolerance (NeqSim-Colab #332). */
class DistillationColumnSideDrawClosureTest {
  private static final double FEED_KG_H = 300000.0;

  /** Build a reduced crude column using the twelve components in the Colab refinery example. */
  private DistillationColumn column(double condenserC, int keroseneTray, int dieselTray) {
    SystemPrEos oil = new SystemPrEos(298.15, 1.01325);
    oil.addComponent("methane", 0.005);
    oil.addComponent("ethane", 0.005);
    oil.addComponent("propane", 0.010);
    oil.addComponent("n-butane", 0.020);
    oil.addComponent("n-pentane", 0.030);
    oil.addComponent("n-hexane", 0.050);
    oil.addTBPfraction("C7-C9", 0.120, 0.105, 750.0);
    oil.addTBPfraction("C10-C12", 0.150, 0.145, 780.0);
    oil.addTBPfraction("C13-C16", 0.180, 0.205, 820.0);
    oil.addTBPfraction("C17-C24", 0.220, 0.300, 870.0);
    oil.addTBPfraction("C25-C35", 0.120, 0.430, 920.0);
    oil.addTBPfraction("C36+", 0.090, 0.650, 970.0);
    oil.setMixingRule("classic");
    oil.init(0);
    Stream feed = new Stream("crude", oil);
    feed.setFlowRate(FEED_KG_H, "kg/hr");
    feed.setTemperature(360.0, "C");
    feed.setPressure(2.0, "bara");
    feed.run();
    DistillationColumn column = new DistillationColumn("column", 12, true, true);
    column.addFeedStream(feed, 2);
    column.setTopPressure(1.6);
    column.setBottomPressure(2.0);
    column.setCondenserTemperature(condenserC, "C");
    column.setReboilerTemperature(340.0, "C");
    column.setLiquidSideDrawFraction(keroseneTray, 0.20);
    column.setLiquidSideDrawFraction(dieselTray, 0.35);
    return column;
  }

  /** Sum all four public streams without using the internal residual. */
  private double imbalance(DistillationColumn column, int keroseneTray, int dieselTray) {
    double products = column.getGasOutStream().getFlowRate("kg/hr") + column.getLiquidOutStream().getFlowRate("kg/hr")
        + column.getSideDrawStream(keroseneTray, SideDrawPhase.LIQUID).getFlowRate("kg/hr")
        + column.getSideDrawStream(dieselTray, SideDrawPhase.LIQUID).getFlowRate("kg/hr");
    return Math.abs(products - FEED_KG_H) / FEED_KG_H;
  }

  @Tag("slow")
  @Test
  void coldCondenserCannotAcceptExcessSideProducts() {
    DistillationColumn column = column(45.0, 8, 5);
    column.run();
    double error = imbalance(column, 8, 5);
    assertTrue(Double.isFinite(error));
    if (error > 1.0e-6) {
      assertEquals(DistillationColumn.SolveStatus.FAILED, column.getLastSolveStatus());
      assertTrue(column.getLastSolveStatusReason().contains("side-draw"));
      assertTrue(column.getLastMassResidual() >= error - 1.0e-12);
    } else {
      assertTrue(column.solved(), column.getLastSolveStatusReason());
    }
    assertTrue(!column.solved() || error <= 1.0e-6);
  }

  @Test
  void balancedSideDrawColumnStillConverges() {
    DistillationColumn column = column(110.0, 9, 6);
    column.run();
    assertTrue(column.solved(), column.getLastSolveStatusReason());
    assertTrue(imbalance(column, 9, 6) <= 1.0e-6);
  }

  @Tag("slow")
  @Test
  void explicitMassToleranceRemainsAuthoritative() {
    DistillationColumn column = column(45.0, 8, 5);
    column.setMassBalanceTolerance(0.02464);
    column.run();
    assertTrue(column.solved(), column.getLastSolveStatusReason());
    assertTrue(imbalance(column, 8, 5) <= column.getMassBalanceTolerance());
  }
}

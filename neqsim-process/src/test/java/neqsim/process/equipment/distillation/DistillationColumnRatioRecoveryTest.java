package neqsim.process.equipment.distillation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.distillation.DistillationColumn.SolveStatus;
import neqsim.process.equipment.distillation.DistillationColumn.SolverType;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Regression checks for a ratio-controlled debutanizer with a sequential solve followed by a MESH correction.
 *
 * @author EvenSol
 * @version 1.0
 */
class DistillationColumnRatioRecoveryTest {
  private static final double FEED_RATE_KG_PER_HOUR = 50000.0;

  /** The default solver's existing correction can accept a balanced result after sequential inventory growth. */
  @Test
  void ratioCorrectionUsesDiagnosticsFromItsOwnTrayState() {
    DistillationColumn column = debutanizer(5.0);
    StreamInterface overhead = column.getGasOutStream();
    StreamInterface bottoms = column.getLiquidOutStream();

    column.run();

    assertTrue(column.solved(), column::getLastSolveStatusReason);
    assertEquals(SolveStatus.RIGOROUS_CONVERGED, column.getLastSolveStatus());
    assertEquals(SolverType.DIRECT_SUBSTITUTION, column.getSolverType());
    assertEquals(SolverType.NAPHTALI_SANDHOLM, column.getLastSolverTypeUsed());
    assertFalse(column.isInternalInventoryAccumulating());
    assertFalse(column.wasFeedFlashFallbackApplied());
    assertSame(overhead, column.getGasOutStream());
    assertSame(bottoms, column.getLiquidOutStream());
    // Explicit AUTO on the same feed and specifications gives 30,882.68757 kg/h overhead.
    assertEquals(30882.69, overhead.getFlowRate("kg/hr"), 0.02);
    assertEquals(FEED_RATE_KG_PER_HOUR, overhead.getFlowRate("kg/hr") + bottoms.getFlowRate("kg/hr"), 1.0e-5);
    StreamInterface feed = column.getFeedStreams(8).get(0);
    for (int component = 0; component < feed.getFluid().getNumberOfComponents(); component++) {
      String name = feed.getFluid().getComponent(component).getComponentName();
      assertEquals(componentMolarFlow(feed, name),
          componentMolarFlow(overhead, name) + componentMolarFlow(bottoms, name), 1.0e-6, name);
    }
    assertTrue(column.getExternalEnergyBalanceError() < 1.0e-7);
    assertEquals(0.0, column.getLastTopSpecificationResidual(), 1.0e-7);
    assertEquals(0.0, column.getLastBottomSpecificationResidual(), 1.0e-7);
  }

  /** The nearby normally converging case retains its product split with the default strategy. */
  @Test
  void nearbyCaseKeepsItsProductSplit() {
    DistillationColumn column = debutanizer(4.8);

    column.run();

    assertTrue(column.solved(), column::getLastSolveStatusReason);
    assertEquals(SolverType.DIRECT_SUBSTITUTION, column.getSolverType());
    assertFalse(column.wasFeedFlashFallbackApplied());
    assertEquals(30480.75, column.getGasOutStream().getFlowRate("kg/hr"), 0.02);
  }

  /**
   * Return the molar flow of the named component on the overall stream basis.
   *
   * @param stream solved stream
   * @param name component name
   * @return component flow in mol/s
   */
  private static double componentMolarFlow(StreamInterface stream, String name) {
    return stream.getFluid().getComponent(name).getz() * stream.getFlowRate("mol/sec");
  }

  /**
   * Create the SRK light-hydrocarbon system from EvenSol/NeqSim-Colab#1067.
   *
   * @param boilupRatio vapor-to-bottoms molar ratio
   * @return column with a run feed and no explicit solver selection
   */
  private static DistillationColumn debutanizer(double boilupRatio) {
    SystemSrkEos fluid = new SystemSrkEos(353.15, 8.0);
    fluid.addComponent("propane", 0.15);
    fluid.addComponent("i-butane", 0.08);
    fluid.addComponent("n-butane", 0.17);
    fluid.addComponent("i-pentane", 0.15);
    fluid.addComponent("n-pentane", 0.15);
    fluid.addComponent("n-hexane", 0.15);
    fluid.addComponent("n-heptane", 0.15);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("debutanizer feed", fluid);
    feed.setFlowRate(FEED_RATE_KG_PER_HOUR, "kg/hr");
    feed.setTemperature(80.0, "C");
    feed.setPressure(8.0, "bara");
    feed.run();

    DistillationColumn column = new DistillationColumn("debutanizer", 16, true, true);
    column.addFeedStream(feed, 8);
    column.setTopPressure(7.0);
    column.setBottomPressure(7.5);
    column.setCondenserRefluxRatio(1.0);
    column.setReboilerBoilupRatio(boilupRatio);
    return column;
  }
}

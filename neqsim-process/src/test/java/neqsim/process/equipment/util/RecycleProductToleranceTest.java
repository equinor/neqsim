package neqsim.process.equipment.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests convergence of recycle loops on a product flow, EvenSol/NeqSim-Colab#608.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class RecycleProductToleranceTest extends neqsim.NeqSimTest {
  /** Feed rate in kg/hr. */
  private static final double FEED_RATE = 1.0e5;

  /** Hot low-pressure separator that receives the condensate again. */
  private Separator separator;
  /** Scrubber after recompression and cooling. */
  private Separator scrubber;
  /** Export oil valve, downstream of the loop. */
  private ThrottlingValve oilValve;
  /** The condensate return. */
  private Recycle recycle;
  /** The complete process. */
  private ProcessSystem process;

  /** Builds a loop where most of the returned condensate flashes off again, which gives slow convergence. */
  @BeforeEach
  void buildCondensateLoop() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 100.0, 2.0);
    String[] names = {"methane", "ethane", "propane", "n-butane", "n-pentane", "n-hexane", "n-heptane", "n-octane",
        "nC10"};
    double[] fractions = {0.03, 0.03, 0.08, 0.12, 0.14, 0.14, 0.14, 0.12, 0.20};
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], fractions[i]);
    }
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(FEED_RATE, "kg/hr");
    Stream tear = new Stream("tear", fluid.clone());
    tear.setFlowRate(100.0, "kg/hr");
    tear.setTemperature(303.15);

    separator = new Separator("separator", feed);
    separator.addStream(tear);
    Compressor compressor = new Compressor("compressor", separator.getGasOutStream());
    compressor.setOutletPressure(12.0);
    Cooler cooler = new Cooler("cooler", compressor.getOutletStream());
    cooler.setOutTemperature(303.15);
    scrubber = new Separator("scrubber", cooler.getOutletStream());
    ThrottlingValve condensateValve = new ThrottlingValve("condensate valve", scrubber.getLiquidOutStream());
    condensateValve.setOutletPressure(2.0);
    recycle = new Recycle("recycle");
    recycle.addStream(condensateValve.getOutletStream());
    recycle.setOutletStream(tear);
    oilValve = new ThrottlingValve("oil valve", separator.getLiquidOutStream());
    oilValve.setOutletPressure(1.5);

    process = new ProcessSystem("condensate loop");
    process.add(feed);
    process.add(tear);
    process.add(separator);
    process.add(compressor);
    process.add(cooler);
    process.add(scrubber);
    process.add(condensateValve);
    process.add(recycle);
    process.add(oilValve);
  }

  /**
   * Solves the loop with tight tolerances on the recycle itself.
   *
   * @return the export oil flow in kg/hr
   */
  private double solveReference() {
    recycle.setTolerance(1.0e-8);
    process.run();
    assertTrue(process.getRunStatus().isConverged());
    return oilValve.getOutletStream().getFlowRate("kg/hr");
  }

  /** Restores the poor start value of the return stream. */
  private void resetTear() {
    recycle.getOutletStream().setFlowRate(100.0, "kg/hr");
    recycle.getOutletStream().run();
  }

  /** The product error is within the tolerance for both execution paths, with fewer passes than a tight recycle. */
  @Test
  void productIsWithinItsTolerance() {
    double reference = solveReference();
    int referencePasses = recycle.getIterations();
    for (boolean optimized : new boolean[] {true, false}) {
      process.setUseOptimizedExecution(optimized);
      for (double tolerance : new double[] {1.0e-3, 1.0e-4, 1.0e-5}) {
        resetTear();
        process.setRecycleProductTolerance(oilValve.getOutletStream(), tolerance);
        process.run();

        double oil = oilValve.getOutletStream().getFlowRate("kg/hr");
        double gas = scrubber.getGasOutStream().getFlowRate("kg/hr");
        assertEquals(reference, oil, tolerance * reference);
        assertEquals(FEED_RATE, oil + gas, tolerance * oil);
        assertTrue(recycle.getIterations() < referencePasses);
        assertTrue(process.getRunStatus().isConverged(), process.getRunStatusJson());
        assertTrue(process.solved());
      }
    }
  }

  /** A loose recycle tolerance alone stops too early here, and the product tolerance prevents that. */
  @Test
  void productToleranceKeepsALooseRecycleRunning() {
    double reference = solveReference();
    recycle.setTolerance(5.0);
    resetTear();
    process.run();
    double looseError = Math.abs(oilValve.getOutletStream().getFlowRate("kg/hr") / reference - 1.0);
    assertTrue(looseError > 1.0e-4, "error " + looseError);

    resetTear();
    process.setRecycleProductTolerance(oilValve.getOutletStream(), 1.0e-4);
    process.run();
    assertEquals(reference, oilValve.getOutletStream().getFlowRate("kg/hr"), 1.0e-4 * reference);
  }

  /** Clearing the product tolerance brings back the tolerance of the recycle. */
  @Test
  void clearingReturnsToRecycleTolerances() {
    solveReference();
    process.setRecycleProductTolerance(oilValve.getOutletStream(), 1.0e-3);
    process.clearRecycleProductTolerances();
    resetTear();
    process.run();
    assertTrue(recycle.solved());
    assertTrue(process.solved());
  }

  /** A mass flow tolerance on a selected component stays active together with the product tolerance. */
  @Test
  void componentToleranceStillApplies() {
    recycle.setComponentTolerance("nC10", 1.0e-7);
    process.setRecycleProductTolerance(oilValve.getOutletStream(), 1.0e-2);
    process.run();
    assertTrue(process.getRunStatus().isConverged());
    assertTrue(recycle.getComponentFlowResidual("nC10") < 1.0e-7);
  }

  /** Streams from outside the process and invalid tolerances are rejected. */
  @Test
  void invalidInputIsRejected() {
    StreamInterface oil = oilValve.getOutletStream();
    StreamInterface foreign = new Stream("foreign", oil.getFluid().clone());
    assertThrows(IllegalArgumentException.class, () -> process.setRecycleProductTolerance(foreign, 1.0e-4));
    assertThrows(IllegalArgumentException.class, () -> process.setRecycleProductTolerance(oil, 0.0));
    assertThrows(IllegalArgumentException.class, () -> process.setRecycleProductTolerance(oil, Double.NaN));
  }

  /** Changes that do not shrink give no estimate, so an oscillating or creeping product is not accepted. */
  @Test
  void constantStepsAreNotAccepted() {
    Stream product = (Stream) process.getUnit("feed");
    ProductConvergenceMonitor monitor = new ProductConvergenceMonitor();
    monitor.setProduct(product, 1.0e-3);
    for (int pass = 0; pass < 10; pass++) {
      product.setFlowRate(FEED_RATE + pass, "kg/hr"); // each step is only 1e-5 of the flow
      monitor.recordPass();
      assertFalse(monitor.isConverged());
    }
  }
}

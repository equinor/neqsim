package neqsim.process.equipment.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.util.AccelerationMethod;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.util.RecycleController;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.tracer.AqueousTracerProcessSupport;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/** Native raw residual, rollback and independent purge-loop material balances. */
class AqueousTracerRecycleTest extends neqsim.NeqSimTest {
  /**
   * Supplies a molecular feed with an optional tracer amount.
   *
   * @param salt tracer flow in kg/hr
   * @return initialized molecular material
   */
  private Stream feed(double salt) {
    SystemInterface fluid = new SystemSrkCPAstatoil(303.15, 10.0);
    fluid.addComponent("methane", 1.0);
    fluid.addComponent("nC10", 2.0);
    fluid.addComponent("water", 5.0);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    Stream result = new Stream("feed", fluid);
    result.setAqueousTracer("salt", salt, "kg/hr", "independent inlet sample");
    result.run();
    return result;
  }

  /**
   * Initializes a native recycle with one comparable completed observation.
   *
   * @param amount initial tracer flow
   * @return recycle with physical outlet and completed first evaluation
   */
  private Recycle recycle(double amount) {
    Stream source = feed(amount);
    Recycle recycle = new Recycle("return");
    recycle.addStream(source);
    recycle.setOutletStream(source.clone("tear"));
    recycle.setTolerance(1e-2);
    recycle.run();
    return recycle;
  }

  @ParameterizedTest
  @EnumSource(value = AccelerationMethod.class, names = {"DIRECT_SUBSTITUTION", "WEGSTEIN", "BROYDEN"})
  void rawTracerChangeCannotBeHiddenByBulkConvergenceOrAcceleration(AccelerationMethod method) {
    Recycle recycle = recycle(1e-18);
    recycle.setAccelerationMethod(method);
    recycle.setWegsteinDelayIterations(0);
    recycle.getStream(0).setAqueousTracer("salt", 2e-18);
    recycle.run();
    assertEquals(0.5, recycle.getAqueousTracerResidual("salt"), 1e-14);
    assertEquals(1e-18, recycle.getAqueousTracerAbsoluteResidualKgPerHour("salt"), 1e-31);
    assertEquals(0.0, recycle.getErrorComposition(), 1e-12);
    assertFalse(recycle.solved());
    RecycleController controller = new RecycleController();
    controller.addRecycle(recycle);
    assertEquals(500000.0, controller.getMaxNormalizedError(), 1e-7);
    assertEquals(2e-18, recycle.getOutletStream().getAqueousTracer("salt", "kg/hr"), 1e-31);
    recycle.run();
    assertEquals(0.0, recycle.getAqueousTracerResidual("salt"), 1e-14);
    assertTrue(recycle.solved());
  }

  @Test
  void zeroTraceRemovalAndAbsoluteToleranceHaveExplicitBehavior() {
    Recycle recycle = recycle(0.0);
    recycle.run();
    assertTrue(recycle.solved());
    assertEquals(0.0, recycle.getAqueousTracerResidual("salt"));
    recycle.getStream(0).setAqueousTracer("salt", 1e-24);
    recycle.run();
    assertEquals(1.0, recycle.getAqueousTracerResidual("salt"));
    assertFalse(recycle.solved());
    recycle.setAqueousTracerTolerance(1e-6, 2e-24);
    assertTrue(recycle.solved());
    recycle.setAqueousTracerTolerance(1e-6, 0.0);
    recycle.getStream(0).removeAqueousTracer("salt");
    recycle.run();
    assertEquals(1.0, recycle.getAqueousTracerResidual("salt"));
    assertFalse(recycle.solved());
    recycle.run();
    assertTrue(recycle.solved());
    assertTrue(recycle.getAqueousTracerResiduals().isEmpty());
    assertThrows(IllegalArgumentException.class, () -> recycle.setAqueousTracerTolerance(0.0, 0.0));
    assertThrows(IllegalArgumentException.class, () -> recycle.setAqueousTracerTolerance(1e-6, -1.0));
  }

  @Test
  void absentTracerControlAndAcceptedStateRequireHonestRawComparisons() {
    Recycle recycle = recycle(1.0);
    recycle.run();
    recycle.getStream(0).setAqueousTracer("salt", 1.0000005);
    recycle.run();
    assertTrue(recycle.solved());
    RecycleController controller = new RecycleController();
    controller.addRecycle(recycle);
    assertTrue(controller.getMaxNormalizedError() > 0.4);
    controller.init();
    assertEquals(0, recycle.getIterations(), "a tolerance-level tracer change cannot seed an accepted shortcut");
    recycle.getStream(0).clearAqueousTracers();
    recycle.run();
    recycle.run();
    assertTrue(recycle.getAqueousTracerResiduals().isEmpty());
    assertEquals(0.0, controller.getMaxNormalizedError(), 1e-10);
  }

  @Test
  void lowFlowShortcutDoesNotEraseAChangingTraceAmount() {
    Recycle recycle = recycle(1e-20);
    recycle.setMinimumFlow(recycle.getStream(0).getFlowRate("kg/hr") * 2.0);
    recycle.getStream(0).setAqueousTracer("salt", 2e-20);
    recycle.run();
    assertFalse(recycle.solved());
    assertTrue(recycle.isActive());
    assertEquals(0.5, recycle.getAqueousTracerResidual("salt"), 1e-14);
    recycle.run();
    assertTrue(recycle.solved());
    assertFalse(recycle.isActive());
    assertEquals(2e-20, recycle.getOutletStream().getAqueousTracer("salt", "kg/hr"), 1e-32);
  }

  @Test
  void rollbackRestoresNativeMaterialAndRawResidualsWithoutAliasing() {
    Recycle recycle = recycle(4.0);
    recycle.getStream(0).setAqueousTracer("salt", 8.0);
    recycle.run();
    Recycle.TransientState saved = recycle.captureTransientState();
    assertFalse(recycle.solved());
    recycle.setAqueousTracerTolerance(0.9, 1.0);
    recycle.getStream(0).setAqueousTracer("salt", 20.0);
    recycle.run();
    recycle.restoreTransientState(saved);
    assertEquals(8.0, recycle.getOutletStream().getAqueousTracer("salt", "kg/hr"), 1e-12);
    assertEquals(0.5, recycle.getAqueousTracerResidual("salt"), 1e-14);
    assertFalse(recycle.solved());
    recycle.run();
    assertTrue(recycle.solved());
    recycle.restoreTransientState(saved);
    assertEquals(0.5, recycle.getAqueousTracerResidual("salt"), 1e-14);
    assertThrows(UnsupportedOperationException.class, () -> recycle.getAqueousTracerResiduals().clear());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void fullProcessClosesNonzeroRecyclePurgeAndIndependentAllOutletWater(boolean optimized) {
    Stream fresh = feed(2.0);
    Stream tear = fresh.clone("tear");
    tear.setFlowRate(0.0, "kg/hr");
    Mixer mixer = new Mixer("mixer");
    mixer.setOutTemperature(303.15);
    mixer.addStream(fresh);
    mixer.addStream(tear);
    ThreePhaseSeparator separator = new ThreePhaseSeparator("separator", mixer.getOutletStream());
    Splitter splitter = new Splitter("water purge", separator.getWaterOutStream(), 2);
    splitter.setSplitFactors(new double[] {0.5, 0.5});
    Recycle recycle = new Recycle("return");
    recycle.addStream(splitter.getSplitStream(1));
    recycle.setOutletStream(tear);
    recycle.setTolerance(1e-8);
    recycle.setAqueousTracerTolerance(1e-8, 0.0);
    ProcessSystem process = new ProcessSystem("native tracer recycle");
    process.add(fresh);
    process.add(mixer);
    process.add(separator);
    process.add(splitter);
    process.add(recycle);
    AqueousTracerProcessSupport.requireSupported(process);
    if (optimized) {
      process.runOptimized();
    } else {
      process.run();
    }
    assertTrue(recycle.solved(), "native tracer and bulk recycle must both converge");
    assertEquals(2.0, tear.getAqueousTracer("salt", "kg/hr"), 1e-6);
    assertEquals(2.0, splitter.getSplitStream(0).getAqueousTracer("salt", "kg/hr"), 1e-6);
    assertEquals(4.0, separator.getWaterOutStream().getAqueousTracer("salt", "kg/hr"), 2e-6);
    assertEquals(0.0, separator.getGasOutStream().getAqueousTracer("salt", "kg/hr"));
    assertEquals(0.0, separator.getOilOutStream().getAqueousTracer("salt", "kg/hr"));
    double waterOut = water(separator.getGasOutStream()) + water(separator.getOilOutStream())
        + water(splitter.getSplitStream(0));
    assertEquals(water(fresh), waterOut, water(fresh) * 1e-7);
    assertEquals(
        fresh.getFlowRate("kg/hr"), separator.getGasOutStream().getFlowRate("kg/hr")
            + separator.getOilOutStream().getFlowRate("kg/hr") + splitter.getSplitStream(0).getFlowRate("kg/hr"),
        fresh.getFlowRate("kg/hr") * 1e-7);
  }

  /**
   * Independently samples the whole native water-component amount.
   *
   * @param stream sampled material
   * @return actual water-component flow in kg/hr
   */
  private double water(StreamInterface stream) {
    return stream.getFluid().getComponent("water").getNumberOfmoles()
        * stream.getFluid().getComponent("water").getMolarMass() * 3600.0;
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void manualBypassCannotHideMeasuredOrStaleAcceptedTracerChange(boolean lock) {
    Recycle recycle = recycle(1.0);
    recycle.run();
    assertTrue(recycle.solved());
    RecycleController controller = new RecycleController();
    controller.addRecycle(recycle);
    recycle.getStream(0).setAqueousTracer("salt", 2.0);
    assertFalse(recycle.solved(), "changed current input invalidates the old zero residual");
    assertTrue(Double.isInfinite(controller.getMaxNormalizedError()));
    if (lock) {
      recycle.setLockedInactive(true);
    } else {
      recycle.isActive(false);
    }
    assertThrows(IllegalStateException.class, controller::getMaxNormalizedError);
    assertThrows(IllegalStateException.class, controller::solvedAll);
    recycle.setLockedInactive(false);
    recycle.run();
    assertEquals(0.5, recycle.getAqueousTracerResidual("salt"), 1e-14);
    if (lock) {
      recycle.setLockedInactive(true);
    } else {
      recycle.isActive(false);
    }
    assertThrows(IllegalStateException.class, controller::getMaxNormalizedError);
    recycle.setLockedInactive(false);
    recycle.run();
    assertTrue(recycle.solved());
    recycle.getStream(0).setAqueousTracer("salt", 2.0, "kg/hr", "new independent measurement");
    recycle.isActive(false);
    assertThrows(IllegalStateException.class, controller::solvedAll);
    recycle.isActive(true);
    recycle.run();
    assertTrue(recycle.solved());
    recycle.getStream(0).clearAqueousTracers();
    recycle.run();
    recycle.run();
    recycle.setLockedInactive(true);
    assertTrue(controller.solvedAll());
    assertEquals(0.0, controller.getMaxNormalizedError());
  }

}

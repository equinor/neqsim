package neqsim.process.equipment.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;

/** Component flow regressions for the methanol recycle in EvenSol/NeqSim-Colab issue 582. */
class RecycleComponentToleranceTest extends neqsim.NeqSimTest {
  private Stream gas(double methanol) {
    SystemInterface fluid = new SystemPrEos(350.0, 5.0);
    fluid.addComponent("methane", 1.0);
    fluid.addComponent("methanol", methanol);
    fluid.setMixingRule(2);
    Stream stream = new Stream("return", fluid);
    stream.run();
    return stream;
  }

  private Recycle loop() {
    Stream inlet = gas(1e-7);
    Recycle recycle = new Recycle("condensate");
    recycle.addStream(inlet);
    recycle.setOutletStream(inlet.clone("tear"));
    recycle.setTolerance(1e-2);
    recycle.run();
    return recycle;
  }

  @Test
  void traceDoublingPassesBulkChecksOnly() {
    Recycle bulk = loop();
    bulk.getStream(0).setThermoSystem(gas(2e-7).getFluid());
    bulk.run();
    assertTrue(bulk.solved());
    assertTrue(Double.isNaN(bulk.getComponentFlowResidual("methanol")));

    Recycle recycle = loop();
    recycle.setComponentTolerance("methanol", 1e-4);
    recycle.setComponentTolerance("methane", 1e-3);
    recycle.setTolerance(1e-2);
    recycle.getStream(0).setThermoSystem(gas(2e-7).getFluid());
    recycle.run();
    assertEquals(bulk.getErrorComposition(), recycle.getErrorComposition(), 1e-14);
    assertEquals(0.5, recycle.getComponentFlowResidual("methanol"), 1e-10);
    assertEquals(0.0, recycle.getComponentFlowResidual("methane"), 1e-10);
    assertFalse(recycle.solved());
    RecycleController controller = new RecycleController();
    controller.addRecycle(recycle);
    assertEquals(5000, controller.getMaxNormalizedError(), 1e-6);
    recycle.run();
    assertTrue(recycle.solved());
    assertEquals(0.0, recycle.getComponentFlowResidual("methanol"), 1e-12);
  }

  @Test
  void smallNonzeroResidualIsRetainedAndRequiresAConfirmationPassOnRestart() {
    Recycle recycle = loop();
    recycle.setComponentTolerance("methanol", 1e-4);
    recycle.getStream(0).setThermoSystem(gas(1.00005e-7).getFluid());
    recycle.run();
    assertTrue(recycle.solved());
    assertEquals(0.00005 / 1.00005, recycle.getComponentFlowResidual("methanol"), 1e-12);
    RecycleController controller = new RecycleController();
    controller.addRecycle(recycle);
    controller.init();
    assertTrue(controller.doSolveRecycle(recycle));
    assertEquals(0, recycle.getIterations());
  }

  @Test
  void rateChangeMattersEvenWhenMoleFractionsStayFixed() {
    Recycle recycle = loop();
    recycle.setComponentTolerance("methanol", 1e-4);
    Stream doubled = gas(1e-7);
    doubled.setFlowRate(2.0 * doubled.getFlowRate("kg/hr"), "kg/hr");
    doubled.run();
    recycle.getStream(0).setThermoSystem(doubled.getFluid());
    recycle.run();
    assertEquals(0.0, recycle.getErrorComposition(), 1e-12);
    assertEquals(0.5, recycle.getComponentFlowResidual("methanol"), 1e-10);
    assertFalse(recycle.solved());
  }

  @Test
  void newComponentRequiresAComparablePass() {
    Recycle recycle = loop();
    recycle.setComponentTolerance("ethane", 1e-4);
    Stream changed = gas(1e-7);
    changed.getFluid().addComponent("ethane", 0.01);
    changed.getFluid().setMixingRule(2);
    changed.run();
    recycle.getStream(0).setThermoSystem(changed.getFluid());
    recycle.run();
    assertFalse(recycle.solved());
    assertTrue(Double.isNaN(recycle.getComponentFlowResidual("ethane")));
    recycle.run();
    assertTrue(recycle.solved());
    assertEquals(0.0, recycle.getComponentFlowResidual("ethane"), 1e-12);
  }

  @Test
  void accelerationCannotMaskTheRawChange() {
    Recycle recycle = loop();
    recycle.setComponentTolerance("methanol", 1e-4);
    recycle.setAccelerationMethod(AccelerationMethod.WEGSTEIN);
    recycle.setWegsteinDelayIterations(0);
    recycle.getStream(0).setThermoSystem(gas(2e-7).getFluid());
    recycle.run();
    recycle.getStream(0).setThermoSystem(gas(2.5e-7).getFluid());
    recycle.run();
    assertEquals(0.2, recycle.getComponentFlowResidual("methanol"), 1e-9);
    assertFalse(recycle.solved());
  }

  @Test
  void rollbackRestoresChecksAndMeasurements() {
    Recycle recycle = loop();
    recycle.setComponentTolerance("methanol", 1e-4);
    recycle.getStream(0).setThermoSystem(gas(5e-8).getFluid());
    recycle.run();
    Recycle.TransientState snapshot = recycle.captureTransientState();
    recycle.clearComponentTolerances();
    recycle.run();
    assertTrue(recycle.solved());
    recycle.restoreTransientState(snapshot);
    assertFalse(recycle.solved());
    assertEquals(0.5, recycle.getComponentFlowResidual("methanol"), 1e-10);
    recycle.run();
    assertTrue(recycle.solved());
    recycle.restoreTransientState(snapshot);
    assertEquals(0.5, recycle.getComponentFlowResidual("methanol"), 1e-10);
  }

  @Test
  void lowFlowBypassClearsLastReading() {
    Recycle recycle = loop();
    recycle.setComponentTolerance("methanol", 1e-4);
    recycle.run();
    assertEquals(0.0, recycle.getComponentFlowResidual("methanol"), 1e-12);
    recycle.setMinimumFlow(1000);
    recycle.run();
    assertTrue(recycle.solved());
    assertTrue(Double.isNaN(recycle.getComponentFlowResidual("methanol")));
  }

  @Test
  void invalidOrUnknownComponentsCannotPass() {
    Recycle recycle = loop();
    for (double invalid : new double[] {Double.NaN, Double.POSITIVE_INFINITY, -1.0, 0.0, 1.1}) {
      assertThrows(IllegalArgumentException.class, () -> recycle.setComponentTolerance("methanol", invalid));
    }
    assertThrows(IllegalArgumentException.class, () -> recycle.setComponentTolerance(" ", 0.1));
    recycle.setComponentTolerance("methanoll", 0.1);
    assertThrows(IllegalArgumentException.class, () -> recycle.run());
    assertFalse(recycle.solved());
  }
}

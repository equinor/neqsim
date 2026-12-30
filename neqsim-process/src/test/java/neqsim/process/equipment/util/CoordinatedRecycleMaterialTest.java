package neqsim.process.equipment.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

class CoordinatedRecycleMaterialTest {
  private static Stream stream(String name, double methane, double rate) {
    SystemInterface fluid = new SystemSrkEos(300.0, 10.0);
    fluid.addComponent("methane", methane);
    fluid.addComponent("n-heptane", 1.0 - methane);
    fluid.setMixingRule(2);
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(rate, "kg/hr");
    stream.run();
    return stream;
  }

  private static RecycleController loops(double guess) {
    RecycleController controller = new RecycleController();
    controller.setUseCoordinatedAcceleration(true);
    for (int i = 1; i <= 2; i++) {
      Recycle recycle = new Recycle("loop" + i);
      recycle.addStream(stream("feed" + i, 0.5, 100 * i));
      recycle.setOutletStream(stream("tear" + i, guess, 50 * i));
      controller.addRecycle(recycle);
    }
    controller.init();
    return controller;
  }

  private static void assertMaterial(SystemInterface fluid, double expected) {
    assertEquals(2, fluid.getNumberOfPhases());
    double methane = 0.0;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      methane += fluid.getBeta(i) * fluid.getPhase(i).getComponent("methane").getx();
    }
    assertEquals(expected, methane, 1e-9);
    assertEquals(expected, fluid.getComponent("methane").getz(), 1e-9);
    assertTrue(fluid.getPhase("gas").getComponent("methane").getx() > 0.9);
    assertTrue(fluid.getPhase("oil").getComponent("methane").getx() < 0.1);
  }

  @Test
  void postPassCallWithoutInputSnapshotPreservesBothReturns() {
    RecycleController controller = loops(0.5);
    for (Recycle recycle : controller.getRecycles()) {
      recycle.run();
      assertMaterial(recycle.getThermoSystem(), 0.5);
    }
    assertFalse(controller.runSimultaneousAcceleration());
    int index = 0;
    for (Recycle recycle : controller.getRecycles()) {
      assertMaterial(recycle.getOutletStream().getFluid(), 0.5);
      assertEquals(100.0 * ++index, recycle.getOutletStream().getFlowRate("kg/hr"), 1e-7);
    }
  }

  @Test
  void firstSecantObservationUsesIndependentPrePassComposition() {
    RecycleController controller = loops(0.4);
    for (Recycle recycle : controller.getRecycles()) {
      assertTrue(controller.doSolveRecycle(recycle));
      recycle.run();
    }
    assertFalse(controller.runSimultaneousAcceleration());
    // Two loops, each with methane and heptane changing by opposite 0.1 mole fractions.
    assertEquals(0.2, controller.getCoordinatedAccelerator().getResidualNorm(), 1e-9);
    for (Recycle recycle : controller.getRecycles()) {
      assertMaterial(recycle.getOutletStream().getFluid(), 0.5);
    }
  }

  private static void pass(RecycleController controller, double fraction) {
    for (Recycle recycle : controller.getRecycles()) {
      recycle.getStream(0).getFluid().setMolarComposition(new double[] {fraction, 1.0 - fraction});
      recycle.getStream(0).run();
      assertTrue(controller.doSolveRecycle(recycle));
      recycle.run();
    }
    assertFalse(controller.runSimultaneousAcceleration());
  }

  @Test
  void physicalPassAfterSecantStepUsesFlashedEstimateAndRetainsTracer() {
    RecycleController controller = loops(0.4);
    controller.getCoordinatedAccelerator().setDelayIterations(1);
    for (Recycle recycle : controller.getRecycles()) {
      recycle.getStream(0).setAqueousTracer("salt", 0.25);
    }
    // g(z) = 0.3 + z/2 has the fixed point 0.6. The second raw return is only 0.55.
    pass(controller, 0.5);
    pass(controller, 0.55);
    assertEquals("loop1.z.methane", controller.getTearStreamVariableNames().get(0));
    for (Recycle recycle : controller.getRecycles()) {
      assertMaterial(recycle.getOutletStream().getFluid(), 0.6);
      assertMaterial(recycle.getStream(0).getFluid(), 0.55);
      assertEquals(recycle.getStream(0).getFlowRate("mole/sec"), recycle.getOutletStream().getFlowRate("mole/sec"),
          1e-9);
      assertEquals(0.25, recycle.getOutletStream().getAqueousTracer("salt", "kg/hr"), 1e-10);
      assertTrue(recycle.getErrorComposition() > 0.0);
      recycle.getStream(0).getFluid().setMolarComposition(new double[] {0.6, 0.4});
      recycle.getStream(0).run();
      assertTrue(controller.doSolveRecycle(recycle));
      recycle.run();
      assertEquals(0.0, recycle.getErrorComposition(), 1e-9);
    }
  }

  @Test
  void infeasibleSecantProposalKeepsPhysicalReturns() {
    RecycleController controller = loops(0.4);
    controller.getCoordinatedAccelerator().setDelayIterations(1);
    pass(controller, 0.5);
    pass(controller, 0.59);
    assertEquals(0, controller.getCoordinatedAccelerator().getIterationCount());
    for (Recycle recycle : controller.getRecycles()) {
      assertMaterial(recycle.getThermoSystem(), 0.59);
    }
  }

  @Test
  void repeatedCallbackCannotConsumeTheSameObservationTwice() {
    RecycleController controller = loops(0.4);
    pass(controller, 0.5);
    assertEquals(1, controller.getCoordinatedAccelerator().getIterationCount());
    assertFalse(controller.runSimultaneousAcceleration());
    assertEquals(0, controller.getCoordinatedAccelerator().getIterationCount());
    for (Recycle recycle : controller.getRecycles()) {
      assertMaterial(recycle.getThermoSystem(), 0.5);
    }
  }

  @Test
  void individualAccelerationPreventsASecondCoordinatedStep() {
    RecycleController controller = loops(0.4);
    controller.getRecycles().get(0).setAccelerationMethod(AccelerationMethod.WEGSTEIN);
    pass(controller, 0.5);
    assertEquals(0, controller.getCoordinatedAccelerator().getIterationCount());
    for (Recycle recycle : controller.getRecycles()) {
      assertMaterial(recycle.getThermoSystem(), 0.5);
    }
  }

  @Test
  void hybridTwoLoopProcessClosesBothProducts() throws InterruptedException {
    ProcessSystem process = new ProcessSystem();
    process.setUseCoordinatedRecycleAcceleration(true);
    Splitter[] splits = new Splitter[2];
    for (int i = 0; i < splits.length; i++) {
      Stream fresh = stream("fresh" + i, 0.5, 100 * (i + 1));
      Stream tear = stream("return" + i, 0.4, 50 * (i + 1));
      Mixer mixer = new Mixer("mix" + i);
      mixer.addStream(fresh);
      mixer.addStream(tear);
      Splitter split = new Splitter("split" + i, mixer.getOutletStream());
      split.setSplitFactors(new double[] {0.5, 0.5});
      splits[i] = split;
      Recycle recycle = new Recycle("recycle" + i);
      recycle.addStream(split.getSplitStream(0));
      recycle.setOutletStream(tear);
      recycle.setTolerance(1e-9);
      recycle.setAccelerationMethod(AccelerationMethod.DIRECT_SUBSTITUTION);
      process.add(fresh);
      process.add(tear);
      process.add(mixer);
      process.add(split);
      process.add(recycle);
    }
    process.runHybrid(UUID.randomUUID());
    assertTrue(process.solved());
    for (int i = 0; i < splits.length; i++) {
      assertEquals(100.0 * (i + 1), splits[i].getSplitStream(1).getFlowRate("kg/hr"), 1e-5);
      assertMaterial(splits[i].getSplitStream(1).getFluid(), 0.5);
    }
  }
}

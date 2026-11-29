package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.mixingrule.EosMixingRuleType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests of the batch property update of the transient two-fluid pipe model.
 *
 * @author NeqSim
 * @version 1.0
 */
public class TwoFluidPipeBatchThermodynamicsTest {
  /** Number of cells of the test pipe. */
  private static final int SECTIONS = 20;

  /**
   * Build a gas-condensate pipe, solve it in steady state and advance it through a flow step.
   *
   * @param batch true to enable the batch property update
   * @param withWater true to add water to the fluid, which the batch kernels do not support
   * @return the pipe after the transient
   */
  private static TwoFluidPipe runPipe(boolean batch, boolean withWater) {
    SystemInterface fluid = new SystemSrkEos(273.15 + 40.0, 90.0);
    fluid.addComponent("nitrogen", 0.5);
    fluid.addComponent("CO2", 2.0);
    fluid.addComponent("methane", 80.0);
    fluid.addComponent("ethane", 8.0);
    fluid.addComponent("propane", 5.0);
    fluid.addComponent("n-butane", 2.0);
    fluid.addComponent("n-pentane", 1.5);
    fluid.addComponent("n-heptane", 2.0);
    fluid.addComponent("nC10", 1.0);
    if (withWater) {
      fluid.addComponent("water", 2.0);
    }
    fluid.setMixingRule(2);
    if (withWater) {
      fluid.setMultiPhaseCheck(true);
    }
    Stream inlet = new Stream("inlet", fluid);
    inlet.setFlowRate(60000.0, "kg/hr");
    inlet.setTemperature(40.0, "C");
    inlet.setPressure(90.0, "bara");
    inlet.run();

    TwoFluidPipe pipe = new TwoFluidPipe("pipe", inlet);
    pipe.setLength(5000.0);
    pipe.setDiameter(0.3);
    pipe.setRoughness(4.6e-5);
    pipe.setNumberOfSections(SECTIONS);
    double[] elevation = new double[SECTIONS];
    for (int i = 0; i < SECTIONS; i++) {
      elevation[i] = 15.0 * Math.sin(2.0 * Math.PI * i / SECTIONS);
    }
    pipe.setElevationProfile(elevation);
    pipe.setThermodynamicUpdateInterval(1);
    pipe.setBatchThermodynamicsEnabled(batch);
    pipe.run();

    UUID id = UUID.randomUUID();
    for (int step = 0; step < 6; step++) {
      if (step == 2) {
        inlet.setFlowRate(75000.0, "kg/hr");
        inlet.run();
      }
      pipe.runTransient(1.0, id);
    }
    return pipe;
  }

  /**
   * The batch property update gives the same transient as one flash per cell.
   */
  @Test
  public void testBatchUpdateMatchesFlashPerCell() {
    TwoFluidPipe ordinary = runPipe(false, false);
    TwoFluidPipe batch = runPipe(true, false);

    assertFalse(ordinary.isBatchThermodynamicsEnabled());
    assertTrue(ordinary.getBatchThermodynamicsStatus().startsWith("ordinary flash per cell"));
    assertTrue(batch.isBatchThermodynamicsEnabled());
    assertTrue(batch.getBatchThermodynamicsStatus().startsWith("batch property update on "),
        batch.getBatchThermodynamicsStatus());

    double[] pressure = ordinary.getPressureProfile();
    double[] holdup = ordinary.getLiquidHoldupProfile();
    double[] temperature = ordinary.getTemperatureProfile();
    assertTrue(holdup[SECTIONS / 2] > 1.0e-3, "the case must have liquid in the pipe");
    for (int i = 0; i < SECTIONS; i++) {
      assertEquals(pressure[i], batch.getPressureProfile()[i], 1.0e-8 * pressure[i]);
      assertEquals(holdup[i], batch.getLiquidHoldupProfile()[i], 1.0e-7);
      assertEquals(temperature[i], batch.getTemperatureProfile()[i], 1.0e-8 * temperature[i]);
    }
    assertEquals(ordinary.getOutletStream().getPressure("bara"), batch.getOutletStream().getPressure("bara"), 1.0e-7);
  }

  /**
   * A detached property update publishes its diagnostic only on acceptance and restores it on rollback.
   */
  @Test
  public void testBatchDiagnosticFollowsTransactionalPublication() {
    TwoFluidPipe pipe = runPipe(false, false);
    pipe.setBatchThermodynamicsEnabled(true);
    String before = pipe.getBatchThermodynamicsStatus();
    assertTrue(before.startsWith("ordinary flash per cell"), before);
    TwoFluidPipe.TransientCandidate candidate = pipe.prepareTransientCandidate(1.0, UUID.randomUUID());
    assertEquals(before, pipe.getBatchThermodynamicsStatus());
    pipe.acceptTransientCandidate(candidate);
    String accepted = pipe.getBatchThermodynamicsStatus();
    assertTrue(accepted.startsWith("batch property update on "), accepted);
    pipe.rollbackTransientCandidate(candidate);
    assertEquals(before, pipe.getBatchThermodynamicsStatus());
  }

  /**
   * Cached classical parameters must not be reused after an in-place mixing-rule change.
   *
   * @throws ReflectiveOperationException if the internal cache seam cannot be accessed
   */
  @Test
  public void testCachedModelRejectsChangedMixingRule() throws ReflectiveOperationException {
    TwoFluidPipe pipe = runPipe(true, false);
    Field referenceField = TwoFluidPipe.class.getDeclaredField("referenceFluid");
    referenceField.setAccessible(true);
    SystemInterface reference = (SystemInterface) referenceField.get(pipe);
    Method prepare = TwoFluidPipe.class.getDeclaredMethod("prepareBatchThermodynamics");
    prepare.setAccessible(true);
    assertTrue((Boolean) prepare.invoke(pipe));
    for (int rule : new int[] {3, 4}) {
      reference.setMixingRule(rule);
      assertEquals(EosMixingRuleType.byValue(rule), reference.getPhase(0).getMixingRuleType());
      assertFalse((Boolean) prepare.invoke(pipe), "cached classical model must not accept rule " + rule);
      reference.setMixingRule(2);
      assertTrue((Boolean) prepare.invoke(pipe), "restored classic rule must rebuild the cache");
    }
  }

  /**
   * A fluid the batch kernels do not cover is updated with the ordinary flash, with identical results.
   */
  @Test
  public void testUnsupportedFluidUsesOrdinaryFlash() {
    TwoFluidPipe ordinary = runPipe(false, true);
    TwoFluidPipe requested = runPipe(true, true);

    String status = requested.getBatchThermodynamicsStatus();
    assertTrue(status.startsWith("ordinary flash per cell"), status);
    assertTrue(status.contains("water"), status);
    assertArrayEquals(ordinary.getPressureProfile(), requested.getPressureProfile(), 0.0);
    assertArrayEquals(ordinary.getLiquidHoldupProfile(), requested.getLiquidHoldupProfile(), 0.0);
  }
}

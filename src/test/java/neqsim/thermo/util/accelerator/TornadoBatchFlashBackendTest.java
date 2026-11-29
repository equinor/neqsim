package neqsim.thermo.util.accelerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;

/**
 * Tests of the optional TornadoVM backend.
 *
 * <p>
 * The tests are skipped unless NeqSim is built with the {@code tornadovm} Maven profile on a machine where TornadoVM
 * finds an OpenCL device. A CPU device is accepted here so that the device code path can be verified without a GPU.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class TornadoBatchFlashBackendTest {
  /**
   * The device results equal the ordinary Java results, also for batches larger than one chunk.
   */
  @Test
  public void testDeviceMatchesJava() {
    BatchFlashBackend tornado = BatchFlashBackends.createTornado(true);
    Assumptions.assumeTrue(tornado != null, "TornadoVM or an OpenCL device is not available");
    assertTrue(tornado.isAccelerated());

    SystemInterface fluid = CubicEosBatchFlashTest.createFluid(false);
    int nt = 50;
    int np = 30;
    double[] temperature = new double[nt * np];
    double[] pressure = new double[nt * np];
    CubicEosBatchFlashTest.fillGrid(temperature, pressure, nt, np);

    CubicEosBatchFlash reference = new CubicEosBatchFlash(fluid, BatchFlashBackends.java());
    reference.setRigorousFallback(false);
    CubicEosBatchFlash device = new CubicEosBatchFlash(fluid, tornado);
    device.setRigorousFallback(false);
    BatchFlashResult expected = reference.flash(temperature, pressure);
    BatchFlashResult actual = device.flash(temperature, pressure);

    int sameStatus = 0;
    for (int i = 0; i < expected.getNumberOfPoints(); i++) {
      if (expected.getStatus(i) == actual.getStatus(i)) {
        sameStatus++;
        if (expected.getStatus(i) != CubicEosKernels.STATUS_NOT_CONVERGED) {
          assertEquals(expected.getVapourFraction(i), actual.getVapourFraction(i), 1.0e-7);
          assertEquals(expected.getLiquidMoleFraction(i, 13), actual.getLiquidMoleFraction(i, 13), 1.0e-7);
          assertEquals(expected.getVapourCompressibility(i), actual.getVapourCompressibility(i), 1.0e-7);
        }
      }
    }
    // Floating-point contraction on the device may move a point across an iteration limit.
    assertTrue(sameStatus >= expected.getNumberOfPoints() - 5, "device and Java status differ in too many points");

    BatchFlashResult expectedProperties = reference.flashWithProperties(temperature, pressure);
    BatchFlashResult actualProperties = device.flashWithProperties(temperature, pressure);
    for (int i = 0; i < expectedProperties.getNumberOfPoints(); i++) {
      if (expectedProperties.getStatus(i) == actualProperties.getStatus(i)
          && expectedProperties.getStatus(i) != CubicEosKernels.STATUS_NOT_CONVERGED) {
        for (int property = 0; property < CubicEosKernels.PROP_PER_PHASE; property++) {
          double liquid = expectedProperties.getLiquidProperty(i, property);
          double vapour = expectedProperties.getVapourProperty(i, property);
          assertEquals(liquid, actualProperties.getLiquidProperty(i, property),
              1.0e-6 * Math.max(1.0e4, Math.abs(liquid)));
          assertEquals(vapour, actualProperties.getVapourProperty(i, property),
              1.0e-6 * Math.max(1.0e4, Math.abs(vapour)));
        }
      }
    }

    BatchPhaseResult expectedPhase = reference.fugacity(temperature, pressure, CubicEosKernels.ROOT_VAPOUR);
    BatchPhaseResult actualPhase = device.fugacity(temperature, pressure, CubicEosKernels.ROOT_VAPOUR);
    for (int i = 0; i < expectedPhase.getNumberOfPoints(); i++) {
      assertEquals(expectedPhase.getCompressibility(i), actualPhase.getCompressibility(i), 1.0e-10);
      assertEquals(expectedPhase.getLnFugacityCoefficient(i, 13), actualPhase.getLnFugacityCoefficient(i, 13), 1.0e-9);
    }
  }

  /**
   * Without the CPU opt-in the automatic selection uses TornadoVM only when a GPU or accelerator exists.
   */
  @Test
  public void testAutomaticSelectionRequiresGpu() {
    Assumptions.assumeTrue(BatchFlashBackends.createTornado(true) != null,
        "TornadoVM or an OpenCL device is not available");
    BatchFlashBackend gpuOnly = BatchFlashBackends.createTornado(false);
    BatchFlashBackend automatic = BatchFlashBackends.select("auto", false);
    assertEquals(gpuOnly != null, automatic.isAccelerated());
    assertTrue(BatchFlashBackends.select("tornadovm", false).isAccelerated());
  }
}

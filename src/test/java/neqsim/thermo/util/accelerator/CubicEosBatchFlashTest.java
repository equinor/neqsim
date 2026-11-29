package neqsim.thermo.util.accelerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests of the batch cubic-EOS flash against the ordinary NeqSim flash, and of the backend fallback.
 *
 * @author NeqSim
 * @version 1.0
 */
public class CubicEosBatchFlashTest {
  /**
   * Create a 14-component gas-condensate fluid.
   *
   * @param usePr true for the PR equation of state, false for SRK
   * @return the fluid with the classic mixing rule set
   */
  static SystemInterface createFluid(boolean usePr) {
    SystemInterface fluid = usePr ? new SystemPrEos(300.0, 50.0) : new SystemSrkEos(300.0, 50.0);
    fluid.addComponent("nitrogen", 0.5);
    fluid.addComponent("CO2", 2.0);
    fluid.addComponent("methane", 70.0);
    fluid.addComponent("ethane", 8.0);
    fluid.addComponent("propane", 5.0);
    fluid.addComponent("i-butane", 1.0);
    fluid.addComponent("n-butane", 2.0);
    fluid.addComponent("i-pentane", 1.0);
    fluid.addComponent("n-pentane", 1.0);
    fluid.addComponent("n-hexane", 1.5);
    fluid.addComponent("n-heptane", 3.0);
    fluid.addComponent("n-octane", 2.0);
    fluid.addComponent("n-nonane", 1.5);
    fluid.addComponent("nC10", 1.5);
    fluid.setMixingRule(2);
    return fluid;
  }

  /**
   * Build a rectangular temperature-pressure grid.
   *
   * @param temperature the array receiving the temperatures [K]
   * @param pressure the array receiving the pressures [bara]
   * @param nt the number of temperatures
   * @param np the number of pressures
   */
  static void fillGrid(double[] temperature, double[] pressure, int nt, int np) {
    for (int i = 0; i < nt; i++) {
      for (int j = 0; j < np; j++) {
        temperature[i * np + j] = 180.0 + 300.0 * i / (nt - 1);
        pressure[i * np + j] = 2.0 + 250.0 * j / (np - 1);
      }
    }
  }

  /**
   * Reduced Gibbs energy of a two-phase batch result relative to the single-phase feed.
   *
   * @param model the batch model
   * @param result the batch result
   * @param point the point index
   * @param temperature the temperature [K]
   * @param pressure the pressure [bara]
   * @return the Gibbs energy change divided by RT per mole of feed; negative when the split is more stable
   */
  static double gibbsEnergyOfMixing(CubicEosBatchModel model, BatchFlashResult result, int point, double temperature,
      double pressure) {
    int n = model.getNumberOfComponents();
    double[] par = model.getParameters();
    double[] kij = model.getInteractionParameters();
    double[] feed = model.getFeed();
    double[] sqrtA = new double[n];
    double[] lnPhi = new double[n];
    double[] liquid = new double[n];
    double[] vapour = new double[n];
    for (int k = 0; k < n; k++) {
      liquid[k] = result.getLiquidMoleFraction(point, k);
      vapour[k] = result.getVapourMoleFraction(point, k);
    }
    double beta = result.getVapourFraction(point);
    CubicEosKernels.initSqrtA(n, temperature, par, sqrtA, 0);
    double gibbs = 0.0;
    CubicEosKernels.lnPhi(n, temperature, pressure, CubicEosKernels.ROOT_STABLE, par, kij, feed, 0, sqrtA, 0, lnPhi, 0);
    for (int k = 0; k < n; k++) {
      gibbs -= feed[k] * (Math.log(feed[k]) + lnPhi[k]);
    }
    CubicEosKernels.lnPhi(n, temperature, pressure, CubicEosKernels.ROOT_STABLE, par, kij, liquid, 0, sqrtA, 0, lnPhi,
        0);
    for (int k = 0; k < n; k++) {
      gibbs += (1.0 - beta) * liquid[k] * (Math.log(liquid[k]) + lnPhi[k]);
    }
    CubicEosKernels.lnPhi(n, temperature, pressure, CubicEosKernels.ROOT_STABLE, par, kij, vapour, 0, sqrtA, 0, lnPhi,
        0);
    for (int k = 0; k < n; k++) {
      gibbs += beta * vapour[k] * (Math.log(vapour[k]) + lnPhi[k]);
    }
    return gibbs;
  }

  /**
   * Compare every converged batch point with the ordinary NeqSim flash.
   *
   * @param usePr true for the PR equation of state, false for SRK
   */
  private void compareWithRigorousFlash(boolean usePr) {
    SystemInterface fluid = createFluid(usePr);
    CubicEosBatchFlash batch = new CubicEosBatchFlash(fluid, BatchFlashBackends.java());
    batch.setRigorousFallback(false);
    int nt = 16;
    int np = 16;
    double[] temperature = new double[nt * np];
    double[] pressure = new double[nt * np];
    fillGrid(temperature, pressure, nt, np);
    BatchFlashResult result = batch.flash(temperature, pressure);
    int n = result.getNumberOfComponents();
    int twoPhase = 0;
    int nearCritical = 0;
    for (int i = 0; i < result.getNumberOfPoints(); i++) {
      if (result.getStatus(i) == CubicEosKernels.STATUS_NOT_CONVERGED) {
        continue;
      }
      SystemInterface reference = fluid.clone();
      reference.setTemperature(temperature[i]);
      reference.setPressure(pressure[i]);
      new ThermodynamicOperations(reference).TPflash();
      String point = "T=" + temperature[i] + " K, P=" + pressure[i] + " bara";
      if (result.isTwoPhase(i) && reference.getNumberOfPhases() == 1) {
        // Close to the critical point the ordinary flash can report a single phase although a split exists. The
        // batch result is then accepted only when it has the lower Gibbs energy.
        nearCritical++;
        assertTrue(gibbsEnergyOfMixing(batch.getModel(), result, i, temperature[i], pressure[i]) < 0.0, point);
      } else if (result.isTwoPhase(i)) {
        twoPhase++;
        assertEquals(2, reference.getNumberOfPhases(), point);
        assertEquals(reference.getPhase(0).getBeta(), result.getVapourFraction(i), 1.0e-5, point);
        assertEquals(reference.getPhase(0).getZ(), result.getVapourCompressibility(i), 1.0e-5, point);
        assertEquals(reference.getPhase(1).getZ(), result.getLiquidCompressibility(i), 1.0e-5, point);
        for (int k = 0; k < n; k++) {
          assertEquals(reference.getPhase(0).getComponent(k).getx(), result.getVapourMoleFraction(i, k), 1.0e-5, point);
          assertEquals(reference.getPhase(1).getComponent(k).getx(), result.getLiquidMoleFraction(i, k), 1.0e-5, point);
        }
      } else {
        assertEquals(1, reference.getNumberOfPhases(), point);
        assertEquals(reference.getPhase(0).getType() == PhaseType.GAS ? 1.0 : 0.0, result.getVapourFraction(i), 0.0,
            point);
        assertEquals(reference.getPhase(0).getZ(), result.getVapourCompressibility(i), 1.0e-7, point);
      }
    }
    assertTrue(nearCritical <= 3, "only isolated near-critical points may differ in phase count");
    assertTrue(twoPhase > 50, "the grid must cover the two-phase region");
    assertTrue(result.count(CubicEosKernels.STATUS_NOT_CONVERGED) < result.getNumberOfPoints() / 20,
        "at most 5 % of the points may need the rigorous flash");
    assertEquals(0, result.count(CubicEosKernels.STATUS_INVALID_INPUT));
  }

  /**
   * The SRK batch flash reproduces the ordinary flash.
   */
  @Test
  public void testFlashMatchesRigorousFlashSrk() {
    compareWithRigorousFlash(false);
  }

  /**
   * The PR batch flash reproduces the ordinary flash.
   */
  @Test
  public void testFlashMatchesRigorousFlashPr() {
    compareWithRigorousFlash(true);
  }

  /**
   * Fugacity coefficients and compressibility factors of single-phase states match NeqSim.
   */
  @Test
  public void testFugacityMatchesNeqSim() {
    SystemInterface fluid = createFluid(false);
    CubicEosBatchFlash batch = new CubicEosBatchFlash(fluid, BatchFlashBackends.java());
    double[] temperature = {500.0, 520.0, 160.0};
    double[] pressure = {20.0, 5.0, 300.0};
    BatchPhaseResult result = batch.fugacity(temperature, pressure, CubicEosKernels.ROOT_STABLE);
    assertEquals(3, result.getNumberOfPoints());
    for (int i = 0; i < temperature.length; i++) {
      SystemInterface reference = fluid.clone();
      reference.setTemperature(temperature[i]);
      reference.setPressure(pressure[i]);
      new ThermodynamicOperations(reference).TPflash();
      assertEquals(1, reference.getNumberOfPhases());
      assertEquals(reference.getPhase(0).getZ(), result.getCompressibility(i), 1.0e-8);
      for (int k = 0; k < batch.getModel().getNumberOfComponents(); k++) {
        double expected = reference.getPhase(0).getComponent(k).getFugacityCoefficient();
        assertEquals(expected, result.getFugacityCoefficient(i, k), 1.0e-8 * Math.max(1.0, expected));
        assertEquals(Math.log(expected), result.getLnFugacityCoefficient(i, k), 1.0e-8);
      }
    }
  }

  /**
   * Compare the batch phase properties with the NeqSim phase objects after a flash and initProperties().
   *
   * @param usePr true for the PR equation of state, false for SRK
   */
  private void comparePropertiesWithNeqSim(boolean usePr) {
    SystemInterface fluid = createFluid(usePr);
    CubicEosBatchFlash batch = new CubicEosBatchFlash(fluid, BatchFlashBackends.java());
    batch.setRigorousFallback(false);
    assertTrue(batch.getModel().supportsProperties());
    int nt = 10;
    int np = 10;
    double[] temperature = new double[nt * np];
    double[] pressure = new double[nt * np];
    for (int i = 0; i < nt; i++) {
      for (int j = 0; j < np; j++) {
        temperature[i * np + j] = 220.0 + 25.0 * i;
        pressure[i * np + j] = 3.0 + 20.0 * j;
      }
    }
    BatchFlashResult result = batch.flashWithProperties(temperature, pressure);
    assertTrue(result.hasProperties());
    int compared = 0;
    for (int i = 0; i < result.getNumberOfPoints(); i++) {
      if (result.getStatus(i) == CubicEosKernels.STATUS_NOT_CONVERGED) {
        continue;
      }
      SystemInterface reference = fluid.clone();
      reference.setTemperature(temperature[i]);
      reference.setPressure(pressure[i]);
      new ThermodynamicOperations(reference).TPflash();
      reference.initProperties();
      boolean twoPhase = reference.getNumberOfPhases() > 1;
      if (twoPhase != result.isTwoPhase(i)) {
        continue;
      }
      compared++;
      String point = "T=" + temperature[i] + " K, P=" + pressure[i] + " bara";
      for (int phase = 0; phase < reference.getNumberOfPhases(); phase++) {
        boolean vapour = phase == 0;
        neqsim.thermo.phase.PhaseInterface expected = reference.getPhase(phase);
        double[] values = {expected.getDensity("kg/m3"), expected.getEnthalpy("J/kg"), expected.getSoundSpeed(),
            expected.getMolarMass(), expected.getCp("J/kgK"), expected.getCv("J/kgK")};
        for (int property = 0; property < CubicEosKernels.PROP_PER_PHASE; property++) {
          double actual = vapour ? result.getVapourProperty(i, property) : result.getLiquidProperty(i, property);
          double scale = property == CubicEosKernels.PROP_ENTHALPY ? Math.max(Math.abs(values[property]), 1.0e4)
              : Math.abs(values[property]);
          assertEquals(values[property], actual, 1.0e-6 * scale, point + ", phase " + phase + ", property " + property);
        }
      }
      if (!twoPhase) {
        assertEquals(result.getVapourProperty(i, CubicEosKernels.PROP_DENSITY),
            result.getLiquidProperty(i, CubicEosKernels.PROP_DENSITY), 0.0, point);
      }
    }
    assertTrue(compared > 90, "nearly all points must be compared");
  }

  /**
   * SRK batch densities, enthalpies, heat capacities and speeds of sound reproduce the NeqSim phase properties.
   */
  @Test
  public void testPropertiesMatchNeqSimSrk() {
    comparePropertiesWithNeqSim(false);
  }

  /**
   * PR batch densities, enthalpies, heat capacities and speeds of sound reproduce the NeqSim phase properties.
   */
  @Test
  public void testPropertiesMatchNeqSimPr() {
    comparePropertiesWithNeqSim(true);
  }

  /**
   * Properties are only available from flashWithProperties, and unconverged points get them from the ordinary flash.
   */
  @Test
  public void testPropertiesAvailabilityAndRigorousFallback() {
    SystemInterface fluid = createFluid(false);
    CubicEosBatchFlash batch = new CubicEosBatchFlash(fluid, BatchFlashBackends.java());
    double[] temperature = {300.0, 500.0};
    double[] pressure = {50.0, 10.0};
    final BatchFlashResult plain = batch.flash(temperature, pressure);
    assertFalse(plain.hasProperties());
    assertThrows(IllegalStateException.class, () -> plain.getLiquidProperty(0, CubicEosKernels.PROP_DENSITY));

    BatchFlashResult direct = batch.flashWithProperties(temperature, pressure);
    assertEquals(0, direct.getNumberOfRigorousPoints());
    batch.setMaxIterations(1);
    BatchFlashResult refined = batch.flashWithProperties(temperature, pressure);
    assertEquals(1, refined.getNumberOfRigorousPoints());
    for (int property = 0; property < CubicEosKernels.PROP_PER_PHASE; property++) {
      double liquid = direct.getLiquidProperty(0, property);
      double vapour = direct.getVapourProperty(0, property);
      assertEquals(liquid, refined.getLiquidProperty(0, property), 1.0e-6 * Math.max(1.0e4, Math.abs(liquid)));
      assertEquals(vapour, refined.getVapourProperty(0, property), 1.0e-6 * Math.max(1.0e4, Math.abs(vapour)));
    }
    assertTrue(direct.getLiquidProperty(0, CubicEosKernels.PROP_DENSITY) > 400.0);
    assertTrue(direct.getVapourProperty(0, CubicEosKernels.PROP_DENSITY) < 100.0);

    int n = batch.getModel().getNumberOfComponents();
    double[] compositions = new double[2 * n];
    System.arraycopy(batch.getModel().getFeed(), 0, compositions, 0, n);
    System.arraycopy(batch.getModel().getFeed(), 0, compositions, n, n);
    batch.setMaxIterations(400);
    BatchFlashResult perPoint = batch.flashWithProperties(temperature, pressure, compositions);
    assertEquals(direct.getLiquidProperty(0, CubicEosKernels.PROP_ENTHALPY),
        perPoint.getLiquidProperty(0, CubicEosKernels.PROP_ENTHALPY), 1.0e-9);
  }

  /**
   * Points the batch kernel does not converge are recalculated with the ordinary flash.
   */
  @Test
  public void testRigorousFallbackResolvesUnconvergedPoints() {
    SystemInterface fluid = createFluid(false);
    CubicEosBatchFlash batch = new CubicEosBatchFlash(fluid, BatchFlashBackends.java());
    batch.setMaxIterations(1);
    double[] temperature = {300.0, 280.0, 500.0};
    double[] pressure = {50.0, 30.0, 10.0};

    batch.setRigorousFallback(false);
    BatchFlashResult raw = batch.flash(temperature, pressure);
    assertEquals(2, raw.count(CubicEosKernels.STATUS_NOT_CONVERGED));
    assertEquals(0, raw.getNumberOfRigorousPoints());

    batch.setRigorousFallback(true);
    BatchFlashResult refined = batch.flash(temperature, pressure);
    assertEquals(0, refined.count(CubicEosKernels.STATUS_NOT_CONVERGED));
    assertEquals(2, refined.getNumberOfRigorousPoints());
    assertEquals(2, refined.count(CubicEosKernels.STATUS_TWO_PHASE));

    SystemInterface reference = fluid.clone();
    reference.setTemperature(temperature[0]);
    reference.setPressure(pressure[0]);
    new ThermodynamicOperations(reference).TPflash();
    assertEquals(reference.getPhase(0).getBeta(), refined.getVapourFraction(0), 1.0e-10);
    assertEquals(reference.getPhase(1).getComponent(13).getx(), refined.getLiquidMoleFraction(0, 13), 1.0e-10);
    assertEquals(1.0, refined.getVapourFraction(2), 0.0);
  }

  /**
   * Each point can have its own feed composition.
   */
  @Test
  public void testPerPointCompositions() {
    SystemInterface fluid = createFluid(false);
    CubicEosBatchFlash batch = new CubicEosBatchFlash(fluid, BatchFlashBackends.java());
    int n = batch.getModel().getNumberOfComponents();
    double[] feed = batch.getModel().getFeed();
    double[] compositions = new double[2 * n];
    System.arraycopy(feed, 0, compositions, 0, n);
    // Second point: a lean gas of methane and ethane only, given in unnormalised moles.
    compositions[n + 2] = 90.0;
    compositions[n + 3] = 10.0;
    double[] temperature = {300.0, 300.0};
    double[] pressure = {50.0, 50.0};
    BatchFlashResult perPoint = batch.flash(temperature, pressure, compositions);
    BatchFlashResult shared = batch.flash(temperature, pressure);

    assertTrue(perPoint.isTwoPhase(0));
    assertEquals(shared.getVapourFraction(0), perPoint.getVapourFraction(0), 1.0e-12);
    assertEquals(CubicEosKernels.STATUS_SINGLE_PHASE, perPoint.getStatus(1));
    assertEquals(1.0, perPoint.getVapourFraction(1), 0.0);
    assertEquals(0.9, perPoint.getVapourMoleFraction(1, 2), 1.0e-12);
    assertThrows(IllegalArgumentException.class, () -> batch.flash(temperature, pressure, new double[n]));
    assertThrows(IllegalArgumentException.class, () -> batch.flash(temperature, new double[1]));
  }

  /**
   * Unusable temperatures and pressures are reported, not propagated as exceptions.
   */
  @Test
  public void testInvalidInputIsFlagged() {
    CubicEosBatchFlash batch = new CubicEosBatchFlash(createFluid(false), BatchFlashBackends.java());
    BatchFlashResult result = batch.flash(new double[] {300.0, -5.0, Double.NaN}, new double[] {0.0, 50.0, 50.0});
    assertEquals(3, result.count(CubicEosKernels.STATUS_INVALID_INPUT));
    assertTrue(Double.isNaN(result.getVapourFraction(0)));
    assertEquals(0, batch.flash(new double[0], new double[0]).getNumberOfPoints());
  }

  /**
   * Fluids with a model the kernels do not implement are rejected, so callers can use the ordinary flash.
   */
  @Test
  public void testUnsupportedFluidIsRejected() {
    SystemInterface cpa = new SystemSrkCPAstatoil(300.0, 50.0);
    cpa.addComponent("methane", 90.0);
    cpa.addComponent("water", 10.0);
    cpa.setMixingRule(10);
    assertFalse(CubicEosBatchFlash.isSupported(cpa));
    assertNotNull(CubicEosBatchModel.unsupportedReason(cpa));
    assertThrows(UnsupportedOperationException.class, () -> new CubicEosBatchFlash(cpa, BatchFlashBackends.java()));

    SystemInterface temperatureDependentKij = new SystemSrkEos(300.0, 50.0);
    temperatureDependentKij.addComponent("methane", 90.0);
    temperatureDependentKij.addComponent("n-heptane", 10.0);
    temperatureDependentKij.setMixingRule(8);
    assertFalse(CubicEosBatchFlash.isSupported(temperatureDependentKij));

    assertTrue(CubicEosBatchFlash.isSupported(createFluid(true)));
    assertFalse(CubicEosBatchFlash.isSupported(null));
  }

  /**
   * The threaded and the single-threaded Java execution give identical results.
   */
  @Test
  public void testParallelExecutionMatchesSequential() {
    SystemInterface fluid = createFluid(false);
    double[] temperature = new double[400];
    double[] pressure = new double[400];
    fillGrid(temperature, pressure, 20, 20);
    BatchFlashResult sequential = new CubicEosBatchFlash(fluid, new JavaBatchFlashBackend(Integer.MAX_VALUE))
        .flash(temperature, pressure);
    BatchFlashResult parallel = new CubicEosBatchFlash(fluid, new JavaBatchFlashBackend(1)).flash(temperature,
        pressure);
    assertEquals("Java (single thread)", sequential.getBackendName());
    assertEquals("Java (parallel streams)", parallel.getBackendName());
    for (int i = 0; i < 400; i++) {
      assertEquals(sequential.getStatus(i), parallel.getStatus(i));
      assertEquals(sequential.getVapourFraction(i), parallel.getVapourFraction(i), 0.0);
      assertEquals(sequential.getLiquidMoleFraction(i, 13), parallel.getLiquidMoleFraction(i, 13), 0.0);
    }
  }

  /**
   * A failing accelerator is replaced by ordinary Java execution without losing the calculation.
   */
  @Test
  public void testFailingAcceleratorFallsBackToJava() {
    BatchFlashBackend broken = new BatchFlashBackend() {
      @Override
      public String getName() {
        return "broken accelerator";
      }

      @Override
      public boolean isAccelerated() {
        return true;
      }

      @Override
      public void tpFlash(int components, int zStride, int maxIterations, double[] par, double[] kij,
          double[] temperature, double[] pressure, double[] z, double[] beta, double[] x, double[] y, double[] zfac,
          int[] status) {
        beta[0] = 12345.0;
        throw new IllegalStateException("device lost");
      }

      @Override
      public void tpFlashProperties(int components, int zStride, int maxIterations, double[] par, double[] kij,
          double[] cal, double[] temperature, double[] pressure, double[] z, double[] beta, double[] x, double[] y,
          double[] zfac, double[] prop, int[] status) {
        throw new IllegalStateException("device lost");
      }

      @Override
      public void fugacity(int components, int zStride, int root, double[] par, double[] kij, double[] temperature,
          double[] pressure, double[] z, double[] lnPhi, double[] zfac) {
        throw new UnsupportedClassVersionError("runtime missing");
      }
    };
    SystemInterface fluid = createFluid(false);
    double[] temperature = {300.0, 400.0};
    double[] pressure = {50.0, 20.0};
    BatchFlashResult expected = new CubicEosBatchFlash(fluid, BatchFlashBackends.java()).flash(temperature, pressure);

    FallbackBatchFlashBackend backend = new FallbackBatchFlashBackend(broken, BatchFlashBackends.java());
    assertTrue(backend.isAccelerated());
    CubicEosBatchFlash batch = new CubicEosBatchFlash(fluid, backend);
    BatchFlashResult result = batch.flash(temperature, pressure);
    assertTrue(backend.hasFallenBack());
    assertFalse(backend.isAccelerated());
    assertEquals(expected.getVapourFraction(0), result.getVapourFraction(0), 0.0);
    assertEquals(expected.getStatus(1), result.getStatus(1));
    assertEquals("Java (parallel streams)", backend.getName());

    // Batches below the minimum size never reach the accelerator.
    FallbackBatchFlashBackend sizeLimited = new FallbackBatchFlashBackend(broken, BatchFlashBackends.java(), 100);
    BatchFlashResult small = new CubicEosBatchFlash(fluid, sizeLimited).flash(temperature, pressure);
    assertFalse(sizeLimited.hasFallenBack());
    assertEquals("Java (parallel streams)", small.getBackendName());
    assertEquals(expected.getVapourFraction(0), small.getVapourFraction(0), 0.0);

    FallbackBatchFlashBackend second = new FallbackBatchFlashBackend(broken, BatchFlashBackends.java());
    BatchPhaseResult phase = new CubicEosBatchFlash(fluid, second).fugacity(temperature, pressure,
        CubicEosKernels.ROOT_VAPOUR);
    assertTrue(second.hasFallenBack());
    assertTrue(phase.getCompressibility(1) > 0.5);
  }

  /**
   * Backend selection never fails: without TornadoVM and a GPU the ordinary Java engine is returned.
   */
  @Test
  public void testBackendSelectionFallsBackToJava() {
    assertFalse(BatchFlashBackends.select("java", true).isAccelerated());
    assertFalse(BatchFlashBackends.select("off", false).isAccelerated());
    BatchFlashBackend automatic = BatchFlashBackends.select("auto", false);
    assertNotNull(automatic);
    if (BatchFlashBackends.createTornado(false) == null) {
      assertFalse(automatic.isAccelerated());
      assertFalse(BatchFlashBackends.select(null, false).isAccelerated());
    }
    BatchFlashBackends.reset();
    assertNotNull(BatchFlashBackends.getDefault());
    assertNotNull(BatchFlashBackends.getDefault().getName());
  }

  /**
   * The example in docs/thermo/gpu_batch_flash.md.
   */
  @Test
  public void testDocumentationExample() {
    SystemInterface fluid = new SystemSrkEos(298.15, 50.0);
    fluid.addComponent("methane", 0.80);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.05);
    fluid.addComponent("n-heptane", 0.07);
    fluid.setMixingRule(2);

    // 10 000 temperature-pressure points of the same fluid
    int points = 10000;
    double[] temperatureK = new double[points];
    double[] pressureBara = new double[points];
    for (int i = 0; i < points; i++) {
      temperatureK[i] = 250.0 + 150.0 * (i % 100) / 99.0;
      pressureBara[i] = 5.0 + 145.0 * (i / 100) / 99.0;
    }

    CubicEosBatchFlash batch = new CubicEosBatchFlash(fluid); // GPU if available, otherwise Java
    BatchFlashResult result = batch.flash(temperatureK, pressureBara);

    double vapourFraction = result.getVapourFraction(0);
    double heptaneInLiquid = result.getLiquidMoleFraction(0, 3);
    String engine = result.getBackendName();

    assertTrue(result.isTwoPhase(0));
    assertEquals(0, result.count(CubicEosKernels.STATUS_NOT_CONVERGED));
    assertTrue(vapourFraction > 0.5 && vapourFraction < 1.0);
    assertTrue(heptaneInLiquid > 0.3);
    assertNotNull(engine);
    assertTrue(result.count(CubicEosKernels.STATUS_TWO_PHASE) > 1000);
  }
}

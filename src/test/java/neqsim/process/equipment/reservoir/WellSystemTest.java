package neqsim.process.equipment.reservoir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Unit tests for WellSystem integrated well model.
 *
 * @author NeqSim development team
 */
class WellSystemTest {
  private SystemInterface gasFluid;
  private Stream reservoirStream;

  @BeforeEach
  void setUp() {
    prepareFluid(0.85, "n-butane", 0.02);
  }

  /**
   * Prepare the gas or rich condensate fixture.
   *
   * @param methane methane mole fraction
   * @param heavy heavy component
   * @param fraction heavy mole fraction
   */
  private void prepareFluid(double methane, String heavy, double fraction) {
    gasFluid = new SystemSrkEos(85.0, 250.0);
    gasFluid.addComponent("methane", methane);
    gasFluid.addComponent("ethane", 0.08);
    gasFluid.addComponent("propane", 0.04);
    gasFluid.addComponent(heavy, fraction);
    gasFluid.addComponent("CO2", 0.01);
    gasFluid.setMixingRule("classic");
    gasFluid.init(0);

    reservoirStream = new Stream("reservoir", gasFluid);
    reservoirStream.setFlowRate(3.0, "MSm3/day");
    reservoirStream.setTemperature(85.0, "C");
    reservoirStream.setPressure(250.0, "bara");
    reservoirStream.run();
  }

  @Test
  void testBasicConstruction() {
    WellSystem well = new WellSystem("test_well");
    assertNotNull(well);
    assertEquals("test_well", well.getName());
  }

  @Test
  void testProductionIndexIPR() {
    WellSystem well = new WellSystem("pi_well");
    well.setReservoirStream(reservoirStream);
    well.setProductionIndex(2.5e-6, "Sm3/day/bar2");
    well.setIPRModel(WellSystem.IPRModel.PRODUCTION_INDEX);
    well.setWellheadPressure(50.0, "bara");
    well.setTubingDiameter(0.1, "m");
    well.setTubingLength(3000.0, "m");
    well.setPressureDropCorrelation(TubingPerformance.PressureDropCorrelation.BEGGS_BRILL);

    well.run();

    // Check that output stream was created
    assertNotNull(well.getOutletStream(), "Should have outlet stream");

    double flowRate = well.getOperatingFlowRate("MSm3/day");
    double bhp = well.getBottomHolePressure("bara");

    assertTrue(flowRate >= 0, "Flow rate should be non-negative");
    assertTrue(bhp >= 0, "BHP should be non-negative");
  }

  /** Linear PI uses pressure drawdown and a pressure update retains the configured inlet object. */
  @Test
  void testLinearProductionIndexAndReservoirPressureUpdate() {
    WellSystem well = new WellSystem("linear_pi_well", reservoirStream);
    well.setProductionIndex(20.0, "Sm3/day/bar");

    double[][] curve = well.generateIPRCurve(3);
    assertEquals(2500.0, curve[0][1], 1.0e-10);
    assertEquals(125.0, curve[1][1], 1.0e-10);

    well.setReservoirPressure(220.0, "bara");
    assertEquals(220.0, well.getReservoirPressure("bara"), 1.0e-12);
    assertEquals(220.0, reservoirStream.getPressure("bara"), 1.0e-12);
    assertTrue(well.getInletStream() == reservoirStream);
  }

  @Test
  void testCollapsedBracketStoresBhpAtOperatingRate() {
    double productivityIndex = 1.0e-3;
    WellSystem well = new WellSystem("collapsed_bracket_well");
    well.setReservoirStream(reservoirStream);
    well.setProductionIndex(productivityIndex, "Sm3/day/bar2");
    well.setIPRModel(WellSystem.IPRModel.PRODUCTION_INDEX);
    well.setWellheadPressure(50.0, "bara");
    well.setTubingDiameter(0.1, "m");
    well.setTubingLength(3000.0, "m");

    well.run();

    double operatingRate = well.getOperatingFlowRate("Sm3/day");
    double reservoirPressure = well.getReservoirPressure("bara");
    double expectedBhp = Math.sqrt(reservoirPressure * reservoirPressure - operatingRate / productivityIndex);
    double vlpBhp = well.generateVLPCurve(new double[] {operatingRate})[1][0];

    assertEquals(expectedBhp, well.getBottomHolePressure("bara"), 1.0e-9,
        "Stored BHP must be evaluated at the stored operating rate");
    assertTrue(well.isOperatingPointConverged());
    assertEquals(expectedBhp - vlpBhp, well.getOperatingPointResidual("bar"), 1.0e-9);
    assertTrue(Math.abs(well.getOperatingPointResidual("bar")) < 0.1,
        "Pressure residual must meet the configured convergence tolerance");
    assertTrue(well.getBottomHolePressure("bara") >= well.getWellheadPressure("bara") - 0.1,
        "A converged producing-well BHP must not fall materially below its wellhead pressure");
    assertTrue(well.getOperatingPointIterations() > 0);
  }

  @Test
  void testMissingPhysicalCrossingIsReportedAsUnconverged() {
    SystemInterface depletedFluid = gasFluid.clone();
    depletedFluid.setPressure(40.0, "bara");
    Stream depletedStream = new Stream("depleted reservoir", depletedFluid);
    depletedStream.run();

    WellSystem well = new WellSystem("infeasible_well", depletedStream);
    well.setProductionIndex(1.0e-3, "Sm3/day/bar2");
    well.setIPRModel(WellSystem.IPRModel.PRODUCTION_INDEX);
    well.setWellheadPressure(50.0, "bara");

    well.run();

    assertFalse(well.isOperatingPointConverged());
    assertEquals(0.0, well.getOperatingFlowRate("Sm3/day"), 0.0);
    assertEquals(40.0, well.getBottomHolePressure("bara"), 1.0e-9);
    assertEquals(-10.0, well.getOperatingPointResidual("bar"), 1.0e-9);
  }

  @Test
  void testVogelIPR() {
    WellSystem well = new WellSystem("vogel_well");
    well.setReservoirStream(reservoirStream);
    well.setVogelParameters(5.0, 150.0, 250.0); // qTest, pwfTest, pRes
    well.setIPRModel(WellSystem.IPRModel.VOGEL);
    well.setWellheadPressure(50.0, "bara");
    well.setTubingDiameter(0.1, "m");
    well.setTubingLength(2500.0, "m");

    well.run();

    assertNotNull(well.getOutletStream(), "Should have outlet stream with Vogel");
  }

  @Test
  void testFetkovichIPR() {
    WellSystem well = new WellSystem("fetkovich_well");
    well.setReservoirStream(reservoirStream);
    well.setFetkovichParameters(0.015, 0.85, 250.0); // C, n, pRes
    well.setIPRModel(WellSystem.IPRModel.FETKOVICH);
    well.setWellheadPressure(50.0, "bara");
    well.setTubingDiameter(0.1, "m");
    well.setTubingLength(3000.0, "m");

    well.run();

    assertNotNull(well.getOutletStream(), "Should have outlet stream with Fetkovich");
  }

  @Test
  void testSettersAndGetters() {
    WellSystem well = new WellSystem("getter_test");
    well.setReservoirStream(reservoirStream);

    well.setProductionIndex(3.5e-6, "Sm3/day/bar2");
    well.setWellheadPressure(55.0, "bara");
    well.setTubingDiameter(0.12, "m");
    well.setTubingLength(2800.0, "m");

    // Run to initialize internal components
    well.run();

    assertEquals(55.0, well.getWellheadPressure("bara"), 1.0);
  }

  @Test
  void testDrawdown() {
    WellSystem well = new WellSystem("drawdown_well");
    well.setReservoirStream(reservoirStream);
    well.setProductionIndex(3.0e-6, "Sm3/day/bar2");
    well.setWellheadPressure(50.0, "bara");
    well.setTubingDiameter(0.1, "m");
    well.setTubingLength(2500.0, "m");

    well.run();

    double drawdown = well.getDrawdown("bar");
    assertTrue(drawdown >= 0, "Drawdown should be non-negative");
  }

  @Test
  void testIPRModelEnum() {
    assertNotNull(WellSystem.IPRModel.PRODUCTION_INDEX);
    assertNotNull(WellSystem.IPRModel.VOGEL);
    assertNotNull(WellSystem.IPRModel.FETKOVICH);
    assertNotNull(WellSystem.IPRModel.BACKPRESSURE);
    assertNotNull(WellSystem.IPRModel.TABLE);
  }

  @Test
  void testVLPSolverModeEnum() {
    assertNotNull(WellSystem.VLPSolverMode.SIMPLIFIED);
    assertNotNull(WellSystem.VLPSolverMode.BEGGS_BRILL);
    assertNotNull(WellSystem.VLPSolverMode.HAGEDORN_BROWN);
    assertNotNull(WellSystem.VLPSolverMode.GRAY);
    assertNotNull(WellSystem.VLPSolverMode.HASAN_KABIR);
    assertNotNull(WellSystem.VLPSolverMode.DUNS_ROS);
  }

  @Test
  void testVLPSolverModeSelection() {
    WellSystem well = new WellSystem("solver_mode_test");
    well.setReservoirStream(reservoirStream);
    well.setVogelParameters(5.0, 150.0, 250.0);
    well.setIPRModel(WellSystem.IPRModel.VOGEL);
    well.setWellheadPressure(50.0, "bara");
    well.setTubingDiameter(0.1, "m");
    well.setTubingLength(2500.0, "m");

    // Default should be SIMPLIFIED
    assertEquals(WellSystem.VLPSolverMode.SIMPLIFIED, well.getVLPSolverMode());

    // Configuring a correlation alone preserves the default simplified solver.
    well.setPressureDropCorrelation(TubingPerformance.PressureDropCorrelation.GRAY);
    assertEquals(WellSystem.VLPSolverMode.SIMPLIFIED, well.getVLPSolverMode());

    // Test setting to BEGGS_BRILL
    well.setVLPSolverMode(WellSystem.VLPSolverMode.BEGGS_BRILL);
    assertEquals(WellSystem.VLPSolverMode.BEGGS_BRILL, well.getVLPSolverMode());
  }

  @Test
  void testPressureDropCorrelationEnum() {
    assertNotNull(TubingPerformance.PressureDropCorrelation.BEGGS_BRILL);
    assertNotNull(TubingPerformance.PressureDropCorrelation.HAGEDORN_BROWN);
    assertNotNull(TubingPerformance.PressureDropCorrelation.GRAY);
    assertNotNull(TubingPerformance.PressureDropCorrelation.HASAN_KABIR);
    assertNotNull(TubingPerformance.PressureDropCorrelation.DUNS_ROS);
  }

  @Test
  void testTemperatureModelEnum() {
    assertNotNull(TubingPerformance.TemperatureModel.ISOTHERMAL);
    assertNotNull(TubingPerformance.TemperatureModel.LINEAR_GRADIENT);
    assertNotNull(TubingPerformance.TemperatureModel.RAMEY);
    assertNotNull(TubingPerformance.TemperatureModel.HASAN_KABIR_ENERGY);
  }

  @Test
  void testDriftFluxVLPSolver() {
    // Test with a more realistic fluid (oil + gas)
    SystemInterface oilFluid = new SystemSrkEos(363.15, 100.0);
    oilFluid.addComponent("methane", 0.4);
    oilFluid.addComponent("n-heptane", 0.6);
    oilFluid.setMixingRule("classic");
    oilFluid.setTotalFlowRate(10000, "Sm3/day");
    Stream oilStream = new Stream("oil_reservoir", oilFluid);
    oilStream.run();

    WellSystem well = new WellSystem("drift_flux_test");
    well.setReservoirStream(oilStream);
    well.setVogelParameters(5.0, 150.0, 250.0);
    well.setIPRModel(WellSystem.IPRModel.VOGEL);
    well.setWellheadPressure(50.0, "bara");
    well.setTubingDiameter(0.1, "m");
    well.setTubingLength(2500.0, "m");
    well.setVLPSolverMode(WellSystem.VLPSolverMode.DRIFT_FLUX);

    assertEquals(WellSystem.VLPSolverMode.DRIFT_FLUX, well.getVLPSolverMode());

    // Solve - verify it runs without exception
    well.run();
    // Verify some reasonable output exists
    assertNotNull(well.getOutletStream());
  }

  @Test
  void testTwoFluidVLPSolver() {
    // Test with a more realistic fluid (oil + gas)
    SystemInterface oilFluid = new SystemSrkEos(363.15, 100.0);
    oilFluid.addComponent("methane", 0.4);
    oilFluid.addComponent("n-heptane", 0.6);
    oilFluid.setMixingRule("classic");
    oilFluid.setTotalFlowRate(10000, "Sm3/day");
    Stream oilStream = new Stream("oil_reservoir", oilFluid);
    oilStream.run();

    WellSystem well = new WellSystem("two_fluid_test");
    well.setReservoirStream(oilStream);
    well.setVogelParameters(5.0, 150.0, 250.0);
    well.setIPRModel(WellSystem.IPRModel.VOGEL);
    well.setWellheadPressure(50.0, "bara");
    well.setTubingDiameter(0.1, "m");
    well.setTubingLength(2500.0, "m");
    well.setVLPSolverMode(WellSystem.VLPSolverMode.TWO_FLUID);

    assertEquals(WellSystem.VLPSolverMode.TWO_FLUID, well.getVLPSolverMode());

    // Solve - verify it runs without exception
    well.run();
    // Verify some reasonable output exists
    assertNotNull(well.getOutletStream());

    double sourceFlow = oilStream.getFlowRate("Sm3/day");
    double sourceTemperature = oilStream.getTemperature();
    double sourcePressure = oilStream.getPressure();
    // The fluid-property basis must remain independent of an arbitrarily small VLP trial rate.
    double[][] nearShutIn = well.generateVLPCurve(new double[] {0.0, 1.0e-13, 1.0e-8});
    assertTrue(Double.isFinite(nearShutIn[1][0]));
    assertEquals(50.0, nearShutIn[1][0], 0.0); // Existing explicit zero-flow boundary.
    assertEquals(nearShutIn[1][1], nearShutIn[1][2], 1.0e-7);
    assertEquals(sourceFlow, oilStream.getFlowRate("Sm3/day"), 0.0);
    assertEquals(sourceTemperature, oilStream.getTemperature(), 0.0);
    assertEquals(sourcePressure, oilStream.getPressure(), 0.0);
    for (double referenceFlow : new double[] {100.0, 1.0e6}) {
      SystemInterface referenceFluid = oilStream.getFluid().clone();
      referenceFluid.setTotalFlowRate(referenceFlow, "Sm3/day");
      Stream referenceStream = new Stream("reference inventory", referenceFluid);
      referenceStream.run();
      well.setReservoirStream(referenceStream);
      double[][] rescaled = well.generateVLPCurve(new double[] {0.0, 1.0e-13, 1.0e-8});
      for (int point = 0; point < nearShutIn[1].length; point++) {
        assertEquals(nearShutIn[1][point], rescaled[1][point], 1.0e-7);
      }
      assertEquals(referenceFlow, referenceStream.getFlowRate("Sm3/day"), referenceFlow * 1.0e-12);
    }
  }

  /** A mass PI can be configured before the fluid and must agree with the actual outlet. */
  @Test
  void massProductivityUsesLinearDrawdown() {
    WellSystem well = new WellSystem("mass PI");
    well.setProductionIndex(20.0, "kg/hr/bar");
    well.setReservoirStream(reservoirStream);
    well.setWellheadPressure(120.0, "bara");
    well.setInclination(0.0);
    well.run();
    assertTrue(well.isOperatingPointConverged());
    double expected = 20.0 * (250.0 - well.getBottomHolePressure("bara"));
    assertEquals(expected, well.getOperatingFlowRate("kg/hr"), 1e-6);
    assertEquals(expected, well.getOutletStream().getFlowRate("kg/hr"), 1e-6);
    org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
        () -> well.setProductionIndex(20.0, "unknown"));
  }

  /** Exercise multiphase holdup in addition to the dry gas limit. */
  @Test
  void richGasTubingClosesWellheadPressure() {
    prepareFluid(0.80, "n-heptane", 0.07);
    checkTubing();
  }

  /** Check the single-phase limit without fictitious liquid holdup. */
  @Test
  void fullTubingClosesWellheadPressure() {
    checkTubing();
  }

  /** Compare both inclinations and replay each operating point through the standalone tubing. */
  private void checkTubing() {
    WellSystem well = new WellSystem("lift", reservoirStream);
    well.setReservoirPressure(300.0, "bara");
    well.setProductionIndex(500.0, "Sm3/day/bar");
    well.setTubingLength(3500.0, "m");
    well.setTubingDiameter(0.1016, "m");
    well.setBottomHoleTemperature(120.0, "C");
    well.setWellheadTemperature(80.0, "C");
    well.setWellheadPressure(120.0, "bara");
    for (WellSystem.VLPSolverMode mode : new WellSystem.VLPSolverMode[] {WellSystem.VLPSolverMode.HAGEDORN_BROWN,
        WellSystem.VLPSolverMode.BEGGS_BRILL}) {
      well.setVLPSolverMode(mode);
      double horizontal = 0.0;
      for (double angle : new double[] {0.0, 90.0}) {
        well.setInclination(angle);
        well.run();
        assertTrue(well.isOperatingPointConverged(), mode.name());
        double bhp = well.getBottomHolePressure("bara");
        double rate = well.getOperatingFlowRate("Sm3/day");
        assertEquals(500.0 * (300.0 - bhp), rate, 1e-6);
        assertEquals(well.getOutletStream().getFlowRate("kg/hr"), well.getOperatingFlowRate("kg/hr"), 1e-6);
        if (angle == 0.0) {
          horizontal = bhp;
        } else {
          assertTrue(bhp > horizontal + 25.0, mode.name());
        }
        Stream bottom = new Stream("bottom", gasFluid.clone());
        bottom.setFlowRate(rate, "Sm3/day");
        bottom.setPressure(bhp, "bara");
        bottom.setTemperature(120.0, "C");
        bottom.run();
        TubingPerformance tubing = new TubingPerformance("tubing", bottom);
        tubing.setTubingLength(3500.0, "m");
        tubing.setTubingDiameter(0.1016, "m");
        tubing.setWallRoughness(2.5e-5, "m");
        tubing.setInclination(angle);
        tubing.setPressureDropCorrelation(TubingPerformance.PressureDropCorrelation.valueOf(mode.name()));
        tubing.setTemperatureModel(TubingPerformance.TemperatureModel.LINEAR_GRADIENT);
        tubing.setBottomHoleTemperature(120.0, "C");
        tubing.setWellheadTemperature(80.0, "C");
        tubing.run();
        assertEquals(120.0, tubing.getWellheadPressure("bara"), 0.1);
        assertEquals(bhp, well.generateVLPCurve(new double[] {rate})[1][0], 0.25);
      }
    }
  }

  /**
   * Prepare the SRK condensate in NeqSim-Colab issue 423.
   *
   * @param pressure inlet pressure in bara
   * @param rate standard gas rate in Sm3/day
   * @return flashed inlet at bottom-hole temperature
   */
  private Stream gasInlet(double pressure, double rate) {
    SystemInterface feed = new SystemSrkEos(358.15, pressure);
    String[] names = {"methane", "ethane", "propane", "i-butane", "n-butane", "n-pentane", "n-hexane"};
    double[] amounts = {0.84, 0.08, 0.04, 0.01, 0.015, 0.01, 0.005};
    for (int i = 0; i < names.length; i++) {
      feed.addComponent(names[i], amounts[i]);
    }
    feed.setMixingRule("classic");
    feed.setMultiPhaseCheck(true);
    Stream inlet = new Stream("gas", feed);
    inlet.setFlowRate(rate, "Sm3/day");
    inlet.run();
    return inlet;
  }

  /**
   * Configure the independent forward replay for the vertical gas well.
   *
   * @param pressure flowing bottom-hole pressure in bara
   * @param rate standard gas rate in Sm3/day
   * @return configured tubing
   */
  private TubingPerformance gasTubing(double pressure, double rate) {
    TubingPerformance tubing = new TubingPerformance("tubing", gasInlet(pressure, rate));
    tubing.setTubingLength(2800.0, "m");
    tubing.setTubingDiameter(4.5, "in");
    tubing.setWallRoughness(2.5e-5, "m");
    tubing.setInclination(90.0);
    tubing.setNumberOfSegments(50);
    tubing.setPressureDropCorrelation(TubingPerformance.PressureDropCorrelation.GRAY);
    tubing.setTemperatureModel(TubingPerformance.TemperatureModel.LINEAR_GRADIENT);
    tubing.setBottomHoleTemperature(85.0, "C");
    tubing.setWellheadTemperature(25.0, "C");
    return tubing;
  }

  /** Check both fast models against independently bracketed forward Gray pressures. */
  @Test
  void fastGasWellUsesTubingConditionsAndRoughness() {
    WellSystem well = new WellSystem("gas well", gasInlet(250.0, 4e6));
    well.setProductionIndex(80.0, "Sm3/day/bar2");
    well.setIPRModel(WellSystem.IPRModel.PRODUCTION_INDEX);
    well.setTubingLength(2800.0, "m");
    well.setTubingDiameter(4.5, "in");
    well.setInclination(90.0);
    well.setBottomHoleTemperature(85.0, "C");
    well.setWellheadTemperature(25.0, "C");
    well.setWellheadPressure(50.0, "bara");
    double[] rates = {0.75e6, 2.25e6, 3.25e6};
    double[] reference = {81.85, 164.92, 227.46};
    for (WellSystem.VLPSolverMode mode : new WellSystem.VLPSolverMode[] {WellSystem.VLPSolverMode.SIMPLIFIED,
        WellSystem.VLPSolverMode.DRIFT_FLUX}) {
      well.setVLPSolverMode(mode);
      well.setTubingRoughness(2.5e-5);
      double[] bhp = well.generateVLPCurve(rates)[1];
      for (int i = 0; i < rates.length; i++) {
        assertEquals(reference[i], bhp[i], 0.01 * reference[i], mode.name());
      }
      well.run();
      assertTrue(well.isOperatingPointConverged());
      assertEquals(2.464, well.getOperatingFlowRate("MSm3/day"), 0.02);
      well.setTubingRoughness(1.0e-4);
      assertTrue(well.generateVLPCurve(rates)[1][2] > bhp[2]);
    }
  }

  /** A returned BHP must reproduce the specified pressure, even past the old fixed-point oscillation. */
  @Test
  void tubingInverseClosesOnFreshForwardRuns() {
    TubingPerformance tubing = gasTubing(250.0, 1e6);
    tubing.run();
    double original = tubing.getWellheadPressure("bara");
    double[] rates = {0.75e6, 2.25e6, 3.25e6};
    double[][] curve = tubing.generateVLPCurve(rates, "Sm3/day", "bara", 50.0);
    for (int i = 0; i < rates.length; i++) {
      TubingPerformance replay = gasTubing(curve[1][i], rates[i]);
      replay.run();
      assertEquals(50.0, replay.getWellheadPressure("bara"), 0.01);
    }
    assertEquals(original, tubing.getWellheadPressure("bara"), 0.0);
  }

  /** A clipped wellhead pressure and an unbracketed target are not solutions. */
  @Test
  void tubingInverseRejectsFloorAndUnreachableTarget() {
    TubingPerformance tubing = gasTubing(250.0, 1e6);
    for (double target : new double[] {1.0, 999.0}) {
      double[][] curve = tubing.generateVLPCurve(new double[] {2.25}, "MSm3/day", "bara", target);
      assertTrue(Double.isNaN(curve[1][0]));
    }
  }

  /** A single dense phase should not create a fictitious gas-liquid interface or a zero gas Reynolds number. */
  @Test
  void denseGasRemainsAboveThePressureFloor() {
    for (TubingPerformance.PressureDropCorrelation mode : TubingPerformance.PressureDropCorrelation.values()) {
      TubingPerformance tubing = gasTubing(600.0, 0.25e6);
      tubing.setPressureDropCorrelation(mode);
      tubing.run();
      double pressure = tubing.getWellheadPressure("bara");
      assertTrue(pressure > 450.0 && pressure < 600.0, mode.name());
    }
  }

  /** Converting a mass rate must preserve the trial composition and the Ramey relaxation length. */
  @Test
  void inverseUsesTrialMassRateForHeatTransfer() {
    TubingPerformance tubing = gasTubing(250.0, 1e6);
    tubing.setTemperatureModel(TubingPerformance.TemperatureModel.RAMEY);
    double mass = gasInlet(180.0, 2.25e6).getFlowRate("kg/sec");
    double pressure = tubing.generateVLPCurve(new double[] {mass}, "kg/sec", "bara", 50.0)[1][0];
    double standard = tubing.generateVLPCurve(new double[] {2.25}, "MSm3/day", "bara", 50.0)[1][0];
    assertEquals(standard, pressure, 0.01);
    TubingPerformance replay = gasTubing(pressure, 2.25e6);
    replay.setTemperatureModel(TubingPerformance.TemperatureModel.RAMEY);
    replay.run();
    assertEquals(50.0, replay.getWellheadPressure("bara"), 0.01);
  }
}

package neqsim.process.equipment.pipeline.twophasepipe;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.TransientPipe.BoundaryCondition;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Integration tests for TransientPipe.
 */
class TransientPipeTest {
  private static final Logger logger = LogManager.getLogger(TransientPipeTest.class);

  @Test
  void noSlipInitializationConservesBothInletPhaseRates() {
    for (double rate : new double[] {1.0, 5.0, 20.0}) {
      TransientPipe pipe = horizontalCondensate(rate);
      pipe.runTransient(0.0, java.util.UUID.randomUUID());
      PipeSection first = pipe.getSections()[0];
      SystemInterface flashed = pipe.getInletStream().getFluid();
      double area = Math.PI * 0.20 * 0.20 / 4.0;
      double gasRate = flashed.getPhase("gas").getFlowRate("kg/sec");
      double liquidRate = flashed.getPhase("oil").getFlowRate("kg/sec");
      assertEquals(rate, gasRate + liquidRate, 1e-8);
      assertEquals(liquidRate, area * first.getLiquidHoldup() * first.getLiquidVelocity() * first.getLiquidDensity(),
          1e-8);
      assertEquals(gasRate, area * first.getGasHoldup() * first.getGasVelocity() * first.getGasDensity(), 1e-8);
      assertEquals(first.getGasVelocity(), first.getLiquidVelocity(), 1e-8);
      assertEquals(0.064, first.getLiquidHoldup(), 0.002);
      assertEquals(flashed.getInterphaseProperties().getSurfaceTension(0, 1), first.getSurfaceTension(), 1e-12);
    }
  }

  private TransientPipe horizontalCondensate(double rate) {
    SystemInterface fluid = new SystemSrkEos(300.0, 50.0);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("n-pentane", 0.2);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(rate, "kg/sec");
    feed.run();
    TransientPipe pipe = new TransientPipe("pipe", feed);
    pipe.setLength(1000.0);
    pipe.setDiameter(0.20);
    pipe.setRoughness(5e-5);
    pipe.setNumberOfSections(50);
    return pipe;
  }

  @Test
  void horizontalCondensateRemainsForwardFlowingAtTwoCourantNumbers() {
    for (double cfl : new double[] {0.5, 0.1}) {
      TransientPipe pipe = horizontalCondensate(5.0);
      pipe.setCflNumber(cfl);
      pipe.runTransient(0.0, java.util.UUID.randomUUID());
      double outlet = pipe.getPressureProfile()[49];
      pipe.runTransient(10.0, java.util.UUID.randomUUID());
      double[] pressure = pipe.getPressureProfile();
      double[] velocity = pipe.getGasVelocityProfile();
      assertEquals(outlet, pressure[49], 1.0);
      assertTrue(pressure[0] > outlet);
      for (int i = 0; i < pressure.length; i++) {
        assertTrue(velocity[i] > 0.0 && velocity[i] < 5.0, "gas velocity at " + i);
        assertEquals(50.0e5, pressure[i], 0.5e5, "pressure at " + i);
      }
      // At 10 s liquid collects in the first cells, because the pipe starts without slip and the steady level is
      // higher.
      // That gives one pressure maximum at the front. Alternating cell pressures would give many.
      int reversals = 0;
      for (int i = 2; i < pressure.length; i++) {
        if ((pressure[i] - pressure[i - 1]) * (pressure[i - 1] - pressure[i - 2]) < 0.0) {
          reversals++;
        }
        if (i > 5) {
          assertTrue(pressure[i] < pressure[i - 1], "pressure reversal downstream of the front at " + i);
        }
      }
      assertTrue(reversals <= 1, "pressure gradient changes sign " + reversals + " times");
    }
  }

  @Test
  void testTransientPipeCreation() {
    TransientPipe pipe = new TransientPipe("TestPipe");
    assertEquals("TestPipe", pipe.getName());
  }

  @Test
  void testGeometrySetup() {
    TransientPipe pipe = new TransientPipe("TestPipe");
    pipe.setLength(1000);
    pipe.setDiameter(0.3);
    pipe.setRoughness(0.0001);
    pipe.setNumberOfSections(50);

    assertEquals(1000, pipe.getLength());
    assertEquals(0.3, pipe.getDiameter());
  }

  @Test
  void testElevationProfile() {
    TransientPipe pipe = new TransientPipe("TestPipe");
    pipe.setLength(1000);
    pipe.setDiameter(0.3);
    pipe.setNumberOfSections(10);

    double[] elevations = {0, 0, -5, -10, -10, -5, 0, 0, 5, 10};
    pipe.setElevationProfile(elevations);

    pipe.initializePipe();

    PipeSection[] sections = pipe.getSections();
    assertNotNull(sections);
    assertEquals(10, sections.length);

    // Check elevations are set
    for (int i = 0; i < 10; i++) {
      assertEquals(elevations[i], sections[i].getElevation(), 1e-6);
    }
  }

  @Test
  void testInclinationProfile() {
    TransientPipe pipe = new TransientPipe("TestPipe");
    pipe.setLength(1000);
    pipe.setDiameter(0.3);
    pipe.setNumberOfSections(5);

    double[] inclinations = {0, Math.toRadians(10), Math.toRadians(-5), 0, Math.toRadians(15)};
    pipe.setInclinationProfile(inclinations);

    pipe.initializePipe();

    PipeSection[] sections = pipe.getSections();
    for (int i = 0; i < 5; i++) {
      assertEquals(inclinations[i], sections[i].getInclination(), 1e-6);
    }
  }

  @Test
  void testBoundaryConditions() {
    TransientPipe pipe = new TransientPipe("TestPipe");

    pipe.setInletBoundaryCondition(BoundaryCondition.CONSTANT_FLOW);
    pipe.setOutletBoundaryCondition(BoundaryCondition.CONSTANT_PRESSURE);

    // Use TransientPipe's own methods for boundary pressures
    pipe.setInletPressure(50.0); // bara
    pipe.setOutletPressure(30.0); // bara
    pipe.setInletMassFlow(10.0);

    // No exceptions should be thrown
  }

  @Test
  void testExplicitOutletPressureSurvivesInitialization() {
    SystemInterface fluid = new SystemSrkEos(300.0, 80.0);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("n-pentane", 0.2);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);

    Stream inlet = new Stream("explicit outlet inlet", fluid);
    inlet.setFlowRate(5.0, "kg/sec");
    inlet.run();

    TransientPipe pipe = new TransientPipe("explicit outlet pipe", inlet);
    pipe.setLength(200.0);
    pipe.setDiameter(0.15);
    pipe.setNumberOfSections(10);
    pipe.setOutletBoundaryCondition(BoundaryCondition.CONSTANT_PRESSURE);

    double specifiedOutletPressure = 42.0;
    pipe.setOutletPressure(specifiedOutletPressure);
    pipe.runTransient(0.0, java.util.UUID.randomUUID());

    double[] pressureProfile = pipe.getPressureProfile();
    assertNotNull(pressureProfile);
    double initializedOutletPressure = pressureProfile[pressureProfile.length - 1] / 1.0e5;
    assertEquals(specifiedOutletPressure, initializedOutletPressure, 1.0e-9,
        "Initialization must preserve an explicitly specified outlet pressure");
  }

  @Test
  void testRunTransientIncrementalStepping() {
    // Create two-phase fluid
    SystemInterface fluid = new SystemSrkEos(300, 50);
    fluid.addComponent("methane", 0.7);
    fluid.addComponent("n-pentane", 0.3);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);

    Stream inlet = new Stream("inlet", fluid);
    inlet.setFlowRate(5, "kg/sec");
    inlet.run();

    TransientPipe pipe = new TransientPipe("TestPipe", inlet);
    pipe.setLength(200);
    pipe.setDiameter(0.15);
    pipe.setNumberOfSections(10);
    pipe.setMaxSimulationTime(100);

    // Run initial step - should initialize and advance
    java.util.UUID id = java.util.UUID.randomUUID();
    pipe.runTransient(1.0, id);

    // Verify pipe was initialized and advanced
    assertTrue(pipe.getSimulationTime() >= 1.0, "Simulation time should be at least 1.0 second");
    assertTrue(pipe.getTotalTimeSteps() > 0, "Should have taken at least one time step");

    double[] pressures1 = pipe.getPressureProfile();
    assertNotNull(pressures1, "Pressure profile should not be null");
    assertEquals(10, pressures1.length, "Should have 10 sections");

    // Store state for comparison
    double simTime1 = pipe.getSimulationTime();
    int steps1 = pipe.getTotalTimeSteps();

    // Run another transient step
    pipe.runTransient(2.0, java.util.UUID.randomUUID());

    // Verify simulation advanced further (use tolerance for floating-point comparison)
    double expectedMinTime = simTime1 + 2.0 - 1e-9; // Allow small floating-point error
    assertTrue(pipe.getSimulationTime() >= expectedMinTime,
        "Simulation time should have advanced by at least 2.0 seconds");
    assertTrue(pipe.getTotalTimeSteps() > steps1, "Should have taken more time steps");
  }

  @Test
  void testRunTransientWithChangingInletConditions() {
    // Create initial fluid
    SystemInterface fluid = new SystemSrkEos(300, 50);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("n-pentane", 0.2);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);

    Stream inlet = new Stream("inlet", fluid);
    inlet.setFlowRate(5, "kg/sec");
    inlet.run();

    TransientPipe pipe = new TransientPipe("TestPipe", inlet);
    pipe.setLength(100);
    pipe.setDiameter(0.1);
    pipe.setNumberOfSections(10);

    // Run first transient step
    pipe.runTransient(1.0, java.util.UUID.randomUUID());
    double simTime1 = pipe.getSimulationTime();

    // Change inlet flow rate (simulating process upset)
    inlet.setFlowRate(10, "kg/sec"); // Double the flow
    inlet.run();

    // Run another transient step with new conditions
    pipe.runTransient(1.0, java.util.UUID.randomUUID());
    double simTime2 = pipe.getSimulationTime();

    // Verify simulation continued advancing
    assertTrue(simTime2 > simTime1, "Simulation time should advance after changing inlet conditions");

    // Verify that runTransient can be called multiple times without errors
    assertDoesNotThrow(() -> pipe.runTransient(0.5, java.util.UUID.randomUUID()),
        "Should be able to run additional transient steps");
  }

  @Test
  void testRunTransientMultipleSmallSteps() {
    // Create fluid with composition that ensures two-phase flow
    SystemInterface fluid = new SystemSrkEos(300, 50);
    fluid.addComponent("methane", 0.7);
    fluid.addComponent("n-pentane", 0.3); // Heavier hydrocarbon for reliable two-phase
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);

    Stream inlet = new Stream("inlet", fluid);
    inlet.setFlowRate(5, "kg/sec");
    inlet.run();

    TransientPipe pipe = new TransientPipe("TestPipe", inlet);
    pipe.setLength(100);
    pipe.setDiameter(0.15);
    pipe.setNumberOfSections(10);

    // Run multiple small steps (simulating ProcessSystem.runTransient loop)
    int numSteps = 5;
    for (int i = 0; i < numSteps; i++) {
      pipe.runTransient(0.5, java.util.UUID.randomUUID());
    }

    // Verify simulation advanced (time should be positive and steps taken)
    assertTrue(pipe.getSimulationTime() > 0, "Simulation time should be positive");
    assertTrue(pipe.getTotalTimeSteps() > 0, "Should have taken time steps");

    // Verify profiles are available
    double[] holdups = pipe.getLiquidHoldupProfile();
    assertNotNull(holdups, "Holdup profile should not be null");
    assertEquals(10, holdups.length, "Should have 10 sections");
  }

  @Test
  @Tag("slow")
  void testRunTransientWithProcessSystem() {
    // Create fluid
    SystemInterface fluid = new SystemSrkEos(300, 50);
    fluid.addComponent("methane", 0.7);
    fluid.addComponent("n-pentane", 0.3);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);

    Stream inlet = new Stream("inlet", fluid);
    inlet.setFlowRate(5, "kg/sec");

    TransientPipe pipe = new TransientPipe("Pipeline", inlet);
    pipe.setLength(200);
    pipe.setDiameter(0.15);
    pipe.setNumberOfSections(10);
    pipe.setMaxSimulationTime(100);

    // Build process system
    neqsim.process.processmodel.ProcessSystem process = new neqsim.process.processmodel.ProcessSystem();
    process.add(inlet);
    process.add(pipe);

    // Run the initial simulation and verify all cells, including the interior.
    process.run();
    assertNotNull(pipe.getOutletStream(), "Outlet stream should be created after run()");
    assertTrue(pipe.getSimulationTime() >= 100.0, "Initial simulation should reach its requested duration");
    assertFinitePositivePressures(pipe);

    // Continue the transient through the ProcessSystem integration.
    double initialTime = pipe.getSimulationTime();
    for (int i = 0; i < 3; i++) {
      process.runTransient(1.0, java.util.UUID.randomUUID());
      assertFinitePositivePressures(pipe);
    }
    assertEquals(initialTime + 3.0, pipe.getSimulationTime(), 1.0e-9);

    // Verify process continued running without errors
    double outletPressure2 = pipe.getOutletStream().getPressure();
    assertTrue(outletPressure2 > 0, "Outlet pressure should be positive: " + outletPressure2);

    // Verify time tracking
    assertTrue(process.getTime() > 0, "Process time should have advanced");
  }

  /**
   * Check every section for a physically valid absolute pressure.
   *
   * @param pipe pipe whose current pressure profile is checked
   */
  private static void assertFinitePositivePressures(TransientPipe pipe) {
    double[] pressures = pipe.getPressureProfile();
    for (int section = 0; section < pressures.length; section++) {
      double pressure = pressures[section];
      assertTrue(Double.isFinite(pressure) && pressure > 0.0,
          "Section " + section + " pressure at " + pipe.getSimulationTime() + " s: " + pressure + " Pa");
    }
  }

  /**
   * Example: Transient simulation with constant upstream pressure, transient pipe, and outlet valve control.
   *
   * <p>
   * This example demonstrates a realistic scenario where:
   * <ul>
   * <li>Upstream: Constant pressure source (e.g., separator or reservoir)</li>
   * <li>TransientPipe: Multiphase drift-flux model pipeline</li>
   * <li>Outlet boundary: Variable pressure to simulate valve opening/closing effects</li>
   * </ul>
   *
   * <p>
   * The outlet valve effect is simulated by changing the outlet boundary pressure:
   * <ul>
   * <li>Valve fully open: Low back-pressure (30 bar) → Higher flow, lower pressure drop</li>
   * <li>Valve partially closed: Higher back-pressure (38 bar) → Lower flow, higher pressure</li>
   * </ul>
   */
  @Test
  void testTransientPipeWithValveControl() {
    // ========== Setup: Constant Pressure Source ==========
    // Create a two-phase gas-condensate fluid at 50 bara
    SystemInterface fluid = new SystemSrkEos(300, 50); // 300 K, 50 bar
    fluid.addComponent("methane", 0.80);
    fluid.addComponent("ethane", 0.10);
    fluid.addComponent("propane", 0.05);
    fluid.addComponent("n-pentane", 0.05);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);

    // Constant pressure source stream (simulates separator or reservoir)
    Stream sourceStream = new Stream("ConstantPressureSource", fluid);
    sourceStream.setFlowRate(5.0, "kg/sec"); // Initial flow rate
    sourceStream.run();

    // ========== Inlet Valve (from source to pipe) ==========
    neqsim.process.equipment.valve.ThrottlingValve inletValve = new neqsim.process.equipment.valve.ThrottlingValve(
        "InletValve", sourceStream);
    inletValve.setOutletPressure(45.0); // Pressure drop across inlet valve to 45 bar
    inletValve.run();

    // ========== Transient Pipe ==========
    TransientPipe pipe = new TransientPipe("TransientPipeline", inletValve.getOutletStream());
    pipe.setLength(500); // 500 m pipeline
    pipe.setDiameter(0.15); // 150 mm diameter
    pipe.setRoughness(0.00005); // 50 μm roughness
    pipe.setNumberOfSections(20);
    pipe.setMaxSimulationTime(30); // Initial steady-state run

    // Set boundary conditions:
    // - Inlet: constant flow (from upstream valve)
    // - Outlet: pressure boundary (simulates outlet valve back-pressure)
    pipe.setInletBoundaryCondition(BoundaryCondition.CONSTANT_FLOW);
    pipe.setOutletBoundaryCondition(BoundaryCondition.CONSTANT_PRESSURE);

    // Initial outlet valve fully open: low back-pressure (30 bar downstream)
    double outletPressureOpen = 30.0; // bara
    pipe.setOutletPressure(outletPressureOpen);

    // ========== Build Process System ==========
    neqsim.process.processmodel.ProcessSystem process = new neqsim.process.processmodel.ProcessSystem();
    process.add(sourceStream);
    process.add(inletValve);
    process.add(pipe);

    // ========== Phase 1: Steady-State Initialization ==========
    process.run();

    // Record initial steady-state conditions
    double[] initialPressureProfile = pipe.getPressureProfile().clone();
    double initialInletP = initialPressureProfile[0] / 1e5;
    double initialOutletP = initialPressureProfile[initialPressureProfile.length - 1] / 1e5;
    double initialDP = initialInletP - initialOutletP;

    logger.info("=== Phase 1: Steady State (Outlet valve 100% open) ===");
    logger.info("Outlet back-pressure setpoint: 30 bar");
    logger.info("Pipe inlet pressure: " + String.format("%.2f", initialInletP) + " bara");
    logger.info("Pipe outlet pressure: " + String.format("%.2f", initialOutletP) + " bara");
    logger.info("Pressure drop across pipe: " + String.format("%.2f", initialDP) + " bar");

    assertTrue(initialInletP > initialOutletP, "Inlet pressure should be higher than outlet");

    // ========== Phase 2: Transient - Simulate Partially Closed Outlet Valve ==========
    // Partially closed valve creates more resistance → higher back-pressure
    double outletPressureClosed = 38.0; // bara (38 bar - higher back-pressure)
    logger.info("\n=== Phase 2: Transient - Outlet Valve Closing to 30% ===");
    logger.info("Increasing outlet back-pressure to 38 bar (simulates valve restriction)");

    pipe.setOutletPressure(outletPressureClosed);

    java.util.List<Double> outletPressureHistory = new java.util.ArrayList<>();
    java.util.List<Double> inletPressureHistory = new java.util.ArrayList<>();
    java.util.List<Double> dpHistory = new java.util.ArrayList<>();

    for (int t = 0; t < 20; t++) {
      process.runTransient(1.0, java.util.UUID.randomUUID());

      double[] pressures = pipe.getPressureProfile();
      double inletP = pressures[0] / 1e5;
      double outletP = pressures[pressures.length - 1] / 1e5;
      double dp = inletP - outletP;

      inletPressureHistory.add(inletP);
      outletPressureHistory.add(outletP);
      dpHistory.add(dp);

      if (t % 5 == 0) {
        logger.info("t=" + t + "s: Inlet P=" + String.format("%.2f", inletP) + " bara, " + "Outlet P="
            + String.format("%.2f", outletP) + " bara, " + "ΔP=" + String.format("%.2f", dp) + " bar");
      }
    }

    double pressureAfterClosing = outletPressureHistory.get(outletPressureHistory.size() - 1);
    double dpAfterClosing = dpHistory.get(dpHistory.size() - 1);

    logger.info("\nAfter valve closing:");
    System.out.println("  Outlet pressure: " + String.format("%.2f", pressureAfterClosing) + " bara");
    logger.info("  Pressure drop: " + String.format("%.2f", dpAfterClosing) + " bar");

    // Verify: outlet pressure is at the new higher setpoint (38 bar)
    assertTrue(pressureAfterClosing > 35.0, "Outlet pressure should approach new setpoint (38 bar)");

    // Note: When outlet valve closes, it restricts flow. With constant inlet flow,
    // the outlet pressure boundary forces a new equilibrium state.
    // The pressure drop may increase or decrease depending on the model response.

    // ========== Phase 3: Transient - Reopen Outlet Valve ==========
    logger.info("\n=== Phase 3: Transient - Outlet Valve Opening to 100% ===");
    logger.info("Returning outlet back-pressure to 30 bar");

    pipe.setOutletPressure(outletPressureOpen); // Back to 30 bar

    for (int t = 20; t < 40; t++) {
      process.runTransient(1.0, java.util.UUID.randomUUID());

      double[] pressures = pipe.getPressureProfile();
      double inletP = pressures[0] / 1e5;
      double outletP = pressures[pressures.length - 1] / 1e5;
      double dp = inletP - outletP;

      inletPressureHistory.add(inletP);
      outletPressureHistory.add(outletP);
      dpHistory.add(dp);

      if (t % 5 == 0) {
        logger.info("t=" + t + "s: Inlet P=" + String.format("%.2f", inletP) + " bara, " + "Outlet P="
            + String.format("%.2f", outletP) + " bara, " + "ΔP=" + String.format("%.2f", dp) + " bar");
      }
    }

    double finalOutletP = outletPressureHistory.get(outletPressureHistory.size() - 1);
    double finalDP = dpHistory.get(dpHistory.size() - 1);

    logger.info("\n=== Final Conditions ===");
    logger.info("  Outlet pressure: " + String.format("%.2f", finalOutletP) + " bara");
    logger.info("  Pressure drop: " + String.format("%.2f", finalDP) + " bar");

    // Verify: outlet pressure returned to lower value when valve reopens
    assertTrue(finalOutletP < pressureAfterClosing, "Outlet pressure should decrease when valve reopens");

    // ========== Summary ==========
    logger.info("\n=== Summary ===");
    logger.info("Initial state (valve open):     Outlet P = " + String.format("%.1f", initialOutletP) + " bar, ΔP = "
        + String.format("%.1f", initialDP) + " bar");
    logger.info("After valve closed (30%):       Outlet P = " + String.format("%.1f", pressureAfterClosing)
        + " bar, ΔP = " + String.format("%.1f", dpAfterClosing) + " bar");
    System.out.println("After valve reopened (100%):    Outlet P = " + String.format("%.1f", finalOutletP)
        + " bar, ΔP = " + String.format("%.1f", finalDP) + " bar");

    // Final verification
    assertTrue(process.getTime() > 0, "Process time should have advanced");
    assertTrue(pipe.getSimulationTime() > 0, "Pipe simulation should have advanced");
    assertEquals(40, outletPressureHistory.size(), "Should have 40 pressure readings");
  }

}

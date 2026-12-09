package neqsim.process.util.optimizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Collections;
import java.util.Locale;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Unit tests for FlowRateOptimizer and LiftCurveGenerator.
 *
 * <p>
 * Note: The FlowRateOptimizer now only supports PROCESS_SYSTEM and PROCESS_MODEL modes. Pipelines and compressors can
 * be optimized as part of a ProcessSystem.
 * </p>
 *
 * @author ESOL
 */
public class FlowRateOptimizerTest {
  private static final Logger logger = LogManager.getLogger(FlowRateOptimizerTest.class);

  private SystemInterface testFluid;
  private Stream inletStream;
  private AdiabaticPipe pipeline;
  private ProcessSystem processSystem;

  @BeforeEach
  public void setUp() {
    // Create a simple gas system
    testFluid = new SystemSrkEos(288.15, 100.0); // 15°C, 100 bara
    testFluid.addComponent("methane", 0.9);
    testFluid.addComponent("ethane", 0.07);
    testFluid.addComponent("propane", 0.03);
    testFluid.setMixingRule("classic");
    testFluid.setTotalFlowRate(10000.0, "kg/hr");
    testFluid.init(0);
    testFluid.init(3);

    // Create inlet stream
    inletStream = new Stream("inlet", testFluid);
    inletStream.run();

    // Create pipeline
    pipeline = new AdiabaticPipe("testPipeline", inletStream);
    pipeline.setLength(50000.0); // 50 km
    pipeline.setDiameter(0.3); // 12 inch
    pipeline.setPipeWallRoughness(5e-6);

    // Create process system
    processSystem = new ProcessSystem();
    processSystem.add(inletStream);
    processSystem.add(pipeline);
  }

  // ============ Process System Optimization Tests ============

  @Test
  public void testProcessSystemPipelineOptimization() {
    // Run the pipeline first to establish baseline
    processSystem.run();

    double inletPressure = inletStream.getPressure("bara");
    double outletPressure = pipeline.getOutletPressure("bara");

    logger.info("Baseline: P_in=" + inletPressure + " bara, P_out=" + outletPressure + " bara, Flow="
        + testFluid.getFlowRate("kg/hr") + " kg/hr");

    // Create optimizer using ProcessSystem mode for pipeline
    FlowRateOptimizer optimizer = new FlowRateOptimizer(processSystem, "inlet", "testPipeline");
    optimizer.setMaxIterations(50);
    optimizer.setTolerance(1e-4);
    optimizer.setMinFlowRate(1000.0); // Avoid very low flows
    optimizer.setMaxFlowRate(50000.0); // Reasonable max for this pipeline

    // Find flow rate for a moderate pressure drop target
    // Use a target that's reasonably close to current operation to avoid extreme conditions
    double targetOutlet = (inletPressure + outletPressure) / 2.0; // Middle point
    FlowRateOptimizationResult result = optimizer.findFlowRate(inletPressure, targetOutlet, "bara");

    logger.info("Optimization result: " + result);

    if (!result.isFeasible()) {
      logger.info("Infeasibility reason: " + result.getInfeasibilityReason());
    }

    assertTrue(result.isFeasible(), "Should find a feasible solution. Reason: " + result.getInfeasibilityReason());
    assertTrue(result.getFlowRate() > 0, "Flow rate should be positive");
    assertEquals(targetOutlet, result.getOutletPressure(), targetOutlet * 0.01,
        "Outlet pressure should match target within 1%");
  }

  @Test
  public void testProcessSystemFindInletPressure() {
    // Run the pipeline first
    processSystem.run();

    // Create optimizer using ProcessSystem mode
    FlowRateOptimizer optimizer = new FlowRateOptimizer(processSystem, "inlet", "testPipeline");

    // Find required inlet pressure for given flow and outlet pressure
    double flowRate = 10000.0; // kg/hr
    double targetOutlet = 80.0; // bara

    FlowRateOptimizationResult result = optimizer.findInletPressure(flowRate, "kg/hr", targetOutlet, "bara");

    logger.info("Find inlet pressure result: " + result);

    assertTrue(result.isFeasible(), "Should find feasible solution");
    assertTrue(result.getInletPressure() > targetOutlet, "Inlet pressure should be greater than outlet");
    // Relax tolerance - the optimizer converges to within a few percent
    assertEquals(targetOutlet, result.getOutletPressure(), 1.0, "Outlet should match target within tolerance");
  }

  @Test
  public void testLiftCurveTableGeneration() {
    // Run the pipeline first
    processSystem.run();

    // Create generator using the process system
    LiftCurveGenerator generator = new LiftCurveGenerator(processSystem, "inlet", "testPipeline");
    generator.setTableName("TestVLP");

    // Define operating envelope
    double[] flowRates = {5000, 10000, 15000, 20000}; // kg/hr
    double[] thpValues = {60, 70, 80}; // bara (outlet pressures)

    // Generate table
    LiftCurveTable table = generator.generateTable(flowRates, thpValues, "bara", "kg/hr");

    logger.info("\nGenerated lift curve table:");
    logger.info(table.toEclipseFormat());
    logger.info("\nTable statistics: " + table);

    assertNotNull(table);
    assertEquals(4, table.getFlowRates().length);
    assertEquals(3, table.getThpValues().length);
    assertTrue(table.countFeasiblePoints() > 0, "Should have at least some feasible points");
  }

  @Test
  public void testLiftCurveTableEclipseFormat() {
    // Create a simple table manually
    double[] flowRates = {1, 10, 20, 30};
    double[] thpValues = {20, 40};
    double[][] bhpValues = {{100, 120}, {110, 130}, {120, 140}, {130, Double.NaN}};

    LiftCurveTable table = new LiftCurveTable(flowRates, thpValues, bhpValues);
    table.setPressureUnit("bara");
    table.setFlowRateUnit("kg/hr");

    String eclipse = table.toEclipseFormat();
    logger.info("Eclipse format:\n" + eclipse);

    assertTrue(eclipse.contains("THP"), "Should have THP header");
    assertTrue(eclipse.contains("20"), "Should contain THP value 20");
    assertTrue(eclipse.contains("40"), "Should contain THP value 40");
    assertTrue(eclipse.contains("NaN"), "Should contain NaN for infeasible point");
  }

  @Test
  public void testLiftCurveTableCSVFormat() {
    double[] flowRates = {1000, 5000, 10000};
    double[] thpValues = {50, 60, 70};
    double[][] bhpValues = {{80, 90, 100}, {85, 95, Double.NaN}, {90, Double.NaN, Double.NaN}};

    LiftCurveTable table = new LiftCurveTable(flowRates, thpValues, bhpValues);

    String csv = table.toCSV();
    logger.info("CSV format:\n" + csv);

    assertTrue(csv.contains("FlowRate"), "Should have FlowRate header");
    assertTrue(csv.contains(","), "Should be comma-separated");
    assertEquals(4, csv.split("\n").length, "Should have 4 lines (header + 3 data rows)");
  }

  @Test
  public void testLiftCurveTableInterpolation() {
    double[] flowRates = {0, 100};
    double[] thpValues = {0, 100};
    double[][] bhpValues = {{100, 200}, {150, 250}};

    LiftCurveTable table = new LiftCurveTable(flowRates, thpValues, bhpValues);

    // Test interpolation at center point
    double interpolated = table.interpolateBHP(50, 50);

    // At (50, 50), bilinear interpolation of (100, 200, 150, 250) should give 175
    assertEquals(175.0, interpolated, 0.01, "Bilinear interpolation at center should be 175");

    // Test interpolation at corner
    assertEquals(100.0, table.interpolateBHP(0, 0), 0.01);
    assertEquals(250.0, table.interpolateBHP(100, 100), 0.01);
  }

  @Test
  public void testLiftCurveTableWithNaNInterpolation() {
    double[] flowRates = {0, 100};
    double[] thpValues = {0, 100};
    double[][] bhpValues = {{100, 200}, {150, Double.NaN}};

    LiftCurveTable table = new LiftCurveTable(flowRates, thpValues, bhpValues);

    // Interpolation near NaN corner should return NaN
    double interpolated = table.interpolateBHP(50, 50);
    assertTrue(Double.isNaN(interpolated), "Interpolation near NaN should return NaN");
  }

  @Test
  public void testProcessSystemOptimization() {
    // Run the system first
    processSystem.run();

    // Create optimizer for process system
    FlowRateOptimizer optimizer = new FlowRateOptimizer(processSystem, "inlet", "testPipeline");

    // Find flow rate
    FlowRateOptimizationResult result = optimizer.findFlowRate(100.0, 85.0, "bara");

    logger.info("ProcessSystem optimization result: " + result);

    // Should work similarly to pipeline mode
    assertNotNull(result.getStatus());
    if (result.isFeasible()) {
      assertTrue(result.getFlowRate() > 0);
    }
  }

  @Test
  public void testFlowRateOptimizationResultToString() {
    FlowRateOptimizationResult result = FlowRateOptimizationResult.success(10000.0, "kg/hr", 100.0, 80.0, "bara");
    result.setIterationCount(15);
    result.setComputationTimeMs(250);

    String str = result.toString();
    logger.info("Result toString:\n" + str);

    assertTrue(str.contains("OPTIMAL"));
    assertTrue(str.contains("10000"));
    assertTrue(str.contains("kg/hr"));
  }

  @Test
  public void testInfeasibleConstraintResult() {
    FlowRateOptimizationResult.ConstraintViolation violation = new FlowRateOptimizationResult.ConstraintViolation(
        "velocity", "pipeline", 25.0, 20.0, "m/s", true);

    java.util.List<FlowRateOptimizationResult.ConstraintViolation> violations = new java.util.ArrayList<FlowRateOptimizationResult.ConstraintViolation>();
    violations.add(violation);

    FlowRateOptimizationResult result = FlowRateOptimizationResult.infeasibleConstraint("Velocity limit exceeded",
        violations);

    assertFalse(result.isFeasible());
    assertEquals(FlowRateOptimizationResult.Status.INFEASIBLE_CONSTRAINT, result.getStatus());
    assertTrue(result.hasHardViolations());
    assertEquals(1, result.getConstraintViolations().size());
  }

  @Test
  public void testLiftCurveGeneratorAutoRange() {
    // Run the pipeline first
    processSystem.run();

    // Create generator using process system
    LiftCurveGenerator generator = new LiftCurveGenerator(processSystem, "inlet", "testPipeline");

    // Generate with auto range
    LiftCurveTable table = generator.generateTableAutoRange(5, // 5 flow points
        3, // 3 THP points
        50.0, // min THP
        90.0, // max THP
        "bara", "kg/hr");

    logger.info("\nAuto-range table:");
    logger.info(table.toEclipseFormat());

    assertNotNull(table);
    assertEquals(5, table.getFlowRates().length);
    assertEquals(3, table.getThpValues().length);
    assertEquals(50.0, table.getThpValues()[0], 0.01);
    assertEquals(90.0, table.getThpValues()[2], 0.01);
  }

  @Test
  public void testLiftCurveTableJson() {
    double[] flowRates = {1000, 2000};
    double[] thpValues = {50, 60};
    double[][] bhpValues = {{80, 90}, {85, Double.NaN}};

    LiftCurveTable table = new LiftCurveTable(flowRates, thpValues, bhpValues);
    table.setTableName("TestTable");

    String json = table.toJson();
    logger.info("JSON format:\n" + json);

    assertTrue(json.contains("\"tableName\": \"TestTable\""));
    assertTrue(json.contains("\"thpValues\""));
    assertTrue(json.contains("\"flowRates\""));
    assertTrue(json.contains("\"bhpValues\""));
    assertTrue(json.contains("null"), "NaN should be represented as null in JSON");
  }

  // ============ Two-Stage Compression Process Tests ============

  /**
   * Test process lift curve generation with a two-stage compression system.
   *
   * <p>
   * This test follows the ProcessOptimizationExampleTest pattern with: HP Separator -> Gas Scrubber -> 1st Stage
   * Compressor -> Cooler -> 2nd Stage Compressor
   * </p>
   */
  @Test
  public void testProcessLiftCurveGeneration() {
    logger.info("\n=== Process Lift Curve Generation Test ===");

    // Create a typical processing train similar to ProcessOptimizationExampleTest
    ProcessSystem process = createTwoStageCompressionProcess();

    // Get stream names
    String feedName = "Feed Stream";
    String exportName = "2nd Stage Compressor";

    // Create optimizer for process system
    FlowRateOptimizer optimizer = new FlowRateOptimizer(process, feedName, exportName);
    optimizer.setAutoConfigureProcessCompressors(true);
    optimizer.setSpeedMarginAboveDesign(0.15);
    optimizer.setNumberOfChartSpeeds(5);

    // Configure compressor charts
    optimizer.configureProcessCompressorCharts();

    // Get list of compressors for verification
    java.util.List<Compressor> compressors = optimizer.getProcessCompressors();
    logger.info("Number of compressors: " + compressors.size());
    assertEquals(2, compressors.size(), "Should have 2 compressors");

    // Generate process lift curve
    double[] flowRates = {30000, 50000, 70000}; // kg/hr
    double[] inletPressures = {70, 80, 90}; // bara

    FlowRateOptimizer.ProcessLiftCurveTable liftCurve = optimizer.generateProcessLiftCurve(flowRates, "kg/hr",
        inletPressures, "bara");

    assertNotNull(liftCurve, "Lift curve table should not be null");

    // Print formatted output
    logger.info(liftCurve.toFormattedString());

    // Verify table structure
    assertEquals(3, liftCurve.getFlowRates().length, "Should have 3 flow rates");
    assertEquals(3, liftCurve.getInletPressures().length, "Should have 3 inlet pressures");

    // Check for at least some feasible points
    double[][] totalPower = liftCurve.getTotalPowerValues();
    int feasibleCount = 0;
    for (int i = 0; i < totalPower.length; i++) {
      for (int j = 0; j < totalPower[i].length; j++) {
        if (!Double.isNaN(totalPower[i][j])) {
          feasibleCount++;
        }
      }
    }
    assertTrue(feasibleCount > 0, "Should have at least some feasible points");
    logger.info("Feasible points: " + feasibleCount + " / " + (flowRates.length * inletPressures.length));

    // Test JSON output
    String json = liftCurve.toJson();
    assertNotNull(json);
    assertTrue(json.contains("totalPower"), "JSON should contain totalPower");
    System.out.println("\nJSON output preview:\n" + json.substring(0, Math.min(500, json.length())));
  }

  /**
   * Test finding process operating point with total power tracking.
   */
  @Test
  public void testProcessOperatingPointWithPower() {
    logger.info("\n=== Process Operating Point Test ===");

    ProcessSystem process = createTwoStageCompressionProcess();
    FlowRateOptimizer optimizer = new FlowRateOptimizer(process, "Feed Stream", "2nd Stage Compressor");
    optimizer.setAutoConfigureProcessCompressors(true);

    // Configure compressor charts
    optimizer.configureProcessCompressorCharts();

    // Find operating point at a specific flow
    FlowRateOptimizer.ProcessOperatingPoint point = optimizer.findProcessOperatingPoint(50000.0, "kg/hr", 80.0, "bara");

    assertNotNull(point, "Operating point should not be null");

    logger.info(point.toDetailedString());

    // Verify data
    assertTrue(point.getFlowRate() > 0, "Flow rate should be positive");
    assertTrue(point.getOutletPressure() > 0, "Outlet pressure should be positive");
    assertTrue(point.getTotalPower() > 0, "Total power should be positive");

    // Verify individual compressor data
    java.util.List<String> compressorNames = point.getCompressorNames();
    assertEquals(2, compressorNames.size(), "Should have 2 compressors");

    for (String name : compressorNames) {
      double compPower = point.getCompressorPower(name);
      assertTrue(compPower > 0, "Compressor " + name + " power should be positive: " + compPower);
      logger.info(name + " power: " + compPower + " kW");
    }

    // Verify total power is sum of individual powers
    double sumPower = 0;
    for (String name : compressorNames) {
      sumPower += point.getCompressorPower(name);
    }
    assertEquals(point.getTotalPower(), sumPower, 1.0, "Total power should equal sum of individual");
  }

  /**
   * Test finding minimum total power operating point for a process.
   */
  @Test
  public void testFindMinimumTotalPowerProcess() {
    logger.info("\n=== Find Minimum Total Power Test ===");

    ProcessSystem process = createTwoStageCompressionProcess();
    FlowRateOptimizer optimizer = new FlowRateOptimizer(process, "Feed Stream", "2nd Stage Compressor");
    optimizer.setAutoConfigureProcessCompressors(true);

    // Configure compressor charts
    optimizer.configureProcessCompressorCharts();

    // First check total power at design flow
    double designFlow = 50000.0;
    double totalPowerAtDesign = optimizer.calculateTotalCompressorPower("kW");
    logger.info("Total power at design flow: " + totalPowerAtDesign + " kW");

    // Generate performance table to see the power profile
    FlowRateOptimizer.ProcessPerformanceTable perfTable = optimizer
        .generateProcessPerformanceTable(new double[] {30000, 40000, 50000, 60000, 70000}, "kg/hr", 80.0, "bara");

    logger.info("\n" + perfTable.toFormattedString());

    // Find minimum power point
    FlowRateOptimizer.ProcessOperatingPoint minPowerPoint = perfTable.findMinimumPowerPoint();

    if (minPowerPoint != null) {
      logger.info("\nMinimum power point found:");
      logger.info("  Flow: " + minPowerPoint.getFlowRate() + " kg/hr");
      logger.info("  Total Power: " + minPowerPoint.getTotalPower() + " kW");
      logger.info("  Outlet Pressure: " + minPowerPoint.getOutletPressure() + " bara");

      // Minimum power should be less than or equal to power at any other point
      for (int i = 0; i < perfTable.getFlowRates().length; i++) {
        FlowRateOptimizer.ProcessOperatingPoint pt = perfTable.getOperatingPoint(i);
        if (pt != null && pt.isFeasible()) {
          assertTrue(minPowerPoint.getTotalPower() <= pt.getTotalPower(),
              "Minimum power should be <= power at other points");
        }
      }
    }
  }

  /**
   * Test maximum feasible flow rate finding.
   */
  @Test
  public void testFindMaximumFeasibleFlowRate() {
    logger.info("\n=== Find Maximum Feasible Flow Rate Test ===");

    ProcessSystem process = createTwoStageCompressionProcess();
    FlowRateOptimizer optimizer = new FlowRateOptimizer(process, "Feed Stream", "2nd Stage Compressor");
    optimizer.setAutoConfigureProcessCompressors(true);
    optimizer.setMinFlowRate(10000.0);
    optimizer.setMaxFlowRate(200000.0);
    optimizer.setMaxIterations(30);

    // Configure compressor charts
    optimizer.configureProcessCompressorCharts();

    // Find maximum flow with 95% utilization target
    FlowRateOptimizer.ProcessOperatingPoint maxFlowPoint = optimizer.findMaximumFeasibleFlowRate(80.0, "bara", 0.95);

    if (maxFlowPoint != null) {
      logger.info("Maximum feasible flow point:");
      logger.info("  Flow: " + maxFlowPoint.getFlowRate() + " kg/hr");
      logger.info("  Max Utilization: " + maxFlowPoint.getMaxUtilization() * 100 + "%");
      logger.info("  Total Power: " + maxFlowPoint.getTotalPower() + " kW");
      logger.info("  Feasible: " + maxFlowPoint.isFeasible());

      assertTrue(maxFlowPoint.isFeasible(), "Max flow point should be feasible");
      assertTrue(maxFlowPoint.getMaxUtilization() <= 0.95, "Utilization should be at or below target");
    } else {
      logger.info("No feasible point found within search range");
    }
  }

  /**
   * Test equipment utilization report.
   */
  @Test
  public void testEquipmentUtilizationReport() {
    logger.info("\n=== Equipment Utilization Report Test ===");

    ProcessSystem process = createTwoStageCompressionProcess();
    FlowRateOptimizer optimizer = new FlowRateOptimizer(process, "Feed Stream", "2nd Stage Compressor");
    optimizer.setAutoConfigureProcessCompressors(true);

    // Configure compressor charts
    optimizer.configureProcessCompressorCharts();

    // Run at design flow
    process.run();

    // Get utilization report
    java.util.Map<String, FlowRateOptimizer.EquipmentUtilizationData> report = optimizer
        .getEquipmentUtilizationReport();

    logger.info("Equipment Utilization Report:");
    for (java.util.Map.Entry<String, FlowRateOptimizer.EquipmentUtilizationData> entry : report.entrySet()) {
      logger.info("  " + entry.getValue());
    }

    // Verify we have data for compressors
    assertTrue(report.size() > 0, "Should have equipment data");

    // Find compressor entries
    int compressorCount = 0;
    for (FlowRateOptimizer.EquipmentUtilizationData data : report.values()) {
      if (data.getEquipmentType().equals("Compressor")) {
        compressorCount++;
        assertTrue(data.getPower() > 0, "Compressor should have positive power");
        assertTrue(data.getSpeed() > 0, "Compressor should have positive speed");
      }
    }
    assertEquals(2, compressorCount, "Should have 2 compressors in report");
  }

  /**
   * Test Eclipse VFP format output.
   */
  @Test
  public void testEclipseVFPFormatOutput() {
    logger.info("\n=== Eclipse VFP Format Output Test ===");

    ProcessSystem process = createTwoStageCompressionProcess();
    FlowRateOptimizer optimizer = new FlowRateOptimizer(process, "Feed Stream", "2nd Stage Compressor");
    optimizer.setAutoConfigureProcessCompressors(true);

    // Configure compressor charts
    optimizer.configureProcessCompressorCharts();

    // Generate lift curve
    double[] flowRates = {30000, 50000, 70000};
    double[] inletPressures = {70, 80, 90};

    FlowRateOptimizer.ProcessLiftCurveTable liftCurve = optimizer.generateProcessLiftCurve(flowRates, "kg/hr",
        inletPressures, "bara");

    assertThrows(UnsupportedOperationException.class, liftCurve::toEclipseFormat);
    String diagnostic = liftCurve.toFormattedString();
    assertTrue(diagnostic.contains("Flow"));
    assertFalse(diagnostic.contains("BHP"));
    assertFalse(diagnostic.contains("VFPPROD"));
  }

  @Test
  public void testFindMaxFlowRateAtPressureBoundaries() {
    // Create two-stage compression process
    ProcessSystem process = createTwoStageCompressionProcess();

    logger.info("\n=== Find Max Flow at Pressure Boundaries Test ===");

    // Create optimizer targeting outlet of 2nd stage compressor
    FlowRateOptimizer optimizer = new FlowRateOptimizer(process, "Feed Stream", "2nd Stage Compressor");
    optimizer.setAutoConfigureProcessCompressors(true);
    optimizer.setMaxIterations(100);
    optimizer.setMinSurgeMargin(-1.0); // Allow negative surge margins for testing
    optimizer.setMaxSpeedLimit(20000.0); // Relax speed limit
    // Set search range around design flow (50000 kg/hr)
    optimizer.setMinFlowRate(30000.0);
    optimizer.setMaxFlowRate(70000.0);

    // Configure compressor charts
    optimizer.configureProcessCompressorCharts();

    // First, test a single point at design flow
    logger.info("\nTesting single operating point at 50000 kg/hr, Pin=80 bara:");
    FlowRateOptimizer.ProcessOperatingPoint testPoint = optimizer.findProcessOperatingPoint(50000.0, "kg/hr", 80.0,
        "bara");
    if (testPoint != null) {
      logger.info("  Outlet pressure: " + testPoint.getOutletPressure() + " bara");
      logger.info("  Feasible: " + testPoint.isFeasible());
    }

    // Find max flow rate with CURRENT outlet pressure as target (176.5 is within 2% of 180)
    // Use a target of 176 bara which should be achievable
    FlowRateOptimizer.ProcessOperatingPoint result = optimizer.findMaxFlowRateAtPressureBoundaries(80.0, 176.0, "bara",
        1.0);

    // Print debug info
    logger.info("\nFindMaxFlowRateAtPressureBoundaries(Pin=80, Pout=176):");
    if (result != null) {
      logger.info("Max flow at Pin=80, Pout=176: " + result.getFlowRate() + " kg/hr");
      logger.info("Actual outlet pressure: " + result.getOutletPressure() + " bara");
      logger.info("Feasible: " + result.isFeasible());

      assertTrue(result.isFeasible(), "Operating point should be feasible");
      assertTrue(result.getFlowRate() > 0, "Flow rate should be positive");
    } else {
      logger.info("No feasible operating point found");
      // This might be expected if the algorithm can't converge
    }
  }

  @Test
  public void testGenerateProcessCapacityTable() {
    // Create two-stage compression process
    ProcessSystem process = createTwoStageCompressionProcess();

    // Create optimizer
    FlowRateOptimizer optimizer = new FlowRateOptimizer(process, "Feed Stream", "2nd Stage Compressor");
    optimizer.setAutoConfigureProcessCompressors(true);
    optimizer.setMinSurgeMargin(-1.0); // Relax surge margin for testing
    optimizer.setMinFlowRate(30000.0);
    optimizer.setMaxFlowRate(80000.0);

    // Define pressure grids - use achievable pressures based on design point
    // Design: Pin=80, Pout~176 at 50000 kg/hr
    double[] inletPressures = {70, 80, 90}; // bara
    double[] outletPressures = {140, 160, 175}; // bara - lower targets that are achievable

    // Generate capacity table (max flow for each pressure combination)
    FlowRateOptimizer.ProcessCapacityTable table = optimizer.generateProcessCapacityTable(inletPressures,
        outletPressures, "bara", 1.0);

    assertNotNull(table, "Should generate capacity table");

    // Get formatted output
    logger.info(table.toFormattedString());

    // Verify we have some feasible points (may not be all depending on chart coverage)
    int feasibleCount = table.countFeasiblePoints();
    logger.info("Feasible points: " + feasibleCount + " / " + (inletPressures.length * outletPressures.length));

    // Get JSON format
    String json = table.toJson();
    assertTrue(json.contains("flowRates"), "JSON should have flow rates");
    assertTrue(json.contains("totalPower"), "JSON should have power values");
    assertTrue(json.contains("maxUtilizationValues"), "JSON should have utilization values");
  }

  @Test
  public void testGenerateProcessCapacityTableParallel() {
    // Create two-stage compression process
    ProcessSystem process = createTwoStageCompressionProcess();

    // Create optimizer with parallel evaluation enabled
    FlowRateOptimizer optimizer = new FlowRateOptimizer(process, "Feed Stream", "2nd Stage Compressor");
    optimizer.setAutoConfigureProcessCompressors(true);
    optimizer.setMinSurgeMargin(-1.0); // Relax surge margin for testing
    optimizer.setMinFlowRate(30000.0);
    optimizer.setMaxFlowRate(80000.0);

    // Enable parallel evaluation
    optimizer.setEnableParallelEvaluation(true);
    optimizer.setParallelThreads(2); // Use 2 threads for test

    assertTrue(optimizer.isParallelEvaluationEnabled(), "Parallel should be enabled");
    assertEquals(2, optimizer.getParallelThreads(), "Should have 2 threads");

    // Define pressure grids
    double[] inletPressures = {70, 80, 90}; // bara
    double[] outletPressures = {140, 160, 175}; // bara

    // Generate capacity table in parallel
    long startTime = System.currentTimeMillis();
    FlowRateOptimizer.ProcessCapacityTable parallelTable = optimizer.generateProcessCapacityTable(inletPressures,
        outletPressures, "bara", 1.0);
    long parallelTime = System.currentTimeMillis() - startTime;

    assertNotNull(parallelTable, "Should generate capacity table in parallel");

    // Disable parallel and generate sequential for comparison
    optimizer.setEnableParallelEvaluation(false);
    startTime = System.currentTimeMillis();
    FlowRateOptimizer.ProcessCapacityTable sequentialTable = optimizer.generateProcessCapacityTable(inletPressures,
        outletPressures, "bara", 1.0);
    long sequentialTime = System.currentTimeMillis() - startTime;

    assertNotNull(sequentialTable, "Should generate capacity table sequentially");

    // Compare results - should be similar (not exact due to floating point)
    int parallelFeasible = parallelTable.countFeasiblePoints();
    int sequentialFeasible = sequentialTable.countFeasiblePoints();

    logger.info("Parallel feasible points: " + parallelFeasible);
    logger.info("Sequential feasible points: " + sequentialFeasible);
    logger.info("Parallel time: " + parallelTime + " ms");
    logger.info("Sequential time: " + sequentialTime + " ms");

    // Both should have same number of feasible points
    assertEquals(sequentialFeasible, parallelFeasible, "Parallel and sequential should have same feasible count");

    // Print formatted output
    logger.info("\nParallel capacity table:");
    logger.info(parallelTable.toFormattedString());
  }

  @Test
  public void testProcessCapacityTableEclipseFormat() {
    // Create two-stage compression process
    ProcessSystem process = createTwoStageCompressionProcess();

    // Create optimizer
    FlowRateOptimizer optimizer = new FlowRateOptimizer(process, "Feed Stream", "2nd Stage Compressor");
    optimizer.setAutoConfigureProcessCompressors(true);
    optimizer.setMinSurgeMargin(-1.0);
    optimizer.setMinFlowRate(30000.0);
    optimizer.setMaxFlowRate(80000.0);

    // Define pressure grids - use achievable pressures
    double[] inletPressures = {75, 85}; // bara
    double[] outletPressures = {150, 170}; // bara

    // Generate capacity table
    FlowRateOptimizer.ProcessCapacityTable table = optimizer.generateProcessCapacityTable(inletPressures,
        outletPressures, "bara", 1.0);

    assertThrows(UnsupportedOperationException.class, table::toEclipseFormat);
    assertTrue(table.toCsv().contains("InletPressure_bara"));
    assertFalse(table.toFormattedString().contains("VFPPROD"));
  }

  @Test
  public void testGenerateCapacityCurve() {
    // Create two-stage compression process
    ProcessSystem process = createTwoStageCompressionProcess();

    // Create optimizer
    FlowRateOptimizer optimizer = new FlowRateOptimizer(process, "Feed Stream", "2nd Stage Compressor");
    optimizer.setAutoConfigureProcessCompressors(true);
    optimizer.setMinSurgeMargin(-1.0);
    optimizer.setMinFlowRate(30000.0);
    optimizer.setMaxFlowRate(80000.0);

    // Generate capacity curve at fixed inlet pressure = 80 bara
    // Use achievable outlet pressures
    double[] outletPressures = {140, 155, 170};

    FlowRateOptimizer.ProcessOperatingPoint[] curve = optimizer.generateCapacityCurve(80.0, outletPressures, "bara",
        1.0, "kg/hr");

    assertEquals(3, curve.length, "Should have 3 points");

    // Print results
    logger.info("\nCapacity Curve at Pin=80 bara:");
    for (int i = 0; i < outletPressures.length; i++) {
      if (curve[i] != null && curve[i].isFeasible()) {
        logger.printf(org.apache.logging.log4j.Level.INFO, "Pout=%.0f: Max Flow=%.0f kg/hr, Power=%.0f kW\n",
            outletPressures[i], curve[i].getFlowRate(), curve[i].getTotalPower());
      } else {
        logger.printf(org.apache.logging.log4j.Level.INFO, "Pout=%.0f: Infeasible\n", outletPressures[i]);
      }
    }
  }

  // ============ Helper Methods ============

  /**
   * Creates a two-stage compression process similar to ProcessOptimizationExampleTest.
   *
   * @return configured ProcessSystem
   */
  private ProcessSystem createTwoStageCompressionProcess() {
    // Create feed fluid - typical North Sea well stream
    SystemInterface feedFluid = new SystemSrkEos(273.15 + 60.0, 80.0);
    feedFluid.addComponent("nitrogen", 0.5);
    feedFluid.addComponent("CO2", 2.0);
    feedFluid.addComponent("methane", 75.0);
    feedFluid.addComponent("ethane", 7.0);
    feedFluid.addComponent("propane", 4.0);
    feedFluid.addComponent("i-butane", 1.5);
    feedFluid.addComponent("n-butane", 2.0);
    feedFluid.addComponent("i-pentane", 1.0);
    feedFluid.addComponent("n-pentane", 1.0);
    feedFluid.addComponent("n-hexane", 2.0);
    feedFluid.addComponent("n-heptane", 2.0);
    feedFluid.addComponent("n-octane", 2.0);
    feedFluid.setMixingRule("classic");
    feedFluid.setMultiPhaseCheck(true);

    ProcessSystem process = new ProcessSystem();

    // Feed stream
    Stream feedStream = new Stream("Feed Stream", feedFluid);
    feedStream.setFlowRate(50000.0, "kg/hr");
    feedStream.setTemperature(60.0, "C");
    feedStream.setPressure(80.0, "bara");
    process.add(feedStream);

    // First Stage Compressor
    Compressor firstStageCompressor = new Compressor("1st Stage Compressor", feedStream);
    firstStageCompressor.setOutletPressure(120.0, "bara");
    firstStageCompressor.setPolytropicEfficiency(0.78);
    firstStageCompressor.setUsePolytropicCalc(true);
    process.add(firstStageCompressor);

    // Interstage Cooler
    neqsim.process.equipment.heatexchanger.Cooler interStageCooler = new neqsim.process.equipment.heatexchanger.Cooler(
        "Interstage Cooler", firstStageCompressor.getOutletStream());
    interStageCooler.setOutletTemperature(273.15 + 40.0);
    process.add(interStageCooler);

    // Second Stage Compressor
    Compressor secondStageCompressor = new Compressor("2nd Stage Compressor", interStageCooler.getOutletStream());
    secondStageCompressor.setOutletPressure(180.0, "bara");
    secondStageCompressor.setPolytropicEfficiency(0.76);
    secondStageCompressor.setUsePolytropicCalc(true);
    process.add(secondStageCompressor);

    // Run initial simulation
    process.run();

    return process;
  }

  // ============ Professional Lift Curve Generation Tests ============

  /** Existing maps can be reused after a sweep has left the process at an invalid trial. */
  @Test
  public void chartSetupDoesNotRerunRejectedTrialWhenMapsAlreadyExist() {
    ProcessSystem process = createTwoStageCompressionProcess();
    FlowRateOptimizer optimizer = new FlowRateOptimizer(process, "Feed Stream", "2nd Stage Compressor");
    optimizer.configureProcessCompressorCharts();
    Stream feed = (Stream) process.getUnit("Feed Stream");
    feed.setFlowRate(1.0e9, "kg/hr");
    RuntimeException failure = assertThrows(RuntimeException.class, () -> process.run());
    assertTrue(failure.getCause() instanceof Compressor.SpeedSolveException);
    assertDoesNotThrow(() -> optimizer.configureProcessCompressorCharts());
  }

  @Test
  public void testProfessionalLiftCurveGeneration() {
    logger.info("\n=== Professional Lift Curve Generation Test ===");

    // Create compression process
    ProcessSystem compressionProcess = createTwoStageCompressionProcess();

    // Create optimizer
    FlowRateOptimizer optimizer = new FlowRateOptimizer(compressionProcess, "Feed Stream", "2nd Stage Compressor");

    // Configure professional lift curve generation
    FlowRateOptimizer.LiftCurveConfiguration config = new FlowRateOptimizer.LiftCurveConfiguration()
        .withInletPressureRange(70.0, 90.0, 3) // 3
        // inlet
        // pressures
        .withOutletPressureRange(160.0, 180.0, 3) // 3 outlet pressures
        .withFlowRateRange(30000.0, 70000.0, 3) // 3 flow rates
        .withSurgeMargin(0.15) // 15% surge margin
        .withMaxUtilization(0.95) // 95% max utilization
        .withPressureUnit("bara").withFlowRateUnit("kg/hr").withProgressLogging(false).withTables(true, true, true); // Generate
    // all
    // tables

    // Generate lift curves
    FlowRateOptimizer.LiftCurveResult result = optimizer.generateProfessionalLiftCurves(config);

    // Verify results
    assertNotNull(result, "Result should not be null");
    assertNotNull(result.getCapacityTable(), "Capacity table should be generated");
    assertNotNull(result.getLiftCurveTable(), "Lift curve table should be generated");
    assertNotNull(result.getPerformanceTable(), "Performance table should be generated");

    assertTrue(result.getGenerationTimeMs() > 0, "Generation time should be recorded");
    assertTrue(result.getTotalEvaluations() > 0, "Should have evaluations");

    // Print summary
    logger.info(result.getSummary());

    // Print process screening output
    if (result.getCapacityTable() != null) {
      logger.info("\n--- Process Capacity Screening ---");
      String eclipseFormat = result.getCapacityTable().toFormattedString();
      logger.info(eclipseFormat.substring(0, Math.min(500, eclipseFormat.length())) + "...");
    }

    // Print CSV format output
    if (result.getCapacityTable() != null) {
      logger.info("\n--- CSV Format (first lines) ---");
      String csvFormat = result.getCapacityTable().toCsv();
      logger.info(csvFormat.substring(0, Math.min(300, csvFormat.length())) + "...");
    }
  }

  @Test
  public void testLiftCurveConfigurationBuilder() {
    logger.info("\n=== Lift Curve Configuration Builder Test ===");

    // Test builder pattern
    FlowRateOptimizer.LiftCurveConfiguration config = new FlowRateOptimizer.LiftCurveConfiguration()
        .withInletPressureRange(50.0, 100.0, 6).withOutletPressureRange(140.0, 200.0, 5)
        .withFlowRateRange(10000.0, 100000.0, 10).withSurgeMargin(0.20).withMaxPowerLimit(5000.0)
        .withMaxTotalPowerLimit(15000.0).withSpeedLimits(7000.0, 12000.0).withMaxUtilization(0.90)
        .withPressureUnit("bara").withFlowRateUnit("kg/hr");

    // Verify configuration
    assertEquals(0.20, config.getSurgeMargin(), 1e-6);
    assertEquals(5000.0, config.getMaxPowerLimit(), 1e-6);
    assertEquals(15000.0, config.getMaxTotalPowerLimit(), 1e-6);
    assertEquals(7000.0, config.getMinSpeedLimit(), 1e-6);
    assertEquals(12000.0, config.getMaxSpeedLimit(), 1e-6);
    assertEquals(0.90, config.getMaxUtilization(), 1e-6);
    assertEquals("bara", config.getPressureUnit());
    assertEquals("kg/hr", config.getFlowRateUnit());

    // Verify generated arrays
    double[] inletPressures = config.getInletPressures();
    assertEquals(6, inletPressures.length);
    assertEquals(50.0, inletPressures[0], 1e-6);
    assertEquals(100.0, inletPressures[5], 1e-6);

    double[] outletPressures = config.getOutletPressures();
    assertEquals(5, outletPressures.length);
    assertEquals(140.0, outletPressures[0], 1e-6);
    assertEquals(200.0, outletPressures[4], 1e-6);

    double[] flowRates = config.getFlowRates();
    assertEquals(10, flowRates.length);
    assertEquals(10000.0, flowRates[0], 1e-6);
    assertEquals(100000.0, flowRates[9], 1e-6);

    logger.info("Configuration builder test passed!");
    logger.info("  Inlet pressures: " + inletPressures.length + " points from " + inletPressures[0] + " to "
        + inletPressures[inletPressures.length - 1] + " bara");
    logger.info("  Outlet pressures: " + outletPressures.length + " points from " + outletPressures[0] + " to "
        + outletPressures[outletPressures.length - 1] + " bara");
    logger.info("  Flow rates: " + flowRates.length + " points from " + flowRates[0] + " to "
        + flowRates[flowRates.length - 1] + " kg/hr");
  }

  @Test
  public void testSimpleProfessionalLiftCurveGeneration() {
    logger.info("\n=== Simple Professional Lift Curve Generation Test ===");

    // Create compression process
    ProcessSystem compressionProcess = createTwoStageCompressionProcess();

    // Create optimizer
    FlowRateOptimizer optimizer = new FlowRateOptimizer(compressionProcess, "Feed Stream", "2nd Stage Compressor");

    // Use the simple convenience method
    FlowRateOptimizer.LiftCurveResult result = optimizer.generateProfessionalLiftCurves(70.0, 90.0, 160.0, 180.0,
        "bara");

    // Verify results
    assertNotNull(result, "Result should not be null");
    assertTrue(result.getTotalEvaluations() > 0, "Should have evaluations");
    assertTrue(result.getFeasibilityPercentage() >= 0, "Feasibility should be calculated");

    logger.info(result.getSummary());
  }

  /**
   * Machine-readable table exports must keep decimal points and matrix dimensions in every locale.
   */
  @Test
  public void testTableExportsIndependentOfNumericLocale() {
    FlowRateOptimizer.ProcessOperatingPoint point = new FlowRateOptimizer.ProcessOperatingPoint();
    point.setFlowRate(1234.5);
    point.setInletPressure(80.5);
    point.setOutletPressure(100.25);
    point.setTotalPower(42.75);
    point.setMaxUtilization(0.625);
    point.setFeasible(true);

    FlowRateOptimizer.ProcessCapacityTable capacity = new FlowRateOptimizer.ProcessCapacityTable("capacity",
        new double[] {80.5}, new double[] {100.25, 110.0}, Collections.<String>emptyList());
    capacity.setOperatingPoint(0, 0, point);
    FlowRateOptimizer.ProcessLiftCurveTable lift = new FlowRateOptimizer.ProcessLiftCurveTable("lift",
        new double[] {1234.5}, new double[] {80.5, 90.0}, Collections.<String>emptyList());
    lift.setOperatingPoint(0, 0, point);

    Locale original = Locale.getDefault(Locale.Category.FORMAT);
    try {
      Locale.setDefault(Locale.Category.FORMAT, Locale.ROOT);
      String capacityJson = capacity.toJson();
      String liftJson = lift.toJson();
      String capacityCsv = capacity.toCsv();
      Locale.setDefault(Locale.Category.FORMAT, Locale.GERMANY);
      assertEquals(capacityJson, capacity.toJson());
      assertEquals(liftJson, lift.toJson());
      assertEquals(capacityCsv, capacity.toCsv());
      assertTrue(capacityJson.contains("[1234.5, null]"));
      assertTrue(capacityJson.contains("[42.75, null]"));
      assertTrue(capacityJson.contains("[0.625, null]"));
      assertTrue(liftJson.contains("[100.25, null]"));
      assertTrue(liftJson.contains("[42.75, null]"));
      assertTrue(capacityCsv.contains("80.50,100.25,1234.50,42.75,0.6250,true"));
    } finally {
      Locale.setDefault(Locale.Category.FORMAT, original);
    }
  }
}

package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.expander.Expander;
import neqsim.process.equipment.stream.EnergyStream;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

class CompressorTest extends neqsim.NeqSimTest {
  private static final Logger logger = LogManager.getLogger(CompressorTest.class);

  /** Logger object for class. */

  static neqsim.thermo.system.SystemInterface testSystem = null;

  double pressure_inlet = 85.0;
  double temperature_inlet = 35.0;
  double gasFlowRate = 5.0;
  double pressure_Out = 150.0;
  double polytropicEff = 0.77;
  ProcessSystem processOps = null;
  neqsim.process.equipment.compressor.Compressor compressor1 = null;

  String unitName = "Compressor1";

  /**
   * setUp.
   *
   * @throws java.lang.Exception if any.
   */
  @BeforeEach
  public void setUp() {
    testSystem = new SystemSrkEos(298.0, 10.0);
    testSystem.addComponent("methane", 100.0);
    processOps = new ProcessSystem();
    Stream inletStream = new Stream("inletStream", testSystem);
    inletStream.setPressure(pressure_inlet, "bara");
    inletStream.setTemperature(temperature_inlet, "C");
    inletStream.setFlowRate(gasFlowRate, "MSm3/day");
    compressor1 = new Compressor(unitName, inletStream);
    compressor1.setOutletPressure(pressure_Out);
    processOps.add(inletStream);
    processOps.add(compressor1);
  }

  /**
   * @throws IOException
   * @throws ClassNotFoundException
   */
  @Test
  public void testSerialize() throws IOException, ClassNotFoundException {
    Compressor cmp = (Compressor) processOps.getUnit(unitName);

    String tmp = "test_compressor_saved.ser";

    try (ObjectOutputStream objectOutputStream = new ObjectOutputStream(new FileOutputStream(tmp))) {
      objectOutputStream.writeObject(cmp);
      objectOutputStream.flush();
      objectOutputStream.close();

      ObjectInputStream objectInputStream = new ObjectInputStream(new FileInputStream(tmp));
      Compressor cmp2 = (Compressor) objectInputStream.readObject();
      objectInputStream.close();

      Assertions.assertTrue(cmp.getName().compareTo(cmp2.getName()) == 0);

      // Compressor uses identity equality, so the round trip is verified on the restored state.
      Assertions.assertNotSame(cmp, cmp2);
      Assertions.assertEquals(cmp.getCompressorChart(), cmp2.getCompressorChart());
      Assertions.assertEquals(cmp.getOutletPressure(), cmp2.getOutletPressure(), 1e-9);
      Assertions.assertEquals(cmp.getPolytropicEfficiency(), cmp2.getPolytropicEfficiency(), 1e-9);
    } catch (Exception ex) {
      logger.warn("Exceptions happen!", ex);
    } finally {
      File file = new File(tmp);
      file.delete();
    }
  }

  /**
   * testCompressorSchultzMethod.
   */
  @Test
  public void testCompressorSchultzMethod() {
    compressor1.setPolytropicEfficiency(polytropicEff);
    compressor1.setUsePolytropicCalc(true);
    compressor1.setPolytropicMethod("schultz");
    processOps.run();
    // logger.info("schultz compressor power " + compressor1.getPower() / 1e6
    // + " MW");
    assertEquals(compressor1.getPower() / 1e6, 4.668373797540108, 0.01);
    // // "Test case for compressor Schultz method polytropic calculation should return
    // approximate
    // 4.67 MW");
  }

  @Test
  void fixedStepsAffectDetailedProfileButDoNotSelectTheMethod() {
    compressor1.setPolytropicEfficiency(polytropicEff);
    compressor1.setUsePolytropicCalc(true);
    compressor1.setNumberOfCompressorCalcSteps(10);
    processOps.run();
    double schultzPower = compressor1.getPower();
    Assertions.assertTrue(schultzPower > 0.0);
    compressor1.setNumberOfCompressorCalcSteps(40);
    processOps.run();
    assertEquals("schultz", compressor1.getPolytropicMethod());
    assertEquals(schultzPower, compressor1.getPower(), 1e-6);

    compressor1.setPolytropicMethod("detailed");
    compressor1.setNumberOfCompressorCalcSteps(10);
    compressor1.getPropertyProfile().setActive(true);
    processOps.run();
    assertEquals(10, compressor1.getPropertyProfile().getFluid().size());
  }

  /**
   * testCompressorRigorousMethod.
   */
  @Test
  public void testCompressorRigorousMethod() {
    compressor1.setPolytropicEfficiency(polytropicEff);
    compressor1.setUsePolytropicCalc(true);
    compressor1.setPolytropicMethod("detailed");
    processOps.run();
    // logger.info("rigorous compressor power " + compressor1.getPower() /
    // 1e6 + " MW");
    assertEquals(compressor1.getPower() / 1e6, 4.655081035416562, 0.01);
    // "Test case for rigorous polytropic compressor calculation should return approximate 4.66
    // MW");
  }

  /**
   * testIsentropicCalcMethod.
   */
  @Test
  public void testIsentropicCalcMethod() {
    compressor1.setIsentropicEfficiency(polytropicEff);
    compressor1.setUsePolytropicCalc(false);
    processOps.run();
    // logger.info("compressor power " + compressor1.getPower() / 1e6 + "
    // MW");
    assertEquals(compressor1.getPower() / 1e6, 4.5621157449685, 0.01);
  }

  /**
   * testCompressorWithSrk.
   */
  @Test
  public void testCompressorWithSrk() {
    Stream inletStream = new Stream("inletStream", testSystem);
    inletStream.setPressure(pressure_inlet, "bara");
    inletStream.setTemperature(temperature_inlet, "C");
    inletStream.setFlowRate(gasFlowRate, "MSm3/day");
    inletStream.run();
    neqsim.process.equipment.compressor.Compressor compressor1 = new neqsim.process.equipment.compressor.Compressor(
        "Compressor1", inletStream);
    compressor1.setUsePolytropicCalc(true);
    compressor1.setOutletPressure(pressure_Out);
    compressor1.setOutletTemperature(358.0);
    compressor1.run();
    // logger.info("srk polytropic efficiency " +
    // compressor1.getPolytropicEfficiency()*100 + " poly eff");
    // logger.info("srk fluid head " + compressor1.getPolytropicFluidHead() +
    // " kJ/kg");
    // logger.info("srk power " + compressor1.getPower() + " W");
    assertEquals(compressor1.getPolytropicEfficiency() * 100, 88.94871563458828, 0.1);
    // "Test case for rigorous polytropic efficiency with SRK calculation should return approximate
    // 88.948715 ");
  }

  /**
   * testCompressorWithGERG2008.
   */
  @Test
  public void testCompressorWithGERG2008() {
    Stream inletStream = new Stream("inletStream", testSystem);
    inletStream.setPressure(pressure_inlet, "bara");
    inletStream.setTemperature(temperature_inlet, "C");
    inletStream.setFlowRate(gasFlowRate, "MSm3/day");
    inletStream.run();
    neqsim.process.equipment.compressor.Compressor compressor1 = new neqsim.process.equipment.compressor.Compressor(
        "Compressor1", inletStream);
    compressor1.setUsePolytropicCalc(true);
    compressor1.setOutletPressure(pressure_Out);
    compressor1.setOutletTemperature(358.0);
    compressor1.setUseGERG2008(true);
    // compressor1.setUseRigorousPolytropicMethod(true);
    compressor1.run();
    // logger.info("gerg polytropic efficiency " +
    // compressor1.getPolytropicEfficiency()*100 + " poly eff");
    // logger.info("gerg fluid head " + compressor1.getPolytropicFluidHead()
    // + " kJ/kg");
    // logger.info("gerg power " + compressor1.getPower() + " W");
    // Temperature fitting now inverts the selected Schultz calculation with GERG properties.
    assertEquals(90.06534985867269, compressor1.getPolytropicEfficiency() * 100, 0.01);
  }

  /**
   * testCompressorWithGERG2008-2.
   */
  @Test
  public void testCompressorWithGERG2008_2() {
    Stream inletStream = new Stream("inletStream", testSystem);
    inletStream.setPressure(pressure_inlet, "bara");
    inletStream.setTemperature(temperature_inlet, "C");
    inletStream.setFlowRate(gasFlowRate, "MSm3/day");
    inletStream.run();
    neqsim.process.equipment.compressor.Compressor compressor1 = new neqsim.process.equipment.compressor.Compressor(
        "Compressor1", inletStream);
    compressor1.setOutletPressure(pressure_Out);
    compressor1.setPolytropicEfficiency(0.56);
    compressor1.setUsePolytropicCalc(true);
    compressor1.setUseGERG2008(true);
    compressor1.run();
    // double head = compressor1.getPolytropicHead("kJ/kg");
    // logger.info("gerg power " + compressor1.getPower() + " W");
    // assertEquals(compressor1.getPolytropicHead("kJ/kg"), 89.464626, 0.01);
    compressor1.setUseGERG2008(false);
    compressor1.run();
    // double head2 = compressor1.getPolytropicHead("kJ/kg");
    // logger.info("gerg power " + compressor1.getPower() + " W");
    assertEquals(compressor1.getPolytropicHead("kJ/kg"), 95.08102547831594, 0.01);
  }

  /**
   * test Multi Phase Compression.
   */
  @Test
  public void testMultiPhaseCompression() {
    SystemSrkEos testSystem = new SystemSrkEos(315.0, 10.0);
    testSystem.addComponent("nitrogen", 2.0);
    testSystem.addComponent("methane", 50.0);
    testSystem.addComponent("nC10", 100.0);
    testSystem.addComponent("water", 100.0);
    testSystem.setMixingRule(2);
    testSystem.setMultiPhaseCheck(true);

    processOps = new ProcessSystem();
    Stream inletStream = new Stream("feed stream", testSystem);
    inletStream.setPressure(pressure_inlet, "bara");
    inletStream.setTemperature(temperature_inlet, "C");
    inletStream.setFlowRate(gasFlowRate, "MSm3/day");
    compressor1 = new Compressor(unitName, inletStream);
    compressor1.setOutletPressure(pressure_Out);
    compressor1.setUsePolytropicCalc(true);
    compressor1.setPolytropicEfficiency(0.5);
    compressor1.setPolytropicMethod("detailed"); // Use detailed for multiphase compression
    processOps.add(inletStream);
    processOps.add(compressor1);
    processOps.run();
    compressor1.run();
    assertEquals(compressor1.getPower(), 3712607.6072621644, 1110.01);
  }

  /**
   * test Multi Phase Compression.
   */
  @Test
  public void testPowerEffSpec() {
    SystemSrkEos testSystem = new SystemSrkEos(315.0, 10.0);
    testSystem.addComponent("nitrogen", 2.0);
    testSystem.addComponent("methane", 50.0);
    testSystem.setMixingRule(2);

    processOps = new ProcessSystem();
    Stream inletStream = new Stream("feed stream", testSystem);
    inletStream.setPressure(10, "bara");
    inletStream.setTemperature(30, "C");
    inletStream.setFlowRate(1, "MSm3/day");
    compressor1 = new Compressor(unitName, inletStream);
    compressor1.setPower(2000000);
    compressor1.setUsePolytropicCalc(true);
    compressor1.setPolytropicEfficiency(0.8);
    compressor1.setCalcPressureOut(true);
    processOps.add(inletStream);
    processOps.add(compressor1);
    processOps.run();
    assertEquals(30.48213527317651, compressor1.getOutletPressure(), 0.01);
    // compressor1.getOutletStream().getFluid().prettyPrint();

    processOps = new ProcessSystem();
    compressor1 = new Compressor(unitName, inletStream);
    compressor1.setUsePolytropicCalc(true);
    compressor1.setPolytropicEfficiency(0.8);
    compressor1.setOutletPressure(30.61);
    processOps.add(inletStream);
    processOps.add(compressor1);
    processOps.run();
    assertEquals(139.98100497341142, compressor1.getOutletStream().getTemperature("C"), 0.01);
    // compressor1.getOutletStream().getFluid().prettyPrint();
  }

  /**
   * test run with energy stream input.
   */
  @Test
  public void testRunWithEnergyStreamInput() {
    SystemSrkEos testSystem = new SystemSrkEos(315.0, 10.0);
    testSystem.addComponent("nitrogen", 2.0);
    testSystem.addComponent("methane", 50.0);
    testSystem.setMixingRule(2);

    Stream inletStream = new Stream("feed stream", testSystem);
    inletStream.setPressure(100, "bara");
    inletStream.setTemperature(30, "C");
    inletStream.setFlowRate(1, "MSm3/day");
    inletStream.run();

    EnergyStream estream1 = new EnergyStream("e_stream");

    Expander expander1 = new Expander("expander 1", inletStream);
    expander1.setPolytropicEfficiency(0.8);
    expander1.setUsePolytropicCalc(true);
    // expander1.setIsentropicEfficiency(1.0);
    expander1.setOutletPressure(55.0, "bara");
    expander1.setEnergyStream(estream1);
    expander1.run();

    // Reference values for the shipped Expander.DEFAULT_EXPANDER_CALC_STEPS polytropic
    // resolution. They shift by about 0.3 % if the step count is changed - see
    // ExpanderPolytropicStepsTest for the documented discretization tolerance.
    assertEquals(480085.40729458304, estream1.getDuty(), 0.01);

    compressor1 = new Compressor("compressor 1", expander1.getOutletStream());
    compressor1.setUsePolytropicCalc(true);
    compressor1.setPolytropicEfficiency(0.8);
    // compressor1.setIsentropicEfficiency(1.0);
    compressor1.setEnergyStream(estream1);
    compressor1.setCalcPressureOut(true);
    compressor1.run();

    assertEquals(480085.40725745936, compressor1.getPower(), 0.01);

    processOps = new ProcessSystem();
    processOps.add(inletStream);
    processOps.add(expander1);
    processOps.add(compressor1);
    processOps.run();

    assertEquals(80.71446256929818, compressor1.getOutletPressure(), 0.01);
  }

  /**
   * testCompressorWithLeachman.
   */
  @Test
  public void testCompressorWithLeachman() {
    // Initialize the test system with hydrogen
    testSystem = new SystemSrkEos(298.0, 10.0);
    testSystem.addComponent("hydrogen", 100.0); // Add hydrogen component

    // Create and configure the inlet stream
    Stream inletStream = new Stream("inletStream", testSystem);
    inletStream.setPressure(pressure_inlet, "bara");
    inletStream.setTemperature(temperature_inlet, "C");
    inletStream.setFlowRate(gasFlowRate, "MSm3/day");
    inletStream.run();

    // Create and configure the compressor
    neqsim.process.equipment.compressor.Compressor compressor1 = new neqsim.process.equipment.compressor.Compressor(
        "Compressor1", inletStream);
    compressor1.setUsePolytropicCalc(true);
    compressor1.setOutletPressure(pressure_Out);
    compressor1.setOutletTemperature(400.0);
    compressor1.setUseLeachman(true); // Enable the use of Leachman method

    // Run the compressor
    compressor1.run();

    // Assertions to verify the expected outcomes
    // Temperature fitting now inverts the selected Schultz calculation with Leachman properties.
    assertEquals(63.43004185655317, compressor1.getPolytropicEfficiency() * 100, 0.01);
    // assertEquals(compressor1.getPower("MW"), 6.820449828263508, 0.0001);
  }

  /**
   * testCompressorWithLeachman.
   */
  @Test
  public void testCompressorWithLeachman_2() {
    // Initialize the test system with hydrogen
    testSystem = new SystemSrkEos(298.0, 10.0);
    testSystem.addComponent("hydrogen", 100.0); // Add hydrogen component

    Stream inletStream = new Stream("inletStream", testSystem);
    inletStream.setPressure(pressure_inlet, "bara");
    inletStream.setTemperature(temperature_inlet, "C");
    inletStream.setFlowRate(gasFlowRate, "MSm3/day");
    inletStream.run();
    neqsim.process.equipment.compressor.Compressor compressor1 = new neqsim.process.equipment.compressor.Compressor(
        "Compressor1", inletStream);
    compressor1.setOutletPressure(pressure_Out);
    compressor1.setPolytropicEfficiency(0.56);
    compressor1.setUsePolytropicCalc(true);
    compressor1.setUseLeachman(true);
    compressor1.run();
    assertEquals(compressor1.getPolytropicHead("kJ/kg"), 892.8523725096532, 0.01);
    compressor1.setUseLeachman(false);
    compressor1.setUseGERG2008(true);
    compressor1.run();
    assertEquals(compressor1.getPolytropicHead("kJ/kg"), 892.8739303731953, 0.01);
  }

  /**
   * testCompressorWithVega.
   */
  @Test
  public void testCompressorWithVega() {
    // Initialize the test system with helium
    testSystem = new SystemSrkEos(298.0, 10.0);
    testSystem.addComponent("helium", 100.0); // Add helium component

    // Create and configure the inlet stream
    Stream inletStream = new Stream("inletStream", testSystem);
    inletStream.setPressure(pressure_inlet, "bara");
    inletStream.setTemperature(temperature_inlet, "C");
    inletStream.setFlowRate(gasFlowRate, "MSm3/day");
    inletStream.run();

    // Create and configure the compressor
    neqsim.process.equipment.compressor.Compressor compressor1 = new neqsim.process.equipment.compressor.Compressor(
        "Compressor1", inletStream);
    compressor1.setUsePolytropicCalc(true);
    compressor1.setOutletPressure(pressure_Out);
    compressor1.setOutletTemperature(400.0);
    compressor1.setUseVega(true); // Enable the use of Vega method

    // Run the compressor
    compressor1.run();

    // Assertions to verify the expected outcomes
    assertEquals(compressor1.getPolytropicEfficiency() * 100, 87.18264587172833, 0.01);
    // assertEquals(compressor1.getPower("MW"), 6.820449828263508, 0.0001);
  }

  /**
   * testCompressorWithVega_2.
   */
  @Test
  public void testCompressorWithVega_2() {
    // Initialize the test system with helium
    testSystem = new SystemSrkEos(298.0, 10.0);
    testSystem.addComponent("helium", 100.0); // Add helium component

    Stream inletStream = new Stream("inletStream", testSystem);
    inletStream.setPressure(pressure_inlet, "bara");
    inletStream.setTemperature(temperature_inlet, "C");
    inletStream.setFlowRate(gasFlowRate, "MSm3/day");
    inletStream.run();
    neqsim.process.equipment.compressor.Compressor compressor1 = new neqsim.process.equipment.compressor.Compressor(
        "Compressor1", inletStream);
    compressor1.setOutletPressure(pressure_Out);
    compressor1.setPolytropicEfficiency(0.56);
    compressor1.setUsePolytropicCalc(true);
    compressor1.setUseVega(true);
    compressor1.run();
    assertEquals(compressor1.getPolytropicHead("kJ/kg"), 468.1908178008024, 0.01);
    compressor1.setUseVega(false);
    compressor1.setUseGERG2008(true);
    compressor1.run();
    assertEquals(compressor1.getPolytropicHead("kJ/kg"), 467.9507559516084, 0.01);
  }

  /**
   * Test the Builder pattern for creating compressors.
   */
  @Test
  public void testBuilderPattern() {
    testSystem = new SystemSrkEos(298.0, 10.0);
    testSystem.addComponent("methane", 100.0);
    Stream inletStream = new Stream("inletStream", testSystem);
    inletStream.setPressure(85.0, "bara");
    inletStream.setTemperature(35.0, "C");
    inletStream.setFlowRate(5.0, "MSm3/day");
    inletStream.run();

    Compressor comp = Compressor.builder("K-100").inletStream(inletStream).outletPressure(150.0, "bara")
        .polytropicEfficiency(0.77).speed(8000).polytropicMethod("schultz").build();

    comp.run();

    assertEquals("K-100", comp.getName());
    assertEquals(150.0, comp.getOutletPressure(), 0.001);
    assertEquals(0.77, comp.getPolytropicEfficiency(), 0.001);
    assertEquals(8000, comp.getSpeed(), 0.001);
    Assertions.assertTrue(comp.getOutletStream().getTemperature("C") > 35.0);
  }

  /**
   * Test the Builder pattern with isentropic efficiency.
   */
  @Test
  public void testBuilderWithIsentropicEfficiency() {
    testSystem = new SystemSrkEos(298.0, 10.0);
    testSystem.addComponent("methane", 100.0);
    Stream inletStream = new Stream("inletStream", testSystem);
    inletStream.setPressure(50.0, "bara");
    inletStream.setTemperature(25.0, "C");
    inletStream.setFlowRate(1.0, "MSm3/day");
    inletStream.run();

    Compressor comp = Compressor.builder("K-101").inletStream(inletStream).outletPressure(100.0)
        .isentropicEfficiency(0.80).build();

    comp.run();

    assertEquals(0.80, comp.getIsentropicEfficiency(), 0.001);
    Assertions.assertTrue(comp.getOutletStream().getPressure("bara") > 99.0);
  }

  /**
   * Test the Builder pattern with compression ratio.
   */
  @Test
  public void testBuilderWithCompressionRatio() {
    testSystem = new SystemSrkEos(298.0, 10.0);
    testSystem.addComponent("methane", 100.0);
    Stream inletStream = new Stream("inletStream", testSystem);
    inletStream.setPressure(20.0, "bara");
    inletStream.setTemperature(30.0, "C");
    inletStream.setFlowRate(2.0, "MSm3/day");
    inletStream.run();

    Compressor comp = Compressor.builder("K-102").inletStream(inletStream).compressionRatio(3.0)
        .polytropicEfficiency(0.75).maxSpeed(15000).minSpeed(3000).build();

    comp.run();

    // Compression ratio 3.0: 20 * 3 = 60 bara
    assertEquals(60.0, comp.getOutletStream().getPressure("bara"), 1.0);
  }

  /**
   * Test AutoSizeable implementation - auto-sizing generates curves and enables solveSpeed.
   */
  @Test
  public void testAutoSizeable() {
    testSystem = new SystemSrkEos(298.0, 10.0);
    testSystem.addComponent("methane", 100.0);
    Stream inletStream = new Stream("inletStream", testSystem);
    inletStream.setPressure(50.0, "bara");
    inletStream.setTemperature(25.0, "C");
    inletStream.setFlowRate(1.0, "MSm3/day");
    inletStream.run();

    Compressor comp = new Compressor("AutoSizeComp", inletStream);
    comp.setOutletPressure(100.0);
    comp.setPolytropicEfficiency(0.77);
    comp.setSpeed(8000);

    // Run once to establish operating point
    comp.run();

    // Verify not auto-sized initially
    Assertions.assertFalse(comp.isAutoSized());
    Assertions.assertFalse(comp.isSolveSpeed());

    // Auto-size the compressor
    comp.autoSize(1.2);

    // Verify auto-sizing was successful
    Assertions.assertTrue(comp.isAutoSized());
    Assertions.assertTrue(comp.isSolveSpeed()); // solveSpeed should be true after autoSize
    Assertions.assertTrue(comp.getCompressorChart().isUseCompressorChart());

    // Verify sizing report is available
    String report = comp.getSizingReport();
    Assertions.assertTrue(report.contains("Auto-sized: true"));
    Assertions.assertTrue(report.contains("Solve Speed Mode: true"));

    // Verify JSON report is valid
    String jsonReport = comp.getSizingReportJson();
    Assertions.assertTrue(jsonReport.contains("\"autoSized\": true"));
    Assertions.assertTrue(jsonReport.contains("\"solveSpeed\": true"));

    logger.info("Auto-sizing report:\n" + report);
  }

  /**
   * Test auto-sizing with different curve templates.
   */
  @Test
  public void testAutoSizeWithTemplate() {
    testSystem = new SystemSrkEos(298.0, 10.0);
    testSystem.addComponent("methane", 100.0);
    Stream inletStream = new Stream("inletStream", testSystem);
    inletStream.setPressure(30.0, "bara");
    inletStream.setTemperature(30.0, "C");
    inletStream.setFlowRate(2.0, "MSm3/day");
    inletStream.run();

    Compressor comp = new Compressor("PipelineComp", inletStream);
    comp.setOutletPressure(80.0);
    comp.setPolytropicEfficiency(0.80);
    comp.setSpeed(9000);
    comp.run();

    // Set template before auto-sizing
    comp.setCurveTemplate("PIPELINE");
    comp.setNumberOfSpeedCurves(7);

    // Auto-size
    comp.autoSize();

    // Verify template was used
    assertEquals("PIPELINE", comp.getCurveTemplate());
    assertEquals(7, comp.getNumberOfSpeedCurves());
    Assertions.assertTrue(comp.isAutoSized());
    Assertions.assertTrue(comp.isSolveSpeed());

    // Run again with curves - should calculate speed from pressure
    double originalSpeed = comp.getSpeed();
    comp.run();

    logger.info("Pipeline compressor auto-sized:");
    logger.info("  Template: " + comp.getCurveTemplate());
    logger.info("  Original speed: " + originalSpeed + " RPM");
    logger.info("  Calculated speed: " + comp.getSpeed() + " RPM");
  }

  /**
   * getValidatedDistanceToSurge() must honour the {@link Compressor#isChartExtrapolated()} contract at a range of
   * operating points: NaN whenever the point is outside the chart's validated flow/speed range, and exactly
   * {@link Compressor#getDistanceToSurge()} otherwise. Motivated by a PEPR blackout/driver-trip anti-surge screening
   * study where an automated coastdown sweep needed to distinguish "off-chart" points from a genuine surge margin,
   * instead of silently trusting a finite but physically meaningless value from an extrapolated chart.
   */
  @Test
  public void testGetValidatedDistanceToSurgeFlagsExtrapolation() {
    SystemSrkEos fluid = new SystemSrkEos(298.0, 5.0);
    fluid.addComponent("methane", 100.0);
    Stream inletStream = new Stream("inletStream", fluid);
    inletStream.setPressure(5.0, "bara");
    inletStream.setTemperature(35.0, "C");
    inletStream.setFlowRate(80000.0, "kg/hr");
    inletStream.run();

    Compressor comp = new Compressor("designComp", inletStream);
    comp.setOutletPressure(20.0, "bara");
    comp.setPolytropicEfficiency(0.78);
    comp.setUsePolytropicCalc(true);
    comp.run();
    comp.setSpeed(10000.0);
    comp.generateCompressorChart();
    comp.setSolveSpeed(false);

    boolean sawExtrapolated = false;
    boolean sawInRange = false;
    double[] speedFractions = {1.2, 1.1, 1.0, 0.9, 0.8, 0.7, 0.6, 0.5, 0.4, 0.3, 0.2};
    for (double speedFraction : speedFractions) {
      comp.setSpeed(10000.0 * speedFraction);
      // The design inlet flow can stay inside the map throughout a speed-only sweep.
      // Deliberately exercise the low-flow side at the highest speed.
      inletStream.setFlowRate(speedFraction == 1.2 ? 40000.0 : 80000.0, "kg/hr");
      inletStream.run();
      try {
        comp.run();
      } catch (IllegalArgumentException invalidPoint) {
        // No accepted state exists at this point. Qualify extrapolation flags at
        // the physical points above the design speed instead.
        Assertions.assertTrue(invalidPoint.getMessage().contains("Invalid compressor chart operating point"));
        continue;
      }

      assertEquals(comp.getCompressorChart().getFlowRangeStatus(inletStream.getFlowRate("m3/hr"), comp.getSpeed()),
          comp.getChartFlowStatus());
      boolean extrapolated = comp.isChartExtrapolated();
      double validated = comp.getValidatedDistanceToSurge();
      if (extrapolated) {
        sawExtrapolated = true;
        Assertions.assertTrue(Double.isNaN(validated),
            "Expected NaN at speed fraction " + speedFraction + " (chart extrapolated)");
      } else {
        sawInRange = true;
        assertEquals(comp.getDistanceToSurge(), validated, 1.0e-9,
            "Expected getValidatedDistanceToSurge() to match getDistanceToSurge() at speed fraction " + speedFraction
                + " (chart in range)");
      }
    }
    // The sweep must exercise BOTH branches of the contract, otherwise the test would not catch a
    // regression that always (or never) returns NaN.
    Assertions.assertTrue(sawExtrapolated, "Expected at least one extrapolated point in the sweep");
    Assertions.assertTrue(sawInRange, "Expected at least one in-range point in the sweep");
  }

  /**
   * Compares the isentropic efficiency with liquid at the inlet with values from the calculated power in NeqSim-Colab
   * issue 709. The getter gave 1.0 before.
   *
   * @param liquidOutlet true for only liquid, false for gas with 33 mass% liquid
   * @param expected expected efficiency
   */
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource({"false, 0.773", "true, 0.804"})
  void isentropicEfficiencyWithLiquidAtTheInlet(boolean liquidOutlet, double expected) {
    SystemSrkEos fluid = new SystemSrkEos(313.15, 70.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("propane", 0.08);
    fluid.addComponent("n-heptane", 0.07);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(100000.0, "kg/hr");
    feed.run();
    neqsim.process.equipment.separator.Separator scrubber = new neqsim.process.equipment.separator.Separator("scrubber",
        feed);
    scrubber.run();
    Compressor compressor = new Compressor("wet", liquidOutlet ? scrubber.getLiquidOutStream() : feed);
    compressor.setOutletPressure(120.0, "bara");
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.78);
    compressor.run();
    assertEquals(expected, compressor.getIsentropicEfficiency(), 0.003);
  }

  /** A refused outlet pressure must not change the next calculation (NeqSim-Colab issue 715). */
  @Test
  void refusedOutletPressureDoesNotChangeTheNextRun() {
    processOps.run();
    double power = compressor1.getPower();
    double temperature = compressor1.getOutletStream().getTemperature();
    for (double refused : new double[] {-5.0, Double.NaN}) {
      compressor1.setOutletPressure(refused);
      Assertions.assertThrows(RuntimeException.class, compressor1::run);
      compressor1.setOutletPressure(pressure_Out);
      processOps.run();
      assertEquals(power, compressor1.getPower(), 1e-9 * power);
      assertEquals(temperature, compressor1.getOutletStream().getTemperature(), 1e-9);
    }
  }
}

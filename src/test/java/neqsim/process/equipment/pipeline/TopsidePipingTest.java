package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonParser;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.mechanicaldesign.pipeline.TopsidePipingMechanicalDesign;
import neqsim.process.mechanicaldesign.pipeline.TopsidePipingMechanicalDesignCalculator;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Test class for TopsidePiping and its mechanical design.
 */
public class TopsidePipingTest {
  private static final Logger logger = LogManager.getLogger(TopsidePipingTest.class);

  private SystemInterface gasSystem;
  private Stream gasStream;
  private TopsidePiping gasHeader;

  @BeforeEach
  void setUp() {
    // Create a gas system
    gasSystem = new SystemSrkEos(303.15, 50.0);
    gasSystem.addComponent("methane", 0.85);
    gasSystem.addComponent("ethane", 0.10);
    gasSystem.addComponent("propane", 0.05);
    gasSystem.setMixingRule("classic");

    gasStream = new Stream("inlet", gasSystem);
    gasStream.setFlowRate(10000.0, "kg/hr");
    gasStream.run();

    // Create topside piping
    gasHeader = new TopsidePiping("HP Gas Header", gasStream);
    gasHeader.setServiceType(TopsidePiping.ServiceType.PROCESS_GAS);
    gasHeader.setDiameter(0.2032); // 8 inch
    gasHeader.setLength(50.0); // 50 meters
    gasHeader.setPipeSchedule(TopsidePiping.PipeSchedule.SCH_40);
    gasHeader.setWallThickness(0.00823); // Schedule 40 for 8"
  }

  @Test
  void testTopsidePipingCreation() {
    assertNotNull(gasHeader);
    assertEquals("HP Gas Header", gasHeader.getName());
    assertEquals(TopsidePiping.ServiceType.PROCESS_GAS, gasHeader.getServiceType());
    assertEquals(0.2032, gasHeader.getDiameter(), 0.0001);
  }

  @Test
  void testFactoryMethods() {
    TopsidePiping processGas = TopsidePiping.createProcessGas("Gas Line", gasStream);
    assertEquals(TopsidePiping.ServiceType.PROCESS_GAS, processGas.getServiceType());

    TopsidePiping processLiquid = TopsidePiping.createProcessLiquid("Oil Line", gasStream);
    assertEquals(TopsidePiping.ServiceType.PROCESS_LIQUID, processLiquid.getServiceType());

    TopsidePiping flareHeader = TopsidePiping.createFlareHeader("Flare", gasStream);
    assertEquals(TopsidePiping.ServiceType.FLARE, flareHeader.getServiceType());

    TopsidePiping steamLine = TopsidePiping.createSteam("Steam", gasStream);
    assertEquals(TopsidePiping.ServiceType.STEAM, steamLine.getServiceType());
  }

  @Test
  void testServiceTypeVelocityFactors() {
    // Check that different service types have different velocity factors
    assertEquals(0.72, TopsidePiping.ServiceType.PROCESS_GAS.getVelocityFactor(), 0.01);
    assertEquals(0.67, TopsidePiping.ServiceType.MULTIPHASE.getVelocityFactor(), 0.01);
    assertEquals(0.80, TopsidePiping.ServiceType.STEAM.getVelocityFactor(), 0.01);
    assertEquals(0.50, TopsidePiping.ServiceType.VENT_DRAIN.getVelocityFactor(), 0.01);
  }

  @Test
  void testFittingsConfiguration() {
    gasHeader.setFittings(4, 2, 1, 2);
    assertEquals(4, gasHeader.getNumberOfElbows90());
    assertEquals(2, gasHeader.getNumberOfElbows45());
    assertEquals(1, gasHeader.getNumberOfTees());
    assertEquals(2, gasHeader.getNumberOfValves());
  }

  @Test
  void testEquivalentLength() {
    gasHeader.setFittings(2, 0, 1, 1);
    gasHeader.setValveType("Gate");

    double eqLength = gasHeader.getEquivalentLength();
    // 2 x 90-deg elbows: 2 * 30 * 0.2032 = 12.19m
    // 1 x tee: 40 * 0.2032 = 8.13m
    // 1 x gate valve: 8 * 0.2032 = 1.63m
    // The 50 m of pipe is not part of the equivalent length, but of the effective length.
    assertEquals(21.95, eqLength, 0.01);
    assertEquals(71.95, gasHeader.getEffectiveLength(), 0.01);

    gasHeader.setUseFittings(false);
    assertEquals(0.0, gasHeader.getEquivalentLength(), 1e-12);
    assertEquals(50.0, gasHeader.getEffectiveLength(), 1e-12);
  }

  @Test
  void inheritedFittingsAreAddedToTheCountedFittings() {
    gasHeader.setFittings(1, 0, 0, 0);
    gasHeader.addFitting("elbow", 30.0);
    assertEquals(2 * 30.0 * 0.2032, gasHeader.getEquivalentLength(), 1e-9);
  }

  @Test
  void valveTypeIsCaseInsensitiveAndUnknownTypesAreRefused() {
    gasHeader.setFittings(0, 0, 0, 1);
    String[] types = {"gate", " BALL ", "Globe", "check", "butterfly"};
    double[] diameters = {8.0, 3.0, 340.0, 100.0, 45.0};
    for (int i = 0; i < types.length; i++) {
      gasHeader.setValveType(types[i]);
      assertEquals(diameters[i] * 0.2032, gasHeader.getEquivalentLength(), 1e-9, types[i]);
    }
    assertThrows(IllegalArgumentException.class, () -> gasHeader.setValveType("needle"));
    assertThrows(IllegalArgumentException.class, () -> gasHeader.setValveType(" "));
    assertThrows(IllegalArgumentException.class, () -> gasHeader.setValveType(null));
    assertEquals("Butterfly", gasHeader.getValveType(), "A refused type must not change the valve");
  }

  /**
   * Create a stream of 90 % methane and 10 % ethane at 40 °C and 60 bara.
   *
   * @param flowKgPerHour mass flow in kg/hr
   * @return calculated stream
   */
  private static Stream createGas(double flowKgPerHour) {
    SystemInterface fluid = new SystemSrkEos(313.15, 60.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("ethane", 0.1);
    fluid.setMixingRule("classic");
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(flowKgPerHour, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Give a pipe the geometry used by the comparison tests: 200 m level pipe with 0.2 m inner diameter.
   *
   * @param <T> pipe class
   * @param pipe pipe to configure
   * @return the same pipe
   */
  private static <T extends PipeBeggsAndBrills> T levelPipe(T pipe) {
    pipe.setLength(200.0);
    pipe.setDiameter(0.2);
    pipe.setPipeWallRoughness(4.5e-5);
    pipe.setElevation(0.0);
    pipe.setNumberOfIncrements(10);
    return pipe;
  }

  @Test
  void pressureLossIsTheSameAsForPipeBeggsAndBrills() {
    Stream gas = createGas(100000.0);
    PipeBeggsAndBrills bare = levelPipe(new PipeBeggsAndBrills("reference", gas));
    bare.run();
    TopsidePiping topside = levelPipe(new TopsidePiping("topside", gas));
    topside.run();
    assertEquals(bare.getOutletPressure(), topside.getOutletPressure(), 1e-9);
    // Colebrook by hand: 1.24 bar
    assertEquals(1.24, 60.0 - topside.getOutletPressure(), 0.03);

    PipeBeggsAndBrills withFittings = levelPipe(new PipeBeggsAndBrills("reference", gas));
    withFittings.addFittings("elbow", 30.0, 6);
    withFittings.addFittings("gate valve", 8.0, 2);
    withFittings.run();
    topside.setFittings(6, 0, 0, 2);
    topside.run();
    assertEquals(withFittings.getOutletPressure(), topside.getOutletPressure(), 1e-9);
  }

  /**
   * Calculate the outlet temperature of a slow gas flow with a detailed heat balance.
   *
   * @param pipe pipe with insulation and air temperature already set
   * @return outlet temperature in Celsius
   */
  private static double outletTemperature(PipeBeggsAndBrills pipe) {
    levelPipe(pipe);
    pipe.setThickness(0.01);
    pipe.setHeatTransferMode(PipeBeggsAndBrills.HeatTransferMode.DETAILED_U);
    pipe.setOuterHeatTransferCoefficient(20.0);
    pipe.run();
    return pipe.getOutletStream().getTemperature("C");
  }

  @Test
  void insulationAndAirTemperatureReachTheHeatBalance() {
    Stream gas = createGas(5000.0);
    double[][] cases = {{0.0, 15.0}, {0.05, 15.0}, {0.0, -20.0}, {0.05, -20.0}};
    double[] expected = {27.6, 39.1, 10.4, 37.9};
    for (int i = 0; i < cases.length; i++) {
      double thickness = cases[i][0];
      double airTemperature = cases[i][1];
      PipeBeggsAndBrills reference = new PipeBeggsAndBrills("reference", gas);
      reference.setInsulation(thickness, 0.04);
      reference.setAmbientTemperature(airTemperature, "C");
      TopsidePiping topside = new TopsidePiping("topside", gas);
      topside.setInsulation(TopsidePiping.InsulationType.MINERAL_WOOL, thickness);
      topside.setAmbientTemperature(airTemperature);

      double temperature = outletTemperature(topside);
      assertEquals(outletTemperature(reference), temperature, 1e-6);
      assertEquals(expected[i], temperature, 0.2);
    }
  }

  @Test
  void ambientTemperatureIsInCelsiusUnlessAUnitIsGiven() {
    assertEquals(15.0, gasHeader.getAmbientTemperature(), 1e-9);
    gasHeader.setAmbientTemperature(-20.0);
    assertEquals(-20.0, gasHeader.getAmbientTemperature(), 1e-9);
    assertEquals(253.15, gasHeader.getConstantSurfaceTemperature(), 1e-9);
    gasHeader.setAmbientTemperature(283.15, "K");
    assertEquals(10.0, gasHeader.getAmbientTemperature(), 1e-9);
    gasHeader.setAmbientTemperature(50.0, "F");
    assertEquals(10.0, gasHeader.getAmbientTemperature(), 1e-9);
    assertThrows(IllegalArgumentException.class, () -> gasHeader.setAmbientTemperature(-300.0));
    assertThrows(IllegalArgumentException.class, () -> gasHeader.setAmbientTemperature(Double.NaN));
    assertEquals(10.0, gasHeader.getAmbientTemperature(), 1e-9);
  }

  @Test
  void insulationSettersCanBeUsedInAnyOrder() {
    gasHeader.setInsulationThickness(0.05);
    assertEquals(0.04, gasHeader.getInsulationThermalConductivity(), 1e-12);
    gasHeader.setInsulationType(TopsidePiping.InsulationType.AEROGEL);
    assertEquals(0.05, gasHeader.getInsulationThickness(), 1e-12);
    assertEquals(0.015, gasHeader.getInsulationThermalConductivity(), 1e-12);
    gasHeader.setInsulationConductivity(0.02);
    assertEquals(0.02, gasHeader.getInsulationThermalConductivity(), 1e-12);
    assertEquals(0.05, gasHeader.getInsulationThickness(), 1e-12);

    assertThrows(IllegalArgumentException.class, () -> gasHeader.setInsulationThickness(-0.01));
    assertThrows(IllegalArgumentException.class,
        () -> gasHeader.setInsulation(TopsidePiping.InsulationType.MINERAL_WOOL, Double.NaN));
    assertEquals(TopsidePiping.InsulationType.AEROGEL, gasHeader.getInsulationTypeEnum());

    gasHeader.setInsulationType(TopsidePiping.InsulationType.NONE);
    assertEquals(0.0, gasHeader.getInsulationThickness(), 1e-12);
  }

  /**
   * Create a mechanical design for a level pipe, without calculating it.
   *
   * @param pipe calculated pipe
   * @return mechanical design ready for calculation
   */
  private static TopsidePipingMechanicalDesign createDesign(TopsidePiping pipe) {
    pipe.setOperatingEnvelope(5.0, 65.0, 0.0, 60.0);
    TopsidePipingMechanicalDesign design = pipe.getTopsideMechanicalDesign();
    design.setMaterialGrade("A106-B");
    design.readDesignSpecifications();
    return design;
  }

  @Test
  void designUsesTheFlowAtTheTimeOfTheCalculation() {
    Stream gas = createGas(10000.0);
    TopsidePiping pipe = levelPipe(new TopsidePiping("header", gas));
    pipe.run();
    TopsidePipingMechanicalDesign design = createDesign(pipe);
    TopsidePipingMechanicalDesignCalculator calculator = design.getTopsideCalculator();
    design.calcDesign();
    assertEquals(2.0, calculator.getActualVelocity(), 0.05);
    assertTrue(calculator.isVelocityCheckPassed());

    gas.setFlowRate(300000.0, "kg/hr");
    gas.run();
    pipe.run();
    design.calcDesign();
    assertEquals(59.6, calculator.getActualVelocity(), 0.5);
    assertFalse(calculator.isVelocityCheckPassed());
    assertTrue(fivScreeningNumber(calculator) > 0.0);

    gas.setFlowRate(10000.0, "kg/hr");
    gas.run();
    pipe.run();
    design.calcDesign();
    assertTrue(calculator.isVelocityCheckPassed());
    assertEquals(0.0, fivScreeningNumber(calculator), 0.0, "The screening of the higher flow must not remain");
  }

  /**
   * Read the flow-induced vibration screening number from the design report.
   *
   * @param calculator calculator to read
   * @return screening number
   */
  private static double fivScreeningNumber(TopsidePipingMechanicalDesignCalculator calculator) {
    return JsonParser.parseString(calculator.toJson()).getAsJsonObject().getAsJsonObject("vibrationAnalysis")
        .get("fivScreeningNumber").getAsDouble();
  }

  @Test
  void designFollowsAChangeFromTwoPhaseFlowToGas() {
    SystemInterface fluid = new SystemSrkEos(293.15, 40.0);
    fluid.addComponent("methane", 0.7);
    fluid.addComponent("n-heptane", 0.3);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(20000.0, "kg/hr");
    feed.run();
    TopsidePiping pipe = levelPipe(new TopsidePiping("header", feed));
    TopsidePipingMechanicalDesign design = createDesign(pipe);
    design.calcDesign();
    double liquidFraction = design.getTopsideCalculator().getLiquidFraction();
    assertTrue(liquidFraction > 0.01 && liquidFraction < 0.99);

    pipe.setInletStream(createGas(20000.0));
    design.calcDesign();
    assertEquals(0.0, design.getTopsideCalculator().getLiquidFraction(), 0.0);
  }

  @Test
  void designIncludesTheWeightOfTheInsulation() {
    TopsidePiping pipe = levelPipe(new TopsidePiping("header", createGas(10000.0)));
    pipe.run();
    TopsidePipingMechanicalDesign design = createDesign(pipe);
    TopsidePipingMechanicalDesignCalculator calculator = design.getTopsideCalculator();
    design.calcDesign();
    double bareWeight = calculator.calculateTotalWeight();
    double bareSpan = calculator.getSupportSpacing();

    pipe.setInsulation(TopsidePiping.InsulationType.CALCIUM_SILICATE, 0.1);
    design.calcDesign();
    // Outer diameter 0.22 m with 0.1 m insulation of 240 kg/m3
    double insulationWeight = Math.PI / 4.0 * (0.42 * 0.42 - 0.22 * 0.22) * 240.0;
    assertEquals(bareWeight + insulationWeight, calculator.calculateTotalWeight(), 1e-6);
    assertEquals(10.9, bareSpan, 0.1);
    assertEquals(9.9, calculator.getSupportSpacing(), 0.1);

    pipe.setInsulationType(TopsidePiping.InsulationType.NONE);
    design.calcDesign();
    assertEquals(bareWeight, calculator.calculateTotalWeight(), 1e-9);
  }

  @Test
  void designWithoutAStreamKeepsTheValuesSetByTheUser() {
    TopsidePiping pipe = levelPipe(new TopsidePiping("header"));
    TopsidePipingMechanicalDesign design = createDesign(pipe);
    design.getTopsideCalculator().setMassFlowRate(5.0);
    design.getTopsideCalculator().setMixtureDensity(50.0);
    design.calcDesign();
    assertEquals(5.0 / 50.0 / (Math.PI / 4.0 * 0.04), design.getTopsideCalculator().getActualVelocity(), 1e-9);
  }

  /** The Java examples in docs/process/topside_piping_design.md and docs/process/equipment/pipelines.md. */
  @Test
  void documentationExamplesRun() {
    TopsidePiping steamLine = TopsidePiping.createSteam("HP Steam", gasStream);
    assertEquals(TopsidePiping.ServiceType.STEAM, steamLine.getServiceType());
    TopsidePiping coolingLine = new TopsidePiping(TopsidePiping.ServiceType.COOLING_MEDIUM, "CM Supply", gasStream);
    assertEquals(TopsidePiping.ServiceType.COOLING_MEDIUM, coolingLine.getServiceType());

    gasHeader.setElevation(0.0);
    gasHeader.setFittings(4, 2, 1, 2); // 4 elbows of 90 degrees, 2 of 45 degrees, 1 tee, 2 valves
    gasHeader.setValveType("Ball");
    gasHeader.setNumberOfReducers(1);
    gasHeader.setInsulation(TopsidePiping.InsulationType.MINERAL_WOOL, 0.05);
    gasHeader.setAmbientTemperature(5.0); // Celsius
    gasHeader.setHeatTransferMode(PipeBeggsAndBrills.HeatTransferMode.DETAILED_U);
    gasHeader.setOuterHeatTransferCoefficient(20.0);
    gasHeader.run();
    assertEquals((4 * 30 + 2 * 16 + 40 + 5 + 2 * 3) * 0.2032, gasHeader.getEquivalentLength(), 1e-9);
    assertTrue(gasHeader.getOutletStream().getTemperature("C") < 30.0);
  }

  @Test
  void testInsulationConfiguration() {
    gasHeader.setInsulation(TopsidePiping.InsulationType.MINERAL_WOOL, 0.05);
    assertEquals(TopsidePiping.InsulationType.MINERAL_WOOL, gasHeader.getInsulationTypeEnum());
    assertEquals(0.05, gasHeader.getInsulationThickness(), 0.001);
    assertEquals(0.04, TopsidePiping.InsulationType.MINERAL_WOOL.getThermalConductivity(), 0.001);
  }

  @Test
  void testOperatingEnvelope() {
    gasHeader.setOperatingEnvelope(5.0, 100.0, -10.0, 80.0);
    assertEquals(5.0, gasHeader.getMinOperatingPressure(), 0.01);
    assertEquals(100.0, gasHeader.getMaxOperatingPressure(), 0.01);
    assertEquals(-10.0, gasHeader.getMinOperatingTemperature(), 0.01);
    assertEquals(80.0, gasHeader.getMaxOperatingTemperature(), 0.01);
  }

  @Test
  void testMechanicalDesignInitialization() {
    gasHeader.initMechanicalDesign();
    TopsidePipingMechanicalDesign design = gasHeader.getTopsideMechanicalDesign();

    assertNotNull(design);
    assertEquals("PROCESS_GAS", design.getServiceType());
  }

  @Test
  void testErosionalVelocityCalculation() {
    TopsidePipingMechanicalDesignCalculator calc = new TopsidePipingMechanicalDesignCalculator();

    // Set flow conditions
    calc.setMixtureDensity(50.0); // kg/m3
    calc.setErosionalCFactor(100.0);

    double erosionalVel = calc.calculateErosionalVelocity();
    // Ve = 100 / sqrt(50) = 14.14 m/s
    assertEquals(14.14, erosionalVel, 0.1);
  }

  @Test
  void testVelocityCheck() {
    TopsidePipingMechanicalDesignCalculator calc = new TopsidePipingMechanicalDesignCalculator();

    calc.setOuterDiameter(0.2191); // 8" OD
    calc.setNominalWallThickness(0.00823);
    calc.setMassFlowRate(2.78); // ~10,000 kg/hr
    calc.setMixtureDensity(50.0);
    calc.setLiquidFraction(0.0); // Gas only
    calc.setMaxGasVelocity(20.0);
    calc.setErosionalCFactor(100.0);

    calc.calculateActualVelocity();
    calc.calculateErosionalVelocity();
    calc.checkVelocityLimits();

    assertTrue(calc.getActualVelocity() > 0);
    assertTrue(calc.getErosionalVelocity() > 0);
    // Result depends on actual calculated velocity
  }

  @Test
  void testSupportSpacingCalculation() {
    TopsidePipingMechanicalDesignCalculator calc = new TopsidePipingMechanicalDesignCalculator();

    calc.setOuterDiameter(0.2191); // 8"
    calc.setNominalWallThickness(0.00823);
    calc.setMaterialGrade("A106-B");
    calc.setDesignTemperature(50.0);
    calc.setMixtureDensity(50.0);

    double supportSpacing = calc.calculateSupportSpacing();

    logger.info("Support spacing: " + supportSpacing);
    logger.info("Moment of inertia: " + calc.calculateMomentOfInertia());
    logger.info("Allowable stress: " + calc.getAllowableStress());

    // Typical 8" pipe: 3.7-4.5m span, but use ASME simplified method
    double asmeSpacing = calc.calculateSupportSpacingASME();
    logger.info("ASME support spacing: " + asmeSpacing);
    assertTrue(asmeSpacing > 2.0);
    assertTrue(asmeSpacing < 6.0);
  }

  @Test
  void testSupportSpacingASME() {
    TopsidePipingMechanicalDesignCalculator calc = new TopsidePipingMechanicalDesignCalculator();

    // Test various pipe sizes
    calc.setOuterDiameter(0.1143); // 4"
    assertEquals(2.7, calc.calculateSupportSpacingASME(), 0.5);

    calc.setOuterDiameter(0.2191); // 8"
    assertEquals(3.7, calc.calculateSupportSpacingASME(), 0.5);

    calc.setOuterDiameter(0.3239); // 12"
    assertEquals(4.3, calc.calculateSupportSpacingASME(), 0.5);
  }

  @Test
  void testAllowableStressCalculation() {
    TopsidePipingMechanicalDesignCalculator calc = new TopsidePipingMechanicalDesignCalculator();

    calc.setMaterialGrade("A106-B");
    calc.setDesignTemperature(20.0);
    double stress = calc.calculateAllowableStress();
    assertEquals(138.0, stress, 1.0);

    calc.setMaterialGrade("A312-TP316");
    calc.setDesignTemperature(200.0);
    stress = calc.calculateAllowableStress();
    assertEquals(103.0, stress, 5.0);
  }

  @Test
  void testThermalExpansionStress() {
    TopsidePipingMechanicalDesignCalculator calc = new TopsidePipingMechanicalDesignCalculator();

    calc.setOuterDiameter(0.2191);
    calc.setNominalWallThickness(0.00823);
    calc.setInstallationTemperature(20.0);
    calc.setOperatingTemperature(100.0);
    calc.setMaterialGrade("A106-B");
    calc.calculateAllowableStress();

    double thermalStress = calc.calculateThermalExpansionStress(50.0);

    // Thermal stress = E × α × ΔT = 207000 × 11.7e-6 × 80 ≈ 194 MPa
    assertTrue(thermalStress > 100.0);
    assertTrue(thermalStress < 250.0);

    // Check expansion loop is calculated
    assertTrue(calc.getRequiredLoopLength() > 0);
    assertTrue(calc.getFreeExpansion() > 0);
  }

  @Test
  void testSustainedStress() {
    TopsidePipingMechanicalDesignCalculator calc = new TopsidePipingMechanicalDesignCalculator();

    calc.setOuterDiameter(0.2191);
    calc.setNominalWallThickness(0.00823);
    calc.setDesignPressure(5.0); // 50 barg = 5 MPa
    calc.setMixtureDensity(50.0);
    calc.setMaterialGrade("A106-B");
    calc.setDesignTemperature(50.0);
    calc.calculateAllowableStress();

    double sustainedStress = calc.calculateSustainedStress(4.0);

    assertTrue(sustainedStress > 0);
    assertTrue(sustainedStress < calc.getAllowableStress() * 1.5);
  }

  @Test
  void testMomentOfInertia() {
    TopsidePipingMechanicalDesignCalculator calc = new TopsidePipingMechanicalDesignCalculator();

    calc.setOuterDiameter(0.2191);
    calc.setNominalWallThickness(0.00823);

    double I = calc.calculateMomentOfInertia();

    // Expected I for 8" Sch 40 ≈ 4.1e-5 m^4
    assertTrue(I > 1e-5);
    assertTrue(I < 1e-4);
  }

  @Test
  void testWindLoad() {
    TopsidePipingMechanicalDesignCalculator calc = new TopsidePipingMechanicalDesignCalculator();

    calc.setOuterDiameter(0.2191);
    calc.setInsulationThickness(0.05);

    double windLoad = calc.calculateWindLoad(25.0); // 25 m/s wind

    // F = 0.5 × 1.225 × 25² × 1.0 × 0.32 ≈ 122 N/m
    assertTrue(windLoad > 50.0);
    assertTrue(windLoad < 200.0);
  }

  @Test
  void testDesignVerification() {
    TopsidePipingMechanicalDesignCalculator calc = new TopsidePipingMechanicalDesignCalculator();

    calc.setOuterDiameter(0.2191);
    calc.setNominalWallThickness(0.00823);
    calc.setDesignPressure(5.0);
    calc.setDesignTemperature(80.0);
    calc.setMassFlowRate(2.78);
    calc.setMixtureDensity(50.0);
    calc.setLiquidFraction(0.0);
    calc.setMaterialGrade("A106-B");

    calc.performDesignVerification();

    // Should pass for reasonable design
    assertTrue(calc.getSupportSpacing() > 0);
    assertTrue(calc.getAllowableStress() > 0);
  }

  @Test
  void testJsonOutput() {
    gasHeader.setOperatingEnvelope(5.0, 100.0, -10.0, 80.0);
    gasHeader.setFittings(4, 2, 1, 2);
    gasHeader.initMechanicalDesign();

    TopsidePipingMechanicalDesign design = gasHeader.getTopsideMechanicalDesign();
    design.setMaxOperationPressure(100.0);
    design.setMaxOperationTemperature(80.0 + 273.15);
    design.setMaterialGrade("A106-B");
    design.setDesignStandardCode("ASME-B31.3");

    // Run calculations
    design.calcDesign();

    // Get JSON
    String json = design.toJson();

    assertNotNull(json);
    assertTrue(json.contains("serviceType"));
    assertTrue(json.contains("PROCESS_GAS"));
    assertTrue(json.contains("velocityAnalysis") || json.contains("calculatorResults"));
  }

  @Test
  void testCalculatorJsonOutput() {
    TopsidePipingMechanicalDesignCalculator calc = new TopsidePipingMechanicalDesignCalculator();

    calc.setOuterDiameter(0.2191);
    calc.setNominalWallThickness(0.00823);
    calc.setDesignPressure(5.0);
    calc.setDesignTemperature(80.0);
    calc.setMassFlowRate(2.78);
    calc.setMixtureDensity(50.0);
    calc.setMaterialGrade("A106-B");

    calc.performDesignVerification();

    String json = calc.toJson();

    assertNotNull(json);
    assertTrue(json.contains("velocityAnalysis"));
    assertTrue(json.contains("supportAnalysis"));
    assertTrue(json.contains("stressAnalysis"));
    assertTrue(json.contains("thermalExpansion"));
  }

  @Test
  void testPipelineRun() {
    // Set required parameters for Beggs and Brills calculation
    gasHeader.setDiameter(0.2032); // 8 inch in meters
    gasHeader.setElevation(0.0);
    gasHeader.setAngle(0.0);
    gasHeader.run();

    // Check that the pipe ran successfully
    assertNotNull(gasHeader.getOutletStream());
    assertTrue(gasHeader.getOutletPressure() > 0);
  }

  @Test
  void testFullDesignWorkflow() {
    // Complete workflow test
    gasHeader.setOperatingEnvelope(5.0, 80.0, -10.0, 60.0);
    gasHeader.setFittings(4, 2, 1, 2);
    gasHeader.setInsulation(TopsidePiping.InsulationType.MINERAL_WOOL, 0.05);
    gasHeader.setFlangeRating(300);

    // Set required parameters for Beggs and Brills calculation
    gasHeader.setDiameter(0.2032); // 8 inch in meters
    gasHeader.setElevation(0.0);
    gasHeader.setAngle(0.0);
    gasHeader.run();

    // Initialize and configure mechanical design
    TopsidePipingMechanicalDesign design = gasHeader.getTopsideMechanicalDesign();
    design.setMaxOperationPressure(80.0);
    design.setMaxOperationTemperature(60.0 + 273.15);
    design.setMaterialGrade("A106-B");
    design.setDesignStandardCode("ASME-B31.3");
    design.setCompanySpecificDesignStandards("Equinor");

    // Read specifications and calculate
    design.readDesignSpecifications();
    design.calcDesign();

    // Verify results
    TopsidePipingMechanicalDesignCalculator calc = design.getTopsideCalculator();
    assertNotNull(calc);
    assertTrue(calc.getSupportSpacing() > 0);
    assertTrue(calc.getAllowableStress() > 0);

    // Get JSON report
    String json = design.toJson();
    assertNotNull(json);
    assertTrue(json.length() > 100);
  }
}

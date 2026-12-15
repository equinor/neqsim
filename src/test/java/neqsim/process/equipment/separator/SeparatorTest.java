package neqsim.process.equipment.separator;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.measurementdevice.LevelTransmitter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/**
 * @author ESOL
 */
class SeparatorTest extends neqsim.NeqSimTest {
  static neqsim.thermo.system.SystemInterface testSystem = null;
  double pressure_inlet = 55.0;
  double temperature_inlet = 35.0;
  double gasFlowRate = 5.0;
  ProcessSystem processOps = null;
  Separator sep = null;

  /**
   * @throws java.lang.Exception
   */
  @BeforeEach
  public void setUpBeforeClass() {
    testSystem = new SystemSrkCPAstatoil(298.0, 10.0);
    testSystem.addComponent("methane", 100.0);
    testSystem.addComponent("ethane", 10.0);
    testSystem.addComponent("nC10", 10.0);
    testSystem.addComponent("water", 10.0);
    testSystem.setMixingRule(10);
    testSystem.setMultiPhaseCheck(true);

    StreamInterface inletStream = new Stream("inlet stream", testSystem);
    inletStream.setPressure(pressure_inlet, "bara");
    inletStream.setTemperature(temperature_inlet, "C");
    inletStream.setFlowRate(gasFlowRate, "MSm3/day");

    sep = new Separator("inlet separator");
    sep.setInletStream(inletStream);

    processOps = new ProcessSystem();
    processOps.add(inletStream);
    processOps.add(sep);
  }

  @Test
  public void testFlow() {
    LevelTransmitter lt = new LevelTransmitter("levelTransmitter", sep);
    Assertions.assertEquals(0.5, lt.getMeasuredValue(), 1e-12);
    ((StreamInterface) processOps.getUnit("inlet stream")).setFlowRate(0.01, "MSm3/day");
    processOps.run();
    Assertions.assertEquals(0.5, lt.getMeasuredValue(), 1e-12);
    Assertions.assertEquals(lt.getMeasuredValue() * 100, lt.getMeasuredPercentValue(), 1e-12);
  }

  /** Regression test for GitHub issue #3445. */
  @Test
  void testPressureDropChangeRecalculatesUnchangedInlet() {
    SystemInterface fluid = new neqsim.thermo.system.SystemSrkEos(298.15, 1.9);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("ethane", 0.1);
    fluid.setMixingRule("classic");

    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(15000.0, "kg/hr");
    feed.setPressure(1.9, "bara");
    feed.setTemperature(25.0, "C");

    Separator separator = new Separator("separator", feed);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(separator);

    separator.setPressureDrop(0.3);
    process.run();
    Assertions.assertEquals(1.6, separator.getGasOutStream().getPressure("bara"), 1.0e-10);

    separator.setPressureDrop(0.8);
    process.run();
    Assertions.assertEquals(1.1, separator.getGasOutStream().getPressure("bara"), 1.0e-10);
  }

  @Test
  void testEntropyProductionUsesEntropyUnitOnlyForResult() {
    ((StreamInterface) processOps.getUnit("inlet stream")).setFlowRate(1.0, "MSm3/day");
    processOps.run();

    double separatorEntropyProduction = Assertions.assertDoesNotThrow(() -> sep.getEntropyProduction("J/K"));
    double processEntropyProduction = Assertions.assertDoesNotThrow(() -> processOps.getEntropyProduction("J/K"));

    Assertions.assertTrue(Double.isFinite(separatorEntropyProduction));
    Assertions.assertTrue(Double.isFinite(processEntropyProduction));
    Assertions.assertEquals(separatorEntropyProduction, processEntropyProduction, 1e-12);
  }

  @Test
  public void testOnePhase() {
    ((StreamInterface) processOps.getUnit("inlet stream")).setFlowRate(1.0, "MSm3/day");
    ((StreamInterface) processOps.getUnit("inlet stream")).getFluid()
        .setMolarComposition(new double[] {1.0, 0.0, 0.0, 0.0});

    processOps.run();
  }

  @Test
  public void testSimpleSeparator() {
    neqsim.thermo.system.SystemSrkEos fluid1 = new neqsim.thermo.system.SystemSrkEos(280.0, 10.0);
    fluid1.addComponent("water", 2.7);
    fluid1.addComponent("nitrogen", 0.7);
    fluid1.addComponent("CO2", 2.1);
    fluid1.addComponent("methane", 70.0);
    fluid1.addComponent("ethane", 10.0);
    fluid1.addComponent("propane", 5.0);
    fluid1.addComponent("i-butane", 3.0);
    fluid1.addComponent("n-butane", 2.0);
    fluid1.addComponent("i-pentane", 1.0);
    fluid1.addComponent("n-pentane", 1.0);
    fluid1.addTBPfraction("C6", 1.49985, 86.3 / 1000.0, 0.7432);
    fluid1.addTBPfraction("C7", 0.49985, 103.3 / 1000.0, 0.76432);
    fluid1.addTBPfraction("C8", 0.39985, 125.0 / 1000.0, 0.78432);
    fluid1.addTBPfraction("C9", 0.49985, 145.0 / 1000.0, 0.79432);
    fluid1.addTBPfraction("C10", 0.149985, 165.0 / 1000.0, 0.81);
    fluid1.setMixingRule(2);
    fluid1.setMultiPhaseCheck(true);
    fluid1.setTemperature(55.0, "C");
    fluid1.setPressure(55.0, "bara");

    Stream feedStream = new Stream("feed fluid", fluid1);
    Separator separator1 = new Separator("sep1", feedStream);

    processOps = new ProcessSystem();
    processOps.add(feedStream);
    processOps.add(separator1);
    processOps.run();

    Assertions.assertEquals(0.06976026260, feedStream.getFluid().getPhase(PhaseType.OIL).getBeta(), 1e-5);

    Assertions.assertEquals(0.06976026260, separator1.getFluid().getPhase(PhaseType.OIL).getBeta(), 1e-5);
  }

  @Test
  void testSeparatorEntrainmentTransfersExpectedMoles() {
    double oilToGasFraction = 0.1;
    double waterToGasFraction = 0.05;
    double gasToLiquidFraction = 0.08;

    Stream baseFeed = createEntrainmentFeed("baseFeed");
    Separator baselineSeparator = new Separator("baseline separator", baseFeed);
    baselineSeparator.run();

    double baseGasMoles = getPhaseMoles(baselineSeparator.getGasOutStream(), "gas");
    double baseOilMoles = getPhaseMoles(baselineSeparator.getLiquidOutStream(), "oil");
    double baseWaterMoles = getPhaseMoles(baselineSeparator.getLiquidOutStream(), "aqueous");
    Assertions.assertTrue(baseGasMoles > 0.0, "Baseline separator should yield gas phase");
    Assertions.assertTrue(baseOilMoles > 0.0, "Baseline separator should yield oil phase");
    Assertions.assertTrue(baseWaterMoles > 0.0, "Baseline separator should yield aqueous phase");

    Stream expectedFeed = createEntrainmentFeed("expectedFeed");
    SystemInterface expectedSystem = applyEntrainment(expectedFeed.getFluid(), oilToGasFraction, waterToGasFraction,
        gasToLiquidFraction);

    Stream expectedGasStream = new Stream("expectedGas");
    expectedGasStream.setThermoSystemFromPhase(expectedSystem, "gas");
    expectedGasStream.run();

    Stream expectedLiquidStream = new Stream("expectedLiquid");
    expectedLiquidStream.setThermoSystemFromPhase(expectedSystem, "liquid");
    expectedLiquidStream.run();

    double expectedGasMoles = getPhaseMoles(expectedGasStream, "gas");
    double expectedOilMoles = getPhaseMoles(expectedLiquidStream, "oil");
    double expectedWaterMoles = getPhaseMoles(expectedLiquidStream, "aqueous");
    double expectedGasInLiquidMoles = getPhaseMoles(expectedLiquidStream, "gas");

    Stream entrainmentFeed = createEntrainmentFeed("entrainmentFeed");
    Separator entrainmentSeparator = new Separator("entrainment separator", entrainmentFeed);
    entrainmentSeparator.setEntrainment(oilToGasFraction, "mole", "feed", "oil", "gas");
    entrainmentSeparator.setEntrainment(waterToGasFraction, "mole", "feed", "aqueous", "gas");
    entrainmentSeparator.setEntrainment(gasToLiquidFraction, "mole", "feed", "gas", "liquid");
    entrainmentSeparator.run();

    double toleranceGas = Math.max(1e-8, Math.abs(expectedGasMoles) * 1e-6);
    double toleranceLiquid = Math.max(1e-8, Math.abs(expectedOilMoles + expectedWaterMoles) * 1e-6);
    double toleranceGasInLiquid = Math.max(1e-8, Math.abs(expectedGasInLiquidMoles) * 1e-6);

    Assertions.assertEquals(expectedGasMoles, getPhaseMoles(entrainmentSeparator.getGasOutStream(), "gas"),
        toleranceGas);
    Assertions.assertEquals(expectedOilMoles, getPhaseMoles(entrainmentSeparator.getLiquidOutStream(), "oil"),
        toleranceLiquid);
    Assertions.assertEquals(expectedWaterMoles, getPhaseMoles(entrainmentSeparator.getLiquidOutStream(), "aqueous"),
        toleranceLiquid);
    Assertions.assertEquals(expectedGasInLiquidMoles, getPhaseMoles(entrainmentSeparator.getLiquidOutStream(), "gas"),
        toleranceGasInLiquid);
  }

  @Test
  void testSeparatorWithoutEntrainmentMatchesBaseline() {
    Stream baselineFeed = createEntrainmentFeed("baselineFeed");
    Separator baselineSeparator = new Separator("baseline separator", baselineFeed);
    baselineSeparator.run();

    Stream zeroEntrainmentFeed = createEntrainmentFeed("zeroEntrainmentFeed");
    Separator zeroEntrainmentSeparator = new Separator("zero entrainment separator", zeroEntrainmentFeed);
    zeroEntrainmentSeparator.setEntrainment(0.0, "mole", "feed", "oil", "gas");
    zeroEntrainmentSeparator.setEntrainment(0.0, "mole", "feed", "aqueous", "gas");
    zeroEntrainmentSeparator.setEntrainment(0.0, "mole", "feed", "gas", "liquid");
    zeroEntrainmentSeparator.run();

    double tolerance = 1e-8;

    Assertions.assertEquals(getPhaseMoles(baselineSeparator.getGasOutStream(), "gas"),
        getPhaseMoles(zeroEntrainmentSeparator.getGasOutStream(), "gas"), tolerance);
    Assertions.assertEquals(getPhaseMoles(baselineSeparator.getLiquidOutStream(), "oil"),
        getPhaseMoles(zeroEntrainmentSeparator.getLiquidOutStream(), "oil"), tolerance);
    Assertions.assertEquals(getPhaseMoles(baselineSeparator.getLiquidOutStream(), "aqueous"),
        getPhaseMoles(zeroEntrainmentSeparator.getLiquidOutStream(), "aqueous"), tolerance);
  }

  private Stream createEntrainmentFeed(String name) {
    neqsim.thermo.system.SystemSrkCPAstatoil fluid = new neqsim.thermo.system.SystemSrkCPAstatoil(273.15 + 42.0, 10.00);
    fluid.addComponent("methane", 72.3870849609375);
    fluid.addComponent("n-heptane", 13.90587639808655);
    fluid.addComponent("water", 40.0);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);

    Stream feed = new Stream(name, fluid);
    feed.setTemperature(72.6675872802734, "C");
    feed.setPressure(10.6767892837524, "bara");
    feed.setFlowRate(721.3143271348611, "kg/hr");
    feed.run();
    return feed;
  }

  private double getPhaseMoles(StreamInterface stream, String phaseType) {
    if (!stream.getFluid().hasPhaseType(phaseType)) {
      return 0.0;
    }
    return stream.getFluid().getPhase(phaseType).getNumberOfMolesInPhase();
  }

  private SystemInterface applyEntrainment(SystemInterface baseFluid, double oilToGasFraction,
      double waterToGasFraction, double gasToLiquidFraction) {
    SystemInterface workingFluid = baseFluid.clone();

    workingFluid.addPhaseFractionToPhase(oilToGasFraction, "mole", "feed", "oil", "gas");
    workingFluid.addPhaseFractionToPhase(waterToGasFraction, "mole", "feed", "aqueous", "gas");

    if (workingFluid.hasPhaseType("liquid")) {
      workingFluid.addPhaseFractionToPhase(gasToLiquidFraction, "mole", "feed", "gas", "liquid");
    } else if (workingFluid.hasPhaseType("oil") && workingFluid.hasPhaseType("aqueous")) {
      double oilMoles = workingFluid.getPhase("oil").getNumberOfMolesInPhase();
      double waterMoles = workingFluid.getPhase("aqueous").getNumberOfMolesInPhase();
      double liquidTotal = oilMoles + waterMoles;
      if (liquidTotal > 0.0) {
        double oilShare = oilMoles / liquidTotal;
        double waterShare = waterMoles / liquidTotal;
        workingFluid.addPhaseFractionToPhase(gasToLiquidFraction * oilShare, "mole", "feed", "gas", "oil");
        workingFluid.addPhaseFractionToPhase(gasToLiquidFraction * waterShare, "mole", "feed", "gas", "aqueous");
      }
    } else if (workingFluid.hasPhaseType("oil")) {
      workingFluid.addPhaseFractionToPhase(gasToLiquidFraction, "mole", "feed", "gas", "oil");
    } else if (workingFluid.hasPhaseType("aqueous")) {
      workingFluid.addPhaseFractionToPhase(gasToLiquidFraction, "mole", "feed", "gas", "aqueous");
    }

    return workingFluid;
  }

  /**
   * Test the Builder pattern for creating separators.
   */
  @Test
  void testBuilderPattern() {
    neqsim.thermo.system.SystemSrkEos fluid = new neqsim.thermo.system.SystemSrkEos(300.0, 50.0);
    fluid.addComponent("methane", 70.0);
    fluid.addComponent("ethane", 10.0);
    fluid.addComponent("n-heptane", 15.0);
    fluid.addComponent("water", 5.0);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);

    Stream feed = new Stream("feed", fluid);
    feed.setTemperature(40.0, "C");
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();

    Separator sep = Separator.builder("V-100").inletStream(feed).horizontal().length(6.0).diameter(2.0).liquidLevel(1.0)
        .pressureDrop(0.1).efficiency(0.98).build();

    sep.run();

    Assertions.assertEquals("V-100", sep.getName());
    Assertions.assertEquals(6.0, sep.getSeparatorLength(), 0.001);
    Assertions.assertEquals(2.0, sep.getInternalDiameter(), 0.001);
    Assertions.assertEquals(0.98, sep.getEfficiency(), 0.001);
    // Verify separation occurred
    Assertions.assertNotNull(sep.getGasOutStream());
    Assertions.assertNotNull(sep.getLiquidOutStream());
  }

  /**
   * Test the Builder pattern with vertical orientation.
   */
  @Test
  void testBuilderVerticalSeparator() {
    neqsim.thermo.system.SystemSrkEos fluid = new neqsim.thermo.system.SystemSrkEos(300.0, 30.0);
    fluid.addComponent("methane", 80.0);
    fluid.addComponent("n-pentane", 20.0);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);

    Stream feed = new Stream("feed", fluid);
    feed.setTemperature(25.0, "C");
    feed.setFlowRate(500.0, "kg/hr");
    feed.run();

    Separator sep = Separator.builder("V-101").inletStream(feed).vertical().length(4.0).diameter(1.5)
        .designLiquidLevelFraction(0.6).build();

    sep.run();

    Assertions.assertEquals("V-101", sep.getName());
    Assertions.assertEquals("vertical", sep.getOrientation());
    Assertions.assertEquals(4.0, sep.getSeparatorLength(), 0.001);
  }

  /**
   * Test the Builder pattern with entrainment specifications.
   */
  @Test
  void testBuilderWithEntrainment() {
    neqsim.thermo.system.SystemSrkEos fluid = new neqsim.thermo.system.SystemSrkEos(300.0, 40.0);
    fluid.addComponent("methane", 60.0);
    fluid.addComponent("n-hexane", 30.0);
    fluid.addComponent("water", 10.0);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);

    Stream feed = new Stream("feed", fluid);
    feed.setTemperature(35.0, "C");
    feed.setFlowRate(800.0, "kg/hr");
    feed.run();

    Separator sep = Separator.builder("V-102").inletStream(feed).horizontal().length(5.0).diameter(1.8)
        .oilInGas(0.001, "mole").waterInGas(0.0005, "mole").gasInLiquid(0.002, "mole").build();

    sep.run();

    Assertions.assertEquals("V-102", sep.getName());
    // Verify streams are created
    Assertions.assertTrue(sep.getGasOutStream().getFlowRate("kg/hr") > 0);
  }

  /**
   * Test that GasScrubber reports meaningful utilization with minimum setup. Only internal diameter is required beyond
   * the default constructor settings.
   */
  @Test
  void testGasScrubberUtilizationMinimumSetup() {
    // Two-phase feed (gas + liquid)
    neqsim.thermo.system.SystemSrkEos fluid = new neqsim.thermo.system.SystemSrkEos(300.0, 50.0);
    fluid.addComponent("methane", 90.0);
    fluid.addComponent("ethane", 5.0);
    fluid.addComponent("n-hexane", 5.0);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);

    Stream feed = new Stream("feed", fluid);
    feed.setTemperature(30.0, "C");
    feed.setFlowRate(50000.0, "kg/hr");

    // Minimum setup: just set internal diameter
    GasScrubber scrubber = new GasScrubber("inlet scrubber", feed);
    scrubber.setInternalDiameter(1.2);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(scrubber);
    process.run();

    double utilization = scrubber.getCapacityUtilization();
    // Should be a valid number between 0 and some positive value
    Assertions.assertFalse(Double.isNaN(utilization), "Utilization should not be NaN with diameter set");
    Assertions.assertTrue(utilization > 0.0, "Utilization should be > 0 for gas flow, got: " + utilization);
    Assertions.assertTrue(utilization < 10.0, "Utilization should be reasonable, got: " + utilization);

    // Verify orientation is vertical
    Assertions.assertEquals("vertical", scrubber.getOrientation());

    // Verify the gas load factor is computed
    double kFactor = scrubber.getGasLoadFactor();
    Assertions.assertTrue(kFactor > 0, "Gas load factor should be > 0, got: " + kFactor);
  }

  /**
   * Test that GasScrubber reports utilization even with dry gas (no liquid phase).
   */
  @Test
  void testGasScrubberUtilizationDryGas() {
    // Pure gas feed - no liquid
    neqsim.thermo.system.SystemSrkEos fluid = new neqsim.thermo.system.SystemSrkEos(300.0, 50.0);
    fluid.addComponent("methane", 95.0);
    fluid.addComponent("ethane", 5.0);
    fluid.setMixingRule(2);

    Stream feed = new Stream("feed", fluid);
    feed.setTemperature(30.0, "C");
    feed.setFlowRate(50000.0, "kg/hr");

    GasScrubber scrubber = new GasScrubber("dry gas scrubber", feed);
    scrubber.setInternalDiameter(1.0);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(scrubber);
    process.run();

    // Should still get utilization even with no liquid
    double utilization = scrubber.getCapacityUtilization();
    Assertions.assertFalse(Double.isNaN(utilization), "Dry gas utilization should not be NaN");
    Assertions.assertTrue(utilization > 0.0, "Dry gas utilization should be > 0, got: " + utilization);
  }

  /**
   * Regression: a near-dry / gas-like second phase must not blow up getGasLoadFactor. A high-pressure gas with a trace
   * of heavy ends can produce a second phase whose density is close to the gas density; without a guard the
   * Souders-Brown denominator collapses and K explodes. The guard falls back to a default liquid density so K stays
   * bounded and finite.
   */
  @Test
  void testGasLoadFactorBoundedForNearDryScrubber() {
    neqsim.thermo.system.SystemSrkEos fluid = new neqsim.thermo.system.SystemSrkEos(273.15 + 25.0, 90.0);
    fluid.addComponent("methane", 96.0);
    fluid.addComponent("ethane", 3.0);
    fluid.addComponent("n-heptane", 0.05);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);

    Stream feed = new Stream("feed", fluid);
    feed.setTemperature(25.0, "C");
    feed.setPressure(90.0, "bara");
    feed.setFlowRate(400000.0, "kg/hr");

    GasScrubber scrubber = new GasScrubber("near-dry scrubber", feed);
    scrubber.setInternalDiameter(3.0);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(scrubber);
    process.run();

    double kFactor = scrubber.getGasLoadFactor();
    Assertions.assertFalse(Double.isNaN(kFactor), "Gas load factor should not be NaN");
    Assertions.assertFalse(Double.isInfinite(kFactor), "Gas load factor should not be infinite");
    Assertions.assertTrue(kFactor > 0.0 && kFactor < 1.0,
        "Near-dry gas load factor should be bounded (0 < K < 1 m/s), got: " + kFactor);
  }

  /**
   * A horizontal separator derates the gas area by the design liquid level, so for the same vessel and flow its gas
   * load factor is higher than the vertical (full-area) value. Verifies orientation drives getGasLoadFactor.
   */
  @Test
  void testGasLoadFactorOrientation() {
    neqsim.thermo.system.SystemSrkEos fluid = new neqsim.thermo.system.SystemSrkEos(273.15 + 25.0, 80.0);
    fluid.addComponent("methane", 90.0);
    fluid.addComponent("ethane", 6.0);
    fluid.addComponent("n-heptane", 4.0);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);

    Stream feed = new Stream("feed", fluid);
    feed.setTemperature(25.0, "C");
    feed.setPressure(80.0, "bara");
    feed.setFlowRate(300000.0, "kg/hr");

    Separator sepVert = new Separator("vertical sep", feed);
    sepVert.setInternalDiameter(3.0);
    sepVert.setOrientation("vertical");
    ProcessSystem p1 = new ProcessSystem();
    p1.add(feed);
    p1.add(sepVert);
    p1.run();
    double kVertical = sepVert.getGasLoadFactor();

    Separator sepHoriz = new Separator("horizontal sep", feed);
    sepHoriz.setInternalDiameter(3.0);
    sepHoriz.setOrientation("horizontal");
    ProcessSystem p2 = new ProcessSystem();
    p2.add(feed);
    p2.add(sepHoriz);
    p2.run();
    double kHorizontal = sepHoriz.getGasLoadFactor();

    Assertions.assertTrue(kVertical > 0.0 && kHorizontal > 0.0, "Both K-factors should be positive");
    Assertions.assertTrue(kHorizontal > kVertical, "Horizontal K (" + kHorizontal + ") should exceed vertical K ("
        + kVertical + ") because the gas area is derated by the design liquid level");
  }

  /**
   * Regression for GitHub issue #3154: vertical separator design capacity uses the full vessel cross-section and is
   * independent of the horizontal liquid-area fraction.
   */
  @Test
  void testVerticalDesignCapacityUsesFullCrossSection() {
    neqsim.thermo.system.SystemSrkEos fluid = new neqsim.thermo.system.SystemSrkEos(300.0, 50.0);
    fluid.addComponent("methane", 95.0);
    fluid.addComponent("ethane", 5.0);
    fluid.setMixingRule(2);

    Stream feed = new Stream("capacity feed", fluid);
    feed.setTemperature(30.0, "C");
    feed.setFlowRate(50000.0, "kg/hr");
    Separator vertical = new Separator("vertical capacity separator", feed);
    vertical.setInternalDiameter(3.0);
    vertical.setOrientation("vertical");
    vertical.setDesignLiquidLevelFraction(0.8);
    ProcessSystem verticalProcess = new ProcessSystem();
    verticalProcess.add(feed);
    verticalProcess.add(vertical);
    verticalProcess.run();

    double capacityAtHighLiquidFraction = vertical.getMaxAllowableGasFlowRate();
    vertical.setDesignLiquidLevelFraction(0.2);
    double capacityAtLowLiquidFraction = vertical.getMaxAllowableGasFlowRate();

    Assertions.assertEquals(capacityAtHighLiquidFraction, capacityAtLowLiquidFraction,
        capacityAtHighLiquidFraction * 1.0e-12);

    vertical.setDesignLiquidLevelFraction(0.8);
    Stream horizontalFeed = new Stream("horizontal capacity feed", fluid.clone());
    horizontalFeed.setTemperature(30.0, "C");
    horizontalFeed.setFlowRate(50000.0, "kg/hr");
    Separator horizontal = new Separator("horizontal capacity separator", horizontalFeed);
    horizontal.setInternalDiameter(3.0);
    horizontal.setOrientation("horizontal");
    horizontal.setDesignLiquidLevelFraction(0.8);
    ProcessSystem horizontalProcess = new ProcessSystem();
    horizontalProcess.add(horizontalFeed);
    horizontalProcess.add(horizontal);
    horizontalProcess.run();

    Assertions.assertEquals(5.0, vertical.getMaxAllowableGasFlowRate() / horizontal.getMaxAllowableGasFlowRate(),
        1.0e-10);

    SeparatorCapacityAssessment assessment = vertical.getCapacityAssessment("Issue #3154 design basis");
    Assertions.assertEquals(SeparatorCapacityAssessment.Status.FEASIBLE, assessment.getStatus());
    Assertions.assertEquals(Math.PI * 3.0 * 3.0 / 4.0, assessment.getGasAreaM2(), 1.0e-12);
    Assertions.assertTrue(Double.isFinite(assessment.getUtilization()));
    Assertions.assertTrue(assessment.toJson().contains("Issue #3154 design basis"));

    double mechanicalLimit = assessment.getSoudersBrownMaximumGasFlowM3PerS() * 0.8;
    vertical.getMechanicalDesign().setMaxDesignGassVolumeFlow(mechanicalLimit * 3600.0);
    SeparatorCapacityAssessment mechanicallyLimited = vertical
        .getCapacityAssessment("Issue #3154 mechanical design basis");
    Assertions.assertEquals("mechanicalDesign", mechanicallyLimited.getDesignBasisSource());
    Assertions.assertEquals("mechanicalDesignGasFlow", mechanicallyLimited.getGoverningCapacityBasis());
    Assertions.assertEquals(mechanicalLimit, mechanicallyLimited.getMaximumGasFlowM3PerS(), mechanicalLimit * 1.0e-12);
    Assertions.assertEquals(mechanicalLimit, mechanicallyLimited.getMechanicalDesignMaximumGasFlowM3PerS(),
        mechanicalLimit * 1.0e-12);

    SeparatorCapacityAssessment missingProvenance = vertical.getCapacityAssessment(" ");
    Assertions.assertEquals(SeparatorCapacityAssessment.Status.UNASSESSED, missingProvenance.getStatus());
    Assertions.assertFalse(missingProvenance.isFeasible());
  }

  /** The operating level is a height fraction, whereas the design input is an area fraction. */
  @Test
  void horizontalRatingFollowsExplicitHeight() {
    SystemInterface fluid = new neqsim.thermo.system.SystemSrkEos(343.15, 60.0);
    fluid.addComponent("methane", 55.0);
    fluid.addComponent("nC10", 20.0);
    fluid.addComponent("water", 20.0);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("wellstream", fluid);
    feed.setFlowRate(400000.0, "kg/hr");
    feed.run();
    ThreePhaseSeparator vessel = new ThreePhaseSeparator("HP", feed);
    vessel.setOrientation("horizontal");
    vessel.setInternalDiameter(2.8);
    vessel.setSeparatorLength(11.2);
    vessel.setDesignLiquidLevelFraction(0.8);
    vessel.run();
    double area = Math.PI * 1.4 * 1.4;
    double gas = vessel.getThermoSystem().getPhase("gas").getFlowRate("m3/sec");
    double oil = vessel.getThermoSystem().getPhase("oil").getFlowRate("m3/hr") / 60.0;
    double water = vessel.getThermoSystem().getPhase("aqueous").getFlowRate("m3/hr") / 60.0;
    Assertions.assertEquals(gas / (0.2 * area), vessel.getGasSuperficialVelocity(), 1e-8);
    Separator built = Separator.builder("Default area").inletStream(feed).diameter(2.8).length(11.2)
        .designLiquidLevelFraction(0.8).build();
    built.run();
    Assertions.assertEquals(0.2 * area, built.gasAreaForRating(), 1e-9);
    Separator.TransientState initial = vessel.captureTransientStepState();
    double hllRating = vessel.calcKValueAtHLL();
    double previousTime = 0.0;
    for (double fraction : new double[] {0.3, 0.5, 0.7}) {
      vessel.setLiquidLevel(fraction);
      vessel.run();
      double height = 2.8 * fraction;
      double liquidArea = Separator.calcSegmentArea(2.8, height);
      double gasArea = area - liquidArea;
      Assertions.assertEquals(gas / gasArea, vessel.getGasSuperficialVelocity(), 1e-8);
      Assertions.assertEquals(vessel.calcKValue(height), vessel.getGasLoadFactor(), 1e-9);
      Assertions.assertEquals(gasArea, vessel.getCapacityAssessment("test").getGasAreaM2(), 1e-8);
      Assertions.assertEquals(gasArea * vessel.getMaxAllowableGasVelocity(), vessel.getMaxAllowableGasFlowRate(), 1e-8);
      Assertions.assertEquals(hllRating, vessel.calcKValueAtHLL(), 1e-9);
      Assertions.assertTrue(vessel.calcOilRetentionTime() > previousTime);
      previousTime = vessel.calcOilRetentionTime();
      Assertions.assertEquals(liquidArea * 11.2 * 0.82, oil * previousTime + water * vessel.calcWaterRetentionTime(),
          1e-6);
    }
    Assertions.assertEquals(hllRating, vessel.getGasLoadFactor(), 1e-9);
    vessel.setLiquidLevel(0.10);
    Assertions.assertEquals(0.0, vessel.calcOilRetentionTime(), 1e-10);
    Assertions.assertEquals(Separator.calcSegmentArea(2.8, 0.28) * 11.2 * 0.82 / water, vessel.calcWaterRetentionTime(),
        1e-7);
    vessel.setLiquidLevel(0.0);
    Assertions.assertEquals(0.0, vessel.calcWaterRetentionTime(), 1e-10);
    vessel.restoreTransientStepState(initial);
    Assertions.assertEquals(0.2 * area, vessel.gasAreaForRating(), 1e-9);
    vessel.setOrientation("vertical");
    vessel.setLiquidLevel(0.7);
    Assertions.assertEquals(gas / area, vessel.getGasSuperficialVelocity(), 1e-8);
  }
}

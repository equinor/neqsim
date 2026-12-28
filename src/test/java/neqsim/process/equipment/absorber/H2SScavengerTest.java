package neqsim.process.equipment.absorber;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.absorber.H2SScavenger.ScavengerType;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Test class for H2SScavenger unit operation.
 *
 * @author ESOL
 */
public class H2SScavengerTest extends neqsim.NeqSimTest {
  private static final Logger logger = LogManager.getLogger(H2SScavengerTest.class);
  private SystemInterface sourGas;
  private Stream feedStream;

  @BeforeEach
  void setUp() {
    // Create a sour gas with H2S
    sourGas = new SystemSrkEos(273.15 + 40.0, 50.0); // 40°C, 50 bara

    // Typical sour gas composition
    sourGas.addComponent("methane", 0.85);
    sourGas.addComponent("ethane", 0.05);
    sourGas.addComponent("propane", 0.02);
    sourGas.addComponent("CO2", 0.02);
    sourGas.addComponent("H2S", 0.005); // 5000 ppm H2S
    sourGas.addComponent("nitrogen", 0.055);

    sourGas.setMixingRule("classic");
    sourGas.setMultiPhaseCheck(true);

    feedStream = new Stream("Sour Gas Feed", sourGas);
    feedStream.setFlowRate(100000.0, "Sm3/day"); // 100 MSm3/d
    feedStream.run();
  }

  @Test
  @DisplayName("Test basic H2S removal with triazine scavenger")
  void testTriazineScavenger() {
    H2SScavenger scavenger = new H2SScavenger("H2S Scavenger", feedStream);
    scavenger.setScavengerType(ScavengerType.TRIAZINE);
    scavenger.setScavengerInjectionRate(50.0, "l/hr");
    scavenger.setScavengerConcentration(0.5); // 50% active

    scavenger.run();

    logger.info("=== Triazine Scavenger Test ===");
    logger.info("Inlet H2S: " + scavenger.getInletH2SConcentration() + " ppm");
    logger.info("Outlet H2S: " + scavenger.getOutletH2SConcentration() + " ppm");
    logger.info("Removal Efficiency: " + scavenger.getH2SRemovalEfficiencyPercent() + "%");
    logger.info("H2S Removed: " + scavenger.getH2SRemoved("kg/hr") + " kg/hr");
    logger.info(scavenger.getPerformanceSummary());

    // Verify H2S was removed
    assertTrue(scavenger.getOutletH2SConcentration() < scavenger.getInletH2SConcentration(),
        "Outlet H2S should be less than inlet");
    assertTrue(scavenger.getH2SRemovalEfficiency() > 0, "Removal efficiency should be positive");
    assertTrue(scavenger.getH2SRemoved("kg/hr") > 0, "H2S removed should be positive");
  }

  @Test
  @DisplayName("Test different scavenger types")
  void testDifferentScavengerTypes() {
    for (ScavengerType type : ScavengerType.values()) {
      H2SScavenger scavenger = new H2SScavenger("Scavenger " + type, feedStream);
      scavenger.setScavengerType(type);
      scavenger.setScavengerInjectionRate(100.0, "l/hr");
      scavenger.setScavengerConcentration(0.5);

      scavenger.run();

      logger.info("\n=== " + type.getDisplayName() + " ===");
      logger.info("Base Stoichiometry: " + type.getBaseStoichiometry() + " lb/lb H2S");
      logger.info("Base Efficiency: " + (type.getBaseEfficiency() * 100) + "%");
      logger.info("Achieved Efficiency: " + scavenger.getH2SRemovalEfficiencyPercent() + "%");
      logger.info("Outlet H2S: " + String.format("%.1f", scavenger.getOutletH2SConcentration()) + " ppm");

      assertTrue(scavenger.getH2SRemovalEfficiency() >= 0, "Efficiency should be non-negative");
      assertTrue(scavenger.getH2SRemovalEfficiency() <= 1, "Efficiency should not exceed 100%");
    }
  }

  /**
   * Make a gas with 100 ppm H2S at 40 C and 50 bara, with or without oil.
   *
   * @param oilMoles moles of n-decane per mole of gas
   * @return solved stream of 1 MSm3/day
   */
  private Stream createLowH2SFeed(double oilMoles) {
    SystemInterface fluid = new SystemSrkEos(313.15, 50.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("CO2", 0.03);
    fluid.addComponent("H2S", 100.0e-6);
    if (oilMoles > 0.0) {
      fluid.addComponent("nC10", oilMoles);
    }
    fluid.setMixingRule("classic");
    Stream stream = new Stream("low H2S feed", fluid);
    stream.setFlowRate(1.0, "MSm3/day");
    stream.run();
    return stream;
  }

  /**
   * Get the H2S mass flow in all phases of a stream.
   *
   * @param stream stream with H2S
   * @return H2S mass flow in kg/hr
   */
  private double h2sFlow(StreamInterface stream) {
    return stream.getFluid().getComponent("H2S").getTotalFlowRate("kg/hr");
  }

  /**
   * Run a scavenger with a dose.
   *
   * @param feed gas feed
   * @param type scavenger type
   * @param rate dose in kg/hr
   * @return solved scavenger unit
   */
  private H2SScavenger treat(Stream feed, ScavengerType type, double rate) {
    H2SScavenger scavenger = new H2SScavenger("scavenger", feed);
    scavenger.setScavengerType(type);
    scavenger.setScavengerInjectionRate(rate, "kg/hr");
    scavenger.run();
    return scavenger;
  }

  @ParameterizedTest
  @EnumSource(ScavengerType.class)
  @DisplayName("More scavenger never removes less H2S")
  void removalNeverFallsWhenTheDoseRises(ScavengerType type) {
    Stream feed = createLowH2SFeed(0.0);
    double theoreticalRate = h2sFlow(feed) * type.getBaseStoichiometry();
    double previous = 0.0;
    for (int step = 1; step <= 200; step++) {
      double removal = treat(feed, type, Math.max(1.0e-9, theoreticalRate * step * 0.05)).getH2SRemovalEfficiency();
      assertTrue(removal >= previous, type + " removal falls at " + step * 0.05 + " times the theoretical dose");
      previous = removal;
    }
    assertTrue(previous > 0.7, "The highest dose should remove most of the H2S");
  }

  @ParameterizedTest
  @EnumSource(value = ScavengerType.class, names = "LIQUID_REDOX", mode = EnumSource.Mode.EXCLUDE)
  @DisplayName("Removal has no step at the theoretical dose")
  void removalIsContinuousAtTheTheoreticalDose(ScavengerType type) {
    Stream feed = createLowH2SFeed(0.0);
    double theoreticalRate = h2sFlow(feed) * type.getBaseStoichiometry();
    double below = treat(feed, type, theoreticalRate * (1.0 - 1.0e-6)).getH2SRemovalEfficiency();
    double above = treat(feed, type, theoreticalRate * (1.0 + 1.0e-6)).getH2SRemovalEfficiency();
    assertEquals(below, above, 1.0e-5);
  }

  @ParameterizedTest
  @CsvSource({"TRIAZINE, l/hr", "TRIAZINE, gal/hr", "GLYOXAL, kg/hr", "CAUSTIC, lb/hr", "IRON_SPONGE, kg/hr"})
  @DisplayName("The required dose gives the target")
  void requiredRateGivesTheTarget(ScavengerType type, String unit) {
    H2SScavenger scavenger = new H2SScavenger("scavenger", createLowH2SFeed(0.0));
    scavenger.setScavengerType(type);
    scavenger.setScavengerConcentration(0.5);
    scavenger.setScavengerInjectionRate(1.0, unit);
    // The three targets cover the under-dosed line, the over-dosed curve and the region close to the limit.
    for (double target : new double[] {90.0, 45.0, 1.01 * scavenger.getLowestReachableH2SConcentration()}) {
      scavenger.setTargetH2SConcentration(target);
      scavenger.setScavengerInjectionRate(scavenger.calculateRequiredInjectionRate(), unit);
      scavenger.run();
      assertEquals(target, scavenger.getOutletH2SConcentration(), 1.0e-6 * target);
      double streamPpm = scavenger.getOutletStream().getFluid().getPhase(0).getComponent("H2S").getx() * 1.0e6;
      assertEquals(target, streamPpm, 0.01 * target);
    }
  }

  @Test
  @DisplayName("A target that no dose can reach gives a clear error")
  void unreachableTargetIsAnError() {
    H2SScavenger scavenger = new H2SScavenger("sales gas scavenger", createLowH2SFeed(0.0));
    scavenger.setScavengerInjectionRate(20.0, "l/hr");
    scavenger.setTargetH2SConcentration(4.0);
    assertEquals(24.015, scavenger.getLowestReachableH2SConcentration(), 0.01);
    IllegalStateException error = assertThrows(IllegalStateException.class, scavenger::calculateRequiredInjectionRate);
    assertTrue(error.getMessage().contains("sales gas scavenger"), error.getMessage());
    assertTrue(error.getMessage().contains("24.0"), error.getMessage());
    assertEquals(20.0, scavenger.getScavengerInjectionRate("l/hr"), 1.0e-9, "The set dose must not change");

    scavenger.setTargetH2SConcentration(scavenger.getLowestReachableH2SConcentration());
    assertThrows(IllegalStateException.class, scavenger::calculateRequiredInjectionRate);
    scavenger.setTargetH2SConcentration(Double.NaN);
    assertThrows(IllegalStateException.class, scavenger::calculateRequiredInjectionRate);
  }

  @Test
  @DisplayName("Cases without a dose to calculate")
  void requiredRateEdgeCases() {
    H2SScavenger scavenger = new H2SScavenger("scavenger", createLowH2SFeed(0.0));
    scavenger.setTargetH2SConcentration(150.0);
    assertEquals(0.0, scavenger.calculateRequiredInjectionRate(), "The gas already meets the target");

    scavenger.setTargetH2SConcentration(50.0);
    scavenger.setScavengerConcentration(0.0);
    assertThrows(IllegalStateException.class, scavenger::calculateRequiredInjectionRate);

    scavenger.setScavengerConcentration(1.0);
    scavenger.setScavengerType(ScavengerType.LIQUID_REDOX);
    IllegalStateException error = assertThrows(IllegalStateException.class, scavenger::calculateRequiredInjectionRate);
    assertTrue(error.getMessage().contains("catalytic"), error.getMessage());
    assertEquals(0.0, new H2SScavenger("no inlet").getLowestReachableH2SConcentration());
  }

  @ParameterizedTest
  @ValueSource(doubles = {0.0, 0.2, 1.0, 20.0})
  @DisplayName("Removed plus outlet equals inlet, also with oil")
  void h2sBalanceCloses(double oilMoles) {
    Stream feed = createLowH2SFeed(oilMoles);
    H2SScavenger scavenger = treat(feed, ScavengerType.TRIAZINE, 1000.0);
    double inlet = h2sFlow(feed);
    assertEquals(inlet, h2sFlow(scavenger.getOutletStream()) + scavenger.getH2SRemoved("kg/hr"), 1.0e-6 * inlet);
    assertEquals(scavenger.getH2SRemovalEfficiency(), scavenger.getH2SRemoved("kg/hr") / inlet, 1.0e-9);
  }

  @Test
  @DisplayName("Test with no H2S in feed")
  void testNoH2SInFeed() {
    // Create sweet gas
    SystemInterface sweetGas = new SystemSrkEos(273.15 + 40.0, 50.0);
    sweetGas.addComponent("methane", 0.90);
    sweetGas.addComponent("ethane", 0.05);
    sweetGas.addComponent("propane", 0.03);
    sweetGas.addComponent("nitrogen", 0.02);
    sweetGas.setMixingRule("classic");

    Stream sweetFeed = new Stream("Sweet Gas", sweetGas);
    sweetFeed.setFlowRate(100000.0, "Sm3/day");
    sweetFeed.run();

    H2SScavenger scavenger = new H2SScavenger("Scavenger", sweetFeed);
    scavenger.setScavengerType(ScavengerType.TRIAZINE);
    scavenger.setScavengerInjectionRate(50.0, "l/hr");

    scavenger.run();

    assertEquals(0.0, scavenger.getInletH2SConcentration(), 1e-6, "Inlet H2S should be zero for sweet gas");
    assertEquals(0.0, scavenger.getH2SRemoved("kg/hr"), 1e-6, "No H2S should be removed");
  }

  @Test
  @DisplayName("Test integration with ProcessSystem")
  void testProcessSystemIntegration() {
    ProcessSystem process = new ProcessSystem("H2S Treatment Process");

    process.add(feedStream);

    H2SScavenger scavenger = new H2SScavenger("H2S Scavenger", feedStream);
    scavenger.setScavengerType(ScavengerType.TRIAZINE);
    scavenger.setScavengerInjectionRate(100.0, "l/hr");
    scavenger.setScavengerConcentration(0.5);
    process.add(scavenger);

    process.run();

    logger.info("\n=== ProcessSystem Integration Test ===");
    logger.info("Feed H2S: " + scavenger.getInletH2SConcentration() + " ppm");
    logger.info("Treated Gas H2S: " + scavenger.getOutletH2SConcentration() + " ppm");

    // Verify outlet stream has reduced H2S
    double outletH2S = scavenger.getOutletStream().getFluid().getPhase(0).getComponent("H2S").getx() * 1e6;
    logger.info("Outlet Stream H2S (from fluid): " + outletH2S + " ppm");

    assertTrue(outletH2S < 5000, "Outlet H2S should be reduced from inlet 5000 ppm");
  }

  @Test
  @DisplayName("Test cost calculation")
  void testCostCalculation() {
    H2SScavenger scavenger = new H2SScavenger("Scavenger", feedStream);
    scavenger.setScavengerType(ScavengerType.TRIAZINE);
    scavenger.setScavengerInjectionRate(50.0, "l/hr");
    scavenger.setScavengerConcentration(0.5);

    scavenger.run();

    // Typical triazine cost ~$5-10/gal
    double costPerGal = 7.0; // $/gal
    double hourlyCost = scavenger.calculateHourlyCost(costPerGal, "$/gal");
    double dailyCost = hourlyCost * 24;

    logger.info("\n=== Cost Calculation Test ===");
    logger.info(String.format("Injection Rate: %.1f l/hr", 50.0));
    logger.info(String.format("Unit Cost: $%.2f/gal", costPerGal));
    logger.info(String.format("Hourly Cost: $%.2f", hourlyCost));
    logger.info(String.format("Daily Cost: $%.2f", dailyCost));

    assertTrue(hourlyCost > 0, "Cost should be positive");
  }

  @Test
  @DisplayName("Test JSON output")
  void testJsonOutput() {
    H2SScavenger scavenger = new H2SScavenger("Test Scavenger", feedStream);
    scavenger.setScavengerType(ScavengerType.CAUSTIC);
    scavenger.setScavengerInjectionRate(30.0, "l/hr");

    scavenger.run();

    String json = scavenger.toJson();
    logger.info("\n=== JSON Output ===");
    logger.info(json);

    assertTrue(json.contains("Test Scavenger"), "JSON should contain equipment name");
    assertTrue(json.contains("Sodium Hydroxide"), "JSON should contain scavenger type");
    assertTrue(json.contains("removalEfficiencyPercent"), "JSON should contain efficiency");
  }

  @Test
  @DisplayName("Test unit conversions")
  void testUnitConversions() {
    H2SScavenger scavenger = new H2SScavenger("Scavenger", feedStream);
    scavenger.setScavengerType(ScavengerType.TRIAZINE);
    scavenger.setScavengerInjectionRate(100.0, "l/hr");

    scavenger.run();

    logger.info("\n=== Unit Conversion Test ===");
    logger.info("Injection rate (l/hr): " + scavenger.getScavengerInjectionRate("l/hr"));
    logger.info("Injection rate (gal/hr): " + scavenger.getScavengerInjectionRate("gal/hr"));
    logger.info("Injection rate (kg/hr): " + scavenger.getScavengerInjectionRate("kg/hr"));
    logger.info("Injection rate (lb/hr): " + scavenger.getScavengerInjectionRate("lb/hr"));

    logger.info("H2S removed (kg/hr): " + scavenger.getH2SRemoved("kg/hr"));
    logger.info("H2S removed (lb/hr): " + scavenger.getH2SRemoved("lb/hr"));
    logger.info("H2S removed (kg/day): " + scavenger.getH2SRemoved("kg/day"));

    // Verify conversion consistency
    double lPerHr = scavenger.getScavengerInjectionRate("l/hr");
    double galPerHr = scavenger.getScavengerInjectionRate("gal/hr");
    assertEquals(lPerHr / 3.78541, galPerHr, 0.01, "l/hr to gal/hr conversion");
  }
}

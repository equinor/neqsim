package neqsim.process.processmodel.processmodules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.absorber.SimpleTEGAbsorber;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.StreamSaturatorUtil;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/** Regression checks for the closed TEG loop with a saturated methane feed (Colab 884). */
class GlycolDehydrationlModuleTest {
  private static final String DEW_POINT = "water dew point specification";

  @Test
  void validatesNamesAndConvertsOnlyCompatibleUnits() {
    GlycolDehydrationlModule module = new GlycolDehydrationlModule("TEG");
    module.setProperty(DEW_POINT, -10.0, "C");
    assertEquals(263.15, module.waterDewPontSpecification, 1e-10);
    module.setProperty("designGasFeedTemperature", 25, "C");
    assertEquals(298.15, module.designGasFeedTemperature, 1e-10);
    module.setProperty("flashPressure", 4.0, "bara");
    assertEquals(4.0, module.getFlashPressure());
    assertThrows(IllegalArgumentException.class, () -> module.setSpecification("water content", 50));
    assertThrows(IllegalArgumentException.class, () -> module.setProperty(DEW_POINT, 10, "Pa"));
    assertThrows(IllegalArgumentException.class, () -> module.setProperty("flashPressure", 10, "C"));
    assertThrows(IllegalArgumentException.class, () -> module.setProperty("reboilerTemperature", Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> module.setSpecification(DEW_POINT, -10));
    assertEquals(263.15, module.waterDewPontSpecification, 1e-10);
  }

  @Test
  void bothSettingPathsMeetTheDewPointWithTheRegeneratedGlycol() {
    GlycolDehydrationlModule direct = runCase(true, -10.0, 205.0);
    GlycolDehydrationlModule property = runCase(false, -10.0, 205.0);
    assertDewPointMet(direct);
    assertEquals(64.01, ppm(direct), 0.05);
    assertEquals(ppm(direct), ppm(property), 1e-5);
    assertEquals(3524.0, circulation(direct), 5.0);
    assertEquals(circulation(direct), circulation(property), 1e-5);

    GlycolDehydrationlModule colder = runCase(true, -20.0, 205.0);
    assertDewPointMet(colder);
    assertEquals(30.51, ppm(colder), 0.05);
    assertTrue(circulation(colder) > circulation(direct));

    // A colder reboiler makes wetter glycol, so more of it is needed for the same dry gas.
    GlycolDehydrationlModule coolerReboiler = runCase(false, -10.0, 180.0);
    assertDewPointMet(coolerReboiler);
    assertTrue(purity(coolerReboiler) < purity(property));
    assertTrue(circulation(coolerReboiler) > circulation(property));
  }

  /** The specified dew point must separate one-phase from two-phase gas in a flash that does not use the module. */
  @Test
  void dryGasCondensesWaterJustBelowTheSpecifiedDewPoint() {
    double waterFraction = ppm(runCase(true, -10.0, 205.0)) * 1.0e-6;
    Stream dryGas = gas(100.0 * waterFraction / (1.0 - waterFraction), 5.0);
    dryGas.setTemperature(-9.5, "C");
    dryGas.run();
    assertEquals(1, dryGas.getFluid().getNumberOfPhases());
    dryGas.setTemperature(-10.5, "C");
    dryGas.run();
    assertEquals(2, dryGas.getFluid().getNumberOfPhases());
  }

  @Test
  void dewPointThatTheRegeneratorCannotReachIsReported() {
    GlycolDehydrationlModule module = runCase(true, -20.0, 180.0);
    assertFalse(module.isDewPointSpecificationMet());
    assertFalse(module.solved());
    assertTrue(ppm(module) > 31.0);
    assertTrue(module.getDewPointWarning().contains("needs 30.5 ppm"), module.getDewPointWarning());
    assertNull(module.getRegenerationWarning());

    module.setProperty("reboilerTemperature", 205.0, "C");
    module.run();
    assertDewPointMet(module);
    assertEquals(circulation(runCase(true, -20.0, 205.0)), circulation(module), 1.0);
  }

  /** Three stages, and a mild dew point, stopped with a NaN molar volume when the start value came from an estimate. */
  @Test
  void theSpecifiedNumberOfStagesIsUsed() {
    GlycolDehydrationlModule module = createModule(saturatedGas(5.0), gas(0.0, 0.005));
    module.setSpecification("number of theoretical stages", 3.0);
    module.run();
    assertDewPointMet(module);
    assertEquals(3.0, module.absorbtionColumn.getNumberOfTheoreticalStages(), 1e-10);
    assertTrue(circulation(module) < 0.5 * circulation(runCase(true, -10.0, 205.0)));

    module.setProperty(DEW_POINT, 10.0, "C");
    module.run();
    assertDewPointMet(module);
  }

  @Test
  void withoutStrippingGasTheReboilerAloneSetsThePurity() {
    GlycolDehydrationlModule module = createModule(saturatedGas(5.0), null);
    module.run();
    assertDewPointMet(module);
    // One equilibrium stage at 205 C and 1.2 bara. Plants without stripping gas reach 98.5 to 99 wt%.
    assertEquals(0.988, purity(module), 0.002);
  }

  @Test
  void aNewRunFollowsTheFeedGas() {
    StreamInterface feed = saturatedGas(5.0);
    GlycolDehydrationlModule module = createModule(feed, null);
    module.run();
    double firstCirculation = circulation(module);
    feed.setFlowRate(2.0 * feed.getFlowRate("kg/hr"), "kg/hr");
    feed.run();
    module.run();
    assertDewPointMet(module);
    // Without stripping gas nothing else in the loop has a fixed flow, so the glycol follows the gas exactly.
    assertEquals(2.0, circulation(module) / firstCirculation, 1e-3);
  }

  @Test
  void gasThatIsAlreadyDryEnoughGetsTheLowestCirculation() {
    Stream feed = gas(0.004, 5.0);
    GlycolDehydrationlModule module = createModule(feed, gas(0.0, 0.005));
    module.run();
    assertTrue(module.isDewPointSpecificationMet());
    assertTrue(ppm(module) <= 64.1);
    double waterFeed = water(feed) * feed.getFluid().getComponent("water").getMolarMass() * 3600.0;
    assertEquals(5.0, circulation(module) / waterFeed, 1e-6);
  }

  @Test
  void gasWithoutWaterIsRefused() {
    GlycolDehydrationlModule module = createModule(gas(0.0, 5.0), null);
    IllegalStateException error = assertThrows(IllegalStateException.class, module::run);
    assertTrue(error.getMessage().contains("no water"));
  }

  @Test
  void glycolMakeUpClosesTheTegBalance() {
    GlycolDehydrationlModule module = runCase(true, -10.0, 205.0);
    double lost = teg(module.absorbtionColumn.getGasOutStream()) + teg(module.glycolFlashDrum.getGasOutStream())
        + teg(module.stripperColumn.getGasOutStream());
    double molarMass = module.leanTEGStreamToAbsorber.getFluid().getComponent("TEG").getMolarMass();
    assertEquals(lost * molarMass * 3600.0, module.getGlycolMakeUpRate("kg/hr"), 1e-3);
    assertEquals(module.getGlycolMakeUpRate("kg/hr") * 24.0, module.getGlycolMakeUpRate("kg/day"), 1e-6);
    assertThrows(IllegalArgumentException.class, () -> module.getGlycolMakeUpRate("lb/hr"));
  }

  /** The base class accepted every setting and unit before, and did nothing with them. */
  @Test
  void otherModulesRefuseSettingsThatWouldHaveNoEffect() {
    MEGReclaimerModule withoutSettings = new MEGReclaimerModule("reclaimer");
    assertThrows(IllegalArgumentException.class, () -> withoutSettings.setSpecification("pressure", 1.0));
    assertThrows(IllegalArgumentException.class, () -> withoutSettings.setProperty("pressure", 1.0));
    SeparationTrainModule withoutUnits = new SeparationTrainModule("train");
    assertThrows(IllegalArgumentException.class, () -> withoutUnits.setProperty("Second stage pressure", 15.0, "bara"));
    withoutUnits.setProperty("Second stage pressure", 15.0, "");
    assertEquals(15.0, withoutUnits.secondstagePressure);
  }

  private static void assertDewPointMet(GlycolDehydrationlModule module) {
    assertNull(module.getDewPointWarning());
    assertNull(module.getRegenerationWarning());
    assertTrue(module.isDewPointSpecificationMet());
    assertTrue(module.solved());
  }

  private static StreamInterface saturatedGas(double rate) {
    StreamSaturatorUtil saturator = new StreamSaturatorUtil("saturator", gas(0.1, rate));
    saturator.run();
    return saturator.getOutletStream();
  }

  private static GlycolDehydrationlModule createModule(StreamInterface feed, StreamInterface strippingGas) {
    GlycolDehydrationlModule module = new GlycolDehydrationlModule("TEG");
    module.addInputStream("gasStreamToAbsorber", feed);
    if (strippingGas != null) {
      module.addInputStream("strippingGas", strippingGas);
    }
    module.setSpecification("number of theoretical stages", 1.5);
    module.setSpecification("designStandardGasFlowRate", 5.0e6);
    module.setSpecification("designGasFeedTemperature", 303.15);
    module.setSpecification("flashPressure", 5.0);
    module.setSpecification("regenerationPressure", 1.21325);
    module.setProperty(DEW_POINT, -10.0, "C");
    module.setProperty("reboilerTemperature", 205.0, "C");
    return module;
  }

  private static GlycolDehydrationlModule runCase(boolean direct, double dewPointC, double reboilerC) {
    StreamInterface feed = saturatedGas(5.0);
    GlycolDehydrationlModule module = createModule(feed, gas(0.0, 0.005));
    if (direct) {
      module.setSpecification(DEW_POINT, 273.15 + dewPointC);
      module.setSpecification("reboilerTemperature", 273.15 + reboilerC);
    } else {
      module.setProperty(DEW_POINT, dewPointC, "C");
      module.setProperty("reboilerTemperature", 273.15 + reboilerC);
    }
    StreamInterface outlet = module.getOutputStream("gasStreamFromAbsorber");
    module.run();
    SimpleTEGAbsorber absorber = module.absorbtionColumn;
    assertSame(outlet, absorber.getGasOutStream());
    assertSame(outlet, module.getOutputStream("gasStreamFromAbsorber"));
    double inletWater = water(feed) + water(absorber.getSolventInStream());
    assertEquals(inletWater, water(outlet) + water(absorber.getSolventOutStream()), 1e-8);
    return module;
  }

  private static double teg(StreamInterface stream) {
    return stream.getFluid().getComponent("TEG").getNumberOfmoles();
  }

  private static double water(StreamInterface stream) {
    return stream.getFluid().getComponent("water").getNumberOfmoles();
  }

  private static double ppm(GlycolDehydrationlModule module) {
    return module.getOutputStream("gasStreamFromAbsorber").getFluid().getPhase(0).getComponent("water").getx() * 1e6;
  }

  private static double circulation(GlycolDehydrationlModule module) {
    return module.absorbtionColumn.getSolventInStream().getFlowRate("kg/hr");
  }

  private static double purity(GlycolDehydrationlModule module) {
    return module.getOutputStream("liquidFromStripper").getFluid().getPhase(0).getWtFrac("TEG");
  }

  private static Stream gas(double water, double rate) {
    SystemSrkCPAstatoil fluid = new SystemSrkCPAstatoil(303.15, 70.0);
    fluid.addComponent("methane", 100.0);
    fluid.addComponent("water", water);
    fluid.addComponent("TEG", 0.0);
    fluid.createDatabase(true);
    fluid.setMultiPhaseCheck(true);
    fluid.setMixingRule(10);
    fluid.setTotalFlowRate(rate, "MSm^3/day");
    Stream stream = new Stream("gas", fluid);
    stream.run();
    return stream;
  }
}

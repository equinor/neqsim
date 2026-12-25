package neqsim.process.equipment.reactor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.thermo.characterization.BiomassCharacterization;
import neqsim.thermo.system.SystemInterface;

/**
 * Tests for {@link PyrolysisReactor}.
 */
class PyrolysisReactorTest {

  @Test
  void testFastPyrolysisWoodChips() {
    BiomassCharacterization wood = BiomassCharacterization.library("wood_chips");

    PyrolysisReactor reactor = new PyrolysisReactor("FastPyro");
    reactor.setBiomass(wood, 1000.0);
    reactor.setPyrolysisMode(PyrolysisReactor.PyrolysisMode.FAST);
    reactor.setPyrolysisTemperature(500.0, "C");
    reactor.run();

    assertNotNull(reactor.getGasOutStream(), "Gas stream should not be null");
    assertNotNull(reactor.getBioOilOutStream(), "Bio-oil stream should not be null");
    assertNotNull(reactor.getBiocharOutStream(), "Biochar stream should not be null");

    // Fast pyrolysis should maximise bio-oil
    assertTrue(reactor.getActualBioOilYield() > reactor.getActualCharYield(),
        "Bio-oil yield should exceed char yield in fast mode");
    assertTrue(reactor.getActualBioOilYield() > reactor.getActualGasYield(),
        "Bio-oil yield should exceed gas yield in fast mode");

    // Yields should sum to approximately 1.0
    double sum = reactor.getActualCharYield() + reactor.getActualBioOilYield() + reactor.getActualGasYield();
    assertEquals(1.0, sum, 0.01, "Yields should sum to 1.0");
  }

  @Test
  void testSlowPyrolysis() {
    BiomassCharacterization straw = BiomassCharacterization.library("straw");

    PyrolysisReactor reactor = new PyrolysisReactor("SlowPyro");
    reactor.setBiomass(straw, 500.0);
    reactor.setPyrolysisMode(PyrolysisReactor.PyrolysisMode.SLOW);
    reactor.setPyrolysisTemperature(400.0, "C");
    reactor.run();

    assertNotNull(reactor.getGasOutStream());
    // Slow pyrolysis should have higher char yield than fast
    assertTrue(reactor.getActualCharYield() >= 0.25, "Slow pyrolysis char yield should be at least 25%");
  }

  @Test
  void testFlashPyrolysis() {
    BiomassCharacterization bagasse = BiomassCharacterization.library("bagasse");

    PyrolysisReactor reactor = new PyrolysisReactor("FlashPyro");
    reactor.setBiomass(bagasse, 800.0);
    reactor.setPyrolysisMode(PyrolysisReactor.PyrolysisMode.FLASH);
    reactor.setPyrolysisTemperature(600.0, "C");
    reactor.run();

    // Flash should have very low char yield
    assertTrue(reactor.getActualCharYield() <= 0.20, "Flash pyrolysis char yield should be low");
    assertTrue(reactor.getGasLHVMjPerNm3() > 0.0, "Gas LHV should be positive");
  }

  @Test
  void testUserDefinedYields() {
    BiomassCharacterization wood = BiomassCharacterization.library("wood_chips");

    PyrolysisReactor reactor = new PyrolysisReactor("Custom");
    reactor.setBiomass(wood, 1000.0);
    reactor.setProductYields(0.30, 0.45, 0.25);
    reactor.setPyrolysisTemperature(500.0, "C");
    reactor.run();

    assertEquals(0.30, reactor.getActualCharYield(), 1e-6);
    assertEquals(0.45, reactor.getActualBioOilYield(), 1e-6);
    assertEquals(0.25, reactor.getActualGasYield(), 1e-6);
  }

  @Test
  void testHighTemperatureShiftsYieldsToGas() {
    BiomassCharacterization wood = BiomassCharacterization.library("wood_chips");

    PyrolysisReactor lowT = new PyrolysisReactor("LowT");
    lowT.setBiomass(wood, 1000.0);
    lowT.setPyrolysisMode(PyrolysisReactor.PyrolysisMode.FAST);
    lowT.setPyrolysisTemperature(500.0, "C");
    lowT.run();

    PyrolysisReactor highT = new PyrolysisReactor("HighT");
    highT.setBiomass(wood, 1000.0);
    highT.setPyrolysisMode(PyrolysisReactor.PyrolysisMode.FAST);
    highT.setPyrolysisTemperature(700.0, "C");
    highT.run();

    assertTrue(highT.getActualGasYield() > lowT.getActualGasYield(), "Higher T should increase gas yield");
    assertTrue(highT.getActualCharYield() < lowT.getActualCharYield(), "Higher T should decrease char yield");
  }

  @Test
  void testEnergyYieldIsReasonable() {
    BiomassCharacterization wood = BiomassCharacterization.library("wood_chips");

    PyrolysisReactor reactor = new PyrolysisReactor("Energy");
    reactor.setBiomass(wood, 1000.0);
    reactor.setPyrolysisTemperature(500.0, "C");
    reactor.run();

    assertTrue(reactor.getEnergyYield() > 0.0, "Energy yield should be positive");
  }

  @Test
  void testGetResults() {
    BiomassCharacterization rice = BiomassCharacterization.library("rice_husk");

    PyrolysisReactor reactor = new PyrolysisReactor("Results");
    reactor.setBiomass(rice, 1000.0);
    reactor.setPyrolysisTemperature(500.0, "C");
    reactor.run();

    Map<String, Object> results = reactor.getResults();
    assertNotNull(results);
    assertTrue(results.containsKey("pyrolysisMode"));
    assertTrue(results.containsKey("charYield"));
    assertTrue(results.containsKey("bioOilYield"));
    assertTrue(results.containsKey("gasYield"));
    assertTrue(results.containsKey("gasComposition_molFrac"));
  }

  @Test
  void testToJson() {
    BiomassCharacterization wood = BiomassCharacterization.library("wood_chips");

    PyrolysisReactor reactor = new PyrolysisReactor("JSON");
    reactor.setBiomass(wood, 500.0);
    reactor.setPyrolysisTemperature(500.0, "C");
    reactor.run();

    String json = reactor.toJson();
    assertNotNull(json);
    assertTrue(json.contains("charYield"));
    assertTrue(json.contains("bioOilYield"));
  }

  @Test
  void testToStringBeforeAndAfterRun() {
    BiomassCharacterization wood = BiomassCharacterization.library("wood_chips");
    PyrolysisReactor reactor = new PyrolysisReactor("Str");

    String beforeRun = reactor.toString();
    assertTrue(beforeRun.contains("not yet run"));

    reactor.setBiomass(wood, 1000.0);
    reactor.setPyrolysisTemperature(500.0, "C");
    reactor.run();

    String afterRun = reactor.toString();
    assertTrue(afterRun.contains("Yields"));
    assertTrue(afterRun.contains("Gas LHV"));
  }

  @Test
  void testOutletStreams() {
    BiomassCharacterization wood = BiomassCharacterization.library("wood_chips");

    PyrolysisReactor reactor = new PyrolysisReactor("Outlets");
    reactor.setBiomass(wood, 1000.0);
    reactor.setPyrolysisTemperature(500.0, "C");
    reactor.run();

    assertEquals(3, reactor.getOutletStreams().size(), "Should have 3 outlet streams");
  }

  /** Molar masses of carbon, hydrogen and oxygen in g/mol. */
  private static final double[] ATOM_MASS = {12.011, 1.008, 15.999};

  /**
   * Creates the wood of the reported case.
   *
   * @param moisture moisture in wt%
   * @return biomass
   */
  private static BiomassCharacterization wood(double moisture) {
    BiomassCharacterization wood = new BiomassCharacterization("wood");
    wood.setUltimateAnalysis(50.0, 6.0, 42.0, 0.5, 0.1, 0.0);
    wood.setProximateAnalysis(moisture, 80.0, 19.0, 1.0);
    return wood;
  }

  /**
   * Runs a reactor with estimated yields.
   *
   * @param biomass feedstock
   * @param feed dry feed in kg/hr
   * @param mode pyrolysis mode
   * @param temperature temperature in C
   * @return reactor after the run
   */
  private static PyrolysisReactor run(BiomassCharacterization biomass, double feed,
      PyrolysisReactor.PyrolysisMode mode, double temperature) {
    PyrolysisReactor reactor = new PyrolysisReactor("Pyrolysis");
    reactor.setBiomass(biomass, feed);
    reactor.setPyrolysisMode(mode);
    reactor.setPyrolysisTemperature(temperature, "C");
    reactor.run();
    return reactor;
  }

  /**
   * Returns the amount of a component in the gas.
   *
   * @param reactor reactor after the run
   * @param component component name
   * @return flow in kmol/hr
   */
  private static double gasFlow(PyrolysisReactor reactor, String component) {
    SystemInterface gas = reactor.getGasOutStream().getThermoSystem();
    return gas.getComponent(component).getz() * gas.getFlowRate("mole/hr") / 1000.0;
  }

  /** The streams carry the dry feed and its moisture for every library feedstock and mode, also with much ash. */
  @Test
  void testStreamsAddUpToFeed() {
    for (String name : BiomassCharacterization.getLibraryFeedstocks()) {
      BiomassCharacterization biomass = BiomassCharacterization.library(name);
      double wetFeed = 1000.0 / (1.0 - biomass.getMoisture() / 100.0);
      for (PyrolysisReactor.PyrolysisMode mode : PyrolysisReactor.PyrolysisMode.values()) {
        PyrolysisReactor reactor = run(biomass, 1000.0, mode, 500.0);
        String label = name + " " + mode;
        double gas = reactor.getGasOutStream().getFlowRate("kg/hr");
        double oil = reactor.getBioOilOutStream().getFlowRate("kg/hr");
        double biochar = reactor.getBiocharOutStream().getFlowRate("kg/hr");
        assertEquals(wetFeed, gas + oil + biochar, 1.0e-3 * wetFeed, label);
        assertEquals(1000.0 * reactor.getActualGasYield() + wetFeed - 1000.0, gas, 1.0e-3 * wetFeed, label);
        assertEquals(1000.0 * reactor.getActualBioOilYield(), oil, 1.0, label);
        assertEquals(1000.0 * reactor.getActualCharYield(), biochar, 1.0, label);
        assertTrue(biochar > 10.0 * biomass.getAsh(), "The char should hold all ash: " + label);
        assertTrue(reactor.getEnergyYield() > 0.85 && reactor.getEnergyYield() < 1.0,
            label + " energy yield " + reactor.getEnergyYield());
      }
    }
  }

  /** Carbon, hydrogen and oxygen in the gas agree with a hand calculation of feed minus char and bio-oil. */
  @Test
  void testGasGetsRemainingElements() {
    PyrolysisReactor reactor = new PyrolysisReactor("Elements");
    reactor.setBiomass(wood(15.0), 1000.0);
    reactor.setProductYields(0.30, 0.45, 0.25);
    reactor.setPyrolysisTemperature(500.0, "C");
    reactor.run();

    double co = gasFlow(reactor, "CO");
    double co2 = gasFlow(reactor, "CO2");
    double methane = gasFlow(reactor, "methane");
    double water = gasFlow(reactor, "water");
    double[] gasAtoms = {co + co2 + methane,
        4.0 * methane + 2.0 * (gasFlow(reactor, "hydrogen") + water + gasFlow(reactor, "H2S")),
        co + 2.0 * co2 + water};

    double moisture = 1000.0 * 15.0 / 85.0;
    double waterHydrogen = 2.016 / 18.015;
    // Feed 990 kg organic with 98.6 % analysed, char 290 kg organic, bio-oil 112.5 kg water and 337.5 kg dry.
    double[] feed = {990.0 * 50.0 / 98.6, 990.0 * 6.0 / 98.6 + moisture * waterHydrogen,
        990.0 * 42.0 / 98.6 + moisture * (1.0 - waterHydrogen)};
    double[] biochar = {290.0 * 80.0 / 93.0, 290.0 * 3.0 / 93.0, 290.0 * 10.0 / 93.0};
    double[] oil = {337.5 * 0.55, 337.5 * 0.07 + 112.5 * waterHydrogen, 337.5 * 0.37 + 112.5 * (1.0 - waterHydrogen)};
    for (int i = 0; i < gasAtoms.length; i++) {
      assertEquals(feed[i] - biochar[i] - oil[i], gasAtoms[i] * ATOM_MASS[i], 0.1, "element " + i);
    }
  }

  /** Pyrolysis gas is a fuel without free oxygen. These are the figures in the bioprocessing guide. */
  @Test
  void testPyrolysisGasIsFuel() {
    PyrolysisReactor moist = run(BiomassCharacterization.library("wood_chips"), 1000.0,
        PyrolysisReactor.PyrolysisMode.FAST, 500.0);
    assertEquals(555.0, moist.getGasOutStream().getFlowRate("kg/hr"), 1.0);
    assertEquals(600.0, moist.getBioOilOutStream().getFlowRate("kg/hr"), 1.0);
    assertEquals(178.0, moist.getBiocharOutStream().getFlowRate("kg/hr"), 1.0);
    assertEquals(4.1, moist.getGasLHVMjPerNm3(), 0.1);
    assertTrue(moist.getWarnings().isEmpty());

    moist.setProductYields(0.18, 0.60, 0.22);
    moist.run();
    assertEquals(180.0, moist.getBiocharOutStream().getFlowRate("kg/hr"), 0.1);
    assertTrue(moist.getWarnings().isEmpty());

    for (PyrolysisReactor.PyrolysisMode mode : PyrolysisReactor.PyrolysisMode.values()) {
      PyrolysisReactor dry = run(wood(0.0), 1000.0, mode, 500.0);
      assertTrue(dry.getGasLHVMjPerNm3() > 5.0 && dry.getGasLHVMjPerNm3() < 20.0,
          mode + " LHV " + dry.getGasLHVMjPerNm3());
      assertTrue(gasFlow(dry, "oxygen") < 1.0e-9, "The gas should have no free oxygen: " + mode);
    }
  }

  /** The plant size changes the flows only. */
  @Test
  void testResultDoesNotDependOnPlantSize() {
    PyrolysisReactor small = run(wood(15.0), 0.01, PyrolysisReactor.PyrolysisMode.FAST, 500.0);
    PyrolysisReactor large = run(wood(15.0), 1.0e6, PyrolysisReactor.PyrolysisMode.FAST, 500.0);
    assertEquals(large.getGasLHVMjPerNm3(), small.getGasLHVMjPerNm3(), 1.0e-6);
    assertEquals(large.getEnergyYield(), small.getEnergyYield(), 1.0e-6);
    assertEquals(1.0e8, large.getGasOutStream().getFlowRate("kg/hr") / small.getGasOutStream().getFlowRate("kg/hr"),
        1.0e3);
  }

  /** Yields that leave little oxygen for the gas need a carbon-rich oil, and the reactor says so. */
  @Test
  void testCarbonRichOilGivesWarning() {
    PyrolysisReactor reactor = run(wood(15.0), 1000.0, PyrolysisReactor.PyrolysisMode.FLASH, 600.0);
    assertEquals(1, reactor.getWarnings().size());
    assertTrue(reactor.getWarnings().get(0).contains("% carbon"));
    assertEquals(reactor.getWarnings(), reactor.getResults().get("warnings"));
    assertTrue(reactor.getBioOilHHV() > 20.0, "The heating value should follow the carbon content");
  }

  /** Yields that do not fit the feed are rejected, and the results of the earlier run are cleared. */
  @Test
  void testImpossibleYieldsAreRejected() {
    PyrolysisReactor reactor = run(wood(15.0), 1000.0, PyrolysisReactor.PyrolysisMode.FAST, 500.0);
    double[][] impossible = {{0.35, 0.60, 0.05}, // no carbon left for the gas
        {0.005, 0.60, 0.395}, // less char than ash
        {0.05, 0.10, 0.85}, // more carbon in the gas than its oxygen can bind
        {0.30, 0.45, 0.35}, // sum 1.1
        {-0.1, 0.6, 0.5}};
    for (double[] yields : impossible) {
      reactor.setProductYields(yields[0], yields[1], yields[2]);
      assertThrows(IllegalStateException.class, reactor::run, "char yield " + yields[0]);
      assertNull(reactor.getGasOutStream());
      assertTrue(Double.isNaN(reactor.getGasLHVMjPerNm3()));
      assertEquals(0, reactor.getOutletStreams().size());
    }
  }

  /** Missing or invalid input is rejected. */
  @Test
  void testInvalidInputIsRejected() {
    PyrolysisReactor reactor = new PyrolysisReactor("Invalid");
    assertThrows(IllegalStateException.class, reactor::run);
    reactor.setBiomass(new BiomassCharacterization("empty"), 1000.0);
    assertThrows(IllegalStateException.class, reactor::run);
    for (double moisture : new double[] {-1.0, 100.0, Double.NaN}) {
      reactor.setBiomass(wood(moisture), 1000.0);
      assertThrows(IllegalStateException.class, reactor::run, "moisture " + moisture);
    }
    for (double feed : new double[] {0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      reactor.setBiomass(wood(15.0), feed);
      assertThrows(IllegalStateException.class, reactor::run, "feed " + feed);
    }
    BiomassCharacterization tooMuch = wood(15.0);
    tooMuch.setUltimateAnalysis(60.0, 6.0, 42.0, 0.5, 0.1, 0.0);
    reactor.setBiomass(tooMuch, 1000.0);
    assertThrows(IllegalStateException.class, reactor::run);
    reactor.setBiomass(wood(15.0), 1000.0);
    reactor.setReactorPressure(0.0);
    assertThrows(IllegalStateException.class, reactor::run);
  }
}

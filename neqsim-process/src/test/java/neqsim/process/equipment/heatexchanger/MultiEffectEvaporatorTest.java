package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.util.steam.Iapws_if97;
import neqsim.util.database.NeqSimDataBase;

/**
 * Tests the mass balance, energy balance, target and steam use of the multi-effect evaporator.
 *
 * @author NeqSim team
 * @version 1.0
 */
@Isolated("One test switches the shared COMP table")
class MultiEffectEvaporatorTest {
  /** Feed flow in all tests in kg/hr. */
  private static final double FEED = 10000.0;

  /** MEG and water: the outlets differ, every component is conserved and the concentrate is half of the feed. */
  @Test
  void concentratesGlycolToTheTargetWithClosedBalances() {
    Stream feed = cpaFeed(95.0, new String[] {"water", "MEG"}, 0.8, 0.2);
    MultiEffectEvaporator evaporator = evaporator(feed, 3, 0.9, 0.1, 2.0);
    evaporator.run();

    SystemInterface concentrate = evaporator.getConcentrateStream().getThermoSystem();
    SystemInterface vapor = evaporator.getVaporCondensateStream().getThermoSystem();
    assertComponentBalance(feed.getThermoSystem(), concentrate, vapor);
    assertEquals(FEED / 2.0, evaporator.getConcentrateStream().getFlowRate("kg/hr"), 0.01);
    assertEquals(2.0, evaporator.getConcentrationFactor(), 1.0e-6);
    assertTrue(concentrate.getComponent("MEG").getz() > 0.6, "MEG must be concentrated");
    assertTrue(vapor.getComponent("MEG").getz() < 0.05, "the vapor must be mostly water");

    double enthalpyIncrease = concentrate.getEnthalpy() + vapor.getEnthalpy() - feed.getThermoSystem().getEnthalpy();
    assertEquals(evaporator.getHeatDuty(), enthalpyIncrease, 1.0e-4 * evaporator.getHeatDuty());
    double evaporated = evaporator.getVaporCondensateStream().getFlowRate("kg/hr");
    assertEquals(evaporated / evaporator.getSteamConsumption(), evaporator.getSteamEconomy(), 1.0e-6);

    double[] temperatures = evaporator.getEffectTemperatures();
    assertTrue(temperatures[0] > temperatures[1] && temperatures[1] > temperatures[2]);
    assertEquals(evaporator.getHeatDuty() / 1000.0, evaporator.getEffectDuties()[0], 1.0e-9);
  }

  /** Almost pure water against a balance with steam tables, for cold and hot feed and for three and four effects. */
  @Test
  void steamUseAgreesWithSteamTables() {
    assertHeatAgreesWithSteamTables(3, 25.0);
    assertHeatAgreesWithSteamTables(4, 95.0);
  }

  /** Steam use follows the heat of condensation that the user gives. */
  @Test
  void steamConsumptionUsesTheGivenHeatOfCondensation() {
    MultiEffectEvaporator evaporator = evaporator(pureWaterFeed(25.0), 2, 1.5, 0.5, 2.0);
    evaporator.setSteamHeatOfCondensation(2000.0);
    evaporator.run();
    assertEquals(evaporator.getHeatDuty() / 2.0e6 * 3600.0, evaporator.getSteamConsumption(), 1.0e-6);
    assertThrows(IllegalArgumentException.class, () -> evaporator.setSteamHeatOfCondensation(0.0));
  }

  /** A single effect works at the last pressure, also with a pure component. */
  @Test
  void singleEffectEvaporatesHalfOfPureWater() {
    MultiEffectEvaporator evaporator = evaporator(pureWaterFeed(25.0), 1, 1.0, 1.0, 2.0);
    evaporator.run();
    assertEquals(FEED / 2.0, evaporator.getConcentrateStream().getFlowRate("kg/hr"), 0.01);
    assertEquals(FEED / 2.0, evaporator.getVaporCondensateStream().getFlowRate("kg/hr"), 0.01);
    assertTrue(evaporator.getSteamEconomy() < 1.0, "one effect cannot evaporate more than the steam it uses");
  }

  /** Dissolved nitrogen lowers the bubble point of the vapor below the next effect. The balance must still close. */
  @Tag("slow")
  @Test
  void gasInTheFeedDoesNotStopTheCalculation() {
    Stream feed = cpaFeed(25.0, new String[] {"water", "MEG", "nitrogen"}, 0.989, 0.01, 0.001);
    MultiEffectEvaporator evaporator = evaporator(feed, 2, 1.5, 0.4, 2.0);
    evaporator.run();
    assertComponentBalance(feed.getThermoSystem(), evaporator.getConcentrateStream().getThermoSystem(),
        evaporator.getVaporCondensateStream().getThermoSystem());
    assertEquals(2.0, evaporator.getConcentrationFactor(), 1.0e-6);
  }

  /**
   * Beer with much carbon dioxide: the vapor cannot be cooled below the next effect, so the economy stays realistic.
   */
  @Test
  void vaporWithMuchGasCannotHeatAWarmerEffect() {
    SystemInterface beer = new SystemSrkEos(305.15, 1.5);
    beer.addComponent("water", 0.60);
    beer.addComponent("ethanol", 0.20);
    beer.addComponent("CO2", 0.20);
    beer.setMixingRule("classic");
    Stream feed = new Stream("beer", beer);
    feed.setFlowRate(FEED, "kg/hr");
    feed.run();
    MultiEffectEvaporator evaporator = evaporator(feed, 3, 1.5, 0.3, 2.0);
    evaporator.run();
    assertEquals(2.0, evaporator.getConcentrationFactor(), 1.0e-6);
    assertComponentBalance(feed.getThermoSystem(), evaporator.getConcentrateStream().getThermoSystem(),
        evaporator.getVaporCondensateStream().getThermoSystem());
    double[] duties = evaporator.getEffectDuties();
    assertTrue(duties[1] < duties[0] && duties[2] < duties[0], "gas and cold vapor give less heat than the steam");
  }

  /** Superheated water flashes more than the target without heat. The result shows the real factor and no steam. */
  @Test
  void hotFeedNeedsNoSteam() {
    MultiEffectEvaporator evaporator = evaporator(pureWaterFeed(150.0, 10.0), 2, 1.0, 0.2, 1.05);
    evaporator.run();
    assertEquals(0.0, evaporator.getHeatDuty());
    assertEquals(0.0, evaporator.getSteamConsumption());
    assertTrue(Double.isNaN(evaporator.getSteamEconomy()));
    assertTrue(evaporator.getConcentrationFactor() > 1.05);
    assertEquals(FEED, evaporator.getConcentrateStream().getFlowRate("kg/hr")
        + evaporator.getVaporCondensateStream().getFlowRate("kg/hr"), 0.01);
  }

  /** The factor 1 leaves the feed as it is, and the vapor outlet has no flow. */
  @Test
  void factorOneGivesNoVapor() {
    MultiEffectEvaporator evaporator = evaporator(pureWaterFeed(25.0), 2, 1.5, 0.5, 1.0);
    evaporator.run();
    assertEquals(FEED, evaporator.getConcentrateStream().getFlowRate("kg/hr"), 1.0e-6);
    assertEquals(0.0, evaporator.getVaporCondensateStream().getFlowRate("kg/hr"), 1.0e-6);
  }

  /** Sugar does not evaporate: the example in the guide works, and a factor above the possible one is refused. */
  @Test
  void refusesToEvaporateSugar() {
    NeqSimDataBase.useExtendedComponentDatabase(true);
    try {
      SystemInterface juice = new SystemSrkEos(273.15 + 80.0, 1.5);
      juice.addComponent("water", 0.98);
      juice.addComponent("glucose", 0.02);
      juice.setMixingRule("classic");
      Stream feed = new Stream("Dilute Juice", juice);
      feed.setFlowRate(FEED, "kg/hr");
      feed.run();

      MultiEffectEvaporator evaporator = evaporator(feed, 3, 2.0, 0.2, 3.0);
      evaporator.run();
      assertEquals(FEED / 3.0, evaporator.getConcentrateStream().getFlowRate("kg/hr"), 0.01);
      assertEquals(2.33, evaporator.getSteamEconomy(), 0.02);
      assertComponentBalance(feed.getThermoSystem(), evaporator.getConcentrateStream().getThermoSystem(),
          evaporator.getVaporCondensateStream().getThermoSystem());

      evaporator.setTargetConcentrationFactor(8.0);
      String message = assertThrows(IllegalStateException.class, evaporator::run).getMessage();
      assertTrue(message.contains("16.9 %") && message.contains("5.90"), message);
    } finally {
      NeqSimDataBase.useExtendedComponentDatabase(false);
    }
  }

  /** Wrong input stops with an error. */
  @Test
  void rejectsWrongInput() {
    MultiEffectEvaporator evaporator = evaporator(pureWaterFeed(25.0), 2, 0.5, 1.5, 2.0);
    assertThrows(IllegalStateException.class, evaporator::run);
    evaporator.setLastEffectPressure(-1.0);
    assertThrows(IllegalStateException.class, evaporator::run);
    assertThrows(IllegalArgumentException.class, () -> evaporator.setTargetConcentrationFactor(0.5));
    assertThrows(IllegalArgumentException.class, () -> evaporator.setTargetConcentrationFactor(Double.NaN));
    assertArrayEquals(new double[0], evaporator.getEffectDuties());
  }

  /**
   * Compares the heat to the first effect with a balance for pure water from steam tables.
   *
   * @param effects number of effects
   * @param feedTemperature feed temperature in degrees Celsius
   */
  private static void assertHeatAgreesWithSteamTables(int effects, double feedTemperature) {
    MultiEffectEvaporator evaporator = evaporator(pureWaterFeed(feedTemperature), effects, 1.5, 0.2, 2.0);
    evaporator.run();
    double expected = steamTableHeat(effects, feedTemperature);
    assertEquals(expected, evaporator.getHeatDuty() / 1000.0, 0.05 * expected);
  }

  /**
   * Heat that evaporates half of a pure water feed, with IAPWS-IF97 and the same assumptions as the evaporator.
   *
   * @param effects number of effects between 1.5 and 0.2 bara
   * @param feedTemperature feed temperature in degrees Celsius
   * @return heat in kW
   */
  private static double steamTableHeat(int effects, double feedTemperature) {
    double low = 0.0;
    double high = 1.0e5;
    for (int i = 0; i < 100; i++) {
      double heat = 0.5 * (low + high);
      double liquid = FEED / 3600.0;
      double enthalpy = Iapws_if97.h_pt(0.2, feedTemperature + 273.15);
      double duty = heat;
      for (int effect = 0; effect < effects; effect++) {
        double pressureMPa = 0.15 * Math.pow(0.2 / 1.5, (double) effect / (effects - 1));
        double boilingPoint = Iapws_if97.T4_p(pressureMPa);
        double liquidEnthalpy = Iapws_if97.h_pt(pressureMPa, boilingPoint, true);
        double latentHeat = Iapws_if97.h_pt(pressureMPa, boilingPoint, false) - liquidEnthalpy;
        double vapor = Math.max(0.0, (liquid * (enthalpy - liquidEnthalpy) + duty) / latentHeat);
        duty = vapor * latentHeat;
        liquid -= vapor;
        enthalpy = liquidEnthalpy;
      }
      if (liquid > 0.5 * FEED / 3600.0) {
        low = heat;
      } else {
        high = heat;
      }
    }
    return low;
  }

  /**
   * Checks that both outlets together have the feed, component by component.
   *
   * @param feed feed fluid
   * @param first first outlet
   * @param second second outlet
   */
  private static void assertComponentBalance(SystemInterface feed, SystemInterface first, SystemInterface second) {
    for (int i = 0; i < feed.getNumberOfComponents(); i++) {
      double in = feed.getComponent(i).getNumberOfmoles();
      double out = first.getComponent(i).getNumberOfmoles() + second.getComponent(i).getNumberOfmoles();
      assertEquals(in, out, 1.0e-6 * in, feed.getComponent(i).getComponentName());
    }
  }

  /**
   * Makes an evaporator.
   *
   * @param feed feed stream
   * @param effects number of effects
   * @param firstPressure pressure of the first effect in bara
   * @param lastPressure pressure of the last effect in bara
   * @param factor target concentration factor
   * @return evaporator that has not been run
   */
  private static MultiEffectEvaporator evaporator(Stream feed, int effects, double firstPressure, double lastPressure,
      double factor) {
    MultiEffectEvaporator evaporator = new MultiEffectEvaporator("evaporator", feed);
    evaporator.setNumberOfEffects(effects);
    evaporator.setFirstEffectPressure(firstPressure);
    evaporator.setLastEffectPressure(lastPressure);
    evaporator.setTargetConcentrationFactor(factor);
    return evaporator;
  }

  /**
   * Makes a feed of pure water at 2 bara.
   *
   * @param temperature temperature in degrees Celsius
   * @return stream that has been run
   */
  private static Stream pureWaterFeed(double temperature) {
    return pureWaterFeed(temperature, 2.0);
  }

  /**
   * Makes a feed of pure water.
   *
   * @param temperature temperature in degrees Celsius
   * @param pressure pressure in bara
   * @return stream that has been run
   */
  private static Stream pureWaterFeed(double temperature, double pressure) {
    Stream feed = cpaFeed(temperature, new String[] {"water"}, 1.0);
    feed.setPressure(pressure, "bara");
    feed.run();
    return feed;
  }

  /**
   * Makes a feed at 2 bara with the CPA model.
   *
   * @param temperature temperature in degrees Celsius
   * @param components component names
   * @param moleFractions mole fractions
   * @return stream that has been run
   */
  private static Stream cpaFeed(double temperature, String[] components, double... moleFractions) {
    SystemInterface fluid = new SystemSrkCPAstatoil(273.15 + temperature, 2.0);
    for (int i = 0; i < components.length; i++) {
      fluid.addComponent(components[i], moleFractions[i]);
    }
    fluid.setMixingRule(10);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(FEED, "kg/hr");
    feed.run();
    return feed;
  }
}

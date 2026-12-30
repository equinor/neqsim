package neqsim.process.equipment.lng;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.lng.LNGRolloverDetector.RolloverRiskLevel;
import neqsim.process.equipment.stream.Stream;
import neqsim.standards.gasquality.Standard_ISO6578;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests heat, density and rollover of the LNG tank model (NeqSim-Colab issue 769).
 *
 * @author NeqSim
 * @version 1.0
 */
class LNGTankHeatBalanceTest {
  private static final double AREA = 17266.0;
  private static final double WALL = 0.15;
  private static final double OUTSIDE = 308.15;

  private static Map<String, Double> mix(double nitrogen, double methane, double ethane, double propane) {
    Map<String, Double> z = new LinkedHashMap<String, Double>();
    z.put("nitrogen", nitrogen);
    z.put("methane", methane);
    z.put("ethane", ethane);
    z.put("propane", propane);
    return z;
  }

  private static final Map<String, Double> TOP = mix(0.002, 0.940, 0.040, 0.018);
  private static final Map<String, Double> BOTTOM = mix(0.002, 0.925, 0.052, 0.021);

  private static SystemInterface fluid(Map<String, Double> z, double temperature) {
    SystemInterface fluid = new SystemSrkEos(temperature, 1.013);
    for (Map.Entry<String, Double> entry : z.entrySet()) {
      if (entry.getValue() > 0.0) {
        fluid.addComponent(entry.getKey(), entry.getValue());
      }
    }
    fluid.setMixingRule("classic");
    fluid.init(0);
    return fluid;
  }

  private static double isoDensity(LNGTankLayer layer) {
    Standard_ISO6578 standard = new Standard_ISO6578(fluid(layer.getComposition(), layer.getTemperature()));
    standard.calculate();
    return standard.getValue("density");
  }

  /** Liquid enthalpy of a layer in J, from a flash that is independent of the tank model. */
  private static double enthalpy(LNGTankLayer layer) {
    SystemInterface state = fluid(layer.getComposition(), layer.getTemperature());
    state.setPressure(3.0);
    new ThermodynamicOperations(state).TPflash();
    state.init(2);
    assertEquals(1, state.getNumberOfPhases());
    return layer.getTotalMoles() * state.getEnthalpy() / state.getTotalNumberOfMoles();
  }

  private static double enthalpy(List<LNGTankLayer> layers) {
    double sum = 0.0;
    for (LNGTankLayer layer : layers) {
      sum += enthalpy(layer);
    }
    return sum;
  }

  private static double gasEnthalpyPerKg(LNGAgeingResult result, double temperature) {
    SystemInterface gas = fluid(result.getVaporComposition(), temperature + 0.1);
    gas.setPressure(0.95);
    new ThermodynamicOperations(gas).TPflash();
    gas.init(2);
    return gas.getEnthalpy() / gas.getTotalNumberOfMoles() / gas.getMolarMass();
  }

  private static LNGTankLayeredModel tank(Map<String, Double> z, double volume) {
    LNGTankLayeredModel tank = new LNGTankLayeredModel(fluid(z, 111.65));
    tank.setTotalTankVolume(140000.0);
    tank.setTankSurfaceArea(AREA);
    tank.setOverallHeatTransferCoeff(WALL);
    tank.setTankPressure(1.013);
    tank.setLayerMergeDensityThreshold(0.05);
    tank.initialise(volume);
    return tank;
  }

  private static LNGTankLayeredModel stratified() {
    LNGTankLayeredModel tank = tank(TOP, 60000.0);
    LNGTankLayer top = tank.getLayers().get(0);
    LNGTankLayer bottom = tank.createLayer(BOTTOM, top.getTemperature(), 60000.0);
    tank.getLayers().clear();
    bottom.setLayerIndex(0);
    tank.getLayers().add(bottom);
    tank.addLayerOnTop(top);
    return tank;
  }

  private static double boilOff(Map<String, Double> z, double stepHours) {
    LNGTankLayeredModel tank = tank(z, 137200.0);
    double mass = 0.0;
    for (int i = 0; i < Math.round(480.0 / stepHours); i++) {
      mass += tank.step(stepHours, OUTSIDE).getBogMassFlowRate() * stepHours;
    }
    return mass / 1000.0;
  }

  /**
   * The values are from a separate balance outside the tank model: liquid enthalpy after + gas enthalpy - liquid
   * enthalpy before = heat, solved for each step with SRK. CoolProp gives 1,628, 1,520 and 1,456 t with nitrogen.
   */
  @Test
  void boilOffFollowsTheEnthalpyBalance() {
    Map<String, Double> methane = new LinkedHashMap<String, Double>();
    methane.put("methane", 1.0);
    assertEquals(1674.7, boilOff(methane, 6.0), 0.5);
    assertEquals(1663.5, boilOff(mix(0.0, 0.942, 0.040, 0.018), 6.0), 3.0);
    assertEquals(1602.2, boilOff(TOP, 6.0), 3.0);
    assertEquals(1511.4, boilOff(mix(0.006, 0.936, 0.040, 0.018), 6.0), 3.0);
    assertEquals(1455.1, boilOff(mix(0.010, 0.932, 0.040, 0.018), 6.0), 3.0);
    assertEquals(1512.0, boilOff(mix(0.006, 0.936, 0.040, 0.018), 1.0), 3.0);
  }

  @Test
  void lowerLayerGetsLighterUntilItRollsOver() {
    LNGTankLayeredModel tank = stratified();
    LNGRolloverDetector detector = new LNGRolloverDetector();
    double before = enthalpy(tank.getLayers());
    double heat = 0.0;
    double gas = 0.0;
    double firstAlarm = 0.0;
    double rollover = 0.0;
    double release = 0.0;
    double normalRate = 0.0;
    for (int hour = 6; hour <= 480; hour += 6) {
      double surface = tank.getLayers().get(tank.getLayers().size() - 1).getTemperature();
      heat += WALL * AREA * (OUTSIDE - tank.getBulkTemperature()) * 6.0 * 3600.0;
      LNGAgeingResult result = tank.step(6.0, OUTSIDE);
      gas += result.getBogMassFlowRate() * 6.0 * gasEnthalpyPerKg(result, surface);
      RolloverRiskLevel risk = detector.assess(tank.getLayers()).getRiskLevel();
      LNGTankLayer low = tank.getLayers().get(0);
      assertEquals(isoDensity(low), low.getDensity(), 1.0e-6);
      assertEquals(low.getMass() / low.getDensity(), low.getVolume(), 1.0e-6);
      if (firstAlarm == 0.0 && risk.ordinal() >= RolloverRiskLevel.HIGH.ordinal()) {
        firstAlarm = hour / 24.0;
      }
      if (risk == RolloverRiskLevel.CRITICAL) {
        rollover = hour / 24.0;
        release = result.getRolloverReleaseMass() / 1000.0;
        assertTrue(tank.isRolloverOccurred());
      } else if (rollover == 0.0) {
        normalRate = result.getBogMassFlowRate();
        assertEquals(0.0, result.getRolloverReleaseMass());
      }
      assertEquals(heat, enthalpy(tank.getLayers()) - before + gas, 0.01 * heat, "hour " + hour);
    }
    assertEquals(13.5, firstAlarm, 0.5);
    assertEquals(14.75, rollover, 0.5);
    // Lower layer 26,600 t that cools 3 K with 3.4 kJ/kgK, over 510 kJ/kg: about 530 t
    assertEquals(550.0, release, 50.0);
    // Only the heat into the upper half gives gas before the layers mix.
    assertEquals(1645.0, normalRate, 30.0);
    assertEquals(1, tank.getLayers().size());
  }

  private static LNGAgeingScenario scenario(double pressure) {
    SystemInterface cargo = fluid(TOP, 111.65);
    cargo.setPressure(pressure);
    Stream feed = new Stream("cargo", cargo);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    LNGAgeingScenario scenario = new LNGAgeingScenario("tank", feed);
    scenario.setTankVolume(140000.0);
    scenario.setTankPressure(pressure);
    scenario.setSimulationTime(48.0);
    scenario.setTimeStepHours(2.0);
    scenario.setOverallHeatTransferCoeff(WALL);
    return scenario;
  }

  private static LNGAgeingResult last(LNGAgeingScenario scenario) {
    return scenario.getResults().get(scenario.getResults().size() - 1);
  }

  @Test
  void scenarioUsesItsSettings() {
    LNGAgeingScenario plain = scenario(1.013);
    plain.run();
    assertTrue(plain.getResults().get(0).getWobbeIndex() > 50.0);
    assertNotNull(plain.getBogOutletStream());
    assertEquals(last(plain).getBogMassFlowRate(), plain.getBogOutletStream().getFlowRate("kg/hr"), 1.0);
    assertTrue(plain.getBogOutletStream().getFluid().getComponent("nitrogen").getz() > 5.0 * TOP.get("nitrogen"));

    LNGAgeingScenario unloading = scenario(1.013);
    unloading.addOperationalEvent(event(LNGAgeingScenario.OperationalEvent.EventType.UNLOADING, 5.0, 20.0));
    unloading.run();
    assertEquals(100000.0, last(plain).getLiquidVolume() - last(unloading).getLiquidVolume(), 200.0);

    LNGAgeingScenario loading = scenario(1.013);
    loading.setInitialFillingRatio(0.5);
    loading.addOperationalEvent(event(LNGAgeingScenario.OperationalEvent.EventType.LOADING, 5.0, 10.0));
    loading.run();
    assertEquals(120000.0, last(loading).getLiquidVolume(), 700.0);

    LNGAgeingScenario layers = scenario(1.013);
    layers.setNumberOfLayers(2);
    assertThrows(RuntimeException.class, layers::run);
    layers.getHeelManager().setHeelFraction(0.4);
    layers.getHeelManager().setHeelState(BOTTOM, 112.0, 448.0);
    layers.run();
    assertEquals(2, last(layers).getNumberOfLayers());
    assertEquals(137200.0, layers.getResults().get(0).getLiquidVolume(), 1.0);

    LNGAgeingScenario heel = scenario(1.013);
    heel.getHeelManager().setHeelFraction(0.4);
    heel.getHeelManager().setHeelState(BOTTOM, 112.0, 448.0);
    heel.run();
    assertEquals(1, last(heel).getNumberOfLayers());
    double methane = heel.getResults().get(0).getLiquidComposition().get("methane");
    assertTrue(methane > 0.930 && methane < 0.936, "methane " + methane);
  }

  private static LNGAgeingScenario.OperationalEvent event(LNGAgeingScenario.OperationalEvent.EventType type,
      double start, double hours) {
    LNGAgeingScenario.OperationalEvent event = new LNGAgeingScenario.OperationalEvent(type, start, hours);
    event.setRateM3PerHour(5000.0);
    return event;
  }

  /** ISO 6578 gave 8.7 kg/m3 here. GERG-2008 gives 418.4 kg/m3 at 129.0 K and 407.5 kg/m3 at 135.8 K for this LNG. */
  @Test
  void warmCargoHasTheDensityOfALiquid() {
    LNGAgeingScenario warm = scenario(5.0);
    warm.run();
    assertEquals(407.0, warm.getResults().get(0).getDensity(), 1.5);
    assertTrue(last(warm).getTemperature() > 130.0);
    assertEquals(407.45 + 1.616 * (135.8 - last(warm).getTemperature()), last(warm).getDensity(), 0.7);
  }

  /** The GERG-2008 option gave the density of ISO 6578 before. Reference data for methane at 111.7 K: 422.4 kg/m3. */
  @Test
  void gergOptionIsUsed() {
    LNGTankLayeredModel iso = tank(TOP, 60000.0);
    LNGTankLayeredModel gerg = tank(TOP, 60000.0);
    gerg.setUseGERG2008(true);
    double isoDensity = iso.step(1.0, OUTSIDE).getDensity();
    double gergDensity = gerg.step(1.0, OUTSIDE).getDensity();
    assertEquals(isoDensity, gergDensity, 0.002 * isoDensity);
    assertTrue(Math.abs(isoDensity - gergDensity) > 1.0e-3);
  }
}
package neqsim.process.equipment.subsea;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.mechanicaldesign.subsea.SubseaBoosterMechanicalDesign;
import neqsim.process.mechanicaldesign.subsea.SubseaCostEstimator;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests that a subsea booster follows its pressure settings, and that power and outlet temperature are those of a
 * NeqSim compressor or pump. All fluids are invented.
 *
 * @author ESOL
 * @version 1.0
 */
class SubseaBoosterTest {
  /** Relative tolerance for results that come from the same calculation. */
  private static final double SAME_CALCULATION = 1.0e-6;

  /**
   * Creates a natural gas stream of 200 t/h at 40 bara and 30 C.
   *
   * @return gas stream that has been run
   */
  private static Stream gasStream() {
    SystemInterface gas = new SystemSrkEos(303.15, 40.0);
    gas.addComponent("methane", 0.88);
    gas.addComponent("ethane", 0.07);
    gas.addComponent("propane", 0.03);
    gas.addComponent("n-butane", 0.02);
    return runStream(gas, 200000.0);
  }

  /**
   * Creates an oil stream of 300 t/h at 30 bara and 50 C.
   *
   * @param methane mole fraction of methane: 0.05 gives only liquid, 0.4 and 0.7 give gas and liquid
   * @return oil stream that has been run
   */
  private static Stream oilStream(double methane) {
    SystemInterface oil = new SystemSrkEos(323.15, 30.0);
    oil.addComponent("methane", methane);
    oil.addComponent("propane", 0.05);
    oil.addComponent("nC10", 0.95 - methane);
    return runStream(oil, 300000.0);
  }

  /**
   * Creates and runs a stream.
   *
   * @param fluid fluid at stream temperature and pressure
   * @param massFlow mass flow in kg/hr
   * @return stream that has been run
   */
  private static Stream runStream(SystemInterface fluid, double massFlow) {
    fluid.setMixingRule("classic");
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(massFlow, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Checks that the shaft power equals the increase in enthalpy flow from inlet to outlet.
   *
   * @param booster booster that has been run
   */
  private static void assertEnergyBalance(SubseaBooster booster) {
    SystemInterface inlet = booster.getInletStream().getFluid().clone();
    SystemInterface outlet = booster.getOutletStream().getFluid().clone();
    inlet.init(3);
    outlet.init(3);
    double enthalpyRise = outlet.getEnthalpy() - inlet.getEnthalpy();
    assertEquals(enthalpyRise, booster.getPower(), 0.01 * enthalpyRise);
  }

  /** The pressure ratio decides the outlet pressure, and the power is that of a compressor. */
  @Test
  void pressureRatioGivesOutletPressureAndCompressorPower() {
    Stream feed = gasStream();
    SubseaBooster booster = SubseaBooster.createWetGasCompressor("booster", feed, 2.0);
    booster.run();

    Compressor compressor = new Compressor("compressor", feed);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.75);
    compressor.setOutletPressure(80.0);
    compressor.run();

    assertEquals(80.0, booster.getOutletStream().getPressure(), 1.0e-9);
    assertEquals(80.0, booster.getOutletPressure(), 1.0e-9);
    assertEquals(40.0, booster.getDifferentialPressure(), 1.0e-9);
    assertEquals(compressor.getPower(), booster.getPower(), SAME_CALCULATION * compressor.getPower());
    assertEquals(compressor.getOutletStream().getTemperature(), booster.getOutletStream().getTemperature(), 1.0e-6);
    // Ideal gas estimate of the size: 55.6 kg/s, about 125 kJ/kg
    assertEquals(7.0, booster.getPower("MW"), 0.3);
    assertEnergyBalance(booster);
  }

  /** Pump power and heating are those of a pump for liquid and for a mixture with much gas. */
  @Test
  void pumpFollowsNeqSimPumpWithAndWithoutGas() {
    for (double methane : new double[] {0.05, 0.4, 0.7}) {
      Stream feed = oilStream(methane);
      SubseaBooster booster = SubseaBooster.createMultiphasePump("booster", feed, 100.0);
      booster.run();

      Pump pump = new Pump("pump", feed);
      pump.setIsentropicEfficiency(0.75);
      pump.setOutletPressure(100.0);
      pump.run();

      assertEquals(pump.getPower(), booster.getPower(), SAME_CALCULATION * pump.getPower());
      assertEquals(pump.getOutletStream().getTemperature(), booster.getOutletStream().getTemperature(), 1.0e-6);
      assertEnergyBalance(booster);
    }
  }

  /** The differential pressure is added to the inlet pressure, also when the inlet pressure changes. */
  @Test
  void differentialPressureFollowsInletPressure() {
    Stream feed = oilStream(0.4);
    SubseaBooster booster = new SubseaBooster("booster", feed);
    booster.setDifferentialPressure(40.0);
    booster.run();
    assertEquals(70.0, booster.getOutletStream().getPressure(), 1.0e-9);
    assertEquals(70.0 / 30.0, booster.getPressureRatio(), 1.0e-12);

    feed.setPressure(35.0, "bara");
    feed.run();
    booster.run();
    assertEquals(75.0, booster.getOutletStream().getPressure(), 1.0e-9);
  }

  /** The pressure setting given last decides, whichever of the three it is. */
  @Test
  void lastPressureSettingDecides() {
    SubseaBooster booster = SubseaBooster.createWetGasCompressor("booster", gasStream(), 2.0);
    booster.setOutletPressure(120.0);
    assertEquals(120.0, booster.getOutletPressure(), 1.0e-12);
    assertEquals(3.0, booster.getPressureRatio(), 1.0e-12);
    booster.setDifferentialPressure(25.0);
    assertEquals(65.0, booster.getOutletPressure(), 1.0e-12);
    booster.setPressureRatio(1.5);
    assertEquals(60.0, booster.getOutletPressure(), 1.0e-12);
    booster.setOutletPressure(79.0, "barg");
    booster.run();
    assertEquals(80.01325, booster.getOutletStream().getPressure(), 1.0e-3);
  }

  /** More pressure needs more power, and a changed efficiency or type is used in the next run. */
  @Test
  void changedSettingsChangeThePower() {
    SubseaBooster booster = SubseaBooster.createWetGasCompressor("booster", gasStream(), 2.0);
    booster.run();
    double powerAt80Bara = booster.getPower("MW");
    booster.setOutletPressure(120.0);
    booster.run();
    double powerAt120Bara = booster.getPower("MW");
    assertEquals(12.0, powerAt120Bara, 0.3);
    assertTrue(powerAt120Bara > 1.5 * powerAt80Bara);

    booster.setEfficiency(0.6);
    booster.run();
    assertTrue(booster.getPower("MW") > 1.2 * powerAt120Bara);

    booster.setBoosterType(SubseaBooster.BoosterType.MULTIPHASE_PUMP);
    booster.run();
    assertFalse(booster.isCompressor());
    assertEnergyBalance(booster);
  }

  /** The required power is right before the first run and after a change, without changing the outlet stream. */
  @Test
  void requiredPowerUsesPresentSettings() {
    SubseaBooster booster = SubseaBooster.createWetGasCompressor("booster", gasStream(), 2.0);
    assertEquals(0.0, booster.getPower(), 0.0);
    double requiredPower = booster.calculateRequiredPower();
    assertEquals(40.0, booster.getOutletStream().getPressure(), 1.0e-9);
    booster.run();
    assertEquals(booster.getPower("MW"), requiredPower, 1.0e-9);

    booster.setOutletPressure(120.0);
    assertEquals(12.0, booster.calculateRequiredPower(), 0.3);
    assertEquals(80.0, booster.getOutletStream().getPressure(), 1.0e-9);
  }

  /** Required power follows an in-place feed change even before the process runs the booster again. */
  @Test
  void requiredPowerTracksFeedFlow() {
    Stream feed = gasStream();
    SubseaBooster booster = SubseaBooster.createWetGasCompressor("booster", feed, 2.0);
    booster.run();
    double fullPower = booster.getPower("MW");
    feed.setFlowRate(100000.0, "kg/hr");
    feed.run();
    assertEquals(0.5 * fullPower, booster.calculateRequiredPower(), SAME_CALCULATION * fullPower);
    assertEquals(200000.0, booster.getOutletStream().getFlowRate("kg/hr"), 1.0e-3);
  }

  /** A booster without inlet stream uses the design inlet pressure and the power rating. */
  @Test
  void boosterWithoutStreamUsesDesignValues() {
    SubseaBooster booster = new SubseaBooster("booster");
    booster.setDesignInletPressure(60.0);
    booster.setPressureRatio(2.0);
    booster.run();
    assertEquals(120.0, booster.getOutletPressure(), 1.0e-12);
    assertEquals(booster.getPowerRatingMW(), booster.calculateRequiredPower(), 0.0);
  }

  /** Input that can not be used stops with a message instead of giving a result. */
  @Test
  void impossibleInputIsRefused() {
    SubseaBooster booster = new SubseaBooster("booster", oilStream(0.4));
    booster.setOutletPressure(20.0);
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, booster::run);
    assertTrue(error.getMessage().contains("inlet pressure 30.0 bara"), error.getMessage());
    booster.setPressureRatio(0.5);
    assertThrows(IllegalArgumentException.class, booster::run);
    booster.setDifferentialPressure(-1.0);
    assertThrows(IllegalArgumentException.class, booster::run);
    booster.setOutletPressure(Double.NaN);
    assertThrows(IllegalArgumentException.class, booster::run);

    booster.setOutletPressure(100.0);
    for (double efficiency : new double[] {75.0, 0.0, -0.5, Double.NaN}) {
      booster.setEfficiency(efficiency);
      assertThrows(IllegalArgumentException.class, booster::run);
    }
  }

  /** Equal inlet and outlet pressure needs no power. */
  @Test
  void noPressureIncreaseNeedsNoPower() {
    SubseaBooster pump = new SubseaBooster("pump", oilStream(0.4));
    pump.setDifferentialPressure(0.0);
    pump.run();
    assertEquals(0.0, pump.getPower("kW"), 0.1);
    assertEquals(323.15, pump.getOutletStream().getTemperature(), 1.0e-3);

    SubseaBooster compressor = SubseaBooster.createWetGasCompressor("compressor", gasStream(), 1.0);
    compressor.run();
    assertEquals(0.0, compressor.getPower("kW"), 0.1);
  }

  /** A booster that loses its flow uses no power, also when the shut-in pressure is above the set point. */
  @Test
  void boosterWithoutFlowUsesNoPower() {
    Stream feed = gasStream();
    SubseaBooster booster = SubseaBooster.createWetGasCompressor("booster", feed, 2.0);
    booster.setMinimumFlow(1000.0);
    booster.setOutletPressure(80.0);
    booster.run();
    assertTrue(booster.isActive());

    feed.setFlowRate(100.0, "kg/hr");
    feed.setPressure(90.0, "bara");
    feed.run();
    booster.run();
    assertFalse(booster.isActive());
    assertEquals(0.0, booster.getPower(), 0.0);
  }

  /** The booster is part of the power of a process, and of the equipment state. */
  @Test
  void processPowerIncludesBooster() {
    Stream feed = gasStream();
    SubseaBooster booster = SubseaBooster.createWetGasCompressor("booster", feed, 2.0);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(booster);
    process.run();
    assertTrue(booster.getPower() > 0.0);
    assertEquals(booster.getPower("kW"), process.getPower("kW"), 1.0e-6);
    Object reportedPower = booster.getEquipmentState("C", "bara", "kg/hr").get("power").get("value");
    assertEquals(booster.getPower("kW"), (Double) reportedPower, 1.0e-9);
  }

  /** The JSON input from the issue gives 80 bara, and an outlet pressure with a unit is used. */
  @Test
  void jsonProcessUsesPressureSettings() {
    assertEquals(80.0, jsonOutletPressure("\"pressureRatio\": 2.0"), 1.0e-6);
    assertEquals(70.0, jsonOutletPressure("\"differentialPressure\": 30.0"), 1.0e-6);
    assertEquals(90.0, jsonOutletPressure("\"outletPressure\": [90.0, \"bara\"]"), 1.0e-6);
  }

  /**
   * Runs a gas compressor booster from process JSON.
   *
   * @param pressureSetting JSON property that sets the pressure
   * @return pressure of the outlet stream in bara
   */
  private static double jsonOutletPressure(String pressureSetting) {
    String json = "{\"fluid\": {\"model\": \"SRK\", \"temperature\": 303.15, \"pressure\": 40.0, "
        + "\"mixingRule\": \"classic\", \"components\": {\"methane\": 0.9, \"ethane\": 0.1}}, \"process\": ["
        + "{\"type\": \"Stream\", \"name\": \"wells\", \"properties\": {\"flowRate\": [200000.0, \"kg/hr\"], "
        + "\"temperature\": [30.0, \"C\"], \"pressure\": [40.0, \"bara\"]}}, "
        + "{\"type\": \"SubseaBooster\", \"name\": \"booster\", \"inlet\": \"wells\", "
        + "\"properties\": {\"boosterType\": \"WET_GAS_COMPRESSOR\", " + pressureSetting + "}}]}";
    SimulationResult result = ProcessSystem.fromJsonAndRun(json);
    assertFalse(result.isError(), () -> result.getErrors().toString());
    SubseaBooster booster = (SubseaBooster) result.getProcessSystem().getUnit("booster");
    assertTrue(booster.isCompressor());
    return booster.getOutletStream().getPressure();
  }

  /** Motor size and cost use the calculated power in MW, and a dry gas compressor is priced as a compressor. */
  @Test
  void mechanicalDesignUsesCalculatedPower() {
    SubseaBooster booster = SubseaBooster.createWetGasCompressor("booster", gasStream(), 2.0);
    booster.setBoosterType(SubseaBooster.BoosterType.DRY_GAS_COMPRESSOR);
    booster.run();
    SubseaBoosterMechanicalDesign design = booster.getMechanicalDesign();
    design.calcDesign();
    design.calculateCostEstimate();
    // 7.0 MW with 20 % margin is 8.4 MW, and the next standard motor is 10 MW
    assertEquals(10.0, design.getRequiredMotorPower(), 1.0e-12);
    assertEquals(2.0, design.getCalculatedHead(), 1.0e-12);

    SubseaCostEstimator estimator = new SubseaCostEstimator();
    estimator.calculateBoosterCost(10.0, true, booster.getWaterDepth(), false);
    assertEquals(estimator.getEquipmentCost(), design.getEquipmentCostUSD(), 1.0);
  }
}

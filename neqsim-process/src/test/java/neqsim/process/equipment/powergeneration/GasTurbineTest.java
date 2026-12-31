package neqsim.process.equipment.powergeneration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.EnergyBus;
import neqsim.process.equipment.stream.EnergyPortMode;
import neqsim.process.equipment.stream.EnergyStream;
import neqsim.process.equipment.stream.EnergyType;
import neqsim.process.equipment.stream.MechanicalShaft;
import neqsim.process.equipment.stream.Stream;
import neqsim.standards.gasquality.Standard_ISO6976;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

public class GasTurbineTest extends neqsim.NeqSimTest {
  private static final Logger logger = LogManager.getLogger(GasTurbineTest.class);

  /** Logger object for class. */

  static neqsim.thermo.system.SystemInterface testSystem;
  static Stream gasStream;

  @BeforeAll
  static void setUp() {
    testSystem = new SystemSrkEos(298.15, 1.0);
    testSystem.addComponent("methane", 1.0);

    gasStream = new Stream("turbine stream", testSystem);
    gasStream.setFlowRate(1.0, "MSm3/day");
    gasStream.setTemperature(50.0, "C");
    gasStream.setPressure(2.0, "bara");
  }

  /**
   * Calculate an independent molar energy reference for the fuel composition.
   *
   * @param fuel fuel stream
   * @return fuel energy rate in W
   */
  private double molarFuelHeat(Stream fuel) {
    Standard_ISO6976 reference = fuel.getISO6976("molar", 0.0, 15.55);
    reference.calculate();
    return reference.getValue("InferiorCalorificValue") * 1000.0 * fuel.getFlowRate("mole/sec");
  }

  @Test
  void testSetInletStream() {
    GasTurbine gasturb = new GasTurbine("turbine");
    gasturb.setInletStream(gasStream);

    // GasTurbine uses identity equality (see ProcessEqualityIdentityTest), so the setter is
    // verified on the resulting state rather than by comparing against a second instance.
    GasTurbine reference = new GasTurbine("turbine", gasStream);
    Assertions.assertSame(gasStream, gasturb.getInletStream());
    Assertions.assertSame(reference.getInletStream(), gasturb.getInletStream());
    assertNotNull(gasturb.airStream);
    assertNotNull(gasturb.airCompressor);
  }

  @Test
  void testStreamConstructorInitializesAirSide() {
    GasTurbine gasturb = new GasTurbine("turbine", gasStream);

    assertNotNull(gasturb.airStream);
    assertNotNull(gasturb.airCompressor);
  }

  @Test
  void testRun() {
    gasStream.run();
    GasTurbine gasturb = new GasTurbine("turbine", gasStream);

    gasturb.run();

    logger.info("power generated " + gasturb.getPower() / 1.0e6);
    logger.info("heat generated " + gasturb.getHeat() / 1.0e6);

    // The Brayton cycle must produce a finite, non-zero net shaft power and reject heat.
    Assertions.assertTrue(Double.isFinite(gasturb.getPower()), "power must be finite");
    Assertions.assertTrue(gasturb.getPower() > 0.0, "net power must be positive");
    Assertions.assertTrue(Double.isFinite(gasturb.getHeat()), "heat must be finite");
  }

  @Test
  void detailedCycleClosesFuelEnergyAndPublishesCombustionExhaust() {
    double previousPower = 0.0;
    for (double flowRate : new double[] {1000.0, 2000.0}) {
      SystemInterface fluid = new SystemSrkEos(323.15, 2.0);
      fluid.addComponent("methane", 1.0);
      Stream fuel = new Stream("methane fuel", fluid);
      fuel.setFlowRate(flowRate, "kg/hr");
      fuel.run();
      GasTurbine turbine = new GasTurbine("detailed cycle", fuel);
      turbine.run();

      Standard_ISO6976 calorificValue = fuel.getISO6976("molar", 0.0, 0.0);
      calorificValue.calculate();
      double fuelMoles = fuel.getFlowRate("mole/sec");
      double fuelHeat = calorificValue.getValue("InferiorCalorificValue") * 1000.0 * fuelMoles;
      SystemInterface air = turbine.airStream.getFluid();
      SystemInterface exhaust = turbine.getOutletStream().getFluid();
      fuel.getFluid().init(2);
      air.init(2);
      exhaust.init(2);

      Assertions.assertTrue(turbine.getPower() > 0.0 && turbine.getPower() < fuelHeat);
      Assertions.assertTrue(turbine.getHeat() > 0.0);
      Assertions.assertTrue(exhaust.getTemperature() > 288.15);
      assertEquals(fuelHeat + fuel.getFluid().getEnthalpy() + air.getEnthalpy(),
          turbine.getPower() + exhaust.getEnthalpy(), fuelHeat * 1.0e-6);
      HRSG recovery = new HRSG("exhaust recovery", turbine.getOutletStream());
      recovery.run();
      Assertions.assertTrue(recovery.getHeatTransferred("W") > 0.0);
      Assertions.assertTrue(recovery.getHeatTransferred("W") < turbine.getHeat());
      recovery.getOutletStream().getFluid().init(2);
      assertEquals(exhaust.getEnthalpy(),
          recovery.getHeatTransferred("W") + recovery.getOutletStream().getFluid().getEnthalpy(), fuelHeat * 1.0e-6);
      // Database molecular weights are rounded independently; atom balances are exact.
      double inletMass = fuel.getFlowRate("kg/sec") + turbine.airStream.getFlowRate("kg/sec");
      assertEquals(inletMass, exhaust.getFlowRate("kg/sec"), inletMass * 1.0e-5);
      assertEquals(0.0, exhaust.getComponent("methane").getNumberOfmoles(), 1.0e-10);
      assertEquals(air.getComponent("CO2").getNumberOfmoles() + fuelMoles,
          exhaust.getComponent("CO2").getNumberOfmoles(), fuelMoles * 1.0e-8);
      assertEquals(air.getComponent("oxygen").getNumberOfmoles() - 2.0 * fuelMoles,
          exhaust.getComponent("oxygen").getNumberOfmoles(), fuelMoles * 1.0e-8);
      assertEquals(air.getComponent("water").getNumberOfmoles() + 2.0 * fuelMoles,
          exhaust.getComponent("water").getNumberOfmoles(), fuelMoles * 1.0e-8);
      if (previousPower > 0.0) {
        assertEquals(2.0 * previousPower, turbine.getPower(), turbine.getPower() * 1.0e-6);
      }
      previousPower = turbine.getPower();
    }
  }

  /**
   * Turbine with 1 kg/s of methane and a compressor efficiency of 0.86, as in issue 1061.
   *
   * @param pressure combustion pressure in bara
   * @return turbine that is not run
   */
  private static GasTurbine methaneTurbine(double pressure) {
    GasTurbine turbine = new GasTurbine("GT", methaneFuel());
    turbine.combustionpressure = pressure;
    turbine.airCompressor.setIsentropicEfficiency(0.86);
    return turbine;
  }

  /** The expander loss lowers the power by the lost work, and the same energy leaves with a hotter exhaust. */
  @Test
  void expanderEfficiencyScalesTheExpanderWork() {
    for (double pressure : new double[] {10.0, 18.0, 25.0}) {
      GasTurbine ideal = methaneTurbine(pressure);
      ideal.setExpanderIsentropicEfficiency(1.0);
      ideal.run();
      GasTurbine turbine = methaneTurbine(pressure);
      assertEquals(0.88, turbine.getExpanderIsentropicEfficiency(), 0.0);
      turbine.run();

      double compressorPower = ideal.airCompressor.getPower();
      double expected = 0.88 * (ideal.getPower() + compressorPower) - compressorPower;
      assertEquals(expected, turbine.getPower(), 1.0e-4 * expected);
      double exhaustRise = turbine.getOutletStream().getTemperature() - ideal.getOutletStream().getTemperature();
      Assertions.assertTrue(exhaustRise > 30.0, "exhaust is " + exhaustRise + " K hotter");
      assertEquals(ideal.getPower() + ideal.getHeat(), turbine.getPower() + turbine.getHeat(),
          1.0e-4 * ideal.getHeat());
    }
  }

  /** A simple cycle at 18 bara has an efficiency of 35 to 42 percent, not 48. */
  @Test
  void defaultSimpleCycleEfficiencyIsRealistic() {
    GasTurbine turbine = methaneTurbine(18.0);
    turbine.run();
    assertEquals(0.385, turbine.getThermalEfficiency(), 0.035);
  }

  /** A combustor loss gives less power, and no loss is the default. */
  @Test
  void combustorPressureLossLowersThePower() {
    GasTurbine turbine = methaneTurbine(18.0);
    assertEquals(0.0, turbine.getCombustorPressureLossFraction(), 0.0);
    turbine.run();
    double withoutLoss = turbine.getPower();
    turbine.setCombustorPressureLossFraction(0.04);
    turbine.run();
    Assertions.assertTrue(turbine.getPower() < 0.995 * withoutLoss && turbine.getPower() > 0.95 * withoutLoss,
        "power " + turbine.getPower() + " W, without loss " + withoutLoss + " W");
    turbine.setCombustorPressureLossFraction(0.95);
    Assertions.assertThrows(IllegalStateException.class, turbine::run);
  }

  /** The expander does not affect a turbine with a specified thermal efficiency. */
  @Test
  void specifiedThermalEfficiencyIgnoresTheExpander() {
    GasTurbine turbine = methaneTurbine(18.0);
    turbine.setThermalEfficiency(0.36);
    turbine.run();
    double power = turbine.getPower();
    turbine.setExpanderIsentropicEfficiency(0.7);
    turbine.run();
    assertEquals(power, turbine.getPower(), 1.0e-9 * power);
  }

  /** Values outside the physical range are refused, and the earlier value stays. */
  @Test
  void expanderAndCombustorRefuseWrongInput() {
    GasTurbine turbine = new GasTurbine("GT");
    for (double efficiency : new double[] {0.0, -0.1, 1.01, 88.0, Double.NaN}) {
      Assertions.assertThrows(IllegalArgumentException.class,
          () -> turbine.setExpanderIsentropicEfficiency(efficiency));
    }
    for (double loss : new double[] {-0.01, 1.0, 4.0, Double.NaN}) {
      Assertions.assertThrows(IllegalArgumentException.class, () -> turbine.setCombustorPressureLossFraction(loss));
    }
    assertEquals(0.88, turbine.getExpanderIsentropicEfficiency(), 0.0);
    assertEquals(0.0, turbine.getCombustorPressureLossFraction(), 0.0);
  }

  /** The detailed efficiency is an output and must never turn the next run into a specified-efficiency run. */
  @Test
  void methaneExhaustIncludesAirAndReportsDetailedEfficiency() {
    SystemInterface fluid = new SystemSrkEos(298.15, 30.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    Stream fuel = new Stream("Fuel", fluid);
    GasTurbine turbine = new GasTurbine("GT", fuel);
    assertEquals(0.0, turbine.getThermalEfficiency(), 0.0);
    Assertions.assertTrue(Double.isNaN(turbine.getHeatRate()));
    for (double massFlow : new double[] {1.0, 2.0}) {
      fuel.setFlowRate(massFlow, "kg/sec");
      fuel.run();
      turbine.run();
      SystemInterface air = turbine.airStream.getFluid();
      SystemInterface exhaust = turbine.getOutletStream().getFluid();
      double methane = fuel.getFlowRate("mole/sec");
      assertEquals(methane, exhaust.getComponent("CO2").getNumberOfmoles() - air.getComponent("CO2").getNumberOfmoles(),
          1.0e-6);
      assertEquals(2.0 * methane,
          exhaust.getComponent("water").getNumberOfmoles() - air.getComponent("water").getNumberOfmoles(), 1.0e-6);
      double inletMass = massFlow + air.getFlowRate("kg/sec");
      assertEquals(inletMass, exhaust.getFlowRate("kg/sec"), inletMass * 1.0e-5);
      Standard_ISO6976 lhv = fuel.getISO6976("molar", 0.0, 0.0);
      lhv.calculate();
      double fuelHeat = lhv.getValue("InferiorCalorificValue") * 1000.0 * methane;
      assertEquals(0.0, turbine.getSpecifiedThermalEfficiency(), 0.0);
      assertEquals(turbine.getPower() / fuelHeat, turbine.getThermalEfficiency(), 1.0e-9);
      assertEquals(3600.0 * fuelHeat / turbine.getPower(), turbine.getHeatRate(), 1.0e-5);
    }
    turbine.setThermalEfficiency(0.35);
    turbine.run();
    assertEquals(0.35, turbine.getThermalEfficiency(), 1.0e-9);
    turbine.setThermalEfficiency(0.0);
    assertEquals(0.0, turbine.getThermalEfficiency(), 0.0);
    Assertions.assertTrue(Double.isNaN(turbine.getHeatRate()));
    turbine.run();
    Assertions.assertTrue(turbine.getThermalEfficiency() > 0.0 && turbine.getThermalEfficiency() < 0.35);
  }

  /**
   * Fuel stream of pure methane, 1 kg/s at 30 bara.
   *
   * @return fuel stream that has been run
   */
  private static Stream methaneFuel() {
    SystemInterface fluid = new SystemSrkEos(298.15, 30.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    Stream fuel = new Stream("Fuel", fluid);
    fuel.setFlowRate(1.0, "kg/sec");
    fuel.run();
    return fuel;
  }

  /** The default air is outdoor air, so nearly all CO2 in the exhaust comes from the fuel. */
  @Test
  void defaultAirAddsLittleCarbonDioxideToTheExhaust() {
    SystemInterface recipe = new neqsim.thermo.Fluid().create("combustion air");
    assertEquals(0.0004, recipe.getComponent("CO2").getz(), 1.0e-5);
    assertEquals(0.010, recipe.getComponent("water").getz(), 1.0e-4);
    assertEquals(0.78084 / 0.20946, recipe.getComponent("nitrogen").getz() / recipe.getComponent("oxygen").getz(),
        1.0e-9);

    Stream fuel = methaneFuel();
    GasTurbine detailed = new GasTurbine("detailed cycle", fuel);
    detailed.run();
    GasTurbine powerDemand = new GasTurbine("power demand", methaneFuel());
    powerDemand.setThermalEfficiency(0.35);
    powerDemand.setRequiredPower(10.0, "MW");
    powerDemand.run();
    for (GasTurbine turbine : new GasTurbine[] {detailed, powerDemand}) {
      double carbon = turbine.getInletStream().getFlowRate("mole/sec");
      double exhaustCO2 = turbine.getOutletStream().getFluid().getComponent("CO2").getNumberOfmoles();
      assertEquals(1.01, exhaustCO2 / carbon, 0.005, turbine.getName());
    }
  }

  /** The humidity sets the water content, and the dry air keeps its composition. */
  @Test
  void ambientAirSetsTemperatureAndWaterContent() {
    GasTurbine turbine = new GasTurbine("GT", methaneFuel());
    turbine.run();
    double defaultPower = turbine.getPower();

    // Saturation pressure of water in kPa from steam tables: 4.247 at 30 C, and 0.260 over ice at -10 C.
    double[][] cases = {{30.0, 0.8, 0.8 * 4.247 / 101.325}, {-10.0, 1.0, 0.260 / 101.325}, {15.0, 0.0, 0.0}};
    for (double[] ambient : cases) {
      turbine.setAmbientAir(ambient[0], "C", ambient[1]);
      turbine.run();
      SystemInterface air = turbine.airStream.getFluid();
      assertEquals(ambient[0] + 273.15, air.getTemperature(), 1.0e-9);
      assertEquals(ambient[2], air.getComponent("water").getz(), 0.002 * ambient[2] + 1.0e-12);
      assertEquals(0.78084 / 0.20946, air.getComponent("nitrogen").getz() / air.getComponent("oxygen").getz(), 1.0e-9);

      GasTurbine unused = new GasTurbine("not run before", methaneFuel());
      unused.setAmbientAir(ambient[0], "C", ambient[1]);
      unused.run();
      assertEquals(unused.getPower(), turbine.getPower(), 1.0e-6 * unused.getPower());
      assertEquals(unused.airStream.getFlowRate("mole/sec"), turbine.airStream.getFlowRate("mole/sec"), 1.0e-6);
      double carbon = turbine.getInletStream().getFlowRate("mole/sec");
      assertEquals(air.getComponent("water").getNumberOfmoles() + 2.0 * carbon,
          turbine.getOutletStream().getFluid().getComponent("water").getNumberOfmoles(), 1.0e-6);
    }
    turbine.setAmbientAir(30.0, "C", 0.6);
    turbine.run();
    Assertions.assertTrue(turbine.getPower() < defaultPower, "warm air takes more compressor work");
  }

  /** Wrong input is refused by name and leaves the air as it was. */
  @Test
  void ambientAirRefusesWrongInput() {
    GasTurbine turbine = new GasTurbine("GT", methaneFuel());
    double water = turbine.airStream.getFluid().getComponent("water").getz();
    for (double humidity : new double[] {-0.01, 1.01, 60.0, Double.NaN}) {
      Assertions.assertThrows(IllegalArgumentException.class, () -> turbine.setAmbientAir(15.0, "C", humidity));
    }
    for (double temperature : new double[] {-61.0, 61.0, 288.15, Double.NaN}) {
      Assertions.assertThrows(IllegalArgumentException.class, () -> turbine.setAmbientAir(temperature, "C", 0.6));
    }
    Assertions.assertThrows(RuntimeException.class, () -> turbine.setAmbientAir(15.0, "bar", 0.6));
    assertEquals(water, turbine.airStream.getFluid().getComponent("water").getz(), 0.0);
    assertEquals(288.15, turbine.airStream.getTemperature(), 1.0e-9);

    SystemInterface dryAir = new SystemSrkEos(288.15, 1.01325);
    dryAir.addComponent("nitrogen", 0.79);
    dryAir.addComponent("oxygen", 0.21);
    dryAir.setMixingRule("classic");
    turbine.airStream = new Stream("dry air", dryAir);
    Assertions.assertThrows(IllegalArgumentException.class, () -> turbine.setAmbientAir(15.0, "C", 0.6));
  }

  @Test
  void testIdealAiFuelRatio() {
    testSystem = new SystemSrkEos(298.15, 1.0);
    testSystem.addComponent("nitrogen", 1.0);
    testSystem.addComponent("CO2", 2.0);
    testSystem.addComponent("methane", 92.0);
    testSystem.addComponent("ethane", 4.0);
    testSystem.addComponent("propane", 2.0);
    testSystem.addComponent("i-butane", 0.5);
    testSystem.addComponent("n-butane", 0.5);
    testSystem.addComponent("n-pentane", 0.01);
    testSystem.addComponent("i-pentane", 0.01);
    testSystem.addComponent("n-hexane", 0.001);

    gasStream = new Stream("turbine stream", testSystem);
    gasStream.setFlowRate(1.0, "MSm3/day");
    gasStream.setTemperature(50.0, "C");
    gasStream.setPressure(2.0, "bara");

    GasTurbine gasturb = new GasTurbine("turbine");
    gasturb.setInletStream(gasStream);
    double AFR = gasturb.calcIdealAirFuelRatio();
    assertEquals(15.8430086719654, AFR, 0.0001);
  }

  @Test
  void testSimpleCycleThermalEfficiencyPower() {
    SystemSrkEos fuel = new SystemSrkEos(298.15, 20.0);
    fuel.addComponent("methane", 0.9);
    fuel.addComponent("ethane", 0.1);
    fuel.setMixingRule("classic");
    Stream fuelStream = new Stream("fuel", fuel);
    fuelStream.setFlowRate(5000.0, "kg/hr");
    fuelStream.setTemperature(25.0, "C");
    fuelStream.setPressure(20.0, "bara");
    fuelStream.run();

    double fuelHeat = molarFuelHeat(fuelStream);

    GasTurbine gasturb = new GasTurbine("turbine", fuelStream);
    gasturb.setThermalEfficiency(0.35);
    MechanicalShaft shaft = new MechanicalShaft("GT shaft");
    EnergyBus heatBus = new EnergyBus("exhaust heat bus", EnergyType.HEAT);
    gasturb.connectEnergyStream("shaftPower", shaft, EnergyPortMode.CALCULATED);
    gasturb.connectEnergyStream("exhaustHeat", heatBus, EnergyPortMode.CALCULATED);
    gasturb.run();

    // Net shaft power must equal efficiency x fuel LHV, and exhaust heat the remainder.
    assertEquals(0.35 * fuelHeat, gasturb.getPower(), Math.abs(0.35 * fuelHeat) * 1e-6);
    assertEquals(fuelHeat - gasturb.getPower(), gasturb.getHeat(), Math.abs(fuelHeat) * 1e-6);
    assertEquals(gasturb.getPower(), shaft.getNetPower(), Math.abs(gasturb.getPower()) * 1e-9);
    assertEquals(gasturb.getHeat(), heatBus.getNetPower(), Math.abs(gasturb.getHeat()) * 1e-9);
    // Realistic simple-cycle efficiency, unlike the very low detailed-cycle default at 2.5 bara.
    Assertions.assertTrue(gasturb.getPower() / fuelHeat > 0.30, "simple-cycle efficiency must be realistic");
  }

  @Test
  void testHeatRateMapsToEfficiency() {
    GasTurbine gasturb = new GasTurbine("turbine");
    gasturb.setHeatRate(10286.0);
    assertEquals(0.35, gasturb.getThermalEfficiency(), 1e-3);
    assertEquals(10286.0, gasturb.getHeatRate(), 1.0);
  }

  @Test
  void testThermalEfficiencyValidation() {
    GasTurbine gasturb = new GasTurbine("turbine");
    Assertions.assertThrows(IllegalArgumentException.class, () -> gasturb.setThermalEfficiency(1.5));
    Assertions.assertThrows(IllegalArgumentException.class, () -> gasturb.setThermalEfficiency(-0.1));
    Assertions.assertThrows(IllegalArgumentException.class, () -> gasturb.setHeatRate(0.0));
  }

  @Test
  void testPowerDemandModeSizesFuel() {
    SystemSrkEos fuel = new SystemSrkEos(298.15, 20.0);
    fuel.addComponent("methane", 0.9);
    fuel.addComponent("ethane", 0.1);
    fuel.setMixingRule("classic");
    Stream fuelStream = new Stream("fuel", fuel);
    fuelStream.setFlowRate(1000.0, "kg/hr");
    fuelStream.setTemperature(25.0, "C");
    fuelStream.setPressure(20.0, "bara");
    fuelStream.run();

    double efficiency = 0.34;
    double requiredPowerW = 30.0e6; // 30 MW
    GasTurbine gasturb = new GasTurbine("turbine", fuelStream);
    gasturb.setThermalEfficiency(efficiency);
    gasturb.setRequiredPower(30.0, "MW");
    Assertions.assertTrue(gasturb.isPowerDemandMode(), "turbine must be in power-demand mode");
    gasturb.run();

    // The turbine must deliver exactly the required power.
    assertEquals(requiredPowerW, gasturb.getPower(), requiredPowerW * 1e-6);
    // The sized fuel flow must close the energy balance: power = efficiency x fuel LHV.
    double fuelHeat = molarFuelHeat(fuelStream);
    assertEquals(requiredPowerW, efficiency * fuelHeat, requiredPowerW * 1e-4);
    // Fuel flow must be positive and finite.
    Assertions.assertTrue(gasturb.getFuelFlowRate("mole/sec") > 0.0, "fuel flow must be positive");
    Assertions.assertTrue(Double.isFinite(gasturb.getFuelFlowRate("Sm3/day")), "fuel flow finite");

    // Doubling the required power must roughly double the fuel demand.
    double fuelAt30 = gasturb.getFuelFlowRate("Sm3/sec");
    gasturb.setRequiredPower(60.0, "MW");
    gasturb.run();
    assertEquals(2.0 * fuelAt30, gasturb.getFuelFlowRate("Sm3/sec"), 2.0 * fuelAt30 * 1e-3);
  }

  @Test
  void testShaftEnergyStreamSetsPowerDemand() {
    SystemSrkEos fuel = new SystemSrkEos(298.15, 20.0);
    fuel.addComponent("methane", 1.0);
    fuel.setMixingRule("classic");
    Stream fuelStream = new Stream("fuel", fuel);
    fuelStream.setFlowRate(1000.0, "kg/hr");
    fuelStream.run();

    EnergyStream requestedPower = new EnergyStream("shaft demand", EnergyType.SHAFT_WORK);
    requestedPower.setDuty(20.0, "MW");
    GasTurbine gasturb = new GasTurbine("turbine", fuelStream);
    gasturb.setThermalEfficiency(0.35);
    gasturb.setEnergyStream(requestedPower);
    gasturb.run();

    assertEquals(20.0, gasturb.getPower() / 1.0e6, 1e-9);
  }

  @Test
  void testPowerDemandModeRequiresEfficiency() {
    SystemSrkEos fuel = new SystemSrkEos(298.15, 20.0);
    fuel.addComponent("methane", 1.0);
    fuel.setMixingRule("classic");
    Stream fuelStream = new Stream("fuel", fuel);
    fuelStream.setFlowRate(1000.0, "kg/hr");
    fuelStream.run();

    GasTurbine gasturb = new GasTurbine("turbine", fuelStream);
    gasturb.setRequiredPower(10.0, "MW"); // no thermal efficiency set
    Assertions.assertThrows(RuntimeException.class, () -> gasturb.run());
  }

  @Test
  void testDrivenLoadAutoSizesFuel() {
    // A compressor as the driven shaft load.
    SystemSrkEos process = new SystemSrkEos(298.15, 20.0);
    process.addComponent("methane", 0.9);
    process.addComponent("ethane", 0.1);
    process.setMixingRule("classic");
    Stream procStream = new Stream("process gas", process);
    procStream.setFlowRate(50000.0, "kg/hr");
    procStream.setTemperature(30.0, "C");
    procStream.setPressure(20.0, "bara");
    procStream.run();
    neqsim.process.equipment.compressor.Compressor comp = new neqsim.process.equipment.compressor.Compressor(
        "load compressor", procStream);
    comp.setOutletPressure(60.0, "bara");
    comp.run();
    double loadPowerW = comp.getPower();
    Assertions.assertTrue(loadPowerW > 0.0, "load compressor power must be positive");

    // Fuel gas for the turbine.
    SystemSrkEos fuel = new SystemSrkEos(298.15, 20.0);
    fuel.addComponent("methane", 0.9);
    fuel.addComponent("ethane", 0.1);
    fuel.setMixingRule("classic");
    Stream fuelStream = new Stream("fuel", fuel);
    fuelStream.setFlowRate(1000.0, "kg/hr");
    fuelStream.run();

    double efficiency = 0.34;
    double auxMW = 5.0;
    GasTurbine gasturb = new GasTurbine("turbine", fuelStream);
    gasturb.setThermalEfficiency(efficiency);
    gasturb.addDrivenLoad(comp);
    gasturb.setAuxiliaryLoad(auxMW, "MW");
    Assertions.assertTrue(gasturb.isPowerDemandMode(), "turbine must be in power-demand mode");
    gasturb.run();

    double expectedPower = loadPowerW + auxMW * 1.0e6;
    assertEquals(expectedPower, gasturb.getAggregatedLoadPowerW(), expectedPower * 1e-6);
    // The turbine delivers exactly the aggregated driven power.
    assertEquals(expectedPower, gasturb.getPower(), expectedPower * 1e-6);
    // The fuel flow closes the energy balance: aggregated power = efficiency x fuel LHV.
    double fuelHeat = molarFuelHeat(fuelStream);
    assertEquals(expectedPower, efficiency * fuelHeat, expectedPower * 1e-4);
    Assertions.assertEquals(1, gasturb.getDrivenLoads().size());
  }
}

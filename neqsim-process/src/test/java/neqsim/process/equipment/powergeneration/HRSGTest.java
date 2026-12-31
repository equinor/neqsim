package neqsim.process.equipment.powergeneration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.util.steam.Iapws_if97;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for the HRSG class.
 */
class HRSGTest {

  private SystemSrkEos exhaustGas;
  private Stream exhaustStream;

  @BeforeEach
  void setUp() {
    // Simulate a hot exhaust gas
    exhaustGas = new SystemSrkEos(273.15 + 550.0, 1.01325);
    exhaustGas.addComponent("nitrogen", 0.75);
    exhaustGas.addComponent("CO2", 0.05);
    exhaustGas.addComponent("water", 0.10);
    exhaustGas.addComponent("oxygen", 0.10);
    exhaustGas.setMixingRule("classic");

    exhaustStream = new Stream("GT exhaust", exhaustGas);
    exhaustStream.setFlowRate(100.0, "kg/sec");
    exhaustStream.setTemperature(550.0, "C");
    exhaustStream.setPressure(1.01325, "bara");
  }

  @Test
  void testHRSGTransfersHeat() {
    ProcessSystem process = new ProcessSystem();
    process.add(exhaustStream);

    HRSG hrsg = new HRSG("HRSG-1", exhaustStream);
    hrsg.setSteamPressure(40.0);
    hrsg.setSteamTemperature(400.0, "C");
    hrsg.setApproachTemperature(15.0);
    hrsg.setEffectiveness(0.85);
    process.add(hrsg);
    process.run();

    double heatTransferred = hrsg.getHeatTransferred();
    assertTrue(heatTransferred > 0, "HRSG should transfer heat, got: " + heatTransferred);
  }

  @Test
  void testHRSGSteamProduction() {
    ProcessSystem process = new ProcessSystem();
    process.add(exhaustStream);

    HRSG hrsg = new HRSG("HRSG-1", exhaustStream);
    hrsg.setSteamPressure(40.0);
    hrsg.setSteamTemperature(400.0, "C");
    hrsg.setApproachTemperature(15.0);
    hrsg.setEffectiveness(0.85);
    process.add(hrsg);
    process.run();

    double steamFlowKg = hrsg.getSteamFlowRate("kg/hr");
    assertTrue(steamFlowKg > 0, "Steam flow should be positive, got: " + steamFlowKg);
  }

  @Test
  void testHRSGCoolsGas() {
    ProcessSystem process = new ProcessSystem();
    process.add(exhaustStream);

    HRSG hrsg = new HRSG("HRSG-1", exhaustStream);
    hrsg.setSteamPressure(40.0);
    hrsg.setSteamTemperature(400.0, "C");
    hrsg.setApproachTemperature(15.0);
    hrsg.setEffectiveness(0.85);
    process.add(hrsg);
    process.run();

    double gasOutTemp = hrsg.getGasOutletTemperature();
    double gasInTemp = exhaustStream.getTemperature();
    assertTrue(gasOutTemp < gasInTemp, "Gas outlet temperature should be lower than inlet");
  }

  @Test
  void testHeatUnits() {
    ProcessSystem process = new ProcessSystem();
    process.add(exhaustStream);

    HRSG hrsg = new HRSG("HRSG-1", exhaustStream);
    hrsg.setSteamPressure(40.0);
    hrsg.setSteamTemperature(400.0, "C");
    hrsg.setEffectiveness(0.85);
    process.add(hrsg);
    process.run();

    double heatW = hrsg.getHeatTransferred("W");
    double heatkW = hrsg.getHeatTransferred("kW");
    double heatMW = hrsg.getHeatTransferred("MW");

    assertTrue(Math.abs(heatW / 1000.0 - heatkW) < 0.001);
    assertTrue(Math.abs(heatW / 1.0e6 - heatMW) < 0.000001);
  }

  /**
   * Build a gas turbine flue gas stream.
   *
   * @param temperatureC gas temperature in C
   * @return run stream of 90 kg/s flue gas
   */
  private Stream flueGas(double temperatureC) {
    SystemSrkEos gas = new SystemSrkEos(273.15 + temperatureC, 1.01325);
    gas.addComponent("nitrogen", 0.745);
    gas.addComponent("oxygen", 0.13);
    gas.addComponent("CO2", 0.035);
    gas.addComponent("water", 0.08);
    gas.addComponent("argon", 0.009);
    gas.setMixingRule("classic");
    Stream stream = new Stream("flue gas", gas);
    stream.setFlowRate(90.0, "kg/sec");
    stream.run();
    return stream;
  }

  /**
   * Total gas enthalpy at a temperature.
   *
   * @param stream gas stream
   * @param temperature temperature in K
   * @return enthalpy in J
   */
  private double gasEnthalpy(Stream stream, double temperature) {
    neqsim.thermo.system.SystemInterface sys = stream.getThermoSystem().clone();
    sys.setTemperature(temperature);
    new ThermodynamicOperations(sys).TPflash();
    sys.init(2);
    return sys.getEnthalpy();
  }

  @Test
  void testPinchLimitsSteamProduction() {
    Stream gas = flueGas(505.0);
    HRSG hrsg = new HRSG("OTSG", gas);
    hrsg.setSteamPressure(25.0);
    hrsg.setSteamTemperature(400.0, "C");
    hrsg.setFeedWaterTemperature(50.0, "C");
    hrsg.setPinchTemperature(12.0);
    hrsg.run();

    double tsat = hrsg.getSteamSaturationTemperature();
    assertEquals(497.1, tsat, 0.5);
    assertTrue(hrsg.getPinchLimited());

    double hSteam = Iapws_if97.h_pt(2.5, 673.15) * 1000.0;
    double hFw = Iapws_if97.h_pt(2.5, 323.15) * 1000.0;
    double hSat = Iapws_if97.h_pt(2.5, tsat) * 1000.0;
    double hIn = gasEnthalpy(gas, gas.getTemperature());
    // Unlimited (old) model: cool gas to feedwater + approach
    double unlimitedSteam = (hIn - gasEnthalpy(gas, 323.15 + 15.0)) / (hSteam - hFw);
    double pinchSteam = (hIn - gasEnthalpy(gas, tsat + 12.0)) / (hSteam - hSat);
    assertTrue(hrsg.getSteamFlowRate() < unlimitedSteam);
    assertEquals(pinchSteam, hrsg.getSteamFlowRate(), 1.0e-6 * pinchSteam);
    assertTrue(hrsg.getGasOutletTemperature() >= 323.15 + 15.0 - 1.0e-6);
    assertTrue(hrsg.getGasOutletTemperature() < tsat + 12.0);
  }

  @Test
  void testEnergyBalanceWithIf97() {
    Stream gas = flueGas(505.0);
    HRSG hrsg = new HRSG("OTSG", gas);
    hrsg.setSteamPressure(25.0);
    hrsg.setSteamTemperature(400.0, "C");
    hrsg.setFeedWaterTemperature(50.0, "C");
    hrsg.setPinchTemperature(12.0);
    hrsg.run();

    double hSteam = Iapws_if97.h_pt(2.5, 673.15) * 1000.0;
    double hFw = Iapws_if97.h_pt(2.5, 323.15) * 1000.0;
    double steamDuty = hrsg.getSteamFlowRate() * (hSteam - hFw);
    assertEquals(hrsg.getHeatTransferred(), steamDuty, 0.005 * steamDuty);
    double gasDuty = gasEnthalpy(gas, gas.getTemperature()) - gasEnthalpy(gas, hrsg.getGasOutletTemperature());
    assertEquals(hrsg.getHeatTransferred(), gasDuty, 0.005 * gasDuty);
  }

  @Test
  void testNoSteamWhenGasBelowSaturationPlusPinch() {
    Stream gas = flueGas(200.0);
    HRSG hrsg = new HRSG("OTSG", gas);
    hrsg.setSteamPressure(25.0);
    hrsg.setSteamTemperature(400.0, "C");
    hrsg.setFeedWaterTemperature(50.0, "C");
    hrsg.setPinchTemperature(12.0);
    hrsg.run();

    assertEquals(0.0, hrsg.getSteamFlowRate(), 1.0e-12);
    assertEquals(0.0, hrsg.getHeatTransferred(), 1.0e-12);
    assertEquals(gas.getTemperature(), hrsg.getGasOutletTemperature(), 0.01);
    assertFalse(hrsg.getPinchLimited());
  }

  /**
   * Run the 30 bara, 400 C boiler of EvenSol/NeqSim-Colab#1060 with a 15 K pinch.
   *
   * @param gas exhaust gas stream
   * @param effectiveness effectiveness to set, or null to keep the default
   * @return HRSG after the run
   */
  private HRSG runBoilerWithPinch(Stream gas, Double effectiveness) {
    HRSG hrsg = new HRSG("HRSG", gas);
    hrsg.setSteamPressure(30.0);
    hrsg.setSteamTemperature(400.0, "C");
    hrsg.setFeedWaterTemperature(45.0, "C");
    hrsg.setPinchTemperature(15.0);
    if (effectiveness != null) {
      hrsg.setEffectiveness(effectiveness);
    }
    hrsg.run();
    return hrsg;
  }

  /**
   * Pinch calculated outside the HRSG: remove the superheater and evaporator duty from the gas and flash it.
   *
   * @param gas exhaust gas stream
   * @param hrsg HRSG after the run
   * @return gas temperature after the evaporator minus boiling temperature in K
   */
  private double pinchFromHeatBalance(Stream gas, HRSG hrsg) {
    double pressureMPa = 3.0;
    double boiling = Iapws_if97.tsat_p(pressureMPa);
    double enthalpyRise = Iapws_if97.h_pt(pressureMPa, 673.15) - Iapws_if97.h_pt(pressureMPa, boiling - 1.0e-3);
    neqsim.thermo.system.SystemInterface sys = gas.getThermoSystem().clone();
    sys.init(2);
    new ThermodynamicOperations(sys).PHflash(sys.getEnthalpy() - hrsg.getSteamFlowRate() * enthalpyRise * 1000.0);
    return sys.getTemperature() - boiling;
  }

  /** The default boiler reaches the pinch that was set. */
  @Test
  void defaultReachesThePinchThatWasSet() {
    Stream gas = flueGas(520.0);
    HRSG hrsg = runBoilerWithPinch(gas, null);

    assertEquals(1.0, hrsg.getEffectiveness(), 0.0);
    assertTrue(hrsg.getPinchLimited());
    assertEquals(15.0, pinchFromHeatBalance(gas, hrsg), 0.05);
    assertEquals(15.0, hrsg.getActualPinchTemperature(), 1.0e-9);
  }

  /** A lower effectiveness gives proportionally less steam, and the actual pinch shows it. */
  @Test
  void lowerEffectivenessReportsTheLargerPinch() {
    Stream gas = flueGas(520.0);
    HRSG full = runBoilerWithPinch(gas, null);
    HRSG reduced = runBoilerWithPinch(gas, 0.85);

    assertEquals(0.85 * full.getSteamFlowRate(), reduced.getSteamFlowRate(), 1.0e-9 * full.getSteamFlowRate());
    assertEquals(15.0, reduced.getPinchTemperature(), 0.0);
    assertTrue(reduced.getActualPinchTemperature() > 50.0);
    assertEquals(pinchFromHeatBalance(gas, reduced), reduced.getActualPinchTemperature(), 0.05);
  }

  /** When the stack limit governs, the steam flow is lower than the pinch allows, so the pinch opens. */
  @Test
  void stackLimitOpensThePinch() {
    HRSG hrsg = new HRSG("LP boiler", flueGas(520.0));
    hrsg.setSteamPressure(2.0);
    hrsg.setSteamTemperature(150.0, "C");
    hrsg.setFeedWaterTemperature(110.0, "C");
    hrsg.setPinchTemperature(5.0);
    hrsg.run();

    assertFalse(hrsg.getPinchLimited());
    assertTrue(hrsg.getSteamFlowRate() > 0.0);
    assertEquals(110.0 + 15.0, hrsg.getGasOutletTemperature() - 273.15, 0.05);
    assertTrue(hrsg.getActualPinchTemperature() > 5.0);
  }

  /** There is no pinch to report before a run, without steam, or without boiling. A rerun clears the old value. */
  @Test
  void actualPinchIsNaNWithoutAnEvaporator() {
    assertTrue(Double.isNaN(new HRSG("not run").getActualPinchTemperature()));

    HRSG hrsg = runBoilerWithPinch(flueGas(520.0), null);
    hrsg.setSteamPressure(250.0);
    hrsg.setSteamTemperature(480.0, "C");
    hrsg.run();
    assertTrue(hrsg.getSteamFlowRate() > 0.0);
    assertTrue(Double.isNaN(hrsg.getActualPinchTemperature()));

    assertTrue(Double.isNaN(runBoilerWithPinch(flueGas(200.0), null).getActualPinchTemperature()));
    assertTrue(Double.isNaN(runBoilerWithPinch(flueGas(520.0), 0.0).getActualPinchTemperature()));
  }

  /** Values that would cool the gas below the boiling water or create heat are refused. */
  @Test
  void impossibleInputsAreRefused() {
    HRSG hrsg = new HRSG("HRSG");
    CombinedCycleSystem plant = new CombinedCycleSystem("CCGT");
    for (double bad : new double[] {-0.1, 1.1, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> hrsg.setEffectiveness(bad));
      assertThrows(IllegalArgumentException.class, () -> plant.setHrsgEffectiveness(bad));
    }
    for (double bad : new double[] {-1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> hrsg.setPinchTemperature(bad));
    }
    assertEquals(1.0, hrsg.getEffectiveness(), 0.0);
    assertEquals(10.0, hrsg.getPinchTemperature(), 0.0);
  }

  @Test
  void testFeedWaterTemperatureSetting() {
    HRSG hrsg = new HRSG("HRSG");
    hrsg.setFeedWaterTemperature(60.0, "C");
    // Should not throw
    hrsg.setFeedWaterTemperature(333.15);
    // Should not throw
  }

  /** A connected steam turbine follows gas-turbine load changes and the IF97 duty balances. */
  @Test
  void testSteamOutletFollowsGasTurbineLoad() {
    SystemSrkEos fuelFluid = new SystemSrkEos(298.15, 30.0);
    fuelFluid.addComponent("methane", 1.0);
    fuelFluid.setMixingRule("classic");
    Stream fuel = new Stream("fuel", fuelFluid);
    fuel.setFlowRate(2.0, "kg/sec");
    GasTurbine gasTurbine = new GasTurbine("GT", fuel);
    gasTurbine.airCompressor.setIsentropicEfficiency(0.86);
    HRSG hrsg = new HRSG("HRSG", gasTurbine.getOutletStream());
    StreamInterface steam = hrsg.getSteamOutletStream();
    SteamTurbine turbine = new SteamTurbine("ST", steam);
    turbine.setOutletPressure(1.0);
    ProcessSystem train = new ProcessSystem();
    train.add(fuel);
    train.add(gasTurbine);
    train.add(hrsg);
    train.add(turbine);

    train.run();
    double fullFlow = steam.getFlowRate("kg/sec");
    double fullPower = turbine.getPower();
    assertTrue(fullFlow > 0.0);
    assertTrue(fullPower > 0.0);
    assertSame(steam, turbine.getInletStream());
    assertTrue(hrsg.getOutletStreams().contains(steam));
    assertEquals(40.0, steam.getPressure(), 1.0e-9);
    assertEquals(hrsg.getEffectiveSteamTemperature(), steam.getTemperature(), 2.0e-6);
    verifySteamDuty(hrsg, steam);

    fuel.setFlowRate(1.0, "kg/sec");
    train.run();
    assertSame(steam, hrsg.getSteamOutletStream());
    assertEquals(fullFlow * 0.5, steam.getFlowRate("kg/sec"), 1.0e-5 * fullFlow);
    assertEquals(fullPower * 0.5, turbine.getPower(), 1.0e-5 * fullPower);
    verifySteamDuty(hrsg, steam);
  }

  /** The same steam stream clears its mass flow and turbine duty when the gas goes cold. */
  @Test
  void testSteamOutletClearsOnZeroProduction() {
    Stream gas = flueGas(505.0);
    HRSG hrsg = new HRSG("HRSG", gas);
    StreamInterface steam = hrsg.getSteamOutletStream();
    SteamTurbine turbine = new SteamTurbine("ST", steam);
    turbine.setOutletPressure(1.0);
    ProcessSystem train = new ProcessSystem();
    train.add(gas);
    train.add(hrsg);
    train.add(turbine);
    train.run();
    assertTrue(turbine.getPower() > 0.0);

    gas.setTemperature(200.0, "C");
    train.run();
    assertSame(steam, hrsg.getSteamOutletStream());
    assertEquals(0.0, steam.getFlowRate("kg/sec"), 1.0e-12);
    assertEquals(0.0, turbine.getOutletStream().getFlowRate("kg/sec"), 1.0e-12);
    assertEquals(0.0, turbine.getPower(), 1.0e-9);
    assertEquals(0.0, hrsg.getHeatTransferred(), 1.0e-9);

    gas.setTemperature(505.0, "C");
    train.run();
    assertSame(steam, hrsg.getSteamOutletStream());
    assertTrue(turbine.getPower() > 0.0);
  }

  /**
   * Check the steam-side duty against the HRSG's enthalpy budget at the default 60 °C feedwater condition.
   *
   * @param hrsg heat recovery steam generator
   * @param steam connected IF97 steam stream
   */
  private void verifySteamDuty(HRSG hrsg, StreamInterface steam) {
    double flow = steam.getFlowRate("kg/sec");
    double feedEnthalpy = Iapws_if97.h_pt(steam.getPressure() / 10.0, 333.15) * 1000.0;
    assertEquals(hrsg.getSteamFlowRate(), flow, 1.0e-9);
    assertEquals(hrsg.getHeatTransferred(), steam.getThermoSystem().getEnthalpy() - flow * feedEnthalpy,
        1.0e-6 * hrsg.getHeatTransferred());
  }
}

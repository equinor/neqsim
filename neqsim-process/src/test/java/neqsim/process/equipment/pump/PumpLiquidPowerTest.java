package neqsim.process.equipment.pump;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.EnergyStream;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.JsonProcessBuilder;
import neqsim.process.processmodel.SimulationResult;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests that pump power agrees with the reported liquid density for a pump with a given outlet pressure.
 *
 * @author Claude
 * @version 1.0
 */
class PumpLiquidPowerTest extends neqsim.NeqSimTest {
  /** Mass flow in all cases, kg/h. */
  private static final double MASS_FLOW = 50000.0;

  /**
   * Create a stream of one pure component.
   *
   * @param model SRK, PR or CPA
   * @param component component name
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return calculated stream
   */
  private static Stream feed(String model, String component, double temperature, double pressure) {
    SystemInterface fluid;
    if ("CPA".equals(model)) {
      fluid = new SystemSrkCPAstatoil(temperature, pressure);
    } else if ("PR".equals(model)) {
      fluid = new SystemPrEos(temperature, pressure);
    } else {
      fluid = new SystemSrkEos(temperature, pressure);
    }
    fluid.addComponent(component, 1.0);
    if ("CPA".equals(model)) {
      fluid.setMixingRule(10);
    } else {
      fluid.setMixingRule("classic");
    }
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(MASS_FLOW, "kg/hr");
    feed.run();
    return feed;
  }

  /**
   * Create and run a pump to 100 bara.
   *
   * @param feed inlet stream
   * @param efficiency isentropic efficiency
   * @return calculated pump
   */
  private static Pump pump(Stream feed, double efficiency) {
    Pump pump = new Pump("P1", feed);
    pump.setOutletPressure(100.0, "bara");
    pump.setIsentropicEfficiency(efficiency);
    pump.run();
    return pump;
  }

  /**
   * Power equals volume flow times pressure rise over efficiency, and the energy balance closes.
   *
   * @param model equation of state
   * @param component component name
   */
  @ParameterizedTest
  @CsvSource({"SRK,water", "PR,water", "CPA,water", "SRK,methanol", "PR,methanol", "SRK,nC10", "PR,nC10"})
  void powerFollowsReportedDensity(String model, String component) {
    Stream feed = feed(model, component, 298.15, 5.0);
    Pump pump = pump(feed, 0.75);
    double expected = MASS_FLOW / 3600.0 * 95.0e5 / (feed.getFluid().getDensity("kg/m3") * 0.75);
    assertEquals(expected, pump.getPower(), 0.03 * expected);
    double enthalpyRise = pump.getOutletStream().getFluid().getEnthalpy() - feed.getFluid().getEnthalpy();
    assertEquals(pump.getPower(), enthalpyRise, 1.0e-3 * pump.getPower());
  }

  /** Water at 25 °C from 5 to 100 bara uses 176.0 kW with CoolProp; SRK gave 232.5 kW. */
  @Test
  void waterPowerMatchesReference() {
    assertEquals(176.0, pump(feed("SRK", "water", 298.15, 5.0), 0.75).getPower("kW"), 0.03 * 176.0);
    assertEquals(176.0, pump(feed("PR", "water", 298.15, 5.0), 0.75).getPower("kW"), 0.03 * 176.0);
  }

  /** Ethane is compressible: CoolProp gives 734 kW, and the inlet density alone gives 853 kW. */
  @Test
  void compressibleLiquidIsNotTreatedAsIncompressible() {
    Pump pump = new Pump("P1", feed("SRK", "ethane", 283.15, 40.0));
    pump.setOutletPressure(200.0, "bara");
    pump.setIsentropicEfficiency(0.75);
    pump.run();
    assertEquals(734.0, pump.getPower("kW"), 0.07 * 734.0);
    double isentropicPower = pump.getPower("kW");
    assertTrue(pump.isCalculateAsCompressor());
    pump.setCalculateAsCompressor(false);
    pump.run();
    assertTrue(pump.getPower("kW") > 1.05 * isentropicPower);
  }

  /** The volume correction of a light gas is small, so gas power is almost unchanged. */
  @Test
  void gasPowerIsAlmostUnchanged() {
    Stream feed = feed("SRK", "methane", 298.15, 20.0);
    Pump pump = new Pump("P1", feed);
    pump.setOutletPressure(30.0, "bara");
    pump.run();
    SystemInterface outlet = feed.getFluid().clone();
    outlet.setPressure(30.0, "bara");
    new neqsim.thermodynamicoperations.ThermodynamicOperations(outlet).PSflash(feed.getFluid().getEntropy());
    double enthalpyRise = outlet.getEnthalpy() - feed.getFluid().getEnthalpy();
    assertEquals(enthalpyRise, pump.getPower(), 0.01 * enthalpyRise);
    assertEquals(1.0, pump.getInletGasVolumeFraction(), 1.0e-12);
  }

  /**
   * A pump that gets the power of another pump reaches the same pressure.
   *
   * @param component component name
   */
  @ParameterizedTest
  @ValueSource(strings = {"water", "n-heptane", "propane"})
  void specifiedPowerGivesSamePressure(String component) {
    Stream feed = feed("SRK", component, 298.15, 15.0);
    Pump byPressure = pump(feed, 0.75);
    EnergyStream shaft = new EnergyStream("shaft");
    shaft.setDuty(byPressure.getPower());
    Pump byPower = new Pump("P2", feed);
    byPower.setIsentropicEfficiency(0.75);
    byPower.setEnergyStream(shaft);
    byPower.run();
    assertEquals(100.0, byPower.getOutletStream().getPressure("bara"), 1.0e-3);
  }

  /**
   * An efficiency that is not a fraction stops the run in both calculation methods.
   *
   * @param efficiency invalid efficiency
   */
  @ParameterizedTest
  @ValueSource(doubles = {75.0, 1.01, 0.0, -0.5, Double.NaN})
  void invalidEfficiencyIsRefused(double efficiency) {
    Stream feed = feed("SRK", "water", 298.15, 5.0);
    for (boolean isentropic : new boolean[] {true, false}) {
      Pump pump = new Pump("P1", feed);
      pump.setOutletPressure(100.0, "bara");
      pump.setIsentropicEfficiency(efficiency);
      pump.setCalculateAsCompressor(isentropic);
      IllegalArgumentException error = assertThrows(IllegalArgumentException.class, pump::run);
      assertTrue(error.getMessage().contains("use 0.75 for 75 %"), error.getMessage());
    }
  }

  /**
   * Build and run a one-unit process from JSON.
   *
   * @param component feed component
   * @param type equipment type
   * @param properties equipment properties as JSON text
   * @return build and run result
   */
  private static SimulationResult runJson(String component, String type, String properties) {
    return new JsonProcessBuilder()
        .buildAndRun("{\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":20.0,"
            + "\"mixingRule\":\"classic\",\"components\":{\"" + component + "\":1.0}},\"process\":["
            + "{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[50000,\"kg/hr\"]}},{\"type\":\""
            + type + "\",\"name\":\"M1\",\"inlet\":\"feed\",\"properties\":" + properties + "}]}");
  }

  /**
   * JSON refuses a percentage for all three machine types.
   *
   * @param type equipment type
   * @param property efficiency property
   */
  @ParameterizedTest
  @CsvSource({"Pump,isentropicEfficiency", "Compressor,isentropicEfficiency", "Compressor,polytropicEfficiency",
      "Expander,isentropicEfficiency"})
  void jsonRefusesPercentage(String type, String property) {
    SimulationResult result = runJson("Pump".equals(type) ? "water" : "methane", type,
        "{\"outletPressure\":30.0,\"" + property + "\":75}");
    assertTrue(result.isError());
    assertEquals("INVALID_EFFICIENCY", result.getErrors().get(0).getCode());
    assertEquals("M1", result.getErrors().get(0).getUnit());
  }

  /** JSON can select the density calculation, and a liquid pump gives no gas warning. */
  @Test
  void jsonSelectsCalculationMethod() {
    SimulationResult result = runJson("water", "Pump",
        "{\"outletPressure\":100.0,\"isentropicEfficiency\":0.75,\"calculateAsCompressor\":false}");
    assertFalse(result.isError());
    assertTrue(result.getWarnings().isEmpty(), result.getWarnings().toString());
    Pump pump = (Pump) result.getProcessSystem().getUnit("M1");
    assertNotNull(pump);
    assertFalse(pump.isCalculateAsCompressor());
  }

  /** A pump with gas at the inlet still runs, but the reply says so. */
  @Test
  void jsonWarnsAboutGasAtInlet() {
    SimulationResult result = runJson("methane", "Pump", "{\"outletPressure\":30.0,\"isentropicEfficiency\":0.75}");
    assertFalse(result.isError());
    assertTrue(result.getWarnings().stream().anyMatch(w -> w.contains("100 vol% gas at the inlet")),
        result.getWarnings().toString());
  }
}

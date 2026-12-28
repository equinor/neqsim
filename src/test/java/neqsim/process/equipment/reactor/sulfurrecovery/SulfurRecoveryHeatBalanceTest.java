package neqsim.process.equipment.reactor.sulfurrecovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.util.sulfur.SulfurThermodynamics;

/** Tests of temperatures and duties in the sulfur-recovery units, with Cantera 3.2.0 as reference for the furnace. */
class SulfurRecoveryHeatBalanceTest extends neqsim.NeqSimTest {
  /**
   * Adiabatic equilibrium of acid gas and air at 1.7 bara. The reference is Cantera with nasa_gas.yaml and the species
   * H2S, SO2, S2, S8, COS, CS2, H2O, O2, N2, H2, CO, CO2, CH4 and NH3.
   */
  @ParameterizedTest
  @CsvSource({"0.9, 313.15, 1268.9, 0.727", "0.9, 523.15, 1401.5, 0.737", "0.5, 313.15, 995.2, 0.662",
      "0.5, 523.15, 1117.0, 0.676", "0.2, 313.15, 641.7, 0.508", "0.2, 523.15, 793.8, 0.578"})
  void equilibriumFurnaceMatchesCantera(double h2s, double inletK, double expectedC, double expectedConversion) {
    ClausReactionFurnace furnace = new ClausReactionFurnace("furnace", furnaceFeed(h2s, inletK, 0.045));
    furnace.setModelMode(ClausReactionFurnace.ModelMode.EQUILIBRIUM);
    furnace.setHeatLossFraction(0.0);
    furnace.run();
    assertEquals(expectedC, furnace.getFurnaceTemperature() - 273.15, 2.0);
    assertEquals(expectedConversion, furnace.getSulfurConversion(), 0.006);
    assertEquals(0.0, furnace.getHeatDuty("kW"), 1.0e-6);
    assertEquals(0.0, furnace.getSulfurBalanceError(), 1.0e-10);
    assertTrue(Double.isNaN(furnace.getH2SOxidizedMoles()));
  }

  /** The default furnace, with 5 % heat loss, is close to the equilibrium without heat loss. */
  @ParameterizedTest
  @CsvSource({"0.9, 1268.9, 0.727", "0.5, 995.2, 0.662", "0.2, 641.7, 0.508"})
  void defaultFurnaceIsCloseToCantera(double h2s, double equilibriumC, double equilibriumConversion) {
    ClausReactionFurnace furnace = new ClausReactionFurnace("furnace", furnaceFeed(h2s, 313.15, 0.045));
    furnace.run();
    assertEquals(equilibriumC, furnace.getFurnaceTemperature() - 273.15, 40.0);
    assertEquals(equilibriumConversion, furnace.getSulfurConversion(), 0.08);
    assertTrue(furnace.getHeatDuty("kW") < 0.0);
  }

  /** Heat loss, liquid water in the feed and a lower Claus conversion change the temperature in the right direction. */
  @Test
  void furnaceTemperatureRespondsToHeatLossAndLiquidWater() {
    double normal = furnaceTemperature(0.045, 0.05, 1.0);
    assertTrue(furnaceTemperature(0.045, 0.20, 1.0) < normal - 100.0);
    // 0.555 mol of extra water needs its heat of evaporation, about 25 kJ, in addition to the heating.
    double wet = furnaceTemperature(0.6, 0.05, 1.0);
    assertTrue(wet < normal - 250.0 && wet > normal - 450.0, "wet " + wet + ", normal " + normal);
    // The reaction takes up heat at this temperature, so less reaction makes the furnace hotter.
    assertTrue(furnaceTemperature(0.045, 0.05, 0.3) > normal + 20.0);
  }

  /** In isothermal mode the duty is what keeps the given temperature. */
  @Test
  void isothermalFurnaceReportsDuty() {
    ClausReactionFurnace furnace = new ClausReactionFurnace("furnace", furnaceFeed(0.9, 313.15, 0.045));
    furnace.setEnergyMode(ClausReactionFurnace.EnergyMode.ISOTHERMAL);
    furnace.setSpecifiedOutletTemperature(1000.0, "C");
    furnace.run();
    assertEquals(1273.15, furnace.getOutletStream().getTemperature(), 1.0e-9);
    assertEquals(enthalpy(furnace.getOutletStream()) - enthalpy(furnace.getInletStream()), furnace.getHeatDuty("W"),
        300.0);
    assertEquals(furnace.getHeatDuty("W"), 1.0e6 * furnace.getHeatDuty("MW"), 1.0e-6);
  }

  /** Without oxygen the reduced furnace stays cold, and the equilibrium has no solution and says so. */
  @Test
  void furnaceWithoutOxygenIsNotHot() {
    SystemInterface system = new SystemSrkEos(313.15, 1.7);
    system.addComponent("H2S", 0.9);
    system.addComponent("CO2", 0.1);
    system.setMixingRule("classic");
    Stream feed = new Stream("feed", system);
    feed.run();
    ClausReactionFurnace furnace = new ClausReactionFurnace("cold furnace", feed);
    furnace.run();
    assertTrue(furnace.getFurnaceTemperature() < 313.15);
    furnace.setModelMode(ClausReactionFurnace.ModelMode.EQUILIBRIUM);
    IllegalStateException error = assertThrows(IllegalStateException.class, furnace::run);
    assertTrue(error.getMessage().contains("cold furnace"));
  }

  /** Every unit of the plant closes its own energy balance, and the numbers are in a sensible range. */
  @Test
  void unitsOfThePlantCloseTheEnergyBalance() {
    SulfurRecoveryUnit unit = new SulfurRecoveryUnit("SRU", acidGas());
    unit.run();
    assertEquals(1259.0, unit.getReactionFurnace().getFurnaceTemperature() - 273.15, 20.0);
    assertEquals(0.0, unit.getPerformance().getSulfurBalanceRelativeError(), 1.0e-9);

    ReactiveWasteHeatBoiler boiler = unit.getWasteHeatBoiler();
    assertEquals(enthalpy(boiler.getOutletStream()) - enthalpy(boiler.getInletStream()), boiler.getHeatDuty("W"),
        1.0e-6 * Math.abs(boiler.getHeatDuty("W")));
    assertEquals(-11200.0, boiler.getHeatDuty("kW"), 600.0);

    for (SulfurCondenser condenser : unit.getSulfurCondensers()) {
      double liquid = condenser.getCondensedSulfur("kg/s") / 0.25648 * 8.0
          * SulfurThermodynamics.calculateLiquidEnthalpyJPerMolAtoms(condenser.getOutletStream().getTemperature());
      double expected = enthalpy(condenser.getOutletStream()) + liquid - enthalpy(condenser.getInletStream());
      assertEquals(expected, condenser.getHeatDuty("W"), 1.0e-6 * Math.abs(expected));
      assertTrue(condenser.getHeatDuty("MW") < 0.0 && condenser.getHeatDuty("MW") > -10.0);
    }
    for (ClausCatalyticConverter converter : unit.getCatalyticConverters()) {
      assertEquals(enthalpy(converter.getInletStream()), enthalpy(converter.getOutletStream()), 10.0);
      assertTrue(converter.getTemperatureRise() > 5.0);
    }
    assertEquals(74.0, unit.getCatalyticConverters().get(0).getTemperatureRise(), 15.0);
  }

  /**
   * Without sulfur vapour the duty of a condenser is the change in enthalpy of the streams from the equation of state.
   */
  @Test
  void condenserDutyAgreesWithEquationOfStateForGasWithoutSulfur() {
    SystemInterface system = new SystemSrkEos(573.15, 1.5);
    system.addComponent("nitrogen", 60.0);
    system.addComponent("water", 30.0);
    system.addComponent("CO2", 8.0);
    system.addComponent("H2S", 1.0);
    system.addComponent("argon", 1.0);
    system.setMixingRule("classic");
    Stream gas = new Stream("gas", system);
    gas.run();
    SulfurCondenser condenser = new SulfurCondenser("condenser", gas);
    condenser.run();
    double expected = condenser.getOutletStream().getThermoSystem().getEnthalpy() - gas.getThermoSystem().getEnthalpy();
    assertEquals(expected, condenser.getHeatDuty("W"), 0.02 * Math.abs(expected));
    assertEquals(0.0, condenser.getCondensedSulfur("kg/hr"), 1.0e-6);
  }

  /** An isothermal converter has no temperature rise, and a converter without reactants stays at the inlet value. */
  @Test
  void converterWithoutHeatOfReactionKeepsTheTemperature() {
    SulfurRecoveryUnit unit = new SulfurRecoveryUnit("SRU", acidGas());
    unit.run();
    StreamInterface feed = unit.getCatalyticConverters().get(0).getInletStream();
    ClausCatalyticConverter isothermal = new ClausCatalyticConverter("isothermal", feed);
    isothermal.setAdiabatic(false);
    isothermal.run();
    assertEquals(0.0, isothermal.getTemperatureRise(), 0.0);

    SystemInterface inert = new SystemSrkEos(513.15, 1.5);
    inert.addComponent("nitrogen", 1.0);
    inert.setMixingRule("classic");
    Stream inertGas = new Stream("inert gas", inert);
    inertGas.run();
    ClausCatalyticConverter idle = new ClausCatalyticConverter("idle", inertGas);
    idle.run();
    assertEquals(0.0, idle.getTemperatureRise(), 1.0e-5);
  }

  /**
   * Runs a furnace with 90 % H2S.
   *
   * @param water moles of water per mole of acid gas
   * @param heatLoss heat loss fraction
   * @param approach approach to the Claus equilibrium
   * @return outlet temperature [K]
   */
  private static double furnaceTemperature(double water, double heatLoss, double approach) {
    ClausReactionFurnace furnace = new ClausReactionFurnace("furnace", furnaceFeed(0.9, 313.15, water));
    furnace.setHeatLossFraction(heatLoss);
    furnace.setThermalClausApproach(approach);
    furnace.run();
    return furnace.getFurnaceTemperature();
  }

  /**
   * Reads the enthalpy with heats of formation of a stream.
   *
   * @param stream solved stream
   * @return enthalpy [W]
   */
  private static double enthalpy(StreamInterface stream) {
    return new ClausGasInventory(stream.getThermoSystem()).enthalpyJ(stream.getTemperature(), stream.getPressure());
  }

  /**
   * Creates acid gas with one third of the air for complete combustion of H2S, and all air for methane.
   *
   * @param h2s mole fraction of H2S before the air is added
   * @param temperatureK temperature [K]
   * @param water moles of water
   * @return solved stream
   */
  private static Stream furnaceFeed(double h2s, double temperatureK, double water) {
    double oxygen = 0.5 * h2s + 0.01;
    SystemInterface system = new SystemSrkEos(temperatureK, 1.7);
    system.addComponent("H2S", h2s);
    system.addComponent("CO2", 0.95 - h2s);
    system.addComponent("water", water);
    system.addComponent("methane", 0.005);
    system.addComponent("oxygen", oxygen);
    system.addComponent("nitrogen", oxygen * 0.79 / 0.21);
    system.setMixingRule("classic");
    Stream stream = new Stream("furnace feed", system);
    stream.run();
    return stream;
  }

  /**
   * Creates 10 t/h acid gas with 90 % H2S.
   *
   * @return solved stream
   */
  private static Stream acidGas() {
    SystemInterface system = new SystemSrkEos(313.15, 1.7);
    system.addComponent("H2S", 0.90);
    system.addComponent("CO2", 0.05);
    system.addComponent("water", 0.045);
    system.addComponent("methane", 0.005);
    system.setMixingRule("classic");
    Stream stream = new Stream("acid gas", system);
    stream.setFlowRate(10000.0, "kg/hr");
    stream.run();
    return stream;
  }
}

package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.expander.Expander;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Pressure-entropy flash with a solid, and the expander and compressor steps that use it.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PSsolidFlashTest extends neqsim.NeqSimTest {
  /**
   * Create one mole of CO2, with nitrogen as the rest, at its start state.
   *
   * @param co2 mole fraction of CO2
   * @param temperatureC temperature in Celsius
   * @param pressure pressure in bara
   * @param solid true to look for dry ice
   * @return flashed and initialized fluid
   */
  private static SystemInterface co2(double co2, double temperatureC, double pressure, boolean solid) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperatureC, pressure);
    fluid.addComponent("CO2", co2);
    if (co2 < 1.0) {
      fluid.addComponent("nitrogen", 1.0 - co2);
    }
    fluid.setMixingRule("classic");
    if (solid) {
      fluid.setSolidPhaseCheck("CO2");
    }
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    return fluid;
  }

  /**
   * Isentropic let-down of pure CO2 ends on the sublimation line.
   *
   * <p>
   * The references are the sublimation line of Span and Wagner (1996) and CoolProp enthalpies and entropies, with 1560
   * kg/m3 for dry ice. SRK gives the enthalpy drop of the dense feed 4 % too large.
   * </p>
   *
   * @param temperatureC start temperature in Celsius
   * @param pressure start pressure in bara
   * @param outletPressure final pressure in bara
   * @param expectedC reference temperature in Celsius
   * @param expectedSolid reference fraction of dry ice
   * @param expectedDrop reference enthalpy change in J/mol
   */
  @ParameterizedTest
  @CsvSource({"10, 40, 1.5, -73.6, 0.169, -4790", "40, 60, 1.5, -73.6, 0.170, -5470",
      "15, 100, 1.5, -73.6, 0.435, -2430", "-20, 15, 1.013, -78.5, 0.123, -4189"})
  void isentropicLetDownOfCo2GivesDryIce(double temperatureC, double pressure, double outletPressure, double expectedC,
      double expectedSolid, double expectedDrop) {
    SystemInterface fluid = co2(1.0, temperatureC, pressure, true);
    double entropy = fluid.getEntropy();
    double enthalpy = fluid.getEnthalpy();
    fluid.setPressure(outletPressure);
    new ThermodynamicOperations(fluid).PSflash(entropy);
    fluid.init(3);

    assertEquals(expectedC, fluid.getTemperature("C"), 1.0);
    assertEquals(expectedSolid, fluid.getPhase(PhaseType.SOLID).getBeta(), 0.01);
    assertEquals(expectedDrop, fluid.getEnthalpy() - enthalpy, 0.04 * Math.abs(expectedDrop));
    assertEquals(entropy, fluid.getEntropy(), 1.0e-6);
  }

  /**
   * The flash returns the state that a temperature flash started from, with and without dry ice, from guesses on both
   * sides, and holds the feed.
   */
  @Test
  void mixtureReturnsToTheTemperatureFlashState() {
    for (double temperature : new double[] {170.0, 190.0, 197.0, 215.0, 260.0}) {
      for (double guess : new double[] {160.0, 210.0, 300.0}) {
        SystemInterface fluid = co2(0.95, temperature - 273.15, 1.5, true);
        double entropy = fluid.getEntropy();
        boolean solid = fluid.hasPhaseType(PhaseType.SOLID);
        assertEquals(temperature < 198.0, solid);
        fluid.setTemperature(guess);
        new ThermodynamicOperations(fluid).PSflash(entropy);

        assertEquals(temperature, fluid.getTemperature(), 1.0e-3);
        assertEquals(solid, fluid.hasPhaseType(PhaseType.SOLID));
        assertEquals(entropy, fluid.getEntropy(), 1.0e-5);
        double co2 = 0.0;
        for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
          co2 += fluid.getBeta(i) * fluid.getPhase(i).getComponent("CO2").getx();
        }
        assertEquals(0.95, co2, 1.0e-6);
      }
    }
  }

  /** Water freezes in one step below 0 °C, and only partly when the entropy ends in the jump. */
  @Test
  void waterFreezesPartlyOrCompletely() {
    SystemInterface water = new SystemSrkEos(293.15, 1.01325);
    water.addComponent("water", 1.0);
    water.setMixingRule("classic");
    water.setSolidPhaseCheck("water");
    ThermodynamicOperations operations = new ThermodynamicOperations(water);
    operations.TPflash();
    water.init(3);
    double entropy = water.getEntropy();
    operations.PSflash(entropy - 15.0);
    assertEquals(0.0, water.getTemperature("C"), 0.5);
    assertTrue(water.hasPhaseType(PhaseType.SOLID));
    assertTrue(water.hasPhaseType(PhaseType.AQUEOUS));
    operations.PSflash(entropy - 35.0);
    assertTrue(water.getTemperature("C") < -1.0);
    assertEquals(1, water.getNumberOfPhases());
    assertEquals(PhaseType.SOLID, water.getPhase(0).getType());
  }

  /** Where nothing freezes, the answer is that of the ordinary flash and the selected solid is kept. */
  @ParameterizedTest
  @ValueSource(doubles = {1.0, 0.95})
  void withoutFreezingTheOrdinaryAnswerIsKept(double fraction) {
    SystemInterface with = co2(fraction, 100.0, 20.0, true);
    SystemInterface without = co2(fraction, 100.0, 20.0, false);
    for (double pressure : new double[] {5.0, 60.0}) {
      with.setPressure(pressure);
      without.setPressure(pressure);
      new ThermodynamicOperations(with).PSflash(with.getEntropy());
      new ThermodynamicOperations(without).PSflash(without.getEntropy());
      assertEquals(without.getTemperature(), with.getTemperature(), 1.0e-6);
      assertFalse(with.hasPhaseType(PhaseType.SOLID));
      assertTrue(with.doSolidPhaseCheck());
      assertTrue(with.getPhase(0).getComponent("CO2").doSolidCheck());
      if (fraction < 1.0) {
        assertFalse(with.getPhase(0).getComponent("nitrogen").doSolidCheck());
      }
    }
  }

  /** Boiling CO2 above the triple point pressure has no solid, and the solid is found again in the next step. */
  @Test
  void boilingLineHasNoSolid() {
    SystemInterface fluid = co2(1.0, 10.0, 100.0, true);
    double entropy = fluid.getEntropy();
    fluid.setPressure(20.0);
    new ThermodynamicOperations(fluid).PSflash(entropy);
    assertEquals(-19.5, fluid.getTemperature("C"), 0.5);
    assertFalse(fluid.hasPhaseType(PhaseType.SOLID));
    fluid.setPressure(1.5);
    new ThermodynamicOperations(fluid).PSflash(entropy);
    assertTrue(fluid.hasPhaseType(PhaseType.SOLID));
  }

  /** Impossible specifications are refused and do not return the last trial state. */
  @Test
  void impossibleEntropyIsRefused() {
    SystemInterface fluid = co2(1.0, 10.0, 40.0, true);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    assertThrows(IllegalArgumentException.class, () -> operations.PSflash(Double.NaN));
    IllegalStateException failure = assertThrows(IllegalStateException.class, () -> operations.PSflash(-1.0e6));
    assertTrue(failure.getMessage().contains("entropy"), failure.getMessage());
  }

  /**
   * An expander recovers the heat of freezing, so it gives more power than a calculation without dry ice.
   *
   * @param fraction mole fraction of CO2
   * @param without power without the solid check in kW
   * @param with power with the solid check in kW
   */
  @ParameterizedTest
  @CsvSource({"1.0, 40.26, 48.64", "0.95, 50.50, 59.09"})
  void expanderPowerIncludesDryIce(double fraction, double without, double with) {
    assertEquals(without, expander(fraction, false).getPower("kW") * -1.0, 0.01 * without);
    Expander expander = expander(fraction, true);
    assertEquals(with, expander.getPower("kW") * -1.0, 0.01 * with);
    assertTrue(expander.getOutletStream().getFluid().hasPhaseType(PhaseType.SOLID));
  }

  /**
   * Run an expander on 1 kg/s of dense CO2 from 15 °C and 100 bara to 1.5 bara.
   *
   * @param fraction mole fraction of CO2
   * @param solid true to look for dry ice
   * @return solved expander
   */
  private static Expander expander(double fraction, boolean solid) {
    Stream feed = new Stream("feed", co2(fraction, 15.0, 100.0, solid));
    feed.setFlowRate(1.0, "kg/sec");
    feed.run();
    Expander expander = new Expander("expander", feed);
    expander.setOutletPressure(1.5);
    expander.setIsentropicEfficiency(0.85);
    expander.run();
    return expander;
  }

  /** The solid check does not change a compressor where nothing freezes. */
  @Test
  void compressorOfWarmGasIsUnchanged() {
    double[] power = new double[2];
    for (int i = 0; i < 2; i++) {
      Stream feed = new Stream("feed", co2(0.95, 20.0, 5.0, i == 1));
      feed.setFlowRate(1.0, "kg/sec");
      feed.run();
      Compressor compressor = new Compressor("compressor", feed);
      compressor.setOutletPressure(20.0);
      compressor.setIsentropicEfficiency(0.75);
      compressor.run();
      power[i] = compressor.getPower("kW");
    }
    assertTrue(power[0] > 0.0);
    assertEquals(power[0], power[1], 1.0e-4 * power[0]);
  }
}

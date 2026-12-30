package neqsim.process.equipment.pump;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.google.gson.JsonParser;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;

/** Regression for the liquid-phase density in the ESP head-to-pressure calculation. */
class ESPLiquidDensityTest {
  private static Stream oilWater(double water) {
    SystemInterface fluid = new SystemSrkCPAstatoil(333.15, 30.0);
    fluid.addComponent("methane", 0.01);
    fluid.addComponent("propane", 0.01);
    fluid.addComponent("n-heptane", 0.30 * (1.0 - water));
    fluid.addComponent("nC10", 0.40 * (1.0 - water));
    fluid.addComponent("nC16", 0.30 * (1.0 - water));
    fluid.addComponent("water", Math.max(water, 1.0e-9));
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("well fluid", fluid);
    feed.setFlowRate(30000.0, "kg/hr");
    feed.run();
    return feed;
  }

  private static ESPPump pump(Stream feed) {
    ESPPump pump = new ESPPump("ESP", feed);
    pump.setNumberOfStages(180);
    pump.setHeadPerStage(5.0);
    return pump;
  }

  @ParameterizedTest
  @ValueSource(doubles = {0.0, 0.2, 0.5, 0.7, 0.82, 0.9})
  void headUsesAllLiquidPhases(double water) {
    Stream feed = oilWater(water);
    ESPPump pump = pump(feed);
    pump.run();
    SystemInterface fluid = feed.getFluid();
    double volume = 0.0;
    double mass = 0.0;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      if (fluid.getPhase(i).getType() == PhaseType.OIL || fluid.getPhase(i).getType() == PhaseType.AQUEOUS) {
        volume += fluid.getPhase(i).getCorrectedVolume();
        mass += fluid.getPhase(i).getMass();
      }
    }
    double expectedDensity = mass / volume;
    double expectedRise = expectedDensity * ThermodynamicConstantsInterface.gravity * pump.getActualHead() / 1.0e5;
    double rise = pump.getOutletStream().getPressure("bara") - feed.getPressure("bara");
    assertEquals(expectedRise, rise, 1.0e-5);
    assertEquals(expectedDensity, pump.getLiquidDensityForHead(), 1.0e-6);
    assertEquals(expectedDensity,
        JsonParser.parseString(pump.toJson()).getAsJsonObject().get("liquidDensityForHead").getAsDouble(), 1.0e-6);
    if (water == 0.0) {
      assertEquals(54.3114, rise, 0.05);
    } else if (water == 0.82) {
      assertEquals(61.7920, rise, 0.1);
    }
  }

  @ParameterizedTest
  @ValueSource(doubles = {-1.0, 95.0, Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY})
  void rejectsInvalidSeparatorFraction(double invalid) {
    ESPPump pump = new ESPPump("ESP");
    pump.setGasSeparatorEfficiency(0.95);
    assertThrows(IllegalArgumentException.class, () -> pump.setGasSeparatorEfficiency(invalid));
    assertEquals(0.95, pump.getGasSeparatorEfficiency(), 0.0);
  }

  @Test
  void pureWaterCarriesWaterDensity() {
    SystemInterface fluid = new SystemSrkCPAstatoil(333.15, 30.0);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule(10);
    Stream feed = new Stream("water", fluid);
    feed.setFlowRate(30000.0, "kg/hr");
    feed.run();
    ESPPump pump = pump(feed);
    pump.run();
    double density = feed.getFluid().getDensity("kg/m3");
    assertEquals(density, pump.getLiquidDensityForHead(), 1.0e-6);
    assertEquals(density * ThermodynamicConstantsInterface.gravity * pump.getDesignHead() / 1.0e5,
        pump.getOutletStream().getPressure("bara") - feed.getPressure("bara"), 1.0e-6);
  }

  @Test
  void gasIsExcludedFromLiquidDensityAndSeparatorChangesDegradation() {
    SystemInterface fluid = new SystemSrkEos(323.15, 10.0);
    fluid.addComponent("methane", 0.30);
    fluid.addComponent("n-heptane", 0.70);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("gassy oil", fluid);
    feed.setFlowRate(30000.0, "kg/hr");
    feed.run();
    ESPPump pump = pump(feed);
    pump.run();
    assertTrue(pump.isGasLocked());
    assertTrue(pump.getGasVoidFraction() > pump.getMaxGVF());
    pump.setHasGasSeparator(true);
    pump.setGasSeparatorEfficiency(0.95);
    pump.run();
    assertFalse(pump.isGasLocked());
    double effectiveGvf = 0.05 * pump.getGasVoidFraction();
    assertEquals(1.0 - 0.5 * effectiveGvf - 2.0 * effectiveGvf * effectiveGvf, pump.getHeadDegradationFactor(),
        1.0e-12);
    double density = feed.getFluid().getPhase("oil").getDensity("kg/m3");
    assertEquals(density, pump.getLiquidDensityForHead(), 1.0e-6);
    assertEquals(density * ThermodynamicConstantsInterface.gravity * pump.getActualHead() / 1.0e5,
        pump.getOutletStream().getPressure("bara") - feed.getPressure("bara"), 1.0e-6);
  }

  @Test
  void gasOnlyCannotLiftEvenWithPerfectSeparator() {
    SystemInterface gas = new SystemSrkEos(333.15, 30.0);
    gas.addComponent("methane", 1.0);
    Stream feed = new Stream("gas", gas);
    feed.setFlowRate(30000.0, "kg/hr");
    feed.run();
    ESPPump pump = pump(feed);
    pump.setHasGasSeparator(true);
    pump.setGasSeparatorEfficiency(1.0);
    pump.run();
    assertTrue(pump.isGasLocked());
    assertEquals(feed.getPressure("bara"), pump.getOutletStream().getPressure("bara"), 1.0e-8);
    assertEquals(0.0, pump.getPower(), 0.0);
    assertTrue(Double.isNaN(pump.getLiquidDensityForHead()));
    assertFalse(JsonParser.parseString(pump.toJson()).getAsJsonObject().has("liquidDensityForHead"));

    // A repeated run with a real liquid feed must clear stale lock and density status.
    feed.setThermoSystem(oilWater(0.82).getFluid());
    feed.run();
    pump.run();
    assertFalse(pump.isGasLocked());
    assertTrue(pump.getLiquidDensityForHead() > 0.0);
    assertTrue(pump.getPower() > 0.0);
  }
}

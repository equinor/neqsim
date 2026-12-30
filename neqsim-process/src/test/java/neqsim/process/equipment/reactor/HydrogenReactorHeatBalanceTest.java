package neqsim.process.equipment.reactor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Compares heat duty and temperature of the hydrogen reactors with Cantera 3 (GRI-Mech 3.0, ideal gas equilibrium). The
 * reference values are from NeqSim-Colab issue 758.
 *
 * @author NeqSim
 * @version 1.0
 */
class HydrogenReactorHeatBalanceTest {
  private static Stream feed(double temperatureC, double pressure, Object... parts) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperatureC, pressure);
    for (int i = 0; i < parts.length; i += 2) {
      fluid.addComponent((String) parts[i], ((Number) parts[i + 1]).doubleValue(), "mole/sec");
    }
    fluid.setMixingRule("classic");
    Stream stream = new Stream("feed", fluid);
    stream.run();
    return stream;
  }

  private static double enthalpyKW(StreamInterface stream) {
    return HydrogenProductionUtils.formationEnthalpyW(stream.getFluid()) / 1000.0;
  }

  @ParameterizedTest
  @CsvSource({"850, 25, 3.0, 0.803, 238.4", "750, 20, 3.0, 0.609, 172.6", "650, 5, 2.5, 0.557, 137.2",
      "950, 30, 1.5, 0.776, 232.4"})
  void reformerDutyHasTheHeatOfReaction(double outletC, double pressure, double steam, double conversion,
      double dutyKW) {
    Stream feed = feed(500.0, pressure, "methane", 1.0, "water", steam);
    CatalyticTubeReformer reformer = new CatalyticTubeReformer("reformer", feed);
    reformer.setReformingTemperature(outletC, "C");
    reformer.setPressureDrop(0.0);
    reformer.run();
    assertTrue(reformer.hasConverged());
    assertEquals(conversion, reformer.getMethaneConversion(), 0.02);
    assertEquals(dutyKW, reformer.getHeatDuty("kW"), 0.03 * dutyKW);
    assertEquals(enthalpyKW(reformer.getOutletStream()) - enthalpyKW(feed), reformer.getHeatDuty("kW"), 0.005 * dutyKW);
  }

  @ParameterizedTest
  @CsvSource({"1.5, 0.60, 1035, 1", "0.6, 0.55, 1031, 1", "3.0, 0.60, 927, 1", "1.5, 0.60, 1035, 0.001",
      "1.5, 0.60, 1035, 500"})
  void autothermalReformerKeepsTheEnergy(double steam, double oxygen, double outletC, double flow) {
    Stream feed = feed(500.0, 30.0, "methane", flow, "water", steam * flow, "oxygen", oxygen * flow);
    AutothermalReformer reactor = new AutothermalReformer("ATR", feed);
    reactor.setOxygenToCarbonTarget(oxygen);
    reactor.setSteamToCarbonTarget(steam);
    reactor.run();
    assertTrue(reactor.hasConverged());
    assertEquals(outletC, reactor.getOutletStream().getTemperature("C"), 10.0);
    assertEquals(enthalpyKW(feed), enthalpyKW(reactor.getOutletStream()), 0.005 * Math.abs(enthalpyKW(feed)));
    assertEquals(feed.getFlowRate("kg/hr"), reactor.getOutletStream().getFlowRate("kg/hr"),
        1.0e-5 * feed.getFlowRate("kg/hr"));
  }

  @Test
  void burnerZoneAcceptsNaturalGasWithNitrogenAndEthane() {
    Stream feed = feed(400.0, 30.0, "methane", 0.9, "ethane", 0.05, "nitrogen", 0.05, "water", 0.5, "oxygen", 0.55);
    SyngasBurnerZone zone = new SyngasBurnerZone("zone", feed);
    zone.run();
    assertEquals(enthalpyKW(feed), enthalpyKW(zone.getOutletStream()), 0.005 * Math.abs(enthalpyKW(feed)));
    assertEquals(feed.getFlowRate("kg/hr"), zone.getOutletStream().getFlowRate("kg/hr"), 0.01);
    assertTrue(zone.getFlameTemperature() > 1200.0 && zone.getFlameTemperature() < 1700.0);
    assertTrue(zone.getHeatReleaseKW() > 0.0);
  }

  /** The default fuel of the plant must be enough for the reforming temperature that it asks for. */
  @Test
  void plantHasEnoughFuelForItsReformingTemperature() {
    neqsim.process.hydrogen.BlueHydrogenPlantBuilder builder = new neqsim.process.hydrogen.BlueHydrogenPlantBuilder()
        .setName("plant").setMethaneFeedMolePerSec(5.0);
    neqsim.process.processmodel.ProcessSystem plant = builder.build();
    plant.run();
    ReformerFurnace furnace = (ReformerFurnace) plant.getUnit("plant reformer furnace");
    assertTrue(furnace.getHeatBalanceRatio() >= 1.0, "heat balance " + furnace.getHeatBalanceRatio());
    assertTrue(furnace.getTubeReformer().hasConverged());
    assertTrue(furnace.getTubeReformer().getMethaneConversion() > 0.75);
  }

  @Test
  void shiftReactorConvergesWithoutNitrogenAndOxygen() {
    WaterGasShiftReactor shift = new WaterGasShiftReactor("shift",
        feed(350.0, 25.0, "CO", 0.12, "water", 0.35, "CO2", 0.05, "hydrogen", 0.46, "methane", 0.02));
    shift.setShiftTemperature(350.0, "C");
    shift.run();
    assertTrue(shift.hasConverged());
    assertEquals(0.862, shift.getCarbonMonoxideConversion(), 0.02);
    assertEquals(3.9, shift.getHeatDutyKW(), 0.2);
  }
}

package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.physicalproperties.system.PhysicalPropertyModel;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.util.steam.Iapws_if97;

public class SteamHeaterTest {
  @Test
  void testSteamHeater() {
    SystemInterface water = new SystemSrkEos(298.15, 1.0);
    water.addComponent("water", 1.0);
    water.setMixingRule(2);
    water.setPhysicalPropertyModel(PhysicalPropertyModel.WATER);

    Stream feed = new Stream("water feed", water);
    feed.setTemperature(25.0, "C");
    feed.setPressure(1.0, "bara");
    feed.setFlowRate(10.0, "kg/hr");

    SteamHeater heater = new SteamHeater("heater", feed);
    heater.setOutTemperature(80.0, "C");
    heater.setSteamInletTemperature(180.0, "C");
    heater.setSteamOutletTemperature(100.0, "C");
    heater.setSteamPressure(2.0, "bara");

    ProcessSystem ps = new ProcessSystem();
    ps.add(feed);
    ps.add(heater);
    ps.run();

    assertEquals(80.0, heater.getOutletStream().getTemperature("C"), 1e-3);
    assertEquals(PhysicalPropertyModel.WATER,
        heater.getOutletStream().getThermoSystem().getPhase(0).getPhysicalPropertyModel());

    double hin = Iapws_if97.h_pt(0.2, 453.15); // 2 bara, 180C
    double hout = Iapws_if97.h_pt(0.2, 373.15); // 2 bara, 100C
    double expectedFlow = heater.getDuty() / ((hin - hout) * 1000.0);
    assertEquals(expectedFlow, heater.getSteamFlowRate("kg/sec"), 1e-2);
  }

  /**
   * Creates a heater for 10,000 kg/h water from 20 to 80 C.
   *
   * @return the heater, not run
   */
  private static SteamHeater waterHeater() {
    SystemInterface water = new SystemSrkEos(293.15, 3.0);
    water.addComponent("water", 1.0);
    water.setMixingRule(2);
    Stream feed = new Stream("water feed", water);
    feed.setFlowRate(10000.0, "kg/hr");
    feed.run();
    SteamHeater heater = new SteamHeater("heater", feed);
    heater.setOutTemperature(80.0, "C");
    return heater;
  }

  /**
   * Runs the heater with steam conditions and returns the heat from one kg of steam.
   *
   * @param pressure steam pressure in bara
   * @param inlet steam temperature in Celsius
   * @param outlet condensate temperature in Celsius, NaN for the default
   * @return duty divided by steam flow in kJ/kg
   */
  private static double heatPerKg(double pressure, double inlet, double outlet) {
    SteamHeater heater = waterHeater();
    heater.setSteamPressure(pressure, "bara");
    heater.setSteamInletTemperature(inlet, "C");
    if (!Double.isNaN(outlet)) {
      heater.setSteamOutletTemperature(outlet, "C");
    }
    heater.run();
    assertTrue(heater.getSteamFlowRate("kg/hr") > 0.0);
    return heater.getDuty() / 1000.0 / heater.getSteamFlowRate("kg/sec");
  }

  /** The example in docs/wiki/steam_heater.md runs. */
  @Test
  void wikiExample() {
    SystemInterface water = new SystemSrkEos(298.15, 1.0);
    water.addComponent("water", 1.0);
    water.setMixingRule(2);
    Stream feed = new Stream("water feed", water);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    SteamHeater heater = new SteamHeater("heater", feed);
    heater.setOutTemperature(80.0, "C");
    heater.setSteamPressure(2.0, "bara");
    heater.setSteamInletTemperature(180.0, "C");
    heater.setSteamOutletTemperature(100.0, "C");
    heater.run();
    assertEquals(2830.394 - 419.17, heater.getDuty() / 1000.0 / heater.getSteamFlowRate("kg/sec"), 0.1);
  }

  /** Default steam gives off superheat and heat of condensation. Reference: Python package iapws. */
  @Test
  void defaultSteamCondenses() {
    SteamHeater heater = waterHeater();
    heater.run();
    assertEquals(2835.970 - 417.436, heater.getDuty() / 1000.0 / heater.getSteamFlowRate("kg/sec"), 0.05);
  }

  /** Saturated condensate follows the steam pressure, and one degree of subcooling changes little. */
  @Test
  void condensateFollowsSteamPressure() {
    double saturated = heatPerKg(5.0, 200.0, Double.NaN);
    assertEquals(2855.896 - 640.185, saturated, 0.05);
    assertEquals(2777.430 - 762.683, heatPerKg(10.0, 180.0, Double.NaN), 0.05);
    assertEquals(saturated, heatPerKg(5.0, 200.0, 151.0), 5.0);
    assertEquals(saturated, heatPerKg(5.0, 200.0, 151.88), 1.0e-6);
    assertEquals(saturated, heatPerKg(5.0, 200.0, 151.8), 0.3);
    assertEquals(2748.108 - 640.185, heatPerKg(5.0, 151.8, Double.NaN), 0.05);
  }

  /** Steam that does not condense, or an inlet that is water, stops with a message and leaves no steam flow. */
  @Test
  void impossibleSteamConditionsAreRefused() {
    // bara, inlet C, outlet C
    double[][] cases = {{5.0, 200.0, 152.04}, {5.0, 200.0, 152.0}, {10.0, 180.0, 180.0}, {12.0, 180.0, Double.NaN},
        {5.0, 200.0, -1.0}, {0.0, 180.0, Double.NaN}, {250.0, 500.0, Double.NaN}, {5.0, 900.0, Double.NaN}};
    for (double[] c : cases) {
      SteamHeater heater = waterHeater();
      heater.run();
      heater.setSteamPressure(c[0], "bara");
      heater.setSteamInletTemperature(c[1], "C");
      if (!Double.isNaN(c[2])) {
        heater.setSteamOutletTemperature(c[2], "C");
      }
      IllegalArgumentException error = assertThrows(IllegalArgumentException.class, heater::run);
      assertTrue(error.getMessage().contains("heater"), error.getMessage());
      assertTrue(Double.isNaN(heater.getSteamFlowRate("kg/hr")));
    }
  }
}

package neqsim.process.equipment.powergeneration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.reactor.GibbsReactor;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.measurementdevice.CombustionEmissionsCalculator;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Independent control-volume balances for the Colab combined-cycle cases (471-474).
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class CombinedCycleBalanceTest {
  /**
   * Prepare a pure stream for the steam and exhaust cases.
   *
   * @param component water or nitrogen
   * @param temperature inlet temperature in K
   * @param pressure absolute pressure in bar
   * @param rate mass rate in kg/s
   * @return equilibrated stream
   */
  private static Stream feed(String component, double temperature, double pressure, double rate) {
    boolean water = "water".equals(component);
    SystemInterface fluid = water ? new SystemSrkCPAstatoil(temperature, pressure)
        : new SystemSrkEos(temperature, pressure);
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule(water ? 10 : 2);
    Stream stream = new Stream(component, fluid);
    stream.setFlowRate(rate, "kg/sec");
    stream.run();
    return stream;
  }

  /** One mole of CO2 per mole of carbon, including carbon already oxidized. */
  @Test
  void flueGasCarbonBalance() {
    String[] names = {"methane", "ethane", "propane", "n-butane", "CO2", "methane", "hydrogen", "i-pentane"};
    int[] carbon = {1, 2, 3, 4, 1, 1, 0, 5};
    for (int i = 0; i < names.length; i++) {
      SystemInterface fuel = new SystemSrkEos(288.15, 1.01325);
      fuel.addComponent(names[i], i == 5 ? 0.9 : 1.0);
      if (i == 5) {
        fuel.addComponent("CO2", 0.1);
      }
      fuel.setMixingRule(2);
      Stream stream = new Stream("fuel", fuel);
      stream.setFlowRate(1000.0, "kg/hr");
      stream.run();
      CombustionEmissionsCalculator meter = new CombustionEmissionsCalculator(stream);
      double expected = carbon[i] * 0.0440095 * stream.getFlowRate("mole/sec");
      assertEquals(expected * 3600.0, meter.getMeasuredValue("kg/hr"), 0.05, names[i]);
      assertEquals(expected, meter.getMeasuredValue("kg/sec"), 2.0e-5, names[i]);
    }
  }

  /** Increasing UA boils more water before superheating begins. */
  @Test
  void boilingRangeClosesBothSides() {
    Stream hot = feed("nitrogen", 808.15, 1.05, 150.0);
    Stream cold = feed("water", 314.7, 30.0, 20.0);
    double lastDuty = 0.0;
    for (double ua : new double[] {1e5, 2e5, 3e5, 4e5, 1e6}) {
      HeatExchanger hx = new HeatExchanger("HRSG", hot, cold);
      hx.setFlowArrangement("counterflow");
      hx.setUAvalue(ua);
      hx.run();
      SystemInterface steam = hx.getOutStream(1).getFluid();
      double gain = steam.getEnthalpy() - cold.getFluid().getEnthalpy();
      assertTrue(gain > lastDuty);
      lastDuty = gain;
      assertEquals(gain, hot.getFluid().getEnthalpy() - hx.getOutStream(0).getFluid().getEnthalpy(), 10.0);
      if (ua <= 3e5) {
        assertEquals(2, steam.getNumberOfPhases());
        assertEquals(233.4, steam.getTemperature("C"), 1.0);
      } else {
        assertTrue(steam.getTemperature("C") > 250.0);
      }
    }
  }

  /** The water side limits Qmax when heated to the exhaust inlet temperature. */
  @Test
  void specifiedFractionOfMaximumDuty() {
    Stream hot = feed("nitrogen", 808.15, 1.05, 150.0);
    Stream cold = feed("water", 314.7, 30.0, 20.0);
    double maxDuty = feed("water", 808.15, 30.0, 20.0).getFluid().getEnthalpy() - cold.getFluid().getEnthalpy();
    HeatExchanger hx = new HeatExchanger("HRSG", hot, cold);
    hx.setFlowArrangement("counterflow");
    double ua = hx.getUAvalue();
    hx.setThermalEffectiveness(0.8);
    hx.run();
    assertEquals(0.8 * maxDuty, hx.getDuty(), 10.0);
    assertEquals(0.8, hx.getThermalEffectiveness(), 1e-12);
    hx.setThermalEffectiveness(0.0);
    assertTrue(hx.needRecalculation());
    hx.run();
    assertEquals(0.0, hx.getDuty(), 1e-6);
    hx.setUAvalue(ua);
    assertTrue(hx.needRecalculation());
    hx.run();
    assertTrue(hx.getDuty() > 0 && hx.getDuty() < 0.01 * maxDuty);
    assertThrows(IllegalArgumentException.class, () -> hx.setThermalEffectiveness(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> hx.setThermalEffectiveness(1.1));
  }

  /** Internal heat transfer cancels at the two-stream boundary. */
  @Test
  void exchangerEntropyUsesBothStreams() {
    Stream hot = feed("nitrogen", 805.0, 1.033, 141.8);
    Stream cold = feed("water", 314.8, 40.0, 18.6);
    HeatExchanger hx = new HeatExchanger("HRSG", hot, cold);
    hx.setFlowArrangement("counterflow");
    hx.setUAvalue(1.2e6);
    hx.run();
    double entropy = hx.getOutStream(0).getFluid().getEntropy() - hot.getFluid().getEntropy()
        + hx.getOutStream(1).getFluid().getEntropy() - cold.getFluid().getEntropy();
    // The water evaporates in the exchanger, so the duty comes from the zone method.
    assertTrue(hx.isZoneMethodUsed());
    assertEquals(18225.0, entropy, 20.0);
    assertEquals(entropy, hx.getEntropyProduction("J/K"), 0.1);
    assertEquals(-288.15 * entropy, hx.getExergyChange("J", 288.15), 50.0);
  }

  /** A sensible-entropy difference cannot account for reaction or chemical exergy. */
  @Test
  void reactorBalanceUnavailableInPlantTotal() {
    SystemInterface fluid = new SystemSrkEos(673.15, 18.0);
    fluid.addComponent("methane", 1.0);
    fluid.addComponent("nitrogen", 22.6);
    fluid.addComponent("oxygen", 6.0);
    fluid.addComponent("argon", 0.27);
    for (String product : new String[] {"CO2", "water", "CO", "hydrogen"}) {
      fluid.addComponent(product, 1e-10);
    }
    fluid.setMixingRule(2);
    Stream feed = new Stream("premix", fluid);
    feed.setFlowRate(1000.0, "mole/sec");
    GibbsReactor combustor = new GibbsReactor("combustor", feed);
    combustor.setEnergyMode("adiabatic");
    combustor.setMaxIterations(5000);
    ProcessSystem plant = new ProcessSystem();
    plant.add(feed);
    plant.add(combustor);
    plant.run();
    assertTrue(combustor.getOutletStream().getTemperature("K") > 1400.0);
    assertTrue(Double.isNaN(combustor.getEntropyProduction("J/K")));
    assertTrue(Double.isNaN(combustor.getExergyChange("J", 288.15)));
    assertTrue(Double.isNaN(combustor.getExergyDestruction("J", 288.15)));
    assertTrue(Double.isNaN(plant.getEntropyProduction("J/K")));
  }

  /** Check the wet outlet directly, without running a second flash. */
  @Test
  void steamShaftAndEntropyBalances() {
    Stream steam = feed("water", 753.15, 40.0, 18.6);
    SteamTurbine st = new SteamTurbine("ST", steam);
    st.setOutletPressure(0.08);
    st.setIsentropicEfficiency(0.85);
    st.run();
    SystemInterface exhaust = st.getOutletStream().getFluid();
    assertEquals(2, exhaust.getNumberOfPhases());
    assertEquals(0.9183, exhaust.getBeta(), 0.002);
    assertEquals(18.925e6, st.getPower(), 5e4);
    assertEquals(st.getPower(), steam.getFluid().getEnthalpy() - exhaust.getEnthalpy(), 10.0);
    double entropy = exhaust.getEntropy() - steam.getFluid().getEntropy();
    assertEquals(10611.0, entropy, 50.0);
    assertEquals(entropy, st.getEntropyProduction("J/K"), 0.1);
    assertEquals(-st.getPower() - 288.15 * entropy, st.getExergyChange("J", 288.15), 10.0);
    assertEquals(288.15 * entropy, st.getExergyDestruction("J", 288.15), 10.0);
  }
}

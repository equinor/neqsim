package neqsim.process.util.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.standards.oilquality.Standard_ASTM_D6377;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.util.readwrite.FluidComponentResponse;
import neqsim.thermo.util.readwrite.FluidResponse;
import neqsim.thermo.util.readwrite.Value;

public class SeparatorResponseTest {
  /** Compare the serialized oil properties against the standard on the identical PR liquid. */
  @Test
  void oilVaporPressureBasisMatchesStandard() {
    SystemPrEos fluid = new SystemPrEos(298.15, 3.0);
    fluid.addComponent("propane", 0.1);
    fluid.addComponent("n-heptane", 0.9);
    fluid.setMixingRule("classic");
    Stream liquid = new Stream("LP liquid", fluid);
    liquid.run();
    Standard_ASTM_D6377 standard = new Standard_ASTM_D6377(liquid.getFluid().clone());
    standard.calculate();
    JsonObject oil = JsonParser.parseString(liquid.toJson()).getAsJsonObject().getAsJsonObject("properties")
        .getAsJsonObject("oil");
    assertEquals("VPCR4", oil.getAsJsonObject("RVP method").get("value").getAsString());
    assertEquals("bubble pressure, beside free water when present",
        oil.getAsJsonObject("TVP method").get("value").getAsString());
    assertEquals("overall stream", oil.getAsJsonObject("vapor pressure composition").get("value").getAsString());
    JsonObject reference = oil.getAsJsonObject("vapor pressure reference temperature");
    assertEquals(37.8, reference.get("value").getAsDouble(), 1e-9);
    assertEquals("C", reference.get("unit").getAsString());
    for (String key : new String[] {"RVP", "TVP"}) {
      JsonObject reading = oil.getAsJsonObject(key);
      assertEquals(standard.getValue(key, reading.get("unit").getAsString()), reading.get("value").getAsDouble(), 1e-5);
    }
    assertEquals(3.0, liquid.getPressure("bara"), 1e-8);
  }

  /** The wet gas of NeqSim-Colab issue 646, where the feed got a vapor pressure of zero. */
  @Test
  void feedWithoutBubblePointHasNoVaporPressure() {
    SystemSrkEos fluid = new SystemSrkEos(303.15, 30.0);
    fluid.addComponent("nitrogen", 0.01);
    fluid.addComponent("CO2", 0.02);
    fluid.addComponent("methane", 0.80);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.05);
    fluid.addComponent("n-butane", 0.02);
    fluid.addComponent("n-hexane", 0.02);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(50000.0, "kg/hr");
    feed.run();
    Separator scrubber = new Separator("scrubber", feed);
    scrubber.run();

    JsonObject feedOil = JsonParser.parseString(feed.toJson()).getAsJsonObject().getAsJsonObject("properties")
        .getAsJsonObject("oil");
    for (String key : new String[] {"RVP", "TVP"}) {
      assertFalse(feedOil.has(key), feedOil.toString());
      assertTrue(feedOil.getAsJsonObject(key + " status").get("value").getAsString().contains("no bubble point"));
    }
    JsonObject liquid = JsonParser.parseString(scrubber.getLiquidOutStream().toJson()).getAsJsonObject()
        .getAsJsonObject("properties").getAsJsonObject("oil");
    assertEquals(31.6, liquid.getAsJsonObject("TVP").get("value").getAsDouble(), 0.1);
    assertEquals(9.9, liquid.getAsJsonObject("RVP").get("value").getAsDouble(), 0.1);
  }

  @Test
  void testWrite() {
    SystemSrkEos testSystem = new SystemSrkEos(298.0, 10.0);
    testSystem.addComponent("methane", 100.0);
    testSystem.addComponent("n-heptane", 100.0);
    testSystem.addComponent("water", 100.0);
    testSystem.setMixingRule("classic");
    testSystem.setMultiPhaseCheck(true);

    ProcessSystem processOps = new ProcessSystem();

    Stream inletStream = new Stream("feed stream", testSystem);
    inletStream.setPressure(10.0, "bara");
    inletStream.setTemperature(20.0, "C");
    inletStream.setFlowRate(290.0, "kg/hr");

    Separator separator = new Separator("two phase separator", inletStream);
    separator.setInternalDiameter(0.05);

    ThreePhaseSeparator separator3phase = new ThreePhaseSeparator("three phase separator", inletStream);
    separator3phase.setInternalDiameter(0.05);
    separator3phase.setEntrainment(0.01, "mass", "product", "oil", "aqueous");
    separator3phase.setEntrainment(0.02, "mass", "product", "aqueous", "oil");

    HeatExchanger hx1 = new HeatExchanger("E-100", separator3phase.getGasOutStream());
    hx1.setGuessOutTemperature(273.15 + 35.0);
    hx1.setUAvalue(444000.2);
    hx1.setFeedStream(1, separator3phase.getOilOutStream());

    Pump pump1 = new Pump("pump", separator3phase.getOilOutStream());
    pump1.setTagName("20PA-001");
    pump1.setOutletPressure(100.0);

    processOps.add(inletStream);
    processOps.add(separator);
    processOps.add(separator3phase);
    // processOps.add(hx1);
    processOps.add(pump1);
    processOps.run();

    separator.toJson();
    String sep3json = separator3phase.toJson();
    hx1.toJson();
    pump1.toJson();
    JsonObject jsonObject = JsonParser.parseString(sep3json).getAsJsonObject();
    JsonObject quality = jsonObject.getAsJsonObject("liquidQuality");
    org.junit.jupiter.api.Assertions.assertTrue(quality.get("oilInWaterPpmMass").getAsDouble() > 0);
    org.junit.jupiter.api.Assertions.assertTrue(quality.get("waterInOilPpmMass").getAsDouble() > 0);
    double waterRate = separator3phase.getWaterOutStream().getFlowRate("m3/hr");
    double oilRate = separator3phase.getOilOutStream().getFlowRate("m3/hr");
    assertEquals(waterRate / (waterRate + oilRate), quality.get("outletWaterCut").getAsDouble(), 1e-8);
    Double reldens = jsonObject.getAsJsonObject("feed").getAsJsonObject("properties").getAsJsonObject("oil")
        .getAsJsonObject("relative density").get("value").getAsDouble();
    assertEquals(0.688292615281, reldens, 0.01);

    StreamResponse streamResponse = new StreamResponse(inletStream);
    Value temperature = streamResponse.conditions.get("overall").get("temperature");
    assertEquals(Value.class, temperature.getClass());
    JsonObject serializedTemperature = JsonParser.parseString(inletStream.toJson()).getAsJsonObject()
        .getAsJsonObject("conditions").getAsJsonObject("overall").getAsJsonObject("temperature");
    assertEquals(temperature.value, serializedTemperature.get("value").getAsString());
    assertEquals(temperature.unit, serializedTemperature.get("unit").getAsString());
    PumpResponse pumpResponse = new PumpResponse(pump1);
    Value power = pumpResponse.data.get("power");
    assertEquals(Value.class, power.getClass());
    JsonObject serializedPower = JsonParser.parseString(pump1.toJson()).getAsJsonObject().getAsJsonObject("data")
        .getAsJsonObject("power");
    assertEquals(power.value, serializedPower.get("value").getAsString());
    assertEquals(power.unit, serializedPower.get("unit").getAsString());

    ThreePhaseSeparatorResponse response = new ThreePhaseSeparatorResponse(separator3phase);
    assertEquals(FluidResponse.class, response.gasFluid.getClass());
    assertEquals(FluidResponse.class, response.oilFluid.getClass());
    neqsim.thermo.util.readwrite.Value gasPressure = response.gasFluid.conditions.get("overall").get("pressure");
    assertEquals(neqsim.thermo.util.readwrite.Value.class, gasPressure.getClass());

    Gson gson = new Gson();
    JsonObject pressure = gson.toJsonTree(response).getAsJsonObject().getAsJsonObject("gasFluid")
        .getAsJsonObject("conditions").getAsJsonObject("overall").getAsJsonObject("pressure");
    assertEquals(gasPressure.unit, pressure.get("unit").getAsString());
    assertEquals(separator3phase.getGasOutStream().getFluid().getPressure(gasPressure.unit),
        pressure.get("value").getAsDouble(), 1e-8);
    FluidComponentResponse components = new FluidComponentResponse(inletStream.getFluid());
    Value moleFraction = components.properties.get("methane").get("Mole Fraction");
    assertEquals(Value.class, moleFraction.getClass());
    JsonObject serializedFraction = gson.toJsonTree(components).getAsJsonObject().getAsJsonObject("properties")
        .getAsJsonObject("methane").getAsJsonObject("Mole Fraction");
    assertEquals(moleFraction.value, serializedFraction.get("value").getAsString());
    assertEquals(1.0 / 3.0, serializedFraction.get("value").getAsDouble(), 1e-8);
    assertEquals("-", serializedFraction.get("unit").getAsString());
  }
}

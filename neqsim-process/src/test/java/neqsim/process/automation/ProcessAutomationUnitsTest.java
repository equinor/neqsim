package neqsim.process.automation;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * A value is given in the requested unit or refused, never in another unit under the requested name (NeqSim-Colab issue
 * 1016).
 */
class ProcessAutomationUnitsTest {
  private static ProcessSystem process;
  private static ProcessAutomation automation;

  @BeforeAll
  static void solveProcess() {
    process = buildProcess();
    automation = new ProcessAutomation(process);
  }

  private static Stream stream(String name, String component, double celsius, double bara) {
    SystemInterface fluid = new SystemSrkEos(273.15 + celsius, bara);
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule("classic");
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(10000.0, "kg/hr");
    return stream;
  }

  private static ProcessSystem buildProcess() {
    Stream feed = stream("feed", "methane", 30.0, 50.0);
    Compressor compressor = new Compressor("compressor", feed);
    // Set in psi, so that the stored number is not in the default unit
    compressor.setOutletPressure(1450.377377, "psi");
    Cooler cooler = new Cooler("cooler", compressor.getOutletStream());
    cooler.setOutletTemperature(40.0, "C");
    ThrottlingValve valve = new ThrottlingValve("valve", cooler.getOutletStream());
    valve.setOutletPressure(80.0, "bara");
    AdiabaticPipe pipe = new AdiabaticPipe("pipe", valve.getOutletStream());
    pipe.setLength(5000.0);
    pipe.setDiameter(0.2);
    Stream cold = stream("cold", "methane", 5.0, 60.0);
    HeatExchanger exchanger = new HeatExchanger("exchanger", pipe.getOutletStream(), cold);
    exchanger.setUAvalue(5000.0);
    Pump pump = new Pump("pump", stream("oil", "n-heptane", 20.0, 5.0));
    pump.setOutletPressure(290.0754754, "psi");

    ProcessSystem system = new ProcessSystem();
    system.add(feed);
    system.add(compressor);
    system.add(cooler);
    system.add(valve);
    system.add(pipe);
    system.add(cold);
    system.add(exchanger);
    system.add(pump.getInletStream());
    system.add(pump);
    system.run();
    return system;
  }

  @ParameterizedTest
  @ValueSource(strings = {"bar", "bara", "C", "m3/hr", "banana", "mW"})
  void powerInAnotherQuantityIsRefused(String unit) {
    UnsupportedUnitException refused = assertThrows(UnsupportedUnitException.class,
        () -> automation.getVariableValue("compressor.power", unit));
    assertEquals("Unit '" + unit + "' is not a power unit. Use W, kW, MW, hp, BTU/hr", refused.getMessage());
  }

  /** Every property is refused in a unit of another quantity, whether or not its getter takes a unit. */
  @ParameterizedTest
  @CsvSource({"compressor.outletPressure,kW", "compressor.outletTemperature,bara", "compressor.speed,bar",
      "compressor.polytropicEfficiency,bara", "compressor.compressionRatio,bara", "compressor.polytropicHead,bara",
      "cooler.duty,bara", "exchanger.duty,bara", "exchanger.UAvalue,kW", "exchanger.thermalEffectiveness,C",
      "pump.power,C", "pump.outletPressure,m", "valve.Cv,bara", "valve.percentValveOpening,bara", "pipe.length,bara",
      "pipe.diameter,C", "pipe.pressureDrop,m", "feed.flowRate,bara", "feed.temperature,bara", "feed.pressure,C",
      "feed.density,bara", "feed.molarMass,bara", "cooler.outletStream.flowRate,C", "cooler.outletStream.density,kW",
      "cooler.outletStream.temperature,kW", "cooler.outletStream.moleFraction_methane,bara"})
  void unitOfAnotherQuantityIsRefused(String address, String unit) {
    assertDoesNotThrow(() -> automation.getVariableValue(address, null));
    assertThrows(UnsupportedUnitException.class, () -> automation.getVariableValue(address, unit));
  }

  /** Factors are written out here, so that the test does not repeat the conversion of the code. */
  @ParameterizedTest
  @CsvSource({"compressor.power,W,kW,0.001", "compressor.power,W,MW,1e-6", "compressor.power,W,hp,0.00134102209",
      "cooler.duty,W,kW,0.001", "exchanger.duty,W,kW,0.001", "exchanger.UAvalue,W/K,kW/K,0.001",
      "compressor.outletPressure,bara,psi,14.5037738", "pump.outletPressure,bara,kPa,100",
      "compressor.polytropicEfficiency,-,%,100", "valve.percentValveOpening,%,fraction,0.01",
      "compressor.polytropicHead,kJ/kg,J/kg,1000", "compressor.polytropicHead,m,meter,1", "valve.Cv,US,SI,0.865051903",
      "pipe.length,m,km,0.001", "pipe.diameter,m,mm,1000", "pipe.pressureDrop,bar,psi,14.5037738",
      "pipe.pressureDrop,bar,barg,1", "feed.density,kg/m3,lb/ft3,0.0624279606", "feed.molarMass,kg/mol,g/mol,1000",
      "feed.flowRate,kg/hr,kg/day,24"})
  void valueIsConverted(String address, String unit, String otherUnit, double factor) {
    double value = automation.getVariableValue(address, unit);
    assertTrue(value != 0.0 && Double.isFinite(value), address + " must have a value to test the factor with");
    assertEquals(value * factor, automation.getVariableValue(address, otherUnit), Math.abs(value * factor) * 1.0e-6);
  }

  @Test
  void outletPressureIsInTheRequestedUnitWhateverUnitItWasSetIn() {
    assertEquals(100.0, automation.getVariableValue("compressor.outletPressure", "bara"), 1.0e-4);
    assertEquals(100.0, automation.getVariableValue("compressor.outletPressure", null), 1.0e-4);
    assertEquals(98.98675, automation.getVariableValue("compressor.outletPressure", "barg"), 1.0e-4);
    assertEquals(20.0, automation.getVariableValue("pump.outletPressure", "bara"), 1.0e-4);
  }

  @Test
  void unitWithoutARequestIsNamed() {
    assertEquals("W", automation.getUnitWhenNoneGiven("compressor.power"));
    assertEquals("K", automation.getUnitWhenNoneGiven("cooler.outletTemperature"));
    assertEquals("kg/hr", automation.getUnitWhenNoneGiven("feed.flowRate"));
    assertEquals("-", automation.getUnitWhenNoneGiven("compressor.compressionRatio"));
    for (String address : new String[] {"compressor.power", "compressor.outletPressure", "cooler.outletTemperature",
        "feed.flowRate", "valve.Cv", "compressor.polytropicHead", "valve.percentValveOpening"}) {
      String unit = automation.getUnitWhenNoneGiven(address);
      double value = automation.getVariableValue(address, "");
      assertEquals(value, automation.getVariableValue(address, unit), Math.abs(value) * 1.0e-12, address);
    }
    assertThrows(IllegalArgumentException.class, () -> automation.getUnitWhenNoneGiven("compressor.nothing"));
  }

  /** Every listed variable can be read in its listed unit and in all units that are said to be allowed. */
  @Test
  void everyListedUnitCanBeRead() {
    int units = 0;
    for (String name : automation.getUnitList()) {
      for (SimulationVariable variable : automation.getVariableList(name)) {
        String address = variable.getAddress();
        assertDoesNotThrow(() -> automation.getVariableValue(address, variable.getDefaultUnit()), address);
        List<String> allowed = automation.getAllowedUnits(address);
        assertFalse(allowed.isEmpty(), address);
        for (String unit : allowed) {
          assertDoesNotThrow(() -> automation.getVariableValue(address, unit), address + " in " + unit);
          units++;
        }
      }
    }
    assertTrue(units > 200, "checked " + units + " units");
    assertTrue(automation.getAllowedUnits("compressor.nothing").isEmpty());
  }

  @Test
  void safeReadExplainsTheUnitAndNamesTheDefault() {
    JsonObject refused = JsonParser.parseString(automation.getVariableValueSafe("compressor.power", "bar"))
        .getAsJsonObject();
    assertFalse(refused.has("value"), refused.toString());
    assertTrue(refused.toString().contains("UNKNOWN_UNIT"), refused.toString());
    assertTrue(refused.toString().contains("is not a power unit"), refused.toString());
    JsonObject read = JsonParser.parseString(automation.getVariableValueSafe("compressor.power", null))
        .getAsJsonObject();
    assertEquals("W", read.get("unit").getAsString());
  }

  @Test
  void trialReportsAReadbackInAWrongUnit() {
    ProcessAutomation trial = new ProcessAutomation(buildProcess());
    JsonObject result = JsonParser
        .parseString(trial.evaluate(Collections.singletonMap("compressor.outletPressure", 90.0), "bara",
            List.of("compressor.power", "compressor.outletStream.pressure")))
        .getAsJsonObject();
    assertTrue(result.getAsJsonObject("readbackErrors").has("compressor.power"), result.toString());
    assertEquals(90.0, result.getAsJsonObject("readbacks").get("compressor.outletStream.pressure").getAsDouble(),
        1.0e-6);
  }

  @Test
  void writtenValueIsConvertedOrRefused() {
    ProcessAutomation writable = new ProcessAutomation(buildProcess());
    writable.setVariableValue("pipe.length", 3.0, "km");
    assertEquals(3000.0, writable.getVariableValue("pipe.length", "m"), 1.0e-9);
    writable.setVariableValue("compressor.isentropicEfficiency", 80.0, "%");
    assertEquals(0.8, writable.getVariableValue("compressor.isentropicEfficiency", null), 1.0e-12);
    writable.setVariableValue("valve.Cv", 100.0, "SI");
    assertEquals(115.6, writable.getVariableValue("valve.Cv", "US"), 1.0e-9);
    // Without a unit the value is in bara, also when the last value was given in psi
    writable.setVariableValue("compressor.outletPressure", 90.0, null);
    assertEquals(90.0, writable.getVariableValue("compressor.outletPressure", "bara"), 1.0e-9);

    for (String address : new String[] {"pipe.length", "compressor.speed", "feed.flowRate", "feed.pressure",
        "feed.temperature", "compressor.outletPressure", "cooler.outletTemperature", "exchanger.UAvalue"}) {
      double before = writable.getVariableValue(address, null);
      assertThrows(UnsupportedUnitException.class, () -> writable.setVariableValue(address, 1.0, "banana"), address);
      assertEquals(before, writable.getVariableValue(address, null), 0.0, address + " must be unchanged");
    }
    // An impossible value in a correct unit is not reported as a unit error
    IllegalArgumentException negative = assertThrows(IllegalArgumentException.class,
        () -> writable.setVariableValue("feed.flowRate", -1.0, "kg/hr"));
    assertFalse(negative instanceof UnsupportedUnitException);
  }

  @Test
  void compressorRefusesAnUnknownPowerUnit() {
    Compressor compressor = (Compressor) process.getUnit("compressor");
    assertEquals(compressor.getPower() / 745.699872, compressor.getPower("hp"), 1.0e-9);
    assertThrows(IllegalArgumentException.class, () -> compressor.getPower("bar"));
    assertEquals(compressor.getPolytropicHead("meter"), automation.getVariableValue("compressor.polytropicHead", "m"),
        0.0);
  }

  @Test
  void spellingInOtherCaseIsAccepted() {
    double kilowatt = automation.getVariableValue("compressor.power", "kW");
    assertEquals(kilowatt, automation.getVariableValue("compressor.power", " KW "), 0.0);
    assertEquals(automation.getVariableValue("feed.temperature", "C"),
        automation.getVariableValue("feed.temperature", "degC"), 0.0);
  }
}

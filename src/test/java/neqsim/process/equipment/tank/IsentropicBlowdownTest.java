package neqsim.process.equipment.tank;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.tank.VesselDepressurization.CalculationType;
import neqsim.process.equipment.tank.VesselDepressurization.HeatTransferType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Isentropic blowdown of an invented 5 m3 vessel through a 20 mm orifice, without heat transfer. */
class IsentropicBlowdownTest {
  private static VesselDepressurization vessel(String composition, double temperature, double pressure) {
    SystemInterface fluid = new SystemSrkEos(temperature, pressure);
    for (String part : composition.split(" ")) {
      String[] nameAndFraction = part.split(":");
      fluid.addComponent(nameAndFraction[0], Double.parseDouble(nameAndFraction[1]));
    }
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    VesselDepressurization vessel = new VesselDepressurization("vessel", feed);
    vessel.setVolume(5.0);
    vessel.setCalculationType(CalculationType.ISENTROPIC);
    vessel.setHeatTransferType(HeatTransferType.ADIABATIC);
    vessel.setOrificeDiameter(0.02);
    vessel.setBackPressure(1.0);
    vessel.run();
    return vessel;
  }

  private static double entropyPerKilogram(VesselDepressurization vessel) {
    SystemInterface fluid = vessel.getThermoSystem();
    return fluid.getEntropy() / (fluid.getTotalNumberOfMoles() * fluid.getMolarMass());
  }

  /** The fluid was heated, by up to 250 K, when the first liquid or the first gas appeared before. */
  @ParameterizedTest
  @CsvSource({"CO2:1.0,313.15,60", "CO2:0.96 nitrogen:0.02 methane:0.01 hydrogen:0.01,278.15,45",
      "propane:0.65 n-butane:0.35,300.05,8", "methane:1.0,298.15,100"})
  void entropyIsConstantAndPressureFalls(String composition, double temperature, double pressure) {
    VesselDepressurization vessel = vessel(composition, temperature, pressure);
    double entropy = entropyPerKilogram(vessel);
    double previousPressure = vessel.getPressure("bara");
    UUID id = UUID.randomUUID();
    for (int second = 1; second <= 300; second++) {
      vessel.runTransient(1.0, id);
      assertEquals(entropy, entropyPerKilogram(vessel), 0.01, "J/kg/K after " + second + " s");
      assertTrue(vessel.getPressure("bara") < previousPressure, "pressure after " + second + " s");
      previousPressure = vessel.getPressure("bara");
    }
    assertEquals(2, vessel.getThermoSystem().getNumberOfPhases(), "the run must reach the two-phase region");
    assertEquals(0, vessel.getFailedFlashSteps());
  }

  /** CoolProp gives 3.9 °C at 36.8 bara and -10.4 °C at 26.2 bara for the same entropy change. */
  @Test
  void carbonDioxideTemperatureIsCloseToReference() {
    VesselDepressurization vessel = vessel("CO2:1.0", 313.15, 60.0);
    UUID id = UUID.randomUUID();
    for (int second = 1; second <= 120; second++) {
      vessel.runTransient(1.0, id);
      if (second == 60) {
        assertEquals(36.8, vessel.getPressure("bara"), 0.1);
        assertEquals(3.9, vessel.getTemperature() - 273.15, 2.5);
      }
    }
    assertEquals(26.2, vessel.getPressure("bara"), 0.1);
    assertEquals(-10.4, vessel.getTemperature() - 273.15, 1.0);
  }
}

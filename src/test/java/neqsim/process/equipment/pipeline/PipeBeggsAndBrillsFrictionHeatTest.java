package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Friction heat is part of the energy balance of a pipe and is counted once. */
class PipeBeggsAndBrillsFrictionHeatTest {

  /**
   * Compares adiabatic, horizontal pipes with separate calculations in CoolProp.
   *
   * @param component component in the pipe
   * @param flow flow in kg/hr
   * @param length pipe length in m
   * @param diameter inner diameter in m
   * @param pressure inlet pressure in bara
   * @param temperature inlet temperature in °C
   * @param outletTemperature outlet temperature from CoolProp in °C
   * @param tolerance accepted difference in °C
   */
  @ParameterizedTest
  @CsvSource({"methane, 400000, 100000, 0.5, 150, 50, 39.20, 1.0", "water, 250000, 20000, 0.3, 60, 20, 20.114, 0.02"})
  void enthalpyIsConstantInAnAdiabaticPipe(String component, double flow, double length, double diameter,
      double pressure, double temperature, double outletTemperature, double tolerance) {
    for (boolean frictionHeating : new boolean[] {false, true}) {
      SystemInterface fluid = new SystemSrkEos(273.15 + temperature, pressure);
      fluid.addComponent(component, 1.0);
      fluid.setMixingRule("classic");
      Stream feed = new Stream("feed", fluid);
      feed.setFlowRate(flow, "kg/hr");
      feed.run();
      PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipe", feed);
      pipe.setLength(length);
      pipe.setDiameter(diameter);
      pipe.setElevation(0.0);
      pipe.setPipeWallRoughness(4.6e-5);
      pipe.setNumberOfIncrements(40);
      pipe.setHeatTransferMode(PipeBeggsAndBrills.HeatTransferMode.ADIABATIC);
      pipe.setIncludeFrictionHeating(frictionHeating);
      pipe.run();

      assertEquals(feed.getFluid().getEnthalpy("kJ/kg"), pipe.getOutletStream().getFluid().getEnthalpy("kJ/kg"), 0.01);
      assertEquals(outletTemperature, pipe.getOutletStream().getTemperature("C"), tolerance);
    }
  }
}

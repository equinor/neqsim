package neqsim.process.measurementdevice;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

public class HydrocarbonDewPointAnalyserTest {
  @Test
  void testHCdewPoint() {
    SystemInterface thermoSystem = new SystemSrkEos(298.0, 50.0);
    thermoSystem.addComponent("methane", 1.0);
    thermoSystem.addComponent("ethane", .1);
    thermoSystem.addComponent("propane", 0.1);
    thermoSystem.addComponent("i-butane", 0.001);
    thermoSystem.addComponent("n-butane", 0.001);
    thermoSystem.addComponent("i-pentane", 0.001);
    thermoSystem.addComponent("n-pentane", 0.0001);
    thermoSystem.setMixingRule("classic");
    Stream stream1 = new Stream("stream 1", thermoSystem);
    HydrocarbonDewPointAnalyser hc_analyser = new HydrocarbonDewPointAnalyser("hc analyser", stream1);
    ProcessSystem process1 = new ProcessSystem();
    process1.add(stream1);
    process1.add(hc_analyser);

    process1.run();
    hc_analyser.setReferencePressure(40.0);
    hc_analyser.getMeasuredValue("C");
    Assertions.assertEquals(-15.5320654461238, hc_analyser.getMeasuredValue("C"), 1e-5);

    Assertions.assertEquals(-15.532065446123, stream1.getHydrocarbonDewPoint("C", 40.0, "bara"), 1e-5);
  }

  /** Rich gas with two temperature roots at 90 bara. */
  private Stream richGas(SystemInterface gas) {
    gas.addComponent("methane", 0.82);
    gas.addComponent("ethane", 0.09);
    gas.addComponent("propane", 0.06);
    gas.addComponent("n-butane", 0.02);
    gas.addComponent("n-hexane", 0.01);
    gas.setMixingRule("classic");
    gas.init(0);
    return new Stream("rich gas", gas);
  }

  /** Independent cooling bracket, without invoking a saturation flash. */
  private double coolingBoundary(Stream source, double pressure, double cold, double warm) {
    Assertions.assertEquals(2, phaseCount(source, pressure, cold));
    Assertions.assertEquals(1, phaseCount(source, pressure, warm));
    for (int i = 0; i < 18; i++) {
      double mid = 0.5 * (cold + warm);
      if (phaseCount(source, pressure, mid) > 1) {
        cold = mid;
      } else {
        warm = mid;
      }
    }
    return 0.5 * (cold + warm);
  }

  private int phaseCount(Stream source, double pressure, double temperatureC) {
    SystemInterface probe = source.getFluid().clone();
    probe.setPressure(pressure, "bara");
    probe.setTemperature(temperatureC, "C");
    new ThermodynamicOperations(probe).TPflash();
    return probe.getNumberOfPhases();
  }

  @Test
  void selectsCondensationOnCoolingForTwoCubicModels() {
    for (SystemInterface gas : new SystemInterface[] {new SystemSrkEos(298.15, 20.0), new SystemPrEos(298.15, 20.0)}) {
      Stream export = richGas(gas);
      double upper = coolingBoundary(export, 90.0, 10.0, 40.0);
      Assertions.assertEquals(upper, export.getHydrocarbonDewPoint("C", 90.0, "bara"), 0.002);
      Assertions.assertEquals(298.15, gas.getTemperature(), 1e-9);
      Assertions.assertEquals(20.0, gas.getPressure(), 1e-9);
    }
  }

  @Test
  void retainsUpperRootNearPressureMaximum() {
    Stream export = richGas(new SystemSrkEos(298.15, 20.0));
    double upper = coolingBoundary(export, 110.0, 0.0, 15.0);
    Assertions.assertEquals(upper, export.getHydrocarbonDewPoint("C", 110.0, "bara"), 0.002);
  }

  @Test
  void unresolvedPressureNeverReturnsTheTrialTemperature() {
    Stream export = richGas(new SystemSrkEos(298.15, 20.0));
    HydrocarbonDewPointAnalyser analyser = new HydrocarbonDewPointAnalyser(export);
    analyser.setReferencePressure(130.0);
    Assertions.assertThrows(IllegalStateException.class, () -> analyser.getMeasuredValue("C"));
    Assertions.assertThrows(IllegalStateException.class, () -> export.getHydrocarbonDewPoint("K", 116.0, "bara"));
    analyser.setReferencePressure(40.0);
    Assertions.assertEquals(32.05449, analyser.getMeasuredValue("C"), 0.001);
  }

  @Test
  void streamHonoursPressureUnitsAndChecksInputs() {
    Stream export = richGas(new SystemSrkEos(298.15, 20.0));
    double expected = export.getHydrocarbonDewPoint("K", 40.0, "bara");
    Assertions.assertEquals(expected, export.getHydrocarbonDewPoint("K", 4000000.0, "Pa"), 1e-7);
    Assertions.assertEquals(expected, export.getHydrocarbonDewPoint("K", 4.0, "MPa"), 1e-7);
    Assertions.assertThrows(IllegalArgumentException.class, () -> export.getHydrocarbonDewPoint("C", 0.0, "bar"));
    Assertions.assertThrows(IllegalArgumentException.class,
        () -> export.getHydrocarbonDewPoint("C", Double.NaN, "bara"));
  }

  @Test
  void pureMethaneCanCondenseWithoutATwoPhaseInterval() {
    SystemInterface fluid = new SystemSrkEos(298.15, 20.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    Stream source = new Stream("methane", fluid);
    Assertions.assertEquals(-120.19593, source.getHydrocarbonDewPoint("C", 12.0, "bara"), 0.001);
    Assertions.assertThrows(IllegalStateException.class, () -> source.getHydrocarbonDewPoint("C", 90.0, "bara"));
  }

  @Test
  void removingWaterDoesNotChangeTheSource() {
    Stream wet = richGas(new SystemSrkEos(298.15, 20.0));
    wet.getFluid().addComponent("water", 0.002);
    wet.getFluid().setMixingRule("classic");
    wet.getFluid().init(0);
    double water = wet.getFluid().getComponent("water").getz();
    Assertions.assertEquals(26.43476, wet.getHydrocarbonDewPoint("C", 90.0, "bara"), 0.002);
    Assertions.assertEquals(water, wet.getFluid().getComponent("water").getz(), 1.0e-12);
    Assertions.assertEquals(6, wet.getFluid().getNumberOfComponents());
  }
}

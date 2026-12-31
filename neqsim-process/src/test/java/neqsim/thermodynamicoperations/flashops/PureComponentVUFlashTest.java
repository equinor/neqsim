package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Tests the flash at constant volume and energy for a pure component that is, or starts to be, boiling. */
class PureComponentVUFlashTest {
  private static final double TOLERANCE = 1.0e-6;

  private static SystemInterface fluid(String model, String component, double temperature, double pressure) {
    SystemInterface fluid;
    if ("CPA".equals(model)) {
      fluid = new SystemSrkCPAstatoil(temperature, pressure);
    } else if ("PR".equals(model)) {
      fluid = new SystemPrEos(temperature, pressure);
    } else {
      fluid = new SystemSrkEos(temperature, pressure);
    }
    fluid.addComponent(component, 1000.0);
    if ("CPA".equals(model)) {
      fluid.setMixingRule(10);
    } else {
      fluid.setMixingRule("classic");
    }
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    return fluid;
  }

  private static void assertVolumeAndEnergy(SystemInterface fluid, double volume, double energy, String label) {
    assertEquals(1.0, fluid.getVolume() / volume, TOLERANCE, label + ": volume");
    double scale = Math.max(Math.abs(energy), fluid.getTotalNumberOfMoles() * 8.314 * fluid.getTemperature());
    assertEquals(0.0, (fluid.getInternalEnergy() - energy) / scale, TOLERANCE, label + ": energy");
  }

  /** Liquid expands at constant energy. These cases returned one phase with a wrong volume before, without an error. */
  @ParameterizedTest
  @CsvSource({"CO2,10,45.5", "propane,25,12", "n-butane,60,6.5", "ammonia,25,16", "methane,-120,20", "water,200,30"})
  void expandedLiquidBoils(String component, double temperatureC, double pressure) {
    for (String model : new String[] {"SRK", "PR", "CPA"}) {
      double previousPressure = pressure;
      for (double growth : new double[] {1.01, 1.1, 2.0, 20.0}) {
        SystemInterface liquid = fluid(model, component, temperatureC + 273.15, pressure);
        double volume = liquid.getVolume() * growth;
        double energy = liquid.getInternalEnergy();
        new ThermodynamicOperations(liquid).VUflash(volume, energy);
        liquid.init(3);
        String label = model + " " + component + " x" + growth;
        assertVolumeAndEnergy(liquid, volume, energy, label);
        assertEquals(2, liquid.getNumberOfPhases(), label);
        assertEquals(true, liquid.getPressure() < previousPressure, label + ": pressure must fall");
        previousPressure = liquid.getPressure();
      }
    }
  }

  /** The answer is found also from a start far away, on the other side of the saturation line or above critical. */
  @ParameterizedTest
  @CsvSource({"SRK,CO2", "SRK,water", "PR,propane", "PR,n-heptane", "CPA,methane", "CPA,ammonia"})
  void knownStatesAreFoundFromRandomStarts(String model, String component) throws Exception {
    Random random = new Random(706);
    SystemInterface properties = fluid(model, component, 300.0, 1.0);
    double criticalTemperature = properties.getPhase(0).getComponent(0).getTC();
    double criticalPressure = properties.getPhase(0).getComponent(0).getPC();
    double lowestTemperature = Math.max(0.5 * criticalTemperature,
        properties.getPhase(0).getComponent(0).getTriplePointTemperature());
    double lowestPressure = Math.max(0.01 * criticalPressure,
        1.05 * properties.getPhase(0).getComponent(0).getTriplePointPressure());
    for (int trial = 0; trial < 20; trial++) {
      SystemInterface wanted;
      if (trial % 2 == 0) {
        double pressure = lowestPressure + random.nextDouble() * (0.95 * criticalPressure - lowestPressure);
        double vapourFraction = 0.01 + 0.98 * random.nextDouble();
        wanted = fluid(model, component, 300.0, pressure);
        new ThermodynamicOperations(wanted).bubblePointTemperatureFlash();
        wanted.setBeta(0, vapourFraction);
        wanted.setBeta(1, 1.0 - vapourFraction);
        wanted.init(3);
      } else {
        wanted = fluid(model, component, lowestTemperature + random.nextDouble() * criticalTemperature,
            criticalPressure * Math.pow(10.0, -2.0 + 3.0 * random.nextDouble()));
      }
      SystemInterface found = fluid(model, component, lowestTemperature + random.nextDouble() * criticalTemperature,
          criticalPressure * Math.pow(10.0, -2.0 + 2.5 * random.nextDouble()));
      new ThermodynamicOperations(found).VUflash(wanted.getVolume(), wanted.getInternalEnergy());
      found.init(3);
      String label = model + " " + component + " trial " + trial;
      assertVolumeAndEnergy(found, wanted.getVolume(), wanted.getInternalEnergy(), label);
      assertEquals(wanted.getTemperature(), found.getTemperature(), 1.0e-3, label + ": temperature");
      assertEquals(1.0, found.getPressure() / wanted.getPressure(), 1.0e-3, label + ": pressure");
      assertEquals(wanted.getNumberOfPhases(), found.getNumberOfPhases(), label + ": phases");
    }
  }

  /** An energy that no fluid state has must give an error, and leave the pressure and temperature as they were. */
  @Test
  void impossibleSpecificationGivesAnError() {
    SystemInterface liquid = fluid("SRK", "CO2", 283.15, 60.0);
    double volume = liquid.getVolume();
    ThermodynamicOperations operations = new ThermodynamicOperations(liquid);
    double impossibleEnergy = liquid.getInternalEnergy() - 1.0e9;
    assertThrows(IllegalStateException.class, () -> operations.VUflash(volume, impossibleEnergy));
    assertEquals(283.15, liquid.getTemperature(), 1.0e-9);
    assertEquals(60.0, liquid.getPressure(), 1.0e-9);
  }

  @Test
  void invalidSpecificationIsRefused() {
    SystemInterface liquid = fluid("SRK", "CO2", 283.15, 60.0);
    ThermodynamicOperations operations = new ThermodynamicOperations(liquid);
    double energy = liquid.getInternalEnergy();
    double volume = liquid.getVolume();
    assertThrows(IllegalArgumentException.class, () -> operations.VUflash(0.0, energy));
    assertThrows(IllegalArgumentException.class, () -> operations.VUflash(Double.NaN, energy));
    assertThrows(IllegalArgumentException.class, () -> operations.VUflash(volume, Double.NaN));
  }

  /** The general iteration is kept for callers that use it directly, but it must not return an unsolved state. */
  @Test
  void generalIterationDoesNotReturnAnUnsolvedState() {
    SystemInterface liquid = fluid("SRK", "CO2", 283.15, 45.5);
    VUflash general = new VUflash(liquid, 1.1 * liquid.getVolume(), liquid.getInternalEnergy());
    assertThrows(RuntimeException.class, general::run);
  }
}

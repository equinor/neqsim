package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Tests the flash at constant volume and entropy. All fluids are invented. */
class VSflashTest {
  private static final double TOLERANCE = 1.0e-6;

  /**
   * Make an equilibrated fluid.
   *
   * @param model SRK, PR or CPA
   * @param composition component names and mole fractions, as in {@code "propane:0.65 n-butane:0.35"}
   */
  private static SystemInterface fluid(String model, String composition, double temperature, double pressure) {
    SystemInterface fluid;
    if ("CPA".equals(model)) {
      fluid = new SystemSrkCPAstatoil(temperature, pressure);
    } else if ("PR".equals(model)) {
      fluid = new SystemPrEos(temperature, pressure);
    } else {
      fluid = new SystemSrkEos(temperature, pressure);
    }
    for (String part : composition.split(" ")) {
      String[] nameAndFraction = part.split(":");
      fluid.addComponent(nameAndFraction[0], Double.parseDouble(nameAndFraction[1]));
    }
    if ("CPA".equals(model)) {
      fluid.setMixingRule(10);
      fluid.setMultiPhaseCheck(true);
    } else {
      fluid.setMixingRule("classic");
    }
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    return fluid;
  }

  /** Check a returned state with properties that are calculated again. */
  private static void assertVolumeAndEntropy(SystemInterface fluid, double volume, double entropy, String label) {
    fluid.init(3);
    assertEquals(1.0, fluid.getVolume() / volume, TOLERANCE, label + ": volume");
    double scale = Math.max(Math.abs(entropy), fluid.getTotalNumberOfMoles() * ThermodynamicConstantsInterface.R);
    assertEquals(0.0, (fluid.getEntropy() - entropy) / scale, TOLERANCE, label + ": entropy");
  }

  /** The flash returned a wrong state without an error for 3 to 30 % of such cases before. */
  @ParameterizedTest
  @CsvSource({"CO2:1.0,225,320,8,110", "methane:1.0,115,300,2,90", "propane:1.0,240,370,1,40",
      "CO2:0.96 nitrogen:0.02 methane:0.01 hydrogen:0.01,225,320,8,110", "propane:0.65 n-butane:0.35,240,370,1,40",
      "methane:0.92 ethane:0.05 propane:0.02 nitrogen:0.01,115,300,2,90",
      "methane:0.7 ethane:0.08 propane:0.05 n-heptane:0.1 nC10:0.07,230,370,5,120"})
  void knownStatesAreFoundFromRandomStarts(String composition, double lowestTemperature, double highestTemperature,
      double lowestPressure, double highestPressure) {
    for (String model : new String[] {"SRK", "PR"}) {
      Random random = new Random(7);
      for (int trial = 0; trial < 20; trial++) {
        double temperature = lowestTemperature + random.nextDouble() * (highestTemperature - lowestTemperature);
        double pressure = lowestPressure + random.nextDouble() * (highestPressure - lowestPressure);
        SystemInterface wanted = fluid(model, composition, temperature, pressure);
        SystemInterface found = fluid(model, composition,
            lowestTemperature + random.nextDouble() * (highestTemperature - lowestTemperature),
            lowestPressure + random.nextDouble() * (highestPressure - lowestPressure));

        new ThermodynamicOperations(found).VSflash(wanted.getVolume(), wanted.getEntropy());

        String label = model + " " + composition + " trial " + trial;
        assertVolumeAndEntropy(found, wanted.getVolume(), wanted.getEntropy(), label);
        assertEquals(temperature, found.getTemperature(), 0.05, label + ": temperature");
        assertEquals(1.0, found.getPressure() / pressure, 2.0e-3, label + ": pressure");
      }
    }
  }

  @Test
  void gasOilAndWaterAreFound() {
    String composition = "methane:0.6 propane:0.1 nC10:0.15 water:0.15";
    SystemInterface wanted = fluid("CPA", composition, 310.0, 60.0);
    assertEquals(3, wanted.getNumberOfPhases());
    SystemInterface found = fluid("CPA", composition, 340.0, 25.0);
    new ThermodynamicOperations(found).VSflash(wanted.getVolume(), wanted.getEntropy());
    assertVolumeAndEntropy(found, wanted.getVolume(), wanted.getEntropy(), composition);
    assertEquals(310.0, found.getTemperature(), 0.01);
    assertEquals(60.0, found.getPressure(), 0.01);
    assertEquals(3, found.getNumberOfPhases());
  }

  /**
   * A full liquid expands at constant entropy. With 0.05 % growth the first gas bubble has just appeared. That is the
   * most difficult point, because the pressure hardly changes with the volume after it.
   */
  @ParameterizedTest
  @CsvSource({"propane:1.0,300.05,12", "propane:0.65 n-butane:0.35,300.05,8", "CO2:1.0,283.15,48"})
  void expandedLiquidStartsToBoil(String composition, double temperature, double pressure) {
    for (String model : new String[] {"SRK", "PR"}) {
      double previousPressure = pressure;
      for (double growth : new double[] {1.0001, 1.0005, 1.001, 1.01, 1.1, 2.0, 12.0}) {
        SystemInterface liquid = fluid(model, composition, temperature, pressure);
        double volume = liquid.getVolume() * growth;
        double entropy = liquid.getEntropy();
        new ThermodynamicOperations(liquid).VSflash(volume, entropy);
        String label = model + " " + composition + " x" + growth;
        assertVolumeAndEntropy(liquid, volume, entropy, label);
        assertTrue(liquid.getPressure() < previousPressure, label + ": pressure must fall");
        previousPressure = liquid.getPressure();
      }
    }
  }

  /** Volume and entropy with units give the same state, and the amount of fluid does not matter. */
  @Test
  void unitsAndAmountAreHandled() {
    SystemInterface fluid = fluid("SRK", "propane:650.0 n-butane:350.0", 320.0, 11.0);
    double volume = fluid.getVolume("m3");
    double entropy = fluid.getEntropy() / fluid.getTotalNumberOfMoles() / fluid.getMolarMass();
    fluid.setTemperature(300.0);
    fluid.setPressure(5.0);
    new ThermodynamicOperations(fluid).VSflash(volume, entropy, "m3", "J/kgK");
    assertEquals(320.0, fluid.getTemperature(), 1.0e-3);
    assertEquals(11.0, fluid.getPressure(), 1.0e-3);
  }

  /** An entropy that no fluid state has must give an error, and leave the fluid as it was. */
  @ParameterizedTest
  @CsvSource({"CO2:1.0", "propane:0.65 n-butane:0.35"})
  void impossibleSpecificationGivesAnError(String composition) {
    SystemInterface fluid = fluid("SRK", composition, 283.15, 60.0);
    double volume = fluid.getVolume();
    double entropy = fluid.getEntropy();
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    assertThrows(IllegalStateException.class, () -> operations.VSflash(volume, entropy - 1.0e6));
    assertEquals(283.15, fluid.getTemperature(), 1.0e-9);
    assertEquals(60.0, fluid.getPressure(), 1.0e-9);
    assertVolumeAndEntropy(fluid, volume, entropy, composition);
  }

  /** Pure CO2 that expands to below its triple point (5.2 bara) forms dry ice, which the fluid model does not have. */
  @Test
  void expansionBelowTheTriplePointGivesAnError() {
    SystemInterface liquid = fluid("SRK", "CO2:1.0", 283.15, 48.0);
    double volume = 40.0 * liquid.getVolume();
    double entropy = liquid.getEntropy();
    ThermodynamicOperations operations = new ThermodynamicOperations(liquid);
    assertThrows(IllegalStateException.class, () -> operations.VSflash(volume, entropy));
    assertEquals(283.15, liquid.getTemperature(), 1.0e-9);
  }

  @Test
  void invalidSpecificationIsRefused() {
    SystemInterface fluid = fluid("SRK", "CO2:1.0", 283.15, 60.0);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    double volume = fluid.getVolume();
    double entropy = fluid.getEntropy();
    for (double wrong : new double[] {-1.0, 0.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> operations.VSflash(wrong, entropy));
    }
    assertThrows(IllegalArgumentException.class, () -> operations.VSflash(volume, Double.NaN));
  }
}

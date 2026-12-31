package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Checks that a TV flash returns the wanted volume or an error, never a state with another volume. */
class TVflashVolumeTest {
  /** Largest relative volume error of an accepted state. */
  private static final double VOLUME_TOLERANCE = 1.0e-6;
  /** Fluids of the survey: name, mole fraction, name, mole fraction. Pure, nearly pure, LPG, LNG and wide mixtures. */
  private static final Object[][] SURVEY_FLUIDS = {{"propane", 1.0}, {"CO2", 1.0}, {"ammonia", 1.0}, {"n-butane", 1.0},
      {"methane", 1.0}, {"propane", 0.99, "n-butane", 0.01}, {"propane", 0.95, "ethane", 0.02, "n-butane", 0.03},
      {"propane", 0.6, "n-butane", 0.4}, {"methane", 0.92, "ethane", 0.05, "propane", 0.02, "nitrogen", 0.01},
      {"CO2", 0.99, "methane", 0.01}, {"CO2", 0.95, "methane", 0.02, "nitrogen", 0.03},
      {"methane", 0.85, "ethane", 0.07, "propane", 0.04, "n-butane", 0.02, "CO2", 0.02},
      {"methane", 0.7, "ethane", 0.08, "propane", 0.06, "n-butane", 0.04, "n-hexane", 0.05, "nC10", 0.07},
      {"methane", 0.4, "propane", 0.08, "n-hexane", 0.12, "nC10", 0.2, "nC20", 0.2}};

  /**
   * Adds the components and a mixing rule.
   *
   * @param system empty system
   * @param composition name and mole fraction in turn
   * @return the same system
   */
  private static SystemInterface fill(SystemInterface system, Object... composition) {
    for (int i = 0; i < composition.length; i += 2) {
      system.addComponent((String) composition[i], (Double) composition[i + 1]);
    }
    system.setMixingRule(system instanceof SystemSrkCPAstatoil ? 10 : 2);
    return system;
  }

  /**
   * Fills a vessel of 50 m3 and finds the pressure.
   *
   * @param system fluid at the wanted temperature
   * @param mass mass in kg
   * @return the same system after the flash
   */
  private static SystemInterface fillVessel(SystemInterface system, double mass) {
    system.setTotalFlowRate(mass, "kg/sec");
    ThermodynamicOperations operations = new ThermodynamicOperations(system);
    operations.TPflash();
    operations.TVflash(50.0, "m3");
    return system;
  }

  /**
   * Compares boiling pure fluids with the reference equations in CoolProp 7 (Lemmon for propane, Span-Wagner for CO2).
   *
   * @param component component name
   * @param temperature temperature in C
   * @param mass mass in kg in 50 m3
   * @param pressure reference vapour pressure in bara
   * @param gasFraction reference mole fraction of gas
   */
  @ParameterizedTest
  @CsvSource({"propane, 25, 15000, 9.521, 0.0280", "propane, 25, 5000, 9.521, 0.1715",
      "propane, 25, 1500, 9.521, 0.6736", "CO2, 10, 15000, 45.02, 0.3482"})
  void boilingPureFluidFillsTheVessel(String component, double temperature, double mass, double pressure,
      double gasFraction) {
    SystemInterface fluid = fillVessel(fill(new SystemSrkEos(temperature + 273.15, 10.0), component, 1.0), mass);
    assertEquals(50.0, fluid.getVolume("m3"), 50.0 * VOLUME_TOLERANCE);
    assertEquals(2, fluid.getNumberOfPhases());
    assertEquals(gasFraction, fluid.getPhaseFraction("gas", "mole"), 0.03);
    assertEquals(pressure, fluid.getPressure(), 0.02 * pressure);
    assertEquals(1.0, fluid.getBeta(0) + fluid.getBeta(1), 1.0e-12);
    assertEquals(fluid.getPhase(0).getFugacity(0), fluid.getPhase(1).getFugacity(0), 1.0e-8 * pressure);
  }

  /** The vapour pressure does not depend on how full the vessel is, and the gas amount follows the lever rule. */
  @Test
  void pressureIsConstantWhileThePureFluidBoils() {
    double previousGasFraction = 1.0;
    double pressure = fillVessel(fill(new SystemSrkEos(298.15, 10.0), "propane", 1.0), 1100.0).getPressure();
    for (double mass = 1200.0; mass < 20000.0; mass *= 1.3) {
      SystemInterface fluid = fillVessel(fill(new SystemSrkEos(298.15, 10.0), "propane", 1.0), mass);
      assertEquals(pressure, fluid.getPressure(), 1.0e-9 * pressure);
      assertTrue(fluid.getPhaseFraction("gas", "mole") < previousGasFraction);
      previousGasFraction = fluid.getPhaseFraction("gas", "mole");
    }
  }

  /** Every state in the survey has the wanted volume, or the flash stops with an error at the pressure limit. */
  @Test
  void surveyNeverReturnsAWrongVolume() {
    int errors = 0;
    for (Object[] composition : SURVEY_FLUIDS) {
      boolean cryogenic = "methane".equals(composition[0]) && ((Double) composition[1]) > 0.9;
      double[] temperatures = cryogenic ? new double[] {-150.0, -120.0, 20.0} : new double[] {-20.0, 10.0, 60.0};
      for (double temperature : temperatures) {
        for (double density : new double[] {5.0, 20.0, 60.0, 120.0, 200.0, 320.0, 480.0}) {
          SystemInterface fluid = fill(new SystemSrkEos(temperature + 273.15, 10.0), composition);
          try {
            fillVessel(fluid, 50.0 * density);
            assertEquals(50.0, fluid.getVolume("m3"), 50.0 * VOLUME_TOLERANCE,
                composition[0] + " " + temperature + " C, " + density + " kg/m3");
          } catch (IllegalStateException ex) {
            assertTrue(ex.getMessage().contains("pressure limit of 5000.0 bara"), ex.getMessage());
            errors++;
          }
        }
      }
    }
    // Only pure methane with 480 kg/m3 at 20 C needs more than 5000 bara.
    assertEquals(1, errors);
  }

  /** Other models and water boil at the right volume too. The liquid keeps the name that other flashes give it. */
  @Test
  void otherModelsFindTheBoilingState() {
    SystemInterface water = fillVessel(fill(new SystemSrkCPAstatoil(423.15, 10.0), "water", 1.0), 5000.0);
    assertEquals(50.0, water.getVolume("m3"), 50.0 * VOLUME_TOLERANCE);
    assertTrue(water.hasPhaseType("gas") && water.hasPhaseType("aqueous"));
    assertEquals(4.76, water.getPressure(), 0.1);
    for (SystemInterface propane : new SystemInterface[] {new SystemPrEos(298.15, 10.0),
        new SystemGERG2008Eos(298.15, 10.0)}) {
      fillVessel(fill(propane, "propane", 1.0), 5000.0);
      assertEquals(50.0, propane.getVolume("m3"), 50.0 * VOLUME_TOLERANCE);
      assertEquals(0.171, propane.getPhaseFraction("gas", "mole"), 0.03);
    }
  }

  /** A component with zero amount does not make a pure fluid a mixture. */
  @Test
  void zeroAmountComponentsAreIgnored() {
    SystemInterface pure = fillVessel(fill(new SystemSrkEos(298.15, 10.0), "propane", 1.0), 5000.0);
    SystemInterface listed = fillVessel(fill(new SystemSrkEos(298.15, 10.0), "methane", 0.0, "propane", 1.0), 5000.0);
    assertEquals(pure.getPressure(), listed.getPressure(), 1.0e-6);
    assertEquals(pure.getPhaseFraction("gas", "mole"), listed.getPhaseFraction("gas", "mole"), 1.0e-8);
  }

  /**
   * Close to and above the critical temperature the volume is still right.
   *
   * @param reducedTemperature temperature divided by the critical temperature
   */
  @ParameterizedTest
  @ValueSource(doubles = {0.98, 0.9999, 1.0001, 1.02})
  void pureFluidNearTheCriticalTemperature(double reducedTemperature) {
    SystemInterface fluid = fill(new SystemSrkEos(369.8 * reducedTemperature, 10.0), "propane", 1.0);
    for (double mass : new double[] {5000.0, 10000.0, 15000.0}) {
      fillVessel(fluid, mass);
      assertEquals(50.0, fluid.getVolume("m3"), 50.0 * VOLUME_TOLERANCE);
    }
  }

  /** Impossible and invalid volumes give an error. */
  @Test
  void impossibleVolumesAreErrors() {
    SystemInterface fluid = fill(new SystemSrkEos(298.15, 10.0), "propane", 1.0);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    assertThrows(IllegalStateException.class, () -> operations.TVflash(1.0e-9, "m3"));
    assertThrows(IllegalArgumentException.class, () -> operations.TVflash(-1.0));
    assertThrows(IllegalArgumentException.class, () -> operations.TVflash(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> operations.TVflashCorrectedVolume(0.0, "m3"));
    assertThrows(IllegalArgumentException.class, () -> operations.TVflashCorrectedVolume(1.0, "gallon"));
    assertThrows(IllegalStateException.class, () -> operations.TVflashCorrectedVolume(1.0e-9, "m3"));
  }

  /**
   * The volume from a reported density gives the pressure of the first flash back.
   *
   * @param model SRK, PR or CPA
   * @param first first component
   * @param firstFraction mole fraction of the first component
   * @param second second component
   */
  @ParameterizedTest
  @CsvSource({"SRK, propane, 1.0, ethane", "PR, propane, 1.0, ethane", "SRK, CO2, 1.0, ethane",
      "CPA, water, 1.0, methane", "SRK, water, 1.0, methane", "SRK, n-pentane, 0.5, n-heptane",
      "PR, n-pentane, 0.5, n-heptane", "SRK, methane, 0.8, n-heptane"})
  void correctedVolumeGivesThePressureBack(String model, String first, double firstFraction, String second) {
    for (double pressure : new double[] {50.0, 100.0}) {
      SystemInterface fluid = "PR".equals(model) ? new SystemPrEos(298.15, pressure)
          : "CPA".equals(model) ? new SystemSrkCPAstatoil(298.15, pressure) : new SystemSrkEos(298.15, pressure);
      fill(fluid, firstFraction < 1.0 ? new Object[] {first, firstFraction, second, 1.0 - firstFraction}
          : new Object[] {first, 1.0});
      ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
      operations.TPflash();
      fluid.initProperties();
      double density = fluid.getDensity("kg/m3");
      double molarVolume = fluid.getMolarMass() / density;
      fluid.setPressure(20.0);
      operations.TVflashCorrectedVolume(molarVolume, "m3/mol");
      fluid.initProperties();
      assertEquals(pressure, fluid.getPressure(), 1.0e-3);
      assertEquals(density, fluid.getDensity("kg/m3"), 1.0e-5);
    }
  }

  /** The two methods use different volumes. For liquid propane the difference is more than 80 bar. */
  @Test
  void theTwoVolumesDifferForALiquid() {
    SystemInterface fluid = fill(new SystemSrkEos(298.15, 50.0), "propane", 1.0);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.TPflash();
    fluid.initProperties();
    double molarVolume = fluid.getMolarMass() / fluid.getDensity("kg/m3");
    operations.TVflash(molarVolume, "m3/mol");
    assertEquals(135.7, fluid.getPressure(), 0.5);
    assertFalse(fluid.hasPhaseType("gas"));
  }

  /** The example in docs/thermo/flash_calculations_guide.md gives the numbers in its comments. */
  @Test
  void documentationExample() {
    SystemInterface propane = new SystemSrkEos(298.15, 10.0);
    propane.addComponent("propane", 1.0);
    propane.setMixingRule("classic");
    propane.setTotalFlowRate(5000.0, "kg/sec");

    ThermodynamicOperations propaneOps = new ThermodynamicOperations(propane);
    propaneOps.TPflash();
    propaneOps.TVflash(50.0, "m3");
    assertEquals(9.62, propane.getPressure("bara"), 0.005);
    assertEquals(0.168, propane.getPhaseFraction("gas", "mole"), 0.0005);

    propaneOps.TVflashCorrectedVolume(5000.0 / 496.5, "m3");
    assertEquals(50.0, propane.getPressure("bara"), 0.1);
  }
}

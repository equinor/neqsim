package neqsim.process.equipment.diffpressure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.diffpressure.DifferentialPressureFlowCalculator.FlowCalculationResult;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.measurementdevice.DifferentialPressureFlowMeter;
import neqsim.process.measurementdevice.NozzleFlowMeter;
import neqsim.process.measurementdevice.OrificeFlowMeter;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link DifferentialPressureFlowCalculator}.
 */
class DifferentialPressureFlowCalculatorTest {
  private static SystemInterface createNitrogenSystem() {
    SystemInterface system = new SystemSrkEos(273.15 + 15.0, 1.0125);
    system.addComponent("nitrogen", 1.0);
    system.createDatabase(true);
    system.setMixingRule(2);
    system.init(0);
    system.init(1);
    system.initPhysicalProperties();
    return system;
  }

  @Test
  void testSimplifiedFlowUsesCv() {
    double[] pressureBarg = {5.0};
    double[] temperatureC = {25.0};
    double[] differentialPressureMbar = {50.0};
    double[] flowData = {2.5};
    List<String> components = Arrays.asList("nitrogen");
    double[] fractions = {1.0};

    FlowCalculationResult result = DifferentialPressureFlowCalculator.calculate(pressureBarg, temperatureC,
        differentialPressureMbar, "Simplified", flowData, components, fractions, true);

    double[] massFlow = result.getMassFlowKgPerHour();

    SystemInterface base = createNitrogenSystem();
    SystemInterface actual = (SystemInterface) base.clone();
    actual.setTemperature(temperatureC[0] + 273.15);
    actual.setPressure(pressureBarg[0] + 1.0125, "bara");
    actual.init(0);
    actual.init(1);
    actual.initPhysicalProperties();
    double density = actual.getDensity("kg/m3");

    double expectedMassFlow = flowData[0] * Math.sqrt(Math.max(differentialPressureMbar[0] * 100.0 * density, 0.0));
    assertEquals(expectedMassFlow, massFlow[0], expectedMassFlow * 1e-8);
  }

  @Test
  void testStreamFlowRateMatchesCalculatorResult() {
    double[] pressureBarg = {8.0};
    double[] temperatureC = {18.0};
    double[] differentialPressureMbar = {120.0};
    double[] flowData = {300.0, 200.0, 0.9};

    List<String> components = Arrays.asList("nitrogen");
    double[] fractions = {1.0};

    FlowCalculationResult result = DifferentialPressureFlowCalculator.calculate(pressureBarg, temperatureC,
        differentialPressureMbar, "Venturi", flowData, components, fractions, true);

    double massFlowKgPerHour = result.getMassFlowKgPerHour()[0];

    SystemInterface base = createNitrogenSystem();
    SystemInterface streamFluid = (SystemInterface) base.clone();
    streamFluid.setTemperature(temperatureC[0] + 273.15);
    streamFluid.setPressure(pressureBarg[0] + 1.0125, "bara");
    streamFluid.init(0);
    streamFluid.init(1);
    streamFluid.initPhysicalProperties();

    StreamInterface stream = new Stream("venturi stream", streamFluid);
    stream.setFlowRate(massFlowKgPerHour, "kg/hr");

    assertEquals(massFlowKgPerHour, stream.getFluid().getFlowRate("kg/hr"), Math.max(massFlowKgPerHour * 1e-10, 1e-10));
    stream.runTPflash();
    assertEquals(massFlowKgPerHour, stream.getFluid().getFlowRate("kg/hr"), Math.max(massFlowKgPerHour * 1e-10, 1e-10));
  }

  @Test
  void testSimplifiedRequiresPositiveCv() {
    double[] pressureBarg = {5.0};
    double[] temperatureC = {25.0};
    double[] differentialPressureMbar = {50.0};
    double[] flowData = {0.0};

    assertThrows(IllegalArgumentException.class, () -> DifferentialPressureFlowCalculator.calculate(pressureBarg,
        temperatureC, differentialPressureMbar, "Simplified", flowData, null, null, true));
  }

  /**
   * Calculates methane at 25 &deg;C.
   *
   * @param type device type
   * @param pipeDiameterMm pipe diameter in mm
   * @param secondValue bore diameter in mm, or sensor size for the Annubar
   * @param pressureBara upstream pressure in bara
   * @param dpMbar differential pressures in mbar
   * @return calculation result
   */
  private static FlowCalculationResult methane(String type, double pipeDiameterMm, double secondValue,
      double pressureBara, double... dpMbar) {
    double[] pressureBarg = new double[dpMbar.length];
    double[] temperatureC = new double[dpMbar.length];
    Arrays.fill(pressureBarg, pressureBara - 1.0125);
    Arrays.fill(temperatureC, 25.0);
    return DifferentialPressureFlowCalculator.calculate(pressureBarg, temperatureC, dpMbar, type,
        new double[] {pipeDiameterMm, secondValue}, Arrays.asList("methane"), new double[] {1.0}, true);
  }

  /**
   * Compares with ISO 5167-2 and -3 values calculated outside NeqSim, with the density and viscosity of NeqSim. The
   * lowest Reynolds numbers are 25,000 and 39,000, where a wrong constant in the Reynolds-number terms shows most.
   *
   * @param type device type
   * @param pipeDiameterMm pipe diameter in mm
   * @param boreMm bore diameter in mm
   * @param pressureBara upstream pressure in bara
   * @param dpMbar differential pressure in mbar
   * @param expectedKgPerHour independent result in kg/h
   */
  @ParameterizedTest
  @CsvSource({"Orifice,200,120,51.0125,250,35389.8", "Nozzle,200,120,51.0125,250,56081.0", "Orifice,200,80,5,50,1985.7",
      "Nozzle,200,80,5,50,3238.6", "Orifice,200,80,5,5,631.4", "Nozzle,200,80,5,5,1026.8", "Orifice,80,40,3,5,126.1",
      "Nozzle,80,40,3,5,199.3"})
  void orificeAndNozzleAgreeWithIso5167(String type, double pipeDiameterMm, double boreMm, double pressureBara,
      double dpMbar, double expectedKgPerHour) {
    FlowCalculationResult result = methane(type, pipeDiameterMm, boreMm, pressureBara, dpMbar);

    assertEquals(expectedKgPerHour, result.getMassFlowKgPerHour()[0], 0.001 * expectedKgPerHour);
    assertTrue(result.isValidityChecked());
    assertTrue(result.getValidityViolations().get(0).isEmpty(), result.getValidityViolations().toString());
  }

  /**
   * Requires the same flow as the meter classes for the same fluid properties, also for a pipe below 71.12 mm, where
   * ISO 5167-2 adds a term with the pipe diameter.
   *
   * @param pipeDiameterMm pipe diameter in mm
   * @param boreMm bore diameter in mm
   */
  @ParameterizedTest
  @CsvSource({"200,80", "80,40", "60,24"})
  void orificeAndNozzleAgreeWithTheMeterClasses(double pipeDiameterMm, double boreMm) {
    SystemInterface gas = new SystemSrkEos(298.15, 5.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule(2);
    gas.init(0);
    gas.init(1);
    gas.initPhysicalProperties();
    double density = gas.getDensity("kg/m3");
    double viscosity = gas.getViscosity("kg/msec");
    gas.setPressure(1.0125);
    gas.init(0);
    gas.init(1);
    double isentropicExponent = gas.getGamma();
    SystemInterface feedGas = new SystemSrkEos(298.15, 5.0);
    feedGas.addComponent("methane", 1.0);
    feedGas.setMixingRule(2);
    Stream stream = new Stream("feed", feedGas);
    stream.setFlowRate(1000.0, "kg/hr");
    stream.run();
    OrificeFlowMeter orifice = new OrificeFlowMeter(stream);
    orifice.setTappingArrangement(OrificeFlowMeter.TappingArrangement.D_AND_D_HALF);
    DifferentialPressureFlowMeter[] meters = {orifice, new NozzleFlowMeter(stream)};
    String[] types = {"Orifice", "Nozzle"};

    for (int i = 0; i < meters.length; i++) {
      meters[i].setGeometry(pipeDiameterMm, boreMm, "mm");
      meters[i].setDifferentialPressure(50.0, "mbar");
      meters[i].setGasDensity(density, "kg/m3");
      meters[i].setDynamicViscosity(viscosity, "kg/msec");
      meters[i].setIsentropicExponent(isentropicExponent);
      double expected = meters[i].getMeasuredValue("kg/hr");
      assertEquals(expected, methane(types[i], pipeDiameterMm, boreMm, 5.0, 50.0).getMassFlowKgPerHour()[0],
          1e-6 * expected, types[i]);
    }
  }

  /**
   * Finds the flow coefficient from the calculated flow and compares with the worked examples of the Rosemount 485
   * Annubar Flow Handbook (pages 2-12, 2-14 and 2-18). Size 1 has no example there; its value is calculated by hand
   * from Table 2-6.
   *
   * @param pipeDiameterMm pipe diameter in mm
   * @param sensorSize sensor size
   * @param expectedCoefficient flow coefficient K
   */
  @ParameterizedTest
  @CsvSource({"500,2,0.6065", "300,2,0.5856", "609.6,3,0.5845", "200,1,0.5920"})
  void annubarAgreesWithTheHandbook(double pipeDiameterMm, double sensorSize, double expectedCoefficient) {
    assertEquals(expectedCoefficient, annubarCoefficient(pipeDiameterMm, sensorSize), 2e-4);
  }

  /**
   * Calculates K = W / (0.12645 D^2 sqrt(rho dp)) at a differential pressure so low that the gas does not expand.
   *
   * @param pipeDiameterMm pipe diameter in mm
   * @param sensorSize sensor size
   * @return flow coefficient K
   */
  private static double annubarCoefficient(double pipeDiameterMm, double sensorSize) {
    FlowCalculationResult result = methane("Annubar", pipeDiameterMm, sensorSize, 50.0, 1.0);
    double massFlow = result.getMassFlowKgPerHour()[0];
    double density = massFlow / result.getVolumetricFlowM3PerHour()[0];
    return massFlow / (0.12645 * pipeDiameterMm * pipeDiameterMm * Math.sqrt(density * 0.1));
  }

  /** The probe blocks more of a small pipe, so the flow coefficient must fall. */
  @Test
  void annubarCoefficientFallsInSmallerPipes() {
    for (double size = 1.0; size <= 3.0; size++) {
      assertTrue(annubarCoefficient(200.0, size) < annubarCoefficient(500.0, size));
      assertTrue(annubarCoefficient(500.0, size) < annubarCoefficient(1000.0, size));
    }
  }

  /** Each point has its own messages, and points inside the limits have none. */
  @Test
  void reportsPointsOutsideTheLimitsOfUse() {
    FlowCalculationResult orifice = methane("Orifice", 200.0, 80.0, 5.0, 50.0, 0.001, 2000.0, 0.0, -5.0);

    List<List<String>> violations = orifice.getValidityViolations();
    assertEquals(5, violations.size());
    assertTrue(violations.get(0).isEmpty());
    assertTrue(violations.get(1).toString().contains("Re,D"), violations.toString());
    assertTrue(violations.get(2).toString().contains("p2 / p1"), violations.toString());
    assertTrue(violations.get(3).isEmpty());
    assertTrue(violations.get(4).toString().contains("negative"), violations.toString());
    assertEquals(0.0, orifice.getMassFlowKgPerHour()[3]);
    assertEquals(0.0, orifice.getMassFlowKgPerHour()[4]);
    assertThrows(UnsupportedOperationException.class, () -> violations.get(0).add("x"));

    assertTrue(methane("Nozzle", 200.0, 20.0, 5.0, 50.0).getValidityViolations().toString().contains("beta"));
    assertTrue(methane("Annubar", 200.0, 1.0, 5.0, 0.001).getValidityViolations().toString().contains("rod Reynolds"));
    assertFalse(methane("Venturi", 200.0, 80.0, 5.0, 50.0).isValidityChecked());
  }

  /** A differential pressure above the upstream pressure has no solution and must not give a number. */
  @Test
  void impossibleDifferentialPressureGivesNaNAndMessage() {
    for (String type : new String[] {"Orifice", "Nozzle"}) {
      FlowCalculationResult result = methane(type, 200.0, 80.0, 5.0, 6000.0);
      assertTrue(Double.isNaN(result.getMassFlowKgPerHour()[0]));
      assertTrue(result.getValidityViolations().get(0).toString().contains("no flow found"));
    }
  }

  /**
   * Refuses a bore that is not smaller than the pipe.
   *
   * @param type device type
   */
  @ParameterizedTest
  @ValueSource(strings = {"Venturi", "Orifice", "Nozzle", "V-Cone", "DallTube", "Perrys-Orifice"})
  void refusesImpossibleGeometry(String type) {
    assertThrows(IllegalArgumentException.class, () -> methane(type, 200.0, 200.0, 5.0, 50.0));
    assertThrows(IllegalArgumentException.class, () -> methane(type, Double.NaN, 100.0, 5.0, 50.0));
    assertThrows(IllegalArgumentException.class, () -> methane(type, 200.0, 0.0, 5.0, 50.0));
  }

  /** Refuses an unknown sensor size, a pipe that the probe fills, and missing geometry. */
  @Test
  void refusesImpossibleAnnubar() {
    assertThrows(IllegalArgumentException.class, () -> methane("Annubar", 200.0, 4.0, 5.0, 50.0));
    assertThrows(IllegalArgumentException.class, () -> methane("Annubar", 80.0, 3.0, 5.0, 50.0));
    assertThrows(IllegalArgumentException.class, () -> DifferentialPressureFlowCalculator.calculate(new double[] {5.0},
        new double[] {25.0}, new double[] {50.0}, "Orifice", new double[] {200.0}));
  }
}

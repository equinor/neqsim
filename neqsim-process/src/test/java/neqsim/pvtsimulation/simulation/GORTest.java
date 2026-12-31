package neqsim.pvtsimulation.simulation;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import neqsim.pvtsimulation.util.PVTReportGenerator;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Tests of the solution gas-oil ratio and oil volume factor in {@link GOR}. */
class GORTest {
  private static final double RESERVOIR_TEMPERATURE = 363.15;
  private static final double STANDARD_TEMPERATURE = 288.15;

  /** Invented oil with a bubble point between 100 and 150 bara at 90 °C. */
  private static SystemInterface oil() {
    SystemInterface fluid = new SystemSrkEos(RESERVOIR_TEMPERATURE, 200.0);
    fluid.addComponent("nitrogen", 0.4);
    fluid.addComponent("CO2", 1.2);
    fluid.addComponent("methane", 32.0);
    fluid.addComponent("ethane", 6.5);
    fluid.addComponent("propane", 6.0);
    fluid.addComponent("n-butane", 4.6);
    fluid.addComponent("n-pentane", 3.7);
    fluid.addComponent("n-hexane", 3.1);
    fluid.addTBPfraction("C7", 13.7, 0.107, 0.763);
    fluid.addPlusFraction("C10", 28.8, 0.278, 0.872);
    fluid.setMixingRule("classic");
    return fluid;
  }

  private static GOR run(SystemInterface fluid, double temperatureK, double... pressures) {
    double[] temperatures = new double[pressures.length];
    Arrays.fill(temperatures, temperatureK);
    GOR simulation = new GOR(fluid);
    simulation.setTemperaturesAndPressures(temperatures, pressures);
    simulation.runCalc();
    return simulation;
  }

  private static SystemInterface flashed(SystemInterface fluid, double temperatureK, double pressureBara) {
    fluid.setTemperature(temperatureK);
    fluid.setPressure(pressureBara);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  /** Above the bubble point the oil is the whole fluid, so one stock-tank flash of the fluid gives the answer. */
  @Test
  void gorIsConstantAboveTheBubblePointAndEqualToASingleStageFlash() {
    GOR simulation = run(oil(), RESERVOIR_TEMPERATURE, 300.0, 200.0, 150.0);

    SystemInterface tank = flashed(oil(), STANDARD_TEMPERATURE, ThermodynamicConstantsInterface.referencePressure);
    double tankOilVolume = tank.getPhase("oil").getMass() / tank.getPhase("oil").getDensity("kg/m3");
    double idealMolarVolume = ThermodynamicConstantsInterface.R * STANDARD_TEMPERATURE
        / (ThermodynamicConstantsInterface.referencePressure * 1.0e5);
    double expectedGor = tank.getPhase("gas").getNumberOfMolesInPhase() * idealMolarVolume / tankOilVolume;
    double[] pressures = {300.0, 200.0, 150.0};
    for (int i = 0; i < pressures.length; i++) {
      SystemInterface reservoirOil = flashed(oil(), RESERVOIR_TEMPERATURE, pressures[i]);
      assertEquals(1, reservoirOil.getNumberOfPhases());
      double oilVolume = reservoirOil.getMass("kg") / reservoirOil.getDensity("kg/m3");
      assertEquals(expectedGor, simulation.getGOR()[i], 1e-6 * expectedGor);
      assertEquals(oilVolume / tankOilVolume, simulation.getBofactor()[i], 1e-6);
    }
    assertEquals(97.8, simulation.getGOR()[0], 0.5);
  }

  /** Below the bubble point the oil has less dissolved gas and a smaller volume factor at each lower pressure. */
  @Test
  void gorAndBoFallWithPressureBelowTheBubblePoint() {
    GOR simulation = run(oil(), RESERVOIR_TEMPERATURE, 150.0, 100.0, 50.0, 10.0);
    for (int i = 1; i < 4; i++) {
      assertTrue(simulation.getGOR()[i] < simulation.getGOR()[i - 1], Arrays.toString(simulation.getGOR()));
      assertTrue(simulation.getBofactor()[i] < simulation.getBofactor()[i - 1],
          Arrays.toString(simulation.getBofactor()));
    }
    assertTrue(simulation.getGOR()[3] > 0.0);
    assertTrue(simulation.getBofactor()[3] > 1.0);
  }

  /** The oil is reproduced by SeparatorTest, which has the same volume conventions. */
  @Test
  void agreesWithSeparatorTestForTheSameOil() {
    SystemInterface separatorOil = flashed(oil(), RESERVOIR_TEMPERATURE, 50.0).phaseToSystem("oil");
    SeparatorTest separator = new SeparatorTest(separatorOil);
    separator.setSeparatorConditions(new double[] {RESERVOIR_TEMPERATURE}, new double[] {60.0});
    separator.runCalc();

    GOR simulation = run(oil(), RESERVOIR_TEMPERATURE, 50.0);
    assertEquals(separator.getTotalGOR(), simulation.getGOR()[0], 1e-4 * separator.getTotalGOR());
  }

  /** The points do not depend on each other, and the fluid of the caller stays as it was. */
  @Test
  void pointsAreIndependentAndTheFluidIsNotChanged() {
    SystemInterface fluid = oil();
    GOR falling = run(fluid, RESERVOIR_TEMPERATURE, 200.0, 100.0, 10.0);
    GOR rising = run(fluid, RESERVOIR_TEMPERATURE, 10.0, 100.0, 200.0);
    for (int i = 0; i < 3; i++) {
      assertEquals(falling.getGOR()[i], rising.getGOR()[2 - i], 1e-5 * falling.getGOR()[i]);
      assertEquals(falling.getBofactor()[i], rising.getBofactor()[2 - i], 1e-6);
    }
    assertEquals(RESERVOIR_TEMPERATURE, fluid.getTemperature(), 0.0);
    assertEquals(200.0, fluid.getPressure(), 0.0);
  }

  /** Water that is produced with the oil is neither oil nor dissolved gas. */
  @Test
  void freeWaterDoesNotCountAsOil() {
    SystemInterface wetOil = oil();
    wetOil.addComponent("water", 50.0);
    wetOil.setMixingRule("classic");
    wetOil.setMultiPhaseCheck(true);
    GOR wet = run(wetOil, RESERVOIR_TEMPERATURE, 200.0, 50.0);
    GOR dry = run(oil(), RESERVOIR_TEMPERATURE, 200.0, 50.0);
    for (int i = 0; i < 2; i++) {
      assertEquals(dry.getGOR()[i], wet.getGOR()[i], 0.03 * dry.getGOR()[i]);
      assertEquals(dry.getBofactor()[i], wet.getBofactor()[i], 0.02 * dry.getBofactor()[i]);
    }
  }

  /** A dead oil has no gas to give off. Zero is then the right answer. */
  @Test
  void deadOilHasZeroGor() {
    SystemInterface deadOil = new SystemSrkEos(323.15, 50.0);
    deadOil.addComponent("nC10", 1.0);
    deadOil.setMixingRule("classic");
    GOR simulation = new GOR(deadOil);
    simulation.runCalc();
    assertArrayEquals(new double[] {50.0}, simulation.getPressures());
    assertEquals(0.0, simulation.getGOR()[0], 0.0);
    assertTrue(simulation.getBofactor()[0] > 1.0 && simulation.getBofactor()[0] < 1.1);
  }

  /** A gas has no oil to refer to. Zero would look like a dead oil. */
  @Test
  void dryGasGivesNaNAndADashInTheReport() {
    SystemInterface gas = new SystemSrkEos(323.15, 100.0);
    gas.addComponent("methane", 0.95);
    gas.addComponent("ethane", 0.05);
    gas.setMixingRule("classic");
    GOR simulation = run(gas, 323.15, 400.0, 100.0, 10.0);
    for (int i = 0; i < 3; i++) {
      assertTrue(Double.isNaN(simulation.getGOR()[i]));
      assertTrue(Double.isNaN(simulation.getBofactor()[i]));
    }
    PVTReportGenerator report = new PVTReportGenerator(gas).addGOR(simulation);
    assertTrue(report.generateMarkdownReport().contains("| 100.0 | - | - |"));
    assertTrue(report.generateGORCSV().contains("2,NaN,NaN"));
  }

  @Test
  void reportShowsThePressureOfEachPoint() {
    GOR simulation = run(oil(), RESERVOIR_TEMPERATURE, 300.0, 50.0);
    String report = new PVTReportGenerator(oil()).addGOR(simulation).generateMarkdownReport();
    assertTrue(report.contains("| 300.0 | 97."), report);
    assertTrue(report.contains("| 50.0 | 34."), report);
    assertFalse(report.contains("| 300.0 | 0.0 |"), report);
  }

  @Test
  void invalidPointsAreRefused() {
    GOR simulation = new GOR(oil());
    simulation.setTemperaturesAndPressures(new double[] {363.15}, new double[] {100.0, 50.0});
    assertThrows(IllegalArgumentException.class, simulation::runCalc);
    simulation.setTemperaturesAndPressures(null, new double[] {100.0});
    assertThrows(IllegalArgumentException.class, simulation::runCalc);
    for (double pressure : new double[] {0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      simulation.setTemperaturesAndPressures(new double[] {363.15}, new double[] {pressure});
      assertThrows(IllegalArgumentException.class, simulation::runCalc);
    }
  }
}

package neqsim.process.equipment.reservoir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests that {@link MultiCompartmentReservoir} takes the total compressibility from the compartment fluid and keeps the
 * pressures physical. The reference for gas is an independent p/z material balance.
 *
 * @author ESOL
 * @version 1.0
 */
public class MultiCompartmentReservoirCompressibilityTest {
  private static final double DAY = 86400.0;
  private static final double RESERVOIR_TEMPERATURE = 363.15;
  private static final double PORE_VOLUME = 1.0e7;
  private static final double STANDARD_TEMPERATURE = 288.15;
  private static final double STANDARD_PRESSURE = 1.01325;

  /**
   * Creates a hydrocarbon gas.
   *
   * @return gas with mixing rule set
   */
  private static SystemInterface createGas() {
    SystemInterface gas = new SystemSrkEos(RESERVOIR_TEMPERATURE, 250.0);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.06);
    gas.addComponent("propane", 0.04);
    gas.setMixingRule("classic");
    return gas;
  }

  /**
   * Creates an oil with a bubble point between 100 and 300 bara.
   *
   * @return oil with mixing rule set
   */
  private static SystemInterface createOil() {
    SystemInterface oil = new SystemSrkEos(RESERVOIR_TEMPERATURE, 400.0);
    oil.addComponent("methane", 0.45);
    oil.addComponent("propane", 0.10);
    oil.addComponent("nC10", 0.45);
    oil.setMixingRule("classic");
    return oil;
  }

  /**
   * Creates a reservoir with one gas compartment and a rigid rock, so that p/z is the exact solution.
   *
   * @param gasRate gas production (Sm3/day)
   * @return reservoir
   */
  private static MultiCompartmentReservoir createGasTank(double gasRate) {
    MultiCompartmentReservoir reservoir = new MultiCompartmentReservoir("Gas tank");
    reservoir.addCompartment("A", createGas(), PORE_VOLUME, 250.0);
    reservoir.setRockCompressibility("A", 0.0);
    reservoir.addProductionRate("P", "A", gasRate, "gas");
    return reservoir;
  }

  /**
   * Calculates p/z of the test gas at reservoir temperature.
   *
   * @param pressure pressure (bara)
   * @return p/z (bara)
   */
  private static double pressureOverZ(double pressure) {
    return pressureOverZ(RESERVOIR_TEMPERATURE, pressure);
  }

  /**
   * Calculates p/z of the test gas with its own flash.
   *
   * @param temperature temperature (K)
   * @param pressure pressure (bara)
   * @return p/z (bara)
   */
  private static double pressureOverZ(double temperature, double pressure) {
    SystemInterface gas = createGas();
    gas.setTemperature(temperature);
    gas.setPressure(pressure);
    new ThermodynamicOperations(gas).TPflash();
    return pressure / gas.getZ();
  }

  /**
   * Solves the p/z material balance of the gas tank by bisection.
   *
   * @param producedGas produced gas (Sm3)
   * @return pressure (bara)
   */
  private static double pressureFromMaterialBalance(double producedGas) {
    double compressibilityFactorAtStandard = STANDARD_PRESSURE / pressureOverZ(STANDARD_TEMPERATURE, STANDARD_PRESSURE);
    double standardVolumePerBar = PORE_VOLUME * STANDARD_TEMPERATURE * compressibilityFactorAtStandard
        / (STANDARD_PRESSURE * RESERVOIR_TEMPERATURE);
    double target = pressureOverZ(250.0) - producedGas / standardVolumePerBar;
    double low = 1.0;
    double high = 250.0;
    for (int i = 0; i < 50; i++) {
      double middle = 0.5 * (low + high);
      if (pressureOverZ(middle) > target) {
        high = middle;
      } else {
        low = middle;
      }
    }
    return 0.5 * (low + high);
  }

  /** A gas tank follows p/z from 250 bara down to a low pressure. */
  @Test
  void gasTankFollowsPressureOverZ() {
    double gasRate = 2.0e6;
    MultiCompartmentReservoir reservoir = createGasTank(gasRate);
    for (int day = 1; day <= 900; day++) {
      reservoir.runTimeStep(DAY);
      if (day == 5 || day == 30 || day == 180 || day == 365 || day == 900) {
        double expected = pressureFromMaterialBalance(gasRate * day);
        assertEquals(expected, reservoir.getCompartmentPressure("A", "bara"), 0.005 * expected, "day " + day);
      }
    }
    assertEquals(900.0, reservoir.getSimulationTime("days"), 1e-9);
  }

  /** One timestep of a year gives the same pressure as daily steps, and reports the mean voidage. */
  @Test
  void resultDoesNotDependOnTimestep() {
    MultiCompartmentReservoir daily = createGasTank(2.0e6);
    double producedReservoirVolume = 0.0;
    for (int day = 0; day < 365; day++) {
      daily.runTimeStep(DAY);
      producedReservoirVolume += daily.getVoidageRate("A", "rm3/day");
    }
    MultiCompartmentReservoir yearly = createGasTank(2.0e6);
    yearly.runTimeStep(365.0 * DAY);
    double expected = daily.getCompartmentPressure("A", "bara");
    assertEquals(expected, yearly.getCompartmentPressure("A", "bara"), 0.005 * expected);
    assertEquals(producedReservoirVolume / 365.0, yearly.getVoidageRate("A", "rm3/day"),
        0.005 * producedReservoirVolume / 365.0);
  }

  /** A rate that the tank cannot carry stops with a clear message and leaves the state from before the step. */
  @Test
  void tooHighRateStopsBeforeNegativePressure() {
    MultiCompartmentReservoir reservoir = createGasTank(2.0e7);
    reservoir.runTimeStep(30.0 * DAY);
    double pressure = reservoir.getCompartmentPressure("A", "bara");
    double voidage = reservoir.getVoidageRate("A", "rm3/day");
    IllegalStateException error = assertThrows(IllegalStateException.class, () -> reservoir.runTimeStep(365.0 * DAY));
    assertTrue(error.getMessage().contains("compartment A") && error.getMessage().contains("production rate"),
        error.getMessage());
    assertEquals(pressure, reservoir.getCompartmentPressure("A", "bara"), 0.0);
    assertEquals(voidage, reservoir.getVoidageRate("A", "rm3/day"), 0.0);
    assertEquals(30.0, reservoir.getSimulationTime("days"), 1e-9);
  }

  /** The compressibility comes from the fluid: about 1/p for gas, higher for an oil below its bubble point. */
  @Test
  void compressibilityFollowsFluid() {
    MultiCompartmentReservoir reservoir = new MultiCompartmentReservoir("Field");
    reservoir.addCompartment("gas 250", createGas(), PORE_VOLUME, 250.0);
    reservoir.addCompartment("gas 5", createGas(), PORE_VOLUME, 5.0);
    reservoir.addCompartment("oil 400", createOil(), PORE_VOLUME, 400.0);
    reservoir.addCompartment("oil 100", createOil(), PORE_VOLUME, 100.0);
    reservoir.addCompartment("no fluid", null, PORE_VOLUME, 100.0);
    assertEquals(0.00332 + 4.0e-5, reservoir.getTotalCompressibility("gas 250"), 2.0e-5);
    assertEquals(1.0 / 5.0, reservoir.getTotalCompressibility("gas 5"), 0.01 / 5.0);
    double oil = reservoir.getTotalCompressibility("oil 400");
    assertTrue(oil > 1.0e-4 && oil < 5.0e-4, "undersaturated oil: " + oil);
    assertTrue(reservoir.getTotalCompressibility("oil 100") > 5.0 * oil, "free gas makes oil more compressible");
    assertEquals(1.0e-4, reservoir.getTotalCompressibility("no fluid"), 0.0);
    assertTrue(Double.isNaN(reservoir.getTotalCompressibility("unknown")));
    assertEquals(250.0, reservoir.getCompartmentFluid("gas 5").getPressure(), 0.0);
  }

  /** A value from the user is held constant, and NaN goes back to the value from the fluid. */
  @Test
  void fixedCompressibilityIsKept() {
    MultiCompartmentReservoir reservoir = createGasTank(0.0);
    double fromFluid = reservoir.getTotalCompressibility("A");
    reservoir.setCompressibility("A", 0.002);
    reservoir.addProductionRate("P", "A", 10000.0);
    reservoir.runTimeStep(10.0 * DAY);
    // 1e4 rm3/day in 10 days from 1e7 rm3 at 0.002 1/bar
    assertEquals(245.0, reservoir.getCompartmentPressure("A", "bara"), 1e-9);
    assertEquals(0.002, reservoir.getTotalCompressibility("A"), 0.0);
    reservoir.reset();
    reservoir.setCompressibility("A", Double.NaN);
    assertEquals(fromFluid, reservoir.getTotalCompressibility("A"), 1e-12);
  }

  /** A leak between two closed gas compartments evens out the pressure without losing gas. */
  @Test
  void leakBetweenGasCompartmentsConservesGas() {
    MultiCompartmentReservoir reservoir = new MultiCompartmentReservoir("Field");
    reservoir.addCompartment("high", createGas(), PORE_VOLUME, 300.0);
    reservoir.addCompartment("low", createGas(), PORE_VOLUME, 100.0);
    reservoir.setRockCompressibility("high", 0.0);
    reservoir.setRockCompressibility("low", 0.0);
    reservoir.setTransmissibility("high", "low", 100.0);
    double gasAtStart = pressureOverZ(300.0) + pressureOverZ(100.0);
    reservoir.runTimeStep(DAY);
    assertTrue(reservoir.getInterZoneFlowRate("high", "low", "rm3/day") > 0.0);
    assertTrue(reservoir.getInterZoneFlowRate("low", "high", "rm3/day") < 0.0);
    for (int year = 0; year < 30; year++) {
      reservoir.runTimeStep(365.0 * DAY);
      double high = reservoir.getCompartmentPressure("high", "bara");
      double low = reservoir.getCompartmentPressure("low", "bara");
      assertTrue(high >= low, "the pressures must not cross");
      assertEquals(gasAtStart, pressureOverZ(high) + pressureOverZ(low), 0.005 * gasAtStart, "year " + year);
    }
    assertEquals(reservoir.getCompartmentPressure("high", "bara"), reservoir.getCompartmentPressure("low", "bara"),
        0.1);
  }

  /** A high transmissibility does not make the pressures oscillate, and an extreme one gives an error. */
  @Test
  void highTransmissibilityIsStable() {
    MultiCompartmentReservoir reservoir = new MultiCompartmentReservoir("Field");
    reservoir.addCompartment("A", null, PORE_VOLUME, 300.0);
    reservoir.addCompartment("B", null, PORE_VOLUME, 200.0);
    reservoir.setTransmissibility("A", "B", 5.0e4);
    reservoir.runTimeStep(DAY);
    assertEquals(250.0, reservoir.getCompartmentPressure("A", "bara"), 1e-6);
    assertEquals(250.0, reservoir.getCompartmentPressure("B", "bara"), 1e-6);

    reservoir.reset();
    reservoir.setTransmissibility("A", "B", 1.0e12);
    assertThrows(IllegalStateException.class, () -> reservoir.runTimeStep(DAY));
    assertEquals(300.0, reservoir.getCompartmentPressure("A", "bara"), 0.0);
    assertEquals(200.0, reservoir.getCompartmentPressure("B", "bara"), 0.0);
  }

  /** Values without physical meaning are rejected. A timestep of zero changes no pressure. */
  @Test
  void invalidInputIsRejected() {
    MultiCompartmentReservoir reservoir = createGasTank(2.0e6);
    for (double value : new double[] {0.0, -1.0e-4, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> reservoir.setCompressibility("A", value));
    }
    for (double value : new double[] {-1.0e-5, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> reservoir.setRockCompressibility("A", value));
      assertThrows(IllegalArgumentException.class, () -> reservoir.runTimeStep(value));
    }
    reservoir.runTimeStep(0.0);
    assertEquals(250.0, reservoir.getCompartmentPressure("A", "bara"), 0.0);
    assertTrue(reservoir.getVoidageRate("A", "rm3/day") > 0.0);
    reservoir.addProductionRate("bad", "A", Double.NaN);
    assertThrows(IllegalStateException.class, () -> reservoir.runTimeStep(DAY));
    assertEquals(250.0, reservoir.getCompartmentPressure("A", "bara"), 0.0);
  }

  /** Documentation example in docs/process/out_of_zone_injection.md. */
  @Test
  void documentationExample() {
    SystemInterface gas = createGas();
    MultiCompartmentReservoir reservoir = new MultiCompartmentReservoir("Gas field");
    reservoir.addCompartment("Main", gas, 1.0e7, 250.0); // compressibility follows the gas
    reservoir.addCompartment("Aquifer", null, 1.0e8, 250.0);
    reservoir.setCompressibility("Aquifer", 9.0e-5); // water 5e-5 plus rock 4e-5, held constant
    reservoir.setTransmissibility("Main", "Aquifer", 20.0);
    reservoir.addProductionRate("P-1", "Main", 2.0e6, "gas"); // Sm3/day
    reservoir.runTimeStep(365.0 * 86400.0);
    double pressure = reservoir.getCompartmentPressure("Main", "bara");
    double compressibility = reservoir.getTotalCompressibility("Main"); // 1/bar, about 1/p

    assertTrue(pressure > pressureFromMaterialBalance(2.0e6 * 365.0) && pressure < 250.0, "pressure " + pressure);
    assertEquals(1.0, compressibility * pressure, 0.15);
  }

  /**
   * A reservoir read from a stream has no fluid, so it keeps the last compressibility.
   *
   * @throws Exception if serialization fails
   */
  @Test
  void serializedReservoirKeepsLastCompressibility() throws Exception {
    MultiCompartmentReservoir reservoir = createGasTank(0.0);
    double expected = reservoir.getTotalCompressibility("A");
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
      out.writeObject(reservoir);
    }
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      MultiCompartmentReservoir restored = (MultiCompartmentReservoir) in.readObject();
      assertEquals(expected, restored.getTotalCompressibility("A"), 0.0);
      restored.addProductionRate("P", "A", 1000.0);
      restored.runTimeStep(DAY);
      assertEquals(250.0 - 1000.0 / (PORE_VOLUME * expected), restored.getCompartmentPressure("A", "bara"), 1e-9);
    }
  }
}

package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests of the pressure table of phase properties built from a NeqSim fluid.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class TabulatedSluggingFluidTest {
  /** Universal gas constant in J/(mol K). */
  private static final double GAS_CONSTANT = 8.314462618;
  /** Temperature of the two-phase table in K. */
  private static final double TWO_PHASE_TEMPERATURE_K = 298.15;
  /** Temperature of the three-phase table in K. */
  private static final double THREE_PHASE_TEMPERATURE_K = 303.15;

  private static TabulatedSluggingFluid twoPhaseTable;
  private static TabulatedSluggingFluid threePhaseTable;

  /**
   * Build the two tables shared by the tests.
   */
  @BeforeAll
  static void buildTables() {
    twoPhaseTable = TabulatedSluggingFluid.fromFluid(nitrogenDecane(), TWO_PHASE_TEMPERATURE_K, 1.0e5, 2.0e6, 40);
    threePhaseTable = TabulatedSluggingFluid.fromFluid(gasCondensateWater(), THREE_PHASE_TEMPERATURE_K, 1.0e6, 4.0e6,
        40);
  }

  /**
   * Nitrogen and n-decane, a gas and one liquid.
   *
   * @return the fluid
   */
  private static SystemInterface nitrogenDecane() {
    SystemInterface fluid = new SystemSrkEos(TWO_PHASE_TEMPERATURE_K, 5.0);
    fluid.addComponent("nitrogen", 0.4);
    fluid.addComponent("n-decane", 0.6);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Methane, ethane, n-heptane, n-decane and water, which form a gas, a hydrocarbon liquid and an aqueous phase.
   *
   * @return the fluid
   */
  private static SystemInterface gasCondensateWater() {
    SystemInterface fluid = new SystemSrkEos(THREE_PHASE_TEMPERATURE_K, 20.0);
    fluid.addComponent("methane", 0.60);
    fluid.addComponent("ethane", 0.05);
    fluid.addComponent("n-heptane", 0.10);
    fluid.addComponent("n-decane", 0.10);
    fluid.addComponent("water", 0.15);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Flash a copy of a fluid and return the density, viscosity and feed mass fraction of gas, oil and water.
   *
   * @param fluid fluid to copy
   * @param temperatureK temperature in K
   * @param pressurePa absolute pressure in Pa
   * @return array indexed by quantity (0 density in kg/m3, 1 viscosity in Pa s, 2 feed mass fraction) and phase (0 gas,
   * 1 oil, 2 water); zero for an absent phase
   */
  private static double[][] directFlash(SystemInterface fluid, double temperatureK, double pressurePa) {
    SystemInterface work = fluid.clone();
    work.setTemperature(temperatureK);
    work.setPressure(pressurePa / 1.0e5);
    work.init(0);
    new ThermodynamicOperations(work).TPflash();
    work.initProperties();
    double[][] result = new double[3][3];
    double total = 0.0;
    for (int index = 0; index < work.getNumberOfPhases(); index++) {
      PhaseInterface phase = work.getPhase(index);
      int slot = phase.getType() == PhaseType.GAS ? 0 : phase.getType() == PhaseType.AQUEOUS ? 2 : 1;
      double mass = phase.getBeta() * phase.getMolarMass();
      result[0][slot] = phase.getDensity("kg/m3");
      result[1][slot] = phase.getViscosity("kg/msec");
      result[2][slot] = mass;
      total += mass;
    }
    for (int slot = 0; slot < 3; slot++) {
      result[2][slot] /= total;
    }
    return result;
  }

  /**
   * Assert that a value is within a relative tolerance of a reference.
   *
   * @param expected reference value
   * @param actual value to check
   * @param relativeTolerance largest relative difference
   * @param what quantity name for the message
   */
  private static void assertRelative(double expected, double actual, double relativeTolerance, String what) {
    assertEquals(expected, actual, relativeTolerance * Math.abs(expected), what);
  }

  /**
   * The two-phase table reproduces a direct flash at pressures between the grid pressures.
   */
  @Test
  void twoPhaseTableMatchesDirectFlash() {
    assertTrue(twoPhaseTable.isGasPresent());
    assertTrue(twoPhaseTable.isOilPresent());
    assertFalse(twoPhaseTable.isWaterPresent());
    assertEquals(0.0, twoPhaseTable.getMaximumDensityAdjustment(), 1.0e-3);
    for (double pressure : new double[] {1.37e5, 3.3e5, 7.7e5, 1.2e6, 1.93e6}) {
      double[][] flash = directFlash(nitrogenDecane(), TWO_PHASE_TEMPERATURE_K, pressure);
      assertRelative(flash[0][0], twoPhaseTable.gasDensity(pressure), 0.01, "gas density at " + pressure);
      assertRelative(flash[0][1], twoPhaseTable.oilDensity(pressure), 0.01, "oil density at " + pressure);
      assertRelative(flash[1][0], twoPhaseTable.gasViscosity(pressure), 0.01, "gas viscosity at " + pressure);
      assertRelative(flash[1][1], twoPhaseTable.oilViscosity(pressure), 0.01, "oil viscosity at " + pressure);
      double[] fractions = twoPhaseTable.feedPhaseMassFractions(pressure);
      assertEquals(flash[2][0], fractions[0], 1.0e-4, "gas mass fraction at " + pressure);
      assertEquals(flash[2][1], fractions[1], 1.0e-4, "oil mass fraction at " + pressure);
      assertEquals(0.0, fractions[2], 0.0, "water mass fraction at " + pressure);
    }
  }

  /**
   * A three-phase table reproduces a direct flash at pressures between the grid pressures.
   *
   * <p>
   * The table spans 16 to 28 bar. Over that range the equilibrium oil loses 1.5 percent of its density to dissolved
   * gas, so the rising table density stays within 1 percent of the flash.
   * </p>
   */
  @Test
  void threePhaseTableMatchesDirectFlash() {
    TabulatedSluggingFluid table = TabulatedSluggingFluid.fromFluid(gasCondensateWater(), THREE_PHASE_TEMPERATURE_K,
        1.6e6, 2.8e6, 40);
    assertTrue(table.isGasPresent());
    assertTrue(table.isOilPresent());
    assertTrue(table.isWaterPresent());
    assertTrue(table.getMaximumDensityAdjustment() < 0.01, "density adjustment " + table.getMaximumDensityAdjustment());
    for (double pressure : new double[] {1.63e6, 1.91e6, 2.2e6, 2.47e6, 2.77e6}) {
      double[][] flash = directFlash(gasCondensateWater(), THREE_PHASE_TEMPERATURE_K, pressure);
      assertTrue(flash[0][0] > 0.0 && flash[0][1] > 0.0 && flash[0][2] > 0.0, "three phases at " + pressure);
      assertRelative(flash[0][0], table.gasDensity(pressure), 1.0e-3, "gas density at " + pressure);
      assertRelative(flash[0][1], table.oilDensity(pressure), 0.01, "oil density at " + pressure);
      assertRelative(flash[0][2], table.waterDensity(pressure), 1.0e-3, "water density at " + pressure);
      assertRelative(flash[1][0], table.gasViscosity(pressure), 1.0e-3, "gas viscosity at " + pressure);
      assertRelative(flash[1][1], table.oilViscosity(pressure), 1.0e-3, "oil viscosity at " + pressure);
      assertRelative(flash[1][2], table.waterViscosity(pressure), 1.0e-3, "water viscosity at " + pressure);
      double[] fractions = table.feedPhaseMassFractions(pressure);
      for (int phase = 0; phase < 3; phase++) {
        assertEquals(flash[2][phase], fractions[phase], 1.0e-4, "mass fraction " + phase + " at " + pressure);
      }
    }
  }

  /**
   * An oil that gets lighter with pressure is replaced by a rising curve half its density loss away, and the change is
   * reported.
   *
   * <p>
   * From 10 to 40 bar the equilibrium oil of this fluid loses about 4 percent of its density to dissolved gas. A model
   * without mass transfer needs a density that rises with pressure, so the table carries a curve that stays within half
   * of that loss of the flash. Every other property is unaffected.
   * </p>
   */
  @Test
  void oilThatSwellsWithPressureIsMadeToRise() {
    double adjustment = threePhaseTable.getMaximumDensityAdjustment();
    assertTrue(adjustment > 0.01 && adjustment < 0.025, "density adjustment " + adjustment);
    double lowFlash = directFlash(gasCondensateWater(), THREE_PHASE_TEMPERATURE_K, 1.0e6)[0][1];
    double highFlash = directFlash(gasCondensateWater(), THREE_PHASE_TEMPERATURE_K, 4.0e6)[0][1];
    assertTrue(highFlash < lowFlash, "the equilibrium oil is lighter at the higher pressure");
    assertEquals(0.5 * (lowFlash / highFlash - 1.0), adjustment, 2.0e-3, "half the density loss");
    for (double pressure : new double[] {1.31e6, 2.03e6, 2.77e6, 3.6e6}) {
      double[][] flash = directFlash(gasCondensateWater(), THREE_PHASE_TEMPERATURE_K, pressure);
      assertRelative(flash[0][1], threePhaseTable.oilDensity(pressure), 1.05 * adjustment,
          "oil density at " + pressure);
      assertRelative(flash[0][0], threePhaseTable.gasDensity(pressure), 1.0e-3, "gas density at " + pressure);
      assertRelative(flash[0][2], threePhaseTable.waterDensity(pressure), 1.0e-3, "water density at " + pressure);
      assertRelative(flash[1][1], threePhaseTable.oilViscosity(pressure), 1.0e-3, "oil viscosity at " + pressure);
    }
  }

  /**
   * Every density derivative equals the finite difference of the interpolant, inside and outside the table.
   */
  @Test
  void derivativesMatchFiniteDifferences() {
    for (TabulatedSluggingFluid table : new TabulatedSluggingFluid[] {twoPhaseTable, threePhaseTable}) {
      double[] grid = table.getTablePressuresPa();
      double[] pressures = new double[grid.length + 3];
      for (int k = 0; k < grid.length - 1; k++) {
        pressures[k] = Math.sqrt(grid[k] * grid[k + 1]);
      }
      pressures[grid.length - 1] = 0.3 * table.getMinimumPressurePa();
      pressures[grid.length] = 0.9 * table.getMinimumPressurePa();
      pressures[grid.length + 1] = 1.1 * table.getMaximumPressurePa();
      pressures[grid.length + 2] = 4.0 * table.getMaximumPressurePa();
      for (double pressure : pressures) {
        double step = 1.0e-4 * pressure;
        double gas = (table.gasDensity(pressure + step) - table.gasDensity(pressure - step)) / (2.0 * step);
        double oil = (table.oilDensity(pressure + step) - table.oilDensity(pressure - step)) / (2.0 * step);
        double water = (table.waterDensity(pressure + step) - table.waterDensity(pressure - step)) / (2.0 * step);
        assertRelative(gas, table.gasDensityPressureDerivative(pressure), 1.0e-6, "gas derivative at " + pressure);
        assertRelative(oil, table.oilDensityPressureDerivative(pressure), 1.0e-5, "oil derivative at " + pressure);
        assertRelative(water, table.waterDensityPressureDerivative(pressure), 1.0e-5,
            "water derivative at " + pressure);
      }
    }
  }

  /**
   * Densities rise strictly with pressure and every derivative is at least the documented floor, inside and outside the
   * table.
   */
  @Test
  void densitiesRiseWithPressure() {
    for (TabulatedSluggingFluid table : new TabulatedSluggingFluid[] {twoPhaseTable, threePhaseTable}) {
      double low = 0.05 * table.getMinimumPressurePa();
      double high = 20.0 * table.getMaximumPressurePa();
      double previousGas = 0.0;
      double previousOil = 0.0;
      double previousWater = 0.0;
      for (int k = 0; k <= 2000; k++) {
        double pressure = low * Math.pow(high / low, k / 2000.0);
        double gas = table.gasDensity(pressure);
        double oil = table.oilDensity(pressure);
        double water = table.waterDensity(pressure);
        assertTrue(gas > previousGas, "gas density at " + pressure);
        assertTrue(oil > previousOil, "oil density at " + pressure);
        assertTrue(water > previousWater, "water density at " + pressure);
        assertTrue(table.gasDensityPressureDerivative(pressure) > 0.0, "gas derivative at " + pressure);
        assertTrue(table.oilDensityPressureDerivative(pressure) >= oil / 5.0e9 * (1.0 - 1.0e-9),
            "oil derivative at " + pressure);
        assertTrue(table.waterDensityPressureDerivative(pressure) >= water / 5.0e9 * (1.0 - 1.0e-9),
            "water derivative at " + pressure);
        assertTrue(table.gasViscosity(pressure) > 0.0 && table.oilViscosity(pressure) > 0.0
            && table.waterViscosity(pressure) > 0.0, "viscosities at " + pressure);
        previousGas = gas;
        previousOil = oil;
        previousWater = water;
      }
    }
  }

  /**
   * The pressure found for a gas density gives that density back, inside and outside the table.
   */
  @Test
  void pressureAtGasDensityInvertsGasDensity() {
    for (TabulatedSluggingFluid table : new TabulatedSluggingFluid[] {twoPhaseTable, threePhaseTable}) {
      double low = 0.01 * table.getMinimumPressurePa();
      double high = 50.0 * table.getMaximumPressurePa();
      for (int k = 0; k <= 400; k++) {
        double pressure = low * Math.pow(high / low, k / 400.0);
        assertRelative(pressure, table.pressureAtGasDensity(table.gasDensity(pressure)), 1.0e-11,
            "round trip at " + pressure);
      }
      for (double pressure : table.getTablePressuresPa()) {
        assertRelative(pressure, table.pressureAtGasDensity(table.gasDensity(pressure)), 1.0e-11,
            "round trip at grid pressure " + pressure);
      }
      assertThrows(IllegalArgumentException.class, () -> table.pressureAtGasDensity(0.0));
      assertThrows(IllegalArgumentException.class, () -> table.pressureAtGasDensity(-1.0));
      assertThrows(IllegalArgumentException.class, () -> table.pressureAtGasDensity(Double.NaN));
      assertThrows(IllegalArgumentException.class, () -> table.pressureAtGasDensity(Double.POSITIVE_INFINITY));
    }
  }

  /**
   * The feed mass fractions are non-negative and sum to one at every pressure.
   */
  @Test
  void feedMassFractionsSumToOne() {
    for (TabulatedSluggingFluid table : new TabulatedSluggingFluid[] {twoPhaseTable, threePhaseTable}) {
      double low = 0.1 * table.getMinimumPressurePa();
      double high = 10.0 * table.getMaximumPressurePa();
      for (int k = 0; k <= 300; k++) {
        double pressure = low * Math.pow(high / low, k / 300.0);
        double[] fractions = table.feedPhaseMassFractions(pressure);
        assertEquals(3, fractions.length);
        assertTrue(fractions[0] >= 0.0 && fractions[1] >= 0.0 && fractions[2] >= 0.0, "fractions at " + pressure);
        assertEquals(1.0, fractions[0] + fractions[1] + fractions[2], 1.0e-12, "sum at " + pressure);
      }
    }
    double[] threePhase = threePhaseTable.feedPhaseMassFractions(2.0e6);
    assertTrue(threePhase[0] > 0.05 && threePhase[1] > 0.05 && threePhase[2] > 0.01);
  }

  /**
   * A phase that the fluid never forms gets the documented default properties.
   */
  @Test
  void absentPhasesGetDefaults() {
    double atmosphere = 101325.0;
    assertRelative(1000.0, twoPhaseTable.waterDensity(atmosphere), 1.0e-6, "default water density");
    assertEquals(1.0e-3, twoPhaseTable.waterViscosity(5.0e5), 0.0, "default water viscosity");

    SystemInterface gas = new SystemSrkEos(298.15, 10.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    TabulatedSluggingFluid gasOnly = TabulatedSluggingFluid.fromFluid(gas, 298.15, 0.9e5, 5.0e6, 30);
    assertTrue(gasOnly.isGasPresent());
    assertFalse(gasOnly.isOilPresent());
    assertFalse(gasOnly.isWaterPresent());
    assertRelative(800.0, gasOnly.oilDensity(atmosphere), 1.0e-6, "default oil density");
    assertRelative(1000.0, gasOnly.waterDensity(atmosphere), 1.0e-6, "default water density");
    assertEquals(1.0e-3, gasOnly.oilViscosity(1.0e6), 0.0, "default oil viscosity");
    assertEquals(1.0e-3, gasOnly.waterViscosity(1.0e6), 0.0, "default water viscosity");
    assertEquals(0.0, gasOnly.getMaximumDensityAdjustment(), 0.0, "defaults are not counted as adjustments");
    assertArrayEquals(new double[] {1.0, 0.0, 0.0}, gasOnly.feedPhaseMassFractions(1.0e6), 0.0);

    SystemInterface liquid = new SystemSrkEos(298.15, 10.0);
    liquid.addComponent("n-decane", 1.0);
    liquid.setMixingRule("classic");
    TabulatedSluggingFluid liquidOnly = TabulatedSluggingFluid.fromFluid(liquid, 298.15, 1.0e5, 5.0e6, 30);
    assertFalse(liquidOnly.isGasPresent());
    assertTrue(liquidOnly.isOilPresent());
    assertEquals(1.2e-5, liquidOnly.gasViscosity(1.0e6), 0.0, "default gas viscosity");
    for (double pressure : new double[] {0.3e5, 1.0e5, 1.2345e5, 7.7e5, 3.3e6, 5.0e6, 2.0e7}) {
      assertRelative(pressure * 0.020 / (GAS_CONSTANT * 298.15), liquidOnly.gasDensity(pressure), 1.0e-12,
          "ideal default gas at " + pressure);
      assertRelative(0.020 / (GAS_CONSTANT * 298.15), liquidOnly.gasDensityPressureDerivative(pressure), 1.0e-12,
          "ideal default gas derivative at " + pressure);
    }
    assertArrayEquals(new double[] {0.0, 1.0, 0.0}, liquidOnly.feedPhaseMassFractions(1.0e6), 0.0);
  }

  /**
   * A gas that dissolves completely at the upper table pressures is continued there with a rising density.
   */
  @Test
  void gasMissingAtHighPressureIsContinued() {
    SystemInterface fluid = new SystemSrkEos(298.15, 10.0);
    fluid.addComponent("methane", 0.05);
    fluid.addComponent("n-decane", 0.95);
    fluid.setMixingRule("classic");
    TabulatedSluggingFluid table = TabulatedSluggingFluid.fromFluid(fluid, 298.15, 1.0e5, 1.0e7, 40);
    assertTrue(table.isGasPresent());
    assertTrue(table.isOilPresent());
    assertTrue(table.feedPhaseMassFractions(1.2e5)[0] > 0.0, "gas at low pressure");
    assertEquals(0.0, table.feedPhaseMassFractions(1.0e7)[0], 0.0, "no gas at high pressure");
    double previous = 0.0;
    for (int k = 0; k <= 500; k++) {
      double pressure = 0.5e5 * Math.pow(400.0, k / 500.0);
      double density = table.gasDensity(pressure);
      assertTrue(density > previous, "gas density at " + pressure);
      assertTrue(table.gasDensityPressureDerivative(pressure) > 0.0, "gas derivative at " + pressure);
      assertTrue(table.oilDensityPressureDerivative(pressure) >= table.oilDensity(pressure) / 5.0e9 * (1.0 - 1.0e-9),
          "oil derivative at " + pressure);
      previous = density;
    }
  }

  /**
   * A table survives Java serialization unchanged and serializes to the same bytes every time.
   *
   * @throws IOException if serialization fails
   * @throws ClassNotFoundException if the class cannot be loaded again
   */
  @Test
  void serializationRoundTrip() throws IOException, ClassNotFoundException {
    byte[] first = serialize(threePhaseTable);
    byte[] second = serialize(threePhaseTable);
    assertArrayEquals(first, second, "serialized bytes are deterministic");
    TabulatedSluggingFluid copy;
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(first))) {
      copy = (TabulatedSluggingFluid) input.readObject();
    }
    assertArrayEquals(first, serialize(copy), "copy serializes to the same bytes");
    assertEquals(threePhaseTable.getTemperatureK(), copy.getTemperatureK(), 0.0);
    assertEquals(threePhaseTable.getMinimumPressurePa(), copy.getMinimumPressurePa(), 0.0);
    assertEquals(threePhaseTable.getMaximumPressurePa(), copy.getMaximumPressurePa(), 0.0);
    assertEquals(threePhaseTable.isWaterPresent(), copy.isWaterPresent());
    for (double pressure : new double[] {0.5e6, 1.0e6, 1.7e6, 3.9e6, 8.0e6}) {
      assertEquals(threePhaseTable.gasDensity(pressure), copy.gasDensity(pressure), 0.0);
      assertEquals(threePhaseTable.oilDensity(pressure), copy.oilDensity(pressure), 0.0);
      assertEquals(threePhaseTable.waterDensity(pressure), copy.waterDensity(pressure), 0.0);
      assertEquals(threePhaseTable.gasDensityPressureDerivative(pressure), copy.gasDensityPressureDerivative(pressure),
          0.0);
      assertEquals(threePhaseTable.oilViscosity(pressure), copy.oilViscosity(pressure), 0.0);
      assertArrayEquals(threePhaseTable.feedPhaseMassFractions(pressure), copy.feedPhaseMassFractions(pressure), 0.0);
    }
  }

  /**
   * Serialize an object to bytes.
   *
   * @param object object to serialize
   * @return the serialized bytes
   * @throws IOException if serialization fails
   */
  private static byte[] serialize(Object object) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(object);
    }
    return bytes.toByteArray();
  }

  /**
   * Building a table leaves the caller's fluid as it was.
   */
  @Test
  void callerFluidIsUnchanged() {
    SystemInterface fluid = gasCondensateWater();
    fluid.setTemperature(288.15);
    fluid.setPressure(17.0);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    double temperature = fluid.getTemperature();
    double pressure = fluid.getPressure();
    int phases = fluid.getNumberOfPhases();
    double moles = fluid.getTotalNumberOfMoles();
    double density = fluid.getDensity("kg/m3");
    double[] composition = fluid.getMolarComposition();
    double[] beta = new double[phases];
    for (int index = 0; index < phases; index++) {
      beta[index] = fluid.getPhase(index).getBeta();
    }

    TabulatedSluggingFluid table = TabulatedSluggingFluid.fromFluid(fluid, 320.0, 2.0e5, 6.0e6, 12);

    assertEquals(320.0, table.getTemperatureK(), 0.0);
    assertEquals(2.0e5, table.getMinimumPressurePa(), 0.0);
    assertEquals(6.0e6, table.getMaximumPressurePa(), 0.0);
    assertEquals(12, table.getNumberOfPoints());
    assertEquals(temperature, fluid.getTemperature(), 0.0);
    assertEquals(pressure, fluid.getPressure(), 0.0);
    assertEquals(phases, fluid.getNumberOfPhases());
    assertEquals(moles, fluid.getTotalNumberOfMoles(), 0.0);
    assertEquals(density, fluid.getDensity("kg/m3"), 0.0);
    assertArrayEquals(composition, fluid.getMolarComposition(), 0.0);
    for (int index = 0; index < phases; index++) {
      assertEquals(beta[index], fluid.getPhase(index).getBeta(), 0.0);
    }
  }

  /**
   * Invalid arguments are rejected.
   */
  @Test
  void invalidArgumentsAreRejected() {
    SystemInterface fluid = nitrogenDecane();
    assertThrows(IllegalArgumentException.class,
        () -> TabulatedSluggingFluid.fromFluid(null, 298.15, 1.0e5, 1.0e6, 10));
    assertThrows(IllegalArgumentException.class, () -> TabulatedSluggingFluid.fromFluid(fluid, 0.0, 1.0e5, 1.0e6, 10));
    assertThrows(IllegalArgumentException.class,
        () -> TabulatedSluggingFluid.fromFluid(fluid, Double.NaN, 1.0e5, 1.0e6, 10));
    assertThrows(IllegalArgumentException.class, () -> TabulatedSluggingFluid.fromFluid(fluid, 298.15, 0.0, 1.0e6, 10));
    assertThrows(IllegalArgumentException.class,
        () -> TabulatedSluggingFluid.fromFluid(fluid, 298.15, -1.0e5, 1.0e6, 10));
    assertThrows(IllegalArgumentException.class,
        () -> TabulatedSluggingFluid.fromFluid(fluid, 298.15, 1.0e6, 1.0e6, 10));
    assertThrows(IllegalArgumentException.class,
        () -> TabulatedSluggingFluid.fromFluid(fluid, 298.15, 2.0e6, 1.0e6, 10));
    assertThrows(IllegalArgumentException.class,
        () -> TabulatedSluggingFluid.fromFluid(fluid, 298.15, 1.0e5, Double.POSITIVE_INFINITY, 10));
    assertThrows(IllegalArgumentException.class,
        () -> TabulatedSluggingFluid.fromFluid(fluid, 298.15, 1.0e5, 2.0e9, 10));
    assertThrows(IllegalArgumentException.class,
        () -> TabulatedSluggingFluid.fromFluid(fluid, 298.15, 1.0e5, 1.0e6, 1));
  }
}

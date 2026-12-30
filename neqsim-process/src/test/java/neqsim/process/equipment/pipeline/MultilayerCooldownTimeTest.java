package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.pipeline.RadialThermalLayer.MaterialType;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * No-touch time of insulated pipes after a shutdown.
 *
 * <p>
 * The reference times come from a separate finite-volume solution of radial heat conduction (SciPy BDF, relative
 * tolerance 1e-9, 60 rings per layer). It has the same layers, films and start profile, but shares no code with NeqSim.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
class MultilayerCooldownTimeTest {
  /** Fluid temperature before the shutdown in K. */
  private static final double START = 273.15 + 60.0;

  /** Temperature that ends the no-touch time in K. */
  private static final double TARGET = 273.15 + 20.0;

  /** Heat capacity of the fluid in the calculator cases in J/(m K). */
  private static final double FLUID_CAPACITY = 14000.0;

  /** Solved gas feed at 60 °C and 100 bara. */
  private static Stream feed;

  /** Solve the feed gas once for all pipe cases. */
  @BeforeAll
  static void solveFeed() {
    SystemSrkEos gas = new SystemSrkEos(START, 100.0);
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.08);
    gas.addComponent("propane", 0.07);
    gas.setMixingRule("classic");
    feed = new Stream("feed", gas);
    feed.setFlowRate(100000.0, "kg/hr");
    feed.run();
  }

  /**
   * Create a calculator with 15 mm steel, PU foam and 40 mm concrete, 0.254 m inside diameter.
   *
   * @param foamThickness foam thickness in m
   * @return calculator at the start temperature, with ambient at 4 °C
   */
  private static MultilayerThermalCalculator calculator(double foamThickness) {
    MultilayerThermalCalculator calculator = new MultilayerThermalCalculator(0.127);
    calculator.createSubseaPipeConfig(0.254, 0.015, foamThickness, 0.040, MaterialType.PU_FOAM);
    calculator.setFluidTemperature(START);
    calculator.setAmbientTemperature(277.15);
    calculator.setInnerHTC(50.0);
    calculator.setOuterHTC(50.0);
    return calculator;
  }

  /**
   * Create a gas pipe with the layered wall model.
   *
   * @param foamThickness foam thickness in m
   * @return configured pipe
   */
  private static TwoFluidPipe pipe(double foamThickness) {
    TwoFluidPipe pipe = new TwoFluidPipe("line", feed);
    pipe.setLength(20000.0);
    pipe.setDiameter(0.254);
    pipe.setWallThickness(0.015);
    pipe.setSurfaceTemperature(4.0, "C");
    pipe.configureSubseaThermalModel(foamThickness, 0.040, MaterialType.PU_FOAM);
    return pipe;
  }

  /**
   * Compare the cooldown time with the separate conduction solution.
   *
   * @param foamThickness foam thickness in m
   * @param hours reference time in hours
   */
  @ParameterizedTest
  @CsvSource({"0.0, 1.273", "0.01, 7.558", "0.025, 16.887", "0.05, 31.124", "0.1, 55.953"})
  void agreesWithSeparateConductionSolution(double foamThickness, double hours) {
    assertEquals(hours, calculator(foamThickness).calculateShutdownCooldownTime(TARGET, FLUID_CAPACITY), 0.01 * hours);
  }

  /** Thick soil cools slowly from the inside, which one temperature for the whole layer can not describe. */
  @Test
  void agreesWithSeparateSolutionForBuriedPipe() {
    MultilayerThermalCalculator buried = calculator(0.0);
    buried.createBuriedOnshorePipe(0.254, 0.015, 1.0, MaterialType.SOIL_WET);
    assertEquals(430.8, buried.calculateShutdownCooldownTime(TARGET, FLUID_CAPACITY), 0.02 * 430.8);
  }

  /** A pipe without layers has the exact exponential solution. */
  @Test
  void agreesWithExactSolutionWithoutLayers() {
    MultilayerThermalCalculator film = calculator(0.0);
    film.clearLayers();
    double resistance = film.calculateTotalThermalResistance();
    double exactHours = FLUID_CAPACITY * resistance * Math.log(56.0 / 16.0) / 3600.0;
    assertEquals(exactHours, film.calculateShutdownCooldownTime(TARGET, FLUID_CAPACITY), 0.002 * exactHours);
  }

  /** The layered pipe agrees with the simple model with the same U-value, and more foam gives a longer time. */
  @Test
  void layeredPipeAgreesWithSimplePipe() {
    double previous = 0.0;
    for (double foam : new double[] {0.0, 0.01, 0.025, 0.05, 0.1}) {
      TwoFluidPipe layered = pipe(foam);
      double hours = layered.calculateCooldownTime(20.0, "C");
      TwoFluidPipe simple = pipe(foam);
      double uValue = simple.getThermalCalculator().calculateOverallUValue();
      simple.setUseMultilayerThermalModel(false);
      simple.setHeatTransferCoefficient(uValue);
      assertEquals(simple.calculateCooldownTime(20.0, "C"), hours, 0.10 * hours, "foam " + foam);
      assertTrue(hours > previous, "more foam must give a longer time: " + hours + " after " + previous);
      previous = hours;
    }
    assertEquals(30.0, pipe(0.05).calculateCooldownTime(20.0, "C"), 0.6);
  }

  /** An empty wall cools faster than a filled pipe, and the time grows with the insulation. */
  @Test
  void emptyWallCoolsFasterThanFilledPipe() {
    MultilayerThermalCalculator thin = calculator(0.025);
    MultilayerThermalCalculator thick = calculator(0.05);
    thin.initializeLayerTemperaturesLinear();
    thick.initializeLayerTemperaturesLinear();
    double thinHours = thin.calculateCooldownTime(TARGET);
    double thickHours = thick.calculateCooldownTime(TARGET);
    assertTrue(thinHours > 5.0 && thickHours > thinHours, thinHours + " and " + thickHours);
    assertTrue(thickHours < thick.calculateShutdownCooldownTime(TARGET, FLUID_CAPACITY));
    assertEquals(thickHours, thick.calculateHydrateCooldownTime(TARGET));
  }

  /** Asking for a cooldown time must not change the temperatures that a later calculation starts from. */
  @Test
  void calculationLeavesStateUnchanged() {
    MultilayerThermalCalculator calculator = calculator(0.05);
    calculator.initializeLayerTemperatures(300.0);
    double first = calculator.calculateShutdownCooldownTime(TARGET, FLUID_CAPACITY);
    calculator.calculateCooldownTime(TARGET);
    assertEquals(first, calculator.calculateShutdownCooldownTime(TARGET, FLUID_CAPACITY));
    assertEquals(START, calculator.getFluidTemperature());
    for (RadialThermalLayer layer : calculator.getLayers()) {
      assertEquals(300.0, layer.getTemperature());
    }
  }

  /** Targets outside the cooling range and perfect insulation have fixed answers. */
  @Test
  void handlesLimits() {
    MultilayerThermalCalculator calculator = calculator(0.05);
    assertEquals(0.0, calculator.calculateShutdownCooldownTime(START, FLUID_CAPACITY));
    assertEquals(0.0, calculator.calculateCooldownTime(START));
    assertEquals(Double.POSITIVE_INFINITY, calculator.calculateShutdownCooldownTime(277.15, FLUID_CAPACITY));
    double nearAmbient = calculator.calculateShutdownCooldownTime(277.15 + 1.0e-6, FLUID_CAPACITY);
    assertTrue(nearAmbient > 200.0 && Double.isFinite(nearAmbient), "near ambient " + nearAmbient);

    calculator.addCustomLayer("perfect insulation", 0.01, 0.0, 100.0, 1000.0);
    assertEquals(Double.POSITIVE_INFINITY, calculator.calculateShutdownCooldownTime(TARGET, FLUID_CAPACITY));
    MultilayerThermalCalculator noFilm = calculator(0.05);
    noFilm.setInnerHTC(0.0);
    assertEquals(Double.POSITIVE_INFINITY, noFilm.calculateShutdownCooldownTime(TARGET, FLUID_CAPACITY));
    MultilayerThermalCalculator noOuterFilm = calculator(0.05);
    noOuterFilm.setOuterHTC(0.0);
    assertEquals(Double.POSITIVE_INFINITY, noOuterFilm.calculateShutdownCooldownTime(TARGET, FLUID_CAPACITY));
    MultilayerThermalCalculator noLayers = new MultilayerThermalCalculator(0.127);
    assertEquals(0.0, noLayers.calculateCooldownTime(TARGET));
  }

  /** Input without a physical meaning gives an error and not a number. */
  @Test
  void rejectsInvalidInput() {
    MultilayerThermalCalculator calculator = calculator(0.05);
    assertThrows(IllegalArgumentException.class, () -> calculator.calculateCooldownTime(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> calculator.calculateShutdownCooldownTime(TARGET, 0.0));
    assertThrows(IllegalArgumentException.class, () -> calculator.calculateShutdownCooldownTime(TARGET, Double.NaN));
    calculator.addCustomLayer("no heat capacity", 0.01, 0.1, 0.0, 0.0);
    assertThrows(IllegalArgumentException.class,
        () -> calculator.calculateShutdownCooldownTime(TARGET, FLUID_CAPACITY));
  }

  /** The wall thickness of the pipe is stored, checked and used in the cooldown time. */
  @Test
  void wallThicknessIsUsed() {
    TwoFluidPipe pipe = new TwoFluidPipe("line", feed);
    pipe.setDiameter(0.254);
    pipe.setSurfaceTemperature(4.0, "C");
    pipe.setHeatTransferCoefficient(1.0);
    pipe.setWallThickness(0.030);
    double thickWall = pipe.calculateCooldownTime(20.0, "C");
    pipe.setWallThickness(0.015);
    assertEquals(0.015, pipe.getWallThickness());
    assertTrue(pipe.calculateCooldownTime(20.0, "C") < thickWall);
    pipe.setWallProperties(0.025, 7850.0, 480.0);
    assertEquals(0.025, pipe.getWallThickness());
    for (double invalid : new double[] {0.0, -0.01, Double.NaN}) {
      assertThrows(IllegalArgumentException.class, () -> pipe.setWallThickness(invalid));
    }
    assertEquals(0.025, pipe.getWallThickness());
  }
}

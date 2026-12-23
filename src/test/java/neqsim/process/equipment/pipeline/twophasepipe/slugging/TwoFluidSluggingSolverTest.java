package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.PipeSection.FlowRegime;

/**
 * Checks the semi-implicit two-fluid slugging solver against conservation, analytical limits and a published
 * severe-slugging cycle.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class TwoFluidSluggingSolverTest {
  private static final double G = SlugFlowClosures.GRAVITY;
  private static final double AIR_STANDARD_DENSITY = 1.204;

  /**
   * Air and water at 20 C.
   *
   * @return the fluid
   */
  private static ConstantSluggingFluid airWater() {
    return ConstantSluggingFluid.airAndLiquid(293.15, 998.0, 1.0e-3);
  }

  /**
   * The 2.54 cm Tulsa rig of Taitel et al. (1990): 9.1 m at -5 degrees and a 3 m riser, with a gas buffer.
   *
   * @param gasStandardVelocity gas superficial velocity at standard conditions in m/s
   * @param liquidVelocity liquid superficial velocity in m/s
   * @param bufferLengthM gas buffer as a length of pipe in m
   * @param waterCut water volume fraction of the liquid; the rest is carried as oil with water properties
   * @return initialized solver
   */
  private static TwoFluidSluggingSolver tulsaRig(double gasStandardVelocity, double liquidVelocity,
      double bufferLengthM, double waterCut) {
    SluggingPipeGeometry geometry = SluggingPipeGeometry.flowlineRiser(9.1, -5.0, 3.0, 0.0254, 0.25);
    TwoFluidSluggingSolver solver = new TwoFluidSluggingSolver(geometry, airWater());
    double area = geometry.getArea();
    solver.setInletMassFlowRates(gasStandardVelocity * area * AIR_STANDARD_DENSITY,
        liquidVelocity * (1.0 - waterCut) * area * 998.0, liquidVelocity * waterCut * area * 998.0);
    solver.setOutletPressure(101325.0);
    solver.setUpstreamGasVolume(bufferLengthM * area);
    solver.initializeUniform(0.3, waterCut);
    return solver;
  }

  /** Each phase is conserved to round-off through severe-slugging cycles with every boundary feature in use. */
  @Test
  void conservesEveryPhaseThroughSevereSluggingCycles() {
    TwoFluidSluggingSolver solver = tulsaRig(0.063, 0.206, 5.1, 0.3);
    solver.setOutletChokeLossCoefficient(20.0);
    solver.setGasLift(solver.getGeometry().getRiserBaseCell(), 1.0e-6);
    solver.advance(150.0);

    double[] residual = solver.getMassBalanceResidualsKg();
    assertEquals(0.0, residual[TwoFluidSluggingSolver.GAS], 1.0e-10);
    assertEquals(0.0, residual[TwoFluidSluggingSolver.OIL], 1.0e-8);
    assertEquals(0.0, residual[TwoFluidSluggingSolver.WATER], 1.0e-8);
    assertEquals(0.0, solver.getClippedMassKg(), 0.0);
    assertEquals(0, solver.getRejectedSteps());
    assertTrue(solver.getMaximumVolumeError() < 5.0e-3, "volume error " + solver.getMaximumVolumeError());
    assertTrue(solver.getCumulativeGasLiftMassKg() > 0.0);
    double[] inventory = solver.getPhaseInventoriesKg();
    assertTrue(inventory[TwoFluidSluggingSolver.OIL] > 0.0 && inventory[TwoFluidSluggingSolver.WATER] > 0.0);
    double[] oil = solver.getOilHoldupProfile();
    double[] water = solver.getWaterHoldupProfile();
    double[] liquid = solver.getLiquidHoldupProfile();
    for (int i = 0; i < liquid.length; i++) {
      assertTrue(liquid[i] >= 0.0 && liquid[i] <= 1.0);
      assertEquals(liquid[i], oil[i] + water[i], 1.0e-12);
    }
  }

  /** Liquid resting under gas in a vertical pipe stays where it is, with hydrostatic pressure below it. */
  @Test
  void keepsARestingLiquidColumnAtRest() {
    SluggingPipeGeometry geometry = SluggingPipeGeometry.flowlineRiser(2.0, 0.0, 10.0, 0.05, 0.5);
    TwoFluidSluggingSolver solver = new TwoFluidSluggingSolver(geometry, airWater());
    solver.setOutletPressure(2.0e5);
    int cells = geometry.getNumberOfCells();
    int base = geometry.getRiserBaseCell();
    int firstGasCell = base + 10;
    double[] pressure = new double[cells];
    double[] oil = new double[cells];
    double[] water = new double[cells];
    for (int i = 0; i < cells; i++) {
      boolean liquid = i < firstGasCell;
      oil[i] = liquid ? 1.0 : 0.0;
      pressure[i] = 2.0e5
          + (liquid ? 998.0 * G * (geometry.getFaceElevation(firstGasCell) - geometry.getCellCentreElevation(i)) : 0.0);
    }
    solver.initializeFromProfiles(pressure, oil, water);
    solver.advance(30.0);

    assertArrayEquals(oil, solver.getLiquidHoldupProfile(), 1.0e-9);
    assertEquals(2.0e5 + 998.0 * G * 4.75, solver.getPressure(base), 50.0);
    double[] outlet = solver.getOutletMassRates();
    assertEquals(0.0, outlet[TwoFluidSluggingSolver.OIL], 0.0);
    assertEquals(0.0, solver.getMassBalanceResidualsKg()[TwoFluidSluggingSolver.OIL], 1.0e-9);
    FlowRegime[] regimes = solver.getFlowRegimeProfile();
    assertEquals(FlowRegime.SINGLE_PHASE_LIQUID, regimes[base]);
    assertEquals(FlowRegime.SINGLE_PHASE_GAS, regimes[cells - 1]);
  }

  /** Liquid filling a horizontal pipe has the pressure gradient of the Haaland friction factor. */
  @Test
  void matchesSinglePhaseLiquidFriction() {
    SluggingPipeGeometry geometry = SluggingPipeGeometry
        .fromProfile(new double[] {0.0, 100.0}, new double[] {0.0, 0.0}, 0.1, 2.0).withRoughness(4.5e-5);
    TwoFluidSluggingSolver solver = new TwoFluidSluggingSolver(geometry, airWater());
    solver.setInletMassFlowRates(0.0, 1.0 * geometry.getArea() * 998.0, 0.0);
    solver.setOutletPressure(1.0e5);
    solver.initializeUniform(1.0, 0.0);
    solver.advance(120.0);

    double friction = SlugFlowClosures.fanningFrictionFactor(998.0 * 1.0 * 0.1 / 1.0e-3, 4.5e-5 / 0.1);
    double expected = 2.0 * friction * 998.0 * 1.0 * 1.0 / 0.1;
    double gradient = (solver.getPressure(10) - solver.getPressure(40)) / 60.0;
    assertEquals(expected, gradient, 0.01 * expected);
    assertEquals(1.0 * geometry.getArea() * 998.0, solver.getOutletMassRates()[TwoFluidSluggingSolver.OIL], 1.0e-6);
  }

  /** Gas alone in a horizontal pipe has the pressure gradient of the Haaland friction factor within 3 %. */
  @Test
  void matchesSinglePhaseGasFriction() {
    SluggingPipeGeometry geometry = SluggingPipeGeometry
        .fromProfile(new double[] {0.0, 100.0}, new double[] {0.0, 0.0}, 0.1, 2.0).withRoughness(4.5e-5);
    ConstantSluggingFluid fluid = airWater();
    TwoFluidSluggingSolver solver = new TwoFluidSluggingSolver(geometry, fluid);
    double massRate = 0.3;
    solver.setInletMassFlowRates(massRate, 0.0, 0.0);
    solver.setOutletPressure(5.0e5);
    solver.initializeUniform(0.0, 0.0);
    solver.advance(120.0);

    double density = fluid.gasDensity(solver.getPressure(25));
    double velocity = massRate / (density * geometry.getArea());
    double friction = SlugFlowClosures.fanningFrictionFactor(density * velocity * 0.1 / 1.8e-5, 4.5e-5 / 0.1);
    double expected = 2.0 * friction * density * velocity * velocity / 0.1;
    double gradient = (solver.getPressure(20) - solver.getPressure(30)) / 20.0;
    assertEquals(expected, gradient, 0.03 * expected);
    assertEquals(massRate, solver.getOutletMassRates()[TwoFluidSluggingSolver.GAS], 1.0e-6);
  }

  /**
   * Steady slug flow in a vertical pipe has the holdup of the Bendiksen (1984) bubble velocity, 1.2 j + 0.35 sqrt(g D),
   * which the interfacial drag is built to reproduce.
   */
  @Test
  void reproducesDriftFluxHoldupInAVerticalPipe() {
    double diameter = 0.05;
    double[][] cases = {{0.3, 0.3}, {0.2, 1.0}, {1.0, 0.2}};
    for (double[] rates : cases) {
      SluggingPipeGeometry geometry = SluggingPipeGeometry.fromProfile(new double[] {0.0, 20.0},
          new double[] {0.0, 20.0}, diameter, 0.5);
      ConstantSluggingFluid fluid = airWater();
      TwoFluidSluggingSolver solver = new TwoFluidSluggingSolver(geometry, fluid);
      double area = geometry.getArea();
      double gasRate = rates[1] * area * fluid.gasDensity(3.9e5);
      solver.setInletMassFlowRates(gasRate, rates[0] * area * 998.0, 0.0);
      solver.setOutletPressure(3.0e5);
      solver.initializeUniform(0.6, 0.0);
      solver.advance(300.0);

      int cell = 20;
      double gasVelocity = gasRate / (fluid.gasDensity(solver.getPressure(cell)) * area);
      double mixture = gasVelocity + rates[0];
      double expected = 1.0 - gasVelocity / (1.2 * mixture + 0.35 * Math.sqrt(G * diameter));
      assertEquals(expected, solver.getLiquidHoldup(cell), 0.005, "liquid " + rates[0] + " gas " + rates[1]);
    }
  }

  /**
   * A point of Taitel et al. (1990), Table 2: 5.1 m buffer, gas 0.063 m/s (standard), liquid 0.206 m/s, measured cycle
   * time 34 s with fallback. This solver gave 33.6 s, a swing of half the riser head and a blocked riser base for 72 %
   * of the time on 0.25 m cells (2026-12-23); the period rises to 41 s on 0.0625 m cells, see the validation
   * documentation.
   */
  @Test
  void reproducesAPublishedSevereSluggingCycle() {
    TwoFluidSluggingSolver solver = tulsaRig(0.063, 0.206, 5.1, 0.0);
    int base = solver.getGeometry().getRiserBaseCell();
    solver.advance(120.0);
    double inletGasRate = 0.063 * solver.getGeometry().getArea() * AIR_STANDARD_DENSITY;
    int samples = 1200;
    double[] times = new double[samples];
    double[] pressures = new double[samples];
    double minimum = Double.POSITIVE_INFINITY;
    double maximum = 0.0;
    double blocked = 0.0;
    double lowestLiquidRate = 0.0;
    for (int step = 0; step < samples; step++) {
      solver.advance(0.25);
      times[step] = solver.getTime();
      pressures[step] = solver.getPressure(base - 1);
      minimum = Math.min(minimum, pressures[step]);
      maximum = Math.max(maximum, pressures[step]);
      if (solver.getGasMassRateAtFace(base) <= 0.01 * inletGasRate) {
        blocked += 0.25;
      }
      lowestLiquidRate = Math.min(lowestLiquidRate, solver.getOutletMassRates()[TwoFluidSluggingSolver.OIL]);
    }
    double middle = 0.5 * (minimum + maximum);
    double band = 0.15 * (maximum - minimum);
    int upCrossings = 0;
    double firstCrossing = Double.NaN;
    double lastCrossing = Double.NaN;
    boolean above = pressures[0] > middle;
    for (int step = 1; step < samples; step++) {
      if (!above && pressures[step] > middle + band) {
        above = true;
        upCrossings++;
        if (Double.isNaN(firstCrossing)) {
          firstCrossing = times[step];
        }
        lastCrossing = times[step];
      } else if (above && pressures[step] < middle - band) {
        above = false;
      }
    }
    double period = (lastCrossing - firstCrossing) / (upCrossings - 1);
    double head = 998.0 * G * 3.0;

    assertTrue(upCrossings >= 6, "cycles " + upCrossings);
    assertEquals(34.0, period, 0.20 * 34.0, "cycle time in s: " + period + " swing " + (maximum - minimum));
    assertTrue(maximum - minimum > 0.3 * head, "swing " + (maximum - minimum) + " Pa of a head of " + head + " period "
        + period + " blocked " + blocked / 300.0 + " cycles " + upCrossings);
    assertTrue(maximum < 101325.0 + 1.1 * head, "maximum " + maximum);
    assertTrue(blocked / 300.0 > 0.3, "the riser base must be blocked for part of the cycle: " + blocked / 300.0
        + " period " + period + " swing " + (maximum - minimum));
    assertEquals(0.0, lowestLiquidRate, 0.0, "liquid must not return through the outlet");
    assertTrue(solver.getLiquidPenetrationLength(base) >= 0.0);
    assertEquals(0, solver.getRejectedSteps());
  }

  /** Dry gas in a vertical pipe rubs on the wall: the pressure drop is the gas head plus the Haaland friction. */
  @Test
  void dryGasInAVerticalPipeHasWallFriction() {
    SluggingPipeGeometry geometry = SluggingPipeGeometry
        .fromProfile(new double[] {0.0, 100.0}, new double[] {0.0, 100.0}, 0.1, 2.0).withRoughness(4.5e-5);
    ConstantSluggingFluid fluid = airWater();
    TwoFluidSluggingSolver solver = new TwoFluidSluggingSolver(geometry, fluid);
    double massRate = 1.4;
    solver.setInletMassFlowRates(massRate, 0.0, 0.0);
    solver.setOutletPressure(10.0e5);
    solver.initializeUniform(0.0, 0.0);
    solver.advance(120.0);

    double density = fluid.gasDensity(solver.getPressure(25));
    double velocity = massRate / (density * geometry.getArea());
    double friction = SlugFlowClosures.fanningFrictionFactor(density * velocity * 0.1 / 1.8e-5, 4.5e-5 / 0.1);
    double expected = 2.0 * friction * density * velocity * velocity / 0.1 + density * G;
    double gradient = (solver.getPressure(20) - solver.getPressure(30)) / 20.0;
    assertEquals(expected, gradient, 0.05 * expected);
    assertTrue(gradient > 2.0 * density * G, "wall friction must add to the gas head: " + gradient);
  }

  /**
   * A large upstream gas volume with a liquid-filled inlet cell keeps the cell volume: the gas the cell cannot return
   * to the volume is not booked in the pressure equation.
   */
  @Test
  void aLargeUpstreamGasVolumeKeepsTheInletCellVolume() {
    SluggingPipeGeometry geometry = SluggingPipeGeometry.flowlineRiser(19.81, -3.0, 14.94, 0.0762, 1.0);
    TwoFluidSluggingSolver solver = new TwoFluidSluggingSolver(geometry,
        ConstantSluggingFluid.airAndLiquid(298.15, 856.0, 0.020));
    double area = geometry.getArea();
    solver.setInletMassFlowRates(1.0 * area * AIR_STANDARD_DENSITY, 0.5 * area * 856.0, 0.0);
    solver.setOutletPressure(101325.0);
    solver.setUpstreamGasVolume(2.0);
    solver.initializeUniform(0.4, 0.0);
    solver.advance(200.0);

    assertTrue(solver.getMaximumVolumeError() < 0.05, "volume error " + solver.getMaximumVolumeError());
    assertEquals(0.0, solver.getMassBalanceResidualsKg()[TwoFluidSluggingSolver.OIL], 1.0e-7);
    assertTrue(solver.getUpstreamGasMassKg() > 0.0);
  }

  /** Without an upstream gas volume or flowline gas the same riser is stable. */
  @Test
  void aRiserWithoutUpstreamGasVolumeIsSteady() {
    SluggingPipeGeometry geometry = SluggingPipeGeometry.fromProfile(new double[] {0.0, 3.0}, new double[] {0.0, 3.0},
        0.0254, 0.25);
    TwoFluidSluggingSolver solver = new TwoFluidSluggingSolver(geometry, airWater());
    double area = geometry.getArea();
    solver.setInletMassFlowRates(0.2 * area * AIR_STANDARD_DENSITY, 0.2 * area * 998.0, 0.0);
    solver.setOutletPressure(101325.0);
    solver.initializeUniform(0.5, 0.0);
    solver.advance(120.0);
    double minimum = Double.POSITIVE_INFINITY;
    double maximum = 0.0;
    for (int step = 0; step < 240; step++) {
      solver.advance(0.25);
      minimum = Math.min(minimum, solver.getPressure(0));
      maximum = Math.max(maximum, solver.getPressure(0));
    }
    assertTrue(maximum - minimum < 50.0, "swing " + (maximum - minimum) + " Pa");
  }

  /** Two runs give identical results, and a serialized copy continues exactly like the original. */
  @Test
  void isDeterministicAndSerializable() throws IOException, ClassNotFoundException {
    TwoFluidSluggingSolver first = tulsaRig(0.063, 0.206, 5.1, 0.0);
    TwoFluidSluggingSolver second = tulsaRig(0.063, 0.206, 5.1, 0.0);
    first.advance(40.0);
    second.advance(40.0);
    assertArrayEquals(first.getPressureProfile(), second.getPressureProfile(), 0.0);

    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(first);
    }
    TwoFluidSluggingSolver copy;
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      copy = (TwoFluidSluggingSolver) input.readObject();
    }
    first.advance(20.0);
    copy.advance(20.0);
    assertArrayEquals(first.getPressureProfile(), copy.getPressureProfile(), 0.0);
    assertArrayEquals(first.getLiquidHoldupProfile(), copy.getLiquidHoldupProfile(), 0.0);
    assertEquals(first.getTime(), copy.getTime(), 0.0);
    assertEquals(first.getAcceptedSteps(), copy.getAcceptedSteps());
  }

  /** A choke at the outlet raises the pressure upstream by its loss. */
  @Test
  void anOutletChokeAddsItsPressureLoss() {
    SluggingPipeGeometry geometry = SluggingPipeGeometry.fromProfile(new double[] {0.0, 20.0}, new double[] {0.0, 0.0},
        0.1, 1.0);
    double[] inlet = new double[2];
    for (int k = 0; k < 2; k++) {
      TwoFluidSluggingSolver solver = new TwoFluidSluggingSolver(geometry, airWater());
      solver.setInletMassFlowRates(0.0, 2.0 * geometry.getArea() * 998.0, 0.0);
      solver.setOutletPressure(2.0e5);
      solver.setOutletChokeLossCoefficient(k == 0 ? 0.0 : 50.0);
      solver.initializeUniform(1.0, 0.0);
      solver.advance(60.0);
      inlet[k] = solver.getPressure(19);
    }
    assertEquals(50.0 * 998.0 * 2.0 * 2.0 / 2.0, inlet[1] - inlet[0], 0.02 * 50.0 * 998.0 * 2.0);
  }

  /** Runs without gas, without liquid and without any feed complete and conserve mass. */
  @Test
  void handlesSinglePhaseAndEmptyFeeds() {
    double[][] feeds = {{0.0, 0.05, 0.0}, {2.0e-4, 0.0, 0.0}, {0.0, 0.0, 0.0}, {2.0e-4, 0.02, 0.03}};
    for (double[] feed : feeds) {
      SluggingPipeGeometry geometry = SluggingPipeGeometry.flowlineRiser(9.1, -5.0, 3.0, 0.0254, 0.5);
      TwoFluidSluggingSolver solver = new TwoFluidSluggingSolver(geometry, airWater());
      solver.setInletMassFlowRates(feed[0], feed[1], feed[2]);
      solver.setOutletPressure(101325.0);
      solver.initializeUniform(0.3, 0.5);
      solver.advance(60.0);
      double[] residual = solver.getMassBalanceResidualsKg();
      for (int phase = 0; phase < 3; phase++) {
        assertEquals(0.0, residual[phase], 1.0e-8);
      }
      for (double pressure : solver.getPressureProfile()) {
        assertTrue(pressure > 9.0e4 && pressure < 2.0e5, "pressure " + pressure);
      }
    }
  }

  /** Invalid settings and calls in the wrong order are rejected with an exception. */
  @Test
  void rejectsInvalidInput() {
    SluggingPipeGeometry geometry = SluggingPipeGeometry.flowlineRiser(9.1, -5.0, 3.0, 0.0254, 0.5);
    ConstantSluggingFluid fluid = airWater();
    assertThrows(IllegalArgumentException.class, () -> new TwoFluidSluggingSolver(null, fluid));
    assertThrows(IllegalArgumentException.class, () -> new TwoFluidSluggingSolver(geometry, null));
    TwoFluidSluggingSolver solver = new TwoFluidSluggingSolver(geometry, fluid);
    assertThrows(IllegalStateException.class, () -> solver.advance(1.0));
    assertThrows(IllegalArgumentException.class, () -> solver.setInletMassFlowRates(-1.0, 0.0, 0.0));
    assertThrows(IllegalArgumentException.class, () -> solver.setInletMassFlowRates(0.0, Double.NaN, 0.0));
    assertThrows(IllegalArgumentException.class, () -> solver.setOutletPressure(0.0));
    assertThrows(IllegalArgumentException.class, () -> solver.setOutletChokeLossCoefficient(-1.0));
    assertThrows(IllegalArgumentException.class, () -> solver.setGasLift(1000, 1.0));
    assertThrows(IllegalArgumentException.class, () -> solver.setUpstreamGasVolume(-1.0));
    assertThrows(IllegalArgumentException.class, () -> solver.setMaximumTimeStep(0.0));
    assertThrows(IllegalArgumentException.class, () -> solver.setCourantNumber(1.0));
    assertThrows(IllegalArgumentException.class, () -> solver.setMaximumDistributionParameter(2.0));
    assertThrows(IllegalArgumentException.class, () -> solver.setEmulsionViscosity(true, 1.0));
    assertThrows(IllegalArgumentException.class, () -> solver.initializeUniform(1.5, 0.0));
    assertThrows(IllegalArgumentException.class,
        () -> solver.initializeFromProfiles(new double[2], new double[2], new double[2]));
    solver.initializeUniform(0.3, 0.0);
    assertThrows(IllegalStateException.class, () -> solver.setUpstreamGasVolume(1.0));
    assertThrows(IllegalArgumentException.class, () -> solver.advance(-1.0));
    solver.advance(0.0);
    assertEquals(0.0, solver.getTime(), 0.0);
    assertEquals(0, solver.getAcceptedSteps());
  }
}

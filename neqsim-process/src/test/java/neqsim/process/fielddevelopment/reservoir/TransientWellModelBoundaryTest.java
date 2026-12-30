package neqsim.process.fielddevelopment.reservoir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import neqsim.process.fielddevelopment.reservoir.TransientWellModel.BoundaryType;
import neqsim.process.fielddevelopment.reservoir.TransientWellModel.BuildupResult;
import neqsim.process.fielddevelopment.reservoir.TransientWellModel.DrawdownResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Tests boundary types, early time, warnings and input checks of {@link TransientWellModel}.
 *
 * @author ESOL
 * @version 1.0
 */
class TransientWellModelBoundaryTest {
  private static final double RATE = 500.0;

  /**
   * Creates the invented oil well that all tests use.
   *
   * @param boundary boundary type
   * @param permeability permeability in mD
   * @return well with 250 bara initial pressure and 500 m drainage radius
   */
  private static TransientWellModel createWell(BoundaryType boundary, double permeability) {
    return new TransientWellModel().setReservoirPressure(250.0, "bara").setPermeability(permeability, "mD")
        .setFormationThickness(30.0, "m").setPorosity(0.20).setTotalCompressibility(1.5e-4, "1/bar")
        .setFluidViscosity(0.5, "cP").setWellboreRadius(0.1, "m").setFormationVolumeFactor(1.2)
        .setDrainageRadius(500.0, "m").setBoundaryType(boundary);
  }

  /**
   * A closed reservoir follows the volume balance and the equation for stabilized flow.
   *
   * @param days production time
   */
  @ParameterizedTest
  @CsvSource({"10", "30", "90", "180"})
  void closedReservoirFollowsVolumeBalance(double days) {
    double poreVolume = Math.PI * 500.0 * 500.0 * 30.0 * 0.20;
    double average = 250.0 - RATE * 1.2 * days / (poreVolume * 1.5e-4);
    double mobility = 100.0 * 9.869233e-16 * 30.0 / 0.5e-3;
    double flowing = average - RATE * 1.2 / 86400.0 / (2.0 * Math.PI * mobility) * (Math.log(5000.0) - 0.75) / 1.0e5;

    DrawdownResult result = createWell(BoundaryType.NO_FLOW, 100.0).calculateDrawdown(RATE, 24.0 * days);

    assertEquals(average, result.averagePressure, 1e-6);
    assertEquals(flowing, result.flowingPressure, 0.01);
    assertTrue(result.warnings.isEmpty());
  }

  /** The numbers of the hand calculation in the issue. */
  @Test
  void closedReservoirLosesPressure() {
    TransientWellModel well = createWell(BoundaryType.NO_FLOW, 100.0);
    assertEquals(210.0, well.calculateDrawdown(RATE, 24.0 * 30).flowingPressure, 0.1);
    assertEquals(82.7, well.calculateDrawdown(RATE, 24.0 * 180).flowingPressure, 0.1);
  }

  /** Constant pressure at the edge gives steady flow. */
  @Test
  void constantPressureBoundaryGivesSteadyFlow() {
    TransientWellModel well = createWell(BoundaryType.CONSTANT_PRESSURE, 100.0);
    double after180Days = well.calculateDrawdown(RATE, 24.0 * 180).flowingPressure;
    assertEquals(234.1, after180Days, 0.1);
    assertEquals(after180Days, well.calculateDrawdown(RATE, 24.0 * 360).flowingPressure, 1e-6);
    assertTrue(Double.isNaN(well.calculateDrawdown(RATE, 24.0).averagePressure));
  }

  /** Without a boundary the late pressure is the same as before the boundary types were added. */
  @Test
  void infiniteReservoirIsUnchangedAtLateTime() {
    TransientWellModel well = createWell(BoundaryType.INFINITE, 100.0);
    assertEquals(232.6, well.calculateDrawdown(RATE, 240.0).flowingPressure, 0.05);
    assertEquals(229.9, well.calculateDrawdown(RATE, 24.0 * 180).flowingPressure, 0.05);
  }

  /** All boundary types agree before the disturbance has reached the edge. */
  @ParameterizedTest
  @EnumSource(BoundaryType.class)
  void boundaryIsNotSeenEarly(BoundaryType boundary) {
    assertEquals(createWell(BoundaryType.INFINITE, 100.0).calculateDrawdown(RATE, 2.0).flowingPressure,
        createWell(boundary, 100.0).calculateDrawdown(RATE, 2.0).flowingPressure, 1e-9);
  }

  /**
   * Tight rock at short time had the wrong sign, so the pressure rose during production.
   *
   * @param hours production time
   * @param expected flowing pressure from the line-source solution in bara
   */
  @ParameterizedTest
  @CsvSource({"0.05, 228.0", "0.5, 188.4", "1.5, 168.1"})
  void tightRockAtShortTime(double hours, double expected) {
    assertEquals(expected, createWell(BoundaryType.INFINITE, 0.01).calculateDrawdown(1.0, hours).flowingPressure, 0.1);
  }

  /**
   * After a long shut-in a closed reservoir settles at the average pressure, also with several rates.
   */
  @Test
  void closedReservoirSettlesAtAveragePressure() {
    TransientWellModel well = createWell(BoundaryType.NO_FLOW, 100.0);
    well.addRateChange(0.0, 500.0).addRateChange(240.0, 200.0).addRateChange(720.0, 0.0);

    BuildupResult result = well.calculateBuildup(2000.0);

    double produced = 500.0 * 10.0 + 200.0 * 20.0;
    double average = 250.0 - produced * 1.2 / (Math.PI * 500.0 * 500.0 * 30.0 * 0.20 * 1.5e-4);
    assertEquals(average, result.averagePressure, 1e-9);
    assertEquals(average, result.shutInPressure, 1e-6);
    assertEquals(1, result.warnings.size());
    assertTrue(result.warnings.get(0).contains("not the average pressure"));
    assertTrue(result.toString().contains("Warning"));
  }

  /** Results below zero pressure are reported. */
  @Test
  void impossibleProductionGivesWarnings() {
    DrawdownResult emptied = createWell(BoundaryType.NO_FLOW, 100.0).calculateDrawdown(RATE, 24.0 * 400);
    assertEquals(2, emptied.warnings.size());
    assertTrue(emptied.warnings.get(0).contains("closed reservoir"));

    DrawdownResult tooHighRate = createWell(BoundaryType.INFINITE, 0.01).calculateDrawdown(100.0, 24.0);
    assertEquals(1, tooHighRate.warnings.size());
    assertTrue(tooHighRate.toString().contains("below zero"));
  }

  /** A buildup needs a shut-in after flow at the end of the rate history. */
  @Test
  void buildupWithoutFinalShutInIsRefused() {
    TransientWellModel well = createWell(BoundaryType.INFINITE, 100.0);
    assertThrows(IllegalStateException.class, () -> well.calculateBuildup(10.0));
    well.addRateChange(0.0, 0.0);
    assertThrows(IllegalStateException.class, () -> well.calculateBuildup(10.0));
    well.addRateChange(1.0, 100.0);
    assertThrows(IllegalStateException.class, () -> well.calculateBuildup(10.0));
    well.addRateChange(101.0, 0.0);
    assertEquals(100.0, well.calculateBuildup(10.0).producingTime, 1e-12);
    assertThrows(IllegalArgumentException.class, () -> well.calculateBuildup(0.0));
    well.addRateChange(200.0, 100.0);
    assertThrows(IllegalStateException.class, () -> well.calculateBuildup(10.0));
  }

  /** The last of two shut-ins is analysed. */
  @Test
  void buildupUsesLastShutIn() {
    TransientWellModel well = createWell(BoundaryType.INFINITE, 100.0);
    well.addRateChange(0.0, 300.0).addRateChange(50.0, 0.0).addRateChange(60.0, 400.0).addRateChange(560.0, 0.0);
    BuildupResult result = well.calculateBuildup(10.0);
    assertEquals(400.0, result.rateBeforeShutIn, 0.0);
    assertEquals(500.0, result.producingTime, 1e-12);
    assertEquals(well.calculatePressureWithSuperposition(570.0), result.shutInPressure, 1e-12);
  }

  /** Fall-off after injection mirrors a buildup and gives back the input. */
  @Test
  void fallOffAfterInjection() {
    TransientWellModel well = createWell(BoundaryType.INFINITE, 100.0).setSkinFactor(3.0);
    well.addRateChange(0.0, -100.0).addRateChange(1000.0, 0.0);
    BuildupResult result = well.calculateBuildup(10.0);
    assertTrue(result.shutInPressure > 250.0);
    assertEquals(100.0, result.permeabilityFromSlope, 1e-6);
    assertEquals(3.0, result.skinFromIntercept, 0.05);
    assertEquals(250.0, result.extrapolatedPressure, 0.01);
  }

  /** Input that can not give a pressure is refused with a clear message. */
  @Test
  void badInputIsRefused() {
    assertThrows(IllegalArgumentException.class,
        () -> createWell(BoundaryType.INFINITE, 100.0).calculateDrawdown(RATE, Double.POSITIVE_INFINITY));
    assertThrows(IllegalArgumentException.class,
        () -> createWell(BoundaryType.INFINITE, 100.0).calculateDrawdown(Double.NaN, 1.0));
    assertThrows(IllegalArgumentException.class,
        () -> createWell(BoundaryType.INFINITE, 100.0).addRateChange(0.0, Double.POSITIVE_INFINITY));
    assertThrows(IllegalStateException.class, () -> createWell(BoundaryType.INFINITE, 100.0).setPorosity(-0.2)
        .setTotalCompressibility(-1.0e-4, "1/bar").calculateDrawdown(RATE, 1.0));
    assertThrows(IllegalStateException.class,
        () -> createWell(BoundaryType.INFINITE, 100.0).setPorosity(2.0).calculateDrawdown(RATE, 1.0));
    assertThrows(IllegalArgumentException.class,
        () -> createWell(BoundaryType.INFINITE, 100.0).calculateDrawdown(RATE, -1.0));
    assertThrows(IllegalArgumentException.class,
        () -> createWell(BoundaryType.INFINITE, 100.0).calculateDrawdown(RATE, Double.NaN));
    assertThrows(IllegalStateException.class,
        () -> createWell(BoundaryType.INFINITE, 0.0).calculateDrawdown(RATE, 1.0));
    assertThrows(NullPointerException.class, () -> new TransientWellModel().setBoundaryType(null));

    TransientWellModel smallCircle = createWell(BoundaryType.NO_FLOW, 100.0).setDrainageRadius(0.5, "m");
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> smallCircle.calculateDrawdown(RATE, 1.0));
    assertTrue(error.getMessage().contains("drainage radius"));
    // The drainage radius is not used without a boundary
    assertFalse(
        Double.isNaN(smallCircle.setBoundaryType(BoundaryType.INFINITE).calculateDrawdown(RATE, 1.0).flowingPressure));
  }
}

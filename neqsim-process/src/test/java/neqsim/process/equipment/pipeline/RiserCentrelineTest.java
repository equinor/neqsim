package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.pipeline.RiserConfiguration.RiserType;
import neqsim.process.equipment.pipeline.twophasepipe.SevereSluggingSystemDiagnostic.Status;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests of the riser shapes, their mesh and their use in a two-fluid pipe. The S-riser is a synthetic laboratory case.
 *
 * @author NeqSim
 * @version 1.0
 */
class RiserCentrelineTest {
  /**
   * Create the 12.6 m high laboratory S-riser.
   *
   * @return lazy-S configuration
   */
  private static RiserConfiguration laboratoryRiser() {
    return new RiserConfiguration(RiserType.LAZY_S).setWaterDepth(12.6).setArchDepth(6.2).setArchRadius(0.5)
        .setSagDepth(7.9).setInnerDiameter(0.0762);
  }

  /**
   * Create a nitrogen and oil feed.
   *
   * @return flashed feed stream
   */
  private static Stream feed() {
    double area = Math.PI * 0.0762 * 0.0762 / 4.0;
    double gasRate = 0.50 * area * 1.204;
    double oilRate = 0.30 * area * 856.0;
    SystemSrkEos fluid = new SystemSrkEos(298.15, 2.3);
    fluid.addComponent("nitrogen", gasRate / 0.0280134);
    fluid.addTBPfraction("Oil", oilRate / 0.220, 0.220, 0.856);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("Feed", fluid);
    feed.setFlowRate(oilRate + gasRate, "kg/sec");
    feed.run();
    return feed;
  }

  /** The crest, the low point, the radius and the end angles are those that were asked for. */
  @Test
  void lazySRiserHasTheGivenDimensions() {
    RiserCentreline line = laboratoryRiser().setDepartureAngle(5.0).getCentreline();
    double[] ends = line.getLegArcLengths();

    assertEquals(5, line.getLegNames().size());
    assertEquals(12.6, line.getElevationChange(), 1.0e-9);
    assertEquals(12.6 - 6.2, line.getElevation(ends[2]), 1.0e-9);
    assertEquals(0.0, line.getInclination(ends[2]), 1.0e-9);
    assertEquals(12.6 - 7.9, line.getElevation(ends[4]), 1.0e-9);
    assertEquals(0.0, line.getInclination(ends[4]), 1.0e-9);
    assertEquals(5.0, line.getInclination(0.0), 1.0e-9);
    assertEquals(80.0, line.getInclination(line.getLength()), 1.0e-9);
    double bendRadians = Math.toRadians(line.getInclination(ends[1]) - line.getInclination(ends[3]));
    assertEquals(0.5, (ends[3] - ends[1]) / bendRadians, 1.0e-9);
  }

  /**
   * The closed formulas agree with a numerical integration of the inclination, and the line has no kink.
   *
   * @param type riser type
   */
  @ParameterizedTest
  @EnumSource(value = RiserType.class, names = {"HYBRID_RISER", "FREE_STANDING"}, mode = EnumSource.Mode.EXCLUDE)
  void positionIsTheIntegralOfTheInclination(RiserType type) {
    RiserCentreline line = new RiserConfiguration(type).setWaterDepth(400.0).getCentreline();
    int steps = 200000;
    double step = line.getLength() / steps;
    double x = 0.0;
    double z = 0.0;
    double previous = line.getInclination(0.0);
    for (int i = 0; i < steps; i++) {
      double inclination = line.getInclination((i + 0.5) * step);
      assertTrue(Math.abs(inclination - previous) < 0.5, "Kink near " + i * step + " m");
      previous = inclination;
      x += step * Math.cos(Math.toRadians(inclination));
      z += step * Math.sin(Math.toRadians(inclination));
    }
    assertEquals(400.0, line.getElevationChange(), 1.0e-9);
    assertEquals(line.getElevationChange(), z, 1.0e-5);
    assertEquals(line.getHorizontalDistance(), x, 1.0e-5);
  }

  /** A catenary with a horizontal lower end has the textbook length h * sqrt(1 + 2 a / h). */
  @Test
  void steelCatenaryAgreesWithTheTextbookFormula() {
    RiserCentreline line = new RiserConfiguration().setWaterDepth(500.0).setDepartureAngle(0.0).getCentreline();
    double parameter = 500.0 / (1.0 / Math.sin(Math.toRadians(10.0)) - 1.0);

    assertEquals(500.0 * Math.sqrt(1.0 + 2.0 * parameter / 500.0), line.getLength(), 1.0e-9);
  }

  /** The steep types leave the base steeply unless an angle is given, and the lazy types leave it nearly flat. */
  @Test
  void steepAndLazyTypesDifferAtTheBase() {
    assertEquals(80.0, new RiserConfiguration(RiserType.STEEP_S).getCentreline().getInclination(0.0), 1.0e-9);
    assertEquals(15.0, new RiserConfiguration(RiserType.LAZY_S).getCentreline().getInclination(0.0), 1.0e-9);
    assertEquals(70.0,
        new RiserConfiguration(RiserType.STEEP_S).setDepartureAngle(70.0).getCentreline().getInclination(0.0), 1.0e-9);
  }

  /** The arch of a wave riser is as long as its buoyancy section and has its crest at the buoyancy depth. */
  @Test
  void waveRiserUsesTheBuoyancySection() {
    RiserCentreline line = new RiserConfiguration(RiserType.LAZY_WAVE).setWaterDepth(800.0)
        .setBuoyancyModuleDepth(450.0).setBuoyancyModuleLength(150.0).getCentreline();
    double[] ends = line.getLegArcLengths();

    assertEquals(150.0, ends[3] - ends[1], 1.0e-6);
    assertEquals(350.0, line.getElevation(ends[2]), 1.0e-6);
  }

  /** The geometry of a Riser is available, and a steep wave stays steep. */
  @Test
  void geometryCanBeTakenFromARiser() {
    Riser riser = Riser.createLazyWave("Wave", feed(), 800.0, 450.0);
    riser.setDepartureAngle(8.0);
    RiserCentreline line = RiserConfiguration.fromRiser(riser).getCentreline();
    assertEquals(350.0, line.getElevation(line.getLegArcLengths()[2]), 1.0e-6);
    assertEquals(8.0, line.getInclination(0.0), 1.0e-9);

    riser = new Riser(Riser.RiserType.STEEP_WAVE, "Steep wave", feed());
    assertEquals(80.0, RiserConfiguration.fromRiser(riser).getCentreline().getInclination(0.0), 1.0e-9);
  }

  /** Every bend is a cell face, also when the cells are longer than a leg. */
  @ParameterizedTest
  @ValueSource(doubles = {0.1, 1.0, 100.0})
  void meshHasAFaceAtEveryBend(double cellLength) {
    RiserCentreline line = laboratoryRiser().getCentreline().withFlowline(19.81, -3.0);
    RiserCentreline.Mesh mesh = line.mesh(cellLength);
    double[] faces = mesh.getFaceArcLengths();

    for (double bend : line.getLegArcLengths()) {
      double nearest = Double.POSITIVE_INFINITY;
      for (double face : faces) {
        nearest = Math.min(nearest, Math.abs(face - bend));
      }
      assertEquals(0.0, nearest, 1.0e-12);
    }
    double total = 0.0;
    for (double length : mesh.getCellLengths()) {
      assertTrue(length > 0.0 && length <= cellLength * (1.0 + 1.0e-8));
      total += length;
    }
    assertEquals(line.getLength(), total, 1.0e-9);
    assertEquals(-19.81 * Math.sin(Math.toRadians(3.0)) + 12.6, mesh.getFaceElevations()[faces.length - 1], 1.0e-9);
    assertEquals(line.getHorizontalDistance(), mesh.getFaceHorizontalPositions()[faces.length - 1], 1.0e-9);
  }

  /** A vertical riser far from the inlet is accepted by the pipe in spite of rounding. */
  @Test
  void verticalRiserAfterALongFlowlineIsAccepted() {
    TwoFluidPipe pipe = new RiserConfiguration(RiserType.VERTICAL).setWaterDepth(123.4).createTwoFluidPipe("Long",
        feed(), 98765.4, -0.1, 333.3, 0.7);
    double[] elevations = pipe.getCellFaceElevationProfile();

    assertEquals(98765.4 + 123.4, pipe.getLength(), 1.0e-6);
    assertEquals(297 + 177, pipe.getNumberOfSections());
    assertEquals(123.4, elevations[elevations.length - 1] - elevations[297], 1.0e-9);
  }

  /** Points from another tool give straight legs, moved to start at the origin. */
  @Test
  void centrelineCanBeGivenAsPoints() {
    RiserCentreline line = RiserCentreline.fromPoints(new double[] {10.0, 13.0, 13.0},
        new double[] {-50.0, -46.0, 2.0});

    assertArrayEquals(new double[] {0.0, 5.0, 53.0}, line.getLegArcLengths(), 1.0e-12);
    assertEquals(3.0, line.getHorizontalPosition(20.0), 1.0e-12);
    assertEquals(19.0, line.getElevation(20.0), 1.0e-12);
    assertEquals(90.0, line.getInclination(5.0), 1.0e-12);
    assertEquals(2,
        RiserCentreline.fromPoints(new double[] {0.0, 1.0}, new double[] {0.0, 0.0}).mesh(5.0).getNumberOfCells());
  }

  /** Dimensions that give no such riser are refused with the reason. */
  @Test
  void impossibleShapesAreRefused() {
    assertRefused(laboratoryRiser().setSagDepth(5.0), "sag must be below the arch");
    assertRefused(laboratoryRiser().setSagDepth(13.0), "sag must be below the arch");
    assertRefused(laboratoryRiser().setArchRadius(1000.0), "too large");
    assertRefused(laboratoryRiser().setTopAngle(0.0), "Top angle");
    assertRefused(laboratoryRiser().setDepartureAngle(90.0), "Departure angle");
    assertRefused(laboratoryRiser().setDepartureAngle(Double.NaN), "Departure angle");
    assertRefused(laboratoryRiser().setWaterDepth(Double.NaN), "Water depth");
    assertRefused(new RiserConfiguration().setDepartureAngle(85.0), "steeper at the top");
    assertRefused(new RiserConfiguration(RiserType.LAZY_WAVE).setWaterDepth(12.0).setBuoyancyModuleLength(1.0e6),
        "too long");
    assertThrows(IllegalArgumentException.class, () -> laboratoryRiser().setArchDepth(-1.0));
    assertThrows(IllegalArgumentException.class, () -> laboratoryRiser().setArchRadius(0.0));
    assertThrows(IllegalArgumentException.class, () -> laboratoryRiser().setSagDepth(Double.NaN));
    assertThrows(UnsupportedOperationException.class,
        () -> new RiserConfiguration(RiserType.HYBRID_RISER).getCentreline());

    RiserCentreline line = laboratoryRiser().getCentreline();
    assertThrows(IllegalArgumentException.class, () -> line.mesh(0.0));
    assertThrows(IllegalArgumentException.class, () -> line.mesh(1.0e-9));
    assertThrows(IllegalArgumentException.class, () -> line.withFlowline(-1.0, 0.0));
    assertThrows(IllegalArgumentException.class, () -> line.withFlowline(10.0, 91.0));
    assertThrows(IllegalArgumentException.class, () -> line.getElevation(-0.1));
    assertThrows(IllegalArgumentException.class, () -> line.getElevation(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> line.getElevation(line.getLength() + 0.1));
    assertThrows(IllegalArgumentException.class, () -> RiserCentreline.fromPoints(new double[] {0.0}, new double[1]));
    assertThrows(IllegalArgumentException.class, () -> RiserCentreline.fromPoints(new double[2], new double[2]));
  }

  /**
   * Check that a configuration gives no centreline.
   *
   * @param config configuration with an impossible dimension
   * @param reason part of the expected message
   */
  private static void assertRefused(RiserConfiguration config, String reason) {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, config::getCentreline);
    assertTrue(error.getMessage().contains(reason), error.getMessage());
  }

  /** The correlation pipe gets the length and height of the S-riser. */
  @Test
  void correlationPipeGetsLengthAndHeight() {
    PipeBeggsAndBrills pipe = RiserConfiguration.createLazyS("S-riser", feed(), 12.6, 6.2, 0.5, 7.9);
    double length = laboratoryRiser().getCentreline().getLength();

    assertEquals(length, pipe.getLength(), 1.0e-9);
    assertEquals(12.6, pipe.getElevation(), 1.0e-9);
    assertEquals(length, laboratoryRiser().calculateRiserLength(), 1.0e-9);
    assertTrue(laboratoryRiser().getDescription().contains("Arch radius: 0.5 m"));
  }

  /**
   * The liquid rate of one solver step grows by over 30 % from 1 m to 0.5 m cells, and the average over 10 s by under
   * 10 %. Only the average is suitable for sizing a receiver or a valve.
   */
  @Test
  void averagedPeakLiquidRateDependsLessOnTheMesh() {
    double[] stepPeak = new double[2];
    double[] averagedPeak = new double[2];
    double[] cellLengths = {1.0, 0.5};
    for (int i = 0; i < cellLengths.length; i++) {
      TwoFluidPipe pipe = laboratoryRiser().createTwoFluidPipe("S-riser", feed(), 19.81, -3.0, cellLengths[i],
          cellLengths[i]);
      pipe.setRoughness(1.5e-6);
      pipe.setOutletPressure(1.01325, "bara");
      pipe.configureSevereSlugging(0.0784);
      pipe.run();
      pipe.runTransient(600.0, UUID.randomUUID());
      stepPeak[i] = pipe.analyzeSevereSlugging(100.0).maximumLiquidRateKgPerS();
      averagedPeak[i] = pipe.getSevereSluggingPeakLiquidRate(100.0, 10.0);
    }
    assertTrue(stepPeak[1] > 1.3 * stepPeak[0], stepPeak[0] + " " + stepPeak[1]);
    assertEquals(averagedPeak[0], averagedPeak[1], 0.10 * averagedPeak[0]);
  }

  /** A flowline and S-riser from the configuration runs in the severe-slugging mode, where it cycles. */
  @Test
  void sRiserCyclesInTheTwoFluidPipe() {
    TwoFluidPipe pipe = laboratoryRiser().createTwoFluidPipe("Flowline and S-riser", feed(), 19.81, -3.0, 1.0, 1.0);
    pipe.setRoughness(1.5e-6);
    pipe.setOutletPressure(1.01325, "bara");
    pipe.setSteadyStateMaxWallClockTime(Double.POSITIVE_INFINITY);
    pipe.configureSevereSlugging(0.0784);
    pipe.run();
    var screen = pipe.evaluateSevereSluggingSystem();
    assertEquals(Status.NOT_VALIDATED_MULTI_LIMB_RISER, screen.getStatus());
    assertEquals(2, screen.getRisingLimbCount());
    assertEquals(12.6, screen.getNetRiserHeightM(), 1.0e-6);
    assertEquals(6.4, screen.getFirstLimbHeightM(), 1.0e-6);
    assertFalse(screen.isApplicable());

    pipe.runTransient(600.0, UUID.randomUUID());
    var cycle = pipe.analyzeSevereSlugging(100.0);
    assertTrue(cycle.inletPressure().getMedianCyclePeakToPeak() > 50000.0);
    assertTrue(cycle.liquidBlowouts() >= 3);
  }

  /** The example of docs/process/equipment/pipelines.md works as written. */
  @Test
  void documentedExampleWorks() {
    Stream feed = feed();
    RiserConfiguration config = new RiserConfiguration(RiserConfiguration.RiserType.LAZY_S);
    config.setWaterDepth(12.6);
    config.setArchDepth(6.2);
    config.setArchRadius(0.5);
    config.setSagDepth(7.9);
    config.setTopAngle(10.0);
    config.setDepartureAngle(15.0);
    config.setInnerDiameter(0.0762);

    TwoFluidPipe pipe = config.createTwoFluidPipe("Flowline and S-riser", feed, 19.81, -3.0, 1.0, 1.0);

    RiserCentreline line = config.getCentreline().withFlowline(19.81, -3.0);
    RiserCentreline.Mesh mesh = line.mesh(1.0);
    double[] x = mesh.getFaceHorizontalPositions();
    double[] z = mesh.getFaceElevations();
    double[] arcLength = mesh.getFaceArcLengths();

    assertArrayEquals(z, pipe.getCellFaceElevationProfile());
    assertEquals(pipe.getNumberOfSections() + 1, x.length);
    assertEquals(pipe.getLength(), arcLength[arcLength.length - 1], 1.0e-9);
  }

  /** Without a flowline the number of sections sets the largest cell. */
  @Test
  void riserAloneUsesTheNumberOfSections() {
    TwoFluidPipe pipe = laboratoryRiser().setNumberOfSections(20).createTwoFluidPipe("Riser", feed());
    assertTrue(pipe.getNumberOfSections() >= 20 && pipe.getNumberOfSections() <= 25);
    assertEquals(0.0762, pipe.getDiameter());
    assertThrows(IllegalArgumentException.class,
        () -> laboratoryRiser().setNumberOfSections(1).createTwoFluidPipe("Riser", feed()));
  }
}

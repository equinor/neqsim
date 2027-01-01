package neqsim.process.equipment.pipeline.twophasepipe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.pipeline.twophasepipe.SevereSluggingSystemDiagnostic.Status;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Screening of an S-shaped riser on the same solved pipe that gives a sustained cycle in the transient. The case is
 * synthetic: nitrogen and a 220 g/mol oil surrogate in a 3 inch laboratory-scale line.
 *
 * @author NeqSim
 * @version 1.0
 */
class TwoFluidPipeMultiLimbRiserTest {
  /** Leg lengths in m: flowline, first limb, downward limb to the sag, second limb. */
  private static final double[] LEG_LENGTHS = {19.81, 6.5, 3.0, 8.0};
  /** Leg inclinations in degrees. */
  private static final double[] LEG_ANGLES = {-3.0, 80.0, -35.0, 82.0};
  private static final double TOTAL_LENGTH = 37.31;
  private static final double DIAMETER = 0.0762;
  private static final int CELLS = 37;

  /**
   * Interpolate the elevation of the S-riser centreline.
   *
   * @param position distance from the inlet in m
   * @return elevation relative to the inlet in m
   */
  private static double elevation(double position) {
    double remaining = position;
    double elevation = 0.0;
    for (int leg = 0; leg < LEG_LENGTHS.length; leg++) {
      double inLeg = Math.min(remaining, LEG_LENGTHS[leg]);
      elevation += inLeg * Math.sin(Math.toRadians(LEG_ANGLES[leg]));
      remaining -= inLeg;
    }
    return elevation;
  }

  /**
   * Build and solve the S-riser with a gas space upstream of the flowline.
   *
   * @param liquidVelocity superficial liquid velocity in m/s
   * @param gasVelocity superficial gas velocity at standard conditions in m/s
   * @return pipe initialized at steady state
   */
  private static TwoFluidPipe solvedSRiser(double liquidVelocity, double gasVelocity) {
    double area = Math.PI * DIAMETER * DIAMETER / 4.0;
    double gasRate = gasVelocity * area * 1.204;
    double oilRate = liquidVelocity * area * 856.0;
    var fluid = new SystemSrkEos(298.15, 2.3);
    fluid.addComponent("nitrogen", gasRate / 0.0280134);
    fluid.addTBPfraction("Oil", oilRate / 0.220, 0.220, 0.856);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("Feed", fluid);
    feed.setFlowRate(oilRate + gasRate, "kg/sec");
    feed.run();

    double[] lengths = new double[CELLS];
    double[] elevations = new double[CELLS + 1];
    for (int i = 0; i < CELLS; i++) {
      lengths[i] = TOTAL_LENGTH / CELLS;
      elevations[i + 1] = elevation((i + 1) * TOTAL_LENGTH / CELLS);
    }
    TwoFluidPipe pipe = new TwoFluidPipe("Flowline and S-riser", feed);
    pipe.setLength(TOTAL_LENGTH);
    pipe.setDiameter(DIAMETER);
    pipe.setRoughness(1.5e-6);
    pipe.setSectionLengths(lengths);
    pipe.setCellFaceElevationProfile(elevations);
    pipe.setOutletPressure(1.01325, "bara");
    pipe.setSteadyStateMaxWallClockTime(Double.POSITIVE_INFINITY);
    pipe.configureSevereSlugging(0.0784);
    pipe.run();
    return pipe;
  }

  /** At a low rate every metric points to severe slugging, and the transient on the same pipe cycles. */
  @Test
  void screenAndTransientPointTheSameWayAtLowRate() {
    TwoFluidPipe pipe = solvedSRiser(0.30, 0.50);
    var screen = pipe.evaluateSevereSluggingSystem();

    assertEquals(Status.NOT_VALIDATED_MULTI_LIMB_RISER, screen.getStatus());
    assertEquals(2, screen.getRisingLimbCount());
    assertEquals(12.6, screen.getNetRiserHeightM(), 0.2);
    assertEquals(6.4, screen.getFirstLimbHeightM(), 0.2);
    assertEquals(14.3, screen.getTotalRiseM(), 0.2);
    assertTrue(screen.getPressureMarginPa() < 0.0);
    assertTrue(screen.getPressureBuildUpRatio() < 1.0);
    assertTrue(screen.getFirstLimbPressureBuildUpRatio() < screen.getPressureBuildUpRatio());
    for (boolean marked : pipe.getSevereSlugPotentialProfile()) {
      assertFalse(marked, "Only a validated unstable verdict marks the riser base");
    }

    pipe.runTransient(600.0, UUID.randomUUID());
    var cycle = pipe.analyzeSevereSlugging(100.0);
    assertTrue(cycle.inletPressure().getMedianCyclePeakToPeak() > 50000.0);
    assertTrue(cycle.liquidBlowouts() >= 3);
  }

  /**
   * A 20 m level run from the riser top to the choke, in a 0.2 m line with 17 t/h of methane and decane. The automatic
   * and the indexed screen describe the S-riser before the run and say what they left out.
   */
  @Test
  void levelTopsideRunIsLeftOutOfTheScreen() {
    var fluid = new SystemSrkEos(303.15, 15.0);
    fluid.addComponent("methane", 0.47);
    fluid.addComponent("nC10", 0.53);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("Feed", fluid);
    feed.setFlowRate(17000.0, "kg/hr");
    feed.run();

    double[][] legs = {{1700.0, -29.75, 10}, {300.0, -5.25, 8}, {85.0, 60.0, 8}, {40.0, -15.0, 4}, {95.0, 75.0, 9},
        {20.0, 0.0, 2}};
    double[] lengths = new double[41];
    double[] elevations = new double[42];
    double totalLength = 0.0;
    int cell = 0;
    for (double[] leg : legs) {
      totalLength += leg[0];
      for (int i = 0; i < leg[2]; i++) {
        lengths[cell] = leg[0] / leg[2];
        elevations[cell + 1] = elevations[cell] + leg[1] / leg[2];
        cell++;
      }
    }
    TwoFluidPipe pipe = new TwoFluidPipe("S-riser with topside run", feed);
    pipe.setLength(totalLength);
    pipe.setDiameter(0.2);
    pipe.setSectionLengths(lengths);
    pipe.setCellFaceElevationProfile(elevations);
    pipe.setOutletPressure(10.0, "bara");
    pipe.setSteadyStateMaxWallClockTime(Double.POSITIVE_INFINITY);
    pipe.configureSevereSlugging(0.0);
    pipe.run();

    for (var screen : java.util.List.of(pipe.evaluateSevereSluggingSystem(), pipe.evaluateSevereSluggingSystem(18))) {
      assertEquals(Status.NOT_VALIDATED_MULTI_LIMB_RISER, screen.getStatus());
      assertEquals(2, screen.getRisingLimbCount());
      assertEquals(120.0, screen.getNetRiserHeightM(), 1.0e-6);
      assertEquals(1.5, screen.getPressureBuildUpRatio(), 0.05);
      assertEquals(2, screen.getTopsideSectionCount());
      assertEquals(20.0, screen.getTopsideLengthM(), 1.0e-9);
    }
  }

  /**
   * At the higher rate of the reported case the whole-riser values are close to their limits on the quiet side. Only
   * the first limb shows that the blockage can grow, which is why the screen does not return a verdict.
   */
  @Test
  void firstLimbIsReportedWhereTheWholeRiserIsNearTheLimit() {
    var screen = solvedSRiser(0.50, 1.00).evaluateSevereSluggingSystem();

    assertEquals(Status.NOT_VALIDATED_MULTI_LIMB_RISER, screen.getStatus());
    assertFalse(screen.isApplicable());
    assertTrue(screen.getPressureMarginPa() > 0.0);
    assertTrue(screen.getPressureBuildUpRatio() > 1.0);
    assertTrue(screen.getFirstLimbPressureBuildUpRatio() < 1.0);
    assertEquals(36.0, screen.getRiserFillingTimeSeconds(), 2.0);
  }
}

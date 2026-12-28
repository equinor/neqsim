package neqsim.process.equipment.subsea;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/**
 * Tests for MooringSystem class.
 *
 * @author esol
 * @version 1.0
 */
class MooringSystemTest {

  @Test
  void testChainCatenary() {
    MooringSystem ms = new MooringSystem("Test Chain Mooring");
    ms.setWaterDepth(265.0);
    ms.setNumberOfLines(3);
    ms.setLineType(MooringSystem.LineType.CHAIN);
    ms.setChainDiameter(0.127); // 127 mm
    ms.setChainGrade(4);
    ms.setDesignHorizontalForce(2500.0);
    ms.setDesignVerticalForce(500.0);
    ms.setAnchorRadius(800.0);
    ms.setFairleadDepth(15.0);
    ms.run();

    // T = H + w h: the weight of the hanging line counts, and the vertical force input is not used
    double expectedFairleadT = 2500.0 + ms.getLineWeightPerMeter() * 250.0;
    assertEquals(expectedFairleadT, ms.getFairleadTension(), 1.0e-6, "Fairlead tension should include line weight");

    // Line length should be positive and reasonable
    assertTrue(ms.getLineLength() > 0, "Line length must be positive");
    assertTrue(ms.getLineLength() > 250.0, "Line length should exceed water depth");

    // MBL check
    assertTrue(ms.getMinimumBreakingLoad() > 0, "Minimum breaking load must be positive");

    // Safety factor should be calculated
    assertTrue(ms.getBreakingStrengthSafetyFactor() > 0, "Safety factor must be positive");
  }

  @Test
  void testHybridChainPolyester() {
    MooringSystem ms = new MooringSystem("Hybrid Mooring");
    ms.setWaterDepth(265.0);
    ms.setNumberOfLines(3);
    ms.setLineType(MooringSystem.LineType.CHAIN_POLYESTER_CHAIN);
    ms.setChainDiameter(0.127);
    ms.setPolyesterDiameter(0.200);
    ms.setDesignHorizontalForce(2500.0);
    ms.setDesignVerticalForce(500.0);
    ms.setAnchorRadius(800.0);
    ms.setAnchorType(MooringSystem.AnchorType.SUCTION_PILE);
    ms.run();

    // Hybrid should have positive line length
    assertTrue(ms.getLineLength() > 0);

    // Total weight should be less than all-chain (polyester is lighter)
    MooringSystem chainOnly = new MooringSystem("All Chain");
    chainOnly.setWaterDepth(265.0);
    chainOnly.setNumberOfLines(3);
    chainOnly.setLineType(MooringSystem.LineType.CHAIN);
    chainOnly.setChainDiameter(0.127);
    chainOnly.setDesignHorizontalForce(2500.0);
    chainOnly.setDesignVerticalForce(500.0);
    chainOnly.setAnchorRadius(800.0);
    chainOnly.run();

    assertTrue(ms.getTotalWeight() < chainOnly.getTotalWeight(), "Hybrid mooring should be lighter than all-chain");
  }

  @Test
  void testSafetyFactorCheck() {
    MooringSystem ms = new MooringSystem("SF Check");
    ms.setWaterDepth(265.0);
    ms.setNumberOfLines(3);
    ms.setLineType(MooringSystem.LineType.CHAIN);
    ms.setChainDiameter(0.127);
    ms.setDesignHorizontalForce(2500.0);
    ms.setDesignVerticalForce(500.0);
    ms.setAnchorRadius(800.0);
    ms.setRequiredSafetyFactor(1.80);
    ms.run();

    // With 127mm R4 chain, SF should exceed 1.80 for moderate loads
    assertTrue(ms.getBreakingStrengthSafetyFactor() > 1.0, "Safety factor should exceed 1.0");
  }

  @Test
  void testCatenaryProfile() {
    MooringSystem ms = new MooringSystem("Profile Test");
    ms.setWaterDepth(265.0);
    ms.setNumberOfLines(3);
    ms.setLineType(MooringSystem.LineType.CHAIN);
    ms.setChainDiameter(0.127);
    ms.setDesignHorizontalForce(2500.0);
    ms.setDesignVerticalForce(500.0);
    ms.setAnchorRadius(800.0);
    ms.run();

    List<double[]> profile = ms.getCatenaryProfile(50);
    assertTrue(profile.size() > 0, "Profile should have points");

    double[] first = profile.get(0);
    assertEquals(0.0, first[0], 1.0e-9, "First X should be at fairlead");
    assertEquals(15.0, first[1], 1.0e-9, "First Z should be the fairlead depth");

    // Last point should be at seabed depth
    double[] last = profile.get(profile.size() - 1);
    assertEquals(265.0, last[1], 1.0, "Last Z should be at seabed");
  }

  @Test
  void testDesignResultsMap() {
    MooringSystem ms = new MooringSystem("Results Test");
    ms.setWaterDepth(265.0);
    ms.setNumberOfLines(3);
    ms.setLineType(MooringSystem.LineType.CHAIN_POLYESTER_CHAIN);
    ms.setChainDiameter(0.127);
    ms.run();

    Map<String, Object> results = ms.getDesignResults();
    assertTrue(results.containsKey("lineType"));
    assertTrue(results.containsKey("fairleadTension_kN"));
    assertTrue(results.containsKey("safetyFactor"));
    assertTrue(results.containsKey("estimatedCost_MNOK"));
    assertTrue(results.containsKey("bottomChainLength_m"));
    assertTrue(results.containsKey("polyesterLength_m"));
    assertEquals("Chain-Polyester-Chain", results.get("lineType"));
  }

  @Test
  void testRestoringForce() {
    MooringSystem ms = new MooringSystem("Restoring Test");
    ms.setWaterDepth(265.0);
    ms.setNumberOfLines(3);
    ms.setLineType(MooringSystem.LineType.CHAIN);
    ms.setChainDiameter(0.127);
    ms.setDesignHorizontalForce(2500.0);
    ms.setDesignVerticalForce(500.0);
    ms.setAnchorRadius(800.0);
    ms.run();

    assertTrue(ms.getRestoringStiffness() > 0, "Restoring stiffness should be positive");
    assertTrue(ms.getMaxOffset() > 0, "Max offset should be positive");
  }

  /**
   * Creates the chain mooring of the reference cases: three lines of 127 mm R4 chain and a fairlead at 15 m depth.
   *
   * @param waterDepth water depth [m]
   * @param anchorRadius distance from fairlead to anchor [m]
   * @param force horizontal force in the most loaded line [kN]
   * @return mooring that is not run yet
   */
  private static MooringSystem chainMooring(double waterDepth, double anchorRadius, double force) {
    MooringSystem mooring = new MooringSystem("chain");
    mooring.setLineType(MooringSystem.LineType.CHAIN);
    mooring.setNumberOfLines(3);
    mooring.setWaterDepth(waterDepth);
    mooring.setFairleadDepth(15.0);
    mooring.setChainDiameter(0.127);
    mooring.setDesignHorizontalForce(force);
    mooring.setAnchorRadius(anchorRadius);
    return mooring;
  }

  @Test
  void tensionIncludesTheWeightOfTheHangingLine() {
    double[][] cases = {{265.0, 1500.0, 3254.0, 4.60, 87.8}, {500.0, 2500.0, 3962.0, 3.77, 36.1},
        {1000.0, 3500.0, 5469.0, 2.73, 15.2}};
    for (double[] expected : cases) {
      MooringSystem mooring = chainMooring(expected[0], expected[1], 2500.0);
      mooring.run();
      assertEquals(expected[2], mooring.getFairleadTension(), 1.0);
      assertEquals(mooring.getFairleadTension(), mooring.getMaxLineTension(), 0.0);
      assertEquals(expected[3], mooring.getBreakingStrengthSafetyFactor(), 0.01);
      assertEquals(expected[4], mooring.getLineStiffness(), 0.1);
      assertEquals(2500.0, mooring.getAnchorTension(), 0.0);
      assertEquals(0.0, mooring.getAnchorVerticalForce(), 0.0);
      assertTrue(mooring.isVerticalForceSufficient());
      assertTrue(mooring.getMaxOffset() > 0.0 && mooring.getMaxOffset() < expected[0] - 15.0,
          "The offset can not be larger than the height of the fairlead");
    }
  }

  @Test
  void tooWeakLineInDeepWaterIsNotAccepted() {
    MooringSystem mooring = chainMooring(1000.0, 3500.0, 5500.0);
    mooring.run();
    assertEquals(1.77, mooring.getBreakingStrengthSafetyFactor(), 0.01);
    assertFalse(mooring.isSafetyFactorAdequate());
  }

  @Test
  void vesselOffsetAndOuterForceFollowFromPretension() {
    MooringSystem mooring = chainMooring(265.0, 1500.0, 2500.0);
    mooring.setNumberOfLines(1);
    mooring.setPretensionHorizontalForce(1000.0);
    mooring.run();
    // Own calculation: distance = length - s + a acosh(1 + h / a) at 1000 and 2500 kN
    double weight = mooring.getLineWeightPerMeter();
    double calm = freeDistanceMinusLength(1000.0 / weight, 250.0);
    double loaded = freeDistanceMinusLength(2500.0 / weight, 250.0);
    assertEquals(loaded - calm, mooring.getMaxOffset(), 1.0e-6);
    assertEquals(30.63, mooring.getMaxOffset(), 0.01);
    assertEquals(mooring.getLineStiffness(), mooring.getRestoringStiffness(), 0.0);
    assertEquals(2500.0, mooring.getDesignExternalForce(), 0.0);
    double offsetWithOneLine = mooring.getMaxOffset();

    mooring.setNumberOfLines(4);
    mooring.run();
    assertEquals(offsetWithOneLine, mooring.getMaxOffset(), 1.0e-9);
    assertTrue(mooring.getDesignExternalForce() < 2500.0, "The line on the other side pulls back");
    assertTrue(mooring.getDesignExternalForce() > 1500.0);

    // Without pretension the offset is the upper limit
    mooring.setPretensionHorizontalForce(Double.NaN);
    mooring.run();
    assertTrue(mooring.getMaxOffset() > offsetWithOneLine);
    assertEquals("upper limit, from slack lines", mooring.getDesignResults().get("maxOffsetBasis"));
  }

  /**
   * Horizontal distance of the hanging part minus its length.
   *
   * @param parameter horizontal force divided by weight per metre [m]
   * @param height height of the fairlead above the seabed [m]
   * @return difference [m], which is negative
   */
  private static double freeDistanceMinusLength(double parameter, double height) {
    double cosh = 1.0 + height / parameter;
    double root = Math.sqrt(cosh * cosh - 1.0);
    return parameter * Math.log(cosh + root) - parameter * root;
  }

  @Test
  void systemStiffnessIsTheDerivativeOfTheOuterForce() {
    // A slightly larger design force at the same line length moves the platform and the anchor radius a little
    int[] numbersOfLines = {1, 2, 3, 4, 8, 12};
    for (int lines : numbersOfLines) {
      MooringSystem before = chainMooring(265.0, 1500.0, 2500.0);
      before.setNumberOfLines(lines);
      before.setPretensionHorizontalForce(1000.0);
      before.run();
      double step = 0.01;
      double radius = 1500.0 + step / before.getLineStiffness();
      MooringSystem after = chainMooring(265.0, radius, 2500.0 + step);
      after.setNumberOfLines(lines);
      after.setPretensionHorizontalForce(1000.0);
      after.run();
      assertEquals(before.getLineLength(), after.getLineLength(), 1.0e-6);
      double numerical = (after.getDesignExternalForce() - before.getDesignExternalForce())
          / (after.getMaxOffset() - before.getMaxOffset());
      assertEquals(numerical, before.getRestoringStiffness(), 0.002 * numerical, lines + " lines");
    }
  }

  @Test
  void lineWithoutSeabedPartLiftsTheAnchor() {
    MooringSystem mooring = chainMooring(500.0, 700.0, 2500.0);
    mooring.run();
    assertEquals(0.0, mooring.getTouchdownLength(), 0.0);
    assertTrue(mooring.getAnchorVerticalForce() > 0.0);
    assertTrue(mooring.getLineLength() > Math.hypot(700.0, 485.0));

    // Independent check: follow the line from the anchor in small steps, using only the balance of forces
    int steps = 200000;
    double ds = mooring.getLineLength() / steps;
    double vertical = mooring.getAnchorVerticalForce() + 0.5 * mooring.getLineWeightPerMeter() * ds;
    double x = 0.0;
    double z = 0.0;
    for (int i = 0; i < steps; i++) {
      double tension = Math.hypot(2500.0, vertical);
      x += ds * 2500.0 / tension;
      z += ds * vertical / tension;
      vertical += mooring.getLineWeightPerMeter() * ds;
    }
    assertEquals(700.0, x, 1.0e-3);
    assertEquals(485.0, z, 1.0e-3);
    vertical -= 0.5 * mooring.getLineWeightPerMeter() * ds;
    assertEquals(Math.hypot(2500.0, vertical), mooring.getFairleadTension(), 1.0e-3);
    assertEquals(1.5 * mooring.getAnchorTension(), mooring.getRequiredAnchorCapacity(), 1.0e-6);
  }

  @Test
  void resultsAreContinuousWhenTheLineLeavesTheSeabed() {
    MooringSystem reference = chainMooring(500.0, 5000.0, 2500.0);
    reference.run();
    double limit = 5000.0 - reference.getTouchdownLength();
    MooringSystem resting = chainMooring(500.0, limit + 1.0e-4, 2500.0);
    MooringSystem lifted = chainMooring(500.0, limit - 1.0e-4, 2500.0);
    resting.run();
    lifted.run();
    assertTrue(resting.getTouchdownLength() > 0.0);
    assertEquals(0.0, lifted.getTouchdownLength(), 0.0);
    assertEquals(resting.getFairleadTension(), lifted.getFairleadTension(), 0.01);
    assertEquals(resting.getLineLength(), lifted.getLineLength(), 0.01);
    assertEquals(resting.getLineStiffness(), lifted.getLineStiffness(), 0.01);
    assertEquals(resting.getMaxOffset(), lifted.getMaxOffset(), 0.01);
  }

  @Test
  void catenaryStiffnessAgreesWithSmallMovement() {
    double[] distances = {700.0, 1500.0};
    for (double distance : distances) {
      CatenaryMooringLine line = CatenaryMooringLine.forDesignPoint(3.0, 485.0, 2500.0, distance);
      for (double force : new double[] {50.0, 500.0, 2500.0, 1.0e6}) {
        double step = force * 1.0e-4;
        double numerical = 2.0 * step / (line.getDistance(force + step) - line.getDistance(force - step));
        assertEquals(numerical, line.getStiffness(force), 1.0e-4 * numerical, "force " + force);
        assertEquals(force, line.getHorizontalForce(line.getDistance(force), 2.0e6), 1.0e-3 * force);
      }
      assertEquals(line.getLength() - 485.0, line.getDistance(0.0), 1.0e-9);
      assertEquals(0.0, line.getHorizontalForce(1.0, 2500.0), 0.0);
    }
  }

  @Test
  void profileGoesFromFairleadToAnchorWithoutJumps() {
    double[] radii = {700.0, 1500.0}; // without and with a part on the seabed
    for (double radius : radii) {
      MooringSystem mooring = chainMooring(500.0, radius, 2500.0);
      mooring.run();
      List<double[]> profile = mooring.getCatenaryProfile(2000);
      double length = 0.0;
      for (int i = 1; i < profile.size(); i++) {
        double[] point = profile.get(i);
        double[] previous = profile.get(i - 1);
        assertTrue(point[0] > previous[0], "The distance from the platform must grow");
        assertTrue(point[1] >= previous[1] - 1.0e-9, "The line must not rise again");
        length += Math.hypot(point[0] - previous[0], point[1] - previous[1]);
      }
      assertEquals(15.0, profile.get(0)[1], 1.0e-6);
      assertEquals(radius, profile.get(profile.size() - 1)[0], 1.0e-6);
      assertEquals(500.0, profile.get(profile.size() - 1)[1], 1.0e-6);
      assertEquals(mooring.getLineLength(), length, 0.01);
      assertThrows(IllegalArgumentException.class, () -> mooring.getCatenaryProfile(0));
    }
  }

  @Test
  void weightFollowsTheTypeOfLine() {
    MooringSystem mooring = chainMooring(1000.0, 3500.0, 2500.0);
    mooring.setNumberOfLines(1);
    mooring.run();
    double chain = mooring.getTotalWeight() / mooring.getLineLength();
    mooring.setLineType(MooringSystem.LineType.WIRE_ROPE);
    mooring.run();
    double wire = mooring.getTotalWeight() / mooring.getLineLength();
    mooring.setLineType(MooringSystem.LineType.POLYESTER);
    mooring.run();
    double polyester = mooring.getTotalWeight() / mooring.getLineLength();
    assertEquals(0.353, chain, 0.001);
    assertEquals(0.064, wire, 0.001);
    assertEquals(0.032, polyester, 0.001);
  }

  @Test
  void wireRopeUsesItsOwnDiameter() {
    MooringSystem mooring = chainMooring(1000.0, 3500.0, 1500.0);
    mooring.setLineType(MooringSystem.LineType.WIRE_ROPE);
    mooring.run();
    double weight = mooring.getLineWeightPerMeter();
    mooring.setWireRopeDiameter(0.0635);
    mooring.run();
    assertEquals(weight / 4.0, mooring.getLineWeightPerMeter(), 1.0e-9);
  }

  @Test
  void stretchControlledLinesDoNotReportStiffness() {
    MooringSystem mooring = chainMooring(265.0, 800.0, 2500.0);
    mooring.run();
    for (MooringSystem.LineType type : new MooringSystem.LineType[] {MooringSystem.LineType.POLYESTER,
        MooringSystem.LineType.CHAIN_POLYESTER_CHAIN}) {
      mooring.setLineType(type);
      mooring.setDesignVerticalForce(500.0);
      mooring.run();
      assertTrue(Double.isNaN(mooring.getRestoringStiffness()));
      assertTrue(Double.isNaN(mooring.getMaxOffset()));
      assertNull(mooring.getDesignResults().get("maxOffset_m"));
      assertFalse(mooring.isVerticalForceSufficient(), "500 kN does not carry the line");
      mooring.setDesignVerticalForce(1000.0);
      mooring.run();
      assertTrue(mooring.isVerticalForceSufficient());
      assertEquals(Math.hypot(2500.0, 1000.0), mooring.getFairleadTension(), 1.0e-6);
    }
  }

  @Test
  void inputThatCanNotDescribeAMooringIsRefused() {
    assertRefused(mooring -> mooring.setWaterDepth(10.0), "fairlead depth");
    assertRefused(mooring -> mooring.setWaterDepth(Double.NaN), "Water depth");
    assertRefused(mooring -> mooring.setFairleadDepth(-1.0), "fairlead depth");
    assertRefused(mooring -> mooring.setDesignHorizontalForce(0.0), "designHorizontalForce");
    assertRefused(mooring -> mooring.setAnchorRadius(-5.0), "anchorRadius");
    assertRefused(mooring -> mooring.setNumberOfLines(0), "Number of lines");
    assertRefused(mooring -> mooring.setChainDiameter(127.0), "metres");
    assertRefused(mooring -> mooring.setChainGrade(2), "grade");
    assertRefused(mooring -> mooring.setPretensionHorizontalForce(2500.0), "pretension");
    assertRefused(mooring -> mooring.setLineType(null), "Line type");
  }

  /**
   * Checks that a change of the reference mooring gives an error with a clear text.
   *
   * @param change change that makes the input invalid
   * @param text text that the message must contain
   */
  private static void assertRefused(Consumer<MooringSystem> change, String text) {
    MooringSystem mooring = chainMooring(265.0, 1500.0, 2500.0);
    change.accept(mooring);
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, mooring::run);
    assertTrue(error.getMessage().contains(text), error.getMessage());
  }
}

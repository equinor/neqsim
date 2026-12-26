package neqsim.documentation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import neqsim.process.equipment.subsea.MooringSystem;

/**
 * Runs the mooring example in docs/process/equipment/subsea_equipment.md and in the JavaDoc of MooringSystem.
 *
 * @author ESOL
 * @version 1.0
 */
class MooringSystemDocumentationTest {
  /** The example with its expected numbers. */
  @Test
  void chainMooringExample() {
    MooringSystem mooring = new MooringSystem("mooring");
    mooring.setLineType(MooringSystem.LineType.CHAIN);
    mooring.setNumberOfLines(3);
    mooring.setWaterDepth(265.0);
    mooring.setFairleadDepth(15.0);
    mooring.setChainDiameter(0.127);
    mooring.setAnchorRadius(1500.0);
    mooring.setDesignHorizontalForce(2500.0);
    mooring.setPretensionHorizontalForce(1000.0);
    mooring.run();

    assertEquals(3254.0, mooring.getFairleadTension(), 0.5);
    assertEquals(4.60, mooring.getBreakingStrengthSafetyFactor(), 0.005);
    assertEquals(30.6, mooring.getMaxOffset(), 0.05);
    assertEquals(1837.0, mooring.getDesignExternalForce(), 0.5);
    assertEquals(96.3, mooring.getRestoringStiffness(), 0.05);
    assertTrue(mooring.isVerticalForceSufficient());

    mooring.setPretensionHorizontalForce(Double.NaN);
    mooring.run();
    assertEquals(188.0, mooring.getMaxOffset(), 0.05);
  }

  /** The table with tension and safety factor against water depth. */
  @Test
  void waterDepthTable() {
    double[][] rows = {{265.0, 1500.0, 3254.0, 4.60}, {500.0, 2500.0, 3962.0, 3.77}, {1000.0, 3500.0, 5469.0, 2.73}};
    for (double[] row : rows) {
      MooringSystem mooring = new MooringSystem("mooring");
      mooring.setLineType(MooringSystem.LineType.CHAIN);
      mooring.setWaterDepth(row[0]);
      mooring.setAnchorRadius(row[1]);
      mooring.run();
      assertEquals(row[2], mooring.getFairleadTension(), 0.5);
      assertEquals(row[3], mooring.getBreakingStrengthSafetyFactor(), 0.006);
    }
  }
}

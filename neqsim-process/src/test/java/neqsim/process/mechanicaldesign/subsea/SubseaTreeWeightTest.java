package neqsim.process.mechanicaldesign.subsea;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.subsea.SubseaTree;
import neqsim.process.equipment.subsea.SubseaTree.PressureRating;
import neqsim.process.equipment.subsea.SubseaTree.TreeType;
import org.junit.jupiter.api.Test;

/**
 * Checks that a subsea tree has one weight, set by its pressure rating, in both the mechanical design and the cost
 * estimate.
 *
 * @author ESOL
 * @version 1.0
 */
class SubseaTreeWeightTest {
  /** Weight of a 10,000 psi, 5 in horizontal tree in tonnes. */
  private static final double BASE_TREE_WEIGHT = 22.0;

  /**
   * Creates a tree with an invented specification.
   *
   * @param rating pressure rating class
   * @param boreInches bore size in inches
   * @param type tree configuration
   * @return configured tree
   */
  private static SubseaTree createTree(PressureRating rating, double boreInches, TreeType type) {
    SubseaTree tree = new SubseaTree("XT-01");
    tree.setPressureRating(rating);
    tree.setBoreSizeInches(boreInches);
    tree.setTreeType(type);
    return tree;
  }

  /** The steel is set by the rating, so a lower design pressure must not make the tree lighter. */
  @Test
  void weightDoesNotDependOnDesignPressure() {
    for (double designPressure : new double[] {690.0, 517.0, 310.0, 100.0}) {
      SubseaTree tree = createTree(PressureRating.PR10000, 5.0, TreeType.HORIZONTAL);
      tree.setDesignPressure(designPressure);
      tree.getMechanicalDesign().calcDesign();
      assertEquals(BASE_TREE_WEIGHT, tree.getDryWeight(), 1e-10, "design pressure " + designPressure);
      assertEquals(BASE_TREE_WEIGHT * 0.87, tree.getSubmergedWeight(), 1e-10);
      assertEquals(1.5 * designPressure, tree.getMechanicalDesign().getTestPressure(), 1e-10);
    }
  }

  /** The weight at each rating is unchanged when the design pressure equals the rating. */
  @Test
  void weightScalesWithRating() {
    double[] expected = {11.0, 22.0, 32.9681159420, 43.9681159420};
    for (PressureRating rating : PressureRating.values()) {
      SubseaTree tree = createTree(rating, 5.0, TreeType.HORIZONTAL);
      tree.getMechanicalDesign().calcDesign();
      assertEquals(expected[rating.ordinal()], tree.getDryWeight(), 1e-8, rating.name());
    }
  }

  /** The cost estimate must lift the same weight as the mechanical design reports, for every tree. */
  @Test
  void costEstimatorUsesTheMechanicalDesignWeight() {
    for (PressureRating rating : PressureRating.values()) {
      for (TreeType type : TreeType.values()) {
        for (double bore : new double[] {5.0, 7.0}) {
          SubseaTree tree = createTree(rating, bore, type);
          tree.setDesignPressure(200.0);
          SubseaTreeMechanicalDesign design = tree.getMechanicalDesign();
          design.calcDesign();
          design.calculateCostEstimate();

          SubseaCostEstimator standalone = new SubseaCostEstimator();
          standalone.calculateTreeCost(rating.getPsi(), bore, tree.getWaterDepth(), type == TreeType.HORIZONTAL,
              type == TreeType.DUAL_BORE);
          String label = rating + " " + type + " " + bore;
          assertEquals(tree.getDryWeight(), standalone.getTreeDryWeight(), 1e-10, label);
          assertEquals(design.getVesselDays(), standalone.getVesselDays(), 1e-12, label);
          assertEquals(design.getTotalCostUSD(), standalone.getTotalCost(), 1e-6, label);
        }
      }
    }
  }

  /** Vessel time follows the documented rule: 1.3 x (3 days + weight / 100). */
  @Test
  void installationTimeFollowsTheTreeWeight() {
    SubseaCostEstimator estimator = new SubseaCostEstimator(SubseaCostEstimator.Region.GOM);
    estimator.calculateTreeCost(10000.0, 5.0, 350.0, true, false);
    assertEquals(BASE_TREE_WEIGHT, estimator.getTreeDryWeight(), 1e-12);
    assertEquals(1.3 * (3.0 + BASE_TREE_WEIGHT / 100.0), estimator.getVesselDays(), 1e-12);
    assertEquals(17250000.0, estimator.getEquipmentCost(), 1e-6);

    estimator.calculateTreeCost(10000.0, 5.0, 350.0, true, false, 40.0);
    assertEquals(40.0, estimator.getTreeDryWeight(), 1e-12);
    assertEquals(1.3 * 3.4, estimator.getVesselDays(), 1e-12);
    assertEquals(17250000.0, estimator.getEquipmentCost(), 1e-6);
  }

  /** The cost can be asked for before the design; the placeholder weight of a new tree must not be used. */
  @Test
  void costBeforeDesignUsesTheSameWeight() {
    SubseaTree tree = createTree(PressureRating.PR10000, 5.0, TreeType.HORIZONTAL);
    SubseaTreeMechanicalDesign design = tree.getMechanicalDesign();
    design.calculateCostEstimate();
    double vesselDaysBeforeDesign = design.getVesselDays();
    design.calcDesign();
    design.calculateCostEstimate();
    assertEquals(1.3 * 3.22, vesselDaysBeforeDesign, 1e-12);
    assertEquals(vesselDaysBeforeDesign, design.getVesselDays(), 1e-12);
  }

  /** A vendor weight entered after the design is used, and a changed rating is not mixed with an old weight. */
  @Test
  void vendorWeightIsUsedAndOldWeightIsNot() {
    SubseaTree tree = createTree(PressureRating.PR10000, 5.0, TreeType.HORIZONTAL);
    SubseaTreeMechanicalDesign design = tree.getMechanicalDesign();
    design.calcDesign();
    tree.setPressureRating(PressureRating.PR5000);
    design.calculateCostEstimate();
    assertEquals(1.3 * 3.11, design.getVesselDays(), 1e-12);

    tree.setDryWeight(45.0);
    design.calculateCostEstimate();
    assertEquals(1.3 * 3.45, design.getVesselDays(), 1e-12);
  }

  /** A pressure between two classes is built in the next class, as the cost bands already assume. */
  @Test
  void pressureBetweenClassesUsesTheNextClass() {
    SubseaCostEstimator estimator = new SubseaCostEstimator();
    estimator.calculateTreeCost(7500.0, 5.0, 350.0, true, false);
    assertEquals(BASE_TREE_WEIGHT, estimator.getTreeDryWeight(), 1e-12);
    estimator.calculateTreeCost(25000.0, 5.0, 350.0, true, false);
    assertEquals(20.0 * 1.1 * 1379.0 / 690.0 * 1.25, estimator.getTreeDryWeight(), 1e-10);
  }

  /** Invalid input is refused instead of giving a NaN or free tree. */
  @Test
  void invalidInputIsRefused() {
    SubseaCostEstimator estimator = new SubseaCostEstimator();
    for (double invalid : new double[] {0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> estimator.calculateTreeCost(invalid, 5.0, 350.0, true, false));
      assertThrows(IllegalArgumentException.class,
          () -> estimator.calculateTreeCost(10000.0, invalid, 350.0, true, false));
      assertThrows(IllegalArgumentException.class,
          () -> estimator.calculateTreeCost(10000.0, 5.0, 350.0, true, false, invalid));
    }
  }

  /** A design pressure above the rating no longer adds weight, so the report must say that it is not covered. */
  @Test
  void reportShowsWhetherTheRatingCoversTheDesignPressure() {
    SubseaTree tree = createTree(PressureRating.PR5000, 5.0, TreeType.VERTICAL);
    tree.getMechanicalDesign().calcDesign();
    assertTrue(designParameters(tree).get("designPressureWithinRating").getAsBoolean());
    assertEquals(345.0, designParameters(tree).get("pressureRatingBar").getAsDouble(), 0.0);

    tree.setDesignPressure(500.0);
    tree.getMechanicalDesign().calcDesign();
    assertEquals(10.0, tree.getDryWeight(), 1e-10);
    assertFalse(designParameters(tree).get("designPressureWithinRating").getAsBoolean());
  }

  /**
   * Reads the design parameters from the JSON report.
   *
   * @param tree tree with a completed design
   * @return design parameter object
   */
  private static JsonObject designParameters(SubseaTree tree) {
    return JsonParser.parseString(tree.getMechanicalDesign().toJson()).getAsJsonObject()
        .getAsJsonObject("designParameters");
  }
}

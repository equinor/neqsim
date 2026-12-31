package neqsim.process.mechanicaldesign;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import neqsim.process.costestimation.UnitCostEstimateBaseClass;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.subsea.SubseaJumper;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests that a mechanical design, its cost estimate and its design standards can be hashed and printed.
 *
 * <p>
 * The cost estimate and each design standard hold a reference back to the owning design. Hashing that owner by value
 * recursed without end and raised a stack overflow from {@code hashCode()}, {@code toString()} and hash collections.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class MechanicalDesignHashCodeTest {
  /**
   * Create a calculated jumper design on a small gas stream.
   *
   * @param name equipment name
   * @return calculated mechanical design
   */
  private MechanicalDesign jumperDesign(String name) {
    SystemInterface gas = new SystemSrkEos(313.15, 100.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    Stream feed = new Stream(name + " feed", gas);
    feed.setFlowRate(10.0, "kg/sec");
    feed.run();
    SubseaJumper jumper = new SubseaJumper(name, feed);
    jumper.initMechanicalDesign();
    MechanicalDesign design = jumper.getMechanicalDesign();
    design.calcDesign();
    return design;
  }

  /** Hashing and printing the design and its back-referencing members must terminate. */
  @Test
  void designCostEstimateAndStandardsCanBeHashedAndPrinted() {
    MechanicalDesign design = jumperDesign("jumper");
    UnitCostEstimateBaseClass costEstimate = design.getCostEstimate();

    assertEquals(design.hashCode(), design.hashCode());
    assertEquals(costEstimate.hashCode(), costEstimate.hashCode());
    assertNotNull(costEstimate.toString());
    assertNotNull(design.getDesignStandard().toString());
    Set<Object> set = new HashSet<Object>();
    set.add(design);
    set.add(costEstimate);
    assertTrue(set.contains(design));
    assertTrue(set.contains(costEstimate));
    assertEquals(design, design);
    assertEquals(costEstimate, costEstimate);
  }

  /** The estimate of one design is not the estimate of another design. */
  @Test
  void costEstimatesOfDifferentDesignsAreNotEqual() {
    MechanicalDesign first = jumperDesign("first jumper");
    MechanicalDesign second = jumperDesign("second jumper");

    assertNotEquals(first.getCostEstimate(), second.getCostEstimate());
  }
}

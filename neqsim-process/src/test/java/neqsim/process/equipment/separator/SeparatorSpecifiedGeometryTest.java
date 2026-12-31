package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.commons.lang3.SerializationUtils;
import org.junit.jupiter.api.Test;
import neqsim.NeqSimTest;
import neqsim.process.costestimation.equipmentlist.EquipmentList;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks that a separator knows whether its dimensions were given, defaulted or calculated (Colab #974).
 *
 * @author NeqSim development team
 * @version 1.0
 */
class SeparatorSpecifiedGeometryTest extends NeqSimTest {
  /**
   * Solves an invented gas and oil feed.
   *
   * @return solved stream
   */
  private static Stream feed() {
    SystemSrkEos fluid = new SystemSrkEos(313.15, 30.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("n-decane", 0.15);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(100000.0, "kg/hr");
    feed.run();
    return feed;
  }

  /**
   * Checks the origin of both dimensions.
   *
   * @param diameter expected origin of the diameter, true for given
   * @param length expected origin of the length, true for given
   * @param vessel vessel to check
   */
  private static void assertGiven(boolean diameter, boolean length, Separator vessel) {
    assertEquals(diameter, vessel.isInternalDiameterSpecified(), "diameter");
    assertEquals(length, vessel.isSeparatorLengthSpecified(), "length");
  }

  /** Constructor and builder defaults are not given, also when they equal a given value in size. */
  @Test
  void separatesDefaultsFromGivenValues() {
    Separator vessel = new Separator("V-1", feed());
    assertGiven(false, false, vessel);
    vessel.setInternalDiameter(1.0);
    assertGiven(true, false, vessel);
    vessel.setSeparatorLength(5.0);
    assertGiven(true, true, vessel);
    vessel.initMechanicalDesign();
    assertGiven(true, true, vessel);
    assertGiven(true, true, SerializationUtils.clone(vessel));
    assertGiven(false, false, Separator.builder("V-2").build());
    assertGiven(true, false, Separator.builder("V-3").diameter(2.0).build());
    vessel.setInternalDiameter(Double.NaN);
    assertFalse(vessel.isInternalDiameterSpecified());
  }

  /** Sizing replaces a given size, while a design for the given geometry keeps it. */
  @Test
  void followsSizingCalculations() {
    Separator vessel = new Separator("V-1", feed());
    vessel.setInternalDiameter(2.4);
    vessel.setSeparatorLength(12.0);
    vessel.run();
    vessel.getMechanicalDesign().calcDesignForSpecifiedGeometry();
    vessel.getMechanicalDesign().setDesign();
    assertGiven(true, true, vessel);
    vessel.getMechanicalDesign().calcDesign();
    assertGiven(false, false, vessel);
    vessel.getMechanicalDesign().setDesign();
    assertGiven(false, false, vessel);

    vessel.setInternalDiameter(2.4);
    vessel.autoSize(1.2);
    assertGiven(false, false, vessel);
    vessel.setSeparatorLength(12.0);
    vessel.sizeFromFlow(1.2);
    assertGiven(false, true, vessel);
  }

  /** A size set on the mechanical design is the size of the vessel, so it counts as given. */
  @Test
  void recognisesASizeSetOnTheMechanicalDesign() {
    Separator vessel = new Separator("V-1", feed());
    vessel.getMechanicalDesign().setInnerDiameter(2.4);
    assertGiven(true, false, vessel);
    vessel.getMechanicalDesign().setTantanLength(12.0);
    assertGiven(true, true, vessel);
    vessel.initMechanicalDesign();
    assertGiven(true, true, vessel);
    vessel.run();
    vessel.getMechanicalDesign().calcDesign();
    assertGiven(false, false, vessel);
    vessel.initMechanicalDesign();
    assertGiven(false, false, vessel);
  }

  /** The gas scrubber has its own design class with the same rule. */
  @Test
  void followsScrubberSizing() {
    GasScrubber scrubber = new GasScrubber("V-1", feed());
    scrubber.setInternalDiameter(3.1);
    scrubber.setSeparatorLength(7.0);
    scrubber.run();
    assertGiven(true, true, scrubber);
    scrubber.getMechanicalDesign().calcDesign();
    scrubber.getMechanicalDesign().setDesign();
    assertGiven(false, false, scrubber);
  }

  /** An equipment list sizes the vessel and puts the model back, including the origin of its size. */
  @Test
  void survivesAnEquipmentList() {
    Stream feed = feed();
    Separator given = new Separator("V-1", feed);
    given.setInternalDiameter(2.4);
    given.setSeparatorLength(12.0);
    Separator defaulted = new Separator("V-2", given.getGasOutStream());
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(given);
    process.add(defaulted);
    process.run();
    assertTrue(new EquipmentList(process).getItems().size() >= 2);
    assertEquals(2.4, given.getInternalDiameter(), 0.0);
    assertGiven(true, true, given);
    assertGiven(false, false, defaulted);
  }
}

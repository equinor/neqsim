package neqsim.process.mechanicaldesign;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.capacity.SubseaEquipmentCapacityStrategy;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.subsea.FlexiblePipe;
import neqsim.process.equipment.subsea.SubseaTree;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests the design ratings and sand handling constraints derived from the mechanical design.
 *
 * @author neqsim
 * @version 1.0
 */
class SurfDesignCapacityConstraintTest {
  private static final String EROSION = "design erosion rate";
  private static final String VELOCITY = "design erosional velocity";
  private static final String TRANSPORT = "design sand transport velocity";

  /**
   * Creates a gas-condensate feed.
   *
   * @param kgPerHour mass rate in kg/hr
   * @return run stream
   */
  private static Stream feed(double kgPerHour) {
    SystemInterface fluid = new SystemSrkEos(313.15, 80.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("nC10", 0.1);
    fluid.setMixingRule("classic");
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(kgPerHour, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Gives every sand input to a mechanical design.
   *
   * @param design design to configure
   */
  private static void giveSandInputs(MechanicalDesign design) {
    design.setSandContentPpmW(20.0);
    design.setMaxDesignErosionRate(0.1);
    design.setMaxDesignErosionalCFactor(100.0);
    design.setMinDesignSandTransportVelocity(1.0);
  }

  /**
   * Gets the utilization of one constraint.
   *
   * @param unit equipment
   * @param name constraint name
   * @return utilization fraction
   */
  private static double utilization(ProcessEquipmentInterface unit, String name) {
    return unit.getCapacityConstraints().get(name).getUtilization();
  }

  /** No input gives no constraint, also not from the default ratings of a flexible pipe. */
  @Test
  void noInputGivesNoConstraint() {
    FlexiblePipe riser = new FlexiblePipe("riser", feed(20000.0));
    riser.run();
    assertEquals(0, riser.applyMechanicalDesignCapacityConstraints());
    // Sand without an allowable rate, and an allowable rate without sand, give nothing.
    riser.getMechanicalDesign().setSandRateKgPerS(0.01);
    assertEquals(0, riser.applyMechanicalDesignCapacityConstraints());
  }

  /** Utilization changes with rate. */
  @Test
  void flexibleRiserUtilizationFollowsRate() {
    Stream inlet = feed(20000.0);
    FlexiblePipe riser = new FlexiblePipe("riser", inlet);
    riser.setDesignPressure(100.0);
    riser.setDesignTemperature(90.0);
    riser.run();
    giveSandInputs(riser.getMechanicalDesign());
    assertEquals(5, riser.applyMechanicalDesignCapacityConstraints());
    double erosionLow = utilization(riser, EROSION);
    double velocityLow = utilization(riser, VELOCITY);
    double transportLow = utilization(riser, TRANSPORT);
    assertTrue(erosionLow > 0.0);
    assertEquals(0.8, utilization(riser, "design pressure"), 1e-6);
    assertEquals(40.0 / 90.0, utilization(riser, "design temperature"), 1e-3);

    inlet.setFlowRate(60000.0, "kg/hr");
    inlet.run();
    riser.run();
    assertTrue(utilization(riser, EROSION) > 3.0 * erosionLow);
    assertTrue(utilization(riser, VELOCITY) > 2.0 * velocityLow);
    assertTrue(utilization(riser, TRANSPORT) < 0.5 * transportLow);
    assertTrue(riser.getMaxUtilization() >= utilization(riser, EROSION));
  }

  /** The C-factor is on the US customary basis. */
  @Test
  void erosionalVelocityUsesUsBasedCFactor() {
    Stream inlet = feed(20000.0);
    FlexiblePipe riser = new FlexiblePipe("riser", inlet);
    riser.run();
    riser.getMechanicalDesign().setMaxDesignErosionalCFactor(100.0);
    riser.applyMechanicalDesignCapacityConstraints();
    SystemInterface fluid = inlet.getFluid();
    fluid.initProperties();
    double area = Math.PI / 4.0 * Math.pow(riser.getInnerDiameterInches() * 0.0254, 2);
    double density = fluid.getDensity("kg/m3");
    double velocity = 20000.0 / 3600.0 / density / area;
    // API RP 14E: V [ft/s] = C / sqrt(rho [lb/ft3]).
    double limit = 100.0 / Math.sqrt(density / 16.018463) * 0.3048;
    assertEquals(velocity / limit, utilization(riser, VELOCITY), 0.05 * velocity / limit);
  }

  /** Pipes keep their built-in constraints when design constraints are applied first. */
  @Test
  void pipesKeepBuiltInConstraints() {
    Stream inlet = feed(20000.0);
    PipeBeggsAndBrills flowline = new PipeBeggsAndBrills("flowline", inlet);
    flowline.setDiameter(0.2);
    flowline.setLength(1000.0);
    flowline.setElevation(0.0);
    flowline.run();
    flowline.initMechanicalDesign();
    giveSandInputs(flowline.getMechanicalDesign());
    flowline.getMechanicalDesign().setErosionBendRadiusRatio(5.0);
    flowline.applyMechanicalDesignCapacityConstraints();
    assertTrue(flowline.getCapacityConstraints().containsKey("velocity"));
    assertTrue(utilization(flowline, EROSION) > 0.0);
    assertTrue(utilization(flowline, VELOCITY) > 0.0);
    assertTrue(flowline.getCapacityConstraints().get(TRANSPORT).getCurrentValue() > 0.0);

    AdiabaticPipe pipe = new AdiabaticPipe("pipe", inlet);
    pipe.setDiameter(0.2);
    pipe.setLength(100.0);
    pipe.run();
    pipe.initMechanicalDesign();
    giveSandInputs(pipe.getMechanicalDesign());
    pipe.applyMechanicalDesignCapacityConstraints();
    assertTrue(pipe.getCapacityConstraints().containsKey("velocity"));
    assertTrue(utilization(pipe, EROSION) > 0.0);
  }

  /** A choke needs geometry before erosion is reported. */
  @Test
  void chokeNeedsGeometryForErosion() {
    ThrottlingValve choke = new ThrottlingValve("choke", feed(20000.0));
    choke.setOutletPressure(50.0);
    choke.run();
    choke.initMechanicalDesign();
    giveSandInputs(choke.getMechanicalDesign());
    choke.getMechanicalDesign().setErosionFlowDiameter(0.15);
    choke.applyMechanicalDesignCapacityConstraints();
    assertFalse(choke.getCapacityConstraints().containsKey(EROSION));
    choke.getMechanicalDesign().setErosionChokeGallery(0.1, 0.02, 0.05);
    choke.applyMechanicalDesignCapacityConstraints();
    assertTrue(utilization(choke, EROSION) > 0.0);
  }

  /** A declared design pressure that is exceeded is a hard limit. */
  @Test
  void exceededDesignPressureIsAHardLimit() {
    FlexiblePipe riser = new FlexiblePipe("riser", feed(20000.0));
    riser.setDesignPressure(70.0);
    riser.run();
    riser.applyMechanicalDesignCapacityConstraints();
    assertTrue(riser.isHardLimitExceeded());
    assertEquals(80.0 / 70.0, riser.getMaxUtilization(), 1e-6);
  }

  /** The subsea tree strategy reads live values. */
  @Test
  void subseaTreeChokeOpeningIsAFraction() {
    SubseaTree tree = new SubseaTree("tree", feed(20000.0));
    tree.setChokeOpening(40.0);
    CapacityConstraint opening = new SubseaEquipmentCapacityStrategy().getConstraints(tree).get("chokeOpening");
    assertEquals(0.5, opening.getUtilization(), 1e-9);
    CapacityConstraint pressure = new SubseaEquipmentCapacityStrategy().getConstraints(tree).get("designPressure");
    assertEquals(80.0 / tree.getDesignPressure(), pressure.getUtilization(), 1e-6);
  }

  /** Looking for design limits on equipment without any must not block transient snapshots. */
  @Test
  void readingAbsentLimitsLeavesTransientStateCovered() {
    Stream feed = feed(20000.0);
    Separator separator = new Separator("separator", feed);
    separator.run();
    assertNull(feed.getTransientStateCoverageIssue());
    assertNull(separator.getTransientStateCoverageIssue());

    assertEquals(0, feed.applyMechanicalDesignCapacityConstraints());
    assertEquals(0, separator.applyMechanicalDesignCapacityConstraints());

    assertFalse(feed.hasDesignConditions());
    assertNull(feed.getTransientStateCoverageIssue());
    assertNull(separator.getTransientStateCoverageIssue());
  }
}

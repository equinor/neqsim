package neqsim.process.equipment.subsea;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.subsea.FlexiblePipeMechanicalDesign;
import neqsim.process.mechanicaldesign.subsea.PLETMechanicalDesign;
import neqsim.process.mechanicaldesign.subsea.SubseaJumperMechanicalDesign;
import neqsim.process.mechanicaldesign.subsea.SubseaManifoldMechanicalDesign;
import neqsim.process.mechanicaldesign.subsea.SubseaTreeMechanicalDesign;
import neqsim.process.mechanicaldesign.subsea.UmbilicalMechanicalDesign;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Covers the equipment chain used by {@code examples/subsea-equipment-design/design.py}: wellstream, Christmas trees,
 * well jumpers, cluster manifold, export jumper, PLET, flowline, flexible riser and control umbilical, each with its
 * mechanical design and cost estimate.
 *
 * @author ESOL
 */
public class SubseaTiebackDesignExampleTest {
  private static final double WATER_DEPTH_M = 350.0;
  private static final double DESIGN_PRESSURE_BARA = 310.0;
  private static final double WELL_RATE_KG_H = 55000.0;

  /**
   * Create the synthetic wellstream fluid of the example.
   *
   * @return SRK fluid at wellhead conditions
   */
  private SystemInterface createFluid() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 85.0, 180.0);
    fluid.addComponent("nitrogen", 0.5);
    fluid.addComponent("CO2", 1.5);
    fluid.addComponent("methane", 62.0);
    fluid.addComponent("ethane", 8.0);
    fluid.addComponent("propane", 5.0);
    fluid.addComponent("n-butane", 3.0);
    fluid.addComponent("n-pentane", 2.0);
    fluid.addComponent("n-hexane", 2.0);
    fluid.addComponent("n-heptane", 6.0);
    fluid.addComponent("n-octane", 5.0);
    fluid.addComponent("nC10", 5.0);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * The gathering system, export path and umbilical run, size and cost as the example expects.
   */
  @Test
  public void testTiebackChainRunsSizesAndCosts() {
    String[] wells = new String[] {"A-1", "A-2"};
    ProcessSystem process = new ProcessSystem("Subsea tie-back");

    SubseaManifold manifold = new SubseaManifold("Manifold M-1", wells.length);
    manifold.setManifoldType(SubseaManifold.ManifoldType.PRODUCTION_TEST);
    manifold.setWaterDepth(WATER_DEPTH_M);
    manifold.setDesignPressure(DESIGN_PRESSURE_BARA);
    manifold.setProductionHeaderSizeInches(10.0);
    manifold.setTestHeaderSizeInches(6.0);

    SubseaTree firstTree = null;
    SubseaJumper firstJumper = null;
    for (int i = 0; i < wells.length; i++) {
      Stream wellstream = new Stream("Well " + wells[i], createFluid());
      wellstream.setFlowRate(WELL_RATE_KG_H, "kg/hr");
      wellstream.setTemperature(85.0, "C");
      wellstream.setPressure(180.0, "bara");
      process.add(wellstream);

      SubseaTree tree = new SubseaTree("XT " + wells[i], wellstream);
      tree.setTreeType(SubseaTree.TreeType.HORIZONTAL);
      tree.setPressureRating(SubseaTree.PressureRating.PR10000);
      tree.setWaterDepth(WATER_DEPTH_M);
      tree.setDesignPressure(DESIGN_PRESSURE_BARA);
      tree.setBoreSizeInches(5.125);
      process.add(tree);

      SubseaJumper jumper = SubseaJumper.createRigidMShape("Jumper " + wells[i], tree.getOutletStream(), 40.0);
      jumper.setHorizontalSpan(26.0);
      jumper.setVerticalRise(6.0);
      jumper.setWaterDepth(WATER_DEPTH_M);
      jumper.setDesignPressure(DESIGN_PRESSURE_BARA);
      jumper.setNominalBoreInches(6.0);
      jumper.setOuterDiameterInches(6.625);
      jumper.setMaterialGrade("X65");
      process.add(jumper);

      manifold.addWellStream(jumper.getOutletStream(), wells[i]);
      manifold.routeToProduction(wells[i]);
      if (i == 0) {
        firstTree = tree;
        firstJumper = jumper;
      }
    }
    process.add(manifold);

    // The manifold publishes its production header on the first run and keeps that stream object.
    assertNull(manifold.getProductionStream());
    process.run();
    StreamInterface header = manifold.getProductionStream();
    assertNotNull(header);
    assertEquals(wells.length * WELL_RATE_KG_H, header.getFlowRate("kg/hr"), 1.0);

    SubseaJumper exportJumper = SubseaJumper.createRigidMShape("Export jumper", header, 46.0);
    exportJumper.setWaterDepth(WATER_DEPTH_M);
    exportJumper.setDesignPressure(DESIGN_PRESSURE_BARA);
    exportJumper.setNominalBoreInches(10.0);
    exportJumper.setOuterDiameterInches(10.75);
    exportJumper.setMaterialGrade("X65");
    process.add(exportJumper);

    PLET plet = new PLET("Flowline PLET", exportJumper.getOutletStream());
    plet.setWaterDepth(WATER_DEPTH_M);
    plet.setDesignPressure(DESIGN_PRESSURE_BARA);
    plet.setNominalBoreInches(10.0);
    plet.setConnectionType(PLET.ConnectionType.VERTICAL_HUB);
    plet.setStructureType(PLET.StructureType.GRAVITY_BASE);
    process.add(plet);

    PipeBeggsAndBrills flowline = new PipeBeggsAndBrills("Production flowline", plet.getOutletStream());
    flowline.setLength(4200.0);
    flowline.setElevation(0.0);
    flowline.setDiameter(0.254);
    flowline.setPipeWallRoughness(4.5e-5);
    flowline.setNumberOfIncrements(20);
    process.add(flowline);

    FlexiblePipe riser = new FlexiblePipe("Production riser", flowline.getOutletStream());
    riser.setPipeType(FlexiblePipe.PipeType.UNBONDED);
    riser.setApplication(FlexiblePipe.Application.DYNAMIC_RISER);
    riser.setRiserConfiguration(FlexiblePipe.RiserConfiguration.LAZY_WAVE);
    riser.setInnerDiameterInches(10.0);
    riser.setLength(620.0);
    riser.setWaterDepth(WATER_DEPTH_M);
    riser.setDesignPressure(DESIGN_PRESSURE_BARA);
    process.add(riser);

    process.run();

    assertSame(header, manifold.getProductionStream());
    double manifoldPressure = header.getPressure("bara");
    double flowlineOutletPressure = flowline.getOutletStream().getPressure("bara");
    double riserTopPressure = riser.getOutletStream().getPressure("bara");
    assertTrue(manifoldPressure < 180.0);
    assertTrue(flowlineOutletPressure < plet.getOutletStream().getPressure("bara"));
    assertTrue(riserTopPressure < flowlineOutletPressure);
    assertEquals(wells.length * WELL_RATE_KG_H, riser.getOutletStream().getFlowRate("kg/hr"), 1.0);

    firstTree.initMechanicalDesign();
    SubseaTreeMechanicalDesign treeDesign = (SubseaTreeMechanicalDesign) firstTree.getMechanicalDesign();
    treeDesign.readDesignSpecifications();
    treeDesign.calcDesign();
    treeDesign.calculateCostEstimate();
    assertTrue(treeDesign.getBoreWallThickness() > 0.0);
    assertTrue(treeDesign.getTestPressure() > DESIGN_PRESSURE_BARA);
    assertTrue(treeDesign.getTotalCostUSD() > 0.0);
    assertTrue(firstTree.getTreeHeight() > 0.0 && firstTree.getTreeDiameter() > 0.0);

    firstJumper.initMechanicalDesign();
    SubseaJumperMechanicalDesign jumperDesign = (SubseaJumperMechanicalDesign) firstJumper.getMechanicalDesign();
    jumperDesign.readDesignSpecifications();
    jumperDesign.calcDesign();
    jumperDesign.calculateCostEstimate();
    assertTrue(jumperDesign.getRequiredWallThickness() > 0.0);
    assertTrue(jumperDesign.getUnityCheck() > 0.0 && jumperDesign.getUnityCheck() < 1.0);
    assertTrue(jumperDesign.getTotalCostUSD() > 0.0);

    manifold.initMechanicalDesign();
    SubseaManifoldMechanicalDesign manifoldDesign = (SubseaManifoldMechanicalDesign) manifold.getMechanicalDesign();
    manifoldDesign.readDesignSpecifications();
    manifoldDesign.calcDesign();
    manifoldDesign.calculateCostEstimate();
    assertTrue(manifoldDesign.getProductionHeaderWallThickness() > manifoldDesign.getTestHeaderWallThickness());
    assertTrue(manifold.getStructureLength() > manifold.getStructureWidth());
    assertTrue(manifoldDesign.getTotalCostUSD() > 0.0);

    plet.initMechanicalDesign();
    PLETMechanicalDesign pletDesign = (PLETMechanicalDesign) plet.getMechanicalDesign();
    pletDesign.readDesignSpecifications();
    pletDesign.calcDesign();
    pletDesign.calculateCostEstimate();
    assertTrue(pletDesign.getHubWallThickness() > 0.0);
    assertTrue(pletDesign.getRequiredMudmatArea() > 0.0);
    assertTrue(pletDesign.getTotalCostUSD() > 0.0);

    riser.initMechanicalDesign();
    FlexiblePipeMechanicalDesign riserDesign = (FlexiblePipeMechanicalDesign) riser.getMechanicalDesign();
    riserDesign.readDesignSpecifications();
    riserDesign.calcDesign();
    riserDesign.calculateCostEstimate();
    assertTrue(riserDesign.getRequiredBurstPressure() > DESIGN_PRESSURE_BARA);
    assertTrue(riserDesign.getCalculatedMBR() > 0.0);
    assertTrue(riserDesign.getTotalCostUSD() > 0.0);

    Umbilical umbilical = new Umbilical("Control umbilical");
    umbilical.setLength(4600.0);
    umbilical.setWaterDepth(WATER_DEPTH_M);
    umbilical.addHydraulicLine("HP supply A", 12.7, 690.0);
    umbilical.addHydraulicLine("LP supply A", 12.7, 345.0);
    umbilical.addChemicalLine("MEG", 25.4, 345.0);
    umbilical.addElectricalCable("Power and signal A", 4, 1000.0);
    umbilical.addFiberOptic("Fibre", 12);
    umbilical.run();
    umbilical.initMechanicalDesign();
    UmbilicalMechanicalDesign umbilicalDesign = (UmbilicalMechanicalDesign) umbilical.getMechanicalDesign();
    umbilicalDesign.readDesignSpecifications();
    umbilicalDesign.calcDesign();
    umbilicalDesign.calculateCostEstimate();
    assertTrue(umbilical.getOverallDiameterMm() > 25.4);
    assertTrue(umbilicalDesign.getHydraulicTubeWallThickness() > 0.0);
    assertTrue(umbilicalDesign.getTotalCostUSD() > 0.0);
  }

  /**
   * A well routed to the test header leaves the production header, and the umbilical accepts the element signatures
   * shown in the SURF equipment guide.
   */
  @Test
  public void testManifoldTestRoutingAndUmbilicalElements() {
    String[] wells = new String[] {"W-1", "W-2", "W-3"};
    SubseaManifold manifold = new SubseaManifold("Field Manifold");
    manifold.setManifoldType(SubseaManifold.ManifoldType.PRODUCTION_TEST);
    manifold.setNumberOfSlots(6);
    manifold.setProductionHeaderSizeInches(12.0);
    manifold.setTestHeaderSizeInches(6.0);
    for (int i = 0; i < wells.length; i++) {
      Stream wellstream = new Stream("Well " + wells[i], createFluid());
      wellstream.setFlowRate(WELL_RATE_KG_H, "kg/hr");
      wellstream.run();
      SubseaTree tree = new SubseaTree("XT " + wells[i], wellstream);
      tree.setChokeOpening(80.0);
      tree.run();
      manifold.addWellStream(tree.getOutletStream(), wells[i]);
    }
    manifold.routeToProduction("W-1");
    manifold.routeToProduction("W-2");
    manifold.routeToTest("W-3");
    manifold.run();

    assertEquals(6, manifold.getNumberOfSlots());
    assertEquals(2.0 * WELL_RATE_KG_H, manifold.getProductionStream().getFlowRate("kg/hr"), 1.0);
    assertEquals(WELL_RATE_KG_H, manifold.getTestStream().getFlowRate("kg/hr"), 1.0);

    Umbilical umbilical = new Umbilical("Field Umbilical");
    umbilical.setLength(15000.0);
    umbilical.setWaterDepth(450.0);
    umbilical.addHydraulicLine("HP Supply", 12.7, 517.0);
    umbilical.addHydraulicLine("LP Supply", 9.525, 345.0);
    umbilical.addChemicalLine("MEG Injection", 25.4, 207.0);
    umbilical.addElectricalCable("Power", 3, 6600.0, 35.0);
    umbilical.addElectricalCable("Signal", 4, 500.0);
    umbilical.addFiberOptic("Communication", 12);
    umbilical.run();
    assertEquals(2, umbilical.getHydraulicLineCount());
    assertEquals(1, umbilical.getChemicalLineCount());
    assertEquals(2, umbilical.getElectricalCableCount());
    assertEquals(1, umbilical.getFiberOpticCount());
  }
}

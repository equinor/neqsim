package neqsim.process.mechanicaldesign;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.separator.Hydrocyclone;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.mechanicaldesign.watertreatment.HydrocycloneMechanicalDesign;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/**
 * Checks liner and housing selection on the legacy separator-package hydrocyclone model.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class HydrocycloneLinerSizingTest {
  /**
   * The selected liner rating bounds the modelled pressure differential and free-gas fraction; active line-up uses
   * actual oil plus water rate at the feed flange.
   */
  @Test
  void linerCountUsesQualifiedLiquidDuty() {
    SystemInterface fluid = new SystemSrkCPAstatoil(310.0, 10.0);
    fluid.addComponent("methane", 0.01);
    fluid.addComponent("n-heptane", 0.02);
    fluid.addComponent("water", 0.97);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("Produced water", fluid);
    feed.setFlowRate(11000.0, "kg/hr");
    feed.run();
    Hydrocyclone unit = new Hydrocyclone("HC", feed);
    HydrocycloneMechanicalDesign design = unit.getMechanicalDesign();
    unit.run();
    assertThrows(IllegalStateException.class, design::calcDesign);
    design.setLinerDesignBasis(35.0, 2.0, 8.0, 0.025, 4, 1);
    assertThrows(IllegalStateException.class, design::calcDesign);
    design.setLinerDesignBasis(35.0, 2.0, 3.0, 0.025, 4, 1);
    design.setMaxFreeGasVolumeFraction(0.95);
    unit.initMechanicalDesign();
    assertSame(design, unit.getMechanicalDesign());
    design.calcDesign();
    SystemInterface mixed = unit.getCycloneFeed().getFluid();
    double predictedLiners = Math
        .ceil((mixed.getPhase("oil").getFlowRate("m3/hr") + mixed.getPhase("aqueous").getFlowRate("m3/hr")) / 2.0);
    assertEquals((int) predictedLiners, design.getHydrocycloneDesignSummary().get("totalActiveLiners"));
    assertEquals((int) Math.ceil((predictedLiners + 1.0) / 4.0), design.getNumberOfVessels());
    assertEquals((10.0 - 1.01325) * 1.1, design.getDesignPressureBarg(), 1e-8);
    assertTrue(design.getInletNozzleIdMm() > 0.0 && design.getVesselWallThicknessMm() > 0.0);
    assertTrue(design.getWeightTotal() > 0.0 && design.getInnerDiameter() > 0.0);
    unit.autoSize(1.5);
    assertTrue(unit.isAutoSized());
    int marginedCount = ((Number) design.getHydrocycloneDesignSummary().get("totalActiveLiners")).intValue();
    assertTrue(marginedCount > predictedLiners);
    unit.sizeFromFlow(1.5);
    assertEquals(marginedCount, design.getHydrocycloneDesignSummary().get("totalActiveLiners"));
  }
}

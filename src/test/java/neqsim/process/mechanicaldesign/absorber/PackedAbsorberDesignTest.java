package neqsim.process.mechanicaldesign.absorber;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.absorber.SimpleAmineRegenerator;
import neqsim.process.equipment.absorber.SimpleTEGAbsorber;
import neqsim.process.equipment.absorber.WaterStripperColumn;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks physical stage grouping, real phase properties, pressure shell and cost scope.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PackedAbsorberDesignTest {
  /**
   * Solves gas and liquid products from a wet hydrocarbon feed.
   *
   * @param name stage name
   * @param flow total kg/h
   * @return operating two-phase separator
   */
  private Separator stage(String name, double flow) {
    SystemSrkEos fluid = new SystemSrkEos(293.15, 30.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("n-decane", 0.10);
    fluid.setMixingRule("classic");
    Stream feed = new Stream(name + " inlet", fluid);
    feed.setFlowRate(flow, "kg/hr");
    feed.run();
    Separator stage = new Separator(name, feed);
    stage.run();
    return stage;
  }

  /** Three equilibrium stages form one shell; all simultaneous loads contribute to its limiting diameter. */
  @Test
  void groupedTowerSizesTheLimitingSectionAndUsesThePhysicalShellForCost() {
    Separator a = stage("Lower", 12000.0);
    Separator b = stage("Peak", 36000.0);
    Separator c = stage("Upper", 16000.0);
    double modelDiameter = b.getInternalDiameter();
    AbsorberMechanicalDesign design = AbsorberMechanicalDesign.forEquilibriumStages(Arrays.asList(a, b, c));
    design.configurePacking("Mellapak-250Y", 0.6, 0.70, 2.0);
    design.setMinimumDesignPressureBarg(65.0);
    design.setCorrosionAllowance(2.0);
    design.calcDesign();
    assertEquals(1.8, design.getPackingHeight(), 1.e-8);
    assertEquals(3.8, design.getTantanLength(), 1.e-8);
    assertEquals("Peak", design.getGoverningStage());
    assertTrue(design.getFloodingPercent() > 0 && design.getFloodingPercent() <= 70.0);
    assertTrue(design.getPackedBedPressureDropPa() > 0.0);
    assertEquals(design.getInnerDiameter() + 2.0 * design.getWallThickness(), design.getOuterDiameter(), 1.e-12);
    assertTrue(design.getWeightTotal() > design.getWeigthVesselShell());
    assertEquals(65.0, design.getMaxDesignPressure("barg"), 1.e-8);
    assertEquals(modelDiameter, b.getInternalDiameter(), 0.0);
    assertThrows(UnsupportedOperationException.class, design::setDesign);
    design.calculateCostEstimate();
    assertTrue(design.getCostEstimate().getPurchasedEquipmentCost() > 0);
    assertTrue(design.toJson().contains("designFlood_percent"));
    double thickness = design.getWallThickness();
    double initialWeight = design.getWeightTotal();
    design.setMinimumDesignPressureBarg(130.0);
    design.calcDesign();
    assertTrue(design.getWallThickness() > thickness);
    assertTrue(design.getWeightTotal() > initialWeight);
    assertEquals(3.8, design.getTantanLength(), 1.e-8);
  }

  /** A one-equation regenerator needs explicit internal steam and liquid loads and a mass-transfer height. */
  @Test
  void lumpedRegeneratorRequiresInternalBoilupAndBedHeight() {
    SimpleAmineRegenerator regenerator = new SimpleAmineRegenerator("Regenerator");
    AbsorberMechanicalDesign design = regenerator.getMechanicalDesign();
    assertThrows(IllegalStateException.class, design::calcDesign);
    Separator source = stage("Hydraulic loads", 16000);
    design.configureRegeneratorLoads(source.getGasOutStream(), source.getLiquidOutStream(), 7.0);
    design.calcDesign();
    assertEquals(7.0, design.getPackingHeight(), 1e-10);
    assertEquals(9.0, design.getTantanLength(), 1e-10);
    assertSame(design, regenerator.getMechanicalDesign());
  }

  /** Standard absorber and water-stripper entry points preserve project configuration and reject incomplete loads. */
  @Test
  void standaloneDesignPersistsAndRejectsUnsolvedConditions() {
    SimpleTEGAbsorber absorber = new SimpleTEGAbsorber("TEG");
    AbsorberMechanicalDesign design = absorber.getMechanicalDesign();
    design.configurePacking("Mellapak-250Y", 0.75, 0.65, 1.5);
    absorber.initMechanicalDesign();
    assertSame(design, absorber.getMechanicalDesign());
    assertThrows(IllegalStateException.class, absorber::autoSize);
    assertFalse(absorber.isAutoSized());
    WaterStripperColumn stripper = new WaterStripperColumn("Stripping tower");
    assertSame(stripper.getMechanicalDesign(), stripper.getMechanicalDesign());
    assertThrows(IllegalArgumentException.class, () -> design.setDesignFlowFactor(0.5));
    assertThrows(IllegalArgumentException.class, () -> design.configurePacking("Mellapak-250Y", 1.0, 1.1, 1.0));
    assertThrows(IllegalArgumentException.class,
        () -> AbsorberMechanicalDesign.forEquilibriumStages(Collections.<Separator>emptyList()));
    assertThrows(IllegalArgumentException.class,
        () -> AbsorberMechanicalDesign.forEquilibriumStages(Arrays.asList(absorber, absorber)));
  }
}

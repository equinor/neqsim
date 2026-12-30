package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonParser;

/** Repeated reads and input changes on the 24 inch example in EvenSol/NeqSim-Colab issue 588. */
class PipeQuantityRefreshTest {
  /**
   * Creates the X65 screening case before the wall change.
   *
   * @return pipe with no corrosion allowance and a 15.9 mm wall
   */
  private PipeMechanicalDesignCalculator pipe() {
    PipeMechanicalDesignCalculator pipe = new PipeMechanicalDesignCalculator(0.6096, 10.0, 50.0);
    pipe.setCorrosionAllowance(0.0);
    pipe.setNominalWallThickness(0.0159);
    return pipe;
  }

  /** The annular steel area is circumference at the mean diameter times wall thickness. */
  @Test
  void reportsAndGettersUseTheNewWallIndependently() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.calculateWeightsAndAreas();
    pipe.setNominalWallThickness(25.4, "mm");
    double steel = Math.PI * (0.6096 - 0.0254) * 0.0254 * 7850.0;
    assertEquals(steel, JsonParser.parseString(pipe.toJson()).getAsJsonObject().getAsJsonObject("weightAndBuoyancy")
        .get("steelWeight_kgm").getAsDouble(), 1e-10);
    pipe.setSteelDensity(7900.0);
    assertEquals(steel * 7900.0 / 7850.0, pipe.getSteelWeightPerMeter(), 1e-10);
    pipe.setNominalWallThickness(0.0159);
    pipe.setSteelDensity(7850.0);
    assertEquals(232.80039, JsonParser.parseString(pipe.toCompactJson()).getAsJsonObject()
        .getAsJsonObject("weightAndBuoyancy").get("steelWeight_kgm").getAsDouble(), 1e-5);
  }

  /** Retain the fluid density while both the internal and displaced cross sections change. */
  @Test
  void submergedMassUsesTheLastContentsAndCurrentLayers() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.calculateSubmergedWeight(800.0);
    pipe.setOuterDiameter(0.508);
    pipe.setNominalWallThickness(0.02);
    pipe.setCoatingThickness(0.003);
    pipe.setInsulationThickness(0.01);
    pipe.setConcreteCoatingThickness(0.03);
    pipe.setPipelineLength(120.0);
    double dry = Math.PI * (0.488 * 0.02 * 7850 + 0.511 * 0.003 * 950 + 0.524 * 0.01 * 80 + 0.564 * 0.03 * 3040);
    double content = Math.PI * 0.234 * 0.234 * 800;
    double buoyancy = Math.PI * 0.297 * 0.297 * 1025;
    assertEquals(dry + content - buoyancy, pipe.getSubmergedWeightPerMeter(), 1e-9);
    assertEquals(120 * dry, pipe.getTotalPipelineWeight(), 1e-8);
    assertEquals(120 * Math.PI * 0.508, pipe.getTotalExternalSurfaceArea(), 1e-10);
    pipe.calculateSubmergedWeight(0.0);
    pipe.setConcreteCoatingThickness(0.0);
    double lighter = dry - Math.PI * 0.564 * 0.03 * 3040;
    assertEquals(lighter - Math.PI * 0.267 * 0.267 * 1025, pipe.getSubmergedWeightPerMeter(), 1e-9);
    assertEquals(0.0, ((Map<?, ?>) pipe.toMap().get("weightAndBuoyancy")).get("contentWeight_kgm"));
  }

  /** The automatic wall changes with design pressure without an explicit wall calculation. */
  @Test
  void computedWallTracksPressureAndUnrequestedCasesStayUnset() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.setNominalWallThickness(0.0);
    pipe.calculateWeightsAndAreas();
    double initial = pipe.getSteelWeightPerMeter();
    pipe.setDesignPressure(20.0);
    assertTrue(pipe.getSteelWeightPerMeter() > initial);
    assertEquals(0.0, pipe.getSubmergedWeightPerMeter());
    assertEquals(0.0, pipe.getTotalProjectCost());
    assertEquals(0.0, pipe.getTotalLaborManhours());
  }

  /** Compare a modified estimate with a new one, including the user-specified support load case. */
  @Test
  void quantityChangesReachCostLaborAndBillOfMaterials() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.calculateProjectCost();
    pipe.calculateLaborManhours();
    pipe.calculateSupportSpacing(0.0001);
    pipe.calculateExpansionLoopLength(45.0, "U-loop");
    pipe.setPipelineLength(460.0);
    pipe.setNominalWallThickness(0.0254);
    pipe.setSteelPricePerKg(2.75);
    PipeMechanicalDesignCalculator fresh = pipe();
    fresh.setPipelineLength(460.0);
    fresh.setNominalWallThickness(0.0254);
    fresh.setSteelPricePerKg(2.75);
    fresh.calculateExpansionLoopLength(45.0, "U-loop");
    double spacing = fresh.calculateSupportSpacing(0.0001);
    assertEquals(spacing, pipe.getSupportSpacing(), 1e-12);
    assertEquals(38, pipe.getNumberOfJoints());
    assertEquals(37, pipe.getNumberOfFieldWelds());
    assertEquals(fresh.calculateProjectCost(), pipe.getTotalProjectCost(), 1e-6);
    assertEquals(fresh.calculateLaborManhours(), pipe.getTotalLaborManhours(), 1e-6);
    assertEquals(spacing, pipe.getSupportSpacing(), 1e-12);
    assertEquals(fresh.toMap(), pipe.toMap());
    pipe.setSteelPricePerKg(3.0);
    Map<String, Object> line = pipe.generateBillOfMaterials().get(0);
    assertEquals(3.0 * pipe.getTotalPipelineWeight(), (double) line.get("totalCost_USD"), 1e-6);
    assertEquals(spacing, pipe.getSupportSpacing(), 1e-12);
  }

  /** Changing installation must drop automatic onshore supports without overriding a manual flange selection. */
  @Test
  void changingInstallationUpdatesPreviouslyRequestedCases() {
    PipeMechanicalDesignCalculator pipe = pipe();
    pipe.calculateProjectCost();
    assertTrue(pipe.getNumberOfSupports() > 0);
    pipe.setInstallationMethod("S-lay");
    pipe.setWaterDepth(50.0);
    pipe.calculateExternalPressure();
    pipe.calculateAllowableSpanLength(2.0);
    pipe.setWaterDepth(200.0);
    pipe.setOuterDiameter(508.0, "mm");
    pipe.setDesignPressure(15.0);
    assertEquals(0, pipe.getNumberOfSupports());
    assertEquals(900, pipe.getFlangeClass());
    pipe.setFlangeClass(1500);
    Map<String, Object> report = pipe.toMap();
    assertEquals(1500, ((Map<?, ?>) report.get("flangesAndConnections")).get("flangeClass"));
    Map<?, ?> details = (Map<?, ?>) report.get("detailedDesignResults");
    assertEquals(1025 * 9.81 * 200 / 1e6, (double) details.get("externalPressure_MPa"), 1e-12);
    assertEquals(pipe.calculateAllowableSpanLength(2.0), (double) details.get("allowableSpanLength_m"), 1e-12);
    pipe.setPipelineLength(0.0);
    assertEquals(0, pipe.getNumberOfFieldWelds());
    assertEquals(0.0, pipe.getTotalPipelineWeight(), 1e-12);
  }
}

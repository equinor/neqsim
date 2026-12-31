package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Tests for HydrogenPipelineDesign class.
 */
public class HydrogenPipelineDesignTest extends neqsim.NeqSimTest {

  @Test
  public void testWallThicknessCalculation() {
    HydrogenPipelineDesign design = new HydrogenPipelineDesign(null);
    design.setOuterDiameter(0.508); // 20 inch
    design.setDesignPressure(100.0);
    design.setDesignTemperature(60.0);
    design.setMaterialGrade("X52");
    design.setHydrogenMoleFraction(1.0);
    design.setDesignFactor(0.50);
    design.setCorrosionAllowance(1.0);
    design.calcDesign();

    double wt = design.getRequiredWallThickness();
    assertTrue(wt > 5.0, "Wall thickness should be > 5 mm for pure H2 at 100 bar");
    assertTrue(wt < 50.0, "Wall thickness should be reasonable");
  }

  @Test
  public void testMaterialCompatibility() {
    // X52 should be compatible
    HydrogenPipelineDesign design = new HydrogenPipelineDesign(null);
    design.setMaterialGrade("X52");
    design.setHydrogenMoleFraction(1.0);
    design.setDesignPressure(100.0);
    design.calcDesign();
    assertTrue(design.isMaterialCompatible(), "X52 should be compatible with H2");

    // X70 should NOT be compatible
    HydrogenPipelineDesign designX70 = new HydrogenPipelineDesign(null);
    designX70.setMaterialGrade("X70");
    designX70.setHydrogenMoleFraction(1.0);
    designX70.setDesignPressure(100.0);
    designX70.calcDesign();
    assertFalse(designX70.isMaterialCompatible(), "X70 should NOT be compatible with H2");
  }

  @Test
  public void testHydrogenDeratingFactor() {
    HydrogenPipelineDesign design = new HydrogenPipelineDesign(null);
    design.setHydrogenMoleFraction(1.0);
    design.setMaterialGrade("X42");
    design.setDesignPressure(100.0);
    design.calcDesign();
    assertEquals(1.0, design.getHydrogenDeratingFactor(), 0.01);

    design.setMaterialGrade("X65");
    design.calcDesign();
    assertEquals(0.776, design.getHydrogenDeratingFactor(), 1e-9);
  }

  /**
   * Creates a 20 inch pipe with design factor 0.5 and 1 mm corrosion allowance.
   *
   * @param grade material grade
   * @param hydrogen hydrogen mole fraction
   * @param pressure design pressure in bara
   * @return calculated design
   */
  private static HydrogenPipelineDesign design(String grade, double hydrogen, double pressure) {
    HydrogenPipelineDesign design = new HydrogenPipelineDesign(null);
    design.setOuterDiameter(0.508);
    design.setMaterialGrade(grade);
    design.setHydrogenMoleFraction(hydrogen);
    design.setDesignPressure(pressure);
    design.calcDesign();
    return design;
  }

  @ParameterizedTest
  @CsvSource({"X52, 1000, 1.0", "X52, 2000, 1.0", "X52, 2200, 0.954", "X52, 2600, 0.867", "X52, 3000, 0.780",
      "X60, 2000, 0.874", "X60, 2200, 0.834", "X60, 3000, 0.682", "X65, 2000, 0.776", "X70, 2200, 0.742",
      "X65, 3000, 0.606", "X80, 1000, 0.694", "X80, 2200, 0.662", "X80, 3000, 0.542"})
  void factorFollowsTheTable(String grade, double pressurePsig, double factor) {
    double pressure = pressurePsig / 14.503774 + 1.01325;
    assertEquals(factor, design(grade, 1.0, pressure).getHydrogenDeratingFactor(), 1e-6);
    // A blend has the same factor.
    assertEquals(factor, design(grade, 0.2, pressure).getHydrogenDeratingFactor(), 1e-6);
  }

  @ParameterizedTest
  @CsvSource({"X65, 0.2, 100, 15.6", "X65, 1.0, 100, 15.6", "X52, 1.0, 200, 35.9", "X60, 1.0, 100, 15.0",
      "X52, 1.0, 100, 15.2"})
  void wallThicknessFollowsTheTable(String grade, double hydrogen, double pressure, double thickness) {
    assertEquals(thickness, design(grade, hydrogen, pressure).getRequiredWallThickness(), 0.012 * thickness);
  }

  /** The strength limit is for hydrogen, so it starts at 0.1 bar hydrogen (NeqSim-Colab issue 1096). */
  @ParameterizedTest
  @CsvSource({"X70, 0.0, true", "X80, 0.0, true", "X80, 0.0009, true", "X80, 0.0011, false", "X70, 0.05, false",
      "X70, 1.0, false", "X52, 1.0, true"})
  void strengthLimitNeedsHydrogen(String grade, double hydrogenFraction, boolean compatible) {
    assertEquals(compatible, design(grade, hydrogenFraction, 100.0).isMaterialCompatible());
  }

  @ParameterizedTest
  @CsvSource({"X80, 552", "API 5L X65, 448", "x65, 448", "API 5L X52M PSL2, 358"})
  void gradeIsFoundInTheText(String grade, double strength) {
    assertEquals(strength, design(grade, 1.0, 50.0).getSmys(), 0.0);
  }

  @Test
  void impossibleInputIsRefused() {
    assertThrows(IllegalArgumentException.class, () -> new HydrogenPipelineDesign(null).setMaterialGrade("X100"));
    assertThrows(IllegalArgumentException.class, () -> design("X52", 20.0, 100.0));
    assertThrows(IllegalArgumentException.class, () -> design("X52", 1.0, -10.0));
    assertFalse(design("X52", 1.0, 250.0).isMaterialCompatible(), "above the pressure range of the table");
  }

  @Test
  void hotPipeNeedsAThickerWall() {
    HydrogenPipelineDesign hot = design("X52", 1.0, 100.0);
    double cold = hot.getRequiredWallThickness() - 1.0;
    hot.setDesignTemperature((400.0 - 32.0) / 1.8);
    hot.calcDesign();
    assertEquals(cold / 0.900, hot.getRequiredWallThickness() - 1.0, 1e-6);
    hot.setDesignTemperature(300.0);
    assertThrows(IllegalArgumentException.class, hot::calcDesign);
  }

  @Test
  void permeationFollowsTheHydrogenPartialPressure() {
    HydrogenPipelineDesign pure = design("X52", 1.0, 100.0);
    // 1.0e-13 mol/(m s Pa^0.5) at 60 °C, 100 bar and the wall of the pipe
    assertEquals(1.03e-13 * Math.sqrt(100.0e5) / (pure.getRequiredWallThickness() / 1000.0), pure.getPermeationRate(),
        0.02 * pure.getPermeationRate());
    HydrogenPipelineDesign quarter = design("X52", 0.25, 100.0);
    assertEquals(0.5 * pure.getPermeationRate(), quarter.getPermeationRate(), 1e-9 * pure.getPermeationRate());
  }

  @Test
  public void testPermeationRate() {
    HydrogenPipelineDesign design = new HydrogenPipelineDesign(null);
    design.setOuterDiameter(0.508);
    design.setMaterialGrade("X52");
    design.setDesignPressure(100.0);
    design.setHydrogenMoleFraction(1.0);
    design.calcDesign();

    double permeation = design.getPermeationRate();
    assertTrue(permeation > 0, "Permeation through steel should be > 0");
    assertTrue(permeation < 1e-5, "Permeation should be small");
  }

  @Test
  public void testDesignResults() {
    HydrogenPipelineDesign design = new HydrogenPipelineDesign(null);
    design.setOuterDiameter(0.508);
    design.setDesignPressure(100.0);
    design.setDesignTemperature(60.0);
    design.setMaterialGrade("X52");
    design.setHydrogenMoleFraction(1.0);
    design.calcDesign();

    Map<String, Object> results = design.getDesignResults();
    assertTrue(results.containsKey("requiredWallThickness_mm"));
    assertTrue(results.containsKey("designStandard"));
    assertEquals("ASME B31.12", results.get("designStandard"));
  }
}

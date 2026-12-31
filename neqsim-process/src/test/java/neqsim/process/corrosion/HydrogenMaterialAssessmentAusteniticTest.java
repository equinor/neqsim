package neqsim.process.corrosion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests of austenitic stainless steel and of the order of the overall risk in {@link HydrogenMaterialAssessment}
 * (NeqSim-Colab issue 1096).
 *
 * @author ESOL
 * @version 1.0
 */
class HydrogenMaterialAssessmentAusteniticTest {
  /** Risk levels from the lowest to the highest. */
  private static final List<String> LEVELS = Arrays.asList("Low", "Medium", "High", "Very High");

  /**
   * Prepares a material in pure hydrogen at 40 °C, with PWHT.
   *
   * @param grade material grade
   * @param pressure hydrogen pressure in bar
   * @return assessment that is not evaluated yet
   */
  private static HydrogenMaterialAssessment inHydrogen(String grade, double pressure) {
    HydrogenMaterialAssessment assessment = new HydrogenMaterialAssessment();
    assessment.setTotalPressureBar(pressure);
    assessment.setH2MoleFractionGas(1.0);
    assessment.setDesignTemperatureC(40.0);
    assessment.setMaxOperatingTemperatureC(60.0);
    assessment.setMaterialGrade(grade);
    assessment.setPwhtApplied(true);
    return assessment;
  }

  /**
   * Tells whether one of the warnings has a text.
   *
   * @param assessment evaluated assessment
   * @param text text to look for
   * @return true when it is found
   */
  private static boolean warns(HydrogenMaterialAssessment assessment, String text) {
    return assessment.getWarnings().stream().anyMatch(warning -> warning.contains(text));
  }

  /** The case of the issue: 180 bar and cyclic service. */
  @Test
  void type316IsNotRatedAsCarbonSteel() {
    HydrogenMaterialAssessment assessment = inHydrogen("316L", 180.0);
    assessment.setCyclicService(true);
    assessment.evaluate();
    assertEquals("Medium", assessment.getHydrogenEmbrittlementRisk());
    assertEquals("Medium", assessment.getOverallRiskLevel());
    assertTrue(assessment.isHydrogenEmbrittlementAcceptable());
    assertEquals(1.0, assessment.getHydrogenDeratingFactor(), 0.0);
    assertTrue(assessment.getRecommendedMaterial().startsWith("316L (acceptable"));
    assertFalse(assessment.getRecommendations().toString().contains("immune"));
    assertTrue(warns(assessment, "fatigue"));
  }

  @ParameterizedTest
  @CsvSource({"316L, 0.05, Negligible", "316L, 180, Low", "TP316, 180, Low", "S31603, 180, Low", "1.4404, 180, Low",
      "304L, 0.5, Low", "304L, 10, Medium", "304L, 49.9, Medium", "304L, 50, High", "347H, 180, High",
      "304/316, 180, High", "austenitic stainless steel, 180, High", "904L, 180, High", "254 SMO, 180, High"})
  void ratingDependsOnTheGrade(String grade, double pressure, String expected) {
    HydrogenMaterialAssessment assessment = inHydrogen(grade, pressure);
    assessment.evaluate();
    assertEquals(expected, assessment.getHydrogenEmbrittlementRisk());
    assertEquals(1.0, assessment.getHydrogenDeratingFactor(), 0.0);
  }

  @Test
  void lowTemperatureRaisesTheRating() {
    HydrogenMaterialAssessment assessment = inHydrogen("316L", 180.0);
    assessment.setDesignTemperatureC(-40.0);
    assessment.evaluate();
    assertEquals("Medium", assessment.getHydrogenEmbrittlementRisk());
    assertTrue(warns(assessment, "-73"));
    assessment.setDesignTemperatureC(0.0);
    assessment.evaluate();
    assertEquals("Low", assessment.getHydrogenEmbrittlementRisk());
  }

  @Test
  void hardOrStrongAusteniticSteelIsRejected() {
    HydrogenMaterialAssessment hard = inHydrogen("316L", 180.0);
    hard.setHardnessHRC(30.0);
    hard.evaluate();
    assertFalse(hard.isHydrogenEmbrittlementAcceptable());
    assertEquals("High", hard.getOverallRiskLevel());
    assertTrue(hard.getRecommendedMaterial().startsWith("Annealed 316L"));

    HydrogenMaterialAssessment strong = inHydrogen("316L", 180.0);
    strong.setSmysMPa(690.0);
    strong.evaluate();
    assertFalse(strong.isHydrogenEmbrittlementAcceptable());
  }

  @Test
  void austeniticSteelNeedsNoPwhtOrCrMo() {
    HydrogenMaterialAssessment assessment = inHydrogen("316L", 60.0);
    assessment.setPwhtApplied(false);
    assessment.setMaxOperatingTemperatureC(300.0);
    assessment.evaluate();
    assertFalse(warns(assessment, "PWHT"));
    assertFalse(assessment.getRecommendations().toString().contains("Consider Cr-Mo"));
  }

  /** Hydrogen goes through a cladding, so the carbon steel behind it decides. */
  @Test
  void cladCarbonSteelIsRatedAsCarbonSteel() {
    assertTrue(Double.isNaN(HydrogenMaterialAssessment.findYieldStrength("Carbon steel clad with 316L")));
    assertEquals(448.0, HydrogenMaterialAssessment.findYieldStrength("X65 clad with 316L"), 0.0);
    assertEquals(170.0, HydrogenMaterialAssessment.findYieldStrength("316L"), 0.0);
    HydrogenMaterialAssessment assessment = inHydrogen("Carbon steel clad with 316L", 180.0);
    assessment.evaluate();
    assertEquals("Very High", assessment.getHydrogenEmbrittlementRisk());
    assertFalse(assessment.isHydrogenEmbrittlementAcceptable());
  }

  @ParameterizedTest
  @ValueSource(strings = {"22Cr duplex", "Inconel 625", "13Cr", "mystery alloy"})
  void otherMaterialsGiveAWarning(String grade) {
    HydrogenMaterialAssessment assessment = inHydrogen(grade, 180.0);
    assessment.evaluate();
    assertTrue(warns(assessment, "is not known as carbon"));
  }

  @Test
  void carbonSteelGivesNoMaterialWarning() {
    for (String grade : new String[] {"X42", "X46", "X56", "X80", "SA-516-70", "2.25Cr-1Mo", "316L"}) {
      HydrogenMaterialAssessment assessment = inHydrogen(grade, 180.0);
      assessment.evaluate();
      assertFalse(warns(assessment, "is not known as carbon"), grade);
    }
  }

  /** A rejected grade must never have a lower overall risk than an accepted, weaker one. */
  @ParameterizedTest
  @ValueSource(doubles = {0.05, 0.5, 5.0, 30.0, 70.0, 180.0})
  void rejectedGradeIsNotRankedBelowAcceptedGrade(double pressure) {
    int highestAccepted = 0;
    int lowestRejected = LEVELS.size();
    for (String grade : new String[] {"X42", "X52", "X60", "X65", "X70", "X80"}) {
      HydrogenMaterialAssessment assessment = inHydrogen(grade, pressure);
      assessment.evaluate();
      int level = LEVELS.indexOf(assessment.getOverallRiskLevel());
      if (assessment.isHydrogenEmbrittlementAcceptable()) {
        highestAccepted = Math.max(highestAccepted, level);
      } else {
        lowestRejected = Math.min(lowestRejected, level);
        assertTrue(level >= LEVELS.indexOf("High"), grade);
      }
    }
    assertTrue(lowestRejected >= highestAccepted, "at " + pressure + " bar");
  }
}

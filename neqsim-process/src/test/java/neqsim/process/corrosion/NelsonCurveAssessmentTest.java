package neqsim.process.corrosion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link NelsonCurveAssessment} — API 941 Nelson curve high-temperature hydrogen attack assessment.
 *
 * @author ESOL
 * @version 1.0
 */
public class NelsonCurveAssessmentTest {

  @Test
  void testCarbonSteel_SafeAtLowTemp() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setTemperatureC(150.0);
    nelson.setH2PartialPressureBar(10.0);
    nelson.setMaterialType("carbon_steel");
    nelson.evaluate();

    assertTrue(nelson.isBelowNelsonCurve(), "150°C should be safe for any material");
    assertEquals("Low", nelson.getRiskLevel());
    assertTrue(nelson.getTemperatureMarginC() < 0, "Margin should be negative (safe)");
  }

  @Test
  void testCarbonSteel_UnsafeAtHighTemp() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setTemperatureC(300.0);
    nelson.setH2PartialPressureBar(10.0);
    nelson.setMaterialType("carbon_steel");
    nelson.evaluate();

    // 300°C should be above the carbon steel Nelson curve at 10 bar H2
    assertFalse(nelson.isBelowNelsonCurve(), "300°C at 10 bar H2 should be above carbon steel Nelson curve");
    assertEquals("Very High", nelson.getRiskLevel());
    assertTrue(nelson.getTemperatureMarginC() > 0, "Margin should be positive (unsafe)");
  }

  @Test
  void testCarbonSteel_MaxAllowableTemp() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setTemperatureC(200.0);
    nelson.setH2PartialPressureBar(0.0);
    nelson.setMaterialType("carbon_steel");
    nelson.evaluate();

    double maxTemp = nelson.getMaxAllowableTemperatureC();
    // At 0 psia H2, carbon steel curve is 500°F = 260°C
    assertEquals(260.0, maxTemp, 5.0, "Max temp at 0 psia should be ~260°C for CS");
    assertTrue(nelson.isBelowNelsonCurve());
  }

  @Test
  void testCarbonSteel_Borderline() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    // Carbon steel curve at 100 psia: 450°F ≈ 232°C
    // Test just below the curve
    nelson.setTemperatureC(220.0);
    nelson.setH2PartialPressurePsia(100.0);
    nelson.setMaterialType("carbon_steel");
    nelson.evaluate();

    assertTrue(nelson.isBelowNelsonCurve(), "220°C at 100 psia should be just below curve (~232°C limit)");
    // Should be High risk (close to curve, within 20°C)
    assertTrue("Medium".equals(nelson.getRiskLevel()) || "High".equals(nelson.getRiskLevel()),
        "Borderline should be Medium or High risk: " + nelson.getRiskLevel());
  }

  @Test
  void test225Cr1Mo_HigherLimit() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setTemperatureC(400.0);
    nelson.setH2PartialPressureBar(10.0);
    nelson.setMaterialType("2_25cr_1mo");
    nelson.evaluate();

    // 2.25Cr-1Mo should easily handle 400°C at 10 bar H2
    assertTrue(nelson.isBelowNelsonCurve(), "400°C at 10 bar H2 should be safe for 2.25Cr-1Mo");
    assertEquals("Low", nelson.getRiskLevel());
  }

  @Test
  void test225Cr1Mo_HighTempUnsafe() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setTemperatureC(550.0);
    nelson.setH2PartialPressureBar(100.0);
    nelson.setMaterialType("2_25cr_1mo");
    nelson.evaluate();

    // Very high temperature and very high pressure — should exceed even 2.25Cr-1Mo
    assertFalse(nelson.isBelowNelsonCurve(), "550°C at 100 bar H2 should exceed 2.25Cr-1Mo Nelson curve");
  }

  @Test
  void testAusteniticSS_AcceptsMost() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setTemperatureC(500.0);
    nelson.setH2PartialPressureBar(50.0);
    nelson.setMaterialType("austenitic_ss");
    nelson.evaluate();

    // Austenitic SS should easily handle 500°C
    assertTrue(nelson.isBelowNelsonCurve(), "500°C should be safe for austenitic SS");
  }

  @Test
  void testMaterialUpgrade_CarbonSteelFails() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setTemperatureC(280.0);
    nelson.setH2PartialPressureBar(10.0);
    nelson.setMaterialType("carbon_steel");
    nelson.evaluate();

    assertFalse(nelson.isBelowNelsonCurve());
    String upgrade = nelson.getRecommendedUpgrade();
    assertNotNull(upgrade);
    assertFalse(upgrade.isEmpty(), "Should recommend an upgrade");
    assertEquals("1Cr-0.5Mo", upgrade);
  }

  @Test
  void testMaxAllowablePressure() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    // At 220°C (428°F) for carbon steel — should get a finite max pressure
    nelson.setTemperatureC(220.0);
    nelson.setH2PartialPressureBar(5.0);
    nelson.setMaterialType("carbon_steel");
    nelson.evaluate();

    double maxPressure = nelson.getMaxAllowableH2PressureBar();
    assertTrue(maxPressure > 0.0, "Max pressure should be positive: " + maxPressure);
    assertTrue(maxPressure < 700.0, "Max pressure should be bounded: " + maxPressure);
  }

  @Test
  void testBelowHTHAThreshold() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setTemperatureC(150.0);
    nelson.setH2PartialPressureBar(100.0);
    nelson.setMaterialType("carbon_steel");
    nelson.evaluate();

    // The limit at 100 bar is 188°C, so 150°C is allowed, but not far enough from the curve for a low risk
    assertTrue(nelson.isBelowNelsonCurve());
    assertEquals("Medium", nelson.getRiskLevel());
    nelson.setTemperatureC(130.0);
    nelson.evaluate();
    assertEquals("Low", nelson.getRiskLevel());
  }

  /** At high hydrogen pressure the carbon steel limit is below 200°C (NeqSim-Colab issue 1127). */
  @Test
  void testCarbonSteelAboveItsLimitBelow200C() {
    double[][] states = {{100.0, 188.24}, {200.0, 177.13}, {345.0, 171.11}, {690.0, 165.56}};
    for (double[] state : states) {
      NelsonCurveAssessment nelson = assess("carbon_steel", 199.0, state[0]);
      assertEquals(state[1], nelson.getMaxAllowableTemperatureC(), 0.01);
      assertFalse(nelson.isBelowNelsonCurve(), state[0] + " bar");
      assertEquals("Very High", nelson.getRiskLevel(), state[0] + " bar");
      assertEquals("1Cr-0.5Mo", nelson.getRecommendedUpgrade(), state[0] + " bar");
      assertTrue(nelson.isAttackRelevant(), state[0] + " bar");
    }
  }

  /** The flag, the margin, the risk, the advice and the allowable pressure must tell the same for every state. */
  @Test
  void testResultsNeverContradictEachOther() {
    for (String type : NelsonCurveAssessment.getSupportedMaterialTypes()) {
      for (double temperatureC = 20.0; temperatureC <= 700.0; temperatureC += 7.0) {
        for (double hydrogenBar : new double[] {0.0, 0.5, 2.0, 10.0, 48.0, 51.0, 100.0, 345.0, 689.0}) {
          NelsonCurveAssessment nelson = assess(type, temperatureC, hydrogenBar);
          String state = type + " " + temperatureC + " °C " + hydrogenBar + " bar";
          double margin = nelson.getTemperatureMarginC();
          assertEquals(margin <= 0.0, nelson.isBelowNelsonCurve(), state);
          assertEquals(margin > 0.0, "Very High".equals(nelson.getRiskLevel()), state);
          assertEquals(margin < -50.0, "Low".equals(nelson.getRiskLevel()), state);
          assertEquals(nelson.isBelowNelsonCurve(), nelson.getRecommendedUpgrade().isEmpty(), state);
          if (hydrogenBar > 0.0) {
            assertEquals(nelson.isBelowNelsonCurve(), hydrogenBar <= nelson.getMaxAllowableH2PressureBar(), state);
          }
        }
      }
    }
  }

  /** A point exactly on the curve is the limit, so it is allowed with a high risk. */
  @Test
  void testPointOnTheCurve() {
    NelsonCurveAssessment nelson = assess("carbon_steel", 260.0, 0.0);
    assertEquals(0.0, nelson.getTemperatureMarginC(), 0.0);
    assertTrue(nelson.isBelowNelsonCurve());
    assertEquals("High", nelson.getRiskLevel());
  }

  /** Below 200°C a steel is only left out of the check when it is far below its curve or has no curve. */
  @Test
  void testAttackRelevance() {
    assertTrue(assess("carbon_steel", 200.0, 0.2).isAttackRelevant());
    assertTrue(assess("Inconel 625", 200.0, 100.0).isAttackRelevant());
    assertFalse(assess("Inconel 625", 199.0, 100.0).isAttackRelevant());
    assertFalse(assess("carbon_steel", 60.0, 690.0).isAttackRelevant());
    assertFalse(assess("2.25Cr-1Mo", 199.0, 690.0).isAttackRelevant());
    assertTrue(assess("carbon_steel", 150.0, 100.0).isAttackRelevant());
  }

  @Test
  void testSetH2PressureBarConverts() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setH2PartialPressureBar(10.0);
    nelson.setTemperatureC(250.0);
    nelson.setMaterialType("carbon_steel");
    nelson.evaluate();

    // Verify the conversion worked by checking results are sensible
    Map<String, Object> map = nelson.toMap();
    double psia = (Double) map.get("h2PartialPressure_psia");
    assertEquals(10.0 * 14.5038, psia, 0.1, "Should convert bar to psia");
  }

  @Test
  void testSupportedMaterialTypes() {
    List<String> types = NelsonCurveAssessment.getSupportedMaterialTypes();
    assertNotNull(types);
    assertEquals(6, types.size(), "Should have 6 supported material types");
    assertTrue(types.contains("carbon_steel"));
    assertTrue(types.contains("2_25cr_1mo"));
    assertTrue(types.contains("austenitic_ss"));
  }

  @Test
  void testUnknownMaterialIsNotAssessed() {
    for (String name : new String[] {"invalid_material", "9Cr-1Mo", "5Cr-0.5Mo", "0.5Cr-0.5Mo", "1Cr-0.2Mo",
        "2.25Cr-1.6W", "1Cr18Ni9", "Inconel 625", "Duplex 2205", "austenitic-ferritic", "Titanium Grade 12", "13Cr",
        "stainless steel", "ASTM A321", "", null}) {
      NelsonCurveAssessment nelson = new NelsonCurveAssessment();
      nelson.setMaterialType(name);
      nelson.setTemperatureC(250.0);
      nelson.setH2PartialPressureBar(5.0);
      nelson.evaluate();

      assertFalse(nelson.isAssessed(), name);
      assertFalse(nelson.isBelowNelsonCurve(), name);
      assertEquals("Not assessed", nelson.getRiskLevel(), name);
      assertTrue(Double.isNaN(nelson.getMaxAllowableTemperatureC()), name);
      assertEquals("", nelson.getRecommendedUpgrade(), name);
      assertEquals(1, nelson.getNotes().size(), name);
      assertFalse(nelson.toMap().containsKey("maxAllowableTemperature_C"), name);
      assertFalse(nelson.toJson().contains("NaN"), name);
    }
  }

  /**
   * Checks that common names of the same steel find the same curve.
   */
  @Test
  void testCommonSteelNames() {
    assertCurve("carbon_steel", "carbon_steel", "Carbon steel", "Carbon Steel API 5L X65", "X65", "X52MS", "SA-516-70",
        "ASTM A106 Gr. B", "A333 Gr 6", "A234 WPB", "P265GH", "CS", "L450");
    assertCurve("c_0_5mo", "c_0_5mo", "C-0.5Mo", "C-1/2Mo", "SA-335 P1", "16Mo3", "0.5Mo");
    assertCurve("1cr_0_5mo", "1cr_0_5mo", "1Cr-0.5Mo", "1Cr-1/2Mo", "P12", "SA-387 Grade 12", "13CrMo4-5");
    assertCurve("1_25cr_0_5mo", "1_25cr_0_5mo", "1.25Cr-0.5Mo", "1 1/4Cr-1/2Mo", "1\u00BCCr-\u00BDMo", "1,25Cr-0,5Mo",
        "P11", "Grade 11", "A234 WP11 Class 2", "A217 WC6");
    assertCurve("2_25cr_1mo", "2_25cr_1mo", "2.25Cr-1Mo", "2-1/4Cr-1Mo", "2.25Cr-1Mo-0.25V", "P22", "SA-335 P22",
        "ASTM A182 F22", "Grade 22", "ASTM A387 Grade 22", "A387-22", "10CrMo9-10");
    assertCurve("austenitic_ss", "austenitic_ss", "316L", "SS316L", "316L stainless", "TP321", "TP 347H", "AISI 304",
        "304/316", "SA-240 316L", "UNS S31603", "1.4404", "Austenitic stainless steel");
  }

  /**
   * Checks that a name with several steels gets the curve of the weakest one.
   */
  @Test
  void testSeveralSteelsUseLowestCurve() {
    assertCurve("carbon_steel", "Carbon steel clad with 316L", "316L clad X65", "X65 with 316L valve trim");
    assertCurve("2_25cr_1mo", "2.25Cr-1Mo with 347 overlay");
  }

  /**
   * Checks the limits at 48 bar hydrogen for the names in the issue.
   */
  @Test
  void testLimitsAt48Bar() {
    String[] names = {"Carbon steel", "C-0.5Mo", "1.25Cr-0.5Mo", "2.25Cr-1Mo", "316L"};
    double[] limits = {199.1, 199.1, 399.1, 476.9, 588.0};
    for (int i = 0; i < names.length; i++) {
      assertEquals(limits[i], assess(names[i], 380.0, 48.0).getMaxAllowableTemperatureC(), 0.1, names[i]);
    }
  }

  /**
   * Checks that the advice is always a better steel that is good enough, and never C-0.5Mo.
   */
  @Test
  void testRecommendedUpgradeIsBetterSteel() {
    for (String type : NelsonCurveAssessment.getSupportedMaterialTypes()) {
      for (double temperatureC = 200.0; temperatureC <= 700.0; temperatureC += 10.0) {
        NelsonCurveAssessment nelson = assess(type, temperatureC, 48.0);
        String upgrade = nelson.getRecommendedUpgrade();
        assertEquals(nelson.isBelowNelsonCurve(), upgrade.isEmpty(), type + " " + temperatureC);
        String upgradeType = NelsonCurveAssessment.findMaterialType(upgrade);
        if (!upgrade.isEmpty() && !upgrade.startsWith("No standard material")) {
          assertFalse(type.equals(upgradeType) || "c_0_5mo".equals(upgradeType), type + ": " + upgrade);
          assertTrue(assess(upgrade, temperatureC, 48.0).isBelowNelsonCurve(), type + ": " + upgrade);
        }
      }
    }
  }

  /**
   * Checks that new input replaces the remarks of the last evaluation.
   */
  @Test
  void testKnownSteelAfterUnknown() {
    NelsonCurveAssessment nelson = assess("Inconel 625", 380.0, 48.0);
    nelson.setMaterialType("P22");
    nelson.evaluate();
    assertTrue(nelson.isAssessed());
    assertTrue(nelson.isBelowNelsonCurve());
    assertTrue(nelson.getNotes().isEmpty());
    assertEquals("2.25Cr-1Mo", nelson.getCurveName());
  }

  /**
   * Evaluates one steel.
   *
   * @param name steel name
   * @param temperatureC temperature in Celsius
   * @param hydrogenBar hydrogen partial pressure in bar
   * @return evaluated assessment
   */
  private static NelsonCurveAssessment assess(String name, double temperatureC, double hydrogenBar) {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setMaterialType(name);
    nelson.setTemperatureC(temperatureC);
    nelson.setH2PartialPressureBar(hydrogenBar);
    nelson.evaluate();
    return nelson;
  }

  /**
   * Asserts that all names belong to one material type.
   *
   * @param expected material type identifier
   * @param names steel names
   */
  private static void assertCurve(String expected, String... names) {
    for (String name : names) {
      assertEquals(expected, NelsonCurveAssessment.findMaterialType(name), name);
    }
  }

  @Test
  void test1Cr05Mo_IntermediateResistance() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setTemperatureC(350.0);
    nelson.setH2PartialPressureBar(10.0);
    nelson.setMaterialType("1cr_0_5mo");
    nelson.evaluate();

    // 1Cr-0.5Mo should handle 350°C at 10 bar
    assertTrue(nelson.isBelowNelsonCurve(), "350°C at 10 bar should be safe for 1Cr-0.5Mo");
  }

  @Test
  void testC05MoUsesCarbonSteelCurveWithNote() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setTemperatureC(280.0);
    nelson.setH2PartialPressureBar(5.0);
    nelson.setMaterialType("c_0_5mo");
    nelson.evaluate();

    // API 941 removed the C-0.5Mo curve after field failures, so the carbon steel limit applies
    assertFalse(nelson.isBelowNelsonCurve(), "280°C at 5 bar is above the carbon steel curve");
    assertEquals(assess("carbon_steel", 280.0, 5.0).getMaxAllowableTemperatureC(),
        nelson.getMaxAllowableTemperatureC());
    assertEquals("carbon steel", nelson.getCurveName());
    assertTrue(nelson.getNotes().get(0).contains("C-0.5Mo"));
  }

  @Test
  void testToMap() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setTemperatureC(250.0);
    nelson.setH2PartialPressureBar(10.0);
    nelson.setMaterialType("carbon_steel");
    nelson.evaluate();

    Map<String, Object> map = nelson.toMap();
    assertNotNull(map);
    assertTrue(map.containsKey("temperatureC"));
    assertTrue(map.containsKey("h2PartialPressure_bar"));
    assertTrue(map.containsKey("belowNelsonCurve"));
    assertTrue(map.containsKey("maxAllowableTemperature_C"));
    assertTrue(map.containsKey("riskLevel"));
    assertTrue(map.containsKey("standard"));
    assertEquals("API 941 8th Edition (2016)", map.get("standard"));
  }

  @Test
  void testToJson() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setTemperatureC(300.0);
    nelson.setH2PartialPressureBar(20.0);
    nelson.setMaterialType("carbon_steel");
    nelson.evaluate();

    String json = nelson.toJson();
    assertNotNull(json);
    assertFalse(json.isEmpty());
    assertTrue(json.contains("riskLevel"));
    assertTrue(json.contains("API 941"));
  }

  @Test
  void testMaterialHierarchy() {
    // Verify that higher alloy materials have higher temperature limits
    double[] maxTemps = new double[5];
    String[] materials = {"carbon_steel", "1cr_0_5mo", "1_25cr_0_5mo", "2_25cr_1mo", "austenitic_ss"};

    for (int i = 0; i < materials.length; i++) {
      NelsonCurveAssessment nelson = new NelsonCurveAssessment();
      nelson.setH2PartialPressureBar(10.0);
      nelson.setTemperatureC(200.0);
      nelson.setMaterialType(materials[i]);
      nelson.evaluate();
      maxTemps[i] = nelson.getMaxAllowableTemperatureC();
    }

    // Each material should have a higher limit than the previous
    for (int i = 1; i < maxTemps.length; i++) {
      assertTrue(maxTemps[i] > maxTemps[i - 1], materials[i] + " (" + maxTemps[i] + "°C) should have higher limit than "
          + materials[i - 1] + " (" + maxTemps[i - 1] + "°C)");
    }
  }

  @Test
  void testHighPressureEdge() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    // Very high H2 pressure
    nelson.setH2PartialPressurePsia(15000.0);
    nelson.setTemperatureC(200.0);
    nelson.setMaterialType("carbon_steel");
    nelson.evaluate();

    // Should extrapolate to the last data point
    double maxTemp = nelson.getMaxAllowableTemperatureC();
    // For carbon steel at very high pressure, max temp should be ~166°C (330°F)
    assertTrue(maxTemp > 100 && maxTemp < 200,
        "At very high pressure, carbon steel max temp should be ~166°C: " + maxTemp);
  }

  @Test
  void testZeroPressure() {
    NelsonCurveAssessment nelson = new NelsonCurveAssessment();
    nelson.setH2PartialPressureBar(0.0);
    nelson.setTemperatureC(250.0);
    nelson.setMaterialType("carbon_steel");
    nelson.evaluate();

    // At 0 pressure, max temp is the first point: 500°F = 260°C
    double maxTemp = nelson.getMaxAllowableTemperatureC();
    assertEquals(260.0, maxTemp, 2.0, "Max temp at 0 psia should be ~260°C: " + maxTemp);
    assertTrue(nelson.isBelowNelsonCurve(), "250°C should be safe at 0 pressure");
  }
}

package neqsim.process.corrosion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Tests that each alloy gets its own chloride cracking limit and oxygen corrosion factor, or no answer. */
class ChlorideSCCAlloyFamilyTest {
  private static ChlorideSCCAssessment assess(String material, double temperatureC, double chlorideMgL,
      boolean oxygen) {
    ChlorideSCCAssessment assessment = new ChlorideSCCAssessment();
    assessment.setMaterialType(material);
    assessment.setTemperatureC(temperatureC);
    assessment.setChlorideConcentrationMgL(chlorideMgL);
    assessment.setOxygenPresent(oxygen);
    assessment.evaluate();
    return assessment;
  }

  private static double oxygenRate(String material) {
    OxygenCorrosionAssessment assessment = new OxygenCorrosionAssessment();
    assessment.setMaterialType(material);
    assessment.setDissolvedO2Ppb(5000.0);
    assessment.evaluate();
    return assessment.getCorrosionRateMmYr();
  }

  /** "Super" in the name of a 13Cr steel does not make it a super duplex. */
  @ParameterizedTest
  @ValueSource(strings = {"13Cr", "Super 13Cr", "S13Cr", "13CR SUPERMARTENSITIC", "UNS S41426"})
  void thirteenChromeSteelsFailInHotBrine(String material) {
    ChlorideSCCAssessment assessment = assess(material, 200.0, 60000.0, false);
    assertFalse(assessment.isSCCAcceptable());
    assertEquals(120.0, assessment.getMaxAllowableTemperatureC(), 0.0);
    assertEquals(oxygenRate("13Cr"), oxygenRate(material), 0.0);
  }

  @ParameterizedTest
  @CsvSource({"22Cr duplex, 232, 100", "25Cr super duplex, 232, 110", "316L, 40, 15", "6Mo, 120, 120",
      "254SMO, 120, 120", "Super austenitic 6Mo, 120, 120", "Alloy 625, 350, 350"})
  void limitWithoutAndWithOxygen(String material, double without, double with) {
    assertEquals(without, assess(material, 60.0, 20000.0, false).getMaxAllowableTemperatureC(), 0.0);
    ChlorideSCCAssessment aerated = assess(material, 60.0, 20000.0, true);
    assertEquals(with, aerated.getMaxAllowableTemperatureC(), 0.0);
    assertEquals(60.0 - with, aerated.getTemperatureMarginC(), 0.0);
  }

  /** More salt never gives a higher limit than the one for oxygen. */
  @Test
  void theLowestLimitCounts() {
    assertEquals(100.0, assess("22Cr", 60.0, 200000.0, true).getMaxAllowableTemperatureC(), 0.0);
    assertEquals(150.0, assess("22Cr", 60.0, 200000.0, false).getMaxAllowableTemperatureC(), 0.0);
    assertEquals(0.0, assess("22Cr", 120.0, 20000.0, true).getMaxAllowableChlorideMgL(), 0.0);
  }

  /** The advice must be an alloy that passes the same check. */
  @ParameterizedTest
  @CsvSource({"316L, 60, false", "316L, 60, true", "316L, 105, true", "316L, 150, true", "13Cr, 200, false",
      "22Cr duplex, 105, true", "22Cr duplex, 120, true", "25Cr super duplex, 120, true", "6Mo, 170, false"})
  void theUpgradePassesInTheSameService(String material, double temperatureC, boolean oxygen) {
    ChlorideSCCAssessment assessment = assess(material, temperatureC, 60000.0, oxygen);
    assertFalse(assessment.isSCCAcceptable());
    String upgrade = assessment.getRecommendedUpgrade();
    assertTrue(assess(upgrade, temperatureC, 60000.0, oxygen).isSCCAcceptable(), upgrade);
    if (material.startsWith("6Mo") || material.startsWith("25Cr")) {
      assertTrue(upgrade.startsWith("Nickel alloy"), upgrade);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"Alloy 825", "904L", "Unobtainium 7", "", "Monel 400"})
  void materialWithoutALimitIsNotAssessed(String material) {
    ChlorideSCCAssessment assessment = assess(material, 60.0, 20000.0, false);
    assertFalse(assessment.isAssessed());
    assertFalse(assessment.isSCCAcceptable());
    assertEquals("Not assessed", assessment.getRiskLevel());
    assertTrue(Double.isNaN(assessment.getMaxAllowableTemperatureC()));
    assertEquals("", assessment.getRecommendedUpgrade());
    assertEquals(1, assessment.getNotes().size());
  }

  @Test
  void titaniumAndLowAlloySteelAreNotSusceptible() {
    for (String material : new String[] {"Titanium", "Titanium Gr. 2", "13CrMo4-5", "16Mo3", "ASTM A516 Gr. 70",
        "2.25Cr-1Mo"}) {
      ChlorideSCCAssessment assessment = assess(material, 60.0, 20000.0, true);
      assertTrue(assessment.isAssessed(), material);
      assertEquals("Not susceptible", assessment.getRiskLevel(), material);
    }
  }

  @Test
  void oxygenCorrosionFollowsTheAlloyFamily() {
    double carbonSteel = oxygenRate("Carbon steel");
    assertEquals(0.05 * carbonSteel, oxygenRate("6Mo"), 1e-12);
    assertEquals(0.05 * carbonSteel, oxygenRate("25Cr super duplex"), 1e-12);
    assertEquals(0.3 * carbonSteel, oxygenRate("Super 13Cr"), 1e-12);
    assertEquals(0.01 * carbonSteel, oxygenRate("Titanium"), 1e-12);

    OxygenCorrosionAssessment unknown = new OxygenCorrosionAssessment();
    unknown.setMaterialType("Unobtainium 7");
    unknown.evaluate();
    assertFalse(unknown.isMaterialRecognised());
    assertTrue(unknown.getNotes().get(0).contains("not recognised"));
  }

  /** Titanium and 6Mo have no H2S limit here, so the sour service check must not use carbon steel or pass them. */
  @ParameterizedTest
  @ValueSource(strings = {"Titanium", "6Mo", "904L"})
  void sourServiceGivesNoAnswerWithoutALimit(String material) {
    SourServiceAssessment assessment = new SourServiceAssessment();
    assessment.setMaterialGrade(material);
    assessment.setH2SPartialPressureBar(0.05);
    assessment.setTotalPressureBar(100.0);
    assessment.evaluate();
    assertFalse(assessment.isSSCEvaluated());
    assertFalse(assessment.isSSCAcceptable());
  }
}

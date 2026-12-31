package neqsim.pvtsimulation.flowassurance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;

/**
 * Tests the pH basis and the consistency checks of {@link CO2CorrosionAnalyzer}.
 *
 * @author ESOL
 * @version 1.0
 */
class CO2CorrosionAnalyzerPHTest {
  /** Start of the warning that compares the two corrosion models. */
  private static final String MODELS_DISAGREE = "corrosion rate is uncertain";

  /** Moles of water in one kilogram. */
  private static final double MOLES_PER_KG_WATER = 55.508;

  /**
   * Runs the analyzer for CO2, water and a methane balance.
   *
   * @param temperatureC temperature in Celsius
   * @param pressureBara pressure in bara
   * @param co2 CO2 mole fraction
   * @param water water mole fraction
   * @return the analyzer after the run
   */
  private static CO2CorrosionAnalyzer analyze(double temperatureC, double pressureBara, double co2, double water) {
    CO2CorrosionAnalyzer analyzer = new CO2CorrosionAnalyzer(temperatureC, pressureBara);
    analyzer.setCO2MoleFractionInGas(co2);
    analyzer.setWaterMoleFractionInGas(water);
    analyzer.setMethaneMoleFractionInGas(Math.max(0.0, 1.0 - co2 - water));
    analyzer.run();
    return analyzer;
  }

  /**
   * Finds the warnings about the pH and the chemistry.
   *
   * @param analyzer analyzer after a run
   * @return the warnings without the one that compares two corrosion models
   */
  private static List<String> chemistryWarnings(CO2CorrosionAnalyzer analyzer) {
    List<String> warnings = new ArrayList<String>(analyzer.getWarnings());
    warnings.removeIf(warning -> warning.contains(MODELS_DISAGREE));
    return warnings;
  }

  /**
   * Calculates a molality in the aqueous phase.
   *
   * @param aqueous aqueous phase
   * @param name component name
   * @return molality in mol/kg water
   */
  private static double molality(PhaseInterface aqueous, String name) {
    return aqueous.getComponent(name).getNumberOfMolesInPhase()
        / aqueous.getComponent("water").getNumberOfMolesInPhase() * MOLES_PER_KG_WATER;
  }

  /**
   * Compares the pH with sqrt(Ka1 m(CO2)), the hand calculation for CO2 in pure water. With pKa1 = 6.35, the value at
   * 25 Celsius, it is an independent check at 25 Celsius and an estimate within 0.1 up to 60 Celsius.
   *
   * @param temperatureC temperature in Celsius
   * @param co2 CO2 mole fraction in the feed
   * @param expectedPH pH from the issue that reported the wrong basis
   */
  @ParameterizedTest
  @CsvSource({"25, 0.02, 3.85", "25, 0.10, 3.49", "25, 0.50, 3.10", "40, 0.02, 3.88", "60, 0.02, 3.94",
      "60, 0.10, 3.59"})
  void phAgreesWithCarbonicAcidDissociation(double temperatureC, double co2, double expectedPH) {
    CO2CorrosionAnalyzer analyzer = analyze(temperatureC, 100.0, co2, 0.2);
    assertEquals(expectedPH, analyzer.getAqueousPH(), 0.02);

    double dissolvedCO2 = molality(analyzer.getAqueousPhase(), "CO2");
    double handCalculation = 0.5 * (6.35 - Math.log10(dissolvedCO2));
    assertEquals(handCalculation, analyzer.getAqueousPH(), 0.1);
    assertTrue(chemistryWarnings(analyzer).isEmpty());
  }

  /** The default reaction data gave a pH of 4.73 and 1.55 mm/yr here, about half of the rate for the correct pH. */
  @Test
  void rateUsesTheMolalityScalePH() {
    CO2CorrosionAnalyzer analyzer = analyze(25.0, 100.0, 0.02, 0.2);
    assertEquals(2.96, analyzer.getCorrosionRate(), 0.05);

    JsonObject json = JsonParser.parseString(analyzer.toJson()).getAsJsonObject();
    JsonObject flash = json.getAsJsonObject("flashResults");
    assertTrue(flash.get("pHMethod").getAsString().contains("molality-scale"));
    assertEquals("SOLUTE_MOLALITY", flash.get("aqueousPHBasis").getAsString());
    assertEquals(analyzer.getWarnings().size(), json.getAsJsonArray("warnings").size());
    assertTrue(chemistryWarnings(analyzer).isEmpty());
  }

  /**
   * With 5 mol% water in dense CO2 the coupled reactive flash stops at a charged liquid (pH 0.8 to 1.0) or at a tenth
   * of the CO2 solubility. A feed with equal amounts of CO2 and water has the same phases in other proportions, so it
   * must give the same pH.
   *
   * @param temperatureC temperature in Celsius
   * @param pressureBara pressure in bara
   */
  @ParameterizedTest
  @CsvSource({"40, 5", "40, 100", "40, 200", "25, 200", "60, 200", "90, 200"})
  void phDoesNotDependOnTheAmountOfWater(double temperatureC, double pressureBara) {
    CO2CorrosionAnalyzer littleWater = analyze(temperatureC, pressureBara, 0.95, 0.05);
    CO2CorrosionAnalyzer muchWater = analyze(temperatureC, pressureBara, 0.5, 0.5);

    assertEquals(muchWater.getAqueousPH(), littleWater.getAqueousPH(), 0.01);
    assertEquals(muchWater.getCO2InAqueous(), littleWater.getCO2InAqueous(), 1.0e-4);
  }

  /** Salt keeps its amount and the aqueous phase is neutral. */
  @Test
  void brineIsNeutralAndKeepsItsSalt() {
    CO2CorrosionAnalyzer analyzer = new CO2CorrosionAnalyzer(60.0, 50.0);
    analyzer.setCO2MoleFractionInGas(0.10);
    analyzer.setWaterMoleFractionInGas(0.88);
    analyzer.setSodiumMoleFraction(0.01);
    analyzer.setChlorideMoleFraction(0.01);
    analyzer.run();

    PhaseInterface aqueous = analyzer.getAqueousPhase();
    double charge = 0.0;
    for (int i = 0; i < aqueous.getNumberOfComponents(); i++) {
      ComponentInterface component = aqueous.getComponent(i);
      charge += component.getIonicCharge() * molality(aqueous, component.getComponentName());
    }
    assertEquals(0.0, charge, 0.01 * molality(aqueous, "H3O+"));
    assertEquals(0.01 / 0.88 * MOLES_PER_KG_WATER, molality(aqueous, "Na+"), 0.005);
    assertEquals(3.26, analyzer.getAqueousPH(), 0.02);
  }

  /**
   * A hot feed is dry without its salt. The coupled flash needed minutes at 100 Celsius and 1 bara. Only close to the
   * dew point can the salt keep some water liquid, and the result must say so.
   *
   * @param temperatureC temperature in Celsius
   * @param pressureBara pressure in bara
   * @param expectedWarnings number of warnings
   */
  @Tag("slow")
  @ParameterizedTest
  @CsvSource({"120, 1, 0", "100, 1, 1", "120, 2, 1"})
  void saltInHotDryGasGivesNoFreeWater(double temperatureC, double pressureBara, int expectedWarnings) {
    CO2CorrosionAnalyzer analyzer = new CO2CorrosionAnalyzer(temperatureC, pressureBara);
    analyzer.setCO2MoleFractionInGas(0.10);
    analyzer.setWaterMoleFractionInGas(0.88);
    analyzer.setSodiumMoleFraction(0.01);
    analyzer.setChlorideMoleFraction(0.01);
    analyzer.run();

    assertFalse(analyzer.isFreeWaterPresent());
    assertTrue(Double.isNaN(analyzer.getAqueousPH()));
    assertEquals(expectedWarnings, chemistryWarnings(analyzer).size());
  }

  /** The carbonate reaction set has no H2S dissociation, so the result must say so. */
  @Test
  void hydrogenSulfideGivesAWarning() {
    CO2CorrosionAnalyzer analyzer = new CO2CorrosionAnalyzer(25.0, 100.0);
    analyzer.setCO2MoleFractionInGas(0.02);
    analyzer.setWaterMoleFractionInGas(0.20);
    analyzer.setMethaneMoleFractionInGas(0.76);
    analyzer.setH2SMoleFractionInGas(0.02);
    analyzer.run();

    assertEquals(3.85, analyzer.getAqueousPH(), 0.05);
    assertEquals(1, chemistryWarnings(analyzer).size());
    assertTrue(chemistryWarnings(analyzer).get(0).contains("H2S"));

    analyzer.setH2SMoleFractionInGas(0.0);
    analyzer.run();
    assertTrue(chemistryWarnings(analyzer).isEmpty(), "a new run must clear old warnings");
  }

  /**
   * The pH of dilute CO2 in pure water rises by 0.5 when the CO2 pressure falls ten times. The ionization of water
   * itself makes the rise slightly smaller at the lowest CO2 content.
   */
  @Tag("slow")
  @Test
  void pHOfDiluteCO2FollowsTheSquareRootOfPressure() {
    double reference = analyze(25.0, 100.0, 1.0e-4, 0.2).getAqueousPH();
    for (int decade = 1; decade <= 2; decade++) {
      CO2CorrosionAnalyzer analyzer = analyze(25.0, 100.0, 1.0e-4 * Math.pow(10.0, -decade), 0.2);
      assertEquals(reference + 0.5 * decade, analyzer.getAqueousPH(), 0.03);
      assertTrue(chemistryWarnings(analyzer).isEmpty());
    }
  }

  /** With almost no CO2 no route gives a consistent state; the analyzer must report that and give no model pH. */
  @Test
  void unsolvedChemistryIsReported() {
    CO2CorrosionAnalyzer analyzer = analyze(25.0, 100.0, 1.0e-10, 0.2);
    assertTrue(analyzer.isFreeWaterPresent());
    assertTrue(Double.isNaN(analyzer.getAqueousPH()));
    assertNull(analyzer.getAqueousPhase());
    assertEquals(1, chemistryWarnings(analyzer).size());
    assertTrue(analyzer.toJson().contains("not converged"));
  }

  /** Water without CO2 failed with a NullPointerException. */
  @Test
  void waterWithoutCO2HasNoCO2Corrosion() {
    CO2CorrosionAnalyzer analyzer = analyze(60.0, 50.0, 0.0, 0.5);
    assertTrue(analyzer.isFreeWaterPresent());
    assertEquals(0.0, analyzer.getCO2PartialPressure(), 0.0);
    assertEquals(0.0, analyzer.getCorrosionRate(), 1.0e-12);
  }

  /**
   * Without free water the corrosion model gets the pH of CO2-saturated water from de Waard, Lotz and Milliams (1991).
   */
  @Test
  void dryGasUsesTheCO2WaterCorrelation() {
    CO2CorrosionAnalyzer analyzer = analyze(60.0, 50.0, 1.0, 0.0);
    assertFalse(analyzer.isFreeWaterPresent());
    assertTrue(Double.isNaN(analyzer.getAqueousPH()));

    DeWaardMilliamsCorrosion expected = new DeWaardMilliamsCorrosion();
    expected.setTemperatureCelsius(60.0);
    expected.setTotalPressure(50.0);
    expected.setCO2PartialPressure(50.0);
    expected.setFlowVelocity(2.0);
    expected.setPipeDiameter(0.254);
    expected.setPH(3.71 + 0.00417 * 60.0 - 0.5 * Math.log10(50.0));
    assertEquals(expected.calculateCorrosionRate(), analyzer.getCorrosionRate(), 1.0e-9);
  }

  /**
   * Hot water: the rate was 79 mm/yr at 120 Celsius without any warning, about six times the NORSOK M-506 rate.
   *
   * @param temperatureC temperature in Celsius
   */
  @ParameterizedTest
  @CsvSource({"60", "80", "100", "120"})
  void hotWaterAgreesWithNorsokM506(double temperatureC) {
    CO2CorrosionAnalyzer analyzer = analyze(temperatureC, 100.0, 0.02, 0.10);
    assertTrue(analyzer.isFreeWaterPresent());
    double ratio = analyzer.getCorrosionRate() / analyzer.getNorsokM506CorrosionRate();
    assertTrue(ratio > 0.5 && ratio < 2.0, "ratio " + ratio);
    assertTrue(analyzer.getWarnings().isEmpty(), analyzer.getWarnings().toString());

    JsonObject norsok = JsonParser.parseString(analyzer.toJson()).getAsJsonObject().getAsJsonObject("norsokM506");
    assertEquals(analyzer.getNorsokM506CorrosionRate(), norsok.get("correctedRate_mmyr").getAsDouble(), 1.0e-12);
    assertEquals(analyzer.getAqueousPH(), norsok.get("pH").getAsDouble(), 1.0e-12);
  }

  /** In cold water de Waard-Milliams gives less than half of the NORSOK M-506 rate, which is on the unsafe side. */
  @Test
  void coldWaterGivesAWarningAboutTheModels() {
    CO2CorrosionAnalyzer analyzer = analyze(25.0, 100.0, 0.02, 0.2);
    assertTrue(analyzer.getCorrosionRate() < 0.5 * analyzer.getNorsokM506CorrosionRate());
    assertEquals(1, analyzer.getWarnings().size());
    assertTrue(analyzer.getWarnings().get(0).contains(MODELS_DISAGREE));
  }

  /** The inhibitor and the glycol lower both rates by the same factor, so they do not change the comparison. */
  @Test
  void inhibitorAndGlycolLowerBothRatesEqually() {
    CO2CorrosionAnalyzer analyzer = analyze(80.0, 100.0, 0.02, 0.10);
    double rate = analyzer.getCorrosionRate();
    double norsokRate = analyzer.getNorsokM506CorrosionRate();
    analyzer.setInhibitorEfficiency(0.9);
    analyzer.setGlycolFraction(0.6);
    analyzer.run();
    assertEquals(0.04 * rate, analyzer.getCorrosionRate(), 1.0e-9 * rate);
    assertEquals(0.04 * norsokRate, analyzer.getNorsokM506CorrosionRate(), 1.0e-9 * norsokRate);

    analyzer.setInhibitorEfficiency(1.0);
    analyzer.run();
    assertEquals(0.0, analyzer.getCorrosionRate(), 0.0);
    assertTrue(analyzer.getWarnings().isEmpty());
  }

  /** Dense CO2 is outside the range of NORSOK M-506, and the report must not give the name of the standard alone. */
  @Test
  void conditionsOutsideTheStandardAreNamed() {
    CO2CorrosionAnalyzer analyzer = analyze(40.0, 100.0, 0.5, 0.5);
    assertFalse(analyzer.getNorsokM506Assessment().isInsideStandardRange());
    JsonObject norsok = JsonParser.parseString(analyzer.toJson()).getAsJsonObject().getAsJsonObject("norsokM506");
    assertTrue(norsok.get("rateModel").getAsString().contains("outside the range"));
    assertTrue(norsok.getAsJsonArray("warnings").size() > 0);
  }

  /** Before the first run there is no NORSOK result, and the report leaves it out. */
  @Test
  void noNorsokResultBeforeTheFirstRun() {
    CO2CorrosionAnalyzer analyzer = new CO2CorrosionAnalyzer(60.0, 50.0);
    assertNull(analyzer.getNorsokM506Assessment());
    assertTrue(Double.isNaN(analyzer.getNorsokM506CorrosionRate()));
    assertFalse(analyzer.toJson().contains("norsokM506"));
  }
}

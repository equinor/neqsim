package neqsim.process.fielddevelopment.economics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.fielddevelopment.economics.SensitivityAnalyzer.MonteCarloResult;
import neqsim.process.fielddevelopment.economics.SensitivityAnalyzer.TornadoItem;
import neqsim.process.fielddevelopment.economics.SensitivityAnalyzer.TornadoResult;

/**
 * Tests that the uncertainty analysis varies the operating cost that the user gave, and that the low and high cases are
 * named without ambiguity.
 *
 * <p>
 * The invented field is the one of NeqSim-Colab issues 1045 and 1046: 800 MUSD investment, 42 million barrels.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
class SensitivityAnalyzerOpexTest {
  private static final double DISCOUNT_RATE = 0.08;
  private static final double CAPEX = 800.0;

  /**
   * Creates the field with a complete description of its operating cost.
   *
   * @param shareOfCapex yearly cost as a fraction of the investment
   * @param fixedPerYear fixed cost in MUSD per year
   * @param perBarrel cost in USD per barrel
   * @return cash flow engine
   */
  private static CashFlowEngine field(double shareOfCapex, double fixedPerYear, double perBarrel) {
    CashFlowEngine engine = new CashFlowEngine("NO");
    engine.setCapex(CAPEX, 2025);
    engine.setOilPrice(75.0);
    Map<Integer, Double> oil = new LinkedHashMap<Integer, Double>();
    oil.put(2026, 8.0e6);
    oil.put(2027, 12.0e6);
    oil.put(2028, 10.0e6);
    oil.put(2029, 7.0e6);
    oil.put(2030, 5.0e6);
    engine.setProductionProfile(oil, null, null);
    engine.setOpexPercentOfCapex(shareOfCapex);
    engine.setFixedOpexPerYear(fixedPerYear);
    engine.setVariableOpexPerBoe(perBarrel);
    return engine;
  }

  /**
   * Gets the operating cost row of a tornado.
   *
   * @param engine base case
   * @param variation variation as a fraction
   * @return operating cost row
   */
  private static TornadoItem opexRow(CashFlowEngine engine, double variation) {
    TornadoResult tornado = new SensitivityAnalyzer(engine, DISCOUNT_RATE).tornadoAnalysis(variation);
    for (TornadoItem item : tornado.getItems()) {
      if (item.getParameterName().startsWith("OPEX")) {
        return item;
      }
    }
    throw new AssertionError("No operating cost row in " + tornado);
  }

  /**
   * Checks the row against two projects that are set up with 20 % less and 20 % more operating cost.
   *
   * @param name expected name of the row
   * @param shareOfCapex yearly cost as a fraction of the investment
   * @param fixedPerYear fixed cost in MUSD per year
   * @param perBarrel cost in USD per barrel
   */
  private static void assertRowVariesCompleteOpex(String name, double shareOfCapex, double fixedPerYear,
      double perBarrel) {
    TornadoItem row = opexRow(field(shareOfCapex, fixedPerYear, perBarrel), 0.20);
    assertEquals(name, row.getParameterName());
    assertEquals(field(0.8 * shareOfCapex, 0.8 * fixedPerYear, 0.8 * perBarrel).calculateNPV(DISCOUNT_RATE),
        row.getLowNpv(), 1.0e-8);
    assertEquals(field(1.2 * shareOfCapex, 1.2 * fixedPerYear, 1.2 * perBarrel).calculateNPV(DISCOUNT_RATE),
        row.getHighNpv(), 1.0e-8);
    assertTrue(row.getLowNpv() > row.getHighNpv(), "A lower cost must give the higher NPV");
  }

  @Test
  void tornadoVariesTheOpexBasisInUse() {
    assertRowVariesCompleteOpex("OPEX (%CAPEX)", 0.04, 0.0, 0.0);
    assertRowVariesCompleteOpex("OPEX (MUSD/yr)", 0.0, 60.0, 0.0);
    assertRowVariesCompleteOpex("OPEX (USD/boe)", 0.0, 0.0, 8.0);
    assertRowVariesCompleteOpex("OPEX (%CAPEX + MUSD/yr + USD/boe)", 0.04, 60.0, 8.0);
  }

  /** The example of issue 1046, where all bases gave the same swing of 13.7 MUSD from the default share of CAPEX. */
  @Test
  void swingFollowsTheSizeOfTheOpex() {
    TornadoItem defaultShare = opexRow(field(0.04, 0.0, 0.0), 0.20);
    TornadoItem perYear = opexRow(field(0.04, 60.0, 0.0), 0.20);
    TornadoItem perBarrel = opexRow(field(0.04, 0.0, 8.0), 0.20);
    assertEquals("OPEX (%CAPEX + MUSD/yr)", perYear.getParameterName());
    assertEquals("OPEX (%CAPEX + USD/boe)", perBarrel.getParameterName());
    // Both terms are charged in every project year, so the swing is proportional to 32 and to 32 + 60 MUSD/yr.
    assertEquals(defaultShare.getSwing() * (32.0 + 60.0) / 32.0, perYear.getSwing(), 1.0e-6);
    assertTrue(perBarrel.getSwing() > 2.0 * defaultShare.getSwing());
    assertTrue(Math.abs(perBarrel.getSwing() - perYear.getSwing()) > 1.0);
  }

  @Test
  void shareOfCapexAndTheSameFixedCostAreEquivalent() {
    CashFlowEngine share = field(0.075, 0.0, 0.0);
    CashFlowEngine fixed = field(0.0, 60.0, 0.0);
    assertEquals(fixed.calculateNPV(DISCOUNT_RATE), share.calculateNPV(DISCOUNT_RATE), 1.0e-8);
    assertEquals(opexRow(fixed, 0.20).getSwing(), opexRow(share, 0.20).getSwing(), 1.0e-8);
  }

  @Test
  void projectWithoutOpexHasNoSwing() {
    TornadoItem row = opexRow(field(0.0, 0.0, 0.0), 0.20);
    assertEquals("OPEX (none)", row.getParameterName());
    assertEquals(0.0, row.getSwing(), 0.0);
  }

  @Test
  void startYearsAreKeptWhenOpexIsVaried() {
    CashFlowEngine base = field(0.04, 60.0, 0.0);
    CashFlowEngine expected = field(0.8 * 0.04, 0.8 * 60.0, 0.0);
    for (CashFlowEngine engine : new CashFlowEngine[] {base, expected}) {
      engine.setOpexPercentStartYear(2026);
      engine.setFixedOpexStartYear(2027);
    }
    assertEquals(expected.calculateNPV(DISCOUNT_RATE), opexRow(base, 0.20).getLowNpv(), 1.0e-8);
  }

  @Test
  void analysisDoesNotChangeTheBaseCase() {
    CashFlowEngine engine = field(0.04, 60.0, 8.0);
    double before = engine.calculateNPV(DISCOUNT_RATE);
    SensitivityAnalyzer analyzer = new SensitivityAnalyzer(engine, DISCOUNT_RATE);
    analyzer.setOpexFactorDistribution(0.8, 1.2);
    analyzer.tornadoAnalysis(0.20);
    analyzer.monteCarloAnalysis(20);
    assertEquals(before, engine.calculateNPV(DISCOUNT_RATE), 0.0);
  }

  @Test
  void opexFactorOfMonteCarloAppliesToFixedAndVariableCost() {
    for (CashFlowEngine engine : new CashFlowEngine[] {field(0.0, 60.0, 0.0), field(0.0, 0.0, 8.0)}) {
      TornadoItem limits = opexRow(engine, 0.20);
      SensitivityAnalyzer analyzer = new SensitivityAnalyzer(engine, DISCOUNT_RATE);
      analyzer.setRandomSeed(1046L);
      analyzer.setOpexFactorDistribution(0.8, 1.2);
      MonteCarloResult result = analyzer.monteCarloAnalysis(2000);
      // NPV is linear in the factor here, so the 10th and 90th percentiles are 10 % and 90 % of the way.
      double span = limits.getLowNpv() - limits.getHighNpv();
      assertEquals(limits.getHighNpv() + 0.1 * span, result.getNpvLow(), 0.03 * span);
      assertEquals(limits.getHighNpv() + 0.9 * span, result.getNpvHigh(), 0.03 * span);
    }
  }

  @Test
  void largeShareOfCapexCanBeVariedAndCopied() {
    // 0.9 times 1.2 is above the range that a user may give, but it is a valid sensitivity.
    assertRowIsFinite(opexRow(field(0.9, 0.0, 0.0), 0.20));
    CashFlowEngine scaled = field(0.9, 0.0, 0.0);
    scaled.scaleOpex(1.2);
    assertEquals(1.08, scaled.copy().getOpexPercentOfCapex(), 1.0e-12);
  }

  private static void assertRowIsFinite(TornadoItem row) {
    assertTrue(Double.isFinite(row.getLowNpv()) && Double.isFinite(row.getHighNpv()));
  }

  @Test
  void percentagesAreRefusedWhereAFractionIsExpected() {
    CashFlowEngine engine = field(0.04, 0.0, 0.0);
    for (double wrong : new double[] {7.5, -0.01, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> engine.setOpexPercentOfCapex(wrong));
    }
    String message = assertThrows(IllegalArgumentException.class, () -> engine.setOpexPercentOfCapex(7.5)).getMessage();
    assertTrue(message.contains("7.5") && message.contains("0.075"), message);
    assertEquals(0.04, engine.getOpexPercentOfCapex(), 0.0, "A refused value must not be stored");

    SensitivityAnalyzer analyzer = new SensitivityAnalyzer(engine, DISCOUNT_RATE);
    for (double wrong : new double[] {20.0, -0.2, Double.NaN}) {
      assertThrows(IllegalArgumentException.class, () -> analyzer.tornadoAnalysis(wrong));
    }
  }

  /** The two classes name P10 and P90 differently, so the low and high case have getters without a percentile. */
  @Test
  void lowAndHighCasesHaveTheSameMeaningInBothClasses() {
    SensitivityAnalyzer analyzer = new SensitivityAnalyzer(field(0.04, 0.0, 0.0), DISCOUNT_RATE);
    analyzer.setRandomSeed(1045L);
    analyzer.setOilPriceDistribution(60.0, 90.0);
    analyzer.setCapexDistribution(700.0, 900.0);
    MonteCarloResult field = analyzer.monteCarloAnalysis(500);
    assertTrue(field.getNpvLow() < field.getNpvP50() && field.getNpvP50() < field.getNpvHigh());
    assertEquals(field.getNpvP10(), field.getNpvLow(), 0.0);
    assertEquals(field.getNpvP90(), field.getNpvHigh(), 0.0);
    assertTrue(field.toString().contains("P10 (low)") && field.toString().contains("P90 (high)"));
  }
}

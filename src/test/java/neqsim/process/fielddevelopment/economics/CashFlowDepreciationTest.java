package neqsim.process.fielddevelopment.economics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import neqsim.process.fielddevelopment.economics.FiscalParameters.DepreciationMethod;

/**
 * Checks that {@link CashFlowEngine} uses the whole depreciation schedule of each method.
 *
 * @author ESOL
 * @version 1.0
 */
class CashFlowDepreciationTest {
  private static final double CAPEX_MUSD = 600.0;
  private static final int CAPEX_YEAR = 2027;
  private static final int LAST_YEAR = 2035;

  /**
   * Runs an invented project with one investment in 2027 and production from 2028 to 2035.
   *
   * @param taxModel tax model
   * @return cash flow result
   */
  private static CashFlowEngine.CashFlowResult runProject(TaxModel taxModel) {
    CashFlowEngine engine = new CashFlowEngine(taxModel);
    engine.setCapex(CAPEX_MUSD, CAPEX_YEAR);
    engine.setOilPrice(75.0);
    engine.setOpexPercentOfCapex(0.04);
    engine.setOilTariff(0.0);
    for (int year = CAPEX_YEAR + 1; year <= LAST_YEAR; year++) {
      engine.addAnnualProduction(year, 4.0e6, 0.0, 0.0);
    }
    return engine.calculate(0.08);
  }

  private static double totalDepreciation(CashFlowEngine.CashFlowResult result) {
    double total = 0.0;
    for (CashFlowEngine.AnnualCashFlow year : result.getAnnualCashFlows()) {
      total += year.getDepreciation();
    }
    return total;
  }

  private static TaxModel modelWith(DepreciationMethod method, int years, double decliningRate) {
    return new GenericTaxModel(FiscalParameters.builder("TEST").corporateTaxRate(0.25).depreciation(method, years)
        .decliningBalanceRate(decliningRate).build());
  }

  @Test
  void albertaDepreciatesAQuarterOfTheRemainingBalanceEachYear() {
    CashFlowEngine.CashFlowResult result = runProject(TaxModelRegistry.createModel("CA-AB"));

    double remaining = CAPEX_MUSD;
    for (CashFlowEngine.AnnualCashFlow year : result.getAnnualCashFlows()) {
      assertEquals(0.25 * remaining, year.getDepreciation(), 1.0e-9, "Year " + year.getYear());
      remaining *= 0.75;
    }
    assertEquals(150.0, result.getAnnualCashFlows().get(0).getDepreciation(), 1.0e-9);
    assertEquals(112.5, result.getAnnualCashFlows().get(1).getDepreciation(), 1.0e-9);
    assertEquals(remaining, result.getUndepreciatedCapex(), 1.0e-9);
  }

  @Test
  void albertaDepreciationLowersTheTax() {
    CashFlowEngine.CashFlowResult result = runProject(TaxModelRegistry.createModel("CA-AB"));

    // 4 million barrels at 75 USD, less 25 % royalty and 24 MUSD operating cost. Losses are carried forward, so the tax
    // over the project is the rate times the sum.
    double incomeBeforeDepreciation = 8.0 * 300.0 * 0.75 - 9.0 * 24.0;
    double expectedTax = 0.23 * (incomeBeforeDepreciation - totalDepreciation(result));
    double taxWithoutDepreciation = 0.23 * incomeBeforeDepreciation;
    double totalTax = 0.0;
    for (CashFlowEngine.AnnualCashFlow year : result.getAnnualCashFlows()) {
      totalTax += year.getTotalTax();
    }
    assertEquals(expectedTax, totalTax, 1.0e-6);
    assertTrue(totalTax < taxWithoutDepreciation - 100.0);
  }

  @Test
  void decliningBalanceContinuesAfterTheNumberOfYears() {
    CashFlowEngine.CashFlowResult result = runProject(modelWith(DepreciationMethod.DECLINING_BALANCE, 5, 0.25));

    List<CashFlowEngine.AnnualCashFlow> years = result.getAnnualCashFlows();
    assertEquals(CAPEX_MUSD * 0.25 * Math.pow(0.75, 8), years.get(8).getDepreciation(), 1.0e-9);
  }

  @Test
  void eachInvestmentHasItsOwnDecliningBalance() {
    CashFlowEngine engine = new CashFlowEngine("CA-AB");
    engine.setCapex(400.0, 2027);
    engine.addCapex(200.0, 2028);
    engine.addAnnualProduction(2029, 1.0e6, 0.0, 0.0);

    List<CashFlowEngine.AnnualCashFlow> years = engine.calculate(0.08).getAnnualCashFlows();
    assertEquals(100.0, years.get(0).getDepreciation(), 1.0e-9);
    assertEquals(75.0 + 50.0, years.get(1).getDepreciation(), 1.0e-9);
    assertEquals(56.25 + 37.5, years.get(2).getDepreciation(), 1.0e-9);
  }

  @Test
  void immediateExpensingWorksWithoutANumberOfYears() {
    CashFlowEngine.CashFlowResult result = runProject(modelWith(DepreciationMethod.IMMEDIATE, 0, 0.0));

    assertEquals(CAPEX_MUSD, result.getAnnualCashFlows().get(0).getDepreciation(), 1.0e-9);
    assertEquals(CAPEX_MUSD, totalDepreciation(result), 1.0e-9);
    assertEquals(0.0, result.getUndepreciatedCapex(), 1.0e-9);
  }

  @Test
  void straightLineCountriesKeepTheirSchedule() {
    CashFlowEngine.CashFlowResult kazakhstan = runProject(TaxModelRegistry.createModel("KZ"));
    assertEquals(540.0, totalDepreciation(kazakhstan), 1.0e-9);
    assertEquals(60.0, kazakhstan.getUndepreciatedCapex(), 1.0e-9);

    CashFlowEngine.CashFlowResult norway = runProject(TaxModelRegistry.createModel("NO"));
    assertEquals(100.0, norway.getAnnualCashFlows().get(5).getDepreciation(), 1.0e-9);
    assertEquals(0.0, norway.getAnnualCashFlows().get(6).getDepreciation(), 1.0e-9);
    assertEquals(0.0, norway.getUndepreciatedCapex(), 1.0e-9);
  }

  @Test
  void decliningBalanceRefusesARateThatGivesNoDepreciation() {
    for (double rate : new double[] {0.0, -0.1, 1.5, Double.NaN}) {
      TaxModel model = modelWith(DepreciationMethod.DECLINING_BALANCE, 5, rate);
      assertThrows(IllegalStateException.class, () -> runProject(model), "Rate " + rate);
    }
  }
}

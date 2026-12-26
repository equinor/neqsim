package neqsim.process.fielddevelopment.economics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.fielddevelopment.economics.CashFlowEngine.AnnualCashFlow;
import neqsim.process.fielddevelopment.economics.CashFlowEngine.CashFlowResult;
import neqsim.process.fielddevelopment.economics.ProductionProfileGenerator.DeclineType;
import neqsim.process.fielddevelopment.economics.ProductionProfileGenerator.RateConvention;

/**
 * Tests royalty, production sharing, the Norwegian tax from 2022 and the yearly volumes of decline curves. The expected
 * values are from separate cash flows in Python.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class FiscalTermsCashFlowTest {

  /**
   * Calculates 600 MUSD investment in 2027 and 5 million bbl a year from 2028 to 2035 at 75 USD/bbl.
   *
   * @param country country code
   * @return cash flow at 8 % discount rate
   */
  private static CashFlowResult oilField(String country) {
    CashFlowEngine engine = new CashFlowEngine(country);
    engine.setCapex(600.0, 2027);
    engine.setOpexPercentOfCapex(0.0);
    engine.setFixedOpexPerYear(40.0);
    engine.setOilPrice(75.0);
    engine.setOilTariff(0.0);
    for (int year = 2028; year <= 2035; year++) {
      engine.addAnnualProduction(year, 5.0e6, 0.0, 0.0);
    }
    return engine.calculate(0.08);
  }

  /**
   * Checks royalty and production sharing.
   *
   * @param country country code
   * @param npv net present value in MUSD
   * @param cash cash flow in 2028 in MUSD
   */
  @ParameterizedTest
  @CsvSource({"BR, 589.88, 250.75", "US-GOM, 619.72, 253.503", "AE, 307.11, 260.0", "AO, 262.95, 222.5",
      "GY, 379.60, 281.172", "MY, 110.90, 226.625", "EG, 0.46, 135.5"})
  void royaltyAndStateShareAreTakenOut(String country, double npv, double cash) {
    CashFlowResult result = oilField(country);
    assertEquals(npv, result.getNpv(), 0.01);
    assertEquals(cash, result.getAnnualCashFlows().get(1).getAfterTaxCashFlow(), 0.001);
  }

  @Test
  void everyYearAddsUpInEveryCountry() {
    for (String country : TaxModelRegistry.getAvailableCountries()) {
      for (AnnualCashFlow year : oilField(country).getAnnualCashFlows()) {
        assertEquals(
            year.getGrossRevenue() - year.getTariff() - year.getProcessingFee() - year.getCapex() - year.getOpex()
                - year.getRoyalty() - year.getStateProfitShare() - year.getTotalTax(),
            year.getAfterTaxCashFlow(), 1e-9, country + " " + year.getYear());
      }
    }
  }

  /**
   * Calculates the example norwegian-ncs of the MCP server.
   *
   * @param model tax model
   * @return net present value in MUSD
   */
  private static double norwegianExample(TaxModel model) {
    CashFlowEngine engine = new CashFlowEngine(model);
    engine.setCapex(2000.0, 2025);
    engine.setOilPrice(75.0);
    engine.setGasPrice(0.25);
    engine.addAnnualProduction(2027, 15.0e6, 5.0e8, 0.0);
    engine.addAnnualProduction(2028, 13.5e6, 4.5e8, 0.0);
    engine.addAnnualProduction(2029, 12.15e6, 4.0e8, 0.0);
    engine.addAnnualProduction(2030, 10.935e6, 3.6e8, 0.0);
    double npv = engine.calculate(0.08).getNpv();
    assertEquals(npv, engine.calculate(0.08).getNpv(), 1e-9, "a second calculation must start without old refunds");
    return npv;
  }

  @Test
  void norwegianTaxFrom2022RefundsTheSpecialTaxOfLosses() {
    assertEquals(36.85, norwegianExample(TaxModelRegistry.createModel("NO")), 0.01);
    assertEquals(41.55, norwegianExample(TaxModelRegistry.createModel("NO-PRE2022")), 0.01);
    assertEquals(41.55, norwegianExample(new NorwegianTaxModel()), 0.01);
    FiscalParameters sameYear = FiscalParameters.builder("X").corporateTaxRate(0.22).resourceTaxRate(0.718)
        .depreciation(FiscalParameters.DepreciationMethod.STRAIGHT_LINE, 6).cashFlowResourceTax(0).build();
    assertEquals(142.93, norwegianExample(new GenericTaxModel(sameYear)), 0.01);
    assertThrows(IllegalArgumentException.class, () -> FiscalParameters.builder("X").cashFlowResourceTax(-1));
  }

  @Test
  void opexCanStartWithProduction() {
    CashFlowEngine engine = new CashFlowEngine("NO");
    engine.setCapex(1000.0, 2025);
    engine.addAnnualProduction(2027, 1.0e6, 0.0, 0.0);
    assertEquals(40.0, engine.calculate(0.08).getAnnualCashFlows().get(0).getOpex(), 1e-9);
    engine.setOpexPercentStartYear(2027);
    assertEquals(engine.calculateNPV(0.08), engine.copy().calculateNPV(0.08), 1.0e-9);
    assertEquals(0.0, engine.calculate(0.08).getAnnualCashFlows().get(1).getOpex(), 1e-9);
    assertEquals(40.0, engine.calculate(0.08).getAnnualCashFlows().get(2).getOpex(), 1e-9);
  }

  @Test
  void yearlyVolumesAreTheIntegralOfTheDeclineCurve() {
    ProductionProfileGenerator generator = new ProductionProfileGenerator();
    double rate = 15000.0;
    Map<Integer, Double> profile = generator.generateExponentialDecline(rate, 0.10, 2030, 17, 0.0);
    double integral = rate * 365.25 * (1.0 - Math.exp(-1.7)) / 0.10;
    assertEquals(44.78e6, integral, 0.01e6);
    assertEquals(integral, ProductionProfileGenerator.calculateCumulativeProduction(profile), 1.0);

    double hyperbolic = rate * 365.25 / (0.5 * 0.10) * (1.0 - Math.pow(1.0 + 0.5 * 0.10 * 17.0, -1.0));
    assertEquals(hyperbolic, ProductionProfileGenerator
        .calculateCumulativeProduction(generator.generateHyperbolicDecline(rate, 0.10, 0.5, 2030, 17, 0.0)), 1.0);
    double harmonic = rate * 365.25 / 0.10 * Math.log(1.0 + 0.10 * 17.0);
    assertEquals(harmonic, ProductionProfileGenerator
        .calculateCumulativeProduction(generator.generateHarmonicDecline(rate, 0.10, 2030, 17, 0.0)), 1.0);

    Map<Integer, Double> plateau = generator.generateWithPlateau(rate, 3, 0.10, DeclineType.EXPONENTIAL, 2027, 10);
    assertEquals(rate * 365.25, plateau.get(2029), 1e-6);
    assertTrue(plateau.get(2030) < 0.96 * rate * 365.25, "the plateau has 3 years and not 4");
    assertEquals(rate * 365.25, generator.generateExponentialDecline(rate, 0.0, 2030, 2, 0.0).get(2031), 1e-6);

    generator.setRateConvention(RateConvention.START_OF_YEAR);
    assertEquals(47.05e6, ProductionProfileGenerator
        .calculateCumulativeProduction(generator.generateExponentialDecline(rate, 0.10, 2030, 17, 0.0)), 0.01e6);
  }
}

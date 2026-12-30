package neqsim.process.fielddevelopment.economics;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleUnaryOperator;
import neqsim.process.fielddevelopment.concept.OilEquivalent;

/**
 * Full-lifecycle cash flow engine for field development economics.
 *
 * <p>
 * This class generates year-by-year cash flow projections for oil and gas field developments, incorporating:
 * </p>
 * <ul>
 * <li><b>Revenue</b>: From oil, gas, and NGL sales</li>
 * <li><b>CAPEX</b>: Capital expenditures with depreciation schedules</li>
 * <li><b>OPEX</b>: Operating expenditures (fixed and variable)</li>
 * <li><b>Taxes</b>: Country-specific tax models via {@link TaxModel} interface</li>
 * <li><b>Tariffs</b>: Transport and processing tariffs</li>
 * </ul>
 *
 * <h2>Key Metrics</h2>
 * <p>
 * The engine calculates standard project economics:
 * </p>
 * <ul>
 * <li><b>NPV</b>: Net Present Value at specified discount rate</li>
 * <li><b>IRR</b>: Internal Rate of Return</li>
 * <li><b>Payback</b>: Time to recover initial investment</li>
 * <li><b>Breakeven</b>: Oil/gas price for zero NPV</li>
 * </ul>
 *
 * <h2>Tax Model Support</h2>
 * <p>
 * The engine supports any country's fiscal regime via the {@link TaxModel} interface:
 * </p>
 *
 * <pre>{@code
 * // Use Norwegian tax model (default)
 * CashFlowEngine engine = new CashFlowEngine();
 *
 * // Use any country from the registry
 * engine.setTaxModel(TaxModelRegistry.createModel("BR-PSA")); // Brazil Pre-Salt
 * engine.setTaxModel(TaxModelRegistry.createModel("UK")); // UK Continental Shelf
 * engine.setTaxModel(TaxModelRegistry.createModel("US-GOM")); // Gulf of Mexico
 * }</pre>
 *
 * <h2>Example Usage</h2>
 *
 * <pre>{@code
 * // Create engine with Brazilian tax model
 * CashFlowEngine engine = new CashFlowEngine("BR");
 *
 * // Set project parameters
 * engine.setCapex(800, 2025); // 800 MUSD in 2025
 * engine.setOpexPercentOfCapex(0.04); // 4% of CAPEX per year
 *
 * // Set price assumptions
 * engine.setOilPrice(75.0); // USD/bbl
 * engine.setGasPrice(0.25); // USD/Sm3
 *
 * // Add production profile
 * engine.addAnnualProduction(2026, 0, 5.0e6, 0); // 5 MSm3 gas in 2026
 * engine.addAnnualProduction(2027, 0, 10.0e6, 0); // 10 MSm3 gas in 2027
 * // ... more years
 *
 * // Calculate cash flow
 * CashFlowResult result = engine.calculate(0.08); // 8% discount rate
 *
 * // Results
 * System.out.println("NPV: " + result.getNpv() + " MUSD");
 * System.out.println("IRR: " + result.getIrr() * 100 + "%");
 * System.out.println("Payback: " + result.getPaybackYears() + " years");
 * }</pre>
 *
 * @author ESOL
 * @version 1.1
 * @see TaxModel
 * @see TaxModelRegistry
 * @see GenericTaxModel
 * @see NorwegianTaxModel
 */
public class CashFlowEngine implements Serializable {
  private static final long serialVersionUID = 1001L;

  // ============================================================================
  // DEFAULT CONSTANTS
  // ============================================================================

  /** Default discount rate (8%). */
  public static final double DEFAULT_DISCOUNT_RATE = 0.08;

  /** Default OPEX as percentage of CAPEX (4%). */
  public static final double DEFAULT_OPEX_PERCENT = 0.04;

  /** Days per year for conversions. */
  private static final double DAYS_PER_YEAR = 365.25;

  // ============================================================================
  // INSTANCE VARIABLES - TAX MODEL
  // ============================================================================

  /** Tax model for calculating country-specific taxes. */
  private TaxModel taxModel;

  // ============================================================================
  // INSTANCE VARIABLES - PRICES
  // ============================================================================

  /** Oil price in USD per barrel. */
  private double oilPriceUsdPerBbl = 75.0;

  /** Gas price in USD per Sm3. */
  private double gasPriceUsdPerSm3 = 0.25;

  /** NGL price in USD per barrel. */
  private double nglPriceUsdPerBbl = 40.0;

  /** Gas transport tariff in USD per Sm3. */
  private double gasTariffUsdPerSm3 = 0.02;

  /** Oil transport tariff in USD per barrel. */
  private double oilTariffUsdPerBbl = 2.0;

  /** Processing, terminal, handling, and fixed service fees. */
  private CommodityFeeSchedule commodityFeeSchedule = CommodityFeeSchedule.none();

  // ============================================================================
  // INSTANCE VARIABLES - CAPEX
  // ============================================================================

  /** CAPEX by year (year to amount in MUSD). */
  private Map<Integer, Double> capexByYear = new LinkedHashMap<Integer, Double>();

  /** Total CAPEX for depreciation calculation. */
  private double totalCapex = 0.0;

  // ============================================================================
  // INSTANCE VARIABLES - OPEX
  // ============================================================================

  /** OPEX as percentage of total CAPEX per year. */
  private double opexPercentOfCapex = DEFAULT_OPEX_PERCENT;

  /** Fixed OPEX per year (MUSD). */
  private double fixedOpexPerYear = 0.0;

  /** First calendar year with fixed OPEX; zero preserves legacy all-project-year behavior. */
  private int fixedOpexStartYear = 0;

  /** First calendar year with OPEX as a percentage of CAPEX; zero for all project years. */
  private int opexPercentStartYear = 0;

  /** Variable OPEX per barrel of oil equivalent (USD/boe). */
  private double variableOpexPerBoe = 0.0;

  // ============================================================================
  // INSTANCE VARIABLES - PRODUCTION
  // ============================================================================

  /** Annual oil production by year (year to barrels). */
  private Map<Integer, Double> oilProductionByYear = new LinkedHashMap<Integer, Double>();

  /** Annual gas production by year (year to Sm3). */
  private Map<Integer, Double> gasProductionByYear = new LinkedHashMap<Integer, Double>();

  /** Annual NGL production by year (year to barrels). */
  private Map<Integer, Double> nglProductionByYear = new LinkedHashMap<Integer, Double>();

  // ============================================================================
  // INSTANCE VARIABLES - PROJECT TIMING
  // ============================================================================

  /** First year of project (for analysis purposes). */
  private int firstYear = 0;

  /** Last year of project. */
  private int lastYear = 0;

  // ============================================================================
  // CONSTRUCTORS
  // ============================================================================

  /**
   * Creates a new cash flow engine with default Norwegian tax model.
   */
  public CashFlowEngine() {
    this.taxModel = TaxModelRegistry.createModel("NO");
  }

  /**
   * Creates a new cash flow engine with specified country code.
   *
   * @param countryCode country code (e.g., "NO", "UK", "BR", "US-GOM")
   * @throws IllegalArgumentException if country code is not registered
   */
  public CashFlowEngine(String countryCode) {
    this.taxModel = TaxModelRegistry.createModel(countryCode);
  }

  /**
   * Creates a new cash flow engine with specified tax model.
   *
   * @param taxModel tax model to use for calculations
   */
  public CashFlowEngine(TaxModel taxModel) {
    this.taxModel = taxModel != null ? taxModel : TaxModelRegistry.createModel("NO");
  }

  /**
   * Creates a new cash flow engine with legacy Norwegian tax model.
   *
   * @param taxModel Norwegian tax model to use for calculations
   * @deprecated Use {@link #CashFlowEngine(TaxModel)} or {@link #CashFlowEngine(String)} instead
   */
  @Deprecated
  public CashFlowEngine(NorwegianTaxModel taxModel) {
    this.taxModel = taxModel != null ? taxModel : TaxModelRegistry.createModel("NO");
  }

  // ============================================================================
  // CAPEX METHODS
  // ============================================================================

  /**
   * Sets total CAPEX for a single year.
   *
   * @param capexMusd CAPEX in million USD
   * @param year year of expenditure
   */
  public void setCapex(double capexMusd, int year) {
    capexByYear.clear();
    capexByYear.put(year, capexMusd);
    totalCapex = capexMusd;
    updateProjectYears();
  }

  /**
   * Adds CAPEX for a specific year.
   *
   * @param capexMusd CAPEX in million USD
   * @param year year of expenditure
   */
  public void addCapex(double capexMusd, int year) {
    Double existing = capexByYear.get(year);
    if (existing != null) {
      capexByYear.put(year, existing + capexMusd);
    } else {
      capexByYear.put(year, capexMusd);
    }
    totalCapex += capexMusd;
    updateProjectYears();
  }

  /**
   * Sets CAPEX schedule from a map.
   *
   * @param capexSchedule map of year to CAPEX in MUSD
   */
  public void setCapexSchedule(Map<Integer, Double> capexSchedule) {
    this.capexByYear = new LinkedHashMap<Integer, Double>(capexSchedule);
    this.totalCapex = 0.0;
    for (Double value : capexSchedule.values()) {
      this.totalCapex += value;
    }
    updateProjectYears();
  }

  // ============================================================================
  // OPEX METHODS
  // ============================================================================

  /**
   * Sets the yearly OPEX as a fraction of total CAPEX.
   *
   * <p>
   * In spite of the name, the value is a fraction and not a percentage: 0.04 means 4 % of CAPEX per year. This cost is
   * added to the fixed and the variable OPEX. The default is {@link #DEFAULT_OPEX_PERCENT}, so set it to zero when the
   * fixed or variable OPEX already covers the complete operating cost.
   * </p>
   *
   * @param fraction yearly OPEX divided by total CAPEX, from 0 to 1 (for example 0.075 for 7.5 %)
   * @throws IllegalArgumentException if the value is not a number from 0 to 1, for example 7.5 given for 7.5 %
   */
  public void setOpexPercentOfCapex(double fraction) {
    // The negated test also refuses NaN, for which every comparison is false.
    if (!(fraction >= 0.0 && fraction <= 1.0)) {
      throw new IllegalArgumentException("OPEX as a share of CAPEX must be a fraction from 0 to 1, but was " + fraction
          + ". Use 0.075 for 7.5 % per year. Use setFixedOpexPerYear for a yearly OPEX above the total CAPEX.");
    }
    this.opexPercentOfCapex = fraction;
  }

  /**
   * Multiplies the complete OPEX with one factor, whatever basis it was given on.
   *
   * <p>
   * The yearly OPEX is the sum of a share of CAPEX, a fixed amount and an amount per produced barrel. Scaling all three
   * terms scales the sum in every year, and keeps the start years and the split between the terms. The setters are not
   * used, because a scaled share of CAPEX may exceed the range that is accepted from a user.
   * </p>
   *
   * @param factor multiplier for all OPEX terms, 1.0 for no change
   */
  void scaleOpex(double factor) {
    this.opexPercentOfCapex *= factor;
    this.fixedOpexPerYear *= factor;
    this.variableOpexPerBoe *= factor;
  }

  /**
   * Sets fixed OPEX per year.
   *
   * @param fixedOpexMusd fixed OPEX in million USD per year
   */
  public void setFixedOpexPerYear(double fixedOpexMusd) {
    this.fixedOpexPerYear = fixedOpexMusd;
  }

  /**
   * Sets the first calendar year in which fixed OPEX is charged.
   *
   * <p>
   * Use this when construction CAPEX precedes production. The default value of zero applies fixed OPEX in every
   * represented project year for backward compatibility.
   * </p>
   *
   * @param year first fixed-OPEX calendar year, or zero to apply it throughout the project
   */
  public void setFixedOpexStartYear(int year) {
    if (year < 0) {
      throw new IllegalArgumentException("Fixed OPEX start year cannot be negative");
    }
    this.fixedOpexStartYear = year;
  }

  /**
   * Sets the first calendar year in which the OPEX as a percentage of CAPEX is charged.
   *
   * @param year first calendar year, or zero to charge it in all project years, also before production
   * @throws IllegalArgumentException if the year is negative
   */
  public void setOpexPercentStartYear(int year) {
    if (year < 0) {
      throw new IllegalArgumentException("OPEX start year cannot be negative");
    }
    this.opexPercentStartYear = year;
  }

  /**
   * Sets variable OPEX per barrel of oil equivalent.
   *
   * <p>
   * Oil and NGL count barrel for barrel. Gas counts 6.29 boe per 1000 Sm3, see
   * {@link OilEquivalent#gasSm3ToBoe(double)}.
   * </p>
   *
   * @param opexPerBoe variable OPEX in USD per BOE
   */
  public void setVariableOpexPerBoe(double opexPerBoe) {
    this.variableOpexPerBoe = opexPerBoe;
  }

  // ============================================================================
  // PRICE METHODS
  // ============================================================================

  /**
   * Sets oil price.
   *
   * @param priceUsdPerBbl oil price in USD per barrel
   */
  public void setOilPrice(double priceUsdPerBbl) {
    this.oilPriceUsdPerBbl = priceUsdPerBbl;
  }

  /**
   * Sets gas price.
   *
   * @param priceUsdPerSm3 gas price in USD per Sm3
   */
  public void setGasPrice(double priceUsdPerSm3) {
    this.gasPriceUsdPerSm3 = priceUsdPerSm3;
  }

  /**
   * Sets NGL price.
   *
   * @param priceUsdPerBbl NGL price in USD per barrel
   */
  public void setNglPrice(double priceUsdPerBbl) {
    this.nglPriceUsdPerBbl = priceUsdPerBbl;
  }

  /**
   * Sets gas transport tariff.
   *
   * @param tariffUsdPerSm3 tariff in USD per Sm3
   */
  public void setGasTariff(double tariffUsdPerSm3) {
    this.gasTariffUsdPerSm3 = tariffUsdPerSm3;
  }

  /**
   * Sets oil transport tariff.
   *
   * @param tariffUsdPerBbl tariff in USD per barrel
   */
  public void setOilTariff(double tariffUsdPerBbl) {
    this.oilTariffUsdPerBbl = tariffUsdPerBbl;
  }

  /**
   * Sets non-transport commodity processing and service fees.
   *
   * @param feeSchedule immutable fee schedule, or null to clear all processing fees
   */
  public void setCommodityFeeSchedule(CommodityFeeSchedule feeSchedule) {
    this.commodityFeeSchedule = feeSchedule != null ? feeSchedule : CommodityFeeSchedule.none();
  }

  // ============================================================================
  // PRODUCTION METHODS
  // ============================================================================

  /**
   * Adds annual production for a specific year.
   *
   * @param year production year
   * @param oilBbl annual oil production in barrels
   * @param gasSm3 annual gas production in Sm3
   * @param nglBbl annual NGL production in barrels
   */
  public void addAnnualProduction(int year, double oilBbl, double gasSm3, double nglBbl) {
    if (oilBbl > 0) {
      Double existing = oilProductionByYear.get(year);
      oilProductionByYear.put(year, existing != null ? existing + oilBbl : oilBbl);
    }
    if (gasSm3 > 0) {
      Double existing = gasProductionByYear.get(year);
      gasProductionByYear.put(year, existing != null ? existing + gasSm3 : gasSm3);
    }
    if (nglBbl > 0) {
      Double existing = nglProductionByYear.get(year);
      nglProductionByYear.put(year, existing != null ? existing + nglBbl : nglBbl);
    }
    updateProjectYears();
  }

  /**
   * Sets complete production profile from maps.
   *
   * @param oilByYear map of year to oil production in barrels
   * @param gasByYear map of year to gas production in Sm3
   * @param nglByYear map of year to NGL production in barrels (can be null)
   */
  public void setProductionProfile(Map<Integer, Double> oilByYear, Map<Integer, Double> gasByYear,
      Map<Integer, Double> nglByYear) {
    this.oilProductionByYear = oilByYear != null ? new LinkedHashMap<Integer, Double>(oilByYear)
        : new LinkedHashMap<Integer, Double>();
    this.gasProductionByYear = gasByYear != null ? new LinkedHashMap<Integer, Double>(gasByYear)
        : new LinkedHashMap<Integer, Double>();
    this.nglProductionByYear = nglByYear != null ? new LinkedHashMap<Integer, Double>(nglByYear)
        : new LinkedHashMap<Integer, Double>();
    updateProjectYears();
  }

  // ============================================================================
  // CALCULATION METHODS
  // ============================================================================

  /**
   * Calculates cash flow for the project.
   *
   * @param discountRate discount rate for NPV calculation (e.g., 0.08 for 8%)
   * @return cash flow result with all metrics
   */
  public CashFlowResult calculate(double discountRate) {
    if (firstYear == 0 || lastYear == 0) {
      throw new IllegalStateException("No CAPEX or production data set");
    }

    // Reset tax model loss carry-forward for new project
    taxModel.reset();

    List<AnnualCashFlow> annualCashFlows = new ArrayList<AnnualCashFlow>();
    double cumulativeCashFlow = 0.0;
    double npv = 0.0;
    int paybackYear = -1;
    double unrecoveredCosts = 0.0;
    FiscalParameters fiscalTerms = taxModel.getParameters();

    for (int year = firstYear; year <= lastYear; year++) {
      int projectYear = year - firstYear + 1;

      // Get production for this year
      double oilProd = getOrDefault(oilProductionByYear, year, 0.0);
      double gasProd = getOrDefault(gasProductionByYear, year, 0.0);
      double nglProd = getOrDefault(nglProductionByYear, year, 0.0);

      // Calculate revenue (in MUSD)
      double oilRevenue = oilProd * oilPriceUsdPerBbl / 1.0e6;
      double gasRevenue = gasProd * gasPriceUsdPerSm3 / 1.0e6;
      double nglRevenue = nglProd * nglPriceUsdPerBbl / 1.0e6;
      double grossRevenue = oilRevenue + gasRevenue + nglRevenue;

      // Calculate tariffs (in MUSD)
      double oilTariffCost = oilProd * oilTariffUsdPerBbl / 1.0e6;
      double gasTariffCost = gasProd * gasTariffUsdPerSm3 / 1.0e6;
      double tariff = oilTariffCost + gasTariffCost;

      // Calculate non-transport processing and service fees (in MUSD)
      double processingFee = commodityFeeSchedule.calculateAnnualFeeMusd(oilProd, gasProd, nglProd);

      // Net revenue after tariff and processing fees
      double netRevenue = grossRevenue - tariff - processingFee;

      // Get CAPEX for this year
      double capex = getOrDefault(capexByYear, year, 0.0);

      // Calculate OPEX
      double boe = oilProd + nglProd + OilEquivalent.gasSm3ToBoe(gasProd);
      double fixedOpex = fixedOpexStartYear == 0 || year >= fixedOpexStartYear ? fixedOpexPerYear : 0.0;
      double capexOpex = year >= opexPercentStartYear ? totalCapex * opexPercentOfCapex : 0.0;
      double opex = fixedOpex + capexOpex + (boe * variableOpexPerBoe / 1.0e6);

      // Calculate depreciation and uplift
      double depreciation = calculateDepreciation(year);
      double uplift = calculateUplift(year);

      // Production sharing: costs are recovered up to the limit, and the State gets its share of the rest
      double stateProfitShare = 0.0;
      if (fiscalTerms.isPscSystem()) {
        double afterRoyalty = Math.max(0.0, netRevenue - taxModel.calculateRoyalty(netRevenue));
        unrecoveredCosts += capex + opex;
        double recovered = Math.min(fiscalTerms.getCostRecoveryLimit() * afterRoyalty, unrecoveredCosts);
        unrecoveredCosts -= recovered;
        stateProfitShare = fiscalTerms.getProfitShareGovernment() * (afterRoyalty - recovered);
      }

      // Taxes from the country-specific tax model. The share of the State is not income for the contractor.
      TaxModel.TaxResult taxResult = taxModel.calculateTax(netRevenue, opex + stateProfitShare, depreciation, uplift);
      double royalty = taxResult.getRoyalty();

      // Cash flow before royalty, State share and tax
      double preTaxCashFlow = netRevenue - opex - capex;

      double afterTaxCashFlow = preTaxCashFlow - royalty - stateProfitShare - taxResult.getTotalTax();

      // Cumulative cash flow
      cumulativeCashFlow += afterTaxCashFlow;

      // Discounted cash flow
      double discountFactor = 1.0 / Math.pow(1.0 + discountRate, projectYear);
      double discountedCashFlow = afterTaxCashFlow * discountFactor;
      npv += discountedCashFlow;

      // Track payback
      if (paybackYear < 0 && cumulativeCashFlow >= 0) {
        paybackYear = year;
      }

      // Create annual record
      AnnualCashFlow annual = new AnnualCashFlow(year, grossRevenue, tariff, processingFee, netRevenue, capex, opex,
          depreciation, uplift, taxResult.getCorporateTax(), taxResult.getPetroleumTax(), taxResult.getTotalTax(),
          preTaxCashFlow, afterTaxCashFlow, cumulativeCashFlow, discountedCashFlow, royalty, stateProfitShare);
      annualCashFlows.add(annual);
    }

    // Calculate IRR
    List<Double> rates = findRatesOfReturn(annualCashFlows);
    double irr = Double.NaN;
    for (double rate : rates) {
      if (Double.isNaN(irr) || Math.abs(rate - discountRate) < Math.abs(irr - discountRate)) {
        irr = rate;
      }
    }

    // Calculate payback period
    double paybackYears = paybackYear > 0 ? paybackYear - firstYear + 1 : Double.NaN;

    CashFlowResult result = new CashFlowResult(annualCashFlows, npv, irr, paybackYears, discountRate, totalCapex,
        firstYear, lastYear);
    result.positiveRatesOfReturn = (int) rates.stream().filter(rate -> rate > 0.0).count();
    return result;
  }

  /**
   * Calculates NPV at specified discount rate.
   *
   * @param discountRate discount rate (e.g., 0.08 for 8%)
   * @return NPV in MUSD
   */
  public double calculateNPV(double discountRate) {
    return calculate(discountRate).getNpv();
  }

  /**
   * Calculates breakeven oil price for zero NPV. The prices of the project are the same afterwards.
   *
   * @param discountRate discount rate for NPV calculation
   * @return breakeven oil price in USD/bbl, or NaN when the project has no oil, is profitable at price zero, or loses
   * money at every price
   */
  public double calculateBreakevenOilPrice(double discountRate) {
    double originalPrice = oilPriceUsdPerBbl;
    try {
      return findBreakevenPrice(oilProductionByYear, 200.0, price -> {
        oilPriceUsdPerBbl = price;
        return calculateNPV(discountRate);
      });
    } finally {
      oilPriceUsdPerBbl = originalPrice;
    }
  }

  /**
   * Calculates breakeven gas price for zero NPV. The prices of the project are the same afterwards.
   *
   * @param discountRate discount rate for NPV calculation
   * @return breakeven gas price in USD/Sm3, or NaN when the project has no gas, is profitable at price zero, or loses
   * money at every price
   */
  public double calculateBreakevenGasPrice(double discountRate) {
    double originalPrice = gasPriceUsdPerSm3;
    try {
      return findBreakevenPrice(gasProductionByYear, 1.0, price -> {
        gasPriceUsdPerSm3 = price;
        return calculateNPV(discountRate);
      });
    } finally {
      gasPriceUsdPerSm3 = originalPrice;
    }
  }

  /**
   * Finds the price where the net present value changes sign.
   *
   * @param production production of the product by year
   * @param firstUpperPrice price where the search for a positive value starts. It is doubled until the value is
   * positive
   * @param npvAtPrice net present value as a function of the price
   * @return price, or NaN when there is no such price
   */
  private static double findBreakevenPrice(Map<Integer, Double> production, double firstUpperPrice,
      DoubleUnaryOperator npvAtPrice) {
    if (production.values().stream().noneMatch(volume -> volume > 0.0)) {
      return Double.NaN;
    }
    double initial = npvAtPrice.applyAsDouble(0.0);
    if (initial == 0.0) {
      return 0.0;
    }
    if (!Double.isFinite(initial) || initial > 0.0) {
      return Double.NaN;
    }
    double low = 0.0;
    double high = firstUpperPrice;
    for (int i = 0; i < 12 && npvAtPrice.applyAsDouble(high) < 0.0; i++) {
      low = high;
      high *= 2.0;
    }
    if (npvAtPrice.applyAsDouble(high) < 0.0) {
      return Double.NaN;
    }
    while (high - low > 1.0e-6 * high) {
      double mid = 0.5 * (low + high);
      if (npvAtPrice.applyAsDouble(mid) < 0.0) {
        low = mid;
      } else {
        high = mid;
      }
    }
    return high;
  }

  // ============================================================================
  // PRIVATE HELPER METHODS
  // ============================================================================

  private void updateProjectYears() {
    int minYear = Integer.MAX_VALUE;
    int maxYear = Integer.MIN_VALUE;

    for (Integer year : capexByYear.keySet()) {
      minYear = Math.min(minYear, year);
      maxYear = Math.max(maxYear, year);
    }
    for (Integer year : oilProductionByYear.keySet()) {
      minYear = Math.min(minYear, year);
      maxYear = Math.max(maxYear, year);
    }
    for (Integer year : gasProductionByYear.keySet()) {
      minYear = Math.min(minYear, year);
      maxYear = Math.max(maxYear, year);
    }
    for (Integer year : nglProductionByYear.keySet()) {
      minYear = Math.min(minYear, year);
      maxYear = Math.max(maxYear, year);
    }

    if (minYear != Integer.MAX_VALUE) {
      firstYear = minYear;
    }
    if (maxYear != Integer.MIN_VALUE) {
      lastYear = maxYear;
    }
  }

  private double getOrDefault(Map<Integer, Double> map, Integer key, double defaultValue) {
    Double value = map.get(key);
    return value != null ? value : defaultValue;
  }

  /**
   * Adds up the depreciation in one calendar year for all investments made so far.
   *
   * <p>
   * Each investment has its own schedule, which starts in the year of the investment. The tax model gives the amount
   * for year 1, 2, 3 and so on of that schedule.
   * </p>
   *
   * @param year calendar year
   * @return depreciation in MUSD
   */
  private double calculateDepreciation(int year) {
    double totalDepreciation = 0.0;
    int lastDepreciationYear = lastYearOfDepreciationSchedule();

    for (Map.Entry<Integer, Double> entry : capexByYear.entrySet()) {
      int capexYear = entry.getKey();
      double capex = entry.getValue();
      int depYear = year - capexYear + 1;

      if (depYear >= 1 && depYear <= lastDepreciationYear) {
        totalDepreciation += taxModel.calculateDepreciation(capex, depYear);
      }
    }

    return totalDepreciation;
  }

  /**
   * Finds how long the tax model must be asked for depreciation of one investment.
   *
   * <p>
   * A declining balance takes a fixed share of what is left each year, so it never ends. Immediate expensing always
   * happens in the first year. The number of depreciation years has a meaning only for the other methods, and is often
   * zero for these two.
   * </p>
   *
   * @return last year of the schedule, counted from the year of the investment as 1
   */
  private int lastYearOfDepreciationSchedule() {
    FiscalParameters parameters = taxModel.getParameters();
    switch (parameters.getDepreciationMethod()) {
    case DECLINING_BALANCE:
      return Integer.MAX_VALUE;
    case IMMEDIATE:
      return 1;
    default:
      return parameters.getDepreciationYears();
    }
  }

  private double calculateUplift(int year) {
    double totalUplift = 0.0;
    FiscalParameters parameters = taxModel.getParameters();
    int upliftYears = parameters.isCashFlowResourceTax() ? lastYearOfDepreciationSchedule()
        : parameters.getUpliftYears();

    for (Map.Entry<Integer, Double> entry : capexByYear.entrySet()) {
      int capexYear = entry.getKey();
      double capex = entry.getValue();
      int upliftYear = year - capexYear + 1;

      if (upliftYear >= 1 && upliftYear <= upliftYears) {
        totalUplift += taxModel.calculateUplift(capex, upliftYear);
      }
    }

    return totalUplift;
  }

  /**
   * Finds all rates of return between -99 % and 1,000 % per year.
   *
   * <p>
   * Treat the annual cash flows as a polynomial in the discount factor. A removal cost can give two nearby roots or a
   * repeated root, which a grid of sign changes can miss.
   * </p>
   *
   * @param cashFlows annual cash flows
   * @return rates as fractions, in falling order
   */
  private static List<Double> findRatesOfReturn(List<AnnualCashFlow> cashFlows) {
    double[] amounts = new double[cashFlows.size()];
    for (int i = 0; i < amounts.length; i++) {
      amounts[i] = cashFlows.get(i).getAfterTaxCashFlow();
    }
    List<Double> rates = new ArrayList<>();
    for (double factor : discountRoots(amounts)) {
      rates.add(1.0 / factor - 1.0);
    }
    return rates;
  }

  /**
   * Isolates positive roots on the supported discount interval. With one sign change there is at most one positive
   * root. Otherwise, derivative roots divide the interval into monotone sections and can themselves be roots.
   *
   * @param coefficients ascending powers of the discount factor
   * @return distinct discount factors in increasing order
   */
  private static List<Double> discountRoots(double[] coefficients) {
    int changes = 0;
    double previous = 0.0;
    List<Double> roots = new ArrayList<>();
    for (double amount : coefficients) {
      if (!Double.isFinite(amount)) {
        return roots;
      }
      if (amount != 0.0) {
        if (previous != 0.0 && Math.signum(previous) != Math.signum(amount)) {
          changes++;
        }
        previous = amount;
      }
    }
    if (changes == 0) {
      return roots;
    }
    List<Double> limits = new ArrayList<>();
    if (changes > 1) {
      double[] derivative = new double[coefficients.length - 1];
      for (int i = 1; i < coefficients.length; i++) {
        derivative[i - 1] = coefficients[i] * ((double) i / derivative.length);
      }
      limits = discountRoots(derivative);
    }
    limits.add(100.0);
    double low = 1.0 / 11.0;
    double left = discountedBalance(coefficients, low);
    if (left == 0.0) {
      roots.add(low);
    }
    for (double high : limits) {
      if (high <= low) {
        continue;
      }
      double right = discountedBalance(coefficients, high);
      if (right == 0.0) {
        roots.add(high);
      } else if (left * right < 0.0) {
        double a = low;
        double b = high;
        while (b - a > 1.0e-13 * b) {
          double middle = (a + b) * 0.5;
          double value = discountedBalance(coefficients, middle);
          if (value == 0.0) {
            a = middle;
            b = middle;
          } else if (left * value > 0.0) {
            a = middle;
          } else {
            b = middle;
          }
        }
        roots.add((a + b) * 0.5);
      }
      low = high;
      left = right;
    }
    return roots;
  }

  /**
   * Evaluates the signed balance relative to absolute flows. Reverse the polynomial above unity to avoid overflow on
   * long projects. Only regard a residual at floating-point precision as zero.
   *
   * @param amounts cash flows in chronological order
   * @param factor discount factor for one year
   * @return relative signed balance
   */
  private static double discountedBalance(double[] amounts, double factor) {
    double sum = 0.0;
    double scale = 0.0;
    double multiplier = factor > 1.0 ? 1.0 / factor : factor;
    for (int i = 0; i < amounts.length; i++) {
      double amount = amounts[factor > 1.0 ? i : amounts.length - 1 - i];
      sum = sum * multiplier + amount;
      scale = scale * multiplier + Math.abs(amount);
    }
    return Math.abs(sum) <= 8.0 * Math.ulp(scale) ? 0.0 : sum / scale;
  }

  // ============================================================================
  // GETTERS AND SETTERS
  // ============================================================================

  /**
   * Gets the tax model.
   *
   * @return tax model
   */
  public TaxModel getTaxModel() {
    return taxModel;
  }

  /**
   * Sets the tax model.
   *
   * @param taxModel tax model to use
   */
  public void setTaxModel(TaxModel taxModel) {
    this.taxModel = taxModel != null ? taxModel : TaxModelRegistry.createModel("NO");
  }

  /**
   * Sets the tax model using a country code from the registry.
   *
   * @param countryCode country code (e.g., "NO", "UK", "BR", "US-GOM")
   * @throws IllegalArgumentException if country code is not registered
   */
  public void setTaxModel(String countryCode) {
    this.taxModel = TaxModelRegistry.createModel(countryCode);
  }

  /**
   * Gets the country code of the current tax model.
   *
   * @return country code
   */
  public String getCountryCode() {
    return taxModel.getCountryCode();
  }

  /**
   * Gets the country name of the current tax model.
   *
   * @return country name
   */
  public String getCountryName() {
    return taxModel.getCountryName();
  }

  /**
   * Gets total CAPEX.
   *
   * @return total CAPEX in MUSD
   */
  public double getTotalCapex() {
    return totalCapex;
  }

  /**
   * Gets the oil price.
   *
   * @return oil price in USD per barrel
   */
  public double getOilPrice() {
    return oilPriceUsdPerBbl;
  }

  /**
   * Gets the gas price.
   *
   * @return gas price in USD per Sm3
   */
  public double getGasPrice() {
    return gasPriceUsdPerSm3;
  }

  /**
   * Gets the NGL price.
   *
   * @return NGL price in USD per barrel
   */
  public double getNglPrice() {
    return nglPriceUsdPerBbl;
  }

  /**
   * Gets the gas transport tariff.
   *
   * @return gas tariff in USD per Sm3
   */
  public double getGasTariff() {
    return gasTariffUsdPerSm3;
  }

  /**
   * Gets the oil transport tariff.
   *
   * @return oil tariff in USD per barrel
   */
  public double getOilTariff() {
    return oilTariffUsdPerBbl;
  }

  /**
   * Gets the non-transport commodity processing and service fee schedule.
   *
   * @return immutable commodity fee schedule
   */
  public CommodityFeeSchedule getCommodityFeeSchedule() {
    return commodityFeeSchedule;
  }

  /**
   * Gets OPEX as a fraction of total CAPEX per year.
   *
   * @return OPEX fraction of CAPEX
   */
  public double getOpexPercentOfCapex() {
    return opexPercentOfCapex;
  }

  /**
   * Gets fixed annual OPEX.
   *
   * @return fixed OPEX in MUSD per year
   */
  public double getFixedOpexPerYear() {
    return fixedOpexPerYear;
  }

  /**
   * Gets variable OPEX.
   *
   * @return variable OPEX in USD per BOE
   */
  public double getVariableOpexPerBoe() {
    return variableOpexPerBoe;
  }

  /**
   * Gets the CAPEX schedule.
   *
   * @return defensive copy of year-to-CAPEX map in MUSD
   */
  public Map<Integer, Double> getCapexSchedule() {
    return new LinkedHashMap<Integer, Double>(capexByYear);
  }

  /**
   * Gets the annual oil production profile.
   *
   * @return defensive copy of year-to-oil-production map in barrels
   */
  public Map<Integer, Double> getOilProductionProfile() {
    return new LinkedHashMap<Integer, Double>(oilProductionByYear);
  }

  /**
   * Gets the annual gas production profile.
   *
   * @return defensive copy of year-to-gas-production map in Sm3
   */
  public Map<Integer, Double> getGasProductionProfile() {
    return new LinkedHashMap<Integer, Double>(gasProductionByYear);
  }

  /**
   * Gets the annual NGL production profile.
   *
   * @return defensive copy of year-to-NGL-production map in barrels
   */
  public Map<Integer, Double> getNglProductionProfile() {
    return new LinkedHashMap<Integer, Double>(nglProductionByYear);
  }

  /**
   * Gets the first project year represented by CAPEX or production data.
   *
   * @return first project year, or 0 if no project data is set
   */
  public int getFirstYear() {
    return firstYear;
  }

  /**
   * Gets the last project year represented by CAPEX or production data.
   *
   * @return last project year, or 0 if no project data is set
   */
  public int getLastYear() {
    return lastYear;
  }

  /**
   * Creates a defensive copy preserving prices, tariffs, OPEX, CAPEX timing, and production.
   *
   * @return copied cash-flow engine with independent maps and tax model state reset
   */
  public CashFlowEngine copy() {
    CashFlowEngine clone = new CashFlowEngine(copyTaxModel(taxModel));
    clone.setOilPrice(oilPriceUsdPerBbl);
    clone.setGasPrice(gasPriceUsdPerSm3);
    clone.setNglPrice(nglPriceUsdPerBbl);
    clone.setGasTariff(gasTariffUsdPerSm3);
    clone.setOilTariff(oilTariffUsdPerBbl);
    clone.setCommodityFeeSchedule(commodityFeeSchedule);
    // Copied without the range check, so that an engine with scaled OPEX can be copied too.
    clone.opexPercentOfCapex = opexPercentOfCapex;
    clone.setFixedOpexPerYear(fixedOpexPerYear);
    clone.setFixedOpexStartYear(fixedOpexStartYear);
    clone.setOpexPercentStartYear(opexPercentStartYear);
    clone.setVariableOpexPerBoe(variableOpexPerBoe);
    clone.setCapexSchedule(capexByYear);
    clone.setProductionProfile(oilProductionByYear, gasProductionByYear, nglProductionByYear);
    return clone;
  }

  /**
   * Copies a tax model configuration while resetting accumulated calculation state.
   *
   * @param source tax model to copy
   * @return copied tax model
   */
  private TaxModel copyTaxModel(TaxModel source) {
    if (source instanceof NorwegianTaxModel) {
      NorwegianTaxModel norwegian = (NorwegianTaxModel) source;
      NorwegianTaxModel copy = new NorwegianTaxModel(norwegian.getCorporateTaxRate(), norwegian.getPetroleumTaxRate());
      copy.setUpliftRate(norwegian.getUpliftRate());
      copy.setUpliftYears(norwegian.getUpliftYears());
      copy.setDepreciationYears(norwegian.getDepreciationYears());
      return copy;
    }
    return TaxModelRegistry.createModel(source.getCountryCode());
  }

  // ============================================================================
  // INNER CLASS - ANNUAL CASH FLOW
  // ============================================================================

  /**
   * Represents cash flow for a single year.
   */
  public static final class AnnualCashFlow implements Serializable {
    private static final long serialVersionUID = 1000L;

    private final int year;
    private final double grossRevenue;
    private final double tariff;
    private final double processingFee;
    private final double netRevenue;
    private final double capex;
    private final double opex;
    private final double depreciation;
    private final double uplift;
    private final double corporateTax;
    private final double petroleumTax;
    private final double totalTax;
    private final double preTaxCashFlow;
    private final double afterTaxCashFlow;
    private final double cumulativeCashFlow;
    private final double discountedCashFlow;
    private final double royalty;
    private final double stateProfitShare;

    /**
     * Creates a new annual cash flow record without royalty and production sharing.
     *
     * @param year the year
     * @param grossRevenue gross revenue (MUSD)
     * @param tariff tariff costs (MUSD)
     * @param processingFee processing and service fees (MUSD)
     * @param netRevenue net revenue after tariff and processing fees (MUSD)
     * @param capex capital expenditure (MUSD)
     * @param opex operating expenditure (MUSD)
     * @param depreciation depreciation deduction (MUSD)
     * @param uplift uplift deduction (MUSD)
     * @param corporateTax corporate tax (MUSD)
     * @param petroleumTax petroleum tax (MUSD)
     * @param totalTax total tax (MUSD)
     * @param preTaxCashFlow pre-tax cash flow (MUSD)
     * @param afterTaxCashFlow after-tax cash flow (MUSD)
     * @param cumulativeCashFlow cumulative cash flow (MUSD)
     * @param discountedCashFlow discounted cash flow (MUSD)
     */
    public AnnualCashFlow(int year, double grossRevenue, double tariff, double processingFee, double netRevenue,
        double capex, double opex, double depreciation, double uplift, double corporateTax, double petroleumTax,
        double totalTax, double preTaxCashFlow, double afterTaxCashFlow, double cumulativeCashFlow,
        double discountedCashFlow) {
      this(year, grossRevenue, tariff, processingFee, netRevenue, capex, opex, depreciation, uplift, corporateTax,
          petroleumTax, totalTax, preTaxCashFlow, afterTaxCashFlow, cumulativeCashFlow, discountedCashFlow, 0.0, 0.0);
    }

    /**
     * Creates a new annual cash flow record.
     *
     * @param year the year
     * @param grossRevenue gross revenue (MUSD)
     * @param tariff tariff costs (MUSD)
     * @param processingFee processing and service fees (MUSD)
     * @param netRevenue net revenue after tariff and processing fees (MUSD)
     * @param capex capital expenditure (MUSD)
     * @param opex operating expenditure (MUSD)
     * @param depreciation depreciation deduction (MUSD)
     * @param uplift uplift deduction (MUSD)
     * @param corporateTax corporate tax (MUSD)
     * @param petroleumTax petroleum tax (MUSD)
     * @param totalTax total tax (MUSD)
     * @param preTaxCashFlow cash flow before royalty, State share and tax (MUSD)
     * @param afterTaxCashFlow after-tax cash flow (MUSD)
     * @param cumulativeCashFlow cumulative cash flow (MUSD)
     * @param discountedCashFlow discounted cash flow (MUSD)
     * @param royalty royalty (MUSD)
     * @param stateProfitShare share of the State in the profit oil and gas (MUSD)
     */
    public AnnualCashFlow(int year, double grossRevenue, double tariff, double processingFee, double netRevenue,
        double capex, double opex, double depreciation, double uplift, double corporateTax, double petroleumTax,
        double totalTax, double preTaxCashFlow, double afterTaxCashFlow, double cumulativeCashFlow,
        double discountedCashFlow, double royalty, double stateProfitShare) {
      this.royalty = royalty;
      this.stateProfitShare = stateProfitShare;
      this.year = year;
      this.grossRevenue = grossRevenue;
      this.tariff = tariff;
      this.processingFee = processingFee;
      this.netRevenue = netRevenue;
      this.capex = capex;
      this.opex = opex;
      this.depreciation = depreciation;
      this.uplift = uplift;
      this.corporateTax = corporateTax;
      this.petroleumTax = petroleumTax;
      this.totalTax = totalTax;
      this.preTaxCashFlow = preTaxCashFlow;
      this.afterTaxCashFlow = afterTaxCashFlow;
      this.cumulativeCashFlow = cumulativeCashFlow;
      this.discountedCashFlow = discountedCashFlow;
    }

    public int getYear() {
      return year;
    }

    /**
     * Gets the royalty. It is a share of the revenue after tariffs and processing fees.
     *
     * @return royalty (MUSD)
     */
    public double getRoyalty() {
      return royalty;
    }

    /**
     * Gets the share of the State in the profit oil and gas of a production sharing contract.
     *
     * @return State share (MUSD), zero without production sharing
     */
    public double getStateProfitShare() {
      return stateProfitShare;
    }

    public double getGrossRevenue() {
      return grossRevenue;
    }

    public double getTariff() {
      return tariff;
    }

    /**
     * Gets processing and service fees.
     *
     * @return processing and service fees in MUSD
     */
    public double getProcessingFee() {
      return processingFee;
    }

    public double getNetRevenue() {
      return netRevenue;
    }

    public double getCapex() {
      return capex;
    }

    public double getOpex() {
      return opex;
    }

    public double getDepreciation() {
      return depreciation;
    }

    public double getUplift() {
      return uplift;
    }

    public double getCorporateTax() {
      return corporateTax;
    }

    public double getPetroleumTax() {
      return petroleumTax;
    }

    public double getTotalTax() {
      return totalTax;
    }

    public double getPreTaxCashFlow() {
      return preTaxCashFlow;
    }

    public double getAfterTaxCashFlow() {
      return afterTaxCashFlow;
    }

    public double getCumulativeCashFlow() {
      return cumulativeCashFlow;
    }

    public double getDiscountedCashFlow() {
      return discountedCashFlow;
    }
  }

  // ============================================================================
  // INNER CLASS - CASH FLOW RESULT
  // ============================================================================

  /**
   * Complete result of cash flow calculation.
   */
  public static final class CashFlowResult implements Serializable {
    private static final long serialVersionUID = 1000L;
    /** Number of positive rates of return. */
    private int positiveRatesOfReturn;

    private final List<AnnualCashFlow> annualCashFlows;
    private final double npv;
    private final double irr;
    private final double paybackYears;
    private final double discountRate;
    private final double totalCapex;
    private final int firstYear;
    private final int lastYear;

    /**
     * Creates a new cash flow result.
     *
     * @param annualCashFlows list of annual cash flows
     * @param npv net present value (MUSD)
     * @param irr internal rate of return
     * @param paybackYears payback period in years
     * @param discountRate discount rate used
     * @param totalCapex total capital expenditure (MUSD)
     * @param firstYear first year of project
     * @param lastYear last year of project
     */
    public CashFlowResult(List<AnnualCashFlow> annualCashFlows, double npv, double irr, double paybackYears,
        double discountRate, double totalCapex, int firstYear, int lastYear) {
      this.annualCashFlows = Collections.unmodifiableList(new ArrayList<AnnualCashFlow>(annualCashFlows));
      this.npv = npv;
      this.irr = irr;
      this.paybackYears = paybackYears;
      this.discountRate = discountRate;
      this.totalCapex = totalCapex;
      this.firstYear = firstYear;
      this.lastYear = lastYear;
    }

    /**
     * Gets all annual cash flows.
     *
     * @return unmodifiable list of annual cash flows
     */
    public List<AnnualCashFlow> getAnnualCashFlows() {
      return annualCashFlows;
    }

    /**
     * Gets the NPV.
     *
     * @return NPV in MUSD
     */
    public double getNpv() {
      return npv;
    }

    /**
     * Gets the internal rate of return.
     *
     * @return rate as a fraction, or NaN when the project has none. With several rates, the one nearest to the discount
     * rate
     */
    public double getIrr() {
      return irr;
    }

    /**
     * Tells if the project has more than one positive rate of return, for example because of a removal cost at the end.
     * The rate of return is then a poor measure of the project.
     *
     * @return true when there is more than one
     */
    public boolean hasSeveralRatesOfReturn() {
      return positiveRatesOfReturn > 1;
    }

    /**
     * Gets the payback period.
     *
     * @return payback period in years
     */
    public double getPaybackYears() {
      return paybackYears;
    }

    /**
     * Gets the discount rate used.
     *
     * @return discount rate
     */
    public double getDiscountRate() {
      return discountRate;
    }

    /**
     * Gets total CAPEX.
     *
     * @return total CAPEX in MUSD
     */
    public double getTotalCapex() {
      return totalCapex;
    }

    /**
     * Gets total revenue over project life.
     *
     * @return total revenue in MUSD
     */
    public double getTotalRevenue() {
      double total = 0.0;
      for (AnnualCashFlow cf : annualCashFlows) {
        total += cf.getGrossRevenue();
      }
      return total;
    }

    /**
     * Gets total tax paid over project life.
     *
     * @return total tax in MUSD
     */
    public double getTotalTax() {
      double total = 0.0;
      for (AnnualCashFlow cf : annualCashFlows) {
        total += cf.getTotalTax();
      }
      return total;
    }

    /**
     * Gets the investment that is not yet depreciated when the project ends.
     *
     * <p>
     * It is not deducted from any tax in this calculation. A declining balance always leaves something, and other
     * methods do when the project is shorter than the depreciation period. Some countries let the owner deduct the rest
     * when the field is closed. In that case the tax here is too high.
     * </p>
     *
     * @return remaining balance in MUSD
     */
    public double getUndepreciatedCapex() {
      double depreciated = 0.0;
      for (AnnualCashFlow cf : annualCashFlows) {
        depreciated += cf.getDepreciation();
      }
      return Math.max(0.0, totalCapex - depreciated);
    }

    /**
     * Gets project duration.
     *
     * @return project duration in years
     */
    public int getProjectDuration() {
      return lastYear - firstYear + 1;
    }

    /**
     * Generates a summary string.
     *
     * @return formatted summary
     */
    public String getSummary() {
      StringBuilder sb = new StringBuilder();
      sb.append("=== Cash Flow Summary ===\n");
      sb.append(String.format("Project period: %d - %d (%d years)\n", firstYear, lastYear, getProjectDuration()));
      sb.append(String.format("Total CAPEX: %.1f MUSD\n", totalCapex));
      sb.append(String.format("Total Revenue: %.1f MUSD\n", getTotalRevenue()));
      sb.append(String.format("Total Tax: %.1f MUSD\n", getTotalTax()));
      sb.append(String.format("NPV @ %.1f%%: %.1f MUSD\n", discountRate * 100, npv));
      sb.append(String.format("IRR: %.1f%%\n", irr * 100));
      if (!Double.isNaN(paybackYears)) {
        sb.append(String.format("Payback: %.1f years\n", paybackYears));
      }
      return sb.toString();
    }

    /**
     * Generates markdown table of annual cash flows.
     *
     * @return markdown formatted table
     */
    public String toMarkdownTable() {
      StringBuilder sb = new StringBuilder();
      sb.append("| Year | Revenue | CAPEX | OPEX | Tax | Cash Flow | Cumulative | DCF |\n");
      sb.append("|------|---------|-------|------|-----|-----------|------------|-----|\n");

      for (AnnualCashFlow cf : annualCashFlows) {
        sb.append(String.format("| %d | %.1f | %.1f | %.1f | %.1f | %.1f | %.1f | %.1f |\n", cf.getYear(),
            cf.getGrossRevenue(), cf.getCapex(), cf.getOpex(), cf.getTotalTax(), cf.getAfterTaxCashFlow(),
            cf.getCumulativeCashFlow(), cf.getDiscountedCashFlow()));
      }

      return sb.toString();
    }

    @Override
    public String toString() {
      return getSummary();
    }
  }
}

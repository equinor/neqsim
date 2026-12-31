package neqsim.process.fielddevelopment.economics;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Sensitivity and uncertainty analysis for field development economics.
 *
 * <p>
 * This class provides tools for analyzing the uncertainty in economic metrics (NPV, IRR, payback) through sensitivity
 * analysis, scenario analysis, and Monte Carlo simulation.
 * </p>
 *
 * <h2>Analysis Types</h2>
 * <ul>
 * <li><b>Sensitivity Analysis</b>: Varies one parameter at a time to understand individual impact (tornado
 * diagrams)</li>
 * <li><b>Scenario Analysis</b>: Evaluates discrete scenarios (low, base, high cases)</li>
 * <li><b>Monte Carlo Simulation</b>: Probabilistic analysis with random sampling from distributions</li>
 * </ul>
 *
 * <h2>Example Usage</h2>
 *
 * <pre>{@code
 * // Set up base case engine
 * CashFlowEngine baseCase = new CashFlowEngine("NO");
 * baseCase.setCapex(800, 2025);
 * baseCase.setOilPrice(75.0);
 * // ... configure production, etc.
 *
 * // Create analyzer
 * SensitivityAnalyzer analyzer = new SensitivityAnalyzer(baseCase, 0.08);
 *
 * // Tornado analysis (+/-20% variation)
 * TornadoResult tornado = analyzer.tornadoAnalysis(0.20);
 * System.out.println(tornado.toMarkdownTable());
 *
 * // Monte Carlo simulation
 * analyzer.setOilPriceDistribution(60.0, 90.0); // Uniform distribution
 * analyzer.setCapexDistribution(700, 900);
 * MonteCarloResult mc = analyzer.monteCarloAnalysis(1000);
 * System.out.println("NPV low case: " + mc.getNpvLow()); // 10th percentile
 * System.out.println("NPV median: " + mc.getNpvP50());
 * System.out.println("NPV high case: " + mc.getNpvHigh()); // 90th percentile
 * }</pre>
 *
 * <h2>Meaning of P10 and P90</h2>
 *
 * <p>
 * P10 and P90 in this class are statistical percentiles: P10 is the low case, with 10 % of the outcomes below it. This
 * is the same as in {@code MonteCarloRunner}. SPE-PRMS and {@link PscBidEconomics} name the cases after the probability
 * of exceedance, where P90 is the low case. Use {@link MonteCarloResult#getNpvLow()} and
 * {@link MonteCarloResult#getNpvHigh()} to be independent of the naming.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 * @see CashFlowEngine
 */
public class SensitivityAnalyzer implements Serializable {
  private static final long serialVersionUID = 1000L;

  // ============================================================================
  // INSTANCE VARIABLES
  // ============================================================================

  /** Base case engine (used as template). */
  private final CashFlowEngine baseCase;

  /** Discount rate for NPV calculations. */
  private final double discountRate;

  /** Base case NPV for comparison. */
  private final double baseCaseNpv;

  // Monte Carlo distribution parameters
  private double oilPriceMin;
  private double oilPriceMax;
  private double gasPriceMin;
  private double gasPriceMax;
  private double capexMin;
  private double capexMax;
  private double opexFactorMin;
  private double opexFactorMax;
  private double productionFactorMin;
  private double productionFactorMax;

  /** Random number generator for Monte Carlo. */
  private Random random;

  // ============================================================================
  // CONSTRUCTORS
  // ============================================================================

  /**
   * Creates a new sensitivity analyzer for the given base case.
   *
   * @param baseCase the configured cash flow engine representing the base case
   * @param discountRate discount rate for NPV calculations
   */
  public SensitivityAnalyzer(CashFlowEngine baseCase, double discountRate) {
    if (baseCase == null) {
      throw new IllegalArgumentException("Base case cannot be null");
    }
    this.baseCase = baseCase;
    this.discountRate = discountRate;
    this.baseCaseNpv = baseCase.calculateNPV(discountRate);
    this.random = new Random();

    // Initialize distributions to base case (no variation)
    initializeDefaultDistributions();
  }

  private void initializeDefaultDistributions() {
    // Will be set when setXxxDistribution is called
    this.oilPriceMin = 0;
    this.oilPriceMax = 0;
    this.gasPriceMin = 0;
    this.gasPriceMax = 0;
    this.capexMin = 0;
    this.capexMax = 0;
    this.opexFactorMin = 1.0;
    this.opexFactorMax = 1.0;
    this.productionFactorMin = 1.0;
    this.productionFactorMax = 1.0;
  }

  // ============================================================================
  // TORNADO (SENSITIVITY) ANALYSIS
  // ============================================================================

  /**
   * Performs tornado analysis by varying each parameter by the specified percentage.
   *
   * <p>
   * Each parameter is varied independently while holding others constant. Results show the NPV impact of low and high
   * cases for each parameter.
   * </p>
   *
   * <p>
   * The OPEX row varies the complete operating cost: the share of CAPEX, the fixed yearly amount and the amount per
   * barrel together. Its name lists the terms that are in use, for example {@code OPEX (%CAPEX + MUSD/yr)}.
   * </p>
   *
   * @param variationPercent variation as a fraction from 0 to 1 (e.g., 0.20 for +/-20%)
   * @return tornado analysis result
   * @throws IllegalArgumentException if the variation is not a number from 0 to 1, for example 20 given for 20 %
   */
  public TornadoResult tornadoAnalysis(double variationPercent) {
    // Above 1 the low case would have negative prices and costs. The negated test also refuses NaN.
    if (!(variationPercent >= 0.0 && variationPercent <= 1.0)) {
      throw new IllegalArgumentException(
          "Tornado variation must be a fraction from 0 to 1, but was " + variationPercent + ". Use 0.20 for +/-20 %.");
    }
    List<TornadoItem> items = new ArrayList<TornadoItem>();

    // Oil price sensitivity
    items.add(analyzeParameter("Oil Price (USD/bbl)", variationPercent, new ParameterSetter() {
      @Override
      public void set(CashFlowEngine engine, double factor) {
        engine.setOilPrice(baseCase.getOilPrice() * factor);
      }
    }));

    // Gas price sensitivity
    items.add(analyzeParameter("Gas Price (USD/Sm3)", variationPercent, new ParameterSetter() {
      @Override
      public void set(CashFlowEngine engine, double factor) {
        engine.setGasPrice(baseCase.getGasPrice() * factor);
      }
    }));

    // CAPEX sensitivity
    items.add(analyzeParameter("CAPEX (MUSD)", variationPercent, new ParameterSetter() {
      @Override
      public void set(CashFlowEngine engine, double factor) {
        scaleCapexSchedule(engine, factor);
      }
    }));

    // OPEX sensitivity. The engine is a fresh copy of the base case, so its OPEX is scaled once.
    items.add(analyzeParameter(describeOpexBasis(), variationPercent, new ParameterSetter() {
      @Override
      public void set(CashFlowEngine engine, double factor) {
        engine.scaleOpex(factor);
      }
    }));

    // Sort by absolute NPV swing (largest impact first)
    Collections.sort(items, new Comparator<TornadoItem>() {
      @Override
      public int compare(TornadoItem a, TornadoItem b) {
        return Double.compare(b.getSwing(), a.getSwing());
      }
    });

    return new TornadoResult(baseCaseNpv, variationPercent, items);
  }

  /**
   * Analyzes a single parameter's sensitivity.
   *
   * @param name parameter name
   * @param variationPercent variation percentage
   * @param setter parameter setter function
   * @return tornado item with low/high NPV values
   */
  private TornadoItem analyzeParameter(String name, double variationPercent, ParameterSetter setter) {
    // Low case
    CashFlowEngine lowCase = cloneEngine();
    setter.set(lowCase, 1.0 - variationPercent);
    double lowNpv = lowCase.calculateNPV(discountRate);

    // High case
    CashFlowEngine highCase = cloneEngine();
    setter.set(highCase, 1.0 + variationPercent);
    double highNpv = highCase.calculateNPV(discountRate);

    return new TornadoItem(name, lowNpv, highNpv, baseCaseNpv);
  }

  // ============================================================================
  // SCENARIO ANALYSIS
  // ============================================================================

  /**
   * Performs three-scenario analysis (low, base, high).
   *
   * @param lowOilPrice low case oil price
   * @param highOilPrice high case oil price
   * @param lowGasPrice low case gas price
   * @param highGasPrice high case gas price
   * @param capexContingency additional CAPEX for low case (e.g., 0.20 for 20% overrun)
   * @return scenario analysis result
   */
  public ScenarioResult scenarioAnalysis(double lowOilPrice, double highOilPrice, double lowGasPrice,
      double highGasPrice, double capexContingency) {
    // Low case: low prices, high CAPEX
    CashFlowEngine lowCase = cloneEngine();
    lowCase.setOilPrice(lowOilPrice);
    lowCase.setGasPrice(lowGasPrice);
    scaleCapexSchedule(lowCase, 1.0 + capexContingency);
    double lowNpv = lowCase.calculateNPV(discountRate);
    CashFlowEngine.CashFlowResult lowResult = lowCase.calculate(discountRate);

    // High case: high prices, base CAPEX
    CashFlowEngine highCase = cloneEngine();
    highCase.setOilPrice(highOilPrice);
    highCase.setGasPrice(highGasPrice);
    double highNpv = highCase.calculateNPV(discountRate);
    CashFlowEngine.CashFlowResult highResult = highCase.calculate(discountRate);

    // Base case result
    CashFlowEngine.CashFlowResult baseResult = baseCase.calculate(discountRate);

    return new ScenarioResult(lowNpv, lowResult.getIrr(), baseCaseNpv, baseResult.getIrr(), highNpv,
        highResult.getIrr());
  }

  // ============================================================================
  // MONTE CARLO ANALYSIS
  // ============================================================================

  /**
   * Sets oil price distribution for Monte Carlo simulation.
   *
   * @param minPrice minimum oil price (USD/bbl)
   * @param maxPrice maximum oil price (USD/bbl)
   */
  public void setOilPriceDistribution(double minPrice, double maxPrice) {
    this.oilPriceMin = minPrice;
    this.oilPriceMax = maxPrice;
  }

  /**
   * Sets gas price distribution for Monte Carlo simulation.
   *
   * @param minPrice minimum gas price (USD/Sm3)
   * @param maxPrice maximum gas price (USD/Sm3)
   */
  public void setGasPriceDistribution(double minPrice, double maxPrice) {
    this.gasPriceMin = minPrice;
    this.gasPriceMax = maxPrice;
  }

  /**
   * Sets CAPEX distribution for Monte Carlo simulation.
   *
   * @param minCapex minimum CAPEX (MUSD)
   * @param maxCapex maximum CAPEX (MUSD)
   */
  public void setCapexDistribution(double minCapex, double maxCapex) {
    this.capexMin = minCapex;
    this.capexMax = maxCapex;
  }

  /**
   * Sets OPEX factor distribution for Monte Carlo simulation.
   *
   * <p>
   * The factor applies to the complete operating cost: the share of CAPEX, the fixed yearly amount and the amount per
   * barrel.
   * </p>
   *
   * @param minFactor minimum factor (e.g., 0.8 for -20%)
   * @param maxFactor maximum factor (e.g., 1.2 for +20%)
   */
  public void setOpexFactorDistribution(double minFactor, double maxFactor) {
    this.opexFactorMin = minFactor;
    this.opexFactorMax = maxFactor;
  }

  /**
   * Sets production factor distribution for Monte Carlo simulation.
   *
   * @param minFactor minimum factor (e.g., 0.8 for -20%)
   * @param maxFactor maximum factor (e.g., 1.2 for +20%)
   */
  public void setProductionFactorDistribution(double minFactor, double maxFactor) {
    this.productionFactorMin = minFactor;
    this.productionFactorMax = maxFactor;
  }

  /**
   * Sets the random seed for reproducible Monte Carlo results.
   *
   * @param seed random seed
   */
  public void setRandomSeed(long seed) {
    this.random = new Random(seed);
  }

  /**
   * Performs Monte Carlo simulation with the configured distributions.
   *
   * @param iterations number of simulation iterations
   * @return Monte Carlo result with statistics
   */
  public MonteCarloResult monteCarloAnalysis(int iterations) {
    if (iterations < 10) {
      throw new IllegalArgumentException("Need at least 10 iterations");
    }

    double[] npvValues = new double[iterations];
    double[] irrValues = new double[iterations];
    int positiveNpvCount = 0;

    for (int i = 0; i < iterations; i++) {
      CashFlowEngine trial = cloneEngine();

      // Sample from distributions
      if (oilPriceMax > oilPriceMin) {
        trial.setOilPrice(uniformRandom(oilPriceMin, oilPriceMax));
      }
      if (gasPriceMax > gasPriceMin) {
        trial.setGasPrice(uniformRandom(gasPriceMin, gasPriceMax));
      }
      if (capexMax > capexMin) {
        double sampledCapex = uniformRandom(capexMin, capexMax);
        double baseCapex = baseCase.getTotalCapex();
        if (baseCapex > 0.0) {
          scaleCapexSchedule(trial, sampledCapex / baseCapex);
        }
      }
      if (opexFactorMax > opexFactorMin) {
        trial.scaleOpex(uniformRandom(opexFactorMin, opexFactorMax));
      }
      if (productionFactorMax > productionFactorMin) {
        scaleProductionProfile(trial, uniformRandom(productionFactorMin, productionFactorMax));
      }

      // Calculate NPV and IRR
      try {
        CashFlowEngine.CashFlowResult result = trial.calculate(discountRate);
        npvValues[i] = result.getNpv();
        irrValues[i] = result.getIrr();
        if (npvValues[i] > 0) {
          positiveNpvCount++;
        }
      } catch (Exception e) {
        // Use base case values if calculation fails
        npvValues[i] = baseCaseNpv;
        irrValues[i] = 0.1;
      }
    }

    // Sort for percentile calculations
    Arrays.sort(npvValues);
    Arrays.sort(irrValues);

    // Calculate statistics
    double npvMean = mean(npvValues);
    double npvStdDev = stdDev(npvValues, npvMean);
    double npvP10 = percentile(npvValues, 10);
    double npvP50 = percentile(npvValues, 50);
    double npvP90 = percentile(npvValues, 90);

    double irrMean = mean(irrValues);
    double irrP10 = percentile(irrValues, 10);
    double irrP50 = percentile(irrValues, 50);
    double irrP90 = percentile(irrValues, 90);

    double probabilityPositiveNpv = (double) positiveNpvCount / iterations;

    return new MonteCarloResult(iterations, npvMean, npvStdDev, npvP10, npvP50, npvP90, irrMean, irrP10, irrP50, irrP90,
        probabilityPositiveNpv, npvValues);
  }

  // ============================================================================
  // BREAKEVEN ANALYSIS
  // ============================================================================

  /**
   * Calculates breakeven prices for zero NPV.
   *
   * @return breakeven result with oil and gas prices
   */
  public BreakevenResult breakevenAnalysis() {
    double breakevenOilPrice = baseCase.calculateBreakevenOilPrice(discountRate);
    double breakevenGasPrice = baseCase.calculateBreakevenGasPrice(discountRate);

    return new BreakevenResult(breakevenOilPrice, breakevenGasPrice, discountRate);
  }

  // ============================================================================
  // HELPER METHODS
  // ============================================================================

  /**
   * Creates a clone of the base case engine.
   *
   * @return a new CashFlowEngine instance with copied settings
   */
  private CashFlowEngine cloneEngine() {
    return baseCase.copy();
  }

  /**
   * Names the OPEX row of the tornado after the cost terms that contribute to the base case.
   *
   * <p>
   * The share of CAPEX has a default value, so it is often in use together with a fixed or variable OPEX that the user
   * has set. Listing every term makes this visible.
   * </p>
   *
   * @return row name with the units of all terms in use
   */
  private String describeOpexBasis() {
    List<String> terms = new ArrayList<String>();
    if (baseCase.getOpexPercentOfCapex() * baseCase.getTotalCapex() != 0.0) {
      terms.add("%CAPEX");
    }
    if (baseCase.getFixedOpexPerYear() != 0.0) {
      terms.add("MUSD/yr");
    }
    if (baseCase.getVariableOpexPerBoe() != 0.0) {
      terms.add("USD/boe");
    }
    return terms.isEmpty() ? "OPEX (none)" : "OPEX (" + String.join(" + ", terms) + ")";
  }

  /**
   * Scales the copied engine CAPEX schedule while preserving calendar timing.
   *
   * @param engine engine to update
   * @param factor multiplier applied to every CAPEX year
   */
  private void scaleCapexSchedule(CashFlowEngine engine, double factor) {
    Map<Integer, Double> scaled = new LinkedHashMap<Integer, Double>();
    for (Map.Entry<Integer, Double> entry : baseCase.getCapexSchedule().entrySet()) {
      scaled.put(entry.getKey(), entry.getValue() * factor);
    }
    if (scaled.isEmpty()) {
      engine.setCapex(baseCase.getTotalCapex() * factor, 2025);
    } else {
      engine.setCapexSchedule(scaled);
    }
  }

  /**
   * Scales the copied engine production profiles while preserving annual timing.
   *
   * @param engine engine to update
   * @param factor multiplier applied to oil, gas, and NGL production
   */
  private void scaleProductionProfile(CashFlowEngine engine, double factor) {
    engine.setProductionProfile(scaleProfile(baseCase.getOilProductionProfile(), factor),
        scaleProfile(baseCase.getGasProductionProfile(), factor),
        scaleProfile(baseCase.getNglProductionProfile(), factor));
  }

  /**
   * Scales one annual profile.
   *
   * @param profile year-to-volume profile
   * @param factor multiplier to apply
   * @return scaled profile
   */
  private Map<Integer, Double> scaleProfile(Map<Integer, Double> profile, double factor) {
    Map<Integer, Double> scaled = new LinkedHashMap<Integer, Double>();
    for (Map.Entry<Integer, Double> entry : profile.entrySet()) {
      scaled.put(entry.getKey(), entry.getValue() * factor);
    }
    return scaled;
  }

  private double uniformRandom(double min, double max) {
    return min + random.nextDouble() * (max - min);
  }

  private static double mean(double[] values) {
    double sum = 0;
    for (double v : values) {
      sum += v;
    }
    return sum / values.length;
  }

  private static double stdDev(double[] values, double mean) {
    double sumSquares = 0;
    for (double v : values) {
      sumSquares += (v - mean) * (v - mean);
    }
    return Math.sqrt(sumSquares / values.length);
  }

  private static double percentile(double[] sortedValues, int percentile) {
    int index = (int) Math.ceil(percentile / 100.0 * sortedValues.length) - 1;
    index = Math.max(0, Math.min(index, sortedValues.length - 1));
    return sortedValues[index];
  }

  // ============================================================================
  // INNER INTERFACES
  // ============================================================================

  /**
   * Functional interface for setting parameters.
   */
  private interface ParameterSetter {
    void set(CashFlowEngine engine, double factor);
  }

  // ============================================================================
  // RESULT CLASSES
  // ============================================================================

  /**
   * Result of tornado (sensitivity) analysis.
   */
  public static final class TornadoResult implements Serializable {
    private static final long serialVersionUID = 1000L;

    private final double baseCaseNpv;
    private final double variationPercent;
    private final List<TornadoItem> items;

    TornadoResult(double baseCaseNpv, double variationPercent, List<TornadoItem> items) {
      this.baseCaseNpv = baseCaseNpv;
      this.variationPercent = variationPercent;
      this.items = Collections.unmodifiableList(new ArrayList<TornadoItem>(items));
    }

    public double getBaseCaseNpv() {
      return baseCaseNpv;
    }

    public double getVariationPercent() {
      return variationPercent;
    }

    public List<TornadoItem> getItems() {
      return items;
    }

    /**
     * Gets the most sensitive parameter.
     *
     * @return parameter with largest NPV swing
     */
    public TornadoItem getMostSensitiveParameter() {
      return items.isEmpty() ? null : items.get(0);
    }

    /**
     * Generates a markdown table of results.
     *
     * @return markdown formatted table
     */
    public String toMarkdownTable() {
      StringBuilder sb = new StringBuilder();
      sb.append(String.format("## Tornado Analysis (+/-%.0f%% variation)%n", variationPercent * 100));
      sb.append(String.format("Base Case NPV: %.1f MUSD%n%n", baseCaseNpv));
      sb.append("| Parameter | Low NPV | High NPV | Swing | Impact |\n");
      sb.append("|-----------|---------|----------|-------|--------|\n");

      for (TornadoItem item : items) {
        sb.append(String.format("| %s | %.1f | %.1f | %.1f | %s |\n", item.getParameterName(), item.getLowNpv(),
            item.getHighNpv(), item.getSwing(), item.getImpactLevel()));
      }

      return sb.toString();
    }

    @Override
    public String toString() {
      return toMarkdownTable();
    }
  }

  /**
   * Single item in tornado analysis.
   */
  public static final class TornadoItem implements Serializable {
    private static final long serialVersionUID = 1000L;

    private final String parameterName;
    private final double lowNpv;
    private final double highNpv;
    private final double baseCaseNpv;

    TornadoItem(String parameterName, double lowNpv, double highNpv, double baseCaseNpv) {
      this.parameterName = parameterName;
      this.lowNpv = lowNpv;
      this.highNpv = highNpv;
      this.baseCaseNpv = baseCaseNpv;
    }

    public String getParameterName() {
      return parameterName;
    }

    public double getLowNpv() {
      return lowNpv;
    }

    public double getHighNpv() {
      return highNpv;
    }

    public double getBaseCaseNpv() {
      return baseCaseNpv;
    }

    /**
     * Gets the total NPV swing (high - low).
     *
     * @return NPV swing
     */
    public double getSwing() {
      return Math.abs(highNpv - lowNpv);
    }

    /**
     * Gets the impact level (High, Medium, Low).
     *
     * @return impact level string
     */
    public String getImpactLevel() {
      double swingPercent = getSwing() / Math.abs(baseCaseNpv) * 100;
      if (swingPercent > 50) {
        return "HIGH";
      } else if (swingPercent > 20) {
        return "MEDIUM";
      }
      return "LOW";
    }
  }

  /**
   * Result of scenario analysis.
   */
  public static final class ScenarioResult implements Serializable {
    private static final long serialVersionUID = 1000L;

    private final double lowNpv;
    private final double lowIrr;
    private final double baseNpv;
    private final double baseIrr;
    private final double highNpv;
    private final double highIrr;

    ScenarioResult(double lowNpv, double lowIrr, double baseNpv, double baseIrr, double highNpv, double highIrr) {
      this.lowNpv = lowNpv;
      this.lowIrr = lowIrr;
      this.baseNpv = baseNpv;
      this.baseIrr = baseIrr;
      this.highNpv = highNpv;
      this.highIrr = highIrr;
    }

    public double getLowNpv() {
      return lowNpv;
    }

    public double getLowIrr() {
      return lowIrr;
    }

    public double getBaseNpv() {
      return baseNpv;
    }

    public double getBaseIrr() {
      return baseIrr;
    }

    public double getHighNpv() {
      return highNpv;
    }

    public double getHighIrr() {
      return highIrr;
    }

    /**
     * Gets NPV range (high - low).
     *
     * @return NPV range
     */
    public double getNpvRange() {
      return highNpv - lowNpv;
    }

    @Override
    public String toString() {
      StringBuilder sb = new StringBuilder();
      sb.append("Scenario Analysis:\n");
      sb.append(String.format("  Low:  NPV = %.1f MUSD, IRR = %.1f%%\n", lowNpv, lowIrr * 100));
      sb.append(String.format("  Base: NPV = %.1f MUSD, IRR = %.1f%%\n", baseNpv, baseIrr * 100));
      sb.append(String.format("  High: NPV = %.1f MUSD, IRR = %.1f%%\n", highNpv, highIrr * 100));
      return sb.toString();
    }
  }

  /**
   * Result of Monte Carlo analysis.
   */
  public static final class MonteCarloResult implements Serializable {
    private static final long serialVersionUID = 1000L;

    private final int iterations;
    private final double npvMean;
    private final double npvStdDev;
    private final double npvP10;
    private final double npvP50;
    private final double npvP90;
    private final double irrMean;
    private final double irrP10;
    private final double irrP50;
    private final double irrP90;
    private final double probabilityPositiveNpv;
    private final double[] npvDistribution;

    MonteCarloResult(int iterations, double npvMean, double npvStdDev, double npvP10, double npvP50, double npvP90,
        double irrMean, double irrP10, double irrP50, double irrP90, double probabilityPositiveNpv,
        double[] npvDistribution) {
      this.iterations = iterations;
      this.npvMean = npvMean;
      this.npvStdDev = npvStdDev;
      this.npvP10 = npvP10;
      this.npvP50 = npvP50;
      this.npvP90 = npvP90;
      this.irrMean = irrMean;
      this.irrP10 = irrP10;
      this.irrP50 = irrP50;
      this.irrP90 = irrP90;
      this.probabilityPositiveNpv = probabilityPositiveNpv;
      this.npvDistribution = npvDistribution.clone();
    }

    public int getIterations() {
      return iterations;
    }

    public double getNpvMean() {
      return npvMean;
    }

    public double getNpvStdDev() {
      return npvStdDev;
    }

    /**
     * Gets the 10th percentile of NPV, which is the low case. SPE-PRMS calls this case P90.
     *
     * @return NPV that 10 % of the outcomes are at or below, in MUSD
     */
    public double getNpvP10() {
      return npvP10;
    }

    /**
     * Gets the median NPV.
     *
     * @return NPV in MUSD
     */
    public double getNpvP50() {
      return npvP50;
    }

    /**
     * Gets the 90th percentile of NPV, which is the high case. SPE-PRMS calls this case P10.
     *
     * @return NPV that 90 % of the outcomes are at or below, in MUSD
     */
    public double getNpvP90() {
      return npvP90;
    }

    /**
     * Gets the low NPV case, exceeded by 90 % of the outcomes. The name is the same in every percentile convention.
     *
     * @return low NPV in MUSD, the same value as {@link #getNpvP10()}
     */
    public double getNpvLow() {
      return npvP10;
    }

    /**
     * Gets the high NPV case, exceeded by 10 % of the outcomes. The name is the same in every percentile convention.
     *
     * @return high NPV in MUSD, the same value as {@link #getNpvP90()}
     */
    public double getNpvHigh() {
      return npvP90;
    }

    public double getIrrMean() {
      return irrMean;
    }

    /**
     * Gets the 10th percentile of the rate of return, which is the low case. SPE-PRMS calls this case P90.
     *
     * @return rate of return as a fraction
     */
    public double getIrrP10() {
      return irrP10;
    }

    /**
     * Gets the median rate of return.
     *
     * @return rate of return as a fraction
     */
    public double getIrrP50() {
      return irrP50;
    }

    /**
     * Gets the 90th percentile of the rate of return, which is the high case. SPE-PRMS calls this case P10.
     *
     * @return rate of return as a fraction
     */
    public double getIrrP90() {
      return irrP90;
    }

    public double getProbabilityPositiveNpv() {
      return probabilityPositiveNpv;
    }

    /**
     * Gets the NPV distribution array.
     *
     * @return sorted NPV values
     */
    public double[] getNpvDistribution() {
      return npvDistribution.clone();
    }

    /**
     * Gets coefficient of variation (stdDev / mean).
     *
     * @return coefficient of variation
     */
    public double getCoefficientOfVariation() {
      return npvMean != 0 ? npvStdDev / Math.abs(npvMean) : 0;
    }

    @Override
    public String toString() {
      StringBuilder sb = new StringBuilder();
      sb.append(String.format("Monte Carlo Analysis (%d iterations):%n", iterations));
      sb.append(String.format("  NPV Statistics:%n"));
      sb.append(String.format("    Mean: %.1f MUSD (StdDev: %.1f)%n", npvMean, npvStdDev));
      sb.append(String.format("    P10 (low): %.1f, P50: %.1f, P90 (high): %.1f MUSD%n", npvP10, npvP50, npvP90));
      sb.append(String.format("    Probability NPV > 0: %.1f%%%n", probabilityPositiveNpv * 100));
      sb.append(String.format("  IRR Statistics:%n"));
      sb.append(String.format("    Mean: %.1f%%, P10 (low): %.1f%%, P50: %.1f%%, P90 (high): %.1f%%%n", irrMean * 100,
          irrP10 * 100, irrP50 * 100, irrP90 * 100));
      return sb.toString();
    }
  }

  /**
   * Result of breakeven analysis.
   */
  public static final class BreakevenResult implements Serializable {
    private static final long serialVersionUID = 1000L;

    private final double breakevenOilPrice;
    private final double breakevenGasPrice;
    private final double discountRate;

    BreakevenResult(double breakevenOilPrice, double breakevenGasPrice, double discountRate) {
      this.breakevenOilPrice = breakevenOilPrice;
      this.breakevenGasPrice = breakevenGasPrice;
      this.discountRate = discountRate;
    }

    public double getBreakevenOilPrice() {
      return breakevenOilPrice;
    }

    public double getBreakevenGasPrice() {
      return breakevenGasPrice;
    }

    public double getDiscountRate() {
      return discountRate;
    }

    @Override
    public String toString() {
      return String.format(
          "Breakeven Analysis @ %.1f%% discount rate:%n" + "  Oil: %.2f USD/bbl%n" + "  Gas: %.4f USD/Sm3%n",
          discountRate * 100, breakevenOilPrice, breakevenGasPrice);
    }
  }
}

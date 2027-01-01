package neqsim.process.fielddevelopment.evaluation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import neqsim.process.fielddevelopment.concept.FieldConcept;
import neqsim.process.fielddevelopment.concept.OilEquivalent;
import neqsim.process.fielddevelopment.concept.ReservoirInput;
import neqsim.process.fielddevelopment.economics.ProductionProfileGenerator;
import neqsim.process.fielddevelopment.facility.FacilityBuilder;
import neqsim.process.fielddevelopment.facility.FacilityConfig;
import neqsim.process.fielddevelopment.screening.EconomicsEstimator;
import neqsim.process.fielddevelopment.screening.EconomicsEstimator.EconomicsReport;
import neqsim.process.fielddevelopment.screening.EmissionsTracker;
import neqsim.process.fielddevelopment.screening.EmissionsTracker.EmissionsReport;
import neqsim.process.fielddevelopment.screening.FlowAssuranceReport;
import neqsim.process.fielddevelopment.screening.FlowAssuranceResult;
import neqsim.process.fielddevelopment.screening.FlowAssuranceScreener;
import neqsim.process.fielddevelopment.screening.SafetyReport;
import neqsim.process.fielddevelopment.screening.SafetyScreener;

/**
 * Main orchestrator for field development concept evaluation.
 *
 * <p>
 * This class is the primary entry point for the Field Development Engine. It coordinates all screening analyses (flow
 * assurance, safety, emissions, economics) and aggregates results into a comprehensive {@link ConceptKPIs} object for
 * decision support.
 * </p>
 *
 * <h2>Evaluation Workflow</h2>
 * <p>
 * The evaluator runs the following analyses:
 * </p>
 * <ol>
 * <li><b>Production KPIs</b>: Calculate plateau rate, field life, and recovery estimates</li>
 * <li><b>Flow Assurance</b>: Screen hydrate, wax, corrosion, and other risks</li>
 * <li><b>Safety</b>: Assess blowdown requirements, ESD complexity, and H2S considerations</li>
 * <li><b>Emissions</b>: Calculate CO2 emissions and intensity</li>
 * <li><b>Economics</b>: Estimate CAPEX, OPEX, and unit costs</li>
 * <li><b>Scoring</b>: Generate technical, economic, and environmental scores</li>
 * </ol>
 *
 * <h2>Scoring System</h2>
 * <p>
 * The evaluator calculates normalized scores (0-1) for concept comparison:
 * </p>
 * <ul>
 * <li><b>Technical Score (35%)</b>: Based on flow assurance and safety outcomes</li>
 * <li><b>Economic Score (40%)</b>: Based on net present value for each invested USD when {@link #setPrices} is used,
 * and on cost for each produced barrel of oil equivalent when it is not</li>
 * <li><b>Environmental Score (25%)</b>: Based on CO2 intensity</li>
 * </ul>
 *
 * <h2>Usage Examples</h2>
 *
 * <h3>Full Evaluation</h3>
 *
 * <pre>
 * ConceptEvaluator evaluator = new ConceptEvaluator();
 * ConceptKPIs kpis = evaluator.evaluate(concept);
 *
 * // Access individual reports
 * FlowAssuranceReport fa = kpis.getFlowAssuranceReport();
 * EconomicsEstimator.EconomicsReport econ = kpis.getEconomicsReport();
 *
 * // Check warnings
 * kpis.getWarnings().forEach((category, message) -&gt; {
 *   System.out.println("WARNING: " + message);
 * });
 *
 * // Get overall score
 * System.out.println("Overall Score: " + kpis.getOverallScore());
 * </pre>
 *
 * <h3>Evaluation with Custom Facility</h3>
 *
 * <pre>
 * FacilityConfig facility = FacilityBuilder.builder().addBlock(BlockConfig.of(BlockType.INLET_SEPARATION))
 *     .addBlock(BlockConfig.of(BlockType.TEG_DEHYDRATION)).build();
 *
 * ConceptKPIs kpis = evaluator.evaluate(concept, facility);
 * </pre>
 *
 * <h3>Quick Screening (Reduced Fidelity)</h3>
 *
 * <pre>
 * ConceptKPIs quickKpis = evaluator.quickScreen(concept);
 * // Note: Safety assessment not included in quick screen
 * </pre>
 *
 * <h2>Thread Safety</h2>
 * <p>
 * This class is thread-safe when prices are set before the first evaluation. Multiple concepts can be evaluated
 * concurrently using the same evaluator instance, though thermodynamic database operations may require synchronization.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 * @see ConceptKPIs
 * @see BatchConceptRunner
 */
public class ConceptEvaluator {

  /** Flow assurance screener for hydrate, wax, and corrosion assessment. */
  private final FlowAssuranceScreener flowAssuranceScreener;

  /** Safety screener for blowdown, ESD, and H2S assessment. */
  private final SafetyScreener safetyScreener;

  /** Emissions tracker for CO2 calculations. */
  private final EmissionsTracker emissionsTracker;

  /** Economics estimator for CAPEX/OPEX calculations. */
  private final EconomicsEstimator economicsEstimator;

  /** Unit cost in USD/boe that gives the economic score 0.5 when no prices are set. */
  private static final double MEDIUM_UNIT_COST = 20.0;

  /** Discount rate for the net present value. */
  private static final double DISCOUNT_RATE = 0.10;

  /** Gas price in USD/Sm3, or NaN when no prices are set. */
  private volatile double gasPriceUSDPerSm3 = Double.NaN;

  /** Oil price in USD/bbl, or NaN when no prices are set. */
  private volatile double oilPriceUSDPerBbl = Double.NaN;

  /**
   * Creates a new concept evaluator with default screeners.
   *
   * <p>
   * This is the recommended constructor for typical usage. Each screener is instantiated with default parameters
   * suitable for screening-level analysis.
   * </p>
   */
  public ConceptEvaluator() {
    this.flowAssuranceScreener = new FlowAssuranceScreener();
    this.safetyScreener = new SafetyScreener();
    this.emissionsTracker = new EmissionsTracker();
    this.economicsEstimator = new EconomicsEstimator();
  }

  /**
   * Creates a concept evaluator with custom screeners.
   *
   * <p>
   * Use this constructor when you need to customize screener behavior, such as using different cost factors or risk
   * thresholds.
   * </p>
   *
   * @param flowAssuranceScreener custom flow assurance screener
   * @param safetyScreener custom safety screener
   * @param emissionsTracker custom emissions tracker
   * @param economicsEstimator custom economics estimator
   */
  public ConceptEvaluator(FlowAssuranceScreener flowAssuranceScreener, SafetyScreener safetyScreener,
      EmissionsTracker emissionsTracker, EconomicsEstimator economicsEstimator) {
    this.flowAssuranceScreener = flowAssuranceScreener;
    this.safetyScreener = safetyScreener;
    this.emissionsTracker = emissionsTracker;
    this.economicsEstimator = economicsEstimator;
  }

  /**
   * Sets prices, so that concepts are scored on net present value instead of cost per barrel.
   *
   * <p>
   * The value is before tax, at 10 % discount rate, with the investment in the year before production starts. Only the
   * main product is sold: gas for gas and condensate fields, and oil for oil fields.
   * </p>
   *
   * @param gasPrice gas price in USD/Sm3
   * @param oilPrice oil price in USD/bbl
   * @return this evaluator
   * @throws IllegalArgumentException if a price is negative or not finite
   */
  public ConceptEvaluator setPrices(double gasPrice, double oilPrice) {
    if (!(gasPrice >= 0.0 && oilPrice >= 0.0) || Double.isInfinite(gasPrice + oilPrice)) {
      throw new IllegalArgumentException("Prices must be finite and not negative");
    }
    this.gasPriceUSDPerSm3 = gasPrice;
    this.oilPriceUSDPerBbl = oilPrice;
    return this;
  }

  /**
   * Evaluates a concept with auto-generated facility configuration.
   *
   * <p>
   * The facility configuration is automatically generated based on the concept's reservoir properties and processing
   * requirements. This is suitable for initial screening when detailed facility design is not yet available.
   * </p>
   *
   * @param concept field concept to evaluate (must not be null)
   * @return comprehensive concept KPIs including all screening results
   * @see FacilityBuilder#autoGenerate(FieldConcept)
   */
  public ConceptKPIs evaluate(FieldConcept concept) {
    // Auto-generate facility configuration
    FacilityConfig facilityConfig = FacilityBuilder.autoGenerate(concept).build();
    return evaluate(concept, facilityConfig);
  }

  /**
   * Evaluates a concept with a provided facility configuration.
   *
   * <p>
   * Use this method when you have a specific facility design to evaluate, such as when comparing different processing
   * configurations for the same reservoir.
   * </p>
   *
   * @param concept field concept to evaluate (must not be null)
   * @param facilityConfig facility configuration defining process blocks
   * @return comprehensive concept KPIs including all screening results
   */
  public ConceptKPIs evaluate(FieldConcept concept, FacilityConfig facilityConfig) {
    ConceptKPIs.Builder builder = ConceptKPIs.builder(concept.getName());

    // Production estimates
    List<Double> yearlyVolumes = calculateProductionKPIs(builder, concept);

    // Run flow assurance screening
    FlowAssuranceReport faReport = flowAssuranceScreener.quickScreen(concept);
    builder.flowAssuranceReport(faReport);
    builder.flowAssuranceOverall(faReport.getOverallResult());
    builder.hydrateMargin(faReport.getHydrateMarginC());
    builder.waxMargin(faReport.getWaxMarginC());

    // Run safety screening
    SafetyReport safetyReport = safetyScreener.screen(concept, facilityConfig);
    builder.safetyReport(safetyReport);
    builder.safetyLevel(safetyReport.getOverallLevel());
    builder.blowdownTime(safetyReport.getEstimatedBlowdownTimeMinutes());
    builder.minMetalTemp(safetyReport.getMinimumMetalTempC());

    // Run emissions tracking
    EmissionsReport emissionsReport = emissionsTracker.estimate(concept, facilityConfig);
    builder.emissionsReport(emissionsReport);
    builder.co2Intensity(emissionsReport.getIntensityKgCO2PerBoe());
    builder.annualEmissions(emissionsReport.getTotalEmissionsTonnesPerYear());
    builder.emissionsClass(emissionsReport.getIntensityClass());

    // Run economics estimation
    EconomicsReport economicsReport = economicsEstimator.estimate(concept, facilityConfig);
    builder.economicsReport(economicsReport);
    builder.totalCapex(economicsReport.getTotalCapexMUSD());
    builder.annualOpex(economicsReport.getAnnualOpexMUSD());

    // Calculate scores
    double economicScore = calculateValue(builder, concept, yearlyVolumes, economicsReport);
    calculateScores(builder, faReport, safetyReport, emissionsReport, economicScore);

    // Add warnings for issues
    addWarnings(builder, faReport, safetyReport, emissionsReport);

    return builder.build();
  }

  /**
   * Performs quick screening without full facility evaluation.
   *
   * <p>
   * This method provides a faster, lower-fidelity evaluation that skips safety screening and uses simplified facility
   * assumptions. It's useful for:
   * </p>
   * <ul>
   * <li>Initial concept filtering before detailed analysis</li>
   * <li>Rapid sensitivity studies with many variations</li>
   * <li>Early-phase feasibility checks</li>
   * </ul>
   *
   * <p>
   * <b>Note:</b> The results are marked with a "fidelity" note indicating reduced accuracy. Safety reports are not
   * included in quick screening.
   * </p>
   *
   * @param concept field concept to screen
   * @return concept KPIs with reduced fidelity (no safety assessment)
   */
  public ConceptKPIs quickScreen(FieldConcept concept) {
    ConceptKPIs.Builder builder = ConceptKPIs.builder(concept.getName());

    // Production estimates
    List<Double> yearlyVolumes = calculateProductionKPIs(builder, concept);

    // Quick screens
    FlowAssuranceReport faReport = flowAssuranceScreener.quickScreen(concept);
    builder.flowAssuranceReport(faReport);
    builder.flowAssuranceOverall(faReport.getOverallResult());
    builder.hydrateMargin(faReport.getHydrateMarginC());

    EmissionsReport emissionsReport = emissionsTracker.quickEstimate(concept);
    builder.emissionsReport(emissionsReport);
    builder.co2Intensity(emissionsReport.getIntensityKgCO2PerBoe());
    builder.emissionsClass(emissionsReport.getIntensityClass());

    EconomicsReport economicsReport = economicsEstimator.quickEstimate(concept);
    builder.economicsReport(economicsReport);
    builder.totalCapex(economicsReport.getTotalCapexMUSD());
    calculateValue(builder, concept, yearlyVolumes, economicsReport);

    builder.addNote("fidelity", "Quick screening - reduced fidelity");

    return builder.build();
  }

  /**
   * Calculates production KPIs from a ramp-up, plateau, and Arps decline forecast.
   *
   * @param builder KPI builder to update
   * @param concept concept to evaluate
   * @return produced volume for each year, in Sm3 for gas and barrels for oil; empty when nothing is produced
   */
  private List<Double> calculateProductionKPIs(ConceptKPIs.Builder builder, FieldConcept concept) {
    List<Double> yearlyVolumes = new ArrayList<Double>();
    ReservoirInput reservoir = concept.getReservoir();
    boolean gasConcept = isGasConcept(reservoir);
    double peakRatePerDay = getPeakRatePerDay(concept, gasConcept);
    if (!(peakRatePerDay > 0.0)) {
      builder.fieldLife(0.0);
      builder.estimatedRecovery(0.0);
      builder.addWarning("production", "Not evaluated: the concept has no producing wells or no rate");
      return yearlyVolumes;
    }

    double plateauRateMsm3d = gasConcept ? peakRatePerDay / 1.0e6
        : OilEquivalent.barrelsToOilSm3(peakRatePerDay) / 1.0e6;
    builder.plateauRate(plateauRateMsm3d);

    // Only a volume in a unit that fits the fluid limits the production.
    double recoverable = Double.NaN;
    if (reservoir != null) {
      recoverable = gasConcept ? reservoir.getRecoverableGasSm3() : reservoir.getRecoverableOilBarrels();
    }
    double limit = recoverable > 0.0 ? recoverable : Double.POSITIVE_INFINITY;

    Map<Integer, Double> profile = new ProductionProfileGenerator().generateFromReservoirInput(reservoir,
        peakRatePerDay, gasConcept, 2026, 30);
    double produced = 0.0;
    for (Double volume : profile.values()) {
      double left = limit - produced;
      if (!(left > 1.0e-6 * limit) && !Double.isInfinite(limit)) {
        break;
      }
      yearlyVolumes.add(Math.min(volume, left));
      produced += Math.min(volume, left);
    }
    double recoveryPercent = defaultRecoveryFactor(reservoir) * 100.0;
    if (!Double.isInfinite(limit)) {
      recoveryPercent = Math.min(100.0,
          produced / limit * reservoir.getRecoverableResourceEstimate() / reservoir.getResourceEstimate() * 100.0);
    }

    builder.producedVolume((gasConcept ? OilEquivalent.gasSm3ToBoe(produced) : produced) / 1.0e6);
    builder.fieldLife(yearlyVolumes.size());
    builder.estimatedRecovery(recoveryPercent);
    builder.addNote("production_forecast",
        String.format("Arps forecast with 2-year ramp-up, 5-year plateau, %.0f%% recovery target", recoveryPercent));
    return yearlyVolumes;
  }

  /**
   * Calculates unit cost, net present value and the economic score.
   *
   * @param builder KPI builder to update
   * @param concept concept to evaluate
   * @param yearlyVolumes produced volume for each year, in Sm3 for gas and barrels for oil
   * @param economics cost estimate
   * @return economic score from 0 to 1, higher is better
   */
  private double calculateValue(ConceptKPIs.Builder builder, FieldConcept concept, List<Double> yearlyVolumes,
      EconomicsReport economics) {
    double produced = 0.0;
    for (double volume : yearlyVolumes) {
      produced += volume;
    }
    if (!(produced > 0.0)) {
      return 0.0;
    }
    boolean gasConcept = isGasConcept(concept.getReservoir());
    double mmboe = (gasConcept ? OilEquivalent.gasSm3ToBoe(produced) : produced) / 1.0e6;
    double unitCost = (economics.getTotalCapexMUSD() + economics.getAnnualOpexMUSD() * yearlyVolumes.size()) / mmboe;
    builder.unitCost(unitCost);

    double price = gasConcept ? gasPriceUSDPerSm3 : oilPriceUSDPerBbl;
    if (Double.isNaN(price)) {
      builder.addNote("economic_score",
          "Based on investment and operating cost per produced barrel of oil equivalent. No prices are given");
      return 1.0 / (1.0 + unitCost / MEDIUM_UNIT_COST);
    }
    double value = -economics.getTotalCapexMUSD();
    for (int year = 0; year < yearlyVolumes.size(); year++) {
      value += (yearlyVolumes.get(year) * price / 1.0e6 - economics.getAnnualOpexMUSD())
          / Math.pow(1.0 + DISCOUNT_RATE, year + 1.0);
    }
    builder.npv10(value);
    builder.addNote("economic_score",
        "Based on net present value before tax at 10 % for each invested USD, from the main product only");
    return 1.0 / (1.0 + Math.exp(-value / economics.getTotalCapexMUSD()));
  }

  /**
   * Checks whether a concept should be treated as gas-dominated.
   *
   * @param reservoir reservoir input, or null
   * @return true if the concept is gas-dominated
   */
  private boolean isGasConcept(ReservoirInput reservoir) {
    if (reservoir == null) {
      return true;
    }
    return reservoir.getFluidType() == ReservoirInput.FluidType.LEAN_GAS
        || reservoir.getFluidType() == ReservoirInput.FluidType.RICH_GAS
        || reservoir.getFluidType() == ReservoirInput.FluidType.GAS_CONDENSATE;
  }

  /**
   * Gets the peak production rate in profile units.
   *
   * @param concept field concept
   * @param gasConcept true for gas concepts
   * @return gas rate in Sm3/d or oil rate in bbl/d
   */
  private double getPeakRatePerDay(FieldConcept concept, boolean gasConcept) {
    if (concept.getWells() == null) {
      return 0.0;
    }
    double ratePerWell = concept.getWells().getRatePerWell();
    String unit = concept.getWells().getRateUnit();
    double totalRate = ratePerWell * concept.getWells().getProducerCount();
    if (gasConcept) {
      if (unit != null && unit.toLowerCase().contains("msm3")) {
        return totalRate * 1.0e6;
      }
      return concept.getWells().getRatePerWellSm3d() * concept.getWells().getProducerCount();
    }
    if (unit != null && (unit.toLowerCase().contains("bbl") || unit.toLowerCase().contains("bopd"))) {
      return totalRate;
    }
    return totalRate / 0.158987;
  }

  /**
   * Gets a default recovery factor when no explicit resource estimate exists.
   *
   * @param reservoir reservoir input, or null
   * @return default recovery factor as a fraction from 0 to 1
   */
  private double defaultRecoveryFactor(ReservoirInput reservoir) {
    if (reservoir == null) {
      return 0.60;
    }
    switch (reservoir.getFluidType()) {
    case LEAN_GAS:
    case RICH_GAS:
      return 0.75;
    case GAS_CONDENSATE:
      return 0.65;
    case BLACK_OIL:
    case VOLATILE_OIL:
      return 0.45;
    case HEAVY_OIL:
      return 0.25;
    default:
      return 0.55;
    }
  }

  /**
   * Calculates the scores.
   *
   * @param builder KPI builder to update
   * @param faReport flow assurance results
   * @param safetyReport safety results
   * @param emissionsReport emission results
   * @param economicScore economic score from 0 to 1
   */
  private void calculateScores(ConceptKPIs.Builder builder, FlowAssuranceReport faReport, SafetyReport safetyReport,
      EmissionsReport emissionsReport, double economicScore) {
    // Technical score (0-1) based on flow assurance and safety
    double technicalScore = 1.0;
    switch (faReport.getOverallResult()) {
    case FAIL:
      technicalScore -= 0.4;
      break;
    case MARGINAL:
      technicalScore -= 0.15;
      break;
    default:
      break;
    }
    switch (safetyReport.getOverallLevel()) {
    case HIGH:
      technicalScore -= 0.3;
      break;
    case ENHANCED:
      technicalScore -= 0.1;
      break;
    default:
      break;
    }
    builder.technicalScore(Math.max(0, technicalScore));

    builder.economicScore(economicScore);

    // Environmental score based on emissions intensity
    double intensity = emissionsReport.getIntensityKgCO2PerBoe();
    double envScore;
    if (intensity < 10) {
      envScore = 1.0;
    } else if (intensity < 20) {
      envScore = 0.8;
    } else if (intensity < 30) {
      envScore = 0.6;
    } else {
      envScore = 0.4;
    }
    builder.environmentalScore(envScore);

    // Overall weighted score
    double overall = 0.35 * technicalScore + 0.40 * economicScore + 0.25 * envScore;
    builder.overallScore(overall);
  }

  /**
   * Adds flow assurance, safety, and emissions warnings to the concept KPIs.
   *
   * @param builder KPI builder receiving the warnings
   * @param faReport flow assurance assessment results
   * @param safetyReport process safety assessment results
   * @param emissionsReport emissions assessment results
   */
  private void addWarnings(ConceptKPIs.Builder builder, FlowAssuranceReport faReport, SafetyReport safetyReport,
      EmissionsReport emissionsReport) {
    if (faReport.getOverallResult() == FlowAssuranceResult.FAIL) {
      builder.addWarning("flow_assurance", "Flow assurance FAIL - mitigation measures mandatory");
    } else if (faReport.getOverallResult() == FlowAssuranceResult.MARGINAL) {
      builder.addWarning("flow_assurance", "Flow assurance marginal - detailed study recommended");
    }

    if (safetyReport.getOverallLevel() == SafetyReport.SafetyLevel.HIGH) {
      builder.addWarning("safety", "High safety complexity - comprehensive safety case required");
    }

    if (safetyReport.isH2sPresent()) {
      builder.addWarning("h2s", "H2S present - toxic gas design requirements apply");
    }

    if (!safetyReport.meetsBlowdownTarget()) {
      builder.addWarning("blowdown", "Blowdown time exceeds 15-minute target - segmentation may be needed");
    }

    if (emissionsReport.getIntensityKgCO2PerBoe() > 25) {
      builder.addWarning("emissions", "High CO2 intensity - consider power from shore or CCS");
    }
  }
}

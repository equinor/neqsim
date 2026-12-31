package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bounded Battelle two-curve screening against a homogeneous equilibrium decompression curve.
 *
 * <p>
 * The SI fracture equations are Aursand et al., "CO2 pipeline integrity: Comparison of a coupled fluid-structure model
 * and uncoupled two-curve methods", TCCS-7 (2013), equations (1)--(2) and table 1. The empirical limits and backfill
 * coefficients are discussed in APGA, Fracture Control Code of Practice, second edition (2021), section 3.4. No
 * fracture-initiation, brittle-fracture, arrest-length, weld, defect, material-transition-temperature or
 * code-compliance verdict is made.
 * </p>
 *
 * <p>
 * This API requires explicit project inputs. A supplied correction factor multiplies the required raw Charpy energy and
 * divides the supplied energy when evaluating the raw model. It is not an automatic Leis, Eiber or Wilkowski
 * correction, and does not extend model qualification. Unsupported cases return referrals and no minimum toughness. The
 * accepted range here is intentionally narrower than all possible specialist applications of Battelle-type models.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class DuctileFractureArrestScreening implements Serializable {
  private static final long serialVersionUID = 1000L;
  /** SI form with explicit specimen area, radius, flow stress and Young's modulus. */
  public static final String REFERENCE = "Aursand et al. (2013), equations 1-2 and table 1, "
      + "https://www.pvv.ntnu.no/~stm/research/TCCS-7_aursand-pipeline-integrity-coupled.pdf";
  /** APGA identifies loss of uncorrected model accuracy above this full-size energy. */
  private static final double MAX_RAW_CHARPY_J = 95.0;
  /** X65 minimum yield strength converted from 65000 psi to Pa. */
  private static final double HIGH_STRENGTH_THRESHOLD_PA = 448159224.05592;
  private final Parameters parameters;
  private final Double minimumRawCharpyJ;
  private final Double minimumCorrectedCharpyJ;
  private final Double suppliedMinimumVelocityMarginMPerS;
  private final Double controllingAbsolutePressurePa;
  private final List<PipelineScreeningCheck> checks;
  private final List<PipelineSpecialistReferral> referrals;

  /**
   * Declared service category; composition and initial-phase guards are applied in addition.
   *
   * @author NeqSim
   * @version 1.0
   */
  public enum Service {
    /** Initially gaseous hydrocarbon service. */
    HYDROCARBON_GAS,
    /** CO2-rich service requires a separately qualified coupled or validated method. */
    CO2_RICH,
    /** Hydrogen service requires material and fracture specialist assessment. */
    HYDROGEN_SERVICE,
    /** Any other service has no qualification through this screening method. */
    OTHER
  }

  /**
   * Captures numerical results and referral evidence.
   *
   * @param input immutable project inputs
   * @param minimum minimum raw energy, or null for a referred case
   * @param supplied minimum velocity margin at the supplied corrected energy, or null
   * @param findings qualification referrals
   */
  private DuctileFractureArrestScreening(Parameters input, Double minimum, Margin supplied,
      List<PipelineSpecialistReferral> findings) {
    parameters = input;
    minimumRawCharpyJ = minimum;
    minimumCorrectedCharpyJ = minimum == null ? null : minimum * input.correctionFactor;
    suppliedMinimumVelocityMarginMPerS = supplied == null ? null : supplied.value;
    controllingAbsolutePressurePa = supplied == null ? null : supplied.pressure;
    referrals = Collections.unmodifiableList(new ArrayList<PipelineSpecialistReferral>(findings));
    List<PipelineScreeningCheck> numericalChecks = new ArrayList<PipelineScreeningCheck>();
    if (minimumCorrectedCharpyJ != null) {
      numericalChecks.add(new PipelineScreeningCheck("BATTELLE_TWO_CURVE_CHARPY", minimumCorrectedCharpyJ,
          input.charpyEnergyJ, "J", REFERENCE));
    }
    checks = Collections.unmodifiableList(numericalChecks);
  }

  /**
   * Assesses a complete decompression curve within the stated empirical bounds.
   *
   * <p>
   * Between pressure samples the wave speed is interpolated linearly. The minimum velocity margin is evaluated at
   * endpoints and the analytic stationary point in each interval, so a crossing between two sampled points is not
   * missed. This controls interpolation error only; pressure-grid and acoustic-derivative sensitivity must still be
   * assessed by the caller.
   * </p>
   *
   * @param curve computed equilibrium curve, including its first nonpositive wave-speed sample
   * @param input explicit geometry, material, specimen, backfill and correction inputs
   * @return immutable numerical screening or specialist referral; never a code qualification
   */
  public static DuctileFractureArrestScreening assess(PipelineDecompressionCurve curve, Parameters input) {
    if (curve == null || input == null) {
      throw new IllegalArgumentException("A decompression curve and explicit parameters are required");
    }
    List<PipelineSpecialistReferral> findings = scopeReferrals(curve, input);
    if (!findings.isEmpty()) {
      return new DuctileFractureArrestScreening(input, null, null, findings);
    }
    double upper = MAX_RAW_CHARPY_J;
    if (minimumMargin(curve, input, upper).value < -1.0e-9) {
      findings.add(referral("RAW_TOUGHNESS_ABOVE_EMPIRICAL_RANGE", upper, MAX_RAW_CHARPY_J,
          "No arrest solution within 95 J raw full-size Charpy energy; a qualified high-toughness method is required"));
      return new DuctileFractureArrestScreening(input, null, null, findings);
    }
    double lower = 1.0e-6;
    for (int iteration = 0; iteration < 64; iteration++) {
      double middle = 0.5 * (lower + upper);
      if (minimumMargin(curve, input, middle).value >= -1.0e-9) {
        upper = middle;
      } else {
        lower = middle;
      }
    }
    Margin supplied = minimumMargin(curve, input, input.charpyEnergyJ / input.correctionFactor);
    return new DuctileFractureArrestScreening(input, upper, supplied, findings);
  }

  /**
   * Identifies cases for which no toughness result is offered by this implementation.
   *
   * @param curve equilibrium curve and captured composition
   * @param input project inputs
   * @return ordered specialist referrals
   */
  private static List<PipelineSpecialistReferral> scopeReferrals(PipelineDecompressionCurve curve, Parameters input) {
    List<PipelineSpecialistReferral> result = new ArrayList<PipelineSpecialistReferral>();
    if (input.service != Service.HYDROCARBON_GAS) {
      result.add(referral("SERVICE_OUTSIDE_BOUNDED_BATTELLE_SCOPE", input.service.ordinal(), 0.0,
          "Declared " + input.service + " service requires a qualified fracture assessment"));
    }
    double hydrogen = fraction(curve, "hydrogen");
    double carbonDioxide = fraction(curve, "CO2");
    if (hydrogen > 0.0) {
      result.add(referral("HYDROGEN_PRESENT", hydrogen, 0.0,
          "Hydrogen embrittlement and fracture transport are not qualified by this hydrocarbon screening"));
    }
    if (carbonDioxide >= 0.5) {
      result.add(referral("CO2_DOMINANT_FLUID", carbonDioxide, 0.5,
          "The 0.5 mole-fraction guard is a screening policy, not a validated safe composition limit below it"));
    }
    PipelineDecompressionCurve.Point initial = curve.getPoints().get(0);
    if (initial.getNumberOfPhases() != 1 || !"gas".equals(initial.getPhaseTypes().get(0))) {
      result.add(referral("INITIAL_STATE_NOT_SINGLE_GAS", initial.getNumberOfPhases(), 1.0,
          "Dense, liquid and initially multiphase transport require separate fracture-model qualification"));
    }
    if (input.yieldStrengthPa >= HIGH_STRENGTH_THRESHOLD_PA) {
      result.add(referral("X65_OR_HIGHER_STRENGTH", input.yieldStrengthPa, HIGH_STRENGTH_THRESHOLD_PA,
          "APGA section 3.4 identifies high-strength and high-toughness limitations; no extrapolated toughness is returned"));
    }
    double rawSupplied = input.charpyEnergyJ / input.correctionFactor;
    if (rawSupplied > MAX_RAW_CHARPY_J) {
      result.add(referral("SUPPLIED_RAW_TOUGHNESS_ABOVE_EMPIRICAL_RANGE", rawSupplied, MAX_RAW_CHARPY_J,
          "An explicit project factor does not qualify the raw model above 95 J"));
    }
    if (!curve.hasReachedSonicState()) {
      result.add(referral("INCOMPLETE_DECOMPRESSION_CURVE",
          curve.getPoints().get(curve.getPoints().size() - 1).getWaveSpeedMPerS(), 0.0,
          "Lower the pressure floor to include the zero-wave-speed end of the simple wave"));
    }
    if (initial.getPressurePa() <= input.externalPressurePa) {
      result.add(referral("NO_POSITIVE_INITIAL_DRIVING_PRESSURE", initial.getPressurePa(), input.externalPressurePa,
          "Initial internal absolute pressure must exceed external pressure for this rupture screening"));
    }
    return result;
  }

  /**
   * Reads a named component fraction without creating absent species.
   *
   * @param curve captured initial composition
   * @param name canonical component name
   * @return mole fraction, or zero when absent
   */
  private static double fraction(PipelineDecompressionCurve curve, String name) {
    Double value = curve.getInitialMoleFractions().get(name);
    return value == null ? 0.0 : value.doubleValue();
  }

  /**
   * Creates a material/fracture referral with explicit measured trigger evidence.
   *
   * @param rule stable rule identifier
   * @param value measured or supplied trigger value
   * @param threshold policy threshold
   * @param explanation consequence and required review
   * @return immutable referral
   */
  private static PipelineSpecialistReferral referral(String rule, double value, double threshold, String explanation) {
    return new PipelineSpecialistReferral(rule, value, threshold, "PIPELINE_FRACTURE_AND_MATERIALS", explanation);
  }

  /**
   * Evaluates the minimum of the interpolated decompression speed minus the fracture speed.
   *
   * @param curve pressure-ordered decompression points
   * @param input project inputs
   * @param rawCharpyJ raw full-size upper-shelf energy in J
   * @return minimum margin and its absolute pressure
   */
  private static Margin minimumMargin(PipelineDecompressionCurve curve, Parameters input, double rawCharpyJ) {
    double arrestPressure = arrestPressurePa(input, rawCharpyJ);
    double speedScale = input.backfillCoefficientM2PerSqrtKg * input.flowStressPa
        / Math.sqrt(rawCharpyJ / input.specimenLigamentAreaM2);
    if (!Double.isFinite(speedScale) || speedScale <= 0.0) {
      throw new IllegalArgumentException("Inputs do not produce a finite positive fracture-speed scale");
    }
    Margin minimum = new Margin(Double.POSITIVE_INFINITY, curve.getPoints().get(0).getPressurePa());
    List<PipelineDecompressionCurve.Point> points = curve.getPoints();
    for (int index = 1; index < points.size(); index++) {
      PipelineDecompressionCurve.Point high = points.get(index - 1);
      PipelineDecompressionCurve.Point low = points.get(index);
      double slope = (high.getWaveSpeedMPerS() - low.getWaveSpeedMPerS())
          / (high.getPressurePa() - low.getPressurePa());
      double lowPressure = low.getPressurePa();
      double lowWave = low.getWaveSpeedMPerS();
      if (lowWave < 0.0) {
        lowPressure -= lowWave / slope;
        lowWave = 0.0;
      }
      minimum = smaller(minimum, margin(lowPressure, lowWave, input, arrestPressure, speedScale));
      minimum = smaller(minimum,
          margin(high.getPressurePa(), high.getWaveSpeedMPerS(), input, arrestPressure, speedScale));
      if (slope > 0.0) {
        double stationary = input.externalPressurePa
            + arrestPressure * (1.0 + Math.pow(speedScale / (6.0 * arrestPressure * slope), 6.0 / 5.0));
        if (stationary > lowPressure && stationary < high.getPressurePa()) {
          minimum = smaller(minimum,
              margin(stationary, lowWave + slope * (stationary - lowPressure), input, arrestPressure, speedScale));
        }
      }
      if (low.getWaveSpeedMPerS() <= 0.0) {
        break;
      }
    }
    return minimum;
  }

  /**
   * Calculates the cited raw Battelle arrest differential pressure; package-visible for independent formula tests.
   *
   * @param input SI parameters
   * @param rawCharpyJ raw full-size upper-shelf Charpy energy in J
   * @return arrest differential pressure in Pa
   */
  static double arrestPressurePa(Parameters input, double rawCharpyJ) {
    double radius = input.outsideDiameterM / 2.0;
    double exponent = Math.PI * (rawCharpyJ / input.specimenLigamentAreaM2) * input.youngsModulusPa
        / (24.0 * input.flowStressPa * input.flowStressPa * Math.sqrt(radius * input.wallThicknessM));
    // Equivalent to acos(exp(-exponent)), stable as the energy tends to zero.
    double angle = 2.0 * Math.asin(Math.sqrt(-Math.expm1(-exponent) / 2.0));
    double result = 2.0 * input.wallThicknessM * input.flowStressPa / (3.33 * Math.PI * radius) * angle;
    if (!Double.isFinite(result) || result <= 0.0) {
      throw new IllegalArgumentException("Inputs do not produce a finite positive arrest pressure");
    }
    return result;
  }

  /**
   * Evaluates a margin using absolute EOS pressure and differential fracture pressure.
   *
   * @param pressure absolute internal pressure in Pa
   * @param wave decompression propagation speed in m/s
   * @param input project inputs
   * @param arrestPressure arrest differential pressure in Pa
   * @param speedScale empirical speed coefficient in m/s
   * @return local margin
   */
  private static Margin margin(double pressure, double wave, Parameters input, double arrestPressure,
      double speedScale) {
    double drivingRatio = (pressure - input.externalPressurePa) / arrestPressure - 1.0;
    double fracture = drivingRatio <= 0.0 ? 0.0 : speedScale * Math.pow(drivingRatio, 1.0 / 6.0);
    if (!Double.isFinite(fracture)) {
      throw new IllegalArgumentException("Inputs do not produce a finite fracture speed");
    }
    return new Margin(wave - fracture, pressure);
  }

  /**
   * Selects the worse margin.
   *
   * @param first retained result
   * @param second candidate
   * @return lower margin, retaining the first on a tie
   */
  private static Margin smaller(Margin first, Margin second) {
    return second.value < first.value ? second : first;
  }

  /** @return whether specialist review suppresses the numerical toughness result */
  public boolean isReferralRequired() {
    return !referrals.isEmpty();
  }

  /** @return minimum raw full-size Charpy energy in J, or null for unsupported scope */
  public Double getMinimumRawCharpyJ() {
    return minimumRawCharpyJ;
  }

  /** @return project-factor-adjusted minimum energy in J, or null for unsupported scope */
  public Double getMinimumCorrectedCharpyJ() {
    return minimumCorrectedCharpyJ;
  }

  /** @return minimum decompression-minus-fracture speed for supplied energy, or null */
  public Double getSuppliedMinimumVelocityMarginMPerS() {
    return suppliedMinimumVelocityMarginMPerS;
  }

  /** @return pressure where the supplied-energy margin is smallest, or null */
  public Double getControllingAbsolutePressurePa() {
    return controllingAbsolutePressurePa;
  }

  /** @return immutable numerical checks; empty when model scope is referred */
  public List<PipelineScreeningCheck> getChecks() {
    return checks;
  }

  /** @return immutable specialist referrals */
  public List<PipelineSpecialistReferral> getReferrals() {
    return referrals;
  }

  /** @return explicit-unit results, sources and limits for reporting */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("status", isReferralRequired() ? "REFERRAL_REQUIRED" : "NUMERICAL_SCREENING_ONLY");
    result.put("model", "BOUNDED_BATTELLE_TWO_CURVE");
    result.put("reference", REFERENCE);
    result.put("parameters", parameters.toMap());
    result.put("minimumRawCharpyJ", minimumRawCharpyJ);
    result.put("minimumCorrectedCharpyJ", minimumCorrectedCharpyJ);
    result.put("suppliedMinimumVelocityMarginMPerS", suppliedMinimumVelocityMarginMPerS);
    result.put("controllingAbsolutePressurePa", controllingAbsolutePressurePa);
    List<Map<String, Object>> checkRows = new ArrayList<Map<String, Object>>();
    for (PipelineScreeningCheck check : checks) {
      checkRows.add(check.toMap());
    }
    result.put("checks", checkRows);
    List<Map<String, Object>> referralRows = new ArrayList<Map<String, Object>>();
    for (PipelineSpecialistReferral finding : referrals) {
      referralRows.add(finding.toMap());
    }
    result.put("referrals", referralRows);
    result.put("qualification", "Project inputs and numerical comparison only; no fracture-control or code approval");
    result.put("engineeringApprovalRequired", Boolean.TRUE);
    return result;
  }

  /**
   * Explicit immutable project inputs, all quantities in SI units.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Parameters implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double outsideDiameterM;
    private final double wallThicknessM;
    private final double yieldStrengthPa;
    private final double flowStressPa;
    private final double youngsModulusPa;
    private final double charpyEnergyJ;
    private final double specimenLigamentAreaM2;
    private final double backfillCoefficientM2PerSqrtKg;
    private final double correctionFactor;
    private final double externalPressurePa;
    private final Service service;
    private final String parameterSource;
    private final String correctionSource;

    /**
     * Validates the explicit physical basis; no grade, specimen or backfill value is inferred.
     *
     * @param outsideDiameterM outside diameter in m
     * @param wallThicknessM effective structural wall in m, already adjusted for applicable allowances
     * @param yieldStrengthPa specified minimum yield strength in Pa, used for the scope guard
     * @param flowStressPa empirical flow stress in Pa, with project source
     * @param youngsModulusPa Young's modulus in Pa
     * @param charpyEnergyJ supplied full-size upper-shelf Charpy V-notch energy in J at the assessment temperature
     * @param specimenLigamentAreaM2 Charpy fracture-ligament area in m2; full-size 10 mm by 8 mm is 0.00008 m2
     * @param backfillCoefficientM2PerSqrtKg Battelle coefficient in m2/sqrt(kg), with geometry/backfill applicability
     * @param correctionFactor explicit multiplier on required raw energy, at least one
     * @param externalPressurePa external absolute pressure in Pa, including the declared assessment environment
     * @param service declared service category
     * @param parameterSource source of the material, specimen, geometry and backfill inputs
     * @param correctionSource source/justification for the correction factor, including an explicit uncorrected choice
     */
    public Parameters(double outsideDiameterM, double wallThicknessM, double yieldStrengthPa, double flowStressPa,
        double youngsModulusPa, double charpyEnergyJ, double specimenLigamentAreaM2,
        double backfillCoefficientM2PerSqrtKg, double correctionFactor, double externalPressurePa, Service service,
        String parameterSource, String correctionSource) {
      this.outsideDiameterM = positive(outsideDiameterM, "outside diameter");
      this.wallThicknessM = positive(wallThicknessM, "wall thickness");
      this.yieldStrengthPa = positive(yieldStrengthPa, "yield strength");
      this.flowStressPa = positive(flowStressPa, "flow stress");
      this.youngsModulusPa = positive(youngsModulusPa, "Young's modulus");
      this.charpyEnergyJ = positive(charpyEnergyJ, "Charpy energy");
      this.specimenLigamentAreaM2 = positive(specimenLigamentAreaM2, "specimen ligament area");
      this.backfillCoefficientM2PerSqrtKg = positive(backfillCoefficientM2PerSqrtKg, "backfill coefficient");
      this.correctionFactor = positive(correctionFactor, "correction factor");
      if (!Double.isFinite(externalPressurePa) || externalPressurePa < 0.0) {
        throw new IllegalArgumentException("External absolute pressure must be finite and nonnegative");
      }
      if (2.0 * wallThicknessM >= outsideDiameterM || flowStressPa < yieldStrengthPa || correctionFactor < 1.0
          || correctionFactor > Double.MAX_VALUE / MAX_RAW_CHARPY_J || charpyEnergyJ / correctionFactor == 0.0
          || service == null) {
        throw new IllegalArgumentException(
            "Require a positive bore, flow stress at least yield, factor at least one and service");
      }
      this.externalPressurePa = externalPressurePa;
      this.service = service;
      this.parameterSource = PipelineScreeningCheck.requireText(parameterSource, "parameter source");
      this.correctionSource = PipelineScreeningCheck.requireText(correctionSource, "correction source");
    }

    /** @return the declared, unrounded inputs and provenance */
    public Map<String, Object> toMap() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      result.put("outsideDiameterM", outsideDiameterM);
      result.put("wallThicknessM", wallThicknessM);
      result.put("yieldStrengthPa", yieldStrengthPa);
      result.put("flowStressPa", flowStressPa);
      result.put("youngsModulusPa", youngsModulusPa);
      result.put("charpyEnergyJ", charpyEnergyJ);
      result.put("specimenLigamentAreaM2", specimenLigamentAreaM2);
      result.put("backfillCoefficientM2PerSqrtKg", backfillCoefficientM2PerSqrtKg);
      result.put("correctionFactor", correctionFactor);
      result.put("externalPressurePa", externalPressurePa);
      result.put("service", service.name());
      result.put("parameterSource", parameterSource);
      result.put("correctionSource", correctionSource);
      return result;
    }

    /**
     * Checks a positive finite SI input.
     *
     * @param value physical input
     * @param name physical quantity
     * @return validated value
     */
    private static double positive(double value, String name) {
      if (!Double.isFinite(value) || value <= 0.0) {
        throw new IllegalArgumentException(name + " must be finite and positive");
      }
      return value;
    }
  }

  /** Local numerical minimum, never retained as a live model state. */
  private static final class Margin {
    private final double value;
    private final double pressure;

    /**
     * Records a velocity margin.
     *
     * @param value decompression minus fracture speed in m/s
     * @param pressure absolute pressure in Pa
     */
    private Margin(double value, double pressure) {
      this.value = value;
      this.pressure = pressure;
    }
  }
}

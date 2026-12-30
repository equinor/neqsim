package neqsim.process.mechanicaldesign.pipeline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.engineering.calculation.CalculationReadiness;
import neqsim.process.engineering.calculation.EngineeringCalculationContext;
import neqsim.process.engineering.calculation.EngineeringCalculationResult;
import neqsim.process.engineering.calculation.EngineeringCalculationResult.Status;
import neqsim.process.mechanicaldesign.pipeline.OnshoreCrossingInput.CrossingType;

/**
 * Native explicit-factor crossing, submerged-weight and elastic-overbend route screening calculations.
 *
 * <p>
 * These bounded calculations return review-required results even when every implemented check passes. They do not
 * select licensed crossing charts, qualify geotechnical resistance, model scour, or replace a nonlinear global-buckling
 * analysis.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class OnshoreRouteScreeningCalculator {
  /** Standard gravity used only for mass-to-force conversion, in m/s2. */
  public static final double STANDARD_GRAVITY_M_PER_S2 = 9.80665;
  /** Implemented calculation revision; not a standards edition. */
  private static final String METHOD_VERSION = "1.0";
  /** API equation-family label. */
  private static final String CROSSING = "onshore-uncased-crossing-explicit-factors";
  /** Fully submerged weight-method label. */
  private static final String BUOYANCY = "onshore-fully-submerged-buoyancy";
  /** Elastic overbend and weight-prism label. */
  private static final String UPHEAVAL = "onshore-half-sine-upheaval-screening";

  /** Utility class. */
  private OnshoreRouteScreeningCalculator() {
  }

  /**
   * Evaluates API RP 1102 earth, live, pressure, principal and fatigue stress equations.
   *
   * @param input explicit-factor uncased crossing input
   * @return review-required numerical assessment, or blocked/failed result
   */
  public static EngineeringCalculationResult<OnshoreRouteAssessment> assessCrossing(OnshoreCrossingInput input) {
    return assessCrossing(input, null);
  }

  /**
   * Evaluates a crossing while retaining the caller's design-case context.
   *
   * @param input explicit-factor uncased crossing input
   * @param context optional controlled engineering context
   * @return review-required numerical assessment, or blocked/failed result
   */
  public static EngineeringCalculationResult<OnshoreRouteAssessment> assessCrossing(OnshoreCrossingInput input,
      EngineeringCalculationContext context) {
    List<String> errors = input == null ? Collections.singletonList("crossing input is required")
        : input.validationErrors();
    EngineeringCalculationResult.Builder<OnshoreRouteAssessment> result = result(CROSSING,
        input == null ? null : input.toMap(), errors, context);
    if (!errors.isEmpty()) {
      return result.build();
    }
    try {
      return complete(result, crossing(input));
    } catch (IllegalArgumentException ex) {
      return numericalFailure(result, ex);
    }
  }

  /**
   * Checks both empty and water-filled cases and sizes concrete and alternative discrete restraints.
   *
   * @param input fully submerged pipe, material and project stability data
   * @return review-required numerical assessment, or blocked/failed result
   */
  public static EngineeringCalculationResult<OnshoreRouteAssessment> assessBuoyancy(OnshoreBuoyancyInput input) {
    return assessBuoyancy(input, null);
  }

  /**
   * Checks buoyancy while retaining the caller's design-case context.
   *
   * @param input fully submerged pipe, material and project stability data
   * @param context optional controlled engineering context
   * @return review-required numerical assessment, or blocked/failed result
   */
  public static EngineeringCalculationResult<OnshoreRouteAssessment> assessBuoyancy(OnshoreBuoyancyInput input,
      EngineeringCalculationContext context) {
    List<String> errors = input == null ? Collections.singletonList("buoyancy input is required")
        : input.validationErrors();
    EngineeringCalculationResult.Builder<OnshoreRouteAssessment> result = result(BUOYANCY,
        input == null ? null : input.toMap(), errors, context);
    if (!errors.isEmpty()) {
      return result.build();
    }
    try {
      return complete(result, buoyancy(input));
    } catch (IllegalArgumentException ex) {
      return numericalFailure(result, ex);
    }
  }

  /**
   * Computes crest uplift for the explicitly declared elastic half-sine profile and weight-only soil cover.
   *
   * @param input effective compression, profile and reviewed soil-weight-prism data
   * @return review-required numerical assessment, or blocked/failed result
   */
  public static EngineeringCalculationResult<OnshoreRouteAssessment> assessUpheaval(OnshoreUpheavalInput input) {
    return assessUpheaval(input, null);
  }

  /**
   * Checks an overbend while retaining the caller's design-case context.
   *
   * @param input effective compression, profile and reviewed soil-weight-prism data
   * @param context optional controlled engineering context
   * @return review-required numerical assessment, or blocked/failed result
   */
  public static EngineeringCalculationResult<OnshoreRouteAssessment> assessUpheaval(OnshoreUpheavalInput input,
      EngineeringCalculationContext context) {
    List<String> errors = input == null ? Collections.singletonList("upheaval input is required")
        : input.validationErrors();
    EngineeringCalculationResult.Builder<OnshoreRouteAssessment> result = result(UPHEAVAL,
        input == null ? null : input.toMap(), errors, context);
    if (!errors.isEmpty()) {
      return result.build();
    }
    try {
      return complete(result, upheaval(input));
    } catch (IllegalArgumentException ex) {
      return numericalFailure(result, ex);
    }
  }

  /**
   * Applies the uncased stress equations, retaining the distinction between principal and fatigue loads.
   *
   * @param in validated crossing data
   * @return numerical assessment
   */
  private static OnshoreRouteAssessment crossing(OnshoreCrossingInput in) {
    boolean railway = in.getType() == CrossingType.RAILWAY;
    double diameter = in.getOutsideDiameterM();
    double wall = in.getWallThicknessM();
    double pressure = in.getInternalPressureMPa();
    double surfacePressureMPa = in.getLiveLoadN() / in.getContactAreaM2() / 1.0e6;
    double earth = in.getEarthStiffnessFactor() * in.getEarthBurialFactor() * in.getEarthExcavationFactor()
        * in.getSoilUnitWeightNPerM3() * diameter / 1.0e6;
    double hoopConfiguration = railway ? in.getHoopTrackFactor() : in.getPavementFactor() * in.getAxleFactor();
    double longitudinalConfiguration = railway ? in.getLongitudinalTrackFactor() : hoopConfiguration;
    double liveHoop = in.getHoopStiffnessFactor() * in.getHoopGeometryFactor() * hoopConfiguration
        * in.getImpactFactor() * surfacePressureMPa;
    double liveLongitudinal = in.getLongitudinalStiffnessFactor() * in.getLongitudinalGeometryFactor()
        * longitudinalConfiguration * in.getImpactFactor() * surfacePressureMPa;
    double pressureHoop = pressure * (diameter - wall) / (2.0 * wall);
    double barlowHoop = pressure * diameter / (2.0 * wall);
    double thermal = -in.getYoungsModulusMPa() * in.getThermalExpansionPerK() * in.getTemperatureChangeK();
    double s1 = earth + liveHoop + pressureHoop;
    double s2 = liveLongitudinal + thermal + in.getPoissonRatio() * (earth + pressureHoop);
    double s3 = -pressure;
    double effective = Math.hypot(Math.hypot(s1 - s2, s2 - s3), s3 - s1) / Math.sqrt(2.0);
    double girthRange = railway ? in.getGirthWeldReductionFactor() * liveLongitudinal / in.getLongitudinalTrackFactor()
        : liveLongitudinal;
    double longitudinalRange = railway ? liveHoop / in.getHoopTrackFactor() : liveHoop;
    List<PipelineScreeningCheck> checks = new ArrayList<PipelineScreeningCheck>();
    String basis = OnshoreCrossingInput.EQUATION_BASIS;
    checks.add(new PipelineScreeningCheck("barlow-pressure-stress", barlowHoop,
        in.getDesignFactor() * in.getJointFactor() * in.getTemperatureDeratingFactor() * in.getSmysMPa(), "MPa",
        basis + "; equation 8"));
    checks.add(new PipelineScreeningCheck("effective-stress", effective, in.getDesignFactor() * in.getSmysMPa(), "MPa",
        basis + "; equations 9-13"));
    checks.add(new PipelineScreeningCheck("girth-weld-fatigue", girthRange,
        in.getDesignFactor() * in.getGirthFatigueLimitMPa(), "MPa",
        basis + (railway ? "; equations 15-16" : "; equation 17")));
    checks.add(new PipelineScreeningCheck("longitudinal-weld-fatigue", longitudinalRange,
        in.getDesignFactor() * in.getLongitudinalFatigueLimitMPa(), "MPa",
        basis + (railway ? "; equation 19" : "; equation 20")));
    Map<String, Double> quantities = new LinkedHashMap<String, Double>();
    quantities.put("surfacePressureMPa", surfacePressureMPa);
    quantities.put("earthHoopStressMPa", earth);
    quantities.put("liveHoopStressRangeMPa", liveHoop);
    quantities.put("liveLongitudinalStressRangeMPa", liveLongitudinal);
    quantities.put("pressureHoopStressMPa", pressureHoop);
    quantities.put("barlowHoopStressMPa", barlowHoop);
    quantities.put("thermalLongitudinalStressMPa", thermal);
    quantities.put("principalHoopStressMPa", s1);
    quantities.put("principalLongitudinalStressMPa", s2);
    quantities.put("principalRadialStressMPa", s3);
    quantities.put("effectiveStressMPa", effective);
    quantities.put("girthWeldStressRangeMPa", girthRange);
    quantities.put("longitudinalWeldStressRangeMPa", longitudinalRange);
    quantities.put("wallDiameterRatio", wall / diameter);
    quantities.put("coverBoreRatio", in.getCoverDepthM() / in.getBoredDiameterM());
    quantities.put("boreDiameterRatio", in.getBoredDiameterM() / diameter);
    Map<String, String> provenance = new LinkedHashMap<String, String>(in.getReferences());
    provenance.put("equations", basis + "; earth 1; surface pressure 2; live load " + (railway ? "3-4" : "5-6")
        + "; pressure 7-8; principal/effective 9-13; fatigue 14-20");
    provenance.put("crossingType", in.getType().name());
    return new OnshoreRouteAssessment(CROSSING, quantities, Collections.<String, Boolean>emptyMap(), checks, provenance,
        Arrays.asList(
            "Uncased crossing equation evaluation only; licensed chart selection, soil inputs, "
                + "critical axle arrangement, weld location and method applicability require independent review.",
            "Soil moduli, cover and bored diameter are retained for chart-factor review; charts are not interpolated.",
            "Fatigue checks use supplied endurance limits, not a cycle-counting or cumulative-damage assessment."));
  }

  /**
   * Checks two content states at the assessed coating and solves concrete and restraint alternatives analytically.
   *
   * @param in validated fully submerged pipe data
   * @return numerical assessment
   */
  private static OnshoreRouteAssessment buoyancy(OnshoreBuoyancyInput in) {
    double diameter = in.getOutsideDiameterM();
    double innerDiameter = diameter - 2.0 * in.getWallThicknessM();
    double steelArea = Math.PI * in.getWallThicknessM() * (diameter - in.getWallThicknessM());
    double innerArea = Math.PI * innerDiameter * innerDiameter / 4.0;
    double coatedDiameter = diameter + 2.0 * in.getCoatingThicknessM();
    double baseDisplacedArea = Math.PI * coatedDiameter * coatedDiameter / 4.0;
    double coatingArea = Math.PI * in.getCoatingThicknessM() * (diameter + in.getCoatingThicknessM());
    double concreteArea = Math.PI * in.getConcreteThicknessM() * (coatedDiameter + in.getConcreteThicknessM());
    double outsideArea = baseDisplacedArea + concreteArea;
    double dryBaseMass = steelArea * in.getSteelDensityKgM3() + coatingArea * in.getCoatingDensityKgM3();
    double dryMass = dryBaseMass + concreteArea * in.getConcreteDensityKgM3();
    double buoyantForce = outsideArea * in.getExternalWaterDensityKgM3() * STANDARD_GRAVITY_M_PER_S2;
    double targetForce = in.getRequiredSafetyFactor() * buoyantForce;
    Map<String, Double> quantities = new LinkedHashMap<String, Double>();
    Map<String, Boolean> decisions = new LinkedHashMap<String, Boolean>();
    List<PipelineScreeningCheck> checks = new ArrayList<PipelineScreeningCheck>();
    List<String> limitations = new ArrayList<String>();
    quantities.put("gravityMPerS2", STANDARD_GRAVITY_M_PER_S2);
    quantities.put("steelAreaM2", steelArea);
    quantities.put("internalAreaM2", innerArea);
    quantities.put("coatingAreaM2", coatingArea);
    quantities.put("concreteAreaM2", concreteArea);
    quantities.put("displacedAreaM2", outsideArea);
    quantities.put("dryMassKgPerM", dryMass);
    quantities.put("buoyantForceNPerM", buoyantForce);
    quantities.put("requiredDownwardForceNPerM", targetForce);
    for (String state : new String[] {"empty", "waterFilled"}) {
      double contentsMass = "empty".equals(state) ? 0.0 : innerArea * in.getFillWaterDensityKgM3();
      double weight = (dryMass + contentsMass) * STANDARD_GRAVITY_M_PER_S2;
      double deficit = Math.max(0.0, targetForce - weight);
      quantities.put(state + "WeightNPerM", weight);
      quantities.put(state + "NetDownwardForceNPerM", weight - buoyantForce);
      quantities.put(state + "AchievedSafetyFactor", weight / buoyantForce);
      quantities.put(state + "AdditionalDesignRestraintNPerM", deficit);
      checks.add(new PipelineScreeningCheck(state + "-buoyancy", targetForce, weight, "N/m",
          "Archimedes displaced-volume balance; project downward-weight/buoyancy safety factor"));
      concreteSizing(in, state, dryBaseMass + contentsMass, baseDisplacedArea, coatedDiameter, quantities, decisions,
          limitations);
      restraintSizing(in, state, deficit, quantities, decisions, limitations);
    }
    Map<String, String> provenance = new LinkedHashMap<String, String>(in.getReferences());
    provenance.put("equations", "Annular cross sections; Archimedes' principle; W >= safetyFactor * B");
    provenance.put("concreteSizing",
        "Analytical total radial thickness; concrete displaces additional water; no stepped search");
    limitations.add("Fully submerged static empty and water-filled cases only; no soil support, adhesion, scour, "
        + "hydrodynamic loads, trapped air, flooding sequence or partial submergence is credited.");
    limitations.add("Set-on weights and anchors are separate alternatives at the assessed concrete thickness. "
        + "Their load transfer, local pipe stresses, durability and geotechnical design capacity require review.");
    return new OnshoreRouteAssessment(BUOYANCY, quantities, decisions, checks, provenance, limitations);
  }

  /**
   * Solves the concrete annulus exactly, explicitly distinguishing density infeasibility from the thickness bound.
   *
   * @param in validated project data
   * @param state output key prefix
   * @param baseMass pipe, coating and contents mass without concrete, in kg/m
   * @param baseArea displaced area without concrete, in m2
   * @param baseDiameter coated diameter without concrete, in m
   * @param quantities numerical output destination
   * @param decisions feasibility output destination
   * @param limitations explanation destination
   */
  private static void concreteSizing(OnshoreBuoyancyInput in, String state, double baseMass, double baseArea,
      double baseDiameter, Map<String, Double> quantities, Map<String, Boolean> decisions, List<String> limitations) {
    double factoredWaterDensity = in.getRequiredSafetyFactor() * in.getExternalWaterDensityKgM3();
    double deficitMass = factoredWaterDensity * baseArea - baseMass;
    double effectiveConcreteDensity = in.getConcreteDensityKgM3() - factoredWaterDensity;
    Double required = null;
    if (deficitMass <= 0.0) {
      required = Double.valueOf(0.0);
    } else if (effectiveConcreteDensity > 0.0) {
      double diameterSquareIncrease = 4.0 * deficitMass / effectiveConcreteDensity / Math.PI;
      double outerDiameter = Math.sqrt(baseDiameter * baseDiameter + diameterSquareIncrease);
      required = Double.valueOf(diameterSquareIncrease / (2.0 * (outerDiameter + baseDiameter)));
    } else {
      limitations.add(state + ": concrete cannot achieve the requested ratio because its density does not exceed "
          + "safetyFactor * externalWaterDensity and the pipe without concrete already fails.");
    }
    boolean feasible = required != null && required.doubleValue() <= in.getMaximumConcreteThicknessM();
    quantities.put(state + "RequiredTotalConcreteThicknessM", required);
    decisions.put(state + "ConcreteTargetHasFiniteSolution", required != null);
    decisions.put(state + "ConcreteTargetWithinThicknessLimit", feasible);
    if (required != null && !feasible) {
      limitations.add(state + ": required total concrete thickness exceeds the explicit fabrication limit.");
    }
    double maxThickness = in.getMaximumConcreteThicknessM();
    double maxArea = Math.PI * maxThickness * (baseDiameter + maxThickness);
    double maximumWeight = (baseMass + maxArea * in.getConcreteDensityKgM3()) * STANDARD_GRAVITY_M_PER_S2;
    double maximumTarget = factoredWaterDensity * (baseArea + maxArea) * STANDARD_GRAVITY_M_PER_S2;
    quantities.put(state + "MaximumConcreteMarginNPerM", maximumWeight - maximumTarget);
    decisions.put(state + "TargetMetAtMaximumConcreteThickness", maximumWeight >= maximumTarget);
  }

  /**
   * Calculates independent anchor and set-on-weight spacing limits, including each weight's displacement.
   *
   * @param in validated project data
   * @param state output key prefix
   * @param deficit additional design downward resistance needed in N/m
   * @param quantities numerical output destination
   * @param decisions option feasibility destination
   * @param limitations explanation destination
   */
  private static void restraintSizing(OnshoreBuoyancyInput in, String state, double deficit,
      Map<String, Double> quantities, Map<String, Boolean> decisions, List<String> limitations) {
    boolean needed = deficit > 0.0;
    boolean anchorAvailable = in.getAnchorDesignResistanceN() > 0.0;
    double setOnCapacity = in.getSetOnWeightMassKg() == 0.0 ? 0.0
        : STANDARD_GRAVITY_M_PER_S2 * in.getSetOnWeightMassKg()
            * (1.0 - in.getRequiredSafetyFactor() * in.getExternalWaterDensityKgM3() / in.getSetOnWeightDensityKgM3());
    boolean setOnAvailable = setOnCapacity > 0.0;
    decisions.put(state + "AdditionalRestraintRequired", needed);
    decisions.put(state + "AnchorOptionAvailable", anchorAvailable);
    decisions.put(state + "SetOnWeightOptionAvailable", setOnAvailable);
    quantities.put(state + "MaximumAnchorSpacingM",
        needed && anchorAvailable ? Double.valueOf(in.getAnchorDesignResistanceN() / deficit) : null);
    quantities.put(state + "MaximumSetOnWeightSpacingM",
        needed && setOnAvailable ? Double.valueOf(setOnCapacity / deficit) : null);
    quantities.put(state + "SetOnWeightDesignContributionN", setOnCapacity);
    if (needed && in.getSetOnWeightMassKg() > 0.0 && !setOnAvailable) {
      limitations.add(state + ": the supplied set-on weight has no positive design contribution after its "
          + "factored displaced-water force is included.");
    }
  }

  /**
   * Evaluates linear beam equilibrium at a half-sine crest against a weight-only soil prism.
   *
   * @param in validated overbend model data
   * @return numerical assessment
   */
  private static OnshoreRouteAssessment upheaval(OnshoreUpheavalInput in) {
    double diameter = in.getOutsideDiameterM();
    double wall = in.getWallThicknessM();
    double inside = diameter - 2.0 * wall;
    double secondMoment = Math.PI / 16.0 * wall * (diameter - wall) * (diameter * diameter + inside * inside);
    double rigidity = in.getYoungsModulusPa() * secondMoment;
    double waveNumber = Math.PI / in.getImperfectionSpanM();
    double curvature = in.getImperfectionHeightM() * waveNumber * waveNumber;
    double compressionUplift = in.getEffectiveCompressiveForceN() * curvature;
    double elasticRestoring = rigidity * curvature * waveNumber * waveNumber;
    double uplift = Math.max(0.0, compressionUplift - elasticRestoring);
    double soilWeightPerCover = in.getEffectiveSoilUnitWeightNPerM3() * in.getSoilPrismWidthM();
    double soilResistance = soilWeightPerCover * in.getCoverDepthM();
    double demand = in.getLoadFactor() * uplift + Math.max(0.0, -in.getEffectivePipeWeightNPerM());
    double resistance = soilResistance + Math.max(0.0, in.getEffectivePipeWeightNPerM());
    double requiredCover = Math.max(0.0,
        (in.getLoadFactor() * uplift - in.getEffectivePipeWeightNPerM()) / soilWeightPerCover);
    Map<String, Double> quantities = new LinkedHashMap<String, Double>();
    quantities.put("secondMomentM4", secondMoment);
    quantities.put("bendingRigidityNM2", rigidity);
    quantities.put("maximumProfileSlope", in.getImperfectionHeightM() * waveNumber);
    quantities.put("crestCurvaturePerM", curvature);
    quantities.put("elasticOuterFibreBendingStrain", curvature * diameter / 2.0);
    quantities.put("compressionUpliftNPerM", compressionUplift);
    quantities.put("elasticRestoringForceNPerM", elasticRestoring);
    quantities.put("mechanicalUpliftNPerM", uplift);
    quantities.put("soilWeightResistanceNPerM", soilResistance);
    quantities.put("designUpliftDemandNPerM", demand);
    quantities.put("totalDownwardResistanceNPerM", resistance);
    quantities.put("requiredCoverDepthM", requiredCover);
    quantities.put("coverMarginM", in.getCoverDepthM() - requiredCover);
    List<PipelineScreeningCheck> checks = Collections.singletonList(new PipelineScreeningCheck("upheaval-cover-weight",
        demand, resistance, "N/m", "Linear beam crest equilibrium; weight-only soil prism; project load factor"));
    Map<String, String> provenance = new LinkedHashMap<String, String>(in.getReferences());
    provenance.put("profileBasis", OnshoreUpheavalInput.PROFILE_BASIS);
    provenance.put("equations", "y=h*sin(pi*x/L); EI*y''''+P*y''+q=0; crest q=max(0,h*(P*k^2-EI*k^4)); "
        + "soil weight=effectiveUnitWeight*prismWidth*cover");
    return new OnshoreRouteAssessment(UPHEAVAL, quantities, Collections.<String, Boolean>emptyMap(), checks, provenance,
        Arrays.asList(
            "Local elastic screening of an initially straight stress-free pipe constrained to "
                + "the specified half-sine profile; not a DNV-RP-F110 global-buckling qualification.",
            "Effective axial force must include the correct pressure, temperature, restraint and installation history. "
                + "Elastic strain and initial curvature require independent verification.",
            "Weight-only soil prism: no cohesion, friction, arching or suction is credited. Drainage, uplift mobilisation, "
                + "cyclic degradation, scour, water table and required survey resolution require geotechnical review.",
            "A zero-height profile produces zero modeled mechanical uplift; it does not demonstrate immunity to unmeasured imperfections."));
  }

  /**
   * Prepares a provenance-bearing result with actionable blockers before numerical work.
   *
   * @param method stable calculation identifier
   * @param snapshot supplied explicit-unit inputs, or null
   * @param errors readiness findings
   * @param context optional controlled engineering context
   * @return result builder, blocked when an input finding exists
   */
  private static EngineeringCalculationResult.Builder<OnshoreRouteAssessment> result(String method,
      Map<String, Object> snapshot, List<String> errors, EngineeringCalculationContext context) {
    CalculationReadiness.Builder readiness = CalculationReadiness.builder();
    for (String error : errors) {
      readiness.addBlocker("ROUTE_INPUT", error,
          "Supply a finite, in-domain value and the requested project or factor source");
    }
    readiness.addWarning("ROUTE_ENGINEERING_REVIEW", "Route methods are bounded engineering screening calculations",
        "Review applicability, project inputs, source factors and the returned limitations");
    return EngineeringCalculationResult.<OnshoreRouteAssessment>builder(method, method, METHOD_VERSION).context(context)
        .readiness(readiness.build()).input("routeInput", snapshot).status(Status.BLOCKED)
        .message(errors.isEmpty() ? "Inputs satisfy implemented numerical bounds; engineering review remains required"
            : "Calculation blocked by incomplete or out-of-domain route inputs");
  }

  /**
   * Finishes a finite calculation without converting a check verdict into engineering approval.
   *
   * @param result prepared result builder
   * @param assessment calculated typed assessment
   * @return review-required result
   */
  private static EngineeringCalculationResult<OnshoreRouteAssessment> complete(
      EngineeringCalculationResult.Builder<OnshoreRouteAssessment> result, OnshoreRouteAssessment assessment) {
    for (String limitation : assessment.getLimitations()) {
      result.warning(limitation);
    }
    return result.status(Status.CALCULATED_REVIEW_REQUIRED).value(assessment)
        .message(
            assessment.allConstraintsSatisfied() ? "All implemented checks pass; engineering review remains required"
                : "One or more implemented checks fail; revise the design and obtain engineering review")
        .build();
  }

  /**
   * Reports numerical overflow or an unrepresentable derived check without publishing partial results.
   *
   * @param result prepared result builder
   * @param exception numerical-domain failure
   * @return failed result with an explicit cause
   */
  private static EngineeringCalculationResult<OnshoreRouteAssessment> numericalFailure(
      EngineeringCalculationResult.Builder<OnshoreRouteAssessment> result, IllegalArgumentException exception) {
    return result.status(Status.FAILED).message("Route numerical evaluation failed: " + exception.getMessage()).build();
  }
}

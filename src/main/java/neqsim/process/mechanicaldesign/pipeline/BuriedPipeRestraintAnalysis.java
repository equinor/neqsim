package neqsim.process.mechanicaldesign.pipeline;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;

/**
 * Straight buried-pipe restraint and buried-to-flexible transition screening.
 *
 * <p>
 * Zero axial strain gives {@code sigmaL = nu*sigmaH - E*alpha*deltaT}. The difference between free end-cap force and
 * restrained wall force is {@code F = p*Ai - As*sigmaL}. Constant limiting axial soil friction then gives
 * {@code L = abs(F)/f} and the signed end movement {@code F*abs(F)/(2*E*As*f)}, obtained by integrating a triangular
 * strain distribution. These are elastic, straight-pipe, semi-infinite transition equations; they do not solve a buried
 * bend, finite-length end restraints or a soil-spring model.
 * </p>
 *
 * <p>
 * The normal soil-load model and every stress/referral limit are explicit project inputs. A source label does not
 * establish code-table verification or engineering approval. Pressure is differential MPa; force is N and movement is
 * m. Negative force/movement denotes contraction.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class BuriedPipeRestraintAnalysis {
  /** Standard gravity for conversion from mass to weight. */
  private static final double GRAVITY = 9.80665;
  /** Maximum independent load cases in one bounded assessment. */
  private static final int MAX_CASES = 64;

  /** No mutable calculator state. */
  private BuriedPipeRestraintAnalysis() {
  }

  /** Available plane-stress equivalent-stress criteria. */
  public enum CombinedCriterion {
    VON_MISES, TRESCA
  }

  /** Geometry and elastic properties of the explicitly selected load-bearing wall. */
  public static final class PipeSection implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double outsideDiameterM;
    private final double wallThicknessM;
    private final double smysMPa;
    private final double youngsModulusMPa;
    private final double poissonRatio;
    private final double thermalExpansionPerK;
    private final double steelDensityKgM3;
    private final String reference;

    /**
     * Defines the analysis section; the same selected wall supplies stress, area and mass.
     *
     * @param outsideDiameterM outside diameter in m
     * @param wallThicknessM explicit load-bearing wall in m
     * @param smysMPa specified minimum yield strength in MPa
     * @param youngsModulusMPa elastic modulus in MPa
     * @param poissonRatio Poisson ratio in [0, 0.5)
     * @param thermalExpansionPerK linear thermal expansion per kelvin
     * @param steelDensityKgM3 steel density in kg/m3
     * @param reference geometry, wall convention and material source
     */
    public PipeSection(double outsideDiameterM, double wallThicknessM, double smysMPa, double youngsModulusMPa,
        double poissonRatio, double thermalExpansionPerK, double steelDensityKgM3, String reference) {
      positive(outsideDiameterM, "outsideDiameterM");
      positive(wallThicknessM, "wallThicknessM");
      positive(smysMPa, "smysMPa");
      positive(youngsModulusMPa, "youngsModulusMPa");
      nonnegative(thermalExpansionPerK, "thermalExpansionPerK");
      positive(steelDensityKgM3, "steelDensityKgM3");
      nonnegative(poissonRatio, "poissonRatio");
      if (2.0 * wallThicknessM >= outsideDiameterM || poissonRatio >= 0.5) {
        throw new IllegalArgumentException("Require a positive bore and Poisson ratio below 0.5");
      }
      this.outsideDiameterM = outsideDiameterM;
      this.wallThicknessM = wallThicknessM;
      this.smysMPa = smysMPa;
      this.youngsModulusMPa = youngsModulusMPa;
      this.poissonRatio = poissonRatio;
      this.thermalExpansionPerK = thermalExpansionPerK;
      this.steelDensityKgM3 = steelDensityKgM3;
      this.reference = PipelineScreeningCheck.requireText(reference, "pipe reference");
    }

    /** @return selected steel area in square metres */
    public double getSteelAreaM2() {
      return Math.PI * wallThicknessM * (outsideDiameterM - wallThicknessM);
    }

    /** @return bore area in square metres */
    public double getBoreAreaM2() {
      double bore = outsideDiameterM - 2.0 * wallThicknessM;
      return Math.PI * bore * bore / 4.0;
    }

    /** @return geometry and material inputs with their source */
    public Map<String, Object> toMap() {
      Map<String, Object> map = new LinkedHashMap<String, Object>();
      map.put("outsideDiameterM", outsideDiameterM);
      map.put("wallThicknessM", wallThicknessM);
      map.put("smysMPa", smysMPa);
      map.put("youngsModulusMPa", youngsModulusMPa);
      map.put("poissonRatio", poissonRatio);
      map.put("thermalExpansionPerK", thermalExpansionPerK);
      map.put("steelDensityKgM3", steelDensityKgM3);
      map.put("reference", reference);
      return map;
    }
  }

  /** Explicit constant-friction envelope; this does not derive geotechnical design resistance. */
  public static final class Soil implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double centrelineDepthM;
    private final double unitWeightNPerM3;
    private final double overburdenMultiplier;
    private final double lowerFrictionCoefficient;
    private final double upperFrictionCoefficient;
    private final double coatingFactor;
    private final String reference;

    /**
     * Defines {@code f = mu*coatingFactor*(multiplier*gamma*H*D + pipeAndContentsWeight)}.
     *
     * @param centrelineDepthM depth to pipe centreline, not crown cover, in m
     * @param unitWeightNPerM3 selected soil unit weight in N/m3, including the project groundwater basis
     * @param overburdenMultiplier explicit coefficient of the simplified normal-load model
     * @param lowerFrictionCoefficient lower nonnegative axial friction coefficient
     * @param upperFrictionCoefficient upper coefficient, at least the lower value
     * @param coatingFactor explicit positive coating/interface multiplier
     * @param reference geotechnical, interface and normal-load model source
     */
    public Soil(double centrelineDepthM, double unitWeightNPerM3, double overburdenMultiplier,
        double lowerFrictionCoefficient, double upperFrictionCoefficient, double coatingFactor, String reference) {
      nonnegative(centrelineDepthM, "centrelineDepthM");
      nonnegative(unitWeightNPerM3, "unitWeightNPerM3");
      positive(overburdenMultiplier, "overburdenMultiplier");
      positive(coatingFactor, "coatingFactor");
      nonnegative(lowerFrictionCoefficient, "lowerFrictionCoefficient");
      nonnegative(upperFrictionCoefficient, "upperFrictionCoefficient");
      if (upperFrictionCoefficient < lowerFrictionCoefficient) {
        throw new IllegalArgumentException("Upper friction coefficient must be at least the lower coefficient");
      }
      this.centrelineDepthM = centrelineDepthM;
      this.unitWeightNPerM3 = unitWeightNPerM3;
      this.overburdenMultiplier = overburdenMultiplier;
      this.lowerFrictionCoefficient = lowerFrictionCoefficient;
      this.upperFrictionCoefficient = upperFrictionCoefficient;
      this.coatingFactor = coatingFactor;
      this.reference = PipelineScreeningCheck.requireText(reference, "soil reference");
    }

    /**
     * Converts explicitly selected interface angles to friction coefficients using tangent.
     *
     * @param depth centreline depth in m
     * @param unitWeight soil unit weight in N/m3
     * @param multiplier explicit normal-load multiplier
     * @param lowerAngleDegrees lower interface friction angle in degrees
     * @param upperAngleDegrees upper interface friction angle in degrees
     * @param coating explicit coating factor
     * @param reference project interface-angle and normal-load source
     * @return equivalent coefficient-based soil envelope
     */
    public static Soil fromFrictionAngles(double depth, double unitWeight, double multiplier, double lowerAngleDegrees,
        double upperAngleDegrees, double coating, String reference) {
      nonnegative(lowerAngleDegrees, "lowerAngleDegrees");
      nonnegative(upperAngleDegrees, "upperAngleDegrees");
      if (upperAngleDegrees >= 90.0 || lowerAngleDegrees > upperAngleDegrees) {
        throw new IllegalArgumentException("Require 0 <= lower angle <= upper angle < 90 degrees");
      }
      return new Soil(depth, unitWeight, multiplier, Math.tan(Math.toRadians(lowerAngleDegrees)),
          Math.tan(Math.toRadians(upperAngleDegrees)), coating, reference);
    }

    /** @return soil envelope and traceable normal-load convention */
    public Map<String, Object> toMap() {
      Map<String, Object> map = new LinkedHashMap<String, Object>();
      map.put("centrelineDepthM", centrelineDepthM);
      map.put("unitWeightNPerM3", unitWeightNPerM3);
      map.put("overburdenMultiplier", overburdenMultiplier);
      map.put("lowerFrictionCoefficient", lowerFrictionCoefficient);
      map.put("upperFrictionCoefficient", upperFrictionCoefficient);
      map.put("coatingFactor", coatingFactor);
      map.put("reference", reference);
      return map;
    }
  }

  /** A named operation, hydrotest, shut-in or cold-temperature case. */
  public static final class LoadCase implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String id;
    private final double pressureMPa;
    private final double operatingTemperatureC;
    private final double installationTemperatureC;
    private final double contentsDensityKgM3;
    private final double strengthTemperatureFactor;
    private final String reference;

    /**
     * Defines a differential-pressure and signed-temperature-change case.
     *
     * @param id unique case name
     * @param pressureMPa internal minus external pressure in MPa
     * @param operatingTemperatureC case temperature in Celsius
     * @param installationTemperatureC stress-free tie-in temperature in Celsius
     * @param contentsDensityKgM3 case contents density in kg/m3
     * @param strengthTemperatureFactor reviewed temperature multiplier on SMYS, in (0,1]
     * @param reference process/load and temperature-factor source
     */
    public LoadCase(String id, double pressureMPa, double operatingTemperatureC, double installationTemperatureC,
        double contentsDensityKgM3, double strengthTemperatureFactor, String reference) {
      this.id = PipelineScreeningCheck.requireText(id, "case id");
      nonnegative(pressureMPa, "pressureMPa");
      temperature(operatingTemperatureC);
      temperature(installationTemperatureC);
      nonnegative(contentsDensityKgM3, "contentsDensityKgM3");
      positive(strengthTemperatureFactor, "strengthTemperatureFactor");
      if (strengthTemperatureFactor > 1.0) {
        throw new IllegalArgumentException("Strength temperature factor must not exceed one");
      }
      this.pressureMPa = pressureMPa;
      this.operatingTemperatureC = operatingTemperatureC;
      this.installationTemperatureC = installationTemperatureC;
      this.contentsDensityKgM3 = contentsDensityKgM3;
      this.strengthTemperatureFactor = strengthTemperatureFactor;
      this.reference = PipelineScreeningCheck.requireText(reference, "load-case reference");
    }

    /** @return load case identifier */
    public String getId() {
      return id;
    }

    /** @return operating minus installation temperature in kelvin */
    public double getTemperatureChangeK() {
      return operatingTemperatureC - installationTemperatureC;
    }

    /** @return explicit load-case inputs and source */
    public Map<String, Object> toMap() {
      Map<String, Object> map = new LinkedHashMap<String, Object>();
      map.put("id", id);
      map.put("pressureMPa", pressureMPa);
      map.put("operatingTemperatureC", operatingTemperatureC);
      map.put("installationTemperatureC", installationTemperatureC);
      map.put("contentsDensityKgM3", contentsDensityKgM3);
      map.put("strengthTemperatureFactor", strengthTemperatureFactor);
      map.put("reference", reference);
      return map;
    }
  }

  /** Reviewed stress criteria; no edition table is inferred from the labels. */
  public static final class StressLimits implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String code;
    private final String edition;
    private final double longitudinalFactor;
    private final double combinedFactor;
    private final CombinedCriterion combinedCriterion;
    private final String reference;

    /**
     * Defines the reviewed factors multiplying SMYS and each case's temperature factor.
     *
     * @param code ASME_B31_4 or ASME_B31_8
     * @param edition applicable edition or explicit project-screening identifier
     * @param longitudinalFactor limit on absolute axial stress divided by SMYS times temperature factor
     * @param combinedFactor limit on the selected equivalent stress on the same basis
     * @param combinedCriterion VON_MISES or plane-stress TRESCA
     * @param reference reviewed clause/table/load-category or explicit project-factor source
     */
    public StressLimits(String code, String edition, double longitudinalFactor, double combinedFactor,
        CombinedCriterion combinedCriterion, String reference) {
      if (!"ASME_B31_4".equals(code) && !"ASME_B31_8".equals(code)) {
        throw new IllegalArgumentException("Select ASME_B31_4 or ASME_B31_8 explicitly");
      }
      positive(longitudinalFactor, "longitudinalFactor");
      positive(combinedFactor, "combinedFactor");
      if (combinedCriterion == null) {
        throw new IllegalArgumentException("Select a combined-stress criterion");
      }
      this.code = code;
      this.edition = PipelineScreeningCheck.requireText(edition, "edition");
      this.longitudinalFactor = longitudinalFactor;
      this.combinedFactor = combinedFactor;
      this.combinedCriterion = combinedCriterion;
      this.reference = PipelineScreeningCheck.requireText(reference, "stress-limit reference");
    }

    /** @return selected criteria, factors and their source */
    public Map<String, Object> toMap() {
      Map<String, Object> map = new LinkedHashMap<String, Object>();
      map.put("code", code);
      map.put("edition", edition);
      map.put("longitudinalFactor", longitudinalFactor);
      map.put("combinedFactor", combinedFactor);
      map.put("combinedCriterion", combinedCriterion.name());
      map.put("reference", reference);
      return map;
    }
  }

  /** Complete immutable project input, including referral thresholds and optional known buried length. */
  public static final class Input implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final PipeSection pipe;
    private final Soil soil;
    private final StressLimits limits;
    private final List<LoadCase> cases;
    private final double anchorForceThresholdN;
    private final double endMovementThresholdM;
    private final Double availableBuriedLengthM;

    /**
     * Copies a bounded load-case list and validates the geometric/threshold basis.
     *
     * @param pipe analysis section
     * @param soil explicit soil envelope
     * @param limits reviewed stress criteria
     * @param cases one through 64 uniquely named cases
     * @param anchorForceThresholdN user referral threshold for absolute anchor force in N
     * @param endMovementThresholdM user referral threshold for absolute free-end movement in m
     * @param availableBuriedLengthM known straight buried length in m, or null when not established
     */
    public Input(PipeSection pipe, Soil soil, StressLimits limits, List<LoadCase> cases, double anchorForceThresholdN,
        double endMovementThresholdM, Double availableBuriedLengthM) {
      if (pipe == null || soil == null || limits == null || cases == null || cases.isEmpty()
          || cases.size() > MAX_CASES) {
        throw new IllegalArgumentException("Provide pipe, soil, stress limits and one through 64 load cases");
      }
      positive(anchorForceThresholdN, "anchorForceThresholdN");
      positive(endMovementThresholdM, "endMovementThresholdM");
      if (availableBuriedLengthM != null) {
        positive(availableBuriedLengthM, "availableBuriedLengthM");
      }
      if (soil.centrelineDepthM < pipe.outsideDiameterM / 2.0) {
        throw new IllegalArgumentException("The buried-pipe model requires nonnegative cover above the crown");
      }
      Set<String> names = new HashSet<String>();
      for (LoadCase load : cases) {
        if (load == null || !names.add(load.id)) {
          throw new IllegalArgumentException("Load-case names must be unique");
        }
      }
      this.pipe = pipe;
      this.soil = soil;
      this.limits = limits;
      this.cases = Collections.unmodifiableList(new ArrayList<LoadCase>(cases));
      this.anchorForceThresholdN = anchorForceThresholdN;
      this.endMovementThresholdM = endMovementThresholdM;
      this.availableBuriedLengthM = availableBuriedLengthM;
    }

    /** @return immutable case list */
    public List<LoadCase> getCases() {
      return cases;
    }

    /** @return full reproducible input basis */
    public Map<String, Object> toMap() {
      Map<String, Object> map = new LinkedHashMap<String, Object>();
      map.put("pipe", pipe.toMap());
      map.put("soil", soil.toMap());
      map.put("limits", limits.toMap());
      List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
      for (LoadCase load : cases) {
        rows.add(load.toMap());
      }
      map.put("cases", rows);
      map.put("anchorForceThresholdN", anchorForceThresholdN);
      map.put("endMovementThresholdM", endMovementThresholdM);
      map.put("availableBuriedLengthM", availableBuriedLengthM);
      return map;
    }
  }

  /** Constant-friction response for one bound of the soil envelope. */
  public static final class FrictionResponse implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double frictionCoefficient;
    private final double frictionNPerM;
    private final Double virtualAnchorLengthM;
    private final Double semiInfiniteEndMovementM;
    private final String applicability;

    /**
     * Integrates the constant-friction triangular axial-strain distribution.
     *
     * @param coefficient selected friction coefficient
     * @param friction constant resistance in N/m
     * @param force signed transition force in N
     * @param axialStiffness EA in N
     * @param availableLength optional known buried length in m
     */
    private FrictionResponse(double coefficient, double friction, double force, double axialStiffness,
        Double availableLength) {
      nonnegative(friction, "axial soil friction");
      positive(axialStiffness, "axial stiffness");
      frictionCoefficient = coefficient;
      frictionNPerM = friction;
      if (force != 0.0 && friction == 0.0) {
        virtualAnchorLengthM = null;
        semiInfiniteEndMovementM = null;
        applicability = "UNBOUNDED_ZERO_FRICTION";
      } else {
        virtualAnchorLengthM = force == 0.0 ? 0.0 : Math.abs(force) / friction;
        semiInfiniteEndMovementM = force == 0.0 ? 0.0 : force * Math.abs(force) / (2.0 * axialStiffness * friction);
        finite(virtualAnchorLengthM, "virtual anchor length");
        finite(semiInfiniteEndMovementM, "end movement");
        applicability = availableLength == null ? "BURIED_LENGTH_NOT_VERIFIED"
            : virtualAnchorLengthM <= availableLength ? "WITHIN_SUPPLIED_BURIED_LENGTH" : "INSUFFICIENT_BURIED_LENGTH";
      }
    }

    /** @return selected coefficient */
    public double getFrictionCoefficient() {
      return frictionCoefficient;
    }

    /** @return constant axial friction in N/m */
    public double getFrictionNPerM() {
      return frictionNPerM;
    }

    /** @return required nonnegative anchor length, or null for an unbounded zero-friction case */
    public Double getVirtualAnchorLengthM() {
      return virtualAnchorLengthM;
    }

    /** @return signed semi-infinite end movement, or null when zero friction cannot balance the force */
    public Double getSemiInfiniteEndMovementM() {
      return semiInfiniteEndMovementM;
    }

    /** @return applicability of the semi-infinite response to the supplied length */
    public String getApplicability() {
      return applicability;
    }

    /** @return response without infinite/NaN JSON values */
    public Map<String, Object> toMap() {
      Map<String, Object> map = new LinkedHashMap<String, Object>();
      map.put("frictionCoefficient", frictionCoefficient);
      map.put("frictionNPerM", frictionNPerM);
      map.put("virtualAnchorLengthM", virtualAnchorLengthM);
      map.put("semiInfiniteEndMovementM", semiInfiniteEndMovementM);
      map.put("applicability", applicability);
      return map;
    }
  }

  /** Stress reference state and soil envelope for one named load case. */
  public static final class CaseResult implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final LoadCase loadCase;
    private final double hoopStressMPa;
    private final double longitudinalStressMPa;
    private final double vonMisesStressMPa;
    private final double trescaStressMPa;
    private final double anchorForceN;
    private final double normalLoadNPerM;
    private final FrictionResponse lowerFriction;
    private final FrictionResponse upperFriction;
    private final List<PipelineScreeningCheck> checks;

    /**
     * @param input complete section/project input
     * @param load named load case
     */
    private CaseResult(Input input, LoadCase load) {
      loadCase = load;
      PipeSection pipe = input.pipe;
      double area = pipe.getSteelAreaM2();
      hoopStressMPa = load.pressureMPa * pipe.outsideDiameterM / (2.0 * pipe.wallThicknessM);
      longitudinalStressMPa = pipe.poissonRatio * hoopStressMPa
          - pipe.youngsModulusMPa * pipe.thermalExpansionPerK * load.getTemperatureChangeK();
      vonMisesStressMPa = Math.sqrt(hoopStressMPa * hoopStressMPa + longitudinalStressMPa * longitudinalStressMPa
          - hoopStressMPa * longitudinalStressMPa);
      trescaStressMPa = Math.max(Math.abs(hoopStressMPa - longitudinalStressMPa),
          Math.max(Math.abs(hoopStressMPa), Math.abs(longitudinalStressMPa)));
      anchorForceN = (load.pressureMPa * pipe.getBoreAreaM2() - area * longitudinalStressMPa) * 1.0e6;
      normalLoadNPerM = input.soil.overburdenMultiplier * input.soil.unitWeightNPerM3 * input.soil.centrelineDepthM
          * pipe.outsideDiameterM
          + (area * pipe.steelDensityKgM3 + pipe.getBoreAreaM2() * load.contentsDensityKgM3) * GRAVITY;
      finite(anchorForceN, "anchor force");
      positive(normalLoadNPerM, "normal soil load");
      double frictionScale = normalLoadNPerM * input.soil.coatingFactor;
      double stiffness = pipe.youngsModulusMPa * 1.0e6 * area;
      lowerFriction = new FrictionResponse(input.soil.lowerFrictionCoefficient,
          input.soil.lowerFrictionCoefficient * frictionScale, anchorForceN, stiffness, input.availableBuriedLengthM);
      upperFriction = new FrictionResponse(input.soil.upperFrictionCoefficient,
          input.soil.upperFrictionCoefficient * frictionScale, anchorForceN, stiffness, input.availableBuriedLengthM);
      double strength = pipe.smysMPa * load.strengthTemperatureFactor;
      List<PipelineScreeningCheck> evaluated = new ArrayList<PipelineScreeningCheck>();
      evaluated.add(new PipelineScreeningCheck("absolute_longitudinal_stress", Math.abs(longitudinalStressMPa),
          input.limits.longitudinalFactor * strength, "MPa", input.limits.reference));
      evaluated.add(new PipelineScreeningCheck("combined_" + input.limits.combinedCriterion.name(),
          input.limits.combinedCriterion == CombinedCriterion.TRESCA ? trescaStressMPa : vonMisesStressMPa,
          input.limits.combinedFactor * strength, "MPa", input.limits.reference));
      checks = Collections.unmodifiableList(evaluated);
    }

    /** @return case inputs */
    public LoadCase getLoadCase() {
      return loadCase;
    }

    /** @return hoop stress in MPa */
    public double getHoopStressMPa() {
      return hoopStressMPa;
    }

    /** @return signed fully restrained longitudinal stress in MPa */
    public double getLongitudinalStressMPa() {
      return longitudinalStressMPa;
    }

    /** @return von Mises plane-stress intensity in MPa */
    public double getVonMisesStressMPa() {
      return vonMisesStressMPa;
    }

    /** @return Tresca intensity including the zero radial principal stress in MPa */
    public double getTrescaStressMPa() {
      return trescaStressMPa;
    }

    /** @return signed anchoring force at the transition in N */
    public double getAnchorForceN() {
      return anchorForceN;
    }

    /** @return normal load of the explicit soil model in N/m */
    public double getNormalLoadNPerM() {
      return normalLoadNPerM;
    }

    /** @return response at the lower friction coefficient */
    public FrictionResponse getLowerFriction() {
      return lowerFriction;
    }

    /** @return response at the upper friction coefficient */
    public FrictionResponse getUpperFriction() {
      return upperFriction;
    }

    /** @return immutable stress inequalities */
    public List<PipelineScreeningCheck> getChecks() {
      return checks;
    }

    /** @return independently checkable stress, force and movement results */
    public Map<String, Object> toMap() {
      Map<String, Object> map = new LinkedHashMap<String, Object>();
      map.put("loadCase", loadCase.toMap());
      map.put("hoopStressMPa", hoopStressMPa);
      map.put("temperatureChangeK", loadCase.getTemperatureChangeK());
      map.put("longitudinalStressMPa", longitudinalStressMPa);
      map.put("vonMisesStressMPa", vonMisesStressMPa);
      map.put("trescaStressMPa", trescaStressMPa);
      map.put("anchorForceN", anchorForceN);
      map.put("normalLoadNPerM", normalLoadNPerM);
      map.put("lowerFriction", lowerFriction.toMap());
      map.put("upperFriction", upperFriction.toMap());
      List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
      for (PipelineScreeningCheck check : checks) {
        rows.add(check.toMap());
      }
      map.put("checks", rows);
      return map;
    }
  }

  /** Complete screening evidence with explicit specialist handoffs. */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final Input input;
    private final List<CaseResult> cases;
    private final List<PipelineSpecialistReferral> referrals;

    /**
     * @param input complete input
     * @param cases evaluated cases
     * @param referrals triggered handoffs
     */
    private Result(Input input, List<CaseResult> cases, List<PipelineSpecialistReferral> referrals) {
      this.input = input;
      this.cases = Collections.unmodifiableList(new ArrayList<CaseResult>(cases));
      this.referrals = Collections.unmodifiableList(new ArrayList<PipelineSpecialistReferral>(referrals));
    }

    /** @return immutable case results */
    public List<CaseResult> getCases() {
      return cases;
    }

    /** @return immutable specialist referrals */
    public List<PipelineSpecialistReferral> getReferrals() {
      return referrals;
    }

    /** @return complete report without a code-conformity or finite-bend acceptance claim */
    public Map<String, Object> toMap() {
      Map<String, Object> map = new LinkedHashMap<String, Object>();
      map.put("input", input.toMap());
      List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
      for (CaseResult result : cases) {
        rows.add(result.toMap());
      }
      map.put("cases", rows);
      List<Map<String, Object>> handoffs = new ArrayList<Map<String, Object>>();
      for (PipelineSpecialistReferral referral : referrals) {
        handoffs.add(referral.toMap());
      }
      map.put("referrals", handoffs);
      map.put("status", "CALCULATED_REVIEW_REQUIRED");
      map.put("codeConformityStatus", "NOT_VERIFIED");
      map.put("engineeringApprovalRequired", true);
      map.put("scope", "Elastic straight-pipe reference stresses and constant-friction semi-infinite transition");
      map.put("excluded",
          Arrays.asList("Buried bend/station piping flexibility", "Soil-spring/geotechnical qualification",
              "Finite-length boundary-value solution", "Cyclic soil response and ratcheting",
              "Groundwater buoyancy model", "Code-table verification and engineering approval"));
      return map;
    }
  }

  /**
   * Evaluates every explicit load case without mutating a process model or input object.
   *
   * @param input complete validated project basis
   * @return all stress checks, both soil bounds and triggered referrals
   */
  public static Result analyze(Input input) {
    if (input == null) {
      throw new IllegalArgumentException("A complete input is required");
    }
    List<CaseResult> cases = new ArrayList<CaseResult>();
    List<PipelineSpecialistReferral> referrals = new ArrayList<PipelineSpecialistReferral>();
    for (LoadCase load : input.cases) {
      CaseResult result = new CaseResult(input, load);
      cases.add(result);
      String prefix = load.id + ":";
      if (Math.abs(result.anchorForceN) > input.anchorForceThresholdN) {
        referrals.add(new PipelineSpecialistReferral(prefix + "anchor_force", Math.abs(result.anchorForceN),
            input.anchorForceThresholdN, "Pipeline/station stress and civil",
            "Review transition flexibility and anchor/foundation demand with a soil-spring model"));
      }
      for (PipelineScreeningCheck check : result.checks) {
        if (!check.isPassing()) {
          referrals.add(new PipelineSpecialistReferral(prefix + check.getId(), check.getUtilization(), 1.0,
              "Pipeline stress", "The fully restrained reference exceeds the supplied stress limit"));
        }
      }
      addSoilReferrals(referrals, prefix + "lower:", result.lowerFriction, input);
      addSoilReferrals(referrals, prefix + "upper:", result.upperFriction, input);
    }
    return new Result(input, cases, referrals);
  }

  /**
   * @param referrals destination
   * @param prefix unique case/bound prefix
   * @param soil response
   * @param input limits
   */
  private static void addSoilReferrals(List<PipelineSpecialistReferral> referrals, String prefix, FrictionResponse soil,
      Input input) {
    if (soil.virtualAnchorLengthM == null) {
      referrals.add(new PipelineSpecialistReferral(prefix + "zero_friction", soil.frictionNPerM, 0.0,
          "Geotechnical and pipeline stress",
          "Nonzero transition force has no finite virtual anchor at zero friction"));
      return;
    }
    if (input.availableBuriedLengthM != null && soil.virtualAnchorLengthM > input.availableBuriedLengthM) {
      referrals.add(new PipelineSpecialistReferral(prefix + "buried_length", soil.virtualAnchorLengthM,
          input.availableBuriedLengthM, "Pipeline stress",
          "Available length cannot establish the assumed restrained plateau; solve the finite-length end conditions"));
    }
    if (Math.abs(soil.semiInfiniteEndMovementM) > input.endMovementThresholdM) {
      referrals.add(new PipelineSpecialistReferral(prefix + "end_movement", Math.abs(soil.semiInfiniteEndMovementM),
          input.endMovementThresholdM, "Pipeline/station stress",
          "Review the buried bend, station piping and nozzle loads using soil springs and piping flexibility"));
    }
  }

  /**
   * Reads a previously calculated pipe outlet without running, flashing or changing it.
   *
   * @param id case identifier
   * @param model existing calculated Beggs-and-Brill pipe model
   * @param externalPressureMPa external absolute pressure, subtracted from model absolute pressure
   * @param installationTemperatureC stress-free tie-in temperature in Celsius
   * @param strengthTemperatureFactor reviewed temperature strength factor
   * @param reference model snapshot and factor provenance
   * @return case using current outlet temperature, differential pressure and contents density
   */
  public static LoadCase fromPipeOutlet(String id, PipeBeggsAndBrills model, double externalPressureMPa,
      double installationTemperatureC, double strengthTemperatureFactor, String reference) {
    if (model == null || model.getOutletStream() == null) {
      throw new IllegalArgumentException("A pipe outlet is required");
    }
    nonnegative(externalPressureMPa, "externalPressureMPa");
    return new LoadCase(id, model.getOutletStream().getPressure("MPa") - externalPressureMPa,
        model.getOutletStream().getTemperature("C"), installationTemperatureC,
        model.getOutletStream().getFluid().getDensity("kg/m3"), strengthTemperatureFactor, reference);
  }

  /**
   * Converts a temperature profile to independent uniform-temperature sensitivity cases.
   *
   * @param prefix case-name prefix
   * @param temperatureK temperatures in kelvin from a pipe profile
   * @param pressureMPa explicit differential pressure used by the sensitivity cases
   * @param installationTemperatureC tie-in temperature in Celsius
   * @param densityKgM3 explicitly selected contents density
   * @param strengthTemperatureFactor reviewed strength factor covering these temperatures
   * @param reference profile and factor source
   * @return immutable case list; this is not an integration of spatially varying restraint
   */
  public static List<LoadCase> fromTemperatureProfile(String prefix, double[] temperatureK, double pressureMPa,
      double installationTemperatureC, double densityKgM3, double strengthTemperatureFactor, String reference) {
    PipelineScreeningCheck.requireText(prefix, "case prefix");
    if (temperatureK == null || temperatureK.length == 0 || temperatureK.length > MAX_CASES) {
      throw new IllegalArgumentException("Supply one through 64 profile temperatures");
    }
    List<LoadCase> cases = new ArrayList<LoadCase>();
    for (int i = 0; i < temperatureK.length; i++) {
      cases.add(new LoadCase(prefix + "_" + i, pressureMPa, temperatureK[i] - 273.15, installationTemperatureC,
          densityKgM3, strengthTemperatureFactor, reference));
    }
    return Collections.unmodifiableList(cases);
  }

  /**
   * Bounded scalar-return adapter for generic MCP runCapability.
   *
   * @param json complete input containing pipe, soil, limits, cases and referral thresholds
   * @return JSON text with reproducible inputs, stress checks and specialist referrals
   */
  public static String calculateJson(String json) {
    JsonObject root = PipelineJsonInput.readObject(json);
    fields(root, "pipe", "soil", "limits", "cases", "anchorForceThresholdN", "endMovementThresholdM",
        "availableBuriedLengthM");
    JsonObject pipe = root.getAsJsonObject("pipe");
    fields(pipe, "outsideDiameterM", "wallThicknessM", "smysMPa", "youngsModulusMPa", "poissonRatio",
        "thermalExpansionPerK", "steelDensityKgM3", "reference");
    PipeSection section = new PipeSection(number(pipe, "outsideDiameterM"), number(pipe, "wallThicknessM"),
        number(pipe, "smysMPa"), number(pipe, "youngsModulusMPa"), number(pipe, "poissonRatio"),
        number(pipe, "thermalExpansionPerK"), number(pipe, "steelDensityKgM3"), string(pipe, "reference"));
    JsonObject soil = root.getAsJsonObject("soil");
    fields(soil, "centrelineDepthM", "unitWeightNPerM3", "overburdenMultiplier", "lowerFrictionCoefficient",
        "upperFrictionCoefficient", "coatingFactor", "reference");
    Soil ground = new Soil(number(soil, "centrelineDepthM"), number(soil, "unitWeightNPerM3"),
        number(soil, "overburdenMultiplier"), number(soil, "lowerFrictionCoefficient"),
        number(soil, "upperFrictionCoefficient"), number(soil, "coatingFactor"), string(soil, "reference"));
    JsonObject limits = root.getAsJsonObject("limits");
    fields(limits, "code", "edition", "longitudinalFactor", "combinedFactor", "combinedCriterion", "reference");
    StressLimits criteria = new StressLimits(string(limits, "code"), string(limits, "edition"),
        number(limits, "longitudinalFactor"), number(limits, "combinedFactor"),
        CombinedCriterion.valueOf(string(limits, "combinedCriterion")), string(limits, "reference"));
    if (!root.has("cases") || !root.get("cases").isJsonArray() || root.getAsJsonArray("cases").size() > MAX_CASES) {
      throw new IllegalArgumentException("Supply a bounded cases array");
    }
    List<LoadCase> cases = new ArrayList<LoadCase>();
    for (JsonElement entry : root.getAsJsonArray("cases")) {
      JsonObject load = entry.getAsJsonObject();
      fields(load, "id", "pressureMPa", "operatingTemperatureC", "installationTemperatureC", "contentsDensityKgM3",
          "strengthTemperatureFactor", "reference");
      cases.add(new LoadCase(string(load, "id"), number(load, "pressureMPa"), number(load, "operatingTemperatureC"),
          number(load, "installationTemperatureC"), number(load, "contentsDensityKgM3"),
          number(load, "strengthTemperatureFactor"), string(load, "reference")));
    }
    Double length = root.has("availableBuriedLengthM") && !root.get("availableBuriedLengthM").isJsonNull()
        ? number(root, "availableBuriedLengthM")
        : null;
    Result result = analyze(new Input(section, ground, criteria, cases, number(root, "anchorForceThresholdN"),
        number(root, "endMovementThresholdM"), length));
    return new GsonBuilder().serializeNulls().create().toJson(result.toMap());
  }

  /**
   * @param object supplied object
   * @param names declared fields
   */
  private static void fields(JsonObject object, String... names) {
    if (object == null) {
      throw new IllegalArgumentException("A required JSON object is missing");
    }
    Set<String> allowed = new HashSet<String>(Arrays.asList(names));
    for (Map.Entry<String, JsonElement> field : object.entrySet()) {
      if (!allowed.contains(field.getKey())) {
        throw new IllegalArgumentException("Unknown field: " + field.getKey());
      }
    }
  }

  /**
   * @param object input object
   * @param name numeric key
   * @return finite JSON number
   */
  private static double number(JsonObject object, String name) {
    JsonElement value = object.get(name);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
      throw new IllegalArgumentException("Supply numeric " + name);
    }
    double number = value.getAsDouble();
    finite(number, name);
    return number;
  }

  /**
   * @param object input object
   * @param name text key
   * @return JSON string
   */
  private static String string(JsonObject object, String name) {
    JsonElement value = object.get(name);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
      throw new IllegalArgumentException("Supply text " + name);
    }
    return PipelineScreeningCheck.requireText(value.getAsString(), name);
  }

  /** @param value temperature in Celsius */
  private static void temperature(double value) {
    finite(value, "temperature");
    if (value <= -273.15) {
      throw new IllegalArgumentException("Temperature must be above absolute zero");
    }
  }

  /**
   * @param value finite scalar
   * @param name diagnostic name
   */
  private static void finite(double value, String name) {
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException(name + " must be finite");
    }
  }

  /**
   * @param value nonnegative scalar
   * @param name diagnostic name
   */
  private static void nonnegative(double value, String name) {
    finite(value, name);
    if (value < 0.0) {
      throw new IllegalArgumentException(name + " must be nonnegative");
    }
  }

  /**
   * @param value positive scalar
   * @param name diagnostic name
   */
  private static void positive(double value, String name) {
    finite(value, name);
    if (value <= 0.0) {
      throw new IllegalArgumentException(name + " must be positive");
    }
  }
}

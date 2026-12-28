package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable, explicit-factor input for the uncased API RP 1102 crossing equations.
 *
 * <p>
 * Chart factors and fatigue allowables are supplied with their sources. This class does not interpolate licensed
 * charts, select a critical axle arrangement, or qualify a crossing geometry. Stresses are in MPa; geometry is in
 * metres; force is in newtons; soil unit weight is in N/m3.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class OnshoreCrossingInput implements Serializable {
  private static final long serialVersionUID = 1000L;
  /** Exact equation basis implemented by the calculator. */
  public static final String EQUATION_BASIS = "API-RP-1102-7-2007-ERRATA5-2014";

  /** Supported uncased load arrangements. */
  public enum CrossingType {
    HIGHWAY, RAILWAY
  }

  private final CrossingType type;
  private final String equationBasis;
  private final double outsideDiameterM;
  private final double wallThicknessM;
  private final double coverDepthM;
  private final double boredDiameterM;
  private final double smysMPa;
  private final double youngsModulusMPa;
  private final double poissonRatio;
  private final double thermalExpansionPerK;
  private final double internalPressureMPa;
  private final double temperatureChangeK;
  private final double soilUnitWeightNPerM3;
  private final double liveLoadN;
  private final double contactAreaM2;
  private final String soilDescription;
  private final double soilReactionModulusMPa;
  private final double resilientModulusMPa;
  private final double earthStiffnessFactor;
  private final double earthBurialFactor;
  private final double earthExcavationFactor;
  private final double hoopStiffnessFactor;
  private final double hoopGeometryFactor;
  private final double longitudinalStiffnessFactor;
  private final double longitudinalGeometryFactor;
  private final double impactFactor;
  private final double pavementFactor;
  private final double axleFactor;
  private final double hoopTrackFactor;
  private final double longitudinalTrackFactor;
  private final double girthWeldReductionFactor;
  private final double designFactor;
  private final double jointFactor;
  private final double temperatureDeratingFactor;
  private final double girthFatigueLimitMPa;
  private final double longitudinalFatigueLimitMPa;
  private final Map<String, String> references;

  /**
   * Copies every supplied value; incomplete snapshots remain inspectable by readiness validation.
   *
   * @param b builder containing project data and factor sources
   */
  private OnshoreCrossingInput(Builder b) {
    type = b.type;
    equationBasis = b.equationBasis;
    outsideDiameterM = b.outsideDiameterM;
    wallThicknessM = b.wallThicknessM;
    coverDepthM = b.coverDepthM;
    boredDiameterM = b.boredDiameterM;
    smysMPa = b.smysMPa;
    youngsModulusMPa = b.youngsModulusMPa;
    poissonRatio = b.poissonRatio;
    thermalExpansionPerK = b.thermalExpansionPerK;
    internalPressureMPa = b.internalPressureMPa;
    temperatureChangeK = b.temperatureChangeK;
    soilUnitWeightNPerM3 = b.soilUnitWeightNPerM3;
    liveLoadN = b.liveLoadN;
    contactAreaM2 = b.contactAreaM2;
    soilDescription = b.soilDescription;
    soilReactionModulusMPa = b.soilReactionModulusMPa;
    resilientModulusMPa = b.resilientModulusMPa;
    earthStiffnessFactor = b.earthStiffnessFactor;
    earthBurialFactor = b.earthBurialFactor;
    earthExcavationFactor = b.earthExcavationFactor;
    hoopStiffnessFactor = b.hoopStiffnessFactor;
    hoopGeometryFactor = b.hoopGeometryFactor;
    longitudinalStiffnessFactor = b.longitudinalStiffnessFactor;
    longitudinalGeometryFactor = b.longitudinalGeometryFactor;
    impactFactor = b.impactFactor;
    pavementFactor = b.pavementFactor;
    axleFactor = b.axleFactor;
    hoopTrackFactor = b.hoopTrackFactor;
    longitudinalTrackFactor = b.longitudinalTrackFactor;
    girthWeldReductionFactor = b.girthWeldReductionFactor;
    designFactor = b.designFactor;
    jointFactor = b.jointFactor;
    temperatureDeratingFactor = b.temperatureDeratingFactor;
    girthFatigueLimitMPa = b.girthFatigueLimitMPa;
    longitudinalFatigueLimitMPa = b.longitudinalFatigueLimitMPa;
    references = Collections.unmodifiableMap(new LinkedHashMap<String, String>(b.references));
  }

  /**
   * @param type highway or railway load arrangement
   * @return an empty explicit-input builder
   */
  public static Builder builder(CrossingType type) {
    return new Builder(type);
  }

  /** @return load arrangement */
  public CrossingType getType() {
    return type;
  }

  /** @return exact implemented edition and errata identifier */
  public String getEquationBasis() {
    return equationBasis;
  }

  /** @return outside steel diameter in metres */
  public double getOutsideDiameterM() {
    return outsideDiameterM;
  }

  /** @return assessed wall thickness in metres */
  public double getWallThicknessM() {
    return wallThicknessM;
  }

  /** @return cover to the top of pipe in metres */
  public double getCoverDepthM() {
    return coverDepthM;
  }

  /** @return bored diameter in metres */
  public double getBoredDiameterM() {
    return boredDiameterM;
  }

  /** @return specified minimum yield strength in MPa */
  public double getSmysMPa() {
    return smysMPa;
  }

  /** @return steel Young's modulus in MPa */
  public double getYoungsModulusMPa() {
    return youngsModulusMPa;
  }

  /** @return steel Poisson's ratio */
  public double getPoissonRatio() {
    return poissonRatio;
  }

  /** @return thermal expansion coefficient per kelvin */
  public double getThermalExpansionPerK() {
    return thermalExpansionPerK;
  }

  /** @return internal gauge pressure in MPa */
  public double getInternalPressureMPa() {
    return internalPressureMPa;
  }

  /** @return operating minus installation temperature in kelvin */
  public double getTemperatureChangeK() {
    return temperatureChangeK;
  }

  /** @return soil total unit weight in N/m3 */
  public double getSoilUnitWeightNPerM3() {
    return soilUnitWeightNPerM3;
  }

  /** @return live load carried by the declared footprint in newtons */
  public double getLiveLoadN() {
    return liveLoadN;
  }

  /** @return load footprint area in square metres */
  public double getContactAreaM2() {
    return contactAreaM2;
  }

  /** @return earth stiffness factor KHe */
  public double getEarthStiffnessFactor() {
    return earthStiffnessFactor;
  }

  /** @return earth burial factor Be */
  public double getEarthBurialFactor() {
    return earthBurialFactor;
  }

  /** @return earth excavation factor Ee */
  public double getEarthExcavationFactor() {
    return earthExcavationFactor;
  }

  /** @return live-load hoop stiffness factor KH */
  public double getHoopStiffnessFactor() {
    return hoopStiffnessFactor;
  }

  /** @return live-load hoop geometry factor GH */
  public double getHoopGeometryFactor() {
    return hoopGeometryFactor;
  }

  /** @return live-load longitudinal stiffness factor KL */
  public double getLongitudinalStiffnessFactor() {
    return longitudinalStiffnessFactor;
  }

  /** @return live-load longitudinal geometry factor GL */
  public double getLongitudinalGeometryFactor() {
    return longitudinalGeometryFactor;
  }

  /** @return impact factor Fi */
  public double getImpactFactor() {
    return impactFactor;
  }

  /** @return highway pavement factor R, or NaN for a railway input */
  public double getPavementFactor() {
    return pavementFactor;
  }

  /** @return highway axle factor L, or NaN for a railway input */
  public double getAxleFactor() {
    return axleFactor;
  }

  /** @return railway hoop track factor NH, or NaN for a highway input */
  public double getHoopTrackFactor() {
    return hoopTrackFactor;
  }

  /** @return railway longitudinal track factor NL, or NaN for a highway input */
  public double getLongitudinalTrackFactor() {
    return longitudinalTrackFactor;
  }

  /** @return railway girth-weld position factor RF, or NaN for a highway input */
  public double getGirthWeldReductionFactor() {
    return girthWeldReductionFactor;
  }

  /** @return design factor F */
  public double getDesignFactor() {
    return designFactor;
  }

  /** @return longitudinal joint factor E */
  public double getJointFactor() {
    return jointFactor;
  }

  /** @return temperature derating factor T */
  public double getTemperatureDeratingFactor() {
    return temperatureDeratingFactor;
  }

  /** @return unfactored girth-weld endurance limit in MPa */
  public double getGirthFatigueLimitMPa() {
    return girthFatigueLimitMPa;
  }

  /** @return unfactored longitudinal-weld endurance limit in MPa */
  public double getLongitudinalFatigueLimitMPa() {
    return longitudinalFatigueLimitMPa;
  }

  /** @return immutable project and chart source references */
  public Map<String, String> getReferences() {
    return references;
  }

  /**
   * Checks finite physical bounds and every required source without inferring missing chart values.
   *
   * @return actionable input problems; an empty list permits calculation with engineering review
   */
  public List<String> validationErrors() {
    List<String> errors = new ArrayList<String>();
    if (type == null) {
      errors.add("crossingType is required");
    }
    if (!EQUATION_BASIS.equals(equationBasis)) {
      errors.add("equationBasis must be " + EQUATION_BASIS);
    }
    OnshoreRouteInputValidation.section(errors, outsideDiameterM, wallThicknessM);
    OnshoreRouteInputValidation.positive(errors, "coverDepthM", coverDepthM);
    OnshoreRouteInputValidation.positive(errors, "boredDiameterM", boredDiameterM);
    if (boredDiameterM < outsideDiameterM) {
      errors.add("boredDiameterM must be at least outsideDiameterM");
    }
    OnshoreRouteInputValidation.positive(errors, "smysMPa", smysMPa);
    OnshoreRouteInputValidation.positive(errors, "youngsModulusMPa", youngsModulusMPa);
    if (!Double.isFinite(poissonRatio) || poissonRatio < 0.0 || poissonRatio >= 0.5) {
      errors.add("poissonRatio must be in [0, 0.5)");
    }
    OnshoreRouteInputValidation.nonnegative(errors, "thermalExpansionPerK", thermalExpansionPerK);
    OnshoreRouteInputValidation.nonnegative(errors, "internalPressureMPa", internalPressureMPa);
    OnshoreRouteInputValidation.finite(errors, "temperatureChangeK", temperatureChangeK);
    OnshoreRouteInputValidation.positive(errors, "soilUnitWeightNPerM3", soilUnitWeightNPerM3);
    OnshoreRouteInputValidation.positive(errors, "liveLoadN", liveLoadN);
    OnshoreRouteInputValidation.positive(errors, "contactAreaM2", contactAreaM2);
    OnshoreRouteInputValidation.text(errors, "soilDescription", soilDescription);
    OnshoreRouteInputValidation.positive(errors, "soilReactionModulusMPa", soilReactionModulusMPa);
    OnshoreRouteInputValidation.positive(errors, "resilientModulusMPa", resilientModulusMPa);
    OnshoreRouteInputValidation.positive(errors, "KHe", earthStiffnessFactor);
    OnshoreRouteInputValidation.positive(errors, "Be", earthBurialFactor);
    OnshoreRouteInputValidation.positive(errors, "Ee", earthExcavationFactor);
    OnshoreRouteInputValidation.positive(errors, "KH", hoopStiffnessFactor);
    OnshoreRouteInputValidation.positive(errors, "GH", hoopGeometryFactor);
    OnshoreRouteInputValidation.positive(errors, "KL", longitudinalStiffnessFactor);
    OnshoreRouteInputValidation.positive(errors, "GL", longitudinalGeometryFactor);
    OnshoreRouteInputValidation.positive(errors, "impactFactor", impactFactor);
    if (type == CrossingType.HIGHWAY) {
      OnshoreRouteInputValidation.positive(errors, "pavementFactor", pavementFactor);
      OnshoreRouteInputValidation.positive(errors, "axleFactor", axleFactor);
      if (!Double.isNaN(hoopTrackFactor) || !Double.isNaN(longitudinalTrackFactor)
          || !Double.isNaN(girthWeldReductionFactor)) {
        errors.add("railway configuration factors must not be supplied for a highway crossing");
      }
    } else if (type == CrossingType.RAILWAY) {
      OnshoreRouteInputValidation.positive(errors, "hoopTrackFactor", hoopTrackFactor);
      OnshoreRouteInputValidation.positive(errors, "longitudinalTrackFactor", longitudinalTrackFactor);
      OnshoreRouteInputValidation.fraction(errors, "girthWeldReductionFactor", girthWeldReductionFactor);
      if (!Double.isNaN(pavementFactor) || !Double.isNaN(axleFactor)) {
        errors.add("highway configuration factors must not be supplied for a railway crossing");
      }
    }
    OnshoreRouteInputValidation.fraction(errors, "designFactor", designFactor);
    OnshoreRouteInputValidation.fraction(errors, "jointFactor", jointFactor);
    OnshoreRouteInputValidation.fraction(errors, "temperatureDeratingFactor", temperatureDeratingFactor);
    OnshoreRouteInputValidation.positive(errors, "girthFatigueLimitMPa", girthFatigueLimitMPa);
    OnshoreRouteInputValidation.positive(errors, "longitudinalFatigueLimitMPa", longitudinalFatigueLimitMPa);
    for (String key : new String[] {"geometry", "material", "loads", "soil", "earthFactors", "liveLoadFactors",
        "configurationFactors", "limits"}) {
      OnshoreRouteInputValidation.text(errors, key + "Reference", references.get(key));
    }
    return Collections.unmodifiableList(errors);
  }

  /** @return deterministic input snapshot including factors and their sources */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("crossingType", type == null ? null : type.name());
    map.put("equationBasis", equationBasis);
    map.put("outsideDiameterM", outsideDiameterM);
    map.put("wallThicknessM", wallThicknessM);
    map.put("coverDepthM", coverDepthM);
    map.put("boredDiameterM", boredDiameterM);
    map.put("smysMPa", smysMPa);
    map.put("youngsModulusMPa", youngsModulusMPa);
    map.put("poissonRatio", poissonRatio);
    map.put("thermalExpansionPerK", thermalExpansionPerK);
    map.put("internalPressureMPa", internalPressureMPa);
    map.put("temperatureChangeK", temperatureChangeK);
    map.put("soilUnitWeightNPerM3", soilUnitWeightNPerM3);
    map.put("liveLoadN", liveLoadN);
    map.put("contactAreaM2", contactAreaM2);
    map.put("soilDescription", soilDescription);
    map.put("soilReactionModulusMPa", soilReactionModulusMPa);
    map.put("resilientModulusMPa", resilientModulusMPa);
    map.put("KHe", earthStiffnessFactor);
    map.put("Be", earthBurialFactor);
    map.put("Ee", earthExcavationFactor);
    map.put("KH", hoopStiffnessFactor);
    map.put("GH", hoopGeometryFactor);
    map.put("KL", longitudinalStiffnessFactor);
    map.put("GL", longitudinalGeometryFactor);
    map.put("impactFactor", impactFactor);
    if (type == CrossingType.HIGHWAY) {
      map.put("pavementFactor", pavementFactor);
      map.put("axleFactor", axleFactor);
    } else if (type == CrossingType.RAILWAY) {
      map.put("hoopTrackFactor", hoopTrackFactor);
      map.put("longitudinalTrackFactor", longitudinalTrackFactor);
      map.put("girthWeldReductionFactor", girthWeldReductionFactor);
    }
    map.put("designFactor", designFactor);
    map.put("jointFactor", jointFactor);
    map.put("temperatureDeratingFactor", temperatureDeratingFactor);
    map.put("girthFatigueLimitMPa", girthFatigueLimitMPa);
    map.put("longitudinalFatigueLimitMPa", longitudinalFatigueLimitMPa);
    map.put("references", references);
    return OnshoreRouteInputValidation.finiteSnapshot(map);
  }

  /** Builder whose numerical defaults are missing values, including normally zero-valued inputs. */
  public static final class Builder {
    private final CrossingType type;
    private String equationBasis;
    private double outsideDiameterM = Double.NaN;
    private double wallThicknessM = Double.NaN;
    private double coverDepthM = Double.NaN;
    private double boredDiameterM = Double.NaN;
    private double smysMPa = Double.NaN;
    private double youngsModulusMPa = Double.NaN;
    private double poissonRatio = Double.NaN;
    private double thermalExpansionPerK = Double.NaN;
    private double internalPressureMPa = Double.NaN;
    private double temperatureChangeK = Double.NaN;
    private double soilUnitWeightNPerM3 = Double.NaN;
    private double liveLoadN = Double.NaN;
    private double contactAreaM2 = Double.NaN;
    private String soilDescription;
    private double soilReactionModulusMPa = Double.NaN;
    private double resilientModulusMPa = Double.NaN;
    private double earthStiffnessFactor = Double.NaN;
    private double earthBurialFactor = Double.NaN;
    private double earthExcavationFactor = Double.NaN;
    private double hoopStiffnessFactor = Double.NaN;
    private double hoopGeometryFactor = Double.NaN;
    private double longitudinalStiffnessFactor = Double.NaN;
    private double longitudinalGeometryFactor = Double.NaN;
    private double impactFactor = Double.NaN;
    private double pavementFactor = Double.NaN;
    private double axleFactor = Double.NaN;
    private double hoopTrackFactor = Double.NaN;
    private double longitudinalTrackFactor = Double.NaN;
    private double girthWeldReductionFactor = Double.NaN;
    private double designFactor = Double.NaN;
    private double jointFactor = Double.NaN;
    private double temperatureDeratingFactor = Double.NaN;
    private double girthFatigueLimitMPa = Double.NaN;
    private double longitudinalFatigueLimitMPa = Double.NaN;
    private final Map<String, String> references = new LinkedHashMap<String, String>();

    /** @param type supported uncased crossing load arrangement */
    private Builder(CrossingType type) {
      this.type = type;
    }

    /**
     * @param value exact supported edition identifier
     * @return this builder
     */
    public Builder equationBasis(String value) {
      equationBasis = value;
      return this;
    }

    /**
     * Supplies assessed steel geometry and installation depth.
     *
     * @param diameter outside steel diameter in metres
     * @param wall assessed wall in metres
     * @param cover cover to pipe top in metres
     * @param bore bored diameter in metres
     * @param reference project geometry and wall-basis source
     * @return this builder
     */
    public Builder geometry(double diameter, double wall, double cover, double bore, String reference) {
      outsideDiameterM = diameter;
      wallThicknessM = wall;
      coverDepthM = cover;
      boredDiameterM = bore;
      references.put("geometry", reference);
      return this;
    }

    /**
     * Supplies steel properties at the assessed temperature.
     *
     * @param smys specified minimum yield strength in MPa
     * @param modulus Young's modulus in MPa
     * @param poisson Poisson's ratio in [0, 0.5)
     * @param expansion expansion coefficient per kelvin
     * @param reference material-property source
     * @return this builder
     */
    public Builder material(double smys, double modulus, double poisson, double expansion, String reference) {
      smysMPa = smys;
      youngsModulusMPa = modulus;
      poissonRatio = poisson;
      thermalExpansionPerK = expansion;
      references.put("material", reference);
      return this;
    }

    /**
     * Supplies the pressure, temperature change and design footprint load without inferring axle selection.
     *
     * @param pressure internal gauge pressure in MPa
     * @param deltaTemperature operating minus installation temperature in kelvin
     * @param liveLoad newtons applied to the footprint
     * @param contactArea footprint area in square metres
     * @param reference load combination, axle and footprint source
     * @return this builder
     */
    public Builder loads(double pressure, double deltaTemperature, double liveLoad, double contactArea,
        String reference) {
      internalPressureMPa = pressure;
      temperatureChangeK = deltaTemperature;
      liveLoadN = liveLoad;
      contactAreaM2 = contactArea;
      references.put("loads", reference);
      return this;
    }

    /**
     * Records soil properties used by the caller to select chart factors.
     *
     * @param description soil description
     * @param unitWeight total soil unit weight in N/m3
     * @param reactionModulus modulus of soil reaction in MPa
     * @param resilientModulus resilient modulus in MPa
     * @param reference geotechnical source
     * @return this builder
     */
    public Builder soil(String description, double unitWeight, double reactionModulus, double resilientModulus,
        String reference) {
      soilDescription = description;
      soilUnitWeightNPerM3 = unitWeight;
      soilReactionModulusMPa = reactionModulus;
      resilientModulusMPa = resilientModulus;
      references.put("soil", reference);
      return this;
    }

    /**
     * Supplies the equation 1 chart factors.
     *
     * @param stiffness KHe
     * @param burial Be
     * @param excavation Ee
     * @param reference chart selection and interpolation record
     * @return this builder
     */
    public Builder earthFactors(double stiffness, double burial, double excavation, String reference) {
      earthStiffnessFactor = stiffness;
      earthBurialFactor = burial;
      earthExcavationFactor = excavation;
      references.put("earthFactors", reference);
      return this;
    }

    /**
     * Supplies the direction-dependent stiffness, geometry and impact factors.
     *
     * @param hoopStiffness KH
     * @param hoopGeometry GH
     * @param longitudinalStiffness KL
     * @param longitudinalGeometry GL
     * @param impact Fi
     * @param reference chart selection and interpolation record
     * @return this builder
     */
    public Builder liveLoadFactors(double hoopStiffness, double hoopGeometry, double longitudinalStiffness,
        double longitudinalGeometry, double impact, String reference) {
      hoopStiffnessFactor = hoopStiffness;
      hoopGeometryFactor = hoopGeometry;
      longitudinalStiffnessFactor = longitudinalStiffness;
      longitudinalGeometryFactor = longitudinalGeometry;
      impactFactor = impact;
      references.put("liveLoadFactors", reference);
      return this;
    }

    /**
     * Supplies highway-only pavement and axle factors.
     *
     * @param pavement R
     * @param axle L
     * @param reference selected pavement and governing axle configuration source
     * @return this builder
     */
    public Builder highwayFactors(double pavement, double axle, String reference) {
      pavementFactor = pavement;
      axleFactor = axle;
      references.put("configurationFactors", reference);
      return this;
    }

    /**
     * Supplies railway-only track and girth-weld location factors.
     *
     * @param hoopTrack NH
     * @param longitudinalTrack NL
     * @param girthReduction RF; explicitly one for a girth weld within 1.5 m of a track
     * @param reference track spacing, weld position and chart factor source
     * @return this builder
     */
    public Builder railwayFactors(double hoopTrack, double longitudinalTrack, double girthReduction, String reference) {
      hoopTrackFactor = hoopTrack;
      longitudinalTrackFactor = longitudinalTrack;
      girthWeldReductionFactor = girthReduction;
      references.put("configurationFactors", reference);
      return this;
    }

    /**
     * Supplies design factors and unfactored weld endurance limits.
     *
     * @param design F
     * @param joint E
     * @param temperature T
     * @param girthFatigue SFG in MPa
     * @param longitudinalFatigue SFL in MPa
     * @param reference governing code, steel grade, seam and fatigue-table source
     * @return this builder
     */
    public Builder limits(double design, double joint, double temperature, double girthFatigue,
        double longitudinalFatigue, String reference) {
      designFactor = design;
      jointFactor = joint;
      temperatureDeratingFactor = temperature;
      girthFatigueLimitMPa = girthFatigue;
      longitudinalFatigueLimitMPa = longitudinalFatigue;
      references.put("limits", reference);
      return this;
    }

    /** @return immutable snapshot whose readiness is evaluated by the calculator */
    public OnshoreCrossingInput build() {
      return new OnshoreCrossingInput(this);
    }
  }
}

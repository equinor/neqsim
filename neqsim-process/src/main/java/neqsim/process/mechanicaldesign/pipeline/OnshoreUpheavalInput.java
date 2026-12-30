package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Explicit input for a small-slope elastic half-sine overbend and soil-weight-prism screening model.
 *
 * <p>
 * The initially straight stress-free pipe is constrained to a half-sine profile between pinned ends. Effective axial
 * force is supplied, positive in compression; it is not inferred from pressure or temperature. Soil unit weight and
 * pipe weight must already reflect the local water table.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class OnshoreUpheavalInput implements Serializable {
  private static final long serialVersionUID = 1000L;
  /** Explicit intrinsic-curvature and boundary-condition model supported by this helper. */
  public static final String PROFILE_BASIS = "ELASTIC_HALF_SINE_FROM_STRAIGHT_PIPE";
  /** Maximum slope supported by this linearized beam screening model. */
  public static final double MAXIMUM_PROFILE_SLOPE = 0.1;

  private final String profileBasis;
  private final double outsideDiameterM;
  private final double wallThicknessM;
  private final double coverDepthM;
  private final double soilPrismWidthM;
  private final double youngsModulusPa;
  private final double effectiveCompressiveForceN;
  private final double imperfectionHeightM;
  private final double imperfectionSpanM;
  private final double effectiveSoilUnitWeightNPerM3;
  private final double effectivePipeWeightNPerM;
  private final double loadFactor;
  private final Map<String, String> references;

  /** @param b project inputs before readiness validation */
  private OnshoreUpheavalInput(Builder b) {
    profileBasis = b.profileBasis;
    outsideDiameterM = b.outsideDiameterM;
    wallThicknessM = b.wallThicknessM;
    coverDepthM = b.coverDepthM;
    soilPrismWidthM = b.soilPrismWidthM;
    youngsModulusPa = b.youngsModulusPa;
    effectiveCompressiveForceN = b.effectiveCompressiveForceN;
    imperfectionHeightM = b.imperfectionHeightM;
    imperfectionSpanM = b.imperfectionSpanM;
    effectiveSoilUnitWeightNPerM3 = b.effectiveSoilUnitWeightNPerM3;
    effectivePipeWeightNPerM = b.effectivePipeWeightNPerM;
    loadFactor = b.loadFactor;
    references = Collections.unmodifiableMap(new LinkedHashMap<String, String>(b.references));
  }

  /** @return empty explicit-input builder */
  public static Builder builder() {
    return new Builder();
  }

  /** @return declared initial-curvature and boundary-condition model */
  public String getProfileBasis() {
    return profileBasis;
  }

  /** @return outside steel diameter in metres */
  public double getOutsideDiameterM() {
    return outsideDiameterM;
  }

  /** @return assessed steel wall in metres */
  public double getWallThicknessM() {
    return wallThicknessM;
  }

  /** @return effective cover over the crest in metres */
  public double getCoverDepthM() {
    return coverDepthM;
  }

  /** @return reviewed soil-weight-prism width in metres */
  public double getSoilPrismWidthM() {
    return soilPrismWidthM;
  }

  /** @return steel Young's modulus in Pa */
  public double getYoungsModulusPa() {
    return youngsModulusPa;
  }

  /** @return effective axial force in N, positive in compression */
  public double getEffectiveCompressiveForceN() {
    return effectiveCompressiveForceN;
  }

  /** @return half-sine crest height in metres */
  public double getImperfectionHeightM() {
    return imperfectionHeightM;
  }

  /** @return complete half-sine span between zero-height ends in metres */
  public double getImperfectionSpanM() {
    return imperfectionSpanM;
  }

  /** @return effective soil unit weight appropriate to drainage and water table, in N/m3 */
  public double getEffectiveSoilUnitWeightNPerM3() {
    return effectiveSoilUnitWeightNPerM3;
  }

  /** @return net downward pipe weight including contents and buoyancy, in N/m */
  public double getEffectivePipeWeightNPerM() {
    return effectivePipeWeightNPerM;
  }

  /** @return factor applied to the calculated mechanical uplift demand */
  public double getLoadFactor() {
    return loadFactor;
  }

  /** @return immutable geometry, force, soil and model evidence */
  public Map<String, String> getReferences() {
    return references;
  }

  /** @return missing-input and explicit physical/model-bound findings */
  public List<String> validationErrors() {
    List<String> errors = new ArrayList<String>();
    if (!PROFILE_BASIS.equals(profileBasis)) {
      errors.add("profileBasis must be " + PROFILE_BASIS);
    }
    OnshoreRouteInputValidation.section(errors, outsideDiameterM, wallThicknessM);
    OnshoreRouteInputValidation.positive(errors, "coverDepthM", coverDepthM);
    OnshoreRouteInputValidation.positive(errors, "soilPrismWidthM", soilPrismWidthM);
    if (soilPrismWidthM < outsideDiameterM) {
      errors.add("soilPrismWidthM must be at least outsideDiameterM");
    }
    OnshoreRouteInputValidation.positive(errors, "youngsModulusPa", youngsModulusPa);
    OnshoreRouteInputValidation.nonnegative(errors, "effectiveCompressiveForceN", effectiveCompressiveForceN);
    OnshoreRouteInputValidation.nonnegative(errors, "imperfectionHeightM", imperfectionHeightM);
    OnshoreRouteInputValidation.positive(errors, "imperfectionSpanM", imperfectionSpanM);
    if (Double.isFinite(imperfectionHeightM) && Double.isFinite(imperfectionSpanM) && imperfectionSpanM > 0.0
        && Math.PI * imperfectionHeightM / imperfectionSpanM > MAXIMUM_PROFILE_SLOPE) {
      errors.add("maximum half-sine slope pi*height/span must not exceed " + MAXIMUM_PROFILE_SLOPE);
    }
    OnshoreRouteInputValidation.positive(errors, "effectiveSoilUnitWeightNPerM3", effectiveSoilUnitWeightNPerM3);
    OnshoreRouteInputValidation.finite(errors, "effectivePipeWeightNPerM", effectivePipeWeightNPerM);
    OnshoreRouteInputValidation.safetyFactor(errors, "loadFactor", loadFactor);
    for (String key : new String[] {"geometry", "elasticModel", "forceAndProfile", "resistance"}) {
      OnshoreRouteInputValidation.text(errors, key + "Reference", references.get(key));
    }
    return Collections.unmodifiableList(errors);
  }

  /** @return deterministic explicit-unit input snapshot */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("profileBasis", profileBasis);
    map.put("outsideDiameterM", outsideDiameterM);
    map.put("wallThicknessM", wallThicknessM);
    map.put("coverDepthM", coverDepthM);
    map.put("soilPrismWidthM", soilPrismWidthM);
    map.put("youngsModulusPa", youngsModulusPa);
    map.put("effectiveCompressiveForceN", effectiveCompressiveForceN);
    map.put("imperfectionHeightM", imperfectionHeightM);
    map.put("imperfectionSpanM", imperfectionSpanM);
    map.put("effectiveSoilUnitWeightNPerM3", effectiveSoilUnitWeightNPerM3);
    map.put("effectivePipeWeightNPerM", effectivePipeWeightNPerM);
    map.put("loadFactor", loadFactor);
    map.put("references", references);
    return OnshoreRouteInputValidation.finiteSnapshot(map);
  }

  /** Builder with no inferred model, force, water-table or soil parameters. */
  public static final class Builder {
    private String profileBasis;
    private double outsideDiameterM = Double.NaN;
    private double wallThicknessM = Double.NaN;
    private double coverDepthM = Double.NaN;
    private double soilPrismWidthM = Double.NaN;
    private double youngsModulusPa = Double.NaN;
    private double effectiveCompressiveForceN = Double.NaN;
    private double imperfectionHeightM = Double.NaN;
    private double imperfectionSpanM = Double.NaN;
    private double effectiveSoilUnitWeightNPerM3 = Double.NaN;
    private double effectivePipeWeightNPerM = Double.NaN;
    private double loadFactor = Double.NaN;
    private final Map<String, String> references = new LinkedHashMap<String, String>();

    /** Creates an empty builder. */
    private Builder() {
    }

    /**
     * Supplies the assessed pipe section and a reviewed soil-weight-prism width.
     *
     * @param diameter outside steel diameter in metres
     * @param wall assessed steel wall in metres
     * @param cover cover over the crest in metres
     * @param prismWidth effective soil-weight-prism width in metres
     * @param reference surveyed geometry and soil-prism basis
     * @return this builder
     */
    public Builder geometry(double diameter, double wall, double cover, double prismWidth, String reference) {
      outsideDiameterM = diameter;
      wallThicknessM = wall;
      coverDepthM = cover;
      soilPrismWidthM = prismWidth;
      references.put("geometry", reference);
      return this;
    }

    /**
     * Declares the supported initial-curvature model and elastic stiffness.
     *
     * @param basis exact supported profile identifier
     * @param modulus Young's modulus in Pa
     * @param reference elastic applicability and model selection record
     * @return this builder
     */
    public Builder elasticModel(String basis, double modulus, String reference) {
      profileBasis = basis;
      youngsModulusPa = modulus;
      references.put("elasticModel", reference);
      return this;
    }

    /**
     * Supplies the effective compressive force and measured half-sine imperfection.
     *
     * @param compression effective compressive force in N
     * @param height profile crest height in metres
     * @param span complete half-sine span in metres
     * @param reference effective-force derivation and survey source
     * @return this builder
     */
    public Builder forceAndProfile(double compression, double height, double span, String reference) {
      effectiveCompressiveForceN = compression;
      imperfectionHeightM = height;
      imperfectionSpanM = span;
      references.put("forceAndProfile", reference);
      return this;
    }

    /**
     * Supplies a weight-only cover model and explicitly signed pipe weight.
     *
     * @param soilUnitWeight effective soil unit weight in N/m3
     * @param netPipeWeight net downward pipe weight in N/m, negative for a buoyant pipe
     * @param factor mechanical uplift load factor, at least one
     * @param reference water-table, soil-prism and load-factor evidence
     * @return this builder
     */
    public Builder resistance(double soilUnitWeight, double netPipeWeight, double factor, String reference) {
      effectiveSoilUnitWeightNPerM3 = soilUnitWeight;
      effectivePipeWeightNPerM = netPipeWeight;
      loadFactor = factor;
      references.put("resistance", reference);
      return this;
    }

    /** @return immutable project snapshot */
    public OnshoreUpheavalInput build() {
      return new OnshoreUpheavalInput(this);
    }
  }
}

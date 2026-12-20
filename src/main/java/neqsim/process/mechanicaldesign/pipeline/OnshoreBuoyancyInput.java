package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable fully submerged pipe input for empty and water-filled buoyancy checks and restraint sizing.
 *
 * <p>
 * Densities are in kg/m3. Wall, coating and concrete thicknesses are radial thicknesses in metres. An absent
 * supplementary restraint is explicitly represented by zero mass or zero anchor capacity.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class OnshoreBuoyancyInput implements Serializable {
  private static final long serialVersionUID = 1000L;
  private final double outsideDiameterM;
  private final double wallThicknessM;
  private final double coatingThicknessM;
  private final double concreteThicknessM;
  private final double maximumConcreteThicknessM;
  private final double steelDensityKgM3;
  private final double coatingDensityKgM3;
  private final double concreteDensityKgM3;
  private final double externalWaterDensityKgM3;
  private final double fillWaterDensityKgM3;
  private final double requiredSafetyFactor;
  private final double setOnWeightMassKg;
  private final double setOnWeightDensityKgM3;
  private final double anchorDesignResistanceN;
  private final Map<String, String> references;

  /** @param b complete or incomplete project input builder */
  private OnshoreBuoyancyInput(Builder b) {
    outsideDiameterM = b.outsideDiameterM;
    wallThicknessM = b.wallThicknessM;
    coatingThicknessM = b.coatingThicknessM;
    concreteThicknessM = b.concreteThicknessM;
    maximumConcreteThicknessM = b.maximumConcreteThicknessM;
    steelDensityKgM3 = b.steelDensityKgM3;
    coatingDensityKgM3 = b.coatingDensityKgM3;
    concreteDensityKgM3 = b.concreteDensityKgM3;
    externalWaterDensityKgM3 = b.externalWaterDensityKgM3;
    fillWaterDensityKgM3 = b.fillWaterDensityKgM3;
    requiredSafetyFactor = b.requiredSafetyFactor;
    setOnWeightMassKg = b.setOnWeightMassKg;
    setOnWeightDensityKgM3 = b.setOnWeightDensityKgM3;
    anchorDesignResistanceN = b.anchorDesignResistanceN;
    references = Collections.unmodifiableMap(new LinkedHashMap<String, String>(b.references));
  }

  /** @return builder with every number initially missing */
  public static Builder builder() {
    return new Builder();
  }

  /** @return outside steel diameter in metres */
  public double getOutsideDiameterM() {
    return outsideDiameterM;
  }

  /** @return assessed steel wall in metres */
  public double getWallThicknessM() {
    return wallThicknessM;
  }

  /** @return non-concrete coating radial thickness in metres */
  public double getCoatingThicknessM() {
    return coatingThicknessM;
  }

  /** @return assessed concrete radial thickness in metres */
  public double getConcreteThicknessM() {
    return concreteThicknessM;
  }

  /** @return maximum permitted total concrete radial thickness in metres */
  public double getMaximumConcreteThicknessM() {
    return maximumConcreteThicknessM;
  }

  /** @return steel density in kg/m3 */
  public double getSteelDensityKgM3() {
    return steelDensityKgM3;
  }

  /** @return non-concrete coating density in kg/m3 */
  public double getCoatingDensityKgM3() {
    return coatingDensityKgM3;
  }

  /** @return proposed concrete density in kg/m3 */
  public double getConcreteDensityKgM3() {
    return concreteDensityKgM3;
  }

  /** @return surrounding water density in kg/m3 */
  public double getExternalWaterDensityKgM3() {
    return externalWaterDensityKgM3;
  }

  /** @return internal water density for the filled case in kg/m3 */
  public double getFillWaterDensityKgM3() {
    return fillWaterDensityKgM3;
  }

  /** @return required downward weight divided by buoyancy */
  public double getRequiredSafetyFactor() {
    return requiredSafetyFactor;
  }

  /** @return dry mass of one set-on weight in kg; zero disables that option */
  public double getSetOnWeightMassKg() {
    return setOnWeightMassKg;
  }

  /** @return set-on weight bulk density in kg/m3; zero when its mass is zero */
  public double getSetOnWeightDensityKgM3() {
    return setOnWeightDensityKgM3;
  }

  /** @return design uplift resistance of one anchor in N; zero disables that option */
  public double getAnchorDesignResistanceN() {
    return anchorDesignResistanceN;
  }

  /** @return immutable project references, including the anchor design-capacity basis */
  public Map<String, String> getReferences() {
    return references;
  }

  /** @return finite-domain and missing-source findings */
  public List<String> validationErrors() {
    List<String> errors = new ArrayList<String>();
    OnshoreRouteInputValidation.section(errors, outsideDiameterM, wallThicknessM);
    OnshoreRouteInputValidation.nonnegative(errors, "coatingThicknessM", coatingThicknessM);
    OnshoreRouteInputValidation.nonnegative(errors, "concreteThicknessM", concreteThicknessM);
    OnshoreRouteInputValidation.nonnegative(errors, "maximumConcreteThicknessM", maximumConcreteThicknessM);
    if (concreteThicknessM > maximumConcreteThicknessM) {
      errors.add("concreteThicknessM must not exceed maximumConcreteThicknessM");
    }
    OnshoreRouteInputValidation.positive(errors, "steelDensityKgM3", steelDensityKgM3);
    OnshoreRouteInputValidation.nonnegative(errors, "coatingDensityKgM3", coatingDensityKgM3);
    if (coatingThicknessM > 0.0 && coatingDensityKgM3 <= 0.0) {
      errors.add("coatingDensityKgM3 must be positive when coatingThicknessM is positive");
    }
    OnshoreRouteInputValidation.positive(errors, "concreteDensityKgM3", concreteDensityKgM3);
    OnshoreRouteInputValidation.positive(errors, "externalWaterDensityKgM3", externalWaterDensityKgM3);
    OnshoreRouteInputValidation.positive(errors, "fillWaterDensityKgM3", fillWaterDensityKgM3);
    OnshoreRouteInputValidation.safetyFactor(errors, "requiredSafetyFactor", requiredSafetyFactor);
    OnshoreRouteInputValidation.nonnegative(errors, "setOnWeightMassKg", setOnWeightMassKg);
    OnshoreRouteInputValidation.nonnegative(errors, "setOnWeightDensityKgM3", setOnWeightDensityKgM3);
    if (setOnWeightMassKg > 0.0 && setOnWeightDensityKgM3 <= 0.0) {
      errors.add("setOnWeightDensityKgM3 must be positive when a set-on weight is supplied");
    }
    if (setOnWeightMassKg == 0.0 && setOnWeightDensityKgM3 != 0.0) {
      errors.add("setOnWeightDensityKgM3 must be zero when no set-on weight is supplied");
    }
    OnshoreRouteInputValidation.nonnegative(errors, "anchorDesignResistanceN", anchorDesignResistanceN);
    for (String key : new String[] {"geometry", "materials", "water", "safetyFactor", "restraints"}) {
      OnshoreRouteInputValidation.text(errors, key + "Reference", references.get(key));
    }
    return Collections.unmodifiableList(errors);
  }

  /** @return deterministic explicit-unit input snapshot */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("outsideDiameterM", outsideDiameterM);
    map.put("wallThicknessM", wallThicknessM);
    map.put("coatingThicknessM", coatingThicknessM);
    map.put("concreteThicknessM", concreteThicknessM);
    map.put("maximumConcreteThicknessM", maximumConcreteThicknessM);
    map.put("steelDensityKgM3", steelDensityKgM3);
    map.put("coatingDensityKgM3", coatingDensityKgM3);
    map.put("concreteDensityKgM3", concreteDensityKgM3);
    map.put("externalWaterDensityKgM3", externalWaterDensityKgM3);
    map.put("fillWaterDensityKgM3", fillWaterDensityKgM3);
    map.put("requiredSafetyFactor", requiredSafetyFactor);
    map.put("setOnWeightMassKg", setOnWeightMassKg);
    map.put("setOnWeightDensityKgM3", setOnWeightDensityKgM3);
    map.put("anchorDesignResistanceN", anchorDesignResistanceN);
    map.put("references", references);
    return OnshoreRouteInputValidation.finiteSnapshot(map);
  }

  /** Builder for explicit geometry, materials, water, safety factor and restraint options. */
  public static final class Builder {
    private double outsideDiameterM = Double.NaN;
    private double wallThicknessM = Double.NaN;
    private double coatingThicknessM = Double.NaN;
    private double concreteThicknessM = Double.NaN;
    private double maximumConcreteThicknessM = Double.NaN;
    private double steelDensityKgM3 = Double.NaN;
    private double coatingDensityKgM3 = Double.NaN;
    private double concreteDensityKgM3 = Double.NaN;
    private double externalWaterDensityKgM3 = Double.NaN;
    private double fillWaterDensityKgM3 = Double.NaN;
    private double requiredSafetyFactor = Double.NaN;
    private double setOnWeightMassKg = Double.NaN;
    private double setOnWeightDensityKgM3 = Double.NaN;
    private double anchorDesignResistanceN = Double.NaN;
    private final Map<String, String> references = new LinkedHashMap<String, String>();

    /** Creates an empty builder. */
    private Builder() {
    }

    /**
     * Supplies steel, coating and concrete geometry.
     *
     * @param diameter outside steel diameter in metres
     * @param wall steel wall in metres
     * @param coating radial coating thickness in metres
     * @param concrete current radial concrete thickness in metres
     * @param maximumConcrete maximum permitted total concrete radial thickness in metres
     * @param reference geometry and fabrication limit source
     * @return this builder
     */
    public Builder geometry(double diameter, double wall, double coating, double concrete, double maximumConcrete,
        String reference) {
      outsideDiameterM = diameter;
      wallThicknessM = wall;
      coatingThicknessM = coating;
      concreteThicknessM = concrete;
      maximumConcreteThicknessM = maximumConcrete;
      references.put("geometry", reference);
      return this;
    }

    /**
     * Supplies dry bulk densities including any concrete porosity allowance.
     *
     * @param steel steel density in kg/m3
     * @param coating coating density in kg/m3, or zero for no coating
     * @param concrete proposed concrete density in kg/m3
     * @param reference density source
     * @return this builder
     */
    public Builder materials(double steel, double coating, double concrete, String reference) {
      steelDensityKgM3 = steel;
      coatingDensityKgM3 = coating;
      concreteDensityKgM3 = concrete;
      references.put("materials", reference);
      return this;
    }

    /**
     * Supplies external and internal water densities without assuming seawater.
     *
     * @param external surrounding water density in kg/m3
     * @param fill internal fill-water density in kg/m3
     * @param reference environmental and fill-water basis
     * @return this builder
     */
    public Builder water(double external, double fill, String reference) {
      externalWaterDensityKgM3 = external;
      fillWaterDensityKgM3 = fill;
      references.put("water", reference);
      return this;
    }

    /**
     * Declares the minimum downward-weight to displaced-water-weight ratio.
     *
     * @param factor safety factor of at least one
     * @param reference project stability criterion source
     * @return this builder
     */
    public Builder safetyFactor(double factor, String reference) {
      requiredSafetyFactor = factor;
      references.put("safetyFactor", reference);
      return this;
    }

    /**
     * Supplies optional discrete restraint alternatives, explicitly zero when not considered.
     *
     * @param weightMass dry mass of one set-on weight in kg
     * @param weightDensity bulk density in kg/m3, zero when the mass is zero
     * @param anchorResistance factored design uplift resistance of one anchor in N
     * @param reference mass, displaced volume and geotechnical anchor design-capacity source
     * @return this builder
     */
    public Builder restraints(double weightMass, double weightDensity, double anchorResistance, String reference) {
      setOnWeightMassKg = weightMass;
      setOnWeightDensityKgM3 = weightDensity;
      anchorDesignResistanceN = anchorResistance;
      references.put("restraints", reference);
      return this;
    }

    /** @return immutable project snapshot */
    public OnshoreBuoyancyInput build() {
      return new OnshoreBuoyancyInput(this);
    }
  }
}

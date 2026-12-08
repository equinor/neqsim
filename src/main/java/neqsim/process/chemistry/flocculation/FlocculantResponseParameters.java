package neqsim.process.chemistry.flocculation;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Product-specific parameters of the flocculant response model.
 *
 * <p>
 * Every value starts as NaN. Values come from a calibration against bottle tests of the actual product and water, or
 * are fixed by the user with a stated source. The bounds on each {@link Parameter} describe the physically meaningful
 * search range; they are not estimates of the value for any product.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class FlocculantResponseParameters implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /**
   * Parameters of the response model with their physical search ranges.
   */
  public enum Parameter {
    /**
     * Active dose per particle surface area at half surface coverage, where bridging is most effective, in mg/m2.
     */
    OPTIMUM_SURFACE_DOSE_MG_PER_M2(1.0e-3, 100.0, true),
    /**
     * Dimensionless factor on the Smoluchowski shear collision rate at optimum dose. It combines the collision
     * efficiency with the growth of the collision volume as flocs form.
     */
    AGGREGATION_RATE_FACTOR(1.0e-3, 1.0e3, true),
    /**
     * Collision efficiency without polymer relative to the efficiency at optimum dose, 0 to 1.
     */
    BASE_COLLISION_FRACTION(0.0, 1.0, false),
    /**
     * Floc break-up constant of the Argaman-Kaufman rate expression in seconds.
     */
    BREAKUP_CONSTANT_S(1.0e-10, 1.0e-2, true),
    /**
     * Floc diameter at the reference velocity gradient of 50 1/s in micrometre.
     */
    REFERENCE_FLOC_DIAMETER_UM(1.0, 1.0e4, true),
    /**
     * Exponent of the decrease of the floc diameter with the velocity gradient.
     */
    FLOC_SHEAR_EXPONENT(0.0, 2.0, false),
    /**
     * Mass fractal dimension of the flocs; 3 is a compact floc with the particle density.
     */
    FLOC_FRACTAL_DIMENSION(1.5, 3.0, false),
    /**
     * Empirical change of the natural logarithm of the optimum surface dose per pH unit.
     */
    PH_SENSITIVITY(-3.0, 3.0, false),
    /**
     * Empirical change of the natural logarithm of the optimum surface dose per unit of the natural logarithm of
     * salinity.
     */
    SALINITY_SENSITIVITY(-3.0, 3.0, false);

    /** Lower bound of the physical search range. */
    private final double lowerBound;

    /** Upper bound of the physical search range. */
    private final double upperBound;

    /** Whether the parameter is searched on a logarithmic scale. */
    private final boolean logScale;

    /**
     * Creates a parameter definition.
     *
     * @param lowerBound lower bound of the physical search range
     * @param upperBound upper bound of the physical search range
     * @param logScale true when the parameter is searched on a logarithmic scale
     */
    Parameter(double lowerBound, double upperBound, boolean logScale) {
      this.lowerBound = lowerBound;
      this.upperBound = upperBound;
      this.logScale = logScale;
    }

    /**
     * Returns the lower bound of the physical search range.
     *
     * @return lower bound
     */
    public double getLowerBound() {
      return lowerBound;
    }

    /**
     * Returns the upper bound of the physical search range.
     *
     * @return upper bound
     */
    public double getUpperBound() {
      return upperBound;
    }

    /**
     * Tells whether the parameter is searched on a logarithmic scale.
     *
     * @return true for a logarithmic search scale
     */
    public boolean isLogScale() {
      return logScale;
    }
  }

  /** Velocity gradient at which the reference floc diameter is defined, in 1/s. */
  public static final double REFERENCE_VELOCITY_GRADIENT_PER_S = 50.0;

  /** Parameter values in the order of {@link Parameter#values()}. */
  private final double[] values;

  /** Reference pH of the water chemistry correction. */
  private double referencePH = Double.NaN;

  /** Reference salinity of the water chemistry correction in mg/L. */
  private double referenceSalinityMgL = Double.NaN;

  /**
   * Creates a parameter set with every value unset.
   */
  public FlocculantResponseParameters() {
    values = new double[Parameter.values().length];
    for (int i = 0; i < values.length; i++) {
      values[i] = Double.NaN;
    }
  }

  /**
   * Creates a copy of a parameter set.
   *
   * @param other parameter set to copy
   */
  public FlocculantResponseParameters(FlocculantResponseParameters other) {
    values = other.values.clone();
    referencePH = other.referencePH;
    referenceSalinityMgL = other.referenceSalinityMgL;
  }

  /**
   * Sets one parameter value.
   *
   * @param parameter parameter to set
   * @param value parameter value, 0 is allowed for the break-up constant and the sensitivities
   * @return this parameter set
   * @throws IllegalArgumentException if the value is not finite or is negative for a parameter that cannot be negative
   */
  public FlocculantResponseParameters set(Parameter parameter, double value) {
    if (Double.isNaN(value) || Double.isInfinite(value)) {
      throw new IllegalArgumentException(parameter + " must be finite, got " + value);
    }
    boolean signed = parameter == Parameter.PH_SENSITIVITY || parameter == Parameter.SALINITY_SENSITIVITY;
    if (!signed && value < 0.0) {
      throw new IllegalArgumentException(parameter + " cannot be negative, got " + value);
    }
    values[parameter.ordinal()] = value;
    return this;
  }

  /**
   * Returns one parameter value.
   *
   * @param parameter parameter to read
   * @return parameter value, or NaN when not set
   */
  public double get(Parameter parameter) {
    return values[parameter.ordinal()];
  }

  /**
   * Sets the reference water chemistry of the empirical pH and salinity corrections.
   *
   * @param referencePH pH at which the optimum surface dose applies unchanged
   * @param referenceSalinityMgL salinity in mg/L at which the optimum surface dose applies unchanged
   * @return this parameter set
   */
  public FlocculantResponseParameters setReferenceWaterChemistry(double referencePH, double referenceSalinityMgL) {
    this.referencePH = referencePH;
    this.referenceSalinityMgL = referenceSalinityMgL;
    return this;
  }

  /**
   * Returns the reference pH.
   *
   * @return reference pH, or NaN when not set
   */
  public double getReferencePH() {
    return referencePH;
  }

  /**
   * Returns the reference salinity.
   *
   * @return reference salinity in mg/L, or NaN when not set
   */
  public double getReferenceSalinityMgL() {
    return referenceSalinityMgL;
  }

  /**
   * Lists the parameters and reference values that are not set.
   *
   * @return names of the missing values, empty when the set is complete
   */
  public List<String> getMissing() {
    List<String> missing = new ArrayList<String>();
    for (Parameter parameter : Parameter.values()) {
      if (Double.isNaN(values[parameter.ordinal()])) {
        missing.add(parameter.name());
      }
    }
    if (Double.isNaN(referencePH)) {
      missing.add("referencePH");
    }
    if (!(referenceSalinityMgL > 0.0)) {
      missing.add("referenceSalinityMgL");
    }
    return missing;
  }

  /**
   * Tells whether every parameter and reference value is set.
   *
   * @return true when the set can be evaluated
   */
  public boolean isComplete() {
    return getMissing().isEmpty();
  }

  /**
   * Exports the parameter values.
   *
   * @return ordered map from parameter name to value
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    for (Parameter parameter : Parameter.values()) {
      double value = values[parameter.ordinal()];
      map.put(parameter.name(), Double.isNaN(value) ? null : Double.valueOf(value));
    }
    map.put("referencePH", Double.isNaN(referencePH) ? null : Double.valueOf(referencePH));
    map.put("referenceSalinityMgL", Double.isNaN(referenceSalinityMgL) ? null : Double.valueOf(referenceSalinityMgL));
    map.put("referenceVelocityGradientPerS", Double.valueOf(REFERENCE_VELOCITY_GRADIENT_PER_S));
    return map;
  }
}

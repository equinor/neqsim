package neqsim.process.sandmanagement;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * Result of a DNV-RP-O501 erosion calculation for one piping component.
 *
 * <p>
 * Holds the relative thickness loss per ton of sand [mm/ton], the annual thickness loss for the specified sand rate
 * [mm/year], the characteristic particle impact velocity, the class of erosive service of the bulk flow and any
 * model-range warnings.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class ErosionResult implements Serializable {
  private static final long serialVersionUID = 1000L;

  private final String component;
  private final double relativeLossMmPerTon;
  private final double annualLossMmPerYear;
  private final double particleVelocity;
  private final double bulkVelocity;
  private final double sandRateKgPerS;
  private final Map<String, Double> details = new LinkedHashMap<String, Double>();
  private final List<String> warnings = new ArrayList<String>();

  /**
   * Creates a result.
   *
   * @param component component name such as "bend" or "blinded tee"
   * @param relativeLossMmPerTon relative surface thickness loss in mm per ton of sand
   * @param annualLossMmPerYear annual surface thickness loss in mm/year for the given sand rate
   * @param particleVelocity characteristic particle impact velocity in m/s
   * @param bulkVelocity mixture velocity in m/s
   * @param sandRateKgPerS sand mass rate in kg/s used for the annual loss
   */
  public ErosionResult(String component, double relativeLossMmPerTon, double annualLossMmPerYear,
      double particleVelocity, double bulkVelocity, double sandRateKgPerS) {
    this.component = component;
    this.relativeLossMmPerTon = relativeLossMmPerTon;
    this.annualLossMmPerYear = annualLossMmPerYear;
    this.particleVelocity = particleVelocity;
    this.bulkVelocity = bulkVelocity;
    this.sandRateKgPerS = sandRateKgPerS;
  }

  /**
   * Adds an intermediate model quantity (for example F(alpha), G, C1, C2, impact area).
   *
   * @param name quantity name
   * @param value quantity value
   */
  void addDetail(String name, double value) {
    details.put(name, value);
  }

  /**
   * Adds a warning about a model input outside the validated range.
   *
   * @param warning warning text
   */
  void addWarning(String warning) {
    warnings.add(warning);
  }

  /**
   * Gets the component name.
   *
   * @return the component name
   */
  public String getComponent() {
    return component;
  }

  /**
   * Gets the relative surface thickness loss.
   *
   * @return loss in mm per ton of sand
   */
  public double getRelativeLossMmPerTon() {
    return relativeLossMmPerTon;
  }

  /**
   * Gets the annual surface thickness loss at the specified sand rate.
   *
   * @return loss in mm/year
   */
  public double getAnnualLossMmPerYear() {
    return annualLossMmPerYear;
  }

  /**
   * Gets the characteristic particle impact velocity.
   *
   * @return velocity in m/s
   */
  public double getParticleVelocity() {
    return particleVelocity;
  }

  /**
   * Gets the bulk mixture velocity.
   *
   * @return velocity in m/s
   */
  public double getBulkVelocity() {
    return bulkVelocity;
  }

  /**
   * Gets the sand rate the annual loss refers to.
   *
   * @return sand rate in kg/s
   */
  public double getSandRateKgPerS() {
    return sandRateKgPerS;
  }

  /**
   * Gets the class of erosive service (DNV-RP-O501 Table 2-1) of the bulk velocity.
   *
   * @return class 1 to 6
   */
  public int getErosionClass() {
    return DnvO501ErosionModel.classOfErosiveService(bulkVelocity);
  }

  /**
   * Gets a named intermediate quantity.
   *
   * @param name quantity name
   * @return the value, or NaN when not available for this component
   */
  public double getDetail(String name) {
    Double v = details.get(name);
    return v == null ? Double.NaN : v.doubleValue();
  }

  /**
   * Gets the warnings about inputs outside the validated model range.
   *
   * @return unmodifiable list of warnings
   */
  public List<String> getWarnings() {
    return java.util.Collections.unmodifiableList(warnings);
  }

  /**
   * Calculates the sand mass that consumes a given erosion allowance.
   *
   * @param allowanceMm tolerable thickness loss in mm
   * @return sand mass in tons, or infinity when the component does not erode
   * @throws IllegalArgumentException if the allowance is negative or nonfinite
   * @throws IllegalStateException if the calculated relative loss is negative or nonfinite
   */
  public double sandToConsumeAllowanceTon(double allowanceMm) {
    validateAllowance(allowanceMm);
    validateLoss(relativeLossMmPerTon);
    return relativeLossMmPerTon > 0.0 ? allowanceMm / relativeLossMmPerTon : Double.POSITIVE_INFINITY;
  }

  /**
   * Calculates the time to consume a given erosion allowance at the specified sand rate.
   *
   * @param allowanceMm tolerable thickness loss in mm
   * @return time in years, or infinity when the annual loss is zero
   * @throws IllegalArgumentException if the allowance is negative or nonfinite
   * @throws IllegalStateException if the calculated annual loss is negative or nonfinite
   */
  public double yearsToConsumeAllowance(double allowanceMm) {
    validateAllowance(allowanceMm);
    validateLoss(annualLossMmPerYear);
    return annualLossMmPerYear > 0.0 ? allowanceMm / annualLossMmPerYear : Double.POSITIVE_INFINITY;
  }

  /**
   * Calculates the maximum tolerable sand production for a design life.
   *
   * @param allowanceMm tolerable thickness loss in mm
   * @param designLifeYears design life in years
   * @return maximum average sand rate in kg/day, or infinity when the component does not erode
   * @throws IllegalArgumentException if the allowance is invalid or the design life is not finite and positive
   * @throws IllegalStateException if the calculated relative loss is negative or nonfinite
   */
  public double maxTolerableSandRateKgPerDay(double allowanceMm, double designLifeYears) {
    validateAllowance(allowanceMm);
    if (!Double.isFinite(designLifeYears) || designLifeYears <= 0.0) {
      throw new IllegalArgumentException("Design life must be finite and positive");
    }
    validateLoss(relativeLossMmPerTon);
    if (relativeLossMmPerTon == 0.0) {
      return Double.POSITIVE_INFINITY;
    }
    double tons = allowanceMm / relativeLossMmPerTon;
    return tons * 1000.0 / (designLifeYears * 365.0);
  }

  /**
   * Validates the specified erosion allowance.
   *
   * @param allowanceMm erosion allowance in mm
   * @throws IllegalArgumentException if the allowance is negative or nonfinite
   */
  private static void validateAllowance(double allowanceMm) {
    if (!Double.isFinite(allowanceMm) || allowanceMm < 0.0) {
      throw new IllegalArgumentException("Erosion allowance must be finite and nonnegative");
    }
  }

  /**
   * Validates the loss before deriving an engineering limit.
   *
   * @param loss calculated thickness loss
   * @throws IllegalStateException if the calculated loss is negative or nonfinite
   */
  private static void validateLoss(double loss) {
    if (!Double.isFinite(loss) || loss < 0.0) {
      throw new IllegalStateException("Cannot derive an erosion limit from invalid thickness loss");
    }
  }

  /**
   * Converts the result to a map.
   *
   * @return map of result fields
   */
  public Map<String, Object> toMap() {
    Map<String, Object> m = new LinkedHashMap<String, Object>();
    m.put("component", component);
    m.put("relativeLoss_mm_per_ton", relativeLossMmPerTon);
    m.put("annualLoss_mm_per_year", annualLossMmPerYear);
    m.put("particleVelocity_m_per_s", particleVelocity);
    m.put("bulkVelocity_m_per_s", bulkVelocity);
    m.put("sandRate_kg_per_s", sandRateKgPerS);
    m.put("erosionClass", getErosionClass());
    m.put("details", new LinkedHashMap<String, Double>(details));
    m.put("warnings", new ArrayList<String>(warnings));
    return m;
  }

  /**
   * Converts the result to JSON.
   *
   * @return JSON string
   */
  public String toJson() {
    Gson gson = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();
    return gson.toJson(toMap());
  }
}

package neqsim.process.equipment.lng;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Methane number screening for methane-rich C1-C6 paraffinic LNG.
 *
 * <p>
 * Uses the atomic H/C regression and GB conversion in EP 3645831 B1, equations 1 and 3. The legacy selectors are
 * compatibility aliases. No EN 16726 or manufacturer certification is implied. Nitrogen and CO2 are excluded from the
 * hydrocarbon ratio. Hydrogen blends and unrecognised fuels are outside this model.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class MethaneNumberCalculator implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1023L;

  /** Logger object. */
  private static final Logger logger = LogManager.getLogger(MethaneNumberCalculator.class);

  /**
   * Calculation method enumeration.
   */
  public enum Method {
    /** @deprecated Compatibility alias for the H/C screen. */
    @Deprecated
    EN16726,
    /** @deprecated Compatibility alias for the H/C screen. */
    @Deprecated
    MWM,
    /** Simplified H/C correlation for screening. */
    SIMPLIFIED
  }

  /** Active calculation method. */
  private Method method = Method.SIMPLIFIED;

  /**
   * Default constructor.
   */
  public MethaneNumberCalculator() {
  }

  /**
   * Constructor with method selection.
   *
   * @param method calculation method
   */
  public MethaneNumberCalculator(Method method) {
    setMethod(method);
  }

  /**
   * Calculate methane number from gas mole fractions.
   *
   * @param composition map of component name to mole fraction (must sum to ~1.0)
   * @return methane number (0-100 scale)
   */
  public double calculate(Map<String, Double> composition) {
    double molecules = 0.0;
    double carbon = 0.0;
    boolean hasHeavierHydrocarbon = false;
    for (Map.Entry<String, Double> entry : composition.entrySet()) {
      double amount = entry.getValue();
      if (!Double.isFinite(amount) || amount < 0.0) {
        throw new IllegalArgumentException("Invalid mole fraction for " + entry.getKey());
      }
      if (amount == 0.0) {
        continue;
      }
      int atoms;
      switch (entry.getKey()) {
      case "nitrogen":
      case "CO2":
        continue;
      case "methane":
        atoms = 1;
        break;
      case "ethane":
        atoms = 2;
        break;
      case "propane":
        atoms = 3;
        break;
      case "i-butane":
      case "n-butane":
        atoms = 4;
        break;
      case "i-pentane":
      case "n-pentane":
        atoms = 5;
        break;
      case "n-hexane":
        atoms = 6;
        break;
      default:
        throw new IllegalArgumentException("Unsupported fuel component for LNG H/C screen: " + entry.getKey());
      }
      hasHeavierHydrocarbon |= atoms > 1;
      molecules += amount;
      carbon += atoms * amount;
    }
    if (carbon == 0.0) {
      throw new IllegalArgumentException("LNG screening requires hydrocarbons");
    }
    if (!hasHeavierHydrocarbon) {
      return 100.0;
    }
    // Paraffins CnH(2n+2). Apply the conversion to MON, never to mole percentages.
    double ratio = 2.0 + 2.0 * molecules / carbon;
    double mon = -406.14 + ratio * (508.04 + ratio * (-173.55 + 20.17 * ratio));
    return Math.max(0.0, Math.min(100.0, 1.445 * mon - 103.42));
  }

  /**
   * Return the same screening estimate under all legacy keys for compatibility.
   *
   * @param composition mole fractions keyed by component name
   * @return map with keys "EN16726", "MWM", "Simplified"
   * @deprecated Use {@link #calculate(Map)} for the single available screening method.
   */
  @Deprecated
  public Map<String, Double> calculateAll(Map<String, Double> composition) {
    Map<String, Double> results = new LinkedHashMap<String, Double>();
    double estimate = calculate(composition);
    results.put("EN16726", estimate);
    results.put("MWM", estimate);
    results.put("Simplified", estimate);
    return results;
  }

  /**
   * Compare the screening estimate against a threshold. Do not use for compliance.
   *
   * @param composition mole fractions
   * @param minMN minimum required methane number
   * @return true if MN meets specification
   */
  public boolean meetsSpecification(Map<String, Double> composition, double minMN) {
    double mn = calculate(composition);
    boolean meets = mn >= minMN;
    if (!meets) {
      logger.warn(String.format("MN = %.1f, below minimum specification of %.1f", mn, minMN));
    }
    return meets;
  }

  /**
   * Get the active calculation method.
   *
   * @return calculation method
   */
  public Method getMethod() {
    return method;
  }

  /**
   * Set the calculation method.
   *
   * @param method calculation method
   */
  public void setMethod(Method method) {
    if (method != Method.SIMPLIFIED) {
      logger.warn("{} is a legacy selector. Returning only an H/C methane number screening estimate.", method);
    }
    this.method = method;
  }
}

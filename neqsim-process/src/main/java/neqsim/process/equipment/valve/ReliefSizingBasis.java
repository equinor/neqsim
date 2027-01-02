package neqsim.process.equipment.valve;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import neqsim.process.equipment.separator.Separator;

/**
 * Relief cases that the orifice of a {@link SafetyValve} has to cover. This class holds the input only. The rates, the
 * relieving fluid and the orifice are calculated by
 * {@code neqsim.process.safety.overpressure.SafetyValveReliefSizing#calculate}.
 *
 * @author ESOL
 * @version 1.0
 */
public final class ReliefSizingBasis implements Serializable {
  /** Serialization version. */
  private static final long serialVersionUID = 1L;

  /** Highest allowable working pressure of the protected equipment in bara, or NaN for the set pressure. */
  private double maximumAllowableWorkingPressureBara = Double.NaN;
  /** Total back pressure at the valve outlet during relief in bara. */
  private double backPressureBara = 1.01325;
  /** Relief cases in the order they were added. */
  private final List<ReliefCase> cases = new ArrayList<ReliefCase>();

  /** Creates a basis without relief cases. */
  public ReliefSizingBasis() {
  }

  /**
   * Kind of relief case.
   *
   * @author ESOL
   * @version 1.0
   */
  public enum CaseType {
    /** Pool fire around a vessel with liquid. */
    FIRE("fire"),
    /** All outlets of the protected equipment are closed. */
    BLOCKED_OUTLET("blockedOutlet"),
    /** Shut-in liquid that is heated. */
    THERMAL_EXPANSION("thermalExpansion");

    /** Name in process JSON. */
    private final String label;

    /**
     * Creates a case type.
     *
     * @param label name in process JSON
     */
    CaseType(String label) {
      this.label = label;
    }

    /**
     * Gets the name in process JSON.
     *
     * @return name, for example "blockedOutlet"
     */
    public String getLabel() {
      return label;
    }

    /**
     * Finds a type from its JSON name.
     *
     * @param label name, upper or lower case
     * @return case type
     * @throws IllegalArgumentException for an unknown name
     */
    public static CaseType fromLabel(String label) {
      for (CaseType type : values()) {
        if (type.label.equalsIgnoreCase(label)) {
          return type;
        }
      }
      throw new IllegalArgumentException(
          "Unknown relief case type '" + label + "'. Use fire, blockedOutlet or thermalExpansion");
    }
  }

  /**
   * Input of one relief case. Values that are not set are taken from the flowsheet.
   *
   * @author ESOL
   * @version 1.0
   */
  public static final class ReliefCase implements Serializable {
    /** Serialization version. */
    private static final long serialVersionUID = 1L;

    /** Name in the results. */
    private final String name;
    /** Kind of case. */
    private final CaseType type;
    /** Given relief rate in kg/s, or NaN. */
    private double reliefRateKgPerS = Double.NaN;
    /** Given relieving temperature in K, or NaN. */
    private double relievingTemperatureK = Double.NaN;
    /** Given wetted area in m2, or NaN. */
    private double wettedAreaM2 = Double.NaN;
    /** Heat input to a shut-in liquid in W, or NaN. */
    private double heatInputW = Double.NaN;
    /** Whether both adequate drainage and prompt firefighting are credited. */
    private boolean drainageAndFirefighting;
    /** Protected vessel, or null. */
    private Separator vessel;

    /**
     * Creates a case.
     *
     * @param name name in the results
     * @param type kind of case
     */
    public ReliefCase(String name, CaseType type) {
      if (name == null || name.trim().isEmpty() || type == null) {
        throw new IllegalArgumentException("A relief case needs a name and a type");
      }
      this.name = name;
      this.type = type;
    }

    /**
     * Gets the name.
     *
     * @return name in the results
     */
    public String getName() {
      return name;
    }

    /**
     * Gets the kind of case.
     *
     * @return case type
     */
    public CaseType getType() {
      return type;
    }

    /**
     * Gets the given relief rate.
     *
     * @return rate in kg/s, or NaN when it is calculated
     */
    public double getReliefRateKgPerS() {
      return reliefRateKgPerS;
    }

    /**
     * Sets the inflow of a blocked outlet case.
     *
     * @param rate rate in kg/s, above zero
     * @return this case
     */
    public ReliefCase setReliefRateKgPerS(double rate) {
      reliefRateKgPerS = requirePositive("Relief rate", rate);
      return this;
    }

    /**
     * Gets the given relieving temperature.
     *
     * @return temperature in K, or NaN when it is calculated
     */
    public double getRelievingTemperatureK() {
      return relievingTemperatureK;
    }

    /**
     * Sets the temperature of the fluid at the relieving pressure.
     *
     * @param temperature temperature in K, above zero
     * @return this case
     */
    public ReliefCase setRelievingTemperatureK(double temperature) {
      relievingTemperatureK = requirePositive("Relieving temperature", temperature);
      return this;
    }

    /**
     * Gets the given wetted area.
     *
     * @return area in m2, or NaN when it comes from the vessel
     */
    public double getWettedAreaM2() {
      return wettedAreaM2;
    }

    /**
     * Sets the area with liquid behind it that the fire heats.
     *
     * @param area area in m2, above zero
     * @return this case
     */
    public ReliefCase setWettedAreaM2(double area) {
      wettedAreaM2 = requirePositive("Wetted area", area);
      return this;
    }

    /**
     * Gets the heat input to a shut-in liquid.
     *
     * @return heat input in W, or NaN when not set
     */
    public double getHeatInputW() {
      return heatInputW;
    }

    /**
     * Sets the heat input to a shut-in liquid.
     *
     * @param heatInput heat input in W, above zero
     * @return this case
     */
    public ReliefCase setHeatInputW(double heatInput) {
      heatInputW = requirePositive("Heat input", heatInput);
      return this;
    }

    /**
     * Tells if drainage and firefighting reduce the heat from the fire.
     *
     * @return true when both are credited
     */
    public boolean isDrainageAndFirefighting() {
      return drainageAndFirefighting;
    }

    /**
     * Credits adequate drainage together with prompt firefighting. API 521 then uses a lower heat input.
     *
     * @param credited true when both exist
     * @return this case
     */
    public ReliefCase setDrainageAndFirefighting(boolean credited) {
      drainageAndFirefighting = credited;
      return this;
    }

    /**
     * Gets the protected vessel.
     *
     * @return vessel, or null
     */
    public Separator getVessel() {
      return vessel;
    }

    /**
     * Sets the vessel that gives the boiling liquid, and the wetted area when none is set.
     *
     * @param protectedVessel vessel in the same flowsheet
     * @return this case
     */
    public ReliefCase setVessel(Separator protectedVessel) {
      vessel = protectedVessel;
      return this;
    }
  }

  /**
   * Gets the highest allowable working pressure of the protected equipment.
   *
   * @return pressure in bara, or NaN when the set pressure is used
   */
  public double getMaximumAllowableWorkingPressureBara() {
    return maximumAllowableWorkingPressureBara;
  }

  /**
   * Sets the highest allowable working pressure of the protected equipment.
   *
   * @param pressure pressure in bara, above zero
   * @return this basis
   */
  public ReliefSizingBasis setMaximumAllowableWorkingPressureBara(double pressure) {
    maximumAllowableWorkingPressureBara = requirePositive("Maximum allowable working pressure", pressure);
    return this;
  }

  /**
   * Gets the total back pressure during relief.
   *
   * @return pressure in bara
   */
  public double getBackPressureBara() {
    return backPressureBara;
  }

  /**
   * Sets the total back pressure at the valve outlet during relief.
   *
   * @param pressure pressure in bara, above zero
   * @return this basis
   */
  public ReliefSizingBasis setBackPressureBara(double pressure) {
    backPressureBara = requirePositive("Back pressure", pressure);
    return this;
  }

  /**
   * Adds a relief case.
   *
   * @param reliefCase case with a name that is not used before
   * @return this basis
   */
  public ReliefSizingBasis addCase(ReliefCase reliefCase) {
    for (ReliefCase existing : cases) {
      if (existing.getName().equals(reliefCase.getName())) {
        throw new IllegalArgumentException("Duplicate relief case name: " + reliefCase.getName());
      }
    }
    cases.add(reliefCase);
    return this;
  }

  /**
   * Gets the relief cases.
   *
   * @return unmodifiable list in the order they were added
   */
  public List<ReliefCase> getCases() {
    return Collections.unmodifiableList(cases);
  }

  /**
   * Checks an input value.
   *
   * @param label name of the value
   * @param value value to check
   * @return the same value
   * @throws IllegalArgumentException if the value is not finite and above zero
   */
  private static double requirePositive(String label, double value) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(label + " must be a number above zero");
    }
    return value;
  }
}

package neqsim.process.equipment.valve;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.GsonBuilder;

/**
 * Result of a {@link ChokeCollapseAnalyzer} analysis.
 *
 * <p>
 * Holds the diagnosed flow regime, collapse mode, and the numerical margins used to reach the verdict. The class is
 * serialisable so it can be embedded in {@code ProcessAutomation} snapshots and equipment reports.
 * </p>
 *
 * @author esol
 * @version 1.0
 */
public class ChokeCollapseResult implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Flow regime through the choke.
   */
  public enum FlowRegime {
    /** Critical (choked / sonic) flow — mass flow independent of downstream pressure. */
    CRITICAL,
    /** Subcritical flow — mass flow depends on downstream pressure. */
    SUBCRITICAL,
    /** Within the configured margin of the critical pressure ratio. */
    TRANSITION,
    /** Reverse flow (downstream pressure exceeds upstream pressure). */
    REVERSE
  }

  /**
   * Collapse-mode classification.
   */
  public enum CollapseMode {
    /** No collapse risk detected. */
    NONE,
    /** Operating point is within the configured margin of the critical pressure ratio. */
    NEAR_COLLAPSE,
    /** Choked flow has collapsed (regime now subcritical). */
    COLLAPSED,
    /** Liquid flashing across the trim (p2 below vapour pressure). */
    FLASHING,
    /** Cavitation index below threshold — incipient/active cavitation. */
    CAVITATION
  }

  /** Diagnosed flow regime. */
  private FlowRegime flowRegime = FlowRegime.SUBCRITICAL;
  /** Diagnosed collapse mode. */
  private CollapseMode collapseMode = CollapseMode.NONE;
  /** Downstream-to-upstream pressure ratio. */
  private double pressureRatio = Double.NaN;
  /** Critical pressure ratio. */
  private double criticalPressureRatio = Double.NaN;
  /** Signed difference between critical and actual pressure ratios. */
  private double marginToCollapse = Double.NaN;
  /** Heat capacity ratio used for gas analysis. */
  private double gamma = Double.NaN;
  /** Inlet pressure in bara. */
  private double inletPressureBara = Double.NaN;
  /** Outlet pressure in bara. */
  private double outletPressureBara = Double.NaN;
  /** Inlet temperature in K. */
  private double inletTemperatureK = Double.NaN;
  /** Mass flow in kg/s. */
  private double massFlowKgPerSec = Double.NaN;
  /** Estimated throat Mach number. */
  private double machNumber = Double.NaN;
  /** Liquid cavitation index. */
  private double cavitationIndex = Double.NaN;
  /** Whether flashing is indicated. */
  private boolean flashing = false;
  /** Label describing the inlet fluid phase. */
  private String fluidPhase = "unknown";
  /** Recommendations produced by the analysis. */
  private final List<String> recommendations = new ArrayList<>();

  /** Default constructor. */
  public ChokeCollapseResult() {
  }

  /**
   * Returns the diagnosed flow regime.
   *
   * @return diagnosed flow regime
   */
  public FlowRegime getFlowRegime() {
    return flowRegime;
  }

  /**
   * Sets the diagnosed flow regime.
   *
   * @param regime flow regime
   */
  public void setFlowRegime(FlowRegime regime) {
    this.flowRegime = regime;
  }

  /**
   * Returns the collapse mode.
   *
   * @return collapse mode
   */
  public CollapseMode getCollapseMode() {
    return collapseMode;
  }

  /**
   * Sets the collapse mode.
   *
   * @param mode collapse mode
   */
  public void setCollapseMode(CollapseMode mode) {
    this.collapseMode = mode;
  }

  /**
   * Returns the actual pressure ratio.
   *
   * @return actual pressure ratio p2/p1
   */
  public double getPressureRatio() {
    return pressureRatio;
  }

  /**
   * Sets the actual pressure ratio.
   *
   * @param r pressure ratio p2/p1
   */
  public void setPressureRatio(double r) {
    this.pressureRatio = r;
  }

  /**
   * Returns the critical pressure ratio.
   *
   * @return critical pressure ratio r_c
   */
  public double getCriticalPressureRatio() {
    return criticalPressureRatio;
  }

  /**
   * Sets the critical pressure ratio.
   *
   * @param rc critical pressure ratio
   */
  public void setCriticalPressureRatio(double rc) {
    this.criticalPressureRatio = rc;
  }

  /**
   * Returns the signed margin to collapse.
   *
   * @return signed margin (r_c - r); positive means choked, negative means subcritical
   */
  public double getMarginToCollapse() {
    return marginToCollapse;
  }

  /**
   * Sets the signed margin to collapse.
   *
   * @param m margin
   */
  public void setMarginToCollapse(double m) {
    this.marginToCollapse = m;
  }

  /**
   * Returns the heat capacity ratio used.
   *
   * @return heat capacity ratio used
   */
  public double getGamma() {
    return gamma;
  }

  /**
   * Sets the heat capacity ratio used.
   *
   * @param g heat capacity ratio
   */
  public void setGamma(double g) {
    this.gamma = g;
  }

  /**
   * Returns the inlet pressure.
   *
   * @return inlet pressure in bara
   */
  public double getInletPressureBara() {
    return inletPressureBara;
  }

  /**
   * Sets the inlet pressure.
   *
   * @param p inlet pressure in bara
   */
  public void setInletPressureBara(double p) {
    this.inletPressureBara = p;
  }

  /**
   * Returns the outlet pressure.
   *
   * @return outlet pressure in bara
   */
  public double getOutletPressureBara() {
    return outletPressureBara;
  }

  /**
   * Sets the outlet pressure.
   *
   * @param p outlet pressure in bara
   */
  public void setOutletPressureBara(double p) {
    this.outletPressureBara = p;
  }

  /**
   * Returns the inlet temperature.
   *
   * @return inlet temperature in K
   */
  public double getInletTemperatureK() {
    return inletTemperatureK;
  }

  /**
   * Sets the inlet temperature.
   *
   * @param t inlet temperature in K
   */
  public void setInletTemperatureK(double t) {
    this.inletTemperatureK = t;
  }

  /**
   * Returns the mass flow.
   *
   * @return mass flow in kg/s
   */
  public double getMassFlowKgPerSec() {
    return massFlowKgPerSec;
  }

  /**
   * Sets the mass flow.
   *
   * @param m mass flow in kg/s
   */
  public void setMassFlowKgPerSec(double m) {
    this.massFlowKgPerSec = m;
  }

  /**
   * Returns the estimated throat Mach number.
   *
   * @return throat Mach number estimate (1.0 at choke)
   */
  public double getMachNumber() {
    return machNumber;
  }

  /**
   * Sets the estimated throat Mach number.
   *
   * @param m Mach number
   */
  public void setMachNumber(double m) {
    this.machNumber = m;
  }

  /**
   * Returns the cavitation index.
   *
   * @return cavitation index sigma = (p2 - pv) / (p1 - p2); NaN for gas service
   */
  public double getCavitationIndex() {
    return cavitationIndex;
  }

  /**
   * Sets the cavitation index.
   *
   * @param s cavitation index
   */
  public void setCavitationIndex(double s) {
    this.cavitationIndex = s;
  }

  /**
   * Reports whether liquid is flashing.
   *
   * @return true if liquid is flashing across the trim
   */
  public boolean isFlashing() {
    return flashing;
  }

  /**
   * Sets the flashing flag.
   *
   * @param f flashing flag
   */
  public void setFlashing(boolean f) {
    this.flashing = f;
  }

  /**
   * Returns the fluid phase label.
   *
   * @return fluid phase label ("gas", "liquid", "two-phase", "unknown")
   */
  public String getFluidPhase() {
    return fluidPhase;
  }

  /**
   * Sets the fluid phase label.
   *
   * @param phase fluid phase label
   */
  public void setFluidPhase(String phase) {
    this.fluidPhase = phase;
  }

  /**
   * Returns the recommendations.
   *
   * @return mutable list of remediation recommendations
   */
  public List<String> getRecommendations() {
    return recommendations;
  }

  /**
   * Convert the result to a JSON document.
   *
   * @return pretty-printed JSON string
   */
  public String toJson() {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("flowRegime", flowRegime.name());
    map.put("collapseMode", collapseMode.name());
    map.put("fluidPhase", fluidPhase);
    map.put("inletPressureBara", inletPressureBara);
    map.put("outletPressureBara", outletPressureBara);
    map.put("inletTemperatureK", inletTemperatureK);
    map.put("pressureRatio", pressureRatio);
    map.put("criticalPressureRatio", criticalPressureRatio);
    map.put("marginToCollapse", marginToCollapse);
    map.put("gamma", gamma);
    map.put("massFlowKgPerSec", massFlowKgPerSec);
    map.put("machNumber", machNumber);
    map.put("cavitationIndex", cavitationIndex);
    map.put("flashing", flashing);
    map.put("recommendations", recommendations);
    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(map);
  }
}

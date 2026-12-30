package neqsim.process.processmodel;

import java.io.Serializable;
import com.google.gson.JsonObject;

/**
 * Mass lost or created by one unit operation at the end of a run, recorded in {@link RunStatus}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class UnitMassImbalance implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  private final String unitName;
  private final double inletFlow;
  private final double outletFlow;
  private final boolean bypassed;
  private final String areaName;

  /**
   * Creates an imbalance record.
   *
   * @param unitName the unit operation name
   * @param inletFlow the total inlet mass flow in kg/hr
   * @param outletFlow the total outlet mass flow in kg/hr
   * @param bypassed true if the unit was inactive at the end of the run
   * @param areaName the owning process area name, or null for a single-area process
   */
  UnitMassImbalance(String unitName, double inletFlow, double outletFlow, boolean bypassed, String areaName) {
    this.unitName = unitName;
    this.inletFlow = inletFlow;
    this.outletFlow = outletFlow;
    this.bypassed = bypassed;
    this.areaName = areaName;
  }

  /**
   * Creates a copy that names the owning process area.
   *
   * @param area the process area name
   * @return the copy
   */
  UnitMassImbalance withArea(String area) {
    return new UnitMassImbalance(unitName, inletFlow, outletFlow, bypassed, area);
  }

  /**
   * Gets the unit operation name.
   *
   * @return the unit operation name
   */
  public String getUnitName() {
    return unitName;
  }

  /**
   * Gets the total inlet mass flow.
   *
   * @return the inlet flow in kg/hr
   */
  public double getInletFlow() {
    return inletFlow;
  }

  /**
   * Gets the total outlet mass flow.
   *
   * @return the outlet flow in kg/hr
   */
  public double getOutletFlow() {
    return outletFlow;
  }

  /**
   * Gets the error relative to the inlet flow.
   *
   * @return 100 (outlet - inlet) / inlet, negative when mass is lost
   */
  public double getPercentError() {
    return 100.0 * (outletFlow - inletFlow) / inletFlow;
  }

  /**
   * Returns whether the unit was bypassed on low flow while its inlet carried flow.
   *
   * @return true if the unit was inactive at the end of the run
   */
  public boolean isBypassed() {
    return bypassed;
  }

  /**
   * Gets the owning process area.
   *
   * @return the area name, or null for a single-area process
   */
  public String getAreaName() {
    return areaName;
  }

  /**
   * Serializes this record.
   *
   * @return a JSON object with flows in kg/hr
   */
  JsonObject toJsonObject() {
    JsonObject json = new JsonObject();
    json.addProperty("unitName", unitName);
    if (areaName != null) {
      json.addProperty("areaName", areaName);
    }
    json.addProperty("inletFlow_kg_hr", inletFlow);
    json.addProperty("outletFlow_kg_hr", outletFlow);
    json.addProperty("percentError", getPercentError());
    json.addProperty("bypassed", bypassed);
    return json;
  }
}

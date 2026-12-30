/*
 * ValveInterface.java
 *
 * Created on 22. august 2001, 17:20
 */

package neqsim.process.equipment.valve;

import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * ValveInterface interface.
 *
 * @author esol
 * @version $Id: $Id
 */
public interface ValveInterface extends ProcessEquipmentInterface, TwoPortInterface {
  /** Preserves the 3.30.0 serialization descriptor for this interface's class token. */
  long serialVersionUID = -3964978349961133881L;

  /**
   * isIsoThermal.
   *
   * @return a boolean
   */
  public boolean isIsoThermal();

  /**
   * setIsoThermal.
   *
   * @param isoThermal a boolean
   */
  public void setIsoThermal(boolean isoThermal);

  /**
   * getPercentValveOpening.
   *
   * @return a double
   */
  public double getPercentValveOpening();

  /**
   * setPercentValveOpening.
   *
   * @param percentValveOpening a double
   */
  public void setPercentValveOpening(double percentValveOpening);

  /**
   * Returns the requested (target) valve opening before dynamic travel limitations are applied.
   *
   * @return requested valve opening in percent
   */
  public double getTargetPercentValveOpening();

  /**
   * Sets the requested (target) valve opening in percent. The actual valve opening may lag the request depending on the
   * selected travel model.
   *
   * @param percentValveOpening target valve opening in percent
   */
  public void setTargetPercentValveOpening(double percentValveOpening);

  /**
   * getCv.
   *
   * @return a double
   */
  public double getCv();

  /**
   * Gas sizing coefficient with the legacy constant Cg = Cv x 1360.
   *
   * <p>
   * The factor 1360 is the constant of the ISA-75.01 US-unit gas equation, not a valve-specific C1, so this value is
   * not comparable with a vendor (Fisher/Masoneilan) Cg. Use {@link #getCg(double)} with the vendor C1 (typically 20 to
   * 39) for that.
   * </p>
   *
   * @return Cv x 1360
   */
  public double getCg();

  /**
   * Vendor gas sizing coefficient Cg = Cv x C1.
   *
   * @param c1 valve recovery coefficient C1 = Cg/Cv from the vendor, or from
   * {@link neqsim.process.mechanicaldesign.valve.ControlValveSizing#c1FromXt(double)}
   * @return Cg, dimensionless
   * @throws IllegalArgumentException if c1 is not positive
   */
  default double getCg(double c1) {
    if (c1 <= 0.0) {
      throw new IllegalArgumentException("c1 must be positive");
    }
    return getCv() * c1;
  }

  /**
   * getCv.
   *
   * @param unit can be SI or US SI is unit litre/minute US is gallons per minute
   * @return a double
   */
  public double getCv(String unit);

  /**
   * setCv.
   *
   * @param Cv a double
   */
  public void setCv(double Cv);

  /**
   * setCv.
   *
   * @param Cv a double
   * @param unit can be SI or US SI is unit litre/minute US is gallons per minute
   */
  public void setCv(double Cv, String unit);

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem();

  /**
   * Sets the Kv (metric flow coefficient) of the valve.
   *
   * @param Kv the metric flow coefficient
   */
  public void setKv(double Kv);

  /**
   * Gets the Kv (metric flow coefficient) of the valve.
   *
   * @return the metric flow coefficient
   */
  public double getKv();

  /**
   * Sets the total travel time (seconds) corresponding to a movement from fully closed to fully open.
   *
   * @param travelTimeSec full travel time in seconds
   */
  public void setTravelTime(double travelTimeSec);

  /**
   * Returns the configured full travel time (seconds) for the valve.
   *
   * @return full travel time in seconds
   */
  public double getTravelTime();

  /**
   * Sets the travel time for opening actions (seconds). When not specified, the symmetric travel time is used.
   *
   * @param travelTimeSec opening travel time in seconds
   */
  public void setOpeningTravelTime(double travelTimeSec);

  /**
   * Returns the configured opening travel time (seconds).
   *
   * @return opening travel time in seconds
   */
  public double getOpeningTravelTime();

  /**
   * Sets the travel time for closing actions (seconds). When not specified, the symmetric travel time is used.
   *
   * @param travelTimeSec closing travel time in seconds
   */
  public void setClosingTravelTime(double travelTimeSec);

  /**
   * Returns the configured closing travel time (seconds).
   *
   * @return closing travel time in seconds
   */
  public double getClosingTravelTime();

  /**
   * Sets the time constant (seconds) for first-order travel dynamics.
   *
   * @param timeConstantSec time constant in seconds
   */
  public void setTravelTimeConstant(double timeConstantSec);

  /**
   * Returns the configured time constant (seconds) for first-order travel dynamics.
   *
   * @return time constant in seconds
   */
  public double getTravelTimeConstant();

  /**
   * Sets the valve travel model used to translate requested opening to actual position.
   *
   * @param travelModel travel model implementation
   */
  public void setTravelModel(ValveTravelModel travelModel);

  /**
   * Returns the current valve travel model.
   *
   * @return travel model
   */
  public ValveTravelModel getTravelModel();
}

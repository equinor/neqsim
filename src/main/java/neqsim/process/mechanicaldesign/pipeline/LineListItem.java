package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One line (process stream connection) in a {@link LineList}.
 *
 * <p>
 * Holds the operating conditions, line sizing screening result at the recommended nominal pipe size, the design
 * conditions and the acceptability verdict with its warnings. Values that could not be determined are {@code NaN}.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public class LineListItem implements Serializable {
  private static final long serialVersionUID = 1000L;

  /** Line number (tag) built from the configured pattern. */
  String lineNumber = "";
  /** Name of the process stream the line carries. */
  String streamName = "";
  /** Area (process system) name. */
  String area = "";
  /** Equipment the line comes from, or a battery-limit marker. */
  String fromEquipment = "";
  /** Equipment the line goes to, or a battery-limit marker. */
  String toEquipment = "";
  /** Service: gas, liquid or multiphase. */
  String service = "";
  /** Short service code used in the line number (G, L, MP). */
  String serviceCode = "";
  /** Operating pressure in bara. */
  double operatingPressureBara = Double.NaN;
  /** Operating temperature in C. */
  double operatingTemperatureC = Double.NaN;
  /** Mass flow in kg/h. */
  double massFlowKgPerHr = Double.NaN;
  /** Actual volumetric flow (all phases) in m3/h. */
  double actualVolumeFlowM3PerHr = Double.NaN;
  /** Mixture (homogeneous) density in kg/m3. */
  double mixtureDensityKgPerM3 = Double.NaN;
  /** Nominal pipe size in inch; NaN when not sized. */
  double nominalPipeSizeInch = Double.NaN;
  /** Pipe schedule used for the size. */
  String schedule = "";
  /** Inside diameter in mm at the selected size. */
  double insideDiameterMm = Double.NaN;
  /** Mixture velocity in m/s at the selected size. */
  double velocityMPerS = Double.NaN;
  /** Frictional pressure gradient in Pa/m at the selected size. */
  double pressureGradientPaPerM = Double.NaN;
  /** Ratio of velocity to the erosional velocity C/sqrt(rho). */
  double erosionalVelocityRatio = Double.NaN;
  /** Design pressure in barg. */
  double designPressureBarg = Double.NaN;
  /** Design temperature in C. */
  double designTemperatureC = Double.NaN;
  /** Whether the line meets all screening limits at the selected size. */
  boolean acceptable = false;
  /** Warnings for this line. */
  final List<String> warnings = new ArrayList<String>();

  /**
   * Gets the line number.
   *
   * @return line number tag
   */
  public String getLineNumber() {
    return lineNumber;
  }

  /**
   * Gets the name of the stream carried by the line.
   *
   * @return stream name
   */
  public String getStreamName() {
    return streamName;
  }

  /**
   * Gets the area (process system) name.
   *
   * @return area name
   */
  public String getArea() {
    return area;
  }

  /**
   * Gets the upstream equipment name.
   *
   * @return from-equipment name, or {@code "Battery limit"}
   */
  public String getFromEquipment() {
    return fromEquipment;
  }

  /**
   * Gets the downstream equipment name.
   *
   * @return to-equipment name, or {@code "Battery limit"}
   */
  public String getToEquipment() {
    return toEquipment;
  }

  /**
   * Gets the service (phase) of the line.
   *
   * @return {@code "gas"}, {@code "liquid"} or {@code "multiphase"}
   */
  public String getService() {
    return service;
  }

  /**
   * Gets the service code used in the line number.
   *
   * @return service code (G, L or MP)
   */
  public String getServiceCode() {
    return serviceCode;
  }

  /**
   * Gets the operating pressure.
   *
   * @return operating pressure in bara
   */
  public double getOperatingPressureBara() {
    return operatingPressureBara;
  }

  /**
   * Gets the operating temperature.
   *
   * @return operating temperature in C
   */
  public double getOperatingTemperatureC() {
    return operatingTemperatureC;
  }

  /**
   * Gets the mass flow.
   *
   * @return mass flow in kg/h
   */
  public double getMassFlowKgPerHr() {
    return massFlowKgPerHr;
  }

  /**
   * Gets the actual volumetric flow of all phases.
   *
   * @return actual volumetric flow in m3/h
   */
  public double getActualVolumeFlowM3PerHr() {
    return actualVolumeFlowM3PerHr;
  }

  /**
   * Gets the homogeneous mixture density.
   *
   * @return density in kg/m3
   */
  public double getMixtureDensityKgPerM3() {
    return mixtureDensityKgPerM3;
  }

  /**
   * Gets the selected nominal pipe size.
   *
   * @return nominal pipe size in inch, or NaN when the line could not be sized
   */
  public double getNominalPipeSizeInch() {
    return nominalPipeSizeInch;
  }

  /**
   * Gets the pipe schedule.
   *
   * @return schedule designation
   */
  public String getSchedule() {
    return schedule;
  }

  /**
   * Gets the inside diameter at the selected size.
   *
   * @return inside diameter in mm
   */
  public double getInsideDiameterMm() {
    return insideDiameterMm;
  }

  /**
   * Gets the mixture velocity at the selected size.
   *
   * @return velocity in m/s
   */
  public double getVelocityMPerS() {
    return velocityMPerS;
  }

  /**
   * Gets the frictional pressure gradient at the selected size.
   *
   * @return pressure gradient in Pa/m
   */
  public double getPressureGradientPaPerM() {
    return pressureGradientPaPerM;
  }

  /**
   * Gets the frictional pressure gradient at the selected size.
   *
   * @return pressure gradient in bar/km
   */
  public double getPressureGradientBarPerKm() {
    return pressureGradientPaPerM * 1.0e-2;
  }

  /**
   * Gets the ratio of the velocity to the erosional velocity {@code C/sqrt(rho)}.
   *
   * @return erosional velocity ratio (dimensionless)
   */
  public double getErosionalVelocityRatio() {
    return erosionalVelocityRatio;
  }

  /**
   * Gets the design pressure.
   *
   * @return design pressure in barg
   */
  public double getDesignPressureBarg() {
    return designPressureBarg;
  }

  /**
   * Gets the design pressure in absolute units.
   *
   * @return design pressure in bara
   */
  public double getDesignPressureBara() {
    return designPressureBarg + LineList.ATM_BAR;
  }

  /**
   * Gets the design temperature.
   *
   * @return maximum design temperature in C
   */
  public double getDesignTemperatureC() {
    return designTemperatureC;
  }

  /**
   * Whether the line meets all screening limits at the selected size.
   *
   * @return true when acceptable
   */
  public boolean isAcceptable() {
    return acceptable;
  }

  /**
   * Gets the warnings for this line.
   *
   * @return unmodifiable list of warnings
   */
  public List<String> getWarnings() {
    return Collections.unmodifiableList(warnings);
  }

  /**
   * Returns the item as an ordered map for JSON export, with null for unavailable numerical values.
   *
   * @return ordered map of field names to values
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("lineNumber", lineNumber);
    map.put("streamName", streamName);
    map.put("area", area);
    map.put("fromEquipment", fromEquipment);
    map.put("toEquipment", toEquipment);
    map.put("service", service);
    map.put("operatingPressureBara", operatingPressureBara);
    map.put("operatingTemperatureC", operatingTemperatureC);
    map.put("massFlowKgPerHr", massFlowKgPerHr);
    map.put("actualVolumeFlowM3PerHr", actualVolumeFlowM3PerHr);
    map.put("mixtureDensityKgPerM3", mixtureDensityKgPerM3);
    map.put("nominalPipeSizeInch", nominalPipeSizeInch);
    map.put("schedule", schedule);
    map.put("insideDiameterMm", insideDiameterMm);
    map.put("velocityMPerS", velocityMPerS);
    map.put("pressureGradientPaPerM", pressureGradientPaPerM);
    map.put("pressureGradientBarPerKm", getPressureGradientBarPerKm());
    map.put("erosionalVelocityRatio", erosionalVelocityRatio);
    map.put("designPressureBarg", designPressureBarg);
    map.put("designTemperatureC", designTemperatureC);
    map.put("acceptable", acceptable);
    map.put("warnings", new ArrayList<String>(warnings));
    for (Map.Entry<String, Object> entry : map.entrySet()) {
      Object value = entry.getValue();
      if (value instanceof Double && !Double.isFinite((Double) value)) {
        entry.setValue(null);
      }
    }
    return map;
  }
}

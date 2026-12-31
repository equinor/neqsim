package neqsim.process.mechanicaldesign.compressor;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Preliminary size of a screw or reciprocating compressor for one operating point.
 *
 * <p>
 * The size is a screening result for layout, weight and cost studies. It is not a vendor selection. When no machine in
 * the frame table fits, {@link #getIssues()} says why and the dimensions are NaN.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public abstract class PositiveDisplacementSizing implements Serializable {
  private static final long serialVersionUID = 1L;

  /** Operating point that was sized. */
  final CompressorDuty duty;
  /** Reasons why no machine fits. */
  final List<String> issues = new ArrayList<>();
  /** Assumptions the user must know about. */
  final List<String> notes = new ArrayList<>();
  /** Selected frame. */
  String frame = "";
  /** Shaft speed in rpm. */
  double speed = Double.NaN;
  /** Number of motor poles for direct drive at 50 Hz. */
  int motorPoles;
  /** Number of compression stages. */
  int stages;
  /** Weight of the bare machine in kg. */
  double machineWeight = Double.NaN;
  /** Length of the bare machine in m. */
  double machineLength = Double.NaN;
  /** Width of the bare machine in m. */
  double machineWidth = Double.NaN;
  /** Height of the bare machine in m. */
  double machineHeight = Double.NaN;

  /**
   * Create a sizing for an operating point.
   *
   * @param duty operating point
   */
  PositiveDisplacementSizing(CompressorDuty duty) {
    this.duty = duty;
    if (!duty.isValid()) {
      issues.add("Sizing requires positive inlet flow and shaft power, and a rise in pressure and temperature.");
    }
  }

  /**
   * Get the compressor type.
   *
   * @return screw or reciprocating
   */
  public abstract CompressorType getType();

  /**
   * Add the quantities that only this compressor type has.
   *
   * @param values map to fill
   */
  abstract void addDetails(Map<String, Object> values);

  /**
   * Check whether a machine was found.
   *
   * @return true when there are no issues
   */
  public boolean isFeasible() {
    return issues.isEmpty();
  }

  /**
   * Get the reasons why no machine fits.
   *
   * @return unmodifiable list, empty for a feasible size
   */
  public List<String> getIssues() {
    return Collections.unmodifiableList(issues);
  }

  /**
   * Get the assumptions that affect the use of the result.
   *
   * @return unmodifiable list
   */
  public List<String> getNotes() {
    return Collections.unmodifiableList(notes);
  }

  /**
   * Get the selected frame.
   *
   * @return description of the frame, or an empty string
   */
  public String getFrame() {
    return frame;
  }

  /**
   * Get the shaft speed.
   *
   * @return speed in rpm, or NaN
   */
  public double getSpeed() {
    return speed;
  }

  /**
   * Get the number of compression stages.
   *
   * @return number of stages, or zero when no machine fits
   */
  public int getStages() {
    return stages;
  }

  /**
   * Get the weight of the bare machine, without motor and skid.
   *
   * @return weight in kg, or NaN
   */
  public double getMachineWeight() {
    return machineWeight;
  }

  /**
   * Get all results for the JSON report. Unavailable numbers are left out.
   *
   * @return results by name, with the unit in the name
   */
  public Map<String, Object> toMap() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("type", getType().getLabel());
    values.put("feasible", isFeasible());
    if (isFeasible()) {
      values.put("frame", frame);
      values.put("speed_rpm", speed);
      values.put("motorPoles", motorPoles);
      values.put("stages", stages);
      values.put("machineWeight_kg", machineWeight);
      values.put("machineLength_m", machineLength);
      values.put("machineWidth_m", machineWidth);
      values.put("machineHeight_m", machineHeight);
      addDetails(values);
    }
    values.put("issues", getIssues());
    values.put("notes", getNotes());
    return values;
  }
}

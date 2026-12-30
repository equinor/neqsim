package neqsim.process.mechanicaldesign.compressor;

import java.util.Locale;
import java.util.Map;

/**
 * Preliminary size of a single-stage, oil-injected twin-screw compressor with a direct-driven motor.
 *
 * <p>
 * The rotors sweep the volume {@code V = Cd D^3 (L/D)} per turn of the male rotor. The method takes the smallest rotor
 * diameter D, and then the lowest motor speed, where a rotor length in the standard range gives the required swept
 * volume. When the shortest rotor is already large enough, the slide valve takes up the difference.
 * </p>
 *
 * <p>
 * Data basis, all published for oil-injected machines:
 * </p>
 * <ul>
 * <li>Rotor diameters 163 to 510 mm, pressure ratio up to 20 and 115 &deg;C: Howden oil-injected screw compressor
 * brochure.</li>
 * <li>Cd, weight and outside dimensions: fitted to the four rotor lengths of the Howden WRV 204 data sheet (815 to 1340
 * m3/h at 3000 rpm, 760 to 925 kg). They are scaled to the other diameters by geometric similarity, which is an
 * assumption.</li>
 * <li>Tip speed limit and 24 bar gauge: WRVT 510 leaflet (2000 rpm, 53 m/s) and the WRV 204 data sheet.</li>
 * </ul>
 *
 * @author ESOL
 * @version 1.0
 */
public final class ScrewCompressorSizing extends PositiveDisplacementSizing {
  private static final long serialVersionUID = 1L;

  /** Standard male rotor diameters in m. */
  private static final double[] ROTOR_DIAMETERS = {0.163, 0.204, 0.255, 0.321, 0.510};
  /** Four- and two-pole motor speeds at 50 Hz in rpm. */
  private static final int[] MOTOR_SPEEDS = {1500, 3000};
  /** Swept volume per turn divided by D^3 (L/D). */
  private static final double DISPLACEMENT_COEFFICIENT = 0.48;
  /** Shortest standard rotor, L/D. */
  private static final double MIN_LENGTH_RATIO = 1.10;
  /** Longest standard rotor, L/D. */
  private static final double MAX_LENGTH_RATIO = 1.93;
  /** Highest tip speed of the male rotor in m/s. */
  private static final double MAX_TIP_SPEED = 54.0;
  /** Assumed ratio of actual inlet flow to swept volume. */
  private static final double VOLUMETRIC_EFFICIENCY = 0.85;
  /** Lowest part load accepted at the design point, as a fraction of full capacity. */
  private static final double MIN_CAPACITY_USE = 0.50;
  /** Highest single-stage pressure ratio. */
  private static final double MAX_PRESSURE_RATIO = 20.0;
  /** Highest discharge pressure in bara. */
  private static final double MAX_DISCHARGE_PRESSURE = 25.0;
  /** Discharge temperature that the injected oil normally holds, in K. */
  private static final double OIL_COOLED_DISCHARGE = 373.15;
  /** Rotor diameter of the machine that weight and dimensions are fitted to, in m. */
  private static final double REFERENCE_DIAMETER = 0.204;

  private double rotorDiameter = Double.NaN;
  private double lengthRatio = Double.NaN;
  private double sweptVolumeFlow = Double.NaN;

  /**
   * Size a screw compressor.
   *
   * @param duty solved operating point
   */
  ScrewCompressorSizing(CompressorDuty duty) {
    super(duty);
    if (!issues.isEmpty()) {
      return;
    }
    if (duty.getPressureRatio() > MAX_PRESSURE_RATIO) {
      issues.add(String.format(Locale.ROOT, "Pressure ratio %.1f is above %.0f for one screw stage.",
          duty.getPressureRatio(), MAX_PRESSURE_RATIO));
    }
    if (duty.dischargePressure > MAX_DISCHARGE_PRESSURE) {
      issues.add(String.format(Locale.ROOT,
          "Discharge pressure %.1f bara is above %.0f bara for a standard screw " + "compressor.",
          duty.dischargePressure, MAX_DISCHARGE_PRESSURE));
    }
    if (issues.isEmpty()) {
      selectRotor();
    }
  }

  /** Select the smallest rotor that gives the swept volume, or record why none does. */
  private void selectRotor() {
    double requiredSweptFlow = duty.inletFlow / VOLUMETRIC_EFFICIENCY;
    for (double diameter : ROTOR_DIAMETERS) {
      for (int rpm : MOTOR_SPEEDS) {
        double tipSpeed = Math.PI * diameter * rpm / 60.0;
        double sweptFlowPerLengthRatio = DISPLACEMENT_COEFFICIENT * Math.pow(diameter, 3) * rpm / 60.0;
        double requiredLengthRatio = requiredSweptFlow / sweptFlowPerLengthRatio;
        if (tipSpeed > MAX_TIP_SPEED || requiredLengthRatio > MAX_LENGTH_RATIO) {
          continue;
        }
        // Sizes come in rising order, so a machine that is too large here is followed only by larger ones.
        if (requiredLengthRatio < MIN_CAPACITY_USE * MIN_LENGTH_RATIO) {
          issues.add(String.format(Locale.ROOT,
              "Inlet flow %.4f m3/s is too small for the smallest suitable screw " + "compressor.", duty.inletFlow));
          return;
        }
        setMachine(diameter, rpm, Math.max(MIN_LENGTH_RATIO, requiredLengthRatio));
        return;
      }
    }
    issues.add(String.format(Locale.ROOT, "Inlet flow %.2f m3/s is above the capacity of one screw compressor.",
        duty.inletFlow));
  }

  /**
   * Store the selected machine and scale weight and dimensions from the 204 mm reference.
   *
   * @param diameter male rotor diameter in m
   * @param rpm shaft speed in rpm
   * @param ratio rotor length divided by diameter
   */
  private void setMachine(double diameter, int rpm, double ratio) {
    rotorDiameter = diameter;
    lengthRatio = ratio;
    speed = rpm;
    motorPoles = 6000 / rpm;
    stages = 1;
    sweptVolumeFlow = DISPLACEMENT_COEFFICIENT * Math.pow(diameter, 3) * ratio * rpm / 60.0;
    frame = String.format(Locale.ROOT, "%.0f mm rotor, L/D %.2f", diameter * 1000.0, ratio);
    double scale = diameter / REFERENCE_DIAMETER;
    // 760 kg at L/D 1.10 and 925 kg at L/D 1.93; only the rotor barrel grows with the rotor length.
    machineWeight = (541.0 + 199.0 * ratio) * Math.pow(scale, 3);
    // 1201 mm at L/D 1.10 and 1370 mm at L/D 1.93: a fixed part and the rotor length.
    machineLength = (0.977 + REFERENCE_DIAMETER * ratio) * scale;
    machineWidth = 0.640 * scale;
    machineHeight = 0.625 * scale;
    addNotes();
  }

  /** Add the assumptions that the process model does not contain. */
  private void addNotes() {
    notes.add("Oil-injected screw: oil separator and oil cooler are needed. Check that the gas tolerates oil.");
    if (duty.dischargeTemperature > OIL_COOLED_DISCHARGE) {
      notes.add(String.format(Locale.ROOT,
          "The injected oil normally holds the discharge at or below %.0f C. The "
              + "process model gives %.0f C, because it has no oil cooling.",
          OIL_COOLED_DISCHARGE - 273.15, duty.dischargeTemperature - 273.15));
    }
  }

  /** {@inheritDoc} */
  @Override
  public CompressorType getType() {
    return CompressorType.SCREW;
  }

  /**
   * Get the male rotor diameter.
   *
   * @return diameter in m, or NaN
   */
  public double getRotorDiameter() {
    return rotorDiameter;
  }

  /**
   * Get the rotor length divided by the diameter.
   *
   * @return length ratio, or NaN
   */
  public double getLengthRatio() {
    return lengthRatio;
  }

  /**
   * Get the swept volume at the selected speed.
   *
   * @return swept volume flow in m3/s, or NaN
   */
  public double getSweptVolumeFlow() {
    return sweptVolumeFlow;
  }

  /** {@inheritDoc} */
  @Override
  void addDetails(Map<String, Object> values) {
    values.put("rotorDiameter_mm", rotorDiameter * 1000.0);
    values.put("rotorLengthToDiameter", lengthRatio);
    values.put("tipSpeed_m_s", Math.PI * rotorDiameter * speed / 60.0);
    values.put("sweptVolumeFlow_m3_h", sweptVolumeFlow * 3600.0);
    values.put("assumedVolumetricEfficiency", VOLUMETRIC_EFFICIENCY);
    values.put("capacityUse", duty.inletFlow / (VOLUMETRIC_EFFICIENCY * sweptVolumeFlow));
  }
}

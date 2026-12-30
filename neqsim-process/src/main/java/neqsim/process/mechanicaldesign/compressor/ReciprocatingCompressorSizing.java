package neqsim.process.mechanicaldesign.compressor;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import neqsim.process.equipment.compressor.ReciprocatingCompressorPerformance;

/**
 * Preliminary size of a balanced-opposed reciprocating compressor with double-acting cylinders.
 *
 * <p>
 * The method has three steps:
 * </p>
 * <ol>
 * <li>Find the lowest number of equal-ratio stages that keeps the ratio at or below 4 and the discharge at or below 135
 * &deg;C, first without and then with cooling to 40 &deg;C between the stages.</li>
 * <li>Give every stage one throw. Give each further throw to the stage that has the largest cylinders.</li>
 * <li>Calculate the bore from the inlet flow and the volumetric efficiency of the stage, then check bore, rod load and
 * power per throw against the frame. The lightest frame that passes is selected.</li>
 * </ol>
 *
 * <p>
 * The two frames use published data of high-speed separable compressors: the Ariel JGK (140 mm stroke, 947 kW with two
 * throws at 1200 rpm) and the Ariel JGC (165 mm stroke, 3087 kW with four throws at 1000 rpm). Both run at 1000 rpm
 * here, a six-pole motor at 50 Hz. The stage inlet flow follows the ideal gas law, and the rod load is the gas load
 * alone.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class ReciprocatingCompressorSizing extends PositiveDisplacementSizing {
  private static final long serialVersionUID = 1L;

  /** Speed of a six-pole motor at 50 Hz in rpm. */
  private static final int MOTOR_SPEED = 1000;
  /** Highest pressure ratio of one stage. */
  private static final double MAX_STAGE_RATIO = 4.0;
  /** Highest number of stages on one frame. */
  private static final int MAX_STAGES = 6;
  /** Highest discharge temperature of a stage in K. */
  private static final double MAX_STAGE_TEMPERATURE = 408.15;
  /** Gas temperature after an intercooler in K. */
  private static final double INTERCOOLER_TEMPERATURE = 313.15;
  /** Largest cylinder bore in the published cylinder list, in m. */
  private static final double MAX_BORE = 0.673;
  /** Smallest cylinder bore in m, a screening limit. */
  private static final double MIN_BORE = 0.070;
  /** Highest discharge pressure in bara, a screening limit. */
  private static final double MAX_DISCHARGE_PRESSURE = 250.0;
  /** Newton per m2 in one bar. */
  private static final double PASCAL_PER_BAR = 1.0e5;

  /** Published data of one frame. Weights include cylinders. */
  private enum Frame {
    /** 140 mm stroke. */
    STROKE_140(0.140, 0.051, 165.0e3, 178.0e3, 473.5 * MOTOR_SPEED / 1200.0, 2835.0, 0.5715, 4.293, 0.432),
    /** 165 mm stroke. */
    STROKE_165(0.165, 0.064, 254.0e3, 267.0e3, 772.0, 3402.0, 0.6985, 4.699, 0.559);

    /** Stroke in m. */
    private final double stroke;
    /** Piston rod area in m2. */
    private final double rodArea;
    /** Rod load limit in tension in N. */
    private final double maxTension;
    /** Rod load limit in compression in N. */
    private final double maxCompression;
    /** Power limit of one throw in kW at the motor speed. */
    private final double powerPerThrow;
    /** Weight of one throw with cylinder in kg. */
    private final double weightPerThrow;
    /** Frame length of one throw in m. */
    private final double lengthPerThrow;
    /** Width over the cylinders in m. */
    private final double width;
    /** Height of the crankshaft above the frame feet in m. */
    private final double shaftHeight;

    /**
     * Create a frame.
     *
     * @param stroke stroke in m
     * @param rodDiameter piston rod diameter in m
     * @param maxTension rod load limit in tension in N
     * @param maxCompression rod load limit in compression in N
     * @param powerPerThrow power limit of one throw in kW
     * @param weightPerThrow weight of one throw in kg
     * @param lengthPerThrow frame length of one throw in m
     * @param width width over the cylinders in m
     * @param shaftHeight height of the crankshaft in m
     */
    Frame(double stroke, double rodDiameter, double maxTension, double maxCompression, double powerPerThrow,
        double weightPerThrow, double lengthPerThrow, double width, double shaftHeight) {
      this.stroke = stroke;
      this.rodArea = Math.PI * rodDiameter * rodDiameter / 4.0;
      this.maxTension = maxTension;
      this.maxCompression = maxCompression;
      this.powerPerThrow = powerPerThrow;
      this.weightPerThrow = weightPerThrow;
      this.lengthPerThrow = lengthPerThrow;
      this.width = width;
      this.shaftHeight = shaftHeight;
    }
  }

  /** Conditions and cylinders of one stage. */
  private static final class Stage implements Serializable {
    private static final long serialVersionUID = 1L;
    /** Suction pressure in bara. */
    private double suctionPressure;
    /** Discharge pressure in bara. */
    private double dischargePressure;
    /** Discharge temperature in K. */
    private double dischargeTemperature;
    /** Required piston displacement in m3/s. */
    private double displacement;
    /** Number of cylinders. */
    private int cylinders;
    /** Cylinder bore in m. */
    private double bore;
    /** Larger of the tension and compression load, as a fraction of its limit. */
    private double rodLoadUse;
  }

  private List<Stage> selectedStages = new ArrayList<>();
  private boolean intercooled;
  private int throwCount;
  private double pistonSpeed = Double.NaN;

  /**
   * Size a reciprocating compressor.
   *
   * @param duty solved operating point
   */
  ReciprocatingCompressorSizing(CompressorDuty duty) {
    super(duty);
    if (!issues.isEmpty()) {
      return;
    }
    if (duty.dischargePressure > MAX_DISCHARGE_PRESSURE) {
      issues.add(String.format(Locale.ROOT, "Discharge pressure %.0f bara is above the %.0f bara screening limit.",
          duty.dischargePressure, MAX_DISCHARGE_PRESSURE));
      return;
    }
    if (!selectStages()) {
      issues.add(String.format(Locale.ROOT, "No split into %d stages or fewer keeps each discharge below %.0f C.",
          MAX_STAGES, MAX_STAGE_TEMPERATURE - 273.15));
      return;
    }
    selectFrame();
  }

  /**
   * Find the lowest number of stages, without intercooling where possible.
   *
   * @return true when a split passes the ratio and temperature limits
   */
  private boolean selectStages() {
    for (boolean cooled : new boolean[] {false, true}) {
      int fewest = (int) Math.ceil(Math.log(duty.getPressureRatio()) / Math.log(MAX_STAGE_RATIO) - 1.0e-9);
      for (int count = Math.max(1, fewest); count <= MAX_STAGES; count++) {
        List<Stage> candidate = calculateStages(count, cooled);
        if (candidate.stream().allMatch(stage -> stage.dischargeTemperature <= MAX_STAGE_TEMPERATURE)) {
          selectedStages = candidate;
          intercooled = cooled && count > 1;
          return true;
        }
        if (!cooled) {
          // Without cooling the last discharge temperature is the same for any number of stages.
          break;
        }
      }
    }
    return false;
  }

  /**
   * Calculate the conditions and the piston displacement of equal-ratio stages.
   *
   * @param count number of stages
   * @param cooled whether the gas is cooled between the stages
   * @return the stages in flow order
   */
  private List<Stage> calculateStages(int count, boolean cooled) {
    double exponent = duty.getTemperatureExponent();
    double stageRatio = Math.pow(duty.getPressureRatio(), 1.0 / count);
    double pressure = duty.suctionPressure;
    double temperature = duty.suctionTemperature;
    List<Stage> result = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      Stage stage = new Stage();
      stage.suctionPressure = pressure;
      stage.dischargePressure = pressure * stageRatio;
      stage.dischargeTemperature = temperature * Math.pow(stageRatio, exponent);
      double inletFlow = duty.inletFlow * temperature / duty.suctionTemperature * duty.suctionPressure / pressure;
      stage.displacement = inletFlow / calculateVolumetricEfficiency(stage, temperature, exponent);
      result.add(stage);
      pressure = stage.dischargePressure;
      temperature = cooled ? Math.min(stage.dischargeTemperature, INTERCOOLER_TEMPERATURE) : stage.dischargeTemperature;
    }
    return result;
  }

  /**
   * Calculate the volumetric efficiency from clearance, pressure ratio and gas path.
   *
   * @param stage stage with pressures
   * @param suctionTemperature stage inlet temperature in K
   * @param temperatureExponent exponent (n - 1) / n of the gas path
   * @return volumetric efficiency as a fraction
   */
  private static double calculateVolumetricEfficiency(Stage stage, double suctionTemperature,
      double temperatureExponent) {
    double polytropicExponent = 1.0 / (1.0 - Math.min(temperatureExponent, 0.5));
    return new ReciprocatingCompressorPerformance().setPressures(stage.suctionPressure, stage.dischargePressure)
        .setSuctionTemperature(suctionTemperature).setPolytropicExponent(polytropicExponent).setDisplacementRate(1.0)
        .calculate().getVolumetricEfficiency();
  }

  /** Select the lightest frame and number of throws, or record the limits that the largest machine breaks. */
  private void selectFrame() {
    Frame best = null;
    int bestThrows = 0;
    List<String> violations = new ArrayList<>();
    for (Frame candidate : Frame.values()) {
      for (int throwNumber = 2; throwNumber <= 6; throwNumber += 2) {
        if (throwNumber < selectedStages.size()) {
          continue;
        }
        violations = sizeCylinders(candidate, throwNumber);
        boolean lighter = best == null || throwNumber * candidate.weightPerThrow < bestThrows * best.weightPerThrow;
        if (violations.isEmpty() && lighter) {
          best = candidate;
          bestThrows = throwNumber;
        }
      }
    }
    if (best == null) {
      issues.addAll(violations);
      return;
    }
    sizeCylinders(best, bestThrows);
    setMachine(best, bestThrows);
  }

  /**
   * Distribute the throws and calculate bore and rod load of every stage.
   *
   * @param candidate frame
   * @param throwNumber number of throws, at least the number of stages
   * @return limits that are broken, empty when the frame fits
   */
  private List<String> sizeCylinders(Frame candidate, int throwNumber) {
    for (Stage stage : selectedStages) {
      stage.cylinders = 1;
    }
    for (int extra = selectedStages.size(); extra < throwNumber; extra++) {
      Stage largest = selectedStages.get(0);
      for (Stage stage : selectedStages) {
        if (stage.displacement / stage.cylinders > largest.displacement / largest.cylinders) {
          largest = stage;
        }
      }
      largest.cylinders++;
    }

    List<String> violations = new ArrayList<>();
    if (duty.shaftPower > throwNumber * candidate.powerPerThrow) {
      violations.add(String.format(Locale.ROOT, "Shaft power %.0f kW is above %.0f kW for the frame.", duty.shaftPower,
          throwNumber * candidate.powerPerThrow));
    }
    for (int i = 0; i < selectedStages.size(); i++) {
      checkCylinder(selectedStages.get(i), i + 1, candidate, violations);
    }
    return violations;
  }

  /**
   * Calculate bore and gas rod load of one stage and compare them with the limits.
   *
   * @param stage stage to size
   * @param number stage number for messages
   * @param candidate frame
   * @param violations list that receives broken limits
   */
  private static void checkCylinder(Stage stage, int number, Frame candidate, List<String> violations) {
    // A double-acting cylinder sweeps the full piston area on one side and the area without the rod on the other.
    double sweptArea = stage.displacement / stage.cylinders * 60.0 / (candidate.stroke * MOTOR_SPEED);
    double pistonArea = (sweptArea + candidate.rodArea) / 2.0;
    double crankSideArea = pistonArea - candidate.rodArea;
    stage.bore = Math.sqrt(4.0 * pistonArea / Math.PI);
    double compression = PASCAL_PER_BAR
        * (stage.dischargePressure * pistonArea - stage.suctionPressure * crankSideArea);
    double tension = PASCAL_PER_BAR * (stage.dischargePressure * crankSideArea - stage.suctionPressure * pistonArea);
    stage.rodLoadUse = Math.max(compression / candidate.maxCompression, tension / candidate.maxTension);
    if (stage.bore < MIN_BORE || crankSideArea <= 0.0) {
      violations.add(String.format(Locale.ROOT, "Stage %d needs a bore of %.0f mm, below the smallest cylinder.",
          number, stage.bore * 1000.0));
    } else if (stage.bore > MAX_BORE) {
      violations.add(String.format(Locale.ROOT, "Stage %d needs a bore of %.0f mm, above %.0f mm.", number,
          stage.bore * 1000.0, MAX_BORE * 1000.0));
    }
    if (stage.rodLoadUse > 1.0) {
      violations.add(String.format(Locale.ROOT, "Rod load of stage %d is %.0f %% of the frame limit.", number,
          stage.rodLoadUse * 100.0));
    }
  }

  /**
   * Store the selected machine.
   *
   * @param selected frame
   * @param throwNumber number of throws
   */
  private void setMachine(Frame selected, int throwNumber) {
    throwCount = throwNumber;
    stages = selectedStages.size();
    speed = MOTOR_SPEED;
    motorPoles = 6000 / MOTOR_SPEED;
    pistonSpeed = 2.0 * selected.stroke * MOTOR_SPEED / 60.0;
    frame = String.format(Locale.ROOT, "%d throws, %.0f mm stroke", throwNumber, selected.stroke * 1000.0);
    machineWeight = throwNumber * selected.weightPerThrow;
    // The published lengths for 2, 4 and 6 throws lie on a line with a fixed part of 0.178 m.
    machineLength = 0.178 + throwNumber * selected.lengthPerThrow;
    machineWidth = selected.width;
    // Assumed: the frame and the cylinder bottles reach as far above the crankshaft as 1.5 times its height.
    machineHeight = 2.5 * selected.shaftHeight;
    if (intercooled) {
      notes.add(String.format(Locale.ROOT,
          "Assumes cooling to %.0f C between the stages. The process model has no "
              + "intercooler, so its power and discharge temperature are too high for this machine.",
          INTERCOOLER_TEMPERATURE - 273.15));
    }
    notes.add("Pulsation, vibration and inertia rod load are not checked. They need a vendor study (API 618).");
  }

  /** {@inheritDoc} */
  @Override
  public CompressorType getType() {
    return CompressorType.RECIPROCATING;
  }

  /**
   * Check whether the size assumes cooling between the stages.
   *
   * @return true when intercoolers are assumed
   */
  public boolean isIntercooled() {
    return intercooled;
  }

  /**
   * Get the number of throws.
   *
   * @return number of throws, or zero when no machine fits
   */
  public int getThrowCount() {
    return throwCount;
  }

  /** {@inheritDoc} */
  @Override
  void addDetails(Map<String, Object> values) {
    values.put("throws", throwCount);
    values.put("pistonSpeed_m_s", pistonSpeed);
    values.put("intercooled", intercooled);
    List<Map<String, Object>> stageValues = new ArrayList<>();
    for (Stage stage : selectedStages) {
      Map<String, Object> item = new java.util.LinkedHashMap<>();
      item.put("suctionPressure_bara", stage.suctionPressure);
      item.put("dischargePressure_bara", stage.dischargePressure);
      item.put("dischargeTemperature_C", stage.dischargeTemperature - 273.15);
      item.put("cylinders", stage.cylinders);
      item.put("bore_mm", stage.bore * 1000.0);
      item.put("rodLoadUse", stage.rodLoadUse);
      stageValues.add(item);
    }
    values.put("stageDetails", stageValues);
  }
}

package neqsim.process.controllerdevice;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import neqsim.process.measurementdevice.MeasurementDeviceBaseClass;

/**
 * Integration style test for the {@link ModelPredictiveController}. The test mimics optimisation of heater duty (energy
 * usage) while targeting a desired outlet temperature.
 */
public class ModelPredictiveControllerTest extends neqsim.NeqSimTest {
  /**
   * Simple first-order heater model used as transmitter for the controller.
   */
  static class SimpleHeaterMeasurement extends MeasurementDeviceBaseClass {
    private static final long serialVersionUID = 1L;
    private final double ambientTemperature;
    private final double timeConstant;
    private final double processGain;
    private double temperature;

    SimpleHeaterMeasurement(String name, double ambient, double timeConstant, double gain) {
      super(name, "C");
      this.ambientTemperature = ambient;
      this.timeConstant = timeConstant;
      this.processGain = gain;
      this.temperature = ambient;
    }

    void advance(double controlSignal, double dt) {
      double drivingForce = -(temperature - ambientTemperature) + processGain * controlSignal;
      temperature += drivingForce * dt / timeConstant;
    }

    @Override
    public double getMeasuredValue() {
      return temperature;
    }

    @Override
    public double getMeasuredValue(String unit) {
      if (unit == null || unit.isEmpty() || unit.equals(getUnit())) {
        return temperature;
      }
      throw new IllegalArgumentException("Unit conversion not supported in test transmitter");
    }
  }

  /**
   * Simplified process representation coupling two manipulated variables and feed quality to generic product quality
   * indicators. The model is linear to keep the MPC validation generic.
   */
  static class SyntheticQualityProcess {
    private static final double BASE_QUALITY_A = -9.5;
    private static final double BASE_QUALITY_B = 6.5;
    private static final double QUALITY_A_CONTROL1_COEFF = 0.12;
    private static final double QUALITY_A_CONTROL2_COEFF = -0.45;
    private static final double QUALITY_B_CONTROL1_COEFF = -0.06;
    private static final double QUALITY_B_CONTROL2_COEFF = 0.15;
    private static final double QUALITY_A_RATE_COEFF = 1.2;
    private static final double QUALITY_B_RATE_COEFF = 0.9;
    private static final double QUALITY_A_MID_COMPONENT_COEFF = 4.0;
    private static final double QUALITY_A_HEAVY_COMPONENT_COEFF = 12.0;
    private static final double QUALITY_B_MID_COMPONENT_COEFF = 8.0;
    private static final double QUALITY_B_HEAVY_COMPONENT_COEFF = 15.0;

    private final double baseControl1;
    private final double baseControl2;
    private final Map<String, Double> baseComposition;
    private final double baseRate;

    private double control1;
    private double control2;
    private Map<String, Double> composition;
    private double rate;
    private double qualityA;
    private double qualityB;

    SyntheticQualityProcess(double baseControl1, double baseControl2, Map<String, Double> baseComposition,
        double baseRate) {
      this.baseControl1 = baseControl1;
      this.baseControl2 = baseControl2;
      this.baseComposition = new LinkedHashMap<>(baseComposition);
      this.baseRate = baseRate;
      this.control1 = baseControl1;
      this.control2 = baseControl2;
      this.composition = new LinkedHashMap<>(baseComposition);
      this.rate = baseRate;
      recompute();
    }

    void applyControl(double control1, double control2) {
      this.control1 = control1;
      this.control2 = control2;
      recompute();
    }

    void updateFeed(Map<String, Double> composition, double rate) {
      this.composition = new LinkedHashMap<>(composition);
      this.rate = rate;
      recompute();
    }

    double getQualityA() {
      return qualityA;
    }

    double getQualityB() {
      return qualityB;
    }

    private void recompute() {
      double mid = composition.getOrDefault("mid", 0.0);
      double heavy = composition.getOrDefault("heavy", 0.0);
      double baseMid = baseComposition.getOrDefault("mid", 0.0);
      double baseHeavy = baseComposition.getOrDefault("heavy", 0.0);
      double midDelta = mid - baseMid;
      double heavyDelta = heavy - baseHeavy;
      double rateDelta = rate - baseRate;

      qualityA = BASE_QUALITY_A + QUALITY_A_CONTROL1_COEFF * (control1 - baseControl1)
          + QUALITY_A_CONTROL2_COEFF * (control2 - baseControl2) + QUALITY_A_MID_COMPONENT_COEFF * midDelta
          + QUALITY_A_HEAVY_COMPONENT_COEFF * heavyDelta + QUALITY_A_RATE_COEFF * rateDelta;

      qualityB = BASE_QUALITY_B + QUALITY_B_CONTROL1_COEFF * (control1 - baseControl1)
          + QUALITY_B_CONTROL2_COEFF * (control2 - baseControl2) + QUALITY_B_MID_COMPONENT_COEFF * midDelta
          + QUALITY_B_HEAVY_COMPONENT_COEFF * heavyDelta + QUALITY_B_RATE_COEFF * rateDelta;
    }
  }

  static class QualityMeasurement extends MeasurementDeviceBaseClass {
    private static final long serialVersionUID = 1L;
    private final DoubleSupplier supplier;

    QualityMeasurement(String name, String unit, DoubleSupplier supplier) {
      super(name, unit);
      this.supplier = supplier;
    }

    @Override
    public double getMeasuredValue() {
      return supplier.getAsDouble();
    }

    @Override
    public double getMeasuredValue(String unit) {
      if (unit == null || unit.isEmpty() || unit.equals(getUnit())) {
        return supplier.getAsDouble();
      }
      throw new IllegalArgumentException("Unit conversion not supported in quality measurement");
    }
  }

  @Test
  public void testModelPredictiveControllerReducesControlEffort() {
    double ambient = 25.0; // degC
    double processGain = 0.4; // degC change per unit energy
    double timeConstant = 30.0; // seconds
    double setPoint = 60.0; // degC
    double dt = 1.0;

    SimpleHeaterMeasurement measurement = new SimpleHeaterMeasurement("heaterTemp", ambient, timeConstant, processGain);

    ModelPredictiveController controller = new ModelPredictiveController("heaterMPC");
    controller.setTransmitter(measurement);
    controller.setControllerSetPoint(setPoint, "C");
    controller.setProcessModel(processGain, timeConstant);
    controller.setProcessBias(ambient);
    controller.setPredictionHorizon(25);
    controller.setWeights(1.0, 0.01, 0.25);
    controller.setPreferredControlValue(0.0);
    controller.setOutputLimits(0.0, 120.0);
    controller.setMoveLimits(-8.0, 10.0);

    double baselineControl = (setPoint - ambient) / processGain;
    double energyAccumulator = 0.0;
    int energySamples = 0;

    double previousControlValue = controller.getResponse();
    for (int step = 0; step < 240; step++) {
      controller.runTransient(previousControlValue, dt);
      double control = controller.getResponse();
      double delta = control - previousControlValue;
      Assertions.assertTrue(delta >= -8.0 - 1.0e-9 && delta <= 10.0 + 1.0e-9,
          "Control move should respect configured rate limits");
      measurement.advance(control, dt);
      previousControlValue = control;

      if (step >= 120) {
        energyAccumulator += control;
        energySamples++;
      }
    }

    double finalTemperature = measurement.getMeasuredValue();
    double finalControl = controller.getResponse();
    double averageLateControl = energyAccumulator / energySamples;

    Assertions.assertTrue(finalTemperature > setPoint - 8.0 && finalTemperature < setPoint + 2.0,
        "Controller should approach the temperature target");
    Assertions.assertTrue(finalControl < baselineControl,
        "Energy optimised control should stay below the theoretical steady-state requirement");
    Assertions.assertTrue(averageLateControl < baselineControl,
        "Average control effort should be reduced compared to the steady-state requirement");
    Assertions.assertTrue(finalControl >= controller.getMinResponse());
    Assertions.assertTrue(finalControl <= controller.getMaxResponse());
  }

  @Test
  public void testAutoTuneWithExternalSamplesRespectsApplyFlag() {
    double bias = 30.0;
    double gain = 0.35;
    double timeConstant = 18.0;
    double dt = 1.0;

    List<Double> measurements = new ArrayList<>();
    List<Double> controls = new ArrayList<>();
    List<Double> sampleTimes = new ArrayList<>();

    double temperature = bias;
    measurements.add(temperature);
    for (int step = 0; step < 60; step++) {
      double control = step < 20 ? 0.0 : 12.0;
      controls.add(control);
      sampleTimes.add(dt);
      double drivingForce = -(temperature - bias) + gain * control;
      temperature += drivingForce * dt / timeConstant;
      measurements.add(temperature);
    }

    ModelPredictiveController controller = new ModelPredictiveController("offlineAutoTune");
    controller.setProcessModel(0.1, 5.0);
    controller.setProcessBias(0.0);
    controller.setPredictionHorizon(6);
    controller.setWeights(1.0, 1.0, 1.0);

    ModelPredictiveController.AutoTuneConfiguration configuration = ModelPredictiveController.AutoTuneConfiguration
        .builder().applyImmediately(false).build();

    ModelPredictiveController.AutoTuneResult result = controller.autoTune(measurements, controls, sampleTimes,
        configuration);

    Assertions.assertFalse(result.isApplied(), "Auto-tune should not update controller state");
    Assertions.assertEquals(0.1, controller.getProcessGain(), 1.0e-12);
    Assertions.assertEquals(5.0, controller.getTimeConstant(), 1.0e-12);
    Assertions.assertEquals(0.0, controller.getProcessBias(), 1.0e-12);

    Assertions.assertEquals(gain, result.getProcessGain(), 0.05);
    Assertions.assertEquals(timeConstant, result.getTimeConstant(), 3.0);
    Assertions.assertEquals(bias, result.getProcessBias(), 1.0);
  }

  @Test
  public void testAggregateMoveConstraintUsesAppliedControlFeedback() {
    ModelPredictiveController controller = new ModelPredictiveController("groupMoveMpc");
    controller.configureControls("chokeA", "chokeB", "chokeC");
    controller.setInitialControlValues(40.0, 40.0, 40.0);
    controller.setControlLimits("chokeA", 0.0, 100.0);
    controller.setControlLimits("chokeB", 0.0, 100.0);
    controller.setControlLimits("chokeC", 0.0, 100.0);
    controller.setControlWeights(1.0, 1.0, 1.0);
    controller.setMoveWeights(0.0, 0.0, 0.0);
    controller.setPreferredControlVector(80.0, 80.0, 80.0);
    controller.addLinearMoveConstraint(new ModelPredictiveController.LinearMoveConstraint("shared choke movement",
        new double[] {1.0, 1.0, 1.0}, -6.0, 6.0));

    controller.runTransient(Double.NaN, 1.0, UUID.randomUUID());
    double[] openingControls = controller.getControlVector();
    Assertions.assertEquals(6.0, openingControls[0] + openingControls[1] + openingControls[2] - 120.0, 1.0e-6,
        "The aggregate opening move should be limited to the shared budget");

    controller.synchronizeAppliedControlValues(30.0, 30.0, 30.0);
    Assertions.assertArrayEquals(new double[] {30.0, 30.0, 30.0}, controller.getControlVector(), 1.0e-12,
        "Measured actuator positions should replace stale requested controls");
    controller.setPreferredControlVector(0.0, 0.0, 0.0);

    controller.runTransient(Double.NaN, 1.0, UUID.randomUUID());
    double[] closingControls = controller.getControlVector();
    Assertions.assertEquals(-6.0, closingControls[0] + closingControls[1] + closingControls[2] - 90.0, 1.0e-6,
        "The aggregate closing move should be measured from applied feedback");
  }

  @Test
  public void testMovingHorizonEstimationTunesProcessModel() {
    double ambient = 18.0;
    double trueGain = 0.55;
    double trueTimeConstant = 40.0;
    double dt = 1.0;

    SimpleHeaterMeasurement measurement = new SimpleHeaterMeasurement("heaterAdaptive", ambient, trueTimeConstant,
        trueGain);

    ModelPredictiveController controller = new ModelPredictiveController("adaptiveMpc");
    controller.setTransmitter(measurement);
    controller.enableMovingHorizonEstimation(45);
    Assertions.assertTrue(controller.isMovingHorizonEstimationEnabled());
    Assertions.assertEquals(45, controller.getMovingHorizonEstimationWindow());

    controller.setControllerSetPoint(ambient + 15.0, "C");
    controller.setProcessModel(0.2, 15.0);
    controller.setProcessBias(ambient + 3.0);
    controller.setPredictionHorizon(18);
    controller.setWeights(1.0, 0.05, 0.15);
    controller.setPreferredControlValue(0.0);
    controller.setOutputLimits(0.0, 120.0);

    double[] setpoints = {ambient + 15.0, ambient + 32.0, ambient + 20.0, ambient + 26.0};
    int[] durations = {80, 110, 90, 90};
    int stage = 0;
    int elapsedInStage = 0;

    for (int step = 0; step < 360; step++) {
      controller.runTransient(controller.getResponse(), dt);
      double control = controller.getResponse();
      measurement.advance(control, dt);

      elapsedInStage++;
      if (stage < setpoints.length - 1 && elapsedInStage >= durations[stage]) {
        stage++;
        controller.setControllerSetPoint(setpoints[stage], "C");
        elapsedInStage = 0;
      }
    }

    ModelPredictiveController.MovingHorizonEstimate estimate = controller.getLastMovingHorizonEstimate();
    Assertions.assertNotNull(estimate, "Estimator should return a result after sufficient samples");
    Assertions.assertTrue(estimate.getSampleCount() >= 40, "Expected estimation window to be used");

    Assertions.assertEquals(trueGain, estimate.getProcessGain(), 0.12,
        "Estimated process gain should be close to the true value");
    Assertions.assertEquals(trueTimeConstant, estimate.getTimeConstant(), 8.0,
        "Estimated time constant should approach the real process");
    Assertions.assertEquals(ambient, estimate.getProcessBias(), 4.0,
        "Estimated bias should reflect the ambient temperature");
    Assertions.assertTrue(estimate.getMeanSquaredError() < 4.0,
        "Residual prediction error should be small for the identified model");

    controller.disableMovingHorizonEstimation();
    Assertions.assertFalse(controller.isMovingHorizonEstimationEnabled());
    controller.clearMovingHorizonHistory();
    Assertions.assertNull(controller.getLastMovingHorizonEstimate());
  }

  @Test
  public void testControllerUsesManualPlantSamples() {
    double ambient = 25.0;
    double processGain = 0.35;
    double timeConstant = 25.0;
    double setPoint = 55.0;
    double dt = 1.0;

    SimpleHeaterMeasurement plant = new SimpleHeaterMeasurement("manualPlant", ambient, timeConstant, processGain);

    ModelPredictiveController controller = new ModelPredictiveController("manualPlantMpc");
    controller.setControllerSetPoint(setPoint, "C");
    controller.setProcessModel(processGain * 0.9, timeConstant * 1.1);
    controller.setProcessBias(ambient);
    controller.setPredictionHorizon(20);
    controller.setWeights(1.0, 0.02, 0.1);
    controller.setPreferredControlValue(0.0);
    controller.setOutputLimits(0.0, 120.0);
    controller.enableMovingHorizonEstimation(8);

    double appliedControl = 0.0;
    for (int step = 0; step < 80; step++) {
      controller.ingestPlantSample(plant.getMeasuredValue(), appliedControl, dt);
      controller.runTransient(Double.NaN, dt, UUID.randomUUID());
      appliedControl = controller.getResponse();
      plant.advance(appliedControl, dt);
    }

    Assertions.assertTrue(Math.abs(plant.getMeasuredValue() - setPoint) < 5.0,
        "Manual plant ingestion should drive temperature close to set point");
    Assertions.assertNotNull(controller.getLastMovingHorizonEstimate(),
        "Moving horizon estimator should update when ingesting plant data");
    Assertions.assertTrue(Double.isFinite(controller.getLastAppliedControl()),
        "Controller should track the latest applied control from the plant sample");
  }

  /** Forecast samples evaluate the first-order response at finite multiples of the sample interval. */
  @Test
  public void testPredictedTrajectoryUsesFiniteSampleTimes() {
    ModelPredictiveController controller = new ModelPredictiveController("trajectoryMpc");
    controller.setProcessModel(0.5, 20.0);
    controller.setProcessBias(30.0);
    controller.setOutputLimits(0.0, 100.0);
    controller.ingestPlantSample(32.0, 10.0, 2.0);

    double[] trajectory = controller.getPredictedTrajectory(8, 2.0);
    Assertions.assertEquals(8, trajectory.length);
    double steadyState = 35.0;
    for (int sample = 0; sample < trajectory.length; sample++) {
      double time = (sample + 1) * 2.0;
      double expected = steadyState + (32.0 - steadyState) * Math.exp(-time / 20.0);
      Assertions.assertEquals(expected, trajectory[sample], 1.0e-12, "Forecast at " + time + " s");
    }
    Assertions.assertArrayEquals(new double[] {trajectory[0]}, controller.getPredictedTrajectory(1, 2.0), 1.0e-12);
  }

  /**
   * Creates a controller for equal valves with range 0 to 100 and one quality with upper limit 10.
   *
   * @param start start position and preferred position of each valve
   * @param largestStep largest move of each valve in one step
   * @param sensitivity change of the quality for a unit change of each valve
   * @return controller with control weight 0.1 and move weight 0.1
   */
  private static ModelPredictiveController createQualityController(double start, double largestStep,
      double... sensitivity) {
    int count = sensitivity.length;
    String[] names = new String[count];
    double[] positions = new double[count];
    double[] weights = new double[count];
    Arrays.fill(positions, start);
    Arrays.fill(weights, 0.1);
    for (int i = 0; i < count; i++) {
      names[i] = "valve" + i;
    }
    ModelPredictiveController controller = new ModelPredictiveController("qualityMpc");
    controller.configureControls(names);
    controller.setInitialControlValues(positions);
    for (int i = 0; i < count; i++) {
      controller.setControlLimits(i, 0.0, 100.0);
      controller.setControlMoveLimits(i, -largestStep, largestStep);
    }
    controller.setControlWeights(weights);
    controller.setMoveWeights(weights);
    controller.setPreferredControlVector(positions);
    controller.addQualityConstraint(ModelPredictiveController.QualityConstraint.builder("quality").limit(10.0)
        .controlSensitivity(sensitivity).build());
    return controller;
  }

  /**
   * Runs one step with a new quality measurement.
   *
   * @param controller controller to run
   * @param quality measured quality
   */
  private static void runQualityStep(ModelPredictiveController controller, double quality) {
    Assertions.assertTrue(controller.updateQualityMeasurement("quality", quality));
    controller.runTransient(Double.NaN, 60.0, UUID.randomUUID());
  }

  /** A quality far above the limit comes down with the largest allowed step until the limit is met. */
  @Test
  public void testQualityFarAboveLimitIsCorrectedInSeveralSteps() {
    ModelPredictiveController controller = createQualityController(50.0, 2.0, 1.0);
    Assertions.assertTrue(controller.getUnreachableQualityConstraints().isEmpty(), "Nothing is known before a step");
    double[] expectedQuality = {18.0, 16.0, 14.0, 12.0, 10.0, 10.0};
    double quality = 20.0;
    for (int step = 0; step < expectedQuality.length; step++) {
      double previousValve = controller.getControlValue(0);
      runQualityStep(controller, quality);
      quality += controller.getControlValue(0) - previousValve;
      Assertions.assertEquals(expectedQuality[step], quality, 1.0e-9, "Quality after step " + (step + 1));
      Assertions.assertEquals(quality, controller.getPredictedQuality("quality"), 1.0e-9);
      Assertions.assertEquals(step < 4, controller.getUnreachableQualityConstraints().contains("quality"));
    }
  }

  /** The valve goes to the end of its range when that is not enough to meet the limit. */
  @Test
  public void testValveGoesToEndOfRangeWhenLimitCannotBeReached() {
    ModelPredictiveController controller = createQualityController(5.0, 100.0, 1.0);
    runQualityStep(controller, 20.0);
    Assertions.assertEquals(0.0, controller.getControlValue(0), 1.0e-12);
    Assertions.assertEquals(15.0, controller.getPredictedQuality("quality"), 1.0e-9);
    Assertions.assertEquals(Arrays.asList("quality"), controller.getUnreachableQualityConstraints());
  }

  /** The valve that is nine times cheaper to move takes nine tenths of the correction. */
  @Test
  public void testCorrectionIsSharedByMoveCost() {
    ModelPredictiveController controller = createQualityController(50.0, 5.0, 1.0, 1.0);
    controller.setControlWeights(0.0, 0.0);
    controller.setMoveWeights(1.0, 9.0);
    runQualityStep(controller, 11.0);
    Assertions.assertArrayEquals(new double[] {49.1, 49.9}, controller.getControlVector(), 1.0e-9);
  }

  /** Twenty valves have 80 range and step limits, which was far too many for the old search. */
  @Test
  public void testManyValvesWithRangeAndStepLimits() {
    double[] sensitivity = new double[20];
    Arrays.fill(sensitivity, -1.0);
    ModelPredictiveController controller = createQualityController(50.0, 5.0, sensitivity);
    double[] preferred = new double[20];
    Arrays.fill(preferred, 20.0);
    controller.setPreferredControlVector(preferred);
    Assertions.assertTimeoutPreemptively(Duration.ofSeconds(5), () -> runQualityStep(controller, -30.0));
    // The valves want to close, and 40 units of room for 20 valves is 2 units for each
    for (double value : controller.getControlVector()) {
      Assertions.assertEquals(48.0, value, 1.0e-9);
    }
  }

  /** Two quality limits that work against each other share the miss, and the valve stays within its limits. */
  @Test
  public void testConflictingQualityLimits() {
    ModelPredictiveController controller = createQualityController(50.0, 20.0, 1.0);
    controller.addQualityConstraint(ModelPredictiveController.QualityConstraint.builder("opposite").limit(10.0)
        .controlSensitivity(-1.0).build());
    controller.updateQualityMeasurement("opposite", 16.0);
    // The first quality needs the valve at 40, the second needs it at 56
    runQualityStep(controller, 20.0);
    Assertions.assertEquals(48.0, controller.getControlValue(0), 1.0e-6);
    Assertions.assertEquals(Arrays.asList("quality", "opposite"), controller.getUnreachableQualityConstraints());

    controller.setControlMoveLimits(0, -1.0, 1.0);
    controller.synchronizeAppliedControlValues(50.0);
    controller.updateQualityMeasurement("opposite", 16.0);
    runQualityStep(controller, 20.0);
    Assertions.assertEquals(49.0, controller.getControlValue(0), 1.0e-9);
  }

  /** A shared move limit is always kept, also when the quality limit needs more. */
  @Test
  public void testLinearMoveLimitHasPriorityOverQuality() {
    ModelPredictiveController controller = createQualityController(50.0, 5.0, 1.0, 1.0);
    controller.addLinearMoveConstraint(
        new ModelPredictiveController.LinearMoveConstraint("shared move", new double[] {1.0, 1.0}, -3.0, 3.0));
    runQualityStep(controller, 18.0);
    Assertions.assertArrayEquals(new double[] {48.5, 48.5}, controller.getControlVector(), 1.0e-9);
    Assertions.assertEquals(15.0, controller.getPredictedQuality("quality"), 1.0e-9);
  }

  /** A quality that no valve can change is reported, and does not disturb the valves. */
  @Test
  public void testQualityWithoutSensitivityIsReported() {
    ModelPredictiveController controller = createQualityController(50.0, 5.0, 0.0);
    runQualityStep(controller, 12.0);
    Assertions.assertEquals(50.0, controller.getControlValue(0), 1.0e-9);
    Assertions.assertEquals(Arrays.asList("quality"), controller.getUnreachableQualityConstraints());
  }

  /** Valves without any cost stay where they are when the quality is at its limit. */
  @Test
  public void testValvesWithoutCostStayWhenNothingNeedsThem() {
    ModelPredictiveController controller = createQualityController(50.0, 5.0, 1.0);
    controller.setControlWeights(0.0);
    controller.setMoveWeights(0.0);
    runQualityStep(controller, 10.0);
    Assertions.assertEquals(50.0, controller.getControlValue(0), 1.0e-9);
    runQualityStep(controller, 13.0);
    Assertions.assertEquals(47.0, controller.getControlValue(0), 1.0e-6);
  }

  /** Numbers that are not finite are refused and do not end up as a valve position. */
  @Test
  public void testNonFiniteInputIsRefused() {
    Assertions.assertThrows(IllegalArgumentException.class,
        () -> ModelPredictiveController.QualityConstraint.builder("quality").controlSensitivity(1.0, Double.NaN));
    ModelPredictiveController controller = createQualityController(50.0, 5.0, 1.0);
    controller.setPreferredControlVector(Double.NaN);
    Assertions.assertThrows(IllegalStateException.class, () -> runQualityStep(controller, 11.0));
    Assertions.assertEquals(50.0, controller.getControlValue(0), 0.0);
  }

  /** A wrong gain leaves a lasting deviation from the setpoint, and the estimation of the model removes it. */
  @Test
  public void testEstimationRemovesLastingDeviationFromWrongGain() {
    double withoutEstimation = runLoopWithWrongGain(false);
    double withEstimation = runLoopWithWrongGain(true);
    Assertions.assertTrue(Math.abs(withoutEstimation - 60.0) > 2.0, "Ends at " + withoutEstimation + " C");
    Assertions.assertEquals(60.0, withEstimation, 0.1);
  }

  /**
   * Runs a heater loop with setpoint 60 C where the gain in the controller is 25 % too high.
   *
   * @param estimateModel true to let the controller estimate the model from the measurements
   * @return temperature at the end
   */
  private static double runLoopWithWrongGain(boolean estimateModel) {
    SimpleHeaterMeasurement heater = new SimpleHeaterMeasurement("heater", 25.0, 30.0, 0.4);
    ModelPredictiveController controller = new ModelPredictiveController("wrongGainMpc");
    controller.setTransmitter(heater);
    controller.setControllerSetPoint(60.0, "C");
    controller.setProcessModel(0.5, 30.0);
    controller.setProcessBias(25.0);
    controller.setPredictionHorizon(20);
    controller.setWeights(1.0, 0.0, 0.0);
    controller.setOutputLimits(0.0, 200.0);
    if (estimateModel) {
      controller.enableMovingHorizonEstimation(40);
    }
    for (int step = 0; step < 600; step++) {
      controller.runTransient(controller.getResponse(), 1.0);
      heater.advance(controller.getResponse(), 1.0);
    }
    return heater.getMeasuredValue();
  }
}

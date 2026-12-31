package neqsim.process.controllerdevice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.controllerdevice.ControllerDeviceInterface.StepResponseTuningMethod;
import neqsim.process.measurementdevice.MeasurementDeviceBaseClass;

/**
 * Tests automatic tuning in closed loop, and that a controller without a unit follows the same rules as one with a
 * unit.
 *
 * @author ESOL
 * @version 1.0
 */
class ControllerTuningTest {
  /** Size of the process gain, bar per percent. */
  private static final double GAIN = 0.5;

  /** Process time constant in seconds. */
  private static final double TIME_CONSTANT = 20.0;

  /** Process dead time in seconds. */
  private static final double DEAD_TIME = 4.0;

  /** Transmitter with a value that the test sets. */
  private static class SettableTransmitter extends MeasurementDeviceBaseClass {
    private static final long serialVersionUID = 1L;

    /** Value returned as the measurement. */
    private double value;

    /**
     * Creates a transmitter with the range 0 to 200 bara.
     *
     * @param value first measured value
     */
    SettableTransmitter(double value) {
      super("PT", "bara");
      this.value = value;
      setMinimumValue(0.0);
      setMaximumValue(200.0);
    }

    /** {@inheritDoc} */
    @Override
    public double getMeasuredValue() {
      return value;
    }

    /** {@inheritDoc} */
    @Override
    public double getMeasuredValue(String unit) {
      return value;
    }
  }

  /**
   * Runs a setpoint step from 50 to 52 bara on a first-order process with dead time.
   *
   * @param controller tuned controller
   * @param processGain process gain in bar per percent, with sign
   * @return largest distance from the setpoint between 200 and 300 s, in bar
   */
  private static double remainingSwing(ControllerDeviceBaseClass controller, double processGain) {
    double step = 0.25;
    SettableTransmitter transmitter = new SettableTransmitter(50.0);
    controller.setTransmitter(transmitter);
    controller.setControllerSetPoint(50.0, "bara");
    Deque<Double> delayedOutput = new ArrayDeque<>();
    for (int i = 0; i < Math.round(DEAD_TIME / step); i++) {
      delayedOutput.add(50.0);
    }
    double output = 50.0;
    double decay = Math.exp(-step / TIME_CONSTANT);
    double swing = 0.0;
    for (int i = 0; i * step < 300.0; i++) {
      if (i == 1) {
        controller.setControllerSetPoint(52.0, "bara");
      }
      controller.runTransient(output, step, UUID.randomUUID());
      output = controller.getResponse();
      delayedOutput.add(output);
      double steadyValue = 50.0 + processGain * (delayedOutput.remove() - 50.0);
      transmitter.value = steadyValue + (transmitter.value - steadyValue) * decay;
      if (i * step >= 200.0) {
        swing = Math.max(swing, Math.abs(transmitter.value - 52.0));
      }
    }
    return swing;
  }

  /**
   * PI control needs its own Ziegler-Nichols values, not the PID values without derivative.
   */
  @Test
  void piTuningUsesPiValues() {
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("PC");
    controller.autoTuneStepResponse(GAIN, TIME_CONSTANT, DEAD_TIME, false);
    assertEquals(9.0, controller.getKp(), 1.0e-12);
    assertEquals(4.0 / 0.3, controller.getTi(), 1.0e-12);
    assertEquals(0.0, controller.getTd(), 0.0);

    controller.autoTune(17.0, 14.88, false);
    assertEquals(7.65, controller.getKp(), 1.0e-12);
    assertEquals(12.4, controller.getTi(), 1.0e-12);
    assertEquals(0.0, controller.getTd(), 0.0);
  }

  /**
   * Every tuning rule must bring the loop to rest, for a rising and for a falling process.
   */
  @Test
  void tunedLoopsSettle() {
    double twoPercentOfStep = 0.04;
    for (double processGain : new double[] {GAIN, -GAIN}) {
      for (StepResponseTuningMethod method : StepResponseTuningMethod.values()) {
        for (boolean derivative : new boolean[] {true, false}) {
          ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("PC");
          controller.setStepResponseTuningMethod(method);
          controller.autoTuneStepResponse(processGain, TIME_CONSTANT, DEAD_TIME, derivative);
          double swing = remainingSwing(controller, processGain);
          assertTrue(swing < twoPercentOfStep,
              method + ", derivative " + derivative + ", gain " + processGain + ": " + swing);
        }
      }
    }
    for (boolean derivative : new boolean[] {true, false}) {
      ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("PC");
      controller.setReverseActing(true);
      controller.autoTune(17.0, 14.88, derivative);
      double swing = remainingSwing(controller, GAIN);
      assertTrue(swing < twoPercentOfStep, "ultimate gain, derivative " + derivative + ": " + swing);
    }
  }

  /**
   * The sign of the process gain only decides the direction.
   */
  @Test
  void negativeProcessGainOnlyChangesDirection() {
    for (StepResponseTuningMethod method : StepResponseTuningMethod.values()) {
      ControllerDeviceBaseClass rising = new ControllerDeviceBaseClass("rising");
      ControllerDeviceBaseClass falling = new ControllerDeviceBaseClass("falling");
      rising.setStepResponseTuningMethod(method);
      falling.setStepResponseTuningMethod(method);
      rising.autoTuneStepResponse(GAIN, TIME_CONSTANT, DEAD_TIME);
      falling.autoTuneStepResponse(-GAIN, TIME_CONSTANT, DEAD_TIME);
      assertEquals(rising.getKp(), falling.getKp(), 0.0);
      assertEquals(rising.getTi(), falling.getTi(), 0.0);
      assertEquals(rising.getTd(), falling.getTd(), 0.0);
      assertTrue(rising.isReverseActing());
      assertFalse(falling.isReverseActing());
    }
  }

  /**
   * A recorded step where the measured value falls when the output rises gives a direct acting controller.
   */
  @Test
  void eventLogWithFallingResponseIsTuned() {
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("PC");
    controller.setReverseActing(true);
    double[] measured = {20.0, 20.0, 17.0, 11.0, 7.0, 5.0, 5.0, 5.0, 5.0, 5.0};
    for (int i = 0; i < measured.length; i++) {
      controller.getEventLog().add(new ControllerEvent(2.0 * i, measured[i], 0.0, 0.0, i == 0 ? 10.0 : 40.0));
    }
    assertTrue(controller.autoTuneFromEventLog());
    assertEquals(2.4, controller.getKp(), 1.0e-12);
    assertEquals(8.0, controller.getTi(), 1.0e-12);
    assertFalse(controller.isReverseActing());
  }

  /**
   * Input that cannot be used must leave all settings as they were.
   */
  @Test
  void invalidStepResponseChangesNothing() {
    double[][] invalid = {{0.0, 20.0, 4.0}, {Double.NaN, 20.0, 4.0}, {0.5, -1.0, 4.0}, {0.5, Double.NaN, 4.0},
        {0.5, 20.0, Double.NaN}, {Double.POSITIVE_INFINITY, 20.0, 4.0}, {0.5, 20.0, 0.0}};
    for (double[] input : invalid) {
      ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("PC");
      controller.setControllerParameters(3.0, 7.0, 1.0);
      controller.autoTuneStepResponse(input[0], input[1], input[2]);
      assertEquals(3.0, controller.getKp(), 0.0);
      assertEquals(7.0, controller.getTi(), 0.0);
      assertEquals(1.0, controller.getTd(), 0.0);
      assertFalse(controller.isReverseActing());
    }
  }

  /**
   * A steady error at the start gives only the integral part, also with derivative action, and the output stays within
   * its limits, with and without a unit.
   */
  @Test
  void firstStepAndLimitsAreTheSameWithoutUnit() {
    for (double derivativeTime : new double[] {0.0, 5.0}) {
      for (boolean withUnit : new boolean[] {true, false}) {
        ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("PC");
        controller.setTransmitter(new SettableTransmitter(60.0));
        controller.setControllerParameters(2.0, 20.0, derivativeTime);
        controller.setOutputLimits(0.0, 100.0);
        if (withUnit) {
          controller.setControllerSetPoint(50.0, "bara");
        } else {
          controller.setControllerSetPoint(50.0);
        }
        // Without a unit, 10 bar is 5 % of the 200 bar range.
        double error = withUnit ? 10.0 : 5.0;
        controller.runTransient(50.0, 1.0, UUID.randomUUID());
        assertEquals(50.0 + 2.0 / 20.0 * error, controller.getResponse(), 1.0e-10);
        for (int i = 0; i < 150; i++) {
          controller.runTransient(controller.getResponse(), 1.0, UUID.randomUUID());
        }
        assertEquals(100.0, controller.getResponse(), 0.0);
        assertEquals(151.0 * 10.0, controller.getIntegralAbsoluteError(), 1.0e-9);
      }
    }
  }

  /**
   * Going from manual to automatic keeps the output, also without a unit.
   */
  @Test
  void transferFromManualIsSmoothWithoutUnit() {
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("PC");
    controller.setTransmitter(new SettableTransmitter(60.0));
    controller.setControllerSetPoint(50.0);
    controller.setControllerParameters(2.0, 20.0, 5.0);
    controller.setMode(ControllerDeviceInterface.ControllerMode.MANUAL);
    controller.setManualOutput(40.0);
    controller.runTransient(40.0, 1.0, UUID.randomUUID());
    controller.setMode(ControllerDeviceInterface.ControllerMode.AUTO);
    controller.runTransient(40.0, 1.0, UUID.randomUUID());
    assertEquals(40.5, controller.getResponse(), 1.0e-10);
  }
}

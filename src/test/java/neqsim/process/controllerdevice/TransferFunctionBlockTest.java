package neqsim.process.controllerdevice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.alarm.AlarmConfig;
import neqsim.process.alarm.AlarmEvent;
import neqsim.process.alarm.AlarmState;
import neqsim.process.measurementdevice.InstrumentTagRole;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;

/**
 * Tests for {@link TransferFunctionBlock}.
 */
class TransferFunctionBlockTest {

  /**
   * Simple stub that returns a configurable value.
   */
  static class StubTransmitter implements MeasurementDeviceInterface {
    private static final long serialVersionUID = 1L;
    private double value;
    private String name = "stub";

    StubTransmitter(double value) {
      this.value = value;
    }

    void setValue(double value) {
      this.value = value;
    }

    @Override
    public void displayResult() {
    }

    @Override
    public double getMeasuredValue(String unit) {
      return value;
    }

    @Override
    public double getMeasuredPercentValue() {
      return value;
    }

    @Override
    public String getUnit() {
      return "bar";
    }

    @Override
    public void setUnit(String unit) {
    }

    @Override
    public double getMaximumValue() {
      return 200.0;
    }

    @Override
    public double getMinimumValue() {
      return 0.0;
    }

    @Override
    public void setMaximumValue(double maxValue) {
    }

    @Override
    public void setMinimumValue(double minValue) {
    }

    @Override
    public boolean isLogging() {
      return false;
    }

    @Override
    public void setLogging(boolean logging) {
    }

    @Override
    public void setAlarmConfig(AlarmConfig config) {
    }

    @Override
    public AlarmConfig getAlarmConfig() {
      return null;
    }

    @Override
    public AlarmState getAlarmState() {
      return null;
    }

    @Override
    public List<AlarmEvent> evaluateAlarm(double measuredValue, double dt, double time) {
      return new ArrayList<>();
    }

    @Override
    public AlarmEvent acknowledgeAlarm(double time) {
      return null;
    }

    @Override
    public String getTag() {
      return "";
    }

    @Override
    public void setTag(String tag) {
    }

    @Override
    public InstrumentTagRole getTagRole() {
      return InstrumentTagRole.VIRTUAL;
    }

    @Override
    public void setTagRole(InstrumentTagRole role) {
    }

    @Override
    public double getFieldValue() {
      return Double.NaN;
    }

    @Override
    public void setFieldValue(double value) {
    }

    @Override
    public boolean hasFieldValue() {
      return false;
    }

    @Override
    public String getName() {
      return name;
    }

    @Override
    public void setName(String name) {
      this.name = name;
    }

    @Override
    public void setTagNumber(String tagNumber) {
    }

    @Override
    public String getTagNumber() {
      return "";
    }
  }

  @Test
  void testFirstOrderLagSteadyState() {
    // After many time steps, first-order lag should converge to K * u
    TransferFunctionBlock block = new TransferFunctionBlock("lag", TransferFunctionBlock.Type.FIRST_ORDER_LAG);
    block.setGain(2.0);
    block.setLagTime(10.0);
    block.setInputBias(0.0);
    block.setOutputBias(0.0);

    StubTransmitter transmitter = new StubTransmitter(5.0);
    block.setTransmitter(transmitter);

    // Run many steps to reach steady state
    for (int i = 0; i < 1000; i++) {
      block.runTransient(0.0, 1.0, UUID.randomUUID());
    }

    // Should converge to K * u = 2.0 * 5.0 = 10.0
    assertEquals(10.0, block.getOutput(), 0.01);
  }

  @Test
  void testFirstOrderLagTransientBehavior() {
    TransferFunctionBlock block = new TransferFunctionBlock("lag", TransferFunctionBlock.Type.FIRST_ORDER_LAG);
    block.setGain(1.0);
    block.setLagTime(10.0);

    StubTransmitter transmitter = new StubTransmitter(0.0);
    block.setTransmitter(transmitter);

    // Initial step to initialize
    block.runTransient(0.0, 1.0, UUID.randomUUID());

    // Step change in input
    transmitter.setValue(10.0);

    // After one time constant (tau=10s, dt=1s), should reach ~63.2% of final value
    for (int i = 0; i < 10; i++) {
      block.runTransient(0.0, 1.0, UUID.randomUUID());
    }

    double expectedApprox = 10.0 * (1.0 - Math.exp(-1.0)); // ~6.32
    assertEquals(expectedApprox, block.getOutput(), 1.0);
  }

  @Test
  void testLeadLagSteadyState() {
    // At steady state, lead-lag should pass through as K * u
    TransferFunctionBlock block = new TransferFunctionBlock("leadlag", TransferFunctionBlock.Type.LEAD_LAG);
    block.setGain(1.5);
    block.setLeadTime(5.0);
    block.setLagTime(20.0);

    StubTransmitter transmitter = new StubTransmitter(10.0);
    block.setTransmitter(transmitter);

    for (int i = 0; i < 2000; i++) {
      block.runTransient(0.0, 1.0, UUID.randomUUID());
    }

    // Steady state: K * u = 1.5 * 10.0 = 15.0
    assertEquals(15.0, block.getOutput(), 0.1);
  }

  @Test
  void testDeadTime() {
    TransferFunctionBlock block = new TransferFunctionBlock("delay", TransferFunctionBlock.Type.DEAD_TIME);
    block.setGain(1.0);
    block.setDeadTime(5.0); // 5 second delay

    StubTransmitter transmitter = new StubTransmitter(0.0);
    block.setTransmitter(transmitter);

    // Initialize with zero
    block.runTransient(0.0, 1.0, UUID.randomUUID());

    // Step change at t=1
    transmitter.setValue(10.0);

    // Run for less than dead time - output should still be ~0
    for (int i = 0; i < 3; i++) {
      block.runTransient(0.0, 1.0, UUID.randomUUID());
    }
    assertEquals(0.0, block.getOutput(), 0.1);

    // Run past dead time - output should reach the step value
    for (int i = 0; i < 5; i++) {
      block.runTransient(0.0, 1.0, UUID.randomUUID());
    }
    assertEquals(10.0, block.getOutput(), 0.1);
  }

  /**
   * Runs a block on the ramp u(t) = t and measures how far the output lags behind the input. Linear interpolation
   * reproduces a ramp exactly, so the lag must equal the dead time at every step once the start is out of the way.
   *
   * @param block block with gain 1 to test
   * @param timeSteps time steps in seconds; the first call only starts the block
   * @param settlingTime time in seconds before the lag is measured
   * @return smallest and largest lag in seconds
   */
  private static double[] measureRampDelay(TransferFunctionBlock block, double[] timeSteps, double settlingTime) {
    double time = 0.0;
    double smallest = Double.POSITIVE_INFINITY;
    double largest = Double.NEGATIVE_INFINITY;
    block.runTransient(time, timeSteps[0], UUID.randomUUID());
    for (int i = 1; i < timeSteps.length; i++) {
      time += timeSteps[i];
      block.runTransient(time, timeSteps[i], UUID.randomUUID());
      if (time >= settlingTime) {
        smallest = Math.min(smallest, time - block.getOutput());
        largest = Math.max(largest, time - block.getOutput());
      }
    }
    return new double[] {smallest, largest};
  }

  /**
   * Makes a list of time steps with one first step and equal later steps.
   *
   * @param firstStep first time step in seconds
   * @param laterStep all other time steps in seconds
   * @param count number of steps
   * @return time steps in seconds
   */
  private static double[] timeSteps(double firstStep, double laterStep, int count) {
    double[] steps = new double[count];
    Arrays.fill(steps, laterStep);
    steps[0] = firstStep;
    return steps;
  }

  /**
   * Makes a pure dead-time block of 10 s with gain 1.
   *
   * @return new block
   */
  private static TransferFunctionBlock tenSecondDelay() {
    TransferFunctionBlock block = new TransferFunctionBlock("delay", TransferFunctionBlock.Type.DEAD_TIME);
    block.setDeadTime(10.0);
    return block;
  }

  /** The delay is the requested one for steps that divide it, that do not divide it, and that are longer than it. */
  @ParameterizedTest
  @ValueSource(doubles = {0.1, 0.5, 1.0, 2.0, 3.0, 4.0, 5.0, 7.0, 10.0, 25.0})
  void deadTimeDoesNotDependOnTheTimeStep(double timeStep) {
    double[] delay = measureRampDelay(tenSecondDelay(), timeSteps(timeStep, timeStep, 400), 10.0);
    assertEquals(10.0, delay[0], 1.0e-6);
    assertEquals(10.0, delay[1], 1.0e-6);
  }

  /** The delay follows the clock when the first step differs from the later ones. */
  @ParameterizedTest
  @CsvSource({"1.0, 5.0", "1.0, 0.1", "5.0, 1.0", "0.5, 2.0", "0.0, 1.0"})
  void deadTimeDoesNotDependOnTheFirstTimeStep(double firstStep, double laterStep) {
    double[] delay = measureRampDelay(tenSecondDelay(), timeSteps(firstStep, laterStep, 400), 10.0);
    assertEquals(10.0, delay[0], 1.0e-6);
    assertEquals(10.0, delay[1], 1.0e-6);
  }

  /** The delay holds through irregular steps, including steps of zero length and growth of the stored history. */
  @Test
  void deadTimeHoldsWhenTheTimeStepKeepsChanging() {
    double[] pattern = {1.0, 0.05, 0.0, 3.0, 0.7, 12.0, 0.01, 0.01, 2.5};
    double[] steps = new double[2000];
    for (int i = 0; i < steps.length; i++) {
      steps[i] = i / 500 % 2 == 0 ? pattern[i % pattern.length] : 0.05;
    }
    double[] delay = measureRampDelay(tenSecondDelay(), steps, 10.0);
    assertEquals(10.0, delay[0], 1.0e-6);
    assertEquals(10.0, delay[1], 1.0e-6);
  }

  /** A step that divides the dead time gives each input sample back unchanged, exactly one dead time later. */
  @Test
  void deadTimeReturnsTheOriginalSamplesWhenTheStepDividesIt() {
    TransferFunctionBlock block = tenSecondDelay();
    int samplesPerDeadTime = 100;
    for (int i = 0; i < 5000; i++) {
      block.runTransient(Math.sin(i), 0.1, UUID.randomUUID());
      double expected = Math.sin(Math.max(0, i - samplesPerDeadTime));
      assertEquals(expected, block.getOutput(), 0.0, "sample " + i);
    }
  }

  /** An input step passes through without overshoot, and its average delay is the dead time. */
  @ParameterizedTest
  @ValueSource(doubles = {0.5, 1.0, 3.0, 4.0, 25.0})
  void delayedInputStepStaysWithinItsLimits(double timeStep) {
    TransferFunctionBlock block = tenSecondDelay();
    block.runTransient(0.0, timeStep, UUID.randomUUID());
    double averageDelay = 0.0;
    double previous = 0.0;
    for (int i = 0; i < 60; i++) {
      block.runTransient(1.0, timeStep, UUID.randomUUID());
      assertTrue(block.getOutput() >= previous && block.getOutput() <= 1.0);
      previous = block.getOutput();
      averageDelay += (1.0 - block.getOutput()) * timeStep;
    }
    assertEquals(1.0, block.getOutput(), 0.0);
    assertEquals(10.0, averageDelay, 1.0e-9);
  }

  /** The lag types delay their filtered signal by the dead time when the step changes after the start. */
  @ParameterizedTest
  @EnumSource(value = TransferFunctionBlock.Type.class, names = {"FIRST_ORDER_LAG", "LEAD_LAG", "SECOND_ORDER"})
  void lagTypesUseTheDeadTimeWithAChangedTimeStep(TransferFunctionBlock.Type type) {
    double[] steps = timeSteps(1.0, 3.0, 400);
    TransferFunctionBlock undelayed = new TransferFunctionBlock("undelayed", type);
    TransferFunctionBlock delayed = new TransferFunctionBlock("delayed", type);
    for (TransferFunctionBlock block : List.of(undelayed, delayed)) {
      block.setLagTime(5.0);
      block.setLagTime2(4.0);
      block.setLeadTime(2.0);
    }
    delayed.setDeadTime(10.0);
    double lagWithoutDeadTime = measureRampDelay(undelayed, steps, 600.0)[1];
    double[] lagWithDeadTime = measureRampDelay(delayed, steps, 600.0);
    assertEquals(lagWithoutDeadTime + 10.0, lagWithDeadTime[0], 1.0e-6);
    assertEquals(lagWithoutDeadTime + 10.0, lagWithDeadTime[1], 1.0e-6);
  }

  /** A time step without a meaning is refused before the state of the block is changed. */
  @ParameterizedTest
  @ValueSource(doubles = {-1.0, Double.NaN, Double.POSITIVE_INFINITY})
  void deadTimeRefusesAnInvalidTimeStep(double invalidStep) {
    TransferFunctionBlock block = tenSecondDelay();
    block.runTransient(1.0, 1.0, UUID.randomUUID());
    UUID stepId = UUID.randomUUID();
    assertThrows(IllegalArgumentException.class, () -> block.runTransient(2.0, invalidStep, stepId));
    assertFalse(block.hasRunTransient(stepId));
    assertEquals(1.0, block.getOutput(), 0.0);
  }

  /** A dead time that is negative or not finite is refused, and the previous one is kept. */
  @ParameterizedTest
  @ValueSource(doubles = {-1.0, Double.NaN, Double.POSITIVE_INFINITY})
  void invalidDeadTimeKeepsThePreviousOne(double invalidDeadTime) {
    TransferFunctionBlock block = tenSecondDelay();
    block.setDeadTime(invalidDeadTime);
    assertEquals(10.0, block.getDeadTime(), 0.0);
  }

  /** A new dead time and a reset both start again from steady state. */
  @Test
  void newDeadTimeAndResetStartFromSteadyState() {
    TransferFunctionBlock block = tenSecondDelay();
    measureRampDelay(block, timeSteps(1.0, 1.0, 50), 10.0);
    block.setDeadTime(4.0);
    block.runTransient(7.0, 1.0, UUID.randomUUID());
    assertEquals(7.0, block.getOutput(), 0.0);
    block.reset();
    double[] delay = measureRampDelay(block, timeSteps(3.0, 3.0, 50), 4.0);
    assertEquals(4.0, delay[0], 1.0e-9);
    assertEquals(4.0, delay[1], 1.0e-9);
  }

  /** The stored history covers only one dead time, however long the run is. */
  @Test
  void delayedSignalKeepsOnlyTheSamplesItNeeds() {
    DelayedSignal signal = new DelayedSignal(0.0);
    for (int i = 0; i < 100000; i++) {
      signal.addSample(0.1, i);
      signal.readDelayed(10.0);
      assertTrue(signal.getSampleCount() <= 102);
    }
  }

  /** The lead-lag example of the dynamic simulation skill. */
  @Test
  void leadLagWithDeadTimeExampleOfTheSkill() {
    StubTransmitter flowTransmitter = new StubTransmitter(100.0);
    TransferFunctionBlock leadLag = new TransferFunctionBlock("feed-forward", TransferFunctionBlock.Type.LEAD_LAG);
    leadLag.setGain(1.0);
    leadLag.setLeadTime(30.0); // s
    leadLag.setLagTime(120.0); // s
    leadLag.setDeadTime(10.0); // s
    leadLag.setTransmitter(flowTransmitter);

    leadLag.runTransient(0.0, 5.0, UUID.randomUUID());
    flowTransmitter.setValue(200.0);
    leadLag.runTransient(0.0, 5.0, UUID.randomUUID());
    leadLag.runTransient(0.0, 5.0, UUID.randomUUID());
    assertEquals(100.0, leadLag.getOutput(), 0.0);
    leadLag.runTransient(0.0, 5.0, UUID.randomUUID());
    // The lead part passes 30/120 of the step at once, and the lag part 5/(120 + 5) of the rest.
    assertEquals(100.0 + 25.0 + 75.0 * 5.0 / 125.0, leadLag.getOutput(), 1.0e-9);
  }

  @Test
  void testSecondOrderSteadyState() {
    TransferFunctionBlock block = new TransferFunctionBlock("2nd", TransferFunctionBlock.Type.SECOND_ORDER);
    block.setGain(3.0);
    block.setLagTime(5.0);
    block.setLagTime2(10.0);

    StubTransmitter transmitter = new StubTransmitter(4.0);
    block.setTransmitter(transmitter);

    for (int i = 0; i < 2000; i++) {
      block.runTransient(0.0, 1.0, UUID.randomUUID());
    }

    // Steady state: K * u = 3.0 * 4.0 = 12.0
    assertEquals(12.0, block.getOutput(), 0.1);
  }

  @Test
  void testWithBias() {
    TransferFunctionBlock block = new TransferFunctionBlock("bias", TransferFunctionBlock.Type.FIRST_ORDER_LAG);
    block.setGain(2.0);
    block.setLagTime(5.0);
    block.setInputBias(10.0);
    block.setOutputBias(50.0);

    // Input = 15.0, deviation u = 15 - 10 = 5
    // Steady state output = K*u + bias = 2.0*5.0 + 50.0 = 60.0
    StubTransmitter transmitter = new StubTransmitter(15.0);
    block.setTransmitter(transmitter);

    for (int i = 0; i < 1000; i++) {
      block.runTransient(0.0, 1.0, UUID.randomUUID());
    }

    assertEquals(60.0, block.getOutput(), 0.1);
  }

  @Test
  void testReset() {
    TransferFunctionBlock block = new TransferFunctionBlock("reset", TransferFunctionBlock.Type.FIRST_ORDER_LAG);
    block.setGain(1.0);
    block.setLagTime(5.0);
    block.setOutputBias(10.0);

    StubTransmitter transmitter = new StubTransmitter(100.0);
    block.setTransmitter(transmitter);

    for (int i = 0; i < 100; i++) {
      block.runTransient(0.0, 1.0, UUID.randomUUID());
    }
    assertTrue(block.getOutput() > 50.0);

    block.reset();
    assertEquals(10.0, block.getOutput(), 1e-10); // output bias
  }

  @Test
  void testInactiveBlock() {
    TransferFunctionBlock block = new TransferFunctionBlock("inactive", TransferFunctionBlock.Type.FIRST_ORDER_LAG);
    block.setGain(10.0);
    block.setActive(false);

    StubTransmitter transmitter = new StubTransmitter(100.0);
    block.setTransmitter(transmitter);

    block.runTransient(42.0, 1.0, UUID.randomUUID());

    // Inactive block should pass through initResponse
    assertEquals(42.0, block.getOutput(), 1e-10);
  }

  @Test
  void testWithoutTransmitter() {
    // When no transmitter is attached, use initResponse as input
    TransferFunctionBlock block = new TransferFunctionBlock("noTx", TransferFunctionBlock.Type.FIRST_ORDER_LAG);
    block.setGain(1.0);
    block.setLagTime(1.0);

    for (int i = 0; i < 100; i++) {
      block.runTransient(5.0, 1.0, UUID.randomUUID());
    }

    // Steady state should converge to K * u = 1.0 * 5.0 = 5.0
    assertEquals(5.0, block.getOutput(), 0.1);
  }

  @Test
  void testFirstOrderLagWithDeadTime() {
    TransferFunctionBlock block = new TransferFunctionBlock("lag+dt", TransferFunctionBlock.Type.FIRST_ORDER_LAG);
    block.setGain(1.0);
    block.setLagTime(5.0);
    block.setDeadTime(3.0);

    StubTransmitter transmitter = new StubTransmitter(0.0);
    block.setTransmitter(transmitter);

    block.runTransient(0.0, 1.0, UUID.randomUUID());

    // Step change
    transmitter.setValue(10.0);

    // During dead time, output should still be close to zero
    block.runTransient(0.0, 1.0, UUID.randomUUID());
    block.runTransient(0.0, 1.0, UUID.randomUUID());
    assertEquals(0.0, block.getOutput(), 0.5);

    // After dead time + long enough for lag, should approach steady state
    for (int i = 0; i < 200; i++) {
      block.runTransient(0.0, 1.0, UUID.randomUUID());
    }
    assertEquals(10.0, block.getOutput(), 0.5);
  }

  @Test
  void testGettersAndSetters() {
    TransferFunctionBlock block = new TransferFunctionBlock("props", TransferFunctionBlock.Type.LEAD_LAG);
    block.setGain(2.5);
    block.setLagTime(30.0);
    block.setLeadTime(10.0);
    block.setLagTime2(15.0);
    block.setDeadTime(4.0);
    block.setInputBias(5.0);
    block.setOutputBias(50.0);

    assertEquals(TransferFunctionBlock.Type.LEAD_LAG, block.getType());
    assertEquals(2.5, block.getGain(), 1e-10);
    assertEquals(30.0, block.getLagTime(), 1e-10);
    assertEquals(10.0, block.getLeadTime(), 1e-10);
    assertEquals(15.0, block.getLagTime2(), 1e-10);
    assertEquals(4.0, block.getDeadTime(), 1e-10);
    assertEquals(5.0, block.getInputBias(), 1e-10);
    assertEquals(50.0, block.getOutputBias(), 1e-10);
  }
}

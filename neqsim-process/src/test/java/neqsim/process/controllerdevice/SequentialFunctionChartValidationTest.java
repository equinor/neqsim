package neqsim.process.controllerdevice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import neqsim.process.controllerdevice.SequentialFunctionChart.SfcStep;
import org.junit.jupiter.api.Test;

/**
 * Regression tests for exact, declared SFC transition endpoints.
 *
 * @author NeqSim
 * @version 1.0
 */
class SequentialFunctionChartValidationTest {
  /** A timed compressor start sequence must not start with a misspelled target. */
  @Test
  void rejectsUnknownTargetBeforeAnyActions() {
    List<String> actions = new ArrayList<>();
    SequentialFunctionChart chart = startupChart("Hold", actions);
    assertEquals(Arrays.asList("transition from purge to unknown step Hold"), chart.validate());
    IllegalStateException error = assertThrows(IllegalStateException.class, chart::start);
    assertTrue(error.getMessage().contains("purge"));
    assertTrue(error.getMessage().contains("Hold"));
    assertFalse(chart.isRunning());
    assertNull(chart.getActiveStepName());
    chart.runStep(600.0);
    assertTrue(actions.isEmpty());
    assertTrue(chart.getEventHistory().isEmpty());
    assertEquals(0.0, chart.getTotalElapsedTime());
    assertEquals(0.0, chart.getElapsedTimeInStep());
  }

  /** Unknown source and target, including null endpoints, are all diagnosed. */
  @Test
  void validatesAllEndpointsWithoutEvaluatingGuards() {
    SequentialFunctionChart chart = new SequentialFunctionChart("invalid");
    chart.addStep(new SfcStep("idle"));
    AtomicInteger guardCalls = new AtomicInteger();
    chart.addTransition("Idle", "Run", () -> guardCalls.incrementAndGet() > 0);
    chart.addTimedTransition(null, "idle", 1.0);
    chart.addTimedTransition("idle", null, 1.0);
    assertEquals(
        Arrays.asList("transition from unknown step Idle to Run", "transition from Idle to unknown step Run",
            "transition from unknown step null to idle", "transition from idle to unknown step null"),
        chart.validate());
    assertThrows(IllegalStateException.class, chart::start);
    assertEquals(0, guardCalls.get());
    assertFalse(chart.isRunning());
  }

  /** Construction in any order and the reported 30/90/105 s step changes remain supported. */
  @Test
  void validForwardDeclaredSequenceKeepsTimesAndActions() {
    List<String> actions = new ArrayList<>();
    SequentialFunctionChart chart = startupChart("hold", actions);
    assertTrue(chart.validate().isEmpty());
    chart.start();
    for (int t = 5; t <= 600; t += 5) {
      chart.runStep(5.0);
      String expected = t < 30 ? "idle" : t < 90 ? "purge" : t < 105 ? "hold" : "running";
      assertEquals(expected, chart.getActiveStepName(), "at simulation time " + t);
      assertTrue(chart.isRunning());
    }
    assertEquals(Arrays.asList("enter idle", "exit idle", "enter purge", "exit purge", "enter hold", "exit hold",
        "enter running"), actions);
    assertEquals(4, chart.getEventHistory().size());
    assertEquals(600.0, chart.getTotalElapsedTime());
    assertEquals(495.0, chart.getElapsedTimeInStep());
  }

  /** Late edits to a running chart cannot install an invalid edge or execute its guard. */
  @Test
  void runningChartRejectsInvalidNewEdgesAtomically() {
    SequentialFunctionChart chart = new SequentialFunctionChart("late edit");
    SfcStep idle = new SfcStep("idle");
    AtomicInteger exits = new AtomicInteger();
    idle.setExitAction(exits::incrementAndGet);
    chart.addStep(idle);
    chart.addStep(new SfcStep("running"));
    chart.start();
    chart.runStep(5.0);
    AtomicInteger guardCalls = new AtomicInteger();
    assertThrows(IllegalArgumentException.class,
        () -> chart.addTransition("idle", "Running", () -> guardCalls.incrementAndGet() > 0));
    assertThrows(IllegalArgumentException.class, () -> chart.addTimedTransition("Idle", "running", 0.0));
    assertTrue(chart.validate().isEmpty());
    assertEquals("idle", chart.getActiveStepName());
    assertEquals(5.0, chart.getElapsedTimeInStep());
    assertEquals(1, chart.getEventHistory().size());
    assertEquals(0, guardCalls.get());
    assertEquals(0, exits.get());
    chart.addTimedTransition("idle", "running", 10.0);
    chart.runStep(5.0);
    assertEquals("running", chart.getActiveStepName());
    assertEquals(1, exits.get());
    assertEquals(0, guardCalls.get());
    assertTrue(chart.isRunning());
  }

  /** A declared forward endpoint can be added after a failed start and used on retry. */
  @Test
  void failedStartCanBeRetriedAfterDefiningMissingStep() {
    SequentialFunctionChart chart = new SequentialFunctionChart("retry");
    chart.addStep(new SfcStep("a"));
    chart.addTimedTransition("a", "b", 2.0);
    assertThrows(IllegalStateException.class, chart::start);
    chart.addStep(new SfcStep("b"));
    chart.start();
    chart.runStep(2.0);
    assertEquals("b", chart.getActiveStepName());
    assertEquals(2.0, chart.getTotalElapsedTime());
    assertEquals(0.0, chart.getElapsedTimeInStep());
  }

  /**
   * Builds the report's compressor-start sequence with forward-declared transitions.
   *
   * @param hold step name used by the purge transition
   * @param actions event capture for entry and exit actions
   * @return assembled chart
   */
  private SequentialFunctionChart startupChart(String hold, List<String> actions) {
    SequentialFunctionChart chart = new SequentialFunctionChart("compressor start");
    chart.addTimedTransition("idle", "purge", 30.0);
    chart.addTimedTransition("purge", hold, 60.0);
    chart.addTimedTransition("hold", "running", 15.0);
    for (String name : Arrays.asList("idle", "purge", "hold", "running")) {
      SfcStep step = new SfcStep(name);
      step.setEntryAction(() -> actions.add("enter " + name));
      step.setExitAction(() -> actions.add("exit " + name));
      chart.addStep(step);
    }
    return chart;
  }
}

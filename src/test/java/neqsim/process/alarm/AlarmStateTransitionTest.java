package neqsim.process.alarm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Checks one alarm holder using the margin limits and two-second scans from NeqSim-Colab PR 577.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class AlarmStateTransitionTest {
  private static final String TAG = "margin";

  /**
   * A sustained excursion replaces the acknowledged alarm only after the full delay.
   *
   * @param first first limit reached
   * @param second more severe limit on the same side
   * @param initial initial alarm level
   * @param severe escalated alarm level
   */
  @ParameterizedTest
  @CsvSource({"6, 4, LO, LOLO", "10, 12, HI, HIHI"})
  void escalatesAfterContinuousDelay(double first, double second, AlarmLevel initial, AlarmLevel severe) {
    AlarmConfig config = AlarmConfig.builder().lowLimit(6.0).lowLowLimit(4.0).highLimit(10.0).highHighLimit(12.0)
        .deadband(0.5).delay(6.0).build();
    AlarmState state = new AlarmState();
    for (int time = 2; time <= 6; time += 2) {
      state.evaluate(config, first, 2.0, time, TAG);
    }
    assertEquals(initial, state.getActiveLevel());
    state.acknowledge(TAG, 6.0);

    // An interrupted excursion cannot contribute to the next six-second delay.
    assertTrue(state.evaluate(config, second, 2.0, 8.0, TAG).isEmpty());
    assertTrue(state.evaluate(config, first, 2.0, 10.0, TAG).isEmpty());
    assertTrue(state.evaluate(config, second, 2.0, 12.0, TAG).isEmpty());
    assertTrue(state.evaluate(config, second, 2.0, 14.0, TAG).isEmpty());
    assertTrue(state.isAcknowledged());
    List<AlarmEvent> events = state.evaluate(config, second, 2.0, 16.0, TAG);
    assertEquals(severe, state.getActiveLevel());
    assertFalse(state.isAcknowledged());
    assertEquals(2, events.size());
    assertEquals(AlarmEventType.CLEARED, events.get(0).getType());
    assertEquals(initial, events.get(0).getLevel());
    assertEquals(AlarmEventType.ACTIVATED, events.get(1).getType());
    assertEquals(severe, events.get(1).getLevel());
    assertTrue(state.evaluate(config, second, 2.0, 18.0, TAG).isEmpty());
  }

  /** Recovery must clear the low-low deadband before the low alarm can replace it. */
  @Test
  void respectsLowLowDeadbandOnRecovery() {
    AlarmConfig config = AlarmConfig.builder().lowLimit(6.0).lowLowLimit(4.0).deadband(0.5).build();
    AlarmState state = new AlarmState();
    state.evaluate(config, 4.0, 2.0, 2.0, TAG);
    assertTrue(state.evaluate(config, 4.49, 2.0, 4.0, TAG).isEmpty());
    assertEquals(AlarmLevel.LOLO, state.getActiveLevel());
    state.evaluate(config, 4.5, 2.0, 6.0, TAG);
    assertEquals(AlarmLevel.LO, state.getActiveLevel());
    assertTrue(state.evaluate(config, 6.49, 2.0, 8.0, TAG).isEmpty());
    state.evaluate(config, 6.5, 2.0, 10.0, TAG);
    assertFalse(state.isActive());
  }
}

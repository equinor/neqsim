package neqsim.process.logic.voting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import neqsim.process.logic.hipps.HIPPSLogic;
import neqsim.process.logic.sis.Detector;
import neqsim.process.logic.sis.VotingLogic;

/**
 * Tests voting with lost sensors.
 *
 * @author ESOL
 */
class VotingEvaluatorTest {
  /**
   * Builds a digital vote from sensor states.
   *
   * @param pattern voting pattern
   * @param states one character per sensor: H high, N normal, F faulty
   * @return evaluator with the inputs added
   */
  private static VotingEvaluator<Boolean> vote(VotingPattern pattern, String states) {
    VotingEvaluator<Boolean> voting = new VotingEvaluator<>(pattern);
    for (char state : states.toCharArray()) {
      voting.addInput(state == 'H', state == 'F');
    }
    return voting;
  }

  /**
   * Evaluates the same sensor states with the HIPPS logic.
   *
   * @param pattern voting pattern
   * @param states one character per sensor: H high, N normal, F faulty
   * @param tripOnLostCapacity response to lost voting capacity
   * @return true if the HIPPS trips
   */
  private static boolean hippsTrips(VotingPattern pattern, String states, boolean tripOnLostCapacity) {
    HIPPSLogic hipps = new HIPPSLogic("HIPPS", VotingLogic.valueOf(pattern.name()));
    hipps.setTripOnLostVotingCapacity(tripOnLostCapacity);
    double[] pressures = new double[states.length()];
    for (int i = 0; i < pressures.length; i++) {
      Detector detector = new Detector("PT" + i, Detector.DetectorType.PRESSURE, Detector.AlarmLevel.HIGH_HIGH, 90.0,
          "bara");
      detector.setFaulty(states.charAt(i) == 'F');
      hipps.addPressureSensor(detector);
      pressures[i] = states.charAt(i) == 'H' ? 95.0 : 80.0;
    }
    hipps.update(pressures);
    return hipps.isTripped();
  }

  @ParameterizedTest
  @CsvSource({"ONE_OUT_OF_TWO, HF, true", "TWO_OUT_OF_THREE, HHF, true", "TWO_OUT_OF_THREE, HNF, false",
      "TWO_OUT_OF_THREE, HHN, true", "TWO_OUT_OF_FOUR, HHHF, true", "THREE_OUT_OF_FOUR, HHHF, true"})
  void faultySensorIsLeftOutOfTheVote(VotingPattern pattern, String states, boolean trip) {
    VotingEvaluator<Boolean> voting = vote(pattern, states);
    assertEquals(trip, voting.evaluateDigital());
    assertEquals(states.contains("F"), voting.isDegraded());
  }

  @Test
  void lostCapacityFollowsTheSetting() {
    VotingEvaluator<Boolean> voting = vote(VotingPattern.TWO_OUT_OF_THREE, "HFF");
    assertFalse(voting.evaluateDigital());
    voting.setTripOnLostVotingCapacity(true);
    assertTrue(voting.evaluateDigital());
    assertTrue(voting.isDegraded());
  }

  @ParameterizedTest
  @EnumSource(VotingPattern.class)
  void allCombinationsAgreeWithHippsLogic(VotingPattern pattern) {
    int sensors = pattern.getTotalSensors();
    for (int code = 0; code < Math.pow(3, sensors); code++) {
      StringBuilder states = new StringBuilder();
      for (int i = 0, rest = code; i < sensors; i++, rest /= 3) {
        states.append("HNF".charAt(rest % 3));
      }
      for (boolean tripOnLostCapacity : new boolean[] {false, true}) {
        VotingEvaluator<Boolean> voting = vote(pattern, states.toString());
        voting.setTripOnLostVotingCapacity(tripOnLostCapacity);
        assertEquals(hippsTrips(pattern, states.toString(), tripOnLostCapacity), voting.evaluateDigital(),
            pattern + " " + states);
      }
    }
  }

  @Test
  void wrongNumberOrTypeOfInputsIsRefused() {
    IllegalStateException missing = assertThrows(IllegalStateException.class,
        () -> vote(VotingPattern.TWO_OUT_OF_THREE, "HH").evaluateDigital());
    assertTrue(missing.getMessage().contains("needs 3 inputs, but 2"));
    VotingEvaluator<Double> analog = new VotingEvaluator<>(VotingPattern.ONE_OUT_OF_ONE);
    analog.addInput(95.0, false);
    assertThrows(IllegalStateException.class, analog::evaluateDigital);
  }

  @Test
  void valuesThatAreNotFiniteAreLeftOutOfAnalogVotes() {
    VotingEvaluator<Double> voting = new VotingEvaluator<>(VotingPattern.TWO_OUT_OF_THREE);
    voting.addInput(50.0, false);
    voting.addInput(51.0, false);
    voting.addInput(Double.NaN, false);
    assertEquals(50.5, voting.evaluateMedian(), 1e-12);
    assertEquals(50.5, voting.evaluateAverage(), 1e-12);
    assertThrows(IllegalStateException.class, voting::evaluateMidValue);
    assertEquals(1, voting.getFaultyInputCount());
    assertTrue(voting.isDegraded());
  }
}

package neqsim.process.logic.hipps;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.valve.HIPPSValve;
import neqsim.process.logic.LogicState;
import neqsim.process.logic.esd.ESDLogic;
import neqsim.process.logic.sis.Detector;
import neqsim.process.logic.sis.VotingLogic;

/**
 * Current-scan demand, degraded voting and measured final-element travel for a synthetic HIPPS.
 * 
 * @author NeqSim contributors
 * @version 1.0
 */
class HIPPSCommissioningTest {
  /**
   * Creates a three-channel pressure vote at 29 bara.
   * 
   * @return configured solver
   */
  private HIPPSLogic solver() {
    HIPPSLogic logic = new HIPPSLogic("HIPPS-101", VotingLogic.TWO_OUT_OF_THREE);
    for (String name : new String[] {"A", "B", "C"}) {
      logic.addPressureSensor(
          new Detector(name, Detector.DetectorType.PRESSURE, Detector.AlarmLevel.HIGH_HIGH, 29, "bara"));
    }
    return logic;
  }

  /** Sequential single-channel disturbances cannot combine into one vote, and escalation needs sustained demand. */
  @Test
  void evaluatesCurrentSamplesAndContinuousEscalation() {
    HIPPSLogic logic = solver();
    ESDLogic esd = new ESDLogic("ESD");
    logic.linkToEscalationLogic(esd, 2);
    logic.update(30, 26, 26);
    logic.update(26, 30, 26);
    assertFalse(logic.isTripped());
    logic.update(30, 30, 26);
    logic.execute(1.5);
    assertTrue(logic.isTripped());
    logic.update(26, 26, 26);
    logic.execute(3);
    assertFalse(logic.hasEscalated());
    logic.update(30, 30, 26);
    logic.execute(1.5);
    assertFalse(logic.hasEscalated());
    logic.execute(.5);
    assertTrue(logic.hasEscalated());
    assertTrue(esd.isActive());
  }

  /** Treat a bad and bypassed reading on one detector as a single unavailable channel. */
  @Test
  void separatesLossOfVotingCapacityFromProcessDemand() {
    HIPPSLogic logic = solver();
    logic.getPressureSensor(0).setBypass(true);
    logic.getPressureSensor(0).setFaulty(true);
    logic.update(Double.NaN, 26, 26);
    assertEquals(LogicState.IDLE, logic.getState());
    logic.update(Double.NaN, Double.POSITIVE_INFINITY, 26);
    assertEquals(LogicState.FAILED, logic.getState());
    assertFalse(logic.isTripped());
    logic.setTripOnLostVotingCapacity(true);
    logic.update(Double.NaN, Double.POSITIVE_INFINITY, 26);
    assertTrue(logic.isTripped());
    assertFalse(logic.reset());
    logic.getPressureSensor(0).setBypass(false);
    logic.getPressureSensor(0).setFaulty(false);
    logic.update(26, 26, 26);
    assertTrue(logic.reset());
  }

  /** Each actuator owns its travel; a safety trip interrupts a partial stroke and survives a reopen command. */
  @Test
  void tripsTwoActuatorsAndRequiresSeparateRestart() {
    HIPPSLogic logic = solver();
    HIPPSValve first = new HIPPSValve("XV-1");
    HIPPSValve second = new HIPPSValve("XV-2");
    first.setCalculateSteadyState(false);
    second.setCalculateSteadyState(false);
    logic.setIsolationValve(first);
    logic.addIsolationValve(second);
    logic.setValveClosureTime(2);
    second.setClosureTime(4);
    first.performPartialStrokeTest(.15);
    logic.update(30, 30, 26);
    assertFalse(first.isPartialStrokeTestActive());
    assertEquals(100, first.getPercentValveOpening(), 0);
    assertEquals(0, first.getTargetPercentValveOpening(), 0);
    assertThrows(IllegalStateException.class, () -> first.performPartialStrokeTest(.15));
    first.setTargetPercentValveOpening(100);
    first.setPercentValveOpening(100);
    first.runController(1, UUID.randomUUID());
    second.runController(1, UUID.randomUUID());
    assertEquals(50, first.getPercentValveOpening(), 0);
    assertEquals(75, second.getPercentValveOpening(), 0);
    assertFalse(logic.reset());
    first.runController(3, UUID.randomUUID());
    second.runController(3, UUID.randomUUID());
    logic.update(26, 26, 26);
    assertTrue(logic.reset());
    assertEquals(0, first.getPercentValveOpening(), 0);
    assertEquals(0, second.getTargetPercentValveOpening(), 0);
    assertFalse(second.hasTripped());
  }

  /** A single short voted spike clears, while a continuous vote trips at the qualifying scan. */
  @Test
  void confirmsContinuousVoteBeforeStartingEscalation() {
    HIPPSLogic logic = solver();
    ESDLogic esd = new ESDLogic("ESD");
    logic.setDemandConfirmationTime(2.0);
    logic.linkToEscalationLogic(esd, 1.0);

    logic.update(30, 30, 26);
    assertTrue(logic.isActive(), "An active-only scheduler must advance confirmation");
    logic.execute(1.0);
    assertFalse(logic.isTripped());
    logic.update(26, 26, 26);
    assertFalse(logic.isActive());

    logic.update(30, 26, 30);
    logic.execute(0.75);
    logic.update(30, 30, 26);
    logic.execute(1.0);
    assertFalse(logic.isTripped());
    logic.execute(0.25);
    assertTrue(logic.isTripped());
    assertFalse(esd.isActive(), "Pre-trip confirmation must not count toward escalation");
    assertEquals(0.0, logic.getTimeSinceTrip(), 0.0);
    logic.execute(1.0);
    assertTrue(esd.isActive());
  }

  /** Decimal timesteps that add to the configured duration trip on that scan. */
  @Test
  void decimalIntervalsDoNotDelayConfirmationAnExtraScan() {
    HIPPSLogic logic = solver();
    logic.setDemandConfirmationTime(1.0);
    logic.update(30, 30, 26);
    for (int i = 0; i < 9; i++) {
      logic.execute(0.1);
      assertFalse(logic.isTripped());
    }
    logic.execute(0.1);
    assertTrue(logic.isTripped());
  }

  /** An override clears pending time, and configured quorum-loss isolation is immediate. */
  @Test
  void confirmationPreservesOverrideAndImmediateQuorumLossTrip() {
    HIPPSLogic logic = solver();
    assertThrows(IllegalArgumentException.class, () -> logic.setDemandConfirmationTime(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> logic.setDemandConfirmationTime(-1.0));
    logic.setDemandConfirmationTime(2.0);
    logic.update(30, 30, 30);
    assertThrows(IllegalArgumentException.class, () -> logic.execute(-1.0));
    logic.execute(1.5);
    logic.setOverride(true);
    logic.execute(3.0);
    assertFalse(logic.isTripped());
    logic.setOverride(false);
    logic.update(30, 30, 26);
    logic.execute(0.5);
    assertFalse(logic.isTripped());
    logic.setTripOnLostVotingCapacity(true);
    logic.update(Double.NaN, Double.NaN, 26);
    assertTrue(logic.isTripped());
    assertEquals(LogicState.FAILED, logic.getState());
  }

  /** Checks pressure in absolute units and verifies explicit normal-envelope admission. */
  @Test
  void validatesPressureSetpointsAndNormalOperatingEnvelope() {
    assertThrows(IllegalArgumentException.class,
        () -> new Detector("invalid", Detector.DetectorType.PRESSURE, Detector.AlarmLevel.HIGH_HIGH, -10, "bara"));
    Detector gauge =
        new Detector("vacuum", Detector.DetectorType.PRESSURE, Detector.AlarmLevel.HIGH_HIGH, -0.1, "barg");
    assertThrows(IllegalArgumentException.class, () -> gauge.setSetpoint(Double.POSITIVE_INFINITY));
    assertEquals(-0.1, gauge.getSetpoint(), 0.0);

    HIPPSLogic logic = solver();
    assertDoesNotThrow(() -> logic.validateOperatingPressure(2.8, "MPa"));
    IllegalArgumentException failure =
        assertThrows(IllegalArgumentException.class, () -> logic.validateOperatingPressure(30.0, "bara"));
    assertTrue(failure.getMessage().contains("detector A"));
    assertThrows(IllegalArgumentException.class, () -> logic.validateOperatingPressure(29.0, "bara"));
    assertFalse(logic.isTripped());
  }
}

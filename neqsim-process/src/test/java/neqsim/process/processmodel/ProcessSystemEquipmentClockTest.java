package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.dynamics.TransientStepTransaction;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.CheckValve;
import neqsim.process.equipment.valve.SafetyReliefValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks that the clock of each unit follows the clock of the process in dynamic runs (EvenSol/NeqSim-Colab#1119). All
 * data are invented.
 *
 * @author NeqSim
 * @version 1.0
 */
class ProcessSystemEquipmentClockTest extends neqsim.NeqSimTest {
  private static final double CLOCK_TOLERANCE = 1.0e-9;

  /** Feed, inlet valve, separator and two product valves, all in dynamic mode except the feed. */
  private static final class Plant {
    private final ProcessSystem process = new ProcessSystem("clock plant");
    private final ThrottlingValve inletValve;
    private final Separator separator;
    private final ThrottlingValve gasValve;

    /**
     * Builds and solves the plant.
     *
     * @param threePhase true for a three-phase separator
     */
    Plant(boolean threePhase) {
      Stream feed = new Stream("feed", fluid(30.0));
      feed.setFlowRate(5000.0, "kg/hr");
      inletValve = new ThrottlingValve("inlet valve", feed);
      inletValve.setOutletPressure(20.0);
      separator = threePhase ? new ThreePhaseSeparator("separator", inletValve.getOutletStream())
          : new Separator("separator", inletValve.getOutletStream());
      separator.setInternalDiameter(1.0);
      separator.setSeparatorLength(4.0);
      separator.setLiquidLevel(0.5);
      gasValve = new ThrottlingValve("gas valve", separator.getGasOutStream());
      gasValve.setOutletPressure(10.0);
      ThrottlingValve liquidValve = new ThrottlingValve("liquid valve", separator.getLiquidOutStream());
      liquidValve.setOutletPressure(10.0);
      process.add(feed);
      process.add(inletValve);
      process.add(separator);
      process.add(gasValve);
      process.add(liquidValve);
      process.run();
      inletValve.setCalculateSteadyState(false);
      separator.setCalculateSteadyState(false);
      gasValve.setCalculateSteadyState(false);
      liquidValve.setCalculateSteadyState(false);
    }

    /**
     * Checks all unit clocks.
     *
     * @param expected time in seconds
     */
    void assertClocks(double expected) {
      assertEquals(expected, process.getTime(), CLOCK_TOLERANCE);
      for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
        assertEquals(expected, unit.getTime(), CLOCK_TOLERANCE, unit.getName());
      }
    }
  }

  /** Unit that fails in a dynamic step on request. */
  private static final class FailingUnit extends ProcessEquipmentBaseClass {
    private static final long serialVersionUID = 1L;
    private boolean fail;

    /** Creates the unit. */
    FailingUnit() {
      super("failing unit");
    }

    /** {@inheritDoc} */
    @Override
    public void run(UUID id) {
      if (fail) {
        throw new IllegalStateException("requested failure");
      }
      setCalculationIdentifier(id);
    }
  }

  /**
   * Makes a gas and condensate fluid.
   *
   * @param pressure pressure in bara
   * @return fluid at 25 C
   */
  private static SystemSrkEos fluid(double pressure) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, pressure);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("n-heptane", 0.2);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Makes a solved stream.
   *
   * @param pressure pressure in bara
   * @return stream with 1000 kg/hr
   */
  private static Stream stream(double pressure) {
    Stream stream = new Stream("inlet", fluid(pressure));
    stream.setFlowRate(1000.0, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Checks one integration step for each call.
   *
   * @param threePhase true for a three-phase separator
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void explicitStepsAdvanceAllClocks(boolean threePhase) {
    Plant plant = new Plant(threePhase);
    plant.process.setAutomaticTransientSubstepping(false);
    for (int step = 0; step < 4; step++) {
      plant.process.runTransient(0.25, UUID.randomUUID());
    }
    plant.assertClocks(1.0);
  }

  /** The call without arguments divides the step, and all sub-steps together give the time of the step. */
  @Test
  void automaticSubstepsAdvanceAllClocks() {
    Plant plant = new Plant(false);
    plant.process.setMaxTransientSubstep(0.3);
    plant.process.setTimeStep(1.0);
    plant.process.runTransient();
    plant.process.runTransient();
    assertTrue(plant.process.getLastTransientSubstepCount() > 1);
    plant.assertClocks(2.0);
  }

  /** The semi-implicit method calculates an algebraic valve twice, which counted its time twice. */
  @Test
  void semiImplicitStepCountsTimeOnce() {
    Plant plant = new Plant(false);
    plant.process.setAutomaticTransientSubstepping(false);
    plant.process.setIntegrationMethod(ProcessSystem.IntegrationMethod.SEMI_IMPLICIT);
    plant.gasValve.setCalculateSteadyState(true);
    plant.process.runTransient(0.5, UUID.randomUUID());
    plant.assertClocks(0.5);
  }

  /** Parallel calculation gives the same clocks. */
  @Test
  void parallelStepsAdvanceAllClocks() {
    Plant plant = new Plant(false);
    plant.process.setParallelTransientEnabled(true);
    try {
      plant.process.runTransient(0.5, UUID.randomUUID());
      plant.assertClocks(0.5);
    } finally {
      plant.process.setParallelTransientEnabled(false);
    }
  }

  /** A locked unit keeps its state, and time still passes for it. */
  @Test
  void lockedUnitKeepsProcessTime() {
    Plant plant = new Plant(false);
    plant.process.setAutomaticTransientSubstepping(false);
    plant.gasValve.setLockedInactive(true);
    plant.process.runTransient(0.5, UUID.randomUUID());
    plant.assertClocks(0.5);
  }

  /** A time that the user gave a unit before the run is kept as an offset. */
  @Test
  void userOffsetIsKept() {
    Plant plant = new Plant(false);
    plant.inletValve.setTime(100.0);
    plant.process.runTransient(0.5, UUID.randomUUID());
    assertEquals(100.5, plant.inletValve.getTime(), CLOCK_TOLERANCE);
    assertEquals(0.5, plant.separator.getTime(), CLOCK_TOLERANCE);
  }

  /** A repeated identifier is a new evaluation of one step, so each unit follows its own rule as before. */
  @Test
  void repeatedIdentifierLeavesClocksToTheUnits() {
    Plant plant = new Plant(false);
    plant.process.setAutomaticTransientSubstepping(false);
    plant.gasValve.setPhysicalStepIdempotencyEnabled(true);
    UUID id = UUID.randomUUID();
    plant.process.runTransient(0.5, id);
    plant.process.runTransient(0.5, id);
    assertEquals(0.5, plant.gasValve.getTime(), CLOCK_TOLERANCE);
    assertEquals(1.0, plant.separator.getTime(), CLOCK_TOLERANCE);
    plant.process.runTransient(0.5, UUID.randomUUID());
    assertEquals(1.0, plant.gasValve.getTime(), CLOCK_TOLERANCE);
  }

  /** A rolled back step leaves no time in any unit, and the retry counts once. */
  @Test
  void rollbackAndRetryCountTimeOnce() {
    Plant plant = new Plant(false);
    plant.process.runTransientTransactional(0.5, UUID.randomUUID());
    plant.assertClocks(0.5);
    try (TransientStepTransaction transaction = plant.process.beginTransientStepTransaction()) {
      plant.process.runTransient(0.5, UUID.randomUUID());
      plant.assertClocks(1.0);
      transaction.rollback();
    }
    plant.assertClocks(0.5);
    plant.process.runTransientTransactional(0.5, UUID.randomUUID());
    plant.assertClocks(1.0);
  }

  /** A failed ordinary step is not rolled back: this is the documented difference from the transactional call. */
  @Test
  void failedOrdinaryStepDoesNotAdvanceLaterUnits() {
    Plant plant = new Plant(false);
    FailingUnit failing = new FailingUnit();
    plant.process.add(failing);
    plant.process.setAutomaticTransientSubstepping(false);
    plant.process.runTransient(0.5, UUID.randomUUID());
    plant.assertClocks(0.5);
    failing.fail = true;
    UUID id = UUID.randomUUID();
    assertThrows(IllegalStateException.class, () -> plant.process.runTransient(0.5, id));
    assertEquals(1.0, plant.process.getTime(), CLOCK_TOLERANCE);
    assertEquals(1.0, plant.separator.getTime(), CLOCK_TOLERANCE);
    assertEquals(0.5, failing.getTime(), CLOCK_TOLERANCE);
  }

  /** Valves that are run without a process count their time once, with and without flow. */
  @Test
  void valveAloneCountsTimeOnce() {
    ThrottlingValve valve = new ThrottlingValve("valve", stream(30.0));
    valve.setOutletPressure(20.0);
    valve.run();
    valve.setCalculateSteadyState(false);
    valve.runTransient(0.5, UUID.randomUUID());
    assertEquals(0.5, valve.getTime(), CLOCK_TOLERANCE);
    valve.setPercentValveOpening(0.0);
    valve.runTransient(0.5, UUID.randomUUID());
    assertEquals(0.0, valve.getOutletStream().getFlowRate("kg/hr"), 1.0e-9);
    assertEquals(1.0, valve.getTime(), CLOCK_TOLERANCE);
    valve.setPhysicalStepIdempotencyEnabled(true);
    UUID id = UUID.randomUUID();
    valve.runTransient(0.5, id);
    valve.runTransient(0.5, id);
    assertEquals(1.5, valve.getTime(), CLOCK_TOLERANCE);
  }

  /** A relief valve owns its clock, so the time of its parent class must not be added. */
  @Test
  void reliefValveAloneCountsTimeOnce() {
    SafetyReliefValve valve = new SafetyReliefValve("relief valve", stream(30.0));
    valve.setOutletPressure(20.0);
    valve.run();
    valve.setCalculateSteadyState(false);
    UUID id = UUID.randomUUID();
    valve.runTransient(0.5, id);
    valve.runTransient(0.5, id);
    assertEquals(0.5, valve.getTime(), CLOCK_TOLERANCE);
    valve.runTransient(0.5, UUID.randomUUID());
    assertEquals(1.0, valve.getTime(), CLOCK_TOLERANCE);
  }

  /** A closed check valve passes time as an open one does. */
  @Test
  void closedCheckValveAloneCountsTime() {
    CheckValve valve = new CheckValve("check valve", stream(30.0));
    valve.setOutletPressure(20.0);
    valve.run();
    valve.setCalculateSteadyState(false);
    valve.runTransient(0.5, UUID.randomUUID());
    valve.getOutletStream().setPressure(40.0, "bara");
    valve.runTransient(0.5, UUID.randomUUID());
    assertEquals(0.0, valve.getOutletStream().getFlowRate("kg/hr"), 1.0e-9);
    assertEquals(1.0, valve.getTime(), CLOCK_TOLERANCE);
  }

  /** The energy balance of the separator records the real clock of the vessel. */
  @Test
  void separatorEnergyReportHasVesselTime() {
    Plant plant = new Plant(false);
    plant.separator.setTransientEnergyBalanceTrackingEnabled(true);
    plant.process.setAutomaticTransientSubstepping(false);
    plant.process.runTransient(0.25, UUID.randomUUID());
    plant.process.runTransient(0.25, UUID.randomUUID());
    var report = plant.separator.getLastTransientEnergyBalanceReport();
    assertEquals(0.5, report.getNativeEquipmentTimeSeconds(), CLOCK_TOLERANCE);
    assertEquals(0.5, report.getElapsedTimeSeconds(), CLOCK_TOLERANCE);
  }
}

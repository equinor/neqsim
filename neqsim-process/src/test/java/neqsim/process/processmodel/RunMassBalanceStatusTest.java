package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.util.TearStreamDiagnostics;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests the unit mass balances of {@link RunStatus} and the tear streams of {@link RunDiagnostics}
 * (EvenSol/NeqSim-Colab#603 and #608).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class RunMassBalanceStatusTest {

  /** A valve that solves normally and then loses its outlet flow, as a unit bypassed on a stale state does. */
  private static final class LeakingValve extends ThrottlingValve {
    private static final long serialVersionUID = 1000L;
    private final boolean bypassed;

    /**
     * Creates the valve.
     *
     * @param name the unit name
     * @param inlet the inlet stream
     * @param bypassed true to leave the unit inactive
     */
    LeakingValve(String name, Stream inlet, boolean bypassed) {
      super(name, inlet);
      this.bypassed = bypassed;
    }

    /** {@inheritDoc} */
    @Override
    public void run(UUID id) {
      super.run(id);
      getOutletStream().getFluid().setTotalFlowRate(1.0e-20, "kg/hr");
      isActive(!bypassed);
    }
  }

  /**
   * Creates a rich gas feed.
   *
   * @return the feed at 1000 kg/hr
   */
  private static Stream feed() {
    SystemInterface fluid = new SystemSrkEos(300.0, 50.0);
    fluid.addComponent("methane", 0.80);
    fluid.addComponent("n-heptane", 0.20);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    return feed;
  }

  /**
   * Builds a flash train where the liquid of the second separator returns to the first.
   *
   * @param pumped true to return the liquid at feed pressure
   * @return the process and its recycle named "return"
   */
  private static ProcessSystem recycleProcess(boolean pumped) {
    Stream feed = feed();
    Stream tear = new Stream("tear", feed.getFluid().clone());
    tear.setFlowRate(1.0, "kg/hr");
    Mixer mixer = new Mixer("mixer");
    mixer.addStream(feed);
    mixer.addStream(tear);
    Separator first = new Separator("first", mixer.getOutletStream());
    ThrottlingValve valve = new ThrottlingValve("valve", first.getGasOutStream());
    valve.setOutletPressure(20.0);
    Separator second = new Separator("second", valve.getOutletStream());
    Recycle recycle = new Recycle("return");
    Pump pump = new Pump("return pump", second.getLiquidOutStream());
    pump.setOutletPressure(50.0);
    recycle.addStream(pumped ? pump.getOutletStream() : second.getLiquidOutStream());
    recycle.setOutletStream(tear);
    recycle.setTolerance(1.0e-3);
    ProcessSystem process = new ProcessSystem("recycle process");
    process.add(feed);
    process.add(tear);
    process.add(mixer);
    process.add(first);
    process.add(valve);
    process.add(second);
    if (pumped) {
      process.add(pump);
    }
    process.add(recycle);
    return process;
  }

  /**
   * Verifies that a unit that loses its flow is reported although the run succeeds and converges.
   */
  @Test
  void testUnitWithoutOutflowIsReported() {
    for (boolean bypassed : new boolean[] {true, false}) {
      Stream feed = feed();
      ProcessSystem process = new ProcessSystem("leak");
      process.add(feed);
      LeakingValve valve = new LeakingValve("leak valve", feed, bypassed);
      valve.setOutletPressure(20.0);
      process.add(valve);
      process.run();

      RunStatus status = process.getRunStatus();
      assertTrue(status.isSuccess());
      assertFalse(status.isMassBalanceClosed());
      assertEquals(1, status.getMassImbalances().size());
      UnitMassImbalance imbalance = status.getMassImbalances().get(0);
      assertEquals("leak valve", imbalance.getUnitName());
      assertEquals(1000.0, imbalance.getInletFlow(), 0.01);
      assertEquals(-100.0, imbalance.getPercentError(), 0.01);
      assertEquals(bypassed, imbalance.isBypassed());

      ProcessModel plant = new ProcessModel();
      plant.add("area", process);
      assertEquals("area", plant.getRunStatus().getMassImbalances().get(0).getAreaName());
      JsonObject json = JsonParser.parseString(plant.getRunStatusJson()).getAsJsonObject();
      assertFalse(json.get("massBalanceClosed").getAsBoolean());
      assertEquals(1, json.getAsJsonArray("massImbalances").size());
    }
  }

  /**
   * Verifies that a unit locked inactive by the user is not reported and that the record is cleared by a new run.
   */
  @Test
  void testLockedUnitAndNextRun() {
    Stream feed = feed();
    ProcessSystem process = new ProcessSystem("leak");
    process.add(feed);
    LeakingValve valve = new LeakingValve("leak valve", feed, true);
    valve.setOutletPressure(20.0);
    process.add(valve);
    process.run();
    assertFalse(process.getRunStatus().isMassBalanceClosed());

    valve.setLockedInactive(true);
    process.run();
    assertTrue(process.getRunStatus().isMassBalanceClosed());
  }

  /**
   * Verifies that a converged recycle closes and that its residual history is available after the run.
   */
  @Test
  void testTearStreamHistory() {
    ProcessSystem process = recycleProcess(true);
    process.run();

    assertTrue(process.getRunStatus().isMassBalanceClosed(), process.getRunStatusJson());
    List<TearStreamDiagnostics> tears = process.getLastRunDiagnostics().getTearStreams();
    assertEquals(1, tears.size());
    TearStreamDiagnostics tear = tears.get(0);
    assertEquals("return", tear.getName());
    assertTrue(tear.isSolved());
    assertNotNull(tear.getLimitingVariable());
    assertTrue(tear.getIterationCount() > 1);
    assertEquals(tear.getIterationCount(), tear.getIterations().size());
    TearStreamDiagnostics.Iteration first = tear.getIterations().get(0);
    TearStreamDiagnostics.Iteration last = tear.getIterations().get(tear.getIterations().size() - 1);
    assertEquals(1, first.getNumber());
    assertTrue(last.getFlowResidual() < first.getFlowResidual());
    Recycle recycle = (Recycle) process.getUnit("return");
    assertEquals(recycle.getErrorFlow(), last.getFlowResidual(), 0.0);
    assertEquals(recycle.getOutletStream().getFlowRate("kg/hr"), last.getMassFlow(), 1.0e-9);

    JsonObject json = JsonParser.parseString(process.getLastRunDiagnostics().toJson()).getAsJsonObject();
    JsonObject tearJson = json.getAsJsonArray("tearStreams").get(0).getAsJsonObject();
    assertEquals(tear.getLimitingVariable(), tearJson.get("limitingVariable").getAsString());
    assertEquals(tear.getIterationCount(), tearJson.getAsJsonArray("iterations").size());
  }

  /**
   * Verifies that the history holds only the last solve.
   */
  @Test
  void testTearStreamHistoryIsClearedBetweenSolves() {
    ProcessSystem process = recycleProcess(true);
    process.run();
    process.run();

    TearStreamDiagnostics tear = process.getLastRunDiagnostics().getTearStreams().get(0);
    int firstNumber = tear.getIterations().get(0).getNumber();
    assertEquals(tear.getIterationCount(), firstNumber + tear.getIterations().size() - 1);
  }

  /**
   * Verifies that a return stream that collapses is not accepted in the same pass.
   *
   * <p>
   * An unpumped return lowers the mixer pressure, and then no liquid forms. Without return flow the liquid forms again,
   * so this flowsheet has no steady state. The pass where the return drops to zero used to be reported as converged
   * while the mixer still carried the old return flow.
   * </p>
   */
  @Test
  void testCollapsedRecycleIsNotReportedAsConverged() {
    ProcessSystem process = recycleProcess(false);
    process.run();

    assertFalse(process.getRunStatus().isConverged(), process.getRunStatusJson());
    assertFalse(process.getRunStatus().isMassBalanceClosed());
  }

  /**
   * Verifies that a return stream that stays empty converges after one confirming pass.
   */
  @Test
  void testRecycleThatRunsDryConverges() {
    ProcessSystem process = recycleProcess(true);
    ((ThrottlingValve) process.getUnit("valve")).setOutletPressure(49.999);
    ((Stream) process.getUnit("feed")).setTemperature(420.0, "K");
    process.run();

    assertEquals(0.0, ((Recycle) process.getUnit("return")).getOutletStream().getFlowRate("kg/hr"), 1.0e-6);
    assertTrue(process.getRunStatus().isConverged(), process.getRunStatusJson());
    assertTrue(process.getRunStatus().isMassBalanceClosed(), process.getRunStatusJson());
  }
}

package neqsim.process.equipment.valve;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.measurementdevice.LevelTransmitter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests of the fast enthalpy flash of the transient throttling valve.
 *
 * @author NeqSim
 * @version 1.0
 */
public class ThrottlingValveFastEnthalpyFlashTest {
  /** Names of the valves of the test process. */
  private static final String[] VALVES = {"inlet valve", "liquid valve", "gas valve"};

  /**
   * Build a separator with inlet, liquid and gas valves and level control, and run it through two feed steps.
   *
   * @param fast true to enable the fast enthalpy flash on all valves
   * @param withWater true to add water to the feed, which the kernel does not support
   * @param steps number of one-second transient steps
   * @return the process after the transient
   */
  private static ProcessSystem runProcess(boolean fast, boolean withWater, int steps) {
    SystemInterface fluid = new SystemSrkEos(273.15 + 40.0, 60.0);
    fluid.addComponent("nitrogen", 0.5);
    fluid.addComponent("CO2", 2.0);
    fluid.addComponent("methane", 70.0);
    fluid.addComponent("ethane", 8.0);
    fluid.addComponent("propane", 5.0);
    fluid.addComponent("n-butane", 3.0);
    fluid.addComponent("n-pentane", 2.5);
    fluid.addComponent("n-heptane", 5.0);
    fluid.addComponent("nC10", 4.0);
    if (withWater) {
      fluid.addComponent("water", 3.0);
    }
    fluid.setMixingRule(2);
    if (withWater) {
      fluid.setMultiPhaseCheck(true);
    }

    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(20000.0, "kg/hr");
    feed.setPressure(60.0, "bara");
    feed.setTemperature(40.0, "C");

    ThrottlingValve inletValve = new ThrottlingValve(VALVES[0], feed);
    inletValve.setOutletPressure(30.0);
    inletValve.setPercentValveOpening(50);
    inletValve.setCalculateSteadyState(false);

    Separator separator = new Separator("separator");
    separator.addStream(inletValve.getOutletStream());
    separator.setCalculateSteadyState(false);
    separator.setSeparatorLength(6.0);
    separator.setInternalDiameter(2.0);
    separator.setLiquidLevel(0.5);

    ThrottlingValve liquidValve = new ThrottlingValve(VALVES[1], separator.getLiquidOutStream());
    liquidValve.setOutletPressure(5.0);
    liquidValve.setPercentValveOpening(50);
    liquidValve.setCalculateSteadyState(false);
    liquidValve.setMinimumValveOpening(1.0);

    ThrottlingValve gasValve = new ThrottlingValve(VALVES[2], separator.getGasOutStream());
    gasValve.setOutletPressure(10.0);
    gasValve.setPercentValveOpening(50);
    gasValve.setCalculateSteadyState(false);

    LevelTransmitter level = new LevelTransmitter("level", separator);
    level.setMaximumValue(0.8);
    level.setMinimumValue(0.2);
    ControllerDeviceInterface levelController = new ControllerDeviceBaseClass();
    levelController.setReverseActing(false);
    levelController.setTransmitter(level);
    levelController.setControllerSetPoint(0.45);
    levelController.setControllerParameters(2.0, 500.0, 0.0);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(inletValve);
    process.add(separator);
    process.add(liquidValve);
    process.add(gasValve);
    process.add(level);
    liquidValve.setController(levelController);
    inletValve.setFastEnthalpyFlashEnabled(fast);
    liquidValve.setFastEnthalpyFlashEnabled(fast);
    gasValve.setFastEnthalpyFlashEnabled(fast);
    process.run();
    process.setTimeStep(1.0);
    for (int step = 0; step < steps; step++) {
      if (step == steps / 5) {
        feed.setFlowRate(24000.0, "kg/hr");
      } else if (step == 3 * steps / 5) {
        feed.setFlowRate(17000.0, "kg/hr");
      }
      process.runTransient();
    }
    return process;
  }

  /**
   * Assert that two numbers agree within a relative tolerance.
   *
   * @param expected the reference value
   * @param actual the value to check
   * @param relative the relative tolerance
   * @param what description used in the failure message
   */
  private static void assertRelative(double expected, double actual, double relative, String what) {
    assertEquals(expected, actual, relative * Math.max(1.0, Math.abs(expected)), what);
  }

  /**
   * The fast enthalpy flash gives the same transient as the ordinary pressure-enthalpy flash.
   */
  @Test
  public void testSameTransientAsOrdinaryFlash() {
    ProcessSystem ordinary = runProcess(false, false, 150);
    ProcessSystem fast = runProcess(true, false, 150);
    for (String name : VALVES) {
      ThrottlingValve reference = (ThrottlingValve) ordinary.getUnit(name);
      ThrottlingValve valve = (ThrottlingValve) fast.getUnit(name);
      assertEquals("disabled", reference.getFastEnthalpyFlashStatus());
      assertTrue(valve.getFastEnthalpyFlashStatus().startsWith("fast enthalpy flash"),
          name + ": " + valve.getFastEnthalpyFlashStatus());
      SystemInterface expected = reference.getOutletStream().getThermoSystem();
      SystemInterface actual = valve.getOutletStream().getThermoSystem();
      assertEquals(expected.getTemperature(), actual.getTemperature(), 1.0e-5, name + " outlet temperature");
      assertEquals(expected.getNumberOfPhases(), actual.getNumberOfPhases(), name + " number of phases");
      assertRelative(expected.getFlowRate("kg/hr"), actual.getFlowRate("kg/hr"), 1.0e-7, name + " flow");
      assertRelative(expected.getEnthalpy("J/kg"), actual.getEnthalpy("J/kg"), 1.0e-7, name + " enthalpy");
      assertRelative(expected.getDensity("kg/m3"), actual.getDensity("kg/m3"), 1.0e-7, name + " density");
      assertRelative(expected.getBeta(), actual.getBeta(), 1.0e-7, name + " vapour fraction");
      for (int i = 0; i < expected.getNumberOfComponents(); i++) {
        for (int phase = 0; phase < expected.getNumberOfPhases(); phase++) {
          assertEquals(expected.getPhase(phase).getComponent(i).getx(), actual.getPhase(phase).getComponent(i).getx(),
              1.0e-8, name + " phase " + phase + " component " + i);
        }
      }
    }
    Separator expectedSeparator = (Separator) ordinary.getUnit("separator");
    Separator actualSeparator = (Separator) fast.getUnit("separator");
    assertRelative(expectedSeparator.getGasOutStream().getPressure(), actualSeparator.getGasOutStream().getPressure(),
        1.0e-8, "separator pressure");
    assertRelative(expectedSeparator.getLiquidLevel(), actualSeparator.getLiquidLevel(), 1.0e-8, "liquid level");
  }

  /**
   * A fluid with water is outside the kernel model: the ordinary flash runs and the results are identical.
   */
  @Test
  public void testFallsBackForWetFluid() {
    ProcessSystem ordinary = runProcess(false, true, 10);
    ProcessSystem fast = runProcess(true, true, 10);
    for (String name : VALVES) {
      ThrottlingValve reference = (ThrottlingValve) ordinary.getUnit(name);
      ThrottlingValve valve = (ThrottlingValve) fast.getUnit(name);
      assertTrue(valve.isFastEnthalpyFlashEnabled());
      assertTrue(valve.getFastEnthalpyFlashStatus().startsWith("ordinary PH flash"),
          name + ": " + valve.getFastEnthalpyFlashStatus());
      assertEquals(reference.getOutletStream().getTemperature(), valve.getOutletStream().getTemperature(), 0.0);
      assertEquals(reference.getOutletStream().getFlowRate("kg/hr"), valve.getOutletStream().getFlowRate("kg/hr"), 0.0);
    }
  }

  /**
   * A rejected transient restores fast-flash configuration, diagnostics and warm-start replay.
   */
  @Test
  public void testFastFlashRollbackAndReplay() {
    ProcessSystem process = runProcess(true, false, 10);
    ThrottlingValve valve = (ThrottlingValve) process.getUnit(VALVES[0]);
    Stream feed = (Stream) process.getUnit("feed");
    String acceptedStatus = valve.getFastEnthalpyFlashStatus();
    assertTrue(acceptedStatus.startsWith("fast enthalpy flash"), acceptedStatus);
    ThrottlingValve.TransientState valveState = valve.captureTransientState();
    Stream.TransientState feedState = feed.captureTransientState();

    valve.setFastEnthalpyFlashEnabled(false);
    assertEquals("disabled", valve.getFastEnthalpyFlashStatus());
    valve.restoreTransientState(valveState);
    assertTrue(valve.isFastEnthalpyFlashEnabled());
    assertEquals(acceptedStatus, valve.getFastEnthalpyFlashStatus());

    UUID step = UUID.randomUUID();
    valve.runTransient(1.0, step);
    double expectedTemperature = valve.getOutletStream().getTemperature();
    double expectedFlow = valve.getOutletStream().getFlowRate("kg/hr");
    String expectedStatus = valve.getFastEnthalpyFlashStatus();
    assertTrue(expectedStatus.startsWith("fast enthalpy flash"), expectedStatus);

    feed.restoreTransientState(feedState);
    valve.restoreTransientState(valveState);
    assertEquals(acceptedStatus, valve.getFastEnthalpyFlashStatus());
    valve.runTransient(1.0, step);
    assertEquals(expectedTemperature, valve.getOutletStream().getTemperature(), 1.0e-8);
    assertRelative(expectedFlow, valve.getOutletStream().getFlowRate("kg/hr"), 1.0e-10, "replayed flow");
    assertEquals(expectedStatus, valve.getFastEnthalpyFlashStatus());
  }

  /**
   * The option is off by default and is set and exported through the JSON process definition.
   */
  @Test
  public void testDefaultAndJson() {
    assertFalse(new ThrottlingValve("valve").isFastEnthalpyFlashEnabled());

    String json = "{\"fluid\": {\"model\": \"SRK\", \"temperature\": 313.15, \"pressure\": 60.0,"
        + " \"components\": {\"methane\": 0.85, \"ethane\": 0.08, \"propane\": 0.04, \"n-heptane\": 0.03}},"
        + " \"process\": [{\"type\": \"Stream\", \"name\": \"feed\","
        + " \"properties\": {\"flowRate\": [20000.0, \"kg/hr\"]}},"
        + " {\"type\": \"ThrottlingValve\", \"name\": \"choke\", \"inlet\": \"feed\","
        + " \"properties\": {\"outletPressure\": [30.0, \"bara\"], \"fastEnthalpyFlashEnabled\": true}}]}";
    SimulationResult result = ProcessSystem.fromJsonAndRun(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    ProcessSystem process = result.getProcessSystem();
    ThrottlingValve valve = (ThrottlingValve) process.getUnit("choke");
    assertTrue(valve.isFastEnthalpyFlashEnabled());
    valve.setCalculateSteadyState(false);
    process.setTimeStep(1.0);
    process.runTransient();
    assertTrue(valve.getFastEnthalpyFlashStatus().startsWith("fast enthalpy flash"),
        valve.getFastEnthalpyFlashStatus());
    String exported = process.toJson();
    assertTrue(exported.contains("\"fastEnthalpyFlashEnabled\": true")
        || exported.contains("\"fastEnthalpyFlashEnabled\":true"), exported);
  }
}

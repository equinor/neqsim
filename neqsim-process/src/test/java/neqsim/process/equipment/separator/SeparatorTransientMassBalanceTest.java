package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Mass balance of a separator that runs empty or full in a dynamic run (NeqSim-Colab issue 693).
 *
 * @author NeqSim
 * @version 1.0
 */
class SeparatorTransientMassBalanceTest {
  private Separator separator;
  private ThrottlingValve inlet;
  private ThrottlingValve gasValve;
  private ThrottlingValve liquidValve;
  private ProcessSystem process;
  private double flowMass;

  /**
   * Gas with 8 % n-heptane into a horizontal vessel of 1.5 m x 4 m with valves on all nozzles.
   *
   * @param threePhase true for a three-phase separator
   * @param level start level as part of the diameter
   */
  private void start(boolean threePhase, double level) {
    SystemInterface fluid = new SystemSrkEos(303.15, 60.0);
    fluid.addComponent("methane", 0.80);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.05);
    fluid.addComponent("n-heptane", 0.08);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(50000.0, "kg/hr");
    inlet = new ThrottlingValve("inlet", feed);
    inlet.setOutletPressure(50.0);
    separator = threePhase ? new ThreePhaseSeparator("sep", inlet.getOutletStream())
        : new Separator("sep", inlet.getOutletStream());
    separator.setSeparatorLength(4.0);
    separator.setInternalDiameter(1.5);
    separator.setLiquidLevel(level);
    gasValve = new ThrottlingValve("gas valve", separator.getGasOutStream());
    gasValve.setOutletPressure(30.0);
    liquidValve = new ThrottlingValve("liquid valve", separator.getLiquidOutStream());
    liquidValve.setOutletPressure(20.0);
    process = new ProcessSystem();
    process.add(feed);
    process.add(inlet);
    process.add(separator);
    process.add(gasValve);
    process.add(liquidValve);
    process.run();
    inlet.setCalculateSteadyState(false);
    separator.setCalculateSteadyState(false);
    gasValve.setCalculateSteadyState(false);
    liquidValve.setCalculateSteadyState(false);
    process.setMaxTransientSubstepsPerStep(1);
    process.runTransient(1.0, UUID.randomUUID());
    flowMass = vesselMass();
  }

  private double vesselMass() {
    return separator.getThermoSystem().getTotalNumberOfMoles() * separator.getThermoSystem().getMolarMass();
  }

  private static double flow(StreamInterface stream) {
    return stream.getFlowRate("kg/sec");
  }

  /**
   * Runs the vessel and compares its mass with a balance that is made here from the streams.
   *
   * @param seconds time in s, with steps of 1 s
   */
  private void run(int seconds) {
    for (int i = 0; i < seconds; i++) {
      double out = flow(separator.getGasOutStream()) + flow(separator.getLiquidOutStream());
      process.runTransient(1.0, UUID.randomUUID());
      flowMass += flow(inlet.getOutletStream()) - out;
      assertEquals(flowMass, vesselMass(), 1.0e-3 * vesselMass(), "mass after step " + i);
    }
    assertTrue(separator.getTransientMassBalanceErrorFraction() < 1.0e-3);
  }

  private static double heavy(StreamInterface stream) {
    return stream.getFluid().getComponent("n-heptane").getz();
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void gasLeavesThroughTheLiquidOutletOfAnEmptyVessel(boolean threePhase) {
    start(threePhase, 0.06);
    double liquidHeavy = heavy(separator.getLiquidOutStream());
    double pressure = separator.getPressure("bara");
    gasValve.setPercentValveOpening(35.0);
    liquidValve.setPercentValveOpening(100.0);
    run(20);
    pressure = separator.getPressure("bara");
    run(180);
    assertTrue(separator.getLiquidLevel() < 0.02, "level " + separator.getLiquidLevel());
    double lowest = 1.0;
    for (int i = 0; i < 10; i++) {
      run(1);
      lowest = Math.min(lowest, heavy(separator.getLiquidOutStream()));
    }
    assertTrue(lowest < 0.98 * liquidHeavy, "n-heptane in the liquid outlet " + lowest + ", before " + liquidHeavy);
    assertTrue(separator.getPressure("bara") < pressure, "blow-by must lower the pressure");
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void liquidLeavesWithTheGasFromAFullVessel(boolean threePhase) {
    start(threePhase, 0.80);
    double gasHeavy = heavy(separator.getGasOutStream());
    gasValve.setPercentValveOpening(100.0);
    liquidValve.setPercentValveOpening(0.0);
    run(60);
    assertEquals(gasHeavy, heavy(separator.getGasOutStream()), 0.1 * gasHeavy, "no carry-over below the outlet");
    run(340);
    assertTrue(heavy(separator.getGasOutStream()) > 5.0 * gasHeavy, "carry-over");
    double before = vesselMass();
    run(100);
    assertEquals(before, vesselMass(), 0.01 * before, "a full vessel sends out what comes in");
  }
}

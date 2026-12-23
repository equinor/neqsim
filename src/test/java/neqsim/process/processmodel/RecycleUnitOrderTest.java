package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.NeqSimTest;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Recycle convergence when a unit was added before the units that feed it (EvenSol/NeqSim-Colab issue 631).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class RecycleUnitOrderTest extends NeqSimTest {
  /** Fresh feed rate in kg/h. */
  private static final double FEED = 200000.0;
  /** Fresh feed. */
  private Stream feed;
  /** Tear stream that returns condensate to the LP separator. */
  private Stream tear;
  /** LP separator with the oil product. */
  private Separator lpSeparator;
  /** Scrubber with the gas product. */
  private Separator mpScrubber;
  /** Heater on the oil product, downstream of the loop. */
  private Heater oilHeater;
  /** Second heater on the oil product. */
  private Heater exportHeater;

  /**
   * Builds a two-stage recompression train with condensate return.
   *
   * @param ordered true to add units in calculation order, false to add the mixer before the two valves that feed it
   * and the export heater before the heater that feeds it
   * @param optimized true for the default execution strategy, false for insertion order
   * @return process that has not been run
   */
  private ProcessSystem build(boolean ordered, boolean optimized) {
    SystemInterface wellFluid = new SystemSrkEos(333.15, 20.0);
    String[] names = {"methane", "ethane", "propane", "n-butane", "n-pentane", "n-hexane", "n-heptane", "nC10"};
    double[] fractions = {0.45, 0.08, 0.09, 0.08, 0.06, 0.06, 0.08, 0.10};
    for (int i = 0; i < names.length; i++) {
      wellFluid.addComponent(names[i], fractions[i]);
    }
    wellFluid.setMixingRule("classic");
    feed = new Stream("feed", wellFluid);
    feed.setFlowRate(FEED, "kg/hr");
    feed.run();
    SystemInterface condensate = wellFluid.clone();
    condensate.setMolarComposition(new double[] {0.02, 0.05, 0.2, 0.25, 0.2, 0.15, 0.1, 0.03});
    condensate.setTemperature(303.15);
    condensate.setPressure(2.0);
    tear = new Stream("condensate return", condensate);
    tear.setFlowRate(5000.0, "kg/hr");
    tear.run();

    ThrottlingValve letdown = new ThrottlingValve("letdown", feed);
    letdown.setOutletPressure(2.0);
    Heater crudeHeater = new Heater("crude heater", letdown.getOutletStream());
    crudeHeater.setOutTemperature(343.15);
    lpSeparator = new Separator("LP separator");
    lpSeparator.addStream(crudeHeater.getOutletStream());
    lpSeparator.addStream(tear);
    Cooler lpCooler = new Cooler("LP cooler", lpSeparator.getGasOutStream());
    lpCooler.setOutTemperature(303.15);
    Separator lpScrubber = new Separator("LP scrubber", lpCooler.getOutletStream());
    Compressor compressor = new Compressor("LP compressor", lpScrubber.getGasOutStream());
    compressor.setOutletPressure(8.0);
    Cooler mpCooler = new Cooler("MP cooler", compressor.getOutletStream());
    mpCooler.setOutTemperature(303.15);
    mpScrubber = new Separator("MP scrubber", mpCooler.getOutletStream());
    ThrottlingValve lpValve = new ThrottlingValve("LP level valve", lpScrubber.getLiquidOutStream());
    lpValve.setOutletPressure(2.0);
    ThrottlingValve mpValve = new ThrottlingValve("MP level valve", mpScrubber.getLiquidOutStream());
    mpValve.setOutletPressure(2.0);
    Mixer mixer = new Mixer("condensate mixer");
    mixer.addStream(lpValve.getOutletStream());
    mixer.addStream(mpValve.getOutletStream());
    Recycle recycle = new Recycle("recycle");
    recycle.addStream(mixer.getOutletStream());
    recycle.setOutletStream(tear);
    recycle.setTolerance(1.0e-5);
    oilHeater = new Heater("oil heater", lpSeparator.getLiquidOutStream());
    oilHeater.setOutTemperature(350.15);
    exportHeater = new Heater("export heater", oilHeater.getOutletStream());
    exportHeater.setOutTemperature(360.15);

    List<ProcessEquipmentInterface> units = new ArrayList<>(
        Arrays.asList(feed, tear, letdown, crudeHeater, lpSeparator, lpCooler, lpScrubber, compressor, mpCooler,
            mpScrubber, lpValve, mpValve, mixer, recycle, oilHeater, exportHeater));
    if (!ordered) {
      units.remove(mixer);
      units.add(units.indexOf(lpValve), mixer);
      Collections.swap(units, units.indexOf(oilHeater), units.indexOf(exportHeater));
    }
    ProcessSystem process = new ProcessSystem();
    for (ProcessEquipmentInterface unit : units) {
      process.add(unit);
    }
    process.setUseOptimizedExecution(optimized);
    return process;
  }

  /**
   * Checks that a process reported as solved also closes its mass balance at the present feed.
   *
   * @param process process that has been run
   * @param label case description
   */
  private void assertClosed(ProcessSystem process, String label) {
    assertTrue(process.solved(), label);
    double in = feed.getFlowRate("kg/hr");
    double oil = lpSeparator.getLiquidOutStream().getFlowRate("kg/hr");
    double gas = mpScrubber.getGasOutStream().getFlowRate("kg/hr");
    assertEquals(in, oil + gas, 5.0e-6 * in, label);
    assertEquals(oil, exportHeater.getOutletStream().getFlowRate("kg/hr"), 1.0e-6 * oil, label + " export");
  }

  /**
   * Repeated runs with a disturbed tear stream or a new feed rate must not accept the previous solution.
   *
   * @param ordered true to add units in calculation order
   * @param optimized true for the default execution strategy
   */
  @ParameterizedTest
  @CsvSource({"true, true", "true, false", "false, true", "false, false"})
  void solvedProcessClosesItsMassBalance(boolean ordered, boolean optimized) {
    ProcessSystem process = build(ordered, optimized);
    process.run();
    assertClosed(process, "first run");
    double gas = mpScrubber.getGasOutStream().getFlowRate("kg/hr");
    process.run();
    assertClosed(process, "repeated run");
    for (double disturbance : new double[] {1.02, 0.9, 1.3}) {
      tear.setFlowRate(tear.getFlowRate("kg/hr") * disturbance, "kg/hr");
      tear.run();
      process.run();
      assertClosed(process, "tear stream x " + disturbance);
      assertEquals(gas, mpScrubber.getGasOutStream().getFlowRate("kg/hr"), 1.0e-5 * gas);
    }
    for (double load : new double[] {1.05, 0.7}) {
      feed.setFlowRate(FEED * load, "kg/hr");
      process.run();
      assertClosed(process, "feed x " + load);
      assertEquals(gas * load, mpScrubber.getGasOutStream().getFlowRate("kg/hr"), 1.0e-5 * gas);
    }
  }
}

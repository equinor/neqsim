package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import java.util.Arrays;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemUMRPRUEos;
import neqsim.thermo.system.SystemUMRPRUMCEos;

/**
 * Checks that UMR-PRU gives the same process results when units run in parallel as when they run one at a time.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ParallelUnifacProcessTest extends neqsim.NeqSimTest {
  /** Number of new processes that are run in parallel for each case. */
  private static final int REPETITIONS = 40;

  /**
   * LNG is let down to a tank. The compressor on the gas and the pump on the liquid run at the same time.
   *
   * @param mathiasCopeman whether to use UMR-PRU-MC instead of UMR-PRU
   */
  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void tankWithCompressorAndPumpGivesSameResultEveryTime(boolean mathiasCopeman) {
    double[] expected = runTank(mathiasCopeman, false);
    for (int i = 0; i < REPETITIONS; i++) {
      assertArrayEquals(expected, runTank(mathiasCopeman, true), 1.0e-6 * largest(expected), "Repetition " + i);
    }
  }

  /**
   * Gas is split to a compressor, a valve and a cooler that run at the same time.
   *
   * @param mathiasCopeman whether to use UMR-PRU-MC instead of UMR-PRU
   */
  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void splitGasGivesSameResultEveryTime(boolean mathiasCopeman) {
    double[] expected = runSplitGas(mathiasCopeman, false);
    for (int i = 0; i < REPETITIONS; i++) {
      assertArrayEquals(expected, runSplitGas(mathiasCopeman, true), 1.0e-6 * largest(expected), "Repetition " + i);
    }
  }

  /**
   * Builds and runs the LNG tank.
   *
   * @param mathiasCopeman whether to use UMR-PRU-MC instead of UMR-PRU
   * @param parallel whether the process decides the run order, instead of one unit at a time
   * @return compressor and pump power in kW
   */
  private static double[] runTank(boolean mathiasCopeman, boolean parallel) {
    SystemInterface fluid = createFluid(mathiasCopeman, 114.0, 5.0);
    fluid.addComponent("methane", 0.93);
    fluid.addComponent("ethane", 0.045);
    fluid.addComponent("propane", 0.015);
    fluid.addComponent("nitrogen", 0.01);
    fluid.setMixingRule("HV", "UNIFAC_UMRPRU");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(100000.0, "kg/hr");
    ThrottlingValve valve = new ThrottlingValve("valve", feed);
    valve.setOutletPressure(1.05);
    Separator tank = new Separator("tank", valve.getOutletStream());
    Compressor compressor = new Compressor("compressor", tank.getGasOutStream());
    compressor.setOutletPressure(8.0);
    Pump pump = new Pump("pump", tank.getLiquidOutStream());
    pump.setOutletPressure(8.0);
    run(parallel, feed, valve, tank, compressor, pump);
    return new double[] {compressor.getPower("kW"), pump.getPower("kW")};
  }

  /**
   * Builds and runs the split gas case.
   *
   * @param mathiasCopeman whether to use UMR-PRU-MC instead of UMR-PRU
   * @param parallel whether the process decides the run order, instead of one unit at a time
   * @return compressor power in kW, temperature after the valve in K and cooler duty in kW
   */
  private static double[] runSplitGas(boolean mathiasCopeman, boolean parallel) {
    SystemInterface fluid = createFluid(mathiasCopeman, 308.15, 70.0);
    fluid.addComponent("nitrogen", 0.01);
    fluid.addComponent("CO2", 0.02);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    fluid.addComponent("i-butane", 0.008);
    fluid.addComponent("n-butane", 0.012);
    fluid.setMixingRule("HV", "UNIFAC_UMRPRU");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(100000.0, "kg/hr");
    Splitter splitter = new Splitter("splitter", feed, 3);
    splitter.setSplitFactors(new double[] {0.33, 0.33, 0.34});
    Compressor compressor = new Compressor("compressor", splitter.getSplitStream(0));
    compressor.setOutletPressure(150.0);
    ThrottlingValve valve = new ThrottlingValve("valve", splitter.getSplitStream(1));
    valve.setOutletPressure(35.0);
    Cooler cooler = new Cooler("cooler", splitter.getSplitStream(2));
    cooler.setOutTemperature(278.15);
    run(parallel, feed, splitter, compressor, valve, cooler);
    return new double[] {compressor.getPower("kW"), valve.getOutletStream().getTemperature("K"), cooler.getDuty("kW")};
  }

  /**
   * Creates an empty UMR-PRU fluid.
   *
   * @param mathiasCopeman whether to use UMR-PRU-MC instead of UMR-PRU
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @return fluid without components
   */
  private static SystemInterface createFluid(boolean mathiasCopeman, double temperature, double pressure) {
    return mathiasCopeman ? new SystemUMRPRUMCEos(temperature, pressure) : new SystemUMRPRUEos(temperature, pressure);
  }

  /**
   * Runs the units.
   *
   * @param parallel whether the process decides the run order, instead of one unit at a time
   * @param units units in flow order
   */
  private static void run(boolean parallel, ProcessEquipmentInterface... units) {
    if (parallel) {
      ProcessSystem process = new ProcessSystem();
      for (ProcessEquipmentInterface unit : units) {
        process.add(unit);
      }
      process.run();
    } else {
      for (ProcessEquipmentInterface unit : units) {
        unit.run();
      }
    }
  }

  /**
   * Finds the largest absolute value, used as scale for the tolerance.
   *
   * @param values values to compare
   * @return largest absolute value
   */
  private static double largest(double[] values) {
    return Arrays.stream(values).map(Math::abs).max().orElse(1.0);
  }
}

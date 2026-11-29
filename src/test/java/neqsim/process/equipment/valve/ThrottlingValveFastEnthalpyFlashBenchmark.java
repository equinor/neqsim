package neqsim.process.equipment.valve;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.CompressorChartGenerator;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.measurementdevice.LevelTransmitter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Measures a dynamic process with the ordinary pressure-enthalpy flash in the valves against the fast enthalpy flash.
 *
 * <p>
 * The process is an inlet valve, a separator with level control, a liquid valve, a compressor with a generated chart, a
 * second separator and a gas valve, fed with a 13-component SRK gas condensate at 60 bara and 40 C. The feed flow is
 * stepped between 18 and 22 t/h every 200 one-second steps. The two variants are advanced step by step next to each
 * other; the run time of each and the largest difference between their valve outlet temperatures, separator pressure
 * and liquid level over the whole transient are reported. This class has a {@code main} method and no assertions; it is
 * not part of the test suite.
 * </p>
 *
 * <p>
 * Arguments: number of one-second transient steps (default 2000) and number of repetitions (default 3; the fastest time
 * of each variant is reported).
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class ThrottlingValveFastEnthalpyFlashBenchmark {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(ThrottlingValveFastEnthalpyFlashBenchmark.class);

  /** Names of the valves of the process. */
  private static final String[] VALVES = {"inlet valve", "liquid valve", "gas valve"};

  /**
   * Utility class.
   */
  private ThrottlingValveFastEnthalpyFlashBenchmark() {
  }

  /**
   * Build the process and solve it in steady state.
   *
   * @param fast true to enable the fast enthalpy flash on the valves
   * @return the process, ready for transient steps of one second
   */
  static ProcessSystem buildProcess(boolean fast) {
    SystemInterface fluid = new SystemSrkEos(273.15 + 40.0, 60.0);
    fluid.addComponent("nitrogen", 0.5);
    fluid.addComponent("CO2", 2.0);
    fluid.addComponent("methane", 70.0);
    fluid.addComponent("ethane", 8.0);
    fluid.addComponent("propane", 5.0);
    fluid.addComponent("i-butane", 1.0);
    fluid.addComponent("n-butane", 2.0);
    fluid.addComponent("i-pentane", 1.0);
    fluid.addComponent("n-pentane", 1.5);
    fluid.addComponent("n-hexane", 2.0);
    fluid.addComponent("n-heptane", 3.0);
    fluid.addComponent("n-octane", 2.0);
    fluid.addComponent("nC10", 2.0);
    fluid.setMixingRule(2);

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

    Compressor compressor = new Compressor("compressor", separator.getGasOutStream());
    compressor.setCalculateSteadyState(false);
    compressor.setOutletPressure(60.0);

    Separator scrubber = new Separator("scrubber");
    scrubber.addStream(compressor.getOutletStream());
    scrubber.setCalculateSteadyState(false);
    scrubber.setSeparatorLength(3.0);
    scrubber.setInternalDiameter(1.0);
    scrubber.setLiquidLevel(0.0);

    ThrottlingValve gasValve = new ThrottlingValve(VALVES[2], scrubber.getGasOutStream());
    gasValve.setOutletPressure(30.0);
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
    process.add(compressor);
    process.add(scrubber);
    process.add(gasValve);
    process.add(level);
    liquidValve.setController(levelController);
    process.run();
    compressor.setCompressorChart(new CompressorChartGenerator(compressor).generateCompressorChart("normal"));
    compressor.getCompressorChart().setUseCompressorChart(true);
    process.run();
    for (String name : VALVES) {
      ((ThrottlingValve) process.getUnit(name)).setFastEnthalpyFlashEnabled(fast);
    }
    process.setTimeStep(1.0);
    return process;
  }

  /**
   * Run the benchmark.
   *
   * @param args number of transient steps and number of repetitions
   */
  public static void main(String[] args) {
    int steps = args.length > 0 ? Integer.parseInt(args[0]) : 2000;
    int repetitions = args.length > 1 ? Integer.parseInt(args[1]) : 3;
    double bestOrdinary = Double.MAX_VALUE;
    double bestFast = Double.MAX_VALUE;
    double maxTemperature = 0.0;
    double maxPressure = 0.0;
    double maxLevel = 0.0;
    long fastSteps = 0;
    long valveSteps = 0;
    for (int repetition = 0; repetition <= repetitions; repetition++) {
      ProcessSystem ordinary = buildProcess(false);
      ProcessSystem fast = buildProcess(true);
      long ordinaryNanos = 0;
      long fastNanos = 0;
      int count = repetition == 0 ? Math.min(steps, 300) : steps;
      for (int step = 0; step < count; step++) {
        if (step % 200 == 0) {
          double flow = step % 400 == 0 ? 22000.0 : 18000.0;
          ((Stream) ordinary.getUnit("feed")).setFlowRate(flow, "kg/hr");
          ((Stream) fast.getUnit("feed")).setFlowRate(flow, "kg/hr");
        }
        long start = System.nanoTime();
        ordinary.runTransient();
        long middle = System.nanoTime();
        fast.runTransient();
        long end = System.nanoTime();
        ordinaryNanos += middle - start;
        fastNanos += end - middle;
        if (repetition == 0) {
          continue;
        }
        for (String name : VALVES) {
          ThrottlingValve valve = (ThrottlingValve) fast.getUnit(name);
          valveSteps++;
          if (valve.getFastEnthalpyFlashStatus().startsWith("fast enthalpy flash")) {
            fastSteps++;
          }
          maxTemperature = Math.max(maxTemperature, Math.abs(valve.getOutletStream().getTemperature()
              - ((ThrottlingValve) ordinary.getUnit(name)).getOutletStream().getTemperature()));
        }
        Separator reference = (Separator) ordinary.getUnit("separator");
        Separator separator = (Separator) fast.getUnit("separator");
        maxPressure = Math.max(maxPressure,
            Math.abs(separator.getGasOutStream().getPressure() / reference.getGasOutStream().getPressure() - 1.0));
        maxLevel = Math.max(maxLevel, Math.abs(separator.getLiquidLevel() - reference.getLiquidLevel()));
      }
      if (repetition > 0) {
        bestOrdinary = Math.min(bestOrdinary, ordinaryNanos / 1.0e6 / count);
        bestFast = Math.min(bestFast, fastNanos / 1.0e6 / count);
      }
    }
    logger.info("steps per run: {}, repetitions: {}", steps, repetitions);
    logger.info("ordinary PH flash: {} ms per step", String.format("%.3f", bestOrdinary));
    logger.info("fast enthalpy flash: {} ms per step, speed-up {}", String.format("%.3f", bestFast),
        String.format("%.2f", bestOrdinary / bestFast));
    logger.info("valve steps on the fast path: {} of {}", fastSteps, valveSteps);
    logger.info("largest difference in valve outlet temperature: {} K", maxTemperature);
    logger.info("largest relative difference in separator pressure: {}", maxPressure);
    logger.info("largest difference in separator liquid level: {}", maxLevel);
  }
}

package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * A process skips a compressor when nothing has changed. These tests change one setting of a solved compressor and
 * check that {@code process.run()} gives the same result as running the compressor itself.
 */
class CompressorSettingChangeTest extends neqsim.NeqSimTest {
  /** Flow well inside the generated map, in kg/hr. */
  private static final double NORMAL_FLOW = 60000.0;
  /** Flow to the left of the surge line, in kg/hr. */
  private static final double SURGE_FLOW = 30000.0;

  /**
   * Creates the invented feed gas.
   *
   * @param flow flow in kg/hr
   * @return feed stream at 30 C and 10 bara
   */
  private static Stream feed(double flow) {
    SystemInterface gas = new SystemSrkEos(303.15, 10.0);
    gas.addComponent("methane", 0.80);
    gas.addComponent("ethane", 0.10);
    gas.addComponent("propane", 0.06);
    gas.addComponent("CO2", 0.04);
    gas.setMixingRule("classic");
    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(flow, "kg/hr");
    return feed;
  }

  /**
   * Solves a compressor without a chart, from 10 to 22 bara.
   *
   * @return solved process with the units "feed" and "K-1"
   */
  private static ProcessSystem solvedWithoutChart() {
    Stream feed = feed(NORMAL_FLOW);
    Compressor compressor = new Compressor("K-1", feed);
    compressor.setOutletPressure(22.0);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.78);
    compressor.setSpeed(10000.0);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(compressor);
    process.run();
    return process;
  }

  /**
   * Solves a compressor at 10000 rpm with a generated chart.
   *
   * @param chartType chart type accepted by {@link Compressor#setCompressorChartType(String)}
   * @param flow feed flow in kg/hr
   * @return solved process with the units "feed" and "K-1"
   */
  private static ProcessSystem solvedWithChart(String chartType, double flow) {
    ProcessSystem process = solvedWithoutChart();
    Compressor compressor = compressor(process);
    compressor.setCompressorChartType(chartType);
    compressor.generateCompressorChart("normal curves", 5);
    compressor.getCompressorChart().setUseCompressorChart(true);
    compressor.setSolveSpeed(false);
    compressor.setSpeed(10000.0);
    ((Stream) process.getUnit("feed")).setFlowRate(flow, "kg/hr");
    process.run();
    return process;
  }

  private static Compressor compressor(ProcessSystem process) {
    return (Compressor) process.getUnit("K-1");
  }

  /**
   * Changes a setting and checks that the process calculates the compressor again.
   *
   * @param process solved process
   * @param change setting to change; it must move the outlet pressure or the power
   */
  private static void assertChangeIsUsed(ProcessSystem process, Consumer<Compressor> change) {
    Compressor compressor = compressor(process);
    assertFalse(compressor.needRecalculation(), "a solved compressor without a change must be skipped");
    double oldPressure = compressor.getOutletStream().getPressure("bara");
    double oldPower = compressor.getPower("kW");

    change.accept(compressor);
    assertTrue(compressor.needRecalculation(), "the change must be seen");
    process.run();
    double pressure = compressor.getOutletStream().getPressure("bara");
    double power = compressor.getPower("kW");
    assertTrue(Math.abs(pressure - oldPressure) > 1.0e-3 || Math.abs(power - oldPower) > 0.1,
        "the change must have an effect on the result");
    assertFalse(compressor.needRecalculation(), "the new result must be accepted as solved");

    compressor.run(UUID.randomUUID());
    assertEquals(compressor.getOutletStream().getPressure("bara"), pressure, 1.0e-6);
    assertEquals(compressor.getPower("kW"), power, 1.0e-3);
  }

  @Test
  void guideVanePositionIsUsed() {
    ProcessSystem process = solvedWithChart("simple", NORMAL_FLOW);
    assertChangeIsUsed(process, compressor -> compressor.setInletGuideVaneOpening(0.6));
    assertChangeIsUsed(process, compressor -> compressor.setGuideVaneAngle(10.0));
    assertChangeIsUsed(process, compressor -> compressor.setInletGuideVaneOpening(1.0));
  }

  @Test
  void guideVaneModelEditedInPlaceIsUsed() {
    ProcessSystem process = solvedWithChart("simple", NORMAL_FLOW);
    compressor(process).setInletGuideVaneOpening(0.6);
    process.run();
    assertChangeIsUsed(process, compressor -> compressor.getInletGuideVaneModel().setHeadDrop(0.1));
    assertChangeIsUsed(process, compressor -> compressor.getInletGuideVaneModel().setEfficiencyDrop(0.2));
    assertChangeIsUsed(process, compressor -> compressor.setInletGuideVaneModel(new InletGuideVaneModel()));
  }

  @Test
  void guideVaneModelOfOpenVanesHasNoEffect() {
    Compressor compressor = compressor(solvedWithChart("simple", NORMAL_FLOW));
    compressor.getInletGuideVaneModel().setHeadDrop(0.1);
    assertFalse(compressor.needRecalculation());
  }

  @Test
  void antiSurgeSettingsAreUsed() {
    ProcessSystem process = solvedWithChart("simple", SURGE_FLOW);
    assertChangeIsUsed(process, compressor -> compressor.getAntiSurge().setActive(true));
    assertChangeIsUsed(process, compressor -> compressor.getAntiSurge().setSurgeControlFactor(1.2));
    assertChangeIsUsed(process, compressor -> compressor.getAntiSurge().setActive(false));
    AntiSurge replacement = new AntiSurge();
    replacement.setActive(true);
    assertChangeIsUsed(process, compressor -> compressor.setAntiSurge(replacement));
  }

  @Test
  void settingsAreUsedWhenTheSpeedIsSolved() {
    ProcessSystem process = solvedWithChart("simple", SURGE_FLOW);
    Compressor compressor = compressor(process);
    compressor.setSolveSpeed(true);
    compressor.setOutletPressure(20.0, "bara");
    process.run();
    double openVaneSpeed = compressor.getSpeed();
    assertChangeIsUsed(process, unit -> unit.getAntiSurge().setActive(true));
    assertChangeIsUsed(process, unit -> unit.setInletGuideVaneOpening(0.9));
    assertNotEquals(openVaneSpeed, compressor.getSpeed(), 1.0);
    assertEquals(20.0, compressor.getOutletStream().getPressure("bara"), 1.0e-3);
  }

  @Test
  void newOrEditedChartIsUsed() {
    for (String chartType : new String[] {"simple", "interpolate", "interpolate and extrapolate"}) {
      ProcessSystem process = solvedWithChart(chartType, NORMAL_FLOW);
      assertChangeIsUsed(process, compressor -> {
        CompressorChartInterface chart = compressor.getCompressorChart();
        double[][] lowerHeads = chart.getHeads();
        for (int line = 0; line < lowerHeads.length; line++) {
          lowerHeads[line] = lowerHeads[line].clone();
          for (int point = 0; point < lowerHeads[line].length; point++) {
            lowerHeads[line][point] *= 0.9;
          }
        }
        if (chart instanceof CompressorChartAlternativeMapLookup) {
          // Lookup charts append speed lines, so an edited map is a new chart there.
          compressor.setCompressorChartType(chartType);
          CompressorChartInterface edited = compressor.getCompressorChart();
          edited.setHeadUnit(chart.getHeadUnit());
          edited.setCurves(chart.getChartConditions(), chart.getSpeeds(), chart.getFlows(), lowerHeads,
              chart.getPolytropicEfficiencies());
          edited.setSurgeCurve(chart.getSurgeCurve());
          edited.setUseCompressorChart(true);
        } else {
          chart.setCurves(chart.getChartConditions(), chart.getSpeeds(), chart.getFlows(), lowerHeads,
              chart.getPolytropicEfficiencies());
        }
      });
    }
  }

  @Test
  void regeneratedChartAndSurgeCurveAreUsed() {
    ProcessSystem process = solvedWithChart("simple", NORMAL_FLOW);
    assertChangeIsUsed(process, compressor -> {
      compressor.generateCompressorChart("normal curves", 3);
      compressor.getCompressorChart().setUseCompressorChart(true);
    });

    ProcessSystem recycling = solvedWithChart("simple", SURGE_FLOW);
    compressor(recycling).getAntiSurge().setActive(true);
    recycling.run();
    assertChangeIsUsed(recycling, compressor -> {
      SafeSplineSurgeCurve surgeCurve = compressor.getCompressorChart().getSurgeCurve();
      double[] flow = surgeCurve.getFlow().clone();
      for (int i = 0; i < flow.length; i++) {
        flow[i] *= 1.1;
      }
      surgeCurve.setCurve(null, flow, surgeCurve.getHead().clone());
    });
  }

  @Test
  void depositAndMaximumPressureAreUsedWithoutChart() {
    ProcessSystem process = solvedWithoutChart();
    CompressorDeposit deposit = new CompressorDeposit(2.0, 0.005);
    deposit.addDeposit(DepositMechanism.values()[0], 1.0);
    assertChangeIsUsed(process, compressor -> compressor.setDepositModel(deposit));
    assertChangeIsUsed(process, compressor -> deposit.addDeposit(DepositMechanism.values()[0], 1.0));

    ProcessSystem ratioProcess = solvedWithoutChart();
    compressor(ratioProcess).setCompressionRatio(3.0);
    ratioProcess.run();
    assertChangeIsUsed(ratioProcess, compressor -> compressor.setMaxOutletPressure(25.0));
  }

  @Test
  void unchangedCompressorIsSkipped() {
    ProcessSystem process = solvedWithChart("simple", SURGE_FLOW);
    Compressor compressor = compressor(process);
    compressor.setInletGuideVaneOpening(0.8);
    compressor.getAntiSurge().setActive(true);
    process.run();
    SystemInterface solvedFluid = compressor.getThermoSystem();
    process.run();
    process.run();
    assertTrue(solvedFluid == compressor.getThermoSystem(), "every run of the compressor makes a new working fluid");
  }

  @Test
  void copyOfSolvedCompressorKeepsItsState() {
    Compressor compressor = compressor(solvedWithChart("simple", NORMAL_FLOW));
    compressor.setInletGuideVaneOpening(0.6);
    Compressor copy = compressor.copy();
    assertTrue(copy.needRecalculation(), "the vanes moved after the last run");
    copy.run(UUID.randomUUID());
    assertFalse(copy.needRecalculation());
    assertTrue(compressor.needRecalculation(), "the original has not been calculated");
  }

  @Test
  void guideVaneChangeIsUsedInsideRecycleLoop() {
    double changed = recycleLoopPower(1.0, 0.8);
    double fresh = recycleLoopPower(0.8, 0.8);
    double open = recycleLoopPower(1.0, 1.0);
    assertEquals(fresh, changed, 1.0e-3 * fresh);
    assertTrue(Math.abs(open - changed) > 0.02 * open, "the vanes must change the power");
  }

  /**
   * Solves a compressor with 10 % of the discharge gas led back to suction, moves the vanes and solves again.
   *
   * @param firstOpening vane opening in the first solution
   * @param secondOpening vane opening in the second solution
   * @return power after the second solution in kW
   */
  private static double recycleLoopPower(double firstOpening, double secondOpening) {
    Stream feed = feed(0.9 * NORMAL_FLOW);
    Stream returnGas = feed(0.1 * NORMAL_FLOW);
    returnGas.setName("return gas");
    Mixer mixer = new Mixer("mixer");
    mixer.addStream(feed);
    mixer.addStream(returnGas);
    Separator scrubber = new Separator("scrubber", mixer.getOutletStream());
    Compressor compressor = new Compressor("K-1", scrubber.getGasOutStream());
    compressor.setUsePolytropicCalc(true);
    compressor.setCompressorChart(compressor(solvedWithChart("simple", NORMAL_FLOW)).getCompressorChart());
    compressor.setSolveSpeed(false);
    compressor.setSpeed(10000.0);
    compressor.setInletGuideVaneOpening(firstOpening);
    Splitter splitter = new Splitter("splitter", compressor.getOutletStream(), 2);
    splitter.setSplitFactors(new double[] {0.9, 0.1});
    ThrottlingValve valve = new ThrottlingValve("valve", splitter.getSplitStream(1));
    valve.setOutletPressure(10.0);
    Recycle recycle = new Recycle("recycle");
    recycle.addStream(valve.getOutletStream());
    recycle.setOutletStream(returnGas);
    recycle.setTolerance(1.0e-4);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(returnGas);
    process.add(mixer);
    process.add(scrubber);
    process.add(compressor);
    process.add(splitter);
    process.add(valve);
    process.add(recycle);
    process.run();
    compressor.setInletGuideVaneOpening(secondOpening);
    process.run();
    return compressor.getPower("kW");
  }
}

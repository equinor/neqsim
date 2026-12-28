package neqsim.process.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.NeqSimTest;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Dry gas seal hypotheses and the simulation signatures used to verify compressor and pump hypotheses.
 *
 * @author neqsim
 * @version 1.0
 */
class CompressorDiagnosisSignatureTest extends NeqSimTest {
  /**
   * Build a one-compressor flowsheet.
   *
   * @param useChart true to run the compressor from a performance chart
   * @return solved process containing the unit "compressor"
   */
  private ProcessSystem compressorProcess(boolean useChart) {
    SystemSrkEos gas = new SystemSrkEos(298.15, 30.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(4000.0, "Am3/hr");
    Compressor compressor = new Compressor("compressor", feed);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.78);
    compressor.setOutletPressure(60.0);
    if (useChart) {
      double[][] flow = {{3000.0, 4000.0, 5000.0}};
      double[][] head = {{100.0, 90.0, 75.0}};
      double[][] efficiency = {{75.0, 78.0, 74.0}};
      compressor.getCompressorChart().setCurves(new double[] {18.0, 298.15, 30.0, 0.9}, new double[] {9000.0}, flow,
          head, flow, efficiency);
      compressor.getCompressorChart().setHeadUnit("kJ/kg");
      compressor.setSpeed(9000.0);
    }
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(compressor);
    process.run();
    return process;
  }

  /**
   * Verify one hypothesis against a falling-efficiency, falling-pressure history.
   *
   * @param process diagnosed flowsheet
   * @param unit diagnosed equipment name
   * @param hypothesis hypothesis to verify
   * @return verification result
   */
  private SimulationVerifier.VerificationResult verify(ProcessSystem process, String unit, Hypothesis hypothesis) {
    SimulationVerifier verifier = new SimulationVerifier(process, unit);
    Map<String, double[]> historian = new HashMap<String, double[]>();
    historian.put("polytropicEfficiency", new double[] {1.0, 0.85});
    historian.put("outlet_pressure", new double[] {60.0, 55.0});
    verifier.setHistorianData(historian);
    return verifier.verifyWithResult(hypothesis);
  }

  /** A compressor seal failure symptom gives dry gas seal hypotheses, not only the generic fallback. */
  @Test
  void sealFailureSymptomHasDryGasSealHypotheses() {
    Compressor compressor = (Compressor) compressorProcess(false).getUnit("compressor");

    List<Hypothesis> hypotheses = new HypothesisGenerator().generate(compressor, Symptom.SEAL_FAILURE);

    assertEquals(4, hypotheses.size());
    for (Hypothesis hypothesis : hypotheses) {
      assertTrue(hypothesis.getFailureMode().startsWith("Dry gas seal"), hypothesis.getName());
      assertTrue(!hypothesis.getExpectedSignals().isEmpty(), hypothesis.getName());
    }
  }

  /** A shaft seal fault or a bearing fault leaves no trace in an aerodynamic model. */
  @Test
  void faultsWithoutAerodynamicSignatureAreUnsupported() {
    ProcessSystem process = compressorProcess(false);
    for (String failureMode : new String[] {"Dry gas seal face damage", "Bearing failure"}) {
      Hypothesis hypothesis = Hypothesis.builder().name(failureMode).failureMode(failureMode)
          .category(Hypothesis.Category.MECHANICAL).priorProbability(0.3).build();

      SimulationVerifier.VerificationResult result = verify(process, "compressor", hypothesis);

      assertEquals(Hypothesis.EvaluationStatus.UNSUPPORTED, result.getStatus(), failureMode);
      assertTrue(result.getSummary().contains("no simulation signature"), result.getSummary());
    }
  }

  /** On a chart compressor the degradation must change the chart, otherwise the chart overwrites it. */
  @Test
  void foulingChangesTheResultOfAChartCompressor() {
    Hypothesis hypothesis = Hypothesis.builder().name("fouling").failureMode("Fouling")
        .category(Hypothesis.Category.PROCESS).priorProbability(0.3).build();

    SimulationVerifier.VerificationResult result = verify(compressorProcess(true), "compressor", hypothesis);

    assertEquals(Hypothesis.EvaluationStatus.EVALUATED, result.getStatus(), result.getSummary());
    assertTrue(result.getComparisonCount() >= 2, result.getSummary());
  }

  /** A pump chart sets the efficiency on every run, so an efficiency perturbation cannot be applied. */
  @Test
  void chartPumpWearIsReportedAsUnsupported() {
    SystemSrkEos water = new SystemSrkEos(298.15, 5.0);
    water.addComponent("water", 1.0);
    water.setMixingRule("classic");
    Stream feed = new Stream("feed", water);
    feed.setFlowRate(100.0, "m3/hr");
    Pump pump = new Pump("pump", feed);
    pump.getPumpChart().setCurves(new double[0], new double[] {1500.0}, new double[][] {{50.0, 100.0, 150.0}},
        new double[][] {{60.0, 55.0, 45.0}}, new double[][] {{65.0, 75.0, 70.0}});
    pump.getPumpChart().setHeadUnit("meter");
    pump.setSpeed(1500.0);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(pump);
    process.run();
    Hypothesis hypothesis = Hypothesis.builder().name("wear").failureMode("Wear")
        .category(Hypothesis.Category.MECHANICAL).priorProbability(0.3).build();

    SimulationVerifier.VerificationResult result = verify(process, "pump", hypothesis);

    assertEquals(Hypothesis.EvaluationStatus.UNSUPPORTED, result.getStatus(), result.getSummary());
    assertTrue(result.getSummary().contains("pump chart"), result.getSummary());
  }
}

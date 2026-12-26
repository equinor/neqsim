package neqsim.process.equipment.compressor;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.CompressorAntiSurgeApplication.ApplicationStatus;
import neqsim.process.equipment.compressor.CompressorAntiSurgeApplication.CertificationStatus;
import neqsim.process.equipment.compressor.CompressorAntiSurgeApplication.CommissioningReport;
import neqsim.process.equipment.compressor.CompressorAntiSurgeApplication.OperatingMode;
import neqsim.process.equipment.compressor.CompressorAntiSurgeApplication.ScanInput;
import neqsim.process.equipment.compressor.CompressorAntiSurgeApplication.ScanResult;
import neqsim.process.equipment.compressor.CompressorAntiSurgeApplication.SequenceState;
import neqsim.process.equipment.compressor.CompressorAntiSurgeApplication.StageApplication;
import neqsim.process.equipment.compressor.CompressorAntiSurgeApplication.StageScanInput;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for compressor anti-surge application design and simulation support.
 *
 * @author NeqSim
 * @version 1.0
 */
public class CompressorAntiSurgeApplicationTest {
  /**
   * Build a simple compressor with an initialized gas stream for topology-binding tests.
   *
   * @return compressor with suction and outlet streams
   */
  private Compressor buildTopologyCompressor() {
    SystemInterface fluid = new SystemSrkEos(298.15, 50.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.10);
    fluid.setMixingRule(2);
    fluid.setTotalFlowRate(1.0, "MSm3/day");
    Stream feed = new Stream("topology feed", fluid);
    feed.run();
    Compressor compressor = new Compressor("topology compressor", feed);
    compressor.setOutletPressure(80.0, "bara");
    compressor.setSpeed(10000.0);
    compressor.run();
    return compressor;
  }

  @Test
  void testHeaderCoordinationUsesMostLimitingCompressorMargin() {
    CompressorAntiSurgeApplication application = new CompressorAntiSurgeApplication("export compression");
    application.addStage("LP");
    application.addStage("HP");
    application.addHeader("shared suction", "LP", "HP");
    application.setRunningMode();

    ScanInput input = new ScanInput();
    input.putStageInput("LP", new StageScanInput(0.18, 0.0, 11000.0, 9000.0, 30.0));
    input.putStageInput("HP", new StageScanInput(0.03, -0.01, 9000.0, 8800.0, 40.0));

    ScanResult result = application.scan(input, 0.25);

    Assertions.assertEquals(ApplicationStatus.ALARM, result.getStatus());
    Assertions.assertEquals(1, result.getHeaderDecisions().size());
    Assertions.assertEquals(0.03, result.getHeaderDecisions().get(0).getMinimumMargin(), 1.0e-12);
    Assertions.assertTrue(result.getHeaderDecisions().get(0).getMaximumRecycleDemand() > 0.0);
  }

  @Test
  void testStartupSequencePreopensRecycleBeforeNormalControl() {
    CompressorAntiSurgeApplication application = new CompressorAntiSurgeApplication("startup train");
    application.addStage("stage 1");
    application.setSequencePreopenDemand(45.0);
    application.startStartupSequence();

    ScanInput input = new ScanInput();
    input.putStageInput("stage 1", new StageScanInput(0.30, 0.0, 12000.0, 9000.0, 35.0));

    ScanResult result = application.scan(input, 0.5);

    Assertions.assertEquals(OperatingMode.STARTUP, result.getOperatingMode());
    Assertions.assertEquals(SequenceState.RECYCLE_PREOPEN, result.getSequenceState());
    Assertions.assertTrue(result.getStageDecisions().get(0).getTotalRecycleDemand() >= 45.0);
  }

  @Test
  void testTripModeForcesFullRecycleAndTripStatus() {
    CompressorAntiSurgeApplication application = new CompressorAntiSurgeApplication("trip train");
    application.addStage("stage 1");
    application.forceTripMode();

    ScanInput input = new ScanInput();
    input.putStageInput("stage 1", new StageScanInput(0.25, 0.0, 12000.0, 9000.0, 35.0));

    ScanResult result = application.scan(input, 0.25);

    Assertions.assertEquals(ApplicationStatus.TRIP_DEMAND, result.getStatus());
    Assertions.assertEquals(100.0, result.getStageDecisions().get(0).getTotalRecycleDemand(), 1.0e-12);
    Assertions.assertEquals(100.0, result.getStageDecisions().get(0).getValveCommand().getHotValveOpening()
        + result.getStageDecisions().get(0).getValveCommand().getColdValveOpening(), 1.0e-12);
  }

  @Test
  void testLowMarginFastApproachUsesHotRecycleValveSplit() {
    CompressorAntiSurgeApplication application = new CompressorAntiSurgeApplication("dual recycle train");
    application.addStage("stage 1");
    application.setRunningMode();
    application.getSupervisor().setDualValveActivation(0.05, -0.02);

    ScanInput input = new ScanInput();
    input.putStageInput("stage 1", new StageScanInput(0.02, -0.05, 8200.0, 9000.0, 35.0));

    ScanResult result = application.scan(input, 0.25);

    Assertions.assertTrue(result.getStageDecisions().get(0).getValveCommand().getHotValveOpening() > 0.0);
    Assertions.assertTrue(result.getStageDecisions().get(0).getValveCommand().getColdValveOpening() >= 0.0);
  }

  @Test
  void testCommissioningReportIncludesChecksAndNonCertifiedBoundary() {
    CompressorAntiSurgeApplication application = new CompressorAntiSurgeApplication("commissioning train");
    StageApplication stage = application.addStage("stage 1");
    stage.setDesignBasis(10000.0, 9000.0, 35.0);
    stage.setRecycleDesign(0.10, 4.0, 1.0, 10.0);
    stage.setValveStrokeTimes(2.0, 6.0);

    CommissioningReport report = application.runCommissioningChecks();

    Assertions.assertFalse(report.getChecks().isEmpty());
    Assertions.assertEquals(CertificationStatus.NOT_CERTIFIED_FOR_PROTECTION, report.getCertificationStatus());
    Assertions.assertTrue(report.getCertificationStatement().contains("not a certified"));
  }

  /** The recycle check uses the flows of the bound compressor, and says when there are none. */
  @Test
  void recycleCheckNeedsFlows() {
    CompressorAntiSurgeApplication missing = new CompressorAntiSurgeApplication("no flows");
    missing.addStage("stage 1").setDesignBasis(0.0, 0.0, 35.0);
    Assertions.assertTrue(recycleCheck(missing).contains("Not checked"));

    Compressor compressor = buildTopologyCompressor();
    ThrottlingValve valve = new ThrottlingValve("recycle valve", compressor.getOutletStream());
    double flow = compressor.getInletStream().getFlowRate("m3/hr");
    CompressorAntiSurgeApplication written = new CompressorAntiSurgeApplication("written flows");
    StageApplication writtenStage = written.addStage("stage 1");
    writtenStage.setDesignBasis(flow, flow / 1.05, 35.0);
    writtenStage.setRecycleDesign(0.10, 4.0, 1.0, 10.0);
    CompressorAntiSurgeApplication bound = new CompressorAntiSurgeApplication("bound flows");
    StageApplication boundStage = bound.addStage("stage 1");
    boundStage.setDesignBasis(10.5, 10.0, 35.0);
    boundStage.setRecycleDesign(0.10, 4.0, 1.0, 10.0);
    boundStage.bindTopology(null, compressor, valve, valve);
    Assertions.assertEquals(recycleCheck(written), recycleCheck(bound));
    Assertions.assertFalse(recycleCheck(bound).contains(" 0.0 s"));
  }

  /**
   * Finds the recycle check of a commissioning report.
   *
   * @param application application with one stage
   * @return evidence text
   */
  private static String recycleCheck(CompressorAntiSurgeApplication application) {
    return application.runCommissioningChecks().getChecks().stream()
        .filter(check -> check.getName().startsWith("Recycle response")).findFirst().get().getEvidence();
  }

  @Test
  void testSensorFaultDegradesScanButKeepsDeterministicResult() {
    CompressorAntiSurgeApplication application = new CompressorAntiSurgeApplication("fault tolerant train");
    StageApplication stage = application.addStage("stage 1");
    stage.setSignalFault(1, AdvancedAntiSurgeControlSystem.SensorFault.INVALID, 0.0);
    application.setRunningMode();

    ScanInput input = new ScanInput();
    input.putStageInput("stage 1", new StageScanInput(0.12, -0.01, 10500.0, 9000.0, 35.0));

    ScanResult result = application.scan(input, 0.25);

    Assertions.assertTrue(
        result.getStatus() == ApplicationStatus.HEALTHY || result.getStatus() == ApplicationStatus.DEGRADED);
    Assertions.assertTrue(Double.isFinite(result.getStageDecisions().get(0).getTotalRecycleDemand()));
    Assertions.assertEquals(CertificationStatus.NOT_CERTIFIED_FOR_PROTECTION, result.getCertificationStatus());
  }

  @Test
  void testScanAppliesCommandsToBoundRecycleValves() {
    Compressor compressor = buildTopologyCompressor();
    ThrottlingValve hotValve = new ThrottlingValve("hot recycle valve", compressor.getOutletStream());
    ThrottlingValve coldValve = new ThrottlingValve("cold recycle valve", compressor.getOutletStream());

    CompressorAntiSurgeApplication application = new CompressorAntiSurgeApplication("bound train");
    StageApplication stage = application.addStage("stage 1");
    stage.bindTopology(null, compressor, hotValve, coldValve);
    application.setRunningMode();
    application.getSupervisor().setDualValveActivation(0.05, -0.02);

    ScanInput input = new ScanInput();
    input.putStageInput("stage 1", new StageScanInput(0.02, -0.05, 8200.0, 9000.0, 35.0));
    ScanResult result = application.scan(input, 0.25);

    Assertions.assertEquals(result.getStageDecisions().get(0).getValveCommand().getHotValveOpening(),
        hotValve.getPercentValveOpening(), 1.0e-12);
    Assertions.assertEquals(result.getStageDecisions().get(0).getValveCommand().getColdValveOpening(),
        coldValve.getPercentValveOpening(), 1.0e-12);
    Assertions.assertTrue(hotValve.getPercentValveOpening() > 0.0);
  }

  @Test
  void testBoundTopologyCanRunBackCompressorSpeed() {
    Compressor compressor = buildTopologyCompressor();
    ThrottlingValve hotValve = new ThrottlingValve("speed hot recycle valve", compressor.getOutletStream());
    ThrottlingValve coldValve = new ThrottlingValve("speed cold recycle valve", compressor.getOutletStream());

    CompressorAntiSurgeApplication application = new CompressorAntiSurgeApplication("speed bound train");
    StageApplication stage = application.addStage("stage 1");
    CompressorAntiSurgeApplication.TopologyBinding binding = stage.bindTopology(null, compressor, hotValve, coldValve);
    binding.enableSpeedControl(70.0, 10.0, 8000.0, 12000.0, 200.0);
    application.setRunningMode();

    double initialSpeed = compressor.getSpeed();
    ScanInput input = new ScanInput();
    input.putStageInput("stage 1", new StageScanInput(0.02, -0.01, 8200.0, 9000.0, 35.0));
    application.scan(input, 1.0);

    Assertions.assertTrue(compressor.getSpeed() < initialSpeed);
    Assertions.assertTrue(compressor.getSpeed() >= 8000.0);
  }

  /** NeqSim-Colab issue 799: with one recycle valve, it gets the whole demand, also in surge. */
  @Test
  void onlyRecycleValveGetsTheWholeDemand() {
    for (boolean hot : new boolean[] {false, true}) {
      for (double margin : new double[] {0.10, 0.05, 0.02, 0.0, -0.10, -0.29}) {
        CompressorAntiSurgeApplication application = new CompressorAntiSurgeApplication("one valve");
        CompressorAntiSurgeApplication.StageApplication stage = application.addStage("stage");
        ThrottlingValve valve = new ThrottlingValve("recycle valve");
        stage.bindTopology(null, null, hot ? valve : null, hot ? null : valve);
        stage.setDesignBasis(1000.0 * (1.0 + margin), 1000.0, 20.0);
        CompressorAntiSurgeApplication.ScanResult result = application.scan(null, 1.0);
        double demand = result.getStageDecisions().get(0).getTotalRecycleDemand();
        Assertions.assertEquals(demand, valve.getPercentValveOpening(), 1.0e-9, "margin " + margin);
        if (margin <= 0.0) {
          Assertions.assertTrue(demand > 20.0, "margin " + margin + " demand " + demand);
        }
      }
    }
  }

  /** NeqSim-Colab issue 799: the checks see the operating point. 1 m3 and 2000 m3/h recycle take 1.8 s. */
  @Test
  void commissioningChecksUseTheOperatingPoint() {
    Object[][] cases = {{1500.0, "PASS", 36.0}, {1050.0, "WARN", 72.0}, {900.0, "FAIL", 18.0}};
    for (Object[] row : cases) {
      CompressorAntiSurgeApplication application = new CompressorAntiSurgeApplication("checks");
      CompressorAntiSurgeApplication.StageApplication stage = application.addStage("stage");
      stage.setRecycleDesign(0.10, 10.0, 1.0, 5.0);
      stage.setDesignBasis((Double) row[0], 1000.0, 20.0);
      CommissioningReport report = application.runCommissioningChecks();
      String margin = "";
      String response = "";
      for (CompressorAntiSurgeApplication.CommissioningCheck check : report.getChecks()) {
        if (check.getName().startsWith("Surge margin")) {
          margin = check.getStatus().toString();
        } else if (check.getName().startsWith("Recycle response")) {
          response = check.getEvidence();
          Assertions.assertEquals("WARN", check.getStatus().toString());
        }
      }
      Assertions.assertEquals(row[1], margin, row[0] + " m3/h");
      // 3600 V / (control flow - flow), and at the surge flow when no recycle is needed.
      Assertions.assertTrue(response.contains(String.format(java.util.Locale.ROOT, "%.1f s", (Double) row[2])),
          response);
      Assertions.assertFalse(report.allPassed());
    }
    CompressorAntiSurgeApplication empty = new CompressorAntiSurgeApplication("empty");
    empty.addStage("stage");
    Assertions.assertTrue(empty.runCommissioningChecks().getChecks().stream()
        .anyMatch(check -> check.getEvidence().contains("default flows")));
  }
}

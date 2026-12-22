package neqsim.process.lng;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.heatexchanger.LNGHeatExchanger;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.refrigeration.RefrigerationLevel;
import neqsim.process.equipment.refrigeration.RefrigerationSystem;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link LNGProcessBuilder} and {@link LNGProcessModel}.
 *
 * @author NeqSim contributors
 */
class LNGProcessBuilderTest {
  @ParameterizedTest
  @EnumSource(LNGProcessCycle.class)
  void testBuildsEverySupportedCycle(LNGProcessCycle cycle) {
    LNGProcessModel model = new LNGProcessBuilder().setName("test " + cycle).setCycle(cycle).setFeedFlowRate(20000.0)
        .setNumberOfZones(4).setAdaptiveRefinement(false).build();

    assertEquals(cycle, model.getCycle());
    assertNotNull(model.getProcessSystem());
    assertNotNull(model.getFeedStream());
    assertNotNull(model.getProductStream());
    assertNotNull(model.getFlashGasStream());
    assertSame(model.getProductStream(), model.getOutputStream(LNGProcessModel.LNG_OUTPUT));
    assertSame(model.getFlashGasStream(), model.getOutputStream(LNGProcessModel.FLASH_GAS_OUTPUT));
    assertEquals(2, model.getOutputStreams().size());
    assertTrue(model.getCompressors().size() >= 2);
    assertTrue(model.getCryogenicHeatExchangers().size() >= 1);

    LNGHeatExchanger mainExchanger = model.getCryogenicHeatExchangers()
        .get(model.getCryogenicHeatExchangers().size() - 1);
    double coldSideInletC = mainExchanger.getInStream(2).getTemperature("C");
    double specifiedFeedOutletC = mainExchanger.getOutTemperature(0);
    assertTrue(coldSideInletC < specifiedFeedOutletC,
        cycle + " cold-side warm start must be colder than the specified feed outlet");

    if (cycle == LNGProcessCycle.NITROGEN_EXPANDER) {
      assertEquals(1, model.getExpanders().size());
    } else {
      assertTrue(model.getExpanders().isEmpty());
    }
  }

  @RepeatedTest(3)
  @Tag("slow")
  void testSmrRouteRunsAndReportsPerformance() {
    LNGProcessModel model = new LNGProcessBuilder().setName("SMR smoke test").setCycle(LNGProcessCycle.SMR)
        .setFeedFlowRate(20000.0).setNumberOfZones(4).setAdaptiveRefinement(false).build();

    LNGProcessModel.Result result = model.run();

    assertFalse(model.getCryogenicHeatExchangers().isEmpty());
    LNGHeatExchanger mainExchanger = model.getCryogenicHeatExchangers()
        .get(model.getCryogenicHeatExchangers().size() - 1);
    assertEquals(0.0, mainExchanger.energyDiff(), 1.0e-3);
    assertEquals(3.0, mainExchanger.getTemperatureApproach(), 1.0e-3);

    assertTrue(Double.isFinite(result.getLNGMassFlowKgPerHour()));
    assertTrue(result.getLNGMassFlowKgPerHour() > 0.0);
    assertTrue(Double.isFinite(result.getLNGYield()));
    assertTrue(result.getLNGYield() > 0.0 && result.getLNGYield() <= 1.000001);
    assertTrue(Double.isFinite(result.getSpecificEnergyKWhPerKgLNG()));
    assertTrue(result.getSpecificEnergyKWhPerKgLNG() > 0.0);
    assertTrue(Double.isFinite(result.getProductTemperatureC()));
    assertTrue(result.getRunTimeMilliseconds() >= 0.0);
    assertNotNull(model.toJson());
  }

  @Test
  void testC3MrRouteRunsForPublicFeedReproduction() {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 60.0);
    fluid.addComponent("nitrogen", 0.005);
    fluid.addComponent("methane", 0.890);
    fluid.addComponent("ethane", 0.065);
    fluid.addComponent("propane", 0.025);
    fluid.addComponent("i-butane", 0.007);
    fluid.addComponent("n-butane", 0.008);
    fluid.setMixingRule("classic");

    LNGProcessModel model = new LNGProcessBuilder().setName("C3MR reproduction").setCycle(LNGProcessCycle.C3MR)
        .setFeedFluid(fluid).setFeedFlowRate(20000.0).setFeedTemperature(25.0).setFeedPressure(60.0)
        .setProductPressure(1.20).setTargetLiquefactionTemperature(-155.0).setMinimumApproach(3.0).setNumberOfZones(12)
        .setAdaptiveRefinement(true).setUseFlashWarmStart(true).setCompressorEfficiency(0.78).build();

    LNGProcessModel.Result result = model.run();

    assertTrue(Double.isFinite(result.getLNGMassFlowKgPerHour()));
    assertTrue(result.getLNGMassFlowKgPerHour() > 0.0);
    assertEquals(
        Math.abs(model.getCompressors().get(0).getPower("kW")) + Math.abs(model.getCompressors().get(1).getPower("kW")),
        result.getPropaneCompressorPowerKW(), 1.0e-6);
  }

  @Test
  void stagedPropanePrecoolingClosesHeatAndPowerBalances() {
    LNGProcessModel model = new LNGProcessBuilder().setCycle(LNGProcessCycle.C3MR).setPropanePrecoolingLevels(3)
        .setFeedFlowRate(20000.0).setNumberOfZones(6).setAdaptiveRefinement(false).build();
    LNGProcessModel.Result result = model.run();
    RefrigerationSystem propane = model.getEquipment(RefrigerationSystem.class).get(0);
    assertEquals(3, propane.getStages().size());
    for (RefrigerationLevel level : propane.getLevels()) {
      assertEquals(2, level.getLoads().size());
      assertTrue(level.getLoads().get(0).getDuty() > 0.0);
      assertTrue(level.getLoads().get(1).getDuty() > 0.0);
    }
    assertEquals(0.0, propane.getEnergyBalanceResidual(), 1.0);
    double mrKW = model.getCompressors().stream().mapToDouble(stage -> Math.abs(stage.getPower("kW"))).sum();
    assertEquals(mrKW, result.getMixedRefrigerantCompressorPowerKW(), 1.0e-6);
    assertEquals(propane.getCompressorPower("kW"), result.getPropaneCompressorPowerKW(), 1.0e-6);
    assertEquals(mrKW + propane.getCompressorPower("kW"),
        result.getSpecificEnergyKWhPerKgLNG() * result.getLNGMassFlowKgPerHour(), 1.0e-6);
    assertEquals(Math.min(3.0, model.getCryogenicHeatExchangers().get(0).getMITA()),
        result.getMinimumInternalTemperatureApproachC(), 1.0e-6);
    assertTrue(result.getLNGYield() > 0.0 && result.getLNGYield() <= 1.0);
    model.getFeedStream().setTemperature(-5.0, "C");
    model.run();
    assertEquals(0.0, propane.getLevels().get(0).getLoads().get(0).getDuty(), 0.1);
    assertEquals(-5.0, propane.getLevels().get(0).getLoads().get(0).getProcessOutletTemperature() - 273.15, 1.0e-6);
  }

  @Test
  void validatesPropaneLevelSelection() {
    assertThrows(IllegalArgumentException.class, () -> new LNGProcessBuilder().setPropanePrecoolingLevels(0));
    assertThrows(IllegalArgumentException.class, () -> new LNGProcessBuilder().setPropanePrecoolingLevels(5));
    assertThrows(IllegalStateException.class, () -> new LNGProcessBuilder().setPropanePrecoolingLevels(3).build());
  }

  @Test
  void testAcceptsLiveNeqSimFeedStream() {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 60.0);
    fluid.addComponent("methane", 0.92);
    fluid.addComponent("ethane", 0.08);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("external LNG feed", fluid);
    feed.setFlowRate(25000.0, "kg/hr");

    LNGProcessModel model = new LNGProcessBuilder().setName("integrated LNG").setFeedStream(feed).setNumberOfZones(4)
        .build();

    assertSame(feed, model.getFeedStream());
    feed.setFlowRate(30000.0, "kg/hr");
    assertEquals(30000.0, model.getFeedStream().getFlowRate("kg/hr"), 1.0e-9);
    model.registerOutputStream("CUSTOM_PRODUCT", feed);
    assertSame(feed, model.getOutputStream("CUSTOM_PRODUCT"));
  }

  @Test
  @Tag("slow")
  void sizesC3mrFromActualExchangerDuties() {
    LNGProcessBuilder builder = new LNGProcessBuilder().setName("C3MR").setCycle(LNGProcessCycle.C3MR)
        .setFeedFlowRate(20000.0).setFeedPressure(60.0).setNumberOfZones(6).setAdaptiveRefinement(false);
    // Size from the initial solve. The subsequent plant rerun can change the refrigerant loads.
    LNGProcessModel reference = builder.build();
    reference.run();
    LNGProcessModel model = builder.build();
    LNGProcessModel.CapacityResult result = model.autoSizeAndEvaluateCapacity(1.2);
    assertTrue(result.getAutoSizedEquipmentCount() >= 2);
    assertEquals(2, model.getCryogenicHeatExchangers().size());
    for (int i = 0; i < model.getCryogenicHeatExchangers().size(); i++) {
      LNGHeatExchanger exchanger = model.getCryogenicHeatExchangers().get(i);
      double designDuty = 1.2 * reference.getCryogenicHeatExchangers().get(i).getDuty();
      assertTrue(exchanger.isAutoSized());
      assertTrue(exchanger.isSpecificationMet());
      assertTrue(exchanger.getDuty() > 0.0);
      CapacityConstraint duty = exchanger.getCapacityConstraints().get("duty");
      assertNotNull(duty);
      assertEquals(designDuty, duty.getDesignValue(), 1.0);
      assertEquals(exchanger.getDuty() / duty.getDesignValue(), duty.getUtilization(), 1.0e-10);
      assertEquals(100.0 * duty.getUtilization(), result.getRankedUtilizationPercent().get(exchanger.getName()),
          1.0e-8);

      CapacityConstraint custom = new CapacityConstraint("custom", "W", ConstraintType.DESIGN).setDesignValue(1.0e8);
      exchanger.addCapacityConstraint(custom);
      double load = exchanger.getDuty();
      exchanger.autoSize(1.3);
      assertSame(custom, exchanger.getCapacityConstraints().get("custom"));
      assertEquals(1.3 * load, exchanger.getMaxDesignDuty(), 1.0e-6);
      assertEquals(1.0 / 1.3, exchanger.getCapacityConstraints().get("duty").getUtilization(), 1.0e-10);
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {6, 12, 24, 48})
  void reportsClosedCompositeAndExergyBalancesForC3mr(int zones) {
    LNGProcessModel model = new LNGProcessBuilder().setName("C3MR balance qualification").setCycle(LNGProcessCycle.C3MR)
        .setFeedFlowRate(20000.0).setFeedPressure(60.0).setNumberOfZones(zones).setAdaptiveRefinement(false).build();
    LNGProcessModel.Result result = model.run();
    double exchangerExergySumKW = 0.0;

    for (LNGHeatExchanger exchanger : model.getCryogenicHeatExchangers()) {
      double[][] hotCurve = exchanger.getHotCompositeCurve();
      double[][] coldCurve = exchanger.getColdCompositeCurve();
      int lastPoint = hotCurve.length - 1;
      double totalDutyKW = exchanger.getDuty() / 1000.0;
      assertTrue(exchanger.isSpecificationMet(),
          exchanger.getName() + " did not solve: " + exchanger.getSolverMessage());
      assertEquals(0.0, exchanger.getSolverEnergyBalanceResidualKW(), 1.0e-3,
          exchanger.getName() + " solver energy residual");
      assertEquals(totalDutyKW, coldCurve[lastPoint][0], 1.0, exchanger.getName() + " cold composite duty");
      assertEquals(totalDutyKW, hotCurve[lastPoint][0], 1.0, exchanger.getName() + " hot composite duty");
      assertTrue(exchanger.getCompositeCurveDutyResidualKW() <= 1.0e-3,
          exchanger.getName() + " composite endpoints must close after solver-duty reconciliation");
      if (exchanger.getName().contains("propane precooler")) {
        assertFalse(exchanger.isCompositeCurveClosureValid(),
            exchanger.getName() + " profile/solver mismatch must remain visible");
        assertTrue(exchanger.getCompositeCurveProfileCorrectionFraction() > 1.0e-3,
            exchanger.getName() + " must report nontrivial profile correction");
      } else {
        assertTrue(exchanger.isCompositeCurveClosureValid(), exchanger.getName() + " composite curve");
      }
      assertTrue(exchanger.isExergyBalanceValid(), exchanger.getName() + " exergy balance should be valid");
      exchangerExergySumKW += exchanger.getTotalExergyDestruction();
    }
    assertTrue(result.isExchangerExergyBalanceValid());
    assertEquals(exchangerExergySumKW, result.getExchangerExergyDestructionKW(), 1.0e-6);
  }

  @Test
  void rejectsMissingCryogenicStreamsAndInvalidDutyMargin() {
    LNGHeatExchanger exchanger = new LNGHeatExchanger("unconnected");
    assertThrows(IllegalStateException.class, () -> exchanger.autoSize(1.2));
    assertThrows(IllegalArgumentException.class, () -> exchanger.autoSize(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> exchanger.autoSize(0.8));
    assertFalse(exchanger.isAutoSized());
  }

  @Test
  void cannotSizeCryogenicExchangerFromUnbalancedFixedOutlets() {
    LNGHeatExchanger exchanger = new LNGHeatExchanger("unbalanced");
    SystemSrkEos nitrogen = new SystemSrkEos(373.15, 10.0);
    nitrogen.addComponent("nitrogen", 1.0);
    nitrogen.setMixingRule(2);
    Stream hot = new Stream("hot", nitrogen);
    hot.setFlowRate(5000.0, "kg/hr");
    hot.run();
    Stream cold = new Stream("cold", hot.getFluid().clone());
    cold.setTemperature(0.0, "C");
    cold.run();
    exchanger.addInStreamMSHE(hot, "hot", 40.0);
    exchanger.addInStreamMSHE(cold, "cold", 50.0);
    exchanger.run();
    assertFalse(exchanger.isSpecificationMet());
    assertThrows(IllegalStateException.class, () -> exchanger.autoSize(1.2));
    assertFalse(exchanger.isAutoSized());
  }

  @Test
  void testIntegratesPipelineWithProcessCapacityFramework() {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 70.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    fluid.setMixingRule("classic");
    Stream supply = new Stream("pipeline supply", fluid);
    supply.setFlowRate(20000.0, "kg/hr");

    ProcessSystem integratedProcess = new ProcessSystem("integrated LNG plant");
    integratedProcess.add(supply);
    PipeBeggsAndBrills feedPipeline = new PipeBeggsAndBrills("LNG feed pipeline", supply);
    feedPipeline.setLength(20000.0);
    feedPipeline.setDiameter(0.35);
    feedPipeline.addCapacityConstraint(new CapacityConstraint("pipelineThroughput", "kg/hr", ConstraintType.DESIGN)
        .setDesignValue(25000.0).setCurrentValue(20000.0));
    integratedProcess.add(feedPipeline);

    LNGProcessModel model = new LNGProcessBuilder().setName("pipeline integrated LNG")
        .setUpstreamProcess(integratedProcess, feedPipeline.getOutletStream()).setNumberOfZones(4).build();
    LNGProcessModel.CapacityResult capacity = model.evaluateCapacity();

    assertSame(integratedProcess, model.getProcessSystem());
    assertSame(feedPipeline.getOutletStream(), model.getFeedStream());
    assertEquals("LNG feed pipeline", capacity.getBottleneck().getEquipmentName());
    assertEquals(80.0, capacity.getRankedUtilizationPercent().get("LNG feed pipeline"), 1.0e-9);
    assertFalse(capacity.isAnyEquipmentOverloaded());
    assertNotNull(capacity.getUtilizationSnapshotJson());
    assertNotNull(capacity.getDesignReportJson());
    assertTrue(capacity.getDesignReportJson().contains("\"sizingDataAvailable\": false"));
  }

  @Test
  void testProfessionalFlowsheetExposesColumnsRecyclesAndProducts() {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 65.0);
    fluid.addComponent("nitrogen", 0.01);
    fluid.addComponent("methane", 0.82);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.05);
    fluid.addComponent("n-butane", 0.025);
    fluid.addComponent("n-pentane", 0.015);
    fluid.setMixingRule("classic");
    Stream inlet = new Stream("conditioned rich gas", fluid);
    inlet.setFlowRate(30000.0, "kg/hr");

    ProcessSystem plant = new ProcessSystem("professional LNG flowsheet");
    plant.add(inlet);
    DistillationColumn scrubColumn = new DistillationColumn("heavy hydrocarbon scrub column", 8, true, true);
    scrubColumn.addFeedStream(inlet, 4);
    scrubColumn.setCondenserTemperature(-35.0, "C");
    scrubColumn.setReboilerTemperature(65.0, "C");
    plant.add(scrubColumn);

    StreamInterface treatedGas = scrubColumn.getGasOutStream();
    StreamInterface ngl = scrubColumn.getLiquidOutStream();
    LNGProcessModel model = new LNGProcessBuilder().setName("professional C3MR train").setCycle(LNGProcessCycle.C3MR)
        .setUpstreamProcess(plant, treatedGas).setNumberOfZones(4).build().registerOutputStream("NGL", ngl);

    assertSame(plant, model.getProcessSystem());
    assertSame(treatedGas, model.getFeedStream());
    assertSame(ngl, model.getOutputStream("NGL"));
    assertEquals(3, model.getOutputStreams().size());
    assertEquals(1, model.getEquipment(DistillationColumn.class).size());
    assertTrue(model.getEquipment(Compressor.class).size() >= 4);
    assertTrue(model.getEquipment(Recycle.class).size() >= 2);
    assertTrue(model.getEquipment().contains(scrubColumn));
    assertThrows(IllegalArgumentException.class, () -> model.getEquipment(null));
  }

  @Test
  void testRejectsInvalidConfiguration() {
    LNGProcessBuilder builder = new LNGProcessBuilder();

    assertThrows(IllegalArgumentException.class, () -> builder.setCycle(null));
    assertThrows(IllegalArgumentException.class, () -> builder.setFeedFlowRate(0.0));
    assertThrows(IllegalArgumentException.class, () -> builder.setFeedPressure(-1.0));
    assertThrows(IllegalArgumentException.class, () -> builder.setNumberOfZones(1));
    assertThrows(IllegalArgumentException.class, () -> builder.setFeedStream(null));
    assertThrows(IllegalArgumentException.class, () -> builder.setUpstreamProcess(null, null));
    assertThrows(IllegalArgumentException.class, () -> builder.setCompressorEfficiency(1.1));
  }
}

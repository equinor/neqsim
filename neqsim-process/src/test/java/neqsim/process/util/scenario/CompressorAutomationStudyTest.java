package neqsim.process.util.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import com.google.gson.Gson;
import neqsim.process.equipment.separator.SeparatorTransientEnergyBalanceReport;
import neqsim.process.measurementdevice.LevelTransmitter;
import neqsim.process.measurementdevice.SensorFaultType;

/**
 * Native source-identity, finite-inventory and safety-response regressions for the compressor template.
 *
 * @author NeqSim
 * @version 1.0
 */
class CompressorAutomationStudyTest {
  /** Rejects unusable user composition rather than silently replacing the declared basis. */
  @Test
  void rejectsInvalidCompositionAndCopiesGovernedInputs() {
    CompressorAutomationStudy.Design invalid = new CompressorAutomationStudy.Design();
    Map<String, Double> fractions = new LinkedHashMap<String, Double>();
    fractions.put("methane", Double.NaN);
    invalid.setComposition(fractions);
    assertThrows(IllegalArgumentException.class, () -> CompressorAutomationStudy.create(invalid));
    CompressorAutomationStudy.Design design = new CompressorAutomationStudy.Design();
    CompressorAutomationStudy.Train train = CompressorAutomationStudy.create(design);
    design.setFeedTemperatureK(400.0);
    assertEquals(333.15, train.getDesign().getFeedTemperatureK(), 0.0);
    assertTrue((Boolean) train.snapshot().get("gasCvApplicable"));
  }

  /** Verifies actual recycle source references survive native deep copy without sharing mutable hardware. */
  @Test
  void copiedTrainRetainsActualRecycleAndIndependentHardware() {
    CompressorAutomationStudy.Train original = CompressorAutomationStudy.create(new CompressorAutomationStudy.Design());
    CompressorAutomationStudy.Train copy = original.copy();
    assertNotSame(original.getAntiSurgeValve(), copy.getAntiSurgeValve());
    assertSame(copy.getCompressor(), copy.getAntiSurgeController().getCompressor());
    assertSame(copy.getAntiSurgeValve(), copy.getAntiSurgeController().getRecycleValve());
    assertEquals("30-COLD-RECYCLE", copy.getAntiSurgeValve().getOutletStream().getName());
    copy.getAntiSurgeValve().setPercentValveOpening(25.0);
    assertEquals(0.0, original.getAntiSurgeValve().getPercentValveOpening(), 0.0);
  }

  /** Checks exact consumed ledger rates, independent energy arithmetic and physical UUID idempotency. */
  @Test
  @SuppressWarnings("unchecked")
  void finiteStepExportsConsumedEnergyAndDoesNotRepeatPhysicalUuid() {
    CompressorAutomationStudy.Train train = CompressorAutomationStudy.create(new CompressorAutomationStudy.Design());
    train.initializeDynamics();
    UUID id = UUID.randomUUID();
    train.getProcess().runTransient(0.1, id);
    Map<String, Object> boundary = train.getLastBoundary();
    SeparatorTransientEnergyBalanceReport ledger = train.getDischargeScrubber().getLastTransientEnergyBalanceReport();
    Map<String, Object> inlet = (Map<String, Object>) boundary.get("dischargeInlet");
    Map<String, Object> gas = (Map<String, Object>) boundary.get("dischargeGasOutlet");
    Map<String, Object> liquid = (Map<String, Object>) boundary.get("dischargeLiquidOutlet");
    assertEquals(ledger.getInletEnthalpyRateW(), ((Number) inlet.get("enthalpyW")).doubleValue(), 0.0);
    assertEquals(ledger.getGasOutletEnthalpyRateW(), ((Number) gas.get("enthalpyW")).doubleValue(), 0.0);
    assertEquals(ledger.getLiquidOutletEnthalpyRateW(), ((Number) liquid.get("enthalpyW")).doubleValue(), 0.0);
    Map<String, Object> before = (Map<String, Object>) boundary.get("dischargeBefore");
    Map<String, Object> after = (Map<String, Object>) boundary.get("dischargeAfter");
    double observed = ((Number) after.get("internalEnergyJ")).doubleValue()
        - ((Number) before.get("internalEnergyJ")).doubleValue();
    double transfer = 0.1 * (ledger.getInletEnthalpyRateW() - ledger.getGasOutletEnthalpyRateW()
        - ledger.getLiquidOutletEnthalpyRateW() + ledger.getHeatInputRateW());
    assertEquals(transfer + ledger.getLocalVuDefectJ(), observed, 1.0e-5);
    Map<String, Object> compressorInlet = (Map<String, Object>) boundary.get("compressorInlet");
    Map<String, Object> compressorOutlet = (Map<String, Object>) boundary.get("compressorOutlet");
    double fluidEnthalpyRise = ((Number) compressorOutlet.get("enthalpyW")).doubleValue()
        - ((Number) compressorInlet.get("enthalpyW")).doubleValue();
    assertEquals(((Number) boundary.get("compressorPowerConsumedW")).doubleValue(), fluidEnthalpyRise, 1.0e-5);
    assertTrue((Boolean) boundary.get("compressorFluidWorkApplicable"));
    double time = train.getProcess().getTime();
    assertTrue(train.getSuctionScrubber().getLastTransientEnergyBalanceReport().isComplete());
    long count = ledger.getAcceptedStepCount();
    train.getProcess().runTransient(0.1, id);
    assertEquals(time, train.getProcess().getTime(), 0.0);
    assertEquals(count, train.getDischargeScrubber().getLastTransientEnergyBalanceReport().getAcceptedStepCount());
    assertTrue((Boolean) train.snapshot().get("gasCvApplicable"));
    assertTrue(new Gson().toJson(train.snapshot()).startsWith("{"));
  }

  /** A seated check valve removes margin credit until a fresh scan after forward flow returns. */
  @Test
  void automaticControlRecoversAfterCheckValveSeats() {
    CompressorAutomationStudy.Train train = CompressorAutomationStudy.create(new CompressorAutomationStudy.Design());
    train.initializeDynamics();
    train.getAntiSurgeController().setPredictiveActionEnabled(true);
    train.getAntiSurgeController().setPredictionHorizon(1.0);
    UUID normal = UUID.randomUUID();
    Map<String, Object> initial = advanceWithCrackingPressure(train, 0.0, normal);
    assertTrue(((Number) initial.get("validatedMargin")).doubleValue() > 0.0);

    UUID seat = UUID.randomUUID();
    Map<String, Object> seated = advanceWithCrackingPressure(train, 10.0, seat);
    assertEquals("RUNNING", seated.get("compressorState"));
    assertEquals(Boolean.FALSE, seated.get("checkValveOpen"));
    assertEquals(0.0, seated.get("compressorMassFlowKgS"));
    assertNull(seated.get("validatedMargin"));
    assertTrue(train.getSurgeMeasurement().hasTransientSample(seat));
    assertEquals(train.getAntiSurgeController().getMeasuredValue(),
        ((Map<?, ?>) seated.get("measurements")).get("30-XY-100"));

    UUID reopen = UUID.randomUUID();
    Map<String, Object> reopened = advanceWithCrackingPressure(train, 0.0, reopen);
    assertEquals(Boolean.TRUE, reopened.get("checkValveOpen"));
    assertTrue(((Number) reopened.get("compressorMassFlowKgS")).doubleValue() > 0.0);
    assertEquals(0.0, ((Number) reopened.get("compressorFlowClosureResidualKgS")).doubleValue(), 1.0e-8);
    assertTrue(train.getAntiSurgeController().isActive());
    assertTrue(train.getAntiSurgeController().hasRunTransient(reopen));
    assertEquals(100.0, reopened.get("asvCommandPercent"));
    double opening = train.getAntiSurgeValve().getPercentValveOpening();
    assertEquals(100.0 * 0.1 / train.getAntiSurgeValve().getOpeningTravelTime(), opening, 1.0e-9);
    assertNull(reopened.get("validatedMargin"));
    assertNull(((Map<?, ?>) reopened.get("measurements")).get("30-XY-100"));
    Map<?, ?> reference = (Map<?, ?>) reopened.get("surgeReferenceAtSample");
    assertEquals(reopen.toString(), reference.get("physicalStepIdentifier"));
    assertEquals("NO_FORWARD_FLOW", reference.get("unavailableReason"));
    assertEquals(Boolean.FALSE, reference.get("withinMap"));
    assertFalse(train.getSurgeMeasurement().hasTransientSample(reopen));
    assertTrue(Double.isNaN(train.getAntiSurgeController().getMeasuredValue()));
    assertTrue(Double.isNaN(train.getAntiSurgeController().getPredictedMargin()));
    assertThrows(IllegalStateException.class,
        () -> train.getAntiSurgeController().runTransient(opening, 0.1, UUID.randomUUID()));
    train.getProcess().runTransient(0.1, reopen);
    assertEquals(reopened, train.snapshot());

    UUID recovered = UUID.randomUUID();
    Map<String, Object> controlled = advanceWithCrackingPressure(train, 0.0, recovered);
    assertTrue(train.getSurgeMeasurement().hasTransientSample(recovered));
    assertTrue(train.getSurgeMeasurement().isLastReferenceWithinMap());
    assertEquals(train.getSurgeMeasurement().getTransientSample(), train.getAntiSurgeController().getMeasuredValue());
    assertEquals(train.getSurgeMeasurement().getTransientSample(), train.getAntiSurgeController().getPredictedMargin());
    assertEquals(0.0, train.getAntiSurgeController().getFilteredMarginRate());
    assertTrue(((Number) controlled.get("validatedMargin")).doubleValue() > 0.0);
    assertEquals(0.0, controlled.get("asvCommandPercent"));
    assertTrue(train.getAntiSurgeValve().getPercentValveOpening() < opening);
  }

  /**
   * Advances one physical step and reconciles both vessel inventories with the consumed stream boundaries.
   *
   * @param train active synthetic train
   * @param pressure check-valve cracking pressure in bar
   * @param id physical-step identifier
   * @return end-of-step snapshot
   */
  private static Map<String, Object> advanceWithCrackingPressure(CompressorAutomationStudy.Train train, double pressure,
      UUID id) {
    train.getDischargeCheckValve().setCrackingPressure(pressure);
    train.getProcess().runTransient(0.1, id);
    Map<String, Object> boundary = train.getLastBoundary();
    for (String vessel : Arrays.asList("suction", "discharge")) {
      double net = boundaryValue(boundary, vessel + "Inlet", "massKgS")
          - boundaryValue(boundary, vessel + "GasOutlet", "massKgS")
          - boundaryValue(boundary, vessel + "LiquidOutlet", "massKgS");
      assertEquals(0.1 * net,
          boundaryValue(boundary, vessel + "After", "massKg") - boundaryValue(boundary, vessel + "Before", "massKg"),
          1.0e-8, vessel);
    }
    Map<String, Object> snapshot = train.snapshot();
    assertEquals(id.toString(), snapshot.get("physicalStepId"));
    return snapshot;
  }

  /**
   * Reads a numeric entry from the captured vessel boundary.
   *
   * @param boundary accepted physical-step boundary
   * @param stream inventory or stream name
   * @param key scalar field name
   * @return value in the named field's units
   */
  private static double boundaryValue(Map<String, Object> boundary, String stream, String key) {
    return ((Number) ((Map<?, ?>) boundary.get(stream)).get(key)).doubleValue();
  }

  /** Explicit level units retain native sample-and-hold and independently injected SIS faults. */
  @Test
  void fractionAliasPreservesHeldLevelAndSeparatesSisObject() {
    CompressorAutomationStudy.Train train = CompressorAutomationStudy.create(new CompressorAutomationStudy.Design());
    LevelTransmitter bpcs = (LevelTransmitter) train.getProcess().getMeasurementDevice("30-LT-100");
    LevelTransmitter sis = (LevelTransmitter) train.getProcess().getMeasurementDevice("30-LT-102");
    assertNotSame(bpcs, sis);
    double originalBpcs = bpcs.getMeasuredValue("fraction");
    sis.setFault(SensorFaultType.STUCK_AT_VALUE, 0.9);
    UUID id = UUID.randomUUID();
    sis.sampleTransient(0.1, id);
    assertEquals(0.9, sis.getTransientSample("fraction"), 0.0);
    assertEquals(sis.getTransientSample(""), sis.getTransientSample("fraction"), 0.0);
    assertEquals(originalBpcs, bpcs.getMeasuredValue("fraction"), 0.0);
    assertThrows(RuntimeException.class, () -> sis.getTransientSample("metres"));
  }

  /** Shutdown must traverse actual zero flow and retain a complete native successful hold window. */
  @Test
  void manualShutdownCompletesAfterNativeNrvSeats() {
    CompressorAutomationStudy.Train train = CompressorAutomationStudy.create(new CompressorAutomationStudy.Design());
    CompressorAutomationStudy.Result result = CompressorAutomationStudy.run(train,
        new CompressorAutomationStudy.CaseDefinition(CompressorAutomationStudy.Profile.MANUAL_ESD, 0.1, 6.2, 1.0));
    assertTrue(result.getNativeResult().isPassed(), result.getNativeResult().toMap().toString());
    boolean observedForwardFlow = false;
    boolean observedSeatedValve = false;
    for (Map<String, Object> sample : result.getSamples()) {
      if (Boolean.TRUE.equals(sample.get("forwardCompressorFlow"))) {
        observedForwardFlow = true;
        assertTrue(Math.abs(((Number) sample.get("compressorFlowClosureResidualKgS")).doubleValue()) <= 1.0e-8);
      } else {
        observedSeatedValve = true;
        assertEquals(0, sample.get("rootIterations"));
        assertEquals(0.0, ((Number) sample.get("compressorMassFlowKgS")).doubleValue(), 0.0);
        assertNull(sample.get("compressorFlowClosureResidualKgS"));
      }
    }
    assertTrue(observedForwardFlow && observedSeatedValve);
    assertEquals(0.0, result.getConfiguredTrain().getCompressor().getSpeed(), 0.0);
    assertEquals(100.0, result.getConfiguredTrain().getAntiSurgeValve().getPercentValveOpening(), 0.0);
    assertEquals(0.0, result.getConfiguredTrain().getCompressor().getInletStream().getFlowRate("kg/sec"), 0.0);
    assertEquals(0.0,
        ((Number) result.getConfiguredTrain().getLastBoundary().get("compressorPowerConsumedW")).doubleValue(), 0.0);
    assertFalse((Boolean) result.getConfiguredTrain().getLastBoundary().get("compressorFluidWorkApplicable"));
    assertTrue(result.getConfiguredTrain().getLastBoundary().containsKey("compressorNativePowerDiagnosticW"));
  }

  /** Fault preflight uses the exact runner-owned copy and retains native failed-case evidence. */
  @Test
  void declaredStuckActuatorSurvivesConfiguredCopyInspection() {
    CompressorAutomationStudy.Train train = CompressorAutomationStudy.create(new CompressorAutomationStudy.Design());
    CompressorAutomationStudy.CaseDefinition definition = new CompressorAutomationStudy.CaseDefinition(
        CompressorAutomationStudy.Profile.ASV_TRIP_FAILED, 0.2, 6.2, 1.0);
    boolean[] observed = {false};
    CompressorAutomationStudy.CaseBundle bundle = CompressorAutomationStudy.createCase(train, definition,
        (configured, declared) -> {
          assertFalse(configured.getAntiSurgeValve().isActuatorAvailable());
          assertEquals(CompressorAutomationStudy.Profile.ASV_TRIP_FAILED, declared.getProfile());
          observed[0] = true;
        });
    CompressorAutomationStudy.Result result = bundle.run();
    assertTrue(observed[0]);
    assertSame(bundle.getNativeResult(), result.getNativeResult());
    assertFalse(result.getSamples().isEmpty());
    assertFalse(result.getNativeResult().isPassed());
    assertTrue(((java.util.List<?>) result.getNativeResult().toMap().get("errors")).isEmpty());
    assertFalse(result.getNativeResult().getCriterionResults().get("RECYCLE_FAIL_OPEN").isPassed());
    assertTrue(new Gson().toJson(result.toMap()).contains("RECYCLE_FAIL_OPEN"));
    assertFalse(train.getAntiSurgeValve().getPercentValveOpening() > 0.0);
  }

  /** Blocked export and control-air loss retain distinct physical initiators and quantitative outcomes. */
  @Tag("slow")
  @Test
  @SuppressWarnings("unchecked")
  void blockedOutletAndControlAirLossProduceTraceableMetrics() {
    CompressorAutomationStudy.Design design = new CompressorAutomationStudy.Design();
    design.setMetricPressureToleranceBar(0.5);
    design.setMetricTemperatureToleranceK(1.0);
    design.setMetricLevelToleranceFraction(0.01);
    design.setMetricSettlingHoldSeconds(2.0);
    CompressorAutomationStudy.Result blocked = CompressorAutomationStudy.run(CompressorAutomationStudy.create(design),
        new CompressorAutomationStudy.CaseDefinition(CompressorAutomationStudy.Profile.BLOCKED_OUTLET, 0.1, 12.0, 1.0));
    assertEquals(Arrays.asList("REQ-COMPRESSOR-BLOCKED_OUTLET"), blocked.getNativeResult().getRequirementIds());
    assertEquals(0.0, blocked.getConfiguredTrain().getExportValve().getPercentValveOpening(), 0.1);
    Map<String, Object> blockedMap = blocked.toMap();
    Map<String, Object> metrics = (Map<String, Object>) blockedMap.get("quantitativeMetrics");
    Map<String, Object> pressure = (Map<String, Object>) metrics.get("dischargePressure");
    Map<String, Object> safeguarding = (Map<String, Object>) metrics.get("safeguarding");
    Map<String, Object> routing = (Map<String, Object>) metrics.get("routing");
    Map<String, Object> relief = (Map<String, Object>) routing.get("reliefAndDisposal");
    assertEquals(20.8914, ((Number) pressure.get("integralAbsoluteError")).doubleValue(), 1.0e-4);
    assertEquals(62.4539, ((Number) pressure.get("peak")).doubleValue(), 1.0e-4);
    assertEquals(32.7311, ((Number) routing.get("recycledMassAfterEventKg")).doubleValue(), 1.0e-4);
    assertNull(safeguarding.get("firstVoteSeconds"));
    assertNull(safeguarding.get("detectionToActionSeconds"));
    assertEquals("NOT_EVALUATED", relief.get("status"));
    assertEquals("NO_CONNECTED_PSV_BLOWDOWN_OR_FLARE_MODEL_IN_SYNTHETIC_TRAIN", relief.get("reason"));

    CompressorAutomationStudy.Result airLoss = CompressorAutomationStudy.run(CompressorAutomationStudy.create(design),
        new CompressorAutomationStudy.CaseDefinition(CompressorAutomationStudy.Profile.CONTROL_AIR_LOSS, 0.1, 6.2,
            1.0));
    assertEquals(0.0, airLoss.getConfiguredTrain().getInletValve().getPercentValveOpening(), 0.1);
    assertEquals(0.0, airLoss.getConfiguredTrain().getExportValve().getPercentValveOpening(), 0.1);
    assertEquals(100.0, airLoss.getConfiguredTrain().getAntiSurgeValve().getPercentValveOpening(), 0.1);
    assertFalse(airLoss.getNativeResult().getCriterionResults().get("SHAFT_STOP").isPassed());
    Map<String, Object> airMetrics = (Map<String, Object>) airLoss.toMap().get("quantitativeMetrics");
    Map<String, Object> airSafeguarding = (Map<String, Object>) airMetrics.get("safeguarding");
    Map<String, Object> airPressure = (Map<String, Object>) airMetrics.get("dischargePressure");
    Map<String, Object> airTemperature = (Map<String, Object>) airMetrics.get("coolerOutletTemperature");
    Map<String, Object> airRouting = (Map<String, Object>) airMetrics.get("routing");
    assertEquals(59.9984, ((Number) airPressure.get("peak")).doubleValue(), 1.0e-4);
    assertEquals(7.22064, ((Number) airPressure.get("integralAbsoluteError")).doubleValue(), 1.0e-5);
    assertEquals(4.29857, ((Number) airTemperature.get("overshoot")).doubleValue(), 1.0e-5);
    assertEquals(48.7147, ((Number) airRouting.get("recycledMassAfterEventKg")).doubleValue(), 1.0e-4);
    assertNull(airSafeguarding.get("sustainedSafeStateAfterEventSeconds"));
  }
}

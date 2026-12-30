package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.costestimation.heatexchanger.BAHXCostEstimator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.lng.LNGProcessBuilder;
import neqsim.process.lng.LNGProcessCycle;
import neqsim.process.lng.LNGProcessModel;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.mechanicaldesign.heatexchanger.BAHXMechanicalDesign;
import neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerDesignFeasibilityReport;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for {@link LNGHeatExchanger}.
 *
 * <p>
 * Covers P1-P10 features: rigorous H-T curves, per-stream DP, exergy analysis, adaptive refinement, Manglik-Bergles
 * j/f, Lockhart-Martinelli two-phase DP, dynamic transient, core sizing, freeze-out detection, flow maldistribution,
 * thermal stress, and mercury risk.
 * </p>
 *
 * @author NeqSim
 */
class LNGHeatExchangerTest {
  private static final Logger logger = LogManager.getLogger(LNGHeatExchangerTest.class);

  /** Create a standard hot feed gas stream for reuse in tests. */
  private Stream createHotStream() {
    SystemInterface hotFluid = new SystemSrkEos(273.15 + 30.0, 50.0);
    hotFluid.addComponent("methane", 0.90);
    hotFluid.addComponent("ethane", 0.05);
    hotFluid.addComponent("propane", 0.03);
    hotFluid.addComponent("nitrogen", 0.02);
    hotFluid.setMixingRule("classic");

    Stream hotStream = new Stream("hot_feed", hotFluid);
    hotStream.setFlowRate(100000.0, "kg/hr");
    hotStream.setTemperature(30.0, "C");
    hotStream.setPressure(50.0, "bara");
    return hotStream;
  }

  /** Create a standard cold refrigerant stream for reuse in tests. */
  private Stream createColdStream() {
    SystemInterface coldFluid = new SystemSrkEos(273.15 - 160.0, 3.0);
    coldFluid.addComponent("methane", 0.40);
    coldFluid.addComponent("ethane", 0.30);
    coldFluid.addComponent("propane", 0.30);
    coldFluid.setMixingRule("classic");

    Stream coldStream = new Stream("cold_ref", coldFluid);
    coldStream.setFlowRate(150000.0, "kg/hr");
    coldStream.setTemperature(-33.0, "C");
    coldStream.setPressure(3.0, "bara");
    return coldStream;
  }

  /** Run a process with the given HX and its input streams. */
  private void runHX(LNGHeatExchanger hx, Stream... streams) {
    ProcessSystem process = new ProcessSystem();
    for (Stream s : streams) {
      process.add(s);
    }
    process.add(hx);
    process.run();
  }

  @Test
  void testBasicLNGHeatExchanger() {
    Stream hotStream = createHotStream();
    Stream coldStream = createColdStream();

    LNGHeatExchanger lngHX = new LNGHeatExchanger("MCHE",
        Arrays.asList((StreamInterface) hotStream, (StreamInterface) coldStream));

    lngHX.setNumberOfZones(10);
    assertEquals(10, lngHX.getNumberOfZones());
    lngHX.setExchangerType("BAHX");
    assertEquals("BAHX", lngHX.getExchangerType());

    runHX(lngHX, hotStream, coldStream);

    double mita = lngHX.getMITA();
    assertTrue(mita >= 0.0, "MITA should be non-negative, got: " + mita);
  }

  @Test
  void testStreamClassification() {
    SystemInterface fluid1 = new SystemSrkEos(273.15 + 20.0, 50.0);
    fluid1.addComponent("methane", 1.0);
    fluid1.setMixingRule("classic");

    Stream s1 = new Stream("warm", fluid1);
    s1.setFlowRate(50000.0, "kg/hr");
    s1.setTemperature(20.0, "C");
    s1.setPressure(50.0, "bara");

    SystemInterface fluid2 = new SystemSrkEos(273.15 - 100.0, 3.0);
    fluid2.addComponent("methane", 0.5);
    fluid2.addComponent("ethane", 0.5);
    fluid2.setMixingRule("classic");

    Stream s2 = new Stream("cold", fluid2);
    s2.setFlowRate(50000.0, "kg/hr");
    s2.setTemperature(-100.0, "C");
    s2.setPressure(3.0, "bara");

    LNGHeatExchanger hx = new LNGHeatExchanger("test_hx", Arrays.asList((StreamInterface) s1, (StreamInterface) s2));
    hx.setNumberOfZones(5);

    runHX(hx, s1, s2);

    double[][] hotCurve = hx.getHotCompositeCurve();
    hx.getColdCompositeCurve();
    double mita = hx.getMITA();
    assertTrue(mita >= 0.0 || hotCurve == null, "MITA should be valid or curves absent");
  }

  @Test
  void testPressureDropAndExergy() {
    Stream hotStream = createHotStream();
    Stream coldStream = createColdStream();

    LNGHeatExchanger lngHX = new LNGHeatExchanger("MCHE-PD");
    lngHX.addInStream(hotStream);
    lngHX.addInStream(coldStream);
    lngHX.setNumberOfZones(10);
    lngHX.setStreamPressureDrop(0, 2.0);
    lngHX.setStreamPressureDrop(1, 0.5);
    assertEquals(2.0, lngHX.getStreamPressureDrop(0), 1e-10);
    assertEquals(0.5, lngHX.getStreamPressureDrop(1), 1e-10);
    assertEquals(0.0, lngHX.getStreamPressureDrop(5), 1e-10);

    lngHX.setReferenceTemperature(15.0);
    assertEquals(15.0, lngHX.getReferenceTemperature(), 0.01);
    assertThrows(IllegalArgumentException.class, () -> lngHX.setReferenceTemperature(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> lngHX.setReferenceTemperature(-273.15));

    runHX(lngHX, hotStream, coldStream);

    double mita = lngHX.getMITA();
    assertTrue(mita > 0.0, "MITA should be positive, got: " + mita);

    double etaII = lngHX.getSecondLawEfficiency();
    assertTrue(etaII > 0.0 && etaII <= 1.0, "Second-law efficiency should be in (0,1], got: " + etaII);

    double totalEx = lngHX.getTotalExergyDestruction();
    assertTrue(totalEx > 0.0, "Total exergy destruction should be positive, got: " + totalEx);

    double[] exZones = lngHX.getExergyDestructionPerZone();
    assertEquals(10, exZones.length, "Exergy array should match zone count");
    for (int z = 0; z < exZones.length; z++) {
      assertTrue(exZones[z] >= 0.0, "Per-zone exergy destruction should be non-negative at zone " + z);
    }

    int mitaZ = lngHX.getMITAZoneIndex();
    assertTrue(mitaZ >= 0 && mitaZ < 10, "MITA zone index should be valid");
  }

  // ══════════════════════════════════════════════════════════════════
  // P4: Adaptive zone refinement
  // ══════════════════════════════════════════════════════════════════

  @Test
  void testAdaptiveZoneRefinement() {
    Stream hotStream = createHotStream();
    Stream coldStream = createColdStream();

    LNGHeatExchanger hx = new LNGHeatExchanger("MCHE-adaptive");
    hx.addInStream(hotStream);
    hx.addInStream(coldStream);
    hx.setNumberOfZones(10);
    hx.setAdaptiveRefinement(true);
    hx.setMaxAdaptiveZones(50);
    hx.setAdaptiveThresholdFactor(1.5);
    hx.setReuseZoneFlashState(true);

    assertTrue(hx.getAdaptiveRefinement());
    assertTrue(hx.getReuseZoneFlashState());
    assertEquals(50, hx.getMaxAdaptiveZones());
    assertEquals(1.5, hx.getAdaptiveThresholdFactor(), 1e-10);

    runHX(hx, hotStream, coldStream);

    // After adaptive refinement, the composite curves may have more points
    double[][] hotCurve = hx.getHotCompositeCurve();
    assertNotNull(hotCurve);
    // With adaptive refinement, at least the original 11 points
    assertTrue(hotCurve.length >= 11, "Adaptive refinement should produce >= 11 points, got: " + hotCurve.length);

    double mita = hx.getMITA();
    assertTrue(mita >= 0.0, "MITA should be non-negative after adaptive refinement");

    double etaII = hx.getSecondLawEfficiency();
    assertTrue(etaII > 0.0 && etaII <= 1.0, "eta_II should be valid after adaptive refinement");
  }

  // ══════════════════════════════════════════════════════════════════
  // P5: Manglik-Bergles fin correlations
  // ══════════════════════════════════════════════════════════════════

  @Test
  void testFinGeometryAndCorrelations() {
    // Test FinGeometry inner class
    LNGHeatExchanger.FinGeometry fin = new LNGHeatExchanger.FinGeometry();
    assertEquals("offset-strip", fin.getType());
    assertEquals(0.006, fin.getFinHeight(), 1e-6);
    assertEquals(0.0003, fin.getFinThickness(), 1e-6);
    assertEquals(0.0016, fin.getFinPitch(), 1e-6);
    assertEquals(0.003, fin.getStripLength(), 1e-6);

    // Test constructor with parameters
    LNGHeatExchanger.FinGeometry fin2 = new LNGHeatExchanger.FinGeometry(0.008, 0.002, 0.0004, 0.004);
    assertEquals(0.008, fin2.getFinHeight(), 1e-6);
    assertEquals(0.002, fin2.getFinPitch(), 1e-6);

    // Hydraulic diameter should be positive
    double dh = fin.getHydraulicDiameter();
    assertTrue(dh > 0.0, "Hydraulic diameter should be positive, got: " + dh);
    assertTrue(dh < 0.01, "Hydraulic diameter should be < 10mm for BAHX fins, got: " + dh);

    // Sigma and beta
    double sigma = fin.getSigma();
    assertTrue(sigma > 0.0 && sigma < 1.0, "Sigma should be between 0 and 1, got: " + sigma);
    double beta = fin.getBeta();
    assertTrue(beta > 100.0, "Beta should be > 100 m2/m3 for BAHX, got: " + beta);

    // Run with fin geometry configured
    Stream hotStream = createHotStream();
    Stream coldStream = createColdStream();

    LNGHeatExchanger hx = new LNGHeatExchanger("MCHE-fin");
    hx.addInStream(hotStream);
    hx.addInStream(coldStream);
    hx.setNumberOfZones(10);
    hx.setStreamFinGeometry(0, fin);
    hx.setStreamFinGeometry(1, fin);
    assertEquals(fin, hx.getStreamFinGeometry(0));
    assertNull(hx.getStreamFinGeometry(5));

    // Set core geometry for DP calculations
    LNGHeatExchanger.CoreGeometry core = new LNGHeatExchanger.CoreGeometry();
    core.setLength(6.0);
    core.setWidth(1.2);
    core.setHeight(1.2);
    hx.setCoreGeometry(core);

    runHX(hx, hotStream, coldStream);

    // Check j-factor and f-factor results
    double[] jFactors = hx.getStreamJFactor();
    double[] fFactors = hx.getStreamFFactor();
    assertEquals(2, jFactors.length);
    assertEquals(2, fFactors.length);

    // j and f should be positive when fin geometry is set
    assertTrue(jFactors[0] > 0.0, "j-factor should be > 0 for stream 0, got: " + jFactors[0]);
    assertTrue(fFactors[0] > 0.0, "f-factor should be > 0 for stream 0, got: " + fFactors[0]);

    // Typical BAHX j-factor range: 0.001 - 0.03
    assertTrue(jFactors[0] < 0.1, "j-factor should be < 0.1, got: " + jFactors[0]);
    assertTrue(fFactors[0] < 0.5, "f-factor should be < 0.5, got: " + fFactors[0]);

    // Computed DP should be available
    double[] dp = hx.getComputedStreamDP();
    assertEquals(2, dp.length);
    assertTrue(dp[0] >= 0.0, "Computed DP should be non-negative for stream 0");
  }

  // ══════════════════════════════════════════════════════════════════
  // P7: Dynamic cool-down transient
  // ══════════════════════════════════════════════════════════════════

  @Test
  void testCooldownTransient() {
    Stream hotStream = createHotStream();
    Stream coldStream = createColdStream();

    LNGHeatExchanger hx = new LNGHeatExchanger("MCHE-transient");
    hx.addInStream(hotStream);
    hx.addInStream(coldStream);
    hx.setNumberOfZones(10);

    // Set core thermal mass (typical: 5000 kg * 0.9 kJ/(kg·K) = 4500 kJ/K)
    hx.setCoreThermalMass(4500.0);
    assertEquals(4500.0, hx.getCoreThermalMass(), 1e-6);

    runHX(hx, hotStream, coldStream);

    // Run transient from 20°C ambient to -150°C target over 24 hours, 100 steps
    hx.runCooldownTransient(-150.0, 20.0, 100, 24.0);

    List<LNGHeatExchanger.TransientPoint> results = hx.getTransientResults();
    assertFalse(results.isEmpty(), "Transient results should not be empty");

    // First point should be at time=0, metal temp=ambient
    LNGHeatExchanger.TransientPoint t0 = results.get(0);
    assertEquals(0.0, t0.timeHours, 1e-6);
    assertEquals(20.0, t0.metalTempC, 1e-6);

    // Metal temperature should decrease over time
    LNGHeatExchanger.TransientPoint tLast = results.get(results.size() - 1);
    assertTrue(tLast.metalTempC >= -150.0, "Metal must not overshoot the cold-fluid temperature");
    double uaKWK = java.util.Arrays.stream(hx.getUAPerZone()).sum() / 1000.0;
    assertEquals(-150.0 + 170.0 * Math.exp(-uaKWK * tLast.timeHours * 3600.0 / 4500.0), tLast.metalTempC, 1e-8);
    assertTrue(tLast.metalTempC < 20.0, "Metal temp should decrease during cool-down, got: " + tLast.metalTempC);
  }

  // ══════════════════════════════════════════════════════════════════
  // P8: Core sizing
  // ══════════════════════════════════════════════════════════════════

  @Test
  void testCoreSizing() {
    Stream hotStream = createHotStream();
    Stream coldStream = createColdStream();

    LNGHeatExchanger hx = new LNGHeatExchanger("MCHE-sizing");
    hx.addInStream(hotStream);
    hx.addInStream(coldStream);
    hx.setNumberOfZones(10);

    // Set fin geometry for sizing reference
    LNGHeatExchanger.FinGeometry fin = new LNGHeatExchanger.FinGeometry();
    hx.setStreamFinGeometry(0, fin);

    runHX(hx, hotStream, coldStream);

    // Size the core
    hx.sizeCore();

    LNGHeatExchanger.CoreGeometry core = hx.getCoreGeometry();
    assertNotNull(core);
    assertTrue(core.getLength() > 0.0, "Core length should be positive, got: " + core.getLength());
    assertTrue(core.getWidth() > 0.0, "Core width should be positive, got: " + core.getWidth());
    assertTrue(core.getHeight() > 0.0, "Core height should be positive, got: " + core.getHeight());
    assertTrue(core.getWeight() > 0.0, "Core weight should be positive, got: " + core.getWeight());
    assertTrue(core.getNumberOfLayers() >= 1, "Layer count should be >= 1, got: " + core.getNumberOfLayers());
    assertTrue(core.getVolume() > 0.0, "Core volume should be positive, got: " + core.getVolume());

    // Reasonable ranges for LNG MCHE (roughly)
    assertTrue(core.getLength() > 0.5, "Core length should be > 0.5 m for LNG service");
    assertTrue(core.getLength() < 20.0, "Core length should be < 20 m");

    // Core thermal mass should be set after sizing
    assertTrue(hx.getCoreThermalMass() > 0.0,
        "Thermal mass should be set after sizing, got: " + hx.getCoreThermalMass());
  }

  // ══════════════════════════════════════════════════════════════════
  // P9: Freeze-out detection
  // ══════════════════════════════════════════════════════════════════

  @Test
  void coldCarbonDioxideFreePassageDoesNotTriggerFreezeOut() {
    Stream hot = createHotStream();
    Stream cold = createColdStream();
    cold.setTemperature(-80.0, "C");
    LNGHeatExchanger hx = new LNGHeatExchanger("CO2-free");
    hx.addInStream(hot);
    hx.addInStream(cold);
    hx.setNumberOfZones(10);
    runHX(hx, hot, cold);
    assertEquals(10, hx.getFreezeOutRiskPerZone().length);
    assertTrue(java.util.Arrays.stream(hx.getZoneTempProfileColdC()).min().orElseThrow() < -56.6);
    assertFalse(hx.hasFreezeOutRisk());
  }

  @Test
  void testFreezeOutDetection() {
    // Create a case with temperatures below CO2 freeze point (-56.6°C)
    SystemInterface hotFluid = new SystemSrkEos(273.15 + 30.0, 50.0);
    hotFluid.addComponent("methane", 0.85);
    hotFluid.addComponent("ethane", 0.05);
    hotFluid.addComponent("CO2", 0.08);
    hotFluid.addComponent("nitrogen", 0.02);
    hotFluid.setMixingRule("classic");

    Stream hotStream = new Stream("hot_with_co2", hotFluid);
    hotStream.setFlowRate(100000.0, "kg/hr");
    hotStream.setTemperature(30.0, "C");
    hotStream.setPressure(50.0, "bara");

    // Very cold refrigerant (below CO2 freeze point)
    SystemInterface coldFluid = new SystemSrkEos(273.15 - 160.0, 3.0);
    coldFluid.addComponent("methane", 0.40);
    coldFluid.addComponent("ethane", 0.30);
    coldFluid.addComponent("propane", 0.30);
    coldFluid.setMixingRule("classic");

    Stream coldStream = new Stream("cold_deep", coldFluid);
    coldStream.setFlowRate(200000.0, "kg/hr");
    coldStream.setTemperature(-80.0, "C");
    coldStream.setPressure(3.0, "bara");

    LNGHeatExchanger hx = new LNGHeatExchanger("MCHE-freeze");
    hx.addInStream(hotStream);
    hx.addInStream(coldStream);
    hx.setNumberOfZones(10);

    runHX(hx, hotStream, coldStream);

    // Freeze-out risk array should be populated
    boolean[] risks = hx.getFreezeOutRiskPerZone();
    assertEquals(10, risks.length, "Freeze-out risk array should match zone count");

    // Temperature profiles should be available
    double[] hotProfile = hx.getZoneTempProfileHotC();
    double[] coldProfile = hx.getZoneTempProfileColdC();
    assertTrue(hotProfile.length > 0, "Hot temperature profile should be populated");
    assertTrue(coldProfile.length > 0, "Cold temperature profile should be populated");
  }

  // ══════════════════════════════════════════════════════════════════
  // P10: Flow maldistribution
  // ══════════════════════════════════════════════════════════════════

  @Test
  void testFlowMaldistribution() {
    Stream hotStream = createHotStream();
    Stream coldStream = createColdStream();

    // Baseline without maldistribution
    LNGHeatExchanger hxIdeal = new LNGHeatExchanger("MCHE-ideal");
    hxIdeal.addInStream(hotStream);
    hxIdeal.addInStream(coldStream);
    hxIdeal.setNumberOfZones(10);
    hxIdeal.setFlowMaldistributionFactor(1.0);
    assertEquals(1.0, hxIdeal.getFlowMaldistributionFactor(), 1e-10);

    runHX(hxIdeal, hotStream, coldStream);
    double mitaIdeal = hxIdeal.getMITA();

    // Create fresh streams for the second run
    Stream hotStream2 = createHotStream();
    Stream coldStream2 = createColdStream();

    // With 10% maldistribution penalty
    LNGHeatExchanger hxMaldist = new LNGHeatExchanger("MCHE-maldist");
    hxMaldist.addInStream(hotStream2);
    hxMaldist.addInStream(coldStream2);
    hxMaldist.setNumberOfZones(10);
    hxMaldist.setFlowMaldistributionFactor(0.90);

    runHX(hxMaldist, hotStream2, coldStream2);
    double mitaMaldist = hxMaldist.getMITA();

    // MITA with maldistribution should be tighter (smaller or equal)
    assertTrue(mitaMaldist <= mitaIdeal + 0.01,
        "Maldistribution should not increase MITA: ideal=" + mitaIdeal + " maldist=" + mitaMaldist);
  }

  // ══════════════════════════════════════════════════════════════════
  // Thermal stress assessment
  // ══════════════════════════════════════════════════════════════════

  @Test
  void testThermalStressAssessment() {
    Stream hotStream = createHotStream();
    Stream coldStream = createColdStream();

    LNGHeatExchanger hx = new LNGHeatExchanger("MCHE-stress");
    hx.addInStream(hotStream);
    hx.addInStream(coldStream);
    hx.setNumberOfZones(10);

    // Set core geometry for gradient calculation
    LNGHeatExchanger.CoreGeometry core = new LNGHeatExchanger.CoreGeometry();
    core.setLength(6.0);
    hx.setCoreGeometry(core);

    // Very tight gradient limit to trigger warning
    hx.setMaxAllowableThermalGradient(0.1);
    assertEquals(0.1, hx.getMaxAllowableThermalGradient(), 1e-10);

    runHX(hx, hotStream, coldStream);

    double[] gradients = hx.getThermalGradientPerZone();
    assertEquals(10, gradients.length, "Gradient array should match zone count");

    // With such a tight limit, thermal stress should be flagged
    assertTrue(hx.hasThermalStressWarning(), "Thermal stress should be flagged with 0.1 C/m limit");
  }

  // ══════════════════════════════════════════════════════════════════
  // Mercury risk assessment
  // ══════════════════════════════════════════════════════════════════

  @Test
  void testMercuryRiskAssessment() {
    Stream hotStream = createHotStream();
    Stream coldStream = createColdStream();

    LNGHeatExchanger hx = new LNGHeatExchanger("MCHE-Hg");
    hx.addInStream(hotStream);
    hx.addInStream(coldStream);
    hx.setNumberOfZones(5);
    hx.setExchangerType("BAHX");

    runHX(hx, hotStream, coldStream);

    // Safe mercury level
    hx.assessMercuryRisk(5.0);
    assertFalse(hx.isMercuryRiskPresent(), "5 ppb should be safe for BAHX");
    assertTrue(hx.getMercuryRiskMessage().isEmpty());

    // Unsafe mercury level
    hx.assessMercuryRisk(15.0);
    assertTrue(hx.isMercuryRiskPresent(), "15 ppb should trigger risk for BAHX");
    assertFalse(hx.getMercuryRiskMessage().isEmpty());
    assertTrue(hx.getMercuryRiskMessage().contains("CRITICAL"), "Risk message should mention CRITICAL");
  }

  // ══════════════════════════════════════════════════════════════════
  // Integration: All features combined
  // ══════════════════════════════════════════════════════════════════

  @Test
  void testAllFeaturesCombined() {
    Stream hotStream = createHotStream();
    Stream coldStream = createColdStream();

    LNGHeatExchanger hx = new LNGHeatExchanger("MCHE-full");
    hx.addInStream(hotStream);
    hx.addInStream(coldStream);

    // P1-P3: zones, DP, exergy
    hx.setNumberOfZones(15);
    hx.setStreamPressureDrop(0, 1.5);
    hx.setStreamPressureDrop(1, 0.3);
    hx.setReferenceTemperature(15.0);

    // P4: Adaptive refinement
    hx.setAdaptiveRefinement(true);
    hx.setMaxAdaptiveZones(60);

    // P5: Fin geometry
    LNGHeatExchanger.FinGeometry fin = new LNGHeatExchanger.FinGeometry();
    hx.setStreamFinGeometry(0, fin);
    hx.setStreamFinGeometry(1, fin);

    // P8: Core geometry
    LNGHeatExchanger.CoreGeometry core = new LNGHeatExchanger.CoreGeometry();
    core.setLength(6.0);
    core.setWidth(1.2);
    core.setHeight(1.2);
    hx.setCoreGeometry(core);

    // P10: Maldistribution
    hx.setFlowMaldistributionFactor(0.95);

    // Thermal stress limit
    hx.setMaxAllowableThermalGradient(5.0);

    runHX(hx, hotStream, coldStream);

    // Verify all results are available
    assertTrue(hx.getMITA() >= 0.0, "MITA should be non-negative");
    assertTrue(hx.getSecondLawEfficiency() > 0.0, "eta_II should be positive");
    assertTrue(hx.getTotalExergyDestruction() > 0.0, "Exergy destruction should be positive");

    boolean[] freezeRisks = hx.getFreezeOutRiskPerZone();
    assertTrue(freezeRisks.length > 0, "Freeze-out risk array should be populated");

    double[] gradients = hx.getThermalGradientPerZone();
    assertTrue(gradients.length > 0, "Thermal gradient array should be populated");

    double[] jFactors = hx.getStreamJFactor();
    assertTrue(jFactors.length > 0, "j-factor array should be populated");

    // P8: Size the core (this overwrites the initial core geometry)
    hx.sizeCore();
    LNGHeatExchanger.CoreGeometry sized = hx.getCoreGeometry();
    assertTrue(sized.getLength() > 0.0, "Sized core length should be positive");
    assertTrue(sized.getWeight() > 0.0, "Sized core weight should be positive");

    // P7: Transient (needs core thermal mass from sizing)
    hx.runCooldownTransient(-160.0, 20.0, 50, 48.0);
    List<LNGHeatExchanger.TransientPoint> transientPts = hx.getTransientResults();
    assertFalse(transientPts.isEmpty(), "Transient results should not be empty");

    // Mercury
    hx.assessMercuryRisk(0.5);
    assertFalse(hx.isMercuryRiskPresent(), "0.5 ppb should be safe");

    logger.info("Full integration test passed:");
    logger.info("  MITA = " + String.format("%.2f", hx.getMITA()) + " C");
    System.out.println("  eta_II = " + String.format("%.1f", hx.getSecondLawEfficiency() * 100) + " %");
    logger.info(
        "  Core: " + String.format("%.1f x %.1f x %.1f m", sized.getLength(), sized.getWidth(), sized.getHeight()));
    logger.info("  Weight: " + String.format("%.0f", sized.getWeight()) + " kg");
    System.out.println("  Thermal mass: " + String.format("%.0f", hx.getCoreThermalMass()) + " kJ/K");
    logger.info("  Cool-down steps: " + transientPts.size());
  }

  // ══════════════════════════════════════════════════════════════════
  // BAHX Mechanical Design
  // ══════════════════════════════════════════════════════════════════

  @Test
  void testBAHXMechanicalDesign() {
    Stream hotStream = createHotStream();
    Stream coldStream = createColdStream();

    LNGHeatExchanger hx = new LNGHeatExchanger("MCHE-mechdesign");
    hx.addInStream(hotStream);
    hx.addInStream(coldStream);
    hx.setNumberOfZones(10);
    hx.setExchangerType("BAHX");

    // Set fin geometry and core for sizing
    LNGHeatExchanger.FinGeometry fin = new LNGHeatExchanger.FinGeometry();
    hx.setStreamFinGeometry(0, fin);
    hx.setStreamFinGeometry(1, fin);

    LNGHeatExchanger.CoreGeometry core = new LNGHeatExchanger.CoreGeometry();
    core.setLength(6.0);
    core.setWidth(1.2);
    core.setHeight(1.2);
    hx.setCoreGeometry(core);

    runHX(hx, hotStream, coldStream);

    // Create mechanical design
    BAHXMechanicalDesign mechDesign = new BAHXMechanicalDesign(hx);
    mechDesign.setMaxOperationPressure(50.0);
    mechDesign.setMaxOperationTemperature(273.15 + 30.0);
    mechDesign.calcDesign();

    // Wall thicknesses should be positive
    assertTrue(mechDesign.getRequiredPartingSheetThicknessMm() > 0.0, "Parting sheet thickness should be positive");
    assertTrue(mechDesign.getRequiredHeaderThicknessMm() > 0.0, "Header thickness should be positive");
    assertTrue(mechDesign.getRequiredNozzleThicknessMm() > 0.0, "Nozzle thickness should be positive");

    // Weights should be positive
    assertTrue(mechDesign.getCoreWeightKg() > 0.0,
        "Core weight should be positive, got: " + mechDesign.getCoreWeightKg());
    assertTrue(mechDesign.getWeightTotal() > 0.0,
        "Total weight should be positive, got: " + mechDesign.getWeightTotal());
    assertTrue(mechDesign.getWeightTotal() > mechDesign.getCoreWeightKg(), "Total weight should exceed core weight");

    // Core dimensions from LNGHeatExchanger
    assertTrue(mechDesign.getCoreLengthM() > 0.0,
        "Core length should be positive, got: " + mechDesign.getCoreLengthM());

    // Heat transfer area should be positive
    assertTrue(mechDesign.getHeatTransferAreaM2() > 0.0,
        "HT area should be positive, got: " + mechDesign.getHeatTransferAreaM2());

    // Material grades
    assertEquals("3003-H14", mechDesign.getCoreMaterialGrade());
    assertEquals("5083", mechDesign.getHeaderMaterialGrade());

    // JSON output
    String json = mechDesign.toJson();
    assertNotNull(json);
    assertFalse(json.isEmpty());
    assertTrue(json.contains("designBasis"));
    assertTrue(json.contains("wallThickness"));
    assertTrue(json.contains("weights"));

    logger.info("BAHX Mechanical Design:");
    logger.info("  Parting sheet: " + String.format("%.2f mm", mechDesign.getRequiredPartingSheetThicknessMm()));
    logger.info("  Header: " + String.format("%.2f mm", mechDesign.getRequiredHeaderThicknessMm()));
    logger.info("  Core weight: " + String.format("%.0f kg", mechDesign.getCoreWeightKg()));
    logger.info("  Total weight: " + String.format("%.0f kg", mechDesign.getWeightTotal()));
  }

  // ══════════════════════════════════════════════════════════════════
  // BAHX Cost Estimation
  // ══════════════════════════════════════════════════════════════════

  @Test
  void testBAHXCostEstimation() {
    Stream hotStream = createHotStream();
    Stream coldStream = createColdStream();

    LNGHeatExchanger hx = new LNGHeatExchanger("MCHE-cost");
    hx.addInStream(hotStream);
    hx.addInStream(coldStream);
    hx.setNumberOfZones(10);
    hx.setExchangerType("BAHX");

    LNGHeatExchanger.CoreGeometry core = new LNGHeatExchanger.CoreGeometry();
    core.setLength(6.0);
    core.setWidth(1.2);
    core.setHeight(1.2);
    hx.setCoreGeometry(core);

    runHX(hx, hotStream, coldStream);

    // Build mechanical design first (cost depends on it)
    BAHXMechanicalDesign mechDesign = new BAHXMechanicalDesign(hx);
    mechDesign.setMaxOperationPressure(50.0);
    mechDesign.setMaxOperationTemperature(273.15 + 30.0);
    mechDesign.calcDesign();

    // Create cost estimator
    BAHXCostEstimator costEstimator = new BAHXCostEstimator(mechDesign);

    double equipmentCost = costEstimator.getEquipmentCostUSD();
    assertTrue(equipmentCost > 0.0, "Equipment cost should be positive, got: " + equipmentCost);

    double installedCost = costEstimator.getInstalledCostUSD();
    assertTrue(installedCost > equipmentCost, "Installed cost should exceed equipment cost");

    // Specific cost typical range for BAHX: $200-3000/m2
    double specificCost = costEstimator.getSpecificCostPerM2();
    assertTrue(specificCost > 50.0 && specificCost < 10000.0,
        "Specific cost should be in reasonable range, got: " + specificCost + " $/m2");

    // Annual maintenance
    double maintenance = costEstimator.getAnnualMaintenanceCostUSD();
    assertTrue(maintenance > 0.0, "Maintenance cost should be positive");
    assertTrue(maintenance < equipmentCost, "Annual maintenance should be less than full equipment cost");

    // Cost breakdown
    Map<String, Object> breakdown = costEstimator.getCostBreakdown();
    assertNotNull(breakdown);
    assertFalse(breakdown.isEmpty());

    logger.info("BAHX Cost Estimation:");
    logger.info("  Equipment cost: $" + String.format("%,.0f", equipmentCost));
    logger.info("  Installed cost: $" + String.format("%,.0f", installedCost));
    logger.info("  Specific cost: $" + String.format("%.0f /m2", specificCost));
    logger.info("  Annual maintenance: $" + String.format("%,.0f", maintenance));
  }

  // ══════════════════════════════════════════════════════════════════
  // Design Feasibility Report
  // ══════════════════════════════════════════════════════════════════

  @Test
  void testDesignFeasibilityReport() {
    Stream hotStream = createHotStream();
    Stream coldStream = createColdStream();

    LNGHeatExchanger hx = new LNGHeatExchanger("MCHE-feasibility");
    hx.addInStream(hotStream);
    hx.addInStream(coldStream);
    hx.setNumberOfZones(10);
    hx.setExchangerType("BAHX");

    LNGHeatExchanger.FinGeometry fin = new LNGHeatExchanger.FinGeometry();
    hx.setStreamFinGeometry(0, fin);
    hx.setStreamFinGeometry(1, fin);

    LNGHeatExchanger.CoreGeometry core = new LNGHeatExchanger.CoreGeometry();
    core.setLength(6.0);
    core.setWidth(1.2);
    core.setHeight(1.2);
    hx.setCoreGeometry(core);
    hx.setMaxAllowableThermalGradient(5.0);

    runHX(hx, hotStream, coldStream);

    // Run mercury assessment (safe level)
    hx.assessMercuryRisk(5.0);

    // Generate feasibility report
    HeatExchangerDesignFeasibilityReport report = new HeatExchangerDesignFeasibilityReport(hx);
    report.setDesignStandard("ALPEMA / ASME VIII Div.1");
    report.setAnnualOperatingHours(8400);
    report.generateReport();

    // Verdict
    String verdict = report.getVerdict();
    assertNotNull(verdict, "Verdict should not be null");
    assertTrue("FEASIBLE".equals(verdict) || "FEASIBLE_WITH_WARNINGS".equals(verdict) || "NOT_FEASIBLE".equals(verdict),
        "Verdict should be a valid value, got: " + verdict);

    // Costs should be computed
    double pec = report.getPurchasedEquipmentCostUSD();
    assertTrue(pec > 0.0, "PEC should be positive, got: " + pec);

    double installed = report.getInstalledCostUSD();
    assertTrue(installed > pec, "Installed cost should exceed PEC");

    // Mechanical design should exist
    MechanicalDesign mechDesign = report.getMechanicalDesign();
    assertNotNull(mechDesign, "Mechanical design should be created");
    assertTrue(mechDesign instanceof BAHXMechanicalDesign, "Should create BAHXMechanicalDesign for LNG exchanger");

    // Issues list
    List<HeatExchangerDesignFeasibilityReport.FeasibilityIssue> issues = report.getIssues();
    assertNotNull(issues, "Issues list should not be null");

    // Supplier matching
    int supplierCount = report.getNumberOfMatchingSuppliers();
    assertTrue(supplierCount >= 0, "Supplier count should be non-negative");

    // JSON output
    String json = report.toJson();
    assertNotNull(json);
    assertFalse(json.isEmpty());
    assertTrue(json.contains("verdict"));
    assertTrue(json.contains("operatingPoint"));
    assertTrue(json.contains("costEstimation"));

    logger.info("Feasibility Report:");
    logger.info("  Verdict: " + verdict);
    logger.info("  PEC: $" + String.format("%,.0f", pec));
    logger.info("  Installed: $" + String.format("%,.0f", installed));
    logger.info("  Matching suppliers: " + supplierCount);
    logger.info("  Issues: " + issues.size());
    for (HeatExchangerDesignFeasibilityReport.FeasibilityIssue issue : issues) {
      logger.info("    [" + issue.getSeverity() + "] " + issue.getMessage());
    }
  }

  // ══════════════════════════════════════════════════════════════════
  // Convenience method on LNGHeatExchanger
  // ══════════════════════════════════════════════════════════════════

  @Test
  void testGenerateFeasibilityReportConvenience() {
    Stream hotStream = createHotStream();
    Stream coldStream = createColdStream();

    LNGHeatExchanger hx = new LNGHeatExchanger("MCHE-conv");
    hx.addInStream(hotStream);
    hx.addInStream(coldStream);
    hx.setNumberOfZones(10);
    hx.setExchangerType("BAHX");

    LNGHeatExchanger.CoreGeometry core = new LNGHeatExchanger.CoreGeometry();
    core.setLength(6.0);
    core.setWidth(1.2);
    core.setHeight(1.2);
    hx.setCoreGeometry(core);

    runHX(hx, hotStream, coldStream);

    // Use convenience method
    HeatExchangerDesignFeasibilityReport report = hx.generateFeasibilityReport();
    assertNotNull(report, "Convenience method should return non-null report");

    String verdict = report.getVerdict();
    assertNotNull(verdict);
    assertTrue(report.getPurchasedEquipmentCostUSD() > 0.0, "Cost should be positive from convenience method");

    logger.info("Convenience report verdict: " + verdict);
  }

  /** Check adiabatic, shaft-work-free exchanger balances from extensive stream properties at solve time. */
  @Test
  void preservesC3mrBoundaryEntropyAcrossPhaseChanges() {
    LNGProcessModel model = new LNGProcessBuilder().setCycle(LNGProcessCycle.C3MR).setFeedFlowRate(20000.0)
        .setFeedPressure(60.0).setNumberOfZones(6).setAdaptiveRefinement(true).build();
    model.run();
    for (LNGHeatExchanger exchanger : model.getCryogenicHeatExchangers()) {
      double energyChangeW = 0.0;
      double entropyChangeWPerK = 0.0;
      for (int i = 0; i < exchanger.getInletStreams().size(); i++) {
        // Connected recycle streams may already have advanced since this exchanger ran.
        SystemInterface inlet = exchanger.getInletFluidForCalculation(i);
        SystemInterface outlet = exchanger.getOutStream(i).getFluid();
        assertEquals(inlet.getFlowRate("kg/sec"), outlet.getFlowRate("kg/sec"), 1.0e-8);
        energyChangeW += outlet.getEnthalpy() - inlet.getEnthalpy();
        entropyChangeWPerK += outlet.getEntropy() - inlet.getEntropy();
      }
      assertEquals(0.0, energyChangeW, 1.0, exchanger.getName());
      assertEquals(288.15 * entropyChangeWPerK / 1000.0, exchanger.getTotalExergyDestruction(), 1.0e-6,
          exchanger.getName());
    }
  }

  /** A warmer parallel passage must not hide a cold-end temperature cross. */
  @Test
  void preservesNegativeTerminalApproach() {
    Stream hot = createHotStream();
    Stream parallel = createHotStream();
    Stream cold = createColdStream();
    hot.run();
    parallel.run();
    cold.run();
    LNGHeatExchanger exchanger = new LNGHeatExchanger("crossed terminal");
    exchanger.addInStreamMSHE(hot, "hot", -40.0);
    exchanger.addInStreamMSHE(parallel, "hot", 10.0);
    exchanger.addInStreamMSHE(cold, "cold", 20.0);
    exchanger.run();
    assertEquals(-7.0, exchanger.getHotCompositeCurve()[0][1] - exchanger.getColdCompositeCurve()[0][1], 1.0e-8);
    assertTrue(exchanger.getMITA() <= -7.0 + 1.0e-8);
    assertFalse(exchanger.isExergyBalanceValid());
  }

  // ══════════════════════════════════════════════════════════════════
  // Composite curves at equal heat
  // ══════════════════════════════════════════════════════════════════

  /**
   * Create and run an SRK stream.
   *
   * @param temperatureC temperature in degrees Celsius
   * @param pressureBara pressure in bara
   * @param massFlowKgPerHour mass flow in kg/h
   * @param components component names
   * @param fractions mole fractions
   * @return solved stream
   */
  private static Stream srkStream(double temperatureC, double pressureBara, double massFlowKgPerHour,
      String[] components, double[] fractions) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperatureC, pressureBara);
    for (int i = 0; i < components.length; i++) {
      fluid.addComponent(components[i], fractions[i]);
    }
    fluid.setMixingRule("classic");
    Stream stream = new Stream("stream", fluid);
    stream.setFlowRate(massFlowKgPerHour, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Run an exchanger with fixed hot outlets and one cold stream with a calculated outlet.
   *
   * @param cold cold stream
   * @param zones number of zones
   * @param hotOutletC outlet temperatures of the hot streams in degrees Celsius
   * @param hot hot streams
   * @return solved exchanger
   */
  private static LNGHeatExchanger solvedExchanger(Stream cold, int zones, double[] hotOutletC, Stream... hot) {
    LNGHeatExchanger exchanger = new LNGHeatExchanger("exchanger");
    for (int i = 0; i < hot.length; i++) {
      exchanger.addInStreamMSHE(hot[i], "hot", hotOutletC[i]);
    }
    exchanger.addInStreamMSHE(cold, "cold", null);
    exchanger.setNumberOfZones(zones);
    exchanger.run();
    return exchanger;
  }

  /**
   * Heat in kW that one side takes up between its cold end and a temperature, by a separate flash of each stream.
   *
   * @param exchanger solved exchanger
   * @param first first stream index of the side
   * @param last last stream index of the side
   * @param temperatureC temperature in degrees Celsius
   * @return heat in kW
   */
  private static double heatUpTo(LNGHeatExchanger exchanger, int first, int last, double temperatureC) {
    double heat = 0.0;
    for (int i = first; i <= last; i++) {
      double cold = Math.min(exchanger.getInTemperature(i), exchanger.getOutTemperature(i));
      double warm = Math.max(exchanger.getInTemperature(i), exchanger.getOutTemperature(i));
      heat += exchanger.getInletStreams().get(i).getFlowRate("kg/sec")
          * (enthalpy(exchanger, i, Math.min(warm, Math.max(cold, temperatureC))) - enthalpy(exchanger, i, cold));
    }
    return heat;
  }

  /**
   * Specific enthalpy of an exchanger stream at its inlet pressure.
   *
   * @param exchanger solved exchanger
   * @param index stream index
   * @param temperatureC temperature in degrees Celsius
   * @return enthalpy in kJ/kg
   */
  private static double enthalpy(LNGHeatExchanger exchanger, int index, double temperatureC) {
    SystemInterface fluid = exchanger.getInletFluidForCalculation(index);
    fluid.setTemperature(temperatureC, "C");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initThermoProperties();
    return fluid.getEnthalpy("kJ/kg");
  }

  /**
   * Smallest temperature difference by a reference that shares no code with the exchanger: for every hot temperature
   * the heat is flashed, and the cold temperature with the same heat is found by bisection.
   *
   * @param exchanger solved exchanger with the cold stream last
   * @param points number of hot temperatures
   * @return smallest temperature difference in kelvin
   */
  private static double referenceApproach(LNGHeatExchanger exchanger, int points) {
    int coldIndex = exchanger.getInletStreams().size() - 1;
    double coldest = Double.POSITIVE_INFINITY;
    double warmest = Double.NEGATIVE_INFINITY;
    for (int i = 0; i < coldIndex; i++) {
      coldest = Math.min(coldest, exchanger.getOutTemperature(i));
      warmest = Math.max(warmest, exchanger.getInTemperature(i));
    }
    double smallest = Double.POSITIVE_INFINITY;
    for (int point = 0; point <= points; point++) {
      double hotTemperature = coldest + (warmest - coldest) * point / points;
      double heat = heatUpTo(exchanger, 0, coldIndex - 1, hotTemperature);
      double low = exchanger.getInTemperature(coldIndex);
      double high = exchanger.getOutTemperature(coldIndex);
      for (int iteration = 0; iteration < 25; iteration++) {
        double middle = 0.5 * (low + high);
        if (heatUpTo(exchanger, coldIndex, coldIndex, middle) < heat) {
          low = middle;
        } else {
          high = middle;
        }
      }
      smallest = Math.min(smallest, hotTemperature - 0.5 * (low + high));
    }
    return smallest;
  }

  private static final String[] ETHANE = {"ethane", "propane"};
  private static final double[] ETHANE_FRACTIONS = {0.99, 0.01};
  private static final String[] METHANE = {"methane"};
  private static final double[] PURE = {1.0};

  /** The pinch of a condensing stream lies at its dew point, inside the exchanger, for any number of zones. */
  @ParameterizedTest
  @ValueSource(ints = {5, 20, 100})
  void findsThePinchOfCondensingEthaneInsideTheExchanger(int zones) {
    LNGHeatExchanger exchanger = solvedExchanger(srkStream(-45.0, 40.0, 3.6e5, METHANE, PURE), zones,
        new double[] {-15.0}, srkStream(40.0, 20.0, 1.0e5, ETHANE, ETHANE_FRACTIONS));

    assertEquals(referenceApproach(exchanger, 400), exchanger.getMITA(), 0.1);
    assertEquals(1.4, exchanger.getMITA(), 0.1);
    // 1,161 kW/K from 4,000 flashes per stream. Equal temperature steps gave 402 kW/K.
    assertEquals(1161.0, Arrays.stream(exchanger.getUAPerZone()).sum() / 1000.0, 6.0);
    assertFalse(exchanger.hasTemperatureCross());
    assertTrue(exchanger.isCompositeCurveClosureValid());
    assertEquals(zones, exchanger.getMITAPerZone().length);
    assertEquals(exchanger.getMITA(), exchanger.getMITAPerZone()[exchanger.getMITAZoneIndex()], 0.0);
    for (int point = 0; point <= zones; point++) {
      assertEquals(exchanger.getHotCompositeCurve()[point][0], exchanger.getColdCompositeCurve()[point][0], 1.0e-3);
    }
  }

  /** Too little cold gas makes the curves cross. That must be visible in every result that depends on it. */
  @Test
  void reportsATemperatureCrossInsideTheExchanger() {
    LNGHeatExchanger exchanger = solvedExchanger(srkStream(-45.0, 40.0, 2.9e5, METHANE, PURE), 20, new double[] {-15.0},
        srkStream(40.0, 20.0, 1.0e5, ETHANE, ETHANE_FRACTIONS));

    assertEquals(referenceApproach(exchanger, 400), exchanger.getMITA(), 0.1);
    assertEquals(-8.0, exchanger.getMITA(), 0.1);
    assertTrue(exchanger.hasTemperatureCross());
    assertFalse(exchanger.isExergyBalanceValid());
    assertTrue(Double.isNaN(exchanger.getUAPerZone()[exchanger.getMITAZoneIndex()]));
    IllegalStateException refused = assertThrows(IllegalStateException.class, exchanger::sizeCore);
    assertTrue(refused.getMessage().contains("exchanger"), refused.getMessage());
    exchanger.setCoreThermalMass(4500.0);
    exchanger.runCooldownTransient(-40.0, 20.0, 10, 1.0);
    assertTrue(exchanger.getTransientResults().isEmpty());

    HeatExchangerDesignFeasibilityReport report = exchanger.generateFeasibilityReport();
    assertEquals("NOT_FEASIBLE", report.getVerdict());
    assertTrue(report.getIssues().stream().anyMatch(issue -> "MITA".equals(issue.getCategory())
        && issue.getSeverity() == HeatExchangerDesignFeasibilityReport.IssueSeverity.BLOCKER));
  }

  /** A pure fluid condenses at one temperature, so its latent heat lies between two neighbouring samples. */
  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void resolvesIsothermalCondensationOfPurePropane(boolean reuseFlashState) {
    LNGHeatExchanger exchanger = new LNGHeatExchanger("propane condenser");
    exchanger.addInStreamMSHE(srkStream(80.0, 15.0, 1.0e5, new String[] {"propane"}, PURE), "hot", 30.0);
    exchanger.addInStreamMSHE(srkStream(0.0, 40.0, 5.0e5, METHANE, PURE), "cold", null);
    exchanger.setNumberOfZones(5);
    exchanger.setReuseZoneFlashState(reuseFlashState);
    exchanger.run();

    assertEquals(referenceApproach(exchanger, 1000), exchanger.getMITA(), 0.1);
    assertEquals(424.3, Arrays.stream(exchanger.getUAPerZone()).sum() / 1000.0, 1.0);
  }

  /** Hot streams with different temperature ranges are added at equal temperature, not at equal position. */
  @Test
  void addsParallelHotStreamsAtEqualTemperature() {
    LNGHeatExchanger exchanger = solvedExchanger(srkStream(-45.0, 40.0, 5.0e5, METHANE, PURE), 10,
        new double[] {-15.0, 10.0}, srkStream(40.0, 20.0, 1.0e5, ETHANE, ETHANE_FRACTIONS),
        srkStream(60.0, 50.0, 0.8e5, METHANE, PURE));

    assertEquals(referenceApproach(exchanger, 400), exchanger.getMITA(), 0.1);
    assertEquals(-15.0, exchanger.getZoneTempProfileHotC()[0], 1.0e-9);
    assertEquals(60.0, exchanger.getZoneTempProfileHotC()[10], 1.0e-9);
  }

  /** Two-phase pressure drop must follow from the fluid, not from the number of zones. */
  @Test
  void twoPhasePressureDropDoesNotDependOnTheNumberOfZones() {
    double[] pressureDrop = new double[3];
    int[] zones = {5, 20, 100};
    for (int i = 0; i < zones.length; i++) {
      pressureDrop[i] = condenserPressureDrop(zones[i], 1.0);
    }
    // A homogeneous model gives 0.007 bar and the separated-flow model with C = 20 about three times as much.
    assertEquals(0.0202, pressureDrop[1], 0.002);
    assertEquals(pressureDrop[1], pressureDrop[0], 0.02 * pressureDrop[1]);
    assertEquals(pressureDrop[1], pressureDrop[2], 0.02 * pressureDrop[1]);
    // Friction rises faster than linearly with flow.
    assertTrue(condenserPressureDrop(20, 2.0) > 2.0 * pressureDrop[1]);
  }

  /**
   * Pressure drop of condensing ethane and propane in a core of 5 x 1 x 1 m.
   *
   * @param zones number of zones
   * @param flowFactor multiplier on both flow rates
   * @return pressure drop in bar
   */
  private static double condenserPressureDrop(int zones, double flowFactor) {
    LNGHeatExchanger exchanger = new LNGHeatExchanger("condenser");
    exchanger.addInStreamMSHE(srkStream(50.0, 15.0, 2.0e4 * flowFactor, ETHANE, new double[] {0.5, 0.5}), "hot", -10.0);
    exchanger.addInStreamMSHE(srkStream(-160.0, 10.0, 9.0e5 * flowFactor, new String[] {"nitrogen"}, PURE), "cold",
        null);
    exchanger.setNumberOfZones(zones);
    LNGHeatExchanger.CoreGeometry core = new LNGHeatExchanger.CoreGeometry();
    core.setLength(5.0);
    core.setWidth(1.0);
    core.setHeight(1.0);
    exchanger.setCoreGeometry(core);
    exchanger.setStreamFinGeometry(0, new LNGHeatExchanger.FinGeometry());
    exchanger.run();
    assertEquals(0.0, exchanger.getComputedStreamDP()[1], 0.0);
    return exchanger.getComputedStreamDP()[0];
  }

  /**
   * Cool natural gas with CO2 against nitrogen.
   *
   * @param co2 mole fraction of CO2 in the natural gas
   * @param pressureBara pressure of the natural gas in bara
   * @param outletC outlet temperature of the natural gas in degrees Celsius
   * @return solved exchanger with 20 zones; the natural gas is stream 0
   */
  private static LNGHeatExchanger gasWithCo2(double co2, double pressureBara, double outletC) {
    Stream gas = srkStream(30.0, pressureBara, 1.0e5, new String[] {"methane", "ethane", "propane", "CO2"},
        new double[] {0.92 - co2, 0.05, 0.03, co2});
    Stream nitrogen = srkStream(outletC - 5.0, 10.0, 9.0e5, new String[] {"nitrogen"}, PURE);
    return solvedExchanger(nitrogen, 20, new double[] {outletC}, gas);
  }

  /** LNG with 50 ppm CO2 is far below the triple point and still holds the CO2. 0.1 % CO2 is too much for it. */
  @Test
  void freezeOutDependsOnTheCo2Content() {
    LNGHeatExchanger clean = gasWithCo2(5.0e-5, 50.0, -155.0);
    assertFalse(clean.hasFreezeOutRisk());
    assertTrue(Double.isNaN(clean.getCO2FreezeOutTemperatureC(0)));
    double[] ratio = clean.getCO2SaturationRatioPerZone();
    assertEquals(20, ratio.length);
    assertEquals(0.105, ratio[0], 0.01);
    assertEquals(0.0, ratio[19], 0.0);

    LNGHeatExchanger dirty = gasWithCo2(1.0e-3, 50.0, -155.0);
    assertTrue(dirty.getFreezeOutRiskPerZone()[0]);
    assertFalse(dirty.getFreezeOutRiskPerZone()[19]);
    assertTrue(Double.isNaN(dirty.getCO2FreezeOutTemperatureC(1)));
    // At low content the liquid is saturated in proportion to the CO2 it holds.
    assertEquals(20.0, dirty.getCO2SaturationRatioPerZone()[0] / ratio[0], 0.5);
    assertThrows(IndexOutOfBoundsException.class, () -> dirty.getCO2FreezeOutTemperatureC(2));
    assertThrows(IndexOutOfBoundsException.class, () -> new LNGHeatExchanger("new").getCO2FreezeOutTemperatureC(0));
  }

  /** The reported freezing temperature is where a flash that looks for solid CO2 starts to find it. */
  @ParameterizedTest
  @CsvSource({"0.02, 50.0, -155.0", "0.001, 50.0, -155.0", "0.002, 5.0, -138.0"})
  void freezingTemperatureAgreesWithTheFlashForSolids(double co2, double pressureBara, double outletC) {
    LNGHeatExchanger exchanger = gasWithCo2(co2, pressureBara, outletC);
    double freezing = exchanger.getCO2FreezeOutTemperatureC(0);
    for (double offset : new double[] {-0.5, 0.5}) {
      SystemInterface fluid = exchanger.getInStream(0).getFluid().clone();
      fluid.setTemperature(freezing + offset, "C");
      fluid.setSolidPhaseCheck("CO2");
      new ThermodynamicOperations(fluid).TPSolidflash();
      assertEquals(offset < 0.0, fluid.hasPhaseType("solid"), "at " + (freezing + offset) + " C");
    }
  }

  /** Here CO2 freezes from the gas at -130 C and dissolves again in the liquid that condenses below it. */
  @Test
  void findsFreezeOutInsideTheExchangerWhenTheColdEndIsFree() {
    boolean[] risk = gasWithCo2(0.002, 5.0, -138.0).getFreezeOutRiskPerZone();
    assertFalse(risk[0]);
    int flagged = 0;
    for (boolean zoneRisk : risk) {
      flagged += zoneRisk ? 1 : 0;
    }
    assertTrue(flagged > 0 && flagged < 6, "flagged zones: " + flagged);
  }

  /**
   * Solve an exchanger with a core of known thermal mass.
   *
   * @return exchanger with 4,500 kJ/K and a UA of about 109 kW/K
   */
  private static LNGHeatExchanger exchangerWithCore() {
    LNGHeatExchanger exchanger = solvedExchanger(srkStream(-150.0, 12.0, 3.0e5, new String[] {"nitrogen"}, PURE), 20,
        new double[] {-60.0}, srkStream(30.0, 55.0, 1.0e5, new String[] {"nitrogen", "methane", "ethane", "propane"},
            new double[] {0.01, 0.90, 0.06, 0.03}));
    exchanger.setCoreThermalMass(4500.0);
    return exchanger;
  }

  /**
   * Cooling gas for the core.
   *
   * @param massFlowKgPerHour mass flow in kg/h
   * @return nitrogen at -150 C and 12 bara
   */
  private static Stream coolingNitrogen(double massFlowKgPerHour) {
    return srkStream(-150.0, 12.0, massFlowKgPerHour, new String[] {"nitrogen"}, PURE);
  }

  /**
   * A small flow leaves as warm as the metal, so the time follows from the heat balance alone. The number of reported
   * steps must not matter.
   */
  @ParameterizedTest
  @ValueSource(ints = {1, 7, 1000})
  void smallCoolingFlowSetsTheCooldownTime(int steps) {
    LNGHeatExchanger exchanger = exchangerWithCore();
    Stream gas = coolingNitrogen(1000.0);
    exchanger.runCooldownTransient(gas, -140.0, 20.0, steps, 24.0);

    // Time = integral of thermal mass / (flow * enthalpy rise of the gas) over the metal temperature, by midpoints.
    int parts = 400;
    double expectedHours = 0.0;
    double inletEnthalpy = gas.getFluid().getEnthalpy("kJ/kg");
    for (int part = 0; part < parts; part++) {
      SystemInterface fluid = gas.getFluid().clone();
      fluid.setTemperature(-140.0 + 160.0 * (part + 0.5) / parts, "C");
      new ThermodynamicOperations(fluid).TPflash();
      fluid.initThermoProperties();
      expectedHours += 4500.0 * 160.0 / parts / (1000.0 * (fluid.getEnthalpy("kJ/kg") - inletEnthalpy));
    }
    assertEquals(expectedHours, exchanger.getCooldownTimeHours(), 2.0e-3 * expectedHours);
    assertEquals(10.7, exchanger.getCooldownTimeHours(), 0.1);

    List<LNGHeatExchanger.TransientPoint> points = exchanger.getTransientResults();
    LNGHeatExchanger.TransientPoint last = points.get(points.size() - 1);
    assertEquals(-140.0, last.metalTempC, 1.0e-9);
    assertEquals(exchanger.getCooldownTimeHours(), last.timeHours, 0.0);
    assertEquals(20.0, points.get(0).fluidOutTempC, 1.0e-3);
  }

  /** Heat taken up by the gas equals the heat that leaves the metal, and nothing gets colder than the gas. */
  @Test
  void cooldownClosesTheHeatBalance() {
    LNGHeatExchanger exchanger = exchangerWithCore();
    exchanger.runCooldownTransient(coolingNitrogen(3.0e5), -149.0, 20.0, 2000, 0.2);
    List<LNGHeatExchanger.TransientPoint> points = exchanger.getTransientResults();
    double heat = 0.0;
    for (int i = 1; i < points.size(); i++) {
      LNGHeatExchanger.TransientPoint before = points.get(i - 1);
      LNGHeatExchanger.TransientPoint after = points.get(i);
      heat += 0.5 * (before.dutyKW + after.dutyKW) * (after.timeHours - before.timeHours) * 3600.0;
      assertTrue(after.metalTempC < before.metalTempC);
      assertTrue(after.fluidOutTempC <= after.metalTempC && after.fluidOutTempC >= -150.0);
    }
    assertEquals(4500.0 * 169.0, heat, 1.0e-3 * 4500.0 * 169.0);
  }

  /** With a very large flow the gas stays cold, which is the case that the method without a stream assumes. */
  @Test
  void largeCoolingFlowApproachesTheUnlimitedCase() {
    LNGHeatExchanger exchanger = exchangerWithCore();
    exchanger.runCooldownTransient(coolingNitrogen(3.0e8), -140.0, 20.0, 10, 24.0);
    double uaKWPerK = Arrays.stream(exchanger.getUAPerZone()).sum() / 1000.0;
    double unlimitedHours = 4500.0 / uaKWPerK * Math.log(170.0 / 10.0) / 3600.0;
    assertEquals(unlimitedHours, exchanger.getCooldownTimeHours(), 2.0e-3 * unlimitedHours);
  }

  /** A target that is not reached is not reported as reached. The gas temperature itself is only approached. */
  @Test
  void reportsATargetThatIsNotReached() {
    LNGHeatExchanger exchanger = exchangerWithCore();
    exchanger.runCooldownTransient(coolingNitrogen(1000.0), -140.0, 20.0, 5, 1.0);
    assertTrue(Double.isNaN(exchanger.getCooldownTimeHours()));
    assertEquals(6, exchanger.getTransientResults().size());
    assertEquals(1.0, exchanger.getTransientResults().get(5).timeHours, 1.0e-12);
    assertTrue(exchanger.getTransientResults().get(5).metalTempC > -20.0);

    exchanger.runCooldownTransient(coolingNitrogen(3.0e5), -150.0, 20.0, 5, 24.0);
    assertTrue(Double.isNaN(exchanger.getCooldownTimeHours()));
    assertEquals(-150.0, exchanger.getTransientResults().get(5).metalTempC, 1.0e-6);
  }

  /** Input that cannot give a cool-down is refused, and no result of an earlier run is left. */
  @Test
  void refusesACooldownThatIsNotPossible() {
    LNGHeatExchanger exchanger = exchangerWithCore();
    Stream gas = coolingNitrogen(1000.0);
    exchanger.runCooldownTransient(gas, -140.0, 20.0, 5, 24.0);
    assertThrows(IllegalArgumentException.class, () -> exchanger.runCooldownTransient(gas, -160.0, 20.0, 5, 24.0));
    assertTrue(exchanger.getTransientResults().isEmpty());
    assertTrue(Double.isNaN(exchanger.getCooldownTimeHours()));
    assertThrows(IllegalArgumentException.class, () -> exchanger.runCooldownTransient(gas, 20.0, 20.0, 5, 24.0));
    assertThrows(IllegalArgumentException.class,
        () -> exchanger.runCooldownTransient(gas, -140.0, Double.NaN, 5, 24.0));
    assertThrows(IllegalArgumentException.class, () -> exchanger.runCooldownTransient(gas, -140.0, 20.0, 0, 24.0));
    assertThrows(IllegalArgumentException.class, () -> exchanger.runCooldownTransient(gas, -140.0, 20.0, 5, 0.0));
    exchanger.setCoreThermalMass(0.0);
    assertThrows(IllegalStateException.class, () -> exchanger.runCooldownTransient(gas, -140.0, 20.0, 5, 24.0));
    LNGHeatExchanger notSolved = new LNGHeatExchanger("not solved");
    notSolved.setCoreThermalMass(4500.0);
    assertThrows(IllegalStateException.class, () -> notSolved.runCooldownTransient(gas, -140.0, 20.0, 5, 24.0));
  }
}

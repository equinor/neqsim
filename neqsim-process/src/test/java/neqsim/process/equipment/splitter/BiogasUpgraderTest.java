package neqsim.process.equipment.splitter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.standards.gasquality.Standard_ISO6976;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link BiogasUpgrader}.
 */
class BiogasUpgraderTest {

  /**
   * Creates a typical raw biogas stream (60% CH4, 38% CO2, 0.2% H2S, rest water).
   *
   * @return raw biogas stream
   */
  private StreamInterface createRawBiogasStream() {
    SystemInterface biogas = new SystemSrkEos(273.15 + 35.0, 1.01325);
    biogas.addComponent("methane", 0.60);
    biogas.addComponent("CO2", 0.38);
    biogas.addComponent("H2S", 0.002);
    biogas.addComponent("water", 0.018);
    biogas.setMixingRule("classic");
    biogas.setTotalFlowRate(500.0, "Sm3/hr");
    Stream stream = new Stream("raw biogas", biogas);
    stream.run();
    return stream;
  }

  @Test
  void testWaterScrubbing() {
    StreamInterface rawBiogas = createRawBiogasStream();
    BiogasUpgrader upgrader = new BiogasUpgrader("BGU-1", rawBiogas);
    upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.WATER_SCRUBBING);
    upgrader.run();

    assertTrue(upgrader.getBiomethaneMethanePercent() > 90.0,
        "Biomethane should have >90% CH4, got " + upgrader.getBiomethaneMethanePercent());
    assertTrue(upgrader.getBiomethaneCO2Percent() < 5.0, "CO2 in biomethane should be <5%");
    assertTrue(upgrader.getMethaneSlipPercent() < 5.0, "Methane slip should be <5% for water scrubbing");
    assertTrue(upgrader.getEnergyConsumptionKW() > 0.0, "Energy consumption should be positive");
  }

  @Test
  void testAmineScrubbing() {
    StreamInterface rawBiogas = createRawBiogasStream();
    BiogasUpgrader upgrader = new BiogasUpgrader("BGU-2", rawBiogas);
    upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.AMINE_SCRUBBING);
    upgrader.run();

    assertTrue(upgrader.getBiomethaneMethanePercent() > 95.0,
        "Amine scrubbing should give >95% CH4, got " + upgrader.getBiomethaneMethanePercent());
    assertTrue(upgrader.getMethaneSlipPercent() < 1.0, "Amine scrubbing should have <1% methane slip");
  }

  @Test
  void testMembraneSeparation() {
    StreamInterface rawBiogas = createRawBiogasStream();
    BiogasUpgrader upgrader = new BiogasUpgrader("BGU-3", rawBiogas);
    upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.MEMBRANE);
    upgrader.run();

    assertTrue(upgrader.getBiomethaneMethanePercent() > 90.0, "Membrane should give >90% CH4");
    assertTrue(upgrader.getMethaneSlipPercent() < 2.0, "Membrane should have <2% methane slip");
  }

  @Test
  void testPSA() {
    StreamInterface rawBiogas = createRawBiogasStream();
    BiogasUpgrader upgrader = new BiogasUpgrader("BGU-4", rawBiogas);
    upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.PSA);
    upgrader.run();

    assertTrue(upgrader.getBiomethaneMethanePercent() > 90.0, "PSA should give >90% CH4");
    assertTrue(upgrader.getEnergyConsumptionKW() > 0.0, "PSA should consume energy");
  }

  @Test
  void testAmineGivesHigherPurityThanWater() {
    StreamInterface biogas1 = createRawBiogasStream();
    BiogasUpgrader amine = new BiogasUpgrader("amine", biogas1);
    amine.setTechnology(BiogasUpgrader.UpgradingTechnology.AMINE_SCRUBBING);
    amine.run();

    StreamInterface biogas2 = createRawBiogasStream();
    BiogasUpgrader water = new BiogasUpgrader("water", biogas2);
    water.setTechnology(BiogasUpgrader.UpgradingTechnology.WATER_SCRUBBING);
    water.run();

    assertTrue(amine.getBiomethaneMethanePercent() > water.getBiomethaneMethanePercent(),
        "Amine scrubbing should give higher purity than water scrubbing");
    assertTrue(amine.getMethaneSlipPercent() < water.getMethaneSlipPercent(),
        "Amine scrubbing should have lower methane slip");
  }

  @Test
  void testOutletStreams() {
    StreamInterface rawBiogas = createRawBiogasStream();
    BiogasUpgrader upgrader = new BiogasUpgrader("BGU-out", rawBiogas);
    upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.AMINE_SCRUBBING);
    upgrader.run();

    assertNotNull(upgrader.getBiomethaneOutStream(), "Biomethane stream should exist");
    assertNotNull(upgrader.getOffgasOutStream(), "Off-gas stream should exist");

    assertEquals(2, upgrader.getOutletStreams().size(), "Should have 2 outlet streams");
    assertEquals(1, upgrader.getInletStreams().size(), "Should have 1 inlet stream");

    // Off-gas should be CO2-rich
    SystemInterface offgas = upgrader.getOffgasOutStream().getThermoSystem();
    assertTrue(offgas.hasComponent("CO2"), "Off-gas should contain CO2");
  }

  @Test
  void testWobbeIndex() {
    StreamInterface rawBiogas = createRawBiogasStream();
    BiogasUpgrader upgrader = new BiogasUpgrader("BGU-wobbe", rawBiogas);
    upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.AMINE_SCRUBBING);
    upgrader.run();

    double wobbe = upgrader.getWobbeIndex();
    assertTrue(wobbe > 30.0 && wobbe < 60.0, "Wobbe index should be in reasonable range (30-60 MJ/Nm3), got " + wobbe);
  }

  @Test
  void testCustomRemovalEfficiency() {
    StreamInterface rawBiogas = createRawBiogasStream();
    BiogasUpgrader upgrader = new BiogasUpgrader("BGU-custom", rawBiogas);
    upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.WATER_SCRUBBING);
    upgrader.setCO2RemovalEfficiency(0.995);
    upgrader.setMethaneRecovery(0.995);
    upgrader.run();

    assertTrue(upgrader.getBiomethaneMethanePercent() > 98.0, "Custom high-efficiency should give >98% CH4");
    assertTrue(upgrader.getMethaneSlipPercent() < 1.0, "Custom high-recovery should give <1% slip");
  }

  @Test
  void testFlowRateConservation() {
    StreamInterface rawBiogas = createRawBiogasStream();
    BiogasUpgrader upgrader = new BiogasUpgrader("BGU-balance", rawBiogas);
    upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.MEMBRANE);
    upgrader.run();

    double inletFlow = rawBiogas.getThermoSystem().getFlowRate("mole/hr");
    double biomethaneFlow = upgrader.getBiomethaneOutStream().getThermoSystem().getFlowRate("mole/hr");
    double offgasFlow = upgrader.getOffgasOutStream().getThermoSystem().getFlowRate("mole/hr");

    double balance = Math.abs(inletFlow - biomethaneFlow - offgasFlow) / inletFlow;
    assertTrue(balance < 0.01, "Molar balance should be conserved within 1%, got " + (balance * 100) + "% error");
  }

  @Test
  void testGetResults() {
    StreamInterface rawBiogas = createRawBiogasStream();
    BiogasUpgrader upgrader = new BiogasUpgrader("BGU-results", rawBiogas);
    upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.AMINE_SCRUBBING);
    upgrader.run();

    Map<String, Object> results = upgrader.getResults();
    assertNotNull(results);
    assertTrue(results.containsKey("technology"));
    assertTrue(results.containsKey("biomethaneMethane_volPercent"));
    assertTrue(results.containsKey("wobbeIndex_MJperNm3"));
    assertTrue(results.containsKey("meetsGridInjectionSpec"));
    assertEquals("AMINE_SCRUBBING", results.get("technology"));
  }

  @Test
  void testToJson() {
    StreamInterface rawBiogas = createRawBiogasStream();
    BiogasUpgrader upgrader = new BiogasUpgrader("BGU-json", rawBiogas);
    upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.PSA);
    upgrader.run();

    String json = upgrader.toJson();
    assertNotNull(json);
    assertTrue(json.contains("PSA"), "JSON should contain technology name");
    assertTrue(json.contains("wobbeIndex"), "JSON should contain Wobbe index");
  }

  @Test
  void testToString() {
    StreamInterface rawBiogas = createRawBiogasStream();
    BiogasUpgrader upgrader = new BiogasUpgrader("BGU-str", rawBiogas);

    // Before run
    String beforeRun = upgrader.toString();
    assertTrue(beforeRun.contains("not yet run"), "Should say not yet run");

    // After run
    upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.WATER_SCRUBBING);
    upgrader.run();
    String afterRun = upgrader.toString();
    assertTrue(afterRun.contains("WATER_SCRUBBING"), "Should contain technology name");
    assertTrue(afterRun.contains("Nm3/hr"), "Should contain flow rate unit");
  }

  @Test
  void testOutletPressureSetting() {
    StreamInterface rawBiogas = createRawBiogasStream();
    BiogasUpgrader upgrader = new BiogasUpgrader("BGU-press", rawBiogas);
    upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.MEMBRANE);
    upgrader.setOutletPressure(8.0); // 8 bara for grid injection
    upgrader.run();

    double outPressure = upgrader.getBiomethaneOutStream().getThermoSystem().getPressure();
    assertEquals(8.0, outPressure, 0.1, "Outlet pressure should be 8 bara");
  }

  /**
   * Upgrades 2000 kg/h of an invented raw biogas with membranes.
   *
   * @param namesAndFractions component names, each followed by its mole fraction
   * @return the upgrader after the run
   */
  private BiogasUpgrader upgradeWithMembrane(Object... namesAndFractions) {
    SystemInterface biogas = new SystemSrkEos(308.15, 1.2);
    for (int i = 0; i < namesAndFractions.length; i += 2) {
      biogas.addComponent((String) namesAndFractions[i], ((Number) namesAndFractions[i + 1]).doubleValue());
    }
    biogas.setMixingRule("classic");
    Stream stream = new Stream("raw biogas", biogas);
    stream.setFlowRate(2000.0, "kg/hr");
    stream.run();
    BiogasUpgrader upgrader = new BiogasUpgrader("BGU", stream);
    upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.MEMBRANE);
    upgrader.run();
    return upgrader;
  }

  @Test
  void wobbeIndexCountsHeavierHydrocarbons() {
    // Hand values from the gross heating values and molar masses of the pure real gases at 0 degC. The hand mixing is
    // linear, where ISO 6976 uses the compressibility of the mixture, so they agree within 0.5 %.
    assertEquals(51.5816, upgradeWithMembrane("methane", 0.60, "CO2", 0.40).getWobbeIndex(), 0.1);
    assertEquals(54.6155, upgradeWithMembrane("methane", 0.57, "CO2", 0.38, "propane", 0.05).getWobbeIndex(), 0.27);
    assertEquals(55.9903,
        upgradeWithMembrane("methane", 0.55, "CO2", 0.35, "ethane", 0.05, "propane", 0.05).getWobbeIndex(), 0.28);
  }

  @Test
  void wobbeIndexIsTheSameAsForTheProductStream() {
    BiogasUpgrader upgrader = upgradeWithMembrane("methane", 0.55, "CO2", 0.35, "hydrogen", 0.03, "nitrogen", 0.03,
        "oxygen", 0.01, "CO", 0.01, "n-butane", 0.01, "water", 0.01);
    Standard_ISO6976 iso6976 = new Standard_ISO6976(upgrader.getBiomethaneOutStream().getFluid(), 0.0, 25.0, "volume");
    iso6976.calculate();
    assertEquals(iso6976.getValue("SuperiorWobbeIndex") / 1000.0, upgrader.getWobbeIndex(), 1.0e-9);
  }

  @Test
  void hydrogenSulfideAboveTheLimitFailsTheGridSpecification() {
    BiogasUpgrader sour = upgradeWithMembrane("methane", 0.5995, "CO2", 0.40, "H2S", 0.0005);
    // 24.65 ppm by mole x 34.08 g/mol / 22.414 L/mol
    assertEquals(37.5, sour.getBiomethaneH2S(), 0.1);
    assertFalse(sour.meetsGridInjectionSpec());
    assertEquals(1, sour.getGridSpecificationFailures().size(), "Only H2S is outside its limit");
    assertTrue(sour.getGridSpecificationFailures().get(0).startsWith("H2S 37."));
    assertEquals(Boolean.FALSE, sour.getResults().get("meetsGridInjectionSpec"));
    assertEquals(sour.getGridSpecificationFailures(), sour.getResults().get("gridSpecFailures"));
    assertTrue(sour.toString().contains("not met, H2S"));

    BiogasUpgrader sweet = upgradeWithMembrane("methane", 0.59996, "CO2", 0.40, "H2S", 0.00004);
    assertTrue(sweet.getBiomethaneH2S() > 0.0 && sweet.getBiomethaneH2S() < 5.0);
    assertTrue(sweet.meetsGridInjectionSpec(), () -> sweet.getGridSpecificationFailures().toString());
    assertEquals(Boolean.TRUE, sweet.getResults().get("meetsGridInjectionSpec"));
  }

  @Test
  void waterAndOxygenAboveTheLimitsAreNamed() {
    BiogasUpgrader wet = upgradeWithMembrane("methane", 0.59, "CO2", 0.39, "water", 0.02);
    assertEquals(1, wet.getGridSpecificationFailures().size());
    assertTrue(wet.getGridSpecificationFailures().get(0).startsWith("water "));

    BiogasUpgrader withAir = upgradeWithMembrane("methane", 0.61, "CO2", 0.365, "oxygen", 0.025);
    assertTrue(withAir.getBiomethaneOxygenPercent() > 1.0);
    assertEquals(1, withAir.getGridSpecificationFailures().size());
    assertTrue(withAir.getGridSpecificationFailures().get(0).startsWith("oxygen "));
  }

  @Test
  void gridLimitsCanBeChanged() {
    BiogasUpgrader upgrader = upgradeWithMembrane("methane", 0.57, "CO2", 0.38, "propane", 0.05);
    List<String> failures = upgrader.getGridSpecificationFailures();
    assertEquals(1, failures.size(), "The Wobbe index is inside the band, only methane is low");
    assertTrue(failures.get(0).startsWith("methane 90."));

    upgrader.getGridSpecification().setMinimumMethanePercent(85.0);
    assertTrue(upgrader.meetsGridInjectionSpec(), "No new run is needed after a changed limit");

    BiomethaneGridSpecification narrow = new BiomethaneGridSpecification();
    narrow.setMinimumMethanePercent(85.0);
    narrow.setWobbeIndexRange(45.0, 50.0);
    upgrader.setGridSpecification(narrow);
    assertEquals(1, upgrader.getGridSpecificationFailures().size());
    assertTrue(upgrader.getGridSpecificationFailures().get(0).contains("above the maximum 50.00 MJ/Nm3"));
    assertThrows(IllegalArgumentException.class, () -> upgrader.setGridSpecification(null));
  }

  @Test
  void invalidGridLimitsAreRefusedAndKeepTheOldValues() {
    BiomethaneGridSpecification specification = new BiomethaneGridSpecification();
    Map<String, Object> before = specification.toMap();
    assertThrows(IllegalArgumentException.class, () -> specification.setWobbeIndexRange(56.5, 48.0));
    assertThrows(IllegalArgumentException.class, () -> specification.setWobbeIndexRange(48.0, Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> specification.setMaximumH2S(-1.0));
    assertThrows(IllegalArgumentException.class, () -> specification.setMaximumWater(Double.POSITIVE_INFINITY));
    assertThrows(IllegalArgumentException.class, () -> specification.setMinimumMethanePercent(101.0));
    assertThrows(IllegalArgumentException.class, () -> specification.setMaximumCO2Percent(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> specification.setMaximumOxygenPercent(-0.1));
    assertEquals(before, specification.toMap());
  }

  @Test
  void unknownQualityIsNeverAccepted() {
    BiogasUpgrader notRun = new BiogasUpgrader("BGU-new", createRawBiogasStream());
    assertFalse(notRun.meetsGridInjectionSpec());
    assertEquals(Boolean.FALSE, notRun.getResults().get("meetsGridInjectionSpec"));

    List<String> failures = new BiomethaneGridSpecification().findFailures(Double.NaN, Double.NaN, Double.NaN,
        Double.NaN, Double.NaN, Double.NaN);
    assertEquals(6, failures.size(), "Each unknown property is reported once");
  }

  @Test
  void emptyProductGivesNoWobbeIndex() {
    SystemInterface carbonDioxide = new SystemSrkEos(308.15, 1.2);
    carbonDioxide.addComponent("CO2", 1.0);
    carbonDioxide.setMixingRule("classic");
    Stream stream = new Stream("CO2", carbonDioxide);
    stream.run();
    BiogasUpgrader upgrader = new BiogasUpgrader("BGU-empty", stream);
    upgrader.setCO2RemovalEfficiency(1.0);
    upgrader.run();
    assertTrue(Double.isNaN(upgrader.getWobbeIndex()));
    assertFalse(upgrader.meetsGridInjectionSpec());
  }

  /** The example in docs/process/bioprocessing.md. */
  @Test
  void documentationExample() {
    StreamInterface biogasStream = createRawBiogasStream();
    BiogasUpgrader upgrader = new BiogasUpgrader("Upgrader", biogasStream);
    upgrader.setTechnology(BiogasUpgrader.UpgradingTechnology.MEMBRANE);
    upgrader.getGridSpecification().setWobbeIndexRange(48.0, 56.5);
    upgrader.getGridSpecification().setMaximumH2S(5.0);
    upgrader.run();

    StreamInterface biomethane = upgrader.getBiomethaneOutStream();
    StreamInterface offgas = upgrader.getOffgasOutStream();
    double wobbeIndex = upgrader.getWobbeIndex();
    boolean gridReady = upgrader.meetsGridInjectionSpec();
    List<String> reasons = upgrader.getGridSpecificationFailures();

    assertNotNull(biomethane);
    assertNotNull(offgas);
    assertTrue(wobbeIndex > 48.0);
    assertFalse(gridReady);
    assertEquals(2, reasons.size(), "H2S and water");
  }
}

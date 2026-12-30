package neqsim.process.mechanicaldesign.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.apache.commons.lang3.SerializationUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.costestimation.compressor.CompressorCostEstimate;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.JsonProcessExporter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;
import neqsim.thermo.system.SystemPrEos;

/** Compressor type in mechanical design, for the invented refrigeration duties in NeqSim-Colab issue 859. */
class CompressorTypeSelectionTest extends neqsim.NeqSimTest {
  /**
   * Run a compressor on a pure gas.
   *
   * @param gas component name
   * @param suctionC suction temperature in Celsius
   * @param suction suction pressure in bara
   * @param discharge discharge pressure in bara
   * @param flow mass flow in kg/hr
   * @param type compressor type, or null
   * @return solved compressor
   */
  private static Compressor run(String gas, double suctionC, double suction, double discharge, double flow,
      String type) {
    SystemPrEos fluid = new SystemPrEos(273.15 + suctionC, suction);
    fluid.addComponent(gas, 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(flow, "kg/hr");
    feed.run();
    Compressor compressor = new Compressor("K-1", feed);
    compressor.setOutletPressure(discharge);
    compressor.setIsentropicEfficiency(0.75);
    compressor.setCompressorType(type);
    compressor.run();
    return compressor;
  }

  /**
   * Run the ethane duty of the issue at a fixed 3000 rpm: 2 to 15 bara, 10 760 kg/h, 0.78 m3/s, about 500 kW.
   *
   * @param type compressor type, or null
   * @return solved compressor
   */
  private static Compressor ethane(String type) {
    Compressor compressor = run("ethane", -75.0, 2.0, 15.0, 10760.0, type);
    compressor.setSpeed(3000.0);
    compressor.run();
    return compressor;
  }

  @Test
  void refrigerationDutyGetsAScrewCompressorWithWeightAndFootprint() {
    Compressor compressor = ethane("auto");
    double power = compressor.getPower("kW");
    CompressorMechanicalDesign design = compressor.getMechanicalDesign();
    design.calcDesign();
    assertEquals(CompressorType.SCREW, design.getDesignedType());
    assertEquals("", design.getImpellerSizingWarning());
    assertTrue(design.isGeometryAndWeightValid());
    assertTrue(design.getCompressorTypeReason().startsWith("screw: first type that fits"));
    assertEquals(power, compressor.getPower("kW"), 0.0);
    ScrewCompressorSizing screw = (ScrewCompressorSizing) design.getPositiveDisplacementSizing();
    assertEquals(0.321, screw.getRotorDiameter(), 1e-12);
    assertEquals(3000.0, screw.getSpeed());
    // The rotors must sweep the inlet flow divided by the assumed volumetric efficiency.
    assertEquals(compressor.getInletStream().getFlowRate("m3/hr") / 3600.0 / 0.85, screw.getSweptVolumeFlow(), 1e-9);
    assertEquals(design.getWeightTotal(), design.getWeigthVesselShell() + design.getWeigthInternals()
        + design.getWeightPiping() + design.getWeightElectroInstrument() + design.getWeightStructualSteel(), 1e-6);
    // The numbers in docs/process/CompressorMechanicalDesign.md
    assertEquals(7.5, design.getWeightTotal() / 1000.0, 0.05);
    assertEquals(5.8, design.getModuleLength(), 0.05);
    assertEquals(4.0, design.getModuleWidth(), 0.05);
    assertTrue(Double.isNaN(design.getImpellerDiameter()));
    assertNull(design.getCasingDesignCalculator());
    assertEquals(1.15 * power, design.getDriverPower(), 1e-6);
  }

  @Test
  void withoutATypeTheCentrifugalResultIsUnchanged() {
    Compressor compressor = ethane(null);
    CompressorMechanicalDesign design = compressor.getMechanicalDesign();
    design.calcDesign();
    assertEquals(CompressorType.CENTRIFUGAL, design.getDesignedType());
    assertEquals(1452.549, design.getImpellerDiameter(), 0.01);
    assertEquals(15955.8, design.getWeightTotal(), 1.0);
    assertTrue(design.getImpellerSizingWarning().contains("Set compressorType to auto"));
    assertNull(design.getPositiveDisplacementSizing());
    assertEquals("", design.getCompressorTypeReason());
  }

  /**
   * Compare the swept volume and weight with the four rotor lengths of the published 204 mm screw compressor.
   *
   * @param lengthRatio rotor length divided by diameter
   * @param sweptVolume published swept volume at 3000 rpm in m3/h
   * @param weight published weight in kg
   */
  @ParameterizedTest
  @CsvSource({"1.10, 815, 760", "1.45, 1095, 850", "1.65, 1220, 887", "1.93, 1340, 925"})
  void screwAgreesWithThePublishedMachine(double lengthRatio, double sweptVolume, double weight) {
    double flow = 0.85 * 0.48 * Math.pow(0.204, 3) * lengthRatio * 50.0;
    ScrewCompressorSizing screw = new ScrewCompressorSizing(
        new CompressorDuty(flow * (1.0 - 1e-9), 2.0, 10.0, 280.0, 340.0, 100.0));
    assertTrue(screw.isFeasible());
    assertEquals(0.204, screw.getRotorDiameter(), 1e-12);
    assertEquals(sweptVolume, screw.getSweptVolumeFlow() * 3600.0, 0.07 * sweptVolume);
    assertEquals(weight, screw.getMachineWeight(), 0.03 * weight);
  }

  @Test
  void reciprocatingStagesKeepRatioAndTemperatureLimits() {
    Compressor compressor = run("methane", 30.0, 5.0, 100.0, 5000.0, "auto");
    CompressorMechanicalDesign design = compressor.getMechanicalDesign();
    design.calcDesign();
    assertEquals(CompressorType.RECIPROCATING, design.getDesignedType());
    assertTrue(design.getCompressorTypeReason().contains("Not screw: Discharge pressure"));
    ReciprocatingCompressorSizing machine = (ReciprocatingCompressorSizing) design.getPositiveDisplacementSizing();
    assertEquals(3, design.getNumberOfStages());
    assertTrue(machine.isIntercooled());
    assertTrue(machine.getNotes().get(0).contains("no intercooler"));
    JsonObject json = JsonParser.parseString(design.toJson()).getAsJsonObject();
    assertEquals("API 618", json.get("designStandard").getAsString());
    double pressure = 5.0;
    for (com.google.gson.JsonElement element : json.getAsJsonObject("positiveDisplacementSizing")
        .getAsJsonArray("stageDetails")) {
      JsonObject stage = element.getAsJsonObject();
      assertEquals(pressure, stage.get("suctionPressure_bara").getAsDouble(), 1e-9);
      pressure = stage.get("dischargePressure_bara").getAsDouble();
      assertTrue(stage.get("dischargeTemperature_C").getAsDouble() <= 135.0);
      assertTrue(stage.get("rodLoadUse").getAsDouble() <= 1.0);
    }
    assertEquals(100.0, pressure, 1e-6);
  }

  @Test
  void documentedReciprocatingExampleIsReproduced() {
    CompressorMechanicalDesign design = ethane("reciprocating").getMechanicalDesign();
    design.calcDesign();
    ReciprocatingCompressorSizing machine = (ReciprocatingCompressorSizing) design.getPositiveDisplacementSizing();
    assertEquals(2, machine.getThrowCount());
    assertEquals(2, design.getNumberOfStages());
    assertFalse(machine.isIntercooled());
    assertEquals(11.9, design.getWeightTotal() / 1000.0, 0.05);
    assertEquals(4.8, design.getModuleLength(), 0.05);
    assertEquals(7.3, design.getModuleWidth(), 0.05);
  }

  @Test
  void rodLoadAndDisplacementMatchAHandCalculation() {
    // One stage, 0.2 m3/s from 10 to 25 bara, on two throws of the 140 mm frame at 1000 rpm.
    CompressorDuty duty = new CompressorDuty(0.2, 10.0, 25.0, 300.0, 300.0 * Math.pow(2.5, 0.25), 250.0);
    ReciprocatingCompressorSizing machine = new ReciprocatingCompressorSizing(duty);
    assertTrue(machine.isFeasible(), machine.getIssues().toString());
    assertEquals(1, machine.getStages());
    assertEquals(2, machine.getThrowCount());
    double efficiency = 0.97 - 0.12 * (Math.pow(2.5, 0.75) - 1.0) - 0.03;
    double rodArea = Math.PI * 0.051 * 0.051 / 4.0;
    double pistonArea = (0.2 / efficiency / 2.0 / (0.140 * 1000.0 / 60.0) + rodArea) / 2.0;
    JsonObject stage = JsonParser.parseString(new com.google.gson.Gson().toJson(machine.toMap())).getAsJsonObject()
        .getAsJsonArray("stageDetails").get(0).getAsJsonObject();
    assertEquals(1000.0 * Math.sqrt(4.0 * pistonArea / Math.PI), stage.get("bore_mm").getAsDouble(), 1e-6);
    double compression = 1.0e5 * (25.0 * pistonArea - 10.0 * (pistonArea - rodArea)) / 178.0e3;
    double tension = 1.0e5 * (25.0 * (pistonArea - rodArea) - 10.0 * pistonArea) / 165.0e3;
    assertEquals(Math.max(compression, tension), stage.get("rodLoadUse").getAsDouble(), 1e-9);
  }

  @Test
  void largeDutyStaysCentrifugalAndTinyDutyReportsEveryReason() {
    Compressor large = run("methane", 30.0, 50.0, 100.0, 200000.0, "auto");
    large.getMechanicalDesign().calcDesign();
    assertEquals(CompressorType.CENTRIFUGAL, large.getMechanicalDesign().getDesignedType());
    assertTrue(large.getMechanicalDesign().isGeometryAndWeightValid());
    Compressor reference = run("methane", 30.0, 50.0, 100.0, 200000.0, null);
    reference.getMechanicalDesign().calcDesign();
    assertEquals(reference.getMechanicalDesign().getWeightTotal(), large.getMechanicalDesign().getWeightTotal(), 1e-9);

    Compressor tiny = run("methane", 30.0, 40.0, 100.0, 100.0, "auto");
    CompressorMechanicalDesign design = tiny.getMechanicalDesign();
    design.calcDesign();
    assertFalse(design.isGeometryAndWeightValid());
    assertTrue(design.getCompressorTypeReason().startsWith("No type fits"));
    assertTrue(design.getCompressorTypeReason().contains("Not screw")
        && design.getCompressorTypeReason().contains("Not reciprocating")
        && design.getCompressorTypeReason().contains("Not centrifugal"));
  }

  @Test
  void aRequestedTypeThatDoesNotFitGivesIssuesAndNoNumbers() {
    CompressorMechanicalDesign design = run("methane", 30.0, 50.0, 100.0, 200000.0, "screw").getMechanicalDesign();
    design.calcDesign();
    assertEquals(CompressorType.SCREW, design.getDesignedType());
    assertFalse(design.isGeometryAndWeightValid());
    assertTrue(design.getImpellerSizingWarning().contains("sizing as a screw compressor failed"));
    assertTrue(Double.isNaN(design.getWeightTotal()));
    assertFalse(design.validateDesign().isValid());
    assertNotNull(JsonParser.parseString(design.toJson()));
  }

  @Test
  void invalidDutyAndUnknownTypeAreRefused() {
    CompressorDuty noFlow = new CompressorDuty(0.0, 2.0, 10.0, 280.0, 340.0, 100.0);
    assertFalse(new ScrewCompressorSizing(noFlow).isFeasible());
    assertFalse(new ReciprocatingCompressorSizing(noFlow).isFeasible());
    assertFalse(new ScrewCompressorSizing(new CompressorDuty(0.5, 2.0, 10.0, 280.0, Double.NaN, 100.0)).isFeasible());
    Compressor compressor = new Compressor("K-1");
    assertThrows(IllegalArgumentException.class, () -> compressor.setCompressorType("scroll"));
    compressor.setCompressorType(" Screw ");
    assertEquals("screw", compressor.getCompressorType());
  }

  @Test
  void aChangedDutyOrTypeInvalidatesTheSize() {
    Compressor compressor = ethane("screw");
    CompressorMechanicalDesign design = compressor.getMechanicalDesign();
    design.calcDesign();
    compressor.run();
    assertTrue(design.isGeometryAndWeightValid(), design.getImpellerSizingWarning());
    compressor.setCompressorType("reciprocating");
    assertFalse(design.isGeometryAndWeightValid());
    compressor.setCompressorType("screw");
    compressor.setOutletPressure(12.0);
    compressor.run();
    assertFalse(design.isGeometryAndWeightValid());
    design.calcDesign();
    assertTrue(design.isGeometryAndWeightValid());
    compressor.setCompressorType(null);
    design.calcDesign();
    assertEquals(CompressorType.CENTRIFUGAL, design.getDesignedType());
    CompressorMechanicalDesign copy = SerializationUtils.clone(ethane("screw")).getMechanicalDesign();
    copy.calcDesign();
    assertEquals(CompressorType.SCREW, copy.getDesignedType());
  }

  @Test
  void costFollowsTheDesignedTypeUnlessTheUserSetsAnother() {
    Compressor compressor = ethane("auto");
    CompressorMechanicalDesign design = compressor.getMechanicalDesign();
    design.calcDesign();
    CompressorCostEstimate cost = (CompressorCostEstimate) design.getCostEstimate();
    assertEquals("screw", cost.getCompressorType());
    assertEquals(1, cost.getNumberOfSections());
    cost.setCompressorType("centrifugal");
    assertEquals("centrifugal", cost.getCompressorType());
    CompressorDesignFeasibilityReport report = new CompressorDesignFeasibilityReport(compressor);
    report.setGenerateCurves(false);
    report.generateReport();
    JsonObject json = JsonParser.parseString(report.toJson()).getAsJsonObject();
    assertTrue(json.toString().contains("\"compressorType\":\"screw\""));
    assertFalse(json.toString().contains("PRESSURE_RATIO"));
  }

  @Test
  void autoSizeOfAScrewCompressorAttachesNoCentrifugalMap() {
    Compressor compressor = ethane("auto");
    compressor.autoSize(1.2);
    assertTrue(compressor.isAutoSized());
    assertFalse(compressor.getCompressorChart().isUseCompressorChart());
    assertFalse(compressor.isSolveSpeed());
    assertEquals(1.2 * compressor.getPower("kW"), compressor.getMechanicalDesign().maxDesignPower, 1e-6);
    assertTrue(compressor.getSizingReport().contains("Compressor Type: screw"));
    assertTrue(compressor.getSizingReportJson().contains("321 mm rotor"));
    Compressor centrifugal = run("methane", 30.0, 50.0, 100.0, 200000.0, "auto");
    centrifugal.autoSize(1.2);
    assertTrue(centrifugal.getCompressorChart().isUseCompressorChart());
    centrifugal.getMechanicalDesign().calcDesign();
    assertTrue(centrifugal.getMechanicalDesign().getCompressorTypeReason().contains("active performance map"));
  }

  @Test
  void jsonModelReadsExportsAndRefusesTheType() {
    String json = "{'fluid':{'model':'PR','temperature':198.15,'pressure':2.0,'components':{'ethane':1.0}},"
        + "'process':[{'type':'Stream','name':'feed','properties':{'flowRate':[10760.0,'kg/hr']}},"
        + "{'type':'Compressor','name':'K-1','inlet':'feed','properties':{'outletPressure':[15.0,'bara'],"
        + "'isentropicEfficiency':0.75,'compressorType':'TYPE'}}]}";
    SimulationResult result = ProcessSystem.fromJsonAndRun(json.replace('\'', '"').replace("TYPE", "auto"));
    assertFalse(result.isError(), result.toString());
    Compressor compressor = (Compressor) result.getProcessSystem().getUnit("K-1");
    assertEquals("auto", compressor.getCompressorType());
    assertTrue(new JsonProcessExporter().toJson(result.getProcessSystem()).replace(" ", "")
        .contains("\"compressorType\":\"auto\""));
    SimulationResult refused = ProcessSystem.fromJsonAndRun(json.replace('\'', '"').replace("TYPE", "scroll"));
    assertTrue(refused.isError());
    assertTrue(refused.getErrors().toString().contains("compressorType")
        || refused.toJson().contains("INVALID_COMPRESSOR_TYPE"));
  }
}

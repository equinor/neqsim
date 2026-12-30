package neqsim.process.mechanicaldesign.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/** Preliminary speed selection for the synthetic lean-gas export duty in NeqSim-Colab issue 895. */
class CompressorSpeedSelectionTest extends neqsim.NeqSimTest {
  /**
   * Build an efficiency-only compressor at 3 MSm3/day and 49 to 101.5 bara.
   *
   * @return run compressor with an unspecified speed
   */
  private Compressor leanGasDuty() {
    SystemSrkEos gas = new SystemSrkEos(298.15, 49.0);
    gas.addComponent("methane", 0.95);
    gas.addComponent("ethane", 0.03);
    gas.addComponent("nitrogen", 0.02);
    gas.setMixingRule("classic");
    Stream feed = new Stream("Feed", gas);
    feed.setFlowRate(3.0, "MSm3/day");
    feed.run();
    Compressor compressor = Compressor.builder("Export").inletStream(feed).build();
    compressor.setOutletPressure(101.5);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.77);
    compressor.run();
    return compressor;
  }

  @Test
  void selectsAConsistentDesignSpeedWithoutChangingTheProcess() {
    Compressor compressor = leanGasDuty();
    compressor.initMechanicalLosses(120.0);
    CompressorMechanicalDesign design = compressor.getMechanicalDesign();
    design.calcDesign();
    assertTrue(design.isImpellerSpeedSelected(), design.getImpellerSizingWarning());
    assertTrue(design.isGeometryAndWeightValid());
    assertEquals(3000.0, compressor.getSpeed());
    assertEquals(120.0, compressor.getMechanicalLosses().getShaftDiameter());
    double rpm = design.getImpellerSizingSpeedRPM();
    assertTrue(rpm > 3000.0 && rpm <= compressor.getMaximumSpeed());
    assertEquals(4, design.getNumberOfStages());
    double diameter = design.getImpellerDiameter() / 1000.0;
    assertEquals(Math.PI * diameter * rpm / 60.0, design.getTipSpeed(), 1e-9);
    assertEquals(
        compressor.getInletStream().getFlowRate("m3/hr") / (3600.0 * diameter * diameter * design.getTipSpeed()),
        design.getFlowCoefficient(), 1e-12);
    assertTrue(design.getFlowCoefficient() >= 0.01 && design.getFlowCoefficient() <= 0.15);
    assertEquals(1.05 * rpm, design.getMaxContinuousSpeed(), 1e-9);
    JsonObject response = JsonParser.parseString(design.toJson()).getAsJsonObject();
    assertTrue(response.get("impellerSpeedSelected").getAsBoolean());
    assertTrue(response.get("geometryAndWeightValid").getAsBoolean());
    assertEquals(rpm / 3000.0, response.get("twoPoleGearRatio50Hz").getAsDouble(), 1e-10);
    assertEquals(rpm / 3600.0, response.get("twoPoleGearRatio60Hz").getAsDouble(), 1e-10);
    design.calcDesign();
    assertEquals(rpm, design.getImpellerSizingSpeedRPM(), 1e-9);
    CompressorDesignFeasibilityReport report = new CompressorDesignFeasibilityReport(compressor);
    report.setGenerateCurves(false);
    report.generateReport();
    JsonObject mechanical = JsonParser.parseString(report.toJson()).getAsJsonObject()
        .getAsJsonObject("mechanicalDesign");
    assertTrue(mechanical.get("impellerSpeedSelected").getAsBoolean());
    assertEquals(rpm, mechanical.get("impellerSizingSpeed_rpm").getAsDouble(), 1e-9);
  }

  @Test
  void explicitDefaultSpeedRemainsFixedAndFailedGeometryIsFlagged() {
    Compressor compressor = leanGasDuty();
    CompressorMechanicalDesign design = compressor.getMechanicalDesign();
    design.calcDesign();
    compressor.setSpeed(3000.0);
    assertFalse(design.isGeometryAndWeightValid());
    design.calcDesign();
    assertFalse(design.isImpellerSpeedSelected());
    assertEquals(3000.0, design.getImpellerSizingSpeedRPM());
    assertTrue(design.getFlowCoefficient() < 0.01);
    assertFalse(design.isGeometryAndWeightValid());
    assertTrue(Double.isNaN(design.getTwoPoleGearRatio(50.0)));
    JsonObject cad = JsonParser.parseString(design.toDesignDataJson()).getAsJsonObject();
    assertFalse(cad.get("geometryAndWeightValid").getAsBoolean());
    compressor.setSpeed(11000.0);
    compressor.run();
    design.calcDesign();
    assertTrue(design.isGeometryAndWeightValid());
    assertFalse(design.isImpellerSpeedSelected());
    assertEquals(11000.0, design.getImpellerSizingSpeedRPM());
    assertFalse(Compressor.builder("Fixed").inletStream(compressor.getInletStream()).speed(3000.0).build()
        .canSelectMechanicalDesignSpeed());
  }

  @Test
  void constrainedSearchIncreasesStagesThenClearsFailedResults() {
    Compressor compressor = leanGasDuty();
    CompressorMechanicalDesign design = compressor.getMechanicalDesign();
    compressor.setMaximumSpeed(6000.0);
    design.calcDesign();
    assertTrue(design.isGeometryAndWeightValid(), design.getImpellerSizingWarning());
    assertTrue(design.getNumberOfStages() > 4);
    assertTrue(design.getImpellerSizingSpeedRPM() <= 6000.0);
    compressor.setMaximumSpeed(3000.0);
    assertFalse(design.isImpellerSizingFeasible());
    design.calcDesign();
    assertFalse(design.isGeometryAndWeightValid());
    assertFalse(design.isImpellerSpeedSelected());
    assertTrue(design.getImpellerSizingWarning().contains("No feasible"));
    assertTrue(Double.isNaN(design.getImpellerDiameter()));
    assertTrue(Double.isNaN(design.getWeightTotal()));
    assertTrue(Double.isNaN(design.getMaxContinuousSpeed()));
    assertEquals(0, design.getNumberOfStages());
    compressor.setMaximumSpeed(11000.0);
    compressor.setMinimumSpeed(11000.0);
    design.calcDesign();
    assertTrue(design.isGeometryAndWeightValid());
    assertEquals(11000.0, design.getImpellerSizingSpeedRPM());
  }
}

package neqsim.process.mechanicaldesign.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;

/** Sizing of heaters and coolers from the utility side. All cases are synthetic. */
class UtilitySideSizingTest {
  private static Stream stream(String component, double massFlow, double temperatureC, double pressure) {
    SystemInterface fluid = new SystemPrEos(273.15 + temperatureC, pressure);
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule("classic");
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(massFlow, "kg/hr");
    stream.run();
    return stream;
  }

  private static Cooler propaneCondenser(double supplyC, double returnC, double coefficient) {
    Cooler cooler = new Cooler("E201", stream("propane", 23690.0, 78.0, 15.0));
    cooler.setOutTemperature(40.0, "C");
    cooler.setUtilitySupplyTemperature(supplyC, "C");
    cooler.setUtilityReturnTemperature(returnC, "C");
    cooler.setUtilityOverallHeatTransferCoefficient(coefficient);
    cooler.setHeatExchangerType("SHELL_AND_TUBE");
    cooler.run();
    return cooler;
  }

  private static boolean warns(HeatExchangerMechanicalDesign design, String code) {
    return design.getThermalWarnings().stream().anyMatch(warning -> warning.startsWith(code));
  }

  @Test
  void condenserUsesTheCondensingTemperatureAndClosesTheAreaBalance() {
    Cooler cooler = propaneCondenser(25.0, 35.0, 800.0);
    HeatExchangerMechanicalDesign design = cooler.getMechanicalDesign();
    design.calcDesign();

    // The end temperatures alone give 26.6 K. Most heat leaves near 44 C, against water between 25 and 35 C.
    double endMean = (43.0 - 15.0) / Math.log(43.0 / 15.0);
    double mean = design.getLogMeanTemperatureDifference();
    assertTrue(mean < 0.75 * endMean && mean > 9.0, "mean " + mean);
    assertTrue(design.getApproachTemperature() < 15.0 && design.getApproachTemperature() > 5.0);
    double factor = design.getLmtdCorrectionFactor();
    assertTrue(factor >= 0.75 && factor < 1.0);
    double transferred = 800.0 * design.getHeatTransferArea() * factor * mean;
    assertEquals(-cooler.getDuty(), transferred, 1.0e-6 * transferred);
    assertTrue(design.hasUtilityBasis());
    assertTrue(design.isOverallCoefficientSpecified());
  }

  @Test
  void twentyStepsAreEnoughForACondensingPlateau() {
    Cooler cooler = propaneCondenser(25.0, 35.0, 800.0);
    double coarse = drivingForce(cooler, UtilityDrivingForce.DEFAULT_STEPS).getMeanTemperatureDifference();
    double fine = drivingForce(cooler, 400).getMeanTemperatureDifference();
    assertEquals(fine, coarse, 0.01 * fine);
  }

  private static UtilityDrivingForce drivingForce(Cooler cooler, int steps) {
    return UtilityDrivingForce.calculate("E201", cooler.getInletStream(), cooler.getOutletStream(), 298.15, 308.15,
        false, steps);
  }

  @Test
  void singlePhaseCoolingAgreesWithTheEndTemperatures() {
    Cooler cooler = new Cooler("gas cooler", stream("methane", 20000.0, 100.0, 5.0));
    cooler.setOutTemperature(40.0, "C");
    cooler.setUtilitySupplyTemperature(25.0, "C");
    cooler.setUtilityReturnTemperature(35.0, "C");
    cooler.run();
    HeatExchangerMechanicalDesign design = cooler.getMechanicalDesign();
    design.calcDesign();
    double endMean = (65.0 - 15.0) / Math.log(65.0 / 15.0);
    assertEquals(endMean, design.getLogMeanTemperatureDifference(), 0.02 * endMean);
    assertEquals(15.0, design.getApproachTemperature(), 1.0e-6);
  }

  @Test
  void isothermalEvaporatorIsHeatedAndNeedsNoCorrection() {
    Heater evaporator = new Heater("evaporator", stream("ethane", 10760.0, -80.0, 2.0));
    evaporator.setDuty(1.0e6);
    evaporator.setUtilitySupplyTemperature(-60.0, "C");
    evaporator.setUtilityOverallHeatTransferCoefficient(600.0);
    evaporator.setHeatExchangerType("shell_and_tube");
    evaporator.run();
    HeatExchangerMechanicalDesign design = evaporator.getMechanicalDesign();
    design.calcDesign();
    double boiling = evaporator.getOutletStream().getTemperature("C");
    assertEquals(-60.0 - boiling, design.getApproachTemperature(), 0.05);
    assertEquals(1.0, design.getLmtdCorrectionFactor(), 1.0e-12);
    assertTrue(warns(design, "UTILITY_RETURN_ASSUMED"));
  }

  @Test
  void impossibleUtilityStopsAndLeavesNoOldSize() {
    Cooler cooler = propaneCondenser(25.0, 35.0, 800.0);
    HeatExchangerMechanicalDesign design = cooler.getMechanicalDesign();
    design.calcDesign();
    assertTrue(design.getHeatTransferArea() > 0.0);

    cooler.setUtilitySupplyTemperature(45.0, "C");
    cooler.setUtilityReturnTemperature(50.0, "C");
    IllegalStateException cross = assertThrows(IllegalStateException.class, design::calcDesign);
    assertTrue(cross.getMessage().contains("E201") && cross.getMessage().contains("temperature cross"));
    assertEquals(0.0, design.getHeatTransferArea(), 0.0);

    cooler.setUtilitySupplyTemperature(30.0, "C");
    cooler.setUtilityReturnTemperature(20.0, "C");
    assertThrows(IllegalStateException.class, design::calcDesign);
  }

  @Test
  void crossInsideTheCondenserIsFoundAlthoughBothEndsLookFine() {
    // Water at 25 to 70 C leaves 8 K and 15 K at the ends, but is warmer than the propane that condenses at 44 C.
    HeatExchangerMechanicalDesign design = propaneCondenser(25.0, 70.0, 800.0).getMechanicalDesign();
    assertThrows(IllegalStateException.class, design::calcDesign);
  }

  @Test
  void missingUtilityGivesAWarningAndNoReportedArea() {
    Cooler cooler = new Cooler("E201", stream("propane", 23690.0, 78.0, 15.0));
    cooler.setOutTemperature(40.0, "C");
    cooler.run();
    HeatExchangerMechanicalDesign design = cooler.getMechanicalDesign();
    design.calcDesign();
    assertFalse(design.hasUtilityBasis());
    assertTrue(warns(design, "UTILITY_NOT_SPECIFIED"));
    Map<String, Object> summary = design.getThermalDesignSummary();
    assertEquals("NOT_CALCULATED", summary.get("status"));
    assertFalse(summary.containsKey("area_m2"));
  }

  @Test
  void givenCoefficientIsUsedForEveryTypeAlsoBelowTheTypicalValue() {
    HeatExchangerMechanicalDesign design = propaneCondenser(25.0, 35.0, 300.0).getMechanicalDesign();
    design.calcDesign();
    assertEquals(HeatExchangerType.values().length, design.getSizingResults().size());
    for (HeatExchangerSizingResult result : design.getSizingResults()) {
      assertEquals(300.0, result.getOverallHeatTransferCoefficient(), 1.0e-6, result.getType().name());
    }
  }

  @Test
  void typicalCoefficientIsReportedAsAssumed() {
    Cooler cooler = propaneCondenser(25.0, 35.0, Double.NaN);
    cooler.setHeatExchangerType("AIR_COOLER");
    HeatExchangerMechanicalDesign design = cooler.getMechanicalDesign();
    design.calcDesign();
    assertEquals(90.0, design.getUsedOverallHeatTransferCoefficient(), 1.0e-9);
    assertTrue(warns(design, "OVERALL_COEFFICIENT_ASSUMED"));
    assertEquals("TYPICAL_FOR_TYPE", design.getThermalDesignSummary().get("overallCoefficientSource"));
  }

  @Test
  void smallApproachAndShellsInSeriesAreReported() {
    Cooler cooler = new Cooler("tight", stream("methane", 20000.0, 100.0, 5.0));
    cooler.setOutTemperature(28.0, "C");
    cooler.setUtilitySupplyTemperature(25.0, "C");
    cooler.setUtilityReturnTemperature(90.0, "C");
    cooler.setUtilityApproachTemperature(5.0, "C");
    cooler.setUtilityOverallHeatTransferCoefficient(200.0);
    cooler.setHeatExchangerType("SHELL_AND_TUBE");
    cooler.run();
    HeatExchangerMechanicalDesign design = cooler.getMechanicalDesign();
    design.calcDesign();
    assertTrue(warns(design, "APPROACH_BELOW_MINIMUM"));
    assertTrue(design.getShellsInSeries() > 1);
    assertTrue(design.getLmtdCorrectionFactor() >= LMTDcorrectionFactor.MIN_ACCEPTABLE_FT);
    assertTrue(warns(design, "SHELLS_IN_SERIES"));
  }

  @Test
  void selectedTypeSurvivesANewDesignAndUnknownTypesAreRefused() {
    Cooler cooler = propaneCondenser(25.0, 35.0, 800.0);
    cooler.initMechanicalDesign();
    assertEquals(HeatExchangerType.SHELL_AND_TUBE, cooler.getMechanicalDesign().getManualSelection());
    IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
        () -> cooler.setHeatExchangerType("kettle"));
    assertTrue(unknown.getMessage().contains("PLATE_AND_FRAME"));
    assertThrows(IllegalArgumentException.class, () -> cooler.setHeatExchangerType(null));
  }

  @Test
  void sizingDoesNotChangeTheSolvedStreams() {
    Cooler cooler = propaneCondenser(25.0, 35.0, 800.0);
    double inlet = cooler.getInletStream().getFluid().getEnthalpy();
    double outlet = cooler.getOutletStream().getFluid().getEnthalpy();
    cooler.getMechanicalDesign().calcDesign();
    assertEquals(inlet, cooler.getInletStream().getFluid().getEnthalpy(), 0.0);
    assertEquals(outlet, cooler.getOutletStream().getFluid().getEnthalpy(), 0.0);
  }
}

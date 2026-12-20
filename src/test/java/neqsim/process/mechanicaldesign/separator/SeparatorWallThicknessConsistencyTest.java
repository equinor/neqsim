package neqsim.process.mechanicaldesign.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.separator.GasScrubber;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.mechanicaldesign.designstandards.JointEfficiencyPlateStandard;
import neqsim.process.mechanicaldesign.designstandards.MaterialPlateDesignStandard;
import neqsim.process.mechanicaldesign.designstandards.PressureVesselDesignStandard;
import neqsim.thermo.system.SystemSrkEos;

/** Regression coverage for issue #3677: one sizing pass must describe one vessel. */
class SeparatorWallThicknessConsistencyTest extends neqsim.NeqSimTest {
  private Separator createSeparator(double initialDiameter, boolean scrubber, boolean liquidRich) {
    SystemSrkEos fluid = new SystemSrkEos(313.15, 20.0);
    fluid.addComponent("methane", liquidRich ? 0.1 : 0.8);
    fluid.addComponent("ethane", liquidRich ? 0.0 : 0.05);
    fluid.addComponent("propane", liquidRich ? 0.0 : 0.05);
    fluid.addComponent("n-decane", liquidRich ? 0.9 : 0.1);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(100000.0, "kg/hr");
    feed.run();
    Separator separator = scrubber ? new GasScrubber("scrubber", feed) : new Separator("separator", feed);
    if (!scrubber) {
      separator.setOrientation("horizontal");
    }
    separator.setInternalDiameter(initialDiameter);
    separator.addSeparatorSection("mesh", "mesh");
    separator.run();
    assertEquals(2, separator.getThermoSystem().getNumberOfPhases(), "Fixture must contain gas and liquid");
    SeparatorMechanicalDesign design = separator.getMechanicalDesign();
    design.setCompanySpecificDesignStandards("default");
    design.setMaxOperationPressure(25.0);
    design.setMaxOperationTemperature(80.0, "C");
    design.setCorrosionAllowance(0.0);
    return separator;
  }

  /** Fixed geometry must propagate to wall, shell, weight and capacity on every call. */
  @Test
  void specifiedGeometrySurvivesWallAndWeightCalculation() {
    Separator separator = createSeparator(2.8, false, false);
    separator.setSeparatorLength(11.2);
    separator.setDesignLiquidLevelFraction(0.35);
    SeparatorMechanicalDesign design = separator.getMechanicalDesign();
    design.setMaxOperationPressure(60.0);
    design.calcDesignForSpecifiedGeometry();
    assertEquals(2.8, separator.getInternalDiameter(), 0.0);
    assertEquals(11.2, separator.getSeparatorLength(), 0.0);
    assertEquals(0.35, separator.getDesignLiquidLevelFraction(), 0.0);
    assertEquals(Math.PI * 1.4 * 1.4 * 11.2, design.getVolumeTotal(), 1e-6);
    assertCoherentDesign(separator);
    double capacity = design.getMaxDesignGassVolumeFlow();
    assertTrue(capacity > 0.0);
    double wall = design.getWallThickness();

    // At unchanged K and densities the horizontal capacity scales with diameter squared and free area.
    separator.setInternalDiameter(1.4);
    separator.setSeparatorLength(6.0);
    separator.setDesignLiquidLevelFraction(0.5);
    design.calcDesignForSpecifiedGeometry();
    assertEquals(1.4, design.getInnerDiameter(), 0.0);
    assertEquals(6.0, design.getTantanLength(), 0.0);
    assertTrue(design.getWallThickness() < wall);
    assertEquals(capacity * 0.25 * 0.5 / 0.65, design.getMaxDesignGassVolumeFlow(), capacity * 1e-10);
    assertCoherentDesign(separator);

    // The single-call option does not disable normal hydraulic sizing.
    design.calcDesign();
    Separator fresh = createSeparator(1.4, false, false);
    fresh.getMechanicalDesign().setMaxOperationPressure(60.0);
    fresh.getMechanicalDesign().calcDesign();
    assertEquals(fresh.getInternalDiameter(), design.getInnerDiameter(), 1e-9);
    assertEquals(fresh.getSeparatorLength(), design.getTantanLength(), 1e-9);
  }

  /** Invalid geometry must be rejected before the pressure-wall calculation. */
  @Test
  void rejectsInvalidSpecifiedGeometry() {
    Separator separator = createSeparator(2.8, false, false);
    SeparatorMechanicalDesign design = separator.getMechanicalDesign();
    design.setTantanLength(0.0);
    assertThrows(IllegalArgumentException.class, design::calcDesignForSpecifiedGeometry);
    design.setTantanLength(11.2);
    design.setInnerDiameter(Double.NaN);
    assertThrows(IllegalArgumentException.class, design::calcDesignForSpecifiedGeometry);
    design.setInnerDiameter(2.8);
    separator.setDesignLiquidLevelFraction(1.1);
    assertThrows(IllegalArgumentException.class, design::calcDesignForSpecifiedGeometry);
  }

  /** Vertical vessels use the whole cross-section. Scrubbers have their own sizing routine. */
  @Test
  void specifiedVerticalGeometryUsesFullGasArea() {
    Separator separator = createSeparator(2.8, false, false);
    separator.setSeparatorLength(11.2);
    separator.setDesignLiquidLevelFraction(0.5);
    SeparatorMechanicalDesign design = separator.getMechanicalDesign();
    design.calcDesignForSpecifiedGeometry();
    double horizontalCapacity = design.getMaxDesignGassVolumeFlow();
    separator.setOrientation("vertical");
    design.calcDesignForSpecifiedGeometry();
    assertEquals(2.0 * horizontalCapacity, design.getMaxDesignGassVolumeFlow(), 1e-6);
    assertEquals(11.2, design.getTantanLength(), 0.0);
    assertCoherentDesign(separator);
    SeparatorMechanicalDesign scrubber = createSeparator(2.8, true, false).getMechanicalDesign();
    assertThrows(UnsupportedOperationException.class, scrubber::calcDesignForSpecifiedGeometry);
  }

  /** The wall basis must explain the selected thickness even after the design inputs change. */
  @Test
  void jsonPreservesWallSizingInputs() {
    SeparatorMechanicalDesign design = createSeparator(2.8, false, false).getMechanicalDesign();
    design.setMaxOperationPressure(60.0);
    design.setCorrosionAllowance(3.0);
    design.calcDesign();
    JsonObject report = JsonParser.parseString(design.toJson()).getAsJsonObject();
    assertEquals(66.0, report.get("maxDesignPressure").getAsDouble(), 1e-9);
    JsonObject basis = report.getAsJsonObject("wallThicknessBasis");
    assertEquals("maxOperatingPressure", basis.get("pressureSource").getAsString());
    assertEquals(60.0, basis.get("pressureBar").getAsDouble(), 1e-9);
    assertEquals(design.getInnerDiameter(), basis.get("innerDiameterM").getAsDouble(), 1e-12);
    assertEquals(design.getDesignStandard().get("pressure vessel design code").getStandardName(),
        basis.get("standard").getAsString());
    assertEquals(95.147650602, basis.get("allowableStressMPa").getAsDouble(), 1e-6);
    assertEquals(1.0, basis.get("jointEfficiency").getAsDouble(), 1e-12);
    assertEquals(3.0, basis.get("corrosionAllowanceMm").getAsDouble(), 1e-12);
    // ASME VIII-1 UG-27(c)(1), cylindrical shell using inside diameter. Pressure in MPa, allowance in m.
    double expected = 6.0 * design.getInnerDiameter() / (2.0 * 95.147650602 - 1.2 * 6.0) + 0.003;
    assertEquals(expected, basis.get("pressureThicknessM").getAsDouble(), 1e-10);
    assertEquals(expected, report.get("wallThickness").getAsDouble(), 1e-10);

    design.setMaxOperationPressure(1.0);
    design.setCorrosionAllowance(0.0);
    assertEquals(basis, JsonParser.parseString(design.toJson()).getAsJsonObject().get("wallThicknessBasis"));
    design.calcDesign();
    JsonObject updated = JsonParser.parseString(design.toJson()).getAsJsonObject()
        .getAsJsonObject("wallThicknessBasis");
    assertEquals(1.0, updated.get("pressureBar").getAsDouble(), 1e-9);
    assertTrue(updated.get("pressureThicknessM").getAsDouble() < design.getWallThickness());
    assertEquals(design.getWallThickness(), updated.get("minimumPracticalThicknessM").getAsDouble(), 1e-12);
  }

  /** Imported or manually changed walls must never inherit a calculation from a previous vessel. */
  @Test
  void jsonDoesNotAttributeSpecifiedWallsToSizing() {
    SeparatorMechanicalDesign design = createSeparator(2.8, false, false).getMechanicalDesign();
    design.calcDesign();
    design.setWallThickness(0.2);
    assertTrue(JsonParser.parseString(design.toJson()).getAsJsonObject().get("wallThicknessBasis").isJsonNull());
    design.calcDesign();
    design.setFromExistingDesign(design.getInnerDiameter(), design.getTantanLength(), design.getWallThickness());
    assertTrue(JsonParser.parseString(design.toJson()).getAsJsonObject().get("wallThicknessBasis").isJsonNull());
  }

  private void assertCoherentDesign(Separator separator) {
    SeparatorMechanicalDesign design = separator.getMechanicalDesign();
    JsonObject basis = JsonParser.parseString(design.toJson()).getAsJsonObject().getAsJsonObject("wallThicknessBasis");
    assertEquals(design.getInnerDiameter(), basis.get("innerDiameterM").getAsDouble(), 1e-12);
    assertEquals(design.getWallThickness(),
        Math.max(basis.get("pressureThicknessM").getAsDouble(), basis.get("minimumPracticalThicknessM").getAsDouble()),
        1e-12);
    double stress = ((MaterialPlateDesignStandard) design.getDesignStandard().get("material plate design codes"))
        .getDivisionClass();
    double efficiency = ((JointEfficiencyPlateStandard) design.getDesignStandard()
        .get("plate Joint Efficiency design codes")).getJEFactor();
    // ASME cylindrical-shell pressure term in metres; corrosion allowance is stored in mm.
    double pressureMPa = design.getMaxOperationPressure() / 10.0;
    double expectedThickness = Math.max(
        pressureMPa * design.getInnerDiameter() / (2.0 * stress * efficiency - 1.2 * pressureMPa)
            + design.getCorrosionAllowance() / 1000.0,
        SeparatorMechanicalDesign.minimumPracticalWallThickness(design.getInnerDiameter()));
    assertEquals(expectedThickness, design.getWallThickness(), 1e-12);
    assertEquals(design.getInnerDiameter() + 2.0 * expectedThickness, design.getOuterDiameter(), 1e-12);
    double expectedShellWeight = 0.032 * expectedThickness * 1e3 * design.getInnerDiameter() * 1e3
        * design.getTantanLength();
    assertEquals(expectedShellWeight, design.getWeigthVesselShell(), expectedShellWeight * 1e-12);
    double internalsWeight = separator.getSeparatorSections().stream()
        .mapToDouble(section -> section.getMechanicalDesign().getTotalWeight()).sum();
    assertEquals(internalsWeight, design.getWeigthInternals(), 1e-9);
    double vesselWeight = expectedShellWeight + internalsWeight + design.getWeightNozzle();
    assertEquals(0.4 * vesselWeight, design.getWeightPiping(), vesselWeight * 1e-12);
    assertEquals(0.1 * vesselWeight, design.getWeightStructualSteel(), vesselWeight * 1e-12);
    assertEquals(0.08 * vesselWeight, design.getWeightElectroInstrument(), vesselWeight * 1e-12);
    assertEquals(1.58 * vesselWeight, design.getWeightTotal(), vesselWeight * 1e-12);
  }

  @ParameterizedTest
  @ValueSource(doubles = {0.4, 1.0, 4.0})
  void firstPassAndRepeatedDesignUseFinalDiameter(double initialDiameter) {
    Separator separator = createSeparator(initialDiameter, false, false);
    SeparatorMechanicalDesign design = separator.getMechanicalDesign();
    design.calcDesign();
    assertCoherentDesign(separator);
    // The loaded foam and retention requirements can now control geometry as well as gas flow.
    double requiredLiquidVolume = separator.getThermoSystem().getLiquidVolume() / 1.0e5 * design.getRetentionTime()
        * design.getFoamAllowanceFactor() * design.getVolumeSafetyFactor();
    double requiredLiquidDiameter = Math.cbrt(4.0 * requiredLiquidVolume / (5.0 * Math.PI * (1.0 - design.getFg())));
    assertEquals(requiredLiquidDiameter, design.getInnerDiameter(), 1e-8);
    // SA-516 grade 55: 13,800 psi = 95.147650602 MPa, not the former unloaded 425 MPa.
    double expectedThickness = Math.max(2.5 * requiredLiquidDiameter / (2.0 * 95.147650602 - 1.2 * 2.5),
        SeparatorMechanicalDesign.minimumPracticalWallThickness(requiredLiquidDiameter));
    assertEquals(expectedThickness, design.getWallThickness(), 1e-10);
    double thickness = design.getWallThickness();
    double weight = design.getWeightTotal();
    double length = design.getTantanLength();
    design.calcDesign();
    assertCoherentDesign(separator);
    assertEquals(thickness, design.getWallThickness(), 1e-12);
    assertEquals(weight, design.getWeightTotal(), 1e-8);
    design.setDesign();
    design.calcDesign();
    assertCoherentDesign(separator);
    assertEquals(thickness, design.getWallThickness(), 1e-12);
    assertEquals(weight, design.getWeightTotal(), 1e-8);
    assertEquals(length, design.getTantanLength(), 1e-12);
  }

  @Test
  void pressureAndCorrosionAllowanceAffectFirstPassWeights() {
    Separator separator = createSeparator(4.0, false, false);
    SeparatorMechanicalDesign design = separator.getMechanicalDesign();
    design.calcDesign();
    double initialThickness = design.getWallThickness();
    double initialWeight = design.getWeightTotal();
    design.setMaxOperationPressure(50.0);
    design.calcDesign();
    assertCoherentDesign(separator);
    assertTrue(design.getWallThickness() > initialThickness);
    assertTrue(design.getWeightTotal() > initialWeight);
    double pressureThickness = design.getWallThickness();
    double pressureWeight = design.getWeightTotal();
    design.setCorrosionAllowance(3.0);
    design.calcDesign();
    assertCoherentDesign(separator);
    assertEquals(0.003, design.getWallThickness() - pressureThickness, 1e-12);
    assertTrue(design.getWeightTotal() > pressureWeight);
  }

  @Test
  void liquidSizingOverrideUsesFinalDiameter() {
    Separator separator = createSeparator(4.0, false, true);
    SeparatorMechanicalDesign design = separator.getMechanicalDesign();
    design.calcDesign();
    // Liquid hold-up must survive the gas/bubble sizing branches and the L/D envelope.
    double requiredVolume = separator.getThermoSystem().getLiquidVolume() / 1.0e5 * design.getRetentionTime()
        * design.getFoamAllowanceFactor() * design.getVolumeSafetyFactor();
    double availableVolume = Math.PI * Math.pow(design.getInnerDiameter(), 2.0) / 4.0 * design.getTantanLength()
        * (1.0 - design.getFg());
    assertTrue(availableVolume >= requiredVolume * (1.0 - 1e-12));
    assertTrue(design.getTantanLength() <= 5.0 * design.getInnerDiameter() + 1e-12);
    assertCoherentDesign(separator);
  }

  @ParameterizedTest
  @ValueSource(doubles = {0.4, 4.0})
  void autoSizeRefreshesWallAndWeights(double initialDiameter) {
    Separator separator = createSeparator(initialDiameter, false, false);
    separator.autoSize(1.2);
    assertCoherentDesign(separator);
    double thickness = separator.getMechanicalDesign().getWallThickness();
    double weight = separator.getMechanicalDesign().getWeightTotal();
    separator.autoSize(1.2);
    assertCoherentDesign(separator);
    assertEquals(thickness, separator.getMechanicalDesign().getWallThickness(), 1e-12);
    assertEquals(weight, separator.getMechanicalDesign().getWeightTotal(), 1e-8);
  }

  @Test
  void scrubberRefreshesWallAfterItsOwnDiameterSizing() {
    Separator separator = createSeparator(4.0, true, false);
    separator.getMechanicalDesign().calcDesign();
    assertCoherentDesign(separator);
  }

  @ParameterizedTest
  @ValueSource(strings = {"ASME - Pressure Vessel Code", "BS 5500 - Pressure Vessel", "European Code", "legacy"})
  void explicitDiameterPreservesPressureCodeAndAllowance(String standardName) {
    Separator separator = createSeparator(1.0, false, false);
    SeparatorMechanicalDesign design = separator.getMechanicalDesign();
    design.setCorrosionAllowance(3.0);
    PressureVesselDesignStandard standard = new PressureVesselDesignStandard(standardName, design);
    double originalThickness = standard.calcWallThickness();
    assertEquals(originalThickness, standard.calcWallThickness(1.0), 1e-12);
    assertEquals(2.0 * (originalThickness - 0.003) + 0.003, standard.calcWallThickness(2.0), 1e-12);
    assertEquals(1.0, separator.getInternalDiameter(), 1e-12, "Trial diameter must not mutate process geometry");
  }

  @Test
  void unsupportedCodeFailsBeforeCastingProcessEquipment() {
    PressureVesselDesignStandard standard = new PressureVesselDesignStandard("ASME-VIII-Div2",
        new Pump("pump").getMechanicalDesign());
    assertThrows(UnsupportedOperationException.class, () -> standard.calcWallThickness());
    assertThrows(UnsupportedOperationException.class, () -> standard.calcWallThickness(2.0));
  }
}

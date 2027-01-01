package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.lang.reflect.Method;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Smoke tests for the chemistry MCP runner.
 *
 * @author ESOL
 * @version 1.0
 */
class ChemistryRunnerTest {

  /** Carries full-Pitzer sulfate coverage into the MCP root applicability warning and data. */
  @Test
  void fullPitzerSulfateReportsCatalogGapsInEnvelope() {
    String json = "{\"analysis\":\"multiMineralScale\",\"sulfateBrineModel\":\"PITZER\","
        + "\"temperature_C\":80,\"pressure_bara\":100,\"solventKgPerL\":1.0,\"chlorideMolPerL\":1.40834,"
        + "\"na_mgL\":32429.369562,\"ba_mgL\":247.1886,\"so4_mgL\":281.4558}";
    JsonObject result = JsonParser.parseString(ChemistryRunner.run(json)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString(), result.toString());
    assertTrue(result.getAsJsonArray("warnings").get(0).getAsString().contains("B0:[Ba++, SO4--]"), result.toString());
    JsonObject data = result.getAsJsonObject("data");
    assertEquals(6, data.getAsJsonObject("conditions").getAsJsonArray("pitzerOmittedSourceRows").size());
    assertEquals("PITZER_PARAMETER_GAPS_UNQUALIFIED",
        data.getAsJsonObject("minerals").getAsJsonObject("BaSO4").get("pitzerParameterEvidence").getAsString());
  }

  /**
   * Keeps the serialized charge residual on its declared water-mass basis even in concentrated brine.
   *
   * @throws Exception if the internal reporting method cannot be invoked
   */
  @Test
  void aqueousChargeResidualUsesActualWaterMass() throws Exception {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(298.15, 1.01325);
    fluid.addComponent("water", 55.508);
    fluid.addComponent("Na+", 3.0);
    fluid.addComponent("Cl-", 2.5);
    fluid.setMixingRule(10);
    fluid.init(0);
    PhaseInterface aqueous = fluid.getPhase(1);
    aqueous.setType(PhaseType.AQUEOUS);
    double waterMoles = 0.5 / aqueous.getComponent("water").getMolarMass();
    aqueous.getComponent("water").addMoles(waterMoles - aqueous.getComponent("water").getNumberOfMolesInPhase());
    aqueous.getComponent("Na+").addMoles(3.0 - aqueous.getComponent("Na+").getNumberOfMolesInPhase());
    aqueous.getComponent("Cl-").addMoles(2.5 - aqueous.getComponent("Cl-").getNumberOfMolesInPhase());
    double totalMoles = waterMoles + 5.5;
    for (int index = 0; index < aqueous.getNumberOfComponents(); index++) {
      ComponentInterface species = aqueous.getComponent(index);
      species.setx(species.getNumberOfMolesInPhase() / totalMoles);
    }
    Method validate = ChemistryRunner.class.getDeclaredMethod("validateAqueousPhaseState", SystemInterface.class);
    validate.setAccessible(true);
    JsonObject state = (JsonObject) validate.invoke(null, fluid);
    assertEquals(1.0, state.get("chargeResidual_molPerKgWater").getAsDouble(), 1.0e-12);
    assertEquals(5.5, state.get("ionicStrength_molPerKgWater").getAsDouble(), 1.0e-12);
    assertTrue(state.get("normalizedNonNegative").getAsBoolean());
  }

  @Test
  void electrolyteScaleViaJson() {
    String json = "{\"analysis\":\"electrolyteScale\",\"temperature_C\":60,\"pH\":7.5,"
        + "\"pCO2_bar\":1.0,\"ca_mgL\":600,\"hco3_mgL\":300}";
    String out = ChemistryRunner.run(json);
    JsonObject obj = JsonParser.parseString(out).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString());
    assertTrue(obj.has("data"));
    assertTrue(obj.getAsJsonObject("data").has("ionicStrengthMolKg")
        || obj.getAsJsonObject("data").has("ionicStrength_molkg") || obj.getAsJsonObject("data").has("ionicStrength"));
  }

  @Test
  void mechanisticCorrosionViaJson() {
    String json = "{\"analysis\":\"mechanisticCorrosion\",\"temperature_C\":60,"
        + "\"pressure_bara\":80,\"co2_mol\":0.05,\"velocity_ms\":2.0," + "\"diameter_m\":0.15,\"dose_mgL\":50}";
    String out = ChemistryRunner.run(json);
    JsonObject obj = JsonParser.parseString(out).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString());
  }

  /** An ordinary CO2 case must agree with NORSOK M-506 Rev. 2, name that correlation and carry no warning. */
  @Test
  void mechanisticCorrosionAgreesWithNorsokRev2() {
    JsonObject obj = JsonParser.parseString(ChemistryRunner.run("{\"analysis\":\"mechanisticCorrosion\","
        + "\"temperature_C\":60,\"pressure_bara\":80,\"co2_mol\":0.02,\"pH\":5.0,"
        + "\"velocity_ms\":3,\"diameter_m\":0.25}")).getAsJsonObject();
    JsonObject data = obj.getAsJsonObject("data");
    assertEquals(8.08, data.get("mixedControlRateMmYr").getAsDouble(), 0.25);
    assertEquals("NORSOK M-506 Rev. 2 section 5.2", data.get("rateModel").getAsString());
    assertEquals(0, data.getAsJsonArray("warnings").size());
    assertFalse(obj.has("qualityGate"), "the standard envelope sets the gate when there is no warning");
  }

  /** A case outside the correlation range must show its warning at reply level and lower the quality gate. */
  @Test
  void mechanisticCorrosionOutsideRangeLowersQualityGate() {
    JsonObject obj = JsonParser
        .parseString(ChemistryRunner.run("{\"analysis\":\"mechanisticCorrosion\"," + "\"co2_mol\":0.3}"))
        .getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString());
    assertTrue(obj.getAsJsonArray("warnings").get(0).getAsString().contains("CO2 fugacity"));
    assertEquals("warning", obj.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(1, obj.getAsJsonObject("provenance").getAsJsonArray("applicabilityWarnings").size());
  }

  /** Input that is not physical must give a structured error instead of a rate. */
  @Test
  void mechanisticCorrosionRejectsZeroDiameter() {
    JsonObject obj = JsonParser
        .parseString(ChemistryRunner.run("{\"analysis\":\"mechanisticCorrosion\"," + "\"diameter_m\":0}"))
        .getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  @Test
  void langmuirInhibitorViaJson() {
    String json = "{\"analysis\":\"langmuirInhibitor\",\"temperature_C\":60,"
        + "\"dose_mgL\":50,\"targetEfficiency\":0.5}";
    String out = ChemistryRunner.run(json);
    JsonObject obj = JsonParser.parseString(out).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString());
    assertTrue(obj.getAsJsonObject("data").has("efficiency"));
  }

  @Test
  void packedBedScavengerViaJson() {
    String json = "{\"analysis\":\"packedBedScavenger\",\"diameter_m\":0.5,"
        + "\"height_m\":2.0,\"k_per_s\":8.0,\"cInlet_molm3\":1.0,"
        + "\"flow_m3s\":0.005,\"nCells\":20,\"nTimeSteps\":50,\"simTime_s\":864000}";
    String out = ChemistryRunner.run(json);
    JsonObject obj = JsonParser.parseString(out).getAsJsonObject();
    assertEquals("success", obj.get("status").getAsString());
  }

  /**
   * A lower stoichiometric ratio gives a smaller bed capacity, and the reply separates breakthrough from end of run.
   */
  @Test
  void packedBedScavengerReportsCapacityAndBreakthrough() {
    JsonObject reply = runPackedBed("\"stoichiometricRatio\":0.6,\"k_per_s\":0.2,\"simTime_s\":7776000");
    JsonObject data = reply.getAsJsonObject("data");

    assertEquals("success", reply.get("status").getAsString());
    assertEquals(795.0, data.get("bedCapacityH2sKg").getAsDouble(), 0.1);
    assertEquals(795.0, data.get("totalH2sRemovedKg").getAsDouble(), 0.1);
    assertEquals(3.99, data.get("breakthroughTimeS").getAsDouble() / 86400.0, 0.01);
    assertTrue(data.get("breakthroughReached").getAsBoolean());
    assertTrue(data.get("h2sRemovedAtBreakthroughKg").getAsDouble() < 795.0);
    assertFalse(reply.has("warnings"));
  }

  @Test
  void packedBedScavengerWarnsForTooShortBedAndRefusesImpossibleInput() {
    JsonObject tooShort = runPackedBed("\"k_per_s\":0.0002");
    assertEquals(1, tooShort.getAsJsonArray("warnings").size());
    assertEquals("warning", tooShort.getAsJsonObject("qualityGate").get("verdict").getAsString());

    assertEquals("error", runPackedBed("\"voidage\":40").get("status").getAsString());
    assertEquals("error", runPackedBed("\"k_per_s\":-1").get("status").getAsString());
  }

  /** Runs an invented 1.5 m x 4 m bed with extra input fields. */
  private static JsonObject runPackedBed(String extraFields) {
    return JsonParser
        .parseString(ChemistryRunner.run("{\"analysis\":\"packedBedScavenger\",\"diameter_m\":1.5,\"height_m\":4.0,"
            + "\"cInlet_molm3\":1.0,\"flow_m3s\":0.05," + extraFields + "}"))
        .getAsJsonObject();
  }

  @Test
  void rejectsUnknownAnalysis() {
    String out = ChemistryRunner.run("{\"analysis\":\"unknown\"}");
    JsonObject obj = JsonParser.parseString(out).getAsJsonObject();
    assertEquals("error", obj.get("status").getAsString());
  }

  @Test
  void electrolyteScaleEquilibriumPitzerUsesAuthoritativePrecipitationOperation() {
    String input = "{\"analysis\":\"electrolyteScaleEquilibrium\",\"model\":\"pitzer\","
        + "\"dataset\":\"phreeqc-ca-mg-cl-so4\",\"temperature_K\":298.15,"
        + "\"pressure_bara\":1.01325,\"mineral\":\"CaSO4_A\","
        + "\"components\":{\"water\":55.508,\"Na+\":1.0,\"Ca++\":0.2," + "\"Mg++\":0.0,\"Cl-\":1.0,\"SO4--\":0.2}}";

    JsonObject result = JsonParser.parseString(ChemistryRunner.run(input)).getAsJsonObject();
    JsonObject data = result.getAsJsonObject("data");

    assertEquals("success", result.get("status").getAsString());
    assertEquals("ThermodynamicOperations.precipitateScale", data.get("authoritativeJavaOperation").getAsString());
    assertTrue(data.get("precipitatedSolid").getAsBoolean());
    assertEquals(1.0, data.get("finalSaturationRatio").getAsDouble(), 1.0e-6);
    assertTrue(data.get("complementarityViolation_log10SR").getAsDouble() <= 1.0e-6);
    assertTrue(data.get("maximumIonBalanceResidual_mol").getAsDouble() <= 1.0e-10);
    assertTrue(data.getAsJsonObject("aqueousPhaseState").get("normalizedNonNegative").getAsBoolean());
    assertEquals(0.0, data.getAsJsonObject("aqueousPhaseState").get("chargeResidual_molPerKgWater").getAsDouble(),
        1.0e-10);
    assertTrue(data.get("engineeringGatesPass").getAsBoolean());
    assertFalse(data.get("mineralTargetQualified").getAsBoolean());
    assertFalse(data.get("publicationReady").getAsBoolean());
  }

  @Test
  @Tag("slow")
  void electrolyteScaleEquilibriumElectrolyteCpaUsesItsOwnAqueousModel() {
    String input = "{\"analysis\":\"electrolyteScaleEquilibrium\",\"model\":\"electrolyte-cpa\","
        + "\"temperature_K\":298.15,\"pressure_bara\":1.01325,\"mineral\":\"CaSO4_A\","
        + "\"components\":{\"water\":55.508,\"Na+\":1.0,\"Ca++\":0.2," + "\"Cl-\":1.0,\"SO4--\":0.2}}";

    JsonObject result = JsonParser.parseString(ChemistryRunner.run(input)).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString(), result.toString());
    JsonObject data = result.getAsJsonObject("data");

    assertEquals("electrolyte-cpa", data.get("model").getAsString());
    assertTrue(data.get("precipitatedSolid").getAsBoolean());
    assertEquals(1.0, data.get("finalSaturationRatio").getAsDouble(), 1.0e-6);
    assertTrue(data.get("maximumIonBalanceResidual_mol").getAsDouble() <= 1.0e-10);
    assertTrue(data.get("engineeringGatesPass").getAsBoolean());
    assertTrue(data.get("pitzerQualificationLevel").isJsonNull());
    assertFalse(data.get("publicationReady").getAsBoolean());
  }

  @Test
  void electrolyteScaleEquilibriumIsDeterministicAndChangedStateIsFresh() {
    String template = "{\"analysis\":\"electrolyteScaleEquilibrium\",\"model\":\"pitzer\","
        + "\"dataset\":\"phreeqc-ca-mg-cl-so4\",\"temperature_K\":298.15,"
        + "\"pressure_bara\":1.01325,\"mineral\":\"CaSO4_A\","
        + "\"components\":{\"water\":55.508,\"Na+\":1.0,\"Ca++\":%s," + "\"Mg++\":0.0,\"Cl-\":1.0,\"SO4--\":%s}}";
    String supersaturated = String.format(template, "0.2", "0.2");
    String undersaturated = String.format(template, "0.0001", "0.0001");

    JsonObject first = JsonParser.parseString(ChemistryRunner.run(supersaturated)).getAsJsonObject()
        .getAsJsonObject("data");
    JsonObject repeated = JsonParser.parseString(ChemistryRunner.run(supersaturated)).getAsJsonObject()
        .getAsJsonObject("data");
    JsonObject changed = JsonParser.parseString(ChemistryRunner.run(undersaturated)).getAsJsonObject()
        .getAsJsonObject("data");

    assertEquals(first, repeated);
    assertTrue(first.get("precipitatedSolid").getAsBoolean());
    assertFalse(changed.get("precipitatedSolid").getAsBoolean());
    assertTrue(changed.get("finalSaturationRatio").getAsDouble() < 1.0);
    assertEquals(0.0, changed.get("complementarityViolation_log10SR").getAsDouble(), 0.0);
  }

  @Test
  void electrolyteScaleEquilibriumRejectsNonElectroneutralInputBeforeCalculation() {
    String input = "{\"analysis\":\"electrolyteScaleEquilibrium\",\"model\":\"pitzer\","
        + "\"temperature_K\":298.15,\"pressure_bara\":1.01325,\"mineral\":\"CaSO4_A\","
        + "\"components\":{\"water\":55.508,\"Na+\":1.0,\"Cl-\":0.8}}";

    JsonObject result = JsonParser.parseString(ChemistryRunner.run(input)).getAsJsonObject();

    assertEquals("error", result.get("status").getAsString());
    assertTrue(result.getAsJsonArray("errors").get(0).getAsJsonObject().get("message").getAsString()
        .contains("not electroneutral"));
  }

  @Test
  void electrolyteMultiScaleEquilibriumPitzerExposesCompetingMineralLedger() {
    String input = "{\"analysis\":\"electrolyteMultiScaleEquilibrium\",\"model\":\"pitzer\","
        + "\"dataset\":\"phreeqc-catalog\",\"temperature_K\":298.15,\"pressure_bara\":1.01325,"
        + "\"minerals\":[\"CaSO4_A\",\"CaSO4_G\"],"
        + "\"components\":{\"water\":55.508,\"Na+\":1.0,\"Ca++\":0.2,\"Mg++\":0.15," + "\"Cl-\":1.3,\"SO4--\":0.2}}";

    JsonObject result = JsonParser.parseString(ChemistryRunner.run(input)).getAsJsonObject();
    JsonObject data = result.getAsJsonObject("data");
    JsonObject minerals = data.getAsJsonObject("mineralResults");
    JsonObject boundary = data.getAsJsonObject("calciumSulfatePhaseBoundaryQualification");

    assertEquals("success", result.get("status").getAsString());
    assertEquals("ThermodynamicOperations.precipitateScales", data.get("authoritativeJavaOperation").getAsString());
    assertEquals(2, data.get("requestedMineralCount").getAsInt());
    assertEquals(1, data.get("presentSolidCount").getAsInt());
    assertFalse(minerals.getAsJsonObject("CaSO4_A").get("precipitatedSolid").getAsBoolean());
    assertTrue(minerals.getAsJsonObject("CaSO4_A").get("finalSaturationRatio").getAsDouble() < 1.0);
    assertTrue(minerals.getAsJsonObject("CaSO4_G").get("precipitatedSolid").getAsBoolean());
    assertEquals(1.0, minerals.getAsJsonObject("CaSO4_G").get("finalSaturationRatio").getAsDouble(), 1.0e-6);
    assertTrue(data.get("maximumComplementarityViolation_log10SR").getAsDouble() <= 1.0e-6);
    assertTrue(data.get("maximumComponentBalanceResidual_mol").getAsDouble() <= 1.0e-10);
    assertTrue(data.get("maximumNormalizedBalanceResidual").getAsDouble() <= 1.0);
    assertTrue(data.getAsJsonObject("aqueousPhaseState").get("normalizedNonNegative").getAsBoolean());
    assertEquals(0.0, data.getAsJsonObject("aqueousPhaseState").get("chargeResidual_molPerKgWater").getAsDouble(),
        1.0e-10);
    assertTrue(data.get("engineeringGatesPass").getAsBoolean());
    assertFalse(data.get("publicationReady").getAsBoolean());
    assertEquals("ThermodynamicOperations.qualifyCalciumSulfatePhaseBoundary",
        boundary.get("authoritativeJavaOperation").getAsString());
    assertEquals("CC BY 4.0", boundary.get("evidenceLicense").getAsString());
    assertEquals(1.0, boundary.get("referencePressure_bara").getAsDouble(), 0.0);
    assertTrue(boundary.get("referencePressureEnvelopePass").getAsBoolean());
    assertEquals(60.445190, boundary.getAsJsonObject("pureWater").get("predictedTransition_C").getAsDouble(), 1.0e-6);
    assertEquals(0.7736299, boundary.getAsJsonObject("sodiumChloride25C").get("requiredWaterActivity").getAsDouble(),
        1.0e-7);
    assertEquals(0.8437837, boundary.getAsJsonObject("sodiumChloride40C").get("requiredWaterActivity").getAsDouble(),
        1.0e-7);
    assertEquals("REJECTED", boundary.get("decision").getAsString());
    assertFalse(boundary.get("publicationReady").getAsBoolean());
  }

  @Test
  void electrolyteMultiScaleEquilibriumIsOrderIndependentAndDeterministic() {
    String prefix = "{\"analysis\":\"electrolyteMultiScaleEquilibrium\",\"model\":\"pitzer\","
        + "\"dataset\":\"phreeqc-catalog\",\"temperature_K\":298.15,\"pressure_bara\":1.01325,";
    String suffix = ",\"components\":{\"water\":55.508,\"Na+\":1.0,\"Ca++\":0.2,"
        + "\"Mg++\":0.15,\"Cl-\":1.3,\"SO4--\":0.2}}";
    String forward = prefix + "\"minerals\":[\"CaSO4_A\",\"CaSO4_G\"]" + suffix;
    String reverse = prefix + "\"minerals\":[\"CaSO4_G\",\"CaSO4_A\"]" + suffix;

    JsonObject first = JsonParser.parseString(ChemistryRunner.run(forward)).getAsJsonObject().getAsJsonObject("data");
    JsonObject repeated = JsonParser.parseString(ChemistryRunner.run(forward)).getAsJsonObject()
        .getAsJsonObject("data");
    JsonObject reordered = JsonParser.parseString(ChemistryRunner.run(reverse)).getAsJsonObject()
        .getAsJsonObject("data");

    assertEquals(first, repeated);
    assertEquals(first, reordered);
  }

  @Test
  void electrolyteMultiScaleEquilibriumUsesElectrolyteCpaAndRejectsDuplicateMinerals() {
    String valid = "{\"analysis\":\"electrolyteMultiScaleEquilibrium\","
        + "\"model\":\"electrolyte-cpa\",\"temperature_K\":298.15,\"pressure_bara\":1.01325,"
        + "\"minerals\":[\"CaSO4_A\",\"CaSO4_G\"]," + "\"components\":{\"water\":55.508,\"Na+\":1.0,\"Ca++\":0.2,"
        + "\"Cl-\":1.0,\"SO4--\":0.2}}";
    JsonObject data = JsonParser.parseString(ChemistryRunner.run(valid)).getAsJsonObject().getAsJsonObject("data");

    assertEquals("electrolyte-cpa", data.get("model").getAsString());
    assertTrue(data.get("engineeringGatesPass").getAsBoolean());
    assertTrue(data.get("maximumNormalizedBalanceResidual").getAsDouble() <= 1.0);
    assertTrue(data.get("solidLedgerBasis").getAsString().contains("crystallization water is included"));
    assertTrue(data.get("pitzerQualificationLevel").isJsonNull());

    String duplicate = valid.replace("[\"CaSO4_A\",\"CaSO4_G\"]", "[\"CaSO4_A\",\"CaSO4_A\"]");
    JsonObject rejected = JsonParser.parseString(ChemistryRunner.run(duplicate)).getAsJsonObject();
    assertEquals("error", rejected.get("status").getAsString());
    assertTrue(rejected.getAsJsonArray("errors").get(0).getAsJsonObject().get("message").getAsString()
        .contains("Duplicate COMPSALT mineral"));
  }

  @Test
  void qualifiedPitzerTopologyIsAcceptedForItsObservableAndEnvelope() {
    String input = "{\"analysis\":\"pitzerQualification\",\"temperature_K\":298.15,"
        + "\"pressure_bara\":1.01325,\"dataset\":\"phreeqc-na-k-cl\","
        + "\"validationTarget\":\"AQUEOUS_ACTIVITY_COEFFICIENTS\","
        + "\"components\":{\"water\":55.508,\"Na+\":0.5,\"K+\":0.5,\"Cl-\":1.0}}";

    JsonObject result = JsonParser.parseString(ChemistryRunner.run(input)).getAsJsonObject();
    JsonObject data = result.getAsJsonObject("data");

    assertEquals("success", result.get("status").getAsString());
    assertEquals("VALIDATED_WITHIN_DECLARED_ENVELOPE", data.get("qualificationLevel").getAsString());
    assertTrue(data.get("completeTopology").getAsBoolean());
    assertTrue(data.get("targetQualified").getAsBoolean());
    assertTrue(data.getAsJsonObject("stateRange").get("withinRange").getAsBoolean());
    assertTrue(data.getAsJsonObject("aqueousPhaseState").get("normalizedNonNegative").getAsBoolean());
    assertEquals(1.0, data.getAsJsonObject("aqueousPhaseState").get("moleFractionSum").getAsDouble(), 1.0e-12);
    assertTrue(data.get("publicationReady").getAsBoolean());
    assertEquals("ACCEPTED", data.get("decision").getAsString());
    assertEquals(0.0, data.getAsJsonObject("inputValidation").get("chargeResidual_mol").getAsDouble(), 1.0e-15);
  }

  @Test
  void PitzerQualificationRejectsUnqualifiedVleWithoutHidingActivityEvidence() {
    String input = "{\"analysis\":\"pitzerQualification\",\"temperature_K\":319.63,"
        + "\"pressure_bara\":80.9,\"dataset\":\"phreeqc-co2-na2so4\"," + "\"validationTarget\":\"GAS_AQUEOUS_VLE\","
        + "\"components\":{\"water\":55.508,\"CO2\":0.6,\"Na+\":2.0,\"SO4--\":1.0}}";

    JsonObject data = JsonParser.parseString(ChemistryRunner.run(input)).getAsJsonObject().getAsJsonObject("data");

    assertTrue(data.get("completeTopology").getAsBoolean());
    assertFalse(data.get("targetQualified").getAsBoolean());
    assertFalse(data.get("publicationReady").getAsBoolean());
    assertTrue(data.get("qualificationDiagnostic").getAsString().contains("32.6-43.8%"));
    assertTrue(data.get("diagnostic").getAsString().contains("GAS_AQUEOUS_VLE"));
  }

  @Test
  void PitzerQualificationRejectsOutsideEvidenceEnvelopeAndChangedStateIsFresh() {
    String template = "{\"analysis\":\"pitzerQualification\",\"temperature_K\":%s,"
        + "\"pressure_bara\":1.01325,\"dataset\":\"phreeqc-na-k-cl\","
        + "\"validationTarget\":\"WATER_ACTIVITY_AND_OSMOTIC_COEFFICIENT\","
        + "\"components\":{\"water\":55.508,\"Na+\":0.5,\"K+\":0.5,\"Cl-\":1.0}}";

    JsonObject inside = JsonParser.parseString(ChemistryRunner.run(String.format(template, "298.15"))).getAsJsonObject()
        .getAsJsonObject("data");
    JsonObject outside = JsonParser.parseString(ChemistryRunner.run(String.format(template, "450.0"))).getAsJsonObject()
        .getAsJsonObject("data");

    assertTrue(inside.get("publicationReady").getAsBoolean());
    assertFalse(outside.get("publicationReady").getAsBoolean());
    assertFalse(outside.getAsJsonObject("stateRange").get("withinRange").getAsBoolean());
    assertTrue(outside.get("diagnostic").getAsString().contains("outside"));
  }

  @Test
  void PitzerQualificationRejectsNonElectroneutralInputBeforeDatasetSelection() {
    String input = "{\"analysis\":\"pitzerQualification\",\"temperature_K\":298.15,"
        + "\"pressure_bara\":1.01325,\"dataset\":\"phreeqc-na-k-cl\","
        + "\"validationTarget\":\"AQUEOUS_ACTIVITY_COEFFICIENTS\","
        + "\"components\":{\"water\":55.508,\"Na+\":1.0,\"Cl-\":0.8}}";

    JsonObject data = JsonParser.parseString(ChemistryRunner.run(input)).getAsJsonObject().getAsJsonObject("data");

    assertFalse(data.getAsJsonObject("inputValidation").get("valid").getAsBoolean());
    assertEquals(0.2, data.getAsJsonObject("inputValidation").get("chargeResidual_mol").getAsDouble(), 1.0e-15);
    assertFalse(data.get("publicationReady").getAsBoolean());
    assertEquals("REJECTED", data.get("decision").getAsString());
    assertFalse(data.has("datasetId"), "Dataset selection must not run for a rejected ionic feed");
  }

  @Test
  void PitzerQualificationExposesUnsupportedH2sNeutralSelfTopology() {
    String input = "{\"analysis\":\"pitzerQualification\",\"temperature_K\":298.15,"
        + "\"pressure_bara\":1.01325,\"dataset\":\"auto\"," + "\"validationTarget\":\"REACTIVE_SPECIATION\","
        + "\"components\":{\"water\":55.508,\"H2S\":0.01}}";

    JsonObject result = JsonParser.parseString(ChemistryRunner.run(input)).getAsJsonObject();
    JsonObject data = result.getAsJsonObject("data");

    assertEquals("success", result.get("status").getAsString());
    assertFalse(data.get("completeTopology").getAsBoolean());
    assertFalse(data.get("publicationReady").getAsBoolean());
    assertTrue(
        data.getAsJsonObject("neutralCoverage").getAsJsonArray("missingLambdaPairs").toString().contains("H2S|H2S"));
  }

  @Test
  void PitzerQualificationDataIsDeterministicAcrossRepeatedCalls() {
    String input = "{\"analysis\":\"pitzerQualification\",\"temperature_K\":298.15,"
        + "\"pressure_bara\":1.01325,\"dataset\":\"phreeqc-na-k-cl\","
        + "\"validationTarget\":\"AQUEOUS_ACTIVITY_COEFFICIENTS\","
        + "\"components\":{\"Cl-\":1.0,\"water\":55.508,\"K+\":0.5,\"Na+\":0.5}}";

    JsonObject first = JsonParser.parseString(ChemistryRunner.run(input)).getAsJsonObject().getAsJsonObject("data");
    JsonObject second = JsonParser.parseString(ChemistryRunner.run(input)).getAsJsonObject().getAsJsonObject("data");

    assertEquals(first, second);
  }

  private static JsonObject scale(String extra, String mineral, double temperature, String components) {
    return JsonParser.parseString(ChemistryRunner.run("{\"analysis\":\"electrolyteScaleEquilibrium\"," + extra
        + "\"temperature_K\":" + temperature + ",\"pressure_bara\":1.01325,\"mineral\":\"" + mineral
        + "\",\"components\":{\"water\":55.508," + components + "}}")).getAsJsonObject();
  }

  /**
   * NeqSim-Colab issue 805: calcite in four waters. The range is from PHREEQC with phreeqc.dat and pitzer.dat.
   */
  @Tag("slow")
  @Test
  void calciteFollowsPhreeqc() {
    Object[][] waters = {{298.15, 0.05, 0.002, 0.002, 2.0, 3.0, 0.05, 0.07},
        {298.15, 1.0, 0.01, 0.01, 6.7, 11.8, 1.0, 1.2}, {333.15, 1.0, 0.01, 0.01, 6.5, 24.0, 1.5, 1.8},
        {363.15, 2.0, 0.05, 0.02, 48.0, 306.0, 7.3, 7.6}};
    for (Object[] water : waters) {
      double sodium = (Double) water[1];
      double calcium = (Double) water[2];
      double bicarbonate = (Double) water[3];
      String components = "\"Na+\":" + sodium + ",\"Ca++\":" + calcium + ",\"HCO3-\":" + bicarbonate + ",\"Cl-\":"
          + (sodium + 2.0 * calcium - bicarbonate);
      JsonObject data = scale("", "CaCO3", (Double) water[0], components).getAsJsonObject("data");
      double ratio = data.get("initialSaturationRatio").getAsDouble();
      double millimoles = 1000.0 * data.get("precipitatedMoles_mol").getAsDouble();
      assertTrue(ratio > (Double) water[4] && ratio < (Double) water[5], "ratio " + ratio + " for " + components);
      assertTrue(millimoles > (Double) water[6] && millimoles < (Double) water[7], millimoles + " for " + components);
      assertEquals(1.0, data.get("finalSaturationRatio").getAsDouble(), 1.0e-5);
      assertTrue(data.get("finalPH").getAsDouble() < data.get("initialPH").getAsDouble());
      assertEquals(0.0, data.getAsJsonObject("aqueousPhaseState").get("chargeResidual_molPerKgWater").getAsDouble(),
          1.0e-9);
    }
    JsonObject cpa = scale("\"model\":\"electrolyte-cpa\",", "CaCO3", 298.15,
        "\"Na+\":1.0,\"Ca++\":0.01,\"HCO3-\":0.01,\"Cl-\":1.01").getAsJsonObject("data");
    assertEquals(12.9, cpa.get("initialSaturationRatio").getAsDouble(), 1.0);
  }

  /**
   * The default settings work for a water without magnesium, and for barite. Both Pitzer sets give the same anhydrite.
   */
  @Test
  void defaultSettingsNeedNoExtraIons() {
    String water = "\"Na+\":1.0,\"Ca++\":0.1,\"Cl-\":1.0,\"SO4--\":0.1";
    JsonObject first = scale("", "CaSO4_A", 353.15, water);
    assertEquals("success", first.get("status").getAsString(), first.toString());
    double grams = first.getAsJsonObject("data").get("precipitatedMass_g").getAsDouble();
    assertTrue(grams > 0.0);
    assertEquals(grams, scale("\"dataset\":\"phreeqc-ca-mg-cl-so4\",", "CaSO4_A", 353.15, water).getAsJsonObject("data")
        .get("precipitatedMass_g").getAsDouble(), 0.01 * grams);
    JsonObject barite = scale("", "BaSO4", 298.15, "\"Na+\":1.0,\"Ba++\":0.001,\"Cl-\":1.0,\"SO4--\":0.001");
    assertEquals("success", barite.get("status").getAsString(), barite.toString());
    assertEquals(0.23, barite.getAsJsonObject("data").get("precipitatedMass_g").getAsDouble(), 0.02);
  }

  /** Electrolyte CPA shows halite that does not form, so the answer is not passed. Pitzer gives no halite. */
  @Test
  void saltyWaterWithCpaGivesAWarning() {
    String brine = "\"Na+\":6.1,\"Cl-\":6.1";
    JsonObject cpa = scale("\"model\":\"electrolyte-cpa\",", "NaCl", 363.15, brine);
    assertEquals("warning", cpa.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(cpa.getAsJsonArray("warnings").toString().contains("Use model pitzer"));
    assertFalse(scale("", "NaCl", 363.15, brine).getAsJsonObject("data").get("precipitatedSolid").getAsBoolean());
  }

  /** Every advertised selector must agree with preflight and execution for its analysis. */
  @Test
  void schemaOnlyOffersNamesThatWork() {
    JsonObject properties = JsonParser.parseString(neqsim.mcp.catalog.SchemaCatalog.chemistryInputSchema())
        .getAsJsonObject().getAsJsonObject("properties");
    String ions = "\"Na+\":1.0,\"Ca++\":0.1,\"Cl-\":1.0,\"SO4--\":0.1";
    for (com.google.gson.JsonElement model : properties.getAsJsonObject("model").getAsJsonArray("enum")) {
      JsonObject result = scale("\"model\":\"" + model.getAsString() + "\",", "CaSO4_A", 353.15, ions);
      assertEquals("success", result.get("status").getAsString(), model + ": " + result);
    }
    for (com.google.gson.JsonElement dataset : properties.getAsJsonObject("dataset").getAsJsonArray("enum")) {
      String name = dataset.getAsString();
      String scaleInput = "{\"analysis\":\"electrolyteScaleEquilibrium\",\"temperature_K\":353.15,"
          + "\"pressure_bara\":150,\"mineral\":\"CaSO4_A\",\"dataset\":\"" + name
          + "\",\"components\":{\"water\":55.508," + ions + "}}";
      String qualificationIons = "phreeqc-co2-na2so4".equals(name) ? "\"CO2\":0.6,\"Na+\":2.0,\"SO4--\":1.0"
          : "\"Na+\":0.5,\"K+\":0.5,\"Cl-\":1.0";
      String qualificationInput = "{\"analysis\":\"pitzerQualification\",\"temperature_K\":298.15,"
          + "\"pressure_bara\":1.01325,\"dataset\":\"" + name + "\",\"components\":{\"water\":55.508,"
          + qualificationIons + "}}";
      boolean accepted = false;
      for (String input : new String[] {scaleInput, qualificationInput}) {
        boolean valid = neqsim.mcp.catalog.SchemaChecker.checkToolInput("run_chemistry", JsonParser.parseString(input))
            .isEmpty();
        JsonObject result = JsonParser.parseString(ChemistryRunner.run(input)).getAsJsonObject();
        assertEquals(valid ? "success" : "error", result.get("status").getAsString(), name + ": " + result);
        accepted |= valid;
      }
      assertTrue(accepted, "Advertised selector not accepted by either analysis: " + name);
    }
  }

  /** NeqSim-Colab issue 946: a hot formation water with the common ions, 1 kg of water. The charge is 0.0192 mol. */
  private static final String FORMATION_WATER = "\"Na+\":1.0657,\"K+\":0.0123,\"Ca++\":0.0524,\"Mg++\":0.0156,"
      + "\"Ba++\":0.00045,\"Sr++\":0.00354,\"Cl-\":1.1705,\"SO4--\":0.00099,\"HCO3-\":0.03032";

  /**
   * Asks for several minerals at 80 °C and 150 bara.
   *
   * @param extra more JSON fields, each with a comma after
   * @param minerals names in quotation marks
   * @param ions amounts in mol per 55.508 mol water
   * @return reply of the tool
   */
  private static JsonObject scales(String extra, String minerals, String ions) {
    return JsonParser.parseString(ChemistryRunner.run("{\"analysis\":\"electrolyteMultiScaleEquilibrium\"," + extra
        + "\"temperature_K\":353.15,\"pressure_bara\":150.0,\"minerals\":[" + minerals
        + "],\"components\":{\"water\":55.508," + ions + "}}")).getAsJsonObject();
  }

  /**
   * Asks for minerals that must be refused.
   *
   * @param extra more JSON fields, each with a comma after
   * @param minerals names in quotation marks
   * @param ions amounts in mol per 55.508 mol water
   * @return message of the error
   */
  private static String refusal(String extra, String minerals, String ions) {
    JsonObject result = scales(extra, minerals, ions);
    assertEquals("error", result.get("status").getAsString(), result.toString());
    return result.getAsJsonArray("errors").get(0).getAsJsonObject().get("message").getAsString();
  }

  /** The sulfate minerals run with the whole water. IPhreeqc 3.7.3 gives 8.06 and 0.230, and 0.362 mmol barite. */
  @Test
  void wholeProducedWaterGivesBariteAndCelestite() {
    JsonObject result = scales("\"chargeBalanceIon\":\"Cl-\",", "\"BaSO4\",\"SrSO4\"", FORMATION_WATER);
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertFalse(result.has("warnings"), "a small charge correction is not a warning");
    JsonObject data = result.getAsJsonObject("data");
    JsonObject barite = data.getAsJsonObject("mineralResults").getAsJsonObject("BaSO4");
    assertEquals(8.06, barite.get("initialSaturationRatio").getAsDouble(), 0.4);
    assertEquals(3.62e-4, barite.get("precipitatedMoles_mol").getAsDouble(), 0.1e-4);
    assertEquals(0.230,
        data.getAsJsonObject("mineralResults").getAsJsonObject("SrSO4").get("initialSaturationRatio").getAsDouble(),
        0.05);
    JsonObject balance = data.getAsJsonObject("waterChanges").getAsJsonObject("chargeBalance");
    assertEquals("Cl-", balance.get("ion").getAsString());
    assertEquals(1.18968, balance.get("used_mol").getAsDouble(), 1.0e-12);
    assertTrue(data.get("qualificationLimitations").toString().contains("HCO3- has a fixed amount"));
  }

  /** Calcite with Ba++ and Sr++ left out is the same as for a water without them, and the reply says what was done. */
  @Test
  void calciteRunsWhenBariumAndStrontiumAreLeftOut() {
    JsonObject result = scales("\"ignoreIons\":[\"Ba++\",\"Sr++\"],", "\"CaCO3\"", FORMATION_WATER);
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertEquals(2, result.getAsJsonArray("warnings").size());
    assertTrue(result.get("warnings").toString().contains("Ba++ is left out as asked"));
    JsonObject data = result.getAsJsonObject("data");
    assertEquals(0.00354, data.getAsJsonObject("waterChanges").getAsJsonObject("ignored_mol").get("Sr++").getAsDouble(),
        0.0);
    double left = data.getAsJsonObject("mineralResults").getAsJsonObject("CaCO3").get("precipitatedMoles_mol")
        .getAsDouble();
    JsonObject without = scales("\"chargeBalanceIon\":\"Cl-\",", "\"CaCO3\"",
        FORMATION_WATER.replace("0.00045", "0.0").replace("0.00354", "0.0")).getAsJsonObject("data");
    assertEquals(
        without.getAsJsonObject("mineralResults").getAsJsonObject("CaCO3").get("precipitatedMoles_mol").getAsDouble(),
        left, 1.0e-9);
    assertTrue(left > 0.01);
  }

  /** A refusal names the ions and minerals that stop the calculation, and what to do. No catalog rows. */
  @Test
  void refusalNamesTheIonsAndTheWayOut() {
    for (String model : new String[] {"pitzer", "electrolyte-cpa"}) {
      String message = refusal("\"model\":\"" + model + "\",\"chargeBalanceIon\":\"Cl-\",", "\"BaSO4\",\"CaCO3\"",
          FORMATION_WATER);
      assertTrue(message.contains("does not cover Ba++, Sr++, BaSO4"), message);
      assertTrue(message.contains("'ignoreIons': [\"Ba++\", \"Sr++\"]"), message);
      assertTrue(message.contains("multiMineralScale"), message);
    }
    String iron = refusal("\"chargeBalanceIon\":\"Cl-\",", "\"BaSO4\"", FORMATION_WATER + ",\"Fe++\":0.0005");
    assertTrue(iron.contains("do not cover Fe++") && iron.contains("'ignoreIons': [\"Fe++\"]"), iron);
    assertTrue(refusal("", "\"BaSO4\"", FORMATION_WATER).contains("chargeBalanceIon"));
  }

  /** A mineral whose ion is not calculated would look undersaturated, so it is refused or has a warning. */
  @Test
  void carbonateMineralsAreNotSilentlyUndersaturated() {
    String balance = "\"chargeBalanceIon\":\"Cl-\",";
    assertTrue(refusal(balance, "\"SrCO3\"", FORMATION_WATER).contains("SrCO3 needs CO3--"));
    assertTrue(refusal(balance, "\"BaSO4\"", FORMATION_WATER.replace("0.00045", "0.0")).contains("no Ba++"));
    JsonObject cpa = scales(balance + "\"model\":\"electrolyte-cpa\",", "\"SrCO3\"", FORMATION_WATER);
    assertEquals("warning", cpa.getAsJsonObject("qualityGate").get("verdict").getAsString());
    assertTrue(cpa.get("warnings").toString().contains("SrCO3 is not reliable"));
  }

  /** Wrong names, an ion of the mineral, and an ion that cannot balance the charge are refused. */
  @Test
  void impossibleChangesOfTheWaterAreRefused() {
    String barite = "\"BaSO4\"";
    assertTrue(refusal("\"ignoreIons\":[\"K\"],", barite, FORMATION_WATER).contains("not an ion in 'components'"));
    assertTrue(refusal("\"ignoreIons\":[\"water\"],", barite, FORMATION_WATER).contains("not an ion"));
    assertTrue(refusal("\"ignoreIons\":\"K+\",", barite, FORMATION_WATER).contains("must be a JSON array"));
    assertTrue(refusal("\"ignoreIons\":[\"Ba++\"],", barite, FORMATION_WATER).contains("Ba++ is part of BaSO4"));
    assertTrue(refusal("\"ignoreIons\":[\"Cl-\"],", barite, FORMATION_WATER).contains("is in 'ignoreIons'"));
    assertTrue(refusal("\"chargeBalanceIon\":\"CO2\",", barite, FORMATION_WATER).contains("must be an ion"));
    assertTrue(refusal("\"chargeBalanceIon\":\"K+\",", barite, FORMATION_WATER).contains("cannot restore"));
  }

  /** A large error in the analysis, and a change of an ion in the mineral, give a warning. */
  @Test
  void largeChargeCorrectionGivesAWarning() {
    String poor = scales("\"chargeBalanceIon\":\"Cl-\",", "\"BaSO4\"", FORMATION_WATER.replace("1.1705", "0.95"))
        .get("warnings").toString();
    assertTrue(poor.contains("10.9 % in the electrical balance"), poor);
    String sulfate = scales("\"chargeBalanceIon\":\"SO4--\",", "\"BaSO4\"", FORMATION_WATER).get("warnings").toString();
    assertTrue(sulfate.contains("SO4-- is part of BaSO4"), sulfate);
  }

  /**
   * Runs the amine CO2 equilibrium.
   *
   * @param fields input fields without the analysis, in single quotes
   * @return reply of the tool
   */
  private static JsonObject amine(String fields) {
    return JsonParser
        .parseString(ChemistryRunner.run(("{'analysis':'amineCO2Solubility'," + fields + "}").replace('\'', '"')))
        .getAsJsonObject();
  }

  /**
   * NeqSim-Colab issue 1141. Measured loadings of 30 wt% MEA at 120 degC from Arshad, table 4.1, which were not used to
   * fit the Pitzer model. The CO2 pressure is measured, and the loading is calculated.
   *
   * @param totalKPa total pressure
   * @param co2KPa measured CO2 pressure
   * @param measured measured loading in mol/mol
   */
  @ParameterizedTest
  @CsvSource({"187.6,11.6,0.207", "199.2,23.2,0.272", "212.3,36.3,0.315", "234.7,58.7,0.357", "270.7,94.7,0.398"})
  void amineLoadingAgreesWithMeasuredMeaSolubility(double totalKPa, double co2KPa, double measured) {
    JsonObject reply = amine("'amine':'MEA','amine_wtPct':30,'temperature_C':120,'pressure_bara':" + totalKPa / 100.0
        + ",'pCO2_bar':" + co2KPa / 100.0);
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertFalse(reply.has("warnings"), reply::toString);
    JsonObject data = reply.getAsJsonObject("data");
    assertEquals(measured, data.get("co2Loading_molPerMol").getAsDouble(), 0.025);
    assertEquals(co2KPa / 100.0, data.get("pCO2_bar").getAsDouble(), 1.0e-6);
  }

  /**
   * Measured CO2 pressure over 30 wt% MEA at 40 degC from Dugas and Rochelle. Both models are within 30 per cent.
   *
   * @param model model name
   */
  @ParameterizedTest
  @ValueSource(strings = {"pitzer", "kent-eisenberg"})
  void aminePressureAgreesWithMeasuredMeaSolubility(String model) {
    JsonObject data = amine("'amine':'mea','amine_wtPct':30,'temperature_K':313.15,'pressure_bara':1,"
        + "'co2Loading_molPerMol':0.43,'amineModel':'" + model + "'").getAsJsonObject("data");
    assertEquals(0.00465, data.get("pCO2_bar").getAsDouble(), 0.3 * 0.00465, data::toString);
    assertEquals("pitzer".equals(model), data.has("liquid"));
  }

  /**
   * The loading that is calculated from a pressure gives the same pressure back, for each amine and model.
   *
   * @param amine amine name
   * @param model model name
   * @param loading loading in mol/mol, including the ends of the range
   */
  @ParameterizedTest
  @CsvSource({"MEA,pitzer,0.0", "MEA,pitzer,0.45", "MDEA,pitzer,0.3", "MEA,kent-eisenberg,0.0",
      "MEA,kent-eisenberg,0.5", "MDEA,kent-eisenberg,0.01", "DEA,kent-eisenberg,0.4"})
  void amineLoadingAndPressureAreInverse(String amine, String model, double loading) {
    String solvent = "'amine':'" + amine + "','amine_wtPct':30,'temperature_C':60,'pressure_bara':5,'amineModel':'"
        + model + "',";
    double pressure = amine(solvent + "'co2Loading_molPerMol':" + loading).getAsJsonObject("data").get("pCO2_bar")
        .getAsDouble();
    JsonObject back = amine(solvent + "'pCO2_bar':" + pressure).getAsJsonObject("data");
    assertEquals(loading, back.get("co2Loading_molPerMol").getAsDouble(), 1.0e-8, back::toString);
  }

  /**
   * A state where the model was not compared with data, or where the gas is not ideal, lowers the quality gate.
   *
   * @param fields input fields
   * @param text part of the expected warning
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
      "'amine':'DEA','amine_wtPct':30,'temperature_C':40,'pressure_bara':1,'co2Loading_molPerMol':0.3|only for trends",
      "'amine':'MEA','amine_wtPct':30,'temperature_C':40,'pressure_bara':60,'co2Loading_molPerMol':0.3|fugacity coeff",
      "'amine':'MEA','amine_wtPct':30,'temperature_C':25,'pressure_bara':1,'co2Loading_molPerMol':0.3|extrapolation",
      "'amine':'MDEA','amine_wtPct':50,'temperature_C':50,'pressure_bara':9,'co2Loading_molPerMol':0.886|twice the",
      "'amine':'MDEA','amine_wtPct':50,'temperature_C':100,'pressure_bara':2,'co2Loading_molPerMol':0.1,"
          + "'amineModel':'kent-eisenberg'|only at 40 C",
      "'amine':'MEA','amine_wtPct':30,'temperature_C':40,'pressure_bara':1,'co2Loading_molPerMol':0.1,"
          + "'amineModel':'kent-eisenberg'|four times too low"})
  void amineStatesOutsideTheDataGiveAWarning(String fields, String text) {
    JsonObject reply = amine(fields);
    assertEquals("success", reply.get("status").getAsString(), reply::toString);
    assertEquals(1, reply.getAsJsonArray("warnings").size(), reply::toString);
    assertTrue(reply.get("warnings").toString().contains(text), reply::toString);
    assertEquals("warning", reply.getAsJsonObject("qualityGate").get("verdict").getAsString());
  }

  /**
   * Wrong or incomplete input is refused with the name of the field or the limit.
   *
   * @param fields input fields
   * @param text part of the expected message
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
      "'amine_wtPct':30,'temperature_C':40,'pressure_bara':1,'co2Loading_molPerMol':0.3|amine must be one of",
      "'amine':'AMDEA','amine_wtPct':30,'temperature_C':40,'pressure_bara':1,'co2Loading_molPerMol':0.3|got AMDEA",
      "'amine':'MEA','temperature_C':40,'pressure_bara':1,'co2Loading_molPerMol':0.3|needs the field amine_wtPct",
      "'amine':'MEA','amine_wtPct':0.3,'temperature_C':40,'pressure_bara':1,'co2Loading_molPerMol':0.3|per cent",
      "'amine':'MEA','amine_wtPct':'x','temperature_C':40,'pressure_bara':1,'co2Loading_molPerMol':0.3|a number",
      "'amine':'MEA','amine_wtPct':30,'temperature_C':140,'pressure_bara':4,'co2Loading_molPerMol':0.3|to 120",
      "'amine':'MEA','amine_wtPct':30,'temperature_C':40,'pressure_bara':0,'co2Loading_molPerMol':0.3|above 0",
      "'amine':'MEA','amine_wtPct':30,'temperature_C':40,'pressure_bara':1,'co2Loading_molPerMol':0.9|to 0.8",
      "'amine':'MEA','amine_wtPct':30,'temperature_C':40,'pressure_bara':1,'co2Loading_molPerMol':-0.1|from 0",
      "'amine':'MEA','amine_wtPct':30,'temperature_C':40,'pressure_bara':1|either co2Loading_molPerMol",
      "'amine':'MEA','amine_wtPct':30,'temperature_C':40,'pressure_bara':1,'co2Loading_molPerMol':0.3,"
          + "'pCO2_bar':0.1|either co2Loading_molPerMol",
      "'amine':'MEA','amine_wtPct':30,'temperature_C':40,'pressure_bara':1,'pCO2_bar':2|not above pressure_bara",
      "'amine':'MEA','amine_wtPct':30,'temperature_C':40,'pressure_bara':100,'pCO2_bar':60|limit of the pitzer model",
      "'amine':'DEA','amine_wtPct':30,'temperature_C':40,'pressure_bara':1,'co2Loading_molPerMol':0.3,"
          + "'amineModel':'pitzer'|no parameters for DEA"})
  void impossibleAmineInputIsRefused(String fields, String text) {
    JsonObject reply = amine(fields);
    assertEquals("error", reply.get("status").getAsString(), reply::toString);
    assertTrue(reply.get("errors").toString().contains(text), reply::toString);
  }

  /** The schema lists the same analyses, amines and models as the runner. */
  @Test
  void amineSchemaMatchesTheRunner() {
    JsonObject properties = JsonParser.parseString(neqsim.mcp.catalog.SchemaCatalog.chemistryInputSchema())
        .getAsJsonObject().getAsJsonObject("properties");
    com.google.gson.Gson gson = new com.google.gson.Gson();
    assertEquals(gson.toJsonTree(ChemistryRunner.getSupportedAnalyses()).getAsJsonArray().size(),
        properties.getAsJsonObject("analysis").getAsJsonArray("enum").size());
    assertEquals(gson.toJsonTree(AmineCo2Solubility.AMINES), properties.getAsJsonObject("amine").get("enum"));
    assertEquals(gson.toJsonTree(AmineCo2Solubility.MODELS), properties.getAsJsonObject("amineModel").get("enum"));
  }
}

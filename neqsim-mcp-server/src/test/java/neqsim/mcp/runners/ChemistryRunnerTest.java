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
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Smoke tests for the chemistry MCP runner.
 *
 * @author ESOL
 * @version 1.0
 */
class ChemistryRunnerTest {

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

  /** Each model and each parameter set in the schema is accepted by the tool. */
  @Test
  void schemaOnlyOffersNamesThatWork() {
    JsonObject properties = JsonParser.parseString(neqsim.mcp.catalog.SchemaCatalog.chemistryInputSchema())
        .getAsJsonObject().getAsJsonObject("properties");
    for (String field : new String[] {"model", "dataset"}) {
      for (com.google.gson.JsonElement name : properties.getAsJsonObject(field).getAsJsonArray("enum")) {
        JsonObject result = scale("\"" + field + "\":\"" + name.getAsString() + "\",", "CaSO4_A", 353.15,
            "\"Na+\":1.0,\"Ca++\":0.1,\"Cl-\":1.0,\"SO4--\":0.1");
        assertEquals("success", result.get("status").getAsString(), name + ": " + result);
      }
    }
  }
}

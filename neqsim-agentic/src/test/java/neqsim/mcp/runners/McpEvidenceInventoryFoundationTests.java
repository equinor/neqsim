package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Tests Phase 0 foundation, trust, acceptance, and campaign-matrix evidence exposed by MCP discovery. */
class McpEvidenceInventoryFoundationTests {

  @Test
  void testMergedFoundationsAreExplicitAndBounded() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject foundations = inventory.getAsJsonObject("mergedFoundations");

    assertTrue(foundations.get("complete").getAsBoolean());
    assertEquals(3, foundations.get("foundationCount").getAsInt());
    assertEquals("neqsim-mcp-server/docs/FOUNDATION_TRACEABILITY.md",
        foundations.get("evidenceDocument").getAsString());

    JsonArray entries = foundations.getAsJsonArray("entries");
    assertEquals(3, entries.size());

    Set<Integer> pullRequests = new HashSet<Integer>();
    for (int i = 0; i < entries.size(); i++) {
      JsonObject entry = entries.get(i).getAsJsonObject();
      pullRequests.add(Integer.valueOf(entry.get("pullRequest").getAsInt()));
      assertEquals("MERGED_CURRENT_MASTER_FOUNDATION", entry.get("status").getAsString());
      assertFalse(entry.get("mergeCommit").getAsString().isEmpty());
      assertFalse(entry.get("capability").getAsString().isEmpty());
      assertTrue(entry.getAsJsonArray("sourcePaths").size() >= 4);
      assertTrue(entry.getAsJsonArray("testPaths").size() >= 1);
      assertFalse(entry.get("boundary").getAsString().isEmpty());
    }

    assertTrue(pullRequests.contains(Integer.valueOf(2874)));
    assertTrue(pullRequests.contains(Integer.valueOf(2875)));
    assertTrue(pullRequests.contains(Integer.valueOf(3152)));
    assertFalse(inventory.get("complete").getAsBoolean());
  }

  @Test
  void testEveryPublishedToolHasExplicitTrustCoverageStatus() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverageRecords = limitations.getAsJsonObject("coverageRecords");

    assertEquals(74, limitations.get("publishedToolCount").getAsInt());
    assertEquals(74, limitations.get("coverageRecordCount").getAsInt());
    assertEquals(20, limitations.get("explicitCoverageRecordCount").getAsInt());
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
    assertEquals(54, limitations.getAsJsonArray("contractTestedTools").size());
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("getCapabilities"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("getSchema"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("getExample"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("getBenchmarkTrust"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("checkToolAccess"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("manageIndustrialProfile"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("searchComponents"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("queryDataCatalog"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("getProgress"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("inspectApi"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("manageValidationProfile"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("manageModel"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("validateInput"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("validateResults"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("generateReport"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("bridgeTaskWorkflow"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("manageSession"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("manageState"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("getAdjustableParameters"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("listSimulationUnits"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("listUnitVariables"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("getSimulationVariable"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("setSimulationVariable"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("saveSimulationState"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("compareSimulationStates"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("generateVisualization"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("runPlugin"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("runCapability"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("composeWorkflow"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("solveTask"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("streamSimulation"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("runRiskMatrix"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("runLOPA"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("runSIL"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("compareProcesses"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("runProcessLoop"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("characterizeFluid"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("checkProductSpecs"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("runOptimization"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("designUtilities"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("runChemistry"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("runHAZOP"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("runBarrierRegister"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("runOperationalStudy"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("diagnoseAutomation"));
    assertTrue(limitations.getAsJsonArray("contractTestedTools").toString().contains("getAutomationLearningReport"));
    assertEquals(74, coverageRecords.size());
    assertTrue(limitations.get("coverageComplete").getAsBoolean());
    assertFalse(limitations.get("scientificValidationComplete").getAsBoolean());

    JsonObject flash = coverageRecords.getAsJsonObject("runFlash");
    assertEquals("EXPLICIT_TRUST", flash.get("coverageStatus").getAsString());
    assertTrue(flash.get("toolSpecificTrustAvailable").getAsBoolean());
    assertTrue(flash.get("validationCaseCount").getAsInt() > 0);

    JsonObject capabilities = coverageRecords.getAsJsonObject("getCapabilities");
    assertEquals("CONTRACT_TESTED", capabilities.get("coverageStatus").getAsString());
    assertFalse(capabilities.get("toolSpecificTrustAvailable").getAsBoolean());
    assertTrue(capabilities.get("contractTrustAvailable").getAsBoolean());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_DISCOVERY", capabilities.get("benchmarkApplicability").getAsString());
    assertEquals("TESTED", capabilities.get("maturityLevel").getAsString());
    assertEquals(4, capabilities.get("contractEvidenceCount").getAsInt());
    assertEquals(4, capabilities.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(capabilities.get("evidenceBoundary").getAsString().contains("not scientific validation"));

    JsonObject schema = coverageRecords.getAsJsonObject("getSchema");
    assertEquals("CONTRACT_TESTED", schema.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_SCHEMA_CATALOG", schema.get("benchmarkApplicability").getAsString());
    assertEquals(3, schema.get("contractEvidenceCount").getAsInt());
    assertEquals(3, schema.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(schema.get("evidenceBoundary").getAsString().contains("148 canonical"));

    JsonObject example = coverageRecords.getAsJsonObject("getExample");
    assertEquals("CONTRACT_TESTED", example.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_EXAMPLE_CATALOG", example.get("benchmarkApplicability").getAsString());
    assertEquals(3, example.get("contractEvidenceCount").getAsInt());
    assertEquals(3, example.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(example.get("evidenceBoundary").getAsString().contains("117 catalog examples"));

    JsonObject benchmarkTrust = coverageRecords.getAsJsonObject("getBenchmarkTrust");
    assertEquals("CONTRACT_TESTED", benchmarkTrust.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_TRUST_CATALOG",
        benchmarkTrust.get("benchmarkApplicability").getAsString());
    assertEquals(3, benchmarkTrust.get("contractEvidenceCount").getAsInt());
    assertEquals(3, benchmarkTrust.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(benchmarkTrust.get("evidenceBoundary").getAsString().contains("does not validate"));

    JsonObject access = coverageRecords.getAsJsonObject("checkToolAccess");
    assertEquals("CONTRACT_TESTED", access.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_ACCESS_POLICY", access.get("benchmarkApplicability").getAsString());
    assertEquals(4, access.get("contractEvidenceCount").getAsInt());
    assertEquals(4, access.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(access.get("evidenceBoundary").getAsString().contains("does not grant external authorization"));

    JsonObject profile = coverageRecords.getAsJsonObject("manageIndustrialProfile");
    assertEquals("CONTRACT_TESTED", profile.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_GOVERNANCE_POLICY", profile.get("benchmarkApplicability").getAsString());
    assertEquals(5, profile.get("contractEvidenceCount").getAsInt());
    assertEquals(5, profile.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(profile.get("evidenceBoundary").getAsString().contains("external identity"));

    JsonObject componentSearch = coverageRecords.getAsJsonObject("searchComponents");
    assertEquals("CONTRACT_TESTED", componentSearch.get("coverageStatus").getAsString());
    assertFalse(componentSearch.get("toolSpecificTrustAvailable").getAsBoolean());
    assertTrue(componentSearch.get("contractTrustAvailable").getAsBoolean());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_COMPONENT_CATALOG_LOOKUP",
        componentSearch.get("benchmarkApplicability").getAsString());
    assertEquals(3, componentSearch.get("contractEvidenceCount").getAsInt());
    assertEquals(3, componentSearch.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(componentSearch.get("evidenceBoundary").getAsString().contains("real-protocol retrieval"));
    assertTrue(componentSearch.get("evidenceBoundary").getAsString().contains("does not validate thermodynamic"));

    JsonObject dataCatalog = coverageRecords.getAsJsonObject("queryDataCatalog");
    assertEquals("CONTRACT_TESTED", dataCatalog.get("coverageStatus").getAsString());
    assertFalse(dataCatalog.get("toolSpecificTrustAvailable").getAsBoolean());
    assertTrue(dataCatalog.get("contractTrustAvailable").getAsBoolean());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_DATA_CATALOG_DISCOVERY",
        dataCatalog.get("benchmarkApplicability").getAsString());
    assertEquals(3, dataCatalog.get("contractEvidenceCount").getAsInt());
    assertEquals(3, dataCatalog.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(dataCatalog.get("evidenceBoundary").getAsString().contains("Read-only catalog"));
    assertTrue(dataCatalog.get("evidenceBoundary").getAsString().contains("standards applicability"));

    JsonObject progress = coverageRecords.getAsJsonObject("getProgress");
    assertEquals("CONTRACT_TESTED", progress.get("coverageStatus").getAsString());
    assertFalse(progress.get("toolSpecificTrustAvailable").getAsBoolean());
    assertTrue(progress.get("contractTrustAvailable").getAsBoolean());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_PROGRESS_RETRIEVAL",
        progress.get("benchmarkApplicability").getAsString());
    assertEquals(4, progress.get("contractEvidenceCount").getAsInt());
    assertEquals(4, progress.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(progress.get("evidenceBoundary").getAsString().contains("real-protocol listActive"));
    assertTrue(progress.get("evidenceBoundary").getAsString().contains("does not validate"));

    JsonObject apiInspection = coverageRecords.getAsJsonObject("inspectApi");
    assertEquals("CONTRACT_TESTED", apiInspection.get("coverageStatus").getAsString());
    assertFalse(apiInspection.get("toolSpecificTrustAvailable").getAsBoolean());
    assertTrue(apiInspection.get("contractTrustAvailable").getAsBoolean());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_RUNTIME_API_INSPECTION",
        apiInspection.get("benchmarkApplicability").getAsString());
    assertEquals(5, apiInspection.get("contractEvidenceCount").getAsInt());
    assertEquals(5, apiInspection.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(apiInspection.getAsJsonArray("contractEvidenceSources").toString().contains("ApiKnowledgeRunner.java"));
    assertTrue(apiInspection.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_inspect_api_protocol.py"));
    assertTrue(apiInspection.get("evidenceBoundary").getAsString().contains("without executing"));

    JsonObject validationProfile = coverageRecords.getAsJsonObject("manageValidationProfile");
    assertEquals("CONTRACT_TESTED", validationProfile.get("coverageStatus").getAsString());
    assertFalse(validationProfile.get("toolSpecificTrustAvailable").getAsBoolean());
    assertTrue(validationProfile.get("contractTrustAvailable").getAsBoolean());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_VALIDATION_PROFILE_GOVERNANCE",
        validationProfile.get("benchmarkApplicability").getAsString());
    assertEquals(6, validationProfile.get("contractEvidenceCount").getAsInt());
    assertEquals(6, validationProfile.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(validationProfile.getAsJsonArray("contractEvidenceSources").toString()
        .contains("ValidationProfileRunnerTest.java"));
    assertTrue(validationProfile.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_validation_profile_protocol.py"));
    assertTrue(validationProfile.get("evidenceBoundary").getAsString().contains("legal applicability"));

    JsonObject modelRegistry = coverageRecords.getAsJsonObject("manageModel");
    assertEquals("CONTRACT_TESTED", modelRegistry.get("coverageStatus").getAsString());
    assertFalse(modelRegistry.get("toolSpecificTrustAvailable").getAsBoolean());
    assertTrue(modelRegistry.get("contractTrustAvailable").getAsBoolean());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_MODEL_REGISTRY_LIFECYCLE",
        modelRegistry.get("benchmarkApplicability").getAsString());
    assertEquals(5, modelRegistry.get("contractEvidenceCount").getAsInt());
    assertEquals(5, modelRegistry.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(modelRegistry.getAsJsonArray("contractEvidenceSources").toString().contains("ModelRegistryTest.java"));
    assertTrue(modelRegistry.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_model_registry_protocol.py"));
    assertTrue(modelRegistry.get("evidenceBoundary").getAsString().contains("server restarts"));
    assertTrue(modelRegistry.get("evidenceBoundary").getAsString().contains("numerical model accuracy"));

    JsonObject sessionLifecycle = coverageRecords.getAsJsonObject("manageSession");
    assertEquals("CONTRACT_TESTED", sessionLifecycle.get("coverageStatus").getAsString());
    assertFalse(sessionLifecycle.get("toolSpecificTrustAvailable").getAsBoolean());
    assertTrue(sessionLifecycle.get("contractTrustAvailable").getAsBoolean());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_SESSION_LIFECYCLE",
        sessionLifecycle.get("benchmarkApplicability").getAsString());
    assertEquals(6, sessionLifecycle.get("contractEvidenceCount").getAsInt());
    assertEquals(6, sessionLifecycle.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(sessionLifecycle.getAsJsonArray("contractEvidenceSources").toString()
        .contains("SessionRunnerContractTest.java"));
    assertTrue(sessionLifecycle.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_session_protocol.py"));
    assertTrue(sessionLifecycle.get("evidenceBoundary").getAsString().contains("restart durability"));
    assertTrue(sessionLifecycle.get("evidenceBoundary").getAsString().contains("component or energy closure"));

    JsonObject statePersistence = coverageRecords.getAsJsonObject("manageState");
    assertEquals("CONTRACT_TESTED", statePersistence.get("coverageStatus").getAsString());
    assertFalse(statePersistence.get("toolSpecificTrustAvailable").getAsBoolean());
    assertTrue(statePersistence.get("contractTrustAvailable").getAsBoolean());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_LOCAL_STATE_PERSISTENCE_LIFECYCLE",
        statePersistence.get("benchmarkApplicability").getAsString());
    assertEquals(5, statePersistence.get("contractEvidenceCount").getAsInt());
    assertEquals(5, statePersistence.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(statePersistence.getAsJsonArray("contractEvidenceSources").toString()
        .contains("StatePersistenceRunnerTest.java"));
    assertTrue(statePersistence.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_state_persistence_protocol.py"));
    assertTrue(statePersistence.get("evidenceBoundary").getAsString().contains("persistence lifecycle"));
    assertTrue(statePersistence.get("evidenceBoundary").getAsString().contains("numerical replay"));

    JsonObject adjustableParameters = coverageRecords.getAsJsonObject("getAdjustableParameters");
    assertEquals("CONTRACT_TESTED", adjustableParameters.get("coverageStatus").getAsString());
    assertFalse(adjustableParameters.get("toolSpecificTrustAvailable").getAsBoolean());
    assertTrue(adjustableParameters.get("contractTrustAvailable").getAsBoolean());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_AUTOMATION_PARAMETER_DISCOVERY",
        adjustableParameters.get("benchmarkApplicability").getAsString());
    assertEquals(5, adjustableParameters.get("contractEvidenceCount").getAsInt());
    assertEquals(5, adjustableParameters.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(adjustableParameters.getAsJsonArray("contractEvidenceSources").toString()
        .contains("AutomationLoopRunnerTest.java"));
    assertTrue(adjustableParameters.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_adjustable_parameters_protocol.py"));
    assertTrue(adjustableParameters.get("evidenceBoundary").getAsString().contains("optional bounds"));
    assertTrue(adjustableParameters.get("evidenceBoundary").getAsString().contains("optimization quality"));

    JsonObject validation = coverageRecords.getAsJsonObject("validateInput");
    assertEquals("CONTRACT_TESTED", validation.get("coverageStatus").getAsString());
    assertFalse(validation.get("toolSpecificTrustAvailable").getAsBoolean());
    assertTrue(validation.get("contractTrustAvailable").getAsBoolean());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_PREFLIGHT_INPUT_VALIDATION",
        validation.get("benchmarkApplicability").getAsString());
    assertEquals(4, validation.get("contractEvidenceCount").getAsInt());
    assertTrue(validation.getAsJsonArray("contractEvidenceSources").toString().contains("ValidatorTest.java"));
    assertTrue(validation.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_validate_input_protocol.py"));
    assertTrue(validation.get("evidenceBoundary").getAsString().contains("does not execute a model"));
    assertTrue(validation.get("evidenceBoundary").getAsString().contains("conservation"));

    JsonObject resultValidation = coverageRecords.getAsJsonObject("validateResults");
    assertEquals("CONTRACT_TESTED", resultValidation.get("coverageStatus").getAsString());
    assertFalse(resultValidation.get("toolSpecificTrustAvailable").getAsBoolean());
    assertTrue(resultValidation.get("contractTrustAvailable").getAsBoolean());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_RESULT_VALIDATION_ADVISORY",
        resultValidation.get("benchmarkApplicability").getAsString());
    assertEquals(4, resultValidation.get("contractEvidenceCount").getAsInt());
    assertTrue(resultValidation.getAsJsonArray("contractEvidenceSources").toString()
        .contains("EngineeringValidatorTest.java"));
    assertTrue(resultValidation.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_validate_results_protocol.py"));
    assertTrue(resultValidation.get("evidenceBoundary").getAsString().contains("does not execute"));
    assertTrue(resultValidation.get("evidenceBoundary").getAsString().contains("facility-wide conservation"));

    String[] automationTools = new String[] {"listSimulationUnits", "listUnitVariables", "getSimulationVariable",
        "diagnoseAutomation", "getAutomationLearningReport"};
    for (String toolName : automationTools) {
      JsonObject automation = coverageRecords.getAsJsonObject(toolName);
      assertEquals("CONTRACT_TESTED", automation.get("coverageStatus").getAsString(), toolName);
      assertFalse(automation.get("toolSpecificTrustAvailable").getAsBoolean(), toolName);
      assertTrue(automation.get("contractTrustAvailable").getAsBoolean(), toolName);
      assertEquals(5, automation.get("contractEvidenceCount").getAsInt(), toolName);
      assertEquals(5, automation.getAsJsonArray("contractEvidenceSources").size(), toolName);
      assertTrue(
          automation.getAsJsonArray("contractEvidenceSources").toString().contains("AutomationReadContractTest.java"),
          toolName);
      assertTrue(automation.getAsJsonArray("contractEvidenceSources").toString()
          .contains("tests/protocol/test_automation_read_protocol.py"), toolName);
    }
    JsonObject variableRead = coverageRecords.getAsJsonObject("getSimulationVariable");
    assertEquals("NOT_APPLICABLE_SOFTWARE_CONTRACT_AUTOMATION_VARIABLE_READ",
        variableRead.get("benchmarkApplicability").getAsString());
    assertTrue(variableRead.get("evidenceBoundary").getAsString().contains("not benchmark-validated"));
    JsonObject diagnostics = coverageRecords.getAsJsonObject("diagnoseAutomation");
    assertTrue(diagnostics.get("evidenceBoundary").getAsString().contains("not causal diagnosis"));
    assertFalse(inventory.get("complete").getAsBoolean());
  }

  @Test
  void testProgressPromotionIsAppliedAtomically() {
    JsonObject limitations = McpEvidenceInventory.build().getAsJsonObject("knownLimitations");
    JsonObject progress = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("getProgress");

    assertEquals("CONTRACT_TESTED", progress.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_PROGRESS_RETRIEVAL",
        progress.get("benchmarkApplicability").getAsString());
    assertEquals(4, progress.get("contractEvidenceCount").getAsInt());
    assertEquals(4, progress.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(progress.getAsJsonArray("contractEvidenceSources").toString().contains("ProgressTracker.java"));
    assertTrue(
        progress.getAsJsonArray("contractEvidenceSources").toString().contains("tests/protocol/test_mcp_server.py"));
    assertTrue(progress.get("evidenceBoundary").getAsString().contains("real-protocol listActive"));
    assertTrue(progress.get("evidenceBoundary").getAsString().contains("does not validate"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testValidateInputPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("validateInput");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_PREFLIGHT_INPUT_VALIDATION",
        coverage.get("benchmarkApplicability").getAsString());
    assertEquals(4, coverage.get("contractEvidenceCount").getAsInt());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("Validator.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("ValidatorTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_validate_input_protocol.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("issue severity/remediation"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("physical fidelity"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("generateReport"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testValidateResultsPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("validateResults");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_RESULT_VALIDATION_ADVISORY",
        coverage.get("benchmarkApplicability").getAsString());
    assertEquals(4, coverage.get("contractEvidenceCount").getAsInt());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("EngineeringValidator.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("EngineeringValidatorTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_validate_results_protocol.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("stable severity/remediation"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("plant authority"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("generateReport"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testSecurityManagementPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject records = limitations.getAsJsonObject("coverageRecords");
    JsonObject security = records.getAsJsonObject("manageSecurity");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", security.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_APPLICATION_SECURITY_MANAGEMENT",
        security.get("benchmarkApplicability").getAsString());
    assertTrue(security.get("contractTrustAvailable").getAsBoolean());
    assertEquals(6, security.get("contractEvidenceCount").getAsInt());
    assertEquals(6, security.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(security.getAsJsonArray("contractEvidenceSources").toString().contains("SecurityRunner.java"));
    assertTrue(security.getAsJsonArray("contractEvidenceSources").toString().contains("SecurityRunnerTest.java"));
    assertTrue(
        security.getAsJsonArray("contractEvidenceSources").toString().contains("McpSecurityEnforcementTest.java"));
    assertTrue(security.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_security_protocol.py"));
    assertTrue(
        security.getAsJsonArray("contractEvidenceSources").toString().contains("tests/protocol/test_mcp_server.py"));
    assertTrue(
        security.getAsJsonArray("contractEvidenceSources").toString().contains("SECURITY_MANAGEMENT_CONTRACT.md"));
    assertTrue(security.get("evidenceBoundary").getAsString().contains("process-local"));
    assertTrue(security.get("evidenceBoundary").getAsString().contains("does not establish transport"));
    assertTrue(security.get("evidenceBoundary").getAsString().contains("plant authority"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("manageSecurity"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testSimulationVariableWritePromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject mutation = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("setSimulationVariable");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", mutation.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_SOFTWARE_CONTRACT_AUTOMATION_VARIABLE_MUTATION",
        mutation.get("benchmarkApplicability").getAsString());
    assertTrue(mutation.get("contractTrustAvailable").getAsBoolean());
    assertEquals(7, mutation.get("contractEvidenceCount").getAsInt());
    assertEquals(7, mutation.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(mutation.getAsJsonArray("contractEvidenceSources").toString()
        .contains("AutomationVariableWriteContractTest.java"));
    assertTrue(mutation.getAsJsonArray("contractEvidenceSources").toString().contains("ProcessAutomationTest.java"));
    assertTrue(mutation.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_simulation_variable_write_protocol.py"));
    assertTrue(mutation.getAsJsonArray("contractEvidenceSources").toString()
        .contains("SIMULATION_VARIABLE_WRITE_CONTRACT.md"));
    assertTrue(mutation.get("evidenceBoundary").getAsString().contains("exact OUTPUT-only"));
    assertTrue(mutation.get("evidenceBoundary").getAsString().contains("fuzzy recovery"));
    assertTrue(mutation.get("evidenceBoundary").getAsString().contains("plant or control authority"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("setSimulationVariable"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testSimulationStateSnapshotPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject records = limitations.getAsJsonObject("coverageRecords");
    JsonObject snapshot = records.getAsJsonObject("saveSimulationState");
    JsonObject comparison = records.getAsJsonObject("compareSimulationStates");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", snapshot.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_CANONICAL_PROCESS_STATE_SNAPSHOT",
        snapshot.get("benchmarkApplicability").getAsString());
    assertEquals("CONTRACT_TESTED", comparison.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_PROCESS_STATE_SNAPSHOT_COMPARISON",
        comparison.get("benchmarkApplicability").getAsString());
    assertEquals(7, snapshot.get("contractEvidenceCount").getAsInt());
    assertEquals(7, comparison.get("contractEvidenceCount").getAsInt());
    assertTrue(snapshot.getAsJsonArray("contractEvidenceSources").toString().contains("ProcessSystemState.java"));
    assertTrue(snapshot.getAsJsonArray("contractEvidenceSources").toString().contains("McpRunnerContractTest.java"));
    assertTrue(comparison.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_simulation_state_snapshot_protocol.py"));
    assertTrue(snapshot.get("evidenceBoundary").getAsString().contains("replay or restoration"));
    assertTrue(comparison.get("evidenceBoundary").getAsString().contains("topology-difference detection"));
    assertTrue(comparison.get("evidenceBoundary").getAsString().contains("plant or control authority"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("saveSimulationState"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testVisualizationPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject visualization = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("generateVisualization");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", visualization.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_VISUALIZATION_GENERATION",
        visualization.get("benchmarkApplicability").getAsString());
    assertTrue(visualization.get("contractTrustAvailable").getAsBoolean());
    assertEquals(6, visualization.get("contractEvidenceCount").getAsInt());
    assertEquals(6, visualization.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(
        visualization.getAsJsonArray("contractEvidenceSources").toString().contains("VisualizationRunnerTest.java"));
    assertTrue(visualization.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_visualization_protocol.py"));
    assertTrue(
        visualization.getAsJsonArray("contractEvidenceSources").toString().contains("VISUALIZATION_CONTRACT.md"));
    assertTrue(visualization.get("evidenceBoundary").getAsString().contains("browser fidelity"));
    assertTrue(visualization.get("evidenceBoundary").getAsString().contains("markup sandbox security"));
    assertTrue(visualization.get("evidenceBoundary").getAsString().contains("plant or control authority"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("generateVisualization"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testPluginExecutionPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject plugin = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runPlugin");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", plugin.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_PROCESS_LOCAL_PLUGIN_EXECUTION",
        plugin.get("benchmarkApplicability").getAsString());
    assertTrue(plugin.get("contractTrustAvailable").getAsBoolean());
    assertEquals(6, plugin.get("contractEvidenceCount").getAsInt());
    assertEquals(6, plugin.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(plugin.getAsJsonArray("contractEvidenceSources").toString().contains("PluginRegistryContractTest.java"));
    assertTrue(
        plugin.getAsJsonArray("contractEvidenceSources").toString().contains("tests/protocol/test_plugin_protocol.py"));
    assertTrue(plugin.getAsJsonArray("contractEvidenceSources").toString().contains("PLUGIN_EXECUTION_CONTRACT.md"));
    assertTrue(plugin.get("evidenceBoundary").getAsString().contains("plugin provenance"));
    assertTrue(plugin.get("evidenceBoundary").getAsString().contains("plant or control authority"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runPlugin"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testRuntimeCapabilityPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject capability = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runCapability");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", capability.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_BOUNDED_RUNTIME_CAPABILITY_EXECUTION",
        capability.get("benchmarkApplicability").getAsString());
    assertTrue(capability.get("contractTrustAvailable").getAsBoolean());
    assertEquals(6, capability.get("contractEvidenceCount").getAsInt());
    assertEquals(6, capability.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(
        capability.getAsJsonArray("contractEvidenceSources").toString().contains("GeneralCapabilityRunnerTest.java"));
    assertTrue(capability.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_capability_protocol.py"));
    assertTrue(
        capability.getAsJsonArray("contractEvidenceSources").toString().contains("RUNTIME_CAPABILITY_CONTRACT.md"));
    assertTrue(capability.get("evidenceBoundary").getAsString().contains("scientific validity"));
    assertTrue(capability.get("evidenceBoundary").getAsString().contains("operating-system or process sandbox"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runCapability"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testTaskSolverPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject task = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("solveTask");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", task.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_BOUNDED_TASK_ORCHESTRATION",
        task.get("benchmarkApplicability").getAsString());
    assertTrue(task.get("contractTrustAvailable").getAsBoolean());
    assertEquals(6, task.get("contractEvidenceCount").getAsInt());
    assertEquals(6, task.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(task.getAsJsonArray("contractEvidenceSources").toString().contains("TaskSolverRunnerTest.java"));
    assertTrue(task.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_solve_task_protocol.py"));
    assertTrue(task.getAsJsonArray("contractEvidenceSources").toString().contains("TASK_SOLVER_CONTRACT.md"));
    assertTrue(task.get("evidenceBoundary").getAsString().contains("general natural-language understanding"));
    assertTrue(task.get("evidenceBoundary").getAsString().contains("plant or control authority"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("solveTask"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testStreamingSimulationPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject streaming = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("streamSimulation");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", streaming.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_BOUNDED_STREAMING_SIMULATION",
        streaming.get("benchmarkApplicability").getAsString());
    assertTrue(streaming.get("contractTrustAvailable").getAsBoolean());
    assertEquals(7, streaming.get("contractEvidenceCount").getAsInt());
    assertEquals(7, streaming.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(streaming.getAsJsonArray("contractEvidenceSources").toString().contains("StreamingRunnerTest.java"));
    assertTrue(streaming.getAsJsonArray("contractEvidenceSources").toString().contains("McpPrincipalScopingTest.java"));
    assertTrue(streaming.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_streaming_protocol.py"));
    assertTrue(
        streaming.getAsJsonArray("contractEvidenceSources").toString().contains("STREAMING_SIMULATION_CONTRACT.md"));
    assertTrue(streaming.get("evidenceBoundary").getAsString().contains("statistical or uncertainty validity"));
    assertTrue(streaming.get("evidenceBoundary").getAsString().contains("plant or control authority"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("streamSimulation"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testMultiServerCompositionPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject composition = limitations.getAsJsonObject("coverageRecords")
        .getAsJsonObject("composeMultiServerWorkflow");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertTrue(limitations.getAsJsonObject("contractPromotionCandidates").entrySet().isEmpty());
    assertEquals("CONTRACT_TESTED", composition.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_BOUNDED_MULTI_SERVER_COMPOSITION_METADATA",
        composition.get("benchmarkApplicability").getAsString());
    assertTrue(composition.get("contractTrustAvailable").getAsBoolean());
    assertEquals(6, composition.get("contractEvidenceCount").getAsInt());
    assertEquals(6, composition.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(composition.getAsJsonArray("contractEvidenceSources").toString().contains("CompositionRunner.java"));
    assertTrue(composition.getAsJsonArray("contractEvidenceSources").toString().contains("CompositionRunnerTest.java"));
    assertTrue(composition.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_composition_protocol.py"));
    assertTrue(
        composition.getAsJsonArray("contractEvidenceSources").toString().contains("tests/protocol/test_mcp_server.py"));
    assertTrue(composition.getAsJsonArray("contractEvidenceSources").toString()
        .contains("MULTI_SERVER_COMPOSITION_CONTRACT.md"));
    assertTrue(
        composition.get("evidenceBoundary").getAsString().contains("does not establish external server connection"));
    assertTrue(composition.get("evidenceBoundary").getAsString().contains("accountable engineering approval"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("composeMultiServerWorkflow"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testRiskMatrixPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject riskMatrix = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runRiskMatrix");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertTrue(limitations.getAsJsonObject("contractPromotionCandidates").entrySet().isEmpty());
    assertEquals("CONTRACT_TESTED", riskMatrix.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_BOUNDED_GENERIC_RISK_SCREENING_SOFTWARE_CONTRACT",
        riskMatrix.get("benchmarkApplicability").getAsString());
    assertTrue(riskMatrix.get("contractTrustAvailable").getAsBoolean());
    assertEquals(7, riskMatrix.get("contractEvidenceCount").getAsInt());
    assertEquals(7, riskMatrix.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(riskMatrix.getAsJsonArray("contractEvidenceSources").toString().contains("RiskMatrixRunner.java"));
    assertTrue(riskMatrix.getAsJsonArray("contractEvidenceSources").toString().contains("RiskMatrix.java"));
    assertTrue(riskMatrix.getAsJsonArray("contractEvidenceSources").toString().contains("RiskMatrixRunnerTest.java"));
    assertTrue(riskMatrix.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_risk_matrix_protocol.py"));
    assertTrue(
        riskMatrix.getAsJsonArray("contractEvidenceSources").toString().contains("RISK_MATRIX_SCREENING_CONTRACT.md"));
    assertTrue(riskMatrix.get("evidenceBoundary").getAsString().contains("does not identify hazards"));
    assertTrue(riskMatrix.get("evidenceBoundary").getAsString().contains("standards conformance"));
    assertTrue(riskMatrix.get("evidenceBoundary").getAsString().contains("qualified safety-engineering review"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runRiskMatrix"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testLopaPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject lopa = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runLOPA");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertTrue(limitations.getAsJsonObject("contractPromotionCandidates").entrySet().isEmpty());
    assertEquals("CONTRACT_TESTED", lopa.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_BOUNDED_LOPA_SCREENING_SOFTWARE_CONTRACT",
        lopa.get("benchmarkApplicability").getAsString());
    assertTrue(lopa.get("contractTrustAvailable").getAsBoolean());
    assertEquals(7, lopa.get("contractEvidenceCount").getAsInt());
    assertEquals(7, lopa.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(lopa.getAsJsonArray("contractEvidenceSources").toString().contains("LOPARunner.java"));
    assertTrue(lopa.getAsJsonArray("contractEvidenceSources").toString().contains("SafetyInstrumentedFunction.java"));
    assertTrue(lopa.getAsJsonArray("contractEvidenceSources").toString().contains("LOPARunnerTest.java"));
    assertTrue(
        lopa.getAsJsonArray("contractEvidenceSources").toString().contains("tests/protocol/test_lopa_protocol.py"));
    assertTrue(lopa.getAsJsonArray("contractEvidenceSources").toString().contains("LOPA_SCREENING_CONTRACT.md"));
    assertTrue(lopa.get("evidenceBoundary").getAsString().contains("does not identify hazards"));
    assertTrue(lopa.get("evidenceBoundary").getAsString().contains("verify IPL independence"));
    assertTrue(lopa.get("evidenceBoundary").getAsString().contains("qualified process-safety review"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runLOPA"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testSilPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject sil = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runSIL");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertTrue(limitations.getAsJsonObject("contractPromotionCandidates").entrySet().isEmpty());
    assertEquals("CONTRACT_TESTED", sil.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_BOUNDED_SIF_PFD_SCREENING_SOFTWARE_CONTRACT",
        sil.get("benchmarkApplicability").getAsString());
    assertTrue(sil.get("contractTrustAvailable").getAsBoolean());
    assertEquals(8, sil.get("contractEvidenceCount").getAsInt());
    assertEquals(8, sil.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(sil.getAsJsonArray("contractEvidenceSources").toString().contains("SILRunner.java"));
    assertTrue(sil.getAsJsonArray("contractEvidenceSources").toString().contains("SafetyInstrumentedFunction.java"));
    assertTrue(sil.getAsJsonArray("contractEvidenceSources").toString().contains("SILVerificationResult.java"));
    assertTrue(sil.getAsJsonArray("contractEvidenceSources").toString().contains("SILRunnerTest.java"));
    assertTrue(
        sil.getAsJsonArray("contractEvidenceSources").toString().contains("tests/protocol/test_sil_protocol.py"));
    assertTrue(sil.getAsJsonArray("contractEvidenceSources").toString().contains("SIL_SCREENING_CONTRACT.md"));
    assertTrue(sil.get("evidenceBoundary").getAsString().contains("does not establish SRS completeness"));
    assertTrue(sil.get("evidenceBoundary").getAsString().contains("select or approve SIL"));
    assertTrue(sil.get("evidenceBoundary").getAsString().contains("independent functional-safety assessment"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runSIL"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testComposedWorkflowPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject workflow = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("composeWorkflow");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", workflow.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_COMPOSED_WORKFLOW_ORCHESTRATION",
        workflow.get("benchmarkApplicability").getAsString());
    assertTrue(workflow.get("contractTrustAvailable").getAsBoolean());
    assertEquals(6, workflow.get("contractEvidenceCount").getAsInt());
    assertEquals(6, workflow.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(workflow.getAsJsonArray("contractEvidenceSources").toString().contains("TaskSolverRunnerTest.java"));
    assertTrue(workflow.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_compose_workflow_protocol.py"));
    assertTrue(workflow.getAsJsonArray("contractEvidenceSources").toString().contains("COMPOSE_WORKFLOW_CONTRACT.md"));
    assertTrue(workflow.get("evidenceBoundary").getAsString().contains("semantic compatibility"));
    assertTrue(workflow.get("evidenceBoundary").getAsString().contains("plant or control authority"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("composeWorkflow"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testReportingHandoffPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject records = limitations.getAsJsonObject("coverageRecords");
    JsonObject report = records.getAsJsonObject("generateReport");
    JsonObject bridge = records.getAsJsonObject("bridgeTaskWorkflow");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", report.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_REPORT_GENERATION", report.get("benchmarkApplicability").getAsString());
    assertEquals(4, report.get("contractEvidenceCount").getAsInt());
    assertTrue(report.getAsJsonArray("contractEvidenceSources").toString().contains("ReportRunner.java"));
    assertTrue(report.getAsJsonArray("contractEvidenceSources").toString().contains("ReportRunnerTest.java"));
    assertTrue(report.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_reporting_protocol.py"));
    assertTrue(report.get("evidenceBoundary").getAsString().contains("report completeness"));

    assertEquals("CONTRACT_TESTED", bridge.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_TASK_WORKFLOW_HANDOFF",
        bridge.get("benchmarkApplicability").getAsString());
    assertEquals(4, bridge.get("contractEvidenceCount").getAsInt());
    assertTrue(bridge.getAsJsonArray("contractEvidenceSources").toString().contains("TaskWorkflowBridge.java"));
    assertTrue(bridge.getAsJsonArray("contractEvidenceSources").toString().contains("ReportRunnerTest.java"));
    assertTrue(bridge.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_reporting_protocol.py"));
    assertTrue(bridge.get("evidenceBoundary").getAsString().contains("does not execute or recompute a simulation"));

    assertTrue(limitations.get("promotionBoundary").getAsString().contains("generateReport"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("bridgeTaskWorkflow"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testAdjustableParameterDiscoveryPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject candidates = limitations.getAsJsonObject("contractPromotionCandidates");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("getAdjustableParameters");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals(0, candidates.size());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_AUTOMATION_PARAMETER_DISCOVERY",
        coverage.get("benchmarkApplicability").getAsString());
    assertTrue(coverage.get("contractTrustAvailable").getAsBoolean());
    assertEquals(5, coverage.get("contractEvidenceCount").getAsInt());
    assertEquals(5, coverage.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("AutomationRunner.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("AutomationLoopRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_adjustable_parameters_protocol.py"));
    assertTrue(
        coverage.getAsJsonArray("contractEvidenceSources").toString().contains("tests/protocol/test_mcp_server.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("direct-definition/model-handle equivalence"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("mass or energy conservation"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("generateReport"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testApiInspectionPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject candidates = limitations.getAsJsonObject("contractPromotionCandidates");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("inspectApi");
    JsonObject tests = inventory.getAsJsonObject("tests");

    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals(0, candidates.size());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_RUNTIME_API_INSPECTION",
        coverage.get("benchmarkApplicability").getAsString());
    assertTrue(coverage.get("contractTrustAvailable").getAsBoolean());
    assertEquals(5, coverage.get("contractEvidenceCount").getAsInt());
    assertEquals(5, coverage.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("ApiKnowledgeRunner.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("ApiKnowledgeRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_inspect_api_protocol.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("fail-closed non-NeqSim rejection"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
    assertEquals(3, tests.get("focusedApiProtocolScenarioCount").getAsInt());
    assertEquals("neqsim-mcp-server/tests/protocol/test_inspect_api_protocol.py",
        tests.get("focusedApiProtocolHarness").getAsString());
  }

  @Test
  void testValidationProfilePromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject candidates = limitations.getAsJsonObject("contractPromotionCandidates");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("manageValidationProfile");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals(0, candidates.size());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_VALIDATION_PROFILE_GOVERNANCE",
        coverage.get("benchmarkApplicability").getAsString());
    assertTrue(coverage.get("contractTrustAvailable").getAsBoolean());
    assertEquals(6, coverage.get("contractEvidenceCount").getAsInt());
    assertEquals(6, coverage.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(
        coverage.getAsJsonArray("contractEvidenceSources").toString().contains("ValidationProfileRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_validation_profile_protocol.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("legal applicability"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("CONTRACT_TESTED"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testModelRegistryPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject candidates = limitations.getAsJsonObject("contractPromotionCandidates");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("manageModel");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals(0, candidates.size());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_MODEL_REGISTRY_LIFECYCLE",
        coverage.get("benchmarkApplicability").getAsString());
    assertTrue(coverage.get("contractTrustAvailable").getAsBoolean());
    assertEquals(5, coverage.get("contractEvidenceCount").getAsInt());
    assertEquals(5, coverage.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("ModelRegistry.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("ModelRegistryTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_model_registry_protocol.py"));
    assertTrue(
        coverage.getAsJsonArray("contractEvidenceSources").toString().contains("tests/protocol/test_mcp_server.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("distributed cache coherence"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("mass or energy closure"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testSessionLifecyclePromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject candidates = limitations.getAsJsonObject("contractPromotionCandidates");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("manageSession");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals(0, candidates.size());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_SESSION_LIFECYCLE",
        coverage.get("benchmarkApplicability").getAsString());
    assertTrue(coverage.get("contractTrustAvailable").getAsBoolean());
    assertEquals(6, coverage.get("contractEvidenceCount").getAsInt());
    assertEquals(6, coverage.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("SessionRunner.java"));
    assertTrue(
        coverage.getAsJsonArray("contractEvidenceSources").toString().contains("SessionRunnerContractTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_session_protocol.py"));
    assertTrue(
        coverage.getAsJsonArray("contractEvidenceSources").toString().contains("tests/protocol/test_mcp_server.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("distributed coherence"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("causal troubleshooting"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("generateReport"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testStatePersistencePromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject candidates = limitations.getAsJsonObject("contractPromotionCandidates");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("manageState");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals(0, candidates.size());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_NON_NUMERICAL_LOCAL_STATE_PERSISTENCE_LIFECYCLE",
        coverage.get("benchmarkApplicability").getAsString());
    assertTrue(coverage.get("contractTrustAvailable").getAsBoolean());
    assertEquals(5, coverage.get("contractEvidenceCount").getAsInt());
    assertEquals(5, coverage.getAsJsonArray("contractEvidenceSources").size());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("StatePersistenceRunner.java"));
    assertTrue(
        coverage.getAsJsonArray("contractEvidenceSources").toString().contains("StatePersistenceRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_state_persistence_protocol.py"));
    assertTrue(
        coverage.getAsJsonArray("contractEvidenceSources").toString().contains("tests/protocol/test_mcp_server.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("sandbox/path fail-closed"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("distributed durability"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("generateReport"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testProcessComparisonPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("compareProcesses");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_BOUNDED_CANONICAL_PROCESS_COMPARISON_SOFTWARE_CONTRACT",
        coverage.get("benchmarkApplicability").getAsString());
    assertEquals(7, coverage.get("contractEvidenceCount").getAsInt());
    assertTrue(
        coverage.getAsJsonArray("contractEvidenceSources").toString().contains("ProcessComparisonRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_process_comparison_protocol.py"));
    assertTrue(
        coverage.getAsJsonArray("contractEvidenceSources").toString().contains("PROCESS_COMPARISON_CONTRACT.md"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("canonical ProcessRunner"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("partial-result visibility"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("case comparability"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("compareProcesses"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testBarrierRegisterPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runBarrierRegister");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_BOUNDED_BARRIER_REGISTER_SCREENING_SOFTWARE_CONTRACT",
        coverage.get("benchmarkApplicability").getAsString());
    assertEquals(11, coverage.get("contractEvidenceCount").getAsInt());
    assertTrue(
        coverage.getAsJsonArray("contractEvidenceSources").toString().contains("BarrierRegisterRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_barrier_register_protocol.py"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("BARRIER_REGISTER_SCREENING_CONTRACT.md"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("canonical NeqSim barrier model"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("does not identify hazards"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runBarrierRegister"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testReliefSizingPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runRelief");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_BOUNDED_PRESSURE_RELIEF_SIZING_SCREENING_SOFTWARE_CONTRACT",
        coverage.get("benchmarkApplicability").getAsString());
    assertEquals(6, coverage.get("contractEvidenceCount").getAsInt());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("ReliefRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("ReliefValveSizing.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("RELIEF_SIZING_CONTRACT.md"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("canonical NeqSim ReliefValveSizing"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("relief-scenario completeness"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runRelief"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testOperationalStudyPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runOperationalStudy");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_BOUNDED_OPERATIONAL_STUDY_ORCHESTRATION_SOFTWARE_CONTRACT",
        coverage.get("benchmarkApplicability").getAsString());
    assertEquals(6, coverage.get("contractEvidenceCount").getAsInt());
    assertTrue(
        coverage.getAsJsonArray("contractEvidenceSources").toString().contains("OperationalStudyRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_operational_study_protocol.py"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("OPERATIONAL_STUDY_CONTRACT.md"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("canonical JsonProcessBuilder"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("no-plant-write"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runOperationalStudy"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testProgressRetrievalContractIsBoundedAndReadOnly() {
    String operationId = ProgressTracker.start("phase0-progress-contract", 2);

    JsonObject active = JsonParser.parseString(ProgressTracker.listActive()).getAsJsonObject();
    assertEquals("success", active.get("status").getAsString());
    assertTrue(active.getAsJsonArray("operations").toString().contains(operationId));

    ProgressTracker.update(operationId, 1, "half complete");
    JsonObject progress = JsonParser.parseString(ProgressTracker.getProgress(operationId)).getAsJsonObject();
    assertEquals(operationId, progress.get("operationId").getAsString());
    assertEquals("phase0-progress-contract", progress.get("operationType").getAsString());
    assertEquals(2, progress.get("totalSteps").getAsInt());
    assertEquals(1, progress.get("currentStep").getAsInt());
    assertEquals(50, progress.get("percentComplete").getAsInt());
    assertFalse(progress.get("completed").getAsBoolean());
    assertTrue(progress.getAsJsonArray("recentMilestones").toString().contains("half complete"));

    ProgressTracker.complete(operationId, "complete");
    JsonObject completed = JsonParser.parseString(ProgressTracker.getProgress(operationId)).getAsJsonObject();
    assertEquals(100, completed.get("percentComplete").getAsInt());
    assertTrue(completed.get("completed").getAsBoolean());
    assertFalse(completed.get("failed").getAsBoolean());

    JsonObject after = JsonParser.parseString(ProgressTracker.listActive()).getAsJsonObject();
    assertFalse(after.getAsJsonArray("operations").toString().contains(operationId));

    JsonObject missing = JsonParser.parseString(ProgressTracker.getProgress("missing-phase0-operation"))
        .getAsJsonObject();
    assertEquals("error", missing.get("status").getAsString());
  }

  @Test
  void testPhase0EvidenceIsDiscoverableThroughCapabilities() {
    JsonObject capabilities = JsonParser.parseString(CapabilitiesRunner.getCapabilities()).getAsJsonObject();
    JsonObject inventory = capabilities.getAsJsonObject("phase0EvidenceInventory");
    JsonObject fixtures = inventory.getAsJsonObject("acceptanceFixtures");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(8, inventory.getAsJsonObject("guides").get("guideCount").getAsInt());
    assertEquals(4, fixtures.get("fixtureCount").getAsInt());
    assertTrue(fixtures.get("complete").getAsBoolean());
    assertEquals("BASELINE_HARNESS_AVAILABLE_RESULTS_RUN_SPECIFIC",
        fixtures.get("executionEvidenceStatus").getAsString());

    JsonObject baselineContract = inventory.getAsJsonObject("acceptanceBaselineContract");
    assertEquals(4, baselineContract.get("fixtureCount").getAsInt());
    assertEquals(2, baselineContract.get("repeatRunCount").getAsInt());
    assertFalse(baselineContract.get("performanceQualification").getAsBoolean());

    JsonObject matrix = inventory.getAsJsonObject("campaignMatrix");
    assertEquals(66, matrix.get("criterionCount").getAsInt());
    assertEquals(10, matrix.getAsJsonObject("disciplines").size());
    assertFalse(matrix.get("roadmapCompletionClaim").getAsBoolean());
    assertFalse(inventory.get("complete").getAsBoolean());
  }

  @Test
  void testProcessLoopPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runProcessLoop");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_BOUNDED_CANONICAL_PROCESS_LOOP_ORCHESTRATION_SOFTWARE_CONTRACT",
        coverage.get("benchmarkApplicability").getAsString());
    assertEquals(7, coverage.get("contractEvidenceCount").getAsInt());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("ProcessAutomation.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("AutomationLoopRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_process_loop_protocol.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("ProcessAutomation.evaluate"));
    assertTrue(
        coverage.get("evidenceBoundary").getAsString().contains("does not establish global or local optimization"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runProcessLoop"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testUtilityDesignPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("designUtilities");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_CANONICAL_UTILITY_DESIGN_SCREENING_SOFTWARE_CONTRACT",
        coverage.get("benchmarkApplicability").getAsString());
    assertEquals(6, coverage.get("contractEvidenceCount").getAsInt());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("UtilityDesignRunner.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("UtilityComponentsTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_utility_design_protocol.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("canonical NeqSim Boiler"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("design-basis completeness"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("designUtilities"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testChemistryPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runChemistry");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_CANONICAL_CHEMISTRY_DISPATCH_AND_TRANSPORT_SOFTWARE_CONTRACT",
        coverage.get("benchmarkApplicability").getAsString());
    assertEquals(7, coverage.get("contractEvidenceCount").getAsInt());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("ChemistryRunner.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("ChemistryRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("ChemistryRunnerScaleTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_chemistry_protocol.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("Canonical ChemistryRunner dispatch"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("thermodynamic"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runChemistry"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testFlareRadiationPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runFlareNetwork");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_BOUNDED_CANONICAL_FLARE_RADIATION_SCREENING_SOFTWARE_CONTRACT",
        coverage.get("benchmarkApplicability").getAsString());
    assertEquals(7, coverage.get("contractEvidenceCount").getAsInt());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("FlareRadiationRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_flare_radiation_protocol.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("canonical NeqSim Flare delegation"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("standards or regulatory compliance"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runFlareNetwork"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testHazopScenarioPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runHazopScenario");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_SIMULATION_BACKED_HAZOP_SCENARIO_SOFTWARE_CONTRACT",
        coverage.get("benchmarkApplicability").getAsString());
    assertEquals(7, coverage.get("contractEvidenceCount").getAsInt());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("HazopScenarioRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_hazop_scenario_protocol.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("Canonical ProcessSystem"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("hazard-identification"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runHazopScenario"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testHazopStudyPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runHAZOP");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_BOUNDED_SIMULATION_BACKED_HAZOP_STUDY_SOFTWARE_CONTRACT",
        coverage.get("benchmarkApplicability").getAsString());
    assertEquals(6, coverage.get("contractEvidenceCount").getAsInt());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString().contains("HAZOPStudyRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_hazop_study_protocol.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("Canonical ProcessSystem"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("workshop completion"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runHAZOP"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testOpenDrainReviewPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runOpenDrainReview");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_BOUNDED_OPEN_DRAIN_REVIEW_SOFTWARE_CONTRACT",
        coverage.get("benchmarkApplicability").getAsString());
    assertEquals(7, coverage.get("contractEvidenceCount").getAsInt());
    assertTrue(
        coverage.getAsJsonArray("contractEvidenceSources").toString().contains("OpenDrainReviewRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_open_drain_review_protocol.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("NORSOK S-001 Clause 9"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("direct STID or tagreader connectivity"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runOpenDrainReview"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testNorsokClause10ReviewPromotionIsAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords").getAsJsonObject("runNorsokS001Clause10Review");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", coverage.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_BOUNDED_NORSOK_S001_CLAUSE10_REVIEW_SOFTWARE_CONTRACT",
        coverage.get("benchmarkApplicability").getAsString());
    assertEquals(8, coverage.get("contractEvidenceCount").getAsInt());
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("NorsokS001Clause10ReviewRunnerTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("ProcessSafetySystemReviewEngineTest.java"));
    assertTrue(coverage.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_norsok_s001_clause10_review_protocol.py"));
    assertTrue(coverage.get("evidenceBoundary").getAsString().contains("NORSOK S-001 Clause 10"));
    assertTrue(
        coverage.get("evidenceBoundary").getAsString().contains("accountable engineering or process-safety approval"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runNorsokS001Clause10Review"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
  }

  @Test
  void testFlowsheetAndCharacterizationPromotionsAreAppliedAtomically() {
    JsonObject inventory = McpEvidenceInventory.build();
    JsonObject limitations = inventory.getAsJsonObject("knownLimitations");
    JsonObject coverage = limitations.getAsJsonObject("coverageRecords");
    JsonObject product = coverage.getAsJsonObject("checkProductSpecs");
    JsonObject optimization = coverage.getAsJsonObject("runOptimization");
    JsonObject characterization = coverage.getAsJsonObject("characterizeFluid");

    assertEquals("1.53", inventory.get("inventoryVersion").getAsString());
    assertEquals(0, limitations.get("contractPromotionCandidateCount").getAsInt());
    assertEquals("CONTRACT_TESTED", product.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_BOUNDED_CANONICAL_PRODUCT_SPEC_SCREENING_SOFTWARE_CONTRACT",
        product.get("benchmarkApplicability").getAsString());
    assertEquals(6, product.get("contractEvidenceCount").getAsInt());
    assertTrue(product.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_flowsheet_study_protocol.py"));
    assertTrue(product.get("evidenceBoundary").getAsString().contains("constraint readings and slacks"));
    assertTrue(product.get("evidenceBoundary").getAsString().contains("product-specification completeness"));

    assertEquals("CONTRACT_TESTED", optimization.get("coverageStatus").getAsString());
    assertEquals("NOT_APPLICABLE_BOUNDED_CANONICAL_GRID_OPTIMIZATION_SOFTWARE_CONTRACT",
        optimization.get("benchmarkApplicability").getAsString());
    assertEquals(6, optimization.get("contractEvidenceCount").getAsInt());
    assertTrue(optimization.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_flowsheet_study_protocol.py"));
    assertTrue(optimization.get("evidenceBoundary").getAsString().contains("at most 256 independent"));
    assertTrue(optimization.get("evidenceBoundary").getAsString().contains("local or global optimum"));

    assertEquals("CONTRACT_TESTED", characterization.get("coverageStatus").getAsString());
    assertEquals("BOUNDED_PUBLIC_VOLVE_SINGLE_BOTTLE_AND_E300_REPLAY_EVIDENCE",
        characterization.get("benchmarkApplicability").getAsString());
    assertEquals(8, characterization.get("contractEvidenceCount").getAsInt());
    assertTrue(characterization.getAsJsonArray("contractEvidenceSources").toString()
        .contains("tests/protocol/test_fluid_characterization_protocol.py"));
    assertTrue(characterization.get("evidenceBoundary").getAsString().contains("same-bottle"));
    assertTrue(characterization.get("evidenceBoundary").getAsString().contains("other fluids"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("checkProductSpecs"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("runOptimization"));
    assertTrue(limitations.get("promotionBoundary").getAsString().contains("characterizeFluid"));
    assertEquals(54, limitations.get("contractTestedToolCount").getAsInt());
    assertEquals(0, limitations.get("confirmedGapToolCount").getAsInt());
    assertFalse(limitations.get("scientificValidationComplete").getAsBoolean());
  }

}

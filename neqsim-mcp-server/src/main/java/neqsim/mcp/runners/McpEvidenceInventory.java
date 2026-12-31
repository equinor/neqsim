package neqsim.mcp.runners;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Builds the Phase 0 MCP test, guide, limitation, merged-foundation, acceptance, and campaign-matrix evidence
 * inventory.
 *
 * @author NeqSim Team
 * @version 1.0
 */
public final class McpEvidenceInventory {

  /** Number of Java test classes recorded in the inventory. */
  private static final int JAVA_TEST_CLASS_COUNT = 108;
  /** Number of protocol scenarios recorded in the inventory. */
  private static final int PROTOCOL_SCENARIO_COUNT = 103;
  /** Number of focused API protocol scenarios recorded in the inventory. */
  private static final int FOCUSED_API_PROTOCOL_SCENARIO_COUNT = 3;

  /** Private constructor for utility class. */
  private McpEvidenceInventory() {
  }

  /**
   * Builds the evidence inventory.
   *
   * @return current Phase 0 evidence
   */
  public static JsonObject build() {
    JsonObject inventory = new JsonObject();
    inventory.addProperty("inventoryVersion", "1.53");
    inventory.add("tests", buildTests());
    inventory.add("guides", buildGuides());
    inventory.add("mergedFoundations", buildMergedFoundations());
    inventory.add("knownLimitations", buildKnownLimitations());
    inventory.add("acceptanceFixtures", McpAcceptanceFixtureCatalog.build());
    inventory.add("acceptanceBaselineContract", McpAcceptanceBaselineRunner.describe());
    inventory.add("campaignMatrix", McpCampaignMatrix.build());
    inventory.addProperty("advisoryBoundary",
        "Evidence discovery does not certify a calculation or replace qualified engineering review");
    inventory.addProperty("complete", false);
    inventory.addProperty("completionReason",
        "Inventory covers published surfaces, foundations, tool trust, four-scale fixtures, bounded baseline harness and current-tree matrices. Trust, run-specific numeric closure, later-phase acceptance and merged-master audit remain incomplete");
    return inventory;
  }

  /**
   * Builds source-level test evidence.
   *
   * @return source-level test evidence
   */
  private static JsonObject buildTests() {
    JsonObject tests = new JsonObject();
    tests.addProperty("javaTestClassCount", JAVA_TEST_CLASS_COUNT);
    tests.addProperty("javaTestRoot", "neqsim-mcp-server/src/test/java/neqsim/mcp");
    tests.addProperty("protocolScenarioCount", PROTOCOL_SCENARIO_COUNT);
    tests.addProperty("protocolHarness", "neqsim-mcp-server/tests/protocol/test_mcp_server.py");
    tests.addProperty("focusedApiProtocolScenarioCount", FOCUSED_API_PROTOCOL_SCENARIO_COUNT);
    tests.addProperty("focusedApiProtocolHarness", "neqsim-mcp-server/tests/protocol/test_inspect_api_protocol.py");
    tests.addProperty("sourceCountContract",
        "CapabilitiesRunnerTest, packaged MCP and focused API protocol tests freeze these inventories");
    tests.addProperty("executionBoundary",
        "Inventory is not execution evidence; use exact-head CI and recorded test results");
    return tests;
  }

  /**
   * Builds the exact MCP guide inventory.
   *
   * @return MCP guide inventory
   */
  private static JsonObject buildGuides() {
    JsonObject guides = new JsonObject();
    JsonArray entries = new JsonArray();
    entries.add(guide("server-readme", "neqsim-mcp-server/README.md",
        "Installation, profiles, tools, workflows, testing, and troubleshooting"));
    entries.add(guide("protocol-contract", "neqsim-mcp-server/MCP_CONTRACT.md",
        "Versioning, stability, response envelopes, governance, security, and trust metadata"));
    entries.add(guide("api-reference", "neqsim-mcp-server/docs/API_REFERENCE.md",
        "Tool parameters, schemas, examples, resources, and selected result contracts"));
    entries.add(guide("surface-inventory", "neqsim-mcp-server/docs/SURFACE_INVENTORY.md",
        "Exact protocol, implementation, equipment, reporting, and Phase 0 evidence inventory"));
    entries.add(guide("foundation-traceability", "neqsim-mcp-server/docs/FOUNDATION_TRACEABILITY.md",
        "Merged #2874, #2875, and #3152 capability evidence and remaining boundaries"));
    entries.add(guide("acceptance-fixtures", "neqsim-mcp-server/docs/ACCEPTANCE_FIXTURES.md",
        "Four public synthetic acceptance scales and canonical execution routes"));
    entries.add(guide("acceptance-baselines", "neqsim-mcp-server/docs/ACCEPTANCE_BASELINES.md",
        "Bounded exact-run measurements, interpretation limits, and explicit evidence gaps"));
    entries.add(guide("campaign-matrix", "neqsim-mcp-server/docs/CAMPAIGN_MATRIX.md",
        "All 66 campaign criteria and discipline-level trust maturity with explicit gaps"));
    guides.addProperty("guideCount", entries.size());
    guides.add("entries", entries);
    return guides;
  }

  /**
   * Builds a criterion-level reconciliation of the three merged MCP campaign foundations.
   *
   * @return merged-foundation evidence
   */
  private static JsonObject buildMergedFoundations() {
    JsonObject foundations = new JsonObject();
    foundations.addProperty("complete", true);
    foundations.addProperty("foundationCount", 3);
    foundations.addProperty("evidenceDocument", "neqsim-mcp-server/docs/FOUNDATION_TRACEABILITY.md");

    JsonArray entries = new JsonArray();
    entries.add(foundation(2874, "0894b7820b6317c64ccaaaee5a3326f5bbdf5d77",
        "Caller identity, recoverable security enforcement, principal-scoped approvals, and fail-closed admin actions",
        new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/McpRequestContext.java",
            "neqsim-mcp-server/src/main/java/neqsim/mcp/runners/SecurityRunner.java",
            "neqsim-mcp-server/src/main/java/neqsim/mcp/runners/IndustrialProfile.java",
            "neqsim-mcp-server/src/main/java/neqsim/mcp/server/McpIdentityResolver.java"},
        new String[] {"neqsim-mcp-server/src/test/java/neqsim/mcp/runners/McpSecurityEnforcementTest.java"},
        "Local desktop security defaults off; governed deployments require transport identity and configured admin policy"));
    entries.add(foundation(2875, "7dac75744ebf25cfbe2b4ccd763bb30c3d14cbdf",
        "Tenant-scoped model handles, solved-model reuse, response-size protection, execution bounds, and complete tool-catalog coverage",
        new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ModelRegistry.java",
            "neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ResponseSizeGuard.java",
            "neqsim-mcp-server/src/main/java/neqsim/mcp/runners/McpExecutionPolicy.java",
            "neqsim-mcp-server/src/main/java/neqsim/mcp/runners/CapabilitiesRunner.java"},
        new String[] {"neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ModelRegistryTest.java",
            "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ResponseSizeGuardTest.java",
            "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/McpToolSurfaceContractTest.java"},
        "Bounded execution and selective retrieval do not establish scientific accuracy for all tools"));
    entries.add(foundation(3152, "bd07729f105efb48b14c641697e0f99fe9af6898",
        "Runtime capability discovery/execution, canonical replayable ProcessSystem/ProcessModel definitions, design/capacity evidence, and typed two-fluid pipeline results",
        new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/GeneralCapabilityRunner.java",
            "neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ProcessRunner.java",
            "neqsim-process/src/main/java/neqsim/process/processmodel/JsonProcessBuilder.java",
            "neqsim-process/src/main/java/neqsim/process/util/monitor/TwoFluidPipeResponse.java"},
        new String[] {"neqsim-mcp-server/src/test/java/neqsim/mcp/runners/CapabilitiesRunnerTest.java",
            "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ProcessRunnerTest.java"},
        "Execution is narrower than discovery; stateful calculations use curated runners; domain validation remains authoritative"));

    foundations.add("entries", entries);
    foundations.addProperty("remainingPhase0Boundary",
        "Close trust and numeric balance/report gaps, merge and re-audit matrices; retain later-phase gaps");
    return foundations;
  }

  /**
   * Builds one merged-foundation descriptor.
   *
   * @param pullRequest merged pull-request number
   * @param mergeCommit merge commit hash
   * @param capability capability supported by the foundation
   * @param sourcePaths source paths supporting the capability
   * @param testPaths test paths supporting the capability
   * @param boundary limitation or ownership boundary
   * @return merged-foundation descriptor
   */
  private static JsonObject foundation(int pullRequest, String mergeCommit, String capability, String[] sourcePaths,
      String[] testPaths, String boundary) {
    JsonObject entry = new JsonObject();
    entry.addProperty("pullRequest", pullRequest);
    entry.addProperty("mergeCommit", mergeCommit);
    entry.addProperty("status", "MERGED_CURRENT_MASTER_FOUNDATION");
    entry.addProperty("capability", capability);
    entry.add("sourcePaths", toJsonArray(java.util.Arrays.asList(sourcePaths)));
    entry.add("testPaths", toJsonArray(java.util.Arrays.asList(testPaths)));
    entry.addProperty("boundary", boundary);
    return entry;
  }

  /**
   * Builds limitation, maturity, and explicit per-tool trust coverage from BenchmarkTrust.
   *
   * @return limitation, maturity, and trust evidence
   */
  private static JsonObject buildKnownLimitations() {
    JsonObject trustReport = JsonParser.parseString(BenchmarkTrust.getTrustReport()).getAsJsonObject();
    JsonObject explicitTools = trustReport.getAsJsonObject("tools");

    Set<String> publishedTools = IndustrialProfile.getAllKnownTools();
    Set<String> genericTools = new LinkedHashSet<String>(publishedTools);
    genericTools.removeAll(explicitTools.keySet());
    Set<String> contractTestedTools = new LinkedHashSet<String>();

    int limitationCount = 0;
    int unsupportedConditionCount = 0;
    int validationCaseCount = 0;
    int verifiedValidationCaseCount = 0;
    JsonObject maturityCounts = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : explicitTools.entrySet()) {
      JsonObject trust = entry.getValue().getAsJsonObject();
      limitationCount += arraySize(trust, "knownLimitations");
      unsupportedConditionCount += arraySize(trust, "unsupported");
      validationCaseCount += arraySize(trust, "validationCases");
      verifiedValidationCaseCount += verifiedValidationCaseCount(trust);
      String maturity = trust.has("maturityLevel") ? trust.get("maturityLevel").getAsString() : "UNDECLARED";
      int current = maturityCounts.has(maturity) ? maturityCounts.get(maturity).getAsInt() : 0;
      maturityCounts.addProperty(maturity, current + 1);
    }

    JsonObject coverageRecords = new JsonObject();
    int explicitCoverageRecordCount = 0;
    int contractTestedRecordCount = 0;
    int confirmedGapRecordCount = 0;
    for (String toolName : new java.util.TreeSet<String>(publishedTools)) {
      JsonObject record = new JsonObject();
      String implementationClass = McpImplementationInventory.getImplementationClass(toolName);
      if (implementationClass != null) {
        record.addProperty("implementationClass", implementationClass);
      }

      if (explicitTools.has(toolName)) {
        JsonObject trust = explicitTools.getAsJsonObject(toolName);
        record.addProperty("coverageStatus", "EXPLICIT_TRUST");
        record.addProperty("toolSpecificTrustAvailable", true);
        record.addProperty("maturityLevel",
            trust.has("maturityLevel") ? trust.get("maturityLevel").getAsString() : "UNDECLARED");
        record.addProperty("knownLimitationCount", arraySize(trust, "knownLimitations"));
        record.addProperty("unsupportedConditionCount", arraySize(trust, "unsupported"));
        record.addProperty("validationCaseCount", arraySize(trust, "validationCases"));
        record.addProperty("verifiedValidationCaseCount", verifiedValidationCaseCount(trust));
        explicitCoverageRecordCount++;
      } else if (addContractTestedEvidence(toolName, record)) {
        contractTestedTools.add(toolName);
        contractTestedRecordCount++;
      } else {
        record.addProperty("coverageStatus", "CONFIRMED_GAP");
        record.addProperty("toolSpecificTrustAvailable", false);
        record.addProperty("maturityLevel", BenchmarkTrust.getMaturityLevel(toolName));
        record.addProperty("knownLimitationCount", 0);
        record.addProperty("unsupportedConditionCount", 0);
        record.addProperty("validationCaseCount", 0);
        record.addProperty("verifiedValidationCaseCount", 0);
        record.addProperty("gapReason",
            "No specific trust/contract evidence; generic TESTED means compatibility, not validation, accuracy, or applicability.");
        confirmedGapRecordCount++;
      }
      coverageRecords.add(toolName, record);
    }

    JsonObject coverageDefinitions = new JsonObject();
    coverageDefinitions.addProperty("EXPLICIT_TRUST",
        "Tool-specific BenchmarkTrust: use declared maturity, validation cases, accuracy bounds and limitations");
    coverageDefinitions.addProperty("CONTRACT_TESTED",
        "Bounded MCP contracts have source, contract-test and protocol evidence; not engineering accuracy benchmarks");
    coverageDefinitions.addProperty("CONFIRMED_GAP",
        "No tool-specific BenchmarkTrust or bounded contract evidence; generic maturity is not benchmark validation");

    JsonObject promotionCandidates = buildContractPromotionCandidates();
    JsonObject limitations = new JsonObject();
    limitations.addProperty("sourceTool", "getBenchmarkTrust");
    limitations.addProperty("publishedToolCount", publishedTools.size());
    limitations.addProperty("explicitTrustToolCount", explicitTools.size());
    limitations.addProperty("genericTrustToolCount", genericTools.size());
    limitations.addProperty("contractTestedToolCount", contractTestedRecordCount);
    limitations.addProperty("confirmedGapToolCount", confirmedGapRecordCount);
    limitations.addProperty("coverageRecordCount", coverageRecords.size());
    limitations.addProperty("explicitCoverageRecordCount", explicitCoverageRecordCount);
    limitations.addProperty("coverageComplete", coverageRecords.size() == publishedTools.size());
    limitations.addProperty("scientificValidationComplete", false);
    limitations.addProperty("knownLimitationCount", limitationCount);
    limitations.addProperty("unsupportedConditionCount", unsupportedConditionCount);
    limitations.addProperty("validationCaseCount", validationCaseCount);
    limitations.addProperty("verifiedValidationCaseCount", verifiedValidationCaseCount);
    limitations.add("maturityCounts", maturityCounts);
    limitations.add("explicitTrustTools", toJsonArray(explicitTools.keySet()));
    limitations.add("genericTrustTools", toJsonArray(genericTools));
    limitations.add("contractTestedTools", toJsonArray(contractTestedTools));
    limitations.add("coverageStatusDefinitions", coverageDefinitions);
    limitations.add("coverageRecords", coverageRecords);
    limitations.addProperty("contractPromotionCandidateCount", promotionCandidates.size());
    limitations.add("contractPromotionCandidates", promotionCandidates);
    limitations.addProperty("promotionBoundary",
        "CONTRACT_TESTED evidence: generateReport, bridgeTaskWorkflow, manageSecurity, setSimulationVariable, saveSimulationState, compareSimulationStates, generateVisualization, runPlugin, runCapability, composeWorkflow, solveTask, streamSimulation, composeMultiServerWorkflow, runRiskMatrix, runLOPA, runSIL, runBarrierRegister, runRelief, runOperationalStudy, compareProcesses, runProcessLoop, characterizeFluid, checkProductSpecs, runOptimization, designUtilities, runChemistry, runFlareNetwork, runHAZOP, runHazopScenario, runSafetySystemPerformance, runOpenDrainReview, runNorsokS001Clause10Review. Inventory 1.53 has no candidate.");
    limitations.addProperty("complete", genericTools.isEmpty());
    limitations.addProperty("gapBoundary",
        "All 74 tools have coverage records. 54 are CONTRACT_TESTED and none remain CONFIRMED_GAP; scientific validation remains incomplete outside the explicitly bounded evidence for each tool.");
    limitations.addProperty("resultBoundary",
        "Executed-case provenance, convergence, warnings, assumptions, units and limitations remain authoritative");
    return limitations;
  }

  /**
   * Returns evidence-qualified candidates for future atomic contract-status promotion.
   *
   * @return empty candidate inventory until a qualifying promotion is available
   */
  private static JsonObject buildContractPromotionCandidates() {
    return new JsonObject();
  }

  /**
   * Adds bounded contract evidence for an MCP tool whose qualified scope is software-contract behavior.
   *
   * @param toolName published MCP tool name
   * @param record mutable coverage record
   * @return true when the tool has a bounded contract-evidence definition
   */
  private static boolean addContractTestedEvidence(String toolName, JsonObject record) {
    String benchmarkApplicability;
    String evidenceBoundary;
    String[] evidenceSources;

    switch (toolName) {
    case "getCapabilities":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_DISCOVERY";
      evidenceSources = new String[] {"neqsim-mcp-server/src/test/java/neqsim/mcp/runners/CapabilitiesRunnerTest.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/McpToolSurfaceContractTest.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ResponseSizeGuardTest.java",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py"};
      evidenceBoundary = "Capability discovery, published-surface reconciliation, response guarding, and real-protocol retrieval tested; this is not scientific validation of advertised calculations";
      break;
    case "getSchema":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_SCHEMA_CATALOG";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/catalog/SchemaCatalog.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/CapabilitiesRunnerTest.java",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py"};
      evidenceBoundary = "All 148 canonical input/output schema resources resolve through source, catalog reconciliation, and the packaged MCP protocol; schema availability does not validate the calculations described by those schemas";
      break;
    case "getExample":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_EXAMPLE_CATALOG";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/catalog/ExampleCatalog.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/CapabilitiesRunnerTest.java",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py"};
      evidenceBoundary = "All 117 catalog examples resolve through source, catalog reconciliation, and the packaged MCP protocol; example availability does not establish scientific accuracy or fitness for a facility decision";
      break;
    case "getBenchmarkTrust":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_TRUST_CATALOG";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/BenchmarkTrust.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/McpEvidenceInventoryFoundationTest.java",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py"};
      evidenceBoundary = "Trust-catalog all-tool and single-tool retrieval plus runtime inventory reconciliation tested; retrieval fidelity does not validate the scientific claims inside any trust page";
      break;
    case "checkToolAccess":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_ACCESS_POLICY";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/IndustrialProfile.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/IndustrialProfileTest.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/McpSecurityEnforcementTest.java",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py"};
      evidenceBoundary = "The profile-tier access matrix, fail-closed security enforcement, and real-protocol access response tested; this does not grant external authorization or plant authority";
      break;
    case "manageIndustrialProfile":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_GOVERNANCE_POLICY";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/IndustrialProfile.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/IndustrialProfileTest.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/McpPrincipalScopingTest.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/McpSecurityEnforcementTest.java",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py"};
      evidenceBoundary = "Profile discovery, classification, admin-gated mode changes, and principal-scoped one-shot approvals tested; deployments still require external identity, policy configuration, and accountable review";
      break;
    case "searchComponents":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_COMPONENT_CATALOG_LOOKUP";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ComponentQuery.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ComponentQueryTest.java",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py"};
      evidenceBoundary = "Component-name lookup, substring search, empty-query enumeration, typo handling, and no-match behavior tested, including real-protocol retrieval; catalog lookup does not validate thermodynamic calculations or component-property models";
      break;
    case "queryDataCatalog":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_DATA_CATALOG_DISCOVERY";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/DataCatalogRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/DataCatalogRunnerTest.java",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py"};
      evidenceBoundary = "Read-only catalog dispatch and representative component-family, EOS-model, component-property, and real-protocol catalog retrieval are tested; database contents, standards applicability, EOS accuracy, and material or design decisions are not validated by this evidence";
      break;
    case "getProgress":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_PROGRESS_RETRIEVAL";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ProgressTracker.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/McpEvidenceInventoryFoundationTest.java",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/PROGRESS_RETRIEVAL_CONTRACT.md"};
      evidenceBoundary = "Active-operation discovery, point retrieval, milestone visibility, completion state, missing-operation errors, and real-protocol listActive retrieval are directly tested; this evidence does not validate underlying calculation, cancellation, durability, deployment isolation or plant authority";
      break;
    case "inspectApi":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_RUNTIME_API_INSPECTION";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ApiKnowledgeRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ApiKnowledgeRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_inspect_api_protocol.py",
          "neqsim-mcp-server/docs/evidence/API_INSPECTION_CONTRACT.md"};
      evidenceBoundary = "Version-matched reflection is restricted to neqsim.* classes, common NeqSim process aliases, and EquipmentFactory aliases; source-level and packaged-MCP tests prove representative resolution/member filtering/source pointers, and fail-closed non-NeqSim rejection without executing the inspected method or validating engineering calculations";
      break;
    case "manageValidationProfile":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_VALIDATION_PROFILE_GOVERNANCE";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ValidationProfileRunner.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/runners/IndustrialProfile.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ValidationProfileRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_validation_profile_protocol.py",
          "neqsim-mcp-server/docs/evidence/VALIDATION_PROFILE_CONTRACT.md"};
      evidenceBoundary = "Built-in discovery, structural validation metadata retention, isolated custom-profile lifecycle and recovery, equipment-standard retrieval, fail-closed mutation errors, and packaged MCP tested; does not validate standards currency, legal applicability or licensing, validator scientific correctness, deployment isolation or durability, external authorization, or plant authority";
      break;
    case "manageModel":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_MODEL_REGISTRY_LIFECYCLE";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ModelRegistry.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ModelRegistryTest.java",
          "neqsim-mcp-server/tests/protocol/test_model_registry_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/MODEL_REGISTRY_CONTRACT.md"};
      evidenceBoundary = "Content-addressed registration, caller-scoped get/list/inspect, canonical process and automation handle routing, stable revisioning, fail-closed invalid or unknown requests, deletion/invalidation, source-level tenant/principal isolation, and packaged MCP tested; does not establish persistence across server restarts, distributed cache coherence, external identity/authorization correctness, numerical model accuracy, convergence, mass or energy closure, facility fidelity, plant authority, control permission, design certification or accountable engineering approval";
      break;
    case "manageSession":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_SESSION_LIFECYCLE";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/SessionRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/SessionRunnerTest.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/SessionRunnerContractTest.java",
          "neqsim-mcp-server/tests/protocol/test_session_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/SESSION_LIFECYCLE_CONTRACT.md"};
      evidenceBoundary = "Lifecycle contract; restart durability, distributed coherence, component or energy closure, and causal troubleshooting remain unqualified";
      break;
    case "manageSecurity":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_APPLICATION_SECURITY_MANAGEMENT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/SecurityRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/SecurityRunnerTest.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/McpSecurityEnforcementTest.java",
          "neqsim-mcp-server/tests/protocol/test_security_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/SECURITY_MANAGEMENT_CONTRACT.md"};
      evidenceBoundary = "Default-disabled compatibility, bootstrap reachability, transport-bound principal enforcement, administrator gating, process-local audit/rate-limit/status views, fail-closed errors, and packaged transport tested; does not establish transport security, external IAM, vault or durable/distributed security, penetration resistance, certification, plant authority, or engineering approval";
      break;
    case "manageState":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_LOCAL_STATE_PERSISTENCE_LIFECYCLE";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/StatePersistenceRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/StatePersistenceRunnerTest.java",
          "neqsim-mcp-server/tests/protocol/test_state_persistence_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/STATE_PERSISTENCE_CONTRACT.md"};
      evidenceBoundary = "Local canonical-definition persistence lifecycle and sandbox/path fail-closed contract; numerical replay, accuracy, conservation, distributed durability/security, facility fidelity, plant authority, and engineering approval remain unqualified";
      break;
    case "validateInput":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_PREFLIGHT_INPUT_VALIDATION";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/Validator.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ValidatorTest.java",
          "neqsim-mcp-server/tests/protocol/test_validate_input_protocol.py",
          "neqsim-mcp-server/docs/evidence/VALIDATE_INPUT_CONTRACT.md"};
      evidenceBoundary = "Contract-tested: syntax/structure, unit/range and component/equipment checks, model-handle routing, issue severity/remediation, fail-closed inputs and packaged transport; does not execute a model or establish physical fidelity, convergence, conservation, plant authority or engineering approval.";
      break;
    case "validateResults":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_RESULT_VALIDATION_ADVISORY";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/EngineeringValidator.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/EngineeringValidatorTest.java",
          "neqsim-mcp-server/tests/protocol/test_validate_results_protocol.py",
          "neqsim-mcp-server/docs/evidence/VALIDATE_RESULTS_CONTRACT.md"};
      evidenceBoundary = "Contract-tested: deterministic engineering-rule findings, stable severity/remediation, fail-closed malformed inputs and packaged transport; this advisory validation does not execute or independently verify a model, recompute component or facility-wide conservation, establish numerical fidelity or convergence, grant plant authority, or replace accountable engineering approval.";
      break;
    case "generateReport":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_REPORT_GENERATION";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ReportRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ReportRunnerTest.java",
          "neqsim-mcp-server/tests/protocol/test_reporting_protocol.py",
          "neqsim-mcp-server/docs/evidence/REPORTING_CONTRACT.md"};
      evidenceBoundary = "Contract-tested: requested metadata, transient Markdown, bounded numeric tables, optional chart-ready arrays, optional embedded advisory validation, shallow counts, fail-closed malformed input, standard response guarding and packaged transport; does not execute a simulation, validate physical fidelity, convergence or conservation, establish report completeness, create or approve a persisted artifact, grant plant authority, or replace accountable engineering approval.";
      break;
    case "bridgeTaskWorkflow":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_TASK_WORKFLOW_HANDOFF";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/TaskWorkflowBridge.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ReportRunnerTest.java",
          "neqsim-mcp-server/tests/protocol/test_reporting_protocol.py",
          "neqsim-mcp-server/docs/evidence/REPORTING_CONTRACT.md"};
      evidenceBoundary = "Contract-tested: results.json schema, supported-runner key-result mapping, status-derived validation, approach, conclusion, provenance and placeholder handoff, fail-closed invalid input and packaged transport; does not execute or recompute a simulation, independently validate units, results or conservation, prove workflow completeness, persist an artifact, grant plant authority, or replace accountable engineering approval.";
      break;
    case "getAdjustableParameters":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_AUTOMATION_PARAMETER_DISCOVERY";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/AutomationRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/AutomationLoopRunnerTest.java",
          "neqsim-mcp-server/tests/protocol/test_adjustable_parameters_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/ADJUSTABLE_PARAMETERS_CONTRACT.md"};
      evidenceBoundary = "Canonical adjustable-parameter metadata, units and optional bounds, direct-definition/model-handle equivalence, deterministic discovery, fail-closed inputs, and packaged transport tested; feasibility, model fidelity, convergence, mass or energy conservation, optimization quality, plant authority, certification, and engineering approval remain unqualified";
      break;
    case "listSimulationUnits":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_AUTOMATION_UNIT_DISCOVERY";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/AutomationRunner.java",
          "neqsim-process/src/main/java/neqsim/process/automation/ProcessAutomation.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/AutomationReadContractTest.java",
          "neqsim-mcp-server/tests/protocol/test_automation_read_protocol.py",
          "neqsim-mcp-server/docs/evidence/AUTOMATION_READ_CONTRACT.md"};
      evidenceBoundary = "Canonical solved-ProcessSystem unit discovery, unit identity/type metadata, fail-closed input handling, standard envelopes, and packaged MCP tested; does not establish facility topology completeness, numerical process accuracy, or plant authority";
      break;
    case "listUnitVariables":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_AUTOMATION_VARIABLE_DISCOVERY";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/AutomationRunner.java",
          "neqsim-process/src/main/java/neqsim/process/automation/ProcessAutomation.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/AutomationReadContractTest.java",
          "neqsim-mcp-server/tests/protocol/test_automation_read_protocol.py",
          "neqsim-mcp-server/docs/evidence/AUTOMATION_READ_CONTRACT.md"};
      evidenceBoundary = "Canonical unit-variable registry discovery, addresses, types, units, writeability/applicability metadata, fail-closed input handling, and packaged MCP tested; does not validate the engineering correctness of exposed variables or facility completeness";
      break;
    case "getSimulationVariable":
      benchmarkApplicability = "NOT_APPLICABLE_SOFTWARE_CONTRACT_AUTOMATION_VARIABLE_READ";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/AutomationRunner.java",
          "neqsim-process/src/main/java/neqsim/process/automation/ProcessAutomation.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/AutomationReadContractTest.java",
          "neqsim-mcp-server/tests/protocol/test_automation_read_protocol.py",
          "neqsim-mcp-server/docs/evidence/AUTOMATION_READ_CONTRACT.md"};
      evidenceBoundary = "Addressed read routing, requested-unit handling, provenance/validation/quality-gate envelope preservation, fail-closed invalid inputs, and packaged MCP tested; the returned numerical value, model fidelity, convergence adequacy, and engineering applicability are not benchmark-validated by this classification";
      break;
    case "setSimulationVariable":
      benchmarkApplicability = "NOT_APPLICABLE_SOFTWARE_CONTRACT_AUTOMATION_VARIABLE_MUTATION";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/AutomationRunner.java",
          "neqsim-process/src/main/java/neqsim/process/automation/ProcessAutomation.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/AutomationVariableWriteContractTest.java",
          "neqsim-process/src/test/java/neqsim/process/automation/ProcessAutomationTest.java",
          "neqsim-mcp-server/tests/protocol/test_simulation_variable_write_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/SIMULATION_VARIABLE_WRITE_CONTRACT.md"};
      evidenceBoundary = "Typed INPUT-address mutation, requested-unit handling, rerun/report sequencing, inline/model-handle equivalence, exact OUTPUT-only and physical-bound rejection, fail-closed missing inputs, fuzzy recovery, and packaged transport tested; does not establish numerical accuracy/convergence/conservation, persistence, optimization quality, plant or control authority, certification or engineering approval";
      break;
    case "saveSimulationState":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_CANONICAL_PROCESS_STATE_SNAPSHOT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/AutomationRunner.java",
          "neqsim-process/src/main/java/neqsim/process/processmodel/lifecycle/ProcessSystemState.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/McpRunnerContractTest.java",
          "neqsim-process/src/test/java/neqsim/process/processmodel/lifecycle/ProcessSystemStateTest.java",
          "neqsim-mcp-server/tests/protocol/test_simulation_state_snapshot_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/SIMULATION_STATE_SNAPSHOT_CONTRACT.md"};
      evidenceBoundary = "Canonical solved-ProcessSystem snapshot serialization, requested name/version, bounded equipment/stream structure, inline/model-handle equivalence, fail-closed inputs, standard envelope evidence, and packaged transport tested; does not establish complete process-state capture, replay or restoration, persistence, numerical accuracy/convergence/conservation, isolation or security, plant or control authority, certification or engineering approval";
      break;
    case "compareSimulationStates":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_PROCESS_STATE_SNAPSHOT_COMPARISON";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/AutomationRunner.java",
          "neqsim-process/src/main/java/neqsim/process/processmodel/lifecycle/ProcessSystemState.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/McpRunnerContractTest.java",
          "neqsim-process/src/test/java/neqsim/process/processmodel/lifecycle/ProcessSystemStateTest.java",
          "neqsim-mcp-server/tests/protocol/test_simulation_state_snapshot_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/SIMULATION_STATE_SNAPSHOT_CONTRACT.md"};
      evidenceBoundary = "Identical-snapshot and explicit metadata-version comparison, fail-closed missing inputs, standard envelope evidence, and packaged transport tested; does not establish complete stream-value/equipment-parameter/topology-difference detection, replay or restoration, persistence, numerical accuracy/convergence/conservation, causal diagnosis, plant or control authority, certification or engineering approval";
      break;
    case "generateVisualization":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_VISUALIZATION_GENERATION";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/VisualizationRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/VisualizationRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_visualization_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/VISUALIZATION_CONTRACT.md"};
      evidenceBoundary = "Documented visualization aliases, canonical response types, stable SVG, Mermaid and HTML media fields, XML/HTML escaping, fail-closed malformed/structurally invalid inputs, response evidence and packaged transport tested; does not establish browser fidelity, markup sandbox security, accessibility, complete topology, numerical or thermodynamic accuracy, convergence, conservation, plant or control authority, certification or engineering approval";
      break;
    case "runPlugin":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_PROCESS_LOCAL_PLUGIN_EXECUTION";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/PluginRegistry.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/PluginRegistryContractTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_plugin_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/PLUGIN_EXECUTION_CONTRACT.md"};
      evidenceBoundary = "Process-local registration, listing, metadata, exact invocation input/output, same-name replacement, cleanup, absent/empty/unknown-action/malformed-input errors, plugin-exception normalization, MCP access enforcement, response evidence and packaged transport tested; does not establish plugin provenance, installation, signing, bytecode isolation, sandboxing, resource/tenant isolation, persistence, external IAM, transport security, plugin input/output schema enforcement, scientific accuracy, model validity, convergence, conservation, plant or control authority, certification or accountable engineering approval";
      break;
    case "runCapability":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_BOUNDED_RUNTIME_CAPABILITY_EXECUTION";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/GeneralCapabilityRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/GeneralCapabilityRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_capability_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/RUNTIME_CAPABILITY_CONTRACT.md"};
      evidenceBoundary = "Runtime-classpath discovery, deterministic and clamped search, source/execution-route metadata, exact bounded public-static invocation, primitive/enum/string/array conversion, fixed request/argument/result/time limits, MCP access enforcement, response evidence, packaged transport and fail-closed invalid/unsafe requests tested; does not establish arbitrary-classloader/semantic search completeness, scientific validity, uncertainty, units or operating ranges, purity, thread safety, cooperative interruption, an operating-system or process sandbox, resource quotas, tenant isolation, external IAM/transport security, arbitrary stateful execution, plant or control authority, certification or accountable engineering approval";
      break;
    case "streamSimulation":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_BOUNDED_STREAMING_SIMULATION";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/StreamingRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/StreamingRunnerTest.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/McpPrincipalScopingTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_streaming_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/STREAMING_SIMULATION_CONTRACT.md"};
      evidenceBoundary = "Bounded sweep, dynamic and Monte Carlo admission, fail-closed composition, variable, unit, range, distribution, timing, process and cursor validation, paginated polling, atomic active-work accounting, principal-scoped opaque identifiers, terminal-state and slot-release behavior, canonical runner delegation, MCP access enforcement, response evidence and packaged transport tested; does not establish EOS or process-model numerical accuracy, arbitrary-input convergence, statistical or uncertainty validity, sampled-distribution completeness, real-time deadlines, durability/restart recovery/multi-instance coordination/distributed execution, external queues, hard process isolation, cooperative interruption of every numerical kernel, external IAM/transport security, tenant isolation beyond the request context, plant or control authority, standards compliance, certification, or accountable engineering approval";
      break;
    case "solveTask":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_BOUNDED_TASK_ORCHESTRATION";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/TaskSolverRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/TaskSolverRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_solve_task_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/TASK_SOLVER_CONTRACT.md"};
      evidenceBoundary = "Non-blank task enforcement, nine deterministic keyword-routed fixed plans, fail-closed unsupported descriptions, canonical shared-fluid preservation/native runner input projection, explicit plan/completion accounting, required-step stop behavior, underlying runner diagnostic retention, MCP access enforcement, response evidence and packaged transport tested; does not establish general natural-language understanding, open-ended planning, arbitrary runner, tool, plugin, code, shell, class or network execution, semantic result chaining, numerical fidelity/convergence/conservation, uncertainty, optimization quality, facility completeness, persistence/distributed execution, external IAM/transport security, tenant isolation, plant or control authority, certification or accountable engineering approval";
      break;
    case "composeWorkflow":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_COMPOSED_WORKFLOW_ORCHESTRATION";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/TaskSolverRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/TaskSolverRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_compose_workflow_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/COMPOSE_WORKFLOW_CONTRACT.md"};
      evidenceBoundary = "Caller-authored ordered steps, curated runner dispatch, additive shared-fluid normalization, step-specific override precedence, per-step result/timing/success accounting, stop-on-first-failure behavior, structured missing/malformed/unknown-runner errors, MCP access enforcement, response evidence and packaged transport tested; does not establish natural-language planning, arbitrary code, tool or network execution, semantic compatibility or inter-step unit conversion, transactionality, rollback, persistence/distributed execution, resource/tenant isolation, numerical fidelity/convergence/conservation, uncertainty, optimization quality, facility completeness, external IAM/transport security, plant or control authority, certification or accountable engineering approval";
      break;
    case "composeMultiServerWorkflow":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_BOUNDED_MULTI_SERVER_COMPOSITION_METADATA";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/CompositionRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/CompositionRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_composition_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/MULTI_SERVER_COMPOSITION_CONTRACT.md"};
      evidenceBoundary = "Contract-tested bounded composition metadata and controls; does not establish external server connection, execution, IAM, scientific validity, control authority, certification, or accountable engineering approval";
      break;
    case "runRiskMatrix":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_GENERIC_RISK_SCREENING_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/RiskMatrixRunner.java",
          "neqsim-process/src/main/java/neqsim/process/safety/risk/RiskMatrix.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/RiskMatrixRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_risk_matrix_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/RISK_MATRIX_SCREENING_CONTRACT.md"};
      evidenceBoundary = "Bounded request, event and text validation, mutually exclusive caller input modes, canonical NeqSim category and score mapping, deterministic defaults/order, stable fail-closed errors, explicit input-basis and screening metadata, MCP access enforcement, response evidence and packaged transport tested; does not identify hazards, infer frequency or consequence, validate scenarios, safeguards or risk acceptance, establish ISO 31000, NORSOK Z-013 or other standards conformance, authorize plant action, certify design, or replace project-specific criteria and accountable qualified safety-engineering review";
      break;
    case "runLOPA":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_LOPA_SCREENING_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/LOPARunner.java",
          "neqsim-process/src/main/java/neqsim/process/safety/risk/sis/SafetyInstrumentedFunction.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/LOPARunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_lopa_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/LOPA_SCREENING_CONTRACT.md"};
      evidenceBoundary = "Bounded request, scenario, layer and text validation, caller-supplied initiating-event and independent-protection-layer inputs, canonical NeqSim PFD multiplication and target comparison, deterministic defaults/order, stable fail-closed errors, explicit screening/advisory metadata, MCP access enforcement, response evidence and packaged transport tested; does not identify hazards, establish scenario completeness, verify IPL independence or effectiveness, select or verify SIL, decide tolerability or risk acceptance, establish standards compliance, authorize plant action, certify design, or replace qualified process-safety review and accountable approval";
      break;
    case "runSIL":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_SIF_PFD_SCREENING_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/SILRunner.java",
          "neqsim-process/src/main/java/neqsim/process/safety/risk/sis/SafetyInstrumentedFunction.java",
          "neqsim-process/src/main/java/neqsim/process/safety/risk/sis/SILVerificationResult.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/SILRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_sil_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/SIL_SCREENING_CONTRACT.md"};
      evidenceBoundary = "Bounded request, component collection, text, architecture, claimed SIL, proof-test interval, PFD and failure-rate admission, canonical NeqSim SIF calculation and indicative SIL-band presentation, deterministic defaults and component ordering, stable fail-closed errors, explicit input/screening/independent-assessment metadata, MCP access enforcement, response evidence and packaged transport tested; does not establish SRS completeness, validate reliability or lifecycle inputs, verify independence, common cause, architecture suitability, diagnostic coverage, proof-test effectiveness or systematic capability, select or approve SIL, demonstrate IEC 61508/61511, NORSOK, regulatory or project conformance, certify design, authorize plant action, or replace independent functional-safety assessment, qualified engineering judgment and accountable approval";
      break;
    case "runBarrierRegister":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_BARRIER_REGISTER_SCREENING_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/BarrierRegisterRunner.java",
          "neqsim-process/src/main/java/neqsim/process/safety/barrier/BarrierRegister.java",
          "neqsim-process/src/main/java/neqsim/process/safety/barrier/SafetyBarrier.java",
          "neqsim-process/src/main/java/neqsim/process/safety/barrier/PerformanceStandard.java",
          "neqsim-process/src/main/java/neqsim/process/safety/barrier/SafetyCriticalElement.java",
          "neqsim-process/src/main/java/neqsim/process/safety/barrier/DocumentEvidence.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/BarrierRegisterRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_barrier_register_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/BARRIER_REGISTER_SCREENING_CONTRACT.md"};
      evidenceBoundary = "Bounded UTF-8 request, collection, object, text and nesting admission, fail-closed malformed and non-finite input handling, deterministic caller order and summary accounting, canonical NeqSim barrier model construction, traceable direct or performance-standard evidence, impaired, unqualified and untraceable barrier exclusion from quantitative handoffs, explicit screening and standards-conformance metadata, MCP access enforcement, response evidence and packaged transport tested; does not identify hazards, validate document extraction, scenario completeness, PFD, effectiveness, availability, independence, common-cause failure, proof testing or lifecycle evidence, select or verify SIL, decide tolerability or risk acceptance, demonstrate NORSOK S-001, IEC 61511, ISO 31000 or regulatory compliance, authorize plant action, certify design, or replace qualified process-safety review and accountable approval";
      break;
    case "runRelief":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_PRESSURE_RELIEF_SIZING_SCREENING_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ReliefRunner.java",
          "neqsim-process/src/main/java/neqsim/process/util/fire/ReliefValveSizing.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ReliefRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/RELIEF_SIZING_CONTRACT.md"};
      evidenceBoundary = "Bounded 16,384-byte UTF-8 request admission, stable fail-closed malformed/non-finite/non-positive/out-of-range input checks, gas/liquid/two-phase/fire-heat-input routing through canonical NeqSim ReliefValveSizing calculations, backpressure validation, finite positive and conservative selected-area evidence, explicit screening-only and standards-conformance metadata, MCP access enforcement, response evidence and packaged transport tested; does not establish relief-scenario completeness, applicable standard edition, relieving-rate or property validity, allowable accumulation, coefficient applicability, inlet/outlet piping acceptability, disposal-system capacity, reaction loads, installation suitability, certification, plant authorization, or replace qualified pressure-relief/process-safety review and accountable approval";
      break;
    case "runOperationalStudy":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_OPERATIONAL_STUDY_ORCHESTRATION_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/OperationalStudyRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/OperationalStudyRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_operational_study_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/OPERATIONAL_STUDY_CONTRACT.md"};
      evidenceBoundary = "Bounded UTF-8 request admission, stable fail-closed invalid and unknown-action handling, eight-action discovery, deterministic controller-response screening, ordered local valve/steady-state actions through canonical JsonProcessBuilder and ProcessSystem models, invariant screening-only and no-plant-write metadata, MCP access enforcement, response evidence and packaged transport tested; does not establish causality, validate source extraction, tags, P&IDs, instrumentation, controller tuning or stability, process fidelity, thermodynamic accuracy, convergence, conservation, equipment condition, operating envelopes, trips, mitigations, safe limits, or standards conformance, authorize plant or control action, certify design, or replace qualified operations, control, process-safety, process-engineering, maintainer, and accountable review";
      break;
    case "compareProcesses":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_CANONICAL_PROCESS_COMPARISON_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ProcessComparisonRunner.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ProcessRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ProcessComparisonRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_process_comparison_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/PROCESS_COMPARISON_CONTRACT.md"};
      evidenceBoundary = "Bounded UTF-8 request, case collection and case-name admission, deterministic request order, canonical ProcessRunner delegation, explicit complete/per-case success/failure accounting, partial-result visibility, MCP access enforcement, synchronized schema/example discovery, response evidence and packaged transport tested; does not establish case comparability, inter-case unit/basis consistency, numerical or thermodynamic accuracy, arbitrary-input convergence, conservation, uncertainty, optimization quality, facility fidelity, persistence, parallel execution, plant or control authority, certification or accountable engineering approval";
      break;
    case "characterizeFluid":
      benchmarkApplicability = "BOUNDED_PUBLIC_VOLVE_SINGLE_BOTTLE_AND_E300_REPLAY_EVIDENCE";
      evidenceSources = new String[] {
          "neqsim-mcp-server/src/main/java/neqsim/mcp/runners/FluidCharacterizationRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/FlowsheetStudyTest.java",
          "neqsim-mcp-server/examples/volve-single-flash.json",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_fluid_characterization_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/FLUID_CHARACTERIZATION_CONTRACT.md",
          "docs/pvtsimulation/pedersen_method_qualification.md"};
      evidenceBoundary = "One public Volve TS-29-06 bottle exercises deterministic PR Pedersen splitting, a bounded two-parameter fit to bubble pressure and stock-tank GOR, same-bottle Bo, bubble-density, stock-density and gas-gravity holdouts, phase-composition residual reporting, fail-closed invalid inputs, E300 export/reimport replay, MCP access enforcement, response evidence and packaged transport; this does not validate assumed C6-C9 densities, source measurement uncertainty, other fluids, EOS or lumping choices, dew-point behavior, viscosity, caloric or transport properties, multi-stage PVT experiments, extrapolation, facility applicability, safe operating limits, certification or accountable engineering approval";
      break;
    case "checkProductSpecs":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_CANONICAL_PRODUCT_SPEC_SCREENING_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/FlowsheetStudy.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/FlowsheetStudyTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_flowsheet_study_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/FLOWSHEET_STUDY_CONTRACT.md"};
      evidenceBoundary = "Bounded canonical single-area ProcessSystem execution, deterministic constraint readings and slacks, explicit feasibility, canonical mass-balance and completion gates, fail-closed invalid input, MCP access enforcement, response evidence and packaged transport tested; does not establish process-model, thermodynamic or property accuracy, product-specification completeness, governing contractual limits, arbitrary-input convergence, uncertainty, safe operating limits, plant or control authority, certification or accountable engineering approval";
      break;
    case "runOptimization":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_CANONICAL_GRID_OPTIMIZATION_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/FlowsheetStudy.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/FlowsheetStudyTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_flowsheet_study_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/FLOWSHEET_STUDY_CONTRACT.md"};
      evidenceBoundary = "Bounded deterministic grid screening of at most 256 independent canonical ProcessSystem trials, explicit settings, objectives, feasibility, active constraints and bound warnings, canonical mass-balance and completion gates, fail-closed invalid input, MCP access enforcement, response evidence and packaged transport tested; does not establish a local or global optimum, feasible-space completeness, process-model, thermodynamic or economic accuracy, arbitrary-input convergence, uncertainty, safe operating limits, plant or control authority, certification or accountable engineering approval";
      break;
    case "runProcessLoop":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_CANONICAL_PROCESS_LOOP_ORCHESTRATION_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/AutomationRunner.java",
          "neqsim-process/src/main/java/neqsim/process/automation/ProcessAutomation.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/AutomationLoopRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_process_loop_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/PROCESS_LOOP_CONTRACT.md"};
      evidenceBoundary = "Canonical ProcessSystem construction and sequential ProcessAutomation.evaluate delegation, deterministic trial order/accounting, per-trial rejected-setpoint isolation, readback routing, fail-closed blank/malformed inputs, MCP access enforcement, response evidence and packaged transport tested; does not establish global or local optimization, feasible-space completeness, numerical or thermodynamic accuracy, arbitrary-input convergence, conservation, uncertainty, controller stability, equipment or facility fidelity, safe operating limits, persistence, parallel execution, plant or control authority, certification or accountable engineering approval";
      break;
    case "designUtilities":
      benchmarkApplicability = "NOT_APPLICABLE_CANONICAL_UTILITY_DESIGN_SCREENING_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/UtilityDesignRunner.java",
          "neqsim-process/src/test/java/neqsim/process/util/utilitydesign/UtilityComponentsTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_utility_design_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/UTILITY_DESIGN_SCREENING_CONTRACT.md"};
      evidenceBoundary = "Deterministic dispatch to the canonical NeqSim Boiler, Deaerator, RefrigerationCycle, NitrogenSystem, and SteamNetwork screening models, five utility-type result envelopes, fail-closed blank/malformed/unsupported-type inputs, MCP access enforcement, response evidence and packaged transport tested; does not establish design-basis completeness, property or correlation accuracy, equipment sizing adequacy, utility availability or reliability, network optimization, emissions or cost forecast accuracy, mechanical design, safe operating limits, standards or regulatory compliance, plant or control authority, certification or accountable engineering approval";
      break;
    case "runNorsokS001Clause10Review":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_NORSOK_S001_CLAUSE10_REVIEW_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {
          "neqsim-mcp-server/src/main/java/neqsim/mcp/runners/NorsokS001Clause10ReviewRunner.java",
          "neqsim-process/src/main/java/neqsim/process/safety/processsafetysystem/ProcessSafetySystemReviewEngine.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/NorsokS001Clause10ReviewRunnerTest.java",
          "neqsim-process/src/test/java/neqsim/process/safety/processsafetysystem/ProcessSafetySystemReviewEngineTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_norsok_s001_clause10_review_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/NORSOK_S001_CLAUSE10_REVIEW_CONTRACT.md"};
      evidenceBoundary = "Catalog-example execution, deterministic NORSOK S-001 Clause 10 process-safety-system review reports, caller-normalized C&E, SRS, PSV, STID/P&ID, instrument and tagreader evidence handling, optional embedding through existing safety-system-performance, operational-study and dynamic runners, report standards and provenance, fail-closed invalid inputs, MCP access enforcement, response evidence and packaged transport tested; does not establish direct STID, tagreader, C&E, SRS or PSV connectivity, source-document/tag fidelity, hazard/scenario completeness, SIL, PFD, SIF, proof-test or lifecycle validity, PSV or relief adequacy, controller/transient/dynamic validity, independence or common-cause claims, standards applicability or conformance, safe operating limits, plant or control authority, certification, or accountable engineering or process-safety approval";
      break;
    case "runOpenDrainReview":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_OPEN_DRAIN_REVIEW_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/OpenDrainReviewRunner.java",
          "neqsim-process/src/main/java/neqsim/process/safety/opendrain/OpenDrainReviewEngine.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/OpenDrainReviewRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_open_drain_review_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/OPEN_DRAIN_REVIEW_CONTRACT.md"};
      evidenceBoundary = "Catalog-example execution, deterministic NORSOK S-001 Clause 9 open-drain review reports, caller-normalized STID/P&ID and optional tagreader evidence, report standards and provenance, fail-closed invalid inputs, MCP access enforcement, response evidence and packaged transport tested; does not establish direct STID or tagreader connectivity, source-document/tag fidelity, area or drain-system completeness, drainage, fire-water or leak-rate design-basis accuracy, segregation, backflow, seal, vent or utility adequacy, hydraulic or CFD performance, NORSOK S-001, NORSOK P-002 or ISO 13702 applicability or conformance, safe operating limits, plant or control authority, certification, or accountable process-safety approval";
      break;
    case "runSafetySystemPerformance":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_SAFETY_SYSTEM_PERFORMANCE_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {
          "neqsim-mcp-server/src/main/java/neqsim/mcp/runners/SafetySystemPerformanceRunner.java",
          "neqsim-process/src/main/java/neqsim/process/safety/barrier/SafetySystemPerformanceAnalyzer.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/SafetySystemPerformanceRunnerTest.java",
          "neqsim-process/src/test/java/neqsim/process/safety/barrier/SafetySystemPerformanceAnalyzerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_safety_system_performance_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/SAFETY_SYSTEM_PERFORMANCE_CONTRACT.md"};
      evidenceBoundary = "Catalog-example execution, deterministic active/passive safety-system performance summaries, assessment reporting, standards and STID-extraction template presence, fail-closed invalid inputs, MCP access enforcement, response evidence and packaged transport tested; does not establish source-document/tag extraction fidelity, hazard/demand completeness, barrier/safeguard adequacy, SIL/PFD validity, independence, common-cause, proof-test/lifecycle evidence, process/facility fidelity, standards applicability or conformance, safe operating limits, plant or control authority, certification, or accountable functional-safety and process-safety approval";
      break;
    case "runHAZOP":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_SIMULATION_BACKED_HAZOP_STUDY_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/HAZOPStudyRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/HAZOPStudyRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_hazop_study_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/HAZOP_STUDY_CONTRACT.md"};
      evidenceBoundary = "Canonical ProcessSystem build and baseline execution, deterministic HAZOP-node and failure-mode worksheet generation, optional copied-model scenario execution, structured rows, quality gates, barrier-register handoff, fail-closed empty/malformed/missing-process inputs, MCP access enforcement, response evidence and packaged transport tested; does not establish source-document or tag fidelity, hazard-identification, node, deviation, cause, consequence, safeguard or scenario completeness, process-model, thermodynamic or numerical accuracy, risk acceptance, governing-standard applicability or conformance, safe operating limits, plant or control authority, certification, workshop completion, or accountable HAZOP and process-safety approval";
      break;
    case "runHazopScenario":
      benchmarkApplicability = "NOT_APPLICABLE_SIMULATION_BACKED_HAZOP_SCENARIO_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/HazopScenarioRunner.java",
          "neqsim-process/src/main/java/neqsim/process/safety/hazid/HazopConsequenceAutoPopulator.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/HazopScenarioRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_hazop_scenario_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/HAZOP_SCENARIO_CONTRACT.md"};
      evidenceBoundary = "Canonical ProcessSystem build and execution, deterministic node/deviation filtering, caller-supplied temperature limits and per-unit overrides, computed-value, design-limit, verdict, standard-reference/limit-basis response fields, no-match visibility, fail-closed empty/malformed/failed-process inputs, MCP access enforcement, response evidence and packaged transport tested; does not establish hazard-identification or scenario completeness, source-document fidelity, process-model/thermodynamic/numerical accuracy, suitability of caller limits, governing-standard applicability or conformance, safe operating limits, plant or control authority, certification, or accountable HAZOP and process-safety approval";
      break;
    case "runFlareNetwork":
      benchmarkApplicability = "NOT_APPLICABLE_BOUNDED_CANONICAL_FLARE_RADIATION_SCREENING_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/FlareRadiationRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/FlareRadiationRunnerTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_flare_radiation_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/FLARE_RADIATION_SCREENING_CONTRACT.md",
          "neqsim-process/src/main/java/neqsim/process/equipment/flare/Flare.java"};
      evidenceBoundary = "Bounded caller-supplied flare heat duty and distance admission, canonical NeqSim Flare delegation, deterministic radiation profiles and reference-threshold contours, stable failure codes, MCP access enforcement, advisory metadata and packaged transport tested; does not establish source-term or design-basis completeness, dispersion, weather, terrain, shielding, multi-flare interaction, mechanical design, safe siting or operating limits, standards or regulatory compliance, plant or control authority, certification or accountable engineering approval";
      break;
    case "runChemistry":
      benchmarkApplicability = "NOT_APPLICABLE_CANONICAL_CHEMISTRY_DISPATCH_AND_TRANSPORT_SOFTWARE_CONTRACT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/ChemistryRunner.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ChemistryRunnerTest.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/ChemistryRunnerScaleTest.java",
          "neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
          "neqsim-mcp-server/tests/protocol/test_chemistry_protocol.py",
          "neqsim-mcp-server/tests/protocol/test_mcp_server.py",
          "neqsim-mcp-server/docs/evidence/CHEMISTRY_SCREENING_CONTRACT.md"};
      evidenceBoundary = "Canonical ChemistryRunner dispatch for electrolyteScale, multiMineralScale, mechanisticCorrosion, langmuirInhibitor, packedBedScavenger, electrolyteScaleEquilibrium, electrolyteMultiScaleEquilibrium, and pitzerQualification, structured success and failure envelopes, MCP access enforcement, response evidence and packaged transport tested; does not establish composition or design-basis suitability, thermodynamic/electrolyte/scale/corrosion/adsorption/reaction/transport/kinetic accuracy, parameter/dataset applicability, arbitrary-input convergence, uncertainty, safe operating limits, standards or regulatory compliance, plant or control authority, certification or accountable engineering approval";
      break;
    case "diagnoseAutomation":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_AUTOMATION_DIAGNOSTIC_ADVISORY";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/AutomationRunner.java",
          "neqsim-process/src/main/java/neqsim/process/automation/AutomationDiagnostics.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/AutomationReadContractTest.java",
          "neqsim-mcp-server/tests/protocol/test_automation_read_protocol.py",
          "neqsim-mcp-server/docs/evidence/AUTOMATION_READ_CONTRACT.md"};
      evidenceBoundary = "Structured UNIT_NOT_FOUND advisory classification, suggestions/remediation shape, process-local learning-report inclusion, fail-closed invalid inputs, and packaged MCP tested; suggestions are not causal diagnosis, plant measurements, control instructions, or accountable engineering approval";
      break;
    case "getAutomationLearningReport":
      benchmarkApplicability = "NOT_APPLICABLE_NON_NUMERICAL_AUTOMATION_LEARNING_REPORT";
      evidenceSources = new String[] {"neqsim-mcp-server/src/main/java/neqsim/mcp/runners/AutomationRunner.java",
          "neqsim-process/src/main/java/neqsim/process/automation/AutomationDiagnostics.java",
          "neqsim-mcp-server/src/test/java/neqsim/mcp/runners/AutomationReadContractTest.java",
          "neqsim-mcp-server/tests/protocol/test_automation_read_protocol.py",
          "neqsim-mcp-server/docs/evidence/AUTOMATION_READ_CONTRACT.md"};
      evidenceBoundary = "Fresh-process zero-history learning-report structure, error-category/correction/recommendation containers, fail-closed input handling, and packaged MCP tested; persistence across processes/restarts/tenants and learning quality are not established";
      break;
    default:
      return false;
    }

    record.addProperty("coverageStatus", "CONTRACT_TESTED");
    record.addProperty("toolSpecificTrustAvailable", false);
    record.addProperty("contractTrustAvailable", true);
    record.addProperty("benchmarkApplicability", benchmarkApplicability);
    record.addProperty("maturityLevel", "TESTED");
    record.addProperty("contractEvidenceCount", evidenceSources.length);
    record.add("contractEvidenceSources", toJsonArray(java.util.Arrays.asList(evidenceSources)));
    record.addProperty("knownLimitationCount", 0);
    record.addProperty("unsupportedConditionCount", 0);
    record.addProperty("validationCaseCount", 0);
    record.addProperty("verifiedValidationCaseCount", 0);
    record.addProperty("evidenceBoundary", evidenceBoundary);
    return true;
  }

  /**
   * Counts validation cases that identify a concrete verification source.
   *
   * @param trust tool trust record to inspect
   * @return number of validation cases with a verification source
   */
  private static int verifiedValidationCaseCount(JsonObject trust) {
    if (!trust.has("validationCases")) {
      return 0;
    }
    int count = 0;
    for (JsonElement validationCase : trust.getAsJsonArray("validationCases")) {
      if (validationCase.getAsJsonObject().has("verifiedBy")) {
        count++;
      }
    }
    return count;
  }

  /**
   * Builds one guide descriptor.
   *
   * @param id stable guide identifier
   * @param path repository-relative guide path
   * @param scope summary of the guide contents
   * @return guide descriptor
   */
  private static JsonObject guide(String id, String path, String scope) {
    JsonObject guide = new JsonObject();
    guide.addProperty("id", id);
    guide.addProperty("path", path);
    guide.addProperty("scope", scope);
    return guide;
  }

  /**
   * Returns an array size or zero when the member is absent.
   *
   * @param object JSON object to inspect
   * @param member array member name
   * @return array size, or zero when the member is absent
   */
  private static int arraySize(JsonObject object, String member) {
    return object.has(member) ? object.getAsJsonArray(member).size() : 0;
  }

  /**
   * Converts ordered values to JSON.
   *
   * @param values ordered values
   * @return JSON array containing the values
   */
  private static JsonArray toJsonArray(Iterable<String> values) {
    JsonArray array = new JsonArray();
    for (String value : values) {
      array.add(value);
    }
    return array;
  }
}

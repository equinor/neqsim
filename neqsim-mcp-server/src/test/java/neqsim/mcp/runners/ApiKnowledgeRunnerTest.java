package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link ApiKnowledgeRunner}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ApiKnowledgeRunnerTest {

  @Test
  void testEquipmentAliasResolvesRuntimeApi() {
    JsonObject result = JsonParser.parseString(ApiKnowledgeRunner.inspect("Mixer", "addStream")).getAsJsonObject();

    assertEquals("success", result.get("status").getAsString());
    assertEquals("neqsim.process.equipment.mixer.Mixer", result.get("resolvedClass").getAsString());
    JsonArray methods = result.getAsJsonArray("methods");
    assertTrue(methods.size() > 0);
    assertTrue(methods.toString().contains("addStream"));
    assertTrue(result.get("sourcePath").getAsString().endsWith("/Mixer.java"));
  }

  @Test
  void testCommonProcessClassResolves() {
    JsonObject result = JsonParser.parseString(ApiKnowledgeRunner.inspect("ProcessModel", "runUntilConverged"))
        .getAsJsonObject();

    assertEquals("success", result.get("status").getAsString());
    assertEquals("neqsim.process.processmodel.ProcessModel", result.get("resolvedClass").getAsString());
    assertTrue(result.getAsJsonArray("methods").toString().contains("runUntilConverged"));
  }

  @Test
  void reportsModuleSourceForMcpClasses() {
    JsonObject result = JsonParser.parseString(ApiKnowledgeRunner.inspect("neqsim.mcp.catalog.SchemaCatalog", null))
        .getAsJsonObject();
    assertEquals("success", result.get("status").getAsString());
    assertEquals("neqsim-mcp-server/src/main/java/neqsim/mcp/catalog/SchemaCatalog.java",
        result.get("sourcePath").getAsString());
  }

  @Test
  void reportsActualSourceModulesForExtractedPackages() {
    assertEquals("neqsim-mcp-server/src/main/java/neqsim/util/agentic/AgentSession.java",
        ApiKnowledgeRunner.sourcePath("neqsim.util.agentic.AgentSession"));
    assertEquals("neqsim-mcp-server/src/main/java/neqsim/integration/EOSComparison.java",
        ApiKnowledgeRunner.sourcePath("neqsim.integration.EOSComparison"));
    assertEquals("neqsim-mcp-server/src/main/java/neqsim/util/validation/SimulationValidator.java",
        ApiKnowledgeRunner.sourcePath("neqsim.util.validation.SimulationValidator"));
    assertEquals("neqsim-process/src/main/java/neqsim/util/validation/ValidationResult.java",
        ApiKnowledgeRunner.sourcePath("neqsim.util.validation.ValidationResult"));
    assertEquals("neqsim-mcp-server/src/main/java/neqsim/process/controllerdevice/ControlsBenchmarkSuite.java",
        ApiKnowledgeRunner.sourcePath("neqsim.process.controllerdevice.ControlsBenchmarkSuite"));
    assertEquals("neqsim-mcp-server/src/main/java/neqsim/mcp/server/NeqSimTools.java",
        ApiKnowledgeRunner.sourcePath("neqsim.mcp.server.NeqSimTools"));
  }

  @Test
  void testRejectsNonNeqSimClass() {
    JsonObject result = JsonParser.parseString(ApiKnowledgeRunner.inspect("java.lang.Runtime", null)).getAsJsonObject();

    assertEquals("error", result.get("status").getAsString());
  }
}
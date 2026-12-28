package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Tests for {@link ModelRegistry}.
 *
 * <p>
 * The registry exists so a chat session can anchor on one flowsheet instead of resending it on every call, so these
 * tests cover handle issue and reuse, revisioning, tenant isolation, and the resolution path that lets any
 * process-taking tool accept a handle.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ModelRegistryTest {

  /** A minimal valid single-area process definition. */
  private static final String PROCESS_JSON = "{\"fluid\": {\"components\": {\"methane\": 0.9, \"ethane\": 0.1},"
      + " \"model\": \"SRK\", \"temperature_C\": 25.0, \"pressure_bara\": 50.0}," + " \"process\": ["
      + "{\"type\": \"stream\", \"name\": \"feed\", \"flowRate\": {\"value\": 1000.0, \"unit\": \"kg/hr\"}},"
      + "{\"type\": \"separator\", \"name\": \"sep\", \"inlet\": \"feed\"}]}";

  /**
   * Clears registry and identity state before each test.
   */
  @BeforeEach
  void reset() {
    ModelRegistry.resetForTests();
    McpRequestContext.clear();
  }

  /**
   * Clears identity state after each test so bound principals do not leak.
   */
  @AfterEach
  void clearIdentity() {
    ModelRegistry.resetForTests();
    McpRequestContext.clear();
  }

  /**
   * Registers the standard definition and returns the issued handle.
   *
   * @return the model id
   */
  private String registerStandardModel() {
    String response = ModelRegistry.run("{\"action\": \"register\", \"name\": \"test-sep\", \"processJson\": "
        + com.google.gson.JsonParser.parseString(PROCESS_JSON) + "}");
    JsonObject root = JsonParser.parseString(response).getAsJsonObject();
    assertEquals("success", root.get("status").getAsString(), "Registration must succeed: " + response);
    return root.get("modelId").getAsString();
  }

  /**
   * A registered model returns a handle that resolves back to the stored definition.
   */
  @Test
  @DisplayName("Register issues a handle that resolves to the stored definition")
  void testRegisterAndResolve() {
    String modelId = registerStandardModel();
    assertTrue(modelId.startsWith(ModelRegistry.MODEL_ID_PREFIX), "Handle must be recognisable: " + modelId);
    assertTrue(ModelRegistry.isModelHandle(modelId));

    String resolved = ModelRegistry.resolve(modelId);
    JsonObject definition = JsonParser.parseString(resolved).getAsJsonObject();
    assertTrue(definition.has("process"), "Resolved definition must contain the process array");
  }

  /**
   * Inline JSON must pass through untouched so existing callers keep working.
   */
  @Test
  @DisplayName("Inline process JSON passes through resolution unchanged")
  void testInlineJsonPassesThrough() {
    assertEquals(PROCESS_JSON, ModelRegistry.resolve(PROCESS_JSON));
    assertTrue(!ModelRegistry.isModelHandle(PROCESS_JSON));
  }

  /**
   * Identical content must map to the same handle so repeated registration is idempotent.
   */
  @Test
  @DisplayName("Identical definitions map to the same handle")
  void testRegistrationIsContentAddressed() {
    String first = registerStandardModel();
    String second = registerStandardModel();
    assertEquals(first, second, "Same content must yield the same handle");
  }

  /**
   * Revising a model keeps the handle stable and increments the revision, so results can cite one.
   */
  @Test
  @DisplayName("Revise increments the revision under the same handle")
  void testReviseIncrementsRevision() {
    String modelId = registerStandardModel();
    String revised = PROCESS_JSON.replace("\"pressure_bara\": 50.0", "\"pressure_bara\": 70.0");

    String response = ModelRegistry.run("{\"action\": \"revise\", \"modelId\": \"" + modelId + "\", \"processJson\": "
        + JsonParser.parseString(revised) + "}");
    JsonObject root = JsonParser.parseString(response).getAsJsonObject();
    assertEquals("success", root.get("status").getAsString(), response);
    assertEquals(2, root.get("revision").getAsInt(), "Revision must increment");
    assertEquals(modelId, root.get("modelId").getAsString(), "Handle must stay stable across revisions");

    assertTrue(ModelRegistry.resolve(modelId).contains("70.0"), "Resolution must return the revised definition");
  }

  /**
   * Inspect must describe structure without running the model.
   */
  @Test
  @DisplayName("Inspect reports equipment without running the model")
  void testInspectReportsStructure() {
    String modelId = registerStandardModel();
    String response = ModelRegistry.run("{\"action\": \"inspect\", \"modelId\": \"" + modelId + "\"}");
    JsonObject root = JsonParser.parseString(response).getAsJsonObject();

    assertEquals("success", root.get("status").getAsString(), response);
    assertEquals(2, root.get("equipmentCount").getAsInt(), "Both units must be reported");
    assertTrue(response.contains("separator"), "Equipment types must be listed");
  }

  /**
   * Listing must only show models belonging to the caller's tenant.
   */
  @Test
  @DisplayName("Models are isolated by tenant")
  void testTenantIsolation() {
    McpRequestContext
        .set(McpRequestContext.Principal.ofClaims("alice", "tenant-a", Collections.<String>emptySet(), null));
    String modelId = registerStandardModel();

    McpRequestContext
        .set(McpRequestContext.Principal.ofClaims("bob", "tenant-b", Collections.<String>emptySet(), null));
    String listResponse = ModelRegistry.run("{\"action\": \"list\"}");
    JsonObject list = JsonParser.parseString(listResponse).getAsJsonObject();
    assertEquals(0, list.get("count").getAsInt(), "A different tenant must not see the model");

    assertThrows(IllegalArgumentException.class, new org.junit.jupiter.api.function.Executable() {
      @Override
      public void execute() {
        ModelRegistry.resolve(modelId);
      }
    }, "Resolving another tenant's handle must fail");
  }

  /**
   * An unknown handle must produce an actionable error rather than a silent pass-through.
   */
  @Test
  @DisplayName("Unknown handles fail with a remediation hint")
  void testUnknownHandleFails() {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        new org.junit.jupiter.api.function.Executable() {
          @Override
          public void execute() {
            ModelRegistry.resolve("model_deadbeefdeadbeef");
          }
        });
    assertTrue(error.getMessage().contains("manageModel"), "Error must point at the registration tool");
  }

  /**
   * A definition without a process or areas block must be rejected at registration, not at run time.
   */
  @Test
  @DisplayName("Invalid definitions are rejected at registration")
  void testInvalidDefinitionRejected() {
    String response = ModelRegistry.run("{\"action\": \"register\", \"processJson\": {\"fluid\": {}}}");
    JsonObject root = JsonParser.parseString(response).getAsJsonObject();
    assertEquals("error", root.get("status").getAsString(), response);
    assertEquals("INVALID_DEFINITION", root.get("code").getAsString());
  }

  /**
   * Deleting a model makes its handle unresolvable.
   */
  @Test
  @DisplayName("Delete removes the handle")
  void testDelete() {
    final String modelId = registerStandardModel();
    String response = ModelRegistry.run("{\"action\": \"delete\", \"modelId\": \"" + modelId + "\"}");
    assertEquals("success", JsonParser.parseString(response).getAsJsonObject().get("status").getAsString(), response);

    assertThrows(IllegalArgumentException.class, new org.junit.jupiter.api.function.Executable() {
      @Override
      public void execute() {
        ModelRegistry.resolve(modelId);
      }
    });
  }

  /**
   * The registry must accept a process definition sent as a nested JSON object, which is the form an LLM produces more
   * reliably than a JSON string escaped inside a string.
   */
  @Test
  @DisplayName("Register accepts a nested JSON object as well as a JSON string")
  void testAcceptsStructuredDefinition() {
    String asString = ModelRegistry
        .run("{\"action\": \"register\", \"processJson\": " + JsonParser.parseString(PROCESS_JSON) + "}");
    String asEscapedString = ModelRegistry.run("{\"action\": \"register\", \"processJson\": "
        + com.google.gson.JsonParser.parseString("\"" + PROCESS_JSON.replace("\"", "\\\"") + "\"") + "}");

    JsonObject structured = JsonParser.parseString(asString).getAsJsonObject();
    JsonObject escaped = JsonParser.parseString(asEscapedString).getAsJsonObject();
    assertEquals("success", structured.get("status").getAsString(), asString);
    assertEquals("success", escaped.get("status").getAsString(), asEscapedString);
    assertNotNull(structured.get("modelId"));
    assertNotNull(escaped.get("modelId"));
  }

  /**
   * Different definitions must not collide on one handle.
   */
  @Test
  @DisplayName("Different definitions get different handles")
  void testDistinctDefinitionsGetDistinctHandles() {
    String first = registerStandardModel();
    String other = PROCESS_JSON.replace("\"pressure_bara\": 50.0", "\"pressure_bara\": 90.0");
    String response = ModelRegistry
        .run("{\"action\": \"register\", \"processJson\": " + JsonParser.parseString(other) + "}");
    String second = JsonParser.parseString(response).getAsJsonObject().get("modelId").getAsString();
    assertNotEquals(first, second);
  }

  @Test
  void batchResolvesOneSnapshotForAllReadings() {
    String modelId = registerStandardModel();
    ProcessSystem snapshot = ModelRegistry.solvedProcess(modelId);
    double feedPressure = ((neqsim.process.equipment.stream.StreamInterface) snapshot.getUnit("feed"))
        .getPressure("bara");
    assertTrue(feedPressure > 0.0);
    String row = "{\"address\":\"feed.pressure\"}";
    String batch = "[" + String.join(",", java.util.Collections.nCopies(64, row)) + "]";
    JsonObject response = JsonParser.parseString(AutomationRunner.getVariable(modelId, batch, "bara"))
        .getAsJsonObject();
    assertEquals("success", response.get("status").getAsString());
    assertEquals(1, ModelRegistry.solvedHits(modelId));
    assertEquals(64, response.getAsJsonObject("data").getAsJsonArray("readings").size());
    for (com.google.gson.JsonElement reading : response.getAsJsonObject("data").getAsJsonArray("readings")) {
      assertEquals(feedPressure, reading.getAsJsonObject().get("value").getAsDouble(), 1e-8);
    }
  }

  /** Discovery and exact reads should share a solve, while a revision must discard the old port inventory. */
  @Test
  void discoverThenReadRegisteredSeparator() {
    String modelId = registerStandardModel();
    AutomationRunner.listUnits(modelId);
    String response = AutomationRunner.listVariables(modelId, "sep");
    assertTrue(response.contains("sep.gasOutStream.pressure"), response);
    assertTrue(response.contains("sep.liquidOutStream.flowRate"), response);
    assertEquals(1, ModelRegistry.solvedHits(modelId));

    String batch = "[{\"address\":\"sep.gasOutStream.pressure\"}]";
    JsonObject result = JsonParser.parseString(AutomationRunner.getVariable(modelId, batch, "bara")).getAsJsonObject();
    assertEquals("success", result.get("status").getAsString());
    assertEquals(2, ModelRegistry.solvedHits(modelId));

    JsonObject revise = new JsonObject();
    revise.addProperty("action", "revise");
    revise.addProperty("modelId", modelId);
    revise.add("processJson", JsonParser.parseString(PROCESS_JSON.replace("\"sep\"", "\"new drum\"")));
    ModelRegistry.run(revise.toString());
    String revised = AutomationRunner.listVariables(modelId, "new drum");
    assertTrue(revised.contains("new drum.gasOutStream.pressure"), revised);
    assertEquals(0, ModelRegistry.solvedHits(modelId));
    assertTrue(AutomationRunner.listUnits(modelId).contains("new drum"));
    assertEquals(1, ModelRegistry.solvedHits(modelId));
  }

  /**
   * Reads through a handle must reuse a single solve. Rebuilding and re-solving on every read costs seconds to minutes
   * on a plant-sized model, which is what makes an interactive session unusable.
   */
  @Test
  @DisplayName("Reads through a handle reuse one solve")
  void testReadsReuseOneSolve() {
    String modelId = registerStandardModel();

    ProcessSystem first = ModelRegistry.solvedProcess(modelId);
    ProcessSystem second = ModelRegistry.solvedProcess(modelId);
    assertSame(first, second, "The same solved flowsheet must be reused");

    AutomationRunner.listUnits(modelId);
    AutomationRunner.getAdjustableParameters(modelId);
    assertTrue(ModelRegistry.solvedHits(modelId) >= 3,
        "Automation reads must be served from the cached solve, hits=" + ModelRegistry.solvedHits(modelId));
  }

  /**
   * A revision must invalidate the cached solve, otherwise reads would answer from a stale flowsheet.
   */
  @Test
  @DisplayName("Revising a model invalidates the cached solve")
  void testReviseInvalidatesSolve() {
    String modelId = registerStandardModel();
    ProcessSystem before = ModelRegistry.solvedProcess(modelId);

    String revised = PROCESS_JSON.replace("\"pressure_bara\": 50.0", "\"pressure_bara\": 70.0");
    ModelRegistry.run("{\"action\": \"revise\", \"modelId\": \"" + modelId + "\", \"processJson\": "
        + JsonParser.parseString(revised) + "}");

    assertNotSame(before, ModelRegistry.solvedProcess(modelId), "A revised model must be solved again");
  }

  /**
   * Deleting a model must release its cached solve.
   */
  @Test
  @DisplayName("Deleting a model drops the cached solve")
  void testDeleteDropsSolve() {
    String modelId = registerStandardModel();
    ModelRegistry.solvedProcess(modelId);
    ModelRegistry.run("{\"action\": \"delete\", \"modelId\": \"" + modelId + "\"}");
    assertEquals(0, ModelRegistry.solvedHits(modelId), "Cached solve must be released on delete");
  }

  /**
   * A handle must drive the same simulation and automation results as inline JSON, which is the whole point of the
   * indirection.
   */
  @Test
  @DisplayName("A handle produces the same results as inline JSON through the runner path")
  void testHandleDrivesRunnersLikeInlineJson() {
    String modelId = registerStandardModel();

    String fromHandle = ProcessRunner.validateAndRun(ModelRegistry.resolve(modelId));
    String fromInline = ProcessRunner.validateAndRun(PROCESS_JSON);
    assertEquals("success", JsonParser.parseString(fromHandle).getAsJsonObject().get("status").getAsString(),
        fromHandle);
    assertEquals("success", JsonParser.parseString(fromInline).getAsJsonObject().get("status").getAsString(),
        fromInline);

    String units = AutomationRunner.listUnits(ModelRegistry.resolve(modelId));
    assertTrue(units.contains("sep"), "Automation must see the units of the registered model: " + units);
  }

  /**
   * Resolving a handle must record usage so a server can report which models are active.
   */
  @Test
  @DisplayName("Resolution increments the use count")
  void testResolutionTracksUsage() {
    String modelId = registerStandardModel();
    ModelRegistry.resolve(modelId);
    ModelRegistry.resolve(modelId);

    String response = ModelRegistry.run("{\"action\": \"list\"}");
    JsonObject root = JsonParser.parseString(response).getAsJsonObject();
    JsonObject model = root.getAsJsonArray("models").get(0).getAsJsonObject();
    assertEquals(2, model.get("useCount").getAsInt());
  }

  /**
   * Pins the response fields documented in the MCP API reference and README, so the published examples cannot drift
   * from the actual payload.
   */
  @Test
  @DisplayName("Register response contains every documented field")
  void testDocumentedResponseFieldsExist() {
    String response = ModelRegistry.run("{\"action\": \"register\", \"name\": \"HP separation train\","
        + " \"version\": \"1.0.0\", \"processJson\": " + JsonParser.parseString(PROCESS_JSON) + "}");
    JsonObject root = JsonParser.parseString(response).getAsJsonObject();

    String[] documented = {"status", "modelId", "name", "version", "revision", "tenant", "useCount", "usage"};
    for (String field : documented) {
      assertTrue(root.has(field), "Documented field '" + field + "' missing from register response: " + response);
    }
    assertEquals("HP separation train", root.get("name").getAsString());
    assertEquals("1.0.0", root.get("version").getAsString());
    assertEquals(1, root.get("revision").getAsInt());

    JsonObject inspected = JsonParser
        .parseString(
            ModelRegistry.run("{\"action\": \"inspect\", \"modelId\": \"" + root.get("modelId").getAsString() + "\"}"))
        .getAsJsonObject();
    for (String field : new String[] {"equipment", "areas", "equipmentCount"}) {
      assertTrue(inspected.has(field), "Documented inspect field '" + field + "' missing: " + inspected);
    }
  }

  /**
   * Registers canonical feed properties for small model edits.
   *
   * @return handle of a 1000 kg/h feed
   */
  private String editableModel() {
    return registerEditable(
        "{\"fluid\":{\"model\":\"SRK\",\"components\":{\"methane\":1},\"temperature\":300,\"pressure\":50},"
            + "\"process\":[{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[1000,\"kg/hr\"]}}]}");
  }

  /**
   * Registers a definition using the public command.
   *
   * @param definition JSON document
   * @return model identifier
   */
  private String registerEditable(String definition) {
    JsonObject input = new JsonObject();
    input.addProperty("action", "register");
    input.add("processJson", JsonParser.parseString(definition));
    return JsonParser.parseString(ModelRegistry.run(input.toString())).getAsJsonObject().get("modelId").getAsString();
  }

  /**
   * Creates a revision-guarded edit for a feed.
   *
   * @param id model handle
   * @param rate new flow in kg/h
   * @return mutable request
   */
  private JsonObject edit(String id, double rate) {
    JsonObject input = JsonParser.parseString("{\"action\":\"patch\",\"baseRevision\":1,\"changes\":["
        + "{\"unit\":\"feed\",\"property\":\"flowRate\",\"value\":[" + rate + ",\"kg/hr\"]}]}").getAsJsonObject();
    input.addProperty("modelId", id);
    return input;
  }

  /**
   * Runs one public command and returns the response.
   *
   * @param input request
   * @return response
   */
  private JsonObject execute(JsonObject input) {
    return JsonParser.parseString(ModelRegistry.run(input.toString())).getAsJsonObject();
  }

  /** Preview, commit and stale replay must preserve the right solve. */
  @Test
  void patchReusesOnlyUnchangedSolves() {
    String id = editableModel();
    ProcessSystem initial = ModelRegistry.solvedProcess(id);
    assertEquals(1000.0, initial.getUnit("feed").getFluid().getFlowRate("kg/hr"), 1e-6);
    JsonObject request = edit(id, 1250);
    request.addProperty("preview", true);
    JsonObject preview = execute(request);
    assertEquals("success", preview.get("status").getAsString(), preview.toString());
    assertEquals(1, preview.get("revision").getAsInt());
    assertSame(initial, ModelRegistry.solvedProcess(id));
    request.addProperty("preview", false);
    JsonObject applied = execute(request);
    assertEquals(2, applied.get("revision").getAsInt());
    assertEquals(preview.get("changes"), applied.get("changes"));
    JsonObject change = applied.getAsJsonArray("changes").get(0).getAsJsonObject();
    assertEquals(1000, change.getAsJsonArray("before").get(0).getAsInt());
    assertEquals(1250, change.getAsJsonArray("after").get(0).getAsInt());
    ProcessSystem revised = ModelRegistry.solvedProcess(id);
    assertNotSame(initial, revised);
    assertEquals(1250.0, revised.getUnit("feed").getFluid().getFlowRate("kg/hr"), 1e-6);
    assertEquals("REVISION_CONFLICT", execute(request).get("code").getAsString());
    assertSame(revised, ModelRegistry.solvedProcess(id));
  }

  /** A failed batch cannot partly update a model, consume a revision or evict the cache. */
  @Test
  void patchRejectsAmbiguousAndInvalidChanges() {
    String id = editableModel();
    String original = ModelRegistry.resolve(id);
    ProcessSystem solved = ModelRegistry.solvedProcess(id);
    for (String invalid : new String[] {"{}",
        "{\"unit\":\"missing\",\"property\":\"flowRate\",\"value\":[2,\"kg/hr\"]}",
        "{\"unit\":\"feed\",\"property\":\"flowRate\",\"value\":[3,\"kg/hr\"]}"}) {
      JsonObject batch = edit(id, 1200);
      batch.getAsJsonArray("changes").add(JsonParser.parseString(invalid));
      assertEquals("INVALID_PATCH", execute(batch).get("code").getAsString());
    }
    for (String invalid : new String[] {"[0,\"kg/sec\"]", "[true,\"kg/hr\"]", "1", "[1e999,\"kg/hr\"]",
        "[-2,\"kg/hr\"]"}) {
      JsonObject request = edit(id, 1200);
      request.getAsJsonArray("changes").get(0).getAsJsonObject().add("value", JsonParser.parseString(invalid));
      assertEquals("INVALID_PATCH", execute(request).get("code").getAsString());
    }
    JsonObject bad = edit(id, 1200);
    bad.addProperty("preview", "true");
    assertEquals("INVALID_PATCH", execute(bad).get("code").getAsString());
    bad.remove("preview");
    bad.remove("baseRevision");
    assertEquals("INVALID_PATCH", execute(bad).get("code").getAsString());
    assertEquals(original, ModelRegistry.resolve(id));
    assertSame(solved, ModelRegistry.solvedProcess(id));
    assertEquals(2, execute(edit(id, 1200)).get("revision").getAsInt());
  }

  /** Area selection is explicit and preserves E300 bindings and the other area. */
  @Test
  void patchScopesEditsToAreaAndOwner() {
    String area = "{\"fluid\":{\"e300FilePath\":\"field.e300\"},\"process\":[{\"name\":\"feed\",\"type\":\"Stream\","
        + "\"properties\":{\"flowRate\":[1000,\"kg/hr\"]}}]}";
    String id = registerEditable("{\"areas\":{\"north\":" + area + ",\"south\":" + area + "}}");
    JsonObject request = edit(id, 800);
    assertEquals("INVALID_PATCH", execute(request).get("code").getAsString());
    request.getAsJsonArray("changes").get(0).getAsJsonObject().addProperty("area", "north");
    McpRequestContext
        .set(McpRequestContext.Principal.ofClaims("other", "tenant-b", Collections.<String>emptySet(), null));
    assertEquals("error", execute(request).get("status").getAsString());
    McpRequestContext.clear();
    assertEquals(2, execute(request).get("revision").getAsInt());
    JsonObject areas = JsonParser.parseString(ModelRegistry.resolve(id)).getAsJsonObject().getAsJsonObject("areas");
    assertEquals(JsonParser.parseString(area), areas.get("south"));
    assertEquals("field.e300",
        areas.getAsJsonObject("north").getAsJsonObject("fluid").get("e300FilePath").getAsString());
  }

  /**
   * Only one writer may consume the same revision.
   *
   * @throws Exception if an asynchronous command fails
   */
  @Test
  void concurrentPatchesHaveOneWinner() throws Exception {
    String id = editableModel();
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Callable<String> writer = () -> execute(edit(id, 1100)).get("status").getAsString();
      Future<String> first = pool.submit(writer);
      Future<String> second = pool.submit(writer);
      assertNotEquals(first.get(), second.get());
      assertEquals("REVISION_CONFLICT", execute(edit(id, 1300)).get("code").getAsString());
    } finally {
      pool.shutdownNow();
    }
  }

  /** Valid settings commit together, preserve connections and prevent stale content reuse. */
  @Test
  void patchOperatingTrainInOneRevision() {
    String source = "{\"process\":["
        + "{\"name\":\"feed\",\"type\":\"Stream\",\"properties\":{\"flowRate\":[1000,\"kg/hr\"]}},"
        + "{\"name\":\"K\",\"type\":\"Compressor\",\"inlet\":\"feed\",\"properties\":{\"outletPressure\":[60,\"bara\"],"
        + "\"isentropicEfficiency\":0.75}},{\"name\":\"cooler\",\"type\":\"Cooler\",\"inlet\":\"K.out\","
        + "\"properties\":{\"outletTemperature\":[310,\"K\"]}}]}";
    String id = registerEditable(source);
    JsonObject request = edit(id, 1200);
    request.getAsJsonArray("changes")
        .add(JsonParser.parseString("{\"unit\":\"K\",\"property\":\"outletPressure\",\"value\":[65,\"bara\"]}"));
    request.getAsJsonArray("changes")
        .add(JsonParser.parseString("{\"unit\":\"K\",\"property\":\"isentropicEfficiency\",\"value\":0.8}"));
    request.getAsJsonArray("changes")
        .add(JsonParser.parseString("{\"unit\":\"cooler\",\"property\":\"outletTemperature\",\"value\":[305,\"K\"]}"));
    JsonObject response = execute(request);
    assertEquals(2, response.get("revision").getAsInt());
    assertEquals(4, response.getAsJsonArray("changes").size());
    JsonObject cooler = JsonParser.parseString(ModelRegistry.resolve(id)).getAsJsonObject().getAsJsonArray("process")
        .get(2).getAsJsonObject();
    assertEquals("K.out", cooler.get("inlet").getAsString());
    assertEquals(305, cooler.getAsJsonObject("properties").getAsJsonArray("outletTemperature").get(0).getAsInt());
    JsonObject again = new JsonObject();
    again.addProperty("action", "register");
    again.add("processJson", JsonParser.parseString(source));
    assertEquals("MODEL_CONTENT_CONFLICT", execute(again).get("code").getAsString());
  }

  /** Unsupported changes cannot reinterpret a fluid, unit of measure or model scope. */
  @Test
  void rejectFluidEditsAndUnitConversions() {
    String id = registerEditable("{\"process\":[{\"name\":\"feed\",\"type\":\"Stream\","
        + "\"properties\":{\"temperature\":[300,\"K\"],\"composition\":{\"methane\":1}}}]}");
    String original = ModelRegistry.resolve(id);
    for (String property : new String[] {"temperature", "composition", "e300FilePath"}) {
      JsonObject request = edit(id, 1000);
      JsonObject change = request.getAsJsonArray("changes").get(0).getAsJsonObject();
      change.addProperty("property", property);
      change.add("value", JsonParser.parseString("[25,\"C\"]"));
      assertEquals("INVALID_PATCH", execute(request).get("code").getAsString());
    }
    assertEquals(original, ModelRegistry.resolve(id));
  }

  /**
   * Reads a comparison or forks an earlier operating point through the public command.
   *
   * @param action compare or clone
   * @param id owner-scoped model
   * @param revision requested starting point
   * @return registry response
   */
  private JsonObject historical(String action, String id, int revision) {
    JsonObject request = new JsonObject();
    request.addProperty("action", action);
    request.addProperty("modelId", id);
    request.addProperty("fromRevision", revision);
    return execute(request);
  }

  /** Repeated targets coalesce, unchanged values disappear and a clone has its own solution cache. */
  @Test
  void compareAndCloneOperatingPoints() {
    String id = editableModel();
    assertEquals(2, execute(edit(id, 1250)).get("revision").getAsInt());
    JsonObject request = edit(id, 1400);
    request.addProperty("baseRevision", 2);
    assertEquals(3, execute(request).get("revision").getAsInt());
    ProcessSystem source = ModelRegistry.solvedProcess(id);
    JsonObject diff = historical("compare", id, 1);
    assertEquals("success", diff.get("status").getAsString(), diff.toString());
    assertEquals(3, diff.get("revision").getAsInt());
    assertEquals(1, diff.getAsJsonArray("changes").size());
    JsonObject change = diff.getAsJsonArray("changes").get(0).getAsJsonObject();
    assertEquals(1000, change.getAsJsonArray("before").get(0).getAsInt());
    assertEquals(1400, change.getAsJsonArray("after").get(0).getAsInt());
    assertEquals(0, historical("compare", id, 3).getAsJsonArray("changes").size());
    JsonObject branch = historical("clone", id, 2);
    String other = branch.get("modelId").getAsString();
    assertNotEquals(id, other);
    assertEquals(1, branch.get("revision").getAsInt());
    assertEquals(1250, ModelRegistry.solvedProcess(other).getUnit("feed").getFluid().getFlowRate("kg/hr"), 1e-6);
    assertEquals(2, execute(edit(other, 500)).get("revision").getAsInt());
    assertSame(source, ModelRegistry.solvedProcess(id));
    assertEquals(1400, source.getUnit("feed").getFluid().getFlowRate("kg/hr"), 1e-6);
    request.addProperty("baseRevision", 3);
    request.getAsJsonArray("changes").get(0).getAsJsonObject().getAsJsonArray("value").set(0,
        JsonParser.parseString("1000"));
    assertEquals(4, execute(request).get("revision").getAsInt());
    assertEquals(0, historical("compare", id, 1).getAsJsonArray("changes").size());
  }

  /** Expiration, preview, full replacement and invalid requests must never yield partial history. */
  @Test
  void boundedOperatingHistory() {
    String id = editableModel();
    for (int i = 1; i <= 17; i++) {
      JsonObject request = edit(id, 1000 + i);
      request.addProperty("baseRevision", i);
      assertEquals(i + 1, execute(request).get("revision").getAsInt());
    }
    assertEquals("REVISION_UNAVAILABLE", historical("compare", id, 1).get("code").getAsString());
    assertEquals("REVISION_UNAVAILABLE", historical("clone", id, 19).get("code").getAsString());
    assertEquals("INVALID_REVISION", historical("compare", id, 0).get("code").getAsString());
    JsonObject preview = edit(id, 1300);
    preview.addProperty("baseRevision", 18);
    preview.addProperty("preview", true);
    assertEquals(2, execute(preview).get("earliestRevision").getAsInt());
    assertEquals(2, historical("compare", id, 2).get("earliestRevision").getAsInt());
    JsonObject revise = new JsonObject();
    revise.addProperty("action", "revise");
    revise.addProperty("modelId", id);
    revise.addProperty("processJson", PROCESS_JSON);
    assertEquals(19, execute(revise).get("earliestRevision").getAsInt());
    assertEquals("REVISION_UNAVAILABLE", historical("clone", id, 18).get("code").getAsString());
    assertEquals("success", historical("clone", id, 19).get("status").getAsString());
  }

  /** Snapshot comparisons and clones honor owner isolation even within one tenant. */
  @Test
  void historyIsOwnerScoped() {
    McpRequestContext
        .set(McpRequestContext.Principal.ofClaims("alice", "shared", Collections.<String>emptySet(), null));
    String id = editableModel();
    execute(edit(id, 1250));
    McpRequestContext.set(McpRequestContext.Principal.ofClaims("bob", "shared", Collections.<String>emptySet(), null));
    for (String action : new String[] {"compare", "clone"}) {
      JsonObject denied = historical(action, id, 1);
      assertEquals("error", denied.get("status").getAsString());
      assertTrue(!denied.has("changes"));
    }
  }

  /** An area-qualified clone must preserve the E300 asset reference without returning it in the diff. */
  @Test
  void areaHistoryRetainsFluidReferences() {
    String area = "{\"fluid\":{\"e300FilePath\":\"private.e300\"},\"process\":[{\"name\":\"feed\",\"type\":\"Stream\","
        + "\"properties\":{\"flowRate\":[1000,\"kg/hr\"]}}]}";
    String id = registerEditable("{\"areas\":{\"a\":" + area + ",\"b\":" + area + "}}");
    JsonObject request = edit(id, 800);
    JsonObject first = request.getAsJsonArray("changes").get(0).getAsJsonObject();
    first.addProperty("area", "a");
    JsonObject second = first.deepCopy();
    second.addProperty("area", "b");
    request.getAsJsonArray("changes").add(second);
    assertEquals(2, execute(request).get("revision").getAsInt());
    JsonObject diff = historical("compare", id, 1);
    assertEquals(2, diff.getAsJsonArray("changes").size());
    assertTrue(!diff.toString().contains("private.e300"));
    String other = historical("clone", id, 1).get("modelId").getAsString();
    JsonObject areas = JsonParser.parseString(ModelRegistry.resolve(other)).getAsJsonObject().getAsJsonObject("areas");
    assertEquals(JsonParser.parseString(area), areas.get("a"));
    assertEquals(JsonParser.parseString(area), areas.get("b"));
  }

  /** Quota applies to scenario handles, including clones of unchanged models. */
  @Test
  void scenarioQuotaDoesNotBlockDuplicateRegistration() {
    String id = editableModel();
    for (int i = 1; i < 100; i++) {
      assertEquals("success", historical("clone", id, 1).get("status").getAsString());
    }
    assertEquals("MODEL_LIMIT", historical("clone", id, 1).get("code").getAsString());
    assertEquals(id, editableModel());
  }

  /** Oversized receipts expire as a unit without changing the committed definition. */
  @Test
  void oversizedReceiptExpiresHistory() {
    char[] letters = new char[33000];
    java.util.Arrays.fill(letters, 'a');
    String name = new String(letters);
    String id = registerEditable("{\"process\":[{\"name\":\"" + name
        + "\",\"type\":\"Stream\",\"properties\":{\"flowRate\":[1000,\"kg/hr\"]}}]}");
    JsonObject request = edit(id, 1200);
    request.getAsJsonArray("changes").get(0).getAsJsonObject().addProperty("unit", name);
    assertEquals(2, execute(request).get("earliestRevision").getAsInt());
    assertEquals("REVISION_UNAVAILABLE", historical("clone", id, 1).get("code").getAsString());
    assertEquals("success", historical("clone", id, 2).get("status").getAsString());
  }

  /** Evict an entire previous batch when the next commit exhausts the field budget. */
  @Test
  void cumulativeFieldLimitRetainsOnlyCompleteBatches() {
    JsonObject model = new JsonObject();
    com.google.gson.JsonArray units = new com.google.gson.JsonArray();
    model.add("process", units);
    for (int i = 0; i < 100; i++) {
      units.add(JsonParser.parseString(
          "{\"type\":\"Stream\",\"name\":\"feed" + i + "\",\"properties\":{\"flowRate\":[1000,\"kg/hr\"]}}"));
    }
    String id = registerEditable(model.toString());
    JsonObject first = edit(id, 1200);
    first.getAsJsonArray("changes").get(0).getAsJsonObject().addProperty("unit", "feed0");
    execute(first);
    JsonObject batch = edit(id, 800);
    batch.addProperty("baseRevision", 2);
    batch.getAsJsonArray("changes").remove(0);
    for (int i = 0; i < 100; i++) {
      JsonObject item = edit(id, 800).getAsJsonArray("changes").get(0).getAsJsonObject();
      item.addProperty("unit", "feed" + i);
      batch.getAsJsonArray("changes").add(item);
    }
    assertEquals(2, execute(batch).get("earliestRevision").getAsInt());
    assertEquals("REVISION_UNAVAILABLE", historical("compare", id, 1).get("code").getAsString());
    assertEquals(100, historical("compare", id, 2).getAsJsonArray("changes").size());
    String restored = historical("clone", id, 2).get("modelId").getAsString();
    JsonObject feed = JsonParser.parseString(ModelRegistry.resolve(restored)).getAsJsonObject()
        .getAsJsonArray("process").get(0).getAsJsonObject();
    assertEquals(1200, feed.getAsJsonObject("properties").getAsJsonArray("flowRate").get(0).getAsInt());
  }

  /**
   * Builds an export request for a current snapshot.
   *
   * @param id model handle
   * @return first page request
   */
  private JsonObject exportRequest(String id) {
    JsonObject request = new JsonObject();
    request.addProperty("action", "export");
    request.addProperty("modelId", id);
    request.addProperty("baseRevision", 1);
    return request;
  }

  /** Preserve exact text, including numeric spelling, whitespace, Unicode and external references. */
  @Test
  void definitionSurvivesPagedTransfer() {
    String definition = " {\"areas\":{\"Å😀\":{\"fluid\":{\"e300FilePath\":\"field.e300\"},"
        + "\"process\":[],\"value\":1.000e-9,\"optional\":null}}}\r\n";
    JsonObject input = new JsonObject();
    input.addProperty("action", "register");
    input.addProperty("processJson", definition);
    String id = execute(input).get("modelId").getAsString();
    JsonObject request = exportRequest(id);
    int split = definition.indexOf("😀") + 1;
    request.addProperty("maxChars", split);
    JsonObject page = execute(request);
    assertEquals(split - 1, page.get("nextOffset").getAsInt());
    String digest = page.get("definitionSha256").getAsString();
    assertEquals(id, "model_" + digest.substring(0, 16));
    request.addProperty("definitionSha256", digest);
    request.addProperty("offset", split);
    assertEquals("INVALID_EXPORT", execute(request).get("code").getAsString());
    StringBuilder restored = new StringBuilder();
    while (true) {
      assertEquals(restored.length(), page.get("offset").getAsInt());
      assertEquals(definition.length(), page.get("totalChars").getAsInt());
      assertEquals(digest, page.get("definitionSha256").getAsString());
      String chunk = page.get("chunk").getAsString();
      assertTrue(chunk.length() > 0 && chunk.length() <= split);
      restored.append(chunk);
      assertEquals(restored.length(), page.get("nextOffset").getAsInt());
      if (page.get("complete").getAsBoolean()) {
        break;
      }
      request.add("offset", page.get("nextOffset"));
      page = execute(request);
    }
    assertEquals(definition, restored.toString());
    ModelRegistry.resetForTests();
    input.addProperty("definitionSha256", digest);
    input.addProperty("processJson", restored.toString().trim());
    assertEquals("DEFINITION_MISMATCH", execute(input).get("code").getAsString());
    input.add("processJson", JsonParser.parseString(definition));
    assertEquals("DEFINITION_MISMATCH", execute(input).get("code").getAsString());
    assertThrows(IllegalArgumentException.class, () -> ModelRegistry.resolve(id));
    input.addProperty("processJson", restored.toString());
    assertEquals(id, execute(input).get("modelId").getAsString());
    assertEquals(definition, ModelRegistry.resolve(id));
  }

  /** Do not mix snapshots or accept a stale checksum after a patch. */
  @Test
  void transferPinsDefinitionAndRevision() {
    String id = editableModel();
    JsonObject request = exportRequest(id);
    request.addProperty("maxChars", 10);
    JsonObject page = execute(request);
    request.add("offset", page.get("nextOffset"));
    assertEquals("DEFINITION_MISMATCH", execute(request).get("code").getAsString());
    request.add("definitionSha256", page.get("definitionSha256"));
    assertEquals("success", execute(request).get("status").getAsString());
    execute(edit(id, 1250));
    assertEquals("REVISION_CONFLICT", execute(request).get("code").getAsString());
    request.addProperty("baseRevision", 2);
    assertEquals("DEFINITION_MISMATCH", execute(request).get("code").getAsString());
    request.remove("offset");
    request.remove("definitionSha256");
    assertNotEquals(page.get("definitionSha256"), execute(request).get("definitionSha256"));
  }

  /** Invalid limits, typos and cross-owner handles must never expose partial contents. */
  @Test
  void exportRejectsInvalidPagesAndForeignModels() {
    McpRequestContext
        .set(McpRequestContext.Principal.ofClaims("alice", "shared", Collections.<String>emptySet(), null));
    String id = editableModel();
    for (String option : new String[] {"\"offset\":-1", "\"offset\":2147483648", "\"maxChars\":1", "\"maxChars\":16385",
        "\"maxChars\":null", "\"maxChars\":2.1", "\"maxChars\":\"2\"", "\"offSet\":1", "\"baseRevision\":0",
        "\"baseRevision\":true"}) {
      JsonObject request = exportRequest(id);
      JsonParser.parseString("{" + option + "}").getAsJsonObject().entrySet()
          .forEach(entry -> request.add(entry.getKey(), entry.getValue()));
      JsonObject rejected = execute(request);
      assertEquals("INVALID_EXPORT", rejected.get("code").getAsString(), option);
      assertTrue(!rejected.has("chunk"));
    }
    JsonObject missing = exportRequest(id);
    missing.remove("baseRevision");
    assertEquals("INVALID_EXPORT", execute(missing).get("code").getAsString());
    McpRequestContext.set(McpRequestContext.Principal.ofClaims("bob", "shared", Collections.<String>emptySet(), null));
    JsonObject denied = execute(exportRequest(id));
    assertEquals("UNKNOWN_MODEL", denied.get("code").getAsString());
    assertTrue(!denied.has("chunk") && !denied.has("definitionSha256"));
  }

  /** An unpaired surrogate cannot be replaced by a question mark when hashing an import. */
  @Test
  void transferRejectsInvalidUnicode() {
    JsonObject input = new JsonObject();
    input.addProperty("action", "register");
    input.addProperty("processJson", "{\"process\":[],\"name\":\"?\"}");
    String id = execute(input).get("modelId").getAsString();
    input.add("definitionSha256", execute(exportRequest(id)).get("definitionSha256"));
    ModelRegistry.resetForTests();
    input.addProperty("processJson", "{\"process\":[],\"name\":\"" + (char) 0xd800 + "\"}");
    assertEquals("error", execute(input).get("status").getAsString());
    assertThrows(IllegalArgumentException.class, () -> ModelRegistry.resolve(id));
  }

  /**
   * Starts with an exported definition, then clears the source registry to simulate a fresh destination.
   *
   * @return first page for a two-part transfer
   */
  private JsonObject importPage() {
    JsonObject input = new JsonObject();
    input.addProperty("action", "register");
    input.addProperty("processJson", PROCESS_JSON);
    String id = execute(input).get("modelId").getAsString();
    JsonObject exported = execute(exportRequest(id));
    ModelRegistry.resetForTests();
    JsonObject page = new JsonObject();
    page.addProperty("action", "import");
    page.addProperty("offset", 0);
    page.addProperty("chunk", PROCESS_JSON.substring(0, 12));
    page.add("definitionSha256", exported.get("definitionSha256"));
    page.add("totalChars", exported.get("totalChars"));
    return page;
  }

  /**
   * Prepares the last page of a two-part transfer.
   *
   * @param first initial request
   * @param receipt acknowledgement
   * @return last page
   */
  private JsonObject continuation(JsonObject first, JsonObject receipt) {
    JsonObject page = first.deepCopy();
    page.add("uploadId", receipt.get("uploadId"));
    page.add("offset", receipt.get("nextOffset"));
    page.addProperty("chunk", PROCESS_JSON.substring(12));
    return page;
  }

  /** Partial bytes never enter the model namespace. Only the terminal page can issue a handle. */
  @Test
  void importsOnlyContiguousVerifiedText() {
    JsonObject first = importPage();
    String id = "model_" + first.get("definitionSha256").getAsString().substring(0, 16);
    JsonObject receipt = execute(first);
    assertEquals("success", receipt.get("status").getAsString());
    assertTrue(!receipt.has("modelId") && !receipt.has("chunk") && !receipt.get("complete").getAsBoolean());
    assertEquals(12, receipt.get("nextOffset").getAsInt());
    assertThrows(IllegalArgumentException.class, () -> ModelRegistry.resolve(id));
    JsonObject last = continuation(first, receipt);
    for (String key : new String[] {"offset", "totalChars", "definitionSha256"}) {
      JsonObject changed = last.deepCopy();
      changed.addProperty(key, 13);
      assertEquals("error", execute(changed).get("status").getAsString());
    }
    assertThrows(IllegalArgumentException.class, () -> ModelRegistry.resolve(id));
    JsonObject loaded = execute(last);
    assertEquals("import", loaded.get("action").getAsString());
    assertEquals(id, loaded.get("modelId").getAsString());
    assertTrue(loaded.get("complete").getAsBoolean());
    assertEquals(PROCESS_JSON, ModelRegistry.resolve(id));
    assertEquals("UNKNOWN_UPLOAD", execute(last).get("code").getAsString());
    JsonObject whole = first.deepCopy();
    whole.addProperty("chunk", PROCESS_JSON);
    assertEquals(id, execute(whole).get("modelId").getAsString());
  }

  /** A corrupted last chunk must discard the upload and leave no visible model. */
  @Test
  void failedImportIsDiscarded() {
    JsonObject first = importPage();
    JsonObject last = continuation(first, execute(first));
    last.addProperty("chunk", PROCESS_JSON.substring(12).replace("methane", "METHANE"));
    assertEquals("DEFINITION_MISMATCH", execute(last).get("code").getAsString());
    assertEquals("UNKNOWN_UPLOAD", execute(last).get("code").getAsString());
    String id = "model_" + first.get("definitionSha256").getAsString().substring(0, 16);
    assertThrows(IllegalArgumentException.class, () -> ModelRegistry.resolve(id));
  }

  /** Reject malformed input before it consumes a slot. Abandoned uploads have a hard per-owner limit. */
  @Test
  void importLimitsAndCancellation() {
    JsonObject first = importPage();
    for (String key : new String[] {"offset", "totalChars", "chunk", "definitionSha256"}) {
      JsonObject bad = first.deepCopy();
      bad.remove(key);
      assertEquals("INVALID_IMPORT", execute(bad).get("code").getAsString());
    }
    JsonObject wrong = first.deepCopy();
    wrong.addProperty("totalChars", 2097153);
    assertEquals("INVALID_IMPORT", execute(wrong).get("code").getAsString());
    wrong = first.deepCopy();
    wrong.addProperty("chunk", String.valueOf((char) 0xd800));
    assertEquals("INVALID_IMPORT", execute(wrong).get("code").getAsString());
    wrong.addProperty("chunk", new String(new char[16385]));
    assertEquals("INVALID_IMPORT", execute(wrong).get("code").getAsString());
    wrong = first.deepCopy();
    wrong.addProperty("path", "/hidden");
    assertEquals("INVALID_IMPORT", execute(wrong).get("code").getAsString());
    JsonObject one = execute(first);
    assertTrue(execute(first).has("uploadId"));
    assertEquals("UPLOAD_LIMIT", execute(first).get("code").getAsString());
    JsonObject cancel = new JsonObject();
    cancel.addProperty("action", "cancelImport");
    cancel.add("uploadId", one.get("uploadId"));
    assertEquals("success", execute(cancel).get("status").getAsString());
    assertEquals("UNKNOWN_UPLOAD", execute(cancel).get("code").getAsString());
    assertEquals("UNKNOWN_UPLOAD", execute(continuation(first, one)).get("code").getAsString());
    assertTrue(execute(first).has("uploadId"));
  }

  /** A valid token alone cannot grant a different subject or tenant access. */
  @Test
  void importIsOwnerAndTenantScoped() {
    McpRequestContext.Principal alice = McpRequestContext.Principal.ofClaims("alice", "one",
        Collections.<String>emptySet(), null);
    McpRequestContext.set(alice);
    JsonObject first = importPage();
    JsonObject last = continuation(first, execute(first));
    JsonObject cancel = new JsonObject();
    cancel.addProperty("action", "cancelImport");
    cancel.add("uploadId", last.get("uploadId"));
    for (String[] identity : new String[][] {{"bob", "one"}, {"alice", "two"}}) {
      McpRequestContext
          .set(McpRequestContext.Principal.ofClaims(identity[0], identity[1], Collections.<String>emptySet(), null));
      assertEquals("UNKNOWN_UPLOAD", execute(last).get("code").getAsString());
      assertEquals("UNKNOWN_UPLOAD", execute(cancel).get("code").getAsString());
    }
    McpRequestContext.set(alice);
    assertEquals("success", execute(last).get("status").getAsString());
  }

  /**
   * Racing final pages must consume the upload once.
   *
   * @throws Exception if either worker fails
   */
  @Test
  void concurrentImportCompletion() throws Exception {
    JsonObject first = importPage();
    JsonObject last = continuation(first, execute(first));
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Callable<JsonObject> task = () -> execute(last);
      Future<JsonObject> left = pool.submit(task);
      Future<JsonObject> right = pool.submit(task);
      JsonObject a = left.get();
      JsonObject b = right.get();
      assertNotEquals(a.has("modelId"), b.has("modelId"));
      assertEquals("UNKNOWN_UPLOAD", (a.has("modelId") ? b : a).get("code").getAsString());
    } finally {
      pool.shutdownNow();
    }
  }

  /** Advancing the monotonic clock reclaims abandoned slots without sleeping. */
  @Test
  void importExpiry() {
    JsonObject first = importPage();
    JsonObject last = continuation(first, execute(first));
    ModelImportBuffer.expire(System.nanoTime() + java.util.concurrent.TimeUnit.MINUTES.toNanos(10));
    assertEquals("UNKNOWN_UPLOAD", execute(last).get("code").getAsString());
    assertTrue(execute(first).has("uploadId"));
    assertTrue(execute(first).has("uploadId"));
  }

  /** A revised handle must never be overwritten by a transfer, even if its original digest matches. */
  @Test
  void importHonorsExistingRevisions() {
    JsonObject page = importPage();
    page.addProperty("chunk", PROCESS_JSON);
    JsonObject created = execute(page);
    JsonObject revise = new JsonObject();
    revise.addProperty("action", "revise");
    revise.add("modelId", created.get("modelId"));
    revise.addProperty("processJson", PROCESS_JSON.replace("1000.0", "1500.0"));
    assertEquals(2, execute(revise).get("revision").getAsInt());
    assertEquals("MODEL_CONTENT_CONFLICT", execute(page).get("code").getAsString());
    revise.addProperty("processJson", PROCESS_JSON);
    assertEquals(3, execute(revise).get("revision").getAsInt());
    JsonObject restored = execute(page);
    assertEquals(3, restored.get("revision").getAsInt());
    assertEquals(page.get("definitionSha256"), restored.get("definitionSha256"));
  }

  /** Neither switching subjects nor moving to another tenant can bypass the server-wide staging cap. */
  @Test
  void stagingLimitsAcrossOwners() {
    JsonObject first = importPage();
    for (int tenant = 0; tenant < 2; tenant++) {
      for (int owner = 0; owner < 5; owner++) {
        McpRequestContext.set(McpRequestContext.Principal.ofClaims("owner" + owner, "tenant" + tenant,
            Collections.<String>emptySet(), null));
        JsonObject response = execute(first);
        if (owner < 4) {
          assertTrue(response.has("uploadId"));
        } else {
          assertEquals("UPLOAD_LIMIT", response.get("code").getAsString());
        }
      }
    }
    McpRequestContext.clear();
    assertEquals("UPLOAD_LIMIT", execute(first).get("code").getAsString());
  }

  /** An audit hint is not an authentication boundary. */
  @Test
  void samePrefixCredentialsAndDifferentIssuersCannotShareModels() {
    McpRequestContext.set(McpRequestContext.Principal.ofApiKey("shared01-first"));
    String id = editableModel();
    McpRequestContext.set(McpRequestContext.Principal.ofApiKey("shared01-second"));
    assertThrows(IllegalArgumentException.class, () -> ModelRegistry.resolve(id));
    assertEquals(id, editableModel());
    McpRequestContext.set(McpRequestContext.Principal.ofClaims("alice", "t", Collections.<String>emptySet(), "a"));
    editableModel();
    McpRequestContext.set(McpRequestContext.Principal.ofClaims("alice", "t", Collections.<String>emptySet(), "b"));
    assertThrows(IllegalArgumentException.class, () -> ModelRegistry.resolve(id));
  }

  /**
   * Creates the first immutable project revision or appends to a known project.
   *
   * @param id working handle
   * @param revision working revision
   * @param project previous save receipt or null
   * @return save command
   */
  private JsonObject projectSave(String id, int revision, JsonObject project) {
    JsonObject request = exportRequest(id);
    request.addProperty("action", "saveProject");
    request.addProperty("baseRevision", revision);
    if (project != null) {
      request.add("projectId", project.get("projectId"));
      request.add("projectRevision", project.get("projectRevision"));
    }
    return request;
  }

  /**
   * Opens an exact project revision.
   *
   * @param receipt project metadata
   * @return open command
   */
  private JsonObject projectOpen(JsonObject receipt) {
    JsonObject request = new JsonObject();
    request.addProperty("action", "openProject");
    request.add("projectId", receipt.get("projectId"));
    request.add("projectRevision", receipt.get("projectRevision"));
    return request;
  }

  /**
   * Checks working and durable version fences, independent reopens and stable native flow after trusted reload.
   *
   * @param directory isolated private directory
   */
  @Test
  void projectRevisionsSurviveRestart(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) {
    try (ProjectSettings settings = new ProjectSettings()) {
      settings.enableProjectStorage(directory);
      McpRequestContext.set(McpRequestContext.Principal.ofApiKey("shared01-first"));
      String id = editableModel();
      String original = ModelRegistry.resolve(id);
      JsonObject first = execute(projectSave(id, 1, null));
      assertEquals("success", first.get("status").getAsString(), first.toString());
      assertEquals(1, first.get("projectRevision").getAsInt());
      execute(edit(id, 1250));
      assertEquals("REVISION_CONFLICT", execute(projectSave(id, 1, first)).get("code").getAsString());
      JsonObject second = execute(projectSave(id, 2, first));
      assertEquals(2, second.get("projectRevision").getAsInt());
      assertEquals("PROJECT_CONFLICT", execute(projectSave(id, 2, first)).get("code").getAsString());
      ModelRegistry.resetForTests();
      McpRequestContext.set(McpRequestContext.Principal.ofApiKey("shared01-second"));
      assertEquals("UNKNOWN_PROJECT", execute(projectOpen(first)).get("code").getAsString());
      JsonObject list = new JsonObject();
      list.addProperty("action", "listProjects");
      assertEquals(0, execute(list).get("count").getAsInt());
      McpRequestContext.set(McpRequestContext.Principal.ofApiKey("shared01-first"));
      assertEquals(second.get("projectRevision"),
          execute(list).getAsJsonArray("projects").get(0).getAsJsonObject().get("projectRevision"));
      String baseline = execute(projectOpen(first)).get("modelId").getAsString();
      assertEquals(original, ModelRegistry.resolve(baseline));
      String revised = execute(projectOpen(second)).get("modelId").getAsString();
      assertNotEquals(baseline, revised);
      ProcessSystem process = ModelRegistry.solvedProcess(revised);
      assertEquals(1250.0, process.getUnit("feed").getFluid().getFlowRate("kg/hr"), 1e-6);
      String archive = directory.resolve("trusted.neqsim").toString();
      assertTrue(process.saveToNeqsim(archive));
      ProcessSystem restored = ProcessSystem.loadFromNeqsim(archive);
      assertEquals(1250.0, restored.getUnit("feed").getFluid().getFlowRate("kg/hr"), 1e-6);
      execute(edit(baseline, 800));
      String again = execute(projectOpen(first)).get("modelId").getAsString();
      assertEquals(original, ModelRegistry.resolve(again));
    }
  }

  /** Temporary operator settings for tests. Always restore the original environment. */
  private static final class ProjectSettings implements AutoCloseable {
    /** Prior directory. */
    private final String directory = System.getProperty("neqsim.mcp.projectDirectory");
    /** Prior desktop opt-in. */
    private final String anonymous = System.getProperty("neqsim.mcp.allowAnonymousProjects");

    /**
     * Enables isolated project storage for authenticated callers only.
     *
     * @param path test directory
     */
    private void enableProjectStorage(java.nio.file.Path path) {
      System.setProperty("neqsim.mcp.projectDirectory", path.toString());
      System.setProperty("neqsim.mcp.allowAnonymousProjects", "false");
    }

    /** Restores both properties after the test. */
    @Override
    public void close() {
      restore("neqsim.mcp.projectDirectory", directory);
      restore("neqsim.mcp.allowAnonymousProjects", anonymous);
    }

    /**
     * Restores an optional property.
     *
     * @param key property name
     * @param value prior value
     */
    private static void restore(String key, String value) {
      if (value == null) {
        System.clearProperty(key);
      } else {
        System.setProperty(key, value);
      }
    }
  }

  /**
   * Explicit configuration is required. Never touch a deck or accept a caller-supplied storage path.
   *
   * @param directory isolated private directory
   */
  @Test
  void projectOptInAndAssets(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) {
    try (ProjectSettings settings = new ProjectSettings()) {
      settings.enableProjectStorage(directory);
      JsonObject list = new JsonObject();
      list.addProperty("action", "listProjects");
      assertEquals("PROJECTS_DISABLED", execute(list).get("code").getAsString());
      McpRequestContext.set(McpRequestContext.Principal.ofApiKey("desktop-user"));
      System.clearProperty("neqsim.mcp.projectDirectory");
      assertEquals("PROJECTS_DISABLED", execute(list).get("code").getAsString());
      System.setProperty("neqsim.mcp.projectDirectory", directory.toString());
      JsonObject save = projectSave(editableModel(), 1, null);
      save.addProperty("path", "../outside.neqsim");
      assertEquals("INVALID_PROJECT", execute(save).get("code").getAsString());
      String model = registerEditable(
          "{\"areas\":{\"plant\":{\"process\":[],\"fluids\":{\"oil\":" + "{\"e300FilePath\":\"missing.e300\"}}}}}");
      JsonObject error = execute(projectSave(model, 1, null));
      assertEquals("EXTERNAL_ASSET_REQUIRED", error.get("code").getAsString());
      assertTrue(!error.toString().contains("missing.e300"));
      assertEquals(0, execute(list).get("count").getAsInt());

      String definition = "{\"fluid\":{\"e300\":{\"text\":\"METRIC\\n\",\"sha256\":\""
          + ModelRegistry.contentHash("METRIC\n") + "\"}},\"process\":[{\"type\":\"Stream\",\"name\":\"feed\"}]}";
      String portable = registerEditable(definition);
      String registered = ModelRegistry.resolve(portable);
      JsonObject saved = execute(projectSave(portable, 1, null));
      assertEquals("success", saved.get("status").getAsString(), saved.toString());
      ModelRegistry.resetForTests();
      McpRequestContext.set(McpRequestContext.Principal.ofApiKey("desktop-user"));
      String reopened = execute(projectOpen(saved)).get("modelId").getAsString();
      assertEquals(registered, ModelRegistry.resolve(reopened));
    }
  }

  /**
   * Saves and reconstructs a multi-area definition without losing either area or its operating point.
   *
   * @param directory isolated private directory
   */
  @Test
  void multiAreaProjectAndTrustedArchive(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) {
    try (ProjectSettings settings = new ProjectSettings()) {
      settings.enableProjectStorage(directory);
      McpRequestContext.set(McpRequestContext.Principal.ofApiKey("multi-area"));
      String area = ModelRegistry.resolve(editableModel());
      String model = registerEditable(
          "{\"areas\":{\"north\":" + area + ",\"south\":" + area.replace("1000", "800") + "}}");
      JsonObject saved = execute(projectSave(model, 1, null));
      ModelRegistry.resetForTests();
      String handle = execute(projectOpen(saved)).get("modelId").getAsString();
      neqsim.process.processmodel.ProcessModel loaded = neqsim.process.processmodel.ProcessModel
          .fromJsonAndRun(ModelRegistry.resolve(handle));
      assertEquals(2, loaded.getProcessSystemNames().size());
      String filename = directory.resolve("trusted-multi.neqsim").toString();
      assertTrue(loaded.saveToNeqsim(filename));
      neqsim.process.processmodel.ProcessModel restored = neqsim.process.processmodel.ProcessModel
          .loadFromNeqsim(filename);
      for (neqsim.process.processmodel.ProcessModel result : new neqsim.process.processmodel.ProcessModel[] {loaded,
          restored}) {
        assertEquals(1000, result.get("north").getUnit("feed").getFluid().getFlowRate("kg/hr"), 1e-6);
        assertEquals(800, result.get("south").getUnit("feed").getFluid().getFlowRate("kg/hr"), 1e-6);
      }
    }
  }

  /**
   * Only one concurrent append may win. The other must not replace its snapshot.
   *
   * @param directory isolated private directory
   * @throws Exception if an append worker fails
   */
  @Test
  void projectAppendRace(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
    try (ProjectSettings settings = new ProjectSettings()) {
      settings.enableProjectStorage(directory);
      System.setProperty("neqsim.mcp.allowAnonymousProjects", "true");
      String id = editableModel();
      JsonObject request = projectSave(id, 1, execute(projectSave(id, 1, null)));
      ExecutorService pool = Executors.newFixedThreadPool(2);
      try {
        Callable<JsonObject> task = () -> execute(request);
        Future<JsonObject> left = pool.submit(task);
        Future<JsonObject> right = pool.submit(task);
        JsonObject a = left.get();
        JsonObject b = right.get();
        assertNotEquals(a.has("projectRevision"), b.has("projectRevision"));
        assertEquals("PROJECT_CONFLICT", (a.has("projectRevision") ? b : a).get("code").getAsString());
      } finally {
        pool.shutdownNow();
      }
    }
  }

  /**
   * Rejects a modified definition before issuing a handle. Quotas never evict the oldest revision.
   *
   * @param directory isolated private directory
   * @throws java.sql.SQLException if the controlled test mutation fails
   */
  @Test
  void projectQuotaAndCorruption(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
      throws java.sql.SQLException {
    try (ProjectSettings settings = new ProjectSettings()) {
      settings.enableProjectStorage(directory);
      McpRequestContext.set(McpRequestContext.Principal.ofApiKey("private-test"));
      JsonObject request = projectSave(editableModel(), 1, null);
      JsonObject first = execute(request);
      for (int i = 1; i < 32; i++) {
        assertTrue(execute(request).has("projectId"));
      }
      assertEquals("PROJECT_LIMIT", execute(request).get("code").getAsString());
      assertTrue(execute(projectOpen(first)).has("modelId"));
      try (
          java.sql.Connection conn = java.sql.DriverManager
              .getConnection("jdbc:h2:file:" + directory.resolve("models"));
          java.sql.PreparedStatement update = conn
              .prepareStatement("UPDATE model_revision_v1 SET sha256=? WHERE project_id=?")) {
        update.setString(1, "damaged");
        update.setString(2, first.get("projectId").getAsString());
        assertEquals(1, update.executeUpdate());
      }
      ModelRegistry.resetForTests();
      assertEquals("PROJECT_CORRUPT", execute(projectOpen(first)).get("code").getAsString());
      assertEquals(0,
          execute(JsonParser.parseString("{\"action\":\"list\"}").getAsJsonObject()).get("count").getAsInt());
    }
  }
}

package neqsim.mcp.runners;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Keeps MCP tool responses within a size an agent and a transport can actually handle.
 *
 * <p>
 * A full plant model produces a per-unit property report measured in megabytes. Such a response is useless to a
 * language model — it exhausts the context window before any reasoning happens — and a single multi-megabyte JSON-RPC
 * line can break the stdio transport, ending the session rather than returning an answer.
 * </p>
 *
 * <p>
 * When a response exceeds the configured limit, the bulky payload members are dropped in descending size order within
 * priority groups until the response fits. The envelope (status, tool, validation, quality gate, provenance) is never
 * dropped, and a {@code truncation} block records what was omitted and how to retrieve it selectively — normally by
 * registering the model with {@code manageModel} and drilling in through {@code listSimulationUnits} and
 * {@code getSimulationVariable}.
 * </p>
 *
 * <p>
 * The {@code getCapabilities} manifest uses discovery-specific recovery guidance and retains its implementation and
 * Phase 0 evidence inventories because those contracts have no separate selective-retrieval route.
 * </p>
 *
 * <p>
 * The limit is configurable through the {@code neqsim.mcp.maxResponseBytes} system property or the
 * {@code NEQSIM_MCP_MAX_RESPONSE_BYTES} environment variable. Set it to {@code 0} to disable trimming.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class ResponseSizeGuard {

  /** Gson mapper used to serialize responses when measuring their size. */
  private static final Gson GSON = new GsonBuilder().serializeSpecialFloatingPointValues().create();

  /**
   * Default maximum serialized response size in bytes. Both copies of the protected discovery inventories must fit
   * alongside the response envelope and truncation metadata; inventory 1.51 needs approximately 282 KiB even after all
   * optional discovery sections have been removed.
   */
  private static final int DEFAULT_MAX_BYTES = 300 * 1024;

  /** Configured maximum serialized response size in bytes; 0 disables trimming. */
  private static final int MAX_BYTES = readLimit();

  /** Envelope members that must survive trimming. */
  private static final List<String> PROTECTED_FIELDS = Collections
      .unmodifiableList(java.util.Arrays.asList("apiVersion", "status", "tool", "message", "provenance", "validation",
          "qualityGate", "warnings", "errors", "truncation"));

  /** Required discovery evidence and the compact paginated-coverage entry point. */
  private static final List<String> PROTECTED_CAPABILITY_FIELDS = Collections.unmodifiableList(
      java.util.Arrays.asList("implementationInventory", "phase0EvidenceInventory", "engineeringCoverage"));

  /**
   * Private constructor — utility class.
   */
  private ResponseSizeGuard() {
  }

  /**
   * Returns the configured response size limit.
   *
   * @return maximum serialized bytes, or 0 when trimming is disabled
   */
  public static int getMaxBytes() {
    return MAX_BYTES;
  }

  /**
   * Selects the requested inline process fields, then trims a response in place when it exceeds the configured limit.
   *
   * @param response the response object to inspect and possibly trim
   * @param toolName the MCP tool that produced the response
   * @return true when the byte limit required trimming after field selection
   */
  public static boolean enforce(JsonObject response, String toolName) {
    if (response != null && "runProcess".equals(toolName)) {
      OperatingReport.selectInlineFields(response);
    }
    if (response == null || MAX_BYTES <= 0) {
      return false;
    }
    int originalBytes = serializedSize(response);
    if (originalBytes <= MAX_BYTES) {
      return false;
    }

    if ("runBatch".equals(toolName) && response.has("results") && response.get("results").isJsonArray()) {
      return trimBatch(response, originalBytes);
    }

    JsonArray omitted = new JsonArray();
    JsonObject truncation = null;
    for (String field : trimCandidates(response, toolName)) {
      JsonElement removed = response.remove(field);
      if (removed == null) {
        continue;
      }
      JsonObject entry = new JsonObject();
      entry.addProperty("field", field);
      entry.addProperty("approximateBytes", serializedSize(removed));
      entry.addProperty("summary", describe(removed));
      omitted.add(entry);

      // Mirror the removal into the canonical data block so both views stay consistent.
      if (response.has("data") && response.get("data").isJsonObject()) {
        response.getAsJsonObject("data").remove(field);
      }

      if (truncation == null) {
        truncation = addTruncationMetadata(response, toolName, originalBytes, omitted);
      }
      if (updateReturnedBytes(response, truncation) <= MAX_BYTES) {
        break;
      }
    }

    if (omitted.size() == 0) {
      return false;
    }

    // Once every removable payload has gone, verbose omission summaries can themselves exceed the remaining
    // budget. Keep the field names, sizes and retrieval guidance, but drop optional prose before sacrificing
    // protected discovery inventories or returning an oversized response.
    for (JsonElement entry : omitted) {
      if (updateReturnedBytes(response, truncation) <= MAX_BYTES) {
        break;
      }
      entry.getAsJsonObject().remove("summary");
    }
    if (truncation != null && updateReturnedBytes(response, truncation) > MAX_BYTES) {
      // Preserve every omitted field name and the protected contracts. Per-field size estimates and explanatory
      // prose are optional; they must not make an otherwise deliverable response exceed the transport budget.
      for (JsonElement entry : omitted) {
        entry.getAsJsonObject().remove("approximateBytes");
      }
      truncation.remove("configuration");
      truncation.remove("reason");
      truncation.addProperty("howToRetrieve",
          "getCapabilities".equals(toolName) ? "Use getSchema, getExample, getBenchmarkTrust or MCP catalog resources."
              : "Use manageModel, listSimulationUnits, listUnitVariables and getSimulationVariable.");
    }
    updateReturnedBytes(response, truncation);
    return true;
  }

  /**
   * Keeps the longest in-order prefix of batch results that fits with its response metadata.
   *
   * @param response oversized runBatch response with an indexed results array
   * @param originalBytes serialized size before trimming
   * @return true after the batch response has been trimmed
   */
  private static boolean trimBatch(JsonObject response, int originalBytes) {
    JsonArray fullResults = response.getAsJsonArray("results");
    if ("success".equals(response.get("status").getAsString())) {
      response.addProperty("status", "partial");
    }
    JsonObject gate = response.getAsJsonObject("qualityGate");
    if ("passed".equals(gate.get("verdict").getAsString())) {
      gate.addProperty("verdict", "warning");
      gate.addProperty("summary", "Some batch case results exceeded the response budget");
    }

    JsonObject omission = new JsonObject();
    omission.addProperty("field", "results");
    JsonArray omitted = new JsonArray();
    omitted.add(omission);
    JsonObject truncation = addTruncationMetadata(response, "runBatch", originalBytes, omitted);
    truncation.addProperty("reason", "Batch results exceeded the configured response byte limit.");
    truncation.addProperty("howToRetrieve", "Resubmit the dropped case indices in smaller runBatch calls.");

    // Results are sequentially indexed objects. Each retained object adds more bytes than its
    // corresponding index removes from the metadata, so prefix size grows monotonically.
    int low = 0;
    int high = fullResults.size() - 1;
    int best = 0;
    while (low <= high) {
      int count = (low + high) / 2;
      setBatchPrefix(response, fullResults, omission, count);
      if (updateReturnedBytes(response, truncation) <= MAX_BYTES) {
        best = count;
        low = count + 1;
      } else {
        high = count - 1;
      }
    }
    setBatchPrefix(response, fullResults, omission, best);
    if (updateReturnedBytes(response, truncation) > MAX_BYTES) {
      // A very small configured limit may not fit the explicit index list. The omitted
      // cases are always a contiguous suffix, so give its starting index and length.
      omission.remove("droppedCaseIndices");
      omission.addProperty("firstDroppedCaseIndex", best);
      omission.addProperty("droppedCaseCount", fullResults.size() - best);
      truncation.remove("configuration");
      truncation.remove("reason");
      updateReturnedBytes(response, truncation);
    }
    return true;
  }

  /**
   * Installs a candidate batch prefix and its omitted suffix indices.
   *
   * @param response response with the existing envelope and summary
   * @param fullResults original ordered case results
   * @param omission metadata entry for omitted cases
   * @param count number of case results to retain
   */
  private static void setBatchPrefix(JsonObject response, JsonArray fullResults, JsonObject omission, int count) {
    JsonArray results = new JsonArray();
    JsonArray droppedIndices = new JsonArray();
    for (int i = 0; i < fullResults.size(); i++) {
      if (i < count) {
        results.add(fullResults.get(i));
      } else {
        droppedIndices.add(i);
      }
    }
    response.add("results", results);
    omission.addProperty("keptCases", count);
    omission.add("droppedCaseIndices", droppedIndices);
  }

  /**
   * Adds the truncation description and warning before the final response size is evaluated.
   *
   * @param response response being trimmed
   * @param toolName MCP tool that produced the response
   * @param originalBytes serialized size before trimming
   * @param omitted live array describing removed fields
   * @return the added truncation block
   */
  private static JsonObject addTruncationMetadata(JsonObject response, String toolName, int originalBytes,
      JsonArray omitted) {
    JsonObject truncation = new JsonObject();
    truncation.addProperty("truncated", true);
    truncation.addProperty("reason",
        "Response exceeded the " + MAX_BYTES + " byte limit. Large payloads exhaust an agent's context "
            + "and can break the stdio transport, so bulk detail was omitted rather than returned.");
    truncation.addProperty("originalBytes", originalBytes);
    truncation.addProperty("limitBytes", MAX_BYTES);
    truncation.add("omitted", omitted);
    truncation.addProperty("howToRetrieve", recoveryGuidance(toolName));
    truncation.addProperty("configuration",
        "Raise or disable the limit with neqsim.mcp.maxResponseBytes (0 disables trimming).");
    response.add("truncation", truncation);

    JsonArray warnings = response.has("warnings") && response.get("warnings").isJsonArray()
        ? response.getAsJsonArray("warnings")
        : new JsonArray();
    warnings.add("Response truncated for tool '" + toolName + "'. See the 'truncation' block.");
    response.add("warnings", warnings);
    return truncation;
  }

  /**
   * Records and returns the exact serialized response size, including the size field itself.
   *
   * @param response response containing the truncation block
   * @param truncation truncation block to update
   * @return exact serialized size in bytes
   */
  private static int updateReturnedBytes(JsonObject response, JsonObject truncation) {
    int previousSize = -1;
    int size = serializedSize(response);
    while (size != previousSize) {
      previousSize = size;
      truncation.addProperty("returnedBytes", size);
      size = serializedSize(response);
    }
    return size;
  }

  /**
   * Lists trimmable members by removal priority, using descending serialized size within each group.
   *
   * @param response the response object
   * @param toolName the MCP tool that produced the response
   * @return field names in removal order
   */
  private static List<String> trimCandidates(JsonObject response, String toolName) {
    boolean preferStreamTable = false;
    List<Map.Entry<String, Integer>> sized = new ArrayList<Map.Entry<String, Integer>>();
    for (Map.Entry<String, JsonElement> entry : response.entrySet()) {
      if (isProtected(entry.getKey(), toolName) || "data".equals(entry.getKey())) {
        continue;
      }
      int bytes = serializedSize(entry.getValue());
      if ("runProcess".equals(toolName) && "operatingReport".equals(entry.getKey())) {
        // ProcessRunner.ensureProcessDataBlock mirrors the table under data. If the copies alone exceed the
        // limit, keep the usual ordering so a smaller default report can still be returned.
        boolean mirrored = response.has("data") && response.get("data").isJsonObject()
            && response.getAsJsonObject("data").has("operatingReport");
        preferStreamTable = bytes <= MAX_BYTES / (mirrored ? 2 : 1);
      }
      sized.add(new java.util.AbstractMap.SimpleEntry<String, Integer>(entry.getKey(), Integer.valueOf(bytes)));
    }
    Collections.sort(sized, new Comparator<Map.Entry<String, Integer>>() {
      @Override
      public int compare(Map.Entry<String, Integer> left, Map.Entry<String, Integer> right) {
        return right.getValue().compareTo(left.getValue());
      }
    });
    List<String> names = new ArrayList<String>();
    List<String> requestedArtifacts = new ArrayList<String>();
    for (Map.Entry<String, Integer> entry : sized) {
      if (preferStreamTable && "operatingReport".equals(entry.getKey())) {
        continue;
      }
      if ("runProcess".equals(toolName) && "report".equals(entry.getKey()) && entry.getValue() > MAX_BYTES) {
        names.add(0, entry.getKey());
      } else if ("runProcess".equals(toolName)
          && ("pythonScript".equals(entry.getKey()) || "processDefinition".equals(entry.getKey()))) {
        names.add(0, entry.getKey());
      } else if ("runProcess".equals(toolName) && ("drawio".equals(entry.getKey())
          || "fullReport".equals(entry.getKey()) || (!preferStreamTable && "report".equals(entry.getKey())))) {
        requestedArtifacts.add(entry.getKey());
      } else {
        names.add(entry.getKey());
      }
    }
    // The caller opted into the operating table. Prefer it to the automatic report, while retaining the
    // existing priority for explicitly requested drawing and ZIP downloads.
    if (preferStreamTable) {
      names.add("operatingReport");
    }
    names.addAll(requestedArtifacts);
    return names;
  }

  /**
   * Returns whether a response member must survive transport trimming.
   *
   * @param fieldName response member name
   * @param toolName MCP tool that produced the response
   * @return true when the member must not be removed
   */
  private static boolean isProtected(String fieldName, String toolName) {
    return PROTECTED_FIELDS.contains(fieldName)
        || ("getCapabilities".equals(toolName) && PROTECTED_CAPABILITY_FIELDS.contains(fieldName));
  }

  /**
   * Returns selective-retrieval guidance appropriate for the response type.
   *
   * @param toolName MCP tool that produced the response
   * @return recovery guidance for omitted fields
   */
  private static String recoveryGuidance(String toolName) {
    if ("getCapabilities".equals(toolName)) {
      return "Use getSchema and getExample for focused tool contracts, getBenchmarkTrust for "
          + "tool-specific trust evidence, and MCP catalog resources for selective discovery. "
          + "The implementation and Phase 0 evidence inventories are retained in this response.";
    }
    if ("runProcess".equals(toolName)) {
      return "Check truncation.omitted. Set includeOperatingReport=true inside processJson for operatingReport.streams. "
          + "Use manageSession getValues for batches or manageModel and getSimulationVariable for individual reads. "
          + "Request includeFullReport=true separately for an offline ZIP, also subject to the budget.";
    }
    return "Register the model with manageModel(action='register'), then read only what you need via "
        + "listSimulationUnits, listUnitVariables and getSimulationVariable on the returned modelId.";
  }

  /**
   * Describes an omitted element so the agent knows what was dropped.
   *
   * @param element the omitted element
   * @return a short structural description
   */
  private static String describe(JsonElement element) {
    if (element.isJsonObject()) {
      JsonObject object = element.getAsJsonObject();
      int shown = 0;
      StringBuilder keys = new StringBuilder();
      for (String key : object.keySet()) {
        if (shown == 5) {
          keys.append(", ...");
          break;
        }
        if (shown > 0) {
          keys.append(", ");
        }
        keys.append(key);
        shown++;
      }
      return "object with " + object.size() + " entries: " + keys;
    }
    if (element.isJsonArray()) {
      return "array with " + element.getAsJsonArray().size() + " entries";
    }
    return "scalar value";
  }

  /**
   * Returns the serialized UTF-8 size of an element.
   *
   * @param element the element to measure
   * @return size in bytes
   */
  private static int serializedSize(JsonElement element) {
    return compactJson(element).getBytes(StandardCharsets.UTF_8).length;
  }

  /**
   * Encodes a payload using the same representation as the transport size check.
   *
   * @param element JSON payload
   * @return compact JSON as measured by the guard
   */
  public static String compactJson(JsonElement element) {
    return GSON.toJson(element);
  }

  /**
   * Reads the configured limit.
   *
   * @return maximum bytes, or the default when unset or unusable
   */
  private static int readLimit() {
    String raw = System.getProperty("neqsim.mcp.maxResponseBytes");
    if (raw == null || raw.trim().isEmpty()) {
      raw = System.getenv("NEQSIM_MCP_MAX_RESPONSE_BYTES");
    }
    if (raw == null || raw.trim().isEmpty()) {
      return DEFAULT_MAX_BYTES;
    }
    try {
      int parsed = Integer.parseInt(raw.trim());
      return parsed < 0 ? DEFAULT_MAX_BYTES : parsed;
    } catch (NumberFormatException e) {
      return DEFAULT_MAX_BYTES;
    }
  }
}

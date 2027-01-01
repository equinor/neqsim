package neqsim.mcp.catalog;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.runners.ComponentQuery;

/**
 * One example call for each MCP tool, read from {@code tool-examples.json}.
 *
 * <p>
 * An example is {@code {"tool": "runPVT", "arguments": {"pvtJson": {...}}, "note": "..."}}. The arguments can be sent
 * unchanged in an MCP {@code tools/call}. The note is there only when the user must know something more, such as the
 * call that comes next. In the resource, {@code {"$example": "category/name"}} stands for an example of
 * {@link ExampleCatalog}, so that a process definition is written in one place only.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class ToolExamples {
  /** Classpath location of the example-call catalog. */
  private static final String RESOURCE = "/neqsim/mcp/tool-examples.json";
  /** JSON member used to refer to an example in {@link ExampleCatalog}. */
  private static final String REFERENCE = "$example";
  /** Number of suggestions returned for an unknown tool. */
  private static final int SUGGESTIONS = 3;
  /** JSON serializer used for example calls. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
  /** Parsed example calls indexed by MCP tool name. */
  private static final JsonObject CALLS = load();
  /** MCP tool name by catalog name, for example runPVT by run_pvt. */
  private static final Map<String, String> TOOL_NAMES = toolNames();

  /**
   * Utility class.
   */
  private ToolExamples() {
  }

  /**
   * Reads the resource.
   *
   * @return example calls by MCP tool name
   */
  private static JsonObject load() {
    try (InputStream stream = ToolExamples.class.getResourceAsStream(RESOURCE)) {
      if (stream == null) {
        throw new IllegalStateException("Missing resource " + RESOURCE);
      }
      try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
        return JsonParser.parseReader(reader).getAsJsonObject();
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + RESOURCE, e);
    }
  }

  /**
   * Maps the catalog names to the MCP names.
   *
   * @return MCP tool name by catalog name
   */
  private static Map<String, String> toolNames() {
    Map<String, String> names = new LinkedHashMap<String, String>();
    for (String tool : CALLS.keySet()) {
      names.put(SchemaCatalog.normalizeToolName(tool), tool);
    }
    return Collections.unmodifiableMap(names);
  }

  /**
   * Returns the example call for a tool.
   *
   * @param toolName MCP name such as runPVT, or catalog name such as run_pvt
   * @return JSON with tool, arguments and optional note, or null for an unknown tool
   */
  static String get(String toolName) {
    String tool = TOOL_NAMES.get(SchemaCatalog.normalizeToolName(toolName));
    if (tool == null) {
      return null;
    }
    JsonObject call = CALLS.getAsJsonObject(tool);
    JsonObject example = new JsonObject();
    example.addProperty("tool", tool);
    example.add("arguments", resolve(call.get("arguments")));
    if (call.has("note")) {
      example.add("note", call.get("note"));
    }
    return GSON.toJson(example);
  }

  /**
   * Copies JSON and fills in the catalog examples it refers to.
   *
   * @param element JSON from the resource
   * @return JSON without references
   */
  private static JsonElement resolve(JsonElement element) {
    if (element.isJsonArray()) {
      JsonArray copy = new JsonArray();
      for (JsonElement item : element.getAsJsonArray()) {
        copy.add(resolve(item));
      }
      return copy;
    }
    if (!element.isJsonObject()) {
      return element;
    }
    JsonObject object = element.getAsJsonObject();
    if (object.has(REFERENCE)) {
      String reference = object.get(REFERENCE).getAsString();
      int slash = reference.indexOf('/');
      String example = ExampleCatalog.getExample(reference.substring(0, slash), reference.substring(slash + 1));
      if (example == null) {
        throw new IllegalStateException("Unknown example " + reference + " in " + RESOURCE);
      }
      return JsonParser.parseString(example);
    }
    JsonObject copy = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
      copy.add(entry.getKey(), resolve(entry.getValue()));
    }
    return copy;
  }

  /**
   * Finds the tools with the most similar names.
   *
   * @param toolName unknown tool name
   * @return MCP tool names, best match first
   */
  static List<String> closest(String toolName) {
    String wanted = SchemaCatalog.normalizeToolName(toolName == null ? "" : toolName);
    List<String> names = new ArrayList<String>(TOOL_NAMES.keySet());
    names.sort(Comparator.comparingInt((String name) -> distance(wanted, name)));
    List<String> closest = new ArrayList<String>();
    for (String name : names.subList(0, SUGGESTIONS)) {
      closest.add(TOOL_NAMES.get(name));
    }
    return closest;
  }

  /**
   * Measures the difference between two tool names. A name that contains the other one is a close match.
   *
   * @param wanted name from the user
   * @param name name of a tool
   * @return zero for equal names, larger for less similar names
   */
  private static int distance(String wanted, String name) {
    if (wanted.length() > 2 && name.contains(wanted)) {
      return 1;
    }
    return ComponentQuery.levenshteinDistance(wanted, name);
  }
}

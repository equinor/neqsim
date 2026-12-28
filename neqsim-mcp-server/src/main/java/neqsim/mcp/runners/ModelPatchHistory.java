package neqsim.mcp.runners;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * A bounded suffix of committed operating edits. Retains only compact property receipts, never prior flowsheets, E300
 * files or solved process state. Each snapshot owns an immutable list.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class ModelPatchHistory {
  /** Keep every reversible window within the patch operation's own 100-edit limit. */
  private static final int MAX_EDITS = 100;
  /** Maximum number of complete batches remembered. */
  private static final int MAX_BATCHES = 16;
  /** Bound the size of all retained compact JSON receipts per model. */
  private static final int MAX_BYTES = 32768;
  /** Oldest first. */
  private final List<Batch> batches;

  /** Starts an empty window after registration, full replacement or cloning. */
  ModelPatchHistory() {
    batches = Collections.emptyList();
  }

  /**
   * Creates a window from an isolated list of immutable batches.
   *
   * @param retained complete batches in order
   */
  private ModelPatchHistory(List<Batch> retained) {
    batches = Collections.unmodifiableList(retained);
  }

  /**
   * Appends a committed batch, discarding whole older batches as needed.
   *
   * @param changes validated operating-property receipts
   * @return new window, empty if even the newest receipt exceeds the byte budget
   */
  ModelPatchHistory append(JsonArray changes) {
    Batch latest = new Batch(changes);
    if (latest.bytes > MAX_BYTES) {
      return new ModelPatchHistory();
    }
    int count = latest.edits;
    int size = latest.bytes;
    int start = batches.size();
    while (start > 0 && batches.size() - start < MAX_BATCHES - 1) {
      Batch prior = batches.get(start - 1);
      count += prior.edits;
      size += prior.bytes;
      if (count > MAX_EDITS || size > MAX_BYTES) {
        break;
      }
      start--;
    }
    List<Batch> retained = new ArrayList<>(batches.subList(start, batches.size()));
    retained.add(latest);
    return new ModelPatchHistory(retained);
  }

  /**
   * Finds the first revision reachable without a gap.
   *
   * @param current current revision
   * @return earliest comparable revision
   */
  int earliest(int current) {
    return current - batches.size();
  }

  /**
   * Coalesces a suffix in first-edit order. A target touched repeatedly has one original value.
   *
   * @param distance number of batches back from the current revision
   * @return net differences, omitting settings that returned to their original value
   */
  JsonArray compare(int distance) {
    Map<String, JsonObject> net = new LinkedHashMap<>();
    for (Batch batch : batches.subList(batches.size() - distance, batches.size())) {
      for (JsonElement entry : JsonParser.parseString(batch.json).getAsJsonArray()) {
        JsonObject change = entry.getAsJsonObject();
        String area = change.has("area") ? change.get("area").getAsString() : "";
        String key = area + '\0' + change.get("unit").getAsString() + '\0' + change.get("property").getAsString();
        JsonObject first = net.putIfAbsent(key, change);
        if (first != null) {
          first.add("after", change.get("after"));
        }
      }
    }
    JsonArray result = new JsonArray();
    for (JsonObject change : net.values()) {
      if (!change.get("before").equals(change.get("after"))) {
        result.add(change);
      }
    }
    return result;
  }

  /**
   * Reconstructs a retained operating point through the same typed validator as an ordinary patch.
   *
   * @param current current model JSON
   * @param distance number of patches to reverse
   * @return independent definition with the earlier operating values
   */
  String restore(String current, int distance) {
    JsonArray reverse = compare(distance);
    if (reverse.size() == 0) {
      return current;
    }
    for (JsonElement item : reverse) {
      JsonObject change = item.getAsJsonObject();
      change.remove("after");
      change.add("value", change.remove("before"));
    }
    JsonObject request = new JsonObject();
    request.add("changes", reverse);
    ModelPropertyPatch candidate = new ModelPropertyPatch(current);
    candidate.apply(request);
    return candidate.serialize();
  }

  /** Immutable payload shared across successive windows. */
  private static final class Batch {
    /** The complete validated batch. */
    private final String json;
    /** Number of fields edited. */
    private final int edits;
    /** UTF-8 storage charge. */
    private final int bytes;

    /**
     * Captures a batch independently of mutable request and response objects.
     *
     * @param changes before and after values
     */
    private Batch(JsonArray changes) {
      json = changes.toString();
      edits = changes.size();
      bytes = json.getBytes(StandardCharsets.UTF_8).length;
    }
  }
}

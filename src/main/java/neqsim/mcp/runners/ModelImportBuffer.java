package neqsim.mcp.runners;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import com.google.gson.JsonObject;

/**
 * Bounded, process-local staging for exact model text. Only a complete upload reaches registration. No page is resolved
 * as a handle, parsed as a model or used to open a file.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class ModelImportBuffer {
  /** Guarded by the map's monitor. Completed buffers leave the map before validation. */
  private static final Map<String, ModelImportBuffer> ACTIVE = new HashMap<String, ModelImportBuffer>();

  /** Absolute lifetime, independent of page traffic and wall clock adjustments. */
  private static final long LIFETIME = TimeUnit.MINUTES.toNanos(10);

  /** Caller identity comes from the transport. */
  private final String tenant = McpRequestContext.current().getTenant();
  /** Subject within the tenant. */
  private final String owner = McpRequestContext.currentSubject();
  /** Start of the fixed lifetime in monotonic nanoseconds. */
  private final long started = System.nanoTime();
  /** Digest fixed on the first page. */
  private final String digest;
  /** Expected UTF-16 length. */
  private final int total;
  /** Grow with received characters instead of preallocating the declared length. */
  private final StringBuilder text = new StringBuilder();

  /**
   * Creates an upload bound to the transport identity.
   *
   * @param digest expected lowercase SHA-256
   * @param total total UTF-16 length
   */
  private ModelImportBuffer(String digest, int total) {
    this.digest = digest;
    this.total = total;
  }

  /**
   * Accepts a contiguous page or cancels an incomplete upload.
   *
   * @param input import or cancelImport arguments
   * @return an acknowledgement, registered handle or error envelope
   */
  static String receive(JsonObject input) {
    String id = string(input, "uploadId");
    if ("cancelImport".equals(string(input, "action"))) {
      return cancel(input, id);
    }
    String chunk = string(input, "chunk");
    String digest = string(input, "definitionSha256");
    int total = ModelRegistry.pageNumber(input, "totalChars", -1);
    int offset = ModelRegistry.pageNumber(input, "offset", -1);
    if (!"import".equals(string(input, "action"))
        || !Arrays.asList("action", "uploadId", "chunk", "offset", "totalChars", "definitionSha256")
            .containsAll(input.keySet())
        || !digest.matches("[0-9a-f]{64}") || total < 1 || total > 2097152 || offset < 0 || chunk.isEmpty()
        || chunk.length() > 16384 || chunk.length() > total - offset
        || !StandardCharsets.UTF_8.newEncoder().canEncode(chunk) || input.has("uploadId") != (offset > 0)
        || (offset > 0 && id.isEmpty())) {
      return ModelRegistry.errorJson("INVALID_IMPORT", "Invalid model page",
          "Send offset, totalChars (1-2097152), definitionSha256 and 1-16384 UTF-16 units. Include uploadId only after offset zero");
    }
    ModelImportBuffer buffer;
    synchronized (ACTIVE) {
      expire(System.nanoTime());
      if (offset == 0) {
        if (chunk.length() < total && atLimit()) {
          return ModelRegistry.errorJson("UPLOAD_LIMIT", "Too many incomplete imports",
              "Finish or cancel an upload, or retry after expiry");
        }
        buffer = new ModelImportBuffer(digest, total);
        if (chunk.length() < total) {
          id = UUID.randomUUID().toString();
        }
      } else {
        buffer = ACTIVE.get(id);
        if (buffer == null || !buffer.visible()) {
          return unknown();
        }
        if (offset != buffer.text.length() || total != buffer.total || !digest.equals(buffer.digest)) {
          return ModelRegistry.errorJson("IMPORT_CONFLICT", "Page does not match this upload",
              "Use the acknowledged nextOffset and unchanged totalChars and definitionSha256");
        }
      }
      buffer.text.append(chunk);
      if (buffer.text.length() < total) {
        ACTIVE.put(id, buffer);
        JsonObject receipt = new JsonObject();
        receipt.addProperty("uploadId", id);
        receipt.addProperty("nextOffset", buffer.text.length());
        receipt.addProperty("complete", false);
        return ModelRegistry.envelope("import", receipt, "Page staged. No model registered yet.");
      }
      if (offset > 0) {
        ACTIVE.remove(id);
      }
    }
    // Hash and validate outside the staging lock. Never forward user fields or return the staged text.
    JsonObject registration = new JsonObject();
    registration.addProperty("action", "import");
    registration.addProperty("definitionSha256", buffer.digest);
    registration.addProperty("processJson", buffer.text.toString());
    return ModelRegistry.register(registration);
  }

  /**
   * Reads a string without coercing numbers or arrays.
   *
   * @param input page
   * @param key field
   * @return field text or empty for absent or invalid input
   */
  private static String string(JsonObject input, String key) {
    return input.has(key) && input.get(key).isJsonPrimitive() && input.getAsJsonPrimitive(key).isString()
        ? input.get(key).getAsString()
        : "";
  }

  /**
   * Checks the identity of the active caller.
   *
   * @return true for the originating subject and tenant
   */
  private boolean visible() {
    return owner.equals(McpRequestContext.currentSubject()) && tenant.equals(McpRequestContext.current().getTenant());
  }

  /**
   * Checks capacity under the staging lock. A new upload cannot evict another owner.
   *
   * @return whether any staging limit has been reached
   */
  private static boolean atLimit() {
    int owned = 0;
    int shared = 0;
    for (ModelImportBuffer buffer : ACTIVE.values()) {
      if (buffer.visible()) {
        owned++;
      }
      if (buffer.tenant.equals(McpRequestContext.current().getTenant())) {
        shared++;
      }
    }
    return owned >= 2 || shared >= 4 || ACTIVE.size() >= 8;
  }

  /**
   * Drops a caller's partial upload.
   *
   * @param input cancellation request
   * @param id upload identifier
   * @return cancellation acknowledgement or opaque failure
   */
  private static String cancel(JsonObject input, String id) {
    synchronized (ACTIVE) {
      expire(System.nanoTime());
      ModelImportBuffer buffer = ACTIVE.get(id);
      if (input.size() != 2 || buffer == null || !buffer.visible()) {
        return unknown();
      }
      ACTIVE.remove(id);
    }
    JsonObject result = new JsonObject();
    result.addProperty("cancelled", true);
    return ModelRegistry.envelope("cancelImport", result, "Upload discarded");
  }

  /**
   * Keeps missing, expired, consumed and foreign identifiers indistinguishable.
   *
   * @return error envelope
   */
  private static String unknown() {
    return ModelRegistry.errorJson("UNKNOWN_UPLOAD", "No active upload for this caller", "Restart from offset zero");
  }

  /**
   * Reclaims expired uploads lazily, without a background thread.
   *
   * @param now monotonic time in nanoseconds
   */
  static void expire(long now) {
    synchronized (ACTIVE) {
      ACTIVE.values().removeIf(buffer -> now - buffer.started >= LIFETIME);
    }
  }

  /** Clears transient state between registry tests. */
  static void resetForTests() {
    synchronized (ACTIVE) {
      ACTIVE.clear();
    }
  }
}

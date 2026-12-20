package neqsim.process.engineering.model;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Explicit register identity for one physical asset. Occurrences describe where the asset was drawn. Bindings describe
 * which runtime objects represent it in a particular design case. Neither creates simulation equipment.
 *
 * @author NeqSim development team
 * @version 1.0
 */
public final class EngineeringAssetIdentity implements Serializable {
  private static final long serialVersionUID = 1000L;
  private final String namespace;
  private final String assetId;
  private final Map<String, Map<String, String>> occurrences;
  private final Map<String, Map<String, String>> bindings;

  /**
   * Defines a register key. Its case and punctuation are significant.
   *
   * @param namespace issuing register or source system
   * @param assetId persistent asset key in that register
   */
  public EngineeringAssetIdentity(String namespace, String assetId) {
    this.namespace = required(namespace, "namespace");
    this.assetId = required(assetId, "assetId");
    occurrences = new TreeMap<>();
    bindings = new TreeMap<>();
  }

  /**
   * Freezes the mapping once per node. Graph validation and reverse lookup can then share the immutable rows.
   *
   * @param source explicit register mapping
   */
  EngineeringAssetIdentity(EngineeringAssetIdentity source) {
    namespace = source.namespace;
    assetId = source.assetId;
    occurrences = Collections.unmodifiableMap(new TreeMap<>(source.occurrences));
    bindings = Collections.unmodifiableMap(new TreeMap<>(source.bindings));
  }

  /**
   * Records a drawing occurrence. Repeating the same occurrence is idempotent.
   *
   * @param sheetId source sheet
   * @param revision sheet revision, independent of the engineering graph revision
   * @param occurrenceId local object identifier on the sheet
   * @return this mapping
   * @throws UnsupportedOperationException if called on a stored node snapshot
   */
  public EngineeringAssetIdentity addOccurrence(String sheetId, String revision, String occurrenceId) {
    Map<String, String> item = new LinkedHashMap<>();
    item.put("sheetId", required(sheetId, "sheetId"));
    item.put("revision", required(revision, "revision"));
    item.put("occurrenceId", required(occurrenceId, "occurrenceId"));
    occurrences.put(key(item), Collections.unmodifiableMap(item));
    return this;
  }

  /**
   * Records one explicit simulation mapping. A runtime object may represent several assets and vice versa.
   *
   * @param designCaseId external case key
   * @param runtimeId case-local identifier, including the area or model path when necessary
   * @return this mapping
   * @throws UnsupportedOperationException if called on a stored node snapshot
   */
  public EngineeringAssetIdentity bind(String designCaseId, String runtimeId) {
    Map<String, String> item = new LinkedHashMap<>();
    item.put("designCaseId", required(designCaseId, "designCaseId"));
    item.put("runtimeId", required(runtimeId, "runtimeId"));
    bindings.put(key(item), Collections.unmodifiableMap(item));
    return this;
  }

  /**
   * Captures an independent mapping snapshot. A tag change leaves the node id intact.
   *
   * @param kind engineering category
   * @param tag display or register tag
   * @param label human-readable label
   * @return graph node with explicit register provenance
   */
  public EngineeringNode toNode(EngineeringNode.Kind kind, String tag, String label) {
    return new EngineeringNode(getNodeId(), kind, tag, label).addProvenance(EngineeringProvenance.forAsset(this));
  }

  /**
   * Gets the issuing register.
   *
   * @return source namespace
   */
  public String getNamespace() {
    return namespace;
  }

  /**
   * Gets the persistent key.
   *
   * @return register identifier
   */
  public String getAssetId() {
    return assetId;
  }

  /**
   * Encodes both key parts as lowercase hex. The separator cannot occur in either encoding, even after EngineeringIds
   * normalizes endpoint strings for edge ids. Tag-derived node ids remain unchanged.
   *
   * @return tag-independent graph key
   */
  public String getNodeId() {
    return "asset:" + hex(namespace) + ":" + hex(assetId);
  }

  /**
   * Gets the source locations in deterministic order.
   *
   * @return detached list of immutable occurrence records
   */
  public List<Map<String, String>> getOccurrences() {
    return new ArrayList<>(occurrences.values());
  }

  /**
   * Gets the explicit bindings in deterministic order.
   *
   * @return detached list of immutable binding records
   */
  public List<Map<String, String>> getBindings() {
    return new ArrayList<>(bindings.values());
  }

  /**
   * Rejects drawings that assign a single versioned occurrence to different assets in the same register.
   *
   * @param owners occurrence owners already observed in this graph
   */
  void checkOccurrences(Map<String, String> owners) {
    String prefix = hex(namespace) + ":";
    for (Map.Entry<String, Map<String, String>> entry : occurrences.entrySet()) {
      String previous = owners.putIfAbsent(prefix + entry.getKey(), assetId);
      if (previous != null && !previous.equals(assetId)) {
        throw new IllegalArgumentException(
            "Conflicting owners " + previous + " and " + assetId + " for " + entry.getValue() + " in " + namespace);
      }
    }
  }

  /**
   * Keeps optional register data inside the existing provenance array.
   *
   * @return fingerprinted JSON fields
   */
  Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("namespace", namespace);
    result.put("assetId", assetId);
    result.put("occurrences", getOccurrences());
    result.put("bindings", getBindings());
    return result;
  }

  /**
   * Rebuilds a snapshot through the same validation as a producer.
   *
   * @param data serialized register identity
   * @return validated identity
   */
  static EngineeringAssetIdentity read(JsonObject data) {
    EngineeringAssetIdentity result = new EngineeringAssetIdentity(field(data, "namespace"), field(data, "assetId"));
    if (data.size() != 4 || !data.has("occurrences") || !data.get("occurrences").isJsonArray() || !data.has("bindings")
        || !data.get("bindings").isJsonArray()) {
      throw new IllegalArgumentException("Expected asset identity with occurrences and bindings");
    }
    for (JsonElement element : data.getAsJsonArray("occurrences")) {
      JsonObject row = row(element, 3);
      result.addOccurrence(field(row, "sheetId"), field(row, "revision"), field(row, "occurrenceId"));
    }
    for (JsonElement element : data.getAsJsonArray("bindings")) {
      JsonObject row = row(element, 2);
      result.bind(field(row, "designCaseId"), field(row, "runtimeId"));
    }
    return result;
  }

  /**
   * Rejects malformed and unrecognized mapping records.
   *
   * @param value candidate record
   * @param size exact field count
   * @return mapping object
   */
  private static JsonObject row(JsonElement value, int size) {
    if (!value.isJsonObject() || value.getAsJsonObject().size() != size) {
      throw new IllegalArgumentException("Invalid asset identity record");
    }
    return value.getAsJsonObject();
  }

  /**
   * Keeps identifiers textual so that leading zeros survive round trips.
   *
   * @param data source object
   * @param name required field
   * @return identifier
   */
  private static String field(JsonObject data, String name) {
    JsonElement value = data.get(name);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
      throw new IllegalArgumentException("Expected string for " + name);
    }
    return value.getAsString();
  }

  /**
   * Checks identifiers before encoding to prevent replacement characters from colliding.
   *
   * @param value proposed identifier
   * @param name diagnostic field
   * @return trimmed identifier
   */
  private static String required(String value, String name) {
    if (value == null || value.trim().isEmpty() || !StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
      throw new IllegalArgumentException("Invalid " + name);
    }
    return value.trim();
  }

  /**
   * Generates a collision-free sort key from a row in declaration order.
   *
   * @param item row
   * @return deterministic key
   */
  private static String key(Map<String, String> item) {
    StringBuilder result = new StringBuilder();
    for (String value : item.values()) {
      result.append(hex(value)).append(':');
    }
    return result.toString();
  }

  /**
   * Encodes exact UTF-8 bytes independently of the default locale.
   *
   * @param value identifier
   * @return hexadecimal text
   */
  private static String hex(String value) {
    StringBuilder result = new StringBuilder();
    for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
      result.append(Character.forDigit((b >>> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
    }
    return result.toString();
  }
}

package neqsim.process.safety.release;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Immutable, supplier-neutral qualification decision for one release-model evidence manifest.
 *
 * <p>
 * Model calculations and evidence manifests cannot create a qualified decision. Qualification is
 * scoped to reviewed applicability codes and retained limitations, and requires separate
 * accountable-owner and independent-reviewer identities plus reviewed evidence references. The
 * class validates the attestation structure, not the reviewer's authority or the engineering
 * adequacy of the decision.
 */
public final class ReleaseQualificationDecision implements Serializable {
  private static final long serialVersionUID = 1L;

  /** Version-one qualification decision identifier. */
  public static final String SCHEMA_VERSION = "neqsim_release_qualification.v1";

  /** Stable schema identity for the bundled qualification-decision schema. */
  public static final String SCHEMA_URI = "urn:neqsim:schema:safety-release-qualification:v1";

  private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
  private final String json;

  /** Review disposition retained by the qualification artifact. */
  public enum Disposition {
    /** No accountable independent qualification decision exists. */
    UNQUALIFIED,
    /** The model is accepted only for the explicitly reviewed applicability. */
    QUALIFIED_FOR_SCOPE,
    /** Accountable review rejected the model for the reviewed decision. */
    REJECTED
  }

  /**
   * Creates a fingerprinted decision from a validated payload.
   *
   * @param payload validated qualification payload without fingerprint
   */
  private ReleaseQualificationDecision(JsonObject payload) {
    JsonObject ordered = canonical(payload).getAsJsonObject();
    ordered.addProperty("fingerprint", digest(JSON.toJson(ordered)));
    json = JSON.toJson(ordered);
  }

  /**
   * Creates the fail-closed decision used before accountable independent review.
   *
   * @param manifest immutable model evidence manifest
   * @param pendingActions stable codes describing evidence or review still required
   * @return deterministic unqualified decision
   */
  public static ReleaseQualificationDecision unqualified(ReleaseModelEvidence manifest,
      List<String> pendingActions) {
    requireManifest(manifest);
    List<String> pending = codes(pendingActions, "pending action", false);
    JsonObject root = base(manifest, Disposition.UNQUALIFIED,
        Collections.<String>emptyList(), manifest.getLimitations(),
        Collections.<String>emptyList(), pending);
    return new ReleaseQualificationDecision(root);
  }

  /**
   * Creates an accountable reviewed decision.
   *
   * <p>
   * Both dispositions require an independent reviewer distinct from the accountable owner.
   * Qualification additionally requires independently produced evidence, at least one reviewed
   * independent record, and a nonempty applicability subset declared by the model manifest.
   *
   * @param manifest immutable model evidence manifest
   * @param disposition scoped qualification or rejection
   * @param reviewedApplicability reviewed applicability codes from the manifest
   * @param retainedLimitations limitation codes retained after review
   * @param evidenceRecordIds evidence record identifiers considered by the review
   * @param reviewerId durable reviewer identity
   * @param reviewerOrganization reviewer's accountable organization
   * @param independentReviewer true only when the reviewer is independent of the author
   * @param accountableOwnerId durable identity of the accountable approving owner
   * @param decisionReference durable review, approval or decision reference
   * @param reviewedAt UTC review instant
   * @return deterministic reviewed decision
   */
  public static ReleaseQualificationDecision reviewed(ReleaseModelEvidence manifest,
      Disposition disposition, List<String> reviewedApplicability,
      List<String> retainedLimitations, List<String> evidenceRecordIds, String reviewerId,
      String reviewerOrganization, boolean independentReviewer, String accountableOwnerId,
      String decisionReference, Instant reviewedAt) {
    requireManifest(manifest);
    if (disposition == null || disposition == Disposition.UNQUALIFIED) {
      throw new IllegalArgumentException("Reviewed decision requires qualification or rejection");
    }
    if (!independentReviewer) {
      throw new IllegalArgumentException("Reviewed decision requires an independent reviewer");
    }
    String reviewer = requireText(reviewerId, "reviewer id");
    String owner = requireText(accountableOwnerId, "accountable owner id");
    if (reviewer.equalsIgnoreCase(owner)) {
      throw new IllegalArgumentException("Reviewer and accountable owner must be different");
    }
    if (reviewedAt == null) {
      throw new IllegalArgumentException("Review instant required");
    }

    List<String> applicability = codes(reviewedApplicability, "reviewed applicability",
        disposition != Disposition.QUALIFIED_FOR_SCOPE);
    requireSubset(applicability, manifest.getApplicability(), "reviewed applicability");
    List<String> limitations = codes(retainedLimitations, "retained limitation",
        disposition == Disposition.QUALIFIED_FOR_SCOPE);
    requireSubset(limitations, manifest.getLimitations(), "retained limitation");
    List<String> recordIds = evidenceIds(evidenceRecordIds, manifest);

    if (disposition == Disposition.QUALIFIED_FOR_SCOPE) {
      if (!manifest.hasIndependentEvidence() || !containsIndependentRecord(recordIds, manifest)) {
        throw new IllegalArgumentException(
            "Scoped qualification requires reviewed independent evidence");
      }
    }

    JsonObject root = base(manifest, disposition, applicability, limitations, recordIds,
        Collections.<String>emptyList());
    JsonObject review = new JsonObject();
    review.addProperty("reviewerId", reviewer);
    review.addProperty("reviewerOrganization",
        requireText(reviewerOrganization, "reviewer organization"));
    review.addProperty("independent", true);
    review.addProperty("accountableOwnerId", owner);
    review.addProperty("decisionReference",
        requireText(decisionReference, "decision reference"));
    review.addProperty("reviewedAt", reviewedAt.toString());
    root.add("review", review);
    return new ReleaseQualificationDecision(root);
  }

  /**
   * Builds the common deterministic payload.
   *
   * @param manifest model evidence manifest
   * @param disposition qualification disposition
   * @param reviewedApplicability reviewed applicability codes
   * @param retainedLimitations retained limitation codes
   * @param evidenceRecordIds reviewed evidence identifiers
   * @param pendingActions pending action codes
   * @return qualification payload without fingerprint
   */
  private static JsonObject base(ReleaseModelEvidence manifest, Disposition disposition,
      List<String> reviewedApplicability, List<String> retainedLimitations,
      List<String> evidenceRecordIds, List<String> pendingActions) {
    JsonObject root = new JsonObject();
    root.addProperty("schemaVersion", SCHEMA_VERSION);
    root.addProperty("schemaUri", SCHEMA_URI);
    root.addProperty("manifestId", manifest.getManifestId());
    root.addProperty("disposition", disposition.name());
    root.add("declaredApplicability", strings(manifest.getApplicability()));
    root.add("reviewedApplicability", strings(reviewedApplicability));
    root.add("retainedLimitations", strings(retainedLimitations));
    root.add("evidenceRecordIds", strings(evidenceRecordIds));
    root.add("pendingActions", strings(pendingActions));
    return root;
  }

  /**
   * Validates a required evidence manifest.
   *
   * @param manifest evidence manifest
   */
  private static void requireManifest(ReleaseModelEvidence manifest) {
    if (manifest == null) {
      throw new IllegalArgumentException("Evidence manifest required");
    }
  }

  /**
   * Validates stable codes and returns an immutable copy.
   *
   * @param values codes to validate
   * @param name field name
   * @param allowEmpty whether an empty list is accepted
   * @return immutable validated codes
   */
  private static List<String> codes(List<String> values, String name, boolean allowEmpty) {
    if (values == null || (!allowEmpty && values.isEmpty()) || values.contains(null)) {
      throw new IllegalArgumentException(name + " codes required");
    }
    List<String> copy = new ArrayList<String>();
    Set<String> unique = new HashSet<String>();
    for (String value : values) {
      String code = requireText(value, name);
      if (!code.matches("[A-Z][A-Z0-9_]*")) {
        throw new IllegalArgumentException(
            name + " codes must be stable upper-snake-case identifiers");
      }
      if (!unique.add(code)) {
        throw new IllegalArgumentException("Duplicate " + name + " code: " + code);
      }
      copy.add(code);
    }
    return Collections.unmodifiableList(copy);
  }

  /**
   * Validates reviewed evidence identifiers against the manifest.
   *
   * @param values reviewed evidence identifiers
   * @param manifest evidence manifest
   * @return immutable reviewed identifiers
   */
  private static List<String> evidenceIds(List<String> values,
      ReleaseModelEvidence manifest) {
    if (values == null || values.isEmpty() || values.contains(null)) {
      throw new IllegalArgumentException("Reviewed evidence identifiers required");
    }
    Set<String> declared = new HashSet<String>();
    for (ReleaseModelEvidence.Record record : manifest.getRecords()) {
      declared.add(record.getId());
    }
    List<String> copy = new ArrayList<String>();
    Set<String> unique = new HashSet<String>();
    for (String value : values) {
      String id = requireText(value, "evidence record id");
      if (!declared.contains(id)) {
        throw new IllegalArgumentException("Evidence record is not declared: " + id);
      }
      if (!unique.add(id)) {
        throw new IllegalArgumentException("Duplicate evidence record id: " + id);
      }
      copy.add(id);
    }
    return Collections.unmodifiableList(copy);
  }

  /**
   * Checks that all selected codes are declared by the manifest.
   *
   * @param selected selected codes
   * @param declared manifest codes
   * @param name field name
   */
  private static void requireSubset(List<String> selected, List<String> declared,
      String name) {
    if (!declared.containsAll(selected)) {
      throw new IllegalArgumentException(name + " must be declared by the evidence manifest");
    }
  }

  /**
   * Checks whether the reviewed set includes independently produced evidence.
   *
   * @param ids reviewed evidence identifiers
   * @param manifest evidence manifest
   * @return true when a selected record is independent
   */
  private static boolean containsIndependentRecord(List<String> ids,
      ReleaseModelEvidence manifest) {
    for (ReleaseModelEvidence.Record record : manifest.getRecords()) {
      if (record.isIndependent() && ids.contains(record.getId())) {
        return true;
      }
    }
    return false;
  }

  /**
   * Converts strings to a JSON array without reordering caller-owned review scope.
   *
   * @param values string values
   * @return JSON array
   */
  private static JsonArray strings(Iterable<String> values) {
    JsonArray result = new JsonArray();
    for (String value : values) {
      result.add(value);
    }
    return result;
  }

  /**
   * Validates required text.
   *
   * @param value text value
   * @param name field name
   * @return original nonblank text
   */
  private static String requireText(String value, String name) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(name + " required");
    }
    return value;
  }

  /**
   * Canonically sorts JSON object keys while preserving array order.
   *
   * @param value JSON value
   * @return canonical JSON value
   */
  private static JsonElement canonical(JsonElement value) {
    if (value.isJsonObject()) {
      JsonObject sorted = new JsonObject();
      Map<String, JsonElement> entries = new TreeMap<String, JsonElement>();
      for (Map.Entry<String, JsonElement> entry : value.getAsJsonObject().entrySet()) {
        entries.put(entry.getKey(), entry.getValue());
      }
      for (Map.Entry<String, JsonElement> entry : entries.entrySet()) {
        sorted.add(entry.getKey(), canonical(entry.getValue()));
      }
      return sorted;
    }
    if (value.isJsonArray()) {
      JsonArray array = new JsonArray();
      for (JsonElement item : value.getAsJsonArray()) {
        array.add(canonical(item));
      }
      return array;
    }
    return value;
  }

  /**
   * Calculates a lowercase SHA-256 digest.
   *
   * @param value UTF-8 text
   * @return hexadecimal digest
   */
  private static String digest(String value) {
    try {
      byte[] bytes = MessageDigest.getInstance("SHA-256")
          .digest(value.getBytes(StandardCharsets.UTF_8));
      StringBuilder hex = new StringBuilder();
      for (byte item : bytes) {
        hex.append(String.format(Locale.ROOT, "%02x", item & 0xff));
      }
      return hex.toString();
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException("SHA-256 unavailable", ex);
    }
  }

  /**
   * Parses the immutable payload.
   *
   * @return qualification payload
   */
  private JsonObject payload() {
    return JsonParser.parseString(json).getAsJsonObject();
  }

  /** @return compact deterministic JSON including SHA-256 fingerprint */
  public String toJson() {
    return json;
  }

  /** @return retained qualification disposition */
  public Disposition getDisposition() {
    return Disposition.valueOf(payload().get("disposition").getAsString());
  }

  /** @return true only for an explicit scoped qualification */
  public boolean isQualified() {
    return getDisposition() == Disposition.QUALIFIED_FOR_SCOPE;
  }

  /** @return deterministic content fingerprint */
  public String getFingerprint() {
    return payload().get("fingerprint").getAsString();
  }

  /**
   * Checks version, fingerprint and fail-closed review invariants.
   *
   * <p>
   * This complements the bundled JSON Schema and does not establish reviewer authority or
   * engineering qualification.
   *
   * @param json compact or whitespace-formatted decision JSON
   * @throws IllegalArgumentException for malformed, unknown or internally inconsistent decisions
   */
  public static void verifyEnvelope(String json) {
    try {
      JsonObject root = JsonParser.parseString(json).getAsJsonObject();
      if (!SCHEMA_VERSION.equals(root.get("schemaVersion").getAsString())
          || !SCHEMA_URI.equals(root.get("schemaUri").getAsString())) {
        throw new IllegalArgumentException("Unsupported qualification schema");
      }
      String fingerprint = root.remove("fingerprint").getAsString();
      if (!fingerprint.equals(digest(JSON.toJson(canonical(root))))) {
        throw new IllegalArgumentException("Qualification fingerprint mismatch");
      }

      Disposition disposition =
          Disposition.valueOf(root.get("disposition").getAsString());
      boolean hasReview = root.has("review");
      if (disposition == Disposition.UNQUALIFIED) {
        if (hasReview || root.getAsJsonArray("pendingActions").size() == 0
            || root.getAsJsonArray("reviewedApplicability").size() != 0
            || root.getAsJsonArray("evidenceRecordIds").size() != 0) {
          throw new IllegalArgumentException("Unqualified decision must remain fail closed");
        }
      } else {
        if (!hasReview || root.getAsJsonArray("pendingActions").size() != 0
            || root.getAsJsonArray("evidenceRecordIds").size() == 0) {
          throw new IllegalArgumentException("Reviewed decision is incomplete");
        }
        JsonObject review = root.getAsJsonObject("review");
        if (!review.get("independent").getAsBoolean()
            || review.get("reviewerId").getAsString().equalsIgnoreCase(
                review.get("accountableOwnerId").getAsString())) {
          throw new IllegalArgumentException("Independent review separation is invalid");
        }
        if (disposition == Disposition.QUALIFIED_FOR_SCOPE
            && root.getAsJsonArray("reviewedApplicability").size() == 0) {
          throw new IllegalArgumentException("Scoped qualification has no applicability");
        }
      }
    } catch (RuntimeException ex) {
      throw new IllegalArgumentException(
          "Invalid release qualification envelope: " + ex.getMessage(), ex);
    }
  }
}

package neqsim.process.safety.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

/** Contract tests for fail-closed source-term qualification decisions. */
class ReleaseQualificationDecisionTest extends neqsim.NeqSimTest {
  @Test
  void unqualifiedDecisionIsDeterministicAndFingerprintProtected() {
    ReleaseModelEvidence manifest = manifest(false);
    ReleaseQualificationDecision first = ReleaseQualificationDecision.unqualified(manifest,
        Arrays.asList("INDEPENDENT_DOMAIN_REVIEW", "EXPERIMENTAL_VALIDATION"));
    ReleaseQualificationDecision second = ReleaseQualificationDecision.unqualified(manifest,
        Arrays.asList("INDEPENDENT_DOMAIN_REVIEW", "EXPERIMENTAL_VALIDATION"));

    assertEquals(first.toJson(), second.toJson());
    assertEquals(ReleaseQualificationDecision.Disposition.UNQUALIFIED, first.getDisposition());
    assertFalse(first.isQualified());
    assertEquals(64, first.getFingerprint().length());
    ReleaseQualificationDecision.verifyEnvelope(first.toJson());

    String mutated = first.toJson().replace("EXPERIMENTAL_VALIDATION", "EXPERIMENTAL_QUALIFICATION");
    assertThrows(IllegalArgumentException.class, () -> ReleaseQualificationDecision.verifyEnvelope(mutated));
  }

  @Test
  void qualificationRequiresIndependentEvidenceAndSeparatedReviewRoles() {
    ReleaseModelEvidence manifest = manifest(true);
    Instant reviewedAt = Instant.parse("2026-12-02T08:00:00Z");

    assertThrows(IllegalArgumentException.class, () -> ReleaseQualificationDecision.reviewed(manifest,
        ReleaseQualificationDecision.Disposition.QUALIFIED_FOR_SCOPE, Collections.singletonList("CHOKED_SHORT_ORIFICE"),
        Collections.singletonList("NO_SOLID_BEARING_FLOW"), Collections.singletonList("external-case"), "reviewer",
        "independent-lab", false, "owner", "review:123", reviewedAt));
    assertThrows(IllegalArgumentException.class, () -> ReleaseQualificationDecision.reviewed(manifest,
        ReleaseQualificationDecision.Disposition.QUALIFIED_FOR_SCOPE, Collections.singletonList("CHOKED_SHORT_ORIFICE"),
        Collections.singletonList("NO_SOLID_BEARING_FLOW"), Collections.singletonList("external-case"), "owner",
        "independent-lab", true, "OWNER", "review:123", reviewedAt));
    assertThrows(IllegalArgumentException.class,
        () -> ReleaseQualificationDecision.reviewed(manifest,
            ReleaseQualificationDecision.Disposition.QUALIFIED_FOR_SCOPE, Collections.singletonList("UNDECLARED_SCOPE"),
            Collections.singletonList("NO_SOLID_BEARING_FLOW"), Collections.singletonList("external-case"), "reviewer",
            "independent-lab", true, "owner", "review:123", reviewedAt));

    ReleaseQualificationDecision decision = ReleaseQualificationDecision.reviewed(manifest,
        ReleaseQualificationDecision.Disposition.QUALIFIED_FOR_SCOPE, Collections.singletonList("CHOKED_SHORT_ORIFICE"),
        Collections.singletonList("NO_SOLID_BEARING_FLOW"), Collections.singletonList("external-case"), "reviewer",
        "independent-lab", true, "owner", "review:123", reviewedAt);

    assertTrue(decision.isQualified());
    ReleaseQualificationDecision.verifyEnvelope(decision.toJson());
    JsonObject root = JsonParser.parseString(decision.toJson()).getAsJsonObject();
    assertEquals("owner", root.getAsJsonObject("review").get("accountableOwnerId").getAsString());
    assertEquals("external-case", root.getAsJsonArray("evidenceRecordIds").get(0).getAsString());
  }

  @Test
  void publishedEvidenceCannotSelfPromoteWithoutAccountableReview() {
    ReleaseModelEvidence manifest = new IdealGasFannoPipeReleaseModel().getEvidence();
    assertTrue(manifest.hasIndependentEvidence());

    ReleaseQualificationDecision decision = ReleaseQualificationDecision.unqualified(manifest,
        Collections.singletonList("ACCOUNTABLE_DOMAIN_REVIEW"));

    assertFalse(decision.isQualified());
    assertEquals(ReleaseQualificationDecision.Disposition.UNQUALIFIED, decision.getDisposition());
    ReleaseQualificationDecision.verifyEnvelope(decision.toJson());
  }

  @Test
  void rejectionRetainsReviewedEvidenceWithoutCreatingQualification() {
    ReleaseModelEvidence manifest = manifest(false);
    ReleaseQualificationDecision decision = ReleaseQualificationDecision.reviewed(manifest,
        ReleaseQualificationDecision.Disposition.REJECTED, Collections.<String>emptyList(),
        Collections.singletonList("NO_SOLID_BEARING_FLOW"), Collections.singletonList("numerical-case"), "reviewer",
        "independent-lab", true, "owner", "review:negative", Instant.parse("2026-12-02T08:00:00Z"));

    assertFalse(decision.isQualified());
    assertEquals(ReleaseQualificationDecision.Disposition.REJECTED, decision.getDisposition());
    ReleaseQualificationDecision.verifyEnvelope(decision.toJson());
  }

  @Test
  void qualificationRejectsImplementationOnlyEvidence() {
    ReleaseModelEvidence manifest = manifest(false);
    assertThrows(IllegalArgumentException.class, () -> ReleaseQualificationDecision.reviewed(manifest,
        ReleaseQualificationDecision.Disposition.QUALIFIED_FOR_SCOPE, Collections.singletonList("CHOKED_SHORT_ORIFICE"),
        Collections.singletonList("NO_SOLID_BEARING_FLOW"), Collections.singletonList("numerical-case"), "reviewer",
        "independent-lab", true, "owner", "review:123", Instant.parse("2026-12-02T08:00:00Z")));
  }

  @Test
  void rejectAmbiguousQualificationInputs() {
    ReleaseModelEvidence trusted = manifest(true);
    ReleaseModelEvidence ambiguous = new ReleaseModelEvidence(trusted.getManifestId(), trusted.getApplicability(),
        trusted.getLimitations(), Arrays.asList(new ReleaseModelEvidence.Record("external-case",
            ReleaseModelEvidence.Type.NUMERICAL, "local", "local result", false), trusted.getRecords().get(1)));
    assertThrows(IllegalArgumentException.class, () -> scoped(ambiguous, "reviewer"));
    assertThrows(IllegalArgumentException.class, () -> scoped(trusted, " OWNER "));
    String valid = scoped(trusted, "reviewer").toJson();
    String conflicting = "{\"disposition\":\"REJECTED\"," + valid.substring(1);
    assertThrows(IllegalArgumentException.class, () -> ReleaseQualificationDecision.verifyEnvelope(conflicting));
  }

  private ReleaseQualificationDecision scoped(ReleaseModelEvidence evidence, String reviewer) {
    return ReleaseQualificationDecision.reviewed(evidence, ReleaseQualificationDecision.Disposition.QUALIFIED_FOR_SCOPE,
        Collections.singletonList("CHOKED_SHORT_ORIFICE"), Collections.singletonList("NO_SOLID_BEARING_FLOW"),
        Collections.singletonList("external-case"), reviewer, "independent-lab", true, "owner", "review:123",
        Instant.parse("2026-12-02T08:00:00Z"));
  }

  @Test
  void strictReaderRejectsNestedDuplicatesAndTrailingTokens() {
    String valid = scoped(manifest(true), "reviewer").toJson();
    String nested = valid.replace("\"review\":{", "\"review\":{\"independent\":false,");
    assertThrows(IllegalArgumentException.class, () -> ReleaseQualificationDecision.verifyEnvelope(nested));
    assertThrows(IllegalArgumentException.class, () -> ReleaseQualificationDecision.verifyEnvelope(valid + " {}"));
    assertThrows(IllegalArgumentException.class, () -> scoped(manifest(true), "\u00a0OWNER\u00a0"));
    ReleaseQualificationDecision.verifyEnvelope(" \n" + valid + "\n", manifest(true));
  }

  @Test
  void digestAloneDoesNotEstablishReviewOrScope() throws Exception {
    String valid = scoped(manifest(true), "reviewer").toJson();
    for (String replacement : Arrays.asList("\"true\"", "1", "false")) {
      String changed = fingerprint(valid.replace("\"independent\":true", "\"independent\":" + replacement));
      assertThrows(IllegalArgumentException.class, () -> ReleaseQualificationDecision.verifyEnvelope(changed));
    }
    for (String changed : Arrays.asList(valid.replace("2026-12-02T08:00:00Z", "yesterday"),
        valid.replace("\"reviewer\"", "\"OWNER\""), valid.replace("\"reviewer\"", "\" \""),
        valid.replace("\"reviewedApplicability\":[\"CHOKED_SHORT_ORIFICE\"]", "\"reviewedApplicability\":[\"OTHER\"]"),
        valid.replace("\"reviewerId\"", "\"unknown\""),
        valid.replace("\"external-case\"", "\"external-case\",\"external-case\""))) {
      String rehashed = fingerprint(changed);
      assertThrows(IllegalArgumentException.class, () -> ReleaseQualificationDecision.verifyEnvelope(rehashed));
    }
  }

  @Test
  void trustedManifestMustMatchTheActualSelection() throws Exception {
    ReleaseModelEvidence trusted = manifest(true);
    String valid = scoped(trusted, "reviewer").toJson();
    assertThrows(IllegalArgumentException.class,
        () -> ReleaseQualificationDecision.verifyEnvelope(valid, manifest(false)));
    assertThrows(IllegalArgumentException.class, () -> ReleaseQualificationDecision.verifyEnvelope(valid, null));
    for (String changed : Arrays.asList(valid.replace("test-model:1.0.0", "test-model:1.0.1"),
        valid.replace("external-case", "numerical-case"), valid.replace("external-case", "missing"),
        valid.replace("NO_SOLID_BEARING_FLOW", "UNDECLARED"), valid.replace("CHOKED_SHORT_ORIFICE", "OTHER"))) {
      String rehashed = fingerprint(changed);
      ReleaseQualificationDecision.verifyEnvelope(rehashed);
      assertThrows(IllegalArgumentException.class,
          () -> ReleaseQualificationDecision.verifyEnvelope(rehashed, trusted));
    }
  }

  @Test
  void pendingDecisionsMustRetainAllManifestLimitations() throws Exception {
    ReleaseModelEvidence trusted = new ReleaseModelEvidence("test:1", Collections.singletonList("FLOW"),
        Arrays.asList("FIRST", "SECOND"), manifest(true).getRecords());
    String pending = ReleaseQualificationDecision.unqualified(trusted, Collections.singletonList("REVIEW")).toJson();
    String reduced = fingerprint(pending.replace(",\"SECOND\"", ""));
    ReleaseQualificationDecision.verifyEnvelope(reduced);
    assertThrows(IllegalArgumentException.class, () -> ReleaseQualificationDecision.verifyEnvelope(reduced, trusted));
  }

  @Test
  void emitSyntheticDecisionsForIndependentSchemaValidation() throws Exception {
    ReleaseModelEvidence trusted = manifest(true);
    Path directory = Files.createDirectories(Paths.get("target", "source-term-benchmarks", "qualification"));
    for (ReleaseQualificationDecision decision : Arrays.asList(
        ReleaseQualificationDecision.unqualified(trusted, Collections.singletonList("REVIEW")),
        scoped(trusted, "reviewer"),
        ReleaseQualificationDecision.reviewed(trusted, ReleaseQualificationDecision.Disposition.REJECTED,
            Collections.<String>emptyList(), trusted.getLimitations(), Collections.singletonList("numerical-case"),
            "reviewer", "lab", true, "owner", "review:negative", Instant.parse("2026-12-02T08:00:00Z")))) {
      ReleaseQualificationDecision.verifyEnvelope(decision.toJson(), trusted);
      Files.write(directory.resolve(decision.getDisposition().name() + ".json"),
          decision.toJson().getBytes(StandardCharsets.UTF_8));
    }
  }

  /** Rehashes mutations that preserve the original canonical key order. */
  private String fingerprint(String json) throws Exception {
    JsonObject root = JsonParser.parseString(json).getAsJsonObject();
    root.remove("fingerprint");
    byte[] bytes = MessageDigest.getInstance("SHA-256").digest(root.toString().getBytes(StandardCharsets.UTF_8));
    root.addProperty("fingerprint", String.format(java.util.Locale.ROOT, "%064x", new BigInteger(1, bytes)));
    return root.toString();
  }

  /**
   * Pins both inclusive bounds and the nanoseconds which a Python datetime alone cannot preserve.
   *
   * @throws Exception if fixture output or fingerprint reconstruction fails
   */
  @Test
  void reviewTimeRoundTripsAcrossTheSharedUtcRange() throws Exception {
    ReleaseModelEvidence trusted = manifest(true);
    Instant first = Instant.parse("0001-01-01T00:00:00Z");
    Instant last = Instant.parse("9999-12-31T23:59:59.999999999Z");
    writeTimeFixture(trusted, "first", first);
    writeTimeFixture(trusted, "leap", Instant.parse("2024-02-29T23:59:59.123456789Z"));
    writeTimeFixture(trusted, "last", last);
    for (Instant outside : Arrays.asList(first.minusNanos(1), last.plusNanos(1), Instant.MIN, Instant.MAX)) {
      assertThrows(IllegalArgumentException.class, () -> rejectedAt(trusted, outside));
    }
    String json = rejectedAt(trusted, first).toJson();
    for (String invalid : Arrays.asList("0000-01-01T00:00:00Z", "+10000-01-01T00:00:00Z", "2025-02-29T12:00:00Z",
        "2024-02-29T23:59:59.1234567890Z", "2024-02-29T23:59:59+01:00")) {
      String changed = fingerprint(json.replace(first.toString(), invalid));
      assertThrows(IllegalArgumentException.class, () -> ReleaseQualificationDecision.verifyEnvelope(changed, trusted));
    }
  }

  /**
   * Emits an explicitly negative decision for the independent validator.
   *
   * @param trusted synthetic manifest
   * @param name fixture stem
   * @param time valid UTC test instant
   * @throws java.io.IOException if the fixture cannot be written
   */
  private void writeTimeFixture(ReleaseModelEvidence trusted, String name, Instant time) throws java.io.IOException {
    String json = rejectedAt(trusted, time).toJson();
    ReleaseQualificationDecision.verifyEnvelope(json, trusted);
    JsonObject review = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("review");
    assertEquals(time.toString(), review.get("reviewedAt").getAsString());
    Path directory = Files.createDirectories(Paths.get("target", "source-term-benchmarks", "qualification"));
    Files.write(directory.resolve(name + ".json"), json.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * Builds a rejection without granting a synthetic approval.
   *
   * @param trusted synthetic manifest
   * @param time UTC instant under test
   * @return synthetic rejection
   */
  private ReleaseQualificationDecision rejectedAt(ReleaseModelEvidence trusted, Instant time) {
    return ReleaseQualificationDecision.reviewed(trusted, ReleaseQualificationDecision.Disposition.REJECTED,
        Collections.<String>emptyList(), trusted.getLimitations(), Collections.singletonList("numerical-case"),
        "reviewer", "lab", true, "owner", "synthetic:negative", time);
  }

  private ReleaseModelEvidence manifest(boolean independent) {
    return new ReleaseModelEvidence("test-model:1.0.0", Collections.singletonList("CHOKED_SHORT_ORIFICE"),
        Collections.singletonList("NO_SOLID_BEARING_FLOW"),
        Arrays.asList(
            new ReleaseModelEvidence.Record("numerical-case", ReleaseModelEvidence.Type.NUMERICAL, "test",
                "numerical closure", false),
            new ReleaseModelEvidence.Record("external-case", ReleaseModelEvidence.Type.EXPERIMENTAL, "doi:example",
                "external measurement", independent)));
  }
}

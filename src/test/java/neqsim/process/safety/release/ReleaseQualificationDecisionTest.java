package neqsim.process.safety.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
    ReleaseQualificationDecision first = ReleaseQualificationDecision.unqualified(
        manifest, Arrays.asList("INDEPENDENT_DOMAIN_REVIEW", "EXPERIMENTAL_VALIDATION"));
    ReleaseQualificationDecision second = ReleaseQualificationDecision.unqualified(
        manifest, Arrays.asList("INDEPENDENT_DOMAIN_REVIEW", "EXPERIMENTAL_VALIDATION"));

    assertEquals(first.toJson(), second.toJson());
    assertEquals(ReleaseQualificationDecision.Disposition.UNQUALIFIED,
        first.getDisposition());
    assertFalse(first.isQualified());
    assertEquals(64, first.getFingerprint().length());
    ReleaseQualificationDecision.verifyEnvelope(first.toJson());

    String mutated = first.toJson().replace("EXPERIMENTAL_VALIDATION",
        "EXPERIMENTAL_QUALIFICATION");
    assertThrows(IllegalArgumentException.class,
        () -> ReleaseQualificationDecision.verifyEnvelope(mutated));
  }

  @Test
  void qualificationRequiresIndependentEvidenceAndSeparatedReviewRoles() {
    ReleaseModelEvidence manifest = manifest(true);
    Instant reviewedAt = Instant.parse("2026-12-02T08:00:00Z");

    assertThrows(IllegalArgumentException.class,
        () -> ReleaseQualificationDecision.reviewed(manifest,
            ReleaseQualificationDecision.Disposition.QUALIFIED_FOR_SCOPE,
            Collections.singletonList("CHOKED_SHORT_ORIFICE"),
            Collections.singletonList("NO_SOLID_BEARING_FLOW"),
            Collections.singletonList("external-case"), "reviewer", "independent-lab",
            false, "owner", "review:123", reviewedAt));
    assertThrows(IllegalArgumentException.class,
        () -> ReleaseQualificationDecision.reviewed(manifest,
            ReleaseQualificationDecision.Disposition.QUALIFIED_FOR_SCOPE,
            Collections.singletonList("CHOKED_SHORT_ORIFICE"),
            Collections.singletonList("NO_SOLID_BEARING_FLOW"),
            Collections.singletonList("external-case"), "owner", "independent-lab",
            true, "OWNER", "review:123", reviewedAt));
    assertThrows(IllegalArgumentException.class,
        () -> ReleaseQualificationDecision.reviewed(manifest,
            ReleaseQualificationDecision.Disposition.QUALIFIED_FOR_SCOPE,
            Collections.singletonList("UNDECLARED_SCOPE"),
            Collections.singletonList("NO_SOLID_BEARING_FLOW"),
            Collections.singletonList("external-case"), "reviewer", "independent-lab",
            true, "owner", "review:123", reviewedAt));

    ReleaseQualificationDecision decision = ReleaseQualificationDecision.reviewed(
        manifest, ReleaseQualificationDecision.Disposition.QUALIFIED_FOR_SCOPE,
        Collections.singletonList("CHOKED_SHORT_ORIFICE"),
        Collections.singletonList("NO_SOLID_BEARING_FLOW"),
        Collections.singletonList("external-case"), "reviewer", "independent-lab",
        true, "owner", "review:123", reviewedAt);

    assertTrue(decision.isQualified());
    ReleaseQualificationDecision.verifyEnvelope(decision.toJson());
    JsonObject root = JsonParser.parseString(decision.toJson()).getAsJsonObject();
    assertEquals("owner",
        root.getAsJsonObject("review").get("accountableOwnerId").getAsString());
    assertEquals("external-case",
        root.getAsJsonArray("evidenceRecordIds").get(0).getAsString());
  }

  @Test
  void publishedEvidenceCannotSelfPromoteWithoutAccountableReview() {
    ReleaseModelEvidence manifest = new IdealGasFannoPipeReleaseModel().getEvidence();
    assertTrue(manifest.hasIndependentEvidence());

    ReleaseQualificationDecision decision = ReleaseQualificationDecision.unqualified(
        manifest, Collections.singletonList("ACCOUNTABLE_DOMAIN_REVIEW"));

    assertFalse(decision.isQualified());
    assertEquals(ReleaseQualificationDecision.Disposition.UNQUALIFIED,
        decision.getDisposition());
    ReleaseQualificationDecision.verifyEnvelope(decision.toJson());
  }

  @Test
  void rejectionRetainsReviewedEvidenceWithoutCreatingQualification() {
    ReleaseModelEvidence manifest = manifest(false);
    ReleaseQualificationDecision decision = ReleaseQualificationDecision.reviewed(
        manifest, ReleaseQualificationDecision.Disposition.REJECTED,
        Collections.<String>emptyList(),
        Collections.singletonList("NO_SOLID_BEARING_FLOW"),
        Collections.singletonList("numerical-case"), "reviewer", "independent-lab",
        true, "owner", "review:negative", Instant.parse("2026-12-02T08:00:00Z"));

    assertFalse(decision.isQualified());
    assertEquals(ReleaseQualificationDecision.Disposition.REJECTED,
        decision.getDisposition());
    ReleaseQualificationDecision.verifyEnvelope(decision.toJson());
  }

  @Test
  void qualificationRejectsImplementationOnlyEvidence() {
    ReleaseModelEvidence manifest = manifest(false);
    assertThrows(IllegalArgumentException.class,
        () -> ReleaseQualificationDecision.reviewed(manifest,
            ReleaseQualificationDecision.Disposition.QUALIFIED_FOR_SCOPE,
            Collections.singletonList("CHOKED_SHORT_ORIFICE"),
            Collections.singletonList("NO_SOLID_BEARING_FLOW"),
            Collections.singletonList("numerical-case"), "reviewer", "independent-lab",
            true, "owner", "review:123", Instant.parse("2026-12-02T08:00:00Z")));
  }

  private ReleaseModelEvidence manifest(boolean independent) {
    return new ReleaseModelEvidence("test-model:1.0.0",
        Collections.singletonList("CHOKED_SHORT_ORIFICE"),
        Collections.singletonList("NO_SOLID_BEARING_FLOW"),
        Arrays.asList(
            new ReleaseModelEvidence.Record("numerical-case",
                ReleaseModelEvidence.Type.NUMERICAL, "test", "numerical closure", false),
            new ReleaseModelEvidence.Record("external-case",
                ReleaseModelEvidence.Type.EXPERIMENTAL, "doi:example",
                "external measurement", independent)));
  }
}

package neqsim.process.engineering;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Accountable, evidence-backed approval decision for one canonical engineering graph object.
 *
 * @author NeqSim team
 * @version 1.0
 */
public final class EngineeringApprovalRecord implements Serializable {
  /** Serialization version. */
  private static final long serialVersionUID = 1000L;

  /** State of the review decision. */
  public enum Status {
    /** A decision has not yet been recorded. */
    REVIEW_REQUIRED,
    /** The subject was approved. */
    APPROVED,
    /** The subject was rejected. */
    REJECTED
  }

  /** Unique record identifier. */
  private final String id;
  /** Identifier of the reviewed graph node. */
  private final String subjectNodeId;
  /** Discipline responsible for the decision. */
  private final String discipline;
  /** Recorded decision state. */
  private final Status status;
  /** Reviewer, or an empty string when not supplied. */
  private final String reviewer;
  /** Review evidence reference, or an empty string when not supplied. */
  private final String reviewReference;
  /** Effective date, or an empty string when not supplied. */
  private final String effectiveDate;
  /** Identifier of the superseded record, if any. */
  private String supersedesRecordId = "";

  /**
   * Creates a review decision for an engineering graph node.
   *
   * @param id record identifier
   * @param subjectNodeId identifier of the reviewed node
   * @param discipline responsible discipline
   * @param status review state
   * @param reviewer reviewer name, required for a completed decision
   * @param reviewReference evidence reference, required for a completed decision
   * @param effectiveDate effective date, required for a completed decision
   * @throws IllegalArgumentException if required values are missing
   */
  public EngineeringApprovalRecord(String id, String subjectNodeId, String discipline, Status status, String reviewer,
      String reviewReference, String effectiveDate) {
    this.id = requireText(id, "id");
    this.subjectNodeId = requireText(subjectNodeId, "subjectNodeId");
    this.discipline = requireText(discipline, "discipline");
    if (status == null) {
      throw new IllegalArgumentException("status must not be null");
    }
    this.status = status;
    this.reviewer = textOrEmpty(reviewer);
    this.reviewReference = textOrEmpty(reviewReference);
    this.effectiveDate = textOrEmpty(effectiveDate);
    if (status != Status.REVIEW_REQUIRED
        && (this.reviewer.isEmpty() || this.reviewReference.isEmpty() || this.effectiveDate.isEmpty())) {
      throw new IllegalArgumentException("Approved or rejected decisions require reviewer, reference and date");
    }
  }

  /**
   * Records the previous decision superseded by this one.
   *
   * @param recordId identifier of the previous record
   * @return this record
   * @throws IllegalArgumentException if the identifier is blank or matches this record
   */
  public EngineeringApprovalRecord supersedes(String recordId) {
    supersedesRecordId = requireText(recordId, "recordId");
    if (id.equals(supersedesRecordId)) {
      throw new IllegalArgumentException("Approval record must not supersede itself");
    }
    return this;
  }

  /**
   * Returns the record identifier.
   *
   * @return record identifier
   */
  public String getId() {
    return id;
  }

  /**
   * Returns the reviewed node identifier.
   *
   * @return subject node identifier
   */
  public String getSubjectNodeId() {
    return subjectNodeId;
  }

  /**
   * Returns the responsible discipline.
   *
   * @return discipline
   */
  public String getDiscipline() {
    return discipline;
  }

  /**
   * Returns the review state.
   *
   * @return decision status
   */
  public Status getStatus() {
    return status;
  }

  /**
   * Returns the reviewer.
   *
   * @return reviewer, or an empty string when unspecified
   */
  public String getReviewer() {
    return reviewer;
  }

  /**
   * Returns the review evidence reference.
   *
   * @return reference, or an empty string when unspecified
   */
  public String getReviewReference() {
    return reviewReference;
  }

  /**
   * Returns the effective date.
   *
   * @return date, or an empty string when unspecified
   */
  public String getEffectiveDate() {
    return effectiveDate;
  }

  /**
   * Returns the superseded record identifier.
   *
   * @return previous identifier, or an empty string if none
   */
  public String getSupersedesRecordId() {
    return supersedesRecordId;
  }

  /**
   * Creates a map of the recorded decision.
   *
   * @return decision fields in insertion order
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("id", id);
    result.put("subjectNodeId", subjectNodeId);
    result.put("discipline", discipline);
    result.put("status", status.name());
    result.put("reviewer", reviewer);
    result.put("reviewReference", reviewReference);
    result.put("effectiveDate", effectiveDate);
    result.put("supersedesRecordId", supersedesRecordId);
    return result;
  }

  /**
   * Requires and trims a nonblank value.
   *
   * @param value value to validate
   * @param name field name for the error
   * @return trimmed value
   * @throws IllegalArgumentException if the value is blank
   */
  private static String requireText(String value, String name) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
    return value.trim();
  }

  /**
   * Converts null to an empty string and trims other values.
   *
   * @param value optional value
   * @return normalized text
   */
  private static String textOrEmpty(String value) {
    return value == null ? "" : value.trim();
  }
}

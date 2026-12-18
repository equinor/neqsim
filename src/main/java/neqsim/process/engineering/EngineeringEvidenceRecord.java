package neqsim.process.engineering;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Controlled engineering-document or vendor-data evidence linked to generated design objects.
 *
 * @author NeqSim team
 * @version 1.0
 */
public final class EngineeringEvidenceRecord implements Serializable {
  /** Serialization version. */
  private static final long serialVersionUID = 1000L;
  /** Controlled document identifier. */
  private final String documentId;
  /** Document category. */
  private final String documentType;
  /** Controlled revision. */
  private final String revision;
  /** Linked equipment identifiers. */
  private final List<String> equipmentTags = new ArrayList<String>();
  /** Linked requirement identifiers. */
  private final List<String> requirementIds = new ArrayList<String>();
  /** Document title, if supplied. */
  private String title = "";
  /** Source organization, if supplied. */
  private String sourceOrganization = "";
  /** Document checksum, if supplied. */
  private String checksum = "";
  /** Approval review reference, if supplied. */
  private String reviewRecord = "";
  /** Current approval state. */
  private EngineeringApprovalStatus approvalStatus = EngineeringApprovalStatus.REVIEW_REQUIRED;

  /**
   * Creates a revision-controlled evidence record.
   *
   * @param documentId controlled document identifier
   * @param documentType document category, for example HAZOP, LOPA, SRS or vendor data
   * @param revision controlled revision
   * @throws IllegalArgumentException if a required value is blank
   */
  public EngineeringEvidenceRecord(String documentId, String documentType, String revision) {
    this.documentId = requireText(documentId, "documentId");
    this.documentType = requireText(documentType, "documentType");
    this.revision = requireText(revision, "revision");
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
   * Sets the document title.
   *
   * @param value nonblank title
   * @return this record
   * @throws IllegalArgumentException if the title is blank
   */
  public EngineeringEvidenceRecord setTitle(String value) {
    title = requireText(value, "title");
    return this;
  }

  /**
   * Sets the source organization.
   *
   * @param value nonblank organization name
   * @return this record
   * @throws IllegalArgumentException if the name is blank
   */
  public EngineeringEvidenceRecord setSourceOrganization(String value) {
    sourceOrganization = requireText(value, "sourceOrganization");
    return this;
  }

  /**
   * Sets the document checksum.
   *
   * @param value nonblank checksum
   * @return this record
   * @throws IllegalArgumentException if the checksum is blank
   */
  public EngineeringEvidenceRecord setChecksum(String value) {
    checksum = requireText(value, "checksum");
    return this;
  }

  /**
   * Adds an equipment link if it is not already present.
   *
   * @param equipmentTag nonblank equipment tag
   * @return this record
   * @throws IllegalArgumentException if the tag is blank
   */
  public EngineeringEvidenceRecord linkEquipment(String equipmentTag) {
    String value = requireText(equipmentTag, "equipmentTag");
    if (!equipmentTags.contains(value)) {
      equipmentTags.add(value);
    }
    return this;
  }

  /**
   * Adds a requirement link if it is not already present.
   *
   * @param requirementId nonblank requirement identifier
   * @return this record
   * @throws IllegalArgumentException if the identifier is blank
   */
  public EngineeringEvidenceRecord linkRequirement(String requirementId) {
    String value = requireText(requirementId, "requirementId");
    if (!requirementIds.contains(value)) {
      requirementIds.add(value);
    }
    return this;
  }

  /**
   * Records approval and its review reference.
   *
   * @param value nonblank review reference
   * @return this record
   * @throws IllegalArgumentException if the reference is blank
   */
  public EngineeringEvidenceRecord approve(String value) {
    reviewRecord = requireText(value, "reviewRecord");
    approvalStatus = EngineeringApprovalStatus.APPROVED;
    return this;
  }

  /**
   * Identifies missing title, organization and engineering object links.
   *
   * @return names of missing fields
   */
  public List<String> getMissingFields() {
    List<String> missing = new ArrayList<String>();
    if (title.isEmpty()) {
      missing.add("title");
    }
    if (sourceOrganization.isEmpty()) {
      missing.add("sourceOrganization");
    }
    if (equipmentTags.isEmpty() && requirementIds.isEmpty()) {
      missing.add("engineeringObjectLink");
    }
    return missing;
  }

  /**
   * Creates a map containing the record and its links.
   *
   * @return record fields in insertion order
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("documentId", documentId);
    map.put("documentType", documentType);
    map.put("revision", revision);
    map.put("title", title);
    map.put("sourceOrganization", sourceOrganization);
    map.put("checksum", checksum);
    map.put("equipmentTags", new ArrayList<String>(equipmentTags));
    map.put("requirementIds", new ArrayList<String>(requirementIds));
    map.put("approvalStatus", approvalStatus.name());
    map.put("reviewRecord", reviewRecord);
    map.put("missingFields", getMissingFields());
    return map;
  }

  /**
   * Returns the document identifier.
   *
   * @return document identifier
   */
  public String getDocumentId() {
    return documentId;
  }

  /**
   * Returns the document category.
   *
   * @return document type
   */
  public String getDocumentType() {
    return documentType;
  }

  /**
   * Returns the document revision.
   *
   * @return revision
   */
  public String getRevision() {
    return revision;
  }

  /**
   * Returns a read-only view of equipment links.
   *
   * @return equipment tags
   */
  public List<String> getEquipmentTags() {
    return Collections.unmodifiableList(equipmentTags);
  }

  /**
   * Returns a read-only view of requirement links.
   *
   * @return requirement identifiers
   */
  public List<String> getRequirementIds() {
    return Collections.unmodifiableList(requirementIds);
  }

  /**
   * Returns the approval state.
   *
   * @return approval status
   */
  public EngineeringApprovalStatus getApprovalStatus() {
    return approvalStatus;
  }
}

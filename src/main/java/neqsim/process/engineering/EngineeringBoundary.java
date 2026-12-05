package neqsim.process.engineering;

import java.io.Serializable;

/**
 * Controlled definition of a process, relief, drain, vent, recycle or utility document boundary.
 *
 * @author NeqSim team
 * @version 1.0
 */
public final class EngineeringBoundary implements Serializable {
  /** Serialization version. */
  private static final long serialVersionUID = 1000L;

  /** Boundary service and expected flow direction relative to the current DEXPI document. */
  public enum Type {
    /** Process flow entering the document. */
    PROCESS_INLET,
    /** Process flow leaving the document. */
    PROCESS_OUTLET,
    /** Connection to a flare header. */
    FLARE_HEADER,
    /** Connection to a vent header. */
    VENT_HEADER,
    /** Connection to a closed drain. */
    CLOSED_DRAIN,
    /** Utility flow entering the document. */
    UTILITY_INLET,
    /** Utility flow leaving the document. */
    UTILITY_OUTLET,
    /** Recycle connection to another document. */
    RECYCLE_TIE_IN
  }

  /** Boundary identifier. */
  private final String id;
  /** Associated equipment tag. */
  private final String equipmentTag;
  /** Boundary service. */
  private final Type type;
  /** Connected document reference or the unresolved marker. */
  private String connectedDocumentReference = "UNRESOLVED";
  /** Evidence supporting the connection. */
  private String evidenceReference = "";

  /**
   * Creates an unresolved controlled engineering boundary.
   *
   * @param id boundary identifier
   * @param equipmentTag associated equipment tag
   * @param type boundary service
   * @throws IllegalArgumentException if an input is missing
   */
  public EngineeringBoundary(String id, String equipmentTag, Type type) {
    if (id == null || id.trim().isEmpty() || equipmentTag == null || equipmentTag.trim().isEmpty() || type == null) {
      throw new IllegalArgumentException("id, equipmentTag and type are required");
    }
    this.id = id;
    this.equipmentTag = equipmentTag;
    this.type = type;
  }

  /**
   * Records the destination/source document and evidence used to resolve this boundary.
   *
   * @param documentReference connected document
   * @param evidenceReference supporting evidence
   * @return this boundary
   * @throws IllegalArgumentException if either reference is blank
   */
  public EngineeringBoundary resolve(String documentReference, String evidenceReference) {
    if (documentReference == null || documentReference.trim().isEmpty() || evidenceReference == null
        || evidenceReference.trim().isEmpty()) {
      throw new IllegalArgumentException("documentReference and evidenceReference are required");
    }
    this.connectedDocumentReference = documentReference;
    this.evidenceReference = evidenceReference;
    return this;
  }

  /**
   * Returns the boundary identifier.
   *
   * @return identifier
   */
  public String getId() {
    return id;
  }

  /**
   * Returns the equipment tag.
   *
   * @return equipment tag
   */
  public String getEquipmentTag() {
    return equipmentTag;
  }

  /**
   * Returns the boundary service.
   *
   * @return boundary type
   */
  public Type getType() {
    return type;
  }

  /**
   * Returns the connected document reference.
   *
   * @return document reference or the unresolved marker
   */
  public String getConnectedDocumentReference() {
    return connectedDocumentReference;
  }

  /**
   * Returns the supporting evidence reference.
   *
   * @return evidence reference, possibly empty
   */
  public String getEvidenceReference() {
    return evidenceReference;
  }

  /**
   * Checks whether the connected document differs from the unresolved marker.
   *
   * @return true when the document reference is resolved
   */
  public boolean isResolved() {
    return !"UNRESOLVED".equals(connectedDocumentReference);
  }
}

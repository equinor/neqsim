package neqsim.process.engineering.handover;

import java.io.IOException;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Map;
import java.util.TreeMap;

/**
 * Project-controlled mapping from NeqSim engineering identities to CFIHOS 2.0 reference-data identifiers.
 *
 * <p>
 * The class deliberately does not ship or invent CFIHOS RDL identifiers. A project information manager must load exact
 * identifiers from the controlled Core or Extended RDL and approve the mapping revision used for a handover.
 *
 * @author NeqSim development team
 * @version 1.1
 */
public final class Cfihos20ReferenceDataMapping implements Serializable {
  private static final long serialVersionUID = 1000L;

  /** CFIHOS 2.0 Reference Data Library delivery used by the project. */
  public enum Edition {
    CORE, EXTENDED
  }

  /** Code families used by the tag, physical equipment, property and document tables. */
  public enum Kind {
    TAG_CLASS, EQUIPMENT_CLASS, PROPERTY, UNIT, DOCUMENT_TYPE
  }

  /** Only an explicitly active code may be staged. */
  public enum State {
    ACTIVE, ABSTRACT, TERMINATED
  }

  /** Optional project adapter to a controlled index. No licensed descriptions or tables are exported. */
  @FunctionalInterface
  public interface Lookup {
    /**
     * Reads one identifier from the adapter's independently pinned release.
     *
     * @param id exact identifier
     * @return code evidence, or null for an unknown identifier
     * @throws IOException if the index is unavailable
     */
    Entry lookup(String id) throws IOException;
  }

  /**
   * Immutable facts from a project lookup. The digest identifies the original delivery, not a derived index.
   *
   * @author NeqSim development team
   * @version 1.0
   */
  public static final class Entry {
    final Edition edition;
    final String release;
    final String sha256;
    final String id;
    final Kind kind;
    final State state;
    final String dimension;
    final Set<String> applicableClasses;

    /**
     * Captures the evidence for one code. The adapter must resolve inherited applicability in its own release.
     *
     * @param edition controlled edition
     * @param release pinned release
     * @param sha256 digest of the delivery used to prepare this lookup
     * @param id returned identifier
     * @param kind code family
     * @param state explicit lifecycle state
     * @param dimension dimension key for properties and units, blank for unquantified text
     * @param applicableClasses permitted tag classes for a property, otherwise empty
     */
    public Entry(Edition edition, String release, String sha256, String id, Kind kind, State state, String dimension,
        Set<String> applicableClasses) {
      this.edition = edition;
      this.release = requireText(release, "release");
      this.sha256 = requireSha256(sha256);
      this.id = requireText(id, "id");
      this.kind = kind;
      this.state = state;
      this.dimension = optionalText(dimension);
      this.applicableClasses = applicableClasses == null ? Collections.emptySet()
          : Collections.unmodifiableSet(new LinkedHashSet<>(applicableClasses));
    }
  }

  /** Tag and optional physical-equipment classification for one canonical graph node. */
  public static final class NodeClassification implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String tagClassId;
    private final String equipmentClassId;

    private final String processUnit;
    private final String tagStatus;

    private NodeClassification(String tagClassId, String equipmentClassId, String processUnit, String tagStatus) {
      this.processUnit = optionalText(processUnit);
      this.tagStatus = optionalText(tagStatus);
      this.tagClassId = requireText(tagClassId, "tagClassId");
      this.equipmentClassId = optionalText(equipmentClassId);
    }

    /**
     * Returns the project process unit identifier.
     *
     * @return process unit or empty string for legacy mappings
     */
    public String getProcessUnit() {
      return optionalText(processUnit);
    }

    /**
     * Returns the project tag status.
     *
     * @return status or empty string for legacy mappings
     */
    public String getTagStatus() {
      return optionalText(tagStatus);
    }

    public String getTagClassId() {
      return tagClassId;
    }

    public String getEquipmentClassId() {
      return equipmentClassId;
    }

    public Map<String, Object> toMap() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      result.put("tagClassId", tagClassId);
      result.put("equipmentClassId", equipmentClassId);
      if (!getProcessUnit().isEmpty() || !getTagStatus().isEmpty()) {
        result.put("processUnit", getProcessUnit());
        result.put("tagStatus", getTagStatus());
      }
      return result;
    }
  }

  /** CFIHOS property and unit-of-measure identifiers for one canonical property name. */
  public static final class PropertyDefinition implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String propertyId;
    private final String unitOfMeasureId;

    private PropertyDefinition(String propertyId, String unitOfMeasureId) {
      this.propertyId = requireText(propertyId, "propertyId");
      this.unitOfMeasureId = optionalText(unitOfMeasureId);
    }

    public String getPropertyId() {
      return propertyId;
    }

    public String getUnitOfMeasureId() {
      return unitOfMeasureId;
    }

    public Map<String, Object> toMap() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      result.put("propertyId", propertyId);
      result.put("unitOfMeasureId", unitOfMeasureId);
      return result;
    }
  }

  private final String release;
  private final boolean classAware;
  private final Map<String, Map<String, PropertyDefinition>> classProperties;
  private final Edition edition;
  private final String sourceUri;
  private final String sourceSha256;
  private final boolean sourceDigestVerified;
  private final String mappingAuthority;
  private final String mappingRevision;
  private final boolean approvedForProject;
  private final Map<String, NodeClassification> nodeClassifications;
  private final Map<String, PropertyDefinition> propertyDefinitions;
  private final Map<String, String> documentTypeIds;

  private Cfihos20ReferenceDataMapping(Builder builder) {
    edition = builder.edition;
    sourceUri = builder.sourceUri;
    sourceSha256 = builder.sourceSha256;
    sourceDigestVerified = builder.sourceDigestVerified;
    mappingAuthority = builder.mappingAuthority;
    mappingRevision = builder.mappingRevision;
    classAware = builder.classAware;
    release = builder.release;
    approvedForProject = builder.approvedForProject && (!classAware || builder.approvalCurrent);
    Map<String, Map<String, PropertyDefinition>> snapshot = new TreeMap<>();
    builder.classProperties
        .forEach((key, values) -> snapshot.put(key, Collections.unmodifiableMap(new TreeMap<>(values))));
    classProperties = Collections.unmodifiableMap(snapshot);
    nodeClassifications = Collections
        .unmodifiableMap(new LinkedHashMap<String, NodeClassification>(builder.nodeClassifications));
    propertyDefinitions = Collections
        .unmodifiableMap(new LinkedHashMap<String, PropertyDefinition>(builder.propertyDefinitions));
    documentTypeIds = Collections.unmodifiableMap(new LinkedHashMap<String, String>(builder.documentTypeIds));
  }

  public static Builder builder(Edition edition) {
    return new Builder(edition);
  }

  public Edition getEdition() {
    return edition;
  }

  /**
   * Indicates whether the mapping requires the class-specific staging profile.
   *
   * @return true if any class-specific mapping control was used
   */
  public boolean isClassAware() {
    return classAware;
  }

  /**
   * Gets the project pin for the exact release of the selected edition.
   *
   * @return release identifier or empty string if missing
   */
  public String getRelease() {
    return optionalText(release);
  }

  public String getSourceUri() {
    return sourceUri;
  }

  public String getSourceSha256() {
    return sourceSha256;
  }

  public boolean isSourceDigestVerified() {
    return sourceDigestVerified;
  }

  public String getMappingAuthority() {
    return mappingAuthority;
  }

  public String getMappingRevision() {
    return mappingRevision;
  }

  public boolean isApprovedForProject() {
    return approvedForProject;
  }

  public NodeClassification getNodeClassification(String nodeId) {
    return nodeClassifications.get(nodeId);
  }

  public PropertyDefinition getPropertyDefinition(String propertyName) {
    return propertyDefinitions.get(propertyName);
  }

  /**
   * Looks up the property of a functional tag. The staged owner is the tag, not the physical equipment. A missing class
   * association must never inherit an unrelated global definition.
   *
   * @param tagClassId exact functional class
   * @param propertyName graph property name
   * @return exact mapping or null
   */
  public PropertyDefinition getPropertyDefinition(String tagClassId, String propertyName) {
    Map<String, PropertyDefinition> definitions = classProperties == null ? null : classProperties.get(tagClassId);
    return definitions == null ? null : definitions.get(propertyName);
  }

  public String getDocumentTypeId(String externalKey) {
    return documentTypeIds.get(externalKey);
  }

  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("cfihosVersion", "2.0");
    result.put("rdlEdition", edition.name());
    result.put("rdlSourceUri", sourceUri);
    result.put("rdlSourceSha256", sourceSha256);
    result.put("rdlSourceDigestVerified", Boolean.valueOf(sourceDigestVerified));
    result.put("mappingAuthority", mappingAuthority);
    result.put("mappingRevision", mappingRevision);
    result.put("approvedForProject", Boolean.valueOf(approvedForProject));
    Map<String, Object> classifications = new LinkedHashMap<String, Object>();
    for (Map.Entry<String, NodeClassification> item : new TreeMap<String, NodeClassification>(nodeClassifications)
        .entrySet()) {
      classifications.put(item.getKey(), item.getValue().toMap());
    }
    result.put("nodeClassifications", classifications);
    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    for (Map.Entry<String, PropertyDefinition> item : new TreeMap<String, PropertyDefinition>(propertyDefinitions)
        .entrySet()) {
      properties.put(item.getKey(), item.getValue().toMap());
    }
    result.put("propertyDefinitions", properties);
    if (classAware) {
      result.put("rdlRelease", getRelease());
      Map<String, Object> scoped = new TreeMap<>();
      classProperties.forEach((key, values) -> {
        Map<String, Object> entries = new TreeMap<>();
        values.forEach((name, definition) -> entries.put(name, definition.toMap()));
        scoped.put(key, entries);
      });
      result.put("tagClassProperties", scoped);
    }
    result.put("documentTypeIds", new TreeMap<String, String>(documentTypeIds));
    return result;
  }

  /** Builder for an auditable, project-specific RDL mapping. */
  public static final class Builder {
    private final Edition edition;
    private String sourceUri = "";
    private String sourceSha256 = "";
    private boolean sourceDigestVerified;
    private String mappingAuthority = "";
    private String mappingRevision = "";
    private boolean approvedForProject;
    private boolean approvalCurrent;
    private boolean classAware;
    private String release = "";
    private final Map<String, Map<String, PropertyDefinition>> classProperties = new LinkedHashMap<>();
    private final Map<String, NodeClassification> nodeClassifications = new LinkedHashMap<String, NodeClassification>();
    private final Map<String, PropertyDefinition> propertyDefinitions = new LinkedHashMap<String, PropertyDefinition>();
    private final Map<String, String> documentTypeIds = new LinkedHashMap<String, String>();

    private Builder(Edition edition) {
      if (edition == null) {
        throw new IllegalArgumentException("edition must not be null");
      }
      this.edition = edition;
    }

    /** Records the controlled RDL source and its content digest. */
    public Builder source(String uri, String sha256) {
      String hash = requireSha256(sha256);
      sourceUri = requireText(uri, "sourceUri");
      sourceSha256 = hash;
      approvalCurrent = false;
      sourceDigestVerified = false;
      return this;
    }

    /** Reads a controlled local RDL delivery and records its verified SHA-256 digest. */
    public Builder verifiedSource(String uri, Path file) throws IOException {
      if (file == null || !Files.isRegularFile(file)) {
        throw new IllegalArgumentException("file must identify a regular RDL delivery");
      }
      String hash = digest(Files.readAllBytes(file));
      sourceUri = requireText(uri, "sourceUri");
      sourceSha256 = hash;
      approvalCurrent = false;
      sourceDigestVerified = true;
      return this;
    }

    /** Records approval of this exact mapping revision by the accountable project authority. */
    public Builder approvedBy(String authority, String revision) {
      String checkedRevision = requireText(revision, "mappingRevision");
      mappingAuthority = requireText(authority, "mappingAuthority");
      mappingRevision = checkedRevision;
      approvalCurrent = true;
      approvedForProject = true;
      return this;
    }

    /** Maps one canonical node id to exact CFIHOS tag and optional equipment class ids. */
    public Builder mapNode(String nodeId, String tagClassId, String equipmentClassId) {
      String key = requireText(nodeId, "nodeId");
      nodeClassifications.put(key, new NodeClassification(tagClassId, equipmentClassId, null, null));
      approvalCurrent = false;
      return this;
    }

    /**
     * Pins the project release and enables checked staging. Approve after all edits.
     *
     * @param value release identifier agreed with the external lookup
     * @return this builder
     */
    public Builder release(String value) {
      release = requireText(value, "release");
      classAware = true;
      approvalCurrent = false;
      return this;
    }

    /**
     * Maps a functional tag with its mandatory project fields. Missing values remain visible in the gap report.
     *
     * @param nodeId graph identity
     * @param tagClassId functional class
     * @param equipmentClassId physical class if applicable
     * @param processUnit project process unit identifier
     * @param tagStatus project status
     * @return this builder
     */
    public Builder mapNode(String nodeId, String tagClassId, String equipmentClassId, String processUnit,
        String tagStatus) {
      nodeClassifications.put(requireText(nodeId, "nodeId"),
          new NodeClassification(tagClassId, equipmentClassId, processUnit, tagStatus));
      classAware = true;
      approvalCurrent = false;
      return this;
    }

    /**
     * Associates a property only with the specified tag class. Duplicate definitions are ambiguous.
     *
     * @param tagClassId functional class
     * @param propertyName canonical property
     * @param propertyId controlled property identifier
     * @param unitOfMeasureId unit for the supplied value, if applicable
     * @return this builder
     */
    public Builder mapProperty(String tagClassId, String propertyName, String propertyId, String unitOfMeasureId) {
      String owner = requireText(tagClassId, "tagClassId");
      String key = requireText(propertyName, "propertyName");
      PropertyDefinition definition = new PropertyDefinition(propertyId, unitOfMeasureId);
      if (classProperties.computeIfAbsent(owner, ignored -> new LinkedHashMap<>()).putIfAbsent(key,
          definition) != null) {
        throw new IllegalArgumentException("Duplicate property mapping for " + owner + " / " + key);
      }
      classAware = true;
      approvalCurrent = false;
      return this;
    }

    /**
     * Maps one property globally in V1. Conflicting definitions cannot be resolved without the tag class.
     *
     * @param propertyName canonical scalar name
     * @param propertyId exact property identifier
     * @param unitOfMeasureId exact unit identifier when applicable
     * @return this builder
     * @throws IllegalArgumentException for conflicting global definitions
     */
    public Builder mapProperty(String propertyName, String propertyId, String unitOfMeasureId) {
      String key = requireText(propertyName, "propertyName");
      PropertyDefinition definition = new PropertyDefinition(propertyId, unitOfMeasureId);
      PropertyDefinition previous = propertyDefinitions.putIfAbsent(key, definition);
      if (previous != null && (!previous.getPropertyId().equals(definition.getPropertyId())
          || !previous.getUnitOfMeasureId().equals(definition.getUnitOfMeasureId()))) {
        throw new IllegalArgumentException("Conflicting global property " + key + ". Use class-specific mappings");
      }
      approvalCurrent = false;
      return this;
    }

    /** Maps one canonical document external key to an exact CFIHOS document-type id. */
    public Builder mapDocument(String externalKey, String documentTypeId) {
      approvalCurrent = false;
      documentTypeIds.put(requireText(externalKey, "externalKey"), requireText(documentTypeId, "documentTypeId"));
      return this;
    }

    public Cfihos20ReferenceDataMapping build() {
      if (approvedForProject && (sourceUri.isEmpty() || sourceSha256.isEmpty())) {
        throw new IllegalStateException("Approved mappings require a controlled RDL source and SHA-256");
      }
      return new Cfihos20ReferenceDataMapping(this);
    }
  }

  private static String optionalText(String value) {
    return value == null ? "" : value.trim();
  }

  private static String requireText(String value, String name) {
    String result = optionalText(value);
    if (result.isEmpty()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
    return result;
  }

  private static String requireSha256(String value) {
    String result = requireText(value, "sha256").toLowerCase();
    if (!result.matches("[0-9a-f]{64}")) {
      throw new IllegalArgumentException("sha256 must contain exactly 64 hexadecimal characters");
    }
    return result;
  }

  private static String digest(byte[] content) {
    try {
      byte[] hash = MessageDigest.getInstance("SHA-256").digest(content);
      StringBuilder result = new StringBuilder();
      for (byte value : hash) {
        result.append(String.format("%02x", value & 0xff));
      }
      return result.toString();
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException("SHA-256 is not available", ex);
    }
  }
}

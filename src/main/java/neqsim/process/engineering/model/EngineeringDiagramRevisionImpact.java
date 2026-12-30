package neqsim.process.engineering.model;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Deterministic semantic-object, sheet, and drawing impact between two controlled diagram revisions. */
public final class EngineeringDiagramRevisionImpact implements Serializable {
  private static final long serialVersionUID = 1000L;
  private static final Gson GSON = new Gson();
  public static final String SCHEMA_VERSION = "neqsim_engineering_diagram_revision_impact.v1";

  /** Comparison outcome. */
  public enum Status {
    /** No semantic-object content changed. */
    UNCHANGED,
    /** At least one semantic object was added, removed, or modified. */
    CHANGED
  }

  /** Relative difference below which a recalculated value counts as unchanged. */
  private static final double RELATIVE_TOLERANCE = 1.0e-4;

  /** One changed design or operating value. */
  public static final class ValueChange implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String objectId;
    private final String tag;
    private final String name;
    private final Double before;
    private final Double after;

    /**
     * Creates a change.
     *
     * @param objectId semantic object id
     * @param tag displayed tag
     * @param name value name with basis and unit
     * @param before baseline value, or null
     * @param after revised value, or null
     */
    private ValueChange(String objectId, String tag, String name, Double before, Double after) {
      this.objectId = objectId;
      this.tag = tag;
      this.name = name;
      this.before = before;
      this.after = after;
    }

    /** @return displayed tag */
    public String getTag() {
      return tag;
    }

    /** @return value name with its basis prefix and unit suffix */
    public String getName() {
      return name;
    }

    /** @return baseline value, or null when it was not recorded */
    public Double getBefore() {
      return before;
    }

    /** @return revised value, or null when it is no longer recorded */
    public Double getAfter() {
      return after;
    }

    /** @return true for a design input, false for a simulation result */
    public boolean isDesignValue() {
      return name.startsWith("design.");
    }

    /** @return machine-readable change */
    private Map<String, Object> toMap() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      result.put("semanticObjectId", objectId);
      result.put("tag", tag);
      result.put("name", name);
      result.put("before", before);
      result.put("after", after);
      return result;
    }
  }

  private final List<ValueChange> valueChanges;
  private final String documentSetId;
  private final String plantId;
  private final String baselineRevision;
  private final String revisedRevision;
  private final String baselineFingerprint;
  private final String revisedFingerprint;
  private final Status status;
  private final List<String> addedSemanticObjectIds;
  private final List<String> removedSemanticObjectIds;
  private final List<String> modifiedSemanticObjectIds;
  private final List<String> affectedSheetIds;
  private final List<String> affectedDrawingIds;

  private EngineeringDiagramRevisionImpact(EngineeringDiagramDocumentSet baseline,
      EngineeringDiagramDocumentSet revised, List<String> addedIds, List<String> removedIds, List<String> modifiedIds,
      List<String> sheetIds, List<String> drawingIds, List<ValueChange> changes) {
    this.valueChanges = Collections.unmodifiableList(new ArrayList<ValueChange>(changes));
    this.documentSetId = baseline.getId();
    this.plantId = baseline.getPlantId();
    this.baselineRevision = baseline.getRevision();
    this.revisedRevision = revised.getRevision();
    this.baselineFingerprint = String.valueOf(baseline.toMap().get("fingerprint"));
    this.revisedFingerprint = String.valueOf(revised.toMap().get("fingerprint"));
    this.addedSemanticObjectIds = immutableStrings(addedIds);
    this.removedSemanticObjectIds = immutableStrings(removedIds);
    this.modifiedSemanticObjectIds = immutableStrings(modifiedIds);
    this.affectedSheetIds = immutableStrings(sheetIds);
    this.affectedDrawingIds = immutableStrings(drawingIds);
    this.status = addedIds.isEmpty() && removedIds.isEmpty() && modifiedIds.isEmpty() ? Status.UNCHANGED
        : Status.CHANGED;
  }

  /**
   * Compares two revisions of the same controlled diagram document set.
   *
   * <p>
   * Impact is based on canonical semantic-object content, including reviewed designations, and on the recorded design
   * and operating values. Values are compared only when both revisions record them, with a relative tolerance of 1e-4.
   * Added, removed, and modified object identities are projected to every sheet and drawing that contains the object in
   * either revision.
   * </p>
   *
   * @param baseline controlled baseline revision
   * @param revised controlled revised revision
   * @return deterministic revision impact
   */
  public static EngineeringDiagramRevisionImpact compare(EngineeringDiagramDocumentSet baseline,
      EngineeringDiagramDocumentSet revised) {
    if (baseline == null || revised == null) {
      throw new IllegalArgumentException("baseline and revised must not be null");
    }
    if (!baseline.getId().equals(revised.getId()) || !baseline.getPlantId().equals(revised.getPlantId())) {
      throw new IllegalArgumentException("Revision impact requires the same document-set and plant identity");
    }
    Map<String, EngineeringDiagramDocumentSet.SemanticObject> baselineObjects = semanticObjectsById(baseline);
    Map<String, EngineeringDiagramDocumentSet.SemanticObject> revisedObjects = semanticObjectsById(revised);
    Set<String> allIds = new TreeSet<String>();
    allIds.addAll(baselineObjects.keySet());
    allIds.addAll(revisedObjects.keySet());
    List<String> added = new ArrayList<String>();
    List<String> removed = new ArrayList<String>();
    List<String> modified = new ArrayList<String>();
    for (String objectId : allIds) {
      EngineeringDiagramDocumentSet.SemanticObject before = baselineObjects.get(objectId);
      EngineeringDiagramDocumentSet.SemanticObject after = revisedObjects.get(objectId);
      if (before == null) {
        added.add(objectId);
      } else if (after == null) {
        removed.add(objectId);
      } else if (!GSON.toJson(before.toMap()).equals(GSON.toJson(after.toMap()))) {
        modified.add(objectId);
      }
    }
    List<ValueChange> values = valueChanges(baseline, revised, revisedObjects);
    for (ValueChange change : values) {
      if (!modified.contains(change.objectId)) {
        modified.add(change.objectId);
      }
    }
    Collections.sort(modified);
    Set<String> changedIds = new TreeSet<String>();
    changedIds.addAll(added);
    changedIds.addAll(removed);
    changedIds.addAll(modified);
    Set<String> sheets = new TreeSet<String>();
    Set<String> drawings = new TreeSet<String>();
    collectAffectedViews(baseline, changedIds, sheets, drawings);
    collectAffectedViews(revised, changedIds, sheets, drawings);
    return new EngineeringDiagramRevisionImpact(baseline, revised, added, removed, modified,
        new ArrayList<String>(sheets), new ArrayList<String>(drawings), values);
  }

  /**
   * Compares recorded values of objects that exist in both revisions. Nozzles repeat the values of their equipment and
   * are left out, so one change is reported once.
   *
   * @param baseline baseline revision
   * @param revised revised revision
   * @param objects revised objects by id
   * @return changes in object and name order
   */
  private static List<ValueChange> valueChanges(EngineeringDiagramDocumentSet baseline,
      EngineeringDiagramDocumentSet revised, Map<String, EngineeringDiagramDocumentSet.SemanticObject> objects) {
    List<ValueChange> result = new ArrayList<ValueChange>();
    Map<String, Map<String, Double>> before = baseline.getEngineeringValues();
    Map<String, Map<String, Double>> after = revised.getEngineeringValues();
    for (Map.Entry<String, Map<String, Double>> entry : after.entrySet()) {
      Map<String, Double> old = before.get(entry.getKey());
      EngineeringDiagramDocumentSet.SemanticObject object = objects.get(entry.getKey());
      if (old == null || object == null || entry.getKey().startsWith("nozzle:")) {
        continue;
      }
      Set<String> names = new TreeSet<String>(old.keySet());
      names.addAll(entry.getValue().keySet());
      for (String name : names) {
        Double first = old.get(name);
        Double second = entry.getValue().get(name);
        if (first == null || second == null || Math.abs(first.doubleValue() - second.doubleValue()) > RELATIVE_TOLERANCE
            * Math.max(1.0e-6, Math.max(Math.abs(first.doubleValue()), Math.abs(second.doubleValue())))) {
          result.add(new ValueChange(entry.getKey(), object.getLabel(), name, first, second));
        }
      }
    }
    return result;
  }

  /** @return changed design and operating values, in object and name order */
  public List<ValueChange> getValueChanges() {
    return valueChanges;
  }

  public String getDocumentSetId() {
    return documentSetId;
  }

  public String getPlantId() {
    return plantId;
  }

  public String getBaselineRevision() {
    return baselineRevision;
  }

  public String getRevisedRevision() {
    return revisedRevision;
  }

  public String getBaselineFingerprint() {
    return baselineFingerprint;
  }

  public String getRevisedFingerprint() {
    return revisedFingerprint;
  }

  public Status getStatus() {
    return status;
  }

  public List<String> getAddedSemanticObjectIds() {
    return immutableStrings(addedSemanticObjectIds);
  }

  public List<String> getRemovedSemanticObjectIds() {
    return immutableStrings(removedSemanticObjectIds);
  }

  public List<String> getModifiedSemanticObjectIds() {
    return immutableStrings(modifiedSemanticObjectIds);
  }

  public List<String> getAffectedSheetIds() {
    return immutableStrings(affectedSheetIds);
  }

  public List<String> getAffectedDrawingIds() {
    return immutableStrings(affectedDrawingIds);
  }

  /** @return deterministic machine-readable revision-impact representation */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("schemaVersion", SCHEMA_VERSION);
    result.put("documentSetId", documentSetId);
    result.put("plantId", plantId);
    result.put("baselineRevision", baselineRevision);
    result.put("revisedRevision", revisedRevision);
    result.put("baselineFingerprint", baselineFingerprint);
    result.put("revisedFingerprint", revisedFingerprint);
    result.put("status", status.name());
    result.put("addedSemanticObjectIds", immutableStrings(addedSemanticObjectIds));
    result.put("removedSemanticObjectIds", immutableStrings(removedSemanticObjectIds));
    result.put("modifiedSemanticObjectIds", immutableStrings(modifiedSemanticObjectIds));
    List<Map<String, Object>> changes = new ArrayList<Map<String, Object>>();
    for (ValueChange change : valueChanges) {
      changes.add(change.toMap());
    }
    result.put("valueChanges", changes);
    result.put("affectedSheetIds", immutableStrings(affectedSheetIds));
    result.put("affectedDrawingIds", immutableStrings(affectedDrawingIds));
    result.put("fingerprint", fingerprint(result));
    return result;
  }

  /** @return pretty-printed deterministic JSON */
  public String toJson() {
    return new GsonBuilder().setPrettyPrinting().create().toJson(toMap());
  }

  private static Map<String, EngineeringDiagramDocumentSet.SemanticObject> semanticObjectsById(
      EngineeringDiagramDocumentSet set) {
    Map<String, EngineeringDiagramDocumentSet.SemanticObject> result = new TreeMap<String, EngineeringDiagramDocumentSet.SemanticObject>();
    for (EngineeringDiagramDocumentSet.SemanticObject object : set.getSemanticObjects()) {
      result.put(object.getId(), object);
    }
    return result;
  }

  private static void collectAffectedViews(EngineeringDiagramDocumentSet set, Set<String> objectIds,
      Set<String> sheetIds, Set<String> drawingIds) {
    for (EngineeringDiagramDocumentSet.Drawing drawing : set.getDrawings()) {
      boolean drawingAffected = false;
      for (EngineeringDiagramDocumentSet.Sheet sheet : drawing.getSheets()) {
        if (!Collections.disjoint(sheet.getObjectNodeIds(), objectIds)) {
          sheetIds.add(sheet.getId());
          drawingAffected = true;
        }
      }
      if (drawingAffected) {
        drawingIds.add(drawing.getId());
      }
    }
  }

  private static List<String> immutableStrings(List<String> values) {
    return Collections.unmodifiableList(new ArrayList<String>(values));
  }

  private static String fingerprint(Map<String, Object> map) {
    Map<String, Object> content = new LinkedHashMap<String, Object>(map);
    content.remove("fingerprint");
    String json = new GsonBuilder().create().toJson(content);
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest(json.getBytes(StandardCharsets.UTF_8));
      StringBuilder result = new StringBuilder();
      for (byte value : hash) {
        result.append(String.format("%02x", value & 0xff));
      }
      return result.toString();
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is not available", exception);
    }
  }
}

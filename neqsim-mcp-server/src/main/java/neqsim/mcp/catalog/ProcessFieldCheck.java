package neqsim.mcp.catalog;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import neqsim.mcp.catalog.InputFieldCheck.UnusedField;

/**
 * Finds the fields of a process definition that the process tool does not read, outside the fluids and the units.
 *
 * <p>
 * The process builder looks up the fields that it knows and never sees the others. A misspelled {@code interAreaLinks}
 * therefore gives a plant with unconnected areas, and a misspelled {@code recycleDesign} gives the default control
 * margin. The same happens to a correct name at the wrong level, because the top of a single process, the top of a
 * plant with {@code areas}, and an area read different fields.
 * </p>
 *
 * <p>
 * The check has two parts. First, each name at the top and in each area is looked up in the list of its level. A name
 * that belongs to another level gets a message that says where it is read. Second, the blocks with a complete schema
 * are compared with it, entry by entry. The fluids are checked by
 * {@link InputFieldCheck#findProcessFluidFields(JsonObject)}, and the validator and the builder refuse unknown fields
 * of a unit.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class ProcessFieldCheck {
  /** Name of the process tool. */
  static final String TOOL = "run_process";

  /** Field that holds the areas of a plant. */
  private static final String AREAS = "areas";

  /**
   * Fields that the process builder reads, for a single process or for one area. {@code metadata} and
   * {@code dataConnections} are advisory data. {@code allowUnresolvedInlets} belongs to the error for a missing
   * connection (EvenSol/NeqSim-Colab#979), and has no effect in a version without that error.
   */
  private static final Set<String> BUILDER_FIELDS = names("fluid", "fluids", "process", "connections", "autoRun",
      "designCapacities", "equipmentDesign", "metadata", "dataConnections", "allowUnresolvedInlets");

  /** Fields that are read at the top, with and without areas. */
  private static final Set<String> TOP_FIELDS = names("autoRun", "antiSurgeSystems", "autoSizing", "controlPhilosophy",
      "highPressureTrip", "reliefCases", "maxDischargeTemperature_C", "includeStreamSummary", "includeDesignReport",
      "includeOperatingReport", "includeEquipmentList", "equipmentListOptions", "includeFullReport", "includeDrawio",
      "allowDrawioWarnings", "metadata");

  /** Fields at the top that only a plant with areas reads. */
  private static final Set<String> PLANT_FIELDS = names(AREAS, "interAreaLinks", "maxIterations", "flowTolerance",
      "temperatureTolerance", "pressureTolerance", "runStep");

  /**
   * Execution switches that the export of a plant writes. They decide how fast a plant is solved and not what is
   * solved, so a definition that NeqSim wrote itself gives no warning.
   */
  private static final Set<String> EXPORTED_SWITCHES = names("useOptimizedExecution", "preventNestedParallelExecution",
      "useAdaptiveModelParallelism", "useIncrementalAreaExecution", "useFastRecycleConvergence",
      "useCoordinatedRecycleAcceleration", "useFlashWarmStart");

  /** Blocks with a schema that lists every field of their entries. */
  private static final List<String> TOP_BLOCKS = List.of("antiSurgeSystems", "autoSizing", "interAreaLinks",
      "controlPhilosophy", "highPressureTrip");

  /**
   * Utility class.
   */
  private ProcessFieldCheck() {
  }

  /**
   * Finds the fields that the process tool does not read.
   *
   * @param definition process definition, with one process or with {@code areas}
   * @return unused fields with their path in the definition, empty when all are read
   */
  public static List<UnusedField> find(JsonObject definition) {
    List<UnusedField> unused = new ArrayList<>(findAtTop(definition));
    Set<String> skipped = new LinkedHashSet<>();
    unused.forEach(field -> skipped.add(field.name()));
    for (String block : TOP_BLOCKS) {
      // The entries of a block that is not read at all do not matter.
      if (!skipped.contains(block)) {
        unused.addAll(findInBlock(definition, block));
      }
    }
    if (!hasAreas(definition)) {
      unused.addAll(findInBlock(definition, "connections"));
      return unused;
    }
    for (Map.Entry<String, JsonElement> area : definition.getAsJsonObject(AREAS).entrySet()) {
      if (area.getValue().isJsonObject()) {
        for (UnusedField field : findInArea(area.getValue().getAsJsonObject())) {
          unused.add(new UnusedField(AREAS + "." + area.getKey() + "." + field.path(), field.name(), field.suggestion(),
              field.selected()));
        }
      }
    }
    return unused;
  }

  /**
   * Finds the fields at the top of a process definition that the process tool does not read.
   *
   * @param definition process definition, with one process or with {@code areas}
   * @return unused fields, without the fields inside blocks and areas
   */
  public static List<UnusedField> findAtTop(JsonObject definition) {
    Set<String> known = new LinkedHashSet<>(TOP_FIELDS);
    if (hasAreas(definition)) {
      known.addAll(PLANT_FIELDS);
      known.addAll(EXPORTED_SWITCHES);
      return findAtLevel(definition, known, BUILDER_FIELDS, "beside 'areas', only inside each area");
    }
    known.addAll(BUILDER_FIELDS);
    return findAtLevel(definition, known, PLANT_FIELDS, "without 'areas'");
  }

  /**
   * Finds the fields of one area that are not read.
   *
   * @param area definition of the area
   * @return unused fields with their path in the area
   */
  private static List<UnusedField> findInArea(JsonObject area) {
    Set<String> atTop = new LinkedHashSet<>(TOP_FIELDS);
    atTop.addAll(PLANT_FIELDS);
    List<UnusedField> unused = new ArrayList<>(
        findAtLevel(area, BUILDER_FIELDS, atTop, "inside an area, only beside 'areas'"));
    unused.addAll(findInBlock(area, "connections"));
    return unused;
  }

  /**
   * Finds the fields of one level that are not read.
   *
   * @param level object to check
   * @param known fields that are read here
   * @param elsewhere fields that are read at another level
   * @param where says where a field of another level is not read, and where it is
   * @return unused fields, without free notes and without names that start with an underscore
   */
  private static List<UnusedField> findAtLevel(JsonObject level, Set<String> known, Set<String> elsewhere,
      String where) {
    List<UnusedField> unused = new ArrayList<>();
    for (UnusedField field : InputFieldCheck.findUnknown(level, "", known)) {
      if (elsewhere.contains(field.name())) {
        unused.add(new UnusedField(field.path(), field.name(), null, where));
      } else if (!field.name().startsWith("_")) {
        unused.add(field);
      }
    }
    return unused;
  }

  /**
   * Compares a block with its schema.
   *
   * @param owner object with the block
   * @param block name of the block
   * @return unused fields in the block, empty when there is no such block
   */
  private static List<UnusedField> findInBlock(JsonObject owner, String block) {
    List<UnusedField> unused = new ArrayList<>();
    if (owner.has(block)) {
      JsonObject schema = InputFieldCheck.schemaOf(TOOL).getAsJsonObject("properties").getAsJsonObject(block);
      InputFieldCheck.collect(schema, owner.get(block), block, Collections.emptySet(), unused);
    }
    return unused;
  }

  /**
   * Tells whether a definition describes a plant with several areas.
   *
   * @param definition process definition
   * @return true when {@code areas} is an object
   */
  private static boolean hasAreas(JsonObject definition) {
    return definition.has(AREAS) && definition.get(AREAS).isJsonObject();
  }

  /**
   * Makes a set that keeps the order, so that suggestions do not depend on hashing.
   *
   * @param names field names
   * @return read-only set
   */
  private static Set<String> names(String... names) {
    return Collections.unmodifiableSet(new LinkedHashSet<>(List.of(names)));
  }
}

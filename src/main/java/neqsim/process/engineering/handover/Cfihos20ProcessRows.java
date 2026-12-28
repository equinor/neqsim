package neqsim.process.engineering.handover;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import neqsim.process.engineering.designcase.EngineeringCaseSheet;
import neqsim.process.engineering.designcase.SteadyStateIntake;
import neqsim.process.engineering.handover.Cfihos20HandoverReport.Finding;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.PropertyDefinition;
import neqsim.process.engineering.model.EngineeringGraph;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.SimulationResult;

/**
 * NeqSim's provisional process staging profile. A case-local runtime name identifies an activity, while the registered
 * tag links that activity across cases. The first directed edge identifies a stream within a case. These cardinalities
 * follow strict single-area intake and require confirmation for each target system.
 *
 * @author NeqSim development team
 * @version 1.0
 */
final class Cfihos20ProcessRows {
  private final JsonObject template;
  private final List<EngineeringCaseSheet> sheets;
  private final Map<String, String> omissions;
  private final List<List<String>> cases = new ArrayList<>();
  private final List<List<String>> activities = new ArrayList<>();
  private final List<List<String>> streams = new ArrayList<>();
  private final List<List<String>> values = new ArrayList<>();
  private final List<List<String>> exclusions = new ArrayList<>();

  /**
   * Keeps the supplied inputs local to a single synchronous export.
   *
   * @param template canonical equipment template
   * @param sheets engineering input cases
   * @param omissions registered material-study exclusions
   */
  Cfihos20ProcessRows(JsonObject template, List<EngineeringCaseSheet> sheets, Map<String, String> omissions) {
    this.template = template;
    this.sheets = sheets;
    this.omissions = omissions;
  }

  /**
   * Orders cases by stable key, independent of caller ordering. A duplicate is ambiguous even if the two sheets happen
   * to contain the same values, so reject the batch before selecting either one.
   *
   * @param graph project register
   * @param mapping class-specific definitions
   * @param check shared export-local RDL cache
   * @param tags staged tag records
   * @param gaps shared gap register
   * @param findings shared assessment
   */
  void collect(EngineeringGraph graph, Cfihos20ReferenceDataMapping mapping, Cfihos20RdlCheck check,
      List<List<String>> tags, List<List<String>> gaps, List<Finding> findings) {
    if (template == null || omissions == null || sheets == null || sheets.isEmpty()
        || sheets.stream().anyMatch(java.util.Objects::isNull)) {
      reject(graph.getProjectId(), "MISSING_PROCESS_INPUT", "Supply template, case sheets and exclusions", gaps,
          findings);
      return;
    }
    Map<String, EngineeringCaseSheet> ordered = new TreeMap<>();
    for (EngineeringCaseSheet sheet : sheets) {
      if (ordered.put(sheet.getCaseId(), sheet) != null) {
        reject(sheet.getCaseId(), "DUPLICATE_PROCESS_CASE", "Require unique case identifiers", gaps, findings);
        return;
      }
    }
    Set<String> staged = new HashSet<>();
    for (List<String> tag : tags) {
      staged.add(tag.get(0));
    }
    for (EngineeringCaseSheet sheet : ordered.values()) {
      SimulationResult prepared = SteadyStateIntake.prepareFromGraph(template, sheet, graph, omissions);
      if (!prepared.isSuccess()) {
        reject(sheet.getCaseId(), "INVALID_PROCESS_CASE", prepared.getErrors().toString(), gaps, findings);
        continue;
      }
      try {
        append(graph, sheet, prepared, staged, mapping, check);
      } catch (IllegalArgumentException ex) {
        reject(sheet.getCaseId(), "INVALID_PROCESS_LINK", ex.getMessage(), gaps, findings);
      }
    }
  }

  /**
   * Resolves references against emitted tags, never just the input graph. Buffer each case until all joins and quantity
   * mappings pass so a rejected asset cannot leave a dangling stream or a partial case.
   *
   * @param graph merged graph
   * @param sheet source case
   * @param prepared strict intake result for this case
   * @param staged tag ids in the package
   * @param mapping functional tag property definitions
   * @param check reference data checks
   */
  private void append(EngineeringGraph graph, EngineeringCaseSheet sheet, SimulationResult prepared, Set<String> staged,
      Cfihos20ReferenceDataMapping mapping, Cfihos20RdlCheck check) {
    String id = sheet.getCaseId();
    JsonObject evidence = prepared.getMetadata().getAsJsonObject("engineeringIntake");
    Map<String, String> owners = new HashMap<>();
    for (Map.Entry<String, JsonElement> binding : evidence.getAsJsonObject("bindings").entrySet()) {
      require(staged.contains(binding.getKey()), "Unstaged tag " + binding.getKey());
      String name = binding.getValue().getAsJsonArray().get(0).getAsString();
      require(owners.put(name, binding.getKey()) == null, "Ambiguous activity " + name);
    }
    List<List<String>> units = new ArrayList<>();
    for (JsonElement item : template.getAsJsonArray("process")) {
      JsonObject unit = item.getAsJsonObject();
      String name = unit.get("name").getAsString();
      String type = unit.get("type").getAsString();
      require(owners.containsKey(name), "Missing activity owner " + name);
      String tear = "";
      if ("Recycle".equals(type)) {
        // The case may have assigned the tear. The actual return is authoritative, not the template default.
        Recycle recycle = (Recycle) prepared.getProcessSystem().getUnit(name);
        tear = recycle.getOutletStream().getName();
        require(owners.containsKey(tear), "Missing tear activity " + tear);
      }
      units.add(Arrays.asList(id, name, type, owners.get(name), tear));
    }
    List<List<String>> paths = new ArrayList<>();
    for (Map.Entry<String, JsonElement> entry : evidence.getAsJsonObject("materialPaths").entrySet()) {
      JsonObject path = entry.getValue().getAsJsonObject();
      String source = path.get("source").getAsString();
      String target = path.get("consumer").getAsString();
      // Strict intake excludes dots in unit names. A bare reference denotes a feed or a tear stream.
      int dot = source.indexOf('.');
      String from = dot < 0 ? source : source.substring(0, dot);
      String port = dot < 0 ? "outlet" : source.substring(dot + 1);
      require(owners.containsKey(from) && owners.containsKey(target), "Missing stream endpoint " + entry.getKey());
      paths.add(Arrays.asList(id, entry.getKey(), from, port, target, path.get("edges").toString()));
    }
    List<List<String>> inputs = new ArrayList<>();
    for (JsonElement input : sheet.toJsonObject().getAsJsonArray("inputs")) {
      inputs.add(value(id, input.getAsJsonObject(), owners, mapping, check));
    }
    for (String tag : omissions.keySet()) {
      require(staged.contains(tag), "Unstaged exclusion " + tag);
    }

    units.sort(Comparator.comparing(row -> row.get(1)));
    paths.sort(Comparator.comparing(row -> row.get(1)));
    inputs.sort(Comparator.<List<String>, String>comparing(row -> row.get(1)).thenComparing(row -> row.get(2)));
    cases.add(Arrays.asList(id, graph.getProjectId(), graph.getRevision()));
    activities.addAll(units);
    streams.addAll(paths);
    values.addAll(inputs);
    new TreeMap<>(omissions).forEach((tag, reason) -> exclusions.add(Arrays.asList(id, tag, reason)));
  }

  /**
   * Retains the supplied scalar and engineering unit as a pair. Include the exact unit in the mapping key because
   * dimension checks alone cannot distinguish kPa from bar, or gauge pressure from absolute pressure. Solver controls
   * and structural choices belong to the case but do not represent physical tag properties.
   *
   * @param id case identifier
   * @param input validated sheet entry
   * @param owners activity to tag ids
   * @param mapping project mapping
   * @param check reference data checks
   * @return one input row with its original evidence
   */
  private static List<String> value(String id, JsonObject input, Map<String, String> owners,
      Cfihos20ReferenceDataMapping mapping, Cfihos20RdlCheck check) {
    String target = input.get("target").getAsString();
    String field = input.get("field").getAsString();
    require(owners.containsKey(target), "Unknown activity " + target);
    JsonElement value = input.get("value");
    String scalar = value.isJsonArray() ? value.getAsJsonArray().get(0).getAsString() : value.getAsString();
    String unit = value.isJsonArray() ? value.getAsJsonArray().get(1).getAsString() : "";
    String property = "";
    String uom = "";
    String role = "CHOICE";
    if ("maxIterations".equals(field) || "tolerance".equals(field)) {
      role = "SOLVER";
    } else if (value.isJsonArray()) {
      role = "QUANTITY";
      String owner = mapping.getNodeClassification(owners.get(target)).getTagClassId();
      String key = "case." + field + "[" + unit + "]";
      PropertyDefinition definition = mapping.getPropertyDefinition(owner, key);
      require(definition != null && !definition.getUnitOfMeasureId().isEmpty(),
          "Missing mapping " + owner + " / " + key);
      String error = check.property(owner, definition);
      require(error == null, error + " for " + owner + " / " + key);
      property = definition.getPropertyId();
      uom = definition.getUnitOfMeasureId();
    }
    return Arrays.asList(id, target, field, role, scalar, unit, property, uom, input.get("source").getAsString(),
        input.get("revision").getAsString(), input.get("assumed").getAsString(), input.get("approval").getAsString());
  }

  /**
   * Prevents release of records that reference a missing parent.
   *
   * @param condition required relationship
   * @param message diagnostic
   */
  private static void require(boolean condition, String message) {
    if (!condition) {
      throw new IllegalArgumentException(message);
    }
  }

  /**
   * Records the same rejection in both public diagnostics.
   *
   * @param id case or project key
   * @param code diagnostic category
   * @param detail reason to resolve before re-export
   * @param gaps reconciliation records
   * @param findings assessment entries
   */
  private static void reject(String id, String code, String detail, List<List<String>> gaps, List<Finding> findings) {
    gaps.add(Arrays.asList(id, "PROCESS_CASE", id, code, detail));
    findings.add(new Finding("BLOCKER", code, id, detail, "Correct the process input and stage the case again"));
  }

  /**
   * Adds the normalized tables to the same inventory and digest chain as the existing tag tables.
   *
   * @param directory package location
   * @param files manifest payloads
   * @param counts assessment row counts
   * @throws IOException on write failure
   */
  void write(Path directory, Map<String, Path> files, Map<String, Integer> counts) throws IOException {
    String file = "cfihos-process-cases.csv";
    files.put(file, Cfihos20HandoverExporter.writeCsv(directory.resolve(file),
        Arrays.asList("case_id", "project_id", "revision"), cases));
    file = "cfihos-activities.csv";
    files.put(file, Cfihos20HandoverExporter.writeCsv(directory.resolve(file),
        Arrays.asList("case_id", "activity_id", "type", "tag_id", "tear_activity_id"), activities));
    file = "cfihos-streams.csv";
    files.put(file,
        Cfihos20HandoverExporter.writeCsv(directory.resolve(file),
            Arrays.asList("case_id", "stream_id", "from_activity_id", "source_port", "to_activity_id", "edge_ids_json"),
            streams));
    file = "cfihos-case-values.csv";
    files
        .put(file,
            Cfihos20HandoverExporter
                .writeCsv(directory.resolve(file),
                    Arrays.asList("case_id", "activity_id", "field", "role", "value", "source_unit",
                        "cfihos_property_id", "cfihos_uom_id", "source", "source_revision", "assumed", "approval"),
                    values));
    file = "cfihos-case-omissions.csv";
    files.put(file, Cfihos20HandoverExporter.writeCsv(directory.resolve(file),
        Arrays.asList("case_id", "tag_id", "reason"), exclusions));
    counts.put("processCases", cases.size());
    counts.put("activities", activities.size());
    counts.put("streams", streams.size());
    counts.put("caseValues", values.size());
    counts.put("caseOmissions", exclusions.size());
  }
}

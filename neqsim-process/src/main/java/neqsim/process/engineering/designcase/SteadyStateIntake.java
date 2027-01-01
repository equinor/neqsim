package neqsim.process.engineering.designcase;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.process.engineering.model.EngineeringAssetIdentity;
import neqsim.process.engineering.model.EngineeringGraph;
import neqsim.process.engineering.model.EngineeringNode;
import neqsim.process.engineering.pid.PidElementType;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.JsonProcessBuilder;
import neqsim.process.processmodel.JsonProcessExporter;
import neqsim.process.processmodel.ProcessJsonValidator;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;
import neqsim.util.unit.PressureUnit;
import neqsim.util.unit.TemperatureUnit;

/**
 * Opt-in preparation of single-area steady separator trains from resolved engineering inputs. The ordinary builder
 * supports exploratory partial wiring. Here a missing branch, implicit phase or unapplied property blocks release of
 * the process. A successful result certifies only the checks documented in the engineering case guide, not convergence.
 *
 * @author NeqSim development team
 * @version 1.0
 */
public final class SteadyStateIntake {
  private final Map<String, JsonObject> units = new LinkedHashMap<>();
  private final Map<String, List<String>> inlets = new LinkedHashMap<>();
  private final Map<String, List<String>> downstream = new HashMap<>();
  private final Map<String, String> tears = new LinkedHashMap<>();
  private final Map<String, Double> outletBara = new LinkedHashMap<>();
  private final Map<String, Double> pressureDropBar = new HashMap<>();

  /** Creates a check local to one request. */
  private SteadyStateIntake() {
  }

  /**
   * Checks a canonical model without executing the process, even when the input requests autoRun.
   *
   * @param model resolved process definition with inline material connections
   * @return unrun process or diagnostics with no partially wired model
   */
  public static SimulationResult prepare(JsonObject model) {
    return new SteadyStateIntake().build(model, null, null, Collections.emptyMap());
  }

  /**
   * Checks the live material boundary immediately after running a process prepared by this class. Applies the study's
   * flow floor to connected streams, allowing an unused phase to be absent. Checks each independent train separately.
   * The result records rates at verification time and does not track subsequent edits.
   *
   * <p>
   * Call again after each run. This check does not run the process, verify component or energy closure, or establish
   * that an edited model still matches its original register.
   * </p>
   *
   * @param prepared successful strict intake result with its unchanged process, after a steady run
   * @param minimumActiveKgPerHour finite nonnegative flow that each connected stream must exceed, in kg/h
   * @param relativeTolerance maximum absolute external imbalance divided by fresh feed, from zero to less than one
   * @return result retaining the process and metadata with an added {@code engineeringMaterialBalance} snapshot, or
   * diagnostics without a process on failure
   */
  public static SimulationResult verifyMaterialBalance(SimulationResult prepared, double minimumActiveKgPerHour,
      double relativeTolerance) {
    try {
      if (prepared == null || !prepared.isSuccess() || prepared.getProcessSystem() == null) {
        throw new IllegalArgumentException("Expected a successful steady intake");
      }
      check(Double.isFinite(minimumActiveKgPerHour) && minimumActiveKgPerHour >= 0, "Invalid active flow floor");
      check(relativeTolerance >= 0 && relativeTolerance < 1, "Invalid relative mass tolerance");
      ProcessSystem process = prepared.getProcessSystem();
      check(process.getRunStatus().isCompleted() && process.getRunStatus().isSuccess()
          && process.getRunStatus().isConverged() && process.solved(), "Require a completed, converged steady run");
      JsonObject metadata = prepared.getMetadata();
      metadata.add("engineeringMaterialBalance",
          new SteadyMaterialBalance().verify(process, minimumActiveKgPerHour, relativeTolerance));
      return SimulationResult.success(process, prepared.getReportJson(), prepared.getWarnings(), metadata);
    } catch (RuntimeException ex) {
      return SimulationResult.error("STEADY_MATERIAL_BALANCE", "Cannot verify material balance: " + ex.getMessage(),
          "Check run status, active phase routes and external product rates");
    }
  }

  /**
   * Resolves a case against a merged register graph. Explicitly unmapped assets require a reason. Multiple drawing
   * occurrences share the registered asset's case bindings. Declared javaClass and valve function must agree with each
   * mapped runtime unit. Canonical inlets supply the wiring. The register may cover only some assets, but any supplied
   * material links, detailed segments and taps must agree. The graph and inputs are never modified.
   *
   * @param topology canonical single-area model
   * @param sheet case values and provenance
   * @param graph merged engineering register
   * @param omissions registered node ids mapped to reasons for exclusion from this steady study
   * @return unrun process with intake evidence or a failure with no process
   */
  public static SimulationResult prepare(JsonObject topology, EngineeringCaseSheet sheet, EngineeringGraph graph,
      Map<String, String> omissions) {
    if (sheet == null || graph == null || omissions == null) {
      return SimulationResult.error("MISSING_EVIDENCE", "Case, graph and omission register required",
          "Supply all inputs");
    }
    return new SteadyStateIntake().build(topology, sheet, graph, omissions);
  }

  /**
   * Projects a complete registered material graph onto a detached single-area equipment list. Explicit inlets and case
   * phase choices must agree with the graph. Mapped control valves represent a fixed steady pressure constraint. Use
   * the ordinary prepare overload for partial registers.
   *
   * @param topology canonical units, fluid definitions, specifications and ordered mixer inlets
   * @param sheet case values with provenance
   * @param graph merged asset graph with material links
   * @param omissions registered exclusions including passive lines and indicators
   * @return unrun process and path evidence or diagnostics without a process
   */
  public static SimulationResult prepareFromGraph(JsonObject topology, EngineeringCaseSheet sheet,
      EngineeringGraph graph, Map<String, String> omissions) {
    try {
      check(topology != null && sheet != null && graph != null && omissions != null,
          "Supply equipment, case, graph and omissions");
      JsonObject model = topology.deepCopy();
      SteadyMaterialProjection projection = new SteadyMaterialProjection(model, graph);
      JsonObject evidence = evidence(graph, sheet, omissions, projection.names());
      JsonObject resolved = projection.resolve(sheet, evidence);
      SimulationResult result = prepare(resolved);
      if (!result.isSuccess()) {
        return result;
      }
      return withEvidence(result, evidence, graph);
    } catch (RuntimeException ex) {
      return SimulationResult.error("MATERIAL_PROJECTION", "Cannot project graph: " + ex.getMessage(),
          "Check registered paths and case specifications");
    }
  }

  /**
   * Runs the shared validator, engineering checks and exact live wiring comparison in that order.
   *
   * @param topology canonical input
   * @param sheet optional operating case
   * @param graph optional register
   * @param omissions documented exclusions
   * @return validated construction result
   */
  private SimulationResult build(JsonObject topology, EngineeringCaseSheet sheet, EngineeringGraph graph,
      Map<String, String> omissions) {
    try {
      check(topology != null, "Missing model");
      JsonObject model = sheet == null ? topology.deepCopy() : sheet.resolve(topology);
      model.addProperty("autoRun", false);
      check(!model.has("areas") && !model.has("interAreaLinks") && !model.has("connections"),
          "Use a single area with inline connections");
      only(model, "model", "name", "process", "fluid", "fluids", "autoRun");
      ProcessJsonValidator.ValidationReport report = ProcessJsonValidator.validate(model.toString());
      check(report.isValid(), report.getErrors().toString());
      check(report.getWarnings().isEmpty(), report.getWarnings().toString());
      // The builder eagerly reads named fluids, even unused ones. Permit only portable sources here.
      if (model.has("fluids")) {
        for (Map.Entry<String, JsonElement> fluid : model.getAsJsonObject("fluids").entrySet()) {
          check(!fluid.getValue().getAsJsonObject().has("e300FilePath"), fluid.getKey() + ": embed E300 data");
        }
      }
      check(!model.has("fluid") || !model.getAsJsonObject("fluid").has("e300FilePath"), "Embed E300 data");
      index(model);
      checkNetwork(model);
      JsonObject evidence = graph == null ? null : evidence(graph, sheet, omissions, units.keySet());
      if (evidence != null) {
        new SteadyMaterialProjection(model, graph).verifyExplicit(evidence, inlets);
      }
      SimulationResult result = new JsonProcessBuilder().buildFromJsonObject(model);
      if (!result.isSuccess()) {
        return SimulationResult.failure(result.getErrors(), result.getWarnings());
      }
      check(!result.hasWarnings(), result.getWarnings().toString());
      checkLive(result.getProcessSystem());
      return evidence == null ? result : withEvidence(result, evidence, graph);
    } catch (RuntimeException ex) {
      return SimulationResult.error("STEADY_INTAKE", "Cannot prepare model: " + ex.getMessage(),
          "Resolve the indicated specification or connection before running");
    }
  }

  /**
   * Retains the builder metadata alongside the evidence for the selected study.
   *
   * @param result successful preparation
   * @param evidence detached mapping record
   * @param graph original register for checking both explicit and projected material paths
   * @return successful result including the mapping record
   */
  private static SimulationResult withEvidence(SimulationResult result, JsonObject evidence, EngineeringGraph graph) {
    verifyEquipment(result.getProcessSystem(), graph, evidence);
    JsonObject metadata = result.hasMetadata() ? result.getMetadata() : new JsonObject();
    metadata.add("engineeringIntake", evidence);
    return SimulationResult.success(result.getProcessSystem(), null, result.getWarnings(), metadata);
  }

  /**
   * A declared implementation is stronger evidence than the broad physical category. Compare the actual builder product
   * without loading classes from the register or inferring function from a drawing tag. Apply the same checks to
   * partial registers, where an asset may have several case-local targets.
   *
   * @param process prepared process with verified wiring
   * @param graph merged engineering register
   * @param evidence selected bindings and exclusions, augmented only for mapped throttles
   */
  private static void verifyEquipment(ProcessSystem process, EngineeringGraph graph, JsonObject evidence) {
    Map<String, ProcessEquipmentInterface> live = new HashMap<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      live.put(unit.getName(), unit);
    }
    JsonObject valves = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : evidence.getAsJsonObject("bindings").entrySet()) {
      EngineeringNode node = graph.getNode(entry.getKey());
      Object declared = node.getProperties().get("javaClass");
      for (JsonElement binding : entry.getValue().getAsJsonArray()) {
        String name = binding.getAsString();
        ProcessEquipmentInterface unit = live.get(name);
        String actual = unit.getClass().getName();
        if (declared != null && !declared.equals(actual)) {
          throw new IllegalArgumentException(
              node.getId() + ": registered javaClass " + declared + " differs from " + actual + " for " + name);
        }
        verifyValve(node, unit, valves);
      }
    }
    if (valves.size() != 0) {
      evidence.add("valveEvidence", valves);
    }
  }

  /**
   * A pressure constraint describes a steady letdown only. It cannot model a trip, a relief set point, a non-return
   * device or an isolation state. Allow a declared control valve only as a fixed pressure surrogate. The normal
   * operating position is independent of the actuator's position on loss of power.
   *
   * @param node registered owner of the case-local operation
   * @param unit live builder product
   * @param valves checked evidence by asset and runtime ID
   */
  private static void verifyValve(EngineeringNode node, ProcessEquipmentInterface unit, JsonObject valves) {
    Map<String, Object> properties = node.getProperties();
    Object role = properties.get("pidElementType");
    boolean throttle = unit.getClass() == ThrottlingValve.class;
    boolean valve = "VALVE".equals(properties.get("physicalCategory"));
    if (role != null) {
      PidElementType type;
      try {
        type = PidElementType.valueOf(role.toString());
      } catch (IllegalArgumentException ex) {
        throw new IllegalArgumentException(node.getId() + ": unknown pidElementType " + role, ex);
      }
      switch (type) {
      case CONTROL_VALVE:
        valve = true;
        break;
      case ISOLATION_VALVE:
      case SHUTDOWN_VALVE:
      case BLOWDOWN_VALVE:
      case CHECK_VALVE:
      case SAFETY_RELIEF_VALVE:
      case RUPTURE_DISK:
        throw new IllegalArgumentException(node.getId() + ": unsupported steady valve function " + type);
      default:
        check(!throttle && !valve, node.getId() + ": inconsistent pidElementType " + type);
        break;
      }
    }
    if (!throttle && !valve) {
      return;
    }
    check(throttle && node.getKind() == EngineeringNode.Kind.EQUIPMENT,
        node.getId() + ": expected a throttling valve for " + unit.getName());
    JsonObject record = new JsonObject();
    record.addProperty("javaClass", unit.getClass().getName());
    if (role != null) {
      record.addProperty("pidElementType", role.toString());
    }
    // Check both the DEXPI attribute and the register spelling so that neither masks a conflicting declaration.
    for (String field : List.of("NormalPosition", "normalPosition")) {
      Object position = properties.get(field);
      if (position != null) {
        check(position instanceof String && "Open".equalsIgnoreCase((String) position),
            node.getId() + ": " + field + " must be Open for a steady letdown, found " + position);
        record.addProperty("NormalPosition", "Open");
      }
    }
    if (!valves.has(node.getId())) {
      valves.add(node.getId(), new JsonObject());
    }
    valves.getAsJsonObject(node.getId()).add(unit.getName(), record);
  }

  /**
   * Indexes declarations before following references so forward tear streams work.
   *
   * @param model validated canonical JSON
   */
  private void index(JsonObject model) {
    for (JsonElement element : model.getAsJsonArray("process")) {
      JsonObject unit = element.getAsJsonObject();
      String name = text(unit, "name");
      String type = text(unit, "type");
      check(!name.contains(".") && name.equals(name.trim()), "Ambiguous unit name " + name);
      check(units.put(name, unit) == null, "Duplicate unit " + name);
      only(unit, name, "type", "name", "inlet", "inlets", "outlet", "properties", "fluidRef");
      check("Stream".equals(type) || !unit.has("fluidRef"), name + ": fluidRef belongs on the feed");
      List<String> refs = new ArrayList<>();
      if ("Stream".equals(type)) {
        check(!unit.has("inlet") && !unit.has("inlets"), name + ": unexpected feed inlet");
      } else if ("Mixer".equals(type)) {
        check(!unit.has("inlet") && unit.has("inlets") && unit.get("inlets").isJsonArray(),
            name + ": expected mixer inlets");
        for (JsonElement ref : unit.getAsJsonArray("inlets")) {
          check(ref.isJsonPrimitive() && ref.getAsJsonPrimitive().isString(), name + ": invalid inlet");
          refs.add(ref.getAsString());
        }
        check(refs.size() >= 2, name + ": expected at least two mixer inlets");
      } else {
        check(!unit.has("inlets"), name + ": expected one inlet");
        refs.add(text(unit, "inlet"));
      }
      if ("Recycle".equals(type)) {
        String tear = text(unit, "outlet");
        check(tears.put(tear, name) == null, "Multiple recycles claim " + tear);
      } else {
        check(!unit.has("outlet"), name + ": only a recycle can declare a tear");
      }
      inlets.put(name, refs);
      downstream.put(name, new ArrayList<>());
    }
  }

  /**
   * A steady loop must be reachable from fresh feed and must close through its declared tear. Removing the return arcs
   * must leave an acyclic graph. A duplicated material source requires explicit splitting outside this profile.
   *
   * @param model resolved model
   */
  private void checkNetwork(JsonObject model) {
    Set<String> feeds = new HashSet<>();
    Set<String> used = new HashSet<>();
    Map<String, Integer> degree = new HashMap<>();
    for (Map.Entry<String, JsonObject> item : units.entrySet()) {
      String name = item.getKey();
      JsonObject unit = item.getValue();
      String type = text(unit, "type");
      JsonObject props = unit.has("properties") ? unit.getAsJsonObject("properties") : new JsonObject();
      if ("Stream".equals(type)) {
        checkFeed(model, unit, props, name);
        if (!tears.containsKey(name)) {
          feeds.add(name);
        }
      } else {
        checkSpecs(name, type, props);
      }
      degree.put(name, inlets.get(name).size());
      for (String ref : inlets.get(name)) {
        String source = sourceOf(ref);
        check(used.add(ref), name + ": multiple consumers of " + ref);
        downstream.get(source).add(name);
      }
    }
    check(!feeds.isEmpty(), "No fresh feed boundary");
    if (units.size() > 1) {
      for (String feed : feeds) {
        check(!downstream.get(feed).isEmpty(), feed + ": unused fresh feed");
      }
    }
    // Kahn (1962), Topological sorting of large networks, doi:10.1145/368996.369025.
    // Start at feeds and tear guesses. A residual dependency means an uncut cycle.
    ArrayDeque<String> pending = new ArrayDeque<>();
    for (String id : units.keySet()) {
      if (degree.get(id) == 0) {
        pending.add(id);
      }
    }
    int visited = 0;
    while (!pending.isEmpty()) {
      visited++;
      for (String target : downstream.get(pending.remove())) {
        if (degree.merge(target, -1, Integer::sum) == 0) {
          pending.add(target);
        }
      }
    }
    check(visited == units.size(), "Uncut material cycle: declare a recycle and tear");
    for (Map.Entry<String, String> entry : tears.entrySet()) {
      String tear = entry.getKey();
      String recycle = entry.getValue();
      check(units.containsKey(tear) && "Stream".equals(text(units.get(tear), "type")),
          recycle + ": unknown tear stream " + tear);
      check(reachable(Collections.singleton(tear)).contains(recycle), recycle + ": open return through " + tear);
    }
    for (Map.Entry<String, String> entry : tears.entrySet()) {
      downstream.get(entry.getValue()).add(entry.getKey());
    }
    check(reachable(feeds).size() == units.size(), "Disconnected loop without fresh feed");
    checkPressureBasis();
    if (!tears.isEmpty()) {
      checkMaterialOutlets();
    }
  }

  /**
   * Every active return needs a path to a product. Summing steady mass balances across a closed region cancels its
   * internal flows, leaving no way to balance a positive inflow. This necessary condition does not guarantee a nonzero
   * phase flow or convergence.
   *
   * <p>
   * Walk upstream once from all units with an unused material port, including through restored tears. Any trapped
   * branch must reach a cycle, and every cycle contains a declared recycle after the cut graph passed the acyclicity
   * check. Report the affected returns in declaration order.
   * </p>
   */
  private void checkMaterialOutlets() {
    Set<String> draining = new HashSet<>();
    ArrayDeque<String> pending = new ArrayDeque<>();
    for (Map.Entry<String, JsonObject> entry : units.entrySet()) {
      String name = entry.getKey();
      // Each consumed phase contributes a separate edge, even when phases enter the same mixer.
      // A recycle's only outlet is already occupied by its restored edge to the tear stream.
      int ports = switch (text(entry.getValue(), "type")) {
      case "ThreePhaseSeparator" -> 3;
      case "Separator" -> 2;
      default -> 1;
      };
      if (downstream.get(name).size() < ports) {
        draining.add(name);
        pending.add(name);
      }
    }
    while (!pending.isEmpty()) {
      String name = pending.remove();
      String recycle = tears.get(name);
      if (recycle != null && draining.add(recycle)) {
        pending.add(recycle);
      }
      for (String ref : inlets.get(name)) {
        String source = sourceOf(ref);
        if (draining.add(source)) {
          pending.add(source);
        }
      }
    }
    for (String recycle : tears.values()) {
      check(draining.contains(recycle), recycle + ": no path to a material outlet");
    }
  }

  /**
   * Checks the steady pressure degrees of freedom after restoring return arcs. This is a local specification balance
   * for the supported train, assuming every declared branch carries material. An absolute outlet fixes downstream
   * pressure even while its own inlet is unknown. A tear seed only initializes the solver.
   *
   * <p>
   * Propagate each known pressure once. Passive operations preserve pressure, a specified loss subtracts from it and a
   * mixer takes the minimum as in {@code Mixer.mixStream()}. A residual cycle has no independent pressure setting. With
   * nonnegative losses it is either underdetermined or cannot sustain the specified drop. No flash, pressure iteration
   * or change to the supplied template is needed.
   * </p>
   */
  private void checkPressureBasis() {
    Map<String, Integer> remaining = new HashMap<>();
    Map<String, Double> inletBara = new HashMap<>();
    for (String name : units.keySet()) {
      // The recycle outlet is the tear's only physical inlet, absent from the cut material graph.
      remaining.put(name, tears.containsKey(name) ? 1 : inlets.get(name).size());
    }
    ArrayDeque<String> known = new ArrayDeque<>(outletBara.keySet());
    while (!known.isEmpty()) {
      String source = known.remove();
      double pressure = outletBara.get(source);
      for (String target : downstream.get(source)) {
        double inlet = inletBara.merge(target, pressure, Math::min);
        if (remaining.merge(target, -1, Integer::sum) != 0 || outletBara.containsKey(target)) {
          continue;
        }
        double drop = pressureDropBar.getOrDefault(target, 0.0);
        double outlet = inlet - drop;
        check(outlet > 0, target + ": nonpositive outlet from " + inlet + " bara minus " + drop + " bar");
        outletBara.put(target, outlet);
        known.add(target);
      }
    }
    // One bad return setting can reverse both the valve and compressor. Report both conflicts together.
    List<String> conflicts = new ArrayList<>();
    for (String name : units.keySet()) {
      check(remaining.get(name) == 0, name + ": unresolved pressure in recycle, specify an absolute outlet");
      String type = text(units.get(name), "type");
      if (!"ThrottlingValve".equals(type) && !"Compressor".equals(type)) {
        continue;
      }
      double inlet = inletBara.get(name);
      double outlet = outletBara.get(name);
      // Two conversions and a subtraction can round equivalent specifications in opposite directions.
      // Four units in the last place cover those roundings without introducing a process-scale tolerance.
      double rounding = 4.0 * Math.ulp(Math.max(inlet, outlet));
      if ("ThrottlingValve".equals(type) && outlet - inlet > rounding) {
        conflicts.add(name + ": valve cannot increase pressure from " + inlet + " to " + outlet + " bara");
      } else if ("Compressor".equals(type) && inlet - outlet > rounding) {
        conflicts.add(name + ": compressor cannot decrease pressure from " + inlet + " to " + outlet + " bara");
      }
    }
    check(conflicts.isEmpty(), String.join(", ", conflicts));
  }

  /**
   * Resolves the source node while retaining the original port for the live identity check.
   *
   * @param ref canonical material stream reference
   * @return upstream node after cutting recycle returns
   */
  private String sourceOf(String ref) {
    int dot = ref.indexOf('.');
    String source = dot < 0 ? ref : ref.substring(0, dot);
    check(units.containsKey(source), "Unknown source " + ref);
    JsonObject unit = units.get(source);
    String type = text(unit, "type");
    String port = dot < 0 ? "" : ref.substring(dot + 1);
    if ("Stream".equals(type)) {
      check(dot < 0, "Reference feed or tear by name: " + ref);
    } else if ("Separator".equals(type)) {
      check("gasOut".equals(port) || "liquidOut".equals(port), "Expected explicit separator phase: " + ref);
    } else if ("ThreePhaseSeparator".equals(type)) {
      check("gasOut".equals(port) || "oilOut".equals(port) || "waterOut".equals(port),
          "Expected explicit gas, oil or water phase: " + ref);
    } else {
      check("outlet".equals(port), "Expected explicit outlet: " + ref);
      if ("Recycle".equals(type)) {
        source = text(unit, "outlet");
        check(units.containsKey(source), "Unknown tear " + source);
      }
    }
    return source;
  }

  /**
   * Traverses material connections without recursion, including cyclic returns.
   *
   * @param roots traversal seeds
   * @return reachable equipment
   */
  private Set<String> reachable(Set<String> roots) {
    Set<String> seen = new HashSet<>(roots);
    ArrayDeque<String> queue = new ArrayDeque<>(roots);
    while (!queue.isEmpty()) {
      for (String target : downstream.get(queue.remove())) {
        if (seen.add(target)) {
          queue.add(target);
        }
      }
    }
    return seen;
  }

  /**
   * Requires explicit boundary conditions, including an initial guess on each tear stream.
   *
   * @param model canonical definition
   * @param unit stream definition
   * @param props stream properties
   * @param name boundary name
   */
  private void checkFeed(JsonObject model, JsonObject unit, JsonObject props, String name) {
    only(props, name, "flowRate", "temperature", "pressure");
    check(!unit.has("fluidRef") || model.has("fluids"), name + ": missing named fluids");
    JsonObject fluid = unit.has("fluidRef") && model.has("fluids")
        ? model.getAsJsonObject("fluids").getAsJsonObject(text(unit, "fluidRef"))
        : model.getAsJsonObject("fluid");
    check(fluid != null, name + ": missing fluid");
    if (fluid.has("e300")) {
      only(fluid, name, "e300", "pressure", "temperature", "multiPhaseCheck", "useVolumeCorrection");
    } else {
      only(fluid, name, "model", "components", "mixingRule", "pressure", "temperature", "multiPhaseCheck",
          "useVolumeCorrection");
      text(fluid, "model");
      JsonElement rule = fluid.get("mixingRule");
      check(rule != null && rule.isJsonPrimitive() && !rule.getAsString().trim().isEmpty(),
          name + ": specify mixingRule");
      check(fluid.has("components") && fluid.get("components").isJsonObject(), name + ": missing composition");
      double total = 0;
      for (Map.Entry<String, JsonElement> component : fluid.getAsJsonObject("components").entrySet()) {
        double amount = number(component.getValue(), component.getKey());
        check(amount >= 0, name + ": negative mole fraction");
        total += amount;
      }
      // Match the engineering hand-off profile's allowance for decimal rounding of mole fractions.
      check(Math.abs(total - 1.0) <= 1e-8, name + ": expected mole fractions summing to one");
    }
    for (String flag : Arrays.asList("multiPhaseCheck", "useVolumeCorrection")) {
      check(!fluid.has(flag) || (fluid.get(flag).isJsonPrimitive() && fluid.getAsJsonPrimitive(flag).isBoolean()),
          name + ": expected boolean " + flag);
    }
    quantity(props.has("temperature") ? props : fluid, "temperature", name);
    double pressure = quantity(props.has("pressure") ? props : fluid, "pressure", name);
    if (!tears.containsKey(name)) {
      outletBara.put(name, pressure);
    }
    JsonElement rate = props.get("flowRate");
    check(rate != null && rate.isJsonArray() && rate.getAsJsonArray().size() == 2,
        name + ": missing flowRate and unit");
    check(number(rate.getAsJsonArray().get(0), name) > 0
        && Arrays.asList("kg/hr", "kg/sec", "kg/min", "kg/day").contains(rate.getAsJsonArray().get(1).getAsString()),
        name + ": expected positive mass flow");
  }

  /**
   * Applies the minimum degrees-of-freedom rules of this steady pressure and temperature specification profile.
   *
   * @param name runtime name
   * @param type canonical type
   * @param props equipment settings
   */
  private void checkSpecs(String name, String type, JsonObject props) {
    switch (type) {
    case "Separator":
    case "ThreePhaseSeparator":
    case "Mixer":
      only(props, name);
      return;
    case "Recycle":
      only(props, name, "tolerance", "maxIterations");
      if (props.has("tolerance")) {
        check(number(props.get("tolerance"), name) > 0, name + ": expected positive tolerance");
      }
      if (props.has("maxIterations")) {
        double count = number(props.get("maxIterations"), name);
        check(count > 0 && count <= Integer.MAX_VALUE && count == Math.rint(count), name + ": invalid iteration limit");
      }
      return;
    case "Cooler":
    case "Heater":
      only(props, name, "outTemperature", "outletTemperature");
      check(props.has("outTemperature") != props.has("outletTemperature"), name + ": expected one temperature target");
      quantity(props, props.has("outTemperature") ? "outTemperature" : "outletTemperature", name);
      return;
    case "Compressor":
      only(props, name, "outletPressure", "isentropicEfficiency");
      outletBara.put(name, quantity(props, "outletPressure", name));
      double efficiency = number(props.get("isentropicEfficiency"), name + ".isentropicEfficiency");
      check(efficiency > 0 && efficiency <= 1, name + ": expected one isentropic efficiency in (0,1]");
      return;
    case "ThrottlingValve":
      only(props, name, "outletPressure", "deltaPressure");
      check(props.has("outletPressure") != props.has("deltaPressure"),
          name + ": specify one outlet pressure or pressure drop");
      if (props.has("outletPressure")) {
        outletBara.put(name, quantity(props, "outletPressure", name));
      } else {
        pressureDropBar.put(name, quantity(props, "deltaPressure", name));
      }
      return;
    default:
      throw new IllegalArgumentException(name + ": unsupported steady intake type " + type);
    }
  }

  /**
   * Checks canonical temperatures (K) and pressures (bara) or explicit value/unit pairs using shared conversions.
   *
   * @param props source of the specification
   * @param field requested property
   * @param name target name
   * @return temperature in K, absolute pressure in bara or differential pressure in bar
   */
  private static double quantity(JsonObject props, String field, String name) {
    JsonElement input = props.get(field);
    String path = name + "." + field;
    boolean temperature = field.toLowerCase(java.util.Locale.ROOT).contains("temperature");
    double value;
    if (input != null && input.isJsonArray()) {
      check(input.getAsJsonArray().size() == 2, path + ": expected [value, unit]");
      value = number(input.getAsJsonArray().get(0), path);
      String unit = input.getAsJsonArray().get(1).getAsString();
      if (temperature) {
        value = TemperatureUnit.convert(value, unit, "K");
      } else if ("deltaPressure".equals(field)) {
        value = PressureUnit.convertDifference(value, unit, "bara");
      } else {
        value = PressureUnit.convert(value, unit, "bara");
      }
    } else {
      check(!"deltaPressure".equals(field), path + ": explicit pressure difference unit required");
      value = number(input, path);
    }
    check(Double.isFinite(value) && value > 0, path + ": nonpositive state or pressure drop");
    return value;
  }

  /**
   * A reference must resolve to the exact Java stream consumed by the requested inlet. In particular an unknown
   * separator nozzle must never silently become the first outlet. A recycle and its tear are aliases.
   *
   * @param process newly constructed process
   */
  private void checkLive(ProcessSystem process) {
    Map<String, ProcessEquipmentInterface> live = new HashMap<>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      check(live.put(unit.getName(), unit) == null, "Duplicate runtime name " + unit.getName());
    }
    check(live.keySet().equals(units.keySet()), "Runtime equipment differs from declared equipment");
    Map<String, StreamInterface> streams = JsonProcessExporter.indexStreams(process);
    Set<StreamInterface> consumed = Collections.newSetFromMap(new IdentityHashMap<>());
    for (String name : units.keySet()) {
      ProcessEquipmentInterface unit = live.get(name);
      if (unit instanceof ThreePhaseSeparator) {
        streams.put(name + ".oilOut", ((ThreePhaseSeparator) unit).getOilOutStream());
      } else if (unit instanceof Recycle) {
        StreamInterface tear = ((Recycle) unit).getOutletStream();
        check(tear != null && tear == live.get(text(units.get(name), "outlet")), name + ": tear mismatch");
        streams.put(name + ".outlet", tear);
      }
    }
    for (Map.Entry<String, List<String>> row : inlets.entrySet()) {
      String name = row.getKey();
      List<StreamInterface> actual = live.get(name).getInletStreams();
      check(actual.size() == row.getValue().size(), name + ": incomplete inlet list");
      for (int i = 0; i < actual.size(); i++) {
        String ref = row.getValue().get(i);
        StreamInterface expected = streams.get(ref);
        check(expected != null && expected == actual.get(i), name + ": incorrect live inlet " + ref);
        check(consumed.add(expected), name + ": stream already consumed " + ref);
      }
    }
  }

  /**
   * Cross-checks the merged register against the case. No tag-based fallback or implicit dropping of an instrument.
   *
   * @param graph merged graph
   * @param sheet resolved case
   * @param omissions explicit reasons keyed by registered node id
   * @param names canonical runtime names in the selected model
   * @return retained case evidence
   */
  private static JsonObject evidence(EngineeringGraph graph, EngineeringCaseSheet sheet, Map<String, String> omissions,
      Set<String> names) {
    graph.validateAssetOccurrences();
    JsonObject result = new JsonObject();
    result.addProperty("projectId", graph.getProjectId());
    result.addProperty("revision", graph.getRevision());
    result.add("sheet", sheet.toJsonObject());
    JsonObject included = new JsonObject();
    JsonObject excluded = new JsonObject();
    for (EngineeringNode node : graph.getNodes().values()) {
      EngineeringAssetIdentity identity = node.getAssetIdentity();
      if (identity == null) {
        // A legacy drawing tag is not a register key. Do not skip a physical object or infer a match by name.
        switch (node.getKind()) {
        case EQUIPMENT:
        case INSTRUMENT:
        case LINE:
        case BOUNDARY:
          throw new IllegalArgumentException(node.getId() + ": missing register identity");
        default:
          break;
        }
        continue;
      }
      JsonArray targets = new JsonArray();
      for (Map<String, String> entry : identity.getBindings()) {
        if (sheet.getCaseId().equals(entry.get("designCaseId"))) {
          String target = entry.get("runtimeId");
          check(names.contains(target), node.getId() + ": missing runtime object " + target);
          targets.add(target);
        }
      }
      if (targets.size() == 0) {
        String reason = omissions.get(node.getId());
        check(reason != null && !reason.trim().isEmpty(), node.getId() + ": missing binding or omission reason");
        excluded.addProperty(node.getId(), reason);
      } else {
        included.add(node.getId(), targets);
      }
    }
    check(excluded.size() == omissions.size(), "Unknown or already mapped omission");
    result.add("bindings", included);
    result.add("omissions", excluded);
    return result;
  }

  /**
   * Rejects extensions outside this profile instead of accepting a model the study cannot verify.
   *
   * @param object declaration to check
   * @param name diagnostic context
   * @param allowed supported fields
   */
  private static void only(JsonObject object, String name, String... allowed) {
    List<String> fields = Arrays.asList(allowed);
    for (String key : object.keySet()) {
      check(fields.contains(key), name + ": unsupported field " + key);
    }
  }

  /**
   * Reads a finite numeric specification.
   *
   * @param value candidate value
   * @param path diagnostic path
   * @return finite value
   */
  private static double number(JsonElement value, String path) {
    check(value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
        && Double.isFinite(value.getAsDouble()), path + ": expected finite number");
    return value.getAsDouble();
  }

  /**
   * Reads an explicit identifier.
   *
   * @param object containing object
   * @param key member name
   * @return nonblank identifier
   */
  static String text(JsonObject object, String key) {
    JsonElement item = object.get(key);
    check(item != null && item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()
        && !item.getAsString().trim().isEmpty(), "Missing " + key);
    return item.getAsString();
  }

  /**
   * Stops before exposing an incomplete flowsheet.
   *
   * @param valid condition to require
   * @param message diagnostic
   */
  static void check(boolean valid, String message) {
    if (!valid) {
      throw new IllegalArgumentException(message);
    }
  }
}

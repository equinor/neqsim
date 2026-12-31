package neqsim.process.equipment.network;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import neqsim.process.equipment.network.LoopedPipeNetwork.NetworkElementType;
import neqsim.process.equipment.network.LoopedPipeNetwork.NetworkPipe;
import neqsim.process.equipment.network.LoopedPipeNetwork.PipeModelType;
import neqsim.process.equipment.network.LoopedPipeNetwork.SolverType;
import neqsim.process.equipment.network.LoopedPipeNetwork.TubingModel;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills.FlowRegime;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Solves a pressure-balanced well and flowline network from one JSON definition.
 *
 * <p>
 * The definition names the fluid, the nodes and the elements between them. Wells are written as an inflow element, a
 * tubing element and a choke; templates, manifolds and riser bases are junction nodes; flowlines and risers are pipe
 * elements. The network is built with the public {@link LoopedPipeNetwork} builder methods and solved with its
 * Newton-Raphson solver. The result reports convergence, node pressures and the rate, pressure loss and model status of
 * every element.
 * </p>
 *
 * <p>
 * The single static entry point takes and returns JSON text, so a client without a JVM object model, such as an MCP
 * client using the generic capability tool, can run a gathering network. The physical models, their limits and their
 * qualification status are those of {@link LoopedPipeNetwork}. This class adds no hydraulics of its own.
 * </p>
 *
 * <pre>{@code
 * {
 *   "fluid": {"model": "SRK", "temperature_C": 80.0, "pressure_bara": 250.0,
 *             "components": {"methane": 0.45, "n-heptane": 0.30, "nC10": 0.25}},
 *   "settings": {"tolerance_Pa": 100.0, "maxIterations": 100, "couplingFlowTolerance_kg_s": 0.02,
 *     "couplingPressureTolerance_Pa": 2000.0, "couplingMaxIterations": 20},
 *   "nodes": [
 *     {"name": "W1 reservoir", "type": "source", "pressure_bara": 260.0, "elevation_m": -2850.0},
 *     {"name": "W1 bottomhole", "type": "junction", "elevation_m": -2850.0},
 *     {"name": "W1 wellhead", "type": "junction", "elevation_m": -350.0},
 *     {"name": "host", "type": "sink", "pressure_bara": 30.0, "elevation_m": 25.0}],
 *   "elements": [
 *     {"name": "W1 inflow", "type": "wellIPR", "from": "W1 reservoir", "to": "W1 bottomhole",
 *      "productivityIndex_kg_s_bar": 1.2},
 *     {"name": "W1 tubing", "type": "tubing", "from": "W1 bottomhole", "to": "W1 wellhead",
 *      "length_m": 2800.0, "diameter_m": 0.124, "inclination_deg": 63.0, "model": "HAGEDORN_BROWN"},
 *     {"name": "flowline", "type": "pipe", "from": "W1 wellhead", "to": "host",
 *      "length_m": 8000.0, "diameter_m": 0.2032, "hydraulicModel": "BEGGS_BRILL"}]
 * }
 * }</pre>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class WellNetworkJsonSolver {
  /** Pretty-printing JSON writer that keeps NaN values out of the result. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().setStrictness(Strictness.STRICT).create();

  /** Default Newton-Raphson pressure tolerance in Pa when the definition gives none. */
  private static final double DEFAULT_TOLERANCE_PA = 100.0;

  /** Default iteration limit when the definition gives none. */
  private static final int DEFAULT_MAX_ITERATIONS = 200;

  /** Kelvin offset of the Celsius scale. */
  private static final double KELVIN_OFFSET = 273.15;

  /** Largest difference between a node and the fluid temperature that counts as equal, in Celsius. */
  private static final double TEMPERATURE_MATCH_C = 1.0e-6;

  /** Utility class; do not instantiate. */
  private WellNetworkJsonSolver() {
  }

  /**
   * Build and solve a well and flowline network from a JSON definition.
   *
   * <p>
   * The method does not throw for a faulty definition or a failed calculation. It returns a result with
   * {@code "status": "error"} and the reason, so a remote caller always receives a readable answer. A calculation that
   * ran but did not converge returns {@code "status": "not_converged"} together with the last iterate, which must not
   * be used as an operating point.
   * </p>
   *
   * @param definitionJson network definition with {@code fluid}, {@code nodes} and {@code elements}; optional
   * {@code fluids} and {@code settings}
   * @return JSON text with status, convergence evidence, node states, element results and warnings
   */
  public static String solve(String definitionJson) {
    return solveWithProgress(definitionJson, null);
  }

  /**
   * Solve on the calling worker with a cancellation check between network iterations.
   *
   * @param definitionJson same network definition as solve
   * @param cancelled optional callback returning true to stop
   * @return serialized result including convergence status
   */
  public static String solveWithProgress(String definitionJson, java.util.function.BooleanSupplier cancelled) {
    JsonObject definition;
    try {
      definition = JsonParser.parseString(definitionJson).getAsJsonObject();
    } catch (RuntimeException ex) {
      return GSON.toJson(error("INVALID_JSON", "The definition is not a JSON object: " + ex.getMessage()));
    }
    LoopedPipeNetwork network;
    try {
      network = build(definition);
    } catch (RuntimeException ex) {
      return GSON.toJson(error("INVALID_DEFINITION", String.valueOf(ex.getMessage())));
    }
    long start = System.currentTimeMillis();
    JsonObject settings = definition.getAsJsonObject("settings");
    long limit = settings != null && settings.has("timeout_ms")
        ? java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(positiveInteger(settings, "timeout_ms"))
        : 0L;
    long started = System.nanoTime();
    network.setCancellationCheck(() -> {
      if (limit > 0 && System.nanoTime() - started >= limit) {
        throw new java.util.concurrent.CancellationException("Network time budget exhausted");
      }
      return cancelled != null && cancelled.getAsBoolean();
    });
    try {
      network.run();
      return GSON.toJson(report(network, definition, System.currentTimeMillis() - start));
    } catch (LoopedPipeNetwork.NetworkFlashException ex) {
      JsonObject failure = error("NETWORK_FLASH_FAILED", ex.getMessage());
      failure.addProperty("element", ex.element);
      failure.addProperty("node", ex.node);
      return GSON.toJson(failure);
    } catch (java.util.concurrent.CancellationException ex) {
      boolean timeout = limit > 0 && System.nanoTime() - started >= limit;
      JsonObject failure = error(timeout ? "NETWORK_TIMEOUT" : "NETWORK_CANCELLED", ex.getMessage());
      failure.addProperty("computationTime_ms", System.currentTimeMillis() - start);
      failure.addProperty("totalHydraulicIterations", network.hydraulicIterationsInRun());
      return GSON.toJson(failure);
    } catch (RuntimeException ex) {
      return GSON.toJson(error("CALCULATION_FAILED", String.valueOf(ex.getMessage())));
    }
  }

  /**
   * Check the same network definition used by solve without starting an iterative hydraulic calculation.
   *
   * @param definition network object
   * @throws IllegalArgumentException for unsupported or incomplete definitions
   */
  public static void validateDefinition(JsonObject definition) {
    build(definition);
  }

  /**
   * Check the network and report whether the effective solve is thermal, including implicit activation.
   *
   * @param definition network input
   * @return true if hydraulic and thermal calculations are coupled
   */
  public static boolean validateAndCheckThermal(JsonObject definition) {
    return build(definition).isThermalHydraulicsEnabled();
  }

  /**
   * Build the network from a parsed definition.
   *
   * @param definition parsed JSON definition
   * @return configured network, not yet solved
   * @throws IllegalArgumentException if a required field is missing or has an unsupported value
   */
  static LoopedPipeNetwork build(JsonObject definition) {
    require(definition, "fluid", "definition");
    require(definition, "nodes", "definition");
    require(definition, "elements", "definition");
    if (!definition.get("nodes").isJsonArray() || definition.getAsJsonArray("nodes").size() == 0
        || !definition.get("elements").isJsonArray() || definition.getAsJsonArray("elements").size() == 0) {
      throw new IllegalArgumentException("Expected nonempty nodes and elements arrays");
    }
    String name = definition.has("name") ? definition.get("name").getAsString() : "well network";
    LoopedPipeNetwork network = new LoopedPipeNetwork(name);
    network.setFluidTemplate(createFluid(definition.getAsJsonObject("fluid")));
    network.setSolverType(SolverType.NEWTON_RAPHSON);
    if (definition.has("liftGas")) {
      network.setLiftGasFluid(createFluid(definition.getAsJsonObject("liftGas")));
    }

    JsonObject settings = definition.has("settings") ? definition.getAsJsonObject("settings") : new JsonObject();
    if (settings.has("timeout_ms")) {
      positiveInteger(settings, "timeout_ms");
    }
    double tolerance = number(settings, "tolerance_Pa", DEFAULT_TOLERANCE_PA);
    if (tolerance <= 0.0) {
      throw new IllegalArgumentException("tolerance_Pa must be positive");
    }
    network.setTolerance(tolerance);
    network.setMaxIterations(settings.has("maxIterations") && !settings.get("maxIterations").isJsonNull()
        ? positiveInteger(settings, "maxIterations")
        : DEFAULT_MAX_ITERATIONS);
    configureCoupling(network, settings);
    boolean thermal = settings.has("thermal") && settings.get("thermal").getAsBoolean();
    boolean compositional = settings.has("compositional") && settings.get("compositional").getAsBoolean();

    Map<String, SystemInterface> namedFluids = new LinkedHashMap<String, SystemInterface>();
    if (definition.has("fluids")) {
      for (Map.Entry<String, JsonElement> entry : definition.getAsJsonObject("fluids").entrySet()) {
        namedFluids.put(entry.getKey(), createFluid(entry.getValue().getAsJsonObject()));
      }
    }
    boolean anyNodeFluid = false;
    Set<String> nodeNames = new HashSet<>();
    for (JsonElement element : definition.getAsJsonArray("nodes")) {
      JsonObject node = element.getAsJsonObject();
      String nodeName = text(node, "name", "node");
      if (!nodeNames.add(nodeName)) {
        throw new IllegalArgumentException("Duplicate node name '" + nodeName + "'");
      }
      if (!settings.has("thermal") && node.has("temperature_C")
          && "source".equalsIgnoreCase(node.get("type").getAsString())) {
        thermal = true;
      }
      anyNodeFluid |= addNode(network, node, namedFluids);
    }
    for (JsonElement element : definition.getAsJsonArray("elements")) {
      addElement(network, element.getAsJsonObject());
    }
    boolean coupled = compositional || thermal || anyNodeFluid;
    if (coupled) {
      // Source temperatures and compositions only travel downstream through the node mixing pass, and that pass
      // starts from fluids assigned to the source nodes. A thermal run without them keeps every junction at its own
      // default temperature.
      assignTemplateFluidToSources(network, definition);
    }
    network.setCompositionalHydraulicsEnabled(coupled);
    network.setThermalHydraulicsEnabled(thermal);
    if (thermal) {
      network.requireThermalStates();
    }
    return network;
  }

  /**
   * Give every source node without its own fluid a copy of the fluid template at the node temperature.
   *
   * @param network network being built, with all nodes added
   * @param definition parsed JSON definition
   */
  private static void assignTemplateFluidToSources(LoopedPipeNetwork network, JsonObject definition) {
    for (JsonElement element : definition.getAsJsonArray("nodes")) {
      JsonObject node = element.getAsJsonObject();
      if (!"source".equals(node.get("type").getAsString().toLowerCase(Locale.ROOT)) || node.has("fluid")) {
        continue;
      }
      String name = node.get("name").getAsString();
      SystemInterface sourceFluid = network.getFluidTemplate().clone();
      if (node.has("temperature_C")) {
        sourceFluid.setTemperature(finiteNumber(node, "temperature_C") + KELVIN_OFFSET);
      }
      network.setNodeFluid(name, sourceFluid);
    }
  }

  /**
   * Add one node to the network.
   *
   * @param network network being built
   * @param node node definition with {@code name} and {@code type}
   * @param namedFluids fluids declared under {@code fluids}
   * @return true if the node carries its own fluid
   * @throws IllegalArgumentException if the node is incomplete or refers to an unknown fluid
   */
  private static boolean addNode(LoopedPipeNetwork network, JsonObject node, Map<String, SystemInterface> namedFluids) {
    String name = text(node, "name", "node");
    String type = text(node, "type", "node '" + name + "'").toLowerCase(Locale.ROOT);
    double elevation = number(node, "elevation_m", 0.0);
    if ("source".equals(type)) {
      require(node, "pressure_bara", "source node '" + name + "'");
      network.addSourceNode(name, finiteNumber(node, "pressure_bara"), number(node, "rate_kg_hr", 0.0));
    } else if ("junction".equals(type) || "template".equals(type) || "manifold".equals(type) || "plem".equals(type)) {
      network.addJunctionNode(name, elevation);
    } else if ("sink".equals(type)) {
      if (node.has("pressure_bara")) {
        network.addFixedPressureSinkNode(name, finiteNumber(node, "pressure_bara"), elevation);
      } else {
        require(node, "rate_kg_hr", "sink node '" + name + "' without pressure_bara");
        network.addSinkNode(name, finiteNumber(node, "rate_kg_hr"), elevation);
      }
    } else {
      throw new IllegalArgumentException(
          "Node '" + name + "' has type '" + type + "'; use source, junction, template, manifold, plem or sink");
    }
    network.getNode(name).setElevation(elevation);
    // Multiphase pipes and tubing start from the temperature of their upstream node, not from that of the fluid. A node
    // without its own temperature therefore takes the fluid temperature. The node default of 15 C would ignore it.
    network.getNode(name).setTemperature(node.has("temperature_C") ? finiteNumber(node, "temperature_C") + KELVIN_OFFSET
        : network.getFluidTemplate().getTemperature());
    if (node.has("fluid")) {
      String fluidName = node.get("fluid").getAsString();
      SystemInterface fluid = namedFluids.get(fluidName);
      if (fluid == null) {
        throw new IllegalArgumentException("Node '" + name + "' refers to unknown fluid '" + fluidName + "'");
      }
      SystemInterface nodeFluid = fluid.clone();
      if (node.has("temperature_C")) {
        nodeFluid.setTemperature(finiteNumber(node, "temperature_C") + KELVIN_OFFSET);
      } else {
        network.getNode(name).setTemperature(nodeFluid.getTemperature());
      }
      network.setNodeFluid(name, nodeFluid);
      return true;
    }
    return false;
  }

  /**
   * Add one tubing element with a correlation or a VFPPROD table, and optional gas lift.
   *
   * @param network network under construction, with the lift gas already set
   * @param element tubing definition
   * @param from bottomhole node name
   * @param to wellhead node name
   * @param name element name
   * @return the created element
   * @throws IllegalArgumentException if fields are missing, invalid or do not work together
   */
  private static NetworkPipe addTubing(LoopedPipeNetwork network, JsonObject element, String from, String to,
      String name) {
    String where = "tubing '" + name + "'";
    TubingModel model = element.has("model")
        ? TubingModel.valueOf(element.get("model").getAsString().toUpperCase(Locale.ROOT))
        : TubingModel.SIMPLIFIED;
    boolean lifted = element.has("gasLiftRate_kg_hr") || element.has("gasLiftRate_Sm3_day");
    if (element.has("gasLiftDepth_m") && !lifted) {
      throw new IllegalArgumentException(where + " has gasLiftDepth_m but no gas-lift rate");
    }
    if (element.has("vfpTable") != (model == TubingModel.VFP_TABLE)) {
      throw new IllegalArgumentException(where + " needs both model VFP_TABLE and vfpTable, or none of them");
    }
    if (model == TubingModel.VFP_TABLE) {
      if (lifted) {
        throw new IllegalArgumentException(
            where + ": a VFP table has one fixed lift quantity. Use a table made for the gas-lift rate");
      }
      return network.addTubingVfp(from, to, name,
          neqsim.process.equipment.pipeline.VfpTable.fromString(text(element, "vfpTable", where)));
    }
    require(element, "length_m", where);
    require(element, "diameter_m", where);
    double length = finiteNumber(element, "length_m");
    NetworkPipe tubing = network.addTubing(from, to, name, length, finiteNumber(element, "diameter_m"),
        number(element, "inclination_deg", 90.0), model);
    if (lifted) {
      if (model == TubingModel.SIMPLIFIED) {
        throw new IllegalArgumentException(where + ": gas lift needs a correlation model, for example HAGEDORN_BROWN");
      }
      network.setGasLift(name, gasLiftRate(network, element, where));
      if (element.has("gasLiftDepth_m")) {
        double depth = finiteNumber(element, "gasLiftDepth_m");
        if (!(depth > 0.0 && depth <= length)) {
          throw new IllegalArgumentException(where + ": gasLiftDepth_m must be above 0 and not above length_m");
        }
        tubing.setGasLiftInjectionDepth(depth);
      }
    }
    return tubing;
  }

  /**
   * Read the gas-lift rate of a tubing element.
   *
   * @param network network with the lift gas already set
   * @param element tubing definition
   * @param where description used in error texts
   * @return lift-gas rate in kg/hr
   * @throws IllegalArgumentException if the rate is negative, given twice or cannot be converted to mass
   */
  private static double gasLiftRate(LoopedPipeNetwork network, JsonObject element, String where) {
    boolean standard = element.has("gasLiftRate_Sm3_day");
    if (standard && element.has("gasLiftRate_kg_hr")) {
      throw new IllegalArgumentException(where + ": give gasLiftRate_kg_hr or gasLiftRate_Sm3_day, not both");
    }
    double rate = finiteNumber(element, standard ? "gasLiftRate_Sm3_day" : "gasLiftRate_kg_hr");
    if (rate < 0.0) {
      throw new IllegalArgumentException(where + ": the gas-lift rate must not be negative");
    }
    if (!standard) {
      return rate;
    }
    SystemInterface liftGas = network.getLiftGasFluid();
    double volumePerKg = liftGas == null ? 0.0 : LoopedPipeNetwork.standardGasSm3PerKgOfGas(liftGas);
    if (!(volumePerKg > 0.0)) {
      throw new IllegalArgumentException(where + ": gasLiftRate_Sm3_day needs a top-level liftGas that is gas at 15 C");
    }
    return rate / volumePerKg / 24.0;
  }

  /**
   * Add one element to the network.
   *
   * @param network network being built
   * @param element element definition with {@code name}, {@code type}, {@code from} and {@code to}
   * @throws IllegalArgumentException if the element is incomplete or has an unsupported type or model
   */
  private static void addElement(LoopedPipeNetwork network, JsonObject element) {
    String name = text(element, "name", "element");
    String where = "element '" + name + "'";
    String type = text(element, "type", where).toLowerCase(Locale.ROOT);
    String from = text(element, "from", where);
    String to = text(element, "to", where);
    NetworkPipe created;
    if ("wellipr".equals(type) || "well_ipr".equals(type)) {
      if (element.has("productivityIndex_kg_s_bar2")) {
        created = network.addWellIPR(from, to, name, finiteNumber(element, "productivityIndex_kg_s_bar2") / 1.0e10,
            true);
      } else {
        require(element, "productivityIndex_kg_s_bar", where);
        created = network.addWellIPR(from, to, name, finiteNumber(element, "productivityIndex_kg_s_bar") / 1.0e5,
            false);
      }
    } else if ("tubing".equals(type)) {
      created = addTubing(network, element, from, to, name);
    } else if ("choke".equals(type)) {
      require(element, "kv", where);
      created = network.addChoke(from, to, name, finiteNumber(element, "kv"),
          number(element, "opening_percent", 100.0));
    } else if ("pipe".equals(type)) {
      require(element, "length_m", where);
      require(element, "diameter_m", where);
      PipeModelType model = element.has("hydraulicModel")
          ? PipeModelType.valueOf(element.get("hydraulicModel").getAsString().toUpperCase(Locale.ROOT))
          : PipeModelType.BEGGS_BRILL;
      created = network.addPipe(from, to, name, finiteNumber(element, "length_m"), finiteNumber(element, "diameter_m"));
      created.setHydraulicModelType(model);
      if (element.has("segments")) {
        created.setMultiphaseSegments(positiveInteger(element, "segments"));
      }
      if (element.has("heatTransferCoefficient_W_m2K")) {
        created.setOverallHeatTransferCoeff(finiteNumber(element, "heatTransferCoefficient_W_m2K"));
      }
      if (element.has("ambientTemperature_C")) {
        created.setAmbientTemperature(finiteNumber(element, "ambientTemperature_C") + KELVIN_OFFSET);
      }
      if (element.has("wallThickness_m")) {
        created.setWallThickness(finiteNumber(element, "wallThickness_m"));
      }
    } else {
      throw new IllegalArgumentException(where + " has type '" + type + "'; use wellIPR, tubing, choke or pipe");
    }
    if (element.has("roughness_m")) {
      created.setRoughness(finiteNumber(element, "roughness_m"));
    }
    if (element.has("availability")) {
      created.setAvailability(finiteNumber(element, "availability"));
    }
  }

  /**
   * Apply the optional settings of the outer loop that couples hydraulics with fluid properties.
   *
   * @param network network to configure
   * @param settings settings object of the definition
   * @throws IllegalArgumentException if a tolerance is not positive and finite or the iteration limit is not a positive
   * integer
   */
  private static void configureCoupling(LoopedPipeNetwork network, JsonObject settings) {
    double flowTolerance = number(settings, "couplingFlowTolerance_kg_s", network.getCouplingFlowTolerance());
    double pressureTolerance = number(settings, "couplingPressureTolerance_Pa", network.getCouplingPressureTolerance());
    if (flowTolerance <= 0.0) {
      throw new IllegalArgumentException("couplingFlowTolerance_kg_s must be positive");
    }
    if (pressureTolerance <= 0.0) {
      throw new IllegalArgumentException("couplingPressureTolerance_Pa must be positive");
    }
    network.setCouplingTolerances(flowTolerance, pressureTolerance);
    if (settings.has("couplingMaxIterations") && !settings.get("couplingMaxIterations").isJsonNull()) {
      network.setCouplingMaxIterations(positiveInteger(settings, "couplingMaxIterations"));
    }
  }

  /**
   * Report the outer coupling loop with its residuals, tolerances and the criteria that were not met.
   *
   * @param network solved network
   * @param coupled coupling report of the latest run
   * @return coupling evidence for the result
   */
  private static JsonObject coupling(LoopedPipeNetwork network, NetworkCouplingReport coupled) {
    JsonObject evidence = new JsonObject();
    evidence.addProperty("converged", coupled.isConverged());
    evidence.addProperty("outerIterations", coupled.getOuterIterations());
    evidence.addProperty("couplingMaxIterations", network.getCouplingMaxIterations());
    addFinite(evidence, "flowResidual_kg_s", coupled.getMaxFlowResidualKgS());
    evidence.addProperty("couplingFlowTolerance_kg_s", network.getCouplingFlowTolerance());
    addFinite(evidence, "pressureResidual_Pa", coupled.getMaxPressureResidualPa());
    evidence.addProperty("couplingPressureTolerance_Pa", network.getCouplingPressureTolerance());
    addFinite(evidence, "temperatureResidual_K", coupled.getMaxTemperatureResidualK());
    JsonArray unmet = new JsonArray();
    if (!coupled.isHydraulicConverged()) {
      unmet.add("hydraulic");
    }
    if (coupled.getCompositionReport() != null && !coupled.getCompositionReport().isConverged()) {
      unmet.add("compositionAndTemperature");
    }
    if (!(coupled.getMaxFlowResidualKgS() <= network.getCouplingFlowTolerance())) {
      unmet.add("couplingFlow");
    }
    if (!(coupled.getMaxPressureResidualPa() <= network.getCouplingPressureTolerance())) {
      unmet.add("couplingPressure");
    }
    evidence.add("unmetCriteria", unmet);
    return evidence;
  }

  /**
   * Add a number to a result when it is finite. Strict JSON has no representation of NaN and infinity.
   *
   * @param target result object
   * @param key property name
   * @param value value to add
   */
  private static void addFinite(JsonObject target, String key, double value) {
    if (Double.isFinite(value)) {
      target.addProperty(key, value);
    }
  }

  /**
   * Create a fluid from its JSON definition.
   *
   * @param fluid definition with {@code components}; optional {@code tbpFractions}, {@code model} (SRK, PR or CPA),
   * {@code temperature_C}, {@code pressure_bara} and {@code multiPhaseCheck}
   * @return initialized fluid with the classic mixing rule, or mixing rule 10 for CPA
   * @throws IllegalArgumentException if the model is unsupported, no component is given or a cut is invalid
   */
  private static SystemInterface createFluid(JsonObject fluid) {
    require(fluid, "components", "fluid");
    double temperatureK = number(fluid, "temperature_C", 15.0) + KELVIN_OFFSET;
    double pressureBara = number(fluid, "pressure_bara", 1.01325);
    String model = fluid.has("model") ? fluid.get("model").getAsString().toUpperCase(Locale.ROOT) : "SRK";
    SystemInterface system;
    if ("SRK".equals(model)) {
      system = new SystemSrkEos(temperatureK, pressureBara);
    } else if ("PR".equals(model)) {
      system = new SystemPrEos(temperatureK, pressureBara);
    } else if ("CPA".equals(model)) {
      system = new SystemSrkCPAstatoil(temperatureK, pressureBara);
    } else {
      throw new IllegalArgumentException("Fluid model '" + model + "' is not supported; use SRK, PR or CPA");
    }
    JsonObject components = fluid.getAsJsonObject("components");
    if (components.entrySet().isEmpty()) {
      throw new IllegalArgumentException("The fluid has no components");
    }
    for (Map.Entry<String, JsonElement> component : components.entrySet()) {
      system.addComponent(component.getKey(), finiteNumber(components, component.getKey()));
    }
    addPetroleumCuts(system, fluid, model);
    if ("CPA".equals(model)) {
      system.setMixingRule(10);
    } else {
      system.setMixingRule("classic");
    }
    system.setMultiPhaseCheck(!fluid.has("multiPhaseCheck") || fluid.get("multiPhaseCheck").getAsBoolean());
    system.init(0);
    return system;
  }

  /**
   * Add the TBP fractions of a fluid definition, in the format of the {@code runProcess} fluid block.
   *
   * @param system fluid with the light components
   * @param fluid fluid definition; {@code moleFraction} of each cut is on the same basis as {@code components}
   * @param model equation of state, SRK, PR or CPA
   * @throws IllegalArgumentException if a cut is invalid or the definition uses another petroleum format
   */
  private static void addPetroleumCuts(SystemInterface system, JsonObject fluid, String model) {
    for (String key : new String[] {"plusFraction", "characterizedComponents", "e300", "e300FilePath"}) {
      if (fluid.has(key)) {
        throw new IllegalArgumentException("A network fluid does not support " + key + "; use tbpFractions");
      }
    }
    if (!fluid.has("tbpFractions")) {
      return;
    }
    system.getCharacterization().setTBPModel("PR".equals(model) ? "PedersenPR" : "PedersenSRK");
    for (JsonElement item : fluid.getAsJsonArray("tbpFractions")) {
      JsonObject cut = item.getAsJsonObject();
      String name = text(cut, "name", "tbpFractions entry").replaceFirst("[+]$", "");
      for (String key : new String[] {"moleFraction", "molarMass_kg_mol", "density_g_cm3"}) {
        require(cut, key, "cut '" + name + "'");
        if (finiteNumber(cut, key) <= 0.0) {
          throw new IllegalArgumentException(key + " of cut '" + name + "' must be positive");
        }
      }
      if (name.isEmpty() || system.hasComponent(name + "_PC")) {
        throw new IllegalArgumentException("Cut names must be unique and nonempty: '" + name + "'");
      }
      system.addTBPfraction(name, finiteNumber(cut, "moleFraction"), finiteNumber(cut, "molarMass_kg_mol"),
          finiteNumber(cut, "density_g_cm3"));
    }
  }

  /**
   * Assemble the result of a solved network.
   *
   * @param network network after {@code run()}
   * @param definition definition the network was built from
   * @param elapsedMs wall-clock calculation time in milliseconds
   * @return result object with status, evidence, node states, element results and warnings
   */
  private static JsonObject report(LoopedPipeNetwork network, JsonObject definition, long elapsedMs) {
    JsonObject result = new JsonObject();
    JsonArray warnings = new JsonArray();
    boolean converged = network.isConverged();
    result.addProperty("status", converged ? "success" : "not_converged");
    result.addProperty("name", network.getName());
    result.addProperty("solver", "NEWTON_RAPHSON");
    result.addProperty("converged", converged);
    result.addProperty("iterations", network.getIterationCount());
    result.addProperty("maxResidual_Pa", network.getMaxResidual());
    result.addProperty("tolerance_Pa", network.getTolerance());
    result.addProperty("massBalanceError", network.getMassBalanceError());
    result.addProperty("computationTime_ms", elapsedMs);
    result.addProperty("thermal", network.isThermalHydraulicsEnabled());
    long iterations = network.hydraulicIterationsInRun();
    result.addProperty("totalHydraulicIterations", iterations);
    if (iterations > 0) {
      result.addProperty("msPerIteration", (double) elapsedMs / iterations);
    }
    Map<String, Double> densityByNode = new LinkedHashMap<>();
    NetworkCouplingReport couplingReport = network.getNetworkCouplingReport();
    if (couplingReport != null) {
      result.add("coupling", coupling(network, couplingReport));
    }
    if (!converged) {
      result.addProperty("code", "NETWORK_NOT_CONVERGED");
      result.addProperty("largestHeadResidualElement", network.residualElement());
      result.addProperty("largestMassResidualNode", network.residualNode());
      warnings.add("The solver did not converge. The reported pressures and rates are the last iterate and are not "
          + "an operating point.");
    }
    boolean coupled = network.isThermalHydraulicsEnabled() || network.isCompositionalHydraulicsEnabled();
    if (!coupled) {
      double fluidTemperatureC = network.getFluidTemplate().getTemperature() - KELVIN_OFFSET;
      result.addProperty("fluidTemplateTemperature_C", fluidTemperatureC);
      addIsothermalWarnings(warnings, definition, fluidTemperatureC);
    }

    Map<String, Double> temperatures = new LinkedHashMap<>();
    Set<String> sources = new HashSet<>();
    JsonArray nodes = new JsonArray();
    for (JsonElement element : definition.getAsJsonArray("nodes")) {
      String name = element.getAsJsonObject().get("name").getAsString();
      if ("source".equalsIgnoreCase(element.getAsJsonObject().get("type").getAsString())) {
        sources.add(name);
      }
      JsonObject node = new JsonObject();
      node.addProperty("name", name);
      node.addProperty("pressure_bara", network.getNodePressure(name));
      SystemInterface nodeFluid = coupled ? network.getNodeFluid(name) : null;
      double temperatureK = nodeTemperature(network, name);
      node.addProperty("temperature_C", temperatureK - KELVIN_OFFSET);
      temperatures.put(name, temperatureK - KELVIN_OFFSET);
      String kind = element.getAsJsonObject().get("type").getAsString();
      node.addProperty("type", kind);
      if ("sink".equalsIgnoreCase(kind) && definition.has("exportArrivals")
          && definition.get("exportArrivals").getAsBoolean()) {
        neqsim.process.equipment.stream.StreamInterface stream = network.getOutletStream(name);
        if (converged && network.isThermalHydraulicsEnabled() && !definition.has("fluids") && stream != null
            && stream.getFlowRate("kg/hr") > 0 && nodeFluid != null) {
          node.add("arrivalProcess", arrivalProcess(definition.getAsJsonObject("fluid"), stream));
        } else {
          warnings.add(
              "No arrival for " + name + ". Export requires converged positive thermal flow with one fluid basis.");
        }
      }
      node.addProperty("elevation_m", network.getNode(name).getElevation());
      nodes.add(node);
    }
    result.add("nodes", nodes);

    double production = 0.0;
    double inflow = 0.0;
    boolean hasIpr = false;
    JsonArray elements = new JsonArray();
    for (JsonElement definitionElement : definition.getAsJsonArray("elements")) {
      String name = definitionElement.getAsJsonObject().get("name").getAsString();
      NetworkPipe pipe = network.getPipe(name);
      NetworkElementType type = pipe.getElementType();
      JsonObject element = new JsonObject();
      element.addProperty("name", name);
      element.addProperty("type", type.name());
      element.addProperty("from", pipe.getFromNode());
      element.addProperty("to", pipe.getToNode());
      element.addProperty("flow_kg_s", pipe.getFlowRate());
      element.addProperty("pressureDrop_bar", pipe.getHeadLoss() / 1.0e5);
      element.addProperty("flowRegime", flowRegime(pipe));
      if (converged && network.isThermalHydraulicsEnabled() && Math.abs(pipe.getFlowRate()) > 1e-9) {
        double cold = Math.min(temperatures.get(pipe.getFromNode()), temperatures.get(pipe.getToNode()));
        for (String threshold : new String[] {"hydrate", "wax"}) {
          if (definitionElement.getAsJsonObject().has(threshold + "_C")) {
            double boundary = finiteNumber(definitionElement.getAsJsonObject(), threshold + "_C");
            if (boundary <= -KELVIN_OFFSET) {
              throw new IllegalArgumentException("Invalid threshold for " + name);
            }
            element.addProperty(threshold + "EndpointMargin_C", cold - boundary);
          }
        }
      }
      if (type == NetworkElementType.WELL_IPR) {
        hasIpr = true;
        production += pipe.getFlowRate();
        if (pipe.getFlowRate() < -1.0e-6) {
          element.addProperty("status", "CROSS_FLOW");
          warnings.add("Well inflow '" + name + "' has a negative rate: the reservoir pressure cannot lift against "
              + "the network back pressure and the well takes cross-flow. Close its choke to shut it in.");
        } else {
          element.addProperty("status", pipe.getFlowRate() > 1.0e-6 ? "FLOWING" : "NO_FLOW");
        }
      } else if (type == NetworkElementType.TUBING) {
        element.addProperty("status", pipe.getTubingModelStatus());
        if (String.valueOf(pipe.getTubingModelStatus()).contains("FALLBACK")
            || String.valueOf(pipe.getTubingModelStatus()).contains("REVERSE_FLOW_SIMPLIFIED")) {
          warnings
              .add("Tubing '" + name + "' did not use its selected lift correlation: " + pipe.getTubingModelStatus());
        }
        if (String.valueOf(pipe.getTubingModelStatus()).endsWith("_EXTRAPOLATED")) {
          warnings.add("Tubing '" + name + "' is outside the axes of its VFP table");
        }
        double bottomPressure = network.getNodePressure(pipe.getFromNode());
        if (pipe.isTubingSlipIgnored()
            && bottomPressure - network.getNodePressure(pipe.getToNode()) > 0.2 * bottomPressure) {
          warnings.add("Tubing '" + name + "' has gas and liquid, and the SIMPLIFIED model has no slip between them. "
              + "Set model to HAGEDORN_BROWN, BEGGS_BRILL, GRAY or MUKHERJEE_BRILL");
        }
        if (pipe.getGasLiftRate() > 0.0) {
          element.addProperty("gasLiftRate_kg_hr", pipe.getGasLiftRate() * 3600.0);
          warnings.add("Lift gas of '" + name + "' acts in the tubing only. Rates and downstream pipes exclude it");
        }
      } else if (type == NetworkElementType.CHOKE) {
        element.addProperty("status", pipe.getChokeModelStatus());
      } else {
        element.addProperty("status", pipe.getHydraulicModelStatus());

        element.addProperty("outletTemperature_C", pipe.getOutletTemperature() - KELVIN_OFFSET);
        if (String.valueOf(pipe.getHydraulicModelStatus()).contains("FALLBACK")) {
          warnings.add(
              "Pipe '" + name + "' fell back from its selected hydraulic model: " + pipe.getHydraulicModelStatus());
        }
      }
      if (sources.contains(pipe.getFromNode())) {
        inflow += pipe.getFlowRate();
      }
      if (sources.contains(pipe.getToNode())) {
        inflow -= pipe.getFlowRate();
      }
      // A VFP element has no real diameter, so it gets no velocity.
      boolean table = type == NetworkElementType.TUBING && pipe.getTubingModel() == TubingModel.VFP_TABLE;
      if ((type == NetworkElementType.TUBING || type == NetworkElementType.PIPE) && !table) {
        addVelocity(network, pipe, element, warnings, densityByNode);
        if (Double.isFinite(pipe.getLiquidHoldup()) && pipe.getLiquidHoldup() > 0.0 && pipe.getLiquidHoldup() <= 1.0) {
          element.addProperty("liquidHoldup", pipe.getLiquidHoldup());
        }
      }
      if (pipe.getFallbackReason() != null) {
        element.addProperty("fallbackReason", pipe.getFallbackReason());
      }
      elements.add(element);
    }
    result.addProperty("velocityDensityStates", densityByNode.size());
    result.add("elements", elements);
    result.addProperty("netSourceRate_kg_s", inflow);
    result.addProperty("totalWellRate_kg_s", hasIpr ? production : inflow);
    result.addProperty("wellRateBasis", hasIpr ? "signed IPR flow" : "net source flow");
    result.add("warnings", warnings);
    return result;
  }

  /**
   * Report superficial mixture speed at actual upstream conditions, independent of solver caches.
   *
   * @param network solved network
   * @param pipe pipe or tubing
   * @param element element result
   * @param warnings diagnostics
   * @param densityByNode local cache for this converged or last-iterate snapshot only
   */
  private static void addVelocity(LoopedPipeNetwork network, NetworkPipe pipe, JsonObject element, JsonArray warnings,
      Map<String, Double> densityByNode) {
    String upstream = pipe.getFlowRate() < 0 ? pipe.getToNode() : pipe.getFromNode();
    try {
      Double density = densityByNode.get(upstream);
      if (density == null) {
        SystemInterface fluid = network.getNodeFluid(upstream);
        fluid = (fluid == null ? network.getFluidTemplate() : fluid).clone();
        fluid.setPressure(network.getNodePressure(upstream), "bara");
        fluid.setTemperature(nodeTemperature(network, upstream));
        new neqsim.thermodynamicoperations.ThermodynamicOperations(fluid).TPflash();
        fluid.initPhysicalProperties();
        density = fluid.getDensity("kg/m3");
        densityByNode.put(upstream, density);
      }
      double speed = Math.abs(pipe.getFlowRate()) * 4.0 / (Math.PI * pipe.getDiameter() * pipe.getDiameter() * density);
      if (Double.isFinite(speed) && density > 0.0) {
        element.addProperty("velocity_m_s", speed);
        element.addProperty("velocityBasisNode", upstream);
        element.addProperty("mixtureDensity_kg_m3", density);
        return;
      }
    } catch (RuntimeException ex) {
      warnings.add("Upstream property calculation failed at " + upstream + ": " + ex.getMessage());
    }
    warnings.add("Velocity unavailable for " + element.get("name").getAsString());
  }

  /**
   * Name the flow regime of an element, and tell when a Beggs-Brill pipe carries only one phase.
   *
   * <p>
   * The network labels every Beggs-Brill pipe as multiphase, after the model and not after the flow. The correlation
   * itself finds one phase in each increment where only gas or only liquid is present, and then uses ordinary pipe
   * friction there.
   * </p>
   *
   * @param pipe solved element
   * @return {@code BB-SinglePhase} if all increments have one phase, otherwise the label of the network
   */
  private static String flowRegime(NetworkPipe pipe) {
    String label = pipe.getFlowRegime();
    if (!"BB-Multiphase".equals(label) || pipe.getBBModel() == null) {
      return label;
    }
    List<FlowRegime> increments = pipe.getBBModel().getFlowRegimeProfileList();
    boolean onePhase = !increments.isEmpty() && increments.stream().allMatch(FlowRegime.SINGLE_PHASE::equals);
    return onePhase ? "BB-SinglePhase" : label;
  }

  /**
   * Get the temperature that multiphase elements use at a node.
   *
   * <p>
   * A coupled run mixes a fluid for the nodes that flow reaches, and its temperature is the solved one. A node without
   * its own fluid gets the shared template from {@code getNodeFluid}. The elements then start from the temperature of
   * the node, so the template temperature must not be reported for it.
   * </p>
   *
   * @param network solved network
   * @param name node name
   * @return temperature at the node in K
   */
  private static double nodeTemperature(LoopedPipeNetwork network, String name) {
    SystemInterface local = network.getNodeFluid(name);
    boolean ownFluid = local != null && local != network.getFluidTemplate();
    return ownFluid ? local.getTemperature() : network.getNode(name).getTemperature();
  }

  /**
   * Explain which temperature an uncoupled network was solved at.
   *
   * @param warnings warnings of the result
   * @param definition definition the network was built from
   * @param fluidTemperatureC temperature of the network fluid in Celsius
   */
  private static void addIsothermalWarnings(JsonArray warnings, JsonObject definition, double fluidTemperatureC) {
    warnings.add(String.format(Locale.ROOT, "Isothermal single-fluid calculation at the fluid temperature of %.2f C. "
        + "Temperature and composition are not carried downstream. Set settings.thermal or settings.compositional for "
        + "a well-to-host temperature and composition profile.", fluidTemperatureC));
    JsonObject fluid = definition.getAsJsonObject("fluid");
    if (!fluid.has("temperature_C") || fluid.get("temperature_C").isJsonNull()) {
      warnings.add("fluid.temperature_C is missing, so 15 C is used. The temperature changes density, viscosity and "
          + "the calculated rates.");
    }
    for (JsonElement element : definition.getAsJsonArray("nodes")) {
      JsonObject node = element.getAsJsonObject();
      if (node.has("temperature_C")
          && Math.abs(finiteNumber(node, "temperature_C") - fluidTemperatureC) > TEMPERATURE_MATCH_C) {
        warnings.add("Node '" + node.get("name").getAsString() + "' has another temperature than the fluid. Without "
            + "thermal coupling, only Beggs-Brill and two-fluid pipes and tubing that start at the node use it. "
            + "Darcy-Weisbach pipes and chokes use fluid.temperature_C.");
      }
    }
  }

  /**
   * Create an error result.
   *
   * @param code stable error code
   * @param message description of the problem
   * @return result object with {@code status} set to {@code error}
   */
  private static JsonObject error(String code, String message) {
    JsonObject result = new JsonObject();
    result.addProperty("status", "error");
    result.addProperty("code", code);
    result.addProperty("message", message);
    return result;
  }

  /**
   * Require a field in a JSON object.
   *
   * @param object object to check
   * @param key required key
   * @param where description of the object used in the error message
   * @throws IllegalArgumentException if the key is missing
   */
  private static void require(JsonObject object, String key, String where) {
    if (!object.has(key) || object.get(key).isJsonNull()) {
      throw new IllegalArgumentException("Missing '" + key + "' in " + where);
    }
  }

  /**
   * Read a required text field.
   *
   * @param object object to read
   * @param key required key
   * @param where description of the object used in the error message
   * @return text value
   * @throws IllegalArgumentException if the key is missing
   */
  private static String text(JsonObject object, String key, String where) {
    require(object, key, where);
    return object.get(key).getAsString();
  }

  /**
   * Read an optional number.
   *
   * @param object object to read
   * @param key optional key
   * @param fallback value used when the key is absent
   * @return number from the object, or the fallback
   */
  private static double number(JsonObject object, String key, double fallback) {
    return object.has(key) && !object.get(key).isJsonNull() ? finiteNumber(object, key) : fallback;
  }

  /**
   * Read a finite engineering quantity before passing it to the hydraulic or thermodynamic model.
   *
   * @param object enclosing object
   * @param key property name
   * @return finite value in the declared units
   */
  private static double finiteNumber(JsonObject object, String key) {
    double value = object.getAsJsonPrimitive(key).getAsDouble();
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException(key + " must be finite");
    }
    return value;
  }

  /**
   * Read an iteration or segment count without rounding or overflowing its model representation.
   *
   * @param object enclosing object
   * @param key count property
   * @return positive integer
   */
  private static int positiveInteger(JsonObject object, String key) {
    int value;
    try {
      value = object.getAsJsonPrimitive(key).getAsBigDecimal().intValueExact();
    } catch (ArithmeticException | NumberFormatException ex) {
      throw new IllegalArgumentException(key + " must be a positive 32-bit integer", ex);
    }
    if (value < 1) {
      throw new IllegalArgumentException(key + " must be a positive 32-bit integer");
    }
    return value;
  }

  /**
   * Convert a solved single-basis delivery stream into an editable runProcess feed.
   *
   * @param template shared network fluid
   * @param stream solved sink
   * @return process definition at delivery conditions
   */
  private static JsonObject arrivalProcess(JsonObject template,
      neqsim.process.equipment.stream.StreamInterface stream) {
    JsonObject fluid = new JsonObject();
    String model = template.has("model") ? template.get("model").getAsString().toUpperCase(Locale.ROOT) : "SRK";
    fluid.addProperty("model", model);
    fluid.addProperty("mixingRule", "CPA".equals(model) ? "10" : "classic");
    fluid.addProperty("multiPhaseCheck",
        !template.has("multiPhaseCheck") || template.get("multiPhaseCheck").getAsBoolean());
    fluid.addProperty("temperature", stream.getTemperature("K"));
    fluid.addProperty("pressure", stream.getPressure("bara"));
    JsonObject composition = new JsonObject();
    SystemInterface system = stream.getFluid();
    JsonArray cuts = new JsonArray();
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      ComponentInterface component = system.getComponent(i);
      if (component.isIsTBPfraction()) {
        JsonObject cut = new JsonObject();
        cut.addProperty("name", component.getComponentName().replaceFirst("_PC$", ""));
        cut.addProperty("moleFraction", component.getz());
        cut.addProperty("molarMass_kg_mol", component.getMolarMass());
        cut.addProperty("density_g_cm3", component.getNormalLiquidDensity());
        cuts.add(cut);
      } else {
        composition.addProperty(component.getComponentName(), component.getz());
      }
    }
    fluid.add("components", composition);
    if (cuts.size() > 0) {
      fluid.add("tbpFractions", cuts);
    }
    JsonObject process = new JsonObject();
    process.add("fluid", fluid);
    JsonArray rate = new JsonArray();
    rate.add(stream.getFlowRate("kg/hr"));
    rate.add("kg/hr");
    JsonObject properties = new JsonObject();
    properties.add("flowRate", rate);
    JsonObject feed = new JsonObject();
    feed.addProperty("type", "Stream");
    feed.addProperty("name", "Arrival");
    feed.add("properties", properties);
    JsonArray units = new JsonArray();
    units.add(feed);
    process.add("process", units);
    return process;
  }
}

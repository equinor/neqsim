package neqsim.mcp.runners;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Builds the input of one step in a composed workflow.
 *
 * <p>
 * The step's own input always wins, whatever spelling or unit it uses. The rest comes from the solved stream named in
 * {@code inletFrom}, or else from the fluid that all steps share.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class WorkflowStepInput {
  /** Name of the field that points to a solved stream of an earlier step. */
  static final String INLET_FROM = "inletFrom";
  /** Runners that can start from a solved stream. */
  private static final List<String> INLET_RUNNERS = Arrays.asList("process", "flash", "pipeline", "pvt",
      "flow_assurance", "standards");
  /** Physical quantities that a step can take from another place. */
  private static final List<String> QUANTITIES = Arrays.asList("components", "temperature", "pressure", "flowRate");

  /** Complete input for the runner. */
  private final JsonObject input = new JsonObject();
  /** Origin of each quantity. */
  private final JsonObject sources = new JsonObject();
  /** Values copied from a solved stream, or {@code null}. */
  private JsonObject inlet;

  /**
   * Builds the input of a step.
   *
   * @param runner runner name of the step
   * @param step step definition with {@code input} and optional {@code inletFrom}
   * @param sharedFluid fluid shared by all steps, or {@code null}
   * @param solved solved streams of earlier steps, by step name
   * @throws IllegalArgumentException if {@code inletFrom} cannot be used
   */
  WorkflowStepInput(String runner, JsonObject step, JsonElement sharedFluid, Map<String, Solved> solved) {
    JsonObject own = step.has("input") ? step.getAsJsonObject("input").deepCopy() : new JsonObject();
    String reference = readReference(step, own);
    JsonObject base = sharedFluid != null && sharedFluid.isJsonObject() ? sharedFluid.getAsJsonObject().deepCopy()
        : new JsonObject();
    String baseName = "shared fluid";
    if (reference != null) {
      if (!INLET_RUNNERS.contains(runner)) {
        throw new IllegalArgumentException(
            "The runner '" + runner + "' cannot start from a solved stream. Runners that can: " + INLET_RUNNERS);
      }
      base = readInlet(reference, solved);
      baseName = reference;
    }

    if ("dynamic".equals(runner)) {
      // The fluid of a dynamic run is a part of its process definition, so the shared fluid has no place in the input.
      copy(own, input);
      return;
    }
    if ("process".equals(runner)) {
      buildProcessInput(own, base, reference != null);
    } else {
      buildFlatInput(runner, own, base);
    }
    recordSources(runner, own, base, baseName);
  }

  /**
   * Gets the complete input for the runner.
   *
   * @return input object
   */
  JsonObject getInput() {
    return input;
  }

  /**
   * Gets the names of the quantities that came from the shared fluid.
   *
   * @return names separated by commas, empty when there are none
   */
  String getSharedQuantities() {
    StringBuilder names = new StringBuilder();
    for (Map.Entry<String, JsonElement> entry : sources.entrySet()) {
      if ("shared fluid".equals(entry.getValue().getAsString())) {
        names.append(names.length() == 0 ? "" : ", ").append(entry.getKey());
      }
    }
    return names.toString();
  }

  /**
   * Adds the origin of the inlet values to the reported step.
   *
   * @param report step report
   */
  void addTo(JsonObject report) {
    if (sources.size() > 0) {
      report.add("inputSources", sources);
    }
    if (inlet != null) {
      report.add("inlet", inlet);
    }
  }

  /**
   * Reads the reference to a solved stream, and removes it from the runner input.
   *
   * @param step step definition
   * @param own input of the step
   * @return reference, or {@code null} when there is none
   */
  private static String readReference(JsonObject step, JsonObject own) {
    JsonElement reference = own.remove(INLET_FROM);
    if (step.has(INLET_FROM)) {
      reference = step.get(INLET_FROM);
    }
    return reference == null || reference.isJsonNull() ? null : reference.getAsString().trim();
  }

  /**
   * Copies composition, conditions and flow from a solved stream.
   *
   * @param reference step name, followed by a dot and a stream reference when the step has more than one stream
   * @param solved solved streams of earlier steps, by step name
   * @return fluid definition with the values of the stream
   * @throws IllegalArgumentException if the stream does not exist or its fluid cannot be described by component names
   */
  private JsonObject readInlet(String reference, Map<String, Solved> solved) {
    String stepName = null;
    for (String name : solved.keySet()) {
      if ((reference.equals(name) || reference.startsWith(name + "."))
          && (stepName == null || name.length() > stepName.length())) {
        stepName = name;
      }
    }
    if (stepName == null) {
      throw new IllegalArgumentException("inletFrom '" + reference
          + "' does not start with the name of an earlier process or pipeline step. Steps with solved streams: "
          + solved.keySet());
    }
    Solved source = solved.get(stepName);
    if (source.severalFluids) {
      throw new IllegalArgumentException("inletFrom '" + reference + "': step '" + stepName
          + "' has several fluids in 'fluids', so its equation of state is not clear. Use one 'fluid'");
    }
    String streamName = reference.length() > stepName.length() ? reference.substring(stepName.length() + 1) : "";
    StreamInterface stream = source.streams.apply(streamName);
    if (stream == null) {
      throw new IllegalArgumentException("inletFrom '" + reference + "': step '" + stepName + "' has no stream '"
          + streamName + "'. Use '" + stepName + ".<unit>' or '" + stepName + ".<unit>.gasOut'");
    }

    SystemInterface fluid = stream.getFluid();
    JsonObject components = new JsonObject();
    double[] fractions = fluid.getMolarComposition();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      if (fluid.getComponent(i).isIsTBPfraction() || fluid.getComponent(i).isIsPlusFraction()) {
        throw new IllegalArgumentException("inletFrom '" + reference + "': the stream has the petroleum fraction '"
            + fluid.getComponent(i).getComponentName() + "', which cannot be passed on by component name");
      }
      if (fractions[i] > 0.0) {
        components.addProperty(fluid.getComponent(i).getComponentName(), fractions[i]);
      }
    }
    JsonObject flowRate = new JsonObject();
    flowRate.addProperty("value", stream.getFlowRate("kg/hr"));
    flowRate.addProperty("unit", "kg/hr");

    JsonObject result = source.fluid.deepCopy();
    for (String quantity : QUANTITIES) {
      removeQuantity(result, quantity);
    }
    result.add("components", components);
    result.addProperty("temperature", stream.getTemperature("K"));
    result.addProperty("pressure", stream.getPressure("bara"));
    result.add("flowRate", flowRate);

    inlet = new JsonObject();
    inlet.addProperty("from", reference);
    inlet.addProperty("temperature_C", stream.getTemperature("C"));
    inlet.addProperty("pressure_bara", stream.getPressure("bara"));
    inlet.addProperty("flowRate_kg_hr", stream.getFlowRate("kg/hr"));
    inlet.add("components", components.deepCopy());
    return result;
  }

  /**
   * Builds input for the process runner, which reads the fluid from its own object and the flow from the feed stream.
   *
   * @param own input of the step
   * @param base values from the solved stream or the shared fluid
   * @param handedOver true when the values come from a solved stream
   */
  private void buildProcessInput(JsonObject own, JsonObject base, boolean handedOver) {
    if (own.has("fluid") && own.get("fluid").isJsonObject() && !handedOver) {
      copy(own, input);
      return;
    }
    JsonObject fluid = base.deepCopy();
    JsonElement flowRate = fluid.remove("flowRate");
    if (own.has("fluid")) {
      override(fluid, own.getAsJsonObject("fluid"));
    }
    copy(own, input);
    if (fluid.size() > 0) {
      input.add("fluid", fluid);
    }
    if (handedOver) {
      setFeedFlow(flowRate);
    }
  }

  /**
   * Sets the flow of the only feed stream, unless the step gives it.
   *
   * @param flowRate flow with unit
   * @throws IllegalArgumentException if the process does not have exactly one feed stream
   */
  private void setFeedFlow(JsonElement flowRate) {
    JsonObject feed = null;
    int feeds = 0;
    if (input.has("process") && input.get("process").isJsonArray()) {
      for (JsonElement element : input.getAsJsonArray("process")) {
        JsonObject unit = element.getAsJsonObject();
        if (unit.has("type") && "stream".equalsIgnoreCase(unit.get("type").getAsString()) && !unit.has("inlet")
            && !unit.has("inlets")) {
          feed = unit;
          feeds++;
        }
      }
    }
    if (feeds != 1) {
      throw new IllegalArgumentException("inletFrom for a process step needs exactly one feed of type 'Stream' in "
          + "'process', and this step has " + feeds);
    }
    if (!feed.has("properties")) {
      feed.add("properties", new JsonObject());
    }
    JsonObject properties = feed.getAsJsonObject("properties");
    if (!hasQuantity(properties, "flowRate")) {
      JsonObject value = flowRate.getAsJsonObject();
      com.google.gson.JsonArray pair = new com.google.gson.JsonArray();
      pair.add(value.get("value"));
      pair.add(value.get("unit"));
      properties.add("flowRate", pair);
    }
  }

  /**
   * Builds input for runners that read components and conditions from the top level.
   *
   * @param runner runner name
   * @param own input of the step
   * @param base values from the solved stream or the shared fluid
   */
  private void buildFlatInput(String runner, JsonObject own, JsonObject base) {
    JsonObject fluid = base.deepCopy();
    if (own.has("fluid") && own.get("fluid").isJsonObject()) {
      override(fluid, own.getAsJsonObject("fluid"));
    }
    if (fluid.has("eos") && !fluid.has("model")) {
      fluid.add("model", fluid.get("eos"));
    }
    copy(fluid, input);
    if (own.has("profilePoints")) {
      removeQuantity(input, "temperature");
      removeQuantity(input, "pressure");
    }
    override(input, own);
    if (own.has("eos") && !own.has("model")) {
      input.add("model", own.get("eos"));
    }
    boolean hydrateMap = own.has("analysis") && "hydrateRiskMap".equals(own.get("analysis").getAsString());
    if ("flow_assurance".equals(runner)) {
      addNumber("temperature", "temperature_C", "C");
      addNumber("pressure", "pressure_bara", "bara");
    }
    if (hydrateMap) {
      for (String name : Arrays.asList("fluid", "eos", "temperature", "pressure", "flowRate")) {
        input.remove(name);
      }
    } else if (!own.has("fluid") && fluid.size() > 0) {
      input.add("fluid", fluid);
    }
  }

  /**
   * Adds the spelling that the flow assurance analyses read, for example {@code temperature_C}.
   *
   * @param name general name
   * @param target name with unit
   * @param unit unit of the target
   */
  private void addNumber(String name, String target, String unit) {
    if (!input.has(name) || input.has(target)) {
      return;
    }
    double value = "C".equals(unit) ? PipelineRunner.parseTemperature(input.get(name)) - 273.15
        : PipelineRunner.parsePressure(input.get(name));
    input.addProperty(target, value);
  }

  /**
   * Records where each quantity came from.
   *
   * @param runner runner name
   * @param own input of the step
   * @param base values from the solved stream or the shared fluid
   * @param baseName name of the base in the report
   */
  private void recordSources(String runner, JsonObject own, JsonObject base, String baseName) {
    JsonObject ownFluid = own.has("fluid") && own.get("fluid").isJsonObject() ? own.getAsJsonObject("fluid")
        : new JsonObject();
    if ("process".equals(runner) && own.has("fluid") && inlet == null) {
      return;
    }
    for (String quantity : QUANTITIES) {
      boolean conditions = "temperature".equals(quantity) || "pressure".equals(quantity);
      if (hasQuantity(own, quantity) || hasQuantity(ownFluid, quantity) || conditions && own.has("profilePoints")) {
        sources.addProperty(quantity, "step input");
      } else if (hasQuantity(base, quantity)) {
        sources.addProperty(quantity, baseName);
      }
    }
  }

  /**
   * Adds values to an object. A value replaces every spelling of the same quantity.
   *
   * @param target object to change
   * @param values values that win
   */
  private static void override(JsonObject target, JsonObject values) {
    for (String quantity : QUANTITIES) {
      if (hasQuantity(values, quantity)) {
        removeQuantity(target, quantity);
      }
    }
    if (values.has("model") || values.has("eos")) {
      target.remove("model");
      target.remove("eos");
      target.remove("mixingRule");
    }
    copy(values, target);
  }

  /**
   * Copies all fields.
   *
   * @param source object to read
   * @param target object to change
   */
  private static void copy(JsonObject source, JsonObject target) {
    for (Map.Entry<String, JsonElement> entry : source.entrySet()) {
      target.add(entry.getKey(), entry.getValue().deepCopy());
    }
  }

  /**
   * Checks if an object gives a quantity, with or without a unit in the name.
   *
   * @param object object to check
   * @param quantity quantity name
   * @return true when it is given
   */
  private static boolean hasQuantity(JsonObject object, String quantity) {
    for (String name : object.keySet()) {
      if (name.equals(quantity) || name.startsWith(quantity + "_")) {
        return true;
      }
    }
    return false;
  }

  /**
   * Removes every spelling of a quantity.
   *
   * @param object object to change
   * @param quantity quantity name
   */
  private static void removeQuantity(JsonObject object, String quantity) {
    object.keySet().removeIf(name -> name.equals(quantity) || name.startsWith(quantity + "_"));
  }

  /** Solved streams of an earlier step. */
  static final class Solved {
    /** Finds a stream by its reference within the step. */
    private final Function<String, StreamInterface> streams;
    /** Fluid definition of the step, for the equation of state and the mixing rule. */
    private final JsonObject fluid;
    /** True when the step names its fluids in {@code fluids} and has no common fluid. */
    private final boolean severalFluids;

    /**
     * Keeps the streams of a step.
     *
     * @param streams finds a stream by its reference within the step
     * @param stepInput input that the step was run with
     */
    Solved(Function<String, StreamInterface> streams, JsonObject stepInput) {
      this.streams = streams;
      this.fluid = new JsonObject();
      this.severalFluids = stepInput.has("fluids") && !stepInput.has("fluid");
      JsonObject source = stepInput.has("fluid") && stepInput.get("fluid").isJsonObject()
          ? stepInput.getAsJsonObject("fluid")
          : stepInput;
      Map<String, JsonElement> settings = new LinkedHashMap<String, JsonElement>();
      settings.put("model", stepInput.has("model") ? stepInput.get("model") : source.get("model"));
      settings.put("eos", source.get("eos"));
      settings.put("mixingRule", stepInput.has("mixingRule") ? stepInput.get("mixingRule") : source.get("mixingRule"));
      for (Map.Entry<String, JsonElement> entry : settings.entrySet()) {
        if (entry.getValue() != null) {
          fluid.add(entry.getKey(), entry.getValue().deepCopy());
        }
      }
      if (fluid.has("eos") && !fluid.has("model")) {
        fluid.add("model", fluid.get("eos"));
      }
      fluid.remove("eos");
    }
  }
}

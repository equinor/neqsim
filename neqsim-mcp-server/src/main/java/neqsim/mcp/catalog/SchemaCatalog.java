package neqsim.mcp.catalog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.mcp.runners.StandardsRunner;
import neqsim.mcp.runners.TransportModels;
import neqsim.mcp.runners.VfpTableRunner;
import neqsim.process.equipment.EquipmentFactory;
import neqsim.process.fielddevelopment.economics.TaxModelRegistry;
import neqsim.process.fielddevelopment.subsea.SubseaProductionSystem;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * Catalog of JSON schemas for MCP tool input and output declarations.
 *
 * <p>
 * Provides JSON Schema strings describing the input/output format of each MCP tool. These schemas are designed to be
 * served as MCP Resources via URIs like {@code neqsim://schemas/run_flash/input}, enabling language models to
 * understand the expected data format without trial and error.
 * </p>
 *
 * <p>
 * Schemas follow JSON Schema Draft 2020-12 format and can also be used as {@code inputSchema}/{@code outputSchema}
 * declarations in MCP tool definitions.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SchemaCatalog {

  /** Keep the request and response schemas consistent for clients that discover only one direction. */
  private static final String OPERATING_REPORT_GUIDE = "Set includeOperatingReport=true in processJson for a stream table without a ZIP. "
      + "Alternatively, set includeStreamSummary=true for compact rows with vaporMoleFraction and no composition arrays. "
      + "Read operatingReport.streams by stream name for a single system or operatingReport[area].streams for each named area. "
      + "Check truncation.omitted if the response exceeds the byte limit.";

  /** For the tools that take several arguments instead of one JSON object. */
  private static final String FLAT_ARGUMENTS = " The MCP tool takes these fields as separate arguments: eos for model, "
      + "a number and a unit, such as temperature and temperatureUnit, for each {value, unit}, and no mixingRule. "
      + "See getExample with category tool.";

  /** Description of the field that selects one component as a possible solid. */
  private static final String SOLID_PHASE_CHECK = "Name of one component that may freeze as a pure solid, for example "
      + "CO2 (dry ice) or water (ice). Omit it for fluid phases only; a warning then tells when a solid is missing.";

  /** Other names that the pipeline runner accepts for a pipe setting, with the name to prefer. */
  private static final Map<String, String> PIPE_ALIASES = pipeAliases();

  /** Quantities that a runDynamic loop, alarm or trip can measure. */
  private static final List<String> CONTROL_MEASUREMENTS = Collections
      .unmodifiableList(Arrays.asList("pressure_bara", "temperature_K", "massFlow_kg_h", "levelFraction", "oilLevel_m",
          "oilLevelFraction", "interfaceLevel_m", "interfaceLevelFraction", "surgeMargin"));

  /** What the source of a runDynamic measurement is. */
  private static final String MEASUREMENT_SOURCE = "Canonical stream port, separator for levelFraction, "
      + "ThreePhaseSeparator for the oil or interface level, or mapped compressor for surge margin";

  /** Shared Gson instance used to serialize catalog schemas. */
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

  /**
   * Private constructor — all methods are static.
   */
  private SchemaCatalog() {
  }

  // ========== Flash Schemas ==========

  /**
   * Returns the JSON Schema for flash calculation input.
   *
   * @return JSON Schema string
   */
  public static String flashInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "FlashInput");
    schema.put("description", "Input for a flash calculation (run_flash tool)." + FLAT_ARGUMENTS);
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();

    // model
    Map<String, Object> model = new LinkedHashMap<String, Object>();
    model.put("type", "string");
    model.put("description",
        "GERG2008 is the accurate choice for natural gas and dense-phase CO2, where SRK, "
            + "PR and CPA densities can be 5 to 15 % low. "
            + "ECPA supports nonreactive TP and hydrateTP with water and charge-balanced ions.");
    model.put("enum", Arrays.asList("SRK", "PR", "CPA", "ECPA", "GERG2008", "PCSAFT", "UMRPRU"));
    model.put("default", "SRK");
    properties.put("model", model);

    // temperature
    properties.put("temperature", valueWithUnitSchema("Temperature specification",
        "Temperature unit (K=Kelvin, C=Celsius, F=Fahrenheit, R=Rankine)", Arrays.asList("K", "C", "F", "R"), "K"));

    // pressure
    properties.put("pressure", valueWithUnitSchema("Pressure specification", "Pressure unit",
        Arrays.asList("bara", "barg", "Pa", "kPa", "MPa", "psi", "psia", "atm"), "bara"));

    // flashType
    Map<String, Object> flashType = new LinkedHashMap<String, Object>();
    flashType.put("type", "string");
    flashType.put("description", "Type of flash calculation to perform");
    flashType.put("enum",
        Arrays.asList("TP", "PH", "PS", "TV", "dewPointT", "dewPointP", "bubblePointT", "bubblePointP", "hydrateTP"));
    flashType.put("default", "TP");
    properties.put("flashType", flashType);

    // components
    Map<String, Object> components = new LinkedHashMap<String, Object>();
    components.put("type", "object");
    components.put("description", "Component name to mole fraction map. Use ComponentQuery to find valid names.");
    Map<String, Object> addProps = new LinkedHashMap<String, Object>();
    addProps.put("type", "number");
    addProps.put("minimum", 0);
    components.put("additionalProperties", addProps);
    properties.put("components", components);

    // mixingRule
    Map<String, Object> mixingRule = new LinkedHashMap<String, Object>();
    mixingRule.put("type", "string");
    mixingRule.put("description", "Model-specific default. Use 'classic' for SRK/PR and '10' for CPA or ECPA.");
    properties.put("mixingRule", mixingRule);

    // enthalpy, entropy, volume (optional for PH/PS/TV flashes)
    properties.put("enthalpy", valueWithUnitSchema("Enthalpy spec for PH flash", "Enthalpy unit",
        Arrays.asList("J/mol", "kJ/mol", "J/kg", "kJ/kg"), "J/mol"));
    properties.put("entropy", valueWithUnitSchema("Entropy spec for PS flash", "Entropy unit",
        Arrays.asList("J/molK", "kJ/molK", "J/kgK"), "J/molK"));
    properties.put("volume",
        valueWithUnitSchema("Volume spec for TV flash. It is the real volume: mass divided by the density in the reply",
            "Volume unit", Arrays.asList("m3/mol", "m3", "L", "cm3"), "m3/mol"));
    properties.put("solidPhaseCheck", stringProp(SOLID_PHASE_CHECK + " TP, PH and PS flashes only, not with ions."));

    properties.put("viscosityModel", enumProp("Phase viscosity model", TransportModels.VISCOSITY_MODELS));
    properties.put("conductivityModel",
        enumProp("Phase thermal conductivity model", TransportModels.CONDUCTIVITY_MODELS));

    schema.put("properties", properties);
    schema.put("required", Arrays.asList("components"));

    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for flash calculation output.
   *
   * @return JSON Schema string
   */
  public static String flashOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "FlashOutput");
    schema.put("description", "Output of a flash calculation (run_flash tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    addStandardOutputProperties(properties);

    // status
    Map<String, Object> status = new LinkedHashMap<String, Object>();
    status.put("type", "string");
    status.put("enum", Arrays.asList("success", "error"));
    properties.put("status", status);

    // flash metadata
    Map<String, Object> flash = new LinkedHashMap<String, Object>();
    flash.put("type", "object");
    flash.put("description", "Flash calculation metadata");
    Map<String, Object> flashProps = new LinkedHashMap<String, Object>();
    flashProps.put("model", stringProp("Thermodynamic model used"));
    flashProps.put("flashType", stringProp("Flash type performed"));
    flashProps.put("numberOfPhases", intProp("Number of phases found"));
    Map<String, Object> phases = new LinkedHashMap<String, Object>();
    phases.put("type", "array");
    Map<String, Object> phaseItems = new LinkedHashMap<String, Object>();
    phaseItems.put("type", "string");
    phases.put("items", phaseItems);
    phases.put("description", "Phase type names");
    flashProps.put("phases", phases);
    flashProps.put("denseFluid", denseFluidSchema());
    flashProps.put("transportModels", transportModelSchema());
    flash.put("properties", flashProps);
    properties.put("flash", flash);

    // fluid - simplified since FluidResponse is complex
    Map<String, Object> fluid = new LinkedHashMap<String, Object>();
    fluid.put("type", "object");
    fluid.put("description", "Fluid properties, conditions, and compositions per phase. "
        + "Contains 'properties', 'conditions', and 'composition' sub-objects. For ECPA, properties.aqueous includes "
        + "waterActivity, activityCoefficient.<species>, molality.<ion> in mol/kg water and "
        + "meanMolalActivityCoefficient.<cation>.<anion>.");
    properties.put("fluid", fluid);

    // errors
    Map<String, Object> errors = new LinkedHashMap<String, Object>();
    errors.put("type", "array");
    Map<String, Object> errItems = new LinkedHashMap<String, Object>();
    errItems.put("type", "object");
    errors.put("items", errItems);
    errors.put("description", "Error details if status is 'error'");
    properties.put("errors", errors);

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));

    return GSON.toJson(schema);
  }

  // ========== Process Schemas ==========

  /**
   * Returns the JSON Schema for process simulation input.
   *
   * @return JSON Schema string
   */
  public static String processInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "ProcessInput");
    schema.put("description",
        "Input for a process simulation (run_process tool). Accepts either a single "
            + "ProcessSystem with 'fluid' and 'process', or a multi-area ProcessModel with " + "top-level 'areas'. "
            + "The tool argument may also be a modelId returned by manage_model (action 'register'), "
            + "which resolves to a previously registered definition without resending it, "
            + "or an absolute path to a readable UTF-8 .json file "
            + "(name ending in .json, <= 25 MB) containing this JSON.");
    schema.put("type", "object");
    schema.put("x-acceptsModelHandle", Boolean.TRUE);
    schema.put("x-modelHandlePrefix", "model_");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();

    // fluid block
    Map<String, Object> fluid = new LinkedHashMap<String, Object>();
    fluid.put("type", "object");
    fluid.put("description", "Thermodynamic fluid definition with model, T, P, components, and mixing rule");
    Map<String, Object> petroleum = new LinkedHashMap<>();
    petroleum.put("model", stringProp("Thermodynamic model"));
    petroleum.put("temperature", Map.of("description", "Temperature in K, or a value with unit"));
    petroleum.put("pressure", Map.of("description", "Pressure in bara, or a value with unit"));
    petroleum.put("components", objectProp("Component-to-amount map"));
    petroleum.put("mixingRule", Map.of("description", "Mixing rule name or number"));
    petroleum.put("characterizedComponents", typedArraySchema("Characterized petroleum pseudo-components"));
    petroleum.put("componentProperties", typedArraySchema("Overrides for existing component properties"));
    petroleum.put("e300", objectProp("Embedded E300 deck and digest"));
    petroleum.put("mercuryContent",
        Map.of("type", "array", "description", "Mercury content and unit for an E300 UMR fluid"));
    petroleum.put("useVolumeCorrection", boolProp("Enable the EOS volume correction"));
    petroleum.put("multiPhaseCheck", boolProp("Enable multiphase equilibrium checking"));
    petroleum.put("tbpFractions", typedArraySchema("Cuts with name, moleFraction, molarMass_kg_mol and density_g_cm3"));
    petroleum.put("plusFraction", objectProp("Same cut fields plus groups for Pedersen PVT lumping. Include water"
        + " in components. All mole fractions including cuts must sum to one. Use model CPA and mixingRule 10 for SRK-CPA."));
    petroleum.put("binaryInteractionParameters", typedArraySchema("Post-lumping comp1, comp2 and kij overrides"));
    petroleum.put("e300FilePath", stringProp("Alternative E300 fluid file on the server"));
    petroleum.put("solidPhaseCheck", stringProp(SOLID_PHASE_CHECK
        + " A separator can not separate the solid. Set multiPhaseCheck to true when the mixture can form two liquids."));
    petroleum.put("forceSinglePhase", stringProp("Hold the fluid as one phase through all units: gas, liquid, oil or"
        + " aqueous. Use aqueous for an amine solvent whose CO2 is chemically bound but modelled without reactions. A mixer"
        + " with an inlet that is not held, a column tray and the acid gas of an amine regenerator flash freely."));
    fluid.put("properties", petroleum);
    properties.put("fluid", fluid);

    Map<String, Object> fluids = new LinkedHashMap<String, Object>();
    fluids.put("type", "object");
    fluids.put("description", "Optional named fluid definitions referenced by unit fluidRef fields");
    fluids.put("additionalProperties", fluid);
    properties.put("fluids", fluids);

    // process array
    Map<String, Object> process = new LinkedHashMap<String, Object>();
    process.put("type", "array");
    process.put("description", "Ordered list of equipment units. Wiring may use a single 'inlet' or plural 'inlets'. "
        + "Forward references are supported for recycle loops.");
    Map<String, Object> processItems = new LinkedHashMap<String, Object>();
    processItems.put("type", "object");
    Map<String, Object> unitProps = new LinkedHashMap<String, Object>();
    Map<String, Object> equipmentType = stringProp("Factory-backed equipment type");
    equipmentType.put("enum", EquipmentFactory.getSupportedEquipmentTypes());
    unitProps.put("type", equipmentType);
    unitProps.put("name", stringProp("Unique equipment name"));
    unitProps.put("inlet", stringProp("Single inlet reference: unit name or unit.port, e.g. 'HP Sep.gasOut'"));
    Map<String, Object> inlets = new LinkedHashMap<String, Object>();
    inlets.put("type", "array");
    inlets.put("minItems", 1);
    inlets.put("items", stringProp("Inlet stream reference"));
    inlets.put("description",
        "Ordered inlet references. HeatExchanger has two sides; MultiStreamHeatExchanger and MultiStreamHeatExchanger2 accept two or more. Use hxN for side N (zero based).");
    unitProps.put("inlets", inlets);
    unitProps.put("outlet", stringProp("For Recycle, the tear stream updated by the recycle"));
    unitProps.put("fluidRef", stringProp(
        "Named fluid key from the root fluids object. Required target EOS template for a TP StreamTransition."));
    Map<String, Object> propsObj = new LinkedHashMap<String, Object>();
    propsObj.put("type", "object");
    propsObj.put("description",
        "Use [value, unit] for dimensional inputs, plain numbers for refluxRatio and efficiency. "
            + "DistillationColumn topPressure/bottomPressure also accept plain bara; outlets are gasOut and liquidOut. "
            + "Separator entrainment takes an array of objects: value (fraction 0-1), specType (mole/mass/volume, default volume), "
            + "specifiedStream (feed/product, default product, shared), phaseFrom and phaseTo. "
            + "ThreePhaseSeparator uses distinct gas/oil/aqueous phases; use oil to aqueous for oil carry-over, not efficiency.");
    propsObj.put("properties", compressorProperties());
    unitProps.put("properties", propsObj);
    processItems.put("properties", unitProps);
    processItems.put("required", Arrays.asList("type", "name"));
    process.put("items", processItems);
    properties.put("process", process);

    Map<String, Object> connections = new LinkedHashMap<String, Object>();
    connections.put("type", "array");
    connections.put("description", "Optional explicit topology metadata; equipment inlet fields still perform wiring");
    Map<String, Object> connectionItem = new LinkedHashMap<String, Object>();
    connectionItem.put("type", "object");
    Map<String, Object> connectionProps = new LinkedHashMap<String, Object>();
    connectionProps.put("from", stringProp("Source equipment name"));
    connectionProps.put("sourcePort", stringProp("Source port label"));
    connectionProps.put("to", stringProp("Target equipment name"));
    connectionProps.put("targetPort", stringProp("Target port label"));
    connectionProps.put("type", stringProp("Connection type: MATERIAL, ENERGY, or SIGNAL"));
    connectionItem.put("properties", connectionProps);
    connectionItem.put("required", Arrays.asList("from", "to"));
    connections.put("items", connectionItem);
    properties.put("connections", connections);

    Map<String, Object> areas = new LinkedHashMap<String, Object>();
    areas.put("type", "object");
    areas.put("description", "Named ProcessModel areas. Each property value is a standard process JSON object "
        + "with 'fluid' and 'process'.");
    Map<String, Object> areaDefinition = new LinkedHashMap<String, Object>();
    areaDefinition.put("type", "object");
    areaDefinition.put("required", Arrays.asList("fluid", "process"));
    areas.put("additionalProperties", areaDefinition);
    properties.put("areas", areas);

    Map<String, Object> interAreaLinks = new LinkedHashMap<String, Object>();
    interAreaLinks.put("type", "array");
    interAreaLinks.put("description", "ProcessModel links applied after all areas are built");
    Map<String, Object> linkItem = new LinkedHashMap<String, Object>();
    linkItem.put("type", "object");
    Map<String, Object> linkProps = new LinkedHashMap<String, Object>();
    linkProps.put("sourceArea", stringProp("Area containing the source stream"));
    linkProps.put("source", stringProp("Source stream reference within sourceArea"));
    linkProps.put("targetArea", stringProp("Area containing the target equipment"));
    linkProps.put("targetUnit", stringProp("Target equipment name within targetArea"));
    Map<String, Object> inletIndex = new LinkedHashMap<String, Object>();
    inletIndex.put("type", "integer");
    inletIndex.put("minimum", 0);
    inletIndex.put("default", 0);
    linkProps.put("targetInletIndex", inletIndex);
    linkProps.put("kind", stringProp("recycleOutlet in an exported model, for a Recycle that updates a stream of "
        + "another area. Such a link has recycleArea, recycle, outletArea and outlet instead"));
    linkProps.put("recycleArea", stringProp("Area of the Recycle, with kind recycleOutlet"));
    linkProps.put("recycle", stringProp("Name of the Recycle, with kind recycleOutlet"));
    linkProps.put("outletArea", stringProp("Area of the updated stream, with kind recycleOutlet"));
    linkProps.put("outlet", stringProp("Reference to the updated stream, with kind recycleOutlet"));
    linkItem.put("properties", linkProps);
    linkItem.put("required", Arrays.asList("sourceArea", "source", "targetArea", "targetUnit"));
    interAreaLinks.put("items", linkItem);
    properties.put("interAreaLinks", interAreaLinks);

    Map<String, Object> autoRun = new LinkedHashMap<String, Object>();
    autoRun.put("type", "boolean");
    autoRun.put("description", "Run the ProcessSystem after construction; runProcess defaults this to true");
    properties.put("autoRun", autoRun);
    properties.put("controlPhilosophy", controlPhilosophySchema());
    Map<String, Object> trip = objectProp("Sampled latching pressure trip used by runDynamic.");
    Map<String, Object> tripFields = new LinkedHashMap<>();
    tripFields.put("stream", stringProp("Canonical pressure measurement port"));
    tripFields.put("setpoint_bara", numberProp("High-pressure demand threshold in bara"));
    tripFields.put("esdValve", stringProp("ESDValve to de-energize"));
    tripFields.put("blowdownValve", stringProp("Optional BlowdownValve to activate on the same demand"));
    trip.put("properties", tripFields);
    trip.put("required", Arrays.asList("stream", "setpoint_bara", "esdValve"));
    properties.put("highPressureTrip", trip);
    properties.put("antiSurgeSystems",
        antiSurgeSchema("Anti-surge systems. Each stage binds a compressor to its recycle valve, suction mixer and "
            + "Recycle, and gives a commissioning report in antiSurgeSystems. runDynamic also moves the valve."));
    properties.put("autoSizing", autoSizingSchema());
    properties.put("designCapacities", objectProp("Design capacities by unit name"));
    properties.put("equipmentDesign",
        objectProp("Design data in the lists valveSizingGroups, separatorSizing, compressorSizing and coolerSizing"));
    properties.put("runStep", boolProp("With areas: run one step of each area instead of iterating to convergence"));
    properties.put("reliefCases", typedArraySchema(
        "Process-linked runRelief cases. fireHeatInput requires vessel. gas requires a single-phase loadStream, relieving temperature_K, and either setPressure_bara or a SafetyReliefValve named in psv. For multi-area models specify area."));
    properties.put("maxDischargeTemperature_C",
        numberProp("Compressor warning threshold in the operating report, default 150 C"));
    properties.put("includeStreamSummary", boolProp(
        "Compact alternative to includeOperatingReport with flow, pressure, temperature, vapor mole fraction, shaft power and heater duty. Omits inline report, processDefinition and pythonScript."));
    properties.put("includeDesignReport",
        boolProp("Include the inline design report. Defaults to false for compact summaries and true otherwise."));
    properties.put("includeOperatingReport",
        boolProp("Return all material stream ports, phase and composition data, and equipment operating conditions. "
            + OPERATING_REPORT_GUIDE));
    properties.put("includeEquipmentList",
        boolProp("Add the mechanical size, weight, cost and holds register to the downloadable report"));
    properties.put("equipmentListOptions", objectProp(
        "Optional projectName, costBasis (cepci, year, locationFactor, location, currency, perUSD, status), tags (model name to PFD tag), excludeUnits (model name to estimating reason), and packedColumns (physical tower name, tag, stages bottom to top, packingPreset, hetpM, designFloodFraction, endAllowanceM, designFlowFactor)"));
    properties.put("includeFullReport", boolProp("Return a ZIP with offline HTML and full process results JSON"));
    properties.put("includeDrawio",
        boolProp("Request an editable process drawing. Strict layout review is the default."));
    properties.put("allowDrawioWarnings", boolProp("With includeDrawio, allow a review-only copy for warning-only "
        + "layouts. Defaults to false. Blocking defects still withhold XML."));
    properties.put("name", stringProp("Optional ProcessSystem or ProcessModel name"));
    Map<String, Object> maxIterations = new LinkedHashMap<String, Object>();
    maxIterations.put("type", "integer");
    maxIterations.put("minimum", 1);
    maxIterations.put("description", "Maximum ProcessModel outer convergence iterations");
    properties.put("maxIterations", maxIterations);
    Map<String, Object> flowTolerance = numberProp("Relative ProcessModel flow convergence tolerance");
    flowTolerance.put("exclusiveMinimum", 0.0);
    properties.put("flowTolerance", flowTolerance);
    Map<String, Object> temperatureTolerance = numberProp("Relative ProcessModel temperature convergence tolerance");
    temperatureTolerance.put("exclusiveMinimum", 0.0);
    properties.put("temperatureTolerance", temperatureTolerance);
    Map<String, Object> pressureTolerance = numberProp("Relative ProcessModel pressure convergence tolerance");
    pressureTolerance.put("exclusiveMinimum", 0.0);
    properties.put("pressureTolerance", pressureTolerance);

    schema.put("x-streamReferencePorts", Arrays.asList("out", "outlet", "gasOut", "gas", "liquidOut", "liquid",
        "oilOut", "oil", "waterOut", "water", "split0", "split1", "splitStream_0", "splitStream_1", "hx0", "hx1"));
    Map<String, Object> subsea = new LinkedHashMap<>();
    subsea.put("SubseaWell", "inlet, properties.length and diameter as metres or [value,unit]");
    subsea.put("SubseaWell", "inlet at the bottom, properties.length, diameter and height as metres or [value,unit]."
        + " height is the rise to the wellhead; without it the well is vertical");
    subsea.put("SimpleFlowLine", "inlet, properties.length, diameter and height as metres or [value,unit]."
        + " height is the rise from inlet to outlet and 0 when left out");
    subsea.put("SubseaManifold",
        "inlets, properties.numberOfSlots, hasTestHeader, wellRouting keyed by inlet stream name"
            + " (production, test or shut), ports .production and .test");
    subsea.put("PLEM", "inlets, properties.numberOfSlots, single combined outlet");
    subsea.put("SubseaJumper", "inlet, properties.length as metres or [value,unit]");
    subsea.put("FlexiblePipe", "inlet, properties.length as metres or [value,unit]");
    schema.put("x-subseaEquipment", subsea);
    schema.put("x-mappedCompressor", mappedCompressorGuide());
    Map<String, Object> refrigeration = new LinkedHashMap<>();
    refrigeration.put("type", "RefrigerationSystem: one native refrigerant per unit; no material inlet");
    refrigeration.put("properties",
        "refrigerant (name or ASHRAE ID), condensingTemperature_C OR condenserCoolingMedium "
            + "{supplyTemperature_C, returnTemperature_C, approach_K, optional heatCapacity_J_per_kg_K}, "
            + "isentropicEfficiency (fraction), levels array; optional subcooling_K, condenserPressureDrop_bar, "
            + "driverEfficiency, economizerType (FLASH_TANK or NONE), interstageCooling (NONE or FLASH_INTERCOOLER), "
            + "minimumApproach_K");
    refrigeration.put("levels",
        "Each level: name, evaporatingTemperature_C, loads array; optional superheat_K, suctionPressureDrop_bar, "
            + "isentropicEfficiency, approachToProcess_K. Empty loads denote an economizer.");
    refrigeration.put("loads",
        "Exactly one of {name,duty_kW, optional processOutletTemperature_C}, {cooler: preceding Heater name}, "
            + "{cascadeCondenserOf: preceding RefrigerationSystem name}. Each live source can be linked only once.");
    refrigeration.put("cascade",
        "Put the cold circuit first and the warm circuit second. Their coupled condenser load is calculated natively. "
            + "A process consisting only of refrigeration systems does not need a common fluid block.");
    schema.put("x-refrigerationSystem", refrigeration);
    schema.put("x-wellNetworkSchema", "getSchema(well_network,input) for fluid, nodes and elements");
    schema.put("x-recommendedWorkflow", Arrays.asList("getCapabilities", "getSchema(run_process,input)",
        "getExample(process,...)", "validateInput", "runProcess", "inspect convergence and balance evidence"));

    schema.put("properties", properties);
    List<Map<String, Object>> alternatives = new ArrayList<Map<String, Object>>();
    Map<String, Object> processSystemRequired = new LinkedHashMap<String, Object>();
    processSystemRequired.put("required", Arrays.asList("fluid", "process"));
    alternatives.add(processSystemRequired);
    Map<String, Object> refrigerationOnly = new LinkedHashMap<>();
    refrigerationOnly.put("required", Collections.singletonList("process"));
    refrigerationOnly.put("properties", Map.of("process", Map.of("type", "array", "minItems", 1, "items", Map.of("type",
        "object", "required", List.of("type"), "properties", Map.of("type", Map.of("const", "RefrigerationSystem"))))));
    alternatives.add(refrigerationOnly);
    Map<String, Object> processModelRequired = new LinkedHashMap<String, Object>();
    processModelRequired.put("required", Collections.singletonList("areas"));
    alternatives.add(processModelRequired);
    Map<String, Object> networkRequired = new LinkedHashMap<>();
    networkRequired.put("required", Arrays.asList("fluid", "nodes", "elements"));
    alternatives.add(networkRequired);
    schema.put("anyOf", alternatives);

    return GSON.toJson(schema);
  }

  /**
   * Explains the inputs of a compressor with a performance map.
   *
   * @return one description for each input
   */
  private static Map<String, Object> mappedCompressorGuide() {
    Map<String, Object> guide = new LinkedHashMap<>();
    guide.put("solveSpeed",
        "true: the speed is found so that the map gives outletPressure. false (default): speed is fixed, the map gives "
            + "the outlet pressure, and an outletPressure that is not met gives the warning COMPRESSOR_PRESSURE_NOT_MET");
    guide.put("speed", "Shaft speed in rpm, or the first guess with solveSpeed");
    guide.put("compressorChart",
        "speeds in rpm, and one list per speed in flows (inlet m3/hr), heads (in headUnit) and polytropicEfficiencies "
            + "(percent). headUnit is kJ/kg or meter. chartType is simple, interpolate or interpolate and extrapolate. "
            + "Optional surgeCurve and stoneWallCurve with flow and head lists. Or use generate or template");
    return guide;
  }

  /**
   * Lists the equipment properties that decide the outlet pressure of a compressor with a map, and its type. They are
   * declared where a schema-driven client looks for them, with the same text as {@code x-mappedCompressor}. No type is
   * given, because most equipment properties accept both a number and a value with unit. Other properties remain
   * allowed.
   *
   * @return property schemas for the {@code properties} object of a unit
   */
  private static Map<String, Object> compressorProperties() {
    Map<String, Object> declared = new LinkedHashMap<>();
    declared.put("outletPressure", Map.of("description", "Outlet pressure as [value, unit]. For a Compressor with a "
        + "compressorChart it is not a target unless solveSpeed is true"));
    for (Map.Entry<String, Object> entry : mappedCompressorGuide().entrySet()) {
      declared.put(entry.getKey(), Map.of("description", "Compressor with a map: " + entry.getValue()));
    }
    declared.put("compressorType", Map.of("description",
        "Compressor: auto, centrifugal (default), screw or reciprocating. The machine that mechanical design, cost and "
            + "autoSizing use, with weight, footprint and the reason for the choice. It does not change the calculated "
            + "power or temperature"));
    declared.put("pressureSpec", Map.of("description",
        "SafetyValve: set pressure in bara. The valve is closed and has no flow below it, so connect it to a stream "
            + "that also feeds other equipment. Set closedBelowSetPressure to false when the inlet is a relief load "
            + "that always passes the valve"));
    declared.put("reliefSizing", Map.of("description",
        "SafetyValve: relief cases for the API 526 orifice, as {maximumAllowableWorkingPressure_bara, "
            + "backPressure_bara, cases: [{name, type, ...}]}. type fire takes vessel (a separator with liquid) or "
            + "wettedArea_m2, and drainageAndFirefighting. type blockedOutlet takes reliefRate_kg_h, default the "
            + "flow of the inlet stream. type thermalExpansion takes heatInput_kW. All take relievingTemperature_C. "
            + "Results are in designReport and, with includeOperatingReport, in operatingReport.equipment"));
    return declared;
  }

  /**
   * Returns the JSON Schema for process simulation output.
   *
   * @return JSON Schema string
   */
  public static String processOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "ProcessOutput");
    schema.put("description", "Output of a process simulation (run_process tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    addStandardOutputProperties(properties);
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));
    properties.put("processSystemName", stringProp("Name of the built process system"));
    properties.put("processModelName", stringProp("Name of the built process model"));
    Map<String, Object> areaCount = new LinkedHashMap<String, Object>();
    areaCount.put("type", "integer");
    areaCount.put("description", "Number of areas in a process model response");
    properties.put("areaCount", areaCount);

    Map<String, Object> areas = new LinkedHashMap<String, Object>();
    areas.put("type", "array");
    areas.put("items", stringProp("Process area name"));
    areas.put("description", "ProcessModel area names when the input used top-level 'areas'");
    properties.put("areas", areas);

    Map<String, Object> report = new LinkedHashMap<String, Object>();
    report.put("type", "object");
    report.put("description", "Per-equipment simulation results with stream properties");
    properties.put("report", report);
    properties.put("operatingReport",
        objectProp("Final stream and equipment operating conditions, grouped by area for a ProcessModel. "
            + OPERATING_REPORT_GUIDE));
    properties.put("reliefCases", typedArraySchema("Process-bound relief screening results in request order"));
    properties.put("drawio",
        objectProp("Optional drawing review with per-sheet results. PASS includes gzip+base64 XML. "
            + "Opt-in WARN includes reviewOnly=true and draft XML. FAIL and UNAVAILABLE withhold XML."));
    properties.put("fullReport", objectProp(
        "Optional base64 ZIP artifact with status, fileName, mediaType, encoding and content. Inspect status before decoding."));

    Map<String, Object> errors = new LinkedHashMap<String, Object>();
    errors.put("type", "array");
    Map<String, Object> errItems = new LinkedHashMap<String, Object>();
    errItems.put("type", "object");
    errors.put("items", errItems);
    properties.put("errors", errors);

    Map<String, Object> warnings = new LinkedHashMap<String, Object>();
    warnings.put("type", "array");
    Map<String, Object> warnItems = new LinkedHashMap<String, Object>();
    warnItems.put("type", "string");
    warnings.put("items", warnItems);
    properties.put("warnings", warnings);

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));

    return GSON.toJson(schema);
  }

  // ========== Validate Schema ==========

  /**
   * Returns the JSON Schema for validation input (same as flash or process inputs).
   *
   * @return JSON Schema string
   */
  public static String validateInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "ValidateInput");
    schema.put("description", "Input for validateInput, sent as inputJson: a flash input, a process definition, "
        + "or a tool name with the input for that tool");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("components", objectProp("Component names and mole fractions, for a flash input"));
    properties.put("fluid", objectProp("Fluid, for a process definition"));
    properties.put("process", typedArraySchema("Equipment, for a process definition"));
    properties.put("areas", objectProp("Process areas by name, for a plant with several areas"));
    properties.put("tool", stringProp("Tool name such as runRelief, to check the input of another tool"));
    properties.put("input", objectProp("Input for that tool"));
    properties.put("arguments", objectProp("Arguments for that tool as in tools/call, instead of input"));
    schema.put("properties", properties);

    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for validation output.
   *
   * @return JSON Schema string
   */
  public static String validateOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "ValidateOutput");
    schema.put("description", "Output of validation (validate_input tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    Map<String, Object> valid = new LinkedHashMap<String, Object>();
    valid.put("type", "boolean");
    valid.put("description", "true if no errors found");
    properties.put("valid", valid);

    Map<String, Object> issues = new LinkedHashMap<String, Object>();
    issues.put("type", "array");
    Map<String, Object> issueItem = new LinkedHashMap<String, Object>();
    issueItem.put("type", "object");
    Map<String, Object> issuePropMap = new LinkedHashMap<String, Object>();
    issuePropMap.put("severity", enumProp("Issue severity", Arrays.asList("error", "warning")));
    issuePropMap.put("code", stringProp("Machine-readable issue code"));
    issuePropMap.put("message", stringProp("Human-readable description"));
    issuePropMap.put("remediation", stringProp("How to fix the issue"));
    issueItem.put("properties", issuePropMap);
    issues.put("items", issueItem);
    properties.put("issues", issues);

    schema.put("properties", properties);
    schema.put("required", Arrays.asList("valid", "issues"));

    return GSON.toJson(schema);
  }

  // ========== Component Query Schema ==========

  /**
   * Returns the JSON Schema for component search output.
   *
   * @return JSON Schema string
   */
  public static String componentSearchInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "ComponentSearchInput");
    schema.put("description", "Input for component database search (list_components/searchComponents tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("query", stringProp("Component name or partial name, e.g. methane, water, CO2"));
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("query"));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for component search output.
   *
   * @return JSON Schema string
   */
  public static String componentSearchOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "ComponentSearchOutput");
    schema.put("description", "Output of component search (list_components tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    addStandardOutputProperties(properties);
    properties.put("status", stringProp("Result status"));
    properties.put("query", stringProp("The search query used"));
    Map<String, Object> matchCount = new LinkedHashMap<String, Object>();
    matchCount.put("type", "integer");
    matchCount.put("description", "Number of matching components");
    properties.put("matchCount", matchCount);
    Map<String, Object> comps = new LinkedHashMap<String, Object>();
    comps.put("type", "array");
    Map<String, Object> compItems = new LinkedHashMap<String, Object>();
    compItems.put("type", "string");
    comps.put("items", compItems);
    comps.put("description", "Matching component names");
    properties.put("components", comps);

    schema.put("properties", properties);

    return GSON.toJson(schema);
  }

  // ========== Capabilities Discovery Schemas ==========

  /**
   * Returns the JSON Schema for capability discovery input.
   *
   * @return JSON Schema string
   */
  public static String capabilitiesInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "CapabilitiesInput");
    schema.put("description",
        "Optional input for capability discovery. The getCapabilities MCP tool takes no arguments; "
            + "this schema exists so agents can treat discovery like other schema-backed tools.");
    schema.put("type", "object");
    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("includeExamples", boolProp("Whether a client wants example references"));
    properties.put("includeSetupTemplates", boolProp("Whether a client wants setup-template references"));
    schema.put("properties", properties);
    return GSON.toJson(schema);
  }

  // ========== Batch Schemas ==========

  /**
   * Returns the JSON Schema for batch calculation input.
   *
   * @return JSON Schema string
   */
  public static String batchInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "BatchInput");
    schema.put("description", "Input for batch flash calculations (run_batch tool). "
        + "Shares a base fluid; each case can override T, P, components, or flashType. "
        + "The MCP tool takes components, eos (the model), flashType and cases as separate arguments, no mixingRule.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("model",
        enumProp("Thermodynamic model", Arrays.asList("SRK", "PR", "CPA", "GERG2008", "PCSAFT", "UMRPRU")));

    Map<String, Object> components = new LinkedHashMap<String, Object>();
    components.put("type", "object");
    components.put("description", "Base component-to-mole-fraction map");
    Map<String, Object> addProps = new LinkedHashMap<String, Object>();
    addProps.put("type", "number");
    addProps.put("minimum", 0);
    components.put("additionalProperties", addProps);
    properties.put("components", components);

    properties.put("mixingRule", stringProp("Mixing rule (default: classic)"));
    properties.put("flashType", enumProp("Default flash type for all cases",
        Arrays.asList("TP", "PH", "PS", "TV", "dewPointT", "dewPointP", "bubblePointT", "bubblePointP", "hydrateTP")));

    Map<String, Object> cases = new LinkedHashMap<String, Object>();
    cases.put("type", "array");
    cases.put("description",
        "Array of case objects (max 500). Each can have temperature, pressure, components, flashType.");
    Map<String, Object> caseItem = new LinkedHashMap<String, Object>();
    caseItem.put("type", "object");
    Map<String, Object> caseProps = new LinkedHashMap<String, Object>();
    caseProps.put("temperature",
        valueWithUnitSchema("Temperature override", "Temperature unit", Arrays.asList("K", "C", "F", "R"), "K"));
    caseProps.put("pressure", valueWithUnitSchema("Pressure override", "Pressure unit",
        Arrays.asList("bara", "barg", "Pa", "kPa", "MPa", "psi", "atm"), "bara"));
    caseItem.put("properties", caseProps);
    cases.put("items", caseItem);
    Map<String, Object> casesConstraint = new LinkedHashMap<String, Object>();
    casesConstraint.put("maxItems", 500);
    cases.putAll(casesConstraint);
    properties.put("cases", cases);

    schema.put("properties", properties);
    schema.put("required", Arrays.asList("components", "cases"));

    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for batch calculation output.
   *
   * @return JSON Schema string
   */
  public static String batchOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "BatchOutput");
    schema.put("description", "Output of batch flash calculations (run_batch tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    addStandardOutputProperties(properties);
    properties.put("status", enumProp("Overall batch status", Arrays.asList("ok", "success", "partial", "error")));

    Map<String, Object> summary = new LinkedHashMap<String, Object>();
    summary.put("type", "object");
    summary.put("description", "Batch summary with counts and timing");
    Map<String, Object> summaryProps = new LinkedHashMap<String, Object>();
    summaryProps.put("totalCases", intProp("Total cases submitted"));
    summaryProps.put("succeeded", intProp("Cases that succeeded"));
    summaryProps.put("failed", intProp("Cases that failed"));
    summaryProps.put("elapsedMs", intProp("Total elapsed time in milliseconds"));
    summary.put("properties", summaryProps);
    properties.put("summary", summary);

    Map<String, Object> results = new LinkedHashMap<String, Object>();
    results.put("type", "array");
    results.put("description", "Per-case results in same order as input cases");
    Map<String, Object> resultItem = new LinkedHashMap<String, Object>();
    resultItem.put("type", "object");
    results.put("items", resultItem);
    properties.put("results", results);

    schema.put("properties", properties);
    schema.put("required", Arrays.asList("status", "summary", "results"));

    return GSON.toJson(schema);
  }

  // ========== Property Table Schemas ==========

  /**
   * Returns the JSON Schema for property table input.
   *
   * @return JSON Schema string
   */
  public static String propertyTableInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "PropertyTableInput");
    schema.put("description",
        "Input for property table sweep (get_property_table tool). "
            + "Sweeps temperature or pressure and returns properties at each point." + FLAT_ARGUMENTS
            + " Use fixedValue and fixedUnit for fixedPressure or fixedTemperature. There is no properties argument.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("model",
        enumProp("Thermodynamic model", Arrays.asList("SRK", "PR", "CPA", "GERG2008", "PCSAFT", "UMRPRU")));

    Map<String, Object> components = new LinkedHashMap<String, Object>();
    components.put("type", "object");
    components.put("description", "Component-to-mole-fraction map");
    Map<String, Object> addPropsT = new LinkedHashMap<String, Object>();
    addPropsT.put("type", "number");
    addPropsT.put("minimum", 0);
    components.put("additionalProperties", addPropsT);
    properties.put("components", components);

    properties.put("mixingRule", stringProp("Mixing rule (default: classic)"));
    properties.put("sweep", enumProp("Variable to sweep", Arrays.asList("temperature", "pressure")));
    properties.put("sweepFrom", valueWithUnitSchema("Start of sweep range", "Unit",
        Arrays.asList("K", "C", "F", "bara", "barg", "Pa", "kPa", "MPa", "psi"), "C"));
    properties.put("sweepTo", valueWithUnitSchema("End of sweep range", "Unit",
        Arrays.asList("K", "C", "F", "bara", "barg", "Pa", "kPa", "MPa", "psi"), "C"));

    Map<String, Object> pts = new LinkedHashMap<String, Object>();
    pts.put("type", "integer");
    pts.put("description", "Number of data points (2-200, default 20)");
    pts.put("minimum", 2);
    pts.put("maximum", 200);
    pts.put("default", 20);
    properties.put("points", pts);

    properties.put("fixedPressure", valueWithUnitSchema("Fixed pressure (when sweeping temperature)", "Pressure unit",
        Arrays.asList("bara", "barg", "Pa", "kPa", "MPa", "psi"), "bara"));
    properties.put("fixedTemperature", valueWithUnitSchema("Fixed temperature (when sweeping pressure)",
        "Temperature unit", Arrays.asList("K", "C", "F"), "C"));

    Map<String, Object> propsArray = new LinkedHashMap<String, Object>();
    propsArray.put("type", "array");
    Map<String, Object> propsItems = new LinkedHashMap<String, Object>();
    propsItems.put("type", "string");
    propsItems.put("enum", Arrays.asList("density", "viscosity", "Cp", "Cv", "Z", "enthalpy", "entropy",
        "thermalConductivity", "molarMass", "soundSpeed", "jouleThomsonCoefficient", "numberOfPhases"));
    propsArray.put("items", propsItems);
    propsArray.put("description", "Properties to include in table (default: all available)");
    properties.put("properties", propsArray);

    properties.put("viscosityModel", enumProp("Phase viscosity model", TransportModels.VISCOSITY_MODELS));
    properties.put("conductivityModel",
        enumProp("Phase thermal conductivity model", TransportModels.CONDUCTIVITY_MODELS));

    schema.put("properties", properties);
    schema.put("required", Arrays.asList("components", "sweep"));

    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for property table output.
   *
   * @return JSON Schema string
   */
  public static String propertyTableOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "PropertyTableOutput");
    schema.put("description", "Output of property table sweep (get_property_table tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    addStandardOutputProperties(properties);
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));
    properties.put("model", stringProp("Thermodynamic model used"));
    properties.put("sweep", stringProp("Variable swept (temperature or pressure)"));

    Map<String, Object> table = new LinkedHashMap<String, Object>();
    table.put("type", "array");
    table.put("description", "Array of data rows, one per sweep point, each containing requested properties");
    Map<String, Object> rowItem = new LinkedHashMap<String, Object>();
    rowItem.put("type", "object");
    rowItem.put("properties", Map.of("denseFluid", denseFluidSchema(), "transportModels", transportModelSchema()));
    table.put("items", rowItem);
    properties.put("table", table);

    schema.put("properties", properties);
    schema.put("required", Arrays.asList("status", "table"));

    return GSON.toJson(schema);
  }

  /**
   * Describes the density flag reported for each phase.
   *
   * @return schema for the array of flags
   */
  private static Map<String, Object> denseFluidSchema() {
    return Map.of("type", "array", "items", Map.of("type", "boolean"), "description",
        "One flag per phase, in the order of phases. True when the density is above the estimated critical density, "
            + "so the phase is dense like a liquid. A dense phase above the critical temperature, such as CO2 at 40 C "
            + "and 100 bara, is named gas but has true here");
  }

  /**
   * Describes the transport models reported for each active phase.
   *
   * @return schema for the phase-indexed array
   */
  private static Map<String, Object> transportModelSchema() {
    return Map.of("type", "array", "items",
        Map.of("type", "object", "properties",
            Map.of("phaseIndex", intProp("Zero-based phase index"), "phase", stringProp("Phase type"), "viscosityModel",
                stringProp("Viscosity selection or default class"), "conductivityModel",
                stringProp("Thermal conductivity selection or default class"))));
  }

  // ========== Phase Envelope Schemas ==========

  /**
   * Returns the JSON Schema for phase envelope input.
   *
   * @return JSON Schema string
   */
  public static String phaseEnvelopeInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "PhaseEnvelopeInput");
    schema.put("description", "Input for phase envelope calculation (get_phase_envelope tool). "
        + "The MCP tool takes components and eos (the model) as separate arguments, no mixingRule.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("model",
        enumProp("Thermodynamic model", Arrays.asList("SRK", "PR", "CPA", "GERG2008", "PCSAFT", "UMRPRU")));

    Map<String, Object> components = new LinkedHashMap<String, Object>();
    components.put("type", "object");
    components.put("description",
        "Finite nonnegative relative mole amounts with positive total; the tool reports normalized mole fractions");
    Map<String, Object> addPropsE = new LinkedHashMap<String, Object>();
    addPropsE.put("type", "number");
    addPropsE.put("minimum", 0);
    components.put("additionalProperties", addPropsE);
    properties.put("components", components);

    properties.put("mixingRule", stringProp("Mixing rule (default: classic)"));

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("components"));

    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for phase envelope output.
   *
   * @return JSON Schema string
   */
  public static String phaseEnvelopeOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "PhaseEnvelopeOutput");
    schema.put("description", "Output of phase envelope calculation (get_phase_envelope tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    addStandardOutputProperties(properties);
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));

    Map<String, Object> data = objectProp("Canonical result payload with the effective feed");
    Map<String, Object> feed = objectProp("Normalized overall composition used for tracing");
    Map<String, Object> feedProps = new LinkedHashMap<String, Object>();
    feedProps.put("basis", enumProp("Composition basis", Collections.singletonList("mole_fraction")));
    Map<String, Object> fractions = objectProp("Mole fraction by component name");
    fractions.put("additionalProperties", Collections.singletonMap("type", "number"));
    feedProps.put("components", fractions);
    feed.put("properties", feedProps);
    data.put("properties", Collections.singletonMap("feed", feed));
    properties.put("data", data);
    Map<String, Object> envelope = new LinkedHashMap<String, Object>();
    envelope.put("type", "array");
    envelope.put("description", "Array of {temperature_K, pressure_bara, type} points along the phase boundary");
    Map<String, Object> envItem = new LinkedHashMap<String, Object>();
    envItem.put("type", "object");
    Map<String, Object> envProps = new LinkedHashMap<String, Object>();
    envProps.put("temperature_K", new LinkedHashMap<String, Object>() {
      {
        put("type", "number");
      }
    });
    envProps.put("pressure_bara", new LinkedHashMap<String, Object>() {
      {
        put("type", "number");
      }
    });
    envProps.put("type", stringProp("Point type: bubblePoint or dewPoint"));
    envItem.put("properties", envProps);
    envelope.put("items", envItem);
    properties.put("envelope", envelope);

    schema.put("properties", properties);
    schema.put("required", Arrays.asList("status", "envelope"));

    return GSON.toJson(schema);
  }

  // ========== Capabilities Schema ==========

  /**
   * Returns the JSON Schema for capabilities output.
   *
   * @return JSON Schema string
   */
  public static String capabilitiesOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "CapabilitiesOutput");
    schema.put("description", "Output of capabilities discovery (get_capabilities tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    addStandardOutputProperties(properties);
    properties.put("status", stringProp("Result status"));
    properties.put("engine", stringProp("Engine name (NeqSim)"));
    properties.put("description", stringProp("Engine description"));
    properties.put("toolCapabilities",
        objectProp("Machine-readable descriptors for high-use MCP tools, including required fields, "
            + "supported models, units, limitations, and response contract fields"));
    properties.put("implementationInventory",
        objectProp("Compact tool-to-implementation bindings, canonical EquipmentFactory surface, "
            + "and bounded engineering-report paths"));
    properties.put("phase0EvidenceInventory",
        objectProp("Phase 0 test and guide source inventory plus explicit benchmark, validation-case, "
            + "known-limitation, and uncovered-tool evidence"));

    Map<String, Object> thermo = new LinkedHashMap<String, Object>();
    thermo.put("type", "object");
    thermo.put("description", "Thermodynamic models and flash types supported");
    properties.put("thermodynamicModels", thermo);

    Map<String, Object> equipment = new LinkedHashMap<String, Object>();
    equipment.put("type", "object");
    equipment.put("description", "Process equipment types supported");
    properties.put("processEquipment", equipment);

    Map<String, Object> domains = new LinkedHashMap<String, Object>();
    domains.put("type", "array");
    domains.put("description", "Engineering domains covered");
    Map<String, Object> domainItem = new LinkedHashMap<String, Object>();
    domainItem.put("type", "string");
    domains.put("items", domainItem);
    properties.put("engineeringDomains", domains);

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));

    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for focused runtime API inspection input.
   *
   * @return JSON Schema string
   */
  public static String inspectApiInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "InspectApiInput");
    schema.put("description", "Inspect a class from the running NeqSim artifact or resolve a JSON equipment alias");
    schema.put("type", "object");
    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("className",
        stringProp("Fully qualified neqsim.* class, common class name, or equipment alias such as Mixer"));
    properties.put("memberFilter", stringProp("Optional case-insensitive method-name substring"));
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("className"));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for focused runtime API inspection output.
   *
   * @return JSON Schema string
   */
  public static String inspectApiOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "InspectApiOutput");
    schema.put("description", "Reflection-derived public API signatures with source and documentation pointers");
    schema.put("type", "object");
    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    addStandardOutputProperties(properties);
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));
    properties.put("resolvedClass", stringProp("Fully qualified runtime class"));
    properties.put("constructors", typedArraySchema("Public constructor signatures"));
    properties.put("methods", typedArraySchema("Public method signatures and declaring classes"));
    properties.put("sourcePath", stringProp("Repository-relative Java source path"));
    properties.put("documentation", typedArraySchema("Repository-relative documentation entry points"));
    properties.put("contractBasis", stringProp("How API facts were obtained"));
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for general runtime capability search and invocation input.
   *
   * @return JSON Schema string
   */
  public static String runCapabilityInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "RunCapabilityInput");
    schema.put("description",
        "Search runtime NeqSim methods or invoke a bounded static-json capability returned by search");
    schema.put("type", "object");
    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("action", enumProp("Capability action", Arrays.asList("search", "invoke", "coverage")));
    properties.put("view", enumProp("Coverage view", Arrays.asList("capabilities", "apis")));
    properties.put("domain", stringProp("Exact domain in the selected coverage view"));
    properties.put("offset", intProp("Non-negative coverage page offset"));
    properties.put("catalogDigest", stringProp("Optional coverage digest to pin pagination to one catalog"));
    properties.put("query", stringProp("Free-text functionality query for action search"));
    properties.put("limit", intProp("Search matches clamped to 1-100; coverage page size must be 1-50"));
    properties.put("className", stringProp("Exact neqsim.* className from a static-json search match"));
    properties.put("methodName", stringProp("Exact methodName from a static-json search match"));
    properties.put("parameterTypes", stringArraySchema("Optional exact parameter type names from the match"));
    properties.put("arguments",
        untypedArraySchema("JSON-safe scalar, enum, or bounded array arguments in signature order"));
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("action"));
    schema.put("allOf", Arrays.asList(conditionalRequiredSchema("search", "query"),
        conditionalRequiredSchema("invoke", "className", "methodName")));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for general runtime capability search and invocation output.
   *
   * @return JSON Schema string
   */
  public static String runCapabilityOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "RunCapabilityOutput");
    schema.put("description",
        "Runtime capability matches or a bounded static calculation result with provenance and routing guidance");
    schema.put("type", "object");
    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    addStandardOutputProperties(properties);
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));
    properties.put("action", enumProp("Completed action", Arrays.asList("search", "invoke", "coverage")));
    properties.put("entries", typedArraySchema("Coverage source evidence, not execution or qualification claims"));
    properties.put("catalogDigest", stringProp("Digest of the packaged coverage inventory"));
    properties.put("total", intProp("Total matching coverage entries"));
    properties.put("nextOffset", intProp("Next page offset, present only when more entries exist"));
    properties.put("matches", typedArraySchema("Ranked static-json, process-json, and inspect-only capabilities"));
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("description", "JSON-safe scalar, array, or object returned by a bounded static invocation");
    properties.put("result", result);
    properties.put("executionMode", stringProp("Execution route, normally static-json"));
    properties.put("provenance", objectProp("Runtime reflection and safety-policy provenance"));
    properties.put("code", stringProp("Structured error code when status is error"));
    properties.put("message", stringProp("Error description when status is error"));
    properties.put("remediation", stringProp("Recommended recovery step when status is error"));
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));
    return GSON.toJson(schema);
  }

  // ========== PVT Schemas ==========

  /**
   * Returns the JSON Schema for PVT experiment input.
   *
   * @return JSON Schema string
   */
  public static String pvtInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "PVTInput");
    schema.put("description", "Input for PVT experiment simulation (run_pvt tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("model", enumProp("Thermodynamic model, default SRK. Other names are refused",
        Arrays.asList("SRK", "PR", "CPA", "GERG2008", "PCSAFT", "UMRPRU")));
    properties.put("experiment", enumProp("PVT experiment", Arrays.asList("CME", "CVD", "differentialLiberation",
        "saturationPressure", "saturationTemperature", "separatorTest", "swellingTest", "GOR", "viscosity")));

    Map<String, Object> components = new LinkedHashMap<String, Object>();
    components.put("type", "object");
    components.put("description", "Component-to-mole-fraction map");
    Map<String, Object> addProps = new LinkedHashMap<String, Object>();
    addProps.put("type", "number");
    components.put("additionalProperties", addProps);
    properties.put("components", components);
    properties.put("e300", stringProp("Complete inline E300 deck (for example characterizeFluid data.e300). "
        + "Supply this instead of components, model and mixingRule. The deck determines the EOS and interactions."));
    properties.put("mixingRule", stringProp("Mixing rule for the component-map route."));

    properties.put("temperature_C", numberProp("Temperature in Celsius; 100 C without a temperature"));
    properties.put("pressure_bara", numberProp("Pressure in bara; 100 bara without a pressure"));
    putStateWithUnit(properties);

    properties.put("experimentConfig",
        objectProp("Choose the settings for the requested experiment. Specify each field once.", pvtSettings()));
    // The runner also reads the settings of the experiment beside experimentConfig.
    String same = "Same as experimentConfig.";
    properties.put("pressures_bara", numberArraySchema(same + "pressures_bara"));
    properties.put("pressures", numberArraySchema(same + "pressures_bara"));
    properties.put("stages", objectArraySchema(same + "stages", pvtStageFields()));
    properties.put("separatorConditions", objectArraySchema(same + "stages", pvtStageFields()));
    properties.put("injectionGas", objectProp(same + "injectionGas"));
    properties.put("cumulativeMolePercInjected", numberArraySchema(same + "cumulativeMolePercInjected"));

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("experiment"));
    schema.put("oneOf",
        Arrays.asList(Map.of("required", List.of("components"), "not", Map.of("required", List.of("e300"))),
            Map.of("required", List.of("e300"), "not",
                Map.of("anyOf", Arrays.asList(Map.of("required", List.of("components")),
                    Map.of("required", List.of("model")), Map.of("required", List.of("mixingRule")))))));

    return GSON.toJson(schema);
  }

  /**
   * Describes the settings of the PVT experiments, with the other names that the runner accepts.
   *
   * @return schema of each setting by name
   */
  private static Map<String, Object> pvtSettings() {
    Map<String, Object> settings = new LinkedHashMap<String, Object>();
    settings.put("pressures_bara", numberArraySchema("CME, CVD, differentialLiberation or viscosity. Positive absolute"
        + " pressures in row order. Use strictly decreasing pressures for CVD and differentialLiberation."));
    settings.put("stages", objectArraySchema("separatorTest or GOR. Each stage requires pressure_bara and exactly one"
        + " of temperature_C or temperature_K.", pvtStageFields()));
    settings.put("injectionGas", objectProp("swellingTest injection gas composition by component"));
    settings.put("cumulativeMolePercInjected", numberArraySchema(
        "swellingTest cumulative mole percentages in" + " nondecreasing order, relative to original oil moles"));
    settings.put("pressures", numberArraySchema("Same as pressures_bara"));
    settings.put("pressure_bara", numberArraySchema("Same as pressures_bara"));
    settings.put("separatorConditions", objectArraySchema("Same as stages", pvtStageFields()));
    return settings;
  }

  /**
   * Describes one stage of a separator test or a GOR test.
   *
   * @return schema of each field by name
   */
  private static Map<String, Object> pvtStageFields() {
    Map<String, Object> stage = new LinkedHashMap<String, Object>();
    stage.put("pressure_bara", numberProp("Stage pressure in bara"));
    stage.put("temperature_C", numberProp("Stage temperature in Celsius"));
    stage.put("temperature_K", numberProp("Stage temperature in kelvin, instead of temperature_C"));
    return stage;
  }

  /**
   * Adds the temperature and the pressure as a value with a unit, which are read instead of {@code temperature_C} and
   * {@code pressure_bara}.
   *
   * @param properties properties to extend
   */
  private static void putStateWithUnit(Map<String, Object> properties) {
    properties.put("temperature", valueWithUnitSchema("Temperature, instead of temperature_C", "Temperature unit",
        Arrays.asList("K", "C", "F", "R"), "K"));
    properties.put("pressure",
        valueWithUnitSchema("Pressure, instead of pressure_bara", "Pressure unit (psi and psia are absolute)",
            Arrays.asList("bara", "barg", "Pa", "kPa", "MPa", "psi", "psia", "atm"), "bara"));
  }

  /**
   * Returns the JSON Schema for PVT experiment output.
   *
   * @return JSON Schema string
   */
  public static String pvtOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "PVTOutput");
    schema.put("description", "Output of PVT experiment (run_pvt tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    addStandardOutputProperties(properties);
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));
    properties.put("experiment", stringProp("Experiment type performed"));

    Map<String, Object> data = new LinkedHashMap<String, Object>();
    data.put("type", "object");
    data.put("description", "Experiment results, with their units in data.units. saturationPointType is"
        + " BUBBLE_POINT, DEW_POINT, OTHER or NOT_FOUND; with NOT_FOUND the saturation pressure is left out, volumes"
        + " relative to it are null, and the quality gate is a warning");
    properties.put("data", data);

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));

    return GSON.toJson(schema);
  }

  // ========== Flow Assurance Schemas ==========

  /**
   * Returns the JSON Schema for flow assurance analysis input.
   *
   * @return JSON Schema string
   */
  public static String flowAssuranceInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "FlowAssuranceInput");
    schema.put("description", "Input for flow assurance analysis (run_flow_assurance tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("model", enumProp("Thermodynamic model (ECPA for hydrateRiskMap only, with explicit ions)",
        Arrays.asList("SRK", "PR", "CPA", "ECPA", "PCSAFT", "GERG2008", "UMRPRU")));
    properties.put("analysis",
        enumProp("Analysis type",
            Arrays.asList("hydrateRiskMap", "hydrateDose", "waxAppearance", "asphalteneStability", "CO2Corrosion",
                "scalePrediction", "erosion", "shutInRestart", "pipelineCooldown", "emulsionViscosity",
                "demulsifierDoseOptimization", "waterPhaseBoundaries")));
    properties.put("inhibitor", stringProp(
        "Required for hydrateDose: MEG, methanol or ethanol. Existing selected inhibitor may be included in components. For hydrateRiskMap include inhibitor moles in components."));
    properties.put("profilePoints", objectArraySchema(
        "For hydrateRiskMap use a single pressure_bara and temperature_C pair or a nonempty profilePoints array, "
            + "never both. Each station requires exactly km, positive pressure_bara and temperature_C above -273.15. "
            + "Use finite numbers. Include inhibitors in components on a mole basis, not in analysisConfig. "
            + "The response includes the resolved model, mixing rule and feed mole fractions. "
            + "waxAppearance gives the margin to the wax appearance temperature at each station, at most 100.",
        stationProperties()));
    properties.put("waterBasis", stringProp("Required for hydrateDose: freeWater, with explicit water in components"));
    properties.put("shutIn_s", numberProp("shutInRestart, required: duration with closed inlet"));
    properties.put("restart_s", numberProp("shutInRestart, required: duration of the restart"));
    properties.put("wallDensity_kg_m3", numberProp("shutInRestart: density of the pipe wall, default 7850"));
    properties.put("wallHeatCapacity_J_kgK", numberProp("shutInRestart: heat capacity of the pipe wall, default 500"));
    properties.put("restart_kg_s", numberProp("shutInRestart, required: imposed mass flow in the restart"));
    properties.put("restartPressure_bara", numberProp("shutInRestart, required: outlet pressure in the restart"));
    properties.put("depressurizeTo_bara",
        numberProp("shutInRestart: lower outlet pressure during the shut-in. Without it the outlet is closed"));
    properties.put("sample_s", numberProp("shutInRestart, required: time between section reports"));
    properties.put("wax_C", numberProp("shutInRestart, required: wax onset temperature"));
    properties.put("hydrate_C",
        numberProp("shutInRestart: constant hydrate threshold. Omit to evaluate wet feed at local pressure."));
    properties.put("waterKgPerHour", numberProp("Required for hydrateDose: positive total feed water rate in kg/h"));
    properties.put("maxKgPerKgWater", numberProp(
        "Required for hydrateDose: total pure inhibitor limit (initial plus added), greater than 0 and at most 2 kg/kg total feed water"));
    properties.put("requiredMargin_C",
        numberProp("Required for hydrateDose: nonnegative required temperature margin in C"));
    putWaxFields(properties);
    putShutInRestartFields(properties);
    putDemulsifierFields(properties);
    properties.put("oilViscosity_cP", numberProp("emulsionViscosity: oil viscosity at the operating "
        + "temperature and pressure. The analysis uses no temperature, pressure, density or composition"));
    properties.put("waterViscosity_cP",
        numberProp("emulsionViscosity: water viscosity at the operating temperature and pressure"));
    properties.put("waterCut", numberProp("emulsionViscosity: water volume fraction of the liquid, 0 to 1"));
    properties.put("emulsionModel", enumProp("emulsionViscosity: viscosity equation (default pal_rhodes)",
        Arrays.asList("einstein", "taylor", "brinkman", "pal_rhodes", "woelflin", "richardson")));
    properties.put("inversionWaterCut",
        numberProp("emulsionViscosity: measured water cut where the emulsion inverts. Omit to use a correlation"));
    properties.put("mixingRule", stringProp("Model-specific mixing rule; waterPhaseBoundaries requires CPA rule 10"));

    Map<String, Object> components = new LinkedHashMap<String, Object>();
    components.put("type", "object");
    components.put("description", "Component-to-mole-fraction map");
    Map<String, Object> addProps = new LinkedHashMap<String, Object>();
    addProps.put("type", "number");
    components.put("additionalProperties", addProps);
    properties.put("components", components);

    properties.put("temperature_C", numberProp("Temperature in Celsius"));
    properties.put("pressure_bara", numberProp("Pressure in bara"));
    String otherState = " for asphalteneStability, CO2Corrosion, erosion and pipelineCooldown. Prefer ";
    properties.put("temperature", valueWithUnitSchema("Temperature" + otherState + "temperature_C", "Temperature unit",
        Arrays.asList("K", "C", "F", "R"), "K"));
    properties.put("pressure",
        valueWithUnitSchema("Pressure" + otherState + "pressure_bara", "Pressure unit (psi and psia are absolute)",
            Arrays.asList("bara", "barg", "Pa", "kPa", "MPa", "psi", "psia", "atm"), "bara"));
    putFlowAssuranceFields(properties);

    Map<String, Object> oilFraction = new LinkedHashMap<String, Object>();
    oilFraction.put("type", "object");
    oilFraction.put("description",
        "Characterized oil fraction for waterPhaseBoundaries and waxAppearance; retained in all phase calculations");
    Map<String, Object> fractionProperties = new LinkedHashMap<String, Object>();
    fractionProperties.put("name", stringProp("Oil-fraction component name"));
    fractionProperties.put("moleFraction", numberProp("Fraction amount on the same mole basis as components"));
    fractionProperties.put("molarMass_kg_mol", numberProp("Fraction molar mass in kg/mol"));
    fractionProperties.put("density_g_cm3", numberProp("Fraction density in g/cm3 (specific gravity)"));
    oilFraction.put("properties", fractionProperties);
    oilFraction.put("required", Arrays.asList("name", "moleFraction", "molarMass_kg_mol", "density_g_cm3"));
    Map<String, Object> tbpFractions = new LinkedHashMap<String, Object>();
    tbpFractions.put("type", "array");
    tbpFractions.put("items", oilFraction);
    properties.put("tbpFractions", tbpFractions);
    properties.put("plusFraction", oilFraction);

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("analysis"));
    Map<String, Object> boundaryAnalysis = new LinkedHashMap<String, Object>();
    Map<String, Object> analysisConstant = new LinkedHashMap<String, Object>();
    analysisConstant.put("const", "waterPhaseBoundaries");
    Map<String, Object> analysisProperty = new LinkedHashMap<String, Object>();
    analysisProperty.put("analysis", analysisConstant);
    Map<String, Object> condition = new LinkedHashMap<String, Object>();
    condition.put("properties", analysisProperty);
    boundaryAnalysis.put("if", condition);
    Map<String, Object> requirements = new LinkedHashMap<String, Object>();
    requirements.put("required", Arrays.asList("pressure_bara"));
    Map<String, Object> modelConstant = new LinkedHashMap<String, Object>();
    modelConstant.put("const", "CPA");
    Map<String, Object> modelProperty = new LinkedHashMap<String, Object>();
    modelProperty.put("model", modelConstant);
    requirements.put("properties", modelProperty);
    boundaryAnalysis.put("then", requirements);
    Map<String, Object> ecpaAnalysis = new LinkedHashMap<String, Object>();
    Map<String, Object> ecpaCondition = new LinkedHashMap<String, Object>();
    ecpaCondition.put("required", Arrays.asList("model"));
    ecpaCondition.put("properties", Collections.singletonMap("model", Collections.singletonMap("const", "ECPA")));
    ecpaAnalysis.put("if", ecpaCondition);
    ecpaAnalysis.put("then", Collections.singletonMap("properties",
        Collections.singletonMap("analysis", Collections.singletonMap("const", "hydrateRiskMap"))));
    Map<String, Object> doseAnalysis = new LinkedHashMap<String, Object>();
    doseAnalysis.put("if", Collections.singletonMap("properties",
        Collections.singletonMap("analysis", Collections.singletonMap("const", "hydrateDose"))));
    Map<String, Object> doseRequirements = new LinkedHashMap<String, Object>();
    doseRequirements.put("required", Arrays.asList("inhibitor", "waterBasis", "pressure_bara", "temperature_C",
        "requiredMargin_C", "waterKgPerHour", "maxKgPerKgWater"));
    Map<String, Object> doseFields = new LinkedHashMap<String, Object>();
    doseFields.put("inhibitor", Collections.singletonMap("enum", Arrays.asList("MEG", "methanol", "ethanol")));
    doseFields.put("waterBasis", Collections.singletonMap("const", "freeWater"));
    doseFields.put("model", Collections.singletonMap("const", "CPA"));
    doseFields.put("pressure_bara", Collections.singletonMap("exclusiveMinimum", 0));
    doseFields.put("temperature_C", Collections.singletonMap("exclusiveMinimum", -273.15));
    doseFields.put("requiredMargin_C", Collections.singletonMap("minimum", 0));
    doseFields.put("waterKgPerHour", Collections.singletonMap("exclusiveMinimum", 0));
    Map<String, Object> totalCap = new LinkedHashMap<String, Object>();
    totalCap.put("exclusiveMinimum", 0);
    totalCap.put("maximum", 2);
    doseFields.put("maxKgPerKgWater", totalCap);
    doseRequirements.put("properties", doseFields);
    doseAnalysis.put("then", doseRequirements);
    // The other analyses can do without a fluid, for example when the densities are given.
    Map<String, Object> fluidAnalysis = new LinkedHashMap<String, Object>();
    fluidAnalysis.put("if",
        Collections.singletonMap("properties",
            Collections.singletonMap("analysis", Collections.singletonMap("enum", Arrays.asList("hydrateRiskMap",
                "hydrateDose", "waxAppearance", "shutInRestart", "waterPhaseBoundaries")))));
    fluidAnalysis.put("then", Collections.singletonMap("required", Collections.singletonList("components")));
    schema.put("allOf",
        Arrays.asList(fluidAnalysis, boundaryAnalysis, ecpaAnalysis, doseAnalysis, shutInRestartRequirements()));

    return GSON.toJson(schema);
  }

  /**
   * Adds the fields that belong to one flow assurance analysis.
   *
   * @param properties schema properties to extend
   */
  private static void putFlowAssuranceFields(Map<String, Object> properties) {
    properties.put("flowVelocity_m_s", numberProp("CO2Corrosion, required"));
    properties.put("CO2MoleFraction",
        numberProp("CO2Corrosion: CO2 in the gas. Replaces the value of the gas phase of components"));
    properties.put("H2SMoleFraction", numberProp("CO2Corrosion: H2S in the gas. Replaces the value of components"));
    properties.put("inhibitorEfficiency", numberProp("CO2Corrosion: 0 to 1, default 0"));
    properties.put("pipeDiameter_m", numberProp("CO2Corrosion and erosion: inner diameter"));
    properties.put("mixtureVelocity_m_s", numberProp("erosion, required"));
    properties.put("mixtureDensity_kg_m3", numberProp("erosion: replaces the density of components"));
    properties.put("sandRate_kg_day", numberProp("erosion: without it, only the API RP 14E velocity is calculated"));
    properties.put("geometry", stringProp("erosion: straight, elbow, tee, blind_tee, reducer, choke or weld"));
    properties.put("wallThickness_mm", numberProp("erosion. In pipelineCooldown another way to give wallThickness_m"));
    properties.put("initialFluidTemperature_C", numberProp("pipelineCooldown: default is temperature_C"));
    properties.put("ambientTemperature_C", numberProp("pipelineCooldown and shutInRestart"));
    properties.put("targetTemperature_C", numberProp("pipelineCooldown: gives the time to this temperature"));
    properties.put("totalTimeHours",
        numberProp("pipelineCooldown: positive calculated time, default 48, maximum 8760"));
    properties.put("internalDiameter_m", numberProp("pipelineCooldown and shutInRestart"));
    properties.put("wallThickness_m", numberProp("pipelineCooldown, default 0.0127, and shutInRestart, default 0.02. "
        + "The wall holds most of the heat of a gas line"));
    properties.put("overallUValue_W_m2K",
        numberProp(
            "pipelineCooldown: positive U on the outer diameter; bypasses layer resistance, not layer thermal mass. "
                + "shutInRestart, required: U of the pipe"));
    properties.put("overallUValue_Wm2K", numberProp("Same as overallUValue_W_m2K, in pipelineCooldown"));
    properties.put("insulationThickness_m", numberProp("pipelineCooldown: nonnegative, default 0.05 m"));
    properties.put("insulationThickness_mm",
        numberProp("Same as insulationThickness_m, but in mm, in pipelineCooldown"));
    properties.put("insulationConductivity_W_mK", numberProp("pipelineCooldown"));
    properties.put("fluidDensity_kg_m3", numberProp("pipelineCooldown: replaces the density of components"));
    properties.put("fluidSpecificHeat_J_kgK", numberProp("pipelineCooldown: replaces the heat capacity of components"));
    Map<String, Object> cooldownConfig = new LinkedHashMap<String, Object>();
    cooldownConfig.put("type", "object");
    cooldownConfig.put("description", "Optional pipelineCooldown thermal parameters; prefer top-level fields, "
        + "do not repeat any parameter or alias across locations. No pipe or cooldown wrapper.");
    Map<String, Object> cooldownProperties = new LinkedHashMap<String, Object>();
    for (String name : FlowAssuranceFields.COOLDOWN) {
      cooldownProperties.put(name, properties.get(name));
    }
    cooldownConfig.put("properties", cooldownProperties);
    cooldownConfig.put("additionalProperties", false);
    properties.put("analysisConfig", cooldownConfig);
    Map<String, Object> sara = new LinkedHashMap<String, Object>();
    for (String fraction : Arrays.asList("saturates", "aromatics", "resins", "asphaltenes")) {
      sara.put(fraction, numberProp("Mass fraction or wt% of the oil"));
    }
    properties.put("SARA", objectProp("asphalteneStability: saturates, aromatics, resins and asphaltenes, "
        + "either mass fractions summing to 1.0 or wt% summing to 100 (1% total tolerance)", sara));
    properties.put("reservoirPressure_bara", numberProp("asphalteneStability: default is pressure_bara"));
    properties.put("saturationPressure_bara",
        numberProp("asphalteneStability: measured value. Without it, calculated from components at temperature_C"));
    properties.put("density_kg_m3", numberProp("asphalteneStability: measured density of the oil at reservoir "
        + "conditions. Without it, calculated from components"));
    properties.put("gasDensity_kg_m3", numberProp("erosion: accepted, but without effect. Give mixtureDensity_kg_m3"));
    properties.put("liquidDensity_kg_m3",
        numberProp("erosion: accepted, but without effect. Give mixtureDensity_kg_m3"));
    putScaleFields(properties);
  }

  /**
   * Adds the water analysis of {@code scalePrediction}. Each ion can have the name of {@code runChemistry} too.
   *
   * @param properties schema properties to extend
   */
  private static void putScaleFields(Map<String, Object> properties) {
    properties.put("temperature_K", numberProp("scalePrediction: temperature in kelvin, instead of temperature_C"));
    String[][] used = {{"calcium_mgL", "ca_mgL"}, {"barium_mgL", "ba_mgL"}, {"strontium_mgL", "sr_mgL"},
        {"magnesium_mgL", "mg_mgL"}, {"sodium_mgL", "na_mgL"}, {"iron_mgL", "fe_mgL"},
        {"sulphate_mgL", "so4_mgL", "sulfate_mgL"}, {"bicarbonate_mgL", "hco3_mgL"}, {"TDS_mgL", "tds_mgL"}};
    putNames(properties, used, "scalePrediction: mg/L in the water");
    String[][] unused = {{"potassium_mgL", "k_mgL"}, {"chloride_mgL", "cl_mgL"}, {"carbonate_mgL", "co3_mgL"},
        {"co2_mgL"}};
    putNames(properties, unused, "scalePrediction: accepted as a part of the water analysis, but without effect. "
        + "Give TDS_mgL for the total salt and CO2PartialPressure_bara for the CO2. mg/L");
    putNames(properties, new String[][] {{"CO2PartialPressure_bara", "pCO2_bar"}}, "scalePrediction: bara");
    properties.put("pH", numberProp("scalePrediction"));
  }

  /**
   * Adds numbers that can be given with more than one name.
   *
   * @param properties schema properties to extend
   * @param fields names of each number, with the main name first
   * @param description description of the main name
   */
  private static void putNames(Map<String, Object> properties, String[][] fields, String description) {
    for (String[] names : fields) {
      properties.put(names[0], numberProp(description));
      for (int i = 1; i < names.length; i++) {
        properties.put(names[i], numberProp("Same as " + names[0]));
      }
    }
  }

  /**
   * Describes one point of a pipeline profile.
   *
   * @return properties of a station
   */
  private static Map<String, Object> stationProperties() {
    Map<String, Object> station = new LinkedHashMap<String, Object>();
    station.put("km", numberProp("Distance along the pipeline"));
    station.put("pressure_bara", numberProp("Pressure at the station"));
    station.put("temperature_C", numberProp("Temperature at the station"));
    return station;
  }

  /**
   * Adds the fields of {@code waxAppearance}.
   *
   * @param properties schema properties to extend
   */
  private static void putWaxFields(Map<String, Object> properties) {
    properties.put("waxBasis", enumProp(
        "waxAppearance: live (default) is the fluid as given, and stockOil is its oil " + "at 15 C and 1.01325 bara",
        Arrays.asList("live", "stockOil")));
    properties.put("waxModel", stringProp("waxAppearance: Pedersen (default), Wilson, Won or Coutinho"));
    Map<String, Object> range = new LinkedHashMap<String, Object>();
    range.put("startC", numberProp("Coldest temperature in C"));
    range.put("endC", numberProp("Warmest temperature in C"));
    range.put("stepC", numberProp("Step in C, default 5"));
    Map<String, Object> temperatureRange = objectProp("waxAppearance: temperatures to search for wax", range);
    temperatureRange.put("required", Arrays.asList("startC", "endC"));
    properties.put("temperatureRange", temperatureRange);
    Map<String, Object> parameters = new LinkedHashMap<String, Object>();
    parameters.put("fusionFactor", numberProp("Factor on the heat of fusion, default 1"));
    parameters.put("tripleFactor", numberProp("Factor on the triple point temperature, default 1"));
    parameters.put("paraffinA", numberProp("Parameter A of the paraffin content, default 1.074"));
    properties.put("waxParameters", objectProp("waxAppearance: tuning of the wax model", parameters));
    Map<String, Object> observation = new LinkedHashMap<String, Object>();
    observation.put("temperature_C", numberProp("Measured temperature, which must be on the grid of temperatureRange"));
    observation.put("massFraction", numberProp("Measured mass fraction of wax in the feed, 0 to 1"));
    observation.put("sigma", numberProp("Standard uncertainty of the mass fraction"));
    Map<String, Object> calibration = new LinkedHashMap<String, Object>();
    calibration.put("candidates", objectArraySchema("1 to 24 sets of waxParameters to compare", parameters));
    calibration.put("wat_C", numberProp("Measured wax appearance temperature"));
    calibration.put("watSigma_C", numberProp("Standard uncertainty of wat_C, required with it"));
    calibration.put("fractions", objectArraySchema("Measured wax fractions (DSC)", observation));
    properties.put("waxCalibration",
        objectProp("waxAppearance: candidates and weighted WAT or DSC observations", calibration));
    Map<String, Object> hydrateFluid = new LinkedHashMap<String, Object>();
    hydrateFluid.put("model", stringProp("Thermodynamic model of this fluid, default SRK"));
    hydrateFluid.put("mixingRule", stringProp("Mixing rule of this fluid"));
    Map<String, Object> feed = objectProp("Component-to-mole-fraction map with water");
    feed.put("additionalProperties", numberProp("Amount on a mole basis"));
    hydrateFluid.put("components", feed);
    properties.put("hydrateFluid", objectProp(
        "waxAppearance: wet fluid that gives the hydrate margin at each station of profilePoints", hydrateFluid));
    properties.put("sensitivityFraction",
        numberProp("waxAppearance: relative plus molar mass perturbation at fixed kij"));
  }

  /**
   * Lists the fields that {@code shutInRestart} cannot run without. Three of them have a second name, so either name is
   * enough.
   *
   * @return conditional schema for the analysis
   */
  private static Map<String, Object> shutInRestartRequirements() {
    Map<String, Object> required = new LinkedHashMap<>();
    required.put("required", Arrays.asList("temperature_C", "pressure_bara", "flow_kg_s", "length_m", "sections",
        "shutIn_s", "restart_s", "restart_kg_s", "restartPressure_bara", "sample_s", "wax_C"));
    required.put("allOf",
        Arrays.asList(
            Map.of("oneOf", Arrays.asList(requiredSchema("internalDiameter_m"), requiredSchema("diameter_m"))),
            Map.of("oneOf",
                Arrays.asList(requiredSchema("overallUValue_W_m2K"), requiredSchema("heatTransferCoefficient_W_m2K"))),
            Map.of("oneOf",
                Arrays.asList(requiredSchema("ambientTemperature_C"), requiredSchema("surfaceTemperature_C")))));
    Map<String, Object> rule = new LinkedHashMap<>();
    rule.put("if", Map.of("properties", Map.of("analysis", Map.of("const", "shutInRestart"))));
    rule.put("then", required);
    return rule;
  }

  /**
   * Adds the pipe and the numerical grid of {@code shutInRestart}.
   *
   * @param properties schema properties to extend
   */
  private static void putShutInRestartFields(Map<String, Object> properties) {
    properties.put("flow_kg_s", numberProp("shutInRestart, required: mass flow before the shut-in"));
    properties.put("length_m", numberProp("shutInRestart, required: length of the pipe"));
    properties.put("sections", intProp("shutInRestart, required: number of pipe sections, 3 to 100"));
    properties.put("diameter_m", sameAs("internalDiameter_m, in shutInRestart"));
    properties.put("heatTransferCoefficient_W_m2K", sameAs("overallUValue_W_m2K, in shutInRestart"));
    properties.put("surfaceTemperature_C", sameAs("ambientTemperature_C, in shutInRestart"));
  }

  /**
   * Adds the fields of {@code demulsifierDoseOptimization}.
   *
   * @param properties schema properties to extend
   */
  private static void putDemulsifierFields(Map<String, Object> properties) {
    String[][] numbers = {{"untreatedOIW_mgL", "oil in water without demulsifier, default 100 mg/L"},
        {"waterRate_m3_h", "water rate, default 100 m3/h"}, {"minimumDosePpm", "lowest dose to try, default 0"},
        {"maximumDosePpm", "highest dose to try, default 120"}, {"doseStepPpm", "step between doses, default 1"},
        {"safetyMarginMgL", "margin below the limit, default 3 mg/L"},
        {"maxRemovalFraction", "largest fraction of the oil that the chemical removes"},
        {"halfEffectDosePpm", "dose with half of the largest effect"},
        {"hillCoefficient", "steepness of the dose response"}, {"optimumDosePpm", "dose where overdosing starts"},
        {"overdoseSensitivity", "loss of effect above optimumDosePpm"},
        {"minimumOIW_mgL", "lowest oil in water that can be reached"},
        {"holdUpVolume_m3", "water volume that delays the chemical"}, {"waterDensity_kg_m3", "density of the water"},
        {"decayHalfLife_h", "half-life of the chemical"},
        {"currentEffectiveDosePpm", "effective dose in the water now"},
        {"optimizationHorizonHours", "time ahead to optimize for, default 1 h"},
        {"analyzerZeroOffset_mgL", "zero offset of the analyzer"},
        {"analyzerSpanFactor", "span factor of the analyzer"}, {"zeroDrift_mgL_per_day", "drift of the zero offset"},
        {"spanDrift_fraction_per_day", "drift of the span"},
        {"analyzerNoiseStd_mgL", "standard deviation of the analyzer"},
        {"analyzerConfidenceMultiplier", "standard deviations added to the reading, default 0"},
        {"daysSinceAnalyzerCalibration", "days since the analyzer was calibrated, default 0"},
        {"monthlyLimit_mgL", "limit of the monthly average"},
        {"projectedDailyWater_m3", "projected water volume per day, for the whole month"}};
    for (String[] number : numbers) {
      properties.put(number[0], numberProp("demulsifierDoseOptimization: " + number[1]));
    }
    properties.put("daysInMonth", intProp("demulsifierDoseOptimization: days in the month"));
    properties.put("dayOfMonth", intProp("demulsifierDoseOptimization: day of the month, default 1"));
    Map<String, Object> sample = new LinkedHashMap<String, Object>();
    sample.put("oiw_mgL", numberProp("Measured oil in water"));
    sample.put("waterVolume_m3", numberProp("Water volume of the sample period"));
    properties.put("monthlySamples",
        objectArraySchema("demulsifierDoseOptimization: samples so far this month", sample));
  }

  // ========== Standards Schemas ==========

  /**
   * Returns the JSON Schema for standards calculation input.
   *
   * @return JSON Schema string
   */
  public static String standardsInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "StandardsInput");
    schema.put("description", "Input for standards calculation (calculate_standard tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("standard",
        enumProp("Standard to calculate",
            Arrays.asList("ISO6976", "ISO6976_2016", "ISO12213", "ISO13443", "ISO18453", "ISO14687", "ISO15112",
                "ISO6578", "AGA3", "AGA7", "GPA2145", "GPA2172", "EN16723", "EN16726", "ASTM_D86", "ASTM_D445",
                "ASTM_D2500", "ASTM_D4052", "ASTM_D4294", "ASTM_D6377", "ASTM_D97", "BSW")));

    Map<String, Object> components = new LinkedHashMap<String, Object>();
    components.put("type", "object");
    components.put("description", "Component-to-mole-fraction map");
    Map<String, Object> addProps = new LinkedHashMap<String, Object>();
    addProps.put("type", "number");
    components.put("additionalProperties", addProps);
    properties.put("components", components);

    properties.put("model", enumProp("Thermodynamic model, default SRK. Other names are refused",
        Arrays.asList("SRK", "PR", "CPA", "GERG2008", "PCSAFT", "UMRPRU")));
    properties.put("mixingRule", stringProp("Mixing rule; the default follows the model"));
    properties.put("temperature_C", numberProp("Metering temperature (default: 15 C)"));
    properties.put("pressure_bara", numberProp("Metering pressure (default: 1.01325 bara)"));
    putStateWithUnit(properties);
    Map<String, Object> isoOptions = new LinkedHashMap<String, Object>();
    isoOptions.put("volumeReferenceTemperature_C", numberProp("ISO 6976 volume reference (default: 15 C)"));
    isoOptions.put("energyReferenceTemperature_C", numberProp("ISO 6976 combustion reference (default: 15 C)"));
    isoOptions.put("calculationType",
        enumProp("ISO 6976 energy basis (default: volume)", Arrays.asList("volume", "mass", "molar")));
    properties.putAll(isoOptions);
    Map<String, Object> config = new LinkedHashMap<String, Object>();
    config.put("type", "object");
    StringBuilder options = new StringBuilder("Options of the standard, required fields end with !. ISO6976 has the "
        + "reference conditions, which must not conflict with top-level values");
    Map<String, Object> configFields = new LinkedHashMap<String, Object>(isoOptions);
    for (String standard : StandardsRunner.getSupportedStandards()) {
      List<String> fields = StandardsRunner.getConfigFields(standard);
      if (!fields.isEmpty()) {
        options.append(". ").append(standard).append(": ").append(String.join(", ", fields));
      }
      for (String field : fields) {
        String name = field.replace("!", "");
        configFields.put(name,
            "grade".equals(name) || "tapType".equals(name) || "networkType".equals(name) ? stringProp("Text option")
                : numberProp("Value in the unit of the name"));
      }
    }
    config.put("description", options.toString());
    config.put("properties", configFields);
    config.put("additionalProperties", false);
    properties.put("standardConfig", config);

    schema.put("properties", properties);
    schema.put("required", Arrays.asList("components", "standard"));

    return GSON.toJson(schema);
  }

  // ========== Pipeline Schemas ==========

  /**
   * Lists the other names that the pipeline runner accepts for a pipe setting.
   *
   * @return preferred field name by accepted name
   */
  private static Map<String, String> pipeAliases() {
    Map<String, String> aliases = new LinkedHashMap<String, String>();
    String[][] names = {{"length_m", "length"}, {"sectionLengths_m", "lengthProfile_m", "sectionLengths"},
        {"diameter_m", "diameter"}, {"roughness_m", "pipeWallRoughness_m", "roughness"},
        {"numberOfIncrements", "numberOfSegments", "numberOfNodes"}, {"elevation_m", "elevationChange_m"},
        {"elevationProfile_m", "heightProfile_m", "elevationProfile"}, {"angle_degrees", "angle_deg"},
        {"heatTransferCoefficient_W_m2K", "uValue_W_m2K", "heatTransferCoefficient", "U_value"},
        {"heatTransferProfile_W_m2K", "uValueProfile_W_m2K", "heatTransferProfile"},
        {"surfaceTemperature_C", "ambientTemperature_C"}, {"surfaceTemperature_K", "ambientTemperature_K"},
        {"surfaceTemperatureProfile_C", "ambientTemperatureProfile_C"},
        {"surfaceTemperatureProfile_K", "ambientTemperatureProfile_K"}};
    for (String[] name : names) {
      for (int i = 1; i < name.length; i++) {
        aliases.put(name[i], name[0]);
      }
    }
    return Collections.unmodifiableMap(aliases);
  }

  /**
   * Returns the JSON Schema for pipeline simulation input.
   *
   * @return JSON Schema string
   */
  public static String pipelineInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "PipelineInput");
    schema.put("description", "Input for pipeline simulation (run_pipeline tool). Beggs and Brill is the default; "
        + "select twoFluid for finite-volume spatial multiphase profiles.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("analysis",
        enumProp("Pipeline analysis route", Arrays.asList("beggsAndBrill", "twoFluid", "wellToTopsideSlugControl")));
    properties.put("solver",
        enumProp("Pipeline solver (default: beggsBrill)", Arrays.asList("beggsBrill", "twoFluid")));
    properties.put("durationSeconds", numberProp("Well-to-topside replay duration in seconds (default: 90)"));
    properties.put("timeStepSeconds", numberProp("Well-to-topside reporting time step in seconds (default: 0.25)"));
    properties.put("sampleIntervalSeconds",
        numberProp("Well-to-topside time-series sampling interval in seconds (default: 1)"));
    properties.put("meshRefinement", intProp("Well-to-topside mesh refinement: 1 for 60 cells or 2 for 120 cells"));
    properties.put("detailLevel",
        enumProp("Response detail (default: FULL). beggsBrill returns the profile only with FULL",
            Arrays.asList("FULL", "SUMMARY", "MINIMUM", "HIDE")));
    properties.put("reportDetail", stringProp("Same as detailLevel"));
    properties.put("mode", stringProp("Same as analysis"));
    properties.put("model", enumProp("Thermodynamic model", Arrays.asList("SRK", "PR", "CPA")));

    Map<String, Object> components = new LinkedHashMap<String, Object>();
    components.put("type", "object");
    components.put("description", "Component-to-mole-fraction map");
    Map<String, Object> addProps = new LinkedHashMap<String, Object>();
    addProps.put("type", "number");
    components.put("additionalProperties", addProps);
    properties.put("components", components);

    properties.put("mixingRule", stringProp("Mixing rule; the default follows the model"));
    properties.put("temperature_C", numberProp("Inlet temperature in Celsius; 15 C without a temperature"));
    properties.put("temperature_K", numberProp("Inlet temperature in kelvin, instead of temperature_C"));
    properties.put("temperature", valueWithUnitSchema("Inlet temperature, instead of temperature_C", "Temperature unit",
        Arrays.asList("K", "C", "F", "R"), "K"));
    properties.put("pressure_bara", numberProp("Inlet pressure in bara; 50 bara without a pressure"));
    properties.put("pressure_bar", numberProp("Same as pressure_bara"));
    properties.put("pressure_barg", numberProp("Inlet pressure in barg, instead of pressure_bara"));
    properties.put("pressure", valueWithUnitSchema("Inlet pressure, instead of pressure_bara", "Pressure unit",
        Arrays.asList("bara", "barg", "Pa", "kPa", "MPa", "psi", "psia", "atm"), "bara"));

    Map<String, Object> flowRate = new LinkedHashMap<String, Object>();
    flowRate.put("type", "object");
    flowRate.put("description", "Flow rate with unit");
    Map<String, Object> frProps = new LinkedHashMap<String, Object>();
    frProps.put("value", numberProp("Numeric value"));
    frProps.put("unit", stringProp("Unit (kg/hr, MSm3/day, etc.)"));
    flowRate.put("properties", frProps);
    properties.put("flowRate", flowRate);

    Map<String, Object> pipe = new LinkedHashMap<String, Object>();
    pipe.put("type", "object");
    pipe.put("description", "Pipe geometry and configuration");
    Map<String, Object> pipeProps = new LinkedHashMap<String, Object>();
    pipeProps.put("diameter_m", numberProp("Inner diameter in metres"));
    pipeProps.put("length_m", numberProp("Length in metres"));
    pipeProps.put("elevation_m", numberProp("Elevation change in metres"));
    pipeProps.put("roughness_m", numberProp("Surface roughness in metres"));
    pipeProps.put("numberOfIncrements", intProp("Number of calculation segments (both solvers)"));
    pipeProps.put("numberOfSections", intProp("Number of finite-volume sections for twoFluid"));
    pipeProps.put("sectionLengths_m",
        numberArraySchema("Per-section lengths in metres; values define the twoFluid mesh and must sum to length_m"));
    pipeProps.put("elevationProfile_m",
        numberArraySchema("Per-section elevations in metres for twoFluid; length must match the mesh"));
    pipeProps.put("cellFaceElevationProfile_m",
        numberArraySchema("Elevations in metres at the ends of the sections for twoFluid, from inlet to outlet: one "
            + "value more than there are sections. Use it instead of elevationProfile_m"));
    pipeProps.put("heatTransferCoefficient_W_m2K",
        numberProp("Uniform overall heat-transfer coefficient in W/(m2 K), both solvers. Without it beggsBrill is "
            + "isothermal and twoFluid adiabatic; 0 gives an adiabatic pipe"));
    pipeProps.put("heatTransferProfile_W_m2K",
        numberArraySchema("Per-section overall heat-transfer coefficients in W/(m2 K), twoFluid only"));
    pipeProps.put("surfaceTemperature_C",
        numberProp("Uniform ambient/surface temperature in Celsius, both solvers. Used only with a heat-transfer "
            + "coefficient; 15 C is assumed with a warning when it is missing"));
    pipeProps.put("surfaceTemperature_K", numberProp("Uniform ambient/surface temperature in kelvin, both solvers"));
    pipeProps.put("surfaceTemperatureProfile_C",
        numberArraySchema("Per-section ambient/surface temperatures in Celsius, twoFluid only"));
    pipeProps.put("surfaceTemperatureProfile_K",
        numberArraySchema("Per-section ambient/surface temperatures in kelvin, twoFluid only"));
    pipeProps.put("steadyStateMaxWallClockTime_s",
        numberProp("Optional twoFluid steady-state wall-clock limit in seconds"));
    pipeProps.put("hydrateFormationTemperature_C",
        numberProp("Hydrate formation temperature in Celsius at the highest pressure in the line, twoFluid only. "
            + "Sections below it are counted as hydrate risk; without it the hydrate risk is not assessed"));
    pipeProps.put("hydrateFormationTemperature_K",
        numberProp("Same in kelvin, used when hydrateFormationTemperature_C is missing"));
    pipeProps.put("waxAppearanceTemperature_C", numberProp("Wax appearance temperature in Celsius, twoFluid only. "
        + "hasWaxRisk tells if a section is below it; without it the wax risk is not assessed"));
    pipeProps.put("waxAppearanceTemperature_K",
        numberProp("Same in kelvin, used when waxAppearanceTemperature_C is missing"));
    pipeProps.put("inletElevation_m", numberProp("Inlet elevation in metres, together with outletElevation_m"));
    pipeProps.put("outletElevation_m", numberProp("Outlet elevation in metres, together with inletElevation_m"));
    pipeProps.put("angle_degrees", numberProp("Pipe angle from horizontal in degrees, beggsBrill only"));
    PIPE_ALIASES.forEach((alias, field) -> pipeProps.put(alias, Map.of("description", "Same as " + field)));
    pipe.put("properties", pipeProps);
    properties.put("pipe", pipe);
    properties.put("transient", rateChangeSchema());
    properties.put("severeSlugging", severeSluggingSchema());

    schema.put("properties", properties);
    Map<String, Object> replayRoute = new LinkedHashMap<String, Object>();
    Map<String, Object> replayProperties = new LinkedHashMap<String, Object>();
    Map<String, Object> replayAnalysis = new LinkedHashMap<String, Object>();
    replayAnalysis.put("const", "wellToTopsideSlugControl");
    replayProperties.put("analysis", replayAnalysis);
    replayRoute.put("properties", replayProperties);
    replayRoute.put("required", Arrays.asList("analysis"));
    Map<String, Object> ordinaryRoute = new LinkedHashMap<String, Object>();
    ordinaryRoute.put("required", Arrays.asList("components", "pipe"));
    schema.put("anyOf", Arrays.asList(replayRoute, ordinaryRoute));

    return GSON.toJson(schema);
  }

  /**
   * Describes the rate change over time of a two-fluid pipeline.
   *
   * @return schema of the {@code transient} object
   */
  private static Map<String, Object> rateChangeSchema() {
    Map<String, Object> point = new LinkedHashMap<String, Object>();
    point.put("type", "object");
    Map<String, Object> pointFields = new LinkedHashMap<String, Object>();
    pointFields.put("time_s", numberProp("Time in seconds; 0 for the first point"));
    pointFields.put("massFlow_kg_h", numberProp("Feed rate in kg/h at that time"));
    point.put("properties", pointFields);
    point.put("required", Arrays.asList("time_s", "massFlow_kg_h"));
    point.put("additionalProperties", false);
    Map<String, Object> schedule = new LinkedHashMap<String, Object>();
    schedule.put("type", "array");
    schedule.put("minItems", 1);
    schedule.put("description",
        "Feed rate over time, linear between the points. The first point gives the steady start. "
            + "Two points with the same time make a step");
    schedule.put("items", point);

    Map<String, Object> fields = new LinkedHashMap<String, Object>();
    fields.put("duration_s", numberProp("Simulated time in seconds"));
    fields.put("boundarySchedule", schedule);
    fields.put("timeStep_s",
        numberProp("Step in seconds at which the feed rate changes (default 1). The solver divides " + "it further"));
    fields.put("sampleInterval_s", numberProp(
        "Interval of the time series in seconds, a multiple of timeStep_s. The " + "default gives about 100 samples"));
    fields.put("profileInterval_s", numberProp("Interval of the holdup and pressure profiles in seconds, a multiple of "
        + "timeStep_s. Without it only the first and last profile are returned, with detailLevel FULL"));
    fields.put("outletPressure_bara", numberProp("Constant outlet pressure in bara. The inlet pressure is then "
        + "calculated, and pressure_bara only sets the state of the feed. Without it the outlet keeps the pressure of "
        + "the steady state"));
    fields.put("maxWallClockTime_s", numberProp(
        "Calculation time in seconds after which the run stops and returns the " + "finished part (default 90)"));
    Map<String, Object> change = new LinkedHashMap<String, Object>();
    change.put("type", "object");
    change.put("description", "Rate change over time, such as a ramp-up or a turndown, twoFluid only");
    change.put("properties", fields);
    change.put("required", Arrays.asList("duration_s", "boundarySchedule"));
    change.put("additionalProperties", false);
    return change;
  }

  /**
   * Describes the severe-slugging calculation of a flowline and riser.
   *
   * @return schema of the {@code severeSlugging} object
   */
  private static Map<String, Object> severeSluggingSchema() {
    Map<String, Object> fields = new LinkedHashMap<String, Object>();
    fields.put("upstreamGasVolume_m3", numberProp("Gas space in m3 that is connected to the inlet and is not part of "
        + "the pipe, at line conditions; 0 for none. It has a large influence on the cycle"));
    fields.put("outletPressure_bara", numberProp("Constant pressure of the separator in bara"));
    fields.put("duration_s", numberProp("Simulated time in seconds. Cover the warm-up and at least three cycles"));
    fields.put("warmUp_s",
        numberProp("Time in seconds at the start that the statistics leave out (default 20 % of duration_s)"));
    fields.put("sampleInterval_s", numberProp("Interval of the time series in seconds (default about 200 samples). It "
        + "has no influence on the cycle statistics"));
    fields.put("profileInterval_s", numberProp("Interval of the holdup and pressure profiles in seconds, a multiple of "
        + "sampleInterval_s. Without it no profiles are returned"));
    fields.put("maxWallClockTime_s",
        numberProp("Calculation time in seconds after which the run stops and returns the finished part (default 90)"));
    Map<String, Object> slugging = new LinkedHashMap<String, Object>();
    slugging.put("type", "object");
    slugging.put("description",
        "Severe slugging of a flowline and riser at a constant feed rate, twoFluid only. Gives "
            + "a screening, the cycle (period, pressure swing, liquid surge) and the mass balance. Give the riser with "
            + "pipe.sectionLengths_m and pipe.cellFaceElevationProfile_m");
    slugging.put("properties", fields);
    slugging.put("required", Arrays.asList("upstreamGasVolume_m3", "outletPressure_bara", "duration_s"));
    slugging.put("additionalProperties", false);
    return slugging;
  }

  /**
   * Returns the JSON Schema for water-hammer screening input.
   *
   * @return JSON Schema string
   */
  public static String waterHammerInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "WaterHammerInput");
    schema.put("description", "Input for water/liquid hammer screening (run_water_hammer tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("studyName", stringProp("Study name or scenario identifier"));
    properties.put("model", enumProp("Thermodynamic model", Arrays.asList("SRK", "PR", "CPA")));

    Map<String, Object> components = new LinkedHashMap<String, Object>();
    components.put("type", "object");
    components.put("description", "Component-to-mole-fraction map, defaults to water if omitted");
    Map<String, Object> addProps = new LinkedHashMap<String, Object>();
    addProps.put("type", "number");
    components.put("additionalProperties", addProps);
    properties.put("components", components);
    properties.put("composition", sameAs("components"));

    properties.put("temperature_C", numberProp("Inlet temperature in Celsius; default 20"));
    properties.put("inletTemperature_C", sameAs("temperature_C"));
    properties.put("pressure_bara",
        numberProp("Inlet pressure in bara. Default 10. Leave out with pumpBoundary: suction pressure plus "
            + "pump head is used"));
    properties.put("inletPressure_bara", sameAs("pressure_bara"));
    properties.put("designPressure_bara",
        numberProp("Pipe design pressure or MAOP in bara. Without it, the peak pressure is not compared with a limit"));
    properties.put("maxAllowablePressure_bara", sameAs("designPressure_bara"));
    properties.put("MAOP_bara", sameAs("designPressure_bara"));
    properties.put("simulationTime_s", numberProp("Simulation duration in seconds"));
    properties.put("duration_s", sameAs("simulationTime_s"));
    properties.put("timeStep_s", numberProp("Requested transient time step in seconds"));
    properties.put("dt_s", sameAs("timeStep_s"));
    properties.put("closureTime_s", numberProp("Valve closure duration in seconds without eventSchedule; default 0.2"));
    properties.put("valveClosureTime_s", sameAs("closureTime_s"));
    properties.put("closureDuration_s", sameAs("closureTime_s"));
    properties.put("closureStart_s", numberProp("Start of the closure in seconds without eventSchedule; default 0"));
    properties.put("valveOpening", numberProp("Valve opening at the start, 0 to 1; default 1"));
    properties.put("initialValveOpening", sameAs("valveOpening"));
    properties.put("pipeName", stringProp("Name of the pipe"));
    properties.put("sourceReferences", untypedArraySchema("Sources of the input, repeated in the result"));

    properties.put("valveBackPressure_bara", numberProp("Independent absolute valve receiver pressure, bara"));
    properties.put("upstreamBoundary", enumProp("Initial acoustic inlet condition",
        Arrays.asList("RESERVOIR", "CLOSED_END", "CONSTANT_FLOW", "PUMP")));
    Map<String, Object> liftValve = new LinkedHashMap<String, Object>();
    liftValve.put("type", "object");
    liftValve.put("description", "EXPERIMENTAL ideal translating equal-area inelastic check valve; requires static "
        + "initial force/flow balance, downstream VALVE and empty eventSchedule. No vendor/full-trip qualification.");
    Map<String, Object> liftProperties = new LinkedHashMap<String, Object>();
    liftProperties.put("mass_kg", numberProp("Positive effective translating mass, kg"));
    liftProperties.put("damping_N_s_m", numberProp("Nonnegative physical damping, N s/m"));
    liftProperties.put("stiffness_N_m", numberProp("Nonnegative spring stiffness, N/m"));
    liftProperties.put("preload_N", numberProp("Nonnegative closing preload, N"));
    liftProperties.put("pressureArea_m2", numberProp("Positive equal pressure/swept-volume area, m2"));
    liftProperties.put("dischargeCoefficient", numberProp("Positive orifice discharge coefficient at most one"));
    liftProperties.put("orificeWidth_m", numberProp("Positive orifice area per unit lift, m"));
    liftProperties.put("maximumLift_m", numberProp("Positive upper stop, m"));
    liftProperties.put("initialLift_m", numberProp("Initial force/flow-balanced open lift, m"));
    liftProperties.put("provenance", stringProp("Required source/applicability; declare synthetic inputs"));
    properties.put("downstreamBoundary", stringProp("Acoustic outlet condition; default VALVE"));
    properties.put("pumpBoundary", pumpBoundarySchema());
    properties.put("valveBoundary", valveBoundarySchema());
    liftValve.put("properties", liftProperties);
    liftValve.put("required", new ArrayList<String>(liftProperties.keySet()));
    properties.put("liftCheckValve", liftValve);

    Map<String, Object> flowRate = new LinkedHashMap<String, Object>();
    flowRate.put("type", "object");
    Map<String, Object> frProps = new LinkedHashMap<String, Object>();
    frProps.put("value", numberProp("Numeric flow-rate value"));
    frProps.put("amount", sameAs("value"));
    frProps.put("unit", stringProp("Flow-rate unit, for example kg/hr"));
    flowRate.put("properties", frProps);
    properties.put("flowRate", flowRate);

    Map<String, Object> pipe = new LinkedHashMap<String, Object>();
    pipe.put("type", "object");
    pipe.put("description", "Equivalent pipe geometry for single-line screening");
    Map<String, Object> pipeProps = hammerPipeFields();
    Map<String, Object> numerics = new LinkedHashMap<String, Object>();
    numerics.put("numberOfNodes", intProp("Transient computational node count; default 80"));
    numerics.put("nodes", sameAs("numberOfNodes"));
    numerics.put("courantNumber", numberProp("Courant number, at most 1; default 0.9"));
    numerics.put("waveSpeed_m_s", numberProp("Optional acoustic wave-speed override"));
    numerics.put("waveSpeed", sameAs("waveSpeed_m_s"));
    pipeProps.putAll(numerics);
    pipe.put("properties", pipeProps);
    properties.put("pipe", pipe);
    properties.put("pipeline", sameAs("pipe", pipeProps));
    // The study reads the pipe fields at the top level too, but not with every alias.
    properties.putAll(numerics);
    for (String field : Arrays.asList("length_m", "diameter_m", "wallThickness_m", "wallThickness", "roughness_m",
        "pipeWallRoughness", "elevation_m", "elevationChange_m")) {
      properties.put(field, Map.of("description", "Same as pipe." + field + ", which has priority"));
    }

    Map<String, Object> route = new LinkedHashMap<String, Object>();
    route.put("type", "object");
    route.put("description", "Optional STID/E3D route with segments containing length, diameter, elevation, "
        + "wall thickness, roughness, and minorLosses");
    route.put("properties", Map.of("segments", hammerSegmentsSchema()));
    properties.put("stidRoute", route);
    properties.put("route", sameAs("stidRoute", Map.of("segments", hammerSegmentsSchema())));
    properties.put("lineListRoute", sameAs("stidRoute", Map.of("segments", hammerSegmentsSchema())));

    Map<String, Object> fieldData = new LinkedHashMap<String, Object>();
    fieldData.put("type", "object");
    fieldData.put("description", "Optional tagreader overrides such as inletPressure_bara, inletTemperature_C, "
        + "flowRate_kg_hr, and valveOpening");
    Map<String, Object> measured = hammerFieldData();
    fieldData.put("properties", measured);
    properties.put("fieldData", fieldData);
    properties.put("tagreader", sameAs("fieldData", measured));
    properties.put("tags", sameAs("fieldData", measured));

    Map<String, Object> events = new LinkedHashMap<String, Object>();
    events.put("type", "array");
    events.put("description", "Valve event schedule with type, startTime_s, duration_s, startOpening, endOpening");
    Map<String, Object> event = objectProp("Valve closure or opening event");
    event.put("properties", hammerEventFields());
    events.put("items", event);
    properties.put("eventSchedule", events);

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("flowRate"));
    List<Map<String, Object>> geometries = new ArrayList<Map<String, Object>>();
    for (String geometry : Arrays.asList("pipe", "pipeline", "stidRoute", "route", "lineListRoute", "length_m")) {
      geometries.add(Map.of("required", Collections.singletonList(geometry)));
    }
    schema.put("anyOf", geometries);
    return GSON.toJson(schema);
  }

  /**
   * Describes a field that is another name for a field.
   *
   * @param field main name of the field
   * @return the schema map
   */
  private static Map<String, Object> sameAs(String field) {
    return Map.of("description", "Same as " + field);
  }

  /**
   * Describes an object that is another name for an object.
   *
   * @param field main name of the object
   * @param fields fields of the object
   * @return the schema map
   */
  private static Map<String, Object> sameAs(String field, Map<String, Object> fields) {
    return Map.of("description", "Same as " + field, "properties", fields);
  }

  /**
   * Lists the geometry fields of a pipe or a route segment in the water hammer input, with the other accepted names.
   *
   * @return changeable map of property schemas
   */
  private static Map<String, Object> hammerPipeFields() {
    Map<String, Object> fields = new LinkedHashMap<String, Object>();
    fields.put("length_m", numberProp("Length in metres; default 1000 for a pipe"));
    fields.put("lengthMeters", sameAs("length_m"));
    fields.put("length", sameAs("length_m"));
    fields.put("diameter_m", numberProp("Internal diameter in metres; default 0.2"));
    fields.put("internalDiameter_m", sameAs("diameter_m"));
    fields.put("diameterMeters", sameAs("diameter_m"));
    fields.put("diameter", sameAs("diameter_m"));
    fields.put("wallThickness_m", numberProp("Wall thickness in metres; default 0.01"));
    fields.put("wallThickness", sameAs("wallThickness_m"));
    fields.put("wall_thickness_m", sameAs("wallThickness_m"));
    fields.put("roughness_m", numberProp("Roughness in metres; default 4.6e-5"));
    fields.put("pipeWallRoughness", sameAs("roughness_m"));
    fields.put("roughness", sameAs("roughness_m"));
    fields.put("elevation_m", numberProp("Elevation change from inlet to outlet in metres; default 0"));
    fields.put("elevationChange_m", sameAs("elevation_m"));
    fields.put("elevationChange", sameAs("elevation_m"));
    return fields;
  }

  /**
   * Describes the segments of a route in the water hammer input.
   *
   * @return the schema map
   */
  private static Map<String, Object> hammerSegmentsSchema() {
    Map<String, Object> loss = new LinkedHashMap<String, Object>();
    loss.put("kValue", numberProp("Loss coefficient K"));
    loss.put("k_value", sameAs("kValue"));
    loss.put("K", sameAs("kValue"));
    loss.put("type", stringProp("Label only: kind of fitting"));
    loss.put("fittingType", stringProp("Label only: kind of fitting"));
    Map<String, Object> segment = hammerPipeFields();
    segment.put("minorLosses", recordArraySchema("Fittings, added as equivalent length", loss));
    for (String label : Arrays.asList("segmentId", "fromNode", "toNode", "pipeName", "lineNumber", "sourceRef",
        "sourceReference", "sourceLength", "sourceNominalDiameter")) {
      segment.put(label, Map.of("description", "Label only, not used in the calculation"));
    }
    return recordArraySchema("Pipe segments from inlet to outlet", segment);
  }

  /**
   * Lists the measured values that replace design values in the water hammer input.
   *
   * @return map of property schemas
   */
  private static Map<String, Object> hammerFieldData() {
    Map<String, Object> fields = new LinkedHashMap<String, Object>();
    fields.put("inletTemperature_C", numberProp("Replaces temperature_C"));
    fields.put("temperature_C", sameAs("inletTemperature_C"));
    fields.put("inletPressure_bara", numberProp("Replaces pressure_bara"));
    fields.put("pressure_bara", sameAs("inletPressure_bara"));
    fields.put("flowRate_kg_hr", numberProp("Replaces flowRate"));
    fields.put("massFlow_kg_hr", sameAs("flowRate_kg_hr"));
    fields.put("valveOpening", numberProp("Replaces valveOpening, 0 to 1"));
    fields.put("initialValveOpening", sameAs("valveOpening"));
    fields.put("valveBackPressure_bara", numberProp("Replaces valveBackPressure_bara"));
    for (String label : Arrays.asList("source", "timestamp")) {
      fields.put(label, Map.of("description", "Label only, not used in the calculation"));
    }
    return fields;
  }

  /**
   * Lists the fields of a valve event in the water hammer input.
   *
   * @return map of property schemas
   */
  private static Map<String, Object> hammerEventFields() {
    Map<String, Object> fields = new LinkedHashMap<String, Object>();
    fields.put("type", stringProp("VALVE_CLOSURE or VALVE_OPENING; default VALVE_CLOSURE"));
    fields.put("startTime_s", numberProp("Start of the event in seconds; default 0"));
    fields.put("time_s", sameAs("startTime_s"));
    fields.put("duration_s", numberProp("Duration in seconds, 0 for an instantaneous event. Always needed"));
    fields.put("startOpening", numberProp("Opening at the start, 0 to 1; default is the opening before the event"));
    fields.put("startOpeningFraction", sameAs("startOpening"));
    fields.put("endOpening", numberProp("Opening at the end, 0 to 1; default 0 for a closure and 1 for an opening"));
    fields.put("endOpeningFraction", sameAs("endOpening"));
    fields.put("source", Map.of("description", "Label only, not used in the calculation"));
    return fields;
  }

  /**
   * Describes the pump at the inlet in the water hammer input.
   *
   * @return the schema map
   */
  private static Map<String, Object> pumpBoundarySchema() {
    Map<String, Object> fields = new LinkedHashMap<String, Object>();
    fields.put("referenceSpeed_rpm", numberProp("Speed of the pump curve"));
    fields.put("flow_m3_hr", numberArraySchema("Flow points of the pump curve"));
    fields.put("head", numberArraySchema("Head at each flow, in headUnit"));
    fields.put("headUnit", stringProp("Unit of head, for example meter"));
    fields.put("efficiency_percent", numberArraySchema("Efficiency at each flow"));
    fields.put("minimumSpeed_rpm", numberProp("Lowest speed where the curve holds"));
    fields.put("maximumSpeed_rpm", numberProp("Highest speed where the curve holds"));
    fields.put("time_s", numberArraySchema("Times of the actual speed"));
    fields.put("actualSpeed_rpm", numberArraySchema("Actual speed at each time"));
    fields.put("suctionPressure_bara", numberProp("Pressure at the pump suction in bara"));
    fields.put("provenance", stringProp("Source of the curve; say so when it is invented"));
    return hammerBoundary("Pump at the inlet, with upstreamBoundary PUMP", fields, Collections.emptySet());
  }

  /**
   * Describes a valve with a given capacity and travel in the water hammer input.
   *
   * @return the schema map
   */
  private static Map<String, Object> valveBoundarySchema() {
    Map<String, Object> fields = new LinkedHashMap<String, Object>();
    fields.put("openingFraction", numberArraySchema("Opening points of the capacity curve, 0 to 1"));
    fields.put("capacity", numberArraySchema("Capacity at each opening, in capacityUnit"));
    fields.put("capacityUnit",
        enumProp("Unit of capacity",
            Arrays.stream(neqsim.process.equipment.pipeline.AcousticValveBoundary.CapacityUnit.values()).map(Enum::name)
                .collect(java.util.stream.Collectors.toList())));
    fields.put("travelTime_s", numberArraySchema("Times of the actual opening"));
    fields.put("actualOpeningFraction", numberArraySchema("Actual opening at each time, 0 to 1"));
    fields.put("commandTime_s", numberProp("Time of the command; default 0"));
    fields.put("delay_s", numberProp("Delay from the command to the movement; default 0"));
    return hammerBoundary("Outlet valve with measured capacity and travel, instead of eventSchedule", fields,
        java.util.Set.of("commandTime_s", "delay_s"));
  }

  /**
   * Creates the schema of a boundary block.
   *
   * @param description what the block is
   * @param fields property schemas
   * @param optional fields that can be left out
   * @return the schema map
   */
  private static Map<String, Object> hammerBoundary(String description, Map<String, Object> fields,
      java.util.Set<String> optional) {
    Map<String, Object> boundary = objectProp(description);
    boundary.put("properties", fields);
    List<String> required = new ArrayList<String>(fields.keySet());
    required.removeAll(optional);
    boundary.put("required", required);
    return boundary;
  }

  // ========== Root-Cause Analysis Schemas ==========

  /**
   * Returns the JSON Schema for root-cause analysis input.
   *
   * @return JSON Schema string
   */
  public static String rootCauseInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "RootCauseAnalysisInput");
    schema.put("description", "Input for equipment root-cause analysis (run_root_cause_analysis tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("equipmentName", stringProp("Name of the equipment to diagnose"));
    properties.put("symptom",
        enumProp(
            "Optional observed symptom. Omit it, or use AUTO or AUTONOMOUS, to infer the symptom from historian data.",
            Arrays.asList("AUTO", "AUTONOMOUS", "TRIP", "HIGH_VIBRATION", "SEAL_FAILURE", "HIGH_TEMPERATURE",
                "LOW_EFFICIENCY", "PRESSURE_DEVIATION", "FLOW_DEVIATION", "HIGH_POWER", "SURGE_EVENT", "FOULING",
                "ABNORMAL_NOISE", "LIQUID_CARRYOVER")));
    properties.put("processJson", stringProp("ProcessSystem JSON definition accepted by ProcessSystem.fromJsonAndRun"));
    properties.put("simulationEnabled", boolProp("Whether to run conservative NeqSim perturbation verification"));
    properties.put("historianCsv",
        stringProp("CSV text with header row time,<tag1>,<tag2>... from tagreader or historian export"));

    properties.put("massBalance", massBalanceInputSchema());

    Map<String, Object> designLimits = new LinkedHashMap<String, Object>();
    designLimits.put("type", "object");
    designLimits.put("description", "Map of tag/parameter to [low, high] limits, for example {\"vibration\": [0, 8]}.");
    properties.put("designLimits", designLimits);

    Map<String, Object> stidData = new LinkedHashMap<String, Object>();
    stidData.put("type", "object");
    stidData.put("description",
        "STID/design data map such as design point, rated speed, normal operating value, " + "or datasheet references");
    properties.put("stidData", stidData);

    properties.put("diagnosisCase", diagnosisCaseSchema());
    properties.put("tagToEquipment", stringMapSchema(
        "Optional historian tag to process-equipment name map used to classify causal topology in autonomous mode"));

    schema.put("properties", properties);
    schema.put("required", Arrays.asList("equipmentName", "processJson"));
    return GSON.toJson(schema);
  }

  /**
   * Describes reproducibility, provenance, model identity, and operating context for one diagnosis.
   *
   * @return JSON Schema for the optional diagnosisCase input and output property
   */
  private static Map<String, Object> diagnosisCaseSchema() {
    Map<String, Object> fields = new LinkedHashMap<String, Object>();
    fields.put("caseId", stringProp("Caller-defined stable identifier for the diagnosis case"));
    fields.put("windowStartEpochSeconds", numberProp("Historian window start as Unix epoch seconds"));
    fields.put("windowEndEpochSeconds", numberProp("Historian window end as Unix epoch seconds"));
    fields.put("processModelId", stringProp("Stable identifier for the canonical process model"));
    fields.put("processModelRevision", stringProp("Revision of the canonical process model"));
    fields.put("dataSources", stringMapSchema("Source name to query, export, or evidence identifier"));
    fields.put("operatingContext", stringMapSchema("Operating-context key to string value"));
    fields.put("dataQuality", stringMapSchema("Data-quality key to string value"));

    Map<String, Object> dependentRequired = new LinkedHashMap<String, Object>();
    dependentRequired.put("windowStartEpochSeconds", Collections.singletonList("windowEndEpochSeconds"));
    dependentRequired.put("windowEndEpochSeconds", Collections.singletonList("windowStartEpochSeconds"));

    Map<String, Object> diagnosisCase = objectProp(
        "Optional reproducibility and provenance context; omitted fields are derived when possible");
    diagnosisCase.put("properties", fields);
    diagnosisCase.put("dependentRequired", dependentRequired);
    return diagnosisCase;
  }

  /**
   * Describes an object whose caller-defined keys all map to strings.
   *
   * @param description schema description
   * @return JSON Schema for a string-valued map
   */
  private static Map<String, Object> stringMapSchema(String description) {
    Map<String, Object> map = objectProp(description);
    map.put("additionalProperties", stringProp("String value"));
    return map;
  }

  /**
   * Describes the synchronized measurements and oriented meter graph for balance evidence.
   *
   * @return JSON Schema for the optional root-cause massBalance property
   */
  private static Map<String, Object> massBalanceInputSchema() {
    Map<String, Object> fields = new LinkedHashMap<String, Object>();
    Map<String, Object> interval = numberProp("Spacing between synchronized samples, in seconds");
    interval.put("exclusiveMinimum", 0);
    fields.put("sampleIntervalSeconds", interval);

    Map<String, Object> signals = objectProp("One equal-length series per inventory (kg) or flowmeter (signed kg/s)");
    Map<String, Object> series = numberArraySchema("Instantaneous samples in time order");
    series.put("minItems", 3);
    signals.put("additionalProperties", series);
    fields.put("signals", signals);

    Map<String, Object> bounds = objectProp(
        "Absolute error bounds on end minus start inventory, keyed by inventory tag");
    Map<String, Object> inventoryBound = numberProp("Maximum error in inventory change, kg");
    inventoryBound.put("minimum", 0);
    bounds.put("additionalProperties", inventoryBound);
    bounds.put("minProperties", 1);
    fields.put("inventoryChangeBoundsKg", bounds);

    Map<String, Object> meterFields = new LinkedHashMap<String, Object>();
    meterFields.put("tag", stringProp("Flowmeter signal tag"));
    Map<String, Object> endpoint = stringProp("Inventory signal tag, or null for an external boundary");
    endpoint.put("type", Arrays.asList("string", "null"));
    meterFields.put("from", endpoint);
    meterFields.put("to", endpoint);
    Map<String, Object> error = numberProp("Absolute error bound for a healthy meter, kg/s");
    error.put("minimum", 0);
    meterFields.put("errorKgPerS", error);
    Map<String, Object> meter = objectProp("Oriented connection; at least one endpoint must be internal");
    meter.put("properties", meterFields);
    meter.put("required", Arrays.asList("tag", "from", "to", "errorKgPerS"));
    meter.put("additionalProperties", false);
    Map<String, Object> meters = typedArraySchema("All measured boundary flows, each supplied once");
    meters.put("items", meter);
    meters.put("minItems", 1);
    fields.put("meters", meters);

    Map<String, Object> block = objectProp("Independent evidence from inventory-corrected mass balances");
    block.put("properties", fields);
    block.put("required", Arrays.asList("sampleIntervalSeconds", "signals", "inventoryChangeBoundsKg", "meters"));
    block.put("additionalProperties", false);
    return block;
  }

  /**
   * Returns the JSON Schema for root-cause analysis output.
   *
   * @return JSON Schema string
   */
  public static String rootCauseOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "RootCauseAnalysisOutput");
    schema.put("description", "Output from root-cause analysis with ranked hypotheses");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));
    properties.put("equipment", stringProp("Diagnosed equipment name"));
    properties.put("equipmentType", stringProp("Classified equipment type"));
    properties.put("symptom", stringProp("Analyzed symptom"));
    properties.put("mode", enumProp("Analysis mode", Arrays.asList("symptom", "autonomous")));
    properties.put("inferredSymptom", stringProp("Symptom selected by the analyzer"));
    properties.put("diagnosisCase", diagnosisCaseSchema());
    properties.put("anomalies", typedArraySchema("Historian anomalies detected in autonomous mode"));
    properties.put("relationships", typedArraySchema("Historian relationships detected in autonomous mode"));
    properties.put("causalEdges", typedArraySchema("Topology-classified causal edges detected in autonomous mode"));
    properties.put("dataPointsAnalyzed", intProp("Number of historian data points analyzed"));
    properties.put("parametersAnalyzed", intProp("Number of historian parameters analyzed"));
    properties.put("hypotheses",
        typedArraySchema("Ranked hypotheses with confidenceScore, priorProbability, likelihoodScore, "
            + "verificationScore, evidence, recommendedActions, and simulationSummary"));
    final Map<String, Object> balance = objectProp(
        "Inventory balance evidence independent of hypothesis confidence scores");
    Map<String, Object> balanceFields = new LinkedHashMap<String, Object>();
    balanceFields.put("status", enumProp("Single-fault screening outcome",
        Arrays.asList("WITHIN_BOUNDS", "SINGLE_CANDIDATE", "AMBIGUOUS", "UNEXPLAINED")));
    balanceFields.put("durationSeconds", numberProp("Time from first to last sample, s"));
    balanceFields.put("residuals",
        objectProp("Per inventory: netInflowKgPerS, accumulationKgPerS, residualKgPerS and boundKgPerS"));
    balanceFields.put("candidates",
        typedArraySchema("Compatible single faults with kind, tag, minimumKgPerS and maximumKgPerS"));
    balance.put("properties", balanceFields);
    properties.put("massBalance", balance);
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));
    return GSON.toJson(schema);
  }

  // ========== Reservoir Schemas ==========

  /**
   * Returns the JSON Schema for reservoir simulation input.
   *
   * @return JSON Schema string
   */
  public static String reservoirInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "ReservoirInput");
    schema.put("description", "Input for reservoir simulation (run_reservoir tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("model",
        enumProp("Thermodynamic model, default SRK. Lift tables and exportReservoirCoupling take only SRK and PR",
            Arrays.asList("SRK", "PR", "CPA")));
    properties.put("mixingRule", stringProp("Mixing rule; the default follows the model"));

    Map<String, Object> components = new LinkedHashMap<String, Object>();
    components.put("type", "object");
    components.put("description", "Component-to-mole-fraction map");
    Map<String, Object> addProps = new LinkedHashMap<String, Object>();
    addProps.put("type", "number");
    components.put("additionalProperties", addProps);
    properties.put("components", components);

    properties.put("reservoirTemperature_C", numberProp("Reservoir temperature (C)"));
    properties.put("reservoirPressure_bara", numberProp("Initial reservoir pressure (bara)"));
    properties.put("gasInPlace_GSm3",
        numberProp("Gas in place at 15 C and 1.01325 bara (GSm3), counted for the gas phase in the reservoir. "
            + "Give one volume for each phase that the fluid has. Without any volume the tank gets 1e9 m3 gas"));
    properties.put("oilInPlace_MSm3",
        numberProp("Oil in place at 15 C and 1.01325 bara (MSm3), counted for the oil phase in the reservoir"));
    properties.put("gasVolume_m3",
        numberProp("Gas phase volume at reservoir conditions (m3), instead of gasInPlace_GSm3. Zero if left out. "
            + "A volume for a phase that the fluid does not have is not used and gives a warning"));
    properties.put("oilVolume_m3",
        numberProp("Oil phase volume at reservoir conditions (m3), instead of oilInPlace_MSm3. Zero if left out"));
    properties.put("waterVolume_m3",
        numberProp("Water phase volume at reservoir conditions (m3), requires water. Zero if left out"));
    properties.put("gasVolume_Sm3",
        numberProp("Old name of gasVolume_m3. It is m3 in the reservoir, not standard m3, and gives a warning"));
    properties.put("oilVolume_Sm3",
        numberProp("Old name of oilVolume_m3. It is m3 in the reservoir, not standard m3, and gives a warning"));
    properties.put("waterVolume_Sm3", numberProp("Old name of waterVolume_m3. It is m3 in the reservoir"));
    properties.put("volumeBasis",
        enumProp(
            "corrected (default) uses mass divided by density in the tank, eos the volume without volume correction",
            Arrays.asList("corrected", "eos")));
    properties.put("simulationYears",
        intProp("Years to simulate. Without simulationYears and timeSteps only the start is given"));
    properties.put("timeSteps", intProp("Number of time steps to simulate, instead of simulationYears"));
    properties.put("timeStepDays", numberProp("Time step in days, default 30"));
    properties.put("lowPressureLimit_bara",
        numberProp("Reservoir pressure where all wells stop, default 50. See productionStopped_years in the reply"));

    Map<String, Object> producers = new LinkedHashMap<String, Object>();
    producers.put("type", "array");
    producers.put("description", "List of all wells, producers and injectors");
    Map<String, Object> prodItem = new LinkedHashMap<String, Object>();
    prodItem.put("type", "object");
    Map<String, Object> prodProps = new LinkedHashMap<String, Object>();
    prodProps.put("name", stringProp("Well name"));
    prodProps.put("type", stringProp("gas (default), oil, water, gasInjector or waterInjector"));
    prodProps.put("composition", objectProp(
        "gasInjector only: injection gas mole amounts by component. Required without a reservoir gas phase"));
    Map<String, Object> rate = new LinkedHashMap<String, Object>();
    rate.put("value", numberProp("Flow rate, zero or higher"));
    rate.put("unit", stringProp("Unit, default MSm3/day for gas. Required for oil and water"));
    prodProps.put("flowRate",
        objectProp("value and unit. For liquids use kg/hr or stock-tank Sm3/day. Fixed initial mass basis.", rate));
    prodItem.put("properties", prodProps);
    producers.put("items", prodItem);
    properties.put("producers", producers);

    schema.put("properties", properties);
    properties.put("action", enumProp("Leave out for a material balance. vfp gives lift tables, "
        + "exportReservoirCoupling METRIC PVT and controls, productionForecast annual targets, subsea SURF screening",
        Arrays.asList("vfp", "exportReservoirCoupling", "productionForecast", "subsea")));
    liftFields().forEach(properties::putIfAbsent);
    Map<String, Object> vfp = new LinkedHashMap<>();
    properties.put("pressures_bara", numberArraySchema("exportReservoirCoupling: 3 to 128 pressures in bara"));
    addCouplingProperties(properties);
    Map<String, Object> coupling = new LinkedHashMap<>();
    coupling.put("required",
        Arrays.asList("action", "components", "reservoirTemperature_C", "pressures_bara", "waterPvt"));
    coupling.put("properties",
        Collections.singletonMap("action", Collections.singletonMap("const", "exportReservoirCoupling")));
    vfp.put("required", Arrays.asList("action", "axes"));
    vfp.put("properties",
        java.util.Collections.singletonMap("action", java.util.Collections.singletonMap("const", "vfp")));
    Map<String, Object> tank = new LinkedHashMap<>();
    tank.put("required", Arrays.asList("components"));
    tank.put("not", java.util.Collections.singletonMap("required", Arrays.asList("action")));
    Map<String, Object> forecast = new LinkedHashMap<>();
    forecast.put("properties",
        Collections.singletonMap("action", Collections.singletonMap("const", "productionForecast")));
    forecast.put("required", Arrays.asList("action", "gasComposition", "liquidComposition", "flowline", "wellCount",
        "oilPI_Sm3d_bar", "host_bara", "years"));
    addForecastProperties(properties);
    Map<String, Object> subsea = new LinkedHashMap<>();
    subsea.put("properties", Collections.singletonMap("action", Collections.singletonMap("const", "subsea")));
    subsea.put("required", Arrays.asList("action", "components", "architecture", "wellCount", "waterDepth_m",
        "gasEquivalentSm3dPerWell", "wellhead_bara", "wellhead_C", "tieback_km", "seabed_C", "u_W_m2K", "diameter_in"));
    addSubseaProperties(properties);
    schema.put("oneOf", Arrays.asList(tank, vfp, coupling, forecast, subsea));

    return GSON.toJson(schema);
  }

  /**
   * Describes a lift table for a producer, with its surface fluids, tubing and tieback.
   *
   * @return schema of each field by name
   */
  private static Map<String, Object> liftFields() {
    Map<String, Object> fields = injectionFields();
    fields.put("wellType", stringProp(
        "gas (default, GAS/WGR/OGR), oil (OIL/WCT/GOR) or waterInjector. productionForecast takes only oil"));
    fields.put("model", enumProp("Thermodynamic model, default SRK", Arrays.asList("SRK", "PR")));
    fields.put("mixingRule", stringProp("Mixing rule; the default follows the model"));
    fields.put("gasComposition", objectProp("Surface gas component mole amounts"));
    fields.put("liquidComposition", objectProp("Stock-tank liquid component mole amounts"));
    fields.put("includeWater", boolProp("Add water to the well fluid, default true"));
    fields.put("datumDepth_m", numberProp("Datum depth in the table, default 0 m"));
    Map<String, Object> survey = new LinkedHashMap<String, Object>();
    survey.put("md_m", numberArraySchema("Measured depths in m"));
    survey.put("tvd_m", numberArraySchema("True vertical depths in m"));
    survey.put("innerDiameter_m", numberArraySchema("Inside diameters in m"));
    fields.put("survey", objectProp("md_m, tvd_m and innerDiameter_m arrays", survey));
    fields.put("numberOfSegments", intProp("Calculation segments in the tubing, default 6"));
    fields.put("roughness_m", numberProp("Tubing roughness in m, default 2.5e-5"));
    fields.put("correlation", stringProp("Tubing correlation, default GRAY, or for example BEGGS_BRILL_FLOW_MAP"));
    Map<String, Object> cap = new LinkedHashMap<String, Object>();
    cap.put("maxRate_Sm3d", numberProp("Highest rate in Sm3/day"));
    cap.put("penaltyBarPer100Percent", numberProp("Extra pressure at twice the highest rate, default 200 bar"));
    fields.put("rateCap", objectProp("Pressure penalty above a rate", cap));
    fields.put("failurePolicy", stringProp("FAIL (default) or EXTRAPOLATE_RATE"));
    fields.put("zeroRatioFloor", numberProp("Lowest ratio used in the calculation, default 0"));
    fields.put("title", stringProp("Title in the deck"));
    Map<String, Object> lines = typedArraySchema("Comment lines in the deck");
    lines.put("items", Map.of("type", "string"));
    fields.put("provenance", lines);
    Map<String, Object> segment = new LinkedHashMap<String, Object>();
    segment.put("length_m", numberProp("Length in m"));
    segment.put("elevationChange_m", numberProp("Change of elevation in m, default 0"));
    segment.put("innerDiameter_m", numberProp("Inside diameter in m"));
    Map<String, Object> line = new LinkedHashMap<String, Object>();
    line.put("segments", objectArraySchema("Segments from the wellhead to the host", segment));
    line.put("ambient_C", numberProp("Temperature around the line in Celsius, together with u_W_m2K"));
    line.put("u_W_m2K", numberProp("Overall heat transfer coefficient in W/(m2 K), together with ambient_C"));
    line.put("minInlet_bara", numberProp("Lowest inlet pressure in the search, default 1 bara"));
    line.put("maxInlet_bara", numberProp("Highest inlet pressure in the search, default 1000 bara"));
    fields.put("flowline", objectProp("segments with length_m, elevationChange_m and innerDiameter_m", line));
    return fields;
  }

  /**
   * Describes a lift table for a water injector, which has fewer fields than one for a producer.
   *
   * @return schema of each field by name
   */
  private static Map<String, Object> injectionFields() {
    Map<String, Object> fields = new LinkedHashMap<String, Object>();
    fields.put("action", stringProp("vfp"));
    fields.put("wellType", stringProp("waterInjector"));
    fields.put("tableNumber", intProp("Number of the table, default 1. Required for a waterInjector"));
    fields.put("unitSystem", stringProp("METRIC (default) or FIELD. Only METRIC for a waterInjector and for coupling"));
    fields.put("tvd_m",
        numberProp("True vertical depth of the tubing in m, instead of survey. Default 2500 for a producer"));
    fields.put("innerDiameter_m",
        numberProp("Inside diameter of the tubing in m, instead of survey. Default 0.1 for a producer"));
    fields.put("wellheadTemperature_C", numberProp("Wellhead temperature in Celsius. Default 40 for a producer"));
    fields.put("bottomholeTemperature_C", numberProp("Bottom-hole temperature in Celsius. Default 90 for a producer"));
    Map<String, Object> axes = new LinkedHashMap<String, Object>();
    axes.put("rates_Sm3d", numberArraySchema("Rates in Sm3/day"));
    axes.put("outletPressures_bara",
        numberArraySchema("Wellhead pressures, or host pressures with a flowline, in bara"));
    axes.put("waterRatios", numberArraySchema("Water-gas ratio or water cut. Not for a waterInjector"));
    axes.put("gasRatios", numberArraySchema("Oil-gas or gas-oil ratio. Not for a waterInjector"));
    fields.put("axes", objectProp("rates_Sm3d, outletPressures_bara, optional waterRatios and gasRatios", axes));
    return fields;
  }

  /**
   * Adds the water properties and the well controls of the reservoir coupling.
   *
   * @param properties properties of the reservoir input
   */
  private static void addCouplingProperties(Map<String, Object> properties) {
    Map<String, Object> water = new LinkedHashMap<String, Object>();
    water.put("density_kg_m3", numberProp("Water density at standard conditions in kg/m3"));
    water.put("reference_bara", numberProp("Reference pressure in bara"));
    water.put("Bw", numberProp("Formation volume factor at the reference pressure"));
    water.put("cw_per_bar", numberProp("Compressibility in 1/bar"));
    water.put("viscosity_cP", numberProp("Viscosity at the reference pressure in cP"));
    water.put("cv_per_bar", numberProp("Viscosibility in 1/bar"));
    properties.put("waterPvt",
        objectProp("density_kg_m3, reference_bara, Bw, cw_per_bar, viscosity_cP, cv_per_bar", water));
    properties.put("producer",
        objectProp("Oil producer: name, rate_Sm3d, bhpLimit_bara, outletLimit_bara, vfp", controlFields(liftFields())));
    properties.put("injector", objectProp("Water injector: name, rate_Sm3d, bhpLimit_bara, outletLimit_bara, vfp",
        controlFields(injectionFields())));
  }

  /**
   * Describes the control of one well in the reservoir coupling.
   *
   * @param table fields of the lift table of the well
   * @return schema of each field by name
   */
  private static Map<String, Object> controlFields(Map<String, Object> table) {
    Map<String, Object> fields = new LinkedHashMap<String, Object>();
    fields.put("name", stringProp("Eclipse well name with at most 8 letters, digits, _ or -"));
    fields.put("rate_Sm3d", numberProp("Target rate in Sm3/day"));
    fields.put("bhpLimit_bara", numberProp("Limit of the bottom-hole pressure in bara"));
    fields.put("outletLimit_bara", numberProp("Limit of the tubing-head or host pressure in bara"));
    fields.put("vfp", objectProp("Lift table of the well, with the fields of the action vfp", table));
    return fields;
  }

  /**
   * Adds the inputs that only the production forecast reads.
   *
   * @param properties properties of the reservoir input
   */
  private static void addForecastProperties(Map<String, Object> properties) {
    properties.put("oilPI_Sm3d_bar", numberProp("productionForecast: oil productivity index per well in Sm3/day/bar"));
    properties.put("host_bara", numberProp("productionForecast: arrival pressure at the host in bara"));
    properties.put("maxLiquid_Sm3d", numberProp("productionForecast: liquid capacity of the host in Sm3/day"));
    Map<String, Object> year = new LinkedHashMap<String, Object>();
    year.put("year", intProp("Calendar year, in increasing order"));
    year.put("reservoir_bara", numberProp("Reservoir pressure in bara"));
    year.put("oil_Sm3d", numberProp("Oil rate of the field in Sm3/day"));
    year.put("waterCut", numberProp("Water fraction of the liquid, below 1"));
    year.put("GOR", numberProp("Gas-oil ratio in Sm3/Sm3"));
    year.put("liftHead_bar", numberProp("Extra pressure from artificial lift in bar, default 0"));
    year.put("hydrate_C", numberProp("Hydrate temperature in Celsius, for the margin at arrival"));
    year.put("wax_C", numberProp("Wax appearance temperature in Celsius, for the margin at arrival"));
    for (String result : VfpTableRunner.FORECAST_RESULTS) {
      year.put(result, Map.of("description", "Result in an earlier reply. It is not read"));
    }
    properties.put("years", objectArraySchema(
        "Annual year, reservoir_bara, oil_Sm3d, waterCut, GOR, optional liftHead_bar, hydrate_C and wax_C", year));
  }

  /**
   * Adds the inputs of the subsea screening, with units and the ranges that the runner checks.
   *
   * @param properties properties of the reservoir input
   */
  private static void addSubseaProperties(Map<String, Object> properties) {
    properties.put("architecture", enumProp("Subsea layout",
        Arrays.stream(SubseaProductionSystem.SubseaArchitecture.values()).map(Enum::name).toList()));
    properties.putIfAbsent("wellCount", intProp("Number of wells. For subsea 1 to 32"));
    properties.put("waterDepth_m",
        numberProp("Subsea: water depth in m, zero or positive. The riser gets the head of the produced fluid, not of "
            + "seawater. Zero gives no riser. Lines end on the seabed; see risers in the reply for the host"));
    properties.put("gasEquivalentSm3dPerWell", numberProp("Subsea: rate of each well in Sm3/day as gas, above zero"));
    properties.put("wellhead_bara", numberProp("Subsea: wellhead pressure in bara, above 5"));
    properties.put("wellhead_C", numberProp("Subsea: wellhead temperature in Celsius"));
    properties.put("tieback_km", numberProp("Subsea: distance to the host in km, above zero"));
    properties.put("seabed_C", numberProp("Subsea: seabed temperature in Celsius"));
    properties.put("u_W_m2K",
        numberProp("Subsea: overall heat transfer coefficient in W/(m2 K) on the inside area, zero or positive"));
    properties.put("diameter_in",
        numberProp("Subsea: inside diameter of all lines in inches, above zero. The reply warns when the velocity in a "
            + "line is below 0.1 m/s or above the API RP 14E erosional velocity"));
  }

  // ========== Field Economics Schemas ==========

  /**
   * Returns the JSON Schema for field economics input.
   *
   * @return JSON Schema string
   */
  public static String fieldEconomicsInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "FieldEconomicsInput");
    schema.put("description",
        "Field economics input. In cashflow mode, unconsumed field paths appear in data.unusedInputs and warnings.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("mode", enumProp("Calculation mode", Arrays.asList("cashflow", "productionProfile")));
    properties.put("country", enumProp("Fiscal regime", TaxModelRegistry.getAvailableCountries()));
    properties.put("discountRate", Map.of("type", "number", "minimum", 0, "maximum", 1, "description",
        "Nonnegative annual discount fraction (0.08 = 8%; not 8). End-of-year discounting starts at period 1."));
    properties.put("oilPrice_usdPerBbl",
        Map.of("type", "number", "minimum", 0, "description", "Nonnegative oil price USD/bbl, default 75"));
    properties.put("gasPrice_usdPerSm3",
        Map.of("type", "number", "minimum", 0, "description", "Nonnegative gas price USD/Sm3, default 0.25"));
    properties.put("nglPrice_usdPerBbl",
        Map.of("type", "number", "minimum", 0, "description", "Nonnegative NGL price USD/bbl, default 40"));
    properties.put("oilTariff_usdPerBbl", numberProp("Oil transport tariff USD/bbl, default 2.0"));
    properties.put("gasTariff_usdPerSm3", numberProp("Gas transport tariff USD/Sm3, default 0.02"));
    Map<String, Object> capex = objectProp("Investment in MUSD. Set schedule or set totalMusd and year.");
    capex.put("properties",
        Map.of("schedule",
            Map.of("type", "object", "description", "Map of investment year to nonnegative amount in MUSD",
                "additionalProperties", Map.of("type", "number", "minimum", 0)),
            "totalMusd", Map.of("type", "number", "minimum", 0, "description", "Nonnegative investment amount in MUSD"),
            "year", Map.of("type", "integer", "description", "Investment year")));
    capex.put("anyOf",
        List.of(Map.of("required", List.of("schedule")), Map.of("required", List.of("totalMusd", "year"))));
    properties.put("capex", capex);
    Map<String, Object> opex = objectProp("Cashflow operating costs");
    opex.put("properties",
        Map.of("percentOfCapex", numberProp("Fraction of CAPEX per year, default 0.04"), "fixedPerYearMusd",
            numberProp("Fixed OPEX in MUSD per year"), "variablePerBoe", numberProp("Variable OPEX in USD/boe"),
            "startYear", Map.of("type", "integer", "description", "OPEX start year, default first project year")));
    properties.put("opex", opex);
    Map<String, Object> production = objectProp("Cashflow production profiles keyed by calendar year");
    production.put("properties", Map.of("oil",
        Map.of("type", "object", "description", "Oil in bbl/year", "additionalProperties", Map.of("type", "number")),
        "gas",
        Map.of("type", "object", "description", "Gas in Sm3/year", "additionalProperties", Map.of("type", "number")),
        "ngl", Map.of("type", "object", "description", "NGL in bbl/year, with an oil or gas profile",
            "additionalProperties", Map.of("type", "number"))));
    properties.put("production", production);
    properties.put("calculateBreakeven", boolProp("Calculate cashflow breakeven oil and gas prices, default false"));
    properties.put("declineType",
        stringProp("productionProfile decline type: EXPONENTIAL (default), HYPERBOLIC or HARMONIC"));
    properties.put("initialRate_bblPerDay", numberProp("productionProfile initial oil rate, default 10000 bbl/day"));
    properties.put("annualDeclineRate", numberProp("productionProfile annual decline fraction, default 0.10"));
    properties.put("startYear", Map.of("type", "integer", "description", "productionProfile start year, default 2025"));
    properties.put("totalYears", Map.of("type", "integer", "description", "productionProfile duration, default 20"));
    properties.put("economicLimit_bblPerDay", numberProp("productionProfile economic limit, default 100 bbl/day"));
    properties.put("plateauYears",
        Map.of("type", "integer", "description", "Optional productionProfile plateau years"));
    properties.put("bFactor", numberProp("productionProfile hyperbolic decline exponent, default 0.5"));

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("mode"));

    return GSON.toJson(schema);
  }

  /**
   * Describes the process-level control and protection declarations consumed by runDynamic.
   *
   * @return control philosophy schema
   */
  private static Map<String, Object> controlPhilosophySchema() {
    Map<String, Object> philosophy = objectProp(
        "Explicit transient controllers, alarms, trips and pressure protection. Replaces inferred separator loops.");
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("description", stringProp("Operating intent and cause-and-effect narrative"));
    fields.put("recordEquipment", stringArraySchema("Equipment names to sample, or [*] for every process unit"));
    Map<String, Object> loops = typedArraySchema("Native feedback controllers");
    Map<String, Object> loop = objectProp(
        "Engineering-unit PID driving valve opening, compressor speed, or a dynamic cooler utility valve");
    Map<String, Object> pid = new LinkedHashMap<>();
    pid.put("tag", stringProp("Unique controller tag"));
    pid.put("measurement", enumProp("Controlled quantity and unit", CONTROL_MEASUREMENTS));
    pid.put("source", stringProp(MEASUREMENT_SOURCE));
    pid.put("actuator", stringProp("Name of manipulated equipment"));
    pid.put("setpoint", numberProp("Setpoint in measurement units"));
    pid.put("kp", numberProp("Proportional gain"));
    pid.put("ti_seconds", numberProp("Integral time in seconds; zero disables integral action"));
    pid.put("td_seconds", numberProp("Derivative time in seconds; default zero"));
    pid.put("reverseActing", boolProp("True decreases output when the measured value increases"));
    pid.put("minOutput", numberProp("Optional lower bound, paired with maxOutput"));
    pid.put("maxOutput", numberProp("Optional upper bound, paired with minOutput"));
    pid.put("mode", enumProp("Controller operating mode", Arrays.asList("AUTO", "MANUAL")));
    pid.put("manualOutput", numberProp("Output in actuator units for MANUAL mode"));
    Map<String, Object> cooler = new LinkedHashMap<>();
    cooler.put("massFlow_kg_h", numberProp("Design process flow in kg/h"));
    cooler.put("inlet_K", numberProp("Design process inlet temperature in K"));
    cooler.put("outlet_K", numberProp("Design process outlet temperature in K"));
    cooler.put("coolant_K", numberProp("Design coolant temperature in K"));
    cooler.put("actuatorTime_seconds", numberProp("Time constant of the actuator, paired with thermalTime_seconds"));
    cooler.put("thermalTime_seconds", numberProp("Thermal time constant, paired with actuatorTime_seconds"));
    pid.put("coolerDesign", objectProp("Design point, required for a cooler actuator", cooler));
    loop.put("properties", pid);
    loop.put("required",
        Arrays.asList("tag", "measurement", "source", "actuator", "setpoint", "kp", "ti_seconds", "reverseActing"));
    loops.put("items", loop);
    fields.put("loops", loops);
    fields.put("alarms", alarmSchema());
    fields.put("trips", tripSchema());
    Map<String, Object> sensor = new LinkedHashMap<>();
    sensor.put("tag", stringProp("Unique transmitter tag"));
    sensor.put("stream", stringProp("Stream where the pressure is measured"));
    sensor.put("highHigh_bara", numberProp("Trip pressure in bara"));
    Map<String, Object> protection = new LinkedHashMap<>();
    protection.put("valve", stringProp("Name of a PSDValve or HIPPSValve"));
    protection.put("sensors", recordArraySchema("One sensor for a PSDValve, or several for a HIPPSValve", sensor));
    protection.put("voting", stringProp("Voting for a HIPPSValve, for example TWO_OUT_OF_THREE"));
    fields.put("pressureProtection", recordArraySchema(
        "PSDValve or HIPPSValve in valve, sensors [{tag,stream,highHigh_bara}], and voting for HIPPS (e.g. TWO_OUT_OF_THREE).",
        protection));
    philosophy.put("properties", fields);
    return philosophy;
  }

  /**
   * Describes the anti-surge systems of a process, with every field that the process and the dynamic tool read.
   *
   * @param description what the tool does with the block
   * @return list schema
   */
  private static Map<String, Object> antiSurgeSchema(String description) {
    Map<String, Object> basis = new LinkedHashMap<>();
    basis.put("inletFlow", numberProp("Design inlet flow in m3/hr"));
    basis.put("surgeFlow", numberProp("Surge flow at the design point in m3/hr"));
    basis.put("suctionDensity", numberProp("Suction density in kg/m3"));
    Map<String, Object> recycle = new LinkedHashMap<>();
    recycle.put("controlMargin", numberProp("Surge margin to keep, as a fraction; 0.1 without recycleDesign"));
    recycle.put("valvePressureDrop", numberProp("Design pressure drop of the recycle valve in bar"));
    recycle.put("pipingVolume", numberProp("Volume of the recycle piping in m3"));
    recycle.put("requiredResponseTime", numberProp("Required response time in seconds"));
    Map<String, Object> strokes = new LinkedHashMap<>();
    strokes.put("hot", numberProp("Stroke time of the hot recycle valve in seconds"));
    strokes.put("cold", numberProp("Stroke time of the cold recycle valve in seconds"));
    Map<String, Object> speed = new LinkedHashMap<>();
    speed.put("enabled", boolProp("Default true when speedControl is given"));
    speed.put("dischargePressureSetPoint", numberProp("Discharge pressure to keep in bara"));
    speed.put("minimumSpeed", numberProp("Lowest speed in rpm, default half of the current speed"));
    speed.put("maximumSpeed", numberProp("Highest speed in rpm, default 1.5 times the current speed"));
    speed.put("speedGain", numberProp("Change of speed in rpm per bar and second, default 50"));
    speed.put("recycleRunbackRate", numberProp("Decrease of speed during recycle in rpm per second, default 100"));

    Map<String, Object> stage = new LinkedHashMap<>();
    stage.put("name", stringProp("Stage name, default the compressor name"));
    stage.put("compressor", stringProp("Name of the compressor"));
    stage.put("suctionMixer", stringProp("Name of the mixer where the recycle returns"));
    stage.put("aftercooler", stringProp("Name of the cooler after the compressor"));
    stage.put("hotRecycleValve", stringProp("Valve of the hot recycle, together with hotRecycle"));
    stage.put("hotRecycle", stringProp("Recycle unit of the hot recycle"));
    stage.put("coldRecycleValve", stringProp("Valve of the cold recycle, together with coldRecycle"));
    stage.put("coldRecycle", stringProp("Recycle unit of the cold recycle"));
    stage.put("generateScreeningMap", boolProp("Make a screening map when the compressor has no surge curve"));
    stage.put("screeningMapSafetyFactor", numberProp("Safety factor of the screening map, default 1.2"));
    stage.put("designBasis", objectProp("Design point. All three fields are required", basis));
    stage.put("recycleDesign", objectProp("Recycle loop. All four fields are required", recycle));
    stage.put("valveStrokeTimes", objectProp("Both fields are required", strokes));
    stage.put("speedControl", objectProp("Speed control of the discharge pressure", speed));

    Map<String, Object> system = new LinkedHashMap<>();
    system.put("name", stringProp("System name"));
    system.put("area", stringProp("Area of the compressors. Required with areas"));
    system.put("stages", recordArraySchema("One entry for each compressor", stage));
    return recordArraySchema(description, system);
  }

  /**
   * Describes the sizing of equipment without given dimensions.
   *
   * @return object schema
   */
  private static Map<String, Object> autoSizingSchema() {
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("enabled", boolProp("Size the equipment at the calculated conditions; default false"));
    fields.put("safetyFactor", numberProp("Factor on the calculated capacity, default 1.2"));
    fields.put("preserveExplicit", boolProp("Keep the dimensions that the definition gives; default true"));
    fields.put("overwriteExplicit", boolProp("Also size equipment with given dimensions; default false"));
    return objectProp("Screening sizes for equipment. With areas, one block beside areas counts for all", fields);
  }

  /**
   * Describes the alarms of a control philosophy.
   *
   * @return alarm list schema
   */
  private static Map<String, Object> alarmSchema() {
    Map<String, Object> fields = measurementFields("Unique alarm tag");
    fields.put("lowLow", numberProp("Low-low limit in measurement units"));
    fields.put("low", numberProp("Low limit in measurement units"));
    fields.put("high", numberProp("High limit in measurement units"));
    fields.put("highHigh", numberProp("High-high limit in measurement units"));
    fields.put("deadband", numberProp("Distance back from a limit before the alarm clears; default zero"));
    fields.put("delay_seconds", numberProp("Time past a limit before the alarm is raised; default zero"));
    return entrySchema("Alarms. They report in data.alarms and move no valve. Give at least one limit.", fields,
        Arrays.asList("tag", "measurement", "source"));
  }

  /**
   * Describes the latched trips of a control philosophy.
   *
   * @return trip list schema
   */
  private static Map<String, Object> tripSchema() {
    Map<String, Object> fields = measurementFields("Unique trip tag");
    fields.put("low", numberProp("Trip at or below this value; give either low or high"));
    fields.put("high", numberProp("Trip at or above this value; give either low or high"));
    fields.put("delay_seconds", numberProp("Time past the limit before the trip; default zero"));
    fields.put("close", stringArraySchema("ESD, control or throttling valves to close and hold closed"));
    return entrySchema("Latched trips, each with its own transmitter. Results are in data.trips.", fields,
        Arrays.asList("tag", "measurement", "source", "close"));
  }

  /**
   * Describes the fields that alarms and trips have in common.
   *
   * @param tag description of the tag
   * @return new field map
   */
  private static Map<String, Object> measurementFields(String tag) {
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("tag", stringProp(tag));
    fields.put("measurement", enumProp("Measured quantity and unit", CONTROL_MEASUREMENTS));
    fields.put("source", stringProp(MEASUREMENT_SOURCE));
    fields.put("description", stringProp("Optional note"));
    return fields;
  }

  /**
   * Builds the schema of a list with objects.
   *
   * @param description purpose of the list
   * @param fields fields of an entry
   * @param required required fields
   * @return list schema
   */
  private static Map<String, Object> entrySchema(String description, Map<String, Object> fields,
      List<String> required) {
    Map<String, Object> entry = objectProp("One entry");
    entry.put("properties", fields);
    entry.put("required", required);
    Map<String, Object> list = typedArraySchema(description);
    list.put("items", entry);
    return list;
  }

  // ========== Dynamic Simulation Schemas ==========

  /**
   * Returns the JSON Schema for dynamic simulation input.
   *
   * @return JSON Schema string
   */
  public static String dynamicInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "DynamicInput");
    schema.put("description", "Input for dynamic simulation (run_dynamic tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();

    Map<String, Object> processJson = new LinkedHashMap<String, Object>();
    processJson.put("type", Arrays.asList("object", "string"));
    processJson.put("description", "Standard process JSON (same as run_process) used as steady-state starting point, "
        + "or the modelId of a registered model. "
        + "For a coupled severe-slugging TwoFluidPipe, use the ordered feed, riser, choke, separator and two outlet "
        + "valves, with explicit mesh and severeSlugging properties. See the coupled-riser dynamic guide.");
    properties.put("processJson", processJson);

    properties.put("dynamicPreparation", objectProp(
        "Optional autoSize, proposeControls, designFlowFactor, valveOpeningPercent, residenceTime_seconds, levelFraction and vesselBasis (AUTO or SIZED). Returns prepared processJson.",
        dynamicPreparationFields()));
    properties.put("events", recordArraySchema("Valve commands", valveEventFields()));
    Map<String, Object> boundarySchedule = objectProp(
        "Feed stream name in stream, increasing time_seconds starting at zero, and matching pressure_bara and/or massFlow_kg_h arrays. A list with one object {stream, time_seconds, massFlow_kg_h} for each point is also read. A flow is only used when no valve follows the feed; a valve decides the flow from the pressures. The reply gives actualMassFlow_kg_h. Linear interpolation sampled at integration boundaries.");
    boundarySchedule.put("type", Arrays.asList("object", "array"));
    // The schedule is one object with lists, or a list with one object for each point. Both forms have these names.
    Map<String, Object> lists = new LinkedHashMap<>();
    lists.put("stream", stringProp("Name of the feed stream"));
    lists.put("time_seconds", numberArraySchema("Increasing times in seconds, from zero"));
    lists.put("pressure_bara", numberArraySchema("Pressure at each time"));
    lists.put("massFlow_kg_h", numberArraySchema("Mass flow at each time"));
    boundarySchedule.put("properties", lists);
    Map<String, Object> point = new LinkedHashMap<>();
    point.put("stream", stringProp("Name of the feed stream, needed in the first point"));
    point.put("time_seconds", numberProp("Time in seconds"));
    point.put("pressure_bara", numberProp("Pressure at this time"));
    point.put("massFlow_kg_h", numberProp("Mass flow at this time"));
    boundarySchedule.put("items", objectProp("One point of the schedule", point));
    properties.put("boundarySchedule", boundarySchedule);
    Map<String, Object> level = new LinkedHashMap<>();
    level.put("separator", stringProp("Name of a ThreePhaseSeparator"));
    level.put("oilLevel_m", numberProp("Height of the oil surface from the vessel bottom in metres"));
    level.put("interfaceLevel_m", numberProp("Height of the oil/water interface from the vessel bottom in metres"));
    properties.put("initialLevels",
        entrySchema(
            "Oil and interface level of three-phase separators at time zero. Without an entry, oil and water "
                + "share the liquid volume in the ratio of their flows.",
            level, Arrays.asList("separator", "oilLevel_m", "interfaceLevel_m")));
    properties.put("antiSurgeSystems", antiSurgeSchema(
        "Same block as in runProcess. Each stage opens and closes its recycle valve to keep the surge margin at recycleDesign.controlMargin (default 0.1), with valveStrokeTimes as valve speed. data.antiSurgeSystems.loops gives margin, opening and recycle flow against time. Use a timeStep_seconds of about 0.25. A controlPhilosophy loop with measurement surgeMargin replaces it, for other tuning. Not for several areas."));
    properties.put("duration_seconds", numberProp("Total dynamic simulation duration (seconds)"));
    properties.put("timeStep_seconds", numberProp("Time step (seconds)"));

    Map<String, Object> tuning = new LinkedHashMap<String, Object>();
    tuning.put("type", "object");
    tuning.put("description",
        "Optional inferred-loop tuning: pressure, level, flow or temperature objects containing kp and ti.");
    Map<String, Object> controllerTypes = new LinkedHashMap<>();
    for (String type : Arrays.asList("pressure", "level", "flow", "temperature")) {
      Map<String, Object> gains = new LinkedHashMap<>();
      gains.put("kp", numberProp("Proportional gain"));
      gains.put("ti", numberProp("Integral time in seconds"));
      controllerTypes.put(type, objectProp("Gains of the " + type + " controllers", gains));
    }
    tuning.put("properties", controllerTypes);
    properties.put("tuning", tuning);

    schema.put("properties", properties);
    schema.put("required", Arrays.asList("processJson", "duration_seconds", "timeStep_seconds"));

    return GSON.toJson(schema);
  }

  /**
   * Describes the sizing that a dynamic run can do before it starts.
   *
   * @return fields of {@code dynamicPreparation}
   */
  private static Map<String, Object> dynamicPreparationFields() {
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("autoSize", boolProp("Size vessels, valves and compressor speed that have no size; default false"));
    fields.put("proposeControls", boolProp("Propose pressure and level loops for the separators; default false"));
    fields.put("designFlowFactor", numberProp("Margin on the design flow, at least 1; default 1.1"));
    fields.put("valveOpeningPercent", numberProp("Opening of a sized valve at the design flow; default 60"));
    fields.put("residenceTime_seconds", numberProp("Liquid residence time, with vesselBasis AUTO"));
    fields.put("levelFraction", numberProp("Design liquid level as a part of the diameter, below 1"));
    fields.put("vesselBasis", enumProp("Source of the vessel size, default AUTO", Arrays.asList("AUTO", "SIZED")));
    return fields;
  }

  /**
   * Describes a valve command of a dynamic run.
   *
   * @return fields of an entry in {@code events}
   */
  private static Map<String, Object> valveEventFields() {
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("time_seconds", numberProp("Start of the movement in seconds"));
    fields.put("unit", stringProp("Name of an ESD, control or throttling valve"));
    fields.put("action", enumProp("Close the valve. Give either action or property", Arrays.asList("close")));
    fields.put("property", enumProp("Set an opening, together with value", Arrays.asList("percentValveOpening")));
    fields.put("value", numberProp("New opening in percent"));
    fields.put("rampSeconds", numberProp("Duration of the movement in seconds; default zero, which is a step"));
    return fields;
  }

  /**
   * Returns the JSON Schema for dynamic simulation output.
   *
   * @return JSON Schema string
   */
  public static String dynamicOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "DynamicOutput");
    schema.put("description", "Output of dynamic simulation (run_dynamic tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    addStandardOutputProperties(properties);
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));

    Map<String, Object> data = new LinkedHashMap<String, Object>();
    data.put("type", "object");
    data.put("description",
        "Time grid, transmitters, controllers with set point, measured value and valve opening, controllerOutput, equipmentHistory, applied boundarySchedule, and highPressureTrip response for configured studies");
    properties.put("data", data);

    Map<String, Object> errors = new LinkedHashMap<String, Object>();
    errors.put("type", "array");
    errors.put("items", objectProp("Dynamic simulation error detail"));
    properties.put("errors", errors);

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));

    return GSON.toJson(schema);
  }

  // ========== Bioprocess Schemas ==========

  /**
   * Returns the JSON Schema for bioprocess simulation input.
   *
   * @return JSON Schema string
   */
  public static String bioprocessInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "BioprocessInput");
    schema.put("description", "Input for bioprocess simulation (run_bioprocess tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("reactorType", enumProp("Reactor type. fermenter and fermentation are the same",
        Arrays.asList("anaerobicDigester", "fermentation", "fermenter", "gasifier", "pyrolysis")));
    properties.put("feedRate_kgPerHr",
        numberProp("Feed rate in kg/hr. Required for anaerobicDigester; default 1000 for gasifier and pyrolysis"));
    properties.put("temperature_C", numberProp("Operating temperature (C)"));
    properties.put("volume_m3", numberProp("Reactor volume (m3) (anaerobicDigester, fermentation)"));
    addDigesterFields(properties);
    addFermentationFields(properties);
    properties.put("pressure_bara", numberProp("Reactor pressure in bara (gasifier, pyrolysis); default 1.01325"));
    properties.put("biomass", biomassSchema());
    properties.put("gasifierType",
        enumProp("Gasifier type (gasifier)", Arrays.asList("DOWNDRAFT", "UPDRAFT", "FLUIDIZED_BED")));
    properties.put("carbonConversionEfficiency",
        numberProp("Fraction of the carbon that becomes gas (gasifier); default 0.95"));
    properties.put("mode", enumProp("Pyrolysis mode (pyrolysis)", Arrays.asList("SLOW", "FAST", "FLASH")));
    properties.put("heatingRate_KPerS", numberProp("Heating rate in K/s (pyrolysis); default 100"));
    properties.put("vapourResidenceTime_s", numberProp("Vapour residence time in s (pyrolysis); default 2"));
    properties.put("agentType",
        enumProp("Gasification agent (gasifier); default AIR", Arrays.asList("AIR", "OXYGEN", "STEAM", "AIR_STEAM")));
    properties.put("equivalenceRatio",
        numberProp("Oxygen supplied divided by oxygen for complete combustion, 0 to 1 (gasifier); default 0.25"));
    properties.put("steamToBiomassRatio",
        numberProp("kg steam per kg dry biomass (gasifier with STEAM or AIR_STEAM); default 0"));

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("reactorType"));

    return GSON.toJson(schema);
  }

  /**
   * Adds the fields that only the anaerobic digester uses.
   *
   * @param properties property map of the bioprocess schema
   */
  private static void addDigesterFields(Map<String, Object> properties) {
    properties.put("substrateType", enumProp("Substrate, which sets the default yields (anaerobicDigester)",
        Arrays.asList("SEWAGE_SLUDGE", "FOOD_WASTE", "MANURE", "CROP_RESIDUE", "ENERGY_CROP", "CUSTOM")));
    properties.put("totalSolidsFraction",
        numberProp("Dry solids in the feed, mass fraction above 0 and below 1, for example 0.08 for 8 %. "
            + "Required for anaerobicDigester"));
    properties.put("digestionModel",
        enumProp(
            "Conversion model (anaerobicDigester). PRESCRIBED_YIELD (default) gives the same biogas at every "
                + "temperature_C and volume_m3. FIRST_ORDER_HYDROLYSIS uses both and needs volume_m3",
            Arrays.asList("PRESCRIBED_YIELD", "FIRST_ORDER_HYDROLYSIS")));
    properties.put("specificMethaneYield_Nm3PerKgVS",
        numberProp("Methane yield in Nm3/kg volatile solids (anaerobicDigester); default from substrateType"));
    properties.put("vsDestruction",
        numberProp("Destroyed fraction of the volatile solids 0-1 (anaerobicDigester); default from substrateType"));
    properties.put("methaneFraction",
        numberProp("Methane mole fraction in the biogas (anaerobicDigester); default 0.6"));
  }

  /**
   * Adds the fields that only the fermentation reactor uses.
   *
   * @param properties property map of the bioprocess schema
   */
  private static void addFermentationFields(Map<String, Object> properties) {
    properties.put("kineticModel", enumProp("Growth model (fermentation)",
        Arrays.asList("MONOD", "CONTOIS", "SUBSTRATE_INHIBITED", "PRODUCT_INHIBITED")));
    properties.put("operationMode",
        enumProp("Operation (fermentation)", Arrays.asList("CONTINUOUS", "BATCH", "FED_BATCH")));
    properties.put("maxSpecificGrowthRate",
        numberProp("Maximum specific growth rate in 1/hr (fermentation); default 0.3"));
    properties.put("monodConstant", numberProp("Monod constant in g/L (fermentation); default 1"));
    properties.put("yieldBiomass", numberProp("g biomass per g substrate (fermentation); default 0.1"));
    properties.put("yieldProduct", numberProp("g product per g substrate (fermentation); default 0.45"));
    properties.put("substrateConcentration_gPerL",
        numberProp("Substrate in the feed in g/L (fermentation); default 100"));
    properties.put("biomassConcentration_gPerL", numberProp("Biomass at the start in g/L (fermentation); default 1"));
    properties.put("residenceTime_hr", numberProp("Residence time in hr (fermentation)"));
  }

  /**
   * Describes the biomass composition of the gasifier and the pyrolysis reactor.
   *
   * @return schema of the biomass object
   */
  private static Map<String, Object> biomassSchema() {
    Map<String, Object> elements = new LinkedHashMap<String, Object>();
    elements.put("carbon", numberProp("Carbon in wt%"));
    elements.put("hydrogen", numberProp("Hydrogen in wt%; default 6"));
    elements.put("oxygen", numberProp("Oxygen in wt%; default 42"));
    elements.put("nitrogen", numberProp("Nitrogen in wt%; default 0.5"));
    elements.put("sulfur", numberProp("Sulfur in wt%; default 0.1"));
    elements.put("ash", numberProp("Ash in wt%; default 1"));
    elements.put("moisture", numberProp("Moisture as a mass fraction 0-1; default 0.15"));
    Map<String, Object> biomass = objectProp("Biomass composition. Required for gasifier and pyrolysis");
    biomass.put("properties", elements);
    biomass.put("required", Collections.singletonList("carbon"));
    return biomass;
  }

  // ========== Equipment Sizing Schemas ==========

  /**
   * Returns the JSON Schema for equipment sizing input.
   *
   * @return JSON Schema string
   */
  public static String equipmentSizingInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "EquipmentSizingInput");
    schema.put("description", "Input for equipment sizing (size_equipment tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("equipmentType", enumProp("Equipment type to size", Arrays.asList("separator", "compressor")));
    properties.put("model", enumProp("Thermodynamic model, default SRK",
        Arrays.asList("SRK", "PR", "CPA", "GERG2008", "PCSAFT", "UMRPRU")));
    properties.put("mixingRule", stringProp("Mixing rule; the default follows the model"));
    properties.put("temperature_C", numberProp("Operating temperature (C)"));
    properties.put("pressure_bara", numberProp("Operating pressure (bara)"));

    Map<String, Object> components = new LinkedHashMap<String, Object>();
    components.put("type", "object");
    components.put("description", "Component name to mole fraction map");
    Map<String, Object> addProps = new LinkedHashMap<String, Object>();
    addProps.put("type", "number");
    components.put("additionalProperties", addProps);
    properties.put("components", components);

    Map<String, Object> flowFields = new LinkedHashMap<String, Object>();
    flowFields.put("value", numberProp("Flow rate, above zero"));
    flowFields.put("unit", stringProp("Unit, default kg/hr"));
    properties.put("flowRate", objectProp(
        "Flow rate with value and unit, such as kg/hr, kg/sec, tonnes/hr, Sm3/hr, MSm3/day or mole/sec", flowFields));

    properties.put("orientation", enumProp("Separator orientation", Arrays.asList("horizontal", "vertical")));
    properties.put("liquidRetentionTime_min", numberProp("Liquid retention time (minutes)"));
    properties.put("outletPressure_bara",
        numberProp("Compressor outlet pressure (bara), required for a compressor and above the inlet pressure"));
    properties.put("polytropicEfficiency", numberProp("Compressor polytropic efficiency, above 0 and at most 1"));

    schema.put("properties", properties);
    schema.put("required", Arrays.asList("equipmentType", "components", "temperature_C", "pressure_bara", "flowRate"));

    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for equipment sizing output.
   *
   * @return JSON Schema string
   */
  public static String equipmentSizingOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "EquipmentSizingOutput");
    schema.put("description", "Output of equipment sizing");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));
    properties.put("equipmentType", stringProp("Equipment type sized"));

    Map<String, Object> sizing = new LinkedHashMap<String, Object>();
    sizing.put("type", "object");
    sizing.put("description", "Sizing results with dimensions and capacities");
    properties.put("sizing", sizing);

    Map<String, Object> designBasis = new LinkedHashMap<String, Object>();
    designBasis.put("type", "object");
    designBasis.put("description", "Design basis used for sizing");
    properties.put("designBasis", designBasis);

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));

    return GSON.toJson(schema);
  }

  // ========== Process Comparison Schemas ==========

  /**
   * Returns the JSON Schema for process comparison input.
   *
   * @return JSON Schema string
   */
  public static String comparisonInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "ProcessComparisonInput");
    schema.put("description", "Bounded deterministic process comparison. Each case is delegated "
        + "to canonical ProcessRunner; comparison output is not engineering validation.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    Map<String, Object> cases = new LinkedHashMap<String, Object>();
    cases.put("type", "array");
    cases.put("description", "Two to 32 process cases in deterministic request order.");
    cases.put("minItems", 2);
    cases.put("maxItems", 32);
    Map<String, Object> caseItem = new LinkedHashMap<String, Object>();
    caseItem.put("type", "object");
    Map<String, Object> caseProps = new LinkedHashMap<String, Object>();
    Map<String, Object> name = new LinkedHashMap<String, Object>();
    name.put("type", "string");
    name.put("description", "Optional unique case label; defaults to Case N");
    name.put("minLength", 1);
    name.put("maxLength", 256);
    caseProps.put("name", name);
    Map<String, Object> fluid = new LinkedHashMap<String, Object>();
    fluid.put("type", "object");
    fluid.put("description", "Fluid definition (same as run_process fluid block)");
    caseProps.put("fluid", fluid);
    Map<String, Object> process = new LinkedHashMap<String, Object>();
    process.put("type", "array");
    process.put("description", "Equipment array (same as run_process process block)");
    caseProps.put("process", process);
    caseItem.put("properties", caseProps);
    caseItem.put("required", java.util.Arrays.asList("fluid", "process"));
    cases.put("items", caseItem);
    properties.put("cases", cases);

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("cases"));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for session management input.
   *
   * @return JSON Schema string
   */
  public static String sessionInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "SessionInput");
    schema.put("description", "Input for simulation session management (manage_session tool)");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("action", enumProp("Session action",
        Arrays.asList("create", "addEquipment", "run", "modify", "getState", "list", "close")));
    properties.put("sessionId", stringProp("Session ID (required for all actions except create)"));

    Map<String, Object> fluid = new LinkedHashMap<String, Object>();
    fluid.put("type", "object");
    fluid.put("description", "Fluid definition (required for create action)");
    properties.put("fluid", fluid);

    Map<String, Object> equipment = new LinkedHashMap<String, Object>();
    equipment.put("type", "object");
    equipment.put("description", "Equipment definition (required for addEquipment action)");
    properties.put("equipment", equipment);

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("action"));

    return GSON.toJson(schema);
  }

  // ========== Visualization Schemas ==========

  /**
   * Returns the JSON Schema for visualization input.
   *
   * @return JSON Schema string
   */
  public static String visualizationInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "VisualizationInput");
    schema.put("description",
        "Input for generateVisualization, sent as vizJson. The type decides which fields are used");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("type", enumProp("Visualization type", Arrays.asList("phaseEnvelope", "flowsheet", "compressorMap",
        "propertyTable", "barChart", "pieChart", "lineChart", "flowsheetDiagram", "styledTable", "table")));
    properties.put("title", stringProp("Title"));
    properties.put("xLabel", stringProp("X-axis title (lineChart)"));
    properties.put("yLabel", stringProp("Y-axis title (barChart, lineChart)"));
    properties.put("model", enumProp("Thermodynamic model (phaseEnvelope)",
        Arrays.asList("SRK", "PR", "CPA", "GERG2008", "PCSAFT", "UMRPRU")));
    properties.put("components", objectProp("Component names and mole amounts (phaseEnvelope)"));
    properties.put("labels", stringArraySchema("One name for each value (barChart, pieChart)"));
    properties.put("categories", stringArraySchema("Other name for labels"));
    properties.put("values", numberArraySchema("One number for each label (barChart, pieChart)"));
    properties.put("xValues", chartCoordinateArray("X values of a single line (lineChart); null marks a gap"));
    properties.put("yValues", chartCoordinateArray("Y values of a single line (lineChart); null marks a gap"));
    properties.put("series", typedArraySchema("Several lines, each with name, x and y (lineChart); null marks a gap"));
    properties.put("footer", stringProp("Optional caller-supplied annotation below the line chart"));
    properties.put("equipment",
        typedArraySchema("Non-empty list of units with unique names and types in flow order (flowsheet)"));
    properties.put("connections", typedArraySchema(
        "Lines reference exact unit names in from/to and may include a label. Omit connections to join units in order (flowsheet)"));
    properties.put("headers", stringArraySchema("Column titles (propertyTable)"));
    properties.put("rows", untypedArraySchema("Rows, each a list with one value for each column (propertyTable)"));
    properties.put("caption", stringProp("Other name for title (propertyTable)"));
    properties.put("speeds", numberArraySchema("Speeds in rpm (compressorMap)"));
    properties.put("flows", untypedArraySchema("One list of inlet flows in Am3/hr for each speed (compressorMap)"));
    properties.put("heads", untypedArraySchema("One list of polytropic heads for each speed (compressorMap)"));
    properties.put("headUnit", stringProp("Unit of the heads, default kJ/kg (compressorMap)"));
    properties.put("compressorChart", objectProp("Object with speeds, flows and heads, instead of the three fields"));
    properties.put("inletFlow", numberProp("Inlet flow of the operating point in Am3/hr (compressorMap)"));
    properties.put("polytropicHead", numberProp("Head of the operating point, to show it with speed lines"));
    properties.put("pressureRatio", numberProp("Pressure ratio of the operating point, without speed lines"));
    properties.put("points", typedArraySchema("Extra points with label, x and y (line, envelope and map)"));
    properties.put("limits",
        typedArraySchema("Limit lines with label, axis (x or y) and value (line, envelope and map)"));

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("type"));
    schema.put("allOf",
        Arrays.asList(labelledValuesSchema("barChart"), labelledValuesSchema("pieChart"),
            selectorRequiredSchema("type", "phaseEnvelope", "components"),
            selectorRequiredSchema("type", "flowsheet", "equipment")));

    return GSON.toJson(schema);
  }

  /**
   * Allows finite numeric coordinates or null markers for gaps.
   *
   * @param description coordinate description
   * @return array schema
   */
  private static Map<String, Object> chartCoordinateArray(String description) {
    Map<String, Object> property = numberArraySchema(description);
    Map<String, Object> items = new LinkedHashMap<String, Object>();
    items.put("type", Arrays.asList("number", "null"));
    property.put("items", items);
    return property;
  }

  /**
   * Requires names and values for a chart.
   *
   * @param type chart type
   * @return conditional schema
   */
  private static Map<String, Object> labelledValuesSchema(String type) {
    Map<String, Object> fields = requiredSchema("values");
    fields.put("anyOf", Arrays.asList(requiredSchema("labels"), requiredSchema("categories")));
    Map<String, Object> rule = selectorRequiredSchema("type", type);
    rule.put("then", fields);
    return rule;
  }

  // ========== HAZOP Study Schemas ==========

  /**
   * Returns the JSON Schema for simulation-backed HAZOP study input.
   *
   * @return JSON Schema string
   */
  public static String hazopInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "HAZOPStudyInput");
    schema.put("description", "Input for run_hazop: process JSON plus optional STID/P&ID-extracted nodes, "
        + "failure modes, and barrier register");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("studyId", stringProp("Stable HAZOP study identifier"));
    properties.put("processDefinition", objectProp("Standard run_process JSON definition"));
    properties.put("processJson", stringProp("Alternative string form of the process JSON"));
    properties.put("nodes",
        typedArraySchema("HAZOP nodes with nodeId, designIntent, equipment, safeguards, and evidenceRefs"));
    properties.put("failureModes",
        stringArraySchema("AutomaticScenarioGenerator failure modes such as COOLING_LOSS or VALVE_STUCK_CLOSED"));
    properties.put("enableAllFailureModes", boolProp("Enable every supported failure mode"));
    properties.put("runSimulations", boolProp("Run generated scenarios against copied processes"));
    properties.put("barrierRegister", objectProp("Optional register block accepted by run_barrier_register"));
    schema.put("properties", properties);
    schema.put("anyOf", Arrays.asList(requiredSchema("processDefinition"), requiredSchema("processJson"),
        requiredSchema("fluid", "process")));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for simulation-backed HAZOP study output.
   *
   * @return JSON Schema string
   */
  public static String hazopOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "HAZOPStudyOutput");
    schema.put("description", "Output from run_hazop with worksheet rows, scenario results, and report markdown");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));
    properties.put("studyId", stringProp("HAZOP study identifier"));
    properties.put("summary", objectProp("Node, row, failure-mode, and simulation counts"));
    properties.put("process", objectProp("Baseline process simulation summary"));
    properties.put("nodes", typedArraySchema("Node-level text reports"));
    properties.put("hazopRows", typedArraySchema("Generated IEC 61882 worksheet rows"));
    properties.put("scenarioResults", typedArraySchema("Per-scenario simulation result values"));
    properties.put("qualityGates", objectProp("Human-review and evidence quality gates"));
    properties.put("barrierRegisterHandoff", objectProp("Optional barrier-register analysis"));
    properties.put("reportMarkdown", stringProp("Markdown report suitable for task reports"));
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));
    return GSON.toJson(schema);
  }

  // ========== Safety Barrier Register Schemas ==========

  /**
   * Returns the JSON Schema for barrier-register input.
   *
   * @return JSON Schema string
   */
  public static String barrierRegisterInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "BarrierRegisterInput");
    schema.put("description", "Evidence-linked safety barrier register input for run_barrier_register");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("action",
        enumProp("Operation to perform", Arrays.asList("validate", "summary", "audit", "lopaInput", "bowTieInput")));

    Map<String, Object> register = new LinkedHashMap<String, Object>();
    register.put("type", "object");
    register.put("description", "Barrier register with evidence, performanceStandards, barriers, and SCEs");
    Map<String, Object> registerProps = new LinkedHashMap<String, Object>();
    registerProps.put("registerId", stringProp("Stable barrier register identifier"));
    registerProps.put("name", stringProp("Register display name"));

    Map<String, Object> evidence = new LinkedHashMap<String, Object>();
    evidence.put("type", "array");
    evidence.put("description", "Document evidence extracted from technical documents");
    Map<String, Object> evidenceItem = new LinkedHashMap<String, Object>();
    evidenceItem.put("type", "object");
    Map<String, Object> evidenceProps = new LinkedHashMap<String, Object>();
    evidenceProps.put("evidenceId", stringProp("Evidence identifier"));
    evidenceProps.put("documentId", stringProp("Document number or tag"));
    evidenceProps.put("sourceReference", stringProp("Page, table, drawing coordinate, or tag"));
    evidenceProps.put("excerpt", stringProp("Quoted source text supporting the claim"));
    evidenceProps.put("confidence", numberProp("Extraction confidence from 0 to 1"));
    evidenceItem.put("properties", evidenceProps);
    evidence.put("items", evidenceItem);
    registerProps.put("evidence", evidence);

    registerProps.put("performanceStandards",
        typedArraySchema("Performance standards for PSFs, SIFs, or SCE functions"));
    registerProps.put("barriers",
        typedArraySchema("Barrier records: optional pfd must be in (0,1]; required type PREVENTION, MITIGATION, BOTH; "
            + "explicit status AVAILABLE, IMPAIRED, BYPASSED, OUT_OF_SERVICE, UNKNOWN. Invalid values and a missing type fail admission."));
    registerProps.put("safetyCriticalElements",
        typedArraySchema("SCE records with barrierRefs or embedded barriers governed by the same admission rules"));
    register.put("properties", registerProps);
    register.put("required", Arrays.asList("registerId", "barriers"));
    properties.put("register", register);

    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("register"));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for barrier-register output.
   *
   * @return JSON Schema string
   */
  public static String barrierRegisterOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "BarrierRegisterOutput");
    schema.put("description", "Output from run_barrier_register with validation and safety-analysis handoffs");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));
    properties.put("summary", objectProp("Counts of SCEs, barriers, evidence, and impairments"));
    properties.put("validation", objectProp("Validation findings and remediation hints"));
    properties.put("impairedBarriers", typedArraySchema("Impaired, bypassed, or unavailable barriers"));
    properties.put("equipmentBarrierMap", objectProp("Equipment tag to barrier mapping"));
    properties.put("lopaHandoff", objectProp("LOPA-compatible protection layer handoff"));
    properties.put("silHandoff", objectProp("SIL verification handoff candidates"));
    properties.put("bowTieHandoff", objectProp("Bow-tie barrier handoff"));
    properties.put("qraHandoff", objectProp("QRA screening multipliers by hazard"));
    properties.put("registerExport", objectProp("Full normalized BarrierRegister export"));
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for safety-system performance input.
   *
   * @return JSON Schema string
   */
  public static String safetySystemPerformanceInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "SafetySystemPerformanceInput");
    schema.put("description",
        "Input for run_safety_system_performance: barrier register plus STID-derived demands, detectors, and optional SIF data");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("register", objectProp("Barrier register accepted by run_barrier_register"));
    properties.put("barrierRegister", objectProp("Alias for register for agent handoff compatibility"));
    properties.put("demands", typedArraySchema(
        "Demand/capacity cases with demandId, barrierId, category, demandValue, capacityValue, units, response time, availability, and evidenceRefs"));
    properties.put("demandCases", typedArraySchema("Alias for demands"));
    properties.put("measurementDevices",
        typedArraySchema("FireDetector or GasDetector definitions with name/tag/type/location/responseTimeSeconds"));
    properties.put("logicSifs",
        typedArraySchema("Cause-and-effect voting SIFs with name, votingLogic, and detector states"));
    properties.put("quantitativeSifs", typedArraySchema(
        "SIL/PFD SIFs with claimedSIL, pfdAvg or components, architecture, proof-test interval, and protectedEquipment"));
    properties.put("safetyInstrumentedFunctions", typedArraySchema("Mixed logic or quantitative SIF definitions"));
    schema.put("properties", properties);
    schema.put("anyOf", Arrays.asList(requiredSchema("register"), requiredSchema("barrierRegister"),
        requiredSchema("registerId", "barriers")));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for safety-system performance output.
   *
   * @return JSON Schema string
   */
  public static String safetySystemPerformanceOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "SafetySystemPerformanceOutput");
    schema.put("description",
        "Output from run_safety_system_performance with report, standards templates, and STID extraction templates");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));
    properties.put("summary", objectProp("Overall verdict and parsed input counts"));
    properties.put("performanceReport", objectProp("SafetySystemPerformanceReport with assessments and findings"));
    properties.put("standardsTemplates", objectProp("NORSOK S-001, ISO 13702, and TR1055-style screening templates"));
    properties.put("stidExtractionTemplates",
        objectProp("Extraction templates for C&E, SRS, firewater datasheets, detector layouts, and PFP schedules"));
    properties.put("registerExport", objectProp("Normalized BarrierRegister export"));
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for materials review input.
   *
   * @return JSON Schema string
   */
  public static String materialsReviewInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "MaterialsReviewInput");
    schema.put("description",
        "Input for run_materials_review. Accepts processJson plus normalized STID/materials-register items.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("projectName", stringProp("Project, asset, or review name"));
    properties.put("designLifeYears", numberProp("Default design life in years"));
    properties.put("processJson", objectProp("Optional runProcess-style process definition"));
    properties.put("materialsRegister", typedArraySchema(
        "Review items with tag, equipmentType, existingMaterial, sourceReferences, and service envelope. "
            + "Service values: temperature_C, pressure_bara or pressure_barg, co2_mole_fraction, h2s_mole_fraction, "
            + "free_water, pH (estimated from CO2 with a warning when left out), inhibitor_efficiency (0 to 1)"));
    properties.put("items", typedArraySchema("Alias for materialsRegister"));
    properties.put("stidData", objectProp(
        "Normalized STID/technical database extract with lineList, equipment, materialsRegister, inspectionData, or materialCertificates arrays"));
    properties.put("includeMechanisms", typedArraySchema(
        "Optional mechanism names to document intended scope; engine auto-detects mechanisms from data"));
    schema.put("properties", properties);
    schema.put("anyOf", Arrays.asList(requiredSchema("processJson"), requiredSchema("materialsRegister"),
        requiredSchema("items"), requiredSchema("stidData")));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for materials review output.
   *
   * @return JSON Schema string
   */
  public static String materialsReviewOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "MaterialsReviewOutput");
    schema.put("description",
        "Output from run_materials_review with item verdicts, mechanisms, material recommendations, and integrity life screening.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));
    properties.put("reviewType", stringProp("materials_integrity_review"));
    properties.put("warnings", typedArraySchema("Assumed input and rates outside the range of the model, by item tag"));
    properties.put("overallVerdict", enumProp("Overall verdict", Arrays.asList("PASS", "PASS_WITH_WARNINGS", "FAIL")));
    properties.put("itemCount", intProp("Number of reviewed items"));
    properties.put("failedItems", intProp("Number of failed items"));
    properties.put("warningItems", intProp("Number of items with warnings"));
    properties.put("items", typedArraySchema(
        "Item results with damageMechanisms, recommendation, integrityLife, confidence, and standardsApplied"));
    properties.put("standardsApplied", typedArraySchema("Standards and recommended practices used"));
    properties.put("limitations", typedArraySchema("Limitations and assumptions"));
    properties.put("provenance", objectProp("MCP result provenance"));
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for open-drain review input.
   *
   * @return JSON Schema string
   */
  public static String openDrainReviewInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "OpenDrainReviewInput");
    schema.put("description",
        "Input for run_open_drain_review. Accepts normalized STID/P&ID evidence and optional tagreader summaries for NORSOK S-001 Clause 9 review.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("projectName", stringProp("Project, asset, or review name"));
    properties.put("defaultLiquidLeakRateKgPerS",
        numberProp("Default worst credible process fire leak rate in kg/s, commonly 5 kg/s"));
    properties.put("items",
        typedArraySchema("Review items with areaId, areaType, drainSystemType, sourceReferences, and evidence values"));
    properties.put("openDrainAreas", typedArraySchema("Alias for open-drain area review items"));
    properties.put("drainAreas", typedArraySchema("Alias for drain area review items"));
    properties.put("stidData", objectProp(
        "Normalized STID/P&ID extract with openDrainAreas, drainAreas, areaDrains, drainSystems, helideckDrains, temporaryStorageAreas, lineList, or equipment arrays"));
    properties.put("tagreaderData", objectProp(
        "Optional tagreader summary with sump level, backpressure, pump status, valve status, and backflow evidence"));
    schema.put("properties", properties);
    schema.put("anyOf", Arrays.asList(requiredSchema("items"), requiredSchema("openDrainAreas"),
        requiredSchema("drainAreas"), requiredSchema("stidData")));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for open-drain review output.
   *
   * @return JSON Schema string
   */
  public static String openDrainReviewOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "OpenDrainReviewOutput");
    schema.put("description",
        "Output from run_open_drain_review with item verdicts, NORSOK S-001 Clause 9 assessments, evidence values, and provenance.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));
    properties.put("reviewType", stringProp("open_drain_review"));
    properties.put("overallVerdict", enumProp("Overall verdict", Arrays.asList("PASS", "PASS_WITH_WARNINGS", "FAIL")));
    properties.put("itemCount", intProp("Number of reviewed drain areas or systems"));
    properties.put("failedItems", intProp("Number of failed items"));
    properties.put("warningItems", intProp("Number of items with warnings"));
    properties.put("results", typedArraySchema(
        "Item results with areaId, verdict, confidence, evidenceValues, sourceReferences, and assessments"));
    properties.put("standardsApplied", typedArraySchema("Standards and clauses used"));
    properties.put("limitations", typedArraySchema("Limitations and assumptions"));
    properties.put("provenance", objectProp("MCP result provenance"));
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for NORSOK S-001 Clause 10 process safety review input.
   *
   * @return JSON Schema string
   */
  public static String norsokS001Clause10ReviewInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "NorsokS001Clause10ReviewInput");
    schema.put("description",
        "Input for run_norsok_s001_clause10_review. Accepts normalized C&E, SRS, PSV, STID/P&ID, instrument-data, and tagreader evidence for NORSOK S-001 Clause 10 process safety system review.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("projectName", stringProp("Project, asset, or review name"));
    properties.put("items", typedArraySchema(
        "Review items with functionId, functionType, equipmentTag, sourceReferences, lifecycle evidence, and Clause 10 evidence values"));
    properties.put("processSafetyFunctions", typedArraySchema("Process safety function records"));
    properties.put("psdValves", typedArraySchema("PSD/shutdown valve and final-element evidence"));
    properties.put("psvs", typedArraySchema("PSV and relief protection evidence"));
    properties.put("alarms", typedArraySchema("Alarm and operator action evidence"));
    properties.put("sifs", typedArraySchema("SIF, logic solver, and SRS evidence"));
    properties.put("secondaryPressureProtection",
        typedArraySchema("Instrumented secondary pressure protection evidence"));
    properties.put("stidData", objectProp(
        "Normalized STID/P&ID/C&E/SRS/PSV extract with processSafetyFunctions, psdValves, psvs, alarms, sifs, secondaryPressureProtection, utilityDependencies, survivabilityItems, instrumentData, or tagreaderEvidence arrays"));
    properties.put("tagreaderData", objectProp(
        "Optional tagreader or instrument-data summary with bypass, override, proof-test, demand-failure, and response-time evidence"));
    properties.put("lifecycleEvidence", objectProp(
        "Optional HAZID/HAZOP/LOPA to SRS to SIS/ESD/FGS implementation to verification/testing/operation traceability summary"));
    properties.put("safetySystemPerformanceInput",
        objectProp("Optional input passed to run_safety_system_performance and embedded in the result"));
    properties.put("operationalStudyInput",
        objectProp("Optional input passed to runOperationalStudy and embedded in the result"));
    properties.put("dynamicSimulationInput", objectProp(
        "Optional input passed to run_dynamic and embedded as transient process evidence. Use for dynamic SIS/ESD/FGS/PSD scenario evidence when the ProcessSystem model implements the safety logic or valve actions."));
    schema.put("properties", properties);
    schema.put("anyOf", Arrays.asList(requiredSchema("items"), requiredSchema("processSafetyFunctions"),
        requiredSchema("stidData"), requiredSchema("tagreaderData"), requiredSchema("lifecycleEvidence")));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for NORSOK S-001 Clause 10 process safety review output.
   *
   * @return JSON Schema string
   */
  public static String norsokS001Clause10ReviewOutputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "NorsokS001Clause10ReviewOutput");
    schema.put("description",
        "Output from run_norsok_s001_clause10_review with Clause 10 item verdicts, requirement assessments, evidence values, optional embedded analysis outputs, and provenance.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("status", enumProp("Result status", Arrays.asList("success", "error")));
    properties.put("reviewType", stringProp("norsok_s001_clause10_review"));
    properties.put("overallVerdict", enumProp("Overall verdict", Arrays.asList("PASS", "PASS_WITH_WARNINGS", "FAIL")));
    properties.put("itemCount", intProp("Number of reviewed functions and coverage records"));
    properties.put("failedItems", intProp("Number of failed review items"));
    properties.put("warningItems", intProp("Number of review items with warnings"));
    properties.put("results", typedArraySchema(
        "Item results with functionId, functionType, verdict, confidence, sourceReferences, evidenceValues, and assessments"));
    properties.put("embeddedAnalyses", objectProp(
        "Optional safetySystemPerformance, operationalStudy, and dynamicSimulation outputs embedded by the runner"));
    properties.put("extractionTemplates", typedArraySchema("Recommended document and instrument extraction templates"));
    properties.put("provenance", objectProp("MCP result provenance"));
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("status"));
    return GSON.toJson(schema);
  }

  // ========== Domain tool input schemas (mirror the runner field names exactly) ==========

  /**
   * Returns the JSON Schema for PSV sizing input (run_relief). Field names mirror {@code ReliefRunner} exactly.
   *
   * @return JSON Schema string
   */
  public static String reliefInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "RunReliefInput");
    schema.put("description", "Input for run_relief: API 520/521 PSV sizing. 'case' selects the required fields. "
        + "Pressures in bara (absolute), temperature in K, molecular weight in kg/mol (methane = 0.01604).");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("case", enumProp("Relief case (default gas)",
        Arrays.asList("gas", "liquid", "twoPhase", "two_phase", "fireHeatInput", "fire")));
    properties.put("massFlowRate_kg_s", numberProp("Required relief mass flow [kg/s] (gas, twoPhase)"));
    properties.put("setPressure_bara", numberProp("PSV set pressure [bara] (gas, liquid, twoPhase)"));
    properties.put("overpressureFraction",
        numberProp("Allowable overpressure fraction; default 0.21 gas (fire), 0.10 liquid/twoPhase"));
    properties.put("backPressure_bara", numberProp("Total back pressure [bara]; default 1.0"));
    properties.put("builtUpBackPressure_bar", numberProp(
        "Part of the back pressure that the discharge of this valve creates [bar] (gas); used for warnings only"));
    properties.put("bellowsBackPressureFactor",
        numberProp("Kb of a balanced-bellows valve from the supplier or API 520, above 0 and up to 1 (gas). It covers "
            + "subcritical flow and reduced lift, and replaces the calculated Kb"));
    properties.put("temperature_K", numberProp("Relieving temperature [K] (gas, twoPhase)"));
    properties.put("molecularWeight_kg_mol", numberProp("Gas molecular weight [kg/mol], e.g. 0.0185 (gas)"));
    properties.put("compressibility", numberProp("Gas compressibility Z at relieving conditions; default 1.0"));
    properties.put("specificHeatRatio", numberProp("Cp/Cv ratio k; default 1.3"));
    properties.put("balancedBellows", boolProp("Balanced-bellows valve (applies Kb/Kw); default false"));
    properties.put("ruptureDisk", boolProp("Rupture disk upstream (applies Kc = 0.9); default false"));
    properties.put("volumeFlowRate_m3_s", numberProp("Liquid relief volume flow [m3/s] (liquid)"));
    properties.put("liquidDensity_kg_m3", numberProp("Liquid density [kg/m3] (liquid, twoPhase)"));
    properties.put("viscosity_Pa_s", numberProp("Liquid viscosity [Pa.s]; default 1e-3 (liquid)"));
    properties.put("gasMassFraction", numberProp("Inlet gas mass fraction x [-] (twoPhase)"));
    properties.put("gasDensity_kg_m3", numberProp("Gas density [kg/m3] (twoPhase)"));
    properties.put("latentHeat_J_kg", numberProp("Latent heat of vaporisation [J/kg] (twoPhase)"));
    properties.put("liquidCp_J_kgK", numberProp("Liquid heat capacity [J/(kg.K)] (twoPhase)"));
    properties.put("wettedArea_m2", numberProp("Wetted vessel area [m2] (fireHeatInput)"));
    properties.put("hasDrainage", boolProp("Adequate drainage per API 521 (fireHeatInput); default false"));
    properties.put("hasFireFighting", boolProp("Prompt fire fighting available (fireHeatInput); default false"));
    schema.put("properties", properties);

    schema.put("allOf",
        Arrays.asList(
            selectorRequiredSchema("case", "gas", "massFlowRate_kg_s", "setPressure_bara", "temperature_K",
                "molecularWeight_kg_mol"),
            selectorRequiredSchema("case", "liquid", "volumeFlowRate_m3_s", "liquidDensity_kg_m3", "setPressure_bara"),
            selectorRequiredSchema("case", "twoPhase", "massFlowRate_kg_s", "setPressure_bara", "temperature_K",
                "gasMassFraction", "gasDensity_kg_m3", "liquidDensity_kg_m3", "latentHeat_J_kg", "liquidCp_J_kgK"),
            selectorRequiredSchema("case", "fireHeatInput", "wettedArea_m2")));

    Map<String, Object> example = new LinkedHashMap<String, Object>();
    example.put("case", "gas");
    example.put("massFlowRate_kg_s", 10.0);
    example.put("setPressure_bara", 20.0);
    example.put("temperature_K", 320.0);
    example.put("molecularWeight_kg_mol", 0.0185);
    example.put("compressibility", 0.95);
    example.put("specificHeatRatio", 1.28);
    schema.put("examples", Collections.singletonList(example));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for flare radiation input (run_flare_network). Mirrors {@code FlareRadiationRunner}.
   *
   * @return JSON Schema string
   */
  public static String flareNetworkInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "RunFlareNetworkInput");
    schema.put("description", "Input for run_flare_network: API 521 section 6 / API 537 point-source flare radiation. "
        + "Returns flux at each distance and the safe ground distance for the API 521 thresholds.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("heatDuty_MW", numberProp("Flare heat release [MW] (either this or heatDuty_W)"));
    properties.put("heatDuty_W", numberProp("Flare heat release [W] (either this or heatDuty_MW)"));
    properties.put("flameHeight_m", numberProp("Flame height / tip elevation [m]; default from Flare model"));
    properties.put("radiantFraction", numberProp("Fraction of heat release emitted as radiation; default 0.2-0.3"));
    properties.put("distances_m", numberArraySchema("Ground distances [m] to evaluate; default 15..200 m"));
    schema.put("properties", properties);
    schema.put("anyOf", Arrays.asList(requiredSchema("heatDuty_MW"), requiredSchema("heatDuty_W")));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for LOPA screening input (run_lopa). Mirrors {@code LOPARunner}.
   *
   * @return JSON Schema string
   */
  public static String lopaInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "RunLopaInput");
    schema.put("description", "Input for run_lopa: caller-supplied initiating-event frequency, target frequency and "
        + "independent protection layers with PFDs. Screening only; max 100 layers, 16 kB.");
    schema.put("type", "object");

    Map<String, Object> layer = new LinkedHashMap<String, Object>();
    layer.put("type", "object");
    Map<String, Object> layerProps = new LinkedHashMap<String, Object>();
    layerProps.put("name", stringProp("Protection layer name (<= 256 chars)"));
    layerProps.put("pfd", numberProp("Probability of failure on demand, 0 < pfd <= 1"));
    layer.put("properties", layerProps);
    layer.put("required", Arrays.asList("name", "pfd"));
    Map<String, Object> layers = new LinkedHashMap<String, Object>();
    layers.put("type", "array");
    layers.put("description", "Independent protection layers in order of demand");
    layers.put("items", layer);
    layers.put("minItems", 1);

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("scenario", stringProp("Scenario name (<= 256 chars); default 'unnamed scenario'"));
    properties.put("initiatingEventFrequency_per_year", numberProp("Initiating event frequency [1/yr], > 0"));
    properties.put("targetFrequency_per_year", numberProp("Tolerable mitigated frequency [1/yr], > 0"));
    properties.put("layers", layers);
    schema.put("properties", properties);
    schema.put("required", Arrays.asList("initiatingEventFrequency_per_year", "targetFrequency_per_year", "layers"));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for SIL verification input (run_sil). Mirrors {@code SILRunner}.
   *
   * @return JSON Schema string
   */
  public static String silInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "RunSilInput");
    schema.put("description", "Input for run_sil: IEC 61508/61511 low-demand SIL screening of one SIF. Provide "
        + "exactly one of 'pfdAvg' (whole loop) or 'components' (sensor/logic/finalElement contributions).");
    schema.put("type", "object");

    Map<String, Object> component = new LinkedHashMap<String, Object>();
    component.put("type", "object");
    Map<String, Object> componentProps = new LinkedHashMap<String, Object>();
    componentProps.put("name", stringProp("Component name"));
    componentProps.put("type", enumProp("Subsystem", Arrays.asList("sensor", "logic", "finalElement")));
    componentProps.put("architecture",
        enumProp("Voting of this subsystem; default is the loop architecture", Arrays.asList("1oo1", "1oo2", "2oo3")));
    componentProps.put("pfd", numberProp("Component PFDavg (exactly one of pfd or lambdaDU_per_hr)"));
    componentProps.put("lambdaDU_per_hr",
        numberProp("Dangerous undetected failure rate [1/h]; PFD = lambdaDU * TI / 2"));
    component.put("properties", componentProps);
    component.put("required", Arrays.asList("name", "type"));
    Map<String, Object> components = new LinkedHashMap<String, Object>();
    components.put("type", "array");
    components.put("description", "Subsystem contributions summed to the loop PFDavg (max 100)");
    components.put("items", component);
    components.put("minItems", 1);

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("name", stringProp("SIF identifier; default SIF-001"));
    properties.put("description", stringProp("SIF description; default 'Safety function'"));
    properties.put("claimedSIL", intProp("Claimed SIL, integer 1-4"));
    properties.put("architecture", enumProp("Voting architecture", Arrays.asList("1oo1", "1oo2", "2oo3")));
    properties.put("proofTestInterval_hours", numberProp("Proof-test interval [h], 0 < TI <= 87600; default 8760"));
    properties.put("pfdAvg", numberProp("Loop PFDavg when not built from components"));
    properties.put("components", components);
    schema.put("properties", properties);
    schema.put("oneOf", Arrays.asList(requiredSchema("pfdAvg"), requiredSchema("components")));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for risk-matrix scoring input (run_risk_matrix). Mirrors {@code RiskMatrixRunner}.
   *
   * @return JSON Schema string
   */
  public static String riskMatrixInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "RunRiskMatrixInput");
    schema.put("description", "Input for run_risk_matrix: 5x5 probability x consequence scoring of risk events. "
        + "Each event uses exactly one input mode: explicit levels, or failuresPerYear + productionLossPercent.");
    schema.put("type", "object");

    Map<String, Object> event = new LinkedHashMap<String, Object>();
    event.put("type", "object");
    Map<String, Object> eventProps = new LinkedHashMap<String, Object>();
    eventProps.put("name", stringProp("Event name; default 'Event n'"));
    eventProps.put("probabilityLevel", intProp("Probability level 1-5 (explicit mode)"));
    eventProps.put("consequenceLevel", intProp("Consequence level 1-5 (explicit mode)"));
    eventProps.put("failuresPerYear", numberProp("Event frequency [1/yr], >= 0 (measured mode)"));
    eventProps.put("productionLossPercent", numberProp("Production loss 0-100 % (measured mode)"));
    eventProps.put("mitigation", stringProp("Mitigation, at most 2048 characters. It is repeated in the reply"));
    event.put("properties", eventProps);
    event.put("oneOf", Arrays.asList(requiredSchema("probabilityLevel", "consequenceLevel"),
        requiredSchema("failuresPerYear", "productionLossPercent")));
    Map<String, Object> events = new LinkedHashMap<String, Object>();
    events.put("type", "array");
    events.put("description", "Risk events to score (1-100)");
    events.put("items", event);
    events.put("minItems", 1);

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("events", events);
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("events"));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for production-chemistry input (run_chemistry). Mirrors {@code ChemistryRunner}.
   *
   * @return JSON Schema string
   */
  public static String chemistryInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "RunChemistryInput");
    schema.put("description",
        "Input for run_chemistry. 'analysis' selects the calculator. The four scale analyses "
            + "(electrolyteScale, multiMineralScale, electrolyteScaleEquilibrium, electrolyteMultiScaleEquilibrium) "
            + "take the same water analysis in mg/L, with temperature_C or temperature_K and pressure_bara absolute. "
            + "electrolyteScaleEquilibrium also needs 'mineral'. The two equilibrium analyses can take the water in "
            + "mol as 'components' instead, and pitzerQualification always does. A field description names the "
            + "analyses that read the field.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("analysis",
        enumProp("Chemistry analysis",
            Arrays.asList("electrolyteScale", "multiMineralScale", "mechanisticCorrosion", "langmuirInhibitor",
                "packedBedScavenger", "electrolyteScaleEquilibrium", "electrolyteMultiScaleEquilibrium",
                "pitzerQualification", "amineCO2Solubility")));
    properties.put("temperature_C",
        numberProp("Temperature [C], or give temperature_K. Default 60 for electrolyteScale, "
            + "multiMineralScale, mechanisticCorrosion and langmuirInhibitor. The equilibrium analyses, "
            + "pitzerQualification and amineCO2Solubility have no default"));
    properties.put("pressure_bara",
        numberProp("Pressure [bara]. Default 50 for electrolyteScale and multiMineralScale, 80 for "
            + "mechanisticCorrosion. The equilibrium analyses, pitzerQualification and amineCO2Solubility have no "
            + "default"));
    properties.put("pH",
        numberProp("Brine pH. Default 6.5 for electrolyteScale and 5.5 for mechanisticCorrosion; omit for "
            + "auto-pH in multiMineralScale. Not used by the equilibrium analyses"));
    properties.put("pCO2_bar", numberProp("CO2 partial pressure [bar] (electrolyteScale, multiMineralScale). "
        + "In amineCO2Solubility the CO2 fugacity for amineModel pitzer, to calculate the loading"));
    properties.put("amine", enumProp("Amine of the solvent (amineCO2Solubility)", Arrays.asList("MEA", "DEA", "MDEA")));
    properties.put("amine_wtPct", numberProp("Amine in the solvent [weight per cent, without CO2] "
        + "(amineCO2Solubility). From 10 to 35 for MEA and 50 for MDEA with amineModel pitzer"));
    properties.put("co2Loading_molPerMol",
        numberProp("Total CO2 in the solvent [mol/mol amine] (amineCO2Solubility), to calculate pCO2_bar. Give this "
            + "or pCO2_bar"));
    properties.put("amineModel",
        enumProp("CO2 equilibrium model (amineCO2Solubility). Default pitzer for MEA and MDEA from 20 to 120 C, and "
            + "kent-eisenberg for DEA", Arrays.asList("pitzer", "kent-eisenberg")));
    for (String ion : Arrays.asList("ca", "ba", "sr", "mg", "na", "k", "fe", "cl", "so4", "hco3", "co3")) {
      boolean screened = !Arrays.asList("cl", "k", "co3").contains(ion);
      properties.put(ion + "_mgL",
          numberProp(ion.toUpperCase() + " concentration [mg/L]; default 0 ("
              + (screened ? "the four scale analyses" : "scale analyses except multiMineralScale")
              + "). The name in runFlowAssurance scalePrediction also works"));
    }
    properties.put("co2_mgL", numberProp("Dissolved CO2 [mg/L] (the two equilibrium analyses)"));
    properties.put("solventKgPerL", numberProp("Water in one litre of brine [kg/L]. The equilibrium analyses calculate "
        + "it from the salt when it is absent; multiMineralScale needs it with sulfateBrineModel"));
    properties.put("chlorideMolPerL",
        numberProp("Chloride in one litre of brine [mol/L] (multiMineralScale with sulfateBrineModel)"));
    properties.put("tds_mgL",
        numberProp("Total dissolved solids [mg/L] (multiMineralScale, and the equilibrium analyses when "
            + "it is more than the sum of the ions)"));
    properties.put("activityModel", enumProp("Activity model (multiMineralScale)", Arrays.asList("DAVIES", "BDOT")));
    properties.put("waterFlow_LPerDay", numberProp("Produced-water flow [L/day] to report kg/day scale rates"));
    properties.put("formationWater", waterAnalysisSchema("Formation analysis in mg/L including TDS", properties));
    properties.put("injectionWater", waterAnalysisSchema("Injection analysis in mg/L including TDS", properties));
    properties.put("profilePoints", recordArraySchema(
        "Local temperature_C, pressure_bara, pH or pCO2_bar, optional waterFlow_LPerDay", scaleStationFields()));
    properties.put("inhibitorDose_mgL",
        numberProp("Screen phosphonate at this dose without changing equilibrium precipitation"));
    properties.put("sulfateBrineModel",
        enumProp("Optional separate gypsum and anhydrite calculation", Arrays.asList("PITZER", "ELECTROLYTE_CPA")));
    Map<String, Object> fractions = new LinkedHashMap<String, Object>();
    fractions.put("type", "array");
    fractions.put("items", numberProp("Injection-water volume fraction in [0,1]"));
    properties.put("mixingFractions", fractions);
    properties.put("secondOrderPressure", boolProp("Second-order pressure correction (multiMineralScale)"));
    properties.put("co2_mol", numberProp("CO2 mole fraction in gas (mechanisticCorrosion); default 0.05"));
    properties.put("h2s_mol", numberProp("H2S mole fraction in gas (mechanisticCorrosion); default 0"));
    properties.put("bicarb_mgL",
        numberProp("Bicarbonate [mg/L] (mechanisticCorrosion, only when pH is unknown); default 100"));
    properties.put("ionicStrength_molL", numberProp("Ionic strength [mol/L] (mechanisticCorrosion); default 0.5"));
    properties.put("velocity_ms", numberProp("Flow velocity [m/s] (mechanisticCorrosion); default 2"));
    properties.put("diameter_m", numberProp("Pipe or bed diameter [m]"));
    properties.put("density_kgm3", numberProp("Liquid density [kg/m3]; default 1000"));
    properties.put("viscosity_pas", numberProp("Liquid viscosity [Pa.s]; default 1e-3"));
    properties.put("dose_mgL", numberProp("Inhibitor dose [mg/L]"));
    properties.put("kAdsRef", numberProp("Langmuir adsorption constant at reference T [L/mol]"));
    properties.put("dHads_kJmol", numberProp("Adsorption enthalpy [kJ/mol]; default -35"));
    properties.put("thetaMax", numberProp("Maximum surface coverage; default 0.95"));
    properties.put("molarMass_gmol", numberProp("Inhibitor molar mass [g/mol]; default 350"));
    properties.put("targetEfficiency", numberProp("Target inhibition efficiency 0-1 (langmuirInhibitor)"));
    properties.put("height_m", numberProp("Packed-bed height [m] (packedBedScavenger)"));
    properties.put("voidage",
        numberProp("Bed voidage, above 0 and below 1; sets gas residence time only; default 0.4"));
    properties.put("loading_mol_kg", numberProp("Active sites [mol/kg media]; default 5"));
    properties.put("bulkDensity_kgm3", numberProp("Packed bulk density, voids included [kg/m3]; default 1100"));
    properties.put("stoichiometricRatio",
        numberProp("mol H2S consumed per mol active site; 1 when loading_mol_kg is already mol H2S per kg; default 1"));
    properties.put("k_per_s",
        numberProp("Rate constant per second of gas residence time in the voids [1/s]; default 5"));
    properties.put("cInlet_molm3", numberProp("Inlet contaminant concentration [mol/m3]; default 1"));
    properties.put("flow_m3s", numberProp("Volumetric feed flow [m3/s]; default 0.005"));
    properties.put("nCells", intProp("Not used in the calculation (exact solution); accepted for compatibility"));
    properties.put("nTimeSteps", intProp("Points on the internal breakthrough curve; does not change the reply"));
    properties.put("simTime_s", numberProp("Simulated time [s]; default 30 days"));
    properties.put("breakthroughFraction", numberProp("Outlet/inlet fraction defining breakthrough; default 0.05"));
    properties.put("temperature_K", numberProp("Temperature [K], instead of temperature_C in every analysis"));
    properties.put("components",
        objectProp("Amounts in mol incl. water and ions. Required for pitzerQualification. The equilibrium "
            + "analyses take it instead of the ions in mg/L"));
    properties.put("ignoreIons", stringArraySchema("Component names to leave out, for example [\"Fe++\"]. Each "
        + "gives a warning (electrolyte scale equilibrium analyses)"));
    properties.put("chargeBalanceIon",
        stringProp("Ion whose amount is changed until the charge is zero, for example Cl-. Default Cl- for a "
            + "water in mg/L and with 'ignoreIons', otherwise the water must be electroneutral (electrolyte scale equilibrium analyses)"));
    properties.put("mineral",
        stringProp("COMPSALT mineral name: CaCO3, CaSO4_A (anhydrite), CaSO4_G (gypsum), BaSO4, SrSO4, NaCl "
            + "(electrolyteScaleEquilibrium)"));
    properties.put("minerals", stringArraySchema("Mineral names (electrolyteMultiScaleEquilibrium). Default for "
        + "a water in mg/L: those that its ions can form"));
    properties.put("model",
        enumProp("Electrolyte model; default pitzer", neqsim.mcp.runners.ChemistryRunner.SCALE_MODELS));
    List<String> scaleDatasets = neqsim.mcp.runners.ChemistryRunner.SCALE_DATASETS;
    List<String> qualificationDatasets = neqsim.mcp.runners.ChemistryRunner.PITZER_QUALIFICATION_DATASETS;
    List<String> datasets = new ArrayList<>(scaleDatasets);
    for (String dataset : qualificationDatasets) {
      if (!datasets.contains(dataset)) {
        datasets.add(dataset);
      }
    }
    properties.put("dataset",
        enumProp("Pitzer parameters selected by analysis: scale equilibrium accepts " + scaleDatasets
            + " (default phreeqc-scale-sulfate for Ba or Sr, otherwise phreeqc-catalog); pitzerQualification accepts "
            + qualificationDatasets + " (default auto)", datasets));
    properties.put("validationTarget", stringProp("Qualification target name (pitzerQualification)"));
    neqsim.mcp.runners.ChemistryRunner.WATER_FIELD_ALIASES
        .forEach((alias, field) -> properties.put(alias, sameAs(field)));
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("analysis"));
    schema
        .put("allOf",
            Arrays
                .asList(
                    Map.of("if",
                        Map.of("required", List.of("analysis"), "properties",
                            Map.of("analysis",
                                Map.of("enum",
                                    List.of("electrolyteScaleEquilibrium", "electrolyteMultiScaleEquilibrium")))),
                        "then", Map.of("properties", Map.of("dataset", Map.of("enum", scaleDatasets)))),
                    Map.of("if",
                        Map.of("required", List.of("analysis"), "properties",
                            Map.of("analysis", Map.of("const", "pitzerQualification"))),
                        "then", Map.of("properties", Map.of("dataset", Map.of("enum", qualificationDatasets))))));
    return GSON.toJson(schema);
  }

  /**
   * Describes a water analysis inside the chemistry input. It has the water fields of the top level.
   *
   * @param description what the water is
   * @param topLevel property schemas of the top level, with every field of a water
   * @return the schema map
   */
  private static Map<String, Object> waterAnalysisSchema(String description, Map<String, Object> topLevel) {
    Map<String, Object> fields = new LinkedHashMap<String, Object>();
    topLevel.forEach((name, field) -> {
      if (name.endsWith("_mgL") || name.endsWith("PerL")) {
        fields.put(name, numberProp("As at the top level"));
      }
    });
    neqsim.mcp.runners.ChemistryRunner.WATER_FIELD_ALIASES.forEach((alias, field) -> {
      if (fields.containsKey(field)) {
        fields.put(alias, sameAs(field));
      }
    });
    Map<String, Object> water = objectProp(description);
    water.put("properties", fields);
    return water;
  }

  /**
   * Lists the fields of one station in a scale profile. The labels are repeated in the result.
   *
   * @return map of property schemas
   */
  private static Map<String, Object> scaleStationFields() {
    Map<String, Object> fields = new LinkedHashMap<String, Object>();
    fields.put("temperature_C", numberProp("Temperature [C], or give temperature_K"));
    fields.put("temperature_K", numberProp("Temperature [K]"));
    fields.put("pressure_bara", numberProp("Pressure [bara]"));
    fields.put("pH", numberProp("Brine pH, or give pCO2_bar"));
    fields.put("pCO2_bar", numberProp("CO2 partial pressure [bar]"));
    fields.put("CO2PartialPressure_bara", sameAs("pCO2_bar"));
    fields.put("waterFlow_LPerDay", numberProp("Water flow [L/day]"));
    for (String label : Arrays.asList("station", "km", "distance_m", "depth_m")) {
      fields.put(label, Map.of("description", "Label only, repeated in the result"));
    }
    return fields;
  }

  /**
   * Returns the JSON Schema for utility design input (design_utilities). Mirrors {@code UtilityDesignRunner}.
   *
   * @return JSON Schema string
   */
  public static String utilityDesignInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "DesignUtilitiesInput");
    schema.put("description", "Input for design_utilities: screening-level utility package sizing. 'utilityType' "
        + "selects the designer; duties are kW, temperatures C, pressures bara/barg as named.");
    schema.put("type", "object");

    Map<String, Object> duty = new LinkedHashMap<String, Object>();
    duty.put("type", "object");
    Map<String, Object> dutyProps = new LinkedHashMap<String, Object>();
    dutyProps.put("name", stringProp("Consumer name"));
    dutyProps.put("dutyKW", numberProp("Duty [kW]"));
    duty.put("properties", dutyProps);
    Map<String, Object> duties = new LinkedHashMap<String, Object>();
    duties.put("type", "array");
    duties.put("description", "Consumers served by the package (boiler, refrigeration)");
    duties.put("items", duty);

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("utilityType",
        enumProp("Utility package", Arrays.asList("boiler", "deaerator", "refrigeration", "nitrogen", "steamNetwork")));
    properties.put("name", stringProp("Package name"));
    properties.put("duties", duties);
    properties.put("dutyKW", numberProp("Single duty [kW] when 'duties' is omitted"));
    properties.put("boilerEfficiency", numberProp("Boiler fuel efficiency 0-1"));
    properties.put("fuelLowHeatingValueMJperKg", numberProp("Fuel LHV [MJ/kg]"));
    properties.put("steamEnthalpyRiseKJperKg", numberProp("Steam enthalpy rise [kJ/kg] (boiler, steamNetwork)"));
    properties.put("annualOperatingHours", numberProp("Operating hours per year"));
    properties.put("feedwaterFlowKgh", numberProp("Feedwater flow [kg/h] (deaerator)"));
    properties.put("feedwaterInletTempC", numberProp("Feedwater inlet temperature [C] (deaerator)"));
    properties.put("operatingPressureBara", numberProp("Deaerator operating pressure [bara]"));
    properties.put("refrigerant", stringProp("Refrigerant name, e.g. propane (refrigeration)"));
    properties.put("compressorEfficiency", numberProp("Isentropic efficiency of the refrigeration compressor 0-1"));
    properties.put("co2GridFactorKgPerKWh",
        numberProp("CO2 factor of the electricity [kg/kWh]. Without it, CO2 is not calculated"));
    properties.put("carbonTaxPerTonne", numberProp("Carbon tax per tonne CO2"));
    properties.put("evaporatorTempC", numberProp("Evaporator temperature [C]"));
    properties.put("condenserTempC", numberProp("Condenser temperature [C]"));
    properties.put("cycleEfficiency", numberProp("Cycle efficiency relative to Carnot 0-1"));
    properties.put("electricityCostPerKWh", numberProp("Electricity price per kWh"));
    properties.put("nitrogenDemandNm3h", numberProp("Nitrogen demand [Nm3/h] (nitrogen)"));
    properties.put("purityPercent", numberProp("Nitrogen purity [%]"));
    properties.put("deliveryPressureBarg", numberProp("Nitrogen delivery pressure [barg]"));
    properties.put("generationMethod", stringProp("MEMBRANE, PSA or CRYOGENIC (nitrogen)"));
    properties.put("specificEnergyOverride", numberProp("Specific energy override [kWh/Nm3]"));
    properties.put("condensateReturnFraction", numberProp("Condensate return fraction 0-1 (steamNetwork)"));
    properties.put("levels",
        recordArraySchema("Steam header levels (steamNetwork)",
            Map.of("name", stringProp("Header name"), "pressureBara", numberProp("Header pressure [bara]"),
                "saturationTempC", numberProp("Saturation temperature [C]"))));
    properties.put("demands", recordArraySchema("Steam demands (steamNetwork)",
        Map.of("level", stringProp("Header name"), "demandKgh", numberProp("Steam demand [kg/h]"))));
    properties.put("localGeneration", recordArraySchema("Local steam generation (steamNetwork)",
        Map.of("level", stringProp("Header name"), "generationKgh", numberProp("Steam generation [kg/h]"))));
    schema.put("properties", properties);
    schema.put("required", Collections.singletonList("utilityType"));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for simulation-backed HAZOP deviation quantification (run_hazop_scenario).
   *
   * @return JSON Schema string
   */
  public static String hazopScenarioInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "RunHazopScenarioInput");
    schema.put("description", "Input for run_hazop_scenario: runs the process JSON, then quantifies HAZOP "
        + "deviations (currently compressor/expander MORE TEMPERATURE and valve LESS TEMPERATURE) against limits.");
    schema.put("type", "object");

    Map<String, Object> limits = new LinkedHashMap<String, Object>();
    limits.put("type", "object");
    Map<String, Object> limitProps = new LinkedHashMap<String, Object>();
    limitProps.put("maxDischargeTemperatureC", numberProp("Plant-wide maximum discharge temperature [C]"));
    limitProps.put("minDesignMetalTemperatureC", numberProp("Plant-wide minimum design metal temperature [C]"));
    limitProps.put("maxDischargeTemperatureByUnit", objectProp("Per-unit discharge temperature limits [C]"));
    limitProps.put("minDesignMetalTemperatureByUnit", objectProp("Per-unit MDMT limits [C]"));
    limits.put("properties", limitProps);

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("process", objectProp("Standard run_process JSON definition (or pass fluid+process at top level)"));
    properties.put("nodeTag", stringProp("Optional unit-name / node-id filter"));
    properties.put("guideWord", stringProp("Optional guide word filter, e.g. MORE, LESS"));
    properties.put("parameter", stringProp("Optional parameter filter, e.g. TEMPERATURE, PRESSURE"));
    properties.put("limits", limits);
    schema.put("properties", properties);
    schema.put("anyOf", Arrays.asList(requiredSchema("process"), requiredSchema("fluid", "process")));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for parametric study input (run_parametric_study). Mirrors {@code ParametricStudyRunner}.
   *
   * @return JSON Schema string
   */
  public static String parametricStudyInputSchema() {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "RunParametricStudyInput");
    schema.put("description", "Input for run_parametric_study: sweeps automation-addressable inputs of a base "
        + "process definition and records the requested outputs per case.");
    schema.put("type", "object");

    Map<String, Object> sweep = new LinkedHashMap<String, Object>();
    sweep.put("type", "object");
    Map<String, Object> sweepProps = new LinkedHashMap<String, Object>();
    sweepProps.put("address",
        stringProp("Address of a settable variable: '<unit>.<property>', e.g. "
            + "'Compressor.outletPressure', 'Compressor.isentropicEfficiency' or 'Feed.flowRate'. The name is "
            + "outletPressure, not outPressure as in process JSON. listUnitVariables lists them"));
    sweepProps.put("values", numberArraySchema("Explicit values to sweep"));
    sweepProps.put("from", numberProp("Range start (with to and steps instead of values)"));
    sweepProps.put("to", numberProp("Range end"));
    sweepProps.put("steps", intProp("Number of range points (>= 2)"));
    sweepProps.put("unit", stringProp("Unit of the swept values, e.g. bara, C, kg/hr. A unit of another "
        + "quantity stops the study with UNSUPPORTED_UNIT"));
    sweep.put("properties", sweepProps);
    sweep.put("required", Collections.singletonList("address"));
    sweep.put("anyOf", Arrays.asList(requiredSchema("values"), requiredSchema("from", "to", "steps")));
    Map<String, Object> sweeps = new LinkedHashMap<String, Object>();
    sweeps.put("type", "array");
    sweeps.put("description", "Input variables to sweep");
    sweeps.put("items", sweep);
    sweeps.put("minItems", 1);

    Map<String, Object> output = new LinkedHashMap<String, Object>();
    output.put("type", "object");
    Map<String, Object> outputProps = new LinkedHashMap<String, Object>();
    outputProps.put("address", stringProp("Address to record: '<unit>.<property>' or "
        + "'<unit>.<stream port>.<property>', e.g. 'Compressor.power', 'Cooler.duty', 'Compressor.outletTemperature' "
        + "or 'Separator.gasOutStream.flowRate'. An address that cannot be read gives a warning and is listed in "
        + "unreadOutputs"));
    outputProps.put("unit", stringProp("Unit for the recorded value: W, kW, MW or hp for power and duty, bara, "
        + "barg, psi or Pa for pressure, C, K or F for temperature, kg/hr, m3/hr or MSm3/day for flow, m for length, % "
        + "for an efficiency or opening. A unit of another quantity stops the study with UNSUPPORTED_UNIT. outputUnits "
        + "in the reply names the unit used, also when none is given"));
    output.put("properties", outputProps);
    output.put("required", Collections.singletonList("address"));
    Map<String, Object> outputs = new LinkedHashMap<String, Object>();
    outputs.put("type", "array");
    outputs.put("description", "Outputs recorded for every case");
    outputs.put("items", output);

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("baseProcess", objectProp("Standard run_process JSON definition"));
    properties.put("sweeps", sweeps);
    properties.put("mode",
        enumProp("Sweep combination mode; default one_at_a_time", Arrays.asList("one_at_a_time", "full_factorial")));
    properties.put("outputs", outputs);
    Map<String, Object> includeUtilization = new LinkedHashMap<String, Object>();
    includeUtilization.put("type", "boolean");
    includeUtilization.put("description",
        "Report utilization per unit and the bottleneck in every case. Default is the "
            + "value of baseProcess.autoSizing.enabled, which sizes equipment at the base case and holds it in the sweep");
    properties.put("includeUtilization", includeUtilization);
    schema.put("properties", properties);
    schema.put("required", Arrays.asList("baseProcess", "sweeps"));
    return GSON.toJson(schema);
  }

  // ========== Catalog Metadata ==========

  /**
   * Returns the list of MCP tools with available schemas.
   *
   * <p>
   * High-use tools have detailed tool-specific schemas. The remaining server tools have generic MCP envelope schemas so
   * every advertised tool can be discovered, linked, and validated at the contract level by agents.
   * </p>
   *
   * @return list of tool names
   */
  public static List<String> getToolNames() {
    return Collections.unmodifiableList(Arrays.asList("run_flash", "run_process", "characterize_fluid",
        "run_optimization", "check_product_specs", "validate_input", "list_components", "run_batch",
        "get_property_table", "get_phase_envelope", "get_capabilities", "run_pvt", "run_flow_assurance",
        "run_chemistry", "calculate_standard", "run_pipeline", "run_water_hammer", "run_root_cause_analysis",
        "run_materials_review", "run_open_drain_review", "run_norsok_s001_clause10_review", "run_reservoir",
        "run_field_economics", "run_dynamic", "run_bioprocess", "size_equipment", "compare_processes", "manage_session",
        "visualize", "run_hazop", "run_barrier_register", "run_safety_system_performance", "get_example", "get_schema",
        "list_simulation_units", "run_operational_study", "list_unit_variables", "get_simulation_variable",
        "set_simulation_variable", "save_simulation_state", "compare_simulation_states", "diagnose_automation",
        "get_automation_learning_report", "cross_validate_models", "run_parametric_study", "run_agentic_engineering",
        "solve_task", "compose_workflow", "validate_results", "generate_report", "bridge_task_workflow", "run_plugin",
        "get_progress", "stream_simulation", "compose_multi_server_workflow", "manage_security", "manage_state",
        "manage_validation_profile", "query_data_catalog", "inspect_api", "run_capability", "run_relief", "run_lopa",
        "run_sil", "run_risk_matrix", "run_flare_network", "manage_industrial_profile", "get_benchmark_trust",
        "check_tool_access", "get_adjustable_parameters", "run_process_loop", "design_utilities", "run_hazop_scenario",
        "manage_model"));
  }

  /**
   * Returns a schema by tool name and schema type (input/output).
   *
   * @param toolName the tool name
   * @param schemaType "input" or "output"
   * @return the JSON Schema string, or null if not found
   */
  public static String getSchema(String toolName, String schemaType) {
    if (!"input".equals(schemaType) && !"output".equals(schemaType)) {
      return null;
    }
    toolName = normalizeToolName(toolName);
    if ("run_flash".equals(toolName)) {
      return "input".equals(schemaType) ? flashInputSchema() : flashOutputSchema();
    } else if ("run_process".equals(toolName)) {
      return "input".equals(schemaType) ? processInputSchema() : processOutputSchema();
    } else if ("validate_input".equals(toolName)) {
      return "input".equals(schemaType) ? validateInputSchema() : validateOutputSchema();
    } else if ("list_components".equals(toolName)) {
      return "input".equals(schemaType) ? componentSearchInputSchema() : componentSearchOutputSchema();
    } else if ("run_batch".equals(toolName)) {
      return "input".equals(schemaType) ? batchInputSchema() : batchOutputSchema();
    } else if ("get_property_table".equals(toolName)) {
      return "input".equals(schemaType) ? propertyTableInputSchema() : propertyTableOutputSchema();
    } else if ("get_phase_envelope".equals(toolName)) {
      return "input".equals(schemaType) ? phaseEnvelopeInputSchema() : phaseEnvelopeOutputSchema();
    } else if ("get_capabilities".equals(toolName)) {
      return "input".equals(schemaType) ? capabilitiesInputSchema() : capabilitiesOutputSchema();
    } else if ("inspect_api".equals(toolName)) {
      return "input".equals(schemaType) ? inspectApiInputSchema() : inspectApiOutputSchema();
    } else if ("run_capability".equals(toolName)) {
      return "input".equals(schemaType) ? runCapabilityInputSchema() : runCapabilityOutputSchema();
    } else if ("run_pvt".equals(toolName)) {
      return "input".equals(schemaType) ? pvtInputSchema() : pvtOutputSchema();
    } else if ("run_flow_assurance".equals(toolName)) {
      return "input".equals(schemaType) ? flowAssuranceInputSchema() : genericToolOutputSchema(toolName);
    } else if ("calculate_standard".equals(toolName)) {
      return "input".equals(schemaType) ? standardsInputSchema() : genericToolOutputSchema(toolName);
    } else if ("run_pipeline".equals(toolName)) {
      return "input".equals(schemaType) ? pipelineInputSchema() : genericToolOutputSchema(toolName);
    } else if ("run_water_hammer".equals(toolName)) {
      return "input".equals(schemaType) ? waterHammerInputSchema() : genericToolOutputSchema(toolName);
    } else if ("run_root_cause_analysis".equals(toolName)) {
      return "input".equals(schemaType) ? rootCauseInputSchema() : rootCauseOutputSchema();
    } else if ("run_materials_review".equals(toolName)) {
      return "input".equals(schemaType) ? materialsReviewInputSchema() : materialsReviewOutputSchema();
    } else if ("run_open_drain_review".equals(toolName)) {
      return "input".equals(schemaType) ? openDrainReviewInputSchema() : openDrainReviewOutputSchema();
    } else if ("run_norsok_s001_clause10_review".equals(toolName)) {
      return "input".equals(schemaType) ? norsokS001Clause10ReviewInputSchema()
          : norsokS001Clause10ReviewOutputSchema();
    } else if ("well_network".equals(toolName)) {
      return "input".equals(schemaType)
          ? "{\"type\":\"object\",\"required\":[\"fluid\",\"nodes\",\"elements\"],\"properties\":{\"fluid\":{\"type\":\"obje"
              + "ct\",\"required\":[\"components\"],\"properties\":{\"model\":{\"type\":\"string\"},\"components\":{\"type\":\""
              + "object\",\"additionalProperties\":{\"type\":\"number\"}},\"temperature_C\":{\"type\":\"number\"},\"pressur"
              + "e_bara\":{\"type\":\"number\"},\"tbpFractions\":{\"type\":\"array\",\"items\":{\"type\":\"object\","
              + "\"required\":[\"name\",\"moleFraction\",\"molarMass_kg_mol\",\"density_g_cm3\"]}}}},"
              + "\"nodes\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"required\":[\"na"
              + "me\",\"type\"],\"properties\":{\"name\":{\"type\":\"string\"},\"type\":{\"enum\":[\"source\",\"junction\",\"template\",\"manifold\",\"plem\",\"sink"
              + "\"]},\"pressure_bara\":{\"type\":\"number\"},\"rate_kg_hr\":{\"type\":\"number\"},\"elevation_m\":{\"type\":\""
              + "number\"},\"temperature_C\":{\"type\":\"number\"}}},\"minItems\":1},\"elements\":{\"type\":\"array\",\"items"
              + "\":{\"type\":\"object\",\"required\":[\"name\",\"type\",\"from\",\"to\"],\"properties\":{\"name\":{\"type\":\"stri"
              + "ng\"},\"type\":{\"enum\":[\"pipe\",\"wellIPR\",\"well_ipr\",\"choke\",\"tubing\"]},\"length_m\":{\"type\":\"numb"
              + "er\"},\"diameter_m\":{\"type\":\"number\"},\"wax_C\":{\"type\":\"number\"},\"hydrate_C\":{\"type\":\"number\"},\"kv\":{\"type\":\"number\"},\"opening_percent\":{\"type\":\"number"
              + "\"},\"productivityIndex_kg_s_bar\":{\"type\":\"number\"},\"model\":{\"enum\":[\"SIMPLIFIED\",\"BEGGS_BRILL\","
              + "\"HAGEDORN_BROWN\",\"GRAY\",\"MUKHERJEE_BRILL\",\"VFP_TABLE\"],\"description\":\"Tubing lift model. SIMPLIFIED is "
              + "the default and has no slip between gas and liquid, so select another for oil or wet gas\"},"
              + "\"inclination_deg\":{\"type\":\"number\",\"description\":\"Tubing angle from horizontal; 90 (default) is vertical\"},"
              + "\"vfpTable\":{\"type\":\"string\",\"description\":\"Eclipse VFPPROD text, with model VFP_TABLE\"},"
              + "\"gasLiftRate_kg_hr\":{\"type\":\"number\",\"description\":\"Tubing lift gas; needs a correlation model\"},"
              + "\"gasLiftRate_Sm3_day\":{\"type\":\"number\",\"description\":\"Lift gas at 15 C and 1.01325 bara, instead of kg/hr\"},"
              + "\"gasLiftDepth_m\":{\"type\":\"number\",\"description\":\"Injection depth along the tubing from the wellhead\"},"
              + "\"from\":{\"type\":\"string\"},\"to\":{\"type\":\"str"
              + "ing\"}}},\"minItems\":1},\"exportArrivals\":{\"type\":\"boolean\"},\"settings\":{\"type\":\"object\",\"required\":[],\"properties\":{\"thermal\":{\"ty"
              + "pe\":\"boolean\"},\"compositional\":{\"type\":\"boolean\"},\"maxIterations\":{\"type\":\"integer\",\"minimum"
              + "\":1},\"timeout_ms\":{\"type\":\"integer\",\"minimum\":1},\"tolerance_Pa\":{\"type\":\"number\"},"
              + "\"couplingFlowTolerance_kg_s\":{\"type\":\"number\",\"exclusiveMinimum\":0},"
              + "\"couplingPressureTolerance_Pa\":{\"type\":\"number\",\"exclusiveMinimum\":0},"
              + "\"couplingMaxIterations\":{\"type\":\"integer\",\"minimum\":1}}}}}"
          : "{\"type\":\"object\",\"required\":[\"status\"],\"properties\":{\"status\":{\"type\":\"string\"},\"converged\":"
              + "{\"type\":\"boolean\"},\"iterations\":{\"type\":\"number\"},\"maxResidual_Pa\":{\"type\":\"number\"},\"totalW"
              + "ellRate_kg_s\":{\"type\":\"number\"},\"nodes\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"required\":"
              + "[\"name\"],\"properties\":{\"name\":{\"type\":\"string\"},\"pressure_bara\":{\"type\":\"number\"},\"temperatu"
              + "re_C\":{\"type\":\"number\"}}},\"minItems\":1},\"elements\":{\"type\":\"array\",\"items\":{\"type\":\"object\","
              + "\"required\":[\"name\"],\"properties\":{\"name\":{\"type\":\"string\"},\"flow_kg_s\":{\"type\":\"number\"},\"ve"
              + "locity_m_s\":{\"type\":\"number\"}}},\"minItems\":1}}}";
    } else if ("run_reservoir".equals(toolName)) {
      return "input".equals(schemaType) ? reservoirInputSchema() : genericToolOutputSchema(toolName);
    } else if ("run_field_economics".equals(toolName)) {
      return "input".equals(schemaType) ? fieldEconomicsInputSchema() : genericToolOutputSchema(toolName);
    } else if ("run_dynamic".equals(toolName)) {
      return "input".equals(schemaType) ? dynamicInputSchema() : dynamicOutputSchema();
    } else if ("run_bioprocess".equals(toolName)) {
      return "input".equals(schemaType) ? bioprocessInputSchema() : genericToolOutputSchema(toolName);
    } else if ("size_equipment".equals(toolName)) {
      return "input".equals(schemaType) ? equipmentSizingInputSchema() : equipmentSizingOutputSchema();
    } else if ("compare_processes".equals(toolName)) {
      return "input".equals(schemaType) ? comparisonInputSchema() : genericToolOutputSchema(toolName);
    } else if ("manage_session".equals(toolName)) {
      return "input".equals(schemaType) ? sessionInputSchema() : genericToolOutputSchema(toolName);
    } else if ("visualize".equals(toolName)) {
      return "input".equals(schemaType) ? visualizationInputSchema() : genericToolOutputSchema(toolName);
    } else if ("run_hazop".equals(toolName)) {
      return "input".equals(schemaType) ? hazopInputSchema() : hazopOutputSchema();
    } else if ("run_barrier_register".equals(toolName)) {
      return "input".equals(schemaType) ? barrierRegisterInputSchema() : barrierRegisterOutputSchema();
    } else if ("run_safety_system_performance".equals(toolName)) {
      return "input".equals(schemaType) ? safetySystemPerformanceInputSchema() : safetySystemPerformanceOutputSchema();
    } else if ("run_relief".equals(toolName)) {
      return "input".equals(schemaType) ? reliefInputSchema() : genericToolOutputSchema(toolName);
    } else if ("run_flare_network".equals(toolName)) {
      return "input".equals(schemaType) ? flareNetworkInputSchema() : genericToolOutputSchema(toolName);
    } else if ("run_lopa".equals(toolName)) {
      return "input".equals(schemaType) ? lopaInputSchema() : genericToolOutputSchema(toolName);
    } else if ("run_sil".equals(toolName)) {
      return "input".equals(schemaType) ? silInputSchema() : genericToolOutputSchema(toolName);
    } else if ("run_risk_matrix".equals(toolName)) {
      return "input".equals(schemaType) ? riskMatrixInputSchema() : genericToolOutputSchema(toolName);
    } else if ("run_chemistry".equals(toolName)) {
      return "input".equals(schemaType) ? chemistryInputSchema() : genericToolOutputSchema(toolName);
    } else if ("generate_report".equals(toolName)) {
      return "input".equals(schemaType) ? reportInputSchema() : genericToolOutputSchema(toolName);
    } else if ("design_utilities".equals(toolName)) {
      return "input".equals(schemaType) ? utilityDesignInputSchema() : genericToolOutputSchema(toolName);
    } else if ("run_hazop_scenario".equals(toolName)) {
      return "input".equals(schemaType) ? hazopScenarioInputSchema() : genericToolOutputSchema(toolName);
    } else if ("cross_validate_models".equals(toolName)) {
      return "input".equals(schemaType) ? crossValidationInputSchema() : genericToolOutputSchema(toolName);
    } else if ("run_parametric_study".equals(toolName)) {
      return "input".equals(schemaType) ? parametricStudyInputSchema() : genericToolOutputSchema(toolName);
    }
    if (getToolNames().contains(toolName)) {
      return "input".equals(schemaType) ? genericToolInputSchema(toolName) : genericToolOutputSchema(toolName);
    }
    return null;
  }

  /**
   * Returns the JSON Schema for the comparison of thermodynamic models.
   *
   * @return JSON Schema string
   */
  private static String crossValidationInputSchema() {
    Map<String, Object> models = stringArraySchema("Two to ten models, such as SRK, PR, CPA and GERG2008");
    models.put("minItems", 2);
    models.put("maxItems", 10);
    Map<String, Object> variableFields = new LinkedHashMap<String, Object>();
    variableFields.put("address", stringProp("Address of the value, such as HP Sep.gasOutStream.temperature"));
    variableFields.put("unit", stringProp("Unit of the value, such as C, bara or kW"));
    Map<String, Object> variable = objectProp("Value to compare");
    variable.put("properties", variableFields);
    variable.put("required", Collections.singletonList("address"));
    Map<String, Object> variables = typedArraySchema("Values to compare, each address once");
    variables.put("items", variable);

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("baseProcess", objectProp("Process definition in the format of runProcess, not from an E300 file"));
    properties.put("models", models);
    properties.put("compareVariables", variables);
    properties.put("tolerances",
        objectProp("Largest accepted difference by property name, and default. Temperature in K, others in percent"));
    properties.put("mixingRules",
        objectProp("Optional mixing rule by model name, when the standard one is not wanted"));
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "CrossValidationInput");
    schema.put("description", "Input for crossValidateModels, sent as crossValidationJson");
    schema.put("type", "object");
    schema.put("properties", properties);
    schema.put("required", Arrays.asList("baseProcess", "models"));
    return GSON.toJson(schema);
  }

  /**
   * Returns the JSON Schema for the report generator.
   *
   * @return JSON Schema string
   */
  private static String reportInputSchema() {
    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    properties.put("reportType", enumProp("Report type", Arrays.asList("process_summary", "pvt_study",
        "parametric_sweep", "flow_assurance", "equipment_design", "custom")));
    properties.put("title", stringProp("Report title"));
    properties.put("author", stringProp("Author"));
    properties.put("data", objectProp("The whole reply of a NeqSim tool such as runProcess, runPVT, runFlash, "
        + "runPipeline or runFlowAssurance, or an object with result names and values. A failed reply is refused"));
    properties.put("inputs", objectProp("Optional input names and values for the basis section"));
    properties.put("units", objectProp("Optional units by field name, or by path such as well.pressure. They win over "
        + "the unit at the end of a field name such as temperature_K, pressure_bara or flow_kg_s. A quantity without "
        + "any unit is reported as not stated, with a warning"));
    properties.put("conclusions", stringProp("Optional conclusions of the author. None are made up"));
    properties.put("includeValidation", boolProp("Add checks of the results, default true"));
    properties.put("includeChartData", boolProp("Add lists of numbers for charts, default true"));
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", "ReportInput");
    schema.put("description", "Input for generateReport, sent as reportJson");
    schema.put("type", "object");
    schema.put("properties", properties);
    schema.put("required", Arrays.asList("data"));
    return GSON.toJson(schema);
  }

  /**
   * Explains why {@link #getSchema(String, String)} found nothing, with values that do exist.
   *
   * @param toolName tool name from the user, may be null
   * @param schemaType schema type from the user, may be null
   * @return message for the user
   */
  public static String notFoundMessage(String toolName, String schemaType) {
    String message = "Schema not found: " + toolName + "/" + schemaType + ". ";
    return getSchema(toolName, "input") != null ? message + "Use schemaType input or output"
        : message + "The closest tool names are " + String.join(", ", ToolExamples.closest(toolName));
  }

  /**
   * Reports whether a tool has a hand-written input schema that mirrors its runner, as opposed to the generic
   * placeholder returned for orchestration tools.
   *
   * <p>
   * Every calculation tool (name starting with {@code run_}, plus {@code size_equipment}, {@code design_utilities} and
   * {@code calculate_standard}) is expected to return {@code true}; {@code SchemaCatalogTest} enforces this so a new
   * runner cannot ship without a discoverable input contract.
   * </p>
   *
   * @param toolName snake_case tool name
   * @return true when {@link #getSchema(String, String)} returns a tool-specific input schema
   */
  public static boolean hasDetailedInputSchema(String toolName) {
    String schema = getSchema(toolName, "input");
    return schema != null && !schema.contains("\"Generic input object for ");
  }

  /**
   * Maps an MCP tool name to the catalog key: {@code runRelief}, {@code run-relief} and {@code run_relief} all resolve
   * to {@code run_relief}. Two tools have another catalog name: {@code searchComponents} is {@code list_components} and
   * {@code generateVisualization} is {@code visualize}. Other names already in snake_case are returned unchanged.
   *
   * @param toolName tool name in any of the accepted spellings, may be null
   * @return snake_case catalog key, or null when the input is null
   */
  public static String normalizeToolName(String toolName) {
    if (toolName == null) {
      return null;
    }
    String trimmed = toolName.trim();
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < trimmed.length(); i++) {
      char ch = trimmed.charAt(i);
      if (ch == '-') {
        sb.append('_');
      } else if (Character.isUpperCase(ch)) {
        if (i > 0 && trimmed.charAt(i - 1) != '_' && !Character.isUpperCase(trimmed.charAt(i - 1))) {
          sb.append('_');
        }
        sb.append(Character.toLowerCase(ch));
      } else {
        sb.append(ch);
      }
    }
    String name = sb.toString();
    if ("search_components".equals(name)) {
      return "list_components";
    }
    return "generate_visualization".equals(name) ? "visualize" : name;
  }

  /**
   * Returns a full catalog listing of all available schemas as JSON.
   *
   * @return JSON string listing all schemas
   */
  public static String getCatalogJson() {
    Map<String, Object> catalog = new LinkedHashMap<String, Object>();
    for (String tool : getToolNames()) {
      Map<String, String> schemas = new LinkedHashMap<String, String>();
      schemas.put("inputSchemaUri", "neqsim://schemas/" + tool + "/input");
      schemas.put("outputSchemaUri", "neqsim://schemas/" + tool + "/output");
      catalog.put(tool, schemas);
    }
    return GSON.toJson(catalog);
  }

  // ========== Helpers ==========

  /**
   * Adds shared MCP response-envelope properties to an output schema.
   *
   * @param properties mutable schema properties map
   */
  private static void addStandardOutputProperties(Map<String, Object> properties) {
    properties.put("apiVersion", stringProp("MCP response contract version"));
    properties.put("tool", stringProp("MCP tool name that produced the response"));
    properties.put("data", objectProp("Canonical result payload; legacy top-level fields remain"));
    properties.put("provenance",
        objectProp("Calculation provenance including model, convergence, trust level, and limitations"));
    properties.put("validation", objectProp("Validation status, phase, issues, and remediation"));
    properties.put("qualityGate", objectProp("Machine-readable result quality gate"));

    Map<String, Object> warnings = new LinkedHashMap<String, Object>();
    warnings.put("type", "array");
    Map<String, Object> warningItems = new LinkedHashMap<String, Object>();
    warningItems.put("type", "string");
    warnings.put("items", warningItems);
    warnings.put("description", "Non-fatal warnings and applicability notes");
    properties.put("warnings", warnings);
  }

  /**
   * Creates a generic JSON Schema for tools whose detailed output structure is tool-specific.
   *
   * @param toolName the schema-backed MCP tool name
   * @return JSON Schema string for a standard JSON object response
   */
  private static String genericToolOutputSchema(String toolName) {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", toSchemaTitle(toolName) + "Output");
    schema.put("description", "Generic output object for " + toolName
        + ". Tool-specific fields are documented in the capability map and examples.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    addStandardOutputProperties(properties);
    properties.put("status",
        enumProp("Result status",
            "run_flow_assurance".equals(toolName) ? Arrays.asList("success", "ok", "partial", "error")
                : Arrays.asList("success", "ok", "error")));
    properties.put("message", stringProp("Human-readable status or error message"));
    properties.put("errors", typedArraySchema("Tool-specific error details"));
    if ("visualize".equals(toolName)) {
      properties.put("chartData", objectProp("SVG chart data: kind xy or category, title, axis/value labels, "
          + "series with x/y arrays and null gaps, points and limits, or category labels and numeric values"));
      properties.put("chartProvenance", objectProp(
          "Origin of plotted values and renderer NeqSim version; " + "calculationModel only for calculated charts"));
    }
    schema.put("properties", properties);
    return GSON.toJson(schema);
  }

  /**
   * Creates a generic JSON Schema for tools whose detailed input structure is server-specific.
   *
   * @param toolName the schema-backed MCP tool name
   * @return JSON Schema string for a standard JSON object input
   */
  private static String genericToolInputSchema(String toolName) {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.put("title", toSchemaTitle(toolName) + "Input");
    schema.put("description",
        "Generic input object for " + toolName
            + ". Tool-specific examples, required fields, units, and setup templates are documented "
            + "in getCapabilities.");
    schema.put("type", "object");

    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    if ("characterize_fluid".equals(toolName)) {
      properties.put("reportJson",
          objectProp("componentsMolPct, plus, optional tbp, temperatureC, groups (1 to 40), eos, optional lab and fit. "
              + "Unknown fields are refused"));
      schema.put("required", Arrays.asList("reportJson"));
      schema.put("properties", properties);
      return GSON.toJson(schema);
    }
    if ("run_optimization".equals(toolName) || "check_product_specs".equals(toolName)) {
      schema.put("description", "Single-area product checks or bounded Cartesian optimization, at most 256 trials");
      Map<String, Object> study = objectProp("Supply constraints for product checks or objective terms for a grid");
      Map<String, Object> fields = new LinkedHashMap<>();
      fields.put("model", objectProp("Single-area fluid and process definition"));
      fields.put("utilities", objectProp("Prices keyed by objective priceKey, currency and cost basis"));
      fields.put("algorithm", stringProp("grid"));
      Map<String, Object> specification = objectProp("Published limits that are added to constraints");
      Map<String, Object> specificationFields = new LinkedHashMap<>();
      specificationFields
          .put("set",
              enumProp(
                  "easeeGasH: Wobbe index, CO2 and dew points for European pipeline gas. "
                      + "northDakotaCrude: vapour pressure of crude oil",
                  Arrays.asList("easeeGasH", "northDakotaCrude")));
      specificationFields.put("path", stringProp("Unit with the product"));
      specificationFields.put("outletIndex", intProp("Zero-based outlet index"));
      specificationFields.put("leaveOut", typedArraySchema("Methods in the set that are not checked"));
      specification.put("properties", specificationFields);
      specification.put("additionalProperties", false);
      specification.put("required", Arrays.asList("set", "path"));
      fields.put("specification", specification);
      fields.put("name", stringProp("Optional label"));
      fields.put("description", stringProp("Optional note"));
      for (String key : Arrays.asList("variables", "constraints", "objective")) {
        Map<String, Object> collection = new LinkedHashMap<>();
        collection.put("type", "array");
        Map<String, Object> item = objectProp("Study " + key);
        item.put("additionalProperties", false);
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("path", stringProp("Equipment or automation property path"));
        spec.put("name", stringProp("Optional label"));
        spec.put("description", stringProp("Optional note"));
        if (!"objective".equals(key)) {
          spec.put("min", numberProp("Lower limit, in unit if given"));
          spec.put("max", numberProp("Upper limit, in unit if given"));
        }
        if ("variables".equals(key)) {
          spec.put("points", intProp("Grid points from 2 to 256"));
          spec.put("unit", stringProp("Optional check, must be the unit of the model setting"));
          item.put("required", Arrays.asList("path", "min", "max", "points"));
        } else {
          spec.put("method",
              stringProp("Compressor: shaftKW, pressureRatio, dischargeC. Heater or cooler: dutyKW. "
                  + "Column: reboilerKW. Outlet stream: flowKgHr, TVP37_8Bara, VPCR4_37_8Bara, CCT_C, CCB_bara, "
                  + "ISO6976_WI_MJ_m3_0_15, CO2_molPct, HCdew_C, waterDew_C"));
          spec.put("unit", stringProp("Unit of limits and value. Required without method, default is the method unit"));
          spec.put("outletIndex", intProp("Zero-based outlet index"));
          spec.put("pressureBara", numberProp("Pressure for HCdew_C and waterDew_C"));
          item.put("required", Arrays.asList("path"));
        }
        if ("constraints".equals(key)) {
          Map<String, Object> readOnly = new LinkedHashMap<>();
          readOnly.put("type", "boolean");
          readOnly.put("description", "Set true to read a value without a limit. Otherwise min or max is required");
          spec.put("readOnly", readOnly);
          item.put("anyOf", Arrays.asList(requiredSchema("min"), requiredSchema("max"), requiredSchema("readOnly")));
        }
        if ("objective".equals(key)) {
          spec.put("weight", numberProp("Multiplier for minimization"));
          spec.put("priceKey", stringProp("Utility price instead of weight"));
        }
        item.put("properties", spec);
        collection.put("items", item);
        fields.put(key, collection);
      }
      study.put("properties", fields);
      study.put("additionalProperties", false);
      study.put("required", Arrays.asList("model"));
      properties.put("studyJson", study);
      schema.put("required", Arrays.asList("studyJson"));
      schema.put("properties", properties);
      return GSON.toJson(schema);
    }
    properties.put("action", stringProp("Optional action selector for multi-mode tools"));
    properties.put("inputJson", stringProp("Serialized JSON payload accepted by string-based tools"));
    properties.put("processJson", objectProp("Process JSON definition when the tool operates on a model"));
    properties.put("arguments", objectProp("Tool-specific argument object"));
    properties.put("options", objectProp("Optional execution, validation, or reporting options"));
    properties.put("unitSystem", stringProp("Preferred unit system or unit profile"));
    schema.put("properties", properties);
    return GSON.toJson(schema);
  }

  /**
   * Converts a snake_case tool name to a compact schema title prefix.
   *
   * @param toolName the snake_case tool name
   * @return title-cased schema prefix without separators
   */
  private static String toSchemaTitle(String toolName) {
    StringBuilder builder = new StringBuilder();
    boolean upperNext = true;
    for (int i = 0; i < toolName.length(); i++) {
      char ch = toolName.charAt(i);
      if (ch == '_' || ch == '-') {
        upperNext = true;
      } else if (upperNext) {
        builder.append(Character.toUpperCase(ch));
        upperNext = false;
      } else {
        builder.append(ch);
      }
    }
    return builder.toString();
  }

  /**
   * Creates a ValueWithUnit JSON Schema fragment (oneOf: number or object).
   *
   * @param description the field description
   * @param unitDescription the unit field description
   * @param allowedUnits the allowed unit values
   * @param defaultUnit the default unit
   * @return the schema map
   */
  private static Map<String, Object> valueWithUnitSchema(String description, String unitDescription,
      List<String> allowedUnits, String defaultUnit) {
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("description", description + " (bare number uses " + defaultUnit + ")");

    List<Object> oneOf = new java.util.ArrayList<Object>();

    // Option 1: bare number
    Map<String, Object> bareNumber = new LinkedHashMap<String, Object>();
    bareNumber.put("type", "number");
    oneOf.add(bareNumber);

    // Option 2: object with value and unit
    Map<String, Object> withUnit = new LinkedHashMap<String, Object>();
    withUnit.put("type", "object");
    Map<String, Object> unitProps = new LinkedHashMap<String, Object>();
    Map<String, Object> valueProp = new LinkedHashMap<String, Object>();
    valueProp.put("type", "number");
    unitProps.put("value", valueProp);
    Map<String, Object> unitProp = new LinkedHashMap<String, Object>();
    unitProp.put("type", "string");
    unitProp.put("description", unitDescription);
    unitProp.put("enum", allowedUnits);
    unitProp.put("default", defaultUnit);
    unitProps.put("unit", unitProp);
    withUnit.put("properties", unitProps);
    withUnit.put("required", Collections.singletonList("value"));
    oneOf.add(withUnit);

    schema.put("oneOf", oneOf);
    return schema;
  }

  /**
   * Creates a simple string property schema.
   *
   * @param description the property description
   * @return the schema map
   */
  private static Map<String, Object> stringProp(String description) {
    Map<String, Object> prop = new LinkedHashMap<String, Object>();
    prop.put("type", "string");
    prop.put("description", description);
    return prop;
  }

  /**
   * Creates a simple integer property schema.
   *
   * @param description the property description
   * @return the schema map
   */
  private static Map<String, Object> intProp(String description) {
    Map<String, Object> prop = new LinkedHashMap<String, Object>();
    prop.put("type", "integer");
    prop.put("description", description);
    return prop;
  }

  /**
   * Creates a simple number property schema.
   *
   * @param description the property description
   * @return the schema map
   */
  private static Map<String, Object> numberProp(String description) {
    Map<String, Object> prop = new LinkedHashMap<String, Object>();
    prop.put("type", "number");
    prop.put("description", description);
    return prop;
  }

  /**
   * Creates a simple boolean property schema.
   *
   * @param description the property description
   * @return the schema map
   */
  private static Map<String, Object> boolProp(String description) {
    Map<String, Object> prop = new LinkedHashMap<String, Object>();
    prop.put("type", "boolean");
    prop.put("description", description);
    return prop;
  }

  /**
   * Creates an enum string property schema.
   *
   * @param description the property description
   * @param values the enum values
   * @return the schema map
   */
  private static Map<String, Object> enumProp(String description, List<String> values) {
    Map<String, Object> prop = new LinkedHashMap<String, Object>();
    prop.put("type", "string");
    prop.put("description", description);
    prop.put("enum", values);
    return prop;
  }

  /**
   * Creates a generic object property schema.
   *
   * @param description the property description
   * @return the schema map
   */
  private static Map<String, Object> objectProp(String description) {
    Map<String, Object> prop = new LinkedHashMap<String, Object>();
    prop.put("type", "object");
    prop.put("description", description);
    return prop;
  }

  /**
   * Creates an object property with named fields.
   *
   * @param description the property description
   * @param properties schemas of the fields
   * @return the schema map
   */
  private static Map<String, Object> objectProp(String description, Map<String, Object> properties) {
    Map<String, Object> prop = objectProp(description);
    prop.put("properties", properties);
    return prop;
  }

  /**
   * Creates an array of objects with named fields.
   *
   * @param description the property description
   * @param itemProperties schemas of the fields of an item
   * @return the schema map
   */
  private static Map<String, Object> objectArraySchema(String description, Map<String, Object> itemProperties) {
    Map<String, Object> array = typedArraySchema(description);
    Map<String, Object> item = new LinkedHashMap<String, Object>();
    item.put("type", "object");
    item.put("properties", itemProperties);
    array.put("items", item);
    return array;
  }

  /**
   * Creates a generic array of object schema.
   *
   * @param description the array description
   * @return the schema map
   */
  private static Map<String, Object> typedArraySchema(String description) {
    Map<String, Object> array = new LinkedHashMap<String, Object>();
    array.put("type", "array");
    array.put("description", description);
    Map<String, Object> item = new LinkedHashMap<String, Object>();
    item.put("type", "object");
    array.put("items", item);
    return array;
  }

  /**
   * Creates the schema of an array of objects with named fields.
   *
   * @param description the array description
   * @param fields schema of each field by name
   * @return the schema map
   */
  private static Map<String, Object> recordArraySchema(String description, Map<String, Object> fields) {
    Map<String, Object> array = typedArraySchema(description);
    Map<String, Object> item = new LinkedHashMap<String, Object>();
    item.put("type", "object");
    item.put("properties", fields);
    array.put("items", item);
    return array;
  }

  /**
   * Creates a string-array property schema.
   *
   * @param description the array description
   * @return the schema map
   */
  private static Map<String, Object> stringArraySchema(String description) {
    Map<String, Object> array = new LinkedHashMap<String, Object>();
    array.put("type", "array");
    array.put("description", description);
    Map<String, Object> item = new LinkedHashMap<String, Object>();
    item.put("type", "string");
    array.put("items", item);
    return array;
  }

  /**
   * Creates a number-array property schema.
   *
   * @param description the array description
   * @return the schema map
   */
  private static Map<String, Object> numberArraySchema(String description) {
    Map<String, Object> array = new LinkedHashMap<String, Object>();
    array.put("type", "array");
    array.put("description", description);
    Map<String, Object> item = new LinkedHashMap<String, Object>();
    item.put("type", "number");
    array.put("items", item);
    return array;
  }

  /**
   * Creates an array schema whose elements may be any JSON value.
   *
   * @param description the array description
   * @return the schema map
   */
  private static Map<String, Object> untypedArraySchema(String description) {
    Map<String, Object> array = new LinkedHashMap<String, Object>();
    array.put("type", "array");
    array.put("description", description);
    array.put("items", new LinkedHashMap<String, Object>());
    return array;
  }

  /**
   * Creates an action-dependent required-field rule.
   *
   * @param action action value that activates the rule
   * @param fields fields required for the action
   * @return the conditional schema map
   */
  private static Map<String, Object> conditionalRequiredSchema(String action, String... fields) {
    return selectorRequiredSchema("action", action, fields);
  }

  /**
   * Creates a selector-dependent required-field rule for tools whose mode field is not named {@code action}.
   *
   * @param selectorField name of the mode-selecting field, e.g. {@code case}
   * @param selectorValue selector value that activates the rule
   * @param fields fields required for that selector value
   * @return the conditional schema map
   */
  private static Map<String, Object> selectorRequiredSchema(String selectorField, String selectorValue,
      String... fields) {
    Map<String, Object> condition = new LinkedHashMap<String, Object>();
    Map<String, Object> selectorSchema = new LinkedHashMap<String, Object>();
    selectorSchema.put("const", selectorValue);
    Map<String, Object> conditionProperties = new LinkedHashMap<String, Object>();
    conditionProperties.put(selectorField, selectorSchema);
    condition.put("properties", conditionProperties);
    condition.put("required", Collections.singletonList(selectorField));

    Map<String, Object> rule = new LinkedHashMap<String, Object>();
    rule.put("if", condition);
    rule.put("then", requiredSchema(fields));
    return rule;
  }

  /**
   * Creates a minimal JSON Schema required-field alternative.
   *
   * @param fields field names that must be present
   * @return the schema map
   */
  private static Map<String, Object> requiredSchema(String... fields) {
    Map<String, Object> required = new LinkedHashMap<String, Object>();
    required.put("required", Arrays.asList(fields));
    return required;
  }
}

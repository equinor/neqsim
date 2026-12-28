package neqsim.mcp.runners;

import java.util.List;
import java.util.Map;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Explicit transport selections shared by flash and property-table tools.
 *
 * @param viscosity requested viscosity model or null for the phase default
 * @param conductivity requested conductivity model or null for the phase default
 * @author NeqSim
 * @version 1.0
 */
public record TransportModels(String viscosity, String conductivity) {
  /** Viscosity selections exposed to MCP. */
  public static final List<String> VISCOSITY_MODELS = List.of("PFCT", "PFCT-Heavy-Oil", "LBC", "friction theory",
      "Muzny", "Muzny_mod", "CO2Model");

  /** Conductivity selections exposed to MCP. */
  public static final List<String> CONDUCTIVITY_MODELS = List.of("PFCT", "Chung", "Chung-dense", "friction theory",
      "CO2Model", "WaterModel", "H2Model");

  private static final Map<String, String> PURE_VISCOSITY = Map.of("Muzny", "hydrogen", "Muzny_mod", "hydrogen",
      "CO2Model", "CO2");

  private static final Map<String, String> PURE_CONDUCTIVITY = Map.of("CO2Model", "CO2", "H2Model", "hydrogen",
      "WaterModel", "water");

  /**
   * Parses optional case-sensitive model names before starting a calculation.
   *
   * @param input tool input
   * @return requested models
   */
  static TransportModels parse(JsonObject input) {
    return new TransportModels(selection(input, "viscosityModel", VISCOSITY_MODELS),
        selection(input, "conductivityModel", CONDUCTIVITY_MODELS));
  }

  /**
   * Reads and validates one model selection.
   *
   * @param input tool input
   * @param field input field
   * @param supported allowed names
   * @return requested name, or null if omitted
   * @throws IllegalArgumentException if the value is present and is not a supported name
   */
  private static String selection(JsonObject input, String field, List<String> supported) {
    JsonElement value = input.get(field);
    if (value == null) {
      return null;
    }
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
        || !supported.contains(value.getAsString())) {
      throw new IllegalArgumentException(field + " must be one of " + supported);
    }
    return value.getAsString();
  }

  /**
   * Applies models to active phases after the flash and default property initialization. Targeted initialization
   * propagates calculation errors for explicit selections.
   *
   * @param fluid initialized fluid
   * @throws IllegalArgumentException if an explicit model cannot be applied to a phase
   */
  void apply(SystemInterface fluid) {
    if (viscosity == null && conductivity == null) {
      return;
    }
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      PhaseInterface phase = fluid.getPhase(i);
      PhysicalProperties properties = phase.getPhysicalProperties();
      if (viscosity != null) {
        requirePurePhase(phase, viscosity, PURE_VISCOSITY.get(viscosity));
        properties.setViscosityModel(viscosity);
        phase.initPhysicalProperties(PhysicalPropertyType.DYNAMIC_VISCOSITY);
      }
      if (conductivity != null) {
        requirePurePhase(phase, conductivity, PURE_CONDUCTIVITY.get(conductivity));
        properties.setConductivityModel(conductivity);
        phase.initPhysicalProperties(PhysicalPropertyType.THERMAL_CONDUCTIVITY);
      }
    }
  }

  /**
   * Checks the component restrictions of a pure-fluid correlation.
   *
   * @param phase flashed phase
   * @param model requested model
   * @param component required pure component, or null for an unrestricted model
   * @throws IllegalArgumentException if this phase cannot use the selected correlation
   */
  private static void requirePurePhase(PhaseInterface phase, String model, String component) {
    if (component != null
        && (phase.getNumberOfComponents() != 1 || !component.equalsIgnoreCase(phase.getComponent(0).getName()))) {
      throw new IllegalArgumentException(model + " supports pure " + component + " only");
    }
  }

  /**
   * Describes the actual per-phase methods and collects distinct applicability warnings.
   *
   * @param fluid initialized fluid with the selected transport methods
   * @param warnings warnings from this flash or property sweep
   * @return phase-indexed model descriptions
   */
  JsonArray describe(SystemInterface fluid, List<String> warnings) {
    JsonArray models = new JsonArray();
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      PhaseInterface phase = fluid.getPhase(i);
      PhysicalProperties properties = phase.getPhysicalProperties();
      JsonObject entry = new JsonObject();
      entry.addProperty("phaseIndex", i);
      entry.addProperty("phase", phase.getPhaseTypeName());
      entry.addProperty("viscosityModel",
          viscosity == null ? properties.getViscosityModel().getClass().getSimpleName() : viscosity);
      entry.addProperty("conductivityModel",
          conductivity == null ? properties.getConductivityModel().getClass().getSimpleName() : conductivity);
      models.add(entry);
      addWarning(warnings, properties.getViscosityModelWarning());
      addWarning(warnings, properties.getConductivityModelWarning());
    }
    return models;
  }

  /**
   * Adds a model warning at most once per calculation.
   *
   * @param warnings accumulated warnings
   * @param warning warning text or an empty string
   */
  private static void addWarning(List<String> warnings, String warning) {
    if (!warning.isEmpty() && !warnings.contains(warning)) {
      warnings.add(warning);
    }
  }
}

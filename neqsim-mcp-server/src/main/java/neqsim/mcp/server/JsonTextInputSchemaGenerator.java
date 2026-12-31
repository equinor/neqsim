package neqsim.mcp.server;

import java.util.Map;
import io.quarkiverse.mcp.server.GlobalInputSchemaGenerator;
import io.quarkiverse.mcp.server.InputSchemaGenerator;
import io.quarkiverse.mcp.server.ToolManager;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import neqsim.mcp.runners.TransportModels;

/**
 * Adds the native JSON form of documented JSON-text arguments to the framework's input schema.
 *
 * @author NeqSim
 * @version 1.0
 */
@ApplicationScoped
public class JsonTextInputSchemaGenerator implements InputSchemaGenerator<Map<String, Object>> {

  /** Framework schema generator whose result is widened for JSON-text arguments. */
  @Inject
  GlobalInputSchemaGenerator frameworkSchemas;

  /**
   * Creates a schema generator for dependency injection.
   */
  public JsonTextInputSchemaGenerator() {
  }

  /**
   * Widens JSON-text properties while preserving framework-generated metadata and scalar schemas.
   *
   * @param tool tool metadata
   * @return the transport schema for the tool
   */
  @Override
  public Map<String, Object> generate(ToolManager.ToolInfo tool) {
    JsonObject schema = new JsonObject(frameworkSchemas.generate(tool).asJson());
    JsonObject properties = schema.getJsonObject("properties");
    for (ToolManager.ToolArgument argument : tool.arguments()) {
      if ("viscosityModel".equals(argument.name())) {
        properties.getJsonObject(argument.name()).put("enum", TransportModels.VISCOSITY_MODELS);
      } else if ("conductivityModel".equals(argument.name())) {
        properties.getJsonObject(argument.name()).put("enum", TransportModels.CONDUCTIVITY_MODELS);
      }
      String shape = structuredType(argument);
      if (shape != null) {
        JsonObject property = properties.getJsonObject(argument.name());
        JsonArray types = new JsonArray().add(shape).add("string");
        if (isFlashSpecification(argument.name())) {
          types.add("number");
          property.put("properties", new JsonObject().put("value", new JsonObject().put("type", "number")).put("unit",
              new JsonObject().put("type", "string")));
          property.put("required", new JsonArray().add("value"));
        }
        property.put("type", types);
        if ("array".equals(shape)) {
          String itemType = "readbacks".equals(argument.name()) ? "string" : "object";
          property.put("items", new JsonObject().put("type", itemType));
        }
      }
    }
    return schema.getMap();
  }

  /**
   * Identifies flash targets that accept a bare number in the default unit.
   *
   * @param name argument name
   * @return whether the argument accepts a numeric target
   */
  static boolean isFlashSpecification(String name) {
    return "enthalpy".equals(name) || "entropy".equals(name) || "volume".equals(name);
  }

  /**
   * Identifies a JSON-text argument and the native shape accepted by its runner.
   *
   * @param argument declared tool parameter
   * @return the JSON Schema type, or null for ordinary parameters
   */
  static String structuredType(ToolManager.ToolArgument argument) {
    if (!String.class.equals(argument.type())) {
      return null;
    }
    String name = argument.name();
    if ("cases".equals(name) || "trials".equals(name) || "readbacks".equals(name)) {
      return "array";
    }
    if (isFlashSpecification(name) || "components".equals(name) || name.endsWith("Json") || "stateJson1".equals(name)
        || "stateJson2".equals(name)) {
      return "object";
    }
    return null;
  }
}

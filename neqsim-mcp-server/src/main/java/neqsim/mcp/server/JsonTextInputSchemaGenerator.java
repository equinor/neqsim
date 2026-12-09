package neqsim.mcp.server;

import java.util.Map;
import io.quarkiverse.mcp.server.GlobalInputSchemaGenerator;
import io.quarkiverse.mcp.server.InputSchemaGenerator;
import io.quarkiverse.mcp.server.ToolManager;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Adds the native JSON form of documented JSON-text arguments to the framework's input schema.
 *
 * @author NeqSim
 * @version 1.0
 */
@ApplicationScoped
public class JsonTextInputSchemaGenerator implements InputSchemaGenerator<Map<String, Object>> {

  @Inject
  GlobalInputSchemaGenerator frameworkSchemas;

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
      String shape = structuredType(argument);
      if (shape != null) {
        JsonObject property = properties.getJsonObject(argument.name());
        property.put("type", new JsonArray().add(shape).add("string"));
        if ("array".equals(shape)) {
          String itemType = "readbacks".equals(argument.name()) ? "string" : "object";
          property.put("items", new JsonObject().put("type", itemType));
        }
      }
    }
    return schema.getMap();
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
    if ("components".equals(name) || name.endsWith("Json") || "stateJson1".equals(name)
        || "stateJson2".equals(name)) {
      return "object";
    }
    return null;
  }
}

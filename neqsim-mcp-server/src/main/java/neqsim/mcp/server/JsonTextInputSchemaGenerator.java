package neqsim.mcp.server;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import io.quarkiverse.mcp.server.InputSchemaGenerator;
import io.quarkiverse.mcp.server.ToolManager;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Generates tool input schemas that advertise the structured form of JSON-text parameters.
 *
 * <p>
 * Parameters that carry JSON, such as {@code components}, {@code processJson} or {@code cases},
 * are declared as Java {@code String}. The framework's default generator therefore advertises
 * them as {@code "type": "string"}, and a client that validates arguments against the schema
 * rejects the object or array form before {@link JsonArgumentGuardrail} can convert it. This
 * generator advertises those parameters as an object, an array or a string, and maps every other
 * parameter from its Java type as the default generator does.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
@ApplicationScoped
public class JsonTextInputSchemaGenerator implements InputSchemaGenerator<Map<String, Object>> {

  /** String parameters without a {@code Json} suffix that still carry JSON text. */
  static final Set<String> JSON_TEXT_NAMES = Collections
      .unmodifiableSet(new HashSet<String>(Arrays.asList("components", "cases", "trials",
          "readbacks")));

  /**
   * Builds the input schema for one tool.
   *
   * @param tool the tool whose arguments are described
   * @return a JSON-schema object as nested maps and lists
   */
  @Override
  public Map<String, Object> generate(ToolManager.ToolInfo tool) {
    Map<String, Object> properties = new LinkedHashMap<String, Object>();
    List<String> required = new ArrayList<String>();
    for (ToolManager.ToolArgument argument : tool.arguments()) {
      Map<String, Object> property = propertySchema(argument.name(), argument.type());
      if (argument.description() != null && !argument.description().isEmpty()) {
        property.put("description", argument.description());
      }
      properties.put(argument.name(), property);
      if (argument.required()) {
        required.add(argument.name());
      }
    }
    Map<String, Object> schema = new LinkedHashMap<String, Object>();
    schema.put("type", "object");
    schema.put("properties", properties);
    if (!required.isEmpty()) {
      schema.put("required", required);
    }
    return schema;
  }

  /**
   * Checks whether a string parameter carries JSON text.
   *
   * @param name the parameter name
   * @return true for {@code ...Json}, {@code ...Json1}, {@code ...Json2} and the named exceptions
   */
  static boolean isJsonText(String name) {
    return name.matches(".*Json\\d*") || JSON_TEXT_NAMES.contains(name);
  }

  /**
   * Maps one parameter to its schema.
   *
   * @param name the parameter name
   * @param type the declared Java type
   * @return a mutable schema map for the parameter
   */
  static Map<String, Object> propertySchema(String name, Type type) {
    Map<String, Object> property = new LinkedHashMap<String, Object>();
    if (String.class.equals(type)) {
      if (isJsonText(name)) {
        property.put("type", Arrays.asList("object", "array", "string"));
      } else {
        property.put("type", "string");
      }
    } else if (double.class.equals(type) || Double.class.equals(type)
        || float.class.equals(type) || Float.class.equals(type)) {
      property.put("type", "number");
    } else if (int.class.equals(type) || Integer.class.equals(type) || long.class.equals(type)
        || Long.class.equals(type)) {
      property.put("type", "integer");
    } else if (boolean.class.equals(type) || Boolean.class.equals(type)) {
      property.put("type", "boolean");
    } else {
      property.put("type", "string");
    }
    return property;
  }
}

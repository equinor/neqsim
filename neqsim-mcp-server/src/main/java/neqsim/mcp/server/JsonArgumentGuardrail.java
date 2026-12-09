package neqsim.mcp.server;

import java.lang.reflect.Type;
import io.quarkiverse.mcp.server.ToolInputGuardrail;
import io.quarkiverse.mcp.server.ToolManager;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Accepts JSON objects and arrays for tool arguments that are declared as JSON text.
 *
 * <p>
 * Many NeqSim tools take structured input, such as a composition or a process definition, as a
 * {@code String} parameter that holds JSON. Their descriptions ask for "a JSON object", so MCP
 * clients and language models naturally send a real object, for example
 * {@code "components": {"methane": 0.9, "water": 0.1}}. Without this guardrail the framework
 * rejects such a call with {@code Invalid argument [components] - unable to convert value}, and
 * the caller must retry with the object encoded as a string.
 * </p>
 *
 * <p>
 * Before the arguments are converted, this guardrail re-encodes every object or array value whose
 * target parameter is a {@code String} as compact JSON text. String values, numbers and booleans
 * pass through unchanged, so existing clients that already send encoded JSON keep working.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
@ApplicationScoped
public class JsonArgumentGuardrail implements ToolInputGuardrail {

  /**
   * Re-encodes object and array values for {@code String} parameters as JSON text.
   *
   * @param context the tool input context supplied by the MCP framework
   */
  @Override
  public void apply(ToolInputContext context) {
    JsonObject arguments = context.getArguments();
    if (arguments == null || arguments.isEmpty()) {
      return;
    }
    JsonObject coerced = null;
    for (ToolManager.ToolArgument argument : context.getTool().arguments()) {
      if (!isStringType(argument.type())) {
        continue;
      }
      Object value = arguments.getValue(argument.name());
      String encoded = encode(value);
      if (encoded == null) {
        continue;
      }
      if (coerced == null) {
        coerced = arguments.copy();
      }
      coerced.put(argument.name(), encoded);
    }
    if (coerced != null) {
      context.setArguments(coerced);
    }
  }

  /**
   * Checks whether a declared parameter type is {@code String}.
   *
   * @param type the declared Java type of the tool parameter
   * @return true when the parameter receives text
   */
  static boolean isStringType(Type type) {
    return String.class.equals(type);
  }

  /**
   * Encodes an object or array value as JSON text.
   *
   * @param value the raw argument value from the request
   * @return the JSON text, or null when the value needs no conversion
   */
  static String encode(Object value) {
    if (value instanceof JsonObject) {
      return ((JsonObject) value).encode();
    }
    if (value instanceof JsonArray) {
      return ((JsonArray) value).encode();
    }
    if (value instanceof java.util.Map) {
      return new JsonObject(castMap(value)).encode();
    }
    if (value instanceof java.util.List) {
      return new JsonArray((java.util.List<?>) value).encode();
    }
    return null;
  }

  /**
   * Narrows a raw map to the type expected by the Vert.x JSON constructor.
   *
   * @param value a map value from the request
   * @return the same map with a string key type
   */
  @SuppressWarnings("unchecked")
  private static java.util.Map<String, Object> castMap(Object value) {
    return (java.util.Map<String, Object>) value;
  }
}

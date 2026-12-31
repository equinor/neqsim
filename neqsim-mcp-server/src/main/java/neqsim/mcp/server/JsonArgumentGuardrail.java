package neqsim.mcp.server;

import io.quarkiverse.mcp.server.ToolCallException;
import io.quarkiverse.mcp.server.ToolInputGuardrail;
import io.quarkiverse.mcp.server.ToolManager;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Converts native JSON values to the existing text representation at the MCP transport boundary.
 *
 * @author NeqSim
 * @version 1.0
 */
@ApplicationScoped
public class JsonArgumentGuardrail implements ToolInputGuardrail {

  /**
   * Creates a guardrail for JSON-text MCP arguments.
   */
  public JsonArgumentGuardrail() {
  }

  /**
   * Encodes only the native container shape advertised for each JSON-text argument.
   *
   * @param context the tool call being prepared
   */
  @Override
  public void apply(ToolInputContext context) {
    JsonObject arguments = context.getArguments();
    if (arguments == null || arguments.isEmpty()) {
      return;
    }
    JsonObject coerced = null;
    for (ToolManager.ToolArgument argument : context.getTool().arguments()) {
      Object value = arguments.getValue(argument.name());
      boolean numericTarget = value instanceof Number && String.class.equals(argument.type())
          && JsonTextInputSchemaGenerator.isFlashSpecification(argument.name());
      if (!numericTarget && !(value instanceof JsonObject) && !(value instanceof JsonArray)) {
        continue;
      }
      String shape = JsonTextInputSchemaGenerator.structuredType(argument);
      String encoded;
      if (numericTarget) {
        encoded = value.toString();
      } else if ("object".equals(shape) && value instanceof JsonObject) {
        encoded = ((JsonObject) value).encode();
      } else if ("array".equals(shape) && value instanceof JsonArray) {
        encoded = ((JsonArray) value).encode();
      } else {
        throw new ToolCallException("Unexpected JSON container for argument: " + argument.name());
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
}

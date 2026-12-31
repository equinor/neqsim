package neqsim.mcp.runners;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;

/**
 * Reads the reply of another NeqSim tool when it is given as an argument, and explains why it could not be read.
 *
 * <p>
 * Most arguments of this server are JSON text, so callers send a tool reply both as a nested JSON object and as the
 * JSON text of that object. Both forms mean the same. An argument that is neither is a mistake in the request, and the
 * refusal must not look like a failed calculation.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class ToolReplyArgument {

  /**
   * Private constructor — utility class.
   */
  private ToolReplyArgument() {
  }

  /**
   * Parses JSON text that must hold an object.
   *
   * @param text JSON text
   * @param name name of the argument, used in the error message
   * @return the object
   * @throws IllegalArgumentException if the text is blank, is not valid JSON or is not an object
   */
  static JsonObject parseObject(String text, String name) {
    if (text.isBlank()) {
      throw new IllegalArgumentException(name + " is empty");
    }
    JsonElement parsed;
    try {
      parsed = JsonParser.parseString(text);
    } catch (JsonParseException e) {
      // The message of the parser names Java classes and a web page about Gson, which does not help the caller.
      throw new IllegalArgumentException(name + " is not valid JSON. Check that the text is complete", e);
    }
    if (!parsed.isJsonObject()) {
      throw new IllegalArgumentException(name + " must be a JSON object, but it is " + describe(parsed));
    }
    return parsed.getAsJsonObject();
  }

  /**
   * Replaces a tool reply that is given as JSON text by the object that the text describes.
   *
   * <p>
   * After this call the field is an object or is absent, so the caller needs no type check. A null is the same as an
   * absent field.
   * </p>
   *
   * @param request request with the field, changed in place
   * @param field name of the field with the tool reply
   * @throws IllegalArgumentException if the field is neither an object nor the JSON text of one
   */
  static void parseInPlace(JsonObject request, String field) {
    JsonElement value = request.get(field);
    if (value == null || value.isJsonObject()) {
      return;
    }
    if (value.isJsonNull()) {
      request.remove(field);
    } else if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
      request.add(field, parseObject(value.getAsString(), field));
    } else {
      throw new IllegalArgumentException(field
          + " must be the reply of a NeqSim tool, as a JSON object or as its JSON text, but it is " + describe(value));
    }
  }

  /**
   * Describes why reading a request failed, without names of Java classes.
   *
   * @param failure exception thrown while the request was read
   * @return reason for the caller
   */
  static String reasonOf(Exception failure) {
    // Gson throws these when a field has another type than the one that is read, for example a list instead of a
    // number.
    boolean wrongType = failure instanceof ClassCastException || failure instanceof IllegalStateException
        || failure instanceof UnsupportedOperationException || failure instanceof NumberFormatException;
    return wrongType ? "A field of the request, or of the tool reply in it, does not have the expected JSON type"
        : failure.getMessage();
  }

  /**
   * Adds the validation and the quality gate of a refused request to an error reply. Without them the server writes
   * "Calculation failed", although no calculation was judged.
   *
   * @param error error reply, changed in place
   * @param reason why the request was refused
   */
  static void addRefusal(JsonObject error, String reason) {
    String summary = "No calculation was judged. " + reason;
    error.add("validation", ApiEnvelope.validationStatus(false, "request", summary));
    error.add("qualityGate", ApiEnvelope.qualityGate("failed", summary, true));
  }

  /**
   * Names the JSON type of a value that is not an object.
   *
   * @param value JSON value
   * @return name of the type with its article
   */
  private static String describe(JsonElement value) {
    if (value.isJsonArray()) {
      return "an array";
    }
    if (value.isJsonNull()) {
      return "null";
    }
    if (value.getAsJsonPrimitive().isString()) {
      return "a text";
    }
    return value.getAsJsonPrimitive().isNumber() ? "a number" : "true or false";
  }
}

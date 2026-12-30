package neqsim.process.mechanicaldesign.pipeline;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;

/**
 * Strict bounded JSON reader for explicit pipeline design inputs.
 *
 * <p>
 * Duplicate names are rejected before a tree can overwrite them. Depth and input size limits apply before engineering
 * schema validation, including unused nested input.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class PipelineJsonInput {
  /** Utility class. */
  private PipelineJsonInput() {
  }

  /**
   * Reads a single JSON object without duplicate fields or trailing data.
   *
   * @param json supplied text
   * @return independently allocated JSON object
   */
  static JsonObject readObject(String json) {
    if (json == null || json.length() > 16384) {
      throw new IllegalArgumentException("Pipeline JSON must contain at most 16384 characters");
    }
    try (JsonReader reader = new JsonReader(new StringReader(json))) {
      reader.setStrictness(Strictness.STRICT);
      JsonElement value = readValue(reader, 0);
      if (!value.isJsonObject() || reader.peek() != JsonToken.END_DOCUMENT) {
        throw new IllegalArgumentException("Provide exactly one pipeline JSON object");
      }
      return value.getAsJsonObject();
    } catch (IOException | IllegalStateException ex) {
      throw new IllegalArgumentException("Malformed pipeline JSON: " + ex.getMessage(), ex);
    }
  }

  /**
   * Reads one value while retaining number tokens and rejecting ambiguous objects.
   *
   * @param reader strict streaming reader
   * @param depth number of enclosing objects and arrays
   * @return parsed value
   * @throws IOException if JSON syntax is invalid
   */
  private static JsonElement readValue(JsonReader reader, int depth) throws IOException {
    if (depth > 6) {
      throw new IllegalArgumentException("Pipeline JSON nesting exceeds six levels");
    }
    switch (reader.peek()) {
    case BEGIN_OBJECT:
      JsonObject object = new JsonObject();
      Set<String> names = new HashSet<String>();
      reader.beginObject();
      while (reader.hasNext()) {
        String name = reader.nextName();
        if (!names.add(name)) {
          throw new IllegalArgumentException("Duplicate input field: " + name);
        }
        object.add(name, readValue(reader, depth + 1));
      }
      reader.endObject();
      return object;
    case BEGIN_ARRAY:
      JsonArray array = new JsonArray();
      reader.beginArray();
      while (reader.hasNext()) {
        array.add(readValue(reader, depth + 1));
      }
      reader.endArray();
      return array;
    case STRING:
      return new JsonPrimitive(reader.nextString());
    case NUMBER:
      return new JsonPrimitive(new BigDecimal(reader.nextString()));
    case BOOLEAN:
      return new JsonPrimitive(reader.nextBoolean());
    case NULL:
      reader.nextNull();
      return JsonNull.INSTANCE;
    default:
      throw new IllegalArgumentException("Expected a JSON value");
    }
  }
}

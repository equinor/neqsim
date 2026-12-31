package neqsim.process.processmodel.diagram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Keeps the symbol map of the process-report drawings equal to the rules of {@link DrawioSymbolClassifier}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class DrawioSymbolMapExportTest {
  /** Map that the Python drawing tools read. */
  private static final String SHARED_MAP = "devtools/psr_templates/equipment_symbols.json";

  /**
   * The shared map has the same classes, roles, symbols and descriptions as the Java rules.
   *
   * <p>
   * On a difference the correct file is written to the build directory, ready to be copied.
   * </p>
   *
   * @throws IOException if a file cannot be read or written
   */
  @Test
  void sharedMapEqualsJavaRules() throws IOException {
    JsonObject expected = toJson(DrawioSymbolClassifier.getRules());
    Path shared = Paths.get(System.getProperty("neqsim.repositoryRoot", ".")).toAbsolutePath().resolve(SHARED_MAP);
    JsonObject actual = Files.exists(shared)
        ? new Gson().fromJson(new String(Files.readAllBytes(shared), StandardCharsets.UTF_8), JsonObject.class)
        : new JsonObject();
    if (!expected.equals(actual)) {
      Path corrected = Paths.get("target", "equipment_symbols.json").toAbsolutePath();
      String text = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(expected) + "\n";
      Files.createDirectories(corrected.getParent());
      Files.write(corrected, text.getBytes(StandardCharsets.UTF_8));
      assertEquals(expected, actual, "copy " + corrected + " to " + shared);
    }
  }

  /**
   * A caller cannot change the rules of the classifier.
   */
  @Test
  void rulesAreReadOnly() {
    Map<String, DrawioSymbolClassifier.Classification> rules = DrawioSymbolClassifier.getRules();
    assertEquals("expander", rules.get("Expander").getSymbol());
    assertThrows(UnsupportedOperationException.class, () -> rules.remove("Expander"));
  }

  /**
   * Writes the rules as JSON.
   *
   * @param rules class name to classification, sorted by class name
   * @return JSON document of the shared map
   */
  private static JsonObject toJson(Map<String, DrawioSymbolClassifier.Classification> rules) {
    JsonObject classes = new JsonObject();
    for (Map.Entry<String, DrawioSymbolClassifier.Classification> entry : rules.entrySet()) {
      JsonObject rule = new JsonObject();
      rule.addProperty("role", entry.getValue().getRole().name());
      if (entry.getValue().getSymbol() != null) {
        rule.addProperty("symbol", entry.getValue().getSymbol());
      }
      rule.addProperty("description", entry.getValue().getDescription());
      classes.add(entry.getKey(), rule);
    }
    JsonObject document = new JsonObject();
    document.addProperty("schema", "neqsim.equipment_symbols/1");
    document.addProperty("source", "neqsim.process.processmodel.diagram.DrawioSymbolClassifier");
    document.add("classes", classes);
    return document;
  }
}

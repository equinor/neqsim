package neqsim.documentation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringWriter;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;

/**
 * Compiles and executes the literal Java example in the differential-pressure guide.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class DifferentialPressureDocumentationTest {
  private static final Path GUIDE =
      Paths.get("docs/process/equipment/differential_pressure.md");
  private static final String MARKER =
      "<!-- differential-pressure-example: transient-orifice-uuid -->";

  /**
   * Read the differential-pressure guide from the repository checkout.
   *
   * @return complete guide text
   * @throws IOException if the guide cannot be read
   */
  private static String guide() throws IOException {
    return new String(Files.readAllBytes(GUIDE), StandardCharsets.UTF_8);
  }

  /**
   * Extract the first Java fence after the stable example marker.
   *
   * @param guideText complete guide text
   * @return literal Java source
   */
  private static String source(String guideText) {
    assertEquals(1, countOccurrences(guideText, MARKER), "example marker must be unique");
    int markerIndex = guideText.indexOf(MARKER);
    Pattern fence = Pattern.compile("```java\\R(.*?)\\R```", Pattern.DOTALL);
    Matcher matcher = fence.matcher(guideText.substring(markerIndex + MARKER.length()));
    assertTrue(matcher.find(), "marked Java example fence is missing");
    return matcher.group(1);
  }

  /**
   * Count non-overlapping occurrences of a token.
   *
   * @param text text to search
   * @param token token to count
   * @return occurrence count
   */
  private static int countOccurrences(String text, String token) {
    int count = 0;
    int index = 0;
    while ((index = text.indexOf(token, index)) >= 0) {
      count++;
      index += token.length();
    }
    return count;
  }

  /**
   * Compile the published Java 8 source against the project classpath and execute its assertions.
   *
   * @throws Exception if extraction, compilation, class loading, or execution fails
   */
  @Test
  void differentialPressureProgramCompilesAndRuns() throws Exception {
    String guideText = guide();
    assertTrue(
        guideText.contains(
            "[`DifferentialPressureDocumentationTest`]"
                + "(../../../src/test/java/neqsim/documentation/"
                + "DifferentialPressureDocumentationTest.java)"));
    assertEquals(
        1,
        countOccurrences(
            guideText, "./mvnw -Dtest=DifferentialPressureDocumentationTest test"));

    Path outputDirectory = Files.createTempDirectory("differential-pressure-docs");
    Path sourceFile = outputDirectory.resolve("DifferentialPressureQuickStart.java");
    Files.write(sourceFile, source(guideText).getBytes(StandardCharsets.UTF_8));

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertTrue(compiler != null, "a JDK compiler is required");
    StringWriter compilerOutput = new StringWriter();
    try (StandardJavaFileManager fileManager =
        compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
      boolean compiled =
          compiler
              .getTask(
                  compilerOutput,
                  fileManager,
                  null,
                  Arrays.asList(
                      "-source",
                      "8",
                      "-target",
                      "8",
                      "-classpath",
                      System.getProperty("java.class.path"),
                      "-d",
                      outputDirectory.toString()),
                  null,
                  fileManager.getJavaFileObjects(sourceFile.toFile()))
              .call();
      assertTrue(compiled, compilerOutput.toString());
    }

    URL[] classPath = {outputDirectory.toUri().toURL()};
    try (URLClassLoader loader =
        new URLClassLoader(classPath, DifferentialPressureDocumentationTest.class.getClassLoader())) {
      loader.setDefaultAssertionStatus(true);
      Class<?> example = Class.forName("DifferentialPressureQuickStart", true, loader);
      example.getMethod("main", String[].class).invoke(null, (Object) new String[0]);
    }
  }
}

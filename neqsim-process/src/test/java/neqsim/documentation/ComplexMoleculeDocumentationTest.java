package neqsim.documentation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Compiles and executes the exact Java examples published by the flocculant response guide and the PC-SAFT complex
 * molecule guide.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ComplexMoleculeDocumentationTest {
  /** Flocculant response guide. */
  private static final Path FLOCCULANT_GUIDE = Paths.get("docs", "chemistry", "flocculant_response.md");

  /** PC-SAFT complex molecule guide. */
  private static final Path PCSAFT_GUIDE = Paths.get("docs", "pvtsimulation", "flowassurance",
      "pcsaft_complex_molecules.md");

  /** Pattern of a fenced Java block. */
  private static final Pattern JAVA_FENCE = Pattern.compile("```java\\r?\\n(.*?)\\r?\\n```", Pattern.DOTALL);

  /** Directory for the compiled examples. */
  @TempDir
  Path temporaryDirectory;

  /**
   * Verifies that the flocculant response example compiles, calibrates, validates and predicts.
   *
   * @throws Exception if the example cannot be extracted, compiled, or executed
   */
  @Test
  @Tag("documentation")
  void flocculantResponseExampleCompilesAndRuns() throws Exception {
    String markdown = new String(Files.readAllBytes(FLOCCULANT_GUIDE), StandardCharsets.UTF_8);
    assertTrue(markdown.contains("no parameters for any commercial product"));
    assertTrue(markdown.contains("synthetic and illustrative"));
    run(markedExampleSource(markdown, "<!-- flocculant-response-example: complete -->"), "FlocculantResponseExample");
  }

  /**
   * Verifies that the PC-SAFT titration example compiles and gives the documented onset shift.
   *
   * @throws Exception if the example cannot be extracted, compiled, or executed
   */
  @Test
  @Tag("documentation")
  void pcSaftAdditiveExampleCompilesAndRuns() throws Exception {
    String markdown = new String(Files.readAllBytes(PCSAFT_GUIDE), StandardCharsets.UTF_8);
    assertTrue(markdown.contains("NeqSim ships none"));
    run(markedExampleSource(markdown, "<!-- pcsaft-complex-molecules-example: complete -->"), "PcSaftAdditiveExample");
  }

  /**
   * Compiles an example and runs its main method.
   *
   * @param source Java source of the example
   * @param className name of the public class in the source
   * @throws Exception if the example does not compile or its main method throws
   */
  private void run(String source, String className) throws Exception {
    assertFalse(source.contains("System.out"));
    assertFalse(source.contains("System.err"));
    try (URLClassLoader loader = compile(source, className)) {
      Class<?> example = loader.loadClass(className);
      example.getMethod("main", String[].class).invoke(null, (Object) new String[0]);
    }
  }

  /**
   * Extracts the Java block that follows a unique marker.
   *
   * @param markdown text of the guide
   * @param marker marker that precedes the example
   * @return Java source of the example
   */
  private static String markedExampleSource(String markdown, String marker) {
    int markerPosition = markdown.indexOf(marker);
    assertTrue(markerPosition >= 0, "Missing marker: " + marker);
    assertEquals(markerPosition, markdown.lastIndexOf(marker), "Marker must be unique");
    Matcher fence = JAVA_FENCE.matcher(markdown.substring(markerPosition));
    assertTrue(fence.find(), "Missing Java fence after marker");
    return fence.group(1);
  }

  /**
   * Compiles an example for Java 17.
   *
   * @param source Java source of the example
   * @param className name of the public class in the source
   * @return class loader that holds the compiled example
   * @throws Exception if the source cannot be written or compiled
   */
  private URLClassLoader compile(String source, String className) throws Exception {
    Path classes = Files.createDirectories(temporaryDirectory.resolve(className));
    Path javaFile = classes.resolve(className + ".java");
    Files.write(javaFile, source.getBytes(StandardCharsets.UTF_8));

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertNotNull(compiler, "A JDK is required to validate documentation examples");
    String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
    StringWriter diagnostics = new StringWriter();
    try (StandardJavaFileManager manager = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
      Boolean successful = compiler.getTask(diagnostics, manager, null,
          Arrays.asList("--release", "17", "-proc:none", "-classpath", classpath, "-d", classes.toString()), null,
          manager.getJavaFileObjects(javaFile.toFile())).call();
      assertTrue(successful, diagnostics.toString());
    }
    return new URLClassLoader(new URL[] {classes.toUri().toURL()}, getClass().getClassLoader());
  }
}

package neqsim.documentation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Compiles and executes the literal QRA source-term program. */
public class QraIntegrationGuideDocumentationTest extends neqsim.NeqSimTest {
  private static final String MARKER = "<!-- qra-example: gas-source-term -->";
  private static final Pattern JAVA_FENCE =
      Pattern.compile("(?m)^```java\\r?\\n([\\s\\S]*?)^```[ \\t]*$");
  private static final Pattern PUBLIC_CLASS =
      Pattern.compile("public\\s+(?:final\\s+)?class\\s+([A-Za-z][A-Za-z0-9_]*)");

  @TempDir Path temporaryDirectory;

  /** Extracts, compiles, and runs the one owned Java example with assertions enabled. */
  @Test
  void literalProgramCompilesRunsAndWritesExports() throws Exception {
    Path repositoryRoot = Paths.get(System.getProperty("basedir", ".")).toAbsolutePath();
    String guide =
        new String(
            Files.readAllBytes(
                repositoryRoot.resolve("docs/integration/QRA_INTEGRATION_GUIDE.md")),
            StandardCharsets.UTF_8);
    assertTrue(guide.startsWith("---\ntitle:"));
    assertTrue(guide.indexOf(MARKER) == guide.lastIndexOf(MARKER));
    assertFalse(guide.contains("System.out"));

    Matcher fences = JAVA_FENCE.matcher(guide);
    assertTrue(fences.find(), "QRA guide must contain one complete Java program");
    String source = fences.group(1);
    assertTrue(source.contains("public final class QraGasSourceTermExample"));
    assertTrue(source.contains("assert result.getPeakMassFlowRate() > 0.0;"));
    compileAndRun(source);
    assertFalse(fences.find(), "QRA guide must contain exactly one Java program");
  }

  /**
   * Compiles and invokes the documented Java program.
   *
   * @param source literal Java fence
   * @throws Exception if compilation, loading, or execution fails
   */
  private void compileAndRun(String source) throws Exception {
    Matcher className = PUBLIC_CLASS.matcher(source);
    assertTrue(className.find(), "Java fence must contain a complete public class");
    String name = className.group(1);
    assertFalse(className.find(), "Java fence must contain one public class");

    Path classes = temporaryDirectory.resolve("classes");
    Files.createDirectories(classes);
    Path javaSource = classes.resolve(name + ".java");
    Files.write(javaSource, source.getBytes(StandardCharsets.UTF_8));

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertNotNull(compiler, "Documentation examples require a JDK compiler");
    DiagnosticCollector<JavaFileObject> diagnostics =
        new DiagnosticCollector<JavaFileObject>();
    String classPath =
        System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
    Iterable<String> options =
        Arrays.asList(
            "-source", "8", "-target", "8", "-classpath", classPath, "-d", classes.toString());
    try (StandardJavaFileManager manager =
        compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
      Boolean successful =
          compiler
              .getTask(
                  null,
                  manager,
                  diagnostics,
                  options,
                  null,
                  manager.getJavaFileObjects(javaSource.toFile()))
              .call();
      assertTrue(Boolean.TRUE.equals(successful), diagnostics.getDiagnostics().toString());
    }

    Path exports = temporaryDirectory.resolve("exports");
    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {classes.toUri().toURL()}, getClass().getClassLoader())) {
      loader.setDefaultAssertionStatus(true);
      Class<?> example = Class.forName(name, true, loader);
      assertTrue(example.desiredAssertionStatus());
      try {
        example
            .getMethod("main", String[].class)
            .invoke(null, (Object) new String[] {exports.toString()});
      } catch (InvocationTargetException exception) {
        throw new AssertionError(name + " failed", exception.getCause());
      }
    }
    assertTrue(Files.isRegularFile(exports.resolve("gas-source-term.csv")));
    assertTrue(Files.isRegularFile(exports.resolve("gas-source-term.json")));
  }
}

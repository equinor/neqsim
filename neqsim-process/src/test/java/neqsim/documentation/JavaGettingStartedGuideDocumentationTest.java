package neqsim.documentation;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Compiles and executes every Java program in the Java getting-started guide.
 *
 * @author NeqSim
 * @version 1.0
 */
public class JavaGettingStartedGuideDocumentationTest extends neqsim.NeqSimTest {
  private static final Pattern JAVA_FENCE = Pattern.compile("(?m)^```java\\r?\\n([\\s\\S]*?)^```[ \\t]*$");
  private static final Pattern PUBLIC_CLASS = Pattern
      .compile("public\\s+(?:final\\s+)?class\\s+([A-Za-z][A-Za-z0-9_]*)");
  private static final Pattern SEPARATOR_METHOD_SELECTOR = Pattern
      .compile("-Dtest=SeparatorTest#([A-Za-z][A-Za-z0-9_]*)");

  @TempDir
  Path temporaryDirectory;

  /**
   * Checks the documented stable version and the current source APIs.
   *
   * @throws Exception if a documentation or source file cannot be read
   */
  @Test
  @Tag("documentation")
  void guideMatchesStableReleaseAndCurrentApis() throws Exception {
    Path repositoryRoot = Paths.get(System.getProperty("neqsim.repositoryRoot", ".")).toAbsolutePath();
    String guide = read(repositoryRoot.resolve("docs/java-getting-started.md"));
    String quickstart = read(repositoryRoot.resolve("docs/quickstart/java-quickstart.md"));
    String heaterSource = read(
        repositoryRoot.resolve("neqsim-process/src/main/java/neqsim/process/equipment/heatexchanger/Heater.java"));
    String compressorSource = read(
        repositoryRoot.resolve("neqsim-process/src/main/java/neqsim/process/equipment/compressor/Compressor.java"));

    Matcher release = Pattern.compile("<artifactId>neqsim</artifactId>\\s*<version>(\\d+\\.\\d+\\.\\d+)</version>")
        .matcher(quickstart);
    assertTrue(release.find(), "Java quickstart must declare a stable release");
    String version = release.group(1);
    assertTrue(guide.contains("com.equinor.neqsim:neqsim:" + version),
        "Guide must reference the documented stable release " + version);
    assertTrue(guide.contains("Java 17 or newer"));
    assertTrue(heaterSource.contains("public void setOutletTemperature(double temperature, String unit)"));
    assertTrue(compressorSource.contains("public void setOutletPressure(double pressure, String unit)"));

    for (String rejected : Arrays.asList("3.6.1", "System.out", "setOutTemperature(", "11+ recommended",
        "Highest accuracy for gas properties", "Better liquid density than SRK", "ALWAYS set a mixing rule")) {
      assertFalse(guide.contains(rejected), "Rejected getting-started guidance: " + rejected);
    }
  }

  @Test
  @Tag("documentation")
  void everyJavaProgramCompilesAndRunsWithAssertions() throws Exception {
    Path repositoryRoot = Paths.get(System.getProperty("neqsim.repositoryRoot", ".")).toAbsolutePath();
    String guide = read(repositoryRoot.resolve("docs/java-getting-started.md"));

    Matcher fences = JAVA_FENCE.matcher(guide);
    int programCount = 0;
    while (fences.find()) {
      String source = fences.group(1);
      assertTrue(source.contains("LogManager.getLogger"));
      assertTrue(source.contains("assert "));
      assertFalse(source.contains("System.out"));
      compileAndRun(source);
      programCount++;
    }
    assertEquals(2, programCount, "The guide must expose two complete maintained programs");
  }

  /**
   * Verify that every focused SeparatorTest command in the maintained onboarding documents names a current test method.
   *
   * @throws Exception if a documentation or test source cannot be read
   */
  @Test
  @Tag("documentation")
  void documentedSeparatorTestSelectorsExist() throws Exception {
    Path repositoryRoot = Paths.get(System.getProperty("neqsim.repositoryRoot", ".")).toAbsolutePath();
    String separatorTestSource = read(
        repositoryRoot.resolve("neqsim-process/src/test/java/neqsim/process/equipment/separator/SeparatorTest.java"));

    for (String relativePath : Arrays.asList("README.md", "docs/java-getting-started.md", "docs/development/BUILD.md",
        "docs/development/GETTING_STARTED_DEVELOPER.md", "docs/development/PROJECT_STRUCTURE_RECOMMENDATIONS.md")) {
      Matcher selectors = SEPARATOR_METHOD_SELECTOR.matcher(read(repositoryRoot.resolve(relativePath)));
      int selectorCount = 0;
      while (selectors.find()) {
        String methodName = selectors.group(1);
        Pattern methodDeclaration = Pattern.compile("\\bvoid\\s+" + Pattern.quote(methodName) + "\\s*\\(");
        assertTrue(methodDeclaration.matcher(separatorTestSource).find(),
            relativePath + " references missing SeparatorTest method " + methodName);
        selectorCount++;
      }
      assertTrue(selectorCount > 0, relativePath + " must retain a focused SeparatorTest method command");
    }
  }

  private String read(Path path) throws Exception {
    return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
  }

  private void compileAndRun(String source) throws Exception {
    Matcher className = PUBLIC_CLASS.matcher(source);
    assertTrue(className.find(), "Each Java fence must contain a complete public class");
    String name = className.group(1);
    assertFalse(className.find(), "Each Java fence must contain one public class");

    Path outputDirectory = temporaryDirectory.resolve(name);
    Files.createDirectories(outputDirectory);
    Path javaSource = outputDirectory.resolve(name + ".java");
    Files.write(javaSource, source.getBytes(StandardCharsets.UTF_8));

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertNotNull(compiler, "Documentation examples require a JDK compiler");
    compile(compiler, javaSource, outputDirectory);

    try (URLClassLoader loader = new URLClassLoader(new URL[] {outputDirectory.toUri().toURL()},
        getClass().getClassLoader())) {
      loader.setDefaultAssertionStatus(true);
      Class<?> example = Class.forName(name, true, loader);
      assertTrue(example.desiredAssertionStatus());
      try {
        example.getMethod("main", String[].class).invoke(null, (Object) new String[0]);
      } catch (InvocationTargetException exception) {
        throw new AssertionError(name + " failed", exception.getCause());
      }
    }
  }

  /**
   * Compile one extracted Markdown program with the supported Java target and the test classpath.
   *
   * @param compiler current JDK compiler
   * @param source extracted Java source
   * @param outputDirectory class-output directory
   * @throws Exception if source preparation or compilation fails
   */
  private void compile(JavaCompiler compiler, Path source, Path outputDirectory) throws Exception {
    DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<JavaFileObject>();
    String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
    Iterable<String> options = Arrays.asList("--release", "17", "-classpath", classPath, "-d",
        outputDirectory.toString());
    try (StandardJavaFileManager manager = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
      Boolean successful = compiler
          .getTask(null, manager, diagnostics, options, null, manager.getJavaFileObjects(source.toFile())).call();
      assertTrue(Boolean.TRUE.equals(successful), "docs/java-getting-started.md: " + diagnostics.getDiagnostics());
    }
  }
}

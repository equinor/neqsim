package neqsim.thermodynamicoperations.flashops.saturationops;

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
import neqsim.NeqSimTest;

/**
 * Verifies the literal Java quick start published in the hydrate-model guide.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
@Tag("slow")
class HydrateModelsGuideDocumentationTest extends NeqSimTest {
  private static final Path GUIDE = Paths.get("docs", "thermo", "hydrate_models.md");
  private static final String QUICK_START_MARKER = "<!-- hydrate-models-example: java-quickstart -->";
  private static final String ICE_HYDRATE_MARKER = "<!-- hydrate-models-example: java-ice-hydrate -->";
  private static final Pattern JAVA_FENCE = Pattern.compile("```java\\r?\\n(.*?)\\r?\\n```", Pattern.DOTALL);

  @TempDir
  Path temporaryDirectory;

  /**
   * Compiles and executes the exact complete Java example published in the guide.
   *
   * @throws Exception if the guide, compiler, or example invocation fails
   */
  @Test
  void literalHydrateFormationExampleCompilesAndRuns() throws Exception {
    String markdown = new String(Files.readAllBytes(GUIDE), StandardCharsets.UTF_8);
    String source = markedExampleSource(markdown, QUICK_START_MARKER, "HydrateFormationQuickStart");

    assertFalse(source.contains("System.out"));
    assertFalse(source.contains("System.err"));
    assertTrue(source.contains("fluid.setMultiPhaseCheck(true)"));
    assertTrue(source.contains("fluid.setHydrateCheck(true)"));
    assertTrue(source.contains("operations.hydrateFormationTemperature()"));
    assertTrue(source.contains("Double.isFinite(hydrateTemperatureC)"));
    assertTrue(source.contains("throw new IllegalStateException"));

    try (URLClassLoader loader = compile("HydrateFormationQuickStart", source)) {
      Class<?> exampleClass = loader.loadClass("HydrateFormationQuickStart");
      exampleClass.getMethod("main", String[].class).invoke(null, (Object) new String[0]);
    }
  }

  /**
   * Compiles and executes the ice + hydrate + vapour example published in the guide.
   *
   * @throws Exception if the guide, compiler, or example invocation fails
   */
  @Test
  void literalIceHydrateExampleCompilesAndRuns() throws Exception {
    String markdown = new String(Files.readAllBytes(GUIDE), StandardCharsets.UTF_8);
    String source = markedExampleSource(markdown, ICE_HYDRATE_MARKER, "IceHydrateEquilibriumExample");

    assertFalse(source.contains("System.out"));
    assertFalse(source.contains("System.err"));
    assertTrue(source.contains("flash.isIceReference()"));
    assertTrue(source.contains("throw new IllegalStateException"));

    try (URLClassLoader loader = compile("IceHydrateEquilibriumExample", source)) {
      Class<?> exampleClass = loader.loadClass("IceHydrateEquilibriumExample");
      exampleClass.getMethod("main", String[].class).invoke(null, (Object) new String[0]);
    }
  }

  /**
   * Extracts one uniquely marked Java fence from the guide.
   *
   * @param markdown complete guide source
   * @param marker unique marker immediately before the fence
   * @param className expected public class name
   * @return exact published Java source
   */
  private static String markedExampleSource(String markdown, String marker, String className) {
    int markerPosition = markdown.indexOf(marker);
    assertTrue(markerPosition >= 0, "Missing marker: " + marker);
    assertEquals(markerPosition, markdown.lastIndexOf(marker), "Marker must be unique: " + marker);

    Matcher fence = JAVA_FENCE.matcher(markdown.substring(markerPosition));
    assertTrue(fence.find(), "Missing Java fence after marker: " + marker);
    assertTrue(fence.group(1).contains("public final class " + className));
    return fence.group(1);
  }

  /**
   * Compiles one Java 8 documentation source and returns its class loader.
   *
   * @param className public class name
   * @param source exact Java source
   * @return class loader for the compiled source
   * @throws Exception if the source or class output cannot be created
   */
  private URLClassLoader compile(String className, String source) throws Exception {
    Path classes = Files.createDirectories(temporaryDirectory.resolve(className));
    Path javaFile = classes.resolve(className + ".java");
    Files.write(javaFile, source.getBytes(StandardCharsets.UTF_8));

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertNotNull(compiler, "A JDK is required to validate documentation examples");
    String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
    StringWriter diagnostics = new StringWriter();
    try (StandardJavaFileManager manager = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
      Boolean successful = compiler
          .getTask(diagnostics, manager, null, Arrays.asList("-source", "8", "-target", "8", "-proc:none", "-classpath",
              classpath, "-d", classes.toString()), null, manager.getJavaFileObjects(javaFile.toFile()))
          .call();
      assertTrue(successful, diagnostics.toString());
    }
    return new URLClassLoader(new URL[] {classes.toUri().toURL()}, getClass().getClassLoader());
  }
}

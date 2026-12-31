package neqsim.documentation;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.File;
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
import neqsim.NeqSimTest;

/** Compiles and runs the bow-tie examples as they are published in the guide and in the process safety skill. */
class BowTieDocumentationTest extends NeqSimTest {
  private static final Pattern JAVA_FENCE = Pattern.compile("(?m)^```java\\r?\\n([\\s\\S]*?)^```[ \\t]*$");
  private static final Path ROOT = Paths.get(System.getProperty("neqsim.repositoryRoot", ".")).toAbsolutePath();

  @TempDir
  Path outputDirectory;

  @Test
  @Tag("documentation")
  void guideProgramRunsWithItsOwnAssertions() throws Exception {
    Matcher fences = JAVA_FENCE.matcher(read("docs/risk/bowtie-analysis.md"));
    assertTrue(fences.find(), "The guide must contain a Java program");
    compileAndRun("BowTieExample", fences.group(1));
  }

  @Test
  void skillSnippetGivesTheNumbersInItsComments() throws Exception {
    Matcher fences = JAVA_FENCE.matcher(read(".github/skills/neqsim-process-safety/SKILL.md"));
    String snippet = null;
    while (snippet == null && fences.find()) {
      snippet = fences.group(1).contains("new BowTieModel(") ? fences.group(1) : null;
    }
    assertNotNull(snippet, "The skill must contain a bow-tie example");
    // The snippet is a method body after its imports. Put a class around it and check the two results.
    int bodyStart = snippet.indexOf("BowTieModel bt");
    String source = snippet.substring(0, bodyStart) + "public class SkillSnippet {\n"
        + "  public static void main(String[] args) {\n" + snippet.substring(bodyStart)
        + "    assert Math.abs(topEventFrequency - 0.0101) < 1.0e-12;\n"
        + "    assert Math.abs(fireFrequency - 0.0101 * 0.05) < 1.0e-12;\n"
        + "    assert bt.getCalculationNotes().isEmpty();\n  }\n}\n";
    compileAndRun("SkillSnippet", source);
  }

  /**
   * Reads a file of the repository.
   *
   * @param relativePath path from the repository root
   * @return file content
   * @throws Exception if the file can not be read
   */
  private static String read(String relativePath) throws Exception {
    return new String(Files.readAllBytes(ROOT.resolve(relativePath)), StandardCharsets.UTF_8);
  }

  /**
   * Compiles a program and runs its main method with assertions on.
   *
   * @param className name of the public class
   * @param source source code
   * @throws Exception if the program does not compile or fails
   */
  private void compileAndRun(String className, String source) throws Exception {
    Path file = outputDirectory.resolve(className + ".java");
    Files.write(file, source.getBytes(StandardCharsets.UTF_8));
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertNotNull(compiler, "Documentation examples require a JDK");
    String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
    DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
    try (StandardJavaFileManager manager = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
      boolean compiled = compiler.getTask(null, manager, diagnostics,
          Arrays.asList("--release", "17", "-proc:none", "-classpath", classPath, "-d", outputDirectory.toString()),
          null, manager.getJavaFileObjects(new File[] {file.toFile()})).call();
      assertTrue(compiled, diagnostics.getDiagnostics().toString());
    }
    try (URLClassLoader loader = new URLClassLoader(new URL[] {outputDirectory.toUri().toURL()},
        getClass().getClassLoader())) {
      loader.setDefaultAssertionStatus(true);
      Class.forName(className, true, loader).getMethod("main", String[].class).invoke(null, (Object) new String[0]);
    }
  }
}

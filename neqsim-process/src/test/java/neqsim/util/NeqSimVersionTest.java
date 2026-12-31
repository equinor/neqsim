package neqsim.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies version metadata in isolated thin and legacy JAR layouts.
 *
 * @author esol
 * @version 1.0
 */
class NeqSimVersionTest {
  @TempDir
  Path tempDir;

  /**
   * Resolves the version from the renamed process JAR.
   *
   * @throws IOException if the test JAR cannot be written
   */
  @Test
  void readsProcessMetadata() throws IOException {
    Path jar = tempDir.resolve("process-version.jar");
    try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
      writeVersion(out, "neqsim-process", "3.33.0");
    }
    try (URLClassLoader loader = new URLClassLoader(new URL[] {jar.toUri().toURL()}, null)) {
      assertEquals("3.33.0", NeqSimVersion.readMavenVersion(loader));
    }
  }

  /**
   * Resolves the version from a standalone thermodynamics JAR.
   *
   * @throws IOException if the test JAR cannot be written
   */
  @Test
  void readsThermoMetadata() throws IOException {
    Path jar = tempDir.resolve("thermo-version.jar");
    try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
      writeVersion(out, "neqsim-thermo", "3.32.0");
    }
    try (URLClassLoader loader = new URLClassLoader(new URL[] {jar.toUri().toURL()}, null)) {
      assertEquals("3.32.0", NeqSimVersion.readMavenVersion(loader));
    }
  }

  /**
   * Resolves the version from a thin core JAR.
   *
   * @throws IOException if the test JAR cannot be written
   */
  @Test
  void readsCoreMetadata() throws IOException {
    assertEquals("3.30.1", readVersion("3.30.1", null));
  }

  /**
   * Preserves the metadata fallback for legacy distributions.
   *
   * @throws IOException if the test JAR cannot be written
   */
  @Test
  void readsLegacyMetadata() throws IOException {
    assertEquals("3.29.0", readVersion(null, "3.29.0"));
  }

  /**
   * Prefers the core metadata when both artifact entries exist.
   *
   * @throws IOException if the test JAR cannot be written
   */
  @Test
  void prefersCoreMetadata() throws IOException {
    assertEquals("3.30.1", readVersion("3.30.1", "3.29.0"));
  }

  /**
   * Falls back to the legacy entry if the core version is blank.
   *
   * @throws IOException if the test JAR cannot be written
   */
  @Test
  void fallsBackFromBlankCoreMetadata() throws IOException {
    assertEquals("3.29.0", readVersion(" ", "3.29.0"));
  }

  /**
   * Retains the unpackaged development marker.
   *
   * @throws IOException if the test JAR cannot be written
   */
  @Test
  void retainsDevelopmentMarker() throws IOException {
    assertEquals(NeqSimVersion.DEVELOPMENT_VERSION, readVersion(null, null));
  }

  /**
   * Creates a synthetic JAR and reads its metadata with an isolated loader.
   *
   * @param coreVersion version to write in the core entry, or null to omit it
   * @param legacyVersion version to write in the legacy entry, or null to omit it
   * @return resolved version
   * @throws IOException if the JAR cannot be written or read
   */
  private String readVersion(String coreVersion, String legacyVersion) throws IOException {
    Path jar = tempDir.resolve("version-test.jar");
    try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
      writeVersion(out, "neqsim-process", coreVersion);
      writeVersion(out, "neqsim", legacyVersion);
    }
    try (URLClassLoader loader = new URLClassLoader(new URL[] {jar.toUri().toURL()}, null)) {
      return NeqSimVersion.readMavenVersion(loader);
    }
  }

  /**
   * Writes a Maven metadata entry when a version is supplied.
   *
   * @param out output JAR stream
   * @param artifact Maven artifact identifier
   * @param version version to write, or null to omit the entry
   * @throws IOException if the entry cannot be written
   */
  private void writeVersion(JarOutputStream out, String artifact, String version) throws IOException {
    if (version != null) {
      out.putNextEntry(new JarEntry("META-INF/maven/com.equinor.neqsim/" + artifact + "/pom.properties"));
      out.write(("version=" + version + "\n").getBytes(StandardCharsets.ISO_8859_1));
      out.closeEntry();
    }
  }
}

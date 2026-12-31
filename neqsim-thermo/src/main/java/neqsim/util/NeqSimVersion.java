package neqsim.util;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * Resolves the version of the running NeqSim library.
 *
 * <p>
 * Lookup order:
 * </p>
 * <ol>
 * <li>the {@code neqsim.version} system property, when set;</li>
 * <li>the {@code Implementation-Version} entry of the JAR manifest;</li>
 * <li>the Maven metadata for the process module, thermo module, then the legacy core and compatibility artifacts,
 * packaged in released JARs whose manifests carry no implementation version;</li>
 * <li>{@code "development"} for an unpackaged classpath such as {@code target/classes}.</li>
 * </ol>
 *
 * @author esol
 * @version 1.0
 */
public final class NeqSimVersion {
  /** System property that overrides the detected version. */
  public static final String VERSION_PROPERTY = "neqsim.version";

  /** Version reported when no packaged metadata is available. */
  public static final String DEVELOPMENT_VERSION = "development";

  /** Maven metadata resource packaged with the process module. */
  private static final String PROCESS_MAVEN_PROPERTIES_RESOURCE = "META-INF/maven/com.equinor.neqsim/neqsim-process/pom.properties";

  /** Maven metadata resource packaged with the standalone thermodynamics module. */
  private static final String THERMO_MAVEN_PROPERTIES_RESOURCE = "META-INF/maven/com.equinor.neqsim/neqsim-thermo/pom.properties";

  /** Maven metadata resource packaged with legacy compatibility artifacts. */
  private static final String MAVEN_PROPERTIES_RESOURCE = "META-INF/maven/com.equinor.neqsim/neqsim/pom.properties";

  /** Utility class; not instantiable. */
  private NeqSimVersion() {
  }

  /**
   * Returns the version of the running NeqSim library.
   *
   * @return the version, never null or empty
   */
  public static String get() {
    String configured = System.getProperty(VERSION_PROPERTY);
    if (configured != null && !configured.trim().isEmpty()) {
      return configured.trim();
    }

    Package packageInfo = NeqSimVersion.class.getPackage();
    if (packageInfo != null) {
      String implementationVersion = packageInfo.getImplementationVersion();
      if (implementationVersion != null && !implementationVersion.trim().isEmpty()) {
        return implementationVersion.trim();
      }
    }

    return readMavenVersion(NeqSimVersion.class.getClassLoader());
  }

  /**
   * Resolves process or legacy Maven metadata from the supplied class loader.
   *
   * @param classLoader class loader containing the packaged resources
   * @return the packaged version, or the development marker when no resource is usable
   */
  static String readMavenVersion(ClassLoader classLoader) {
    if (classLoader == null) {
      return DEVELOPMENT_VERSION;
    }
    for (String resource : new String[] {PROCESS_MAVEN_PROPERTIES_RESOURCE, THERMO_MAVEN_PROPERTIES_RESOURCE,
        MAVEN_PROPERTIES_RESOURCE}) {
      try (InputStream stream = classLoader.getResourceAsStream(resource)) {
        if (stream != null) {
          Properties properties = new Properties();
          properties.load(stream);
          String version = properties.getProperty("version");
          if (version != null && !version.trim().isEmpty()) {
            return version.trim();
          }
        }
      } catch (IOException e) {
        // Try the next metadata resource when this one cannot be read.
      }
    }

    return DEVELOPMENT_VERSION;
  }
}

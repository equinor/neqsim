package neqsim.util.serialization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import neqsim.thermo.component.ComponentSrkCPAMM;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM.IonSolventModel;
import neqsim.thermo.system.SystemElectrolyteCPAMM;

/**
 * Cross-version saved-model checks using fixtures written by the published NeqSim 3.30.0 JAR.
 *
 * @author ESOL
 * @version 1.0
 */
@DisabledIfEnvironmentVariable(named = "NEQSIM_SKIP_LEGACY_330_SAVED_MODELS", matches = "true", disabledReason = "The Java 8 CI distribution uses an incompatible EJML serialization version")
public class SavedModel330CompatibilityTest {
  private static final String RESOURCE = "/neqsim/util/serialization/";

  /**
   * Reads a Java object-stream fixture.
   *
   * @param name fixture name
   * @return the saved object
   * @throws Exception if the fixture cannot be read
   */
  private static Object readFixture(String name) throws Exception {
    InputStream input = SavedModel330CompatibilityTest.class.getResourceAsStream(RESOURCE + name);
    assertNotNull(input);
    try (ObjectInputStream stream = new ObjectInputStream(input)) {
      return stream.readObject();
    }
  }

  /**
   * Performs a Java object-stream round trip.
   *
   * @param object object to save
   * @return the restored object
   * @throws Exception if serialization fails
   */
  private static Object javaRoundTrip(Object object) throws Exception {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream stream = new ObjectOutputStream(bytes)) {
      stream.writeObject(object);
    }
    try (ObjectInputStream stream = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      return stream.readObject();
    }
  }

  /**
   * Returns the first CPA-MM phase.
   *
   * @param fluid fluid containing the phase
   * @return the first phase
   */
  private static PhaseElectrolyteCPAMM phase(SystemElectrolyteCPAMM fluid) {
    return (PhaseElectrolyteCPAMM) fluid.getPhase(0);
  }

  /**
   * Checks that an old state retains its short-range parameters and ion-dependent permittivity.
   *
   * @param fluid restored fluid
   */
  private static void assertLegacyModel(SystemElectrolyteCPAMM fluid) {
    PhaseElectrolyteCPAMM phase = phase(fluid);
    assertEquals(IonSolventModel.SHORT_RANGE, phase.getIonSolventModel());
    assertNull(((ComponentSrkCPAMM) phase.getComponent("Na+")).getHuronVidalData());
    assertTrue(phase.calcMixturePermittivity() < phase.getSolventPermittivity());
  }

  /**
   * Restores enabled and disabled legacy short-range states.
   *
   * @throws Exception if the fixture cannot be read
   */
  @Test
  void legacyJavaFluidRetainsShortRangeAndItsDisabledFlag() throws Exception {
    SystemElectrolyteCPAMM fluid = (SystemElectrolyteCPAMM) readFixture("legacy-3.30.0-cpamm.ser");
    assertLegacyModel(fluid);
    assertTrue(phase(fluid).isShortRangeOn());
    fluid.addComponent("K+", 0.1);
    assertEquals(IonSolventModel.SHORT_RANGE, phase(fluid).getIonSolventModel());

    SystemElectrolyteCPAMM disabled = (SystemElectrolyteCPAMM) readFixture("legacy-3.30.0-cpamm-short-range-off.ser");
    assertLegacyModel(disabled);
    assertFalse(phase(disabled).isShortRangeOn());
  }

  /**
   * Makes a copy without metadata to exercise the pre-metadata XML loader too.
   *
   * @param archive original archive path
   * @param target path for the stripped archive
   * @throws IOException if a zip entry cannot be copied
   */
  private static void stripMetadata(Path archive, Path target) throws IOException {
    try (InputStream source = Files.newInputStream(archive);
        ZipInputStream input = new ZipInputStream(source);
        ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(target))) {
      ZipEntry entry;
      byte[] buffer = new byte[8192];
      while ((entry = input.getNextEntry()) != null) {
        if (!NeqSimXtream.META_ENTRY.equals(entry.getName())) {
          output.putNextEntry(new ZipEntry(entry.getName()));
          int count;
          while ((count = input.read(buffer)) != -1) {
            output.write(buffer, 0, count);
          }
          output.closeEntry();
        }
        input.closeEntry();
      }
    }
  }

  /**
   * Restores the released archive with and without its metadata.
   *
   * @throws Exception if the fixture cannot be read
   */
  @Test
  void legacyArchiveMigratesWithAndWithoutMetadata() throws Exception {
    String fixture = "legacy-3.30.0-cpamm.neqsim";
    Path original = Paths.get(SavedModel330CompatibilityTest.class.getResource(RESOURCE + fixture).toURI());
    assertLegacyModel((SystemElectrolyteCPAMM) NeqSimXtream.openNeqsim(original.toString()));
    Path stripped = Files.createTempFile(Paths.get("."), "cpamm-no-meta-", ".neqsim");
    try {
      stripMetadata(original, stripped);
      SystemElectrolyteCPAMM fluid = (SystemElectrolyteCPAMM) NeqSimXtream.openNeqsim(stripped.toString());
      assertLegacyModel(fluid);
      fluid.addComponent("K+", 0.1);
      assertEquals(IonSolventModel.SHORT_RANGE, phase(fluid).getIonSolventModel());
    } finally {
      Files.deleteIfExists(stripped);
    }
  }

  /**
   * Creates a modern NaCl fluid, whose ion model is selected automatically.
   *
   * @return fresh fluid
   */
  private static SystemElectrolyteCPAMM freshFluid() {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, 50.0);
    fluid.addComponent("water", 55.5);
    fluid.addComponent("Na+", 0.5);
    fluid.addComponent("Cl-", 0.5);
    fluid.setMixingRule(10);
    return fluid;
  }

  /**
   * Round-trips a modern fluid as an archive.
   *
   * @param fluid fluid to save
   * @param strip true to remove metadata before loading
   * @return restored fluid
   * @throws IOException if the file cannot be saved or loaded
   */
  private static SystemElectrolyteCPAMM archiveRoundTrip(SystemElectrolyteCPAMM fluid, boolean strip)
      throws IOException {
    Path file = Files.createTempFile(Paths.get("."), "cpamm-round-trip-", ".neqsim");
    Path stripped = null;
    try {
      assertTrue(NeqSimXtream.saveNeqsim(fluid, file.toString()));
      if (strip) {
        stripped = Files.createTempFile(Paths.get("."), "cpamm-no-meta-", ".neqsim");
        stripMetadata(file, stripped);
      }
      return (SystemElectrolyteCPAMM) NeqSimXtream.openNeqsim((strip ? stripped : file).toString());
    } finally {
      Files.deleteIfExists(file);
      if (stripped != null) {
        Files.deleteIfExists(stripped);
      }
    }
  }

  /**
   * Checks that automatic and explicitly selected modern models retain their behavior.
   *
   * @throws Exception if serialization fails
   */
  @Test
  void modernModelSelectionsSurviveBothFormats() throws Exception {
    for (int format = 0; format < 3; format++) {
      SystemElectrolyteCPAMM automatic = freshFluid();
      automatic = format == 0 ? (SystemElectrolyteCPAMM) javaRoundTrip(automatic)
          : archiveRoundTrip(automatic, format == 2);
      assertEquals(IonSolventModel.HURON_VIDAL, phase(automatic).getIonSolventModel());
      assertNotNull(((ComponentSrkCPAMM) phase(automatic).getComponent("Na+")).getHuronVidalData());
      automatic.addComponent("SO4--", 0.1);
      assertEquals(IonSolventModel.SHORT_RANGE, phase(automatic).getIonSolventModel());

      SystemElectrolyteCPAMM manual = freshFluid();
      manual.setIonSolventModel(IonSolventModel.HURON_VIDAL);
      manual = format == 0 ? (SystemElectrolyteCPAMM) javaRoundTrip(manual) : archiveRoundTrip(manual, format == 2);
      final SystemElectrolyteCPAMM fixed = manual;
      assertThrows(IllegalStateException.class, () -> fixed.addComponent("SO4--", 0.1));

      SystemElectrolyteCPAMM shortRange = freshFluid();
      shortRange.setIonSolventModel(IonSolventModel.SHORT_RANGE);
      shortRange = format == 0 ? (SystemElectrolyteCPAMM) javaRoundTrip(shortRange)
          : archiveRoundTrip(shortRange, format == 2);
      shortRange.addComponent("K+", 0.1);
      assertEquals(IonSolventModel.SHORT_RANGE, phase(shortRange).getIonSolventModel());
    }
  }

}

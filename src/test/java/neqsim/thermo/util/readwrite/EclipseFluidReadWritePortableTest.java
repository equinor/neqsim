package neqsim.thermo.util.readwrite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import neqsim.thermo.phase.PhaseEosInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Contract tests for bounded, file-independent E300 process imports.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class EclipseFluidReadWritePortableTest {
  /**
   * Returns a small PR fluid with explicit pseudo-component properties, BIPs, and shifts.
   *
   * @return UTF-8 E300 source text
   */
  private static String deck() {
    return "METRIC\nEOS\nPR /\nPRCORR /\nNCOMPS\n4 /\n" + "CNAMES\n'C1' 'C3' 'PS1' 'PS2' /\n"
        + "TCRIT\n190.56 369.83 540.0 650.0 /\n" + "PCRIT\n45.99 42.48 28.0 18.0 /\n" + "ACF\n0.011 0.152 0.45 0.75 /\n"
        + "MW\n16.043 44.097 120.0 220.0 /\n" + "TBOIL\n111.66 231.04 430.0 590.0 /\n"
        + "VCRIT\n0.0986 0.2000 0.4800 0.8500 /\n" + "ZI\n0.70 0.10 0.15 0.05 /\n" + "SSHIFT\n0.0 -0.02 0.08 0.12 /\n"
        + "OMEGAA\n0.45724 0.45724 0.46200 0.46800 /\n" + "BIC\n0.010 0.020 0.030 0.040 0.050 0.060 /\n";
  }

  /**
   * Compares component parameters and binary interactions from two imports.
   *
   * @param expected reference import
   * @param actual import under test
   */
  private static void assertParameterParity(SystemInterface expected, SystemInterface actual) {
    assertEquals(expected.getClass(), actual.getClass());
    assertEquals(expected.getNumberOfComponents(), actual.getNumberOfComponents());
    for (int i = 0; i < expected.getNumberOfComponents(); i++) {
      assertEquals(expected.getComponent(i).getComponentName(), actual.getComponent(i).getComponentName());
      assertEquals(expected.getComponent(i).getTC(), actual.getComponent(i).getTC(), 0.0);
      assertEquals(expected.getComponent(i).getPC(), actual.getComponent(i).getPC(), 0.0);
      assertEquals(expected.getComponent(i).getAcentricFactor(), actual.getComponent(i).getAcentricFactor(), 0.0);
      assertEquals(expected.getComponent(i).getMolarMass(), actual.getComponent(i).getMolarMass(), 0.0);
      assertEquals(expected.getComponent(i).getCriticalVolume(), actual.getComponent(i).getCriticalVolume(), 0.0);
      assertEquals(expected.getComponent(i).getVolumeCorrectionConst(),
          actual.getComponent(i).getVolumeCorrectionConst(), 0.0);
      assertEquals(expected.getComponent(i).getz(), actual.getComponent(i).getz(), 0.0);
      for (int j = 0; j < expected.getNumberOfComponents(); j++) {
        double expectedKij = ((PhaseEosInterface) expected.getPhase(0)).getEosMixingRule()
            .getBinaryInteractionParameter(i, j);
        double actualKij = ((PhaseEosInterface) actual.getPhase(0)).getEosMixingRule().getBinaryInteractionParameter(i,
            j);
        assertEquals(expectedKij, actualKij, 0.0);
      }
    }
  }

  /**
   * Compares a flashed state from two equivalent imports.
   *
   * @param expected reference import
   * @param actual import under test
   */
  private static void assertFlashParity(SystemInterface expected, SystemInterface actual) {
    expected.setTemperature(353.15);
    expected.setPressure(50.0);
    actual.setTemperature(353.15);
    actual.setPressure(50.0);
    new ThermodynamicOperations(expected).TPflash();
    new ThermodynamicOperations(actual).TPflash();
    expected.initProperties();
    actual.initProperties();

    assertEquals(expected.getNumberOfPhases(), actual.getNumberOfPhases());
    assertEquals(expected.getEnthalpy(), actual.getEnthalpy(), 1.0e-9);
    for (int phase = 0; phase < expected.getNumberOfPhases(); phase++) {
      assertEquals(expected.getBeta(phase), actual.getBeta(phase), 1.0e-12);
      assertEquals(expected.getPhase(phase).getZ(), actual.getPhase(phase).getZ(), 1.0e-12);
      assertEquals(expected.getPhase(phase).getDensity("kg/m3"), actual.getPhase(phase).getDensity("kg/m3"), 1.0e-9);
      for (int component = 0; component < expected.getNumberOfComponents(); component++) {
        assertEquals(expected.getPhase(phase).getComponent(component).getx(),
            actual.getPhase(phase).getComponent(component).getx(), 1.0e-12);
      }
    }
  }

  /**
   * Verifies that bytes reproduce the strict file path after the source file is removed.
   *
   * @param directory temporary directory
   * @throws Exception if the fixture cannot be written or deleted
   */
  @Test
  void bytesMatchDeletedFile(@TempDir Path directory) throws Exception {
    byte[] bytes = deck().getBytes(StandardCharsets.UTF_8);
    Path path = Files.write(directory.resolve("portable.e300"), bytes);
    SystemInterface fromFile = EclipseFluidReadWrite.readForProcess(path.toString());
    Files.delete(path);

    SystemInterface fromBytes = EclipseFluidReadWrite.readForProcess(bytes);
    Arrays.fill(bytes, (byte) 0);
    assertNotSame(fromFile, fromBytes);
    assertParameterParity(fromFile, fromBytes);
    assertFlashParity(fromFile, fromBytes);
  }

  /** Verifies defensive size, encoding, and component-count bounds. */
  @Test
  void rejectsUntrustedByteDecks() {
    assertThrows(IllegalArgumentException.class, () -> EclipseFluidReadWrite.readForProcess((byte[]) null));
    assertThrows(IllegalArgumentException.class, () -> EclipseFluidReadWrite.readForProcess(new byte[0]));

    byte[] oversized = new byte[EclipseFluidReadWrite.MAX_PROCESS_DECK_BYTES + 1];
    IllegalArgumentException size = assertThrows(IllegalArgumentException.class,
        () -> EclipseFluidReadWrite.readForProcess(oversized));
    assertTrue(size.getMessage().contains("maximum"));

    byte[] malformedUtf8 = new byte[] {(byte) 0xc3, (byte) 0x28};
    IllegalArgumentException encoding = assertThrows(IllegalArgumentException.class,
        () -> EclipseFluidReadWrite.readForProcess(malformedUtf8));
    assertTrue(encoding.getMessage().contains("embedded E300 deck"));

    String tooMany = "METRIC\nNCOMPS\n" + (EclipseFluidReadWrite.MAX_PROCESS_COMPONENTS + 1) + " /\n";
    IllegalArgumentException components = assertThrows(IllegalArgumentException.class,
        () -> EclipseFluidReadWrite.readForProcess(tooMany.getBytes(StandardCharsets.UTF_8)));
    assertTrue(components.getMessage().contains("component count"));
  }
}

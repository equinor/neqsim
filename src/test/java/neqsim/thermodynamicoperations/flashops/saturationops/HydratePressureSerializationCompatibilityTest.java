package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Field;
import java.util.zip.GZIPInputStream;
import neqsim.thermo.system.SystemSrkEos;
import org.junit.jupiter.api.Test;

/**
 * Checks released pressure-flash streams against the inserted temperature-flash superclass.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class HydratePressureSerializationCompatibilityTest {
  /**
   * Restores defaults when reading a stream written by the published 3.30.0 JAR.
   *
   * @throws Exception if the fixture cannot be read
   */
  @Test
  void readsPublishedPressureFlashWithUninitializedDiagnostics() throws Exception {
    // GitHub v3.30.0 release asset neqsim-3.30.0.jar SHA-256:
    // 4a5c9f993302fe59ffb0aceb189ca9c9a8751e03d8b03b9a5ba2161c01d95aa2.
    // Uncompressed stream SHA-256: 7dd76fe5dcfce775f1822093496ad06ca7146e72a21fd6fa8173992c92d344d2.
    // SRK methane/water system at 278.15 K and 30 bara.
    InputStream fixture = getClass().getResourceAsStream("/hydrate-pressure-v3.30.0.ser.gz");
    assertNotNull(fixture);
    try (ObjectInputStream input = new ObjectInputStream(new GZIPInputStream(fixture))) {
      HydrateFormationPressureFlash restored = (HydrateFormationPressureFlash) input.readObject();
      assertFalse(restored.isConverged());
      assertTrue(Double.isNaN(restored.getLastResidual()));
    }
  }

  /**
   * Confirms that current streams retain stored state rather than resetting it.
   *
   * @throws Exception if serialization fails
   */
  @Test
  void currentStreamRetainsResidual() throws Exception {
    HydrateFormationPressureFlash flash = new HydrateFormationPressureFlash(new SystemSrkEos(278.15, 30.0));
    Field residual = HydrateFormationTemperatureFlash.class.getDeclaredField("lastResidual");
    residual.setAccessible(true);
    residual.setDouble(flash, 0.125);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(flash);
    }
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      HydrateFormationPressureFlash restored = (HydrateFormationPressureFlash) input.readObject();
      assertEquals(0.125, restored.getLastResidual(), 0.0);
    }
  }
}

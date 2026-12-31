package neqsim.util.serialization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import java.io.ObjectInputStream;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import neqsim.process.controllerdevice.structure.SplitRangeControllerStructure;
import neqsim.process.equipment.valve.SafetyValve;
import org.junit.jupiter.api.Test;

/**
 * Reads fixtures written by the GitHub 3.31.0 JAR (SHA-256
 * dc3ef39e00eb6b5cf743015f1ad7826205b36e7dbd4dce8409984930fda7a61c).
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class SavedModel331CompatibilityTest {
  /**
   * Preserves the controller configuration across insertion of a named superclass.
   *
   * @throws Exception if the fixture cannot be read
   */
  @Test
  void restoresSplitRange() throws Exception {
    try (InputStream source = getClass().getResourceAsStream("legacy-v3.31.0-split-range.ser");
        ObjectInputStream input = new ObjectInputStream(source)) {
      SplitRangeControllerStructure split = (SplitRangeControllerStructure) input.readObject();
      assertNotNull(split.getName());
      assertEquals(3, split.getNumberOfElements());
      assertFalse(split.isActive());
    }
  }

  /**
   * Resumes a 61 bara partial lift with set, full and reseat pressures of 60, 62 and 54 bara.
   *
   * @throws Exception if the fixture cannot be read
   */
  @Test
  void resumesLegacyLiftUntilReseat() throws Exception {
    try (InputStream source = getClass().getResourceAsStream("legacy-v3.31.0-open-valve.ser.gz");
        ObjectInputStream input = new ObjectInputStream(new GZIPInputStream(source))) {
      SafetyValve valve = (SafetyValve) input.readObject();
      assertEquals(50.0, valve.getPercentValveOpening(), 1e-8);
      double[] pressures = {57.0, 54.0, 61.0, 57.0};
      double[] expected = {50.0, 0.0, 50.0, 150.0 / 7.0};
      for (int i = 0; i < pressures.length; i++) {
        valve.getInletStream().setFlowRate(2000.0, "kg/hr");
        valve.getInletStream().setPressure(pressures[i], "bara");
        valve.getInletStream().run();
        valve.runTransient(1.0, UUID.randomUUID());
        assertEquals(expected[i], valve.getPercentValveOpening(), 1e-8);
      }
    }
  }
}

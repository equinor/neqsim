package neqsim.util.serialization;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.InputStream;
import java.io.ObjectInputStream;
import neqsim.physicalproperties.interfaceproperties.solidadsorption.AdsorptionInterface;
import neqsim.process.controllerdevice.structure.ControlStructureInterface;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.valve.ValveInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.mixingrule.EosMixingRulesInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import org.junit.jupiter.api.Test;

/**
 * Verifies deserialization of interface class tokens written by published releases.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class LegacyInterfaceClassTokenCompatibilityTest {
  /**
   * Restores separately serialized class tokens for all interfaces whose default UID changed.
   *
   * @throws Exception if a fixture cannot be read
   */
  @Test
  void readsPublishedInterfaceClassTokens() throws Exception {
    // ObjectOutputStream.writeObject(interfaceClass), using the GitHub v3.30.0 release asset
    // neqsim-3.30.0.jar, SHA-256 4a5c9f993302fe59ffb0aceb189ca9c9a8751e03d8b03b9a5ba2161c01d95aa2.
    checkTokens("3.30.0", ProcessEquipmentInterface.class, ValveInterface.class, ComponentInterface.class,
        EosMixingRulesInterface.class);
    checkTokens("3.31.0", AdsorptionInterface.class, ControlStructureInterface.class, PhaseInterface.class,
        SystemInterface.class);
  }

  /**
   * Reads the release's separate ObjectOutputStream fixtures.
   *
   * @param version published version
   * @param interfaces expected class tokens
   * @throws Exception if a fixture cannot be read
   */
  private void checkTokens(String version, Class<?>... interfaces) throws Exception {
    for (Class<?> type : interfaces) {
      String name = "/neqsim/util/serialization/legacy-v" + version + "-" + type.getSimpleName() + "-class.ser";
      InputStream resource = getClass().getResourceAsStream(name);
      assertNotNull(resource, name);
      try (ObjectInputStream input = new ObjectInputStream(resource)) {
        assertSame(type, input.readObject(), name);
      }
    }
  }
}

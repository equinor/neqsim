package neqsim.process.ml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ObjectStreamClass;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.separator.Separator;

/**
 * Protects the published state-vector method descriptors during module extraction.
 *
 * @author NeqSim maintainers
 * @version 1.0
 */
class StateVectorBinaryCompatibilityTest {
  /**
   * Resolve the exact legacy JVM descriptors, including the original return type.
   *
   * @throws NoSuchMethodException if a descriptor has changed
   * @throws IllegalAccessException if a public method is no longer accessible
   */
  @Test
  void legacyDescriptorsRemainLinkable() throws NoSuchMethodException, IllegalAccessException {
    MethodHandles.Lookup lookup = MethodHandles.publicLookup();
    MethodType getter = MethodType.methodType(StateVector.class);
    Class<?>[] equipmentTypes = {Compressor.class, HeatExchanger.class, Separator.class};
    for (Class<?> type : equipmentTypes) {
      assertTrue(StateVectorProvider.class.isAssignableFrom(type));
      assertEquals(getter, lookup.findVirtual(type, "getStateVector", getter).type().dropParameterTypes(0, 1));
    }
    assertEquals(getter,
        lookup.findVirtual(StateVectorProvider.class, "getStateVector", getter).type().dropParameterTypes(0, 1));
    assertEquals(getter,
        lookup.findVirtual(EquipmentStateAdapter.class, "getStateVector", getter).type().dropParameterTypes(0, 1));
    MethodType add = MethodType.methodType(StateVector.class, String.class, double.class, String.class);
    assertEquals(add, lookup.findVirtual(StateVector.class, "add", add).type().dropParameterTypes(0, 1));
    assertEquals(1000L, ObjectStreamClass.lookup(StateVector.class).getSerialVersionUID());
  }
}

package neqsim.process.equipment.reactor.sulfurrecovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Field;
import org.junit.jupiter.api.Test;

/**
 * Tests sulfur equipment serialized before the heat-recovery superclass was introduced.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class SulfurSerializationCompatibilityTest {
  private static final String RESOURCE = "/neqsim/process/equipment/reactor/sulfurrecovery/";

  /**
   * Restores configured 3.30.0 equipment and exercises the added superclass state.
   *
   * @throws Exception if a fixture cannot be read or serialized
   */
  @Test
  void restoresLegacyBoilerAndCondenser() throws Exception {
    // Created with the GitHub v3.30.0 release asset neqsim-3.30.0.jar:
    // SHA-256 4a5c9f993302fe59ffb0aceb189ca9c9a8751e03d8b03b9a5ba2161c01d95aa2.
    ReactiveWasteHeatBoiler boiler = (ReactiveWasteHeatBoiler) readFixture("legacy-v3.30.0-sulfur-boiler.ser");
    assertEquals("legacy-boiler", boiler.getName());
    assertEquals(773.15, doubleField(boiler, "outletTemperatureK"), 1.0e-10);
    assertEquals(0.75, doubleField(boiler, "residenceTimeSeconds"), 0.0);
    assertEquals(12, intField(boiler, "numberOfCells"));
    assertEquals(0.2, doubleField(boiler, "pressureDropBar"), 0.0);

    SulfurCondenser condenser = (SulfurCondenser) readFixture("legacy-v3.30.0-sulfur-condenser.ser");
    assertEquals("legacy-condenser", condenser.getName());
    assertEquals(448.15, doubleField(condenser, "outletTemperatureK"), 1.0e-10);
    assertEquals(0.35, doubleField(condenser, "pressureDropBar"), 0.0);
    assertEquals(0.84, doubleField(condenser, "sulfurRemovalEfficiency"), 0.0);
    assertEquals(0.07, doubleField(condenser, "liquidSulfurEntrainmentFraction"), 0.0);

    for (SulfurHeatRecoveryEquipment equipment : new SulfurHeatRecoveryEquipment[] {boiler, condenser}) {
      assertTrue(Double.isNaN(equipment.getUtilitySpecification().getSupplyTemperature()));
      equipment.getUtilitySpecification().setSupplyTemperature(320.0);
      assertSame(equipment, equipment.getMechanicalDesign().getProcessEquipment());
      assertSame(equipment.getMechanicalDesign(), equipment.getMechanicalDesign());
      SulfurHeatRecoveryEquipment restored = roundTrip(equipment);
      assertEquals(320.0, restored.getUtilitySpecification().getSupplyTemperature(), 0.0);
      assertSame(restored, restored.getMechanicalDesign().getProcessEquipment());
    }
  }

  /**
   * Reads a fixture generated using the published 3.30.0 classes and public setters.
   *
   * @param name fixture file name
   * @return the restored equipment
   * @throws Exception if the fixture is missing or cannot be read
   */
  private static SulfurHeatRecoveryEquipment readFixture(String name) throws Exception {
    InputStream resource = SulfurSerializationCompatibilityTest.class.getResourceAsStream(RESOURCE + name);
    assertNotNull(resource);
    try (ObjectInputStream input = new ObjectInputStream(resource)) {
      return (SulfurHeatRecoveryEquipment) input.readObject();
    }
  }

  /**
   * Reads a persisted double field without relying on a public getter.
   *
   * @param equipment equipment under test
   * @param name field name
   * @return field value
   * @throws Exception if the field is inaccessible
   */
  private static double doubleField(Object equipment, String name) throws Exception {
    Field field = equipment.getClass().getDeclaredField(name);
    field.setAccessible(true);
    return field.getDouble(equipment);
  }

  /**
   * Reads a persisted integer field without relying on a public getter.
   *
   * @param equipment equipment under test
   * @param name field name
   * @return field value
   * @throws Exception if the field is inaccessible
   */
  private static int intField(Object equipment, String name) throws Exception {
    Field field = equipment.getClass().getDeclaredField(name);
    field.setAccessible(true);
    return field.getInt(equipment);
  }

  /**
   * Round-trips equipment in the current serialization format.
   *
   * @param equipment equipment to serialize
   * @return restored equipment
   * @throws Exception if the round-trip fails
   */
  private static SulfurHeatRecoveryEquipment roundTrip(SulfurHeatRecoveryEquipment equipment) throws Exception {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(equipment);
    }
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      return (SulfurHeatRecoveryEquipment) input.readObject();
    }
  }
}

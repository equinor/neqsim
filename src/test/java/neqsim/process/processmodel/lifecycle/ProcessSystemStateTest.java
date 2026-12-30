package neqsim.process.processmodel.lifecycle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.File;
import java.util.Arrays;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for ProcessSystemState lifecycle management.
 */
public class ProcessSystemStateTest {
  private ProcessSystem process;

  @BeforeEach
  void setUp() {
    SystemInterface fluid = new SystemSrkEos(298.15, 20.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.10);
    fluid.setMixingRule("classic");

    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(100.0, "kg/hr");
    feed.setTemperature(25.0, "C");
    feed.setPressure(20.0, "bara");

    Separator separator = new Separator("separator", feed);

    process = new ProcessSystem();
    process.setName("TestProcess");
    process.add(feed);
    process.add(separator);
    process.run();
  }

  /** Infinity differs from any finite value even when the relative tolerance overflows. */
  @Test
  void detectsNonFiniteChanges() {
    ProcessSystemState before = ProcessSystemState.fromProcessSystem(process);
    ProcessSystemState after = ProcessSystemState.fromProcessSystem(process);
    after.getEquipmentStates().get(0).getNumericProperties().put("pressure", Double.POSITIVE_INFINITY);
    assertTrue(ProcessSystemState.compare(before, after).hasChanges());
    assertFalse(ProcessSystemState.compare(after, after).hasChanges());
  }

  /** Compare every target port on a shared source port independently of the order of connections. */
  @Test
  void detectsRewiredConnections() {
    ProcessSystemState before = ProcessSystemState.fromProcessSystem(process);
    ProcessSystemState after = ProcessSystemState.fromProcessSystem(process);
    ProcessSystemState.ConnectionState first = new ProcessSystemState.ConnectionState("feed", "out", "A", "hot");
    ProcessSystemState.ConnectionState second = new ProcessSystemState.ConnectionState("feed", "out", "B", "inlet");
    before.getConnectionStates().addAll(Arrays.asList(first, second));
    after.getConnectionStates().addAll(Arrays.asList(second, first));
    assertFalse(ProcessSystemState.compare(before, after).hasChanges());
    after.getConnectionStates().remove(first);
    assertTrue(ProcessSystemState.compare(before, after).hasChanges());
    after.getConnectionStates().add(new ProcessSystemState.ConnectionState("feed", "out", "A", "cold"));
    assertTrue(ProcessSystemState.compare(before, after).hasChanges());
  }

  @Test
  void testDefaultConstructor() {
    ProcessSystemState state = new ProcessSystemState();
    assertNotNull(state);
    assertNotNull(state.getCreatedAt());
    assertNotNull(state.getEquipmentStates());
  }

  @Test
  void testFromProcessSystem() {
    ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);

    assertNotNull(state);
    assertEquals("TestProcess", state.getName());
    assertEquals("TestProcess", state.getProcessName());
    assertNotNull(state.getTimestamp());
  }

  @Test
  void testEquipmentStatesCaptured() {
    ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);

    assertFalse(state.getEquipmentStates().isEmpty());
    assertEquals(2, state.getEquipmentStates().size()); // feed and separator
  }

  @Test
  void testSetVersion() {
    ProcessSystemState state = new ProcessSystemState();
    state.setVersion("1.2.3");

    assertEquals("1.2.3", state.getVersion());
  }

  @Test
  void testSetDescription() {
    ProcessSystemState state = new ProcessSystemState();
    state.setDescription("Post-commissioning model");

    assertEquals("Post-commissioning model", state.getDescription());
  }

  @Test
  void testSetCreatedBy() {
    ProcessSystemState state = new ProcessSystemState();
    state.setCreatedBy("ESOL");

    assertEquals("ESOL", state.getCreatedBy());
  }

  @Test
  void testSetName() {
    ProcessSystemState state = new ProcessSystemState();
    state.setName("NewName");

    assertEquals("NewName", state.getName());
  }

  @Test
  void testCustomProperties() {
    ProcessSystemState state = new ProcessSystemState();
    state.setCustomProperty("revision", 5);
    state.setCustomProperty("approved", true);

    assertEquals(5, state.getCustomProperties().get("revision"));
    assertEquals(true, state.getCustomProperties().get("approved"));
  }

  @Test
  void testToJson() {
    ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);
    state.setVersion("1.0.0");

    String json = state.toJson();

    assertNotNull(json);
    assertTrue(json.contains("TestProcess"));
    assertTrue(json.contains("1.0.0"));
  }

  @Test
  void testFromJson() {
    ProcessSystemState original = ProcessSystemState.fromProcessSystem(process);
    original.setVersion("2.0.0");
    original.setDescription("Test description");

    String json = original.toJson();
    ProcessSystemState restored = ProcessSystemState.fromJson(json);

    assertEquals(original.getName(), restored.getName());
    assertEquals(original.getVersion(), restored.getVersion());
    assertEquals(original.getDescription(), restored.getDescription());
  }

  @Test
  void testSaveAndLoadFromFile(@TempDir File tempDir) {
    ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);
    state.setVersion("3.0.0");

    File file = new File(tempDir, "process_state.json");
    state.saveToFile(file.getAbsolutePath());

    assertTrue(file.exists());

    ProcessSystemState loaded = ProcessSystemState.loadFromFile(file.getAbsolutePath());

    assertNotNull(loaded);
    assertEquals(state.getName(), loaded.getName());
    assertEquals(state.getVersion(), loaded.getVersion());
  }

  @Test
  void testSaveAndLoadCompressedFile(@TempDir File tempDir) {
    ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);
    state.setVersion("4.0.0");
    state.setDescription("Compressed state test");

    File compressedFile = new File(tempDir, "process_state.neqsim");
    state.saveToCompressedFile(compressedFile);

    assertTrue(compressedFile.exists());

    // Compressed file should be smaller than uncompressed
    File uncompressedFile = new File(tempDir, "process_state.json");
    state.saveToFile(uncompressedFile);
    assertTrue(compressedFile.length() < uncompressedFile.length());

    ProcessSystemState loaded = ProcessSystemState.loadFromCompressedFile(compressedFile);

    assertNotNull(loaded);
    assertEquals(state.getName(), loaded.getName());
    assertEquals(state.getVersion(), loaded.getVersion());
    assertEquals(state.getDescription(), loaded.getDescription());
  }

  @Test
  void testSaveAndLoadCompressedFileWithStringPath(@TempDir File tempDir) {
    ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);
    state.setVersion("4.1.0");
    state.setDescription("Compressed state test with String path");

    String compressedPath = new File(tempDir, "process_state_string.neqsim").getAbsolutePath();
    state.saveToCompressedFile(compressedPath);

    ProcessSystemState loaded = ProcessSystemState.loadFromCompressedFile(compressedPath);

    assertNotNull(loaded);
    assertEquals(state.getName(), loaded.getName());
    assertEquals(state.getVersion(), loaded.getVersion());
    assertEquals(state.getDescription(), loaded.getDescription());
  }

  @Test
  void testSaveToFileAutoCompressed(@TempDir File tempDir) {
    ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);
    state.setVersion("5.0.0");

    File compressedFile = new File(tempDir, "auto_compressed.neqsim");
    state.saveToFileAuto(compressedFile);

    assertTrue(compressedFile.exists());

    ProcessSystemState loaded = ProcessSystemState.loadFromFileAuto(compressedFile);

    assertNotNull(loaded);
    assertEquals(state.getVersion(), loaded.getVersion());
  }

  @Test
  void testSaveToFileAutoUncompressed(@TempDir File tempDir) {
    ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);
    state.setVersion("6.0.0");

    File uncompressedFile = new File(tempDir, "auto_uncompressed.json");
    state.saveToFileAuto(uncompressedFile);

    assertTrue(uncompressedFile.exists());

    ProcessSystemState loaded = ProcessSystemState.loadFromFileAuto(uncompressedFile);

    assertNotNull(loaded);
    assertEquals(state.getVersion(), loaded.getVersion());
  }

  @Test
  void testLoadNonExistentCompressedFile() {
    ProcessSystemState loaded = ProcessSystemState.loadFromCompressedFile("/non/existent/path.neqsim");

    assertNull(loaded);
  }

  @Test
  void testLoadNonExistentFile() {
    ProcessSystemState loaded = ProcessSystemState.loadFromFile("/non/existent/path.json");

    assertNull(loaded);
  }

  @Test
  void testToProcessSystem() {
    ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);

    ProcessSystem restored = state.toProcessSystem();

    assertNotNull(restored);
    assertEquals(state.getName(), restored.getName());
  }

  @Test
  void testApplyTo() {
    ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);

    ProcessSystem newProcess = new ProcessSystem();
    newProcess.setName("TestProcess");

    // Should not throw
    state.applyTo(newProcess);
  }

  @Test
  void testChecksumGenerated() {
    ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);

    assertNotNull(state.getChecksum());
    assertFalse(state.getChecksum().isEmpty());
  }

  @Test
  void testValidateIntegrity() {
    ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);

    assertTrue(state.validateIntegrity());
  }

  @Test
  void testMetadata() {
    ProcessSystemState state = new ProcessSystemState();

    assertNotNull(state.getMetadata());

    ModelMetadata newMetadata = new ModelMetadata();
    state.setMetadata(newMetadata);

    assertEquals(newMetadata, state.getMetadata());
  }

  @Test
  void testLastModifiedUpdates() {
    ProcessSystemState state = new ProcessSystemState();
    java.time.Instant initialModified = state.getLastModifiedAt();

    // Force a small delay
    try {
      Thread.sleep(10);
    } catch (InterruptedException e) {
      // ignore
    }

    state.setVersion("new-version");

    assertTrue(state.getLastModifiedAt().isAfter(initialModified) || state.getLastModifiedAt().equals(initialModified));
  }

  @Test
  void testEquipmentStateFromEquipment() {
    Stream feed = (Stream) process.getUnit("feed");

    ProcessSystemState.EquipmentState eqState = ProcessSystemState.EquipmentState.fromEquipment(feed);

    assertNotNull(eqState);
    assertEquals("feed", eqState.getName());
    assertEquals("Stream", eqState.getType());
  }

  @Test
  void testEquipmentStateNumericProperties() {
    ProcessSystemState.EquipmentState eqState = new ProcessSystemState.EquipmentState();

    assertNotNull(eqState.getNumericProperties());
    assertTrue(eqState.getNumericProperties().isEmpty());
  }

  @Test
  void testEquipmentStateStringProperties() {
    ProcessSystemState.EquipmentState eqState = new ProcessSystemState.EquipmentState();

    assertNotNull(eqState.getStringProperties());
    assertTrue(eqState.getStringProperties().isEmpty());
  }

  @Test
  void testFluidStateFromFluid() {
    SystemInterface fluid = new SystemSrkEos(300.0, 25.0);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("ethane", 0.2);
    fluid.setMixingRule("classic");

    ProcessSystemState.FluidState fluidState = ProcessSystemState.FluidState.fromFluid(fluid);

    assertNotNull(fluidState);
    assertEquals(300.0, fluidState.getTemperature(), 0.001);
    assertEquals(25.0, fluidState.getPressure(), 0.001);
    assertEquals("SystemSrkEos", fluidState.getThermoModelClass());
  }

  @Test
  void testFluidStateComposition() {
    SystemInterface fluid = new SystemSrkEos(300.0, 25.0);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("ethane", 0.2);
    fluid.setMixingRule("classic");

    ProcessSystemState.FluidState fluidState = ProcessSystemState.FluidState.fromFluid(fluid);

    assertNotNull(fluidState.getComposition());
    assertEquals(2, fluidState.getComposition().size());
    assertTrue(fluidState.getComposition().containsKey("methane"));
    assertTrue(fluidState.getComposition().containsKey("ethane"));
  }

  @Test
  void testFluidStateNumberOfPhases() {
    SystemInterface fluid = new SystemSrkEos(300.0, 25.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");

    ProcessSystemState.FluidState fluidState = ProcessSystemState.FluidState.fromFluid(fluid);

    assertTrue(fluidState.getNumberOfPhases() >= 1);
  }

  @Test
  void testLowFlowBypassFieldsRoundTrip(@TempDir File tempDir) {
    // Configure bypass settings on the original process.
    process.getUnit("separator").setMinimumFlow(50.0);
    process.getUnit("separator").setLockedInactive(true);

    // Capture, save, reload.
    ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);
    String file = new File(tempDir, "bypass.json").getAbsolutePath();
    state.saveToFile(file);
    ProcessSystemState loaded = ProcessSystemState.loadFromFile(file);

    // Build a fresh process with the same equipment names and apply the loaded state.
    SystemInterface fluid2 = new SystemSrkEos(298.15, 20.0);
    fluid2.addComponent("methane", 1.0);
    fluid2.setMixingRule("classic");
    Stream feed2 = new Stream("feed", fluid2);
    feed2.setFlowRate(100.0, "kg/hr");
    Separator sep2 = new Separator("separator", feed2);
    ProcessSystem fresh = new ProcessSystem();
    fresh.setName("TestProcess");
    fresh.add(feed2);
    fresh.add(sep2);

    loaded.applyTo(fresh);

    assertEquals(50.0, fresh.getUnit("separator").getMinimumFlow(), 1e-12);
    assertTrue(fresh.getUnit("separator").isLockedInactive());
  }

  @Test
  void compareNamesTheChangedArea() {
    ProcessModel plant = new ProcessModel();
    plant.add("inlet", process);
    ProcessSystem export = new ProcessSystem();
    Stream gas = new Stream("gas", ((Stream) process.getUnit("feed")).getFluid().clone());
    Compressor compressor = new Compressor("K1", gas);
    compressor.setOutletPressure(40.0);
    export.add(gas);
    export.add(compressor);
    plant.add("export", export);
    plant.run();
    ProcessModelState before = ProcessModelState.fromProcessModel(plant);
    plant.run();
    assertFalse(ProcessModelState.compare(before, ProcessModelState.fromProcessModel(plant)).hasChanges());

    compressor.setOutletPressure(50.0);
    export.add(new Cooler("E1", compressor.getOutletStream()));
    plant.run();
    ProcessModelState.ModelDiff diff = ProcessModelState.compare(before,
        ProcessModelState.fromJson(ProcessModelState.fromProcessModel(plant).toJson()));

    assertEquals(Arrays.asList("export::E1"), diff.getAddedEquipment());
    assertTrue(diff.getRemovedEquipment().isEmpty());
    assertEquals("40.0 -> 50.0", diff.getModifiedParameters().get("export::K1.outletPressure"));
    assertTrue(diff.getChanges().stream().allMatch(change -> "export::K1".equals(change.getEquipment())));
  }
}

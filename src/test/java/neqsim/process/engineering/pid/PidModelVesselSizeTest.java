package neqsim.process.engineering.pid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import neqsim.NeqSimTest;
import neqsim.process.engineering.EngineeringProject;
import neqsim.process.engineering.NorsokOffshoreEngineeringBuilder;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.dexpi.Dexpi20PlantExportMetadata;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks that a vessel size given in the model reaches the P&amp;ID, with the calculated size as a check (Colab #974).
 *
 * @author NeqSim development team
 * @version 1.0
 */
class PidModelVesselSizeTest extends NeqSimTest {
  private static final String TAG = "20-VA-001";

  /**
   * Builds and solves an invented three-phase separation.
   *
   * @param diameter internal diameter in m, or NaN to leave it out
   * @param length tangent length in m, or NaN to leave it out
   * @param flow feed in kg/h
   * @return solved process
   */
  private static ProcessSystem process(double diameter, double length, double flow) {
    SystemSrkEos fluid = new SystemSrkEos(313.15, 30.0);
    fluid.addComponent("methane", 0.70);
    fluid.addComponent("propane", 0.05);
    fluid.addComponent("n-decane", 0.15);
    fluid.addComponent("water", 0.10);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("20-F-001", fluid);
    feed.setFlowRate(flow, "kg/hr");
    ThreePhaseSeparator vessel = new ThreePhaseSeparator(TAG, feed);
    if (!Double.isNaN(diameter)) {
      vessel.setInternalDiameter(diameter);
    }
    if (!Double.isNaN(length)) {
      vessel.setSeparatorLength(length);
    }
    ThrottlingValve valve = new ThrottlingValve("20-PV-001", vessel.getGasOutStream());
    valve.setOutletPressure(25.0, "bara");
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(vessel);
    process.add(valve);
    process.run();
    return process;
  }

  /**
   * Creates the project whose sizes are shown.
   *
   * @param process solved process
   * @return project with preliminary sizing enabled
   */
  private static EngineeringProject project(ProcessSystem process) {
    return NorsokOffshoreEngineeringBuilder.from("Separation", process, "2.0.1").projectId("PID-974")
        .registerProposedInstruments(false).build().setRevision("A").setPidSizingSchedule("40");
  }

  /** The drawing shows the given size, the calculated one is a check, and the model keeps its vessel. */
  @Test
  void showsGivenSizeAndReportsDifference() {
    ProcessSystem process = process(2.4, 12.0, 100000.0);
    PidSizing sizes = new PidSizing(project(process));
    assertEquals(2400.0, sizes.dimensions(TAG).get(PidSizing.Dimension.INSIDE_DIAMETER), 1e-9);
    assertEquals(12000.0, sizes.dimensions(TAG).get(PidSizing.Dimension.TANGENT_LENGTH), 1e-9);
    assertEquals(2, sizes.modelDimensions(TAG).size());

    PidSizing calculated = new PidSizing(project(process(Double.NaN, Double.NaN, 100000.0)));
    assertEquals(calculated.dimensions(TAG), sizes.calculatedCheck(TAG));
    String label = sizes.equipmentLabel(TAG);
    assertTrue(label.startsWith("MODEL  ID 2400 mm  /  T/T 12000 mm  (CALC. ID "), label);
    assertFalse(label.contains("PREL."), label);
    String warning = sizes.getEquipmentWarnings().get(TAG);
    assertTrue(warning.contains("ID is 2400 mm in the model"), warning);
    assertTrue(warning.contains("T/T is 12000 mm in the model"), warning);

    ThreePhaseSeparator vessel = (ThreePhaseSeparator) process.getUnit(TAG);
    assertEquals(2.4, vessel.getInternalDiameter(), 0.0);
    assertEquals(12.0, vessel.getSeparatorLength(), 0.0);
  }

  /** Without a given size the calculated one remains a preliminary proposal without a warning. */
  @Test
  void keepsPreliminarySizeWhenNothingIsGiven() {
    PidSizing sizes = new PidSizing(project(process(Double.NaN, Double.NaN, 100000.0)));
    assertTrue(sizes.equipmentLabel(TAG).startsWith("PREL.  ID "), sizes.equipmentLabel(TAG));
    assertFalse(sizes.equipmentLabel(TAG).contains("MODEL"));
    assertTrue(sizes.modelDimensions(TAG).isEmpty());
    assertTrue(sizes.calculatedCheck(TAG).isEmpty());
    assertTrue(sizes.getEquipmentWarnings().isEmpty());
  }

  /** A given size within one per cent of the calculated one needs no warning. */
  @Test
  void acceptsGivenSizeThatAgrees() {
    PidSizing calculated = new PidSizing(project(process(Double.NaN, Double.NaN, 100000.0)));
    double diameter = calculated.dimensions(TAG).get(PidSizing.Dimension.INSIDE_DIAMETER) / 1000 * 1.005;
    double length = calculated.dimensions(TAG).get(PidSizing.Dimension.TANGENT_LENGTH) / 1000 * 0.995;
    PidSizing sizes = new PidSizing(project(process(diameter, length, 100000.0)));
    assertTrue(sizes.equipmentLabel(TAG).startsWith("MODEL"));
    assertTrue(sizes.getEquipmentWarnings().isEmpty(), sizes.getEquipmentWarnings().toString());
  }

  /** A missing length is calculated, marked as preliminary and reported, since the simulation uses another one. */
  @Test
  void marksEachDimensionWithItsOwnOrigin() {
    PidSizing sizes = new PidSizing(project(process(2.4, Double.NaN, 100000.0)));
    assertEquals(2400.0, sizes.dimensions(TAG).get(PidSizing.Dimension.INSIDE_DIAMETER), 1e-9);
    String label = sizes.equipmentLabel(TAG);
    assertTrue(label.startsWith("MODEL  ID 2400 mm  /  PREL.  T/T "), label);
    String warning = sizes.getEquipmentWarnings().get(TAG);
    assertTrue(warning.contains("T/T is not given in the model"), warning);
    assertTrue(warning.contains("the simulation uses 5000 mm"), warning);
  }

  /** A complete given size is shown also when there is no flow to check it with. */
  @Test
  void showsGivenSizeWhenTheCheckIsNotPossible() {
    ProcessSystem process = process(2.4, 12.0, 100000.0);
    ((Stream) process.getUnit("20-F-001")).setFlowRate(0.0, "kg/hr");
    PidSizing sizes = new PidSizing(project(process));
    assertTrue(sizes.getEquipmentHolds().isEmpty(), sizes.getEquipmentHolds().toString());
    assertEquals("MODEL  ID 2400 mm  /  T/T 12000 mm", sizes.equipmentLabel(TAG));
    assertTrue(sizes.getEquipmentWarnings().get(TAG).contains("not checked: Positive inlet flow required"));

    ProcessSystem incomplete = process(2.4, Double.NaN, 100000.0);
    ((Stream) incomplete.getUnit("20-F-001")).setFlowRate(0.0, "kg/hr");
    PidSizing held = new PidSizing(project(incomplete));
    assertEquals("EQUIPMENT SIZE: HOLD", held.equipmentLabel(TAG));
  }

  /** After the user has resized the vessel itself, its dimensions are calculated ones. */
  @Test
  void doesNotCallAResizedVesselGiven() {
    ProcessSystem process = process(2.4, 12.0, 100000.0);
    ((ThreePhaseSeparator) process.getUnit(TAG)).getMechanicalDesign().calcDesign();
    PidSizing sizes = new PidSizing(project(process));
    assertTrue(sizes.equipmentLabel(TAG).startsWith("PREL.  ID "), sizes.equipmentLabel(TAG));
  }

  /**
   * The issued drawing, the finding list, the sizing register and the native exchange all carry the given size.
   *
   * @param directory output directory
   * @throws Exception if the package cannot be exported or read
   */
  @Test
  void issuesGivenSizeInTheWholePackage(@TempDir Path directory) throws Exception {
    ProcessSystem process = process(2.4, 12.0, 100000.0);
    EngineeringProject project = project(process);
    PidDesignModel pid = PidDesignSynthesizer.synthesize(project, new PidDesignBasis("COMPLETE-PROPOSALS", "20"),
        NorsokPidRuleCatalog.controlAndInstrumentation());
    Dexpi20PlantExportMetadata metadata = Dexpi20PlantExportMetadata
        .builder("2026-12-28T00:00:00Z", "NeqSim", "NeqSim", "test")
        .plantProperty(Dexpi20PlantExportMetadata.PlantProperty.PROCESS_PLANT_NAME, "Separation").build();
    Path target = ProfessionalPidPackageExporter.export(project, pid, PidSimulationBindings.from(project, pid),
        metadata, directory.resolve("package"));
    String svg = read(target, "drawings/pid-sheet-001.svg");
    assertTrue(svg.contains("MODEL  ID 2400 mm  /  T/T 12000 mm  (CALC. ID "));
    assertTrue(read(target, "pid-drawing-content-report.json").contains("EQUIPMENT_SIZE_CHECK"));
    String readiness = read(target, "professional-pid-readiness.json");
    assertTrue(readiness.contains("\"drawingHasNoErrors\": true"), readiness);
    assertTrue(read(target, "pid-sizing.json").contains("\"calculatedChecks\""));
    String dexpi = read(target, "plant.dexpi.xml");
    assertTrue(dexpi.contains("<Double>2400.0</Double>"));
    assertTrue(dexpi.contains("Dimensions given in the process model. ID is 2400 mm in the model"));
  }

  /**
   * Reads one package file.
   *
   * @param target package directory
   * @param name relative file name
   * @return text of the file
   * @throws Exception if the file cannot be read
   */
  private static String read(Path target, String name) throws Exception {
    return new String(Files.readAllBytes(target.resolve(name)), StandardCharsets.UTF_8);
  }
}

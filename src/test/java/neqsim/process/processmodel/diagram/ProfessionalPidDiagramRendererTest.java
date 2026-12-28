package neqsim.process.processmodel.diagram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.NeqSimTest;
import neqsim.process.engineering.EngineeringProject;
import neqsim.process.engineering.NorsokOffshoreEngineeringBuilder;
import neqsim.process.engineering.model.EngineeringDiagramConventionRegister;
import neqsim.process.engineering.model.EngineeringDiagramDocumentSet;
import neqsim.process.engineering.model.EngineeringDiagramDocumentSet.ContentProfile;
import neqsim.process.engineering.pid.NorsokPidRuleCatalog;
import neqsim.process.engineering.pid.PidDesignBasis;
import neqsim.process.engineering.pid.PidDesignModel;
import neqsim.process.engineering.pid.PidDesignSynthesizer;
import neqsim.process.engineering.pid.PidSimulationBindings;
import neqsim.process.engineering.pid.PidElement;
import neqsim.process.engineering.pid.PidElementType;
import neqsim.process.measurementdevice.LevelTransmitter;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Regression checks for native professional symbol semantics, pagination and explicit ISO-review gaps.
 *
 * @author NeqSim development team
 * @version 1.0
 */
public class ProfessionalPidDiagramRendererTest extends NeqSimTest {
  /** Verifies sensing touches a dished head and the straight vertical shell, rather than its bounding box. */
  @Test
  void sensingTapIntersectsActualVesselHull() {
    NativeEngineeringDiagramRenderer.Point horizontal = ProfessionalPidSymbolLibrary.vesselSensingTap(320, 280, 100, 60,
        262);
    assertEquals(364, horizontal.x, .15);
    assertEquals(262, horizontal.y, 1e-12);
    NativeEngineeringDiagramRenderer.Point vertical = ProfessionalPidSymbolLibrary.vesselSensingTap(320, 280, 46, 90,
        280);
    assertEquals(343, vertical.x, 1e-12);
    assertEquals(280, vertical.y, 1e-12);
  }

  /** Ensures source orientation is used instead of assigning all vessels a vertical generic box. */
  @Test
  void respectsVesselOrientationAndEquipmentFamily() {
    Separator separator = new Separator("20-V-101");
    assertEquals(ProfessionalPidSymbolLibrary.Family.HORIZONTAL_VESSEL, ProfessionalPidSymbolLibrary.family(separator));
    separator.setOrientation("vertical");
    assertEquals(ProfessionalPidSymbolLibrary.Family.VERTICAL_VESSEL, ProfessionalPidSymbolLibrary.family(separator));
    assertEquals(ProfessionalPidSymbolLibrary.Family.COMPRESSOR,
        ProfessionalPidSymbolLibrary.family(new Compressor("20-K-101")));
    assertEquals(ProfessionalPidSymbolLibrary.Family.CHECK_VALVE,
        ProfessionalPidSymbolLibrary.family(new neqsim.process.equipment.valve.CheckValve("NRV")));
    assertEquals(ProfessionalPidSymbolLibrary.Family.RELIEF_VALVE,
        ProfessionalPidSymbolLibrary.family(new neqsim.process.equipment.valve.SafetyReliefValve("PSV")));
    // An actuated shutdown valve is drawn with its ISA-5.1 actuator; a control-tagged valve keeps its control symbol.
    assertEquals(ProfessionalPidSymbolLibrary.Family.SHUTDOWN_VALVE,
        ProfessionalPidSymbolLibrary.family(new neqsim.process.equipment.valve.ESDValve("SDV")));
    assertEquals(ProfessionalPidSymbolLibrary.Family.CONTROL_VALVE,
        ProfessionalPidSymbolLibrary.family(new neqsim.process.equipment.valve.ESDValve("30-PCV-101")));
    assertEquals(ProfessionalPidSymbolLibrary.Family.UNMAPPED,
        ProfessionalPidSymbolLibrary.family(new neqsim.process.equipment.expander.Expander("EXP")));
  }

  /**
   * Exercises real source-connected generation and bounds every retained text envelope.
   */
  @Test
  @SuppressWarnings("unchecked")
  void rendersSourceConnectionsAndRetainsUnspecifiedDesignData() {
    EngineeringProject project = project();
    PidDesignModel pid = PidDesignSynthesizer.synthesize(project, new PidDesignBasis("COMPLETE", "20"),
        NorsokPidRuleCatalog.completeProposals());
    EngineeringDiagramDocumentSet documents = ProcessDiagramDocumentSetAdapter.fromProcessSystem(
        project.getEngineeringProcessSystem(), project.getProjectId(), project.getRevision(), "PID-ISO-001",
        project.getName(), ContentProfile.PID);
    ProfessionalPidDiagramRenderer renderer = new ProfessionalPidDiagramRenderer(project, pid,
        PidSimulationBindings.from(project, pid), documents, new EngineeringDiagramConventionRegister());
    NativeEngineeringDiagramRenderer.Result result = renderer.render();
    assertTrue(result.isComplete(), new com.google.gson.Gson().toJson(result.getDiagnostics()));
    assertTrue(result.getSvgBySheetId().size() >= 2);
    String svg = result.getSvgBySheetId().values().iterator().next();
    assertTrue(svg.contains("width=\"841mm\""));
    assertTrue(svg.contains("data-symbol-family=\"HORIZONTAL_VESSEL\""));
    assertTrue(svg.contains("ISO 15519 / ISO 10628 basis"));
    assertTrue(svg.contains("DN:HOLD"));
    assertTrue(svg.contains("FA:HOLD"));
    assertTrue(svg.contains("20-K-101 / PID-002"));
    assertFalse(svg.contains("Proposed functional links (not process piping)"));
    assertTrue(new String(result.getPdf(), java.nio.charset.StandardCharsets.ISO_8859_1).startsWith("%PDF"));
    JsonObject report = JsonParser.parseString(renderer.getContentReportJson()).getAsJsonObject();
    assertFalse(report.get("fitnessForConstruction").getAsBoolean());
    for (String standard : new String[] {"ISO 15519-1:2010", "ISO 15519-2:2015"}) {
      assertTrue(report.getAsJsonArray("standardsBasis").contains(new com.google.gson.JsonPrimitive(standard)));
      assertEquals("CONTROLLED_REQUIREMENTS_REVIEW_REQUIRED",
          report.getAsJsonObject("standardsAssessment").get(standard).getAsString());
    }
    assertEquals("REQUIRES_CONTROLLED_STANDARD_AND_DISCIPLINE_REVIEW",
        report.get("isoConformanceStatus").getAsString());
    assertEquals(pid.getElements().size(), report.getAsJsonArray("representedProposalTags").size());
    assertTrue(report.getAsJsonArray("holds").size() > 0);
    for (Map<String, Object> layout : renderer.getLayoutSpecifications().values()) {
      for (Map<String, Object> label : (java.util.List<Map<String, Object>>) layout.get("labels")) {
        double[] bounds = (double[]) label.get("bbox");
        assertTrue(bounds[0] >= 10);
        assertTrue(bounds[1] >= 10);
        assertTrue(bounds[0] + bounds[2] <= 831);
        assertTrue(bounds[1] + bounds[3] <= 584);
        assertTrue(((Number) label.get("font_size")).doubleValue() >= 2.5);
      }
    }
  }

  /** Tests that rendering output is deterministic for the same controlled source. */
  @Test
  void repeatsExactlyForSameSourceAndRevision() {
    EngineeringProject project = project();
    PidDesignModel pid = PidDesignSynthesizer.synthesize(project, new PidDesignBasis("COMPLETE", "20"),
        NorsokPidRuleCatalog.controlAndInstrumentation());
    EngineeringDiagramDocumentSet documents = ProcessDiagramDocumentSetAdapter.fromProcessSystem(
        project.getEngineeringProcessSystem(), project.getProjectId(), project.getRevision(), "PID-ISO-001",
        project.getName(), ContentProfile.PID);
    PidSimulationBindings bindings = PidSimulationBindings.from(project, pid);
    ProfessionalPidDiagramRenderer first = new ProfessionalPidDiagramRenderer(project, pid, bindings, documents,
        new EngineeringDiagramConventionRegister());
    ProfessionalPidDiagramRenderer second = new ProfessionalPidDiagramRenderer(project, pid, bindings, documents,
        new EngineeringDiagramConventionRegister());
    assertEquals(first.render().getSvgBySheetId(), second.render().getSvgBySheetId());
    assertEquals(first.getContentReportJson(), second.getContentReportJson());
  }

  /** Verifies that the PFD shares native source symbols and omits proposed instrumentation. */
  @Test
  void rendersSourceOnlyPfdWithOperatingData() {
    EngineeringProject project = project();
    PidDesignModel pid = PidDesignSynthesizer.synthesize(project, new PidDesignBasis("COMPLETE", "20"),
        NorsokPidRuleCatalog.completeProposals());
    EngineeringDiagramDocumentSet documents = ProcessDiagramDocumentSetAdapter.fromProcessSystem(
        project.getEngineeringProcessSystem(), project.getProjectId(), project.getRevision(), "PFD-ISO-001",
        project.getName(), ContentProfile.PFD);
    ProfessionalPidDiagramRenderer renderer = new ProfessionalPidDiagramRenderer(project, pid,
        PidSimulationBindings.from(project, pid), documents, new EngineeringDiagramConventionRegister());
    NativeEngineeringDiagramRenderer.Result result = renderer.renderProcessFlowOverview();
    assertTrue(result.isComplete(), new com.google.gson.Gson().toJson(result.getDiagnostics()));
    assertEquals(1, result.getSvgBySheetId().size());
    String svg = result.getSvgBySheetId().values().iterator().next();
    assertTrue(svg.contains("data-symbol-family=\"COMPRESSOR\""));
    assertTrue(svg.contains("shaft power"));
    assertTrue(svg.contains("STREAM DATA"));
    assertFalse(svg.contains("data-symbol-family=\"FIELD_INSTRUMENT\""));
  }

  /** Serial valves without an equipment sheet are drawn on a piping connection sheet. */
  @Test
  void drawsSerialSourceValvesOnPipingSheet() {
    ProcessSystem process = project().getEngineeringProcessSystem();
    neqsim.process.equipment.valve.ThrottlingValve first = new neqsim.process.equipment.valve.ThrottlingValve("V1",
        process.getUnit("20-K-101").getOutletStreams().get(0));
    neqsim.process.equipment.valve.ThrottlingValve second = new neqsim.process.equipment.valve.ThrottlingValve("V2",
        first.getOutletStream());
    process.add(first);
    process.add(second);
    process.run();
    EngineeringProject project = NorsokOffshoreEngineeringBuilder.from("Serial valve regression", process, "2.0.1")
        .projectId("SERIAL-ISO").registerProposedInstruments(false).build();
    PidDesignModel pid = new PidDesignModel(project.getProjectId(), "SOURCE-COVERAGE");
    EngineeringDiagramDocumentSet documents = ProcessDiagramDocumentSetAdapter.fromProcessSystem(process,
        project.getProjectId(), project.getRevision(), "SOURCE-001", project.getName(), ContentProfile.PID);
    ProfessionalPidDiagramRenderer renderer = new ProfessionalPidDiagramRenderer(project, pid,
        PidSimulationBindings.from(project, pid), documents, new EngineeringDiagramConventionRegister());
    NativeEngineeringDiagramRenderer.Result result = renderer.render();
    assertEquals(java.util.Collections.emptyList(), renderer.getUndrawnItems());
    assertTrue(result.getDiagnostics().stream().noneMatch(d -> "ERROR".equals(String.valueOf(d.getSeverity()))),
        new com.google.gson.Gson().toJson(result.getDiagnostics()));
    String piping = String.join("", result.getSvgBySheetId().values());
    assertTrue(piping.contains("Piping connections"));
    assertTrue(piping.contains(">V2<"));
    renderer = new ProfessionalPidDiagramRenderer(project, pid, PidSimulationBindings.from(project, pid), documents,
        new EngineeringDiagramConventionRegister());
    result = renderer.renderProcessFlowOverview();
    assertFalse(result.isComplete());
    assertTrue(result.getDiagnostics().stream().anyMatch(d -> "PFD_UNREPRESENTED_EQUIPMENT".equals(d.getCode())));
  }

  /**
   * Checks pagination, physical ordering, reciprocal continuations, and both takeoffs independently of branch index.
   */
  @Test
  @SuppressWarnings("unchecked")
  void drawsSeriesValvesAndBothReliefTakeoffs() {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 40);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("n-heptane", 0.1);
    ProcessSystem process = new ProcessSystem();
    Stream feed = new Stream("WELL", fluid);
    process.add(feed);
    StreamInterface previous = feed;
    for (int i = 1; i <= 4; i++) {
      ESDValve valve = new ESDValve("V" + i, previous);
      process.add(valve);
      previous = valve.getOutletStream();
    }
    Splitter inletTee = new Splitter("INLET-TEE", previous, 2);
    inletTee.setSplitFactors(new double[] {0.01, 0.99});
    process.add(inletTee);
    SafetyValve inletRelief = new SafetyValve("RV-A", inletTee.getSplitStream(0));
    inletRelief.setPressureSpec(66.5);
    process.add(inletRelief);
    ESDValve isolation = new ESDValve("ISOLATION", inletTee.getSplitStream(1));
    process.add(isolation);
    Separator vessel = new Separator("VESSEL", isolation.getOutletStream());
    process.add(vessel);
    Splitter gasTee = new Splitter("GAS-TEE", vessel.getGasOutStream(), 2);
    gasTee.setSplitFactors(new double[] {0.99, 0.01});
    process.add(gasTee);
    SafetyValve gasRelief = new SafetyValve("RV-B", gasTee.getSplitStream(1));
    process.add(gasRelief);
    process.add(new PressureTransmitter("PT-IN", isolation.getInletStreams().get(0)));
    process.run();
    EngineeringProject project = NorsokOffshoreEngineeringBuilder.from("Two relief branches", process, "2.0.1")
        .projectId("TRAINS").registerProposedInstruments(false).build();
    PidDesignModel pid = new PidDesignModel(project.getProjectId(), "SOURCE-COVERAGE");
    PidElement shutdown = new PidElement("SD", "SD", PidElementType.SAFETY_FUNCTION).equipment("V2");
    for (String name : new String[] {"V1", "V2", "V3"}) {
      pid.add(new PidElement(name, name, PidElementType.SHUTDOWN_VALVE).equipment(name));
      shutdown.connect(name);
    }
    pid.add(shutdown);
    pid.add(new PidElement("PT-IN", "PT-IN", PidElementType.MEASUREMENT).equipment("ISOLATION").connect("SD"));
    PidSimulationBindings bindings = PidSimulationBindings.from(project, pid);
    for (String name : new String[] {"V1", "V2", "V3"}) {
      bindings.bindEquipment(name, name);
    }
    bindings.bindMeasurement("PT-IN", "PT-IN");
    EngineeringDiagramDocumentSet documents = ProcessDiagramDocumentSetAdapter.fromProcessSystem(process,
        project.getProjectId(), project.getRevision(), "TR-001", project.getName(), ContentProfile.PID);
    ProfessionalPidDiagramRenderer renderer = new ProfessionalPidDiagramRenderer(project, pid, bindings, documents,
        new EngineeringDiagramConventionRegister());
    NativeEngineeringDiagramRenderer.Result result = renderer.render();
    assertTrue(result.isComplete(), new com.google.gson.Gson().toJson(result.getDiagnostics()));
    Map<String, String> materialEdges = new HashMap<String, String>();
    Set<String> actual = new HashSet<String>();
    for (Map<String, Object> layout : renderer.getLayoutSpecifications().values()) {
      for (Map<String, Object> edge : (List<Map<String, Object>>) layout.get("edges")) {
        materialEdges.put(edge.get("from") + " -> " + edge.get("to"), (String) edge.get("stream"));
      }
      for (Map<String, Object> node : (List<Map<String, Object>>) layout.get("nodes")) {
        if (!"boundary".equals(node.get("kind"))) {
          assertTrue(actual.add((String) node.get("tag")), "Duplicate symbol " + node.get("tag"));
        }
      }
    }
    assertEquals(12, actual.size());
    assertTrue(String.join("", result.getSvgBySheetId().values()).contains("SIM SET:66.50 bara"));
    assertTrue(actual.contains("SD"));
    assertTrue(actual.contains("PT-IN"));
    assertFalse(renderer.getContentReportJson().contains("SIGNAL_CONTINUATION_INCOMPLETE"));
    assertFalse(renderer.getContentReportJson().contains("PID_ATTACHMENT_HOLD"));
    String sensorDetail = result.getSvgBySheetId().entrySet().stream()
        .filter(entry -> entry.getValue().contains("detail-source:PT-IN")).findFirst().get().getValue();
    assertTrue(sensorDetail.contains("INLET-TEE / PID-004"));
    assertTrue(sensorDetail.contains("ISOLATION / PID-005"));
    for (int i = 1; i <= 4; i++) {
      String id = "SG-00" + i + "/PID-";
      int printed = 0;
      for (Map<String, Object> layout : renderer.getLayoutSpecifications().values()) {
        for (Map<String, Object> label : (List<Map<String, Object>>) layout.get("labels")) {
          if (label.get("text").toString().contains(id)) {
            printed++;
          }
        }
      }
      assertEquals(2, printed, "Missing peer reference for " + id);
    }
    assertEquals(process.getUnit("V1").getOutletStreams().get(0).getName(), materialEdges.get("V1 -> V2"));
    assertEquals(process.getUnit("V2").getOutletStreams().get(0).getName(), materialEdges.get("V2 -> V3"));
    String continued = process.getUnit("V3").getOutletStreams().get(0).getName();
    assertEquals(continued, materialEdges.get("V3 -> out:" + continued));
    assertEquals(continued, materialEdges.get("in:" + continued + " -> V4"));
    assertEquals(previous.getName(), materialEdges.get("in:" + previous.getName() + " -> INLET-TEE"));
    assertEquals(inletTee.getSplitStream(0).getName(), materialEdges.get("INLET-TEE -> RV-A"));
    String normal = inletTee.getSplitStream(1).getName();
    assertEquals(normal, materialEdges.get("INLET-TEE -> out:" + normal));
    assertEquals(normal, materialEdges.get("in:" + normal + " -> ISOLATION"));
    assertEquals(gasTee.getSplitStream(1).getName(), materialEdges.get("GAS-TEE -> RV-B"));
    assertEquals(gasTee.getSplitStream(0).getName(),
        materialEdges.get("GAS-TEE -> out:" + gasTee.getSplitStream(0).getName()));
    assertEquals(inletRelief.getOutletStream().getName(),
        materialEdges.get("RV-A -> out:" + inletRelief.getOutletStream().getName()));
    String sheets = String.join("", result.getSvgBySheetId().values());
    assertTrue(sheets.contains("V3 / PID-002"));
    assertTrue(sheets.contains("V4 / PID-003"));

    // An added, independently consuming normal branch is not a relief takeoff; it is drawn as ordinary piping.
    process.add(new ESDValve("OTHER", inletTee.getSplitStream(1)));
    process.run();
    EngineeringProject splitProject = NorsokOffshoreEngineeringBuilder.from("Ambiguous branch", process, "2.0.1")
        .projectId("AMBIGUOUS").registerProposedInstruments(false).build();
    PidDesignModel splitPid = new PidDesignModel(splitProject.getProjectId(), "SOURCE-COVERAGE");
    EngineeringDiagramDocumentSet splitDocuments = ProcessDiagramDocumentSetAdapter.fromProcessSystem(process,
        splitProject.getProjectId(), splitProject.getRevision(), "TR-002", splitProject.getName(), ContentProfile.PID);
    ProfessionalPidDiagramRenderer splitRenderer = new ProfessionalPidDiagramRenderer(splitProject, splitPid,
        PidSimulationBindings.from(splitProject, splitPid), splitDocuments, new EngineeringDiagramConventionRegister());
    NativeEngineeringDiagramRenderer.Result split = splitRenderer.render();
    assertEquals(java.util.Collections.emptyList(), splitRenderer.getUndrawnItems());
    assertTrue(split.getDiagnostics().stream().noneMatch(d -> "PID_SYMBOL_UNMAPPED".equals(d.getCode())));
    assertTrue(String.join("", split.getSvgBySheetId().values()).contains(">OTHER<"));
  }

  /** Every unit and every proposed item of a branched process must be on a sheet, with each material line drawn. */
  @Test
  void showsEveryUnitAndItemOfBranchedProcess() {
    ProcessSystem process = project().getEngineeringProcessSystem();
    StreamInterface gas = process.getUnit("20-K-101").getOutletStreams().get(0);
    neqsim.process.equipment.splitter.Splitter tee = new neqsim.process.equipment.splitter.Splitter("TEE-3", gas, 3);
    tee.setSplitFactors(new double[] {0.8, 0.15, 0.05});
    process.add(tee);
    neqsim.process.equipment.valve.ThrottlingValve second = new neqsim.process.equipment.valve.ThrottlingValve("PV-2",
        tee.getSplitStream(1));
    second.setOutletPressure(20.0);
    process.add(second);
    neqsim.process.equipment.valve.ThrottlingValve third = new neqsim.process.equipment.valve.ThrottlingValve("PV-3",
        tee.getSplitStream(2));
    third.setOutletPressure(20.0);
    process.add(third);
    neqsim.process.equipment.mixer.Mixer mixer = new neqsim.process.equipment.mixer.Mixer("MIX-1");
    mixer.addStream(second.getOutletStream());
    mixer.addStream(third.getOutletStream());
    process.add(mixer);
    process.add(new neqsim.process.equipment.valve.RuptureDisk("RD-1", mixer.getOutletStream()));
    process.run();
    EngineeringProject project = NorsokOffshoreEngineeringBuilder.from("Branched process", process, "2.0.1")
        .projectId("BRANCHED").registerProposedInstruments(false).build();
    PidDesignModel pid = PidDesignSynthesizer.synthesize(project, new PidDesignBasis("COMPLETE", "20"),
        NorsokPidRuleCatalog.completeProposals());
    EngineeringDiagramDocumentSet documents = ProcessDiagramDocumentSetAdapter.fromProcessSystem(process,
        project.getProjectId(), project.getRevision(), "BR-001", project.getName(), ContentProfile.PID);
    ProfessionalPidDiagramRenderer renderer = new ProfessionalPidDiagramRenderer(project, pid,
        PidSimulationBindings.from(project, pid), documents, new EngineeringDiagramConventionRegister());
    assertThrows(IllegalStateException.class, renderer::getUndrawnItems);
    NativeEngineeringDiagramRenderer.Result result = renderer.render();
    assertEquals(java.util.Collections.emptyList(), renderer.getUndrawnItems());
    String sheets = String.join("", result.getSvgBySheetId().values());
    for (neqsim.process.equipment.ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (!(unit instanceof StreamInterface)) {
        assertTrue(sheets.contains("data-semantic-id=\"" + unit.getName() + "\""), unit.getName());
        for (StreamInterface outlet : unit.getOutletStreams()) {
          assertTrue(sheets.contains("data-semantic-id=\"" + outlet.getName()), outlet.getName());
        }
      }
    }
    for (neqsim.process.engineering.pid.PidElement element : pid.getElements()) {
      assertTrue(sheets.contains(element.getTag()), element.getTag());
    }
  }

  /** A changed vessel size must be found, clouded on its sheet and listed; an unchanged rerun must stay unchanged. */
  @Test
  void marksChangedDesignValuesSincePreviousIssue() {
    EngineeringProject project = project();
    ProcessSystem process = project.getEngineeringProcessSystem();
    Separator vessel = (Separator) process.getUnit("20-V-101");
    PidDesignModel pid = PidDesignSynthesizer.synthesize(project, new PidDesignBasis("COMPLETE", "20"),
        NorsokPidRuleCatalog.completeProposals());
    EngineeringDiagramDocumentSet first = ProcessDiagramDocumentSetAdapter.fromProcessSystem(process,
        project.getProjectId(), "A", "REV-001", project.getName(), ContentProfile.PID);
    process.run();
    EngineeringDiagramDocumentSet rerun = ProcessDiagramDocumentSetAdapter.fromProcessSystem(process,
        project.getProjectId(), "A", "REV-001", project.getName(), ContentProfile.PID);
    assertEquals(0, first.compareTo(rerun).getValueChanges().size(), first.compareTo(rerun).toJson());

    double before = vessel.getInternalDiameter();
    vessel.setInternalDiameter(before + 0.2);
    process.run();
    EngineeringDiagramDocumentSet second = ProcessDiagramDocumentSetAdapter.fromProcessSystem(process,
        project.getProjectId(), "B", "REV-001", project.getName(), ContentProfile.PID);
    ProfessionalPidDiagramRenderer renderer = new ProfessionalPidDiagramRenderer(project, pid,
        PidSimulationBindings.from(project, pid), second, new EngineeringDiagramConventionRegister());
    neqsim.process.engineering.model.EngineeringDiagramRevisionImpact impact = renderer.setRevisionBaseline(first, pid);
    assertEquals(neqsim.process.engineering.model.EngineeringDiagramRevisionImpact.Status.CHANGED, impact.getStatus());
    assertTrue(impact.getValueChanges().stream().anyMatch(c -> "20-V-101".equals(c.getTag())
        && "design.internalDiameter_m".equals(c.getName()) && Math.abs(c.getAfter() - c.getBefore() - 0.2) < 1e-9));
    String sheets = String.join("", renderer.render().getSvgBySheetId().values());
    assertEquals(1,
        impact.getValueChanges().stream().filter(c -> "design.internalDiameter_m".equals(c.getName())).count());
    assertTrue(sheets.contains("20-V-101:revision-cloud"));
    assertFalse(sheets.contains("20-K-101:revision-cloud"));
    assertTrue(sheets.contains("PREVIOUS ISSUE"));
    assertTrue(sheets.contains("Changes from revision A to "));
  }

  /** A liquid sensing location must not be silently moved onto the gas outlet. */
  @Test
  void retainsUnsupportedLiquidOutletSensingAsExplicitHold() {
    EngineeringProject project = project();
    ProcessSystem process = project.getEngineeringProcessSystem();
    Separator separator = (Separator) process.getUnit("20-V-101");
    PidDesignModel pid = new PidDesignModel(project.getProjectId(), "SENSING-LOCATION");
    pid.add(new neqsim.process.engineering.pid.PidElement("liquid-ft", "FT-LIQUID",
        neqsim.process.engineering.pid.PidElementType.MEASUREMENT).equipment(separator.getName())
        .line(separator.getLiquidOutStream().getName()).attribute("measuredVariable", "FLOW"));
    EngineeringDiagramDocumentSet documents = ProcessDiagramDocumentSetAdapter.fromProcessSystem(process,
        project.getProjectId(), project.getRevision(), "SENSE-001", project.getName(), ContentProfile.PID);
    ProfessionalPidDiagramRenderer renderer = new ProfessionalPidDiagramRenderer(project, pid,
        PidSimulationBindings.from(project, pid), documents, new EngineeringDiagramConventionRegister());
    NativeEngineeringDiagramRenderer.Result result = renderer.render();
    assertTrue(renderer.getContentReportJson().contains("LIQUID_OUTLET_SENSING_LAYOUT"));
    assertFalse(result.getSvgBySheetId().values().iterator().next().contains("sense:FT-LIQUID"));
  }

  /** Dense actual vessel sensing is paginated with reciprocal signal context instead of being omitted. */
  @Test
  @SuppressWarnings("unchecked")
  void paginatesBoundVesselMeasurementsAndPreservesConnectedFunction() {
    SystemSrkEos fluid = new SystemSrkEos(308.15, 40.0);
    fluid.addComponent("methane", .85);
    fluid.addComponent("n-heptane", .15);
    Stream feed = new Stream("FEED", fluid);
    Separator separator = new Separator("V-101", feed);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(separator);
    for (int index = 1; index <= 8; index++) {
      process.add(new LevelTransmitter(String.format("LT-%02d", Integer.valueOf(index)), separator));
    }
    process.run();
    EngineeringProject project = NorsokOffshoreEngineeringBuilder.from("Dense vessel instrumentation", process, "2.0.1")
        .projectId("DENSE-VESSEL").registerProposedInstruments(false).build().setRevision("A");
    PidDesignModel pid = new PidDesignModel(project.getProjectId(), "DENSE-VESSEL");
    for (int index = 1; index <= 8; index++) {
      String tag = String.format("LT-%02d", Integer.valueOf(index));
      PidElement measurement = new PidElement("level-" + index, tag, PidElementType.MEASUREMENT)
          .equipment(separator.getName()).attribute("sensingLocation", "VESSEL").attribute("measuredVariable", "LEVEL");
      if (index == 8) {
        measurement.connect("controller-8");
      }
      pid.add(measurement);
    }
    pid.add(new PidElement("controller-8", "LIC-08", PidElementType.CONTROLLER).equipment(separator.getName()));
    PidSimulationBindings bindings = PidSimulationBindings.from(project, pid);
    for (int index = 1; index <= 8; index++) {
      String tag = String.format("LT-%02d", Integer.valueOf(index));
      bindings.bindMeasurement(tag, tag);
    }
    EngineeringDiagramDocumentSet documents = ProcessDiagramDocumentSetAdapter.fromProcessSystem(process,
        project.getProjectId(), project.getRevision(), "DENSE-001", project.getName(), ContentProfile.PID);
    ProfessionalPidDiagramRenderer renderer = new ProfessionalPidDiagramRenderer(project, pid, bindings, documents,
        new EngineeringDiagramConventionRegister());
    NativeEngineeringDiagramRenderer.Result result = renderer.render();

    assertTrue(result.isComplete(), new com.google.gson.Gson().toJson(result.getDiagnostics()));
    assertEquals(2, result.getSvgBySheetId().size());
    assertFalse(renderer.getContentReportJson().contains("PID_ATTACHMENT_HOLD"));
    assertFalse(renderer.getContentReportJson().contains("SIGNAL_CONTINUATION_INCOMPLETE"));
    String drawing = String.join("", result.getSvgBySheetId().values());
    assertTrue(drawing.contains("DETAIL LT-05 | actual V-101 VESSEL tap | main V-101 / PID-001"));
    assertTrue(drawing.contains("DETAIL LT-08 | actual V-101 VESSEL tap | main V-101 / PID-001"));
    assertTrue(drawing.contains("LT-08 / PID-002"));
    assertTrue(drawing.contains("SG-001/PID-"));
    int represented = 0;
    for (Map<String, Object> layout : renderer.getLayoutSpecifications().values()) {
      for (Map<String, Object> node : (List<Map<String, Object>>) layout.get("nodes")) {
        String tag = String.valueOf(node.get("tag"));
        if (tag.matches("LT-[0-9]{2}")) {
          represented++;
        }
      }
    }
    assertEquals(8, represented);
  }

  /**
   * Builds the source-connected two-equipment test case.
   *
   * @return controlled synthetic project
   */
  private EngineeringProject project() {
    SystemSrkEos fluid = new SystemSrkEos(308.15, 40.0);
    fluid.addComponent("methane", .85);
    fluid.addComponent("n-heptane", .15);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("20-FEED-001", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    Separator separator = new Separator("20-V-101", feed);
    Compressor compressor = new Compressor("20-K-101", separator.getGasOutStream());
    compressor.setOutletPressure(80.0);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(separator);
    process.add(compressor);
    process.run();
    return NorsokOffshoreEngineeringBuilder.from("Synthetic ISO drawing regression", process, "2.0.1")
        .projectId("PID-ISO-REFERENCE").registerProposedInstruments(false).build().setRevision("A");
  }
}

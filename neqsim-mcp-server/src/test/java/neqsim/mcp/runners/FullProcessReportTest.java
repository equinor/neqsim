package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.costestimation.equipmentlist.EquipmentList;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.mechanicaldesign.PartialEquipmentDesign;
import neqsim.process.mechanicaldesign.VendorModuleMechanicalDesign;
import neqsim.process.processmodel.ProcessSystem;

/** Contracts for on-demand full reports through the process tool. */
class FullProcessReportTest {
  private static final String SYSTEM = "{\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":50,"
      + "\"components\":{\"methane\":1}},\"process\":[{\"type\":\"Stream\",\"name\":\"feed <A>\","
      + "\"properties\":{\"flowRate\":[100,\"kg/hr\"]}}]}";

  @Test
  void singleAreaReportPreservesExactEquipmentDataAndEscapesNames() throws IOException {
    JsonObject request = JsonParser.parseString(SYSTEM).getAsJsonObject();
    request.addProperty("includeFullReport", true);
    JsonObject response = JsonParser.parseString(ProcessRunner.run(request.toString())).getAsJsonObject();
    Map<String, String> files = unpack(response.getAsJsonObject("fullReport"));
    JsonObject snapshot = JsonParser.parseString(files.get("report.json")).getAsJsonObject();
    assertEquals(response.get("report"), snapshot.get("report"));
    assertEquals(response.get("qualityGate"), snapshot.get("qualityGate"));
    assertEquals(response.get("processDefinition"), snapshot.get("processDefinition"));
    assertTrue(files.get("index.html").contains("feed &lt;A&gt;"));
    assertFalse(files.get("index.html").contains("feed <A>"));
    assertFalse(response.getAsJsonObject("data").has("fullReport"));
  }

  @Test
  void multiAreaReportPreservesAreaIdentity() throws IOException {
    JsonObject areas = new JsonObject();
    areas.add("inlet", JsonParser.parseString(SYSTEM));
    JsonObject request = new JsonObject();
    request.add("areas", areas);
    request.addProperty("includeFullReport", true);
    JsonObject response = JsonParser.parseString(ProcessRunner.run(request.toString())).getAsJsonObject();
    JsonObject snapshot = JsonParser.parseString(unpack(response.getAsJsonObject("fullReport")).get("report.json"))
        .getAsJsonObject();
    assertEquals(response.get("report"), snapshot.get("report"));
    assertEquals(response.get("areas"), snapshot.get("areas"));
    assertEquals(response.get("convergenceReport"), snapshot.get("convergenceReport"));
  }

  @Test
  void defaultAndInvalidRequestsDoNotEmitReport() {
    JsonObject request = JsonParser.parseString(SYSTEM).getAsJsonObject();
    assertFalse(JsonParser.parseString(ProcessRunner.run(SYSTEM)).getAsJsonObject().has("fullReport"));
    request.addProperty("includeFullReport", "true");
    JsonObject invalid = JsonParser.parseString(ProcessRunner.run(request.toString())).getAsJsonObject();
    assertEquals("error", invalid.get("status").getAsString());
    assertFalse(invalid.has("fullReport"));
    request.addProperty("includeFullReport", true);
    JsonObject empty = new JsonObject();
    FullProcessReport.attachIfRequested(request, empty, null);
    assertEquals("UNAVAILABLE", empty.getAsJsonObject("fullReport").get("status").getAsString());
  }

  /** An unrecognised name or inactive register cannot silently change the physical estimate. */
  @Test
  void scopeSettingsRequireARequestedRegisterAndKnownUnitName() {
    JsonObject request = JsonParser.parseString(SYSTEM).getAsJsonObject();
    request.add("equipmentListOptions",
        JsonParser.parseString("{\"excludeUnits\":{\"misspelling\":\"duplicate model block\"}}"));
    assertTrue(Validator.validate(request.toString()).contains("requires includeEquipmentList"));
    request.addProperty("includeEquipmentList", true);
    assertTrue(Validator.validate(request.toString()).contains("UNKNOWN_EQUIPMENT_NAME"));
  }

  @Test
  void equipmentRegisterMatchesTheRequestedPhysicalScope() throws IOException {
    JsonObject request = JsonParser.parseString(SYSTEM).getAsJsonObject();
    request.getAsJsonArray("process")
        .add(JsonParser.parseString("{\"type\":\"Separator\",\"name\":\"Drum\",\"inlet\":\"feed <A>\"}"));
    request.getAsJsonArray("process")
        .add(JsonParser.parseString("{\"type\":\"Cooler\",\"name\":\"Other side\",\"inlet\":\"Drum.gasOut\"}"));
    request.addProperty("includeEquipmentList", true);
    request.add("equipmentListOptions", JsonParser.parseString("{\"tags\":{\"Drum\":\"V-101\"},"
        + "\"excludeUnits\":{\"Other side\":\"Opposite side of an existing exchanger\"}}"));
    JsonObject response = JsonParser.parseString(ProcessRunner.run(request.toString())).getAsJsonObject();
    Map<String, String> files = unpack(response.getAsJsonObject("fullReport"));
    assertEquals(5, files.size());
    assertTrue(files.get("equipment-list.xlsx").startsWith("PK"));
    assertTrue(files.get("index.html").contains("equipment-list.xlsx"));
    JsonObject equipment = JsonParser.parseString(files.get("equipment-list.json")).getAsJsonObject();
    assertEquals(1, equipment.getAsJsonArray("equipment").size());
    JsonObject drum = equipment.getAsJsonArray("equipment").get(0).getAsJsonObject();
    assertEquals("V-101", drum.get("tag").getAsString());
    assertTrue(drum.get("dryWeight_t").getAsDouble() > 0);
    assertTrue(drum.get("purchasedCostTotal").getAsDouble() > 0);
    assertTrue(equipment.get("basis").toString().contains("Opposite side"));
    assertTrue(equipment.get("basis").toString().contains("Norway offshore (assumed)"));
    assertTrue(equipment.get("basis").toString().contains("NORSOK P-002"));
  }

  /** Model item whose optional package design has no process streams. */
  private static final class PackageUnit extends ProcessEquipmentBaseClass {
    private static final long serialVersionUID = 1L;
    private MechanicalDesign design;

    /** @param name equipment name */
    PackageUnit(String name) {
      super(name);
    }

    /** {@inheritDoc} */
    @Override
    public MechanicalDesign getMechanicalDesign() {
      return design;
    }

    /** {@inheritDoc} */
    @Override
    public void run(java.util.UUID id) {
      setCalculationIdentifier(id);
    }
  }

  /** Deliberately has component geometry and weight without a complete package design. */
  private static final class CoilOnly extends MechanicalDesign implements PartialEquipmentDesign {
    private static final long serialVersionUID = 1L;

    /** @param unit model item */
    CoilOnly(PackageUnit unit) {
      super(unit);
    }

    /** {@inheritDoc} */
    @Override
    public void calcDesign() {
      setWeightTotal(150.0);
    }

    /** {@inheritDoc} */
    @Override
    public String getScopeDescription() {
      return "Process coil only; package weight and quote outstanding";
    }

    /** {@inheritDoc} */
    @Override
    public String getSizeDescription() {
      return "20 m of process coil";
    }
  }

  /** A bank of three packages has three unit weights while a reactor component remains unpriced. */
  @Test
  void registerPreservesVendorQuantityAndPartialEquipmentScope() {
    PackageUnit packageUnit = new PackageUnit("Recovery skid");
    VendorModuleMechanicalDesign bank = new VendorModuleMechanicalDesign(packageUnit, "Supplier rev B", "kg/h", 100, 2,
        1, 3, 1500);
    bank.setDesignLoad(150, 1);
    packageUnit.design = bank;
    PackageUnit coil = new PackageUnit("Fired coil");
    coil.design = new CoilOnly(coil);
    ProcessSystem process = new ProcessSystem();
    process.add(packageUnit);
    process.add(coil);
    JsonObject result = JsonParser.parseString(new EquipmentList(process).toJson()).getAsJsonObject();
    JsonObject vendor = result.getAsJsonArray("equipment").get(0).getAsJsonObject();
    JsonObject partial = result.getAsJsonArray("equipment").get(1).getAsJsonObject();
    assertEquals(2, vendor.get("operating").getAsInt());
    assertEquals(3, vendor.get("installed").getAsInt());
    assertEquals(1.5, vendor.get("dryWeight_t").getAsDouble(), 1e-12);
    assertEquals(4.5, result.getAsJsonObject("totals").get("dryWeight_t").getAsDouble(), 1e-12);
    assertTrue(vendor.get("remarks").toString().contains("Supplier rev B"));
    assertEquals("20 m of process coil", partial.get("size").getAsString());
    assertTrue(partial.get("holds").toString().contains("package weight"));
    assertTrue(partial.get("purchasedCostTotal") == null || partial.get("purchasedCostTotal").isJsonNull());
  }

  /** Project tags may refer to the integral heat exchangers emitted by the equipment register. */
  @Test
  void acceptsEnabledIntegralColumnUtilityForTagging() {
    JsonObject request = JsonParser.parseString(SYSTEM).getAsJsonObject();
    request.getAsJsonArray("process").add(JsonParser
        .parseString("{\"type\":\"DistillationColumn\",\"name\":\"Still\",\"properties\":{\"hasCondenser\":false}}"));
    request.addProperty("includeEquipmentList", true);
    request.add("equipmentListOptions", JsonParser.parseString("{\"tags\":{\"Still reboiler\":\"E-402\"}}"));
    assertFalse(Validator.validate(request.toString()).contains("UNKNOWN_EQUIPMENT_NAME"));
    request.getAsJsonObject("equipmentListOptions").getAsJsonObject("tags").addProperty("Still condenser", "E-403");
    assertTrue(Validator.validate(request.toString()).contains("UNKNOWN_EQUIPMENT_NAME"));
  }

  /** Creates an equilibrium gas/liquid stage and the packed tower declaration for its physical shell. */
  private static JsonObject packedRequest() {
    JsonObject request = JsonParser.parseString(SYSTEM).getAsJsonObject();
    JsonObject components = request.getAsJsonObject("fluid").getAsJsonObject("components");
    components.addProperty("methane", 0.9);
    components.addProperty("n-heptane", 0.1);
    request.getAsJsonArray("process")
        .add(JsonParser.parseString("{\"type\":\"Separator\",\"name\":\"Contact 1\",\"inlet\":\"feed <A>\"}"));
    request.addProperty("includeEquipmentList", true);
    request.add("equipmentListOptions",
        JsonParser.parseString("{\"packedColumns\":[{\"name\":\"TEG contactor\","
            + "\"tag\":\"T-301\",\"stages\":[\"Contact 1\"],\"packingPreset\":\"Mellapak-250Y\",\"hetpM\":0.6,"
            + "\"designFloodFraction\":0.7,\"endAllowanceM\":2.0,\"designFlowFactor\":1.1}]}"));
    return request;
  }

  /**
   * Checks that one physical packed shell, its internals and its material and cost basis reach the report.
   *
   * @throws IOException if the delivered archive cannot be read
   */
  @Test
  void groupedTowerCarriesHydraulicRatingAndPhysicalCosts() throws IOException {
    JsonObject response = JsonParser.parseString(ProcessRunner.run(packedRequest().toString())).getAsJsonObject();
    assertEquals("success", response.get("status").getAsString(), response.get("validation").toString());
    Map<String, String> files = unpack(response.getAsJsonObject("fullReport"));
    JsonObject equipment = JsonParser.parseString(files.get("equipment-list.json")).getAsJsonObject();
    assertEquals(1, equipment.getAsJsonArray("equipment").size());
    JsonObject tower = equipment.getAsJsonArray("equipment").get(0).getAsJsonObject();
    assertEquals("T-301", tower.get("tag").getAsString());
    assertEquals(2600.0, tower.get("length_mm").getAsDouble(), 1e-5);
    assertTrue(tower.get("dryWeight_t").getAsDouble() > 0);
    assertTrue(tower.get("purchasedCostTotal").getAsDouble() > 0);
    JsonObject design = tower.getAsJsonObject("packedColumnDesign");
    assertEquals("Contact 1", design.get("governingStage").getAsString());
    assertTrue(design.get("flood_pct").getAsDouble() > 0 && design.get("flood_pct").getAsDouble() <= 70.0);
    assertEquals(0.6, design.get("packedHeight_m").getAsDouble(), 1e-8);
    assertTrue(files.get("equipment-list.html").contains("T-301"));
    assertTrue(equipment.get("notListed").toString().contains("equilibrium stage of T-301"));
  }

  /** Grouping requires unambiguous stage identities, valid packing and an explicit hydraulic basis. */
  @Test
  void rejectsInvalidTowerScopeOrBasis() {
    JsonObject request = packedRequest();
    String valid = request.toString();
    for (String invalid : Arrays.asList(valid.replace("[\"Contact 1\"]", "[\"Contact 1\",\"Contact 1\"]"),
        valid.replace("[\"Contact 1\"]", "[\"Unknown stage\"]"), valid.replace("Mellapak-250Y", "unknown packing"),
        valid.replace("0.7", "1.2"), valid.replace("[\"Contact 1\"]", "[\"feed <A>\"]"))) {
      assertTrue(Validator.validate(invalid).contains("INVALID_PACKED_COLUMN"), invalid);
    }
    request.getAsJsonObject("equipmentListOptions").add("excludeUnits",
        JsonParser.parseString("{\"Contact 1\":\"Excluded stage\"}"));
    assertTrue(Validator.validate(request.toString()).contains("INVALID_PACKED_COLUMN"));
  }

  @Test
  void transportRetainsRequestedReportBeforeOptionalInlineResults() {
    int budget = ResponseSizeGuard.getMaxBytes();
    JsonObject response = new JsonObject();
    char[] content = new char[budget / 2];
    java.util.Arrays.fill(content, 'x');
    response.addProperty("fullReport", new String(content));
    response.addProperty("drawio", new String(content, 0, budget / 5));
    response.addProperty("designReport", new String(content, 0, budget / 3));
    assertTrue(ResponseSizeGuard.enforce(response, "runProcess"));
    assertTrue(response.has("fullReport"));
    assertTrue(response.has("drawio"));
    assertFalse(response.has("designReport"));
  }

  /**
   * Decodes the actual on-the-wire archive and reads both UTF-8 entries.
   *
   * @param artifact MCP artifact descriptor
   * @return entry names and contents
   * @throws IOException if decompression fails
   */
  private static Map<String, String> unpack(JsonObject artifact) throws IOException {
    assertEquals("AVAILABLE", artifact.get("status").getAsString());
    byte[] bytes = Base64.getDecoder().decode(artifact.get("content").getAsString());
    assertEquals(bytes.length, artifact.get("byteLength").getAsInt());
    Map<String, String> files = new HashMap<String, String>();
    try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(bytes))) {
      ZipEntry entry;
      while ((entry = in.getNextEntry()) != null) {
        ByteArrayOutputStream contents = new ByteArrayOutputStream();
        byte[] block = new byte[4096];
        int count;
        while ((count = in.read(block)) != -1) {
          contents.write(block, 0, count);
        }
        files.put(entry.getName(), new String(contents.toByteArray(), StandardCharsets.UTF_8));
      }
    }
    return files;
  }
}

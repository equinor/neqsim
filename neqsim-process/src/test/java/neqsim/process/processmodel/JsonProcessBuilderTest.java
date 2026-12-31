package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import neqsim.process.equipment.absorber.SimpleTEGAbsorber;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.CompressorDriver;
import neqsim.process.equipment.compressor.DriverType;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.energy.ElectricMotor;
import neqsim.process.equipment.heatexchanger.AirCooler;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.pipeline.WaterHammerPipe;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.SetPoint;
import neqsim.process.equipment.util.SpreadsheetBlock;
import neqsim.process.equipment.util.UnisimCalculator;
import neqsim.process.equipment.valve.SafetyReliefValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for JsonProcessBuilder — building ProcessSystem from JSON definitions.
 *
 * @author Even Solbraa
 */
class JsonProcessBuilderTest {
  /**
   * A closed liquid loop without makeup evaporates into the gas and converges empty. The result must say so, and must
   * stay silent when the return keeps its flow.
   */
  @Test
  void warnsWhenAClosedLoopDrains() {
    for (double returnFlow : new double[] {500.0, 0.0}) {
      String feedHeptane = returnFlow > 0.0 ? "0.0" : "0.05";
      SimulationResult result = ProcessSystem.fromJsonAndRun(
          "{\"fluid\":{\"model\":\"SRK\",\"temperature\":303.15,\"pressure\":50,\"mixingRule\":\"classic\",\"components\":{"
              + "\"methane\":0.95,\"n-heptane\":0.05}},\"process\":["
              + "{\"type\":\"Stream\",\"name\":\"gas\",\"composition\":{\"methane\":0.95,\"n-heptane\":" + feedHeptane
              + "},\"properties\":{\"flowRate\":[100000,\"kg/hr\"]}},"
              + "{\"type\":\"Stream\",\"name\":\"solvent\",\"composition\":{\"methane\":0.0,\"n-heptane\":1.0},"
              + "\"properties\":{\"flowRate\":[500,\"kg/hr\"]}},"
              + "{\"type\":\"Separator\",\"name\":\"contactor\",\"inlets\":[\"gas\",\"solvent\"]},"
              + "{\"type\":\"Splitter\",\"name\":\"purge\",\"inlet\":\"contactor.liquidOut\",\"properties\":{"
              + "\"splitFactors\":[0.5,0.5]}},"
              + "{\"type\":\"Recycle\",\"name\":\"solvent recycle\",\"inlet\":\"purge.split0\",\"outlet\":\"solvent\"}]}");
      String warnings = String.valueOf(result.getWarnings());
      double left = ((StreamInterface) result.getProcessSystem().getUnit("solvent")).getFlowRate("kg/hr");
      if (returnFlow > 0.0) {
        assertEquals(0.0, left, 1.0e-6);
        assertTrue(warnings.contains("'solvent recycle' converged without flow"), warnings);
        assertTrue(warnings.contains("500.0 kg/hr") && warnings.contains("makeup"), warnings);
      } else {
        assertTrue(left > 1000.0, "return flow " + left);
        assertFalse(warnings.contains("converged without flow"), warnings);
      }
    }
  }

  private static String embeddedE300Deck() {
    return "METRIC\n\nNCOMPS\n3 /\n\nEOS\nPR /\nPRLKCORR\n\n" + "CNAMES\nC1\nOilPseudo*\nC7plus /\n\n"
        + "TCRIT\n190.560\n640.000\n700.000 /\n\n" + "PCRIT\n45.9900\n20.0000\n18.0000 /\n\n"
        + "ACF\n0.011000\n0.720000\n0.850000 /\n\n" + "MW\n16.043\n180.000\n230.000 /\n\n"
        + "PARACHOR\n77.000\n240.000\n290.000 /\n\n" + "SSHIFT\n0.000000\n0.045000\n0.055000 /\n\n"
        + "ZI\n0.8000000000\n0.1500000000\n0.0500000000 /\n\n" + "BIC\n0.0200\n0.0250 0.0150 /\n";
  }

  private static String embeddedE300Sha256(String text) throws Exception {
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
    StringBuilder result = new StringBuilder(64);
    for (byte item : digest) {
      result.append(Character.forDigit((item >>> 4) & 0x0f, 16));
      result.append(Character.forDigit(item & 0x0f, 16));
    }
    return result.toString();
  }

  @Test
  void testBuildSimpleStream() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "},"
        + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\","
        + "   \"properties\": {\"flowRate\": [50000.0, \"kg/hr\"]}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem());
    assertNotNull(result.getProcessSystem().getUnit("feed"));
  }

  @Test
  void testPerStreamComposition() {
    // Two streams share the same default fluid but override composition per
    // stream (one under properties, one at top level). They must end up with
    // distinct compositions/molar masses instead of the shared default.
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.5, \"ethane\": 0.3, \"propane\": 0.2}" + "},"
        + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"gasy\","
        + "   \"properties\": {\"flowRate\": [1000.0, \"kg/hr\"],"
        + "     \"composition\": {\"Methane\": 0.95, \"Ethane\": 0.05}}},"
        + "  {\"type\": \"Stream\", \"name\": \"heavy\"," + "   \"composition\": {\"propane\": 0.9, \"ethane\": 0.1},"
        + "   \"properties\": {\"flowRate\": [1000.0, \"kg/hr\"]}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    ProcessSystem process = result.getProcessSystem();

    StreamInterface gasy = (StreamInterface) process.getUnit("gasy");
    StreamInterface heavy = (StreamInterface) process.getUnit("heavy");
    assertNotNull(gasy);
    assertNotNull(heavy);

    // Case-insensitive names ("Methane") applied to the SRK fluid.
    assertEquals(0.95, gasy.getFluid().getComponent("methane").getz(), 1e-9);
    assertEquals(0.9, heavy.getFluid().getComponent("propane").getz(), 1e-9);

    // Distinct compositions => distinct molar masses (were identical before fix).
    double mwGasy = gasy.getFluid().getMolarMass();
    double mwHeavy = heavy.getFluid().getMolarMass();
    assertTrue(mwHeavy > mwGasy + 0.01,
        "Heavy stream should have a higher molar mass: gasy=" + mwGasy + " heavy=" + mwHeavy);
  }

  @Test
  void testStreamCompositionH2OAliasesWater() {
    // A stream composition that names water "H2O" (as UniSim and other exporters do) must match
    // the fluid's canonical "water" component. NeqSim's E300 reader maps CNAMES "H2O" -> "water",
    // so without the alias the dominant water fraction is silently dropped and the stream collapses
    // to trace light ends (wrong molar mass / density).
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.5, \"water\": 0.5}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"wet\"," + "   \"properties\": {\"flowRate\": [1000.0, \"kg/hr\"],"
        + "     \"composition\": {\"Methane\": 0.0002, \"H2O\": 0.9998}}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    StreamInterface wet = (StreamInterface) result.getProcessSystem().getUnit("wet");
    assertNotNull(wet);

    // The "H2O" key must have landed on the "water" component (mole fraction ~0.9998), not dropped.
    assertEquals(0.9998, wet.getFluid().getComponent("water").getz(), 1e-6);
    // A nearly-pure water stream must have a molar mass close to 18 g/mol (0.018 kg/mol), proving
    // the water fraction was applied rather than dropped (which would leave ~methane, ~16 g/mol).
    assertEquals(0.018, wet.getFluid().getMolarMass(), 5e-4,
        "Nearly-pure H2O stream should have molar mass ~0.018 kg/mol");
  }

  /** Both material outlets must be available to downstream equipment. */
  @Test
  void tegAbsorberWiresGasAndSolvent() {
    String json = "{\"fluid\":{\"model\":\"CPA\",\"temperature\":308.15,\"pressure\":85,\"mixingRule\":10,"
        + "\"components\":{\"methane\":0.999,\"water\":0.001,\"TEG\":0}},\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"gas\"},"
        + "{\"type\":\"Stream\",\"name\":\"lean\",\"composition\":{\"TEG\":0.97,\"water\":0.03}},"
        + "{\"type\":\"SimpleTEGAbsorber\",\"name\":\"Abs\",\"inlets\":[\"gas\",\"lean\"]},"
        + "{\"type\":\"Cooler\",\"name\":\"dry\",\"inlet\":\"Abs.gasOut\"},"
        + "{\"type\":\"Cooler\",\"name\":\"rich\",\"inlet\":\"Abs.liquidOut\"}]}";
    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), () -> result.getErrors().toString());
    ProcessSystem ps = result.getProcessSystem();
    SimpleTEGAbsorber absorber = (SimpleTEGAbsorber) ps.getUnit("Abs");
    assertSame(ps.getUnit("gas"), absorber.getGasInStream());
    assertSame(ps.getUnit("lean"), absorber.getSolventInStream());
    assertNotNull(absorber.getGasOutStream());
    assertNotNull(absorber.getSolventOutStream());
    assertSame(absorber.getGasOutStream(), ((Cooler) ps.getUnit("dry")).getInletStream());
    assertSame(absorber.getSolventOutStream(), ((Cooler) ps.getUnit("rich")).getInletStream());
  }

  @Test
  void testDistillationColumnConfigFromJson() {
    // A DistillationColumn defined in JSON must pick up its tray count, feed tray, operating
    // pressures and reflux ratio. The reflux ratio and duties live on the nested condenser/reboiler
    // trays and cannot be set by the generic reflection-based property applier, so they are applied
    // explicitly by configureDistillationColumn at construction.
    String json = "{" + "\"fluid\": {\"model\": \"SRK\", \"temperature\": 300.0, \"pressure\": 10.0,"
        + "  \"components\": {\"propane\": 0.4, \"n-butane\": 0.35, \"n-pentane\": 0.25}}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\","
        + "   \"properties\": {\"flowRate\": [1000.0, \"kg/hr\"], \"temperature\": [60.0, \"C\"],"
        + "     \"pressure\": [10.0, \"bara\"]}},"
        + "  {\"type\": \"DistillationColumn\", \"name\": \"deC3\", \"inlet\": \"feed\","
        + "   \"properties\": {\"numberOfTrays\": 6, \"hasReboiler\": true, \"hasCondenser\": true,"
        + "     \"condenserTemperature\": [100,\"C\"], \"reboilerTemperature\": [200,\"C\"],"
        + "     \"feedTray\": 3, \"refluxRatio\": 1.5, \"topPressure\": 10.0, \"bottomPressure\": 10.5}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    DistillationColumn col = (DistillationColumn) result.getProcessSystem().getUnit("deC3");
    assertNotNull(col, "DistillationColumn should be built from JSON");
    assertEquals(10.0, col.getTopPressure(), 1e-9);
    assertEquals(10.5, col.getBottomPressure(), 1e-9);
    assertEquals(373.15, col.getCondenser().getOutletTemperature(), 1e-9);
    assertEquals(473.15, col.getReboiler().getOutletTemperature(), 1e-9);
    assertFalse(new JsonProcessBuilder().build(json.replace("\"C\"], \"reboiler", "\"bad\"], \"reboiler")).isSuccess());
    // The reflux-ratio spec (nested on the condenser) must have been applied — this is the spec the
    // generic property applier cannot reach and the new configureDistillationColumn handles.
    assertEquals(1.5, col.getCondenser().getRefluxRatio(), 1e-9,
        "Reflux-ratio spec from JSON must be applied to the column condenser");
  }

  /** Pressure pairs must not prevent downstream equipment from finding either product. */
  @Test
  void columnPressureUnitsAndProductPorts() {
    String json = "{\"fluid\":{\"model\":\"SRK\",\"temperature\":350,\"pressure\":5,"
        + "\"components\":{\"propane\":0.4,\"n-butane\":0.35,\"n-pentane\":0.25}},\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\"},"
        + "{\"type\":\"DistillationColumn\",\"name\":\"stab\",\"inlet\":\"feed\",\"properties\":{"
        + "\"numberOfTrays\":8,\"feedTray\":4,\"hasCondenser\":true,\"hasReboiler\":true,"
        + "\"refluxRatio\":0.5,\"topPressure\":[3,\"bara\"],\"bottomPressure\":[350,\"kPa\"]}},"
        + "{\"type\":\"Cooler\",\"name\":\"gas\",\"inlet\":\"stab.gasOut\"},"
        + "{\"type\":\"Cooler\",\"name\":\"oil\",\"inlet\":\"stab.liquidOut\"}]}";
    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), () -> result.getErrors().toString());
    ProcessSystem ps = result.getProcessSystem();
    DistillationColumn column = (DistillationColumn) ps.getUnit("stab");
    assertEquals(3.0, column.getTopPressure(), 1e-9);
    assertEquals(3.5, column.getBottomPressure(), 1e-9);
    assertSame(column.getGasOutStream(), ((Cooler) ps.getUnit("gas")).getInletStream());
    assertSame(column.getLiquidOutStream(), ((Cooler) ps.getUnit("oil")).getInletStream());
    for (String invalid : new String[] {"[350,\"bad\"]", "[350]", "0"}) {
      SimulationResult bad = new JsonProcessBuilder().build(json.replace("[350,\"kPa\"]", invalid));
      assertFalse(bad.isSuccess());
      assertTrue(bad.getErrors().stream().anyMatch(error -> "INVALID_COLUMN_PRESSURE".equals(error.getCode())
          && error.getMessage().contains("bottomPressure") && error.getMessage().contains("stab")));
    }
  }

  @Test
  void testSetPointWiresSourceToTargetAndStaysLive() {
    // A SetPoint copies temperature from stream A onto stream B as
    // target = multiplier*source + offset (offset in Kelvin). The link must stay
    // live: changing A's temperature and re-running must move B accordingly,
    // mirroring the UniSim SET behaviour.
    String json = "{" + "\"fluid\": {\"model\": \"SRK\", \"temperature\": 300.0, \"pressure\": 50.0,"
        + "  \"components\": {\"methane\": 1.0}}," + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"A\","
        + "   \"properties\": {\"flowRate\": [1000.0, \"kg/hr\"], \"temperature\": [40.0, \"C\"],"
        + "     \"pressure\": [50.0, \"bara\"]}}," + "  {\"type\": \"Stream\", \"name\": \"B\","
        + "   \"properties\": {\"flowRate\": [1000.0, \"kg/hr\"], \"temperature\": [20.0, \"C\"],"
        + "     \"pressure\": [50.0, \"bara\"]}}," + "  {\"type\": \"SetPoint\", \"name\": \"SET-1\","
        + "   \"properties\": {\"sourceEquipment\": \"A\", \"sourceVariable\": \"temperature\","
        + "     \"targetEquipment\": \"B\", \"targetVariable\": \"temperature\","
        + "     \"multiplier\": 1.0, \"offset\": 5.0}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    ProcessSystem process = result.getProcessSystem();
    SetPoint set = (SetPoint) process.getUnit("SET-1");
    assertNotNull(set, "SetPoint should be built and wired from JSON");
    process.run();
    Stream b = (Stream) process.getUnit("B");
    // B = A + 5 K = 40 C + 5 K = 45 C
    assertEquals(45.0, b.getTemperature("C"), 1e-6, "SetPoint must copy A's temperature (+5 K) onto B");
    // Change the input and re-run — the link must follow.
    ((Stream) process.getUnit("A")).setTemperature(60.0, "C");
    process.run();
    assertEquals(65.0, b.getTemperature("C"), 1e-6, "SetPoint link must stay live when A changes");
  }

  @Test
  void testBuildStreamAndSeparator() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "},"
        + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\","
        + "   \"properties\": {\"flowRate\": [50000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Separator\", \"name\": \"HP Sep\"," + "   \"inlet\": \"feed\"}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    ProcessSystem process = result.getProcessSystem();
    assertNotNull(process.getUnit("feed"));
    assertNotNull(process.getUnit("HP Sep"));
  }

  @Test
  void testAutomaticallyDiscoveredEquipmentBuildsWiresAndConfiguresFromJson() {
    String json = "{" + "\"fluid\": {\"model\": \"SRK\", \"temperature\": 298.15, \"pressure\": 50.0,"
        + "  \"components\": {\"methane\": 1.0}}," + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\","
        + "   \"properties\": {\"flowRate\": [1000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"AirCooler\", \"name\": \"new cooler\", \"inlet\": \"feed\","
        + "   \"properties\": {\"outTemperature\": [30.0, \"C\"]}},"
        + "  {\"type\": \"ElectricMotor\", \"name\": \"new motor\"," + "   \"properties\": {\"efficiency\": 0.93}}"
        + "], \"autoRun\": false}";

    SimulationResult result = new JsonProcessBuilder().build(json);

    assertTrue(result.isSuccess(), "Discovered equipment JSON should build: " + result.toJson());
    AirCooler cooler = (AirCooler) result.getProcessSystem().getUnit("new cooler");
    assertNotNull(cooler);
    assertEquals("feed", cooler.getInletStream().getName());
    cooler.run();
    assertEquals(30.0, cooler.getOutletStream().getTemperature("C"), 1.0e-8);
    ElectricMotor motor = (ElectricMotor) result.getProcessSystem().getUnit("new motor");
    assertNotNull(motor);
    assertEquals(0.93, motor.getEfficiency(), 1.0e-12);
  }

  @Test
  void testSafetyReliefValveBuildsAndWiresFromJson() {
    String json = "{\"fluid\":{\"model\":\"SRK\",\"temperature\":300.0,\"pressure\":20.0,"
        + "\"components\":{\"methane\":1.0}},\"autoRun\":false,\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\"},"
        + "{\"type\":\"SafetyReliefValve\",\"name\":\"PSV-1\",\"inlet\":\"feed\","
        + "\"properties\":{\"setPressureBar\":18.0}}]}";

    SimulationResult result = ProcessSystem.fromJson(json);

    assertTrue(result.isSuccess(), result.getErrors().toString());
    SafetyReliefValve valve = (SafetyReliefValve) result.getProcessSystem().getUnit("PSV-1");
    assertSame(result.getProcessSystem().getUnit("feed"), valve.getInletStream());
    assertEquals(18.0, valve.getSetPressureBar(), 1.0e-12);
  }

  @Test
  void testAdvancedRootMetadataAndEquipmentDesign() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.90, \"ethane\": 0.10}" + "},"
        + "\"equipmentDesign\": {" + "  \"valveSizingGroups\": [{\"groupName\": \"level valves\","
        + "    \"unitNames\": [\"control valve\"], \"installedCv\": 120.0,"
        + "    \"normalOpeningPercent\": 55.0, \"minimumValveOpeningPercent\": 10.0,"
        + "    \"maximumValveOpeningPercent\": 90.0}]," + "  \"separatorSizing\": [{\"groupName\": \"separators\","
        + "    \"unitNames\": [\"HP Sep\"], \"innerDiameterM\": 1.8,"
        + "    \"tanTanLengthM\": 6.0, \"designPressureBara\": 80.0}],"
        + "  \"compressorSizing\": [{\"unitName\": \"Export Compressor\","
        + "    \"designDischargePressureBara\": 90.0, \"ratedShaftPowerMW\": 2.5,"
        + "    \"normalIsentropicEfficiency\": 0.76}]," + "  \"coolerSizing\": [{\"groupName\": \"coolers\","
        + "    \"unitNames\": [\"Export Cooler\"], \"normalOutletTemperatureDegC\": 35.0,"
        + "    \"maxDesignDutyMWEach\": 4.0}]" + "}," + "\"dataConnections\": {\"historian\": \"PI\","
        + "  \"tags\": [{\"unitName\": \"HP Sep\", \"tag\": \"PT-100\"}]}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\", \"tagName\": \"FT-100\","
        + "   \"properties\": {\"flowRate\": [1000.0, \"kg/hr\"],"
        + "     \"temperature\": [25.0, \"C\"], \"pressure\": [50.0, \"bara\"]}},"
        + "  {\"type\": \"ThrottlingValve\", \"name\": \"control valve\","
        + "   \"tagName\": \"LV-100\", \"inlet\": \"feed.outStream\","
        + "   \"properties\": {\"outletPressure\": [45.0, \"bara\"]}},"
        + "  {\"type\": \"Separator\", \"name\": \"HP Sep\", \"tagName\": \"V-100\","
        + "   \"inlet\": \"control valve.outlet\"}," + "  {\"type\": \"Compressor\", \"name\": \"Export Compressor\","
        + "   \"inlet\": \"HP Sep.gasOutStream\"}," + "  {\"type\": \"Cooler\", \"name\": \"Export Cooler\","
        + "   \"inlet\": \"Export Compressor.out\"}" + "]," + "\"autoRun\": false" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);

    assertTrue(result.isSuccess(), "Advanced JSON should build: " + result.toJson());
    assertTrue(result.hasMetadata(), "Advanced root sections should be captured as metadata");
    JsonObject metadata = result.getMetadata();
    assertTrue(metadata.has("equipmentDesign"));
    assertTrue(metadata.has("dataConnections"));
    assertTrue(metadata.has("designDataApplied"));

    ProcessSystem process = result.getProcessSystem();
    Stream feed = (Stream) process.getUnit("feed");
    assertEquals("FT-100", feed.getTagName());

    ThrottlingValve valve = (ThrottlingValve) process.getUnit("control valve");
    assertEquals("LV-100", valve.getTagName());
    assertEquals(120.0, valve.getCv(), 1.0e-12);
    assertEquals(55.0, valve.getPercentValveOpening(), 1.0e-12);
    assertEquals(10.0, valve.getMinimumValveOpening(), 1.0e-12);
    assertEquals(90.0, valve.getMaximumValveOpening(), 1.0e-12);

    Separator separator = (Separator) process.getUnit("HP Sep");
    assertEquals("V-100", separator.getTagName());
    assertEquals(1.8, separator.getInternalDiameter(), 1.0e-12);
    assertEquals(6.0, separator.getSeparatorLength(), 1.0e-12);

    Compressor compressor = (Compressor) process.getUnit("Export Compressor");
    assertEquals(90.0, compressor.getOutletPressure(), 1.0e-12);
    assertEquals(0.76, compressor.getIsentropicEfficiency(), 1.0e-12);

    Cooler cooler = (Cooler) process.getUnit("Export Cooler");
    assertEquals(4.0, cooler.getMaxDesignDuty("MW"), 1.0e-12);
    assertNotNull(process.resolveStreamReference("Export Cooler.outlet"));
  }

  @Test
  void testCompressorPolytropicEfficiencyPropertyEnablesPolytropicCalc() {
    // Setting only 'polytropicEfficiency' must switch the compressor into polytropic
    // calculation mode, matching Compressor.Builder#polytropicEfficiency. Without this,
    // the compressor silently keeps its default 100% isentropic efficiency and the
    // requested value has no effect on the run.
    String json = "{\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":65.0,"
        + "\"mixingRule\":\"classic\",\"components\":{\"methane\":1.0}},\"autoRun\":false," + "\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\"," + "\"properties\":{\"flowRate\":[10000.0,\"kg/hr\"]}},"
        + "{\"type\":\"Compressor\",\"name\":\"comp\",\"inlet\":\"feed\","
        + "\"properties\":{\"outletPressure\":[100.0,\"bara\"],\"polytropicEfficiency\":0.78}}]}";

    SimulationResult result = ProcessSystem.fromJsonAndRun(json);

    assertTrue(result.isSuccess(), result.getErrors().toString());
    Compressor compressor = (Compressor) result.getProcessSystem().getUnit("comp");
    assertTrue(compressor.usePolytropicCalc(),
        "Setting polytropicEfficiency from JSON should enable usePolytropicCalc");
    assertEquals(0.78, compressor.getPolytropicEfficiency(), 1.0e-12);
  }

  @Test
  void testCompressorUsePolytropicCalcFalseOverridesPolytropicEfficiencyDefault() {
    // An explicit 'usePolytropicCalc' in the same properties object must win over the
    // implicit default that setting 'polytropicEfficiency' alone would otherwise apply.
    String json = "{\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":65.0,"
        + "\"mixingRule\":\"classic\",\"components\":{\"methane\":1.0}},\"autoRun\":false," + "\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\"," + "\"properties\":{\"flowRate\":[10000.0,\"kg/hr\"]}},"
        + "{\"type\":\"Compressor\",\"name\":\"comp\",\"inlet\":\"feed\","
        + "\"properties\":{\"outletPressure\":[100.0,\"bara\"],\"polytropicEfficiency\":0.78,"
        + "\"usePolytropicCalc\":false}}]}";

    SimulationResult result = ProcessSystem.fromJsonAndRun(json);

    assertTrue(result.isSuccess(), result.getErrors().toString());
    Compressor compressor = (Compressor) result.getProcessSystem().getUnit("comp");
    assertFalse(compressor.usePolytropicCalc(),
        "Explicit usePolytropicCalc:false must override the polytropicEfficiency default");
  }

  @Test
  void testCompressorDriverPowerCurveFromJson() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 1.0}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [1000.0, \"kg/hr\"],"
        + "     \"temperature\": [25.0, \"C\"], \"pressure\": [50.0, \"bara\"]}},"
        + "  {\"type\": \"Compressor\", \"name\": \"driver compressor\","
        + "   \"inlet\": \"feed\", \"properties\": {\"outletPressure\": [80.0, \"bara\"]," + "     \"speed\": 6000.0,"
        + "     \"driver\": {\"type\": \"VFD_MOTOR\", \"ratedPower\": 5000.0,"
        + "       \"maxPower\": 5500.0, \"ratedSpeed\": 5000.0,"
        + "       \"maxPowerCurveCoefficients\": [0.0, 1.0, 0.0]}}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);

    assertTrue(result.isSuccess(), "Compressor driver JSON should build: " + result.toJson());
    Compressor compressor = (Compressor) result.getProcessSystem().getUnit("driver compressor");
    CompressorDriver driver = compressor.getDriver();
    assertNotNull(driver);
    assertEquals(DriverType.VFD_MOTOR, driver.getDriverType());
    assertEquals(2750.0, driver.getMaxAvailablePowerAtSpeed(2500.0), 1.0e-12);
    assertEquals(6600.0e3, compressor.getCapacityMax(), 1.0e-6);
  }

  @Test
  void testBuildAndRunWithWaterHammerPipe() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 10.0," + "  \"components\": {\"water\": 1.0}" + "}," + "\"autoRun\": true,"
        + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\","
        + "   \"properties\": {\"flowRate\": [100.0, \"kg/hr\"]}},"
        + "  {\"type\": \"WaterHammerPipe\", \"name\": \"Surge Line\"," + "   \"inlet\": \"feed\","
        + "   \"properties\": {\"length\": 500.0, \"diameter\": 0.15,"
        + "     \"wallThickness\": 0.01, \"pipeWallRoughness\": 4.6e-5,"
        + "     \"numberOfNodes\": 30, \"downstreamBoundary\": \"VALVE\"," + "     \"valveOpening\": 0.75}}" + "]"
        + "}";

    SimulationResult result = JsonProcessBuilder.buildAndRun(json);

    assertTrue(result.isSuccess(), "Build and run should succeed: " + result);
    assertTrue(result.getProcessSystem().getUnit("Surge Line") instanceof WaterHammerPipe);
    WaterHammerPipe hammer = (WaterHammerPipe) result.getProcessSystem().getUnit("Surge Line");
    assertEquals(0.75, hammer.getValveOpening(), 1.0e-12);
    assertEquals("VALVE", hammer.getDownstreamBoundaryName());
    assertTrue(hammer.getWaveSpeed() > 0.0);
  }

  @Test
  void testBuildWithSeparatorAndCompressor() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "},"
        + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\","
        + "   \"properties\": {\"flowRate\": [50000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Separator\", \"name\": \"HP Sep\"," + "   \"inlet\": \"feed\"},"
        + "  {\"type\": \"Compressor\", \"name\": \"Comp\"," + "   \"inlet\": \"HP Sep.gasOut\"}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    ProcessSystem process = result.getProcessSystem();
    assertNotNull(process.getUnit("Comp"));
  }

  @Test
  void testBuildWithWhitespaceAroundStreamReference() {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 50.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("ethane", 0.10);
    fluid.addComponent("propane", 0.05);
    fluid.setMixingRule("classic");

    Stream feed = new Stream("feed", fluid);
    neqsim.process.equipment.separator.Separator separator = new neqsim.process.equipment.separator.Separator("HP Sep",
        feed);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(separator);

    assertNotNull(process.resolveStreamReference("  feed  "),
        "resolveStreamReference should trim whitespace for plain stream names");
    StreamInterface gasOutWithWhitespace = process.resolveStreamReference("  HP Sep. gasOut  ");
    assertNotNull(gasOutWithWhitespace, "resolveStreamReference should trim whitespace around unit and port tokens");
  }

  @Test
  void testBuildWithMultipleFluids() {
    String json = "{" + "\"fluids\": {" + "  \"gas\": {" + "    \"model\": \"SRK\"," + "    \"temperature\": 298.15,"
        + "    \"pressure\": 50.0," + "    \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "  },"
        + "  \"oil\": {" + "    \"model\": \"PR\"," + "    \"temperature\": 350.0," + "    \"pressure\": 100.0,"
        + "    \"components\": {\"methane\": 0.3, \"nC10\": 0.7}" + "  }" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"gasFeed\", \"fluidRef\": \"gas\","
        + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Stream\", \"name\": \"oilFeed\", \"fluidRef\": \"oil\","
        + "   \"properties\": {\"flowRate\": [50000.0, \"kg/hr\"]}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    ProcessSystem process = result.getProcessSystem();
    assertNotNull(process.getUnit("gasFeed"));
    assertNotNull(process.getUnit("oilFeed"));
  }

  @Test
  void testBuildWithE300FluidPath() throws Exception {
    Path e300File = Files.createTempFile("neqsim-json-e300", ".e300");
    String e300 = "METRIC\n" + "\n" + "NCOMPS\n" + "3 /\n" + "\n" + "EOS\n" + "PR /\n" + "PRLKCORR\n" + "\n"
        + "CNAMES\n" + "C1\n" + "OilPseudo*\n" + "C7plus /\n" + "\n" + "TCRIT\n" + "190.560\n" + "640.000\n"
        + "700.000 /\n" + "\n" + "PCRIT\n" + "45.9900\n" + "20.0000\n" + "18.0000 /\n" + "\n" + "ACF\n" + "0.011000\n"
        + "0.720000\n" + "0.850000 /\n" + "\n" + "MW\n" + "16.043\n" + "180.000\n" + "230.000 /\n" + "\n" + "PARACHOR\n"
        + "77.000\n" + "240.000\n" + "290.000 /\n" + "\n" + "SSHIFT\n" + "0.000000\n" + "0.045000\n" + "0.055000 /\n"
        + "\n" + "ZI\n" + "0.8000000000\n" + "0.1500000000\n" + "0.0500000000 /\n" + "\n" + "BIC\n" + "0.0200\n"
        + "0.0250 0.0150 /\n";
    Files.write(e300File, e300.getBytes(StandardCharsets.UTF_8));
    String e300Path = e300File.toAbsolutePath().toString().replace("\\", "\\\\");
    String json = "{" + "\"fluid\": {" + "  \"model\": \"PR_LK\"," + "  \"temperature\": 310.15,"
        + "  \"pressure\": 50.0," + "  \"e300FilePath\": \"" + e300Path + "\"" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}}"
        + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);

    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    Stream feed = (Stream) result.getProcessSystem().getUnit("feed");
    assertEquals(3, feed.getFluid().getNumberOfComponents());
    assertEquals(50.0, feed.getFluid().getPressure(), 1e-12);
  }

  @Test
  void testBuildWithChecksumVerifiedEmbeddedE300() throws Exception {
    String deck = embeddedE300Deck();
    JsonObject asset = new JsonObject();
    asset.addProperty("text", deck);
    asset.addProperty("sha256", embeddedE300Sha256(deck));
    JsonObject fluid = new JsonObject();
    fluid.addProperty("temperature", 310.15);
    fluid.addProperty("pressure", 50.0);
    fluid.add("e300", asset);
    JsonObject root = new JsonObject();
    root.add("fluid", fluid);
    root.add("process",
        com.google.gson.JsonParser.parseString("[{\"type\":\"Stream\",\"name\":\"feed\"}]").getAsJsonArray());

    SimulationResult result = new JsonProcessBuilder().build(root.toString());

    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    Stream feed = (Stream) result.getProcessSystem().getUnit("feed");
    assertEquals(3, feed.getFluid().getNumberOfComponents());
    assertEquals(0.045, feed.getFluid().getPhase(0).getComponent(1).getVolumeCorrectionConst(), 1e-12);
    assertEquals(50.0, feed.getFluid().getPressure("bara"), 1e-12);
  }

  @Test
  void testEmbeddedE300RejectsChecksumMismatchAndCompetingPath() throws Exception {
    String deck = embeddedE300Deck();
    String json = "{\"fluid\":{\"e300\":{\"text\":" + new com.google.gson.Gson().toJson(deck)
        + ",\"sha256\":\"0000000000000000000000000000000000000000000000000000000000000000"
        + "\"}},\"process\":[{\"type\":\"Stream\",\"name\":\"feed\"}]}";
    assertFalse(new JsonProcessBuilder().build(json).isSuccess());

    JsonObject root = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
    root.getAsJsonObject("fluid").addProperty("e300FilePath", "must-not-open.e300");
    root.getAsJsonObject("fluid").getAsJsonObject("e300").addProperty("sha256", embeddedE300Sha256(deck));
    assertFalse(new JsonProcessBuilder().build(root.toString()).isSuccess());
  }

  @Test
  void testBuildWithSpreadsheetBlock() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 1.0}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"}," + "  {\"type\": \"SpreadsheetBlock\", \"name\": \"calc\"}"
        + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);

    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertTrue(result.getProcessSystem().getUnit("calc") instanceof SpreadsheetBlock);
  }

  @Test
  void testBuildAndRun() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "},"
        + "\"autoRun\": true," + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\","
        + "   \"properties\": {\"flowRate\": [50000.0, \"kg/hr\"]}}" + "]" + "}";

    SimulationResult result = JsonProcessBuilder.buildAndRun(json);
    assertTrue(result.isSuccess(), "Build and run should succeed: " + result);
    assertNotNull(result.getReportJson());
  }

  @Test
  void testStaticFromJson() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}}"
        + "]" + "}";

    SimulationResult result = ProcessSystem.fromJson(json);
    assertTrue(result.isSuccess());
    assertNotNull(result.getProcessSystem());
  }

  @Test
  void testStaticFromJsonAndRun() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}}"
        + "]" + "}";

    SimulationResult result = ProcessSystem.fromJsonAndRun(json);
    assertTrue(result.isSuccess());
    assertNotNull(result.getReportJson());
  }

  @Test
  void testBuildWithInvalidJson() {
    SimulationResult result = new JsonProcessBuilder().build("not valid json");
    assertTrue(result.isError());
    assertFalse(result.getErrors().isEmpty());
    assertEquals("JSON_PARSE_ERROR", result.getErrors().get(0).getCode());
  }

  @Test
  void testBuildWithNullJson() {
    SimulationResult result = new JsonProcessBuilder().build(null);
    assertTrue(result.isError());
    assertEquals("JSON_PARSE_ERROR", result.getErrors().get(0).getCode());
  }

  @Test
  void testBuildWithMissingProcess() {
    String json = "{\"fluid\": {\"model\": \"SRK\", \"components\": {\"methane\": 1.0}}}";
    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isError());
    assertEquals("MISSING_PROCESS", result.getErrors().get(0).getCode());
  }

  @Test
  void testBuildWithMissingType() {
    String json = "{" + "\"process\": [{\"name\": \"test\"}]" + "}";
    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isError());
    assertEquals("MISSING_TYPE", result.getErrors().get(0).getCode());
  }

  @Test
  void testBuildWithInvalidInletRef() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 1.0}" + "}," + "\"process\": ["
        + "  {\"type\": \"Separator\", \"name\": \"sep\"," + "   \"inlet\": \"nonexistent\"}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    // Invalid inlet refs are now warnings (partial success) rather than hard errors,
    // to allow complex models with sub-flowsheets to build partially.
    assertTrue(result.isSuccess());
    assertFalse(result.getWarnings().isEmpty());
  }

  @Test
  void testBuildWithUnknownModel() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"INVALID_MODEL\"," + "  \"components\": {\"methane\": 1.0}"
        + "}," + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\"}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    // Should still fail since stream needs a fluid
    assertTrue(result.isError());
  }

  @Test
  void testBuildWithValve() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"valve\", \"name\": \"choke\"," + "   \"inlet\": \"feed\","
        + "   \"properties\": {\"outletPressure\": 20.0}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("choke"));
  }

  @Test
  void testBuildWithHeater() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Heater\", \"name\": \"heater1\"," + "   \"inlet\": \"feed\"}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("heater1"));
  }

  @Test
  void testBuildWithMixer() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "},"
        + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"stream1\","
        + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Stream\", \"name\": \"stream2\","
        + "   \"properties\": {\"flowRate\": [20000.0, \"kg/hr\"]}}," + "  {\"type\": \"Mixer\", \"name\": \"mixer1\","
        + "   \"inlets\": [\"stream1\", \"stream2\"]}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("mixer1"));
  }

  @Test
  void testBuildWithSplitter() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Splitter\", \"name\": \"splitter1\"," + "   \"inlet\": \"feed\","
        + "   \"properties\": {\"splitFactors\": [0.6, 0.4]}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("splitter1"));
  }

  private SimulationResult splitterBranch(String port) {
    String json = "{\"autoRun\":true,\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":50.0,"
        + "\"components\":{\"methane\":1.0}},\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[10000,\"kg/hr\"]}},"
        + "{\"type\":\"Splitter\",\"name\":\"spl\",\"inlet\":\"feed\",\"properties\":{\"splitFactors\":[0.995,0.005]}},"
        + "{\"type\":\"Heater\",\"name\":\"branch\",\"inlet\":\"spl." + port + "\","
        + "\"properties\":{\"outTemperature\":[25,\"C\"]}}]}";
    return new JsonProcessBuilder().build(json);
  }

  @Test
  void invalidSplitterPortsAreNotRoutedToTheFirstOutlet() {
    for (String port : new String[] {"0", "1", "split", "split-1", "split2", "splitStream_bad", "gas", "bad", ""}) {
      SimulationResult result = splitterBranch(port);
      assertTrue(result.isError(), port);
      assertEquals("INVALID_SPLITTER_PORT", result.getErrors().get(0).getCode(), port);
      assertTrue(result.getErrors().get(0).getMessage().contains("spl." + port));
    }
  }

  @Test
  void indexedAndLegacySplitterPortsKeepBranchFlows() {
    for (String port : new String[] {"split0", "split1", "splitStream_1", "outlet"}) {
      SimulationResult result = splitterBranch(port);
      assertTrue(result.isSuccess(), port + result.getErrors());
      Heater branch = (Heater) result.getProcessSystem().getUnit("branch");
      assertEquals(port.endsWith("1") ? 50.0 : 9950.0, branch.getInletStream().getFlowRate("kg/hr"), 1e-5);
    }
  }

  private static String chartProcess(String chart, boolean solveSpeed) {
    return "{\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":40.0,"
        + "\"components\":{\"methane\":0.95,\"ethane\":0.05}},\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[5000.0,\"kg/hr\"]}},"
        + "{\"type\":\"Compressor\",\"name\":\"K1\",\"inlet\":\"feed\",\"properties\":{"
        + "\"outletPressure\":[60,\"bara\"],\"polytropicEfficiency\":0.8,\"solveSpeed\":" + solveSpeed
        + ",\"compressorChart\":" + chart + "}}]}";
  }

  @Test
  void templateUsesConfiguredSpeedAndDoesNotMutateInput() {
    String input = chartProcess("{\"template\":\"PIPELINE\"}", false).replace("\"solveSpeed\"",
        "\"speed\":8100,\"solveSpeed\"");
    JsonObject root = com.google.gson.JsonParser.parseString(input).getAsJsonObject();
    root.addProperty("autoRun", true);
    String before = root.toString();
    JsonProcessBuilder builder = new JsonProcessBuilder();
    SimulationResult result = builder.buildFromJsonObject(root);
    assertTrue(result.isSuccess(), result.getErrors().toString());
    Compressor compressor = (Compressor) result.getProcessSystem().getUnit("K1");
    assertTrue(compressor.getCompressorChart().isUseCompressorChart());
    assertEquals(5, compressor.getCompressorChart().getSpeeds().length);
    assertEquals(8100.0, compressor.getSpeed(), 1e-8);
    assertTrue(result.getWarnings().stream().anyMatch(w -> w.contains("screening") && w.contains("K1")));
    assertEquals(before, root.toString());
    SimulationResult next = builder.build(input);
    assertFalse(((Compressor) next.getProcessSystem().getUnit("K1")).getCompressorChart().isUseCompressorChart());
  }

  @Test
  void invalidGenerationDoesNotFallBackToUnmappedCompression() {
    for (String chart : new String[] {"{\"template\":\"unknown\"}", "{\"generate\":{\"ratedSpeed\":-20}}",
        "{\"generate\":{\"numberOfSpeeds\":2.5}}", "{\"generate\":{\"numberOfSpeeds\":101}}",
        "{\"generate\":{\"numberOfSpeeds\":0}}", "{\"generate\":null}", "{\"generate\":{\"ratedSpeed\":\"9000\"}}",
        "{\"generate\":{\"designPoint\":\"unknown\"}}", "{\"generate\":{},\"speeds\":[9000]}",
        "{\"generate\":{},\"template\":\"PIPELINE\"}", "{\"generate\":{\"unknown\":true}}",
        "{\"generate\":{\"option\":\"typo\"}}"}) {
      SimulationResult result = ProcessSystem.fromJsonAndRun(chartProcess(chart, false));
      assertTrue(result.isError(), chart);
      assertEquals("INVALID_COMPRESSOR_CHART", result.getErrors().get(0).getCode(), chart);
    }
  }

  @Test
  void generatedRatedLineIsPresentWhenOperatingOffDesign() {
    String input = chartProcess("{\"generate\":{\"ratedSpeed\":9000,\"numberOfSpeeds\":5}}", false)
        .replace("\"solveSpeed\"", "\"speed\":8100,\"solveSpeed\"");
    SimulationResult result = ProcessSystem.fromJsonAndRun(input);
    assertTrue(result.isSuccess(), result.getErrors().toString());
    Compressor compressor = (Compressor) result.getProcessSystem().getUnit("K1");
    assertEquals(8100.0, compressor.getSpeed(), 1e-8);
    assertTrue(java.util.Arrays.stream(compressor.getCompressorChart().getSpeeds()).anyMatch(speed -> speed == 9000.0));
    assertTrue(compressor.getOutletStream().getPressure("bara") < 59.0);
  }

  @Test
  void generatedChartRejectsConflictingAutoSizingAndZeroHead() {
    String input = chartProcess("{\"generate\":{\"ratedSpeed\":9000}}", true);
    String sizing = input.replace("\"fluid\":", "\"autoSizing\":{\"enabled\":true},\"fluid\":");
    for (String json : new String[] {sizing, input.replace("[60,", "[40,")}) {
      SimulationResult result = ProcessSystem.fromJsonAndRun(json);
      assertTrue(result.isError());
      assertEquals("INVALID_COMPRESSOR_CHART", result.getErrors().get(0).getCode());
    }
  }

  @Test
  void buildOnlyStillWarnsAboutUnsupportedCompressorChartKeys() {
    String json = "{\"fluid\":{\"model\":\"SRK\",\"components\":{\"methane\":1.0}},\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\"},"
        + "{\"type\":\"Compressor\",\"name\":\"K1\",\"inlet\":\"feed\",\"properties\":{"
        + "\"compressorChart\":{\"generate\":{\"ratedSpeed\":9000},\"template\":\"test\"},\"unknownSetting\":123}}]}";
    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), result.getErrors().toString());
    for (String key : new String[] {"compressorChart.generate", "compressorChart.template", "unknownSetting"}) {
      assertTrue(result.getWarnings().stream().anyMatch(w -> w.contains(key) && w.contains("K1")), key);
    }
  }

  @Test
  void testBuildWithSplitterAndDownstream() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Splitter\", \"name\": \"spl\"," + "   \"inlet\": \"feed\","
        + "   \"properties\": {\"splitFactors\": [0.7, 0.3]}}," + "  {\"type\": \"Heater\", \"name\": \"heater1\","
        + "   \"inlet\": \"spl.split0\"}," + "  {\"type\": \"Heater\", \"name\": \"heater2\","
        + "   \"inlet\": \"spl.split1\"}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("heater1"));
    assertNotNull(result.getProcessSystem().getUnit("heater2"));
  }

  @Test
  void testBuildWithThreePhaseSeparator() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "},"
        + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\","
        + "   \"properties\": {\"flowRate\": [50000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"ThreePhaseSeparator\", \"name\": \"3PS\"," + "   \"inlet\": \"feed\"},"
        + "  {\"type\": \"Compressor\", \"name\": \"gasComp\"," + "   \"inlet\": \"3PS.gasOut\"}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("3PS"));
    assertNotNull(result.getProcessSystem().getUnit("gasComp"));
  }

  @Test
  void testBuildWithDistillationColumn() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "},"
        + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\","
        + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"DistillationColumn\", \"name\": \"col1\"," + "   \"inlet\": \"feed\","
        + "   \"properties\": {" + "     \"numberOfTrays\": 8," + "     \"hasReboiler\": true,"
        + "     \"hasCondenser\": true" + "   }}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("col1"));
  }

  @Test
  void testBuildWithCooler() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 350.0," + "  \"pressure\": 50.0,"
        + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Cooler\", \"name\": \"cooler1\"," + "   \"inlet\": \"feed\","
        + "   \"properties\": {\"outTemperature\": [30.0, \"C\"]}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("cooler1"));
  }

  @Test
  void testBuildWithPump() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 10.0," + "  \"components\": {\"water\": 1.0}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [5000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Pump\", \"name\": \"pump1\"," + "   \"inlet\": \"feed\","
        + "   \"properties\": {\"outletPressure\": 80.0}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("pump1"));
  }

  @Test
  void testBuildWithExpander() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 80.0," + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Expander\", \"name\": \"exp1\"," + "   \"inlet\": \"feed\","
        + "   \"properties\": {\"outletPressure\": 20.0}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("exp1"));
  }

  @Test
  void testBuildWithAdiabaticPipe() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"AdiabaticPipe\", \"name\": \"pipe1\"," + "   \"inlet\": \"feed\","
        + "   \"properties\": {\"length\": 1000.0, \"diameter\": 0.3}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("pipe1"));
  }

  @Test
  void testBuildWithTwoFluidPipeProfiles() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.9, \"n-heptane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"TwoFluidPipe\", \"name\": \"multiphase pipe\"," + "   \"inlet\": \"feed\","
        + "   \"properties\": {\"length\": 1000.0, \"diameter\": 0.3, \"numberOfSections\": 4,"
        + "    \"elevationProfile\": [0.0, -5.0, -5.0, 10.0]," + "    \"heatTransferProfile\": [4.0, 4.0, 8.0, 8.0]}}"
        + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    TwoFluidPipe pipe = (TwoFluidPipe) result.getProcessSystem().getUnit("multiphase pipe");
    assertNotNull(pipe);
    assertEquals(1000.0, pipe.getLength(), 1.0e-12);
    assertEquals(0.3, pipe.getDiameter(), 1.0e-12);
    assertEquals(4, pipe.getNumberOfSections());
    assertArrayEquals(new double[] {4.0, 4.0, 8.0, 8.0}, pipe.getHeatTransferProfile(), 1.0e-12);
  }

  @Test
  void testBuildWithPropertyUnitArray() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"valve\", \"name\": \"choke\"," + "   \"inlet\": \"feed\","
        + "   \"properties\": {\"outletPressure\": [20.0, \"bara\"]}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("choke"));
  }

  @Test
  void testBuildWithHeatExchangerMultiInlet() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "},"
        + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"hotStream\","
        + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Stream\", \"name\": \"coldStream\","
        + "   \"properties\": {\"flowRate\": [15000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"HeatExchanger\", \"name\": \"HX1\"," + "   \"inlets\": [\"hotStream\", \"coldStream\"]}" + "]"
        + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("HX1"));
  }

  @Test
  void testTolerantWiringRemovesUnwiredUnit() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 1.0}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Separator\", \"name\": \"goodSep\"," + "   \"inlet\": \"feed\"},"
        + "  {\"type\": \"Compressor\", \"name\": \"badComp\"," + "   \"inlet\": \"nonexistent.gasOut\"}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed with warnings: " + result);
    assertTrue(result.hasWarnings(), "Should have wiring warnings");
    assertNotNull(result.getProcessSystem().getUnit("goodSep"));
    // The unwired compressor should have been removed from the process
    assertNull(result.getProcessSystem().getUnit("badComp"));
  }

  @Test
  void testBuildMixerDownstreamWiring() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"s1\"," + "   \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Stream\", \"name\": \"s2\"," + "   \"properties\": {\"flowRate\": [20000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Mixer\", \"name\": \"Mix\"," + "   \"inlets\": [\"s1\", \"s2\"]},"
        + "  {\"type\": \"Separator\", \"name\": \"Sep\"," + "   \"inlet\": \"Mix.outlet\"}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("Mix"));
    assertNotNull(result.getProcessSystem().getUnit("Sep"));
  }

  @Test
  void testBuildFullProcessChain() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "},"
        + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\","
        + "   \"properties\": {\"flowRate\": [50000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Separator\", \"name\": \"HPsep\"," + "   \"inlet\": \"feed\"},"
        + "  {\"type\": \"Compressor\", \"name\": \"comp\"," + "   \"inlet\": \"HPsep.gasOut\","
        + "   \"properties\": {\"outletPressure\": 100.0}}," + "  {\"type\": \"Cooler\", \"name\": \"cooler\","
        + "   \"inlet\": \"comp\"," + "   \"properties\": {\"outTemperature\": [30.0, \"C\"]}},"
        + "  {\"type\": \"valve\", \"name\": \"lpValve\"," + "   \"inlet\": \"HPsep.liquidOut\","
        + "   \"properties\": {\"outletPressure\": 10.0}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    ProcessSystem process = result.getProcessSystem();
    assertNotNull(process.getUnit("feed"));
    assertNotNull(process.getUnit("HPsep"));
    assertNotNull(process.getUnit("comp"));
    assertNotNull(process.getUnit("cooler"));
    assertNotNull(process.getUnit("lpValve"));
  }

  @Test
  void testBuildWithGasScrubber() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.85, \"ethane\": 0.10, \"propane\": 0.05}" + "},"
        + "\"process\": [" + "  {\"type\": \"Stream\", \"name\": \"feed\","
        + "   \"properties\": {\"flowRate\": [50000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"GasScrubber\", \"name\": \"scrubber\"," + "   \"inlet\": \"feed\"},"
        + "  {\"type\": \"Compressor\", \"name\": \"comp\"," + "   \"inlet\": \"scrubber.gasOut\","
        + "   \"properties\": {\"outletPressure\": 100.0}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    ProcessSystem process = result.getProcessSystem();
    assertNotNull(process.getUnit("scrubber"));
    assertTrue(process.getUnit("scrubber") instanceof neqsim.process.equipment.separator.GasScrubber);
    assertNotNull(process.getUnit("comp"));
  }

  /** Each transfer is relative to the source phase rather than the total inlet. */
  @Test
  void feedEntrainmentMovesSourcePhaseMass() {
    String json = "{\"autoRun\":true,\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":50,"
        + "\"mixingRule\":\"classic\",\"multiPhaseCheck\":true,\"components\":{\"methane\":0.7,\"nC10\":0.2,\"water\":0.1}},"
        + "\"process\":[{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[50000,\"kg/hr\"]}},"
        + "{\"type\":\"ThreePhaseSeparator\",\"name\":\"HP\",\"inlet\":\"feed\",\"properties\":{\"entrainment\":[]}}]}";
    ThreePhaseSeparator base = (ThreePhaseSeparator) new JsonProcessBuilder().build(json).getProcessSystem()
        .getUnit("HP");
    double oil = base.getOilOutStream().getFlowRate("kg/hr");
    double water = base.getWaterOutStream().getFlowRate("kg/hr");
    assertTrue(oil > 0 && water > 0);
    for (boolean oilToWater : new boolean[] {true, false}) {
      String pair = oilToWater ? "\"phaseFrom\":\"oil\",\"phaseTo\":\"aqueous\""
          : "\"phaseFrom\":\"aqueous\",\"phaseTo\":\"oil\"";
      String spec = "[{\"value\":0.01,\"specType\":\"mole\",\"specifiedStream\":\"feed\"," + pair + "}]";
      SimulationResult result = new JsonProcessBuilder().build(json.replace("[]", spec));
      assertTrue(result.isSuccess(), () -> result.getErrors().toString());
      ThreePhaseSeparator sep = (ThreePhaseSeparator) result.getProcessSystem().getUnit("HP");
      double transfer = 0.01 * (oilToWater ? oil : -water);
      assertEquals(oil - transfer, sep.getOilOutStream().getFlowRate("kg/hr"), 1e-5);
      assertEquals(water + transfer, sep.getWaterOutStream().getFlowRate("kg/hr"), 1e-5);
    }
  }

  @Test
  void testBuildWithEntrainment() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"mixingRule\": \"classic\"," + "  \"multiPhaseCheck\": true,"
        + "  \"components\": {\"methane\": 0.70, \"nC10\": 0.20, \"water\": 0.10}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [50000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"ThreePhaseSeparator\", \"name\": \"3PS\"," + "   \"inlet\": \"feed\","
        + "   \"properties\": {" + "     \"entrainment\": [" + "       {\"value\": 0.05, \"specType\": \"volume\","
        + "        \"specifiedStream\": \"product\"," + "        \"phaseFrom\": \"aqueous\", \"phaseTo\": \"oil\"},"
        + "       {\"value\": 0.002, \"specType\": \"volume\"," + "        \"specifiedStream\": \"product\","
        + "        \"phaseFrom\": \"oil\", \"phaseTo\": \"aqueous\"}" + "     ]" + "   }}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("3PS"));
  }

  /**
   * Build a compression loop whose mixer is defined before its recycle. The named tear stream is deliberately declared
   * last to exercise forward references.
   *
   * @param mixerReturn inlet reference for the returning gas
   * @param outlet optional tear stream name, or null to use the builder's initial guess
   * @return result of building and running the loop
   */
  private SimulationResult compressionLoop(String mixerReturn, String outlet) {
    String tear = outlet == null ? "" : ",\"outlet\":\"" + outlet + "\"";
    String json = "{\"autoRun\":true,\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":50,"
        + "\"mixingRule\":\"classic\",\"components\":{\"methane\":0.9,\"ethane\":0.1}},\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[10000,\"kg/hr\"]}},"
        + "{\"type\":\"Mixer\",\"name\":\"mix\",\"inlets\":[\"feed\",\"" + mixerReturn + "\"]},"
        + "{\"type\":\"Compressor\",\"name\":\"comp\",\"inlet\":\"mix.outlet\","
        + "\"properties\":{\"outletPressure\":70,\"isentropicEfficiency\":0.75}},"
        + "{\"type\":\"Splitter\",\"name\":\"spl\",\"inlet\":\"comp.outlet\","
        + "\"properties\":{\"splitFactors\":[0.995,0.005]}},"
        + "{\"type\":\"ThrottlingValve\",\"name\":\"valve\",\"inlet\":\"spl.split1\","
        + "\"properties\":{\"outletPressure\":50}},"
        + "{\"type\":\"Recycle\",\"name\":\"rcy\",\"inlet\":\"valve.outlet\"" + tear
        + ",\"properties\":{\"accelerationMethod\":\"WEGSTEIN\",\"tolerance\":1e-7}},"
        + "{\"type\":\"Stream\",\"name\":\"tear\",\"properties\":{\"flowRate\":[1e-6,\"kg/hr\"]}}]}";
    return new JsonProcessBuilder().build(json);
  }

  /** Check the actual stream identity and the steady mass balance independently of the convergence flag. */
  @Test
  void explicitRecycleOutletReachesForwardMixer() {
    for (String ref : new String[] {"rcy.outlet", "tear"}) {
      SimulationResult result = compressionLoop(ref, "tear");
      assertTrue(result.isSuccess(), result.getErrors().toString());
      ProcessSystem process = result.getProcessSystem();
      Mixer mixer = (Mixer) process.getUnit("mix");
      Recycle recycle = (Recycle) process.getUnit("rcy");
      assertSame(process.getUnit("tear"), recycle.getOutletStream());
      assertSame(recycle.getOutletStream(), mixer.getInletStreams().get(1), ref);
      // At steady state the 99.5% product must carry the entire fresh feed.
      double circulation = 10000.0 / 0.995;
      assertEquals(circulation, mixer.getOutletStream().getFlowRate("kg/hr"), 1e-4, ref);
      assertEquals(0.005 * circulation, recycle.getOutletStream().getFlowRate("kg/hr"), 1e-4, ref);
      assertEquals(10000.0, ((Splitter) process.getUnit("spl")).getSplitStream(0).getFlowRate("kg/hr"), 1e-4, ref);
    }
  }

  /** An implicit tear still closes the same loop without a user-supplied outlet. */
  @Test
  void implicitRecycleOutletStillClosesCompressionLoop() {
    SimulationResult result = compressionLoop("rcy.outlet", null);
    assertTrue(result.isSuccess(), result.getErrors().toString());
    Mixer mixer = (Mixer) result.getProcessSystem().getUnit("mix");
    assertEquals(10000.0 / 0.995, mixer.getOutletStream().getFlowRate("kg/hr"), 1e-4);
  }

  /** A missing explicit outlet must not leave a successful process wired to an unused guess. */
  @Test
  void missingRecycleOutletFailsBeforeSimulation() {
    SimulationResult result = compressionLoop("rcy.outlet", "typo");
    assertTrue(result.isError());
    assertTrue(result.getErrors().stream().anyMatch(e -> "INVALID_RECYCLE_OUTLET".equals(e.getCode())
        && e.getMessage().contains("typo") && e.getMessage().contains("rcy")));
  }

  @Test
  void testBuildWithRecycleLoop() {
    // Tests that a recycle loop (Mixer → Cooler → Separator → Recycle → back to Mixer)
    // builds and runs correctly with the iterative wiring + guess stream.
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"mixingRule\": \"classic\","
        + "  \"components\": {\"methane\": 0.80, \"ethane\": 0.10, \"propane\": 0.10}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [50000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Mixer\", \"name\": \"mix\"," + "   \"inlets\": [\"feed\", \"rcy.outlet\"]},"
        + "  {\"type\": \"Cooler\", \"name\": \"cool\"," + "   \"inlet\": \"mix.outlet\","
        + "   \"properties\": {\"outTemperature\": 288.15}}," + "  {\"type\": \"Separator\", \"name\": \"flash\","
        + "   \"inlet\": \"cool.outlet\"}," + "  {\"type\": \"Recycle\", \"name\": \"rcy\","
        + "   \"inlet\": \"flash.liquidOut\"," + "   \"properties\": {\"tolerance\": 0.01}}" + "],"
        + "\"autoRun\": true" + "}";

    SimulationResult result = ProcessSystem.fromJsonAndRun(json);
    assertFalse(result.isError(), "Build+run should not error: " + result);
    ProcessSystem process = result.getProcessSystem();
    assertNotNull(process);
    assertNotNull(process.getUnit("rcy"), "Recycle should exist");
    assertNotNull(process.getUnit("mix"), "Mixer should exist");
    assertNotNull(process.getUnit("flash"), "Flash should exist");
    // Verify the process ran — feed stream should have non-zero flow
    Stream feed = (Stream) process.getUnit("feed");
    assertTrue(feed.getFlowRate("kg/hr") > 0, "Feed flow should be positive");
  }

  @Test
  void testBuildWithAdjuster() {
    // Tests that an Adjuster wires its adjusted/target variables correctly
    // from JSON properties (no inlet/inlets — references other equipment).
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"mixingRule\": \"classic\","
        + "  \"components\": {\"methane\": 0.80, \"ethane\": 0.10, \"propane\": 0.10}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [50000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Separator\", \"name\": \"sep\"," + "   \"inlet\": \"feed\"},"
        + "  {\"type\": \"Compressor\", \"name\": \"comp\"," + "   \"inlet\": \"sep.gasOut\","
        + "   \"properties\": {\"outletPressure\": 100.0}}," + "  {\"type\": \"Cooler\", \"name\": \"cooler\","
        + "   \"inlet\": \"comp.outlet\"," + "   \"properties\": {\"outTemperature\": 303.15}},"
        + "  {\"type\": \"Adjuster\", \"name\": \"adj\"," + "   \"properties\": {"
        + "     \"adjustedEquipment\": \"comp\"," + "     \"adjustedVariable\": \"pressure\","
        + "     \"targetEquipment\": \"cooler\"," + "     \"targetVariable\": \"temperature\","
        + "     \"targetValue\": 313.15," + "     \"tolerance\": 0.5" + "   }}" + "]," + "\"autoRun\": true" + "}";

    SimulationResult result = ProcessSystem.fromJsonAndRun(json);
    assertFalse(result.isError(), "Build+run should not error: " + result);
    ProcessSystem process = result.getProcessSystem();
    assertNotNull(process);
    assertNotNull(process.getUnit("adj"), "Adjuster should exist");
    assertNotNull(process.getUnit("comp"), "Compressor should exist");
    assertNotNull(process.getUnit("cooler"), "Cooler should exist");
  }

  @Test
  void testBuildWithUnisimCalculatorPassThrough() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"mixingRule\": \"classic\","
        + "  \"components\": {\"methane\": 0.80, \"ethane\": 0.10, \"propane\": 0.10}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [50000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"UnisimCalculator\", \"name\": \"BAL-1\"," + "   \"inlet\": \"feed\","
        + "   \"properties\": {\"sourceOperationType\": \"balanceop\","
        + "                    \"calculationMode\": \"passThrough\"}},"
        + "  {\"type\": \"Splitter\", \"name\": \"TEE-104\"," + "   \"inlet\": \"BAL-1.outlet\","
        + "   \"properties\": {\"splitNumber\": 2}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    ProcessSystem process = result.getProcessSystem();
    assertNotNull(process.getUnit("BAL-1"));
    assertNotNull(process.getUnit("TEE-104"));
    assertNotNull(process.resolveStreamReference("BAL-1.outlet"));
    assertNotNull(process.resolveStreamReference("TEE-104.split0"));
    UnisimCalculator calculator = (UnisimCalculator) process.getUnit("BAL-1");
    assertEquals("balanceop", calculator.getSourceOperationType());
  }

  @Test
  void testBuildSubFlowsheetAliasAsUnisimCalculator() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"mixingRule\": \"classic\"," + "  \"components\": {\"methane\": 1.0}" + "},"
        + "\"process\": [" + "  {\"type\": \"SubFlowsheet\", \"name\": \"Luva\","
        + "   \"properties\": {\"sourceOperationType\": \"templateop\"}}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertNotNull(result.getProcessSystem().getUnit("Luva"));
    assertTrue(result.getProcessSystem().getUnit("Luva") instanceof UnisimCalculator);
  }

  @Test
  void testBuildWithExplicitConnectionsMetadata() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 1.0}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"},"
        + "  {\"type\": \"Separator\", \"name\": \"Sep\", \"inlet\": \"feed\"}" + "]," + "\"connections\": ["
        + "  {\"from\": \"feed\", \"to\": \"Sep\", \"sourcePort\": \"outlet\", \"targetPort\": \"inlet\", \"type\": \"MATERIAL\"}"
        + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    assertEquals(1, result.getProcessSystem().getConnections().size());
    assertEquals(ProcessConnection.ConnectionType.MATERIAL,
        result.getProcessSystem().getConnections().get(0).getType());
  }

  @Test
  void testBuildWithMechanicalDesignPayload() {
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"components\": {\"methane\": 0.9, \"ethane\": 0.1}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\", \"properties\": {\"flowRate\": [10000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Separator\", \"name\": \"Sep\", \"inlet\": \"feed\","
        + "   \"properties\": {\"mechanicalDesign\": {\"gasLoadFactor\": 0.107, \"retentionTime\": 120.0}}}" + "]"
        + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    neqsim.process.equipment.separator.Separator sep = (neqsim.process.equipment.separator.Separator) result
        .getProcessSystem().getUnit("Sep");
    sep.initMechanicalDesign();
    neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesign design = (neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesign) sep
        .getMechanicalDesign();
    assertEquals(0.107, design.getGasLoadFactor(), 1e-12);
    assertEquals(120.0, design.getRetentionTime(), 1e-12);
  }

  @Test
  void testSplitterSplitNumberDefaultsToEqualSplit() {
    // A Splitter configured with only a "splitNumber" (no explicit split
    // factors or per-outlet flow rates) must default to an EQUAL split across
    // all outlets. Sending all flow to the first outlet starves the other
    // branches, and with them recycle-tear streams, so that cross-connected
    // loops diverge.
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"mixingRule\": \"classic\","
        + "  \"components\": {\"methane\": 0.80, \"ethane\": 0.10, \"propane\": 0.10}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [30000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Splitter\", \"name\": \"tee\"," + "   \"inlet\": \"feed\","
        + "   \"properties\": {\"splitNumber\": 3}}" + "]," + "\"autoRun\": true" + "}";

    SimulationResult result = ProcessSystem.fromJsonAndRun(json);
    assertFalse(result.isError(), "Build+run should not error: " + result);
    ProcessSystem process = result.getProcessSystem();
    neqsim.process.equipment.splitter.Splitter tee = (neqsim.process.equipment.splitter.Splitter) process
        .getUnit("tee");
    assertNotNull(tee, "Splitter should exist");
    // Each of the three outlet streams should carry ~1/3 of the feed flow.
    double feedFlow = ((Stream) process.getUnit("feed")).getFlowRate("kg/hr");
    for (int i = 0; i < 3; i++) {
      StreamInterface branch = tee.getSplitStream(i);
      assertEquals(feedFlow / 3.0, branch.getFlowRate("kg/hr"), feedFlow * 1e-3,
          "Outlet " + i + " should carry one third of the feed flow");
    }
  }

  /**
   * Builds and runs a feed of 1000 kg/hr into a splitter.
   *
   * @param splitterProperties JSON properties of the splitter
   * @return result of the build and run
   */
  private static SimulationResult runSplitter(String splitterProperties) {
    return ProcessSystem.fromJsonAndRun("{\"fluid\": {\"model\": \"SRK\", \"temperature\": 298.15, \"pressure\": 50.0,"
        + "\"mixingRule\": \"classic\", \"components\": {\"methane\": 0.9, \"ethane\": 0.1}}, \"process\": ["
        + "{\"type\": \"Stream\", \"name\": \"feed\", \"properties\": {\"flowRate\": [1000.0, \"kg/hr\"]}},"
        + "{\"type\": \"Splitter\", \"name\": \"tee\", \"inlet\": \"feed\", \"properties\": " + splitterProperties
        + "}], \"autoRun\": true}");
  }

  @Test
  void splitNumberKeepsTheSplitGivenBesideIt() {
    for (String properties : new String[] {"{\"splitNumber\": 2, \"splitFactors\": [0.3, 0.7]}",
        "{\"splitFactors\": [0.3, 0.7], \"splitNumber\": 2}",
        "{\"flowRates\": [300.0, -1], \"flowUnit\": \"kg/hr\", \"splitNumber\": 2}"}) {
      SimulationResult result = runSplitter(properties);
      assertFalse(result.isError(), properties + " -> " + result);
      neqsim.process.equipment.splitter.Splitter tee = (neqsim.process.equipment.splitter.Splitter) result
          .getProcessSystem().getUnit("tee");
      assertEquals(300.0, tee.getSplitStream(0).getFlowRate("kg/hr"), 1e-6, properties);
      assertEquals(700.0, tee.getSplitStream(1).getFlowRate("kg/hr"), 1e-6, properties);
    }
  }

  @Test
  void splitNumberThatContradictsTheSplitIsRefused() {
    for (String properties : new String[] {"{\"splitNumber\": 2, \"splitFactors\": [0.3, 0.3, 0.4]}",
        "{\"splitNumber\": 3, \"flowRates\": [300.0, -1], \"flowUnit\": \"kg/hr\"}"}) {
      SimulationResult result = runSplitter(properties);
      assertTrue(result.isError(), properties);
      assertTrue(result.getErrors().stream().anyMatch(error -> "SPLIT_NUMBER_MISMATCH".equals(error.getCode())),
          properties + " -> " + result);
    }
  }

  @Test
  void testPartialMixerForwardInletReattachedByCompletionPass() {
    // A Mixer whose inlet list includes a FORWARD stream reference ("branch.outlet")
    // that only resolves after a build-time cycle is broken. The mixer is
    // force-partial-wired (dropping the not-yet-resolvable forward inlet) to break
    // the cycle; the completion pass must re-attach that inlet once every unit
    // exists, so no material stream (and its mass/components) is silently lost.
    // Regression guard for the over-stabilized-oil bug where a dropped forward
    // inlet carried all the light ends.
    String json = "{" + "\"fluid\": {" + "  \"model\": \"SRK\"," + "  \"temperature\": 298.15,"
        + "  \"pressure\": 50.0," + "  \"mixingRule\": \"classic\","
        + "  \"components\": {\"methane\": 0.80, \"ethane\": 0.10, \"propane\": 0.10}" + "}," + "\"process\": ["
        + "  {\"type\": \"Stream\", \"name\": \"feed\"," + "   \"properties\": {\"flowRate\": [50000.0, \"kg/hr\"]}},"
        + "  {\"type\": \"Mixer\", \"name\": \"mix\","
        + "   \"inlets\": [\"feed\", \"rcy.outlet\", \"branch.outlet\"]},"
        + "  {\"type\": \"Separator\", \"name\": \"flash\"," + "   \"inlet\": \"mix.outlet\"},"
        + "  {\"type\": \"ThrottlingValve\", \"name\": \"branch\"," + "   \"inlet\": \"flash.gasOut\","
        + "   \"properties\": {\"outletPressure\": 40.0}}," + "  {\"type\": \"Recycle\", \"name\": \"rcy\","
        + "   \"inlet\": \"flash.liquidOut\"}" + "]" + "}";

    SimulationResult result = new JsonProcessBuilder().build(json);
    assertTrue(result.isSuccess(), "Build should succeed: " + result);
    ProcessSystem process = result.getProcessSystem();
    neqsim.process.equipment.mixer.Mixer mix = (neqsim.process.equipment.mixer.Mixer) process.getUnit("mix");
    assertNotNull(mix, "Mixer should exist");
    // All THREE inlets must be attached (feed + rcy.outlet + branch.outlet) — the
    // forward 'branch.outlet' inlet must be restored by the completion pass.
    assertEquals(3, mix.getInletStreams().size(),
        "Completion pass must re-attach the dropped forward inlet (no stream lost)");
  }

  /**
   * Builds a CPA flowsheet with water and a three-phase separator.
   *
   * @param multiPhaseCheck the fluid field to add, or an empty string to leave it out
   * @param separatorType the separator type
   * @return the simulation result
   */
  private static SimulationResult runWetThreePhaseCase(String multiPhaseCheck, String separatorType) {
    return ProcessSystem
        .fromJsonAndRun("{\"fluid\":{\"model\":\"CPA\",\"temperature\":333.15,\"pressure\":70," + "\"mixingRule\":10,"
            + multiPhaseCheck + "\"components\":{\"methane\":0.70,\"propane\":0.10,\"nC10\":0.17,\"water\":0.03}},"
            + "\"process\":[{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[100000,\"kg/hr\"]}},"
            + "{\"type\":\"" + separatorType + "\",\"name\":\"sep\",\"inlet\":\"feed\"}]}");
  }

  /**
   * Calculates the enthalpy leaving a separator minus the enthalpy entering it.
   *
   * @param process the solved process with units feed and sep
   * @return the enthalpy gap in W
   */
  private static double enthalpyGap(ProcessSystem process) {
    double gap = -((Stream) process.getUnit("feed")).getFluid().getEnthalpy();
    for (StreamInterface outlet : process.getUnit("sep").getOutletStreams()) {
      gap += outlet.getFluid().getEnthalpy();
    }
    return gap;
  }

  /**
   * Verifies that a wet feed keeps its aqueous phase when multiPhaseCheck is left out (EvenSol/NeqSim-Colab#617).
   */
  @Test
  void testWetFeedToThreePhaseSeparatorClosesEnthalpy() {
    SimulationResult result = runWetThreePhaseCase("", "ThreePhaseSeparator");
    ProcessSystem process = result.getProcessSystem();

    assertEquals(3, ((Stream) process.getUnit("feed")).getFluid().getNumberOfPhases());
    assertEquals(0.0, enthalpyGap(process), 100.0);
    assertTrue(result.getWarnings().stream().noneMatch(w -> w.contains("multiPhaseCheck")));
  }

  /**
   * Verifies that an explicit false is kept and reported, also without a three-phase separator.
   */
  @Test
  void testExplicitMultiPhaseCheckIsKeptAndReported() {
    SimulationResult off = runWetThreePhaseCase("\"multiPhaseCheck\":false,", "ThreePhaseSeparator");
    Stream feed = (Stream) off.getProcessSystem().getUnit("feed");
    assertFalse(feed.getFluid().doMultiPhaseCheck());
    assertTrue(Math.abs(enthalpyGap(off.getProcessSystem())) > 1.0e5);
    assertEquals(1, off.getWarnings().stream().filter(w -> w.contains("multiPhaseCheck off")).count());

    SimulationResult twoPhase = runWetThreePhaseCase("\"multiPhaseCheck\":false,", "Separator");
    assertFalse(((Stream) twoPhase.getProcessSystem().getUnit("feed")).getFluid().doMultiPhaseCheck());
    assertEquals(1, twoPhase.getWarnings().stream().filter(w -> w.contains("multiPhaseCheck off")).count());
    assertTrue(twoPhase.getWarnings().stream().noneMatch(w -> w.contains("three-phase separator")));
  }

  /**
   * Builds a feed and a two-phase separator, without a multiPhaseCheck field.
   *
   * @param components component block of the fluid
   * @return the simulation result
   */
  private static SimulationResult runTwoPhaseSeparator(String components) {
    return ProcessSystem.fromJsonAndRun("{\"fluid\":{\"model\":\"CPA\",\"temperature\":293.15,\"pressure\":50,"
        + "\"mixingRule\":10,\"components\":{" + components + "}},"
        + "\"process\":[{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[100000,\"kg/hr\"]}},"
        + "{\"type\":\"Separator\",\"name\":\"sep\",\"inlet\":\"feed\"}]}");
  }

  /**
   * Verifies that the gas from a two-phase separator holds the stable amount of water (EvenSol/NeqSim-Colab#720).
   */
  @Tag("slow")
  @Test
  void testWetFeedToTwoPhaseSeparatorGivesStableWaterContent() {
    SimulationResult result = runTwoPhaseSeparator(
        "\"methane\":0.70,\"ethane\":0.10,\"propane\":0.08,\"n-heptane\":0.07,\"water\":0.05");
    ProcessSystem process = result.getProcessSystem();

    assertEquals(3, ((Stream) process.getUnit("feed")).getFluid().getNumberOfPhases());
    StreamInterface gas = ((neqsim.process.equipment.separator.Separator) process.getUnit("sep")).getGasOutStream();
    // 4,240 ppm without the check
    assertEquals(570.0e-6, gas.getFluid().getComponent("water").getz(), 10.0e-6);
    assertEquals(0.0, enthalpyGap(process), 100.0);
    assertTrue(result.getWarnings().stream().noneMatch(w -> w.contains("multiPhaseCheck")));
  }

  /**
   * Verifies that the check stays off where a second liquid cannot form, so these flowsheets keep the faster flash.
   */
  @Test
  void testCheckStaysOffWithoutWaterAndCondensable() {
    for (String components : new String[] {"\"methane\":0.80,\"propane\":0.10,\"n-heptane\":0.10",
        "\"methane\":0.95,\"water\":0.05", "\"methane\":0.90,\"n-heptane\":0.10,\"water\":0.0"}) {
      SimulationResult result = runTwoPhaseSeparator(components);
      Stream feed = (Stream) result.getProcessSystem().getUnit("feed");
      assertFalse(feed.getFluid().doMultiPhaseCheck(), components);
      assertTrue(result.getWarnings().stream().noneMatch(w -> w.contains("multiPhaseCheck")), components);
    }
  }

  /**
   * Verifies that an exported flowsheet keeps the check off when the user switched it off.
   */
  @Test
  void testExportKeepsExplicitCheckOff() {
    SimulationResult off = runWetThreePhaseCase("\"multiPhaseCheck\":false,", "Separator");
    String exported = off.getProcessSystem().toJson();
    SimulationResult replay = ProcessSystem.fromJsonAndRun(exported);
    assertFalse(((Stream) replay.getProcessSystem().getUnit("feed")).getFluid().doMultiPhaseCheck());
  }

  /**
   * Verifies that a supplied fluid is reported but not changed.
   */
  @Test
  void testSuppliedWetFluidIsReportedButNotChanged() {
    neqsim.thermo.system.SystemInterface fluid = new neqsim.thermo.system.SystemSrkCPAstatoil(333.15, 70.0);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("nC10", 0.17);
    fluid.addComponent("water", 0.03);
    fluid.setMixingRule(10);
    String json = "{\"process\":[{\"type\":\"Stream\",\"name\":\"feed\","
        + "\"properties\":{\"flowRate\":[1000,\"kg/hr\"]}},"
        + "{\"type\":\"ThreePhaseSeparator\",\"name\":\"sep\",\"inlet\":\"feed\"}]}";
    SimulationResult result = JsonProcessBuilder.buildAndRun(json, fluid);

    assertFalse(fluid.doMultiPhaseCheck());
    assertEquals(1, result.getWarnings().stream().filter(w -> w.contains("multiPhaseCheck off")).count());
  }

  /** A negative stream rate is refused in all three notations, and a closed line with zero rate still runs. */
  @Test
  void negativeStreamRateIsRefused() {
    String model = "{'fluid':{'model':'SRK','temperature':298.15,'pressure':20.0,'mixingRule':'classic',"
        + "'components':{'methane':1.0}},'process':[{'type':'Stream','name':'feed','properties':{'flowRate':RATE}},"
        + "{'type':'Compressor','name':'K','inlet':'feed','properties':{'outletPressure':[60.0,'bara']}}]}";
    for (String rate : new String[] {"-1000.0", "[-1000.0,'kg/hr']", "{'value':-1000.0,'unit':'kg/hr'}"}) {
      SimulationResult refused = ProcessSystem.fromJsonAndRun(model.replace("RATE", rate).replace('\'', '"'));
      assertTrue(refused.isError(), rate);
      assertEquals("NEGATIVE_FLOW_RATE", refused.getErrors().get(0).getCode(), rate);
      assertEquals("feed", refused.getErrors().get(0).getUnit(), rate);
    }
    SimulationResult closed = ProcessSystem.fromJsonAndRun(model.replace("RATE", "[0.0,'kg/hr']").replace('\'', '"'));
    assertFalse(closed.isError(), String.valueOf(closed.getErrors()));
  }
}

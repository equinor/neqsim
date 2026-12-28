package neqsim.integration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Date;
import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import com.google.gson.JsonParser;
import neqsim.process.equipment.pipeline.twophasepipe.LagrangianSlugTracker;
import neqsim.process.fielddevelopment.reservoir.ReservoirCouplingExporter;
import neqsim.process.mechanicaldesign.SystemMechanicalDesign;
import neqsim.process.mpc.SubrModlExporter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.optimizer.EclipseVFPExporter;
import neqsim.process.util.optimizer.LiftCurveTable;
import neqsim.pvtsimulation.reservoirproperties.relpermeability.RelPermTableType;
import neqsim.pvtsimulation.reservoirproperties.relpermeability.RelativePermeabilityGenerator;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Machine-readable numbers must survive comma decimals and the Norwegian Unicode minus sign. */
@Isolated
class LocaleIndependentExportTest {
  private static final Locale NORWEGIAN = Locale.forLanguageTag("nb-NO");
  private final Locale original = Locale.getDefault(Locale.Category.FORMAT);

  /** CSV and JSON must preserve the lift-table layout and decimal values. */
  @Test
  void liftTableExportsUseDecimalPoints() {
    LiftCurveTable table = new LiftCurveTable(new double[] {500.0, 1000.0}, new double[] {50.0, 75.0},
        new double[][] {{95.5, 120.25}, {101.5, 126.75}});
    Locale.setDefault(Locale.Category.FORMAT, Locale.ROOT);
    String csv = table.toCSV();
    String json = table.toJson();
    assertTrue(csv.contains("1000.0000,101.5000,126.7500"));
    Locale.setDefault(Locale.Category.FORMAT, NORWEGIAN);
    assertEquals(csv, table.toCSV());
    assertEquals(json, table.toJson());
    assertEquals(126.75, JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("bhpValues").get(1)
        .getAsJsonArray().get(1).getAsDouble());
  }

  /** Numeric slug and mechanical-design JSON must parse under a comma-decimal locale. */
  @Test
  void processJsonExportsUseDecimalPoints() {
    LagrangianSlugTracker tracker = new LagrangianSlugTracker();
    SystemMechanicalDesign design = new SystemMechanicalDesign(new ProcessSystem());
    Locale.setDefault(Locale.Category.FORMAT, Locale.ROOT);
    String slugJson = tracker.toJson();
    String designJson = design.generateJsonSummary();
    Locale.setDefault(Locale.Category.FORMAT, NORWEGIAN);
    assertEquals(slugJson, tracker.toJson());
    assertEquals(designJson, design.generateJsonSummary());
    assertEquals(0.0, JsonParser.parseString(slugJson).getAsJsonObject().get("simulationTime").getAsDouble());
    assertEquals(0.0, JsonParser.parseString(designJson).getAsJsonObject().get("totalWeight").getAsDouble());
  }

  /** COMPDAT and SubrModl exports must use the decimal point for numeric fields. */
  @Test
  void simulatorAndMpcExportsUseDecimalPoints(@TempDir Path directory) throws IOException {
    EclipseVFPExporter vfp = new EclipseVFPExporter();
    vfp.setFlowRates(new double[] {1000.25});
    SubrModlExporter mpc = new SubrModlExporter(new ProcessSystem()).addParameter("target", 12.345, "bar");
    Path expected = directory.resolve("expected.txt");
    Path actual = directory.resolve("actual.txt");
    Locale.setDefault(Locale.Category.FORMAT, Locale.ROOT);
    String compdat = vfp.exportCOMPDAT("WELL");
    mpc.exportConfiguration(expected.toString());
    Locale.setDefault(Locale.Category.FORMAT, NORWEGIAN);
    mpc.exportConfiguration(actual.toString());
    assertTrue(compdat.contains("1000.25"));
    assertEquals(compdat, vfp.exportCOMPDAT("WELL"));
    assertTrue(Files.readString(expected).contains("12.345"));
    assertEquals(Files.readString(expected), Files.readString(actual));
  }

  @AfterEach
  void restoreFormatLocale() {
    Locale.setDefault(Locale.Category.FORMAT, original);
  }

  @Test
  void relativePermeabilityUsesDecimalPoints() {
    RelativePermeabilityGenerator table = new RelativePermeabilityGenerator();
    table.setTableType(RelPermTableType.SWOF);
    table.setSwc(0.2);
    table.setSorw(0.25);
    Locale.setDefault(Locale.Category.FORMAT, Locale.ROOT);
    String expected = table.toEclipseKeyword();
    assertTrue(expected.contains("0.22894737  0.00277008"));
    Locale.setDefault(Locale.Category.FORMAT, NORWEGIAN);
    assertEquals(expected, table.toEclipseKeyword());
  }

  @Test
  void scheduleUsesEnglishMonthsAndDecimalPoints() {
    Locale.setDefault(Locale.Category.FORMAT, Locale.ROOT);
    String expected = schedule();
    assertTrue(expected.contains(" MAY 2024"));
    assertTrue(expected.contains("'PLATFORM'  5000.5  2000000.0  0.0"));
    Locale.setDefault(Locale.Category.FORMAT, NORWEGIAN);
    assertEquals(expected, schedule());
  }

  /**
   * Build the schedule under the current format locale.
   *
   * @return all schedule records, excluding the wall-clock timestamp in the header
   */
  private String schedule() {
    ReservoirCouplingExporter exporter = new ReservoirCouplingExporter();
    Date date = Date.from(Instant.parse("2024-05-15T12:00:00Z"));
    exporter.addGroupConstraint(date, "PLATFORM", 5000.5, 2.0e6, 0.0);
    exporter.addWellControl(date, "PROD", "BHP", 120.5);
    exporter.addVfpReference(date, "PROD", 17);
    String keywords = exporter.getEclipseKeywords();
    return keywords.substring(keywords.indexOf("SCHEDULE"));
  }

  @Test
  void productionAndInjectionKeywordsKeepFractionalCoordinates() {
    Locale.setDefault(Locale.Category.FORMAT, Locale.ROOT);
    String expected = vfpKeywords();
    assertTrue(expected.contains("1000.5"));
    assertTrue(expected.contains("125.75"));
    assertTrue(expected.contains("VFPINJ"));
    Locale.setDefault(Locale.Category.FORMAT, NORWEGIAN);
    assertEquals(expected, vfpKeywords());
  }

  /**
   * Generate synthetic VFP records to test formatting without relying on a well correlation.
   *
   * @return both tables after the timestamp comment
   */
  private String vfpKeywords() {
    ReservoirCouplingExporter exporter = new ReservoirCouplingExporter();
    exporter.setPressureRange(50.5, 75.5, 2);
    exporter.setRateRange(500.5, 1000.5, 2);
    exporter.setWctRange(0.1, 0.2, 2);
    exporter.setGorRange(45.5, 55.5, 2);
    exporter.setVlpProvider((rate, thp, wct, gor, lift) -> thp + 75.25);
    exporter.generateVfpProd("PROD", null, 1);
    exporter.generateVfpInj("INJ", null, 2);
    String keywords = exporter.getEclipseKeywords();
    return keywords.substring(keywords.indexOf("  1  "));
  }

  @Test
  void reservoirCsvKeepsColumnBoundaries() {
    ReservoirCouplingExporter exporter = new ReservoirCouplingExporter();
    Locale.setDefault(Locale.Category.FORMAT, Locale.ROOT);
    double[] pressures = {50.5};
    double[] temperatures = {298.5};
    int[] years = {2024};
    double[] oil = {5000.5};
    double[] gas = {2.0e6};
    double[] water = {20.5};
    String separator = exporter.exportSeparatorEfficiency("Sep", pressures, temperatures);
    String forecast = exporter.exportProductionForecastCsv(years, oil, gas, water);
    assertEquals(5, separator.split("\n")[3].split(",").length);
    assertEquals(7, forecast.split("\n")[1].split(",").length);
    Locale.setDefault(Locale.Category.FORMAT, NORWEGIAN);
    assertEquals(separator, exporter.exportSeparatorEfficiency("Sep", pressures, temperatures));
    assertEquals(forecast, exporter.exportProductionForecastCsv(years, oil, gas, water));
  }

  @Test
  void aqueousIonTableParsesNegativeExponents() {
    SystemElectrolyteCPAstatoil brine = new SystemElectrolyteCPAstatoil(298.15, 1.0);
    brine.addComponent("water", 55.5);
    brine.addComponent("Na+", 1.0);
    brine.addComponent("Cl-", 1.0);
    brine.setMixingRule(10);
    ThermodynamicOperations ops = new ThermodynamicOperations(brine);
    ops.TPflash();
    int phase = brine.getPhaseNumberOfPhase("aqueous");
    Locale.setDefault(Locale.Category.FORMAT, Locale.ROOT);
    ops.calcIonComposition(phase);
    String[][] expected = ops.getResultTable();
    assertEquals("water", expected[1][0]);
    assertTrue(Double.parseDouble(expected[2][3]) < 1.0);
    Locale.setDefault(Locale.Category.FORMAT, NORWEGIAN);
    ops.calcIonComposition(phase);
    assertArrayEquals(expected, ops.getResultTable());
  }
}

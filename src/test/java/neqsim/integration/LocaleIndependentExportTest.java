package neqsim.integration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.time.Instant;
import java.util.Date;
import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import neqsim.process.fielddevelopment.reservoir.ReservoirCouplingExporter;
import neqsim.pvtsimulation.reservoirproperties.relpermeability.RelPermTableType;
import neqsim.pvtsimulation.reservoirproperties.relpermeability.RelativePermeabilityGenerator;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Machine-readable numbers must survive comma decimals and the Norwegian Unicode minus sign. */
@Isolated
class LocaleIndependentExportTest {
  private static final Locale NORWEGIAN = Locale.forLanguageTag("nb-NO");
  private final Locale original = Locale.getDefault(Locale.Category.FORMAT);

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

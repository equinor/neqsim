package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.standards.gasquality.Standard_ISO6976;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for ProcessSystem stream summary methods.
 */
class ProcessSystemStreamSummaryTest {

  @Test
  void testGetStreamSummaryTable() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 25.0, 50.0);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("ethane", 0.1);
    fluid.addComponent("propane", 0.05);
    fluid.addComponent("n-pentane", 0.05);
    fluid.setMixingRule("classic");

    Stream feed = new Stream("Feed", fluid);
    feed.setFlowRate(10000.0, "kg/hr");

    Separator sep = new Separator("HP Sep", feed);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(sep);
    process.run();

    String table = process.getStreamSummaryTable();
    assertNotNull(table, "Stream summary table should not be null");
    assertFalse(table.isEmpty(), "Stream summary table should not be empty");

    // Table should contain key headers
    assertTrue(table.contains("Temperature"), "Table should contain temperature row");
    assertTrue(table.contains("Pressure"), "Table should contain pressure row");
    assertTrue(table.contains("methane"), "Table should contain methane");
    assertTrue(table.contains("Feed"), "Table should contain feed stream name");
  }

  @Test
  void testGetStreamSummaryJson() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 30.0, 40.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("ethane", 0.1);
    fluid.setMixingRule("classic");

    Stream feed = new Stream("InletGas", fluid);
    feed.setFlowRate(5000.0, "kg/hr");

    Separator sep = new Separator("TestSep", feed);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(sep);
    process.run();

    String json = process.getStreamSummaryJson();
    assertNotNull(json, "JSON summary should not be null");
    assertFalse(json.isEmpty(), "JSON summary should not be empty");

    // Should be valid JSON-like structure with stream names
    assertTrue(json.contains("InletGas"), "JSON should contain feed stream name");
    assertTrue(json.contains("temperature_C"), "JSON should contain temperature field");
    assertTrue(json.contains("pressure_bara"), "JSON should contain pressure field");
    assertTrue(json.contains("methane"), "JSON should contain component name");
  }

  @Test
  void testGetAllStreams() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 20.0, 60.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("ethane", 0.15);
    fluid.setMixingRule("classic");

    Stream feed = new Stream("FeedStream", fluid);
    feed.setFlowRate(8000.0, "kg/hr");

    Separator sep = new Separator("Separator", feed);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(sep);
    process.run();

    java.util.List<neqsim.process.equipment.stream.StreamInterface> streams = process.getAllStreams();
    assertNotNull(streams, "getAllStreams should not return null");
    // Should have at least the feed stream, gas outlet, and liquid outlet
    assertTrue(streams.size() >= 1, "Should find at least 1 stream");
  }

  @Test
  void molarFlowIsInKilomolesPerHour() {
    Stream feed = createFeed(0.35);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.run();
    JsonObject summary = JsonParser.parseString(process.getStreamSummaryJson()).getAsJsonObject()
        .getAsJsonObject("feed");
    double mass = summary.get("massFlow_kg_hr").getAsDouble();
    double molarMass = summary.get("molarMass_kg_kmol").getAsDouble();
    assertEquals(50.0, mass, 1.0e-8);
    assertEquals(mass / molarMass, summary.get("molarFlow_kmole_hr").getAsDouble(), 1.0e-9);
  }

  @Test
  void gasReportExcludesCondensedHydrocarbons() {
    verifyGasReport(createFeed(0.35), 2);
  }

  @Test
  void dryGasKeepsTheWholeStreamBasis() {
    verifyGasReport(createFeed(0.0), 1);
  }

  private Stream createFeed(double heavyFraction) {
    SystemInterface fluid = new SystemSrkEos(298.15, 10.0);
    fluid.addComponent("methane", 0.9 - heavyFraction);
    fluid.addComponent("ethane", 0.1);
    if (heavyFraction > 0.0) {
      fluid.addComponent("n-heptane", heavyFraction);
    }
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(50.0, "kg/hr");
    return feed;
  }

  private void verifyGasReport(Stream feed, int phases) {
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.run();
    assertEquals(phases, feed.getFluid().getNumberOfPhases());
    double beta = feed.getFluid().getBeta();
    SystemInterface gas = feed.getFluid().phaseToSystem("gas");
    Standard_ISO6976 standard = new Standard_ISO6976(gas, 15.0, 15.0, "volume");
    standard.setReferenceState("real");
    standard.calculate();
    JsonObject props = JsonParser.parseString(process.getReport_json()).getAsJsonObject().getAsJsonObject("feed")
        .getAsJsonObject("properties").getAsJsonObject("gas");
    assertEquals(gas.getFlowRate("Sm3/hr"), props.getAsJsonObject("gas flow").get("value").getAsDouble(), 1.0e-6);
    assertEquals(standard.getValue("SuperiorCalorificValue") / 1000.0,
        props.getAsJsonObject("GCV (15/15)").get("value").getAsDouble(), 1.0e-8);
    assertEquals(standard.getValue("SuperiorWobbeIndex") / 1000.0,
        props.getAsJsonObject("WI (15/15)").get("value").getAsDouble(), 1.0e-8);
    assertEquals(standard.getValue("RelativeDensity"),
        props.getAsJsonObject("relative density").get("value").getAsDouble(), 1.0e-9);
    assertEquals(beta, feed.getFluid().getBeta(), 1.0e-12);
    assertEquals(50.0, feed.getFlowRate("kg/hr"), 1.0e-8);
  }
}

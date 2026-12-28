package neqsim.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Base64;
import java.util.zip.GZIPInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.runners.ProcessRunner;

/**
 * Exercises the optional process drawing against the layout checker actually shipped with the MCP server.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class StrictProcessDrawingTest {
  private static final String FEED = "{\"type\":\"Stream\",\"name\":\"Feed\",\"properties\":{\"flowRate\":[1200,\"kg/hr\"]}}";
  private static final String COMPRESSOR = "{\"type\":\"Compressor\",\"name\":\"K-101\",\"inlet\":\"Feed\","
      + "\"properties\":{\"outletPressure\":[35,\"bara\"]}}";
  private static final String TRAIN = FEED + "," + COMPRESSOR
      + ",{\"type\":\"Stream\",\"name\":\"Product\",\"inlet\":\"K-101\"}";

  private static final String REVIEW = "\"includeDrawio\":true,\"allowDrawioWarnings\":true,";

  /** The option and the distinction between PASS and WARN must be discoverable by MCP clients. */
  @Test
  void processSchemaAdvertisesReviewCopies() {
    JsonObject input = JsonParser.parseString(neqsim.mcp.catalog.SchemaCatalog.processInputSchema()).getAsJsonObject();
    assertEquals("boolean",
        input.getAsJsonObject("properties").getAsJsonObject("allowDrawioWarnings").get("type").getAsString());
    JsonObject output = JsonParser.parseString(neqsim.mcp.catalog.SchemaCatalog.processOutputSchema())
        .getAsJsonObject();
    String description = output.getAsJsonObject("properties").getAsJsonObject("drawio").get("description")
        .getAsString();
    assertTrue(description.contains("WARN") && description.contains("reviewOnly"));
  }

  private String mixer(int feeds) {
    StringBuilder units = new StringBuilder();
    StringBuilder names = new StringBuilder();
    for (int i = 0; i < feeds; i++) {
      units.append(FEED.replace("Feed", "Feed" + i)).append(',');
      if (i > 0) {
        names.append(',');
      }
      names.append("\"Feed").append(i).append("\"");
    }
    return units + "{\"type\":\"Mixer\",\"name\":\"Mix\",\"inlets\":[" + names + "]},"
        + "{\"type\":\"Separator\",\"name\":\"Sep\",\"inlet\":\"Mix\"}";
  }

  @Test
  void warningOnlyXmlRequiresOptInAndRetainsFindings() throws Exception {
    String units = mixer(3);
    JsonObject strict = run(units, "\"includeDrawio\":true,").getAsJsonObject("drawio");
    assertEquals("FAIL", strict.get("status").getAsString());
    assertFalse(strict.has("content"));
    assertEquals(strict, run(units, "\"includeDrawio\":true,\"allowDrawioWarnings\":false,").get("drawio"));
    JsonObject drawing = run(units, REVIEW).getAsJsonObject("drawio");
    assertEquals("WARN", drawing.get("status").getAsString(), drawing.toString());
    assertTrue(drawing.get("reviewOnly").getAsBoolean());
    assertEquals("process-review.drawio", drawing.get("fileName").getAsString());
    assertEquals(strict.get("sheets"), drawing.get("sheets"));
    assertTrue(drawing.getAsJsonArray("sheets").get(0).getAsJsonObject().getAsJsonArray("findings").size() > 0);
    byte[] file = Base64.getDecoder().decode(drawing.get("content").getAsString());
    try (InputStream xml = new GZIPInputStream(new ByteArrayInputStream(file))) {
      Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml);
      assertEquals("mxfile", document.getDocumentElement().getTagName());
      assertEquals(1, document.getElementsByTagName("diagram").getLength());
    }
  }

  @Test
  void nativeOverlapsAndCheckerErrorsStillBlockReviewCopies() {
    JsonObject nativeOverlap = run(mixer(4), REVIEW).getAsJsonObject("drawio");
    assertTrue(nativeOverlap.get("nativeReview").toString().contains("LINE_OVERLAP"));
    assertEquals("FAIL", nativeOverlap.get("status").getAsString());
    assertFalse(nativeOverlap.has("content"));
    JsonObject errors = run(mixer(10), REVIEW).getAsJsonObject("drawio");
    assertTrue(
        errors.getAsJsonArray("sheets").get(0).getAsJsonObject().getAsJsonObject("counts").get("ERROR").getAsInt() > 0);
    assertEquals("FAIL", errors.get("status").getAsString());
    assertFalse(errors.has("content"));
    assertFalse(run(FEED, REVIEW).getAsJsonObject("drawio").has("content"));
  }

  @Test
  void modelReturnsAllSheetsOrWithholdsTheWholeFile() throws Exception {
    String area = "{\"fluid\":{\"model\":\"SRK\",\"components\":{\"methane\":1.0},"
        + "\"temperature\":300,\"pressure\":20,\"mixingRule\":\"classic\"},\"process\":[";
    String prefix = "{" + REVIEW + "\"areas\":{\"first\":" + area + mixer(3) + "]},\"second\":" + area;
    String suffix = "]}}}";
    JsonObject review = JsonParser.parseString(ProcessRunner.run(prefix + TRAIN + suffix)).getAsJsonObject()
        .getAsJsonObject("drawio");
    assertEquals("WARN", review.get("status").getAsString(), review.toString());
    assertEquals(2, review.getAsJsonArray("sheets").size());
    byte[] data = Base64.getDecoder().decode(review.get("content").getAsString());
    try (InputStream xml = new GZIPInputStream(new ByteArrayInputStream(data))) {
      Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml);
      assertEquals(2, document.getElementsByTagName("diagram").getLength());
    }
    JsonObject failed = JsonParser.parseString(ProcessRunner.run(prefix + mixer(10) + suffix)).getAsJsonObject()
        .getAsJsonObject("drawio");
    assertEquals("FAIL", failed.get("status").getAsString());
    assertFalse(failed.has("content"));
  }

  @Test
  void reviewOptionIsBooleanAndDoesNotRequestADrawingByItself() {
    assertEquals("error",
        run(TRAIN, "\"includeDrawio\":true,\"allowDrawioWarnings\":\"true\",").get("status").getAsString());
    assertFalse(run(TRAIN, "\"allowDrawioWarnings\":true,").has("drawio"));
    JsonObject pass = run(TRAIN, REVIEW).getAsJsonObject("drawio");
    assertEquals("PASS", pass.get("status").getAsString());
    assertEquals("process.drawio", pass.get("fileName").getAsString());
    assertFalse(pass.has("reviewOnly"));
  }

  /**
   * Runs a process through the production entry point.
   *
   * @param units comma-separated JSON equipment definitions
   * @param option JSON option, including trailing comma when present
   * @return decoded runner response
   */
  private JsonObject run(String units, String option) {
    String input = "{" + option + "\"fluid\":{\"model\":\"SRK\",\"components\":{\"methane\":1.0},\"temperature\":300,"
        + "\"pressure\":20,\"mixingRule\":\"classic\"},\"process\":[" + units + "]}";
    return JsonParser.parseString(ProcessRunner.run(input)).getAsJsonObject();
  }

  /**
   * Every returned process sheet must have a strict pass and occur exactly once in the editable XML.
   *
   * @throws Exception when the compressed drawing cannot be decoded
   */
  @Test
  void deliversEditableDrawingOnlyAfterPassingThePackagedChecker() throws Exception {
    JsonObject result = run(TRAIN, "\"includeDrawio\":true,");
    assertEquals("success", result.get("status").getAsString());
    JsonObject drawing = result.getAsJsonObject("drawio");
    assertEquals("PASS", drawing.get("status").getAsString(), drawing.toString());
    JsonObject sheet = drawing.getAsJsonArray("sheets").get(0).getAsJsonObject();
    assertEquals(0, sheet.getAsJsonObject("counts").get("WARN").getAsInt());
    assertEquals(0, sheet.getAsJsonObject("counts").get("ERROR").getAsInt());
    byte[] file = Base64.getDecoder().decode(drawing.get("content").getAsString());
    try (InputStream xml = new GZIPInputStream(new ByteArrayInputStream(file))) {
      Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml);
      assertEquals("mxfile", document.getDocumentElement().getTagName());
      assertEquals(drawing.getAsJsonArray("sheets").size(), document.getElementsByTagName("diagram").getLength());
      assertTrue(document.getElementsByTagName("mxCell").getLength() > 3);
    }
  }

  /** A missing layout must never qualify as a successful drawing, and the process results remain usable. */
  @Test
  void isolatedStreamRetainsProcessReportAndWithholdsDrawing() {
    JsonObject result = run(FEED, "\"includeDrawio\":true,");
    assertTrue(result.has("report"));
    JsonObject drawing = result.getAsJsonObject("drawio");
    assertFalse("PASS".equals(drawing.get("status").getAsString()));
    assertFalse(drawing.has("content"));
  }

  /** Named terminal streams preserve the gas, oil and water nozzles of the three-phase separator. */
  @Test
  void wrappedThreePhaseProductsRetainDistinctNozzles() {
    String units = FEED + ",{\"type\":\"ThreePhaseSeparator\",\"name\":\"V-101\",\"inlet\":\"Feed\"},"
        + "{\"type\":\"Stream\",\"name\":\"Gas product\",\"inlet\":\"V-101.gasOut\"},"
        + "{\"type\":\"Stream\",\"name\":\"Oil product\",\"inlet\":\"V-101.oilOut\"},"
        + "{\"type\":\"Stream\",\"name\":\"Water product\",\"inlet\":\"V-101.waterOut\"}";
    JsonObject result = run(units, "\"includeDrawio\":true,");
    JsonObject drawing = result.getAsJsonObject("drawio");
    assertEquals(1, drawing.getAsJsonArray("sheets").size());
    assertFalse(drawing.toString().contains("PORT_CROWDED"), drawing.toString());
    assertFalse(drawing.toString().contains("LINE_OVERLAP"), drawing.toString());
    if (!"PASS".equals(drawing.get("status").getAsString())) {
      assertFalse(drawing.has("content"));
    }
  }

  /** The normal process response has no drawing, and strings are rejected as options. */
  @Test
  void defaultsOffAndRejectsInvalidOption() {
    assertFalse(run(TRAIN, "").has("drawio"));
    assertEquals("error", run(TRAIN, "\"includeDrawio\":\"false\",").get("status").getAsString());
  }
}

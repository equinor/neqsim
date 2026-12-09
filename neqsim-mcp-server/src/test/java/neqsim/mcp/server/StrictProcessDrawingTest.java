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
  private static final String TRAIN = FEED + "," + COMPRESSOR + ",{\"type\":\"Stream\",\"name\":\"Product\",\"inlet\":\"K-101\"}";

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

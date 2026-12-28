package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Software-contract tests for {@link VisualizationRunner}.
 *
 * @author Even Solbraa
 * @version 1.1
 */
class VisualizationRunnerTest {

  @Test
  void documentedFlowsheetAliasReturnsCanonicalMermaidContract() {
    JsonObject result = run("{\"type\":\"flowsheetDiagram\",\"title\":\"Separation\","
        + "\"equipment\":[{\"name\":\"Feed\",\"type\":\"Stream\"}," + "{\"name\":\"HP Sep\",\"type\":\"Separator\"}]}");

    assertSuccess(result, "flowsheet", "text/x-mermaid", "mermaid");
    assertTrue(result.get("mermaid").getAsString().contains("n0 --> n1"));
  }

  /** Preserve equipment text while keeping generated IDs distinct and free of keywords. */
  @Test
  void flowsheetUsesDistinctNodeIdsAndQuotesLabels() {
    JsonObject result = run("""
        {"type":"flowsheetDiagram","equipment":[
          {"name":"Cooler (E-101)","type":"cooler"},
          {"name":"end","type":"valve"},{"name":"V-1","type":"separator"},
          {"name":"V 1","type":"separator"}],"connections":[
          {"from":"Cooler (E-101)","to":"end"},{"from":"end","to":"V-1"},
          {"from":"V-1","to":"V 1"}]}
        """);
    assertSuccess(result, "flowsheet", "text/x-mermaid", "mermaid");
    String graph = result.get("mermaid").getAsString();
    assertTrue(graph.contains("n0[[\"Cooler (E-101)\"]]"), graph);
    assertTrue(graph.contains("n1{\"end\"}"), graph);
    assertTrue(graph.contains("n2{{\"V-1\"}}"), graph);
    assertTrue(graph.contains("n3{{\"V 1\"}}"), graph);
    assertTrue(graph.contains("n0 --> n1\n    n1 --> n2\n    n2 --> n3\n"), graph);
  }

  /** Keep quotes, hashes, pipes and newlines from changing the Mermaid label delimiters. */
  @Test
  void flowsheetEscapesNodeAndEdgeLabelText() {
    JsonObject result = run("""
        {"type":"flowsheet","equipment":[{"name":"Feed #1","type":"stream"},{"name":"Cooler"}],
          "connections":[{"from":"Feed #1","to":"Cooler","label":"A|B \\"quoted\\"\\nlabel"}]}
        """);
    assertSuccess(result, "flowsheet", "text/x-mermaid", "mermaid");
    String graph = result.get("mermaid").getAsString();
    assertTrue(graph.contains("n0([\"Feed #35;1\"])"), graph);
    assertTrue(graph.contains("style n0 fill:"), graph);
    assertTrue(graph.contains("n0 -->|\"A#124;B #quot;quoted#quot; label\"| n1"), graph);
  }

  /** Give the caller actionable feedback instead of an empty successful diagram. */
  @Test
  void flowsheetWithoutEquipmentReturnsWarning() {
    for (String fields : new String[] {"\"process\":[{\"name\":\"Feed\"}]", "\"equipment\":[]", "\"equipment\":{}"}) {
      JsonObject result = run("{\"type\":\"flowsheet\"," + fields + "}");
      assertEquals("warning", result.getAsJsonObject("qualityGate").get("verdict").getAsString());
      assertTrue(result.getAsJsonArray("warnings").get(0).getAsString().contains("equipment"), result.toString());
      assertFalse(result.has("mermaid"), result.toString());
    }
  }

  /** Reject ambiguous and unknown endpoints and preserve an explicit empty connection list. */
  @Test
  void flowsheetValidatesConnectionsAndEquipmentNames() {
    assertError(VisualizationRunner.run("""
        {"type":"flowsheet","equipment":[{"name":"Valve"},{"name":"Valve"}]}
        """));
    assertError(VisualizationRunner.run("""
        {"type":"flowsheet","equipment":[{"name":"Valve"}],"connections":[{"from":"Valve","to":"Missing"}]}
        """));
    assertError(VisualizationRunner.run("""
        {"type":"flowsheet","equipment":[{"name":"Valve"}],"connections":{}}
        """));
    JsonObject isolated = run("""
        {"type":"flowsheet","equipment":[{"name":"Valve"},{"name":"Cooler"}],"connections":[]}
        """);
    assertFalse(isolated.get("mermaid").getAsString().contains("-->"));
  }

  @Test
  void tableAliasesReturnCanonicalHtmlContractAndHonorCaption() {
    for (String type : new String[] {"propertyTable", "styledTable", "table"}) {
      JsonObject result = run("{\"type\":\"" + type + "\",\"caption\":\"Stream Summary\","
          + "\"headers\":[\"Property\",\"Value\"],\"rows\":[[\"Pressure\",\"50 bara\"]]}");

      assertSuccess(result, "propertyTable", "text/html", "html");
      assertTrue(result.get("html").getAsString().contains("Stream Summary"));
    }
  }

  @Test
  void nonNumericalChartTypesReturnStableSvgContracts() {
    JsonObject bar = run("{\"type\":\"barChart\",\"labels\":[\"A\",\"B\"],\"values\":[1,2]}");
    JsonObject pie = run("{\"type\":\"pieChart\",\"categories\":[\"A\",\"B\"],\"values\":[1,2]}");
    JsonObject line = run("{\"type\":\"lineChart\",\"xValues\":[0,1],\"yValues\":[1,2]}");

    assertSuccess(bar, "barChart", "image/svg+xml", "svg");
    assertSuccess(pie, "pieChart", "image/svg+xml", "svg");
    for (String type : new String[] {"barChart", "pieChart"}) {
      String request = "{\"type\":\"" + type + "\",\"labels\":[\"A\",\"B\"],\"values\":[1,2]}";
      assertEquals(run(request), run(request.replace("labels", "categories")));
    }
    assertSuccess(line, "lineChart", "image/svg+xml", "svg");
  }

  @Test
  void chartAndTableTextIsEscaped() {
    JsonObject chart = run(
        "{\"type\":\"barChart\",\"title\":\"<unsafe>&\"," + "\"labels\":[\"<label>\"],\"values\":[1]}");
    JsonObject table = run(
        "{\"type\":\"propertyTable\",\"title\":\"<unsafe>&\"," + "\"headers\":[\"<header>\"],\"rows\":[[\"<cell>\"]]}");

    String svg = chart.get("svg").getAsString();
    String html = table.get("html").getAsString();
    assertTrue(svg.contains("&lt;unsafe&gt;&amp;"));
    assertTrue(svg.contains("&lt;label&gt;"));
    assertFalse(svg.contains("<unsafe>"));
    assertTrue(html.contains("&lt;unsafe&gt;&amp;"));
    assertTrue(html.contains("&lt;header&gt;"));
    assertTrue(html.contains("&lt;cell&gt;"));
    assertFalse(html.contains("<unsafe>"));
  }

  @Test
  void nullMalformedMissingAndUnknownTypesFailClosed() {
    assertError(VisualizationRunner.run(null));
    assertError(VisualizationRunner.run("{"));
    assertError(VisualizationRunner.run("{}"));
    assertError(VisualizationRunner.run("{\"type\":\"unknown\"}"));
  }

  @Test
  void emptyChartArraysFailClosed() {
    assertError(VisualizationRunner.run("{\"type\":\"barChart\",\"labels\":[],\"values\":[]}"));
    assertError(VisualizationRunner.run("{\"type\":\"pieChart\",\"categories\":[],\"values\":[]}"));
    assertError(VisualizationRunner.run("{\"type\":\"lineChart\",\"xValues\":[],\"yValues\":[]}"));
  }

  @Test
  void mismatchedChartArraysFailClosedInsteadOfTruncating() {
    assertError(VisualizationRunner.run("{\"type\":\"barChart\",\"labels\":[\"A\",\"B\"],\"values\":[1]}"));
    assertError(VisualizationRunner.run("{\"type\":\"pieChart\",\"categories\":[\"A\"],\"values\":[1,2]}"));
    assertError(VisualizationRunner.run("{\"type\":\"lineChart\",\"xValues\":[0,1],\"yValues\":[1]}"));
  }

  /** The gas of NeqSim-Colab issue 637, where kelvin was plotted as pressure. */
  @Test
  void phaseEnvelopeAgreesWithTheEnvelopeTool() {
    String gas = "\"model\":\"SRK\",\"components\":{\"methane\":0.85,\"ethane\":0.10,\"propane\":0.05}}";
    JsonObject chart = run("{\"type\":\"phaseEnvelope\"," + gas);
    assertSuccess(chart, "phaseEnvelope", "image/svg+xml", "svg");
    JsonObject extremes = chart.getAsJsonObject("criticalPoints");
    double cricondenbar = extremes.getAsJsonObject("cricondenbar").get("pressure_bara").getAsDouble();
    double cricondentherm = extremes.getAsJsonObject("cricondentherm").get("temperature_C").getAsDouble();
    assertEquals(75.1, cricondenbar, 0.2);
    assertEquals(-27.7, cricondentherm, 0.2);
    double highestPressure = 0.0;
    double highestTemperature = -300.0;
    for (com.google.gson.JsonElement element : chart.getAsJsonArray("dataPoints")) {
      highestPressure = Math.max(highestPressure, element.getAsJsonObject().get("pressure_bara").getAsDouble());
      highestTemperature = Math.max(highestTemperature, element.getAsJsonObject().get("temperature_C").getAsDouble());
    }
    assertEquals(cricondenbar, highestPressure, 0.5);
    assertEquals(cricondentherm, highestTemperature, 0.5);
    String svg = chart.get("svg").getAsString();
    assertTrue(svg.contains("Dew point") && svg.contains("Bubble point") && svg.contains("Critical point"));
    assertEquals(2, svg.split("<polyline").length - 1);
  }

  @Test
  void compressorMapShowsOnlySuppliedData() {
    assertError(VisualizationRunner.run("{\"type\":\"compressorMap\"}"));
    assertError(VisualizationRunner
        .run("{\"type\":\"compressorMap\",\"speeds\":[9000,10000],\"flows\":[[1,2]]," + "\"heads\":[[3,2]]}"));
    String curves = "\"speeds\":[9000,10000],\"flows\":[[3000,4000,5000],[3300,4400,5500]],"
        + "\"heads\":[[90,85,70],[110,104,86]],\"surgeCurve\":{\"flow\":[3000,3300],\"head\":[90,110]}";
    for (String input : new String[] {curves, "\"compressorChart\":{" + curves + "}"}) {
      JsonObject map = run("{\"type\":\"compressorMap\"," + input + "}");
      String svg = map.get("svg").getAsString();
      assertEquals(3, svg.split("<polyline").length - 1);
      assertTrue(svg.contains("9000 rpm") && svg.contains("Surge line"));
      assertFalse(svg.contains("Operating point"));
    }
    String point = run("{\"type\":\"compressorMap\",\"inletFlow\":5000,\"pressureRatio\":3}").get("svg").getAsString();
    assertTrue(point.contains("Operating point"));
    assertFalse(point.contains("kW") || point.contains("Surge"));
  }

  @Test
  void negativeBarIsDrawnBelowZero() {
    String svg = run("{\"type\":\"barChart\",\"labels\":[\"Heater\",\"Cooler\"],\"values\":[1200,-900]}").get("svg")
        .getAsString();
    java.util.regex.Matcher bars = java.util.regex.Pattern
        .compile("class='bar' x='[-.0-9]+' y='([-.0-9]+)' width='[-.0-9]+' height='([-.0-9]+)'").matcher(svg);
    assertTrue(bars.find());
    double zero = Double.parseDouble(bars.group(1)) + Double.parseDouble(bars.group(2));
    double up = Double.parseDouble(bars.group(2));
    assertTrue(bars.find());
    assertEquals(zero, Double.parseDouble(bars.group(1)), 0.11);
    assertEquals(up * 0.75, Double.parseDouble(bars.group(2)), 0.2);
  }

  @Test
  void lineChartTakesSeveralSeriesAndLimits() {
    String svg = run("{\"type\":\"lineChart\",\"xValues\":[0,1,2],\"series\":[{\"name\":\"SRK\",\"y\":[17.5,41,58.2]},"
        + "{\"name\":\"PR\",\"y\":[18,40,57]}],\"limits\":[{\"label\":\"Design\",\"value\":95}]}").get("svg")
        .getAsString();
    assertEquals(2, svg.split("<polyline").length - 1);
    assertTrue(svg.contains(">SRK<") && svg.contains(">PR<") && svg.contains(">Design<"));
    assertTrue(svg.contains(">20<") && svg.contains(">100<"), svg);
  }

  private static JsonObject run(String json) {
    return JsonParser.parseString(VisualizationRunner.run(json)).getAsJsonObject();
  }

  private static void assertSuccess(JsonObject result, String type, String mimeType, String contentField) {
    assertEquals("success", result.get("status").getAsString(), result.toString());
    assertEquals(type, result.get("visualizationType").getAsString());
    assertEquals(mimeType, result.get("mimeType").getAsString());
    assertTrue(result.has(contentField));
  }

  private static void assertError(String result) {
    JsonObject error = JsonParser.parseString(result).getAsJsonObject();
    assertEquals("error", error.get("status").getAsString(), result);
    assertTrue(error.has("message"));
  }
}

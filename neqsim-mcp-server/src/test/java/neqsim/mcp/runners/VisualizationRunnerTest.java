package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.util.NeqSimVersion;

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
    JsonObject provenance = chart.getAsJsonObject("chartProvenance");
    assertEquals("phaseEnvelopeCalculation", provenance.get("dataOrigin").getAsString());
    assertEquals("SRK", provenance.get("calculationModel").getAsString());
    JsonObject data = chart.getAsJsonObject("chartData");
    assertEquals("Temperature (°C)", data.get("xLabel").getAsString());
    assertEquals("Pressure (bara)", data.get("yLabel").getAsString());
    for (com.google.gson.JsonElement element : data.getAsJsonArray("series")) {
      JsonObject series = element.getAsJsonObject();
      String branch = series.get("name").getAsString().equals("Dew point") ? "dew" : "bubble";
      int index = 0;
      for (com.google.gson.JsonElement sample : chart.getAsJsonArray("dataPoints")) {
        JsonObject row = sample.getAsJsonObject();
        if (branch.equals(row.get("branch").getAsString())) {
          assertEquals(row.get("temperature_C").getAsDouble(), series.getAsJsonArray("x").get(index).getAsDouble());
          assertEquals(row.get("pressure_bara").getAsDouble(), series.getAsJsonArray("y").get(index).getAsDouble());
          index++;
        }
      }
      assertEquals(index, series.getAsJsonArray("x").size());
    }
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

  @Test
  void chartDataUsesExactCoordinatesAndDisclosedRenderer() {
    JsonObject result = run("""
        {"type":"lineChart","title":"Comparison","xLabel":"Pressure (bara)","yLabel":"Density (kg/m3)",
         "footer":"Test feed","xValues":[10,30],"series":[{"name":"SRK","y":[1.23456789,2.34]},
         {"name":"PR","x":[20,40],"y":[1.23,2.345]}],
         "points":[{"label":"Measured","x":15,"y":1.2}],"limits":[{"label":"Max","axis":"y","value":3}]}
        """);
    JsonObject data = result.getAsJsonObject("chartData");
    assertEquals("xy", data.get("kind").getAsString());
    assertEquals("Pressure (bara)", data.get("xLabel").getAsString());
    assertEquals("Density (kg/m3)", data.get("yLabel").getAsString());
    JsonArray series = data.getAsJsonArray("series");
    assertEquals(2, series.size());
    assertEquals(1.23456789, series.get(0).getAsJsonObject().getAsJsonArray("y").get(0).getAsDouble());
    assertEquals(40.0, series.get(1).getAsJsonObject().getAsJsonArray("x").get(1).getAsDouble());
    assertEquals("Measured", data.getAsJsonArray("points").get(0).getAsJsonObject().get("label").getAsString());
    assertEquals("y", data.getAsJsonArray("limits").get(0).getAsJsonObject().get("axis").getAsString());
    assertEquals(3.0, data.getAsJsonArray("limits").get(0).getAsJsonObject().get("value").getAsDouble());
    JsonObject provenance = result.getAsJsonObject("chartProvenance");
    assertEquals("callerSupplied", provenance.get("dataOrigin").getAsString());
    assertEquals(NeqSimVersion.get(), provenance.get("rendererNeqSimVersion").getAsString());
    assertFalse(provenance.has("calculationModel"));
    assertTrue(result.get("svg").getAsString().contains("Test feed | Rendered by NeqSim"));
  }

  @Test
  void missingLineValuesAreGapsAndIsolatedSamplesStayVisible() {
    JsonObject result = run("""
        {"type":"lineChart","xValues":[0,1,2,3,4,5,6,7],"yValues":[1,2,null,3,4,null,5,null]}
        """);
    assertSuccess(result, "lineChart", "image/svg+xml", "svg");
    String svg = result.get("svg").getAsString();
    assertEquals(2, svg.split("<polyline").length - 1, svg);
    assertTrue(svg.contains("class='isolated-sample'"), svg);
    JsonArray values = result.getAsJsonObject("chartData").getAsJsonArray("series").get(0).getAsJsonObject()
        .getAsJsonArray("y");
    assertEquals(8, values.size());
    assertTrue(values.get(2).isJsonNull() && values.get(5).isJsonNull() && values.get(7).isJsonNull());
  }

  @Test
  void categoryDataRetainsSignedBarValuesAndPieDoesNotInventProportions() {
    JsonObject bar = run("""
        {"type":"barChart","labels":["Heater","Cooler"],"values":[1200.25,-900.75],"yLabel":"Duty (kW)"}
        """);
    JsonObject data = bar.getAsJsonObject("chartData");
    assertEquals("Duty (kW)", data.get("valueLabel").getAsString());
    assertEquals(-900.75, data.getAsJsonArray("values").get(1).getAsDouble());
    assertEquals("Cooler", data.getAsJsonArray("labels").get(1).getAsString());
    for (String values : new String[] {"[-1,2]", "[0,0]", "[1e308,1e308]"}) {
      assertError(
          VisualizationRunner.run("{\"type\":\"pieChart\",\"labels\":[\"A\",\"B\"],\"values\":" + values + "}"));
    }
    JsonObject pie = run("""
        {"type":"pieChart","labels":["All","None"],"values":[1,0]}
        """);
    String svg = pie.get("svg").getAsString();
    assertTrue(svg.contains("viewBox=") && svg.contains("class='pie-slice'"), svg);
    assertFalse(svg.contains("<path "), svg);
    assertTrue(svg.contains("All (100.0%)"), svg);
    assertEquals(1.0, pie.getAsJsonObject("chartData").getAsJsonArray("values").get(0).getAsDouble());
    assertEquals(0.0, pie.getAsJsonObject("chartData").getAsJsonArray("values").get(1).getAsDouble());
  }

  @Test
  void compressorMapDataContainsSuppliedSpeedLinesAndOperatingPoint() {
    JsonObject result = run("""
        {"type":"compressorMap","speeds":[9000],"flows":[[3000,5000]],"heads":[[90,70]],
         "inletFlow":4000,"polytropicHead":80,"headUnit":"kJ/kg"}
        """);
    JsonObject data = result.getAsJsonObject("chartData");
    assertEquals("Polytropic head (kJ/kg)", data.get("yLabel").getAsString());
    JsonObject speed = data.getAsJsonArray("series").get(0).getAsJsonObject();
    assertEquals("9000 rpm", speed.get("name").getAsString());
    assertEquals(70.0, speed.getAsJsonArray("y").get(1).getAsDouble());
    JsonObject point = data.getAsJsonArray("points").get(0).getAsJsonObject();
    assertEquals(4000.0, point.get("x").getAsDouble());
    assertEquals(80.0, point.get("y").getAsDouble());
    assertFalse(result.getAsJsonObject("chartProvenance").has("calculationModel"));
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

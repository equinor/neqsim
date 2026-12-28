package neqsim.process.processmodel.dexpi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Checks that piping ports lie on the drawn symbols. */
class DexpiShapeCatalogPortTest {
  /**
   * Every port must be on a stroke of its own symbol, and no registration number is claimed.
   *
   * @throws Exception if the document cannot be built
   */
  @Test
  void portsLieOnTheSymbolAndNoRegistrationNumberIsClaimed() throws Exception {
    Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
    Element root = document.createElement("PlantModel");
    document.appendChild(root);
    DexpiShapeCatalog.appendShapeCatalogue(document, root);

    String[] shapes = {DexpiShapeCatalog.SEPARATOR_SHAPE, DexpiShapeCatalog.THREE_PHASE_SEPARATOR_SHAPE,
        DexpiShapeCatalog.COMPRESSOR_SHAPE, DexpiShapeCatalog.PUMP_SHAPE, DexpiShapeCatalog.COOLER_SHAPE,
        DexpiShapeCatalog.HEAT_EXCHANGER_SHAPE, DexpiShapeCatalog.GATE_VALVE_SHAPE, DexpiShapeCatalog.BALL_VALVE_SHAPE,
        DexpiShapeCatalog.CHECK_VALVE_SHAPE, DexpiShapeCatalog.ACTUATED_VALVE_SHAPE,
        DexpiShapeCatalog.CONTROL_VALVE_SHAPE, DexpiShapeCatalog.RELIEF_VALVE_SHAPE};
    for (String name : shapes) {
      Element shape = find(root, name);
      for (boolean inlet : new boolean[] {true, false}) {
        double[] port = DexpiShapeCatalog.port(name, inlet, 0, 1);
        assertTrue(distance(shape, port) < 0.1, name + (inlet ? " inlet" : " outlet") + " port is off the symbol");
      }
    }

    NodeList attributes = document.getElementsByTagName("GenericAttribute");
    for (int index = 0; index < attributes.getLength(); index++) {
      Element attribute = (Element) attributes.item(index);
      if ("SymbolRegistrationNumberAssignmentClass".equals(attribute.getAttribute("Name"))) {
        assertEquals("", attribute.getAttribute("Value"));
      }
    }
  }

  /**
   * Finds a catalogue shape.
   *
   * @param root document root
   * @param name ComponentName
   * @return shape element
   */
  private static Element find(Element root, String name) {
    NodeList all = root.getElementsByTagName("*");
    for (int index = 0; index < all.getLength(); index++) {
      Element element = (Element) all.item(index);
      if (name.equals(element.getAttribute("ComponentName"))) {
        return element;
      }
    }
    throw new AssertionError("Missing shape " + name);
  }

  /**
   * Distance from a point to the nearest straight stroke or circle of a shape.
   *
   * @param shape catalogue shape
   * @param point point
   * @return distance
   */
  private static double distance(Element shape, double[] point) {
    double best = Double.MAX_VALUE;
    NodeList lines = shape.getElementsByTagName("PolyLine");
    for (int line = 0; line < lines.getLength(); line++) {
      NodeList vertices = ((Element) lines.item(line)).getElementsByTagName("Coordinate");
      for (int index = 1; index < vertices.getLength(); index++) {
        double ax = value(vertices.item(index - 1), "X");
        double ay = value(vertices.item(index - 1), "Y");
        double dx = value(vertices.item(index), "X") - ax;
        double dy = value(vertices.item(index), "Y") - ay;
        double length = dx * dx + dy * dy;
        double t = length == 0 ? 0 : Math.max(0, Math.min(1, ((point[0] - ax) * dx + (point[1] - ay) * dy) / length));
        best = Math.min(best, Math.hypot(point[0] - ax - t * dx, point[1] - ay - t * dy));
      }
    }
    NodeList circles = shape.getElementsByTagName("Circle");
    for (int index = 0; index < circles.getLength(); index++) {
      Element circle = (Element) circles.item(index);
      NodeList location = circle.getElementsByTagName("Location");
      if (location.getLength() > 0 && value(location.item(0), "X") == 0 && value(location.item(0), "Y") == 0) {
        best = Math.min(best,
            Math.abs(Math.hypot(point[0], point[1]) - Double.parseDouble(circle.getAttribute("Radius"))));
      }
    }
    return best;
  }

  /**
   * Reads a numeric attribute.
   *
   * @param node element
   * @param name attribute
   * @return value
   */
  private static double value(org.w3c.dom.Node node, String name) {
    return Double.parseDouble(((Element) node).getAttribute(name));
  }
}

package neqsim.process.processmodel.diagram;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.StringWriter;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.Deflater;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Monochrome process-flow-diagram symbols for draw.io (diagrams.net), drawn close to ISO 10628-2.
 *
 * <p>
 * The symbols are read from the stencil library resource {@value #RESOURCE}. Each symbol is embedded in the generated
 * drawing as a self-contained {@code shape=stencil(...)} style, so the {@code .drawio} file opens in any draw.io
 * installation without external libraries and remains editable. Outlines use the cell stroke colour and fills use the
 * cell fill colour, which gives black-and-white drawings by default.
 * </p>
 *
 * <p>
 * The symbols are schematic. Conformity with a specific edition of ISO 10628-2 or a project symbol standard is not
 * claimed and must be confirmed by project review before a drawing is issued.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class DrawioSymbolLibrary {
  /** Class-path location of the stencil library. */
  public static final String RESOURCE = "/neqsim/process/processmodel/diagram/neqsim-iso10628-pfd-symbols.xml";

  /** Lazily loaded shared instance. */
  private static volatile DrawioSymbolLibrary instance;

  /** Symbol definitions keyed by symbol name, in library order. */
  private final Map<String, Symbol> symbols;

  /**
   * One stencil symbol with its natural size, named ports and encoded draw.io style.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class Symbol {
    /** Symbol key (stencil name). */
    private final String key;

    /** Natural width in drawing units (pixels at 1:1 in draw.io). */
    private final double width;

    /** Natural height in drawing units. */
    private final double height;

    /** Named ports as relative {x, y} positions on the symbol bounding box. */
    private final Map<String, double[]> ports;

    /** draw.io style fragment {@code shape=stencil(...);}. */
    private final String style;

    /**
     * Creates a symbol definition.
     *
     * @param key symbol key
     * @param width natural width
     * @param height natural height
     * @param ports named relative ports
     * @param style encoded draw.io style fragment
     */
    private Symbol(String key, double width, double height, Map<String, double[]> ports, String style) {
      this.key = key;
      this.width = width;
      this.height = height;
      this.ports = Collections.unmodifiableMap(ports);
      this.style = style;
    }

    /**
     * Returns the symbol key.
     *
     * @return symbol key
     */
    public String getKey() {
      return key;
    }

    /**
     * Returns the natural symbol width.
     *
     * @return width in drawing units
     */
    public double getWidth() {
      return width;
    }

    /**
     * Returns the natural symbol height.
     *
     * @return height in drawing units
     */
    public double getHeight() {
      return height;
    }

    /**
     * Returns the named ports.
     *
     * @return map from port name to relative {x, y}
     */
    public Map<String, double[]> getPorts() {
      return ports;
    }

    /**
     * Returns whether the symbol defines a port.
     *
     * @param port port name
     * @return true if the port exists
     */
    public boolean hasPort(String port) {
      return ports.containsKey(port);
    }

    /**
     * Returns the encoded draw.io style fragment.
     *
     * @return style fragment {@code shape=stencil(...);}
     */
    public String getStyle() {
      return style;
    }
  }

  /**
   * Loads the library from the class path.
   *
   * @param resource class-path resource
   */
  private DrawioSymbolLibrary(String resource) {
    this.symbols = Collections.unmodifiableMap(load(resource));
  }

  /**
   * Returns the shared library instance.
   *
   * @return symbol library
   */
  public static DrawioSymbolLibrary getInstance() {
    DrawioSymbolLibrary local = instance;
    if (local == null) {
      synchronized (DrawioSymbolLibrary.class) {
        local = instance;
        if (local == null) {
          local = new DrawioSymbolLibrary(RESOURCE);
          instance = local;
        }
      }
    }
    return local;
  }

  /**
   * Returns all symbols in library order.
   *
   * @return unmodifiable map of symbols
   */
  public Map<String, Symbol> getSymbols() {
    return symbols;
  }

  /**
   * Returns whether a symbol exists.
   *
   * @param key symbol key
   * @return true if the symbol is defined
   */
  public boolean contains(String key) {
    return symbols.containsKey(key);
  }

  /**
   * Returns a symbol.
   *
   * @param key symbol key
   * @return the symbol
   * @throws IllegalArgumentException if the key is unknown
   */
  public Symbol get(String key) {
    Symbol symbol = symbols.get(key);
    if (symbol == null) {
      throw new IllegalArgumentException("Unknown draw.io PFD symbol: " + key);
    }
    return symbol;
  }

  /**
   * Parses the stencil library.
   *
   * @param resource class-path resource
   * @return symbols keyed by name
   */
  private static Map<String, Symbol> load(String resource) {
    Map<String, Symbol> result = new LinkedHashMap<String, Symbol>();
    try (InputStream in = DrawioSymbolLibrary.class.getResourceAsStream(resource)) {
      if (in == null) {
        throw new IllegalStateException("Missing symbol library resource " + resource);
      }
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setIgnoringComments(true);
      DocumentBuilder builder = factory.newDocumentBuilder();
      Document document = builder.parse(in);
      NodeList shapes = document.getDocumentElement().getElementsByTagName("shape");
      for (int i = 0; i < shapes.getLength(); i++) {
        Element shape = (Element) shapes.item(i);
        stripWhitespace(shape);
        String key = shape.getAttribute("name");
        double width = Double.parseDouble(shape.getAttribute("w"));
        double height = Double.parseDouble(shape.getAttribute("h"));
        Map<String, double[]> ports = new LinkedHashMap<String, double[]>();
        NodeList constraints = shape.getElementsByTagName("constraint");
        for (int c = 0; c < constraints.getLength(); c++) {
          Element constraint = (Element) constraints.item(c);
          ports.put(constraint.getAttribute("name"), new double[] {Double.parseDouble(constraint.getAttribute("x")),
              Double.parseDouble(constraint.getAttribute("y"))});
        }
        result.put(key, new Symbol(key, width, height, ports, "shape=stencil(" + encode(serialize(shape)) + ");"));
      }
    } catch (RuntimeException ex) {
      throw ex;
    } catch (Exception ex) {
      throw new IllegalStateException("Cannot read symbol library " + resource, ex);
    }
    return result;
  }

  /**
   * Removes whitespace-only text nodes so the embedded stencil stays compact.
   *
   * @param node node to clean recursively
   */
  private static void stripWhitespace(Node node) {
    NodeList children = node.getChildNodes();
    for (int i = children.getLength() - 1; i >= 0; i--) {
      Node child = children.item(i);
      if (child.getNodeType() == Node.TEXT_NODE && child.getTextContent().trim().isEmpty()) {
        node.removeChild(child);
      } else if (child.getNodeType() == Node.COMMENT_NODE) {
        node.removeChild(child);
      } else if (child.getNodeType() == Node.ELEMENT_NODE) {
        stripWhitespace(child);
      }
    }
  }

  /**
   * Serializes one stencil element without XML declaration.
   *
   * @param element stencil element
   * @return XML text
   * @throws Exception if serialization fails
   */
  private static String serialize(Element element) throws Exception {
    TransformerFactory factory = TransformerFactory.newInstance();
    Transformer transformer = factory.newTransformer();
    transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
    transformer.setOutputProperty(OutputKeys.INDENT, "no");
    StringWriter writer = new StringWriter();
    transformer.transform(new DOMSource(element), new StreamResult(writer));
    return writer.toString();
  }

  /**
   * Encodes stencil XML the way draw.io expects inside {@code shape=stencil(...)}: URI-component encoding, raw
   * deflate and Base64.
   *
   * @param xml stencil XML
   * @return encoded payload
   */
  static String encode(String xml) {
    String uri;
    try {
      uri = URLEncoder.encode(xml, "UTF-8").replace("+", "%20").replace("%21", "!").replace("%27", "'")
          .replace("%28", "(").replace("%29", ")").replace("%7E", "~");
    } catch (UnsupportedEncodingException ex) {
      throw new IllegalStateException(ex);
    }
    Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
    deflater.setInput(uri.getBytes(StandardCharsets.US_ASCII));
    deflater.finish();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buffer = new byte[4096];
    while (!deflater.finished()) {
      int n = deflater.deflate(buffer);
      out.write(buffer, 0, n);
    }
    deflater.end();
    return Base64.getEncoder().encodeToString(out.toByteArray());
  }
}

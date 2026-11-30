package neqsim.process.processmodel.diagram;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.absorber.SimpleAbsorber;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.expander.TurboExpanderCompressor;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.dexpi.DexpiTopologyResolver;
import neqsim.process.processmodel.dexpi.DexpiXmlReader;
import neqsim.process.processmodel.dexpi.DexpiXmlReaderException;
import neqsim.process.processmodel.graph.ProcessEdge;
import neqsim.process.processmodel.graph.ProcessGraph;
import neqsim.process.processmodel.graph.ProcessGraphBuilder;
import neqsim.process.processmodel.graph.ProcessNode;
import neqsim.thermo.system.SystemInterface;

/**
 * Writes an editable draw.io (diagrams.net) process flow diagram from a NeqSim {@link ProcessSystem} or a multi-area
 * {@link ProcessModel}.
 *
 * <p>
 * The drawing follows the conventions of ISO 10628-1 (flow diagrams for process plants) and draws symbols close to
 * ISO 10628-2 from {@link DrawioSymbolLibrary}:
 * </p>
 * <ul>
 * <li>Main process flow from left to right; equipment arranged in three horizontal phase bands - gas on top, oil and
 * mixed fluids in the middle, water at the bottom - so gas leaves vessels at the top and liquids at the bottom.</li>
 * <li>Black and white by default ({@link ColorMode#BLACK_AND_WHITE}); main process lines heavier than symbol outlines,
 * energy/utility lines dashed and thin. {@link ColorMode#PHASE_COLOR} colours lines by phase.</li>
 * <li>Every process line carries a stream number in a diamond; stream conditions and compositions are tabulated on
 * stream-data sheets with the same numbers.</li>
 * <li>Large processes are split into several sheets at the ranks with the fewest crossing lines; lines that continue
 * on another sheet, or in another process area of a {@link ProcessModel}, end in reciprocal off-page connectors that
 * name the other sheet and drawing number.</li>
 * <li>Every sheet has a frame, a legend of the symbols used, notes (units, what is not drawn) and a title block with
 * drawing number, sheet, revision, date and status.</li>
 * </ul>
 *
 * <p>
 * All NeqSim unit operations are supported through {@link DrawioSymbolClassifier}: equipment is drawn with a symbol,
 * calculation blocks such as {@code Recycle} and {@code Adjuster} are bridged by the process line they sit on, and
 * analysis objects are listed in the notes. The output is a draft engineering drawing; the symbols are schematic and
 * the drawing must be reviewed before it is issued.
 * </p>
 *
 * <pre>
 * DrawioPfdExporter exporter = new DrawioPfdExporter(process).setTitle("Gas compression").setDrawingNumber("PFD-100");
 * exporter.export(Paths.get("gas_compression.drawio"));
 * </pre>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class DrawioPfdExporter {
  /** Line and symbol colouring. */
  public enum ColorMode {
    /** All symbols and lines black on white (default). */
    BLACK_AND_WHITE,
    /** Symbols black; process lines coloured by phase (gas, oil, water, mixed). */
    PHASE_COLOR
  }

  /** Landscape drawing sheet sizes in draw.io units (1 unit = 0.254 mm). */
  public enum PageFormat {
    /** ISO A3 landscape. */
    A3(1654, 1169),
    /** ISO A2 landscape. */
    A2(2339, 1654),
    /** ISO A1 landscape. */
    A1(3308, 2339);

    /** Page width. */
    private final int width;

    /** Page height. */
    private final int height;

    /**
     * Creates a page format.
     *
     * @param width page width
     * @param height page height
     */
    PageFormat(int width, int height) {
      this.width = width;
      this.height = height;
    }

    /**
     * Returns the page width.
     *
     * @return width in draw.io units
     */
    public int getWidth() {
      return width;
    }

    /**
     * Returns the page height.
     *
     * @return height in draw.io units
     */
    public int getHeight() {
      return height;
    }
  }

  /** Phase bands, top to bottom. */
  private enum Band {
    /** Gas and vapour. */
    GAS,
    /** Oil, condensate and mixed fluids (main band). */
    OIL,
    /** Water. */
    WATER
  }

  /** Phase of a stream. */
  private enum Phase {
    /** Vapour only. */
    GAS,
    /** Hydrocarbon or mixed liquid. */
    LIQUID,
    /** Aqueous liquid. */
    WATER,
    /** Vapour and liquid. */
    MIXED,
    /** Not calculated. */
    UNKNOWN
  }

  /** Kind of drawn node. */
  private enum Kind {
    /** Equipment symbol. */
    EQUIPMENT,
    /** Battery-limit feed. */
    FEED,
    /** Battery-limit product. */
    PRODUCT,
    /** Off-page connector where a line arrives from another sheet or area. */
    OFFPAGE_IN,
    /** Off-page connector where a line continues on another sheet or area. */
    OFFPAGE_OUT
  }

  /** Symbol outline width (ISO 10628-1: symbols thinner than main process lines). */
  private static final double SYMBOL_LINE = 1.2;

  /** Main process line width. */
  private static final double PROCESS_LINE = 2.0;

  /** Energy / utility line width. */
  private static final double UTILITY_LINE = 1.0;

  /** Frame margin. */
  private static final double MARGIN = 20;

  /** Height of the bottom strip with legend, notes and title block. */
  private static final double BOTTOM_STRIP = 200;

  /** Horizontal gap between columns. */
  private static final double GAP_X = 90;

  /** Vertical gap between stacked symbols, including the label below the symbol. */
  private static final double GAP_Y = 70;

  /** Width of terminal and off-page connector symbols. */
  private static final double TERMINAL_W = 150;

  /** Horizontal offset between symbols stacked in one column, so their vertical nozzle lines do not coincide. */
  private static final double STAGGER = 60;

  /** Height of terminal and off-page connector symbols. */
  private static final double TERMINAL_H = 30;

  /** Scale from the natural stencil size to the drawing (A3 sheet at 1:1 print). */
  private static final double SYMBOL_SCALE = 0.8;

  /** Gas, oil, water and mixed line colours in phase-colour mode. */
  private static final String[] PHASE_COLORS = {"#C0392B", "#1E8449", "#1F618D", "#7D3C98", "#000000"};

  /** Area input (one process system). */
  private static final class Area {
    /** Area name. */
    private final String name;

    /** Process system. */
    private final ProcessSystem system;

    /** Drawn nodes. */
    private final List<Node> nodes = new ArrayList<Node>();

    /** Lines between nodes. */
    private final List<Link> links = new ArrayList<Link>();

    /** Calculation blocks bridged by lines. */
    private final List<String> logic = new ArrayList<String>();

    /** Objects not drawn. */
    private final List<String> notDrawn = new ArrayList<String>();

    /** Sheets of this area. */
    private final List<Sheet> sheets = new ArrayList<Sheet>();

    /** Index of the area. */
    private final int index;

    /**
     * Creates an area.
     *
     * @param name area name
     * @param system process system
     * @param index area index
     */
    Area(String name, ProcessSystem system, int index) {
      this.name = name;
      this.system = system;
      this.index = index;
    }
  }

  /** A drawn node. */
  private static final class Node {
    /** Kind of node. */
    private Kind kind;

    /** Unit operation, or null for terminals. */
    private final ProcessEquipmentInterface unit;

    /** Stream of a terminal or connector. */
    private StreamInterface stream;

    /** Symbol key. */
    private String symbol;

    /** Equipment description. */
    private String description;

    /** Owning area. */
    private final Area area;

    /** Unique cell id. */
    private String id;

    /** Process rank (column). */
    private int rank;

    /** Phase band. */
    private Band band = Band.OIL;

    /** Sheet. */
    private Sheet sheet;

    /** Geometry. */
    private double x;

    /** Geometry. */
    private double y;

    /** Geometry. */
    private double w;

    /** Geometry. */
    private double h;

    /** Partner connector for off-page pairs. */
    private Node partner;

    /** Text for terminals. */
    private String text;

    /** Creation order. */
    private int order;

    /**
     * Creates a node.
     *
     * @param kind node kind
     * @param unit unit operation or null
     * @param area owning area
     */
    Node(Kind kind, ProcessEquipmentInterface unit, Area area) {
      this.kind = kind;
      this.unit = unit;
      this.area = area;
    }

    /**
     * Returns the display name.
     *
     * @return name
     */
    String name() {
      if (unit != null) {
        return unit.getName();
      }
      return stream == null ? "" : stream.getName();
    }

    /**
     * Returns whether the node is a terminal or connector.
     *
     * @return true for terminals and off-page connectors
     */
    boolean isTerminal() {
      return kind != Kind.EQUIPMENT;
    }
  }

  /** A line between two nodes. */
  private static final class Link {
    /** Source node. */
    private Node from;

    /** Target node. */
    private Node to;

    /** Stream shown on the line. */
    private final StreamInterface stream;

    /** Stream object leaving the source (for port selection). */
    private final StreamInterface sourceStream;

    /** Stream object entering the target (for port selection). */
    private final StreamInterface targetStream;

    /** Physical recycle (drawn as a return line). */
    private boolean recycle;

    /** Energy or utility line. */
    private final boolean energy;

    /** Source port name. */
    private String fromPort = "E";

    /** Target port name. */
    private String toPort = "W";

    /** Logical stream id shared by split off-page pairs. */
    private int logical;

    /** Stream number. */
    private int number;

    /**
     * Creates a link.
     *
     * @param from source node
     * @param to target node
     * @param stream stream on the line
     * @param sourceStream stream object leaving the source
     * @param targetStream stream object entering the target
     * @param recycle physical recycle
     * @param energy energy line
     */
    Link(Node from, Node to, StreamInterface stream, StreamInterface sourceStream, StreamInterface targetStream,
        boolean recycle, boolean energy) {
      this.from = from;
      this.to = to;
      this.stream = stream;
      this.sourceStream = sourceStream;
      this.targetStream = targetStream;
      this.recycle = recycle;
      this.energy = energy;
    }
  }

  /** One drawing sheet of an area. */
  private static final class Sheet {
    /** Owning area. */
    private final Area area;

    /** First rank. */
    private final int firstRank;

    /** Last rank. */
    private final int lastRank;

    /** Index within the area. */
    private final int indexInArea;

    /** Page number in the document. */
    private int page;

    /** Page format. */
    private PageFormat format = PageFormat.A3;

    /** Nodes on the sheet. */
    private final List<Node> nodes = new ArrayList<Node>();

    /** Links on the sheet. */
    private final List<Link> links = new ArrayList<Link>();

    /** Lowest y used by the process drawing. */
    private double contentBottom;

    /** Highest y used by the process drawing. */
    private double contentTop;

    /**
     * Creates a sheet.
     *
     * @param area owning area
     * @param firstRank first rank
     * @param lastRank last rank
     * @param indexInArea index within the area
     */
    Sheet(Area area, int firstRank, int lastRank, int indexInArea) {
      this.area = area;
      this.firstRank = firstRank;
      this.lastRank = lastRank;
      this.indexInArea = indexInArea;
    }
  }

  /** Resolved target of a line through bridged blocks. */
  private static final class Target {
    /** Graph node of the target (null for a dangling end). */
    private final ProcessNode node;

    /** Stream shown on the line. */
    private final StreamInterface stream;

    /** Stream object entering the target. */
    private final StreamInterface lastStream;

    /** Passed through a Recycle block. */
    private final boolean recycle;

    /**
     * Creates a target.
     *
     * @param node graph node or null
     * @param stream stream on the line
     * @param lastStream stream entering the target
     * @param recycle passed a recycle block
     */
    Target(ProcessNode node, StreamInterface stream, StreamInterface lastStream, boolean recycle) {
      this.node = node;
      this.stream = stream;
      this.lastStream = lastStream;
      this.recycle = recycle;
    }
  }

  /** Candidate end of a line at the area boundary. */
  private static final class Loose {
    /** Area. */
    private final Area area;

    /** Equipment or feed node inside the area. */
    private final Node node;

    /** Stream object. */
    private final StreamInterface stream;

    /** Line passed a recycle block. */
    private final boolean recycle;

    /** Matched with another area. */
    private boolean matched;

    /**
     * Creates a loose end.
     *
     * @param area area
     * @param node node
     * @param stream stream
     * @param recycle recycle flag
     */
    Loose(Area area, Node node, StreamInterface stream, boolean recycle) {
      this.area = area;
      this.node = node;
      this.stream = stream;
      this.recycle = recycle;
    }
  }

  /** Process areas to draw. */
  private final List<Area> areas = new ArrayList<Area>();
  /** True when exporting a ProcessModel. */
  private final boolean multiArea;
  /** Drawing title. */
  private String title;
  /** Owner / project name. */
  private String plantName = "NeqSim process model";
  /** Drawing number prefix. */
  private String drawingNumber = "PFD";
  /** Revision code. */
  private String revision = "A";
  /** Status text. */
  private String status = "DRAFT - for information, not for construction";
  /** Date in the title block. */
  private String date = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
  /** Operating case name. */
  private String caseName = "";
  /** Colour mode. */
  private ColorMode colorMode = ColorMode.BLACK_AND_WHITE;
  /** Preferred sheet size. */
  private PageFormat pageFormat = PageFormat.A3;
  /** Maximum equipment symbols per sheet. */
  private int maxEquipmentPerSheet = 14;
  /** Write stream-data sheets. */
  private boolean includeStreamTables = true;
  /** Include compositions in the stream tables. */
  private boolean includeComposition = true;
  /** Write the overview sheet of a process model. */
  private boolean includeOverview = true;
  /** Symbol overrides by unit name. */
  private final Map<String, String> symbolOverrides = new HashMap<String, String>();
  /** Equipment tags by unit name. */
  private final Map<String, String> tags = new HashMap<String, String>();
  /** Warnings of the last export. */
  private final List<String> warnings = new ArrayList<String>();
  /** Symbol library. */
  private final DrawioSymbolLibrary library = DrawioSymbolLibrary.getInstance();
  /** Equipment-level DEXPI connections (source id, target id) when the drawing comes from a DEXPI P&amp;ID. */
  private List<String[]> dexpiConnections;

  /** Counter for unique cell ids. */
  private int nextId;

  /**
   * Creates an exporter for one process system.
   *
   * @param processSystem process system to draw
   */
  public DrawioPfdExporter(ProcessSystem processSystem) {
    if (processSystem == null) {
      throw new IllegalArgumentException("processSystem must not be null");
    }
    String name = processSystem.getName() == null || processSystem.getName().trim().isEmpty() ? "Process"
        : processSystem.getName();
    areas.add(new Area(name, processSystem, 0));
    multiArea = false;
    title = name;
  }

  /**
   * Creates an exporter for a multi-area process model. Each process system becomes one or more sheets; lines between
   * areas end in reciprocal off-page connectors, and an overview block flow sheet is added.
   *
   * @param processModel process model to draw
   */
  public DrawioPfdExporter(ProcessModel processModel) {
    if (processModel == null) {
      throw new IllegalArgumentException("processModel must not be null");
    }
    int i = 0;
    for (String name : processModel.getProcessSystemNames()) {
      ProcessSystem system = processModel.get(name);
      if (system != null) {
        areas.add(new Area(name, system, i++));
      }
    }
    multiArea = true;
    title = "Process model";
  }

  /**
   * Creates an exporter for a DEXPI P&amp;ID: the equipment is read with {@link DexpiXmlReader} and the connections
   * with {@link DexpiTopologyResolver}. The PFD shows the main equipment and its connections; inline piping
   * components (manual valves, reducers, flanges) belong on the P&amp;ID and are counted in the notes. Stream tables
   * are off because the P&amp;ID has no process conditions; for a PFD with stream data, build and run the process
   * with {@code DexpiSimulationBuilder} and use {@link #DrawioPfdExporter(ProcessSystem)}.
   *
   * @param dexpiFile DEXPI XML file
   * @return exporter
   * @throws IOException if the file cannot be read
   */
  public static DrawioPfdExporter fromDexpi(java.io.File dexpiFile) throws IOException {
    ProcessSystem process;
    try {
      process = DexpiXmlReader.read(dexpiFile);
    } catch (DexpiXmlReaderException ex) {
      throw new IOException("Cannot read DEXPI file " + dexpiFile, ex);
    }
    if (process.getName() == null || process.getName().trim().isEmpty()) {
      process.setName(dexpiFile.getName().replaceAll("\\.xml$", ""));
    }
    DrawioPfdExporter exporter = new DrawioPfdExporter(process);
    exporter.dexpiConnections = new ArrayList<String[]>();
    try {
      javax.xml.parsers.DocumentBuilderFactory factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
      factory.setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setExpandEntityReferences(false);
      org.w3c.dom.Document document = factory.newDocumentBuilder().parse(dexpiFile);
      DexpiTopologyResolver.ResolvedTopology topology = DexpiTopologyResolver.resolve(document);
      for (DexpiTopologyResolver.TopologyEdge edge : topology.getEdges()) {
        exporter.dexpiConnections.add(new String[] {edge.getSourceEquipmentId(), edge.getTargetEquipmentId()});
      }
    } catch (Exception ex) {
      throw new IOException("Cannot resolve DEXPI topology of " + dexpiFile, ex);
    }
    exporter.setStatus("DRAFT - derived from DEXPI P&ID, not for construction");
    exporter.setIncludeStreamTables(false);
    return exporter;
  }

  /**
   * Sets the drawing title (default: process name).
   *
   * @param title title
   * @return this exporter
   */
  public DrawioPfdExporter setTitle(String title) {
    this.title = title;
    return this;
  }

  /**
   * Sets the plant or project name shown in the title block.
   *
   * @param plantName plant or project name
   * @return this exporter
   */
  public DrawioPfdExporter setPlantName(String plantName) {
    this.plantName = plantName;
    return this;
  }

  /**
   * Sets the drawing number prefix; sheets are numbered {@code <prefix>-001}, {@code -002}, ...
   *
   * @param drawingNumber drawing number prefix
   * @return this exporter
   */
  public DrawioPfdExporter setDrawingNumber(String drawingNumber) {
    this.drawingNumber = drawingNumber;
    return this;
  }

  /**
   * Sets the revision.
   *
   * @param revision revision code
   * @return this exporter
   */
  public DrawioPfdExporter setRevision(String revision) {
    this.revision = revision;
    return this;
  }

  /**
   * Sets the status text of the title block.
   *
   * @param status status text
   * @return this exporter
   */
  public DrawioPfdExporter setStatus(String status) {
    this.status = status;
    return this;
  }

  /**
   * Sets the date shown in the title block (default today, ISO 8601).
   *
   * @param date date text
   * @return this exporter
   */
  public DrawioPfdExporter setDate(String date) {
    this.date = date;
    return this;
  }

  /**
   * Sets the operating case name shown in the notes and stream tables.
   *
   * @param caseName case name
   * @return this exporter
   */
  public DrawioPfdExporter setCaseName(String caseName) {
    this.caseName = caseName == null ? "" : caseName;
    return this;
  }

  /**
   * Sets the colour mode (default black and white).
   *
   * @param colorMode colour mode
   * @return this exporter
   */
  public DrawioPfdExporter setColorMode(ColorMode colorMode) {
    this.colorMode = colorMode;
    return this;
  }

  /**
   * Sets the preferred sheet size (default A3). A larger size is chosen automatically for a sheet whose content does
   * not fit.
   *
   * @param pageFormat page format
   * @return this exporter
   */
  public DrawioPfdExporter setPageFormat(PageFormat pageFormat) {
    this.pageFormat = pageFormat;
    return this;
  }

  /**
   * Sets the maximum number of equipment symbols on one sheet before the area is split (default 14).
   *
   * @param maxEquipmentPerSheet maximum equipment count
   * @return this exporter
   */
  public DrawioPfdExporter setMaxEquipmentPerSheet(int maxEquipmentPerSheet) {
    this.maxEquipmentPerSheet = Math.max(1, maxEquipmentPerSheet);
    return this;
  }

  /**
   * Includes or omits the stream-data sheets (default included).
   *
   * @param include true to include stream tables
   * @return this exporter
   */
  public DrawioPfdExporter setIncludeStreamTables(boolean include) {
    this.includeStreamTables = include;
    return this;
  }

  /**
   * Includes or omits overall compositions in the stream tables (default included).
   *
   * @param include true to include compositions
   * @return this exporter
   */
  public DrawioPfdExporter setIncludeComposition(boolean include) {
    this.includeComposition = include;
    return this;
  }

  /**
   * Includes or omits the block-flow overview sheet of a process model (default included).
   *
   * @param include true to include the overview sheet
   * @return this exporter
   */
  public DrawioPfdExporter setIncludeOverview(boolean include) {
    this.includeOverview = include;
    return this;
  }

  /**
   * Overrides the symbol of one unit, for example to draw a separator as a slug catcher or a valve as a choke.
   *
   * @param unitName unit operation name
   * @param symbolKey symbol key from {@link DrawioSymbolLibrary}
   * @return this exporter
   */
  public DrawioPfdExporter setSymbol(String unitName, String symbolKey) {
    if (!library.contains(symbolKey)) {
      throw new IllegalArgumentException("Unknown symbol " + symbolKey);
    }
    symbolOverrides.put(unitName, symbolKey);
    return this;
  }

  /**
   * Sets the equipment tag shown for a unit (default: the unit name).
   *
   * @param unitName unit operation name
   * @param tag equipment tag, for example {@code 20-VA-001}
   * @return this exporter
   */
  public DrawioPfdExporter setTag(String unitName, String tag) {
    tags.put(unitName, tag);
    return this;
  }

  /**
   * Returns warnings collected during the last export (unmapped equipment, missing stream data).
   *
   * @return warnings
   */
  public List<String> getWarnings() {
    return Collections.unmodifiableList(warnings);
  }

  /**
   * Writes the draw.io file.
   *
   * @param path destination {@code .drawio} file
   * @throws IOException if writing fails
   */
  public void export(Path path) throws IOException {
    byte[] bytes = toXml().getBytes(StandardCharsets.UTF_8);
    Path parent = path.toAbsolutePath().getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    try (OutputStream out = Files.newOutputStream(path)) {
      out.write(bytes);
    }
  }

  /**
   * Builds the draw.io XML document.
   *
   * @return draw.io file content
   */
  public String toXml() {
    warnings.clear();
    nextId = 0;
    for (Area area : areas) {
      area.nodes.clear();
      area.links.clear();
      area.logic.clear();
      area.notDrawn.clear();
      area.sheets.clear();
    }
    List<Loose> outs = new ArrayList<Loose>();
    List<Loose> ins = new ArrayList<Loose>();
    for (Area area : areas) {
      buildArea(area, outs, ins);
    }
    connectBoundaries(outs, ins);
    int logical = 0;
    for (Area area : areas) {
      for (Link link : area.links) {
        link.logical = ++logical;
      }
      rankArea(area);
      assignBands(area);
      splitSheets(area);
      assignPorts(area);
    }
    List<String[]> pages = new ArrayList<String[]>();
    int page = multiArea && includeOverview ? 1 : 0;
    for (Area area : areas) {
      for (Sheet sheet : area.sheets) {
        sheet.page = ++page;
      }
    }
    numberStreams();
    int dataPages = 0;
    Map<Area, List<List<Link>>> tables = new LinkedHashMap<Area, List<List<Link>>>();
    if (includeStreamTables) {
      for (Area area : areas) {
        List<List<Link>> chunks = streamTableChunks(area);
        tables.put(area, chunks);
        dataPages += chunks.size();
      }
    }
    int totalPages = page + dataPages;
    if (multiArea && includeOverview) {
      pages.add(new String[] {"Overview", overviewPage(totalPages)});
    }
    for (Area area : areas) {
      for (Sheet sheet : area.sheets) {
        String name = area.sheets.size() > 1 ? area.name + " (" + (sheet.indexInArea + 1) + ")" : area.name;
        pages.add(new String[] {name, sheetPage(sheet, totalPages)});
      }
    }
    int dataPage = page;
    for (Map.Entry<Area, List<List<Link>>> entry : tables.entrySet()) {
      int part = 0;
      for (List<Link> chunk : entry.getValue()) {
        dataPage++;
        part++;
        String name = entry.getKey().name + " - stream data" + (entry.getValue().size() > 1 ? " (" + part + ")" : "");
        pages.add(new String[] {name, streamDataPage(entry.getKey(), chunk, dataPage, totalPages, name)});
      }
    }
    StringBuilder sb = new StringBuilder();
    sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
    sb.append("<mxfile host=\"neqsim\" agent=\"NeqSim DrawioPfdExporter\" type=\"device\">\n");
    int i = 0;
    for (String[] p : pages) {
      sb.append("  <diagram id=\"page-").append(++i).append("\" name=\"").append(xml(p[0])).append("\">\n");
      sb.append(p[1]);
      sb.append("  </diagram>\n");
    }
    sb.append("</mxfile>\n");
    return sb.toString();
  }

  // ------------------------------------------------------------------------------------------ topology

  /**
   * Builds nodes and lines of one area from the process graph.
   *
   * @param area area
   * @param outs collects loose outlet ends
   * @param ins collects loose inlet ends
   */
  private void buildArea(Area area, List<Loose> outs, List<Loose> ins) {
    ProcessGraph graph = ProcessGraphBuilder.buildGraph(area.system);
    Map<ProcessNode, Node> drawn = new IdentityHashMap<ProcessNode, Node>();
    Map<ProcessNode, DrawioSymbolClassifier.Classification> classes =
        new IdentityHashMap<ProcessNode, DrawioSymbolClassifier.Classification>();
    for (ProcessNode pn : graph.getNodes()) {
      ProcessEquipmentInterface unit = pn.getEquipment();
      DrawioSymbolClassifier.Classification c = DrawioSymbolClassifier.classify(unit);
      classes.put(pn, c);
      if (c.getRole() == DrawioSymbolClassifier.Role.EQUIPMENT) {
        Node node = new Node(Kind.EQUIPMENT, unit, area);
        node.symbol = symbolOverrides.containsKey(unit.getName()) ? symbolOverrides.get(unit.getName()) : c.getSymbol();
        node.description = c.getDescription();
        if ("fallback".equals(c.getRule())) {
          warnings.add("No drawing rule for " + unit.getClass().getName() + " ('" + unit.getName()
              + "'); drawn as a generic process block");
        }
        addNode(area, node);
        drawn.put(pn, node);
      } else if (dexpiConnections != null && c.getRole() == DrawioSymbolClassifier.Role.STREAM) {
        // DEXPI piping segments: the equipment-level DEXPI topology carries the connections.
        continue;
      } else if (c.getRole() == DrawioSymbolClassifier.Role.STREAM && materialIn(pn).isEmpty()
          && unit instanceof StreamInterface) {
        Node node = new Node(Kind.FEED, unit, area);
        node.stream = (StreamInterface) unit;
        node.symbol = "terminal";
        addNode(area, node);
        drawn.put(pn, node);
      } else if (c.getRole() == DrawioSymbolClassifier.Role.LOGIC) {
        area.logic.add(unit.getName() + " (" + unit.getClass().getSimpleName() + ")");
      } else if (c.getRole() == DrawioSymbolClassifier.Role.NOT_DRAWN) {
        String what = c.getRule().startsWith("DexpiProcessUnit") ? c.getDescription() + ", piping component on the P&ID"
            : unit.getClass().getSimpleName();
        area.notDrawn.add(unit.getName() + " (" + what + ")");
      }
    }
    Map<Node, List<StreamInterface>> consumed = new IdentityHashMap<Node, List<StreamInterface>>();
    Map<Node, List<StreamInterface>> received = new IdentityHashMap<Node, List<StreamInterface>>();
    for (ProcessNode pn : graph.getNodes()) {
      Node from = drawn.get(pn);
      if (from == null) {
        continue;
      }
      for (ProcessEdge edge : materialOut(pn)) {
        StreamInterface stream = edgeStream(edge);
        remember(consumed, from, stream);
        List<Target> targets = new ArrayList<Target>();
        resolve(edge.getTarget(), stream, stream, false, drawn, classes, Collections
            .newSetFromMap(new IdentityHashMap<ProcessNode, Boolean>()), targets);
        for (Target target : targets) {
          if (target.node == null) {
            outs.add(new Loose(area, from, target.stream, target.recycle));
            continue;
          }
          Node to = drawn.get(target.node);
          if (to == from && !target.recycle) {
            continue;
          }
          area.links.add(new Link(from, to, target.stream, stream, target.lastStream, target.recycle, false));
          remember(received, to, target.lastStream);
        }
      }
      for (ProcessEdge edge : pn.getOutgoingEdges()) {
        if (edge.getEdgeType() == ProcessEdge.EdgeType.ENERGY && drawn.containsKey(edge.getTarget())) {
          area.links.add(new Link(from, drawn.get(edge.getTarget()), null, null, null, false, true));
        }
      }
    }
    if (dexpiConnections != null) {
      addDexpiLinks(area);
    }
    for (Node node : new ArrayList<Node>(area.nodes)) {
      if (node.kind != Kind.EQUIPMENT) {
        continue;
      }
      for (StreamInterface out : safeStreams(node.unit, true)) {
        if (!containsStream(consumed.get(node), out)) {
          outs.add(new Loose(area, node, out, false));
        }
      }
      for (StreamInterface in : safeStreams(node.unit, false)) {
        if (!containsStream(received.get(node), in)) {
          ins.add(new Loose(area, node, in, false));
        }
      }
    }
    for (Node node : area.nodes) {
      if (node.kind == Kind.FEED) {
        ins.add(new Loose(area, node, node.stream, false));
      }
    }
  }

  /**
   * Adds the equipment-level DEXPI connections as process lines. DEXPI units that take part in no connection are
   * inline piping components of the P&amp;ID; they are removed from the PFD and listed in the notes.
   *
   * @param area area
   */
  private void addDexpiLinks(Area area) {
    Map<String, Node> byId = new HashMap<String, Node>();
    for (Node node : area.nodes) {
      String id = dexpiId(node.unit);
      if (id != null) {
        byId.put(id, node);
      }
    }
    Set<Node> connected = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
    Set<String> seen = new HashSet<String>();
    for (String[] edge : dexpiConnections) {
      Node from = byId.get(edge[0]);
      Node to = byId.get(edge[1]);
      if (from == null || to == null || from == to || !seen.add(edge[0] + "->" + edge[1])) {
        continue;
      }
      area.links.add(new Link(from, to, null, null, null, false, false));
      connected.add(from);
      connected.add(to);
    }
    for (Node node : new ArrayList<Node>(area.nodes)) {
      if (node.kind == Kind.EQUIPMENT && dexpiId(node.unit) != null && !connected.contains(node)) {
        area.nodes.remove(node);
        area.notDrawn.add(node.unit.getName() + " (" + node.description + ", piping component on the P&ID)");
      }
    }
  }

  /**
   * Returns the DEXPI id of a DEXPI placeholder unit.
   *
   * @param unit unit or null
   * @return DEXPI id or null
   */
  private static String dexpiId(ProcessEquipmentInterface unit) {
    if (unit == null || !"DexpiProcessUnit".equals(unit.getClass().getSimpleName())) {
      return null;
    }
    try {
      Object id = unit.getClass().getMethod("getDexpiId").invoke(unit);
      return id == null ? null : id.toString();
    } catch (ReflectiveOperationException ex) {
      return null;
    }
  }

  /**
   * Follows a line through bridged blocks (streams, recycles, calculators) to the next drawn node.
   *
   * @param pn current graph node
   * @param shown stream shown on the line so far
   * @param last stream object entering {@code pn}
   * @param recycle passed a recycle block
   * @param drawn drawn nodes
   * @param classes classifications
   * @param visited visited bridged nodes
   * @param out resolved targets
   */
  private void resolve(ProcessNode pn, StreamInterface shown, StreamInterface last, boolean recycle,
      Map<ProcessNode, Node> drawn, Map<ProcessNode, DrawioSymbolClassifier.Classification> classes,
      Set<ProcessNode> visited, List<Target> out) {
    if (drawn.containsKey(pn)) {
      out.add(new Target(pn, shown, last, recycle));
      return;
    }
    if (!visited.add(pn)) {
      return;
    }
    DrawioSymbolClassifier.Classification c = classes.get(pn);
    boolean isRecycle = recycle || (c != null && "Recycle".equals(c.getRule()));
    StreamInterface unitStream = pn.getEquipment() instanceof StreamInterface ? (StreamInterface) pn.getEquipment()
        : null;
    StreamInterface label = unitStream != null ? unitStream : shown;
    List<ProcessEdge> next = materialOut(pn);
    if (next.isEmpty()) {
      out.add(new Target(null, label, last, isRecycle));
      return;
    }
    for (ProcessEdge edge : next) {
      StreamInterface s = edgeStream(edge);
      resolve(edge.getTarget(), unitStream != null ? unitStream : (s != null ? s : shown), s != null ? s : last,
          isRecycle, drawn, classes, visited, out);
    }
  }

  /**
   * Matches loose ends between areas into off-page pairs; the rest become battery-limit feeds and products.
   *
   * @param outs loose outlet ends
   * @param ins loose inlet ends
   */
  private void connectBoundaries(List<Loose> outs, List<Loose> ins) {
    Map<StreamInterface, List<Loose>> inByStream = new IdentityHashMap<StreamInterface, List<Loose>>();
    for (Loose in : ins) {
      if (in.stream != null) {
        List<Loose> list = inByStream.get(in.stream);
        if (list == null) {
          list = new ArrayList<Loose>();
          inByStream.put(in.stream, list);
        }
        list.add(in);
      }
    }
    for (Loose out : outs) {
      List<Loose> consumers = out.stream == null ? null : inByStream.get(out.stream);
      if (consumers != null) {
        for (Loose in : consumers) {
          if (in.area == out.area && in.node == out.node) {
            continue;
          }
          out.matched = true;
          in.matched = true;
          if (in.area == out.area) {
            if (in.node.kind == Kind.FEED) {
              in.node.kind = Kind.OFFPAGE_IN;
              Link link = new Link(out.node, in.node, out.stream, out.stream, out.stream, out.recycle, false);
              out.area.links.add(link);
              redirectFeed(in.node, out.node);
            } else {
              out.area.links.add(new Link(out.node, in.node, out.stream, out.stream, out.stream, out.recycle, false));
            }
            continue;
          }
          Node connectorOut = new Node(Kind.OFFPAGE_OUT, null, out.area);
          connectorOut.stream = out.stream;
          connectorOut.symbol = "offpage_connector";
          addNode(out.area, connectorOut);
          out.area.links.add(new Link(out.node, connectorOut, out.stream, out.stream, out.stream, false, false));
          Node connectorIn;
          if (in.node.kind == Kind.FEED) {
            connectorIn = in.node;
            connectorIn.kind = Kind.OFFPAGE_IN;
            connectorIn.symbol = "offpage_connector";
          } else {
            connectorIn = new Node(Kind.OFFPAGE_IN, null, in.area);
            connectorIn.stream = out.stream;
            connectorIn.symbol = "offpage_connector";
            addNode(in.area, connectorIn);
            in.area.links.add(new Link(connectorIn, in.node, out.stream, out.stream, out.stream, false, false));
          }
          connectorOut.partner = connectorIn;
          connectorIn.partner = connectorOut;
        }
      }
    }
    for (Loose out : outs) {
      if (out.matched) {
        continue;
      }
      Node product = new Node(Kind.PRODUCT, null, out.area);
      product.stream = out.stream;
      product.symbol = "terminal";
      addNode(out.area, product);
      out.area.links.add(new Link(out.node, product, out.stream, out.stream, out.stream, false, false));
    }
    for (Loose in : ins) {
      if (in.matched || in.node.kind != Kind.EQUIPMENT || in.stream == null) {
        continue;
      }
      if (alreadyFed(in.area, in.node, in.stream)) {
        continue;
      }
      Node feed = new Node(Kind.FEED, null, in.area);
      feed.stream = in.stream;
      feed.symbol = "terminal";
      addNode(in.area, feed);
      in.area.links.add(new Link(feed, in.node, in.stream, in.stream, in.stream, false, false));
    }
  }

  /**
   * Removes duplicate lines when a feed stream unit of the same area turned out to be produced by equipment.
   *
   * @param feed former feed node
   * @param producer producing node
   */
  private void redirectFeed(Node feed, Node producer) {
    Area area = feed.area;
    List<Link> keep = new ArrayList<Link>();
    for (Link link : area.links) {
      if (link.from == feed) {
        link.from = producer;
      }
      if (link.to == feed && link.from == producer) {
        continue;
      }
      keep.add(link);
    }
    area.links.clear();
    area.links.addAll(keep);
    area.nodes.remove(feed);
  }

  /**
   * Returns whether a node already receives a line carrying a stream with the same name.
   *
   * @param area area
   * @param node target node
   * @param stream stream
   * @return true if a line with this stream already ends at the node
   */
  private boolean alreadyFed(Area area, Node node, StreamInterface stream) {
    for (Link link : area.links) {
      if (link.to == node && link.stream != null && (link.stream == stream || link.targetStream == stream
          || (link.stream.getName() != null && link.stream.getName().equals(stream.getName())))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Adds a node to an area and gives it an id.
   *
   * @param area area
   * @param node node
   */
  private void addNode(Area area, Node node) {
    node.order = area.nodes.size();
    node.id = "a" + area.index + "n" + (nextId++);
    area.nodes.add(node);
  }

  /**
   * Returns the material edges entering a graph node.
   *
   * @param pn graph node
   * @return material edges
   */
  private static List<ProcessEdge> materialIn(ProcessNode pn) {
    List<ProcessEdge> result = new ArrayList<ProcessEdge>();
    for (ProcessEdge edge : pn.getIncomingEdges()) {
      if (isMaterial(edge)) {
        result.add(edge);
      }
    }
    return result;
  }

  /**
   * Returns the material edges leaving a graph node.
   *
   * @param pn graph node
   * @return material edges
   */
  private static List<ProcessEdge> materialOut(ProcessNode pn) {
    List<ProcessEdge> result = new ArrayList<ProcessEdge>();
    for (ProcessEdge edge : pn.getOutgoingEdges()) {
      if (isMaterial(edge)) {
        result.add(edge);
      }
    }
    return result;
  }

  /**
   * Returns whether an edge carries material.
   *
   * @param edge graph edge
   * @return true for material and recycle edges
   */
  private static boolean isMaterial(ProcessEdge edge) {
    ProcessEdge.EdgeType type = edge.getEdgeType();
    return type != ProcessEdge.EdgeType.ENERGY && type != ProcessEdge.EdgeType.SIGNAL;
  }

  /**
   * Returns the stream of an edge, or the source unit when it is itself a stream.
   *
   * @param edge graph edge
   * @return stream or null
   */
  private static StreamInterface edgeStream(ProcessEdge edge) {
    if (edge.getStream() != null) {
      return edge.getStream();
    }
    ProcessEquipmentInterface source = edge.getSource().getEquipment();
    return source instanceof StreamInterface ? (StreamInterface) source : null;
  }

  /**
   * Adds a stream to a per-node identity list.
   *
   * @param map map to update
   * @param node node
   * @param stream stream
   */
  private static void remember(Map<Node, List<StreamInterface>> map, Node node, StreamInterface stream) {
    if (stream == null) {
      return;
    }
    List<StreamInterface> list = map.get(node);
    if (list == null) {
      list = new ArrayList<StreamInterface>();
      map.put(node, list);
    }
    list.add(stream);
  }

  /**
   * Returns whether a list holds the stream object or a stream with the same name.
   *
   * @param list stream list or null
   * @param stream stream
   * @return true if found
   */
  private static boolean containsStream(List<StreamInterface> list, StreamInterface stream) {
    if (list == null) {
      return false;
    }
    for (StreamInterface s : list) {
      if (s == stream || (s.getName() != null && s.getName().equals(stream.getName()))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Returns the inlet or outlet streams of a unit, ignoring units that are not configured.
   *
   * @param unit unit operation
   * @param outlets true for outlets, false for inlets
   * @return non-null streams
   */
  private static List<StreamInterface> safeStreams(ProcessEquipmentInterface unit, boolean outlets) {
    List<StreamInterface> result = new ArrayList<StreamInterface>();
    try {
      List<StreamInterface> streams = outlets ? unit.getOutletStreams() : unit.getInletStreams();
      if (streams != null) {
        for (StreamInterface s : streams) {
          if (s != null && !result.contains(s)) {
            result.add(s);
          }
        }
      }
    } catch (RuntimeException ex) {
      return result;
    }
    return result;
  }

  // ------------------------------------------------------------------------------------------ layout

  /**
   * Ranks nodes by longest path from the feeds; lines closing a cycle are marked as recycles.
   *
   * @param area area
   */
  private void rankArea(Area area) {
    Map<Node, List<Link>> outgoing = new IdentityHashMap<Node, List<Link>>();
    for (Node node : area.nodes) {
      outgoing.put(node, new ArrayList<Link>());
    }
    for (Link link : area.links) {
      if (!link.energy) {
        outgoing.get(link.from).add(link);
      }
    }
    // Mark back edges (depth-first search from sources, then from remaining nodes in model order).
    Map<Node, Integer> state = new IdentityHashMap<Node, Integer>();
    List<Node> starts = new ArrayList<Node>();
    for (Node node : area.nodes) {
      if (node.kind == Kind.FEED || node.kind == Kind.OFFPAGE_IN) {
        starts.add(node);
      }
    }
    starts.addAll(area.nodes);
    for (Node start : starts) {
      if (!state.containsKey(start)) {
        markBackEdges(start, outgoing, state);
      }
    }
    Map<Node, Integer> indegree = new IdentityHashMap<Node, Integer>();
    for (Node node : area.nodes) {
      indegree.put(node, 0);
      node.rank = 0;
    }
    for (Link link : area.links) {
      if (!link.energy && !link.recycle) {
        indegree.put(link.to, indegree.get(link.to) + 1);
      }
    }
    List<Node> queue = new ArrayList<Node>();
    for (Node node : area.nodes) {
      if (indegree.get(node) == 0) {
        queue.add(node);
      }
    }
    for (int q = 0; q < queue.size(); q++) {
      Node node = queue.get(q);
      for (Link link : outgoing.get(node)) {
        if (link.recycle) {
          continue;
        }
        link.to.rank = Math.max(link.to.rank, node.rank + 1);
        int left = indegree.get(link.to) - 1;
        indegree.put(link.to, left);
        if (left == 0) {
          queue.add(link.to);
        }
      }
    }
    // A two-stream heat exchanger passes each side through independently: the outlet of the second side is ranked
    // after the producer of the second-side inlet, so a gas/gas exchanger does not pull downstream equipment back.
    boolean changed = true;
    for (int pass = 0; pass < 2 * area.nodes.size() && changed; pass++) {
      changed = false;
      for (Link link : area.links) {
        if (link.energy || link.recycle || !(link.from.unit instanceof HeatExchanger)) {
          continue;
        }
        HeatExchanger hx = (HeatExchanger) link.from.unit;
        StreamInterface side2Out;
        StreamInterface side2In;
        try {
          side2Out = hx.getOutStream(1);
          side2In = hx.getInStream(1);
        } catch (RuntimeException ex) {
          continue;
        }
        if (link.sourceStream != side2Out) {
          continue;
        }
        for (Link in : area.links) {
          if (in.to == link.from && in.targetStream == side2In && in.from.rank + 1 > link.to.rank) {
            changed |= raise(link.to, in.from.rank + 1, outgoing);
          }
        }
      }
    }
    // Terminals sit next to the equipment they serve.
    for (Node node : area.nodes) {
      if (node.kind == Kind.FEED || node.kind == Kind.OFFPAGE_IN) {
        int min = Integer.MAX_VALUE;
        for (Link link : outgoing.get(node)) {
          min = Math.min(min, link.to.rank);
        }
        node.rank = min == Integer.MAX_VALUE ? 0 : Math.max(0, min - 1);
      }
    }
    for (Link link : area.links) {
      if (link.to.kind == Kind.PRODUCT || link.to.kind == Kind.OFFPAGE_OUT) {
        link.to.rank = link.from.rank + 1;
      }
    }
    // Compact: remove empty rank columns.
    Set<Integer> used = new TreeSet<Integer>();
    for (Node node : area.nodes) {
      used.add(node.rank);
    }
    Map<Integer, Integer> compact = new HashMap<Integer, Integer>();
    int r = 0;
    for (Integer rank : used) {
      compact.put(rank, r++);
    }
    for (Node node : area.nodes) {
      node.rank = compact.get(node.rank);
    }
  }

  /**
   * Raises the rank of a node and propagates the change downstream along forward lines.
   *
   * @param node node
   * @param rank new minimum rank
   * @param outgoing outgoing lines per node
   * @return true if any rank changed
   */
  private static boolean raise(Node node, int rank, Map<Node, List<Link>> outgoing) {
    if (node.rank >= rank) {
      return false;
    }
    node.rank = rank;
    for (Link link : outgoing.get(node)) {
      if (!link.recycle && !link.energy) {
        raise(link.to, rank + 1, outgoing);
      }
    }
    return true;
  }

  /**
   * Depth-first search that marks lines closing a cycle as recycles.
   *
   * @param node current node
   * @param outgoing outgoing lines per node
   * @param state 1 = on stack, 2 = done
   */
  private static void markBackEdges(Node node, Map<Node, List<Link>> outgoing, Map<Node, Integer> state) {
    state.put(node, 1);
    for (Link link : outgoing.get(node)) {
      Integer s = state.get(link.to);
      if (s == null) {
        markBackEdges(link.to, outgoing, state);
      } else if (s == 1) {
        link.recycle = true;
      }
    }
    state.put(node, 2);
  }

  /**
   * Places every node in the gas, oil or water band.
   *
   * @param area area
   */
  private void assignBands(Area area) {
    List<Node> byRank = new ArrayList<Node>(area.nodes);
    Collections.sort(byRank, new Comparator<Node>() {
      @Override
      public int compare(Node a, Node b) {
        return Integer.compare(a.rank, b.rank);
      }
    });
    for (Node node : byRank) {
      if (node.kind != Kind.EQUIPMENT) {
        continue;
      }
      Band band = equipmentBand(node);
      if (band == null) {
        // Junctions and units without calculated phases follow the equipment upstream.
        band = Band.OIL;
        for (Link link : area.links) {
          if (link.to == node && !link.recycle && !link.energy && !link.from.isTerminal()) {
            band = link.from.band;
            break;
          }
        }
      }
      node.band = band;
    }
    for (Link link : area.links) {
      if (link.energy) {
        continue;
      }
      if (link.from.kind == Kind.FEED || link.from.kind == Kind.OFFPAGE_IN) {
        link.from.band = link.to.kind == Kind.EQUIPMENT ? link.to.band : bandOf(phase(link.stream));
      }
      if (link.to.kind == Kind.PRODUCT || link.to.kind == Kind.OFFPAGE_OUT) {
        Phase p = phase(link.stream);
        link.to.band = p == Phase.UNKNOWN ? link.from.band : bandOf(p);
      }
    }
  }

  /**
   * Returns the band of a piece of equipment.
   *
   * @param node equipment node
   * @return band
   */
  private Band equipmentBand(Node node) {
    String s = node.symbol;
    if ("compressor".equals(s) || "expander".equals(s) || "turbo_expander_compressor".equals(s)
        || "scrubber".equals(s) || "gas_turbine".equals(s) || "flare".equals(s) || "air_cooler".equals(s)) {
      return Band.GAS;
    }
    if ("junction".equals(s)) {
      return null;
    }
    List<StreamInterface> inlets = safeStreams(node.unit, false);
    List<StreamInterface> outlets = safeStreams(node.unit, true);
    Phase in = inlets.isEmpty() ? Phase.UNKNOWN : phase(inlets.get(0));
    if (s.startsWith("pump")) {
      return in == Phase.WATER ? Band.WATER : Band.OIL;
    }
    if (s.startsWith("vessel") || s.startsWith("separator") || s.startsWith("column") || s.startsWith("reactor")
        || s.startsWith("tank") || "well".equals(s) || "reservoir".equals(s) || "furnace".equals(s)
        || "fired_heater".equals(s) || "multistream_hx".equals(s)) {
      return Band.OIL;
    }
    if ("hydrocyclone".equals(s) || "flotation_unit".equals(s)) {
      return Band.WATER;
    }
    Phase out = outlets.isEmpty() ? in : phase(outlets.get(0));
    if (in == Phase.GAS || out == Phase.GAS) {
      return Band.GAS;
    }
    if (in == Phase.UNKNOWN && out == Phase.UNKNOWN) {
      return null;
    }
    return bandOf(out);
  }

  /**
   * Returns the band for a stream phase.
   *
   * @param phase phase
   * @return band
   */
  private static Band bandOf(Phase phase) {
    if (phase == Phase.GAS) {
      return Band.GAS;
    }
    if (phase == Phase.WATER) {
      return Band.WATER;
    }
    return Band.OIL;
  }

  /**
   * Classifies the phase of a stream from its last calculated state.
   *
   * @param stream stream or null
   * @return phase
   */
  private static Phase phase(StreamInterface stream) {
    if (stream == null) {
      return Phase.UNKNOWN;
    }
    try {
      SystemInterface fluid = stream.getFluid();
      if (fluid == null) {
        return Phase.UNKNOWN;
      }
      boolean gas = fluid.hasPhaseType("gas");
      double vf = gas ? fluid.getPhaseFraction("gas", "mole") : 0.0;
      if (Double.isNaN(vf)) {
        return Phase.UNKNOWN;
      }
      if (gas && vf > 0.999) {
        return Phase.GAS;
      }
      if (!gas || vf < 1e-6) {
        boolean aqueous = fluid.hasPhaseType("aqueous");
        boolean oil = fluid.hasPhaseType("oil");
        if (aqueous && (!oil || fluid.getPhaseFraction("aqueous", "mole") > 0.9)) {
          return Phase.WATER;
        }
        return Phase.LIQUID;
      }
      return Phase.MIXED;
    } catch (RuntimeException ex) {
      return Phase.UNKNOWN;
    }
  }

  /**
   * Returns the natural size of a node symbol.
   *
   * @param node node
   * @return {width, height}
   */
  private double[] size(Node node) {
    if (node.isTerminal()) {
      return new double[] {TERMINAL_W, TERMINAL_H};
    }
    DrawioSymbolLibrary.Symbol symbol = library.get(node.symbol);
    return new double[] {symbol.getWidth() * SYMBOL_SCALE, symbol.getHeight() * SYMBOL_SCALE};
  }

  /**
   * Splits an area into sheets at the ranks with fewest crossing lines, then places the nodes of each sheet.
   *
   * @param area area
   */
  private void splitSheets(Area area) {
    int maxRank = 0;
    for (Node node : area.nodes) {
      node.w = size(node)[0];
      node.h = size(node)[1];
      maxRank = Math.max(maxRank, node.rank);
    }
    double[] colWidth = new double[maxRank + 1];
    int[] equipmentInRank = new int[maxRank + 1];
    for (Node node : area.nodes) {
      colWidth[node.rank] = Math.max(colWidth[node.rank], node.w + GAP_X);
      if (node.kind == Kind.EQUIPMENT) {
        equipmentInRank[node.rank]++;
      }
    }
    double available = pageFormat.getWidth() - 2 * MARGIN - 60;
    double availableHeight = pageFormat.getHeight() - 2 * MARGIN - BOTTOM_STRIP - 60;
    List<int[]> windows = new ArrayList<int[]>();
    int start = 0;
    while (start <= maxRank) {
      int end = start;
      double width = colWidth[start];
      int equipment = equipmentInRank[start];
      while (end + 1 <= maxRank && width + colWidth[end + 1] <= available
          && equipment + equipmentInRank[end + 1] <= maxEquipmentPerSheet
          && stackHeight(area, start, end + 1) <= availableHeight) {
        end++;
        width += colWidth[end];
        equipment += equipmentInRank[end];
      }
      if (end < maxRank && end > start) {
        // Prefer the split with the fewest crossing lines in the last third of the window.
        int best = end;
        int bestCrossings = crossings(area, end);
        for (int candidate = end - 1; candidate >= start + Math.max(1, (end - start) * 2 / 3); candidate--) {
          int c = crossings(area, candidate);
          if (c < bestCrossings) {
            best = candidate;
            bestCrossings = c;
          }
        }
        end = best;
      }
      windows.add(new int[] {start, end});
      start = end + 1;
    }
    if (windows.size() > 1) {
      int[] last = windows.get(windows.size() - 1);
      int equipment = 0;
      double width = 0;
      for (int r = last[0]; r <= last[1]; r++) {
        equipment += equipmentInRank[r];
      }
      int[] previous = windows.get(windows.size() - 2);
      int combined = 0;
      for (int r = previous[0]; r <= last[1]; r++) {
        width += colWidth[r];
        combined += equipmentInRank[r];
      }
      if (equipment < 3 && width <= available * 1.3 && combined <= Math.ceil(maxEquipmentPerSheet * 1.2)) {
        previous[1] = last[1];
        windows.remove(windows.size() - 1);
      }
    }
    for (int i = 0; i < windows.size(); i++) {
      area.sheets.add(new Sheet(area, windows.get(i)[0], windows.get(i)[1], i));
    }
    for (Node node : area.nodes) {
      node.sheet = sheetOfRank(area, node.rank);
    }
    // Terminals stay on the sheet of the equipment they serve.
    for (Link link : area.links) {
      if (link.from.isTerminal() && link.from.kind != Kind.OFFPAGE_OUT && !link.to.isTerminal()) {
        link.from.sheet = link.to.sheet;
      }
      if (link.to.isTerminal() && link.to.kind != Kind.OFFPAGE_IN && !link.from.isTerminal()) {
        link.to.sheet = link.from.sheet;
      }
    }
    // Lines between sheets end in off-page connector pairs.
    for (Link link : new ArrayList<Link>(area.links)) {
      if (link.from.sheet == link.to.sheet) {
        continue;
      }
      if (link.energy) {
        area.links.remove(link);
        continue;
      }
      Node out = new Node(Kind.OFFPAGE_OUT, null, area);
      out.stream = link.stream;
      out.symbol = "offpage_connector";
      out.rank = link.from.rank + 1;
      out.band = link.from.band;
      out.sheet = link.from.sheet;
      out.w = TERMINAL_W;
      out.h = TERMINAL_H;
      addNode(area, out);
      Node in = new Node(Kind.OFFPAGE_IN, null, area);
      in.stream = link.stream;
      in.symbol = "offpage_connector";
      in.rank = link.to.rank - 1;
      in.band = link.to.band;
      in.sheet = link.to.sheet;
      in.w = TERMINAL_W;
      in.h = TERMINAL_H;
      addNode(area, in);
      out.partner = in;
      in.partner = out;
      Link second = new Link(in, link.to, link.stream, link.stream, link.targetStream, false, false);
      second.logical = link.logical;
      second.toPort = link.toPort;
      area.links.add(second);
      link.to = out;
      link.recycle = false;
    }
    for (Node node : area.nodes) {
      node.sheet.nodes.add(node);
    }
    for (Link link : area.links) {
      link.from.sheet.links.add(link);
    }
    for (Sheet sheet : area.sheets) {
      placeSheet(sheet);
    }
  }

  /**
   * Returns the sheet holding a rank.
   *
   * @param area area
   * @param rank rank
   * @return sheet
   */
  private static Sheet sheetOfRank(Area area, int rank) {
    for (Sheet sheet : area.sheets) {
      if (rank >= sheet.firstRank && rank <= sheet.lastRank) {
        return sheet;
      }
    }
    return area.sheets.get(area.sheets.size() - 1);
  }

  /**
   * Counts lines crossing a split after a rank.
   *
   * @param area area
   * @param rank last rank before the split
   * @return number of crossing lines
   */
  private static int crossings(Area area, int rank) {
    int count = 0;
    for (Link link : area.links) {
      int a = Math.min(link.from.rank, link.to.rank);
      int b = Math.max(link.from.rank, link.to.rank);
      if (link.from.isTerminal() || link.to.isTerminal()) {
        continue;
      }
      if (a <= rank && b > rank) {
        count++;
      }
    }
    return count;
  }

  /**
   * Estimates the drawing height needed by a range of ranks.
   *
   * @param area area
   * @param first first rank
   * @param last last rank
   * @return height in drawing units
   */
  private static double stackHeight(Area area, int first, int last) {
    double total = 0;
    for (Band band : Band.values()) {
      double max = 0;
      for (int r = first; r <= last; r++) {
        double sum = 0;
        for (Node node : area.nodes) {
          if (node.rank == r && node.band == band) {
            sum += node.h + gapY(node);
          }
        }
        max = Math.max(max, sum);
      }
      total += max;
    }
    return total;
  }

  /**
   * Places the nodes of one sheet in columns and phase bands.
   *
   * @param sheet sheet
   */
  private void placeSheet(Sheet sheet) {
    int minRank = Integer.MAX_VALUE;
    int maxRank = Integer.MIN_VALUE;
    for (Node node : sheet.nodes) {
      minRank = Math.min(minRank, node.rank);
      maxRank = Math.max(maxRank, node.rank);
    }
    if (sheet.nodes.isEmpty()) {
      return;
    }
    int cols = maxRank - minRank + 1;
    double[] colWidth = new double[cols];
    List<List<List<Node>>> stacks = new ArrayList<List<List<Node>>>();
    for (int b = 0; b < Band.values().length; b++) {
      List<List<Node>> perCol = new ArrayList<List<Node>>();
      for (int c = 0; c < cols; c++) {
        perCol.add(new ArrayList<Node>());
      }
      stacks.add(perCol);
    }
    int[] perColumn = new int[cols];
    for (Node node : sheet.nodes) {
      perColumn[node.rank - minRank] += node.isTerminal() ? 0 : 1;
    }
    double gapX = GAP_X;
    double availableWidth = pageFormat.getWidth() - 2 * MARGIN - 40;
    for (int attempt = 0; attempt < 6; attempt++) {
      double total = 0;
      for (int c = 0; c < cols; c++) {
        colWidth[c] = 0;
      }
      for (Node node : sheet.nodes) {
        int c = node.rank - minRank;
        double stagger = perColumn[c] > 1 && !node.isTerminal() ? STAGGER : 0;
        colWidth[c] = Math.max(colWidth[c], node.w + gapX + stagger);
      }
      for (double w : colWidth) {
        total += w;
      }
      if (total <= availableWidth && attempt == 0 && total < availableWidth * 0.75) {
        gapX = Math.min(GAP_X * 1.6, GAP_X + (availableWidth * 0.85 - total) / cols);
        continue;
      }
      if (total <= availableWidth || gapX <= GAP_X * 0.5) {
        break;
      }
      gapX = Math.min(gapX, GAP_X) * 0.85;
    }
    for (Node node : sheet.nodes) {
      stacks.get(node.band.ordinal()).get(node.rank - minRank).add(node);
    }
    double[] bandHeight = new double[Band.values().length];
    for (int b = 0; b < bandHeight.length; b++) {
      for (List<Node> stack : stacks.get(b)) {
        double sum = 0;
        for (Node node : stack) {
          sum += node.h + gapY(node);
        }
        bandHeight[b] = Math.max(bandHeight[b], sum);
      }
    }
    double contentWidth = 0;
    for (double w : colWidth) {
      contentWidth += w;
    }
    double contentHeight = 0;
    for (double h : bandHeight) {
      contentHeight += h;
    }
    double laneSpace = 50;
    PageFormat format = pageFormat;
    for (PageFormat candidate : PageFormat.values()) {
      if (candidate.ordinal() < pageFormat.ordinal()) {
        continue;
      }
      format = candidate;
      if (contentWidth + 2 * MARGIN + 40 <= candidate.getWidth()
          && contentHeight + 2 * laneSpace + BOTTOM_STRIP + 2 * MARGIN + 40 <= candidate.getHeight()) {
        break;
      }
    }
    sheet.format = format;
    double areaTop = MARGIN + 50;
    double areaBottom = format.getHeight() - MARGIN - BOTTOM_STRIP - 20;
    double free = Math.max(0, (areaBottom - areaTop) - contentHeight - 2 * laneSpace);
    int usedBands = 0;
    for (double h : bandHeight) {
      if (h > 0) {
        usedBands++;
      }
    }
    double bandGap = usedBands > 1 ? Math.min(free / (usedBands + 1), 90) : 0;
    double y = areaTop + laneSpace + (free - bandGap * Math.max(0, usedBands - 1)) / 2;
    double[] bandCenter = new double[bandHeight.length];
    for (int b = 0; b < bandHeight.length; b++) {
      bandCenter[b] = y + bandHeight[b] / 2;
      if (bandHeight[b] > 0) {
        y += bandHeight[b] + bandGap;
      }
    }
    double left = (format.getWidth() - contentWidth) / 2;
    double[] colCenter = new double[cols];
    double x = left;
    for (int c = 0; c < cols; c++) {
      colCenter[c] = x + colWidth[c] / 2;
      x += colWidth[c];
    }
    // Order each stack by the mean height of its upstream neighbours to reduce crossings.
    for (int pass = 0; pass < 2; pass++) {
      for (int b = 0; b < bandHeight.length; b++) {
        for (int c = 0; c < cols; c++) {
          List<Node> stack = stacks.get(b).get(c);
          if (pass > 0) {
            final Map<Node, Double> key = new IdentityHashMap<Node, Double>();
            for (Node node : stack) {
              key.put(node, upstreamY(sheet, node));
            }
            Collections.sort(stack, new Comparator<Node>() {
              @Override
              public int compare(Node a, Node bb) {
                return Double.compare(key.get(a), key.get(bb));
              }
            });
          }
          double total = 0;
          for (Node node : stack) {
            total += node.h + gapY(node);
          }
          double top = bandCenter[b] - total / 2;
          for (Node node : stack) {
            node.x = colCenter[c] - node.w / 2;
            node.y = top + gapY(node) / 2 - 10;
            if (stack.size() == 1) {
              node.y = bandCenter[b] - node.h / 2;
            }
            top += node.h + gapY(node);
          }
        }
      }
    }
    for (int c = 0; c < cols; c++) {
      if (perColumn[c] < 2) {
        continue;
      }
      List<Node> column = new ArrayList<Node>();
      for (Node node : sheet.nodes) {
        if (node.rank - minRank == c && !node.isTerminal()) {
          column.add(node);
        }
      }
      Collections.sort(column, new Comparator<Node>() {
        @Override
        public int compare(Node a, Node b) {
          return Double.compare(a.y, b.y);
        }
      });
      for (int i = 0; i < column.size(); i++) {
        column.get(i).x += (i % 2 == 0 ? -STAGGER / 2 : STAGGER / 2);
      }
    }
    sheet.contentTop = Double.MAX_VALUE;
    sheet.contentBottom = 0;
    for (Node node : sheet.nodes) {
      sheet.contentTop = Math.min(sheet.contentTop, node.y);
      sheet.contentBottom = Math.max(sheet.contentBottom, node.y + node.h + 40);
    }
  }

  /**
   * Returns the vertical space reserved around a node (symbol labels need more room than terminals).
   *
   * @param node node
   * @return gap in drawing units
   */
  private static double gapY(Node node) {
    return node.isTerminal() ? 30 : GAP_Y;
  }

  /**
   * Returns the mean y of the upstream neighbours of a node on the same sheet.
   *
   * @param sheet sheet
   * @param node node
   * @return mean y, or the node y when it has no upstream neighbours
   */
  private static double upstreamY(Sheet sheet, Node node) {
    double sum = 0;
    int n = 0;
    for (Link link : sheet.area.links) {
      if (link.to == node && !link.recycle && link.from.sheet == sheet) {
        sum += link.from.y + link.from.h / 2;
        n++;
      }
    }
    return n == 0 ? node.y : sum / n;
  }

  /**
   * Chooses the source and target ports of every line from the equipment type and the stream it carries.
   *
   * @param area area
   */
  private void assignPorts(Area area) {
    for (Link link : area.links) {
      link.fromPort = sourcePort(link);
    }
    for (Node node : area.nodes) {
      List<Link> incoming = new ArrayList<Link>();
      for (Link link : area.links) {
        if (link.to == node) {
          incoming.add(link);
        }
      }
      Collections.sort(incoming, new Comparator<Link>() {
        @Override
        public int compare(Link a, Link b) {
          if (a.recycle != b.recycle) {
            return a.recycle ? 1 : -1;
          }
          return Double.compare(a.from.y, b.from.y);
        }
      });
      for (int i = 0; i < incoming.size(); i++) {
        incoming.get(i).toPort = targetPort(incoming.get(i), i);
      }
    }
  }

  /**
   * Returns the source port of a line.
   *
   * @param link line
   * @return port name
   */
  private String sourcePort(Link link) {
    Node node = link.from;
    if (node.isTerminal()) {
      return "E";
    }
    StreamInterface s = link.sourceStream;
    ProcessEquipmentInterface unit = node.unit;
    String sym = node.symbol;
    if (link.energy) {
      return port(node, "S", "E");
    }
    try {
      if (unit instanceof ThreePhaseSeparator) {
        ThreePhaseSeparator sep = (ThreePhaseSeparator) unit;
        if (s == sep.getGasOutStream()) {
          return port(node, "N", "E");
        }
        if (s == sep.getWaterOutStream()) {
          return port(node, "S", "E");
        }
        return port(node, "E", "S");
      }
      if (unit instanceof Separator) {
        Separator sep = (Separator) unit;
        if (s == sep.getGasOutStream()) {
          return port(node, "N", "E");
        }
        return port(node, "S", "E");
      }
      if (unit instanceof DistillationColumn) {
        return s == ((DistillationColumn) unit).getGasOutStream() ? port(node, "N", "E") : port(node, "S", "E");
      }
      if (unit instanceof HeatExchanger) {
        return s == ((HeatExchanger) unit).getOutStream(1) ? port(node, "S", "E") : "E";
      }
      if (unit instanceof TurboExpanderCompressor) {
        return s == ((TurboExpanderCompressor) unit).getExpanderOutletStream() ? port(node, "SW", "E") : "E";
      }
    } catch (RuntimeException ex) {
      // Unconfigured equipment: fall through to the generic rule.
    }
    if ("junction".equals(sym)) {
      return "E";
    }
    List<StreamInterface> outlets = safeStreams(unit, true);
    int index = indexOf(outlets, s);
    if ("multistream_hx".equals(sym)) {
      return port(node, "E" + Math.min(4, Math.max(1, index + 1)), "E");
    }
    if (outlets.size() <= 1 || index <= 0) {
      return port(node, "E", "S");
    }
    Phase p = phase(s);
    return p == Phase.GAS ? port(node, "N", "E") : port(node, "S", "E");
  }

  /**
   * Returns the target port of the i-th line entering a node.
   *
   * @param link line
   * @param i index among the lines entering the node (main feed first, recycles last)
   * @return port name
   */
  private String targetPort(Link link, int i) {
    Node node = link.to;
    if (node.isTerminal()) {
      return "W";
    }
    String sym = node.symbol;
    ProcessEquipmentInterface unit = node.unit;
    if (link.energy) {
      return port(node, "N", "W");
    }
    if ("junction".equals(sym)) {
      if (i == 0) {
        return "W";
      }
      return link.from.y + link.from.h / 2 < node.y ? "N" : "S";
    }
    if ("safety_valve".equals(sym)) {
      return "S";
    }
    List<StreamInterface> inlets = safeStreams(unit, false);
    int index = indexOf(inlets, link.targetStream);
    if (unit instanceof HeatExchanger) {
      return index == 1 ? port(node, "N", "W") : "W";
    }
    if ("turbo_expander_compressor".equals(sym)) {
      return index == 1 ? port(node, "SE", "W") : "W";
    }
    if ("multistream_hx".equals(sym)) {
      return port(node, "W" + Math.min(4, Math.max(1, (index < 0 ? i : index) + 1)), "W");
    }
    boolean absorber = unit instanceof SimpleAbsorber
        || unit.getClass().getSimpleName().matches(".*(Absorb|Strip|Contactor).*");
    if (sym.startsWith("column")) {
      Phase p = phase(link.stream);
      if (absorber || i > 0) {
        return p == Phase.GAS || p == Phase.MIXED && absorber ? port(node, "WL", "W") : port(node, "WU", "W");
      }
      return "W";
    }
    if (i == 0) {
      return port(node, "W", "N");
    }
    if ("vessel_horizontal".equals(sym) || "separator_three_phase".equals(sym)) {
      return port(node, "NW", "W");
    }
    if ("vessel_vertical".equals(sym) || "scrubber".equals(sym)) {
      return port(node, "WL", "W");
    }
    return port(node, "N", "W");
  }

  /**
   * Returns a port if the symbol defines it, else the fallback.
   *
   * @param node node
   * @param wanted preferred port
   * @param fallback fallback port
   * @return port name
   */
  private String port(Node node, String wanted, String fallback) {
    if (node.isTerminal()) {
      return wanted;
    }
    DrawioSymbolLibrary.Symbol symbol = library.get(node.symbol);
    if (symbol.hasPort(wanted)) {
      return wanted;
    }
    return symbol.hasPort(fallback) ? fallback : "W";
  }

  /**
   * Returns the index of a stream object in a list.
   *
   * @param list streams
   * @param stream stream
   * @return index or -1
   */
  private static int indexOf(List<StreamInterface> list, StreamInterface stream) {
    for (int i = 0; i < list.size(); i++) {
      if (list.get(i) == stream) {
        return i;
      }
    }
    return -1;
  }

  /**
   * Numbers the streams sheet by sheet, left to right and top to bottom; off-page pairs share one number.
   */
  private void numberStreams() {
    int number = 0;
    Map<Integer, Integer> byLogical = new HashMap<Integer, Integer>();
    for (Area area : areas) {
      for (Sheet sheet : area.sheets) {
        List<Link> links = new ArrayList<Link>(sheet.links);
        Collections.sort(links, new Comparator<Link>() {
          @Override
          public int compare(Link a, Link b) {
            int c = Integer.compare(a.from.rank, b.from.rank);
            return c != 0 ? c : Double.compare(a.from.y, b.from.y);
          }
        });
        for (Link link : links) {
          if (link.energy) {
            continue;
          }
          Integer existing = byLogical.get(link.logical);
          Node partner = link.from.kind == Kind.OFFPAGE_IN ? link.from.partner : null;
          if (existing == null && partner != null) {
            for (Link other : partner.area.links) {
              if (other.to == partner && other.number > 0) {
                existing = other.number;
              }
            }
          }
          if (existing == null) {
            existing = ++number;
            byLogical.put(link.logical, existing);
          }
          link.number = existing;
        }
      }
    }
    // Inter-area pairs numbered before their source sheet was visited take the source number.
    for (Area area : areas) {
      for (Link link : area.links) {
        if (link.to.kind == Kind.OFFPAGE_OUT && link.to.partner != null) {
          for (Link other : link.to.partner.area.links) {
            if (other.from == link.to.partner) {
              other.number = link.number;
            }
          }
        }
      }
    }
  }

  // ------------------------------------------------------------------------------------------ writing

  /**
   * Writes one process sheet.
   *
   * @param sheet sheet
   * @param totalPages total pages in the document
   * @return mxGraphModel XML
   */
  private String sheetPage(Sheet sheet, int totalPages) {
    PageFormat f = sheet.format;
    StringBuilder sb = new StringBuilder();
    openModel(sb, f);
    String sheetTitle = sheet.area.sheets.size() > 1
        ? sheet.area.name + " - sheet " + (sheet.indexInArea + 1) + " of " + sheet.area.sheets.size()
        : sheet.area.name;
    frame(sb, f, "p" + sheet.page);
    Set<String> symbolsUsed = new LinkedHashSet<String>();
    boolean energyUsed = false;
    boolean offpageUsed = false;
    boolean recycleUsed = false;
    for (Node node : sheet.nodes) {
      writeNode(sb, node);
      if (node.kind == Kind.EQUIPMENT) {
        symbolsUsed.add(node.symbol);
      } else if (node.kind == Kind.OFFPAGE_IN || node.kind == Kind.OFFPAGE_OUT) {
        offpageUsed = true;
      }
    }
    double laneBottom = sheet.contentBottom + 30;
    double laneTop = sheet.contentTop - 40;
    int lane = 0;
    for (Link link : sheet.links) {
      if (link.recycle) {
        recycleUsed = true;
      }
      energyUsed |= link.energy;
      writeLink(sb, link, laneTop - 14 * lane, laneBottom + 14 * lane);
      if (link.recycle) {
        lane++;
      }
    }
    List<String> notes = new ArrayList<String>();
    notes.add("Pressures absolute (bara), temperatures in deg C, flows in kg/h. Stream numbers refer to the stream"
        + " data sheet.");
    notes.add("Symbols drawn close to ISO 10628-2; conformity is not certified. Lines: ISO 10628-1 conventions.");
    if (!caseName.isEmpty()) {
      notes.add("Operating case: " + caseName + ".");
    }
    if (!sheet.area.logic.isEmpty() && sheet.indexInArea == 0) {
      notes.add("Calculation blocks not drawn (line shown instead): " + joinLimited(sheet.area.logic, 6) + ".");
    }
    if (!sheet.area.notDrawn.isEmpty() && sheet.indexInArea == 0) {
      List<String> other = new ArrayList<String>();
      int piping = 0;
      for (String item : sheet.area.notDrawn) {
        if (item.endsWith("piping component on the P&ID)")) {
          piping++;
        } else {
          other.add(item);
        }
      }
      if (piping > 0) {
        notes.add(piping + " inline piping components (manual valves, reducers, flanges) are shown on the P&ID only.");
      }
      if (!other.isEmpty()) {
        notes.add("Not drawn on the PFD: " + joinLimited(other, 6) + ".");
      }
    }
    if (recycleUsed) {
      notes.add("Return lines (recycles) are routed outside the main flow.");
    }
    notes.add("Utilities, drivers, instruments and control not modelled are not shown.");
    bottomStrip(sb, f, "p" + sheet.page, sheetTitle, sheet.page, totalPages, symbolsUsed, energyUsed, offpageUsed,
        notes);
    closeModel(sb);
    return sb.toString();
  }

  /**
   * Writes one node cell.
   *
   * @param sb output
   * @param node node
   */
  private void writeNode(StringBuilder sb, Node node) {
    String stroke = "strokeColor=#000000;fillColor=#ffffff;fontColor=#000000;";
    if (node.isTerminal()) {
      String text = terminalText(node);
      if (node.kind == Kind.OFFPAGE_IN || node.kind == Kind.OFFPAGE_OUT) {
        String caption = (node.kind == Kind.OFFPAGE_OUT ? "To " : "From ") + destination(node) + ": "
            + streamName(node.stream, producerOf(node));
        vertex(sb, node.id + "-cap", html(caption), "text;html=1;whiteSpace=wrap;align=center;verticalAlign=bottom;"
            + "fontSize=8;fontColor=#000000;connectable=0;", node.x - 10, node.y - 28, node.w + 20, 26, "1");
      }
      String style = library.get(node.symbol).getStyle() + stroke + "strokeWidth=" + SYMBOL_LINE
          + ";html=1;whiteSpace=wrap;overflow=hidden;align=center;verticalAlign=middle;fontSize=9;spacingLeft="
          + (node.kind == Kind.OFFPAGE_IN || node.kind == Kind.OFFPAGE_OUT ? 10 : 2) + ";spacingRight=12;";
      vertex(sb, node.id, text, style, node.x, node.y, node.w, node.h, "1");
      return;
    }
    String tag = tags.containsKey(node.unit.getName()) ? tags.get(node.unit.getName()) : node.unit.getName();
    StringBuilder label = new StringBuilder();
    if (!"junction".equals(node.symbol)) {
      label.append("<b>").append(html(tag)).append("</b>");
      String lower = tag.toLowerCase(Locale.ROOT);
      String last = node.description.toLowerCase(Locale.ROOT);
      last = last.substring(last.lastIndexOf(' ') + 1);
      if (!lower.contains(last) || tags.containsKey(node.unit.getName())) {
        label.append("<br>").append(html(node.description));
      }
      String data = equipmentData(node.unit);
      if (!data.isEmpty()) {
        label.append("<br>").append(html(data));
      }
    }
    boolean bottomOutlet = false;
    for (Link link : node.area.links) {
      if (link.from == node && "S".equals(link.fromPort)) {
        bottomOutlet = true;
      }
    }
    String labelPos;
    if ("junction".equals(node.symbol)) {
      labelPos = "labelPosition=center;verticalLabelPosition=top;align=center;verticalAlign=bottom;fontSize=8;";
    } else if (bottomOutlet) {
      labelPos = "labelPosition=left;verticalLabelPosition=top;align=right;verticalAlign=bottom;spacingRight=-24;";
    } else {
      labelPos = "labelPosition=center;verticalLabelPosition=bottom;align=center;verticalAlign=top;";
    }
    String style = library.get(node.symbol).getStyle() + stroke + "strokeWidth=" + SYMBOL_LINE
        + ";html=1;fontSize=10;" + labelPos;
    vertex(sb, node.id, label.toString(), style + "tooltip=" + tooltip(tag, node.description) + ";", node.x,
        node.y, node.w, node.h, "1");
  }

  /**
   * Returns a draw.io tooltip value (no semicolons or equal signs).
   *
   * @param tag equipment tag
   * @param description description
   * @return tooltip text
   */
  private static String tooltip(String tag, String description) {
    return (tag + " - " + description).replace(";", ",").replace("=", "-");
  }

  /**
   * Returns a readable stream name; generic internal names such as {@code gasOutStream} are replaced by the name of
   * the producing equipment and the phase.
   *
   * @param stream stream
   * @param producer producing node or null
   * @return stream name
   */
  private String streamName(StreamInterface stream, Node producer) {
    if (stream == null) {
      return "";
    }
    String name = stream.getName() == null ? "" : stream.getName().trim();
    boolean generic = name.isEmpty()
        || name.matches("(?i)(gas|liquid|oil|water|aqueous|out|outlet|mixed|split|in|inlet)?(out|in)?stream\\d*");
    if (!generic || producer == null || producer.isTerminal()) {
      return name;
    }
    String phase = "outlet";
    try {
      if (producer.unit instanceof ThreePhaseSeparator
          && stream == ((ThreePhaseSeparator) producer.unit).getWaterOutStream()) {
        phase = "water";
      } else if (producer.unit instanceof ThreePhaseSeparator
          && stream == ((ThreePhaseSeparator) producer.unit).getOilOutStream()) {
        phase = "oil";
      } else if (producer.unit instanceof Separator && stream == ((Separator) producer.unit).getGasOutStream()) {
        phase = "gas";
      } else if (producer.unit instanceof Separator) {
        phase = "liquid";
      } else {
        Phase p = phase(stream);
        phase = p == Phase.GAS ? "gas" : p == Phase.WATER ? "water" : p == Phase.LIQUID ? "liquid" : "outlet";
      }
    } catch (RuntimeException ex) {
      phase = "outlet";
    }
    return producer.name() + " " + phase;
  }

  /**
   * Returns the producing node of the line ending at a terminal.
   *
   * @param node terminal node
   * @return producer or null
   */
  private static Node producerOf(Node node) {
    for (Link link : node.area.links) {
      if (link.to == node) {
        return link.from.isTerminal() ? null : link.from;
      }
    }
    if (node.partner != null) {
      for (Link link : node.partner.area.links) {
        if (link.to == node.partner) {
          return link.from.isTerminal() ? null : link.from;
        }
      }
    }
    return null;
  }

  /**
   * Returns the text inside a terminal or off-page connector.
   *
   * @param node terminal node
   * @return HTML label
   */
  private String terminalText(Node node) {
    String name = streamName(node.stream, producerOf(node));
    switch (node.kind) {
      case FEED:
        return html(name);
      case PRODUCT:
        return html(name);
      case OFFPAGE_OUT:
      case OFFPAGE_IN:
        return "<b>" + html(node.partner == null || node.partner.sheet == null ? "?"
            : drawingNumber(node.partner.sheet.page)) + "</b>";
      default:
        return html(name);
    }
  }

  /**
   * Returns the equipment (and area) at the other end of an off-page connector.
   *
   * @param node connector
   * @return destination text
   */
  private String destination(Node node) {
    Node partner = node.partner;
    if (partner == null) {
      return "other drawing";
    }
    String end = "";
    for (Link link : partner.area.links) {
      if (node.kind == Kind.OFFPAGE_OUT && link.from == partner) {
        end = link.to.name();
      }
      if (node.kind == Kind.OFFPAGE_IN && link.to == partner) {
        end = link.from.name();
      }
    }
    if (multiArea && partner.area != node.area) {
      return partner.area.name + (end.isEmpty() ? "" : " / " + end);
    }
    return end.isEmpty() ? "sheet " + partner.sheet.page : end;
  }

  /**
   * Returns the drawing reference of the sheet holding a connector.
   *
   * @param node connector
   * @return reference text
   */
  private String reference(Node node) {
    if (node == null || node.sheet == null) {
      return "other drawing";
    }
    String ref = drawingNumber(node.sheet.page);
    return node.area == null || !multiArea ? ref : node.area.name + " " + ref;
  }

  /**
   * Returns the drawing number of a page.
   *
   * @param page page number
   * @return drawing number
   */
  private String drawingNumber(int page) {
    return drawingNumber + "-" + String.format(Locale.ROOT, "%03d", page);
  }

  /**
   * Writes one line with its stream number.
   *
   * @param sb output
   * @param link line
   * @param laneTop y of the return lane above the drawing
   * @param laneBottom y of the return lane below the drawing
   */
  private void writeLink(StringBuilder sb, Link link, double laneTop, double laneBottom) {
    String id = link.from.id + "-" + link.to.id + "-" + link.number + "-" + (nextId++);
    double[] exit = portPoint(link.from, link.fromPort);
    double[] entry = portPoint(link.to, link.toPort);
    String color = "#000000";
    if (colorMode == ColorMode.PHASE_COLOR && !link.energy) {
      color = PHASE_COLORS[Math.min(phase(link.stream).ordinal(), PHASE_COLORS.length - 1)];
    }
    StringBuilder style = new StringBuilder();
    List<double[]> points = new ArrayList<double[]>();
    if (link.recycle) {
      boolean top = link.toPort.startsWith("N");
      double laneY = top ? laneTop : laneBottom;
      double outX = exit[0] + direction(link.fromPort)[0] * 25;
      double outY = exit[1] + direction(link.fromPort)[1] * 25;
      double inX = entry[0] + direction(link.toPort)[0] * 25;
      double inY = entry[1] + direction(link.toPort)[1] * 25;
      points.add(new double[] {outX, outY});
      points.add(new double[] {outX, laneY});
      points.add(new double[] {inX, laneY});
      points.add(new double[] {inX, inY});
      style.append("edgeStyle=orthogonalEdgeStyle;");
    } else {
      style.append("edgeStyle=orthogonalEdgeStyle;");
    }
    style.append("rounded=0;orthogonalLoop=1;jettySize=auto;html=1;endArrow=block;endFill=1;endSize=7;");
    style.append("strokeColor=").append(color).append(";");
    style.append("strokeWidth=").append(link.energy ? UTILITY_LINE : PROCESS_LINE).append(";");
    if (link.energy) {
      style.append("dashed=1;dashPattern=6 4;");
    }
    style.append(portStyle(link.from, link.fromPort, "exit"));
    style.append(portStyle(link.to, link.toPort, "entry"));
    sb.append("        <mxCell id=\"").append(xml(id)).append("\" style=\"").append(xml(style.toString()))
        .append("\" edge=\"1\" parent=\"1\" source=\"").append(link.from.id).append("\" target=\"")
        .append(link.to.id).append("\">\n");
    sb.append("          <mxGeometry relative=\"1\" as=\"geometry\">\n");
    if (!points.isEmpty()) {
      sb.append("            <Array as=\"points\">\n");
      for (double[] p : points) {
        sb.append("              <mxPoint x=\"").append(num(p[0])).append("\" y=\"").append(num(p[1]))
            .append("\" />\n");
      }
      sb.append("            </Array>\n");
    }
    sb.append("          </mxGeometry>\n        </mxCell>\n");
    if (!link.energy && link.number > 0) {
      String style2 = library.get("stream_number").getStyle()
          + "strokeColor=#000000;fillColor=#ffffff;fontColor=#000000;strokeWidth=1;html=1;fontSize=9;"
          + "align=center;verticalAlign=middle;connectable=0;";
      double pos = link.recycle ? 0 : (link.from.isTerminal() || link.to.isTerminal() ? 0 : -0.2);
      sb.append("        <mxCell id=\"").append(xml(id)).append("-no\" value=\"").append(link.number)
          .append("\" style=\"").append(xml(style2)).append("\" vertex=\"1\" connectable=\"0\" parent=\"")
          .append(xml(id)).append("\">\n");
      sb.append("          <mxGeometry x=\"").append(num(pos)).append("\" width=\"34\" height=\"18\" relative=\"1\""
          + " as=\"geometry\">\n            <mxPoint x=\"-17\" y=\"-9\" as=\"offset\" />\n          </mxGeometry>\n"
          + "        </mxCell>\n");
    }
  }

  /**
   * Returns the outward direction of a port.
   *
   * @param port port name
   * @return unit vector {dx, dy}
   */
  private static double[] direction(String port) {
    if (port.startsWith("N")) {
      return new double[] {0, -1};
    }
    if (port.startsWith("S")) {
      return new double[] {0, 1};
    }
    if (port.startsWith("W")) {
      return new double[] {-1, 0};
    }
    return new double[] {1, 0};
  }

  /**
   * Returns the absolute point of a port.
   *
   * @param node node
   * @param port port name
   * @return {x, y}
   */
  private double[] portPoint(Node node, String port) {
    double[] rel = relativePort(node, port);
    return new double[] {node.x + rel[0] * node.w, node.y + rel[1] * node.h};
  }

  /**
   * Returns the relative position of a port.
   *
   * @param node node
   * @param port port name
   * @return {x, y} relative to the node bounds
   */
  private double[] relativePort(Node node, String port) {
    DrawioSymbolLibrary.Symbol symbol = library.get(node.symbol);
    double[] rel = symbol.getPorts().get(port);
    if (rel == null) {
      rel = new double[] {port.startsWith("W") ? 0 : port.startsWith("E") ? 1 : 0.5,
          port.startsWith("N") ? 0 : port.startsWith("S") ? 1 : 0.5};
    }
    return rel;
  }

  /**
   * Returns the draw.io exit or entry style of a port.
   *
   * @param node node
   * @param port port name
   * @param prefix {@code exit} or {@code entry}
   * @return style fragment
   */
  private String portStyle(Node node, String port, String prefix) {
    double[] rel = relativePort(node, port);
    return prefix + "X=" + num(rel[0]) + ";" + prefix + "Y=" + num(rel[1]) + ";" + prefix + "Dx=0;" + prefix
        + "Dy=0;" + prefix + "Perimeter=0;";
  }

  /**
   * Returns the duty, power or similar key data shown under an equipment symbol.
   *
   * @param unit unit operation
   * @return data text or empty
   */
  private static String equipmentData(ProcessEquipmentInterface unit) {
    try {
      if (unit instanceof neqsim.process.equipment.compressor.Compressor) {
        double p = ((neqsim.process.equipment.compressor.Compressor) unit).getPower();
        return Double.isNaN(p) || p == 0.0 ? "" : formatPower(Math.abs(p));
      }
      if (unit instanceof neqsim.process.equipment.pump.Pump) {
        double p = ((neqsim.process.equipment.pump.Pump) unit).getPower();
        return Double.isNaN(p) || p == 0.0 ? "" : formatPower(Math.abs(p));
      }
      if (unit instanceof Heater) {
        double q = ((Heater) unit).getDuty();
        return Double.isNaN(q) || q == 0.0 ? "" : "Q = " + formatMega(q);
      }
    } catch (RuntimeException ex) {
      return "";
    }
    return "";
  }

  /**
   * Formats a shaft power.
   *
   * @param watts power in W
   * @return formatted power
   */
  private static String formatPower(double watts) {
    return "P = " + formatMega(watts);
  }

  /**
   * Formats a power or duty in kW or MW.
   *
   * @param watts value in W
   * @return formatted text
   */
  private static String formatMega(double watts) {
    if (Math.abs(watts) >= 1.0e6) {
      return String.format(Locale.ROOT, "%.2f MW", watts / 1.0e6);
    }
    return String.format(Locale.ROOT, "%.0f kW", watts / 1.0e3);
  }

  /**
   * Writes the block-flow overview sheet of a process model.
   *
   * @param totalPages total pages
   * @return mxGraphModel XML
   */
  private String overviewPage(int totalPages) {
    PageFormat f = pageFormat;
    StringBuilder sb = new StringBuilder();
    openModel(sb, f);
    frame(sb, f, "p0");
    Map<Area, String> ids = new LinkedHashMap<Area, String>();
    int n = areas.size();
    int perRow = Math.min(n, 5);
    double blockW = 200;
    double blockH = 90;
    double gapX = (f.getWidth() - 2 * MARGIN - perRow * blockW) / (perRow + 1);
    int rows = (n + perRow - 1) / perRow;
    double gapY = Math.min(160, (f.getHeight() - 2 * MARGIN - BOTTOM_STRIP - 60 - rows * blockH) / (rows + 1));
    double offsetY = (f.getHeight() - 2 * MARGIN - BOTTOM_STRIP - 60 - rows * blockH - (rows + 1) * gapY) / 2;
    for (int i = 0; i < n; i++) {
      Area area = areas.get(i);
      int row = i / perRow;
      int col = row % 2 == 0 ? i % perRow : perRow - 1 - i % perRow;
      double x = MARGIN + gapX + col * (blockW + gapX);
      double y = MARGIN + 60 + offsetY + gapY + row * (blockH + gapY);
      String id = "ov" + i;
      ids.put(area, id);
      StringBuilder label = new StringBuilder("<b>").append(html(area.name)).append("</b><br>");
      if (!area.sheets.isEmpty()) {
        label.append(html(drawingNumber(area.sheets.get(0).page)));
        if (area.sheets.size() > 1) {
          label.append(" to ").append(html(drawingNumber(area.sheets.get(area.sheets.size() - 1).page)));
        }
      }
      vertex(sb, id, label.toString(), library.get("process_block").getStyle()
          + "strokeColor=#000000;fillColor=#ffffff;fontColor=#000000;strokeWidth=1.5;html=1;whiteSpace=wrap;"
          + "fontSize=11;", x, y, blockW, blockH, "1");
    }
    Set<String> done = new LinkedHashSet<String>();
    for (Area area : areas) {
      for (Node node : area.nodes) {
        if (node.kind == Kind.OFFPAGE_OUT && node.partner != null && node.partner.area != area) {
          String key = ids.get(area) + "->" + ids.get(node.partner.area);
          if (!done.add(key)) {
            continue;
          }
          String style = "edgeStyle=orthogonalEdgeStyle;rounded=0;html=1;endArrow=block;endFill=1;strokeWidth="
              + PROCESS_LINE + ";strokeColor=#000000;fontSize=9;labelBackgroundColor=#ffffff;";
          sb.append("        <mxCell id=\"ove").append(done.size()).append("\" value=\"")
              .append(xml(html(streamName(node.stream, producerOf(node))))).append("\" style=\"")
              .append(xml(style)).append("\" edge=\"1\" parent=\"1\" source=\"").append(ids.get(area))
              .append("\" target=\"").append(ids.get(node.partner.area)).append("\">\n")
              .append("          <mxGeometry relative=\"1\" as=\"geometry\" />\n        </mxCell>\n");
        }
      }
    }
    List<String> notes = new ArrayList<String>();
    notes.add("Block flow overview of the process model; one block per process area.");
    notes.add("Each block refers to the process flow sheets of the area; lines are inter-area streams.");
    Set<String> blocks = new LinkedHashSet<String>();
    blocks.add("process_block");
    bottomStrip(sb, f, "p0", title + " - overview (block flow diagram)", 1, totalPages, blocks, false, false, notes);
    closeModel(sb);
    return sb.toString();
  }

  /**
   * Splits the streams of an area into stream-table pages.
   *
   * @param area area
   * @return list of stream lists, one per page
   */
  private List<List<Link>> streamTableChunks(Area area) {
    Map<Integer, Link> unique = new TreeMap<Integer, Link>();
    for (Link link : area.links) {
      if (!link.energy && link.number > 0 && !unique.containsKey(link.number)) {
        unique.put(link.number, link);
      }
    }
    List<List<Link>> chunks = new ArrayList<List<Link>>();
    List<Link> all = new ArrayList<Link>(unique.values());
    int perPage = 12;
    for (int i = 0; i < all.size(); i += perPage) {
      chunks.add(new ArrayList<Link>(all.subList(i, Math.min(all.size(), i + perPage))));
    }
    return chunks;
  }

  /**
   * Writes a stream-data page (heat and material balance) for some streams of an area.
   *
   * @param area area
   * @param links streams on this page
   * @param page page number
   * @param totalPages total pages
   * @param name page title
   * @return mxGraphModel XML
   */
  private String streamDataPage(Area area, List<Link> links, int page, int totalPages, String name) {
    PageFormat f = pageFormat;
    StringBuilder sb = new StringBuilder();
    openModel(sb, f);
    frame(sb, f, "p" + page);
    List<String[]> rows = new ArrayList<String[]>();
    rows.add(new String[] {"Stream", "#"});
    rows.add(new String[] {"Name", ""});
    rows.add(new String[] {"From", ""});
    rows.add(new String[] {"To", ""});
    rows.add(new String[] {"Phase", ""});
    rows.add(new String[] {"Vapour fraction", "mol/mol"});
    rows.add(new String[] {"Temperature", "deg C"});
    rows.add(new String[] {"Pressure", "bara"});
    rows.add(new String[] {"Mass flow", "kg/h"});
    rows.add(new String[] {"Molar flow", "kmol/h"});
    rows.add(new String[] {"Molar mass", "kg/kmol"});
    List<String> components = new ArrayList<String>();
    if (includeComposition) {
      for (Link link : links) {
        try {
          SystemInterface fluid = link.stream.getFluid();
          for (int c = 0; c < fluid.getNumberOfComponents(); c++) {
            String comp = fluid.getComponent(c).getComponentName();
            if (!components.contains(comp)) {
              components.add(comp);
            }
          }
        } catch (RuntimeException ex) {
          // Stream without fluid: no composition.
        }
      }
    }
    double colLabel = 150;
    double colUnit = 70;
    double available = f.getWidth() - 2 * MARGIN - 40 - colLabel - colUnit;
    double colW = Math.min(110, available / Math.max(1, links.size()));
    double rowH = 18;
    double x0 = MARGIN + 20;
    double y = MARGIN + 60;
    vertex(sb, "p" + page + "t", "<b>" + html(name) + (caseName.isEmpty() ? "" : " - case: " + html(caseName))
        + "</b>", "text;html=1;align=left;verticalAlign=middle;fontSize=13;fontColor=#000000;", x0, MARGIN + 20,
        900, 24, "1");
    int nRows = rows.size() + (components.isEmpty() ? 0 : components.size() + 1);
    double maxRows = (f.getHeight() - 2 * MARGIN - BOTTOM_STRIP - 100) / rowH;
    if (nRows > maxRows) {
      rowH = Math.max(12, (f.getHeight() - 2 * MARGIN - BOTTOM_STRIP - 100) / nRows);
    }
    int r = 0;
    for (String[] row : rows) {
      double h = r >= 1 && r <= 3 ? rowH * 1.8 : rowH;
      tableRow(sb, "p" + page + "r" + r, x0, y, colLabel, colUnit, colW, h, row[0], row[1], rowValues(links, r),
          r == 0);
      y += h;
      r++;
    }
    if (!components.isEmpty()) {
      tableRow(sb, "p" + page + "r" + r, x0, y, colLabel, colUnit, colW, rowH, "Composition (overall)", "mol%",
          new String[links.size()], true);
      y += rowH;
      r++;
      for (String comp : components) {
        String[] values = new String[links.size()];
        for (int i = 0; i < links.size(); i++) {
          values[i] = moleFraction(links.get(i).stream, comp);
        }
        tableRow(sb, "p" + page + "r" + r, x0, y, colLabel, colUnit, colW, rowH, comp, "mol%", values, false);
        y += rowH;
        r++;
      }
    }
    List<String> notes = new ArrayList<String>();
    notes.add("Stream numbers as on the process flow sheets of " + area.name + ".");
    notes.add("Overall compositions in mol% of the whole stream; values from the last NeqSim calculation.");
    notes.add("Blank cells: value not calculated.");
    bottomStrip(sb, f, "p" + page, name, page, totalPages, null, false, false, notes);
    closeModel(sb);
    return sb.toString();
  }

  /**
   * Returns the values of one stream-table row.
   *
   * @param links streams
   * @param row row index
   * @return values per stream
   */
  private String[] rowValues(List<Link> links, int row) {
    String[] values = new String[links.size()];
    for (int i = 0; i < links.size(); i++) {
      Link link = links.get(i);
      StreamInterface s = link.stream;
      try {
        switch (row) {
          case 0:
            values[i] = String.valueOf(link.number);
            break;
          case 1:
            values[i] = streamName(s, link.from.isTerminal() ? producerOf(link.from) : link.from);
            break;
          case 2:
            values[i] = endName(link.from);
            break;
          case 3:
            values[i] = endName(link.to);
            break;
          case 4:
            values[i] = phaseName(phase(s));
            break;
          case 5:
            values[i] = s.getFluid().hasPhaseType("gas") ? fmt(s.getFluid().getPhaseFraction("gas", "mole"), 3)
                : fmt(0.0, 3);
            break;
          case 6:
            values[i] = fmt(s.getTemperature("C"), 1);
            break;
          case 7:
            values[i] = fmt(s.getPressure("bara"), 2);
            break;
          case 8:
            values[i] = fmt(s.getFlowRate("kg/hr"), 0);
            break;
          case 9:
            values[i] = fmt(s.getFluid().getFlowRate("mole/sec") * 3.6, 1);
            break;
          case 10:
            values[i] = fmt(s.getFluid().getMolarMass() * 1000.0, 2);
            break;
          default:
            values[i] = "";
        }
      } catch (RuntimeException ex) {
        values[i] = "";
      }
    }
    return values;
  }

  /**
   * Returns the name of a line end for the stream table.
   *
   * @param node node
   * @return name
   */
  private String endName(Node node) {
    if (node.kind == Kind.FEED) {
      return "Battery limit";
    }
    if (node.kind == Kind.PRODUCT) {
      return "Battery limit";
    }
    if (node.kind == Kind.OFFPAGE_IN || node.kind == Kind.OFFPAGE_OUT) {
      Node partner = node.partner;
      if (partner == null) {
        return "";
      }
      for (Link link : partner.area.links) {
        if (node.kind == Kind.OFFPAGE_OUT && link.from == partner) {
          return link.to.name();
        }
        if (node.kind == Kind.OFFPAGE_IN && link.to == partner) {
          return link.from.name();
        }
      }
      return reference(partner);
    }
    return node.name();
  }

  /**
   * Returns a phase name for the stream table.
   *
   * @param phase phase
   * @return name
   */
  private static String phaseName(Phase phase) {
    switch (phase) {
      case GAS:
        return "Vapour";
      case LIQUID:
        return "Liquid";
      case WATER:
        return "Water";
      case MIXED:
        return "Vapour/liquid";
      default:
        return "";
    }
  }

  /**
   * Returns the overall mole percent of a component in a stream.
   *
   * @param stream stream
   * @param component component name
   * @return formatted value or empty
   */
  private static String moleFraction(StreamInterface stream, String component) {
    try {
      SystemInterface fluid = stream.getFluid();
      for (int c = 0; c < fluid.getNumberOfComponents(); c++) {
        if (fluid.getComponent(c).getComponentName().equals(component)) {
          double z = fluid.getComponent(c).getz() * 100.0;
          return z < 0.0005 ? "0" : fmt(z, z >= 1.0 ? 2 : 4);
        }
      }
    } catch (RuntimeException ex) {
      return "";
    }
    return "";
  }

  /**
   * Formats a number, blank for NaN or infinite values.
   *
   * @param value value
   * @param decimals decimals
   * @return formatted text
   */
  private static String fmt(double value, int decimals) {
    if (Double.isNaN(value) || Double.isInfinite(value)) {
      return "";
    }
    return String.format(Locale.ROOT, "%,." + decimals + "f", value).replace(",", " ");
  }

  /**
   * Writes one row of a table.
   *
   * @param sb output
   * @param id row id prefix
   * @param x x position
   * @param y y position
   * @param labelW label column width
   * @param unitW unit column width
   * @param colW value column width
   * @param h row height
   * @param label row label
   * @param unit unit
   * @param values values
   * @param header bold header row
   */
  private void tableRow(StringBuilder sb, String id, double x, double y, double labelW, double unitW, double colW,
      double h, String label, String unit, String[] values, boolean header) {
    String base = "rounded=0;html=1;whiteSpace=wrap;strokeColor=#000000;fontColor=#000000;strokeWidth=0.6;"
        + "fontSize=" + (h < 16 ? 8 : 9) + ";" + (header ? "fontStyle=1;fillColor=#f2f2f2;" : "fillColor=#ffffff;");
    vertex(sb, id + "l", html(label), base + "align=left;spacingLeft=4;", x, y, labelW, h, "1");
    vertex(sb, id + "u", html(unit), base + "align=center;", x + labelW, y, unitW, h, "1");
    for (int i = 0; i < values.length; i++) {
      vertex(sb, id + "c" + i, html(values[i] == null ? "" : values[i]), base + "align=right;spacingRight=4;",
          x + labelW + unitW + i * colW, y, colW, h, "1");
    }
  }

  /**
   * Writes the sheet frame.
   *
   * @param sb output
   * @param f page format
   * @param prefix id prefix
   */
  private void frame(StringBuilder sb, PageFormat f, String prefix) {
    vertex(sb, prefix + "-frame", "",
        "rounded=0;html=1;fillColor=none;strokeColor=#000000;strokeWidth=1.5;locked=1;connectable=0;", MARGIN,
        MARGIN, f.getWidth() - 2 * MARGIN, f.getHeight() - 2 * MARGIN, "1");
  }

  /**
   * Writes the legend, notes and title block along the bottom of a sheet.
   *
   * @param sb output
   * @param f page format
   * @param prefix id prefix
   * @param sheetTitle title of the sheet
   * @param page page number
   * @param totalPages total pages
   * @param symbols symbols used on the sheet
   * @param energy energy lines used
   * @param offpage off-page connectors used
   * @param notes notes
   */
  private void bottomStrip(StringBuilder sb, PageFormat f, String prefix, String sheetTitle, int page,
      int totalPages, Set<String> symbols, boolean energy, boolean offpage, List<String> notes) {
    double top = f.getHeight() - MARGIN - BOTTOM_STRIP;
    double width = f.getWidth() - 2 * MARGIN;
    String box = "rounded=0;html=1;fillColor=#ffffff;strokeColor=#000000;strokeWidth=1;locked=1;connectable=0;";
    vertex(sb, prefix + "-strip", "", box, MARGIN, top, width, BOTTOM_STRIP, "1");
    double titleW = 470;
    double legendW = Math.min(620, width * 0.4);
    double notesW = width - titleW - legendW;
    String docType = symbols == null ? "Stream data (heat and material balance)" : "Process flow diagram";
    if (symbols == null) {
      symbols = new LinkedHashSet<String>();
      legendW = 0;
      notesW = width - titleW;
    }
    // Legend
    if (legendW > 0) {
      vertex(sb, prefix + "-lgt", "<b>LEGEND</b>", "text;html=1;align=left;verticalAlign=middle;fontSize=10;"
          + "fontColor=#000000;", MARGIN + 8, top + 4, 200, 18, "1");
    }
    List<String[]> entries = new ArrayList<String[]>();
    entries.add(new String[] {"line", "Main process line"});
    if (energy) {
      entries.add(new String[] {"energy", "Energy / utility line"});
    }
    entries.add(new String[] {"stream_number", "Stream number"});
    if (offpage) {
      entries.add(new String[] {"offpage_connector", "Off-page connector"});
    }
    for (String symbol : symbols) {
      entries.add(new String[] {symbol, DrawioSymbolClassifier.getSymbolName(symbol)});
    }
    int perCol = (int) ((BOTTOM_STRIP - 30) / 22);
    int legendCols = Math.max(1, (int) Math.ceil(entries.size() / (double) perCol));
    double entryW = Math.max(180, (legendW - 10) / Math.max(1, legendCols));
    for (int i = 0; i < entries.size() && legendW > 0; i++) {
      String[] e = entries.get(i);
      double ex = MARGIN + 8 + (i / perCol) * entryW;
      double ey = top + 26 + (i % perCol) * 22;
      if (ex + entryW > MARGIN + legendW + notesW) {
        break;
      }
      String id = prefix + "-lg" + i;
      if ("line".equals(e[0]) || "energy".equals(e[0])) {
        String style = "line;html=1;strokeColor=#000000;strokeWidth=" + ("line".equals(e[0]) ? PROCESS_LINE
            : UTILITY_LINE) + ";" + ("energy".equals(e[0]) ? "dashed=1;dashPattern=6 4;" : "") + "connectable=0;";
        vertex(sb, id + "s", "", style, ex, ey + 4, 36, 10, "1");
      } else {
        DrawioSymbolLibrary.Symbol symbol = library.get(e[0]);
        double scale = Math.min(36 / symbol.getWidth(), 18 / symbol.getHeight());
        double sw = symbol.getWidth() * scale;
        double sh = symbol.getHeight() * scale;
        vertex(sb, id + "s", "", symbol.getStyle() + "strokeColor=#000000;fillColor=#ffffff;strokeWidth=1;"
            + "connectable=0;", ex + (36 - sw) / 2, ey + (18 - sh) / 2, sw, sh, "1");
      }
      vertex(sb, id + "t", html(e[1]), "text;html=1;align=left;verticalAlign=middle;fontSize=9;fontColor=#000000;",
          ex + 42, ey, entryW - 46, 18, "1");
    }
    // Notes
    double nx = MARGIN + legendW;
    vertex(sb, prefix + "-nb", "", box, nx, top, notesW, BOTTOM_STRIP, "1");
    StringBuilder noteText = new StringBuilder("<b>NOTES</b>");
    int k = 1;
    for (String note : notes) {
      noteText.append("<br>").append(k++).append(". ").append(html(note));
    }
    vertex(sb, prefix + "-nt", noteText.toString(), "text;html=1;whiteSpace=wrap;align=left;verticalAlign=top;"
        + "fontSize=9;fontColor=#000000;spacing=6;overflow=hidden;", nx, top, notesW, BOTTOM_STRIP, "1");
    // Title block (ISO 7200 fields)
    double tx = f.getWidth() - MARGIN - titleW;
    String cell = "rounded=0;html=1;whiteSpace=wrap;fillColor=#ffffff;strokeColor=#000000;strokeWidth=1;"
        + "align=left;verticalAlign=top;spacingLeft=5;spacingTop=2;fontColor=#000000;locked=1;connectable=0;";
    double rowH = BOTTOM_STRIP / 5;
    vertex(sb, prefix + "-tb1", field("Owner / project", plantName), cell + "fontSize=10;", tx, top, titleW, rowH,
        "1");
    vertex(sb, prefix + "-tb2", field("Title", html(title) + "<br>" + html(sheetTitle), true),
        cell + "fontSize=12;", tx, top + rowH, titleW, rowH * 1.4, "1");
    double r3 = top + rowH * 2.4;
    double w3 = titleW / 3;
    vertex(sb, prefix + "-tb3", field("Document type", docType), cell + "fontSize=10;", tx, r3, w3,
        rowH, "1");
    vertex(sb, prefix + "-tb4", field("Drawing no.", drawingNumber(page)), cell + "fontSize=10;", tx + w3, r3, w3,
        rowH, "1");
    vertex(sb, prefix + "-tb5", field("Sheet", page + " of " + totalPages), cell + "fontSize=10;", tx + 2 * w3, r3,
        w3, rowH, "1");
    double r4 = r3 + rowH;
    double w4 = titleW / 4;
    vertex(sb, prefix + "-tb6", field("Rev.", revision), cell + "fontSize=10;", tx, r4, w4 * 0.6, rowH, "1");
    vertex(sb, prefix + "-tb7", field("Date", date), cell + "fontSize=10;", tx + w4 * 0.6, r4, w4 * 1.1, rowH, "1");
    vertex(sb, prefix + "-tb8", field("Status", status), cell + "fontSize=9;", tx + w4 * 1.7, r4, w4 * 2.3, rowH,
        "1");
    double r5 = r4 + rowH;
    vertex(sb, prefix + "-tb9", field("Prepared with", "NeqSim - scale: none - symbols close to ISO 10628-2"),
        cell + "fontSize=9;", tx, r5, titleW, top + BOTTOM_STRIP - r5, "1");
  }

  /**
   * Returns a title-block field with a small caption.
   *
   * @param caption caption
   * @param value value (plain text)
   * @return HTML label
   */
  private static String field(String caption, String value) {
    return field(caption, html(value), false);
  }

  /**
   * Returns a title-block field with a small caption.
   *
   * @param caption caption
   * @param valueHtml value (HTML)
   * @param bold bold value
   * @return HTML label
   */
  private static String field(String caption, String valueHtml, boolean bold) {
    return "<font style=\"font-size:8px\">" + html(caption) + "</font><br>" + (bold ? "<b>" : "") + valueHtml
        + (bold ? "</b>" : "");
  }

  /**
   * Starts an mxGraphModel.
   *
   * @param sb output
   * @param f page format
   */
  private static void openModel(StringBuilder sb, PageFormat f) {
    sb.append("    <mxGraphModel dx=\"").append(f.getWidth()).append("\" dy=\"").append(f.getHeight())
        .append("\" grid=\"0\" gridSize=\"10\" guides=\"1\" tooltips=\"1\" connect=\"1\" arrows=\"1\" fold=\"1\""
            + " page=\"1\" pageScale=\"1\" pageWidth=\"")
        .append(f.getWidth()).append("\" pageHeight=\"").append(f.getHeight())
        .append("\" background=\"#ffffff\" math=\"0\" shadow=\"0\">\n      <root>\n")
        .append("        <mxCell id=\"0\" />\n        <mxCell id=\"1\" parent=\"0\" />\n");
  }

  /**
   * Closes an mxGraphModel.
   *
   * @param sb output
   */
  private static void closeModel(StringBuilder sb) {
    sb.append("      </root>\n    </mxGraphModel>\n");
  }

  /**
   * Writes a vertex cell.
   *
   * @param sb output
   * @param id cell id
   * @param value HTML label
   * @param style style
   * @param x x
   * @param y y
   * @param w width
   * @param h height
   * @param parent parent id
   */
  private static void vertex(StringBuilder sb, String id, String value, String style, double x, double y, double w,
      double h, String parent) {
    sb.append("        <mxCell id=\"").append(xml(id)).append("\" value=\"").append(xml(value))
        .append("\" style=\"").append(xml(style)).append("\" vertex=\"1\" parent=\"").append(parent)
        .append("\">\n          <mxGeometry x=\"").append(num(x)).append("\" y=\"").append(num(y))
        .append("\" width=\"").append(num(w)).append("\" height=\"").append(num(h))
        .append("\" as=\"geometry\" />\n        </mxCell>\n");
  }

  /**
   * Joins at most {@code max} items.
   *
   * @param items items
   * @param max maximum
   * @return joined text
   */
  private static String joinLimited(List<String> items, int max) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < items.size() && i < max; i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(items.get(i));
    }
    if (items.size() > max) {
      sb.append(" and ").append(items.size() - max).append(" more");
    }
    return sb.toString();
  }

  /**
   * Formats a coordinate.
   *
   * @param v value
   * @return text
   */
  private static String num(double v) {
    if (v == Math.rint(v)) {
      return String.valueOf((long) v);
    }
    return String.format(Locale.ROOT, "%.2f", v);
  }

  /**
   * Escapes text for HTML labels.
   *
   * @param text text
   * @return escaped text
   */
  private static String html(String text) {
    if (text == null) {
      return "";
    }
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }

  /**
   * Escapes text for XML attributes.
   *
   * @param text text
   * @return escaped text
   */
  private static String xml(String text) {
    if (text == null) {
      return "";
    }
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        .replace("\n", "&#10;");
  }
}

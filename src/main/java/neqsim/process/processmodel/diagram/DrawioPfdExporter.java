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
 * The drawing follows the conventions of ISO 10628-1 (flow diagrams for process plants) and draws symbols close to ISO
 * 10628-2 from {@link DrawioSymbolLibrary}:
 * </p>
 * <ul>
 * <li>Main process flow from left to right; equipment arranged in three horizontal phase bands - gas on top, oil and
 * mixed fluids in the middle, water at the bottom - so gas leaves vessels at the top and liquids at the bottom.</li>
 * <li>Black and white by default ({@link ColorMode#BLACK_AND_WHITE}); main process lines heavier than symbol outlines,
 * energy/utility lines dashed and thin. {@link ColorMode#PHASE_COLOR} colours lines by phase.</li>
 * <li>Every process line carries a stream number in a diamond; stream conditions and compositions are tabulated on
 * stream-data sheets with the same numbers.</li>
 * <li>Large processes are split into several sheets at the ranks with the fewest crossing lines; lines that continue on
 * another sheet, or in another process area of a {@link ProcessModel}, end in reciprocal off-page connectors that name
 * the other sheet and drawing number.</li>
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
public final class DrawioPfdExporter {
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

  /** Length of the dashed utility supply and return lines drawn at a symbol. */
  private static final double UTILITY_LENGTH = 26;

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

    /** Notes on trains drawn once as typical. */
    private final List<String> typicalNotes = new ArrayList<String>();

    /** Boundary streams that no line connects to: listed in the notes, not drawn. */
    private final List<String> isolatedStreams = new ArrayList<String>();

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

    /** Column index on the sheet. */
    private int col;

    /** Section (system function) of the node. */
    private String section = "";

    /** Number of identical parallel trains represented by this node (1 = not typical). */
    private int typicalCount = 1;

    /** Names of the units represented by this typical node. */
    private String typicalOf = "";

    /** Parent column when the node is a column condenser or reboiler drawn beside it. */
    private Node satelliteOf;

    /** Instrument bubble (transmitter, controller or safety logic) attached to {@link #satelliteOf}. */
    private boolean instrument;

    /** Instrument tag shown in the bubble. */
    private String instrumentTag = "";

    /** Measurement device or controller drawn by an instrument bubble. */
    private Object device;

    /** True when the description was given by the user or read from the unit name. */
    private boolean serviceSet;

    /** Heating or cooling medium drawn at the symbol, or null. */
    private String utility;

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

    /** Number of identical parallel lines represented (typical trains). */
    private int multiplicity = 1;

    /** Routed polyline (absolute points from the source port to the target port), or null. */
    private List<double[]> route;

    /** Source port fixed by the drawing (not re-chosen). */
    private boolean fixedFromPort;

    /** Target port fixed by the drawing (not re-chosen). */
    private boolean fixedToPort;

    /** Line internal to a column assembly (reflux, vapour return); drawn without stream number. */
    private boolean internal;

    /** Signal line from an instrument. */
    private boolean signal;

    /** Instrument process connection (thin solid line, no arrow). */
    private boolean impulse;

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

    /** Section (system function) shown on the sheet. */
    private String section = "";

    /** Left edge of each column. */
    private double[] colLeft = new double[0];

    /** Right edge of each column. */
    private double[] colRight = new double[0];

    /** Horizontal routing channels between bands and above/below the drawing. */
    private final List<Double> channels = new ArrayList<Double>();

    /** Spacing factor applied to the column and row gaps (raised by the self-check when the sheet is crowded). */
    private double spacing = 1.0;

    /** Smallest page format the sheet may use (raised by the self-check when spacing alone is not enough). */
    private PageFormat minFormat;

    /** Route the lines in reverse order (one of the self-check repair moves). */
    private boolean reverseRouting;

    /** Defects found by the self-check after the last repair attempt. */
    private final List<String> defects = new ArrayList<String>();

    /** Repair applied by the self-check, or empty when the first layout was clean. */
    private String repair = "";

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

    /** Original equipment outlet used to select its physical nozzle. */
    private StreamInterface portStream;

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
      this.portStream = stream;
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
  /** Platform or system group of an area on the overview sheet, by area name. */
  private final Map<String, String> areaGroups = new HashMap<String, String>();
  /** Declared hand-offs between areas that are not the same stream object: {from, to, label}. */
  private final List<String[]> areaConnections = new ArrayList<String[]>();
  /** Symbol overrides by unit name. */
  private final Map<String, String> symbolOverrides = new HashMap<String, String>();
  /** Section (sheet group) overrides by unit name. */
  private final Map<String, String> sectionOverrides = new HashMap<String, String>();

  /** Draw identical parallel trains once, marked as typical. */
  private boolean collapseParallelTrains = true;

  /** Draw column condensers and reboilers beside their column. */
  private boolean drawColumnAuxiliaries = true;

  /** Draw the unit operations inside process modules instead of a package block. */
  private boolean expandModules = false;

  /** Draw controllers attached to the equipment as instrument bubbles with signal lines. */
  private boolean showControlLoops = false;

  /** Instrument symbol convention. */
  private InstrumentStandard instrumentStandard = InstrumentStandard.ISA_5_1;

  /** Draw the measurement devices (transmitters, analysers, detectors) of the process systems. */
  private boolean showInstruments = false;

  /** Draw safety data (set pressures, closure times) and safety logic (ESD, HIPPS, SIF). */
  private boolean showSafetySystems = false;

  /** Safety logic (ESD, HIPPS, SIF, shutdown) to draw as interlocks with signal lines to their final elements. */
  private final List<neqsim.process.logic.ProcessLogic> safetyLogic = new ArrayList<neqsim.process.logic.ProcessLogic>();

  /** Equipment tags by unit name. */
  private final Map<String, String> tags = new HashMap<String, String>();

  /** Service descriptions (the second label line) by unit name. */
  private final Map<String, String> services = new HashMap<String, String>();

  /** Heating or cooling medium of exchangers and reboilers by unit name. */
  private final Map<String, String> utilities = new HashMap<String, String>();

  /** Read the equipment tag and the service from unit names such as {@code HA24301 deethaniser reboiler}. */
  private boolean tagFromUnitName = true;

  /** Recycle lines spanning at least this many columns are drawn as pairs of connectors (0 = always lines). */
  private int longRecycleColumns = 6;

  /** Equipment tag at the start of a unit name, with an optional train suffix such as {@code A/B} or {@code A-M}. */
  private static final java.util.regex.Pattern NAME_TAG = java.util.regex.Pattern
      .compile("^((?:\\d{1,3}-)?[A-Z]{1,3}-?\\d{3,6}[A-Z]?(?: [A-Z](?:[-/][A-Z])?(?=\\s|$))?)(?:\\s+(\\S.*))?$");

  /** Warnings of the last export. */
  private final List<String> warnings = new ArrayList<String>();

  /** Check every sheet after layout and repair crowded sheets before writing. */
  private boolean selfCheck = true;

  /** Self-check result per sheet. */
  private final List<String> qualityReport = new ArrayList<String>();

  /** Equipment-per-sheet limit lowered by the self-check for areas whose sheets were too crowded to repair. */
  private final Map<String, Integer> areaLimits = new HashMap<String, Integer>();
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
   * with {@link DexpiTopologyResolver}. The PFD shows the main equipment and its connections; inline piping components
   * (manual valves, reducers, flanges) belong on the P&amp;ID and are counted in the notes. Stream tables are off
   * because the P&amp;ID has no process conditions; for a PFD with stream data, build and run the process with
   * {@code DexpiSimulationBuilder} and use {@link #DrawioPfdExporter(ProcessSystem)}.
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
   * Puts a process area of a {@link ProcessModel} into a named group (a platform or a plant) on the overview sheet.
   * Areas of one group are drawn inside one dashed frame with the group name; groups are placed left to right in flow
   * order. Areas without a group are drawn outside any frame. This is how a plant of several platforms keeps its
   * structure: one frame per platform, blocks for the process systems of the platform, numbered inter-area lines.
   *
   * @param areaName name of the area, as given to {@link ProcessModel#add(String, ProcessSystem)}
   * @param group group name, for example the platform name; empty for no group
   * @return this exporter
   */
  public DrawioPfdExporter setAreaGroup(String areaName, String group) {
    areaGroups.put(areaName, group == null ? "" : group);
    return this;
  }

  /**
   * Declares a hand-off between two process areas for the overview sheet. A {@link ProcessModel} whose areas pass fluid
   * through copied boundary streams (platform to platform, or an area that is solved on its own inlet conditions) has
   * no stream object shared between the areas, so no line can be found from the topology. The line declared here is
   * drawn on the overview sheet like an inter-area stream, labelled with the text given.
   *
   * @param fromAreaName name of the source area
   * @param toAreaName name of the target area
   * @param label short text on the line, for example the medium and the number of lines
   * @return this exporter
   */
  public DrawioPfdExporter addAreaConnection(String fromAreaName, String toAreaName, String label) {
    areaConnections.add(new String[] {fromAreaName, toAreaName, label == null ? "" : label});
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
   * Sets the service shown under the equipment tag, for example {@code Crude flash drum}. Without it the service is the
   * part of the unit name after a leading tag, else the generic description of the symbol ("Separator").
   *
   * <p>
   * The reboiler and condenser that a distillation column draws beside itself have the generic unit names
   * {@code reboiler} and {@code condenser}; address them as {@code "<column name> reboiler"} and
   * {@code "<column name> condenser"}.
   * </p>
   *
   * @param unitName unit operation name
   * @param service service text
   * @return this exporter
   */
  public DrawioPfdExporter setService(String unitName, String service) {
    services.put(unitName, service);
    return this;
  }

  /**
   * Shows the heating or cooling medium of a heater, cooler, heat exchanger, reboiler or condenser: the medium is added
   * to the duty line and a dashed supply and return line with the medium name is drawn at the symbol. Without it the
   * utility side is not drawn. Reboilers and condensers of columns are addressed as in
   * {@link #setService(String, String)}.
   *
   * @param unitName unit operation name
   * @param medium medium, for example {@code Hot oil} or {@code Cooling water}
   * @return this exporter
   */
  public DrawioPfdExporter setUtility(String unitName, String medium) {
    utilities.put(unitName, medium);
    return this;
  }

  /**
   * Reads the equipment tag and the service from unit names that start with a tag (default true), so a unit named
   * {@code VA20300 crude flash drum} is drawn with the tag {@code VA20300} and the service {@code crude flash drum}. An
   * explicit {@link #setTag(String, String)} or {@link #setService(String, String)} wins.
   *
   * @param read true to read tags from unit names
   * @return this exporter
   */
  public DrawioPfdExporter setTagFromUnitName(boolean read) {
    this.tagFromUnitName = read;
    return this;
  }

  /**
   * Draws a recycle line that spans many columns as a pair of off-page-style connectors with the same stream number
   * (default 6 columns), as on a P&amp;ID, instead of a long return line across the sheet. Shorter recycles such as
   * reflux and anti-surge loops stay as lines.
   *
   * @param minColumns smallest span in columns drawn as connectors; 0 draws every recycle as a line
   * @return this exporter
   */
  public DrawioPfdExporter setLongRecycleConnectors(int minColumns) {
    this.longRecycleColumns = Math.max(0, minColumns);
    return this;
  }

  /**
   * Puts a unit on the sheets of a named section (system function), for example "Compression" or "Water treatment".
   * Units without a section follow the automatic split by phase band.
   *
   * @param unitName unit operation name
   * @param section section name
   * @return this exporter
   */
  public DrawioPfdExporter setSection(String unitName, String section) {
    sectionOverrides.put(unitName, section);
    return this;
  }

  /**
   * Draws identical parallel trains once and marks them typical (default true). Trains are identical when their
   * equipment and connections match and they connect to the same headers; conditions may still differ.
   *
   * @param collapse true to collapse identical trains
   * @return this exporter
   */
  public DrawioPfdExporter setCollapseParallelTrains(boolean collapse) {
    this.collapseParallelTrains = collapse;
    return this;
  }

  /**
   * Draws the condenser and reboiler of a distillation column beside the column (default true).
   *
   * @param draw true to draw column condensers and reboilers
   * @return this exporter
   */
  public DrawioPfdExporter setDrawColumnAuxiliaries(boolean draw) {
    this.drawColumnAuxiliaries = draw;
    return this;
  }

  /**
   * Draws the unit operations inside process modules instead of one package block (default false).
   *
   * @param expand true to expand process modules
   * @return this exporter
   */
  public DrawioPfdExporter setExpandModules(boolean expand) {
    this.expandModules = expand;
    return this;
  }

  /** Instrument symbol convention. */
  public enum InstrumentStandard {
    /**
     * ISA 5.1: field instruments as circles, BPCS controllers as circles in squares, SIS functions as diamonds in
     * squares; identification letters such as PT, LIC (default; also the basis of NORSOK I-005 tagging).
     */
    ISA_5_1,
    /**
     * IEC 62424: process control engineering requests as ovals; a horizontal line marks central control room functions.
     * SIS functions keep the diamond-in-square symbol.
     */
    IEC_62424
  }

  /** Predefined levels of instrument and safety detail. */
  public enum Detail {
    /** Process flow diagram: equipment and process lines only (default). */
    PROCESS,
    /** Adds the control loops: controllers and the transmitters they use. */
    CONTROL,
    /** Adds every measurement device of the model (transmitters, analysers, detectors) and the control loops. */
    INSTRUMENTED,
    /**
     * Adds safety systems: ESD, HIPPS, PSD and blowdown valves with their data, PSV set pressures, rupture discs and
     * the safety logic registered with {@link DrawioPfdExporter#addSafetyLogic}, on top of instruments and control.
     */
    SAFETY
  }

  /**
   * Sets the level of instrument, control and safety detail. Each level includes the ones before it; the individual
   * switches ({@link #setShowControlLoops}, {@link #setShowInstruments}, {@link #setShowSafetySystems}) can refine it.
   *
   * @param detail detail level
   * @return this exporter
   */
  public DrawioPfdExporter setDetail(Detail detail) {
    showControlLoops = detail != Detail.PROCESS;
    showInstruments = detail == Detail.INSTRUMENTED || detail == Detail.SAFETY;
    showSafetySystems = detail == Detail.SAFETY;
    return this;
  }

  /**
   * Sets the instrument symbol convention (default ISA 5.1).
   *
   * @param standard instrument standard
   * @return this exporter
   */
  public DrawioPfdExporter setInstrumentStandard(InstrumentStandard standard) {
    this.instrumentStandard = standard;
    return this;
  }

  /**
   * Draws every measurement device of the process systems (transmitters, analysers, gas and fire detectors) as an
   * instrument bubble with an ISA 5.1 letter code, connected to the equipment or line it measures.
   *
   * @param show true to show instruments
   * @return this exporter
   */
  public DrawioPfdExporter setShowInstruments(boolean show) {
    this.showInstruments = show;
    return this;
  }

  /**
   * Draws safety systems: data on safety valves (PSV set pressure), ESD/HIPPS/PSD valve closure times, and the safety
   * logic added with {@link #addSafetyLogic} as interlock symbols with signal lines to their final elements.
   *
   * @param show true to show safety systems
   * @return this exporter
   */
  public DrawioPfdExporter setShowSafetySystems(boolean show) {
    this.showSafetySystems = show;
    return this;
  }

  /**
   * Adds safety logic (for example {@code ESDLogic}, {@code HIPPSLogic}, {@code SafetyInstrumentedFunction} or
   * {@code ShutdownLogic}) to draw when safety systems are shown. Process systems do not store their logic, so pass the
   * logic objects of the safety simulation here.
   *
   * @param logic safety logic
   * @return this exporter
   */
  public DrawioPfdExporter addSafetyLogic(neqsim.process.logic.ProcessLogic... logic) {
    Collections.addAll(safetyLogic, logic);
    return this;
  }

  /**
   * Draws the controllers attached to the equipment (for example level and pressure control of valves) as instrument
   * bubbles with dashed signal lines (default false; a PFD normally shows main control loops only).
   *
   * @param show true to show control loops
   * @return this exporter
   */
  public DrawioPfdExporter setShowControlLoops(boolean show) {
    this.showControlLoops = show;
    return this;
  }

  /**
   * Turns the built-in drawing self-check on or off (default on). After layout and routing every sheet is checked for
   * overlapping symbols, labels on symbols or other labels, lines through symbols or labels, lines drawn on top of each
   * other and content outside the drawing area. A sheet with defects is laid out again with more spacing, the other
   * routing order and, if still needed, the next page size; the cleanest result is kept. Defects that remain are listed
   * in {@link #getQualityReport()}, and hard ones (overlapping symbols, lines through symbols, content off the sheet)
   * also in {@link #getWarnings()}.
   *
   * @param check true to check and repair sheets
   * @return this exporter
   */
  public DrawioPfdExporter setSelfCheck(boolean check) {
    this.selfCheck = check;
    return this;
  }

  /**
   * Returns the self-check result of the last export: one line per process sheet with the repair applied and the
   * defects that remain. Empty when the self-check is off or nothing has been exported.
   *
   * @return quality report lines
   */
  public List<String> getQualityReport() {
    return new ArrayList<String>(qualityReport);
  }

  /**
   * Checks for remaining defects on any process sheet after layout and automatic repairs.
   *
   * @return true if any checked process sheet still contains a drawing defect
   */
  public boolean hasLayoutDefects() {
    for (Area area : areas) {
      for (Sheet sheet : area.sheets) {
        if (!sheet.defects.isEmpty()) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Tests whether an editable review copy would contain anything beyond crossings and stream-number collisions. Unknown
   * defects block export. This does not replace the strict {@link #hasLayoutDefects()} check or the external sheet
   * review.
   *
   * @return true for blocking geometry on any process sheet
   */
  public boolean hasBlockingLayoutDefects() {
    for (Area area : areas) {
      for (Sheet sheet : area.sheets) {
        for (String defect : sheet.defects) {
          if (!defect.startsWith("CROSSING: ") && !defect.startsWith("NUMBER_OVERLAP: ")) {
            return true;
          }
        }
      }
    }
    return false;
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
    areaLimits.clear();
    String xml = buildDrawing();
    if (!selfCheck) {
      return xml;
    }
    // Sheets too crowded to repair by spacing are drawn again with fewer symbols per sheet.
    for (int pass = 0; pass < 3; pass++) {
      double before = totalDefectScore();
      Map<String, Integer> previous = new HashMap<String, Integer>(areaLimits);
      boolean changed = false;
      for (Area area : areas) {
        for (Sheet sheet : area.sheets) {
          int equipment = equipmentCount(sheet);
          if (crowded(sheet) && equipment >= 6) {
            int limit = Math.max(4, Math.min(sheetLimit(area) - 1, (int) Math.ceil(equipment * 0.6)));
            if (limit < sheetLimit(area)) {
              areaLimits.put(area.name, limit);
              changed = true;
            }
          }
        }
      }
      if (!changed) {
        break;
      }
      String candidate = buildDrawing();
      if (totalDefectScore() < before) {
        xml = candidate;
      } else {
        areaLimits.clear();
        areaLimits.putAll(previous);
        xml = buildDrawing();
        break;
      }
    }
    return xml;
  }

  /**
   * Returns the equipment-per-sheet limit of an area: the user's limit, or a lower one set by the self-check.
   *
   * @param area area
   * @return maximum equipment symbols per sheet
   */
  private int sheetLimit(Area area) {
    Integer limit = areaLimits.get(area.name);
    return limit == null ? maxEquipmentPerSheet : limit;
  }

  /**
   * Returns the number of equipment symbols on a sheet (instruments and column auxiliaries not counted).
   *
   * @param sheet sheet
   * @return equipment count
   */
  private static int equipmentCount(Sheet sheet) {
    int count = 0;
    for (Node node : sheet.nodes) {
      if (node.kind == Kind.EQUIPMENT && !node.instrument && node.satelliteOf == null) {
        count++;
      }
    }
    return count;
  }

  /**
   * Returns whether a sheet still has too many defects after spacing repairs: any overlapping symbols or lines through
   * symbols, a defect score of 100 or more without crossings, or more than 12 line crossings.
   *
   * @param sheet sheet
   * @return true when the sheet should be split
   */
  private static boolean crowded(Sheet sheet) {
    double score = 0;
    int crossings = 0;
    for (String defect : sheet.defects) {
      if (defect.startsWith("CROSSING")) {
        crossings++;
      } else if (defect.startsWith("SYMBOL_OVERLAP") || defect.startsWith("LINE_THROUGH_SYMBOL")) {
        score += 100;
      } else if (defect.startsWith("OFF_SHEET")) {
        score += 100;
      } else {
        score += 15;
      }
    }
    return score >= 100 || crossings > 12;
  }

  /**
   * Returns the summed defect score of all sheets of the last layout.
   *
   * @return score (0 = clean)
   */
  private double totalDefectScore() {
    double total = 0;
    for (Area area : areas) {
      for (Sheet sheet : area.sheets) {
        for (String defect : sheet.defects) {
          String code = defect.substring(0, defect.indexOf(':'));
          for (int k = 0; k < DEFECT_CODES.length; k++) {
            if (DEFECT_CODES[k].equals(code)) {
              total += DEFECT_WEIGHTS[k];
            }
          }
        }
      }
    }
    return total;
  }

  /**
   * Lays out all areas and writes the draw.io document.
   *
   * @return draw.io XML
   */
  private String buildDrawing() {
    warnings.clear();
    qualityReport.clear();
    nextId = 0;
    for (Area area : areas) {
      area.nodes.clear();
      area.links.clear();
      area.logic.clear();
      area.notDrawn.clear();
      area.typicalNotes.clear();
      area.sheets.clear();
    }
    List<Loose> outs = new ArrayList<Loose>();
    List<Loose> ins = new ArrayList<Loose>();
    for (Area area : areas) {
      buildArea(area, outs, ins);
    }
    connectBoundaries(outs, ins);
    int logical = 0;
    boolean drewControllers = false;
    for (Area area : areas) {
      for (Link link : area.links) {
        link.logical = ++logical;
      }
      if (drawColumnAuxiliaries) {
        addColumnAuxiliaries(area);
      }
      rankArea(area);
      assignBands(area);
      if (collapseParallelTrains) {
        assignPorts(area);
        collapseTrains(area);
      }
      if (showInstruments) {
        addInstruments(area);
      }
      if (showControlLoops) {
        int before = area.nodes.size();
        addControlLoops(area);
        drewControllers |= area.nodes.size() > before;
      }
      if (showSafetySystems) {
        addSafetyLogicNodes(area);
      }
      splitSheets(area);
      assignPorts(area);
      for (Sheet sheet : area.sheets) {
        routeSheet(sheet);
      }
      if (selfCheck) {
        for (Sheet sheet : area.sheets) {
          improveSheet(sheet);
        }
      }
    }
    if (showControlLoops && !drewControllers) {
      warnings.add("No controllers were drawn. Check the controllers attached to the displayed equipment.");
    }
    List<String[]> pages = new ArrayList<String[]>();
    int page = multiArea && includeOverview ? 1 : 0;
    for (Area area : areas) {
      for (Sheet sheet : area.sheets) {
        sheet.page = ++page;
      }
    }
    if (selfCheck) {
      reportQuality();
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
        pages.add(new String[] {sheetName(sheet), sheetPage(sheet, totalPages)});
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
    ProcessGraph graph = ProcessGraphBuilder.buildGraph(expandedSystem(area));
    Map<ProcessNode, Node> drawn = new IdentityHashMap<ProcessNode, Node>();
    Map<ProcessNode, DrawioSymbolClassifier.Classification> classes = new IdentityHashMap<ProcessNode, DrawioSymbolClassifier.Classification>();
    for (ProcessNode pn : graph.getNodes()) {
      ProcessEquipmentInterface unit = pn.getEquipment();
      DrawioSymbolClassifier.Classification c = DrawioSymbolClassifier.classify(unit);
      classes.put(pn, c);
      if (c.getRole() == DrawioSymbolClassifier.Role.EQUIPMENT) {
        Node node = new Node(Kind.EQUIPMENT, unit, area);
        node.symbol = symbolOverrides.containsKey(unit.getName()) ? symbolOverrides.get(unit.getName()) : c.getSymbol();
        node.description = c.getDescription();
        applyNaming(node);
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
        resolve(edge.getTarget(), stream, stream, false, drawn, classes,
            Collections.newSetFromMap(new IdentityHashMap<ProcessNode, Boolean>()), targets);
        for (Target target : targets) {
          if (target.node == null) {
            Loose outlet = new Loose(area, from, target.stream, target.recycle);
            outlet.portStream = stream;
            outs.add(outlet);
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
   * Adds the equipment-level DEXPI connections as process lines. DEXPI units that take part in no connection are inline
   * piping components of the P&amp;ID; they are removed from the PFD and listed in the notes.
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
              Link link = new Link(out.node, in.node, out.stream, out.portStream, out.stream, out.recycle, false);
              out.area.links.add(link);
              redirectFeed(in.node, out.node);
            } else {
              out.area.links
                  .add(new Link(out.node, in.node, out.stream, out.portStream, out.stream, out.recycle, false));
            }
            continue;
          }
          Node connectorOut = new Node(Kind.OFFPAGE_OUT, null, out.area);
          connectorOut.stream = out.stream;
          connectorOut.symbol = "offpage_connector";
          addNode(out.area, connectorOut);
          out.area.links.add(new Link(out.node, connectorOut, out.stream, out.portStream, out.stream, false, false));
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
      if (out.matched || out.node.kind == Kind.EQUIPMENT && "flare".equals(out.node.symbol)) {
        continue;
      }
      Node product = new Node(Kind.PRODUCT, null, out.area);
      product.stream = out.stream;
      product.symbol = "terminal";
      addNode(out.area, product);
      out.area.links.add(new Link(out.node, product, out.stream, out.portStream, out.stream, false, false));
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
   * Returns whether a node already receives this stream object.
   *
   * @param area area
   * @param node target node
   * @param stream stream
   * @return true if a line with this stream already ends at the node
   */
  private boolean alreadyFed(Area area, Node node, StreamInterface stream) {
    for (Link link : area.links) {
      if (link.to == node && (link.stream == stream || link.targetStream == stream)) {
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
   * Returns whether a list holds this stream object.
   *
   * @param list stream list or null
   * @param stream stream
   * @return true if found
   */
  private static boolean containsStream(List<StreamInterface> list, StreamInterface stream) {
    return list != null && indexOf(list, stream) >= 0;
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
          if (s != null && !containsStream(result, s)) {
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
      if (!link.energy && !link.internal && !link.signal) {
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
      if (!link.energy && !link.recycle && !link.internal && !link.signal) {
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
    // Condensers, reboilers and instruments drawn beside a unit share its column.
    for (Node node : area.nodes) {
      if (node.satelliteOf != null) {
        node.rank = node.satelliteOf.rank;
        for (Link link : outgoing.get(node)) {
          if (!link.recycle) {
            raise(link.to, node.rank + 1, outgoing);
          }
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
    keepLoopsTogether(area, outgoing);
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
   * Keeps short recycle loops (anti-surge, minimum flow, local returns) in their own block of columns: equipment fed
   * from a loop but not part of it is ranked after the whole loop. Sheets can then be cut between loops instead of
   * through them, so a compressor and its anti-surge return are drawn on one sheet. Loops longer than eight columns
   * (whole-plant recycles) are left alone so they do not stretch the drawing.
   *
   * @param area area
   * @param outgoing outgoing process lines per node
   */
  private static void keepLoopsTogether(Area area, Map<Node, List<Link>> outgoing) {
    for (int pass = 0; pass < 4; pass++) {
      boolean changed = false;
      for (Link back : area.links) {
        if (!back.recycle || back.energy || back.signal || back.from.rank - back.to.rank > 8
            || back.from.rank < back.to.rank) {
          continue;
        }
        Set<Node> forward = reach(back.to, outgoing, true, area);
        Set<Node> backward = reach(back.from, outgoing, false, area);
        Set<Node> loop = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
        int max = back.from.rank;
        for (Node node : forward) {
          if (backward.contains(node)) {
            loop.add(node);
            max = Math.max(max, node.rank);
          }
        }
        for (Node member : loop) {
          for (Link link : outgoing.get(member)) {
            if (!link.recycle && !loop.contains(link.to) && link.to.rank <= max) {
              changed |= raise(link.to, max + 1, outgoing);
            }
          }
        }
      }
      if (!changed) {
        break;
      }
    }
  }

  /**
   * Returns the nodes reachable from a node along forward process lines, downstream or upstream.
   *
   * @param start start node
   * @param outgoing outgoing process lines per node
   * @param downstream true to follow lines downstream, false upstream
   * @param area area
   * @return reachable nodes including the start
   */
  private static Set<Node> reach(Node start, Map<Node, List<Link>> outgoing, boolean downstream, Area area) {
    Set<Node> seen = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
    List<Node> todo = new ArrayList<Node>();
    todo.add(start);
    seen.add(start);
    for (int i = 0; i < todo.size(); i++) {
      Node node = todo.get(i);
      if (downstream) {
        for (Link link : outgoing.get(node)) {
          if (!link.recycle && seen.add(link.to)) {
            todo.add(link.to);
          }
        }
      } else {
        for (Link link : area.links) {
          if (link.to == node && !link.recycle && !link.energy && !link.internal && !link.signal
              && seen.add(link.from)) {
            todo.add(link.from);
          }
        }
      }
    }
    return seen;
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
   * Adds every measurement device of the process system as a field instrument bubble next to the equipment it measures
   * (or the equipment producing the stream it measures), joined by a thin instrument connection line.
   *
   * @param area area
   */
  private void addInstruments(Area area) {
    List<neqsim.process.measurementdevice.MeasurementDeviceInterface> devices;
    try {
      devices = area.system.getMeasurementDevices();
    } catch (RuntimeException ex) {
      return;
    }
    for (neqsim.process.measurementdevice.MeasurementDeviceInterface device : devices) {
      Node host = hostOf(area, device);
      if (host == null) {
        area.notDrawn
            .add(device.getName() + " (" + device.getClass().getSimpleName() + ", measured item not on the drawing)");
        continue;
      }
      Node bubble = new Node(Kind.EQUIPMENT, host.unit, area);
      bubble.symbol = instrumentStandard == InstrumentStandard.IEC_62424 ? "pce_request" : "instrument_field";
      bubble.description = instrumentLetters(device);
      bubble.instrument = true;
      bubble.device = device;
      String tag = null;
      try {
        tag = device.getTag();
      } catch (RuntimeException ex) {
        tag = null;
      }
      bubble.instrumentTag = tag == null || tag.trim().isEmpty() ? device.getName() : tag;
      bubble.satelliteOf = host;
      bubble.rank = host.rank;
      addNode(area, bubble);
      Link connection = new Link(bubble, host, null, null, null, false, false);
      connection.signal = true;
      connection.impulse = true;
      connection.fromPort = "S";
      connection.fixedFromPort = true;
      connection.toPort = port(host, "N", "W");
      connection.fixedToPort = true;
      area.links.add(connection);
    }
  }

  /**
   * Finds the drawn equipment a measurement device belongs to: an equipment it references directly (vessel of a level
   * transmitter, compressor of a monitor), else the producer of the stream it measures.
   *
   * @param area area
   * @param device measurement device
   * @return host node or null
   */
  private Node hostOf(Area area, Object device) {
    List<Object> referenced = new ArrayList<Object>();
    for (java.lang.reflect.Method m : device.getClass().getMethods()) {
      if (m.getParameterTypes().length != 0 || !m.getName().startsWith("get")
          || m.getDeclaringClass() == Object.class) {
        continue;
      }
      Class<?> r = m.getReturnType();
      if (!ProcessEquipmentInterface.class.isAssignableFrom(r) && !StreamInterface.class.isAssignableFrom(r)) {
        continue;
      }
      try {
        Object value = m.invoke(device);
        if (value != null) {
          referenced.add(value);
        }
      } catch (ReflectiveOperationException ex) {
        continue;
      } catch (RuntimeException ex) {
        continue;
      }
    }
    for (Object ref : referenced) {
      if (ref instanceof StreamInterface) {
        continue;
      }
      for (Node node : area.nodes) {
        if (node.kind == Kind.EQUIPMENT && !node.instrument && node.unit == ref) {
          return node;
        }
      }
    }
    for (Object ref : referenced) {
      for (Link link : area.links) {
        if (link.signal || link.from.instrument) {
          continue;
        }
        if (link.stream == ref || link.sourceStream == ref || link.targetStream == ref) {
          return link.from.isTerminal() ? (link.to.isTerminal() ? null : link.to) : link.from;
        }
      }
      for (Node node : area.nodes) {
        if (node.kind == Kind.EQUIPMENT && !node.instrument && node.unit == ref) {
          return node;
        }
      }
    }
    return null;
  }

  /**
   * Returns the ISA 5.1 letter code of a measurement device.
   *
   * @param device measurement device
   * @return letters, for example PT, LT, FT, AT
   */
  private static String instrumentLetters(Object device) {
    String n = device.getClass().getSimpleName().toLowerCase(Locale.ROOT);
    if (n.contains("pressuretransmitter") && n.contains("differential")) {
      return "PDT";
    }
    if (n.contains("pressure")) {
      return "PT";
    }
    if (n.contains("temperature")) {
      return "TT";
    }
    if (n.contains("level")) {
      return "LT";
    }
    if (n.contains("flow") || n.contains("meter")) {
      return "FT";
    }
    if (n.contains("gasdetector")) {
      return "GD";
    }
    if (n.contains("firedetector")) {
      return "FD";
    }
    if (n.contains("pushbutton")) {
      return "HS";
    }
    if (n.contains("analy") || n.contains("monitor") || n.contains("probe") || n.contains("dewpoint")) {
      return "AT";
    }
    return "XT";
  }

  /**
   * Adds the registered safety logic as interlock symbols next to their first final element, with dashed signal lines
   * to every final element drawn (ESD, HIPPS and PSD valves, blowdown valves, pumps, compressors).
   *
   * @param area area
   */
  private void addSafetyLogicNodes(Area area) {
    for (neqsim.process.logic.ProcessLogic logic : safetyLogic) {
      List<Node> targets = new ArrayList<Node>();
      try {
        for (ProcessEquipmentInterface target : logic.getTargetEquipment()) {
          for (Node node : area.nodes) {
            if (node.kind == Kind.EQUIPMENT && !node.instrument && node.unit == target) {
              targets.add(node);
            }
          }
        }
      } catch (RuntimeException ex) {
        continue;
      }
      if (targets.isEmpty()) {
        continue;
      }
      String cls = logic.getClass().getSimpleName().toUpperCase(Locale.ROOT);
      String letters = cls.contains("HIPPS") ? "HIPPS"
          : cls.contains("ESD") ? "ESD"
              : cls.contains("SAFETYINSTRUMENTED") || cls.contains("SIF") ? "SIF"
                  : cls.contains("SHUTDOWN") ? "SD" : "IL";
      Node interlock = new Node(Kind.EQUIPMENT, targets.get(0).unit, area);
      interlock.symbol = "interlock";
      interlock.description = letters;
      interlock.instrument = true;
      interlock.device = logic;
      interlock.instrumentTag = logic.getName() == null ? "" : logic.getName();
      interlock.satelliteOf = targets.get(0);
      interlock.rank = targets.get(0).rank;
      addNode(area, interlock);
      for (Node target : targets) {
        Link signal = new Link(interlock, target, null, null, null, false, false);
        signal.signal = true;
        signal.fromPort = "S";
        signal.fixedFromPort = true;
        signal.toPort = port(target, "N", "W");
        signal.fixedToPort = true;
        area.links.add(signal);
      }
    }
  }

  /**
   * Adds the measurement signal of an anti-surge controller: a dashed line from the compressor it protects (surge
   * margin from flow and pressures) to the controller bubble on the recycle valve.
   *
   * @param area area
   * @param bubble controller bubble
   * @param controller anti-surge controller
   */
  private void addSurgeSignal(Area area, Node bubble, neqsim.process.controllerdevice.AntiSurgeController controller) {
    Object compressor;
    try {
      compressor = controller.getCompressor();
    } catch (RuntimeException ex) {
      return;
    }
    if (compressor == null) {
      return;
    }
    for (Node other : area.nodes) {
      if (other.unit == compressor && !other.instrument && other.kind == Kind.EQUIPMENT) {
        Link measured = new Link(other, bubble, null, null, null, false, false);
        measured.signal = true;
        measured.fromPort = port(other, "N", "E");
        measured.fixedFromPort = true;
        measured.toPort = "W";
        measured.fixedToPort = true;
        area.links.add(measured);
        return;
      }
    }
  }

  /**
   * Adds an instrument bubble for every controller attached to drawn equipment (for example the level controller of a
   * level control valve), with a dashed signal line to the controlled unit. The letters follow ISA 5.1 / ISO 14617-6
   * practice: measured variable (L, P, T, F, A) followed by IC.
   *
   * @param area area
   */
  private void addControlLoops(Area area) {
    for (Node node : new ArrayList<Node>(area.nodes)) {
      if (node.kind != Kind.EQUIPMENT || node.unit == null || node.satelliteOf != null) {
        continue;
      }
      List<neqsim.process.controllerdevice.ControllerDeviceInterface> controllers = new ArrayList<neqsim.process.controllerdevice.ControllerDeviceInterface>();
      try {
        if (node.unit.getControllers() != null) {
          controllers.addAll(node.unit.getControllers());
        }
        if (node.unit.getController() != null && !controllers.contains(node.unit.getController())) {
          controllers.add(node.unit.getController());
        }
      } catch (RuntimeException ex) {
        continue;
      }
      for (neqsim.process.controllerdevice.ControllerDeviceInterface controller : controllers) {
        String letter = "X";
        try {
          Object transmitter = controller.getTransmitter();
          String t = transmitter == null ? "" : transmitter.getClass().getSimpleName().toLowerCase(Locale.ROOT);
          letter = t.contains("level") ? "L"
              : t.contains("pressure") ? "P"
                  : t.contains("temperature") ? "T"
                      : t.contains("flow") ? "F" : t.contains("composition") || t.contains("analy") ? "A" : "X";
        } catch (RuntimeException ex) {
          letter = "X";
        }
        boolean antiSurge = controller instanceof neqsim.process.controllerdevice.AntiSurgeController;
        if (antiSurge) {
          // ISA 5.1: U = multivariable (surge margin from flow, suction and discharge pressure).
          letter = "U";
        }
        Node bubble = new Node(Kind.EQUIPMENT, node.unit, area);
        bubble.symbol = instrumentStandard == InstrumentStandard.IEC_62424 ? "pce_request_central" : "instrument";
        bubble.description = letter + "IC";
        bubble.instrument = true;
        bubble.device = controller;
        try {
          bubble.instrumentTag = controller.getName() == null ? "" : controller.getName();
        } catch (RuntimeException ex) {
          bubble.instrumentTag = "";
        }
        bubble.satelliteOf = node;
        bubble.rank = node.rank;
        addNode(area, bubble);
        Object transmitter = null;
        try {
          transmitter = controller.getTransmitter();
        } catch (RuntimeException ex) {
          transmitter = null;
        }
        for (Node other : area.nodes) {
          if (other.instrument && transmitter != null && other.device == transmitter) {
            Link measured = new Link(other, bubble, null, null, null, false, false);
            measured.signal = true;
            measured.fromPort = "E";
            measured.fixedFromPort = true;
            measured.toPort = "W";
            measured.fixedToPort = true;
            area.links.add(measured);
          }
        }
        if (antiSurge) {
          addSurgeSignal(area, bubble, (neqsim.process.controllerdevice.AntiSurgeController) controller);
        }
        Link signal = new Link(bubble, node, null, null, null, false, false);
        signal.signal = true;
        signal.fromPort = "S";
        signal.fixedFromPort = true;
        signal.toPort = port(node, "N", "W");
        signal.fixedToPort = true;
        area.links.add(signal);
      }
    }
  }

  /**
   * Draws identical parallel trains once. Junctions (mixers, splitters, manifolds) are the headers that join trains;
   * the remaining equipment falls apart into connected trains. Trains whose equipment, connections and header
   * attachments are identical (Weisfeiler-Lehman labels over symbol, class and port) are represented by the first one,
   * which is marked typical; the others and their lines are removed.
   *
   * @param area area
   */
  private void collapseTrains(Area area) {
    Set<Node> visited = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
    List<List<Node>> components = new ArrayList<List<Node>>();
    for (Node node : area.nodes) {
      if (isHeader(node) || !visited.add(node)) {
        continue;
      }
      List<Node> members = new ArrayList<Node>();
      List<Node> queue = new ArrayList<Node>();
      queue.add(node);
      boolean connectedToHeader = false;
      for (int q = 0; q < queue.size(); q++) {
        Node n = queue.get(q);
        members.add(n);
        for (Link link : area.links) {
          Node other = link.from == n ? link.to : link.to == n ? link.from : null;
          if (other == null || link.energy || link.signal) {
            continue;
          }
          if (isHeader(other)) {
            connectedToHeader = true;
          } else if (visited.add(other)) {
            queue.add(other);
          }
        }
      }
      if (connectedToHeader) {
        components.add(members);
      }
    }
    Map<Node, String> label = new IdentityHashMap<Node, String>();
    for (Node node : area.nodes) {
      label.put(node,
          node.kind + ":" + node.symbol + ":" + (node.unit == null ? "" : node.unit.getClass().getSimpleName()));
    }
    for (int round = 0; round < 3; round++) {
      Map<Node, String> next = new IdentityHashMap<Node, String>();
      for (Node node : area.nodes) {
        List<String> neighbours = new ArrayList<String>();
        for (Link link : area.links) {
          if (link.from == node) {
            neighbours.add(">" + link.fromPort + ">" + (isHeader(link.to) ? "H" + link.to.id : label.get(link.to)));
          } else if (link.to == node) {
            neighbours.add("<" + link.toPort + "<" + (isHeader(link.from) ? "H" + link.from.id : label.get(link.from)));
          }
        }
        Collections.sort(neighbours);
        next.put(node, Integer.toHexString((label.get(node) + neighbours).hashCode()));
      }
      label = next;
    }
    Map<String, List<Integer>> bySignature = new LinkedHashMap<String, List<Integer>>();
    for (int c = 0; c < components.size(); c++) {
      int equipment = 0;
      List<String> labels = new ArrayList<String>();
      for (Node node : components.get(c)) {
        labels.add(label.get(node));
        equipment += node.kind == Kind.EQUIPMENT ? 1 : 0;
      }
      if (equipment < 2) {
        continue;
      }
      Collections.sort(labels);
      String signature = labels.toString();
      List<Integer> list = bySignature.get(signature);
      if (list == null) {
        list = new ArrayList<Integer>();
        bySignature.put(signature, list);
      }
      list.add(c);
    }
    for (List<Integer> group : bySignature.values()) {
      if (group.size() < 2) {
        continue;
      }
      List<Node> representative = components.get(group.get(0));
      Set<Node> removed = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
      for (int k = 1; k < group.size(); k++) {
        removed.addAll(components.get(group.get(k)));
      }
      for (Node node : representative) {
        node.typicalCount = group.size();
        StringBuilder names = new StringBuilder(node.name());
        for (int k = 1; k < group.size(); k++) {
          for (Node other : components.get(group.get(k))) {
            if (label.get(other).equals(label.get(node))) {
              names.append(", ").append(other.name());
              break;
            }
          }
        }
        node.typicalOf = names.toString();
      }
      for (Link link : area.links) {
        if (representative.contains(link.from) && isHeader(link.to)
            || representative.contains(link.to) && isHeader(link.from)) {
          link.multiplicity = group.size();
        }
      }
      List<Link> keep = new ArrayList<Link>();
      for (Link link : area.links) {
        if (!removed.contains(link.from) && !removed.contains(link.to)) {
          keep.add(link);
        }
      }
      area.links.clear();
      area.links.addAll(keep);
      area.nodes.removeAll(removed);
      area.typicalNotes
          .add(representative.get(0).name() + " train drawn once, typical of " + group.size() + " identical trains");
    }
  }

  /**
   * Returns whether a node is a header joining parallel trains (mixer, splitter or manifold).
   *
   * @param node node
   * @return true for headers
   */
  private static boolean isHeader(Node node) {
    return node.kind == Kind.EQUIPMENT
        && ("junction".equals(node.symbol) || "manifold".equals(node.symbol) || "subsea_manifold".equals(node.symbol));
  }

  /**
   * Adds the condenser and reboiler of distillation columns as symbols beside the column, with the overhead and bottoms
   * lines passing through them.
   *
   * @param area area
   */
  private void addColumnAuxiliaries(Area area) {
    for (Node column : new ArrayList<Node>(area.nodes)) {
      if (!(column.unit instanceof DistillationColumn)) {
        continue;
      }
      DistillationColumn dc = (DistillationColumn) column.unit;
      boolean condenser;
      boolean reboiler;
      ProcessEquipmentInterface condenserUnit;
      ProcessEquipmentInterface reboilerUnit;
      try {
        condenser = dc.hasCondenser();
        reboiler = dc.hasReboiler();
        condenserUnit = condenser ? dc.getCondenser() : null;
        reboilerUnit = reboiler ? dc.getReboiler() : null;
      } catch (RuntimeException ex) {
        continue;
      }
      if (condenserUnit != null) {
        Node c = satellite(area, column, condenserUnit, "heater_cooler", "Condenser");
        StreamInterface gas = null;
        try {
          gas = dc.getGasOutStream();
        } catch (RuntimeException ex) {
          gas = null;
        }
        rewireSatellite(area, column, c, gas, true);
      }
      if (reboilerUnit != null) {
        Node r = satellite(area, column, reboilerUnit, "reboiler", "Reboiler");
        StreamInterface liquid = null;
        try {
          liquid = dc.getLiquidOutStream();
        } catch (RuntimeException ex) {
          liquid = null;
        }
        rewireSatellite(area, column, r, liquid, false);
      }
    }
  }

  /**
   * Creates a satellite node beside a column.
   *
   * @param area area
   * @param column column node
   * @param unit condenser or reboiler unit
   * @param symbol symbol key
   * @param description description
   * @return satellite node
   */
  private Node satellite(Area area, Node column, ProcessEquipmentInterface unit, String symbol, String description) {
    Node node = new Node(Kind.EQUIPMENT, unit, area);
    node.symbol = symbol;
    node.description = description;
    node.satelliteOf = column;
    applyNaming(node);
    node.rank = column.rank;
    node.band = column.band;
    addNode(area, node);
    return node;
  }

  /**
   * Routes the overhead (or bottoms) product of a column through its condenser (or reboiler) and draws the reflux (or
   * vapour return) line back into the column.
   *
   * @param area area
   * @param column column node
   * @param aux condenser or reboiler node
   * @param product overhead or bottoms stream of the column
   * @param top true for the condenser
   */
  private void rewireSatellite(Area area, Node column, Node aux, StreamInterface product, boolean top) {
    for (Link link : area.links) {
      if (link.from == column && link.sourceStream != null && link.sourceStream == product) {
        link.from = aux;
        link.fromPort = "E";
        link.fixedFromPort = true;
      }
    }
    Link toAux = new Link(column, aux, null, null, null, false, false);
    toAux.fromPort = top ? "N" : "S";
    toAux.fixedFromPort = true;
    toAux.toPort = "W";
    toAux.fixedToPort = true;
    toAux.internal = true;
    area.links.add(toAux);
    Link back = new Link(aux, column, null, null, null, false, false);
    back.fromPort = top ? "S" : "N";
    back.fixedFromPort = true;
    back.toPort = top ? "EU" : "EL";
    back.fixedToPort = true;
    back.internal = true;
    area.links.add(back);
  }

  /**
   * Replaces process modules by the unit operations inside them, so the module is drawn as equipment.
   *
   * @param area area
   * @return process system to draw (the original or a flattened copy)
   */
  private ProcessSystem expandedSystem(Area area) {
    boolean hasModule = false;
    for (ProcessEquipmentInterface unit : area.system.getUnitOperations()) {
      if (unit instanceof neqsim.process.processmodel.ProcessModuleBaseClass) {
        hasModule = true;
      }
    }
    if (!expandModules || !hasModule) {
      return area.system;
    }
    ProcessSystem flat = new ProcessSystem(area.system.getName());
    try {
      for (ProcessEquipmentInterface unit : area.system.getUnitOperations()) {
        if (unit instanceof neqsim.process.processmodel.ProcessModuleBaseClass) {
          ProcessSystem inner = ((neqsim.process.processmodel.ProcessModuleBaseClass) unit).getOperations();
          for (ProcessEquipmentInterface innerUnit : inner.getUnitOperations()) {
            flat.add(innerUnit);
          }
        } else {
          flat.add(unit);
        }
      }
    } catch (RuntimeException ex) {
      warnings.add("Process modules of " + area.name + " could not be expanded: " + ex.getMessage());
      return area.system;
    }
    return flat;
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
    if ("compressor".equals(s) || "expander".equals(s) || "turbo_expander_compressor".equals(s) || "scrubber".equals(s)
        || "gas_turbine".equals(s) || "flare".equals(s) || "air_cooler".equals(s)) {
      return Band.GAS;
    }
    if ("junction".equals(s)) {
      List<StreamInterface> streams = safeStreams(node.unit, true);
      streams.addAll(safeStreams(node.unit, false));
      for (StreamInterface stream : streams) {
        Phase p = phase(stream);
        if (p == Phase.GAS) {
          return Band.GAS;
        }
        if (p == Phase.WATER) {
          return Band.WATER;
        }
      }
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
    if (s.contains("valve") || "orifice".equals(s) || "injection_point".equals(s)) {
      if (in == Phase.UNKNOWN) {
        return null;
      }
      return in == Phase.GAS ? Band.GAS : in == Phase.WATER ? Band.WATER : Band.OIL;
    }
    if (in == Phase.WATER) {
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
    List<Node> isolated = new ArrayList<Node>();
    for (Node node : area.nodes) {
      if (node.isTerminal() && node.kind != Kind.OFFPAGE_IN && node.kind != Kind.OFFPAGE_OUT) {
        boolean linked = false;
        for (Link link : area.links) {
          linked |= link.from == node || link.to == node;
        }
        if (!linked) {
          isolated.add(node);
        }
      }
    }
    for (Node node : isolated) {
      area.nodes.remove(node);
      area.isolatedStreams.add(node.stream != null && node.stream.getName() != null ? node.stream.getName() : "stream");
    }
    for (Node node : area.nodes) {
      node.w = size(node)[0];
      node.h = size(node)[1];
    }
    if (area.nodes.isEmpty()) {
      // only boundary streams without a line, nothing to draw: no sheet, the overview block names the streams
      return;
    }
    Map<String, List<Node>> sectionNodes = sections(area);
    for (Map.Entry<String, List<Node>> entry : sectionNodes.entrySet()) {
      List<int[]> windows = rankWindows(area, entry.getValue());
      Map<Integer, Sheet> byRank = new HashMap<Integer, Sheet>();
      for (int[] window : windows) {
        Sheet sheet = new Sheet(area, window[0], window[1], area.sheets.size());
        sheet.section = entry.getKey();
        area.sheets.add(sheet);
        for (int r = window[0]; r <= window[1]; r++) {
          byRank.put(r, sheet);
        }
      }
      for (Node node : entry.getValue()) {
        node.sheet = byRank.get(node.rank);
      }
    }
    if (area.sheets.isEmpty()) {
      area.sheets.add(new Sheet(area, 0, 0, 0));
    }
    for (Node node : area.nodes) {
      if (node.sheet == null && node.satelliteOf != null) {
        node.sheet = node.satelliteOf.sheet;
      }
    }
    for (Node node : area.nodes) {
      if (node.sheet == null) {
        node.sheet = area.sheets.get(0);
      }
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
    // Lines between sheets, and recycles spanning many columns, end in connector pairs.
    for (Link link : new ArrayList<Link>(area.links)) {
      boolean cut = link.from.sheet != link.to.sheet;
      boolean longRecycle = !cut && longRecycleColumns > 0 && link.recycle && !link.energy && !link.signal
          && !link.impulse && !link.internal && !link.from.isTerminal() && !link.to.isTerminal()
          && link.from.rank - link.to.rank >= longRecycleColumns;
      if (!cut && !longRecycle) {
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
      Link second = new Link(in, link.to, link.stream, link.stream, link.targetStream, false, link.energy);
      second.logical = link.logical;
      second.toPort = link.toPort;
      // The continuation of a signal or impulse line stays a signal line (dashed, no stream number).
      second.signal = link.signal;
      second.impulse = link.impulse;
      second.fixedToPort = link.fixedToPort;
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
   * Groups the equipment of an area into sections (system functions) that are drawn on their own sheets.
   *
   * <p>
   * A small area is one section. A larger area is split by phase band - separation and liquids, gas, produced water -
   * unless the user assigned sections with {@link #setSection(String, String)}. Small fragments (fewer than three
   * symbols) join the section they exchange most lines with, so a lone condensate valve stays with its scrubber.
   * Terminals are not assigned here; they follow the equipment they serve.
   * </p>
   *
   * @param area area
   * @return section name to equipment nodes, in process order
   */
  private Map<String, List<Node>> sections(Area area) {
    List<Node> equipment = new ArrayList<Node>();
    for (Node node : area.nodes) {
      if (node.kind == Kind.EQUIPMENT && node.satelliteOf == null) {
        equipment.add(node);
      }
    }
    boolean manual = false;
    for (Node node : equipment) {
      if (sectionOverrides.containsKey(node.unit.getName())) {
        manual = true;
      }
    }
    final Map<Node, String> key = new IdentityHashMap<Node, String>();
    for (Node node : equipment) {
      String section = sectionOverrides.get(node.unit.getName());
      if (section == null) {
        if (!manual && equipment.size() <= sheetLimit(area)) {
          section = "";
        } else if (node.band == Band.GAS) {
          section = "Gas";
        } else if (node.band == Band.WATER) {
          section = "Produced water";
        } else {
          section = "Separation and liquids";
        }
      }
      key.put(node, section);
    }
    // Merge fragments (connected pieces of a section with fewer than three symbols) into their main neighbour.
    for (int pass = 0; pass < 3; pass++) {
      Set<Node> done = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
      for (Node start : equipment) {
        if (done.contains(start) || sectionOverrides.containsKey(start.unit.getName())) {
          continue;
        }
        List<Node> piece = new ArrayList<Node>();
        List<Node> queue = new ArrayList<Node>();
        queue.add(start);
        done.add(start);
        for (int q = 0; q < queue.size(); q++) {
          Node n = queue.get(q);
          piece.add(n);
          for (Link link : area.links) {
            Node other = link.from == n ? link.to : link.to == n ? link.from : null;
            if (other != null && !link.energy && key.containsKey(other) && key.get(other).equals(key.get(n))
                && done.add(other)) {
              queue.add(other);
            }
          }
        }
        if (piece.size() >= 3) {
          continue;
        }
        Map<String, Integer> votes = new HashMap<String, Integer>();
        for (Node n : piece) {
          for (Link link : area.links) {
            Node other = link.from == n ? link.to : link.to == n ? link.from : null;
            if (other != null && key.containsKey(other) && !key.get(other).equals(key.get(n))) {
              Integer v = votes.get(key.get(other));
              votes.put(key.get(other), v == null ? 1 : v + 1);
            }
          }
        }
        String best = null;
        for (Map.Entry<String, Integer> vote : votes.entrySet()) {
          if (best == null || vote.getValue() > votes.get(best)) {
            best = vote.getKey();
          }
        }
        if (best != null) {
          for (Node n : piece) {
            key.put(n, best);
          }
        }
      }
    }
    final Map<String, Integer> firstRank = new HashMap<String, Integer>();
    for (Node node : equipment) {
      String k = key.get(node);
      Integer r = firstRank.get(k);
      firstRank.put(k, r == null ? node.rank : Math.min(r, node.rank));
      node.section = k;
    }
    List<String> order = new ArrayList<String>(firstRank.keySet());
    Collections.sort(order, new Comparator<String>() {
      @Override
      public int compare(String a, String b) {
        int c = Integer.compare(firstRank.get(a), firstRank.get(b));
        return c != 0 ? c : a.compareTo(b);
      }
    });
    Map<String, List<Node>> result = new LinkedHashMap<String, List<Node>>();
    for (String k : order) {
      result.put(k, new ArrayList<Node>());
    }
    for (Node node : equipment) {
      result.get(key.get(node)).add(node);
    }
    return result;
  }

  /**
   * Splits the ranks used by a group of equipment into sheet windows that fit the page and the equipment limit, cutting
   * where the fewest lines cross.
   *
   * @param area area
   * @param group equipment of one section
   * @return list of {first rank, last rank}
   */
  private List<int[]> rankWindows(Area area, List<Node> group) {
    TreeMap<Integer, double[]> perRank = new TreeMap<Integer, double[]>();
    for (Node node : group) {
      double[] v = perRank.get(node.rank);
      if (v == null) {
        v = new double[3];
        perRank.put(node.rank, v);
      }
      v[0] = Math.max(v[0], node.w + GAP_X);
      v[1] += 1;
      v[2] += node.h + GAP_Y;
    }
    List<Integer> ranks = new ArrayList<Integer>(perRank.keySet());
    double available = pageFormat.getWidth() - 2 * MARGIN - 2 * (TERMINAL_W + GAP_X) - 40;
    double availableHeight = (pageFormat.getHeight() - 2 * MARGIN - BOTTOM_STRIP - 60) * 1.4;
    List<int[]> windows = new ArrayList<int[]>();
    int start = 0;
    while (start < ranks.size()) {
      int end = start;
      double width = perRank.get(ranks.get(start))[0];
      int equipment = (int) perRank.get(ranks.get(start))[1];
      while (end + 1 < ranks.size()) {
        double[] next = perRank.get(ranks.get(end + 1));
        if (width + next[0] > available || equipment + next[1] > sheetLimit(area) || next[2] > availableHeight) {
          break;
        }
        end++;
        width += next[0];
        equipment += (int) next[1];
      }
      if (end < ranks.size() - 1 && end > start) {
        // Cut where fewest lines cross; never through a recycle loop (anti-surge, reflux) if it can be avoided.
        int best = end;
        int bestCrossings = crossings(area, ranks.get(end));
        for (int candidate = end - 1; candidate >= start + Math.max(1, (end - start) / 3); candidate--) {
          int c = crossings(area, ranks.get(candidate)) + (end - candidate) / 2;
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
      int[] previous = windows.get(windows.size() - 2);
      int lastEquipment = 0;
      int combined = 0;
      double width = 0;
      for (int i = previous[0]; i <= last[1]; i++) {
        double[] v = perRank.get(ranks.get(i));
        width += v[0];
        combined += (int) v[1];
        if (i >= last[0]) {
          lastEquipment += (int) v[1];
        }
      }
      if (lastEquipment < 3 && width <= available * 1.3 && combined <= Math.ceil(sheetLimit(area) * 1.2)) {
        previous[1] = last[1];
        windows.remove(windows.size() - 1);
      }
    }
    List<int[]> result = new ArrayList<int[]>();
    for (int[] w : windows) {
      result.add(new int[] {ranks.get(w[0]), ranks.get(w[1])});
    }
    return result;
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
      if (link.from.isTerminal() || link.to.isTerminal() || link.signal || link.impulse) {
        continue;
      }
      if (a <= rank && b > rank) {
        count += link.recycle ? 20 : 1;
      }
    }
    return count;
  }

  /**
   * Places the nodes of one sheet in columns and phase bands.
   *
   * @param sheet sheet
   */
  private void placeSheet(Sheet sheet) {
    if (sheet.nodes.isEmpty()) {
      return;
    }
    TreeSet<Integer> ranks = new TreeSet<Integer>();
    for (Node node : sheet.nodes) {
      if (node.satelliteOf == null) {
        ranks.add(node.rank);
      }
    }
    final Map<Integer, Integer> colOf = new HashMap<Integer, Integer>();
    for (Integer rank : ranks) {
      colOf.put(rank, colOf.size());
    }
    for (Node node : sheet.nodes) {
      node.col = node.satelliteOf == null ? colOf.get(node.rank) : colOf.get(node.satelliteOf.rank);
    }
    int cols = colOf.size();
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
      perColumn[node.col] += node.isTerminal() || node.satelliteOf != null ? 0 : 1;
    }
    double gapX = GAP_X * sheet.spacing;
    double availableWidth = pageFormat.getWidth() - 2 * MARGIN - 40;
    for (int attempt = 0; attempt < 6; attempt++) {
      double total = 0;
      for (int c = 0; c < cols; c++) {
        colWidth[c] = 0;
      }
      for (Node node : sheet.nodes) {
        int c = node.col;
        double stagger = perColumn[c] > 1 && !node.isTerminal() ? STAGGER : 0;
        colWidth[c] = Math.max(colWidth[c],
            Math.max(node.w, labelWidth(node)) + gapX + stagger + satelliteWidth(sheet, node));
        if ("junction".equals(node.symbol) && inlets(sheet, node) >= 3) {
          // A header collecting several lines needs room for their bends and stream numbers.
          colWidth[c] = Math.max(colWidth[c], 2 * gapX + 40);
        }
      }
      for (double w : colWidth) {
        total += w;
      }
      if (total <= availableWidth && attempt == 0 && total < availableWidth * 0.75) {
        // A short train still needs enough horizontal separation to read clearly on the printed sheet.
        double limit = availableWidth / (2.0 * cols);
        gapX = Math.max(gapX, Math.min(limit, gapX + (availableWidth * 0.75 - total) / cols));
        continue;
      }
      if (total <= availableWidth || gapX <= GAP_X * 0.5) {
        break;
      }
      gapX = Math.min(gapX, GAP_X) * 0.85;
    }
    for (Node node : sheet.nodes) {
      if (node.satelliteOf == null) {
        stacks.get(node.band.ordinal()).get(node.col).add(node);
      }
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
    PageFormat smallest = sheet.minFormat != null && sheet.minFormat.ordinal() > pageFormat.ordinal() ? sheet.minFormat
        : pageFormat;
    PageFormat format = smallest;
    for (PageFormat candidate : PageFormat.values()) {
      if (candidate.ordinal() < smallest.ordinal()) {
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
        if (node.col == c && !node.isTerminal() && node.satelliteOf == null) {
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
    liftReturnValves(sheet);
    placeSatellites(sheet);
    sheet.colLeft = new double[cols];
    sheet.colRight = new double[cols];
    x = left;
    for (int c = 0; c < cols; c++) {
      sheet.colLeft[c] = x;
      sheet.colRight[c] = x + colWidth[c];
      x += colWidth[c];
    }
    sheet.contentTop = Double.MAX_VALUE;
    sheet.contentBottom = 0;
    for (Node node : sheet.nodes) {
      sheet.contentTop = Math.min(sheet.contentTop, node.y);
      sheet.contentBottom = Math.max(sheet.contentBottom, node.y + node.h + 40);
    }
    sheet.channels.clear();
    sheet.channels.add(sheet.contentTop - 30);
    sheet.channels.add(sheet.contentBottom + 10);
    double previousBottom = Double.NaN;
    for (int b = 0; b < bandHeight.length; b++) {
      if (bandHeight[b] <= 0) {
        continue;
      }
      double top = bandCenter[b] - bandHeight[b] / 2;
      if (!Double.isNaN(previousBottom)) {
        sheet.channels.add((previousBottom + top) / 2);
      }
      previousBottom = bandCenter[b] + bandHeight[b] / 2;
    }
  }

  /**
   * Returns the number of process lines entering a node on a sheet.
   *
   * @param sheet sheet
   * @param node node
   * @return inlet count
   */
  private static int inlets(Sheet sheet, Node node) {
    int count = 0;
    for (Link link : sheet.links) {
      if (link.to == node && !link.signal && !link.energy) {
        count++;
      }
    }
    return count;
  }

  /**
   * Returns the width of the label drawn centred below a symbol, so neighbouring columns leave room for it.
   *
   * @param node node
   * @return label width, or 0 when the label is not centred below the symbol
   */
  private double labelWidth(Node node) {
    if (node.kind != Kind.EQUIPMENT || node.instrument || node.unit == null || "junction".equals(node.symbol)) {
      return 0;
    }
    double[] box = labelBox(node);
    boolean below = Math.abs(box[0] + box[2] / 2 - (node.x + node.w / 2)) < 1 && box[1] >= node.y + node.h;
    return below ? box[2] + 12 : 0;
  }

  /**
   * Returns the extra column width needed for condenser and reboiler symbols drawn beside a column.
   *
   * @param sheet sheet
   * @param node node
   * @return extra width
   */
  private static double satelliteWidth(Sheet sheet, Node node) {
    double extra = 0;
    int instruments = 0;
    for (Node other : sheet.nodes) {
      if (other.satelliteOf == node && other.instrument) {
        instruments++;
      }
    }
    extra = Math.max(0, instruments * 80 - node.w);
    for (Node other : sheet.nodes) {
      if (other.satelliteOf == node && !other.instrument) {
        extra = Math.max(extra, other.w + 50);
      }
    }
    return extra;
  }

  /**
   * Moves equipment that only feeds a return line (anti-surge and minimum-flow valves) out of the main process row,
   * above it where there is room, else below, so the main line runs straight past it.
   *
   * @param sheet sheet
   */
  private void liftReturnValves(Sheet sheet) {
    for (Node node : sheet.nodes) {
      if (node.kind != Kind.EQUIPMENT || node.instrument || node.satelliteOf != null) {
        continue;
      }
      int out = 0;
      boolean onlyReturns = true;
      for (Link link : node.area.links) {
        if (link.from == node && !link.signal && !link.energy) {
          out++;
          onlyReturns &= link.recycle;
        }
      }
      if (out == 0 || !onlyReturns) {
        continue;
      }
      boolean mainRow = false;
      for (Node other : sheet.nodes) {
        if (other != node && !other.instrument && other.col != node.col
            && Math.abs(other.y + other.h / 2 - (node.y + node.h / 2)) < 20) {
          mainRow = true;
        }
      }
      if (!mainRow) {
        continue;
      }
      double shift = node.h + gapY(node) + 20;
      for (double dy : new double[] {-shift, shift}) {
        double[] box = {node.x - 10, node.y + dy - 50, node.x + node.w + 10, node.y + dy + node.h + 40};
        boolean free = true;
        for (Node other : sheet.nodes) {
          if (other != node && other.satelliteOf != node
              && intersects(box, new double[] {other.x, other.y, other.x + other.w, other.y + other.h})) {
            free = false;
          }
        }
        if (free) {
          node.y += dy;
          break;
        }
      }
    }
  }

  /**
   * Places column condensers above-right and reboilers below-right of their column.
   *
   * @param sheet sheet
   */
  private static void placeSatellites(Sheet sheet) {
    for (Node node : sheet.nodes) {
      Node column = node.satelliteOf;
      if (column == null) {
        continue;
      }
      if (node.instrument) {
        int index = 0;
        int count = 0;
        for (Node other : sheet.nodes) {
          if (other.satelliteOf == column && other.instrument) {
            if (other == node) {
              index = count;
            }
            count++;
          }
        }
        double pitch = node.w + 46;
        node.x = column.x + column.w / 2 - node.w / 2 + (index - (count - 1) / 2.0) * pitch;
        node.y = column.y - node.h - 30;
        node.band = column.band;
        continue;
      }
      node.x = column.x + column.w + 50;
      boolean condenser = "heater_cooler".equals(node.symbol) || "air_cooler".equals(node.symbol);
      node.y = condenser ? column.y - node.h * 0.2 : column.y + column.h - node.h * 0.8;
      node.band = column.band;
    }
  }

  /**
   * Returns the vertical space reserved around a node (symbol labels need more room than terminals).
   *
   * @param node node
   * @return gap in drawing units
   */
  private double gapY(Node node) {
    double spacing = node.sheet == null ? 1.0 : node.sheet.spacing;
    if (node.kind == Kind.OFFPAGE_IN || node.kind == Kind.OFFPAGE_OUT) {
      return Math.max(30, captionBox(node)[3] + 8) * spacing;
    }
    if (node.isTerminal()) {
      return 30 * spacing;
    }
    for (Node other : node.area.nodes) {
      if (other.satelliteOf == node && other.instrument) {
        return (GAP_Y + 50) * spacing;
      }
    }
    return GAP_Y * spacing;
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
      if (!link.fixedFromPort) {
        link.fromPort = sourcePort(link);
      }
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
      int index = 0;
      for (Link link : incoming) {
        if (!link.fixedToPort) {
          link.toPort = targetPort(link, index++);
        }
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
        DistillationColumn dc = (DistillationColumn) unit;
        if (s == dc.getGasOutStream()) {
          return port(node, "N", "E");
        }
        return s == dc.getLiquidOutStream() ? port(node, "S", "E") : port(node, "E", "S");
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
    if ("membrane".equals(sym)) {
      return index == 1 ? port(node, "S", "E") : "E";
    }
    if (sym.startsWith("tank")) {
      return phase(s) == Phase.GAS ? port(node, "N", "E") : "E";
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
    if ("ejector".equals(sym)) {
      return index == 1 || index < 0 && i > 0 ? port(node, "S", "W") : "W";
    }
    if ("flare".equals(sym)) {
      return port(node, "W", "S");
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
   * Routes every process line of a sheet orthogonally through free space: each line leaves and enters its port along
   * the port direction, then follows the candidate route (via column gaps and band channels) with the fewest symbol
   * hits, overlaps with lines already routed, crossings, bends and length. Lines are routed main flow first and
   * recycles last.
   *
   * @param sheet sheet
   */
  private void routeSheet(Sheet sheet) {
    // Junctions (tees) may be left in any direction; the scoring picks the free one.
    List<double[]> obstacles = new ArrayList<double[]>();
    List<Node> owners = new ArrayList<Node>();
    for (Node node : sheet.nodes) {
      obstacles.add(new double[] {node.x - 6, node.y - 6, node.x + node.w + 6, node.y + node.h + 6});
      owners.add(node);
    }
    for (Node node : sheet.nodes) {
      double[] box = null;
      if (node.kind == Kind.EQUIPMENT && !node.instrument && !"junction".equals(node.symbol)) {
        box = labelBox(node);
      } else if (node.kind == Kind.OFFPAGE_IN || node.kind == Kind.OFFPAGE_OUT) {
        box = captionBox(node);
      }
      if (box != null) {
        obstacles.add(new double[] {box[0], box[1], box[0] + box[2], box[1] + box[3]});
        owners.add(null);
      }
    }
    List<Link> links = new ArrayList<Link>();
    for (Link link : sheet.links) {
      if (!link.internal && !link.signal && link.to.sheet == sheet) {
        links.add(link);
      }
    }
    Collections.sort(links, new Comparator<Link>() {
      @Override
      public int compare(Link a, Link b) {
        if (a.recycle != b.recycle) {
          return a.recycle ? 1 : -1;
        }
        int c = Integer.compare(a.from.col, b.from.col);
        return c != 0 ? c : Double.compare(a.from.y, b.from.y);
      }
    });
    if (sheet.reverseRouting) {
      List<Link> forward = new ArrayList<Link>();
      List<Link> recycles = new ArrayList<Link>();
      for (Link link : links) {
        (link.recycle ? recycles : forward).add(link);
      }
      Collections.reverse(forward);
      links.clear();
      links.addAll(forward);
      links.addAll(recycles);
    }
    List<double[]> routed = new ArrayList<double[]>();
    Map<Node, List<double[]>> usedSides = new IdentityHashMap<Node, List<double[]>>();
    List<Double> xs = new ArrayList<Double>();
    for (int c = 0; c < sheet.colLeft.length; c++) {
      xs.add(sheet.colLeft[c]);
    }
    if (sheet.colRight.length > 0) {
      xs.add(sheet.colRight[sheet.colRight.length - 1]);
    }
    for (Link link : links) {
      double[] p0 = portPoint(link.from, link.fromPort);
      double[] p3 = portPoint(link.to, link.toPort);
      double[][] all = {{1, 0}, {0, -1}, {0, 1}, {-1, 0}};
      List<double[]> d0s = new ArrayList<double[]>();
      List<double[]> d3s = new ArrayList<double[]>();
      if ("junction".equals(link.from.symbol)) {
        d0s.addAll(freeSides(link.from, all, usedSides));
      } else {
        d0s.add(direction(relativePort(link.from, link.fromPort)));
      }
      if ("junction".equals(link.to.symbol)) {
        d3s.addAll(freeSides(link.to, all, usedSides));
      } else {
        d3s.add(direction(relativePort(link.to, link.toPort)));
      }
      List<double[]> best = null;
      double bestScore = Double.MAX_VALUE;
      for (double[] d0 : d0s) {
        for (double[] d3 : d3s) {
          List<double[]> path = bestRoute(sheet, link, p0, d0, p3, d3, xs, obstacles, owners, routed);
          double score = routeScore(path, d0, d3, link, obstacles, owners, routed);
          if (score < bestScore) {
            bestScore = score;
            best = path;
          }
        }
      }
      link.route = best;
      if (best.size() > 1) {
        useSide(usedSides, link.from, best.get(0), best.get(1));
        useSide(usedSides, link.to, best.get(best.size() - 1), best.get(best.size() - 2));
      }
      for (int k = 0; k + 1 < best.size(); k++) {
        routed.add(new double[] {best.get(k)[0], best.get(k)[1], best.get(k + 1)[0], best.get(k + 1)[1]});
      }
    }
  }

  /**
   * Returns the sides of a junction not yet used by a routed line, so lines into and out of a tee leave on separate
   * sides instead of running on top of each other; all sides when every side is taken.
   *
   * @param junction junction node
   * @param all the four directions
   * @param usedSides directions used so far per junction
   * @return candidate directions
   */
  private static List<double[]> freeSides(Node junction, double[][] all, Map<Node, List<double[]>> usedSides) {
    List<double[]> free = new ArrayList<double[]>();
    List<double[]> used = usedSides.get(junction);
    for (double[] d : all) {
      boolean taken = false;
      if (used != null) {
        for (double[] u : used) {
          taken |= u[0] == d[0] && u[1] == d[1];
        }
      }
      if (!taken) {
        free.add(d);
      }
    }
    if (free.isEmpty()) {
      Collections.addAll(free, all);
    }
    return free;
  }

  /**
   * Records the side of a junction used by a routed line: the direction from the end point to its neighbour.
   *
   * @param usedSides directions used per junction
   * @param node line end node
   * @param end end point of the route at the node
   * @param next neighbouring route point
   */
  private static void useSide(Map<Node, List<double[]>> usedSides, Node node, double[] end, double[] next) {
    if (!"junction".equals(node.symbol)) {
      return;
    }
    double dx = next[0] - end[0];
    double dy = next[1] - end[1];
    double[] d = Math.abs(dx) >= Math.abs(dy) ? new double[] {Math.signum(dx), 0} : new double[] {0, Math.signum(dy)};
    List<double[]> list = usedSides.get(node);
    if (list == null) {
      list = new ArrayList<double[]>();
      usedSides.put(node, list);
    }
    list.add(d);
  }

  /**
   * Returns the best orthogonal route of a line for given port directions.
   *
   * @param sheet sheet
   * @param link line
   * @param p0 source port point
   * @param d0 source direction
   * @param p3 target port point
   * @param d3 target direction
   * @param xs vertical channel positions
   * @param obstacles symbol rectangles
   * @param owners obstacle owners
   * @param routed segments already routed
   * @return route from p0 to p3
   */
  private static List<double[]> bestRoute(Sheet sheet, Link link, double[] p0, double[] d0, double[] p3, double[] d3,
      List<Double> xs, List<double[]> obstacles, List<Node> owners, List<double[]> routed) {
    double jet = 18;
    double[] a = {p0[0] + d0[0] * jet, p0[1] + d0[1] * jet};
    double[] b = {p3[0] + d3[0] * jet, p3[1] + d3[1] * jet};
    List<Double> xCand = new ArrayList<Double>();
    for (double x : xs) {
      for (int k = 0; k < 5; k++) {
        xCand.add(x + (k % 2 == 0 ? 1 : -1) * ((k + 1) / 2) * 12.0);
      }
    }
    xCand.add((a[0] + b[0]) / 2);
    List<Double> yCand = new ArrayList<Double>();
    for (double y : sheet.channels) {
      for (int k = 0; k < 5; k++) {
        yCand.add(y + (k % 2 == 0 ? 1 : -1) * ((k + 1) / 2) * 12.0);
      }
    }
    yCand.add((a[1] + b[1]) / 2);
    List<List<double[]>> candidates = new ArrayList<List<double[]>>();
    candidates.add(points(a, new double[] {b[0], a[1]}, b));
    candidates.add(points(a, new double[] {a[0], b[1]}, b));
    for (double x : xCand) {
      candidates.add(points(a, new double[] {x, a[1]}, new double[] {x, b[1]}, b));
    }
    for (double y : yCand) {
      candidates.add(points(a, new double[] {a[0], y}, new double[] {b[0], y}, b));
      for (double x : xCand) {
        candidates.add(points(a, new double[] {a[0], y}, new double[] {x, y}, new double[] {x, b[1]}, b));
        candidates.add(points(a, new double[] {x, a[1]}, new double[] {x, y}, new double[] {b[0], y}, b));
      }
    }
    List<double[]> best = null;
    double bestScore = Double.MAX_VALUE;
    for (List<double[]> mid : candidates) {
      List<double[]> path = new ArrayList<double[]>();
      path.add(p0);
      path.addAll(mid);
      path.add(p3);
      path = simplify(path);
      double score = routeScore(path, d0, d3, link, obstacles, owners, routed);
      if (score < bestScore) {
        bestScore = score;
        best = path;
      }
    }
    return best;
  }

  /**
   * Returns a list of points.
   *
   * @param pts points
   * @return list
   */
  private static List<double[]> points(double[]... pts) {
    List<double[]> list = new ArrayList<double[]>();
    Collections.addAll(list, pts);
    return list;
  }

  /**
   * Removes repeated and collinear points of an orthogonal path.
   *
   * @param path path
   * @return simplified path
   */
  private static List<double[]> simplify(List<double[]> path) {
    List<double[]> out = new ArrayList<double[]>();
    for (double[] p : path) {
      if (!out.isEmpty() && Math.abs(out.get(out.size() - 1)[0] - p[0]) < 0.5
          && Math.abs(out.get(out.size() - 1)[1] - p[1]) < 0.5) {
        continue;
      }
      out.add(p);
      while (out.size() >= 3) {
        double[] u = out.get(out.size() - 3);
        double[] v = out.get(out.size() - 2);
        double[] w = out.get(out.size() - 1);
        boolean collinear = Math.abs(u[0] - v[0]) < 0.5 && Math.abs(v[0] - w[0]) < 0.5
            || Math.abs(u[1] - v[1]) < 0.5 && Math.abs(v[1] - w[1]) < 0.5;
        if (!collinear) {
          break;
        }
        out.remove(out.size() - 2);
      }
    }
    return out;
  }

  /**
   * Scores a candidate route (lower is better).
   *
   * @param path absolute points from source port to target port
   * @param d0 outward direction of the source port
   * @param d3 outward direction of the target port
   * @param link the line
   * @param obstacles symbol rectangles {x0, y0, x1, y1}
   * @param owners node of each obstacle
   * @param routed segments already routed {x0, y0, x1, y1}
   * @return score
   */
  private static double routeScore(List<double[]> path, double[] d0, double[] d3, Link link, List<double[]> obstacles,
      List<Node> owners, List<double[]> routed) {
    double score = 0;
    int n = path.size();
    for (int k = 0; k + 1 < n; k++) {
      double[] p = path.get(k);
      double[] q = path.get(k + 1);
      if (Math.abs(p[0] - q[0]) > 0.5 && Math.abs(p[1] - q[1]) > 0.5) {
        score += 100000;
      }
      score += Math.abs(p[0] - q[0]) + Math.abs(p[1] - q[1]);
      for (int o = 0; o < obstacles.size(); o++) {
        Node owner = owners.get(o);
        boolean endBox = owner != null && (owner == link.from && k == 0 || owner == link.to && k == n - 2);
        if (endBox) {
          continue;
        }
        double inside = insideLength(p, q, obstacles.get(o));
        if (inside > 0.5) {
          score += owner == null ? 2500 : owner == link.from || owner == link.to ? 6000 : 10000;
        }
      }
      for (double[] r : routed) {
        score += 300 * (overlapLength(p, q, r) > 4 ? 1 : 0) + (crosses(p, q, r) ? 40 : 0);
      }
    }
    score += 25 * (n - 2);
    // The first segment must leave the source port outward, the last must enter the target port from outside.
    double[] first = path.get(1);
    double[] start = path.get(0);
    if ((first[0] - start[0]) * d0[0] + (first[1] - start[1]) * d0[1] <= 0) {
      score += 20000;
    }
    double[] last = path.get(n - 2);
    double[] end = path.get(n - 1);
    if ((last[0] - end[0]) * d3[0] + (last[1] - end[1]) * d3[1] <= 0) {
      score += 20000;
    }
    return score;
  }

  /**
   * Returns the length of an axis-parallel segment inside a rectangle.
   *
   * @param p segment start
   * @param q segment end
   * @param r rectangle {x0, y0, x1, y1}
   * @return length inside
   */
  private static double insideLength(double[] p, double[] q, double[] r) {
    if (Math.abs(p[1] - q[1]) < 0.5) {
      if (p[1] <= r[1] || p[1] >= r[3]) {
        return 0;
      }
      double lo = Math.max(Math.min(p[0], q[0]), r[0]);
      double hi = Math.min(Math.max(p[0], q[0]), r[2]);
      return Math.max(0, hi - lo);
    }
    if (p[0] <= r[0] || p[0] >= r[2]) {
      return 0;
    }
    double lo = Math.max(Math.min(p[1], q[1]), r[1]);
    double hi = Math.min(Math.max(p[1], q[1]), r[3]);
    return Math.max(0, hi - lo);
  }

  /**
   * Returns the collinear overlap of two axis-parallel segments.
   *
   * @param p first segment start
   * @param q first segment end
   * @param r second segment {x0, y0, x1, y1}
   * @return overlap length
   */
  private static double overlapLength(double[] p, double[] q, double[] r) {
    boolean h1 = Math.abs(p[1] - q[1]) < 0.5;
    boolean h2 = Math.abs(r[1] - r[3]) < 0.5;
    if (h1 && h2 && Math.abs(p[1] - r[1]) < 4) {
      return Math.min(Math.max(p[0], q[0]), Math.max(r[0], r[2]))
          - Math.max(Math.min(p[0], q[0]), Math.min(r[0], r[2]));
    }
    boolean v1 = Math.abs(p[0] - q[0]) < 0.5;
    boolean v2 = Math.abs(r[0] - r[2]) < 0.5;
    if (v1 && v2 && Math.abs(p[0] - r[0]) < 4) {
      return Math.min(Math.max(p[1], q[1]), Math.max(r[1], r[3]))
          - Math.max(Math.min(p[1], q[1]), Math.min(r[1], r[3]));
    }
    return 0;
  }

  /**
   * Returns whether a horizontal and a vertical segment cross in their interiors.
   *
   * @param p first segment start
   * @param q first segment end
   * @param r second segment {x0, y0, x1, y1}
   * @return true if they cross
   */
  private static boolean crosses(double[] p, double[] q, double[] r) {
    boolean h1 = Math.abs(p[1] - q[1]) < 0.5;
    boolean h2 = Math.abs(r[1] - r[3]) < 0.5;
    if (h1 == h2) {
      return false;
    }
    double[] hs = h1 ? new double[] {p[0], p[1], q[0]} : new double[] {r[0], r[1], r[2]};
    double[] vs = h1 ? new double[] {r[0], r[1], r[3]} : new double[] {p[0], p[1], q[1]};
    double hx0 = Math.min(hs[0], hs[2]);
    double hx1 = Math.max(hs[0], hs[2]);
    double vy0 = Math.min(vs[1], vs[2]);
    double vy1 = Math.max(vs[1], vs[2]);
    return vs[0] > hx0 + 1 && vs[0] < hx1 - 1 && hs[1] > vy0 + 1 && hs[1] < vy1 - 1;
  }

  // ------------------------------------------------------------------------------------------ self-check

  /** Defect weights: overlapping symbols and content off the sheet are worst, crossings only count a little. */
  private static final String[] DEFECT_CODES = {"SYMBOL_OVERLAP", "OFF_SHEET", "LINE_THROUGH_SYMBOL", "LABEL_OVERLAP",
      "NUMBER_OVERLAP", "LINE_THROUGH_LABEL", "LINE_OVERLAP", "CROSSING"};

  /** Weight of each defect code in {@link #DEFECT_CODES}. */
  private static final double[] DEFECT_WEIGHTS = {100, 100, 50, 20, 15, 10, 10, 1};

  /** Penalty for each page size step above the requested format, so a larger page is only used when it pays off. */
  private static final double FORMAT_PENALTY = 30;

  /**
   * Checks a laid-out sheet and, when it has defects, lays it out again with more spacing, the other routing order and
   * a larger page, keeping the layout with the lowest defect score.
   *
   * @param sheet sheet to check and repair
   */
  private void improveSheet(Sheet sheet) {
    List<String[]> defects = checkSheet(sheet);
    double bestScore = defectScore(defects);
    sheet.repair = "";
    if (bestScore > 0) {
      double[] spacings = {1.0, 1.25, 1.25, 1.5, 1.5, 1.25, 1.5};
      boolean[] reverse = {true, false, true, false, true, false, false};
      int[] formatSteps = {0, 0, 0, 0, 0, 1, 1};
      double bestSpacing = 1.0;
      boolean bestReverse = false;
      PageFormat bestFormat = null;
      for (int k = 0; k < spacings.length && bestScore > 0; k++) {
        int ordinal = Math.min(PageFormat.values().length - 1, pageFormat.ordinal() + formatSteps[k]);
        if (formatSteps[k] > 0 && ordinal == pageFormat.ordinal()) {
          continue;
        }
        sheet.spacing = spacings[k];
        sheet.reverseRouting = reverse[k];
        sheet.minFormat = formatSteps[k] > 0 ? PageFormat.values()[ordinal] : null;
        relayout(sheet);
        List<String[]> found = checkSheet(sheet);
        double score = defectScore(found) + FORMAT_PENALTY * (sheet.format.ordinal() - pageFormat.ordinal());
        if (score < bestScore) {
          bestScore = score;
          bestSpacing = sheet.spacing;
          bestReverse = sheet.reverseRouting;
          bestFormat = sheet.minFormat;
        }
      }
      sheet.spacing = bestSpacing;
      sheet.reverseRouting = bestReverse;
      sheet.minFormat = bestFormat;
      relayout(sheet);
      defects = checkSheet(sheet);
      List<String> moves = new ArrayList<String>();
      if (bestSpacing > 1.0) {
        moves.add(String.format(Locale.ROOT, "spacing x%.2f", bestSpacing));
      }
      if (bestReverse) {
        moves.add("reverse routing order");
      }
      if (bestFormat != null) {
        moves.add("page " + sheet.format.name());
      }
      sheet.repair = joinText(moves, ", ");
    }
    sheet.defects.clear();
    for (String[] defect : defects) {
      sheet.defects.add(defect[0] + ": " + defect[1]);
    }
  }

  /**
   * Places, assigns ports and routes one sheet again with its current spacing, routing order and page format.
   *
   * @param sheet sheet
   */
  private void relayout(Sheet sheet) {
    placeSheet(sheet);
    assignPorts(sheet.area);
    routeSheet(sheet);
  }

  /**
   * Returns the weighted defect score of a list of defects.
   *
   * @param defects defects as {code, text}
   * @return score (0 = clean)
   */
  private static double defectScore(List<String[]> defects) {
    double score = 0;
    for (String[] defect : defects) {
      for (int k = 0; k < DEFECT_CODES.length; k++) {
        if (DEFECT_CODES[k].equals(defect[0])) {
          score += DEFECT_WEIGHTS[k];
        }
      }
    }
    return score;
  }

  /**
   * Checks the drawing of one sheet: symbols overlapping, labels on symbols or other labels, lines through symbols or
   * labels, lines on top of other lines, line crossings and content outside the drawing area.
   *
   * @param sheet sheet
   * @return defects as {code, text}
   */
  private List<String[]> checkSheet(Sheet sheet) {
    List<String[]> defects = new ArrayList<String[]>();
    List<Node> nodes = sheet.nodes;
    List<double[]> boxes = new ArrayList<double[]>();
    for (Node node : nodes) {
      boxes.add(new double[] {node.x + 2, node.y + 2, node.x + node.w - 2, node.y + node.h - 2});
    }
    List<Node> labelled = new ArrayList<Node>();
    List<double[]> labels = new ArrayList<double[]>();
    for (Node node : nodes) {
      double[] b = null;
      if (node.kind == Kind.EQUIPMENT && !node.instrument && !"junction".equals(node.symbol) && node.unit != null) {
        b = labelBox(node);
      } else if (node.kind == Kind.OFFPAGE_IN || node.kind == Kind.OFFPAGE_OUT) {
        b = captionBox(node);
      }
      if (b != null) {
        labelled.add(node);
        labels.add(new double[] {b[0] + 1, b[1] + 1, b[0] + b[2] - 1, b[1] + b[3] - 1});
      }
    }
    for (int i = 0; i < nodes.size(); i++) {
      for (int j = i + 1; j < nodes.size(); j++) {
        if (intersects(boxes.get(i), boxes.get(j))) {
          defects.add(new String[] {"SYMBOL_OVERLAP", nodes.get(i).name() + " / " + nodes.get(j).name()});
        }
      }
    }
    for (int i = 0; i < labels.size(); i++) {
      for (int j = 0; j < nodes.size(); j++) {
        if (nodes.get(j) != labelled.get(i) && nodes.get(j).satelliteOf != labelled.get(i)
            && intersects(labels.get(i), boxes.get(j))) {
          defects
              .add(new String[] {"LABEL_OVERLAP", "label of " + labelled.get(i).name() + " on " + nodes.get(j).name()});
        }
      }
      for (int j = i + 1; j < labels.size(); j++) {
        if (intersects(labels.get(i), labels.get(j))) {
          defects.add(
              new String[] {"LABEL_OVERLAP", "labels of " + labelled.get(i).name() + " and " + labelled.get(j).name()});
        }
      }
    }
    double right = sheet.format.getWidth() - MARGIN;
    double bottom = sheet.format.getHeight() - MARGIN - BOTTOM_STRIP;
    for (int i = 0; i < nodes.size(); i++) {
      double[] b = boxes.get(i);
      if (b[0] < MARGIN || b[1] < MARGIN || b[2] > right || b[3] > bottom) {
        defects.add(new String[] {"OFF_SHEET", nodes.get(i).name()});
      }
    }
    List<Link> lines = new ArrayList<Link>();
    for (Link link : sheet.links) {
      if (link.route != null && link.route.size() > 1) {
        lines.add(link);
      }
    }
    for (Link link : lines) {
      List<double[]> route = link.route;
      int n = route.size();
      boolean offSheet = false;
      for (double[] p : route) {
        offSheet |= p[0] < MARGIN || p[1] < MARGIN || p[0] > right || p[1] > bottom;
      }
      if (offSheet) {
        defects.add(new String[] {"OFF_SHEET", "line " + lineName(link)});
      }
      for (int j = 0; j < nodes.size(); j++) {
        Node node = nodes.get(j);
        for (int k = 0; k + 1 < n; k++) {
          boolean end = node == link.from && k == 0 || node == link.to && k == n - 2;
          if (!end && insideLength(route.get(k), route.get(k + 1), boxes.get(j)) > 2) {
            defects.add(new String[] {"LINE_THROUGH_SYMBOL", "line " + lineName(link) + " through " + node.name()});
            break;
          }
        }
      }
      for (int j = 0; j < labels.size(); j++) {
        Node owner = labelled.get(j);
        for (int k = 0; k + 1 < n; k++) {
          boolean end = owner == link.from && k == 0 || owner == link.to && k == n - 2;
          if (!end && insideLength(route.get(k), route.get(k + 1), labels.get(j)) > 2) {
            defects.add(
                new String[] {"LINE_THROUGH_LABEL", "line " + lineName(link) + " through label of " + owner.name()});
            break;
          }
        }
      }
    }
    List<Link> numbered = new ArrayList<Link>();
    List<double[]> numberBoxes = new ArrayList<double[]>();
    for (Link link : lines) {
      if (!link.energy && !link.signal && !link.internal) {
        double[] c = numberPoint(link);
        numbered.add(link);
        numberBoxes.add(new double[] {c[0] - 16, c[1] - 8, c[0] + 16, c[1] + 8});
      }
    }
    for (int i = 0; i < numberBoxes.size(); i++) {
      String name = "stream number on " + lineName(numbered.get(i));
      for (int j = i + 1; j < numberBoxes.size(); j++) {
        if (intersects(numberBoxes.get(i), numberBoxes.get(j))) {
          defects.add(new String[] {"NUMBER_OVERLAP", name + " and on " + lineName(numbered.get(j))});
        }
      }
      for (int j = 0; j < nodes.size(); j++) {
        if (intersects(numberBoxes.get(i), boxes.get(j))) {
          defects.add(new String[] {"NUMBER_OVERLAP", name + " on " + nodes.get(j).name()});
        }
      }
      for (int j = 0; j < labels.size(); j++) {
        if (intersects(numberBoxes.get(i), labels.get(j))) {
          defects.add(new String[] {"NUMBER_OVERLAP", name + " on label of " + labelled.get(j).name()});
        }
      }
    }
    for (int a = 0; a < lines.size(); a++) {
      for (int b = a + 1; b < lines.size(); b++) {
        Link la = lines.get(a);
        Link lb = lines.get(b);
        // Lines that merge before their common target or split after their common source still overlap on the
        // drawing (neqsim pfd-check reports them); only the two halves of one off-page line are exempt.
        boolean shared = la.logical == lb.logical;
        boolean overlap = false;
        boolean cross = false;
        for (int i = 0; i + 1 < la.route.size(); i++) {
          for (int j = 0; j + 1 < lb.route.size(); j++) {
            double[] r = {lb.route.get(j)[0], lb.route.get(j)[1], lb.route.get(j + 1)[0], lb.route.get(j + 1)[1]};
            overlap |= !shared && overlapLength(la.route.get(i), la.route.get(i + 1), r) > 8;
            cross |= crosses(la.route.get(i), la.route.get(i + 1), r);
          }
        }
        if (overlap) {
          defects.add(new String[] {"LINE_OVERLAP", "lines " + lineName(la) + " and " + lineName(lb)});
        }
        if (cross) {
          defects.add(new String[] {"CROSSING", "lines " + lineName(la) + " and " + lineName(lb)});
        }
      }
    }
    return defects;
  }

  /**
   * Returns the absolute centre of the stream number of a routed line (the point draw.io places it at).
   *
   * @param link routed line
   * @return {x, y}
   */
  private static double[] numberPoint(Link link) {
    List<double[]> route = link.route;
    double total = 0;
    for (int k = 0; k + 1 < route.size(); k++) {
      total += Math.abs(route.get(k)[0] - route.get(k + 1)[0]) + Math.abs(route.get(k)[1] - route.get(k + 1)[1]);
    }
    double target = (numberPosition(link) + 1) / 2 * total;
    double at = 0;
    for (int k = 0; k + 1 < route.size(); k++) {
      double[] p = route.get(k);
      double[] q = route.get(k + 1);
      double len = Math.abs(p[0] - q[0]) + Math.abs(p[1] - q[1]);
      if (at + len >= target && len > 0) {
        double f = (target - at) / len;
        return new double[] {p[0] + (q[0] - p[0]) * f, p[1] + (q[1] - p[1]) * f};
      }
      at += len;
    }
    return route.get(route.size() - 1);
  }

  /**
   * Returns whether two rectangles overlap with a positive area.
   *
   * @param a rectangle {x0, y0, x1, y1}
   * @param b rectangle {x0, y0, x1, y1}
   * @return true when they overlap
   */
  private static boolean intersects(double[] a, double[] b) {
    return a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3];
  }

  /**
   * Returns a short name of a line for defect messages.
   *
   * @param link line
   * @return "from -> to"
   */
  private static String lineName(Link link) {
    return link.from.name() + " -> " + link.to.name();
  }

  /**
   * Joins texts with a separator.
   *
   * @param parts texts
   * @param separator separator
   * @return joined text
   */
  private static String joinText(List<String> parts, String separator) {
    StringBuilder sb = new StringBuilder();
    for (String part : parts) {
      if (sb.length() > 0) {
        sb.append(separator);
      }
      sb.append(part);
    }
    return sb.toString();
  }

  /**
   * Writes the self-check result of every sheet to the quality report and adds hard defects that could not be repaired
   * to the warnings.
   */
  private void reportQuality() {
    for (Area area : areas) {
      for (Sheet sheet : area.sheets) {
        Map<String, Integer> counts = new LinkedHashMap<String, Integer>();
        for (String code : DEFECT_CODES) {
          counts.put(code, 0);
        }
        for (String defect : sheet.defects) {
          String code = defect.substring(0, defect.indexOf(':'));
          counts.put(code, counts.get(code) + 1);
        }
        StringBuilder line = new StringBuilder();
        line.append("Sheet ").append(sheet.page).append(" (").append(sheetName(sheet)).append("): ");
        List<String> found = new ArrayList<String>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
          if (entry.getValue() > 0) {
            found.add(entry.getValue() + " " + entry.getKey());
          }
        }
        line.append(found.isEmpty() ? "clean" : joinText(found, ", "));
        if (!sheet.repair.isEmpty()) {
          line.append("; repaired with ").append(sheet.repair);
        }
        if (areaLimits.containsKey(area.name)) {
          line.append("; area split at ").append(areaLimits.get(area.name)).append(" equipment per sheet");
        }
        for (String defect : sheet.defects) {
          if (!defect.startsWith("CROSSING")) {
            line.append("; ").append(defect);
          }
        }
        qualityReport.add(line.toString());
        for (String defect : sheet.defects) {
          if (defect.startsWith("SYMBOL_OVERLAP") || defect.startsWith("LINE_THROUGH_SYMBOL")
              || defect.startsWith("OFF_SHEET")) {
            warnings.add("Sheet " + sheet.page + " drawing defect - " + defect);
          }
        }
      }
    }
  }

  /**
   * Writes the layout of every process sheet as a {@code neqsim.pfd_layout.v1} spec, so the drawing can be checked with
   * {@code neqsim pfd-check} (skill neqsim-pfd-layout-review). Call after {@link #toXml()} or {@link #export}.
   *
   * @param directory output directory
   * @param stem file name stem
   * @return written files
   * @throws IOException if writing fails
   */
  public List<Path> exportLayoutSpecs(Path directory, String stem) throws IOException {
    if (areas.isEmpty() || areas.get(0).sheets.isEmpty()) {
      toXml();
    }
    Files.createDirectories(directory);
    List<Path> files = new ArrayList<Path>();
    for (Area area : areas) {
      for (Sheet sheet : area.sheets) {
        Path file = directory.resolve(stem + "-p" + String.format(Locale.ROOT, "%02d", sheet.page) + ".layout.json");
        try (OutputStream out = Files.newOutputStream(file)) {
          out.write(layoutSpec(sheet).getBytes(StandardCharsets.UTF_8));
        }
        files.add(file);
      }
    }
    return files;
  }

  /**
   * Returns whether a node only carries signal or impulse lines (an off-page connector of a signal line), so it is left
   * out of the process layout spec like the instruments it connects.
   *
   * @param node node
   * @return true when every line at the node is a signal or impulse line
   */
  private static boolean signalOnly(Node node) {
    if (!node.isTerminal()) {
      return false;
    }
    boolean any = false;
    for (Link link : node.area.links) {
      if (link.from == node || link.to == node) {
        any = true;
        if (!link.signal && !link.impulse) {
          return false;
        }
      }
    }
    return any;
  }

  /**
   * Builds the {@code neqsim.pfd_layout.v1} spec of one sheet.
   *
   * @param sheet sheet
   * @return JSON text
   */
  private String layoutSpec(Sheet sheet) {
    PageFormat f = sheet.format;
    StringBuilder sb = new StringBuilder();
    sb.append("{\"schema\": \"neqsim.pfd_layout.v1\", \"kind\": \"pfd\", \"name\": \"")
        .append(json(drawingNumber(sheet.page))).append("\", \"y_axis\": \"down\", \"flow_direction\": \"lr\",")
        .append(" \"canvas\": {\"width\": ").append(f.getWidth()).append(", \"height\": ")
        .append(f.getHeight() - BOTTOM_STRIP - MARGIN).append(", \"unit\": \"px\", \"intended_width_mm\": ")
        .append(f == PageFormat.A3 ? 420 : f == PageFormat.A2 ? 594 : 841)
        .append("}, \"title\": true, \"footer\": true, \"legend\": {\"bbox\": [").append(num(MARGIN)).append(", ")
        .append(num(f.getHeight() - MARGIN - BOTTOM_STRIP - 1)).append(", 10, 1]},")
        .append(" \"arrow_length\": 7, \"nodes\": [");
    boolean first = true;
    for (Node node : sheet.nodes) {
      if (node.instrument || signalOnly(node)) {
        continue;
      }
      if (!first) {
        sb.append(", ");
      }
      first = false;
      String kind = specKind(node);
      String tag = node.unit == null ? "" : tagOf(node);
      sb.append("{\"id\": \"").append(json(node.id)).append("\", \"kind\": \"").append(kind).append("\", \"tag\": \"")
          .append(json(tag)).append("\", \"bbox\": [").append(num(node.x)).append(", ").append(num(node.y)).append(", ")
          .append(num(node.w)).append(", ").append(num(node.h)).append("], ").append("\"style\": {\"shape\": \"")
          .append(json(node.symbol)).append("\"}, \"band\": \"").append(node.band.name().toLowerCase(Locale.ROOT))
          .append("\", \"texts\": [");
      if (node.kind == Kind.EQUIPMENT && !"junction".equals(node.symbol)) {
        double[] box = labelBox(node);
        sb.append("{\"text\": \"").append(json(tag)).append("\", \"bbox\": [").append(num(box[0])).append(", ")
            .append(num(box[1])).append(", ").append(num(box[2])).append(", ").append(num(box[3]))
            .append("], \"font_size\": 10, \"kind\": \"subtitle\"}");
      }
      sb.append("]}");
    }
    sb.append("], \"edges\": [");
    first = true;
    for (Link link : sheet.links) {
      if (link.route == null || link.energy) {
        continue;
      }
      if (!first) {
        sb.append(", ");
      }
      first = false;
      sb.append("{\"id\": \"l").append(link.number).append("-").append(json(link.from.id)).append("\", \"from\": \"")
          .append(json(link.from.id)).append("\", \"to\": \"").append(json(link.to.id))
          .append("\", \"arrow_end\": true, \"fluid\": \"").append(fluidName(phase(link.stream)))
          .append("\", \"stream\": \"").append(link.number).append("\", \"role\": \"")
          .append(link.recycle ? "recycle" : "").append("\", \"points\": [");
      for (int k = 0; k < link.route.size(); k++) {
        sb.append(k > 0 ? ", " : "").append("[").append(num(link.route.get(k)[0])).append(", ")
            .append(num(link.route.get(k)[1])).append("]");
      }
      sb.append("]}");
    }
    sb.append("], \"labels\": [], \"junctions\": [], \"waivers\": []}");
    return sb.toString();
  }

  /**
   * Returns the layout-checker kind of a node.
   *
   * @param node node
   * @return kind
   */
  private static String specKind(Node node) {
    if (node.kind == Kind.FEED || node.kind == Kind.PRODUCT) {
      return "boundary";
    }
    if (node.kind == Kind.OFFPAGE_IN || node.kind == Kind.OFFPAGE_OUT) {
      return "offpage";
    }
    String s = node.symbol;
    if ("junction".equals(s)) {
      return "junction";
    }
    if ("instrument".equals(s)) {
      return "node";
    }
    if (s.startsWith("column")) {
      return "column";
    }
    if (s.startsWith("vessel") || s.startsWith("separator") || "scrubber".equals(s)) {
      return "vessel";
    }
    if (s.startsWith("pump")) {
      return "pump";
    }
    if ("compressor".equals(s)) {
      return "compressor";
    }
    if ("expander".equals(s) || s.contains("turbine")) {
      return "expander";
    }
    if (s.contains("valve") || "orifice".equals(s) || "rupture_disk".equals(s)) {
      return "valve";
    }
    if (s.contains("heat") || s.contains("cooler") || "reboiler".equals(s) || "multistream_hx".equals(s)) {
      return "hx";
    }
    if (s.startsWith("tank")) {
      return "tank";
    }
    if (s.startsWith("reactor") || "furnace".equals(s) || "fired_heater".equals(s)) {
      return "reactor";
    }
    return "equipment";
  }

  /**
   * Returns the fluid name of a phase for the layout spec.
   *
   * @param phase phase
   * @return fluid name
   */
  private static String fluidName(Phase phase) {
    switch (phase) {
    case GAS:
      return "gas";
    case WATER:
      return "water";
    case LIQUID:
      return "oil";
    default:
      return "mixed";
    }
  }

  /**
   * Escapes text for JSON strings.
   *
   * @param text text
   * @return escaped text
   */
  private static String json(String text) {
    if (text == null) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    for (char c : text.toCharArray()) {
      if (c == '"' || c == '\\') {
        sb.append('\\').append(c);
      } else if (c < 0x20) {
        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
      } else {
        sb.append(c);
      }
    }
    return sb.toString();
  }

  /**
   * Returns the box of the caption written above an off-page connector ("From ..." / "To ...").
   *
   * @param node off-page connector
   * @return {x, y, w, h}
   */
  private double[] captionBox(Node node) {
    double width = node.w + 30;
    int lines = Math.max(1, (int) Math.ceil(caption(node).length() * 4.4 / (width - 6)));
    double height = lines * 10 + 4;
    return new double[] {node.x - 15, node.y - height - 2, width, height};
  }

  /**
   * Returns the caption of an off-page connector: the area (when another area), the unit at the other end and the
   * stream, without repeating the unit name when the stream is named after it. The sheet is identified by the drawing
   * number in the connector.
   *
   * @param node off-page connector
   * @return caption text
   */
  private String caption(Node node) {
    String prefix = node.kind == Kind.OFFPAGE_OUT ? "To " : "From ";
    String destination = destination(node);
    String area = "";
    String end = destination;
    int slash = destination.lastIndexOf(" / ");
    if (slash >= 0) {
      area = destination.substring(0, slash + 3);
      end = destination.substring(slash + 3);
    }
    String stream = streamName(node.stream, producerOf(node));
    if (stream.isEmpty() || stream.equalsIgnoreCase(end)) {
      return prefix + area + end;
    }
    if (node.kind == Kind.OFFPAGE_IN && stream.toLowerCase(Locale.ROOT).startsWith(end.toLowerCase(Locale.ROOT))) {
      return prefix + area + stream;
    }
    return prefix + area + end + ": " + stream;
  }

  /**
   * Returns the tag written on an equipment symbol: the user's tag, else the tag at the start of the unit name, else
   * the unit name; a column reboiler or condenser with the generic NeqSim name is named after its column.
   *
   * @param node equipment node
   * @return tag text
   */
  private String tagOf(Node node) {
    String name = node.unit.getName();
    String explicit = lookup(tags, node);
    if (explicit != null) {
      return explicit;
    }
    if (node.satelliteOf != null && !node.instrument && name != null
        && name.trim().matches("(?i)(reboiler|condenser)")) {
      return node.satelliteOf.name() + " " + name.trim().toLowerCase(Locale.ROOT);
    }
    String[] parsed = parseName(name);
    return parsed == null ? name : parsed[0];
  }

  /**
   * Looks up a per-unit setting. A column reboiler or condenser is found under its own unit name or under the name of
   * its column followed by {@code reboiler} or {@code condenser}.
   *
   * @param map settings by unit name
   * @param node equipment node
   * @return the setting or null
   */
  private static String lookup(Map<String, String> map, Node node) {
    if (node.unit == null) {
      return null;
    }
    String name = node.unit.getName();
    if (node.satelliteOf != null && name != null) {
      String key = node.satelliteOf.name() + " " + name.trim().toLowerCase(Locale.ROOT);
      if (map.containsKey(key)) {
        return map.get(key);
      }
    }
    return map.get(name);
  }

  /**
   * Splits a unit name that starts with an equipment tag into the tag and the rest of the name.
   *
   * @param name unit name
   * @return {tag, rest (may be empty)} or null when the name does not start with a tag or the option is off
   */
  private String[] parseName(String name) {
    if (!tagFromUnitName || name == null) {
      return null;
    }
    java.util.regex.Matcher m = NAME_TAG.matcher(name.trim());
    if (!m.matches()) {
      return null;
    }
    return new String[] {m.group(1), m.group(2) == null ? "" : m.group(2).trim()};
  }

  /**
   * Sets the service text and the utility of a node from the user's settings and the unit name.
   *
   * @param node equipment node
   */
  private void applyNaming(Node node) {
    String service = lookup(services, node);
    if (service == null && node.unit != null) {
      String[] parsed = parseName(node.unit.getName());
      if (parsed != null && !parsed[1].isEmpty()) {
        service = parsed[1];
      }
    }
    if (service != null && !service.isEmpty()) {
      node.description = service;
      node.serviceSet = true;
    }
    String medium = lookup(utilities, node);
    node.utility = medium == null || medium.trim().isEmpty() ? null : medium.trim();
  }

  /**
   * Breaks a long service text into label lines of about 26 characters at spaces, so a long name does not widen the
   * column of the symbol.
   *
   * @param text service text
   * @return one or more lines
   */
  private static List<String> serviceLines(String text) {
    List<String> lines = new ArrayList<String>();
    String rest = text == null ? "" : text.trim();
    while (rest.length() > 26) {
      int cut = rest.lastIndexOf(' ', 26);
      if (cut < 8) {
        cut = rest.indexOf(' ', 26);
      }
      if (cut < 0) {
        break;
      }
      lines.add(rest.substring(0, cut));
      rest = rest.substring(cut + 1).trim();
    }
    lines.add(rest);
    return lines;
  }

  /**
   * Returns the key data line of an equipment label: duty or power, then the utility medium.
   *
   * @param node equipment node
   * @return data text or empty
   */
  private String dataLine(Node node) {
    String data = equipmentData(node.unit);
    if (node.utility == null) {
      return data;
    }
    return data.isEmpty() ? node.utility : data + ", " + node.utility;
  }

  /**
   * Returns the side of a symbol where the utility supply and return lines are drawn: the top, or the bottom when a
   * process line uses the top.
   *
   * @param node equipment node
   * @return {@code N} or {@code S}
   */
  private static String utilitySide(Node node) {
    for (Link link : node.area.links) {
      if (link.from == node && link.fromPort.startsWith("N") || link.to == node && link.toPort.startsWith("N")) {
        return "S";
      }
    }
    return "N";
  }

  /**
   * Returns whether the utility lines of a node are drawn below the symbol, pushing the label down.
   *
   * @param node equipment node
   * @return true if the utility is drawn at the bottom
   */
  private static boolean utilityBelow(Node node) {
    return node.utility != null && !node.instrument && !node.symbol.startsWith("column")
        && "S".equals(utilitySide(node));
  }

  /**
   * Returns the approximate bounding box of an equipment label, matching the label position used in the drawing.
   *
   * @param node equipment node
   * @return {x, y, w, h}
   */
  private double[] labelBox(Node node) {
    String tag = tagOf(node);
    String data = dataLine(node);
    List<String> service = serviceLines(node.description);
    int lines = 1 + (labelHasDescription(node, tag) ? service.size() : 0) + (data.isEmpty() ? 0 : 1)
        + (node.typicalCount > 1 ? 1 : 0);
    double width = 0;
    width = Math.max(width, tag.length() * 6.0);
    for (String line : service) {
      width = Math.max(width, line.length() * 5.5);
    }
    width = Math.max(width, data.length() * 5.5);
    double height = lines * 12.5;
    if ("flare".equals(node.symbol) || node.symbol.startsWith("column") || "riser".equals(node.symbol)) {
      return new double[] {node.x + node.w + 2, node.y - height - 2, width, height};
    }
    if (bottomOutlet(node)) {
      return new double[] {node.x - width - 2, node.y - height - 2, width, height};
    }
    if (bottomInlet(node)) {
      return new double[] {node.x - width - 6, node.y + node.h / 2 - height / 2, width, height};
    }
    return new double[] {node.x + node.w / 2 - width / 2,
        node.y + node.h + 2 + (utilityBelow(node) ? UTILITY_LENGTH + 4 : 0), width, height};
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
    String sheetTitle = sheetName(sheet);
    frame(sb, f, "p" + sheet.page);
    Set<String> symbolsUsed = new LinkedHashSet<String>();
    boolean energyUsed = false;
    boolean offpageUsed = false;
    boolean recycleUsed = false;
    boolean signalUsed = false;
    for (Node node : sheet.nodes) {
      writeNode(sb, node);
      if (node.kind == Kind.EQUIPMENT) {
        symbolsUsed.add(node.symbol);
      } else if (node.kind == Kind.OFFPAGE_IN || node.kind == Kind.OFFPAGE_OUT) {
        offpageUsed = true;
      }
    }
    for (Link link : sheet.links) {
      recycleUsed |= link.recycle;
      energyUsed |= link.energy;
      signalUsed |= link.signal;
      writeLink(sb, link);
    }
    List<String> notes = new ArrayList<String>();
    notes.add("Pressures absolute (bara), temperatures in deg C, flows in kg/h."
        + (includeStreamTables ? " Stream numbers refer to the stream data sheet." : ""));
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
    if (sheet.indexInArea == 0) {
      for (String typical : sheet.area.typicalNotes) {
        notes.add(typical + "; stream data are for the train drawn.");
      }
      if (!sheet.area.isolatedStreams.isEmpty()) {
        notes.add("Boundary streams that no line connects to in the model are not drawn: "
            + joinLimited(sheet.area.isolatedStreams, 6) + ".");
      }
    }
    if (recycleUsed) {
      notes.add("Return lines (recycles) are routed outside the main flow.");
    }
    if (signalUsed) {
      notes.add("Instrument bubbles show the controllers of the NeqSim model (dashed: signal line).");
    }
    notes.add("Utilities, drivers, instruments and control not modelled are not shown.");
    bottomStrip(sb, f, "p" + sheet.page, sheetTitle, sheet.page, totalPages, symbolsUsed, energyUsed, offpageUsed,
        notes);
    closeModel(sb);
    return sb.toString();
  }

  /**
   * Returns the title of a sheet: area, section and sheet number within the section.
   *
   * @param sheet sheet
   * @return title
   */
  private static String sheetName(Sheet sheet) {
    int count = 0;
    int index = 0;
    for (Sheet other : sheet.area.sheets) {
      if (other.section.equals(sheet.section)) {
        count++;
        if (other == sheet) {
          index = count;
        }
      }
    }
    String name = sheet.area.name + (sheet.section.isEmpty() ? "" : " - " + sheet.section);
    return count > 1 ? name + " (" + index + " of " + count + ")" : name;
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
        String caption = caption(node);
        double[] cap = captionBox(node);
        vertex(sb, node.id + "-cap", html(caption), "text;html=1;whiteSpace=wrap;align=center;verticalAlign=bottom;"
            + "fontSize=8;fontColor=#000000;connectable=0;", cap[0], cap[1], cap[2], cap[3], "1");
      }
      String style = library.get(node.symbol).getStyle() + stroke + "strokeWidth=" + SYMBOL_LINE
          + ";html=1;whiteSpace=wrap;overflow=hidden;align=center;verticalAlign=middle;fontSize=9;spacingLeft="
          + (node.kind == Kind.OFFPAGE_IN || node.kind == Kind.OFFPAGE_OUT ? 10 : 2) + ";spacingRight=12;";
      vertex(sb, node.id, text, style, node.x, node.y, node.w, node.h, "1");
      return;
    }
    String tag = tagOf(node);
    if (node.instrument) {
      String style = library.get(node.symbol).getStyle() + stroke + "strokeWidth=1;html=1;fontSize=8;"
          + "align=center;verticalAlign=middle;whiteSpace=wrap;overflow=visible;";
      String loop = node.instrumentTag.replaceAll("^[A-Za-z]+[-_ ]?", "");
      boolean numbered = !loop.isEmpty() && loop.matches("[0-9A-Za-z_-]{1,8}") && loop.matches(".*\\d.*");
      String text = "<b>" + html(node.description) + "</b>" + (numbered ? "<br>" + html(loop) : "");
      if (!numbered && !node.instrumentTag.isEmpty() && !"interlock".equals(node.symbol)) {
        style += "labelPosition=right;verticalLabelPosition=middle;align=left;spacingLeft=2;";
        text = "<b>" + html(node.description) + "</b> " + html(node.instrumentTag);
      } else if ("interlock".equals(node.symbol)) {
        style += "labelPosition=right;verticalLabelPosition=middle;align=left;spacingLeft=4;";
        text = "<b>" + html(node.description) + "</b><br>" + html(node.instrumentTag);
      } else {
        style += "fontSize=7;";
      }
      sb.append("        <object id=\"").append(xml(node.id)).append("\" label=\"").append(xml(text))
          .append("\" instrument=\"").append(xml(node.description)).append("\" tag=\"").append(xml(node.instrumentTag))
          .append("\" neqsimClass=\"").append(xml(node.device == null ? "" : node.device.getClass().getName()))
          .append("\">\n").append("          <mxCell style=\"").append(xml(style))
          .append("\" vertex=\"1\" parent=\"1\">\n").append("            <mxGeometry x=\"").append(num(node.x))
          .append("\" y=\"").append(num(node.y)).append("\" width=\"").append(num(node.w)).append("\" height=\"")
          .append(num(node.h)).append("\" as=\"geometry\" />\n          </mxCell>\n        </object>\n");
      return;
    }
    StringBuilder label = new StringBuilder();
    if (!"junction".equals(node.symbol)) {
      label.append("<b>").append(html(tag)).append("</b>");
      if (labelHasDescription(node, tag)) {
        for (String line : serviceLines(node.description)) {
          label.append("<br>").append(html(line));
        }
      }
      String data = dataLine(node);
      if (!data.isEmpty()) {
        label.append("<br>").append(html(data));
      }
      if (node.typicalCount > 1) {
        label.append("<br><i>typical of ").append(node.typicalCount).append("</i>");
      }
    }
    String labelPos;
    if ("junction".equals(node.symbol)) {
      labelPos = "labelPosition=center;verticalLabelPosition=top;align=center;verticalAlign=bottom;fontSize=8;";
    } else if ("flare".equals(node.symbol) || node.symbol.startsWith("column") || "riser".equals(node.symbol)) {
      labelPos = "labelPosition=right;verticalLabelPosition=top;align=left;verticalAlign=bottom;spacingLeft=2;";
    } else if (bottomInlet(node)) {
      labelPos = "labelPosition=left;verticalLabelPosition=middle;align=right;verticalAlign=middle;spacingRight=6;";
    } else if (bottomOutlet(node)) {
      labelPos = "labelPosition=left;verticalLabelPosition=top;align=right;verticalAlign=bottom;spacingRight=2;";
    } else {
      labelPos = "labelPosition=center;verticalLabelPosition=bottom;align=center;verticalAlign=top;"
          + (utilityBelow(node) ? "spacingTop=" + num(UTILITY_LENGTH + 4) + ";" : "");
    }
    String style = library.get(node.symbol).getStyle() + stroke + "strokeWidth=" + SYMBOL_LINE + ";html=1;fontSize=10;"
        + labelPos;
    writeObject(sb, node, label.toString(), style);
    if (node.utility != null && !"junction".equals(node.symbol) && !node.symbol.startsWith("column")) {
      writeUtility(sb, node);
    }
  }

  /**
   * Draws the heating or cooling medium of an exchanger as a dashed supply line into the symbol and a dashed return
   * line out of it, each with the medium name, on the side of the symbol that carries no process line.
   *
   * @param sb output
   * @param node equipment node with a utility
   */
  private void writeUtility(StringBuilder sb, Node node) {
    boolean top = "N".equals(utilitySide(node));
    double xs = node.x + 0.25 * node.w;
    double xr = node.x + 0.75 * node.w;
    double edge = top ? node.y : node.y + node.h;
    double far = top ? node.y - UTILITY_LENGTH : node.y + node.h + UTILITY_LENGTH;
    utilityLine(sb, node.id + "-usup", xs, far, xs, edge);
    utilityLine(sb, node.id + "-uret", xr, edge, xr, far);
    double ty = (top ? node.y - UTILITY_LENGTH : node.y + node.h) + (UTILITY_LENGTH - 12) / 2;
    vertex(sb, node.id + "-utsup", html(node.utility + " supply"),
        "text;html=1;whiteSpace=nowrap;align=right;verticalAlign=middle;fontSize=8;fontColor=#000000;connectable=0;"
            + "strokeColor=none;fillColor=none;",
        xs - 84, ty, 80, 12, "1");
    vertex(sb, node.id + "-utret", html(node.utility + " return"),
        "text;html=1;whiteSpace=nowrap;align=left;verticalAlign=middle;fontSize=8;fontColor=#000000;connectable=0;"
            + "strokeColor=none;fillColor=none;",
        xr + 4, ty, 80, 12, "1");
  }

  /**
   * Writes one dashed utility line with an arrowhead that is not connected to a symbol.
   *
   * @param sb output
   * @param id cell id
   * @param x1 start x
   * @param y1 start y
   * @param x2 end x (arrowhead)
   * @param y2 end y (arrowhead)
   */
  private static void utilityLine(StringBuilder sb, String id, double x1, double y1, double x2, double y2) {
    sb.append("        <mxCell id=\"").append(xml(id))
        .append("\" value=\"\" style=\"endArrow=block;endFill=1;endSize=6;")
        .append("dashed=1;dashPattern=6 4;strokeColor=#000000;strokeWidth=").append(UTILITY_LINE)
        .append(";html=1;\" edge=\"1\" parent=\"1\">\n          <mxGeometry relative=\"1\" as=\"geometry\">\n")
        .append("            <mxPoint x=\"").append(num(x1)).append("\" y=\"").append(num(y1))
        .append("\" as=\"sourcePoint\" />\n            <mxPoint x=\"").append(num(x2)).append("\" y=\"").append(num(y2))
        .append("\" as=\"targetPoint\" />\n          </mxGeometry>\n        </mxCell>\n");
  }

  /**
   * Writes an equipment cell wrapped in a draw.io {@code <object>} that carries the NeqSim class, DEXPI identity and
   * typical-train information as cell data (Edit Data in draw.io), so the drawing stays traceable to the model.
   *
   * @param sb output
   * @param node node
   * @param label HTML label
   * @param style cell style
   */
  private void writeObject(StringBuilder sb, Node node, String label, String style) {
    sb.append("        <object id=\"").append(xml(node.id)).append("\" label=\"").append(xml(label))
        .append("\" neqsimName=\"").append(xml(node.unit.getName())).append("\" neqsimClass=\"")
        .append(xml(node.unit.getClass().getName())).append("\" service=\"").append(xml(node.description))
        .append("\" section=\"").append(xml(node.section)).append("\"");
    String explicitTag = lookup(tags, node);
    String shownTag = explicitTag != null ? explicitTag
        : parseName(node.unit.getName()) == null ? null : parseName(node.unit.getName())[0];
    if (shownTag != null) {
      sb.append(" tag=\"").append(xml(shownTag)).append("\"");
    }
    if (node.utility != null) {
      sb.append(" utility=\"").append(xml(node.utility)).append("\"");
    }
    String dexpi = dexpiId(node.unit);
    if (dexpi != null) {
      sb.append(" dexpiId=\"").append(xml(dexpi)).append("\"");
    }
    if (node.typicalCount > 1) {
      sb.append(" typicalOf=\"").append(xml(node.typicalOf)).append("\"");
    }
    sb.append(">\n          <mxCell style=\"").append(xml(style)).append("\" vertex=\"1\" parent=\"1\">\n")
        .append("            <mxGeometry x=\"").append(num(node.x)).append("\" y=\"").append(num(node.y))
        .append("\" width=\"").append(num(node.w)).append("\" height=\"").append(num(node.h))
        .append("\" as=\"geometry\" />\n          </mxCell>\n        </object>\n");
  }

  /**
   * Returns whether the equipment label repeats the service description.
   *
   * @param node node
   * @param tag displayed tag
   * @return true if the description adds information
   */
  private boolean labelHasDescription(Node node, String tag) {
    if (lookup(tags, node) != null || node.serviceSet) {
      return true;
    }
    String lower = tag.toLowerCase(Locale.ROOT);
    for (String word : node.description.toLowerCase(Locale.ROOT).split("[ /-]+")) {
      if (word.length() > 3 && lower.contains(word)) {
        return false;
      }
    }
    return !"valve".equalsIgnoreCase(node.description);
  }

  /**
   * Returns whether a process line enters a node from below (for example a safety valve).
   *
   * @param node node
   * @return true if a bottom inlet is used
   */
  private static boolean bottomInlet(Node node) {
    for (Link link : node.area.links) {
      if (link.to == node && link.toPort.startsWith("S") && !link.signal) {
        return true;
      }
    }
    return false;
  }

  /**
   * Returns whether a node has a line leaving from its bottom.
   *
   * @param node node
   * @return true if a bottom outlet is used
   */
  private static boolean bottomOutlet(Node node) {
    for (Link link : node.area.links) {
      if (link.from == node && link.fromPort.startsWith("S") && !link.signal) {
        return true;
      }
    }
    return false;
  }

  /**
   * Returns a readable stream name; generic internal names such as {@code gasOutStream} are replaced by the name of the
   * producing equipment and the phase.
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
        || name.replaceAll("[\\s_]", "")
            .matches("(?i)(gas|liquid|oil|water|aqueous|out|outlet|mixed|split|in|inlet)?(out|in)?stream\\d*")
        || name.matches("(?i).*_s(out|in)\\d+");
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
      return "<b>"
          + html(node.partner == null || node.partner.sheet == null ? "?" : drawingNumber(node.partner.sheet.page))
          + "</b>";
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
   */
  private void writeLink(StringBuilder sb, Link link) {
    String id = link.from.id + "-" + link.to.id + "-" + link.number + "-" + (nextId++);
    String color = "#000000";
    if (colorMode == ColorMode.PHASE_COLOR && !link.energy && !link.signal) {
      color = PHASE_COLORS[Math.min(phase(link.stream).ordinal(), PHASE_COLORS.length - 1)];
    }
    StringBuilder style = new StringBuilder(
        "edgeStyle=orthogonalEdgeStyle;rounded=0;orthogonalLoop=1;jettySize=auto;" + "html=1;");
    if (link.impulse) {
      style.append("endArrow=none;strokeWidth=0.8;");
    } else if (link.signal) {
      style.append("endArrow=none;dashed=1;dashPattern=4 3;strokeWidth=").append(UTILITY_LINE).append(";");
    } else {
      style.append("endArrow=block;endFill=1;endSize=7;strokeWidth=").append(link.energy ? UTILITY_LINE : PROCESS_LINE)
          .append(";");
    }
    style.append("strokeColor=").append(color).append(";");
    if (link.energy) {
      style.append("dashed=1;dashPattern=6 4;");
    }
    style.append(portStyle(link.from, link.fromPort, "exit"));
    style.append(portStyle(link.to, link.toPort, "entry"));
    String value = link.multiplicity > 1 ? "x " + link.multiplicity : "";
    if (!value.isEmpty()) {
      style.append("labelBackgroundColor=#ffffff;fontSize=9;fontColor=#000000;");
    }
    sb.append("        <mxCell id=\"").append(xml(id)).append("\" value=\"").append(xml(value)).append("\" style=\"")
        .append(xml(style.toString())).append("\" edge=\"1\" parent=\"1\" source=\"").append(link.from.id)
        .append("\" target=\"").append(link.to.id).append("\">\n");
    sb.append("          <mxGeometry relative=\"1\" as=\"geometry\">\n");
    if (link.route != null && link.route.size() > 2) {
      sb.append("            <Array as=\"points\">\n");
      for (int k = 1; k < link.route.size() - 1; k++) {
        sb.append("              <mxPoint x=\"").append(num(link.route.get(k)[0])).append("\" y=\"")
            .append(num(link.route.get(k)[1])).append("\" />\n");
      }
      sb.append("            </Array>\n");
    }
    sb.append("          </mxGeometry>\n        </mxCell>\n");
    if (!link.energy && !link.signal && !link.internal && link.number > 0) {
      String style2 = library.get("stream_number").getStyle()
          + "strokeColor=#000000;fillColor=#ffffff;fontColor=#000000;strokeWidth=1;html=1;fontSize=9;"
          + "align=center;verticalAlign=middle;connectable=0;";
      double pos = numberPosition(link);
      sb.append("        <mxCell id=\"").append(xml(id)).append("-no\" value=\"").append(link.number)
          .append("\" style=\"").append(xml(style2)).append("\" vertex=\"1\" connectable=\"0\" parent=\"")
          .append(xml(id)).append("\">\n");
      sb.append("          <mxGeometry x=\"").append(num(pos))
          .append("\" width=\"34\" height=\"18\" relative=\"1\""
              + " as=\"geometry\">\n            <mxPoint x=\"-17\" y=\"-9\" as=\"offset\" />\n          </mxGeometry>\n"
              + "        </mxCell>\n");
    }
  }

  /**
   * Returns the relative position (-1 source to 1 target) of the stream number: the middle of the longest horizontal
   * segment of the routed line, else the middle of the line.
   *
   * @param link line
   * @return draw.io relative edge position
   */
  private static double numberPosition(Link link) {
    return numberPosition(link.route);
  }

  /**
   * Returns the relative position (-1 source to 1 target) of a label on a routed line: the middle of the longest
   * horizontal segment, else the middle of the line.
   *
   * @param route points of the line including start and end
   * @return draw.io relative edge position
   */
  private static double numberPosition(List<double[]> route) {
    if (route == null || route.size() < 2) {
      return 0;
    }
    double total = 0;
    double best = -1;
    double at = 0;
    double bestAt = 0;
    for (int k = 0; k + 1 < route.size(); k++) {
      double[] p = route.get(k);
      double[] q = route.get(k + 1);
      double len = Math.abs(p[0] - q[0]) + Math.abs(p[1] - q[1]);
      boolean horizontal = Math.abs(p[1] - q[1]) < 0.5;
      double weight = horizontal ? len * 1.5 : len;
      if (weight > best && len > 40) {
        best = weight;
        bestAt = at + len / 2;
      }
      at += len;
      total += len;
    }
    if (best < 0 || total <= 0) {
      return 0;
    }
    return Math.max(-0.95, Math.min(0.95, bestAt / total * 2 - 1));
  }

  /**
   * Returns the outward direction of a port from its relative position on the symbol.
   *
   * @param rel relative {x, y}
   * @return unit vector {dx, dy}
   */
  private static double[] direction(double[] rel) {
    if (rel[0] <= 0.001) {
      return new double[] {-1, 0};
    }
    if (rel[0] >= 0.999) {
      return new double[] {1, 0};
    }
    if (rel[1] <= 0.001) {
      return new double[] {0, -1};
    }
    if (rel[1] >= 0.999) {
      return new double[] {0, 1};
    }
    double[] d = {rel[0], 1 - rel[0], rel[1], 1 - rel[1]};
    int k = 0;
    for (int i = 1; i < 4; i++) {
      if (d[i] < d[k]) {
        k = i;
      }
    }
    return k == 0 ? new double[] {-1, 0}
        : k == 1 ? new double[] {1, 0} : k == 2 ? new double[] {0, -1} : new double[] {0, 1};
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
    return prefix + "X=" + num(rel[0]) + ";" + prefix + "Y=" + num(rel[1]) + ";" + prefix + "Dx=0;" + prefix + "Dy=0;"
        + prefix + "Perimeter=0;";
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
      if (unit instanceof neqsim.process.equipment.distillation.Reboiler) {
        double q = ((neqsim.process.equipment.distillation.Reboiler) unit).getDuty();
        return Double.isNaN(q) || q == 0.0 ? "" : "Q = " + formatMega(q);
      }
      if (unit instanceof neqsim.process.equipment.distillation.Condenser) {
        double q = ((neqsim.process.equipment.distillation.Condenser) unit).getDuty();
        return Double.isNaN(q) || q == 0.0 ? "" : "Q = " + formatMega(q);
      }
      if (unit instanceof neqsim.process.equipment.valve.SafetyReliefValve) {
        double set = ((neqsim.process.equipment.valve.SafetyReliefValve) unit).getSetPressureBar();
        return set > 0 ? String.format(Locale.ROOT, "set %.1f bar", set) : "";
      }
      if (unit instanceof neqsim.process.equipment.valve.SafetyValve) {
        double set = ((neqsim.process.equipment.valve.SafetyValve) unit).getPressureSpec();
        return set > 0 ? String.format(Locale.ROOT, "set %.1f bara", set) : "";
      }
      if (unit instanceof neqsim.process.equipment.valve.HIPPSValve) {
        double t = ((neqsim.process.equipment.valve.HIPPSValve) unit).getClosureTime();
        return t > 0 ? String.format(Locale.ROOT, "closes %.1f s", t) : "";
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

  /** Block width on the overview sheet. */
  private static final double OV_BLOCK_W = 170;

  /** Block height on the overview sheet. */
  private static final double OV_BLOCK_H = 64;

  /** Gap between block columns on the overview sheet (room for the vertical line channels). */
  private static final double OV_COL_GAP = 110;

  /** Gap between block rows on the overview sheet (room for the horizontal line channels). */
  private static final double OV_ROW_GAP = 70;

  /** Padding inside a group frame on the overview sheet. */
  private static final double OV_PAD = 18;

  /** Height of the group name strip on the overview sheet. */
  private static final double OV_HEADER = 26;

  /** Gap between group frames on the overview sheet. */
  private static final double OV_GROUP_GAP = 80;

  /** Edge of the overview sheet: the inter-area streams between two areas. */
  private static final class OverviewEdge {
    /** Index of the source area. */
    private final int from;

    /** Index of the target area. */
    private final int to;

    /** Numbers of the streams carried, as on the process flow sheets. */
    private final List<Integer> numbers = new ArrayList<Integer>();

    /** Text of a declared hand-off line, empty for a line found from the topology. */
    private String label = "";

    /** Exit side of the source block: R, L, T or B. */
    private char exitSide = 'R';

    /** Entry side of the target block: R, L, T or B. */
    private char entrySide = 'L';

    /** Exit position along the side, 0 to 1. */
    private double exitFrac = 0.5;

    /** Entry position along the side, 0 to 1. */
    private double entryFrac = 0.5;

    /**
     * Creates an edge.
     *
     * @param from source area index
     * @param to target area index
     */
    OverviewEdge(int from, int to) {
      this.from = from;
      this.to = to;
    }
  }

  /**
   * Writes the block-flow overview sheet of a process model: one block per process area, arranged in flow order in
   * columns, platforms (see {@link #setAreaGroup(String, String)}) in dashed frames, inter-area lines routed through
   * the channels between the blocks and carrying the stream numbers of the process flow sheets. The sheet size grows
   * (A3, A2, A1) with the number of blocks.
   *
   * @param totalPages total pages
   * @return mxGraphModel XML
   */
  private String overviewPage(int totalPages) {
    int n = areas.size();
    Map<Long, OverviewEdge> pairs = new LinkedHashMap<Long, OverviewEdge>();
    for (int i = 0; i < n; i++) {
      for (Node node : areas.get(i).nodes) {
        if (node.kind != Kind.OFFPAGE_OUT || node.partner == null || node.partner.area == areas.get(i)) {
          continue;
        }
        int j = areas.indexOf(node.partner.area);
        if (j < 0) {
          continue;
        }
        Long key = Long.valueOf(i * (long) n + j);
        OverviewEdge edge = pairs.get(key);
        if (edge == null) {
          edge = new OverviewEdge(i, j);
          pairs.put(key, edge);
        }
        int number = streamNumberInto(node);
        if (number > 0 && !edge.numbers.contains(Integer.valueOf(number))) {
          edge.numbers.add(Integer.valueOf(number));
        }
      }
    }
    for (String[] connection : areaConnections) {
      int i = areaIndex(connection[0]);
      int j = areaIndex(connection[1]);
      if (i < 0 || j < 0 || i == j) {
        continue;
      }
      Long key = Long.valueOf(i * (long) n + j);
      OverviewEdge edge = pairs.get(key);
      if (edge == null) {
        edge = new OverviewEdge(i, j);
        pairs.put(key, edge);
      }
      edge.label = edge.label.isEmpty() ? connection[2] : edge.label + "; " + connection[2];
    }
    final int[] rank = overviewRanks(n, pairs.values());
    // groups (platforms) in flow order, areas in columns by rank
    Map<String, List<Integer>> members = new LinkedHashMap<String, List<Integer>>();
    for (int i = 0; i < n; i++) {
      String g = areaGroups.get(areas.get(i).name);
      g = g == null ? "" : g;
      List<Integer> m = members.get(g);
      if (m == null) {
        m = new ArrayList<Integer>();
        members.put(g, m);
      }
      m.add(Integer.valueOf(i));
    }
    List<String> order = new ArrayList<String>(members.keySet());
    final Map<String, List<Integer>> membersFinal = members;
    Collections.sort(order, new Comparator<String>() {
      @Override
      public int compare(String a, String b) {
        return Integer.compare(minRank(membersFinal.get(a), rank), minRank(membersFinal.get(b), rank));
      }
    });
    int[] gcol = new int[n];
    int[] row = new int[n];
    int[] groupCols = new int[order.size()];
    int totalCols = 0;
    int maxRows = 1;
    for (int g = 0; g < order.size(); g++) {
      List<Integer> m = members.get(order.get(g));
      TreeSet<Integer> ranks = new TreeSet<Integer>();
      for (int i : m) {
        ranks.add(Integer.valueOf(rank[i]));
      }
      List<Integer> rankList = new ArrayList<Integer>(ranks);
      Map<Integer, Integer> fill = new HashMap<Integer, Integer>();
      for (int i : m) {
        int c = rankList.indexOf(Integer.valueOf(rank[i]));
        gcol[i] = totalCols + c;
        Integer used = fill.get(Integer.valueOf(c));
        row[i] = used == null ? 0 : used.intValue();
        fill.put(Integer.valueOf(c), Integer.valueOf(row[i] + 1));
        maxRows = Math.max(maxRows, row[i] + 1);
      }
      groupCols[g] = rankList.size();
      totalCols += rankList.size();
    }

    // sheet size
    boolean anyFrame = false;
    for (String g : order) {
      anyFrame |= !g.isEmpty();
    }
    List<String[]> groupConnections = new ArrayList<String[]>();
    boolean nextGroupGap = false;
    double channelH = 0;
    for (String[] c : areaConnections) {
      int a = order.indexOf(c[0]);
      int b = order.indexOf(c[1]);
      if (areaIndex(c[0]) < 0 && areaIndex(c[1]) < 0 && a >= 0 && b >= 0 && a != b && !c[0].isEmpty()
          && !c[1].isEmpty()) {
        groupConnections.add(c);
        if (b == a + 1) {
          nextGroupGap = true;
        } else {
          channelH += 12 * Math.max(1, Math.ceil((5.4 * c[2].length() + 16) / 430.0)) + 22;
        }
      }
    }
    double groupGap = nextGroupGap ? 170 : OV_GROUP_GAP;
    double header = anyFrame ? OV_HEADER : 0;
    double padTop = anyFrame ? OV_PAD : 0;
    double top = MARGIN + 50;
    double rowTop0 = top + header + padTop;
    List<OverviewEdge> edges = new ArrayList<OverviewEdge>(pairs.values());
    int[] gapRuns = new int[Math.max(1, totalCols) + 1];
    for (double[] run : planOverviewRouting(edges, gcol, row, new double[Math.max(1, totalCols)], rowTop0).runs) {
      if (run[2] >= 0) {
        gapRuns[(int) run[2]]++;
      }
    }
    final double[] gapW = new double[Math.max(1, totalCols) + 1];
    for (int c = 0; c < gapW.length; c++) {
      gapW[c] = Math.max(OV_COL_GAP, 28 + OV_LANE * gapRuns[c]);
    }
    double contentW = (order.size() - 1) * groupGap;
    int widenCol = 0;
    for (int g = 0; g < order.size(); g++) {
      double pad = order.get(g).isEmpty() ? 0 : OV_PAD;
      contentW += 2 * pad + groupCols[g] * OV_BLOCK_W;
      for (int c = 0; c < groupCols[g] - 1; c++) {
        contentW += gapW[widenCol + c];
      }
      widenCol += groupCols[g];
    }
    double bodyH = maxRows * OV_BLOCK_H + (maxRows - 1) * OV_ROW_GAP;
    double needW = contentW + 2 * (MARGIN + 30);
    double needH = top + header + 2 * padTop + bodyH + OV_ROW_GAP + channelH + 30 + BOTTOM_STRIP + MARGIN + 20;
    PageFormat f = PageFormat.values()[PageFormat.values().length - 1];
    for (PageFormat candidate : PageFormat.values()) {
      if (candidate.getWidth() >= needW && candidate.getHeight() >= needH) {
        f = candidate;
        break;
      }
    }
    StringBuilder sb = new StringBuilder();
    openModel(sb, f);
    frame(sb, f, "p0");

    // geometry: column left edges, row tops and the group frames
    double[] colLeft = new double[Math.max(1, totalCols)];
    double[] frameX0 = new double[order.size()];
    double[] frameX1 = new double[order.size()];
    double frameBottom = top + header + 2 * padTop + bodyH + OV_ROW_GAP - 5;
    double x = (f.getWidth() - contentW) / 2;
    int col = 0;
    for (int g = 0; g < order.size(); g++) {
      double pad = order.get(g).isEmpty() ? 0 : OV_PAD;
      double gx0 = x;
      x += pad;
      for (int c = 0; c < groupCols[g]; c++) {
        int ci = col++;
        colLeft[ci] = x;
        x += OV_BLOCK_W + (c < groupCols[g] - 1 ? gapW[ci] : 0);
      }
      x += pad;
      frameX0[g] = gx0;
      frameX1[g] = x;
      if (!order.get(g).isEmpty()) {
        vertex(sb, "ovg" + g, html(order.get(g)),
            "rounded=1;arcSize=1;html=1;fillColor=none;strokeColor=#000000;strokeWidth=1;dashed=1;"
                + "dashPattern=8 4;verticalAlign=top;align=left;spacingLeft=10;spacingTop=4;fontStyle=1;"
                + "fontSize=13;fontColor=#000000;",
            gx0, top, x - gx0, frameBottom - top, "1");
      }
      x += groupGap;
    }
    final double[] colLeftFinal = colLeft;
    final double rowTopBase = rowTop0;
    for (int i = 0; i < n; i++) {
      Area area = areas.get(i);
      StringBuilder label = new StringBuilder("<b>").append(html(area.name)).append("</b><br>");
      if (!area.sheets.isEmpty()) {
        label.append(html(drawingNumber(area.sheets.get(0).page)));
        if (area.sheets.size() > 1) {
          label.append(" to ").append(html(drawingNumber(area.sheets.get(area.sheets.size() - 1).page)));
        }
      } else {
        label.append("boundary streams only")
            .append(area.isolatedStreams.isEmpty() ? "" : "<br>" + html(joinLimited(area.isolatedStreams, 2)));
      }
      int units = 0;
      for (Node node : area.nodes) {
        if (node.kind == Kind.EQUIPMENT) {
          units++;
        }
      }
      if (units > 0) {
        label.append("<br><font style=\"font-size:9px\">").append(units).append(" units</font>");
      }
      vertex(sb, "ov" + i, label.toString(),
          library.get("process_block").getStyle()
              + "strokeColor=#000000;fillColor=#ffffff;fontColor=#000000;strokeWidth=1.5;html=1;whiteSpace=wrap;"
              + "fontSize=11;",
          colLeftFinal[gcol[i]], rowTopBase + row[i] * (OV_BLOCK_H + OV_ROW_GAP), OV_BLOCK_W, OV_BLOCK_H, "1");
    }

    // routes: vertical runs in the column gaps, horizontal runs in the row channels, one lane per line
    OverviewRouting plan = planOverviewRouting(edges, gcol, row, colLeft, rowTop0);
    List<double[][]> ends = plan.ends;
    List<double[]> channels = plan.channels;
    Map<String, Double> laneX = overviewLanes(plan.runs, colLeft, gapW);
    int edgeNo = 0;
    for (int k = 0; k < edges.size(); k++) {
      OverviewEdge e = edges.get(k);
      double[] start = ends.get(k)[0];
      double[] end = ends.get(k)[1];
      double yc = channels.get(k)[0];
      List<double[]> route = new ArrayList<double[]>();
      route.add(start);
      Double x0 = laneX.get(k + ":0");
      Double x1 = laneX.get(k + ":1");
      if (e.exitSide == 'R' && e.entrySide == 'L') {
        if (x1 == null) {
          route.add(new double[] {x0, start[1]});
          route.add(new double[] {x0, end[1]});
        } else {
          route.add(new double[] {x0, start[1]});
          route.add(new double[] {x0, yc});
          route.add(new double[] {x1, yc});
          route.add(new double[] {x1, end[1]});
        }
      } else if (e.exitSide == 'R') {
        route.add(new double[] {x0, start[1]});
        route.add(new double[] {x0, end[1]});
      } else if (e.entrySide == 'L') {
        route.add(new double[] {start[0], yc});
        route.add(new double[] {x0, yc});
        route.add(new double[] {x0, end[1]});
      } else {
        double ym = (start[1] + end[1]) / 2;
        route.add(new double[] {start[0], ym});
        route.add(new double[] {end[0], ym});
      }
      route.add(end);
      writeOverviewEdge(sb, ++edgeNo, e, route);
    }
    writeGroupConnections(sb, order, frameX0, frameX1, top, frameBottom, groupConnections);
    List<String> notes = new ArrayList<String>();
    notes.add("Block flow overview of the process model; one block per process area, in flow order from left to right"
        + (anyFrame ? ", platforms in dashed frames." : "."));
    notes.add("Each block gives the drawing numbers of the process flow sheets of the area; lines are inter-area"
        + " streams, numbered as on the process flow sheets and in the stream data.");
    Set<String> blocks = new LinkedHashSet<String>();
    blocks.add("process_block");
    bottomStrip(sb, f, "p0", "Block flow overview", 1, totalPages, blocks, false, false, notes);
    closeModel(sb);
    return sb.toString();
  }

  /** Distance between the lanes of the vertical line runs in a gap on the overview sheet. */
  private static final double OV_LANE = 12;

  /** Planned routing of the overview lines: ports, row channels and vertical runs. */
  private static final class OverviewRouting {
    /** Start and end point of every line. */
    private final List<double[][]> ends = new ArrayList<double[][]>();

    /** Channel y of every line, NaN when the line does not use a channel. */
    private final List<double[]> channels = new ArrayList<double[]>();

    /** Vertical runs {line no, part, gap, from y, to y}. */
    private final List<double[]> runs = new ArrayList<double[]>();
  }

  /**
   * Plans the sides, port positions, channels and vertical runs of the overview lines. The lines are sorted in place.
   *
   * @param edges lines
   * @param gcol column of every area
   * @param row row of every area
   * @param colLeft left edge of every column
   * @param rowTop0 top of the first row
   * @return routing
   */
  private static OverviewRouting planOverviewRouting(List<OverviewEdge> edges, final int[] gcol, final int[] row,
      double[] colLeft, double rowTop0) {
    Collections.sort(edges, new Comparator<OverviewEdge>() {
      @Override
      public int compare(OverviewEdge a, OverviewEdge b) {
        int c = Integer.compare(gcol[a.to], gcol[b.to]);
        c = c != 0 ? c : Integer.compare(row[a.to], row[b.to]);
        return c != 0 ? c : Integer.compare(row[a.from], row[b.from]);
      }
    });
    Map<String, Integer> sideTotal = new HashMap<String, Integer>();
    for (OverviewEdge e : edges) {
      int a = e.from;
      int b = e.to;
      if (gcol[b] > gcol[a]) {
        e.exitSide = 'R';
        e.entrySide = 'L';
      } else if (gcol[b] == gcol[a]) {
        if (Math.abs(row[b] - row[a]) == 1) {
          e.exitSide = row[b] > row[a] ? 'B' : 'T';
          e.entrySide = row[b] > row[a] ? 'T' : 'B';
        } else {
          e.exitSide = 'R';
          e.entrySide = 'R';
        }
      } else {
        e.exitSide = 'B';
        e.entrySide = 'L';
      }
      sideTotal.merge(a + ":" + e.exitSide, 1, Integer::sum);
      sideTotal.merge(b + ":" + e.entrySide, 1, Integer::sum);
    }
    Map<String, Integer> sideUsed = new HashMap<String, Integer>();
    for (OverviewEdge e : edges) {
      String k1 = e.from + ":" + e.exitSide;
      String k2 = e.to + ":" + e.entrySide;
      int u1 = sideUsed.merge(k1, 1, Integer::sum);
      int u2 = sideUsed.merge(k2, 1, Integer::sum);
      e.exitFrac = u1 / (double) (sideTotal.get(k1) + 1);
      e.entryFrac = u2 / (double) (sideTotal.get(k2) + 1);
    }
    OverviewRouting plan = new OverviewRouting();
    Map<String, Integer> channelUse = new HashMap<String, Integer>();
    for (int k = 0; k < edges.size(); k++) {
      OverviewEdge e = edges.get(k);
      int a = e.from;
      int b = e.to;
      double[] start = overviewPort(colLeft[gcol[a]], rowTop0 + row[a] * (OV_BLOCK_H + OV_ROW_GAP), e.exitSide,
          e.exitFrac);
      double[] end = overviewPort(colLeft[gcol[b]], rowTop0 + row[b] * (OV_BLOCK_H + OV_ROW_GAP), e.entrySide,
          e.entryFrac);
      plan.ends.add(new double[][] {start, end});
      double yc = Double.NaN;
      if (e.exitSide == 'R' && e.entrySide == 'L' && gcol[b] - gcol[a] > 1) {
        boolean below = row[b] >= row[a] || row[a] == 0;
        yc = channelY(channelUse, below ? row[a] : row[a] - 1, rowTop0);
      } else if (e.exitSide == 'B' && e.entrySide == 'L') {
        yc = channelY(channelUse, row[a], rowTop0);
      }
      plan.channels.add(new double[] {yc});
      if (e.exitSide == 'R' && e.entrySide == 'L') {
        if (gcol[b] - gcol[a] == 1) {
          plan.runs.add(new double[] {k, 0, gcol[a], start[1], end[1]});
        } else {
          plan.runs.add(new double[] {k, 0, gcol[a], start[1], yc});
          plan.runs.add(new double[] {k, 1, gcol[b] - 1, yc, end[1]});
        }
      } else if (e.exitSide == 'R') {
        plan.runs.add(new double[] {k, 0, gcol[a], start[1], end[1]});
      } else if (e.entrySide == 'L') {
        plan.runs.add(new double[] {k, 0, gcol[b] - 1, yc, end[1]});
      }
    }
    return plan;
  }

  /**
   * Returns the index of an area by name.
   *
   * @param name area name
   * @return index, or -1 when there is no such area
   */
  private int areaIndex(String name) {
    for (int i = 0; i < areas.size(); i++) {
      if (areas.get(i).name.equals(name)) {
        return i;
      }
    }
    return -1;
  }

  /**
   * Assigns an x position to every vertical run of the overview lines. In a gap, runs that go down are placed so that
   * the run that starts highest is furthest right and runs that go up so that the run that starts highest is furthest
   * left; with that order the lines of one gap do not cross each other.
   *
   * @param runs runs {line no, part, gap, from y, to y}; gap g lies right of column g, gap -1 left of the first column
   * @param colLeft left edge of every column
   * @param gapW width of the gap right of every column
   * @return x position by key {@code line no:part}
   */
  private static Map<String, Double> overviewLanes(List<double[]> runs, double[] colLeft, double[] gapW) {
    Map<Integer, List<double[]>> byGap = new TreeMap<Integer, List<double[]>>();
    for (double[] run : runs) {
      Integer gap = Integer.valueOf((int) run[2]);
      List<double[]> list = byGap.get(gap);
      if (list == null) {
        list = new ArrayList<double[]>();
        byGap.put(gap, list);
      }
      list.add(run);
    }
    Comparator<double[]> byStart = new Comparator<double[]>() {
      @Override
      public int compare(double[] a, double[] b) {
        return Double.compare(a[3], b[3]);
      }
    };
    Map<String, Double> result = new HashMap<String, Double>();
    for (Map.Entry<Integer, List<double[]>> entry : byGap.entrySet()) {
      int gap = entry.getKey().intValue();
      List<double[]> up = new ArrayList<double[]>();
      List<double[]> down = new ArrayList<double[]>();
      for (double[] run : entry.getValue()) {
        (run[4] < run[3] ? up : down).add(run);
      }
      Collections.sort(up, byStart);
      Collections.sort(down, byStart);
      int total = up.size() + down.size();
      double width = gap >= 0 ? gapW[gap] : 100;
      double spacing = Math.min(OV_LANE, (width - 28) / Math.max(1, total));
      for (int i = 0; i < up.size(); i++) {
        result.put(laneKey(up.get(i)), Double.valueOf(laneX(gap, i, spacing, colLeft)));
      }
      for (int i = 0; i < down.size(); i++) {
        int lane = up.size() + (down.size() - 1 - i);
        result.put(laneKey(down.get(i)), Double.valueOf(laneX(gap, lane, spacing, colLeft)));
      }
    }
    return result;
  }

  /**
   * Returns the key of a vertical run.
   *
   * @param run run {line no, part, gap, from y, to y}
   * @return key
   */
  private static String laneKey(double[] run) {
    return ((int) run[0]) + ":" + ((int) run[1]);
  }

  /**
   * Returns the x position of a lane in a gap between block columns.
   *
   * @param gap gap index; gap g lies right of column g, gap -1 left of the first column
   * @param lane lane number from the left
   * @param spacing distance between lanes
   * @param colLeft left edge of every column
   * @return x position
   */
  private static double laneX(int gap, int lane, double spacing, double[] colLeft) {
    if (gap < 0) {
      return colLeft[0] - 14 - spacing * lane;
    }
    return colLeft[gap] + OV_BLOCK_W + 14 + spacing * lane;
  }

  /**
   * Returns the lowest rank of the areas of a group.
   *
   * @param indices area indices
   * @param rank rank per area
   * @return lowest rank
   */
  private static int minRank(List<Integer> indices, int[] rank) {
    int min = Integer.MAX_VALUE;
    for (int i : indices) {
      min = Math.min(min, rank[i]);
    }
    return min;
  }

  /**
   * Ranks the areas of the overview in flow order: the longest path from a source area, with the lines that close a
   * loop (found by depth-first search in area order) left out.
   *
   * @param n number of areas
   * @param edges inter-area edges
   * @return rank per area
   */
  private static int[] overviewRanks(int n, java.util.Collection<OverviewEdge> edges) {
    List<List<Integer>> adj = new ArrayList<List<Integer>>();
    for (int i = 0; i < n; i++) {
      adj.add(new ArrayList<Integer>());
    }
    for (OverviewEdge e : edges) {
      adj.get(e.from).add(Integer.valueOf(e.to));
    }
    int[] state = new int[n];
    List<int[]> dag = new ArrayList<int[]>();
    for (int s = 0; s < n; s++) {
      if (state[s] == 0) {
        visitOverview(s, adj, state, dag);
      }
    }
    int[] rank = new int[n];
    for (int pass = 0; pass < n; pass++) {
      boolean changed = false;
      for (int[] e : dag) {
        if (rank[e[1]] < rank[e[0]] + 1) {
          rank[e[1]] = rank[e[0]] + 1;
          changed = true;
        }
      }
      if (!changed) {
        break;
      }
    }
    return rank;
  }

  /**
   * Depth-first search that collects the edges that do not close a loop.
   *
   * @param u current area
   * @param adj adjacency lists
   * @param state 0 new, 1 on the stack, 2 done
   * @param dag edges kept
   */
  private static void visitOverview(int u, List<List<Integer>> adj, int[] state, List<int[]> dag) {
    state[u] = 1;
    for (Integer v : adj.get(u)) {
      if (state[v.intValue()] == 1) {
        continue;
      }
      dag.add(new int[] {u, v.intValue()});
      if (state[v.intValue()] == 0) {
        visitOverview(v.intValue(), adj, state, dag);
      }
    }
    state[u] = 2;
  }

  /**
   * Returns the number of the stream that ends at a connector.
   *
   * @param node off-page connector
   * @return stream number, or 0
   */
  private static int streamNumberInto(Node node) {
    for (Link link : node.area.links) {
      if (link.to == node && !link.energy && link.number > 0) {
        return link.number;
      }
    }
    return 0;
  }

  /**
   * Returns the position of a port on an overview block.
   *
   * @param x block left
   * @param y block top
   * @param side R, L, T or B
   * @param frac position along the side, 0 to 1
   * @return {x, y}
   */
  private static double[] overviewPort(double x, double y, char side, double frac) {
    switch (side) {
    case 'R':
      return new double[] {x + OV_BLOCK_W, y + frac * OV_BLOCK_H};
    case 'L':
      return new double[] {x, y + frac * OV_BLOCK_H};
    case 'T':
      return new double[] {x + frac * OV_BLOCK_W, y};
    default:
      return new double[] {x + frac * OV_BLOCK_W, y + OV_BLOCK_H};
    }
  }

  /**
   * Returns the y of the next free lane of a horizontal channel between two block rows.
   *
   * @param use lanes used per channel
   * @param channel index of the channel: it lies under this block row
   * @param rowTop0 top of the first row
   * @return y of the lane
   */
  private static double channelY(Map<String, Integer> use, int channel, double rowTop0) {
    int c = Math.max(0, channel);
    int lane = use.merge("c" + c, 1, Integer::sum) - 1;
    double bottomOfRow = rowTop0 + c * (OV_BLOCK_H + OV_ROW_GAP) + OV_BLOCK_H;
    return bottomOfRow + 14 + 7 * (lane % 7);
  }

  /**
   * Writes one inter-area line of the overview with its stream-number label.
   *
   * @param sb output
   * @param no sequence number
   * @param e edge
   * @param route route including start and end points
   */
  private void writeOverviewEdge(StringBuilder sb, int no, OverviewEdge e, List<double[]> route) {
    if (e.numbers.isEmpty() && e.label.isEmpty()) {
      writeOverviewLine(sb, "ove" + no, "ov" + e.from, "ov" + e.to, e, route, "", false, 0, 0);
      return;
    }
    Collections.sort(e.numbers);
    boolean single = e.numbers.size() == 1 && e.label.isEmpty();
    StringBuilder text = new StringBuilder(e.label);
    for (int k = 0; k < e.numbers.size() && k < 3; k++) {
      text.append(k > 0 || text.length() > 0 ? ", " : "").append(e.numbers.get(k));
    }
    if (e.numbers.size() > 3) {
      text.append(" +").append(e.numbers.size() - 3);
    }
    double w = single ? 34 : Math.min(260, Math.max(34, 6.5 * text.length() + 12));
    writeOverviewLine(sb, "ove" + no, "ov" + e.from, "ov" + e.to, e, route, text.toString(), single, w, 18);
  }

  /**
   * Writes one line of the overview sheet with its label.
   *
   * @param sb output
   * @param id cell id
   * @param sourceId source cell id
   * @param targetId target cell id
   * @param e edge with the sides and positions of the line on the source and target
   * @param route route including start and end points
   * @param text label text, empty for no label
   * @param diamond draw the label as a stream-number diamond
   * @param w label width
   * @param h label height
   */
  private void writeOverviewLine(StringBuilder sb, String id, String sourceId, String targetId, OverviewEdge e,
      List<double[]> route, String text, boolean diamond, double w, double h) {
    String style = "edgeStyle=orthogonalEdgeStyle;rounded=0;html=1;endArrow=block;endFill=1;endSize=7;strokeWidth="
        + PROCESS_LINE + ";strokeColor=#000000;" + overviewPortStyle(e.exitSide, e.exitFrac, "exit")
        + overviewPortStyle(e.entrySide, e.entryFrac, "entry");
    sb.append("        <mxCell id=\"").append(id).append("\" value=\"\" style=\"").append(xml(style))
        .append("\" edge=\"1\" parent=\"1\" source=\"").append(sourceId).append("\" target=\"").append(targetId)
        .append("\">\n          <mxGeometry relative=\"1\" as=\"geometry\">\n");
    if (route.size() > 2) {
      sb.append("            <Array as=\"points\">\n");
      for (int k = 1; k < route.size() - 1; k++) {
        sb.append("              <mxPoint x=\"").append(num(route.get(k)[0])).append("\" y=\"")
            .append(num(route.get(k)[1])).append("\" />\n");
      }
      sb.append("            </Array>\n");
    }
    sb.append("          </mxGeometry>\n        </mxCell>\n");
    if (text.isEmpty()) {
      return;
    }
    String labelStyle = diamond
        ? library.get("stream_number").getStyle()
            + "strokeColor=#000000;fillColor=#ffffff;fontColor=#000000;strokeWidth=1;html=1;fontSize=9;"
            + "align=center;verticalAlign=middle;connectable=0;"
        : "rounded=1;arcSize=12;html=1;whiteSpace=wrap;strokeColor=#000000;fillColor=#ffffff;fontColor=#000000;"
            + "strokeWidth=1;fontSize=9;align=center;verticalAlign=middle;connectable=0;";
    sb.append("        <mxCell id=\"").append(id).append("-no\" value=\"").append(xml(html(text))).append("\" style=\"")
        .append(xml(labelStyle)).append("\" vertex=\"1\" connectable=\"0\" parent=\"").append(id)
        .append("\">\n          <mxGeometry x=\"").append(num(numberPosition(route))).append("\" width=\"")
        .append(num(w)).append("\" height=\"").append(num(h)).append("\" relative=\"1\" as=\"geometry\">\n")
        .append("            <mxPoint x=\"").append(num(-w / 2)).append("\" y=\"").append(num(-h / 2))
        .append("\" as=\"offset\" />\n          </mxGeometry>\n        </mxCell>\n");
  }

  /**
   * Writes the declared hand-offs between groups (platforms) of the overview sheet. A hand-off to the next group runs
   * through the gap between the two frames; any other hand-off (backwards, or past a group) runs in a channel under the
   * frames, one lane per line.
   *
   * @param sb output
   * @param order group names in sheet order
   * @param x0 left edge of every group frame
   * @param x1 right edge of every group frame
   * @param frameTop top edge of the group frames
   * @param frameBottom bottom edge of the group frames
   * @param connections declared connections {from, to, label}
   */
  private void writeGroupConnections(StringBuilder sb, List<String> order, double[] x0, double[] x1, double frameTop,
      double frameBottom, List<String[]> connections) {
    List<int[]> pairsOfGroups = new ArrayList<int[]>();
    List<String> labels = new ArrayList<String>();
    for (String[] c : connections) {
      int a = order.indexOf(c[0]);
      int b = order.indexOf(c[1]);
      if (a >= 0 && b >= 0 && a != b && !c[0].isEmpty() && !c[1].isEmpty()) {
        pairsOfGroups.add(new int[] {a, b});
        labels.add(c[2]);
      }
    }
    Map<String, Integer> total = new HashMap<String, Integer>();
    for (int[] p : pairsOfGroups) {
      boolean next = p[1] == p[0] + 1;
      total.merge(p[0] + (next ? "R" : "B"), 1, Integer::sum);
      total.merge(p[1] + (next ? "L" : "B"), 1, Integer::sum);
    }
    Map<String, Integer> used = new HashMap<String, Integer>();
    double channel = frameBottom + 24;
    int no = 0;
    int[] gapLane = new int[order.size() + 1];
    for (int k = 0; k < pairsOfGroups.size(); k++) {
      int a = pairsOfGroups.get(k)[0];
      int b = pairsOfGroups.get(k)[1];
      boolean next = b == a + 1;
      String text = labels.get(k);
      OverviewEdge e = new OverviewEdge(-1, -1);
      String ka = a + (next ? "R" : "B");
      String kb = b + (next ? "L" : "B");
      double fa = used.merge(ka, 1, Integer::sum) / (double) (total.get(ka) + 1);
      double fb = used.merge(kb, 1, Integer::sum) / (double) (total.get(kb) + 1);
      e.exitSide = next ? 'R' : 'B';
      e.entrySide = next ? 'L' : 'B';
      e.exitFrac = next ? 0.25 + 0.5 * fa : fa;
      e.entryFrac = next ? 0.25 + 0.5 * fb : fb;
      double h = 12 * Math.max(1, Math.ceil((5.4 * text.length() + 16) / (next ? 130.0 : 430.0))) + 8;
      double w = next ? 130 : Math.min(430, 5.4 * text.length() + 16);
      List<double[]> route = new ArrayList<double[]>();
      double ya = frameTop + e.exitFrac * (frameBottom - frameTop);
      double yb = frameTop + e.entryFrac * (frameBottom - frameTop);
      if (next) {
        double xl = x1[a] + 24 + 10 * (gapLane[a]++ % 4);
        route.add(new double[] {x1[a], ya});
        route.add(new double[] {xl, ya});
        route.add(new double[] {xl, yb});
        route.add(new double[] {x0[b], yb});
      } else {
        double xa = x0[a] + e.exitFrac * (x1[a] - x0[a]);
        double xb = x0[b] + e.entryFrac * (x1[b] - x0[b]);
        double yc = channel + h / 2;
        channel += h + 14;
        route.add(new double[] {xa, frameBottom});
        route.add(new double[] {xa, yc});
        route.add(new double[] {xb, yc});
        route.add(new double[] {xb, frameBottom});
      }
      List<double[]> full = route;
      writeOverviewLine(sb, "ovge" + (++no), "ovg" + a, "ovg" + b, e, full, text, false, w, h);
    }
  }

  /**
   * Returns the draw.io exit or entry style of a side of an overview block.
   *
   * @param side R, L, T or B
   * @param frac position along the side
   * @param prefix {@code exit} or {@code entry}
   * @return style fragment
   */
  private static String overviewPortStyle(char side, double frac, String prefix) {
    double px = side == 'R' ? 1 : side == 'L' ? 0 : frac;
    double py = side == 'B' ? 1 : side == 'T' ? 0 : frac;
    return prefix + "X=" + num(px) + ";" + prefix + "Y=" + num(py) + ";" + prefix + "Dx=0;" + prefix + "Dy=0;" + prefix
        + "Perimeter=0;";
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
    rows.add(new String[] {"Actual volume flow", "Am3/hr"});
    rows.add(new String[] {"Std. gas volume flow", "Sm3/hr"});
    rows.add(new String[] {"Std. liquid volume flow", "idSm3/hr"});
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
    vertex(sb, "p" + page + "t", "<b>" + html(name) + (caseName.isEmpty() ? "" : " - case: " + html(caseName)) + "</b>",
        "text;html=1;align=left;verticalAlign=middle;fontSize=13;fontColor=#000000;", x0, MARGIN + 20, 900, 24, "1");
    int nRows = rows.size() + 5 + (components.isEmpty() ? 0 : components.size() + 1);
    double maxRows = (f.getHeight() - 2 * MARGIN - BOTTOM_STRIP - 100) / rowH;
    if (nRows > maxRows) {
      rowH = Math.max(12, (f.getHeight() - 2 * MARGIN - BOTTOM_STRIP - 100) / nRows);
    }
    int r = 0;
    for (String[] row : rows) {
      double h = r >= 1 && r <= 3 ? rowH * 2.8 : rowH;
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
    notes.add("Blank cells: value not calculated; a dash: basis not applicable to the phase of the stream.");
    notes.add(
        "Sm3/hr: ideal gas at 15 deg C and 1.01325 bara, given for streams with a vapour phase; idSm3/hr: ideal liquid"
            + " volume at standard conditions, given for streams with a liquid phase; both are for the whole stream.");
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
        case 11:
          values[i] = volumeFlow(s, "Am3/hr", true);
          break;
        case 12:
          values[i] = volumeFlow(s, "Sm3/hr", phase(s) != Phase.LIQUID && phase(s) != Phase.WATER);
          break;
        case 13:
          values[i] = volumeFlow(s, "idSm3/hr", phase(s) != Phase.GAS);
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
   * Returns a volume flow of a stream for the stream table, calculated on a copy so the model is not changed.
   *
   * @param stream stream
   * @param unit NeqSim flow unit (Am3/hr, Sm3/hr or idSm3/hr)
   * @param applicable false when the basis does not apply to the phase of the stream: gives a dash
   * @return formatted value, a dash or empty
   */
  private static String volumeFlow(StreamInterface stream, String unit, boolean applicable) {
    if (!applicable) {
      return "-";
    }
    try {
      SystemInterface fluid = stream.getFluid().clone();
      fluid.initProperties();
      double value = fluid.getFlowRate(unit);
      return fmt(value, Math.abs(value) < 100 ? 2 : 0);
    } catch (RuntimeException ex) {
      return "";
    }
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
        "rounded=0;html=1;fillColor=none;strokeColor=#000000;strokeWidth=1.5;locked=1;connectable=0;", MARGIN, MARGIN,
        f.getWidth() - 2 * MARGIN, f.getHeight() - 2 * MARGIN, "1");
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
  private void bottomStrip(StringBuilder sb, PageFormat f, String prefix, String sheetTitle, int page, int totalPages,
      Set<String> symbols, boolean energy, boolean offpage, List<String> notes) {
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
      vertex(sb, prefix + "-lgt", "<b>LEGEND</b>",
          "text;html=1;align=left;verticalAlign=middle;fontSize=10;" + "fontColor=#000000;", MARGIN + 8, top + 4, 200,
          18, "1");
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
      double ex = MARGIN + 8 + Math.floorDiv(i, perCol) * entryW;
      double ey = top + 26 + (i % perCol) * 22;
      if (ex + entryW > MARGIN + legendW + notesW) {
        break;
      }
      String id = prefix + "-lg" + i;
      if ("line".equals(e[0]) || "energy".equals(e[0])) {
        String style = "line;html=1;strokeColor=#000000;strokeWidth="
            + ("line".equals(e[0]) ? PROCESS_LINE : UTILITY_LINE) + ";"
            + ("energy".equals(e[0]) ? "dashed=1;dashPattern=6 4;" : "") + "connectable=0;";
        vertex(sb, id + "s", "", style, ex, ey + 4, 36, 10, "1");
      } else {
        DrawioSymbolLibrary.Symbol symbol = library.get(e[0]);
        double scale = Math.min(36 / symbol.getWidth(), 18 / symbol.getHeight());
        double sw = symbol.getWidth() * scale;
        double sh = symbol.getHeight() * scale;
        vertex(sb, id + "s", "",
            symbol.getStyle() + "strokeColor=#000000;fillColor=#ffffff;strokeWidth=1;" + "connectable=0;",
            ex + (36 - sw) / 2, ey + (18 - sh) / 2, sw, sh, "1");
      }
      vertex(sb, id + "t", html(e[1]), "text;html=1;align=left;verticalAlign=middle;fontSize=9;fontColor=#000000;",
          ex + 42, ey, entryW - 46, 18, "1");
    }
    // Notes
    double nx = MARGIN + legendW;
    vertex(sb, prefix + "-nb", "", box, nx, top, notesW, BOTTOM_STRIP, "1");
    StringBuilder noteText = new StringBuilder("<b>NOTES</b>");
    int charsPerLine = Math.max(20, (int) ((notesW - 14) / 4.8));
    int lineCapacity = (int) ((BOTTOM_STRIP - 24) / 11.5);
    int usedLines = 0;
    int k = 1;
    for (String note : notes) {
      String text = note.length() > 2 * charsPerLine - 8 ? note.substring(0, 2 * charsPerLine - 11) + "..." : note;
      int noteLines = (text.length() + 4 + charsPerLine - 1) / charsPerLine;
      if (usedLines + noteLines > lineCapacity) {
        noteText.append("<br>...");
        break;
      }
      usedLines += noteLines;
      noteText.append("<br>").append(k++).append(". ").append(html(text));
    }
    vertex(sb, prefix + "-nt", noteText.toString(), "text;html=1;whiteSpace=wrap;align=left;verticalAlign=top;"
        + "fontSize=9;fontColor=#000000;spacing=6;overflow=hidden;", nx, top, notesW, BOTTOM_STRIP, "1");
    // Title block (ISO 7200 fields)
    double tx = f.getWidth() - MARGIN - titleW;
    String cell = "rounded=0;html=1;whiteSpace=wrap;fillColor=#ffffff;strokeColor=#000000;strokeWidth=1;"
        + "align=left;verticalAlign=top;spacingLeft=5;spacingTop=2;fontColor=#000000;locked=1;connectable=0;";
    double rowH = BOTTOM_STRIP / 5.0;
    vertex(sb, prefix + "-tb1", field("Owner / project", plantName), cell + "fontSize=10;", tx, top, titleW, rowH, "1");
    vertex(sb, prefix + "-tb2", field("Title", html(title) + "<br>" + html(sheetTitle), true), cell + "fontSize=12;",
        tx, top + rowH, titleW, rowH * 1.4, "1");
    double r3 = top + rowH * 2.4;
    double w3 = titleW / 3;
    vertex(sb, prefix + "-tb3", field("Document type", docType), cell + "fontSize=10;", tx, r3, w3, rowH, "1");
    vertex(sb, prefix + "-tb4", field("Drawing no.", drawingNumber(page)), cell + "fontSize=10;", tx + w3, r3, w3, rowH,
        "1");
    vertex(sb, prefix + "-tb5", field("Sheet", page + " of " + totalPages), cell + "fontSize=10;", tx + 2 * w3, r3, w3,
        rowH, "1");
    double r4 = r3 + rowH;
    double w4 = titleW / 4;
    vertex(sb, prefix + "-tb6", field("Rev.", revision), cell + "fontSize=10;", tx, r4, w4 * 0.6, rowH, "1");
    vertex(sb, prefix + "-tb7", field("Date", date), cell + "fontSize=10;", tx + w4 * 0.6, r4, w4 * 1.1, rowH, "1");
    vertex(sb, prefix + "-tb8", field("Status", status), cell + "fontSize=9;", tx + w4 * 1.7, r4, w4 * 2.3, rowH, "1");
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
    sb.append("        <mxCell id=\"").append(xml(id)).append("\" value=\"").append(xml(value)).append("\" style=\"")
        .append(xml(style)).append("\" vertex=\"1\" parent=\"").append(parent).append("\">\n          <mxGeometry x=\"")
        .append(num(x)).append("\" y=\"").append(num(y)).append("\" width=\"").append(num(w)).append("\" height=\"")
        .append(num(h)).append("\" as=\"geometry\" />\n        </mxCell>\n");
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
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("\n",
        "&#10;");
  }
}

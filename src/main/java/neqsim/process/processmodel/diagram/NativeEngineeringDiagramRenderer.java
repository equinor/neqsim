package neqsim.process.processmodel.diagram;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import neqsim.process.engineering.model.EngineeringDiagramConventionRegister;
import neqsim.process.engineering.model.EngineeringDiagramConventionRegister.EvidenceState;
import neqsim.process.engineering.model.EngineeringDiagramConventionRegister.SymbolConvention;
import neqsim.process.engineering.model.EngineeringDiagramConventionRegister.SymbolShape;
import neqsim.process.engineering.model.EngineeringDiagramDesignationRegister;
import neqsim.process.engineering.model.EngineeringDiagramDocumentSet;
import neqsim.process.engineering.model.EngineeringDiagramDocumentSet.ContentProfile;
import neqsim.process.engineering.model.EngineeringDiagramDocumentSet.Drawing;
import neqsim.process.engineering.model.EngineeringDiagramDocumentSet.OffPageConnector;
import neqsim.process.engineering.model.EngineeringDiagramDocumentSet.SemanticObject;
import neqsim.process.engineering.model.EngineeringDiagramDocumentSet.Sheet;
import neqsim.process.engineering.model.EngineeringDiagramLayoutRegister.PinnedPosition;
import neqsim.process.engineering.model.EngineeringDiagramLayoutRegister.ProtectedRoute;
import neqsim.process.engineering.model.EngineeringDiagramLayoutRegister.SheetOverviewRegion;
import neqsim.process.engineering.model.EngineeringDiagramLayoutRegister.Waypoint;
import neqsim.process.engineering.model.EngineeringNode;

/**
 * Deterministic native SVG and PDF renderer for controlled engineering-diagram document sets.
 *
 * <p>
 * The renderer consumes the immutable semantic document model directly. It does not invoke Graphviz and therefore
 * preserves stable sheet identities, pinned millimetre positions, protected routes, reciprocal off-page references, and
 * controlled title/revision metadata. Automatically placed flow diagrams use deterministic topology layers; other
 * content uses a deterministic grid. Native output is an engineering proposal unless the source document set carries
 * accountable approval evidence; rendering does not qualify symbols, layout, or content against ISO 10628 or any other
 * drawing standard.
 * </p>
 */
public final class NativeEngineeringDiagramRenderer {
  private static final double MM_TO_POINT = 72.0 / 25.4;
  private static final double CONTENT_LEFT = 16.0;
  private static final double CONTENT_TOP = 24.0;
  private static final double TITLE_BLOCK_HEIGHT = 30.0;
  private static final double OBJECT_WIDTH = 34.0;
  private static final double OBJECT_HEIGHT = 16.0;
  private static final double PORT_MARKER_SIZE = 1.8;
  private static final double PORT_SLOT_MARGIN = 2.0;
  private static final double PARALLEL_LANE_SPACING = 4.0;
  private static final double OFF_PAGE_LANE_SPACING = 14.0;
  private static final double PID_TAG_TEXT_SIZE = 2.5;
  private static final double PID_HORIZONTAL_MARKER_SPACING = 28.0;
  private static final double PID_VERTICAL_MARKER_SPACING = 10.0;
  private static final double PID_SIGNAL_LANE_SPACING = 3.0;
  private static final double PID_SIGNAL_TRACK_OFFSET = 48.0;
  private static final int PID_MARKERS_PER_ROW = 4;

  /** Controlled paper sizes supported by the native renderer. */
  public enum SheetFormat {
    /** ISO A3 landscape paper geometry (420 x 297 mm); no conformance claim is implied. */
    A3_LANDSCAPE(420.0, 297.0),
    /** ISO A1 landscape paper geometry (841 x 594 mm); no conformance claim is implied. */
    A1_LANDSCAPE(841.0, 594.0);

    private final double widthMillimetres;
    private final double heightMillimetres;

    SheetFormat(double widthMillimetres, double heightMillimetres) {
      this.widthMillimetres = widthMillimetres;
      this.heightMillimetres = heightMillimetres;
    }

    /** @return sheet width in drawing-paper millimetres */
    public double getWidthMillimetres() {
      return widthMillimetres;
    }

    /** @return sheet height in drawing-paper millimetres */
    public double getHeightMillimetres() {
      return heightMillimetres;
    }
  }

  /** Connection-routing behavior. */
  public enum RoutingMode {
    /** Byte-compatible center-to-center routing used by the original native renderer. */
    LEGACY_CENTER,
    /**
     * Orthogonal routing from stable canonical port/nozzle identities at their owner-symbol bounds.
     *
     * <p>
     * Parallel owner pairs receive deterministic lanes and recycle/backward connections receive a deterministic return
     * path. Protected project routes remain authoritative.
     * </p>
     */
    FIXED_PORT_ORTHOGONAL
  }

  /** Explicit endpoint {@code diagramPortSide} values in paper coordinates; north is upwards. */
  public enum PortSide {
    NORTH, EAST, SOUTH, WEST
  }

  /** Renderer diagnostic severity. */
  public enum Severity {
    /** Informational source-document evidence retained in the rendering report. */
    INFO,
    /** Recoverable rendering limitation requiring review. */
    WARNING,
    /** Broken source or rendering state that prevents a complete view. */
    ERROR
  }

  /** Immutable structured rendering diagnostic. */
  public static final class Diagnostic {
    private final Severity severity;
    private final String code;
    private final String message;
    private final String subjectId;

    private Diagnostic(Severity severity, String code, String message, String subjectId) {
      this.severity = severity;
      this.code = code;
      this.message = message;
      this.subjectId = subjectId;
    }

    /** @return diagnostic severity */
    public Severity getSeverity() {
      return severity;
    }

    /** @return stable machine-readable diagnostic code */
    public String getCode() {
      return code;
    }

    /** @return human-readable diagnostic message */
    public String getMessage() {
      return message;
    }

    /** @return stable source subject identity, or an empty string */
    public String getSubjectId() {
      return subjectId;
    }
  }

  /** Immutable rendering result containing every SVG sheet, one PDF drawing set, and diagnostics. */
  public static final class Result {
    private final Map<String, String> svgBySheetId;
    private final byte[] pdf;
    private final Map<String, String> visualFingerprintsBySheetId;
    private final List<Diagnostic> diagnostics;
    private final boolean checksEndpointInteriors;
    private List<String> explicitChecks;

    private Result(Map<String, String> svgBySheetId, byte[] pdf, Map<String, String> visualFingerprintsBySheetId,
        List<Diagnostic> diagnostics, boolean checksEndpointInteriors) {
      this.svgBySheetId = Collections.unmodifiableMap(new LinkedHashMap<String, String>(svgBySheetId));
      this.pdf = Arrays.copyOf(pdf, pdf.length);
      this.visualFingerprintsBySheetId = Collections
          .unmodifiableMap(new LinkedHashMap<String, String>(visualFingerprintsBySheetId));
      this.diagnostics = Collections.unmodifiableList(new ArrayList<Diagnostic>(diagnostics));
      this.checksEndpointInteriors = checksEndpointInteriors;
    }

    /** @return native SVG documents in controlled drawing and sheet-number order */
    public Map<String, String> getSvgBySheetId() {
      return svgBySheetId;
    }

    /** @return defensive copy of the deterministic multi-page native PDF */
    public byte[] getPdf() {
      return Arrays.copyOf(pdf, pdf.length);
    }

    /**
     * Returns normalized visual fingerprints for reviewed-baseline comparison.
     *
     * <p>
     * Each SHA-256 fingerprint covers visible page geometry, text and style shared by the SVG and PDF renderers while
     * excluding serialization syntax and invisible semantic identifiers.
     * </p>
     *
     * @return immutable stable sheet-ID-to-fingerprint map
     */
    public Map<String, String> getVisualFingerprintsBySheetId() {
      return visualFingerprintsBySheetId;
    }

    /** @return immutable structured rendering diagnostics */
    public List<Diagnostic> getDiagnostics() {
      return diagnostics;
    }

    /** @return actual geometric check scope; zero findings are not drawing or standards approval */
    public List<String> getPerformedChecks() {
      if (explicitChecks != null) {
        return explicitChecks;
      }
      List<String> checks = new ArrayList<String>(Arrays.asList("OBJECT_AND_ROUTE_ENVELOPES", "SCENE_BORDER_BOUNDS",
          "ESTIMATED_TEXT_BOUNDS", "TEXT_TEXT_AND_TEXT_ROUTE_INTERSECTIONS", "PID_MARKER_AND_SIGNAL_INTERSECTIONS",
          "DUPLICATE_SEMANTIC_ROUTES"));
      if (checksEndpointInteriors) {
        checks.add("ENDPOINT_INTERIORS");
      }
      return Collections.unmodifiableList(checks);
    }

    /** @return {@code true} when no renderer error was recorded */
    public boolean isComplete() {
      for (Diagnostic diagnostic : diagnostics) {
        if (diagnostic.getSeverity() == Severity.ERROR) {
          return false;
        }
      }
      return true;
    }
  }

  private final EngineeringDiagramDocumentSet documentSet;
  private final SheetFormat format;
  private final EngineeringDiagramConventionRegister conventionRegister;
  private final RoutingMode routingMode;
  private final EngineeringDiagramPidRegisters pidRegisters;
  private final boolean professionalPidLayout;

  /**
   * Creates an A3-landscape native renderer using byte-compatible legacy rectangle defaults.
   *
   * @param documentSet immutable controlled engineering-diagram document set
   */
  public NativeEngineeringDiagramRenderer(EngineeringDiagramDocumentSet documentSet) {
    this(documentSet, SheetFormat.A3_LANDSCAPE, new EngineeringDiagramConventionRegister(), RoutingMode.LEGACY_CENTER);
  }

  /**
   * Creates a native renderer with explicit controlled sheet geometry and legacy rectangle defaults.
   *
   * @param documentSet immutable controlled engineering-diagram document set
   * @param format paper geometry
   */
  public NativeEngineeringDiagramRenderer(EngineeringDiagramDocumentSet documentSet, SheetFormat format) {
    this(documentSet, format, new EngineeringDiagramConventionRegister(), RoutingMode.LEGACY_CENTER);
  }

  /**
   * Creates an A3-landscape renderer with explicit routing behavior and legacy symbol defaults.
   *
   * @param documentSet immutable controlled engineering-diagram document set
   * @param routingMode connection-routing behavior
   */
  public NativeEngineeringDiagramRenderer(EngineeringDiagramDocumentSet documentSet, RoutingMode routingMode) {
    this(documentSet, SheetFormat.A3_LANDSCAPE, new EngineeringDiagramConventionRegister(), routingMode);
  }

  /**
   * Creates a renderer with explicit sheet geometry and routing behavior.
   *
   * @param documentSet immutable controlled engineering-diagram document set
   * @param format paper geometry
   * @param routingMode connection-routing behavior
   */
  public NativeEngineeringDiagramRenderer(EngineeringDiagramDocumentSet documentSet, SheetFormat format,
      RoutingMode routingMode) {
    this(documentSet, format, new EngineeringDiagramConventionRegister(), routingMode);
  }

  /**
   * Creates an A3-landscape native renderer with explicit project symbol conventions.
   *
   * @param documentSet immutable controlled engineering-diagram document set
   * @param conventionRegister evidence-bearing project symbol conventions
   */
  public NativeEngineeringDiagramRenderer(EngineeringDiagramDocumentSet documentSet,
      EngineeringDiagramConventionRegister conventionRegister) {
    this(documentSet, SheetFormat.A3_LANDSCAPE, conventionRegister, RoutingMode.LEGACY_CENTER);
  }

  /**
   * Creates an A3-landscape renderer with project symbol conventions and explicit routing behavior.
   *
   * @param documentSet immutable controlled engineering-diagram document set
   * @param conventionRegister evidence-bearing project symbol conventions
   * @param routingMode connection-routing behavior
   */
  public NativeEngineeringDiagramRenderer(EngineeringDiagramDocumentSet documentSet,
      EngineeringDiagramConventionRegister conventionRegister, RoutingMode routingMode) {
    this(documentSet, SheetFormat.A3_LANDSCAPE, conventionRegister, routingMode);
  }

  /**
   * Creates a native renderer with explicit sheet geometry and project symbol conventions.
   *
   * <p>
   * An empty convention register preserves the legacy rectangle bytes. A non-empty register applies only its exact
   * canonical-node-kind mappings and reports every visible unmapped node through a structured fallback diagnostic.
   * Generic renderer-native shapes do not claim standards conformance or drawing approval.
   * </p>
   *
   * @param documentSet immutable controlled engineering-diagram document set
   * @param format paper geometry
   * @param conventionRegister evidence-bearing project symbol conventions
   */
  public NativeEngineeringDiagramRenderer(EngineeringDiagramDocumentSet documentSet, SheetFormat format,
      EngineeringDiagramConventionRegister conventionRegister) {
    this(documentSet, format, conventionRegister, RoutingMode.LEGACY_CENTER);
  }

  /**
   * Creates a renderer with explicit sheet geometry, project symbol conventions and routing behavior.
   *
   * @param documentSet immutable controlled engineering-diagram document set
   * @param format paper geometry
   * @param conventionRegister evidence-bearing project symbol conventions
   * @param routingMode connection-routing behavior
   */
  public NativeEngineeringDiagramRenderer(EngineeringDiagramDocumentSet documentSet, SheetFormat format,
      EngineeringDiagramConventionRegister conventionRegister, RoutingMode routingMode) {
    this(documentSet, format, conventionRegister, routingMode, null);
  }

  /**
   * Creates a renderer with an optional source-linked, review-required P&amp;ID proposal overlay.
   *
   * <p>
   * The overlay is a compact graphical projection of the immutable engineering registers. It does not modify the
   * canonical process topology, qualify project symbols, or approve any proposal for design, safety, or construction. A
   * null register preserves the existing PFD and legacy renderer bytes.
   * </p>
   *
   * @param documentSet immutable controlled engineering-diagram document set
   * @param format paper geometry
   * @param conventionRegister evidence-bearing project symbol conventions
   * @param routingMode connection-routing behavior
   * @param pidRegisters source-linked P&amp;ID proposal registers, or null
   */
  public NativeEngineeringDiagramRenderer(EngineeringDiagramDocumentSet documentSet, SheetFormat format,
      EngineeringDiagramConventionRegister conventionRegister, RoutingMode routingMode,
      EngineeringDiagramPidRegisters pidRegisters) {
    this(documentSet, format, conventionRegister, routingMode, pidRegisters, false);
  }

  /**
   * Creates a renderer with optional topology-ordered process symbols and separate proposal-function panels.
   *
   * <p>
   * Proposal panels retain all source identities and functional links without inventing physical process branches for
   * unimplemented devices. Existing constructors preserve the legacy overlay presentation.
   * </p>
   *
   * @param documentSet controlled semantic documents
   * @param format paper geometry
   * @param conventionRegister project symbol conventions
   * @param routingMode physical connection routing
   * @param pidRegisters source-linked proposal registers
   * @param professionalPidLayout whether to separate process topology from unimplemented proposal functions
   */
  public NativeEngineeringDiagramRenderer(EngineeringDiagramDocumentSet documentSet, SheetFormat format,
      EngineeringDiagramConventionRegister conventionRegister, RoutingMode routingMode,
      EngineeringDiagramPidRegisters pidRegisters, boolean professionalPidLayout) {
    if (documentSet == null) {
      throw new IllegalArgumentException("documentSet must not be null");
    }
    if (format == null) {
      throw new IllegalArgumentException("format must not be null");
    }
    if (conventionRegister == null) {
      throw new IllegalArgumentException("conventionRegister must not be null");
    }
    if (routingMode == null) {
      throw new IllegalArgumentException("routingMode must not be null");
    }
    if (pidRegisters != null
        && !documentSet.getSourceGraphFingerprint().equals(pidRegisters.getSourceGraphFingerprint())) {
      throw new IllegalArgumentException("P&ID registers must identify the rendered canonical source graph");
    }
    this.documentSet = documentSet;
    this.format = format;
    this.conventionRegister = conventionRegister;
    this.routingMode = routingMode;
    this.pidRegisters = pidRegisters;
    this.professionalPidLayout = professionalPidLayout;
  }

  /**
   * Renders every controlled sheet to native SVG and the drawing set to one multi-page native PDF.
   *
   * @return deterministic rendering result
   */
  public Result render() {
    List<Diagnostic> diagnostics = new ArrayList<Diagnostic>();
    addDocumentDiagnostics(diagnostics);
    Map<String, SemanticObject> objects = objectsById();
    addConventionDiagnostics(objects, diagnostics);
    List<Page> pages = new ArrayList<Page>();
    for (Drawing drawing : documentSet.getDrawings()) {
      List<Sheet> sheets = new ArrayList<Sheet>(drawing.getSheets());
      Collections.sort(sheets, new Comparator<Sheet>() {
        @Override
        public int compare(Sheet left, Sheet right) {
          String first = left.getNumber();
          String second = right.getNumber();
          boolean firstNumeric = first.matches("[0-9]+");
          boolean secondNumeric = second.matches("[0-9]+");
          int order = firstNumeric && secondNumeric
              ? new java.math.BigInteger(first).compareTo(new java.math.BigInteger(second))
              : firstNumeric != secondNumeric ? (firstNumeric ? -1 : 1) : first.compareTo(second);
          return order == 0 ? left.getId().compareTo(right.getId()) : order;
        }
      });
      for (Sheet sheet : sheets) {
        pages.add(buildPage(drawing, sheet, objects, diagnostics));
      }
    }
    Map<String, String> svg = new LinkedHashMap<String, String>();
    Map<String, String> visualFingerprints = new LinkedHashMap<String, String>();
    for (Page page : pages) {
      svg.put(page.sheetId, toSvg(page));
      visualFingerprints.put(page.sheetId, visualFingerprint(page));
    }
    return new Result(svg, toPdf(pages), visualFingerprints, diagnostics,
        routingMode == RoutingMode.FIXED_PORT_ORTHOGONAL);
  }

  /**
   * Serializes the source-backed professional scene through the shared native vector writers.
   *
   * @param pages controlled paper scenes
   * @param diagnostics actual scene assessment
   * @param performedChecks checks performed by this scene builder
   * @return deterministic SVG/PDF drawing set
   */
  Result renderScenes(List<Page> pages, List<Diagnostic> diagnostics, List<String> performedChecks) {
    Map<String, String> svg = new LinkedHashMap<String, String>();
    Map<String, String> fingerprints = new LinkedHashMap<String, String>();
    for (Page page : pages) {
      svg.put(page.sheetId, toSvg(page));
      fingerprints.put(page.sheetId, visualFingerprint(page));
    }
    Result result = new Result(svg, toPdf(pages), fingerprints, diagnostics, true);
    result.explicitChecks = Collections.unmodifiableList(new ArrayList<String>(performedChecks));
    return result;
  }

  /**
   * Creates a scene diagnostic without exposing mutable rendering state.
   *
   * @param severity finding severity
   * @param code stable finding code
   * @param message finding description
   * @param subjectId controlled subject
   * @return finding
   */
  static Diagnostic sceneDiagnostic(Severity severity, String code, String message, String subjectId) {
    return diagnostic(severity, code, message, subjectId);
  }

  /**
   * Writes one SVG file per stable sheet ID.
   *
   * @param directory target directory
   * @return stable sheet-ID-to-path map
   * @throws IOException when output cannot be written
   */
  public Map<String, Path> exportSvg(Path directory) throws IOException {
    if (directory == null) {
      throw new IllegalArgumentException("directory must not be null");
    }
    Result result = render();
    Files.createDirectories(directory);
    Map<String, Path> paths = new LinkedHashMap<String, Path>();
    for (Map.Entry<String, String> entry : result.getSvgBySheetId().entrySet()) {
      Path path = directory.resolve(fileName(entry.getKey()) + ".svg");
      Files.write(path, entry.getValue().getBytes(StandardCharsets.UTF_8));
      paths.put(entry.getKey(), path);
    }
    return Collections.unmodifiableMap(paths);
  }

  /**
   * Writes one deterministic multi-page native PDF drawing set.
   *
   * @param path target PDF path
   * @throws IOException when output cannot be written
   */
  public void exportPdf(Path path) throws IOException {
    if (path == null) {
      throw new IllegalArgumentException("path must not be null");
    }
    Path parent = path.toAbsolutePath().getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    Files.write(path, render().getPdf());
  }

  private Page buildPage(Drawing drawing, Sheet sheet, Map<String, SemanticObject> objects,
      List<Diagnostic> diagnostics) {
    Page page = new Page(sheet.getId(), format.getWidthMillimetres(), format.getHeightMillimetres());
    page.svgSourceGroups = professionalPidLayout || drawing.getContentProfile() == ContentProfile.BFD
        || drawing.getContentProfile() == ContentProfile.PFD;
    page.terminalFlowArrows = professionalPidLayout || drawing.getContentProfile() == ContentProfile.BFD
        || drawing.getContentProfile() == ContentProfile.PFD;
    boolean automaticFlowDiagramLayout = !professionalPidLayout && sheet.getPinnedPositions().isEmpty()
        && (drawing.getContentProfile() == ContentProfile.BFD || drawing.getContentProfile() == ContentProfile.PFD);
    double contentRight = page.width - CONTENT_LEFT;
    double contentBottom = page.height - TITLE_BLOCK_HEIGHT - 7.0;
    page.commands
        .add(Command.rect(8.0, 8.0, page.width - 16.0, page.height - 16.0, "#1f2937", "none", 0.5, "sheet-border", ""));
    Command title = Command.text(12.0, 17.0, 4.2, documentSet.getTitle(), "#111827", "document-title", "");
    title.bold = professionalPidLayout;
    page.commands.add(title);
    page.commands.add(Command.text(page.width - 12.0, 17.0, 2.7,
        drawing.getContentProfile().name() + " / " + format.name(), "#374151", "sheet-format", "end"));

    addOverviewRegions(page, drawing, sheet, objects, contentBottom, diagnostics);

    Map<String, Point> positions = layoutPositions(sheet, objects, contentRight, contentBottom,
        automaticFlowDiagramLayout, diagnostics);
    addDrawingQualityDiagnostics(sheet, objects, positions, page.width, contentBottom, diagnostics);
    Map<String, OffPageConnector> connectors = new TreeMap<String, OffPageConnector>();
    for (OffPageConnector connector : sheet.getOffPageConnectors()) {
      connectors.put(connector.getSemanticConnectionId(), connector);
    }
    Map<String, ProtectedRoute> protectedRoutes = new TreeMap<String, ProtectedRoute>();
    for (ProtectedRoute route : sheet.getProtectedRoutes()) {
      protectedRoutes.put(route.getSemanticConnectionId(), route);
      if (!insideAll(route.getWaypoints(), page.width, contentBottom)) {
        diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_ROUTE_OUTSIDE_SHEET",
            "Protected route contains a waypoint outside the drawable sheet area and is retained unchanged",
            route.getSemanticConnectionId()));
      }
    }
    Map<String, Point> endpointAnchors = routingMode == RoutingMode.FIXED_PORT_ORTHOGONAL
        ? fixedPortAnchors(sheet, positions, objects, diagnostics)
        : Collections.<String, Point>emptyMap();
    Map<String, Double> routeLanes = routingMode == RoutingMode.FIXED_PORT_ORTHOGONAL
        ? parallelRouteLanes(sheet, objects)
        : Collections.<String, Double>emptyMap();
    Map<String, Point> connectorPoints = offPageConnectorPoints(sheet, positions, endpointAnchors, objects,
        contentRight, contentBottom);

    List<String> ids = new ArrayList<String>(sheet.getObjectNodeIds());
    Collections.sort(ids);
    for (String id : ids) {
      SemanticObject object = objects.get(id);
      if (object == null) {
        diagnostics.add(diagnostic(Severity.ERROR, "DIAGRAM_RENDER_BROKEN_OBJECT_REFERENCE",
            "Controlled sheet references a semantic object that is absent from the document set", id));
      } else if (isConnection(object.getKind())) {
        addConnection(page, object, positions, endpointAnchors, connectors.get(id), protectedRoutes.get(id), objects,
            connectorPoints, contentBottom, routeLanes.containsKey(id) ? routeLanes.get(id).doubleValue() : 0.0,
            diagnostics);
      }
    }
    Map<String, String> sheetNumberById = new TreeMap<String, String>();
    for (Sheet controlledSheet : drawing.getSheets()) {
      sheetNumberById.put(controlledSheet.getId(), controlledSheet.getNumber());
    }
    for (OffPageConnector connector : sheet.getOffPageConnectors()) {
      addOffPageConnector(page, connector, connectorPoints.get(connector.getId()), objects, sheetNumberById);
    }
    for (String id : ids) {
      SemanticObject object = objects.get(id);
      Point position = positions.get(id);
      if (object != null && position != null && isDrawableObject(object)) {
        addObject(page, object, position);
      }
    }
    addPortMarkers(page, endpointAnchors);
    addPidProposalOverlay(page, objects, positions);
    addTitleBlock(page, drawing, sheet);
    addRouteQualityDiagnostics(page, positions, diagnostics);
    addCompletedSceneDiagnostics(page, positions, diagnostics);
    return page;
  }

  private static void addCompletedSceneDiagnostics(Page page, Map<String, Point> positions,
      List<Diagnostic> diagnostics) {
    List<Command> text = new ArrayList<Command>();
    List<Command> shapes = new ArrayList<Command>();
    Map<String, String> emittedRoutes = new TreeMap<String, String>();
    for (Command command : page.commands) {
      if (command.id.isEmpty() || "sheet-border".equals(command.id)) {
        continue;
      }
      double[] bounds = commandBounds(command);
      if (bounds[0] < 8.0 || bounds[1] < 8.0 || bounds[2] > page.width - 8.0 || bounds[3] > page.height - 8.0) {
        diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_SCENE_CLIPPED",
            "Completed scene element crosses the sheet border (text bounds are estimated)", command.id));
      }
      if ("text".equals(command.type)) {
        text.add(command);
      } else if ("polyline".equals(command.type)) {
        String signature = command.toSvg();
        if (emittedRoutes.put(signature, command.id) != null) {
          diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_DUPLICATE_ROUTE",
              "Completed scene repeats the same route geometry and semantic identity", command.id));
        }
        if (command.id.startsWith("pid-signal:")) {
          for (Map.Entry<String, Point> object : positions.entrySet()) {
            if (polylineIntersectsObject(command.points, object.getValue(), 0.0001)) {
              diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_SCENE_SIGNAL_OBJECT_COLLISION",
                  "P&ID signal traverses object envelope " + object.getKey(), command.id));
            }
          }
        }
      } else if (command.id.startsWith("pid-proposal:")) {
        shapes.add(command);
      }
    }
    for (int index = 0; index < text.size(); index++) {
      Command label = text.get(index);
      double[] bounds = commandBounds(label);
      for (int otherIndex = index + 1; otherIndex < text.size(); otherIndex++) {
        Command other = text.get(otherIndex);
        if (boundsOverlap(bounds, commandBounds(other))) {
          diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_SCENE_TEXT_COLLISION",
              "Estimated text bounds overlap " + other.id, label.id));
        }
      }
      for (Command command : page.commands) {
        if (!"polyline".equals(command.type) || command.id.equals(label.id) || command.id.isEmpty()) {
          continue;
        }
        if (polylineIntersectsRectangle(command.points, bounds[0], bounds[2], bounds[1], bounds[3])) {
          diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_SCENE_TEXT_ROUTE_COLLISION",
              "Estimated text bounds intersect route, signal or attachment " + command.id, label.id));
        }
      }
      for (Command shape : shapes) {
        if (boundsOverlap(bounds, commandBounds(shape))) {
          diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_SCENE_TEXT_SYMBOL_COLLISION",
              "Estimated text bounds overlap P&ID proposal marker " + shape.id, label.id));
        }
      }
    }
    for (Command shape : shapes) {
      double[] bounds = commandBounds(shape);
      for (Map.Entry<String, Point> object : positions.entrySet()) {
        Point center = object.getValue();
        if (boundsOverlap(bounds, new double[] {center.x - OBJECT_WIDTH / 2.0, center.y - OBJECT_HEIGHT / 2.0,
            center.x + OBJECT_WIDTH / 2.0, center.y + OBJECT_HEIGHT / 2.0})) {
          diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_SCENE_PROPOSAL_OBJECT_COLLISION",
              "P&ID proposal marker overlaps object envelope " + object.getKey(), shape.id));
        }
      }
      for (RouteView route : page.routes) {
        if (polylineIntersectsRectangle(route.points, bounds[0] + 0.0001, bounds[2] - 0.0001, bounds[1] + 0.0001,
            bounds[3] - 0.0001)) {
          diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_SCENE_PROPOSAL_ROUTE_COLLISION",
              "Unbound P&ID proposal marker overlaps process route " + route.connectionId, shape.id));
        }
      }
    }
  }

  private static double[] commandBounds(Command command) {
    if ("text".equals(command.type)) {
      double width = estimatedTextWidth(command.text, command.size);
      double left = "middle".equals(command.anchor) ? command.x - width / 2.0
          : "end".equals(command.anchor) ? command.x - width : command.x;
      return new double[] {left, command.y - command.size / 2.0, left + width, command.y + command.size / 2.0};
    }
    if ("rect".equals(command.type)) {
      return new double[] {command.x, command.y, command.x + command.width, command.y + command.height};
    }
    double left = Double.POSITIVE_INFINITY;
    double top = Double.POSITIVE_INFINITY;
    double right = Double.NEGATIVE_INFINITY;
    double bottom = Double.NEGATIVE_INFINITY;
    for (Point point : command.points) {
      left = Math.min(left, point.x);
      top = Math.min(top, point.y);
      right = Math.max(right, point.x);
      bottom = Math.max(bottom, point.y);
    }
    return new double[] {left, top, right, bottom};
  }

  private static boolean boundsOverlap(double[] first, double[] second) {
    return first[0] < second[2] && second[0] < first[2] && first[1] < second[3] && second[1] < first[3];
  }

  private void addOverviewRegions(Page page, Drawing drawing, Sheet overview, Map<String, SemanticObject> objects,
      double contentBottom, List<Diagnostic> diagnostics) {
    if (overview.getOverviewRegions().isEmpty()) {
      return;
    }
    double firstRegionTop = Double.MAX_VALUE;
    for (SheetOverviewRegion region : overview.getOverviewRegions()) {
      firstRegionTop = Math.min(firstRegionTop, region.getY());
    }
    page.commands.add(Command.text(page.width / 2.0, Math.max(CONTENT_TOP + 10.0, firstRegionTop - 14.0), 3.0,
        "CONTROLLED SHEET INDEX - NOT PROCESS CONNECTIVITY", "#475569", "overview-index-boundary", "middle"));
    Map<String, Sheet> sheetsByKey = new TreeMap<String, Sheet>();
    for (Sheet candidate : drawing.getSheets()) {
      sheetsByKey.put(candidate.getKey(), candidate);
    }
    for (SheetOverviewRegion region : overview.getOverviewRegions()) {
      Sheet target = sheetsByKey.get(region.getTargetSheetKey());
      String regionId = "overview-region:" + overview.getId() + ":" + region.getTargetSheetKey();
      if (target == null) {
        diagnostics.add(diagnostic(Severity.ERROR, "DIAGRAM_RENDER_UNKNOWN_OVERVIEW_TARGET",
            "Controlled overview region references a target sheet absent from the drawing", regionId));
        continue;
      }
      if (region.getX() < 8.0 || region.getY() < CONTENT_TOP || region.getX() + region.getWidth() > page.width - 8.0
          || region.getY() + region.getHeight() > contentBottom) {
        diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_OVERVIEW_REGION_OUTSIDE_SHEET",
            "Controlled overview region intersects the sheet border, header, or title-block area", regionId));
      }
      page.commands.add(Command.rect(region.getX(), region.getY(), region.getWidth(), region.getHeight(), "#64748b",
          "#f8fafc", 0.7, regionId, "4 2"));
      page.commands.add(Command.text(region.getX() + 8.0, region.getY() + 12.0, 3.3,
          "SHEET " + target.getNumber() + " - " + target.getTitle(), "#0f172a", regionId + ":title", ""));
      page.commands.add(Command.text(region.getX() + 8.0, region.getY() + 22.0, 2.2,
          region.getEvidenceState().name() + " CONTROLLED LAYOUT INDEX", "#64748b", regionId + ":evidence", ""));

      List<String> equipmentLabels = new ArrayList<String>();
      for (String objectId : target.getObjectNodeIds()) {
        SemanticObject object = objects.get(objectId);
        if (object != null && object.getKind() == EngineeringNode.Kind.EQUIPMENT) {
          equipmentLabels.add(displayLabel(object));
        }
      }
      Collections.sort(equipmentLabels);
      int rows = Math.max(1, (equipmentLabels.size() + 1) / 2);
      double rowSpacing = rows == 1 ? 0.0 : Math.min(32.0, (region.getHeight() - 76.0) / (rows - 1));
      for (int index = 0; index < equipmentLabels.size(); index++) {
        int column = index / rows;
        int row = index % rows;
        double x = region.getX() + 12.0 + column * (region.getWidth() / 2.0);
        double y = region.getY() + 42.0 + row * rowSpacing;
        page.commands
            .add(Command.text(x, y, 3.2, equipmentLabels.get(index), "#1f2937", regionId + ":equipment:" + index, ""));
      }
      page.commands.add(Command.text(region.getX() + 8.0, region.getY() + region.getHeight() - 10.0, 2.3,
          equipmentLabels.size() + " CANONICAL EQUIPMENT OBJECTS - SEE REFERENCED SHEET", "#475569",
          regionId + ":count", ""));
    }
  }

  private void addDocumentDiagnostics(List<Diagnostic> diagnostics) {
    for (EngineeringDiagramDocumentSet.Diagnostic source : documentSet.getDiagnostics()) {
      Severity severity = Severity.INFO;
      if (source.getSeverity() == EngineeringDiagramDocumentSet.Severity.WARNING) {
        severity = Severity.WARNING;
      } else if (source.getSeverity() == EngineeringDiagramDocumentSet.Severity.ERROR) {
        severity = Severity.ERROR;
      }
      diagnostics.add(diagnostic(severity, source.getCode(), source.getMessage(), source.getSubjectId()));
    }
  }

  private void addConventionDiagnostics(Map<String, SemanticObject> objects, List<Diagnostic> diagnostics) {
    if (conventionRegister.isEmpty()) {
      return;
    }
    Map<String, SemanticObject> visibleObjects = new TreeMap<String, SemanticObject>();
    for (Drawing drawing : documentSet.getDrawings()) {
      for (Sheet sheet : drawing.getSheets()) {
        for (String objectId : sheet.getObjectNodeIds()) {
          SemanticObject object = objects.get(objectId);
          if (object != null && isDrawableObject(object)) {
            visibleObjects.put(objectId, object);
          }
        }
      }
    }
    for (SemanticObject object : visibleObjects.values()) {
      SymbolConvention convention = conventionRegister.getSymbolConvention(object.getKind());
      if (convention == null) {
        diagnostics.add(
            diagnostic(Severity.WARNING, "DIAGRAM_RENDER_SYMBOL_FALLBACK", "No project symbol convention exists for "
                + object.getKind().name() + "; the legacy rectangle fallback was retained", object.getId()));
      } else if (convention.getEvidenceState() == EvidenceState.PROPOSED) {
        diagnostics.add(diagnostic(Severity.INFO, "DIAGRAM_RENDER_SYMBOL_CONVENTION_PROPOSAL",
            "Project symbol convention is proposed and does not imply standards qualification or drawing approval",
            object.getId()));
      }
    }
  }

  private void addDrawingQualityDiagnostics(Sheet sheet, Map<String, SemanticObject> objects,
      Map<String, Point> positions, double pageWidth, double contentBottom, List<Diagnostic> diagnostics) {
    List<String> drawableIds = new ArrayList<String>();
    for (String id : sheet.getObjectNodeIds()) {
      SemanticObject object = objects.get(id);
      if (object != null && isDrawableObject(object) && positions.containsKey(id)) {
        drawableIds.add(id);
      }
    }
    Collections.sort(drawableIds);
    for (int index = 0; index < drawableIds.size(); index++) {
      String id = drawableIds.get(index);
      SemanticObject object = objects.get(id);
      Point position = positions.get(id);
      if (!objectInside(position, pageWidth, contentBottom)) {
        diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_OBJECT_CLIPPED",
            "Rendered object boundary intersects the sheet border, document header, or title-block area", id));
      }
      String label = displayLabel(object);
      if (estimatedTextWidth(label, primaryTextSize(object)) > OBJECT_WIDTH - 4.0) {
        diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_LABEL_OVERFLOW",
            "Primary object label exceeds the available symbol width and requires drawing review", id));
      }
      for (int otherIndex = index + 1; otherIndex < drawableIds.size(); otherIndex++) {
        String otherId = drawableIds.get(otherIndex);
        if (overlaps(position, positions.get(otherId))) {
          diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_OBJECT_COLLISION",
              "Rendered object overlaps semantic object " + otherId, id));
        }
      }
    }
  }

  private Map<String, Point> layoutPositions(Sheet sheet, Map<String, SemanticObject> objects, double contentRight,
      double contentBottom, boolean automaticFlowDiagramLayout, List<Diagnostic> diagnostics) {
    Map<String, Point> result = new TreeMap<String, Point>();
    for (PinnedPosition pinned : sheet.getPinnedPositions()) {
      result.put(pinned.getSemanticObjectId(), new Point(pinned.getX(), pinned.getY()));
      if (!inside(pinned.getX(), pinned.getY(), format.getWidthMillimetres(), contentBottom)) {
        diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_PIN_OUTSIDE_SHEET",
            "Pinned millimetre position is outside the drawable sheet area and is retained unchanged",
            pinned.getSemanticObjectId()));
      }
    }
    List<String> automatic = new ArrayList<String>();
    for (String id : sheet.getObjectNodeIds()) {
      SemanticObject object = objects.get(id);
      if (object != null && isDrawableObject(object) && !result.containsKey(id)) {
        automatic.add(id);
      }
    }
    if (professionalPidLayout || automaticFlowDiagramLayout) {
      automatic = topologyOrderedObjects(automatic, sheet, objects);
    } else {
      Collections.sort(automatic);
    }
    if (automaticFlowDiagramLayout && !automatic.isEmpty()) {
      addAutomaticFlowDiagramPositions(automatic, sheet, objects, contentRight, contentBottom, result, diagnostics);
      return result;
    }
    double horizontalSpacing = professionalPidLayout ? 110.0 : 62.0;
    int columns = Math.max(1, (int) Math.floor((contentRight - CONTENT_LEFT) / horizontalSpacing));
    columns = Math.min(columns, Math.max(1, automatic.size()));
    int rows = automatic.isEmpty() ? 0 : (automatic.size() + columns - 1) / columns;
    double firstRowY = automaticFlowDiagramLayout
        ? (CONTENT_TOP + OBJECT_HEIGHT / 2.0 + contentBottom - OBJECT_HEIGHT / 2.0 - (rows - 1) * 34.0) / 2.0
        : CONTENT_TOP + (professionalPidLayout ? 38.0 : 18.0);
    for (int index = 0; index < automatic.size(); index++) {
      int column = index % columns;
      int row = index / columns;
      int rowStart = row * columns;
      int rowSize = Math.min(columns, automatic.size() - rowStart);
      double x;
      if (automaticFlowDiagramLayout) {
        double rowWidth = (rowSize - 1) * horizontalSpacing;
        double rowLeft = (CONTENT_LEFT + contentRight - rowWidth) / 2.0;
        x = rowLeft + column * horizontalSpacing;
      } else {
        x = CONTENT_LEFT + (professionalPidLayout ? 42.0 : 24.0) + column * horizontalSpacing;
      }
      double y = firstRowY + row * 34.0;
      if (y > contentBottom - OBJECT_HEIGHT) {
        diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_AUTO_LAYOUT_OVERFLOW",
            "Automatic grid placement exceeds the drawable area; manual sheet assignment or pinned layout is needed",
            automatic.get(index)));
      }
      result.put(automatic.get(index), new Point(x, y));
    }
    return result;
  }

  /**
   * Places unpinned flow-diagram objects in directed topology layers.
   *
   * <p>
   * Every source therefore shares the leftmost layer even when the sheet contains disconnected production and injection
   * trains. Successors advance one layer to the right. Members of each layer are centred vertically in deterministic
   * order. Cycles retain the deterministic order returned by {@link #topologyOrderedObjects(List, Sheet, Map)} and are
   * assigned the first layer that can be established from already ranked predecessors.
   * </p>
   *
   * @param automatic topology-ordered unpinned drawable identities
   * @param sheet controlled sheet
   * @param objects semantic source objects
   * @param contentRight right edge of drawable content
   * @param contentBottom bottom edge of drawable content
   * @param result destination positions, including any reviewed pinned positions
   * @param diagnostics destination diagnostics
   */
  private static void addAutomaticFlowDiagramPositions(List<String> automatic, Sheet sheet,
      Map<String, SemanticObject> objects, double contentRight, double contentBottom, Map<String, Point> result,
      List<Diagnostic> diagnostics) {
    Map<String, java.util.Set<String>> predecessors = topologyPredecessors(automatic, sheet, objects);
    Map<String, Integer> layerById = new TreeMap<String, Integer>();
    Map<Integer, List<String>> idsByLayer = new TreeMap<Integer, List<String>>();
    int maximumLayer = 0;
    for (String id : automatic) {
      int layer = 0;
      for (String predecessor : predecessors.get(id)) {
        Integer predecessorLayer = layerById.get(predecessor);
        if (predecessorLayer != null) {
          layer = Math.max(layer, predecessorLayer.intValue() + 1);
        }
      }
      layerById.put(id, Integer.valueOf(layer));
      if (!idsByLayer.containsKey(Integer.valueOf(layer))) {
        idsByLayer.put(Integer.valueOf(layer), new ArrayList<String>());
      }
      idsByLayer.get(Integer.valueOf(layer)).add(id);
      maximumLayer = Math.max(maximumLayer, layer);
    }
    double availableWidth = contentRight - CONTENT_LEFT;
    double horizontalSpacing = 0.0;
    double totalWidth = 0.0;
    if (maximumLayer > 0) {
      totalWidth = Math.min(availableWidth, Math.max(maximumLayer * 62.0, availableWidth * 0.5));
      horizontalSpacing = totalWidth / maximumLayer;
    }
    double firstX = (CONTENT_LEFT + contentRight - totalWidth) / 2.0;
    double verticalSpacing = OBJECT_HEIGHT + 8.0;
    for (Map.Entry<Integer, List<String>> entry : idsByLayer.entrySet()) {
      List<String> ids = entry.getValue();
      double totalHeight = (ids.size() - 1) * verticalSpacing;
      double firstY = (CONTENT_TOP + OBJECT_HEIGHT / 2.0 + contentBottom - OBJECT_HEIGHT / 2.0 - totalHeight) / 2.0;
      for (int index = 0; index < ids.size(); index++) {
        double x = firstX + entry.getKey().intValue() * horizontalSpacing;
        double y = firstY + index * verticalSpacing;
        if (x < CONTENT_LEFT || x > contentRight || y > contentBottom - OBJECT_HEIGHT) {
          diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_AUTO_LAYOUT_OVERFLOW",
              "Automatic topology-layer placement exceeds the drawable area; manual sheet assignment or pinned layout is needed",
              ids.get(index)));
        }
        result.put(ids.get(index), new Point(x, y));
      }
    }
  }

  /**
   * Orders automatic drawable symbols by the actual directed source topology, retaining deterministic cycle handling.
   *
   * @param automatic unpinned drawable identities
   * @param sheet controlled sheet
   * @param objects semantic source objects
   * @return deterministic topological order, with cyclic remainder retained
   */
  private static List<String> topologyOrderedObjects(List<String> automatic, Sheet sheet,
      Map<String, SemanticObject> objects) {
    java.util.Set<String> remaining = new java.util.TreeSet<String>(automatic);
    Map<String, java.util.Set<String>> predecessors = topologyPredecessors(automatic, sheet, objects);
    List<String> result = new ArrayList<String>();
    while (!remaining.isEmpty()) {
      String next = null;
      for (String id : remaining) {
        if (predecessors.get(id).isEmpty()) {
          next = id;
          break;
        }
      }
      if (next == null) {
        next = remaining.iterator().next();
      }
      remaining.remove(next);
      result.add(next);
      for (java.util.Set<String> values : predecessors.values()) {
        values.remove(next);
      }
    }
    return result;
  }

  /**
   * Collects directed predecessors between unpinned drawable objects.
   *
   * @param automatic unpinned drawable identities
   * @param sheet controlled sheet
   * @param objects semantic source objects
   * @return predecessor identities keyed by drawable identity
   */
  private static Map<String, java.util.Set<String>> topologyPredecessors(List<String> automatic, Sheet sheet,
      Map<String, SemanticObject> objects) {
    java.util.Set<String> automaticIds = new java.util.TreeSet<String>(automatic);
    Map<String, java.util.Set<String>> predecessors = new TreeMap<String, java.util.Set<String>>();
    for (String id : automatic) {
      predecessors.put(id, new java.util.TreeSet<String>());
    }
    for (String id : sheet.getObjectNodeIds()) {
      SemanticObject connection = objects.get(id);
      if (connection == null || connection.getKind() != EngineeringNode.Kind.PIPE_SEGMENT) {
        continue;
      }
      String source = endpointOwnerId(connection, "sourceEndpointId", objects);
      String target = endpointOwnerId(connection, "targetEndpointId", objects);
      if (automaticIds.contains(source) && predecessors.containsKey(target) && !source.equals(target)) {
        predecessors.get(target).add(source);
      }
    }
    return predecessors;
  }

  private Map<String, Point> fixedPortAnchors(Sheet sheet, Map<String, Point> positions,
      Map<String, SemanticObject> objects, List<Diagnostic> diagnostics) {
    Map<String, List<String>> anchorKeysByOwnerSide = new TreeMap<String, List<String>>();
    List<String> connectionIds = new ArrayList<String>(sheet.getObjectNodeIds());
    Collections.sort(connectionIds);
    for (String connectionId : connectionIds) {
      SemanticObject connection = objects.get(connectionId);
      if (connection == null || !isConnection(connection.getKind())) {
        continue;
      }
      collectPortAnchor(connection, "sourceEndpointId", true, positions, objects, anchorKeysByOwnerSide, diagnostics);
      collectPortAnchor(connection, "targetEndpointId", false, positions, objects, anchorKeysByOwnerSide, diagnostics);
    }
    Map<String, Point> result = new TreeMap<String, Point>();
    for (Map.Entry<String, List<String>> entry : anchorKeysByOwnerSide.entrySet()) {
      List<String> keys = entry.getValue();
      Collections.sort(keys);
      String[] ownerAndSide = entry.getKey().split("\\|", 2);
      Point owner = positions.get(ownerAndSide[0]);
      PortSide side = PortSide.valueOf(ownerAndSide[1]);
      boolean horizontal = side == PortSide.EAST || side == PortSide.WEST;
      double span = horizontal ? OBJECT_HEIGHT : OBJECT_WIDTH;
      double spacing = keys.size() <= 1 ? 0.0 : Math.min(3.0, (span - 2.0 * PORT_SLOT_MARGIN) / (keys.size() - 1));
      for (int index = 0; index < keys.size(); index++) {
        double offset = (index - (keys.size() - 1) / 2.0) * spacing;
        result.put(keys.get(index),
            horizontal
                ? new Point(owner.x + (side == PortSide.EAST ? OBJECT_WIDTH / 2.0 : -OBJECT_WIDTH / 2.0),
                    owner.y + offset)
                : new Point(owner.x + offset,
                    owner.y + (side == PortSide.SOUTH ? OBJECT_HEIGHT / 2.0 : -OBJECT_HEIGHT / 2.0)));
      }
    }
    return result;
  }

  private static void collectPortAnchor(SemanticObject connection, String property, boolean source,
      Map<String, Point> positions, Map<String, SemanticObject> objects,
      Map<String, List<String>> anchorKeysByOwnerSide, List<Diagnostic> diagnostics) {
    String endpointId = stringProperty(connection, property, "");
    SemanticObject endpoint = objects.get(endpointId);
    String ownerId = endpoint == null ? "" : stringProperty(endpoint, "ownerNodeId", "");
    if (endpointId.isEmpty() || ownerId.isEmpty()) {
      diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_FIXED_PORT_UNRESOLVED",
          "Canonical endpoint cannot be resolved to an owner symbol; center routing fallback is retained",
          endpointId.isEmpty() ? connection.getId() : endpointId));
      return;
    }
    if (!positions.containsKey(ownerId)) {
      // The peer owner of a valid off-page connection is intentionally absent from this sheet.
      return;
    }
    String role = source ? "source" : "target";
    String anchorKey = endpointId + "|" + role;
    String defaultSide = source ? "EAST" : "WEST";
    SemanticObject ownerObject = objects.get(ownerId);
    if (ownerObject != null && "MATERIAL_BLOCK".equals(ownerObject.getProperties().get("projectionKind"))) {
      Point from = positions.get(endpointOwnerId(connection, "sourceEndpointId", objects));
      Point to = positions.get(endpointOwnerId(connection, "targetEndpointId", objects));
      if (from != null && to != null) {
        if (Math.abs(to.y - from.y) > Math.abs(to.x - from.x)) {
          defaultSide = (to.y > from.y) == source ? "SOUTH" : "NORTH";
        } else if (to.x < from.x) {
          defaultSide = "SOUTH";
        }
      }
    }
    String side = stringProperty(endpoint, "diagramPortSide", defaultSide);
    try {
      PortSide.valueOf(side);
    } catch (IllegalArgumentException ex) {
      diagnostics.add(diagnostic(Severity.ERROR, "DIAGRAM_RENDER_INVALID_PORT_SIDE",
          "diagramPortSide must be NORTH, EAST, SOUTH or WEST", endpointId));
      side = source ? "EAST" : "WEST";
    }
    String groupKey = ownerId + "|" + side;
    List<String> keys = anchorKeysByOwnerSide.get(groupKey);
    if (keys == null) {
      keys = new ArrayList<String>();
      anchorKeysByOwnerSide.put(groupKey, keys);
    }
    if (!keys.contains(anchorKey)) {
      keys.add(anchorKey);
    }
  }

  private static Map<String, Double> parallelRouteLanes(Sheet sheet, Map<String, SemanticObject> objects) {
    Map<String, List<String>> connectionIdsByOwnerPair = new TreeMap<String, List<String>>();
    for (String objectId : sheet.getObjectNodeIds()) {
      SemanticObject connection = objects.get(objectId);
      if (connection == null || !isConnection(connection.getKind())) {
        continue;
      }
      String sourceOwner = endpointOwnerId(connection, "sourceEndpointId", objects);
      String targetOwner = endpointOwnerId(connection, "targetEndpointId", objects);
      String key = sourceOwner + "|" + targetOwner + "|" + stringProperty(connection, "connectionType", "MATERIAL");
      List<String> ids = connectionIdsByOwnerPair.get(key);
      if (ids == null) {
        ids = new ArrayList<String>();
        connectionIdsByOwnerPair.put(key, ids);
      }
      ids.add(connection.getId());
    }
    Map<String, Double> result = new TreeMap<String, Double>();
    for (List<String> ids : connectionIdsByOwnerPair.values()) {
      Collections.sort(ids);
      for (int index = 0; index < ids.size(); index++) {
        result.put(ids.get(index), Double.valueOf((index - (ids.size() - 1) / 2.0) * PARALLEL_LANE_SPACING));
      }
    }
    return result;
  }

  private static void addPortMarkers(Page page, Map<String, Point> endpointAnchors) {
    for (Map.Entry<String, Point> entry : endpointAnchors.entrySet()) {
      Point point = entry.getValue();
      String endpointId = entry.getKey().substring(0, entry.getKey().lastIndexOf('|'));
      page.commands.add(Command.rect(point.x - PORT_MARKER_SIZE / 2.0, point.y - PORT_MARKER_SIZE / 2.0,
          PORT_MARKER_SIZE, PORT_MARKER_SIZE, "#1f2937", "#ffffff", 0.5, endpointId, ""));
    }
  }

  private static Point routedEndpointPosition(SemanticObject connection, String property, boolean source,
      Map<String, Point> positions, Map<String, Point> endpointAnchors, Map<String, SemanticObject> objects) {
    String endpointId = stringProperty(connection, property, "");
    Point fixed = endpointAnchors.get(endpointId + "|" + (source ? "source" : "target"));
    return fixed == null ? endpointPosition(connection, property, positions, objects) : fixed;
  }

  private static double recycleReturnY(Point source, Point target, double contentBottom, double laneOffset) {
    double offset = 14.0 + Math.abs(laneOffset);
    double above = Math.min(source.y, target.y) - offset;
    if (above >= CONTENT_TOP + PORT_SLOT_MARGIN) {
      return above;
    }
    return Math.min(contentBottom - PORT_SLOT_MARGIN, Math.max(source.y, target.y) + offset);
  }

  private static List<Point> obstacleAwareOrthogonalRoute(Point source, Point target, boolean recycle,
      double laneOffset, Map<String, Point> positions, String sourceOwnerId, String targetOwnerId, double contentBottom,
      String label, List<RouteView> routes, double pageWidth) {
    List<List<Point>> candidates = new ArrayList<List<Point>>();
    // Exit each actual nozzle before turning. Geometric target direction is not nozzle direction:
    // a right-to-left return still leaves an east-facing outlet towards the east.
    double clearance = 10.0 + Math.abs(laneOffset) + laneOffset;
    Point sourceExit = portExit(source, positions.get(sourceOwnerId), true, clearance);
    Point targetExit = portExit(target, positions.get(targetOwnerId), false, clearance);
    if (recycle) {
      double returnY = recycleReturnY(source, target, contentBottom, laneOffset);
      candidates.add(Arrays.asList(source, sourceExit, new Point(sourceExit.x, returnY),
          new Point(targetExit.x, returnY), targetExit, target));
    } else {
      double middleX = (sourceExit.x + targetExit.x) / 2.0 + laneOffset;
      candidates.add(Arrays.asList(source, sourceExit, new Point(middleX, sourceExit.y),
          new Point(middleX, targetExit.y), targetExit, target));
    }

    double lower = CONTENT_TOP + OBJECT_HEIGHT;
    double upper = contentBottom - OBJECT_HEIGHT;
    for (int offsetIndex = 0; offsetIndex <= 5; offsetIndex++) {
      Point sourceTurn = portExit(source, positions.get(sourceOwnerId), true, clearance + offsetIndex * 12.0);
      Point targetTurn = portExit(target, positions.get(targetOwnerId), false, clearance + offsetIndex * 12.0);
      for (double channelY = lower; channelY <= upper + 0.0000001; channelY += 12.0) {
        candidates.add(Arrays.asList(source, sourceTurn, new Point(sourceTurn.x, channelY),
            new Point(targetTurn.x, channelY), targetTurn, target));
      }
    }

    List<Point> best = candidates.get(0);
    int bestScore = routeGeometryScore(best, positions, sourceOwnerId, targetOwnerId, pageWidth, contentBottom);
    double bestOverlap = sharedRouteLength(best, routes);
    int bestLabelScore = bestRouteLabelCollisionScore(best, label, positions, routes, pageWidth, contentBottom);
    double bestLength = routeLength(best);
    for (int index = 1; index < candidates.size(); index++) {
      List<Point> candidate = candidates.get(index);
      int score = routeGeometryScore(candidate, positions, sourceOwnerId, targetOwnerId, pageWidth, contentBottom);
      double overlap = sharedRouteLength(candidate, routes);
      int labelScore = bestRouteLabelCollisionScore(candidate, label, positions, routes, pageWidth, contentBottom);
      double length = routeLength(candidate);
      if (score < bestScore || score == bestScore && overlap < bestOverlap
          || score == bestScore && overlap == bestOverlap && labelScore < bestLabelScore
          || score == bestScore && overlap == bestOverlap && labelScore == bestLabelScore && length < bestLength) {
        best = candidate;
        bestScore = score;
        bestOverlap = overlap;
        bestLabelScore = labelScore;
        bestLength = length;
      }
    }
    return best;
  }

  private static double sharedRouteLength(List<Point> points, List<RouteView> routes) {
    double result = 0.0;
    for (RouteView route : routes) {
      for (int i = 1; i < points.size(); i++) {
        Point a = points.get(i - 1);
        Point b = points.get(i);
        for (int j = 1; j < route.points.size(); j++) {
          Point c = route.points.get(j - 1);
          Point d = route.points.get(j);
          if (Math.abs(a.y - b.y) < 0.0001 && Math.abs(c.y - d.y) < 0.0001 && Math.abs(a.y - c.y) < 0.0001) {
            result += Math.max(0.0,
                Math.min(Math.max(a.x, b.x), Math.max(c.x, d.x)) - Math.max(Math.min(a.x, b.x), Math.min(c.x, d.x)));
          } else if (Math.abs(a.x - b.x) < 0.0001 && Math.abs(c.x - d.x) < 0.0001 && Math.abs(a.x - c.x) < 0.0001) {
            result += Math.max(0.0,
                Math.min(Math.max(a.y, b.y), Math.max(c.y, d.y)) - Math.max(Math.min(a.y, b.y), Math.min(c.y, d.y)));
          }
        }
      }
    }
    return result;
  }

  private static Point portExit(Point anchor, Point owner, boolean source, double clearance) {
    if (owner == null) {
      return new Point(anchor.x + (source ? clearance : -clearance), anchor.y);
    }
    double dx = anchor.x - owner.x;
    double dy = anchor.y - owner.y;
    if (Math.abs(dx) / OBJECT_WIDTH >= Math.abs(dy) / OBJECT_HEIGHT) {
      return new Point(anchor.x + (dx >= 0.0 ? clearance : -clearance), anchor.y);
    }
    return new Point(anchor.x, anchor.y + (dy >= 0.0 ? clearance : -clearance));
  }

  private static int routeGeometryScore(List<Point> points, Map<String, Point> positions, String sourceOwnerId,
      String targetOwnerId, double width, double contentBottom) {
    int score = routeObjectIntersectionCount(points, positions, sourceOwnerId, targetOwnerId);
    for (Point point : points) {
      if (!inside(point.x, point.y, width, contentBottom)) {
        score += 10000;
      }
    }
    return score;
  }

  private static int bestRouteLabelCollisionScore(List<Point> points, String label, Map<String, Point> positions,
      List<RouteView> routes, double pageWidth, double contentBottom) {
    if (label == null || label.trim().isEmpty()) {
      return 0;
    }
    Point labelPoint = collisionAwareRouteLabelPoint(points, label, positions, routes, pageWidth, contentBottom);
    return routeLabelCollisionScore(label, labelPoint, positions, routes, pageWidth, contentBottom);
  }

  private static int routeObjectIntersectionCount(List<Point> points, Map<String, Point> positions,
      String sourceOwnerId, String targetOwnerId) {
    int count = 0;
    for (Map.Entry<String, Point> entry : positions.entrySet()) {
      boolean endpoint = entry.getKey().equals(sourceOwnerId) || entry.getKey().equals(targetOwnerId);
      if (polylineIntersectsObject(points, entry.getValue(), endpoint ? 0.0001 : 0.0)) {
        count++;
      }
    }
    return count;
  }

  private static double routeLength(List<Point> points) {
    double result = 0.0;
    for (int index = 1; index < points.size(); index++) {
      result += distance(points.get(index - 1), points.get(index));
    }
    return result;
  }

  private void addConnection(Page page, SemanticObject connection, Map<String, Point> positions,
      Map<String, Point> endpointAnchors, OffPageConnector connector, ProtectedRoute protectedRoute,
      Map<String, SemanticObject> objects, Map<String, Point> connectorPoints, double contentBottom, double laneOffset,
      List<Diagnostic> diagnostics) {
    List<Point> points = new ArrayList<Point>();
    String routeLabel = displayLabel(connection);
    boolean protectedGeometry = protectedRoute != null;
    if (protectedGeometry) {
      for (Waypoint waypoint : protectedRoute.getWaypoints()) {
        points.add(new Point(waypoint.getX(), waypoint.getY()));
      }
    } else {
      Point source = routedEndpointPosition(connection, "sourceEndpointId", true, positions, endpointAnchors, objects);
      Point target = routedEndpointPosition(connection, "targetEndpointId", false, positions, endpointAnchors, objects);
      Point offPage = connector == null ? null : connectorPoints.get(connector.getId());
      if (connector != null && connector.getRole() == EngineeringDiagramDocumentSet.ConnectorRole.SOURCE) {
        target = offPage;
      } else if (connector != null) {
        source = offPage;
      }
      if (source != null && target != null) {
        boolean recycle = Boolean.TRUE.equals(connection.getProperties().get("recycle")) || source.x >= target.x;
        points.addAll(
            routingMode == RoutingMode.FIXED_PORT_ORTHOGONAL
                ? obstacleAwareOrthogonalRoute(source, target, recycle, laneOffset, positions,
                    endpointOwnerId(connection, "sourceEndpointId", objects),
                    endpointOwnerId(connection, "targetEndpointId", objects), contentBottom, routeLabel, page.routes,
                    page.width)
                : Arrays.asList(source, target));
      } else {
        diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_CONNECTION_ENDPOINT_OMITTED",
            "Connection endpoints cannot both be placed on this sheet; the semantic connection remains in the source document",
            connection.getId()));
        return;
      }
    }
    String connectionType = stringProperty(connection, "connectionType", "MATERIAL");
    String color = "#1f2937";
    String dash = "";
    if ("ENERGY".equals(connectionType)) {
      color = "#b45309";
      dash = "4 2";
    } else if ("SIGNAL".equals(connectionType)) {
      color = "#2563eb";
      dash = "2 2";
    }
    int firstCommand = page.commands.size();
    page.commands.add(Command.polyline(points, color, 0.8, dash, connection.getId(), protectedGeometry));
    if (routingMode == RoutingMode.FIXED_PORT_ORTHOGONAL) {
      addFlowArrow(page, points, color, connection.getId(), page.terminalFlowArrows);
    }
    String label = routeLabel;
    if (label == null || label.trim().isEmpty()) {
      diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_CONNECTION_LABEL_MISSING",
          "Rendered connection has no primary label and requires drawing review", connection.getId()));
      label = "";
    }
    Point labelPoint = routingMode == RoutingMode.FIXED_PORT_ORTHOGONAL
        ? collisionAwareRouteLabelPoint(points, label, positions, page.routes, page.width, contentBottom)
        : routeLabelPoint(points);
    if (!label.isEmpty()) {
      page.commands
          .add(Command.text(labelPoint.x, labelPoint.y - 3.0, 2.3, label, color, connection.getId(), "middle"));
    }
    page.routes.add(new RouteView(connection.getId(), points, label, labelPoint,
        endpointOwnerId(connection, "sourceEndpointId", objects),
        endpointOwnerId(connection, "targetEndpointId", objects)));
    annotateSvgGroup(page, firstCommand, "data-stream", connection.getId());
  }

  private void addRouteQualityDiagnostics(Page page, Map<String, Point> positions, List<Diagnostic> diagnostics) {
    List<String> objectIds = new ArrayList<String>(positions.keySet());
    Collections.sort(objectIds);
    for (int routeIndex = 0; routeIndex < page.routes.size(); routeIndex++) {
      RouteView route = page.routes.get(routeIndex);
      for (Point point : route.points) {
        if (!inside(point.x, point.y, page.width, page.height - TITLE_BLOCK_HEIGHT - 7.0)) {
          diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_ROUTE_OUTSIDE_SHEET",
              "Rendered route leaves the drawable sheet area", route.connectionId));
          break;
        }
      }
      for (String objectId : objectIds) {
        Point objectPosition = positions.get(objectId);
        boolean endpointOwner = objectId.equals(route.sourceOwnerId) || objectId.equals(route.targetOwnerId);
        if (endpointOwner && routingMode == RoutingMode.FIXED_PORT_ORTHOGONAL
            && polylineIntersectsObject(route.points, objectPosition, 0.0001)) {
          diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_ROUTE_ENDPOINT_INTERSECTION",
              "Rendered route traverses its endpoint symbol envelope " + objectId, route.connectionId));
        }
        if (!endpointOwner && polylineIntersectsObject(route.points, objectPosition)) {
          diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_ROUTE_OBJECT_INTERSECTION",
              "Rendered connection route intersects non-endpoint semantic object " + objectId, route.connectionId));
        }
        if (!route.label.isEmpty() && labelIntersectsObject(route.label, route.labelPoint, objectPosition)) {
          diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_ROUTE_LABEL_OBJECT_COLLISION",
              "Rendered connection label overlaps semantic object " + objectId, route.connectionId));
        }
      }
      for (int otherIndex = routeIndex + 1; otherIndex < page.routes.size(); otherIndex++) {
        RouteView other = page.routes.get(otherIndex);
        if (!route.label.isEmpty() && !other.label.isEmpty()
            && labelsOverlap(route.label, route.labelPoint, other.label, other.labelPoint)) {
          diagnostics.add(diagnostic(Severity.WARNING, "DIAGRAM_RENDER_CONNECTION_LABEL_COLLISION",
              "Rendered connection label overlaps connection label " + other.connectionId, route.connectionId));
        }
      }
    }
  }

  private void addOffPageConnector(Page page, OffPageConnector connector, Point point,
      Map<String, SemanticObject> objects, Map<String, String> sheetNumberById) {
    double direction = connector.getRole() == EngineeringDiagramDocumentSet.ConnectorRole.SOURCE ? 1.0 : -1.0;
    List<Point> triangle = Arrays.asList(new Point(point.x, point.y),
        new Point(point.x - direction * 5.0, point.y - 3.0), new Point(point.x - direction * 5.0, point.y + 3.0),
        new Point(point.x, point.y));
    page.commands.add(Command.polyline(triangle, "#111827", 0.7, "", connector.getId(), false));
    String label = offPageLabel(connector, objects, sheetNumberById);
    double textX = point.x - direction * 7.0;
    page.commands.add(Command.text(textX, point.y - 4.0, 2.4, label, "#111827", connector.getId(),
        direction > 0.0 ? "end" : "start"));
  }

  private String offPageLabel(OffPageConnector connector, Map<String, SemanticObject> objects,
      Map<String, String> sheetNumberById) {
    SymbolConvention lineConvention = conventionRegister.getSymbolConvention(EngineeringNode.Kind.LINE);
    if (lineConvention == null || lineConvention.getShape() != SymbolShape.LINE_TERMINAL) {
      return "TO/FROM " + connector.getZoneReference() + " [" + connector.getPeerSheetId() + "]";
    }
    SemanticObject connection = objects.get(connector.getSemanticConnectionId());
    String connectionLabel = connection == null ? connector.getZoneReference() : displayLabel(connection);
    String movement = connector.getRole() == EngineeringDiagramDocumentSet.ConnectorRole.SOURCE ? "TO" : "FROM";
    String peerSheetNumber = sheetNumberById.get(connector.getPeerSheetId());
    if (peerSheetNumber == null || peerSheetNumber.trim().isEmpty()) {
      peerSheetNumber = connector.getPeerSheetId();
    }
    return connectionLabel + " " + movement + " SHEET " + peerSheetNumber;
  }

  private void addObject(Page page, SemanticObject object, Point position) {
    int firstCommand = page.commands.size();
    SymbolConvention convention = conventionRegister.getSymbolConvention(object.getKind());
    SymbolShape shape = convention == null ? SymbolShape.RECTANGLE : convention.getShape();
    String stroke = convention == null ? "#1f2937" : convention.getStrokeColor();
    String fill = convention == null ? (object.getKind() == EngineeringNode.Kind.EQUIPMENT ? "#eef6ee" : "#eff6ff")
        : convention.getFillColor();
    if (shape == SymbolShape.PROCESS_EQUIPMENT) {
      addProcessEquipmentSymbol(page, object, position, stroke, fill);
    } else if (shape == SymbolShape.LINE_TERMINAL) {
      addLineTerminalSymbol(page, object, position, stroke, fill);
    } else {
      page.commands.add(symbolCommand(shape, position, stroke, fill, object.getId()));
    }
    String primary = displayLabel(object);
    if ("MATERIAL_BLOCK".equals(object.getProperties().get("projectionKind"))) {
      page.commands.add(
          Command.text(position.x, position.y, primaryTextSize(object), primary, "#111827", object.getId(), "middle"));
      annotateSvgGroup(page, firstCommand, "data-tag", primary);
      return;
    }
    page.commands.add(Command.text(position.x, position.y - 0.8, primaryTextSize(object), primary, "#111827",
        object.getId(), "middle"));
    String secondary = shape == SymbolShape.PROCESS_EQUIPMENT ? equipmentFamily(object) : object.getKind().name();
    page.commands.add(Command.text(position.x, position.y + 4.0, 2.0, secondary, "#4b5563", object.getId(), "middle"));
    annotateSvgGroup(page, firstCommand, "data-tag", primary);
  }

  /**
   * Associates the exact contiguous source-symbol or route commands with their visible semantic identity.
   *
   * @param page current page
   * @param firstCommand first command belonging to this source object
   * @param attribute SVG node or stream identity attribute
   * @param value actual source identity
   */
  private void annotateSvgGroup(Page page, int firstCommand, String attribute, String value) {
    if (!page.svgSourceGroups) {
      return;
    }
    for (int index = firstCommand; index < page.commands.size(); index++) {
      Command command = page.commands.get(index);
      command.svgGroupAttribute = attribute;
      command.svgGroupValue = value;
    }
  }

  /**
   * Groups actual review-panel graphics while preserving their explicit proposed functional status.
   *
   * @param page current page
   * @param firstCommand first graphics command in this functional instance
   * @param attribute SVG node or edge identity attribute
   * @param value proposal identity
   */
  private void annotateSvgProposalGroup(Page page, int firstCommand, String attribute, String value) {
    annotateSvgGroup(page, firstCommand, attribute, value);
    for (int index = firstCommand; index < page.commands.size(); index++) {
      page.commands.get(index).svgProposed = true;
    }
  }

  private static void addProcessEquipmentSymbol(Page page, SemanticObject object, Point position, String stroke,
      String fill) {
    String family = equipmentFamily(object);
    double left = position.x - OBJECT_WIDTH / 2.0;
    double right = position.x + OBJECT_WIDTH / 2.0;
    double top = position.y - OBJECT_HEIGHT / 2.0;
    double bottom = position.y + OBJECT_HEIGHT / 2.0;
    if ("SEPARATOR".equals(family)) {
      page.commands.add(Command.polygon(Arrays.asList(new Point(left + 7.0, top), new Point(right - 7.0, top),
          new Point(right, top + 5.0), new Point(right, bottom - 5.0), new Point(right - 7.0, bottom),
          new Point(left + 7.0, bottom), new Point(left, bottom - 5.0), new Point(left, top + 5.0)), stroke, fill, 0.7,
          object.getId()));
      page.commands.add(Command.line(left + 2.0, position.y + 2.5, right - 2.0, position.y + 2.5, stroke, 0.5, "", ""));
      return;
    }
    if ("HEAT EXCHANGER".equals(family)) {
      page.commands.add(Command.polygon(Arrays.asList(new Point(position.x, top), new Point(right, position.y),
          new Point(position.x, bottom), new Point(left, position.y)), stroke, fill, 0.7, object.getId()));
      page.commands.add(Command.line(left + 8.0, top + 3.0, right - 8.0, bottom - 3.0, stroke, 0.5, "", ""));
      page.commands.add(Command.line(left + 8.0, bottom - 3.0, right - 8.0, top + 3.0, stroke, 0.5, "", ""));
      return;
    }
    if ("COMPRESSOR".equals(family)) {
      page.commands.add(Command.polygon(Arrays.asList(new Point(left, position.y - 4.0), new Point(right, top),
          new Point(right, bottom), new Point(left, position.y + 4.0)), stroke, fill, 0.7, object.getId()));
      return;
    }
    if ("PUMP".equals(family)) {
      page.commands.add(Command.polygon(
          Arrays.asList(new Point(left + 5.0, top), new Point(right - 8.0, top), new Point(right, position.y),
              new Point(right - 8.0, bottom), new Point(left + 5.0, bottom), new Point(left, position.y)),
          stroke, fill, 0.7, object.getId()));
      return;
    }
    if ("VALVE".equals(family)) {
      page.commands.add(Command.polygon(
          Arrays.asList(new Point(left, top), new Point(position.x, position.y), new Point(left, bottom)), stroke, fill,
          0.7, object.getId()));
      page.commands.add(Command.polygon(
          Arrays.asList(new Point(right, top), new Point(position.x, position.y), new Point(right, bottom)), stroke,
          fill, 0.7, ""));
      return;
    }
    if ("MIXER".equals(family)) {
      page.commands.add(Command.polygon(Arrays.asList(new Point(position.x, top), new Point(right, position.y),
          new Point(position.x, bottom), new Point(left, position.y)), stroke, fill, 0.7, object.getId()));
      return;
    }
    if ("SPLITTER".equals(family)) {
      page.commands.add(
          Command.polygon(Arrays.asList(new Point(left, top), new Point(right, position.y), new Point(left, bottom)),
              stroke, fill, 0.7, object.getId()));
      return;
    }
    if ("RECYCLE".equals(family)) {
      page.commands.add(symbolCommand(SymbolShape.HEXAGON, position, stroke, fill, object.getId()));
      page.commands.add(Command.text(position.x, position.y, 4.5, "R", stroke, "", "middle"));
      return;
    }
    page.commands.add(symbolCommand(SymbolShape.RECTANGLE, position, stroke, fill, object.getId()));
  }

  private static void addLineTerminalSymbol(Page page, SemanticObject object, Point position, String stroke,
      String fill) {
    double left = position.x - OBJECT_WIDTH / 2.0;
    double right = position.x + OBJECT_WIDTH / 2.0;
    double top = position.y - OBJECT_HEIGHT / 2.0;
    double bottom = position.y + OBJECT_HEIGHT / 2.0;
    page.commands.add(
        Command.polygon(Arrays.asList(new Point(left, top), new Point(right - 7.0, top), new Point(right, position.y),
            new Point(right - 7.0, bottom), new Point(left, bottom)), stroke, fill, 0.7, object.getId()));
  }

  private static String equipmentFamily(SemanticObject object) {
    String javaClass = stringProperty(object, "javaClass", "").toLowerCase(Locale.ROOT);
    if (javaClass.contains("separator")) {
      return "SEPARATOR";
    }
    if (javaClass.contains("heatexchanger") || javaClass.contains("cooler") || javaClass.contains("heater")) {
      return "HEAT EXCHANGER";
    }
    if (javaClass.contains("compressor")) {
      return "COMPRESSOR";
    }
    if (javaClass.contains("pump")) {
      return "PUMP";
    }
    if (javaClass.contains("valve")) {
      return "VALVE";
    }
    if (javaClass.contains("mixer")) {
      return "MIXER";
    }
    if (javaClass.contains("splitter")) {
      return "SPLITTER";
    }
    if (javaClass.contains("recycle")) {
      return "RECYCLE";
    }
    return "EQUIPMENT";
  }

  private static void addFlowArrow(Page page, List<Point> points, String color, String connectionId,
      boolean arrowAtEnd) {
    for (int index = points.size() - 1; index > 0; index--) {
      Point start = points.get(index - 1);
      Point end = points.get(index);
      double length = distance(start, end);
      if (length < 0.001) {
        continue;
      }
      double unitX = (end.x - start.x) / length;
      double unitY = (end.y - start.y) / length;
      Point tip = arrowAtEnd ? end : new Point(start.x + (end.x - start.x) * 0.65, start.y + (end.y - start.y) * 0.65);
      Point base = new Point(tip.x - unitX * 3.0, tip.y - unitY * 3.0);
      double perpendicularX = -unitY * 1.4;
      double perpendicularY = unitX * 1.4;
      page.commands.add(Command.polygon(
          Arrays.asList(tip, new Point(base.x + perpendicularX, base.y + perpendicularY),
              new Point(base.x - perpendicularX, base.y - perpendicularY)),
          color, color, 0.4, "flow-arrow:" + connectionId));
      return;
    }
  }

  private static Command symbolCommand(SymbolShape shape, Point position, String stroke, String fill, String objectId) {
    double left = position.x - OBJECT_WIDTH / 2.0;
    double top = position.y - OBJECT_HEIGHT / 2.0;
    if (shape == SymbolShape.DIAMOND) {
      return Command
          .polygon(
              Arrays.asList(new Point(position.x, top), new Point(position.x + OBJECT_WIDTH / 2.0, position.y),
                  new Point(position.x, top + OBJECT_HEIGHT), new Point(left, position.y)),
              stroke, fill, 0.7, objectId);
    }
    if (shape == SymbolShape.HEXAGON) {
      double shoulder = OBJECT_WIDTH / 4.0;
      return Command.polygon(
          Arrays.asList(new Point(left + shoulder, top), new Point(left + OBJECT_WIDTH - shoulder, top),
              new Point(left + OBJECT_WIDTH, position.y),
              new Point(left + OBJECT_WIDTH - shoulder, top + OBJECT_HEIGHT),
              new Point(left + shoulder, top + OBJECT_HEIGHT), new Point(left, position.y)),
          stroke, fill, 0.7, objectId);
    }
    return Command.rect(left, top, OBJECT_WIDTH, OBJECT_HEIGHT, stroke, fill, 0.7, objectId, "");
  }

  private void addPidProposalOverlay(Page page, Map<String, SemanticObject> objects, Map<String, Point> positions) {
    if (pidRegisters == null) {
      return;
    }
    if (professionalPidLayout) {
      addProfessionalPidPanels(page, objects, positions);
      return;
    }
    page.commands.add(Command.text(page.width - 12.0, 22.0, 2.2, "P&ID PROPOSAL OVERLAY - REVIEW REQUIRED", "#1d4ed8",
        "pid-proposal:overlay-status", "end"));
    Map<String, Object> registerData = pidRegisters.toMap();
    Map<String, List<Map<String, Object>>> rowsByEquipment = new TreeMap<String, List<Map<String, Object>>>();
    for (String register : new String[] {"nozzles", "valves", "instruments", "interfaces"}) {
      for (Map<String, Object> row : proposalRows(registerData, register)) {
        String equipmentId = textValue(row.get("semanticEquipmentId"));
        if (!positions.containsKey(equipmentId)) {
          continue;
        }
        List<Map<String, Object>> rows = rowsByEquipment.get(equipmentId + "|" + register);
        if (rows == null) {
          rows = new ArrayList<Map<String, Object>>();
          rowsByEquipment.put(equipmentId + "|" + register, rows);
        }
        rows.add(row);
      }
    }
    Map<String, Point> proposalPositions = new TreeMap<String, Point>();
    Map<String, String> proposalOwners = new TreeMap<String, String>();
    List<String> equipmentIds = new ArrayList<String>(positions.keySet());
    Collections.sort(equipmentIds);
    for (String equipmentId : equipmentIds) {
      SemanticObject object = objects.get(equipmentId);
      if (object == null || object.getKind() != EngineeringNode.Kind.EQUIPMENT) {
        continue;
      }
      Point equipment = positions.get(equipmentId);
      addPidMarkers(page, equipmentId, "nozzles", rowsByEquipment, equipment, proposalPositions, proposalOwners);
      addPidMarkers(page, equipmentId, "instruments", rowsByEquipment, equipment, proposalPositions, proposalOwners);
      addPidMarkers(page, equipmentId, "valves", rowsByEquipment, equipment, proposalPositions, proposalOwners);
      addPidMarkers(page, equipmentId, "interfaces", rowsByEquipment, equipment, proposalPositions, proposalOwners);
    }
    List<Map<String, Object>> signals = proposalRows(registerData, "controlSignals");
    Collections.sort(signals, new Comparator<Map<String, Object>>() {
      @Override
      public int compare(Map<String, Object> left, Map<String, Object> right) {
        return signalId(left).compareTo(signalId(right));
      }
    });
    Map<String, Double> signalLanes = pidSignalLanes(signals, proposalOwners);
    Map<String, Double> signalTracks = pidSignalTracks(signals, proposalOwners);
    for (Map<String, Object> signal : signals) {
      String sourceId = textValue(signal.get("sourcePidElementId"));
      String targetId = textValue(signal.get("targetPidElementId"));
      Point source = proposalPositions.get(sourceId);
      Point target = proposalPositions.get(targetId);
      if (source == null || target == null) {
        continue;
      }
      List<Point> points;
      double lane = signalLanes.containsKey(signalId(signal)) ? signalLanes.get(signalId(signal)).doubleValue() : 0.0;
      if (distance(source, target) < 0.001) {
        double loop = 8.0 + Math.abs(lane);
        points = Arrays.asList(source, new Point(source.x + loop, source.y - loop),
            new Point(source.x + loop * 2.0, source.y), source);
      } else if (signalTracks.containsKey(signalId(signal))) {
        String ownerId = proposalOwners.get(sourceId);
        Point owner = positions.get(ownerId);
        double trackX = owner.x + signalTracks.get(signalId(signal)).doubleValue();
        points = Arrays.asList(source, new Point(trackX, source.y), new Point(trackX, target.y), target);
      } else {
        double middleX = (source.x + target.x) / 2.0 + lane;
        points = Arrays.asList(source, new Point(middleX, source.y), new Point(middleX, target.y), target);
      }
      page.commands
          .add(Command.polyline(points, "#2563eb", 0.5, "2 2", "pid-signal:" + sourceId + ":" + targetId, false));
    }
  }

  /**
   * Draws readable source-linked proposal and functional-link panels below the actual process topology.
   *
   * <p>
   * These are review panels, not invented physical tappings or installed safeguard branches. Their separate placement
   * prevents unimplemented proposals from obscuring the source process or implying executable connections.
   * </p>
   *
   * @param page current page
   * @param objects canonical source objects
   * @param positions actual process-symbol positions
   */
  private void addProfessionalPidPanels(Page page, Map<String, SemanticObject> objects, Map<String, Point> positions) {
    Map<String, Object> data = pidRegisters.toMap();
    Map<String, Map<String, Object>> rows = new TreeMap<String, Map<String, Object>>();
    for (String register : new String[] {"nozzles", "valves", "instruments", "interfaces"}) {
      for (Map<String, Object> row : proposalRows(data, register)) {
        if (positions.containsKey(textValue(row.get("semanticEquipmentId")))) {
          rows.put(textValue(row.get("id")), row);
        }
      }
    }
    double top = 108.0;
    for (Point position : positions.values()) {
      top = Math.max(top, position.y + 42.0);
    }
    page.commands.add(Command.text(16.0, top - 16.0, 2.5, "Legend", "#374151", "pid-detail:legend", ""));
    page.commands.add(Command.text(16.0, top - 11.0, 2.5,
        "Solid dark: source process piping. Dashed blue: proposed functional link; requires implementation.", "#374151",
        "pid-detail:legend-lines", ""));
    page.commands.add(Command.text(16.0, top, 3.0, "DESIGN PROPOSALS - IMPLEMENTATION / REVIEW REQUIRED", "#1d4ed8",
        "pid-detail:heading", ""));
    page.commands.add(Command.text(16.0, top + 7.0, 2.5, "Tag", "#374151", "pid-detail:tag-heading", ""));
    page.commands
        .add(Command.text(65.0, top + 7.0, 2.5, "Source equipment", "#374151", "pid-detail:owner-heading", ""));
    page.commands
        .add(Command.text(111.0, top + 7.0, 2.5, "Function / component", "#374151", "pid-detail:type-heading", ""));
    int rowIndex = 0;
    for (Map.Entry<String, Map<String, Object>> entry : rows.entrySet()) {
      Map<String, Object> row = entry.getValue();
      double y = top + 14.0 + rowIndex++ * 4.3;
      String id = "pid-detail:" + entry.getKey();
      page.commands.add(Command.text(16.0, y, 2.5, textValue(row.get("tag")), "#111827", id + ":tag", ""));
      page.commands.add(Command.text(65.0, y, 2.5, textValue(row.get("equipmentTag")), "#374151", id + ":owner", ""));
      page.commands.add(Command.text(111.0, y, 2.5, textValue(row.get("type")), "#374151", id + ":type", ""));
    }
    page.commands.add(Command.text(220.0, top + 7.0, 2.5, "Proposed functional links (not process piping)", "#374151",
        "pid-detail:signal-heading", ""));
    List<Map<String, Object>> signals = proposalRows(data, "controlSignals");
    Collections.sort(signals, new Comparator<Map<String, Object>>() {
      @Override
      public int compare(Map<String, Object> left, Map<String, Object> right) {
        return signalId(left).compareTo(signalId(right));
      }
    });
    int signalIndex = 0;
    for (Map<String, Object> signal : signals) {
      String sourceId = textValue(signal.get("sourcePidElementId"));
      String targetId = textValue(signal.get("targetPidElementId"));
      if (!rows.containsKey(sourceId) || !rows.containsKey(targetId)) {
        continue;
      }
      double y = top + 18.0 + signalIndex++ * 10.5;
      String id = "pid-detail:" + signalId(signal);
      int firstCommand = page.commands.size();
      page.commands.add(
          Command.text(181.0, y - 4.0, 2.5, textValue(signal.get("sourceTag")), "#111827", id + ":source", "middle"));
      page.commands.add(Command.rect(179.0, y - 2.0, 4.0, 4.0, "#2563eb", "#ffffff", 0.5, id + ":source-symbol", ""));
      annotateSvgProposalGroup(page, firstCommand, "data-block", signalId(signal) + ":source");
      firstCommand = page.commands.size();
      page.commands.add(
          Command.text(337.0, y - 4.0, 2.5, textValue(signal.get("targetTag")), "#111827", id + ":target", "middle"));
      page.commands.add(Command.rect(335.0, y - 2.0, 4.0, 4.0, "#2563eb", "#ffffff", 0.5, id + ":target-symbol", ""));
      annotateSvgProposalGroup(page, firstCommand, "data-block", signalId(signal) + ":target");
      firstCommand = page.commands.size();
      page.commands.add(Command.polyline(Arrays.asList(new Point(183.0, y), new Point(335.0, y)), "#2563eb", 0.5, "2 2",
          "pid-signal:" + sourceId + ":" + targetId, false));
      page.commands
          .add(Command.polygon(Arrays.asList(new Point(335.0, y), new Point(332.5, y - 1.2), new Point(332.5, y + 1.2)),
              "#2563eb", "#2563eb", 0.4, id + ":arrow"));
      annotateSvgProposalGroup(page, firstCommand, "data-edge", signalId(signal));
    }
  }

  private static void addPidMarkers(Page page, String equipmentId, String register,
      Map<String, List<Map<String, Object>>> rowsByEquipment, Point equipment, Map<String, Point> proposalPositions,
      Map<String, String> proposalOwners) {
    List<Map<String, Object>> rows = rowsByEquipment.get(equipmentId + "|" + register);
    if (rows == null || rows.isEmpty()) {
      return;
    }
    Collections.sort(rows, new Comparator<Map<String, Object>>() {
      @Override
      public int compare(Map<String, Object> left, Map<String, Object> right) {
        return textValue(left.get("id")).compareTo(textValue(right.get("id")));
      }
    });
    for (int index = 0; index < rows.size(); index++) {
      Map<String, Object> row = rows.get(index);
      String id = textValue(row.get("id"));
      Point marker = pidMarkerPosition(equipment, register, index, rows.size());
      Point connection = pidMarkerConnectionPoint(equipment, register, index, rows.size());
      proposalPositions.put(id, marker);
      proposalOwners.put(id, equipmentId);
      addPidMarker(page, register, connection, marker, id, textValue(row.get("tag")));
    }
  }

  private static Point pidMarkerPosition(Point equipment, String register, int index, int count) {
    if ("nozzles".equals(register)) {
      double centered = index - (count - 1) / 2.0;
      return new Point(equipment.x - OBJECT_WIDTH / 2.0 - 14.0, equipment.y + centered * PID_VERTICAL_MARKER_SPACING);
    }
    if ("interfaces".equals(register)) {
      double centered = index - (count - 1) / 2.0;
      return new Point(equipment.x + OBJECT_WIDTH / 2.0 + 16.0, equipment.y + centered * PID_VERTICAL_MARKER_SPACING);
    }
    int row = index / PID_MARKERS_PER_ROW;
    int rowStart = row * PID_MARKERS_PER_ROW;
    int rowCount = Math.min(PID_MARKERS_PER_ROW, count - rowStart);
    int column = index - rowStart;
    double centered = column - (rowCount - 1) / 2.0;
    double y = "instruments".equals(register) ? equipment.y - OBJECT_HEIGHT / 2.0 - 15.0
        : equipment.y + OBJECT_HEIGHT / 2.0 + 16.0;
    double rowDirection = "instruments".equals(register) ? -1.0 : 1.0;
    return new Point(equipment.x + centered * PID_HORIZONTAL_MARKER_SPACING,
        y + rowDirection * row * PID_VERTICAL_MARKER_SPACING);
  }

  private static Point pidMarkerConnectionPoint(Point equipment, String register, int index, int count) {
    double fraction = count == 1 ? 0.5 : (double) index / (count - 1);
    if ("nozzles".equals(register) || "interfaces".equals(register)) {
      double y = equipment.y - OBJECT_HEIGHT / 2.0 + 3.0 + fraction * (OBJECT_HEIGHT - 6.0);
      double x = "nozzles".equals(register) ? equipment.x - OBJECT_WIDTH / 2.0 : equipment.x + OBJECT_WIDTH / 2.0;
      return new Point(x, y);
    }
    double x = equipment.x - OBJECT_WIDTH / 2.0 + 4.0 + fraction * (OBJECT_WIDTH - 8.0);
    double y = "instruments".equals(register) ? equipment.y - OBJECT_HEIGHT / 2.0 : equipment.y + OBJECT_HEIGHT / 2.0;
    return new Point(x, y);
  }

  private static void addPidMarker(Page page, String register, Point connection, Point marker, String id, String tag) {
    String semanticId = "pid-proposal:" + id;
    if ("instruments".equals(register)) {
      page.commands.add(Command.polygon(
          Arrays.asList(new Point(marker.x, marker.y - 3.0), new Point(marker.x + 3.0, marker.y),
              new Point(marker.x, marker.y + 3.0), new Point(marker.x - 3.0, marker.y)),
          "#2563eb", "#ffffff", 0.6, semanticId));
      page.commands.add(Command.line(marker.x, marker.y + 3.0, connection.x, connection.y, "#2563eb", 0.4,
          semanticId + ":connection", ""));
    } else if ("valves".equals(register)) {
      page.commands
          .add(Command.polygon(Arrays.asList(new Point(marker.x - 3.5, marker.y - 2.5), new Point(marker.x, marker.y),
              new Point(marker.x - 3.5, marker.y + 2.5)), "#7c2d12", "#ffffff", 0.6, semanticId));
      page.commands
          .add(Command.polygon(Arrays.asList(new Point(marker.x + 3.5, marker.y - 2.5), new Point(marker.x, marker.y),
              new Point(marker.x + 3.5, marker.y + 2.5)), "#7c2d12", "#ffffff", 0.6, semanticId + ":half"));
      page.commands.add(Command.line(marker.x, marker.y - 2.5, connection.x, connection.y, "#7c2d12", 0.4,
          semanticId + ":connection", ""));
    } else if ("interfaces".equals(register)) {
      page.commands.add(
          Command.polygon(Arrays.asList(new Point(marker.x - 3.0, marker.y - 3.0), new Point(marker.x + 3.0, marker.y),
              new Point(marker.x - 3.0, marker.y + 3.0)), "#6d28d9", "#ffffff", 0.6, semanticId));
      page.commands.add(Command.line(marker.x - 3.0, marker.y, connection.x, connection.y, "#6d28d9", 0.4,
          semanticId + ":connection", ""));
    } else {
      page.commands
          .add(Command.rect(marker.x - 1.5, marker.y - 1.5, 3.0, 3.0, "#0891b2", "#ffffff", 0.5, semanticId, ""));
      page.commands.add(Command.line(marker.x + 1.5, marker.y, connection.x, connection.y, "#0891b2", 0.4,
          semanticId + ":connection", ""));
    }
    if ("nozzles".equals(register)) {
      page.commands
          .add(Command.text(marker.x - 4.0, marker.y, PID_TAG_TEXT_SIZE, tag, "#111827", semanticId + ":tag", "end"));
    } else if ("interfaces".equals(register)) {
      page.commands
          .add(Command.text(marker.x + 4.0, marker.y, PID_TAG_TEXT_SIZE, tag, "#111827", semanticId + ":tag", ""));
    } else {
      page.commands.add(
          Command.text(marker.x, marker.y - 4.8, PID_TAG_TEXT_SIZE, tag, "#111827", semanticId + ":tag", "middle"));
    }
  }

  private static Map<String, Double> pidSignalLanes(List<Map<String, Object>> signals,
      Map<String, String> proposalOwners) {
    Map<String, List<Map<String, Object>>> byOwnerPair = new TreeMap<String, List<Map<String, Object>>>();
    for (Map<String, Object> signal : signals) {
      String source = textValue(signal.get("sourcePidElementId"));
      String target = textValue(signal.get("targetPidElementId"));
      String pair = textValue(proposalOwners.get(source)) + "|" + textValue(proposalOwners.get(target));
      List<Map<String, Object>> group = byOwnerPair.get(pair);
      if (group == null) {
        group = new ArrayList<Map<String, Object>>();
        byOwnerPair.put(pair, group);
      }
      group.add(signal);
    }
    Map<String, Double> result = new TreeMap<String, Double>();
    for (List<Map<String, Object>> group : byOwnerPair.values()) {
      Collections.sort(group, new Comparator<Map<String, Object>>() {
        @Override
        public int compare(Map<String, Object> left, Map<String, Object> right) {
          return signalId(left).compareTo(signalId(right));
        }
      });
      for (int index = 0; index < group.size(); index++) {
        double centered = index - (group.size() - 1) / 2.0;
        result.put(signalId(group.get(index)), Double.valueOf(centered * PID_SIGNAL_LANE_SPACING));
      }
    }
    return result;
  }

  private static Map<String, Double> pidSignalTracks(List<Map<String, Object>> signals,
      Map<String, String> proposalOwners) {
    Map<String, List<Map<String, Object>>> byOwner = new TreeMap<String, List<Map<String, Object>>>();
    for (Map<String, Object> signal : signals) {
      String sourceOwner = textValue(proposalOwners.get(textValue(signal.get("sourcePidElementId"))));
      String targetOwner = textValue(proposalOwners.get(textValue(signal.get("targetPidElementId"))));
      if (sourceOwner.isEmpty() || !sourceOwner.equals(targetOwner)) {
        continue;
      }
      List<Map<String, Object>> group = byOwner.get(sourceOwner);
      if (group == null) {
        group = new ArrayList<Map<String, Object>>();
        byOwner.put(sourceOwner, group);
      }
      group.add(signal);
    }
    Map<String, Double> result = new TreeMap<String, Double>();
    for (List<Map<String, Object>> group : byOwner.values()) {
      Collections.sort(group, new Comparator<Map<String, Object>>() {
        @Override
        public int compare(Map<String, Object> left, Map<String, Object> right) {
          return signalId(left).compareTo(signalId(right));
        }
      });
      for (int index = 0; index < group.size(); index++) {
        double direction = index % 2 == 0 ? -1.0 : 1.0;
        double offset = PID_SIGNAL_TRACK_OFFSET + index / 2 * PID_SIGNAL_LANE_SPACING;
        result.put(signalId(group.get(index)), Double.valueOf(direction * offset));
      }
    }
    return result;
  }

  private static String signalId(Map<String, Object> signal) {
    return textValue(signal.get("sourcePidElementId")) + ":" + textValue(signal.get("targetPidElementId"));
  }

  private static List<Map<String, Object>> proposalRows(Map<String, Object> data, String register) {
    List<Map<String, Object>> result = new ArrayList<Map<String, Object>>();
    Object raw = data.get(register);
    if (!(raw instanceof List<?>)) {
      return result;
    }
    for (Object item : (List<?>) raw) {
      if (!(item instanceof Map<?, ?>)) {
        continue;
      }
      Map<String, Object> row = new LinkedHashMap<String, Object>();
      for (Map.Entry<?, ?> entry : ((Map<?, ?>) item).entrySet()) {
        row.put(String.valueOf(entry.getKey()), entry.getValue());
      }
      result.add(row);
    }
    return result;
  }

  private static String textValue(Object value) {
    return value == null ? "" : String.valueOf(value);
  }

  private void addTitleBlock(Page page, Drawing drawing, Sheet sheet) {
    double top = page.height - TITLE_BLOCK_HEIGHT;
    page.commands.add(Command.rect(8.0, top, page.width - 16.0, TITLE_BLOCK_HEIGHT - 8.0, "#1f2937", "#ffffff", 0.5,
        "title-block", ""));
    page.commands.add(
        Command.line(page.width * 0.58, top, page.width * 0.58, page.height - 8.0, "#1f2937", 0.4, "title-block", ""));
    page.commands.add(Command.text(12.0, top + 6.0, 3.0, drawing.getTitle(), "#111827", "drawing-title", ""));
    page.commands
        .add(Command.text(12.0, top + 12.0, 2.5, "DRAWING " + drawing.getNumber(), "#111827", "drawing-number", ""));
    page.commands.add(Command.text(12.0, top + 17.0, 2.3, "SHEET " + sheet.getNumber() + " - " + sheet.getTitle(),
        "#111827", "sheet-number", ""));
    page.commands.add(Command.text(page.width * 0.60, top + 6.0, 2.4,
        "REV " + documentSet.getRevision() + "  STATUS " + documentSet.getStatus().name(), "#111827", "revision", ""));
    page.commands.add(Command.text(page.width * 0.60, top + 11.0, 2.2,
        "PURPOSE " + documentSet.getIssuePurpose().name(), "#111827", "issue-purpose", ""));
    page.commands.add(Command.text(page.width * 0.60, top + 16.0, 1.8,
        "SOURCE " + documentSet.getSourceGraphFingerprint(), "#4b5563", "fingerprint", ""));
    if (documentSet.getStatus() != EngineeringDiagramDocumentSet.DocumentStatus.APPROVED
        || documentSet.getIssuePurpose() == EngineeringDiagramDocumentSet.IssuePurpose.ENGINEERING_PROPOSAL) {
      page.commands.add(Command.text(page.width / 2.0, top - 3.0, 3.0,
          "ENGINEERING PROPOSAL - NOT APPROVED FOR DESIGN OR CONSTRUCTION", "#b91c1c", "proposal-boundary", "middle"));
    }
  }

  private String toSvg(Page page) {
    StringBuilder svg = new StringBuilder();
    svg.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
    svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(number(page.width)).append("mm\" height=\"")
        .append(number(page.height)).append("mm\" viewBox=\"0 0 ").append(number(page.width)).append(' ')
        .append(number(page.height)).append("\" data-sheet-id=\"").append(xml(page.sheetId)).append("\">\n");
    svg.append("  <title>").append(xml(documentSet.getTitle())).append(" - ").append(xml(page.sheetId))
        .append("</title>\n");
    svg.append("  <g font-family=\"Arial,Helvetica,sans-serif\" fill=\"none\">\n");
    String currentGroup = "";
    for (Command command : page.commands) {
      String group = command.svgGroupAttribute.isEmpty() ? ""
          : command.svgGroupAttribute + "=\"" + xml(command.svgGroupValue) + "\""
              + (command.svgProposed ? " data-proposed=\"true\"" : "") + (command.svgSymbolFamily.isEmpty() ? ""
                  : " data-symbol-family=\"" + xml(command.svgSymbolFamily) + "\"");
      if (!currentGroup.equals(group)) {
        if (!currentGroup.isEmpty()) {
          svg.append("    </g>\n");
        }
        if (!group.isEmpty()) {
          svg.append("    <g ").append(group).append(">\n");
        }
        currentGroup = group;
      }
      svg.append(command.toSvg());
    }
    if (!currentGroup.isEmpty()) {
      svg.append("    </g>\n");
    }
    svg.append("  </g>\n</svg>\n");
    return svg.toString();
  }

  private static String visualFingerprint(Page page) {
    StringBuilder normalized = new StringBuilder();
    normalized.append(number(page.width)).append('x').append(number(page.height)).append('\n');
    for (Command command : page.commands) {
      command.appendVisualSignature(normalized);
    }
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] bytes = digest.digest(normalized.toString().getBytes(StandardCharsets.UTF_8));
      StringBuilder result = new StringBuilder(bytes.length * 2);
      for (byte value : bytes) {
        result.append(String.format(Locale.ROOT, "%02x", value & 0xff));
      }
      return result.toString();
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException("SHA-256 is required by the Java runtime", ex);
    }
  }

  private byte[] toPdf(List<Page> pages) {
    List<byte[]> objects = new ArrayList<byte[]>();
    objects.add(bytes("<< /Type /Catalog /Pages 2 0 R >>"));
    StringBuilder kids = new StringBuilder();
    for (int index = 0; index < pages.size(); index++) {
      kids.append(4 + index * 2).append(" 0 R ");
    }
    objects.add(bytes("<< /Type /Pages /Kids [" + kids + "] /Count " + pages.size() + " >>"));
    objects.add(bytes("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"));
    int boldFontObject = 4 + pages.size() * 2;
    for (int index = 0; index < pages.size(); index++) {
      Page page = pages.get(index);
      int contentObject = 5 + index * 2;
      String mediaBox = "0 0 " + number(page.width * MM_TO_POINT) + " " + number(page.height * MM_TO_POINT);
      objects.add(bytes("<< /Type /Page /Parent 2 0 R /MediaBox [" + mediaBox + "] /Resources << /Font << /F1 3 0 R"
          + (professionalPidLayout ? " /F2 " + boldFontObject + " 0 R" : "") + " >> >> /Contents " + contentObject
          + " 0 R >>"));
      StringBuilder stream = new StringBuilder("q\n");
      for (Command command : page.commands) {
        stream.append(command.toPdf(page.height, routingMode == RoutingMode.FIXED_PORT_ORTHOGONAL));
      }
      stream.append("Q\n");
      byte[] streamBytes = bytes(stream.toString());
      ByteArrayOutputStream content = new ByteArrayOutputStream();
      write(content, bytes("<< /Length " + streamBytes.length + " >>\nstream\n"));
      write(content, streamBytes);
      write(content, bytes("endstream"));
      objects.add(content.toByteArray());
    }
    if (professionalPidLayout) {
      objects.add(bytes("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold >>"));
    }
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    write(output, bytes("%PDF-1.4\n%âãÏÓ\n"));
    List<Integer> offsets = new ArrayList<Integer>();
    offsets.add(Integer.valueOf(0));
    for (int index = 0; index < objects.size(); index++) {
      offsets.add(Integer.valueOf(output.size()));
      write(output, bytes((index + 1) + " 0 obj\n"));
      write(output, objects.get(index));
      write(output, bytes("\nendobj\n"));
    }
    int xref = output.size();
    write(output, bytes("xref\n0 " + (objects.size() + 1) + "\n0000000000 65535 f \n"));
    for (int index = 1; index < offsets.size(); index++) {
      write(output, bytes(String.format(Locale.ROOT, "%010d 00000 n \n", offsets.get(index))));
    }
    write(output,
        bytes("trailer\n<< /Size " + (objects.size() + 1) + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n"));
    return output.toByteArray();
  }

  private Map<String, SemanticObject> objectsById() {
    Map<String, SemanticObject> result = new TreeMap<String, SemanticObject>();
    for (SemanticObject object : documentSet.getSemanticObjects()) {
      result.put(object.getId(), object);
    }
    return result;
  }

  private static Point endpointPosition(SemanticObject connection, String property, Map<String, Point> positions,
      Map<String, SemanticObject> objects) {
    String endpointId = stringProperty(connection, property, "");
    Point direct = positions.get(endpointId);
    if (direct != null) {
      return direct;
    }
    SemanticObject endpoint = objects.get(endpointId);
    if (endpoint == null) {
      return null;
    }
    return positions.get(stringProperty(endpoint, "ownerNodeId", ""));
  }

  private static Point connectorPoint(OffPageConnector connector, double contentRight, double contentBottom) {
    int bucket = Math.abs(connector.getPairId().hashCode() % 7);
    double y = Math.min(contentBottom - 10.0, CONTENT_TOP + 20.0 + bucket * 22.0);
    double x = connector.getRole() == EngineeringDiagramDocumentSet.ConnectorRole.SOURCE ? contentRight : CONTENT_LEFT;
    return new Point(x, y);
  }

  private Map<String, Point> offPageConnectorPoints(Sheet sheet, Map<String, Point> positions,
      Map<String, Point> endpointAnchors, Map<String, SemanticObject> objects, double contentRight,
      double contentBottom) {
    Map<String, Point> result = new TreeMap<String, Point>();
    if (routingMode != RoutingMode.FIXED_PORT_ORTHOGONAL) {
      for (OffPageConnector connector : sheet.getOffPageConnectors()) {
        result.put(connector.getId(), connectorPoint(connector, contentRight, contentBottom));
      }
      return result;
    }
    for (EngineeringDiagramDocumentSet.ConnectorRole role : EngineeringDiagramDocumentSet.ConnectorRole.values()) {
      List<OffPageConnector> connectors = new ArrayList<OffPageConnector>();
      final Map<String, Double> desiredY = new TreeMap<String, Double>();
      for (OffPageConnector connector : sheet.getOffPageConnectors()) {
        if (connector.getRole() != role) {
          continue;
        }
        connectors.add(connector);
        SemanticObject connection = objects.get(connector.getSemanticConnectionId());
        String property = role == EngineeringDiagramDocumentSet.ConnectorRole.SOURCE ? "sourceEndpointId"
            : "targetEndpointId";
        Point local = connection == null ? null
            : routedEndpointPosition(connection, property, role == EngineeringDiagramDocumentSet.ConnectorRole.SOURCE,
                positions, endpointAnchors, objects);
        desiredY.put(connector.getId(), Double.valueOf(local == null ? CONTENT_TOP + 20.0 : local.y));
      }
      Collections.sort(connectors, new Comparator<OffPageConnector>() {
        @Override
        public int compare(OffPageConnector left, OffPageConnector right) {
          int byY = Double.compare(desiredY.get(left.getId()).doubleValue(), desiredY.get(right.getId()).doubleValue());
          return byY == 0 ? left.getId().compareTo(right.getId()) : byY;
        }
      });
      double lower = CONTENT_TOP + 12.0;
      double upper = contentBottom - 12.0;
      double spacing = connectors.size() < 2 ? 0.0
          : Math.min(OFF_PAGE_LANE_SPACING, (upper - lower) / (connectors.size() - 1));
      double previous = lower - spacing;
      for (int index = 0; index < connectors.size(); index++) {
        OffPageConnector connector = connectors.get(index);
        double reservedUpper = upper - (connectors.size() - index - 1) * spacing;
        double y = Math.max(desiredY.get(connector.getId()).doubleValue(), previous + spacing);
        y = Math.max(lower, Math.min(reservedUpper, y));
        double x = role == EngineeringDiagramDocumentSet.ConnectorRole.SOURCE ? contentRight : CONTENT_LEFT;
        result.put(connector.getId(), new Point(x, y));
        previous = y;
      }
    }
    return result;
  }

  private static String displayLabel(SemanticObject object) {
    for (EngineeringDiagramDesignationRegister.Designation designation : object.getDesignations()) {
      return designation.getValue();
    }
    return object.getLabel();
  }

  private static boolean isDrawableNode(EngineeringNode.Kind kind) {
    return kind == EngineeringNode.Kind.EQUIPMENT || kind == EngineeringNode.Kind.INSTRUMENT
        || kind == EngineeringNode.Kind.BOUNDARY || kind == EngineeringNode.Kind.PROCESS_TAP;
  }

  private boolean isDrawableObject(SemanticObject object) {
    return isDrawableNode(object.getKind()) || object.getKind() == EngineeringNode.Kind.LINE
        && conventionRegister.getSymbolConvention(EngineeringNode.Kind.LINE) != null;
  }

  private static boolean isConnection(EngineeringNode.Kind kind) {
    return kind == EngineeringNode.Kind.PIPE_SEGMENT || kind == EngineeringNode.Kind.SIGNAL_CONNECTION
        || kind == EngineeringNode.Kind.ENERGY_CONNECTION;
  }

  private static boolean inside(double x, double y, double width, double contentBottom) {
    return x >= 8.0 && x <= width - 8.0 && y >= 8.0 && y <= contentBottom;
  }

  private static boolean objectInside(Point point, double width, double contentBottom) {
    return point.x - OBJECT_WIDTH / 2.0 >= 8.0 && point.x + OBJECT_WIDTH / 2.0 <= width - 8.0
        && point.y - OBJECT_HEIGHT / 2.0 >= CONTENT_TOP && point.y + OBJECT_HEIGHT / 2.0 <= contentBottom;
  }

  private static boolean overlaps(Point left, Point right) {
    return Math.abs(left.x - right.x) < OBJECT_WIDTH && Math.abs(left.y - right.y) < OBJECT_HEIGHT;
  }

  private static Point routeLabelPoint(List<Point> points) {
    double totalLength = 0.0;
    for (int index = 1; index < points.size(); index++) {
      totalLength += distance(points.get(index - 1), points.get(index));
    }
    double remaining = totalLength / 2.0;
    for (int index = 1; index < points.size(); index++) {
      Point start = points.get(index - 1);
      Point end = points.get(index);
      double segmentLength = distance(start, end);
      if (remaining <= segmentLength || index == points.size() - 1) {
        double fraction = segmentLength == 0.0 ? 0.0 : remaining / segmentLength;
        return new Point(start.x + (end.x - start.x) * fraction, start.y + (end.y - start.y) * fraction);
      }
      remaining -= segmentLength;
    }
    return points.get(0);
  }

  private static Point collisionAwareRouteLabelPoint(List<Point> points, String label, Map<String, Point> positions,
      List<RouteView> routes, double pageWidth, double contentBottom) {
    Point best = routeLabelPoint(points);
    int bestScore = Integer.MAX_VALUE;
    double bestSegmentLength = -1.0;
    for (int index = 1; index < points.size(); index++) {
      Point start = points.get(index - 1);
      Point end = points.get(index);
      if (Math.abs(start.y - end.y) > 0.0000001) {
        continue;
      }
      double segmentLength = Math.abs(end.x - start.x);
      for (double fraction : new double[] {0.5, 0.25, 0.75}) {
        Point candidate = new Point(start.x + (end.x - start.x) * fraction, start.y);
        int score = routeLabelCollisionScore(label, candidate, positions, routes, pageWidth, contentBottom);
        if (score < bestScore || score == bestScore && segmentLength > bestSegmentLength) {
          best = candidate;
          bestScore = score;
          bestSegmentLength = segmentLength;
        }
      }
    }
    return best;
  }

  private static int routeLabelCollisionScore(String label, Point candidate, Map<String, Point> positions,
      List<RouteView> routes, double pageWidth, double contentBottom) {
    double width = estimatedTextWidth(label, 2.3);
    int score = 0;
    if (candidate.x - width / 2.0 < CONTENT_LEFT || candidate.x + width / 2.0 > pageWidth - CONTENT_LEFT
        || candidate.y - 5.0 < CONTENT_TOP || candidate.y > contentBottom) {
      score += 1000;
    }
    for (Point position : positions.values()) {
      if (labelIntersectsObject(label, candidate, position)) {
        score += 100;
      }
    }
    for (RouteView route : routes) {
      if (!route.label.isEmpty() && labelsOverlap(label, candidate, route.label, route.labelPoint)) {
        score += 100;
      }
    }
    return score;
  }

  private static double distance(Point start, Point end) {
    double deltaX = end.x - start.x;
    double deltaY = end.y - start.y;
    return Math.sqrt(deltaX * deltaX + deltaY * deltaY);
  }

  private static String endpointOwnerId(SemanticObject connection, String property,
      Map<String, SemanticObject> objects) {
    String endpointId = stringProperty(connection, property, "");
    SemanticObject endpoint = objects.get(endpointId);
    if (endpoint == null) {
      return endpointId;
    }
    return stringProperty(endpoint, "ownerNodeId", endpointId);
  }

  private static boolean polylineIntersectsObject(List<Point> points, Point objectPosition) {
    return polylineIntersectsObject(points, objectPosition, 0.0);
  }

  private static boolean polylineIntersectsObject(List<Point> points, Point objectPosition, double inset) {
    double left = objectPosition.x - OBJECT_WIDTH / 2.0 + inset;
    double right = objectPosition.x + OBJECT_WIDTH / 2.0 - inset;
    double top = objectPosition.y - OBJECT_HEIGHT / 2.0 + inset;
    double bottom = objectPosition.y + OBJECT_HEIGHT / 2.0 - inset;
    return polylineIntersectsRectangle(points, left, right, top, bottom);
  }

  static boolean polylineIntersectsRectangle(List<Point> points, double left, double right, double top, double bottom) {
    for (int index = 1; index < points.size(); index++) {
      Point start = points.get(index - 1);
      Point end = points.get(index);
      if (pointInsideRectangle(start, left, right, top, bottom) || pointInsideRectangle(end, left, right, top, bottom)
          || segmentsIntersect(start, end, new Point(left, top), new Point(right, top))
          || segmentsIntersect(start, end, new Point(right, top), new Point(right, bottom))
          || segmentsIntersect(start, end, new Point(right, bottom), new Point(left, bottom))
          || segmentsIntersect(start, end, new Point(left, bottom), new Point(left, top))) {
        return true;
      }
    }
    return false;
  }

  private static boolean pointInsideRectangle(Point point, double left, double right, double top, double bottom) {
    return point.x >= left && point.x <= right && point.y >= top && point.y <= bottom;
  }

  static boolean segmentsIntersect(Point firstStart, Point firstEnd, Point secondStart, Point secondEnd) {
    double first = cross(firstStart, firstEnd, secondStart);
    double second = cross(firstStart, firstEnd, secondEnd);
    double third = cross(secondStart, secondEnd, firstStart);
    double fourth = cross(secondStart, secondEnd, firstEnd);
    return first * second <= 0.0 && third * fourth <= 0.0
        && Math.max(Math.min(firstStart.x, firstEnd.x), Math.min(secondStart.x, secondEnd.x)) <= Math
            .min(Math.max(firstStart.x, firstEnd.x), Math.max(secondStart.x, secondEnd.x))
        && Math.max(Math.min(firstStart.y, firstEnd.y), Math.min(secondStart.y, secondEnd.y)) <= Math
            .min(Math.max(firstStart.y, firstEnd.y), Math.max(secondStart.y, secondEnd.y));
  }

  private static double cross(Point start, Point end, Point point) {
    return (end.x - start.x) * (point.y - start.y) - (end.y - start.y) * (point.x - start.x);
  }

  private static boolean labelIntersectsObject(String label, Point labelPoint, Point objectPosition) {
    return rectanglesOverlap(labelPoint.x, labelPoint.y - 3.0, estimatedTextWidth(label, 2.3), 3.2, objectPosition.x,
        objectPosition.y, OBJECT_WIDTH, OBJECT_HEIGHT);
  }

  private static boolean labelsOverlap(String firstLabel, Point firstPoint, String secondLabel, Point secondPoint) {
    return rectanglesOverlap(firstPoint.x, firstPoint.y - 3.0, estimatedTextWidth(firstLabel, 2.3), 3.2, secondPoint.x,
        secondPoint.y - 3.0, estimatedTextWidth(secondLabel, 2.3), 3.2);
  }

  static boolean rectanglesOverlap(double firstX, double firstY, double firstWidth, double firstHeight, double secondX,
      double secondY, double secondWidth, double secondHeight) {
    return Math.abs(firstX - secondX) * 2.0 < firstWidth + secondWidth
        && Math.abs(firstY - secondY) * 2.0 < firstHeight + secondHeight;
  }

  private static double estimatedTextWidth(String value, double fontSize) {
    return value.length() * fontSize * 0.52;
  }

  private static double primaryTextSize(SemanticObject object) {
    boolean materialBlock = "MATERIAL_BLOCK".equals(object.getProperties().get("projectionKind"));
    double standardSize = materialBlock ? 4.2 : 2.8;
    if (!materialBlock && object.getKind() != EngineeringNode.Kind.LINE) {
      return standardSize;
    }
    String label = displayLabel(object);
    double availableWidth = OBJECT_WIDTH - 4.0;
    double estimatedWidth = estimatedTextWidth(label, standardSize);
    if (estimatedWidth <= availableWidth) {
      return standardSize;
    }
    return Math.max(materialBlock ? 2.4 : 2.2, standardSize * (availableWidth - 1.0) / estimatedWidth);
  }

  private static boolean insideAll(List<Waypoint> waypoints, double width, double contentBottom) {
    for (Waypoint waypoint : waypoints) {
      if (!inside(waypoint.getX(), waypoint.getY(), width, contentBottom)) {
        return false;
      }
    }
    return true;
  }

  private static String stringProperty(SemanticObject object, String name, String fallback) {
    Object value = object.getProperties().get(name);
    return value == null ? fallback : String.valueOf(value);
  }

  private static Diagnostic diagnostic(Severity severity, String code, String message, String subjectId) {
    return new Diagnostic(severity, code, message, subjectId == null ? "" : subjectId);
  }

  private static String fileName(String value) {
    return value.replaceAll("[^A-Za-z0-9._-]+", "-");
  }

  private static String number(double value) {
    if (Math.abs(value - Math.rint(value)) < 0.0000001) {
      return Long.toString(Math.round(value));
    }
    return String.format(Locale.ROOT, "%.4f", value).replaceAll("0+$", "").replaceAll("\\.$", "");
  }

  private static String xml(String value) {
    return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
  }

  private static String pdf(String value) {
    StringBuilder result = new StringBuilder();
    for (int index = 0; index < value.length(); index++) {
      char character = value.charAt(index);
      if (character == '(' || character == ')' || character == '\\') {
        result.append('\\').append(character);
      } else if (character >= 32 && character <= 255) {
        result.append(character);
      } else {
        result.append('?');
      }
    }
    return result.toString();
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.ISO_8859_1);
  }

  private static void write(ByteArrayOutputStream output, byte[] value) {
    output.write(value, 0, value.length);
  }

  static final class Point {
    final double x;
    final double y;

    Point(double x, double y) {
      this.x = x;
      this.y = y;
    }
  }

  static final class Page {
    final String sheetId;
    final double width;
    final double height;
    final List<Command> commands = new ArrayList<Command>();
    final List<RouteView> routes = new ArrayList<RouteView>();
    boolean svgSourceGroups;
    boolean terminalFlowArrows;

    Page(String sheetId, double width, double height) {
      this.sheetId = sheetId;
      this.width = width;
      this.height = height;
    }
  }

  static final class RouteView {
    final String connectionId;
    final List<Point> points;
    final String label;
    final Point labelPoint;
    final String sourceOwnerId;
    final String targetOwnerId;

    RouteView(String connectionId, List<Point> points, String label, Point labelPoint, String sourceOwnerId,
        String targetOwnerId) {
      this.connectionId = connectionId;
      this.points = Collections.unmodifiableList(new ArrayList<Point>(points));
      this.label = label;
      this.labelPoint = labelPoint;
      this.sourceOwnerId = sourceOwnerId;
      this.targetOwnerId = targetOwnerId;
    }
  }

  static final class Command {
    final String type;
    final List<Point> points;
    final double x;
    final double y;
    final double width;
    final double height;
    final double size;
    final String text;
    final String stroke;
    final String fill;
    final double strokeWidth;
    final String dash;
    final String id;
    final String anchor;
    final boolean protectedGeometry;
    String svgGroupAttribute = "";
    String svgGroupValue = "";
    String svgSymbolFamily = "";
    boolean svgProposed;
    boolean bold;

    Command(String type, List<Point> points, double x, double y, double width, double height, double size, String text,
        String stroke, String fill, double strokeWidth, String dash, String id, String anchor,
        boolean protectedGeometry) {
      this.type = type;
      this.points = points;
      this.x = x;
      this.y = y;
      this.width = width;
      this.height = height;
      this.size = size;
      this.text = text;
      this.stroke = stroke;
      this.fill = fill;
      this.strokeWidth = strokeWidth;
      this.dash = dash;
      this.id = id;
      this.anchor = anchor;
      this.protectedGeometry = protectedGeometry;
    }

    static Command rect(double x, double y, double width, double height, String stroke, String fill, double strokeWidth,
        String id, String dash) {
      return new Command("rect", Collections.<Point>emptyList(), x, y, width, height, 0.0, "", stroke, fill,
          strokeWidth, dash, id, "", false);
    }

    static Command line(double x1, double y1, double x2, double y2, String stroke, double strokeWidth, String id,
        String dash) {
      return polyline(Arrays.asList(new Point(x1, y1), new Point(x2, y2)), stroke, strokeWidth, dash, id, false);
    }

    static Command polyline(List<Point> points, String stroke, double strokeWidth, String dash, String id,
        boolean protectedGeometry) {
      return new Command("polyline", new ArrayList<Point>(points), 0.0, 0.0, 0.0, 0.0, 0.0, "", stroke, "none",
          strokeWidth, dash, id, "", protectedGeometry);
    }

    static Command polygon(List<Point> points, String stroke, String fill, double strokeWidth, String id) {
      return new Command("polygon", new ArrayList<Point>(points), 0.0, 0.0, 0.0, 0.0, 0.0, "", stroke, fill,
          strokeWidth, "", id, "", false);
    }

    static Command text(double x, double y, double size, String text, String fill, String id, String anchor) {
      return new Command("text", Collections.<Point>emptyList(), x, y, 0.0, 0.0, size, text, "none", fill, 0.0, "", id,
          anchor, false);
    }

    private String toSvg() {
      StringBuilder result = new StringBuilder("    <");
      if ("rect".equals(type)) {
        result.append("rect x=\"").append(number(x)).append("\" y=\"").append(number(y)).append("\" width=\"")
            .append(number(width)).append("\" height=\"").append(number(height)).append("\"");
      } else if ("text".equals(type)) {
        result.append("text x=\"").append(number(x)).append("\" y=\"").append(number(y)).append("\" font-size=\"")
            .append(number(size)).append("\" dominant-baseline=\"middle\"");
        if (!anchor.isEmpty()) {
          result.append(" text-anchor=\"").append(anchor).append("\"");
        }
        if (bold) {
          result.append(" font-weight=\"bold\"");
        }
      } else {
        result.append("polygon".equals(type) ? "polygon points=\"" : "polyline points=\"");
        for (int index = 0; index < points.size(); index++) {
          if (index > 0) {
            result.append(' ');
          }
          result.append(number(points.get(index).x)).append(',').append(number(points.get(index).y));
        }
        result.append("\"");
      }
      result.append(" stroke=\"").append(stroke).append("\" fill=\"").append(fill).append("\"");
      if (strokeWidth > 0.0) {
        result.append(" stroke-width=\"").append(number(strokeWidth)).append("\"");
      }
      if (!dash.isEmpty()) {
        result.append(" stroke-dasharray=\"").append(dash).append("\"");
      }
      if (!id.isEmpty()) {
        result.append(" data-semantic-id=\"").append(xml(id)).append("\"");
      }
      if (protectedGeometry) {
        result.append(" data-protected-route=\"true\"");
      }
      if ("text".equals(type)) {
        result.append('>').append(xml(text)).append("</text>\n");
      } else {
        result.append("/>\n");
      }
      return result.toString();
    }

    private void appendVisualSignature(StringBuilder result) {
      result.append(type).append('|').append(number(x)).append('|').append(number(y)).append('|').append(number(width))
          .append('|').append(number(height)).append('|').append(number(size)).append('|').append(stroke).append('|')
          .append(fill).append('|').append(number(strokeWidth)).append('|').append(dash).append('|').append(anchor)
          .append('|').append(text.length()).append(':').append(text);
      if (bold) {
        result.append("|bold");
      }
      for (Point point : points) {
        result.append('|').append(number(point.x)).append(',').append(number(point.y));
      }
      result.append('\n');
    }

    private String toPdf(double pageHeight, boolean paperTextSize) {
      StringBuilder result = new StringBuilder();
      if ("text".equals(type)) {
        double adjustedX = x;
        if ("middle".equals(anchor)) {
          adjustedX -= text.length() * size * (paperTextSize ? 0.26 : 0.24);
        } else if ("end".equals(anchor)) {
          adjustedX -= text.length() * size * (paperTextSize ? 0.52 : 0.48);
        }
        result.append(rgb(fill, false)).append(bold ? " BT /F2 " : " BT /F1 ")
            .append(number(size * MM_TO_POINT * (paperTextSize ? 1.0 : 0.78))).append(" Tf ")
            .append(number(adjustedX * MM_TO_POINT)).append(' ').append(number((pageHeight - y) * MM_TO_POINT))
            .append(" Td (").append(pdf(text)).append(") Tj ET\n");
        return result.toString();
      }
      result.append(rgb(stroke, true)).append(' ').append(number(strokeWidth * MM_TO_POINT)).append(" w ");
      if (dash.isEmpty()) {
        result.append("[] 0 d ");
      } else {
        result.append('[');
        for (String item : dash.split(" ")) {
          if (item.isEmpty()) {
            continue;
          }
          try {
            result.append(number(Double.parseDouble(item) * MM_TO_POINT)).append(' ');
          } catch (NumberFormatException exception) {
            // Ignore malformed dash tokens while retaining every valid dash length.
          }
        }
        result.append("] 0 d ");
      }
      if ("rect".equals(type)) {
        result.append(rgb(fill, false)).append(' ').append(number(x * MM_TO_POINT)).append(' ')
            .append(number((pageHeight - y - height) * MM_TO_POINT)).append(' ').append(number(width * MM_TO_POINT))
            .append(' ').append(number(height * MM_TO_POINT)).append(" re ");
        result.append("none".equals(fill) ? "S\n" : "B\n");
      } else if (!points.isEmpty()) {
        if ("polygon".equals(type) && !"none".equals(fill)) {
          result.append(rgb(fill, false)).append(' ');
        }
        Point first = points.get(0);
        result.append(number(first.x * MM_TO_POINT)).append(' ').append(number((pageHeight - first.y) * MM_TO_POINT))
            .append(" m ");
        for (int index = 1; index < points.size(); index++) {
          Point point = points.get(index);
          result.append(number(point.x * MM_TO_POINT)).append(' ').append(number((pageHeight - point.y) * MM_TO_POINT))
              .append(" l ");
        }
        if ("polygon".equals(type)) {
          result.append("h ").append("none".equals(fill) ? "S\n" : "B\n");
        } else {
          result.append("S\n");
        }
      }
      return result.toString();
    }

    private static String rgb(String value, boolean stroke) {
      String fallback = "0 0 0 " + (stroke ? "RG" : "rg");
      if (value == null || "none".equals(value) || value.length() != 7 || value.charAt(0) != '#') {
        return fallback;
      }
      try {
        int red = Integer.parseInt(value.substring(1, 3), 16);
        int green = Integer.parseInt(value.substring(3, 5), 16);
        int blue = Integer.parseInt(value.substring(5, 7), 16);
        return number(red / 255.0) + " " + number(green / 255.0) + " " + number(blue / 255.0) + " "
            + (stroke ? "RG" : "rg");
      } catch (NumberFormatException exception) {
        return fallback;
      }
    }
  }
}

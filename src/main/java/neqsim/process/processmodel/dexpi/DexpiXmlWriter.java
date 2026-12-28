package neqsim.process.processmodel.dexpi;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.TransformerFactoryConfigurationError;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.equipment.EquipmentEnum;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.expander.Expander;
import neqsim.process.equipment.filter.Filter;
import neqsim.process.equipment.heatexchanger.AirCooler;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.MultiStreamHeatExchangerInterface;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pipeline.PipeLineInterface;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.tank.Tank;
import neqsim.process.equipment.valve.HIPPSValve;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.equipment.valve.SafetyReliefValve;
import neqsim.process.equipment.valve.RuptureDisk;
import neqsim.process.equipment.valve.PSDValve;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.CheckValve;
import neqsim.process.equipment.valve.BlowdownValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.measurementdevice.LevelTransmitter;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;
import neqsim.process.measurementdevice.OilLevelTransmitter;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.measurementdevice.StreamMeasurementDeviceBaseClass;
import neqsim.process.measurementdevice.TemperatureTransmitter;
import neqsim.process.measurementdevice.VolumeFlowTransmitter;
import neqsim.process.measurementdevice.WaterLevelTransmitter;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Utility for exporting {@link ProcessSystem}s created from DEXPI data back into a lightweight DEXPI XML
 * representation.
 *
 * <p>
 * The writer groups all discovered {@link DexpiStream} segments by line number (or fluid code when a line is not
 * available) to generate simple {@code <PipingNetworkSystem>} elements with associated {@code <PipingNetworkSegment>}
 * children.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 * @see <a href="https://dexpi.org/">DEXPI Standard</a>
 */
public final class DexpiXmlWriter {
  private static final org.apache.logging.log4j.Logger logger = org.apache.logging.log4j.LogManager
      .getLogger(DexpiXmlWriter.class);
  private static final Pattern NON_IDENTIFIER = Pattern.compile("[^A-Za-z0-9_-]");
  private static final Pattern COMMON_SAFETY_TRIP_TAG = Pattern.compile("^(?:[PLTF](?:S|A)(?:HH|LL)|FSL)$");
  private static final transient ThreadLocal<DecimalFormat> DECIMAL_FORMAT = ThreadLocal.withInitial(() -> {
    DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.ROOT);
    DecimalFormat format = new DecimalFormat("0.############", symbols);
    format.setMaximumFractionDigits(12);
    format.setGroupingUsed(false);
    return format;
  });
  private static final MathContext NUMERIC_ATTRIBUTE_PRECISION = new MathContext(8, RoundingMode.HALF_EVEN);

  /**
   * Thread-local flag controlling whether the root {@code PlantModel} element declares the DEXPI default XML namespace.
   * When {@code true} the default {@code xmlns} attribute is omitted so the resulting document can be parsed directly
   * by tools (such as pyDEXPI) whose Proteus reader looks up element tags without a namespace prefix.
   */
  private static final transient ThreadLocal<Boolean> OMIT_DEFAULT_NAMESPACE = ThreadLocal
      .withInitial(() -> Boolean.FALSE);

  /**
   * Thread-local flag controlling whether standard ISA-5.1 measurement proposals (pressure, temperature, level and flow
   * transmitters) are automatically synthesized for a {@link ProcessSystem} that defines no measurement devices of its
   * own. When {@code true} (the default) common equipment receives unreviewed measurement proposals so the exported
   * P&amp;ID communicates likely sensing requirements. Closed control loops are never invented: controllers and final
   * control elements are exported only when they are explicitly present and connected in the process model. Set to
   * {@code false} to export only explicitly modelled instrumentation.
   */
  private static final transient ThreadLocal<Boolean> AUTO_SYNTHESIZE_INSTRUMENTS = ThreadLocal
      .withInitial(() -> Boolean.TRUE);

  /**
   * Enables or disables automatic synthesis of standard ISA-5.1 instrumentation for process systems that contain no
   * explicit measurement devices or controllers.
   *
   * @param enabled {@code true} to synthesize standard measurement proposals (default), {@code false} to export only
   * explicitly modelled instrumentation
   */
  public static void setAutoSynthesizeInstrumentation(boolean enabled) {
    AUTO_SYNTHESIZE_INSTRUMENTS.set(Boolean.valueOf(enabled));
  }

  /**
   * Identifies the DEXPI schema generation that the exported document declares in its root {@code PlantModel} namespace
   * and {@code PlantInformation/@SchemaVersion} attribute.
   *
   * <p>
   * NeqSim's DEXPI body content (equipment, piping network systems, nozzles, instrumentation, shape catalogue, drawing
   * furniture) is serialised in the Proteus-compatible structure shared by the DEXPI 1.x P&amp;ID specifications. DEXPI
   * 2.0 keeps this plant-model content backward compatible while replacing the Proteus schema with the standardised
   * "DEXPI XML" serialisation. Selecting {@link #DEXPI_2_0} therefore re-declares the document header (namespace,
   * schema location and {@code SchemaVersion}) on the same Proteus plant-model body. That output is not native DEXPI
   * XML 2.0 and must not be used as evidence of DEXPI 2.0 conformance. Use {@link Dexpi20XmlWriter} for native,
   * schema-validated DEXPI XML.
   * </p>
   *
   * @author NeqSim
   * @version 1.0
   */
  public enum DexpiSchemaVersion {
    /**
     * Proteus 4.1.1 exchange schema used by the DEXPI 1.3 generation P&amp;ID specification. This is the historical
     * NeqSim default and is consumed by Proteus readers such as pyDEXPI.
     */
    PROTEUS_4_1_1("4.1.1", "http://sandbox.dexpi.org/xml",
        "http://sandbox.dexpi.org/xml http://sandbox.dexpi.org/xml/dexpi-4.1.1.xsd"),

    /**
     * Legacy experimental header override. This does not change the Proteus document body into native DEXPI XML 2.0.
     *
     * @deprecated use {@link Dexpi20XmlWriter}
     */
    @Deprecated
    DEXPI_2_0("2.0", "http://www.dexpi.org/dexpi",
        "http://www.dexpi.org/dexpi http://www.dexpi.org/dexpi/DEXPI-2.0.xsd");

    private final String schemaVersionAttribute;
    private final String namespaceUri;
    private final String schemaLocation;

    /**
     * Creates a schema-version descriptor.
     *
     * @param schemaVersionAttribute value written to {@code PlantInformation/@SchemaVersion}
     * @param namespaceUri default XML namespace declared on the root {@code PlantModel}
     * @param schemaLocation value written to {@code xsi:schemaLocation}
     */
    DexpiSchemaVersion(String schemaVersionAttribute, String namespaceUri, String schemaLocation) {
      this.schemaVersionAttribute = schemaVersionAttribute;
      this.namespaceUri = namespaceUri;
      this.schemaLocation = schemaLocation;
    }

    /**
     * Returns the value written to the {@code PlantInformation/@SchemaVersion} attribute.
     *
     * @return the schema version attribute value
     */
    public String getSchemaVersionAttribute() {
      return schemaVersionAttribute;
    }

    /**
     * Returns the default XML namespace declared on the root {@code PlantModel} element.
     *
     * @return the namespace URI
     */
    public String getNamespaceUri() {
      return namespaceUri;
    }

    /**
     * Returns the {@code xsi:schemaLocation} value declared on the root {@code PlantModel} element.
     *
     * @return the schema location string
     */
    public String getSchemaLocation() {
      return schemaLocation;
    }
  }

  /**
   * Thread-local holding the DEXPI schema generation declared by the exported document. Defaults to
   * {@link DexpiSchemaVersion#PROTEUS_4_1_1} to preserve backward-compatible output for existing callers.
   */
  private static final transient ThreadLocal<DexpiSchemaVersion> SCHEMA_VERSION = ThreadLocal
      .withInitial(() -> DexpiSchemaVersion.PROTEUS_4_1_1);

  /**
   * Sets the DEXPI schema generation declared by subsequently written documents on the current thread.
   *
   * @param version the schema version to declare (must not be {@code null})
   */
  public static void setSchemaVersion(DexpiSchemaVersion version) {
    SCHEMA_VERSION.set(Objects.requireNonNull(version, "version"));
  }

  /**
   * Returns the DEXPI schema generation currently declared by written documents on this thread.
   *
   * @return the active schema version (never {@code null})
   */
  public static DexpiSchemaVersion getSchemaVersion() {
    return SCHEMA_VERSION.get();
  }

  /** Declared line data applied by the current thread's export. */
  private static final ThreadLocal<DexpiLineList> LINE_LIST = new ThreadLocal<DexpiLineList>();

  private DexpiXmlWriter() {
  }

  /**
   * Writes a process system with declared line numbers, sizes, fluid codes and piping classes. Utility lines of the
   * list are written by the DEXPI 2.0 writers only.
   *
   * @param processSystem source process system
   * @param file destination file
   * @param lineList declared line data
   * @throws IOException if writing fails
   */
  public static void write(ProcessSystem processSystem, File file, DexpiLineList lineList) throws IOException {
    LINE_LIST.set(Objects.requireNonNull(lineList, "lineList"));
    try {
      write(processSystem, file, null, null);
    } finally {
      LINE_LIST.remove();
    }
  }

  /**
   * Performs a bi-directional DEXPI round-trip: reads an existing DEXPI XML P&amp;ID, creates a NeqSim process model
   * from it using the provided fluid template, runs the simulation, and writes the enriched results back to DEXPI XML.
   *
   * <p>
   * This enables a "digital twin" workflow where P&amp;ID designs are imported, simulated with rigorous thermodynamics,
   * and exported back with updated process data (temperatures, pressures, flow rates, compositions).
   * </p>
   *
   * @param inputFile the source DEXPI XML file to read
   * @param outputFile the destination file for the enriched DEXPI XML
   * @param templateStream the template stream providing fluid composition for simulation
   * @throws IOException if reading or writing fails
   * @throws DexpiXmlReaderException if the DEXPI XML cannot be parsed
   */
  public static void roundTrip(File inputFile, File outputFile, Stream templateStream)
      throws IOException, DexpiXmlReaderException {
    Objects.requireNonNull(inputFile, "inputFile");
    Objects.requireNonNull(outputFile, "outputFile");
    Objects.requireNonNull(templateStream, "templateStream");

    ProcessSystem process = DexpiXmlReader.read(inputFile, templateStream);
    process.run();
    write(process, outputFile);
  }

  /**
   * Writes the provided {@link ProcessSystem} to a DEXPI XML file.
   *
   * @param processSystem process model to export
   * @param file output file
   * @throws IOException if writing fails
   */
  public static void write(ProcessSystem processSystem, File file) throws IOException {
    write(processSystem, file, null, null);
  }

  /**
   * Writes the provided {@link ProcessSystem} to a DEXPI XML file using a namespace-free root element so the document
   * can be parsed directly by pyDEXPI (and other Proteus readers that resolve element tags without a namespace prefix).
   *
   * <p>
   * NeqSim normally declares the DEXPI default namespace {@code http://sandbox.dexpi.org/xml} on the root
   * {@code PlantModel}. pyDEXPI's Proteus parser performs unqualified tag lookups and therefore fails to find
   * {@code PlantInformation} when that namespace is present. This method emits the same content with the default
   * {@code xmlns} attribute omitted, removing the need to post-process the file with a manual namespace strip.
   * </p>
   *
   * @param processSystem process model to export
   * @param file output file
   * @throws IOException if writing fails
   */
  public static void writeForPyDexpi(ProcessSystem processSystem, File file) throws IOException {
    Objects.requireNonNull(processSystem, "processSystem");
    Objects.requireNonNull(file, "file");
    OMIT_DEFAULT_NAMESPACE.set(Boolean.TRUE);
    try {
      write(processSystem, file, null, null);
    } finally {
      OMIT_DEFAULT_NAMESPACE.remove();
    }
  }

  /**
   * Writes the provided {@link ProcessSystem} to a DEXPI XML stream using a namespace-free root element so the document
   * can be parsed directly by pyDEXPI.
   *
   * @param processSystem process model to export
   * @param outputStream destination stream
   * @throws IOException if writing fails
   * @see #writeForPyDexpi(ProcessSystem, File)
   */
  public static void writeForPyDexpi(ProcessSystem processSystem, OutputStream outputStream) throws IOException {
    Objects.requireNonNull(processSystem, "processSystem");
    Objects.requireNonNull(outputStream, "outputStream");
    OMIT_DEFAULT_NAMESPACE.set(Boolean.TRUE);
    try {
      write(processSystem, outputStream, null, null);
    } finally {
      OMIT_DEFAULT_NAMESPACE.remove();
    }
  }

  /**
   * Writes a Proteus document with the historical experimental DEXPI 2.0 header override.
   *
   * <p>
   * The exported document advertises the DEXPI 2.0 schema generation (namespace, schema location and
   * {@code PlantInformation/@SchemaVersion = "2.0"}) over the same backward-compatible plant-model body that NeqSim
   * emits for the Proteus 4.1.1 generation. This is a convenience wrapper equivalent to
   * {@link #setSchemaVersion(DexpiSchemaVersion)} with {@link DexpiSchemaVersion#DEXPI_2_0} around a standard
   * {@link #write(ProcessSystem, File)} call.
   * </p>
   *
   * @param processSystem process model to export
   * @param file output file
   * @throws IOException if writing fails
   * @deprecated use {@link Dexpi20XmlWriter#write(ProcessSystem, File)}
   */
  @Deprecated
  public static void writeDexpi20(ProcessSystem processSystem, File file) throws IOException {
    Objects.requireNonNull(processSystem, "processSystem");
    Objects.requireNonNull(file, "file");
    DexpiSchemaVersion previous = SCHEMA_VERSION.get();
    SCHEMA_VERSION.set(DexpiSchemaVersion.DEXPI_2_0);
    try {
      write(processSystem, file, null, null);
    } finally {
      SCHEMA_VERSION.set(previous);
    }
  }

  /**
   * Writes a Proteus document with the historical experimental DEXPI 2.0 header override.
   *
   * @param processSystem process model to export
   * @param outputStream destination stream
   * @throws IOException if writing fails
   * @deprecated use {@link Dexpi20XmlWriter#write(ProcessSystem, OutputStream)}
   */
  @Deprecated
  public static void writeDexpi20(ProcessSystem processSystem, OutputStream outputStream) throws IOException {
    Objects.requireNonNull(processSystem, "processSystem");
    Objects.requireNonNull(outputStream, "outputStream");
    DexpiSchemaVersion previous = SCHEMA_VERSION.get();
    SCHEMA_VERSION.set(DexpiSchemaVersion.DEXPI_2_0);
    try {
      write(processSystem, outputStream, null, null);
    } finally {
      SCHEMA_VERSION.set(previous);
    }
  }

  /**
   * Writes a multi-area {@link ProcessModel} to a single combined DEXPI XML file.
   *
   * <p>
   * All process areas are flattened into one transient {@link ProcessSystem} (sharing equipment by object identity so
   * cross-area streams are not duplicated) and exported through the standard single-system writer. Equipment whose name
   * collides with an item already collected from an earlier area is skipped with a logged warning, since a DEXPI
   * {@code PlantModel} requires unique tags.
   * </p>
   *
   * @param plant the process model to export
   * @param file output file
   * @throws IOException if writing fails
   */
  public static void write(ProcessModel plant, File file) throws IOException {
    Objects.requireNonNull(plant, "plant");
    Objects.requireNonNull(file, "file");
    Path parent = file.toPath().getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    try (OutputStream outputStream = new FileOutputStream(file)) {
      write(plant, outputStream);
    }
  }

  /**
   * Writes a multi-area {@link ProcessModel} to a single combined DEXPI XML stream.
   *
   * @param plant the process model to export
   * @param outputStream destination stream
   * @throws IOException if writing fails
   * @see #write(ProcessModel, File)
   */
  public static void write(ProcessModel plant, OutputStream outputStream) throws IOException {
    Objects.requireNonNull(plant, "plant");
    Objects.requireNonNull(outputStream, "outputStream");
    write(flattenModel(plant), outputStream, null, null);
  }

  /**
   * Writes each process area of a {@link ProcessModel} to its own DEXPI XML sheet in the given directory. Each file is
   * named after the (sanitised) area name with a {@code .xml} extension.
   *
   * <p>
   * Per-sheet export keeps the equipment count per drawing manageable and mirrors the multi-sheet convention used in
   * real P&amp;ID packages. Streams that originate in another area appear as boundary feeds on the receiving sheet and
   * are terminated with off-page connectors.
   * </p>
   *
   * @param plant the process model to export
   * @param outputDirectory the directory to write the per-area sheets into (created if absent)
   * @return the list of files written, one per area
   * @throws IOException if writing fails
   */
  public static List<File> writeSheets(ProcessModel plant, File outputDirectory) throws IOException {
    Objects.requireNonNull(plant, "plant");
    Objects.requireNonNull(outputDirectory, "outputDirectory");
    Files.createDirectories(outputDirectory.toPath());
    List<File> written = new ArrayList<>();
    int index = 1;
    for (String areaName : plant.getProcessSystemNames()) {
      ProcessSystem area = plant.get(areaName);
      if (area == null) {
        continue;
      }
      String safe = sanitizeFileName(areaName, "Area-" + index);
      File sheet = new File(outputDirectory, safe + ".xml");
      write(area, sheet, null, null);
      written.add(sheet);
      index++;
    }
    return written;
  }

  /**
   * Flattens a {@link ProcessModel} into a single {@link ProcessSystem} for combined export.
   *
   * <p>
   * Equipment is added by object identity so a stream shared between two areas is registered once. Genuine name
   * collisions between distinct equipment from different areas are skipped (with a logged warning) because the DEXPI
   * export requires unique tags.
   * </p>
   *
   * @param plant the process model to flatten
   * @return a transient process system containing all areas' equipment
   */
  private static ProcessSystem flattenModel(ProcessModel plant) {
    ProcessSystem combined = new ProcessSystem();
    combined.setName("ProcessModel");
    Set<String> usedNames = new HashSet<>();
    Set<Integer> addedIdentities = new HashSet<>();
    for (ProcessSystem area : plant.getAllProcesses()) {
      if (area == null) {
        continue;
      }
      for (ProcessEquipmentInterface unit : area.getUnitOperations()) {
        if (unit == null) {
          continue;
        }
        if (!addedIdentities.add(System.identityHashCode(unit))) {
          continue;
        }
        String name = unit.getName();
        if (name != null && !usedNames.add(name)) {
          logger.warn("Skipping duplicate equipment name '{}' from area '{}' during" + " ProcessModel DEXPI flatten",
              name, area.getName());
          continue;
        }
        try {
          combined.add(unit);
        } catch (RuntimeException ex) {
          logger.warn("Could not add equipment '{}' to combined DEXPI model: {}", name, ex.getMessage());
        }
      }
    }
    return combined;
  }

  /**
   * Produces a filesystem-safe file name from an area name.
   *
   * @param name the raw area name (may be null or blank)
   * @param fallback the fallback base name when {@code name} is blank
   * @return a sanitised base file name containing only identifier-safe characters
   */
  private static String sanitizeFileName(String name, String fallback) {
    if (isBlank(name)) {
      return fallback;
    }
    String safe = NON_IDENTIFIER.matcher(name.trim().replace(' ', '_')).replaceAll("_");
    return safe.isEmpty() ? fallback : safe;
  }

  /**
   * Writes the provided {@link ProcessSystem} to a DEXPI XML file, including instrument and controller data when
   * provided.
   *
   * @param processSystem process model to export
   * @param file output file
   * @param transmitters map of tag name to transmitter (may be null)
   * @param controllers map of tag name to controller (may be null)
   * @throws IOException if writing fails
   */
  public static void write(ProcessSystem processSystem, File file, Map<String, MeasurementDeviceInterface> transmitters,
      Map<String, ControllerDeviceInterface> controllers) throws IOException {
    Objects.requireNonNull(processSystem, "processSystem");
    Objects.requireNonNull(file, "file");
    Path parent = file.toPath().getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    try (OutputStream outputStream = new FileOutputStream(file)) {
      write(processSystem, outputStream, transmitters, controllers);
    }
  }

  /**
   * Writes the provided {@link ProcessSystem} to a DEXPI XML stream.
   *
   * @param processSystem process model to export
   * @param outputStream destination stream
   * @throws IOException if writing fails
   */
  public static void write(ProcessSystem processSystem, OutputStream outputStream) throws IOException {
    write(processSystem, outputStream, null, null);
  }

  /**
   * Writes the provided {@link ProcessSystem} to a DEXPI XML stream, including instrument and controller data when
   * provided.
   *
   * @param processSystem process model to export
   * @param outputStream destination stream
   * @param transmitters map of tag name to transmitter (may be null)
   * @param controllers map of tag name to controller (may be null)
   * @throws IOException if writing fails
   */
  public static void write(ProcessSystem processSystem, OutputStream outputStream,
      Map<String, MeasurementDeviceInterface> transmitters, Map<String, ControllerDeviceInterface> controllers)
      throws IOException {
    Objects.requireNonNull(processSystem, "processSystem");
    Objects.requireNonNull(outputStream, "outputStream");

    ProcessSystem projected = RefrigerationPlantProjection.of(processSystem);
    boolean expandedRefrigeration = projected != processSystem;
    processSystem = projected;
    Document document = createDocument();
    Element root = document.createElement("PlantModel");
    if (!Boolean.TRUE.equals(OMIT_DEFAULT_NAMESPACE.get())) {
      DexpiSchemaVersion schema = SCHEMA_VERSION.get();
      root.setAttribute("xmlns", schema.getNamespaceUri());
      root.setAttribute("xmlns:xsi", "http://www.w3.org/2001/XMLSchema-instance");
      root.setAttribute("xsi:schemaLocation", schema.getSchemaLocation());
    }
    document.appendChild(root);

    root.appendChild(createPlantInformation(document));

    // Compute auto-layout positions for graphical rendering
    Map<String, DexpiLayoutEngine.EquipmentPosition> layoutPositions = DexpiLayoutEngine.computeLayout(processSystem);
    int labelCounter = 1;

    Set<String> usedIds = new LinkedHashSet<>();
    Map<String, List<DexpiStream>> segmentsBySystem = new LinkedHashMap<>();
    List<NozzleConnection> connections = new ArrayList<>();
    int nozzleCounter = 1;

    // Track equipment IDs -> outlet nozzle IDs for connection wiring
    Map<String, String> equipmentInletNozzle = new LinkedHashMap<>();
    Map<String, List<String>> equipmentInlets = new LinkedHashMap<>();
    Map<StreamInterface, StreamInterface> aliases = expandedRefrigeration
        ? Dexpi20XmlWriter.numericalAliases(processSystem)
        : Collections.emptyMap();
    // Preserve registration order so product boundary connectors serialize deterministically.
    Map<Integer, String> outletStreamToNozzle = new LinkedHashMap<>();
    // Pre-built PipingComponent elements for valves, keyed by inlet nozzle ID
    Map<String, Element> valvePipingComponents = new LinkedHashMap<>();
    // Nozzle positions for connection line geometry (nozzle ID -> {x, y})
    Map<String, double[]> nozzlePositions = new HashMap<>();
    // Equipment owner for every process nozzle, used to resolve source-backed line properties.
    Map<String, ProcessEquipmentInterface> nozzleOwners = new HashMap<>();
    // Process role of each nozzle (inlet, gas/liquid/water outlet, split branch) for simulation round trips.
    Map<String, String[]> portRoles = new HashMap<>();

    for (ProcessEquipmentInterface unit : processSystem.getUnitOperations()) {
      if (unit instanceof DexpiStream) {
        DexpiStream stream = (DexpiStream) unit;
        String systemKey = stream.getLineNumber();
        if (isBlank(systemKey)) {
          systemKey = stream.getFluidCode();
        }
        if (isBlank(systemKey)) {
          systemKey = "Segment";
        }
        segmentsBySystem.computeIfAbsent(systemKey, key -> new ArrayList<>()).add(stream);
      } else if (!(unit instanceof Stream) && !(expandedRefrigeration && Dexpi20XmlWriter.isNumericalHelper(unit))) {
        // Native NeqSim equipment — use reverse mapping
        String inNozzle = "Nozzle-" + nozzleCounter++;
        List<String> outNozzles = new ArrayList<>();
        for (int outlet = 0; outlet < outletNozzleCount(unit); outlet++) {
          outNozzles.add("Nozzle-" + nozzleCounter++);
        }
        registerPortRoles(unit, inNozzle, outNozzles, portRoles);
        registerNozzlePositions(layoutPositions.get(unit.getName()), inNozzle, outNozzles, nozzlePositions);
        registerNozzleOwners(unit, inNozzle, outNozzles, nozzleOwners);
        List<String> inletIds = new ArrayList<>();
        inletIds.add(inNozzle);
        int inletCount = unit instanceof RefrigerationPlantProjection.Item
            || unit instanceof MultiStreamHeatExchangerInterface ? unit.getInletStreams().size() : 1;
        DexpiLayoutEngine.EquipmentPosition position = layoutPositions.get(unit.getName());
        for (int inlet = 1; inlet < inletCount; inlet++) {
          String id = "Nozzle-" + nozzleCounter++;
          inletIds.add(id);
          nozzleOwners.put(id, unit);
          portRoles.put(id, new String[] {DexpiFlowsheetGraph.ROLE_INLET, Integer.toString(inlet)});
        }
        if (inletCount > 1 && position != null) {
          for (int inlet = 0; inlet < inletCount; inlet++) {
            nozzlePositions.put(inletIds.get(inlet),
                new double[] {position.x - 18.0, position.y + 8.0 - 16.0 * inlet / (inletCount - 1)});
          }
        }
        if (unit instanceof RefrigerationPlantProjection.Item || unit instanceof MultiStreamHeatExchangerInterface) {
          RefrigerationPipeRouting.placePorts(reverseMapComponentClass(unit), position, inletIds, outNozzles,
              nozzlePositions);
        }
        equipmentInlets.put(unit.getName(), inletIds);
        if (isValveType(unit)) {
          // Valves are PipingComponents in DEXPI — embed in PipingNetworkSegment, not
          // top-level
          Element valveElement = buildValvePipingComponent(document, unit, usedIds, inNozzle, outNozzles,
              layoutPositions.get(unit.getName()), labelCounter++, nozzlePositions);
          valvePipingComponents.put(inNozzle, valveElement);
        } else if (unit instanceof RefrigerationPlantProjection.Item
            && ((RefrigerationPlantProjection.Item) unit).getSource() != null) {
          appendNativeEquipment(document, root, unit, usedIds, inNozzle, outNozzles, position, labelCounter++,
              nozzlePositions);
        } else if (unit instanceof DexpiProcessUnit) {
          appendProcessUnit(document, root, (DexpiProcessUnit) unit, usedIds, inNozzle, outNozzles, position,
              labelCounter++, nozzlePositions);
        } else {
          appendNativeEquipment(document, root, unit, usedIds, inNozzle, outNozzles,
              layoutPositions.get(unit.getName()), labelCounter++, nozzlePositions);
        }
        if (inletIds.size() > 1) {
          Element owner = isValveType(unit) ? valvePipingComponents.get(inNozzle) : (Element) root.getLastChild();
          for (int index = 1; index < inletIds.size(); index++) {
            appendNozzle(document, owner, inletIds.get(index), usedIds, nozzlePositions);
          }
        }
        equipmentInletNozzle.put(unit.getName(), inNozzle);
        registerOutletNozzles(unit, outNozzles, outletStreamToNozzle);
      }
    }

    annotatePortRoles(document, portRoles);

    // Register pass-through streams (e.g., Stream wrapping a separator outlet)
    registerPassThroughStreams(processSystem, outletStreamToNozzle);

    // Build connections from process wiring using stream identity matching
    for (StreamInterface alias : aliases.keySet()) {
      String nozzle = outletStreamToNozzle.get(System.identityHashCode(Dexpi20XmlWriter.resolveAlias(alias, aliases)));
      if (nozzle != null) {
        outletStreamToNozzle.put(System.identityHashCode(alias), nozzle);
      }
    }
    buildConnections(processSystem, outletStreamToNozzle, equipmentInlets, nozzleOwners, connections);

    for (Map.Entry<String, List<DexpiStream>> entry : segmentsBySystem.entrySet()) {
      appendPipingNetworkSystem(document, root, entry.getKey(), entry.getValue(), usedIds);
    }

    // Write Connection elements and valve PipingComponents in a PipingNetworkSystem
    List<double[]> drawingExtents = new ArrayList<>();
    if (!connections.isEmpty() || !valvePipingComponents.isEmpty()) {
      RefrigerationPipeRouting routing = expandedRefrigeration
          ? new RefrigerationPipeRouting(nozzlePositions, drawingExtents)
          : null;
      appendConnectionSystem(document, root, connections, usedIds, valvePipingComponents, nozzlePositions, routing,
          layoutPositions);
    }

    // Off-page connectors (ISO 10628): mark battery-limit feeds and products that are not wired to
    // another unit on this sheet, so the reader knows the line continues off the diagram.
    appendBoundaryConnectors(document, root, connections, equipmentInlets, outletStreamToNozzle, nozzlePositions);

    // Auto-collect instruments from ProcessSystem if not explicitly provided
    Map<String, MeasurementDeviceInterface> effectiveTransmitters = transmitters;
    Map<String, ControllerDeviceInterface> effectiveControllers = controllers;
    if ((effectiveTransmitters == null || effectiveTransmitters.isEmpty())
        && !processSystem.getMeasurementDevices().isEmpty()) {
      effectiveTransmitters = new LinkedHashMap<>();
      for (MeasurementDeviceInterface md : processSystem.getMeasurementDevices()) {
        if (md.getName() != null && !md.getName().trim().isEmpty()) {
          effectiveTransmitters.put(md.getName(), md);
        }
      }
    }
    if ((effectiveControllers == null || effectiveControllers.isEmpty())
        && !processSystem.getControllerDevices().isEmpty()) {
      effectiveControllers = new LinkedHashMap<>();
      for (ControllerDeviceInterface cd : processSystem.getControllerDevices()) {
        if (cd.getName() != null && !cd.getName().trim().isEmpty()) {
          effectiveControllers.put(cd.getName(), cd);
        }
      }
    }

    // When the model carries no instrumentation of its own, synthesize an explicitly identified set
    // of ISA-5.1 measurement proposals. Do not invent PID controllers or final control elements: a
    // closed loop is rendered only when the ProcessSystem contains both the controller and the
    // manipulated equipment. Synthesis is limited to the rich pyDEXPI/P&ID export path; the plain
    // write(...) overloads stay backwards compatible and emit only explicitly present instruments.
    Set<String> synthesizedInstrumentTags = new LinkedHashSet<>();
    if ((effectiveTransmitters == null || effectiveTransmitters.isEmpty())
        && AUTO_SYNTHESIZE_INSTRUMENTS.get().booleanValue() && Boolean.TRUE.equals(OMIT_DEFAULT_NAMESPACE.get())) {
      effectiveTransmitters = new LinkedHashMap<>();
      if (effectiveControllers == null) {
        effectiveControllers = new LinkedHashMap<>();
      }
      synthesizeStandardInstrumentation(processSystem, effectiveTransmitters, synthesizedInstrumentTags);
    }

    List<double[]> instrumentPositions = new ArrayList<>();
    if (effectiveTransmitters != null && !effectiveTransmitters.isEmpty()) {
      Map<String, String> levelSensingLocations = appendLevelSensingLocations(document, effectiveTransmitters,
          synthesizedInstrumentTags, usedIds, layoutPositions, nozzlePositions);
      appendInstruments(document, root, effectiveTransmitters, effectiveControllers, usedIds, layoutPositions,
          nozzlePositions, equipmentInletNozzle, outletStreamToNozzle, connections, synthesizedInstrumentTags,
          levelSensingLocations, instrumentPositions, processSystem);
    }

    // Collect stream data for stream table
    List<DexpiLayoutEngine.StreamTableEntry> streamData = collectStreamTableData(processSystem);
    if (!streamData.isEmpty()) {
      DexpiLayoutEngine.appendStreamTable(document, root, streamData);
    }

    // Append ShapeCatalogue with ISO 10628 standard shapes
    DexpiShapeCatalog.appendShapeCatalogue(document, root);

    // Append Drawing with professional border, zone markers, and title block
    drawingExtents.addAll(instrumentPositions);
    double[] sheetSize = DexpiLayoutEngine.computeSheetSize(layoutPositions, drawingExtents);
    String drawingName = processSystem.getName();
    String today = LocalDate.now().toString();
    DexpiLayoutEngine.appendDrawing(document, root, drawingName, "PID-001", "0", today, sheetSize[0], sheetSize[1]);

    // Battery limit boundary (NORSOK Z-003)
    DexpiLayoutEngine.appendBatteryLimitBoundary(document, root, layoutPositions, drawingExtents, drawingName);

    // Symbol legend (ISO 10628)
    List<String[]> legendEntries = new ArrayList<>();
    legendEntries.add(new String[] {"Process", "Process Line", "0"});
    legendEntries.add(new String[] {"Measure", "Measuring Connection", "0"});
    legendEntries.add(new String[] {"Electric", "Electrical Signal", "2"});
    legendEntries.add(new String[] {"Pneumatic", "Pneumatic Command", "3"});
    DexpiLayoutEngine.appendSymbolLegend(document, root, legendEntries);

    // Revision history (NORSOK Z-003)
    List<String[]> revisions = new ArrayList<>();
    revisions.add(new String[] {"0", today, "Engineering Proposal", "NeqSim", "-"});
    DexpiLayoutEngine.appendRevisionHistory(document, root, revisions, sheetSize[0]);

    writeDocument(document, outputStream);
  }

  private static Document createDocument() throws IOException {
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
      factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
      factory.setNamespaceAware(true);
      factory.setExpandEntityReferences(false);
      factory.setXIncludeAware(false);
      DocumentBuilder builder = factory.newDocumentBuilder();
      return builder.newDocument();
    } catch (ParserConfigurationException e) {
      throw new IOException("Unable to create XML document", e);
    }
  }

  private static Element createPlantInformation(Document document) {
    Element plantInformation = document.createElement("PlantInformation");
    String applicationVersion = ProcessSystem.class.getPackage().getImplementationVersion() == null ? "1.0"
        : ProcessSystem.class.getPackage().getImplementationVersion();
    plantInformation.setAttribute("Application", "NeqSim");
    plantInformation.setAttribute("ApplicationVersion", applicationVersion);
    plantInformation.setAttribute("OriginatingSystem", "NeqSim");
    plantInformation.setAttribute("OriginatingSystemVendor", "Equinor / NeqSim");
    plantInformation.setAttribute("OriginatingSystemVersion", applicationVersion);
    LocalDate date = LocalDate.now();
    LocalTime time = LocalTime.now();
    plantInformation.setAttribute("Date", date.toString());
    plantInformation.setAttribute("Time", time.format(DateTimeFormatter.ISO_LOCAL_TIME));
    plantInformation.setAttribute("Discipline", "Process");
    plantInformation.setAttribute("Is3D", "no");
    plantInformation.setAttribute("SchemaVersion", SCHEMA_VERSION.get().getSchemaVersionAttribute());
    plantInformation.setAttribute("Units", "mm");

    Element unitsOfMeasure = document.createElement("UnitsOfMeasure");
    plantInformation.appendChild(unitsOfMeasure);
    return plantInformation;
  }

  private static void appendProcessUnit(Document document, Element parent, DexpiProcessUnit processUnit,
      Set<String> usedIds, String inletNozzleId, List<String> outletNozzleIds,
      DexpiLayoutEngine.EquipmentPosition position, int labelIndex, Map<String, double[]> nozzlePositions) {
    EquipmentEnum mapped = processUnit.getMappedEquipment();
    String elementName = "Equipment";
    Element element = document.createElement(elementName);

    String componentClass = firstNonBlank(processUnit.getDexpiClass(), defaultComponentClass(mapped, elementName));
    element.setAttribute("ComponentClass", componentClass);
    String equipmentId = uniqueIdentifier(elementName, processUnit.getName(), usedIds);
    element.setAttribute("ID", equipmentId);

    // DEXPI RDL ComponentClassURI
    String classUri = mapComponentClassUri(componentClass);
    if (classUri != null) {
      element.setAttribute("ComponentClassURI", classUri);
    }

    // Add ComponentName referencing shape in ShapeCatalogue
    String shapeName = DexpiShapeCatalog.getShapeName(componentClass);
    if (shapeName != null) {
      element.setAttribute("ComponentName", shapeName);
    }

    // Add graphical layout (Position, Scale, Label)
    if (position != null) {
      DexpiLayoutEngine.appendPosition(document, element, position);
      DexpiLayoutEngine.appendScale(document, element, position);
      String labelId = "EquipmentTagNameLabel-" + labelIndex;
      DexpiLayoutEngine.appendTagNameLabel(document, element, processUnit.getName(), position, labelId, equipmentId);
    }

    // Add Nozzle children
    appendNozzle(document, element, inletNozzleId, usedIds, nozzlePositions);
    for (String outNozzle : outletNozzleIds) {
      appendNozzle(document, element, outNozzle, usedIds, nozzlePositions);
    }

    Element genericAttributes = document.createElement("GenericAttributes");
    genericAttributes.setAttribute("Set", "DexpiAttributes");
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.TAG_NAME, processUnit.getName());
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.LINE_NUMBER, processUnit.getLineNumber());
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.FLUID_CODE, processUnit.getFluidCode());

    // Export sizing attributes
    for (Map.Entry<String, String> sizing : processUnit.getSizingAttributes().entrySet()) {
      appendGenericAttribute(document, genericAttributes, sizing.getKey(), sizing.getValue());
    }

    if (genericAttributes.hasChildNodes()) {
      element.appendChild(genericAttributes);
    }

    parent.appendChild(element);
  }

  /**
   * Appends a native NeqSim equipment (non-DEXPI-origin) to the document using reverse mapping.
   *
   * @param document the XML document
   * @param parent the parent element
   * @param unit the process equipment
   * @param usedIds set of used IDs
   * @param inletNozzleId the inlet nozzle ID to create
   * @param outletNozzleIds the outlet nozzle IDs to create
   * @param position the computed layout position (may be null)
   * @param labelIndex label counter for unique IDs
   * @param nozzlePositions map of nozzle positions for graphical rendering
   */
  private static void appendNativeEquipment(Document document, Element parent, ProcessEquipmentInterface unit,
      Set<String> usedIds, String inletNozzleId, List<String> outletNozzleIds,
      DexpiLayoutEngine.EquipmentPosition position, int labelIndex, Map<String, double[]> nozzlePositions) {
    String componentClass = reverseMapComponentClass(unit);
    if (unit instanceof RefrigerationPlantProjection.Item) {
      unit = ((RefrigerationPlantProjection.Item) unit).getSource();
    }
    String elementName = "Equipment";
    Element element = document.createElement(elementName);

    element.setAttribute("ComponentClass", componentClass);
    String equipmentId = uniqueIdentifier(elementName, unit.getName(), usedIds);
    element.setAttribute("ID", equipmentId);

    // DEXPI RDL ComponentClassURI
    String classUri = mapComponentClassUri(componentClass);
    if (classUri != null) {
      element.setAttribute("ComponentClassURI", classUri);
    }

    // Add ComponentName referencing shape in ShapeCatalogue
    String shapeName = DexpiShapeCatalog.getShapeName(componentClass);
    if (shapeName != null) {
      element.setAttribute("ComponentName", shapeName);
    }

    // Add graphical layout (Position, Scale, Label, EquipmentBarLabel)
    if (position != null) {
      DexpiLayoutEngine.appendPosition(document, element, position);
      DexpiLayoutEngine.appendScale(document, element, position);
      String labelId = "EquipmentTagNameLabel-" + labelIndex;
      DexpiLayoutEngine.appendTagNameLabel(document, element, unit.getName(), position, labelId, equipmentId);
      // Add equipment bar label with P/T/flow data
      appendEquipmentBarFromSimulation(document, element, unit, position, "EquipmentBarLabel-" + labelIndex,
          equipmentId);
      // Equipment orientation marker (ISO 10628)
      String orientation = detectOrientation(unit);
      if (orientation != null) {
        DexpiLayoutEngine.appendOrientationMarker(document, element, orientation, position.x, position.y);
      }
    }

    // Add Nozzle children
    appendNozzle(document, element, inletNozzleId, usedIds, nozzlePositions);
    for (String outNozzle : outletNozzleIds) {
      appendNozzle(document, element, outNozzle, usedIds, nozzlePositions);
    }

    Element genericAttributes = document.createElement("GenericAttributes");
    genericAttributes.setAttribute("Set", "DexpiAttributes");
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.TAG_NAME, unit.getName());

    // Export IEC 81346 reference designation if set
    appendIEC81346Attributes(document, genericAttributes, unit);

    // Export simulation results if the equipment has been run
    appendSimulationResults(document, genericAttributes, unit);

    if (genericAttributes.hasChildNodes()) {
      element.appendChild(genericAttributes);
    }

    // Preserve the scalar specification only. A polytropic or map result is not an isentropic input.
    if (unit.getClass() == Compressor.class) {
      Compressor compressor = (Compressor) unit;
      if (!compressor.usePolytropicCalc() && !compressor.getCompressorChart().isUseCompressorChart()) {
        Element performance = document.createElement("GenericAttributes");
        performance.setAttribute("Set", "NeqSimPerformance");
        appendGenericAttribute(document, performance, DexpiMetadata.ISENTROPIC_EFFICIENCY_FRACTION,
            Double.toString(compressor.getIsentropicEfficiency()));
        element.appendChild(performance);
      }
    }

    // Export mechanical design attributes
    appendMechanicalDesignAttributes(document, element, unit);

    // Export declared nameplate design conditions (design P/T, relief set pressure, fail-safe
    // action)
    appendDesignConditionsAttributes(document, element, unit);

    parent.appendChild(element);
  }

  /**
   * Appends a Nozzle child element to the parent equipment element with optional position.
   *
   * @param document the XML document
   * @param parent the equipment element
   * @param nozzleId the nozzle ID
   * @param usedIds set of used IDs
   * @param nozzlePositions map of nozzle positions (may be null)
   */
  private static Element appendNozzle(Document document, Element parent, String nozzleId, Set<String> usedIds,
      Map<String, double[]> nozzlePositions) {
    if (isBlank(nozzleId)) {
      return null;
    }
    Element nozzle = document.createElement("Nozzle");
    nozzle.setAttribute("ID", nozzleId);
    nozzle.setAttribute("ComponentClass", "Nozzle");
    nozzle.setAttribute("ComponentClassURI", "http://data.posccaesar.org/rdl/RDS415214");
    nozzle.setAttribute("ComponentName", DexpiShapeCatalog.NOZZLE_SHAPE);

    // Add graphical position if available
    if (nozzlePositions != null) {
      double[] pos = nozzlePositions.get(nozzleId);
      if (pos != null) {
        DexpiLayoutEngine.appendNozzlePosition(document, nozzle, pos[0], pos[1]);
      }
    }

    usedIds.add(nozzleId);
    parent.appendChild(nozzle);
    return nozzle;
  }

  /**
   * Creates dedicated, vessel-mounted sensing nozzles for level measurements.
   *
   * <p>
   * A level transmitter is associated with the tank or separator inventory, not its liquid outlet line. Each level
   * measurement therefore receives an explicit sensing nozzle on the vessel shell. Oil and water-interface measurements
   * on a three-phase separator receive distinct tapping points.
   * </p>
   */
  private static Map<String, String> appendLevelSensingLocations(Document document,
      Map<String, MeasurementDeviceInterface> transmitters, Set<String> synthesizedInstrumentTags, Set<String> usedIds,
      Map<String, DexpiLayoutEngine.EquipmentPosition> layoutPositions, Map<String, double[]> nozzlePositions) {
    Map<String, List<Map.Entry<String, MeasurementDeviceInterface>>> byEquipment = new LinkedHashMap<>();
    for (Map.Entry<String, MeasurementDeviceInterface> entry : transmitters.entrySet()) {
      ProcessEquipmentInterface levelEquipment = levelEquipment(entry.getValue());
      if (levelEquipment == null) {
        continue;
      }
      List<Map.Entry<String, MeasurementDeviceInterface>> devices = byEquipment.get(levelEquipment.getName());
      if (devices == null) {
        devices = new ArrayList<>();
        byEquipment.put(levelEquipment.getName(), devices);
      }
      devices.add(entry);
    }

    Map<String, String> result = new HashMap<>();
    for (Map.Entry<String, List<Map.Entry<String, MeasurementDeviceInterface>>> equipmentEntry : byEquipment
        .entrySet()) {
      String equipmentName = equipmentEntry.getKey();
      Element equipmentElement = findComponentElementByTag(document, equipmentName);
      DexpiLayoutEngine.EquipmentPosition position = layoutPositions.get(equipmentName);
      if (equipmentElement == null || position == null) {
        continue;
      }
      List<Map.Entry<String, MeasurementDeviceInterface>> devices = equipmentEntry.getValue();
      devices.sort((first, second) -> Integer.compare(levelTapRank(first.getValue()), levelTapRank(second.getValue())));
      double startY = position.y - 3.0 + (devices.size() - 1) * 4.0;
      for (int index = 0; index < devices.size(); index++) {
        Map.Entry<String, MeasurementDeviceInterface> deviceEntry = devices.get(index);
        String tag = deviceEntry.getKey();
        String nozzleId = uniqueIdentifier("Nozzle", equipmentName + "-" + tag + "-LevelTap", usedIds);
        nozzlePositions.put(nozzleId, new double[] {position.x - 18.0, startY - index * 8.0});
        Element nozzle = appendNozzle(document, equipmentElement, nozzleId, usedIds, nozzlePositions);
        if (nozzle == null) {
          continue;
        }
        Element attributes = document.createElement("GenericAttributes");
        attributes.setAttribute("Set", "InstrumentAttachment");
        appendGenericAttribute(document, attributes, "PhysicalConnectionRole", "LEVEL_SENSING_TAP");
        appendGenericAttribute(document, attributes, "SensingPointType", sensorType(deviceEntry.getValue()));
        appendGenericAttribute(document, attributes, "MeasurementFunctionTag", tag);
        appendGenericAttribute(document, attributes, "EngineeringStatus",
            synthesizedInstrumentTags.contains(tag) ? "PROPOSED" : "MODELLED");
        nozzle.appendChild(attributes);
        result.put(tag, nozzleId);
      }
    }
    return result;
  }

  private static int levelTapRank(MeasurementDeviceInterface device) {
    if (device instanceof OilLevelTransmitter) {
      return 1;
    }
    if (device instanceof WaterLevelTransmitter) {
      return 2;
    }
    return 0;
  }

  private static ProcessEquipmentInterface levelEquipment(MeasurementDeviceInterface device) {
    if (device instanceof LevelTransmitter) {
      return ((LevelTransmitter) device).getLevelEquipment();
    }
    if (device instanceof OilLevelTransmitter) {
      return ((OilLevelTransmitter) device).getSeparator();
    }
    if (device instanceof WaterLevelTransmitter) {
      return ((WaterLevelTransmitter) device).getSeparator();
    }
    return null;
  }

  /**
   * Appends simulation result attributes (P, T, flow) from equipment outlet streams.
   *
   * @param document the XML document
   * @param genericAttributes the GenericAttributes element to append to
   * @param unit the process equipment
   */
  private static void appendSimulationResults(Document document, Element genericAttributes,
      ProcessEquipmentInterface unit) {
    StreamInterface outStream = getEquipmentOutlet(unit);
    if (outStream == null) {
      return;
    }
    try {
      double pressure = outStream.getPressure(DexpiMetadata.DEFAULT_PRESSURE_UNIT);
      appendNumericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_PRESSURE_VALUE, pressure,
          DexpiMetadata.DEFAULT_PRESSURE_UNIT);

      double temperature = outStream.getTemperature(DexpiMetadata.DEFAULT_TEMPERATURE_UNIT);
      appendNumericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_TEMPERATURE_VALUE, temperature,
          DexpiMetadata.DEFAULT_TEMPERATURE_UNIT);

      double flowRate = outStream.getFlowRate(DexpiMetadata.DEFAULT_FLOW_UNIT);
      appendNumericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_FLOW_VALUE, flowRate,
          DexpiMetadata.DEFAULT_FLOW_UNIT);
    } catch (RuntimeException ignored) {
      // Simulation may not have been run — properties unavailable
    }
  }

  /**
   * Appends a GenericAttributes set with mechanical design parameters for the equipment. Only attributes with
   * non-zero/non-default values are exported.
   *
   * @param document the XML document
   * @param parent the equipment element
   * @param unit the process equipment
   */
  private static void appendMechanicalDesignAttributes(Document document, Element parent,
      ProcessEquipmentInterface unit) {
    neqsim.process.mechanicaldesign.MechanicalDesign md = unit.getMechanicalDesign();
    if (md == null) {
      return;
    }

    Element attrs = document.createElement("GenericAttributes");
    attrs.setAttribute("Set", "MechanicalDesign");

    if (md.getInnerDiameter() > 0) {
      appendNumericAttribute(document, attrs, "InnerDiameter", md.getInnerDiameter() * 1000.0, "mm");
    }
    if (md.getOuterDiameter() > 0) {
      appendNumericAttribute(document, attrs, "OuterDiameter", md.getOuterDiameter() * 1000.0, "mm");
    }
    if (md.getWallThickness() > 0) {
      appendNumericAttribute(document, attrs, "WallThickness", md.getWallThickness() * 1000.0, "mm");
    }
    if (md.getTantanLength() > 0) {
      appendNumericAttribute(document, attrs, "TanTanLength", md.getTantanLength() * 1000.0, "mm");
    }
    String material = md.getConstrutionMaterial();
    if (material != null && !material.trim().isEmpty()) {
      appendGenericAttribute(document, attrs, "ConstructionMaterial", material);
    }
    if (md.hasMaxOperationPressure() && md.getMaxOperationPressure() > 0) {
      appendNumericAttribute(document, attrs, "MaxOperationPressure", md.getMaxOperationPressure(), "bara");
      if (md.getMaxDesignPressure() > 0) {
        appendNumericAttribute(document, attrs, "MaxDesignPressure", md.getMaxDesignPressure(), "bara");
      }
    }
    neqsim.process.mechanicaldesign.DesignConditions dc = unit.getDesignConditions();
    if (md.hasMaxOperationTemperature() && md.getMaxOperationTemperature() > 0
        && (dc == null || !dc.isMaxDesignTemperatureSet())) {
      appendNumericAttribute(document, attrs, DexpiMetadata.DESIGN_TEMPERATURE,
          md.getMaxOperationTemperature(DexpiMetadata.DEFAULT_TEMPERATURE_UNIT),
          DexpiMetadata.DEFAULT_TEMPERATURE_UNIT);
    }
    if (md.getWeightTotal() > 0) {
      appendNumericAttribute(document, attrs, "WeightTotal", md.getWeightTotal(), "kg");
    }
    if (md.getPower() > 0) {
      appendNumericAttribute(document, attrs, "DesignPower", md.getPower(), "kW");
    }
    if (md.getDuty() > 0) {
      appendNumericAttribute(document, attrs, "DesignDuty", md.getDuty(), "kW");
    }

    if (attrs.hasChildNodes()) {
      parent.appendChild(attrs);
    }
  }

  /**
   * Appends a GenericAttributes set with the declared nameplate design conditions for the equipment. Only attributes
   * that have been explicitly supplied via {@link ProcessEquipmentInterface#getDesignConditions()} are exported, so the
   * design data survives a P&amp;ID round-trip independently of whether a mechanical sizing run was performed.
   *
   * @param document the XML document
   * @param parent the equipment element
   * @param unit the process equipment
   */
  private static void appendDesignConditionsAttributes(Document document, Element parent,
      ProcessEquipmentInterface unit) {
    neqsim.process.mechanicaldesign.DesignConditions dc = unit.getDesignConditions();
    if (dc == null || dc.isEmpty()) {
      return;
    }

    Element attrs = document.createElement("GenericAttributes");
    attrs.setAttribute("Set", "DesignConditions");

    if (dc.isDesignPressureSet()) {
      appendNumericAttribute(document, attrs, DexpiMetadata.DESIGN_PRESSURE, dc.getDesignPressure(),
          DexpiMetadata.DEFAULT_PRESSURE_UNIT);
    }
    if (dc.isMaxDesignTemperatureSet()) {
      appendNumericAttribute(document, attrs, DexpiMetadata.DESIGN_TEMPERATURE, dc.getMaxDesignTemperature(),
          DexpiMetadata.DEFAULT_TEMPERATURE_UNIT);
    }
    if (dc.isMinDesignTemperatureSet()) {
      appendNumericAttribute(document, attrs, DexpiMetadata.MINIMUM_DESIGN_TEMPERATURE, dc.getMinDesignTemperature(),
          DexpiMetadata.DEFAULT_TEMPERATURE_UNIT);
    }
    if (dc.isReliefSetPressureSet()) {
      appendNumericAttribute(document, attrs, DexpiMetadata.RELIEF_SET_PRESSURE, dc.getReliefSetPressure(),
          DexpiMetadata.DEFAULT_PRESSURE_UNIT);
    }
    if (dc.isCorrosionAllowanceSet()) {
      appendNumericAttribute(document, attrs, DexpiMetadata.CORROSION_ALLOWANCE, dc.getCorrosionAllowance(), "mm");
    }
    if (dc.isConstructionMaterialSet()) {
      appendGenericAttribute(document, attrs, DexpiMetadata.CONSTRUCTION_MATERIAL, dc.getConstructionMaterial());
    }
    if (dc.isFailureActionSet()) {
      appendGenericAttribute(document, attrs, DexpiMetadata.FAILURE_ACTION, dc.getFailureAction().name());
    }

    if (attrs.hasChildNodes()) {
      parent.appendChild(attrs);
    }
  }

  /**
   * Appends an EquipmentBarLabel using simulation results from the equipment outlet.
   *
   * @param document the XML document
   * @param element the equipment element
   * @param unit the process equipment
   * @param position the equipment position
   * @param labelId the unique label ID
   * @param equipmentId the equipment element ID
   */
  private static void appendEquipmentBarFromSimulation(Document document, Element element,
      ProcessEquipmentInterface unit, DexpiLayoutEngine.EquipmentPosition position, String labelId,
      String equipmentId) {
    StreamInterface outStream = getEquipmentOutlet(unit);
    double pressure = Double.NaN;
    double temperature = Double.NaN;
    double flowRate = Double.NaN;
    if (outStream != null) {
      try {
        pressure = outStream.getPressure(DexpiMetadata.DEFAULT_PRESSURE_UNIT);
        temperature = outStream.getTemperature(DexpiMetadata.DEFAULT_TEMPERATURE_UNIT);
        flowRate = outStream.getFlowRate(DexpiMetadata.DEFAULT_FLOW_UNIT);
      } catch (RuntimeException ignored) {
        // Simulation unavailable
      }
    }

    // Collect mechanical design parameters
    List<String[]> mechRows = collectMechanicalDesignRows(unit);

    boolean hasSimData = !Double.isNaN(pressure) || !Double.isNaN(temperature) || !Double.isNaN(flowRate);
    if (!hasSimData && mechRows.isEmpty()) {
      return;
    }

    DexpiLayoutEngine.appendEquipmentBarLabel(document, element, unit.getName(), position, labelId, equipmentId,
        pressure, temperature, flowRate, mechRows.isEmpty() ? null : mechRows);
  }

  /**
   * Collects mechanical design parameters from equipment for display in the bar label. Returns rows only for parameters
   * that have been set (non-zero, non-default).
   *
   * @param unit the process equipment
   * @return list of label-value pairs (may be empty)
   */
  private static List<String[]> collectMechanicalDesignRows(ProcessEquipmentInterface unit) {
    List<String[]> rows = new ArrayList<>();
    neqsim.process.mechanicaldesign.MechanicalDesign md = unit.getMechanicalDesign();
    // Nameplate values take precedence over the sizing margin. Operating stream values are separate.
    neqsim.process.mechanicaldesign.DesignConditions dc = unit.getDesignConditions();
    if (dc != null && dc.isDesignPressureSet()) {
      rows.add(new String[] {"Design P.", formatMechValue(dc.getDesignPressure()) + " bara"});
    } else if (md != null && md.hasMaxOperationPressure() && md.getMaxOperationPressure() > 0
        && md.getMaxDesignPressure() > 0) {
      rows.add(new String[] {"Design P.", formatMechValue(md.getMaxDesignPressure()) + " bara"});
    }
    if (dc != null && dc.isMaxDesignTemperatureSet()) {
      rows.add(new String[] {"Design T.", formatMechValue(dc.getMaxDesignTemperature()) + " \u00B0C"});
    } else if (md != null && md.hasMaxOperationTemperature() && md.getMaxOperationTemperature() > 0) {
      rows.add(new String[] {"Design T.", formatMechValue(md.getMaxOperationTemperature("C")) + " \u00B0C"});
    }
    if (md == null) {
      return rows;
    }

    // Mechanical-design lengths (inner diameter, wall thickness, tan-to-tan length) are stored
    // internally in metres. Convert to millimetres for the P&ID data bar.
    if (md.getInnerDiameter() > 0) {
      rows.add(new String[] {"ID", formatMechValue(md.getInnerDiameter() * 1000.0) + " mm"});
    }
    if (md.getWallThickness() > 0) {
      rows.add(new String[] {"Wall Thk.", formatMechValue(md.getWallThickness() * 1000.0) + " mm"});
    }
    if (md.getTantanLength() > 0) {
      rows.add(new String[] {"Length", formatMechValue(md.getTantanLength() * 1000.0) + " mm"});
    }
    String material = md.getConstrutionMaterial();
    if (material != null && !material.trim().isEmpty() && !"steel".equals(material)) {
      rows.add(new String[] {"Material", material});
    }
    if (md.getWeightTotal() > 0) {
      rows.add(new String[] {"Weight", formatMechValue(md.getWeightTotal()) + " kg"});
    }
    return rows;
  }

  /**
   * Formats a mechanical design value for display.
   *
   * @param value the value to format
   * @return formatted string
   */
  private static String formatMechValue(double value) {
    if (Math.abs(value - Math.round(value)) < 0.01) {
      return String.valueOf(Math.round(value));
    }
    return String.format(Locale.ROOT, "%.1f", value);
  }

  /**
   * Gets the outlet stream of a process equipment for simulation result extraction.
   *
   * @param unit the process equipment
   * @return the outlet stream, or null if not available
   */
  private static StreamInterface getEquipmentOutlet(ProcessEquipmentInterface unit) {
    return DexpiStreamUtils.getGasOutletStream(unit);
  }

  /**
   * Returns the DEXPI ComponentClass string for a native NeqSim equipment type.
   *
   * @param unit the process equipment
   * @return the DEXPI ComponentClass name
   */
  private static String reverseMapComponentClass(ProcessEquipmentInterface unit) {
    if (unit instanceof RefrigerationPlantProjection.Item) {
      return ((RefrigerationPlantProjection.Item) unit).getDexpiClass();
    }
    if (unit instanceof MultiStreamHeatExchangerInterface || Boolean.TRUE.equals(OMIT_DEFAULT_NAMESPACE.get())
        && unit instanceof Cooler && !(unit instanceof AirCooler)) {
      return "HeatExchanger";
    }
    if (unit instanceof ThreePhaseSeparator) {
      return "ThreePhaseSeparator";
    }
    if (unit instanceof Separator) {
      return "Separator";
    }
    if (unit instanceof Compressor) {
      return "CentrifugalCompressor";
    }
    if (unit instanceof Pump) {
      return "CentrifugalPump";
    }
    if (unit instanceof Cooler) {
      return "AirCoolingSystem";
    }
    if (unit instanceof HeatExchanger) {
      return "ShellAndTubeHeatExchanger";
    }
    if (unit instanceof Heater) {
      return "FiredHeater";
    }
    if (unit instanceof Tank) {
      return "Tank";
    }
    if (unit instanceof Filter) {
      return "Filter";
    }
    if (unit instanceof ThrottlingValve) {
      return reverseMapValveClass(unit);
    }
    if (unit instanceof Expander) {
      return "Expander";
    }
    if (unit instanceof DistillationColumn) {
      return "DistillationColumn";
    }
    if (unit instanceof Mixer) {
      return "Mixer";
    }
    if (unit instanceof Splitter) {
      return "Splitter";
    }
    return "Equipment";
  }

  /**
   * Returns {@code true} if the unit represents a DEXPI piping component (valve) rather than an Equipment element. In
   * the DEXPI schema, valves are PipingComponent elements and should be embedded inside PipingNetworkSegment elements
   * rather than exported as top-level Equipment.
   *
   * @param unit the process equipment to check
   * @return true if the unit should be rendered as a PipingComponent
   */
  private static boolean isValveType(ProcessEquipmentInterface unit) {
    return unit instanceof ThrottlingValve
        || unit instanceof RefrigerationPlantProjection.Item && ((RefrigerationPlantProjection.Item) unit).isValve();
  }

  /**
   * Builds a PipingComponent XML element for a valve unit.
   *
   * @param document the XML document
   * @param unit the valve unit
   * @param usedIds set of used IDs
   * @param inletNozzleId the inlet nozzle ID
   * @param outletNozzleIds the outlet nozzle IDs
   * @param position the computed layout position (may be null)
   * @param labelIndex label counter for unique IDs
   * @param nozzlePositions map of nozzle positions for graphical rendering
   * @return the PipingComponent element
   */
  private static Element buildValvePipingComponent(Document document, ProcessEquipmentInterface unit,
      Set<String> usedIds, String inletNozzleId, List<String> outletNozzleIds,
      DexpiLayoutEngine.EquipmentPosition position, int labelIndex, Map<String, double[]> nozzlePositions) {
    String componentClass = reverseMapComponentClass(unit);
    Element element = document.createElement("PipingComponent");
    element.setAttribute("ComponentClass", componentClass);
    String valveId = uniqueIdentifier("PipingComponent", unit.getName(), usedIds);
    element.setAttribute("ID", valveId);
    String shapeName = DexpiShapeCatalog.getShapeName(componentClass);
    if (shapeName != null) {
      element.setAttribute("ComponentName", shapeName);
    }

    // Add graphical layout (Position, Scale, Label)
    if (position != null) {
      DexpiLayoutEngine.appendPosition(document, element, position);
      DexpiLayoutEngine.appendScale(document, element, position);
      String labelId = "ValveTagNameLabel-" + labelIndex;
      DexpiLayoutEngine.appendTagNameLabel(document, element, unit.getName(), position, labelId, valveId);
    }

    appendNozzle(document, element, inletNozzleId, usedIds, nozzlePositions);
    for (String outNozzle : outletNozzleIds) {
      appendNozzle(document, element, outNozzle, usedIds, nozzlePositions);
    }

    Element genericAttributes = document.createElement("GenericAttributes");
    genericAttributes.setAttribute("Set", "DexpiAttributes");
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.TAG_NAME, unit.getName());
    appendSimulationResults(document, genericAttributes, unit);

    // Valve fail position marker (NORSOK Z-003)
    String failPos = detectFailPosition(unit);
    if (failPos != null) {
      appendGenericAttribute(document, genericAttributes, DexpiMetadata.FAIL_POSITION, failPos);
      if (position != null) {
        DexpiLayoutEngine.appendFailPositionMarker(document, element, failPos, position.x, position.y);
      }
    }

    // Export valve Cv (flow coefficient)
    if (unit instanceof ThrottlingValve) {
      double cv = ((ThrottlingValve) unit).getCv();
      if (cv > 0 && !Double.isNaN(cv) && !Double.isInfinite(cv)) {
        appendNumericAttribute(document, genericAttributes, DexpiMetadata.VALVE_CV, cv, "");
      }
    }

    if (genericAttributes.hasChildNodes()) {
      element.appendChild(genericAttributes);
    }
    if (unit instanceof HIPPSValve) {
      appendHippsSafetyMetadata(document, element, (HIPPSValve) unit, null);
    }

    return element;
  }

  /**
   * Simple connection descriptor linking an outlet nozzle to an inlet nozzle.
   */
  private static class NozzleConnection {
    private final String fromNozzle;
    private final String toNozzle;
    private final StreamInterface stream;
    private final ProcessEquipmentInterface sourceEquipment;
    private final ProcessEquipmentInterface targetEquipment;
    private String segmentId;

    NozzleConnection(String fromNozzle, String toNozzle) {
      this(fromNozzle, toNozzle, null, null, null);
    }

    NozzleConnection(String fromNozzle, String toNozzle, StreamInterface stream) {
      this(fromNozzle, toNozzle, stream, null, null);
    }

    NozzleConnection(String fromNozzle, String toNozzle, StreamInterface stream,
        ProcessEquipmentInterface sourceEquipment, ProcessEquipmentInterface targetEquipment) {
      this.fromNozzle = fromNozzle;
      this.toNozzle = toNozzle;
      this.stream = stream;
      this.sourceEquipment = sourceEquipment;
      this.targetEquipment = targetEquipment;
    }
  }

  /** Source-backed line designation and endpoint property state for one routed connection. */
  private static final class LineMetadata {
    private String lineNumber;
    private String fluidCode;
    private String nominalDiameter;
    private String pipingClassCode;
    private String insulationType;
    private String sizeDisplay;
    private String sizeStatus;
    private String metadataSource;
    private String sourceSize;
    private String targetSize;
    private String sourcePipingClass;
    private String targetPipingClass;
    private String sourceInsulation;
    private String targetInsulation;
    private boolean sizeChange;
    private boolean pipingClassChange;
    private boolean insulationChange;

    String lineLabel() {
      return new NorsokLineNumber().size(sizeDisplay == null ? "SIZE?" : sizeDisplay).fluidCode(fluidCode)
          .sequence(lineNumber).pipingClass(pipingClassCode).insulation(insulationType).build();
    }
  }

  private static void registerNozzleOwners(ProcessEquipmentInterface unit, String inletNozzle,
      List<String> outletNozzles, Map<String, ProcessEquipmentInterface> nozzleOwners) {
    nozzleOwners.put(inletNozzle, unit);
    for (String outletNozzle : outletNozzles) {
      nozzleOwners.put(outletNozzle, unit);
    }
  }

  /**
   * Registers outlet stream identity hashes to their nozzle IDs.
   *
   * <p>
   * For single-outlet equipment, the first (and only) nozzle maps to the gas/primary outlet. For separators, the first
   * nozzle maps to the gas outlet, the second to the liquid outlet, and for three-phase separators, the third maps to
   * the water outlet.
   * </p>
   *
   * @param unit the process equipment
   * @param outNozzles the list of outlet nozzle IDs
   * @param outletStreamToNozzle map to populate with identity hash to nozzle ID
   */
  private static void registerOutletNozzles(ProcessEquipmentInterface unit, List<String> outNozzles,
      Map<Integer, String> outletStreamToNozzle) {
    if (unit instanceof RefrigerationPlantProjection.Item || unit instanceof MultiStreamHeatExchangerInterface) {
      List<StreamInterface> outlets = unit.getOutletStreams();
      for (int index = 0; index < outlets.size(); index++) {
        outletStreamToNozzle.put(System.identityHashCode(outlets.get(index)), outNozzles.get(index));
      }
      return;
    }
    if (unit instanceof Splitter) {
      Splitter splitter = (Splitter) unit;
      for (int i = 0; i < outNozzles.size(); i++) {
        StreamInterface branch = splitter.getSplitStream(i);
        if (branch != null) {
          outletStreamToNozzle.put(System.identityHashCode(branch), outNozzles.get(i));
        }
      }
      return;
    }
    StreamInterface gasOut = DexpiStreamUtils.getGasOutletStream(unit);
    if (gasOut != null && !outNozzles.isEmpty()) {
      outletStreamToNozzle.put(System.identityHashCode(gasOut), outNozzles.get(0));
    }
    if (outNozzles.size() > 1) {
      StreamInterface liqOut = DexpiStreamUtils.getLiquidOutletStream(unit);
      if (liqOut != null) {
        outletStreamToNozzle.put(System.identityHashCode(liqOut), outNozzles.get(1));
      }
    }
    if (outNozzles.size() > 2) {
      StreamInterface waterOut = DexpiStreamUtils.getWaterOutletStream(unit);
      if (waterOut != null) {
        outletStreamToNozzle.put(System.identityHashCode(waterOut), outNozzles.get(2));
      }
    }
  }

  /**
   * Registers nozzle positions for connection line geometry.
   *
   * <p>
   * Inlet nozzles are placed at the left edge of the equipment shape (x - 10), and outlet nozzles at the right edge (x
   * + 10). Multiple outlets are vertically offset to match the layout.
   * </p>
   *
   * @param position the equipment position (may be null)
   * @param inNozzle the inlet nozzle ID
   * @param outNozzles the outlet nozzle IDs
   * @param nozzlePositions map to populate with nozzle ID to {x, y} coordinates
   */
  private static void registerNozzlePositions(DexpiLayoutEngine.EquipmentPosition position, String inNozzle,
      List<String> outNozzles, Map<String, double[]> nozzlePositions) {
    if (position == null) {
      return;
    }
    // Inlet nozzle at left edge of equipment shape (center height)
    nozzlePositions.put(inNozzle, new double[] {position.x - 18.0, position.y});

    // Phase-aware nozzle placement per P&ID convention (ISO 10628):
    // Gas exits TOP of equipment (highest Y in Y-up coords)
    // Oil/liquid exits BOTTOM of equipment
    // Water exits below oil (heaviest phase at very bottom)
    if (outNozzles.size() == 1) {
      // Single outlet — same height as center (TwoPortEquipment)
      nozzlePositions.put(outNozzles.get(0), new double[] {position.x + 18.0, position.y});
    } else if (outNozzles.size() == 2) {
      // 2-phase separator: gas at top, liquid at bottom
      nozzlePositions.put(outNozzles.get(0), new double[] {position.x + 18.0, position.y + 8.0}); // gas
      // (top)
      nozzlePositions.put(outNozzles.get(1), new double[] {position.x + 18.0, position.y - 8.0}); // liquid
      // (bottom)
    } else if (outNozzles.size() > 3) {
      // Multi-branch splitter: evenly spaced outlets from top to bottom
      for (int i = 0; i < outNozzles.size(); i++) {
        nozzlePositions.put(outNozzles.get(i),
            new double[] {position.x + 18.0, position.y + 8.0 - 16.0 * i / (outNozzles.size() - 1)});
      }
    } else if (outNozzles.size() == 3) {
      // 3-phase separator: gas top, oil middle, water bottom
      nozzlePositions.put(outNozzles.get(0), new double[] {position.x + 18.0, position.y + 8.0}); // gas
      // (top)
      nozzlePositions.put(outNozzles.get(1), new double[] {position.x + 18.0, position.y - 4.0}); // oil
      // (middle-low)
      nozzlePositions.put(outNozzles.get(2), new double[] {position.x + 18.0, position.y - 12.0}); // water
      // (bottom)
    }
  }

  /**
   * Returns the number of outlet nozzles to create for a unit: one per splitter branch, two for a separator, three for
   * a three-phase separator and one otherwise.
   *
   * @param unit the equipment unit
   * @return outlet nozzle count, at least one
   */
  private static int outletNozzleCount(ProcessEquipmentInterface unit) {
    if (unit instanceof Splitter || unit instanceof RefrigerationPlantProjection.Item
        || unit instanceof MultiStreamHeatExchangerInterface) {
      List<StreamInterface> outlets = unit.getOutletStreams();
      return Math.max(1, outlets == null ? 1 : outlets.size());
    }
    if (!DexpiStreamUtils.isMultiOutlet(unit)) {
      return 1;
    }
    return unit instanceof ThreePhaseSeparator ? 3 : 2;
  }

  /**
   * Records the process role and outlet index of the nozzles of one unit.
   *
   * <p>
   * The roles are written as the {@code NeqSimPortAttributes} generic-attribute set on each nozzle so that
   * {@link DexpiSimulationBuilder} can rebuild a faithful simulation: which separator outlet carries gas, liquid or
   * water and which splitter branch a line leaves from. Receiving tools that do not know the set can ignore it.
   * </p>
   *
   * @param unit the equipment unit
   * @param inNozzle the inlet nozzle id
   * @param outNozzles the outlet nozzle ids in outlet order
   * @param portRoles map to populate with nozzle id to {role, index}
   */
  private static void registerPortRoles(ProcessEquipmentInterface unit, String inNozzle, List<String> outNozzles,
      Map<String, String[]> portRoles) {
    portRoles.put(inNozzle, new String[] {DexpiFlowsheetGraph.ROLE_INLET, null});
    boolean threePhase = unit instanceof ThreePhaseSeparator;
    boolean separator = threePhase || unit instanceof Separator;
    for (int i = 0; i < outNozzles.size(); i++) {
      String role = DexpiFlowsheetGraph.ROLE_OUTLET;
      if (separator) {
        if (i == 0) {
          role = DexpiFlowsheetGraph.ROLE_GAS;
        } else if (i == 1) {
          role = threePhase ? DexpiFlowsheetGraph.ROLE_OIL : DexpiFlowsheetGraph.ROLE_LIQUID;
        } else {
          role = DexpiFlowsheetGraph.ROLE_WATER;
        }
      }
      portRoles.put(outNozzles.get(i), new String[] {role, Integer.toString(i)});
    }
  }

  /**
   * Writes the recorded port roles as a {@code NeqSimPortAttributes} generic-attribute set on each nozzle.
   *
   * @param document the XML document
   * @param portRoles nozzle id to {role, index}
   */
  private static void annotatePortRoles(Document document, Map<String, String[]> portRoles) {
    NodeList nozzles = document.getElementsByTagName("Nozzle");
    for (int i = 0; i < nozzles.getLength(); i++) {
      Element nozzle = (Element) nozzles.item(i);
      String[] role = portRoles.get(nozzle.getAttribute("ID"));
      if (role == null) {
        continue;
      }
      Element set = document.createElement("GenericAttributes");
      set.setAttribute("Set", DexpiFlowsheetGraph.PORT_ATTRIBUTE_SET);
      appendGenericAttribute(document, set, DexpiFlowsheetGraph.PORT_ROLE, role[0]);
      if (role[1] != null) {
        appendGenericAttribute(document, set, DexpiFlowsheetGraph.PORT_INDEX, role[1]);
      }
      nozzle.appendChild(set);
    }
  }

  /**
   * Registers pass-through Streams in the outlet-stream-to-nozzle map.
   *
   * <p>
   * When a user creates {@code new Stream("gas-out", separator.getGasOutStream())}, the wrapping Stream delegates
   * {@code getFluid()} to the source. This method detects such wrappers by matching fluid identity and registers the
   * wrapper itself so downstream equipment that took the wrapper as its inlet can be connected.
   * </p>
   *
   * @param processSystem the process system
   * @param outletStreamToNozzle map of outlet stream identity hash to nozzle ID
   */
  private static void registerPassThroughStreams(ProcessSystem processSystem,
      Map<Integer, String> outletStreamToNozzle) {
    // Build a lookup of registered outlet fluid identity -> nozzle ID
    Map<Integer, String> fluidToNozzle = new HashMap<>();
    for (Map.Entry<Integer, String> entry : outletStreamToNozzle.entrySet()) {
      // Find the stream object matching this identity hash
      for (ProcessEquipmentInterface unit : processSystem.getUnitOperations()) {
        StreamInterface outStream = DexpiStreamUtils.getGasOutletStream(unit);
        if (outStream != null && System.identityHashCode(outStream) == entry.getKey() && outStream.getFluid() != null) {
          fluidToNozzle.put(System.identityHashCode(outStream.getFluid()), entry.getValue());
        }
        StreamInterface liqStream = DexpiStreamUtils.getLiquidOutletStream(unit);
        if (liqStream != null && System.identityHashCode(liqStream) == entry.getKey() && liqStream.getFluid() != null) {
          fluidToNozzle.put(System.identityHashCode(liqStream.getFluid()), entry.getValue());
        }
        StreamInterface waterStream = DexpiStreamUtils.getWaterOutletStream(unit);
        if (waterStream != null && System.identityHashCode(waterStream) == entry.getKey()
            && waterStream.getFluid() != null) {
          fluidToNozzle.put(System.identityHashCode(waterStream.getFluid()), entry.getValue());
        }
      }
    }
    // For each plain Stream in the process, check if its fluid delegates to a
    // registered outlet
    for (ProcessEquipmentInterface unit : processSystem.getUnitOperations()) {
      if (unit instanceof Stream) {
        Stream stream = (Stream) unit;
        if (stream.getFluid() != null) {
          String nozzle = fluidToNozzle.get(System.identityHashCode(stream.getFluid()));
          if (nozzle != null) {
            outletStreamToNozzle.put(System.identityHashCode(stream), nozzle);
          }
        }
      }
    }
  }

  /**
   * Builds connections between equipment by matching inlet stream identity to outlet stream nozzles.
   *
   * <p>
   * For each equipment that extends {@link TwoPortEquipment}, the inlet stream is looked up in the
   * outlet-stream-to-nozzle map to find the upstream nozzle. This correctly resolves branching (e.g. separator gas and
   * liquid outlets going to different downstream equipment).
   * </p>
   *
   * @param processSystem the process system
   * @param outletStreamToNozzle map of outlet stream identity hash to nozzle ID
   * @param inletNozzles map of equipment name to inlet nozzle ID
   * @param connections list to populate with connections
   */
  private static void buildConnections(ProcessSystem processSystem, Map<Integer, String> outletStreamToNozzle,
      Map<String, List<String>> inletNozzles, Map<String, ProcessEquipmentInterface> nozzleOwners,
      List<NozzleConnection> connections) {
    for (ProcessEquipmentInterface unit : processSystem.getUnitOperations()) {
      if (unit instanceof Stream || unit instanceof DexpiStream) {
        continue;
      }
      List<StreamInterface> inStreams = DexpiLayoutEngine.resolveInletStreams(unit);
      if (!inletNozzles.containsKey(unit.getName())) {
        continue;
      }
      for (int index = 0; index < inStreams.size(); index++) {
        StreamInterface inletStream = inStreams.get(index);
        String fromNozzle = outletStreamToNozzle.get(System.identityHashCode(inletStream));
        List<String> ports = inletNozzles.get(unit.getName());
        String toNozzle = ports.get(ports.size() == 1 ? 0 : index);
        if (fromNozzle != null && toNozzle != null) {
          connections.add(new NozzleConnection(fromNozzle, toNozzle, inletStream, nozzleOwners.get(fromNozzle), unit));
        }
      }
    }
  }

  /**
   * Appends a PipingNetworkSystem containing Connection elements for equipment wiring.
   *
   * @param document the XML document
   * @param parent the root element
   * @param connections the list of connections
   * @param usedIds set of used IDs
   * @param routing optional routing of refrigerant circuits around equipment
   * @param valvePipingComponents pre-built PipingComponent elements for valves, keyed by inlet nozzle ID
   * @param nozzlePositions map of nozzle ID to {x, y} coordinates for line geometry
   */
  private static void appendConnectionSystem(Document document, Element parent, List<NozzleConnection> connections,
      Set<String> usedIds, Map<String, Element> valvePipingComponents, Map<String, double[]> nozzlePositions,
      RefrigerationPipeRouting routing, Map<String, DexpiLayoutEngine.EquipmentPosition> layoutPositions) {
    Element systemElement = document.createElement("PipingNetworkSystem");
    systemElement.setAttribute("ComponentClass", "PipingNetworkSystem");
    systemElement.setAttribute("ID", uniqueIdentifier("PipingNetworkSystem", "Connections", usedIds));

    Set<String> consumedValveNozzles = new HashSet<>();
    int streamCounter = 1;

    // Collected horizontal and vertical sub-segments for the line-crossing-hop post-pass.
    List<double[]> horizontalSegments = new ArrayList<>();
    List<double[]> verticalSegments = new ArrayList<>();

    for (NozzleConnection conn : connections) {
      Element segmentElement = document.createElement("PipingNetworkSegment");
      segmentElement.setAttribute("ComponentClass", "PipingNetworkSegment");
      conn.segmentId = uniqueIdentifier("PipingNetworkSegment", "Conn", usedIds);
      segmentElement.setAttribute("ID", conn.segmentId);

      // Add connection line geometry if nozzle positions are available
      double[] fromPos = nozzlePositions.get(conn.fromNozzle);
      double[] toPos = nozzlePositions.get(conn.toNozzle);
      DexpiServiceClassifier.ServiceType service = DexpiServiceClassifier.classify(conn.stream, 0.0);
      LineMetadata lineMetadata = resolveLineMetadata(conn, service, streamCounter);
      if (fromPos != null && toPos != null) {
        double[][] route = routing == null
            ? DexpiLayoutEngine.routeAvoiding(fromPos[0], fromPos[1], toPos[0], toPos[1], layoutPositions,
                unitName(conn.sourceEquipment), unitName(conn.targetEquipment))
            : routing.route(fromPos, toPos);
        if (route.length == 6) {
          DexpiLayoutEngine.appendServiceRoute(document, segmentElement, route, service);
        } else {
          DexpiLayoutEngine.appendServiceConnectionLine(document, segmentElement, fromPos[0], fromPos[1], toPos[0],
              toPos[1], service);
        }
        collectRouteSegments(route, horizontalSegments, verticalSegments);
        if (route.length == 6) {
          // Place both the direction arrow and the line identifier on the overhead run.
          fromPos = route[2];
          toPos = route[3];
        }
        // Add flow direction arrow at midpoint of connection line
        DexpiLayoutEngine.appendFlowArrow(document, segmentElement, fromPos[0], fromPos[1], toPos[0], toPos[1]);
        // Add stream number label above line midpoint
        DexpiLayoutEngine.appendStreamLabel(document, segmentElement, String.valueOf(streamCounter), fromPos[0],
            fromPos[1], toPos[0], toPos[1]);
        // Add a NORSOK Z-003 line-identification label (size-fluidcode-sequence) below the
        // line.
        DexpiLayoutEngine.appendLineIdLabel(document, segmentElement, lineMetadata.lineLabel(), fromPos[0], fromPos[1],
            toPos[0], toPos[1]);
        appendLinePropertyChangeArtifacts(document, segmentElement, lineMetadata, usedIds, fromPos, toPos);
      }

      // Attach operating line data (service, P, T, flow) as DEXPI generic attributes.
      appendConnectionLineAttributes(document, segmentElement, conn.stream, service, lineMetadata);
      streamCounter++;

      // Check if the target nozzle belongs to a pre-built valve PipingComponent
      Element valveElement = valvePipingComponents.get(conn.toNozzle);
      if (valveElement != null) {
        // Embed the valve as a PipingComponent inside this segment
        segmentElement.appendChild(valveElement);
        consumedValveNozzles.add(conn.toNozzle);
      } else {
        // Add an inline PipingComponent so the segment has at least one item.
        // pyDEXPI requires non-empty segment items for connection resolution.
        String pipeId = uniqueIdentifier("PipingComponent", "Conn", usedIds);
        Element pipeElement = document.createElement("PipingComponent");
        pipeElement.setAttribute("ComponentClass", "PipingComponent");
        pipeElement.setAttribute("ID", pipeId);
        String pipeNozzleIn = uniqueIdentifier("Nozzle", pipeId + "-in", usedIds);
        String pipeNozzleOut = uniqueIdentifier("Nozzle", pipeId + "-out", usedIds);
        Element pipeNzIn = document.createElement("Nozzle");
        pipeNzIn.setAttribute("ID", pipeNozzleIn);
        pipeElement.appendChild(pipeNzIn);
        Element pipeNzOut = document.createElement("Nozzle");
        pipeNzOut.setAttribute("ID", pipeNozzleOut);
        pipeElement.appendChild(pipeNzOut);
        segmentElement.appendChild(pipeElement);
      }

      // Single Connection element per segment (pyDEXPI requirement)
      Element connElement = document.createElement("Connection");
      connElement.setAttribute("FromID", conn.fromNozzle);
      connElement.setAttribute("ToID", conn.toNozzle);
      segmentElement.appendChild(connElement);

      systemElement.appendChild(segmentElement);
    }

    // Add standalone segments for any valve PipingComponents not consumed by
    // connections
    for (Map.Entry<String, Element> entry : valvePipingComponents.entrySet()) {
      if (!consumedValveNozzles.contains(entry.getKey())) {
        Element segmentElement = document.createElement("PipingNetworkSegment");
        segmentElement.setAttribute("ComponentClass", "PipingNetworkSegment");
        segmentElement.setAttribute("ID", uniqueIdentifier("PipingNetworkSegment", "Valve", usedIds));
        segmentElement.appendChild(entry.getValue());
        systemElement.appendChild(segmentElement);
      }
    }

    // Line-crossing post-pass (ISO 10628): draw a small "hop" arc wherever a horizontal pipe run
    // crosses the interior of a vertical riser belonging to a different connection. Connected
    // tee-junctions (shared endpoints) are not hopped because appendCrossingHop excludes endpoints.
    appendCrossingHops(document, systemElement, horizontalSegments, verticalSegments);

    parent.appendChild(systemElement);
  }

  /**
   * Splits an orthogonal connection route into its horizontal and vertical sub-segments and records them for the later
   * line-crossing-hop pass.
   *
   * @param points routed polyline coordinates
   * @param horizontalSegments collector of {x1, x2, y} horizontal sub-segments
   * @param verticalSegments collector of {x, y1, y2} vertical sub-segments
   */
  private static void collectRouteSegments(double[][] points, List<double[]> horizontalSegments,
      List<double[]> verticalSegments) {
    for (int i = 0; i + 1 < points.length; i++) {
      double x1 = points[i][0];
      double y1 = points[i][1];
      double x2 = points[i + 1][0];
      double y2 = points[i + 1][1];
      if (Math.abs(y1 - y2) < 0.5) {
        horizontalSegments.add(new double[] {x1, x2, y1});
      } else if (Math.abs(x1 - x2) < 0.5) {
        verticalSegments.add(new double[] {x1, y1, y2});
      }
    }
  }

  /**
   * Appends line-crossing hop arcs for every horizontal sub-segment that crosses the interior of a vertical
   * sub-segment.
   *
   * @param document the XML document
   * @param parent the PipingNetworkSystem element to append the hop arcs to
   * @param horizontalSegments {x1, x2, y} horizontal sub-segments
   * @param verticalSegments {x, y1, y2} vertical sub-segments
   */
  private static void appendCrossingHops(Document document, Element parent, List<double[]> horizontalSegments,
      List<double[]> verticalSegments) {
    for (double[] h : horizontalSegments) {
      for (double[] v : verticalSegments) {
        DexpiLayoutEngine.appendCrossingHop(document, parent, h[0], h[1], h[2], v[0], v[1], v[2]);
      }
    }
  }

  /**
   * Appends off-page connector symbols for battery-limit feeds and products. A feed is a unit inlet nozzle that is
   * never the destination of an internal connection; a product is an outlet nozzle that is never the source of an
   * internal connection.
   *
   * @param document the XML document
   * @param parent the root PlantModel element
   * @param connections the internal nozzle-to-nozzle connections
   * @param equipmentInlets map of unit name to its inlet nozzle IDs
   * @param outletStreamToNozzle map of outlet stream identity hash to its nozzle ID
   * @param nozzlePositions map of nozzle ID to {x, y} coordinates
   */
  private static void appendBoundaryConnectors(Document document, Element parent, List<NozzleConnection> connections,
      Map<String, List<String>> equipmentInlets, Map<Integer, String> outletStreamToNozzle,
      Map<String, double[]> nozzlePositions) {
    Set<String> wiredToNozzles = new HashSet<>();
    Set<String> wiredFromNozzles = new HashSet<>();
    for (NozzleConnection conn : connections) {
      wiredToNozzles.add(conn.toNozzle);
      wiredFromNozzles.add(conn.fromNozzle);
    }

    // Feed connectors: an inlet nozzle that nothing on this sheet feeds.
    for (Map.Entry<String, List<String>> entry : equipmentInlets.entrySet()) {
      for (String nozzle : entry.getValue()) {
        double[] pos = nozzlePositions.get(nozzle);
        if (!wiredToNozzles.contains(nozzle) && pos != null) {
          DexpiLayoutEngine.appendOffPageConnector(document, parent, pos[0] - 18.0, pos[1], "FEED " + entry.getKey(),
              true);
        }
      }
    }

    // Product connectors: an outlet nozzle that feeds nothing on this sheet.
    for (String outNozzle : new LinkedHashSet<>(outletStreamToNozzle.values())) {
      if (wiredFromNozzles.contains(outNozzle)) {
        continue;
      }
      double[] pos = nozzlePositions.get(outNozzle);
      if (pos == null) {
        continue;
      }
      DexpiLayoutEngine.appendOffPageConnector(document, parent, pos[0] + 18.0, pos[1], "PRODUCT", true);
    }
  }

  private static LineMetadata resolveLineMetadata(NozzleConnection connection,
      DexpiServiceClassifier.ServiceType service, int streamCounter) {
    LineMetadata metadata = new LineMetadata();
    DexpiStream dexpiStream = connection.stream instanceof DexpiStream ? (DexpiStream) connection.stream : null;
    metadata.lineNumber = dexpiStream == null ? null : trimToNull(dexpiStream.getLineNumber());
    DexpiLineList.Line declared = LINE_LIST.get() == null ? null
        : LINE_LIST.get().find(unitName(connection.sourceEquipment), unitName(connection.targetEquipment));
    if (metadata.lineNumber == null && declared != null) {
      metadata.lineNumber = trimToNull(declared.getNumber());
    }
    if (metadata.lineNumber == null) {
      metadata.lineNumber = String.format(Locale.ROOT, "%03d", streamCounter);
    }
    metadata.fluidCode = dexpiStream == null ? null : trimToNull(dexpiStream.getFluidCode());
    if (metadata.fluidCode == null && service != null) {
      metadata.fluidCode = service.getFluidCode();
    }
    metadata.nominalDiameter = dexpiStream == null ? null : trimToNull(dexpiStream.getNominalDiameterRepresentation());
    metadata.pipingClassCode = dexpiStream == null ? null : trimToNull(dexpiStream.getPipingClassCode());
    metadata.insulationType = dexpiStream == null ? null : trimToNull(dexpiStream.getInsulationType());

    if (declared != null) {
      metadata.fluidCode = firstNonBlank(declared.getFluidCode(), metadata.fluidCode);
      metadata.nominalDiameter = firstNonBlank(declared.getNominalDiameter(), metadata.nominalDiameter);
      metadata.pipingClassCode = firstNonBlank(declared.getPipingClass(), metadata.pipingClassCode);
    }

    String sourceNominal = firstNonBlank(
        dexpiStream == null ? null : dexpiStream.getFlowInNominalDiameterRepresentation(),
        endpointNominalDiameter(connection.sourceEquipment));
    String targetNominal = firstNonBlank(
        dexpiStream == null ? null : dexpiStream.getFlowOutNominalDiameterRepresentation(),
        endpointNominalDiameter(connection.targetEquipment));
    String sourceModelSize = endpointModelInsideDiameter(connection.sourceEquipment);
    String targetModelSize = endpointModelInsideDiameter(connection.targetEquipment);
    boolean hasNominalBasis = firstNonBlank(metadata.nominalDiameter, sourceNominal, targetNominal) != null;
    if (hasNominalBasis) {
      // A nominal diameter and a hydraulic inside diameter are different engineering
      // properties. Compare only nominal-to-nominal values; the line-level nominal
      // diameter applies to an endpoint unless that endpoint provides an override.
      metadata.sourceSize = firstNonBlank(sourceNominal, metadata.nominalDiameter);
      metadata.targetSize = firstNonBlank(targetNominal, metadata.nominalDiameter);
    } else {
      metadata.sourceSize = sourceModelSize;
      metadata.targetSize = targetModelSize;
    }
    metadata.sizeDisplay = firstNonBlank(metadata.nominalDiameter, sourceNominal, targetNominal, sourceModelSize,
        targetModelSize);
    if (firstNonBlank(metadata.nominalDiameter, sourceNominal, targetNominal) != null) {
      metadata.sizeStatus = "SOURCE_NOMINAL_DIAMETER";
      metadata.metadataSource = dexpiStream != null && metadata.nominalDiameter != null ? "DEXPI_STREAM"
          : "DEXPI_EQUIPMENT";
    } else if (firstNonBlank(sourceModelSize, targetModelSize) != null) {
      metadata.sizeStatus = "MODEL_INSIDE_DIAMETER";
      metadata.metadataSource = "NEQSIM_PIPE_MODEL";
    } else {
      metadata.sizeStatus = "MISSING_SOURCE_DATA";
      metadata.metadataSource = "MISSING_SOURCE_DATA";
    }
    metadata.sizeChange = differentKnown(metadata.sourceSize, metadata.targetSize);

    metadata.sourcePipingClass = firstNonBlank(dexpiStream == null ? null : dexpiStream.getFlowInPipingClassCode(),
        endpointPipingClass(connection.sourceEquipment), metadata.pipingClassCode);
    metadata.targetPipingClass = firstNonBlank(dexpiStream == null ? null : dexpiStream.getFlowOutPipingClassCode(),
        endpointPipingClass(connection.targetEquipment), metadata.pipingClassCode);
    metadata.pipingClassCode = firstNonBlank(metadata.pipingClassCode, metadata.sourcePipingClass,
        metadata.targetPipingClass);
    metadata.pipingClassChange = differentKnown(metadata.sourcePipingClass, metadata.targetPipingClass);

    metadata.sourceInsulation = firstNonBlank(dexpiStream == null ? null : dexpiStream.getFlowInInsulationType(),
        endpointInsulation(connection.sourceEquipment), metadata.insulationType);
    metadata.targetInsulation = firstNonBlank(dexpiStream == null ? null : dexpiStream.getFlowOutInsulationType(),
        endpointInsulation(connection.targetEquipment), metadata.insulationType);
    metadata.insulationType = firstNonBlank(metadata.insulationType, metadata.sourceInsulation,
        metadata.targetInsulation);
    metadata.insulationChange = differentKnown(metadata.sourceInsulation, metadata.targetInsulation);
    return metadata;
  }

  /**
   * Gets the name of a connected unit.
   *
   * @param unit unit, may be null
   * @return the name, or null
   */
  private static String unitName(ProcessEquipmentInterface unit) {
    return unit == null ? null : unit.getName();
  }

  private static String endpointNominalDiameter(ProcessEquipmentInterface equipment) {
    if (!(equipment instanceof DexpiProcessUnit)) {
      return null;
    }
    DexpiProcessUnit unit = (DexpiProcessUnit) equipment;
    return firstNonBlank(unit.getSizingAttribute(DexpiMetadata.NOMINAL_DIAMETER_REPRESENTATION),
        unit.getSizingAttribute(DexpiMetadata.LINE_SIZE), unit.getSizingAttribute(DexpiMetadata.NOMINAL_DIAMETER));
  }

  private static String endpointModelInsideDiameter(ProcessEquipmentInterface equipment) {
    if (!(equipment instanceof PipeLineInterface)) {
      return null;
    }
    double diameter = ((PipeLineInterface) equipment).getDiameter();
    if (!(diameter > 0.0) || Double.isNaN(diameter) || Double.isInfinite(diameter)) {
      return null;
    }
    return "ID " + formatMechValue(diameter * 1000.0) + " mm";
  }

  private static String endpointPipingClass(ProcessEquipmentInterface equipment) {
    if (!(equipment instanceof DexpiProcessUnit)) {
      return null;
    }
    DexpiProcessUnit unit = (DexpiProcessUnit) equipment;
    return firstNonBlank(unit.getSizingAttribute(DexpiMetadata.PIPING_CLASS_CODE_ASSIGNMENT),
        unit.getSizingAttribute(DexpiMetadata.PIPING_CLASS_CODE));
  }

  private static String endpointInsulation(ProcessEquipmentInterface equipment) {
    if (!(equipment instanceof DexpiProcessUnit)) {
      return null;
    }
    DexpiProcessUnit unit = (DexpiProcessUnit) equipment;
    return firstNonBlank(unit.getSizingAttribute(DexpiMetadata.INSULATION_TYPE_ASSIGNMENT),
        unit.getSizingAttribute(DexpiMetadata.INSULATION_CODE));
  }

  private static boolean differentKnown(String first, String second) {
    return !isBlank(first) && !isBlank(second)
        && !first.trim().replaceAll("\\s+", " ").equalsIgnoreCase(second.trim().replaceAll("\\s+", " "));
  }

  private static String trimToNull(String value) {
    return isBlank(value) ? null : value.trim();
  }

  private static void appendLinePropertyChangeArtifacts(Document document, Element segmentElement,
      LineMetadata metadata, Set<String> usedIds, double[] fromPosition, double[] toPosition) {
    if (metadata.sizeChange) {
      Element reducer = document.createElement("PipingComponent");
      reducer.setAttribute("ID", uniqueIdentifier("PipeReducer", metadata.lineNumber, usedIds));
      reducer.setAttribute("ComponentClass", "PipeReducer");
      reducer.setAttribute("ComponentClassURI", "http://data.posccaesar.org/rdl/RDS416294");
      Element attributes = document.createElement("GenericAttributes");
      attributes.setAttribute("Set", "DexpiAttributes");
      appendGenericAttribute(document, attributes, "FlowInNominalDiameterRepresentationAssignmentClass",
          metadata.sourceSize);
      appendGenericAttribute(document, attributes, "FlowOutNominalDiameterRepresentationAssignmentClass",
          metadata.targetSize);
      appendGenericAttribute(document, attributes, "NominalDiameterBreakSpecialization", "NominalDiameterBreak");
      appendGenericAttribute(document, attributes, "EngineeringStatus", "MODELLED_SIZE_CHANGE");
      reducer.appendChild(attributes);
      Element flowInNozzle = document.createElement("Nozzle");
      flowInNozzle.setAttribute("ID", uniqueIdentifier("Nozzle", metadata.lineNumber + "-Reducer-FlowIn", usedIds));
      flowInNozzle.setAttribute("ComponentClass", "Nozzle");
      flowInNozzle.setAttribute("FlowDirection", "In");
      reducer.appendChild(flowInNozzle);
      Element flowOutNozzle = document.createElement("Nozzle");
      flowOutNozzle.setAttribute("ID", uniqueIdentifier("Nozzle", metadata.lineNumber + "-Reducer-FlowOut", usedIds));
      flowOutNozzle.setAttribute("ComponentClass", "Nozzle");
      flowOutNozzle.setAttribute("FlowDirection", "Out");
      reducer.appendChild(flowOutNozzle);
      DexpiLayoutEngine.appendPipeReducerSymbol(document, reducer, fromPosition[0], fromPosition[1], toPosition[0],
          toPosition[1], metadata.sourceSize, metadata.targetSize);
      segmentElement.appendChild(reducer);
    }

    if (metadata.pipingClassChange || metadata.insulationChange) {
      Element propertyBreak = document.createElement("PropertyBreak");
      propertyBreak.setAttribute("ID", uniqueIdentifier("PropertyBreak", metadata.lineNumber, usedIds));
      propertyBreak.setAttribute("ComponentClass", "PropertyBreak");
      Element attributes = document.createElement("GenericAttributes");
      attributes.setAttribute("Set", "DexpiAttributes");
      StringBuilder label = new StringBuilder();
      if (metadata.pipingClassChange) {
        appendGenericAttribute(document, attributes, "PipingClassBreakSpecialization", "PipingClassBreak");
        label.append("CLASS ").append(metadata.sourcePipingClass).append(" → ").append(metadata.targetPipingClass);
      }
      if (metadata.insulationChange) {
        appendGenericAttribute(document, attributes, "InsulationBreakSpecialization", "InsulationBreak");
        if (label.length() > 0) {
          label.append("; ");
        }
        label.append("INS ").append(metadata.sourceInsulation).append(" → ").append(metadata.targetInsulation);
      }
      propertyBreak.appendChild(attributes);
      double[] end = toPosition;
      if (metadata.sizeChange) {
        end = routeMidpoint(fromPosition[0], fromPosition[1], toPosition[0], toPosition[1]);
      }
      DexpiLayoutEngine.appendPropertyBreakSymbol(document, propertyBreak, fromPosition[0], fromPosition[1], end[0],
          end[1], label.toString());
      segmentElement.appendChild(propertyBreak);
    }
  }

  /**
   * Appends the operating line data (service category, fluid code, pressure, temperature and flow) for a connection as
   * DEXPI {@code GenericAttribute} elements so the pipe carries real process data rather than only geometry.
   *
   * @param document the XML document
   * @param segmentElement the PipingNetworkSegment element to attach attributes to
   * @param stream the process stream carried by the connection (may be null)
   * @param service the classified service category (may be null)
   */
  private static void appendConnectionLineAttributes(Document document, Element segmentElement, StreamInterface stream,
      DexpiServiceClassifier.ServiceType service, LineMetadata lineMetadata) {
    Element genericAttributes = document.createElement("GenericAttributes");
    genericAttributes.setAttribute("Set", "DexpiAttributes");
    if (service != null) {
      appendGenericAttribute(document, genericAttributes, DexpiMetadata.FLUID_CODE, service.getFluidCode());
      appendGenericAttribute(document, genericAttributes, "ServiceCategory", service.name());
    }
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.LINE_NUMBER, lineMetadata.lineNumber);
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.SEGMENT_NUMBER, lineMetadata.lineNumber);
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.NOMINAL_DIAMETER_REPRESENTATION,
        lineMetadata.nominalDiameter);
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.LINE_SIZE, lineMetadata.sizeDisplay);
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.PIPING_CLASS_CODE_ASSIGNMENT,
        lineMetadata.pipingClassCode);
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.INSULATION_TYPE_ASSIGNMENT,
        lineMetadata.insulationType);
    appendGenericAttribute(document, genericAttributes, "LineSizeStatus", lineMetadata.sizeStatus);
    appendGenericAttribute(document, genericAttributes, "LineMetadataSource", lineMetadata.metadataSource);
    appendGenericAttribute(document, genericAttributes, "SizeChangeDetected",
        lineMetadata.sizeChange ? "TRUE" : "FALSE");
    appendGenericAttribute(document, genericAttributes, "PipingPropertyChangeDetected",
        lineMetadata.pipingClassChange || lineMetadata.insulationChange ? "TRUE" : "FALSE");
    if (stream != null) {
      try {
        appendNumericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_PRESSURE_VALUE,
            stream.getPressure(DexpiMetadata.DEFAULT_PRESSURE_UNIT), DexpiMetadata.DEFAULT_PRESSURE_UNIT);
        appendGenericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_PRESSURE_UNIT,
            DexpiMetadata.DEFAULT_PRESSURE_UNIT);
      } catch (RuntimeException ignored) {
        // pressure not available on this stream — skip
      }
      try {
        appendNumericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_TEMPERATURE_VALUE,
            stream.getTemperature(DexpiMetadata.DEFAULT_TEMPERATURE_UNIT), DexpiMetadata.DEFAULT_TEMPERATURE_UNIT);
        appendGenericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_TEMPERATURE_UNIT,
            DexpiMetadata.DEFAULT_TEMPERATURE_UNIT);
      } catch (RuntimeException ignored) {
        // temperature not available on this stream — skip
      }
      try {
        appendNumericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_FLOW_VALUE,
            stream.getFlowRate(DexpiMetadata.DEFAULT_FLOW_UNIT), DexpiMetadata.DEFAULT_FLOW_UNIT);
        appendGenericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_FLOW_UNIT,
            DexpiMetadata.DEFAULT_FLOW_UNIT);
      } catch (RuntimeException ignored) {
        // flow not available on this stream — skip
      }
    }
    if (genericAttributes.hasChildNodes()) {
      segmentElement.appendChild(genericAttributes);
    }
  }

  private static void appendPipingNetworkSystem(Document document, Element parent, String key,
      List<DexpiStream> streams, Set<String> usedIds) {
    Element systemElement = document.createElement("PipingNetworkSystem");
    systemElement.setAttribute("ComponentClass", "PipingNetworkSystem");
    systemElement.setAttribute("ID", uniqueIdentifier("Line", key, usedIds));

    Element systemAttributes = document.createElement("GenericAttributes");
    systemAttributes.setAttribute("Set", "DexpiAttributes");
    String lineNumber = streams.stream().map(DexpiStream::getLineNumber).filter(value -> !isBlank(value)).findFirst()
        .orElse(null);
    appendGenericAttribute(document, systemAttributes, DexpiMetadata.LINE_NUMBER, lineNumber);
    String fluidCode = streams.stream().map(DexpiStream::getFluidCode).filter(value -> !isBlank(value)).findFirst()
        .orElse(null);
    appendGenericAttribute(document, systemAttributes, DexpiMetadata.FLUID_CODE, fluidCode);
    String nominalDiameter = streams.stream().map(DexpiStream::getNominalDiameterRepresentation)
        .filter(value -> !isBlank(value)).findFirst().orElse(null);
    appendGenericAttribute(document, systemAttributes, DexpiMetadata.NOMINAL_DIAMETER_REPRESENTATION, nominalDiameter);
    String pipingClass = streams.stream().map(DexpiStream::getPipingClassCode).filter(value -> !isBlank(value))
        .findFirst().orElse(null);
    appendGenericAttribute(document, systemAttributes, DexpiMetadata.PIPING_CLASS_CODE_ASSIGNMENT, pipingClass);
    String insulation = streams.stream().map(DexpiStream::getInsulationType).filter(value -> !isBlank(value))
        .findFirst().orElse(null);
    appendGenericAttribute(document, systemAttributes, DexpiMetadata.INSULATION_TYPE_ASSIGNMENT, insulation);
    appendGenericAttribute(document, systemAttributes, "NeqSimGroupingKey", key);
    if (systemAttributes.hasChildNodes()) {
      systemElement.appendChild(systemAttributes);
    }

    for (DexpiStream stream : streams) {
      appendPipingNetworkSegment(document, systemElement, stream, usedIds);
    }

    parent.appendChild(systemElement);
  }

  private static void appendPipingNetworkSegment(Document document, Element parent, DexpiStream stream,
      Set<String> usedIds) {
    Element segmentElement = document.createElement("PipingNetworkSegment");
    String componentClass = firstNonBlank(stream.getDexpiClass(), "PipingNetworkSegment");
    segmentElement.setAttribute("ComponentClass", componentClass);
    segmentElement.setAttribute("ID", uniqueIdentifier("Segment", stream.getName(), usedIds));

    Element genericAttributes = document.createElement("GenericAttributes");
    genericAttributes.setAttribute("Set", "DexpiAttributes");
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.SEGMENT_NUMBER, stream.getName());
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.LINE_NUMBER, stream.getLineNumber());
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.FLUID_CODE, stream.getFluidCode());
    appendNumericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_PRESSURE_VALUE,
        stream.getPressure(DexpiMetadata.DEFAULT_PRESSURE_UNIT), DexpiMetadata.DEFAULT_PRESSURE_UNIT);
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_PRESSURE_UNIT,
        DexpiMetadata.DEFAULT_PRESSURE_UNIT);
    appendNumericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_TEMPERATURE_VALUE,
        stream.getTemperature(DexpiMetadata.DEFAULT_TEMPERATURE_UNIT), DexpiMetadata.DEFAULT_TEMPERATURE_UNIT);
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_TEMPERATURE_UNIT,
        DexpiMetadata.DEFAULT_TEMPERATURE_UNIT);
    appendNumericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_FLOW_VALUE,
        stream.getFlowRate(DexpiMetadata.DEFAULT_FLOW_UNIT), DexpiMetadata.DEFAULT_FLOW_UNIT);
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.OPERATING_FLOW_UNIT,
        DexpiMetadata.DEFAULT_FLOW_UNIT);

    appendGenericAttribute(document, genericAttributes, DexpiMetadata.NOMINAL_DIAMETER_REPRESENTATION,
        stream.getNominalDiameterRepresentation());
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.LINE_SIZE,
        stream.getNominalDiameterRepresentation());
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.PIPING_CLASS_CODE_ASSIGNMENT,
        stream.getPipingClassCode());
    appendGenericAttribute(document, genericAttributes, DexpiMetadata.INSULATION_TYPE_ASSIGNMENT,
        stream.getInsulationType());

    if (genericAttributes.hasChildNodes()) {
      segmentElement.appendChild(genericAttributes);
    }

    parent.appendChild(segmentElement);
  }

  private static void appendGenericAttribute(Document document, Element parent, String name, String value) {
    appendGenericAttribute(document, parent, name, value, null);
  }

  private static void appendGenericAttribute(Document document, Element parent, String name, String value,
      String unit) {
    if (isBlank(value)) {
      return;
    }
    Element attribute = document.createElement("GenericAttribute");
    attribute.setAttribute("Name", name);
    attribute.setAttribute("Value", value.trim());
    if (!isBlank(unit)) {
      attribute.setAttribute("Unit", unit.trim());
    }
    parent.appendChild(attribute);
  }

  private static void appendNumericAttribute(Document document, Element parent, String name, double value,
      String unit) {
    if (Double.isNaN(value) || Double.isInfinite(value)) {
      return;
    }
    appendGenericAttribute(document, parent, name, formatNumericAttribute(value), unit);
  }

  /**
   * Formats a finite engineering value as a deterministic, scale-aware decimal attribute.
   *
   * @param value finite numeric value to format
   * @return canonical decimal representation using the writer's significant-digit precision
   */
  static String formatNumericAttribute(double value) {
    return BigDecimal.valueOf(value).round(NUMERIC_ATTRIBUTE_PRECISION).stripTrailingZeros().toPlainString();
  }

  /**
   * Appends DEXPI instrumentation elements for transmitters and controllers.
   *
   * <p>
   * Each transmitter becomes a {@code ProcessInstrumentationFunction} with a {@code ProcessSignalGeneratingFunction}
   * child. Controllers that share a loop tag with a transmitter are linked through {@code InformationFlow} elements
   * classified as {@code SignalLineFunction}, together with an {@code ActuatingFunction}. Finally, an
   * {@code InstrumentationLoopFunction} groups each loop's elements.
   * </p>
   *
   * @param document the XML document
   * @param parent the root element to append to
   * @param transmitters map of tag to transmitter
   * @param controllers map of tag to controller (may be null)
   * @param usedIds set of already used XML IDs
   * @param layoutPositions equipment layout positions keyed by equipment name
   * @param nozzlePositions nozzle positions keyed by nozzle ID
   * @param equipmentInletNozzle inlet nozzle ID keyed by equipment name
   * @param outletStreamToNozzle outlet nozzle ID keyed by stream identity hash
   * @param connections routed process connections with their generated segment identities
   * @param synthesizedInstrumentTags tags generated as unreviewed measurement proposals
   * @param instrumentPositions collector for rendered transmitter and controller bubble centres
   * @param processSystem the process system for stream-to-equipment matching
   */
  private static void appendInstruments(Document document, Element parent,
      Map<String, MeasurementDeviceInterface> transmitters, Map<String, ControllerDeviceInterface> controllers,
      Set<String> usedIds, Map<String, DexpiLayoutEngine.EquipmentPosition> layoutPositions,
      Map<String, double[]> nozzlePositions, Map<String, String> equipmentInletNozzle,
      Map<Integer, String> outletStreamToNozzle, List<NozzleConnection> connections,
      Set<String> synthesizedInstrumentTags, Map<String, String> levelSensingLocations,
      List<double[]> instrumentPositions, ProcessSystem processSystem) {

    // Resolve semantic sensing locations first, then group instruments that share a physical tap so
    // their bubbles fan out around that process location instead of an equipment data table.
    Map<String, String> tagToEquipment = new HashMap<>();
    Map<String, InstrumentAttachment> tagToAttachment = new HashMap<>();
    Map<String, List<String>> attachmentTransmitters = new LinkedHashMap<>();
    for (Map.Entry<String, MeasurementDeviceInterface> entry : transmitters.entrySet()) {
      String parentName = findParentEquipment(entry.getValue(), processSystem);
      if (parentName != null) {
        tagToEquipment.put(entry.getKey(), parentName);
      }
      InstrumentAttachment attachment = resolveInstrumentAttachment(entry.getKey(), entry.getValue(), parentName,
          processSystem, equipmentInletNozzle, outletStreamToNozzle, connections, nozzlePositions, layoutPositions,
          levelSensingLocations);
      if (attachment != null) {
        tagToAttachment.put(entry.getKey(), attachment);
        String attachmentKey = attachment.attachmentType.startsWith("VESSEL_LEVEL_TAP") ? "level:" + parentName
            : attachment.locationId == null ? "unlocated:" + entry.getKey() : attachment.locationId;
        List<String> list = attachmentTransmitters.get(attachmentKey);
        if (list == null) {
          list = new ArrayList<>();
          attachmentTransmitters.put(attachmentKey, list);
        }
        list.add(entry.getKey());
      }
    }

    int loopIndex = 1;
    int nodeCounter = 1;
    for (Map.Entry<String, MeasurementDeviceInterface> entry : transmitters.entrySet()) {
      String tag = entry.getKey();
      MeasurementDeviceInterface device = entry.getValue();
      boolean synthesizedProposal = synthesizedInstrumentTags.contains(tag);
      HIPPSValve hippsFunction = findHippsForTransmitter(device, processSystem);

      String[] parsed = parseIsaTag(tag);
      String category = parsed[0];
      String functions = parsed[1];
      String loopNumber = parsed[2];

      // Compute instrument position above parent equipment
      String parentName = tagToEquipment.get(tag);
      InstrumentAttachment attachment = tagToAttachment.get(tag);
      DexpiLayoutEngine.EquipmentPosition eqPos = parentName != null ? layoutPositions.get(parentName) : null;
      double cx = 0;
      double cy = 0;
      boolean hasPosition = false;
      if (attachment != null) {
        String attachmentKey = attachment.attachmentType.startsWith("VESSEL_LEVEL_TAP") ? "level:" + parentName
            : attachment.locationId == null ? "unlocated:" + tag : attachment.locationId;
        List<String> siblings = attachmentTransmitters.get(attachmentKey);
        int idx = siblings.indexOf(tag);
        double[] pos = DexpiLayoutEngine.computeInstrumentPositionAtSensingPoint(eqPos, attachment.x, attachment.y, idx,
            siblings.size());
        cx = pos[0];
        cy = pos[1];
        hasPosition = true;
        instrumentPositions.add(new double[] {cx, cy});
      }

      // ProcessInstrumentationFunction (the instrument bubble)
      String pifId = uniqueIdentifier("ProcessInstrumentationFunction", tag, usedIds);
      Element pif = document.createElement("ProcessInstrumentationFunction");
      pif.setAttribute("ID", pifId);
      pif.setAttribute("ComponentClass", "ProcessInstrumentationFunction");
      pif.setAttribute("ComponentClassURI", "http://sandbox.dexpi.org/rdl/ProcessInstrumentationFunction");
      pif.setAttribute("ComponentName", DexpiShapeCatalog.INSTRUMENT_BUBBLE_FIELD_SHAPE);

      // Position element
      if (hasPosition) {
        appendInstrumentPosition(document, pif, cx, cy);
      }

      // Label with function letters and loop number
      if (hasPosition) {
        String labelId = uniqueIdentifier("ProcessInstrumentationFunctionLabel", tag, usedIds);
        Element label = document.createElement("Label");
        label.setAttribute("ID", labelId);
        label.setAttribute("ComponentClass", "ProcessInstrumentationFunctionLabel");
        label.setAttribute("ComponentClassURI", "http://sandbox.dexpi.org/rdl/ProcessInstrumentationFunctionLabel");

        String topText = category + functions;
        appendInstrumentLabelText(document, label, topText, cx, cy + 2.25, pifId,
            new String[] {"ProcessInstrumentationFunctionCategory", "ProcessInstrumentationFunctions"});
        appendInstrumentLabelText(document, label, loopNumber, cx, cy - 1.2, pifId,
            new String[] {"ProcessInstrumentationFunctionNumber"});

        pif.appendChild(label);
      }

      // GenericAttributes
      Element pifAttrs = document.createElement("GenericAttributes");
      pifAttrs.setAttribute("Set", "DexpiAttributes");
      appendGenericAttribute(document, pifAttrs, "ProcessInstrumentationFunctionCategoryAssignmentClass", category);
      appendGenericAttribute(document, pifAttrs, "ProcessInstrumentationFunctionNumberAssignmentClass", loopNumber);
      appendGenericAttribute(document, pifAttrs, "ProcessInstrumentationFunctionsAssignmentClass", functions);
      appendGenericAttribute(document, pifAttrs, "LocationSpecialization", "Field");
      appendGenericAttribute(document, pifAttrs, DexpiMetadata.TAG_NAME, tag);
      appendGenericAttribute(document, pifAttrs, "MeasurementUnit", device.getUnit());
      appendGenericAttribute(document, pifAttrs, "InstrumentationRole", "TRANSMITTER");
      appendGenericAttribute(document, pifAttrs, "InstrumentationSource",
          synthesizedProposal ? "SYNTHESIZED_PROPOSAL" : "EXPLICIT_MODEL");
      appendGenericAttribute(document, pifAttrs, "EngineeringStatus", synthesizedProposal ? "PROPOSED" : "MODELLED");
      appendGenericAttribute(document, pifAttrs, "MeasurementAttachmentStatus",
          attachment == null ? "MISSING_SOURCE_DATA" : "ATTACHED_TO_" + attachment.attachmentType);
      if (attachment != null && attachment.locationId != null) {
        appendGenericAttribute(document, pifAttrs, "MeasurementAttachmentTargetID", attachment.locationId);
      }
      // ISA-5.1 tag conformance check: flag non-conforming instrument tags so the diagram and the
      // exported data record the deviation rather than silently emitting an invalid tag.
      IsaTagValidator.ValidationResult tagCheck = IsaTagValidator.validate(tag);
      if (!tagCheck.isValid()) {
        logger.warn("Instrument tag '{}' is not ISA-5.1 conformant: {}", tag, tagCheck.getMessage());
        appendGenericAttribute(document, pifAttrs, "TagConformanceWarning", tagCheck.getMessage());
      }
      pif.appendChild(pifAttrs);
      if (synthesizedProposal) {
        Element proposalAttrs = document.createElement("GenericAttributes");
        proposalAttrs.setAttribute("Set", "NeqSimEngineeringStatus");
        appendGenericAttribute(document, proposalAttrs, "Origin", "SYNTHESIZED_PROPOSAL");
        appendGenericAttribute(document, proposalAttrs, "ApprovalStatus", "UNREVIEWED");
        appendGenericAttribute(document, proposalAttrs, "Scope", "MEASUREMENT_ONLY");
        pif.appendChild(proposalAttrs);
        if (hasPosition) {
          appendProposalMarker(document, pif, cx, cy);
        }
      }
      if (hippsFunction != null) {
        appendHippsSafetyMetadata(document, pif, hippsFunction, tag);
      }

      // ConnectionPoints (5 signal nodes)
      if (hasPosition) {
        double r = DexpiLayoutEngine.INSTRUMENT_BUBBLE_RADIUS;
        double halfW = 6.75;
        Element connPoints = document.createElement("ConnectionPoints");
        connPoints.setAttribute("NumPoints", "5");

        Element defaultNode = document.createElement("Node");
        defaultNode.setAttribute("ID", pifId + "-DefaultNode");
        connPoints.appendChild(defaultNode);

        appendSignalNode(document, connPoints,
            uniqueIdentifier("InstrumentationNodePosition", String.valueOf(nodeCounter++), usedIds), cx, cy - r);
        appendSignalNode(document, connPoints,
            uniqueIdentifier("InstrumentationNodePosition", String.valueOf(nodeCounter++), usedIds), cx, cy + r);
        appendSignalNode(document, connPoints,
            uniqueIdentifier("InstrumentationNodePosition", String.valueOf(nodeCounter++), usedIds), cx - halfW, cy);
        appendSignalNode(document, connPoints,
            uniqueIdentifier("InstrumentationNodePosition", String.valueOf(nodeCounter++), usedIds), cx + halfW, cy);

        pif.appendChild(connPoints);
      }

      // MeasuringLineFunction as InformationFlow child
      String mlfId = uniqueIdentifier("MeasuringLineFunction", tag, usedIds);
      String psgfId = uniqueIdentifier("ProcessSignalGeneratingFunction", tag, usedIds);

      if (hasPosition) {
        Element assocEnd = document.createElement("Association");
        assocEnd.setAttribute("Type", "is logical end of");
        assocEnd.setAttribute("ItemID", mlfId);
        pif.appendChild(assocEnd);
      }

      // InformationFlow with CenterLine from process line to instrument bubble
      if (hasPosition) {
        Element infoFlow = document.createElement("InformationFlow");
        infoFlow.setAttribute("ID", mlfId);
        infoFlow.setAttribute("ComponentClass", "MeasuringLineFunction");
        infoFlow.setAttribute("ComponentClassURI", "http://sandbox.dexpi.org/rdl/MeasuringLineFunction");

        Element assocStart = document.createElement("Association");
        assocStart.setAttribute("Type", "has logical start");
        assocStart.setAttribute("ItemID", psgfId);
        infoFlow.appendChild(assocStart);

        Element assocEndInner = document.createElement("Association");
        assocEndInner.setAttribute("Type", "has logical end");
        assocEndInner.setAttribute("ItemID", pifId);
        infoFlow.appendChild(assocEndInner);

        Element processAttachment = document.createElement("Association");
        processAttachment.setAttribute("Type", "is attached to");
        processAttachment.setAttribute("ItemID", attachment.locationId);
        infoFlow.appendChild(processAttachment);

        Element attachmentAttrs = document.createElement("GenericAttributes");
        attachmentAttrs.setAttribute("Set", "InstrumentAttachment");
        appendGenericAttribute(document, attachmentAttrs, "MeasurementAttachmentTargetID", attachment.locationId);
        infoFlow.appendChild(attachmentAttrs);

        DexpiLayoutEngine.appendMeasuringLine(document, infoFlow, attachment.x, attachment.y, cx, cy);

        pif.appendChild(infoFlow);
      }

      // ProcessSignalGeneratingFunction (the sensor)
      Element psgf = document.createElement("ProcessSignalGeneratingFunction");
      psgf.setAttribute("ID", psgfId);
      psgf.setAttribute("ComponentClass", "ProcessSignalGeneratingFunction");
      psgf.setAttribute("ComponentClassURI", "http://sandbox.dexpi.org/rdl/ProcessSignalGeneratingFunction");

      Element psgfAttrs = document.createElement("GenericAttributes");
      psgfAttrs.setAttribute("Set", "DexpiAttributes");
      appendGenericAttribute(document, psgfAttrs, "ProcessSignalGeneratingFunctionNumberAssignmentClass", tag);
      if (attachment != null) {
        appendGenericAttribute(document, psgfAttrs, "SensorTypeAssignmentClass", attachment.sensorType);
        appendGenericAttribute(document, psgfAttrs, "NeqSimAttachmentType", attachment.attachmentType);
      }
      psgf.appendChild(psgfAttrs);

      if (attachment != null && attachment.locationId != null) {
        Element sensingLocation = document.createElement("Association");
        sensingLocation.setAttribute("Type", "is located in");
        sensingLocation.setAttribute("ItemID", attachment.locationId);
        psgf.appendChild(sensingLocation);
        appendOppositeLocationAssociation(document, attachment.locationId, psgfId);
      }

      if (hasPosition) {
        Element startAssoc = document.createElement("Association");
        startAssoc.setAttribute("Type", "is logical start of");
        startAssoc.setAttribute("ItemID", mlfId);
        psgf.appendChild(startAssoc);
      }

      pif.appendChild(psgf);

      // System assignment (DCS by default; SIS for safety tags)
      String systemAssignment = hippsFunction != null || detectSafetySystem(tag) ? "SIS" : "DCS";
      Element sysAttrs = document.createElement("GenericAttributes");
      sysAttrs.setAttribute("Set", "SystemAssignment");
      appendGenericAttribute(document, sysAttrs, "ControlSystem", systemAssignment);
      pif.appendChild(sysAttrs);

      // SIL marking for safety-instrumented functions (NORSOK Z-003 / IEC 61511)
      if ("SIS".equals(systemAssignment) && hasPosition) {
        int silRating = hippsFunction == null ? 1 : hippsFunction.getSILRating();
        DexpiLayoutEngine.appendSilMarker(document, pif, silRating, cx, cy);
      }

      // Match a controller by measured category and loop number. This accepts both compact
      // controller tags (PC-100) and indicating-controller tags (PIC-100).
      Map.Entry<String, ControllerDeviceInterface> controllerMatch = findMatchingController(tag, controllers);
      String controllerTag = controllerMatch == null ? null : controllerMatch.getKey();
      ControllerDeviceInterface matchedController = controllerMatch == null ? null : controllerMatch.getValue();

      String controllerPifId = null;
      boolean completeControllerLoop = false;
      String finalControlElementId = null;
      if (matchedController != null) {
        ProcessEquipmentInterface finalControlElement = findFinalControlElement(matchedController, processSystem);
        DexpiLayoutEngine.EquipmentPosition finalPosition = finalControlElement == null ? null
            : layoutPositions.get(finalControlElement.getName());
        String finalControlLocation = findFinalControlLocation(finalControlElement, equipmentInletNozzle, connections);
        finalControlElementId = finalControlElement == null ? null
            : findComponentIdByTag(document, finalControlElement.getName());
        boolean completeLoop = finalControlElement != null && finalPosition != null && finalControlLocation != null
            && finalControlElementId != null;
        completeControllerLoop = completeLoop;
        boolean valveActuation = finalControlElement instanceof ThrottlingValve;

        // Controller bubble (separate central/control-room ProcessControlFunction)
        String[] ctrlParsed = parseIsaTag(controllerTag);
        String ctrlCategory = ctrlParsed[0];
        String ctrlFunctions = ctrlParsed[1];

        controllerPifId = uniqueIdentifier("ProcessInstrumentationFunction", controllerTag, usedIds);
        Element ctrlPif = document.createElement("ProcessInstrumentationFunction");
        ctrlPif.setAttribute("ID", controllerPifId);
        ctrlPif.setAttribute("ComponentClass", "ProcessControlFunction");
        ctrlPif.setAttribute("ComponentClassURI", "http://sandbox.dexpi.org/rdl/ProcessControlFunction");
        ctrlPif.setAttribute("ComponentName", DexpiShapeCatalog.INSTRUMENT_BUBBLE_CENTRAL_SHAPE);

        // Place a complete controller above its actual final element. An incomplete controller is
        // kept beside its transmitter and explicitly marked rather than connected to empty space.
        double ctrlCx = completeLoop ? finalPosition.x : cx + DexpiLayoutEngine.INSTRUMENT_X_SPACING;
        double ctrlCy = completeLoop ? Math.max(cy, finalPosition.y + DexpiLayoutEngine.INSTRUMENT_OFFSET_Y) : cy;
        if (Math.abs(ctrlCx - cx) < 0.5) {
          ctrlCx += DexpiLayoutEngine.INSTRUMENT_X_SPACING;
        }
        if (hasPosition) {
          appendInstrumentPosition(document, ctrlPif, ctrlCx, ctrlCy);
          instrumentPositions.add(new double[] {ctrlCx, ctrlCy});

          // Controller label
          String ctrlLabelId = uniqueIdentifier("ProcessInstrumentationFunctionLabel", controllerTag, usedIds);
          Element ctrlLabel = document.createElement("Label");
          ctrlLabel.setAttribute("ID", ctrlLabelId);
          ctrlLabel.setAttribute("ComponentClass", "ProcessInstrumentationFunctionLabel");
          ctrlLabel.setAttribute("ComponentClassURI",
              "http://sandbox.dexpi.org/rdl/ProcessInstrumentationFunctionLabel");

          String ctrlTopText = ctrlCategory + ctrlFunctions;
          appendInstrumentLabelText(document, ctrlLabel, ctrlTopText, ctrlCx, ctrlCy + 2.25, controllerPifId,
              new String[] {"ProcessInstrumentationFunctionCategory", "ProcessInstrumentationFunctions"});
          appendInstrumentLabelText(document, ctrlLabel, loopNumber, ctrlCx, ctrlCy - 1.2, controllerPifId,
              new String[] {"ProcessInstrumentationFunctionNumber"});
          ctrlPif.appendChild(ctrlLabel);
        }

        // Controller GenericAttributes with PID parameters
        Element ctrlAttrSet = document.createElement("GenericAttributes");
        ctrlAttrSet.setAttribute("Set", "DexpiAttributes");
        appendGenericAttribute(document, ctrlAttrSet, "ProcessInstrumentationFunctionCategoryAssignmentClass",
            ctrlCategory);
        appendGenericAttribute(document, ctrlAttrSet, "ProcessInstrumentationFunctionNumberAssignmentClass",
            loopNumber);
        appendGenericAttribute(document, ctrlAttrSet, "ProcessInstrumentationFunctionsAssignmentClass", ctrlFunctions);
        appendGenericAttribute(document, ctrlAttrSet, "LocationSpecialization", "CentralLocation");
        appendGenericAttribute(document, ctrlAttrSet, DexpiMetadata.TAG_NAME, controllerTag);
        appendGenericAttribute(document, ctrlAttrSet, "InstrumentationRole", "CONTROLLER");
        appendGenericAttribute(document, ctrlAttrSet, "ControllerLocation", "SHARED_CONTROL_SYSTEM");
        appendGenericAttribute(document, ctrlAttrSet, "InstrumentationSource", "EXPLICIT_MODEL");
        appendGenericAttribute(document, ctrlAttrSet, "EngineeringStatus", "MODELLED");
        appendGenericAttribute(document, ctrlAttrSet, "ControlLoopCompleteness",
            completeLoop ? "COMPLETE" : "NO_FINAL_CONTROL_ELEMENT");
        appendGenericAttribute(document, ctrlAttrSet, "ControlLoopStatus",
            completeLoop ? "CLOSED_MODELLED" : "MEASUREMENT_ONLY_MISSING_FINAL_ELEMENT");
        if (finalControlElement != null) {
          appendGenericAttribute(document, ctrlAttrSet, "FinalControlElementTag", finalControlElement.getName());
        }
        if (finalControlElementId != null) {
          appendGenericAttribute(document, ctrlAttrSet, "FinalControlElementID", finalControlElementId);
        }
        ctrlPif.appendChild(ctrlAttrSet);

        // PID tuning parameters
        Element pidAttrs = document.createElement("GenericAttributes");
        pidAttrs.setAttribute("Set", "PIDParameters");
        appendGenericAttribute(document, pidAttrs, "ControllerSetPoint",
            String.valueOf(matchedController.getControllerSetPoint()));
        if (matchedController instanceof ControllerDeviceBaseClass) {
          ControllerDeviceBaseClass pidCtrl = (ControllerDeviceBaseClass) matchedController;
          appendGenericAttribute(document, pidAttrs, "ProportionalGain", String.valueOf(pidCtrl.getKp()));
          appendGenericAttribute(document, pidAttrs, "IntegralTime", String.valueOf(pidCtrl.getTi()), "s");
          appendGenericAttribute(document, pidAttrs, "DerivativeTime", String.valueOf(pidCtrl.getTd()), "s");
        }
        if (matchedController.isReverseActing()) {
          appendGenericAttribute(document, pidAttrs, "ControlAction", "Reverse");
        } else {
          appendGenericAttribute(document, pidAttrs, "ControlAction", "Direct");
        }
        ctrlPif.appendChild(pidAttrs);

        // System assignment on controller
        Element ctrlSysAttrs = document.createElement("GenericAttributes");
        ctrlSysAttrs.setAttribute("Set", "SystemAssignment");
        appendGenericAttribute(document, ctrlSysAttrs, "ControlSystem", systemAssignment);
        ctrlPif.appendChild(ctrlSysAttrs);

        // Signal line between transmitter and controller. Logical source/target associations and
        // conveying type make the topology independent of the rendered line geometry.
        if (hasPosition) {
          String sigFlowId = uniqueIdentifier("SignalInformationFlow", controllerTag, usedIds);
          Element sigFlow = document.createElement("InformationFlow");
          sigFlow.setAttribute("ID", sigFlowId);
          sigFlow.setAttribute("ComponentClass", "SignalLineFunction");
          sigFlow.setAttribute("ComponentClassURI", "http://sandbox.dexpi.org/rdl/SignalLineFunction");
          appendSignalAssociations(document, sigFlow, pifId, controllerPifId);
          appendSignalType(document, sigFlow, "ElectricalSignalConveying");

          DexpiLayoutEngine.appendSignalLine(document, sigFlow, cx, cy, ctrlCx, ctrlCy,
              DexpiLayoutEngine.SignalLineKind.ELECTRIC);
          ctrlPif.appendChild(sigFlow);

          if (completeLoop) {
            String afId = uniqueIdentifier("ActuatingFunction", controllerTag, usedIds);
            Element af = document.createElement(valveActuation ? "ActuatingFunction" : "ActuatingElectricalFunction");
            af.setAttribute("ID", afId);
            af.setAttribute("ComponentClass", valveActuation ? "ActuatingFunction" : "ActuatingElectricalFunction");
            af.setAttribute("ComponentClassURI", valveActuation ? "http://sandbox.dexpi.org/rdl/ActuatingFunction"
                : "http://sandbox.dexpi.org/rdl/ActuatingElectricalFunction");
            Element afAttrs = document.createElement("GenericAttributes");
            afAttrs.setAttribute("Set", "DexpiAttributes");
            appendGenericAttribute(document, afAttrs, valveActuation ? "ActuatingFunctionNumberAssignmentClass"
                : "ActuatingElectricalFunctionNumberAssignmentClass", controllerTag);
            appendGenericAttribute(document, afAttrs, "FinalControlElementID", finalControlElementId);
            af.appendChild(afAttrs);
            Element locationAssociation = document.createElement("Association");
            locationAssociation.setAttribute("Type", "is located in");
            locationAssociation.setAttribute("ItemID", finalControlLocation);
            af.appendChild(locationAssociation);
            ctrlPif.appendChild(af);
            appendOppositeLocationAssociation(document, finalControlLocation, afId);

            String actuateFlowId = uniqueIdentifier("ActuatingInformationFlow", controllerTag, usedIds);
            Element actuateFlow = document.createElement("InformationFlow");
            actuateFlow.setAttribute("ID", actuateFlowId);
            actuateFlow.setAttribute("ComponentClass", "SignalLineFunction");
            actuateFlow.setAttribute("ComponentClassURI", "http://sandbox.dexpi.org/rdl/SignalLineFunction");
            appendSignalAssociations(document, actuateFlow, controllerPifId, afId);
            appendSignalType(document, actuateFlow,
                valveActuation ? "PneumaticSignalConveying" : "ElectricalSignalConveying");
            Element finalElementAttrs = document.createElement("GenericAttributes");
            finalElementAttrs.setAttribute("Set", "InstrumentAttachment");
            appendGenericAttribute(document, finalElementAttrs, "FinalControlElementID", finalControlElementId);
            actuateFlow.appendChild(finalElementAttrs);
            DexpiLayoutEngine.appendSignalLineToPoint(document, actuateFlow, ctrlCx, ctrlCy, finalPosition.x,
                finalPosition.y, valveActuation ? DexpiLayoutEngine.SignalLineKind.PNEUMATIC
                    : DexpiLayoutEngine.SignalLineKind.ELECTRIC);
            ctrlPif.appendChild(actuateFlow);
          }
        }

        parent.appendChild(ctrlPif);
      }

      parent.appendChild(pif);

      // InstrumentationLoopFunction (groups the loop)
      String loopId = uniqueIdentifier("InstrumentationLoopFunction", "Loop-" + loopIndex, usedIds);
      Element loop = document.createElement("InstrumentationLoopFunction");
      loop.setAttribute("ID", loopId);
      loop.setAttribute("ComponentClass", "InstrumentationLoopFunction");

      Element loopAttrs = document.createElement("GenericAttributes");
      loopAttrs.setAttribute("Set", "DexpiAttributes");
      appendGenericAttribute(document, loopAttrs, DexpiMetadata.LOOP_NUMBER, loopNumber);
      appendGenericAttribute(document, loopAttrs, "InstrumentationSource",
          synthesizedProposal ? "SYNTHESIZED_PROPOSAL" : "EXPLICIT_MODEL");
      appendGenericAttribute(document, loopAttrs, "ControlLoopStatus", matchedController == null ? "MEASUREMENT_ONLY"
          : completeControllerLoop ? "CLOSED_MODELLED" : "MEASUREMENT_ONLY_MISSING_FINAL_ELEMENT");
      if (finalControlElementId != null) {
        appendGenericAttribute(document, loopAttrs, "FinalControlElementID", finalControlElementId);
      }
      loop.appendChild(loopAttrs);

      Element loopAssoc = document.createElement("Association");
      loopAssoc.setAttribute("Type", "is a collection including");
      loopAssoc.setAttribute("ItemID", pifId);
      loop.appendChild(loopAssoc);

      // Include controller in the loop group
      if (controllerPifId != null) {
        Element ctrlLoopAssoc = document.createElement("Association");
        ctrlLoopAssoc.setAttribute("Type", "is a collection including");
        ctrlLoopAssoc.setAttribute("ItemID", controllerPifId);
        loop.appendChild(ctrlLoopAssoc);
      }

      parent.appendChild(loop);
      loopIndex++;
    }
  }

  /**
   * Synthesizes a standard set of ISA-5.1 measurement proposals for a process system that defines no measurement
   * devices of its own. The generated transmitters identify common sensing requirements without inventing closed-loop
   * control intent, manipulated variables, or final control elements:
   *
   * <table>
   * <caption>Synthesized measurement proposals by equipment type</caption>
   * <tr>
   * <th>Equipment</th>
   * <th>Loops</th>
   * </tr>
   * <tr>
   * <td>Separator</td>
   * <td>PT on gas outlet, LT on vessel/liquid outlet, TT on gas outlet</td>
   * </tr>
   * <tr>
   * <td>Compressor</td>
   * <td>PT and TT on discharge, FT on suction</td>
   * </tr>
   * <tr>
   * <td>Cooler / Heater / HeatExchanger</td>
   * <td>TT on the process outlet</td>
   * </tr>
   * <tr>
   * <td>Pump</td>
   * <td>PT on discharge</td>
   * </tr>
   * </table>
   *
   * <p>
   * The transmitters are bound to live process streams (or, for level, to the separator) so the downstream positioning
   * logic can place each bubble above its parent equipment and connect it to an explicit sensing location. Each tag is
   * marked as an unreviewed synthesized proposal in the exchange metadata.
   * </p>
   *
   * @param processSystem the process system to instrument
   * @param transmitters the (initially empty) transmitter map to populate, keyed by ISA tag
   * @param synthesizedInstrumentTags collector for tags that must be marked as synthesized proposals
   */
  private static void synthesizeStandardInstrumentation(ProcessSystem processSystem,
      Map<String, MeasurementDeviceInterface> transmitters, Set<String> synthesizedInstrumentTags) {
    int eqIndex = 0;
    for (ProcessEquipmentInterface unit : processSystem.getUnitOperations()) {
      if (unit instanceof Stream || unit instanceof Mixer || unit instanceof Splitter) {
        continue;
      }
      int base = 2000 + eqIndex * 10;
      eqIndex++;

      if (unit instanceof Separator) {
        Separator sep = (Separator) unit;
        StreamInterface gas = sep.getGasOutStream();
        if (gas != null) {
          String pt = "PT-" + (base + 1);
          transmitters.put(pt, new PressureTransmitter(pt, gas));
          String tt = "TT-" + (base + 3);
          transmitters.put(tt, new TemperatureTransmitter(tt, gas));
        }
        String lt = "LT-" + (base + 2);
        transmitters.put(lt, new LevelTransmitter(lt, sep));
      } else if (unit instanceof Tank) {
        String lt = "LT-" + (base + 2);
        transmitters.put(lt, new LevelTransmitter(lt, (Tank) unit));
      } else if (unit instanceof Compressor) {
        StreamInterface out = firstOutlet(unit);
        if (out != null) {
          String pt = "PT-" + (base + 1);
          transmitters.put(pt, new PressureTransmitter(pt, out));
          String tt = "TT-" + (base + 3);
          transmitters.put(tt, new TemperatureTransmitter(tt, out));
        }
        StreamInterface in = firstInlet(unit);
        if (in != null) {
          String ft = "FT-" + (base + 4);
          transmitters.put(ft, new VolumeFlowTransmitter(ft, in));
        }
      } else if (unit instanceof Heater || unit instanceof RefrigerationPlantProjection.Item
          && ((RefrigerationPlantProjection.Item) unit).getSource() instanceof Heater) {
        // Cooler and HeatExchanger both extend Heater, so a single instanceof Heater check
        // covers every cooling/heating service (a Cooler is not an instanceof HeatExchanger).
        StreamInterface out = firstOutlet(unit);
        if (out != null) {
          String tt = "TT-" + (base + 3);
          transmitters.put(tt, new TemperatureTransmitter(tt, out));
        }
      } else if (unit instanceof Pump) {
        StreamInterface out = firstOutlet(unit);
        if (out != null) {
          String pt = "PT-" + (base + 1);
          transmitters.put(pt, new PressureTransmitter(pt, out));
        }
      }
    }
    synthesizedInstrumentTags.addAll(transmitters.keySet());
  }

  /**
   * Returns the first outlet stream of an equipment unit, or {@code null} when it has none.
   *
   * @param unit the equipment unit
   * @return the first outlet stream, or {@code null}
   */
  private static StreamInterface firstOutlet(ProcessEquipmentInterface unit) {
    List<StreamInterface> outlets = unit.getOutletStreams();
    return outlets != null && !outlets.isEmpty() ? outlets.get(0) : null;
  }

  /**
   * Returns the first inlet stream of an equipment unit, or {@code null} when it has none.
   *
   * @param unit the equipment unit
   * @return the first inlet stream, or {@code null}
   */
  private static StreamInterface firstInlet(ProcessEquipmentInterface unit) {
    List<StreamInterface> inlets = unit.getInletStreams();
    return inlets != null && !inlets.isEmpty() ? inlets.get(0) : null;
  }

  /**
   * Finds the name of the equipment whose inlet or outlet stream matches the transmitter's stream.
   *
   * @param device the measurement device
   * @param processSystem the process system
   * @return the equipment name, or null if not found
   */
  private static String findParentEquipment(MeasurementDeviceInterface device, ProcessSystem processSystem) {
    if (processSystem == null) {
      return null;
    }
    if (device instanceof LevelTransmitter) {
      ProcessEquipmentInterface equipment = ((LevelTransmitter) device).getLevelEquipment();
      return equipment != null ? equipment.getName() : null;
    }
    if (device instanceof OilLevelTransmitter) {
      ThreePhaseSeparator separator = ((OilLevelTransmitter) device).getSeparator();
      return separator != null ? separator.getName() : null;
    }
    if (device instanceof WaterLevelTransmitter) {
      ThreePhaseSeparator separator = ((WaterLevelTransmitter) device).getSeparator();
      return separator != null ? separator.getName() : null;
    }
    if (!(device instanceof StreamMeasurementDeviceBaseClass)) {
      return null;
    }
    StreamInterface measuredStream = ((StreamMeasurementDeviceBaseClass) device).getStream();
    if (measuredStream == null) {
      return null;
    }
    int streamHash = System.identityHashCode(measuredStream);
    int fluidHash = measuredStream.getFluid() != null ? System.identityHashCode(measuredStream.getFluid()) : -1;

    for (ProcessEquipmentInterface eq : processSystem.getUnitOperations()) {
      if (eq instanceof Stream) {
        continue;
      }
      for (StreamInterface s : eq.getOutletStreams()) {
        if (System.identityHashCode(s) == streamHash) {
          return eq.getName();
        }
        if (fluidHash > 0 && s.getFluid() != null && System.identityHashCode(s.getFluid()) == fluidHash) {
          return eq.getName();
        }
      }
      for (StreamInterface s : eq.getInletStreams()) {
        if (System.identityHashCode(s) == streamHash) {
          return eq.getName();
        }
        if (fluidHash > 0 && s.getFluid() != null && System.identityHashCode(s.getFluid()) == fluidHash) {
          return eq.getName();
        }
      }
    }
    return null;
  }

  /** Resolved semantic and graphical sensing attachment for one measurement device. */
  private static final class InstrumentAttachment {
    private final double x;
    private final double y;
    private final String locationId;
    private final String sensorType;
    private final String attachmentType;

    InstrumentAttachment(double x, double y, String locationId, String sensorType, String attachmentType) {
      this.x = x;
      this.y = y;
      this.locationId = locationId;
      this.sensorType = sensorType;
      this.attachmentType = attachmentType;
    }
  }

  /**
   * Resolves a measurement to a DEXPI sensing location and to the corresponding rendered tap point.
   *
   * <p>
   * Stream instruments attach to the routed process segment when possible, then fall back to the stream nozzle. Level
   * instruments attach to the separator liquid nozzle and are drawn from the vessel boundary. This prevents generic
   * measuring lines from terminating at the equipment centre or crossing its data annotation bar.
   * </p>
   */
  private static InstrumentAttachment resolveInstrumentAttachment(String tag, MeasurementDeviceInterface device,
      String parentName, ProcessSystem processSystem, Map<String, String> equipmentInletNozzle,
      Map<Integer, String> outletStreamToNozzle, List<NozzleConnection> connections,
      Map<String, double[]> nozzlePositions, Map<String, DexpiLayoutEngine.EquipmentPosition> layoutPositions,
      Map<String, String> levelSensingLocations) {
    String sensorType = sensorType(device);
    if (levelEquipment(device) != null) {
      String locationId = levelSensingLocations.get(tag);
      double[] nozzle = nozzlePositions.get(locationId);
      if (nozzle != null) {
        return new InstrumentAttachment(nozzle[0], nozzle[1], locationId, sensorType, "VESSEL_LEVEL_TAP");
      }
      return null;
    }

    if (device instanceof StreamMeasurementDeviceBaseClass) {
      StreamInterface measuredStream = ((StreamMeasurementDeviceBaseClass) device).getStream();
      NozzleConnection connection = findConnectionForStream(measuredStream, connections);
      if (connection != null && connection.segmentId != null) {
        double[] from = nozzlePositions.get(connection.fromNozzle);
        double[] to = nozzlePositions.get(connection.toNozzle);
        if (from != null && to != null) {
          double[] midpoint = routeMidpoint(from[0], from[1], to[0], to[1]);
          return new InstrumentAttachment(midpoint[0], midpoint[1], connection.segmentId, sensorType, "PROCESS_LINE");
        }
      }
      String nozzleId = findNozzleForStream(measuredStream, outletStreamToNozzle, processSystem);
      if (nozzleId == null) {
        nozzleId = equipmentInletNozzle.get(parentName);
      }
      double[] nozzle = nozzlePositions.get(nozzleId);
      if (nozzle != null) {
        return new InstrumentAttachment(nozzle[0], nozzle[1], nozzleId, sensorType, "PROCESS_NOZZLE");
      }
    }

    DexpiLayoutEngine.EquipmentPosition equipment = layoutPositions.get(parentName);
    if (equipment == null) {
      return null;
    }
    String inletNozzle = equipmentInletNozzle.get(parentName);
    double[] nozzle = nozzlePositions.get(inletNozzle);
    return nozzle == null ? null
        : new InstrumentAttachment(nozzle[0], nozzle[1], inletNozzle, sensorType, "EQUIPMENT_NOZZLE");
  }

  private static String sensorType(MeasurementDeviceInterface device) {
    if (device instanceof PressureTransmitter) {
      return "PressureTap";
    }
    if (device instanceof TemperatureTransmitter) {
      return "Thermowell";
    }
    if (device instanceof VolumeFlowTransmitter) {
      return "InlineFlowMeasurement";
    }
    if (device instanceof LevelTransmitter) {
      return "VesselLevelTap";
    }
    if (device instanceof OilLevelTransmitter) {
      return "OilLevelTap";
    }
    if (device instanceof WaterLevelTransmitter) {
      return "WaterInterfaceLevelTap";
    }
    return device.getClass().getSimpleName();
  }

  private static NozzleConnection findConnectionForStream(StreamInterface stream, List<NozzleConnection> connections) {
    if (stream == null) {
      return null;
    }
    for (NozzleConnection connection : connections) {
      if (connection.stream == stream) {
        return connection;
      }
    }
    if (stream.getFluid() != null) {
      int fluidIdentity = System.identityHashCode(stream.getFluid());
      for (NozzleConnection connection : connections) {
        if (connection.stream != null && connection.stream.getFluid() != null
            && System.identityHashCode(connection.stream.getFluid()) == fluidIdentity) {
          return connection;
        }
      }
    }
    return null;
  }

  private static String findNozzleForStream(StreamInterface stream, Map<Integer, String> outletStreamToNozzle,
      ProcessSystem processSystem) {
    if (stream == null) {
      return null;
    }
    String nozzle = outletStreamToNozzle.get(System.identityHashCode(stream));
    if (nozzle != null || stream.getFluid() == null) {
      return nozzle;
    }
    int fluidIdentity = System.identityHashCode(stream.getFluid());
    for (ProcessEquipmentInterface unit : processSystem.getUnitOperations()) {
      for (StreamInterface outlet : unit.getOutletStreams()) {
        if (outlet != null && outlet.getFluid() != null
            && System.identityHashCode(outlet.getFluid()) == fluidIdentity) {
          nozzle = outletStreamToNozzle.get(System.identityHashCode(outlet));
          if (nozzle != null) {
            return nozzle;
          }
        }
      }
    }
    return null;
  }

  private static double[] routeMidpoint(double fromX, double fromY, double toX, double toY) {
    double[][] route = DexpiLayoutEngine.routeConnection(fromX, fromY, toX, toY);
    double totalLength = 0.0;
    for (int index = 0; index + 1 < route.length; index++) {
      totalLength += Math.abs(route[index + 1][0] - route[index][0]) + Math.abs(route[index + 1][1] - route[index][1]);
    }
    double remaining = totalLength / 2.0;
    for (int index = 0; index + 1 < route.length; index++) {
      double segmentLength = Math.abs(route[index + 1][0] - route[index][0])
          + Math.abs(route[index + 1][1] - route[index][1]);
      if (remaining <= segmentLength || index + 2 == route.length) {
        double fraction = segmentLength <= 0.0 ? 0.0 : remaining / segmentLength;
        return new double[] {route[index][0] + fraction * (route[index + 1][0] - route[index][0]),
            route[index][1] + fraction * (route[index + 1][1] - route[index][1])};
      }
      remaining -= segmentLength;
    }
    return new double[] {fromX, fromY};
  }

  private static ProcessEquipmentInterface findFinalControlElement(ControllerDeviceInterface controller,
      ProcessSystem processSystem) {
    if (controller == null || processSystem == null) {
      return null;
    }
    for (ProcessEquipmentInterface unit : processSystem.getUnitOperations()) {
      for (ControllerDeviceInterface attached : unit.getControllers()) {
        if (attached == controller) {
          return unit;
        }
      }
    }
    return null;
  }

  private static String findFinalControlLocation(ProcessEquipmentInterface finalControlElement,
      Map<String, String> equipmentInletNozzle, List<NozzleConnection> connections) {
    if (finalControlElement == null) {
      return null;
    }
    String inletNozzle = equipmentInletNozzle.get(finalControlElement.getName());
    if (inletNozzle == null) {
      return null;
    }
    if (!(finalControlElement instanceof ThrottlingValve)) {
      return inletNozzle;
    }
    for (NozzleConnection connection : connections) {
      if (inletNozzle.equals(connection.toNozzle)) {
        return connection.segmentId;
      }
    }
    return null;
  }

  private static void appendOppositeLocationAssociation(Document document, String locationId, String functionId) {
    Element location = findElementById(document, locationId);
    if (location == null) {
      return;
    }
    Element association = document.createElement("Association");
    association.setAttribute("Type", "is the location of");
    association.setAttribute("ItemID", functionId);
    location.appendChild(association);
  }

  private static Element findElementById(Document document, String identity) {
    NodeList all = document.getElementsByTagName("*");
    for (int index = 0; index < all.getLength(); index++) {
      Element element = (Element) all.item(index);
      if (identity.equals(element.getAttribute("ID"))) {
        return element;
      }
    }
    return null;
  }

  private static String findComponentIdByTag(Document document, String tagName) {
    Element component = findComponentElementByTag(document, tagName);
    return component == null ? null : component.getAttribute("ID");
  }

  private static Element findComponentElementByTag(Document document, String tagName) {
    if (tagName == null) {
      return null;
    }
    NodeList attributes = document.getElementsByTagName("GenericAttribute");
    for (int index = 0; index < attributes.getLength(); index++) {
      Element attribute = (Element) attributes.item(index);
      if (!DexpiMetadata.TAG_NAME.equals(attribute.getAttribute("Name"))
          || !tagName.equals(attribute.getAttribute("Value"))) {
        continue;
      }
      Node ancestor = attribute.getParentNode();
      while (ancestor instanceof Element) {
        Element element = (Element) ancestor;
        if (("Equipment".equals(element.getTagName()) || "PipingComponent".equals(element.getTagName()))
            && !element.getAttribute("ID").isEmpty()) {
          return element;
        }
        ancestor = ancestor.getParentNode();
      }
    }
    return null;
  }

  private static void appendSignalAssociations(Document document, Element signal, String sourceId, String targetId) {
    Element start = document.createElement("Association");
    start.setAttribute("Type", "has logical start");
    start.setAttribute("ItemID", sourceId);
    signal.appendChild(start);
    Element end = document.createElement("Association");
    end.setAttribute("Type", "has logical end");
    end.setAttribute("ItemID", targetId);
    signal.appendChild(end);
  }

  private static void appendSignalType(Document document, Element signal, String type) {
    Element attributes = document.createElement("GenericAttributes");
    attributes.setAttribute("Set", "DexpiAttributes");
    appendGenericAttribute(document, attributes, "SignalConveyingTypeSpecialization", type);
    signal.appendChild(attributes);
  }

  /**
   * Appends a Position element with Location, Axis, and Reference for an instrument bubble.
   *
   * @param document the XML document
   * @param parent the element to append to
   * @param x the X coordinate
   * @param y the Y coordinate
   */
  private static void appendInstrumentPosition(Document document, Element parent, double x, double y) {
    Element position = document.createElement("Position");
    Element location = document.createElement("Location");
    location.setAttribute("X", String.valueOf(x));
    location.setAttribute("Y", String.valueOf(y));
    location.setAttribute("Z", "0");
    position.appendChild(location);

    Element axis = document.createElement("Axis");
    axis.setAttribute("X", "0");
    axis.setAttribute("Y", "0");
    axis.setAttribute("Z", "1");
    position.appendChild(axis);

    Element reference = document.createElement("Reference");
    reference.setAttribute("X", "1");
    reference.setAttribute("Y", "0");
    reference.setAttribute("Z", "0");
    position.appendChild(reference);

    parent.appendChild(position);
  }

  /**
   * Appends a Text element inside an instrument label.
   *
   * @param document the XML document
   * @param label the Label element
   * @param text the display text
   * @param x X position of the text
   * @param y Y position of the text
   * @param pifId the parent ProcessInstrumentationFunction ID
   * @param dependantAttributes the DependantAttribute names for TextStringFormatSpecification
   */
  private static void appendInstrumentLabelText(Document document, Element label, String text, double x, double y,
      String pifId, String[] dependantAttributes) {
    Element textElem = document.createElement("Text");
    textElem.setAttribute("String", text);
    textElem.setAttribute("Font", "Calibri");
    textElem.setAttribute("Height", "3");
    textElem.setAttribute("Width", "0");
    textElem.setAttribute("Justification", "CenterCenter");

    Element pres = document.createElement("Presentation");
    pres.setAttribute("R", "0");
    pres.setAttribute("G", "0");
    pres.setAttribute("B", "0");
    textElem.appendChild(pres);

    appendInstrumentPosition(document, textElem, x, y);

    Element tsfs = document.createElement("TextStringFormatSpecification");
    for (String attr : dependantAttributes) {
      Element objRef = document.createElement("ObjectAttributesReference");
      objRef.setAttribute("ItemID", pifId);
      objRef.setAttribute("DependantAttribute", attr);
      objRef.setAttribute("DependantAttributeContents", "Value");
      tsfs.appendChild(objRef);
    }
    textElem.appendChild(tsfs);

    label.appendChild(textElem);
  }

  /**
   * Adds a visible status marker beside an automatically synthesized measurement proposal.
   *
   * <p>
   * Proposal provenance is also exported as machine-readable metadata, but a reviewer must not need to inspect XML to
   * distinguish an inferred measurement from approved control intent.
   * </p>
   *
   * @param document the XML document
   * @param parent the measurement function
   * @param x measurement bubble centre X
   * @param y measurement bubble centre Y
   */
  private static void appendProposalMarker(Document document, Element parent, double x, double y) {
    Element text = document.createElement("Text");
    text.setAttribute("String", "[PROP]");
    text.setAttribute("Font", "Calibri");
    text.setAttribute("Height", "2.0");
    text.setAttribute("Width", "0");
    text.setAttribute("Justification", "LeftCenter");
    Element presentation = document.createElement("Presentation");
    presentation.setAttribute("R", "0");
    presentation.setAttribute("G", "0");
    presentation.setAttribute("B", "0");
    text.appendChild(presentation);
    appendInstrumentPosition(document, text, x + DexpiLayoutEngine.INSTRUMENT_BUBBLE_RADIUS + 1.5,
        y - DexpiLayoutEngine.INSTRUMENT_BUBBLE_RADIUS - 1.0);
    parent.appendChild(text);
  }

  /**
   * Appends a signal Node with position inside a ConnectionPoints element.
   *
   * @param document the XML document
   * @param parent the ConnectionPoints element
   * @param nodeId the unique node ID
   * @param x the X coordinate
   * @param y the Y coordinate
   */
  private static void appendSignalNode(Document document, Element parent, String nodeId, double x, double y) {
    Element node = document.createElement("Node");
    node.setAttribute("Type", "signal");
    node.setAttribute("ID", nodeId);
    appendInstrumentPosition(document, node, x, y);
    parent.appendChild(node);
  }

  /**
   * Parses an ISA-style tag (e.g. "PT-HP sep") into category, function letters, and loop number.
   *
   * @param tag the ISA tag string
   * @return array of [category, functions, loopNumber]
   */
  private static String[] parseIsaTag(String tag) {
    if (tag == null || tag.isEmpty()) {
      return new String[] {"", "", tag};
    }
    int dashIndex = tag.indexOf('-');
    if (dashIndex <= 0) {
      return new String[] {"", "", tag};
    }
    String prefix = tag.substring(0, dashIndex);
    String loopNumber = tag.substring(dashIndex + 1);

    // First letter is the category (P, T, L, F, etc.)
    String category = prefix.substring(0, 1);
    // Remaining letters are the function (T, IC, C, etc.)
    String functions = prefix.length() > 1 ? prefix.substring(1) : "T";

    return new String[] {category, functions, loopNumber};
  }

  /**
   * Finds a controller with the same measured-variable category and loop number as a transmitter.
   *
   * <p>
   * Both compact controller functions such as {@code PC} and indicating-controller functions such as {@code PIC} are
   * accepted. The first matching entry is returned, preserving the deterministic insertion order of the controller map.
   * </p>
   *
   * @param transmitterTag the transmitter tag
   * @param controllers available controller devices keyed by tag
   * @return matching controller entry, or {@code null}
   */
  private static Map.Entry<String, ControllerDeviceInterface> findMatchingController(String transmitterTag,
      Map<String, ControllerDeviceInterface> controllers) {
    if (transmitterTag == null || transmitterTag.isEmpty() || controllers == null) {
      return null;
    }
    String[] transmitter = parseIsaTag(transmitterTag);
    for (Map.Entry<String, ControllerDeviceInterface> entry : controllers.entrySet()) {
      String[] controller = parseIsaTag(entry.getKey());
      if (transmitter[0].equals(controller[0]) && transmitter[2].equals(controller[2]) && controller[1].contains("C")) {
        return entry;
      }
    }
    return null;
  }

  /**
   * Collects stream data for the stream table from process system equipment.
   *
   * <p>
   * Iterates through all equipment in the process system, extracting temperature, pressure, flow rate, and phase
   * information from each outlet stream.
   * </p>
   *
   * @param processSystem the process system to extract stream data from
   * @return list of stream table entries for rendering
   */
  private static List<DexpiLayoutEngine.StreamTableEntry> collectStreamTableData(ProcessSystem processSystem) {
    List<DexpiLayoutEngine.StreamTableEntry> entries = new ArrayList<>();
    DecimalFormat df = DECIMAL_FORMAT.get();
    int streamNum = 1;

    for (ProcessEquipmentInterface unit : processSystem.getUnitOperations()) {
      if (unit instanceof Stream || unit instanceof DexpiStream) {
        continue;
      }

      // Collect primary (gas) outlet
      StreamInterface gasOut = DexpiStreamUtils.getGasOutletStream(unit);
      if (gasOut != null) {
        DexpiLayoutEngine.StreamTableEntry entry = buildStreamEntry(df, String.valueOf(streamNum++), gasOut);
        if (entry != null) {
          entries.add(entry);
        }
      }

      // Collect liquid outlet for multi-outlet equipment
      if (DexpiStreamUtils.isMultiOutlet(unit)) {
        StreamInterface liqOut = DexpiStreamUtils.getLiquidOutletStream(unit);
        if (liqOut != null) {
          DexpiLayoutEngine.StreamTableEntry entry = buildStreamEntry(df, String.valueOf(streamNum++), liqOut);
          if (entry != null) {
            entries.add(entry);
          }
        }
      }
    }
    return entries;
  }

  /**
   * Builds a single stream table entry from a stream's simulation results.
   *
   * @param df the decimal format for numeric values
   * @param streamLabel the stream label/number
   * @param stream the stream to extract data from
   * @return the stream table entry, or null if data is unavailable
   */
  private static DexpiLayoutEngine.StreamTableEntry buildStreamEntry(DecimalFormat df, String streamLabel,
      StreamInterface stream) {
    try {
      double tempC = stream.getTemperature("C");
      double pressBara = stream.getPressure("bara");
      double flowKgHr = stream.getFlowRate("kg/hr");
      int numPhases = stream.getFluid() != null ? stream.getFluid().getNumberOfPhases() : 1;
      String phase;
      if (numPhases <= 1) {
        boolean hasGas = stream.getFluid() != null && stream.getFluid().hasPhaseType("gas");
        phase = hasGas ? "Gas" : "Liquid";
      } else {
        phase = "Two-phase";
      }
      return new DexpiLayoutEngine.StreamTableEntry(streamLabel, String.format(Locale.ROOT, "%.1f", tempC),
          String.format(Locale.ROOT, "%.1f", pressBara), String.format(Locale.ROOT, "%.0f", flowKgHr), phase);
    } catch (RuntimeException ignored) {
      // Simulation may not have been run
      return null;
    }
  }

  private static String defaultComponentClass(EquipmentEnum mapped, String elementName) {
    if (mapped == null) {
      return elementName;
    }
    switch (mapped) {
    case HeatExchanger:
      return "HeatExchanger";
    case Pump:
      return "Pump";
    case Tank:
      return "Tank";
    case ThrottlingValve:
      return "GlobeValve";
    default:
      return elementName;
    }
  }

  private static String uniqueIdentifier(String prefix, String name, Set<String> usedIds) {
    String sanitizedName = sanitizeIdentifier(name);
    String base = sanitizedName.isEmpty() ? prefix : sanitizedName;
    String candidate = base;
    int index = 2;
    while (usedIds.contains(candidate)) {
      candidate = base + "-" + index;
      index++;
    }
    usedIds.add(candidate);
    return candidate;
  }

  private static String sanitizeIdentifier(String name) {
    if (name == null) {
      return "";
    }
    String trimmed = name.trim();
    if (trimmed.isEmpty()) {
      return "";
    }
    String replaced = NON_IDENTIFIER.matcher(trimmed).replaceAll("-");
    replaced = replaced.replaceAll("-+", "-");
    replaced = stripHyphens(replaced);
    if (replaced.isEmpty()) {
      return "";
    }
    if (!Character.isLetter(replaced.charAt(0))) {
      replaced = "ID-" + replaced;
    }
    return replaced;
  }

  /**
   * Appends IEC 81346 reference designation attributes to the generic attributes element.
   *
   * <p>
   * If the equipment has an IEC 81346 reference designation set (via
   * {@link neqsim.process.equipment.iec81346.ReferenceDesignationGenerator}), the following attributes are added:
   * </p>
   * <ul>
   * <li>{@code IEC81346ReferenceDesignation}: The full reference designation string</li>
   * <li>{@code IEC81346FunctionDesignation}: The function aspect</li>
   * <li>{@code IEC81346ProductDesignation}: The product aspect</li>
   * <li>{@code IEC81346LocationDesignation}: The location aspect</li>
   * <li>{@code IEC81346LetterCode}: The equipment letter code (e.g. "B", "K", "Q")</li>
   * </ul>
   *
   * @param document the XML document
   * @param genericAttributes the parent element for generic attributes
   * @param unit the process equipment
   */
  private static void appendIEC81346Attributes(Document document, Element genericAttributes,
      ProcessEquipmentInterface unit) {
    neqsim.process.equipment.iec81346.ReferenceDesignation refDes = unit.getReferenceDesignation();
    if (refDes == null || !refDes.isSet()) {
      return;
    }
    appendGenericAttribute(document, genericAttributes, "IEC81346ReferenceDesignation",
        refDes.toReferenceDesignationString());
    appendGenericAttribute(document, genericAttributes, "IEC81346FunctionDesignation",
        refDes.getFormattedFunctionDesignation());
    appendGenericAttribute(document, genericAttributes, "IEC81346ProductDesignation",
        refDes.getFormattedProductDesignation());
    appendGenericAttribute(document, genericAttributes, "IEC81346LocationDesignation",
        refDes.getFormattedLocationDesignation());
    appendGenericAttribute(document, genericAttributes, "IEC81346LetterCode", refDes.getLetterCode().name());
  }

  private static String stripHyphens(String value) {
    int start = 0;
    int end = value.length();
    while (start < end && value.charAt(start) == '-') {
      start++;
    }
    while (end > start && value.charAt(end - 1) == '-') {
      end--;
    }
    return value.substring(start, end);
  }

  private static String firstNonBlank(String... values) {
    if (values == null) {
      return null;
    }
    for (String value : values) {
      if (!isBlank(value)) {
        return value.trim();
      }
    }
    return null;
  }

  private static boolean isBlank(String value) {
    return value == null || value.trim().isEmpty();
  }

  /**
   * Detects equipment orientation from the type. Per ISO 10628, separators are typically marked vertical (V) while
   * rotating and heat-transfer equipment are horizontal (H).
   *
   * @param unit the process equipment
   * @return "V" for vertical, "H" for horizontal, or null if not applicable
   */
  private static String detectOrientation(ProcessEquipmentInterface unit) {
    if (unit instanceof ThreePhaseSeparator || unit instanceof Separator) {
      return "V";
    }
    if (unit instanceof Compressor || unit instanceof Pump || unit instanceof HeatExchanger || unit instanceof Cooler
        || unit instanceof Heater) {
      return "H";
    }
    return null;
  }

  /**
   * Detects valve fail position from the tag name convention per NORSOK Z-003.
   *
   * <p>
   * Tags starting with "XV", "ESD", or "HIPPS" are assumed fail-closed (FC). Tags starting with "HV" are assumed
   * fail-open (FO). Other valves return null (no automatic fail position).
   * </p>
   *
   * @param unit the valve equipment
   * @return fail position code (FC, FO), or null
   */
  private static String detectFailPosition(ProcessEquipmentInterface unit) {
    String name = unit.getName();
    if (name == null) {
      return null;
    }
    String upper = name.toUpperCase(Locale.ROOT);
    if (upper.startsWith("XV") || upper.contains("ESD") || upper.contains("HIPPS") || upper.contains("SDV")) {
      return "FC";
    }
    if (upper.startsWith("HV")) {
      return "FO";
    }
    return null;
  }

  /**
   * Determines the DEXPI valve ComponentClass from the tag name. Different valve prefixes indicate different valve
   * types per ISA/NORSOK conventions.
   *
   * @param unit the valve equipment
   * @return the DEXPI ComponentClass (GlobeValve, GateValve, BallValve, CheckValve, ButterflyValve)
   */
  private static String reverseMapValveClass(ProcessEquipmentInterface unit) {
    if (unit instanceof HIPPSValve) {
      return "GateValve";
    }
    if (unit instanceof RuptureDisk) {
      return "RuptureDisc";
    }
    if (unit instanceof SafetyValve || unit instanceof SafetyReliefValve) {
      return "SafetyValveOrFitting";
    }
    if (unit instanceof CheckValve) {
      return "CheckValve";
    }
    if (unit instanceof ESDValve || unit instanceof BlowdownValve || unit instanceof PSDValve) {
      return "OperatedValve";
    }
    String name = unit.getName();
    if (name != null) {
      String upper = name.toUpperCase(Locale.ROOT);
      if (upper.startsWith("XV") || upper.contains("ESD") || upper.contains("SDV")) {
        return "GateValve";
      }
      if (upper.startsWith("BV")) {
        return "BallValve";
      }
      if (upper.startsWith("NRV") || upper.contains("CHECK")) {
        return "CheckValve";
      }
      if (upper.startsWith("BFV") || upper.contains("BUTTERFLY")) {
        return "ButterflyValve";
      }
    }
    return "GlobeValve";
  }

  /**
   * Detects whether an instrument tag indicates a Safety Instrumented System (SIS) device rather than a DCS device.
   * Safety tags typically have key letters like XV (shutdown), SD (shutdown), ZS (limit switch on safety valve), or SV
   * (safety valve).
   *
   * @param tag the ISA instrument tag
   * @return true if the tag indicates a safety-instrumented function
   */
  private static boolean detectSafetySystem(String tag) {
    if (tag == null || tag.isEmpty()) {
      return false;
    }
    int dashIndex = tag.indexOf('-');
    String prefix = dashIndex > 0 ? tag.substring(0, dashIndex) : tag;
    String upper = prefix.toUpperCase(Locale.ROOT);
    return upper.startsWith("XV") || upper.startsWith("SD") || upper.startsWith("ZS") || upper.startsWith("SV")
        || upper.contains("ESD") || upper.contains("HIPPS") || COMMON_SAFETY_TRIP_TAG.matcher(upper).matches();
  }

  /**
   * Finds the HIPPS final element that uses a measurement device as one of its trip sensors.
   *
   * @param device measurement device to locate
   * @param processSystem process model containing the HIPPS valve
   * @return associated HIPPS valve, or {@code null} when the device is not part of a HIPPS function
   */
  private static HIPPSValve findHippsForTransmitter(MeasurementDeviceInterface device, ProcessSystem processSystem) {
    for (ProcessEquipmentInterface unit : processSystem.getUnitOperations()) {
      if (unit instanceof HIPPSValve) {
        HIPPSValve hipps = (HIPPSValve) unit;
        for (MeasurementDeviceInterface configuredDevice : hipps.getPressureTransmitters()) {
          if (configuredDevice == device) {
            return hipps;
          }
        }
      }
    }
    return null;
  }

  /**
   * Appends explicit IEC 61511 metadata for a HIPPS sensor or final element.
   *
   * @param document XML document
   * @param parent element receiving the metadata
   * @param hipps HIPPS final element
   * @param sensorTag sensor tag, or {@code null} when describing the final element
   */
  private static void appendHippsSafetyMetadata(Document document, Element parent, HIPPSValve hipps, String sensorTag) {
    Element safetyAttributes = document.createElement("GenericAttributes");
    safetyAttributes.setAttribute("Set", "SafetyInstrumentedFunction");
    appendGenericAttribute(document, safetyAttributes, "SafetyFunctionType", "HIPPS");
    appendGenericAttribute(document, safetyAttributes, "SafetyFunctionTag", hipps.getName());
    appendGenericAttribute(document, safetyAttributes, "FunctionalRole", sensorTag == null ? "FinalElement" : "Sensor");
    appendGenericAttribute(document, safetyAttributes, "SensorTag", sensorTag);

    List<String> sensorTags = new ArrayList<>();
    for (MeasurementDeviceInterface sensor : hipps.getPressureTransmitters()) {
      if (!isBlank(sensor.getName())) {
        sensorTags.add(sensor.getName());
      }
    }
    appendGenericAttribute(document, safetyAttributes, "SensorTags", String.join(",", sensorTags));
    appendGenericAttribute(document, safetyAttributes, "FinalElementTag", hipps.getName());
    appendGenericAttribute(document, safetyAttributes, "SafetyIntegrityLevel", String.valueOf(hipps.getSILRating()));
    if (hipps.getVotingLogic() != null) {
      appendGenericAttribute(document, safetyAttributes, "VotingArchitecture", hipps.getVotingLogic().getNotation());
    }
    appendGenericAttribute(document, safetyAttributes, "SafeState", "Closed");
    appendNumericAttribute(document, safetyAttributes, "ProofTestInterval", hipps.getProofTestInterval(), "h");
    appendNumericAttribute(document, safetyAttributes, "ClosureTime", hipps.getClosureTime(), "s");
    appendGenericAttribute(document, safetyAttributes, "ControlSystem", "SIS");
    parent.appendChild(safetyAttributes);
  }

  /**
   * Maps a DEXPI ComponentClass name to its RDL URI.
   *
   * @param componentClass the DEXPI ComponentClass
   * @return the RDL URI, or null if no mapping exists
   */
  private static String mapComponentClassUri(String componentClass) {
    if (componentClass == null) {
      return null;
    }
    switch (componentClass) {
    case "Separator":
      return "http://data.posccaesar.org/rdl/RDS327962";
    case "ThreePhaseSeparator":
      return "http://data.posccaesar.org/rdl/RDS327962";
    case "CentrifugalCompressor":
      return "http://data.posccaesar.org/rdl/RDS414622";
    case "CentrifugalPump":
      return "http://data.posccaesar.org/rdl/RDS415550";
    case "AirCoolingSystem":
      return "http://data.posccaesar.org/rdl/RDS327938";
    case "ShellAndTubeHeatExchanger":
      return "http://data.posccaesar.org/rdl/RDS327918";
    case "FiredHeater":
      return "http://data.posccaesar.org/rdl/RDS327914";
    case "Tank":
      return "http://data.posccaesar.org/rdl/RDS328462";
    case "Filter":
      return "http://data.posccaesar.org/rdl/RDS327894";
    case "GlobeValve":
      return "http://data.posccaesar.org/rdl/RDS415212";
    case "GateValve":
      return "http://data.posccaesar.org/rdl/RDS415208";
    case "BallValve":
      return "http://data.posccaesar.org/rdl/RDS415196";
    case "CheckValve":
      return "http://data.posccaesar.org/rdl/RDS415204";
    case "ButterflyValve":
      return "http://data.posccaesar.org/rdl/RDS415200";
    case "Expander":
      return "http://data.posccaesar.org/rdl/RDS414776";
    case "Mixer":
      return "http://data.posccaesar.org/rdl/RDS4149564";
    case "Splitter":
      return "http://data.posccaesar.org/rdl/RDS4112354";
    case "DistillationColumn":
      return "http://data.posccaesar.org/rdl/RDS327902";
    case "ProcessColumn":
      return "http://data.posccaesar.org/rdl/RDS327902";
    case "ReciprocatingPump":
      return "http://data.posccaesar.org/rdl/RDS415554";
    case "PositiveDisplacementPump":
      return "http://data.posccaesar.org/rdl/RDS415554";
    case "ReciprocatingCompressor":
      return "http://data.posccaesar.org/rdl/RDS414626";
    case "PlateHeatExchanger":
      return "http://data.posccaesar.org/rdl/RDS327922";
    case "HeatExchanger":
      return "http://data.posccaesar.org/rdl/RDS327918";
    case "Cooler":
      return "http://data.posccaesar.org/rdl/RDS327938";
    case "Heater":
      return "http://data.posccaesar.org/rdl/RDS327914";
    case "Vessel":
      return "http://data.posccaesar.org/rdl/RDS328462";
    case "PressureVessel":
      return "http://data.posccaesar.org/rdl/RDS328462";
    case "ControlValve":
      return "http://data.posccaesar.org/rdl/RDS415212";
    case "PipingComponent":
      return "http://data.posccaesar.org/rdl/RDS415018";
    case "PipingNetworkSegment":
      return "http://data.posccaesar.org/rdl/RDS14313438";
    default:
      return null;
    }
  }

  private static void writeDocument(Document document, OutputStream outputStream) throws IOException {
    try {
      TransformerFactory factory = TransformerFactory.newInstance();
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      Transformer transformer = factory.newTransformer();
      transformer.setOutputProperty(OutputKeys.INDENT, "yes");
      transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
      transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
      transformer.transform(new DOMSource(document), new StreamResult(outputStream));
    } catch (TransformerException e) {
      throw new IOException("Unable to serialize DEXPI document", e);
    } catch (TransformerFactoryConfigurationError e) {
      throw new IOException("Unable to configure XML transformer", e);
    }
  }
}

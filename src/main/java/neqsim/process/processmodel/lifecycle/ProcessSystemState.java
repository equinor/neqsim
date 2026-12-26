package neqsim.process.processmodel.lifecycle;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;

/**
 * Represents a serializable state snapshot of a ProcessSystem for lifecycle management.
 *
 * <p>
 * This class enables:
 * <ul>
 * <li><b>Checkpointing:</b> Save and restore simulation state</li>
 * <li><b>Digital Twin Lifecycle:</b> Track model evolution through concept → design → operation</li>
 * <li><b>Version Control:</b> Export models to JSON for Git-based versioning</li>
 * <li><b>Knowledge Preservation:</b> Maintain institutional knowledge despite staff turnover</li>
 * </ul>
 *
 * <h2>Usage Example:</h2>
 *
 * <pre>
 * ProcessSystem process = new ProcessSystem();
 * // ... configure process ...
 *
 * // Export state
 * ProcessSystemState state = ProcessSystemState.fromProcessSystem(process);
 * state.setVersion("1.2.3");
 * state.setDescription("Post-commissioning tuned model");
 * state.saveToFile("asset_model_v1.2.3.json");
 *
 * // Later: restore
 * ProcessSystemState loaded = ProcessSystemState.loadFromFile("asset_model_v1.2.3.json");
 * ProcessSystem restored = loaded.toProcessSystem();
 * </pre>
 *
 * @author ESOL
 * @version 1.0
 */
public class ProcessSystemState implements Serializable {
  private static final long serialVersionUID = 1001L;

  /** Current schema version for JSON format compatibility. */
  private static final String CURRENT_SCHEMA_VERSION = "1.1";

  /** Logger for this class. */
  private static final org.apache.logging.log4j.Logger logger = org.apache.logging.log4j.LogManager
      .getLogger(ProcessSystemState.class);

  /** Schema version of this state (for migration support). */
  private String schemaVersion = CURRENT_SCHEMA_VERSION;

  private String name;
  private String version;
  private String description;
  private Instant createdAt;
  private Instant lastModifiedAt;
  private String createdBy;
  private ModelMetadata metadata;
  private List<EquipmentState> equipmentStates;
  private Map<String, StreamState> streamStates;
  private List<ConnectionState> connectionStates;
  private Map<String, Object> customProperties;
  private String checksum;

  /**
   * Default constructor.
   */
  public ProcessSystemState() {
    this.createdAt = Instant.now();
    this.lastModifiedAt = Instant.now();
    this.equipmentStates = new ArrayList<>();
    this.streamStates = new LinkedHashMap<>();
    this.connectionStates = new ArrayList<>();
    this.customProperties = new HashMap<>();
    this.metadata = new ModelMetadata();
  }

  /**
   * Creates a state snapshot from a ProcessSystem.
   *
   * @param process the process system to capture
   * @return a new ProcessSystemState representing the current state
   */
  public static ProcessSystemState fromProcessSystem(ProcessSystem process) {
    ProcessSystemState state = new ProcessSystemState();
    state.name = process.getName();
    state.createdAt = Instant.now();
    state.lastModifiedAt = Instant.now();

    // Capture equipment states
    for (ProcessEquipmentInterface equipment : process.getUnitOperations()) {
      EquipmentState eqState = EquipmentState.fromEquipment(equipment);
      state.equipmentStates.add(eqState);

      // Also capture as StreamState if it is a stream
      if (equipment instanceof neqsim.process.equipment.stream.StreamInterface) {
        neqsim.process.equipment.stream.StreamInterface stream = (neqsim.process.equipment.stream.StreamInterface) equipment;
        state.streamStates.put(stream.getName(), StreamState.fromStream(stream));
      }
    }

    // Capture stream connections
    state.captureConnections(process);

    // Generate checksum for integrity verification
    state.updateChecksum();

    return state;
  }

  /**
   * Captures stream connections between equipment in the process.
   *
   * @param process the process system to analyze
   */
  private void captureConnections(ProcessSystem process) {
    for (ProcessEquipmentInterface equipment : process.getUnitOperations()) {
      // Capture input streams
      if (equipment instanceof neqsim.process.equipment.stream.StreamInterface) {
        // Streams don't have upstream connections in the same way
        continue;
      }

      // For equipment with output streams, capture connections
      try {
        // Check for common output stream patterns
        if (equipment instanceof neqsim.process.equipment.separator.Separator) {
          neqsim.process.equipment.separator.Separator sep = (neqsim.process.equipment.separator.Separator) equipment;
          if (sep.getGasOutStream() != null) {
            connectionStates.add(
                new ConnectionState(equipment.getName(), "gasOutStream", sep.getGasOutStream().getName(), "inlet"));
          }
          if (sep.getLiquidOutStream() != null) {
            connectionStates.add(new ConnectionState(equipment.getName(), "liquidOutStream",
                sep.getLiquidOutStream().getName(), "inlet"));
          }
        } else if (equipment instanceof neqsim.process.equipment.heatexchanger.Heater) {
          neqsim.process.equipment.heatexchanger.Heater heater = (neqsim.process.equipment.heatexchanger.Heater) equipment;
          if (heater.getOutletStream() != null) {
            connectionStates.add(
                new ConnectionState(equipment.getName(), "outletStream", heater.getOutletStream().getName(), "inlet"));
          }
        } else if (equipment instanceof neqsim.process.equipment.valve.ThrottlingValve) {
          neqsim.process.equipment.valve.ThrottlingValve valve = (neqsim.process.equipment.valve.ThrottlingValve) equipment;
          if (valve.getOutletStream() != null) {
            connectionStates.add(
                new ConnectionState(equipment.getName(), "outletStream", valve.getOutletStream().getName(), "inlet"));
          }
        } else if (equipment instanceof neqsim.process.equipment.compressor.Compressor) {
          neqsim.process.equipment.compressor.Compressor comp = (neqsim.process.equipment.compressor.Compressor) equipment;
          if (comp.getOutletStream() != null) {
            connectionStates.add(
                new ConnectionState(equipment.getName(), "outletStream", comp.getOutletStream().getName(), "inlet"));
          }
        }
      } catch (Exception e) {
        logger.debug("Could not capture connections for equipment: " + equipment.getName(), e);
      }
    }
  }

  /**
   * Reconstructs a ProcessSystem from this state.
   *
   * <p>
   * Note: Full reconstruction requires the original equipment classes to be available. This method provides a
   * foundation for model serialization; complete reconstruction may require additional factory methods.
   * </p>
   *
   * @return a new ProcessSystem initialized with the captured state
   */
  public ProcessSystem toProcessSystem() {
    ProcessSystem process = new ProcessSystem(name);
    // Equipment reconstruction would require factory pattern
    // This is a foundation for future implementation
    return process;
  }

  /**
   * Saves this state to a JSON file.
   *
   * @param filePath path to the output file
   */
  public void saveToFile(String filePath) {
    this.lastModifiedAt = Instant.now();
    updateChecksum();

    Gson gson = createGson();
    try (OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(filePath), StandardCharsets.UTF_8)) {
      gson.toJson(this, writer);
    } catch (IOException e) {
      throw new RuntimeException("Failed to save state to file: " + filePath, e);
    }
  }

  /**
   * Saves this state to a JSON file.
   *
   * @param file the output file
   */
  public void saveToFile(File file) {
    saveToFile(file.getAbsolutePath());
  }

  /**
   * Loads a state from a JSON file.
   *
   * @param filePath path to the input file
   * @return the loaded ProcessSystemState, or null if loading fails
   */
  public static ProcessSystemState loadFromFile(String filePath) {
    Gson gson = createGson();
    try (InputStreamReader reader = new InputStreamReader(new FileInputStream(filePath), StandardCharsets.UTF_8)) {
      ProcessSystemState state = gson.fromJson(reader, ProcessSystemState.class);
      return migrateIfNeeded(state, filePath);
    } catch (IOException e) {
      logger.warn("Failed to load state from file: " + filePath, e);
      return null;
    }
  }

  /**
   * Loads a state from a JSON file.
   *
   * @param file the input file
   * @return the loaded ProcessSystemState, or null if loading fails
   */
  public static ProcessSystemState loadFromFile(File file) {
    return loadFromFile(file.getAbsolutePath());
  }

  /**
   * Saves this state to a GZIP-compressed JSON file.
   *
   * <p>
   * Compressed files typically achieve 5-20x size reduction compared to plain JSON, making them ideal for large process
   * models with many equipment states.
   * </p>
   *
   * @param filePath path to the output file (recommended extension: .neqsim)
   */
  public void saveToCompressedFile(String filePath) {
    this.lastModifiedAt = Instant.now();
    updateChecksum();

    Gson gson = createGson();
    try (BufferedOutputStream fout = new BufferedOutputStream(new FileOutputStream(filePath));
        GZIPOutputStream gzout = new GZIPOutputStream(fout);
        OutputStreamWriter writer = new OutputStreamWriter(gzout, StandardCharsets.UTF_8)) {
      gson.toJson(this, writer);
    } catch (IOException e) {
      throw new RuntimeException("Failed to save compressed state to file: " + filePath, e);
    }
  }

  /**
   * Loads a state from a GZIP-compressed JSON file.
   *
   * @param filePath path to the compressed input file (.neqsim)
   * @return the loaded ProcessSystemState, or null if loading fails
   */
  public static ProcessSystemState loadFromCompressedFile(String filePath) {
    Gson gson = createGson();
    try (BufferedInputStream fin = new BufferedInputStream(new FileInputStream(filePath));
        GZIPInputStream gzin = new GZIPInputStream(fin);
        InputStreamReader reader = new InputStreamReader(gzin, StandardCharsets.UTF_8)) {
      ProcessSystemState state = gson.fromJson(reader, ProcessSystemState.class);
      return migrateIfNeeded(state, filePath);
    } catch (IOException e) {
      logger.warn("Failed to load compressed state from file: " + filePath, e);
      return null;
    }
  }

  /**
   * Saves this state to a GZIP-compressed JSON file.
   *
   * @param file the output file (recommended extension: .neqsim)
   */
  public void saveToCompressedFile(File file) {
    saveToCompressedFile(file.getAbsolutePath());
  }

  /**
   * Loads a state from a GZIP-compressed JSON file.
   *
   * @param file the compressed input file (.neqsim)
   * @return the loaded ProcessSystemState, or null if loading fails
   */
  public static ProcessSystemState loadFromCompressedFile(File file) {
    return loadFromCompressedFile(file.getAbsolutePath());
  }

  /**
   * Saves this state to a file, automatically detecting whether to use compression.
   *
   * <p>
   * If the file path ends with ".neqsim", the file will be GZIP-compressed. Otherwise, it will be saved as plain JSON.
   * </p>
   *
   * @param filePath path to the output file
   */
  public void saveToFileAuto(String filePath) {
    if (filePath.toLowerCase().endsWith(".neqsim")) {
      saveToCompressedFile(filePath);
    } else {
      saveToFile(filePath);
    }
  }

  /**
   * Loads a state from a file, automatically detecting whether it is compressed.
   *
   * <p>
   * If the file path ends with ".neqsim", it will be read as a GZIP-compressed file. Otherwise, it will be read as
   * plain JSON.
   * </p>
   *
   * @param filePath path to the input file
   * @return the loaded ProcessSystemState, or null if loading fails
   */
  public static ProcessSystemState loadFromFileAuto(String filePath) {
    if (filePath.toLowerCase().endsWith(".neqsim")) {
      return loadFromCompressedFile(filePath);
    } else {
      return loadFromFile(filePath);
    }
  }

  /**
   * Saves this state to a file, automatically detecting whether to use compression.
   *
   * @param file the output file
   */
  public void saveToFileAuto(File file) {
    saveToFileAuto(file.getAbsolutePath());
  }

  /**
   * Loads a state from a file, automatically detecting whether it is compressed.
   *
   * @param file the input file
   * @return the loaded ProcessSystemState, or null if loading fails
   */
  public static ProcessSystemState loadFromFileAuto(File file) {
    return loadFromFileAuto(file.getAbsolutePath());
  }

  /**
   * Applies this saved state to an existing ProcessSystem.
   *
   * <p>
   * This method attempts to restore equipment states from the saved snapshot. The process structure must match the
   * saved state for successful restoration.
   * </p>
   *
   * @param process the process system to apply the state to
   */
  public void applyTo(ProcessSystem process) {
    for (EquipmentState eqState : equipmentStates) {
      ProcessEquipmentInterface equipment = process.getUnit(eqState.getName());
      if (equipment != null) {
        // Restore low-flow bypass configuration (Phase-2 feature).
        // See docs/process/processmodel/low_flow_bypass.md.
        Map<String, Double> np = eqState.getNumericProperties();
        if (np != null) {
          Double minFlow = np.get("minimumFlow");
          if (minFlow != null) {
            equipment.setMinimumFlow(minFlow.doubleValue());
          }
          Double locked = np.get("lockedInactive");
          if (locked != null) {
            equipment.setLockedInactive(locked.doubleValue() != 0.0);
          }
        }
      }
    }
  }

  /**
   * Exports this state to a JSON string.
   *
   * @return JSON representation of this state
   */
  public String toJson() {
    return createGson().toJson(this);
  }

  /**
   * Creates a ProcessSystemState from a JSON string.
   *
   * @param json the JSON string
   * @return the parsed ProcessSystemState
   */
  public static ProcessSystemState fromJson(String json) {
    return createGson().fromJson(json, ProcessSystemState.class);
  }

  /**
   * Compares two states of a process. Differences below a relative 1e-6 count as solver noise.
   *
   * @param oldState the baseline state
   * @param newState the updated state
   * @return the added and removed equipment and the changed values
   */
  public static ProcessModelState.ModelDiff compare(ProcessSystemState oldState, ProcessSystemState newState) {
    ProcessModelState.ModelDiff diff = new ProcessModelState.ModelDiff();
    StateComparison.compare(oldState, newState, "", diff);
    diff.compareVersions(oldState.version, newState.version);
    return diff;
  }

  private static Gson createGson() {
    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().disableHtmlEscaping()
        .registerTypeAdapter(Instant.class, new InstantAdapter()).create();
  }

  /**
   * Migrates a loaded state to the current schema version if needed.
   *
   * @param state the loaded state
   * @param filePath the source file path (for logging)
   * @return the migrated state
   */
  private static ProcessSystemState migrateIfNeeded(ProcessSystemState state, String filePath) {
    if (state == null) {
      return null;
    }

    // Handle states from older versions without schemaVersion field
    if (state.schemaVersion == null) {
      state.schemaVersion = "1.0";
      logger.info("Migrating state from version 1.0 to " + CURRENT_SCHEMA_VERSION + ": " + filePath);
    }

    // Add migration logic for future versions here
    // Example:
    // if ("1.0".equals(state.schemaVersion)) {
    // // Migrate from 1.0 to 1.1
    // state.connectionStates = new ArrayList<>();
    // state.schemaVersion = "1.1";
    // }

    // Initialize connectionStates if null (for backward compatibility)
    if (state.connectionStates == null) {
      state.connectionStates = new ArrayList<>();
    }

    return state;
  }

  private void updateChecksum() {
    // Simple checksum based on content
    String content = name + version + equipmentStates.size() + lastModifiedAt;
    this.checksum = Integer.toHexString(content.hashCode());
  }

  /**
   * Validates the integrity of this state.
   *
   * @return true if the checksum matches
   */
  public boolean validateIntegrity() {
    String originalChecksum = this.checksum;
    updateChecksum();
    boolean valid = originalChecksum != null && originalChecksum.equals(this.checksum);
    this.checksum = originalChecksum;
    return valid;
  }

  /**
   * Validates that this state is compatible with the current NeqSim version.
   *
   * <p>
   * Checks for:
   * <ul>
   * <li>Schema version compatibility</li>
   * <li>Known equipment types</li>
   * <li>Required fields present</li>
   * </ul>
   *
   * @return a ValidationResult containing any warnings or errors
   */
  public ValidationResult validate() {
    java.util.List<String> warnings = new ArrayList<>();
    java.util.List<String> errors = new ArrayList<>();

    // Check schema version
    if (schemaVersion == null) {
      warnings.add("No schema version found - state may be from an older NeqSim version");
    }

    // Check for required fields
    if (name == null || name.trim().isEmpty()) {
      errors.add("Process name is missing");
    }

    // Check equipment states
    if (equipmentStates == null || equipmentStates.isEmpty()) {
      warnings.add("No equipment states found in saved state");
    } else {
      for (EquipmentState eq : equipmentStates) {
        if (eq.getName() == null || eq.getName().trim().isEmpty()) {
          errors.add("Equipment with missing name found");
        }
      }
    }

    return new ValidationResult(errors.isEmpty(), errors, warnings);
  }

  /**
   * Result of state validation.
   */
  public static class ValidationResult {
    private final boolean valid;
    private final java.util.List<String> errors;
    private final java.util.List<String> warnings;

    /**
     * Creates a validation result.
     *
     * @param valid whether the state is valid
     * @param errors list of validation errors
     * @param warnings list of validation warnings
     */
    public ValidationResult(boolean valid, java.util.List<String> errors, java.util.List<String> warnings) {
      this.valid = valid;
      this.errors = errors;
      this.warnings = warnings;
    }

    /**
     * Returns whether the state is valid.
     *
     * @return true if valid
     */
    public boolean isValid() {
      return valid;
    }

    /**
     * Returns the list of validation errors.
     *
     * @return list of errors
     */
    public java.util.List<String> getErrors() {
      return errors;
    }

    /**
     * Returns the list of validation warnings.
     *
     * @return list of warnings
     */
    public java.util.List<String> getWarnings() {
      return warnings;
    }

    @Override
    public String toString() {
      StringBuilder sb = new StringBuilder();
      sb.append("ValidationResult{valid=").append(valid);
      if (!errors.isEmpty()) {
        sb.append(", errors=").append(errors);
      }
      if (!warnings.isEmpty()) {
        sb.append(", warnings=").append(warnings);
      }
      sb.append("}");
      return sb.toString();
    }
  }

  // Getters and setters

  /**
   * Gets the schema version of this state.
   *
   * @return the schema version
   */
  public String getSchemaVersion() {
    return schemaVersion;
  }

  public String getName() {
    return name;
  }

  /**
   * Gets the process name (alias for getName).
   *
   * @return the process name
   */
  public String getProcessName() {
    return name;
  }

  /**
   * Gets the creation timestamp.
   *
   * @return the timestamp when this state was created
   */
  public Instant getTimestamp() {
    return createdAt;
  }

  public void setName(String name) {
    this.name = name;
    this.lastModifiedAt = Instant.now();
  }

  public String getVersion() {
    return version;
  }

  public void setVersion(String version) {
    this.version = version;
    this.lastModifiedAt = Instant.now();
  }

  public String getDescription() {
    return description;
  }

  public void setDescription(String description) {
    this.description = description;
    this.lastModifiedAt = Instant.now();
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getLastModifiedAt() {
    return lastModifiedAt;
  }

  public String getCreatedBy() {
    return createdBy;
  }

  public void setCreatedBy(String createdBy) {
    this.createdBy = createdBy;
  }

  public ModelMetadata getMetadata() {
    return metadata;
  }

  public void setMetadata(ModelMetadata metadata) {
    this.metadata = metadata;
  }

  public List<EquipmentState> getEquipmentStates() {
    return equipmentStates;
  }

  /**
   * Gets the stream states captured from Stream equipment.
   *
   * @return map of stream name to StreamState
   */
  public Map<String, StreamState> getStreamStates() {
    return streamStates;
  }

  /**
   * Gets the connection states capturing stream topology.
   *
   * @return list of connection states
   */
  public List<ConnectionState> getConnectionStates() {
    return connectionStates;
  }

  public Map<String, Object> getCustomProperties() {
    return customProperties;
  }

  public void setCustomProperty(String key, Object value) {
    this.customProperties.put(key, value);
    this.lastModifiedAt = Instant.now();
  }

  public String getChecksum() {
    return checksum;
  }

  /**
   * Represents the state of a single piece of equipment.
   */
  public static class EquipmentState implements Serializable {
    private static final long serialVersionUID = 1000L;

    private String name;
    private String type;
    private Map<String, Double> numericProperties;
    private Map<String, String> stringProperties;
    private FluidState fluidState;

    /**
     * Default constructor.
     */
    public EquipmentState() {
      this.numericProperties = new HashMap<>();
      this.stringProperties = new HashMap<>();
    }

    /**
     * Creates an EquipmentState from an equipment instance.
     *
     * @param equipment the equipment to capture
     * @return a new EquipmentState
     */
    public static EquipmentState fromEquipment(ProcessEquipmentInterface equipment) {
      EquipmentState state = new EquipmentState();
      state.name = equipment.getName();
      state.type = equipment.getClass().getSimpleName();

      // Capture IEC 81346 reference designation if set
      neqsim.process.equipment.iec81346.ReferenceDesignation refDes = equipment.getReferenceDesignation();
      if (refDes != null && refDes.isSet()) {
        state.stringProperties.put("iec81346_referenceDesignation", refDes.toReferenceDesignationString());
        state.stringProperties.put("iec81346_functionDesignation", refDes.getFunctionDesignation());
        state.stringProperties.put("iec81346_productDesignation", refDes.getProductDesignation());
        state.stringProperties.put("iec81346_locationDesignation", refDes.getLocationDesignation());
        if (refDes.getLetterCode() != null) {
          state.stringProperties.put("iec81346_letterCode", refDes.getLetterCode().name());
        }
        state.numericProperties.put("iec81346_sequenceNumber", (double) refDes.getSequenceNumber());
      }

      // Capture common properties
      SystemInterface thermo = equipment.getThermoSystem();
      if (thermo != null) {
        state.fluidState = FluidState.fromFluid(thermo);
      }

      // Capture low-flow bypass configuration (always — primitive defaults round-trip safely).
      // See docs/process/processmodel/low_flow_bypass.md.
      state.numericProperties.put("minimumFlow", equipment.getMinimumFlow());
      state.numericProperties.put("lockedInactive", equipment.isLockedInactive() ? 1.0 : 0.0);

      // Capture equipment-specific properties
      captureEquipmentProperties(equipment, state);

      return state;
    }

    /**
     * Captures equipment-specific numeric and string properties.
     *
     * @param equipment the equipment to capture properties from
     * @param state the state to populate
     */
    private static void captureEquipmentProperties(ProcessEquipmentInterface equipment, EquipmentState state) {
      // Compressors (and Expanders which extend Compressor)
      if (equipment instanceof neqsim.process.equipment.compressor.Compressor) {
        neqsim.process.equipment.compressor.Compressor comp = (neqsim.process.equipment.compressor.Compressor) equipment;
        state.numericProperties.put("outletPressure", comp.getOutletPressure());
        state.numericProperties.put("polytropicEfficiency", comp.getPolytropicEfficiency());
        state.numericProperties.put("isentropicEfficiency", comp.getIsentropicEfficiency());
        state.numericProperties.put("power", comp.getPower());
        state.numericProperties.put("speed", comp.getSpeed());
      }

      // Pumps
      if (equipment instanceof neqsim.process.equipment.pump.Pump) {
        neqsim.process.equipment.pump.Pump pump = (neqsim.process.equipment.pump.Pump) equipment;
        state.numericProperties.put("outletPressure", pump.getOutletPressure());
        state.numericProperties.put("power", pump.getPower());
      }

      // Valves
      if (equipment instanceof neqsim.process.equipment.valve.ValveInterface) {
        neqsim.process.equipment.valve.ValveInterface valve = (neqsim.process.equipment.valve.ValveInterface) equipment;
        state.numericProperties.put("percentValveOpening", valve.getPercentValveOpening());
        if (equipment instanceof neqsim.process.equipment.valve.ThrottlingValve) {
          neqsim.process.equipment.valve.ThrottlingValve tv = (neqsim.process.equipment.valve.ThrottlingValve) equipment;
          state.numericProperties.put("outletPressure", tv.getOutletPressure());
          state.numericProperties.put("cv", tv.getCv());
        }
      }

      // Heaters
      if (equipment instanceof neqsim.process.equipment.heatexchanger.Heater) {
        neqsim.process.equipment.heatexchanger.Heater heater = (neqsim.process.equipment.heatexchanger.Heater) equipment;
        state.numericProperties.put("duty", heater.getDuty());
        state.numericProperties.put("outletTemperature", heater.getOutletTemperature());
      }

      // Coolers
      if (equipment instanceof neqsim.process.equipment.heatexchanger.Cooler) {
        neqsim.process.equipment.heatexchanger.Cooler cooler = (neqsim.process.equipment.heatexchanger.Cooler) equipment;
        state.numericProperties.put("duty", cooler.getDuty());
        state.numericProperties.put("outletTemperature", cooler.getOutletTemperature());
      }

      // Heat Exchangers
      if (equipment instanceof neqsim.process.equipment.heatexchanger.HeatExchanger) {
        neqsim.process.equipment.heatexchanger.HeatExchanger hx = (neqsim.process.equipment.heatexchanger.HeatExchanger) equipment;
        state.numericProperties.put("duty", hx.getDuty());
        state.numericProperties.put("uAvalue", hx.getUAvalue());
        state.numericProperties.put("hotOutTemperature", hx.getOutStream(0).getTemperature());
        state.numericProperties.put("coldOutTemperature", hx.getOutStream(1).getTemperature());
      }

      // Separators
      if (equipment instanceof neqsim.process.equipment.separator.Separator) {
        neqsim.process.equipment.separator.Separator sep = (neqsim.process.equipment.separator.Separator) equipment;
        state.numericProperties.put("pressure", sep.getPressure());
        state.numericProperties.put("temperature", sep.getTemperature());
        state.numericProperties.put("liquidLevel", sep.getLiquidLevel());
      }

      // Three-Phase Separators
      if (equipment instanceof neqsim.process.equipment.separator.ThreePhaseSeparator) {
        neqsim.process.equipment.separator.ThreePhaseSeparator sep3 = (neqsim.process.equipment.separator.ThreePhaseSeparator) equipment;
        state.numericProperties.put("waterLevel", sep3.getWaterLevel());
      }

      // Mixers
      if (equipment instanceof neqsim.process.equipment.mixer.Mixer) {
        neqsim.process.equipment.mixer.Mixer mixer = (neqsim.process.equipment.mixer.Mixer) equipment;
        state.numericProperties.put("numberOfInputStreams", (double) mixer.getNumberOfInputStreams());
      }

      // Splitters
      if (equipment instanceof neqsim.process.equipment.splitter.Splitter) {
        neqsim.process.equipment.splitter.Splitter splitter = (neqsim.process.equipment.splitter.Splitter) equipment;
        double[] fractions = splitter.getSplitFactors();
        if (fractions != null) {
          for (int i = 0; i < fractions.length; i++) {
            state.numericProperties.put("splitFactor_" + i, fractions[i]);
          }
        }
      }

      // Absorbers/Columns
      if (equipment instanceof neqsim.process.equipment.absorber.SimpleTEGAbsorber) {
        neqsim.process.equipment.absorber.SimpleTEGAbsorber absorber = (neqsim.process.equipment.absorber.SimpleTEGAbsorber) equipment;
        state.numericProperties.put("numberOfStages", (double) absorber.getNumberOfStages());
      }

      // Streams
      if (equipment instanceof neqsim.process.equipment.stream.StreamInterface) {
        neqsim.process.equipment.stream.StreamInterface stream = (neqsim.process.equipment.stream.StreamInterface) equipment;
        state.numericProperties.put("temperature", stream.getTemperature());
        state.numericProperties.put("pressure", stream.getPressure());
        state.numericProperties.put("flowRate", stream.getFlowRate("kg/hr"));
        state.numericProperties.put("molarFlowRate", stream.getFlowRate("mole/sec"));
      }

      // Adjusters - capture max/min adjusted values
      if (equipment instanceof neqsim.process.equipment.util.Adjuster) {
        neqsim.process.equipment.util.Adjuster adjuster = (neqsim.process.equipment.util.Adjuster) equipment;
        state.numericProperties.put("maxAdjustedValue", adjuster.getMaxAdjustedValue());
        state.numericProperties.put("minAdjustedValue", adjuster.getMinAdjustedValue());
      }

      // Recycles - capture error values
      if (equipment instanceof neqsim.process.equipment.util.Recycle) {
        neqsim.process.equipment.util.Recycle recycle = (neqsim.process.equipment.util.Recycle) equipment;
        state.numericProperties.put("errorFlow", recycle.getErrorFlow());
        state.numericProperties.put("errorTemperature", recycle.getErrorTemperature());
        state.numericProperties.put("errorPressure", recycle.getErrorPressure());
      }
    }

    public String getName() {
      return name;
    }

    public String getType() {
      return type;
    }

    /**
     * Gets the equipment type. Alias for {@link #getType()}.
     *
     * @return the equipment type string
     */
    public String getEquipmentType() {
      return type;
    }

    public Map<String, Double> getNumericProperties() {
      return numericProperties;
    }

    public Map<String, String> getStringProperties() {
      return stringProperties;
    }

    /**
     * Gets all parameters as a combined map. Numeric properties are converted to String values and merged with string
     * properties.
     *
     * @return combined map of all equipment parameters
     */
    public Map<String, String> getParameters() {
      Map<String, String> params = new HashMap<>();
      if (stringProperties != null) {
        params.putAll(stringProperties);
      }
      if (numericProperties != null) {
        for (Map.Entry<String, Double> entry : numericProperties.entrySet()) {
          params.put(entry.getKey(), String.valueOf(entry.getValue()));
        }
      }
      return params;
    }

    public FluidState getFluidState() {
      return fluidState;
    }
  }

  /**
   * Represents the thermodynamic state of a fluid.
   */
  public static class FluidState implements Serializable {
    private static final long serialVersionUID = 1000L;

    private double temperature; // K
    private double pressure; // bara
    private int numberOfPhases;
    private Map<String, Double> composition; // mole fractions
    private String thermoModelClass;

    /**
     * Default constructor.
     */
    public FluidState() {
      this.composition = new HashMap<>();
    }

    /**
     * Creates a FluidState from a SystemInterface.
     *
     * @param fluid the fluid to capture
     * @return a new FluidState
     */
    public static FluidState fromFluid(SystemInterface fluid) {
      FluidState state = new FluidState();
      state.temperature = fluid.getTemperature();
      state.pressure = fluid.getPressure();
      state.numberOfPhases = fluid.getNumberOfPhases();
      state.thermoModelClass = fluid.getClass().getSimpleName();

      // Capture composition
      for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
        state.composition.put(fluid.getComponent(i).getName(), fluid.getComponent(i).getz());
      }

      return state;
    }

    public double getTemperature() {
      return temperature;
    }

    public double getPressure() {
      return pressure;
    }

    public int getNumberOfPhases() {
      return numberOfPhases;
    }

    public Map<String, Double> getComposition() {
      return composition;
    }

    public String getThermoModelClass() {
      return thermoModelClass;
    }
  }

  /**
   * Represents the state of a process stream with key thermodynamic properties.
   */
  public static class StreamState implements Serializable {
    private static final long serialVersionUID = 1000L;

    private double temperature; // K
    private double pressure; // bara
    private double molarFlowRate; // mole/sec
    private Map<String, Double> composition; // mole fractions

    /**
     * Default constructor.
     */
    public StreamState() {
      this.composition = new HashMap<>();
    }

    /**
     * Creates a StreamState from a StreamInterface.
     *
     * @param stream the stream to capture
     * @return a new StreamState
     */
    public static StreamState fromStream(neqsim.process.equipment.stream.StreamInterface stream) {
      StreamState state = new StreamState();
      state.temperature = stream.getTemperature();
      state.pressure = stream.getPressure();
      state.molarFlowRate = stream.getFlowRate("mole/sec");
      SystemInterface fluid = stream.getFluid();
      if (fluid != null) {
        for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
          state.composition.put(fluid.getComponent(i).getName(), fluid.getComponent(i).getz());
        }
      }
      return state;
    }

    /**
     * Gets the stream temperature in Kelvin.
     *
     * @return temperature in K
     */
    public double getTemperature() {
      return temperature;
    }

    /**
     * Gets the stream pressure in bara.
     *
     * @return pressure in bara
     */
    public double getPressure() {
      return pressure;
    }

    /**
     * Gets the molar flow rate in mole/sec.
     *
     * @return molar flow rate
     */
    public double getMolarFlowRate() {
      return molarFlowRate;
    }

    /**
     * Gets the stream composition (mole fractions).
     *
     * @return composition map of component name to mole fraction
     */
    public Map<String, Double> getComposition() {
      return composition;
    }
  }

  /**
   * Represents a connection between two pieces of equipment.
   *
   * <p>
   * Captures the stream topology of the process for reconstruction and visualization.
   * </p>
   */
  public static class ConnectionState implements Serializable {
    private static final long serialVersionUID = 1000L;

    private String sourceEquipmentName;
    private String sourcePortName;
    private String targetEquipmentName;
    private String targetPortName;

    /**
     * Default constructor.
     */
    public ConnectionState() {
    }

    /**
     * Creates a connection state.
     *
     * @param sourceEquipmentName name of the source equipment
     * @param sourcePortName name of the output port (e.g., "gasOutStream")
     * @param targetEquipmentName name of the target equipment
     * @param targetPortName name of the input port (e.g., "inlet")
     */
    public ConnectionState(String sourceEquipmentName, String sourcePortName, String targetEquipmentName,
        String targetPortName) {
      this.sourceEquipmentName = sourceEquipmentName;
      this.sourcePortName = sourcePortName;
      this.targetEquipmentName = targetEquipmentName;
      this.targetPortName = targetPortName;
    }

    /**
     * Gets the source equipment name.
     *
     * @return the source equipment name
     */
    public String getSourceEquipmentName() {
      return sourceEquipmentName;
    }

    /**
     * Gets the source port name.
     *
     * @return the source port name
     */
    public String getSourcePortName() {
      return sourcePortName;
    }

    /**
     * Gets the target equipment name.
     *
     * @return the target equipment name
     */
    public String getTargetEquipmentName() {
      return targetEquipmentName;
    }

    /**
     * Gets the target port name.
     *
     * @return the target port name
     */
    public String getTargetPortName() {
      return targetPortName;
    }

    @Override
    public String toString() {
      return sourceEquipmentName + "." + sourcePortName + " -> " + targetEquipmentName + "." + targetPortName;
    }
  }

  /**
   * Gson adapter for Instant serialization.
   */
  private static class InstantAdapter extends TypeAdapter<Instant> {
    @Override
    public void write(JsonWriter out, Instant value) throws IOException {
      if (value == null) {
        out.nullValue();
      } else {
        out.value(value.toString());
      }
    }

    @Override
    public Instant read(JsonReader in) throws IOException {
      if (in.peek() == com.google.gson.stream.JsonToken.NULL) {
        in.nextNull();
        return null;
      }
      String value = in.nextString();
      return value == null || value.isEmpty() ? null : Instant.parse(value);
    }
  }
}

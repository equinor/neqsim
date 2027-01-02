package neqsim.process.costestimation.equipmentlist;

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
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.costestimation.CostEstimationCalculator;
import neqsim.process.costestimation.EstimateClass;
import neqsim.process.costestimation.UnitCostEstimateBaseClass;
import neqsim.process.costestimation.absorber.AbsorberCostEstimate;
import neqsim.process.costestimation.column.ColumnCostEstimate;
import neqsim.process.costestimation.compressor.CompressorCostEstimate;
import neqsim.process.costestimation.equipmentlist.EquipmentListItem.Category;
import neqsim.process.costestimation.expander.ExpanderCostEstimate;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.absorber.SimpleAbsorber;
import neqsim.process.equipment.absorber.SimpleAmineRegenerator;
import neqsim.process.equipment.distillation.RateBasedPackedColumn;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.CompressorDriver;
import neqsim.process.equipment.compressor.DriverType;
import neqsim.process.equipment.expander.Expander;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.tank.Tank;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.mechanicaldesign.PartialEquipmentDesign;
import neqsim.process.mechanicaldesign.VendorModuleMechanicalDesign;
import neqsim.process.mechanicaldesign.absorber.AbsorberMechanicalDesign;
import neqsim.process.mechanicaldesign.expander.ExpanderMechanicalDesign;
import neqsim.process.mechanicaldesign.distillation.DistillationColumnMechanicalDesign;
import neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerMechanicalDesign;
import neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerSizingResult;
import neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerType;
import neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesign;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.safety.overpressure.OverpressureStudyResult;
import neqsim.process.safety.overpressure.SafetyValveReliefSizing;
import neqsim.thermo.system.SystemInterface;

/**
 * Equipment list for cost estimation, generated from a solved NeqSim {@link ProcessSystem} or {@link ProcessModel}.
 *
 * <p>
 * The list follows the content of a process equipment list as issued by process engineering for an equipment-factored
 * (AACE class 4/3) estimate, and of the equipment summary exported by process simulators for cost estimating tools:
 * </p>
 * <ul>
 * <li>identification: tag (area - type code - number), service, area, equipment type, design code, number operating and
 * installed;</li>
 * <li>process data from the simulation: fluid, mass flow, maximum operating pressure, maximum and minimum operating
 * temperature;</li>
 * <li>design data from documented rules: design pressure, full vacuum, design temperature, minimum design metal
 * temperature, screening material selection, corrosion allowance and insulation;</li>
 * <li>size from the NeqSim mechanical design: vessel inner diameter and tangent length, volume, heat transfer area,
 * column trays and height, shaft power and driver rating;</li>
 * <li>dry, operating and test weights;</li>
 * <li>purchased equipment cost, bare-module (installed) cost and installation man-hours from the NeqSim cost
 * estimators, with the cost basis, data status and holds.</li>
 * </ul>
 *
 * <p>
 * Before sizing, the operating envelope of every unit (maximum pressure and temperature) is set on its mechanical
 * design from the simulation, so wall thickness, weight and the pressure factor of the cost follow the process. The
 * design rules are listed on the basis sheet of every output and can be changed with the setters. Valves are listed
 * separately as bulk items; mixers, splitters, streams and calculation blocks are not equipment.
 * </p>
 *
 * <pre>
 * EquipmentList list = new EquipmentList(model).setProjectName("Example field").setDocumentNumber("EX-P-LA-0001");
 * list.export(Paths.get("equipment_list.xlsx")); // also .html, .csv and .json
 * </pre>
 *
 * @author esol
 * @version 1.0
 */
public class EquipmentList {
  /** Physical column definitions keyed by model stage name; one shell for all member stages. */
  private final Map<String, PackedColumnSpecification> packedColumns = new LinkedHashMap<String, PackedColumnSpecification>();

  /** Logger. */
  private static final Logger logger = LogManager.getLogger(EquipmentList.class);

  /** Atmospheric pressure in bara. */
  private static final double ATM = 1.01325;

  /** Standard electric motor ratings in kW (IEC 60072 series) used to select the driver rating. */
  private static final double[] MOTOR_RATINGS_KW = {0.75, 1.1, 1.5, 2.2, 3, 4, 5.5, 7.5, 11, 15, 18.5, 22, 30, 37, 45,
      55, 75, 90, 110, 132, 160, 200, 250, 315, 355, 400, 450, 500, 560, 630, 710, 800, 900, 1000, 1120, 1250, 1400,
      1600, 1800, 2000, 2240, 2500, 2800, 3150, 3550, 4000, 4500, 5000, 5600, 6300, 7100, 8000, 9000, 10000, 11200,
      12500, 14000, 16000, 18000, 20000, 22400, 25000, 28000, 31500, 35500, 40000, 45000, 50000};

  /** How the purchased cost of an item is chosen. */
  public enum CostMethod {
    /** The NeqSim estimator of the unit (Turton-based correlations). */
    NEQSIM,
    /**
     * The median of the NeqSim estimate and the in-range Towler and Sinnott and Seider et al. references on the same
     * basis (carbon steel, design pressure, FOB, with driver); default. The bare-module cost is scaled with it.
     */
    MEDIAN_OF_METHODS
  }

  /** How generated tags are written. */
  public enum TagStyle {
    /** Area - category letter - number, for example 20-V-001 (default). */
    GENERIC,
    /**
     * Area - NORSOK Z-DP-002 type code and number, for example 20-VA001 (separator), 23-VG001 (scrubber), 23-HA001
     * (shell and tube cooler) or 23-KA001 (centrifugal compressor).
     */
    NORSOK
  }

  /** Rule for the maximum design pressure. */
  public enum DesignPressureRule {
    /**
     * Maximum operating pressure plus the larger of a fraction and a minimum margin, not below a minimum design
     * pressure (defaults 10 %, 2 bar, 3.5 barg; see
     * {@link EquipmentList#setDesignPressureRule(double, double, double)}). Compressor and pump casings get a hold for
     * the settle-out or shut-off pressure.
     */
    GENERIC,
    /**
     * NORSOK P-002:2023 clause 5.2.1 Table 1: up to 35 barg +3.5 bar; 35 to 70 barg +10 %; 70 to 200 barg +8.5 %,
     * minimum 7 and maximum 10 bar; above 200 barg +5 %. For centrifugal compressors the maximum operating pressure is
     * the shut-in pressure, maximum suction pressure + 1.3 x the developed pressure rise; for centrifugal pumps suction
     * + 1.25 x the differential pressure (same clause, used when accurate data are unavailable).
     */
    NORSOK_P002
  }

  /** Which vessel dimensions are listed. */
  public enum VesselSizeBasis {
    /**
     * Per dimension, the value set on the separator in the model (for example an as-built datasheet value) when it
     * differs from the NeqSim default (ID 1.0 m, T/T 5.0 m), else the NeqSim sizing; default.
     */
    AUTO,
    /** Always the dimensions set on the separator in the model. */
    MODELLED,
    /** Always the NeqSim mechanical-design sizing (gas load factor and liquid hold-up), for new designs. */
    SIZED
  }

  /** Which vessel dimensions are listed. */
  private VesselSizeBasis vesselSizeBasis = VesselSizeBasis.AUTO;

  /** Design flow factor applied to the simulated flows (1.0 = simulated case is the design case). */
  private double designFlowFactor = 1.0;

  /** Sized inner diameter and tangent length (m) of the separator being described. */
  private final double[] sizedVessel = {Double.NaN, Double.NaN};

  /** Modelled inner diameter and tangent length (m) of the separator being described. */
  private final double[] modelledVessel = {Double.NaN, Double.NaN};

  /** Whether a plant tag in a unit name (for example "20-VA001 HP separator") is used as the equipment tag. */
  private boolean adoptPlantTags = true;

  /** How generated tags are written. */
  private TagStyle tagStyle = TagStyle.GENERIC;

  /** Rule for the maximum design pressure. */
  private DesignPressureRule designPressureRule = DesignPressureRule.GENERIC;

  /**
   * Unit names that are model calculation blocks, not equipment: heaters used to set a temperature or pressure, dummy
   * units. Matched case-insensitively anywhere in the name.
   */
  private java.util.regex.Pattern nonEquipmentNamePattern = java.util.regex.Pattern
      .compile("(?i)(setter|set[ _-]?point|dummy)");

  /** Process areas: name and system, in model order. */
  private final List<String> areaNames = new ArrayList<String>();

  /** Process systems of the areas. */
  private final List<ProcessSystem> systems = new ArrayList<ProcessSystem>();

  /** Generated equipment items. */
  private final List<Map<String, Object>> connections = new ArrayList<Map<String, Object>>();

  /** Costed physical equipment. */
  private final List<EquipmentListItem> items = new ArrayList<EquipmentListItem>();

  /** Generated valve (bulk) items. */
  private final List<EquipmentListItem> valves = new ArrayList<EquipmentListItem>();

  /** Unit operations not listed, with the reason. */
  private final List<String> notListed = new ArrayList<String>();

  /** Explicit estimating exclusions by model unit name, with their engineering reasons. */
  private final Map<String, String> excludedForEstimate = new LinkedHashMap<String, String>();

  /** Warnings from the generation. */
  private final List<String> warnings = new ArrayList<String>();

  /** User tags by unit name. */
  private final Map<String, String> tagOverrides = new HashMap<String, String>();

  /** User service descriptions by unit name. */
  private final Map<String, String> serviceOverrides = new HashMap<String, String>();

  /** User materials by unit name. */
  private final Map<String, String> materialOverrides = new HashMap<String, String>();

  /** Area numbers by area name. */
  private final Map<String, String> areaNumbers = new HashMap<String, String>();

  /** Calibration factors on cost per category (from the user's own cost data). */
  private final Map<Category, Double> calibration = new EnumMap<Category, Double>(Category.class);

  /** Installed spares per category (sparing philosophy). */
  private final Map<Category, Integer> spares = new EnumMap<Category, Integer>(Category.class);

  private String projectName = "";
  private String plantName = "";
  private String documentNumber = "";
  private String documentTitle = "Equipment list";
  private String revision = "A";
  private String revisionDescription = "Issued for cost estimate";
  private String status = "Preliminary";
  private String preparedBy = "";
  private String checkedBy = "";
  private String approvedBy = "";
  private String date = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());

  private double designPressureMarginFraction = 0.10;
  private double designPressureMinimumMarginBar = 2.0;
  private double minimumDesignPressureBarg = 3.5;
  private double designTemperatureMarginC = 30.0;
  private double minimumAmbientTemperatureC = -10.0;
  private double co2PartialPressureLimitBara = 0.5;
  private double h2sPartialPressureLimitBara = 0.003;
  private String vesselDesignCode = "ASME VIII Div. 1";
  private double traySpacingM = 0.61;
  private double columnEndAllowanceM = 3.0;
  private double horizontalVesselLiquidFraction = 0.5;
  private double verticalVesselLiquidFraction = 0.2;
  private double columnLiquidFraction = 0.15;
  private double tankLiquidFraction = 0.9;
  private double gasTurbineAboveKw = Double.MAX_VALUE;
  private double plateExchangerMaxPressureBarg = 25.0;
  private double plateExchangerMaxTemperatureC = 150.0;
  private double allowableStressMpa = 138.0;
  private double jointEfficiency = 0.85;
  private double shellAndTubeKgPerM2 = 30.0;
  private double locationFactor = 1.0;
  private String locationBasis = "US Gulf Coast";
  private double cepci = CostEstimationCalculator.CEPCI_2025;
  private int costYear = 2025;
  private String currencyCode = "USD";
  private double exchangeRate = 1.0;
  private EstimateClass estimateClass = EstimateClass.CLASS_4;
  private CostMethod costMethod = CostMethod.MEDIAN_OF_METHODS;
  private boolean generated;

  /**
   * Creates an equipment list for one process system.
   *
   * @param processSystem solved process system
   */
  public EquipmentList(ProcessSystem processSystem) {
    areaNames.add(
        processSystem.getName() == null || processSystem.getName().isEmpty() ? "Process" : processSystem.getName());
    systems.add(processSystem);
  }

  /**
   * Creates an equipment list for a process model with several process systems (areas).
   *
   * @param processModel solved process model
   */
  public EquipmentList(ProcessModel processModel) {
    for (String name : processModel.getProcessSystemNames()) {
      areaNames.add(name);
      systems.add(processModel.get(name));
    }
  }

  // ------------------------------------------------------------------------------------------ settings

  /**
   * Sets the project name shown on the cover.
   *
   * @param name project name
   * @return this list
   */
  public EquipmentList setProjectName(String name) {
    this.projectName = name == null ? "" : name;
    return this;
  }

  /**
   * Sets the plant or facility name.
   *
   * @param name plant name
   * @return this list
   */
  public EquipmentList setPlantName(String name) {
    this.plantName = name == null ? "" : name;
    return this;
  }

  /**
   * Sets the document number.
   *
   * @param number document number
   * @return this list
   */
  public EquipmentList setDocumentNumber(String number) {
    this.documentNumber = number == null ? "" : number;
    return this;
  }

  /**
   * Sets the document title (default "Equipment list").
   *
   * @param title title
   * @return this list
   */
  public EquipmentList setDocumentTitle(String title) {
    this.documentTitle = title == null ? "" : title;
    return this;
  }

  /**
   * Sets the revision and its description.
   *
   * @param rev revision, for example A or 01
   * @param description reason for issue
   * @return this list
   */
  public EquipmentList setRevision(String rev, String description) {
    this.revision = rev == null ? "" : rev;
    this.revisionDescription = description == null ? "" : description;
    return this;
  }

  /**
   * Sets the document status.
   *
   * @param text status, for example Preliminary or IFC
   * @return this list
   */
  public EquipmentList setStatus(String text) {
    this.status = text == null ? "" : text;
    return this;
  }

  /**
   * Sets the names or initials in the signature boxes.
   *
   * @param prepared prepared by
   * @param checked checked by
   * @param approved approved by
   * @return this list
   */
  public EquipmentList setSignatures(String prepared, String checked, String approved) {
    this.preparedBy = prepared == null ? "" : prepared;
    this.checkedBy = checked == null ? "" : checked;
    this.approvedBy = approved == null ? "" : approved;
    return this;
  }

  /**
   * Sets the date of issue (default today).
   *
   * @param issueDate date text
   * @return this list
   */
  public EquipmentList setDate(String issueDate) {
    this.date = issueDate == null ? "" : issueDate;
    return this;
  }

  /**
   * Excludes a model block from the equipment estimate and records the scope decision in the basis.
   *
   * @param unitName exact model unit name
   * @param reason estimating scope or physical equipment represented elsewhere
   * @return this list
   */
  public EquipmentList excludeModelUnit(String unitName, String reason) {
    if (unitName == null || unitName.trim().isEmpty() || reason == null || reason.trim().isEmpty()) {
      throw new IllegalArgumentException("Provide the model unit name and a nonempty reason for exclusion");
    }
    if (packedColumns.containsKey(unitName)) {
      throw new IllegalArgumentException(
          "Stage is already included in physical column " + packedColumns.get(unitName).tag);
    }
    excludedForEstimate.put(unitName, reason);
    generated = false;
    return this;
  }

  /**
   * Replaces the specified equilibrium-stage vessels by one hydraulically rated, mechanically sized packed column.
   *
   * @param column physical tower boundary and declared design basis
   * @return this list
   */
  public EquipmentList addPackedColumn(PackedColumnSpecification column) {
    if (column == null || tagOverrides.containsKey(column.name) || tagOverrides.containsValue(column.tag)) {
      throw new IllegalArgumentException("Each packed column requires a unique name and project tag");
    }
    resolveStages(column);
    for (String stage : column.stages) {
      if (packedColumns.containsKey(stage) || excludedForEstimate.containsKey(stage)
          || tagOverrides.containsKey(stage)) {
        throw new IllegalArgumentException("Stage already assigned, excluded or tagged separately: " + stage);
      }
    }
    for (String stage : column.stages) {
      packedColumns.put(stage, column);
    }
    return setTag(column.name, column.tag);
  }

  /**
   * Resolves the current operating model, requiring distinct two-phase equilibrium vessels in one process area.
   *
   * @param column physical tower and ordered names
   * @return stages from gas inlet to gas outlet
   */
  private List<Separator> resolveStages(PackedColumnSpecification column) {
    List<Separator> stages = new ArrayList<Separator>();
    ProcessSystem area = null;
    for (String stage : column.stages) {
      Separator found = null;
      for (ProcessSystem system : systems) {
        for (ProcessEquipmentInterface unit : system.getUnitOperations()) {
          if (unit.getName().equals(column.name)) {
            throw new IllegalArgumentException("Physical column name already exists in the model: " + column.name);
          }
          if (stage.equals(unit.getName())) {
            if (found != null || unit.getClass() != Separator.class || (area != null && system != area)) {
              throw new IllegalArgumentException(
                  "Stage must identify a unique two-phase Separator in one area: " + stage);
            }
            found = (Separator) unit;
            area = system;
          }
        }
      }
      if (found == null) {
        throw new IllegalArgumentException("Unknown packed column stage: " + stage);
      }
      stages.add(found);
    }
    return stages;
  }

  /**
   * Sets a project tag for a unit operation, replacing the generated tag.
   *
   * @param unitName unit name in the model
   * @param tag tag, for example 20-VA-001
   * @return this list
   */
  public EquipmentList setTag(String unitName, String tag) {
    if (packedColumns.containsKey(unitName)) {
      throw new IllegalArgumentException("A grouped equilibrium stage cannot also receive its own equipment tag");
    }
    for (PackedColumnSpecification tower : packedColumns.values()) {
      if (tower.name.equals(unitName) != tower.tag.equals(tag)) {
        throw new IllegalArgumentException("Packed column name and tag are already paired: " + tower.tag);
      }
    }
    tagOverrides.put(unitName, tag);
    generated = false;
    return this;
  }

  /**
   * Sets the service description of a unit operation (default: the unit name).
   *
   * @param unitName unit name in the model
   * @param service service text
   * @return this list
   */
  public EquipmentList setService(String unitName, String service) {
    serviceOverrides.put(unitName, service);
    generated = false;
    return this;
  }

  /**
   * Sets the material of a unit operation, replacing the screening material selection.
   *
   * @param unitName unit name in the model
   * @param material material, for example "22Cr duplex" or "SS316L"
   * @return this list
   */
  public EquipmentList setMaterial(String unitName, String material) {
    materialOverrides.put(unitName, material);
    generated = false;
    return this;
  }

  /**
   * Sets the area number used in the tags of a process area (default 10, 20, 30 in model order).
   *
   * @param areaName area (process system) name
   * @param number area number
   * @return this list
   */
  public EquipmentList setAreaNumber(String areaName, String number) {
    areaNumbers.put(areaName, number);
    generated = false;
    return this;
  }

  /**
   * Sets the number of installed spares for every item of a category (sparing philosophy), for example one spare pump
   * per service gives 2 x 100%. Default: as modelled, no added spares.
   *
   * @param category equipment category
   * @param installedSpares installed spares per item
   * @return this list
   */
  public EquipmentList setInstalledSpares(Category category, int installedSpares) {
    spares.put(category, Math.max(0, installedSpares));
    generated = false;
    return this;
  }

  /**
   * Sets the design pressure rule: the larger of the maximum operating pressure plus a fraction and plus a minimum
   * margin, rounded up to 0.5 bar, and not below a minimum design pressure.
   *
   * @param marginFraction margin as a fraction of the operating pressure (default 0.10)
   * @param minimumMarginBar minimum margin in bar (default 2.0)
   * @param minimumBarg minimum design pressure of pressure equipment in barg (default 3.5)
   * @return this list
   */
  public EquipmentList setDesignPressureRule(double marginFraction, double minimumMarginBar, double minimumBarg) {
    this.designPressureMarginFraction = marginFraction;
    this.designPressureMinimumMarginBar = minimumMarginBar;
    this.minimumDesignPressureBarg = minimumBarg;
    this.designPressureRule = DesignPressureRule.GENERIC;
    generated = false;
    return this;
  }

  /**
   * Sets the design temperature rule: maximum operating temperature plus a margin, rounded up to 5 deg C; minimum
   * design metal temperature: the lower of the minimum operating temperature minus 5 deg C and the minimum ambient
   * temperature, rounded down to 5 deg C.
   *
   * @param marginC margin on the maximum operating temperature (default 30 deg C)
   * @param minimumAmbientC minimum ambient (design) temperature (default -10 deg C)
   * @return this list
   */
  public EquipmentList setDesignTemperatureRule(double marginC, double minimumAmbientC) {
    this.designTemperatureMarginC = marginC;
    this.minimumAmbientTemperatureC = minimumAmbientC;
    generated = false;
    return this;
  }

  /**
   * Selects the design pressure rule: {@link DesignPressureRule#GENERIC} (default, set with
   * {@link #setDesignPressureRule(double, double, double)}) or {@link DesignPressureRule#NORSOK_P002} (NORSOK P-002
   * Table 1 with the compressor and pump shut-in pressure rules).
   *
   * @param rule design pressure rule
   * @return this list
   */
  public EquipmentList setDesignPressureRule(DesignPressureRule rule) {
    this.designPressureRule = rule;
    generated = false;
    return this;
  }

  /**
   * Returns the design pressure rule.
   *
   * @return rule
   */
  public DesignPressureRule getDesignPressureRule() {
    return designPressureRule;
  }

  /**
   * Sets a design flow factor on the simulated flows, for an early-phase list sized from a heat and mass balance of the
   * design case. Vessels are sized for factor x the gas and liquid flows (NORSOK P-002:2023 9.3.5.1: at least 10 % on
   * the maximum operating flow of scrubbers; Equinor TR1965 Table 2-1: 10-25 % gas, 20 % liquid), compressor and pump
   * driver ratings are taken on factor x shaft power before the API 617 / API 610 driver margin, and heat exchanger
   * areas and duties on factor x duty. Default 1.0: the simulated case is the design case.
   *
   * @param factor design flow factor, 1.0 or larger (typically 1.10 to 1.20)
   * @return this list
   * @throws IllegalArgumentException for a factor below 1.0
   */
  public EquipmentList setDesignFlowFactor(double factor) {
    if (!(factor >= 1.0) || Double.isInfinite(factor)) {
      throw new IllegalArgumentException("Design flow factor must be 1.0 or larger, got " + factor);
    }
    this.designFlowFactor = factor;
    generated = false;
    return this;
  }

  /**
   * Returns the design flow factor applied to the simulated (operating or design-case) flows.
   *
   * @return factor, 1.0 when the simulated flows are the design flows
   */
  public double getDesignFlowFactor() {
    return designFlowFactor;
  }

  /**
   * Sets which vessel dimensions are listed.
   *
   * @param basis vessel size basis
   * @return this list
   */
  public EquipmentList setVesselSizeBasis(VesselSizeBasis basis) {
    this.vesselSizeBasis = basis;
    generated = false;
    return this;
  }

  /**
   * Sets whether a plant tag in a unit name (for example "20-VA001", "23-KA01A" or "24-VG001 wet gas scrubber") is used
   * as the equipment tag. A tag is only adopted when its type code fits the unit (a cooler named "23-KA001 aftercooler"
   * keeps a generated tag). Units modelled once for several parallel units get suffixes A, B, ... so tags stay unique.
   * Default true.
   *
   * @param adopt true to adopt plant tags from unit names
   * @return this list
   */
  public EquipmentList setAdoptPlantTags(boolean adopt) {
    this.adoptPlantTags = adopt;
    generated = false;
    return this;
  }

  /**
   * Sets how generated tags are written: {@link TagStyle#GENERIC} (20-V-001, default) or {@link TagStyle#NORSOK}
   * (20-VA001 with the NORSOK Z-DP-002 type code). Combine with {@link #setAreaNumber(String, String)} to use the plant
   * system numbers (for example 20 separation, 23 recompression, 24 gas treatment, 27 export).
   *
   * @param style tag style
   * @return this list
   */
  public EquipmentList setTagStyle(TagStyle style) {
    this.tagStyle = style;
    generated = false;
    return this;
  }

  /**
   * Sets the pattern of unit names that are model calculation blocks rather than equipment, for example a heater that
   * only sets the temperature and pressure of a stream ("20-VA001 TP setter"). Matching units are reported in
   * {@link #getNotListed()}. Default {@code (?i)(setter|set[ _-]?point|dummy)}; null or empty lists every unit.
   *
   * @param regex Java regular expression found anywhere in the unit name
   * @return this list
   */
  public EquipmentList setNonEquipmentNamePattern(String regex) {
    this.nonEquipmentNamePattern = regex == null || regex.isEmpty() ? null : java.util.regex.Pattern.compile(regex);
    generated = false;
    return this;
  }

  /**
   * Sets the CO2 and H2S partial pressure limits of the screening material selection.
   *
   * @param co2LimitBara CO2 partial pressure above which wet service gets 22Cr duplex (default 0.5 bara)
   * @param h2sLimitBara H2S partial pressure above which wet service is sour (default 0.003 bara)
   * @return this list
   */
  public EquipmentList setMaterialSelectionLimits(double co2LimitBara, double h2sLimitBara) {
    this.co2PartialPressureLimitBara = co2LimitBara;
    this.h2sPartialPressureLimitBara = h2sLimitBara;
    generated = false;
    return this;
  }

  /**
   * Sets the pressure vessel design code (default ASME VIII Div. 1).
   *
   * @param code design code, for example EN 13445
   * @return this list
   */
  public EquipmentList setVesselDesignCode(String code) {
    this.vesselDesignCode = code == null ? "" : code;
    generated = false;
    return this;
  }

  /**
   * Sets the column height rule: number of trays times tray spacing plus an allowance for top, feed and bottom
   * sections.
   *
   * @param traySpacing tray spacing in m (default 0.61)
   * @param endAllowance allowance in m (default 3.0)
   * @return this list
   */
  public EquipmentList setColumnHeightRule(double traySpacing, double endAllowance) {
    this.traySpacingM = traySpacing;
    this.columnEndAllowanceM = endAllowance;
    generated = false;
    return this;
  }

  /**
   * Sets the compressor power above which a gas turbine driver is listed instead of an electric motor (default: always
   * electric motor).
   *
   * @param powerKw shaft power in kW
   * @return this list
   */
  public EquipmentList setGasTurbineDriverAbove(double powerKw) {
    this.gasTurbineAboveKw = powerKw;
    generated = false;
    return this;
  }

  /**
   * Sets the cost basis.
   *
   * @param cepciIndex Chemical Engineering Plant Cost Index of the cost year
   * @param year cost year
   * @param location location factor relative to US Gulf Coast
   * @param locationName location description
   * @return this list
   */
  public EquipmentList setCostBasis(double cepciIndex, int year, double location, String locationName) {
    this.cepci = cepciIndex;
    this.costYear = year;
    this.locationFactor = location;
    this.locationBasis = locationName == null ? "" : locationName;
    generated = false;
    return this;
  }

  /**
   * Sets the currency of the list; costs from the correlations (USD) are multiplied by the exchange rate.
   *
   * @param code currency code, for example NOK
   * @param ratePerUsd currency units per USD
   * @return this list
   */
  public EquipmentList setCurrency(String code, double ratePerUsd) {
    this.currencyCode = code == null ? "USD" : code;
    this.exchangeRate = ratePerUsd;
    generated = false;
    return this;
  }

  /**
   * Sets a calibration factor on the purchased and installed cost of a category, derived from the company's own cost
   * history (actual cost / estimate for completed projects). Recorded on the basis sheet and on every item.
   *
   * @param category equipment category
   * @param factor calibration factor (1.0 = none)
   * @return this list
   */
  public EquipmentList setCalibrationFactor(Category category, double factor) {
    calibration.put(category, factor);
    generated = false;
    return this;
  }

  /**
   * Sets how the purchased cost is chosen (default: median of methods).
   *
   * @param method cost method
   * @return this list
   */
  public EquipmentList setCostMethod(CostMethod method) {
    this.costMethod = method;
    generated = false;
    return this;
  }

  /**
   * Returns the cost method.
   *
   * @return cost method
   */
  public CostMethod getCostMethod() {
    return costMethod;
  }

  /**
   * Returns the CEPCI of the cost basis.
   *
   * @return CEPCI
   */
  double getCepci() {
    return cepci;
  }

  /**
   * Sets the AACE estimate class stated on the list (default class 4).
   *
   * @param estimate estimate class
   * @return this list
   */
  public EquipmentList setEstimateClass(EstimateClass estimate) {
    this.estimateClass = estimate;
    generated = false;
    return this;
  }

  // ------------------------------------------------------------------------------------------ generation

  /**
   * Generates the list from the solved process. Called automatically by the getters and exports.
   *
   * @return equipment items, ordered by area and category
   */
  public List<EquipmentListItem> generate() {
    generated = false;
    Map<PackedColumnSpecification, List<Separator>> resolved = new LinkedHashMap<PackedColumnSpecification, List<Separator>>();
    for (PackedColumnSpecification tower : packedColumns.values()) {
      if (!resolved.containsKey(tower)) {
        resolved.put(tower, resolveStages(tower));
      }
    }
    connections.clear();
    items.clear();
    valves.clear();
    notListed.clear();
    warnings.clear();
    sortKey.clear();
    for (int a = 0; a < systems.size(); a++) {
      String area = areaNames.get(a);
      String number = areaNumbers.containsKey(area) ? areaNumbers.get(area) : String.valueOf(10 * (a + 1));
      int order = 0;
      for (ProcessEquipmentInterface unit : systems.get(a).getUnitOperations()) {
        order++;
        if (unit == null || unit instanceof StreamInterface) {
          continue;
        }
        if (unit instanceof neqsim.process.equipment.powergeneration.GasTurbine
            && !excludedForEstimate.containsKey(unit.getName())) {
          notListed.add(area + ": " + unit.getName() + " - gas turbine package requires separate vendor estimate");
          continue;
        }
        if (excludedForEstimate.containsKey(unit.getName())) {
          notListed.add(area + ": " + unit.getName() + " - " + excludedForEstimate.get(unit.getName()));
          continue;
        }
        PackedColumnSpecification tower = packedColumns.get(unit.getName());
        if (tower != null) {
          notListed.add(area + ": " + unit.getName() + " - equilibrium stage of " + tower.tag);
          if (!tower.stages.get(0).equals(unit.getName())) {
            continue;
          }
        }
        MechanicalDesign scoped = tower == null ? scopedPackageDesign(unit) : null;
        Category category = scoped != null ? Category.PACKAGE : tower == null ? classify(unit) : Category.COLUMN;
        if (category == Category.EXCLUDED) {
          String kind = unit.getClass().getSimpleName();
          if (kind.contains("Mixer") || kind.contains("Splitter") || kind.contains("Pipe") || kind.contains("Header")) {
            Map<String, Object> entry = new LinkedHashMap<String, Object>();
            entry.put("name", unit.getName());
            entry.put("area", area);
            entry.put("type", kind);
            entry.put("dataStatus", "Connectivity only, excluded from cost totals");
            if (unit instanceof neqsim.process.equipment.pipeline.TwoFluidPipe) {
              neqsim.process.equipment.pipeline.TwoFluidPipe pipe = (neqsim.process.equipment.pipeline.TwoFluidPipe) unit;
              if (pipe.getDiameter() > 0 && Double.isFinite(pipe.getDiameter()))
                entry.put("diameter_m", pipe.getDiameter());
              if (pipe.getLength() > 0 && Double.isFinite(pipe.getLength()))
                entry.put("length_m", pipe.getLength());
            }
            connections.add(entry);
          }
          notListed.add(area + ": " + unit.getName() + " (" + unit.getClass().getSimpleName() + ")");
          continue;
        }
        if (tower == null && nonEquipmentNamePattern != null && unit.getName() != null
            && nonEquipmentNamePattern.matcher(unit.getName()).find()) {
          notListed.add(area + ": " + unit.getName() + " (" + unit.getClass().getSimpleName()
              + ", model calculation block by name)");
          continue;
        }
        EquipmentListItem item = new EquipmentListItem();
        item.name = tower == null ? unit.getName() : tower.name;
        item.area = area;
        item.areaNumber = number;
        item.category = category;
        item.neqsimClass = tower == null ? unit.getClass().getSimpleName() : "Packed absorber (equilibrium stages)";
        item.service = serviceOverrides.containsKey(item.name) ? serviceOverrides.get(item.name)
            : capitalize(item.name);
        try {
          if (scoped != null) {
            describeScopedPackage(unit, scoped, item);
          } else if (tower == null) {
            describe(unit, item);
          } else {
            describePackedColumn(tower, resolved.get(tower), item);
          }
        } catch (RuntimeException ex) {
          logger.warn("Equipment list: could not describe " + unit.getName(), ex);
          item.holds.add("Data incomplete: " + ex.getMessage());
          warnings.add(unit.getName() + ": " + ex.getMessage());
        }
        item.dataStatus = item.holds.isEmpty() ? "Sized" : "Sized - holds";
        if ((tower != null || "Column, packed absorber".equals(item.equipmentType)) && !(item.innerDiameterMm > 0
            && item.lengthMm > 0 && item.dryWeightTonnes > 0 && item.purchasedCostEach > 0)) {
          item.dataStatus = "Incomplete packed tower estimate";
        }
        if (scoped instanceof PartialEquipmentDesign) {
          item.dataStatus = item.size.isEmpty() ? "Incomplete process sizing" : "Process sizing only";
        } else if (scoped instanceof VendorModuleMechanicalDesign) {
          item.dataStatus = item.dryWeightTonnes > 0 ? "Reference sized - price open" : "Incomplete reference sizing";
        }
        if (item.reviewGeometry) {
          item.dataStatus = "Needs review";
          warnings.add(item.name + ": " + String.join(", ", item.holds));
        }
        item.typeCode = typeCodeOf(item, item.neqsimClass);
        if (category == Category.VALVE) {
          valves.add(item);
        } else {
          items.add(item);
        }
        sortKey.put(item, a * 100000 + category.ordinal() * 1000 + Math.min(order, 999));
        double[] utility = columnUtilities.remove(item);
        if (utility != null) {
          String[] roles = {"reboiler", "condenser"};
          for (int r = 0; r < 2; r++) {
            if (!Double.isNaN(utility[r]) && utility[r] > 0) {
              EquipmentListItem hx = columnExchanger(item, roles[r], utility[r]);
              items.add(hx);
              sortKey.put(hx, a * 100000 + Category.HEAT_EXCHANGER.ordinal() * 1000 + Math.min(order, 999));
            }
          }
        }
      }
    }
    Comparator<EquipmentListItem> byKey = new Comparator<EquipmentListItem>() {
      @Override
      public int compare(EquipmentListItem x, EquipmentListItem y) {
        return Integer.compare(sortKey.get(x), sortKey.get(y));
      }
    };
    Collections.sort(items, byKey);
    Collections.sort(valves, byKey);
    assignTags(items);
    assignTags(valves);
    generated = true;
    return new ArrayList<EquipmentListItem>(items);
  }

  /** Fabricated-vessel cost floor in USD per kg of shell and heads at CEPCI 797.9 (2023). */
  private double vesselCostFloorUsdPerKg = 3.0;

  /**
   * Sets the cost floor of a fabricated carbon-steel pressure vessel per kg of shell and heads, at CEPCI 797.9 (2023)
   * and escalated with the cost basis. A reference method below the floor is physically implausible (the plate alone
   * costs about 1 to 1.5 USD/kg; rolling, welding, heads, nozzles, PWHT and NDT come on top) and is left out of the
   * median. Default 3 USD/kg.
   *
   * @param usdPerKg floor in USD per kg
   * @return this list
   */
  public EquipmentList setVesselCostFloor(double usdPerKg) {
    this.vesselCostFloorUsdPerKg = usdPerKg;
    generated = false;
    return this;
  }

  /** Reboiler and condenser duties in kW of the columns being described, listed as separate exchangers. */
  private final Map<EquipmentListItem, double[]> columnUtilities = new HashMap<EquipmentListItem, double[]>();

  /** Overall heat transfer coefficient (W/m2K) and mean temperature difference (K) assumed for column reboilers. */
  private double[] reboilerUAndMtd = {800.0, 25.0};

  /** Overall heat transfer coefficient (W/m2K) and mean temperature difference (K) assumed for column condensers. */
  private double[] condenserUAndMtd = {600.0, 15.0};

  /**
   * Sets the overall heat transfer coefficient and mean temperature difference used to size column reboilers and
   * condensers, which NeqSim models as ideal heat duties. Defaults: reboiler (kettle, steam or hot oil) 800 W/m2K and
   * 25 K; condenser (cooling water or seawater) 600 W/m2K and 15 K (Sinnott, C&amp;R Vol. 6, Table 12.1).
   *
   * @param reboilerU reboiler U in W/m2K
   * @param reboilerMtd reboiler mean temperature difference in K
   * @param condenserU condenser U in W/m2K
   * @param condenserMtd condenser mean temperature difference in K
   * @return this list
   */
  public EquipmentList setColumnExchangerBasis(double reboilerU, double reboilerMtd, double condenserU,
      double condenserMtd) {
    this.reboilerUAndMtd = new double[] {reboilerU, reboilerMtd};
    this.condenserUAndMtd = new double[] {condenserU, condenserMtd};
    generated = false;
    return this;
  }

  /**
   * Creates the list item of a column reboiler or condenser: NeqSim models them as heat duties inside the column, while
   * an equipment list carries them as separate exchangers. The area comes from the duty at the assumed U and mean
   * temperature difference, the cost from the shell-and-tube correlations.
   *
   * @param column column item
   * @param role "reboiler" or "condenser"
   * @param dutyKw duty in kW
   * @return exchanger item
   */
  private EquipmentListItem columnExchanger(EquipmentListItem column, String role, double dutyKw) {
    EquipmentListItem item = new EquipmentListItem();
    boolean reboiler = role.equals("reboiler");
    double[] basis = reboiler ? reboilerUAndMtd : condenserUAndMtd;
    item.name = column.name + " " + role;
    item.area = column.area;
    item.areaNumber = column.areaNumber;
    item.category = Category.HEAT_EXCHANGER;
    item.neqsimClass = column.neqsimClass + " (" + role + ")";
    item.service = serviceOverrides.containsKey(item.name) ? serviceOverrides.get(item.name)
        : column.service + " " + role;
    item.fluid = column.fluid;
    item.massFlowKgPerHour = Double.NaN;
    item.operatingPressureBarg = column.operatingPressureBarg;
    item.minOperatingPressureBara = column.minOperatingPressureBara;
    item.operatingTemperatureMaxC = column.operatingTemperatureMaxC;
    item.operatingTemperatureMinC = column.operatingTemperatureMinC;
    designConditions(item);
    item.material = materialOverrides.containsKey(item.name) ? materialOverrides.get(item.name) : column.material;
    item.corrosionAllowanceMm = column.corrosionAllowanceMm;
    item.insulation = column.insulation;
    item.dutyKw = dutyKw;
    item.areaM2 = dutyKw * 1000.0 / (basis[0] * basis[1]);
    item.equipmentType = reboiler ? "Heat exchanger, kettle reboiler (column reboiler)"
        : "Heat exchanger, shell and tube (column overhead condenser)";
    item.designCode = "ASME VIII Div. 1 / TEMA R, type " + (reboiler ? "BKU" : "AES");
    item.capacity = String.format(Locale.ROOT, item.areaM2 < 10.0 ? "%.2f m2" : "%.0f m2", item.areaM2);
    item.size = item.capacity;
    item.keyData = String.format(Locale.ROOT, "duty %.0f kW; U %.0f W/m2K; MTD %.0f K (assumed)", dutyKw, basis[0],
        basis[1]);
    item.holds.add("Area at assumed U and MTD: " + (reboiler ? "heating" : "cooling") + " medium not modelled");
    item.remarks.add("Column " + role + " listed separately (part of the " + column.neqsimClass + " model)");
    item.dryWeightTonnes = item.areaM2 * shellAndTubeKgPerM2 / 1000.0;
    item.remarks
        .add(String.format(Locale.ROOT, "Dry weight at %.0f kg/m2 (typical shell and tube)", shellAndTubeKgPerM2));
    int spare = spares.containsKey(item.category) ? spares.get(item.category) : 0;
    item.installed = item.operating + spare;
    item.sparing = spare == 0 ? item.operating + " x 100%" : item.installed + " x 100%";
    try {
      CostEstimationCalculator calc = new CostEstimationCalculator(cepci);
      calc.setMaterialOfConstruction(costMaterial(item.material));
      double pec = calc.calcShellTubeHeatExchangerCost(item.areaM2);
      double fm = calc.getMaterialFactor();
      double fp = EquipmentCostBenchmark.seiderPressureFactor(item.designPressureBarg);
      double factor = locationFactor * exchangeRate;
      item.materialFactor = fm;
      item.purchasedCostEach = pec * fm * factor;
      // Turton shell-and-tube bare-module constants B1 = 1.63, B2 = 1.66
      item.bareModuleCostEach = calc.calcBareModuleCost(pec, fp, fm, 1.63, 1.66) * factor;
      item.costBasis = "NeqSim shell and tube correlation, " + costMaterial(item.material);
      benchmark(item, pec, factor, 0.0);
      Double cal = calibration.get(item.category);
      if (cal != null && cal != 1.0) {
        item.purchasedCostEach *= cal;
        item.bareModuleCostEach *= cal;
      }
      if (costMethod == CostMethod.MEDIAN_OF_METHODS && !Double.isNaN(item.benchmarkMedian)) {
        item.costBasis = String.format(Locale.ROOT, "Median of NeqSim, Towler & Sinnott and Seider et al. (CS at "
            + "design pressure) x fm %.2f; installed = T&S factorial ISBL", item.materialFactor);
      }
    } catch (RuntimeException ex) {
      item.holds.add("Cost estimate failed: " + ex.getMessage());
    }
    item.dataStatus = "Sized - holds";
    item.typeCode = "HA";
    return item;
  }

  /** Sort keys of the generated items. */
  private final Map<EquipmentListItem, Integer> sortKey = new HashMap<EquipmentListItem, Integer>();

  /**
   * Assigns tags. A tag set with {@link #setTag(String, String)} wins; then, when enabled, a plant tag found in the
   * unit name whose type code fits the category; otherwise a generated tag area - code - number in the selected
   * {@link TagStyle}, numbering each code within an area. Plant tags shared by several units (parallel units modelled
   * with the tag of the train) get suffixes A, B, ... so every tag is unique.
   *
   * @param list items in list order
   */
  private void assignTags(List<EquipmentListItem> list) {
    Map<EquipmentListItem, EquipmentTag> plantTags = new HashMap<EquipmentListItem, EquipmentTag>();
    Map<String, Integer> plantTagCount = new HashMap<String, Integer>();
    if (adoptPlantTags) {
      for (EquipmentListItem item : list) {
        if (tagOverrides.containsKey(item.name) || item.category == Category.VALVE) {
          continue;
        }
        EquipmentTag tag = EquipmentTag.find(item.name);
        if (tag != null && tag.isConsistentWith(item.category)) {
          plantTags.put(item, tag);
          Integer n = plantTagCount.get(tag.getKey());
          plantTagCount.put(tag.getKey(), n == null ? 1 : n + 1);
        }
      }
    }
    Map<String, Integer> suffixCounters = new HashMap<String, Integer>();
    Map<String, Integer> counters = new HashMap<String, Integer>();
    for (EquipmentListItem item : list) {
      if (tagOverrides.containsKey(item.name)) {
        item.tag = tagOverrides.get(item.name);
        item.tagSource = "user";
        EquipmentTag userTag = EquipmentTag.parse(item.tag);
        if (userTag != null && userTag.isConsistentWith(item.category)) {
          item.typeCode = userTag.getTypeCode();
        }
        continue;
      }
      EquipmentTag plant = plantTags.get(item);
      if (plant != null) {
        item.tag = EquipmentTag.findGroupText(item.name);
        item.tagSource = "unit name";
        item.typeCode = plant.getTypeCode();
        if (!item.tag.equals(plant.getText())) {
          item.remarks.add("Unit models parallel units " + item.tag);
        } else if (plantTagCount.get(plant.getKey()) > 1 && plant.getSuffix().isEmpty()) {
          int k = suffixCounters.containsKey(plant.getKey()) ? suffixCounters.get(plant.getKey()) + 1 : 0;
          suffixCounters.put(plant.getKey(), k);
          item.tag = plant.getText() + (char) ('A' + Math.min(k, 25));
          item.remarks.add("Suffix added: several units carry plant tag " + plant.getText());
        }
        continue;
      }
      String code;
      if (item.category == Category.VALVE) {
        code = valveCode(item.neqsimClass, item.name);
      } else if (tagStyle == TagStyle.NORSOK && !item.typeCode.isEmpty()) {
        code = item.typeCode;
      } else {
        code = item.category.getCode();
      }
      String key = item.areaNumber + "-" + code;
      int next = counters.containsKey(key) ? counters.get(key) + 1 : 1;
      counters.put(key, next);
      item.tagSource = "generated";
      if (tagStyle == TagStyle.NORSOK && item.category != Category.VALVE && !item.typeCode.isEmpty()) {
        item.tag = item.areaNumber + "-" + code + String.format(Locale.ROOT, "%03d", next);
      } else {
        item.tag = item.areaNumber + "-" + code + "-" + String.format(Locale.ROOT, "%03d", next);
      }
    }
  }

  /**
   * Returns the NORSOK Z-DP-002 style type code of an item from its category, class, name and equipment type.
   *
   * @param item item with category and equipment type
   * @param simpleClassName NeqSim class name of the unit
   * @return type code, empty for valves
   */
  static String typeCodeOf(EquipmentListItem item, String simpleClassName) {
    String n = (item.name + " " + item.service).toLowerCase(Locale.ROOT);
    String type = item.equipmentType.toLowerCase(Locale.ROOT);
    switch (item.category) {
    case VESSEL:
      if (simpleClassName.contains("Scrubber") || n.contains("scrubber") || n.contains("knock") || n.contains("k.o.")
          || n.contains(" ko ")) {
        return "VG";
      }
      if (n.contains("coalescer")) {
        return "VJ";
      }
      if (n.contains("drum") || n.contains("flash tank")) {
        return "VD";
      }
      return "VA";
    case COLUMN:
      return simpleClassName.contains("Absorber") || n.contains("contactor") || n.contains("absorber") ? "VB" : "VE";
    case TANK:
      return "TA";
    case HEAT_EXCHANGER:
      if (type.contains("plate")) {
        return "HB";
      }
      if (type.contains("printed") || type.contains("compact")) {
        return "HJ";
      }
      return "HA";
    case AIR_COOLER:
      return "HC";
    case FIRED_HEATER:
      return "FG";
    case COMPRESSOR:
      return "KA";
    case EXPANDER:
      return "KT";
    case PUMP:
      return "PA";
    case PACKAGE:
      if (simpleClassName.contains("Hydrocyclone") || n.contains("cyclone")) {
        return "CE";
      }
      if (simpleClassName.contains("Filter")) {
        return "CB";
      }
      if (simpleClassName.contains("Flare")) {
        return "FC";
      }
      if (simpleClassName.contains("Ejector")) {
        return "CQ";
      }
      return "XX";
    default:
      return "";
    }
  }

  /**
   * Returns the equipment items (generating the list if needed).
   *
   * @return items in list order
   */
  public List<EquipmentListItem> getItems() {
    ensure();
    return new ArrayList<EquipmentListItem>(items);
  }

  /**
   * Returns the valves listed as bulk items.
   *
   * @return valve items
   */
  public List<EquipmentListItem> getValves() {
    ensure();
    return new ArrayList<EquipmentListItem>(valves);
  }

  /**
   * Returns the unit operations that are not equipment (piping tees, streams, calculation blocks).
   *
   * @return area and unit descriptions
   */
  public List<String> getNotListed() {
    ensure();
    return new ArrayList<String>(notListed);
  }

  /**
   * Returns warnings from the generation.
   *
   * @return warnings
   */
  public List<String> getWarnings() {
    ensure();
    return new ArrayList<String>(warnings);
  }

  /**
   * Generates the list if it has not been generated.
   */
  private void ensure() {
    if (!generated) {
      generate();
    }
  }

  /**
   * Classifies a unit operation by its class hierarchy.
   *
   * @param unit unit operation
   * @return category
   */
  static Category classify(ProcessEquipmentInterface unit) {
    for (Class<?> c = unit.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
      String n = c.getSimpleName();
      if (n.contains("Valve") || n.equals("RuptureDisk") || n.contains("Choke")) {
        return Category.VALVE;
      }
      if (n.equals("Mixer") || n.equals("StaticMixer") || n.equals("Splitter") || n.equals("ComponentSplitter")
          || n.equals("Recycle") || n.equals("Adjuster") || n.equals("Setter") || n.equals("Calculator")
          || n.equals("SetPoint") || n.equals("StreamSaturatorUtil") || n.equals("NeqStream")
          || n.equals("MoleFractionControllerUtil") || n.equals("FlowSetter") || n.equals("FlowRateAdjuster")) {
        return Category.EXCLUDED;
      }
      if (n.equals("DistillationColumn") || n.contains("Absorber") || n.contains("Stripper")
          || n.equals("RateBasedPackedColumn") || n.equals("SimpleAmineRegenerator")) {
        return Category.COLUMN;
      }
      if (n.equals("Hydrocyclone") || n.contains("Filter") || n.equals("Flare") || n.contains("Membrane")
          || n.contains("Reactor") || n.contains("Electrolyzer") || n.contains("Ejector") || n.contains("Adsorber")
          || n.equals("Manifold") || n.contains("Package") || n.contains("Centrifuge")) {
        return Category.PACKAGE;
      }
      if (n.equals("Tank")) {
        return Category.TANK;
      }
      if (n.equals("Separator")) {
        return Category.VESSEL;
      }
      if (n.contains("AirCooler")) {
        return Category.AIR_COOLER;
      }
      if (n.contains("Furnace") || n.contains("FiredHeater")) {
        return Category.FIRED_HEATER;
      }
      if (n.contains("HeatExchanger") || n.equals("Heater") || n.equals("Cooler")) {
        return Category.HEAT_EXCHANGER;
      }
      if (n.contains("Expander") || n.contains("Turbine")) {
        return Category.EXPANDER;
      }
      if (n.equals("Compressor")) {
        return Category.COMPRESSOR;
      }
      if (n.equals("Pump")) {
        return Category.PUMP;
      }
    }
    return Category.EXCLUDED;
  }

  /**
   * Returns the tag letter code of a valve.
   *
   * @param neqsimClass valve class
   * @param name valve name
   * @return letter code
   */
  private static String valveCode(String neqsimClass, String name) {
    String n = neqsimClass.toLowerCase(Locale.ROOT);
    String lower = name.toLowerCase(Locale.ROOT);
    if (n.contains("esd")) {
      return "ESDV";
    }
    if (n.contains("blowdown")) {
      return "BDV";
    }
    if (n.contains("safety") || n.contains("relief") || n.contains("rupture")) {
      return n.contains("rupture") ? "PSE" : "PSV";
    }
    if (n.contains("hipps")) {
      return "HIPPS";
    }
    if (n.contains("check")) {
      return "NRV";
    }
    if (lower.contains("choke") || n.contains("choke")) {
      return "HCV";
    }
    return "CV";
  }

  // ------------------------------------------------------------------------------------------ item data

  /**
   * Identifies contracts carrying a limited equipment boundary or an explicit vendor package reference.
   *
   * @param unit model item
   * @return special design or null for the ordinary equipment workflow
   */
  private MechanicalDesign scopedPackageDesign(ProcessEquipmentInterface unit) {
    try {
      MechanicalDesign design = unit.getMechanicalDesign();
      return design instanceof VendorModuleMechanicalDesign || design instanceof PartialEquipmentDesign ? design : null;
    } catch (RuntimeException ex) {
      logger.debug("Package scope unavailable for {}", unit.getName(), ex);
      return null;
    }
  }

  /**
   * Retains the actual size basis for partial designs and reference-sized banks without inventing a package price.
   *
   * @param unit equipment operation
   * @param design partial equipment result or explicit vendor reference
   * @param item register row
   */
  private void describeScopedPackage(ProcessEquipmentInterface unit, MechanicalDesign design, EquipmentListItem item) {
    List<StreamInterface> inlets = safe(unit, true);
    List<StreamInterface> streams = new ArrayList<StreamInterface>(inlets);
    streams.addAll(safe(unit, false));
    if (!streams.isEmpty()) {
      describeConditions(item, streams, inlets);
    }
    item.equipmentType = splitCamel(item.neqsimClass);
    item.costBasis = "Vendor quote";
    if (design instanceof PartialEquipmentDesign) {
      PartialEquipmentDesign partial = (PartialEquipmentDesign) design;
      item.designCode = "Process sizing";
      item.holds.add(partial.getScopeDescription());
      design.calcDesign();
      item.size = partial.getSizeDescription();
      return;
    }
    VendorModuleMechanicalDesign modules = (VendorModuleMechanicalDesign) design;
    item.designCode = "Project package reference";
    item.holds.add("Complete package price requires a project quote");
    item.remarks.add("Package reference: " + modules.getRatingReference());
    modules.calcDesign();
    item.size = modules.getSizeDescription();
    item.operating = modules.getDutyPackages();
    item.installed = modules.getInstalledPackages();
    item.dryWeightTonnes = modules.getPackageDryMassKg() / 1000.0;
    item.sparing = String.format(Locale.ROOT, "%d duty + %d standby", item.operating, item.installed - item.operating);
    item.keyData = String.format(Locale.ROOT, "Installed bank %.3f t dry; reported row weight per package",
        modules.getWeightTotal() / 1000.0);
  }

  /**
   * Sets the operating envelope, design conditions and materials on an equipment item.
   *
   * @param item physical equipment item
   * @param all streams defining the pressure and temperature envelope
   * @param inlets streams across one boundary used for the total mass throughput
   * @return whether solved process conditions exist
   */
  private boolean describeConditions(EquipmentListItem item, List<StreamInterface> all, List<StreamInterface> inlets) {
    double pMax = 0;
    double pMin = Double.MAX_VALUE;
    double tMax = -Double.MAX_VALUE;
    double tMin = Double.MAX_VALUE;
    double flow = 0;
    boolean gas = false;
    boolean oil = false;
    boolean water = false;
    double pCo2 = 0;
    double pH2s = 0;
    for (StreamInterface s : all) {
      double p = s.getPressure("bara");
      double t = s.getTemperature("C");
      if (!Double.isNaN(p) && p > 0) {
        pMax = Math.max(pMax, p);
        pMin = Math.min(pMin, p);
      }
      if (!Double.isNaN(t) && t > -273.0) {
        tMax = Math.max(tMax, t);
        tMin = Math.min(tMin, t);
      }
      SystemInterface fluid = s.getFluid();
      if (fluid == null) {
        continue;
      }
      gas |= fluid.hasPhaseType("gas");
      oil |= fluid.hasPhaseType("oil");
      water |= fluid.hasPhaseType("aqueous");
      pCo2 = Math.max(pCo2, partialPressure(fluid, "CO2", p));
      pH2s = Math.max(pH2s, partialPressure(fluid, "H2S", p));
    }
    for (StreamInterface s : inlets) {
      double f = s.getFlowRate("kg/hr");
      if (!Double.isNaN(f)) {
        flow += f;
      }
    }
    if (pMax <= 0) {
      item.holds.add("No process conditions (unit not solved)");
      return false;
    }
    item.massFlowKgPerHour = flow;
    item.operatingPressureBarg = pMax - ATM;
    item.minOperatingPressureBara = pMin;
    item.operatingTemperatureMaxC = tMax;
    item.operatingTemperatureMinC = tMin;
    List<String> phases = new ArrayList<String>();
    if (gas) {
      phases.add("gas");
    }
    if (oil) {
      phases.add(water || gas ? "oil/condensate" : "hydrocarbon liquid");
    }
    if (water) {
      phases.add("water");
    }
    item.fluid = phases.isEmpty() ? "" : capitalize(join(phases, ", "));

    designConditions(item);
    boolean rotating = item.category == Category.COMPRESSOR || item.category == Category.PUMP
        || item.category == Category.EXPANDER;
    if (rotating && !materialOverrides.containsKey(item.name)) {
      item.material = "CS casing (API class TBC)";
      item.corrosionAllowanceMm = water ? 3.0 : 1.0;
      if (water && pCo2 > co2PartialPressureLimitBara) {
        item.remarks.add(String.format(Locale.ROOT, "Wet CO2 (pCO2 %.2f bara): stainless wetted parts", pCo2));
      }
    } else {
      selectMaterial(item, water, pCo2, pH2s);
    }
    item.insulation = tMax >= 60 ? "PP" : tMin < 0 ? "CC" : "";

    return true;
  }

  /**
   * Sizes an explicitly grouped tower from the hydraulic load at every declared stage.
   *
   * @param tower physical scope and assumed internals
   * @param stages resolved stages in bottom-to-top order
   * @param item packed column item
   */
  private void describePackedColumn(PackedColumnSpecification tower, List<Separator> stages, EquipmentListItem item) {
    List<StreamInterface> streams = new ArrayList<StreamInterface>();
    for (Separator stage : stages) {
      streams.addAll(safe(stage, true));
      streams.addAll(safe(stage, false));
    }
    List<StreamInterface> products = new ArrayList<StreamInterface>();
    products.add(stages.get(0).getLiquidOutStream());
    products.add(stages.get(stages.size() - 1).getGasOutStream());
    if (!describeConditions(item, streams, products)) {
      return;
    }
    AbsorberMechanicalDesign design = AbsorberMechanicalDesign.forEquilibriumStages(stages);
    design.configurePacking(tower.packingPreset, tower.hetpM, tower.designFloodFraction, tower.endAllowanceM);
    design.setDesignFlowFactor(tower.designFlowFactor);
    design.setMinimumDesignPressureBarg(item.designPressureBarg);
    design.setCorrosionAllowance(item.corrosionAllowanceMm);
    design.setShellMaterialBasis(allowableStressMpa, jointEfficiency);
    design.calcDesign();
    item.packedColumnDesign.put("stagesBottomToTop", tower.stages);
    item.packedColumnDesign.put("hetp_m", tower.hetpM);
    item.packedColumnDesign.put("targetFloodFraction", tower.designFloodFraction);
    item.packedColumnDesign.put("endAllowance_m", tower.endAllowanceM);
    item.packedColumnDesign.put("designFlowFactor", tower.designFlowFactor);
    item.remarks.add("Equilibrium stages, bottom to top: " + join(tower.stages, ", "));
    item.remarks.add(String.format(Locale.ROOT,
        "Design basis: HETP %.3f m/stage; %.1f%% flood; %.2f m combined end " + "allowance; flow factor %.3f.",
        tower.hetpM, tower.designFloodFraction * 100, tower.endAllowanceM, tower.designFlowFactor));
    packedColumn(design, item);
    finalizeEstimate(design, item);
  }

  /**
   * Fills an item from the simulation, the design rules, the mechanical design and the cost estimate.
   *
   * @param unit unit operation
   * @param item item to fill
   */
  private void describe(ProcessEquipmentInterface unit, EquipmentListItem item) {
    List<StreamInterface> inlets = safe(unit, true);
    List<StreamInterface> outlets = safe(unit, false);
    List<StreamInterface> all = new ArrayList<StreamInterface>(inlets);
    all.addAll(outlets);
    if (!describeConditions(item, all, inlets)) {
      return;
    }
    double pMax = item.operatingPressureBarg + ATM;
    double tMax = item.operatingTemperatureMaxC;
    MechanicalDesign design = null;
    Separator separator = unit instanceof Separator ? (Separator) unit : null;
    double modelledDiameter = separator == null ? Double.NaN : separator.getInternalDiameter();
    double modelledLength = separator == null ? Double.NaN : separator.getSeparatorLength();
    boolean diameterSpecified = separator != null && separator.isInternalDiameterSpecified();
    boolean lengthSpecified = separator != null && separator.isSeparatorLengthSpecified();
    double modelledLevelFraction = separator == null ? Double.NaN : separator.getDesignLiquidLevelFraction();
    sizedVessel[0] = Double.NaN;
    sizedVessel[1] = Double.NaN;
    try {
      if (unit instanceof Expander) {
        design = ((Expander) unit).getExpanderMechanicalDesign();
      } else {
        unit.initMechanicalDesign();
        design = unit.getMechanicalDesign();
      }
      if (design != null) {
        design.setMaxOperationPressure(pMax);
        design.setMaxOperationTemperature(tMax + 273.15);
        if (design instanceof HeatExchangerMechanicalDesign && (item.designPressureBarg > plateExchangerMaxPressureBarg
            || item.designTemperatureMaxC > plateExchangerMaxTemperatureC)) {
          ((HeatExchangerMechanicalDesign) design).setManualSelection(HeatExchangerType.SHELL_AND_TUBE);
          item.remarks.add(String.format(Locale.ROOT, "Shell and tube: gasketed plate limited to %.0f barg / %.0f C",
              plateExchangerMaxPressureBarg, plateExchangerMaxTemperatureC));
        }
        if (designFlowFactor > 1.0 && design instanceof SeparatorMechanicalDesign) {
          ((SeparatorMechanicalDesign) design).setVolumeSafetyFactor(designFlowFactor);
        }
        if (design instanceof AbsorberMechanicalDesign) {
          AbsorberMechanicalDesign absorber = (AbsorberMechanicalDesign) design;
          absorber.setMinimumDesignPressureBarg(item.designPressureBarg);
          absorber.setCorrosionAllowance(item.corrosionAllowanceMm);
          absorber.setShellMaterialBasis(allowableStressMpa, jointEfficiency);
        }
        design.calcDesign();
        if (design instanceof SeparatorMechanicalDesign
            && "vertical".equalsIgnoreCase(String.valueOf(separator == null ? "" : separator.getOrientation()))) {
          SeparatorMechanicalDesign smd = (SeparatorMechanicalDesign) design;
          if (smd.isSizedAsScrubber()) {
            item.remarks
                .add(String.format(Locale.ROOT,
                    "Gas scrubber: K %.3f m/s, %s; height from TR1965 / NORSOK "
                        + "P-002 9.3 levels and internal distances",
                    smd.getGasLoadFactor(), smd.getScrubberInternals()));
          }
        }
      }
    } catch (RuntimeException ex) {
      item.holds.add("Mechanical design failed: " + ex.getMessage());
      design = null;
    } finally {
      if (separator != null) {
        // The separator keeps its geometry in its mechanical design, which the sizing overwrites: keep the sized
        // values for the list and give the process model back its own geometry (no side effect of the list).
        sizedVessel[0] = separator.getInternalDiameter();
        sizedVessel[1] = separator.getSeparatorLength();
        if (modelledDiameter > 0) {
          separator.setInternalDiameter(modelledDiameter);
        }
        if (modelledLength > 0) {
          separator.setSeparatorLength(modelledLength);
        }
        separator.setGeometrySpecified(diameterSpecified, lengthSpecified);
        if (!Double.isNaN(modelledLevelFraction)) {
          separator.setDesignLiquidLevelFraction(modelledLevelFraction);
        }
      }
    }
    modelledVessel[0] = modelledDiameter;
    modelledVessel[1] = modelledLength;

    switch (item.category) {
    case VESSEL:
    case TANK:
      vessel(unit, design, item, outlets);
      break;
    case COLUMN:
      column(unit, design, item);
      break;
    case HEAT_EXCHANGER:
    case AIR_COOLER:
    case FIRED_HEATER:
      exchanger(unit, design, item, inlets, outlets);
      break;
    case COMPRESSOR:
    case EXPANDER:
      compressor(unit, design, item, inlets, outlets);
      break;
    case PUMP:
      pump(unit, design, item, inlets, outlets);
      break;
    case VALVE:
      valve(unit, design, item);
      break;
    default:
      packageUnit(unit, design, item);
      break;
    }
    finalizeEstimate(design, item);
    if (design != null) {
      item.moduleLengthM = design.getModuleLength();
      item.moduleWidthM = design.getModuleWidth();
      item.moduleHeightM = design.getModuleHeight();
      if (item.category == Category.HEAT_EXCHANGER && item.moduleWidthM > 0 && item.moduleHeightM > 0
          && design.getInnerDiameter() > Math.min(item.moduleWidthM, item.moduleHeightM)) {
        item.holds.add("Check exchanger shell diameter against module width and height");
        item.reviewGeometry = true;
      }
    }
    if (item.innerDiameterMm > 0 && item.wallThicknessMm > 0.1 * item.innerDiameterMm) {
      item.holds.add("Wall exceeds 10% of bore. Verify units and thickness basis");
      item.reviewGeometry = true;
    }
  }

  /**
   * Applies the project spare policy and cost methodology once to a physical item.
   *
   * @param design sized mechanical equipment
   * @param item equipment register item
   */
  private void finalizeEstimate(MechanicalDesign design, EquipmentListItem item) {
    int spare = spares.containsKey(item.category) ? spares.get(item.category) : 0;
    item.installed = item.operating + spare;
    item.sparing = spare == 0 ? item.operating + " x 100%" : item.installed + " x 100%";
    if (item.operating > 1 && spare == 0) {
      item.sparing = item.operating + " x " + Math.round(100.0 / item.operating) + "%";
    }
    cost(design, item);
  }

  /**
   * Applies the design pressure and temperature rules to an item.
   *
   * @param item item with operating conditions
   */
  private void designConditions(EquipmentListItem item) {
    double mop = Math.max(0, item.operatingPressureBarg);
    boolean casing = item.category == Category.COMPRESSOR || item.category == Category.PUMP;
    double dp;
    if (designPressureRule == DesignPressureRule.NORSOK_P002) {
      if (casing && !Double.isNaN(item.minOperatingPressureBara)) {
        // NORSOK P-002 5.2.1: shut-in pressure = max suction + 1.3 x head (compressor) / 1.25 x dP (pump)
        double suctionBarg = Math.max(0, item.minOperatingPressureBara - ATM);
        double factor = item.category == Category.COMPRESSOR ? 1.3 : 1.25;
        double shutIn = suctionBarg + factor * Math.max(0, mop - suctionBarg);
        item.remarks.add(String.format(Locale.ROOT,
            "Shut-in pressure %.1f barg = suction %.1f + %.2f x rise (NORSOK P-002 5.2.1; confirm with vendor curve)",
            shutIn, suctionBarg, factor));
        mop = shutIn;
      }
      dp = norsokDesignPressureBarg(mop);
    } else {
      dp = Math.max(mop * (1.0 + designPressureMarginFraction), mop + designPressureMinimumMarginBar);
      if (item.category != Category.TANK) {
        dp = Math.max(dp, minimumDesignPressureBarg);
      }
    }
    item.designPressureBarg = Math.ceil(dp * 2.0) / 2.0;
    if (item.category == Category.TANK && item.operatingPressureBarg < 0.2) {
      item.designPressureBarg = Double.NaN;
      item.designPressureMin = "ATM";
    } else if (item.minOperatingPressureBara < 0.95 * ATM) {
      item.designPressureMin = "FV";
    }
    item.designTemperatureMaxC = Math.ceil((item.operatingTemperatureMaxC + designTemperatureMarginC) / 5.0) * 5.0;
    double mdmt = Math.min(item.operatingTemperatureMinC - 5.0, minimumAmbientTemperatureC);
    item.designTemperatureMinC = Math.floor(mdmt / 5.0) * 5.0;
    if (item.category == Category.COMPRESSOR || item.category == Category.PUMP) {
      item.holds.add(designPressureRule == DesignPressureRule.NORSOK_P002
          ? "Casing design pressure from NORSOK shut-in estimate: confirm against vendor curve and trip settings"
          : "Casing design pressure from settle-out/shut-off pressure to be confirmed");
    }
  }

  /**
   * Returns the design pressure of NORSOK P-002:2023 clause 5.2.1 Table 1 for a maximum operating pressure: up to 35
   * barg +3.5 bar; 35 to 70 barg +10 %; 70 to 200 barg +8.5 % but at least 7 and at most 10 bar; above 200 barg +5 %.
   *
   * @param mopBarg maximum operating pressure in barg
   * @return design pressure in barg (not rounded)
   */
  public static double norsokDesignPressureBarg(double mopBarg) {
    double mop = Math.max(0, mopBarg);
    if (mop <= 35.0) {
      return mop + 3.5;
    }
    if (mop <= 70.0) {
      return mop * 1.10;
    }
    if (mop <= 200.0) {
      return mop + Math.min(10.0, Math.max(7.0, 0.085 * mop));
    }
    return mop * 1.05;
  }

  /**
   * Screening material selection from the minimum design temperature, free water, CO2 and H2S.
   *
   * @param item item with design conditions
   * @param water free water present
   * @param pCo2 CO2 partial pressure in bara
   * @param pH2s H2S partial pressure in bara
   */
  private void selectMaterial(EquipmentListItem item, boolean water, double pCo2, double pH2s) {
    if (materialOverrides.containsKey(item.name)) {
      item.material = materialOverrides.get(item.name);
      item.corrosionAllowanceMm = isCarbonSteel(item.material) ? (water ? 3.0 : 1.0) : 0.0;
      return;
    }
    double mdmt = item.designTemperatureMinC;
    if (mdmt < -46) {
      item.material = "SS316L";
      item.corrosionAllowanceMm = 0;
      item.remarks.add("Low temperature: austenitic stainless steel");
    } else if (water && pCo2 > co2PartialPressureLimitBara) {
      item.material = "22Cr duplex";
      item.corrosionAllowanceMm = 0;
      item.remarks.add(String.format(Locale.ROOT, "Wet CO2 service (pCO2 %.2f bara)", pCo2));
    } else if (mdmt < -29) {
      item.material = "LTCS";
      item.corrosionAllowanceMm = water ? 3.0 : 1.0;
    } else {
      item.material = "CS";
      item.corrosionAllowanceMm = water ? 3.0 : 1.0;
    }
    if (water && pH2s > h2sPartialPressureLimitBara) {
      item.remarks.add("Sour service to ISO 15156 / NACE MR0175");
    }
  }

  /**
   * Returns whether a material is a carbon steel grade.
   *
   * @param material material text
   * @return true for carbon and low-temperature carbon steel
   */
  private static boolean isCarbonSteel(String material) {
    String m = material.toLowerCase(Locale.ROOT);
    return m.equals("cs") || m.equals("ltcs") || m.contains("carbon");
  }

  /**
   * Fills a pressure vessel or tank.
   *
   * @param unit unit
   * @param design mechanical design or null
   * @param item item
   * @param outlets outlet streams
   */
  private void vessel(ProcessEquipmentInterface unit, MechanicalDesign design, EquipmentListItem item,
      List<StreamInterface> outlets) {
    item.designCode = item.category == Category.TANK ? "API 650" : vesselDesignCode;
    double id = design == null ? 0 : design.getInnerDiameter();
    double length = design == null ? 0 : design.getTantanLength();
    String orientation = "";
    boolean modelledSize = false;
    if (unit instanceof Separator) {
      Separator separator = (Separator) unit;
      double md = modelledVessel[0];
      double ml = modelledVessel[1];
      double sd = sizedVessel[0];
      double sl = sizedVessel[1];
      boolean dSet = md > 0 && Math.abs(md - 1.0) > 1e-9;
      boolean lSet = ml > 0 && Math.abs(ml - 5.0) > 1e-9;
      boolean useD = vesselSizeBasis == VesselSizeBasis.MODELLED ? md > 0
          : vesselSizeBasis == VesselSizeBasis.AUTO && dSet;
      boolean useL = vesselSizeBasis == VesselSizeBasis.MODELLED ? ml > 0
          : vesselSizeBasis == VesselSizeBasis.AUTO && lSet;
      modelledSize = useD || useL;
      id = useD ? md : sd > 0 ? sd : id;
      length = useL ? ml : sl > 0 ? sl : length;
      if (useD && useL) {
        if (sd > 0 && sl > 0) {
          item.remarks.add(String.format(Locale.ROOT,
              "Size as modelled (set on the unit); NeqSim sizing would give ID %.0f x %.0f T/T mm", sd * 1000.0,
              sl * 1000.0));
        }
      } else if (modelledSize) {
        item.remarks.add((useD ? "ID as modelled, T/T from NeqSim sizing" : "T/T as modelled, ID from NeqSim sizing")
            + ": set both on the unit for an as-built size");
      } else if (sd > 0 && sl > 0) {
        item.remarks.add("Size from NeqSim sizing (gas load factor and liquid hold-up), not an as-built size");
      }
      if (id <= 0) {
        id = separator.getInternalDiameter();
      }
      if (length <= 0) {
        length = separator.getSeparatorLength();
      }
      orientation = separator.getOrientation() == null ? "" : separator.getOrientation();
    }
    boolean horizontal = orientation.toLowerCase(Locale.ROOT).startsWith("hor");
    item.orientation = orientation.isEmpty() ? "" : horizontal ? "Horizontal" : "Vertical";
    String lowerName = item.name.toLowerCase(Locale.ROOT);
    String kind = item.category == Category.TANK ? "Storage tank"
        : item.neqsimClass.contains("ThreePhase") ? "Three-phase separator"
            : lowerName.contains("scrubber") || lowerName.contains("knock") ? "Scrubber / knock-out drum"
                : "Separator / drum";
    String orientationText = item.orientation.isEmpty() ? "" : item.orientation.toLowerCase(Locale.ROOT) + ", ";
    item.equipmentType = "Pressure vessel, " + orientationText + kind.toLowerCase(Locale.ROOT);
    if (item.category == Category.TANK) {
      item.equipmentType = "Storage tank";
      if (unit instanceof Tank && ((Tank) unit).getVolume() > 0) {
        item.volumeM3 = ((Tank) unit).getVolume();
      }
    }
    if (id > 0 && length > 0) {
      item.innerDiameterMm = Math.round(id * 1000.0 / 50.0) * 50.0;
      item.lengthMm = Math.round(length * 1000.0 / 50.0) * 50.0;
      item.size = String.format(Locale.ROOT, "ID %,.0f x %,.0f T/T", item.innerDiameterMm, item.lengthMm);
      if (Double.isNaN(item.volumeM3)) {
        item.volumeM3 = Math.PI / 4.0 * id * id * length + 2.0 * Math.PI * id * id * id / 24.0;
      }
    } else {
      item.holds.add("Vessel size not available from mechanical design");
    }
    if (modelledSize) {
      item.wallThicknessMm = codeWallThicknessMm(item);
    } else if (design != null && design.getWallThickness() > 0 && design.getWallThickness() < 1.0) {
      item.wallThicknessMm = design.getWallThickness() * 1000.0;
    }
    item.capacity = Double.isNaN(item.volumeM3) ? "" : String.format(Locale.ROOT, "%.1f m3", item.volumeM3);
    List<String> data = new ArrayList<String>();
    double liquidDensity = 0;
    for (StreamInterface s : outlets) {
      SystemInterface f = s.getFluid();
      if (f == null) {
        continue;
      }
      if (f.hasPhaseType("gas") && !f.hasPhaseType("oil") && !f.hasPhaseType("aqueous")) {
        data.add(String.format(Locale.ROOT, "gas %.2f MSm3/d", s.getFlowRate("MSm3/day")));
      } else {
        double q = s.getFlowRate("m3/hr");
        if (q > 0.01) {
          data.add(String.format(Locale.ROOT, "liquid %.0f m3/h", q));
        }
        liquidDensity = Math.max(liquidDensity, s.getFluid().getDensity("kg/m3"));
      }
    }
    item.keyData = join(data, "; ");
    double fraction = item.category == Category.TANK ? tankLiquidFraction
        : horizontal ? horizontalVesselLiquidFraction : verticalVesselLiquidFraction;
    weights(design, item, liquidDensity, fraction);
    if (modelledSize) {
      double check = shellAndHeadsWeight(item);
      if (!Double.isNaN(check) && check > 0) {
        item.dryWeightTonnes = check / 1000.0;
        if (!Double.isNaN(item.volumeM3)) {
          item.operatingWeightTonnes = item.dryWeightTonnes + item.volumeM3 * fraction * liquidDensity / 1000.0;
          item.testWeightTonnes = item.dryWeightTonnes + item.volumeM3;
        }
        item.remarks.add(
            "Dry weight at the modelled size: shell and heads to ASME VIII-1 UG-27 + 10% internals and " + "nozzles");
      }
      item.holds.add("Purchased cost from the NeqSim-sized vessel: re-estimate at the modelled size");
    }
  }

  /**
   * Fills a packed tower from the actual hydraulic and mechanical design, using the same shell for weight and cost.
   *
   * @param design calculated absorber design
   * @param item equipment-list item
   */
  private void packedColumn(AbsorberMechanicalDesign design, EquipmentListItem item) {
    item.designCode = vesselDesignCode;
    item.orientation = "Vertical";
    item.equipmentType = "Column, packed absorber";
    item.innerDiameterMm = design.getInnerDiameter() * 1000.0;
    item.lengthMm = design.getTantanLength() * 1000.0;
    item.wallThicknessMm = design.getWallThickness() * 1000.0;
    item.volumeM3 = Math.PI * Math.pow(design.getInnerDiameter(), 2) / 4.0 * design.getTantanLength();
    item.size = String.format(Locale.ROOT, "ID %,.0f x %,.0f T/T", item.innerDiameterMm, item.lengthMm);
    item.capacity = String.format(Locale.ROOT, "%.1f%% flood at governing stage %s", design.getFloodingPercent(),
        design.getGoverningStage());
    item.keyData = String.format(Locale.ROOT, "%s; packed bed %.2f m; estimated bed pressure drop %.0f Pa",
        design.getPackingPreset(), design.getPackingHeight(), design.getPackedBedPressureDropPa());
    item.packedColumnDesign.put("packing", design.getPackingPreset());
    item.packedColumnDesign.put("packedHeight_m", design.getPackingHeight());
    item.packedColumnDesign.put("governingStage", design.getGoverningStage());
    item.packedColumnDesign.put("flood_pct", design.getFloodingPercent());
    item.packedColumnDesign.put("bedPressureDrop_Pa", design.getPackedBedPressureDropPa());
    item.packedColumnDesign.put("adequateWetting", design.isWettingAdequate());
    item.packedColumnDesign.put("shellDesignPressure_barg", design.getMaxDesignPressure("barg"));
    item.holds.add("Confirm internals, HETP, hydraulic turndown and distributor design with the packing vendor");
    if (!design.isWettingAdequate()) {
      item.holds.add("Below the packing minimum wetting rate; review liquid distribution");
    }
    weights(design, item, 1000.0, columnLiquidFraction);
    item.shellWeightKg = design.getWeigthVesselShell();
    item.remarks.add("Dry weight includes shell, heads, metal packing and the design support allowance");
    item.wallThicknessMm = design.getWallThickness() * 1000.0;
  }

  /**
   * Fills a column.
   *
   * @param unit unit
   * @param design mechanical design or null
   * @param item item
   */
  private void column(ProcessEquipmentInterface unit, MechanicalDesign design, EquipmentListItem item) {
    item.designCode = vesselDesignCode;
    item.orientation = "Vertical";
    if (design instanceof AbsorberMechanicalDesign) {
      packedColumn((AbsorberMechanicalDesign) design, item);
      return;
    }
    if (unit instanceof SimpleAbsorber || unit instanceof SimpleAmineRegenerator
        || unit instanceof RateBasedPackedColumn) {
      item.equipmentType = "Column, packed absorber";
      item.holds.add("Provide solved internal phase loads and the packing basis for hydraulic and mechanical sizing");
      return;
    }
    double id = design == null ? 0 : design.getInnerDiameter();
    int trays = 0;
    double reboiler = Double.NaN;
    double condenser = Double.NaN;
    if (unit instanceof DistillationColumn) {
      DistillationColumn column = (DistillationColumn) unit;
      trays = column.getNumberOfTrays();
      if (id <= 0) {
        id = column.getInternalDiameter();
      }
      try {
        if (column.getReboiler() != null) {
          reboiler = Math.abs(column.getReboiler().getDuty()) / 1000.0;
        }
        if (column.getCondenser() != null) {
          condenser = Math.abs(column.getCondenser().getDuty()) / 1000.0;
        }
      } catch (RuntimeException ex) {
        logger.debug("column duties", ex);
      }
    }
    item.equipmentType = "Column, trayed";
    int actualTrays = trays;
    if (design instanceof DistillationColumnMechanicalDesign) {
      DistillationColumnMechanicalDesign dc = (DistillationColumnMechanicalDesign) design;
      item.wallThicknessMm = dc.getColumnWallThickness();
      if (dc.getColumnDiameter() <= 0.5) {
        item.holds.add("Minimum column diameter. Verify vapour traffic and flooding basis");
        item.reviewGeometry = true;
      }
      if (dc.getActualTrays() > 0) {
        actualTrays = dc.getActualTrays();
      }
      if (id <= 0 && dc.getColumnDiameter() > 0) {
        id = dc.getColumnDiameter();
      }
    }
    columnUtilities.put(item, new double[] {reboiler, condenser});
    double height = design == null ? 0 : design.getTantanLength();
    if (height <= 0 && design instanceof DistillationColumnMechanicalDesign) {
      height = ((DistillationColumnMechanicalDesign) design).getColumnHeight();
    }
    if (height <= 0 && actualTrays > 0) {
      height = actualTrays * traySpacingM + columnEndAllowanceM;
      item.remarks.add(String.format(Locale.ROOT, "Height from %d trays x %.2f m + %.1f m", actualTrays, traySpacingM,
          columnEndAllowanceM));
    }
    if (id > 0 && height > 0) {
      item.innerDiameterMm = Math.round(id * 1000.0 / 50.0) * 50.0;
      item.lengthMm = Math.round(height * 1000.0 / 50.0) * 50.0;
      item.size = String.format(Locale.ROOT, "ID %,.0f x %,.0f T/T", item.innerDiameterMm, item.lengthMm);
      item.volumeM3 = Math.PI / 4.0 * id * id * height;
    } else {
      item.holds.add("Column size not available");
    }
    item.capacity = actualTrays > 0 ? actualTrays + " trays" : "";
    item.trays = actualTrays;
    List<String> data = new ArrayList<String>();
    if (trays > 0) {
      data.add(actualTrays != trays ? trays + " theoretical / " + actualTrays + " actual trays"
          : trays + " theoretical trays");
    }
    if (!Double.isNaN(reboiler) && reboiler > 0) {
      data.add(String.format(Locale.ROOT, "reboiler %.0f kW", reboiler));
    }
    if (!Double.isNaN(condenser) && condenser > 0) {
      data.add(String.format(Locale.ROOT, "condenser %.0f kW", condenser));
    }
    item.keyData = join(data, "; ");
    item.remarks.add(actualTrays != trays ? "Actual trays from the NeqSim tray efficiency; internals vendor to confirm"
        : "Theoretical trays; tray efficiency and internals to be applied");
    item.remarks.add("Reboiler and condenser listed as separate exchangers; column cost is shell and trays only");
    weights(design, item, 600.0, columnLiquidFraction);
  }

  /**
   * Fills a heat exchanger, heater or cooler.
   *
   * @param unit unit
   * @param design mechanical design or null
   * @param item item
   * @param inlets inlet streams
   * @param outlets outlet streams
   */
  private void exchanger(ProcessEquipmentInterface unit, MechanicalDesign design, EquipmentListItem item,
      List<StreamInterface> inlets, List<StreamInterface> outlets) {
    double duty = Double.NaN;
    if (unit instanceof Heater) {
      duty = ((Heater) unit).getDuty();
    } else if (unit instanceof HeatExchanger) {
      duty = ((HeatExchanger) unit).getDuty();
    }
    item.dutyKw = Double.isNaN(duty) ? Double.NaN : Math.abs(duty) / 1000.0 * designFlowFactor;
    String service = unit instanceof HeatExchanger ? "process/process exchanger"
        : !Double.isNaN(duty) && duty < 0 ? "cooler" : "heater";
    String type = "shell and tube";
    String tema = "";
    double u = Double.NaN;
    double lmtd = Double.NaN;
    if (design instanceof HeatExchangerMechanicalDesign) {
      HeatExchangerMechanicalDesign hx = (HeatExchangerMechanicalDesign) design;
      HeatExchangerSizingResult result = hx.getSelectedSizingResult();
      if (result != null && result.getRequiredArea() > 0) {
        item.areaM2 = result.getRequiredArea() * designFlowFactor;
        if (result.getType() != null) {
          type = result.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        }
      }
      u = hx.getUsedOverallHeatTransferCoefficient();
      lmtd = hx.getLogMeanTemperatureDifference();
      tema = hx.getTemaDesignation() == null ? "" : hx.getTemaDesignation();
    }
    item.equipmentType = "Heat exchanger, " + type + " (" + service + ")";
    item.designCode = type.contains("air") ? "API 661"
        : type.contains("plate") ? "ASME VIII Div. 1 (vendor)"
            : "ASME VIII Div. 1 / TEMA " + (tema.length() >= 3 ? "R, type " + tema : "R");
    if (Double.isNaN(item.areaM2)) {
      item.holds.add("Heat transfer area not sized");
    }
    item.capacity = Double.isNaN(item.areaM2) ? ""
        : String.format(Locale.ROOT, item.areaM2 < 10.0 ? "%.2f m2" : "%.0f m2", item.areaM2);
    List<String> data = new ArrayList<String>();
    if (!Double.isNaN(item.dutyKw)) {
      data.add(String.format(Locale.ROOT, "duty %.0f kW", item.dutyKw));
    }
    if (!Double.isNaN(u) && u > 0) {
      data.add(String.format(Locale.ROOT, "U %.0f W/m2K", u));
    }
    if (!Double.isNaN(lmtd) && lmtd > 0) {
      data.add(String.format(Locale.ROOT, "LMTD %.1f K", lmtd));
    }
    if (inlets.size() == 1 && outlets.size() == 1) {
      data.add(String.format(Locale.ROOT, "%.0f -> %.0f C", inlets.get(0).getTemperature("C"),
          outlets.get(0).getTemperature("C")));
      if (unit instanceof Heater && (!((Heater) unit).getUtilitySpecification().hasSupplyTemperature()
          || !((Heater) unit).getUtilitySpecification().hasOverallHeatTransferCoefficient())) {
        item.remarks.add("Utility side (cooling/heating medium) not fully specified");
        item.holds.add("Confirm utility temperatures and heat transfer coefficient before adopting area");
      }
    }
    item.keyData = join(data, "; ");
    item.size = Double.isNaN(item.areaM2) ? ""
        : String.format(Locale.ROOT, item.areaM2 < 10.0 ? "%.2f m2" : "%.0f m2", item.areaM2);
    weights(design, item, 0, 0);
    if (type.contains("shell") && !Double.isNaN(item.areaM2) && !Double.isNaN(item.dryWeightTonnes)) {
      double typical = item.areaM2 * shellAndTubeKgPerM2 / 1000.0;
      if (item.dryWeightTonnes < 0.5 * typical) {
        item.remarks.add(String.format(Locale.ROOT,
            "Weight check: NeqSim design %.1f t vs %.1f t at %.0f kg/m2 " + "(typical shell and tube)",
            item.dryWeightTonnes, typical, shellAndTubeKgPerM2));
      }
    }
  }

  /**
   * Fills a compressor or expander.
   *
   * @param unit unit
   * @param design mechanical design or null
   * @param item item
   * @param inlets inlet streams
   * @param outlets outlet streams
   */
  private void compressor(ProcessEquipmentInterface unit, MechanicalDesign design, EquipmentListItem item,
      List<StreamInterface> inlets, List<StreamInterface> outlets) {
    double power = Double.NaN;
    List<String> data = new ArrayList<String>();
    double flowIn = inlets.isEmpty() ? Double.NaN : inlets.get(0).getFlowRate("m3/hr");
    double pIn = inlets.isEmpty() ? Double.NaN : inlets.get(0).getPressure("bara");
    double pOut = outlets.isEmpty() ? Double.NaN : outlets.get(0).getPressure("bara");
    if (item.category == Category.COMPRESSOR && unit instanceof Compressor) {
      Compressor k = (Compressor) unit;
      if (pIn > 0 && pOut / pIn > 4) {
        item.holds.add("Compressor ratio exceeds 4. Check stage count and intercooling");
        item.reviewGeometry = true;
      }
      if (!outlets.isEmpty() && outlets.get(0).getTemperature("C") > 180) {
        item.holds.add("Discharge exceeds 180 C screening threshold. Check vendor limits");
        item.reviewGeometry = true;
      }
      power = k.getPower() / 1000.0;
      boolean reciprocating = !Double.isNaN(flowIn) && flowIn < 300.0;
      item.equipmentType = reciprocating ? "Compressor, reciprocating" : "Compressor, centrifugal";
      item.designCode = reciprocating ? "API 618" : "API 617";
      if (reciprocating) {
        item.remarks.add("Reciprocating assumed: inlet flow below 300 Am3/h");
      }
      double eta = k.getPolytropicEfficiency();
      data.add(String.format(Locale.ROOT, "%.0f Am3/h in", flowIn));
      data.add(String.format(Locale.ROOT, "%.1f -> %.1f bara (ratio %.2f)", pIn, pOut, pOut / pIn));
      if (eta > 0 && eta < 1) {
        data.add(String.format(Locale.ROOT, "polytropic eff. %.0f%%", eta * 100));
      }
    } else {
      try {
        Object watts = unit.getClass().getMethod("getPower").invoke(unit);
        power = watts instanceof Double ? (Double) watts / 1000.0 : Double.NaN;
      } catch (ReflectiveOperationException | SecurityException ex) {
        power = Double.NaN;
      }
      item.equipmentType = "Expander / turbine";
      item.designCode = "API 617";
      data.add(String.format(Locale.ROOT, "%.1f -> %.1f bara", pIn, pOut));
    }
    item.powerKw = Double.isNaN(power) ? Double.NaN : Math.abs(power);
    if (item.category == Category.COMPRESSOR && unit instanceof Compressor) {
      CompressorDriver driver = ((Compressor) unit).getDriver();
      if (driver != null) {
        item.compressorDriverType = driver.getDriverType();
        item.driver = item.compressorDriverType.getDisplayName();
        item.driverRatingKw = driver.getRatedPower();
        item.remarks.add("Driver type and nameplate rating from the process model");
        if (item.powerKw > item.driverRatingKw) {
          item.holds.add("Operating shaft duty exceeds the configured driver rating");
        }
      } else if (Double.isFinite(item.powerKw)) {
        boolean turbine = item.powerKw > gasTurbineAboveKw;
        item.compressorDriverType = turbine ? DriverType.GAS_TURBINE : DriverType.ELECTRIC_MOTOR;
        item.driver = turbine ? "Gas turbine" : "Electric motor";
        double rating = item.powerKw * designFlowFactor * 1.10;
        item.driverRatingKw = turbine ? Math.ceil(rating / 100) * 100 : motorRating(rating);
        item.remarks
            .add(
                designFlowFactor > 1.0
                    ? String.format(Locale.ROOT,
                        "Driver rating 110%% of %.2f x shaft power (design flow factor, API 617)", designFlowFactor)
                    : "Driver rating 110% of shaft power (API 617)");
      }
    } else if (design instanceof ExpanderMechanicalDesign) {
      item.driver = ((ExpanderMechanicalDesign) design).getLoadType().name().toLowerCase(Locale.ROOT);
    } else if (item.category == Category.EXPANDER) {
      item.driver = "Generator / brake compressor";
    }
    if (Double.isNaN(item.powerKw) || item.powerKw <= 0) {
      item.holds.add("Shaft power not available");
    }
    item.capacity = Double.isNaN(item.powerKw) ? "" : String.format(Locale.ROOT, "%.0f kW", item.powerKw);
    if (!Double.isNaN(flowIn)) {
      item.size = String.format(Locale.ROOT, "%,.0f Am3/h, ratio %.2f", flowIn, pOut / pIn);
    }
    item.keyData = join(data, "; ");
    weights(design, item, 0, 0);
  }

  /**
   * Fills a pump.
   *
   * @param unit unit
   * @param design mechanical design or null
   * @param item item
   * @param inlets inlet streams
   * @param outlets outlet streams
   */
  private void pump(ProcessEquipmentInterface unit, MechanicalDesign design, EquipmentListItem item,
      List<StreamInterface> inlets, List<StreamInterface> outlets) {
    item.equipmentType = "Pump, centrifugal";
    item.designCode = "API 610";
    double power = ((Pump) unit).getPower() / 1000.0;
    List<String> data = new ArrayList<String>();
    if (!inlets.isEmpty() && !outlets.isEmpty()) {
      StreamInterface in = inlets.get(0);
      double q = in.getFlowRate("m3/hr");
      double rho = in.getFluid().getDensity("kg/m3");
      double dp = outlets.get(0).getPressure("bara") - in.getPressure("bara");
      double head = dp * 1.0e5 / (rho * 9.81);
      data.add(String.format(Locale.ROOT, "%.1f m3/h", q));
      data.add(String.format(Locale.ROOT, "diff. head %.0f m", head));
      item.size = String.format(Locale.ROOT, "%.0f m3/h x %.0f m", q, head);
      item.pumpFlowM3h = q;
      item.pumpHeadM = head;
      data.add(
          String.format(Locale.ROOT, "%.1f -> %.1f bara", in.getPressure("bara"), outlets.get(0).getPressure("bara")));
      if (dp <= 0) {
        item.holds.add("Pump outlet pressure not above inlet pressure - check model");
      }
    }
    if (Double.isNaN(power) || power <= 0) {
      item.holds.add("Shaft power not available");
      item.powerKw = Double.NaN;
    } else {
      item.powerKw = power;
      double factor = power <= 22 ? 1.25 : power <= 55 ? 1.15 : 1.10;
      item.driver = "Electric motor";
      item.driverRatingKw = motorRating(power * designFlowFactor * factor);
      item.remarks.add(String.format(Locale.ROOT, "Driver rating %.0f%% of shaft power (API 610)", factor * 100));
    }
    item.capacity = Double.isNaN(item.powerKw) ? "" : String.format(Locale.ROOT, "%.1f kW", item.powerKw);
    item.keyData = join(data, "; ");
    weights(design, item, 0, 0);
  }

  /**
   * Fills a valve (bulk item).
   *
   * @param unit unit
   * @param design mechanical design or null
   * @param item item
   */
  private void valve(ProcessEquipmentInterface unit, MechanicalDesign design, EquipmentListItem item) {
    String code = valveCode(item.neqsimClass, item.name);
    item.equipmentType = "PSV".equals(code) ? "Pressure safety valve"
        : "ESDV".equals(code) ? "Emergency shutdown valve"
            : "BDV".equals(code) ? "Blowdown valve"
                : "HIPPS".equals(code) ? "HIPPS valve" : "HCV".equals(code) ? "Choke valve" : "Control valve";
    item.designCode = "PSV".equals(code) ? "API 526 / API 520" : "ASME B16.34";
    if (design != null && design.getInnerDiameter() > 0 && design.getInnerDiameter() < 3.0) {
      item.innerDiameterMm = Math.round(design.getInnerDiameter() * 1000.0);
      item.size = String.format(Locale.ROOT, "%.0f mm (est.)", item.innerDiameterMm);
    }
    if (design != null && design.getMaxDesignCv() > 0) {
      item.keyData = String.format(Locale.ROOT, "Cv %.0f", design.getMaxDesignCv());
    }
    if (unit instanceof SafetyValve) {
      safetyValveOrifice((SafetyValve) unit, item);
    }
    weights(design, item, 0, 0);
  }

  /**
   * Replaces the size of a safety valve with the orifice for its relief cases.
   *
   * @param valve safety valve
   * @param item item
   */
  private void safetyValveOrifice(SafetyValve valve, EquipmentListItem item) {
    SafetyValveReliefSizing sizing = SafetyValveReliefSizing.calculate(valve).orElse(null);
    if (sizing == null) {
      return;
    }
    if (!sizing.isSized()) {
      item.holds.add("Relief cases are not sized: " + String.join("; ", sizing.getWarnings()));
      return;
    }
    OverpressureStudyResult study = sizing.getStudy();
    item.size = "API 526 orifice " + study.getRecommendedOrifice()
        + (study.isCapacityAdequate() ? "" : ", several valves needed");
    item.keyData = String.format(Locale.ROOT, "Set %.1f bara, required %.0f mm2 (%s)", valve.getPressureSpec(),
        study.getRequiredAreaM2() * 1.0e6, study.getGoverningScenario().getName());
  }

  /**
   * Fills a package or other equipment.
   *
   * @param unit unit
   * @param design mechanical design or null
   * @param item item
   */
  private void packageUnit(ProcessEquipmentInterface unit, MechanicalDesign design, EquipmentListItem item) {
    String n = item.neqsimClass;
    item.equipmentType = n.equals("Hydrocyclone") ? "Hydrocyclone package"
        : n.equals("Flare") ? "Flare system (tip, " + "stack, ignition)" : splitCamel(n) + " package";
    item.designCode = n.equals("Flare") ? "API 537 / API 521" : "Vendor package (" + vesselDesignCode + ")";
    if (design != null && design.getInnerDiameter() > 0 && design.getTantanLength() > 0) {
      item.innerDiameterMm = Math.round(design.getInnerDiameter() * 1000.0 / 50.0) * 50.0;
      item.lengthMm = Math.round(design.getTantanLength() * 1000.0 / 50.0) * 50.0;
      item.size = String.format(Locale.ROOT, "ID %,.0f x %,.0f T/T", item.innerDiameterMm, item.lengthMm);
    }
    weights(design, item, 0, 0);
  }

  /**
   * Fills the dry, operating and test weights.
   *
   * @param design mechanical design or null
   * @param item item
   * @param liquidDensity liquid density for the operating weight (0 for none)
   * @param liquidFraction liquid filled fraction of the volume at normal liquid level
   */
  private void weights(MechanicalDesign design, EquipmentListItem item, double liquidDensity, double liquidFraction) {
    if (design == null) {
      item.holds.add("Weight not available");
      return;
    }
    double dry = equipmentWeight(design);
    boolean pressureVessel = item.category == Category.VESSEL || item.category == Category.COLUMN;
    double check = pressureVessel ? shellAndHeadsWeight(item) : Double.NaN;
    if (!Double.isNaN(check)) {
      item.shellWeightKg = check / 1.10;
    }
    if ((Double.isNaN(dry) || dry <= 0) && !Double.isNaN(check)) {
      dry = check;
      item.remarks.add("Dry weight estimated: shell and heads to ASME VIII-1 UG-27 + 10% internals and nozzles");
    } else if (!Double.isNaN(check) && dry > 0 && (dry / check > 1.5 || dry / check < 0.67)) {
      item.remarks.add(String.format(Locale.ROOT, "Weight check: NeqSim design %.1f t vs shell/heads estimate %.1f t",
          dry / 1000.0, check / 1000.0));
    }
    if (Double.isNaN(dry) || dry <= 0) {
      item.holds.add("Weight not available");
      return;
    }
    item.dryWeightTonnes = dry / 1000.0;
    if (!Double.isNaN(item.volumeM3)
        && (item.category == Category.VESSEL || item.category == Category.COLUMN || item.category == Category.TANK)) {
      item.operatingWeightTonnes = item.dryWeightTonnes + item.volumeM3 * liquidFraction * liquidDensity / 1000.0;
      item.testWeightTonnes = item.dryWeightTonnes + item.volumeM3;
    } else if (item.category == Category.COMPRESSOR || item.category == Category.PUMP
        || item.category == Category.EXPANDER) {
      item.operatingWeightTonnes = item.dryWeightTonnes;
    }
  }

  /**
   * Returns the equipment dry weight from a mechanical design: shell (or casing), internals and nozzles when the design
   * reports them, else the total weight. Skid piping, structural steel and E&amp;I are bulk weights and are left out
   * when the design separates them.
   *
   * @param design mechanical design
   * @return weight in kg, or NaN
   */
  private static double equipmentWeight(MechanicalDesign design) {
    if (design instanceof AbsorberMechanicalDesign) {
      return design.getWeightTotal();
    }
    double shell = design.getWeigthVesselShell();
    if (shell > 0 && !Double.isNaN(shell)) {
      return shell + nz(design.getWeigthInternals()) + nz(design.getWeightNozzle());
    }
    if (design.getWeightVessel() > 0) {
      return design.getWeightVessel() + nz(design.getWeigthInternals()) + nz(design.getWeightNozzle());
    }
    return design.getWeightTotal();
  }

  /**
   * Returns an independent weight of a vessel: cylindrical shell and two 2:1 elliptical heads with the thickness of
   * ASME VIII Div. 1 UG-27 (t = P R / (S E - 0.6 P) + CA, not below Di/1000 + 2.5 mm + CA nor the minimum practical
   * wall of Sinnott, Section 13.5) plus 10% for internals and nozzles.
   *
   * @param item item with design pressure, diameter and length
   * @return weight in kg, or NaN when the size is unknown
   */
  private double shellAndHeadsWeight(EquipmentListItem item) {
    if (Double.isNaN(item.innerDiameterMm) || Double.isNaN(item.lengthMm) || item.innerDiameterMm <= 0) {
      return Double.NaN;
    }
    double t = codeWallThicknessMm(item);
    double d = (item.innerDiameterMm + t) / 1000.0;
    double shell = Math.PI * d * item.lengthMm / 1000.0 * t / 1000.0 * 7850.0;
    double heads = 2.0 * 1.084 * d * d * t / 1000.0 * 7850.0;
    return (shell + heads) * 1.10;
  }

  /**
   * Returns the shell wall thickness of a vessel to ASME VIII Div. 1 UG-27, t = P R / (S E - 0.6 P) + CA, not below
   * Di/1000 + 2.5 mm + CA nor the minimum practical wall of Sinnott, Section 13.5.
   *
   * @param item item with design pressure and inside diameter
   * @return wall thickness in mm, or NaN when the diameter is unknown
   */
  private double codeWallThicknessMm(EquipmentListItem item) {
    if (Double.isNaN(item.innerDiameterMm) || item.innerDiameterMm <= 0) {
      return Double.NaN;
    }
    double p = Double.isNaN(item.designPressureBarg) ? 0 : Math.max(0.0, item.designPressureBarg) / 10.0;
    double r = item.innerDiameterMm / 2.0;
    double ca = Double.isNaN(item.corrosionAllowanceMm) ? 0 : item.corrosionAllowanceMm;
    double t = p * r / (allowableStressMpa * jointEfficiency - 0.6 * p) + ca;
    t = Math.max(t, item.innerDiameterMm / 1000.0 + 2.5 + ca);
    // Minimum practical wall for rigidity (Sinnott, C&R Vol. 6, Section 13.5), as the NeqSim separator design uses
    return Math.max(t, 1000.0 * neqsim.process.mechanicaldesign.separator.SeparatorMechanicalDesign
        .minimumPracticalWallThickness(item.innerDiameterMm / 1000.0));
  }

  /**
   * Runs the cost estimate of the unit with the selected material and fills the cost columns.
   *
   * @param design mechanical design or null
   * @param item item
   */
  private void cost(MechanicalDesign design, EquipmentListItem item) {
    if (design == null || design.getCostEstimate() == null) {
      item.holds.add("Not costed by correlation - vendor quote required");
      item.costBasis = "Vendor quote";
      return;
    }
    try {
      UnitCostEstimateBaseClass estimate = design.getCostEstimate();
      estimate.setCurrentCepci(cepci);
      estimate.setMaterialOfConstruction(costMaterial(item.material));
      estimate.setEstimateClass(estimateClass);
      if (estimate instanceof neqsim.process.costestimation.pump.PumpCostEstimate) {
        ((neqsim.process.costestimation.pump.PumpCostEstimate) estimate).setApiRated(true);
      }
      if (estimate instanceof CompressorCostEstimate) {
        if (item.category != Category.COMPRESSOR || !configureCompressorCost((CompressorCostEstimate) estimate, item)) {
          item.holds.add("No applicable package cost correlation - vendor quote required");
          item.costBasis = "Vendor quote";
          return;
        }
      }
      if (estimate instanceof ExpanderCostEstimate && design instanceof ExpanderMechanicalDesign) {
        ExpanderMechanicalDesign expander = (ExpanderMechanicalDesign) design;
        ExpanderCostEstimate cost = (ExpanderCostEstimate) estimate;
        cost.setShaftPower(expander.getRecoveredPower());
        cost.setExpanderType(expander.getExpanderType().name().toLowerCase(Locale.ROOT).replace('_', '-'));
        cost.setLoadType(expander.getLoadType().name().toLowerCase(Locale.ROOT));
      }
      if (estimate instanceof ColumnCostEstimate) {
        // Feed the listed size; reboiler and condenser are separate items of the list
        ColumnCostEstimate column = (ColumnCostEstimate) estimate;
        column.setColumnType("trayed");
        if (!Double.isNaN(item.innerDiameterMm) && item.innerDiameterMm > 0) {
          column.setColumnDiameter(item.innerDiameterMm / 1000.0);
        }
        if (!Double.isNaN(item.lengthMm) && item.lengthMm > 0) {
          column.setColumnHeight(item.lengthMm / 1000.0);
        }
        if (item.trays > 0) {
          column.setNumberOfTrays(item.trays);
        }
        column.setDesignPressure(Double.isNaN(item.designPressureBarg) ? 0.0 : item.designPressureBarg);
        column.setIncludeReboiler(false);
        column.setIncludeCondenser(false);
      }
      design.calculateCostEstimate();
      double pec = estimate.getPurchasedEquipmentCost();
      double bmc = estimate.getBareModuleCost();
      if (Double.isNaN(pec) || pec <= 0) {
        item.holds.add("Not costed by correlation - vendor quote required");
        item.costBasis = "Vendor quote";
        return;
      }
      double factor = locationFactor * exchangeRate;
      item.purchasedCostEach = pec * factor;
      item.bareModuleCostEach = bmc * factor;
      item.installationManHoursEach = estimate.getInstallationManHours();
      item.materialFactor = estimate.getMaterialFactor();
      String material = costMaterial(item.material);
      item.costBasis = "NeqSim " + estimate.getClass().getSimpleName().replace("CostEstimate", "").replace("Cost", "")
          + " correlation, " + material + (item.material.contains("duplex") ? " factor (duplex proxy)" : "");
      double packedInternals = 0.0;
      if (estimate instanceof AbsorberCostEstimate && item.equipmentType.equals("Column, packed absorber")) {
        Map<String, Object> split = ((AbsorberCostEstimate) estimate).getCostBreakdown();
        packedInternals = (((Number) split.get("packingCost_USD")).doubleValue()
            + ((Number) split.get("liquidDistributorCost_USD")).doubleValue()
            + ((Number) split.get("mistEliminatorCost_USD")).doubleValue()) / estimate.getMaterialFactor();
        item.remarks.add(
            "Packed tower estimate includes packing, distributor and demister on a common basis for all shell methods");
      }
      benchmark(item, pec, factor, packedInternals);
      Double cal = calibration.get(item.category);
      if (cal != null && cal != 1.0) {
        item.purchasedCostEach *= cal;
        item.bareModuleCostEach *= cal;
        item.costBasis += String.format(Locale.ROOT, "; calibration x%.2f", cal);
      }
      if (costMethod == CostMethod.MEDIAN_OF_METHODS && !Double.isNaN(item.benchmarkMedian)) {
        item.costBasis = String.format(Locale.ROOT, "Median of NeqSim, Towler & Sinnott and Seider et al. (CS at "
            + "design pressure) x fm %.2f; installed = T&S factorial ISBL", item.materialFactor);
      }
      if (item.category == Category.COMPRESSOR && item.powerKw > 3000) {
        item.remarks.add("Above correlation range (3 MW): costed as parallel units by the calculator");
      }
      if (item.category == Category.PUMP && item.powerKw > 300) {
        item.remarks.add("Above correlation range (300 kW): costed as parallel units by the calculator");
      }
    } catch (RuntimeException ex) {
      item.holds.add("Cost estimate failed: " + ex.getMessage());
    }
  }

  /**
   * Selects the compressor and driver correlations for the listed package.
   *
   * @param estimate compressor cost calculator
   * @param item listed equipment
   * @return true when the available correlations cover the listed scope
   */
  private boolean configureCompressorCost(CompressorCostEstimate estimate, EquipmentListItem item) {
    if (item.compressorDriverType == null || !Double.isFinite(item.driverRatingKw) || item.driverRatingKw <= 0) {
      return false;
    }
    estimate.setDriverRatingKw(item.driverRatingKw);
    estimate.setCompressorType(item.equipmentType.contains("reciprocating") ? "reciprocating" : "centrifugal");
    switch (item.compressorDriverType) {
    case ELECTRIC_MOTOR:
      estimate.setDriverType("electric-motor");
      break;
    case STEAM_TURBINE:
      estimate.setDriverType("steam-turbine");
      break;
    case GAS_TURBINE:
      estimate.setDriverType("gas-turbine");
      break;
    case RECIPROCATING_ENGINE:
      estimate.setDriverType("gas-engine");
      item.remarks.add("Reciprocating engine priced with the gas-engine correlation; confirm fuel basis");
      break;
    case EXPANDER_DRIVE:
      estimate.setIncludeDriver(false);
      item.remarks.add("Compressor body only; cost the driving expander separately");
      break;
    default:
      // The electric-motor correlation excludes a variable-frequency drive.
      return false;
    }
    return true;
  }

  /**
   * Benchmarks the NeqSim purchased cost against the published references and, with the median-of-methods cost method,
   * replaces the purchased and bare-module costs by the median.
   *
   * @param item costed item
   * @param pecUsd NeqSim purchased equipment cost in USD (carbon steel basis, without pressure factor)
   * @param factor location factor times exchange rate
   * @param packedInternals packed internals cost on a common carbon-steel basis, USD
   */
  private void benchmark(EquipmentListItem item, double pecUsd, double factor, double packedInternals) {
    List<EquipmentCostBenchmark.Reference> refs = EquipmentCostBenchmark.references(item, cepci);
    item.neqsimBareModuleCost = item.bareModuleCostEach;
    if (refs.isEmpty()) {
      item.benchmarkMethods = "NeqSim only (no published reference for this type)";
      return;
    }
    // NeqSim purchased costs are at ambient pressure; bring them to design pressure as the references are: Turton's
    // vessel pressure factor for vessels and columns, Seider's shell-side factor for exchangers.
    double fp = 1.0;
    if (item.category == Category.VESSEL || item.category == Category.COLUMN) {
      // Turton's factor is the ratio of the required wall to the 6.3 mm base wall; use the code wall of the listed
      // material (allowable stress and joint efficiency) instead of Turton's 850 bar stress basis
      double wall = packedInternals > 0 ? item.wallThicknessMm : codeWallThicknessMm(item);
      fp = Double.isNaN(wall)
          ? EquipmentCostBenchmark.turtonVesselPressureFactor(item.designPressureBarg, item.innerDiameterMm / 1000.0)
          : CostEstimationCalculator.getVesselPressureFactorFromWall(wall / 1000.0);
      double kg = item.shellWeightKg;
      if (!Double.isNaN(kg) && kg > 0) {
        double floor = vesselCostFloorUsdPerKg * cepci / CostEstimationCalculator.CEPCI_2023;
        for (EquipmentCostBenchmark.Reference r : refs) {
          if (r.getCost() / kg < floor) {
            r.markBelowFloor();
          }
        }
      }
    } else if (item.category == Category.HEAT_EXCHANGER && !item.equipmentType.contains("plate and frame")) {
      fp = EquipmentCostBenchmark.seiderPressureFactor(item.designPressureBarg);
    }
    double neqsim = pecUsd * fp;
    if (item.category == Category.COLUMN && !Double.isNaN(item.volumeM3) && item.volumeM3 > 0) {
      // The column estimate already carries its own pressure and material factors: rebuild the carbon-steel shell at
      // design pressure (Turton) plus sieve trays (Seider), the same scope as the references
      CostEstimationCalculator calc = new CostEstimationCalculator(cepci);
      neqsim = calc.calcVerticalVesselCostByVolume(item.volumeM3) * fp
          + calc.calcSieveTraysCost(item.innerDiameterMm / 1000.0, Math.max(item.trays, 0));
    }
    if (packedInternals > 0) {
      neqsim += packedInternals;
      for (int i = 0; i < refs.size(); i++) {
        EquipmentCostBenchmark.Reference shell = refs.get(i);
        EquipmentCostBenchmark.Reference assembly = new EquipmentCostBenchmark.Reference(shell.getMethod(),
            shell.getCost() + packedInternals, shell.isInRange());
        if (shell.isBelowFloor()) {
          assembly.markBelowFloor();
        }
        refs.set(i, assembly);
      }
    }
    double median = EquipmentCostBenchmark.median(neqsim, refs);
    item.neqsimCostAtPressure = neqsim * factor;
    item.benchmarkMedian = median * factor;
    item.benchmarkDeviation = neqsim / median - 1.0;
    item.benchmarkReferences = EquipmentCostBenchmark.describe(refs, factor);
    for (EquipmentCostBenchmark.Reference r : refs) {
      if (r.getMethod().startsWith("Towler")) {
        item.benchmarkTowler = r.getCost() * factor;
        item.towlerInRange = r.isInRange();
      } else {
        item.benchmarkSeider = r.getCost() * factor;
        item.seiderInRange = r.isInRange();
      }
    }
    if (item.benchmarkDeviation > 0.5 || item.benchmarkDeviation < -0.3) {
      item.remarks.add(String.format(Locale.ROOT, "Benchmark: NeqSim correlation %+.0f%% vs median of methods",
          item.benchmarkDeviation * 100));
    }
    if (costMethod == CostMethod.MEDIAN_OF_METHODS && median > 0) {
      double fm = EquipmentCostBenchmark.towlerMaterialFactor(item.material);
      item.purchasedCostEach = median * fm * factor;
      item.bareModuleCostEach = median * EquipmentCostBenchmark.towlerInstallationFactor(fm) * factor;
      item.materialFactor = fm;
      item.benchmarkMethods = "Median of NeqSim, Towler & Sinnott and Seider et al.";
    } else {
      item.benchmarkMethods = "NeqSim";
    }
  }

  /**
   * Maps a material to the material names of the cost calculator.
   *
   * @param material material
   * @return calculator material
   */
  private static String costMaterial(String material) {
    String m = material.toLowerCase(Locale.ROOT);
    if (m.contains("duplex") || m.contains("316l")) {
      return "SS316L";
    }
    if (m.contains("316")) {
      return "SS316";
    }
    if (m.contains("304")) {
      return "SS304";
    }
    if (m.contains("titan")) {
      return "Titanium";
    }
    if (m.contains("inconel") || m.contains("625")) {
      return "Inconel";
    }
    return "Carbon Steel";
  }

  /**
   * Returns the next standard motor rating.
   *
   * @param kw required rating in kW
   * @return standard rating in kW
   */
  static double motorRating(double kw) {
    for (double r : MOTOR_RATINGS_KW) {
      if (r >= kw - 1e-9) {
        return r;
      }
    }
    return Math.ceil(kw / 1000.0) * 1000.0;
  }

  /**
   * Returns the partial pressure of a component in the gas phase, or in the fluid when there is no gas.
   *
   * @param fluid fluid
   * @param component component name
   * @param pressure pressure in bara
   * @return partial pressure in bara
   */
  private static double partialPressure(SystemInterface fluid, String component, double pressure) {
    try {
      if (!fluid.hasComponent(component)) {
        return 0;
      }
      if (fluid.hasPhaseType("gas")) {
        return fluid.getPhaseOfType("gas").getComponent(component).getx() * pressure;
      }
      return fluid.getPhase(0).getComponent(component).getz() * pressure;
    } catch (RuntimeException ex) {
      return 0;
    }
  }

  /**
   * Returns the inlet or outlet streams of a unit, or an empty list.
   *
   * @param unit unit
   * @param inlet true for inlet streams
   * @return streams
   */
  private static List<StreamInterface> safe(ProcessEquipmentInterface unit, boolean inlet) {
    List<StreamInterface> list = new ArrayList<StreamInterface>();
    try {
      List<StreamInterface> streams = inlet ? unit.getInletStreams() : unit.getOutletStreams();
      if (streams != null) {
        for (StreamInterface s : streams) {
          if (s != null) {
            list.add(s);
          }
        }
      }
    } catch (RuntimeException ex) {
      logger.debug("streams of " + unit.getName(), ex);
    }
    return list;
  }

  /**
   * Joins texts.
   *
   * @param parts texts
   * @param separator separator
   * @return joined text
   */
  static String join(List<String> parts, String separator) {
    StringBuilder sb = new StringBuilder();
    for (String p : parts) {
      if (p == null || p.isEmpty()) {
        continue;
      }
      if (sb.length() > 0) {
        sb.append(separator);
      }
      sb.append(p);
    }
    return sb.toString();
  }

  /**
   * Capitalizes the first letter.
   *
   * @param text text
   * @return text with an upper-case first letter
   */
  static String capitalize(String text) {
    if (text == null || text.isEmpty()) {
      return "";
    }
    return Character.toUpperCase(text.charAt(0)) + text.substring(1);
  }

  /**
   * Splits a camel-case class name into words.
   *
   * @param name class name
   * @return words
   */
  private static String splitCamel(String name) {
    return name.replaceAll("([a-z])([A-Z])", "$1 $2");
  }

  // ------------------------------------------------------------------------------------------ outputs

  /**
   * Writes the list to a file; the format follows the extension: .xlsx (workbook), .html (printable document), .csv or
   * .json.
   *
   * @param path output file
   * @throws IOException if writing fails
   */
  public void export(Path path) throws IOException {
    ensure();
    Path fileName = path.getFileName();
    if (fileName == null) {
      throw new IOException("Expected an equipment list file name: " + path);
    }
    String name = fileName.toString().toLowerCase(Locale.ROOT);
    Path parent = path.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    if (name.endsWith(".xlsx")) {
      OutputStream out = Files.newOutputStream(path);
      try {
        writeXlsx(out);
      } finally {
        out.close();
      }
    } else if (name.endsWith(".html") || name.endsWith(".htm")) {
      Files.write(path, toHtml().getBytes(StandardCharsets.UTF_8));
    } else if (name.endsWith(".json")) {
      Files.write(path, toJson().getBytes(StandardCharsets.UTF_8));
    } else {
      Files.write(path, toCsv().getBytes(StandardCharsets.UTF_8));
    }
  }

  /**
   * Writes the list as an Excel workbook (cover, basis, equipment list, valves, cost summary).
   *
   * @param out output stream
   * @throws IOException if writing fails
   */
  public void writeXlsx(OutputStream out) throws IOException {
    ensure();
    new EquipmentListDocument(this).writeXlsx(out);
  }

  /**
   * Returns the list as a printable HTML document (A3 landscape).
   *
   * @return HTML text
   */
  public String toHtml() {
    ensure();
    return new EquipmentListDocument(this).toHtml();
  }

  /**
   * Returns the equipment and valve items as CSV (one header row, one row per item).
   *
   * @return CSV text
   */
  public String toCsv() {
    ensure();
    return new EquipmentListDocument(this).toCsv();
  }

  /**
   * Returns the list as JSON: document data, basis, items, valves, totals.
   *
   * @return JSON text
   */
  public String toJson() {
    ensure();
    Map<String, Object> root = new LinkedHashMap<String, Object>();
    root.put("schema", "neqsim.equipment_list.v1");
    root.put("document", documentData());
    root.put("basis", basis());
    List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
    for (EquipmentListItem item : items) {
      list.add(item.toMap());
    }
    root.put("equipment", list);
    root.put("connections", connections);
    List<Map<String, Object>> valveList = new ArrayList<Map<String, Object>>();
    for (EquipmentListItem item : valves) {
      valveList.add(item.toMap());
    }
    root.put("valves", valveList);
    root.put("totals", totals());
    root.put("notListed", new ArrayList<String>(notListed));
    return new com.google.gson.GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(root);
  }

  /**
   * Returns the document data (title block).
   *
   * @return ordered map
   */
  Map<String, String> documentData() {
    Map<String, String> map = new LinkedHashMap<String, String>();
    map.put("Title", documentTitle);
    map.put("Project", projectName);
    map.put("Plant", plantName);
    map.put("Document no.", documentNumber);
    map.put("Revision", revision);
    map.put("Reason for issue", revisionDescription);
    map.put("Status", status);
    map.put("Date", date);
    map.put("Prepared", preparedBy);
    map.put("Checked", checkedBy);
    map.put("Approved", approvedBy);
    return map;
  }

  /**
   * Returns the basis of the list: units, design rules, material selection, sizing and cost basis.
   *
   * @return ordered map of topic to text
   */
  Map<String, String> basis() {
    Map<String, String> map = new LinkedHashMap<String, String>();
    map.put("Source", "Solved NeqSim process simulation; sizes, weights and costs from the NeqSim mechanical design "
        + "and cost estimators of each unit, with the operating envelope set from the simulation.");
    map.put("Units", "Pressure barg (bara where stated), temperature deg C, flow kg/h or m3/h at operating conditions, "
        + "power and duty kW, dimensions mm (inside diameter x tangent-to-tangent), weight tonnes.");
    for (PackedColumnSpecification tower : new java.util.LinkedHashSet<PackedColumnSpecification>(
        packedColumns.values())) {
      map.put("Physical column " + tower.tag,
          String.format(Locale.ROOT,
              "%s; bottom to top: %s. %s, HETP %.3f m/stage, design flood %.1f%%, end allowance %.2f m, factor %.3f.",
              tower.name, join(tower.stages, ", "), tower.packingPreset, tower.hetpM, 100.0 * tower.designFloodFraction,
              tower.endAllowanceM, tower.designFlowFactor));
    }
    for (Map.Entry<String, String> exclusion : excludedForEstimate.entrySet()) {
      map.put("Estimating exclusion: " + exclusion.getKey(), exclusion.getValue());
    }
    map.put("Operating pressure / temperature", "Maximum and minimum of all inlet and outlet streams of the unit in the"
        + " simulated case. Upset cases (settle-out, blocked outlet, depressurisation) are not included.");
    map.put("Design pressure", designPressureRule == DesignPressureRule.NORSOK_P002
        ? "NORSOK P-002:2023 5.2.1 Table 1: max. operating pressure up to 35 barg + 3.5 bar; 35-70 barg + 10 %; "
            + "70-200 barg + 8.5 % (min. 7, max. 10 bar); above 200 barg + 5 %; rounded up to 0.5 bar. Centrifugal "
            + "compressor casings at the shut-in pressure suction + 1.3 x rise, pumps suction + 1.25 x dP (same clause). "
            + "FV where operating pressure is below atmospheric; ATM for atmospheric tanks."
        : String.format(Locale.ROOT, "Larger of max. operating pressure + %.0f%% and + %.1f bar,"
            + " rounded up to 0.5 bar; minimum %.1f barg for pressure equipment; FV where operating pressure is below "
            + "atmospheric; ATM for atmospheric tanks.", designPressureMarginFraction * 100,
            designPressureMinimumMarginBar, minimumDesignPressureBarg));
    map.put("Tags",
        (adoptPlantTags ? "Plant tags in unit names are used where the type code fits the unit; " : "")
            + (tagStyle == TagStyle.NORSOK ? "other tags area - NORSOK Z-DP-002 type code and number (20-VA001)."
                : "other tags area - category letter - number (20-V-001).")
            + (nonEquipmentNamePattern == null ? ""
                : " Units named as calculation blocks (" + nonEquipmentNamePattern.pattern() + ") are not listed."));
    map.put("Design temperature", String.format(Locale.ROOT, "Max. operating temperature + %.0f C, rounded up to 5 C."
        + " Minimum design metal temperature: lower of min. operating temperature - 5 C and minimum ambient %.0f C, "
        + "rounded down to 5 C. Depressurisation temperatures to be confirmed by blowdown study.",
        designTemperatureMarginC, minimumAmbientTemperatureC));
    map.put("Material selection",
        String.format(Locale.ROOT, "Screening only, to be confirmed by materials engineering:"
            + " CS (1 mm CA dry, 3 mm CA wet); LTCS below -29 C; SS316L below -46 C; 22Cr duplex for free water with "
            + "CO2 partial pressure above %.2f bara; sour service flagged above %.3f bara H2S with free water "
            + "(ISO 15156).", co2PartialPressureLimitBara, h2sPartialPressureLimitBara));
    map.put("Insulation", "PP = personnel protection (operating temperature 60 C and above); CC = cold conservation "
        + "(below 0 C). Heat conservation and acoustic insulation to be added by the project.");
    map.put("Vessels", (vesselSizeBasis == VesselSizeBasis.SIZED
        ? "Inside diameter and tangent length from the NeqSim separator mechanical design (gas/liquid load and "
            + "retention)"
        : vesselSizeBasis == VesselSizeBasis.MODELLED
            ? "Inside diameter and tangent length as set on the unit in the" + " model"
            : "Per dimension, the value set on the unit in the model (for example a datasheet size) where it differs "
                + "from the NeqSim default, else the NeqSim separator mechanical design; the model is not changed")
        + "; volume includes 2:1 elliptical heads. Design code " + vesselDesignCode + ".");
    map.put("Columns",
        String.format(Locale.ROOT,
            "Diameter from NeqSim column design; height = theoretical trays x " + "%.2f m + %.1f m where not designed.",
            traySpacingM, columnEndAllowanceM));
    map.put("Heat exchangers", "Area and type from the NeqSim heat exchanger sizing (U, LMTD). Utility side of heaters "
        + "and coolers is not simulated: area at the assumed overall coefficient.");
    map.put("Rotating equipment", "Shaft power from the simulation. Driver rating: pumps 125/115/110% of shaft power "
        + "(<=22, <=55, >55 kW, API 610), compressors 110% (API 617), rounded up to a standard IEC motor size.");
    map.put("Design flow factor",
        designFlowFactor > 1.0
            ? String.format(Locale.ROOT,
                "%.2f x the simulated flows for vessel sizing, driver ratings and exchanger duty"
                    + " and area (design case; NORSOK P-002 9.3.5.1, TR1965 Table 2-1).",
                designFlowFactor)
            : "1.00: the simulated case is taken as the design case (no margin added).");
    map.put("Sparing",
        "As modelled unless a sparing philosophy is set; installed spares are included in quantities " + "and totals.");
    map.put("Weights", String.format(Locale.ROOT, "Dry weight from NeqSim mechanical design (vessel shell, heads, "
        + "internals, nozzles; packages as modelled). Operating weight adds liquid at normal level (horizontal %.0f%%,"
        + " vertical %.0f%%, columns %.0f%%, tanks %.0f%% of volume); test weight = dry + water-filled volume.",
        horizontalVesselLiquidFraction * 100, verticalVesselLiquidFraction * 100, columnLiquidFraction * 100,
        tankLiquidFraction * 100));
    if (costMethod == CostMethod.MEDIAN_OF_METHODS) {
      map.put("Cost basis", String.format(Locale.ROOT, "AACE %s. Purchased cost = median of three independent "
          + "methods for carbon steel at design pressure, FOB, with driver: NeqSim (Turton et al. 2018 correlations,"
          + " Turton vessel pressure factor), Towler & Sinnott (2013, Table 7.2) and Seider et al. (2016, Section "
          + "16.5); references outside their capacity range are left out when another is in range. Multiplied by "
          + "the Towler & Sinnott material factor (316SS 1.3, 22Cr duplex 1.5 proxy). Installed cost = Towler & "
          + "Sinnott factorial ISBL direct cost for fluid plants, C [1.8 fm + 1.4] (erection, piping, instruments, "
          + "electrical, civil, structures, lagging). Escalated with CEPCI %.1f (%d), location factor %.2f (%s), "
          + "currency %s (%.4f per USD). Indirects, contingency and owner's costs are not included. The Cost "
          + "benchmark sheet shows every method per item.", estimateClass.name().replace('_', ' '), cepci, costYear,
          locationFactor, locationBasis, currencyCode, exchangeRate));
    } else {
      map.put("Cost basis",
          String.format(Locale.ROOT, "AACE %s. Purchased equipment cost (FOB) and bare-module "
              + "(installed) cost from NeqSim equipment correlations (Turton et al. basis) escalated with CEPCI %.1f "
              + "(%d), location factor %.2f (%s), currency %s (%.4f per USD). Bare-module cost includes material, "
              + "pressure and installation factors; indirects, contingency and owner's costs are not included.",
              estimateClass.name().replace('_', ' '), cepci, costYear, locationFactor, locationBasis, currencyCode,
              exchangeRate));
    }
    if (!calibration.isEmpty()) {
      List<String> parts = new ArrayList<String>();
      for (Map.Entry<Category, Double> e : calibration.entrySet()) {
        parts.add(String.format(Locale.ROOT, "%s x%.2f", e.getKey().getHeading(), e.getValue()));
      }
      map.put("Calibration", "Cost calibration factors from company cost data: " + join(parts, ", ") + ".");
    }
    map.put("Valves", "Listed as bulk items with estimated size and NeqSim valve cost; normally covered by bulk "
        + "factors in a factored estimate and not included in the equipment total.");
    map.put("Not listed", "Mixers, splitters and tees (piping), streams and calculation blocks (recycles, adjusters).");
    map.put("Holds",
        "HOLD marks data that are missing or must be confirmed before the list is used for a class 3 " + "estimate.");
    return map;
  }

  /**
   * Returns the totals of the equipment items (valves excluded).
   *
   * @return ordered map
   */
  Map<String, Object> totals() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    int count = 0;
    double dry = 0;
    double pec = 0;
    double bmc = 0;
    double hours = 0;
    double power = 0;
    for (EquipmentListItem item : items) {
      count += item.installed;
      dry += nz(item.dryWeightTonnes) * item.installed;
      pec += nz(item.purchasedCostEach) * item.installed;
      bmc += nz(item.bareModuleCostEach) * item.installed;
      hours += nz(item.installationManHoursEach) * item.installed;
      power += nz(item.driverRatingKw) * item.installed;
    }
    map.put("installedUnits", count);
    map.put("dryWeight_t", dry);
    map.put("purchasedEquipmentCost", pec);
    map.put("bareModuleCost", bmc);
    map.put("installationManHours", hours);
    map.put("installedDriverPower_kW", power);
    map.put("currency", currencyCode);
    return map;
  }

  /**
   * Returns zero for NaN.
   *
   * @param v value
   * @return value or 0
   */
  static double nz(double v) {
    return Double.isNaN(v) || Double.isInfinite(v) ? 0 : v;
  }

  /**
   * Returns the currency code.
   *
   * @return currency code
   */
  String getCurrencyCode() {
    return currencyCode;
  }

  /**
   * Returns the estimate class.
   *
   * @return estimate class
   */
  EstimateClass getEstimateClass() {
    return estimateClass;
  }

  /**
   * Returns the area names in model order.
   *
   * @return area names
   */
  List<String> getAreaNames() {
    return new ArrayList<String>(areaNames);
  }
}

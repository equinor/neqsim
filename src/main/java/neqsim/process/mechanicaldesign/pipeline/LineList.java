package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.costestimation.equipmentlist.EquipmentList;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.mechanicaldesign.pipeline.NorsokP002LineSizingValidator.ServiceType;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;

/**
 * Line list with screening line sizing for a solved process (class C facilities studies).
 *
 * <p>
 * {@link #generate()} walks every stream that connects unit operations of a solved {@link ProcessSystem} (or every area
 * of a {@link ProcessModel}) and produces one {@link LineListItem} per line with:
 * </p>
 * <ul>
 * <li>line number from a configurable pattern (default {@code <area>-<service>-<seq>}), from- and to-equipment;</li>
 * <li>service (gas, liquid or gas-liquid from the phases carrying flow), operating pressure, temperature, mass flow,
 * actual volumetric flow and homogeneous mixture density;</li>
 * <li>recommended nominal pipe size from
 * {@link NorsokP002LineSizingValidator#recommendNominalPipeSize(SystemInterface, String)}, stepped up while the
 * frictional pressure gradient exceeds the limit, and the velocity, pressure gradient (Haaland friction factor,
 * homogeneous flow) and erosional-velocity ratio at that size;</li>
 * <li>design pressure from NORSOK P-002 clause 5.2.1 ({@link EquipmentList#norsokDesignPressureBarg(double)}) or a
 * configurable margin rule, and design temperature as operating temperature plus a margin;</li>
 * <li>an acceptability flag and warnings.</li>
 * </ul>
 *
 * <p>
 * Stream fluids are cloned before properties are initialised, so the process is never modified. Zero-flow streams are
 * skipped with a warning. Lines between a stream wrapper ({@code new Stream(name, otherStream)}) and the stream it
 * wraps, and across a single-inlet {@link Recycle}, are merged into one line.
 * </p>
 *
 * <pre>
 * LineList lines = new LineList(process);
 * lines.setLineNumberPrefix("20");
 * lines.generate();
 * for (LineListItem item : lines.getItems()) {
 *   // item.getLineNumber(), item.getNominalPipeSizeInch(), item.getVelocityMPerS() ...
 * }
 * String csv = lines.toCsv();
 * </pre>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class LineList implements Serializable {
  private static final long serialVersionUID = 1000L;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(LineList.class);

  /** Atmospheric pressure in bar used to convert between bara and barg. */
  public static final double ATM_BAR = 1.01325;

  /** Marker used when a line has no upstream or downstream equipment. */
  public static final String BATTERY_LIMIT = "Battery limit";

  /** Area names in order. */
  private final List<String> areaNames = new ArrayList<String>();
  /** Process systems in the same order as {@link #areaNames}. */
  private final List<ProcessSystem> systems = new ArrayList<ProcessSystem>();
  /** Whether the line list was built from a process model (multi-area). */
  private final boolean multiArea;

  /** Generated line items. */
  private final List<LineListItem> items = new ArrayList<LineListItem>();
  /** Generated list-level warnings. */
  private final List<String> warnings = new ArrayList<String>();

  /** Settings associated with the last generated results. */
  private Map<String, Object> generatedBasis;

  /** Pipe schedule used for sizing. */
  private String schedule = "40";
  /** Line number prefix (area code); null means derive from the area name. */
  private String lineNumberPrefix = null;
  /** Line number pattern with tokens. */
  private String lineNumberPattern = "<area>-<service>-<seq>";
  /** Whether the NORSOK P-002 design pressure rule is used. */
  private boolean useNorsokDesignPressure = true;
  /** Design pressure margin fraction for the generic rule. */
  private double designPressureMarginFraction = 0.10;
  /** Minimum design pressure margin in bar for the generic rule. */
  private double designPressureMinimumMarginBar = 2.0;
  /** Design temperature margin above the operating temperature in C. */
  private double designTemperatureMarginC = 30.0;
  /** Maximum gas velocity in m/s. */
  private double maximumGasVelocityMPerS = 35.0;
  /** Minimum liquid velocity in m/s. */
  private double minimumLiquidVelocityMPerS = 0.7;
  /** Maximum liquid velocity in m/s. */
  private double maximumLiquidVelocityMPerS = 5.0;
  /** Maximum frictional pressure gradient in Pa/m. */
  private double maximumPressureGradientPaPerM = 500.0;
  /** Erosional velocity constant (SI). */
  private double erosionalVelocityConstant = 122.0;
  /** Maximum fraction of the erosional velocity. */
  private double maximumErosionalVelocityFraction = 0.80;
  /** Absolute pipe wall roughness in m. */
  private double pipeRoughnessM = 4.57e-5;

  /**
   * Creates a line list for one process system.
   *
   * @param processSystem solved process system
   * @throws IllegalArgumentException if {@code processSystem} is null
   */
  public LineList(ProcessSystem processSystem) {
    if (processSystem == null) {
      throw new IllegalArgumentException("processSystem must not be null");
    }
    areaNames.add(processSystem.getName() == null ? "" : processSystem.getName());
    systems.add(processSystem);
    multiArea = false;
  }

  /**
   * Creates a line list covering every area (process system) of a process model.
   *
   * @param processModel solved process model
   * @throws IllegalArgumentException if {@code processModel} is null
   */
  public LineList(ProcessModel processModel) {
    if (processModel == null) {
      throw new IllegalArgumentException("processModel must not be null");
    }
    for (String name : processModel.getProcessSystemNames()) {
      areaNames.add(name);
      systems.add(processModel.get(name));
    }
    multiArea = true;
  }

  /**
   * Sets the pipe schedule used for sizing (keys of {@link PipeDesign}, e.g. "40", "80", "STD", "XS", "5S").
   *
   * @param schedule pipe schedule
   * @return this line list
   * @throws IllegalArgumentException if the schedule is not supported
   */
  public LineList setSchedule(String schedule) {
    if (!PipeDesign.isSupportedSchedule(schedule)) {
      throw new IllegalArgumentException("Unsupported pipe schedule: " + schedule);
    }
    this.schedule = schedule;
    return this;
  }

  /**
   * Gets the pipe schedule used for sizing.
   *
   * @return pipe schedule
   */
  public String getSchedule() {
    return schedule;
  }

  /**
   * Sets the line number prefix (area code). For a single process system the prefix replaces the area token; for a
   * process model it is prepended to each area code.
   *
   * @param prefix area code, e.g. "20"
   * @return this line list
   */
  public LineList setLineNumberPrefix(String prefix) {
    this.lineNumberPrefix = prefix;
    return this;
  }

  /**
   * Sets the line number pattern. Supported tokens: {@code <area>}, {@code <service>}, {@code <seq>} (at least three
   * digits per exported area code), {@code <nps>} (nominal size in inch) and {@code <schedule>}. Default
   * {@code <area>-<service>-<seq>}.
   *
   * @param pattern line number pattern
   * @return this line list
   * @throws IllegalArgumentException if the pattern is null or empty
   */
  public LineList setLineNumberPattern(String pattern) {
    if (pattern == null || pattern.trim().isEmpty()) {
      throw new IllegalArgumentException("pattern must not be empty");
    }
    this.lineNumberPattern = pattern;
    return this;
  }

  /**
   * Replaces the default NORSOK P-002 design pressure rule with a margin rule: design pressure = max(operating x (1 +
   * fraction), operating + minimum margin), in barg, rounded up to 0.5 bar.
   *
   * @param marginFraction margin fraction, e.g. 0.10
   * @param minimumMarginBar minimum margin in bar, e.g. 2.0
   * @return this line list
   * @throws IllegalArgumentException if the settings are invalid. Pressure margins must be finite and nonnegative.
   */
  public LineList setDesignPressureMargin(double marginFraction, double minimumMarginBar) {
    if (!Double.isFinite(marginFraction) || marginFraction < 0 || !Double.isFinite(minimumMarginBar)
        || minimumMarginBar < 0) {
      throw new IllegalArgumentException("Pressure margins must be finite and nonnegative");
    }
    this.designPressureMarginFraction = marginFraction;
    this.designPressureMinimumMarginBar = minimumMarginBar;
    this.useNorsokDesignPressure = false;
    return this;
  }

  /**
   * Sets the design pressure margin as a fraction only (minimum margin 0 bar); replaces the NORSOK rule.
   *
   * @param marginFraction margin fraction, e.g. 0.10
   * @return this line list
   * @throws IllegalArgumentException if the margin is negative or nonfinite
   */
  public LineList setDesignPressureMargin(double marginFraction) {
    return setDesignPressureMargin(marginFraction, 0.0);
  }

  /**
   * Restores the default NORSOK P-002 clause 5.2.1 design pressure rule.
   *
   * @return this line list
   */
  public LineList useNorsokDesignPressure() {
    this.useNorsokDesignPressure = true;
    return this;
  }

  /**
   * Sets the design temperature margin above the operating temperature.
   *
   * @param marginC margin in C (default 30)
   * @return this line list
   * @throws IllegalArgumentException if the settings are invalid. Temperature margin must be finite and nonnegative.
   */
  public LineList setDesignTemperatureMargin(double marginC) {
    if (!Double.isFinite(marginC) || marginC < 0) {
      throw new IllegalArgumentException("Temperature margin must be finite and nonnegative");
    }
    this.designTemperatureMarginC = marginC;
    return this;
  }

  /**
   * Sets the velocity limits used for sizing and acceptance.
   *
   * @param maxGasMPerS maximum gas velocity in m/s (default 35)
   * @param minLiquidMPerS minimum liquid velocity in m/s (default 0.7, warning only)
   * @param maxLiquidMPerS maximum liquid velocity in m/s (default 5)
   * @return this line list
   * @throws IllegalArgumentException if the settings are invalid. Maximum velocities must be finite and positive with
   * liquid minimum between zero and its maximum.
   */
  public LineList setVelocityLimits(double maxGasMPerS, double minLiquidMPerS, double maxLiquidMPerS) {
    if (!positiveFinite(maxGasMPerS) || !positiveFinite(maxLiquidMPerS) || !Double.isFinite(minLiquidMPerS)
        || minLiquidMPerS < 0 || minLiquidMPerS > maxLiquidMPerS) {
      throw new IllegalArgumentException(
          "Maximum velocities must be finite and positive with liquid minimum between zero and its maximum");
    }
    this.maximumGasVelocityMPerS = maxGasMPerS;
    this.minimumLiquidVelocityMPerS = minLiquidMPerS;
    this.maximumLiquidVelocityMPerS = maxLiquidMPerS;
    return this;
  }

  /**
   * Sets the maximum frictional pressure gradient.
   *
   * @param paPerM maximum pressure gradient in Pa/m (default 500)
   * @return this line list
   * @throws IllegalArgumentException if the settings are invalid. Maximum pressure gradient must be finite and
   * positive.
   */
  public LineList setMaximumPressureGradient(double paPerM) {
    if (!positiveFinite(paPerM)) {
      throw new IllegalArgumentException("Maximum pressure gradient must be finite and positive");
    }
    this.maximumPressureGradientPaPerM = paPerM;
    return this;
  }

  /**
   * Sets the erosional velocity criterion {@code v <= fraction x C / sqrt(rho)}.
   *
   * @param constant erosional velocity constant in SI units (default 122)
   * @param fraction maximum allowed fraction (default 0.80)
   * @return this line list
   * @throws IllegalArgumentException if the settings are invalid. Erosional constant and fraction must be finite and
   * positive.
   */
  public LineList setErosionalVelocity(double constant, double fraction) {
    if (!positiveFinite(constant) || !positiveFinite(fraction)) {
      throw new IllegalArgumentException("Erosional constant and fraction must be finite and positive");
    }
    this.erosionalVelocityConstant = constant;
    this.maximumErosionalVelocityFraction = fraction;
    return this;
  }

  /**
   * Sets the absolute pipe wall roughness used for the friction factor.
   *
   * @param roughnessM roughness in m (default 4.57e-5, commercial steel)
   * @return this line list
   * @throws IllegalArgumentException if the settings are invalid. Pipe roughness must be finite and nonnegative.
   */
  public LineList setPipeRoughness(double roughnessM) {
    if (!Double.isFinite(roughnessM) || roughnessM < 0) {
      throw new IllegalArgumentException("Pipe roughness must be finite and nonnegative");
    }
    this.pipeRoughnessM = roughnessM;
    return this;
  }

  /**
   * Generates the line list from the current (solved) process state. Previous results are cleared.
   *
   * @return list of line items
   */
  public List<LineListItem> generate() {
    items.clear();
    warnings.clear();
    generatedBasis = currentBasis();
    NorsokP002LineSizingValidator validator = new NorsokP002LineSizingValidator()
        .setMaximumGasVelocityMPerS(maximumGasVelocityMPerS).setMinimumLiquidVelocityMPerS(minimumLiquidVelocityMPerS)
        .setMaximumLiquidVelocityMPerS(maximumLiquidVelocityMPerS)
        .setMaximumPressureGradientPaPerM(maximumPressureGradientPaPerM)
        .setErosionalVelocityConstant(erosionalVelocityConstant)
        .setMaximumErosionalVelocityFraction(maximumErosionalVelocityFraction);
    Map<String, Integer> lastSequence = new LinkedHashMap<String, Integer>();
    for (int a = 0; a < systems.size(); a++) {
      String name = areaNames.get(a);
      String code = areaCode(name);
      int last = generateArea(name, systems.get(a), validator, code, lastSequence.getOrDefault(code, 0));
      lastSequence.put(code, last);
    }
    return getItems();
  }

  /**
   * Generates the lines of one area.
   *
   * @param areaName area name
   * @param system process system of the area
   * @param validator configured line sizing validator
   * @param areaCode exported area code
   * @param seq last sequence number already assigned for this code
   * @return last sequence number after processing the area
   */
  private int generateArea(String areaName, ProcessSystem system, NorsokP002LineSizingValidator validator,
      String areaCode, int seq) {
    Map<StreamInterface, StreamInterface> parent = new IdentityHashMap<StreamInterface, StreamInterface>();
    Map<StreamInterface, String> registeredName = new IdentityHashMap<StreamInterface, String>();
    List<StreamInterface> order = new ArrayList<StreamInterface>();
    Map<StreamInterface, List<String>> producers = new IdentityHashMap<StreamInterface, List<String>>();
    Map<StreamInterface, List<String>> consumers = new IdentityHashMap<StreamInterface, List<String>>();
    List<Object[]> producerLinks = new ArrayList<Object[]>();
    List<Object[]> consumerLinks = new ArrayList<Object[]>();

    for (ProcessEquipmentInterface unit : system.getUnitOperations()) {
      if (unit instanceof StreamInterface) {
        StreamInterface stream = (StreamInterface) unit;
        register(stream, parent, order);
        registeredName.put(stream, stream.getName());
        continue;
      }
      List<StreamInterface> inlets = unit.getInletStreams();
      List<StreamInterface> outlets = unit.getOutletStreams();
      for (StreamInterface s : outlets) {
        register(s, parent, order);
      }
      for (StreamInterface s : inlets) {
        register(s, parent, order);
      }
      if (unit instanceof Recycle && inlets.size() == 1) {
        for (StreamInterface outlet : outlets) {
          union(outlet, inlets.get(0), parent);
        }
        continue;
      }
      for (StreamInterface s : outlets) {
        producerLinks.add(new Object[] {s, unit.getName()});
      }
      for (StreamInterface s : inlets) {
        consumerLinks.add(new Object[] {s, unit.getName()});
      }
    }
    // Discover aliases even when intermediate wrappers were never added as separate units.
    for (int i = 0; i < order.size(); i++) {
      StreamInterface stream = order.get(i);
      for (StreamInterface inlet : stream.getInletStreams()) {
        register(inlet, parent, order);
        union(stream, inlet, parent);
      }
    }
    for (Object[] link : producerLinks) {
      addName(producers, find((StreamInterface) link[0], parent), (String) link[1]);
    }
    for (Object[] link : consumerLinks) {
      addName(consumers, find((StreamInterface) link[0], parent), (String) link[1]);
    }

    Map<StreamInterface, String> groupNames = new IdentityHashMap<StreamInterface, String>();
    Map<StreamInterface, Boolean> namedGroups = new IdentityHashMap<StreamInterface, Boolean>();
    List<StreamInterface> roots = new ArrayList<StreamInterface>();
    for (StreamInterface s : order) {
      StreamInterface root = find(s, parent);
      if (!groupNames.containsKey(root)) {
        roots.add(root);
        groupNames.put(root, registeredName.containsKey(root) ? registeredName.get(root) : root.getName());
      } else if (registeredName.containsKey(s) && !registeredName.containsKey(root) && !namedGroups.containsKey(root)) {
        // prefer the name of a stream registered in the process over an unnamed internal outlet
        groupNames.put(root, registeredName.get(s));
      }
      if (registeredName.containsKey(s)) {
        namedGroups.put(root, Boolean.TRUE);
      }
    }

    for (StreamInterface root : roots) {
      String name = groupNames.get(root);
      LineListItem item = buildItem(root, validator);
      if (item == null) {
        String msg = "Line '" + name + "' in area '" + areaName + "' skipped: negligible or zero flow";
        warnings.add(msg);
        logger.debug(msg);
        continue;
      }
      seq++;
      item.streamName = name;
      item.area = areaName;
      item.fromEquipment = joinNames(producers.get(root));
      item.toEquipment = joinNames(consumers.get(root));
      item.lineNumber = formatLineNumber(areaCode, item, seq);
      for (String w : item.warnings) {
        warnings.add(item.lineNumber + " (" + name + "): " + w);
      }
      items.add(item);
    }
    return seq;
  }

  /**
   * Tests a measured value used in hydraulic sizing.
   *
   * @param value value to test
   * @return whether the value is finite and strictly positive
   */
  private static boolean positiveFinite(double value) {
    return Double.isFinite(value) && value > 0.0;
  }

  /**
   * Builds the line item of one stream from a cloned fluid.
   *
   * @param stream stream carried by the line
   * @param validator configured line sizing validator
   * @return line item, or null for a negligible or zero flow
   */
  private LineListItem buildItem(StreamInterface stream, NorsokP002LineSizingValidator validator) {
    LineListItem item = new LineListItem();
    item.schedule = schedule;
    item.service = "unknown";
    item.serviceCode = "X";
    try {
      SystemInterface source = stream.getFluid();
      if (source == null) {
        item.warnings.add("Stream fluid unavailable");
        return item;
      }
      SystemInterface fluid = source.clone();
      item.massFlowKgPerHr = fluid.getFlowRate("kg/hr");
      if (!Double.isFinite(item.massFlowKgPerHr) || item.massFlowKgPerHr < 0) {
        item.warnings.add("Invalid mass flow");
        return item;
      }
      if (item.massFlowKgPerHr <= 1.0e-10) {
        return null;
      }
      sizeLine(item, fluid, validator);
    } catch (RuntimeException ex) {
      item.warnings.add("Line evaluation failed (" + ex.getClass().getSimpleName() + "): " + ex.getMessage());
      logger.debug("Could not evaluate stream {}", stream.getName(), ex);
    }
    return item;
  }

  /**
   * Evaluates a cloned stream and assigns a verdict only after all checks complete.
   *
   * @param item result for the line
   * @param fluid cloned fluid
   * @param validator configured validator
   */
  private void sizeLine(LineListItem item, SystemInterface fluid, NorsokP002LineSizingValidator validator) {
    fluid.initProperties();
    item.operatingPressureBara = fluid.getPressure("bara");
    item.operatingTemperatureC = fluid.getTemperature("C");
    item.massFlowKgPerHr = fluid.getFlowRate("kg/hr");

    if (!positiveFinite(item.massFlowKgPerHr) || !positiveFinite(item.operatingPressureBara)
        || !Double.isFinite(item.operatingTemperatureC) || item.operatingTemperatureC <= -273.15) {
      item.warnings.add("Invalid operating conditions or mass flow");
      return;
    }
    ServiceType service = NorsokP002LineSizingValidator.detectService(fluid);
    if (service == ServiceType.TWO_PHASE) {
      item.service = "multiphase";
      item.serviceCode = "MP";
    } else if (service == ServiceType.GAS) {
      item.service = "gas";
      item.serviceCode = "G";
    } else if (service == ServiceType.LIQUID) {
      item.service = "liquid";
      item.serviceCode = "L";
    } else {
      item.warnings.add("Unknown service: check phase inventories and types (gas, oil, aqueous or liquid required)");
      return;
    }

    double volumeM3PerS = 0.0;
    double viscosityWeighted = 0.0;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      if (fluid.getPhase(i).getNumberOfMolesInPhase() == 0.0) {
        continue;
      }
      double q = fluid.getPhase(i).getFlowRate("m3/sec");
      double phaseViscosity = fluid.getPhase(i).getViscosity("kg/msec");
      if (!positiveFinite(q) || !positiveFinite(phaseViscosity)) {
        item.warnings.add("Invalid volumetric flow or viscosity for phase " + i);
        return;
      }
      volumeM3PerS += q;
      viscosityWeighted += q * phaseViscosity;
    }
    item.actualVolumeFlowM3PerHr = volumeM3PerS * 3600.0;
    double density = volumeM3PerS > 0.0 ? item.massFlowKgPerHr / 3600.0 / volumeM3PerS : Double.NaN;
    double viscosity = volumeM3PerS > 0.0 ? viscosityWeighted / volumeM3PerS : Double.NaN;
    item.mixtureDensityKgPerM3 = density;

    designConditions(item);
    if (!positiveFinite(density) || !positiveFinite(viscosity) || !positiveFinite(item.actualVolumeFlowM3PerHr)
        || !Double.isFinite(item.designPressureBarg) || !Double.isFinite(item.designTemperatureC)) {
      item.warnings.add("Invalid mixture properties or design conditions");
      return;
    }

    OptionalDouble nps = validator.recommendNominalPipeSize(service, volumeM3PerS, density, schedule);
    if (!nps.isPresent()) {
      item.warnings.add("No nominal pipe size in schedule " + schedule + " meets the velocity limits");
      item.acceptable = false;
      return;
    }
    double[] pipe = PipeDesign.nearestPipe(null, null, nps.getAsDouble(), schedule);
    double gradient = pressureGradient(volumeM3PerS, density, viscosity, pipe[1]);
    while (gradient > maximumPressureGradientPaPerM) {
      double[] larger;
      try {
        larger = PipeDesign.nearestPipe(null, pipe[1] + 1.0e-6, null, schedule);
      } catch (IllegalArgumentException outOfRange) {
        break;
      }
      pipe = larger;
      gradient = pressureGradient(volumeM3PerS, density, viscosity, pipe[1]);
    }
    if (pipe[0] > nps.getAsDouble()) {
      item.warnings
          .add(String.format(Locale.ROOT, "Upsized from NPS %s to NPS %s for pressure gradient limit of %.0f Pa/m",
              fmt(nps.getAsDouble()), fmt(pipe[0]), maximumPressureGradientPaPerM));
    }
    item.nominalPipeSizeInch = pipe[0];
    item.insideDiameterMm = pipe[1] * 1000.0;
    double area = Math.PI * pipe[1] * pipe[1] / 4.0;
    item.velocityMPerS = volumeM3PerS / area;
    item.pressureGradientPaPerM = gradient;
    double erosional = erosionalVelocityConstant / Math.sqrt(density);
    item.erosionalVelocityRatio = item.velocityMPerS / erosional;

    if (!positiveFinite(gradient) || !positiveFinite(item.velocityMPerS)
        || !positiveFinite(item.erosionalVelocityRatio)) {
      item.warnings.add("Invalid hydraulic results");
      return;
    }
    boolean ok = true;
    if ("gas".equals(item.service) && item.velocityMPerS > maximumGasVelocityMPerS) {
      ok = false;
      item.warnings.add(String.format(Locale.ROOT, "Gas velocity %.1f m/s exceeds %.1f m/s", item.velocityMPerS,
          maximumGasVelocityMPerS));
    }
    if ("liquid".equals(item.service)) {
      if (item.velocityMPerS > maximumLiquidVelocityMPerS) {
        ok = false;
        item.warnings.add(String.format(Locale.ROOT, "Liquid velocity %.2f m/s exceeds %.1f m/s", item.velocityMPerS,
            maximumLiquidVelocityMPerS));
      }
      if (item.velocityMPerS < minimumLiquidVelocityMPerS) {
        item.warnings.add(String.format(Locale.ROOT,
            "Liquid velocity %.2f m/s below %.1f m/s (risk of sedimentation; check smallest practical size)",
            item.velocityMPerS, minimumLiquidVelocityMPerS));
      }
    }
    if (item.erosionalVelocityRatio > maximumErosionalVelocityFraction + 1.0e-9) {
      ok = false;
      item.warnings.add(String.format(Locale.ROOT, "Velocity is %.0f %% of erosional velocity (limit %.0f %%)",
          100.0 * item.erosionalVelocityRatio, 100.0 * maximumErosionalVelocityFraction));
    }
    if (gradient > maximumPressureGradientPaPerM) {
      ok = false;
      item.warnings.add(String.format(Locale.ROOT, "Pressure gradient %.0f Pa/m exceeds %.0f Pa/m", gradient,
          maximumPressureGradientPaPerM));
    }
    item.acceptable = ok;
  }

  /**
   * Applies the design pressure and temperature rules to an item.
   *
   * @param item item with operating conditions
   */
  private void designConditions(LineListItem item) {
    double opBarg = Math.max(0.0, item.operatingPressureBara - ATM_BAR);
    double dp;
    if (useNorsokDesignPressure) {
      dp = EquipmentList.norsokDesignPressureBarg(opBarg);
    } else {
      dp = Math.max(opBarg * (1.0 + designPressureMarginFraction), opBarg + designPressureMinimumMarginBar);
    }
    item.designPressureBarg = Math.ceil(dp * 2.0) / 2.0;
    item.designTemperatureC = Math.ceil((item.operatingTemperatureC + designTemperatureMarginC) / 5.0) * 5.0;
  }

  /**
   * Computes the homogeneous frictional pressure gradient with the Haaland friction factor (laminar 64/Re).
   *
   * @param volumeM3PerS actual volumetric flow in m3/s
   * @param density mixture density in kg/m3
   * @param viscosity mixture viscosity in Pa s
   * @param diameterM inside diameter in m
   * @return pressure gradient in Pa/m, or NaN when undefined
   */
  private double pressureGradient(double volumeM3PerS, double density, double viscosity, double diameterM) {
    if (!(diameterM > 0.0 && density > 0.0 && viscosity > 0.0)) {
      return Double.NaN;
    }
    double velocity = volumeM3PerS / (Math.PI * diameterM * diameterM / 4.0);
    double re = density * velocity * diameterM / viscosity;
    if (!(re > 0.0)) {
      return 0.0;
    }
    double f;
    if (re < 2300.0) {
      f = 64.0 / re;
    } else {
      double term = Math.pow(pipeRoughnessM / diameterM / 3.7, 1.11) + 6.9 / re;
      double invSqrt = -1.8 * Math.log10(term);
      f = 1.0 / (invSqrt * invSqrt);
    }
    return f * density * velocity * velocity / (2.0 * diameterM);
  }

  /**
   * Gets the area code used in the line number.
   *
   * @param areaName area name
   * @return area code
   */
  private String areaCode(String areaName) {
    String sanitized = areaName == null ? "" : areaName.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    if (sanitized.length() > 10) {
      sanitized = sanitized.substring(0, 10);
    }
    if (lineNumberPrefix != null) {
      return multiArea ? lineNumberPrefix + sanitized : lineNumberPrefix;
    }
    return sanitized.isEmpty() ? "L" : sanitized;
  }

  /**
   * Formats the line number from the pattern.
   *
   * @param areaCode area code
   * @param item line item with service and size
   * @param seq sequence number for the exported area code
   * @return line number
   */
  private String formatLineNumber(String areaCode, LineListItem item, int seq) {
    return lineNumberPattern.replace("<area>", areaCode).replace("<service>", item.serviceCode)
        .replace("<seq>", String.format(Locale.ROOT, "%03d", seq))
        .replace("<nps>", Double.isNaN(item.nominalPipeSizeInch) ? "NA" : fmt(item.nominalPipeSizeInch))
        .replace("<schedule>", schedule);
  }

  /**
   * Formats a nominal size without trailing zeros.
   *
   * @param value value to format
   * @return formatted value
   */
  private static String fmt(double value) {
    if (value == Math.rint(value)) {
      return String.valueOf((long) value);
    }
    return String.valueOf(value);
  }

  /**
   * Registers a stream in the union-find structure.
   *
   * @param s stream
   * @param parent union-find parent map
   * @param order first-seen order of streams
   */
  private static void register(StreamInterface s, Map<StreamInterface, StreamInterface> parent,
      List<StreamInterface> order) {
    if (s != null && !parent.containsKey(s)) {
      parent.put(s, s);
      order.add(s);
    }
  }

  /**
   * Finds the representative of a stream.
   *
   * @param s stream
   * @param parent union-find parent map
   * @return representative stream
   */
  private static StreamInterface find(StreamInterface s, Map<StreamInterface, StreamInterface> parent) {
    StreamInterface root = s;
    while (parent.get(root) != root) {
      root = parent.get(root);
    }
    return root;
  }

  /**
   * Merges two streams into one line, keeping the representative of {@code upstream}.
   *
   * @param downstream stream that is an alias of {@code upstream}
   * @param upstream stream that carries the line
   * @param parent union-find parent map
   */
  private static void union(StreamInterface downstream, StreamInterface upstream,
      Map<StreamInterface, StreamInterface> parent) {
    StreamInterface a = find(downstream, parent);
    StreamInterface b = find(upstream, parent);
    if (a != null && b != null && a != b) {
      parent.put(a, b);
    }
  }

  /**
   * Adds a unique equipment name to the list of a line end.
   *
   * @param map line ends by representative stream
   * @param root representative stream
   * @param name equipment name
   */
  private static void addName(Map<StreamInterface, List<String>> map, StreamInterface root, String name) {
    List<String> names = map.get(root);
    if (names == null) {
      names = new ArrayList<String>();
      map.put(root, names);
    }
    if (!names.contains(name)) {
      names.add(name);
    }
  }

  /**
   * Joins equipment names of one line end.
   *
   * @param names equipment names, may be null
   * @return joined names, or {@link #BATTERY_LIMIT}
   */
  private static String joinNames(List<String> names) {
    if (names == null || names.isEmpty()) {
      return BATTERY_LIMIT;
    }
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < names.size(); i++) {
      if (i > 0) {
        sb.append(" / ");
      }
      sb.append(names.get(i));
    }
    return sb.toString();
  }

  /**
   * Gets the generated line items.
   *
   * @return unmodifiable list of line items
   */
  public List<LineListItem> getItems() {
    return Collections.unmodifiableList(items);
  }

  /**
   * Gets the warnings from the last generation (skipped lines and per-line warnings).
   *
   * @return unmodifiable list of warnings
   */
  public List<String> getWarnings() {
    return Collections.unmodifiableList(warnings);
  }

  /**
   * Captures the settings for a generation.
   *
   * @return screening basis
   */
  private Map<String, Object> currentBasis() {
    Map<String, Object> basis = new LinkedHashMap<String, Object>();
    basis.put("schedule", schedule);
    basis.put("lineNumberPattern", lineNumberPattern);
    basis.put("designPressureRule",
        useNorsokDesignPressure ? "NORSOK P-002 clause 5.2.1"
            : String.format(Locale.ROOT, "max(MOP x %.3f, MOP + %.1f bar)", 1.0 + designPressureMarginFraction,
                designPressureMinimumMarginBar));
    basis.put("designTemperatureMarginC", designTemperatureMarginC);
    basis.put("maximumGasVelocityMPerS", maximumGasVelocityMPerS);
    basis.put("minimumLiquidVelocityMPerS", minimumLiquidVelocityMPerS);
    basis.put("maximumLiquidVelocityMPerS", maximumLiquidVelocityMPerS);
    basis.put("maximumPressureGradientPaPerM", maximumPressureGradientPaPerM);
    basis.put("erosionalVelocityConstant", erosionalVelocityConstant);
    basis.put("maximumErosionalVelocityFraction", maximumErosionalVelocityFraction);
    basis.put("pipeRoughnessM", pipeRoughnessM);
    basis.put("lineNumberPrefix", lineNumberPrefix);
    if (!useNorsokDesignPressure) {
      basis.put("designPressureMarginFraction", designPressureMarginFraction);
      basis.put("designPressureMinimumMarginBar", designPressureMinimumMarginBar);
    }
    return basis;
  }

  /**
   * Returns the line list as JSON with basis, lines and warnings.
   *
   * @return JSON string
   */
  public String toJson() {
    Map<String, Object> root = new LinkedHashMap<String, Object>();
    root.put("basis", generatedBasis == null ? currentBasis() : generatedBasis);
    root.put("lineCount", items.size());
    List<Map<String, Object>> lines = new ArrayList<Map<String, Object>>();
    for (LineListItem item : items) {
      lines.add(item.toMap());
    }
    root.put("lines", lines);
    root.put("warnings", new ArrayList<String>(warnings));
    return new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(root);
  }

  /**
   * Returns the line list as CSV (comma separated, header row, one row per line, decimal point).
   *
   * @return CSV text
   */
  public String toCsv() {
    StringBuilder sb = new StringBuilder();
    sb.append("Line number,Stream,Area,From,To,Service,Operating pressure [bara],Operating temperature [C],"
        + "Mass flow [kg/h],Actual volume flow [m3/h],Density [kg/m3],NPS [in],Schedule,ID [mm],"
        + "Velocity [m/s],Pressure gradient [bar/km],Erosional velocity ratio [-],Design pressure [barg],"
        + "Design temperature [C],Acceptable,Warnings\n");
    for (LineListItem i : items) {
      sb.append(csv(i.lineNumber)).append(',').append(csv(i.streamName)).append(',').append(csv(i.area)).append(',')
          .append(csv(i.fromEquipment)).append(',').append(csv(i.toEquipment)).append(',').append(csv(i.service))
          .append(',').append(num(i.operatingPressureBara, 2)).append(',').append(num(i.operatingTemperatureC, 1))
          .append(',').append(num(i.massFlowKgPerHr, 1)).append(',').append(num(i.actualVolumeFlowM3PerHr, 2))
          .append(',').append(num(i.mixtureDensityKgPerM3, 2)).append(',')
          .append(Double.isNaN(i.nominalPipeSizeInch) ? "" : fmt(i.nominalPipeSizeInch)).append(',')
          .append(csv(i.schedule)).append(',').append(num(i.insideDiameterMm, 1)).append(',')
          .append(num(i.velocityMPerS, 2)).append(',').append(num(i.getPressureGradientBarPerKm(), 3)).append(',')
          .append(num(i.erosionalVelocityRatio, 3)).append(',').append(num(i.designPressureBarg, 1)).append(',')
          .append(num(i.designTemperatureC, 0)).append(',').append(i.acceptable ? "yes" : "no").append(',')
          .append(csv(joinWarnings(i.warnings))).append('\n');
    }
    return sb.toString();
  }

  /**
   * Joins warnings with semicolons.
   *
   * @param list warnings
   * @return joined text
   */
  private static String joinWarnings(List<String> list) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < list.size(); i++) {
      if (i > 0) {
        sb.append("; ");
      }
      sb.append(list.get(i));
    }
    return sb.toString();
  }

  /**
   * Formats a number for CSV.
   *
   * @param value value
   * @param decimals number of decimals
   * @return formatted value, empty for NaN
   */
  private static String num(double value, int decimals) {
    if (Double.isNaN(value) || Double.isInfinite(value)) {
      return "";
    }
    return String.format(Locale.ROOT, "%." + decimals + "f", value);
  }

  /**
   * Quotes a text field for CSV when needed.
   *
   * @param text text
   * @return CSV-safe text
   */
  private static String csv(String text) {
    if (text == null) {
      return "";
    }
    if (text.indexOf(',') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
      return '"' + text.replace("\"", "\"\"") + '"';
    }
    return text;
  }
}

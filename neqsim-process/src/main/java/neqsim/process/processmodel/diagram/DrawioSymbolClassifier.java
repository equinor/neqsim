package neqsim.process.processmodel.diagram;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.separator.Separator;

/**
 * Maps every NeqSim unit operation to a process-flow-diagram role and an ISO-style draw.io symbol.
 *
 * <p>
 * Classification walks the class hierarchy of the unit, so a new subclass inherits the drawing convention of its parent
 * (for example a new {@code Separator} subclass is drawn as a vessel). Rules are keyed by simple class name and checked
 * from the concrete class upwards; package rules and a generic process block are the last resort and are reported with
 * the rule {@code "package"} or {@code "fallback"} so tests can detect unmapped equipment.
 * </p>
 *
 * <p>
 * Four roles exist: {@link Role#EQUIPMENT} is drawn with a symbol, {@link Role#STREAM} is a material stream (drawn as a
 * line, or as a feed terminal when nothing upstream produces it), {@link Role#LOGIC} is a calculation block such as
 * {@code Recycle} or {@code Adjuster} that is bridged by the line it sits on, and {@link Role#NOT_DRAWN} is an analysis
 * or non-process object listed in the drawing notes.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class DrawioSymbolClassifier {
  /**
   * Drawing role of a unit operation.
   */
  public enum Role {
    /** Physical equipment drawn with a symbol. */
    EQUIPMENT,
    /** Material stream; drawn as a line or a feed terminal. */
    STREAM,
    /** Calculation or control block bridged by the process line (Recycle, Adjuster, ...). */
    LOGIC,
    /** Analysis or non-process object; listed in the notes, not drawn. */
    NOT_DRAWN
  }

  /**
   * Result of classifying one unit operation.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class Classification {
    /** Drawing role. */
    private final Role role;

    /** Symbol key, or null when not drawn as equipment. */
    private final String symbol;

    /** Human readable service / equipment type. */
    private final String description;

    /** Identifier of the rule that matched (class name, "package" or "fallback"). */
    private final String rule;

    /**
     * Creates a classification.
     *
     * @param role drawing role
     * @param symbol symbol key or null
     * @param description equipment description
     * @param rule matched rule
     */
    Classification(Role role, String symbol, String description, String rule) {
      this.role = role;
      this.symbol = symbol;
      this.description = description;
      this.rule = rule;
    }

    /**
     * Returns the drawing role.
     *
     * @return role
     */
    public Role getRole() {
      return role;
    }

    /**
     * Returns the symbol key.
     *
     * @return symbol key, or null when the unit is not drawn as equipment
     */
    public String getSymbol() {
      return symbol;
    }

    /**
     * Returns the equipment description used in labels and legends.
     *
     * @return description
     */
    public String getDescription() {
      return description;
    }

    /**
     * Returns the matched rule.
     *
     * @return class name of the rule, {@code "package"} or {@code "fallback"}
     */
    public String getRule() {
      return rule;
    }

    /**
     * Returns a copy with another symbol and rule.
     *
     * @param newSymbol symbol key
     * @param newRule rule identifier
     * @return new classification
     */
    Classification withSymbol(String newSymbol, String newRule) {
      return new Classification(role, newSymbol, description, newRule);
    }

    /**
     * Returns a copy with another symbol, description and rule.
     *
     * @param newSymbol symbol key
     * @param newDescription description
     * @param newRule rule identifier
     * @return new classification
     */
    Classification withSymbol(String newSymbol, String newDescription, String newRule) {
      return new Classification(role, newSymbol, newDescription, newRule);
    }
  }

  /** Rules keyed by simple class name. */
  private static final Map<String, Classification> RULES = new HashMap<String, Classification>();

  /** Human readable legend names of the symbols. */
  private static final Map<String, String> SYMBOL_NAMES = new HashMap<String, String>();

  static {
    // Separation
    equipment("vessel_horizontal", "Separator", "Separator", "TwoPhaseSeparator");
    equipment("vessel_horizontal", "End flash drum", "EndFlash");
    equipment("separator_three_phase", "Three-phase separator", "ThreePhaseSeparator", "BlackOilSeparator");
    equipment("vessel_vertical", "Cryogenic separator", "CryogenicSeparator");
    equipment("scrubber", "Gas scrubber", "GasScrubber", "GasScrubberSimple", "NeqGasScrubber");
    equipment("scrubber", "Three-phase scrubber", "ThreePhaseGasScrubber");
    equipment("hydrocyclone", "Hydrocyclone", "Hydrocyclone");
    equipment("flotation_unit", "Gas flotation unit", "GasFlotationUnit");
    equipment("column_extraction", "Liquid-liquid extractor", "LiquidLiquidExtractor");
    equipment("vessel_conical", "Crystallizer", "Crystallizer");
    equipment("vessel_conical", "Solids separator", "SolidsSeparator");
    equipment("centrifuge", "Centrifuge", "SolidsCentrifuge");
    equipment("filter", "Filter", "Filter", "CharCoalFilter", "SulfurFilter", "PressureFilter", "RotaryVacuumFilter");
    equipment("filter", "Screw press", "ScrewPress");
    equipment("membrane", "Membrane separator", "MembraneSeparator");
    equipment("subsea_separator", "Subsea separation station", "SubseaSeparationStation");
    equipment("package_unit", "Produced water treatment", "ProducedWaterTreatmentTrain");
    // Columns, absorption and adsorption
    equipment("column_packed", "Absorber", "SimpleAbsorber", "SimpleTEGAbsorber", "SimpleAmineAbsorber",
        "RateBasedAbsorber", "AbsorptionColumn");
    equipment("column_packed", "Packed column", "PackedColumn", "RateBasedPackedColumn");
    equipment("column_trays", "Stripper", "StrippingColumn", "WaterStripperColumn");
    equipment("column_trays", "Regenerator", "SimpleAmineRegenerator");
    equipment("column_trays", "Distillation column", "DistillationColumn", "ShortcutDistillationColumn", "ScrubColumn");
    equipment("process_block", "Column stage", "SimpleTray", "ReactiveTray", "VLSolidTray");
    equipment("heater_cooler", "Condenser", "Condenser");
    equipment("reboiler", "Reboiler", "Reboiler", "ReBoiler");
    equipment("adsorber_bed", "Adsorber", "AdsorptionBed", "PressureSwingAdsorptionBed", "SimpleAdsorber");
    equipment("adsorber_bed", "Mercury removal bed", "MercuryRemovalBed");
    equipment("adsorber_bed", "PSA unit", "PSACascade");
    equipment("injection_point", "H2S scavenger injection", "H2SScavenger");
    // Heat transfer
    equipment("heater_cooler", "Heater", "Heater", "NeqHeater", "SteamHeater");
    equipment("heater_cooler", "Cooler", "Cooler", "WaterCooler");
    equipment("air_cooler", "Air cooler", "AirCooler");
    equipment("heat_exchanger", "Heat exchanger", "HeatExchanger");
    equipment("multistream_hx", "Multi-stream heat exchanger", "MultiStreamHeatExchanger", "MultiStreamHeatExchanger2",
        "LNGHeatExchanger");
    equipment("fired_heater", "Fired heater", "FiredHeater", "MultiBurnerFiredHeater");
    equipment("dryer", "Dryer", "Dryer");
    equipment("evaporator", "Evaporator", "MultiEffectEvaporator");
    equipment("boiler_hrsg", "Heat recovery steam generator", "HRSG");
    equipment("heat_exchanger", "Waste heat boiler", "ReactiveWasteHeatBoiler");
    equipment("heater_cooler", "Sulfur condenser", "SulfurCondenser");
    // Machines
    equipment("compressor", "Compressor", "Compressor");
    equipment("compressor", "Compressor train", "CompressorTrain");
    equipment("compressor", "Compressor with minimum-flow spill", "MinimumFlowSpill");
    equipment("expander", "Expander", "Expander", "ExpanderOld");
    equipment("turbo_expander_compressor", "Turbo-expander compressor", "TurboExpanderCompressor",
        "MapTurboExpanderCompressor");
    equipment("pump", "Pump", "Pump");
    equipment("pump", "Electric submersible pump", "ESPPump");
    equipment("pump_positive_displacement", "Sucker-rod pump", "SuckerRodPump");
    equipment("ejector", "Jet pump", "JetPump");
    equipment("ejector", "Ejector", "Ejector");
    equipment("gas_turbine", "Gas turbine", "GasTurbine", "GasTurbineUnit", "GasTurbineVendorPerformance");
    equipment("steam_turbine", "Steam turbine", "SteamTurbine");
    equipment("package_unit", "Combined cycle", "CombinedCycleSystem");
    equipment("subsea_package", "Subsea booster", "SubseaBooster");
    equipment("motor", "Electric motor", "ElectricMotor");
    equipment("generator", "Generator", "Generator", "CommittedEnergyGenerator");
    equipment("gearbox", "Gearbox", "Gearbox");
    equipment("transformer", "Transformer", "Transformer");
    equipment("inverter", "Inverter", "Inverter");
    equipment("process_block", "Prime mover", "PrimeMover");
    equipment("process_block", "Energy converter", "EnergyConverter", "LoadMappedEnergyConverter");
    equipment("process_block", "Thermal utility", "ThermalUtilityConsumer", "ThermalUtilitySource");
    equipment("electrolyzer", "Electrolyzer", "Electrolyzer", "CO2Electrolyzer");
    equipment("electrolyzer", "Fuel cell", "FuelCell");
    equipment("battery", "Battery storage", "BatteryStorage");
    equipment("solar_panel", "Solar panel", "SolarPanel");
    equipment("wind_turbine", "Wind turbine", "WindTurbine", "WindFarm");
    equipment("package_unit", "Power system", "OffshoreEnergySystem", "PlatformPowerSystemUnit");
    // Valves and line items
    equipment("valve", "Valve", "ThrottlingValve");
    equipment("control_valve", "Control valve", "ControlValve", "LevelControlValve", "PressureControlValve");
    equipment("check_valve", "Check valve", "CheckValve");
    equipment("safety_valve", "Safety valve", "SafetyValve", "SafetyReliefValve");
    equipment("rupture_disk", "Rupture disc", "RuptureDisk");
    equipment("actuated_valve", "ESD valve", "ESDValve");
    equipment("actuated_valve", "PSD valve", "PSDValve");
    equipment("actuated_valve", "HIPPS valve", "HIPPSValve");
    equipment("actuated_valve", "Blowdown valve", "BlowdownValve");
    equipment("orifice", "Restriction orifice", "Orifice");
    equipment("orifice", "Pressure drop", "PressureDrop");
    equipment("injection_point", "Chemical injection", "InhibitorInjectionPoint");
    // Mixing, splitting, manifolds
    equipment("junction", "Mixing point", "Mixer", "StaticMixer", "StaticNeqMixer", "StaticPhaseMixer");
    equipment("junction", "Split point", "Splitter");
    equipment("process_block", "Component splitter", "ComponentSplitter");
    equipment("process_block", "Component capture", "ComponentCaptureUnit");
    equipment("package_unit", "Biogas upgrader", "BiogasUpgrader");
    equipment("manifold", "Manifold", "Manifold");
    equipment("subsea_manifold", "Subsea manifold", "SubseaManifold", "PLEM");
    equipment("subsea_manifold", "PLET", "PLET");
    // Reactors, furnaces, flare
    equipment("reactor_fixed_bed", "Reactor", "GibbsReactor", "GibbsReactorCO2", "WaterGasShiftReactor",
        "AmmoniaSynthesisReactor", "CO2ImpurityKineticReactor", "QualifiedCO2ImpurityKineticReactor",
        "SulfurOxidationReactor", "AutothermalReformer", "PartialOxidationReactor", "IronSulfideOxidationSource");
    equipment("reactor_fixed_bed", "Claus converter", "ClausCatalyticConverter", "SubDewPointSulfurReactor");
    equipment("reactor_tubular", "Tubular reactor", "PlugFlowReactor", "CatalyticTubeReformer");
    equipment("reactor_stirred", "Stirred reactor", "StirredTankReactor", "Fermenter", "FermentationReactor",
        "AnaerobicDigester", "EnzymeTreatment");
    equipment("furnace", "Furnace", "FurnaceBurner", "ReformerFurnace", "FiniteRateCombustionReactor",
        "SyngasBurnerZone", "ClausReactionFurnace", "ThermalIncinerator", "BiomassGasifier", "PyrolysisReactor");
    equipment("vessel_vertical", "Quench section", "QuenchSection");
    equipment("package_unit", "Sulfur recovery unit", "SulfurRecoveryUnit", "TailGasTreatmentUnit");
    equipment("flare", "Flare", "Flare", "FlareStack");
    equipment("process_block", "Feedstock preparation", "BioFeedstockPreparation");
    // Storage
    equipment("tank", "Tank", "Tank");
    equipment("tank_cryogenic", "LNG tank", "LNGTank", "LNGAgeingScenario");
    equipment("tank", "Storage cavern", "MountainCavern");
    equipment("vessel_vertical", "Vessel", "VesselDepressurization");
    // Pipelines, wells, reservoirs, networks
    equipment("pipeline", "Pipeline", "Pipeline", "AdiabaticPipe", "AdiabaticTwoPhasePipe", "IncompressiblePipeFlow",
        "MultiphasePipe", "OnePhasePipeLine", "PipeBeggsAndBrills", "PipeGray", "PipeHagedornBrown",
        "PipeMukherjeeAndBrill", "SimpleTPoutPipeline", "TwoFluidPipe", "TwoPhasePipeLine", "VfpPipeline",
        "WaterHammerPipe", "TransientPipe", "TopsidePiping");
    equipment("pipeline", "Flowline", "FlexiblePipe", "SimpleFlowLine", "SubseaJumper");
    equipment("riser", "Riser", "Riser");
    equipment("riser", "Well tubing", "TransientWellbore", "TubingPerformance");
    equipment("well", "Well", "WellFlow", "SubseaWell", "WellSystem");
    equipment("well", "Subsea tree", "SubseaTree");
    equipment("reservoir", "Reservoir", "SimpleReservoir", "ReservoirCVDsim", "ReservoirDiffLibsim", "ReservoirTPsim",
        "MultiCompartmentReservoir");
    equipment("package_unit", "Pipe network", "LoopedPipeNetwork", "PipeFlowNetwork", "WellFlowlineNetwork",
        "FieldWellNetworkProcessUnit");
    // Utility systems and packages
    equipment("package_unit", "Utility system", "FuelGasSystem", "LubeOilSystem", "UtilityAirSystem",
        "ProducedWaterDegassingSystem");
    equipment("package_unit", "Process module", "ProcessModuleBaseClass");
    equipment("package_unit", "Refrigeration system", "RefrigerationSystem");
    equipment("process_block", "Process unit", "NeqSimUnit", "DexpiProcessUnit");
    // Streams
    role(Role.STREAM, "Stream", "Stream", "NeqStream", "EquilibriumStream", "IronIonSaturationStream",
        "ScalePotentialCheckStream", "VirtualStream", "DexpiStream");
    // Calculation and control blocks bridged by the process line
    role(Role.LOGIC, "Recycle", "Recycle");
    role(Role.LOGIC, "Calculation block", "Adjuster", "SetPoint", "Setter", "Calculator", "AntiSurgeCalculator",
        "CompressorShaftCalculator", "SpreadsheetBlock", "MultiVariableAdjuster", "UnisimCalculator", "FlowSetter",
        "FlowRateAdjuster", "GORfitter", "MPFMfitter", "ProductionRateFitter", "MoleFractionControllerUtil",
        "StreamSaturatorUtil", "StreamTransition", "RecycleFlowCoordinator");
    // Analysis and non-process objects
    role(Role.NOT_DRAWN, "Analysis object", "AnnularLeakagePath", "CementDegradationModel",
        "InjectionConformanceMonitor", "SulfurDepositionAnalyser", "IdealGasPipeDecompression",
        "RealGasPipeDecompression", "ReleaseInventory", "NonEquilibriumReleaseInventory", "EnergyNetworkSolver");
    role(Role.NOT_DRAWN, "Non-process item", "Umbilical", "SubseaPowerCable", "MooringSystem", "FloatingSubstructure");

    String[][] names = {{"vessel_horizontal", "Horizontal vessel / separator"},
        {"separator_three_phase", "Three-phase separator (weir)"}, {"vessel_vertical", "Vertical vessel"},
        {"scrubber", "Scrubber with mist eliminator"}, {"vessel_conical", "Vessel with conical bottom"},
        {"hydrocyclone", "Hydrocyclone"}, {"flotation_unit", "Flotation unit"}, {"filter", "Filter"},
        {"centrifuge", "Centrifuge"}, {"membrane", "Membrane module"}, {"adsorber_bed", "Fixed-bed adsorber"},
        {"column_trays", "Column with trays"}, {"column_packed", "Packed column"},
        {"column_extraction", "Extraction column"}, {"heat_exchanger", "Shell and tube heat exchanger"},
        {"heater_cooler", "Heater / cooler"}, {"air_cooler", "Air cooler"}, {"fired_heater", "Fired heater"},
        {"multistream_hx", "Multi-stream heat exchanger"}, {"reboiler", "Kettle reboiler"},
        {"evaporator", "Evaporator"}, {"dryer", "Dryer"}, {"boiler_hrsg", "Heat recovery boiler"}, {"pump", "Pump"},
        {"pump_positive_displacement", "Positive displacement pump"}, {"compressor", "Compressor"},
        {"expander", "Expander / turbine"}, {"turbo_expander_compressor", "Turbo-expander compressor"},
        {"gas_turbine", "Gas turbine"}, {"steam_turbine", "Steam turbine"}, {"ejector", "Ejector / jet pump"},
        {"motor", "Electric motor"}, {"generator", "Generator"}, {"valve", "Valve"}, {"control_valve", "Control valve"},
        {"actuated_valve", "Actuated on/off valve (ESD, HIPPS, PSD, BDV)"}, {"valve_globe", "Globe valve"},
        {"valve_ball", "Ball valve"}, {"valve_butterfly", "Butterfly valve"}, {"valve_three_way", "Three-way valve"},
        {"valve_angle", "Angle valve"}, {"valve_motor", "Motor-operated valve"}, {"valve_solenoid", "Solenoid valve"},
        {"check_valve", "Check valve"}, {"choke_valve", "Adjustable choke"}, {"safety_valve", "Safety valve"},
        {"rupture_disk", "Rupture disc"}, {"orifice", "Restriction orifice"}, {"injection_point", "Chemical injection"},
        {"junction", "Junction (mixing / splitting)"}, {"static_mixer", "Static mixer"}, {"manifold", "Manifold"},
        {"reactor_fixed_bed", "Fixed-bed reactor"}, {"reactor_stirred", "Stirred reactor"},
        {"reactor_tubular", "Tubular reactor"}, {"furnace", "Furnace"}, {"flare", "Flare"}, {"tank", "Tank"},
        {"tank_cryogenic", "Cryogenic tank"}, {"pipeline", "Pipeline"}, {"riser", "Riser / tubing"},
        {"well", "Well / tree"}, {"reservoir", "Reservoir"}, {"subsea_manifold", "Subsea manifold"},
        {"subsea_package", "Subsea package (pump/booster)"}, {"subsea_separator", "Subsea separation station"},
        {"inverter", "Inverter / converter"}, {"electrolyzer", "Electrochemical cell"}, {"battery", "Battery"},
        {"solar_panel", "Solar panel"}, {"wind_turbine", "Wind turbine"}, {"transformer", "Transformer"},
        {"gearbox", "Gearbox"}, {"process_block", "Process unit"}, {"package_unit", "Package / system"},
        {"instrument", "Controller in control system (ISA 5.1)"}, {"instrument_field", "Field instrument (ISA 5.1)"},
        {"pce_request", "PCE request, field (IEC 62424)"},
        {"pce_request_central", "PCE request, control room (IEC 62424)"},
        {"interlock", "Safety / interlock logic (ESD, HIPPS, SIF)"}, {"terminal", "Battery limit"},
        {"offpage_connector", "Off-page connector"}, {"stream_number", "Stream number"}};
    for (String[] pair : names) {
      SYMBOL_NAMES.put(pair[0], pair[1]);
    }
  }

  /**
   * Hidden constructor.
   */
  private DrawioSymbolClassifier() {
  }

  /**
   * Registers an equipment rule.
   *
   * @param symbol symbol key
   * @param description equipment description
   * @param classNames simple class names
   */
  private static void equipment(String symbol, String description, String... classNames) {
    for (String name : classNames) {
      RULES.put(name, new Classification(Role.EQUIPMENT, symbol, description, name));
    }
  }

  /**
   * Registers a non-equipment rule.
   *
   * @param role drawing role
   * @param description description
   * @param classNames simple class names
   */
  private static void role(Role role, String description, String... classNames) {
    for (String name : classNames) {
      RULES.put(name, new Classification(role, null, description, name));
    }
  }

  /**
   * Returns the drawing rules, so that other drawing tools can use the same class-to-symbol map.
   *
   * <p>
   * A unit follows the rule of its own class, or else of its closest superclass with a rule. The process-report
   * drawings read these rules from {@code devtools/psr_templates/equipment_symbols.json}.
   * </p>
   *
   * @return unmodifiable map from simple class name to classification, sorted by class name
   */
  public static Map<String, Classification> getRules() {
    return Collections.unmodifiableMap(new TreeMap<String, Classification>(RULES));
  }

  /**
   * Returns the legend name of a symbol.
   *
   * @param symbol symbol key
   * @return legend name
   */
  public static String getSymbolName(String symbol) {
    String name = SYMBOL_NAMES.get(symbol);
    return name == null ? symbol : name;
  }

  /**
   * Classifies a unit operation by its class hierarchy and, for a few services, its name and orientation.
   *
   * @param unit unit operation
   * @return classification (never null)
   */
  public static Classification classify(ProcessEquipmentInterface unit) {
    Classification dexpi = classifyDexpi(unit);
    if (dexpi != null) {
      return dexpi;
    }
    Classification result = classify(unit.getClass());
    if (result.getRole() != Role.EQUIPMENT) {
      return result;
    }
    String name = unit.getName() == null ? "" : unit.getName().toLowerCase(Locale.ROOT);
    String symbol = result.getSymbol();
    if ("valve".equals(symbol) && name.contains("choke")) {
      return result.withSymbol("choke_valve", "Choke valve", result.getRule() + "+name");
    }
    if (unit instanceof Separator) {
      String orientation = null;
      try {
        orientation = ((Separator) unit).getOrientation();
      } catch (RuntimeException ex) {
        orientation = null;
      }
      boolean vertical = orientation != null && orientation.toLowerCase(Locale.ROOT).startsWith("vert");
      boolean scrubberName = name.contains("scrubber") || name.contains("knock") || name.contains("kod");
      if ("vessel_horizontal".equals(symbol) && scrubberName) {
        return result.withSymbol("scrubber", "Gas scrubber", result.getRule() + "+name");
      }
      if (("vessel_horizontal".equals(symbol) || "separator_three_phase".equals(symbol)) && vertical) {
        return result.withSymbol("vessel_vertical", result.getRule() + "+orientation");
      }
    }
    return result;
  }

  /**
   * Classifies a DEXPI placeholder unit (from {@code DexpiXmlReader}) by its DEXPI class and its mapped NeqSim
   * equipment type. Returns null for other units.
   *
   * @param unit unit operation
   * @return classification or null
   */
  static Classification classifyDexpi(ProcessEquipmentInterface unit) {
    if (!"DexpiProcessUnit".equals(unit.getClass().getSimpleName())) {
      return null;
    }
    String dexpiClass = "";
    String mapped = "";
    try {
      Object value = unit.getClass().getMethod("getDexpiClass").invoke(unit);
      dexpiClass = value == null ? "" : value.toString();
      Object equipment = unit.getClass().getMethod("getMappedEquipment").invoke(unit);
      mapped = equipment == null ? "" : equipment.toString();
    } catch (ReflectiveOperationException ex) {
      return null;
    }
    String description = dexpiClass.isEmpty() ? "DEXPI unit"
        : dexpiClass.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
    description = description.isEmpty() ? description
        : Character.toUpperCase(description.charAt(0)) + description.substring(1);
    String c = dexpiClass.toLowerCase(Locale.ROOT);
    String rule = "DexpiProcessUnit:" + dexpiClass;
    if (c.matches(".*(flange|reducer|spool|coupling|blind|cap|plug|hose|strainer|sightglass|steamtrap|nozzle).*")) {
      return new Classification(Role.NOT_DRAWN, null, description, rule);
    }
    String symbol = null;
    if (c.contains("checkvalve")) {
      symbol = "check_valve";
    } else if (c.contains("safetyvalve") || c.contains("reliefvalve") || c.contains("safetyrelief")) {
      symbol = "safety_valve";
    } else if (c.contains("rupture") || c.contains("burstingdisc")) {
      symbol = "rupture_disk";
    } else if (c.contains("control") && c.contains("valve")) {
      symbol = "control_valve";
    } else if (c.contains("motor") && c.contains("valve")) {
      symbol = "valve_motor";
    } else if (c.contains("solenoid")) {
      symbol = "valve_solenoid";
    } else if (c.contains("operatedvalve") || c.contains("actuated")) {
      symbol = "actuated_valve";
    } else if (c.contains("threeway") || c.contains("3way")) {
      symbol = "valve_three_way";
    } else if (c.contains("angle") && c.contains("valve")) {
      symbol = "valve_angle";
    } else if (c.contains("globevalve")) {
      symbol = "valve_globe";
    } else if (c.contains("ballvalve")) {
      symbol = "valve_ball";
    } else if (c.contains("butterflyvalve")) {
      symbol = "valve_butterfly";
    } else if (c.endsWith("valve")) {
      symbol = "valve";
    } else if (c.contains("reciprocatingpump") || c.contains("gearpump") || c.contains("screwpump")
        || c.contains("displacementpump")) {
      symbol = "pump_positive_displacement";
    } else if (c.contains("aircooled") || c.contains("aircooler")) {
      symbol = "air_cooler";
    } else if (c.contains("heatexchanger")) {
      symbol = "heat_exchanger";
    } else if (c.contains("column") || c.contains("tower")) {
      symbol = c.contains("pack") ? "column_packed" : "column_trays";
    } else if (c.contains("vessel") || c.contains("drum")) {
      symbol = c.contains("vertical") ? "vessel_vertical" : "vessel_horizontal";
    } else if (c.contains("furnace")) {
      symbol = "furnace";
    }
    if (symbol != null) {
      return new Classification(Role.EQUIPMENT, symbol, description, rule);
    }
    Classification byType = RULES.get(mapped);
    if (byType != null && byType.getRole() == Role.EQUIPMENT) {
      return new Classification(Role.EQUIPMENT, byType.getSymbol(), description, rule);
    }
    if (byType != null && byType.getRole() == Role.STREAM) {
      return new Classification(Role.NOT_DRAWN, null, description, rule);
    }
    return new Classification(Role.EQUIPMENT, "process_block", description, rule);
  }

  /**
   * Classifies a unit-operation class by walking its hierarchy.
   *
   * @param type unit-operation class
   * @return classification (never null)
   */
  public static Classification classify(Class<?> type) {
    for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
      Classification rule = RULES.get(c.getSimpleName());
      if (rule != null) {
        return rule;
      }
    }
    String pkg = type.getName().toLowerCase(Locale.ROOT);
    String[][] packages = {{".valve.", "valve", "Valve"}, {".pipeline.", "pipeline", "Pipeline"},
        {".separator.", "vessel_horizontal", "Separator"}, {".reactor.", "reactor_fixed_bed", "Reactor"},
        {".heatexchanger.", "heater_cooler", "Heat exchanger"}, {".compressor.", "compressor", "Compressor"},
        {".pump.", "pump", "Pump"}, {".subsea.", "subsea_package", "Subsea equipment"},
        {".processmodules.", "package_unit", "Process module"}, {".tank.", "tank", "Tank"},
        {".absorber.", "column_packed", "Absorber"}, {".distillation.", "column_trays", "Column"}};
    for (String[] rule : packages) {
      if (pkg.contains(rule[0])) {
        return new Classification(Role.EQUIPMENT, rule[1], rule[2], "package");
      }
    }
    return new Classification(Role.EQUIPMENT, "process_block", type.getSimpleName(), "fallback");
  }
}

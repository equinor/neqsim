package neqsim.process.processmodel.dexpi;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import neqsim.process.processmodel.diagram.ProfessionalPidSymbolLibrary;

/**
 * Generates the DEXPI {@code <ShapeCatalogue>} section with P&amp;ID symbols for process equipment, valves and
 * instruments.
 *
 * <p>
 * Each shape is drawn using DEXPI graphical primitives (Circle, PolyLine, TrimmedCurve) in a local coordinate system
 * centered at (0,0). Equipment elements reference these shapes via the {@code ComponentName} attribute.
 * </p>
 *
 * <p>
 * Vessels, compressor, pump, exchanger and the gate, check, control, shutdown and relief valves use the artwork of
 * {@link ProfessionalPidSymbolLibrary}; the other shapes are drawn here. They follow common P&amp;ID practice in the
 * style of ISO 10628-2 and ISA-5.1 but have <b>not been verified against either standard</b>, so
 * {@code SymbolRegistrationNumberAssignmentClass} is left empty. {@link #port(String, boolean, int, int)} gives the
 * points where piping meets each symbol.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class DexpiShapeCatalog {

  /** Shape name for vertical separators / vessels with dished heads. */
  static final String SEPARATOR_SHAPE = "VERTICAL_SEPARATOR_SHAPE";
  /** Shape name for three-phase separators. */
  static final String THREE_PHASE_SEPARATOR_SHAPE = "THREE_PHASE_SEPARATOR_SHAPE";
  /** Shape name for centrifugal compressors. */
  static final String COMPRESSOR_SHAPE = "CENTRIFUGAL_COMPRESSOR_SHAPE";
  /** Shape name for centrifugal pumps. */
  static final String PUMP_SHAPE = "CENTRIFUGAL_PUMP_SHAPE";
  /** Shape name for air coolers. */
  static final String COOLER_SHAPE = "AIR_COOLED_HEAT_EXCHANGER_SHAPE";
  /** Shape name for fired heaters. */
  static final String HEATER_SHAPE = "FIRED_HEATER_SHAPE";
  /** Shape name for shell-and-tube heat exchangers. */
  static final String HEAT_EXCHANGER_SHAPE = "SHELL_AND_TUBE_HEAT_EXCHANGER_SHAPE";
  /** Shape name for storage tanks / atmospheric vessels. */
  static final String TANK_SHAPE = "STORAGE_TANK_SHAPE";
  /** Shape name for filters / strainers. */
  static final String FILTER_SHAPE = "FILTER_SHAPE";
  /** Shape name for globe valves. */
  static final String GLOBE_VALVE_SHAPE = "GLOBE_VALVE_SHAPE";
  /** Shape name for gate valves. */
  static final String GATE_VALVE_SHAPE = "GATE_VALVE_SHAPE";
  /** Shape name for ball valves. */
  static final String BALL_VALVE_SHAPE = "BALL_VALVE_SHAPE";
  /** Shape name for check/non-return valves. */
  static final String CHECK_VALVE_SHAPE = "CHECK_VALVE_SHAPE";
  /** Shape name for rupture discs. */
  static final String RUPTURE_DISC_SHAPE = "RUPTURE_DISC_SHAPE";
  /** Shape name for butterfly valves. */
  static final String BUTTERFLY_VALVE_SHAPE = "BUTTERFLY_VALVE_SHAPE";
  /** Shape name for expanders / turbines. */
  static final String EXPANDER_SHAPE = "EXPANDER_TURBINE_SHAPE";
  /** Shape name for mixers. */
  static final String MIXER_SHAPE = "MIXER_SHAPE";
  /** Shape name for splitters. */
  static final String SPLITTER_SHAPE = "SPLITTER_SHAPE";
  /** Shape name for nozzles. */
  static final String NOZZLE_SHAPE = "NOZZLE_SHAPE";
  /** Shape name for generic equipment. */
  static final String GENERIC_EQUIPMENT_SHAPE = "GENERIC_EQUIPMENT_SHAPE";
  /** Shape name for distillation/tray columns. */
  static final String DISTILLATION_COLUMN_SHAPE = "DISTILLATION_COLUMN_SHAPE";
  /** Shape name for safety/relief valves. */
  static final String RELIEF_VALVE_SHAPE = "RELIEF_VALVE_SHAPE";
  /** Shape name for solenoid valve actuator symbol (ISA 5.1). */
  static final String SOLENOID_SHAPE = "SOLENOID_VALVE_SHAPE";
  /** Shape name for utility connection point (instrument air, steam, etc.). */
  static final String UTILITY_SUPPLY_SHAPE = "UTILITY_SUPPLY_SHAPE";
  /** Shape name for field-mounted instrument bubble (ISA 5.1). */
  static final String INSTRUMENT_BUBBLE_FIELD_SHAPE = "INSTRUMENTATION_BUBBLE_SHAPE_FIELD";
  /** Shape name for central/panel-mounted instrument bubble (ISA 5.1). */
  static final String INSTRUMENT_BUBBLE_CENTRAL_SHAPE = "INSTRUMENTATION_BUBBLE_SHAPE_CENTRAL";

  /** Shape name for actuated on/off (shutdown and blowdown) valves. */
  static final String ACTUATED_VALVE_SHAPE = "ACTUATED_VALVE_SHAPE";
  /** Shape name for control valves with a diaphragm actuator. */
  static final String CONTROL_VALVE_SHAPE = "CONTROL_VALVE_SHAPE";

  /** Distance from the centre to a piping port for shapes without a defined outline. */
  private static final double DEFAULT_PORT_X = 18.0;
  /** Width of the vertical vessel. */
  private static final double VESSEL_WIDTH = 20.0;
  /** Height of the vertical vessel. */
  private static final double VESSEL_HEIGHT = 30.0;
  /** Width of the horizontal vessel. */
  private static final double DRUM_WIDTH = 32.0;
  /** Height of the horizontal vessel. */
  private static final double DRUM_HEIGHT = 26.0;

  /** Standard line weight for instrument outlines. */
  private static final String INSTRUMENT_LINE_WEIGHT = "0.2";
  /** Instrument outline colour R (green). */
  private static final String INSTRUMENT_COLOR_R = "0";
  /** Instrument outline colour G (green). */
  private static final String INSTRUMENT_COLOR_G = "0.501960784";
  /** Instrument outline colour B. */
  private static final String INSTRUMENT_COLOR_B = "0";

  /** Standard line weight for equipment outlines. */
  private static final String LINE_WEIGHT = "0.3";
  /** Standard line color R component (dark red per DEXPI convention). */
  private static final String COLOR_R = "0.501960784";
  /** Standard line color G component. */
  private static final String COLOR_G = "0";
  /** Standard line color B component. */
  private static final String COLOR_B = "0";

  private DexpiShapeCatalog() {
  }

  /**
   * Returns where piping meets a symbol, relative to its centre with y upwards and before scaling.
   *
   * @param shapeName catalogue ComponentName, or null
   * @param inlet true for an inlet port, false for an outlet port
   * @param index port number, starting at zero
   * @param count number of ports on that side
   * @return offset {@code {dx, dy}}
   */
  static double[] port(String shapeName, boolean inlet, int index, int count) {
    String shape = shapeName == null ? "" : shapeName;
    double sign = inlet ? -1.0 : 1.0;
    if (MIXER_SHAPE.equals(shape) || SPLITTER_SHAPE.equals(shape)) {
      return new double[] {0.0, evenSpread(index, count)};
    }
    if (RELIEF_VALVE_SHAPE.equals(shape)) {
      // Angle valve: the inlet elbows up into the lower connection
      return inlet ? new double[] {-6.0, -6.0} : new double[] {5.0, 0.0};
    }
    double y = inlet ? evenSpread(index, count) : outletHeight(index, count);
    if (SEPARATOR_SHAPE.equals(shape)) {
      double radius = VESSEL_WIDTH / 2.0;
      double head = Math.max(0.0, Math.abs(y) - (VESSEL_HEIGHT / 2.0 - radius));
      return new double[] {sign * Math.sqrt(radius * radius - head * head), y};
    }
    if (THREE_PHASE_SEPARATOR_SHAPE.equals(shape)) {
      double radius = DRUM_HEIGHT / 2.0;
      return new double[] {sign * (DRUM_WIDTH / 2.0 - radius + Math.sqrt(radius * radius - y * y)), y};
    }
    return new double[] {sign * halfWidth(shape), y};
  }

  /**
   * Spreads ports evenly from +8 to -8.
   *
   * @param index port number
   * @param count number of ports
   * @return port height
   */
  private static double evenSpread(int index, int count) {
    return count <= 1 ? 0.0 : 8.0 - 16.0 * index / (count - 1);
  }

  /**
   * Outlet heights; three outlets are gas, oil and water from the top.
   *
   * @param index port number
   * @param count number of ports
   * @return port height
   */
  private static double outletHeight(int index, int count) {
    if (count == 3) {
      return index == 0 ? 8.0 : index == 1 ? -4.0 : -12.0;
    }
    return evenSpread(index, count);
  }

  /**
   * Half width of a symbol at its piping ports.
   *
   * @param shape catalogue ComponentName
   * @return half width
   */
  private static double halfWidth(String shape) {
    switch (shape) {
    case DISTILLATION_COLUMN_SHAPE:
    case GENERIC_EQUIPMENT_SHAPE:
      return 10.0;
    case COMPRESSOR_SHAPE:
    case PUMP_SHAPE:
    case EXPANDER_SHAPE:
    case "GENERAL_COMPRESSOR_SHAPE":
      return 7.5;
    case COOLER_SHAPE:
    case HEATER_SHAPE:
      return 12.0;
    case HEAT_EXCHANGER_SHAPE:
    case "GENERAL_HEAT_EXCHANGER_SHAPE":
    case FILTER_SHAPE:
      return 8.0;
    case TANK_SHAPE:
      return 12.5;
    case GLOBE_VALVE_SHAPE:
    case GATE_VALVE_SHAPE:
    case BALL_VALVE_SHAPE:
    case BUTTERFLY_VALVE_SHAPE:
    case CHECK_VALVE_SHAPE:
    case ACTUATED_VALVE_SHAPE:
    case CONTROL_VALVE_SHAPE:
    case "GENERAL_VALVE_SHAPE":
      return 5.0;
    case RUPTURE_DISC_SHAPE:
      return 2.0;
    default:
      return DEFAULT_PORT_X;
    }
  }

  /**
   * Appends a shape drawn with the professional symbol library.
   *
   * @param document catalogue document
   * @param catalogue shape catalogue
   * @param tagName element tag
   * @param id shape id
   * @param name ComponentName
   * @param family library family
   * @param width symbol width
   * @param height symbol body height
   * @return the appended shape, for additional strokes
   */
  private static Element appendLibraryShape(Document document, Element catalogue, String tagName, String id,
      String name, ProfessionalPidSymbolLibrary.Family family, double width, double height) {
    Element shape = createShapeElement(document, tagName, id, name);
    for (ProfessionalPidSymbolLibrary.Stroke stroke : ProfessionalPidSymbolLibrary.outline(family, width, height)) {
      appendPolyLine(document, shape, stroke.points());
      if (stroke.filled()) {
        ((Element) shape.getLastChild()).setAttribute("Filled", "Solid");
      }
    }
    catalogue.appendChild(shape);
    return shape;
  }

  /**
   * Appends a complete {@code <ShapeCatalogue>} element to the given parent.
   *
   * @param document the XML document
   * @param parent the parent element (PlantModel root)
   */
  static void appendShapeCatalogue(Document document, Element parent) {
    Element catalogue = document.createElement("ShapeCatalogue");
    catalogue.setAttribute("Name", "Shapes");

    ProfessionalPidSymbolLibrary.Family exchanger = ProfessionalPidSymbolLibrary.Family.HEAT_EXCHANGER;
    ProfessionalPidSymbolLibrary.Family compressor = ProfessionalPidSymbolLibrary.Family.COMPRESSOR;
    Element vessel = appendLibraryShape(document, catalogue, "Equipment", "TaggedPlantItemShape-Sep", SEPARATOR_SHAPE,
        ProfessionalPidSymbolLibrary.Family.VERTICAL_VESSEL, VESSEL_WIDTH, VESSEL_HEIGHT);
    // Mist eliminator
    appendPolyLine(document, vessel, new double[][] {{-9.5, 11}, {9.5, 11}, {-9.5, 9}, {9.5, 9}, {-9.5, 11}});
    Element drum = appendLibraryShape(document, catalogue, "Equipment", "TaggedPlantItemShape-3PSep",
        THREE_PHASE_SEPARATOR_SHAPE, ProfessionalPidSymbolLibrary.Family.HORIZONTAL_VESSEL, DRUM_WIDTH, DRUM_HEIGHT);
    // Weir
    appendPolyLine(document, drum, new double[][] {{4, -DRUM_HEIGHT / 2.0}, {4, -2}});
    appendLibraryShape(document, catalogue, "Equipment", "TaggedPlantItemShape-Comp", COMPRESSOR_SHAPE, compressor, 15,
        15);
    appendLibraryShape(document, catalogue, "Equipment", "TaggedPlantItemShape-Pump", PUMP_SHAPE,
        ProfessionalPidSymbolLibrary.Family.PUMP, 15, 15);
    appendCoolerShape(document, catalogue);
    appendHeaterShape(document, catalogue);
    appendLibraryShape(document, catalogue, "Equipment", "TaggedPlantItemShape-HX", HEAT_EXCHANGER_SHAPE, exchanger, 16,
        16);
    appendLibraryShape(document, catalogue, "Equipment", "TaggedPlantItemShape-GeneralHX",
        "GENERAL_HEAT_EXCHANGER_SHAPE", exchanger, 16, 16);
    appendLibraryShape(document, catalogue, "Equipment", "TaggedPlantItemShape-GeneralCompressor",
        "GENERAL_COMPRESSOR_SHAPE", compressor, 15, 15);
    Element valve = createShapeElement(document, "PipingComponent", "PipingComponentShape-GeneralValve",
        "GENERAL_VALVE_SHAPE");
    appendPolyLine(document, valve, new double[][] {{-5, 2.5}, {5, -2.5}, {5, 2.5}, {-5, -2.5}, {-5, 2.5}});
    catalogue.appendChild(valve);
    appendTankShape(document, catalogue);
    appendFilterShape(document, catalogue);
    appendGlobeValveShape(document, catalogue);
    appendLibraryShape(document, catalogue, "PipingComponent", "PipingComponentShape-GtV", GATE_VALVE_SHAPE,
        ProfessionalPidSymbolLibrary.Family.ISOLATION_VALVE, 10, 5);
    appendBallValveShape(document, catalogue);
    appendLibraryShape(document, catalogue, "PipingComponent", "PipingComponentShape-CV", CHECK_VALVE_SHAPE,
        ProfessionalPidSymbolLibrary.Family.CHECK_VALVE, 10, 5);
    appendButterflyValveShape(document, catalogue);
    appendRuptureDiscShape(document, catalogue);
    appendExpanderShape(document, catalogue);
    appendMixerShape(document, catalogue);
    appendSplitterShape(document, catalogue);
    appendNozzleShape(document, catalogue);
    appendDistillationColumnShape(document, catalogue);
    Element relief = appendLibraryShape(document, catalogue, "PipingComponent", "PipingComponentShape-RV",
        RELIEF_VALVE_SHAPE, ProfessionalPidSymbolLibrary.Family.RELIEF_VALVE, 10, 5);
    appendPolyLine(document, relief, new double[][] {{-6, -6}, {0, -6}, {0, -2.5}});
    appendSolenoidShape(document, catalogue);
    appendUtilitySupplyShape(document, catalogue);
    appendGenericEquipmentShape(document, catalogue);
    appendInstrumentBubbleFieldShape(document, catalogue);
    appendInstrumentBubbleCentralShape(document, catalogue);
    appendLibraryShape(document, catalogue, "PipingComponent", "PipingComponentShape-AV", ACTUATED_VALVE_SHAPE,
        ProfessionalPidSymbolLibrary.Family.SHUTDOWN_VALVE, 10, 5);
    appendLibraryShape(document, catalogue, "PipingComponent", "PipingComponentShape-CtV", CONTROL_VALVE_SHAPE,
        ProfessionalPidSymbolLibrary.Family.CONTROL_VALVE, 10, 5);

    parent.appendChild(catalogue);
  }

  /**
   * Returns the DEXPI ComponentName for a given NeqSim DEXPI component class.
   *
   * @param componentClass the DEXPI ComponentClass string
   * @return the shape ComponentName, or null if no specific shape is defined
   */
  static String getShapeName(String componentClass) {
    if (componentClass == null) {
      return GENERIC_EQUIPMENT_SHAPE;
    }
    switch (componentClass) {
    case "Separator":
      return SEPARATOR_SHAPE;
    case "ThreePhaseSeparator":
      return THREE_PHASE_SEPARATOR_SHAPE;
    case "Compressor":
      return "GENERAL_COMPRESSOR_SHAPE";
    case "CentrifugalCompressor":
      return COMPRESSOR_SHAPE;
    case "CentrifugalPump":
      return PUMP_SHAPE;
    case "AirCoolingSystem":
      return COOLER_SHAPE;
    case "FiredHeater":
      return HEATER_SHAPE;
    case "HeatExchanger":
      return "GENERAL_HEAT_EXCHANGER_SHAPE";
    case "ShellAndTubeHeatExchanger":
      return HEAT_EXCHANGER_SHAPE;
    case "Tank":
      return TANK_SHAPE;
    case "Filter":
      return FILTER_SHAPE;
    case "OperatedValve":
      return "GENERAL_VALVE_SHAPE";
    case "GlobeValve":
      return GLOBE_VALVE_SHAPE;
    case "GateValve":
      return GATE_VALVE_SHAPE;
    case "BallValve":
      return BALL_VALVE_SHAPE;
    case "CheckValve":
      return CHECK_VALVE_SHAPE;
    case "SafetyValveOrFitting":
      return RELIEF_VALVE_SHAPE;
    case "RuptureDisc":
      return RUPTURE_DISC_SHAPE;

    case "ButterflyValve":
      return BUTTERFLY_VALVE_SHAPE;
    case "Expander":
      return EXPANDER_SHAPE;
    case "DistillationColumn":
      return DISTILLATION_COLUMN_SHAPE;
    case "Mixer":
      return MIXER_SHAPE;
    case "Splitter":
      return SPLITTER_SHAPE;
    default:
      return GENERIC_EQUIPMENT_SHAPE;
    }
  }

  // --- Air-cooled heat exchanger (tube in box with fan below) ---

  private static void appendCoolerShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "Equipment", "TaggedPlantItemShape-Cooler", COOLER_SHAPE);
    appendPolyLine(document, shape, new double[][] {{-12, 5}, {12, 5}, {12, -5}, {-12, -5}, {-12, 5}});
    appendPolyLine(document, shape,
        new double[][] {{-12, 0}, {-8, 0}, {-6, 3}, {-2, -3}, {2, 3}, {6, -3}, {8, 0}, {12, 0}});
    appendPolyLine(document, shape, new double[][] {{-5, -7}, {5, -10}, {5, -7}, {-5, -10}, {-5, -7}});
    catalogue.appendChild(shape);
  }

  // --- Fired heater (rectangle with flame) ---

  private static void appendHeaterShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "Equipment", "TaggedPlantItemShape-Heater", HEATER_SHAPE);
    appendPolyLine(document, shape, new double[][] {{-12, 8}, {12, 8}, {12, -8}, {-12, -8}, {-12, 8}});
    appendPolyLine(document, shape, new double[][] {{-6, -8}, {-3, -3}, {0, -8}, {3, -3}, {6, -8}});
    catalogue.appendChild(shape);
  }

  // --- Storage tank / atmospheric vessel (cylinder, flat top + bottom) ---

  private static void appendTankShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "Equipment", "TaggedPlantItemShape-Tank", TANK_SHAPE);
    // Flat-bottom cylindrical storage tank: straight sides, flat base, shallow dished roof
    appendPolyLine(document, shape, new double[][] {{-12.5, 12}, {-12.5, -12}, {12.5, -12}, {12.5, 12}});
    // Shallow curved roof
    appendTrimmedCurve(document, shape, 54.51065674988614, 125.48934325011386, 21.53125, 0, -5.53125);
    // Liquid level line
    appendPolyLine(document, shape, new double[][] {{-12.5, -2}, {12.5, -2}});
    catalogue.appendChild(shape);
  }

  // --- Filter / strainer (rectangle with diagonal mesh) ---

  private static void appendFilterShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "Equipment", "TaggedPlantItemShape-Filter", FILTER_SHAPE);
    // Rectangular body
    appendPolyLine(document, shape, new double[][] {{-8, 10}, {8, 10}, {8, -10}, {-8, -10}, {-8, 10}});
    // Diagonal filter element (mesh) line across the body
    appendPolyLine(document, shape, new double[][] {{-8, 10}, {8, -10}});
    catalogue.appendChild(shape);
  }

  // --- Globe valve (bowtie + filled center dot) ---

  private static void appendGlobeValveShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "PipingComponent", "PipingComponentShape-GV", GLOBE_VALVE_SHAPE);
    // Bowtie
    appendPolyLine(document, shape, new double[][] {{-5, 2.5}, {5, -2.5}, {5, 2.5}, {-5, -2.5}, {-5, 2.5}});
    appendCircle(document, shape, 1.25, 0, 0, true);
    catalogue.appendChild(shape);
  }

  // --- Ball valve (bowtie with center line) ---

  private static void appendBallValveShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "PipingComponent", "PipingComponentShape-BV", BALL_VALVE_SHAPE);
    // Bowtie
    appendPolyLine(document, shape, new double[][] {{-5, 2.5}, {5, -2.5}, {5, 2.5}, {-5, -2.5}, {-5, 2.5}});
    // Open circle: the ball
    appendCircle(document, shape, 1.5, 0, 0, false);
    catalogue.appendChild(shape);
  }

  /**
   * Appends the rupture disc symbol.
   *
   * @param document catalogue document
   * @param catalogue shape catalogue
   */
  private static void appendRuptureDiscShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "PipingComponent", "PipingComponentShape-RD", RUPTURE_DISC_SHAPE);
    // Two holder flanges and a domed disc bulging towards the outlet
    appendPolyLine(document, shape, new double[][] {{-2, -5}, {-2, 5}});
    appendPolyLine(document, shape, new double[][] {{2, -5}, {2, 5}});
    appendPolyLine(document, shape, new double[][] {{-2, -4}, {0, -2}, {1, 0}, {0, 2}, {-2, 4}});
    catalogue.appendChild(shape);
  }

  // --- Butterfly valve (bowtie with open circle) ---

  private static void appendButterflyValveShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "PipingComponent", "PipingComponentShape-BtV", BUTTERFLY_VALVE_SHAPE);
    // Two faces, the disc across the bore and its shaft
    appendPolyLine(document, shape, new double[][] {{-5, -2.5}, {-5, 2.5}});
    appendPolyLine(document, shape, new double[][] {{5, -2.5}, {5, 2.5}});
    appendPolyLine(document, shape, new double[][] {{-5, -2.5}, {5, 2.5}});
    appendCircle(document, shape, 0.8, 0, 0, true);
    catalogue.appendChild(shape);
  }

  // --- Expander / turbine (opposing triangles) ---

  private static void appendExpanderShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "Equipment", "TaggedPlantItemShape-Exp", EXPANDER_SHAPE);
    // Expanding trapezoid shape
    appendPolyLine(document, shape, new double[][] {{-7.5, 3}, {7.5, 7.5}, {7.5, -7.5}, {-7.5, -3}, {-7.5, 3}});
    catalogue.appendChild(shape);
  }

  // --- Mixer (piping junction) ---

  private static void appendMixerShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "Equipment", "TaggedPlantItemShape-Mix", MIXER_SHAPE);
    appendCircle(document, shape, 1.0, 0, 0, true);
    catalogue.appendChild(shape);
  }

  // --- Splitter (branch header) ---

  private static void appendSplitterShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "Equipment", "TaggedPlantItemShape-Spl", SPLITTER_SHAPE);
    appendPolyLine(document, shape, new double[][] {{0, -8}, {0, 8}});
    appendCircle(document, shape, 1.0, 0, 0, true);
    catalogue.appendChild(shape);
  }

  // --- Nozzle ---

  private static void appendNozzleShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "Nozzle", "NozzleShape-1", NOZZLE_SHAPE);
    // A tick across the pipe where it joins the equipment
    appendPolyLine(document, shape, new double[][] {{0, 2}, {0, -2}});
    catalogue.appendChild(shape);
  }

  // --- Distillation / tray column (tall vessel with tray lines) ---

  private static void appendDistillationColumnShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "Equipment", "TaggedPlantItemShape-Col", DISTILLATION_COLUMN_SHAPE);
    // Tall vertical vessel outline (taller than separator, aspect ~3:1)
    appendPolyLine(document, shape, new double[][] {{10, -20}, {10, 20}});
    appendTrimmedCurve(document, shape, 61.93, 118.07, 21.25, 0, -13.75);
    appendPolyLine(document, shape, new double[][] {{-10, 20}, {-10, -20}});
    appendTrimmedCurve(document, shape, 241.93, 298.07, 21.25, 0, 13.75);
    // Internal tray lines (horizontal lines representing trays)
    appendPolyLine(document, shape, new double[][] {{-8, 12}, {8, 12}});
    appendPolyLine(document, shape, new double[][] {{-8, 6}, {8, 6}});
    appendPolyLine(document, shape, new double[][] {{-8, 0}, {8, 0}});
    appendPolyLine(document, shape, new double[][] {{-8, -6}, {8, -6}});
    appendPolyLine(document, shape, new double[][] {{-8, -12}, {8, -12}});
    catalogue.appendChild(shape);
  }

  // --- Solenoid valve actuator (ISA 5.1: diamond with 'S') ---

  private static void appendSolenoidShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "PipingComponent", "PipingComponentShape-SOV", SOLENOID_SHAPE);
    // Diamond outline representing solenoid actuator
    appendPolyLine(document, shape, new double[][] {{0, 3}, {3, 0}, {0, -3}, {-3, 0}, {0, 3}});
    // Vertical line inside diamond (coil symbol)
    appendPolyLine(document, shape, new double[][] {{0, -1.5}, {0, 1.5}});
    catalogue.appendChild(shape);
  }

  // --- Utility supply connection point (circle with arrow) ---

  private static void appendUtilitySupplyShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "Equipment", "TaggedPlantItemShape-Util", UTILITY_SUPPLY_SHAPE);
    // Small circle with incoming arrow representing utility connection
    appendCircle(document, shape, 3.0, 0, 0, false);
    // Arrow entering from left
    appendPolyLine(document, shape, new double[][] {{-7, 0}, {-3, 0}});
    appendPolyLine(document, shape, new double[][] {{-5, 1.5}, {-3, 0}, {-5, -1.5}});
    catalogue.appendChild(shape);
  }

  // --- Generic equipment (simple rectangle) ---

  private static void appendGenericEquipmentShape(Document document, Element catalogue) {
    Element shape = createShapeElement(document, "Equipment", "TaggedPlantItemShape-Gen", GENERIC_EQUIPMENT_SHAPE);
    appendPolyLine(document, shape, new double[][] {{-10, 7.5}, {10, 7.5}, {10, -7.5}, {-10, -7.5}, {-10, 7.5}});
    catalogue.appendChild(shape);
  }

  // --- Instrument bubble (ISA 5.1, field-mounted: stadium/pill shape, no centre line) ---

  private static void appendInstrumentBubbleFieldShape(Document document, Element catalogue) {
    Element shape = document.createElement("ProcessInstrumentationFunction");
    shape.setAttribute("ID", "ProcessInstrumentationFunctionShape-Field");
    shape.setAttribute("ComponentName", INSTRUMENT_BUBBLE_FIELD_SHAPE);

    Element genericAttributes = document.createElement("GenericAttributes");
    genericAttributes.setAttribute("Set", "DexpiAttributes");
    genericAttributes.setAttribute("Number", "1");
    Element attr = document.createElement("GenericAttribute");
    attr.setAttribute("Name", "SymbolRegistrationNumberAssignmentClass");
    attr.setAttribute("AttributeURI", "http://sandbox.dexpi.org/rdl/SymbolRegistrationNumberAssignmentClass");
    attr.setAttribute("Format", "string");
    genericAttributes.appendChild(attr);
    shape.appendChild(genericAttributes);

    // Top horizontal line
    appendInstrumentPolyLine(document, shape, new double[][] {{-3, 3.75}, {3, 3.75}});
    // Left semicircle (90-270)
    appendInstrumentTrimmedCurve(document, shape, 90, 270, 3.75, -3, 0);
    // Bottom horizontal line
    appendInstrumentPolyLine(document, shape, new double[][] {{-3, -3.75}, {3, -3.75}});
    // Right semicircle (270-90)
    appendInstrumentTrimmedCurve(document, shape, 270, 90, 3.75, 3, 0);

    catalogue.appendChild(shape);
  }

  // --- Instrument bubble (ISA 5.1, central/panel-mounted: stadium with centre line) ---

  private static void appendInstrumentBubbleCentralShape(Document document, Element catalogue) {
    Element shape = document.createElement("ProcessInstrumentationFunction");
    shape.setAttribute("ID", "ProcessInstrumentationFunctionShape-Central");
    shape.setAttribute("ComponentName", INSTRUMENT_BUBBLE_CENTRAL_SHAPE);

    Element genericAttributes = document.createElement("GenericAttributes");
    genericAttributes.setAttribute("Set", "DexpiAttributes");
    genericAttributes.setAttribute("Number", "1");
    Element attr = document.createElement("GenericAttribute");
    attr.setAttribute("Name", "SymbolRegistrationNumberAssignmentClass");
    attr.setAttribute("AttributeURI", "http://sandbox.dexpi.org/rdl/SymbolRegistrationNumberAssignmentClass");
    attr.setAttribute("Format", "string");
    genericAttributes.appendChild(attr);
    shape.appendChild(genericAttributes);

    // Top horizontal line
    appendInstrumentPolyLine(document, shape, new double[][] {{-3, 3.75}, {3, 3.75}});
    // Left semicircle (90-270)
    appendInstrumentTrimmedCurve(document, shape, 90, 270, 3.75, -3, 0);
    // Bottom horizontal line
    appendInstrumentPolyLine(document, shape, new double[][] {{-3, -3.75}, {3, -3.75}});
    // Right semicircle (270-90)
    appendInstrumentTrimmedCurve(document, shape, 270, 90, 3.75, 3, 0);
    // Centre divider line (distinguishes central from field)
    appendInstrumentPolyLine(document, shape, new double[][] {{-6.75, 0}, {6.75, 0}});

    catalogue.appendChild(shape);
  }

  /**
   * Appends a PolyLine with instrument presentation (green, 0.2 weight).
   *
   * @param document the XML document
   * @param parent the parent element
   * @param coords array of [x, y] coordinate pairs
   */
  private static void appendInstrumentPolyLine(Document document, Element parent, double[][] coords) {
    Element polyLine = document.createElement("PolyLine");
    polyLine.setAttribute("NumPoints", String.valueOf(coords.length));
    Element presentation = document.createElement("Presentation");
    presentation.setAttribute("LineType", "0");
    presentation.setAttribute("LineWeight", INSTRUMENT_LINE_WEIGHT);
    presentation.setAttribute("R", INSTRUMENT_COLOR_R);
    presentation.setAttribute("G", INSTRUMENT_COLOR_G);
    presentation.setAttribute("B", INSTRUMENT_COLOR_B);
    polyLine.appendChild(presentation);
    for (double[] coord : coords) {
      Element coordinate = document.createElement("Coordinate");
      coordinate.setAttribute("X", String.valueOf(coord[0]));
      coordinate.setAttribute("Y", String.valueOf(coord[1]));
      polyLine.appendChild(coordinate);
    }
    parent.appendChild(polyLine);
  }

  /**
   * Appends a TrimmedCurve (arc) with instrument presentation (green, 0.2 weight).
   *
   * @param document the XML document
   * @param parent the parent element
   * @param startAngle arc start angle in degrees
   * @param endAngle arc end angle in degrees
   * @param radius the circle radius
   * @param cx center X
   * @param cy center Y
   */
  private static void appendInstrumentTrimmedCurve(Document document, Element parent, double startAngle,
      double endAngle, double radius, double cx, double cy) {
    Element trimmedCurve = document.createElement("TrimmedCurve");
    trimmedCurve.setAttribute("StartAngle", String.valueOf(startAngle));
    trimmedCurve.setAttribute("EndAngle", String.valueOf(endAngle));
    Element circle = document.createElement("Circle");
    circle.setAttribute("Radius", String.valueOf(radius));
    Element presentation = document.createElement("Presentation");
    presentation.setAttribute("LineType", "0");
    presentation.setAttribute("LineWeight", INSTRUMENT_LINE_WEIGHT);
    presentation.setAttribute("R", INSTRUMENT_COLOR_R);
    presentation.setAttribute("G", INSTRUMENT_COLOR_G);
    presentation.setAttribute("B", INSTRUMENT_COLOR_B);
    circle.appendChild(presentation);
    Element position = document.createElement("Position");
    Element location = document.createElement("Location");
    location.setAttribute("X", String.valueOf(cx));
    location.setAttribute("Y", String.valueOf(cy));
    location.setAttribute("Z", "0");
    position.appendChild(location);
    appendAxisAndReference(document, position);
    circle.appendChild(position);
    trimmedCurve.appendChild(circle);
    parent.appendChild(trimmedCurve);
  }

  // ========================= Helper methods =========================

  /**
   * Creates a shape element with ComponentName and an empty symbol registration number.
   *
   * @param document the XML document
   * @param tagName the XML element tag (Equipment, PipingComponent, Nozzle)
   * @param id the shape element ID
   * @param componentName the ComponentName attribute
   * @return the created element
   */
  private static Element createShapeElement(Document document, String tagName, String id, String componentName) {
    Element shape = document.createElement(tagName);
    shape.setAttribute("ID", id);
    shape.setAttribute("ComponentName", componentName);

    Element genericAttributes = document.createElement("GenericAttributes");
    genericAttributes.setAttribute("Set", "DexpiAttributes");
    genericAttributes.setAttribute("Number", "1");
    Element attr = document.createElement("GenericAttribute");
    attr.setAttribute("Name", "SymbolRegistrationNumberAssignmentClass");
    attr.setAttribute("AttributeURI", "http://sandbox.dexpi.org/rdl/SymbolRegistrationNumberAssignmentClass");
    attr.setAttribute("Format", "string");
    attr.setAttribute("Value", "");
    genericAttributes.appendChild(attr);
    shape.appendChild(genericAttributes);

    return shape;
  }

  /**
   * Appends a PolyLine element with the given coordinate pairs.
   *
   * @param document the XML document
   * @param parent the parent element
   * @param coords array of [x, y] coordinate pairs
   */
  private static void appendPolyLine(Document document, Element parent, double[][] coords) {
    Element polyLine = document.createElement("PolyLine");
    polyLine.setAttribute("NumPoints", String.valueOf(coords.length));

    Element presentation = document.createElement("Presentation");
    presentation.setAttribute("LineType", "0");
    presentation.setAttribute("LineWeight", LINE_WEIGHT);
    presentation.setAttribute("R", COLOR_R);
    presentation.setAttribute("G", COLOR_G);
    presentation.setAttribute("B", COLOR_B);
    polyLine.appendChild(presentation);

    for (double[] coord : coords) {
      Element coordinate = document.createElement("Coordinate");
      coordinate.setAttribute("X", String.valueOf(coord[0]));
      coordinate.setAttribute("Y", String.valueOf(coord[1]));
      polyLine.appendChild(coordinate);
    }
    parent.appendChild(polyLine);
  }

  /**
   * Appends a Circle element.
   *
   * @param document the XML document
   * @param parent the parent element
   * @param radius the circle radius
   * @param cx center X coordinate
   * @param cy center Y coordinate
   * @param filled whether the circle is filled solid
   */
  private static void appendCircle(Document document, Element parent, double radius, double cx, double cy,
      boolean filled) {
    Element circle = document.createElement("Circle");
    circle.setAttribute("Radius", String.valueOf(radius));
    if (filled) {
      circle.setAttribute("Filled", "Solid");
    }

    Element presentation = document.createElement("Presentation");
    presentation.setAttribute("LineType", "0");
    presentation.setAttribute("LineWeight", LINE_WEIGHT);
    presentation.setAttribute("R", COLOR_R);
    presentation.setAttribute("G", COLOR_G);
    presentation.setAttribute("B", COLOR_B);
    circle.appendChild(presentation);

    Element position = document.createElement("Position");
    Element location = document.createElement("Location");
    location.setAttribute("X", String.valueOf(cx));
    location.setAttribute("Y", String.valueOf(cy));
    location.setAttribute("Z", "0");
    position.appendChild(location);
    appendAxisAndReference(document, position);
    circle.appendChild(position);

    parent.appendChild(circle);
  }

  /**
   * Appends a TrimmedCurve (arc) element.
   *
   * @param document the XML document
   * @param parent the parent element
   * @param startAngle arc start angle in degrees
   * @param endAngle arc end angle in degrees
   * @param radius the circle radius
   * @param cx center X coordinate
   * @param cy center Y coordinate
   */
  private static void appendTrimmedCurve(Document document, Element parent, double startAngle, double endAngle,
      double radius, double cx, double cy) {
    Element trimmedCurve = document.createElement("TrimmedCurve");
    trimmedCurve.setAttribute("StartAngle", String.valueOf(startAngle));
    trimmedCurve.setAttribute("EndAngle", String.valueOf(endAngle));

    Element circle = document.createElement("Circle");
    circle.setAttribute("Radius", String.valueOf(radius));

    Element presentation = document.createElement("Presentation");
    presentation.setAttribute("LineType", "0");
    presentation.setAttribute("LineWeight", LINE_WEIGHT);
    presentation.setAttribute("R", COLOR_R);
    presentation.setAttribute("G", COLOR_G);
    presentation.setAttribute("B", COLOR_B);
    circle.appendChild(presentation);

    Element position = document.createElement("Position");
    Element location = document.createElement("Location");
    location.setAttribute("X", String.valueOf(cx));
    location.setAttribute("Y", String.valueOf(cy));
    location.setAttribute("Z", "0");
    position.appendChild(location);
    appendAxisAndReference(document, position);
    circle.appendChild(position);

    trimmedCurve.appendChild(circle);
    parent.appendChild(trimmedCurve);
  }

  /**
   * Appends standard Axis and Reference elements to a Position element.
   *
   * @param document the XML document
   * @param position the Position element
   */
  private static void appendAxisAndReference(Document document, Element position) {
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
  }
}

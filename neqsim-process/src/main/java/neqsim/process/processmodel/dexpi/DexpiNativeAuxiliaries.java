package neqsim.process.processmodel.dexpi;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.BlowdownValve;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.HIPPSValve;
import neqsim.process.equipment.valve.PSDValve;
import neqsim.process.measurementdevice.LevelTransmitter;
import neqsim.process.measurementdevice.MeasurementDeviceInterface;
import neqsim.process.measurementdevice.StreamMeasurementDeviceBaseClass;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Adds instrumentation, actuators and declared utility lines to a native DEXPI Plant model. Only objects present in the
 * process system or in the caller's line list are written.
 *
 * @author NeqSim development team
 * @version 1.0
 */
final class DexpiNativeAuxiliaries {
  private final Document document;
  private final Element plant;
  private final boolean specification201;
  private final Map<String, Element> equipmentByName;
  private final Map<StreamInterface, Element> segmentByStream;
  private final Map<String, Element> valveSegments;
  private final Map<MeasurementDeviceInterface, String> sensorIds = new IdentityHashMap<MeasurementDeviceInterface, String>();
  private final Map<String, Element> functions = new LinkedHashMap<String, Element>();
  private int counter = 1;

  /**
   * Creates the helper.
   *
   * @param document document being written
   * @param plant plant model element
   * @param specification201 true for DEXPI 2.0.1, which adds actuating and signal objects
   * @param equipmentByName native equipment and valve objects by source name
   * @param segmentByStream piping segment carrying each connected stream
   * @param valveSegments segment containing each valve, by valve name
   */
  DexpiNativeAuxiliaries(Document document, Element plant, boolean specification201,
      Map<String, Element> equipmentByName, Map<StreamInterface, Element> segmentByStream,
      Map<String, Element> valveSegments) {
    this.document = document;
    this.plant = plant;
    this.specification201 = specification201;
    this.equipmentByName = equipmentByName;
    this.segmentByStream = segmentByStream;
    this.valveSegments = valveSegments;
  }

  /**
   * Writes measurement functions, controller loops and actuated valves.
   *
   * @param process source process system
   */
  void instrumentation(ProcessSystem process) {
    for (MeasurementDeviceInterface device : process.getMeasurementDevices()) {
      measurement(process, device);
    }
    Map<ControllerDeviceInterface, ProcessEquipmentInterface> controllers = new IdentityHashMap<ControllerDeviceInterface, ProcessEquipmentInterface>();
    List<ControllerDeviceInterface> ordered = new ArrayList<ControllerDeviceInterface>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      List<ControllerDeviceInterface> owned = new ArrayList<ControllerDeviceInterface>();
      if (unit instanceof ControllerDeviceInterface) {
        owned.add((ControllerDeviceInterface) unit);
      } else {
        if (unit.getController() != null) {
          owned.add(unit.getController());
        }
        owned.addAll(unit.getControllers());
      }
      for (ControllerDeviceInterface controller : owned) {
        if (!controllers.containsKey(controller)) {
          ordered.add(controller);
          controllers.put(controller, unit instanceof ControllerDeviceInterface ? null : unit);
        } else if (controllers.get(controller) == null && !(unit instanceof ControllerDeviceInterface)) {
          controllers.put(controller, unit);
        }
      }
    }
    for (ControllerDeviceInterface controller : process.getControllerDevices()) {
      if (!controllers.containsKey(controller)) {
        ordered.add(controller);
        controllers.put(controller, null);
      }
    }
    for (ControllerDeviceInterface controller : ordered) {
      controller(controller, controllers.get(controller));
    }
    if (specification201) {
      for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
        if ((unit instanceof ESDValve || unit instanceof BlowdownValve || unit instanceof PSDValve
            || unit instanceof HIPPSValve) && equipmentByName.containsKey(unit.getName())) {
          actuate(function(unit.getName()), unit.getName());
        }
      }
    }
  }

  /**
   * Writes declared utility lines with their in-line items.
   *
   * @param plantSystems property holder of piping network systems
   * @param lines declared lines
   */
  void utilityLines(Element plantSystems, DexpiLineList lines) {
    for (DexpiLineList.Line line : lines.getUtilityLines()) {
      Element system = object("UtilitySystem" + counter++, "Plant/Piping.PipingNetworkSystem");
      data(system, "LineNumber", line.getNumber() == null ? line.getFrom() + " - " + line.getTo() : line.getNumber());
      Element segments = components(system, "Segments");
      plantSystems.appendChild(system);
      End source = end(line.getFrom(), true);
      for (DexpiLineList.InlineValve valve : line.getValves()) {
        String id = "UtilityItem" + counter++;
        Element item = object(id, valveType(valve.getKind()));
        data(item,
            valve.getKind() == DexpiLineList.ValveKind.RELIEF || valve.getKind() == DexpiLineList.ValveKind.RUPTURE_DISC
                ? "PositionNumber"
                : "PipingComponentNumber",
            valve.getTag());
        Element nodes = components(item, "Nodes");
        nodes.appendChild(object(id + "Inlet", "Plant/Piping.PipingNode"));
        nodes.appendChild(object(id + "Outlet", "Plant/Piping.PipingNode"));
        Element segment = object("UtilitySegment" + counter++, "Plant/Piping.PipingNetworkSegment");
        components(segment, "Items").appendChild(item);
        ends(segment, id, id + "Inlet", id, id + "Outlet");
        segments.appendChild(segment);
        pipe(segments, line, source, new End(id, id + "Inlet", null));
        source = new End(id, id + "Outlet", null);
      }
      pipe(segments, line, source, end(line.getTo(), false));
    }
  }

  /**
   * Maps a declared in-line item to a native class.
   *
   * @param kind declared kind
   * @return native class
   */
  private static String valveType(DexpiLineList.ValveKind kind) {
    switch (kind) {
    case CHECK:
      return "Plant/Piping.CheckValve";
    case RELIEF:
      return "Plant/Piping.SafetyValveOrFitting";
    case RUPTURE_DISC:
      return "Plant/Piping.RuptureDisc";
    default:
      return "Plant/Piping.OperatedValve";
    }
  }

  /** One end of a utility pipe. */
  private static final class End {
    private final String item;
    private final String node;
    private final Element connector;

    /**
     * Creates an end.
     *
     * @param item owning item id
     * @param node piping node id
     * @param connector off-page connector to place in the connecting segment, or null
     */
    private End(String item, String node, Element connector) {
      this.item = item;
      this.node = node;
      this.connector = connector;
    }
  }

  /**
   * Resolves one end of a utility line: a new nozzle on known equipment, otherwise an off-page connector.
   *
   * @param name equipment name or label
   * @param source true at the upstream end
   * @return the end
   */
  private End end(String name, boolean source) {
    Element equipment = equipmentByName.get(name);
    int number = counter++;
    if (equipment != null && !equipment.getAttribute("type").startsWith("Plant/Piping.")) {
      String nozzleId = equipment.getAttribute("id") + "Utility" + number;
      Element nozzle = object(nozzleId,
          specification201 ? "Plant/ProcessEquipment.ProcessNozzle" : "Plant/ProcessEquipment.Nozzle");
      components(nozzle, "Nodes").appendChild(object(nozzleId + "Node", "Plant/Piping.PipingNode"));
      data(nozzle, "SubTagName", "UTILITY_" + number);
      holder(equipment, "Nozzles").appendChild(nozzle);
      return new End(nozzleId, nozzleId + "Node", null);
    }
    String id = "UtilityConnector" + number;
    Element connector = object(id,
        source ? "Plant/Piping.FlowInPipeOffPageConnector" : "Plant/Piping.FlowOutPipeOffPageConnector");
    components(connector, "Nodes").appendChild(object(id + "Node", "Plant/Piping.PipingNode"));
    data(connector, "PipeConnectorNumber", name);
    return new End(id, id + "Node", connector);
  }

  /**
   * Appends a connecting pipe segment.
   *
   * @param segments segment holder
   * @param line declared line data
   * @param source source end
   * @param target target end
   */
  private void pipe(Element segments, DexpiLineList.Line line, End source, End target) {
    int number = counter++;
    Element segment = object("UtilitySegment" + number, "Plant/Piping.PipingNetworkSegment");
    for (Element connector : new Element[] {source.connector, target.connector}) {
      if (connector != null) {
        components(segment, "Items").appendChild(connector);
      }
    }
    Element pipe = object("UtilityPipe" + number, "Plant/Piping.Pipe");
    ends(pipe, source.item, source.node, target.item, target.node);
    components(segment, "Connections").appendChild(pipe);
    ends(segment, source.item, source.node, target.item, target.node);
    data(segment, "SegmentNumber", Integer.toString(number));
    line(segment, line);
    segments.appendChild(segment);
  }

  /**
   * Writes the declared size, fluid code and piping class of a segment.
   *
   * @param segment piping segment
   * @param line declared data
   */
  static void line(Element segment, DexpiLineList.Line line) {
    Document document = segment.getOwnerDocument();
    String nominal = line.getNominalDiameter();
    if (nominal != null) {
      Dexpi20XmlWriter.data(document, segment, "NominalDiameterRepresentation", nominal);
      if (nominal.startsWith("DN ") || nominal.startsWith("NPS ")) {
        int space = nominal.indexOf(' ');
        Dexpi20XmlWriter.data(document, segment, "NominalDiameterTypeRepresentation", nominal.substring(0, space));
        Dexpi20XmlWriter.data(document, segment, "NominalDiameterNumericalValueRepresentation",
            nominal.substring(space + 1));
      }
    }
    if (line.getFluidCode() != null) {
      Dexpi20XmlWriter.data(document, segment, "FluidCode", line.getFluidCode());
    }
    if (line.getPipingClass() != null) {
      Dexpi20XmlWriter.data(document, segment, "PipingClassCode", line.getPipingClass());
    }
  }

  /**
   * Writes one measurement function with its sensing location.
   *
   * @param process source process system
   * @param device measurement device
   */
  private void measurement(ProcessSystem process, MeasurementDeviceInterface device) {
    Element function = function(device.getName());
    String sensorId = "SignalGenerator" + counter++;
    Element sensor = object(sensorId, "Plant/Instrumentation.ProcessSignalGeneratingFunction");
    data(sensor, "ProcessSignalGeneratingFunctionNumber", device.getName());
    String location = null;
    if (device instanceof StreamMeasurementDeviceBaseClass) {
      StreamInterface stream = ((StreamMeasurementDeviceBaseClass) device).getStream();
      Element segment = segmentByStream.get(stream);
      if (segment != null) {
        location = segment.getAttribute("id");
      } else {
        location = instrumentPoint(producer(process, stream), device.getName());
      }
    } else if (device instanceof LevelTransmitter) {
      ProcessEquipmentInterface vessel = ((LevelTransmitter) device).getLevelEquipment();
      location = instrumentPoint(vessel == null ? null : vessel.getName(), device.getName());
    }
    if (location != null) {
      reference(sensor, "SensingLocation", location);
    }
    components(function, "ProcessSignalGeneratingFunctions").appendChild(sensor);
    sensorIds.put(device, sensorId);
  }

  /**
   * Writes one controller, its input signal and its final element.
   *
   * @param controller controller
   * @param finalElement equipment driven by the controller, or null
   */
  private void controller(ControllerDeviceInterface controller, ProcessEquipmentInterface finalElement) {
    Element function = function(controller.getName());
    if (!specification201) {
      return;
    }
    MeasurementDeviceInterface input = controller.getTransmitter();
    String source = input == null ? null : sensorIds.get(input);
    if (source != null) {
      Element signal = object("Signal" + counter++, "Plant/Instrumentation.SignalLineFunction");
      reference(signal, "Source", source);
      reference(signal, "Target", function.getAttribute("id"));
      components(functions.get(input.getName()), "SignalConveyingFunctions").appendChild(signal);
    }
    if (finalElement != null && equipmentByName.containsKey(finalElement.getName())) {
      actuate(function, finalElement.getName());
    }
  }

  /**
   * Adds an actuating function and system operating a valve.
   *
   * @param function owning instrumentation function
   * @param valveName valve name
   */
  private void actuate(Element function, String valveName) {
    Element valve = equipmentByName.get(valveName);
    if (!valve.getAttribute("type").startsWith("Plant/Piping.")) {
      return;
    }
    int number = counter++;
    Element actuating = object("Actuating" + number, "Plant/Instrumentation.ActuatingFunction");
    data(actuating, "ActuatingFunctionNumber", valveName);
    Element segment = valveSegments.get(valveName);
    if (segment != null) {
      reference(actuating, "ActuatingLocation", segment.getAttribute("id"));
    }
    Element system = object("ActuatingSystem" + number, "Plant/Instrumentation.ActuatingSystem");
    data(system, "ActuatingSystemNumber", valveName);
    Element valveReference = object("ValveReference" + number, "Plant/Instrumentation.OperatedValveReference");
    reference(valveReference, "Valve", valve.getAttribute("id"));
    components(system, "OperatedValveReference").appendChild(valveReference);
    holder(plant, "ActuatingSystems").appendChild(system);
    reference(actuating, "Systems", system.getAttribute("id"));
    components(function, "ActuatingFunctions").appendChild(actuating);
  }

  /**
   * Gets or creates the instrumentation function of a tag.
   *
   * @param tag instrument tag
   * @return function element
   */
  private Element function(String tag) {
    Element function = functions.get(tag);
    if (function == null) {
      function = object("InstrumentFunction" + counter++, "Plant/Instrumentation.ProcessInstrumentationFunction");
      data(function, "ProcessInstrumentationFunctionNumber", tag);
      holder(plant, "ProcessInstrumentationFunctions").appendChild(function);
      functions.put(tag, function);
    }
    return function;
  }

  /**
   * Finds the equipment that produces a stream.
   *
   * @param process source process system
   * @param stream measured stream
   * @return equipment name, or null
   */
  private static String producer(ProcessSystem process, StreamInterface stream) {
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      for (StreamInterface outlet : unit.getOutletStreams()) {
        if (outlet == stream) {
          return unit.getName();
        }
      }
    }
    return null;
  }

  /**
   * Adds an instrument nozzle on equipment, or returns the valve itself.
   *
   * @param equipmentName equipment name, may be null
   * @param tag instrument tag
   * @return sensing location id, or null
   */
  private String instrumentPoint(String equipmentName, String tag) {
    Element equipment = equipmentName == null ? null : equipmentByName.get(equipmentName);
    if (equipment == null) {
      return null;
    }
    if (equipment.getAttribute("type").startsWith("Plant/Piping.")) {
      return equipment.getAttribute("id");
    }
    Element nozzle = object("InstrumentNozzle" + counter++, "Plant/ProcessEquipment.InstrumentNozzle");
    data(nozzle, "SubTagName", tag);
    holder(equipment, "Nozzles").appendChild(nozzle);
    return nozzle.getAttribute("id");
  }

  /**
   * Creates a typed object.
   *
   * @param id object id
   * @param type native class
   * @return element
   */
  private Element object(String id, String type) {
    Element element = document.createElement("Object");
    element.setAttribute("id", id);
    element.setAttribute("type", type);
    return element;
  }

  /**
   * Appends a composition holder.
   *
   * @param parent owner
   * @param property property name
   * @return holder
   */
  private Element components(Element parent, String property) {
    return holder(parent, property);
  }

  /**
   * Returns the existing composition holder of a property, creating it when absent.
   *
   * @param parent owner
   * @param property property name
   * @return holder
   */
  private Element holder(Element parent, String property) {
    for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
      if (child instanceof Element && "Components".equals(((Element) child).getTagName())
          && property.equals(((Element) child).getAttribute("property"))) {
        return (Element) child;
      }
    }
    Element holder = document.createElement("Components");
    holder.setAttribute("property", property);
    parent.appendChild(holder);
    return holder;
  }

  /**
   * Writes a string property.
   *
   * @param parent owner
   * @param property property name
   * @param value value
   */
  private void data(Element parent, String property, String value) {
    Dexpi20XmlWriter.data(document, parent, property, value);
  }

  /**
   * Writes an object reference.
   *
   * @param parent owner
   * @param property property name
   * @param id target id
   */
  private void reference(Element parent, String property, String id) {
    Element reference = document.createElement("References");
    reference.setAttribute("property", property);
    reference.setAttribute("objects", "#" + id);
    parent.appendChild(reference);
  }

  /**
   * Writes the four end references of a pipe or segment.
   *
   * @param parent pipe or segment
   * @param sourceItem source item id
   * @param sourceNode source node id
   * @param targetItem target item id
   * @param targetNode target node id
   */
  private void ends(Element parent, String sourceItem, String sourceNode, String targetItem, String targetNode) {
    reference(parent, "SourceItem", sourceItem);
    reference(parent, "SourceNode", sourceNode);
    reference(parent, "TargetItem", targetItem);
    reference(parent, "TargetNode", targetNode);
  }
}

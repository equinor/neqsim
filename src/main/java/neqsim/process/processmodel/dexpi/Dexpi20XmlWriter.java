package neqsim.process.processmodel.dexpi;

import neqsim.process.engineering.pid.PidSizing;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.AirCooler;
import neqsim.process.equipment.heatexchanger.FiredHeater;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.filter.Filter;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.util.Calculator;
import neqsim.process.equipment.util.Adjuster;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.tank.Tank;
import neqsim.process.equipment.pipeline.PipeLineInterface;
import neqsim.process.equipment.valve.BlowdownValve;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.HIPPSValve;
import neqsim.process.equipment.valve.PSDValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.equipment.valve.CheckValve;
import neqsim.process.equipment.valve.RuptureDisk;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.equipment.valve.SafetyReliefValve;
import neqsim.process.processmodel.ProcessSystem;

/** Writes the native object/property/reference serialization introduced by DEXPI 2.0. */
public final class Dexpi20XmlWriter {
  private static final String CORE_MODEL = "https://data.dexpi.org/models/2.0.0/Core.xml";
  private static final String PLANT_MODEL = "https://data.dexpi.org/models/2.0.0/Plant.xml";

  private Dexpi20XmlWriter() {
  }

  /**
   * Writes equipment and piping only, for callers that add instrumentation from their own design register.
   *
   * @param processSystem source simulation topology
   * @param file destination DEXPI XML file
   * @throws IOException if serialization or validation fails
   */
  public static void writeWithoutInstrumentation(ProcessSystem processSystem, File file) throws IOException {
    writeValidated(processSystem, file, Dexpi20PlantExportOptions.equipmentAndPipingOnly());
  }

  /** Writes and validates a native DEXPI 2.0 model using the compatibility path. */
  public static void write(ProcessSystem processSystem, File file) throws IOException {
    writeValidated(processSystem, file, null);
  }

  /**
   * Writes and validates a native DEXPI 2.0 Plant model with controlled export metadata.
   *
   * @param processSystem source simulation topology
   * @param file destination DEXPI XML file
   * @param metadata caller-supplied export provenance and plant identity
   * @throws IOException if serialization or validation fails
   */
  public static void write(ProcessSystem processSystem, File file, Dexpi20PlantExportMetadata metadata)
      throws IOException {
    if (metadata == null) {
      throw new IllegalArgumentException("metadata must not be null");
    }
    writeValidated(processSystem, file, Dexpi20PlantExportOptions.builder(metadata).build());
  }

  /**
   * Writes and validates a native DEXPI 2.0 Plant model using explicit export options.
   *
   * @param processSystem source simulation topology
   * @param file destination DEXPI XML file
   * @param options controlled metadata and opt-in boundary handling
   * @throws IOException if serialization or validation fails
   */
  public static void write(ProcessSystem processSystem, File file, Dexpi20PlantExportOptions options)
      throws IOException {
    if (options == null) {
      throw new IllegalArgumentException("options must not be null");
    }
    writeValidated(processSystem, file, options);
  }

  private static void writeValidated(ProcessSystem processSystem, File file, Dexpi20PlantExportOptions options)
      throws IOException {
    if (file == null) {
      throw new IllegalArgumentException("file must not be null");
    }
    FileOutputStream stream = new FileOutputStream(file);
    try {
      writeDocument(processSystem, stream, options);
    } finally {
      stream.close();
    }
    try {
      Dexpi20XmlValidator.validate(file.toPath(), options != null && options.isSpecification201());
      Dexpi20SemanticValidator.validateOrThrow(file.toPath());
    } catch (org.xml.sax.SAXException ex) {
      throw new IOException("Generated DEXPI 2.0 XML failed schema validation", ex);
    }
  }

  /** Writes a Plant exchange and returns its auditable conformance assessment. */
  public static Dexpi20ConformanceAssessment.Report writeAndAssess(ProcessSystem processSystem, File file)
      throws IOException {
    write(processSystem, file);
    return Dexpi20ConformanceAssessment.assess(file.toPath(), Dexpi20ConformanceAssessment.Profile.PLANT_P_ID);
  }

  /**
   * Writes a metadata-bearing Plant exchange and returns its auditable conformance assessment.
   *
   * @param processSystem source simulation topology
   * @param file destination DEXPI XML file
   * @param metadata caller-supplied export provenance and plant identity
   * @return schema and supported-profile assessment
   * @throws IOException if serialization, validation, or assessment fails
   */
  public static Dexpi20ConformanceAssessment.Report writeAndAssess(ProcessSystem processSystem, File file,
      Dexpi20PlantExportMetadata metadata) throws IOException {
    write(processSystem, file, metadata);
    return Dexpi20ConformanceAssessment.assess(file.toPath(), Dexpi20ConformanceAssessment.Profile.PLANT_P_ID);
  }

  /**
   * Writes an option-controlled Plant exchange and returns its auditable conformance assessment.
   *
   * @param processSystem source simulation topology
   * @param file destination DEXPI XML file
   * @param options controlled metadata and opt-in boundary handling
   * @return schema and supported-profile assessment
   * @throws IOException if serialization, validation, or assessment fails
   */
  public static Dexpi20ConformanceAssessment.Report writeAndAssess(ProcessSystem processSystem, File file,
      Dexpi20PlantExportOptions options) throws IOException {
    write(processSystem, file, options);
    return Dexpi20ConformanceAssessment.assess(file.toPath(), Dexpi20ConformanceAssessment.Profile.PLANT_P_ID,
        options.isSpecification201());
  }

  /** Writes a native DEXPI 2.0 model to a stream using the compatibility path. */
  public static void write(ProcessSystem processSystem, OutputStream outputStream) throws IOException {
    writeDocument(processSystem, outputStream, null);
  }

  /**
   * Writes a native DEXPI 2.0 Plant model with controlled export metadata to a stream.
   *
   * @param processSystem source simulation topology
   * @param outputStream destination stream
   * @param metadata caller-supplied export provenance and plant identity
   * @throws IOException if serialization fails
   */
  public static void write(ProcessSystem processSystem, OutputStream outputStream, Dexpi20PlantExportMetadata metadata)
      throws IOException {
    if (metadata == null) {
      throw new IllegalArgumentException("metadata must not be null");
    }
    writeDocument(processSystem, outputStream, Dexpi20PlantExportOptions.builder(metadata).build());
  }

  /**
   * Writes a native DEXPI 2.0 Plant model using explicit export options to a stream.
   *
   * @param processSystem source simulation topology
   * @param outputStream destination stream
   * @param options controlled metadata and opt-in boundary handling
   * @throws IOException if serialization fails
   */
  public static void write(ProcessSystem processSystem, OutputStream outputStream, Dexpi20PlantExportOptions options)
      throws IOException {
    if (options == null) {
      throw new IllegalArgumentException("options must not be null");
    }
    writeDocument(processSystem, outputStream, options);
  }

  private static void writeDocument(ProcessSystem processSystem, OutputStream outputStream,
      Dexpi20PlantExportOptions options) throws IOException {
    if (processSystem == null || outputStream == null) {
      throw new IllegalArgumentException("processSystem and outputStream must not be null");
    }
    Dexpi20PlantExportMetadata metadata = options == null ? null : options.getMetadata();
    boolean specification201 = options != null && options.isSpecification201();
    ProcessSystem source = processSystem;
    if (specification201) {
      processSystem = RefrigerationPlantProjection.of(processSystem);
    }
    PidSizing sizing = specification201 ? options.getSizing() : null;
    boolean explicitBoundaryConnectors = options != null && options
        .getBoundaryConnectionMode() == Dexpi20PlantExportOptions.BoundaryConnectionMode.EXPLICIT_OFF_PAGE_CONNECTORS;
    try {
      Document document = createDocument();
      Element model = document.createElement("Model");
      model.setAttribute("name", identifier(processSystem.getName(), "NeqSimProcess"));
      model.setAttribute("uri", "urn:neqsim:dexpi:" + (specification201 ? "2.0.1:" : "2.0:")
          + identifier(processSystem.getName(), "process"));
      document.appendChild(model);
      appendImport(document, model, "Core", specification201 ? Dexpi201XmlWriter.CORE_MODEL : CORE_MODEL);
      appendImport(document, model, "Plant", specification201 ? Dexpi201XmlWriter.PLANT_MODEL : PLANT_MODEL);

      Element engineeringModel = object(document, null, "Core/EngineeringModel");
      model.appendChild(engineeringModel);
      if (metadata != null) {
        appendEngineeringModelMetadata(document, engineeringModel, metadata);
      }
      Element conceptualModel = components(document, engineeringModel, "ConceptualModel");
      Element plant = object(document, "PlantModel1", "Plant/PlantModel");
      conceptualModel.appendChild(plant);
      if (metadata != null) {
        appendPlantMetadata(document, plant, metadata);
      }

      Element taggedItems = components(document, plant, "TaggedPlantItems");
      Element pipingSystems = components(document, plant, "PipingNetworkSystems");
      Element pipingSystem = object(document, "PipingNetworkSystem1", "Plant/Piping.PipingNetworkSystem");
      data(document, pipingSystem, "LineNumber", "NeqSimProcessConnections");
      Element segments = components(document, pipingSystem, "Segments");
      pipingSystems.appendChild(pipingSystem);

      Map<StreamInterface, StreamInterface> aliases = specification201 ? numericalAliases(processSystem)
          : Collections.<StreamInterface, StreamInterface>emptyMap();
      Map<String, List<String>> distinctInletNodes = new LinkedHashMap<String, List<String>>();
      Map<StreamInterface, String> outletNodes = new IdentityHashMap<StreamInterface, String>();
      Map<String, String> inletNodes = new LinkedHashMap<String, String>();
      Map<String, String> nodeOwners = new LinkedHashMap<String, String>();
      Set<String> namedOutletNodes = new LinkedHashSet<String>();
      Map<String, String> boundaryOutletNodes = new LinkedHashMap<String, String>();
      Map<String, Element> equipmentByName = new LinkedHashMap<String, Element>();
      Map<StreamInterface, Element> segmentByStream = new IdentityHashMap<StreamInterface, Element>();
      Map<String, Element> valveSegments = new LinkedHashMap<String, Element>();
      Map<String, String> nodeUnits = new LinkedHashMap<String, String>();
      Map<String, ProcessEquipmentInterface> unitsByName = new LinkedHashMap<String, ProcessEquipmentInterface>();
      DexpiLineList lineList = options == null ? null : options.getLineList();
      int equipmentNumber = 1;
      int nodeNumber = 1;
      for (ProcessEquipmentInterface unit : processSystem.getUnitOperations()) {
        if (unit == null || unit instanceof Stream
            || specification201 && (isNumericalHelper(unit) || isPipeRun(unit))) {
          continue;
        }
        String equipmentId = "Equipment" + equipmentNumber++;
        String equipmentType = specification201 ? dexpi201Type(unit) : dexpiType(unit);
        if (specification201 && "Plant/ProcessEquipment.ProcessEquipment".equals(equipmentType)) {
          throw new IOException(
              "No reviewed DEXPI 2.0.1 Plant mapping for " + unit.getClass().getName() + " (" + unit.getName() + ")");
        }
        Element equipment = object(document, equipmentId, equipmentType);
        boolean pipingComponent = equipmentType.startsWith("Plant/Piping.");
        unitsByName.put(unit.getName(), unit);
        if (specification201 && unit instanceof Splitter && unit.getOutletStreams().size() > 2) {
          String inletNode = "PipingNode" + nodeNumber++;
          inletNodes.put(unit.getName(), inletNode);
          distinctInletNodes.put(unit.getName(), Collections.singletonList(inletNode));
          List<StreamInterface> branches = unit.getOutletStreams();
          String teeInlet = inletNode;
          for (int tee = 0; tee < branches.size() - 1; tee++) {
            String teeId = tee == 0 ? equipmentId : equipmentId + "Tee" + (tee + 1);
            boolean last = tee == branches.size() - 2;
            Element item = object(document, teeId, "Plant/Piping.PipeTee");
            data(document, item, "PipingComponentNumber", tee == 0 ? unit.getName() : unit.getName() + "-" + (tee + 1));
            Element nodes = components(document, item, "Nodes");
            appendNozzle(document, nodes, teeId, teeInlet, "INLET");
            nodeOwners.put(teeInlet, teeId);
            String branchNode = "PipingNode" + nodeNumber++;
            appendNozzle(document, nodes, teeId, branchNode, "OUTLET_1");
            String throughNode = "PipingNode" + nodeNumber++;
            appendNozzle(document, nodes, teeId, throughNode, "OUTLET_2");
            for (int port = 0; port < (last ? 2 : 1); port++) {
              String node = port == 0 ? branchNode : throughNode;
              StreamInterface outlet = branches.get(tee + port);
              nodeOwners.put(node, teeId);
              nodeUnits.put(node, unit.getName());
              outletNodes.put(outlet, node);
              boundaryOutletNodes.put(node, boundaryLabel(outlet, unit.getName() + " product " + (tee + port + 1)));
            }
            Element teeSegment = object(document, "ValveSegment_" + teeId, "Plant/Piping.PipingNetworkSegment");
            components(document, teeSegment, "Items").appendChild(item);
            references(document, teeSegment, "SourceItem", teeId);
            references(document, teeSegment, "SourceNode", teeInlet);
            references(document, teeSegment, "TargetItem", teeId);
            references(document, teeSegment, "TargetNode", branchNode);
            segments.appendChild(teeSegment);
            if (!last) {
              String nextInlet = "PipingNode" + nodeNumber++;
              Element link = appendSegment(document, segments, 1000 + nodeNumber, throughNode, nextInlet, teeId,
                  equipmentId + "Tee" + (tee + 2), null, null);
              declare(link, lineList, unitsByName, unit.getName(), unit.getName());
              teeInlet = nextInlet;
            }
          }
          continue;
        }
        data(document, equipment,
            pipingComponent
                ? ("Plant/Piping.SafetyValveOrFitting".equals(equipmentType)
                    || "Plant/Piping.RuptureDisc".equals(equipmentType) ? "PositionNumber" : "PipingComponentNumber")
                : "TagName",
            unit.getName());
        Dexpi201SizingWriter.equipment(equipment, unit.getName(), sizing);
        Element nozzles = components(document, equipment, pipingComponent ? "Nodes" : "Nozzles");

        List<StreamInterface> actualInlets = unit.getInletStreams();
        int inletCount = specification201 && actualInlets != null ? Math.max(1, actualInlets.size()) : 1;
        List<String> unitInletNodes = new ArrayList<String>();
        for (int inletIndex = 0; inletIndex < inletCount; inletIndex++) {
          String inletNode = "PipingNode" + nodeNumber++;
          String inletNozzleId = pipingComponent ? equipmentId
              : equipmentId + "Inlet" + (inletIndex == 0 ? "" : Integer.toString(inletIndex + 1));
          appendNozzle(document, nozzles, inletNozzleId, inletNode,
              inletCount == 1 ? "INLET" : "INLET_" + (inletIndex + 1));
          if (inletIndex == 0) {
            inletNodes.put(unit.getName(), inletNode);
          }
          unitInletNodes.add(inletNode);
          nodeOwners.put(inletNode, inletNozzleId);
          nodeUnits.put(inletNode, unit.getName());
        }
        distinctInletNodes.put(unit.getName(), unitInletNodes);

        List<StreamInterface> outlets = unit.getOutletStreams();
        String firstOutletNode = null;
        if (outlets == null || outlets.isEmpty()) {
          String outletNode = "PipingNode" + nodeNumber++;
          firstOutletNode = outletNode;
          String outletNozzleId = pipingComponent ? equipmentId : equipmentId + "Outlet";
          appendNozzle(document, nozzles, outletNozzleId, outletNode, "OUTLET");
          nodeOwners.put(outletNode, outletNozzleId);
          nodeUnits.put(outletNode, unit.getName());
          boundaryOutletNodes.put(outletNode, unit.getName() + " product");
        } else {
          for (int i = 0; i < outlets.size(); i++) {
            String outletNode = "PipingNode" + nodeNumber++;
            if (i == 0) {
              firstOutletNode = outletNode;
            }
            String outletNozzleId = pipingComponent ? equipmentId : equipmentId + "Outlet" + (i + 1);
            appendNozzle(document, nozzles, outletNozzleId, outletNode, "OUTLET_" + (i + 1));
            nodeOwners.put(outletNode, outletNozzleId);
            nodeUnits.put(outletNode, unit.getName());
            if (outlets.get(i) != null) {
              outletNodes.put(outlets.get(i), outletNode);
              if (sizing != null && outlets.get(i).getName() != null) {
                namedOutletNodes.add(outletNode);
              }
              boundaryOutletNodes.put(outletNode,
                  boundaryLabel(outlets.get(i), unit.getName() + " product " + (i + 1)));
            } else {
              boundaryOutletNodes.put(outletNode, unit.getName() + " product " + (i + 1));
            }
          }
        }
        if (pipingComponent) {
          Element valveSegment = object(document, "ValveSegment_" + equipmentId, "Plant/Piping.PipingNetworkSegment");
          components(document, valveSegment, "Items").appendChild(equipment);
          if (specification201) {
            // A segment that starts and ends at its own item must name that item and its two nodes.
            references(document, valveSegment, "SourceItem", equipmentId);
            references(document, valveSegment, "SourceNode", unitInletNodes.get(0));
            references(document, valveSegment, "TargetItem", equipmentId);
            references(document, valveSegment, "TargetNode", firstOutletNode);
          }
          segments.appendChild(valveSegment);
          valveSegments.put(unit.getName(), valveSegment);
        } else {
          taggedItems.appendChild(equipment);
        }
        equipmentByName.put(unit.getName(), equipment);
      }

      Map<String, ProcessEquipmentInterface> pipeByNode = new LinkedHashMap<String, ProcessEquipmentInterface>();
      Map<StreamInterface, ProcessEquipmentInterface> pipeByRoot = new IdentityHashMap<StreamInterface, ProcessEquipmentInterface>();
      if (specification201) {
        for (ProcessEquipmentInterface unit : processSystem.getUnitOperations()) {
          if (unit != null && isPipeRun(unit)) {
            StreamInterface root = resolveAlias(unit.getOutletStreams().get(0), aliases);
            pipeByRoot.put(root, unit);
            if (outletNodes.containsKey(root)) {
              pipeByNode.put(outletNodes.get(root), unit);
            }
          }
        }
      }
      int segmentNumber = 1;
      Set<String> connectedOutletNodes = new LinkedHashSet<String>();
      for (ProcessEquipmentInterface unit : processSystem.getUnitOperations()) {
        if (unit == null || unit instanceof Stream
            || specification201 && (isNumericalHelper(unit) || isPipeRun(unit))) {
          continue;
        }
        String targetNode = inletNodes.get(unit.getName());
        List<StreamInterface> inlets = unit.getInletStreams();
        if ((inlets == null || inlets.isEmpty()) && explicitBoundaryConnectors && targetNode != null) {
          Element feed = appendBoundarySegment(document, segments, segmentNumber++, true, targetNode,
              nodeOwners.get(targetNode), unit.getName() + " feed", null);
          declare(feed, lineList, unitsByName, null, unit.getName());
        } else if (inlets != null) {
          for (int inletIndex = 0; inletIndex < inlets.size(); inletIndex++) {
            StreamInterface inlet = inlets.get(inletIndex);
            if (specification201) {
              targetNode = distinctInletNodes.get(unit.getName()).get(inletIndex);
            }
            String sourceNode = outletNodes.get(specification201 ? resolveAlias(inlet, aliases) : inlet);
            if (sourceNode == null || targetNode == null) {
              if (explicitBoundaryConnectors && targetNode != null) {
                Element feed = appendBoundarySegment(document, segments, segmentNumber++, true, targetNode,
                    nodeOwners.get(targetNode), boundaryLabel(inlet, unit.getName() + " feed"),
                    inlet == null ? null : sizing);
                declare(feed, lineList, unitsByName, null, unit.getName());
                if (inlet != null) {
                  pipeRun(feed, pipeByRoot.get(resolveAlias(inlet, aliases)));
                  segmentByStream.put(inlet, feed);
                }
              }
              continue;
            }
            Element segment = appendSegment(document, segments, segmentNumber++, sourceNode, targetNode,
                nodeOwners.get(sourceNode), nodeOwners.get(targetNode), inlet == null ? null : inlet.getName(), sizing);
            pipeRun(segment, pipeByNode.get(sourceNode));
            declare(segment, lineList, unitsByName, nodeUnits.get(sourceNode), unit.getName());
            segmentByStream.put(inlet, segment);
            connectedOutletNodes.add(sourceNode);
          }
        }
      }
      if (explicitBoundaryConnectors) {
        for (Map.Entry<String, String> boundary : boundaryOutletNodes.entrySet()) {
          if (!connectedOutletNodes.contains(boundary.getKey())) {
            Element product = appendBoundarySegment(document, segments, segmentNumber++, false, boundary.getKey(),
                nodeOwners.get(boundary.getKey()), boundary.getValue(),
                namedOutletNodes.contains(boundary.getKey()) ? sizing : null);
            pipeRun(product, pipeByNode.get(boundary.getKey()));
            declare(product, lineList, unitsByName, nodeUnits.get(boundary.getKey()), null);
            for (Map.Entry<StreamInterface, String> outlet : outletNodes.entrySet()) {
              if (outlet.getValue().equals(boundary.getKey())) {
                segmentByStream.put(outlet.getKey(), product);
              }
            }
          }
        }
      }

      for (StreamInterface alias : aliases.keySet()) {
        Element carrier = segmentByStream.get(resolveAlias(alias, aliases));
        if (carrier != null) {
          segmentByStream.put(alias, carrier);
        }
      }
      DexpiNativeAuxiliaries auxiliaries = new DexpiNativeAuxiliaries(document, plant, specification201,
          equipmentByName, segmentByStream, valveSegments);
      if (options == null || options.isInstrumentation()) {
        auxiliaries.instrumentation(source);
      }
      if (lineList != null) {
        auxiliaries.utilityLines(pipingSystems, lineList);
      }

      if (equipmentNumber == 1 || !taggedItems.hasChildNodes()) {
        plant.removeChild(taggedItems);
      }
      if (!segments.hasChildNodes()) {
        pipingSystems.removeChild(pipingSystem);
      }
      if (!pipingSystems.hasChildNodes()) {
        plant.removeChild(pipingSystems);
      }

      transform(document, outputStream);
    } catch (ParserConfigurationException ex) {
      throw new IOException("Could not create DEXPI 2.0 XML document", ex);
    } catch (TransformerException ex) {
      throw new IOException("Could not serialize DEXPI 2.0 XML document", ex);
    }
  }

  private static Document createDocument() throws ParserConfigurationException {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
    factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
    factory.setXIncludeAware(false);
    factory.setExpandEntityReferences(false);
    return factory.newDocumentBuilder().newDocument();
  }

  private static void appendImport(Document document, Element model, String prefix, String source) {
    Element item = document.createElement("Import");
    item.setAttribute("prefix", prefix);
    item.setAttribute("source", source);
    model.appendChild(item);
  }

  private static Element object(Document document, String id, String type) {
    Element object = document.createElement("Object");
    if (id != null) {
      object.setAttribute("id", identifier(id, "Object"));
    }
    object.setAttribute("type", type);
    return object;
  }

  private static Element components(Document document, Element parent, String property) {
    Element components = document.createElement("Components");
    components.setAttribute("property", property);
    parent.appendChild(components);
    return components;
  }

  static void data(Document document, Element parent, String property, String value) {
    Element data = document.createElement("Data");
    data.setAttribute("property", property);
    Element string = document.createElement("String");
    string.setTextContent(value == null ? "" : value);
    data.appendChild(string);
    parent.appendChild(data);
  }

  static void appendEngineeringModelMetadata(Document document, Element engineeringModel,
      Dexpi20PlantExportMetadata metadata) {
    data(document, engineeringModel, "OriginatingSystemName", metadata.getOriginatingSystemName());
    data(document, engineeringModel, "OriginatingSystemVendorName", metadata.getOriginatingSystemVendorName());
    data(document, engineeringModel, "OriginatingSystemVersion", metadata.getOriginatingSystemVersion());
    dateTimeData(document, engineeringModel, "ExportDateTime", metadata.getExportDateTime());
  }

  private static void appendPlantMetadata(Document document, Element plant, Dexpi20PlantExportMetadata metadata) {
    Element metadataObjects = components(document, plant, "MetaData");
    Element plantMetadata = object(document, "PlantMetaData1", "Plant/Diagram.PlantMetaData");
    for (Map.Entry<Dexpi20PlantExportMetadata.PlantProperty, String> entry : metadata.getPlantProperties().entrySet()) {
      data(document, plantMetadata, entry.getKey().getDexpiProperty(), entry.getValue());
    }
    metadataObjects.appendChild(plantMetadata);
  }

  private static void dateTimeData(Document document, Element parent, String property, String value) {
    Element data = document.createElement("Data");
    data.setAttribute("property", property);
    Element dateTime = document.createElement("DateTime");
    dateTime.setTextContent(value);
    data.appendChild(dateTime);
    parent.appendChild(data);
  }

  private static void appendNozzle(Document document, Element nozzles, String nozzleId, String nodeId, String subTag) {
    if ("Nodes".equals(nozzles.getAttribute("property"))) {
      nozzles.appendChild(object(document, nodeId, "Plant/Piping.PipingNode"));
      return;
    }
    Element nozzle = object(document, nozzleId,
        Dexpi201XmlWriter.isSpecification201(document) ? "Plant/ProcessEquipment.ProcessNozzle"
            : "Plant/ProcessEquipment.Nozzle");
    Element nodes = components(document, nozzle, "Nodes");
    nodes.appendChild(object(document, nodeId, "Plant/Piping.PipingNode"));
    data(document, nozzle, "SubTagName", subTag);
    nozzles.appendChild(nozzle);
  }

  private static Element appendBoundarySegment(Document document, Element segments, int number, boolean inbound,
      String equipmentNode, String equipmentItem, String label, PidSizing sizing) {
    Element segment = object(document, "PipingNetworkSegment" + number, "Plant/Piping.PipingNetworkSegment");
    Element items = components(document, segment, "Items");
    String connectorId = "BoundaryConnector" + number;
    String boundaryNode = "BoundaryPipingNode" + number;
    String connectorType = inbound ? "Plant/Piping.FlowInPipeOffPageConnector"
        : "Plant/Piping.FlowOutPipeOffPageConnector";
    Element connector = object(document, connectorId, connectorType);
    Element nodes = components(document, connector, "Nodes");
    nodes.appendChild(object(document, boundaryNode, "Plant/Piping.PipingNode"));
    data(document, connector, "PipeConnectorNumber", label);
    items.appendChild(connector);

    String sourceNode = inbound ? boundaryNode : equipmentNode;
    String targetNode = inbound ? equipmentNode : boundaryNode;
    String sourceItem = inbound ? connectorId : equipmentItem;
    String targetItem = inbound ? equipmentItem : connectorId;
    Element connections = components(document, segment, "Connections");
    Element pipe = object(document, "Pipe" + number, "Plant/Piping.Pipe");
    references(document, pipe, "SourceItem", sourceItem);
    references(document, pipe, "SourceNode", sourceNode);
    references(document, pipe, "TargetItem", targetItem);
    references(document, pipe, "TargetNode", targetNode);
    connections.appendChild(pipe);
    references(document, segment, "SourceItem", sourceItem);
    references(document, segment, "SourceNode", sourceNode);
    references(document, segment, "TargetItem", targetItem);
    references(document, segment, "TargetNode", targetNode);
    data(document, segment, "SegmentNumber", Integer.toString(number));
    Dexpi201SizingWriter.line(segment, label, sizing);
    segments.appendChild(segment);
    return segment;
  }

  private static Element appendSegment(Document document, Element segments, int number, String sourceNode,
      String targetNode, String sourceItem, String targetItem, String label, PidSizing sizing) {
    Element segment = object(document, "PipingNetworkSegment" + number, "Plant/Piping.PipingNetworkSegment");
    Element connections = components(document, segment, "Connections");
    Element pipe = object(document, "Pipe" + number, "Plant/Piping.Pipe");
    if (Dexpi201XmlWriter.isSpecification201(document)) {
      references(document, pipe, "SourceItem", sourceItem);
      references(document, pipe, "TargetItem", targetItem);
      references(document, segment, "SourceItem", sourceItem);
      references(document, segment, "TargetItem", targetItem);
    }
    references(document, pipe, "SourceNode", sourceNode);
    references(document, pipe, "TargetNode", targetNode);
    connections.appendChild(pipe);
    references(document, segment, "SourceNode", sourceNode);
    references(document, segment, "TargetNode", targetNode);
    data(document, segment, "SegmentNumber", Integer.toString(number));
    Dexpi201SizingWriter.line(segment, label, sizing);
    segments.appendChild(segment);
    return segment;
  }

  /**
   * Writes declared line data, or the modelled inside diameter of an adjacent pipe when no size is declared.
   *
   * @param segment written segment
   * @param lineList declared lines, may be null
   * @param units source equipment by name
   * @param from upstream equipment name, or null
   * @param to downstream equipment name, or null
   */
  private static void declare(Element segment, DexpiLineList lineList, Map<String, ProcessEquipmentInterface> units,
      String from, String to) {
    DexpiLineList.Line line = lineList == null ? null : lineList.find(from, to);
    if (line != null) {
      if (line.getNumber() != null) {
        replaceData(segment, "SegmentNumber", line.getNumber());
      }
      if (line.getNominalDiameter() != null) {
        removeData(segment, "NominalDiameterRepresentation");
        removeData(segment, "NominalDiameterTypeRepresentation");
        removeData(segment, "NominalDiameterNumericalValueRepresentation");
      }
      if (line.getPipingClass() != null) {
        removeData(segment, "PipingClassCode");
      }
      DexpiNativeAuxiliaries.line(segment, line);
    }
    if (hasData(segment, "NominalDiameterRepresentation")) {
      return;
    }
    for (String name : new String[] {from, to}) {
      ProcessEquipmentInterface unit = name == null ? null : units.get(name);
      if (unit instanceof PipeLineInterface) {
        double diameter = ((PipeLineInterface) unit).getDiameter();
        if (diameter > 0.0 && !Double.isInfinite(diameter)) {
          data(segment.getOwnerDocument(), segment, "NominalDiameterRepresentation",
              "ID " + Math.round(diameter * 1000.0) + " mm");
          return;
        }
      }
    }
  }

  /**
   * Tests whether an object carries a data property.
   *
   * @param object object element
   * @param property property name
   * @return true when present
   */
  private static boolean hasData(Element object, String property) {
    return findData(object, property) != null;
  }

  /**
   * Finds a direct data child.
   *
   * @param object object element
   * @param property property name
   * @return the data element, or null
   */
  private static Element findData(Element object, String property) {
    for (org.w3c.dom.Node child = object.getFirstChild(); child != null; child = child.getNextSibling()) {
      if (child instanceof Element && "Data".equals(((Element) child).getTagName())
          && property.equals(((Element) child).getAttribute("property"))) {
        return (Element) child;
      }
    }
    return null;
  }

  /**
   * Removes a data property when present.
   *
   * @param object object element
   * @param property property name
   */
  private static void removeData(Element object, String property) {
    Element data = findData(object, property);
    if (data != null) {
      object.removeChild(data);
    }
  }

  /**
   * Replaces a data property.
   *
   * @param object object element
   * @param property property name
   * @param value new value
   */
  private static void replaceData(Element object, String property, String value) {
    removeData(object, property);
    data(object.getOwnerDocument(), object, property, value);
  }

  private static void references(Document document, Element parent, String property, String id) {
    Element reference = document.createElement("References");
    reference.setAttribute("property", property);
    reference.setAttribute("objects", "#" + identifier(id, "Object"));
    parent.appendChild(reference);
  }

  private static String boundaryLabel(StreamInterface stream, String fallback) {
    try {
      return stream == null || stream.getName() == null || stream.getName().trim().isEmpty() ? fallback
          : stream.getName();
    } catch (RuntimeException ex) {
      return fallback;
    }
  }

  /**
   * Recognizes convergence/control utilities that have no physical equipment symbol.
   *
   * @param unit source simulation object
   * @return whether the unit is numerical rather than physical
   */
  static boolean isNumericalHelper(ProcessEquipmentInterface unit) {
    return unit instanceof Recycle || unit instanceof Calculator || unit instanceof Adjuster;
  }

  /**
   * Recognizes a two-port pipe model, which DEXPI represents as part of a line rather than as equipment.
   *
   * @param unit source simulation object
   * @return whether the unit is a single pipe run
   */
  static boolean isPipeRun(ProcessEquipmentInterface unit) {
    if (!(unit instanceof PipeLineInterface)) {
      return false;
    }
    List<StreamInterface> inlets = unit.getInletStreams();
    List<StreamInterface> outlets = unit.getOutletStreams();
    return inlets != null && inlets.size() == 1 && inlets.get(0) != null && outlets != null && outlets.size() == 1
        && outlets.get(0) != null;
  }

  /**
   * Carries the tag and modelled inside diameter of a pipe run onto its segment.
   *
   * @param segment written segment
   * @param pipe pipe model, or null
   */
  private static void pipeRun(Element segment, ProcessEquipmentInterface pipe) {
    if (pipe == null) {
      return;
    }
    replaceData(segment, "SegmentNumber", pipe.getName());
    double diameter = ((PipeLineInterface) pipe).getDiameter();
    if (diameter > 0.0 && !Double.isInfinite(diameter) && !hasData(segment, "NominalDiameterRepresentation")) {
      data(segment.getOwnerDocument(), segment, "NominalDiameterRepresentation",
          "ID " + Math.round(diameter * 1000.0) + " mm");
    }
  }

  /**
   * Builds stream-identity aliases without introducing physical recycle equipment.
   *
   * @param process source model
   * @return directed aliases for single-stream tear utilities and stream wrappers
   * @throws IOException when a recycle cannot be projected without inventing a mixer
   */
  static Map<StreamInterface, StreamInterface> numericalAliases(ProcessSystem process) throws IOException {
    Map<StreamInterface, StreamInterface> result = new IdentityHashMap<StreamInterface, StreamInterface>();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (isPipeRun(unit)) {
        putAlias(result, unit.getOutletStreams().get(0), unit.getInletStreams().get(0));
      } else if (unit instanceof Recycle || unit instanceof StreamInterface) {
        List<StreamInterface> inlets = unit.getInletStreams();
        List<StreamInterface> outlets = unit instanceof Recycle ? unit.getOutletStreams()
            : Collections.<StreamInterface>emptyList();
        if (unit instanceof Recycle) {
          if (inlets == null || inlets.size() != 1 || outlets == null || outlets.size() != 1 || inlets.get(0) == null
              || outlets.get(0) == null) {
            throw new IOException(
                "DEXPI 2.0.1 recycle projection requires one actual inlet and outlet: " + unit.getName());
          }
          putAlias(result, outlets.get(0), inlets.get(0));
        } else if (inlets != null && inlets.size() == 1 && inlets.get(0) != null) {
          putAlias(result, (StreamInterface) unit, inlets.get(0));
        }
      }
    }
    for (StreamInterface stream : result.keySet()) {
      resolveAlias(stream, result);
    }
    return result;
  }

  /**
   * Adds an unambiguous directed alias.
   *
   * @param aliases identity map
   * @param target downstream stream identity
   * @param source actual upstream stream identity
   * @throws IOException when aliases conflict or refer directly to themselves
   */
  private static void putAlias(Map<StreamInterface, StreamInterface> aliases, StreamInterface target,
      StreamInterface source) throws IOException {
    if (target == source || aliases.containsKey(target) && aliases.get(target) != source) {
      throw new IOException("Ambiguous or self-referential DEXPI 2.0.1 stream alias: " + target.getName());
    }
    aliases.put(target, source);
  }

  /**
   * Resolves a tear/wrapper stream to its physical upstream identity.
   *
   * @param stream requested identity
   * @param aliases directed identity aliases
   * @return physical stream identity
   * @throws IOException when alias chains form a cycle
   */
  static StreamInterface resolveAlias(StreamInterface stream, Map<StreamInterface, StreamInterface> aliases)
      throws IOException {
    Set<StreamInterface> visited = Collections.newSetFromMap(new IdentityHashMap<StreamInterface, Boolean>());
    StreamInterface current = stream;
    while (aliases.containsKey(current)) {
      if (!visited.add(current)) {
        throw new IOException("Cyclic DEXPI 2.0.1 stream alias: " + current.getName());
      }
      current = aliases.get(current);
    }
    return current;
  }

  /**
   * Maps functional valve families without inventing an unprovided body or spring design.
   *
   * @param unit source equipment
   * @return official native 2.0.1 class
   */
  private static String dexpi201Type(ProcessEquipmentInterface unit) {
    if (unit instanceof RefrigerationPlantProjection.Item) {
      RefrigerationPlantProjection.Item item = (RefrigerationPlantProjection.Item) unit;
      return (item.isValve() ? "Plant/Piping." : "Plant/ProcessEquipment.") + item.getDexpiClass();
    }
    if (unit instanceof AirCooler) {
      return "Plant/ProcessEquipment.AirCoolingSystem";
    }
    if (unit instanceof FiredHeater) {
      return "Plant/ProcessEquipment.FiredHeater";
    }
    if (unit instanceof Cooler || unit instanceof HeatExchanger || unit instanceof Heater) {
      // A generic duty model does not establish air cooling, tube construction or firing.
      return "Plant/ProcessEquipment.HeatExchanger";
    }
    if (unit instanceof Mixer) {
      return "Plant/ProcessEquipment.Mixer";
    }
    if (unit instanceof Filter) {
      return "Plant/ProcessEquipment.Filter";
    }
    if (unit instanceof Splitter) {
      List<StreamInterface> outlets = unit.getOutletStreams();
      if (outlets == null || outlets.size() < 2) {
        throw new IllegalArgumentException("DEXPI 2.0.1 PipeTee requires at least two outlets: " + unit.getName());
      }
      return "Plant/Piping.PipeTee";
    }
    if (unit instanceof RuptureDisk) {
      return "Plant/Piping.RuptureDisc";
    }
    if (unit instanceof SafetyValve || unit instanceof SafetyReliefValve) {
      return "Plant/Piping.SafetyValveOrFitting";
    }
    if (unit instanceof CheckValve) {
      return "Plant/Piping.CheckValve";
    }
    if (unit instanceof ThrottlingValve) {
      return "Plant/Piping.OperatedValve";
    }
    return dexpiType(unit);
  }

  private static String dexpiType(ProcessEquipmentInterface unit) {
    if (unit instanceof RuptureDisk) {
      return "Plant/Piping.RuptureDisc";
    }
    if (unit instanceof SafetyValve || unit instanceof SafetyReliefValve) {
      return "Plant/Piping.SafetyValveOrFitting";
    }
    if (unit instanceof CheckValve) {
      return "Plant/Piping.CheckValve";
    }
    if (unit instanceof ESDValve || unit instanceof BlowdownValve || unit instanceof PSDValve
        || unit instanceof HIPPSValve) {
      return "Plant/Piping.OperatedValve";
    }
    if (unit instanceof Compressor) {
      return "Plant/ProcessEquipment.CentrifugalCompressor";
    }
    if (unit instanceof Pump) {
      return "Plant/ProcessEquipment.CentrifugalPump";
    }
    if (unit instanceof Separator) {
      return "Plant/ProcessEquipment.Separator";
    }
    if (unit instanceof Cooler) {
      return "Plant/ProcessEquipment.AirCoolingSystem";
    }
    if (unit instanceof HeatExchanger) {
      return "Plant/ProcessEquipment.TubularHeatExchanger";
    }
    if (unit instanceof Heater) {
      return "Plant/ProcessEquipment.FiredHeater";
    }
    if (unit instanceof Tank) {
      return "Plant/ProcessEquipment.Tank";
    }
    if (unit instanceof ThrottlingValve) {
      return "Plant/Piping.GlobeValve";
    }
    return "Plant/ProcessEquipment.ProcessEquipment";
  }

  private static String identifier(String value, String fallback) {
    String result = value == null ? "" : value.trim().replaceAll("[^A-Za-z0-9_]", "_");
    if (result.isEmpty()) {
      result = fallback;
    }
    if (!Character.isLetter(result.charAt(0)) && result.charAt(0) != '_') {
      result = "N_" + result;
    }
    return result;
  }

  private static void transform(Document document, OutputStream outputStream) throws TransformerException {
    TransformerFactory factory = TransformerFactory.newInstance();
    factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
    Transformer transformer = factory.newTransformer();
    transformer.setOutputProperty(OutputKeys.INDENT, "yes");
    // The JDK 8 transformer requires an explicit indentation width, while newer JDKs default
    // to four spaces. Declare it so golden DEXPI documents are byte-stable across supported JDKs.
    transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "4");
    transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
    transformer.transform(new DOMSource(document), new StreamResult(outputStream));
  }
}

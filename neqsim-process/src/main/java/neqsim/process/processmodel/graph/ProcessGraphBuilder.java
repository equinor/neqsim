package neqsim.process.processmodel.graph;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortInterface;
import neqsim.process.equipment.ejector.Ejector;
import neqsim.process.equipment.energy.EnergyNetworkSolver;
import neqsim.process.equipment.expander.TurboExpanderCompressor;
import neqsim.process.equipment.flare.FlareStack;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.MultiStreamHeatExchangerInterface;
import neqsim.process.equipment.manifold.Manifold;
import neqsim.process.equipment.mixer.MixerInterface;
import neqsim.process.equipment.powergeneration.gasturbine.GasTurbineUnit;
import neqsim.process.equipment.reactor.FurnaceBurner;
import neqsim.process.equipment.splitter.SplitterInterface;
import neqsim.process.equipment.stream.EnergyBus;
import neqsim.process.equipment.stream.EnergyPort;
import neqsim.process.equipment.stream.EnergyPortMode;
import neqsim.process.equipment.stream.EnergyStream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Adjuster;
import neqsim.process.equipment.util.Calculator;
import neqsim.process.equipment.util.SetPoint;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Builder class for constructing a {@link ProcessGraph} from a {@link ProcessSystem}.
 *
 * <p>
 * This class discovers stream connections between equipment units and produces an explicit graph structure that enables
 * topology-based calculation order derivation.
 * </p>
 *
 * <p>
 * Usage:
 * </p>
 *
 * <pre>
 * ProcessSystem system = ...;
 * ProcessGraph graph = ProcessGraphBuilder.buildGraph(system);
 *
 * // Get calculation order derived from topology
 * List&lt;ProcessEquipmentInterface&gt; order = graph.getCalculationOrder();
 *
 * // Partition for parallel execution
 * ProcessGraph.ParallelPartition partition = graph.partitionForParallelExecution();
 * </pre>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class ProcessGraphBuilder {
  private static final Logger logger = LogManager.getLogger(ProcessGraphBuilder.class);

  // ---------------------------------------------------------------------
  // Per-class reflection caches
  //
  // Building a ProcessGraph requires classifying every zero-arg getter and
  // every field on every equipment class as "producer" / "consumer" / "other"
  // based on substring matches against the method or field name. Doing this
  // with String.toLowerCase() + many .contains() calls on every buildGraph()
  // invocation shows up as ~7% of wall-clock time on medium flowsheets
  // (JFR profile, 2026-04-22). The classification is a pure function of the
  // equipment Class, so we cache it.
  //
  // Thread-safety: ConcurrentHashMap + computeIfAbsent. Value arrays are
  // immutable (written once, then only read), so no additional sync needed.
  // ---------------------------------------------------------------------
  private static final Map<Class<?>, Method[]> PRODUCER_METHODS = new ConcurrentHashMap<>();
  private static final Map<Class<?>, Method[]> CONSUMER_METHODS = new ConcurrentHashMap<>();
  private static final Map<Class<?>, Field[]> INLET_FIELDS = new ConcurrentHashMap<>();

  private ProcessGraphBuilder() {
    // Static utility class
  }

  /**
   * Builds a process graph from a ProcessSystem.
   *
   * @param system the process system
   * @return the constructed graph
   */
  public static ProcessGraph buildGraph(ProcessSystem system) {
    if (system == null) {
      throw new IllegalArgumentException("system cannot be null");
    }

    ProcessGraph graph = new ProcessGraph();

    // Add all equipment as nodes
    List<ProcessEquipmentInterface> units = system.getUnitOperations();
    for (ProcessEquipmentInterface unit : units) {
      graph.addNode(unit);
    }

    // Build a map from stream objects to units that produce them (as outputs)
    Map<Object, ProcessEquipmentInterface> streamToProducer = new IdentityHashMap<>();

    // First pass: identify stream producers.
    // We process non-Stream equipment FIRST so that streams produced by real
    // equipment (e.g., Recycle.setOutletStream, Splitter outputs) take priority
    // over "Stream produces itself" mappings. This ensures a Stream used as the
    // outlet of a Recycle is correctly linked back to the Recycle in the graph,
    // which is required for cycle detection and recycle convergence.
    for (ProcessEquipmentInterface unit : units) {
      if (unit instanceof StreamInterface) {
        // Defer Stream self-registration to pass 1b below.
        continue;
      }

      // TwoPort equipment produces outStream
      if (unit instanceof TwoPortInterface) {
        StreamInterface outStream = ((TwoPortInterface) unit).getOutletStream();
        if (outStream != null) {
          streamToProducer.put(outStream, unit);
        }
      }

      // Splitters produce split streams - use reflection since getSplitStream array
      // not in
      // interface
      if (unit instanceof SplitterInterface) {
        collectSplitStreams(unit, streamToProducer);
      }

      // Mixers produce mixed stream
      if (unit instanceof MixerInterface) {
        MixerInterface mixer = (MixerInterface) unit;
        StreamInterface outStream = mixer.getOutletStream();
        if (outStream != null) {
          streamToProducer.put(outStream, unit);
        }
      }

      if (unit instanceof GasTurbineUnit && ((GasTurbineUnit) unit).hasExhaustStream()) {
        streamToProducer.put(((GasTurbineUnit) unit).getExhaustStream(), unit);
      }

      // HeatExchangers produce two output streams
      if (unit instanceof HeatExchanger) {
        HeatExchanger hx = (HeatExchanger) unit;
        for (int i = 0; i < 2; i++) {
          StreamInterface outStream = hx.getOutStream(i);
          if (outStream != null) {
            streamToProducer.put(outStream, unit);
          }
        }
      }

      // MultiStreamHeatExchangers produce multiple output streams
      if (unit instanceof MultiStreamHeatExchangerInterface) {
        MultiStreamHeatExchangerInterface mshx = (MultiStreamHeatExchangerInterface) unit;
        for (int i = 0; i < 20; i++) { // Reasonable upper limit
          try {
            StreamInterface outStream = mshx.getOutStream(i);
            if (outStream != null) {
              streamToProducer.put(outStream, unit);
            }
          } catch (Exception e) {
            break; // No more streams
          }
        }
      }

      // TurboExpanderCompressor produces expander and compressor outlet streams
      if (unit instanceof TurboExpanderCompressor) {
        TurboExpanderCompressor tec = (TurboExpanderCompressor) unit;
        StreamInterface expanderOut = tec.getExpanderOutletStream();
        if (expanderOut != null) {
          streamToProducer.put(expanderOut, unit);
        }
        StreamInterface compressorOut = tec.getCompressorOutletStream();
        if (compressorOut != null) {
          streamToProducer.put(compressorOut, unit);
        }
      }

      // Ejector produces mixed outlet stream from motive and suction streams
      if (unit instanceof Ejector) {
        Ejector ejector = (Ejector) unit;
        StreamInterface mixedOut = ejector.getMixedStream();
        if (mixedOut != null) {
          streamToProducer.put(mixedOut, unit);
        }
      }

      // FurnaceBurner produces outlet stream from fuel and air combustion
      if (unit instanceof FurnaceBurner) {
        FurnaceBurner burner = (FurnaceBurner) unit;
        StreamInterface outStream = burner.getOutletStream();
        if (outStream != null) {
          streamToProducer.put(outStream, unit);
        }
      }

      // FlareStack has no outlet stream - it combusts relief gas to atmosphere
      // No producer streams to register for FlareStack

      // Manifold produces split streams (N inputs -> M outputs)
      if (unit instanceof Manifold) {
        Manifold manifold = (Manifold) unit;
        int numOutputs = manifold.getNumberOfOutputStreams();
        for (int i = 0; i < numOutputs; i++) {
          StreamInterface outStream = manifold.getSplitStream(i);
          if (outStream != null) {
            streamToProducer.put(outStream, unit);
          }
        }
        // Also the mixed stream (intermediate)
        StreamInterface mixedStream = manifold.getMixedStream();
        if (mixedStream != null) {
          streamToProducer.put(mixedStream, unit);
        }
      }

      // Separators produce gas and liquid outlet streams.
      // Covers Separator, ThreePhaseSeparator, SimpleAbsorber, SimpleTEGAbsorber,
      // GasScrubber, and any other subclass that exposes the standard outlet API.
      if (unit instanceof neqsim.process.equipment.separator.Separator) {
        neqsim.process.equipment.separator.Separator sep = (neqsim.process.equipment.separator.Separator) unit;
        try {
          StreamInterface gasOut = sep.getGasOutStream();
          if (gasOut != null) {
            streamToProducer.put(gasOut, unit);
          }
        } catch (Exception ex) {
          // Some subclasses may throw if not yet configured; ignore.
        }
        try {
          StreamInterface liqOut = sep.getLiquidOutStream();
          if (liqOut != null) {
            streamToProducer.put(liqOut, unit);
          }
        } catch (Exception ex) {
          // ignore
        }
      }

      // ThreePhaseSeparator additionally produces water and oil outlet streams.
      if (unit instanceof neqsim.process.equipment.separator.ThreePhaseSeparator) {
        neqsim.process.equipment.separator.ThreePhaseSeparator tps = (neqsim.process.equipment.separator.ThreePhaseSeparator) unit;
        try {
          StreamInterface waterOut = tps.getWaterOutStream();
          if (waterOut != null) {
            streamToProducer.put(waterOut, unit);
          }
        } catch (Exception ex) {
          // ignore
        }
        try {
          StreamInterface oilOut = tps.getOilOutStream();
          if (oilOut != null) {
            streamToProducer.put(oilOut, unit);
          }
        } catch (Exception ex) {
          // ignore
        }
      }

      // DistillationColumn produces gas (top) and liquid (bottoms) outlet streams.
      if (unit instanceof neqsim.process.equipment.distillation.DistillationColumn) {
        neqsim.process.equipment.distillation.DistillationColumn col = (neqsim.process.equipment.distillation.DistillationColumn) unit;
        try {
          StreamInterface gasOut = col.getGasOutStream();
          if (gasOut != null) {
            streamToProducer.put(gasOut, unit);
          }
        } catch (Exception ex) {
          // ignore
        }
        try {
          StreamInterface liqOut = col.getLiquidOutStream();
          if (liqOut != null) {
            streamToProducer.put(liqOut, unit);
          }
        } catch (Exception ex) {
          // ignore
        }
      }

      // Also check for common outlet method patterns
      collectProducedStreams(unit, streamToProducer);

      // Uniform catch-all: any equipment that overrides getOutletStreams() on
      // ProcessEquipmentInterface reports its outlets directly. This covers
      // multiport equipment (ComponentSplitter, PlugFlowReactor, BiogasUpgrader,
      // FermentationReactor, PyrolysisReactor, BiomassGasifier, AnaerobicDigester,
      // AmmoniaSynthesisReactor, SimpleAmineAbsorber, LNGAgeingScenario, PLEM,
      // LoopedPipeNetwork, ...) and any future equipment without needing a
      // bespoke branch. Using putIfAbsent preserves earlier explicit mappings.
      try {
        List<StreamInterface> reportedOutlets = unit.getOutletStreams();
        if (reportedOutlets != null) {
          for (StreamInterface out : reportedOutlets) {
            if (out != null) {
              streamToProducer.putIfAbsent(out, unit);
            }
          }
        }
      } catch (Exception ex) {
        // Some equipment may throw if not yet configured; ignore.
      }
    }

    // A Calculator may own a standalone output Stream without that Stream being
    // registered as a unit operation. Register that relationship after all
    // physical producers have had first refusal, so downstream consumers still
    // depend on the Calculator and recycle SCC detection can see the feedback.
    for (ProcessEquipmentInterface unit : units) {
      if (unit instanceof Calculator) {
        ProcessEquipmentInterface output = ((Calculator) unit).getOutputVariable();
        if (output instanceof StreamInterface) {
          streamToProducer.putIfAbsent(output, unit);
        }
      }
    }

    // Pass 1b: Stream units default to producing themselves, but only if no
    // real producer has already claimed them (e.g., a Recycle's outlet).
    for (ProcessEquipmentInterface unit : units) {
      if (unit instanceof StreamInterface) {
        streamToProducer.putIfAbsent(unit, unit);
      }
    }

    // Second pass: identify stream consumers and create edges
    for (ProcessEquipmentInterface unit : units) {
      // Stream units may be produced by other equipment (e.g.,
      // Recycle.setOutletStream,
      // or a Stream wrapping another upstream Stream via setStream). In both cases
      // create an edge from the producer to this Stream so the graph partitioner
      // places it AFTER its source equipment, and so recycle cycles are detected
      // when the outlet stream of a Recycle is registered as its own unit.
      if (unit instanceof StreamInterface) {
        // Case 1: this stream is registered as an outlet of another equipment.
        ProcessEquipmentInterface producer = streamToProducer.get(unit);
        if (producer != null && producer != unit) {
          createEdgeFromProducer(graph, streamToProducer, unit, unit);
        }
        // Case 2: Stream wraps another upstream Stream via the `stream` field.
        try {
          java.lang.reflect.Field streamField = findField(unit.getClass(), "stream");
          if (streamField != null) {
            streamField.setAccessible(true);
            Object wrapped = streamField.get(unit);
            if (wrapped instanceof StreamInterface && wrapped != unit) {
              createEdgeFromProducer(graph, streamToProducer, wrapped, unit);
            }
          }
        } catch (Exception ex) {
          // Ignore; Stream without wrapped source is a genuine feed.
        }
        continue;
      }

      // TwoPort equipment consumes inStream
      if (unit instanceof TwoPortInterface) {
        StreamInterface inStream = ((TwoPortInterface) unit).getInletStream();
        if (inStream != null) {
          createEdgeFromProducer(graph, streamToProducer, inStream, unit);
        }
      }

      // Mixers consume multiple streams - use reflection since getStream(i) not in
      // interface
      if (unit instanceof MixerInterface) {
        collectMixerInputStreamsAndCreateEdges(unit, graph, streamToProducer);
      }

      // Recycle units consume input streams via addStream(..). They hold inputs
      // in a `streams` ArrayList identical to Mixer, but Recycle does not
      // implement MixerInterface. Without explicit handling, edges feeding a
      // Recycle are missing and recycle cycles are not detected by the graph,
      // causing Phase 2 iteration to be skipped entirely.
      if (unit instanceof neqsim.process.equipment.util.Recycle) {
        collectMixerInputStreamsAndCreateEdges(unit, graph, streamToProducer);
      }

      // DistillationColumn consumes feed streams attached to its trays via
      // getTray(n).addStream(..) and addFeedStream(..). Each tray extends Mixer
      // and holds the feeds in a `streams` ArrayList. Walk all trays to collect
      // edges so downstream recycles (e.g., a reboil gas recycle) correctly
      // participate in cycle detection.
      if (unit instanceof neqsim.process.equipment.distillation.DistillationColumn) {
        collectDistillationFeedsAndCreateEdges(unit, graph, streamToProducer);
      }

      // HeatExchangers consume two input streams
      if (unit instanceof HeatExchanger) {
        HeatExchanger hx = (HeatExchanger) unit;
        for (int i = 0; i < 2; i++) {
          StreamInterface inStream = hx.getInStream(i);
          if (inStream != null) {
            createEdgeFromProducer(graph, streamToProducer, inStream, unit);
          }
        }
      }

      // MultiStreamHeatExchangers consume multiple input streams
      if (unit instanceof MultiStreamHeatExchangerInterface) {
        MultiStreamHeatExchangerInterface mshx = (MultiStreamHeatExchangerInterface) unit;
        for (int i = 0; i < 20; i++) { // Reasonable upper limit
          try {
            StreamInterface inStream = mshx.getInStream(i);
            if (inStream != null) {
              createEdgeFromProducer(graph, streamToProducer, inStream, unit);
            }
          } catch (Exception e) {
            break; // No more streams
          }
        }
        // Some multi-stream HX (e.g., LNGHeatExchanger) defer registering input
        // streams via a `pendingStreams` list until run() is called. At graph
        // build time those streams are not yet visible through getInStream(),
        // so scan the pendingStreams field directly to create the dependency
        // edges required for correct execution order in parallel mode.
        collectPendingStreamsAndCreateEdges(unit, graph, streamToProducer);
      }

      // TurboExpanderCompressor consumes expander and compressor feed streams
      if (unit instanceof TurboExpanderCompressor) {
        TurboExpanderCompressor tec = (TurboExpanderCompressor) unit;
        StreamInterface expanderFeed = tec.getExpanderFeedStream();
        if (expanderFeed != null) {
          createEdgeFromProducer(graph, streamToProducer, expanderFeed, unit);
        }
        StreamInterface compressorFeed = tec.getCompressorFeedStream();
        if (compressorFeed != null) {
          createEdgeFromProducer(graph, streamToProducer, compressorFeed, unit);
        }
      }

      // Ejector consumes motive and suction streams
      if (unit instanceof Ejector) {
        Ejector ejector = (Ejector) unit;
        StreamInterface motiveStream = ejector.getMotiveStream();
        if (motiveStream != null) {
          createEdgeFromProducer(graph, streamToProducer, motiveStream, unit);
        }
        StreamInterface suctionStream = ejector.getSuctionStream();
        if (suctionStream != null) {
          createEdgeFromProducer(graph, streamToProducer, suctionStream, unit);
        }
      }

      // FurnaceBurner consumes fuel inlet and air inlet streams
      if (unit instanceof FurnaceBurner) {
        FurnaceBurner burner = (FurnaceBurner) unit;
        StreamInterface fuelInlet = burner.getFuelInlet();
        if (fuelInlet != null) {
          createEdgeFromProducer(graph, streamToProducer, fuelInlet, unit);
        }
        StreamInterface airInlet = burner.getAirInlet();
        if (airInlet != null) {
          createEdgeFromProducer(graph, streamToProducer, airInlet, unit);
        }
      }

      // FlareStack consumes relief inlet, air assist, and steam assist streams
      if (unit instanceof FlareStack) {
        FlareStack flare = (FlareStack) unit;
        StreamInterface reliefInlet = flare.getReliefInlet();
        if (reliefInlet != null) {
          createEdgeFromProducer(graph, streamToProducer, reliefInlet, unit);
        }
        StreamInterface airAssist = flare.getAirAssist();
        if (airAssist != null) {
          createEdgeFromProducer(graph, streamToProducer, airAssist, unit);
        }
        StreamInterface steamAssist = flare.getSteamAssist();
        if (steamAssist != null) {
          createEdgeFromProducer(graph, streamToProducer, steamAssist, unit);
        }
      }

      // Manifold consumes multiple input streams (via internal mixer)
      if (unit instanceof Manifold) {
        Manifold manifold = (Manifold) unit;
        // Access the internal mixer's streams via reflection
        try {
          Field mixerField = Manifold.class.getDeclaredField("localmixer");
          mixerField.setAccessible(true);
          Object mixer = mixerField.get(manifold);
          if (mixer != null) {
            // Access the streams list from the internal mixer
            Field streamsField = findField(mixer.getClass(), "streams");
            if (streamsField != null) {
              streamsField.setAccessible(true);
              Object value = streamsField.get(mixer);
              if (value instanceof java.util.List) {
                @SuppressWarnings("unchecked")
                java.util.List<StreamInterface> streams = (java.util.List<StreamInterface>) value;
                for (StreamInterface stream : streams) {
                  if (stream != null) {
                    // Create edge TO the manifold (not to
                    // internal mixer)
                    createEdgeFromProducer(graph, streamToProducer, stream, unit);
                  }
                }
              }
            }
          }
        } catch (Exception e) {
          logger.debug("Could not access Manifold internal mixer: {}", e.getMessage());
        }
      }

      // Also check for inlet streams via reflection
      collectConsumedStreamsAndCreateEdges(unit, graph, streamToProducer);

      // Uniform catch-all: any equipment that overrides getInletStreams() on
      // ProcessEquipmentInterface reports its inlets directly. This covers
      // multiport equipment and any future equipment without needing a
      // bespoke branch. createEdgeFromProducer dedupes edges internally.
      try {
        List<StreamInterface> reportedInlets = unit.getInletStreams();
        if (reportedInlets != null) {
          for (StreamInterface in : reportedInlets) {
            if (in != null) {
              createEdgeFromProducer(graph, streamToProducer, in, unit);
            }
          }
        }
      } catch (Exception ex) {
        // Some equipment may throw if not yet configured; ignore.
      }
    }

    // Third pass: add typed energy dependencies. Calculation mode, rather than
    // physical direction, determines scheduling order. A point-to-point
    // EnergyStream permits one producer and one consumer; EnergyBus supports
    // multi-party generation, demand, and balancing.
    Map<EnergyStream, List<ProcessEquipmentInterface>> energyToProducers = new IdentityHashMap<EnergyStream, List<ProcessEquipmentInterface>>();
    Map<EnergyStream, List<ProcessEquipmentInterface>> energyToConsumers = new IdentityHashMap<EnergyStream, List<ProcessEquipmentInterface>>();
    Map<EnergyStream, EnergyNetworkSolver> energyToSolver = new IdentityHashMap<EnergyStream, EnergyNetworkSolver>();

    for (ProcessEquipmentInterface unit : units) {
      if (unit instanceof EnergyNetworkSolver) {
        EnergyNetworkSolver solver = (EnergyNetworkSolver) unit;
        for (EnergyBus bus : solver.getEnergyBuses()) {
          EnergyNetworkSolver previous = energyToSolver.put(bus, solver);
          if (previous != null && previous != solver) {
            throw new IllegalStateException("Energy bus " + bus.getName() + " is assigned to multiple solvers: "
                + previous.getName() + " and " + solver.getName());
          }
        }
      }
      for (EnergyPort port : unit.getEnergyPorts().values()) {
        if (!port.isConnected()) {
          continue;
        }
        EnergyStream stream = port.getEnergyStream();
        Map<EnergyStream, List<ProcessEquipmentInterface>> targetMap = null;
        String role = null;
        if (port.getMode() == EnergyPortMode.CALCULATED) {
          targetMap = energyToProducers;
          role = "calculation producers";
        } else if (port.getMode() == EnergyPortMode.SPECIFICATION || port.getMode() == EnergyPortMode.BALANCE) {
          targetMap = energyToConsumers;
          role = "specification or balance consumers";
        }
        if (targetMap == null) {
          continue;
        }

        List<ProcessEquipmentInterface> connectedUnits = targetMap.get(stream);
        if (connectedUnits == null) {
          connectedUnits = new ArrayList<ProcessEquipmentInterface>();
          targetMap.put(stream, connectedUnits);
        }
        if (!(stream instanceof EnergyBus) && !connectedUnits.isEmpty() && connectedUnits.get(0) != unit) {
          throw new IllegalStateException("Point-to-point energy stream " + stream.getName() + " has multiple " + role
              + ": " + connectedUnits.get(0).getName() + " and " + unit.getName()
              + ". Use EnergyBus for multi-party distribution.");
        }
        addByIdentityIfAbsent(connectedUnits, unit);
      }
    }

    for (Map.Entry<EnergyStream, List<ProcessEquipmentInterface>> entry : energyToProducers.entrySet()) {
      List<ProcessEquipmentInterface> consumers = energyToConsumers.get(entry.getKey());
      EnergyNetworkSolver solver = energyToSolver.get(entry.getKey());
      if (solver != null) {
        for (ProcessEquipmentInterface producer : entry.getValue()) {
          if (producer != solver) {
            addEnergyEdgeIfAbsent(graph, producer, solver, entry.getKey());
          }
        }
        if (consumers != null) {
          for (ProcessEquipmentInterface consumer : consumers) {
            if (consumer != solver) {
              addEnergyEdgeIfAbsent(graph, solver, consumer, entry.getKey());
            }
          }
        }
      } else if (consumers != null) {
        for (ProcessEquipmentInterface producer : entry.getValue()) {
          for (ProcessEquipmentInterface consumer : consumers) {
            if (producer != consumer) {
              addEnergyEdgeIfAbsent(graph, producer, consumer, entry.getKey());
            }
          }
        }
      }
    }

    // A bus can contain only specification/balance participants and a solver
    // (for example a grid connection or pre-populated external contribution).
    for (Map.Entry<EnergyStream, List<ProcessEquipmentInterface>> entry : energyToConsumers.entrySet()) {
      EnergyNetworkSolver solver = energyToSolver.get(entry.getKey());
      if (solver == null || energyToProducers.containsKey(entry.getKey())) {
        continue;
      }
      for (ProcessEquipmentInterface consumer : entry.getValue()) {
        if (consumer != solver) {
          addEnergyEdgeIfAbsent(graph, solver, consumer, entry.getKey());
        }
      }
    }

    // Fourth pass: add signal edges for Calculator and Adjuster units.
    // These units represent calculation/control dependencies, not physical
    // material streams. Signal edges keep calculation order correct and allow
    // diagram exporters to render dashed signal lines instead of solid piping.
    for (ProcessEquipmentInterface unit : units) {
      if (unit instanceof GasTurbineUnit) {
        for (ProcessEquipmentInterface load : ((GasTurbineUnit) unit).getDrivenCompressors()) {
          addSignalEdgeIfAbsent(graph, load, unit, "shaft:" + load.getName() + "->" + unit.getName());
        }
      }
      if (unit instanceof Calculator) {
        Calculator calc = (Calculator) unit;
        ProcessNode calcNode = graph.getNode(calc);
        if (calcNode == null) {
          continue;
        }

        // Signal edges: each input variable equipment -> Calculator
        for (ProcessEquipmentInterface inputEquip : calc.getInputVariable()) {
          ProcessEquipmentInterface signalSource = inputEquip;
          if (graph.getNode(signalSource) == null && inputEquip instanceof StreamInterface) {
            signalSource = streamToProducer.get(inputEquip);
          }
          addSignalEdgeIfAbsent(graph, signalSource, calc, "signal:" + safeName(inputEquip) + "->" + calc.getName());
        }

        // Signal edge: Calculator -> output variable equipment
        ProcessEquipmentInterface outputEquip = calc.getOutputVariable();
        addSignalEdgeIfAbsent(graph, calc, outputEquip, "signal:" + calc.getName() + "->" + safeName(outputEquip));
      }

      if (unit instanceof Adjuster) {
        Adjuster adjuster = (Adjuster) unit;
        addSignalEdgeIfAbsent(graph, adjuster.getTargetEquipment(), adjuster,
            "signal:" + safeName(adjuster.getTargetEquipment()) + "->" + adjuster.getName());
        addSignalEdgeIfAbsent(graph, adjuster, adjuster.getAdjustedEquipment(),
            "signal:" + adjuster.getName() + "->" + safeName(adjuster.getAdjustedEquipment()));
      }

      if (unit instanceof SetPoint) {
        SetPoint setPoint = (SetPoint) unit;
        addSignalEdgeIfAbsent(graph, setPoint.getSourceEquipment(), setPoint,
            "signal:" + safeName(setPoint.getSourceEquipment()) + "->" + setPoint.getName());
        addSignalEdgeIfAbsent(graph, setPoint, setPoint.getTargetEquipment(),
            "signal:" + setPoint.getName() + "->" + safeName(setPoint.getTargetEquipment()));
      }

      // Uniform catch-all: equipment that reads results of other equipment
      // outside the stream and energy topology reports those sources itself.
      try {
        List<ProcessEquipmentInterface> signalSources = unit.getSignalSources();
        if (signalSources != null) {
          for (ProcessEquipmentInterface source : signalSources) {
            if (source != null && source != unit) {
              addSignalEdgeIfAbsent(graph, source, unit, "signal:" + safeName(source) + "->" + unit.getName());
            }
          }
        }
      } catch (Exception ex) {
        // Some equipment may throw if not yet configured; ignore.
      }
    }

    return graph;
  }

  /**
   * Collects split streams from a Splitter via reflection. Uses the splitStream field or getSplitStream(int) method.
   *
   * @param unit the splitter unit to collect streams from
   * @param streamToProducer map to store stream to producer associations
   */
  private static void collectSplitStreams(ProcessEquipmentInterface unit,
      Map<Object, ProcessEquipmentInterface> streamToProducer) {
    // Try to access splitStream field directly
    try {
      Field splitStreamField = findField(unit.getClass(), "splitStream");
      if (splitStreamField != null) {
        splitStreamField.setAccessible(true);
        Object value = splitStreamField.get(unit);
        if (value != null && value.getClass().isArray()) {
          int length = Array.getLength(value);
          for (int i = 0; i < length; i++) {
            Object element = Array.get(value, i);
            if (element instanceof StreamInterface) {
              streamToProducer.put(element, unit);
            }
          }
        }
      }
    } catch (Exception e) {
      // Ignore and try getSplitStream(int) method
    }

    // Fallback: try getSplitStream(int) for indexed access
    SplitterInterface splitter = (SplitterInterface) unit;
    for (int i = 0; i < 20; i++) { // Reasonable upper limit
      try {
        StreamInterface stream = splitter.getSplitStream(i);
        if (stream != null) {
          streamToProducer.put(stream, unit);
        }
      } catch (Exception e) {
        break; // No more split streams
      }
    }
  }

  /**
   * Collects input streams from a Mixer and creates edges. Uses reflection since getStream(int) is not in
   * MixerInterface.
   *
   * @param unit the mixer unit to collect streams from
   * @param graph the process graph to add edges to
   * @param streamToProducer map of stream to producer associations
   */
  private static void collectMixerInputStreamsAndCreateEdges(ProcessEquipmentInterface unit, ProcessGraph graph,
      Map<Object, ProcessEquipmentInterface> streamToProducer) {
    // Try to access streams ArrayList directly
    try {
      Field streamsField = findField(unit.getClass(), "streams");
      if (streamsField != null) {
        streamsField.setAccessible(true);
        Object value = streamsField.get(unit);
        if (value instanceof java.util.List) {
          @SuppressWarnings("unchecked")
          java.util.List<StreamInterface> streams = (java.util.List<StreamInterface>) value;
          for (StreamInterface stream : streams) {
            if (stream != null) {
              createEdgeFromProducer(graph, streamToProducer, stream, unit);
            }
          }
          return;
        }
      }
    } catch (Exception e) {
      // Try method-based approach
    }

    // Fallback: try getStream(int) method via reflection
    try {
      Method getNumberMethod = unit.getClass().getMethod("getNumberOfInputStreams");
      Method getStreamMethod = unit.getClass().getMethod("getStream", int.class);
      int numStreams = (Integer) getNumberMethod.invoke(unit);
      for (int i = 0; i < numStreams; i++) {
        StreamInterface stream = (StreamInterface) getStreamMethod.invoke(unit, i);
        if (stream != null) {
          createEdgeFromProducer(graph, streamToProducer, stream, unit);
        }
      }
    } catch (Exception e) {
      // Ignore - methods may not exist
    }
  }

  /**
   * Finds a field in the class hierarchy.
   *
   * @param clazz the class to search in (including superclasses)
   * @param fieldName the name of the field to find
   * @return the Field object, or null if not found
   */
  private static Field findField(Class<?> clazz, String fieldName) {
    Class<?> type = clazz;
    while (type != null && type != Object.class) {
      try {
        return type.getDeclaredField(fieldName);
      } catch (NoSuchFieldException e) {
        type = type.getSuperclass();
      }
    }
    return null;
  }

  /**
   * Creates edges from producers to a unit for any streams listed in the unit's {@code pendingStreams} field. Used by
   * multi-stream heat exchangers (e.g., LNGHeatExchanger) that defer registering input streams until {@code run()}.
   *
   * @param unit the process equipment unit holding the pendingStreams list
   * @param graph the process graph to add edges to
   * @param streamToProducer map of stream-to-producer relationships
   */
  private static void collectPendingStreamsAndCreateEdges(ProcessEquipmentInterface unit, ProcessGraph graph,
      Map<Object, ProcessEquipmentInterface> streamToProducer) {
    try {
      Field pendingField = findField(unit.getClass(), "pendingStreams");
      if (pendingField == null) {
        return;
      }
      pendingField.setAccessible(true);
      Object value = pendingField.get(unit);
      if (value instanceof java.util.List) {
        for (Object s : (java.util.List<?>) value) {
          if (s instanceof StreamInterface) {
            createEdgeFromProducer(graph, streamToProducer, s, unit);
          }
        }
      }
    } catch (Exception ex) {
      logger.debug("Could not access pendingStreams for {}: {}", unit.getName(), ex.getMessage());
    }
  }

  /**
   * Creates edges from producers to a DistillationColumn for every feed stream attached to any tray (via
   * {@code getTray(n).addStream(..)} or {@code addFeedStream(..)}). Each tray extends Mixer and holds its feeds in a
   * {@code streams} ArrayList; we walk the column's {@code trays} list and read each tray's {@code streams} field via
   * reflection.
   *
   * @param unit the DistillationColumn unit
   * @param graph the process graph to add edges to
   * @param streamToProducer map of stream-to-producer relationships
   */
  private static void collectDistillationFeedsAndCreateEdges(ProcessEquipmentInterface unit, ProcessGraph graph,
      Map<Object, ProcessEquipmentInterface> streamToProducer) {
    try {
      Field traysField = findField(unit.getClass(), "trays");
      if (traysField == null) {
        return;
      }
      traysField.setAccessible(true);
      Object traysValue = traysField.get(unit);
      if (!(traysValue instanceof java.util.List)) {
        return;
      }
      for (Object tray : (java.util.List<?>) traysValue) {
        if (tray == null) {
          continue;
        }
        Field streamsField = findField(tray.getClass(), "streams");
        if (streamsField == null) {
          continue;
        }
        streamsField.setAccessible(true);
        Object streamsValue = streamsField.get(tray);
        if (streamsValue instanceof java.util.List) {
          for (Object s : (java.util.List<?>) streamsValue) {
            if (s instanceof StreamInterface) {
              createEdgeFromProducer(graph, streamToProducer, s, unit);
            }
          }
        }
      }
    } catch (Exception ex) {
      logger.debug("Could not walk distillation trays for {}: {}", unit.getName(), ex.getMessage());
    }
  }

  /**
   * Collects streams produced by a unit via common getter methods.
   *
   * @param unit the process equipment unit to analyze
   * @param streamToProducer map to store stream-to-producer relationships
   */
  private static void collectProducedStreams(ProcessEquipmentInterface unit,
      Map<Object, ProcessEquipmentInterface> streamToProducer) {
    for (Method method : getProducerMethods(unit.getClass())) {
      Class<?> returnType = method.getReturnType();
      if (StreamInterface.class.isAssignableFrom(returnType)) {
        Object result = invokeMethod(unit, method);
        if (result instanceof StreamInterface) {
          streamToProducer.putIfAbsent(result, unit);
        }
      } else if (returnType.isArray() && StreamInterface.class.isAssignableFrom(returnType.getComponentType())) {
        Object result = invokeMethod(unit, method);
        if (result != null) {
          int length = Array.getLength(result);
          for (int i = 0; i < length; i++) {
            Object element = Array.get(result, i);
            if (element instanceof StreamInterface) {
              streamToProducer.putIfAbsent(element, unit);
            }
          }
        }
      }
    }
  }

  /**
   * Returns the cached list of zero-argument methods on {@code cls} whose name classifies as a producer (outlet) and
   * that return a StreamInterface (or array of StreamInterface). Computed once per Class.
   *
   * @param cls equipment class to inspect
   * @return filtered producer methods for {@code cls}
   */
  private static Method[] getProducerMethods(Class<?> cls) {
    Method[] cached = PRODUCER_METHODS.get(cls);
    if (cached != null) {
      return cached;
    }
    List<Method> out = new ArrayList<>();
    for (Method method : cls.getMethods()) {
      if (method.getDeclaringClass() == Object.class || method.getParameterCount() != 0) {
        continue;
      }
      String methodName = method.getName().toLowerCase();
      boolean isOutlet = methodName.contains("outlet") || methodName.contains("outstream")
          || methodName.contains("product") || methodName.contains("split") || methodName.contains("mixed")
          || methodName.contains("discharge") || methodName.contains("bottom") || methodName.contains("top")
          || methodName.contains("gasout") || methodName.contains("liquidout") || methodName.contains("vaporout")
          || methodName.contains("waterout");
      boolean isInlet = methodName.contains("inlet") || methodName.contains("instream") || methodName.contains("feed");
      if (!isOutlet || isInlet) {
        continue;
      }
      Class<?> returnType = method.getReturnType();
      if (StreamInterface.class.isAssignableFrom(returnType)) {
        out.add(method);
      } else if (returnType.isArray() && StreamInterface.class.isAssignableFrom(returnType.getComponentType())) {
        out.add(method);
      }
    }
    Method[] arr = out.toArray(new Method[0]);
    PRODUCER_METHODS.putIfAbsent(cls, arr);
    return arr;
  }

  /**
   * Collects streams consumed by a unit and creates edges.
   *
   * @param unit the process equipment unit to analyze
   * @param graph the process graph to add edges to
   * @param streamToProducer map of stream-to-producer relationships
   */
  private static void collectConsumedStreamsAndCreateEdges(ProcessEquipmentInterface unit, ProcessGraph graph,
      Map<Object, ProcessEquipmentInterface> streamToProducer) {
    Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());

    for (Method method : getConsumerMethods(unit.getClass())) {
      Object result = invokeMethod(unit, method);
      if (result instanceof StreamInterface && !visited.contains(result)) {
        visited.add(result);
        createEdgeFromProducer(graph, streamToProducer, result, unit);
      }
    }

    // Also scan fields for streams named as inlets
    scanFieldsForInletStreams(unit, graph, streamToProducer, visited);
  }

  /**
   * Returns the cached list of zero-argument methods on {@code cls} whose name classifies as a consumer (inlet) and
   * that return a StreamInterface. Computed once per Class.
   *
   * @param cls equipment class to inspect
   * @return filtered consumer methods for {@code cls}
   */
  private static Method[] getConsumerMethods(Class<?> cls) {
    Method[] cached = CONSUMER_METHODS.get(cls);
    if (cached != null) {
      return cached;
    }
    List<Method> out = new ArrayList<>();
    for (Method method : cls.getMethods()) {
      if (method.getDeclaringClass() == Object.class || method.getParameterCount() != 0) {
        continue;
      }
      String methodName = method.getName().toLowerCase();
      boolean isInlet = methodName.contains("inlet") || methodName.contains("instream") || methodName.contains("feed")
          || methodName.contains("input") || methodName.contains("suction");
      boolean isOutlet = methodName.contains("outlet") || methodName.contains("outstream")
          || methodName.contains("product") || methodName.contains("split") || methodName.contains("mixed")
          || methodName.contains("discharge");
      if (!isInlet || isOutlet) {
        continue;
      }
      if (StreamInterface.class.isAssignableFrom(method.getReturnType())) {
        out.add(method);
      }
    }
    Method[] arr = out.toArray(new Method[0]);
    CONSUMER_METHODS.putIfAbsent(cls, arr);
    return arr;
  }

  /**
   * Scans fields for inlet streams.
   *
   * @param unit the process equipment unit to scan
   * @param graph the process graph to add edges to
   * @param streamToProducer map of stream-to-producer relationships
   * @param visited set of already visited streams to avoid duplicates
   */
  private static void scanFieldsForInletStreams(ProcessEquipmentInterface unit, ProcessGraph graph,
      Map<Object, ProcessEquipmentInterface> streamToProducer, Set<Object> visited) {
    for (Field field : getInletFields(unit.getClass())) {
      try {
        Class<?> fieldType = field.getType();

        if (StreamInterface.class.isAssignableFrom(fieldType)) {
          Object value = field.get(unit);
          if (value instanceof StreamInterface && !visited.contains(value)) {
            visited.add(value);
            createEdgeFromProducer(graph, streamToProducer, value, unit);
          }
        } else if (MixerInterface.class.isAssignableFrom(fieldType)) {
          Object mixer = field.get(unit);
          if (mixer instanceof MixerInterface) {
            Field streamsField = findField(mixer.getClass(), "streams");
            if (streamsField != null) {
              streamsField.setAccessible(true);
              Object streamsValue = streamsField.get(mixer);
              if (streamsValue instanceof java.util.List) {
                @SuppressWarnings("unchecked")
                java.util.List<StreamInterface> streams = (java.util.List<StreamInterface>) streamsValue;
                for (StreamInterface inletStream : streams) {
                  if (inletStream != null && !visited.contains(inletStream)) {
                    visited.add(inletStream);
                    createEdgeFromProducer(graph, streamToProducer, inletStream, unit);
                  }
                }
              }
            }
          }
        }
      } catch (Exception e) {
        // Ignore inaccessible fields
      }
    }
  }

  /**
   * Returns the cached list of non-static declared fields (walking the class hierarchy up to {@code Object}) on
   * {@code cls} whose name classifies as an inlet and whose type is either a {@link StreamInterface} or a
   * {@link MixerInterface}. Fields are returned already made accessible. Computed once per Class.
   *
   * @param cls equipment class to inspect
   * @return filtered inlet fields for {@code cls}
   */
  private static Field[] getInletFields(Class<?> cls) {
    Field[] cached = INLET_FIELDS.get(cls);
    if (cached != null) {
      return cached;
    }
    List<Field> out = new ArrayList<>();
    Class<?> type = cls;
    while (type != null && type != Object.class) {
      for (Field field : type.getDeclaredFields()) {
        if (Modifier.isStatic(field.getModifiers())) {
          continue;
        }
        String fieldName = field.getName().toLowerCase();
        boolean isInlet = fieldName.equals("instream") || fieldName.contains("inlet") || fieldName.contains("feed")
            || fieldName.contains("inletstream");
        boolean isOutlet = fieldName.contains("outlet") || fieldName.equals("outstream")
            || fieldName.contains("product") || fieldName.contains("mixed");
        if (!isInlet || isOutlet) {
          continue;
        }
        Class<?> fieldType = field.getType();
        if (!StreamInterface.class.isAssignableFrom(fieldType) && !MixerInterface.class.isAssignableFrom(fieldType)) {
          continue;
        }
        try {
          field.setAccessible(true);
        } catch (Exception ignored) {
          // Field may not be accessible; skip rather than cache an unusable entry.
          continue;
        }
        out.add(field);
      }
      type = type.getSuperclass();
    }
    Field[] arr = out.toArray(new Field[0]);
    INLET_FIELDS.putIfAbsent(cls, arr);
    return arr;
  }

  /**
   * Creates an edge from the producer of a stream to the consumer.
   *
   * @param graph the process graph to add the edge to
   * @param streamToProducer map of stream-to-producer relationships
   * @param stream the stream object connecting producer to consumer
   * @param consumer the consuming process equipment unit
   */
  private static void createEdgeFromProducer(ProcessGraph graph,
      Map<Object, ProcessEquipmentInterface> streamToProducer, Object stream, ProcessEquipmentInterface consumer) {
    ProcessEquipmentInterface producer = streamToProducer.get(stream);
    // A registered stream is a mutable-state barrier between its equipment producer and consumers.
    if (stream instanceof ProcessEquipmentInterface && stream != consumer
        && graph.getNode((ProcessEquipmentInterface) stream) != null) {
      producer = (ProcessEquipmentInterface) stream;
    }
    if (producer != null && producer != consumer) {
      ProcessNode sourceNode = graph.getNode(producer);
      ProcessNode targetNode = graph.getNode(consumer);
      if (sourceNode != null && targetNode != null) {
        StreamInterface streamIface = stream instanceof StreamInterface ? (StreamInterface) stream : null;

        // The same stream may be discovered through both equipment-specific and
        // uniform inlet APIs. Deduplicate that discovery by stream identity, but
        // preserve distinct parallel streams between the same equipment pair.
        boolean edgeExists = false;
        for (ProcessEdge edge : sourceNode.getOutgoingEdges()) {
          if (edge.getTarget() == targetNode && edge.getStream() == streamIface) {
            edgeExists = true;
            break;
          }
        }
        if (!edgeExists) {
          graph.addEdge(sourceNode, targetNode, streamIface);
        }
      }
    }
  }

  /**
   * Adds equipment to a list unless the identical object is already present.
   *
   * @param units equipment list
   * @param candidate candidate equipment
   */
  private static void addByIdentityIfAbsent(List<ProcessEquipmentInterface> units,
      ProcessEquipmentInterface candidate) {
    for (ProcessEquipmentInterface unit : units) {
      if (unit == candidate) {
        return;
      }
    }
    units.add(candidate);
  }

  /**
   * Adds a typed energy dependency when the same stream edge does not already exist.
   *
   * @param graph process graph
   * @param sourceEquipment equipment calculating the energy duty
   * @param targetEquipment equipment reading the energy duty as a specification
   * @param stream connected energy stream
   */
  private static void addEnergyEdgeIfAbsent(ProcessGraph graph, ProcessEquipmentInterface sourceEquipment,
      ProcessEquipmentInterface targetEquipment, EnergyStream stream) {
    ProcessNode sourceNode = graph.getNode(sourceEquipment);
    ProcessNode targetNode = graph.getNode(targetEquipment);
    if (sourceNode == null || targetNode == null) {
      return;
    }
    for (ProcessEdge edge : sourceNode.getOutgoingEdges()) {
      if (edge.getTarget() == targetNode && edge.getEdgeType() == ProcessEdge.EdgeType.ENERGY
          && edge.getEnergyStream() == stream) {
        return;
      }
    }
    graph.addEnergyEdge(sourceNode, targetNode, stream);
  }

  /**
   * Adds a signal edge between two equipment units when it does not already exist.
   *
   * @param graph the process graph
   * @param sourceEquipment source equipment for the signal
   * @param targetEquipment target equipment for the signal
   * @param name descriptive signal edge name
   */
  private static void addSignalEdgeIfAbsent(ProcessGraph graph, ProcessEquipmentInterface sourceEquipment,
      ProcessEquipmentInterface targetEquipment, String name) {
    if (sourceEquipment == null || targetEquipment == null || sourceEquipment == targetEquipment) {
      return;
    }
    ProcessNode sourceNode = graph.getNode(sourceEquipment);
    ProcessNode targetNode = graph.getNode(targetEquipment);
    if (sourceNode == null || targetNode == null) {
      return;
    }
    for (ProcessEdge edge : sourceNode.getOutgoingEdges()) {
      if (edge.getTarget() == targetNode && edge.getEdgeType() == ProcessEdge.EdgeType.SIGNAL) {
        return;
      }
    }
    graph.addSignalEdge(sourceNode, targetNode, name, ProcessEdge.EdgeType.SIGNAL);
  }

  /**
   * Gets a safe equipment name for signal edge labels.
   *
   * @param equipment the equipment to name
   * @return the equipment name, or "null" for missing equipment
   */
  private static String safeName(ProcessEquipmentInterface equipment) {
    return equipment == null ? "null" : equipment.getName();
  }

  /**
   * Safely invokes a method on a process equipment unit.
   *
   * @param unit the process equipment instance to invoke the method on
   * @param method the method to invoke
   * @return the result of the method invocation, or null if an exception occurs
   */
  private static Object invokeMethod(ProcessEquipmentInterface unit, Method method) {
    try {
      return method.invoke(unit);
    } catch (Exception e) {
      return null;
    }
  }
}

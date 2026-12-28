package neqsim.process.util.report;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Discovers material boundaries from declared ports, preserving stream object identity.
 *
 * @author NeqSim
 * @version 1.0
 */
final class ProcessStreamBoundary {
  /** Ordered external feeds. */
  private final List<StreamInterface> feeds = new ArrayList<StreamInterface>();
  /** Ordered external products. */
  private final List<StreamInterface> products = new ArrayList<StreamInterface>();
  /** Units whose material connectivity is not described by the port interface. */
  private final List<String> unitsWithoutDeclaredStreams = new ArrayList<String>();
  /** Standalone streams that are not connected to material equipment. */
  private final List<String> unconnectedStreams = new ArrayList<String>();

  /** Creates an empty boundary for local assembly. */
  private ProcessStreamBoundary() {
  }

  /**
   * Finds feeds without a producer and products without a consumer in this process.
   *
   * @param process process whose current declared ports are inspected
   * @return the discovered boundary and topology coverage observations
   * @throws IllegalArgumentException if the process or its topology is invalid
   */
  static ProcessStreamBoundary discover(ProcessSystem process) {
    if (process == null) {
      throw new IllegalArgumentException("ProcessSystem must not be null");
    }
    ProcessStreamBoundary result = new ProcessStreamBoundary();
    Map<StreamInterface, Connection> connections = new IdentityHashMap<StreamInterface, Connection>();
    List<Connection> ordered = new ArrayList<Connection>();
    List<StreamInterface> explicitStreams = new ArrayList<StreamInterface>();
    for (ProcessEquipmentInterface equipment : process.getUnitOperations()) {
      if (equipment instanceof StreamInterface) {
        StreamInterface stream = (StreamInterface) equipment;
        connection(stream, connections, ordered);
        explicitStreams.add(stream);
        continue;
      }
      List<StreamInterface> inlets = requirePorts(equipment.getInletStreams(), equipment.getName());
      List<StreamInterface> outlets = requirePorts(equipment.getOutletStreams(), equipment.getName());
      if (inlets.isEmpty() && outlets.isEmpty()) {
        result.unitsWithoutDeclaredStreams.add(equipment.getName());
      }
      for (StreamInterface inlet : inlets) {
        Connection connection = connection(inlet, connections, ordered);
        if (connection.consumer != null) {
          throw new IllegalArgumentException(
              "Stream '" + inlet.getName() + "' has multiple material consumers ('" + connection.consumer.getName()
                  + "', '" + equipment.getName() + "'); use a splitter to allocate its flow");
        }
        connection.consumer = equipment;
        connection.inletView = inlet;
      }
      for (StreamInterface outlet : outlets) {
        Connection connection = connection(outlet, connections, ordered);
        if (connection.producer != null) {
          throw new IllegalArgumentException("Stream '" + outlet.getName() + "' has multiple material producers ('"
              + connection.producer.getName() + "', '" + equipment.getName() + "')");
        }
        connection.producer = equipment;
        connection.outletView = outlet;
      }
    }
    // Stream wrappers are named views of the same material, not another material consumer.
    // Prefer an explicit product label over an equipment's generic outlet label. Two aliases
    // of one outlet still contribute only once, even when their names differ.
    for (StreamInterface stream : explicitStreams) {
      Connection connection = connections.get(canonical(stream));
      if (connection.producer != null && connection.consumer == null) {
        connection.outletView = stream;
      } else if (connection.producer == null && connection.consumer == null) {
        result.unconnectedStreams.add(stream.getName());
      }
    }
    for (Connection connection : ordered) {
      if (connection.producer != null && connection.producer == connection.consumer) {
        throw new IllegalArgumentException("Equipment '" + connection.producer.getName()
            + "' uses the same physical stream as inlet and outlet; independent inlet and outlet states are required");
      }
      if (connection.producer == null && connection.consumer != null) {
        result.feeds.add(connection.inletView);
      } else if (connection.producer != null && connection.consumer == null) {
        result.products.add(connection.outletView);
      }
    }
    return result;
  }

  /**
   * Validates an explicitly selected boundary without discovering any additional streams.
   *
   * @param feeds external feeds
   * @param products external products
   * @return a validated boundary with copied stream lists
   * @throws IllegalArgumentException if a list or stream is null, or a physical stream is repeated
   */
  static ProcessStreamBoundary explicit(List<? extends StreamInterface> feeds,
      List<? extends StreamInterface> products) {
    if (feeds == null || products == null) {
      throw new IllegalArgumentException("Feed and product lists must not be null");
    }
    ProcessStreamBoundary result = new ProcessStreamBoundary();
    Set<StreamInterface> seen = Collections.newSetFromMap(new IdentityHashMap<StreamInterface, Boolean>());
    copyDistinct(feeds, result.feeds, seen);
    copyDistinct(products, result.products, seen);
    return result;
  }

  /**
   * Copies boundary references, rejecting aliases of an already selected material stream.
   *
   * @param source selected references
   * @param target destination list
   * @param seen physical streams already selected on either side
   */
  private static void copyDistinct(List<? extends StreamInterface> source, List<StreamInterface> target,
      Set<StreamInterface> seen) {
    for (StreamInterface stream : source) {
      if (!seen.add(canonical(stream))) {
        throw new IllegalArgumentException("Boundary repeats physical stream '" + stream.getName() + "'");
      }
      target.add(stream);
    }
  }

  /**
   * Resolves a stream view to its underlying material stream, detecting invalid wrapper cycles.
   *
   * @param stream stream view
   * @return underlying stream identity
   * @throws IllegalArgumentException if a wrapper is null, cyclic, or has multiple inlets
   */
  private static StreamInterface canonical(StreamInterface stream) {
    Set<StreamInterface> visited = Collections.newSetFromMap(new IdentityHashMap<StreamInterface, Boolean>());
    StreamInterface current = stream;
    while (current != null) {
      if (!visited.add(current)) {
        throw new IllegalArgumentException("Stream wrapper cycle at '" + current.getName() + "'");
      }
      List<StreamInterface> inlets = requirePorts(current.getInletStreams(), current.getName());
      if (inlets.isEmpty()) {
        return current;
      }
      if (inlets.size() != 1) {
        throw new IllegalArgumentException("Stream '" + current.getName() + "' must expose at most one wrapped stream");
      }
      current = inlets.get(0);
    }
    throw new IllegalArgumentException("Material stream must not be null");
  }

  /**
   * Returns the connection entry for a stream while retaining deterministic encounter order.
   *
   * @param stream encountered inlet, outlet, or explicit stream
   * @param connections identity lookup
   * @param ordered first-encounter order
   * @return mutable connection entry used only during discovery
   */
  private static Connection connection(StreamInterface stream, Map<StreamInterface, Connection> connections,
      List<Connection> ordered) {
    StreamInterface identity = canonical(stream);
    Connection result = connections.get(identity);
    if (result == null) {
      result = new Connection();
      connections.put(identity, result);
      ordered.add(result);
    }
    return result;
  }

  /**
   * Rejects a broken declared-port contract instead of silently dropping equipment.
   *
   * @param ports declared material ports
   * @param name equipment or stream name
   * @return the supplied non-null list
   * @throws IllegalArgumentException if the list is null
   */
  private static List<StreamInterface> requirePorts(List<StreamInterface> ports, String name) {
    if (ports == null) {
      throw new IllegalArgumentException("Equipment '" + name + "' returned a null material-port list");
    }
    return ports;
  }

  /** @return discovered feeds */
  List<StreamInterface> getFeeds() {
    return feeds;
  }

  /** @return discovered products */
  List<StreamInterface> getProducts() {
    return products;
  }

  /** @return units without declared material ports */
  List<String> getUnitsWithoutDeclaredStreams() {
    return unitsWithoutDeclaredStreams;
  }

  /** @return disconnected explicitly registered streams */
  List<String> getUnconnectedStreams() {
    return unconnectedStreams;
  }

  /** Mutable identity entry used only while assembling one boundary. */
  private static final class Connection {
    private ProcessEquipmentInterface producer;
    private ProcessEquipmentInterface consumer;
    private StreamInterface inletView;
    private StreamInterface outletView;

    /** Creates an unconnected stream entry. */
    private Connection() {
    }
  }
}

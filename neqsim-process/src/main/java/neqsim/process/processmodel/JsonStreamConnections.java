package neqsim.process.processmodel;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import neqsim.process.equipment.EquipmentFactory;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.absorber.SimpleAmineAbsorber;
import neqsim.process.equipment.absorber.SimpleTEGAbsorber;
import neqsim.process.equipment.ejector.Ejector;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.MultiStreamHeatExchangerInterface;
import neqsim.process.equipment.splitter.ComponentSplitter;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.subsea.SubseaManifold;

/**
 * Rules for the material connections in a process JSON: how many feeds a unit takes and which outlet ports it has.
 *
 * <p>
 * The rules are read from the public methods of the equipment classes, so a new equipment type needs no entry here:
 * </p>
 * <ul>
 * <li>A unit collects several feeds when it has an "add" method for streams, for example {@code addStream}. A unit with
 * only {@code setInletStream} takes one feed, because each call replaces the feed before it.</li>
 * <li>The outlet ports follow the names of the outlet getters. {@code getPermeateStream} gives the port
 * {@code permeate} and {@code getGasOutStream} gives {@code gasOut}.</li>
 * </ul>
 *
 * <p>
 * {@link JsonProcessBuilder} uses the rules when it connects a flowsheet. {@link #check(JsonArray)} applies the same
 * rules to a definition without building or running it.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class JsonStreamConnections {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(JsonStreamConnections.class);

  /** Methods that add a feed and keep the feeds that are already connected. */
  private static final Set<String> FEED_COLLECTORS = new HashSet<>(
      Arrays.asList("addStream", "addFeedStream", "addInletStream", "addInStream", "addWellStream"));

  /** Methods that replace the feed of a unit. */
  private static final Set<String> FEED_SETTERS = new HashSet<>(
      Arrays.asList("setInletStream", "setRichAmineInStream"));

  /** Getters that return a feed or an internal stream although their names do not show it. */
  private static final Set<String> NOT_OUTLETS = new HashSet<>(
      Arrays.asList("getSolventStream", "getOxidantStream", "getMixedStream", "getReferenceStream"));

  /** Endings that carry no meaning in a port or getter name, longest first. */
  private static final String[] OUTLET_ENDINGS = {"outletstream", "outstream", "stream", "outlet", "out"};

  /** Outlet getters per equipment class, keyed by port name without ending. */
  private static final ClassValue<SortedMap<String, Method>> OUTLET_GETTERS = new ClassValue<>() {
    @Override
    protected SortedMap<String, Method> computeValue(Class<?> type) {
      return findOutletGetters(type);
    }
  };

  /** Utility class. */
  private JsonStreamConnections() {
  }

  /**
   * Checks the connections of a process definition without building it. Unit types that cannot be created without more
   * input are left to the builder.
   *
   * @param process the "process" array of unit definitions
   * @return one error per wrong connection, empty when none is found
   */
  public static List<SimulationResult.ErrorDetail> check(JsonArray process) {
    List<JsonObject> definitions = new ArrayList<>();
    Map<String, ProcessEquipmentInterface> units = new HashMap<>();
    Map<String, ProcessEquipmentInterface> unitOfType = new HashMap<>();
    for (int i = 0; i < process.size(); i++) {
      JsonElement element = process.get(i);
      // Keep the position of every unit, because the default name holds the index.
      JsonObject definition = element.isJsonObject() ? element.getAsJsonObject() : new JsonObject();
      definitions.add(definition);
      String type = text(definition, "type", "");
      if (!unitOfType.containsKey(type)) {
        unitOfType.put(type, createTemplate(type));
      }
      units.put(unitName(definition, i), unitOfType.get(type));
    }
    return check(definitions, units);
  }

  /**
   * Checks the number of feeds and the outlet ports of every unit.
   *
   * @param definitions unit definitions in the order of the process array
   * @param units equipment by unit name; units that are missing or null are not checked
   * @return one error per wrong connection, empty when none is found
   */
  static List<SimulationResult.ErrorDetail> check(List<JsonObject> definitions,
      Map<String, ProcessEquipmentInterface> units) {
    List<SimulationResult.ErrorDetail> problems = new ArrayList<>();
    for (int i = 0; i < definitions.size(); i++) {
      JsonObject definition = definitions.get(i);
      String name = unitName(definition, i);
      List<String> feeds = feedReferences(definition);
      SimulationResult.ErrorDetail feedProblem = checkFeedCount(name, units.get(name), feeds);
      if (feedProblem != null) {
        problems.add(feedProblem);
      }
      List<String> references = new ArrayList<>(feeds);
      if (isPlainValue(definition.get("outletOf"))) {
        references.add(definition.get("outletOf").getAsString());
      }
      for (String reference : references) {
        SimulationResult.ErrorDetail portProblem = checkPort(name, reference, units);
        if (portProblem != null) {
          problems.add(portProblem);
        }
      }
    }
    return problems;
  }

  /**
   * Finds feed streams that no other part of the definition mentions. The flow of such a feed never reaches a unit, and
   * a balance per unit cannot show that.
   *
   * @param process the "process" array to search for feeds
   * @param definition the whole definition; a name found anywhere in it counts as use of the feed
   * @return names of the unused feeds, empty when the process holds streams only
   */
  public static List<String> findUnusedFeeds(JsonArray process, JsonObject definition) {
    Map<String, JsonObject> feeds = new java.util.LinkedHashMap<>();
    boolean hasEquipment = false;
    for (int i = 0; i < process.size(); i++) {
      if (!process.get(i).isJsonObject()) {
        continue;
      }
      JsonObject unit = process.get(i).getAsJsonObject();
      if (!"Stream".equalsIgnoreCase(text(unit, "type", ""))) {
        hasEquipment = true;
      } else if (!unit.has("inlet") && !unit.has("inlets") && !unit.has("outletOf")) {
        feeds.put(unitName(unit, i), unit);
      }
    }
    if (!hasEquipment || feeds.isEmpty()) {
      return Collections.emptyList();
    }
    Set<String> mentioned = new HashSet<>();
    collectNames(definition, feeds.values(), mentioned);
    List<String> unused = new ArrayList<>(feeds.keySet());
    unused.removeAll(mentioned);
    return unused;
  }

  /**
   * Tells whether the unit keeps the feeds it has when another feed is connected.
   *
   * @param unit equipment to check
   * @return true if several feeds can be connected
   */
  static boolean takesSeveralFeeds(ProcessEquipmentInterface unit) {
    return hasStreamMethod(unit, FEED_COLLECTORS);
  }

  /**
   * Tells whether the unit needs a gas and a solvent feed, in that order.
   *
   * @param unit equipment to check
   * @return true for absorbers that connect gas and solvent by separate methods
   */
  static boolean needsGasAndSolvent(ProcessEquipmentInterface unit) {
    return unit instanceof SimpleTEGAbsorber || unit instanceof SimpleAmineAbsorber;
  }

  /**
   * Tells whether the port text means the main outlet of a unit.
   *
   * @param port port as written after the dot
   * @return true for out, outlet and outStream
   */
  static boolean isMainOutlet(String port) {
    return !port.trim().isEmpty() && withoutEnding(port).isEmpty();
  }

  /**
   * Gets the outlet stream behind a named port such as {@code gasOut} or {@code permeate}.
   *
   * @param unit equipment that owns the outlet
   * @param port port as written after the dot
   * @return the stream, or null if the unit has no such outlet or has not created it yet
   */
  static StreamInterface namedOutlet(ProcessEquipmentInterface unit, String port) {
    String key = withoutEnding(port);
    Method getter = OUTLET_GETTERS.get(unit.getClass()).get(key);
    if (getter == null) {
      return null;
    }
    StreamInterface stream;
    try {
      stream = (StreamInterface) getter.invoke(unit);
    } catch (ReflectiveOperationException | RuntimeException ex) {
      // Some getters fail until the unit has a feed. The builder tries again in its next pass.
      logger.debug("Outlet {} of {} is not available yet", port, unit.getName(), ex);
      return null;
    }
    // The phase outlets are always products. Other getters can also return internal streams, and using one of those
    // as a feed would count its material twice.
    boolean phaseOutlet = "gas".equals(key) || "liquid".equals(key) || "oil".equals(key) || "water".equals(key);
    return stream == null || phaseOutlet || unit.getOutletStreams().stream().anyMatch(outlet -> outlet == stream)
        ? stream
        : null;
  }

  /**
   * Finds the port name of an outlet stream, the reverse of {@link #namedOutlet}.
   *
   * @param unit equipment that owns the outlet
   * @param stream outlet stream to look up
   * @return port name, or null if no named port gives this stream
   */
  static String portOf(ProcessEquipmentInterface unit, StreamInterface stream) {
    for (Map.Entry<String, Method> getter : OUTLET_GETTERS.get(unit.getClass()).entrySet()) {
      if (namedOutlet(unit, getter.getKey()) == stream) {
        return portName(getter.getValue());
      }
    }
    return null;
  }

  /**
   * Checks that a unit gets the number of feeds it can use.
   *
   * @param name unit name
   * @param unit equipment, or null when unknown
   * @param feeds feed references of the unit
   * @return the error, or null if the number is right
   */
  private static SimulationResult.ErrorDetail checkFeedCount(String name, ProcessEquipmentInterface unit,
      List<String> feeds) {
    if (unit == null || feeds.isEmpty()) {
      return null;
    }
    if (needsGasAndSolvent(unit)) {
      return feeds.size() == 2 ? null
          : new SimulationResult.ErrorDetail("INVALID_ABSORBER_INLETS",
              "Expected two inlets on absorber '" + name + "', got " + feeds.size(), name,
              "Supply gas first and solvent second in 'inlets'");
    }
    if (unit instanceof Ejector) {
      return feeds.size() == 2 ? null
          : new SimulationResult.ErrorDetail("INVALID_EJECTOR_INLETS",
              "Expected two inlets on ejector '" + name + "', got " + feeds.size(), name,
              "Supply the motive stream first and the suction stream second in 'inlets'");
    }
    boolean takesOneFeed = hasStreamMethod(unit, FEED_SETTERS) && !takesSeveralFeeds(unit);
    if (feeds.size() < 2 || !takesOneFeed) {
      return null;
    }
    return new SimulationResult.ErrorDetail("TOO_MANY_INLETS",
        "Unit '" + name + "' (" + unit.getClass().getSimpleName() + ") takes one feed, but " + feeds.size()
            + " are listed: " + String.join(", ", feeds),
        name, "Add a Mixer for these feeds and use the mixer as the inlet of '" + name + "'");
  }

  /**
   * Checks that the port in a stream reference exists on the unit it points to.
   *
   * @param consumer name of the unit that uses the reference
   * @param reference reference such as {@code sep.gasOut}
   * @param units equipment by unit name
   * @return the error, or null if the port exists or cannot be checked
   */
  private static SimulationResult.ErrorDetail checkPort(String consumer, String reference,
      Map<String, ProcessEquipmentInterface> units) {
    int dot = reference.indexOf('.');
    if (dot < 0) {
      return null;
    }
    String source = reference.substring(0, dot).trim();
    String port = reference.substring(dot + 1).trim();
    ProcessEquipmentInterface unit = units.get(source);
    if (unit == null || hasPort(unit, port)) {
      return null;
    }
    List<String> choices = new ArrayList<>();
    for (String known : portNames(unit)) {
      choices.add(source + "." + known);
    }
    return new SimulationResult.ErrorDetail("UNKNOWN_OUTLET_PORT",
        "Unit '" + source + "' (" + unit.getClass().getSimpleName() + ") has no outlet port '" + port
            + "'. The reference '" + reference + "' is used by '" + consumer + "'",
        consumer, "Use one of: " + String.join(", ", choices));
  }

  /**
   * Tells whether an equipment type has a port. Only the form of a numbered port is checked, because the number of
   * outlets is not known before the unit is connected.
   *
   * @param unit equipment that should own the port
   * @param port port as written after the dot
   * @return true if the port can exist
   */
  private static boolean hasPort(ProcessEquipmentInterface unit, String port) {
    if (unit instanceof Splitter || unit instanceof ComponentSplitter || unit instanceof SubseaManifold) {
      return true; // The builder checks these ports against the real number of branches or headers.
    }
    String key = port.toLowerCase(Locale.ROOT);
    if (isMainOutlet(key)) {
      return true;
    }
    if (unit instanceof StreamInterface) {
      return false;
    }
    if (key.matches("outlet[0-9]+")) {
      return true;
    }
    if (hasNumberedSides(unit)) {
      return key.matches("hx[0-9]+");
    }
    if (key.matches("split[0-9]+|splitstream_[0-9]+")) {
      return hasSplitStreams(unit);
    }
    return OUTLET_GETTERS.get(unit.getClass()).containsKey(withoutEnding(key));
  }

  /**
   * Lists the ports of a unit for an error message.
   *
   * @param unit equipment that owns the ports
   * @return port names as they are written in a reference
   */
  private static List<String> portNames(ProcessEquipmentInterface unit) {
    if (hasNumberedSides(unit)) {
      return Arrays.asList("hx0", "hx1");
    }
    List<String> names = new ArrayList<>();
    if (!(unit instanceof StreamInterface)) {
      if (hasSplitStreams(unit)) {
        names.add("split0");
      }
      for (Method getter : OUTLET_GETTERS.get(unit.getClass()).values()) {
        names.add(portName(getter));
      }
    }
    if (names.isEmpty()) {
      names.add("outlet");
    }
    return names;
  }

  /**
   * Tells whether the outlets are numbered by exchanger side.
   *
   * @param unit equipment to check
   * @return true for exchangers with two or more process sides
   */
  private static boolean hasNumberedSides(ProcessEquipmentInterface unit) {
    return unit instanceof HeatExchanger || unit instanceof MultiStreamHeatExchangerInterface;
  }

  /**
   * Tells whether the unit has numbered split outlets.
   *
   * @param unit equipment to check
   * @return true if the unit has {@code getSplitStream(int)}
   */
  private static boolean hasSplitStreams(ProcessEquipmentInterface unit) {
    try {
      unit.getClass().getMethod("getSplitStream", int.class);
      return true;
    } catch (NoSuchMethodException ex) {
      return false;
    }
  }

  /**
   * Tells whether the unit has one of the methods with a single stream as argument.
   *
   * @param unit equipment to check
   * @param names accepted method names
   * @return true if a public method is found
   */
  private static boolean hasStreamMethod(ProcessEquipmentInterface unit, Collection<String> names) {
    for (String name : names) {
      try {
        unit.getClass().getMethod(name, StreamInterface.class);
        return true;
      } catch (NoSuchMethodException ex) {
        logger.trace("{} has no method {}", unit.getClass(), name);
      }
    }
    return false;
  }

  /**
   * Finds the getters for named outlets. Feeds and the main outlet are left out.
   *
   * @param type equipment class
   * @return getters by port name without ending
   */
  private static SortedMap<String, Method> findOutletGetters(Class<?> type) {
    SortedMap<String, Method> getters = new TreeMap<>();
    for (Method method : type.getMethods()) {
      String name = method.getName();
      if (!name.matches("get.+Stream") || name.matches(".*(In|Inlet|Feed)Stream") || NOT_OUTLETS.contains(name)
          || method.getParameterCount() > 0 || Modifier.isStatic(method.getModifiers())
          || !StreamInterface.class.isAssignableFrom(method.getReturnType())) {
        continue;
      }
      String key = withoutEnding(name.substring(3));
      // getMethods has no fixed order. When two getters share a key, the first name in the alphabet is used.
      if (!key.isEmpty() && (!getters.containsKey(key) || name.compareTo(getters.get(key).getName()) < 0)) {
        getters.put(key, method);
      }
    }
    return Collections.unmodifiableSortedMap(getters);
  }

  /**
   * Makes the port name that is shown to the user from a getter name.
   *
   * @param getter outlet getter
   * @return for example gasOut for getGasOutStream
   */
  private static String portName(Method getter) {
    String name = getter.getName().substring(3, getter.getName().length() - "Stream".length());
    return name.substring(0, 1).toLowerCase(Locale.ROOT) + name.substring(1);
  }

  /**
   * Removes the ending that only says "outlet stream", so that gas, gasOut and gasOutStream are equal.
   *
   * @param name port name or getter name without "get"
   * @return lower-case name without the ending, empty for the main outlet
   */
  private static String withoutEnding(String name) {
    String key = name.trim().toLowerCase(Locale.ROOT);
    for (String ending : OUTLET_ENDINGS) {
      if (key.endsWith(ending)) {
        return key.substring(0, key.length() - ending.length());
      }
    }
    return key;
  }

  /**
   * Creates a unit without feeds to read its rules from.
   *
   * @param type equipment type in the definition
   * @return the unit, or null if the type is unknown or needs constructor arguments
   */
  private static ProcessEquipmentInterface createTemplate(String type) {
    try {
      return EquipmentFactory.createEquipment("template", type);
    } catch (RuntimeException ex) {
      logger.debug("Connections of type {} are checked by the builder", type, ex);
      return null;
    }
  }

  /**
   * Reads the feed references of a unit.
   *
   * @param definition unit definition
   * @return references in "inlets", or the one in "inlet"
   */
  private static List<String> feedReferences(JsonObject definition) {
    List<String> references = new ArrayList<>();
    if (definition.has("inlets") && definition.get("inlets").isJsonArray()) {
      for (JsonElement element : definition.getAsJsonArray("inlets")) {
        if (isPlainValue(element)) {
          references.add(element.getAsString());
        }
      }
    } else if (isPlainValue(definition.get("inlet"))) {
      references.add(definition.get("inlet").getAsString());
    }
    return references;
  }

  /**
   * Collects unit names from all texts in a definition, except the texts inside the given feeds.
   *
   * @param element part of the definition
   * @param skipped feed definitions that are not searched
   * @param names receiver for each text and for its part before the first dot
   */
  private static void collectNames(JsonElement element, Collection<JsonObject> skipped, Set<String> names) {
    if (element.isJsonObject()) {
      if (skipped.stream().noneMatch(feed -> feed == element)) {
        element.getAsJsonObject().entrySet().forEach(entry -> collectNames(entry.getValue(), skipped, names));
      }
    } else if (element.isJsonArray()) {
      element.getAsJsonArray().forEach(item -> collectNames(item, skipped, names));
    } else if (isPlainValue(element)) {
      String text = element.getAsString().trim();
      names.add(text);
      names.add(text.split("\\.", 2)[0].trim());
    }
  }

  /**
   * Gets the name the builder gives a unit.
   *
   * @param definition unit definition
   * @param index position in the process array
   * @return the name, or type and position when no name is given
   */
  private static String unitName(JsonObject definition, int index) {
    return text(definition, "name", text(definition, "type", "") + "_" + (index + 1));
  }

  /**
   * Reads a text field.
   *
   * @param object JSON object
   * @param key field name
   * @param fallback value when the field is missing or not a plain value
   * @return the text
   */
  private static String text(JsonObject object, String key, String fallback) {
    return isPlainValue(object.get(key)) ? object.get(key).getAsString() : fallback;
  }

  /**
   * Tells whether an element holds one plain value. The builder also reads a number as a name.
   *
   * @param element element to check, can be null
   * @return true for a JSON string, number or boolean
   */
  private static boolean isPlainValue(JsonElement element) {
    return element != null && element.isJsonPrimitive();
  }
}

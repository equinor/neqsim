package neqsim.process.engineering.pid;

import java.util.Locale;

/**
 * Creates piping items that a drawing needs but a process simulation does not contain.
 *
 * <p>
 * Every item sits on one stream of one modelled unit. The order gives its position along the line in flow direction.
 * The values are project input: nothing is sized, assumed or approved here, and a missing value stays missing. Add the
 * returned elements with {@link PidDesignModel#add(PidElement)}.
 * </p>
 */
public final class PidPipingItem {
  /** Attribute that marks an element as a declared piping item. */
  public static final String MARKER = "pipingItem";
  /** Position along the line, in flow direction. */
  public static final String ORDER = "lineOrder";
  /** Normal position of a manual valve: LO, LC, NO or NC. */
  public static final String NORMAL_POSITION = "normalPosition";

  /** Prevents utility construction. */
  private PidPipingItem() {
  }

  /**
   * Creates the common part of an item.
   *
   * @param type item type
   * @param tag controlled tag
   * @param equipment tag of the modelled unit that owns the line end
   * @param stream name of the stream at that unit
   * @param order position along the line
   * @param description short description
   * @return element marked as not simulated
   */
  private static PidElement item(PidElementType type, String tag, String equipment, String stream, int order,
      String description) {
    if (order < 0) {
      throw new IllegalArgumentException("order must not be negative");
    }
    return new PidElement("PIPING-" + tag, tag, type).equipment(equipment).line(stream).description(description)
        .provenance("DECLARED_PIPING_ITEM", "Declared by the project; not part of the process simulation.")
        .attribute(MARKER, Boolean.TRUE).attribute(ORDER, Integer.valueOf(order))
        .attribute("simulationStatus", "NOT_SIMULATED");
  }

  /**
   * Creates a piping specification break.
   *
   * @param tag tag
   * @param equipment owning unit
   * @param stream line
   * @param order position along the line
   * @param upstreamClass piping class before the break
   * @param downstreamClass piping class after the break
   * @param upstreamBarg design pressure before the break in barg, or null when not decided
   * @param downstreamBarg design pressure after the break in barg, or null when not decided
   * @return declared element
   */
  public static PidElement specBreak(String tag, String equipment, String stream, int order, String upstreamClass,
      String downstreamClass, Double upstreamBarg, Double downstreamBarg) {
    PidElement element = item(PidElementType.SPEC_BREAK, tag, equipment, stream, order, "Piping specification break")
        .attribute("upstreamPipingClass", upstreamClass).attribute("downstreamPipingClass", downstreamClass);
    if (upstreamBarg != null) {
      element.attribute("upstreamDesignPressureBarg", upstreamBarg);
    }
    if (downstreamBarg != null) {
      element.attribute("downstreamDesignPressureBarg", downstreamBarg);
    }
    return element;
  }

  /**
   * Creates a pipe reducer or expander.
   *
   * @param tag tag
   * @param equipment owning unit
   * @param stream line
   * @param order position along the line
   * @param upstreamSize nominal size before it, for example DN 200
   * @param downstreamSize nominal size after it
   * @return declared element
   */
  public static PidElement reducer(String tag, String equipment, String stream, int order, String upstreamSize,
      String downstreamSize) {
    return item(PidElementType.REDUCER, tag, equipment, stream, order, "Pipe reducer")
        .attribute("upstreamNominalSize", upstreamSize).attribute("downstreamNominalSize", downstreamSize);
  }

  /**
   * Creates a spectacle blind.
   *
   * @param tag tag
   * @param equipment owning unit
   * @param stream line
   * @param order position along the line
   * @param normallyOpen true when the open side is normally in the line
   * @return declared element
   */
  public static PidElement spectacleBlind(String tag, String equipment, String stream, int order,
      boolean normallyOpen) {
    return item(PidElementType.SPECTACLE_BLIND, tag, equipment, stream, order, "Spectacle blind")
        .attribute(NORMAL_POSITION, normallyOpen ? "NO" : "NC");
  }

  /**
   * Creates a blind flange that closes a short branch.
   *
   * @param tag tag
   * @param equipment owning unit
   * @param stream line
   * @param order position along the line
   * @return declared element
   */
  public static PidElement blindFlange(String tag, String equipment, String stream, int order) {
    return item(PidElementType.BLIND_FLANGE, tag, equipment, stream, order, "Blind flange on a branch");
  }

  /**
   * Creates a manual valve in the line.
   *
   * @param tag tag
   * @param equipment owning unit
   * @param stream line
   * @param order position along the line
   * @param position LO, LC, NO or NC
   * @return declared element
   */
  public static PidElement manualValve(String tag, String equipment, String stream, int order, String position) {
    return item(PidElementType.ISOLATION_VALVE, tag, equipment, stream, order, "Manual isolation valve")
        .attribute(NORMAL_POSITION, position(position));
  }

  /**
   * Creates a drain, vent or sample point: a branch with one manual valve.
   *
   * @param type DRAIN, VENT or SAMPLE_POINT
   * @param tag valve tag
   * @param equipment owning unit
   * @param stream line
   * @param order position along the line
   * @param position LO, LC, NO or NC
   * @param destination where the branch goes, for example CLOSED DRAIN
   * @return declared element
   */
  public static PidElement branch(PidElementType type, String tag, String equipment, String stream, int order,
      String position, String destination) {
    if (type != PidElementType.DRAIN && type != PidElementType.VENT && type != PidElementType.SAMPLE_POINT) {
      throw new IllegalArgumentException("branch type must be DRAIN, VENT or SAMPLE_POINT");
    }
    if (destination == null || destination.trim().isEmpty()) {
      throw new IllegalArgumentException("destination must not be blank");
    }
    return item(type, tag, equipment, stream, order, type.name().toLowerCase(Locale.ROOT).replace('_', ' '))
        .attribute(NORMAL_POSITION, position(position)).attribute("destinationTag", destination.trim());
  }

  /**
   * Creates the insulation of a line.
   *
   * @param tag tag
   * @param equipment owning unit
   * @param stream line
   * @param insulationType project insulation code
   * @param thicknessMm thickness in mm, or null when not decided
   * @return declared element
   */
  public static PidElement insulation(String tag, String equipment, String stream, String insulationType,
      Double thicknessMm) {
    PidElement element = item(PidElementType.INSULATION, tag, equipment, stream, 0, "Line insulation")
        .attribute("insulationType", insulationType);
    return thicknessMm == null ? element : element.attribute("insulationThicknessMm", thicknessMm);
  }

  /**
   * Creates the heat tracing of a line.
   *
   * @param tag tag
   * @param equipment owning unit
   * @param stream line
   * @param tracingType ELECTRICAL, STEAM or TUBULAR
   * @param holdTemperatureC lowest maintained temperature in degrees Celsius, or null when not decided
   * @return declared element
   */
  public static PidElement heatTracing(String tag, String equipment, String stream, String tracingType,
      Double holdTemperatureC) {
    if (!"ELECTRICAL".equals(tracingType) && !"STEAM".equals(tracingType) && !"TUBULAR".equals(tracingType)) {
      throw new IllegalArgumentException("tracingType must be ELECTRICAL, STEAM or TUBULAR");
    }
    PidElement element = item(PidElementType.HEAT_TRACING, tag, equipment, stream, 0, "Line heat tracing")
        .attribute("heatTracingType", tracingType);
    return holdTemperatureC == null ? element : element.attribute("holdTemperatureC", holdTemperatureC);
  }

  /**
   * Tells whether an element is a declared piping item.
   *
   * @param element element
   * @return true for items created by this class
   */
  public static boolean isPipingItem(PidElement element) {
    return Boolean.TRUE.equals(element.getAttributes().get(MARKER));
  }

  /**
   * Returns the position of an item along its line.
   *
   * @param element declared item
   * @return order, or 0 when absent
   */
  public static int order(PidElement element) {
    Object value = element.getAttributes().get(ORDER);
    return value instanceof Number ? ((Number) value).intValue() : 0;
  }

  /**
   * Tells whether an item leaves the line as a branch.
   *
   * @param element declared item
   * @return true for drains, vents, sample points and blind flanges
   */
  public static boolean isBranch(PidElement element) {
    PidElementType type = element.getType();
    return type == PidElementType.DRAIN || type == PidElementType.VENT || type == PidElementType.SAMPLE_POINT
        || type == PidElementType.BLIND_FLANGE;
  }

  /**
   * Tells whether an item describes the line instead of a fitting in it.
   *
   * @param element declared item
   * @return true for insulation and heat tracing
   */
  public static boolean isLineData(PidElement element) {
    return element.getType() == PidElementType.INSULATION || element.getType() == PidElementType.HEAT_TRACING;
  }

  /**
   * Checks a normal valve position.
   *
   * @param value LO, LC, NO or NC
   * @return the same value
   */
  private static String position(String value) {
    if (!"LO".equals(value) && !"LC".equals(value) && !"NO".equals(value) && !"NC".equals(value)) {
      throw new IllegalArgumentException("position must be LO, LC, NO or NC");
    }
    return value;
  }
}

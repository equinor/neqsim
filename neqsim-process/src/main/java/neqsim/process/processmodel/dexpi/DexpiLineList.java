package neqsim.process.processmodel.dexpi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Caller-declared piping data that a process simulation does not hold: line numbers, nominal diameters, fluid codes,
 * piping classes and utility lines such as instrument air, seal gas, cooling water or flare connections.
 *
 * <p>
 * A line is identified by the names of the equipment it runs between. Nothing is calculated or inferred from these
 * entries, and they do not change the simulation.
 * </p>
 *
 * @author NeqSim development team
 * @version 1.0
 */
public final class DexpiLineList {
  /** Kind of an in-line item on a utility line. */
  public enum ValveKind {
    /** Manually operated valve. */
    MANUAL,
    /** Check valve. */
    CHECK,
    /** Shutdown, blowdown or other automated on/off valve. */
    ON_OFF,
    /** Safety or relief valve. */
    RELIEF,
    /** Rupture disc. */
    RUPTURE_DISC
  }

  /** One in-line valve or disc on a declared utility line. */
  public static final class InlineValve {
    private final String tag;
    private final ValveKind kind;

    /**
     * Creates an in-line item.
     *
     * @param tag item tag
     * @param kind item kind
     */
    private InlineValve(String tag, ValveKind kind) {
      this.tag = tag;
      this.kind = kind;
    }

    /** @return item tag */
    public String getTag() {
      return tag;
    }

    /** @return item kind */
    public ValveKind getKind() {
      return kind;
    }
  }

  /** Declared data of one line. */
  public static final class Line {
    private final String from;
    private final String to;
    private final boolean utility;
    private final List<InlineValve> valves = new ArrayList<InlineValve>();
    private String number;
    private String nominalDiameter;
    private String fluidCode;
    private String pipingClass;

    /**
     * Creates a line.
     *
     * @param from source equipment name or off-page label
     * @param to target equipment name or off-page label
     * @param utility true for a line that is not part of the simulation
     */
    private Line(String from, String to, boolean utility) {
      this.from = from;
      this.to = to;
      this.utility = utility;
    }

    /**
     * Sets the line number.
     *
     * @param value line number or sequence
     * @return this line
     */
    public Line number(String value) {
      number = value;
      return this;
    }

    /**
     * Sets the nominal diameter.
     *
     * @param value representation such as {@code DN 300} or {@code NPS 12}
     * @return this line
     */
    public Line nominalDiameter(String value) {
      nominalDiameter = value;
      return this;
    }

    /**
     * Sets the fluid code.
     *
     * @param value fluid code
     * @return this line
     */
    public Line fluidCode(String value) {
      fluidCode = value;
      return this;
    }

    /**
     * Sets the piping class.
     *
     * @param value piping class code
     * @return this line
     */
    public Line pipingClass(String value) {
      pipingClass = value;
      return this;
    }

    /**
     * Adds an in-line item to a utility line, in flow order.
     *
     * @param tag unique item tag
     * @param kind item kind
     * @return this line
     */
    public Line valve(String tag, ValveKind kind) {
      if (!utility) {
        throw new IllegalStateException("In-line items of a process line belong in the simulation model");
      }
      valves.add(new InlineValve(required(tag, "tag"), kind == null ? ValveKind.MANUAL : kind));
      return this;
    }

    /** @return source equipment name or label */
    public String getFrom() {
      return from;
    }

    /** @return target equipment name or label */
    public String getTo() {
      return to;
    }

    /** @return line number, or null */
    public String getNumber() {
      return number;
    }

    /** @return nominal diameter representation, or null */
    public String getNominalDiameter() {
      return nominalDiameter;
    }

    /** @return fluid code, or null */
    public String getFluidCode() {
      return fluidCode;
    }

    /** @return piping class code, or null */
    public String getPipingClass() {
      return pipingClass;
    }

    /** @return in-line items in flow order */
    public List<InlineValve> getValves() {
      return Collections.unmodifiableList(valves);
    }
  }

  private final List<Line> processLines = new ArrayList<Line>();
  private final List<Line> utilityLines = new ArrayList<Line>();

  /**
   * Declares data for a line that exists in the simulation.
   *
   * @param from upstream equipment name, or null for any source (for example a feed)
   * @param to downstream equipment name, or null for any target (for example a product)
   * @return the line, for setting its data
   */
  public Line line(String from, String to) {
    if (from == null && to == null) {
      throw new IllegalArgumentException("from or to is required");
    }
    Line line = new Line(from, to, false);
    processLines.add(line);
    return line;
  }

  /**
   * Declares a utility or auxiliary line that is not part of the simulation.
   *
   * @param from source equipment name, or an off-page label
   * @param to target equipment name, or an off-page label
   * @return the line, for setting its data and in-line items
   */
  public Line utilityLine(String from, String to) {
    Line line = new Line(required(from, "from"), required(to, "to"), true);
    utilityLines.add(line);
    return line;
  }

  /** @return declared utility lines */
  public List<Line> getUtilityLines() {
    return Collections.unmodifiableList(utilityLines);
  }

  /**
   * Finds the declared data for a simulated line. An entry naming both ends wins over an entry naming one end.
   *
   * @param from upstream equipment name, or null at a feed
   * @param to downstream equipment name, or null at a product
   * @return matching line, or null
   */
  Line find(String from, String to) {
    Line partial = null;
    for (Line line : processLines) {
      boolean fromMatches = line.from != null && line.from.equals(from);
      boolean toMatches = line.to != null && line.to.equals(to);
      if (fromMatches && toMatches) {
        return line;
      }
      if (partial == null && (fromMatches && line.to == null || toMatches && line.from == null)) {
        partial = line;
      }
    }
    return partial;
  }

  /**
   * Rejects blank values.
   *
   * @param value candidate
   * @param name parameter name
   * @return the value
   */
  private static String required(String value, String name) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
    return value;
  }
}

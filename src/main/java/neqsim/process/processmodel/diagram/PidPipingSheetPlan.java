package neqsim.process.processmodel.diagram;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.StreamInterface;

/**
 * Places tees, mixers and valves that no equipment sheet shows on piping connection sheets.
 *
 * <p>
 * Units become columns in flow order. The first outlet of a unit continues on its row and each further outlet gets a
 * new row below, so branches of an ordinary piping tree do not cross. The plan holds no drawing coordinates.
 * </p>
 */
final class PidPipingSheetPlan {
  /** Most units in series on one sheet. */
  static final int MAX_COLUMNS = 6;
  /** Space below a row for the tag, the fail position and a line label, in millimetres. */
  static final double BELOW = 28;
  /** Usable sheet height in millimetres. */
  private static final double HEIGHT = 450;

  /** A line on a sheet; a null end is a connection to another sheet or a battery limit. */
  static final class Link {
    final StreamInterface stream;
    final ProcessEquipmentInterface from;
    final ProcessEquipmentInterface to;
    /** Row of the terminal when one end is null, or -1. */
    int row = -1;

    /**
     * Creates a link.
     *
     * @param stream line
     * @param from upstream unit on this sheet, or null
     * @param to downstream unit on this sheet, or null
     */
    Link(StreamInterface stream, ProcessEquipmentInterface from, ProcessEquipmentInterface to) {
      this.stream = stream;
      this.from = from;
      this.to = to;
    }
  }

  /** One sheet: units with their column and row, and all lines that touch them. */
  static final class Sheet {
    final Map<ProcessEquipmentInterface, int[]> cells = new IdentityHashMap<ProcessEquipmentInterface, int[]>();
    final List<ProcessEquipmentInterface> units = new ArrayList<ProcessEquipmentInterface>();
    final List<Link> links = new ArrayList<Link>();
    int rows;

    /**
     * Finds the space needed above a row.
     *
     * @param row row
     * @param clearance space needed above one unit
     * @return largest need of the units on the row
     */
    double clearance(int row, ToDoubleFunction<ProcessEquipmentInterface> clearance) {
      double result = 16;
      for (ProcessEquipmentInterface unit : units) {
        if (cells.get(unit)[1] == row) {
          result = Math.max(result, clearance.applyAsDouble(unit));
        }
      }
      return result;
    }

    /**
     * Adds up the height of all rows.
     *
     * @param clearance space needed above one unit
     * @return height in millimetres
     */
    private double height(ToDoubleFunction<ProcessEquipmentInterface> clearance) {
      double result = 0;
      for (int row = 0; row < rows; row++) {
        result += clearance(row, clearance) + BELOW;
      }
      return result;
    }
  }

  private final Map<ProcessEquipmentInterface, List<Link>> outgoing = new IdentityHashMap<ProcessEquipmentInterface, List<Link>>();
  private final Map<ProcessEquipmentInterface, List<Link>> incoming = new IdentityHashMap<ProcessEquipmentInterface, List<Link>>();
  private Sheet sheet;

  /** Creates one layout attempt. */
  private PidPipingSheetPlan() {
  }

  /**
   * Plans the sheets.
   *
   * @param units units to place, in process order
   * @param consumers consumers of every stream by identity
   * @param clearance space needed above a unit, in millimetres
   * @return sheets that together hold every unit exactly once
   */
  static List<Sheet> plan(Collection<ProcessEquipmentInterface> units,
      Map<StreamInterface, List<ProcessEquipmentInterface>> consumers,
      ToDoubleFunction<ProcessEquipmentInterface> clearance) {
    List<Sheet> result = new ArrayList<Sheet>();
    List<List<ProcessEquipmentInterface>> open = components(new ArrayList<ProcessEquipmentInterface>(units), consumers);
    while (!open.isEmpty()) {
      List<ProcessEquipmentInterface> members = open.remove(0);
      List<ProcessEquipmentInterface> rest = new ArrayList<ProcessEquipmentInterface>();
      Sheet part = new PidPipingSheetPlan().layout(members, consumers);
      while (members.size() > 1 && !fits(part, clearance)) {
        // Continue the far end on a following sheet: drop the unit furthest downstream.
        ProcessEquipmentInterface last = part.units.get(0);
        for (ProcessEquipmentInterface unit : part.units) {
          if (part.cells.get(unit)[0] >= part.cells.get(last)[0]) {
            last = unit;
          }
        }
        members.remove(last);
        rest.add(0, last);
        part = new PidPipingSheetPlan().layout(members, consumers);
      }
      open.addAll(0, components(rest, consumers));
      Sheet target = result.isEmpty() ? null : result.get(result.size() - 1);
      if (target != null && target.height(clearance) + part.height(clearance) <= HEIGHT) {
        for (ProcessEquipmentInterface unit : part.units) {
          int[] cell = part.cells.get(unit);
          target.units.add(unit);
          target.cells.put(unit, new int[] {cell[0], cell[1] + target.rows});
        }
        for (Link link : part.links) {
          link.row += link.row < 0 ? 0 : target.rows;
          target.links.add(link);
        }
        target.rows += part.rows;
      } else {
        result.add(part);
      }
    }
    return result;
  }

  /**
   * Tells whether a layout stays within one sheet.
   *
   * @param part layout
   * @param clearance space needed above one unit
   * @return true when it fits
   */
  private static boolean fits(Sheet part, ToDoubleFunction<ProcessEquipmentInterface> clearance) {
    if (part.height(clearance) > HEIGHT) {
      return false;
    }
    for (int[] cell : part.cells.values()) {
      if (cell[0] >= MAX_COLUMNS) {
        return false;
      }
    }
    return true;
  }

  /**
   * Splits units into groups connected by lines.
   *
   * @param units units
   * @param consumers consumers of every stream
   * @return groups in process order
   */
  private static List<List<ProcessEquipmentInterface>> components(List<ProcessEquipmentInterface> units,
      Map<StreamInterface, List<ProcessEquipmentInterface>> consumers) {
    List<List<ProcessEquipmentInterface>> groups = new ArrayList<List<ProcessEquipmentInterface>>();
    for (ProcessEquipmentInterface unit : units) {
      List<ProcessEquipmentInterface> merged = new ArrayList<ProcessEquipmentInterface>();
      merged.add(unit);
      for (int index = groups.size() - 1; index >= 0; index--) {
        boolean joined = false;
        for (ProcessEquipmentInterface member : groups.get(index)) {
          joined = joined || feeds(member, unit, consumers) || feeds(unit, member, consumers);
        }
        if (joined) {
          merged.addAll(0, groups.remove(index));
        }
      }
      groups.add(merged);
    }
    return groups;
  }

  /**
   * Tells whether an outlet of one unit is an inlet of another.
   *
   * @param from upstream unit
   * @param to downstream unit
   * @param consumers consumers of every stream
   * @return true when connected
   */
  private static boolean feeds(ProcessEquipmentInterface from, ProcessEquipmentInterface to,
      Map<StreamInterface, List<ProcessEquipmentInterface>> consumers) {
    for (StreamInterface outlet : from.getOutletStreams()) {
      List<ProcessEquipmentInterface> targets = consumers.get(outlet);
      if (targets != null && targets.contains(to)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Lays out one group.
   *
   * @param members connected units
   * @param consumers consumers of every stream
   * @return layout
   */
  private Sheet layout(List<ProcessEquipmentInterface> members,
      Map<StreamInterface, List<ProcessEquipmentInterface>> consumers) {
    sheet = new Sheet();
    for (ProcessEquipmentInterface unit : members) {
      outgoing.put(unit, new ArrayList<Link>());
      incoming.put(unit, new ArrayList<Link>());
    }
    Set<StreamInterface> internal = java.util.Collections
        .newSetFromMap(new IdentityHashMap<StreamInterface, Boolean>());
    for (ProcessEquipmentInterface unit : members) {
      for (StreamInterface outlet : unit.getOutletStreams()) {
        internal.add(outlet);
        List<ProcessEquipmentInterface> targets = consumers.get(outlet);
        boolean left = targets == null || targets.isEmpty();
        if (targets != null) {
          for (ProcessEquipmentInterface target : targets) {
            if (incoming.containsKey(target)) {
              Link link = new Link(outlet, unit, target);
              outgoing.get(unit).add(link);
              incoming.get(target).add(link);
              sheet.links.add(link);
            } else {
              left = true;
            }
          }
        }
        if (left) {
          Link link = new Link(outlet, unit, null);
          outgoing.get(unit).add(link);
          sheet.links.add(link);
        }
      }
    }
    for (ProcessEquipmentInterface unit : members) {
      for (StreamInterface inlet : unit.getInletStreams()) {
        if (!fedInternally(unit, inlet, members, consumers)) {
          Link link = new Link(inlet, null, unit);
          incoming.get(unit).add(link);
          sheet.links.add(link);
        }
      }
    }
    Map<ProcessEquipmentInterface, Integer> columns = new IdentityHashMap<ProcessEquipmentInterface, Integer>();
    for (ProcessEquipmentInterface unit : members) {
      column(unit, columns, new LinkedHashSet<ProcessEquipmentInterface>());
    }
    for (ProcessEquipmentInterface unit : members) {
      if (columns.get(unit) == 0 && !sheet.cells.containsKey(unit)) {
        place(unit, sheet.rows++, columns);
      }
    }
    for (ProcessEquipmentInterface unit : members) {
      if (!sheet.cells.containsKey(unit)) {
        place(unit, sheet.rows++, columns); // member of a closed loop
      }
    }
    return sheet;
  }

  /**
   * Tells whether an inlet comes from a unit in the group.
   *
   * @param unit consumer
   * @param inlet inlet stream
   * @param members group
   * @param consumers consumers of every stream
   * @return true for an internal line
   */
  private static boolean fedInternally(ProcessEquipmentInterface unit, StreamInterface inlet,
      List<ProcessEquipmentInterface> members, Map<StreamInterface, List<ProcessEquipmentInterface>> consumers) {
    for (ProcessEquipmentInterface member : members) {
      for (StreamInterface outlet : member.getOutletStreams()) {
        // A recycle utility links two stream objects of one physical line, so compare by consumer as well.
        if (outlet == inlet) {
          return true;
        }
        List<ProcessEquipmentInterface> targets = consumers.get(outlet);
        if (targets != null && targets.contains(unit) && !unit.getInletStreams().contains(outlet)
            && unit.getInletStreams().size() == 1) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Finds the longest distance from an inlet of the group; loops are cut at the repeated unit.
   *
   * @param unit unit
   * @param columns known columns
   * @param path units on the current path
   * @return column
   */
  private int column(ProcessEquipmentInterface unit, Map<ProcessEquipmentInterface, Integer> columns,
      Set<ProcessEquipmentInterface> path) {
    if (columns.containsKey(unit)) {
      return columns.get(unit);
    }
    path.add(unit);
    int best = 0;
    for (Link link : incoming.get(unit)) {
      if (link.from != null && !path.contains(link.from)) {
        best = Math.max(best, column(link.from, columns, path) + 1);
      }
    }
    path.remove(unit);
    columns.put(unit, best);
    return best;
  }

  /**
   * Places a unit and everything downstream of it.
   *
   * @param unit unit
   * @param row row
   * @param columns column by unit
   */
  private void place(ProcessEquipmentInterface unit, int row, Map<ProcessEquipmentInterface, Integer> columns) {
    sheet.units.add(unit);
    sheet.cells.put(unit, new int[] {columns.get(unit), row});
    boolean first = true;
    for (Link link : outgoing.get(unit)) {
      if (link.to != null && sheet.cells.containsKey(link.to)) {
        first = false;
        continue; // joins a unit that is already placed
      }
      int target = first ? row : sheet.rows++;
      first = false;
      if (link.to == null) {
        link.row = target;
      } else {
        place(link.to, target, columns);
      }
    }
    boolean straight = columns.get(unit) == 0;
    for (Link link : incoming.get(unit)) {
      if (link.from == null) {
        link.row = straight ? row : sheet.rows++;
        straight = false;
      }
    }
  }
}

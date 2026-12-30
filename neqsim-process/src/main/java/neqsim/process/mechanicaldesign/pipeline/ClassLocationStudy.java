package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Exact critical-event class-location geometry on a supplied route and occupancy inventory.
 *
 * <p>
 * Every potentially governing window begins at a building, a building minus the window length, or a route limit. No
 * fixed station spacing is used. Closed corridor/window edges include buildings exactly on the edge. Reported segments
 * describe their open interiors; {@link #atChainage(double)} retains the exact closed-boundary result at a transition.
 * Distinct buildings at the same position and multiple dwelling units are counted independently.
 * </p>
 *
 * <p>
 * Numerical rules and special-location qualifications are explicit project inputs. The public 49 CFR 192.5 text and
 * PHMSA interpretation PI-95-0100 motivate the separately recorded count, qualification and longitudinal boundary
 * concepts; they do not establish equivalence with a requested ASME B31.8 edition. This class does not verify an
 * edition-specific table, infer multistorey prevalence or assembly occupancy, or establish regulatory acceptance.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class ClassLocationStudy implements Serializable {
  private static final long serialVersionUID = 1000L;
  private final double routeLengthM;
  private final Rules rules;
  private final List<Building> buildings;
  private final List<Segment> segments;
  private final List<Observation> boundaries;

  /**
   * Explicit longitudinal boundary convention, independently of count/corridor criteria.
   *
   * @author NeqSim
   * @version 1.0
   */
  public enum BoundaryPolicy {
    /** Maximum count over every supplied-route window containing the station. */
    CONSERVATIVE_WINDOW,
    /** Union of qualifying cluster extrema extended by the supplied longitudinal buffer. */
    CLUSTER_BUFFER
  }

  /**
   * Input qualification, not a conclusion inferred from a building's height or name.
   *
   * @author NeqSim
   * @version 1.0
   */
  public enum BuildingKind {
    /** Ordinary occupancy inventory; each supplied occupancy unit is counted. */
    OCCUPIED_BUILDING,
    /** The source confirms the applicable assembly occupancy/frequency conditions. */
    QUALIFIED_PUBLIC_ASSEMBLY,
    /** The source confirms qualifying multistorey prevalence over the supplied influence extent. */
    CONFIRMED_MULTISTOREY_PREVALENCE
  }

  /**
   * Takes ownership only of immutable inputs and derived records.
   *
   * @param length route extent in m
   * @param basis supplied rules
   * @param inventory immutable building records
   * @param intervals piecewise-constant interior records
   * @param points exact closed-boundary records
   */
  private ClassLocationStudy(double length, Rules basis, List<Building> inventory, List<Segment> intervals,
      List<Observation> points) {
    routeLengthM = length;
    rules = basis;
    buildings = Collections.unmodifiableList(new ArrayList<Building>(inventory));
    segments = Collections.unmodifiableList(new ArrayList<Segment>(intervals));
    boundaries = Collections.unmodifiableList(new ArrayList<Observation>(points));
  }

  /**
   * Calculates exact event-defined counts and segments for the supplied inventory.
   *
   * @param routeLengthM route length in m; windows remain within this declared extent
   * @param buildings surveyed buildings/qualified special locations with unique identifiers
   * @param rules explicit rule dimensions, thresholds, boundary policy and source
   * @return immutable geometry/count screening requiring project and code review
   */
  public static ClassLocationStudy calculate(double routeLengthM, List<Building> buildings, Rules rules) {
    positive(routeLengthM, "route length");
    if (buildings == null || rules == null) {
      throw new IllegalArgumentException("Building inventory and explicit class-location rules are required");
    }
    List<Building> inventory = new ArrayList<Building>();
    List<Building> counted = new ArrayList<Building>();
    Set<String> ids = new HashSet<String>();
    for (Building building : buildings) {
      if (building == null || building.chainageM < 0.0 || building.chainageM > routeLengthM || !ids.add(building.id)) {
        throw new IllegalArgumentException("Buildings need unique identifiers and chainages within the supplied route");
      }
      inventory.add(building);
      if (Math.abs(building.offsetM) <= rules.corridorHalfWidthM && building.occupancyUnits > 0) {
        counted.add(building);
      }
    }
    Collections.sort(counted,
        Comparator.comparingDouble((Building building) -> building.chainageM).thenComparing(building -> building.id));
    List<Interval> intervals = windows(routeLengthM, counted, rules);
    addSpecialLocations(intervals, routeLengthM, inventory, rules);
    TreeMap<Double, Event> events = new TreeMap<Double, Event>();
    events.put(0.0, new Event());
    events.put(routeLengthM, new Event());
    for (Interval interval : intervals) {
      event(events, interval.from).starts.add(interval);
      event(events, interval.to).ends.add(interval);
    }
    TreeSet<Interval> activeWindows = new TreeSet<Interval>(Comparator.comparingLong((Interval item) -> item.count)
        .thenComparingDouble(item -> -item.from).thenComparingInt(item -> item.id));
    TreeSet<Interval> activeConstraints = new TreeSet<Interval>(
        Comparator.comparingInt((Interval item) -> item.minimumClass).thenComparingInt(item -> -item.id));
    List<Double> positions = new ArrayList<Double>(events.keySet());
    List<Observation> points = new ArrayList<Observation>();
    List<Segment> pieces = new ArrayList<Segment>();
    for (int index = 0; index < positions.size(); index++) {
      double position = positions.get(index);
      Event current = events.get(position);
      for (Interval item : current.starts) {
        (item.window ? activeWindows : activeConstraints).add(item);
      }
      points.add(observe(position, activeWindows, activeConstraints, rules));
      for (Interval item : current.ends) {
        (item.window ? activeWindows : activeConstraints).remove(item);
      }
      if (index + 1 < positions.size()) {
        double next = positions.get(index + 1);
        Observation middle = observe(position + 0.5 * (next - position), activeWindows, activeConstraints, rules);
        pieces.add(new Segment(position, next, middle));
      }
    }
    return new ClassLocationStudy(routeLengthM, rules, inventory, pieces, points);
  }

  /**
   * Creates all critical windows and, when requested, their cluster-buffer constraints.
   *
   * @param length supplied route extent
   * @param counted ordered occupancy inventory inside the closed corridor
   * @param rules project rules
   * @return interval contributions for an event sweep
   */
  private static List<Interval> windows(double length, List<Building> counted, Rules rules) {
    double windowLength = Math.min(length, rules.windowLengthM);
    double lastStart = length - windowLength;
    TreeSet<Double> starts = new TreeSet<Double>();
    starts.add(0.0);
    starts.add(lastStart);
    long[] prefix = new long[counted.size() + 1];
    for (int index = 0; index < counted.size(); index++) {
      Building building = counted.get(index);
      starts.add(Math.max(0.0, Math.min(lastStart, building.chainageM)));
      starts.add(Math.max(0.0, Math.min(lastStart, building.chainageM - windowLength)));
      prefix[index + 1] = Math.addExact(prefix[index], building.occupancyUnits);
    }
    List<Interval> result = new ArrayList<Interval>();
    for (double start : starts) {
      double end = Math.min(length, start + windowLength);
      int first = lowerBound(counted, start);
      int afterLast = upperBound(counted, end);
      long count = prefix[afterLast] - prefix[first];
      result.add(new Interval(result.size(), start, end, count, 1, true));
      int locationClass = rules.countClass(count);
      if (rules.boundaryPolicy == BoundaryPolicy.CLUSTER_BUFFER && locationClass > 1 && first < afterLast) {
        double clusterStart = Math.max(0.0, counted.get(first).chainageM - rules.clusterBufferM);
        double clusterEnd = Math.min(length, counted.get(afterLast - 1).chainageM + rules.clusterBufferM);
        result.add(new Interval(result.size(), clusterStart, clusterEnd, 0L, locationClass, false));
      }
    }
    return result;
  }

  /**
   * Adds only caller-qualified assembly and multistorey influence intervals.
   *
   * @param intervals event contributions
   * @param length route length
   * @param buildings complete inventory including non-counting assembly areas
   * @param rules explicit influence geometry and qualification basis
   */
  private static void addSpecialLocations(List<Interval> intervals, double length, List<Building> buildings,
      Rules rules) {
    for (Building building : buildings) {
      double halfLength;
      int locationClass;
      if (building.kind == BuildingKind.QUALIFIED_PUBLIC_ASSEMBLY
          && Math.abs(building.offsetM) <= rules.publicAssemblyRadiusM) {
        // Local straight-route projection of a source-qualified assembly point/area boundary.
        double ratio = building.offsetM / rules.publicAssemblyRadiusM;
        halfLength = rules.publicAssemblyRadiusM * Math.sqrt(Math.max(0.0, 1.0 - ratio * ratio));
        locationClass = 3;
      } else if (building.kind == BuildingKind.CONFIRMED_MULTISTOREY_PREVALENCE
          && Math.abs(building.offsetM) <= rules.corridorHalfWidthM) {
        halfLength = rules.multistoreyInfluenceHalfLengthM;
        locationClass = 4;
      } else {
        continue;
      }
      intervals.add(new Interval(intervals.size(), Math.max(0.0, building.chainageM - halfLength),
          Math.min(length, building.chainageM + halfLength), 0L, locationClass, false));
    }
  }

  /**
   * Returns the first building at or above a closed window's lower edge.
   *
   * @param buildings sorted occupancy records
   * @param value lower edge
   * @return inclusive start index
   */
  private static int lowerBound(List<Building> buildings, double value) {
    int low = 0;
    int high = buildings.size();
    while (low < high) {
      int middle = (low + high) >>> 1;
      if (buildings.get(middle).chainageM < value) {
        low = middle + 1;
      } else {
        high = middle;
      }
    }
    return low;
  }

  /**
   * Returns the first building above a closed window's upper edge.
   *
   * @param buildings sorted occupancy records
   * @param value upper edge
   * @return exclusive end index
   */
  private static int upperBound(List<Building> buildings, double value) {
    int low = 0;
    int high = buildings.size();
    while (low < high) {
      int middle = (low + high) >>> 1;
      if (buildings.get(middle).chainageM <= value) {
        low = middle + 1;
      } else {
        high = middle;
      }
    }
    return low;
  }

  /**
   * Returns an event bucket, preserving exact stored coordinates without a sampling epsilon.
   *
   * @param events ordered event map
   * @param position event chainage
   * @return mutable local bucket
   */
  private static Event event(TreeMap<Double, Event> events, double position) {
    Event result = events.get(position);
    if (result == null) {
      result = new Event();
      events.put(position, result);
    }
    return result;
  }

  /**
   * Samples the active maximum count and explicit location constraints.
   *
   * @param position sampled chainage
   * @param windows active closed windows
   * @param constraints active qualified/buffered class constraints
   * @param rules project classification basis
   * @return immutable observation
   */
  private static Observation observe(double position, TreeSet<Interval> windows, TreeSet<Interval> constraints,
      Rules rules) {
    Interval governing = windows.isEmpty() ? null : windows.last();
    long count = governing == null ? 0L : governing.count;
    int slidingClass = rules.countClass(count);
    int constraintClass = constraints.isEmpty() ? 1 : constraints.last().minimumClass;
    int selected = Math.max(constraintClass,
        rules.boundaryPolicy == BoundaryPolicy.CONSERVATIVE_WINDOW ? slidingClass : 1);
    return new Observation(position, selected, selected == 1 ? rules.class1Division : 0, slidingClass, count,
        rules.margin(count), governing == null ? null : governing.from, governing == null ? null : governing.to);
  }

  /**
   * Reads an exact point, including closed-boundary observations between adjacent segments.
   *
   * @param chainageM station in the supplied route, in m
   * @return independent immutable observation at that station
   */
  public Observation atChainage(double chainageM) {
    if (!Double.isFinite(chainageM) || chainageM < 0.0 || chainageM > routeLengthM) {
      throw new IllegalArgumentException("Station must be finite and within the supplied route");
    }
    int low = 0;
    int high = boundaries.size() - 1;
    while (low <= high) {
      int middle = (low + high) >>> 1;
      double point = boundaries.get(middle).chainageM;
      if (point == chainageM) {
        return boundaries.get(middle);
      }
      if (point < chainageM) {
        low = middle + 1;
      } else {
        high = middle - 1;
      }
    }
    return segments.get(high).observation.at(chainageM);
  }

  /**
   * Adds a planned occupancy inventory and compares exact route intervals.
   *
   * @param additions additional buildings/qualified special locations with new identifiers
   * @return immutable existing/future studies and exact positive-length changes
   */
  public DevelopmentComparison withDevelopment(List<Building> additions) {
    if (additions == null) {
      throw new IllegalArgumentException("Planned building inventory is required");
    }
    List<Building> futureInventory = new ArrayList<Building>(buildings);
    futureInventory.addAll(additions);
    ClassLocationStudy future = calculate(routeLengthM, futureInventory, rules);
    TreeSet<Double> points = new TreeSet<Double>();
    for (Observation point : boundaries) {
      points.add(point.chainageM);
    }
    for (Observation point : future.boundaries) {
      points.add(point.chainageM);
    }
    List<Double> edges = new ArrayList<Double>(points);
    List<Change> changes = new ArrayList<Change>();
    List<Change> boundaryChanges = new ArrayList<Change>();
    for (int index = 0; index < edges.size(); index++) {
      double edge = edges.get(index);
      Observation beforePoint = atChainage(edge);
      Observation afterPoint = future.atChainage(edge);
      if (beforePoint.locationClass != afterPoint.locationClass) {
        boundaryChanges.add(new Change(edge, edge, beforePoint, afterPoint));
      }
      if (index + 1 < edges.size()) {
        double next = edges.get(index + 1);
        double station = edge + 0.5 * (next - edge);
        Observation before = atChainage(station);
        Observation after = future.atChainage(station);
        if (after.locationClass < before.locationClass
            || after.governingBuildingCount < before.governingBuildingCount) {
          throw new IllegalStateException(
              "Adding occupancy unexpectedly reduced class/count; no development result accepted");
        }
        if (before.locationClass != after.locationClass) {
          changes.add(new Change(edge, next, before, after));
        }
      }
    }
    return new DevelopmentComparison(this, future, changes, boundaryChanges);
  }

  /**
   * Returns declared route length in m.
   *
   *
   *
   * @return declared route length in m
   */
  public double getRouteLengthM() {
    return routeLengthM;
  }

  /**
   * Returns immutable supplied rules.
   *
   * @return immutable supplied rules
   */
  public Rules getRules() {
    return rules;
  }

  /**
   * Returns immutable inventory with distinct IDs and source references.
   *
   * @return immutable inventory with distinct IDs and source references
   */
  public List<Building> getBuildings() {
    return buildings;
  }

  /**
   * Returns contiguous positive-length segments; values apply to their interiors.
   *
   * @return contiguous positive-length segments; values apply to their interiors
   */
  public List<Segment> getSegments() {
    return segments;
  }

  /**
   * Returns exact observations on every event coordinate, including both route ends.
   *
   * @return exact observations on every event coordinate, including both route ends
   */
  public List<Observation> getBoundaryObservations() {
    return boundaries;
  }

  /**
   * Returns explicit rule basis, input inventory, route segments and exact boundary observations.
   *
   *
   *
   * @return explicit rule basis, input inventory, route segments and exact boundary observations
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("status", "GEOMETRY_SCREENING_REQUIRES_CODE_AND_SURVEY_REVIEW");
    result.put("engineeringApprovalRequired", Boolean.TRUE);
    result.put("routeLengthM", routeLengthM);
    result.put("routeEndBasis", "WINDOWS_WITHIN_SUPPLIED_ROUTE_NO_EXTERNAL_BUILDING_COVERAGE_INFERRED");
    result.put("shorterThanWindow", routeLengthM < rules.windowLengthM);
    result.put("edgeConvention", "CLOSED_COUNT_EDGES_OPEN_SEGMENT_INTERIORS_EXACT_BOUNDARY_OBSERVATIONS");
    result.put("rules", rules.toMap());
    List<Map<String, Object>> inventory = new ArrayList<Map<String, Object>>();
    for (Building building : buildings) {
      inventory.add(building.toMap());
    }
    result.put("buildings", inventory);
    List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
    Map<Integer, Double> lengths = new LinkedHashMap<Integer, Double>();
    for (int locationClass = 1; locationClass <= 4; locationClass++) {
      lengths.put(locationClass, 0.0);
    }
    for (Segment segment : segments) {
      rows.add(segment.toMap());
      int locationClass = segment.observation.locationClass;
      lengths.put(locationClass, lengths.get(locationClass) + segment.toM - segment.fromM);
    }
    result.put("segments", rows);
    result.put("lengthMByClass", lengths);
    List<Map<String, Object>> exact = new ArrayList<Map<String, Object>>();
    for (Observation point : boundaries) {
      exact.add(point.toMap());
    }
    result.put("boundaryObservations", exact);
    result.put("codeTableVerification", "EXTERNAL_REVIEW_REQUIRED");
    return result;
  }

  /**
   * Validates a finite strictly positive dimension.
   *
   * @param value dimension
   * @param name quantity description
   * @return checked value
   */
  private static double positive(double value, String name) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be finite and positive");
    }
    return value;
  }

  /**
   * Immutable project-defined count, influence and longitudinal boundary criteria.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Rules implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double windowLengthM;
    private final double corridorHalfWidthM;
    private final int class1MaximumBuildings;
    private final int class2MaximumBuildings;
    private final int class1Division;
    private final BoundaryPolicy boundaryPolicy;
    private final double clusterBufferM;
    private final double publicAssemblyRadiusM;
    private final double multistoreyInfluenceHalfLengthM;
    private final String source;

    /**
     * Requires every rule dimension and the source of the selected interpretation.
     *
     * @param windowLengthM sliding-window length in m, using the declared unit-system convention
     * @param corridorHalfWidthM closed perpendicular corridor extent on each side, in m
     * @param class1MaximumBuildings maximum occupancy units in count-based Class 1
     * @param class2MaximumBuildings maximum occupancy units in count-based Class 2
     * @param class1Division explicit Division 1 or 2; no factor or qualification is inferred
     * @param boundaryPolicy conservative-window or cluster-buffer rule
     * @param clusterBufferM longitudinal extension from qualifying cluster extrema, in m
     * @param publicAssemblyRadiusM qualifying point/area-boundary influence distance in m
     * @param multistoreyInfluenceHalfLengthM half-length of the source-confirmed prevalence extent, in m
     * @param source edition/clause and controlled project interpretation/qualification reference
     */
    public Rules(double windowLengthM, double corridorHalfWidthM, int class1MaximumBuildings,
        int class2MaximumBuildings, int class1Division, BoundaryPolicy boundaryPolicy, double clusterBufferM,
        double publicAssemblyRadiusM, double multistoreyInfluenceHalfLengthM, String source) {
      this.windowLengthM = positive(windowLengthM, "window length");
      this.corridorHalfWidthM = positive(corridorHalfWidthM, "corridor half-width");
      if (class1MaximumBuildings < 0 || class2MaximumBuildings <= class1MaximumBuildings
          || (class1Division != 1 && class1Division != 2) || boundaryPolicy == null || !Double.isFinite(clusterBufferM)
          || clusterBufferM < 0.0) {
        throw new IllegalArgumentException(
            "Require ordered nonnegative thresholds, Class 1 division, boundary policy and nonnegative buffer");
      }
      this.class1MaximumBuildings = class1MaximumBuildings;
      this.class2MaximumBuildings = class2MaximumBuildings;
      this.class1Division = class1Division;
      this.boundaryPolicy = boundaryPolicy;
      this.clusterBufferM = clusterBufferM;
      this.publicAssemblyRadiusM = positive(publicAssemblyRadiusM, "assembly radius");
      this.multistoreyInfluenceHalfLengthM = positive(multistoreyInfluenceHalfLengthM, "confirmed multistorey extent");
      this.source = PipelineScreeningCheck.requireText(source, "class-location rule source");
    }

    /**
     * Converts occupancy count to its count-only class, independent of special-location overrides.
     *
     * @param count occupancy units in the governing window
     * @return class 1, 2 or 3
     */
    private int countClass(long count) {
      return count <= class1MaximumBuildings ? 1 : count <= class2MaximumBuildings ? 2 : 3;
    }

    /**
     * Returns count headroom before another building changes the count-based class.
     *
     * @param count governing window count
     * @return remaining units before the next threshold, or null above the Class 2 threshold
     */
    private Long margin(long count) {
      return count <= class1MaximumBuildings ? Long.valueOf(class1MaximumBuildings - count)
          : count <= class2MaximumBuildings ? Long.valueOf(class2MaximumBuildings - count) : null;
    }

    /**
     * Returns declared Class 1 division.
     *
     *
     *
     * @return declared Class 1 division
     */
    public int getClass1Division() {
      return class1Division;
    }

    /**
     * Returns immutable rule quantities and provenance.
     *
     * @return immutable rule quantities and provenance
     */
    public Map<String, Object> toMap() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      result.put("windowLengthM", windowLengthM);
      result.put("corridorHalfWidthM", corridorHalfWidthM);
      result.put("class1MaximumBuildings", class1MaximumBuildings);
      result.put("class2MaximumBuildings", class2MaximumBuildings);
      result.put("class1Division", class1Division);
      result.put("boundaryPolicy", boundaryPolicy.name());
      result.put("clusterBufferM", clusterBufferM);
      result.put("publicAssemblyRadiusM", publicAssemblyRadiusM);
      result.put("multistoreyInfluenceHalfLengthM", multistoreyInfluenceHalfLengthM);
      result.put("source", source);
      return result;
    }
  }

  /**
   * Immutable survey entry; special types affirm externally qualified conditions.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Building implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String id;
    private final double chainageM;
    private final double offsetM;
    private final int occupancyUnits;
    private final BuildingKind kind;
    private final String source;

    /**
     * Captures one occupancy record, including duplicate positions with distinct identifiers.
     *
     * @param id unique survey identifier
     * @param chainageM projection along the supplied route in m
     * @param offsetM signed perpendicular offset in m
     * @param occupancyUnits separately counted dwelling/occupancy units; zero allowed for a qualified outside assembly
     * area
     * @param kind ordinary inventory or a source-confirmed special-location qualification
     * @param source controlled survey and, for a special type, qualification evidence
     */
    public Building(String id, double chainageM, double offsetM, int occupancyUnits, BuildingKind kind, String source) {
      this.id = PipelineScreeningCheck.requireText(id, "building identifier");
      if (!Double.isFinite(chainageM) || !Double.isFinite(offsetM) || occupancyUnits < 0 || kind == null
          || (occupancyUnits == 0 && kind == BuildingKind.OCCUPIED_BUILDING)) {
        throw new IllegalArgumentException(
            "Require finite survey coordinates, valid occupancy units and explicit building kind");
      }
      this.chainageM = chainageM;
      this.offsetM = offsetM;
      this.occupancyUnits = occupancyUnits;
      this.kind = kind;
      this.source = PipelineScreeningCheck.requireText(source, "building/qualification source");
    }

    /**
     * Returns unique survey identifier.
     *
     *
     *
     * @return unique survey identifier
     */
    public String getId() {
      return id;
    }

    /**
     * Returns projected chainage in m.
     *
     * @return projected chainage in m
     */
    public double getChainageM() {
      return chainageM;
    }

    /**
     * Returns perpendicular signed offset in m.
     *
     * @return perpendicular signed offset in m
     */
    public double getOffsetM() {
      return offsetM;
    }

    /**
     * Returns separately counted occupancy units.
     *
     * @return separately counted occupancy units
     */
    public int getOccupancyUnits() {
      return occupancyUnits;
    }

    /**
     * Returns externally confirmed survey/qualification type.
     *
     * @return externally confirmed survey/qualification type
     */
    public BuildingKind getKind() {
      return kind;
    }

    /**
     * Returns input snapshot with survey provenance.
     *
     * @return input snapshot with survey provenance
     */
    public Map<String, Object> toMap() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      result.put("id", id);
      result.put("chainageM", chainageM);
      result.put("offsetM", offsetM);
      result.put("occupancyUnits", occupancyUnits);
      result.put("kind", kind.name());
      result.put("source", source);
      return result;
    }
  }

  /**
   * Immutable count and class at a station or a segment-interior representative.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Observation implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double chainageM;
    private final int locationClass;
    private final int classDivision;
    private final int slidingWindowClass;
    private final long governingBuildingCount;
    private final Long countHeadroomBeforeNextClass;
    private final Double governingWindowFromM;
    private final Double governingWindowToM;

    /**
     * Captures one result without a mutable process or inventory reference.
     *
     * @param chainageM sampled station
     * @param locationClass selected class including explicit constraints
     * @param classDivision Class 1 division or zero otherwise
     * @param slidingWindowClass count-only maximum-window class
     * @param count maximum occupancy count
     * @param margin count headroom, or null for no higher count class
     * @param from governing window start, or null
     * @param to governing window end, or null
     */
    private Observation(double chainageM, int locationClass, int classDivision, int slidingWindowClass, long count,
        Long margin, Double from, Double to) {
      this.chainageM = chainageM;
      this.locationClass = locationClass;
      this.classDivision = classDivision;
      this.slidingWindowClass = slidingWindowClass;
      governingBuildingCount = count;
      countHeadroomBeforeNextClass = margin;
      governingWindowFromM = from;
      governingWindowToM = to;
    }

    /**
     * Copies a constant interior observation to the requested station.
     *
     * @param position actual queried chainage
     * @return immutable copy
     */
    private Observation at(double position) {
      return new Observation(position, locationClass, classDivision, slidingWindowClass, governingBuildingCount,
          countHeadroomBeforeNextClass, governingWindowFromM, governingWindowToM);
    }

    /**
     * Returns station in m.
     *
     *
     *
     * @return station in m
     */
    public double getChainageM() {
      return chainageM;
    }

    /**
     * Returns selected class including boundary policy and qualified flags.
     *
     * @return selected class including boundary policy and qualified flags
     */
    public int getLocationClass() {
      return locationClass;
    }

    /**
     * Returns Class 1 division or zero otherwise.
     *
     * @return Class 1 division or zero otherwise
     */
    public int getClassDivision() {
      return classDivision;
    }

    /**
     * Returns count-only maximum-window class.
     *
     * @return count-only maximum-window class
     */
    public int getSlidingWindowClass() {
      return slidingWindowClass;
    }

    /**
     * Returns maximum occupancy-unit count in a window containing the station.
     *
     * @return maximum occupancy-unit count in a window containing the station
     */
    public long getGoverningBuildingCount() {
      return governingBuildingCount;
    }

    /**
     * Returns remaining units before the next count threshold; zero means one addition changes class.
     *
     * @return remaining units before the next count threshold; zero means one addition changes class
     */
    public Long getCountHeadroomBeforeNextClass() {
      return countHeadroomBeforeNextClass;
    }

    /**
     * Returns governing window start in m, or null.
     *
     * @return governing window start in m, or null
     */
    public Double getGoverningWindowFromM() {
      return governingWindowFromM;
    }

    /**
     * Returns governing window end in m, or null.
     *
     * @return governing window end in m, or null
     */
    public Double getGoverningWindowToM() {
      return governingWindowToM;
    }

    /**
     * Returns explicit count/boundary evidence.
     *
     * @return explicit count/boundary evidence
     */
    public Map<String, Object> toMap() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      result.put("chainageM", chainageM);
      result.put("locationClass", locationClass);
      result.put("classDivision", classDivision);
      result.put("slidingWindowClass", slidingWindowClass);
      result.put("governingBuildingCount", governingBuildingCount);
      result.put("countHeadroomBeforeNextClass", countHeadroomBeforeNextClass);
      result.put("governingWindowFromM", governingWindowFromM);
      result.put("governingWindowToM", governingWindowToM);
      return result;
    }
  }

  /**
   * One positive-length interval whose open interior shares the captured count/class evidence.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Segment implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double fromM;
    private final double toM;
    private final Observation observation;

    /**
     * Captures an exact event interval.
     *
     * @param from start chainage
     * @param to end chainage
     * @param interior interior class/count result
     */
    private Segment(double from, double to, Observation interior) {
      fromM = from;
      toM = to;
      observation = interior;
    }

    /**
     * Returns start chainage in m.
     *
     * @return start chainage in m
     */
    public double getFromM() {
      return fromM;
    }

    /**
     * Returns end chainage in m.
     *
     * @return end chainage in m
     */
    public double getToM() {
      return toM;
    }

    /**
     * Returns constant interior evidence.
     *
     * @return constant interior evidence
     */
    public Observation getObservation() {
      return observation;
    }

    /**
     * Returns interval and its interior evidence.
     *
     * @return interval and its interior evidence
     */
    public Map<String, Object> toMap() {
      Map<String, Object> result = observation.toMap();
      result.put("fromM", fromM);
      result.put("toM", toM);
      result.put("lengthM", toM - fromM);
      return result;
    }
  }

  /**
   * Exact positive-length or isolated boundary class change under planned additions.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Change implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double fromM;
    private final double toM;
    private final Observation before;
    private final Observation after;

    /**
     * Captures a change on an interval or one exact boundary point.
     *
     * @param from start chainage
     * @param to end chainage; equal to start for a boundary-only result
     * @param before existing inventory result
     * @param after additional-development result
     */
    private Change(double from, double to, Observation before, Observation after) {
      fromM = from;
      toM = to;
      this.before = before;
      this.after = after;
    }

    /**
     * Returns changed positive length in m, zero for a boundary.
     *
     * @return changed positive length in m, zero for a boundary
     */
    public double getLengthM() {
      return toM - fromM;
    }

    /**
     * Returns existing class/count.
     *
     * @return existing class/count
     */
    public Observation getBefore() {
      return before;
    }

    /**
     * Returns future class/count.
     *
     * @return future class/count
     */
    public Observation getAfter() {
      return after;
    }

    /**
     * Returns exact interval and both class/count records.
     *
     * @return exact interval and both class/count records
     */
    public Map<String, Object> toMap() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      result.put("fromM", fromM);
      result.put("toM", toM);
      result.put("lengthM", getLengthM());
      result.put("before", before.toMap());
      result.put("after", after.toMap());
      return result;
    }
  }

  /**
   * Existing/future comparison; exact point changes do not acquire an invented positive length.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class DevelopmentComparison implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final ClassLocationStudy existing;
    private final ClassLocationStudy future;
    private final List<Change> changes;
    private final List<Change> boundaryChanges;

    /**
     * Copies immutable development evidence.
     *
     * @param existing original study
     * @param future same rules with added inventory
     * @param changes positive-length class changes
     * @param boundaryChanges exact point changes
     */
    private DevelopmentComparison(ClassLocationStudy existing, ClassLocationStudy future, List<Change> changes,
        List<Change> boundaryChanges) {
      this.existing = existing;
      this.future = future;
      this.changes = Collections.unmodifiableList(new ArrayList<Change>(changes));
      this.boundaryChanges = Collections.unmodifiableList(new ArrayList<Change>(boundaryChanges));
    }

    /**
     * Returns original study.
     *
     * @return original study
     */
    public ClassLocationStudy getExisting() {
      return existing;
    }

    /**
     * Returns future study with the same interpretation.
     *
     * @return future study with the same interpretation
     */
    public ClassLocationStudy getFuture() {
      return future;
    }

    /**
     * Returns immutable changed intervals.
     *
     * @return immutable changed intervals
     */
    public List<Change> getChanges() {
      return changes;
    }

    /**
     * Returns exact changed boundary points.
     *
     * @return exact changed boundary points
     */
    public List<Change> getBoundaryChanges() {
      return boundaryChanges;
    }

    /**
     * Returns total upgraded length in m.
     *
     * @return total upgraded length in m
     */
    public double getChangedLengthM() {
      double total = 0.0;
      for (Change change : changes) {
        total += change.getLengthM();
      }
      return total;
    }

    /**
     * Returns both studies and exact changes; no operating-pressure or regulatory decision is inferred.
     *
     * @return both studies and exact changes; no operating-pressure or regulatory decision is inferred
     */
    public Map<String, Object> toMap() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      result.put("existing", existing.toMap());
      result.put("future", future.toMap());
      result.put("changedLengthM", getChangedLengthM());
      List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
      for (Change change : changes) {
        rows.add(change.toMap());
      }
      result.put("changes", rows);
      List<Map<String, Object>> points = new ArrayList<Map<String, Object>>();
      for (Change change : boundaryChanges) {
        points.add(change.toMap());
      }
      result.put("boundaryChanges", points);
      result.put("existingLineReassessmentRequired", !changes.isEmpty() || !boundaryChanges.isEmpty());
      result.put("engineeringApprovalRequired", Boolean.TRUE);
      return result;
    }
  }

  /**
   * Local sweep contribution with a stable identity, discarded after immutable observations are captured.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class Interval {
    private final int id;
    private final double from;
    private final double to;
    private final long count;
    private final int minimumClass;
    private final boolean window;

    /**
     * Creates a closed contribution.
     *
     * @param id unique local ordinal
     * @param from clipped start
     * @param to clipped end
     * @param count occupancy count for windows
     * @param minimumClass class floor for constraints
     * @param window whether this is a counting window
     */
    private Interval(int id, double from, double to, long count, int minimumClass, boolean window) {
      this.id = id;
      this.from = from;
      this.to = to;
      this.count = count;
      this.minimumClass = minimumClass;
      this.window = window;
    }
  }

  /**
   * Local same-position events; starts are applied before exact-point reads and ends removed afterward.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class Event {
    private final List<Interval> starts = new ArrayList<Interval>();
    private final List<Interval> ends = new ArrayList<Interval>();

    /** Creates an empty local event bucket. */
    private Event() {
    }
  }
}

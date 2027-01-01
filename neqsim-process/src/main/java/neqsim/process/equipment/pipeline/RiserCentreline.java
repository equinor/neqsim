package neqsim.process.equipment.pipeline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Centreline of a riser, or of a flowline and a riser, in a vertical plane.
 *
 * <p>
 * The line is a chain of legs. Each leg is a straight pipe, a catenary or a circular arch, and has closed formulas for
 * the position at a given arc length. Hydraulic, structural and drawing models can therefore sample the same geometry
 * at their own stations without an interpolation error.
 * </p>
 *
 * <p>
 * Coordinates are in metres and start at (0, 0) at the inlet: {@code x} is the horizontal distance and {@code z} the
 * height above the inlet. Arc length is measured along the pipe from the inlet. Inclinations are in degrees from
 * horizontal and positive when the line rises in the flow direction. Objects of this class do not change after
 * construction.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class RiserCentreline {
  /** Consecutive legs from the inlet to the outlet. */
  private final List<Leg> legs;
  /** Arc length at the start of each leg and, as the last entry, at the end of the line (m). */
  private final double[] legArcLengths;
  /** Horizontal position at the start of each leg and at the end of the line (m). */
  private final double[] legX;
  /** Elevation at the start of each leg and at the end of the line (m). */
  private final double[] legZ;
  /** Number of legs at the start of the line that belong to the flowline. */
  private final int flowlineLegs;

  /**
   * Join legs to one line.
   *
   * @param legs legs in flow direction, at least one
   * @param flowlineLegs number of leading legs that belong to the flowline
   */
  RiserCentreline(List<Leg> legs, int flowlineLegs) {
    this.legs = Collections.unmodifiableList(new ArrayList<>(legs));
    this.flowlineLegs = flowlineLegs;
    int count = legs.size();
    legArcLengths = new double[count + 1];
    legX = new double[count + 1];
    legZ = new double[count + 1];
    for (int i = 0; i < count; i++) {
      Leg leg = legs.get(i);
      legArcLengths[i + 1] = legArcLengths[i] + leg.length;
      legX[i + 1] = legX[i] + leg.horizontal(leg.length);
      legZ[i + 1] = legZ[i] + leg.rise(leg.length);
    }
  }

  /**
   * Create a line of straight legs between given points, for example from a drawing or a structural model.
   *
   * @param x horizontal coordinates in m, at least two
   * @param z elevations in m, one for each horizontal coordinate
   * @return centreline with one leg between each pair of points, moved so that the first point is (0, 0)
   * @throws IllegalArgumentException if the coordinates are not finite, differ in number, or repeat a point
   */
  public static RiserCentreline fromPoints(double[] x, double[] z) {
    if (x == null || z == null || x.length != z.length || x.length < 2) {
      throw new IllegalArgumentException("A centreline requires at least two points with one x and one z value each");
    }
    List<Leg> legs = new ArrayList<>();
    for (int i = 1; i < x.length; i++) {
      double dx = x[i] - x[i - 1];
      double dz = z[i] - z[i - 1];
      double length = Math.hypot(dx, dz);
      if (!Double.isFinite(length) || !(length > 0.0)) {
        throw new IllegalArgumentException("Centreline points " + (i - 1) + " and " + i + " must be finite and differ");
      }
      legs.add(new StraightLeg("leg " + i, length, Math.atan2(dz, dx)));
    }
    return new RiserCentreline(legs, 0);
  }

  /**
   * Put a straight flowline in front of this line. Its end is the riser base.
   *
   * @param length flowline length in m
   * @param inclinationDegrees inclination from horizontal in degrees, negative for a line that descends to the riser
   * @return new centreline with the flowline as first leg
   * @throws IllegalArgumentException if the length is not positive or the inclination is not between -90 and 90 degrees
   */
  public RiserCentreline withFlowline(double length, double inclinationDegrees) {
    if (!(length > 0.0) || !Double.isFinite(length)) {
      throw new IllegalArgumentException("Flowline length must be finite and positive, got " + length + " m");
    }
    if (!(Math.abs(inclinationDegrees) <= 90.0)) {
      throw new IllegalArgumentException(
          "Flowline inclination must be between -90 and 90 degrees, got " + inclinationDegrees);
    }
    List<Leg> joined = new ArrayList<>();
    joined.add(new StraightLeg("flowline", length, Math.toRadians(inclinationDegrees)));
    joined.addAll(legs);
    return new RiserCentreline(joined, flowlineLegs + 1);
  }

  /**
   * Get the length along the pipe.
   *
   * @return total arc length in m
   */
  public double getLength() {
    return legArcLengths[legs.size()];
  }

  /**
   * Get the height of the outlet above the inlet.
   *
   * @return elevation change in m, negative when the outlet is lower
   */
  public double getElevationChange() {
    return legZ[legs.size()];
  }

  /**
   * Get the horizontal distance from inlet to outlet.
   *
   * @return horizontal distance in m
   */
  public double getHorizontalDistance() {
    return legX[legs.size()];
  }

  /**
   * Get the names of the legs in flow direction.
   *
   * @return unmodifiable list of names
   */
  public List<String> getLegNames() {
    List<String> names = new ArrayList<>();
    for (Leg leg : legs) {
      names.add(leg.name);
    }
    return Collections.unmodifiableList(names);
  }

  /**
   * Get the arc lengths of the leg ends. Every bend, arch crest and sag low point is one of them.
   *
   * @return arc lengths in m, starting with zero and ending with the total length
   */
  public double[] getLegArcLengths() {
    return legArcLengths.clone();
  }

  /**
   * Get the horizontal position at an arc length.
   *
   * @param arcLength distance along the pipe from the inlet in m
   * @return horizontal distance from the inlet in m
   * @throws IllegalArgumentException if the arc length is outside the line
   */
  public double getHorizontalPosition(double arcLength) {
    int leg = legAt(arcLength);
    return legX[leg] + legs.get(leg).horizontal(arcLength - legArcLengths[leg]);
  }

  /**
   * Get the elevation at an arc length.
   *
   * @param arcLength distance along the pipe from the inlet in m
   * @return height above the inlet in m
   * @throws IllegalArgumentException if the arc length is outside the line
   */
  public double getElevation(double arcLength) {
    int leg = legAt(arcLength);
    return legZ[leg] + legs.get(leg).rise(arcLength - legArcLengths[leg]);
  }

  /**
   * Get the inclination at an arc length. At a sharp bend this is the inclination of the downstream leg.
   *
   * @param arcLength distance along the pipe from the inlet in m
   * @return inclination from horizontal in degrees, positive when the line rises
   * @throws IllegalArgumentException if the arc length is outside the line
   */
  public double getInclination(double arcLength) {
    int leg = legAt(arcLength);
    return Math.toDegrees(legs.get(leg).angle(arcLength - legArcLengths[leg]));
  }

  /**
   * Divide the line into cells with a face at every leg end.
   *
   * @param maximumCellLength largest cell length in m
   * @return mesh of the line
   * @throws IllegalArgumentException if the cell length is not positive or gives an unreasonable number of cells
   */
  public Mesh mesh(double maximumCellLength) {
    return mesh(maximumCellLength, maximumCellLength);
  }

  /**
   * Divide the line into cells with a face at every leg end, so that no cell hides a bend, a crest or a low point.
   *
   * <p>
   * Each leg gets the smallest number of equal cells that are not longer than the given length. A short leg therefore
   * has a shorter cell, and the shortest cell sets the time step of a transient calculation.
   * </p>
   *
   * @param maximumFlowlineCellLength largest cell length in the legs added by {@link #withFlowline(double, double)} (m)
   * @param maximumRiserCellLength largest cell length in the other legs (m)
   * @return mesh of the line
   * @throws IllegalArgumentException if a cell length is not positive or gives an unreasonable number of cells
   */
  public Mesh mesh(double maximumFlowlineCellLength, double maximumRiserCellLength) {
    int[] cellsPerLeg = new int[legs.size()];
    int total = 0;
    for (int i = 0; i < legs.size(); i++) {
      double maximum = i < flowlineLegs ? maximumFlowlineCellLength : maximumRiserCellLength;
      cellsPerLeg[i] = cellCount(legs.get(i).length, maximum);
      total += cellsPerLeg[i];
      if (total > Mesh.MAXIMUM_CELLS) {
        throw new IllegalArgumentException("The cell length gives more than " + Mesh.MAXIMUM_CELLS + " cells");
      }
    }
    // A finite-volume pipe needs two cells, which a single short leg would not give.
    if (total == 1) {
      cellsPerLeg[0] = 2;
      total = 2;
    }

    double[] cellLengths = new double[total];
    double[] arcLengths = new double[total + 1];
    double[] x = new double[total + 1];
    double[] z = new double[total + 1];
    int face = 0;
    for (int i = 0; i < legs.size(); i++) {
      Leg leg = legs.get(i);
      for (int cell = 1; cell <= cellsPerLeg[i]; cell++) {
        double distance = leg.length * cell / cellsPerLeg[i];
        cellLengths[face] = leg.length / cellsPerLeg[i];
        face++;
        arcLengths[face] = legArcLengths[i] + distance;
        x[face] = legX[i] + leg.horizontal(distance);
        z[face] = legZ[i] + leg.rise(distance);
      }
    }
    return new Mesh(cellLengths, arcLengths, x, z);
  }

  /**
   * Calculate the number of equal cells of a leg.
   *
   * @param legLength leg length in m
   * @param maximumCellLength largest cell length in m
   * @return number of cells, at least one
   */
  private static int cellCount(double legLength, double maximumCellLength) {
    if (!(maximumCellLength > 0.0) || !Double.isFinite(maximumCellLength)) {
      throw new IllegalArgumentException("Cell length must be finite and positive, got " + maximumCellLength + " m");
    }
    // The small allowance keeps 10 m / 0.1 m at 100 cells when the ratio is rounded upwards.
    double cells = Math.ceil(legLength / maximumCellLength - 1.0e-9);
    return (int) Math.max(1.0, Math.min(cells, Mesh.MAXIMUM_CELLS + 1.0));
  }

  /**
   * Find the leg at an arc length.
   *
   * @param arcLength distance along the pipe in m
   * @return leg index, the downstream leg at a leg end
   */
  private int legAt(double arcLength) {
    if (!(arcLength >= 0.0) || arcLength > getLength()) {
      throw new IllegalArgumentException("Arc length must be between 0 and " + getLength() + " m, got " + arcLength);
    }
    int index = Arrays.binarySearch(legArcLengths, arcLength);
    int leg = index >= 0 ? index : -index - 2;
    return Math.min(leg, legs.size() - 1);
  }

  /**
   * Cells of a centreline for a finite-volume pipe or a structural model. All arrays are copies.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class Mesh {
    /** Protects against a cell length given in the wrong unit. */
    static final int MAXIMUM_CELLS = 100000;
    /**
     * Length of each cell (m). Kept apart from the face positions, because their differences lose digits far from the
     * inlet, and a vertical cell must not become shorter than its rise.
     */
    private final double[] cellLengths;
    /** Arc length of each face (m). */
    private final double[] faceArcLengths;
    /** Horizontal position of each face (m). */
    private final double[] faceX;
    /** Elevation of each face (m). */
    private final double[] faceElevations;

    /**
     * Create a mesh from its faces.
     *
     * @param cellLengths length of each cell in m
     * @param faceArcLengths arc length of each face in m
     * @param faceX horizontal position of each face in m
     * @param faceElevations elevation of each face in m
     */
    private Mesh(double[] cellLengths, double[] faceArcLengths, double[] faceX, double[] faceElevations) {
      this.cellLengths = cellLengths;
      this.faceArcLengths = faceArcLengths;
      this.faceX = faceX;
      this.faceElevations = faceElevations;
    }

    /**
     * Get the number of cells.
     *
     * @return number of cells, one less than the number of faces
     */
    public int getNumberOfCells() {
      return cellLengths.length;
    }

    /**
     * Get the cell lengths along the pipe.
     *
     * @return cell lengths in m
     */
    public double[] getCellLengths() {
      return cellLengths.clone();
    }

    /**
     * Get the arc length of each face.
     *
     * @return distances along the pipe from the inlet in m
     */
    public double[] getFaceArcLengths() {
      return faceArcLengths.clone();
    }

    /**
     * Get the horizontal position of each face.
     *
     * @return horizontal distances from the inlet in m
     */
    public double[] getFaceHorizontalPositions() {
      return faceX.clone();
    }

    /**
     * Get the elevation of each face.
     *
     * @return heights above the inlet in m
     */
    public double[] getFaceElevations() {
      return faceElevations.clone();
    }

    /**
     * Give this geometry to a two-fluid pipe. It replaces the length, the sections and the elevation profile of the
     * pipe, and nothing else. Call {@code run()} on the pipe afterwards.
     *
     * @param pipe pipe to change
     */
    public void applyTo(TwoFluidPipe pipe) {
      double length = 0.0;
      for (double cellLength : cellLengths) {
        length += cellLength;
      }
      pipe.setLength(length);
      pipe.setSectionLengths(cellLengths);
      pipe.setCellFaceElevationProfile(faceElevations);
    }
  }

  /** One part of the line with a closed formula for its shape. Angles are in radians from horizontal. */
  abstract static class Leg {
    /** Name that tells the user which part this is. */
    final String name;
    /** Arc length (m). */
    final double length;

    /**
     * Create a leg.
     *
     * @param name name of the part
     * @param length arc length in m
     */
    Leg(String name, double length) {
      this.name = name;
      this.length = length;
    }

    /**
     * Calculate the horizontal distance from the start of the leg.
     *
     * @param distance arc length from the start of the leg in m
     * @return horizontal distance in m
     */
    abstract double horizontal(double distance);

    /**
     * Calculate the height above the start of the leg.
     *
     * @param distance arc length from the start of the leg in m
     * @return height in m
     */
    abstract double rise(double distance);

    /**
     * Calculate the inclination.
     *
     * @param distance arc length from the start of the leg in m
     * @return angle from horizontal in radians
     */
    abstract double angle(double distance);
  }

  /** Straight pipe. */
  static final class StraightLeg extends Leg {
    /** Constant inclination (rad). */
    private final double inclination;

    /**
     * Create a straight leg.
     *
     * @param name name of the part
     * @param length arc length in m
     * @param inclination angle from horizontal in radians
     */
    StraightLeg(String name, double length, double inclination) {
      super(name, length);
      this.inclination = inclination;
    }

    /** {@inheritDoc} */
    @Override
    double horizontal(double distance) {
      return distance * Math.cos(inclination);
    }

    /** {@inheritDoc} */
    @Override
    double rise(double distance) {
      return distance * Math.sin(inclination);
    }

    /** {@inheritDoc} */
    @Override
    double angle(double distance) {
      return inclination;
    }
  }

  /**
   * Pipe that hangs under its own weight. The tangent of the inclination grows linearly with arc length, at the rate of
   * submerged weight divided by horizontal tension. The inverse of that rate is the catenary parameter.
   */
  static final class CatenaryLeg extends Leg {
    /** Horizontal tension divided by submerged weight per length (m). */
    private final double parameter;
    /** Tangent of the inclination at the start. */
    private final double startSlope;

    /**
     * Create a catenary between two inclinations.
     *
     * @param name name of the part
     * @param parameter catenary parameter in m
     * @param startAngle inclination at the start in radians
     * @param endAngle inclination at the end in radians, larger than at the start
     */
    CatenaryLeg(String name, double parameter, double startAngle, double endAngle) {
      super(name, parameter * (Math.tan(endAngle) - Math.tan(startAngle)));
      this.parameter = parameter;
      this.startSlope = Math.tan(startAngle);
    }

    /** {@inheritDoc} */
    @Override
    double horizontal(double distance) {
      return parameter * (inverseSinh(startSlope + distance / parameter) - inverseSinh(startSlope));
    }

    /** {@inheritDoc} */
    @Override
    double rise(double distance) {
      return parameter * (Math.hypot(1.0, startSlope + distance / parameter) - Math.hypot(1.0, startSlope));
    }

    /** {@inheritDoc} */
    @Override
    double angle(double distance) {
      return Math.atan(startSlope + distance / parameter);
    }

    /**
     * Calculate the inverse hyperbolic sine, without loss of digits for negative values.
     *
     * @param value argument
     * @return inverse hyperbolic sine
     */
    private static double inverseSinh(double value) {
      double magnitude = Math.abs(value);
      return Math.copySign(Math.log(magnitude + Math.hypot(1.0, magnitude)), value);
    }
  }

  /** Pipe over a circular arch. The inclination falls linearly with arc length. */
  static final class ArchLeg extends Leg {
    /** Arch radius (m). */
    private final double radius;
    /** Inclination at the start (rad). */
    private final double startAngle;

    /**
     * Create a part of a circular arch.
     *
     * @param name name of the part
     * @param radius arch radius in m
     * @param startAngle inclination at the start in radians
     * @param endAngle inclination at the end in radians, smaller than at the start
     */
    ArchLeg(String name, double radius, double startAngle, double endAngle) {
      super(name, radius * (startAngle - endAngle));
      this.radius = radius;
      this.startAngle = startAngle;
    }

    /** {@inheritDoc} */
    @Override
    double horizontal(double distance) {
      return radius * (Math.sin(startAngle) - Math.sin(angle(distance)));
    }

    /** {@inheritDoc} */
    @Override
    double rise(double distance) {
      return radius * (Math.cos(angle(distance)) - Math.cos(startAngle));
    }

    /** {@inheritDoc} */
    @Override
    double angle(double distance) {
      return startAngle - distance / radius;
    }
  }
}

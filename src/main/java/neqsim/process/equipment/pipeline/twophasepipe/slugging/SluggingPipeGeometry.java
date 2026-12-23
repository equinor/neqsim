package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import java.io.Serializable;

/**
 * Immutable one-dimensional pipe mesh for the semi-implicit two-fluid slugging solver.
 *
 * <p>
 * The mesh stores the length of every cell and the elevation of every cell face. Terrain therefore lives on faces, so a
 * low point, a riser base or a hill crest sits exactly on a face and the hydrostatic head between two cell centres is
 * evaluated from their elevation difference. One internal diameter and one wall roughness apply to the whole pipe.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SluggingPipeGeometry implements Serializable {
  private static final long serialVersionUID = 1L;

  /** Smallest rise of a cell, as a fraction of its length, that counts as rising when locating a riser base. */
  private static final double RISER_SINE_THRESHOLD = 0.5;
  /** Largest number of cells a mesh may have. */
  private static final int MAXIMUM_CELLS = 1000000;

  private final double[] cellLengthsM;
  private final double[] faceElevationsM;
  private final double diameterM;
  private final double roughnessM;

  /**
   * Create a mesh from cell lengths and face elevations.
   *
   * @param cellLengthsM length of each cell along the pipe axis in m
   * @param faceElevationsM elevation of each cell face in m; one more entry than cells
   * @param diameterM internal diameter in m
   * @param roughnessM absolute wall roughness in m
   * @throws IllegalArgumentException if an array is missing or inconsistent, a length is not positive, a cell rises or
   * falls more than its own length, or the diameter or roughness is invalid
   */
  private SluggingPipeGeometry(double[] cellLengthsM, double[] faceElevationsM, double diameterM, double roughnessM) {
    if (cellLengthsM == null || faceElevationsM == null) {
      throw new IllegalArgumentException("cell lengths and face elevations are required");
    }
    if (cellLengthsM.length < 2) {
      throw new IllegalArgumentException("at least two cells are required");
    }
    if (faceElevationsM.length != cellLengthsM.length + 1) {
      throw new IllegalArgumentException("face elevations must have one more entry than cell lengths");
    }
    if (!(diameterM > 0.0) || Double.isInfinite(diameterM)) {
      throw new IllegalArgumentException("diameter must be positive and finite");
    }
    if (!(roughnessM >= 0.0) || Double.isInfinite(roughnessM)) {
      throw new IllegalArgumentException("roughness must be non-negative and finite");
    }
    for (int i = 0; i < cellLengthsM.length; i++) {
      double length = cellLengthsM[i];
      if (!(length > 0.0) || Double.isInfinite(length)) {
        throw new IllegalArgumentException("cell length must be positive and finite, cell " + i);
      }
      double rise = faceElevationsM[i + 1] - faceElevationsM[i];
      if (Double.isNaN(rise) || Math.abs(rise) > length * (1.0 + 1.0e-9)) {
        throw new IllegalArgumentException("cell " + i + " rises " + rise + " m over a length of " + length + " m");
      }
    }
    this.cellLengthsM = cellLengthsM.clone();
    this.faceElevationsM = faceElevationsM.clone();
    this.diameterM = diameterM;
    this.roughnessM = roughnessM;
  }

  /**
   * Create a mesh from explicit cell lengths and face elevations with a hydraulically smooth wall.
   *
   * @param cellLengthsM length of each cell along the pipe axis in m
   * @param faceElevationsM elevation of each cell face in m; one more entry than cells
   * @param diameterM internal diameter in m
   * @return the mesh
   * @throws IllegalArgumentException if the input is inconsistent
   */
  public static SluggingPipeGeometry fromFaceElevations(double[] cellLengthsM, double[] faceElevationsM,
      double diameterM) {
    return new SluggingPipeGeometry(cellLengthsM, faceElevationsM, diameterM, 0.0);
  }

  /**
   * Create a straight inclined flowline followed by a vertical riser.
   *
   * <p>
   * The bend is placed on a cell face. Each leg is divided into equal cells no longer than the target length.
   * </p>
   *
   * @param flowlineLengthM flowline length along the pipe in m
   * @param flowlineInclinationDeg flowline inclination from horizontal in degrees; negative is downward in the flow
   * direction
   * @param riserHeightM vertical riser height in m
   * @param diameterM internal diameter in m
   * @param targetCellLengthM largest cell length in m
   * @return the mesh
   * @throws IllegalArgumentException if a length, the diameter or the target cell length is not positive, or the
   * inclination is outside -90 to 90 degrees
   */
  public static SluggingPipeGeometry flowlineRiser(double flowlineLengthM, double flowlineInclinationDeg,
      double riserHeightM, double diameterM, double targetCellLengthM) {
    if (!(flowlineInclinationDeg >= -90.0 && flowlineInclinationDeg <= 90.0)) {
      throw new IllegalArgumentException("flowline inclination must be between -90 and 90 degrees");
    }
    double slope = Math.sin(Math.toRadians(flowlineInclinationDeg));
    return fromProfile(new double[] {0.0, flowlineLengthM, flowlineLengthM + riserHeightM},
        new double[] {0.0, flowlineLengthM * slope, flowlineLengthM * slope + riserHeightM}, diameterM,
        targetCellLengthM);
  }

  /**
   * Create a mesh from a piecewise-linear route.
   *
   * <p>
   * Every route point becomes a cell face, so slope changes are never smeared over a cell. Each straight segment is
   * divided into equal cells no longer than the target length.
   * </p>
   *
   * @param distanceAlongPipeM distance of each route point along the pipe axis in m, strictly increasing
   * @param elevationM elevation of each route point in m
   * @param diameterM internal diameter in m
   * @param targetCellLengthM largest cell length in m
   * @return the mesh
   * @throws IllegalArgumentException if the route has fewer than two points, distances do not increase, a segment rises
   * more than its length, or the diameter or target cell length is not positive
   */
  public static SluggingPipeGeometry fromProfile(double[] distanceAlongPipeM, double[] elevationM, double diameterM,
      double targetCellLengthM) {
    if (distanceAlongPipeM == null || elevationM == null || distanceAlongPipeM.length != elevationM.length
        || distanceAlongPipeM.length < 2) {
      throw new IllegalArgumentException("a route needs at least two points with matching distance and elevation");
    }
    if (!(targetCellLengthM > 0.0) || Double.isInfinite(targetCellLengthM)) {
      throw new IllegalArgumentException("target cell length must be positive and finite");
    }
    int segments = distanceAlongPipeM.length - 1;
    int[] cellsPerSegment = new int[segments];
    int totalCells = 0;
    for (int s = 0; s < segments; s++) {
      double length = distanceAlongPipeM[s + 1] - distanceAlongPipeM[s];
      if (!(length > 0.0) || Double.isInfinite(length)) {
        throw new IllegalArgumentException("route distances must be finite and strictly increasing, segment " + s);
      }
      double count = Math.max(1.0, Math.ceil(length / targetCellLengthM - 1.0e-9));
      if (totalCells + count > MAXIMUM_CELLS) {
        throw new IllegalArgumentException(
            "target cell length " + targetCellLengthM + " m gives more than " + MAXIMUM_CELLS + " cells");
      }
      cellsPerSegment[s] = (int) count;
      totalCells += cellsPerSegment[s];
    }
    if (totalCells < 2) {
      throw new IllegalArgumentException("target cell length gives fewer than two cells");
    }
    double[] lengths = new double[totalCells];
    double[] faces = new double[totalCells + 1];
    faces[0] = elevationM[0];
    int cell = 0;
    for (int s = 0; s < segments; s++) {
      double length = distanceAlongPipeM[s + 1] - distanceAlongPipeM[s];
      double rise = elevationM[s + 1] - elevationM[s];
      for (int k = 1; k <= cellsPerSegment[s]; k++) {
        lengths[cell] = length / cellsPerSegment[s];
        faces[cell + 1] = elevationM[s] + rise * k / cellsPerSegment[s];
        cell++;
      }
    }
    return new SluggingPipeGeometry(lengths, faces, diameterM, 0.0);
  }

  /**
   * Return a copy with another wall roughness.
   *
   * @param newRoughnessM absolute wall roughness in m
   * @return mesh with the new roughness
   * @throws IllegalArgumentException if the roughness is negative or not finite
   */
  public SluggingPipeGeometry withRoughness(double newRoughnessM) {
    return new SluggingPipeGeometry(cellLengthsM, faceElevationsM, diameterM, newRoughnessM);
  }

  /** @return number of cells */
  public int getNumberOfCells() {
    return cellLengthsM.length;
  }

  /**
   * Length of one cell.
   *
   * @param cell cell index
   * @return cell length along the pipe axis in m
   */
  public double getCellLength(int cell) {
    return cellLengthsM[cell];
  }

  /**
   * Elevation of one face.
   *
   * @param face face index, from zero at the inlet to the number of cells at the outlet
   * @return face elevation in m
   */
  public double getFaceElevation(int face) {
    return faceElevationsM[face];
  }

  /**
   * Elevation of one cell centre.
   *
   * @param cell cell index
   * @return cell-centre elevation in m
   */
  public double getCellCentreElevation(int cell) {
    return 0.5 * (faceElevationsM[cell] + faceElevationsM[cell + 1]);
  }

  /**
   * Sine of the inclination of one cell.
   *
   * @param cell cell index
   * @return rise divided by length; positive is upward in the flow direction
   */
  public double getSineOfInclination(int cell) {
    double sine = (faceElevationsM[cell + 1] - faceElevationsM[cell]) / cellLengthsM[cell];
    return Math.max(-1.0, Math.min(1.0, sine));
  }

  /**
   * Distance of one cell centre from the inlet.
   *
   * @param cell cell index
   * @return distance along the pipe axis in m
   */
  public double getCellCentrePosition(int cell) {
    double position = 0.0;
    for (int i = 0; i < cell; i++) {
      position += cellLengthsM[i];
    }
    return position + 0.5 * cellLengthsM[cell];
  }

  /** @return cell lengths in m */
  public double[] getCellLengths() {
    return cellLengthsM.clone();
  }

  /** @return face elevations in m */
  public double[] getFaceElevations() {
    return faceElevationsM.clone();
  }

  /** @return internal diameter in m */
  public double getDiameter() {
    return diameterM;
  }

  /** @return flow area in m2 */
  public double getArea() {
    return 0.25 * Math.PI * diameterM * diameterM;
  }

  /** @return absolute wall roughness in m */
  public double getRoughness() {
    return roughnessM;
  }

  /** @return pipe length along the axis in m */
  public double getTotalLength() {
    double total = 0.0;
    for (double length : cellLengthsM) {
      total += length;
    }
    return total;
  }

  /**
   * Find the last cell of the riser at the outlet end.
   *
   * <p>
   * The riser is the last run of cells that all rise by at least half their length, which is 30 degrees from
   * horizontal. Topside piping after it is accepted when it is shorter than the riser is high.
   * </p>
   *
   * @return index of the last riser cell, or -1 when the pipe has no riser at its outlet end
   */
  private int getRiserTopCell() {
    int top = cellLengthsM.length - 1;
    double tail = 0.0;
    while (top >= 0 && getSineOfInclination(top) < RISER_SINE_THRESHOLD) {
      tail += cellLengthsM[top];
      top--;
    }
    if (top < 0) {
      return -1;
    }
    int base = top;
    while (base > 0 && getSineOfInclination(base - 1) >= RISER_SINE_THRESHOLD) {
      base--;
    }
    return tail <= faceElevationsM[top + 1] - faceElevationsM[base] ? top : -1;
  }

  /**
   * Find the first cell of the riser at the outlet end.
   *
   * <p>
   * The riser is the last run of cells that all rise by at least half their length, which is 30 degrees from
   * horizontal. It may be followed by topside piping shorter than the riser is high. On an S-shaped riser this is the
   * upper limb only. A pipe without such a run has no riser.
   * </p>
   *
   * @return index of the first riser cell, or -1 when the pipe has no riser at its outlet end
   */
  public int getRiserBaseCell() {
    int base = getRiserTopCell();
    while (base > 0 && getSineOfInclination(base - 1) >= RISER_SINE_THRESHOLD) {
      base--;
    }
    return base;
  }

  /**
   * Vertical height of the riser at the outlet end.
   *
   * @return riser height in m, or zero when the pipe has no riser at its outlet end
   */
  public double getRiserHeight() {
    int top = getRiserTopCell();
    return top < 0 ? 0.0 : faceElevationsM[top + 1] - faceElevationsM[getRiserBaseCell()];
  }
}

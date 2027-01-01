package neqsim.process.equipment.pipeline;

import java.io.Serializable;

/**
 * Loads that the fluid puts on each cell of a {@link TwoFluidPipe} at the end of one accepted time step.
 *
 * <p>
 * The values come directly from the finite-volume step, so they belong to the same masses, face fluxes and pressures as
 * the calculated flow. A structural model can use them as distributed loads, or take one force vector per cell from
 * {@link #resultantForces(double)}.
 * </p>
 *
 * <p>
 * The force follows from the momentum balance of the fluid in a cell. The fluid receives momentum through both faces,
 * the pressure on both faces and gravity. What does not go into a change of its own momentum is given to the pipe:
 * </p>
 *
 * <pre>
 *   F = (J1 + (p1 - pExternal) A) t1 - (J2 + (p2 - pExternal) A) t2 - dM/dt L t - m g L ez
 *
 *   J1, J2   momentum flux through the inlet side and outlet side face, the sum of mass rate times velocity [N]
 *   p1, p2   absolute pressure at these faces [Pa]
 *   t1, t2   unit tangents at these faces, and t the tangent of the cell [-]
 *   dM/dt    change of the momentum per length during the time step [N/m]
 *   m, L     fluid mass per length [kg/m] and cell length [m]
 *   ez       unit vector upwards [-]
 * </pre>
 *
 * <p>
 * Wall friction, the weight of the fluid and the force in a bend are all part of this sum. The two cells at a face use
 * the same flux, pressure and tangent there. The face terms therefore cancel in the sum over all cells, and the total
 * force fulfils the momentum balance of the whole pipe.
 * </p>
 *
 * <p>
 * The weight of the steel, buoyancy, added mass and the effect of a moving pipe on the flow are not included.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 * @see TwoFluidPipe#getFlowInducedLoads()
 * @see SlugImpactForce
 */
public final class TwoFluidPipeLoads implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final double GRAVITY = 9.80665;
  /** Largest difference between given face positions and the pipe geometry, relative to the cell length. */
  private static final double POSITION_TOLERANCE = 0.01;
  /** Smallest length of the sum of two unit tangents. Below it the pipe turns back on itself. */
  private static final double MINIMUM_TANGENT_SUM = 1.0e-6;

  private final Geometry geometry;
  private final double timeSeconds;
  private final double timeStepSeconds;
  private final double[] fluidMassPerLength;
  private final double[] gasMomentumPerLength;
  private final double[] liquidMomentumPerLength;
  private final double[] momentumRatePerLength;
  private final double[] faceGasMomentumFlux;
  private final double[] faceLiquidMomentumFlux;
  private final double[] facePressure;

  /**
   * Keep the values of one time step. The arrays are not copied, so the caller must not change them afterwards.
   *
   * @param geometry pipe geometry, shared by all time steps
   * @param timeSeconds simulation time at the end of the step in s
   * @param timeStepSeconds duration of the step in s
   * @param cellValues fluid mass per length (kg/m), gas and liquid momentum per length (kg/s) and rate of change of
   * their sum (N/m), each with one value per cell
   * @param faceValues gas and liquid momentum flux (N) and absolute pressure (Pa), each with one value per face
   */
  TwoFluidPipeLoads(Geometry geometry, double timeSeconds, double timeStepSeconds, double[][] cellValues,
      double[][] faceValues) {
    this.geometry = geometry;
    this.timeSeconds = timeSeconds;
    this.timeStepSeconds = timeStepSeconds;
    fluidMassPerLength = cellValues[0];
    gasMomentumPerLength = cellValues[1];
    liquidMomentumPerLength = cellValues[2];
    momentumRatePerLength = cellValues[3];
    faceGasMomentumFlux = faceValues[0];
    faceLiquidMomentumFlux = faceValues[1];
    facePressure = faceValues[2];
  }

  /**
   * Get the time of the loads.
   *
   * @return simulation time of the pipe at the end of the time step in s
   */
  public double getTimeSeconds() {
    return timeSeconds;
  }

  /**
   * Get the duration of the time step that gave the rate of change of momentum.
   *
   * @return accepted time step in s
   */
  public double getTimeStepSeconds() {
    return timeStepSeconds;
  }

  /**
   * Get the number of cells.
   *
   * @return number of cells, one less than the number of faces
   */
  public int getNumberOfCells() {
    return fluidMassPerLength.length;
  }

  /**
   * Get the flow area.
   *
   * @return internal cross-sectional area in m2
   */
  public double getFlowArea() {
    return geometry.area;
  }

  /**
   * Get the cell lengths along the pipe.
   *
   * @return length of each cell in m
   */
  public double[] getCellLengths() {
    return geometry.cellLengths.clone();
  }

  /**
   * Get the mass of gas and liquid per length. Multiply by the acceleration of gravity for the weight.
   *
   * @return fluid mass per length of each cell in kg/m
   */
  public double[] getFluidMassPerLength() {
    return fluidMassPerLength.clone();
  }

  /**
   * Get the gas momentum per length.
   *
   * @return gas mass per length times gas velocity of each cell in kg/s, positive towards the outlet
   */
  public double[] getGasMomentumPerLength() {
    return gasMomentumPerLength.clone();
  }

  /**
   * Get the liquid momentum per length.
   *
   * @return liquid mass per length times liquid velocity of each cell in kg/s, positive towards the outlet
   */
  public double[] getLiquidMomentumPerLength() {
    return liquidMomentumPerLength.clone();
  }

  /**
   * Get the change of gas and liquid momentum per length during the time step, divided by its duration.
   *
   * @return rate of change for each cell in N/m
   */
  public double[] getMomentumRatePerLength() {
    return momentumRatePerLength.clone();
  }

  /**
   * Get the gas momentum flux through the faces.
   *
   * @return gas mass rate times gas velocity at each face in N, from the inlet to the outlet
   */
  public double[] getFaceGasMomentumFlux() {
    return faceGasMomentumFlux.clone();
  }

  /**
   * Get the liquid momentum flux through the faces.
   *
   * @return liquid mass rate times liquid velocity at each face in N, from the inlet to the outlet
   */
  public double[] getFaceLiquidMomentumFlux() {
    return faceLiquidMomentumFlux.clone();
  }

  /**
   * Get the pressure at the faces. The last value is the outlet pressure.
   *
   * @return absolute pressure at each face in Pa, from the inlet to the outlet
   */
  public double[] getFacePressure() {
    return facePressure.clone();
  }

  /**
   * Calculate the force of the fluid on each cell for a pipe in a vertical plane, with the inclinations of the
   * hydraulic model.
   *
   * @param externalPressurePa uniform absolute pressure outside the pipe in Pa, for example 101325. With zero, the
   * forces contain the full absolute pressure
   * @return force on the pipe for each cell in N as {x, y, z}: x is horizontal from the inlet towards the outlet, y is
   * zero and z is upwards
   * @throws IllegalArgumentException if the external pressure is negative or not finite
   * @throws IllegalStateException if the pipe turns back on itself at a face
   */
  public double[][] resultantForces(double externalPressurePa) {
    return resultantForces(geometry.planeDirections(), externalPressurePa);
  }

  /**
   * Calculate the force of the fluid on each cell for a centreline in three dimensions.
   *
   * <p>
   * The position of every cell face is needed, because the hydraulic model only knows the inclination and not a bend in
   * the horizontal plane.
   * </p>
   *
   * @param facePositions position of each face in m as {x, y, z} with z upwards, from the inlet to the outlet
   * @param externalPressurePa uniform absolute pressure outside the pipe in Pa, for example 101325. With zero, the
   * forces contain the full absolute pressure
   * @return force on the pipe for each cell in N as {x, y, z}, in the axes of the positions
   * @throws IllegalArgumentException if the positions do not fit the cells of the pipe, or if the external pressure is
   * negative or not finite
   * @throws IllegalStateException if the pipe turns back on itself at a face
   */
  public double[][] resultantForces(double[][] facePositions, double externalPressurePa) {
    return resultantForces(geometry.directions(facePositions), externalPressurePa);
  }

  /**
   * Calculate the force on each cell from prepared directions.
   *
   * @param directions unit tangents of the cells and faces
   * @param externalPressurePa absolute pressure outside the pipe in Pa
   * @return force on the pipe for each cell in N as {x, y, z}
   */
  double[][] resultantForces(Directions directions, double externalPressurePa) {
    if (!Double.isFinite(externalPressurePa) || externalPressurePa < 0.0) {
      throw new IllegalArgumentException(
          "External pressure must be finite and not negative, got " + externalPressurePa + " Pa");
    }
    int cells = fluidMassPerLength.length;
    double[][] forces = new double[cells][3];
    for (int cell = 0; cell < cells; cell++) {
      double length = geometry.cellLengths[cell];
      double inletSide = faceThrust(cell, externalPressurePa);
      double outletSide = faceThrust(cell + 1, externalPressurePa);
      double inertia = momentumRatePerLength[cell] * length;
      for (int axis = 0; axis < 3; axis++) {
        forces[cell][axis] = inletSide * directions.faces[cell][axis] - outletSide * directions.faces[cell + 1][axis]
            - inertia * directions.cells[cell][axis];
      }
      forces[cell][2] -= fluidMassPerLength[cell] * length * GRAVITY;
    }
    return forces;
  }

  /**
   * Add the momentum flux and the pressure force of a face.
   *
   * @param face face index
   * @param externalPressurePa absolute pressure outside the pipe in Pa
   * @return thrust along the pipe in N
   */
  private double faceThrust(int face, double externalPressurePa) {
    return faceGasMomentumFlux[face] + faceLiquidMomentumFlux[face]
        + (facePressure[face] - externalPressurePa) * geometry.area;
  }

  /**
   * Get the geometry that all time steps of a pipe share.
   *
   * @return pipe geometry
   */
  Geometry getGeometry() {
    return geometry;
  }

  /**
   * Cell lengths and inclinations of a pipe with constant bore.
   *
   * @author NeqSim
   * @version 1.0
   */
  static final class Geometry implements Serializable {
    private static final long serialVersionUID = 1L;
    private final double area;
    private final double[] cellLengths;
    private final double[] sine;
    private final double[] cosine;

    /**
     * Keep the geometry. The arrays are not copied.
     *
     * @param area flow area in m2
     * @param cellLengths cell lengths in m
     * @param sine sine of the inclination of each cell
     * @param cosine cosine of the inclination of each cell
     */
    Geometry(double area, double[] cellLengths, double[] sine, double[] cosine) {
      this.area = area;
      this.cellLengths = cellLengths;
      this.sine = sine;
      this.cosine = cosine;
    }

    /**
     * Get the directions of a pipe in a vertical plane.
     *
     * @return unit tangents of cells and faces
     */
    Directions planeDirections() {
      double[][] tangents = new double[cellLengths.length][];
      for (int cell = 0; cell < tangents.length; cell++) {
        tangents[cell] = new double[] {cosine[cell], 0.0, sine[cell]};
      }
      return new Directions(tangents);
    }

    /**
     * Get the directions of a centreline given by its face positions. The positions must belong to this pipe, because
     * the calculated pressures contain the head of its elevations. A cell in a curve may be shorter from face to face
     * than along the pipe, but not longer.
     *
     * @param positions position of each face in m as {x, y, z}
     * @return unit tangents of cells and faces
     */
    Directions directions(double[][] positions) {
      int cells = cellLengths.length;
      if (positions == null || positions.length != cells + 1) {
        throw new IllegalArgumentException(
            "The pipe has " + (cells + 1) + " cell faces and needs one position for each");
      }
      for (int face = 0; face <= cells; face++) {
        if (positions[face] == null || positions[face].length != 3) {
          throw new IllegalArgumentException("The position of face " + face + " must have the values x, y and z");
        }
      }
      double[][] tangents = new double[cells][3];
      for (int cell = 0; cell < cells; cell++) {
        double[] start = positions[cell];
        double[] end = positions[cell + 1];
        double distance = Math.hypot(Math.hypot(end[0] - start[0], end[1] - start[1]), end[2] - start[2]);
        double tolerance = POSITION_TOLERANCE * cellLengths[cell];
        double riseError = Math.abs(end[2] - start[2] - cellLengths[cell] * sine[cell]);
        // Written so that a NaN position is refused as well.
        if (!(distance > 0.0 && distance <= cellLengths[cell] + tolerance && riseError <= tolerance)) {
          throw new IllegalArgumentException("The face positions of cell " + cell + " do not fit the pipe: distance "
              + distance + " m and rise " + (end[2] - start[2]) + " m, but the cell is " + cellLengths[cell]
              + " m long and rises " + cellLengths[cell] * sine[cell] + " m");
        }
        for (int axis = 0; axis < 3; axis++) {
          tangents[cell][axis] = (end[axis] - start[axis]) / distance;
        }
      }
      return new Directions(tangents);
    }
  }

  /**
   * Unit tangents of cells and faces. A face between two cells points midway between them, so that each cell takes half
   * of the turn. The two end faces have the direction of their cell.
   *
   * @author NeqSim
   * @version 1.0
   */
  static final class Directions {
    private final double[][] cells;
    private final double[][] faces;

    /**
     * Calculate the face tangents.
     *
     * @param cells unit tangent of each cell as {x, y, z}
     */
    private Directions(double[][] cells) {
      this.cells = cells;
      int count = cells.length;
      faces = new double[count + 1][];
      faces[0] = cells[0];
      faces[count] = cells[count - 1];
      for (int face = 1; face < count; face++) {
        double[] sum = new double[3];
        for (int axis = 0; axis < 3; axis++) {
          sum[axis] = cells[face - 1][axis] + cells[face][axis];
        }
        double size = Math.hypot(Math.hypot(sum[0], sum[1]), sum[2]);
        if (size < MINIMUM_TANGENT_SUM) {
          throw new IllegalStateException("The pipe turns back on itself at face " + face + ", so it has no direction");
        }
        for (int axis = 0; axis < 3; axis++) {
          sum[axis] /= size;
        }
        faces[face] = sum;
      }
    }
  }
}

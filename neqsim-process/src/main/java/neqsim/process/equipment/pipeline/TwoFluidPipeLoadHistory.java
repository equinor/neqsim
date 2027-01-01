package neqsim.process.equipment.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Loads of the fluid on a {@link TwoFluidPipe} at successive accepted time steps.
 *
 * <p>
 * The times are not evenly spaced, because the flow calculation uses short steps when the liquid moves fast. A
 * structural model with a fixed time step has to interpolate.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 * @see TwoFluidPipe#getFlowLoadHistory()
 */
public final class TwoFluidPipeLoadHistory implements Serializable {
  private static final long serialVersionUID = 1L;

  private final List<TwoFluidPipeLoads> samples;
  private final boolean complete;

  /**
   * Keep a copy of the samples.
   *
   * @param samples loads in order of time, all of the same pipe
   * @param complete false if the memory limit stopped the storage
   */
  TwoFluidPipeLoadHistory(List<TwoFluidPipeLoads> samples, boolean complete) {
    this.samples = Collections.unmodifiableList(new ArrayList<>(samples));
    this.complete = complete;
  }

  /**
   * Get the number of stored time steps.
   *
   * @return number of samples
   */
  public int size() {
    return samples.size();
  }

  /**
   * Check that the history reaches the end of the calculation.
   *
   * @return false if the storage stopped early because the history became too large
   */
  public boolean isComplete() {
    return complete;
  }

  /**
   * Get the loads of one stored time step.
   *
   * @param index sample index, starting at zero
   * @return loads of this time step
   * @throws IndexOutOfBoundsException if the index is outside the history
   */
  public TwoFluidPipeLoads getLoads(int index) {
    return samples.get(index);
  }

  /**
   * Get the times of the samples.
   *
   * @return simulation time of the pipe for each sample in s
   */
  public double[] getTimeSeconds() {
    double[] times = new double[samples.size()];
    for (int i = 0; i < times.length; i++) {
      times[i] = samples.get(i).getTimeSeconds();
    }
    return times;
  }

  /**
   * Calculate the forces on all cells at all times, for a pipe in a vertical plane.
   *
   * @param externalPressurePa uniform absolute pressure outside the pipe in Pa
   * @return force in N by sample, cell and axis {x, y, z}, see {@link TwoFluidPipeLoads#resultantForces(double)}
   * @throws IllegalArgumentException if the external pressure is negative or not finite
   * @throws IllegalStateException if the pipe turns back on itself at a face
   */
  public double[][][] resultantForces(double externalPressurePa) {
    return samples.isEmpty() ? new double[0][][]
        : resultantForces(samples.get(0).getGeometry().planeDirections(), externalPressurePa);
  }

  /**
   * Calculate the forces on all cells at all times, for a centreline in three dimensions.
   *
   * @param facePositions position of each cell face in m as {x, y, z} with z upwards
   * @param externalPressurePa uniform absolute pressure outside the pipe in Pa
   * @return force in N by sample, cell and axis {x, y, z}, see
   * {@link TwoFluidPipeLoads#resultantForces(double[][], double)}
   * @throws IllegalArgumentException if the positions do not fit the cells of the pipe, or if the external pressure is
   * negative or not finite
   * @throws IllegalStateException if the pipe turns back on itself at a face
   */
  public double[][][] resultantForces(double[][] facePositions, double externalPressurePa) {
    return samples.isEmpty() ? new double[0][][]
        : resultantForces(samples.get(0).getGeometry().directions(facePositions), externalPressurePa);
  }

  /**
   * Calculate the forces of all samples with the same directions.
   *
   * @param directions unit tangents of the cells and faces
   * @param externalPressurePa absolute pressure outside the pipe in Pa
   * @return force in N by sample, cell and axis
   */
  private double[][][] resultantForces(TwoFluidPipeLoads.Directions directions, double externalPressurePa) {
    double[][][] forces = new double[samples.size()][][];
    for (int i = 0; i < forces.length; i++) {
      forces[i] = samples.get(i).resultantForces(directions, externalPressurePa);
    }
    return forces;
  }
}

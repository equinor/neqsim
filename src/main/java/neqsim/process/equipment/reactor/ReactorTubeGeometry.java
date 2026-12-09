package neqsim.process.equipment.reactor;

/**
 * Process-side geometry of a bank of parallel reactor tubes.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public interface ReactorTubeGeometry {
  /**
   * Returns the active length of one tube.
   *
   * @return active length in metres
   */
  double getTubeLengthM();

  /**
   * Returns the inside diameter of one tube.
   *
   * @return inside diameter in metres
   */
  double getTubeInsideDiameterM();

  /**
   * Returns the parallel tube count.
   *
   * @return number of identical tubes
   */
  int getNumberOfTubes();
}

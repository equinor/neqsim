package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks the CPA volume solver when an associating component is present at trace level in one phase.
 *
 * <p>
 * Each row of the association Hessian is proportional to the moles of the component owning the site. An incipient water
 * phase that holds CO2 at a mole fraction of 1e-30 therefore has rows thirty orders of magnitude apart. The
 * factorization has to keep the trace rows, and a volume that does not satisfy the pressure equation must never be
 * returned as a root. The Hessian is negative definite at converged site fractions and is then factorized without
 * pivoting; the row-equilibrated LU factorization is the fallback for an indefinite or singular Hessian.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PhaseSrkCPATraceAssociationTest {
  /** Mole fraction given to every component except water in the incipient phase. */
  private static final double TRACE = 1.0e-30;

  /**
   * Builds a negative definite Hessian with two trace sites (1e-43 mol) solvated by two bulk sites (1e-13 mol), as for
   * CO2 in liquid water.
   *
   * @return row-major 4 x 4 matrix
   */
  private static double[] traceHessian() {
    double trace = 1.0e-43;
    double bulk = 1.0e-13;
    return new double[] {-trace / 0.35, 0.0, -7.5 * trace, -7.5 * trace, 0.0, -trace / 0.35, -7.5 * trace, -7.5 * trace,
        -7.5 * trace, -7.5 * trace, -bulk / 0.0021, -227.0 * bulk, -7.5 * trace, -7.5 * trace, -227.0 * bulk,
        -bulk / 0.0021};
  }

  /**
   * Multiplies a row-major square matrix with a vector.
   *
   * @param matrix row-major matrix
   * @param vector vector with one entry per column
   * @return the product
   */
  private static double[] multiply(double[] matrix, double[] vector) {
    int n = vector.length;
    double[] product = new double[n];
    for (int i = 0; i < n; i++) {
      for (int j = 0; j < n; j++) {
        product[i] += matrix[i * n + j] * vector[j];
      }
    }
    return product;
  }

  /**
   * Checks that the factorization without pivoting recovers the solution of a Hessian whose rows differ by thirty
   * orders of magnitude.
   */
  @Test
  void symmetricFactorizationKeepsTraceRows() {
    double[] matrix = traceHessian();
    double[] expected = {1.0, 2.0, 3.0, 4.0};
    int n = expected.length;
    double[] solution = multiply(matrix, expected);

    double[] factors = new double[n * n];
    int[] pivot = new int[n];
    assertTrue(PhaseSrkCPA.symmetricFactor(matrix, factors, pivot, n), "Matrix is negative definite");
    PhaseSrkCPA.luSolve(factors, pivot, n, solution);

    for (int i = 0; i < n; i++) {
      assertEquals(i, pivot[i], "Identity permutation");
      assertEquals(expected[i], solution[i], 1.0e-10 * expected[i], "Solution component " + i);
    }
  }

  /**
   * Checks that an indefinite matrix and a matrix with a zero row are handed to the pivoting factorization.
   */
  @Test
  void symmetricFactorizationRejectsIndefiniteAndSingularMatrices() {
    double[] factors = new double[4];
    int[] pivot = new int[2];
    assertFalse(PhaseSrkCPA.symmetricFactor(new double[] {-1.0, -3.0, -3.0, -1.0}, factors, pivot, 2), "Indefinite");
    assertFalse(PhaseSrkCPA.symmetricFactor(new double[] {0.0, 0.0, 0.0, -1.0}, factors, pivot, 2), "Zero row");
    assertFalse(PhaseSrkCPA.symmetricFactor(new double[] {Double.NaN, 0.0, 0.0, -1.0}, factors, pivot, 2), "NaN");
    assertTrue(PhaseSrkCPA.symmetricFactor(new double[] {-3.0, -1.0, -1.0, -3.0}, factors, pivot, 2), "Definite");
  }

  /**
   * Checks that row equilibration recovers the solution of a Hessian whose rows differ by thirty orders of magnitude
   * when partial pivoting is used.
   */
  @Test
  void rowEquilibrationKeepsTraceRows() {
    double[] matrix = traceHessian();
    double[] expected = {1.0, 2.0, 3.0, 4.0};
    int n = expected.length;
    double[] rightHandSide = multiply(matrix, expected);

    double[] factors = new double[n * n];
    double[] scale = new double[n];
    int[] pivot = new int[n];
    assertTrue(PhaseSrkCPA.equilibrateRows(matrix, factors, scale, n), "Rows 1e30 apart must be scaled");
    for (int i = 0; i < n; i++) {
      assertEquals(1.0, Math.scalb(1.0, Math.getExponent(scale[i])) / scale[i], 0.0, "Scale must be a power of two");
      rightHandSide[i] *= scale[i];
    }
    PhaseSrkCPA.luFactor(factors, pivot, n);
    PhaseSrkCPA.luSolve(factors, pivot, n, rightHandSide);

    for (int i = 0; i < n; i++) {
      assertEquals(expected[i], rightHandSide[i], 1.0e-10 * expected[i], "Solution component " + i);
    }
  }

  /**
   * Checks that a zero row is left unscaled instead of producing an infinite scale.
   */
  @Test
  void rowEquilibrationLeavesZeroRowUnscaled() {
    double[] matrix = {0.0, 0.0, 3.0, 5.0};
    double[] scaled = new double[4];
    double[] scale = new double[2];
    assertTrue(PhaseSrkCPA.equilibrateRows(matrix, scaled, scale, 2));
    assertEquals(1.0, scale[0], 0.0);
    assertEquals(0.0, scaled[0], 0.0);
    assertEquals(0.25, scale[1], 0.0);
    assertEquals(0.75, scaled[2], 0.0);
    assertEquals(1.25, scaled[3], 0.0);
  }

  /**
   * Checks that rows of similar size are copied unscaled, so that a phase with a single associating component keeps the
   * plain factorization.
   */
  @Test
  void rowEquilibrationSkipsBalancedRows() {
    double[] matrix = {-480.0, -230.0, -230.0, -3.0};
    double[] copy = new double[4];
    double[] scale = new double[2];
    assertFalse(PhaseSrkCPA.equilibrateRows(matrix, copy, scale, 2), "Diagonals within 2^8 need no scaling");
    assertArrayEquals(matrix, copy, 0.0);
  }

  /**
   * Checks that trace CO2 in an incipient water phase leaves the volume root and its third derivative unchanged.
   *
   * <p>
   * The temperature sweep matters: with partial pivoting on the unscaled Hessian the failure depended on the sign of
   * rounding noise and hit roughly every third temperature at 80 bara.
   * </p>
   */
  @Test
  void traceCo2DoesNotDisturbWaterPhaseVolumeRoot() {
    double pressure = 80.0;
    for (double temperature = 255.15; temperature <= 262.15 + 1.0e-9; temperature += 0.25) {
      PhaseSrkCPA withCo2 = incipientWaterPhase(temperature, pressure, true);
      PhaseSrkCPA reference = incipientWaterPhase(temperature, pressure, false);
      String state = " at " + temperature + " K";

      assertEquals(reference.getZ(), withCo2.getZ(), 1.0e-9 * reference.getZ(), "Compressibility" + state);
      assertTrue(withCo2.getZ() < 0.2, "Water phase must be on the liquid root" + state);
      assertEquals(pressure, withCo2.calcPressure(), 1.0e-7 * pressure, "Pressure equation" + state);
      reference.calcPressure();
      assertEquals(reference.dFCPAdVdVdV(), withCo2.dFCPAdVdVdV(), 1.0e-6 * Math.abs(reference.dFCPAdVdVdV()),
          "Third volume derivative of the association term" + state);
    }
  }

  /**
   * Checks that the bracketing solver returns the same roots as the Newton iteration for both phase types.
   *
   * @throws Exception if the flash fails
   */
  @Test
  void bracketingReproducesNewtonRoots() throws Exception {
    SystemInterface fluid = new SystemSrkCPAstatoil(300.0, 50.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("CO2", 0.05);
    fluid.addComponent("water", 0.05);
    fluid.setMixingRule(10);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    assertEquals(2, fluid.getNumberOfPhases());

    for (int index = 0; index < 2; index++) {
      PhaseSrkCPA phase = (PhaseSrkCPA) fluid.getPhase(index);
      PhaseType requested = phase.getType() == PhaseType.GAS ? PhaseType.GAS : PhaseType.LIQUID;
      double newtonVolume = phase.getMolarVolume();
      assertTrue(phase.solveVolumeByBracketing(fluid.getPressure(), fluid.getTemperature(), requested));
      assertEquals(newtonVolume, phase.getMolarVolume(), 1.0e-9 * newtonVolume,
          "Bracketed " + requested + " root of phase " + index);
    }

    // Supercritical gas has a single volume root, which is the answer for either requested phase type.
    PhaseSrkCPA gas = (PhaseSrkCPA) fluid.getPhase(PhaseType.GAS);
    double gasVolume = gas.getMolarVolume();
    assertTrue(gas.solveVolumeByBracketing(fluid.getPressure(), fluid.getTemperature(), PhaseType.LIQUID));
    assertEquals(gasVolume, gas.getMolarVolume(), 1.0e-9 * gasVolume, "Single root requested as liquid");
  }

  /**
   * Builds the incipient condensed phase used by the water dew-point calculation: pure water with every other component
   * at trace level.
   *
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @param includeCo2 true to include CO2, which carries two solvation sites; false to replace it with methane
   * @return the initialized incipient water phase
   */
  private static PhaseSrkCPA incipientWaterPhase(double temperature, double pressure, boolean includeCo2) {
    SystemInterface fluid = new SystemSrkCPAstatoil(temperature, pressure);
    fluid.addComponent("methane", includeCo2 ? 0.93 : 0.95);
    if (includeCo2) {
      fluid.addComponent("CO2", 0.02);
    }
    fluid.addComponent("ethane", 0.05);
    fluid.addComponent("water", 50.0e-6);
    fluid.setMixingRule(10);
    fluid.init(0);
    fluid.setNumberOfPhases(2);
    fluid.setBeta(1, 1.0e-15);
    int water = fluid.getPhase(0).getComponent("water").getComponentNumber();
    for (int i = 0; i < fluid.getPhase(0).getNumberOfComponents(); i++) {
      fluid.getPhase(0).getComponent(i).setx(fluid.getPhase(0).getComponent(i).getz());
      fluid.getPhase(1).getComponent(i).setx(i == water ? 1.0 : TRACE);
    }
    fluid.init(1);
    return (PhaseSrkCPA) fluid.getPhase(1);
  }
}

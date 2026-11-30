package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport.Phase;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.TimeIntegrator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Results of the conservative-energy transient must not depend on the internal step: a rich-gas line with long cells is
 * blown down through its outlet into the two-phase region at two CFL numbers.
 *
 * <p>
 * Before the friction step took its resistance at the end-of-step velocity and the momentum interpolation was
 * integrated in time, halving the step changed this case by 63 % in liquid in the line, 67 % in liquid through the
 * outlet and 6.8 % in total mass out.
 * </p>
 */
class TwoFluidPipeInternalStepConvergenceTest {
  private static final int CELLS = 6;
  private static final double REPORT_INTERVAL = 60.0;
  private static final double BLOWDOWN_SECONDS = 7200.0;

  /** Halving the internal step changes liquid amounts by less than 1 % and the mass out by less than 0.1 %. */
  @Test
  void halvingTheInternalStepDoesNotChangeTheBlowdown() {
    double[] coarse = blowdown(0.3);
    double[] fine = blowdown(0.15);
    assertTrue(fine[3] > 1.9 * coarse[3], "The step must be halved: " + coarse[3] + " and " + fine[3] + " substeps");
    assertTrue(coarse[0] > 1.0e4, "The blowdown must leave liquid in the line, got " + coarse[0] + " kg");
    assertTrue(coarse[1] > 500.0, "Liquid must leave through the outlet, got " + coarse[1] + " kg");
    assertEquals(fine[0], coarse[0], 0.01 * fine[0], "liquid in the line at the end of the blowdown, kg");
    assertEquals(fine[1], coarse[1], 0.01 * fine[1], "liquid through the outlet, kg");
    assertEquals(fine[2], coarse[2], 0.001 * fine[2], "total mass through the outlet, kg");
  }

  /**
   * Requesting batch properties must not change the conservative-energy route or the long blowdown trajectory.
   */
  @Test
  void requestingBatchPropertiesPreservesTheConservativeEnergyBlowdown() {
    for (double cfl : new double[] {0.3, 0.15}) {
      double[] ordinary = blowdown(cfl, false);
      double[] batch = blowdown(cfl, true);
      assertArrayEquals(ordinary, batch, 0.0, "Conservative-energy trajectory with batch requested, CFL=" + cfl);
    }
  }

  /**
   * Blow the line down from 130 to 85 bara at the outlet in two hours.
   *
   * @param cflNumber CFL number of the internal step
   * @return liquid in the line in kg, liquid through the outlet in kg, total mass through the outlet in kg, and the
   * number of accepted internal steps
   */
  private static double[] blowdown(double cflNumber) {
    return blowdown(cflNumber, false);
  }

  /**
   * Run the same blowdown with an explicit batch-property request.
   *
   * @param cflNumber CFL number of the internal step
   * @param batchEnabled whether batch thermodynamics is requested
   * @return liquid inventory, liquid outlet mass, total outlet mass and accepted step count
   */
  private static double[] blowdown(double cflNumber, boolean batchEnabled) {
    TwoFluidPipe pipe = createPipe(cflNumber);
    pipe.setBatchThermodynamicsEnabled(batchEnabled);
    double initialMass = pipe.getTotalMassInventory();
    double liquidOut = 0.0;
    double totalOut = 0.0;
    double worstResidual = 0.0;
    long substeps = 0;
    int steps = (int) Math.round(BLOWDOWN_SECONDS / REPORT_INTERVAL);
    for (int step = 1; step <= steps; step++) {
      pipe.setOutletPressure(130.0 - 45.0 * step / steps, "bara");
      pipe.runTransient(REPORT_INTERVAL, null);
      TwoFluidMassBalanceReport report = pipe.getLastMassBalanceReport();
      liquidOut += report.getOutletMassKg(Phase.OIL);
      totalOut += report.getOutletMassKg(Phase.TOTAL);
      substeps += report.getAcceptedSubsteps();
      for (Phase phase : Phase.values()) {
        worstResidual = Math.max(worstResidual, report.getRelativeResidual(phase));
      }
    }
    assertTrue(worstResidual < 1.0e-10, "Worst phase mass residual " + worstResidual);
    assertEquals(initialMass - totalOut, pipe.getTotalMassInventory(), 1.0e-9 * initialMass);
    assertTrue(pipe.getLastComponentConservationReport().isConverged(),
        pipe.getLastComponentConservationReport().getMessage());
    if (batchEnabled) {
      assertEquals("conservative-energy recovery from transported energy and fixed cell volume",
          pipe.getBatchThermodynamicsStatus());
    }
    return new double[] {pipe.getLastMassBalanceReport().getFinalMassKg(Phase.OIL), liquidOut, totalOut, substeps};
  }

  /**
   * Create a 300 km, 1.01 m line of six 50 km cells at 130 bara with a closed inlet, ready for the conservative-energy
   * transient with equilibrium relaxation in 30 s.
   *
   * @param cflNumber CFL number of the internal step
   * @return pipe at its steady state with both phases free to leave through the outlet
   */
  private static TwoFluidPipe createPipe(double cflNumber) {
    SystemInterface fluid = new SystemSrkEos(278.15, 130.0);
    fluid.addComponent("methane", 0.916);
    fluid.addComponent("ethane", 0.050);
    fluid.addComponent("propane", 0.020);
    fluid.addComponent("n-butane", 0.007);
    fluid.addComponent("n-pentane", 0.003);
    fluid.addComponent("n-heptane", 0.004);
    fluid.setMixingRule("classic");
    Stream inlet = new Stream("feed", fluid);
    inlet.setFlowRate(0.001, "kg/sec");
    inlet.setTemperature(5.0, "C");
    inlet.setPressure(130.0, "bara");
    inlet.run();

    TwoFluidPipe pipe = new TwoFluidPipe("internal step", inlet);
    pipe.setLength(300.0e3);
    pipe.setDiameter(1.0128);
    pipe.setRoughness(45.0e-6);
    pipe.setNumberOfSections(CELLS);
    double[] faces = new double[CELLS + 1];
    for (int face = 0; face <= CELLS; face++) {
      faces[face] = -300.0 + 250.0 * face / CELLS;
    }
    pipe.setCellFaceElevationProfile(faces);
    pipe.setTimeIntegrationMethod(TimeIntegrator.Method.IMEX_PRESSURE_CORRECTION);
    pipe.setEnableSlugTracking(false);
    pipe.setEnableAdaptiveTimestepping(true);
    pipe.setEnableCoupledPressureMomentum(true);
    pipe.setEnableInterfacialPressure(true);
    pipe.setImplicitInterfacialPressureCoupling(true);
    pipe.setCflNumber(cflNumber);
    pipe.setMaximumTransientSubsteps(500);
    pipe.setComponentTransportEnabled(true);
    pipe.setStoreComponentConservationHistory(false);
    pipe.setIncludeMassTransfer(true);
    pipe.setMassTransferRelaxationTime(30.0);
    pipe.setThermodynamicUpdateInterval(1);
    pipe.setIncludeEnergyEquation(false);
    pipe.setEnableJouleThomson(false);
    pipe.setHeatTransferCoefficient(0.0);
    pipe.setSurfaceTemperature(278.15, "K");
    pipe.setOutletPressure(130.0, "bara");
    pipe.setSteadyStateMaxWallClockTime(Double.POSITIVE_INFINITY);
    double[] wallTemperature = new double[CELLS];
    Arrays.fill(wallTemperature, 278.15);
    pipe.setInitialWallTemperatureProfile(wallTemperature, "K");
    pipe.run();
    pipe.prepareConservativeEnergyTransientFromSteadyState();
    pipe.closeInlet();
    pipe.setWallProperties(0.027, 7850.0, 500.0);
    pipe.setHeatTransferCoefficient(5.0);
    pipe.setSurfaceTemperature(278.15, "K");
    pipe.setOutletBoundaryFluid(inlet.getFluid());
    pipe.setAllowOutletPhaseBackflow(true);
    return pipe;
  }
}

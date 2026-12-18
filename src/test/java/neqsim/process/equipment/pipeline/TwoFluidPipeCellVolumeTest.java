package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.TwoFluidSection;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Gas, condensate and water rate pulse from EvenSol/NeqSim-Colab#426, case 1. */
class TwoFluidPipeCellVolumeTest {
  private TwoFluidPipe line(int cells, boolean coupled) {
    SystemSrkEos fluid = new SystemSrkEos(288.15, 50.0);
    fluid.addComponent("methane", 0.72);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.055);
    fluid.addComponent("i-butane", 0.025);
    fluid.addComponent("n-butane", 0.025);
    fluid.addComponent("n-pentane", 0.035);
    fluid.addComponent("n-heptane", 0.035);
    fluid.addComponent("water", 0.025);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initPhysicalProperties();
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1.5, "kg/sec");
    feed.run();
    TwoFluidPipe pipe = new TwoFluidPipe("flat line", feed);
    pipe.setLength(600.0);
    pipe.setDiameter(0.15);
    pipe.setRoughness(4.5e-5);
    pipe.setNumberOfSections(cells);
    pipe.setElevationProfile(new double[cells]);
    pipe.setOutletPressure(49.974, "bara");
    if (coupled) {
      pipe.setEnableInterfacialPressure(true);
      pipe.setImplicitInterfacialPressureCoupling(true);
      pipe.setEnableCoupledPressureMomentum(true);
    }
    pipe.run();
    return pipe;
  }

  private void advance(TwoFluidPipe pipe, int second) {
    pipe.getInletStream().setFlowRate(second > 20 && second <= 70 ? 2.5 : 1.5, "kg/sec");
    pipe.getInletStream().run();
    pipe.runTransient(1.0);
    assertEquals(0.0, pipe.getLastMassBalanceReport().getResidualKg(TwoFluidMassBalanceReport.Phase.TOTAL), 1.0e-8);
  }

  @Test
  void massClosureAloneCannotValidateACell() {
    // A coarse replay exercises the check cheaply. Do not require a future solver to reproduce the instability.
    TwoFluidPipe pipe = line(6, false);
    for (int second = 1; second <= 80; second++) {
      advance(pipe, second);
      if (second == 20) {
        assertTrue(pipe.isSimulationValid());
      }
    }
    double maximum = 0.0;
    for (TwoFluidSection cell : pipe.getSectionSnapshots()) {
      double[] mass = cell.getStateVector();
      double volume = cell.getLength()
          * (mass[0] / cell.getGasDensity() + mass[1] / cell.getOilDensity() + mass[2] / cell.getWaterDensity());
      maximum = Math.max(maximum, Math.abs(volume / (cell.getLength() * cell.getArea()) - 1.0));
    }
    assertEquals(maximum, pipe.getMaximumRelativeCellVolumeResidual(), 1.0e-12);
    assertEquals(maximum <= 0.10, pipe.isSimulationValid(), "maximum relative cell-volume error = " + maximum);
    assertEquals(maximum <= 0.10, pipe.getSimulationValidationErrors().isEmpty());
    if (maximum > 0.10) {
      assertTrue(pipe.getSimulationValidationErrors().get(0).contains("cell-volume mismatch"));
    }
    pipe.run();
    assertTrue(pipe.isSimulationValid());
    assertTrue(pipe.getSimulationValidationErrors().isEmpty());
  }

  /** Reproduce clipping without depending on a long unstable trajectory or forcing a future solver to fail. */
  @Test
  void clippedVelocityInvalidatesAnOtherwiseFullTransientCell() throws ReflectiveOperationException {
    TwoFluidPipe pipe = line(6, true);
    advance(pipe, 1);
    assertTrue(pipe.isSimulationValid());

    // Isolate primitive recovery from transport. The public section snapshots are defensive copies.
    Field field = TwoFluidPipe.class.getDeclaredField("sections");
    field.setAccessible(true);
    TwoFluidSection cell = ((TwoFluidSection[]) field.get(pipe))[1];
    double before = pipe.getMaximumRelativeCellVolumeResidual();
    for (double speed : new double[] {-140.0, 140.0}) {
      cell.setGasMomentumPerLength(speed * cell.getGasMassPerLength());
      cell.extractPrimitiveVariables();
      assertEquals(Math.copySign(100.0, speed), cell.getGasVelocity(), 1.0e-9);
      assertEquals(before, pipe.getMaximumRelativeCellVolumeResidual(), 1.0e-12);
      assertFalse(pipe.isSimulationValid());
      assertTrue(pipe.getSimulationValidationErrors().stream()
          .anyMatch(message -> message.contains("velocity limiter") && message.contains("gas=")));
    }
    cell.setGasMomentumPerLength(2.0 * cell.getGasMassPerLength());
    cell.extractPrimitiveVariables();
    assertTrue(pipe.isSimulationValid());
    assertTrue(pipe.getSimulationValidationErrors().isEmpty());
  }

  @Test
  @Tag("slow")
  void coupledPressureClosesCellVolumesThroughTheFullRatePulse() {
    TwoFluidPipe pipe = line(24, true);
    for (int second = 1; second <= 150; second++) {
      advance(pipe, second);
      assertTrue(pipe.isSimulationValid(), "invalid at " + second + " s");
      assertTrue(pipe.getMaximumRelativeCellVolumeResidual() < 1.0e-6, "volume mismatch at " + second + " s");
    }
    // Check recovery after the pulse, without imposing an instantaneous limit on legitimate inventory release.
    assertEquals(1.5, pipe.getOutletStream().getFlowRate("kg/sec"), 0.05);
  }
}

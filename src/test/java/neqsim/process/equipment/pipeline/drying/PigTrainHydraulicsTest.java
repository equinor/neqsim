package neqsim.process.equipment.pipeline.drying;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Gas-driven pig train against a liquid column. */
class PigTrainHydraulicsTest {
  /** On a level pipe the train settles at the speed the injected gas volume gives, and the gas mass adds up. */
  @Test
  void trainFollowsTheInjectedGasVolume() {
    double[] level = new double[20];
    PigTrainHydraulics train = new PigTrainHydraulics(2000.0, 0.3, level);
    train.setBackPressure(30.0e5);
    train.setGas(nitrogen());
    train.setGasMassRate(2.0);
    train.setMaximumVelocity(50.0);
    PigTrainHydraulics.Result result = train.run(1.0, 1.0e5);
    assertTrue(result.hasArrived());
    double[] time = result.getTimesSeconds();
    double[] position = result.getPositionsMetres();
    double[] velocity = result.getVelocitiesMetresPerSecond();
    double[] pressure = result.getGasPressuresPa();
    double[] gasMass = result.getGasMassesKg();
    int middle = time.length / 2;
    double area = Math.PI * 0.3 * 0.3 / 4.0;
    // Gas density from the model's own state: mass over volume behind the train (1 m3 launcher).
    double density = gasMass[middle] / (1.0 + area * position[middle]);
    assertEquals(2.0 / (density * area), velocity[middle], 0.15 * velocity[middle]);
    assertEquals(gasMass[0] + 2.0 * time[middle], gasMass[middle], 1.0e-9 * gasMass[middle]);
    assertTrue(pressure[middle] > 30.0e5 && pressure[middle] < 33.0e5, "gas pressure " + pressure[middle]);
    assertEquals(result.getArrivalSeconds(), result.getExposureTimesSeconds(20)[19], 1.0e-6);
    double[] exposure = result.getExposureTimesSeconds(20);
    for (int cell = 1; cell < 20; cell++) {
      assertTrue(exposure[cell] > exposure[cell - 1]);
    }
  }

  /** Pushing the liquid uphill needs the head of the column; the speed limit holds the train on the way down. */
  @Test
  void elevationSetsTheDrivingPressureAndTheSpeedLimitHolds() {
    double[] uphill = new double[20];
    double[] downhill = new double[20];
    for (int cell = 0; cell < 20; cell++) {
      uphill[cell] = 50.0 * cell / 19.0;
      downhill[cell] = -50.0 * cell / 19.0;
    }
    PigTrainHydraulics up = new PigTrainHydraulics(2000.0, 0.3, uphill);
    up.setBackPressure(30.0e5);
    up.setGas(nitrogen());
    up.setGasMassRate(2.0);
    up.setLiquid(1025.0, 1.6e-3);
    up.setPigPressureDrop(1.0e5);
    PigTrainHydraulics.Result upResult = up.run(1.0, 1.0e5);
    double head = 1025.0 * 9.80665 * 50.0;
    assertTrue(upResult.getMaximumGasPressurePa() > 30.0e5 + head + 1.0e5,
        "highest gas pressure " + upResult.getMaximumGasPressurePa());
    assertEquals(0.0, upResult.getElevationsMetres()[0], 1.0e-12);
    assertEquals(25.0, up.elevation(1000.0), 1.0e-9);

    PigTrainHydraulics down = new PigTrainHydraulics(2000.0, 0.3, downhill);
    down.setBackPressure(30.0e5);
    down.setGas(nitrogen());
    down.setGasMassRate(2.0);
    down.setMaximumVelocity(1.5);
    PigTrainHydraulics.Result downResult = down.run(1.0, 1.0e5);
    for (double velocity : downResult.getVelocitiesMetresPerSecond()) {
      assertTrue(velocity <= 1.5 + 1.0e-12);
    }
    assertTrue(downResult.hasArrived());
    assertTrue(downResult.getLiquidDischargeKgPerSecond()[5] > 0.0);
  }

  /** The calculation stops exactly at the requested time even if the train could arrive in the rest of a step. */
  @Test
  void maximumTimeBoundsTheFinalStep() {
    PigTrainHydraulics train = new PigTrainHydraulics(5.0, 0.1, new double[] {0.0, 0.0});
    train.setGas(nitrogen());
    train.setGasMassRate(1.0);
    train.setMaximumVelocity(2.0);
    PigTrainHydraulics.Result truncated = train.run(10.0, 11.0);
    double[] times = truncated.getTimesSeconds();
    assertEquals(11.0, times[times.length - 1]);
    assertTrue(!truncated.hasArrived());
    assertTrue(Double.isNaN(truncated.getArrivalSeconds()));
    assertEquals(12.5, train.run(10.0, 15.0).getArrivalSeconds(), 1.0e-12);
  }

  /** Invalid input is rejected. */
  @Test
  void invalidInputIsRejected() {
    assertThrows(IllegalArgumentException.class, () -> new PigTrainHydraulics(100.0, 0.3, new double[1]));
    PigTrainHydraulics train = new PigTrainHydraulics(100.0, 0.3, new double[4]);
    assertThrows(IllegalStateException.class, () -> train.run(1.0, 100.0));
    assertThrows(IllegalArgumentException.class, () -> train.setGasMassRate(0.0));
    assertThrows(IllegalArgumentException.class, () -> train.setBackPressure(-1.0));
    assertThrows(IllegalArgumentException.class, () -> train.setMaximumVelocity(0.0));
  }

  private static SystemInterface nitrogen() {
    SystemInterface gas = new SystemSrkEos(277.15, 30.0);
    gas.addComponent("nitrogen", 1.0);
    gas.setMixingRule("classic");
    return gas;
  }
}

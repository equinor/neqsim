package neqsim.process.util.fire;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.util.fire.FireHeatTransferCalculator.SurfaceTemperatureResult;

/**
 * Unit tests for fire heat load, wall temperature, and rupture calculations.
 */
public class FireSafetyCalculationsTest {
  @Test
  public void testApi521HeatLoad() {
    double wettedArea = 50.0; // m2
    double heatLoad = FireHeatLoadCalculator.api521PoolFireHeatLoad(wettedArea, 1.0);
    assertEquals(43200.0 * Math.pow(wettedArea, 0.82), heatLoad, 1.0e-6);
    assertEquals(1.068e6, heatLoad, 1.0e3);
  }

  /**
   * The SI coefficient must reproduce the correlation in its original units, 21,000 F A^0.82 Btu/h with A in ft2.
   */
  @Test
  public void testApi521HeatLoadMatchesUsCustomaryForm() {
    for (double area : new double[] {1.0, 10.0, 50.0, 250.0}) {
      double usCustomaryW = 21000.0 * Math.pow(area * 10.7639104, 0.82) * 0.29307107;
      assertEquals(usCustomaryW, FireHeatLoadCalculator.api521PoolFireHeatLoad(area, 1.0), 2.0e-3 * usCustomaryW);
    }
  }

  /**
   * Both NeqSim entry points for the API 521 correlation must agree.
   */
  @Test
  public void testApi521HeatLoadMatchesReliefValveSizing() {
    double relief = ReliefValveSizing.calculateAPI521FireHeatInput(50.0, true, true);
    // 43,200 is a rounded coefficient
    assertEquals(relief, FireHeatLoadCalculator.api521PoolFireHeatLoad(50.0, 1.0), 5.0e-4 * relief);
  }

  @Test
  public void testStefanBoltzmannHeatFlux() {
    double heatFlux = FireHeatLoadCalculator.generalizedStefanBoltzmannHeatFlux(0.35, 0.8, 1200.0, 350.0);
    assertEquals(3.268e4, heatFlux, 50.0);
  }

  @Test
  public void testWallTemperaturesForWettedZone() {
    SurfaceTemperatureResult result = FireHeatTransferCalculator.calculateWallTemperatures(300.0, 1200.0, 0.02, 45.0,
        1500.0, 30.0);
    assertEquals(2.6129e4, result.heatFlux(), 100.0);
    assertEquals(317.4, result.innerWallTemperatureK(), 0.2);
    assertEquals(329.0, result.outerWallTemperatureK(), 0.2);
  }

  @Test
  public void testRuptureAssessment() {
    double vonMises = VesselRuptureCalculator.vonMisesStress(5.0e6, 1.0, 0.02);
    double allowable = 2.4e8;
    assertEquals(2.165e8, vonMises, 1.0e6);
    assertFalse(VesselRuptureCalculator.isRuptureLikely(vonMises, allowable));
    assertTrue(VesselRuptureCalculator.ruptureMargin(vonMises, allowable) > 0.0);
  }
}

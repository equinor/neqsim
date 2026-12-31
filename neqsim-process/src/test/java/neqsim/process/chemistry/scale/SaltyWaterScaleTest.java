package neqsim.process.chemistry.scale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.pvtsimulation.flowassurance.MultiMineralScaleEquilibrium;
import neqsim.pvtsimulation.flowassurance.ScalePredictionCalculator;

/**
 * Compares the scale calculators with PHREEQC (pitzer.dat) for salty water. The reference values are from NeqSim-Colab
 * issue 716.
 *
 * @author NeqSim
 * @version 1.0
 */
class SaltyWaterScaleTest {
  /** Ca, Ba, Sr, Mg, Na, K, Cl, SO4 and HCO3 in mg/L. */
  private static final double[] FORMATION = {9000, 200, 700, 1200, 47000, 800, 92500, 40, 300};
  private static final double[] SEAWATER = {412, 0, 7.9, 1284, 10770, 399, 19350, 2712, 142};

  private static ElectrolyteScaleCalculator electrolyte(double[] w, double share, double temperature, double ph) {
    return new ElectrolyteScaleCalculator().setTemperatureCelsius(temperature).setPressureBara(1.01325).setPH(ph)
        .setCations(w[0] * share, w[1] * share, w[2] * share, w[3] * share, w[4] * share, w[5] * share, 0.0)
        .setAnions(w[6] * share, w[7] * share, w[8] * share, 0.0).calculate();
  }

  private static ScalePredictionCalculator prediction(double[] w, double temperature, double ph) {
    ScalePredictionCalculator s = new ScalePredictionCalculator();
    s.setTemperatureCelsius(temperature);
    s.setPressureBara(1.01325);
    s.setPH(ph);
    s.setCalciumConcentration(w[0]);
    s.setBariumConcentration(w[1]);
    s.setStrontiumConcentration(w[2]);
    s.setMagnesiumConcentration(w[3]);
    s.setSodiumConcentration(w[4]);
    s.setSulphateConcentration(w[7]);
    s.setBicarbonateConcentration(w[8]);
    double salt = 0.0;
    for (double ion : w) {
      salt += ion;
    }
    s.setTotalDissolvedSolids(salt);
    s.calculate();
    return s;
  }

  @Test
  void formationWaterAgreesWithPhreeqc() {
    ElectrolyteScaleCalculator e = electrolyte(FORMATION, 1.0, 80.0, 6.5);
    assertEquals(1.69, e.getCaCO3SaturationIndex(), 0.4);
    assertEquals(0.77, e.getBaSO4SaturationIndex(), 0.3);
    assertEquals(-0.84, e.getSrSO4SaturationIndex(), 0.3);
    assertEquals(-1.30, e.getCaSO4SaturationIndex(), 0.3);
    ScalePredictionCalculator s = prediction(FORMATION, 80.0, 6.5);
    assertEquals(1.69, s.getCaCO3SaturationIndex(), 0.4);
    assertEquals(0.77, s.getBaSO4SaturationIndex(), 0.3);
    assertEquals(-0.84, s.getSrSO4SaturationIndex(), 0.3);
    assertEquals(-1.30, s.getCaSO4SaturationIndex(), 0.3);
    MultiMineralScaleEquilibrium m = new MultiMineralScaleEquilibrium(s).solve();
    assertTrue(m.getResults().get("BaSO4").getPrecipitatedMolPerL() > 0.0);
    assertTrue(m.getResults().get("CaCO3").getPrecipitatedMolPerL() > 0.0);
    assertEquals(0.0, m.getResults().get("CaSO4").getPrecipitatedMolPerL());
  }

  @Test
  void seawaterAgreesWithPhreeqc() {
    ElectrolyteScaleCalculator hot = electrolyte(SEAWATER, 1.0, 80.0, 8.1);
    assertEquals(-0.39, hot.getCaSO4SaturationIndex(), 0.3);
    assertEquals(-0.48, hot.getSrSO4SaturationIndex(), 0.3);
    assertEquals(-0.39, prediction(SEAWATER, 80.0, 8.1).getCaSO4SaturationIndex(), 0.3);
    // Gypsum forms from seawater at about three times the concentration, so the index at 25 C is about -0.6.
    ElectrolyteScaleCalculator cold = electrolyte(SEAWATER, 1.0, 25.0, 8.1);
    assertEquals("gypsum", cold.getCalciumSulfateMineral());
    assertTrue(cold.getCaSO4SaturationIndex() < -0.3 && cold.getCaSO4SaturationIndex() > -1.0);
  }

  /** Celestite gets less soluble in hot water, so the index of the same fresh water goes up. */
  @Test
  void celestiteIsLessSolubleInHotWater() {
    double[] fresh = {120, 1, 5, 30, 500, 10, 900, 150, 250};
    double before = electrolyte(fresh, 1.0, 25.0, 7.0).getSrSO4SaturationIndex();
    for (double temperature = 45.0; temperature <= 120.0; temperature += 15.0) {
      double now = electrolyte(fresh, 1.0, temperature, 7.0).getSrSO4SaturationIndex();
      assertTrue(now > before, "SI at " + temperature + " C is " + now + ", before " + before);
      before = now;
    }
  }

  /** The change from Davies to Pitzer gives no jump. */
  @Test
  void indexFollowsTheSaltContentWithoutJumps() {
    double[] before = null;
    for (double share = 0.08; share <= 0.24; share += 0.005) {
      ElectrolyteScaleCalculator e = electrolyte(FORMATION, share, 80.0, 6.5);
      double[] now = {e.getCaCO3SaturationIndex(), e.getBaSO4SaturationIndex(), e.getSrSO4SaturationIndex(),
          e.getCaSO4SaturationIndex()};
      for (int i = 0; before != null && i < now.length; i++) {
        assertTrue(now[i] > before[i] - 0.02 && now[i] < before[i] + 0.09, "share " + share + " mineral " + i);
      }
      before = now;
    }
    assertEquals("DAVIES", electrolyte(FORMATION, 0.05, 80.0, 6.5).getActivityModel());
    assertEquals("PITZER", electrolyte(FORMATION, 1.0, 80.0, 6.5).getActivityModel());
  }

  /** Iron has no Pitzer parameters in this model, and the user must see that. */
  @Test
  void ironInSaltyWaterGivesAWarning() {
    ScalePredictionCalculator s = prediction(FORMATION, 80.0, 6.5);
    assertTrue(s.getActivityWarnings().isEmpty(), s.getActivityWarnings().toString());
    s.setIronConcentration(20.0);
    s.calculate();
    assertFalse(s.getActivityWarnings().isEmpty());
    assertTrue(s.getFeCO3SaturationIndex() > -3.0 && s.getFeCO3SaturationIndex() < 5.0);
  }
}

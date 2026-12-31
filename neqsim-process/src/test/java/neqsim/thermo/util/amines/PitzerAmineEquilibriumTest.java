package neqsim.thermo.util.amines;

import static neqsim.thermo.util.amines.AmineSystem.AmineType.MDEA;
import static neqsim.thermo.util.amines.AmineSystem.AmineType.MEA;
import static neqsim.thermo.util.amines.PitzerAmineEquilibrium.calculate;
import static neqsim.thermo.util.amines.PitzerAmineEquilibrium.loadingAtFugacity;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.util.amines.AmineSystem.AmineType;
import neqsim.thermo.util.amines.PitzerAmineEquilibrium.Result;

/**
 * Experimental pressure comparisons, Gibbs energy derivatives and analytical balances for Pitzer amine speciation.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class PitzerAmineEquilibriumTest {
  /**
   * Selected low-pressure measurements from Wagner et al. (2013), Table 6, https://doi.org/10.1021/je301030z and
   * Ermatchkov et al. (2006), Tables 1–3, https://doi.org/10.1021/ie0604270. These papers also supply the fits. Compare
   * f with measured pCO2 as a low-pressure approximation at representative liquid pressures. The 15% and 8% bounds
   * allow for this approximation and fit scatter and are not claims of experimental uncertainty.
   *
   * @param type amine
   * @param temperature temperature in K
   * @param amine analytical mol amine/kg initial water
   * @param carbon analytical mol CO2/kg initial water
   * @param measuredKPa CO2 partial pressure in kPa
   */
  @ParameterizedTest
  @CsvSource({"MEA,313.21,7.055,3.679,9.02", "MEA,313.21,7.097,3.958,29.2", "MEA,352.83,6.992,3.002,11.8",
      "MEA,352.83,6.992,3.489,55.2", "MEA,392.00,7.338,1.564,12.2", "MEA,392.00,7.338,2.369,41.6",
      "MDEA,313.15,2.051,0.5278,3.17", "MDEA,313.15,4.030,1.013,5.68", "MDEA,313.15,4.016,1.486,12.0",
      "MDEA,313.15,7.623,2.596,19.0", "MDEA,353.15,3.959,0.557,25.9", "MDEA,353.15,1.906,0.359,19.5",
      "MDEA,393.15,3.955,0.188,35.6", "MDEA,393.15,2.010,0.119,21.5"})
  void pressureMeasurements(AmineType type, double temperature, double amine, double carbon, double measuredKPa) {
    double mass = amine * (type == MEA ? 0.0610831 : 0.1191632);
    Result liquid = calculate(type, temperature, temperature > 370.0 ? 2.5 : 1.0, mass / (1.0 + mass), carbon / amine);
    assertEquals(measuredKPa, 100.0 * liquid.co2FugacityBar(), measuredKPa * (type == MEA ? 0.15 : 0.08));
    checkBalances(liquid, amine, carbon);
  }

  /**
   * Independent 30 wt% MEA regeneration points from M. W. Arshad, DTU thesis, Table 4.1, p. 83,
   * https://backend.orbit.dtu.dk/ws/portalfiles/portal/105171968/Muhammad_Waseem_Arshad_978_87_93054_55_4_Web.pdf.
   * Approximate fugacity by the reported CO2 partial pressure at these low pressures. Check the inverse loading within
   * 0.03 mol/mol, a screening tolerance, independently of the model's fitted isotherms.
   *
   * @param totalKPa total pressure in kPa
   * @param co2KPa CO2 partial pressure in kPa
   * @param loading analytical mol CO2 per mol MEA at 120 degrees C
   */
  @ParameterizedTest
  @CsvSource({"187.6,11.6,0.207", "199.2,23.2,0.272", "212.3,36.3,0.315", "234.7,58.7,0.357", "270.7,94.7,0.398"})
  void hotMeaLoading(double totalKPa, double co2KPa, double loading) {
    assertEquals(loading, loadingAtFugacity(MEA, 393.15, totalKPa / 100.0, 0.30, co2KPa / 100.0), 0.03);
  }

  /**
   * Independent methane experiments from Dicko et al. (2010), Tables 1 and 2,
   * https://doi.org/10.1016/j.fluid.2009.11.012. Their gas fugacity of 0.409 MPa at high loading is a known limit of
   * the liquid model. Retain this point as a diagnostic so calibrations can be assessed against it. At low pressures
   * use pCO2 as an approximation for fCO2.
   */
  @Test
  void methaneCarrierAtFiftyWeightPercentMdea() {
    double[][] points = {{13.38, 0.099, 0.06}, {13.19, 0.302, 0.38}, {12.68, 0.494, 0.90}, {13.50, 0.687, 1.90}};
    for (double[] point : points) {
      Result result = calculate(MDEA, 323.15, point[0], 0.50, point[1]);
      assertEquals(point[2], result.co2FugacityBar(), 0.20 * point[2]);
    }
    double measuredFugacity = 4.09;
    double predictedLoading = loadingAtFugacity(MDEA, 323.15, 70.30, 0.50, measuredFugacity);
    assertEquals(0.886, predictedLoading, 0.11);
  }

  /**
   * Checks actual vs initial water, both analytical inventories, electroneutrality, and log equilibrium closure.
   *
   * @param r equilibrated liquid
   * @param amine initial amine moles
   * @param carbon initial CO2 moles
   */
  private static void checkBalances(Result r, double amine, double carbon) {
    double water = r.freeWaterKg();
    assertEquals(1.0, water * (1.0 + 0.01801528 * (r.hydroxide() + r.bicarbonate() + r.carbonate())), 1e-12);
    assertEquals(amine, water * (r.freeAmine() + r.protonatedAmine() + r.carbamate()), 2e-9);
    assertEquals(carbon, water * (r.molecularCO2() + r.bicarbonate() + r.carbonate() + r.carbamate()), 2e-9);
    assertEquals(r.hydrogen() + r.protonatedAmine(),
        r.hydroxide() + r.bicarbonate() + 2.0 * r.carbonate() + r.carbamate(), 2e-9);
    assertTrue(r.maxLogResidual() < 1e-10);
    assertTrue(r.waterActivity() > 0.0 && r.waterActivity() < 1.0);
  }

  /**
   * Covers clean solvent, dilute loading, the MEA transition and the concentrated MDEA cases that are difficult to
   * initialize from ideal speciation.
   *
   * @param type amine
   * @param fraction mass fraction
   */
  @ParameterizedTest
  @CsvSource({"MEA,0.15", "MEA,0.30", "MEA,0.35", "MDEA,0.20", "MDEA,0.40", "MDEA,0.50"})
  void isothermAndInversion(AmineType type, double fraction) {
    double amine = fraction / ((1.0 - fraction) * (type == MEA ? 0.0610831 : 0.1191632));
    for (double temperature : new double[] {293.15, 313.15, 323.15, 353.15, 393.15}) {
      double previous = -1.0;
      for (double loading : new double[] {0.0, 1e-8, 0.02, 0.33, 0.40, 0.50, 0.55, 0.70, 0.80}) {
        Result r = calculate(type, temperature, 60.0, fraction, loading);
        checkBalances(r, amine, amine * loading);
        assertTrue(r.co2FugacityBar() > previous);
        assertEquals(loading, loadingAtFugacity(type, temperature, 60.0, fraction, r.co2FugacityBar()), 2e-9);
        assertEquals(type == MEA && loading > 0.0, r.carbamate() > 0.0);
        if (loading == 0.0) {
          assertEquals(0.0, r.co2FugacityBar());
          assertTrue(r.pH() > 7.0);
        }
        previous = r.co2FugacityBar();
      }
    }
  }

  /**
   * Checks the Gibbs-Duhem identity along each solute direction with finite differences. This detects incorrect solvent
   * derivatives and omitted implicit ionic-strength terms even when the speciation solver converges.
   */
  @Test
  void waterAndSoluteActivitiesAreConsistent() {
    for (AmineType type : new AmineType[] {MEA, MDEA}) {
      PitzerAmineActivities model = new PitzerAmineActivities(type, 323.15);
      double[] logM = type == MEA ? new double[] {-19, -10, 1, 0.4, -4, -1, -3, 0}
          : new double[] {-19, -10, 1, 0.4, -4, 0, -2};
      for (int i = 0; i < logM.length; i++) {
        double[] plus = logM.clone();
        double[] minus = logM.clone();
        double delta = 1e-5;
        plus[i] += delta;
        minus[i] -= delta;
        double change = weightedPotentials(model, logM, plus) - weightedPotentials(model, logM, minus);
        assertEquals(0.0, change / (2.0 * delta), 2e-8);
      }
    }
  }

  /**
   * Computes a sum of log activities at perturbed composition weighted by the unperturbed mole numbers.
   *
   * @param model Pitzer liquid
   * @param base reference log molalities
   * @param trial displaced log molalities
   * @return weighted sum for one kg of free water
   */
  private static double weightedPotentials(PitzerAmineActivities model, double[] base, double[] trial) {
    double sum = model.evaluate(trial) / 0.01801528;
    for (int i = 0; i < base.length; i++) {
      sum += Math.exp(base[i]) * (trial[i] + model.logGamma(i));
    }
    return sum;
  }

  /** Verifies the documented wrapper and that no inactive acid gas or unsupported solvent is silently mapped. */
  @Test
  void wrapperAndInputChecks() {
    AmineSystem solvent = new AmineSystem(MEA, 313.15, 60.0);
    solvent.setAmineConcentration(0.30);
    solvent.setCO2Loading(0.35);
    Result r = solvent.getPitzerEquilibrium();
    assertTrue(r.carbamate() > r.bicarbonate());
    assertEquals(0.35, loadingAtFugacity(MEA, 313.15, 60.0, 0.30, r.co2FugacityBar()), 1e-9);
    assertTrue(calculate(MEA, 393.15, 2.0, 0.30, 0.35).co2FugacityBar() > r.co2FugacityBar());
    solvent.setH2SLoading(0.01);
    assertThrows(IllegalArgumentException.class, solvent::getPitzerEquilibrium);
    assertThrows(IllegalArgumentException.class, () -> calculate(AmineType.AMDEA, 313.15, 2, 0.30, 0.2));
    assertThrows(IllegalArgumentException.class, () -> calculate(AmineType.DEA, 313.15, 2, 0.30, 0.2));
    assertThrows(IllegalArgumentException.class, () -> calculate(MEA, 313.15, 2, 0.50, 0.2));
    assertThrows(IllegalArgumentException.class, () -> calculate(MEA, 393.15, 2, 0.30, 0.99));
    assertThrows(IllegalArgumentException.class, () -> calculate(MDEA, Double.NaN, 2, 0.30, 0.2));
    assertThrows(IllegalArgumentException.class, () -> loadingAtFugacity(MDEA, 313.15, 2, 0.30, -0.2));
    assertThrows(IllegalArgumentException.class, () -> loadingAtFugacity(MEA, 313.15, 2, 0.30, 1e6));
  }
}

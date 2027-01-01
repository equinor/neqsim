package neqsim.thermo.util.amines;

import static neqsim.thermo.util.amines.AmineSystem.AmineType.MDEA;
import static neqsim.thermo.util.amines.AmineSystem.AmineType.MEA;
import static neqsim.thermo.util.amines.PitzerAmineEquilibrium.calculate;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.util.amines.AmineSystem.AmineType;
import neqsim.thermo.util.amines.PitzerAmineEquilibrium.Result;

/**
 * Differential checks for CPA-MM and Pitzer with common amine reaction constants.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ElectrolyteCPAMMAmineEquilibriumTest {
  /**
   * Wagner (2013) Table 6 and Ermatchkov (2006) Tables 1-3, as in PitzerAmineEquilibriumTest. These are diagnostic
   * bounds on regression, not engineering tolerances.
   *
   * @param type amine
   * @param temperature kelvin
   * @param amine mol per kg initial water
   * @param carbon mol per kg initial water
   * @param measuredKPa experimental CO2 partial pressure
   * @param baselineKPa uncalibrated CPA-MM regression value, not a target for fitting
   */
  @ParameterizedTest
  @CsvSource({"MEA,313.21,7.055,3.679,9.02,15.6914", "MEA,313.21,7.097,3.958,29.2,64.9489",
      "MEA,352.83,6.992,3.002,11.8,12.8844", "MEA,352.83,6.992,3.489,55.2,73.2924",
      "MEA,392.00,7.338,1.564,12.2,10.7805", "MEA,392.00,7.338,2.369,41.6,40.4304",
      "MDEA,313.15,2.051,0.5278,3.17,7.2486", "MDEA,313.15,4.030,1.013,5.68,19.0973",
      "MDEA,313.15,4.016,1.486,12.0,58.9056", "MDEA,313.15,7.623,2.596,19.0,185.4136",
      "MDEA,353.15,3.959,0.557,25.9,23.6226", "MDEA,353.15,1.906,0.359,19.5,21.7823",
      "MDEA,393.15,3.955,0.188,35.6,16.8544", "MDEA,393.15,2.010,0.119,21.5,15.5453"})
  void compareActivities(AmineType type, double temperature, double amine, double carbon, double measuredKPa,
      double baselineKPa) {
    double mass = amine * (type == MEA ? 0.0610831 : 0.1191632);
    double fraction = mass / (1.0 + mass);
    double pressure = temperature > 370.0 ? 2.5 : 1.0;
    ElectrolyteCPAMMAmineEquilibrium.Diagnostic diagnostic = ElectrolyteCPAMMAmineEquilibrium.diagnose(type,
        temperature, pressure, fraction, carbon / amine);
    Result r = diagnostic.liquid();
    assertEquals(type == MEA, diagnostic.waterActivityAboveUnity());
    Result pitzer = calculate(type, temperature, pressure, fraction, carbon / amine);
    double water = r.freeWaterKg();
    assertEquals(1.0, water * (1.0 + 0.01801528 * (r.hydroxide() + r.bicarbonate() + r.carbonate())), 1e-10);
    assertEquals(amine, water * (r.freeAmine() + r.protonatedAmine() + r.carbamate()), 2e-9);
    assertEquals(carbon, water * (r.molecularCO2() + r.bicarbonate() + r.carbonate() + r.carbamate()), 2e-9);
    assertEquals(r.hydrogen() + r.protonatedAmine(),
        r.hydroxide() + r.bicarbonate() + 2.0 * r.carbonate() + r.carbamate(), 2e-9);
    assertTrue(r.maxLogResidual() < 1e-10);
    assertTrue(r.protonatedAmine() > 0.0);
    assertEquals(type == MEA, r.carbamate() > 0.0);
    assertEquals(measuredKPa, 100.0 * pitzer.co2FugacityBar(), 0.15 * measuredKPa);
    assertEquals(baselineKPa, 100.0 * r.co2FugacityBar(), 0.001 * baselineKPa);
  }

  /** Independent rich MDEA point from Dicko et al. (2010), DOI 10.1016/j.fluid.2009.11.012. */
  @Test
  void highPressureDiagnostic() {
    ElectrolyteCPAMMAmineEquilibrium.Diagnostic diagnostic = ElectrolyteCPAMMAmineEquilibrium.diagnose(MDEA, 323.15,
        70.30, 0.50, 0.886);
    Result r = diagnostic.liquid();
    assertTrue(diagnostic.fugacityAbovePressure());
    assertEquals(121.705, r.co2FugacityBar(), 0.1);
    assertTrue(r.maxLogResidual() < 1e-10);
    assertEquals(8.70, calculate(MDEA, 323.15, 70.30, 0.50, 0.886).co2FugacityBar(), 0.02);
  }
}

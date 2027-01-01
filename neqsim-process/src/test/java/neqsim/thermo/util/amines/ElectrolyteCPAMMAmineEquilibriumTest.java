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
    Result fitted = ElectrolyteCPAMMAmineEquilibrium
        .diagnoseFitted(type, temperature, pressure, fraction, carbon / amine).liquid();
    assertTrue(fitted.waterActivity() > 0.0 && fitted.waterActivity() < 1.0);
    assertEquals(measuredKPa, 100.0 * fitted.co2FugacityBar(), 0.10 * measuredKPa);
    checkBalances(fitted, type, amine, carbon);
    checkBalances(r, type, amine, carbon);
    assertEquals(measuredKPa, 100.0 * pitzer.co2FugacityBar(), 0.15 * measuredKPa);
    assertEquals(baselineKPa, 100.0 * r.co2FugacityBar(), 0.001 * baselineKPa);
  }

  /**
   * Checks the common reaction balances.
   * 
   * @param r solved liquid
   * @param type solvent
   * @param amine analytical moles per kg initial water
   * @param carbon analytical CO2 per kg initial water
   */
  private static void checkBalances(Result r, AmineType type, double amine, double carbon) {
    double water = r.freeWaterKg();
    assertEquals(1.0, water * (1.0 + 0.01801528 * (r.hydroxide() + r.bicarbonate() + r.carbonate())), 1e-10);
    assertEquals(amine, water * (r.freeAmine() + r.protonatedAmine() + r.carbamate()), 2e-9);
    assertEquals(carbon, water * (r.molecularCO2() + r.bicarbonate() + r.carbonate() + r.carbamate()), 2e-9);
    assertEquals(r.hydrogen() + r.protonatedAmine(),
        r.hydroxide() + r.bicarbonate() + 2.0 * r.carbonate() + r.carbamate(), 2e-9);
    assertTrue(r.maxLogResidual() < 1e-10);
    assertTrue(r.protonatedAmine() > 0.0);
    assertEquals(type == MEA, r.carbamate() > 0.0);
  }

  /** Independent rich MDEA point from Dicko et al. (2010), DOI 10.1016/j.fluid.2009.11.012. */
  @Test
  void highPressureDiagnostic() {
    ElectrolyteCPAMMAmineEquilibrium.Diagnostic diagnostic = ElectrolyteCPAMMAmineEquilibrium.diagnose(MDEA, 323.15,
        70.30, 0.50, 0.886);
    Result r = diagnostic.liquid();
    assertTrue(diagnostic.fugacityAbovePressure());
    Result fitted = ElectrolyteCPAMMAmineEquilibrium.diagnoseFitted(MDEA, 323.15, 70.30, 0.50, 0.886).liquid();
    assertEquals(4.09, fitted.co2FugacityBar(), 0.45 * 4.09);
    assertEquals(121.705, r.co2FugacityBar(), 0.1);
    assertTrue(r.maxLogResidual() < 1e-10);
    assertEquals(8.70, calculate(MDEA, 323.15, 70.30, 0.50, 0.886).co2FugacityBar(), 0.02);
  }

  /**
   * Independent Arshad Table 4.1 regeneration data. A pressure check at measured loading.
   * 
   * @param pressure total kPa
   * @param co2 CO2 partial pressure in kPa
   * @param loading measured CO2 per mole MEA
   */
  @ParameterizedTest
  @CsvSource({"187.6,11.6,0.207", "199.2,23.2,0.272", "212.3,36.3,0.315", "234.7,58.7,0.357", "270.7,94.7,0.398"})
  void regeneration(double pressure, double co2, double loading) {
    Result fitted = ElectrolyteCPAMMAmineEquilibrium.diagnoseFitted(MEA, 393.15, pressure / 100.0, 0.30, loading)
        .liquid();
    assertTrue(fitted.waterActivity() > 0.0 && fitted.waterActivity() < 1.0);
    assertEquals(co2, 100.0 * fitted.co2FugacityBar(), 0.25 * co2);
  }

  /**
   * Cai et al., DOI 10.1021/je960118o, Tables 2 and 3. Water activity is estimated as yP/Psat.
   *
   * @param temperature kelvin
   * @param pressure total kPa
   * @param xWater liquid water mole fraction
   * @param yWater vapour water mole fraction
   */
  @ParameterizedTest
  @CsvSource({"374.09,101.33,0.9517,0.9974", "362.81,66.66,0.9509,0.9982"})
  void unloadedSolvent(double temperature, double pressure, double xWater, double yWater) {
    double ratio = 0.0610831 * (1.0 - xWater) / (xWater * 0.01801528);
    double reference = yWater * pressure * 1000.0
        / neqsim.thermo.util.humidair.HumidAir.saturationPressureWater(temperature);
    Result r = ElectrolyteCPAMMAmineEquilibrium
        .diagnoseFitted(MEA, temperature, pressure / 100.0, ratio / (1.0 + ratio), 0.0).liquid();
    assertEquals(reference, r.waterActivity(), 0.003);
    assertEquals(0.0, r.co2FugacityBar(), 1e-12);
  }

  /**
   * Independent Dicko measurements in methane at 323.15 K. Record the deviations without treating them as accuracy
   * targets.
   *
   * @param pressure bara
   * @param loading total CO2 per mole MDEA
   * @param measured CO2 partial pressure in bar
   * @param relativeError signed prediction error divided by measured pressure
   */
  @ParameterizedTest
  @CsvSource({"13.38,0.099,0.06,-0.6392", "13.19,0.302,0.38,-0.0884", "12.68,0.494,0.90,-0.3071",
      "13.50,0.687,1.90,-0.5171"})
  void richMethane(double pressure, double loading, double measured, double relativeError) {
    Result r = ElectrolyteCPAMMAmineEquilibrium.diagnoseFitted(MDEA, 323.15, pressure, 0.50, loading).liquid();
    assertEquals(relativeError, r.co2FugacityBar() / measured - 1.0, 0.002);
  }
}

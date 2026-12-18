package neqsim.process.equipment.compressor.seal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonParser;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Independent flux checks, rig comparisons and compatibility tests for the optional labyrinth formulations.
 *
 * @author neqsim
 * @version 1.0
 */
class LabyrinthSealFormulationTest extends neqsim.NeqSimTest {
  /**
   * Three-tooth geometry from the Prasad rig, Fig. 2 of https://doi.org/10.3390/app11093937.
   *
   * @return straight-through stator seal
   */
  private static LabyrinthSealGeometry geometry() {
    LabyrinthSealGeometry seal = new LabyrinthSealGeometry();
    seal.setShaftDiameter(356.28, "mm");
    seal.setRadialClearance(0.36, "mm");
    seal.setTipWidth(0.25, "mm");
    seal.setToothHeight(6.0, "mm");
    seal.setToothPitch(6.0, "mm");
    seal.setNumberOfTeeth(3);
    return seal;
  }

  /**
   * Dry gas integration case with real SRK cavity flashes.
   *
   * @return configured calculator
   */
  private static LabyrinthSealFlowCalculator dryGas() {
    SystemInterface gas = new SystemSrkEos(320.0, 5.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    LabyrinthSealFlowCalculator calc = new LabyrinthSealFlowCalculator(gas, geometry());
    calc.setInletPressure(5.0, "bara");
    calc.setInletTemperature(320.0, "K");
    calc.setOutletPressure(4.0, "bara");
    return calc;
  }

  /** Compare the factored implementation with direct powers in Castelli et al. (2023), Eqs. 7 and 11. */
  @Test
  void nozzleInvertsSubsonicFluxAndStopsAtSonicCapacity() {
    for (double k : new double[] {1.05, 1.4, 5.0 / 3.0, 2.0}) {
      double critical = Math.pow(2.0 / (k + 1.0), k / (k - 1.0));
      for (double ratio : new double[] {critical, critical + 0.001, 0.8, 0.99999}) {
        double beta = Math.pow(1.0 / ratio, (k - 1.0) / k) - 1.0;
        double cd = Math.PI / (Math.PI + 2.0 - 5.0 * beta + 2.0 * beta * beta);
        double load = cd * cd * 2.0 * k / (k - 1.0) * (Math.pow(ratio, 2.0 / k) - Math.pow(ratio, (k + 1.0) / k));
        if (ratio == critical) {
          assertTrue(Double.isNaN(NeumannLabyrinthSolver.nozzlePressureRatio(k, load * 1.00001)));
        } else {
          assertEquals(ratio, NeumannLabyrinthSolver.nozzlePressureRatio(k, load), 1.0e-11);
        }
      }
    }
    double cd = Math.PI / (Math.PI + 2.0);
    double limitingLoad = -2.0 * cd * cd * 0.8 * 0.8 * Math.log(0.8);
    assertEquals(0.8, NeumannLabyrinthSolver.nozzlePressureRatio(1.0, limitingLoad), 1.0e-12);
    assertEquals(0.8, NeumannLabyrinthSolver.nozzlePressureRatio(1.0 + 1.0e-13, limitingLoad), 1.0e-12);
    assertThrows(IllegalArgumentException.class, () -> NeumannLabyrinthSolver.nozzlePressureRatio(2.1, 0.1));
  }

  /**
   * Run a constant-temperature ideal-air PH recovery. Using the solver state seam isolates the flux law from EOS and
   * heat capacity differences. Only the inlet pressure and temperature are read from the template.
   *
   * @param seal test article
   * @param inletKPa inlet pressure in kPa absolute
   * @param outletKPa backpressure in kPa absolute
   * @param temperatureK inlet temperature in K
   * @param k ideal gas heat capacity ratio
   * @param nozzle use local nozzle law
   * @return mass flow in kg/s
   */
  private static double airFlow(LabyrinthSealGeometry seal, double inletKPa, double outletKPa, double temperatureK,
      double k, boolean nozzle) {
    SystemInterface template = new SystemSrkEos(temperatureK, inletKPa / 100.0);
    double rt = 287.0 * temperatureK;
    double density = inletKPa * 1000.0 / rt;
    NeumannLabyrinthSolver.IsenthalpicFlash flash = (p, t) -> new double[] {temperatureK, p / rt, k, 1.0};
    NeumannLabyrinthSolver solver = new NeumannLabyrinthSolver(template, density, k, seal, flash, nozzle);
    NeumannLabyrinthSolver.Result result = solver.solve(outletKPa * 1000.0, seal.getClearanceArea() * density * 100.0);
    assertTrue(result.violations.isEmpty(), result.violations.toString());
    return result.massFlow;
  }

  /**
   * Prasad et al. (1997), DOI 10.1115/97-GT-326. Pressure pairs in kPa and measured flows in g/s from Kwon and Ahn
   * (2023), Table 1, https://doi.org/10.5293/kfma.2023.26.5.053. Use the pressures directly because several printed
   * ratios disagree with them. A common assumed temperature cancels after normalizing mass flow per inlet pressure to
   * the final point. Score only the other eleven. This tests shape, not absolute calibration.
   */
  @Test
  void prasadPressureSweep() {
    double[] inlet = {91.386, 94.355, 100.695, 108.793, 118.66, 136.252, 149.563, 163.432, 179.349, 202.155, 218.351,
        228.497};
    double[] outlet = {91.107, 91.293, 92.503, 93.806, 95.761, 98.181, 101.625, 104.976, 110.096, 113.54, 117.449,
        120.428};
    double[] measured = {5.675, 16.526, 27.303, 38.118, 48.392, 64.613, 75.427, 86.414, 98.391, 113.736, 124.596,
        130.575};
    LabyrinthSealGeometry seal = geometry();
    int last = inlet.length - 1;
    for (boolean nozzle : new boolean[] {false, true}) {
      double reference = airFlow(seal, inlet[last], outlet[last], 300.0, 1.4, nozzle);
      double error = 0.0;
      for (int i = 0; i < last; i++) {
        double flow = airFlow(seal, inlet[i], outlet[i], 300.0, 1.4, nozzle);
        // The pressure factors in measured and predicted normalized flow cancel point by point.
        error += Math.abs(flow / reference * measured[last] / measured[i] - 1.0);
      }
      assertEquals(nozzle ? 3.2054 : 6.3933, 100.0 * error / last, 0.002);
    }
  }

  /**
   * Anderson and San Andres (2013), TAMU TRC-SEAL-01-2013, Tables 1, 3 and 6, Figs. 11 and 13. At pressure ratio 3.5
   * the authors quote approximately 65 and 45 g/s. The nozzle helps at ambient and loses at high temperature. Diameter
   * and pitch held fixed. The measured diametral operating gaps are halved exactly once.
   */
  @Test
  void hotClearanceChangesMethodRanking() {
    LabyrinthSealGeometry seal = geometry();
    seal.setShaftDiameter(166.85, "mm");
    seal.setToothPitch(3.5, "mm");
    seal.setTipWidth(0.17, "mm");
    seal.setToothHeight(3.0, "mm");
    seal.setRadialClearance(0.508 / 2.0, "mm");
    double coldBase = 1000.0 * airFlow(seal, 353.5, 101.0, 303.0, 1.4, false);
    double coldNozzle = 1000.0 * airFlow(seal, 353.5, 101.0, 303.0, 1.4, true);
    assertEquals(75.50, coldBase, 0.03);
    assertEquals(66.41, coldNozzle, 0.03);
    assertTrue(Math.abs(coldNozzle - 65.0) < Math.abs(coldBase - 65.0));
    seal.setRadialClearance(0.444 / 2.0, "mm");
    double hotBase = 1000.0 * airFlow(seal, 353.5, 101.0, 573.0, 1.38, false);
    double hotNozzle = 1000.0 * airFlow(seal, 353.5, 101.0, 573.0, 1.38, true);
    assertEquals(47.23, hotBase, 0.03);
    assertEquals(41.36, hotNozzle, 0.03);
    assertTrue(Math.abs(hotBase - 45.0) < Math.abs(hotNozzle - 45.0));
  }

  /** A method switch invalidates the cache, and a critical search must preserve the operating profile. */
  @Test
  void nozzleReusesTheRealGasMarchAndRestoresTheWorkbookLaw() {
    LabyrinthSealFlowCalculator calc = dryGas();
    assertEquals(LabyrinthFlowMethod.KEARTON, calc.getMethod());
    calc.setMethod(LabyrinthFlowMethod.NEUMANN);
    calc.calculate();
    double original = calc.getMassFlowRate("kg/sec");
    calc.setUseIsentropicNozzle(true);
    assertThrows(IllegalStateException.class, calc::isChoked);
    calc.calculate();
    assertTrue(calc.isUsingIsentropicNozzle());
    assertTrue(calc.getMassFlowRate("kg/sec") < original);
    assertEquals(0, calc.getFirstWetTooth());
    double limit = calc.getCriticalBackPressure("bara");
    assertTrue(limit > 0.0 && limit < 4.0);
    assertEquals(4.0, calc.getToothPressures("bara")[3], 1.0e-6);
    assertEquals("ISENTROPIC_NOZZLE",
        JsonParser.parseString(calc.toJson()).getAsJsonObject().get("toothFluxLaw").getAsString());
    double capacity = calc.getCriticalMassFlowRate("kg/sec");
    calc.setOutletPressure(0.7 * limit, "bara");
    calc.calculate();
    assertTrue(calc.isChoked());
    assertEquals(capacity, calc.getMassFlowRate("kg/sec"), 2.0e-7 * capacity);
    assertEquals(limit, calc.getToothPressures("bara")[3], 2.0e-5);
    calc.setOutletPressure(4.0, "bara");
    calc.setUseIsentropicNozzle(false);
    calc.calculate();
    assertEquals(original, calc.getMassFlowRate("kg/sec"), 1.0e-12);
  }

  /** Verify the log sign, coefficient basis and peak plateau independently of inlet density. */
  @Test
  void martinVermesUsesExplicitCoefficientAndHonoursTheGeometryRange() {
    LabyrinthSealFlowCalculator calc = dryGas();
    calc.setMethod(LabyrinthFlowMethod.VERMES);
    calc.calculate();
    double original = calc.getMassFlowRate("kg/sec");
    for (double bad : new double[] {0.0, -0.1, 1.1, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> calc.setMartinVermesFlowCoefficient(bad));
    }
    calc.setMartinVermesFlowCoefficient(0.71);
    calc.calculate();
    assertFalse(calc.isChoked());
    double alpha = 8.52 / ((6.0 - 0.25) / 0.36 + 7.23);
    double factor = 0.71 * Math.sqrt((1.0 - 0.8 * 0.8) / ((3.0 + Math.log(1.25)) * (1.0 - alpha)));
    double scale = geometry().getClearanceArea() * Math.sqrt(5.0e5 * calc.getInletDensity());
    assertEquals(scale * factor, calc.getMassFlowRate("kg/sec"), 1.0e-12);
    double maximum = calc.getCriticalMassFlowRate("kg/sec");
    for (double back : new double[] {1.0, 0.5, 0.1}) {
      calc.setOutletPressure(back, "bara");
      calc.calculate();
      assertTrue(calc.isChoked());
      assertEquals(maximum, calc.getMassFlowRate("kg/sec"), 1.0e-12);
    }
    calc.setOutletPressure(4.0, "bara");
    calc.clearMartinVermesFlowCoefficient();
    calc.calculate();
    assertEquals(original, calc.getMassFlowRate("kg/sec"), 1.0e-12);
    calc.setMartinVermesFlowCoefficient(0.71);
    LabyrinthSealGeometry outside = geometry();
    outside.setNumberOfTeeth(2);
    calc.setGeometry(outside);
    calc.calculate();
    assertFalse(calc.isWithinValidityRange());
    assertTrue(Double.isNaN(calc.getMassFlowRate("kg/sec")));
  }

  /** Distinguish a wet trial or critical search from the accepted operating profile. */
  @Test
  void condensationIsLocalToTheAcceptedMarch() {
    LabyrinthSealFlowCalculator calc = dryGas();
    calc.setMethod(LabyrinthFlowMethod.NEUMANN);
    calc.setUseIsentropicNozzle(true);
    SystemInterface template = new SystemSrkEos(320.0, 5.0);
    // Synthetic boundary at 3.8 bara. The operating case ends above it and the limit is below it.
    NeumannLabyrinthSolver.IsenthalpicFlash flash = (p,
        t) -> new double[] {320.0, p / 100000.0, 1.4, p < 3.8e5 ? 2.0 : 1.0};
    calc.calculate(); // Initialize the inlet first. The inlet TP flash invalidates any previous solver.
    calc.useNeumannSolver(new NeumannLabyrinthSolver(template, 5.0, 1.4, geometry(), flash, true));
    calc.calculate();
    double flow = calc.getMassFlowRate("kg/sec");
    assertTrue(flow > 0.0);
    assertEquals(0, calc.getFirstWetTooth());
    assertTrue(Double.isNaN(calc.getCriticalBackPressure("bara")));
    assertFalse(calc.isWithinValidityRange());
    assertEquals(flow, calc.getMassFlowRate("kg/sec"), 0.0);
    calc.setOutletPressure(3.5, "bara");
    calc.calculate();
    assertTrue(calc.getFirstWetTooth() > 0);
    assertTrue(Double.isNaN(calc.getMassFlowRate("kg/sec")));
    assertFalse(calc.isWithinValidityRange());
    calc.setOutletPressure(4.0, "bara");
    calc.calculate();
    assertEquals(0, calc.getFirstWetTooth());
    assertTrue(calc.isWithinValidityRange());
  }
}

package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests gas permeation into the annulus of lined pipe against analytical limits. All cases are synthetic.
 *
 * @author NeqSim
 * @version 1.0
 */
class LinedPipeAnnulusModelTest {
  private static final double DIAMETER = 0.25;
  private static final double THICKNESS = 0.010;
  private static final double GAP = 20.0e-6;

  /**
   * Creates a methane model.
   *
   * @param temperature temperature in K
   * @param maximumPressure highest pressure in bara
   * @return model without permeation data
   */
  private static LinedPipeAnnulusModel methaneModel(double temperature, double maximumPressure) {
    SystemInterface gas = new SystemSrkEos(temperature, 10.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    return new LinedPipeAnnulusModel(gas, DIAMETER, THICKNESS, GAP, maximumPressure);
  }

  /**
   * Creates an evenly spaced grid.
   *
   * @param start first value
   * @param end last value
   * @param steps number of intervals
   * @return grid
   */
  private static double[] grid(double start, double end, int steps) {
    double[] values = new double[steps + 1];
    for (int i = 0; i <= steps; i++) {
      values[i] = start + (end - start) * i / steps;
    }
    return values;
  }

  @Test
  void fillingWithoutWallStorageFollowsExponentialSolution() {
    double temperature = 300.0;
    LinedPipeAnnulusModel model = methaneModel(temperature, 5.0);
    model.setPermeability(40.0);
    model.setSolubility(1.0e-7);

    double outer = 0.5 * DIAMETER;
    double conductance = 2.0 * Math.PI * 40.0e-9 / Math.log(outer / (outer - THICKNESS));
    double volume = Math.PI * GAP * (DIAMETER + GAP);
    double capacity = volume * 273.15 / (1.01325 * temperature);
    double timeConstant = capacity / conductance;

    double[] time = grid(0.0, timeConstant, 2000);
    double[] annulus = model.calculateAnnulusPressure(time, grid(3.0, 3.0, 2000), 1.0);
    double expected = 3.0 - 2.0 * Math.exp(-1.0);
    assertEquals(expected, annulus[2000], 0.01 * expected);
  }

  @Test
  void slowDepressurisationApproachesClosedFormSolution() {
    LinedPipeAnnulusModel model = methaneModel(330.0, 200.0);
    model.setPermeability(100.0);
    model.setSolubility(0.04);
    double rate = 0.5;
    int steps = 2000;
    double[] bore = grid(200.0, 60.0, steps);
    double[] annulus = model.calculateAnnulusPressure(grid(0.0, 140.0 / rate, steps), bore, 200.0);
    double expected = model.getQuasiSteadyOverpressure(rate, annulus[steps]);
    assertEquals(expected, annulus[steps] - bore[steps], 0.005 * expected);
    assertTrue(model.getWallGasInventory(200.0) > 5.0 * model.getAnnulusGasInventory(200.0),
        "this case must exercise storage in the liner wall");
  }

  @Test
  void maximumRateIsTheLimitOfTheTransientSolution() {
    LinedPipeAnnulusModel model = methaneModel(330.0, 200.0);
    model.setPermeability(100.0);
    model.setSolubility(0.04);
    double limit = 4.0;
    double rate = model.getMaximumDepressurizationRate(200.0, 2.0, limit);
    assertEquals(limit, largestOverpressure(model, rate, 4000), 0.01 * limit);
    assertTrue(largestOverpressure(model, 1.05 * rate, 4000) > limit);
    assertEquals(200.0 - 2.0, largestOverpressure(model, 1.0e6 * rate, 4000), 1.0,
        "nearly all gas stays behind the liner in a sudden pressure loss");
    assertThrows(IllegalArgumentException.class, () -> model.getMaximumDepressurizationRate(200.0, 198.0, limit));
  }

  /**
   * Largest overpressure of a depressurisation from 200 to 2 bara.
   *
   * @param model model
   * @param rate rate in bar/day
   * @param steps number of time steps
   * @return largest annulus minus bore pressure in bar
   */
  private static double largestOverpressure(LinedPipeAnnulusModel model, double rate, int steps) {
    double[] bore = grid(200.0, 2.0, steps);
    double[] annulus = model.calculateAnnulusPressure(grid(0.0, 198.0 / rate, steps), bore, 200.0);
    double largest = 0.0;
    for (int i = 0; i <= steps; i++) {
      largest = Math.max(largest, annulus[i] - bore[i]);
    }
    return largest;
  }

  @Test
  void annulusGasUsesTheEquationOfStateAndLeavesTheFluidUnchanged() {
    SystemInterface gas = new SystemSrkEos(300.0, 10.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    LinedPipeAnnulusModel model = new LinedPipeAnnulusModel(gas, DIAMETER, THICKNESS, GAP, 200.0);
    double volume = Math.PI * GAP * (DIAMETER + GAP);
    double ideal = volume * 150.0 / 1.01325 * 273.15 / 300.0;
    assertEquals(volume / 1.01325 * 273.15 / 300.0, model.getAnnulusGasInventory(1.0), 0.005 * volume);
    double factor = ideal / model.getAnnulusGasInventory(150.0);
    assertTrue(factor > 0.80 && factor < 0.90, "methane at 150 bara and 300 K has Z near 0.85, was " + factor);
    assertEquals(10.0, gas.getPressure(), 0.0);
  }

  @Test
  void collapsePressuresMatchHandCalculation() {
    LinedPipeAnnulusModel model = methaneModel(300.0, 50.0);
    assertEquals(10.006, model.getSupportedCollapsePressure(1000.0, 0.4), 0.01);
    assertEquals(1.7223, model.getUnsupportedCollapsePressure(1000.0, 0.4), 0.001);
  }

  @Test
  void invalidOrMissingInputIsRejected() {
    LinedPipeAnnulusModel model = methaneModel(300.0, 50.0);
    assertThrows(IllegalStateException.class, () -> model.getMaximumDepressurizationRate(50.0, 1.0, 2.0));
    model.setPermeability(40.0);
    model.setSolubility(0.04);
    assertThrows(IllegalArgumentException.class, () -> model.setPermeability(-1.0));
    assertThrows(IllegalArgumentException.class, () -> model.getSupportedCollapsePressure(1000.0, 0.5));
    assertThrows(IllegalArgumentException.class,
        () -> model.calculateAnnulusPressure(new double[] {0.0, 0.0}, new double[] {10.0, 10.0}, 10.0));
    assertThrows(IllegalArgumentException.class,
        () -> model.calculateAnnulusPressure(new double[] {0.0, 1.0}, new double[] {10.0, 60.0}, 10.0));
  }

  @Test
  void documentationExample() {
    SystemInterface gas = new SystemSrkEos(273.15 + 40.0, 150.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");

    LinedPipeAnnulusModel model = new LinedPipeAnnulusModel(gas, 0.25, 0.010, 20.0e-6, 150.0);
    model.setPermeability(40.0, 296.15, 40000.0);
    model.setSolubility(0.035);

    double[] days = new double[401];
    double[] bore = new double[401];
    for (int i = 0; i <= 400; i++) {
      days[i] = 0.5 * i;
      bore[i] = 150.0;
    }
    double[] annulus = model.calculateAnnulusPressure(days, bore, 1.0);

    double allowable = model.getSupportedCollapsePressure(600.0, 0.45) / 1.33;
    double rate = model.getMaximumDepressurizationRate(150.0, 2.0, allowable);

    assertEquals(150.0, annulus[400], 1.0);
    assertTrue(rate > 0.05 && rate < 5.0, "rate was " + rate);
  }
}

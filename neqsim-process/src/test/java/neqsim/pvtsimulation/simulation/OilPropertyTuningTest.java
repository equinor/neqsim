package neqsim.pvtsimulation.simulation;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.Component;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests that laboratory data change the model in {@link ViscositySim}, {@link DensitySim} and
 * {@link ViscosityWaxOilSim}, and that data that cannot be used are refused.
 *
 * @author NeqSim
 * @version 1.0
 */
class OilPropertyTuningTest {
  private static final double[] TEMPERATURES = {313.15, 313.15, 313.15, 313.15};
  private static final double[] PRESSURES = {50.0, 100.0, 200.0, 300.0};

  /**
   * Fills a fluid with the invented oil of EvenSol/NeqSim-Colab#1121.
   *
   * @param fluid empty fluid
   * @param mixingRule mixing rule number
   * @return the same fluid
   */
  private static SystemInterface fillOil(SystemInterface fluid, int mixingRule) {
    fluid.addComponent("methane", 0.30);
    fluid.addComponent("propane", 0.10);
    fluid.addComponent("n-heptane", 0.25);
    fluid.addComponent("n-decane", 0.35);
    fluid.setMixingRule(mixingRule);
    return fluid;
  }

  /**
   * Creates the invented oil with SRK.
   *
   * @return fluid at 313.15 K and 50 bara
   */
  private static SystemInterface srkOil() {
    return fillOil(new SystemSrkEos(313.15, 50.0), 2);
  }

  /**
   * Creates a waxy oil that has wax at the lowest temperatures of the wax test.
   *
   * @return characterized oil with a wax phase
   */
  private static SystemInterface waxyOil() {
    SystemInterface fluid = new SystemSrkEos(298.0, 10.0);
    fluid.addTBPfraction("C19", 10.13, 270.0 / 1000.0, 0.814);
    fluid.addPlusFraction("C20", 10.62, 330.0 / 1000.0, 0.83);
    fluid.getCharacterization().characterisePlusFraction();
    fluid.getWaxModel().addTBPWax();
    fluid.createDatabase(true);
    fluid.setMixingRule(2);
    fluid.addSolidComplexPhase("wax");
    fluid.setMultiphaseWaxCheck(true);
    fluid.setMultiPhaseCheck(true);
    fluid.init(0);
    fluid.init(1);
    return fluid;
  }

  /**
   * Creates a viscosity simulation at the four test points.
   *
   * @param fluid fluid to simulate
   * @return simulation that has been calculated once
   */
  private static ViscositySim viscositySim(SystemInterface fluid) {
    ViscositySim sim = new ViscositySim(fluid);
    sim.setTemperaturesAndPressures(TEMPERATURES, PRESSURES);
    sim.runCalc();
    return sim;
  }

  /**
   * Creates a density simulation at the four test points.
   *
   * @param fluid fluid to simulate
   * @return simulation that has been calculated once
   */
  private static DensitySim densitySim(SystemInterface fluid) {
    DensitySim sim = new DensitySim(fluid);
    sim.setTemperaturesAndPressures(TEMPERATURES, PRESSURES);
    sim.runCalc();
    return sim;
  }

  /**
   * Creates the invented oil with one viscosity model in both phase slots.
   *
   * @param model name of the viscosity model
   * @return fluid that is flashed where it has gas and oil
   */
  private static SystemInterface srkOilWithViscosityModel(String model) {
    SystemInterface fluid = srkOil();
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initPhysicalProperties();
    selectOilViscosityModel(fluid, model);
    return fluid;
  }

  /**
   * Selects the viscosity model of the oil in every phase slot, because the oil can move to another slot.
   *
   * @param fluid fluid to change
   * @param model name of the viscosity model
   */
  private static void selectOilViscosityModel(SystemInterface fluid, String model) {
    for (PhaseInterface slot : fluid.getPhases()) {
      if (slot != null) {
        PhaseType type = slot.getType();
        slot.setType(PhaseType.OIL);
        slot.getPhysicalProperties().setViscosityModel(model);
        slot.setType(type);
      }
    }
  }

  /**
   * Multiplies all values by one factor.
   *
   * @param values values to scale
   * @param factor multiplier
   * @return new array
   */
  private static double[] scale(double[] values, double factor) {
    return Arrays.stream(values).map(value -> value * factor).toArray();
  }

  /** The default viscosity model reaches data that are 1.5 times its own values, which did nothing before. */
  @Test
  void testViscosityTuningReachesTheData() {
    ViscositySim sim = viscositySim(srkOil());
    double[] laboratory = scale(sim.getOilViscosity(), 1.5);
    sim.setExperimentalData(new double[][] {laboratory});
    sim.runTuning();

    PvtTuningResult result = sim.getTuningResult();
    assertEquals(1.0 / 3.0, result.deviationBefore(), 1.0e-9);
    assertTrue(result.deviationAfter() < 0.02, result.toString());
    assertTrue(result.isImproved());
    assertFalse(result.atBound());
    for (int i = 0; i < laboratory.length; i++) {
      assertEquals(laboratory[i], sim.getOilViscosity()[i], 0.03 * laboratory[i]);
    }
  }

  /** The example in docs/pvtsimulation/pvt_lab_tests.md. */
  @Test
  void testDocumentedExample() {
    SystemInterface fluid = srkOil();
    double[] temperaturesK = TEMPERATURES;
    double[] pressuresBara = PRESSURES;
    double[] measuredOilViscosity = {5.49e-4, 4.64e-4, 5.32e-4, 5.92e-4};

    ViscositySim sim = new ViscositySim(fluid);
    sim.setTemperaturesAndPressures(temperaturesK, pressuresBara);
    sim.setExperimentalData(new double[][] {measuredOilViscosity});
    sim.runTuning();

    PvtTuningResult result = sim.getTuningResult();
    double before = result.deviationBefore(); // root mean square relative deviation, as a fraction
    double after = result.deviationAfter();
    assertEquals(0.333, before, 0.01);
    assertTrue(after < 0.02);
  }

  /** The fitted viscosity stays in the fluid and in its clones, and the other phases keep their viscosity. */
  @Test
  void testTunedViscosityFollowsTheFluid() {
    SystemInterface fluid = srkOil();
    ViscositySim sim = viscositySim(fluid);
    double gasViscosityBefore = sim.getGasViscosity()[0];
    assertTrue(sim.getGasPhaseAvailable()[0]);
    sim.setExperimentalData(new double[][] {scale(sim.getOilViscosity(), 1.5)});
    sim.runTuning();
    assertEquals(gasViscosityBefore, sim.getGasViscosity()[0], 1.0e-12 * gasViscosityBefore);

    SystemInterface copy = fluid.clone();
    copy.setTemperature(TEMPERATURES[1]);
    copy.setPressure(PRESSURES[1]);
    new ThermodynamicOperations(copy).TPflash();
    copy.initPhysicalProperties();
    double tuned = sim.getOilViscosity()[1];
    assertEquals(tuned, copy.getPhase("oil").getPhysicalProperties().getViscosity(), 1.0e-9 * tuned);

    // Another fluid must not be affected.
    assertEquals(tuned / 1.5, viscositySim(srkOil()).getOilViscosity()[1], 0.03 * tuned);
  }

  /** Scatter in the data is averaged, and a second tuning to the same data finds the same answer. */
  @Test
  void testScatteredDataAndRepeatedTuning() {
    ViscositySim sim = viscositySim(srkOil());
    double[] laboratory = sim.getOilViscosity().clone();
    double[] scatter = {1.25, 1.15, 1.25, 1.15};
    for (int i = 0; i < laboratory.length; i++) {
      laboratory[i] *= scatter[i];
    }
    sim.setExperimentalData(new double[][] {laboratory});
    sim.runTuning();
    PvtTuningResult first = sim.getTuningResult();
    assertEquals(0.0417, first.deviationAfter(), 0.005);

    sim.runTuning();
    PvtTuningResult second = sim.getTuningResult();
    assertEquals(first.fittedValue(), second.initialValue(), 1.0e-12);
    assertEquals(first.fittedValue(), second.fittedValue(), 1.0e-5);
    assertEquals(first.deviationAfter(), second.deviationAfter(), 1.0e-8);
  }

  /** Data that equal the model leave it as it is. */
  @Test
  void testDataEqualToTheModelKeepIt() {
    ViscositySim sim = viscositySim(srkOil());
    double[] original = sim.getOilViscosity().clone();
    sim.setExperimentalData(new double[][] {original.clone()});
    sim.runTuning();
    assertEquals(0.0, sim.getTuningResult().deviationAfter(), 1.0e-9);
    assertArrayEquals(original, sim.getOilViscosity(), 1.0e-9 * original[0]);
  }

  /** The LBC model is fitted with a multiplier of its coefficients. */
  @Test
  void testViscosityTuningWithLbc() {
    ViscositySim sim = viscositySim(srkOilWithViscosityModel("LBC"));
    sim.setExperimentalData(new double[][] {scale(sim.getOilViscosity(), 1.5)});
    sim.runTuning();
    PvtTuningResult result = sim.getTuningResult();
    assertTrue(result.parameterName().contains("LBC"));
    assertTrue(result.fittedValue() > 1.0);
    assertTrue(result.deviationAfter() < 0.05, result.toString());
  }

  /** A viscosity model without a parameter of its own is refused by name. */
  @Test
  void testUnsupportedViscosityModelIsRefused() {
    ViscositySim sim = viscositySim(srkOilWithViscosityModel("friction theory"));
    sim.setExperimentalData(new double[][] {scale(sim.getOilViscosity(), 1.5)});
    UnsupportedOperationException error = assertThrows(UnsupportedOperationException.class, sim::runTuning);
    assertTrue(error.getMessage().contains("FrictionTheoryViscosityMethod"));
    assertNull(sim.getTuningResult());
  }

  /** A model that is selected only for the phases of one state gives two models over the pressure range. */
  @Test
  void testMixedViscosityModelsAreRefused() {
    SystemInterface fluid = srkOil();
    viscositySim(fluid);
    assertEquals(1, fluid.getNumberOfPhases());
    fluid.getPhase("oil").getPhysicalProperties().setViscosityModel("LBC");
    ViscositySim sim = viscositySim(fluid);
    sim.setExperimentalData(new double[][] {scale(sim.getOilViscosity(), 1.5)});
    IllegalStateException error = assertThrows(IllegalStateException.class, sim::runTuning);
    assertTrue(error.getMessage().contains("different property models"), error.getMessage());
  }

  /** The density moves to data above and below the model, for SRK, PR and CPA. */
  @Test
  void testDensityTuningReachesTheData() {
    SystemInterface[] fluids = {srkOil(), fillOil(new SystemPrEos(313.15, 50.0), 2),
        fillOil(new SystemSrkCPAstatoil(313.15, 50.0), 10)};
    for (SystemInterface fluid : fluids) {
      for (double factor : new double[] {0.95, 1.05, 1.5}) {
        DensitySim sim = densitySim(fluid.clone());
        double[] laboratory = scale(sim.getOilDensity(), factor);
        sim.setExperimentalData(new double[][] {laboratory});
        sim.runTuning();
        PvtTuningResult result = sim.getTuningResult();
        String message = fluid.getModelName() + " x " + factor + ": " + result;
        assertEquals(Math.abs(1.0 / factor - 1.0), result.deviationBefore(), 1.0e-9, message);
        assertTrue(result.deviationAfter() < 0.1 * result.deviationBefore(), message);
      }
    }
  }

  /** The volume shift changes the density, but not the amount or composition of the phases. */
  @Test
  void testDensityTuningKeepsThePhaseEquilibrium() {
    SystemInterface fluid = srkOil();
    SystemInterface reference = fluid.clone();
    DensitySim sim = densitySim(fluid);
    sim.setExperimentalData(new double[][] {scale(sim.getOilDensity(), 1.05)});
    sim.runTuning();
    for (SystemInterface system : new SystemInterface[] {fluid, reference}) {
      system.setPressure(PRESSURES[0]);
      new ThermodynamicOperations(system).TPflash();
    }
    assertEquals(reference.getBeta(), fluid.getBeta(), 1.0e-9);
    assertEquals(reference.getPhase("oil").getComponent("methane").getx(),
        fluid.getPhase("oil").getComponent("methane").getx(), 1.0e-9);
  }

  /** Tuning to oil data leaves the water density alone. Only the little dissolved gas adds about 0.1 kg/m3. */
  @Test
  void testDensityTuningKeepsTheWaterDensity() {
    SystemInterface fluid = new SystemSrkCPAstatoil(313.15, 50.0);
    fluid.addComponent("methane", 0.2);
    fluid.addComponent("n-heptane", 0.3);
    fluid.addComponent("n-decane", 0.3);
    fluid.addComponent("water", 0.5);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    DensitySim sim = densitySim(fluid);
    double waterDensity = sim.getAqueousDensity()[0];
    assertTrue(waterDensity > 900.0);
    sim.setExperimentalData(new double[][] {scale(sim.getOilDensity(), 1.05)});
    sim.runTuning();
    assertTrue(sim.getTuningResult().deviationAfter() < 0.005);
    assertEquals(waterDensity, sim.getAqueousDensity()[0], 0.2);
  }

  /** A target outside the allowed range is reported as stopped at the limit, with the remaining deviation. */
  @Test
  void testTargetOutOfReachStopsAtTheLimit() {
    ViscositySim sim = viscositySim(srkOil());
    sim.setExperimentalData(new double[][] {scale(sim.getOilViscosity(), 1000.0)});
    sim.runTuning();
    PvtTuningResult result = sim.getTuningResult();
    assertTrue(result.atBound(), result.toString());
    assertTrue(result.deviationAfter() > 0.9);
  }

  /** Oil so cold that the model uses a formula without the fitted parameter is refused, and the fluid is unchanged. */
  @Test
  void testModelWithoutSensitivityIsRefused() {
    SystemInterface fluid = new SystemSrkEos(280.0, 5.0);
    fluid.addTBPfraction("C30", 1.0, 0.420, 0.90);
    fluid.addTBPfraction("C50", 1.0, 0.700, 0.95);
    fluid.setMixingRule(2);
    ViscositySim sim = new ViscositySim(fluid);
    sim.setTemperaturesAndPressures(new double[] {280.0}, new double[] {5.0});
    sim.runCalc();
    double original = sim.getOilViscosity()[0];
    sim.setExperimentalData(new double[][] {{1.5 * original}});
    IllegalStateException error = assertThrows(IllegalStateException.class, sim::runTuning);
    assertTrue(error.getMessage().contains("heavy-oil formula"), error.getMessage());
    sim.runCalc();
    assertEquals(original, sim.getOilViscosity()[0], 0.0);
  }

  /** Missing, misshaped and impossible laboratory data are refused instead of ignored. */
  @Test
  void testBadLaboratoryDataAreRefused() {
    ViscositySim viscosity = viscositySim(srkOil());
    DensitySim density = densitySim(srkOil());
    double[][][] badData = {null, {}, {null}, {{1.0e-4, 1.0e-4}}, {{1.0e-4}, {1.0e-4}, {1.0e-4}, {1.0e-4}},
        {{1.0e-4, Double.NaN, 1.0e-4, 1.0e-4}}, {{1.0e-4, 0.0, 1.0e-4, 1.0e-4}}, {{1.0e-4, -1.0, 1.0e-4, 1.0e-4}}};
    for (double[][] data : badData) {
      viscosity.setExperimentalData(data);
      assertThrows(IllegalArgumentException.class, viscosity::runTuning);
      density.setExperimentalData(data);
      assertThrows(IllegalArgumentException.class, density::runTuning);
    }
    ViscositySim withoutData = viscositySim(srkOil());
    assertThrows(IllegalArgumentException.class, withoutData::runTuning);
  }

  /** The point grid is required and must contain at least one point. */
  @Test
  void testAbsentAndEmptyPointGridsAreRejected() {
    DensitySim density = new DensitySim(srkOil());
    density.setTemperaturesAndPressures(TEMPERATURES, null);
    density.setExperimentalData(new double[][] {{650.0}});
    IllegalArgumentException absent = assertThrows(IllegalArgumentException.class, density::runTuning);
    assertTrue(absent.getMessage().contains("temperature and pressure point"));

    ViscositySim viscosity = new ViscositySim(srkOil());
    viscosity.setTemperaturesAndPressures(new double[0], new double[0]);
    viscosity.setExperimentalData(new double[][] {new double[0]});
    IllegalArgumentException empty = assertThrows(IllegalArgumentException.class, viscosity::runTuning);
    assertTrue(empty.getMessage().contains("temperature and pressure point"));
  }

  /** A post-fit replay failure restores both automatic and explicitly configured per-slot shifts. */
  @Test
  void testDensityReplayFailureRestoresPriorShifts() {
    SystemInterface fluid = srkOil();
    DensitySim density = new DensitySim(fluid) {
      private int evaluations;

      @Override
      public void runCalc() {
        super.runCalc();
        if (++evaluations == 3) {
          throw new IllegalStateException("injected post-fit replay failure");
        }
      }
    };
    density.setTemperaturesAndPressures(TEMPERATURES, PRESSURES);
    density.runCalc();
    Component decane = (Component) fluid.getPhase("oil").getComponent("n-decane");
    Component propane = (Component) fluid.getPhase("oil").getComponent("propane");
    double oldDecane = decane.getVolumeCorrection();
    double oldPropane = propane.getVolumeCorrection() + 0.2;
    propane.setVolumeCorrection(oldPropane);
    density.setExperimentalData(new double[][] {scale(density.getOilDensity(), 1.05)});

    IllegalStateException error = assertThrows(IllegalStateException.class, density::runTuning);
    assertEquals("injected post-fit replay failure", error.getMessage());
    assertNull(density.getTuningResult());
    assertEquals(oldDecane, decane.getVolumeCorrection(), 0.0);
    assertTrue(decane.getExplicitVolumeCorrection().isEmpty());
    assertEquals(oldPropane, propane.getExplicitVolumeCorrection().orElseThrow(), 0.0);
  }

  /** A no-improvement density fit preserves the equation-of-state default. */
  @Test
  void testUnchangedDensityFitDoesNotSetAnExplicitShift() {
    DensitySim density = densitySim(srkOil());
    density.setExperimentalData(new double[][] {density.getOilDensity().clone()});
    density.runTuning();
    Component decane = (Component) density.getThermoSystem().getPhase("oil").getComponent("n-decane");
    assertTrue(decane.getExplicitVolumeCorrection().isEmpty());
    assertEquals(0.0, density.getTuningResult().deviationAfter(), 1.0e-12);
  }

  /** A laboratory point where the model has no oil is named in the message. */
  @Test
  void testPointWithoutOilIsRefused() {
    SystemInterface gas = new SystemSrkEos(313.15, 50.0);
    gas.addComponent("methane", 0.95);
    gas.addComponent("ethane", 0.05);
    gas.setMixingRule(2);
    ViscositySim sim = viscositySim(gas);
    sim.setExperimentalData(new double[][] {{1.0e-4, 1.0e-4, 1.0e-4, 1.0e-4}});
    IllegalStateException error = assertThrows(IllegalStateException.class, sim::runTuning);
    assertTrue(error.getMessage().contains("no oil phase at 313.15 K and 50.0 bara"), error.getMessage());
  }

  /** The waxy oil is fitted to the oil viscosity without wax, and to the dispersion viscosity with wax. */
  @Test
  void testWaxOilTuning() {
    SystemInterface fluid = waxyOil();
    selectOilViscosityModel(fluid, "PFCT");
    ViscosityWaxOilSim sim = new ViscosityWaxOilSim(fluid);
    sim.setTemperaturesAndPressures(new double[] {360.15, 350.15, 288.15, 283.15}, new double[] {5.0, 5.0, 5.0, 5.0});
    sim.setShareRate(new double[] {0.0, 0.0, 100.0, 100.0});
    sim.runCalc();
    assertEquals(0.0, sim.getWaxFraction()[0], 0.0);
    assertTrue(sim.getWaxFraction()[3] > 0.0);
    double[] laboratory = {1.2 * sim.getOilViscosity()[0], 1.2 * sim.getOilViscosity()[1],
        1.2 * sim.getOilwaxDispersionViscosity()[2], 1.2 * sim.getOilwaxDispersionViscosity()[3]};
    sim.setExperimentalData(new double[][] {laboratory});
    sim.runTuning();
    PvtTuningResult result = sim.getTuningResult();
    assertEquals(1.0 / 6.0, result.deviationBefore(), 1.0e-9);
    assertTrue(result.deviationAfter() < 0.5 * result.deviationBefore(), result.toString());

    // Without a shear rate the dispersion viscosity is not defined, which gave an index error before.
    sim.setShareRate(new double[] {0.0, 0.0, 0.0, 0.0});
    IllegalStateException error = assertThrows(IllegalStateException.class, sim::runTuning);
    assertTrue(error.getMessage().contains("shear rate"), error.getMessage());
  }

  /** An oil without wax needs no shear rate. This case threw an IndexOutOfBoundsException before. */
  @Test
  void testWaxOilTuningWithoutWaxNeedsNoShearRate() {
    ViscosityWaxOilSim sim = new ViscosityWaxOilSim(srkOil());
    sim.setTemperaturesAndPressures(TEMPERATURES, PRESSURES);
    sim.runCalc();
    sim.setExperimentalData(new double[][] {scale(sim.getOilViscosity(), 1.5)});
    sim.runTuning();
    assertTrue(sim.getTuningResult().deviationAfter() < 0.02);
  }
}

package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import neqsim.process.equipment.pipeline.TubingPerformance.CorrelationType;
import neqsim.process.equipment.pipeline.TubingPerformance.TemperatureModel;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.fielddevelopment.wellplanning.WellboreThermalModel;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Regression tests of the temperature models of the pipeline-package {@link TubingPerformance}.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class TubingPerformanceTemperatureTest {
  private static final double SURFACE_C = 10.0;
  private static final double BOTTOMHOLE_C = 100.0;
  private static final double GRADIENT = 0.03;
  private static final double LENGTH = 3000.0;

  /**
   * Creates a 90/10 methane/ethane stream at 100 °C and 300 bara.
   *
   * @param massRate mass rate in kg/s
   * @return stream after a run
   */
  private static Stream gasStream(double massRate) {
    SystemInterface gas = new SystemSrkEos(373.15, 300.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    return run(gas, massRate);
  }

  /**
   * Creates a two-phase stream at 100 °C and 300 bara for the correlations that need both phases.
   *
   * @param massRate mass rate in kg/s
   * @return stream after a run
   */
  private static Stream twoPhaseStream(double massRate) {
    SystemInterface fluid = new SystemSrkEos(373.15, 300.0);
    fluid.addComponent("methane", 0.6);
    fluid.addComponent("propane", 0.1);
    fluid.addComponent("n-heptane", 0.2);
    fluid.addComponent("nC10", 0.1);
    fluid.setMixingRule("classic");
    return run(fluid, massRate);
  }

  /**
   * Runs a fluid as a stream at bottomhole conditions.
   *
   * @param fluid fluid with a mixing rule
   * @param massRate mass rate in kg/s
   * @return stream after a run
   */
  private static Stream run(SystemInterface fluid, double massRate) {
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(massRate, "kg/sec");
    stream.setTemperature(BOTTOMHOLE_C, "C");
    stream.setPressure(300.0, "bara");
    stream.run();
    return stream;
  }

  /**
   * Creates a vertical 3000 m, 0.1 m ID Gray tubing with ten segments.
   *
   * @param inlet inlet stream
   * @param model temperature model
   * @return tubing, not run
   */
  private static TubingPerformance tubing(Stream inlet, TemperatureModel model) {
    TubingPerformance tubing = new TubingPerformance("tubing", inlet);
    configure(tubing, model);
    return tubing;
  }

  /**
   * Applies the common geometry and temperature input.
   *
   * @param tubing tubing to configure
   * @param model temperature model
   */
  private static void configure(TubingPerformance tubing, TemperatureModel model) {
    tubing.setLength(LENGTH);
    tubing.setDiameter(0.1);
    tubing.setCorrelationType(CorrelationType.GRAY);
    tubing.setTemperatureModel(model);
    tubing.setSurfaceTemperature(SURFACE_C);
    tubing.setBottomholeTemperature(BOTTOMHOLE_C);
    tubing.setGeothermalGradient(GRADIENT);
    tubing.setNumberOfSegments(10);
  }

  /**
   * Runs a tubing and returns its outlet temperature.
   *
   * @param tubing tubing to run
   * @return outlet temperature in °C
   */
  private static double outletTemperature(TubingPerformance tubing) {
    tubing.run();
    return tubing.getOutletStream().getTemperature("C");
  }

  /**
   * At low rate the fluid leaves at the surface formation temperature, not at the bottomhole formation temperature.
   *
   * @param model temperature model with formation heat exchange
   */
  @ParameterizedTest
  @EnumSource(value = TemperatureModel.class, names = {"RAMEY", "HASAN_KABIR"})
  void lowRateApproachesSurfaceFormationTemperature(TemperatureModel model) {
    assertEquals(SURFACE_C, outletTemperature(tubing(gasStream(0.005), model)), 0.3);
  }

  /** At high rate the RAMEY fluid keeps the bottomhole temperature. */
  @Test
  void highRateApproachesBottomholeTemperature() {
    double outlet = outletTemperature(tubing(gasStream(500.0), TemperatureModel.RAMEY));
    assertEquals(BOTTOMHOLE_C, outlet, 0.5);
    assertTrue(outlet < BOTTOMHOLE_C);
  }

  /** The wellhead warms monotonically with rate. */
  @Test
  void wellheadWarmsWithRate() {
    double previous = SURFACE_C;
    for (double rate : new double[] {0.05, 0.5, 2.0, 5.0, 20.0, 50.0}) {
      double outlet = outletTemperature(tubing(gasStream(rate), TemperatureModel.RAMEY));
      assertTrue(outlet > previous + 0.5, "outlet " + outlet + " at " + rate + " kg/s, previous " + previous);
      previous = outlet;
    }
    assertTrue(previous < BOTTOMHOLE_C);
  }

  /**
   * The outlet equals the independent closed-form model, for a fluid hotter than the formation and any segmentation.
   */
  @Test
  void rameyMatchesClosedFormModel() {
    Stream inlet = gasStream(5.0);
    SystemInterface fluid = inlet.getThermoSystem().clone();
    fluid.initThermoProperties();
    WellboreThermalModel reference = new WellboreThermalModel().setSurfaceTemperatureC(5.0)
        .setGeothermalGradient(GRADIENT).setTotalDepth(LENGTH).setMassFlowRate(5.0)
        .setFluidHeatCapacity(fluid.getCp("J/kgK")).setOverallHeatTransferCoefficient(18.0).setTubingRadii(0.05, 0.05)
        .setWellboreRadius(0.15).setFormationProperties(2.1, 1.0e-6).setFlowingTimeDays(100.0)
        .setInletTemperatureC(BOTTOMHOLE_C);
    for (int segments : new int[] {1, 10, 40}) {
      TubingPerformance tubing = tubing(inlet, TemperatureModel.RAMEY);
      tubing.setSurfaceTemperature(5.0);
      tubing.setOverallHeatTransferCoefficient(18.0);
      tubing.setFormationThermalConductivity(2.1);
      tubing.setProductionTime(100.0);
      tubing.setNumberOfSegments(segments);
      assertEquals(reference.temperatureAt(0.0) - 273.15, outletTemperature(tubing), 1.0e-6);
    }
  }

  /** Heat transfer coefficient and production time change the RAMEY outlet temperature in the physical direction. */
  @Test
  void rameyUsesHeatTransferCoefficientAndProductionTime() {
    Stream inlet = gasStream(5.0);
    double base = outletTemperature(tubing(inlet, TemperatureModel.RAMEY));

    TubingPerformance insulated = tubing(inlet, TemperatureModel.RAMEY);
    insulated.setOverallHeatTransferCoefficient(2.0);
    assertTrue(outletTemperature(insulated) > base + 1.0);

    TubingPerformance adiabatic = tubing(inlet, TemperatureModel.RAMEY);
    adiabatic.setOverallHeatTransferCoefficient(0.0);
    assertEquals(BOTTOMHOLE_C, outletTemperature(adiabatic), 1.0e-6);

    TubingPerformance newWell = tubing(inlet, TemperatureModel.RAMEY);
    newWell.setProductionTime(1.0);
    assertTrue(outletTemperature(newWell) < base - 1.0);
  }

  /** Without heat loss the HASAN_KABIR model conserves enthalpy plus potential energy. */
  @Test
  void insulatedHasanKabirConservesEnergy() {
    Stream inlet = gasStream(5.0);
    TubingPerformance tubing = tubing(inlet, TemperatureModel.HASAN_KABIR);
    tubing.setOverallHeatTransferCoefficient(0.0);
    tubing.setNumberOfSegments(100);
    double outlet = outletTemperature(tubing);
    SystemInterface in = inlet.getThermoSystem().clone();
    in.initThermoProperties();
    SystemInterface out = tubing.getOutletStream().getThermoSystem().clone();
    out.initThermoProperties();
    double residual = out.getEnthalpy("J/kg") - in.getEnthalpy("J/kg") + 9.80665 * LENGTH;
    assertTrue(outlet < BOTTOMHOLE_C - 10.0, "gas cools adiabatically, outlet " + outlet);
    assertEquals(0.0, residual / out.getCp("J/kgK"), 0.3, "energy balance error in K");
  }

  /**
   * Every correlation uses the temperature profile, so cooling the tubing changes the pressure drop.
   *
   * @param correlation pressure drop correlation
   */
  @ParameterizedTest
  @EnumSource(CorrelationType.class)
  void allCorrelationsUseTemperatureProfile(CorrelationType correlation) {
    Stream inlet = twoPhaseStream(5.0);
    TubingPerformance isothermal = tubing(inlet, TemperatureModel.ISOTHERMAL);
    isothermal.setCorrelationType(correlation);
    isothermal.run();
    for (TemperatureModel model : new TemperatureModel[] {TemperatureModel.LINEAR_GRADIENT, TemperatureModel.RAMEY,
        TemperatureModel.HASAN_KABIR}) {
      TubingPerformance cooled = tubing(inlet, model);
      cooled.setCorrelationType(correlation);
      cooled.run();
      assertTrue(Math.abs(cooled.getPressureDrop() - isothermal.getPressureDrop()) > 0.5,
          correlation + " with " + model + " ignores temperature");
    }
  }

  /** A survey gives the same profile as the plain geometry, also when a uniform section is split. */
  @Test
  void surveyMatchesPlainTubing() {
    Stream inlet = gasStream(5.0);
    for (TemperatureModel model : TemperatureModel.values()) {
      TubingPerformance plain = tubing(inlet, model);
      double plainTemperature = outletTemperature(plain);
      TubingPerformance survey = tubing(inlet, model);
      survey.setSurvey(new double[] {0.0, 1200.0, LENGTH}, new double[] {0.0, 1200.0, LENGTH}, 0.1);
      assertEquals(plainTemperature, outletTemperature(survey), 1.0e-6, model.toString());
      assertEquals(plain.getPressureDrop(), survey.getPressureDrop(), 1.0e-6, model.toString());
    }
  }

  /** The formation temperature follows true vertical depth in a deviated well, not measured depth. */
  @Test
  void deviatedWellUsesTrueVerticalDepth() {
    Stream inlet = gasStream(0.005);
    TubingPerformance survey = tubing(inlet, TemperatureModel.RAMEY);
    survey.setSurvey(new double[] {100.0, 1100.0, 4100.0}, new double[] {100.0, 1100.0, 3100.0}, 0.1);
    assertEquals(SURFACE_C, outletTemperature(survey), 0.3);

    // A horizontal section has no geothermal gradient, so the fluid relaxes fully to the formation temperature.
    TubingPerformance horizontal = tubing(inlet, TemperatureModel.RAMEY);
    horizontal.setInclination(0.0);
    assertEquals(SURFACE_C, outletTemperature(horizontal), 1.0e-3);
  }

  /** The relaxation distance follows the rate of the solved fluid, with or without an inlet stream. */
  @Test
  void inletPressureSolveUsesTheRateOfTheFluid() {
    TubingPerformance noStream = new TubingPerformance("no stream");
    configure(noStream, TemperatureModel.RAMEY);
    TubingPerformance otherRate = tubing(gasStream(50.0), TemperatureModel.RAMEY);
    SystemInterface fluid = gasStream(5.0).getThermoSystem();
    double expected = noStream.calculateInletPressureForOutlet(fluid, 100.0, 1.0e-3);
    assertFalse(Double.isNaN(expected));
    assertEquals(expected, otherRate.calculateInletPressureForOutlet(fluid, 100.0, 1.0e-3), 1.0e-6);
    fluid.setPressure(expected, "bara");
    assertEquals(100.0, noStream.calculateOutletPressure(fluid), 1.0e-2);
  }
}

package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport.Phase;
import neqsim.process.equipment.pipeline.twophasepipe.FilmInterphaseTransfer;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.TimeIntegrator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Glycol carried from a TEG contactor into a long dense-phase export line.
 *
 * <p>
 * The gas leaves the contactor at 60 bara and 25 C in equilibrium with lean TEG and carries 20 litres of contactor
 * liquid per million Sm3 as droplets. It is compressed and enters the line at about 200 bara and 50 C, where all of the
 * glycol is dissolved. The line cools it towards the sea temperature and lets the pressure fall, and a liquid of 95 to
 * 98 wt% TEG drops out.
 * </p>
 */
@Tag("slow")
class TwoFluidPipeTegCarryOverTest {
  private static final Logger logger = LogManager.getLogger(TwoFluidPipeTegCarryOverTest.class);
  private static final String[] GAS = {"nitrogen", "CO2", "methane", "ethane", "propane", "i-butane", "n-butane",
      "i-pentane", "n-pentane", "n-hexane", "n-heptane"};
  private static final double[] MOLE_PERCENT = {0.6, 2.5, 83.0, 8.0, 3.5, 0.5, 0.8, 0.2, 0.2, 0.1, 0.05};
  private static final double MOL_PER_SM3 = 101325.0 / (8.314462618 * 288.15);
  private static final int CELLS = 25;

  /** The inlet gas holds its glycol at 200 bara and 50 C; the line drops it out where the equilibrium flash does. */
  @Test
  void glycolDropsOutAlongTheLineAsTheGasCools() {
    SystemInterface fluid = contactorGasWithCarryOver(0.995, 20.0);
    double glycolMgPerSm3 = fluid.getPhase(0).getComponent("TEG").getNumberOfmoles() * 150174.0;
    double waterPpm = fluid.getPhase(0).getComponent("water").getz() * 1.0e6;
    assertEquals(22.1, glycolMgPerSm3, 0.5, "dissolved and entrained TEG per Sm3 of gas");
    assertEquals(16.0, waterPpm, 1.0, "water in the gas from the contactor and the droplets");

    fluid.setTemperature(323.15);
    fluid.setPressure(200.0);
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(1, fluid.getNumberOfPhases(), "the dense gas dissolves the carried glycol at 200 bara and 50 C");

    TwoFluidPipe pipe = exportLine(fluid);
    double[] pressure = pipe.getPressureProfile();
    double[] temperature = pipe.getTemperatureProfile();
    double[] aqueousHoldup = pipe.getWaterHoldupProfile();
    assertEquals(205.0e5, pressure[0], 5.0e5);
    assertEquals(0.0, aqueousHoldup[0], 0.0, "no liquid at the inlet");
    assertTrue(temperature[CELLS - 1] < 279.15, "Joule-Thomson cooling takes the gas below the sea temperature");

    int firstWetCell = -1;
    for (int cell = 0; cell < CELLS; cell++) {
      double[] equilibrium = aqueousAtEquilibrium(fluid, pressure[cell], temperature[cell]);
      if (firstWetCell < 0 && aqueousHoldup[cell] > 0.0) {
        firstWetCell = cell;
      }
      // The pipe and the flash agree on which cells are wet, except within one cell of the dew point.
      if (equilibrium[0] > 1.0) {
        assertTrue(aqueousHoldup[cell] > 0.0,
            "cell " + cell + " holds liquid where the flash gives " + equilibrium[0] + " mg/Sm3");
      }
      if (cell == CELLS - 1) {
        assertTrue(equilibrium[0] > 20.0 && equilibrium[0] < glycolMgPerSm3 * 1.1,
            "most of the glycol is liquid at the outlet: " + equilibrium[0] + " mg/Sm3");
        assertTrue(equilibrium[1] > 0.90, "the liquid is glycol with a little water: " + equilibrium[1]);
      }
    }
    assertTrue(firstWetCell >= 1 && firstWetCell <= 4,
        "dropout starts 30 to 130 km from the inlet: cell " + firstWetCell);

    // A short transient in equilibrium mode of the film-transfer closure keeps the balances closed.
    pipe.prepareConservativeEnergyTransientFromSteadyState();
    FilmInterphaseTransfer closure = new FilmInterphaseTransfer();
    closure.setEquilibriumMode(true);
    pipe.setFilmInterphaseTransfer(closure);
    pipe.setCflNumber(0.15);
    double liquidBefore = pipe.getLastMassBalanceReport() == null ? Double.NaN
        : pipe.getLastMassBalanceReport().getFinalMassKg(Phase.WATER);
    double liquidOut = 0.0;
    for (int step = 0; step < 2; step++) {
      pipe.runTransient(300.0, null);
      TwoFluidMassBalanceReport report = pipe.getLastMassBalanceReport();
      liquidOut += report.getOutletMassKg(Phase.WATER);
      for (Phase phase : Phase.values()) {
        assertTrue(report.getRelativeResidual(phase) < 1.0e-10, phase + ": " + report.getRelativeResidual(phase));
      }
      assertTrue(pipe.getLastComponentConservationReport().isConverged(),
          pipe.getLastComponentConservationReport().getMessage());
    }
    double liquid = pipe.getLastMassBalanceReport().getFinalMassKg(Phase.WATER);
    logger.info("glycol solution in the line {} t (before {}), {} kg through the outlet in 10 min, first wet cell {}",
        liquid / 1000.0, liquidBefore / 1000.0, liquidOut, firstWetCell);
    assertTrue(liquid > 100.0e3 && liquid < 500.0e3, "glycol solution held by the line: " + liquid + " kg");
    assertTrue(liquidOut > 0.0 && liquidOut < 20.0, "the liquid creeps: " + liquidOut + " kg in 10 min");
  }

  /**
   * Gas from a TEG contactor at 60 bara and 25 C with entrained contactor liquid, on a basis of 1 Sm3 of gas.
   *
   * @param leanGlycolMassFraction TEG mass fraction of the lean glycol
   * @param litresPerMillionSm3 entrained contactor liquid in litres per million Sm3 of gas
   * @return fluid with its mixing rule set, holding the gas and the entrained liquid
   */
  static SystemInterface contactorGasWithCarryOver(double leanGlycolMassFraction, double litresPerMillionSm3) {
    SystemInterface contactor = new SystemSrkCPAstatoil(298.15, 60.0);
    for (int component = 0; component < GAS.length; component++) {
      contactor.addComponent(GAS[component], MOLE_PERCENT[component] * 10.0);
    }
    contactor.addComponent("water", 50.0 * (1.0 - leanGlycolMassFraction) / 0.01801528);
    contactor.addComponent("TEG", 50.0 * leanGlycolMassFraction / 0.150174);
    contactor.setMixingRule(10);
    contactor.setMultiPhaseCheck(true);
    new ThermodynamicOperations(contactor).TPflash();
    contactor.initProperties();
    SystemInterface gas = contactor.phaseToSystem("gas");
    SystemInterface liquid = contactor.phaseToSystem("aqueous");
    liquid.initProperties();
    double liquidMol = litresPerMillionSm3 * 1.0e-9 * liquid.getPhase(0).getDensity("kg/m3")
        / liquid.getPhase(0).getMolarMass();
    SystemInterface mixture = new SystemSrkCPAstatoil(298.15, 60.0);
    for (int component = 0; component < gas.getPhase(0).getNumberOfComponents(); component++) {
      String name = gas.getPhase(0).getComponent(component).getComponentName();
      mixture.addComponent(name, gas.getPhase(0).getComponent(component).getx() * MOL_PER_SM3
          + liquid.getPhase(0).getComponent(name).getx() * liquidMol);
    }
    mixture.setMixingRule(10);
    mixture.setMultiPhaseCheck(true);
    mixture.init(0);
    return mixture;
  }

  /**
   * Aqueous liquid of the inlet fluid at a pressure and temperature.
   *
   * @param fluid inlet fluid
   * @param pressurePa pressure in Pa
   * @param temperatureK temperature in K
   * @return liquid in mg per Sm3 of gas and its TEG mass fraction (NaN without liquid)
   */
  private static double[] aqueousAtEquilibrium(SystemInterface fluid, double pressurePa, double temperatureK) {
    SystemInterface state = fluid.clone();
    state.setPressure(pressurePa / 1.0e5);
    state.setTemperature(temperatureK);
    new ThermodynamicOperations(state).TPflash();
    state.initProperties();
    for (int phase = 0; phase < state.getNumberOfPhases(); phase++) {
      if (state.getPhase(phase).getType().toString().equalsIgnoreCase("aqueous")) {
        return new double[] {state.getPhase(phase).getNumberOfMolesInPhase() * state.getPhase(phase).getMolarMass()
            * 1.0e6 / state.getTotalNumberOfMoles() * MOL_PER_SM3, state.getPhase(phase).getWtFrac("TEG")};
      }
    }
    return new double[] {0.0, Double.NaN};
  }

  /**
   * A level 707 km, 1.01 m export line at 70 MSm3/d with heat loss to a 6 C sea, at steady state.
   *
   * @param fluid inlet fluid
   * @return converged pipe
   */
  private static TwoFluidPipe exportLine(SystemInterface fluid) {
    Stream inlet = new Stream("export gas", fluid);
    inlet.setFlowRate(70.0, "MSm3/day");
    inlet.setTemperature(50.0, "C");
    inlet.setPressure(200.0, "bara");
    inlet.run();
    TwoFluidPipe pipe = new TwoFluidPipe("TEG carry-over export line", inlet);
    pipe.setLength(707000.0);
    pipe.setDiameter(1.0128);
    pipe.setRoughness(10.0e-6);
    pipe.setNumberOfSections(CELLS);
    pipe.setCellFaceElevationProfile(new double[CELLS + 1]);
    pipe.setTimeIntegrationMethod(TimeIntegrator.Method.IMEX_PRESSURE_CORRECTION);
    pipe.setEnableSlugTracking(false);
    pipe.setEnableAdaptiveTimestepping(true);
    pipe.setEnableCoupledPressureMomentum(true);
    pipe.setEnableInterfacialPressure(true);
    pipe.setImplicitInterfacialPressureCoupling(true);
    pipe.setCflNumber(0.3);
    pipe.setMaximumTransientSubsteps(20000);
    pipe.setComponentTransportEnabled(true);
    pipe.setStoreComponentConservationHistory(false);
    pipe.setIncludeMassTransfer(true);
    pipe.setMassTransferRelaxationTime(30.0);
    pipe.setThermodynamicUpdateInterval(1);
    pipe.setIncludeEnergyEquation(true);
    pipe.setEnableJouleThomson(true);
    pipe.setHeatTransferCoefficient(4.0);
    pipe.setSurfaceTemperature(279.15, "K");
    pipe.setOutletPressure(93.0, "bara");
    pipe.setSteadyStateMaxWallClockTime(Double.POSITIVE_INFINITY);
    pipe.run();
    assertTrue(pipe.isSteadyStateConverged());
    return pipe;
  }
}

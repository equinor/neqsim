package neqsim.process.safety.depressurization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.tank.VesselDepressurization;
import neqsim.process.safety.depressurization.DepressurizationSimulator.DepressurizationResult;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Blowdown of a 10 m3 vessel full of a pure liquid through a 20 mm orifice, with an invented vessel. */
class PureLiquidBlowdownTest {
  private static final double VOLUME = 10.0; // m3
  private static final double ORIFICE = 0.02; // m
  private static final double DISCHARGE_COEFFICIENT = 0.85;
  private static final double ATMOSPHERE = 1.01325e5; // Pa

  private static SystemInterface liquid(SystemInterface fluid, String component) {
    fluid.addComponent(component, 1000.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  private static DepressurizationSimulator simulator(SystemInterface fluid, double orifice) {
    return new DepressurizationSimulator(fluid, VOLUME, orifice, DISCHARGE_COEFFICIENT, ATMOSPHERE);
  }

  /** The pressure rose to several hundred bara in these cases before. */
  @ParameterizedTest
  @CsvSource({"CO2,10,60", "propane,25,16", "n-butane,60,12", "ammonia,25,16", "methane,-120,20", "water,200,30"})
  void pressureFallsAndMassBalanceCloses(String component, double temperatureC, double pressure) {
    DepressurizationResult result = simulator(liquid(new SystemSrkEos(temperatureC + 273.15, pressure), component),
        ORIFICE).run();

    assertTrue(result.isCompleted(), result.failureReason);
    assertEquals(0, result.vuFlashFallbackCount, "failed flashes");
    assertTrue(result.pressureMonotonicNonIncreasing, "the pressure must not rise");
    assertEquals(pressure, result.maxPressureBara, 1.0e-6);
    assertEquals(900.0, result.time.get(result.time.size() - 1), 1.0e-9);
    double discharged = result.massFlowKgPerS.stream().mapToDouble(Double::doubleValue).sum();
    double inventoryLoss = result.massKg.get(0) - result.massKg.get(result.massKg.size() - 1);
    assertEquals(inventoryLoss, discharged, 1.0e-3 * inventoryLoss, "discharged mass");
  }

  /**
   * Reference: the same vessel, orifice equation and time step with the reference equations of state in CoolProp 7,
   * starting from the boiling point. GERG-2008 is close to these equations, so this tests the vessel model.
   */
  @ParameterizedTest
  @CsvSource({"CO2,10,40.90,28.67,13.78", "propane,25,9.22,8.12,6.03", "methane,-120,11.11,8.43,4.77",
      "water,200,14.93,12.79,9.15"})
  void agreesWithIndependentCalculation(String component, double temperatureC, double after60s, double after300s,
      double after900s) throws Exception {
    SystemInterface saturated = liquid(new SystemGERG2008Eos(temperatureC + 273.15, 10.0), component);
    new ThermodynamicOperations(saturated).bubblePointPressureFlash(false);
    SystemInterface feed = liquid(new SystemGERG2008Eos(temperatureC + 273.15, saturated.getPressure() * 1.0002),
        component);

    DepressurizationResult result = simulator(feed, ORIFICE).setTimeStep(2.0).run();

    assertEquals(after60s, result.pressureBara.get(30), 0.02 * after60s);
    assertEquals(after300s, result.pressureBara.get(150), 0.02 * after300s);
    assertEquals(after900s, result.pressureBara.get(450), 0.02 * after900s);
  }

  /** A trace of methane raises the boiling pressure of CO2 by about 2 bar, but must not change the curve otherwise. */
  @Test
  void nearlyPureFluidGivesNearlyTheSameCurve() {
    SystemInterface mixture = new SystemPrEos(283.15, 60.0);
    mixture.addComponent("CO2", 995.0);
    mixture.addComponent("methane", 5.0);
    mixture.setMixingRule("classic");
    DepressurizationResult pure = simulator(liquid(new SystemPrEos(283.15, 60.0), "CO2"), ORIFICE).run();
    DepressurizationResult nearlyPure = simulator(mixture, ORIFICE).run();
    for (int second : new int[] {60, 120, 300, 600, 900}) {
      assertEquals(nearlyPure.pressureBara.get(second), pure.pressureBara.get(second),
          0.07 * pure.pressureBara.get(second), "pressure after " + second + " s");
    }
    assertEquals(nearlyPure.timeToHalfPressure, pure.timeToHalfPressure, 40.0);
    assertFalse(pure.sevenBargCriterionMet);
  }

  /**
   * CO2 freezes at 5.2 bara. The fluid model has no state there, so the simulation must stop and say so, and must not
   * report that a criterion is met.
   */
  @Test
  void unsolvedStateNeverMeetsACriterion() {
    DepressurizationResult result = simulator(liquid(new SystemSrkEos(283.15, 60.0), "CO2"), 0.08).run();

    assertFalse(result.isCompleted());
    assertTrue(result.vuFlashFallbackCount > 0);
    assertFalse(result.halfPressureCriterionMet);
    assertFalse(result.sevenBargCriterionMet);
    assertTrue(result.pressureMonotonicNonIncreasing, "all reported points are solved states");
    assertTrue(result.summary().contains("not evaluated"), result.summary());
    assertTrue(result.summary().contains("Stopped after"), result.summary());
    assertFalse(
        result.evaluateSTS0131(new STS0131AcceptanceCriteria().setMaximumPressureAtRuptureBara(20.0)).isAcceptable());
  }

  @Test
  void invalidInputIsRefused() {
    SystemInterface fluid = liquid(new SystemSrkEos(283.15, 60.0), "CO2");
    for (double wrong : new double[] {-0.1, 0.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class,
          () -> new DepressurizationSimulator(fluid, wrong, ORIFICE, 0.85, ATMOSPHERE));
      assertThrows(IllegalArgumentException.class,
          () -> new DepressurizationSimulator(fluid, VOLUME, wrong, 0.85, ATMOSPHERE));
      assertThrows(IllegalArgumentException.class,
          () -> new DepressurizationSimulator(fluid, VOLUME, ORIFICE, wrong, ATMOSPHERE));
      assertThrows(IllegalArgumentException.class, () -> simulator(fluid, ORIFICE).setTimeStep(wrong));
    }
    assertThrows(IllegalArgumentException.class,
        () -> new DepressurizationSimulator(fluid, VOLUME, ORIFICE, 0.85, Double.NaN));
    VesselDepressurization vessel = new VesselDepressurization("vessel");
    assertThrows(IllegalArgumentException.class, () -> vessel.setDischargeCoefficient(-0.85));
    assertThrows(IllegalArgumentException.class, () -> vessel.setDischargeCoefficient(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> vessel.setOrificeDiameter(Double.NaN));
  }

  /** The equipment model stayed at one pressure for ever, or rose to 2000 bara, and stopped with NaN. */
  @ParameterizedTest
  @CsvSource({"CO2,10,60", "propane,25,16", "n-butane,60,12", "ammonia,25,16", "methane,-120,20", "water,200,30"})
  void vesselEquipmentGivesTheSameCurve(String component, double temperatureC, double pressure) {
    SystemInterface fluid = liquid(new SystemSrkEos(temperatureC + 273.15, pressure), component);
    Stream feed = new Stream("feed", fluid.clone());
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    VesselDepressurization vessel = new VesselDepressurization("vessel", feed);
    vessel.setVolume(VOLUME);
    vessel.setOrificeDiameter(ORIFICE);
    vessel.setDischargeCoefficient(DISCHARGE_COEFFICIENT);
    vessel.setBackPressure(1.01325);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.ADIABATIC);
    vessel.run();
    VesselDepressurization.SimulationResult equipment = vessel.runSimulation(600.0, 1.0);
    DepressurizationResult simulator = simulator(fluid, ORIFICE).setMaxTime(600.0).run();

    assertEquals(0, equipment.getFailedFlashSteps());
    for (int i = 1; i < equipment.getPressure().size(); i++) {
      assertTrue(equipment.getPressure().get(i) <= equipment.getPressure().get(i - 1) + 1.0e-6, "step " + i);
    }
    // The equipment model limits the flow while the vapour space is very small, so it is a little behind.
    assertEquals(simulator.pressureBara.get(600), equipment.getPressure().get(600),
        0.06 * simulator.pressureBara.get(600));
  }
}

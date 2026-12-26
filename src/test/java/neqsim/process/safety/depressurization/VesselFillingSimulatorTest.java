package neqsim.process.safety.depressurization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import neqsim.process.safety.depressurization.VesselFillingSimulator.StopReason;
import neqsim.process.safety.depressurization.VesselFillingSimulator.VesselFillingResult;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for {@link VesselFillingSimulator}.
 *
 * <p>
 * Verifies that charging a vessel raises its pressure and mass inventory, that the characteristic temperature rise of
 * fast filling is reproduced, that liner temperature limits are flagged correctly, and that both the fixed and
 * Woodfield internal film-coefficient paths execute.
 *
 * @author ESOL
 * @version 1.0
 */
public class VesselFillingSimulatorTest {

  /**
   * Build a single-phase methane gas at the given conditions.
   *
   * @param pressureBara pressure in bara
   * @param temperatureC temperature in degrees Celsius
   * @return a flashed gas {@link SystemInterface}
   */
  private SystemInterface buildGas(double pressureBara, double temperatureC) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperatureC, pressureBara);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.initProperties();
    return fluid;
  }

  /** A partial final step stops at the requested horizon without adding extra mass. */
  @Test
  void stopsAtFractionalTimeLimit() {
    VesselFillingSimulator sim = new VesselFillingSimulator(buildGas(20.0, 25.0), 0.05);
    sim.setInletConditions(288.15, 300.0, 0.01);
    sim.setTargetPressure(200.0);
    sim.setTimeStep(1.0);
    sim.setMaxTime(1.5);
    VesselFillingSimulator.VesselFillingResult result = sim.run();
    assertEquals(StopReason.MAX_TIME, result.stopReason);
    assertEquals(1.5, result.time.get(result.time.size() - 1), 1.0e-12);
    assertEquals(0.015, result.finalMassKg - result.massKg.get(0), 1.0e-9);
  }

  /** Charging a vessel must raise its pressure and mass inventory. */
  @Test
  public void fillingRaisesPressureAndMass() {
    SystemInterface gas = buildGas(20.0, 25.0);
    VesselFillingSimulator sim = new VesselFillingSimulator(gas, 0.05);
    sim.setInletConditions(288.15, 300.0, 0.01);
    sim.setTargetPressure(200.0);
    sim.setTimeStep(0.5);
    sim.setMaxTime(600.0);
    VesselFillingSimulator.VesselFillingResult res = sim.run();

    double firstP = res.pressureBara.get(0);
    double lastP = res.pressureBara.get(res.pressureBara.size() - 1);
    double firstMass = res.massKg.get(0);
    double lastMass = res.massKg.get(res.massKg.size() - 1);

    assertTrue(lastP > firstP, "filling must raise pressure, " + firstP + " -> " + lastP + " bara");
    assertTrue(lastMass > firstMass, "filling must add mass, " + firstMass + " -> " + lastMass + " kg");
    assertTrue(Double.isFinite(res.maxFluidTemperatureK), "max temperature must be finite");
  }

  /** Fast charging must reproduce a gas-temperature rise above the supply temperature. */
  @Test
  public void fillingProducesTemperatureRise() {
    SystemInterface gas = buildGas(20.0, 15.0);
    VesselFillingSimulator sim = new VesselFillingSimulator(gas, 0.05);
    sim.setInletConditions(288.15, 350.0, 0.02);
    sim.setTargetPressure(250.0);
    sim.setTimeStep(0.5);
    sim.setMaxTime(600.0);
    VesselFillingSimulator.VesselFillingResult res = sim.run();

    double initialTempK = res.temperatureK.get(0);
    assertTrue(res.maxFluidTemperatureK > initialTempK,
        "fast filling should heat the gas, max " + res.maxFluidTemperatureK + " K vs initial " + initialTempK + " K");
    assertTrue(res.maxFluidTemperatureK < 600.0, "gas temperature must stay physical");
  }

  /** A tight liner upper limit must be flagged as violated when filling heats the gas above it. */
  @Test
  public void linerOverTemperatureIsFlagged() {
    SystemInterface gas = buildGas(20.0, 15.0);
    VesselFillingSimulator sim = new VesselFillingSimulator(gas, 0.05);
    sim.setInletConditions(288.15, 350.0, 0.02);
    sim.setTargetPressure(250.0);
    sim.setLinerTemperatureLimits(233.15, 300.0);
    sim.setTimeStep(0.5);
    sim.setMaxTime(600.0);
    VesselFillingSimulator.VesselFillingResult res = sim.run();

    if (res.maxFluidTemperatureK > 300.0) {
      assertTrue(res.linerOverTemperature, "liner over-temperature should be flagged");
      assertTrue(!res.linerLimitsMet, "liner limits should not be met");
    }
  }

  /** The Woodfield mixed-convection film-coefficient path must run end to end. */
  @Test
  public void woodfieldHeatTransferPathRuns() {
    SystemInterface gas = buildGas(20.0, 25.0);
    VesselFillingSimulator sim = new VesselFillingSimulator(gas, 0.05);
    sim.setInletConditions(288.15, 300.0, 0.01);
    sim.setTargetPressure(200.0);
    sim.setWall(50.0, 1.0, 470.0, 50.0);
    sim.setWoodfieldHeatTransfer(0.01, 0.8);
    sim.setTimeStep(0.5);
    sim.setMaxTime(600.0);
    VesselFillingSimulator.VesselFillingResult res = sim.run();

    double lastP = res.pressureBara.get(res.pressureBara.size() - 1);
    assertTrue(lastP > 20.0, "Woodfield path should still fill the vessel");
    assertTrue(Double.isFinite(res.wallTempK.get(res.wallTempK.size() - 1)), "wall temperature must stay finite");
  }

  /** Running without configuring inlet conditions must fail fast. */
  @Test
  public void runWithoutInletConditionsThrows() {
    SystemInterface gas = buildGas(20.0, 25.0);
    VesselFillingSimulator sim = new VesselFillingSimulator(gas, 0.05);
    assertThrows(IllegalStateException.class, sim::run);
  }

  /** Constructor and setters must reject non-physical arguments. */
  @Test
  public void constructorAndSettersValidate() {
    SystemInterface gas = buildGas(20.0, 25.0);
    assertThrows(IllegalArgumentException.class, () -> new VesselFillingSimulator(null, 0.05));
    assertThrows(IllegalArgumentException.class, () -> new VesselFillingSimulator(gas, 0.0));
    VesselFillingSimulator sim = new VesselFillingSimulator(gas, 0.05);
    assertThrows(IllegalArgumentException.class, () -> sim.setInletConditions(288.15, 0.0, 0.01));
    assertThrows(IllegalArgumentException.class, () -> sim.setTargetPressure(-1.0));
    assertThrows(IllegalArgumentException.class, () -> sim.setWoodfieldHeatTransfer(0.0, 1.0));
    assertThrows(IllegalArgumentException.class, () -> sim.setLinerTemperatureLimits(300.0, 250.0));
  }

  /** Vessels with liquid, and filling that ends at the supply pressure. Pressures are checked against CoolProp 8.1. */
  @Nested
  public class LiquidAndSupplyPressure {
    /**
     * Fill a vessel with the fluid it already holds, at the same temperature.
     *
     * @param fluid start fluid
     * @param volume vessel volume in m3
     * @param supply supply pressure in bara
     * @param flow inflow in kg/s
     * @param seconds simulated time in s
     * @return filling result with 1 s time steps
     */
    private VesselFillingResult fill(SystemInterface fluid, double volume, double supply, double flow, double seconds) {
      return new VesselFillingSimulator(fluid, volume).setInletConditions(fluid.getTemperature(), supply, flow)
          .setTimeStep(1.0).setMaxTime(seconds).run();
    }

    /**
     * Add components to an empty fluid and set the classic mixing rule.
     *
     * @param fluid fluid without components
     * @param names component names
     * @param moles moles of each component
     * @return the same fluid, ready for a flash
     */
    private SystemInterface with(SystemInterface fluid, String[] names, double... moles) {
      for (int i = 0; i < names.length; i++) {
        fluid.addComponent(names[i], moles[i]);
      }
      fluid.setMixingRule("classic");
      fluid.setMultiPhaseCheck(true);
      return fluid;
    }

    /**
     * Light oil at 40 C and 30 bara.
     *
     * @param fluid fluid without components
     * @return the oil
     */
    private SystemInterface lightOil(SystemInterface fluid) {
      return with(fluid, new String[] {"propane", "n-pentane", "n-heptane", "nC10"}, 0.05, 0.15, 0.4, 0.4);
    }

    /** A little extra liquid CO2 or propane must change the pressure as little as in CoolProp. */
    @Test
    public void pureLiquidKeepsItsPressure() {
      SystemInterface liquidCo2 = with(new SystemPrEos(278.15, 60.0), new String[] {"CO2"}, 1.0);
      VesselFillingResult co2 = fill(liquidCo2, 5.0, 100.0, 0.01, 10.0);
      assertEquals(60.0, co2.pressureBara.get(1), 0.1);
      assertEquals(60.06, co2.finalPressureBara, 0.1);
      assertEquals(1.0, co2.initialLiquidVolumeFraction, 1.0e-6);

      SystemInterface liquidPropane = with(new SystemPrEos(293.15, 15.0), new String[] {"propane"}, 1.0);
      VesselFillingResult propane = fill(liquidPropane, 5.0, 25.0, 0.01, 10.0);
      assertEquals(15.12, propane.finalPressureBara, 0.1);
      assertTrue(propane.warnings.isEmpty());
    }

    /** Light oil jumped to 285 bara with PR and to 2000 bara with SRK in the first second. */
    @Test
    public void lightOilDoesNotJumpInPressure() {
      SystemInterface[] oils = {lightOil(new SystemPrEos(313.15, 30.0)), lightOil(new SystemSrkEos(313.15, 30.0))};
      for (SystemInterface oil : oils) {
        VesselFillingResult res = fill(oil, 10.0, 60.0, 0.1, 10.0);
        assertEquals(30.1, res.pressureBara.get(1), 0.1);
        assertEquals(31.0, res.finalPressureBara, 0.3);
        assertEquals(StopReason.MAX_TIME, res.stopReason);
        assertEquals(1.0, res.finalMassKg - res.massKg.get(0), 1.0e-6);
      }
    }

    /** The filling of a gas and of a liquid stops at the supply pressure and never goes above it. */
    @Test
    public void fillingStopsAtSupplyPressure() {
      SystemInterface gas = with(new SystemPrEos(303.15, 30.0), new String[] {"methane", "ethane"}, 0.9, 0.1);
      SystemInterface[] fluids = {gas, lightOil(new SystemPrEos(313.15, 30.0))};
      for (SystemInterface fluid : fluids) {
        VesselFillingResult res = fill(fluid, 20.0, 40.0, 5.0, 3600.0);
        assertEquals(StopReason.SUPPLY_PRESSURE, res.stopReason);
        assertEquals(40.0, res.finalPressureBara, 0.001);
        assertTrue(res.maxPressureBara <= 40.0, "pressure must not exceed the supply, " + res.maxPressureBara);
        double time = res.time.get(res.time.size() - 1);
        assertEquals(5.0 * time, res.finalMassKg - res.massKg.get(0), 1.0e-6 * res.finalMassKg);
      }
    }

    /** A supply that is not above the vessel pressure gives no inflow. */
    @Test
    public void noInflowFromLowerSupplyPressure() {
      VesselFillingResult res = fill(buildGas(30.0, 25.0), 1.0, 20.0, 1.0, 100.0);
      assertEquals(1, res.time.size());
      assertEquals(StopReason.SUPPLY_PRESSURE, res.stopReason);
      assertEquals(30.0, res.finalPressureBara, 1.0e-6);
    }

    /** The last step ends at the target, also when a full step would go far above it. */
    @Test
    public void lastStepEndsAtTargetPressure() {
      SystemInterface oil = lightOil(new SystemPrEos(313.15, 30.0));
      VesselFillingResult res = new VesselFillingSimulator(oil, 10.0).setInletConditions(313.15, 150.0, 200.0)
          .setTargetPressure(80.0).setTimeStep(1.0).setMaxTime(10.0).run();
      assertEquals(StopReason.TARGET_PRESSURE, res.stopReason);
      assertEquals(80.0, res.finalPressureBara, 0.001);
      assertTrue(res.maxPressureBara >= 80.0);
      assertTrue(res.time.get(1) < 1.0);
      assertTrue(res.largePressureStep, "a jump from 30 to 80 bara in one step must be reported");
      assertEquals(1, res.warnings.size());
    }

    /** Pressure rises only slowly while gas is left, and the filling must still end at the supply pressure. */
    @Test
    public void vesselWithGasAndLiquidFillsWithLiquid() {
      String[] names = {"methane", "n-heptane", "nC10"};
      SystemInterface fluid = with(new SystemPrEos(313.15, 30.0), names, 0.5, 0.25, 0.25);
      VesselFillingResult res = fill(fluid, 10.0, 60.0, 10.0, 3600.0);
      assertEquals(StopReason.SUPPLY_PRESSURE, res.stopReason);
      assertEquals(60.0, res.finalPressureBara, 0.001);
      assertTrue(res.initialLiquidVolumeFraction > 0.0 && res.initialLiquidVolumeFraction < 1.0);
      assertTrue(res.finalLiquidVolumeFraction > res.initialLiquidVolumeFraction);
    }

    /** The start fluid is not changed, so a second run gives the same answer. */
    @Test
    public void runDoesNotChangeTheStartFluid() {
      SystemInterface gas = buildGas(20.0, 20.0);
      double moles = gas.getNumberOfMoles();
      VesselFillingSimulator sim = new VesselFillingSimulator(gas, 1.0);
      sim.setInletConditions(293.15, 100.0, 0.5).setMaxTime(20.0);
      double first = sim.run().finalPressureBara;
      assertEquals(moles, gas.getNumberOfMoles(), 1.0e-12);
      assertEquals(20.0, gas.getPressure(), 1.0e-12);
      assertEquals(first, sim.run().finalPressureBara, 1.0e-9);
    }

    /** When no state can be found the run stops and says so. It does not estimate a pressure. */
    @Test
    public void unsolvedStateIsReported() {
      // The supply adds so much liquid in one step that not even 1/64 of it fits into the vessel.
      VesselFillingResult res = fill(lightOil(new SystemPrEos(313.15, 30.0)), 10.0, 60.0, 1.0e7, 10.0);
      assertEquals(StopReason.NOT_SOLVED, res.stopReason);
      assertFalse(res.isCompleted());
      assertTrue(res.vuFlashFallbackCount > 0);
      assertEquals(30.0, res.maxPressureBara, 0.01);
      assertEquals(1, res.warnings.size());
    }
  }

  /**
   * Reproduces the Type IV hydrogen storage filling application of Andreasen (2026), J. Loss Prev. Process Ind. 103,
   * 106088, &sect;4.2: fast filling from 50 to 350 barg with a precooled (10 C) hydrogen inlet heats the gas and liner
   * by compression, and the +65 C HDPE-liner upper limit is the governing constraint on the safe fill rate.
   */
  @Nested
  public class TypeIvHydrogenFilling {
    /**
     * Builds a single-phase hydrogen gas at the given conditions.
     *
     * @param pressureBara pressure in bara
     * @param temperatureC temperature in degrees Celsius
     * @return a flashed hydrogen {@link SystemInterface}
     */
    private SystemInterface hydrogen(double pressureBara, double temperatureC) {
      SystemInterface fluid = new SystemSrkEos(273.15 + temperatureC, pressureBara);
      fluid.addComponent("hydrogen", 1.0);
      fluid.setMixingRule("classic");
      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      ops.TPflash();
      fluid.initProperties();
      return fluid;
    }

    /** Fast hydrogen filling must heat the gas above the 10 C precooled inlet by compression. */
    @Test
    public void fillingHeatsHydrogenByCompression() {
      SystemInterface h2 = hydrogen(51.0, 10.0);
      VesselFillingSimulator sim = new VesselFillingSimulator(h2, 0.06);
      sim.setInletConditions(283.15, 360.0, 0.015);
      sim.setTargetPressure(351.0);
      sim.setLinerTemperatureLimits(233.15, 338.15);
      sim.setTimeStep(1.0);
      sim.setMaxTime(4000.0);
      VesselFillingSimulator.VesselFillingResult res = sim.run();
      assertTrue(res.maxFluidTemperatureK > 283.15, "compression heating must raise the gas temperature");
      assertTrue(res.maxFluidTemperatureK < 500.0, "hydrogen temperature must stay physical");
    }

    /**
     * Exceeding the HDPE liner upper limit (+65 C = 338.15 K) must flag the governing liner over-temperature.
     */
    @Test
    public void linerUpperLimitGovernsSafeFill() {
      SystemInterface h2 = hydrogen(51.0, 10.0);
      VesselFillingSimulator sim = new VesselFillingSimulator(h2, 0.06);
      sim.setInletConditions(283.15, 380.0, 0.05);
      sim.setTargetPressure(351.0);
      sim.setLinerTemperatureLimits(233.15, 338.15);
      sim.setTimeStep(1.0);
      sim.setMaxTime(4000.0);
      VesselFillingSimulator.VesselFillingResult res = sim.run();
      if (res.maxFluidTemperatureK > 338.15) {
        assertTrue(res.linerOverTemperature, "exceeding +65 C must flag liner over-temperature");
        assertTrue(!res.linerLimitsMet, "liner limits must not be met when the upper limit is exceeded");
      }
    }
  }
}

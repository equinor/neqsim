package neqsim.process.equipment.flare.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests the loss correlations, the gas property table and the compressible-flow relations of the flare network package
 * against hand calculations and independent NeqSim flashes.
 *
 * @author ESOL
 * @version 1.0
 */
class FlareNetworkElementsTest {
  private static final double GAS_CONSTANT = 8.314462618;

  /**
   * Creates a dry natural gas.
   *
   * @return fluid with a mixing rule
   */
  private static SystemInterface dryGas() {
    SystemInterface fluid = new SystemSrkEos(320.0, 30.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("ethane", 0.10);
    fluid.addComponent("propane", 0.05);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * The Chen friction factor agrees with the Colebrook equation and with the value a commercial flare network solver
   * reports for a 36 inch header, and the laminar and fully turbulent values follow their formulas.
   */
  @Test
  void frictionFactors() {
    for (double reynolds : new double[] {1.0e4, 1.0e5, 1.0e6, 2.0e7}) {
      for (double roughness : new double[] {1.0e-5, 1.5e-4, 2.0e-3}) {
        double f = 0.02;
        for (int i = 0; i < 100; i++) {
          double root = -2.0 * Math.log10(roughness / 3.7 + 2.51 / (reynolds * Math.sqrt(f)));
          f = 1.0 / (root * root);
        }
        assertEquals(f, FlareFittingLosses.frictionFactor(reynolds, roughness), 0.005 * f);
      }
    }
    assertEquals(0.010851, FlareFittingLosses.frictionFactor(22820641.2, 0.0475 / 876.3), 2.0e-5);
    assertEquals(0.064, FlareFittingLosses.frictionFactor(1000.0, 1.0e-4), 1.0e-12);
    // Crane TP-410 lists 0.019 for clean commercial steel pipe of 2 inch (relative roughness 0.0009).
    assertEquals(0.019, FlareFittingLosses.fullyTurbulentFrictionFactor(0.0009), 2.0e-4);
    assertThrows(IllegalArgumentException.class, () -> FlareFittingLosses.frictionFactor(0.0, 1.0e-4));
  }

  /**
   * The Gardel coefficients take their known values at the ends of the flow-ratio range for an equal 90 degree tee.
   */
  @Test
  void gardelCoefficientsAtLimits() {
    double right = 0.5 * Math.PI;
    assertEquals(0.03, FlareFittingLosses.gardelCombiningRun(0.0, 1.0, right, 0.0), 1.0e-12);
    assertEquals(-0.92, FlareFittingLosses.gardelCombiningBranch(0.0, 1.0, right, 0.0), 1.0e-12);
    assertEquals(1.2, FlareFittingLosses.gardelCombiningBranch(1.0, 1.0, right, 0.0), 1.0e-12);
    assertEquals(0.62, FlareFittingLosses.gardelCombiningRun(1.0, 1.0, right, 0.0), 1.0e-12);
    assertEquals(0.03, FlareFittingLosses.gardelDividingRun(0.0), 1.0e-12);
    assertEquals(0.35, FlareFittingLosses.gardelDividingRun(1.0), 1.0e-12);
    assertEquals(0.95, FlareFittingLosses.gardelDividingBranch(0.0, 1.0, right, 0.0), 1.0e-12);
    assertEquals(1.3, FlareFittingLosses.gardelDividingBranch(1.0, 1.0, right, 0.0), 1.0e-12);
    // A branch that points with the flow (30 degrees) loses less than one that points against it (150 degrees).
    assertTrue(FlareFittingLosses.gardelDividingBranch(0.5, 0.5, Math.toRadians(30.0), 0.0) < FlareFittingLosses
        .gardelDividingBranch(0.5, 0.5, Math.toRadians(150.0), 0.0));
    assertThrows(IllegalArgumentException.class, () -> FlareFittingLosses.gardelDividingRun(1.5));
  }

  /**
   * Size-change coefficients and the constant tee coefficients take their tabulated values.
   */
  @Test
  void sizeChangeAndSimpleTeeCoefficients() {
    assertEquals(0.70708, FlareFittingLosses.contractionCoefficient(0.58141), 1.0e-5);
    assertEquals(1.0, FlareFittingLosses.contractionCoefficient(1.0), 1.0e-12);
    assertEquals(0.57806, FlareFittingLosses.contractionLossCoefficient(0.0), 1.0e-12);
    assertEquals(0.0, FlareFittingLosses.contractionLossCoefficient(1.0), 1.0e-12);
    assertEquals(0.5625, FlareFittingLosses.enlargementLossCoefficient(0.25), 1.0e-12);
    assertEquals(1.37, FlareFittingLosses.simpleTeeCoefficient(true, true), 1.0e-12);
    assertEquals(0.38, FlareFittingLosses.simpleTeeCoefficient(false, true), 1.0e-12);
    assertEquals(0.76, FlareFittingLosses.simpleTeeCoefficient(true, false), 1.0e-12);
    assertEquals(0.50, FlareFittingLosses.simpleTeeCoefficient(false, false), 1.0e-12);
    assertThrows(IllegalArgumentException.class, () -> FlareFittingLosses.contractionCoefficient(1.5));
  }

  /**
   * The interpolated temperature and density on the isenthalp agree with an independent pressure-enthalpy flash.
   */
  @Test
  void gasStreamFollowsIsenthalp() {
    FlareGasStream stream = FlareGasStream.atConditions(dryGas(), 30.0, 320.0);
    stream.tabulate(1.0, 30.0, 24);
    assertEquals(320.0, stream.temperature(30.0e5), 1.0e-4);

    SystemInterface check = dryGas();
    ThermodynamicOperations ops = new ThermodynamicOperations(check);
    ops.TPflash();
    check.init(2);
    double enthalpy = check.getEnthalpy("J/kg");
    assertEquals(enthalpy, stream.getEnthalpyJPerKg(), 1.0e-6 * Math.abs(enthalpy) + 1.0e-3);
    for (double pressure : new double[] {17.3, 7.3, 2.1}) {
      check.setPressure(pressure);
      ops.PHflash(enthalpy, "J/kg");
      check.init(2);
      double p = pressure * 1.0e5;
      assertEquals(check.getTemperature(), stream.temperature(p), 0.05, "temperature at " + pressure + " bara");
      double density = p * check.getMolarMass() / (check.getZ() * GAS_CONSTANT * check.getTemperature());
      assertEquals(density, stream.density(p), 5.0e-4 * density, "density at " + pressure + " bara");
      assertEquals(check.getSoundSpeed(), stream.soundSpeed(p), 0.002 * check.getSoundSpeed());
    }
    assertTrue(stream.temperature(2.0e5) < 320.0, "Joule-Thomson cooling");
    assertEquals(1000.0 * check.getMolarMass(), stream.getMolarMass(), 1.0e-9);
  }

  /**
   * The choke pressure is the pressure at which the mass flux equals density times speed of sound.
   */
  @Test
  void chokePressureIsSonic() {
    FlareGasStream stream = FlareGasStream.atConditions(dryGas(), 30.0, 320.0);
    stream.tabulate(0.5, 30.0, 24);
    double flux = 800.0;
    double p = stream.chokePressure(flux);
    assertEquals(flux, stream.density(p) * stream.soundSpeed(p), 1.0e-6 * flux);
  }

  /**
   * A dry gas reports no liquid; a gas with more water than it can hold reports the liquid an equilibrium flash finds.
   */
  @Test
  void liquidIsDetectedByEquilibriumFlash() {
    FlareGasStream dry = FlareGasStream.atConditions(dryGas(), 30.0, 320.0);
    dry.tabulate(1.0, 30.0, 12);
    assertEquals(0.0, dry.liquidMoleFraction(5.0), 1.0e-9);

    SystemInterface wetFluid = new SystemSrkEos(293.15, 10.0);
    wetFluid.addComponent("methane", 0.95);
    wetFluid.addComponent("water", 0.05);
    wetFluid.setMixingRule("classic");
    FlareGasStream wet = FlareGasStream.atConditions(wetFluid, 10.0, 293.15);
    wet.tabulate(1.0, 10.0, 12);
    double liquid = wet.liquidMoleFraction(10.0);
    assertTrue(liquid > 0.03 && liquid < 0.05, "liquid mole fraction " + liquid);
  }

  /**
   * Mixing conserves mass, moles and enthalpy.
   */
  @Test
  void mixingConservesMolesAndEnthalpy() {
    FlareGasStream light = FlareGasStream.atConditions(dryGas(), 30.0, 320.0);
    SystemInterface heavyFluid = new SystemSrkEos(350.0, 20.0);
    heavyFluid.addComponent("methane", 0.6);
    heavyFluid.addComponent("propane", 0.3);
    heavyFluid.addComponent("CO2", 0.1);
    heavyFluid.setMixingRule("classic");
    FlareGasStream heavy = FlareGasStream.atConditions(heavyFluid, 20.0, 350.0);
    FlareGasStream mixed = FlareGasStream.mix(new FlareGasStream[] {light, heavy}, new double[] {3.0, 1.0});
    double molarMass = 4.0 / (3.0 / light.getMolarMass() + 1.0 / heavy.getMolarMass());
    assertEquals(molarMass, mixed.getMolarMass(), 1.0e-9 * molarMass);
    assertEquals(0.75 * light.getEnthalpyJPerKg() + 0.25 * heavy.getEnthalpyJPerKg(), mixed.getEnthalpyJPerKg(),
        1.0e-9 * Math.abs(mixed.getEnthalpyJPerKg()) + 1.0e-6);
    assertTrue(FlareGasStream.mix(new FlareGasStream[] {light, heavy}, new double[] {3.0, 0.0}) == light);
    assertThrows(IllegalArgumentException.class,
        () -> FlareGasStream.mix(new FlareGasStream[] {light}, new double[] {0.0}));
  }

  /**
   * The pipe pressure drop agrees with the closed isothermal relation for a gas whose temperature and compressibility
   * hardly change, and does not depend on the number of integration steps.
   */
  @Test
  void pipePressureDropMatchesIsothermalRelation() {
    FlareGasStream stream = FlareGasStream.atConditions(dryGas(), 30.0, 320.0);
    stream.tabulate(0.5, 30.0, 24);
    FlareNetworkPipe pipe = new FlareNetworkPipe("header", "a", "b", 0.3, 120.0);
    double flow = 12.0;
    double outlet = 1.5e5;
    double inlet = FlareCompressibleFlow.pipeInletPressure(stream, flow, pipe, outlet, 20);
    double fine = FlareCompressibleFlow.pipeInletPressure(stream, flow, pipe, outlet, 400);
    assertEquals(fine, inlet, 1.0e-4 * fine);

    double flux = flow / pipe.getFlowArea();
    double mean = 0.5 * (inlet + outlet);
    double friction = FlareCompressibleFlow.frictionFactor(stream, flux, 0.3, pipe.getRoughness() / 0.3, mean);
    double ratio = mean / stream.density(mean);
    double expected = Math.sqrt(
        outlet * outlet + flux * flux * ratio * (friction * pipe.getLength() / 0.3 + 2.0 * Math.log(inlet / outlet)));
    assertEquals(expected, inlet, 0.003 * expected);
    assertTrue(inlet > outlet);
  }

  /**
   * A sudden enlargement satisfies the momentum balance and recovers pressure; a contraction loses pressure and reports
   * a sonic vena contracta when the flow is too large for it.
   */
  @Test
  void sizeChangeRelations() {
    FlareGasStream stream = FlareGasStream.atConditions(dryGas(), 30.0, 320.0);
    stream.tabulate(0.5, 30.0, 24);
    double small = 0.25 * Math.PI * 0.2 * 0.2;
    double large = 0.25 * Math.PI * 0.4 * 0.4;
    double flow = 8.0;
    double downstream = 3.0e5;
    double upstream = FlareCompressibleFlow.sizeChange(stream, flow, small, large, downstream, null);
    double sigma = small / large;
    double flux = flow / small;
    assertEquals(flux * flux * sigma * (1.0 / stream.density(upstream) - sigma / stream.density(downstream)),
        downstream - upstream, 1.0e-6 * downstream);
    assertTrue(upstream < downstream, "pressure recovery in an enlargement");

    boolean[] choked = new boolean[1];
    double before = FlareCompressibleFlow.sizeChange(stream, flow, large, small, downstream, choked);
    assertTrue(before > downstream, "pressure loss in a contraction");
    assertTrue(!choked[0]);
    FlareCompressibleFlow.sizeChange(stream, 40.0, large, small, downstream, choked);
    assertTrue(choked[0], "sonic vena contracta");
    assertEquals(downstream, FlareCompressibleFlow.sizeChange(stream, flow, small, small, downstream, null), 0.0);
  }

  /**
   * Static pressure plus dynamic pressure gives back the total pressure.
   */
  @Test
  void staticAndTotalPressureAreConsistent() {
    FlareGasStream stream = FlareGasStream.atConditions(dryGas(), 30.0, 320.0);
    stream.tabulate(0.5, 30.0, 24);
    double area = 0.05;
    double flow = 10.0;
    double total = 4.0e5;
    double p = FlareCompressibleFlow.staticFromTotal(stream, flow, area, total);
    assertEquals(total, p + FlareCompressibleFlow.dynamicPressure(flow, area, stream.density(p)), 1.0e-6 * total);
  }
}

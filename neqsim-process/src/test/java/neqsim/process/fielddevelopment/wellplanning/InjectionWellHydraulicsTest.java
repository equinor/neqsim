package neqsim.process.fielddevelopment.wellplanning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.process.fielddevelopment.wellplanning.InjectionWellHydraulics.OperatingPoint;
import neqsim.process.fielddevelopment.wellplanning.InjectionWellHydraulics.Result;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Analytic-limit tests of {@link InjectionWellHydraulics}.
 *
 * @author NeqSim
 * @version 1.0
 */
public class InjectionWellHydraulicsTest {

  /**
   * Builds injection water with CPA.
   *
   * @return fluid
   */
  private static SystemInterface water() {
    SystemInterface f = new SystemSrkCPAstatoil(293.15, 100.0);
    f.addComponent("water", 1.0);
    f.setMixingRule(10);
    return f;
  }

  /**
   * Builds dry injection gas.
   *
   * @return fluid
   */
  private static SystemInterface gas() {
    SystemInterface f = new SystemSrkEos(293.15, 100.0);
    f.addComponent("methane", 0.95);
    f.addComponent("ethane", 0.05);
    f.setMixingRule("classic");
    return f;
  }

  /**
   * Flashes a clone and returns the density of the first phase.
   *
   * @param base fluid
   * @param pBar pressure in bara
   * @param tK temperature in K
   * @return density in kg/m3
   */
  private static double density(SystemInterface base, double pBar, double tK) {
    SystemInterface f = base.clone();
    f.setPressure(pBar);
    f.setTemperature(tK);
    new ThermodynamicOperations(f).TPflash();
    f.initProperties();
    return f.getPhase(0).getDensity("kg/m3");
  }

  /**
   * Static water column: bottom-hole pressure exceeds wellhead pressure by rho g H.
   */
  @Test
  public void staticWaterColumn() {
    InjectionWellHydraulics m = new InjectionWellHydraulics(water()).setMassFlowRate(0.01).setTubing(0.1, 4.5e-5)
        .setStraightWell(2000.0, 0.0, 8).setLinearTemperature(20.0, 20.0);
    Result r = m.calculateFromWellhead(100.0);
    double rho = density(water(), 100.0 + 0.5 * (r.getBottomholePressureBara() - 100.0), 293.15);
    double expected = rho * 9.80665 * 2000.0 / 1.0e5;
    assertEquals(expected, r.getBottomholePressureBara() - 100.0, 0.005 * expected);
    assertTrue(r.getFrictionLossBar() < 0.01);
    assertFalse(r.isTwoPhase());
    Result up = m.calculateFromBottomhole(r.getBottomholePressureBara());
    assertEquals(100.0, up.getWellheadPressureBara(), 0.2);
  }

  /**
   * A horizontal water line loses pressure by Darcy-Weisbach friction in the flow direction.
   */
  @Test
  public void horizontalFrictionMatchesDarcyWeisbach() {
    double d = 0.1;
    double mdot = 20.0;
    InjectionWellHydraulics m = new InjectionWellHydraulics(water()).setMassFlowRate(mdot).setTubing(d, 4.5e-5)
        .setStraightWell(1000.0, 90.0, 4).setLinearTemperature(20.0, 20.0);
    Result r = m.calculateFromWellhead(150.0);
    SystemInterface f = water();
    f.setPressure(150.0);
    f.setTemperature(293.15);
    new ThermodynamicOperations(f).TPflash();
    f.initProperties();
    double rho = f.getPhase(0).getDensity("kg/m3");
    double mu = f.getPhase(0).getViscosity("kg/msec");
    double v = mdot / rho / (Math.PI * d * d / 4.0);
    double re = rho * v * d / mu;
    double fr = Math.pow(-1.8 * Math.log10(Math.pow(4.5e-5 / d / 3.7, 1.11) + 6.9 / re), -2.0);
    double loss = fr * rho * v * v / (2.0 * d) * 1000.0 / 1.0e5;
    assertEquals(loss, 150.0 - r.getBottomholePressureBara(), 0.02 * loss);
    assertEquals(0.0, r.getGravityGainBar(), 1.0e-9);
  }

  /**
   * Gas injection: the density rises with depth, so the hydrostatic gain exceeds the constant wellhead-density
   * estimate, and matches an independent fine-step integration.
   */
  @Test
  public void gasColumnMatchesIndependentIntegration() {
    SystemInterface g = gas();
    double len = 3000.0;
    InjectionWellHydraulics m = new InjectionWellHydraulics(g).setMassFlowRate(0.5).setTubing(0.15, 4.5e-5)
        .setStraightWell(len, 0.0, 30).setLinearTemperature(20.0, 20.0);
    Result r = m.calculateFromWellhead(100.0);
    int n = 300;
    double dz = len / n;
    double p = 100.0;
    for (int i = 0; i < n; i++) {
      double tK = 293.15;
      double pm = p;
      for (int it = 0; it < 3; it++) {
        double rho = density(g, pm, tK);
        double pEnd = p + rho * 9.80665 * dz / 1.0e5;
        pm = 0.5 * (p + pEnd);
        if (it == 2) {
          p = pEnd;
        }
      }
    }
    assertEquals(p, r.getBottomholePressureBara(), 0.01 * p);
    double rhoTop = density(g, 100.0, 293.15);
    assertTrue(r.getBottomholePressureBara() - 100.0 > rhoTop * 9.80665 * len / 1.0e5 * 1.1);
    double[] dens = r.getDensityKgPerM3();
    assertTrue(dens[dens.length - 1] > 0.0);
  }

  /**
   * Cooled-rock fracture pressure reduction equals alpha E dT / (1 - nu) of the fracture gradient pressure.
   */
  @Test
  public void thermalFracturePressureReduction() {
    InjectionWellHydraulics m = new InjectionWellHydraulics(water()).setMassFlowRate(10.0).setTubing(0.1, 4.5e-5)
        .setStraightWell(2000.0, 0.0, 4).setLinearTemperature(20.0, 20.0)
        .setFractureData(0.17, 90.0, 1.0e-5, 15.0, 0.25);
    double expected = 0.17 * 2000.0 - 1.0e-5 * 15.0e9 / 0.75 * 70.0 / 1.0e5;
    assertEquals(expected, m.getEffectiveFracturePressureBara(293.15), 1.0e-9);
    assertEquals(0.17 * 2000.0, m.getEffectiveFracturePressureBara(363.15), 1.0e-9);
    Result r = m.calculateFromWellhead(100.0);
    assertEquals(m.getEffectiveFracturePressureBara(293.15), r.getFracturePressureBara(), 1.0e-9);
    assertEquals(r.getFracturePressureBara() - r.getBottomholePressureBara(), r.getFractureMarginBar(), 1.0e-9);
  }

  /**
   * Ramey thermal model in injection mode warms the fluid with depth and feeds the fluid properties.
   */
  @Test
  public void thermalModelDrivesInjectionTemperature() {
    WellboreThermalModel tm = new WellboreThermalModel().setFlowDirection(WellboreThermalModel.FlowDirection.INJECTION)
        .setSurfaceTemperatureC(5.0).setGeothermalGradient(0.035).setTotalDepth(2500.0).setMassFlowRate(20.0)
        .setInletTemperatureC(15.0);
    InjectionWellHydraulics m = new InjectionWellHydraulics(water()).setMassFlowRate(20.0).setTubing(0.1, 4.5e-5)
        .setStraightWell(2500.0, 0.0, 5).setThermalModel(tm);
    Result r = m.calculateFromWellhead(120.0);
    double[] t = r.getTemperatureK();
    assertEquals(288.15, t[0], 1.0e-9);
    assertTrue(t[t.length - 1] > t[0]);
    assertTrue(t[t.length - 1] < tm.getFormationTemperatureK(2500.0));
  }

  /**
   * Matrix operating point: at the solution the Darcy rate at the tubing bottom-hole pressure equals the injected rate,
   * the rate rises with wellhead pressure, and the fracture cap is applied when exceeded.
   */
  @Test
  public void matrixOperatingPoint() {
    InjectionWellHydraulics m = new InjectionWellHydraulics(water()).setTubing(0.1, 4.5e-5)
        .setStraightWell(2000.0, 0.0, 6).setLinearTemperature(20.0, 60.0)
        .setReservoir(200.0, 20.0, 30.0, 300.0, 0.108, 0.0).setReservoirViscosity(5.0e-4);
    OperatingPoint low = m.findOperatingPoint(30.0);
    OperatingPoint high = m.findOperatingPoint(80.0);
    assertTrue(high.getMassRateKgPerS() > low.getMassRateKgPerS());
    assertTrue(low.getBottomholePressureBara() > 200.0);
    assertEquals(low.getMassRateKgPerS(), m.matrixMassRateKgPerS(low.getBottomholePressureBara()),
        0.01 * low.getMassRateKgPerS());
    assertFalse(low.isFractureLimited());
    m.setFractureData(0.15, 90.0, 1.0e-5, 15.0, 0.25);
    OperatingPoint frac = m.findOperatingPoint(80.0);
    assertTrue(frac.isFractureLimited());
    assertTrue(frac.getCappedMassRateKgPerS() < frac.getMassRateKgPerS());
    assertFalse(frac.getWarnings().isEmpty());
    double darcy = 2.0 * Math.PI * 20.0 * 9.869233e-16 * 30.0 * (frac.getFracturePressureBara() - 200.0) * 1.0e5
        / (5.0e-4 * (Math.log(300.0 / 0.108) - 0.75));
    double rhoFrac = density(water(), frac.getFracturePressureBara(), 333.15);
    assertEquals(darcy * rhoFrac, frac.getCappedMassRateKgPerS(), 0.01 * darcy * rhoFrac);
  }

  /**
   * Builds a CO2 stream with four per cent of light gases.
   *
   * @param fluid empty fluid with the equation of state to use
   * @return fluid
   */
  private static SystemInterface impureCO2(SystemInterface fluid) {
    fluid.addComponent("CO2", 0.96);
    fluid.addComponent("nitrogen", 0.02);
    fluid.addComponent("oxygen", 0.005);
    fluid.addComponent("argon", 0.005);
    fluid.addComponent("methane", 0.007);
    fluid.addComponent("hydrogen", 0.003);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Builds pure CO2 with the GERG-2008 equation of state.
   *
   * @return fluid
   */
  private static SystemInterface pureCO2() {
    SystemInterface fluid = new SystemGERG2008Eos(278.15, 60.0);
    fluid.addComponent("CO2", 1.0);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Builds a 2000 m vertical CO2 injector.
   *
   * @param fluid injected fluid
   * @param rateKgPerS injection rate in kg/s
   * @param segments number of segments
   * @return model
   */
  private static InjectionWellHydraulics co2Well(SystemInterface fluid, double rateKgPerS, int segments) {
    return new InjectionWellHydraulics(fluid).setMassFlowRate(rateKgPerS).setTubing(0.1571, 5.0e-5)
        .setStraightWell(2000.0, 0.0, segments).setLinearTemperature(5.2, 23.4);
  }

  /**
   * A rate that the tubing cannot carry gives no bottom-hole pressure, and the depth and reason are reported.
   */
  @Test
  public void rateAboveTubingCapacityIsNotFeasible() {
    for (SystemInterface fluid : new SystemInterface[] {impureCO2(new SystemPrEos(278.15, 50.0)),
        impureCO2(new SystemGERG2008Eos(278.15, 50.0))}) {
      Result r = co2Well(fluid, 30.0, 20).calculateFromWellhead(35.0);
      assertFalse(r.isFeasible());
      assertTrue(Double.isNaN(r.getBottomholePressureBara()));
      assertTrue(Double.isNaN(r.getGravityGainBar()));
      assertTrue(Double.isNaN(r.getFrictionLossBar()));
      double depth = r.getInfeasibleDepthM();
      assertTrue(depth > 1000.0 && depth < 2000.0, "depth " + depth);
      assertTrue(r.getInfeasibleReason().contains("cannot carry this rate"), r.getInfeasibleReason());
      int lastNode = (int) Math.round(depth / 100.0);
      double[] pressure = r.getPressureBara();
      assertTrue(pressure[lastNode] > 0.5);
      assertTrue(Double.isNaN(pressure[lastNode + 1]));
      assertTrue(Double.isNaN(r.getDensityKgPerM3()[lastNode]));
      assertEquals(0, r.getPhaseCount()[lastNode]);
    }
  }

  /**
   * The cases of the same well that have a solution keep their pressures and close the pressure balance.
   */
  @Test
  public void feasibleCasesKeepTheirPressure() {
    double[][] cases = {{48.0, 207.3}, {42.0, 42.2}, {40.0, 32.2}};
    for (double[] c : cases) {
      Result r = co2Well(impureCO2(new SystemGERG2008Eos(278.15, 50.0)), 30.0, 20).calculateFromWellhead(c[0]);
      assertTrue(r.isFeasible());
      assertTrue(Double.isNaN(r.getInfeasibleDepthM()));
      assertTrue(r.getInfeasibleReason().isEmpty());
      assertEquals(c[1], r.getBottomholePressureBara(), 0.7);
      assertEquals(c[0] + r.getGravityGainBar() - r.getFrictionLossBar(), r.getBottomholePressureBara(), 1.0e-9);
    }
  }

  /**
   * Near the phase boundary the segments are iterated to convergence: 20 segments agree with 200, where three fixed
   * passes ended at the pressure floor.
   */
  @Test
  public void convergesNearThePhaseBoundary() {
    SystemInterface fluid = impureCO2(new SystemPrEos(278.15, 50.0));
    Result coarse = co2Well(fluid, 50.0, 20).calculateFromWellhead(45.0);
    Result fine = co2Well(fluid, 50.0, 200).calculateFromWellhead(45.0);
    assertTrue(coarse.isFeasible());
    assertTrue(fine.isFeasible());
    assertEquals(fine.getBottomholePressureBara(), coarse.getBottomholePressureBara(),
        0.02 * fine.getBottomholePressureBara());
  }

  /**
   * A table over pressure and rate never stops with a property error and never holds the pressure floor as data.
   */
  @Test
  public void tableHasPressuresOrNaN() {
    SystemInterface fluid = impureCO2(new SystemGERG2008Eos(278.15, 50.0));
    int infeasible = 0;
    for (double wellhead : new double[] {35.0, 45.0, 60.0}) {
      for (double rate : new double[] {1.0, 30.0, 60.0}) {
        Result r = co2Well(fluid, rate, 10).calculateFromWellhead(wellhead);
        if (r.isFeasible()) {
          assertTrue(r.getBottomholePressureBara() > 1.0);
        } else {
          assertTrue(Double.isNaN(r.getBottomholePressureBara()));
          infeasible++;
        }
      }
    }
    assertTrue(infeasible >= 2, "infeasible cases " + infeasible);
  }

  /**
   * The upward march through the density jump of a pure fluid gives the same wellhead pressure for coarse and fine
   * segments, and the pressure change equals the weight less the friction.
   */
  @Test
  public void upwardMarchSolvesTheDensityJumpOfPureCO2() {
    for (double bottomhole : new double[] {190.0, 150.0, 60.0, 40.0}) {
      Result coarse = co2Well(pureCO2(), 30.0, 20).calculateFromBottomhole(bottomhole);
      Result fine = co2Well(pureCO2(), 30.0, 200).calculateFromBottomhole(bottomhole);
      assertTrue(coarse.isFeasible());
      assertTrue(coarse.isTwoPhase());
      assertEquals(fine.getWellheadPressureBara(), coarse.getWellheadPressureBara(), 0.5);
      assertEquals(bottomhole - coarse.getGravityGainBar() + coarse.getFrictionLossBar(),
          coarse.getWellheadPressureBara(), 1.0e-3);
    }
  }

  /**
   * A bottom-hole pressure below the weight of a water column cannot lift the water to the wellhead.
   */
  @Test
  public void waterColumnThatDoesNotReachTheWellheadIsNotFeasible() {
    InjectionWellHydraulics m = new InjectionWellHydraulics(water()).setMassFlowRate(0.01).setTubing(0.1, 4.5e-5)
        .setStraightWell(2000.0, 0.0, 20).setLinearTemperature(20.0, 20.0);
    Result r = m.calculateFromBottomhole(100.0);
    assertFalse(r.isFeasible());
    assertTrue(Double.isNaN(r.getWellheadPressureBara()));
    assertEquals(100.0, r.getBottomholePressureBara(), 0.0);
    // 99.5 bar lifts water of about 1000 kg/m3 by 1014 m, so the last complete segment ends at 1000 m.
    assertEquals(1000.0, r.getInfeasibleDepthM(), 1.0e-6);
    assertTrue(r.getInfeasibleReason().contains("cannot lift the column"), r.getInfeasibleReason());
  }

  /**
   * Pressures and rates without a meaning are refused.
   */
  @Test
  public void refusesInvalidPressureAndRate() {
    InjectionWellHydraulics m = co2Well(pureCO2(), 30.0, 4);
    for (double pressure : new double[] {0.0, -5.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> m.calculateFromWellhead(pressure));
      assertThrows(IllegalArgumentException.class, () -> m.calculateFromBottomhole(pressure));
    }
    for (double rate : new double[] {-1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> m.setMassFlowRate(rate).calculateFromWellhead(60.0));
    }
    assertTrue(m.setMassFlowRate(0.0).calculateFromWellhead(60.0).isFeasible());
    assertTrue(Double.isNaN(m.matrixMassRateKgPerS(Double.NaN)));
  }

  /**
   * When the reservoir takes more than the tubing can carry, the operating point is the highest rate of the tubing and
   * says so. The reservoir data are extreme on purpose, so that the reservoir gives almost no resistance.
   */
  @Test
  public void operatingPointIsLimitedByTheTubing() {
    SystemInterface fluid = impureCO2(new SystemPrEos(278.15, 50.0));
    InjectionWellHydraulics m = co2Well(fluid, 1.0, 10).setReservoir(0.2, 500000.0, 50.0, 1000.0, 0.1, 0.0);
    OperatingPoint op = m.findOperatingPoint(35.0);
    assertTrue(op.isTubingLimited());
    assertTrue(op.getWarnings().get(0).contains("tubing cannot carry more"), op.getWarnings().toString());
    assertTrue(m.matrixMassRateKgPerS(op.getBottomholePressureBara()) > op.getMassRateKgPerS());
    assertTrue(m.setMassFlowRate(0.999 * op.getMassRateKgPerS()).calculateFromWellhead(35.0).isFeasible());
    assertFalse(m.setMassFlowRate(1.001 * op.getMassRateKgPerS()).calculateFromWellhead(35.0).isFeasible());
  }

  /**
   * The operating point search passes rates without a solution and ends where tubing and reservoir agree.
   */
  @Test
  public void operatingPointSearchPassesInfeasibleRates() {
    SystemInterface fluid = impureCO2(new SystemPrEos(278.15, 50.0));
    InjectionWellHydraulics m = co2Well(fluid, 1.0, 10).setReservoir(30.0, 300.0, 50.0, 1000.0, 0.1, 0.0);
    OperatingPoint op = m.findOperatingPoint(40.0);
    assertFalse(op.isTubingLimited());
    assertTrue(op.getWarnings().isEmpty(), op.getWarnings().toString());
    assertEquals(op.getMassRateKgPerS(), m.matrixMassRateKgPerS(op.getBottomholePressureBara()), 0.01);
  }

  /**
   * A well without a steady solution at the lowest rate has no operating point.
   */
  @Test
  public void noOperatingPointWithoutASteadySolution() {
    // A tubing of 1 mm cannot carry even the lowest rate of the search.
    InjectionWellHydraulics m = co2Well(impureCO2(new SystemPrEos(278.15, 50.0)), 1.0, 4).setTubing(1.0e-3, 5.0e-5);
    OperatingPoint op = m.findOperatingPoint(35.0);
    assertEquals(0.0, op.getMassRateKgPerS(), 0.0);
    assertTrue(Double.isNaN(op.getBottomholePressureBara()));
    assertTrue(op.getWarnings().get(0).startsWith("No operating point"), op.getWarnings().toString());
  }
}

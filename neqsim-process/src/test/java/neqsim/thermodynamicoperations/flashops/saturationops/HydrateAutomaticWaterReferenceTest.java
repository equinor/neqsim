package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.component.ComponentHydrate;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.TPHydrateFlash;

/**
 * Automatic ice/fluid selection. Experimental cases are distinct from synthetic inhibitor controls.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class HydrateAutomaticWaterReferenceTest {
  /** Counts trial updates on the caller's fluid separately from the independent verification flash. */
  private static final class CountingPressureFlash extends HydrateFormationPressureFlash {
    private static final long serialVersionUID = 1L;
    private int trialUpdates;

    /**
     * Creates a pressure calculation on an already solved state.
     *
     * @param fluid feed at a known hydrate boundary
     */
    private CountingPressureFlash(SystemInterface fluid) {
      super(fluid);
    }

    /** {@inheritDoc} */
    @Override
    public void setFug() {
      trialUpdates++;
      super.setFug();
    }
  }

  /**
   * Makes a water-rich feed. Dry gas amounts are on a ten mole basis, solution on a one kg basis.
   *
   * @param cubic true for conventional SRK, false for CPA
   * @param p pressure in bar
   * @param e ethane mole fraction of gas
   * @param c propane mole fraction of gas
   * @param meg MEG mass fraction of solution
   * @param salt NaCl mass fraction of solution
   * @return prepared system
   */
  private static SystemInterface fluid(boolean cubic, double p, double e, double c, double meg, double salt) {
    SystemInterface s = salt > 0 ? new SystemElectrolyteCPAstatoil(290, p)
        : cubic ? new SystemSrkEos(290, p) : new SystemSrkCPAstatoil(290, p);
    s.addComponent("methane", 10 * (1 - e - c));
    if (e > 0)
      s.addComponent("ethane", 10 * e);
    if (c > 0)
      s.addComponent("propane", 10 * c);
    s.addComponent("water", (1 - meg - salt) / .01801528);
    if (meg > 0)
      s.addComponent("MEG", meg / .06206784);
    if (salt > 0) {
      s.addComponent("Na+", salt / .058443);
      s.addComponent("Cl-", salt / .058443);
    }
    s.setMixingRule(cubic ? 2 : 10);
    return s;
  }

  /**
   * Asserts branch, residual and material/charge balances on a solved boundary.
   *
   * @param ops operation wrapper
   * @param ice expected branch
   */
  private static void check(ThermodynamicOperations ops, boolean ice) {
    HydrateEquilibriumDiagnostics diag = ops.getHydrateEquilibriumDiagnostics();
    assertTrue(diag.isConverged());
    assertEquals(ice, diag.isIceReference());
    assertEquals(0., diag.getHydrateResidual(), 1.e-6);
    assertEquals(0., diag.getComponentBalanceResidual(), 1.e-7);
    assertEquals(0., diag.getChargeResidual(), 1.e-8);
  }

  /**
   * Calls the public defaults on separate feeds, starting pressure away from the answer.
   *
   * @param s feed
   * @param ice expected reference
   * @return onset in K
   * @throws Exception on failure
   */
  private static double invert(SystemInterface s, boolean ice) throws Exception {
    SystemInterface reverse = s.clone();
    double p = s.getPressure();
    boolean multi = s.doMultiPhaseCheck();
    ThermodynamicOperations ops = new ThermodynamicOperations(s);
    ops.hydrateFormationTemperature();
    double t = s.getTemperature();
    check(ops, ice);
    assertEquals(p, s.getPressure());
    assertEquals(multi, s.doMultiPhaseCheck());
    reverse.setTemperature(t);
    reverse.setPressure(p * 1.4);
    ThermodynamicOperations back = new ThermodynamicOperations(reverse);
    back.hydrateFormationPressure();
    check(back, ice);
    assertEquals(p, reverse.getPressure(), p * 2.e-5);
    assertEquals(t, reverse.getTemperature());
    assertEquals(multi, reverse.doMultiPhaseCheck());
    return t;
  }

  /**
   * The standard solver must reach the 19 methane measurements without a phase hint.
   *
   * @param id measurement ID
   * @param measured temperature in K
   * @param p pressure in bar
   * @param source source ID
   * @param quality quality flag
   * @throws Exception on flash failure
   */
  @ParameterizedTest
  @CsvFileSource(resources = "methane-ice-hydrate.csv", numLinesToSkip = 1)
  void methaneIce(int id, double measured, double p, String source, String quality) throws Exception {
    double t = invert(fluid(false, p, 0, 0, 0, 0), true);
    assertEquals(measured, t, "B".equals(quality) ? 0.55 : 1.6, source + " " + id);
    assertEquals(MethaneIceHydrateEquilibrium.temperature(p), t, 0.02);
  }

  /**
   * Tables 2 and 3 of Yasuda, Ogawa and Ohmura (2010), DOI 10.1021/je900363n. Uses the final gas compositions from each
   * row. Bounds document the current bias.
   *
   * @param table original table
   * @param measured measured temperature in K
   * @param p measured absolute pressure in bar
   * @param ethane gas mole fraction
   * @param propane gas mole fraction
   * @throws Exception on flash failure
   */
  @ParameterizedTest
  @CsvFileSource(resources = "ternary-ice-hydrate.csv", numLinesToSkip = 1)
  void measuredNaturalGas(int table, double measured, double p, double ethane, double propane) throws Exception {
    for (boolean cubic : new boolean[] {false, true}) {
      SystemInterface s = fluid(cubic, p, ethane, propane, 0, 0);
      double predicted = invert(s, true);
      double tolerance = cubic ? (table == 2 ? 1.6 : 2.5) : (table == 2 ? 3.6 : 3.2);
      assertEquals(measured, predicted, tolerance);
      s.setTemperature(measured);
      ThermodynamicOperations ops = new ThermodynamicOperations(s);
      ops.hydrateFormationPressure();
      check(ops, true);
      assertEquals(p, s.getPressure(), p * (cubic ? 0.11 : 0.18));
    }
  }

  /**
   * Inhibitors retain liquid below freezing but do not preclude ice at all pressures.
   *
   * @param p absolute pressure in bar
   * @param meg MEG mass fraction
   * @param salt salt mass fraction
   * @param ice expected branch
   * @param expected numerical regression in K
   * @throws Exception on flash failure
   */
  @ParameterizedTest
  @CsvSource({"6,0,0,true,269.464", "6,0.2,0,false,266.717", "6,0,0.035,true,269.465", "6,0.2,0.035,false,263.946",
      "7.11,0,0.035,false,271.927", "2.5,0.2,0.035,true,251.914", "25,0,0,false,283.539"})
  void inhibitedNaturalGas(double p, double meg, double salt, boolean ice, double expected) throws Exception {
    assertEquals(expected, invert(fluid(false, p, .07, .03, meg, salt), ice), 0.02);
  }

  /**
   * Methane plus 5 wt% NaCl, experimental liquid branch, Table 5 of PMC7655815.
   *
   * @param p pressure in bar
   * @param t temperature in K
   * @throws Exception on flash failure
   */
  @ParameterizedTest
  @CsvSource({"111.6,285.22", "100.1,284.25", "78.1,281.91", "67.5,281.01", "59.7,279.69"})
  void measuredSalt(double p, double t) throws Exception {
    assertEquals(t, invert(fluid(false, p, 0, 0, 0, .05), false), 1.0);
  }

  /**
   * A continuous change of slope near the model crossover, with no stale branch after reuse.
   *
   * @throws Exception on flash failure
   */
  @Test
  void crossesBothWays() throws Exception {
    SystemInterface s = fluid(false, 25, 0, 0, 0, 0);
    ThermodynamicOperations ops = new ThermodynamicOperations(s);
    for (double p : new double[] {25.5, 26, 25.5}) {
      s.setPressure(p);
      ops.hydrateFormationTemperature(290.0);
      check(ops, p < 26);
      assertEquals(273., s.getTemperature(), 0.25);
    }
    s.setTemperature(272.9);
    s.setPressure(10.0);
    ops.hydrateFormationPressure();
    check(ops, true);
    double p = s.getPressure();
    s.setPressure(100.0);
    ops.hydrateFormationPressure();
    assertEquals(p, s.getPressure(), 1.e-5);
  }

  /**
   * Additional KCl or CaCl2 in neutral MEG/NaCl brine, at ice and fluid boundaries.
   *
   * @param ion additional cation
   * @param chlorides moles of chloride per mole of cation
   * @param expected temperature at 6 bara
   * @throws Exception on flash failure
   */
  @Tag("slow")
  @ParameterizedTest
  @CsvSource({"K+,1,264.242", "Ca++,2,264.062"})
  void mixedSalts(String ion, int chlorides, double expected) throws Exception {
    for (double p : new double[] {2.5, 6.0}) {
      SystemInterface s = fluid(false, p, .07, .03, .20, .03);
      s.addComponent(ion, .07);
      s.addComponent("Cl-", chlorides * .07);
      s.setMixingRule(10);
      assertEquals(p == 2.5 ? 251.914 : expected, invert(s, p == 2.5), .02);
    }
  }

  /**
   * The regular operations return immutable results with the selected host and competing water phase.
   *
   * @throws Exception on flash failure
   */
  @Test
  void reportsBothSelectionsOnPublicResult() throws Exception {
    SystemInterface s = fluid(false, 9.71, 0, 0, 0, 0);
    ThermodynamicOperations ops = new ThermodynamicOperations(s);
    assertThrows(IllegalStateException.class, ops::getHydrateEquilibriumDiagnostics);
    ops.hydrateFormationTemperature();
    HydrateEquilibriumDiagnostics binary = ops.getHydrateEquilibriumDiagnostics();
    assertEquals(HydrateEquilibriumDiagnostics.WaterReference.ICE_IH, binary.getWaterReference());
    assertEquals(1, binary.getHydrateStructure());
    assertEquals(244.41, binary.getTemperature(), 0.02);
    assertEquals(9.71, binary.getPressure(), 1.e-10);
    s.setTemperature(285.9);
    ops.hydrateFormationPressure();
    HydrateEquilibriumDiagnostics warm = ops.getHydrateEquilibriumDiagnostics();
    assertEquals(HydrateEquilibriumDiagnostics.WaterReference.AQUEOUS_WATER, warm.getWaterReference());
    assertEquals(1, warm.getHydrateStructure());
    assertEquals(9.71, binary.getPressure(), 1.e-10);
    ops.TPflash();
    assertThrows(IllegalStateException.class, ops::getHydrateEquilibriumDiagnostics);
    ThermodynamicOperations mix = new ThermodynamicOperations(fluid(false, 6, .07, .03, .2, .035));
    mix.hydrateFormationTemperature();
    assertEquals(2, mix.getHydrateEquilibriumDiagnostics().getHydrateStructure());
    assertEquals(HydrateEquilibriumDiagnostics.WaterReference.AQUEOUS_WATER,
        mix.getHydrateEquilibriumDiagnostics().getWaterReference());
  }

  /**
   * The one-call results are synchronous and remain valid when the facade runs another operation.
   *
   * @throws Exception on flash failure
   */
  @Test
  void returnsBoundaryDiagnosticsDirectly() throws Exception {
    SystemInterface fluid = fluid(false, 9.71, 0, 0, 0, 0);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.setRunAsThread(true);
    HydrateEquilibriumDiagnostics onset = ops.hydrateFormationTemperatureWithDiagnostics();
    assertTrue(onset.isConverged());
    assertEquals(244.41, onset.getTemperature(), 0.02);
    assertEquals(HydrateEquilibriumDiagnostics.WaterReference.ICE_IH, onset.getWaterReference());
    assertEquals(1, onset.getHydrateStructure());
    fluid.setPressure(15.0);
    HydrateEquilibriumDiagnostics inverse = ops.hydrateFormationPressureWithDiagnostics();
    assertTrue(inverse.isConverged());
    assertEquals(9.71, inverse.getPressure(), 0.001);
    assertEquals(onset.getTemperature(), inverse.getTemperature());
    assertEquals(inverse, ops.getHydrateEquilibriumDiagnostics());
    assertEquals(9.71, onset.getPressure());
    assertTrue(ops.isRunAsThread());
  }

  /** Explicit fluid continuation is available for metastable experiments. */
  @Test
  void fluidOnlyOptOut() {
    SystemInterface s = fluid(false, 9.71, 0, 0, 0, 0);
    HydrateFormationTemperatureFlash flash = new HydrateFormationTemperatureFlash(s);
    flash.setFluidReferenceOnly(true);
    flash.run();
    assertTrue(flash.isConverged());
    assertFalse(flash.getDiagnostics().isIceReference());
    assertEquals(263.48, s.getTemperature(), 0.02);
    flash.setFluidReferenceOnly(false);
    flash.run();
    assertTrue(flash.getDiagnostics().isIceReference());
    assertEquals(244.41, s.getTemperature(), 0.02);
  }

  /** A cold initial guess is allowed, but an ice root below the calibration domain is not. */
  @Test
  void rejectsExtrapolatedIceRoot() {
    SystemInterface s = fluid(false, 5, 0, 0, 0, 0);
    HydrateFormationTemperatureFlash flash = new HydrateFormationTemperatureFlash(s);
    assertThrows(IllegalStateException.class, flash::run);
    assertFalse(flash.isConverged());
    assertTrue(Double.isNaN(s.getTemperature()));
  }

  /** A failed pressure search must not return a plausible last trial. */
  @Test
  void noBracketFails() {
    SystemInterface s = fluid(false, 30, 0, 0, 0, 0);
    s.setTemperature(340.0);
    HydrateFormationPressureFlash flash = new HydrateFormationPressureFlash(s);
    assertThrows(IllegalStateException.class, flash::run);
    assertFalse(flash.isConverged());
    assertEquals(340., s.getTemperature());
    assertEquals(30., s.getPressure());
  }

  /**
   * Gas water supplies the host chemical potential without bulk water or ice. Follow the boundary into a finite
   * gas/hydrate split and independently check host fugacity, guest incorporation and each material balance.
   *
   * @param mixed true for 90/7/3 methane/ethane/propane, false for pure methane
   * @param ppm feed water in mole ppm
   * @param expected onset temperature in kelvin at 100 bara
   * @param structure expected structure (1 = sI, 2 = sII)
   * @throws Exception if the boundary cannot be verified
   */
  @ParameterizedTest
  @CsvSource({"false,50,265.97756,1", "true,50,267.58768,2", "true,100,276.32264,2"})
  void gasWaterAtOnsetAndInFiniteHydrate(boolean mixed, double ppm, double expected, int structure) throws Exception {
    double w = ppm * 1.e-6;
    SystemInterface feed = new SystemSrkCPAstatoil(275.0, 100.0);
    feed.addComponent("methane", (1.0 - w) * (mixed ? .90 : 1.0));
    if (mixed) {
      feed.addComponent("ethane", (1.0 - w) * .07);
      feed.addComponent("propane", (1.0 - w) * .03);
    }
    feed.addComponent("water", w);
    feed.setMixingRule(10);
    SystemInterface fluid = feed.clone();
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.hydrateFormationTemperature();
    HydrateEquilibriumDiagnostics onset = ops.getHydrateEquilibriumDiagnostics();
    check(ops, false);
    assertEquals(expected, onset.getTemperature(), .005);
    fluid.setPressure(110.0);
    ops.hydrateFormationPressure();
    check(ops, false);
    HydrateEquilibriumDiagnostics inverse = ops.getHydrateEquilibriumDiagnostics();
    assertEquals(100.0, inverse.getPressure(), .001);
    CountingPressureFlash warmStart = new CountingPressureFlash(fluid);
    warmStart.run();
    HydrateEquilibriumDiagnostics repeated = warmStart.getDiagnostics();
    assertTrue(repeated.isConverged());
    assertEquals(1, warmStart.trialUpdates);
    assertEquals(inverse.getPressure(), repeated.getPressure(), 1.e-8);
    assertEquals(inverse.getWaterReference(), repeated.getWaterReference());
    assertEquals(structure, repeated.getHydrateStructure());
    for (HydrateEquilibriumDiagnostics result : new HydrateEquilibriumDiagnostics[] {onset, inverse}) {
      assertEquals(HydrateEquilibriumDiagnostics.WaterReference.GAS_WATER, result.getWaterReference());
      assertEquals(structure, result.getHydrateStructure());
      assertEquals(java.util.Collections.singletonList("GAS"), result.getPhaseTypes());
    }
    double onsetK = onset.getTemperature();
    for (int deltaK : new int[] {-2, 2}) {
      fluid = feed.clone();
      fluid.setTemperature(onsetK + deltaK);
      ops = new ThermodynamicOperations(fluid);
      ops.gasHydrateTPflash();
      TPHydrateFlash tp = (TPHydrateFlash) ops.getOperation();
      assertTrue(tp.isConverged());
      assertEquals(deltaK < 0, tp.isHydrateFormed());
      assertTrue(fluid.hasPhaseType(PhaseType.GAS));
      assertEquals(deltaK < 0 ? 2 : 1, fluid.getNumberOfPhases());
      if (deltaK > 0) {
        assertEquals(0.0, tp.getHydrateFraction());
        continue;
      }
      assertTrue(fluid.hasPhaseType(PhaseType.HYDRATE));
      assertEquals(structure, tp.getStableHydrateStructure());
      assertEquals(0.0, tp.getLastResidual(), 1.e-6);
      PhaseInterface gas = fluid.getPhase(PhaseType.GAS);
      PhaseInterface hydrate = fluid.getPhase(PhaseType.HYDRATE);
      ComponentHydrate host = (ComponentHydrate) hydrate.getComponent("water");
      double gasWater = gas.getFugacity("water");
      assertTrue(gasWater < new HydrateWaterReference().iceFugacity(fluid));
      assertEquals(gasWater, host.getFugacityCoefficient() * fluid.getPressure(), gasWater * 1.e-5);
      double beta = tp.getHydrateFraction();
      assertTrue(beta > 0.0 && beta < w / host.getx());
      assertTrue(gas.getComponent("water").getx() > 0.0);
      for (int i = 0; i < gas.getNumberOfComponents(); i++) {
        double xi = hydrate.getComponent(i).getx();
        double zi = feed.getPhase(0).getComponent(i).getNumberOfmoles();
        assertEquals(zi, (1.0 - beta) * gas.getComponent(i).getx() + beta * xi, 1.e-9);
        String name = hydrate.getComponent(i).getComponentName();
        if (!name.equals("water")) {
          double loading = 0.0;
          for (int cage = 0; cage < 2; cage++) {
            loading += host.getCavprwat(structure - 1, cage) * tp.getCavityOccupancy(name, structure, cage);
          }
          assertTrue(loading > 0.0);
          assertEquals(loading, xi / host.getx(), 1.e-5);
        }
      }
    }
  }
}

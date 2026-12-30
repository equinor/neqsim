package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemEOSCGEos;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemUMRPRUMCEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Qualification tests for incipient phase appearance and disappearance.
 *
 * <p>
 * The synthetic SRK case requires the supplementary stability trial to retain a tiny vapour phase. The synthetic
 * UMR-PRU case requires a sub-residual TPD trial not to replace a stable single-phase solution. These are deterministic
 * numerical regressions, not experimental PVT validation.
 * </p>
 */
class TPflashIncipientPhaseStabilityTest {
  private static final String[] SRK_COMPONENTS = {"methane", "ethane", "propane", "n-butane"};
  private static final double[] SRK_FEED = {0.5833884211682981, 0.16475359157041228, 0.19866217294783825,
      0.053195814313451245};
  private static final double SRK_REFERENCE_TEMPERATURE_K = 253.46685189059752;
  private static final double SRK_REFERENCE_PRESSURE_BARA = 77.53775411226596;

  private static final String[] UMR_PRU_COMPONENTS = {"methane", "ethane", "n-pentane", "nC16"};
  private static final double[] UMR_PRU_FEED = {0.416683, 0.17522, 0.358009, 0.0500888};
  private static final double UMR_PRU_REFERENCE_TEMPERATURE_K = 293.15;
  // 0.093 mbar below the UMR-PRU-MC bubble pressure of this feed (90.92870995 bara with the Equinor parameter set).
  private static final double UMR_PRU_REFERENCE_PRESSURE_BARA = 90.92861701;
  private static final double UMR_PRU_NEARBY_PRESSURE_BARA = 91.394;

  private static final double NORMALIZATION_TOLERANCE = 3.0e-12;
  private static final double MATERIAL_BALANCE_TOLERANCE = 1.0e-10;
  private static final double FUGACITY_TOLERANCE = 1.0e-8;

  /**
   * Keeps model selection in the thermodynamic system implementations and prevents accidental activation for
   * unqualified EOS variants.
   */
  @Test
  void directTpdSeedCapabilityIsModelOwned() {
    SystemGERG2008Eos standardGerg = new SystemGERG2008Eos(300.0, 32.35);
    assertTrue(standardGerg.supportsDirectTpdStabilitySeed());

    SystemGERG2008Eos hydrogenGerg = new SystemGERG2008Eos(300.0, 32.35);
    hydrogenGerg.useHydrogenEnhancedModel();
    assertFalse(hydrogenGerg.supportsDirectTpdStabilitySeed());

    SystemGERG2008Eos ammoniaGerg = new SystemGERG2008Eos(300.0, 32.35);
    ammoniaGerg.useAmmoniaExtendedModel();
    assertFalse(ammoniaGerg.supportsDirectTpdStabilitySeed());

    assertTrue(new SystemEOSCGEos(288.15, 75.03).supportsDirectTpdStabilitySeed());
    assertTrue(new SystemPrEos(298.55, 73.71).supportsDirectTpdStabilitySeed());
    assertTrue(new SystemSrkEos(298.55, 73.71).supportsDirectTpdStabilitySeed());
    assertFalse(new SystemSrkCPAstatoil(298.55, 73.71).supportsDirectTpdStabilitySeed());
    assertFalse(new SystemUMRPRUMCEos(298.55, 73.71).supportsDirectTpdStabilitySeed());
  }

  /**
   * A small Newton update can conceal a large fugacity mismatch on this near-critical isotherm. Compare fresh flashes
   * with a reverse sweep, using the independent log-K and Rachford-Rice solve reported on PR 6016 (comment 7772058398)
   * as a check against the trivial or phase-swapped solution.
   */
  @Test
  void nearCriticalCarbonDioxideClosesFugacitiesAcrossPressureSweep() {
    double[] fractions = new double[37];
    double previous = 1.0;
    for (int point = 0; point < fractions.length; point++) {
      double pressure = (79600 + 25 * point) / 1000.0;
      SystemInterface fluid = flash(carbonDioxideMixture(pressure));
      String label = "fresh at " + pressure + " bara";
      assertEquals(2, fluid.getNumberOfPhases(), label);
      assertClosedState(fluid, label);
      double vapor = fluid.getBeta(findPhase(fluid, PhaseType.GAS));
      assertTrue(vapor < previous, label);
      fractions[point] = vapor;
      previous = vapor;
    }
    assertEquals(0.48732009, fractions[4], 1.0e-7, "79.700 bara");
    assertEquals(0.38858652, fractions[16], 1.0e-7, "80.000 bara");
    assertEquals(0.35409549, fractions[20], 1.0e-7, "80.100 bara");

    SystemInterface reused = carbonDioxideMixture(80.5);
    for (int point = fractions.length - 1; point >= 0; point--) {
      double pressure = (79600 + 25 * point) / 1000.0;
      reused.setPressure(pressure);
      flash(reused);
      String label = "reverse at " + pressure + " bara";
      assertEquals(2, reused.getNumberOfPhases(), label);
      assertClosedState(reused, label);
      assertEquals(fractions[point], reused.getBeta(findPhase(reused, PhaseType.GAS)), 1.0e-7, label);
    }
  }

  /**
   * Build the dry SRK feed from the numerical reproduction in NeqSim-Colab issue 359, part B.
   *
   * @param pressure absolute pressure in bara
   * @return a fresh unflashed fluid
   */
  private SystemInterface carbonDioxideMixture(double pressure) {
    SystemSrkEos fluid = new SystemSrkEos(301.48, pressure);
    fluid.addComponent("CO2", 96.0);
    fluid.addComponent("nitrogen", 1.5);
    fluid.addComponent("hydrogen", 1.5);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule(2);
    // The reference values were calculated with this parameter. The database value has changed since then.
    fluid.setBinaryInteractionParameter("CO2", "hydrogen", 0.0362);
    return fluid;
  }

  /** An absent heavy component must not seed a spurious split or change the inventory of a stable gas. */
  @Test
  void supplementaryStabilityPreservesZeroInventory() {
    SystemInterface fluid = new SystemSrkEos(272.5, 100.0);
    fluid.addComponent("n-heptane", 0.0);
    fluid.addComponent("methane", 940.0);
    fluid.addComponent("n-butane", 60.0);
    fluid.setMixingRule("classic");
    fluid.useVolumeCorrection(false);
    fluid.setMultiPhaseCheck(true);
    flash(fluid);
    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(PhaseType.GAS, fluid.getPhase(0).getType());
    assertEquals(1000.0, fluid.getTotalNumberOfMoles(), 1.0e-12);
    assertEquals(0.0, fluid.getPhase(0).getComponent("n-heptane").getx(), 0.0);
    assertClosedState(fluid, "zero n-heptane");
  }

  /**
   * Sweep both SRK bubble boundaries from issue 6015, including the published separator flow checks.
   *
   * @throws Exception if the independent saturation calculation fails
   */
  @Test
  void srkVaporDisappearsContinuouslyIntoLiquid() throws Exception {
    checkBubbleSweep(188.98, 0.67321748, "propane", 29.53806685, new double[] {29.528, 29.533, 29.537},
        new double[] {0.527, 0.265, 0.056});
    checkBubbleSweep(200.56, 0.695, "CO2", 44.33541842,
        new double[] {43.89206424, 43.98073507, 44.06940591, 44.15807675, 44.31325071},
        new double[] {77.798, 62.672, 47.339, 31.789, 4.026});
  }

  /**
   * Check fugacities, material balance and actual mass routing across saturation. The boundary is calculated
   * independently of the TP flash. Gas rates are rounded numerical regressions for the 1000 kg/h feed.
   *
   * @param temperature temperature in K
   * @param methane methane mole fraction
   * @param other second component
   * @param expectedBubble approximate bubble pressure in bara
   * @param pressures increasing sub-bubble pressures in bara
   * @param expectedGas gas outlet rates in kg/h
   * @throws Exception if the saturation calculation fails
   */
  private void checkBubbleSweep(double temperature, double methane, String other, double expectedBubble,
      double[] pressures, double[] expectedGas) throws Exception {
    SystemInterface fluid = binary(temperature, 0.9 * expectedBubble, methane, other);
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    double bubble = fluid.getPressure();
    assertEquals(expectedBubble, bubble, 1e-5);
    double previous = 1000.0;
    double[] offsets = {-0.001, -1e-5, 0.0, 0.09};
    for (int i = 0; i < pressures.length + offsets.length; i++) {
      double pressure = i < pressures.length ? pressures[i] : bubble + offsets[i - pressures.length];
      String label = other + " at " + pressure + " bara";
      Stream feed = new Stream("feed", binary(temperature, pressure, methane, other));
      feed.setFlowRate(1000.0, "kg/hr");
      feed.run();
      assertClosedState(feed.getFluid(), label);
      Separator separator = new Separator("separator", feed);
      separator.run();
      double gas = separator.getGasOutStream().getFlowRate("kg/hr");
      assertEquals(1000.0, gas + separator.getLiquidOutStream().getFlowRate("kg/hr"), 1e-6, label);
      if (pressure < bubble) {
        assertEquals(2, feed.getFluid().getNumberOfPhases(), label);
        assertTrue(gas > 0.0 && gas < previous, label);
        if (i < expectedGas.length) {
          assertEquals(expectedGas[i], gas, 0.002, label);
        }
      } else {
        assertEquals(1, feed.getFluid().getNumberOfPhases(), label);
        assertEquals(PhaseType.OIL, feed.getFluid().getPhase(0).getType(), label);
        assertEquals(0.0, gas, 1e-9, label);
      }
      previous = gas;
    }
  }

  /**
   * Reuse the same feed on both sides of the dew point, then return to the original pressure.
   *
   * @throws Exception if the dew pressure calculation fails
   */
  @Test
  void srkDewCrossingRecoversSmallLiquid() throws Exception {
    SystemInterface fluid = binary(250.0, 5.0, 0.9, "propane");
    new ThermodynamicOperations(fluid).dewPointPressureFlash();
    double dew = fluid.getPressure();
    assertEquals(32.076, dew, 0.001);
    for (double offset : new double[] {0.001, -0.001, 0.001}) {
      fluid.setPressure(dew + offset);
      flash(fluid);
      assertClosedState(fluid, "dew pressure offset " + offset);
      assertEquals(offset > 0.0 ? 2 : 1, fluid.getNumberOfPhases());
      assertEquals(offset > 0.0 ? 0.999997308 : 1.0, fluid.getBeta(findPhase(fluid, PhaseType.GAS)), 1e-8);
    }
  }

  /** Absent components have zero inventory, including when a second-order step would evaluate log(0). */
  @Test
  void zeroInventoryDoesNotChangeBubblePointSplit() {
    SystemInterface reference = flash(binary(200.56, 44.06940591, 0.695, "CO2"));
    SystemInterface padded = binary(200.56, 44.06940591, 0.695, "CO2");
    padded.addComponent("nitrogen", 0.0);
    padded.setMixingRule("classic");
    flash(padded);
    assertEquals(2, padded.getNumberOfPhases());
    assertClosedState(padded, "zero nitrogen");
    assertEquals(reference.getBeta(findPhase(reference, PhaseType.GAS)),
        padded.getBeta(findPhase(padded, PhaseType.GAS)), 1e-8);
    for (int phase = 0; phase < 2; phase++) {
      assertEquals(0.0, padded.getPhase(phase).getComponent("nitrogen").getx(), 1e-20);
    }
  }

  /**
   * Creates the methane binaries used in the SRK pressure sweeps.
   *
   * @param temperature temperature in K
   * @param pressure absolute pressure in bar
   * @param methane methane mole fraction
   * @param other second component
   * @return unflashed SRK system with classic mixing
   */
  private SystemInterface binary(double temperature, double pressure, double methane, String other) {
    SystemInterface fluid = new SystemSrkEos(temperature, pressure);
    fluid.addComponent("methane", methane);
    fluid.addComponent(other, 1.0 - methane);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Checks the GERG bubble sweep and EOS-CG bubble crossing reported in issue 5879.
   */
  @Test
  void defaultFlashRetainsIncipientVapor() {
    assertBoundary(new SystemGERG2008Eos(300.0, 32.30), 0.504, 0.004457);
    assertBoundary(new SystemGERG2008Eos(300.0, 32.35), 0.504, 0.002096);
    assertBoundary(new SystemGERG2008Eos(300.0, 32.38), 0.504, 0.000674);
    assertBoundary(new SystemGERG2008Eos(300.0, 32.42), 0.504, 0.0);
    assertBoundary(new SystemEOSCGEos(288.15, 75.03), 0.945, 0.001232);
    assertBoundary(new SystemEOSCGEos(288.15, 75.10), 0.945, 0.0);
  }

  /**
   * Checks the GERG and PR dew crossings for the same gas at 73.71 bara.
   */
  @Test
  void defaultFlashRetainsIncipientLiquid() {
    assertBoundary(new SystemGERG2008Eos(298.55, 73.71), 0.95, 0.930132);
    assertBoundary(new SystemGERG2008Eos(298.60, 73.71), 0.95, 0.946372);
    assertBoundary(new SystemGERG2008Eos(298.90, 73.71), 0.95, 1.0);
    assertBoundary(new SystemPrEos(298.55, 73.71), 0.95, 0.988073);
    assertBoundary(new SystemPrEos(298.60, 73.71), 0.95, 1.0);
  }

  /**
   * Identifies vapor by density since the ordering can change across a boundary.
   *
   * @param fluid fresh model at the requested state
   * @param co2 carbon dioxide mole fraction
   * @param vapor expected vapor fraction from issue 5879 or the corresponding multiphase calculation
   */
  private void assertBoundary(SystemInterface fluid, double co2, double vapor) {
    double temperature = fluid.getTemperature();
    double pressure = fluid.getPressure();
    fluid.addComponent("CO2", co2);
    if (co2 == 0.504) {
      fluid.addComponent("i-pentane", 0.496);
    } else if (co2 == 0.945) {
      fluid.addComponent("nitrogen", 0.055);
    } else {
      fluid.addComponent("hydrogen", 0.02);
      fluid.addComponent("nitrogen", 0.02);
      fluid.addComponent("methane", 0.01);
    }
    fluid.setMixingRule("classic");
    if (fluid.hasComponent("hydrogen")) {
      // The reference values were calculated with this parameter. The database value has changed since then.
      fluid.setBinaryInteractionParameter("CO2", "hydrogen", 0.0362);
    }
    fluid.setMultiPhaseCheck(false);
    flash(fluid);
    String label = fluid.getModelName() + " " + temperature + " K " + pressure + " bara";
    assertEquals(temperature, fluid.getTemperature(), 1.0e-10, label);
    assertEquals(pressure, fluid.getPressure(), 1.0e-10, label);
    assertEquals(vapor > 0.0 && vapor < 1.0 ? 2 : 1, fluid.getNumberOfPhases(), label);
    assertClosedState(fluid, label);
    if (fluid.getNumberOfPhases() == 2) {
      int gas = fluid.getPhase(0).getDensity() < fluid.getPhase(1).getDensity() ? 0 : 1;
      assertEquals(vapor, fluid.getBeta(gas), 5.0e-6, label);
    }
  }

  /**
   * The supplementary stability diagnostic must retain the closed incipient-vapour solution.
   */
  @Test
  void supplementaryStabilityTrialRetainsIncipientVapor() {
    SystemInterface ordinary = createSrk(SRK_REFERENCE_TEMPERATURE_K, SRK_REFERENCE_PRESSURE_BARA, false);
    TPflash ordinaryFlash = new TPflash(ordinary);
    ordinaryFlash.run();
    ordinary.init(3);

    SystemInterface multiphase = flash(createSrk(SRK_REFERENCE_TEMPERATURE_K, SRK_REFERENCE_PRESSURE_BARA, true));

    assertEquals("unstable - supplementary stability trial", ordinaryFlash.getLastStabilityOutcome());
    assertEquals(2, ordinary.getNumberOfPhases());
    assertTrue(ordinary.hasPhaseType(PhaseType.GAS));
    assertTrue(ordinary.hasPhaseType(PhaseType.OIL));
    // Independent 60/80-digit SRK equation solution; see incipient-srk-reference/reproduce.py.
    assertEquals(3.508682096277057e-5, ordinary.getBeta(findPhase(ordinary, PhaseType.GAS)), 1.0e-10);
    assertClosedState(ordinary, "ordinary incipient vapour");
    assertClosedState(multiphase, "multiphase incipient vapour");
    // Both paths meet the independent beta and closure checks above. Allow the observed
    // Java 8/21 rounding spread after normalizing the approximately 3.5e-5 vapour fraction.
    assertEquivalentState(ordinary, multiphase, 1.0e-8, "incipient-vapour algorithm agreement");

    SystemInterface previous = ordinary.clone();
    ordinaryFlash.run();
    ordinary.init(3);
    assertEquivalentState(previous, ordinary, 2.0e-9, "incipient-vapour deterministic repeat");
  }

  /**
   * The UMR-PRU paths must agree at the closed nearby single-phase states.
   */
  @Test
  void subResidualTpdDoesNotOverrideExistingUmrPruSolution() {
    for (double pressureBara : new double[] {UMR_PRU_REFERENCE_PRESSURE_BARA, UMR_PRU_NEARBY_PRESSURE_BARA}) {
      SystemInterface ordinary = flash(createUmrPru(UMR_PRU_REFERENCE_TEMPERATURE_K, pressureBara, false));
      SystemInterface multiphase = flash(createUmrPru(UMR_PRU_REFERENCE_TEMPERATURE_K, pressureBara, true));

      assertEquals(1, ordinary.getNumberOfPhases(), "ordinary topology at " + pressureBara + " bara");
      assertEquals(1, multiphase.getNumberOfPhases(), "multiphase topology at " + pressureBara + " bara");
      assertClosedState(ordinary, "ordinary UMR-PRU at " + pressureBara + " bara");
      assertClosedState(multiphase, "multiphase UMR-PRU at " + pressureBara + " bara");
      assertEquivalentState(ordinary, multiphase, 1.0e-11, "UMR-PRU algorithm agreement at " + pressureBara + " bara");
    }
  }

  /**
   * Poor beta estimates must recover the same incipient and single-phase endpoints.
   */
  @Test
  void poorInitializationRecoversReferenceEndpoints() {
    SystemInterface srkReference = flash(createSrk(SRK_REFERENCE_TEMPERATURE_K, SRK_REFERENCE_PRESSURE_BARA, true));
    SystemInterface srkPoor = createSrk(SRK_REFERENCE_TEMPERATURE_K, SRK_REFERENCE_PRESSURE_BARA, true);
    setPoorBetaEstimate(srkPoor);
    flash(srkPoor);
    assertEquivalentState(srkReference, srkPoor, 1.0e-8, "SRK poor beta initialization");

    SystemInterface umrPruReference = flash(
        createUmrPru(UMR_PRU_REFERENCE_TEMPERATURE_K, UMR_PRU_REFERENCE_PRESSURE_BARA, true));
    SystemInterface umrPruPoor = createUmrPru(UMR_PRU_REFERENCE_TEMPERATURE_K, UMR_PRU_REFERENCE_PRESSURE_BARA, true);
    setPoorBetaEstimate(umrPruPoor);
    flash(umrPruPoor);
    assertEquivalentState(umrPruReference, umrPruPoor, 1.0e-8, "UMR-PRU poor beta initialization");
  }

  /**
   * Reused changed and returned states must match fresh calculations for both boundary roles.
   */
  @Test
  void changedReturnedAndRepeatedStatesRemainContinuous() {
    SystemInterface srkReference = flash(createSrk(SRK_REFERENCE_TEMPERATURE_K, SRK_REFERENCE_PRESSURE_BARA, true));
    SystemInterface reusedSrk = srkReference.clone();

    reusedSrk.setPressure(77.7, "bara");
    flash(reusedSrk);
    SystemInterface freshSrk = flash(createSrk(SRK_REFERENCE_TEMPERATURE_K, 77.7, true));
    assertEquivalentState(freshSrk, reusedSrk, 1.0e-8, "changed SRK state");

    reusedSrk.setPressure(SRK_REFERENCE_PRESSURE_BARA, "bara");
    flash(reusedSrk);
    assertEquivalentState(srkReference, reusedSrk, 1.0e-8, "returned SRK state");

    SystemInterface previousSrk = reusedSrk.clone();
    flash(reusedSrk);
    assertEquivalentState(previousSrk, reusedSrk, 1.0e-10, "repeated SRK state");

    SystemInterface umrPruReference = flash(
        createUmrPru(UMR_PRU_REFERENCE_TEMPERATURE_K, UMR_PRU_REFERENCE_PRESSURE_BARA, true));
    SystemInterface reusedUmrPru = umrPruReference.clone();

    reusedUmrPru.setPressure(UMR_PRU_NEARBY_PRESSURE_BARA, "bara");
    flash(reusedUmrPru);
    SystemInterface freshUmrPru = flash(
        createUmrPru(UMR_PRU_REFERENCE_TEMPERATURE_K, UMR_PRU_NEARBY_PRESSURE_BARA, true));
    assertEquivalentState(freshUmrPru, reusedUmrPru, 1.0e-8, "changed UMR-PRU state");

    reusedUmrPru.setPressure(UMR_PRU_REFERENCE_PRESSURE_BARA, "bara");
    flash(reusedUmrPru);
    assertEquivalentState(umrPruReference, reusedUmrPru, 1.0e-8, "returned UMR-PRU state");

    SystemInterface previousUmrPru = reusedUmrPru.clone();
    flash(reusedUmrPru);
    assertEquivalentState(previousUmrPru, reusedUmrPru, 1.0e-10, "repeated UMR-PRU state");
  }

  private SystemInterface createSrk(double temperatureK, double pressureBara, boolean multiphaseCheck) {
    SystemInterface system = new SystemSrkEos(temperatureK, pressureBara);
    for (int component = 0; component < SRK_COMPONENTS.length; component++) {
      system.addComponent(SRK_COMPONENTS[component], SRK_FEED[component]);
    }
    system.setMixingRule("classic");
    system.setMultiPhaseCheck(multiphaseCheck);
    return system;
  }

  private SystemInterface createUmrPru(double temperatureK, double pressureBara, boolean multiphaseCheck) {
    SystemInterface system = new SystemUMRPRUMCEos(temperatureK, pressureBara);
    for (int component = 0; component < UMR_PRU_COMPONENTS.length; component++) {
      system.addComponent(UMR_PRU_COMPONENTS[component], UMR_PRU_FEED[component]);
    }
    system.setMixingRule("classic");
    system.setTotalFlowRate(4.925e-7, "kg/sec");
    system.setMultiPhaseCheck(multiphaseCheck);
    return system;
  }

  private SystemInterface flash(SystemInterface system) {
    new ThermodynamicOperations(system).TPflash();
    system.init(3);
    return system;
  }

  private void setPoorBetaEstimate(SystemInterface system) {
    system.init(0);
    assertTrue(system.getNumberOfPhases() >= 2, "poor initialization requires two phase slots");
    system.setBeta(0, 1.0e-12);
    system.setBeta(1, 1.0 - 1.0e-12);
  }

  private void assertClosedState(SystemInterface system, String label) {
    int componentCount = system.getPhase(0).getNumberOfComponents();
    double betaTotal = 0.0;
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      double beta = system.getBeta(phase);
      assertTrue(Double.isFinite(beta) && beta > 0.0 && beta <= 1.0, label + " beta " + phase);
      betaTotal += beta;

      double compositionTotal = 0.0;
      for (int component = 0; component < componentCount; component++) {
        double composition = system.getPhase(phase).getComponent(component).getx();
        assertTrue(Double.isFinite(composition) && composition >= 0.0 && composition <= 1.0,
            label + " composition " + phase + "/" + component);
        compositionTotal += composition;
      }
      assertEquals(1.0, compositionTotal, NORMALIZATION_TOLERANCE, label + " composition normalization " + phase);
      assertTrue(Double.isFinite(system.getPhase(phase).getZ()) && system.getPhase(phase).getZ() > 0.0,
          label + " compressibility " + phase);
    }
    assertEquals(1.0, betaTotal, NORMALIZATION_TOLERANCE, label + " beta normalization");

    double materialResidual = maximumComponentMaterialBalanceResidual(system);
    assertTrue(materialResidual < MATERIAL_BALANCE_TOLERANCE, label + " material-balance residual " + materialResidual);

    if (system.getNumberOfPhases() == 1) {
      assertEquals(1.0, system.getBeta(0), NORMALIZATION_TOLERANCE, label + " single-phase beta");
      for (int component = 0; component < componentCount; component++) {
        assertEquals(system.getPhase(0).getComponent(component).getz(),
            system.getPhase(0).getComponent(component).getx(), MATERIAL_BALANCE_TOLERANCE,
            label + " single-phase x=z " + component);
      }
    } else {
      double fugacityResidual = maximumComparableLogFugacityResidual(system);
      assertTrue(fugacityResidual < FUGACITY_TOLERANCE, label + " fugacity residual " + fugacityResidual);
    }

    assertTrue(Double.isFinite(system.getGibbsEnergy()), label + " Gibbs energy");
    assertTrue(Double.isFinite(system.getEnthalpy()), label + " enthalpy");
  }

  private void assertEquivalentState(SystemInterface expected, SystemInterface actual, double tolerance, String label) {
    assertEquals(expected.getNumberOfPhases(), actual.getNumberOfPhases(), label + " phase count");
    assertClosedState(expected, label + " expected");
    assertClosedState(actual, label + " actual");

    for (int expectedPhase = 0; expectedPhase < expected.getNumberOfPhases(); expectedPhase++) {
      PhaseType type = expected.getPhase(expectedPhase).getType();
      int actualPhase = findPhase(actual, type);
      assertEquals(expected.getBeta(expectedPhase), actual.getBeta(actualPhase), tolerance, label + " beta " + type);
      assertEquals(expected.getPhase(expectedPhase).getZ(), actual.getPhase(actualPhase).getZ(), tolerance,
          label + " compressibility " + type);
      for (int component = 0; component < expected.getPhase(expectedPhase).getNumberOfComponents(); component++) {
        assertEquals(expected.getPhase(expectedPhase).getComponent(component).getx(),
            actual.getPhase(actualPhase).getComponent(component).getx(), tolerance,
            label + " composition " + type + "/" + component);
      }
    }
    assertExtensiveEquals(expected.getGibbsEnergy(), actual.getGibbsEnergy(), tolerance, label + " Gibbs energy");
    assertExtensiveEquals(expected.getEnthalpy(), actual.getEnthalpy(), tolerance, label + " enthalpy");
  }

  private void assertExtensiveEquals(double expected, double actual, double relativeTolerance, String label) {
    assertEquals(expected, actual, Math.max(1.0e-8, relativeTolerance * Math.abs(expected)), label);
  }

  private int findPhase(SystemInterface system, PhaseType type) {
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      if (system.getPhase(phase).getType() == type) {
        return phase;
      }
    }
    throw new AssertionError("missing phase " + type);
  }

  private double maximumComponentMaterialBalanceResidual(SystemInterface system) {
    double maximumResidual = 0.0;
    for (int component = 0; component < system.getPhase(0).getNumberOfComponents(); component++) {
      double recovered = 0.0;
      for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
        recovered += system.getBeta(phase) * system.getPhase(phase).getComponent(component).getx();
      }
      maximumResidual = Math.max(maximumResidual,
          Math.abs(system.getPhase(0).getComponent(component).getz() - recovered));
    }
    return maximumResidual;
  }

  private double maximumComparableLogFugacityResidual(SystemInterface system) {
    double maximumResidual = 0.0;
    int comparisons = 0;
    for (int component = 0; component < system.getPhase(0).getNumberOfComponents(); component++) {
      for (int firstPhase = 0; firstPhase < system.getNumberOfPhases(); firstPhase++) {
        for (int secondPhase = firstPhase + 1; secondPhase < system.getNumberOfPhases(); secondPhase++) {
          double firstComposition = system.getPhase(firstPhase).getComponent(component).getx();
          double secondComposition = system.getPhase(secondPhase).getComponent(component).getx();
          double firstCoefficient = system.getPhase(firstPhase).getComponent(component).getFugacityCoefficient();
          double secondCoefficient = system.getPhase(secondPhase).getComponent(component).getFugacityCoefficient();
          if (firstComposition > 1.0e-20 && secondComposition > 1.0e-20 && Double.isFinite(firstCoefficient)
              && firstCoefficient > 0.0 && Double.isFinite(secondCoefficient) && secondCoefficient > 0.0) {
            maximumResidual = Math.max(maximumResidual, Math
                .abs(Math.log(firstComposition * firstCoefficient) - Math.log(secondComposition * secondCoefficient)));
            comparisons++;
          }
        }
      }
    }
    assertTrue(comparisons > 0, "expected at least one comparable cross-phase fugacity");
    return maximumResidual;
  }
}

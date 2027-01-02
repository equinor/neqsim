package neqsim.process.equipment.pipeline.evaporation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import neqsim.fluidmechanics.flownode.DispersedPhaseSlipCalculator;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;

/** Tests for the conservative axial pipeline evaporation model. */
public class PipelineEvaporationStudyTest {
  /** Checks mol/(m2 s) times J/mol yields W/m2 and preserves evaporation/condensation signs. */
  @Test
  void fallbackLatentHeatUsesMolarSIUnits() {
    SystemSrkEos fluid = new SystemSrkEos(353.3, 1);
    fluid.addComponent("benzene", 1);
    double positive = PipelineEvaporationStudy.calculateFallbackEnthalpyFlux(fluid.getPhase(0), new double[] {0.002},
        353.3);
    // Independently evaluated shipped benzene coefficients give 39147.9734826 J/mol.
    // This checks units only; these coefficients overpredict the NIST physical value.
    assertEquals(78.29594696523956, positive, 1e-8);
    assertEquals(-positive,
        PipelineEvaporationStudy.calculateFallbackEnthalpyFlux(fluid.getPhase(0), new double[] {-0.002}, 353.3), 0);
    assertEquals(0, PipelineEvaporationStudy.calculateFallbackEnthalpyFlux(fluid.getPhase(0), new double[] {0}, 353.3),
        0);
  }

  @Test
  void testDropletAreaPerLengthUsesSauterMeanDiameter() {
    double area = PipelineEvaporationStudy.dropletAreaPerLength(2.0e-5, 0.5, 200.0e-6);
    assertEquals(1.2, area, 1.0e-12);
    assertEquals(0.0, PipelineEvaporationStudy.dropletAreaPerLength(0.0, 0.5, 200.0e-6), 0.0);
  }

  @Test
  void testFilmAreaPerLengthUsesInterfaceDiameter() {
    double area = PipelineEvaporationStudy.filmAreaPerLength(0.20, 0.50e-3, 0.75);
    assertEquals(0.75 * Math.PI * 0.199, area, 1.0e-12);
  }

  @Test
  void testBubbleAreaAndTerminalSlipClosures() {
    assertEquals(1.2, PipelineEvaporationStudy.bubbleAreaPerLength(2.0e-4, 5.0, 200.0e-6), 1.0e-12);
    double smallBubble = DispersedPhaseSlipCalculator.terminalVelocityMagnitude(0.50e-3, 800.0, 30.0, 5.0e-3);
    double largeBubble = DispersedPhaseSlipCalculator.terminalVelocityMagnitude(1.00e-3, 800.0, 30.0, 5.0e-3);
    assertTrue(smallBubble > 0.0);
    assertTrue(largeBubble > smallBubble);
  }

  @Test
  void testConfigurationRejectsUnresolvedStepRange() {
    PipelineEvaporationConfig config = new PipelineEvaporationConfig();
    config.setMinimumStepLength(1.0);
    config.setInitialStepLength(0.5);
    assertThrows(IllegalArgumentException.class, config::validate);
  }

  @Test
  @Timeout(value = 30, unit = TimeUnit.SECONDS)
  void testShortDropletMarchConservesComponents() {
    SystemInterface inlet = createTwoPhaseHydrocarbonSystem();
    double initialLiquidHeptane = inlet.getPhase(1).getComponent("n-heptane").getNumberOfMolesInPhase();

    PipelineEvaporationConfig config = new PipelineEvaporationConfig();
    config.setPipeLength(1.0e-3);
    config.setMinimumStepLength(1.0e-3);
    config.setInitialStepLength(1.0e-3);
    config.setMaximumStepLength(1.0e-3);
    config.setPipeDiameter(0.10);
    config.setGasVelocity(5.0);
    config.setLiquidVelocity(0.5);
    config.setInitialDropletDiameter(200.0e-6);
    config.setMaximumDonorFractionPerStep(0.5);
    config.setMaximumTemperatureChangePerStep(20.0);
    config.setUseAbramzonSirignano(false);

    PipelineEvaporationResult result = new PipelineEvaporationStudy(inlet, config).run();

    List<EvaporationProfilePoint> profile = result.getProfile();
    assertEquals(2, profile.size());
    assertEquals(1.0e-3, profile.get(1).getDistance(), 1.0e-15);
    assertTrue(profile.get(1).getRemainingInjectedLiquidFraction() >= 0.0);
    assertTrue(profile.get(1).getRemainingInjectedLiquidFraction() <= 1.0);
    assertTrue(Double.isFinite(profile.get(1).getGasTemperature()));
    assertTrue(Double.isFinite(profile.get(1).getLiquidTemperature()));
    assertTrue(result.getMaximumComponentMolarBalanceError() < 1.0e-10);
    assertTrue(result.getRelativeEnergyBalanceError() < 1.0e-6);
    assertFalse(result.isCompleteEvaporation());

    assertEquals(initialLiquidHeptane, inlet.getPhase(1).getComponent("n-heptane").getNumberOfMolesInPhase(), 0.0,
        "the study must not mutate its inlet system");
  }

  @Test
  @Timeout(value = 30, unit = TimeUnit.SECONDS)
  void testShortWallFilmMarchConservesComponents() {
    SystemInterface inlet = createTwoPhaseHydrocarbonSystem();
    PipelineEvaporationConfig config = new PipelineEvaporationConfig();
    config.setLiquidDistribution(LiquidDistribution.WALL_FILM);
    config.setPipeLength(1.0e-3);
    config.setMinimumStepLength(1.0e-3);
    config.setInitialStepLength(1.0e-3);
    config.setMaximumStepLength(1.0e-3);
    config.setPipeDiameter(0.10);
    config.setGasVelocity(5.0);
    config.setLiquidVelocity(0.5);
    config.setInitialFilmThickness(0.50e-3);
    config.setWettedPerimeterFraction(0.75);
    config.setMaximumDonorFractionPerStep(0.5);
    config.setMaximumTemperatureChangePerStep(20.0);

    PipelineEvaporationResult result = new PipelineEvaporationStudy(inlet, config).run();
    EvaporationProfilePoint outlet = result.getProfile().get(result.getProfile().size() - 1);

    assertEquals(2, result.getProfile().size());
    assertTrue(outlet.getRemainingInjectedLiquidFraction() >= 0.0);
    assertTrue(outlet.getRemainingInjectedLiquidFraction() <= 1.0);
    assertTrue(outlet.getInterfacialAreaPerLength() > 0.0);
    assertTrue(result.getMaximumComponentMolarBalanceError() < 1.0e-10);
    assertTrue(result.getRelativeEnergyBalanceError() < 1.0e-6);
  }

  @Test
  @Timeout(value = 30, unit = TimeUnit.SECONDS)
  void testShortBubbleDissolutionIntoOilTracksInjectedGasAndSlip() {
    SystemInterface inlet = createGasBubbleInOilSystem();
    double initialGasMethane = inlet.getPhase(0).getComponent("methane").getNumberOfMolesInPhase();

    PipelineEvaporationConfig config = oneStepDissolutionConfig();
    config.setSlipModel(DispersedPhaseSlipModel.TERMINAL_VELOCITY);
    config.setPipeInclinationAngle(Math.PI / 6.0);

    PipelineDissolutionResult result = new PipelineDissolutionStudy(inlet, config).run();
    EvaporationProfilePoint outlet = result.getProfile().get(1);

    assertEquals(2, result.getProfile().size());
    assertTrue(result.isGasDissolutionStudy());
    assertFalse(result.isCompleteDissolution());
    assertTrue(Double.isNaN(result.getCompleteDissolutionDistance()));
    assertTrue(outlet.getRemainingTrackedPhaseFraction() >= 0.0);
    assertTrue(outlet.getRemainingTrackedPhaseFraction() <= 1.0);
    assertTrue(outlet.getGasVelocity() > outlet.getLiquidVelocity(), "bubbles should drift forward in an uphill pipe");
    assertTrue(outlet.getDispersedPhaseRelativeVelocity() > 0.0);
    assertTrue(result.getMaximumComponentMolarBalanceError() < 1.0e-10);
    assertTrue(result.getRelativeEnergyBalanceError() < 1.0e-6);
    assertEquals(config.getPipeLength(), outlet.getDistance(), 1.0e-15);
    assertTrue(result.getWarnings().stream().anyMatch(warning -> warning.contains("did not reach")));
    assertEquals(initialGasMethane, inlet.getPhase(0).getComponent("methane").getNumberOfMolesInPhase(), 0.0,
        "the dissolution study must not mutate its inlet system");
  }

  @Test
  @Timeout(value = 30, unit = TimeUnit.SECONDS)
  void testShortBubbleDissolutionAcceptsAqueousContinuousPhase() {
    SystemInterface inlet = createGasBubbleInWaterSystem();
    PipelineEvaporationConfig config = oneStepDissolutionConfig();
    config.setInitialBubbleDiameter(0.50e-3);

    PipelineDissolutionResult result = new PipelineDissolutionStudy(inlet, config).run();
    EvaporationProfilePoint outlet = result.getProfile().get(1);

    assertEquals(PhaseType.AQUEOUS, result.getOutletSystem().getPhase(1).getType());
    // Ranz-Marshall screening scale for this inlet: Sh ~ 58, D ~ 1.16e-9 m2/s,
    // d = 0.5 mm, delta C ~ 1181 mol/m3. Allow for the coupled film model.
    double fluxScale = 58.0 * 1.16e-9 / 0.50e-3 * 1181.0;
    assertEquals(fluxScale, outlet.getComponentMolarFluxes()[0], 0.35 * fluxScale);
    assertTrue(outlet.getRemainingTrackedPhaseFraction() >= 0.0);
    assertTrue(outlet.getRemainingTrackedPhaseFraction() < 1.0);
    assertTrue(result.getMaximumComponentMolarBalanceError() < 1.0e-10);
    assertTrue(result.getRelativeEnergyBalanceError() < 1.0e-6);
  }

  @Test
  @Tag("slow")
  @Timeout(value = 120, unit = TimeUnit.SECONDS)
  void testGasBubbleCaseReachesMassBasedDissolutionCriterion() {
    SystemInterface inlet = createGasBubbleInOilSystem();
    PipelineEvaporationConfig config = oneStepDissolutionConfig();
    // Corrected film factors give finite-rate dissolution over metres, not centimetres.
    config.setPipeLength(5.0);
    config.setMinimumStepLength(1.0e-8);
    config.setMaximumStepLength(0.01);
    config.setMaximumDonorFractionPerStep(0.20);
    config.setCompletionFraction(0.01);
    config.setSlipModel(DispersedPhaseSlipModel.TERMINAL_VELOCITY);
    config.setPipeInclinationAngle(Math.PI / 6.0);

    PipelineDissolutionResult result = new PipelineDissolutionStudy(inlet, config).run();
    EvaporationProfilePoint outlet = result.getProfile().get(result.getProfile().size() - 1);

    assertTrue(result.isCompleteDissolution(),
        "Remaining fraction=" + outlet.getRemainingTrackedPhaseFraction() + "; " + result.getWarnings());
    assertTrue(result.getCompleteDissolutionDistance() > 0.0);
    assertTrue(result.getCompleteDissolutionDistance() < config.getPipeLength());
    assertTrue(outlet.getRemainingTrackedPhaseFraction() <= config.getCompletionFraction());
    assertTrue(result.getMaximumComponentMolarBalanceError() < 1.0e-10);
    assertTrue(result.getRelativeEnergyBalanceError() < 1.0e-5);
    config.setMaximumStepLength(0.005);
    PipelineDissolutionResult refined = new PipelineDissolutionStudy(inlet, config).run();
    assertTrue(refined.isCompleteDissolution(), "The refined axial mesh must also reach the mass criterion");
    assertEquals(result.getCompleteDissolutionDistance(), refined.getCompleteDissolutionDistance(),
        0.05 * refined.getCompleteDissolutionDistance(), "Completion distance must be stable to axial refinement");
    assertTrue(refined.getMaximumComponentMolarBalanceError() < 1.0e-10);
    assertTrue(refined.getRelativeEnergyBalanceError() < 1.0e-5);
  }

  @Test
  @Tag("slow")
  @Timeout(value = 120, unit = TimeUnit.SECONDS)
  void testHotDropletCaseReachesMassBasedCompletion() {
    SystemInterface inlet = createTwoPhaseHydrocarbonSystem();
    inlet.setPressure(1.5);
    inlet.getPhase(0).setTemperature(400.15);
    inlet.getPhase(1).setTemperature(330.15);
    inlet.init(3);
    inlet.initPhysicalProperties();

    PipelineEvaporationConfig config = new PipelineEvaporationConfig();
    config.setPipeLength(1.0);
    config.setPipeDiameter(0.10);
    config.setGasVelocity(5.0);
    config.setLiquidVelocity(0.5);
    config.setMinimumStepLength(1.0e-8);
    config.setInitialStepLength(1.0e-3);
    config.setMaximumStepLength(0.01);
    config.setMaximumDonorFractionPerStep(0.2);
    config.setMaximumTemperatureChangePerStep(20.0);
    config.setCompletionFraction(0.01);
    config.setAmbientTemperature(400.15);
    config.setOverallWallHeatTransferCoefficient(100.0);

    PipelineEvaporationResult result = new PipelineEvaporationStudy(inlet, config).run();
    EvaporationProfilePoint outlet = result.getProfile().get(result.getProfile().size() - 1);

    assertTrue(result.isCompleteEvaporation());
    assertTrue(result.getCompleteEvaporationDistance() > 0.0);
    assertTrue(result.getCompleteEvaporationDistance() < config.getPipeLength());
    assertTrue(outlet.getRemainingInjectedLiquidFraction() <= config.getCompletionFraction());
    assertTrue(result.getMaximumComponentMolarBalanceError() < 1.0e-10);
    assertTrue(result.getRelativeEnergyBalanceError() < 1.0e-5);
  }

  /** Verifies that a minimum-length step cannot bypass the donor or thermal bounds. */
  @Test
  @Timeout(value = 30, unit = TimeUnit.SECONDS)
  void testHighPressureEthaneRejectsInfeasibleStepInsteadOfReportingCompletion() {
    for (double pressure : new double[] {20.0, 40.0, 70.0}) {
      double liquidTemperature = pressure == 20.0 ? 253.15 : 278.15;
      SystemInterface inlet = createEthaneDispersion(pressure, liquidTemperature);
      PipelineEvaporationConfig config = ethaneDispersionConfig(500.0e-6);
      // A step of 0.1 m evaporates much more than one percent of the ethane.
      config.setMinimumStepLength(0.1);
      config.setInitialStepLength(0.1);
      config.setMaximumStepLength(0.1);
      config.setMaximumDonorFractionPerStep(0.01);

      PipelineEvaporationResult result = new PipelineEvaporationStudy(inlet, config).run();
      List<EvaporationProfilePoint> points = result.getProfile();
      EvaporationProfilePoint last = points.get(points.size() - 1);
      assertFalse(result.isCompleteTransfer(), "Unexpected completion at " + pressure + " bara");
      assertTrue(Double.isNaN(result.getCompletionDistance()));
      assertTrue(result.getWarnings().stream().anyMatch(w -> w.contains("Axial step limits could not be met")
          && w.contains("Rejected step length") && w.contains("predicted donor fraction")));
      assertTrue(last.getRemainingTrackedPhaseFraction() > config.getCompletionFraction());
      assertEquals(last.getLiquidTemperature(), result.getOutletSystem().getPhase(1).getTemperature(), 1.0e-10);
      assertTrue(result.getMaximumComponentMolarBalanceError() < 1.0e-8);
      assertEquals(liquidTemperature, inlet.getPhase(1).getTemperature(), 1.0e-10);
    }
  }

  /**
   * Cold ethane droplets in warm sales gas evaporate with plausible fluxes at 20 and 40 bara.
   *
   * <p>
   * The upper flux limit is twice the largest value of an independent Ranz-Marshall film estimate with Stefan flow for
   * 0.5 mm droplets (15 mol/(m2 s) at 20 bara and 22 mol/(m2 s) at 40 bara). The film model gave up to 1e9.
   * </p>
   */
  @Test
  @Timeout(value = 60, unit = TimeUnit.SECONDS)
  void testHighPressureEthaneEvaporatesWithPlausibleFluxes() {
    for (double pressure : new double[] {20.0, 40.0}) {
      double liquidTemperature = pressure == 20.0 ? 253.15 : 278.15;
      SystemInterface inlet = createEthaneDispersion(pressure, liquidTemperature);
      PipelineEvaporationResult result = new PipelineEvaporationStudy(inlet, ethaneDispersionConfig(500.0e-6)).run();

      assertTrue(result.isCompleteTransfer(), pressure + " bara: " + result.getWarnings());
      assertTrue(result.getWarnings().isEmpty(), pressure + " bara: " + result.getWarnings());
      assertTrue(result.getCompletionDistance() > 1.0 && result.getCompletionDistance() < 20.0,
          "completion distance " + result.getCompletionDistance() + " m at " + pressure + " bara");
      double previousFraction = 1.0;
      for (EvaporationProfilePoint point : result.getProfile()) {
        assertTrue(Math.abs(point.getComponentMolarFluxes()[1]) < 2.0 * 22.0,
            "ethane flux " + point.getComponentMolarFluxes()[1] + " mol/(m2 s) at " + point.getDistance() + " m");
        // The droplet cools first and warms again when the heavier gas components have condensed in it.
        assertTrue(point.getLiquidTemperature() > 225.0 && point.getLiquidTemperature() < 278.2,
            "liquid temperature " + point.getLiquidTemperature() + " K");
        assertTrue(point.getGasTemperature() > point.getLiquidTemperature());
        assertTrue(previousFraction - point.getRemainingTrackedPhaseFraction() < 0.06,
            "a step must respect the donor limit");
        previousFraction = point.getRemainingTrackedPhaseFraction();
      }
      assertTrue(result.getMaximumComponentMolarBalanceError() < 1.0e-8);
      assertTrue(result.getRelativeEnergyBalanceError() < 1.0e-6);
    }
  }

  /** Larger droplets need a longer distance, and a finer axial step gives the same distance. */
  @Test
  @Timeout(value = 60, unit = TimeUnit.SECONDS)
  void testCompletionDistanceGrowsWithDropletSizeAndIsIndependentOfStep() {
    double previousDistance = 0.0;
    for (double diameter : new double[] {100.0e-6, 500.0e-6, 1000.0e-6}) {
      PipelineEvaporationResult result = new PipelineEvaporationStudy(createEthaneDispersion(40.0, 278.15),
          ethaneDispersionConfig(diameter)).run();
      assertTrue(result.isCompleteTransfer(), diameter + " m: " + result.getWarnings());
      assertTrue(result.getCompletionDistance() > 2.0 * previousDistance,
          "distance " + result.getCompletionDistance() + " m for " + diameter + " m droplets");
      previousDistance = result.getCompletionDistance();
    }
    PipelineEvaporationConfig fine = ethaneDispersionConfig(1000.0e-6);
    fine.setMaximumDonorFractionPerStep(0.025);
    fine.setMaximumTemperatureChangePerStep(2.5);
    PipelineEvaporationResult refined = new PipelineEvaporationStudy(createEthaneDispersion(40.0, 278.15), fine).run();
    assertEquals(refined.getCompletionDistance(), previousDistance, 0.02 * previousDistance);
  }

  /** Near the critical point the film equations have several solutions, and the result has to say so. */
  @Test
  @Timeout(value = 60, unit = TimeUnit.SECONDS)
  void testNearCriticalEthaneWarnsAboutSeveralInterfaceSolutions() {
    PipelineEvaporationResult result = new PipelineEvaporationStudy(createEthaneDispersion(70.0, 278.15),
        ethaneDispersionConfig(500.0e-6)).run();
    assertTrue(result.isCompleteTransfer(), result.getWarnings().toString());
    assertTrue(result.getWarnings().stream().anyMatch(warning -> warning.contains("several solutions")),
        result.getWarnings().toString());
    for (EvaporationProfilePoint point : result.getProfile()) {
      assertTrue(Math.abs(point.getComponentMolarFluxes()[1]) < 50.0);
      assertTrue(point.getLiquidTemperature() > 250.0, "liquid temperature " + point.getLiquidTemperature() + " K");
    }
  }

  /** Above the critical pressure of all mixtures there is no interface, so the study has to stop and explain it. */
  @Test
  @Timeout(value = 60, unit = TimeUnit.SECONDS)
  void testSupercriticalEthaneStopsWithAnExplanation() {
    PipelineEvaporationResult result = new PipelineEvaporationStudy(createEthaneDispersion(100.0, 278.15),
        ethaneDispersionConfig(500.0e-6)).run();
    assertFalse(result.isCompleteTransfer());
    assertTrue(Double.isNaN(result.getCompletionDistance()));
    assertEquals(1, result.getProfile().size(), "no step may be taken without an interface");
    assertEquals(1, result.getWarnings().size(), result.getWarnings().toString());
    assertTrue(result.getWarnings().get(0).contains("No interface with two different phases was found at 100.0 bara"),
        result.getWarnings().toString());
  }

  /** An unspecified liquid phase type gives the same result as an oil. */
  @Test
  @Timeout(value = 60, unit = TimeUnit.SECONDS)
  void testUnspecifiedLiquidTypeIsTreatedAsOil() {
    PipelineEvaporationConfig config = ethaneDispersionConfig(500.0e-6);
    config.setPipeLength(0.2);
    SystemInterface liquid = createEthaneDispersion(40.0, 278.15);
    liquid.setPhaseType(1, PhaseType.LIQUID);
    liquid.getPhase(1).setType(PhaseType.LIQUID);
    PipelineEvaporationResult expected = new PipelineEvaporationStudy(createEthaneDispersion(40.0, 278.15), config)
        .run();
    PipelineEvaporationResult actual = new PipelineEvaporationStudy(liquid, config).run();
    assertEquals(expected.getProfile().size(), actual.getProfile().size());
    int last = expected.getProfile().size() - 1;
    assertEquals(expected.getProfile().get(last).getRemainingTrackedPhaseFraction(),
        actual.getProfile().get(last).getRemainingTrackedPhaseFraction(), 1.0e-9);
  }

  /** The film model has no converged result for this brine, so the study may not report zero transfer. */
  @Test
  @Timeout(value = 60, unit = TimeUnit.SECONDS)
  void testUnconvergedIonicFluidStopsWithAWarning() {
    SystemInterface brine = new SystemElectrolyteCPAstatoil(295.15, 50.0);
    brine.addComponent("CO2", 0.10, 0);
    brine.addComponent("water", 20.0, 1);
    brine.addComponent("Na+", 0.3, 1);
    brine.addComponent("Cl-", 0.3, 1);
    brine.createDatabase(true);
    brine.setMixingRule(10);
    brine.setPhaseType(0, PhaseType.GAS);
    brine.setPhaseType(1, PhaseType.AQUEOUS);
    brine.initBeta();
    brine.init_x_y();
    brine.init(3);
    brine.initPhysicalProperties();
    PipelineDissolutionResult result = new PipelineDissolutionStudy(brine, oneStepDissolutionConfig()).run();
    assertFalse(result.isCompleteDissolution());
    assertEquals(1, result.getProfile().size());
    assertTrue(result.getWarnings().get(0).contains("did not converge for this ionic or reactive fluid"),
        result.getWarnings().toString());
  }

  /**
   * Axial settings of the reported ethane injection case.
   *
   * @param dropletDiameter initial droplet diameter in m
   * @return settings for a 0.30 m pipe
   */
  private static PipelineEvaporationConfig ethaneDispersionConfig(double dropletDiameter) {
    PipelineEvaporationConfig config = new PipelineEvaporationConfig();
    config.setPipeLength(50.0);
    config.setPipeDiameter(0.30);
    config.setGasVelocity(10.74);
    config.setLiquidVelocity(10.74);
    config.setInitialDropletDiameter(dropletDiameter);
    config.setSlipModel(DispersedPhaseSlipModel.TERMINAL_VELOCITY);
    config.setMinimumStepLength(1.0e-8);
    config.setInitialStepLength(1.0e-4);
    config.setMaximumStepLength(0.05);
    config.setMaximumDonorFractionPerStep(0.05);
    config.setMaximumTemperatureChangePerStep(5.0);
    config.setCompletionFraction(0.01);
    return config;
  }

  /**
   * Create the reported segregated sales-gas and ethane inlet.
   *
   * @param pressure gas and liquid pressure in bara
   * @param liquidTemperature ethane inlet temperature in K
   * @return explicit gas and liquid phases
   */
  private static SystemInterface createEthaneDispersion(double pressure, double liquidTemperature) {
    SystemInterface system = new SystemSrkEos(303.15, pressure);
    String[] names = {"methane", "ethane", "propane", "n-butane", "nitrogen", "CO2"};
    double[] composition = {0.86, 0.075, 0.035, 0.01, 0.01, 0.01};
    for (int i = 0; i < names.length; i++) {
      system.addComponent(names[i], 1322.96 * composition[i], 0);
    }
    system.addComponent("ethane", 41.57, 1);
    system.createDatabase(true);
    system.setMixingRule(2);
    system.setPhaseType(0, PhaseType.GAS);
    system.setPhaseType(1, PhaseType.OIL);
    system.initBeta();
    system.init_x_y();
    system.init(3);
    system.initPhysicalProperties();
    system.setPhaseType(1, PhaseType.OIL);
    system.getPhase(1).setType(PhaseType.OIL);
    system.getPhase(0).setTemperature(303.15);
    system.getPhase(1).setTemperature(liquidTemperature);
    system.init(3);
    system.initPhysicalProperties();
    return system;
  }

  private static SystemInterface createTwoPhaseHydrocarbonSystem() {
    SystemInterface system = new SystemSrkEos(335.15, 10.0);
    system.addComponent("methane", 5.0, 0);
    system.addComponent("ethane", 0.5, 0);
    system.addComponent("n-heptane", 0.01, 1);
    system.addComponent("nC10", 0.01, 1);
    system.createDatabase(true);
    system.setMixingRule(2);
    system.setPhaseType(0, PhaseType.GAS);
    system.setPhaseType(1, PhaseType.OIL);
    system.getPhase(0).setTemperature(335.15);
    system.getPhase(1).setTemperature(295.15);
    system.initBeta();
    system.init_x_y();
    system.init(3);
    system.initPhysicalProperties();
    return system;
  }

  private static PipelineEvaporationConfig oneStepDissolutionConfig() {
    PipelineEvaporationConfig config = new PipelineEvaporationConfig();
    config.setPipeLength(1.0e-3);
    config.setMinimumStepLength(1.0e-3);
    config.setInitialStepLength(1.0e-3);
    config.setMaximumStepLength(1.0e-3);
    config.setPipeDiameter(0.10);
    config.setGasVelocity(0.50);
    config.setLiquidVelocity(0.30);
    config.setInitialBubbleDiameter(1.0e-3);
    config.setMaximumDonorFractionPerStep(0.5);
    config.setMaximumTemperatureChangePerStep(20.0);
    return config;
  }

  private static SystemInterface createGasBubbleInOilSystem() {
    SystemInterface system = new SystemSrkEos(305.15, 120.0);
    system.addComponent("methane", 0.01, 0);
    system.addComponent("nC10", 5.0, 1);
    system.createDatabase(true);
    system.setMixingRule(2);
    system.setPhaseType(0, PhaseType.GAS);
    system.setPhaseType(1, PhaseType.OIL);
    system.initBeta();
    system.init_x_y();
    system.init(3);
    system.initPhysicalProperties();
    return system;
  }

  private static SystemInterface createGasBubbleInWaterSystem() {
    SystemInterface system = new SystemSrkCPAstatoil(295.15, 50.0);
    system.addComponent("CO2", 0.10, 0);
    system.addComponent("water", 20.0, 1);
    system.createDatabase(true);
    system.setMixingRule(10);
    system.setPhaseType(0, PhaseType.GAS);
    system.setPhaseType(1, PhaseType.AQUEOUS);
    system.initBeta();
    system.init_x_y();
    system.init(3);
    system.initPhysicalProperties();
    assertEquals(PhaseType.AQUEOUS, system.getPhase(1).getType());
    assertEquals(1000.0, system.getPhase(1).getDensity("kg/m3"), 15.0);
    return system;
  }
}

package neqsim.process.equipment.pipeline.twophasepipe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.SevereSluggingSystemDiagnostic.Input;
import neqsim.process.equipment.pipeline.twophasepipe.SevereSluggingSystemDiagnostic.Result;
import neqsim.process.equipment.pipeline.twophasepipe.SevereSluggingSystemDiagnostic.Status;
import neqsim.process.equipment.pipeline.twophasepipe.SevereSluggingSystemDiagnostic.ThreePhaseBound;

/**
 * Analytical, topology and applicability checks for the steady flowline-riser screen.
 *
 * @author NeqSim
 * @version 1.0
 */
class SevereSluggingSystemDiagnosticTest {
  private static Input.Builder baseInput() {
    return Input.builder().upstreamGasVolumeM3(20.0).riserAreaM2(0.1).riserHeightM(100.0).separatorPressurePa(500_000.0)
        .liquidDensityKgPerM3(800.0).riserLiquidHoldup(0.9).gasCapVoidFraction(0.8).validFlowlineRiserTopology(true)
        .flowlineStratified(true).flowlineContainsGasAndLiquid(true);
  }

  @Test
  void reproducesTaitelAnalyticalCriterion() {
    Result result = SevereSluggingSystemDiagnostic.evaluate(baseInput().build());

    double expectedGasExpansionHead = 20.0 / (0.1 * 0.8);
    double expectedCriticalPressure = 0.9 * 800.0 * SevereSluggingSystemDiagnostic.STANDARD_GRAVITY
        * (expectedGasExpansionHead - 100.0);
    assertEquals(expectedGasExpansionHead, result.getGasExpansionHeadM(), 1.0e-12);
    assertEquals(expectedCriticalPressure, result.getCriticalTopPressurePa(), 1.0e-9);
    assertEquals(500_000.0 - expectedCriticalPressure, result.getPressureMarginPa(), 1.0e-9);
    assertEquals(Status.UNSTABLE, result.getStatus());
    assertTrue(result.isSevereSluggingPossible());
    assertTrue(Double.isNaN(result.getPressureBuildUpRatio()), "Geometry alone supplies no phase rates");
    assertTrue(Double.isNaN(result.getRiserFillingTimeSeconds()));
  }

  @Test
  void systemScaleAndBackpressureChangeThePrediction() {
    Result compact = SevereSluggingSystemDiagnostic
        .evaluate(baseInput().upstreamGasVolumeM3(10.0).separatorPressurePa(200_000.0).build());
    Result longFlowline = SevereSluggingSystemDiagnostic
        .evaluate(baseInput().upstreamGasVolumeM3(20.0).separatorPressurePa(200_000.0).build());
    Result choked = SevereSluggingSystemDiagnostic.evaluate(baseInput().upstreamGasVolumeM3(20.0)
        .separatorPressurePa(200_000.0).staticChokePressureDropPa(900_000.0).build());

    assertEquals(Status.STABLE, compact.getStatus());
    assertEquals(Status.UNSTABLE, longFlowline.getStatus());
    assertEquals(Status.STABLE, choked.getStatus());
    assertTrue(longFlowline.getCriticalTopPressurePa() > compact.getCriticalTopPressurePa());
    assertEquals(1_100_000.0, choked.getEffectiveTopPressurePa(), 0.0);
  }

  @Test
  void extractsVariableAreaFlowlineAndConstantAreaRiser() {
    TwoFluidSection[] sections = new TwoFluidSection[] {
        section(100.0, 0.20, Math.toRadians(-2.0), 0.60, 0.40, PipeSection.FlowRegime.STRATIFIED_SMOOTH, 300_000.0),
        section(200.0, 0.30, 0.0, 0.50, 0.50, PipeSection.FlowRegime.STRATIFIED_WAVY, 280_000.0),
        section(20.0, 0.10, Math.toRadians(30.0), 0.20, 0.80, PipeSection.FlowRegime.SLUG, 240_000.0),
        section(30.0, 0.10, Math.toRadians(90.0), 0.30, 0.70, PipeSection.FlowRegime.SLUG, 200_000.0)};

    Input input = SevereSluggingSystemDiagnostic.fromSections(sections, 2, 0.89, 0.0);
    double expectedGasVolume = sections[0].getArea() * 100.0 * 0.60 + sections[1].getArea() * 200.0 * 0.50;

    assertEquals(2, SevereSluggingSystemDiagnostic.findRiserBase(sections));
    assertTrue(input.hasValidFlowlineRiserTopology());
    assertTrue(input.isFlowlineStratified());
    assertTrue(input.flowlineContainsGasAndLiquid());
    assertEquals(expectedGasVolume, input.getUpstreamGasVolumeM3(), 1.0e-12);
    assertEquals(40.0, input.getRiserHeightM(), 1.0e-12);
    assertEquals(0.74, input.getRiserLiquidHoldup(), 1.0e-12);
    assertEquals(800.0, input.getLiquidDensityKgPerM3(), 1.0e-12);
    assertEquals(200_000.0, input.getSeparatorPressurePa(), 0.0);
    assertTrue(SevereSluggingSystemDiagnostic.evaluate(input).isApplicable());
  }

  @Test
  void rejectsAreaChangeInsideRiserButNotAtFlowlineRiserTransition() {
    TwoFluidSection[] sections = new TwoFluidSection[] {
        section(100.0, 0.20, 0.0, 0.60, 0.40, PipeSection.FlowRegime.STRATIFIED_SMOOTH, 300_000.0),
        section(20.0, 0.10, Math.toRadians(30.0), 0.20, 0.80, PipeSection.FlowRegime.SLUG, 240_000.0),
        section(30.0, 0.12, Math.toRadians(90.0), 0.30, 0.70, PipeSection.FlowRegime.SLUG, 200_000.0)};

    Input input = SevereSluggingSystemDiagnostic.fromSections(sections, 1, 0.89, 0.0);

    assertEquals(-1, SevereSluggingSystemDiagnostic.findRiserBase(sections));
    assertFalse(input.hasValidFlowlineRiserTopology());
    assertEquals(Status.NOT_APPLICABLE_INVALID_TOPOLOGY, SevereSluggingSystemDiagnostic.evaluate(input).getStatus());
  }

  /** A level section at the one-degree tolerance belongs to the feeder. Intermediate crests are ambiguous. */
  @Test
  void detectsOnlyOneContinuousRiser() {
    TwoFluidSection feeder = section(100.0, 0.2, Math.toRadians(1.0), 0.5, 0.5,
        PipeSection.FlowRegime.STRATIFIED_SMOOTH, 300_000.0);
    TwoFluidSection rising = section(10.0, 0.2, Math.toRadians(30.0), 0.3, 0.7, PipeSection.FlowRegime.SLUG, 200_000.0);
    assertEquals(1, SevereSluggingSystemDiagnostic.findRiserBase(new TwoFluidSection[] {feeder, rising}));
    assertEquals(-1, SevereSluggingSystemDiagnostic.findRiserBase(new TwoFluidSection[] {rising, rising}));
    assertEquals(-1, SevereSluggingSystemDiagnostic.findRiserBase(new TwoFluidSection[] {feeder, feeder}));
    assertEquals(-1,
        SevereSluggingSystemDiagnostic.findRiserBase(new TwoFluidSection[] {feeder, rising, feeder, rising}));
    assertEquals(-1, SevereSluggingSystemDiagnostic.findRiserBase(new TwoFluidSection[] {feeder, null}));
    Result invalid = SevereSluggingSystemDiagnostic.invalidTopology();
    assertEquals(Status.NOT_APPLICABLE_INVALID_TOPOLOGY, invalid.getStatus());
    assertTrue(Double.isNaN(invalid.getPressureBuildUpRatio()));
  }

  /**
   * Build a flowline and a riser of 0.2 m bore from riser legs that all hold 80 % liquid.
   *
   * @param legs riser legs as length in m and inclination in degrees
   * @return sections with a flowing level feeder in front of the riser
   */
  private static TwoFluidSection[] lineWithRiser(double[]... legs) {
    TwoFluidSection[] sections = new TwoFluidSection[legs.length + 1];
    sections[0] = section(100.0, 0.2, 0.0, 0.6, 0.4, PipeSection.FlowRegime.STRATIFIED_WAVY, 200_000.0);
    sections[0].setGasVelocity(0.5);
    sections[0].setLiquidVelocity(0.25);
    for (int i = 0; i < legs.length; i++) {
      sections[i + 1] = section(legs[i][0], 0.2, Math.toRadians(legs[i][1]), 0.2, 0.8, PipeSection.FlowRegime.SLUG,
          150_000.0);
    }
    return sections;
  }

  /** Legs of 30 m up, 10 m down and 20 m up have simple heights: net 40 m, first limb 30 m, total rise 50 m. */
  @Test
  void multiLimbRiserReportsMetricsOnTheNetHeightWithoutAVerdict() {
    TwoFluidSection[] sections = lineWithRiser(new double[][] {{30.0, 90.0}, {10.0, -90.0}, {20.0, 90.0}});
    assertEquals(1, SevereSluggingSystemDiagnostic.findScreeningRiserBase(sections));
    assertEquals(-1, SevereSluggingSystemDiagnostic.findRiserBase(sections), "More than one limb is not one riser");

    Input input = SevereSluggingSystemDiagnostic.fromSections(sections, 1, 0.89, 0.0);
    Result result = SevereSluggingSystemDiagnostic.evaluate(input);
    assertEquals(Status.NOT_VALIDATED_MULTI_LIMB_RISER, result.getStatus());
    assertFalse(result.isApplicable());
    assertFalse(result.isStable());
    assertFalse(result.isSevereSluggingPossible());
    assertEquals(2, input.getRisingLimbCount());
    assertEquals(2, result.getRisingLimbCount());
    assertEquals(40.0, input.getRiserHeightM(), 1.0e-10);
    assertEquals(40.0, result.getNetRiserHeightM(), 1.0e-10);
    assertEquals(30.0, result.getFirstLimbHeightM(), 1.0e-10);
    assertEquals(50.0, result.getTotalRiseM(), 1.0e-10);

    double critical = 0.8 * 800.0 * SevereSluggingSystemDiagnostic.STANDARD_GRAVITY * (60.0 / 0.89 - 40.0);
    assertEquals(critical, result.getCriticalTopPressurePa(), 1.0e-6);
    assertEquals(150_000.0 - critical, result.getPressureMarginPa(), 1.0e-6);

    // Liquid fills 0.1 m of riser per second; blocked gas gains 200000 * 0.3 / 60 = 1000 Pa/s.
    double headPerMeter = 800.0 * SevereSluggingSystemDiagnostic.STANDARD_GRAVITY;
    assertEquals(600.0, result.getRiserFillingTimeSeconds(), 1.0e-9);
    assertEquals(1000.0 * 600.0 / (headPerMeter * 40.0), result.getPressureBuildUpRatio(), 1.0e-10);
    assertEquals(1000.0 * 300.0 / (headPerMeter * 30.0), result.getFirstLimbPressureBuildUpRatio(), 1.0e-10);
  }

  /** A level step or a wave with three crests are counted the same way; one limb keeps the published verdict. */
  @Test
  void countsLimbsAndKeepsTheVerdictOfOneContinuousRiser() {
    TwoFluidSection[] step = lineWithRiser(new double[][] {{10.0, 80.0}, {5.0, 0.5}, {10.0, 80.0}});
    TwoFluidSection[] wave = lineWithRiser(
        new double[][] {{10.0, 80.0}, {2.0, -30.0}, {10.0, 80.0}, {2.0, -30.0}, {10.0, 80.0}});
    TwoFluidSection[] single = lineWithRiser(new double[][] {{10.0, 30.0}, {10.0, 60.0}, {10.0, 90.0}});
    assertEquals(2, screen(step, 1).getRisingLimbCount());
    assertEquals(3, screen(wave, 1).getRisingLimbCount());

    Result result = screen(single, 1);
    assertTrue(result.isApplicable());
    assertEquals(1, result.getRisingLimbCount());
    assertEquals(result.getPressureBuildUpRatio(), result.getFirstLimbPressureBuildUpRatio(), 0.0);
    assertEquals(result.getNetRiserHeightM(), result.getTotalRiseM(), 1.0e-12);
  }

  /** The other validity checks still apply, and a line without one clear low point at the base is refused. */
  @Test
  void multiLimbRiserKeepsTheOtherValidityChecks() {
    double[][][] refused = {{{10.0, 90.0}, {12.0, -90.0}, {20.0, 90.0}}, {{10.0, 90.0}, {10.0, -90.0}, {20.0, 90.0}},
        {{10.0, 90.0}, {5.0, -30.0}}, {{10.0, 90.0}, {5.0, -6.0}}, {{10.0, 90.0}, {200.0, -4.0}}};
    for (double[][] legs : refused) {
      TwoFluidSection[] sections = lineWithRiser(legs);
      assertEquals(-1, SevereSluggingSystemDiagnostic.findScreeningRiserBase(sections));
      Result invalid = screen(sections, 1);
      assertEquals(Status.NOT_APPLICABLE_INVALID_TOPOLOGY, invalid.getStatus());
      assertEquals(0, invalid.getRisingLimbCount());
      assertTrue(Double.isNaN(invalid.getNetRiserHeightM()));
      assertTrue(Double.isNaN(invalid.getFirstLimbHeightM()));
      assertTrue(Double.isNaN(invalid.getTotalRiseM()));
      assertTrue(Double.isNaN(invalid.getFirstLimbPressureBuildUpRatio()));
    }
    double[][] legs = {{30.0, 90.0}, {10.0, -90.0}, {20.0, 90.0}};
    assertEquals(Status.NOT_APPLICABLE_INVALID_TOPOLOGY, screen(lineWithRiser(legs), 3).getStatus(),
        "The second limb is not the riser base");

    TwoFluidSection[] otherBore = lineWithRiser(legs);
    otherBore[3] = section(20.0, 0.25, Math.PI / 2, 0.2, 0.8, PipeSection.FlowRegime.SLUG, 150_000.0);
    assertEquals(-1, SevereSluggingSystemDiagnostic.findScreeningRiserBase(otherBore));

    TwoFluidSection[] slugFeeder = lineWithRiser(legs);
    slugFeeder[0].setFlowRegime(PipeSection.FlowRegime.SLUG);
    assertEquals(Status.NOT_APPLICABLE_NON_STRATIFIED_FLOWLINE, screen(slugFeeder, 1).getStatus());

    TwoFluidSection[] noForwardGas = lineWithRiser(legs);
    noForwardGas[0].setGasVelocity(0.0);
    Result noRates = screen(noForwardGas, 1);
    assertEquals(Status.NOT_VALIDATED_MULTI_LIMB_RISER, noRates.getStatus());
    assertTrue(Double.isNaN(noRates.getFirstLimbPressureBuildUpRatio()));

    TwoFluidSection[] threePhase = lineWithRiser(legs);
    for (TwoFluidSection section : threePhase) {
      setOilAndWater(section, 0.5 * section.getLiquidHoldup(), 0.5 * section.getLiquidHoldup());
    }
    Result water = screen(threePhase, 1);
    assertEquals(Status.NOT_VALIDATED_THREE_PHASE, water.getStatus());
    assertEquals(2, water.getRisingLimbCount());
    Result mixture = SevereSluggingSystemDiagnostic
        .evaluate(SevereSluggingSystemDiagnostic.fromSections(threePhase, 1, 0.89, 0.0, true));
    assertEquals(Status.NOT_VALIDATED_MULTI_LIMB_RISER, mixture.getStatus());
    assertTrue(mixture.isLiquidMixtureBasis());
  }

  /** Level or gently descending pipe after the riser top changes no riser metric, whatever it holds. */
  @Test
  void topsidePipingIsLeftOutOfOneRiserAndOfSeveralLimbs() {
    double[][][] risers = {{{40.0, 90.0}}, {{30.0, 90.0}, {10.0, -90.0}, {20.0, 90.0}}};
    for (double[][] legs : risers) {
      TwoFluidSection[] bare = lineWithRiser(legs);
      TwoFluidSection[] complete = java.util.Arrays.copyOf(bare, bare.length + 3);
      // The topside piping has another bore and another holdup than the riser.
      complete[bare.length] = section(12.0, 0.3, 0.0, 0.9, 0.1, PipeSection.FlowRegime.STRATIFIED_WAVY, 150_000.0);
      complete[bare.length + 1] = section(6.0, 0.3, Math.toRadians(-4.9), 0.95, 0.05,
          PipeSection.FlowRegime.STRATIFIED_WAVY, 150_000.0);
      complete[bare.length + 2] = section(2.0, 0.3, Math.toRadians(0.9), 0.9, 0.1,
          PipeSection.FlowRegime.STRATIFIED_WAVY, 150_000.0);

      assertEquals(1, SevereSluggingSystemDiagnostic.findScreeningRiserBase(complete));
      assertEquals(SevereSluggingSystemDiagnostic.findRiserBase(bare),
          SevereSluggingSystemDiagnostic.findRiserBase(complete));
      Result expected = screen(bare, 1);
      Result result = screen(complete, 1);
      assertEquals(expected.getStatus(), result.getStatus());
      assertEquals(expected.getRisingLimbCount(), result.getRisingLimbCount());
      assertEquals(expected.getNetRiserHeightM(), result.getNetRiserHeightM(), 0.0);
      assertEquals(expected.getTotalRiseM(), result.getTotalRiseM(), 0.0);
      assertEquals(expected.getCriticalTopPressurePa(), result.getCriticalTopPressurePa(), 0.0);
      assertEquals(expected.getPressureMarginPa(), result.getPressureMarginPa(), 0.0);
      assertEquals(expected.getPressureBuildUpRatio(), result.getPressureBuildUpRatio(), 0.0);
      assertEquals(expected.getFirstLimbPressureBuildUpRatio(), result.getFirstLimbPressureBuildUpRatio(), 0.0);
      assertEquals(expected.getRiserFillingTimeSeconds(), result.getRiserFillingTimeSeconds(), 0.0);

      assertEquals(0, expected.getTopsideSectionCount());
      assertEquals(0.0, expected.getTopsideLengthM(), 0.0);
      assertEquals(3, result.getTopsideSectionCount());
      assertEquals(20.0, result.getTopsideLengthM(), 1.0e-12);
    }
  }

  /** A level step between two limbs stays in the riser, and unusable topside data is refused. */
  @Test
  void onlyPipeAfterTheLastLimbIsTopside() {
    Result step = screen(lineWithRiser(new double[][] {{10.0, 80.0}, {5.0, 0.0}, {10.0, 80.0}, {7.0, 0.0}}), 1);
    assertEquals(2, step.getRisingLimbCount());
    assertEquals(1, step.getTopsideSectionCount());
    assertEquals(7.0, step.getTopsideLengthM(), 0.0);
    assertEquals(250.0, step.getRiserFillingTimeSeconds(), 1.0e-9, "25 m of riser fills at 0.1 m/s");

    TwoFluidSection[] unusable = lineWithRiser(new double[][] {{10.0, 90.0}, {5.0, Double.NaN}});
    assertEquals(-1, SevereSluggingSystemDiagnostic.findScreeningRiserBase(unusable));
    TwoFluidSection[] missing = lineWithRiser(new double[][] {{10.0, 90.0}, {5.0, 0.0}});
    missing[2] = null;
    assertEquals(-1, SevereSluggingSystemDiagnostic.findScreeningRiserBase(missing));
    assertThrows(IllegalArgumentException.class,
        () -> SevereSluggingSystemDiagnostic.fromSections(missing, 1, 0.89, 0.0, false, 0.0, 150_000.0));

    Result invalid = SevereSluggingSystemDiagnostic.invalidTopology();
    assertEquals(0, invalid.getTopsideSectionCount());
    assertTrue(Double.isNaN(invalid.getTopsideLengthM()));
  }

  /**
   * Evaluate the default screen.
   *
   * @param sections solved sections
   * @param base index of the riser base
   * @return screening result
   */
  private static Result screen(TwoFluidSection[] sections, int base) {
    return SevereSluggingSystemDiagnostic
        .evaluate(SevereSluggingSystemDiagnostic.fromSections(sections, base, 0.89, 0.0));
  }

  /** Check the pressure-rate ratio against the equal-bore vertical-riser form of Malekzadeh (2012), Eq. (10.2). */
  @Test
  void usesActualPhaseRatesAndCountsExternalGasSpaceOnce() {
    TwoFluidSection inlet = section(100.0, 0.2, 0.0, 0.6, 0.4, PipeSection.FlowRegime.STRATIFIED_WAVY, 200_000.0);
    inlet.setGasVelocity(0.5);
    inlet.setLiquidVelocity(0.25);
    TwoFluidSection[] sections = {inlet,
        section(20.0, 0.2, Math.PI / 2, 0.2, 0.8, PipeSection.FlowRegime.SLUG, 150_000.0)};
    Input pipeOnly = SevereSluggingSystemDiagnostic.fromSections(sections, 1, 0.89, 0.0);
    Result reference = SevereSluggingSystemDiagnostic.evaluate(pipeOnly);
    double expectedRatio = 200_000.0 * 0.30 / (0.60 * 100.0 * 800.0 * 9.80665 * 0.10);
    assertEquals(expectedRatio, reference.getPressureBuildUpRatio(), 1.0e-12);
    assertEquals(200.0, reference.getRiserFillingTimeSeconds(), 1.0e-10);
    assertEquals(150_000.0, reference.getEffectiveTopPressurePa());

    double extraGas = pipeOnly.getUpstreamGasVolumeM3();
    Input buffered = SevereSluggingSystemDiagnostic.fromSections(sections, 1, 0.89, 10_000.0, false, extraGas,
        120_000.0);
    Result result = SevereSluggingSystemDiagnostic.evaluate(buffered);
    assertEquals(2.0 * extraGas, buffered.getUpstreamGasVolumeM3(), 1.0e-12);
    assertEquals(130_000.0, result.getEffectiveTopPressurePa());
    assertEquals(0.5 * expectedRatio, result.getPressureBuildUpRatio(), 1.0e-12);
    assertEquals(reference.getRiserFillingTimeSeconds(), result.getRiserFillingTimeSeconds());
    assertTrue(result.getCriticalTopPressurePa() > reference.getCriticalTopPressurePa());
    assertThrows(IllegalArgumentException.class,
        () -> SevereSluggingSystemDiagnostic.fromSections(sections, 1, 0.89, 0.0, false, -0.1, 120_000.0));
    assertThrows(IllegalArgumentException.class,
        () -> SevereSluggingSystemDiagnostic.fromSections(sections, 1, 0.89, 0.0, false, 0.0, Double.NaN));
  }

  /** The filling time uses actual riser volume and independent liquid fluxes, with no inference from reverse flow. */
  @Test
  void distinguishesRiserVolumeFromElevationAndRespectsApplicability() {
    TwoFluidSection inlet = section(100.0, 0.2, 0.0, 0.6, 0.4, PipeSection.FlowRegime.STRATIFIED_WAVY, 200_000.0);
    inlet.setGasVelocity(0.5);
    setOilAndWater(inlet, 0.3, 0.1);
    inlet.setOilVelocity(0.2);
    inlet.setWaterVelocity(0.4);
    TwoFluidSection[] sections = {inlet,
        section(20.0, 0.1, Math.toRadians(30.0), 0.2, 0.8, PipeSection.FlowRegime.SLUG, 150_000.0)};
    Result rejected = SevereSluggingSystemDiagnostic
        .evaluate(SevereSluggingSystemDiagnostic.fromSections(sections, 1, 0.89, 0.0));
    assertTrue(Double.isNaN(rejected.getRiserFillingTimeSeconds()));
    Result mixture = SevereSluggingSystemDiagnostic
        .evaluate(SevereSluggingSystemDiagnostic.fromSections(sections, 1, 0.89, 0.0, true));
    // The riser area is a quarter of the feeder area. Liquid superficial velocity is 0.10 m/s in the feeder.
    assertEquals(50.0, mixture.getRiserFillingTimeSeconds(), 1.0e-10);
    assertEquals((200_000.0 * 0.30 / 60.0) / (800.0 * 9.80665 * 10.0 / 50.0), mixture.getPressureBuildUpRatio(),
        1.0e-12);
    inlet.setGasVelocity(-0.5);
    Result reverse = SevereSluggingSystemDiagnostic
        .evaluate(SevereSluggingSystemDiagnostic.fromSections(sections, 1, 0.89, 0.0, true));
    assertEquals(mixture.getStatus(), reverse.getStatus());
    assertTrue(Double.isNaN(reverse.getPressureBuildUpRatio()));
    assertTrue(Double.isNaN(reverse.getRiserFillingTimeSeconds()));
  }

  @Test
  void higherRiserAndTopPressureAreStabilisingTrends() {
    Result shortRiser = SevereSluggingSystemDiagnostic
        .evaluate(baseInput().riserHeightM(50.0).separatorPressurePa(800_000.0).build());
    Result tallRiser = SevereSluggingSystemDiagnostic
        .evaluate(baseInput().riserHeightM(180.0).separatorPressurePa(800_000.0).build());

    assertEquals(Status.UNSTABLE, shortRiser.getStatus());
    assertEquals(Status.STABLE, tallRiser.getStatus());
    assertTrue(tallRiser.getCriticalTopPressurePa() < shortRiser.getCriticalTopPressurePa());
  }

  @Test
  void rejectsStatesOutsideDocumentedValidityRange() {
    assertEquals(Status.NOT_APPLICABLE_INVALID_TOPOLOGY,
        SevereSluggingSystemDiagnostic.evaluate(baseInput().validFlowlineRiserTopology(false).build()).getStatus());
    assertEquals(Status.NOT_APPLICABLE_NON_STRATIFIED_FLOWLINE,
        SevereSluggingSystemDiagnostic.evaluate(baseInput().flowlineStratified(false).build()).getStatus());
    assertEquals(Status.NOT_APPLICABLE_SINGLE_PHASE,
        SevereSluggingSystemDiagnostic.evaluate(baseInput().upstreamGasVolumeM3(0.0).build()).getStatus());
    assertEquals(Status.NOT_APPLICABLE_SINGLE_PHASE, SevereSluggingSystemDiagnostic
        .evaluate(baseInput().flowlineContainsGasAndLiquid(false).flowlineStratified(false).build()).getStatus());
    assertEquals(Status.NOT_VALIDATED_THREE_PHASE,
        SevereSluggingSystemDiagnostic.evaluate(baseInput().threePhase(true).build()).getStatus());

    Result notApplicable = SevereSluggingSystemDiagnostic
        .evaluate(baseInput().validFlowlineRiserTopology(false).build());
    assertFalse(notApplicable.isApplicable());
    assertTrue(Double.isNaN(notApplicable.getStabilityRatio()));
  }

  @Test
  void liquidMixtureBasisEvaluatesThreePhaseSystemAndFlagsTheResult() {
    Result rejected = SevereSluggingSystemDiagnostic.evaluate(baseInput().threePhase(true).build());
    Result mixture = SevereSluggingSystemDiagnostic
        .evaluate(baseInput().threePhase(true).treatLiquidsAsMixture(true).build());
    Result twoPhase = SevereSluggingSystemDiagnostic.evaluate(baseInput().treatLiquidsAsMixture(true).build());

    assertEquals(Status.NOT_VALIDATED_THREE_PHASE, rejected.getStatus());
    assertFalse(rejected.isLiquidMixtureBasis());
    assertEquals(Status.UNSTABLE, mixture.getStatus());
    assertTrue(mixture.isLiquidMixtureBasis());
    assertEquals(twoPhase.getCriticalTopPressurePa(), mixture.getCriticalTopPressurePa(), 0.0);
    assertFalse(twoPhase.isLiquidMixtureBasis(), "A two-phase system is not on the mixture basis even when selected");
  }

  @Test
  void riserColumnDensityIsTheInSituOilWaterMixture() {
    TwoFluidSection[] sections = new TwoFluidSection[] {
        section(200.0, 0.20, 0.0, 0.50, 0.50, PipeSection.FlowRegime.STRATIFIED_WAVY, 280_000.0),
        section(20.0, 0.20, Math.toRadians(90.0), 0.20, 0.80, PipeSection.FlowRegime.SLUG, 240_000.0),
        section(20.0, 0.20, Math.toRadians(90.0), 0.40, 0.60, PipeSection.FlowRegime.SLUG, 200_000.0)};
    setOilAndWater(sections[0], 0.30, 0.20);
    setOilAndWater(sections[1], 0.20, 0.60);
    setOilAndWater(sections[2], 0.45, 0.15);

    Input rejected = SevereSluggingSystemDiagnostic.fromSections(sections, 1, 0.89, 0.0);
    Input mixture = SevereSluggingSystemDiagnostic.fromSections(sections, 1, 0.89, 0.0, true);
    double expectedDensity = ((0.20 + 0.45) * 800.0 + (0.60 + 0.15) * 1000.0) / (0.80 + 0.60);

    assertTrue(rejected.isThreePhase());
    assertEquals(Status.NOT_VALIDATED_THREE_PHASE, SevereSluggingSystemDiagnostic.evaluate(rejected).getStatus());
    assertEquals(expectedDensity, mixture.getLiquidDensityKgPerM3(), 1.0e-9);
    assertEquals(0.70, mixture.getRiserLiquidHoldup(), 1.0e-12);
    Result result = SevereSluggingSystemDiagnostic.evaluate(mixture);
    assertTrue(result.isApplicable());
    assertTrue(result.isLiquidMixtureBasis());
    double expectedCritical = Math.max(0.0, 0.70 * expectedDensity * SevereSluggingSystemDiagnostic.STANDARD_GRAVITY
        * (mixture.getUpstreamGasVolumeM3() / (mixture.getRiserAreaM2() * 0.89) - 40.0));
    assertEquals(expectedCritical, result.getCriticalTopPressurePa(), 1.0e-6);
  }

  @Test
  void isDeterministicAndSerializable() throws Exception {
    Input input = baseInput().build();
    Result first = SevereSluggingSystemDiagnostic.evaluate(input);
    Result second = SevereSluggingSystemDiagnostic.evaluate(input);
    assertEquals(first.getCriticalTopPressurePa(), second.getCriticalTopPressurePa(), 0.0);
    assertEquals(first.getStatus(), second.getStatus());

    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(first);
    }
    Result restored;
    try (ObjectInputStream inputStream = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      restored = (Result) inputStream.readObject();
    }
    assertEquals(first.getStatus(), restored.getStatus());
    assertEquals(first.getCriticalTopPressurePa(), restored.getCriticalTopPressurePa(), 0.0);
  }

  @Test
  void threePhaseBoundsBracketTheTwoPhaseCriterion() {
    Input.Builder threePhase = baseInput().threePhase(true).oilDensityKgPerM3(800.0).waterDensityKgPerM3(1000.0);
    Result result = SevereSluggingSystemDiagnostic.evaluate(threePhase.separatorPressurePa(1_200_000.0).build());

    double oilOnly = SevereSluggingSystemDiagnostic
        .evaluate(baseInput().liquidDensityKgPerM3(800.0).separatorPressurePa(1_200_000.0).build())
        .getCriticalTopPressurePa();
    double waterOnly = SevereSluggingSystemDiagnostic
        .evaluate(baseInput().liquidDensityKgPerM3(1000.0).separatorPressurePa(1_200_000.0).build())
        .getCriticalTopPressurePa();

    assertEquals(Status.NOT_VALIDATED_THREE_PHASE, result.getStatus());
    assertFalse(result.isApplicable());
    assertFalse(result.isSevereSluggingPossible());
    assertEquals(oilOnly, result.getCriticalTopPressureLowerBoundPa(), 1.0e-9);
    assertEquals(waterOnly, result.getCriticalTopPressureUpperBoundPa(), 1.0e-9);
    assertEquals(1_200_000.0, result.getEffectiveTopPressurePa(), 0.0);
    assertEquals(ThreePhaseBound.INCONCLUSIVE, result.getThreePhaseBound());
    assertTrue(Double.isNaN(result.getCriticalTopPressurePa()));
  }

  @Test
  void threePhaseBoundsAgreeAwayFromTheBracket() {
    Input.Builder threePhase = baseInput().threePhase(true).oilDensityKgPerM3(800.0).waterDensityKgPerM3(1000.0);

    Result low = SevereSluggingSystemDiagnostic.evaluate(threePhase.separatorPressurePa(500_000.0).build());
    Result high = SevereSluggingSystemDiagnostic.evaluate(threePhase.separatorPressurePa(1_500_000.0).build());
    Result choked = SevereSluggingSystemDiagnostic
        .evaluate(threePhase.separatorPressurePa(500_000.0).staticChokePressureDropPa(1_000_000.0).build());
    // Order of the two densities must not matter
    Result swapped = SevereSluggingSystemDiagnostic.evaluate(baseInput().threePhase(true).oilDensityKgPerM3(1000.0)
        .waterDensityKgPerM3(800.0).separatorPressurePa(500_000.0).build());

    assertEquals(ThreePhaseBound.UNSTABLE_FOR_BOTH_BOUNDS, low.getThreePhaseBound());
    assertEquals(ThreePhaseBound.STABLE_FOR_BOTH_BOUNDS, high.getThreePhaseBound());
    assertEquals(ThreePhaseBound.STABLE_FOR_BOTH_BOUNDS, choked.getThreePhaseBound());
    assertEquals(low.getCriticalTopPressureLowerBoundPa(), swapped.getCriticalTopPressureLowerBoundPa(), 0.0);
    assertEquals(low.getCriticalTopPressureUpperBoundPa(), swapped.getCriticalTopPressureUpperBoundPa(), 0.0);
    assertEquals(Status.NOT_VALIDATED_THREE_PHASE, low.getStatus());
    assertEquals(Status.NOT_VALIDATED_THREE_PHASE, high.getStatus());
  }

  @Test
  void threePhaseBoundsNeedDensitiesAndTwoPhaseValidityGates() {
    Result noDensities = SevereSluggingSystemDiagnostic.evaluate(baseInput().threePhase(true).build());
    Result oneDensity = SevereSluggingSystemDiagnostic
        .evaluate(baseInput().threePhase(true).oilDensityKgPerM3(800.0).build());
    Result nonStratified = SevereSluggingSystemDiagnostic.evaluate(baseInput().threePhase(true).oilDensityKgPerM3(800.0)
        .waterDensityKgPerM3(1000.0).flowlineStratified(false).build());
    Result twoPhase = SevereSluggingSystemDiagnostic.evaluate(baseInput().build());

    assertEquals(ThreePhaseBound.NOT_AVAILABLE, noDensities.getThreePhaseBound());
    assertEquals(ThreePhaseBound.NOT_AVAILABLE, oneDensity.getThreePhaseBound());
    assertEquals(ThreePhaseBound.NOT_AVAILABLE, nonStratified.getThreePhaseBound());
    assertEquals(Status.NOT_VALIDATED_THREE_PHASE, nonStratified.getStatus());
    assertTrue(Double.isNaN(noDensities.getCriticalTopPressureUpperBoundPa()));
    assertEquals(ThreePhaseBound.NOT_AVAILABLE, twoPhase.getThreePhaseBound());
    assertThrows(IllegalArgumentException.class, () -> baseInput().oilDensityKgPerM3(-800.0).build());
  }

  @Test
  void extractsOilAndWaterDensitiesForThreePhaseRiser() {
    TwoFluidSection[] sections = new TwoFluidSection[] {
        section(100.0, 0.20, Math.toRadians(-2.0), 0.60, 0.40, PipeSection.FlowRegime.STRATIFIED_SMOOTH, 300_000.0),
        section(30.0, 0.10, Math.toRadians(90.0), 0.30, 0.70, PipeSection.FlowRegime.SLUG, 200_000.0)};
    for (TwoFluidSection section : sections) {
      section.setOilHoldup(0.75 * section.getLiquidHoldup());
      section.setWaterHoldup(0.25 * section.getLiquidHoldup());
      section.setOilDensity(780.0);
      section.setWaterDensity(1020.0);
    }

    Input input = SevereSluggingSystemDiagnostic.fromSections(sections, 1, 0.89, 0.0);
    Result result = SevereSluggingSystemDiagnostic.evaluate(input);

    assertTrue(input.isThreePhase());
    assertTrue(input.hasThreePhaseDensities());
    assertEquals(780.0, input.getOilDensityKgPerM3(), 1.0e-9);
    assertEquals(1020.0, input.getWaterDensityKgPerM3(), 1.0e-9);
    assertEquals(Status.NOT_VALIDATED_THREE_PHASE, result.getStatus());
    assertTrue(result.getCriticalTopPressureUpperBoundPa() > result.getCriticalTopPressureLowerBoundPa());
    assertFalse(result.getThreePhaseBound() == ThreePhaseBound.NOT_AVAILABLE);

    // The two-phase extraction test case has no oil-water split and therefore no bounds
    assertFalse(SevereSluggingSystemDiagnostic.fromSections(
        new TwoFluidSection[] {
            section(100.0, 0.20, 0.0, 0.60, 0.40, PipeSection.FlowRegime.STRATIFIED_SMOOTH, 300_000.0),
            section(30.0, 0.10, Math.toRadians(90.0), 0.30, 0.70, PipeSection.FlowRegime.SLUG, 200_000.0)},
        1, 0.89, 0.0).hasThreePhaseDensities());
  }

  @SuppressWarnings("deprecation")
  @Test
  void preservesLegacyLocalScreenWithoutSettingSystemRisk() {
    TwoFluidSection section = new TwoFluidSection(0.0, 10.0, 0.2, Math.toRadians(45.0));
    section.setInclinedSectionGasCarryoverNumber(0.75);
    section.setInclinedSectionLiquidFallbackPotential(true);

    assertEquals(0.75, section.getSevereSluggingNumber(), 0.0);
    assertTrue(section.isInclinedSectionLiquidFallbackPotential());
    assertFalse(section.isSevereSlugPotential());

    TwoFluidSection cloned = section.clone();
    assertEquals(0.75, cloned.getInclinedSectionGasCarryoverNumber(), 0.0);
    assertTrue(cloned.isInclinedSectionLiquidFallbackPotential());
    assertFalse(cloned.isSevereSlugPotential());
  }

  @Test
  void validatesUnitsAndFractionsAtConstruction() {
    assertThrows(IllegalArgumentException.class, () -> baseInput().separatorPressurePa(0.0).build());
    assertThrows(IllegalArgumentException.class, () -> baseInput().riserAreaM2(Double.NaN).build());
    assertThrows(IllegalArgumentException.class, () -> baseInput().gasCapVoidFraction(0.0).build());
    assertThrows(IllegalArgumentException.class, () -> baseInput().riserLiquidHoldup(1.01).build());
  }

  private static void setOilAndWater(TwoFluidSection section, double oilHoldup, double waterHoldup) {
    section.setOilHoldup(oilHoldup);
    section.setWaterHoldup(waterHoldup);
    section.setOilDensity(800.0);
    section.setWaterDensity(1000.0);
    section.setLiquidDensity((oilHoldup * 800.0 + waterHoldup * 1000.0) / (oilHoldup + waterHoldup));
  }

  private static TwoFluidSection section(double lengthM, double diameterM, double inclinationRad, double gasHoldup,
      double liquidHoldup, PipeSection.FlowRegime regime, double pressurePa) {
    TwoFluidSection section = new TwoFluidSection(0.0, lengthM, diameterM, inclinationRad);
    section.setGasHoldup(gasHoldup);
    section.setLiquidHoldup(liquidHoldup);
    section.setLiquidDensity(800.0);
    section.setPressure(pressurePa);
    section.setFlowRegime(regime);
    return section;
  }
}

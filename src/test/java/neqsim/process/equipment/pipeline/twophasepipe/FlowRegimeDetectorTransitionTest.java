package neqsim.process.equipment.pipeline.twophasepipe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.PipeSection.FlowRegime;
import neqsim.process.equipment.pipeline.twophasepipe.closure.SlugForceBalance;

/**
 * Qualification of continuous dispersed-bubble source ownership.
 *
 * <p>
 * Reference: Taitel, Barnea and Dukler (1980), transition line B and the 0.52 no-slip gas packing
 * limit, AIChE Journal 26, 345-354.
 *
 * @see <a href="https://doi.org/10.1002/aic.690260304">Taitel, Barnea and Dukler (1980)</a>
 * </p>
 */
class FlowRegimeDetectorTransitionTest {
  private static final double DIAMETER_M = 0.0762;
  private static final double LIQUID_DENSITY_KG_PER_M3 = 856.0;
  private static final double GAS_DENSITY_KG_PER_M3 = 1.204;
  private static final double LIQUID_VISCOSITY_PA_S = 0.003;
  private static final double GAS_VISCOSITY_PA_S = 1.8e-5;
  private static final double SURFACE_TENSION_N_PER_M = 0.020;

  @Test
  void turbulentBreakupBoundaryBlendsSlugAndDispersedSourcesContinuously() {
    FlowRegimeDetector detector = new FlowRegimeDetector();
    detector.setBlendDispersedBubbleTransitions(true);
    double criticalVelocity = FlowRegimeDetector.dispersedBubbleCriticalMixtureVelocity(DIAMETER_M,
        LIQUID_DENSITY_KG_PER_M3, GAS_DENSITY_KG_PER_M3, LIQUID_VISCOSITY_PA_S,
        SURFACE_TENSION_N_PER_M);

    TwoFluidSection lower = sectionAtMixtureVelocity(criticalVelocity * (1.0 - 1.0e-6));
    TwoFluidSection centre = sectionAtMixtureVelocity(criticalVelocity);
    TwoFluidSection upper = sectionAtMixtureVelocity(criticalVelocity * (1.0 + 1.0e-6));
    detector.classify(lower);
    detector.classify(centre);
    detector.classify(upper);

    Map<FlowRegime, Double> centreWeights = centre.getRegimeWeights();
    assertNotNull(centreWeights);
    assertEquals(0.5, centreWeights.get(FlowRegime.SLUG), 1.0e-12);
    assertEquals(0.5, centreWeights.get(FlowRegime.DISPERSED_BUBBLE), 1.0e-12);
    assertEquals(0.5, detector.dispersedBubbleTransitionShare(centre), 1.0e-12);

    SlugForceBalance balance = new SlugForceBalance();
    SlugForceBalance.Forces lowerForces = balance.evaluate(lower);
    SlugForceBalance.Forces centreForces = balance.evaluate(centre);
    SlugForceBalance.Forces upperForces = balance.evaluate(upper);
    assertMidpointContinuous(lowerForces.gasWall + lowerForces.liquidWall,
        centreForces.gasWall + centreForces.liquidWall,
        upperForces.gasWall + upperForces.liquidWall);
    assertMidpointContinuous(lowerForces.interfaceForce, centreForces.interfaceForce,
        upperForces.interfaceForce);
  }

  @Test
  void fixedDimensionlessBandsRecoverSingleRegimeEndpoints() {
    FlowRegimeDetector detector = new FlowRegimeDetector();
    detector.setBlendDispersedBubbleTransitions(true);
    double criticalVelocity = FlowRegimeDetector.dispersedBubbleCriticalMixtureVelocity(DIAMETER_M,
        LIQUID_DENSITY_KG_PER_M3, GAS_DENSITY_KG_PER_M3, LIQUID_VISCOSITY_PA_S,
        SURFACE_TENSION_N_PER_M);

    TwoFluidSection belowBand = sectionAtMixtureVelocity(0.84 * criticalVelocity);
    TwoFluidSection aboveBand = sectionAtMixtureVelocity(1.16 * criticalVelocity);
    detector.classify(belowBand);
    detector.classify(aboveBand);

    assertEquals(FlowRegime.SLUG, belowBand.getFlowRegime());
    assertNull(belowBand.getRegimeWeights());
    assertEquals(FlowRegime.DISPERSED_BUBBLE, aboveBand.getFlowRegime());
    assertNull(aboveBand.getRegimeWeights());
  }

  private static TwoFluidSection sectionAtMixtureVelocity(double mixtureVelocity) {
    double gasSuperficialFraction = 0.35;
    double gasHoldup = 0.25;
    double liquidHoldup = 1.0 - gasHoldup;
    TwoFluidSection section = new TwoFluidSection(0.0, 1.0, DIAMETER_M, Math.PI / 2.0);
    section.setPressure(2.3e5);
    section.setTemperature(298.15);
    section.setGasHoldup(gasHoldup);
    section.setLiquidHoldup(liquidHoldup);
    section.setGasVelocity(gasSuperficialFraction * mixtureVelocity / gasHoldup);
    section.setLiquidVelocity((1.0 - gasSuperficialFraction) * mixtureVelocity / liquidHoldup);
    section.setGasDensity(GAS_DENSITY_KG_PER_M3);
    section.setLiquidDensity(LIQUID_DENSITY_KG_PER_M3);
    section.setGasViscosity(GAS_VISCOSITY_PA_S);
    section.setLiquidViscosity(LIQUID_VISCOSITY_PA_S);
    section.setSurfaceTension(SURFACE_TENSION_N_PER_M);
    section.setRoughness(1.5e-6);
    return section;
  }

  private static void assertMidpointContinuous(double lower, double centre, double upper) {
    double scale = Math.max(1.0, Math.abs(centre));
    assertTrue(Double.isFinite(lower) && Double.isFinite(centre) && Double.isFinite(upper));
    assertTrue(Math.abs(centre - 0.5 * (lower + upper)) / scale < 1.0e-8,
        "source ownership must not introduce a finite jump");
  }
}

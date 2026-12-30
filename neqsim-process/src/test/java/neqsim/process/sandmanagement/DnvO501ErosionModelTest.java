package neqsim.process.sandmanagement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link DnvO501ErosionModel} against worked examples and equations of DNV-RP-O501.
 *
 * @author NeqSim
 * @version 1.0
 */
public class DnvO501ErosionModelTest {

  private DnvO501ErosionModel sec47Example() {
    DnvO501ErosionModel m = new DnvO501ErosionModel();
    m.setPipeDiameter(0.1);
    m.setSuperficialVelocities(5.0, 10.0);
    m.setLiquidProperties(800.0, 1.0e-3);
    m.setGasProperties(100.0, 1.5e-5);
    m.setParticleDiameter(250.0e-6);
    m.setSandRateTonPerYear(0.1);
    return m;
  }

  @Test
  void bendReproducesStandardWorkedExample() {
    ErosionResult r = sec47Example().bend(1.5);
    assertEquals(0.014, r.getRelativeLossMmPerTon(), 0.014 * 0.05);
    assertEquals(0.0014, r.getAnnualLossMmPerYear(), 0.0014 * 0.05);
    assertEquals(3, r.getErosionClass());
    assertEquals(2.5, r.getDetail("C1"), 1e-12);
  }

  @Test
  void documentationExampleMatchesStandardWorkedExample() {
    DnvO501ErosionModel model = new DnvO501ErosionModel();
    model.setPipeDiameter(0.1);
    model.setSuperficialVelocities(5.0, 10.0);
    model.setLiquidProperties(800.0, 1.0e-3);
    model.setGasProperties(100.0, 1.5e-5);
    model.setParticleDiameter(250.0e-6);
    model.setSandRateTonPerYear(0.1);
    ErosionResult bend = model.bend(1.5);
    assertEquals(0.014, bend.getRelativeLossMmPerTon(), 0.0007);
    assertEquals(0.0014, bend.getAnnualLossMmPerYear(), 0.00007);
    assertTrue(bend.yearsToConsumeAllowance(0.5) > 100.0);
  }

  @Test
  void impactAngleFunctionMatchesFigure32() {
    assertEquals(0.0, DnvO501ErosionModel.impactAngleFunction(0.0, true), 1e-12);
    assertEquals(0.6, DnvO501ErosionModel.impactAngleFunction(Math.PI / 2.0, true), 1e-6);
    assertEquals(0.996, DnvO501ErosionModel.impactAngleFunction(Math.toRadians(35.0), true), 0.01);
    assertEquals(0.5, DnvO501ErosionModel.impactAngleFunction(Math.PI / 4.0, false), 1e-12);
  }

  @Test
  void straightPipeIsConsistentWithAnnualCoefficient() {
    DnvO501ErosionModel m = sec47Example();
    ErosionResult r = m.straightPipe();
    double up = 15.0;
    assertEquals(8.0e-10 * Math.pow(up, 2.6) / 0.01, r.getRelativeLossMmPerTon(), 1e-12);
    double mp = 0.1 * 1000.0 / (365.0 * 24.0 * 3600.0);
    assertEquals(2.5e-5 * Math.pow(up, 2.6) / 0.01 * mp, r.getAnnualLossMmPerYear(), 1e-12);
    assertEquals(r.getAnnualLossMmPerYear(), r.getRelativeLossMmPerTon() * mp * DnvO501ErosionModel.C_UNIT / 1.0e6,
        0.02 * r.getAnnualLossMmPerYear());
  }

  @Test
  void geometryFactorScalesBendLinearly() {
    DnvO501ErosionModel m = sec47Example();
    double single = m.bend(1.5).getRelativeLossMmPerTon();
    m.setGeometryFactor(2.0);
    assertEquals(2.0 * single, m.bend(1.5).getRelativeLossMmPerTon(), 1e-12);
    assertEquals(2.0 * single, m.flexiblePipeBend(1.5).getRelativeLossMmPerTon(), 1e-12);
  }

  @Test
  void blindedTeeUsesLowDensityRatioBranch() {
    DnvO501ErosionModel m = sec47Example();
    ErosionResult r = m.blindedTee();
    double beta = 2650.0 / m.getMixtureDensity();
    assertTrue(beta < 40.0);
    assertEquals(3.0 / Math.pow(beta, 0.3), r.getDetail("C1"), 1e-9);
    assertTrue(r.getRelativeLossMmPerTon() > 0.0);
    assertEquals(0.14 / beta, r.getDetail("gamma_c"), 1e-9);
  }

  @Test
  void blindedTeeUsesHighDensityRatioBranchForGas() {
    DnvO501ErosionModel m = new DnvO501ErosionModel();
    m.setPipeDiameter(0.2);
    m.setSuperficialVelocities(0.0, 20.0);
    m.setGasProperties(20.0, 1.2e-5);
    m.setParticleDiameter(100.0e-6);
    m.setSandRateGramPerS(0.1);
    ErosionResult r = m.blindedTee();
    assertEquals(1.0, r.getDetail("C1"), 1e-12);
    assertTrue(r.getDetail("G") > 0.0);
    assertTrue(r.getRelativeLossMmPerTon() > 0.0);
  }

  @Test
  void reducerAcceleratesFlowAndScalesWithAreaRatio() {
    DnvO501ErosionModel m = sec47Example();
    ErosionResult r = m.reducer(0.05, 30.0);
    assertEquals(15.0 * 4.0, r.getParticleVelocity(), 1e-9);
    assertEquals(0.75, r.getDetail("A_ratio"), 1e-12);
    assertTrue(r.getRelativeLossMmPerTon() > m.bend(1.5).getRelativeLossMmPerTon() * 0.1);
  }

  @Test
  void probeRoundTripRecoversSandRate() {
    DnvO501ErosionModel m = sec47Example();
    ErosionResult probe = m.probe(45.0, false);
    double recovered = m.sandRateFromProbeKgPerS(probe.getAnnualLossMmPerYear(), 45.0, false);
    assertEquals(m.getSandRateKgPerS(), recovered, 1e-12);
    assertTrue(m.probe(45.0, true).getRelativeLossMmPerTon() >= probe.getRelativeLossMmPerTon());
  }

  @Test
  void lowVelocityProbeWarns() {
    DnvO501ErosionModel m = new DnvO501ErosionModel();
    m.setSuperficialVelocities(2.0, 0.0);
    m.setSandRateGramPerS(0.01);
    assertFalse(m.probe(45.0, false).getWarnings().isEmpty());
  }

  @Test
  void chokeGalleryFollowsTable45() {
    DnvO501ErosionModel m = sec47Example();
    ErosionResult r = m.chokeGallery(0.03, 0.01, 0.02, 0.05);
    double ag = 2.0 * 0.02 * 0.01;
    assertEquals(0.75 * 0.05 / ag, r.getParticleVelocity(), 1e-9);
    assertEquals(1.25, r.getDetail("C1"), 1e-12);
  }

  @Test
  void flowFacingWeldAndDownstreamWeldAreFinite() {
    DnvO501ErosionModel m = sec47Example();
    assertTrue(m.weldFlowFacing(60.0).getRelativeLossMmPerTon() > 0.0);
    ErosionResult down = m.weldDownstream(0.0);
    assertEquals(m.straightPipe().getAnnualLossMmPerYear(), down.getAnnualLossMmPerYear(),
        0.02 * down.getAnnualLossMmPerYear());
  }

  @Test
  void barriteErodesFiftyTimesLessThanSand() {
    DnvO501ErosionModel m = sec47Example();
    double sand = m.bend(1.5).getRelativeLossMmPerTon();
    m.setErosiveAgent(ErosiveAgent.CALCITE);
    m.setParticleDensity(2650.0);
    assertEquals(sand / 50.0, m.bend(1.5).getRelativeLossMmPerTon(), sand / 50.0 * 1e-9);
  }

  @Test
  void blackOilModelMatchesEquations414To417() {
    DnvO501ErosionModel m = new DnvO501ErosionModel();
    m.setPipeDiameter(0.2);
    double wc = 0.2;
    double gor = 200.0;
    m.setBlackOilFlow(5000.0, wc, gor, 30.0, 330.0, 800.0, 1000.0, 20.0, 0.9, 2.0e-3, 5.0e-4, 1.2e-5);
    double wcr = wc / (1.0 - wc);
    double gasFactor = 330.0 * 0.9 / (30.0 * 288.9);
    double area = Math.PI / 4.0 * 0.04;
    double qm = 5000.0 * (1.0 + wcr + gor * gasFactor) / 86400.0;
    assertEquals(qm / area, m.getMixtureVelocity(), 1e-9);
    double rhoGasStd = 1.0e5 * 20.0 / (8314.0 * 288.9);
    double rho = (800.0 + wcr * 1000.0 + gor * rhoGasStd) / (1.0 + wcr + gor * gasFactor);
    assertEquals(rho, m.getMixtureDensity(), 1e-9);
    double mu = (2.0e-3 + wcr * 5.0e-4 + gor * gasFactor * 1.2e-5) / (1.0 + wcr + gor * gasFactor);
    assertEquals(mu, m.getMixtureViscosity(), 1e-12);
  }

  @Test
  void concentrationBasisGivesConsistentSandRate() {
    DnvO501ErosionModel m = sec47Example();
    m.setSandConcentrationPpmW(10.0);
    double area = Math.PI / 4.0 * 0.01;
    double massFlow = m.getMixtureDensity() * 15.0 * area;
    assertEquals(massFlow * 10.0e-6, m.getSandRateKgPerS(), 1e-12);
    m.setSandConcentrationPpmV(10.0);
    assertEquals(10.0, m.getSandConcentrationPpmV(), 1e-9);
  }

  @Test
  void rangeWarningsAreRaised() {
    DnvO501ErosionModel m = sec47Example();
    m.setParticleDiameter(10.0e-6);
    assertFalse(m.bend(1.5).getWarnings().isEmpty());
  }

  @Test
  void erosionClassesFollowTable21() {
    assertEquals(1, DnvO501ErosionModel.classOfErosiveService(3.0));
    assertEquals(3, DnvO501ErosionModel.classOfErosiveService(15.0));
    assertEquals(6, DnvO501ErosionModel.classOfErosiveService(60.0));
    assertEquals(5000.0, DnvO501ErosionModel.relativeErosionPotential(6), 1e-12);
  }

  @Test
  void toleranceHelpersAreConsistent() {
    ErosionResult r = sec47Example().bend(1.5);
    assertEquals(0.5 / r.getRelativeLossMmPerTon(), r.sandToConsumeAllowanceTon(0.5), 1e-9);
    assertEquals(0.5 / r.getAnnualLossMmPerYear(), r.yearsToConsumeAllowance(0.5), 1e-9);
    assertTrue(r.toJson().contains("relativeLoss_mm_per_ton"));
  }

  /** Verifies that invalid erosion predictions cannot be reported as unlimited service life or sand capacity. */
  @Test
  void invalidLossCannotYieldUnlimitedCapacity() {
    for (double loss : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -1.0}) {
      ErosionResult invalid = new ErosionResult("test", loss, loss, 10.0, 10.0, 0.1);
      assertThrows(IllegalStateException.class, () -> invalid.sandToConsumeAllowanceTon(0.5));
      assertThrows(IllegalStateException.class, () -> invalid.yearsToConsumeAllowance(0.5));
      assertThrows(IllegalStateException.class, () -> invalid.maxTolerableSandRateKgPerDay(0.5, 20.0));
    }
    ErosionResult zero = new ErosionResult("test", 0.0, 0.0, 10.0, 10.0, 0.0);
    assertEquals(Double.POSITIVE_INFINITY, zero.sandToConsumeAllowanceTon(0.5));
    assertEquals(Double.POSITIVE_INFINITY, zero.yearsToConsumeAllowance(0.5));
    assertEquals(Double.POSITIVE_INFINITY, zero.maxTolerableSandRateKgPerDay(0.5, 20.0));
    ErosionResult noSand = new ErosionResult("test", 0.01, 0.0, 10.0, 10.0, 0.0);
    assertEquals(Double.POSITIVE_INFINITY, noSand.yearsToConsumeAllowance(0.5));
    assertEquals(50.0, noSand.sandToConsumeAllowanceTon(0.5), 1e-12);
    assertEquals(50000.0 / (20.0 * 365.0), noSand.maxTolerableSandRateKgPerDay(0.5, 20.0), 1e-12);
  }

  /** Verifies that invalid design inputs fail even when the predicted erosion is zero. */
  @Test
  void invalidAllowanceAndDesignLifeAreRejected() {
    ErosionResult zero = new ErosionResult("test", 0.0, 0.0, 10.0, 10.0, 0.0);
    for (double allowance : new double[] {Double.NaN, Double.POSITIVE_INFINITY, -1.0}) {
      assertThrows(IllegalArgumentException.class, () -> zero.sandToConsumeAllowanceTon(allowance));
      assertThrows(IllegalArgumentException.class, () -> zero.yearsToConsumeAllowance(allowance));
      assertThrows(IllegalArgumentException.class, () -> zero.maxTolerableSandRateKgPerDay(allowance, 20.0));
    }
    for (double life : new double[] {Double.NaN, Double.POSITIVE_INFINITY, -1.0, 0.0}) {
      assertThrows(IllegalArgumentException.class, () -> zero.maxTolerableSandRateKgPerDay(0.5, life));
    }
  }

  @Test
  void fluidBasedFlowUsesRigorousPhaseProperties() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 40.0, 30.0);
    fluid.addComponent("methane", 0.80);
    fluid.addComponent("n-heptane", 0.20);
    fluid.setMixingRule("classic");
    fluid.setTotalFlowRate(20000.0, "kg/hr");
    new neqsim.thermodynamicoperations.ThermodynamicOperations(fluid).TPflash();
    DnvO501ErosionModel m = new DnvO501ErosionModel();
    m.setFromFluid(fluid, 0.15);
    assertTrue(m.getMixtureVelocity() > 0.0);
    assertTrue(m.getMixtureDensity() > 1.0);
    m.setSandRateGramPerS(0.05);
    assertTrue(m.bend(1.5).getAnnualLossMmPerYear() > 0.0);
  }

  /** For concentration inputs the actual gallery throughput determines the sand mass flux. */
  @Test
  void galleryUsesLocalThroughputForBothConcentrationBases() {
    DnvO501ErosionModel m = sec47Example();
    m.setSandConcentrationPpmV(10.0);
    ErosionResult r = m.chokeGallery(0.03, 0.01, 0.02, 0.05);
    double mp = 2650.0 * 0.05 * 1e-5;
    assertEquals(mp, r.getSandRateKgPerS(), 1e-12);
    assertEquals(r.getRelativeLossMmPerTon() * mp * 31536.0, r.getAnnualLossMmPerYear(), 1e-10);
    m.setSandConcentrationPpmW(10.0);
    assertEquals(m.getMixtureDensity() * 0.05 * 1e-5, m.chokeGallery(0.03, 0.01, 0.02, 0.05).getSandRateKgPerS(),
        1e-12);
    m.setSandRateKgPerS(mp);
    assertEquals(mp, m.chokeGallery(0.03, 0.01, 0.02, 0.02).getSandRateKgPerS(), 1e-12);
  }

  /** Probe inversion must respect its stated validity threshold including the boundary. */
  @Test
  void probeInversionChecksVelocityAndMeasurement() {
    DnvO501ErosionModel m = sec47Example();
    m.setSuperficialVelocities(4.999, 0);
    assertThrows(IllegalStateException.class, () -> m.sandRateFromProbeKgPerS(1, 45, false));
    m.setSuperficialVelocities(5, 0);
    assertEquals(m.getSandRateKgPerS(),
        m.sandRateFromProbeKgPerS(m.probe(45, false).getAnnualLossMmPerYear(), 45, false), 1e-12);
    assertThrows(IllegalArgumentException.class, () -> m.sandRateFromProbeKgPerS(-1, 45, false));
    assertThrows(IllegalArgumentException.class, () -> m.sandRateFromProbeKgPerS(1, 0, true));
  }

  /** Invalid geometry and rates cannot produce usable engineering limits. */
  @Test
  void erosionRejectsInvalidInputs() {
    DnvO501ErosionModel m = sec47Example();
    assertThrows(IllegalArgumentException.class, () -> m.reducer(0.1, 30));
    assertThrows(IllegalArgumentException.class, () -> m.reducer(0.11, 30));
    assertThrows(IllegalArgumentException.class, () -> m.bend(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> m.chokeGallery(1, 0, 1, 1));
    assertThrows(IllegalArgumentException.class, () -> m.setGeometryFactor(0));
    assertThrows(IllegalArgumentException.class, () -> m.setSuperficialVelocities(-1, 1));
    assertThrows(IllegalArgumentException.class, () -> m.setSandRateKgPerS(-1));
    assertThrows(IllegalArgumentException.class,
        () -> m.setBlackOilFlow(1, 1, 1, 1, 300, 800, 1000, 20, 1, 1e-3, 1e-3, 1e-5));
    assertEquals(15.0, m.getMixtureVelocity());
  }
}

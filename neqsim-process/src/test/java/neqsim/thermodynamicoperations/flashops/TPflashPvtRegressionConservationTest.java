package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.pvtsimulation.regression.PVTRegression;
import neqsim.pvtsimulation.regression.RegressionParameter;
import neqsim.pvtsimulation.regression.RegressionResult;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;

/** Regression for the bounded synthetic condensate calibration retained by issue #5711. */
class TPflashPvtRegressionConservationTest extends neqsim.NeqSimTest {
  /** Exact CCE pressure schedule in bara. */
  private static final double[] PRESSURES = {450.0, 350.0, 250.0, 150.0, 100.0, 50.0};
  /** Historical CCE observations whose calibration visits the incipient split at 343.6584 bara. */
  private static final double[] HISTORICAL_RELATIVE_VOLUMES = {0.8818646539990737, 0.9895841502339903,
      1.2523406069893022, 1.9944112681257402, 3.023300270092615, 6.294377074774111};

  /** Verifies both phases at the specific dew-side trial rejected by the historical calibration. */
  @Test
  void incipientCondensateSplitClosesFugacityAndInventory() {
    SystemInterface fluid = createCondensate();
    RegressionParameter.BIP_METHANE_C7PLUS.applyToFluid(fluid, 0.02598142857142857);
    fluid.setPressure(343.65843391418457);
    new TPflash(fluid).run();
    assertEquals(2, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType("gas") && fluid.hasPhaseType("oil"));
    double liquidFraction = fluid.getPhase("oil").getBeta();
    assertTrue(liquidFraction > 0.0 && liquidFraction < 1.0e-4);
    assertQualifiedEndpoint(fluid);
  }

  /**
   * Retains the original bounded calibration path that exposed the nonconservative flash. The historical observations
   * predate the corrected CCE volume convention.
   */
  @Tag("slow")
  @Test
  void boundedCondensateCalibrationRetainsConservativeEndpoint() {
    RegressionResult result = calibrate(HISTORICAL_RELATIVE_VOLUMES);
    assertTrue(Double.isFinite(result.getTotalObjective()));
    assertEndpointAgreement(result);
  }

  /** Checks fit quality against the frozen CCE reference generated with the current volume convention. */
  @Tag("slow")
  @Test
  void currentCondensateReferenceRetainsBoundedFit() {
    // CONDENSATE-CCE/relative_volume in devtools/pvt_examples/condensate_reference.json, BIP = 0.025.
    double[] relativeVolumes = {0.8869350556111226, 0.9900451161927425, 1.2415579353315134, 1.9518745771654613,
        2.9367362877339165, 6.067840120259794};
    RegressionResult result = calibrate(relativeVolumes);
    assertTrue(result.getTotalObjective() < 1.0e-6, "Same-EOS fixture must retain its bounded numerical fit");
    assertEndpointAgreement(result);
  }

  /** Regresses the methane/heavy interaction parameter on the six CCE pressures. */
  private static RegressionResult calibrate(double[] relativeVolumes) {
    PVTRegression regression = new PVTRegression(createCondensate());
    regression.setVerbose(false);
    regression.setMaxIterations(15);
    regression.addCCEData(PRESSURES, relativeVolumes, 383.15);
    regression.addRegressionParameter(RegressionParameter.BIP_METHANE_C7PLUS, 0.024, 0.026, 0.0248);
    RegressionResult result = regression.runRegression();
    double fittedBip = result.getOptimizedValue(RegressionParameter.BIP_METHANE_C7PLUS);
    assertTrue(Double.isFinite(fittedBip) && fittedBip >= 0.024 && fittedBip <= 0.026);
    return result;
  }

  /** Compares ordinary and explicit multiphase paths on the fitted fluid at each pressure. */
  private static void assertEndpointAgreement(RegressionResult result) {
    for (double pressure : PRESSURES) {
      SystemInterface ordinary = result.getTunedFluid().clone();
      ordinary.setTemperature(383.15);
      ordinary.setPressure(pressure);
      new TPflash(ordinary).run();
      assertQualifiedEndpoint(ordinary);

      SystemInterface explicit = result.getTunedFluid().clone();
      explicit.setTemperature(383.15);
      explicit.setPressure(pressure);
      explicit.setMultiPhaseCheck(true);
      new TPflash(explicit).run();
      assertQualifiedEndpoint(explicit);
      assertEquals(explicit.getNumberOfPhases(), ordinary.getNumberOfPhases(),
          "Ordinary and explicit stability paths must select the same topology");
      assertEquals(explicit.getGibbsEnergy(), ordinary.getGibbsEnergy(),
          Math.max(1.0e-6, Math.abs(explicit.getGibbsEnergy()) * 1.0e-8));
    }
  }

  /** Creates the exact characterized synthetic PR condensate fixture. */
  private static SystemInterface createCondensate() {
    SystemInterface fluid = new SystemPrEos(383.15, 400.0);
    String[] names = {"methane", "ethane", "propane", "n-butane", "n-pentane", "n-hexane"};
    double[] fractions = {0.80, 0.06, 0.04, 0.02, 0.01, 0.01};
    for (int component = 0; component < names.length; component++) {
      fluid.addComponent(names[component], fractions[component]);
    }
    fluid.addTBPfraction("C7", 0.01, 0.092, 0.727);
    fluid.addTBPfraction("C8", 0.01, 0.104, 0.749);
    fluid.addPlusFraction("C10", 0.04, 0.180, 0.810);
    fluid.setMixingRule(2);
    fluid.init(0);
    fluid.getCharacterization().setPlusFractionModel("Pedersen");
    fluid.getCharacterization().configureLumping().model("PVTlumpingModel").plusFractionGroups(3).build();
    fluid.getCharacterization().characterisePlusFraction();
    fluid.setMixingRule(2);
    fluid.init(0);
    return fluid;
  }

  /** Verifies normalized phases, component inventory and interphase fugacity equality. */
  private static void assertQualifiedEndpoint(SystemInterface fluid) {
    fluid.init(1);
    double betaSum = 0.0;
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      double beta = fluid.getBeta(phase);
      assertTrue(Double.isFinite(beta) && beta > 0.0 && beta <= 1.0);
      betaSum += beta;
      double compositionSum = 0.0;
      for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
        double composition = fluid.getPhase(phase).getComponent(component).getx();
        assertTrue(Double.isFinite(composition) && composition >= 0.0 && composition <= 1.0);
        compositionSum += composition;
      }
      assertEquals(1.0, compositionSum, 1.0e-10);
    }
    assertEquals(1.0, betaSum, 1.0e-10);

    for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
      double recovered = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        recovered += fluid.getBeta(phase) * fluid.getPhase(phase).getComponent(component).getx();
      }
      assertEquals(fluid.getComponent(component).getz(), recovered, 1.0e-10, "Component inventory must close");
      if (fluid.getNumberOfPhases() == 2 && fluid.getComponent(component).getz() > 1.0e-50) {
        double first = fluid.getPhase(0).getComponent(component).getx()
            * fluid.getPhase(0).getComponent(component).getFugacityCoefficient();
        double second = fluid.getPhase(1).getComponent(component).getx()
            * fluid.getPhase(1).getComponent(component).getFugacityCoefficient();
        assertEquals(0.0, Math.log(first / second), 1.0e-8, "Component fugacities must agree");
      }
    }
    assertTrue(Double.isFinite(fluid.getGibbsEnergy()));
  }
}

package neqsim.pvtsimulation.flowassurance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import neqsim.thermo.characterization.PCSAFTPseudoComponent;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests of the PC-SAFT precipitant titration of an asphaltene solution.
 *
 * <p>
 * The asphaltene and additive parameters in this class are illustrative. They are chosen so that the model oil shows an
 * n-heptane onset; they are not fitted to any crude oil or product.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class PCSAFTAsphalteneTitrationTest {
  /** Onset of the reference solution without additive, in n-heptane mass fraction. */
  private static double referenceOnset;

  /**
   * Creates an illustrative asphaltene.
   *
   * @param segmentEnergyK segment energy in kelvin
   * @return asphaltene pseudo-component
   */
  private static PCSAFTPseudoComponent asphaltene(double segmentEnergyK) {
    return PCSAFTPseudoComponent.of("Asph", 1700.0, 33.0, 4.2, segmentEnergyK, "illustrative values for a unit test");
  }

  /**
   * Creates a titration of 2 g asphaltene in 1 kg toluene with n-heptane at 25 degrees Celsius.
   *
   * @param segmentEnergyK asphaltene segment energy in kelvin
   * @return titration
   */
  private static PCSAFTAsphalteneTitration titration(double segmentEnergyK) {
    return new PCSAFTAsphalteneTitration(298.15, 1.01325).addSolvent("toluene", 1.0)
        .setAsphaltene(asphaltene(segmentEnergyK), 0.002).setPrecipitant("n-heptane").setOnsetTolerance(2.0e-3);
  }

  /**
   * Calculates the reference onset once.
   */
  @BeforeAll
  public static void calculateReferenceOnset() {
    referenceOnset = titration(400.0).calcOnsetPrecipitantMassFraction();
  }

  /**
   * The solution is stable in toluene, becomes unstable on n-heptane addition and precipitates more with more
   * n-heptane.
   */
  @Test
  public void heptaneAdditionCausesOnsetAndGrowingPrecipitation() {
    PCSAFTAsphalteneTitration titration = titration(400.0);
    assertTrue(referenceOnset > 0.30 && referenceOnset < 0.42, "onset " + referenceOnset);
    assertEquals(0.0, titration.calcPrecipitatedFraction(0.0), 0.0);
    assertEquals(0.0, titration.calcPrecipitatedFraction(titration.toPrecipitantMassKg(referenceOnset - 0.02)), 0.0);
    double justAbove = titration.calcPrecipitatedFraction(titration.toPrecipitantMassKg(referenceOnset + 0.02));
    double farAbove = titration.calcPrecipitatedFraction(titration.toPrecipitantMassKg(0.90));
    assertTrue(justAbove > 0.0 && justAbove < farAbove, "fractions " + justAbove + " and " + farAbove);
    assertTrue(farAbove > 0.95 && farAbove <= 1.0);
  }

  /**
   * The dedicated two-liquid solver agrees with the general multiphase flash of NeqSim where that flash converges.
   */
  @Test
  public void precipitatedFractionAgreesWithGeneralMultiphaseFlash() {
    PCSAFTAsphalteneTitration titration = titration(400.0);
    double heptaneKg = 1.5;
    SystemInterface fluid = titration.createFluid(heptaneKg);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(2, fluid.getNumberOfPhases());
    int richPhase = fluid.getPhase(0).getComponent("Asph_PC").getx() > fluid.getPhase(1).getComponent("Asph_PC").getx()
        ? 0
        : 1;
    assertTrue(fluid.getPhase(richPhase).getType() != PhaseType.GAS);
    double total = fluid.getPhase(0).getComponent("Asph_PC").getNumberOfMolesInPhase()
        + fluid.getPhase(1).getComponent("Asph_PC").getNumberOfMolesInPhase();
    double expected = fluid.getPhase(richPhase).getComponent("Asph_PC").getNumberOfMolesInPhase() / total;
    assertEquals(expected, titration.calcPrecipitatedFraction(heptaneKg), 1.0e-5);
  }

  /**
   * A more strongly self-attracting asphaltene precipitates earlier; a weakly attracting one stays in solution.
   */
  @Test
  public void asphalteneSegmentEnergyControlsStability() {
    double strongOnset = titration(420.0).calcOnsetPrecipitantMassFraction();
    assertTrue(strongOnset < referenceOnset - 0.1, "onset " + strongOnset + " vs " + referenceOnset);
    assertTrue(Double.isNaN(titration(380.0).calcOnsetPrecipitantMassFraction()));
  }

  /**
   * The direction of the additive effect follows from its parameters: an additive that attracts the asphaltene and is
   * itself well solvated delays the onset, one that attracts the asphaltene and is poorly solvated advances it.
   */
  @Test
  public void additiveCharacterDecidesBetweenStabilisingAndFlocculating() {
    PCSAFTPseudoComponent solvated = PCSAFTPseudoComponent.saturates("AlkylAdditive", 400.0);
    PCSAFTAsphalteneTitration stabilised = titration(400.0).setAdditive(solvated, 0.02).setBinaryInteraction("Asph_PC",
        solvated.getComponentName(), -0.03);
    double stabilisedOnset = stabilised.calcOnsetPrecipitantMassFraction();
    assertTrue(stabilisedOnset > referenceOnset + 0.002, "onset " + stabilisedOnset + " vs " + referenceOnset);

    PCSAFTPseudoComponent condensed = PCSAFTPseudoComponent.aromaticsResins("AromaticAdditive", 400.0, 1.0);
    PCSAFTAsphalteneTitration flocculated = titration(400.0).setAdditive(condensed, 0.02)
        .setBinaryInteraction("Asph_PC", condensed.getComponentName(), -0.03);
    double flocculatedOnset = flocculated.calcOnsetPrecipitantMassFraction();
    assertTrue(flocculatedOnset < referenceOnset - 0.05, "onset " + flocculatedOnset + " vs " + referenceOnset);
  }

  /**
   * A high molar mass polymer additive, whose fugacity coefficient underflows a double, is handled.
   */
  @Test
  public void polymerAdditiveIsHandled() {
    PCSAFTPseudoComponent polymer = PCSAFTPseudoComponent.polymer("PS", 20000.0, 0.0190, 4.1071, 267.0,
        "illustrative polymer parameters");
    double onset = titration(400.0).setAdditive(polymer, 0.002).calcOnsetPrecipitantMassFraction();
    assertEquals(referenceOnset, onset, 0.02);
  }

  /**
   * An additive with zero mass is ignored, including its interaction parameters.
   */
  @Test
  public void zeroAdditiveMassGivesReferenceResult() {
    PCSAFTPseudoComponent additive = PCSAFTPseudoComponent.saturates("AlkylAdditive", 400.0);
    PCSAFTAsphalteneTitration titration = titration(400.0).setAdditive(additive, 0.0).setBinaryInteraction("Asph_PC",
        additive.getComponentName(), -0.03);
    double heptaneKg = 1.5;
    assertEquals(titration(400.0).calcPrecipitatedFraction(heptaneKg), titration.calcPrecipitatedFraction(heptaneKg),
        1.0e-12);
  }

  /**
   * An incomplete titration is reported.
   */
  @Test
  public void incompleteSetupIsRejected() {
    PCSAFTAsphalteneTitration noAsphaltene = new PCSAFTAsphalteneTitration(298.15, 1.01325).addSolvent("toluene", 1.0)
        .setPrecipitant("n-heptane");
    assertThrows(IllegalStateException.class, () -> noAsphaltene.calcPrecipitatedFraction(1.0));
    PCSAFTAsphalteneTitration noPrecipitant = new PCSAFTAsphalteneTitration(298.15, 1.01325).addSolvent("toluene", 1.0)
        .setAsphaltene(asphaltene(400.0), 0.002);
    assertThrows(IllegalStateException.class, () -> noPrecipitant.calcOnsetPrecipitantMassFraction());
    assertThrows(IllegalArgumentException.class, () -> new PCSAFTAsphalteneTitration(-1.0, 1.0));
  }
}

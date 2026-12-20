package neqsim.thermo.characterization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.characterization.PlusFractionModel.WhitsonGammaModel;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

public class PlusFractionModelTest {
  @Test
  void testPedersenPlusModelCharacterization() {
    SystemInterface thermoSystem = null;
    thermoSystem = new SystemSrkEos(298.0, 10.0);

    thermoSystem.addComponent("CO2", 1.0);
    thermoSystem.addComponent("methane", 51.0);
    thermoSystem.addComponent("ethane", 1.0);
    thermoSystem.addComponent("propane", 1.0);

    thermoSystem.getCharacterization().setTBPModel("PedersenSRK"); // this need to be set before
    // adding oil components

    thermoSystem.addTBPfraction("C6", 1.0, 90.0 / 1000.0, 0.7);
    thermoSystem.addTBPfraction("C7", 1.0, 110.0 / 1000.0, 0.73);
    thermoSystem.addTBPfraction("C8", 1.0, 120.0 / 1000.0, 0.76);
    thermoSystem.addTBPfraction("C9", 1.0, 140.0 / 1000.0, 0.79);
    thermoSystem.addPlusFraction("C10", 11.0, 290.0 / 1000.0, 0.82);

    /*
     * Specify that the Pedersen plus fraction model will be used for characterizing the plus component
     */
    thermoSystem.getCharacterization().setPlusFractionModel("Pedersen");
    thermoSystem.getCharacterization().setLumpingModel("PVTlumpingModel"); // this is default
    // lumping model in
    // neqsim. Needs to be
    // set before calling
    // characterisePlusFraction()

    thermoSystem.getCharacterization().getLumpingModel().setNumberOfLumpedComponents(9); // specif
    // numer
    // of
    // lumped
    // components
    // (C6-C80
    // components)
    thermoSystem.getCharacterization().characterisePlusFraction();
    assertEquals(17, thermoSystem.getNumberOfComponents());

    ThermodynamicOperations ops = new ThermodynamicOperations(thermoSystem);
    ops.TPflash();
    // thermoSystem.prettyPrint();
    assertEquals(0.76652495787, thermoSystem.getBeta(), 1e-4);
  }

  @Test
  void testPedersenHeavyOilPlusModelCharacterization() {
    SystemInterface thermoSystem = null;
    thermoSystem = new SystemSrkEos(298.0, 10.0);

    thermoSystem.addComponent("CO2", 1.0);
    thermoSystem.addComponent("methane", 51.0);
    thermoSystem.addComponent("ethane", 1.0);
    thermoSystem.addComponent("propane", 1.0);

    thermoSystem.getCharacterization().setTBPModel("PedersenSRK"); // this need to be set before
    // adding oil components

    thermoSystem.addTBPfraction("C6", 1.0, 90.0 / 1000.0, 0.7);
    thermoSystem.addTBPfraction("C7", 1.0, 110.0 / 1000.0, 0.73);
    thermoSystem.addTBPfraction("C8", 1.0, 120.0 / 1000.0, 0.76);
    thermoSystem.addTBPfraction("C9", 1.0, 140.0 / 1000.0, 0.79);
    thermoSystem.addPlusFraction("C10", 11.0, 590.0 / 1000.0, 0.90);

    /*
     * Specify that the Pedersen heavy oil plus fraction model will be used for characterizing the plus component
     */
    thermoSystem.getCharacterization().setPlusFractionModel("Pedersen Heavy Oil");

    thermoSystem.getCharacterization().setLumpingModel("PVTlumpingModel"); // this is default
    // lumping model in
    // neqsim. Needs to be
    // set before calling
    // characterisePlusFraction()
    thermoSystem.getCharacterization().getLumpingModel().setNumberOfLumpedComponents(3);
    thermoSystem.getCharacterization().getLumpingModel().setNumberOfPseudoComponents(8);
    // specify
    // numer
    // of
    // lumped
    // components
    // (C6-C80
    // components)
    fitPlusFractionDistribution(thermoSystem);
    assertHeavyLumpingRefused(thermoSystem);
  }

  @Test
  void testGammaModelCharacterization() {
    SystemInterface thermoSystem = null;
    thermoSystem = new SystemSrkEos(298.0, 10.0);

    thermoSystem.addComponent("CO2", 1.0);
    thermoSystem.addComponent("methane", 51.0);
    thermoSystem.addComponent("ethane", 1.0);
    thermoSystem.addComponent("propane", 1.0);
    thermoSystem.getCharacterization().setTBPModel("PedersenSRK");

    thermoSystem.addTBPfraction("C6", 1.0, 90.0 / 1000.0, 0.7);
    thermoSystem.addTBPfraction("C7", 1.0, 110.0 / 1000.0, 0.73);
    thermoSystem.addTBPfraction("C8", 1.0, 120.0 / 1000.0, 0.76);
    thermoSystem.addTBPfraction("C9", 1.0, 140.0 / 1000.0, 0.79);
    thermoSystem.addPlusFraction("C10", 11.0, 290.0 / 1000.0, 0.82);

    thermoSystem.getCharacterization().setPlusFractionModel("Whitson Gamma Model");

    // Add how to set parameters in the gamma model here

    thermoSystem.getCharacterization().getLumpingModel().setNumberOfPseudoComponents(12);

    fitPlusFractionDistribution(thermoSystem);
    assertHeavyLumpingRefused(thermoSystem);

    // illustration of how to set parameters for the gamma model
    ((WhitsonGammaModel) thermoSystem.getCharacterization().getPlusFractionModel()).setGammaParameters(1.0, 90);
    double shape = ((WhitsonGammaModel) thermoSystem.getCharacterization().getPlusFractionModel())
        .getGammaParameters()[0];
    double minMW = ((WhitsonGammaModel) thermoSystem.getCharacterization().getPlusFractionModel())
        .getGammaParameters()[1];
    assertEquals(1.0, shape, 1e-4);
    assertEquals(90.0, minMW, 1e-4);
  }

  @Test
  void testGammaModelWithFluentAPI() {
    SystemInterface thermoSystem = new SystemSrkEos(298.0, 10.0);

    thermoSystem.addComponent("CO2", 1.0);
    thermoSystem.addComponent("methane", 51.0);
    thermoSystem.addComponent("ethane", 1.0);
    thermoSystem.addComponent("propane", 1.0);
    thermoSystem.getCharacterization().setTBPModel("PedersenSRK");

    thermoSystem.addTBPfraction("C6", 1.0, 90.0 / 1000.0, 0.7);
    thermoSystem.addTBPfraction("C7", 1.0, 110.0 / 1000.0, 0.73);
    thermoSystem.addPlusFraction("C10", 11.0, 290.0 / 1000.0, 0.82);

    // Test fluent API for gamma model configuration
    thermoSystem.getCharacterization().setPlusFractionModel("Whitson Gamma Model");
    thermoSystem.getCharacterization().setGammaShapeParameter(1.5).setGammaMinMW(84.0).setGammaDensityModel("Soreide");

    thermoSystem.getCharacterization().getLumpingModel().setNumberOfPseudoComponents(8);
    thermoSystem.getCharacterization().characterisePlusFraction();
    thermoSystem.setMixingRule("classic");

    // Verify parameters were set
    WhitsonGammaModel gammaModel = (WhitsonGammaModel) thermoSystem.getCharacterization().getPlusFractionModel();
    assertEquals(1.5, gammaModel.getAlpha(), 1e-4);
    assertEquals(84.0, gammaModel.getEta(), 1e-4);
    assertEquals("Soreide", gammaModel.getDensityModel());

    // Verify characterization succeeded
    assertTrue(thermoSystem.getNumberOfComponents() > 5);
  }

  @Test
  void testGammaModelAutoEstimateAlpha() {
    SystemInterface thermoSystem = new SystemSrkEos(298.0, 10.0);

    thermoSystem.addComponent("methane", 51.0);
    thermoSystem.addComponent("ethane", 1.0);
    thermoSystem.getCharacterization().setTBPModel("PedersenSRK");

    thermoSystem.addPlusFraction("C10", 11.0, 290.0 / 1000.0, 0.82);

    thermoSystem.getCharacterization().setPlusFractionModel("Whitson Gamma Model");
    thermoSystem.getCharacterization().setAutoEstimateGammaAlpha(true);

    thermoSystem.getCharacterization().getLumpingModel().setNumberOfPseudoComponents(6);
    fitPlusFractionDistribution(thermoSystem);

    // Verify alpha was auto-estimated (should be a reasonable value)
    WhitsonGammaModel gammaModel = (WhitsonGammaModel) thermoSystem.getCharacterization().getPlusFractionModel();
    double alpha = gammaModel.getAlpha();
    assertTrue(alpha > 0.3 && alpha < 5.0, "Alpha should be in reasonable range: " + alpha);

    // Verify beta was calculated
    double beta = gammaModel.getBeta();
    assertTrue(beta > 0, "Beta should be positive: " + beta);
    assertHeavyLumpingRefused(thermoSystem);
  }

  @Test
  void testGammaModelWatsonKFactor() {
    SystemInterface thermoSystem = new SystemSrkEos(298.0, 10.0);

    thermoSystem.addComponent("methane", 51.0);
    thermoSystem.getCharacterization().setTBPModel("PedersenSRK");

    // Light condensate-type fluid
    thermoSystem.addPlusFraction("C7", 5.0, 150.0 / 1000.0, 0.75);

    thermoSystem.getCharacterization().setPlusFractionModel("Whitson Gamma Model");
    thermoSystem.getCharacterization().characterisePlusFraction();

    WhitsonGammaModel gammaModel = (WhitsonGammaModel) thermoSystem.getCharacterization().getPlusFractionModel();
    double Kw = gammaModel.getWatsonKFactor();

    // Watson K should be in typical range 10-13 for petroleum fluids
    assertTrue(Kw > 9.0 && Kw < 14.0, "Watson K should be in typical range: " + Kw);
  }

  @Test
  void testGammaModelSoreideDensity() {
    SystemInterface thermoSystem = new SystemSrkEos(298.0, 10.0);

    thermoSystem.addComponent("methane", 51.0);
    thermoSystem.getCharacterization().setTBPModel("PedersenSRK");
    thermoSystem.addPlusFraction("C10", 11.0, 350.0 / 1000.0, 0.85);

    // Test with Søreide density model
    thermoSystem.getCharacterization().setPlusFractionModel("Whitson Gamma Model");
    thermoSystem.getCharacterization().setGammaDensityModel("Soreide");
    thermoSystem.getCharacterization().getLumpingModel().setNumberOfPseudoComponents(6);
    fitPlusFractionDistribution(thermoSystem);

    WhitsonGammaModel gammaModel = (WhitsonGammaModel) thermoSystem.getCharacterization().getPlusFractionModel();
    double[] densities = gammaModel.getDens();

    // Check that densities are calculated and in reasonable range
    // Densities are in g/cm³ (same units as specific gravity), valid range 0.6-1.2
    boolean hasValidDensities = false;
    for (double dens : densities) {
      if (dens > 0.6 && dens < 1.2) {
        hasValidDensities = true;
        break;
      }
    }
    assertTrue(hasValidDensities, "Should have densities in valid range (0.6-1.2 g/cm³)");
    assertHeavyLumpingRefused(thermoSystem);
  }

  /**
   * Validate plus-fraction fitting separately from EOS property estimation for the generated lumps.
   *
   * @param fluid fluid containing the plus fraction to split
   */
  private void fitPlusFractionDistribution(SystemInterface fluid) {
    fluid.init(0);
    PlusFractionModelInterface model = fluid.getCharacterization().getPlusFractionModel();
    assertTrue(model.hasPlusFraction(), "The fixture must retain its plus fraction before fitting");
    assertTrue(model.characterizePlusFraction(fluid.getCharacterization().getTBPModel()),
        "The plus-fraction distribution should still fit independently of heavy EOS correlations");

    double sumMoleFraction = 0.0;
    double sumMolarMass = 0.0;
    for (int fraction = model.getFirstPlusFractionNumber(); fraction < model.getLastPlusFractionNumber(); fraction++) {
      double moleFraction = model.getZ()[fraction];
      assertTrue(Double.isFinite(moleFraction) && moleFraction >= 0.0, "Fitted mole fractions must be finite");
      assertTrue(Double.isFinite(model.getM()[fraction]) && model.getM()[fraction] > 0.0,
          "Fitted molecular weights must be positive and finite");
      assertTrue(Double.isFinite(model.getDens()[fraction]) && model.getDens()[fraction] > 0.0,
          "Fitted densities must be positive and finite");
      sumMoleFraction += moleFraction;
      sumMolarMass += moleFraction * model.getM()[fraction];
    }
    assertEquals(model.getZPlus(), sumMoleFraction, model.getZPlus() * 1.0e-11,
        "Splitting must preserve the plus mole fraction");
    if (model instanceof WhitsonGammaModel) {
      assertEquals(model.getMPlus(), sumMolarMass / sumMoleFraction, 1.0e-4,
          "Gamma splitting must preserve the measured plus-fraction molecular weight");
    } else {
      // Distribution closure is independent of whether the generated cuts have supported EOS properties.
      assertEquals(model.getMPlus(), sumMolarMass / sumMoleFraction, model.getMPlus() * 1.0e-11,
          "Pedersen splitting must preserve the measured plus-fraction molecular weight");
    }
  }

  /**
   * Require clear refusal of unsupported heavy EOS properties without discarding the fitted distribution.
   *
   * @param fluid fluid whose fitted distribution generates a lump at or above 1120 g/mol
   */
  private void assertHeavyLumpingRefused(SystemInterface fluid) {
    Characterise characterization = fluid.getCharacterization();
    PlusFractionModelInterface model = characterization.getPlusFractionModel();
    double[] originalMoleFractions = model.getZ().clone();
    double[] originalMolarMasses = model.getM().clone();
    double[] originalDensities = model.getDens().clone();
    UnsupportedOperationException failure = assertThrows(UnsupportedOperationException.class,
        () -> characterization.getLumpingModel().generateLumpedComposition(characterization));
    assertTrue(failure.getMessage().contains("heavy-oil"), "The refusal must identify the unsupported correlation");
    assertTrue(failure.getMessage().contains("molecular weight") && failure.getMessage().contains("g/mol"),
        "The refusal must identify the offending molecular weight and units");
    assertArrayEquals(originalMoleFractions, model.getZ(), "Refusal must preserve the fitted mole fractions");
    assertArrayEquals(originalMolarMasses, model.getM(), "Refusal must preserve the fitted molecular weights");
    assertArrayEquals(originalDensities, model.getDens(), "Refusal must preserve the fitted densities");
  }

  @Test
  void testC6C7PlusModel() {
    SystemInterface thermoSystem = null;
    thermoSystem = new SystemSrkEos(298.0, 10.0);

    thermoSystem.addComponent("CO2", 1.0);
    thermoSystem.addComponent("methane", 51.0);
    thermoSystem.addComponent("ethane", 1.0);
    thermoSystem.addComponent("propane", 1.0);

    thermoSystem.getCharacterization().setTBPModel("PedersenSRK"); // this need to be set before
    // adding oil components

    String[] componentNames = {"C7"};
    double[] molarComposition = {0.15};
    double[] molarMasses = {0.092};
    double[] reldens = {0.82};

    thermoSystem.getCharacterization().setTBPModel("PedersenSRK"); // this need to be set before

    thermoSystem.addOilFractions(componentNames, molarComposition, molarMasses, reldens, true);

    // In this case the molar mass of the plus fraction is set to 0.092 kg/mol an is too low to
    // distribute the component into heavier components
    assertEquals(5, thermoSystem.getNumberOfComponents());

    thermoSystem = new SystemSrkEos(298.0, 10.0);

    thermoSystem.addComponent("CO2", 1.0);
    thermoSystem.addComponent("methane", 51.0);
    thermoSystem.addComponent("ethane", 1.0);
    thermoSystem.addComponent("propane", 1.0);

    thermoSystem.getCharacterization().setTBPModel("PedersenSRK"); // this need to be set before
    // adding oil components

    molarMasses = new double[] {0.120};

    thermoSystem.getCharacterization().setTBPModel("PedersenSRK"); // this need to be set before

    thermoSystem.addOilFractions(componentNames, molarComposition, molarMasses, reldens, true);
    // In this case the molar mass of the plus fraction is high enogh and can be characterized into
    // heavier components

    assertEquals(16, thermoSystem.getNumberOfComponents());
  }

  /** Verify full Pedersen PR splitting for laboratory and internal cut names. */
  @Test
  void laboratorySuffixes() {
    for (String name : new String[] {"C7+", "C10+", "C10", "C10_PC"}) {
      SystemInterface fluid = new neqsim.thermo.system.SystemPrEos(379.15, 275);
      fluid.addComponent("methane", 50);
      fluid.getCharacterization().setTBPModel("PedersenPR");
      fluid.addTBPfraction("C6", 2, 0.086, 0.68);
      fluid.addPlusFraction(name, 22.9, 0.3, 0.916);
      fluid.getCharacterization().setPlusFractionModel("Pedersen");
      fluid.getCharacterization().configureLumping().model("PVTlumpingModel").plusFractionGroups(6).build();
      fluid.getCharacterization().characterisePlusFraction();
      assertEquals(8, fluid.getNumberOfComponents());
      assertTrue(fluid.getComponent(2).getComponentName().startsWith(name.equals("C7+") ? "C7-" : "C10-"));
      assertEquals(74.9, fluid.getTotalNumberOfMoles(), 1e-7);
    }
    assertEquals(110, PlusFractionModel.carbonNumber("C110+_PC"));
    assertThrows(IllegalArgumentException.class, () -> PlusFractionModel.carbonNumber("C+"));
  }
}

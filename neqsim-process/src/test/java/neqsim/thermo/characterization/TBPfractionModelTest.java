package neqsim.thermo.characterization;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Unit tests for TBP fraction models.
 *
 * <p>
 * Tests verify that each TBP model correctly calculates critical properties (Tc, Pc, ω, Vc) for petroleum
 * pseudo-components.
 * </p>
 */
public class TBPfractionModelTest {
  private static final Logger logger = LogManager.getLogger(TBPfractionModelTest.class);

  @Test
  void testTwuModel() {
    SystemInterface thermoSystem = new SystemSrkEos(298.0, 10.0);
    thermoSystem.getCharacterization().setTBPModel("Twu");
    thermoSystem.addTBPfraction("C7", 1.0, 110.0 / 1000.0, 0.73);
    assertEquals(565.28034045792, thermoSystem.getComponent(0).getTC(), 1e-3);
    assertEquals(27.96344322995, thermoSystem.getComponent(0).getPC(), 1e-3);
    assertEquals(0.32808869220, thermoSystem.getComponent(0).getAcentricFactor(), 1e-3);
    assertEquals(437.335493, thermoSystem.getComponent(0).getCriticalVolume(), 1e-3);
    assertEquals(0.26177021726, thermoSystem.getComponent(0).getRacketZ(), 1e-3);
  }

  @Test
  void testLeeKeslerModel() {
    SystemInterface thermoSystem = new SystemSrkEos(298.0, 10.0);
    thermoSystem.getCharacterization().setTBPModel("Lee-Kesler");
    thermoSystem.addTBPfraction("C7", 1.0, 110.0 / 1000.0, 0.73);
    assertEquals(562.4229803010662, thermoSystem.getComponent(0).getTC(), 1e-3);
    assertEquals(28.322987349048354, thermoSystem.getComponent(0).getPC(), 1e-3);
    assertEquals(0.3509842412742902, thermoSystem.getComponent(0).getAcentricFactor(), 1e-3);
    assertEquals(427.99744457199, thermoSystem.getComponent(0).getCriticalVolume(), 1e-3);
    assertEquals(0.25976113283, thermoSystem.getComponent(0).getRacketZ(), 1e-3);
  }

  @Test
  void testPedersenSRKModel() {
    SystemInterface thermoSystem = new SystemSrkEos(298.0, 10.0);
    thermoSystem.getCharacterization().setTBPModel("PedersenSRK");
    thermoSystem.addTBPfraction("C7", 1.0, 110.0 / 1000.0, 0.73);
    assertEquals(281.1685637, thermoSystem.getComponent(0).getTC() - 273.15, 1e-3);
    assertEquals(26.341015469211726, thermoSystem.getComponent(0).getPC(), 1e-3);
    assertEquals(0.508241, thermoSystem.getComponent(0).getAcentricFactor(), 1e-3);
    assertEquals(426.46717439, thermoSystem.getComponent(0).getCriticalVolume(), 1e-3);
    assertEquals(122.93500, thermoSystem.getComponent(0).getNormalBoilingPoint("C"), 1e-3);
  }

  @Test
  void testPedersenPRModel() {
    SystemInterface thermoSystem = new SystemPrEos(298.0, 10.0);
    thermoSystem.getCharacterization().setTBPModel("PedersenPR");
    thermoSystem.addTBPfraction("C7", 1.0, 110.0 / 1000.0, 0.73);
    assertEquals(560.546, thermoSystem.getComponent(0).getTC(), 1e-3);
    assertEquals(26.16934428134274, thermoSystem.getComponent(0).getPC(), 1e-3);
    assertEquals(0.3838836222383, thermoSystem.getComponent(0).getAcentricFactor(), 1e-3);
    assertEquals(444.07282144, thermoSystem.getComponent(0).getCriticalVolume(), 1e-3);
    assertEquals(122.93500, thermoSystem.getComponent(0).getNormalBoilingPoint("C"), 1e-3);
  }

  /**
   * Test Cavett (1962) model for critical property estimation. Note: The Cavett model is highly sensitive to the
   * boiling point correlation used and may give less accurate results for certain fraction types.
   */
  @Test
  void testCavettModel() {
    SystemInterface thermoSystem = new SystemSrkEos(298.0, 10.0);
    thermoSystem.getCharacterization().setTBPModel("Cavett");
    thermoSystem.addTBPfraction("C7", 1.0, 110.0 / 1000.0, 0.73);

    // Verify Tc is in broad range (Cavett can be sensitive to input Tb)
    double Tc = thermoSystem.getComponent(0).getTC();
    assertTrue(Tc > 400 && Tc < 800, "Tc should be in range 400-800 K, got: " + Tc);

    // Verify Pc is positive and reasonable
    double Pc = thermoSystem.getComponent(0).getPC();
    assertTrue(Pc > 10 && Pc < 60, "Pc should be in range 10-60 bar, got: " + Pc);

    // Acentric factor can vary widely for this model
    double omega = thermoSystem.getComponent(0).getAcentricFactor();
    assertTrue(omega > -0.2 && omega < 1.0, "Acentric factor should be -0.2-1.0, got: " + omega);
  }

  /**
   * Test Standing (1977) model for critical property estimation.
   */
  @Test
  void testStandingModel() {
    SystemInterface thermoSystem = new SystemSrkEos(298.0, 10.0);
    thermoSystem.getCharacterization().setTBPModel("Standing");
    thermoSystem.addTBPfraction("C7", 1.0, 110.0 / 1000.0, 0.73);

    // Verify Tc is in reasonable range for C7
    double Tc = thermoSystem.getComponent(0).getTC();
    assertTrue(Tc > 500 && Tc < 700, "Tc should be in range 500-700 K, got: " + Tc);

    // Verify Pc is in reasonable range for C7
    double Pc = thermoSystem.getComponent(0).getPC();
    assertTrue(Pc > 15 && Pc < 45, "Pc should be in range 15-45 bar, got: " + Pc);

    // Verify acentric factor is positive and reasonable
    double omega = thermoSystem.getComponent(0).getAcentricFactor();
    assertTrue(omega > 0.2 && omega < 0.8, "Acentric factor should be 0.2-0.8, got: " + omega);
  }

  /**
   * Test Riazi-Daubert model for light petroleum fractions.
   */
  @Test
  void testRiaziDaubertModel() {
    SystemInterface thermoSystem = new SystemSrkEos(298.0, 10.0);
    thermoSystem.getCharacterization().setTBPModel("RiaziDaubert");
    thermoSystem.addTBPfraction("C7", 1.0, 110.0 / 1000.0, 0.73);

    // Verify Tc is in reasonable range for C7
    double Tc = thermoSystem.getComponent(0).getTC();
    assertTrue(Tc > 500 && Tc < 600, "Tc should be in range 500-600 K, got: " + Tc);

    // Verify Pc is in reasonable range for C7
    double Pc = thermoSystem.getComponent(0).getPC();
    assertTrue(Pc > 20 && Pc < 40, "Pc should be in range 20-40 bar, got: " + Pc);
  }

  /**
   * Test API gravity calculation utilities.
   */
  @Test
  void testAPIGravityCalculations() {
    // Test API from SG: SG = 0.73 should give API ≈ 62.3
    double api = TBPfractionModel.calcAPIGravity(0.73);
    assertEquals(62.34, api, 0.1);

    // Test SG from API: API = 62.34 should give SG ≈ 0.73
    double sg = TBPfractionModel.calcSpecificGravity(62.34);
    assertEquals(0.73, sg, 0.01);

    // Round-trip test
    double originalSG = 0.85;
    double apiValue = TBPfractionModel.calcAPIGravity(originalSG);
    double recoveredSG = TBPfractionModel.calcSpecificGravity(apiValue);
    assertEquals(originalSG, recoveredSG, 1e-6);
  }

  /**
   * Test Watson K-factor calculation.
   */
  @Test
  void testWatsonKFactorCalculation() {
    TBPfractionModel model = new TBPfractionModel();

    // Test for typical C7 fraction (MW = 0.110 kg/mol, SG = 0.73)
    // Expected Kw for paraffinic C7 should be around 11.5-12.5
    double Kw = model.calcWatsonKFactor(0.110, 0.73);
    assertTrue(Kw > 11.0 && Kw < 13.0, "Kw should be around 11-13 for C7, got: " + Kw);
  }

  /**
   * Test model recommendation based on fluid properties.
   */
  @Test
  void testModelRecommendation() {
    TBPfractionModel model = new TBPfractionModel();

    // Supported heavy fractions use the standard correlation rather than disabled heavy coefficients.
    String heavyRec = model.recommendTBPModel(0.600, 0.92, "SRK");
    assertEquals("PedersenSRK", heavyRec);

    // Match the standard correlation to PR when that equation of state is requested.
    String heavyPRRec = model.recommendTBPModel(0.600, 0.92, "PR");
    assertEquals("PedersenPR", heavyPRRec);

    // Light paraffinic should recommend Twu
    String paraffinicRec = model.recommendTBPModel(0.100, 0.70, "SRK");
    assertEquals("Twu", paraffinicRec);
  }

  /**
   * Test that all available models can be instantiated.
   */
  @Test
  void testGetAvailableModels() {
    String[] models = TBPfractionModel.getAvailableModels();
    assertNotNull(models);
    assertTrue(models.length >= 10, "Should have at least 10 models available");

    // Verify all models can be instantiated
    TBPfractionModel factory = new TBPfractionModel();
    for (String modelName : models) {
      TBPModelInterface instance = factory.getModel(modelName);
      assertNotNull(instance, "Model '" + modelName + "' should be instantiable");
    }
  }

  /**
   * Refuse explicitly selected heavy oil coefficient sets, including fractions below the automatic switch.
   */
  @Test
  void testHeavyOilModels() {
    // Test with heavy C30+ fraction (MW = 0.400 kg/mol, SG = 0.90)
    SystemInterface thermoSystemSRK = new SystemSrkEos(298.0, 10.0);
    thermoSystemSRK.getCharacterization().setTBPModel("PedersenSRKHeavyOil");
    assertThrows(UnsupportedOperationException.class,
        () -> thermoSystemSRK.addTBPfraction("C30", 1.0, 400.0 / 1000.0, 0.90));
    assertEquals(0, thermoSystemSRK.getNumberOfComponents());

    // Test PR heavy oil model
    SystemInterface thermoSystemPR = new SystemPrEos(298.0, 10.0);
    thermoSystemPR.getCharacterization().setTBPModel("PedersenPRHeavyOil");
    assertThrows(UnsupportedOperationException.class,
        () -> thermoSystemPR.addTBPfraction("C30", 1.0, 400.0 / 1000.0, 0.90));
    assertEquals(0, thermoSystemPR.getNumberOfComponents());
  }

  /**
   * Compare core models for the same C10 fraction to understand differences. Note: Excludes Cavett model from strict
   * validation as it has known sensitivity issues.
   */
  @Test
  void testModelComparison() {
    double molarMass = 0.142; // kg/mol (C10)
    double density = 0.78; // g/cm³

    // Core models with good accuracy
    String[] coreModels = {"PedersenSRK", "Lee-Kesler", "Twu", "Standing"};
    // Models with known limitations
    String[] allModels = {"PedersenSRK", "Lee-Kesler", "RiaziDaubert", "Twu", "Cavett", "Standing"};

    logger.info("\n=== TBP Model Comparison for C10 (MW=142 g/mol, SG=0.78) ===");
    logger.info(String.format("%-15s %10s %10s %10s", "Model", "Tc (K)", "Pc (bar)", "ω"));
    logger.info("--------------------------------------------------");

    for (String modelName : allModels) {
      SystemInterface thermoSystem = new SystemSrkEos(298.0, 10.0);
      thermoSystem.getCharacterization().setTBPModel(modelName);
      thermoSystem.addTBPfraction("C10", 1.0, molarMass, density);

      double Tc = thermoSystem.getComponent(0).getTC();
      double Pc = thermoSystem.getComponent(0).getPC();
      double omega = thermoSystem.getComponent(0).getAcentricFactor();

      logger.info(String.format("%-15s %10.2f %10.2f %10.4f", modelName, Tc, Pc, omega));
    }

    // Strict validation only for core models
    for (String modelName : coreModels) {
      SystemInterface thermoSystem = new SystemSrkEos(298.0, 10.0);
      thermoSystem.getCharacterization().setTBPModel(modelName);
      thermoSystem.addTBPfraction("C10", 1.0, molarMass, density);

      double Tc = thermoSystem.getComponent(0).getTC();
      double Pc = thermoSystem.getComponent(0).getPC();
      double omega = thermoSystem.getComponent(0).getAcentricFactor();

      // Core models should give tight, reasonable results
      assertTrue(Tc > 550 && Tc < 700, modelName + " Tc out of range: " + Tc);
      assertTrue(Pc > 15 && Pc < 35, modelName + " Pc out of range: " + Pc);
      assertTrue(omega > 0.3 && omega < 1.0, modelName + " omega out of range: " + omega);
    }
  }

  /** Generated tails must report the selected split and correlation applicability. */
  @Test
  void heavyTailDiagnostic() {
    for (String model : new String[] {"Whitson Gamma Model", "Pedersen"}) {
      SystemInterface fluid = new SystemPrEos(379.15, 275);
      fluid.addComponent("methane", 50);
      fluid.getCharacterization().setTBPModel("PedersenPR");
      for (int n = 6; n <= 9; n++)
        fluid.addTBPfraction("C" + n, 2, 0.014 * n, 0.5 + 0.03 * n);
      fluid.addPlusFraction("C10", 22.9, 0.7, 0.916);
      fluid.getCharacterization().setPlusFractionModel(model);
      fluid.getCharacterization().configureLumping().model("PVTlumpingModel").plusFractionGroups(6).build();
      UnsupportedOperationException failure = assertThrows(UnsupportedOperationException.class,
          () -> fluid.getCharacterization().characterisePlusFraction());
      assertTrue(failure.getMessage().contains("1120 g/mol"));
      assertTrue(failure.getMessage().contains("Plus split"));
    }
  }

  /** Retained C6-C9 cuts must not be duplicated in the first generated C10+ interval. */
  @Test
  void prCutsKeepTheirStart() {
    for (String model : new String[] {"Whitson Gamma Model", "Pedersen"}) {
      SystemInterface fluid = new SystemPrEos(379.15, 275);
      fluid.addComponent("methane", 50);
      fluid.getCharacterization().setTBPModel("PedersenPR");
      for (int n = 6; n <= 9; n++)
        fluid.addTBPfraction("C" + n, 2, 0.014 * n, 0.5 + 0.03 * n);
      fluid.addPlusFraction("C10", 22.9, 0.300, 0.916);
      fluid.getCharacterization().setPlusFractionModel(model);
      fluid.getCharacterization().configureLumping().model("PVTlumpingModel").plusFractionGroups(6).build();
      fluid.init(0);
      double mass = fluid.getFlowRate("kg/hr");
      fluid.getCharacterization().characterisePlusFraction();
      fluid.init(0);
      assertTrue(fluid.getComponent(5).getComponentName().startsWith("C10-"));
      assertEquals(11, fluid.getNumberOfComponents());
      assertEquals(80.9, fluid.getTotalNumberOfMoles(), 1e-6);
      assertEquals(mass, fluid.getFlowRate("kg/hr"), mass * 1e-5);
    }
  }

  /**
   * Checks light cuts that have the molar mass and density of a known hydrocarbon.
   *
   * @param model TBP model name
   */
  @ParameterizedTest
  @ValueSource(strings = {"RiaziDaubert", "Cavett"})
  void lightCutsBoilLikeTheHydrocarbonTheyResemble(String model) {
    // g/mol, g/cm3, normal boiling point K, acentric factor: nC6, nC7, toluene, nC10, nC16
    double[][] cuts = {{86.18, 0.664, 341.9, 0.30}, {100.2, 0.688, 371.6, 0.35}, {92.14, 0.871, 383.8, 0.26},
        {142.28, 0.734, 447.3, 0.49}, {226.4, 0.777, 560.0, 0.72}};
    for (double[] cut : cuts) {
      SystemInterface fluid = new SystemSrkEos(cut[2], 1.0);
      fluid.getCharacterization().setTBPModel(model);
      fluid.addTBPfraction("X", 1.0, cut[0] / 1000.0, cut[1]);
      fluid.setMixingRule("classic");
      String label = model + " " + cut[0];
      assertEquals(cut[2], fluid.getComponent(0).getNormalBoilingPoint(), 10.0, label);
      assertEquals(cut[3], fluid.getComponent(0).getAcentricFactor(), 0.1, label);
      assertDoesNotThrow(() -> new ThermodynamicOperations(fluid).bubblePointPressureFlash(false));
      assertTrue(fluid.getPressure() > 0.7 && fluid.getPressure() < 1.4, label + ": " + fluid.getPressure());
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"RiaziDaubert", "Cavett"})
  void boilingPointIsContinuousAndCanBeGiven(String model) {
    TBPModelInterface tbp = new TBPfractionModel().getModel(model);
    assertEquals(tbp.calcTB(300.0, 0.85), tbp.calcTB(300.01, 0.85), 8.0);

    SystemInterface fluid = new SystemSrkEos(298.15, 1.0);
    fluid.getCharacterization().setTBPModel(model);
    fluid.addTBPfraction4("X", 1.0, 0.1002, 0.688, 380.0);
    assertEquals(380.0, fluid.getComponent(0).getNormalBoilingPoint(), 1e-6);
  }
}

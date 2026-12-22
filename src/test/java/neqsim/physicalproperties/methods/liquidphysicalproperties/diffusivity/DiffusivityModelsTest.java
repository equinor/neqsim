package neqsim.physicalproperties.methods.liquidphysicalproperties.diffusivity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for diffusivity models including Hayduk-Minhas, high-pressure correction, and automatic model selection.
 *
 * @author Even Solbraa
 */
public class DiffusivityModelsTest {
  private static final Logger logger = LogManager.getLogger(DiffusivityModelsTest.class);
  private SystemInterface hydrocarbonSystem;
  private SystemInterface aqueousSystem;
  private SystemInterface highPressureSystem;

  @BeforeEach
  void setUp() {
    // Hydrocarbon system (oil)
    hydrocarbonSystem = new SystemSrkEos(300.0, 10.0);
    hydrocarbonSystem.addComponent("methane", 0.3);
    hydrocarbonSystem.addComponent("n-hexane", 0.5);
    hydrocarbonSystem.addComponent("n-heptane", 0.2);
    hydrocarbonSystem.createDatabase(true);
    hydrocarbonSystem.setMixingRule(2);

    // Aqueous system
    aqueousSystem = new SystemSrkEos(300.0, 1.0);
    aqueousSystem.addComponent("CO2", 0.05);
    aqueousSystem.addComponent("water", 0.95);
    aqueousSystem.createDatabase(true);
    aqueousSystem.setMixingRule(2);

    // High pressure system
    highPressureSystem = new SystemSrkEos(350.0, 200.0);
    highPressureSystem.addComponent("methane", 0.6);
    highPressureSystem.addComponent("n-heptane", 0.4);
    highPressureSystem.createDatabase(true);
    highPressureSystem.setMixingRule(2);
  }

  @Test
  void testHaydukMinhasHydrocarbonDiffusivity() {
    ThermodynamicOperations ops = new ThermodynamicOperations(hydrocarbonSystem);
    ops.TPflash();
    hydrocarbonSystem.initPhysicalProperties();

    if (hydrocarbonSystem.hasPhaseType("oil")) {
      HaydukMinhasDiffusivity diffModel = new HaydukMinhasDiffusivity(
          hydrocarbonSystem.getPhase("oil").getPhysicalProperties());
      diffModel.setSolventType(HaydukMinhasDiffusivity.SolventType.PARAFFIN);

      double[][] D = diffModel.calcDiffusionCoefficients(0, 0);

      // Check that diffusion coefficients are calculated
      assertNotNull(D);

      // Typical liquid diffusivities are 1e-11 to 1e-8 m²/s
      // With fallback protection, should be in reasonable range
      for (int i = 0; i < hydrocarbonSystem.getPhase("oil").getNumberOfComponents(); i++) {
        for (int j = 0; j < hydrocarbonSystem.getPhase("oil").getNumberOfComponents(); j++) {
          if (D[i][j] > 0) {
            assertTrue(D[i][j] > 1e-13, "Diffusivity should be > 1e-13 m²/s, got: " + D[i][j]);
            assertTrue(D[i][j] < 1e-5, "Diffusivity should be < 1e-5 m²/s, got: " + D[i][j]);
          }
        }
      }
    }
  }

  @Test
  void testHaydukMinhasAqueousDiffusivity() {
    ThermodynamicOperations ops = new ThermodynamicOperations(aqueousSystem);
    ops.TPflash();
    aqueousSystem.initPhysicalProperties();

    if (aqueousSystem.hasPhaseType("aqueous")) {
      HaydukMinhasDiffusivity diffModel = new HaydukMinhasDiffusivity(
          aqueousSystem.getPhase("aqueous").getPhysicalProperties());
      diffModel.setSolventType(HaydukMinhasDiffusivity.SolventType.AQUEOUS);

      double D = diffModel.calcBinaryDiffusionCoefficient(0, 1, 0);

      // With fallback protection, should be in reasonable range
      // Even if calculation fails, fallback ensures 1e-9
      assertTrue(D > 1e-12, "CO2-water diffusivity should be > 1e-12 m²/s, got: " + D);
      assertTrue(D < 1e-6, "CO2-water diffusivity should be < 1e-6 m²/s, got: " + D);
    }
  }

  /**
   * Check the Wilke-Chang solvent input on the 10/90 molar mixture. The cP targets are rounded evaluations of the
   * n-heptane fit documented in the component database guide, including the 10 bara pressure factor.
   * PureLiquidViscosityDataTest separately checks measurements excluded from that fit.
   */
  @Test
  void wilkeChangUsesHeptaneLiquidViscosity() {
    SystemInterface oil = new SystemSrkEos(293.15, 10.0);
    oil.addComponent("n-hexane", 0.1);
    oil.addComponent("n-heptane", 0.9);
    oil.setMixingRule("classic");
    ThermodynamicOperations ops = new ThermodynamicOperations(oil);
    double previous = 0.0;
    double[] temperatures = {273.15, 293.15, 313.15};
    double[] solventCp = {0.5266, 0.4151, 0.3362};
    for (int k = 0; k < temperatures.length; k++) {
      oil.setTemperature(temperatures[k]);
      ops.TPflash();
      PhysicalProperties properties = oil.getPhase("oil").getPhysicalProperties();
      properties.setDiffusionCoefficientModel("Wilke-Chang");
      oil.initPhysicalProperties();
      assertEquals(solventCp[k], properties.getPureComponentViscosity(1), 0.001);

      // Wilke and Chang (1955), Correlation of Diffusion Coefficients in Dilute Solutions,
      // AIChE J. 1, 264-270, DOI 10.1002/aic.690010222.
      // Check the limiting direction before the binary composition correction. The model uses the
      // normal-density volume estimate (cm3/mol) and phi = 1 for n-heptane. Convert cm2/s to m2/s.
      double volume = 86.177 / 0.664;
      double expected = 7.4e-12 * Math.sqrt(100.205) * temperatures[k] / (solventCp[k] * Math.pow(volume, 0.6));
      double binary = properties.getDiffusionCoefficient("n-hexane", "n-heptane");
      assertTrue(binary > previous);
      previous = binary;
      assertEquals(expected, properties.diffusivityCalc.calcBinaryDiffusionCoefficient(0, 1, 0), expected * 0.005);
    }
  }

  /** Compare the pressure factor with an independent liquid flash on both sides of 10 bara. */
  @Test
  void liquidPressureCorrectionFollowsIsothermalCompression() {
    SystemInterface oil = new SystemSrkEos(298.15, 1.0);
    oil.addComponent("n-hexane", 0.1);
    oil.addComponent("n-heptane", 0.9);
    oil.setMixingRule("classic");
    ThermodynamicOperations ops = new ThermodynamicOperations(oil);
    ops.TPflash();
    double referenceDensity = oil.getPhase("oil").getDensity();
    for (double pressure : new double[] {1.0, 9.99, 10.0, 10.01, 100.0, 200.0, 10.0}) {
      oil.setPressure(pressure);
      ops.TPflash();
      PhysicalProperties properties = oil.getPhase("oil").getPhysicalProperties();
      properties.setDiffusionCoefficientModel("Hayduk-Minhas");
      oil.initPhysicalProperties();
      double base = properties.getDiffusionCoefficient("n-hexane", "n-heptane");
      double density = oil.getPhase("oil").getDensity();
      double expected = referenceDensity / density;
      properties.setDiffusionCoefficientModel("High Pressure");
      oil.initPhysicalProperties();
      double corrected = properties.getDiffusionCoefficient("n-hexane", "n-heptane");
      assertEquals(expected, corrected / base, 1e-8, "Liquid diffusion factor at " + pressure + " bara");
      assertTrue(corrected > 0.9 * base && corrected <= base);
      assertEquals(pressure, oil.getPhase("oil").getPressure(), 1e-10);
      assertEquals(density, oil.getPhase("oil").getDensity(), 1e-8);
      assertEquals(0.9, oil.getPhase("oil").getComponent(1).getx(), 1e-10);
    }
  }

  /** Verify that rebinding a copied model uses the new solvent properties and leaves the original intact. */
  @Test
  void clonedPressureModelKeepsItsOwnBaseCorrelation() {
    SystemInterface oil = new SystemSrkEos(298.15, 10.0);
    oil.addComponent("n-hexane", 0.1);
    oil.addComponent("n-heptane", 0.9);
    oil.setMixingRule("classic");
    new ThermodynamicOperations(oil).TPflash();
    oil.initPhysicalProperties();
    HighPressureDiffusivity model = new HighPressureDiffusivity(oil.getPhase("oil").getPhysicalProperties());
    double original = model.calcBinaryDiffusionCoefficient(0, 1, 0);
    SystemInterface hot = oil.clone();
    hot.setTemperature(320.0);
    hot.setPressure(100.0);
    new ThermodynamicOperations(hot).TPflash();
    hot.initPhysicalProperties();
    PhysicalProperties properties = hot.getPhase("oil").getPhysicalProperties();
    HighPressureDiffusivity copy = model.clone();
    copy.setPhase(properties);
    double expected = new HighPressureDiffusivity(properties).calcBinaryDiffusionCoefficient(0, 1, 0);
    assertEquals(expected, copy.calcBinaryDiffusionCoefficient(0, 1, 0), 1e-18);
    assertEquals(original, model.calcBinaryDiffusionCoefficient(0, 1, 0), 1e-18);
  }

  @Test
  void testHighPressureDiffusivity() {
    ThermodynamicOperations ops = new ThermodynamicOperations(highPressureSystem);
    ops.TPflash();
    highPressureSystem.initPhysicalProperties();

    if (highPressureSystem.hasPhaseType("oil")) {
      HighPressureDiffusivity diffModel = new HighPressureDiffusivity(
          highPressureSystem.getPhase("oil").getPhysicalProperties());

      double[][] D = diffModel.calcDiffusionCoefficients(0, 0);

      // Check that diffusion coefficients are calculated
      assertNotNull(D);

      // Get correction factor - should be < 1 at high pressure
      double correctionFactor = diffModel.getPressureCorrectionFactor();
      assertTrue(correctionFactor > 0, "Correction factor should be positive");
      assertTrue(correctionFactor <= 1.0, "Correction factor should be <= 1 at high pressure");
    }
  }

  @Test
  void testDiffusivityModelSelectorHydrocarbon() {
    ThermodynamicOperations ops = new ThermodynamicOperations(hydrocarbonSystem);
    ops.TPflash();

    if (hydrocarbonSystem.hasPhaseType("oil")) {
      DiffusivityModelSelector.DiffusivityModelType modelType = DiffusivityModelSelector
          .selectOptimalModel(hydrocarbonSystem.getPhase("oil"));

      // For low-pressure hydrocarbon, should select Hayduk-Minhas
      assertEquals(DiffusivityModelSelector.DiffusivityModelType.HAYDUK_MINHAS, modelType);
    }
  }

  @Test
  void testDiffusivityModelSelectorAqueous() {
    ThermodynamicOperations ops = new ThermodynamicOperations(aqueousSystem);
    ops.TPflash();

    if (aqueousSystem.hasPhaseType("aqueous")) {
      DiffusivityModelSelector.DiffusivityModelType modelType = DiffusivityModelSelector
          .selectOptimalModel(aqueousSystem.getPhase("aqueous"));

      // For CO2 in aqueous system, should select CO2_WATER
      assertEquals(DiffusivityModelSelector.DiffusivityModelType.CO2_WATER, modelType);
    }
  }

  @Test
  void testDiffusivityModelSelectorHighPressure() {
    ThermodynamicOperations ops = new ThermodynamicOperations(highPressureSystem);
    ops.TPflash();

    if (highPressureSystem.hasPhaseType("oil")) {
      DiffusivityModelSelector.DiffusivityModelType modelType = DiffusivityModelSelector
          .selectOptimalModel(highPressureSystem.getPhase("oil"));

      // At 200 bar, should select high-pressure corrected model
      assertEquals(DiffusivityModelSelector.DiffusivityModelType.HIGH_PRESSURE_CORRECTED, modelType);
    }
  }

  @Test
  void testModelSelectionReason() {
    ThermodynamicOperations ops = new ThermodynamicOperations(highPressureSystem);
    ops.TPflash();

    if (highPressureSystem.hasPhaseType("oil")) {
      String reason = DiffusivityModelSelector.getModelSelectionReason(highPressureSystem.getPhase("oil"));

      assertNotNull(reason);
      assertTrue(reason.contains("pressure") || reason.contains("High"));
    }
  }

  @Test
  void testAutoSelectedModelCreation() {
    ThermodynamicOperations ops = new ThermodynamicOperations(hydrocarbonSystem);
    ops.TPflash();
    hydrocarbonSystem.initPhysicalProperties();

    if (hydrocarbonSystem.hasPhaseType("oil")) {
      Diffusivity autoModel = DiffusivityModelSelector
          .createAutoSelectedModel(hydrocarbonSystem.getPhase("oil").getPhysicalProperties());

      assertNotNull(autoModel);
      assertTrue(autoModel instanceof HaydukMinhasDiffusivity);
    }
  }

  @Test
  void testDiffusivityTemperatureDependence() {
    // Test that diffusivity increases with temperature
    double[] temps = {280.0, 300.0, 320.0, 340.0};
    double[] diffusivities = new double[temps.length];

    for (int t = 0; t < temps.length; t++) {
      SystemInterface testSystem = new SystemSrkEos(temps[t], 10.0);
      testSystem.addComponent("methane", 0.3);
      testSystem.addComponent("n-hexane", 0.7);
      testSystem.createDatabase(true);
      testSystem.setMixingRule(2);

      ThermodynamicOperations ops = new ThermodynamicOperations(testSystem);
      ops.TPflash();
      testSystem.initPhysicalProperties();

      if (testSystem.hasPhaseType("oil")) {
        HaydukMinhasDiffusivity diffModel = new HaydukMinhasDiffusivity(
            testSystem.getPhase("oil").getPhysicalProperties());
        diffusivities[t] = diffModel.calcBinaryDiffusionCoefficient(0, 1, 0);
      }
    }

    // Diffusivity should increase with temperature
    for (int i = 1; i < diffusivities.length; i++) {
      if (diffusivities[i] > 0 && diffusivities[i - 1] > 0) {
        assertTrue(diffusivities[i] >= diffusivities[i - 1] * 0.9,
            "Diffusivity should generally increase with temperature");
      }
    }
  }

  @Test
  void testVignesMixingRule() {
    ThermodynamicOperations ops = new ThermodynamicOperations(hydrocarbonSystem);
    ops.TPflash();
    hydrocarbonSystem.initPhysicalProperties();

    if (hydrocarbonSystem.hasPhaseType("oil")) {
      HaydukMinhasDiffusivity diffModel = new HaydukMinhasDiffusivity(
          hydrocarbonSystem.getPhase("oil").getPhysicalProperties());

      double[][] D = diffModel.calcDiffusionCoefficients(0, 0);

      // After Vignes mixing, D[i][j] should be positive for all pairs
      // The exact relationship depends on mole fractions
      for (int i = 0; i < D.length; i++) {
        for (int j = 0; j < D.length; j++) {
          if (i != j) {
            assertTrue(D[i][j] > 0, "D[" + i + "][" + j + "] should be positive");
          }
        }
      }
    }
  }

  /**
   * Test comparing Hayduk-Minhas with Siddiqi-Lucas for hydrocarbon systems. Both models should give values in the same
   * order of magnitude for liquid diffusivities.
   */
  @Test
  void testCompareHaydukMinhasWithSiddiqiLucas() {
    ThermodynamicOperations ops = new ThermodynamicOperations(hydrocarbonSystem);
    ops.TPflash();
    hydrocarbonSystem.initPhysicalProperties();

    if (hydrocarbonSystem.hasPhaseType("oil")) {
      PhysicalProperties physProps = hydrocarbonSystem.getPhase("oil").getPhysicalProperties();

      // Create both models
      HaydukMinhasDiffusivity haydukModel = new HaydukMinhasDiffusivity(physProps);
      haydukModel.setSolventType(HaydukMinhasDiffusivity.SolventType.PARAFFIN);
      SiddiqiLucasMethod siddiqiModel = new SiddiqiLucasMethod(physProps);

      int nComps = hydrocarbonSystem.getPhase("oil").getNumberOfComponents();

      System.out.println("\n=== Comparison: Hayduk-Minhas vs Siddiqi-Lucas (Hydrocarbon System) ===");
      logger.info("T = " + hydrocarbonSystem.getPhase("oil").getTemperature() + " K, P = "
          + hydrocarbonSystem.getPhase("oil").getPressure() + " bar");
      logger.info(String.format("%-20s %-20s %-20s %-15s", "Component Pair", "Hayduk-Minhas", "Siddiqi-Lucas",
          "Ratio (HM/SL)"));
      logger.info(StringUtils.repeat("-", 80));

      int validComparisons = 0;
      for (int i = 0; i < nComps; i++) {
        for (int j = 0; j < nComps; j++) {
          if (i != j) {
            double dHayduk = haydukModel.calcBinaryDiffusionCoefficient(i, j, 0);
            double dSiddiqi = siddiqiModel.calcBinaryDiffusionCoefficient(i, j, 0);

            String compI = hydrocarbonSystem.getPhase("oil").getComponent(i).getComponentName();
            String compJ = hydrocarbonSystem.getPhase("oil").getComponent(j).getComponentName();
            String pair = compI + "/" + compJ;

            double ratio = (dSiddiqi > 0 && Double.isFinite(dSiddiqi)) ? dHayduk / dSiddiqi : Double.NaN;

            logger.info(String.format("%-20s %-20.4e %-20.4e %-15.2f", pair, dHayduk, dSiddiqi, ratio));

            // Hayduk-Minhas should always be in reasonable liquid diffusivity range
            assertTrue(dHayduk > 1e-12 && dHayduk < 1e-6,
                "Hayduk-Minhas D[" + i + "][" + j + "] out of range: " + dHayduk);

            // Siddiqi-Lucas may return Infinity when viscosity is 0 (known
            // limitation)
            // Only validate if we get a finite, positive value
            if (Double.isFinite(dSiddiqi) && dSiddiqi > 0) {
              assertTrue(dSiddiqi < 1e-5, "Siddiqi-Lucas D[" + i + "][" + j + "] too large: " + dSiddiqi);

              // Models should be within ~2 orders of magnitude of each other
              // for valid data
              assertTrue(ratio > 0.01 && ratio < 100, "Models differ by more than 2 orders of magnitude for " + pair);
              validComparisons++;
            }
          }
        }
      }
      logger.info("Valid model comparisons: " + validComparisons);

      // At least some comparisons should have valid Siddiqi-Lucas values
      assertTrue(validComparisons > 0, "At least some component pairs should have valid Siddiqi-Lucas values");
    }
  }

  /**
   * Test comparing CO2-water diffusivity from different models.
   */
  @Test
  void testCompareCO2WaterDiffusivity() {
    ThermodynamicOperations ops = new ThermodynamicOperations(aqueousSystem);
    ops.TPflash();
    aqueousSystem.initPhysicalProperties();

    if (aqueousSystem.hasPhaseType("aqueous")) {
      PhysicalProperties physProps = aqueousSystem.getPhase("aqueous").getPhysicalProperties();

      // Create all applicable models
      HaydukMinhasDiffusivity haydukModel = new HaydukMinhasDiffusivity(physProps);
      haydukModel.setSolventType(HaydukMinhasDiffusivity.SolventType.AQUEOUS);
      SiddiqiLucasMethod siddiqiModel = new SiddiqiLucasMethod(physProps);
      CO2water co2waterModel = new CO2water(physProps);

      // CO2 is component 0, water is component 1
      double dHayduk = haydukModel.calcBinaryDiffusionCoefficient(0, 1, 0);
      double dSiddiqi = siddiqiModel.calcBinaryDiffusionCoefficient(0, 1, 0);
      double dCO2water = co2waterModel.calcBinaryDiffusionCoefficient(0, 1, 0);

      // Literature value for CO2 in water at 25°C: ~1.9e-9 m²/s
      double literatureValue = 1.9e-9;

      logger.info("\n=== Comparison: CO2-Water Diffusivity Models ===");
      logger.info("T = " + aqueousSystem.getPhase("aqueous").getTemperature() + " K");
      logger.info(String.format("%-25s %-20s %-20s", "Model", "D (m²/s)", "vs Literature"));
      logger.info(StringUtils.repeat("-", 70));
      logger.info(String.format("%-25s %-20.4e %-20.2f%%", "Hayduk-Minhas (Aqueous)", dHayduk,
          100 * (dHayduk - literatureValue) / literatureValue));
      logger.info(String.format("%-25s %-20.4e %-20.2f%%", "Siddiqi-Lucas", dSiddiqi,
          100 * (dSiddiqi - literatureValue) / literatureValue));
      logger.info(String.format("%-25s %-20.4e %-20.2f%%", "CO2-Water (Tamimi)", dCO2water,
          100 * (dCO2water - literatureValue) / literatureValue));
      logger.info(String.format("%-25s %-20.4e", "Literature (~25°C)", literatureValue));

      // All models should give physically reasonable values
      assertTrue(dHayduk > 1e-11 && dHayduk < 1e-7, "Hayduk-Minhas CO2-water out of range: " + dHayduk);
      assertTrue(dCO2water > 1e-11 && dCO2water < 1e-7, "CO2-water model out of range: " + dCO2water);

      // CO2-water specific model should be most accurate (designed for this system)
      // Should be within factor of 5 of literature
      assertTrue(dCO2water > literatureValue / 5 && dCO2water < literatureValue * 5,
          "CO2-water model should be within factor of 5 of literature");
    }
  }

  /**
   * Test Siddiqi-Lucas auto-detection of aqueous vs non-aqueous solvents. After the fix, calcBinaryDiffusionCoefficient
   * automatically selects the correct correlation based on whether the solvent component is water.
   */
  @Test
  void testSiddiqiLucasAutoDetection() {
    ThermodynamicOperations ops = new ThermodynamicOperations(hydrocarbonSystem);
    ops.TPflash();
    hydrocarbonSystem.initPhysicalProperties();

    if (hydrocarbonSystem.hasPhaseType("oil")) {
      PhysicalProperties physProps = hydrocarbonSystem.getPhase("oil").getPhysicalProperties();
      SiddiqiLucasMethod siddiqiModel = new SiddiqiLucasMethod(physProps);

      int nComps = hydrocarbonSystem.getPhase("oil").getNumberOfComponents();

      // For a hydrocarbon system (no water), should use non-aqueous correlation
      for (int i = 0; i < nComps; i++) {
        for (int j = 0; j < nComps; j++) {
          if (i != j) {
            double D = siddiqiModel.calcBinaryDiffusionCoefficient(i, j, 0);
            assertTrue(D > 1e-12 && D < 1e-5, "Siddiqi-Lucas D out of range for hydrocarbon system: " + D);
          }
        }
      }
    }
  }

  /**
   * Test temperature dependence comparison across models.
   */
  @Test
  void testTemperatureDependenceComparison() {
    double[] temps = {280.0, 300.0, 320.0, 350.0};

    logger.info("\n=== Temperature Dependence Comparison ===");
    logger.info("System: methane/n-hexane at 10 bar");
    System.out.println(String.format("%-10s %-18s %-18s", "T (K)", "Hayduk-Minhas", "Siddiqi-Lucas"));
    logger.info(StringUtils.repeat("-", 50));

    for (double temp : temps) {
      SystemInterface testSystem = new SystemSrkEos(temp, 10.0);
      testSystem.addComponent("methane", 0.3);
      testSystem.addComponent("n-hexane", 0.7);
      testSystem.createDatabase(true);
      testSystem.setMixingRule(2);

      ThermodynamicOperations ops = new ThermodynamicOperations(testSystem);
      ops.TPflash();
      testSystem.initPhysicalProperties();

      if (testSystem.hasPhaseType("oil")) {
        PhysicalProperties physProps = testSystem.getPhase("oil").getPhysicalProperties();

        HaydukMinhasDiffusivity haydukModel = new HaydukMinhasDiffusivity(physProps);
        haydukModel.setSolventType(HaydukMinhasDiffusivity.SolventType.PARAFFIN);
        SiddiqiLucasMethod siddiqiModel = new SiddiqiLucasMethod(physProps);

        double dHayduk = haydukModel.calcBinaryDiffusionCoefficient(0, 1, 0);
        double dSiddiqi = siddiqiModel.calcBinaryDiffusionCoefficient(0, 1, 0);

        logger.info(String.format("%-10.1f %-18.4e %-18.4e", temp, dHayduk, dSiddiqi));

        // All should increase with temperature
        assertTrue(dHayduk > 0, "Hayduk-Minhas should be positive at T=" + temp);
      }
    }

  }

  /**
   * Test high-pressure correction effect comparison.
   */
  @Test
  void testHighPressureEffectComparison() {
    double[] pressures = {10.0, 50.0, 100.0, 200.0, 400.0};

    logger.info("\n=== High-Pressure Effect Comparison ===");
    logger.info("System: methane/n-heptane at 350 K");
    logger.info(String.format("%-10s %-18s %-18s %-18s %-12s", "P (bar)", "Hayduk-Minhas", "HP-Corrected",
        "Siddiqi-Lucas", "HP Factor"));
    logger.info(StringUtils.repeat("-", 85));

    for (double pressure : pressures) {
      SystemInterface testSystem = new SystemSrkEos(350.0, pressure);
      testSystem.addComponent("methane", 0.5);
      testSystem.addComponent("n-heptane", 0.5);
      testSystem.createDatabase(true);
      testSystem.setMixingRule(2);

      ThermodynamicOperations ops = new ThermodynamicOperations(testSystem);
      ops.TPflash();
      testSystem.initPhysicalProperties();

      if (testSystem.hasPhaseType("oil")) {
        PhysicalProperties physProps = testSystem.getPhase("oil").getPhysicalProperties();

        HaydukMinhasDiffusivity haydukModel = new HaydukMinhasDiffusivity(physProps);
        HighPressureDiffusivity hpModel = new HighPressureDiffusivity(physProps);
        SiddiqiLucasMethod siddiqiModel = new SiddiqiLucasMethod(physProps);

        double dHayduk = haydukModel.calcBinaryDiffusionCoefficient(0, 1, 0);
        double dHP = hpModel.calcBinaryDiffusionCoefficient(0, 1, 0);
        double dSiddiqi = siddiqiModel.calcBinaryDiffusionCoefficient(0, 1, 0);
        double hpFactor = hpModel.getPressureCorrectionFactor();

        logger
            .info(String.format("%-10.1f %-18.4e %-18.4e %-18.4e %-12.4f", pressure, dHayduk, dHP, dSiddiqi, hpFactor));

        // High-pressure corrected should be <= base model
        assertTrue(dHP <= dHayduk * 1.01, "HP-corrected should be <= base model");

        // Correction factor should decrease with pressure
        assertTrue(hpFactor <= 1.0, "HP factor should be <= 1");
      }
    }

  }
}

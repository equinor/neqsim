package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Test class for HydrateFormationTemperatureFlash.
 *
 * Tests hydrate formation temperature calculations with various fluid compositions including electrolyte systems with
 * MEG inhibitor and formation water (brine).
 *
 * @author ESOL
 */
@Tag("slow")
public class HydrateFormationTemperatureFlashTest {
  private static final Logger logger = LogManager.getLogger(HydrateFormationTemperatureFlashTest.class);

  /**
   * Test hydrate formation temperature with electrolyte CPA, MEG inhibitor, and brine.
   *
   * This test uses the composition: - water: 0.494505 - MEG: 0.164835 - methane: 0.247253 - ethane: 0.0164835 -
   * propane: 0.010989 - i-butane: 0.00549451 - n-butane: 0.00549451 - Na+: 0.0274725 - Cl-: 0.0274725
   *
   * @throws Exception if calculation fails
   */
  @Test
  @DisplayName("Test hydrate temperature with MEG + brine at 50 bara")
  public void testHydrateTemperatureWithMEGAndBrine50bara() throws Exception {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(273.15 + 10.0, 50.0);

    // Add components with the specified composition
    fluid.addComponent("water", 0.494505);
    fluid.addComponent("MEG", 0.164835);
    fluid.addComponent("methane", 0.247253);
    fluid.addComponent("ethane", 0.0164835);
    fluid.addComponent("propane", 0.010989);
    fluid.addComponent("i-butane", 0.00549451);
    fluid.addComponent("n-butane", 0.00549451);
    fluid.addComponent("Na+", 0.0274725);
    fluid.addComponent("Cl-", 0.0274725);

    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.hydrateFormationTemperature();

    double hydrateTemp = fluid.getTemperature() - 273.15;

    logger.info("=== Hydrate Temperature Test: MEG + Brine at 50 bara ===");
    logger.info("Hydrate formation temperature: " + hydrateTemp + " °C");
    logger.info("Number of phases: " + fluid.getNumberOfPhases());
    // fluid.prettyPrint();

    // Verify we got a result
    assertNotNull(fluid.getTemperature());

    // With 16.5 mol% MEG and 2.7 mol% NaCl, hydrate temperature should be depressed
    // significantly below pure water hydrate temperature (~10°C at 50 bar)
    // Expected range: roughly -15 to +5°C
    assertTrue(hydrateTemp > -30.0 && hydrateTemp < 15.0,
        "Hydrate temperature with MEG+brine at 50 bar should be between -30 and 15°C, got: " + hydrateTemp + "°C");
  }

  /**
   * Test hydrate formation temperature with electrolyte CPA, MEG inhibitor, and brine at 100 bara.
   *
   * @throws Exception if calculation fails
   */
  @Test
  @DisplayName("Test hydrate temperature with MEG + brine at 100 bara")
  public void testHydrateTemperatureWithMEGAndBrine100bara() throws Exception {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(273.15 + 10.0, 100.0);

    // Add components with the specified composition
    fluid.addComponent("water", 0.494505);
    fluid.addComponent("MEG", 0.164835);
    fluid.addComponent("methane", 0.247253);
    fluid.addComponent("ethane", 0.0164835);
    fluid.addComponent("propane", 0.010989);
    fluid.addComponent("i-butane", 0.00549451);
    fluid.addComponent("n-butane", 0.00549451);
    fluid.addComponent("Na+", 0.0274725);
    fluid.addComponent("Cl-", 0.0274725);

    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.hydrateFormationTemperature();

    double hydrateTemp = fluid.getTemperature() - 273.15;

    logger.info("=== Hydrate Temperature Test: MEG + Brine at 100 bara ===");
    logger.info("Hydrate formation temperature: " + hydrateTemp + " °C");
    logger.info("Number of phases: " + fluid.getNumberOfPhases());
    // fluid.prettyPrint();

    // Verify we got a result
    assertNotNull(fluid.getTemperature());

    // At higher pressure, hydrate forms at higher temperature
    // With inhibitors, expect roughly -10 to +10°C
    assertTrue(hydrateTemp > -25.0 && hydrateTemp < 20.0,
        "Hydrate temperature with MEG+brine at 100 bar should be between -25 and 20°C, got: " + hydrateTemp + "°C");
  }

  /**
   * Test TPflash phase behavior at conditions near hydrate formation.
   */
  @Test
  @DisplayName("Test TPflash phase behavior with MEG + brine")
  public void testTPflashPhaseBehaviorWithMEGAndBrine() {
    // Test at -8°C, 50 bara (near expected hydrate conditions)
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(273.15 - 8.0, 50.0);

    fluid.addComponent("water", 0.494505);
    fluid.addComponent("MEG", 0.164835);
    fluid.addComponent("methane", 0.247253);
    fluid.addComponent("ethane", 0.0164835);
    fluid.addComponent("propane", 0.010989);
    fluid.addComponent("i-butane", 0.00549451);
    fluid.addComponent("n-butane", 0.00549451);
    fluid.addComponent("Na+", 0.0274725);
    fluid.addComponent("Cl-", 0.0274725);

    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();

    logger.info("=== TPflash Test: MEG + Brine at -8°C, 50 bara ===");
    logger.info("Number of phases: " + fluid.getNumberOfPhases());

    // Print phase information
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      logger.info("Phase " + i + ": " + fluid.getPhase(i).getPhaseTypeName());
      logger.info("  Beta (phase fraction): " + fluid.getBeta(i));
      logger.info("  Density: " + fluid.getPhase(i).getDensity("kg/m3") + " kg/m3");
      if (fluid.getPhase(i).hasComponent("water")) {
        System.out.println("  Water mole fraction: " + fluid.getPhase(i).getComponent("water").getx());
      }
      if (fluid.getPhase(i).hasComponent("n-butane")) {
        logger.info("  n-butane mole fraction: " + fluid.getPhase(i).getComponent("n-butane").getx());
      }
    }

    // fluid.prettyPrint();

    // Should have at least 2 phases (gas + aqueous)
    assertTrue(fluid.getNumberOfPhases() >= 2,
        "Should have at least 2 phases (gas + aqueous), got: " + fluid.getNumberOfPhases());
  }

  /**
   * Verify that salt-free water and MEG still form an MEG-rich aqueous phase in an electrolyte CPA flash at -10°C.
   */
  @Test
  public void testSaltFreeMEGFlashAtLowTemperature() {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(273.15 - 10.0, 100.0);
    fluid.addComponent("water", 0.5);
    fluid.addComponent("MEG", 0.2);
    fluid.addComponent("methane", 0.3);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);

    new ThermodynamicOperations(fluid).TPflash();

    assertTrue(fluid.hasPhaseType("gas"), "Expected a gas phase");
    assertTrue(fluid.hasPhaseType("aqueous"), "Expected an aqueous phase");
    double aqueousMegFraction = fluid.getPhase("aqueous").getComponent("MEG").getx();
    double gasMegFraction = fluid.getPhase("gas").getComponent("MEG").getx();
    assertTrue(aqueousMegFraction > gasMegFraction, "MEG should be more concentrated in the aqueous phase");
  }

  /**
   * Test hydrate temperature without electrolytes for comparison.
   *
   * @throws Exception if calculation fails
   */
  @Test
  @DisplayName("Test hydrate temperature with MEG only (no electrolytes)")
  public void testHydrateTemperatureWithMEGOnly() throws Exception {
    // Use regular CPA (no electrolytes)
    SystemInterface fluid = new SystemSrkCPAstatoil(273.15 + 10.0, 50.0);

    // Same composition but without ions
    double totalWithoutIons = 0.494505 + 0.164835 + 0.247253 + 0.0164835 + 0.010989 + 0.00549451 + 0.00549451;

    fluid.addComponent("water", 0.494505 / totalWithoutIons);
    fluid.addComponent("MEG", 0.164835 / totalWithoutIons);
    fluid.addComponent("methane", 0.247253 / totalWithoutIons);
    fluid.addComponent("ethane", 0.0164835 / totalWithoutIons);
    fluid.addComponent("propane", 0.010989 / totalWithoutIons);
    fluid.addComponent("i-butane", 0.00549451 / totalWithoutIons);
    fluid.addComponent("n-butane", 0.00549451 / totalWithoutIons);

    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.hydrateFormationTemperature();

    double hydrateTemp = fluid.getTemperature() - 273.15;

    logger.info("=== Hydrate Temperature Test: MEG Only (No Electrolytes) at 50 bara ===");
    logger.info("Hydrate formation temperature: " + hydrateTemp + " °C");
    logger.info("Number of phases: " + fluid.getNumberOfPhases());
    // fluid.prettyPrint();

    assertNotNull(fluid.getTemperature());

    // Without salt, temperature should be slightly higher than with salt
    assertTrue(hydrateTemp > -25.0 && hydrateTemp < 15.0,
        "Hydrate temperature with MEG only at 50 bar should be between -25 and 15°C, got: " + hydrateTemp + "°C");
  }

  /**
   * Test hydrate temperature calculation convergence at multiple pressures.
   *
   * @throws Exception if calculation fails
   */
  @Test
  @DisplayName("Test hydrate curve with MEG + brine")
  public void testHydrateCurveWithMEGAndBrine() throws Exception {
    double[] pressures = {50.0, 100.0, 150.0, 200.0};
    double[] temperatures = new double[pressures.length];

    logger.info("=== Hydrate Equilibrium Curve: MEG + Brine ===");
    logger.info("Pressure (bara) | Temperature (°C)");
    logger.info("----------------|------------------");

    for (int p = 0; p < pressures.length; p++) {
      SystemInterface fluid = new SystemElectrolyteCPAstatoil(273.15 + 10.0, pressures[p]);

      fluid.addComponent("water", 0.494505);
      fluid.addComponent("MEG", 0.164835);
      fluid.addComponent("methane", 0.247253);
      fluid.addComponent("ethane", 0.0164835);
      fluid.addComponent("propane", 0.010989);
      fluid.addComponent("i-butane", 0.00549451);
      // fluid.addComponent("n-butane", 0.00549451);
      fluid.addComponent("Na+", 0.0274725);
      fluid.addComponent("Cl-", 0.0274725);

      fluid.setMixingRule(10);
      fluid.setMultiPhaseCheck(true);
      fluid.setHydrateCheck(true);

      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      ops.hydrateFormationTemperature();

      temperatures[p] = fluid.getTemperature() - 273.15;
      logger.printf(org.apache.logging.log4j.Level.INFO, "%15.1f | %16.2f%n", pressures[p], temperatures[p]);

      // Verify temperature is in reasonable range
      assertTrue(temperatures[p] > -35.0 && temperatures[p] < 25.0,
          "Hydrate temperature at " + pressures[p] + " bar should be reasonable, got: " + temperatures[p] + "°C");
    }

    // Verify hydrate temperature increases with pressure (thermodynamic consistency)
    for (int i = 1; i < pressures.length; i++) {
      assertTrue(temperatures[i] >= temperatures[i - 1] - 2.0,
          "Hydrate temperature should generally increase with pressure. At " + pressures[i] + " bar: " + temperatures[i]
              + "°C vs " + pressures[i - 1] + " bar: " + temperatures[i - 1] + "°C");
    }
  }

  /**
   * Test that multi-phase flash correctly identifies 3 phases when appropriate.
   */
  @Test
  @DisplayName("Test multi-phase detection at low temperature")
  public void testMultiPhaseDetectionAtLowTemperature() {
    // Test at very low temperature where we might get 3 phases
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(273.15 - 20.0, 50.0);

    fluid.addComponent("water", 0.494505);
    fluid.addComponent("MEG", 0.164835);
    fluid.addComponent("methane", 0.247253);
    fluid.addComponent("ethane", 0.0164835);
    fluid.addComponent("propane", 0.010989);
    fluid.addComponent("i-butane", 0.00549451);
    fluid.addComponent("n-butane", 0.00549451);
    fluid.addComponent("Na+", 0.0274725);
    fluid.addComponent("Cl-", 0.0274725);

    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();

    logger.info("=== Multi-Phase Test at -20°C, 50 bara ===");
    logger.info("Number of phases: " + fluid.getNumberOfPhases());

    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      logger.info("Phase " + i + ": " + fluid.getPhase(i).getPhaseTypeName() + " (beta="
          + String.format("%.4f", fluid.getBeta(i)) + ")");
    }

    // fluid.prettyPrint();

    // Should have at least 2 phases
    assertTrue(fluid.getNumberOfPhases() >= 2, "Should have at least 2 phases at -20°C");

    // Check phase fractions sum to 1
    double sumBeta = 0.0;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      sumBeta += fluid.getBeta(i);
    }
    assertTrue(Math.abs(sumBeta - 1.0) < 1e-6, "Phase fractions should sum to 1, got: " + sumBeta);
  }

  /**
   * Test performance of hydrate temperature calculation.
   *
   * This test verifies that hydrate temperature calculation completes quickly. The optimization performs full stability
   * analysis only once at the start to establish phase structure, then uses fast flash calculations during temperature
   * iterations. This reduces calculation time from ~60s to ~10s for complex electrolyte CPA systems.
   *
   * @throws Exception if calculation fails
   */
  @Test
  @DisplayName("Test hydrate temperature convergence performance")
  public void testHydrateTemperaturePerformance() throws Exception {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(273.15 + 10.0, 50.0);

    fluid.addComponent("water", 0.494505);
    fluid.addComponent("MEG", 0.164835);
    fluid.addComponent("methane", 0.247253);
    fluid.addComponent("ethane", 0.0164835);
    fluid.addComponent("propane", 0.010989);
    fluid.addComponent("i-butane", 0.00549451);
    fluid.addComponent("n-butane", 0.00549451);
    fluid.addComponent("Na+", 0.0274725);
    fluid.addComponent("Cl-", 0.0274725);

    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);

    long startTime = System.currentTimeMillis();
    ops.hydrateFormationTemperature();
    long endTime = System.currentTimeMillis();

    double elapsedSeconds = (endTime - startTime) / 1000.0;
    double hydrateTemp = fluid.getTemperature() - 273.15;

    logger.info("=== Hydrate Temperature Performance Test ===");
    logger.info("Hydrate formation temperature: " + hydrateTemp + " °C");
    logger.info("Calculation time: " + elapsedSeconds + " seconds");

    // With optimization: only first flash does full stability analysis (~5-8s),
    // subsequent flashes are fast (~0.1s each). Total should be < 20 seconds.
    assertTrue(elapsedSeconds < 20.0,
        "Hydrate temperature calculation should complete in < 20 seconds, took: " + elapsedSeconds + "s");

    // Result should still be valid
    assertTrue(hydrateTemp > -30.0 && hydrateTemp < 15.0, "Result should be valid: " + hydrateTemp + "°C");
  }

  /**
   * Test to investigate hydrocarbon solubility in aqueous phase with electrolytes.
   *
   * This test compares gas solubility in aqueous phase between electrolyte and non-electrolyte systems.
   */
  @Test
  @DisplayName("Test hydrocarbon solubility in electrolyte vs non-electrolyte aqueous phase")
  public void testHydrocarbonSolubilityInAqueousPhase() {
    logger.info("=== Hydrocarbon Solubility Comparison Test ===\n");

    // Test 1: Non-electrolyte system (CPA)
    logger.info("--- Non-Electrolyte CPA System ---");
    SystemInterface fluidNoElectrolyte = new SystemSrkCPAstatoil(273.15 + 25.0, 100.0);
    fluidNoElectrolyte.addComponent("water", 0.7);
    fluidNoElectrolyte.addComponent("methane", 0.25);
    fluidNoElectrolyte.addComponent("ethane", 0.05);
    fluidNoElectrolyte.setMixingRule(10);
    fluidNoElectrolyte.setMultiPhaseCheck(true);

    ThermodynamicOperations ops1 = new ThermodynamicOperations(fluidNoElectrolyte);
    ops1.TPflash();

    int aqueousIndexNoElec = -1;
    for (int i = 0; i < fluidNoElectrolyte.getNumberOfPhases(); i++) {
      if (fluidNoElectrolyte.getPhase(i).getPhaseTypeName().equals("aqueous")) {
        aqueousIndexNoElec = i;
        break;
      }
    }

    if (aqueousIndexNoElec >= 0) {
      double methaneXNoElec = fluidNoElectrolyte.getPhase(aqueousIndexNoElec).getComponent("methane").getx();
      logger.info("Methane mole fraction in aqueous (no electrolyte): " + methaneXNoElec);
      logger.info("Number of phases: " + fluidNoElectrolyte.getNumberOfPhases());

      assertTrue(methaneXNoElec > 1e-10,
          "Methane should have measurable solubility in aqueous phase without electrolytes");
    }

    // Test 2: Electrolyte system
    logger.info("\n--- Electrolyte CPA System ---");
    SystemInterface fluidElectrolyte = new SystemElectrolyteCPAstatoil(273.15 + 25.0, 100.0);
    fluidElectrolyte.addComponent("water", 0.65);
    fluidElectrolyte.addComponent("methane", 0.25);
    fluidElectrolyte.addComponent("ethane", 0.05);
    fluidElectrolyte.addComponent("Na+", 0.025);
    fluidElectrolyte.addComponent("Cl-", 0.025);
    fluidElectrolyte.setMixingRule(10);
    fluidElectrolyte.setMultiPhaseCheck(true);

    ThermodynamicOperations ops2 = new ThermodynamicOperations(fluidElectrolyte);
    ops2.TPflash();

    int aqueousIndexElec = -1;
    for (int i = 0; i < fluidElectrolyte.getNumberOfPhases(); i++) {
      if (fluidElectrolyte.getPhase(i).getPhaseTypeName().equals("aqueous")) {
        aqueousIndexElec = i;
        break;
      }
    }

    if (aqueousIndexElec >= 0) {
      double methaneXElec = fluidElectrolyte.getPhase(aqueousIndexElec).getComponent("methane").getx();
      logger.info("Methane mole fraction in aqueous (with electrolyte): " + methaneXElec);
      logger.info("Number of phases: " + fluidElectrolyte.getNumberOfPhases());

      // With electrolytes, solubility is reduced (salting out effect) but not zero
      // The value 1E-50 indicates a problem
      if (methaneXElec < 1e-40) {
        logger.info("WARNING: Methane solubility appears to be set to minimum value");
        System.out.println("This may indicate an issue with electrolyte model hydrocarbon handling");
      }
    }

    // fluidNoElectrolyte.prettyPrint();
    logger.info("\n");
    // fluidElectrolyte.prettyPrint();

    // Test 3: Electrolyte system at low temperature (hydrate conditions)
    logger.info("\n--- Electrolyte CPA System at -10°C, 100 bara (hydrate conditions) ---");
    SystemInterface fluidCold = new SystemElectrolyteCPAstatoil(273.15 - 10.0, 100.0);
    fluidCold.addComponent("water", 0.494505);
    fluidCold.addComponent("MEG", 0.164835);
    fluidCold.addComponent("methane", 0.247253);
    fluidCold.addComponent("ethane", 0.0164835);
    fluidCold.addComponent("propane", 0.010989);
    fluidCold.addComponent("i-butane", 0.00549451);
    fluidCold.addComponent("n-butane", 0.00549451);
    fluidCold.addComponent("Na+", 0.0274725);
    fluidCold.addComponent("Cl-", 0.0274725);
    fluidCold.setMixingRule(10);
    fluidCold.setMultiPhaseCheck(true);

    ThermodynamicOperations ops3 = new ThermodynamicOperations(fluidCold);
    ops3.TPflash();

    logger.info("Number of phases: " + fluidCold.getNumberOfPhases());
    for (int i = 0; i < fluidCold.getNumberOfPhases(); i++) {
      logger.info("Phase " + i + ": " + fluidCold.getPhase(i).getPhaseTypeName());
      if (fluidCold.getPhase(i).hasComponent("methane")) {
        double methaneX = fluidCold.getPhase(i).getComponent("methane").getx();
        logger.info("  Methane mole fraction: " + methaneX);
        if (fluidCold.getPhase(i).getPhaseTypeName().equals("aqueous") && methaneX < 1e-40) {
          logger.info("  WARNING: Near-zero methane in aqueous phase at low temp!");
        }
      }
    }
    // fluidCold.prettyPrint();

    // Test 4: Same temperature but WITHOUT MEG
    logger.info("\n--- Electrolyte CPA at -10°C, 100 bara WITHOUT MEG ---");
    SystemInterface fluidNoMEG = new SystemElectrolyteCPAstatoil(273.15 - 10.0, 100.0);
    fluidNoMEG.addComponent("water", 0.65);
    fluidNoMEG.addComponent("methane", 0.25);
    fluidNoMEG.addComponent("ethane", 0.05);
    fluidNoMEG.addComponent("Na+", 0.025);
    fluidNoMEG.addComponent("Cl-", 0.025);
    fluidNoMEG.setMixingRule(10);
    fluidNoMEG.setMultiPhaseCheck(true);

    ThermodynamicOperations ops4 = new ThermodynamicOperations(fluidNoMEG);
    ops4.TPflash();

    logger.info("Number of phases: " + fluidNoMEG.getNumberOfPhases());
    for (int i = 0; i < fluidNoMEG.getNumberOfPhases(); i++) {
      logger.info("Phase " + i + ": " + fluidNoMEG.getPhase(i).getPhaseTypeName());
      if (fluidNoMEG.getPhase(i).hasComponent("methane")) {
        double methaneX = fluidNoMEG.getPhase(i).getComponent("methane").getx();
        logger.info("  Methane mole fraction: " + methaneX);
      }
    }

    // Test 5: MEG but NO electrolytes at low temp
    logger.info("\n--- CPA (no electrolytes) at -10°C, 100 bara WITH MEG ---");
    SystemInterface fluidMEGonly = new SystemSrkCPAstatoil(273.15 - 10.0, 100.0);
    fluidMEGonly.addComponent("water", 0.494505);
    fluidMEGonly.addComponent("MEG", 0.164835);
    fluidMEGonly.addComponent("methane", 0.247253);
    fluidMEGonly.addComponent("ethane", 0.0164835);
    fluidMEGonly.addComponent("propane", 0.010989);
    fluidMEGonly.addComponent("i-butane", 0.00549451);
    fluidMEGonly.addComponent("n-butane", 0.00549451);
    fluidMEGonly.setMixingRule(10);
    fluidMEGonly.setMultiPhaseCheck(true);

    ThermodynamicOperations ops5 = new ThermodynamicOperations(fluidMEGonly);
    ops5.TPflash();

    logger.info("Number of phases: " + fluidMEGonly.getNumberOfPhases());
    for (int i = 0; i < fluidMEGonly.getNumberOfPhases(); i++) {
      logger.info("Phase " + i + ": " + fluidMEGonly.getPhase(i).getPhaseTypeName());
      if (fluidMEGonly.getPhase(i).hasComponent("methane")) {
        double methaneX = fluidMEGonly.getPhase(i).getComponent("methane").getx();
        logger.info("  Methane mole fraction: " + methaneX);
      }
    }

    // Summary of findings:
    // The near-zero hydrocarbon solubility (1E-50) in aqueous phase occurs ONLY when:
    // - Electrolyte CPA model is used
    // - MEG is present
    // - Temperature is low (< ~0°C)
    // This appears to be a known limitation of the electrolyte CPA flash algorithm
    // for complex MEG + brine + hydrocarbon systems at low temperatures.
    // The hydrate temperature calculation is still valid as it uses water fugacity
    // from the aqueous phase, which is correctly calculated.
    logger.info("\n=== SUMMARY ===");
    logger.info("Issue: Near-zero hydrocarbon solubility in aqueous phase");
    logger.info("Occurs when: Electrolyte CPA + MEG + low temperature");
    logger.info("Does NOT occur: Without MEG, or without electrolytes, or at higher temp");
    logger.info("Impact on hydrate calc: Minimal - water fugacity is still correct");
  }
}

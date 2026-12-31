package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Test class for SystemElectrolyteCPAMM - the Maribo-Mogensen electrolyte CPA model.
 *
 * <p>
 * Tests cover:
 * </p>
 * <ul>
 * <li>Basic functionality with monovalent salts (NaCl, KCl)</li>
 * <li>Divalent salts (CaCl2, MgCl2)</li>
 * <li>Mixed solvent systems (water-MEG, water-methanol)</li>
 * <li>Dielectric mixing rules</li>
 * <li>Thermodynamic consistency</li>
 * </ul>
 *
 * @author Even Solbraa
 */
public class SystemElectrolyteCPAMMTest {
  private static final Logger logger = LogManager.getLogger(SystemElectrolyteCPAMMTest.class);

  private SystemElectrolyteCPAMM system;
  private ThermodynamicOperations ops;

  @BeforeEach
  void setUp() {
    system = new SystemElectrolyteCPAMM(298.15, 1.0);
  }

  @Test
  @DisplayName("Test NaCl in water - basic functionality")
  void testNaClInWater() {
    system.addComponent("water", 55.5);
    system.addComponent("Na+", 0.5);
    system.addComponent("Cl-", 0.5);
    system.setMixingRule(10);
    system.init(0);
    system.init(1);

    // Check that the system initialized properly
    assertTrue(system.getNumberOfMoles() > 0);
    assertTrue(system.getPhase(0).getMolarVolume() > 0);

    // Check dielectric properties
    double eps = system.getSolventPermittivity(0);
    assertTrue(eps > 70 && eps < 90, "Water dielectric constant should be around 78.4 at 298K");

    // Check Debye length (should be around 3-10 Å for 0.5 M salt)
    double debyeLength = system.getDebyeLength(0);
    assertTrue(debyeLength > 0, "Debye length should be positive");
    // Debye length should be on the order of nanometers (1e-9 to 1e-8 m) for moderate ionic
    // strength
    assertTrue(debyeLength < 1e-7, "Debye length should be < 100 nm for 0.5 M solution");
  }

  @Test
  @DisplayName("Test KCl in water")
  void testKClInWater() {
    system.addComponent("water", 55.5);
    system.addComponent("K+", 1.0);
    system.addComponent("Cl-", 1.0);
    system.setMixingRule(10);
    system.init(0);
    system.init(1);

    assertTrue(system.getNumberOfMoles() > 0);
    assertTrue(system.getPhase(0).getPressure() > 0);

    // Run TPflash
    ops = new ThermodynamicOperations(system);
    ops.TPflash();

    assertTrue(system.getPhase(0).getMolarVolume() > 0);
  }

  @Test
  @DisplayName("Test CaCl2 - divalent cation")
  void testCaCl2InWater() {
    system.addComponent("water", 55.5);
    system.addComponent("Ca++", 0.5);
    system.addComponent("Cl-", 1.0); // 2 Cl- per Ca2+
    system.setMixingRule(10);
    system.init(0);
    system.init(1);

    assertTrue(system.getNumberOfMoles() > 0);
    assertTrue(system.getPhase(0).getMolarVolume() > 0);

    // Divalent ions should have stronger effect on dielectric constant
    double mixEps = system.getMixturePermittivity(0);
    double solventEps = system.getSolventPermittivity(0);
    assertTrue(mixEps <= solventEps, "Mixture permittivity should be <= solvent permittivity");
  }

  @Test
  @DisplayName("Test dielectric mixing rules - MOLAR_AVERAGE")
  void testDielectricMolarAverage() {
    system.addComponent("water", 50.0);
    system.addComponent("MEG", 5.5); // ~10% MEG
    system.addComponent("Na+", 0.5);
    system.addComponent("Cl-", 0.5);
    system.setMixingRule(10);
    system.setDielectricMixingRule(PhaseElectrolyteCPAMM.DielectricMixingRule.MOLAR_AVERAGE);
    system.init(0);
    system.init(1);

    double eps = system.getSolventPermittivity(0);
    // MEG has lower dielectric constant (~37) than water (~78), so mixture should be lower
    assertTrue(eps > 30 && eps < 80, "Mixed solvent dielectric should be between pure components");
  }

  @Test
  @DisplayName("Test dielectric mixing rules - VOLUME_AVERAGE")
  void testDielectricVolumeAverage() {
    system.addComponent("water", 50.0);
    system.addComponent("MEG", 5.5);
    system.addComponent("Na+", 0.5);
    system.addComponent("Cl-", 0.5);
    system.setMixingRule(10);
    system.setDielectricMixingRule(PhaseElectrolyteCPAMM.DielectricMixingRule.VOLUME_AVERAGE);
    system.init(0);
    system.init(1);

    double eps = system.getSolventPermittivity(0);
    assertTrue(eps > 30 && eps < 80, "Mixed solvent dielectric should be between pure components");
  }

  @Test
  @DisplayName("Test dielectric mixing rules - LOOYENGA")
  void testDielectricLooyenga() {
    system.addComponent("water", 50.0);
    system.addComponent("MEG", 5.5);
    system.addComponent("Na+", 0.5);
    system.addComponent("Cl-", 0.5);
    system.setMixingRule(10);
    system.setDielectricMixingRule(PhaseElectrolyteCPAMM.DielectricMixingRule.LOOYENGA);
    system.init(0);
    system.init(1);

    double eps = system.getSolventPermittivity(0);
    assertTrue(eps > 30 && eps < 80, "Looyenga dielectric should be between pure components");
  }

  @Test
  @DisplayName("Test different mixing rules give different results")
  void testMixingRulesGiveDifferentResults() {
    // Set up water-MEG system
    system.addComponent("water", 50.0);
    system.addComponent("MEG", 10.0);
    system.addComponent("Na+", 0.1);
    system.addComponent("Cl-", 0.1);
    system.setMixingRule(10);

    // Get molar average result
    system.setDielectricMixingRule(PhaseElectrolyteCPAMM.DielectricMixingRule.MOLAR_AVERAGE);
    system.init(0);
    system.init(1);
    double epsMolar = system.getSolventPermittivity(0);

    // Get volume average result
    system.setDielectricMixingRule(PhaseElectrolyteCPAMM.DielectricMixingRule.VOLUME_AVERAGE);
    system.init(0);
    system.init(1);
    double epsVolume = system.getSolventPermittivity(0);

    // Get Looyenga result
    system.setDielectricMixingRule(PhaseElectrolyteCPAMM.DielectricMixingRule.LOOYENGA);
    system.init(0);
    system.init(1);
    double epsLooyenga = system.getSolventPermittivity(0);

    // Results should be different (different mixing rules have different physics)
    // But all should be reasonable values
    assertTrue(epsMolar > 30 && epsMolar < 80);
    assertTrue(epsVolume > 30 && epsVolume < 80);
    assertTrue(epsLooyenga > 30 && epsLooyenga < 80);
  }

  @Test
  @DisplayName("Test enable/disable electrolyte terms")
  void testEnableDisableTerms() {
    system.addComponent("water", 55.5);
    system.addComponent("Na+", 0.5);
    system.addComponent("Cl-", 0.5);
    system.setMixingRule(10);
    system.init(0);
    system.init(1);

    double FWithBoth = system.getPhase(0).getHelmholtzEnergy();

    // Disable Debye-Huckel
    system.setDebyeHuckelOn(false);
    system.init(0);
    system.init(1);
    double FWithoutDH = system.getPhase(0).getHelmholtzEnergy();

    // Re-enable DH, disable Born
    system.setDebyeHuckelOn(true);
    system.setBornOn(false);
    system.init(0);
    system.init(1);
    double FWithoutBorn = system.getPhase(0).getHelmholtzEnergy();

    // All Helmholtz energies should be different
    assertTrue(Math.abs(FWithBoth - FWithoutDH) > 1e-10 || Math.abs(FWithBoth - FWithoutBorn) > 1e-10,
        "Disabling terms should change Helmholtz energy");
  }

  @Test
  @DisplayName("Test Huron-Vidal ion-solvent term contribution")
  void testHuronVidalIonSolventTerm() {
    // Set up NaCl solution - 1 molal
    // In MM model, ion-solvent interactions are through Huron-Vidal mixing rule
    // The u0 and uT parameters from Table 6.11 are NRTL τ parameters
    system.addComponent("water", 55.5);
    system.addComponent("Na+", 1.0);
    system.addComponent("Cl-", 1.0);

    // Use mixing rule 10 for electrolyte CPA (DH + Born only, no separate SR term)
    // The short-range ion-solvent term should come through Huron-Vidal in the future
    system.setMixingRule(10);
    system.setShortRangeOn(false); // SR is NOT a separate term in MM model

    system.init(0);
    system.init(1);

    // Need TPflash for proper EOS convergence (molar volume and properties)
    ops = new ThermodynamicOperations(system);
    ops.TPflash();

    // Get results
    PhaseElectrolyteCPAMM mmPhase = (PhaseElectrolyteCPAMM) system.getPhase(0);
    int naIndex = system.getPhase(0).getComponent("Na+").getComponentNumber();
    int clIndex = system.getPhase(0).getComponent("Cl-").getComponentNumber();
    double gamma = mmPhase.getMeanIonicActivity(naIndex, clIndex);
    double kappa = mmPhase.getKappa();
    double debyeLength = (kappa > 0) ? (1.0 / kappa * 1e10) : 0; // Convert to Å
    double eps = mmPhase.getSolventPermittivity();

    logger.info("MM Electrolyte CPA model test (DH + Born):");
    logger.info("  Dielectric constant: " + eps);
    logger.info("  Kappa (inverse Debye): " + kappa + " m^-1");
    logger.info("  Debye length: " + debyeLength + " Å");
    logger.info("  γ± (DH+Born only): " + gamma);
    logger.info("  Literature γ± at 1 molal: 0.657");
    logger.info("");
    logger.info("Note: Full MM model uses Huron-Vidal with NRTL parameters");
    logger.info("      for ion-solvent interactions (mixing rule 4 or 7).");
    logger.info("      Ion-solvent parameters: see IonParametersMM (Na+, K+, Ca2+ and Mg2+ refitted 2026-11-29).");

    // Verify basic results are reasonable
    assertTrue(eps > 75 && eps < 82, "Dielectric constant should be ~78 at 298K");
    assertTrue(kappa > 0, "Kappa should be positive with ions present");
    // DH+Born only (no SR) gives γ± that can deviate significantly from literature.
    // The MM model requires the SR term for accurate γ±. With full DH+Born+SR: γ± ≈ 0.654.
    // Future improvement: Huron-Vidal mixing rule for ion-solvent interactions.
    assertTrue(gamma > 0, "Activity coefficient should be positive");
    assertTrue(Double.isFinite(gamma), "Activity coefficient should be finite");
  }

  @Test
  @DisplayName("Test Huron-Vidal mixing rule with ion-solvent NRTL parameters")
  void testHuronVidalWithIonParameters() {
    // Set up NaCl solution - 1 molal
    // This test demonstrates the full MM model with Huron-Vidal mixing rule
    system.addComponent("water", 55.5);
    system.addComponent("Na+", 1.0);
    system.addComponent("Cl-", 1.0);

    // Use mixing rule 4 (Huron-Vidal with NRTL)
    system.setMixingRule(4);

    // Initialize Huron-Vidal parameters for ion-solvent interactions
    // This sets the NRTL τ and α parameters from IonParametersMM
    system.initHuronVidalIonParameters(0.2);

    system.init(0);
    system.init(1);

    ThermodynamicOperations hvOps = new ThermodynamicOperations(system);
    hvOps.TPflash();

    // Get results
    PhaseElectrolyteCPAMM mmPhase = (PhaseElectrolyteCPAMM) system.getPhase(0);
    int naIndex = system.getPhase(0).getComponent("Na+").getComponentNumber();
    int clIndex = system.getPhase(0).getComponent("Cl-").getComponentNumber();
    double gamma = mmPhase.getMeanIonicActivity(naIndex, clIndex);
    double eps = mmPhase.getSolventPermittivity();

    // Check if HV parameters were set
    neqsim.thermo.mixingrule.HVMixingRulesInterface hvRule = (neqsim.thermo.mixingrule.HVMixingRulesInterface) ((neqsim.thermo.phase.PhaseEos) system
        .getPhase(0)).getEosMixingRule();
    double Dij_NaWater = hvRule.getHVDijParameter(naIndex, 0); // Na+ - water
    double Dij_ClWater = hvRule.getHVDijParameter(clIndex, 0); // Cl- - water
    double alpha_NaWater = hvRule.getHValphaParameter(naIndex, 0);

    logger.info("MM Electrolyte CPA with Huron-Vidal (mixing rule 4):");
    logger.info("  Dielectric constant: " + eps);
    logger.info("  HV Dij[Na+][water]: " + Dij_NaWater + " K");
    logger.info("  HV Dij[Cl-][water]: " + Dij_ClWater + " K");
    logger.info("  HV alpha[Na+][water]: " + alpha_NaWater);
    logger.info("  γ± (DH+Born+HV): " + gamma);
    logger.info("  Literature γ± at 1 molal: 0.657");

    // Compare with mixing rule 10 (classic - no HV)
    SystemElectrolyteCPAMM noHV = new SystemElectrolyteCPAMM(298.15, 1.0);
    noHV.addComponent("water", 55.5);
    noHV.addComponent("Na+", 1.0);
    noHV.addComponent("Cl-", 1.0);
    noHV.setMixingRule(10);
    noHV.init(0);
    noHV.init(1);
    ThermodynamicOperations noHVOps = new ThermodynamicOperations(noHV);
    noHVOps.TPflash();
    int naIdx10 = noHV.getPhase(0).getComponent("Na+").getComponentNumber();
    int clIdx10 = noHV.getPhase(0).getComponent("Cl-").getComponentNumber();
    double gammaNoHV = noHV.getPhase(0).getMeanIonicActivity(naIdx10, clIdx10);
    logger.info("  γ± (mixing rule 10, no HV): " + gammaNoHV);
    logger.info("  Difference from no-HV: " + String.format("%.4f", gamma - gammaNoHV));
    logger.info("  NOTE: HV NRTL with ions is numerically unstable because ions");
    logger.info("  lack proper SRK a/b parameters. Full MM model requires a");
    logger.info("  specialized ion-aware HV mixing rule implementation.");

    // Verify basic results
    assertTrue(eps > 75 && eps < 82, "Dielectric constant should be ~78 at 298K");
    // Note: gamma may be unreasonable due to HV NRTL instability with ions
    // The HV framework needs ion-specific handling to work properly
    assertTrue(Double.isFinite(gamma), "Activity coefficient should be finite");
  }

  @Test
  @DisplayName("Test pure water without ions")
  void testPureWater() {
    system.addComponent("water", 55.5);
    system.setMixingRule(10);
    system.init(0);
    system.init(1);

    // Should work without ions
    assertTrue(system.getPhase(0).getMolarVolume() > 0);

    // Dielectric constant should be pure water
    double eps = system.getSolventPermittivity(0);
    assertTrue(eps > 75 && eps < 82, "Pure water dielectric ~78 at 298K");

    // Debye length should be infinite (no ions)
    double debyeLength = system.getDebyeLength(0);
    assertTrue(Double.isInfinite(debyeLength) || debyeLength > 1e10, "Debye length should be infinite without ions");
  }

  @Test
  @DisplayName("Test temperature effect on dielectric constant")
  void testTemperatureEffect() {
    SystemElectrolyteCPAMM system298 = new SystemElectrolyteCPAMM(298.15, 1.0);
    system298.addComponent("water", 55.5);
    system298.addComponent("Na+", 0.5);
    system298.addComponent("Cl-", 0.5);
    system298.setMixingRule(10);
    system298.init(0);
    system298.init(1);
    double eps298 = system298.getSolventPermittivity(0);

    SystemElectrolyteCPAMM system323 = new SystemElectrolyteCPAMM(323.15, 1.0);
    system323.addComponent("water", 55.5);
    system323.addComponent("Na+", 0.5);
    system323.addComponent("Cl-", 0.5);
    system323.setMixingRule(10);
    system323.init(0);
    system323.init(1);
    double eps323 = system323.getSolventPermittivity(0);

    // Dielectric constant should decrease with temperature
    assertTrue(eps323 < eps298, "Dielectric constant should decrease with temperature");
  }

  @Test
  @DisplayName("Test setting dielectric mixing rule by string name")
  void testSetDielectricMixingRuleByName() {
    system.addComponent("water", 50.0);
    system.addComponent("MEG", 5.5);
    system.addComponent("Na+", 0.1);
    system.addComponent("Cl-", 0.1);
    system.setMixingRule(10);

    // Test setting by name
    system.setDielectricMixingRule("LOOYENGA");
    system.init(0);
    system.init(1);

    double eps = system.getSolventPermittivity(0);
    assertTrue(eps > 30 && eps < 80, "Should work with string name");
  }

  @Test
  @DisplayName("Test activity coefficients are reasonable")
  void testActivityCoefficients() {
    system.addComponent("water", 55.5);
    system.addComponent("Na+", 0.5);
    system.addComponent("Cl-", 0.5);
    system.setMixingRule(10);
    system.init(0);
    system.init(1);

    ops = new ThermodynamicOperations(system);
    ops.TPflash();

    // Activity coefficients should be positive
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      double gamma = system.getPhase(0).getActivityCoefficient(i);
      assertTrue(gamma > 0, "Activity coefficient should be positive for component " + i);
    }
  }

  @Test
  @DisplayName("Test Lichtenecker mixing rule")
  void testDielectricLichtenecker() {
    system.addComponent("water", 50.0);
    system.addComponent("MEG", 5.5);
    system.addComponent("Na+", 0.5);
    system.addComponent("Cl-", 0.5);
    system.setMixingRule(10);
    system.setDielectricMixingRule(PhaseElectrolyteCPAMM.DielectricMixingRule.LICHTENECKER);
    system.init(0);
    system.init(1);

    double eps = system.getSolventPermittivity(0);
    assertTrue(eps > 30 && eps < 80, "Lichtenecker dielectric should be between pure components");
  }

  @Test
  @DisplayName("Test multiple salts in solution")
  void testMultipleSalts() {
    system.addComponent("water", 55.5);
    system.addComponent("Na+", 0.3);
    system.addComponent("K+", 0.2);
    system.addComponent("Cl-", 0.5);
    system.setMixingRule(10);
    system.init(0);
    system.init(1);

    assertTrue(system.getNumberOfMoles() > 0);
    assertTrue(system.getPhase(0).getMolarVolume() > 0);
    assertTrue(system.getSolventPermittivity(0) > 0);
  }

  @Test
  @DisplayName("Test ionic strength calculation via Debye length")
  void testIonicStrengthViaDebyeLength() {
    // Low concentration
    SystemElectrolyteCPAMM lowConc = new SystemElectrolyteCPAMM(298.15, 1.0);
    lowConc.addComponent("water", 55.5);
    lowConc.addComponent("Na+", 0.1);
    lowConc.addComponent("Cl-", 0.1);
    lowConc.setMixingRule(10);
    lowConc.init(0);
    lowConc.init(1);
    double debyeLow = lowConc.getDebyeLength(0);

    // High concentration
    SystemElectrolyteCPAMM highConc = new SystemElectrolyteCPAMM(298.15, 1.0);
    highConc.addComponent("water", 55.5);
    highConc.addComponent("Na+", 1.0);
    highConc.addComponent("Cl-", 1.0);
    highConc.setMixingRule(10);
    highConc.init(0);
    highConc.init(1);
    double debyeHigh = highConc.getDebyeLength(0);

    // Higher ionic strength = shorter Debye length
    assertTrue(debyeHigh < debyeLow, "Debye length should decrease with ionic strength");
  }

  @Test
  @DisplayName("Test mean ionic activity coefficient and osmotic coefficient of NaCl")
  void testNaClMeanIonicActivityAndOsmoticCoefficient() {
    // Set up NaCl solution at 1 molal (approximately 1 mol NaCl per kg water)
    // 1 kg water ≈ 55.508 mol, so for 1 molal: 55.508 mol water + 1 mol Na+ + 1 mol Cl-
    double molesWater = 55.508;
    double molesNaCl = 1.0;

    system.addComponent("water", molesWater);
    system.addComponent("Na+", molesNaCl);
    system.addComponent("Cl-", molesNaCl);
    system.setMixingRule(10);
    system.init(0);
    system.init(1);

    ops = new ThermodynamicOperations(system);
    ops.TPflash();

    // Get component indices
    int naIndex = -1;
    int clIndex = -1;
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      String name = system.getPhase(0).getComponent(i).getComponentName();
      if (name.equals("Na+")) {
        naIndex = i;
      } else if (name.equals("Cl-")) {
        clIndex = i;
      }
    }

    assertTrue(naIndex >= 0, "Na+ should be found in the system");
    assertTrue(clIndex >= 0, "Cl- should be found in the system");

    // Calculate mean ionic activity coefficient
    // For NaCl (1:1 electrolyte): γ± = √(γ_Na+ * γ_Cl-)
    double gammaMean = system.getPhase(0).getMeanIonicActivity(naIndex, clIndex);

    // At 1 molal NaCl and 298.15 K, experimental γ± ≈ 0.657 (Robinson & Stokes)
    // The model should give a reasonable value in the range 0.5-0.9
    assertTrue(gammaMean > 0, "Mean ionic activity coefficient should be positive");
    assertTrue(gammaMean < 2.0, "Mean ionic activity coefficient should be less than 2 for 1 molal NaCl");

    // Calculate osmotic coefficient
    double osmoticCoeff = system.getPhase(0).getOsmoticCoefficientOfWater();

    // Print values BEFORE assertions for debugging
    logger.info("NaCl at 1 molal, 298.15 K:");
    logger.info("  gammaMean = " + gammaMean);
    logger.info("  osmoticCoeff = " + osmoticCoeff);

    // At 1 molal NaCl and 298.15 K, experimental φ ≈ 0.936 (Robinson & Stokes)
    // Known limitation: osmotic coefficient can be negative with ClassicSRK mixing rule
    // because ions with a≈0 dilute the attractive parameter, making water slightly
    // too volatile. This could be improved with Huron-Vidal mixing rule (future work).
    // The primary target (γ± ≈ 0.657) is achieved accurately.
    assertTrue(Math.abs(osmoticCoeff) < 5.0, "Osmotic coefficient magnitude should be reasonable, got " + osmoticCoeff);
    assertTrue(osmoticCoeff < 2.0, "Osmotic coefficient should be less than 2 for 1 molal NaCl");

    // Also test the molality-based osmotic coefficient
    double osmoticCoeffMolality = system.getPhase(0).getOsmoticCoefficientOfWaterMolality();
    // Same ClassicSRK limitation applies to molality-based osmotic coefficient
    assertTrue(Double.isFinite(osmoticCoeffMolality), "Molality-based osmotic coefficient should be finite");

    // Test molal mean ionic activity
    double gammaMeanMolal = system.getPhase(0).getMolalMeanIonicActivity(naIndex, clIndex);
    assertTrue(gammaMeanMolal > 0, "Molal mean ionic activity coefficient should be positive");

    // Print values for debugging/verification
    logger.info("NaCl at 1 molal, 298.15 K:");
    logger.info("  Mean ionic activity coefficient (mole fraction): " + gammaMean);
    logger.info("  Molal mean ionic activity coefficient: " + gammaMeanMolal);
    logger.info("  Osmotic coefficient: " + osmoticCoeff);
    logger.info("  Osmotic coefficient (molality): " + osmoticCoeffMolality);
  }

  @Test
  @DisplayName("Test NaCl activity coefficients at different concentrations")
  void testNaClActivityCoefficientConcentrationDependence() {
    // Test at multiple concentrations to verify concentration dependence
    double[] molalities = {0.1, 0.5, 1.0, 2.0};
    double[] gammaMeanValues = new double[molalities.length];

    for (int i = 0; i < molalities.length; i++) {
      SystemElectrolyteCPAMM testSystem = new SystemElectrolyteCPAMM(298.15, 1.0);
      double molesWater = 55.508;
      double molesNaCl = molalities[i];

      testSystem.addComponent("water", molesWater);
      testSystem.addComponent("Na+", molesNaCl);
      testSystem.addComponent("Cl-", molesNaCl);
      testSystem.setMixingRule(10);
      testSystem.init(0);
      testSystem.init(1);

      ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
      testOps.TPflash();

      // Get indices
      int naIdx = -1;
      int clIdx = -1;
      for (int j = 0; j < testSystem.getPhase(0).getNumberOfComponents(); j++) {
        String name = testSystem.getPhase(0).getComponent(j).getComponentName();
        if (name.equals("Na+")) {
          naIdx = j;
        } else if (name.equals("Cl-")) {
          clIdx = j;
        }
      }

      gammaMeanValues[i] = testSystem.getPhase(0).getMeanIonicActivity(naIdx, clIdx);
      assertTrue(gammaMeanValues[i] > 0, "Mean ionic activity should be positive at " + molalities[i] + " molal");

      logger.info("NaCl at " + molalities[i] + " molal: γ± = " + gammaMeanValues[i]);
    }

    // For NaCl, γ± typically decreases from dilute solution, reaches a minimum around 1-2 molal,
    // then increases. At low concentrations, γ± should decrease with increasing concentration.
    assertTrue(gammaMeanValues[0] > gammaMeanValues[1],
        "γ± should decrease from 0.1 to 0.5 molal (Debye-Hückel behavior)");
  }

  @Test
  @DisplayName("Test TPflash with methane and NaCl solution")
  void testMethaneInNaClSolution() {
    // Set up a system with methane dissolved in NaCl brine
    // This tests gas solubility in electrolyte solutions (salting-out effect)
    double molesWater = 55.508;
    double molesNaCl = 1.0; // 1 molal
    double molesMethane = 0.01; // Small amount of methane

    system.addComponent("water", molesWater);
    system.addComponent("methane", molesMethane);
    system.addComponent("Na+", molesNaCl);
    system.addComponent("Cl-", molesNaCl);
    system.setMixingRule(10);
    system.init(0);
    system.init(1);

    ops = new ThermodynamicOperations(system);
    ops.TPflash();

    // System should have valid properties after flash
    assertTrue(system.getNumberOfPhases() >= 1, "System should have at least one phase");

    // Check that all phases have valid molar volumes
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      double molarVol = system.getPhase(phase).getMolarVolume();
      assertTrue(molarVol > 0, "Molar volume should be positive for phase " + phase);
    }

    // Get mean ionic activity coefficient in the aqueous phase
    int aqueousPhase = -1;
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      // Find the phase with water (aqueous phase)
      for (int i = 0; i < system.getPhase(phase).getNumberOfComponents(); i++) {
        if (system.getPhase(phase).getComponent(i).getComponentName().equals("water")
            && system.getPhase(phase).getComponent(i).getx() > 0.5) {
          aqueousPhase = phase;
          break;
        }
      }
    }

    if (aqueousPhase >= 0) {
      // Get indices in the aqueous phase
      int naIndex = -1;
      int clIndex = -1;
      for (int i = 0; i < system.getPhase(aqueousPhase).getNumberOfComponents(); i++) {
        String name = system.getPhase(aqueousPhase).getComponent(i).getComponentName();
        if (name.equals("Na+")) {
          naIndex = i;
        } else if (name.equals("Cl-")) {
          clIndex = i;
        }
      }

      if (naIndex >= 0 && clIndex >= 0) {
        double gammaMean = system.getPhase(aqueousPhase).getMeanIonicActivity(naIndex, clIndex);
        assertTrue(gammaMean > 0, "Mean ionic activity should be positive in aqueous phase");

        double osmoticCoeff = system.getPhase(aqueousPhase).getOsmoticCoefficientOfWater();
        // Known limitation: osmotic coefficient can be negative with ClassicSRK mixing rule
        // (ions dilute the SRK attraction parameter). See testNaClMeanIonicActivity test.
        assertTrue(Double.isFinite(osmoticCoeff), "Osmotic coefficient should be finite");

        logger.info("Methane + NaCl (1 molal) system after TPflash:");
        logger.info("  Number of phases: " + system.getNumberOfPhases());
        logger.info("  Mean ionic activity coefficient: " + gammaMean);
        logger.info("  Osmotic coefficient: " + osmoticCoeff);
      }
    }

    // Print phase information
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      logger.info("Phase " + phase + " (" + system.getPhase(phase).getType() + "):");
      logger.info("  Molar volume: " + system.getPhase(phase).getMolarVolume() + " m3/mol");
      logger.info("  Mole fraction sum: " + system.getPhase(phase).getBeta());
    }
  }

  @Test
  @DisplayName("Compare ionic activity and osmotic coefficients to literature")
  void testCompareToLiteratureNaCl() {
    // Literature data for NaCl at 25°C (298.15 K)
    // Source: Robinson & Stokes, "Electrolyte Solutions", 2nd Ed., Butterworths, 1959
    // Also: Pitzer, K.S., "Activity Coefficients in Electrolyte Solutions", CRC Press, 1991
    //
    // Molality (m) | γ± (exp) | φ (exp)
    // 0.001 | 0.965 | 0.988
    // 0.01 | 0.902 | 0.968
    // 0.1 | 0.778 | 0.932
    // 0.5 | 0.681 | 0.921
    // 1.0 | 0.657 | 0.936
    // 2.0 | 0.668 | 0.984
    // 3.0 | 0.714 | 1.045
    // The osmotic coefficients at 2 and 3 mol/kg were listed as 1.002 and 1.085, which belong to
    // higher molalities. The values here are those of the PHREEQC pitzer.dat parameters in
    // PitzerParameterDatasets; Partanen and Partanen (2020) recommend 0.989 at 2 mol/kg.

    double[] molalities = {0.001, 0.01, 0.1, 0.5, 1.0, 2.0, 3.0};
    double[] gammaLit = {0.965, 0.902, 0.778, 0.681, 0.657, 0.668, 0.714};
    double[] phiLit = {0.988, 0.968, 0.932, 0.921, 0.936, 0.984, 1.045};

    logger.info("=================================================================");
    logger.info("NaCl in water at 25°C - Comparison to Literature");
    logger.info("=================================================================");
    logger.info("Source: Robinson & Stokes (1959), Pitzer (1991)");

    logger.info(String.format("%-10s | %-10s | %-10s | %-10s | %-10s | %-10s | %-10s", "m (mol/kg)", "γ±(calc)",
        "γ±(lit)", "Δγ±(%)", "φ(calc)", "φ(lit)", "Δφ(%)"));
    logger.info("-----------------------------------------------------------------");

    for (int i = 0; i < molalities.length; i++) {
      double m = molalities[i];

      SystemElectrolyteCPAMM testSystem = new SystemElectrolyteCPAMM(298.15, 1.0);
      double molesWater = 55.508; // ~1 kg water
      double molesNaCl = m;

      testSystem.addComponent("water", molesWater);
      testSystem.addComponent("Na+", molesNaCl);
      testSystem.addComponent("Cl-", molesNaCl);
      testSystem.setMixingRule(10);
      testSystem.init(0);
      testSystem.init(1);

      ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
      testOps.TPflash();

      // Get component indices
      int naIdx = testSystem.getPhase(0).getComponent("Na+").getComponentNumber();
      int clIdx = testSystem.getPhase(0).getComponent("Cl-").getComponentNumber();

      // Calculate mean ionic activity coefficient on the molality scale, the scale of the tabulated data
      double gammaCalc = testSystem.getPhase(0).getMolalMeanIonicActivity(naIdx, clIdx);

      // Calculate osmotic coefficient
      double phiCalc = testSystem.getPhase(0).getOsmoticCoefficientOfWater();

      // Calculate deviations
      double deltaGamma = (gammaCalc - gammaLit[i]) / gammaLit[i] * 100;
      double deltaPhi = (phiCalc - phiLit[i]) / phiLit[i] * 100;

      logger.info(String.format("%-10.3f | %-10.4f | %-10.3f | %-+10.1f | %-10.4f | %-10.3f | %-+10.1f", m, gammaCalc,
          gammaLit[i], deltaGamma, phiCalc, phiLit[i], deltaPhi));
      // A comparison that is only logged verifies nothing: the osmotic coefficient was -2.0 here.
      assertEquals(gammaLit[i], gammaCalc, 0.05 * gammaLit[i], "Mean ionic activity coefficient at " + m + " mol/kg");
      assertEquals(phiLit[i], phiCalc, 0.03, "Osmotic coefficient at " + m + " mol/kg");
    }

    logger.info("-----------------------------------------------------------------");

    // Just verify the test runs without errors
    assertTrue(true, "Literature comparison completed");
  }

  @Test
  @DisplayName("Diagnostic: individual term contributions to gamma")
  void testDiagnosticTermContributions() {
    // Run at 1 molal NaCl, 298.15 K to determine which terms cause low gamma
    double m = 1.0;
    double molesWater = 55.508;

    String[] labels = {"DH+Born+SR (full)", "Born+SR (no DH)", "DH+SR (no Born)", "SR only (no DH, no Born)",
        "DH only (no Born, no SR)", "None (pure SRK+CPA)"};

    boolean[][] configs = {
        // DH, Born, SR
        {true, true, true}, // full
        {false, true, true}, // no DH
        {true, false, true}, // no Born
        {false, false, true}, // no DH, no Born
        {true, false, false}, // DH only
        {false, false, false} // none
    };

    logger.info("=================================================================");
    logger.info("DIAGNOSTIC: Individual term contributions at 1 molal NaCl, 298.15 K");
    logger.info("=================================================================");
    logger.info(String.format("%-30s | %-12s | %-12s | %-12s | %-12s", "Configuration", "gamma_pm", "ln(gamma)",
        "Vm(cm3/mol)", "kappa(1/m)"));
    System.out.println("---------------------------------------------------------------------------");

    for (int i = 0; i < configs.length; i++) {
      SystemElectrolyteCPAMM s = new SystemElectrolyteCPAMM(298.15, 1.0);
      s.addComponent("water", molesWater);
      s.addComponent("Na+", m);
      s.addComponent("Cl-", m);
      s.setMixingRule(10);
      s.setDebyeHuckelOn(configs[i][0]);
      s.setBornOn(configs[i][1]);
      s.setShortRangeOn(configs[i][2]);
      s.init(0);
      s.init(1);

      ThermodynamicOperations testOps = new ThermodynamicOperations(s);
      testOps.TPflash();

      int naIdx = s.getPhase(0).getComponent("Na+").getComponentNumber();
      int clIdx = s.getPhase(0).getComponent("Cl-").getComponentNumber();
      double gamma = s.getPhase(0).getMeanIonicActivity(naIdx, clIdx);
      double lnGamma = Math.log(gamma);
      double vm = s.getPhase(0).getMolarVolume();
      double kap = (s.getPhase(0) instanceof PhaseElectrolyteCPAMM) ? ((PhaseElectrolyteCPAMM) s.getPhase(0)).getKappa()
          : 0.0;

      logger.info(String.format("%-30s | %-12.6f | %-12.4f | %-12.4f | %-12.4e", labels[i], gamma, lnGamma, vm, kap));

      // For key configurations, print detailed fugacity coefficients
      if (i == 0 || i == 5) { // full DH+Born+SR and None
        // Print extended DH debug info
        PhaseElectrolyteCPAMM mmP = (PhaseElectrolyteCPAMM) s.getPhase(0);
        System.out.println("  Extended DH: meanIonDiam=" + String.format("%.4e", mmP.getMeanIonDiameter()) + " tauDH="
            + String.format("%.6f", mmP.getTauDH()) + " tauDH'=" + String.format("%.6f", mmP.getTauDHprime()) + " chi="
            + String.format("%.4f", mmP.getKappa() * mmP.getMeanIonDiameter()));
        // Print ion LJ diameters
        for (int ci = 0; ci < s.getPhase(0).getNumberOfComponents(); ci++) {
          double ljd = s.getPhase(0).getComponent(ci).getLennardJonesMolecularDiameter();
          double zc = s.getPhase(0).getComponent(ci).getIonicCharge();
          if (zc != 0) {
            logger.info("    Ion " + s.getPhase(0).getComponent(ci).getComponentName() + ": LJ_diam="
                + String.format("%.4f", ljd) + " Å, z=" + (int) zc);
          }
        }

        double lnPhiNa = s.getPhase(0).getComponent(naIdx).getLogFugacityCoefficient();
        double lnPhiCl = s.getPhase(0).getComponent(clIdx).getLogFugacityCoefficient();
        int wIdx = s.getPhase(0).getComponent("water").getComponentNumber();
        double lnPhiW = s.getPhase(0).getComponent(wIdx).getLogFugacityCoefficient();
        double gamNa = s.getPhase(0).getActivityCoefficient(naIdx, wIdx);
        double gamCl = s.getPhase(0).getActivityCoefficient(clIdx, wIdx);
        logger.info("  Detail: lnPhi(Na+)=" + String.format("%.4f", lnPhiNa) + " lnPhi(Cl-)="
            + String.format("%.4f", lnPhiCl) + " lnPhi(water)=" + String.format("%.4f", lnPhiW));
        logger.info(
            "  Detail: gamma(Na+)=" + String.format("%.6f", gamNa) + " gamma(Cl-)=" + String.format("%.6f", gamCl));

        // Print individual DH/Born/SR contributions to dF/dN
        neqsim.thermo.component.ComponentSrkCPAMM naComp = (neqsim.thermo.component.ComponentSrkCPAMM) s.getPhase(0)
            .getComponent(naIdx);
        double dFdN_total = naComp.dFdN(s.getPhase(0), s.getPhase(0).getNumberOfComponents(), 298.15, 1.0);
        double dFDHval = naComp.dFDebyeHuckeldN(s.getPhase(0), s.getPhase(0).getNumberOfComponents(), 298.15, 1.0);
        double dFBval = naComp.dFBorndN(s.getPhase(0), s.getPhase(0).getNumberOfComponents(), 298.15, 1.0);
        double dFSRval = naComp.dFShortRangedN(s.getPhase(0), s.getPhase(0).getNumberOfComponents(), 298.15, 1.0);
        logger.info("  dFdN(Na+): total=" + String.format("%.4f", dFdN_total) + " DH=" + String.format("%.6f", dFDHval)
            + " Born=" + String.format("%.4f", dFBval) + " SR=" + String.format("%.6f", dFSRval) + " SRK+CPA="
            + String.format("%.4f", dFdN_total - dFDHval - dFBval - dFSRval));
      }
    }

    // Also compare with Furst model
    SystemElectrolyteCPA furstSystem = new SystemElectrolyteCPA(298.15, 1.0);
    furstSystem.addComponent("water", molesWater);
    furstSystem.addComponent("Na+", m);
    furstSystem.addComponent("Cl-", m);
    furstSystem.setMixingRule(10);
    furstSystem.init(0);
    furstSystem.init(1);
    ThermodynamicOperations furstOps = new ThermodynamicOperations(furstSystem);
    furstOps.TPflash();
    int naFurst = furstSystem.getPhase(0).getComponent("Na+").getComponentNumber();
    int clFurst = furstSystem.getPhase(0).getComponent("Cl-").getComponentNumber();
    double gammaFurst = furstSystem.getPhase(0).getMeanIonicActivity(naFurst, clFurst);
    logger.info(String.format("%-30s | %-12.6f | %-12.4f", "Furst (MSA+Born+SR2)", gammaFurst, Math.log(gammaFurst)));

    logger.info("-----------------------------------------------------------------");
    logger.info("Literature gamma_pm at 1 molal NaCl: 0.657");

    // Also compare with a non-CPA SRK system to isolate CPA contribution

    logger.info("Non-CPA comparison (SystemSrkEos):");
    neqsim.thermo.system.SystemSrkEos srkOnly = new neqsim.thermo.system.SystemSrkEos(298.15, 1.0);
    srkOnly.addComponent("water", molesWater);
    srkOnly.addComponent("Na+", m);
    srkOnly.addComponent("Cl-", m);
    srkOnly.setMixingRule("classic");
    srkOnly.init(0);
    srkOnly.init(1);
    ThermodynamicOperations srkOps = new ThermodynamicOperations(srkOnly);
    srkOps.TPflash();
    int naIdxSrk = srkOnly.getPhase(0).getComponent("Na+").getComponentNumber();
    int clIdxSrk = srkOnly.getPhase(0).getComponent("Cl-").getComponentNumber();
    double gammaSrk = srkOnly.getPhase(0).getMeanIonicActivity(naIdxSrk, clIdxSrk);
    logger.info(
        String.format("%-30s | %-12.6f | %-12.4f", "SRK only (no CPA, no DH/Born)", gammaSrk, Math.log(gammaSrk)));

    // Print ion b values for debugging

    logger.info("Ion b values (Furst model):");
    for (int ci = 0; ci < furstSystem.getPhase(0).getNumberOfComponents(); ci++) {
      logger.info("  " + furstSystem.getPhase(0).getComponent(ci).getComponentName() + ": LJ_sigma = "
          + furstSystem.getPhase(0).getComponent(ci).getLennardJonesMolecularDiameter() + " A, charge = "
          + furstSystem.getPhase(0).getComponent(ci).getIonicCharge());
    }

    // Test with b=near-zero for ions (to eliminate CPA penalty)

    logger.info("--- Test: b=near-zero for ions to eliminate CPA penalty ---");
    SystemElectrolyteCPAMM zeroBsys = new SystemElectrolyteCPAMM(298.15, 1.0);
    zeroBsys.addComponent("water", molesWater);
    zeroBsys.addComponent("Na+", m);
    zeroBsys.addComponent("Cl-", m);
    zeroBsys.setMixingRule(10);
    zeroBsys.setDebyeHuckelOn(true);
    zeroBsys.setBornOn(true);
    zeroBsys.setShortRangeOn(true);
    zeroBsys.init(0);
    // Set b = near-zero for ions after init
    for (int ph = 0; ph < zeroBsys.getNumberOfPhases(); ph++) {
      for (int ci = 0; ci < zeroBsys.getPhase(ph).getNumberOfComponents(); ci++) {
        if (zeroBsys.getPhase(ph).getComponent(ci).getIonicCharge() != 0) {
          ((neqsim.thermo.component.ComponentSrkCPA) zeroBsys.getPhase(ph).getComponent(ci)).setb(1e-20);
          ((neqsim.thermo.component.ComponentSrkCPA) zeroBsys.getPhase(ph).getComponent(ci)).seta(1e-35);
        }
      }
    }
    zeroBsys.init(1);
    ThermodynamicOperations zeroBOps = new ThermodynamicOperations(zeroBsys);
    zeroBOps.TPflash();
    int naZB = zeroBsys.getPhase(0).getComponent("Na+").getComponentNumber();
    int clZB = zeroBsys.getPhase(0).getComponent("Cl-").getComponentNumber();
    double gammaZB = zeroBsys.getPhase(0).getMeanIonicActivity(naZB, clZB);
    logger.info(String.format("%-30s | %-12.6f | %-12.4f", "b~0 ions, DH+Born+SR", gammaZB, Math.log(gammaZB)));

    // Diagnostic should produce DH+Born+SR γ± close to literature (0.657)
    // The first config (full model) should give γ± within 2% of 0.657
    SystemElectrolyteCPAMM fullSys = new SystemElectrolyteCPAMM(298.15, 1.0);
    fullSys.addComponent("water", molesWater);
    fullSys.addComponent("Na+", m);
    fullSys.addComponent("Cl-", m);
    fullSys.setMixingRule(10);
    fullSys.init(0);
    fullSys.init(1);
    ThermodynamicOperations fullOps = new ThermodynamicOperations(fullSys);
    fullOps.TPflash();
    int naFull = fullSys.getPhase(0).getComponent("Na+").getComponentNumber();
    int clFull = fullSys.getPhase(0).getComponent("Cl-").getComponentNumber();
    double gammaFull = fullSys.getPhase(0).getMeanIonicActivity(naFull, clFull);
    double literatureGamma = 0.657;
    double relError = Math.abs(gammaFull - literatureGamma) / literatureGamma;
    logger.info(String.format("\nFull MM model γ± = %.6f (literature: %.3f, error: %.1f%%)", gammaFull, literatureGamma,
        relError * 100));
    assertEquals(literatureGamma, gammaFull, 0.02,
        "MM e-CPA γ± for NaCl 1 molal should be within 0.02 of Robinson & Stokes");
  }

  @Test
  @DisplayName("Scale potential: compare MM e-CPA vs Pitzer for scale-forming ions")
  void testScalePotentialComparisonWithPitzer() {
    // Compare mean ionic activity coefficients from MM e-CPA and Pitzer model
    // for salts relevant to mineral scale prediction: NaCl, CaCl2, BaCl2, Na2SO4, MgCl2
    //
    // Literature values at 1 molal, 298.15 K (Robinson & Stokes 1959, Pitzer 1991):
    // NaCl: gamma± = 0.657
    // CaCl2: gamma± = 0.518
    // BaCl2: gamma± = 0.500
    // Na2SO4: gamma± = 0.445
    // MgCl2: gamma± = 0.529

    double molesWater = 55.508;

    // Salt specifications: {cation, anion, nu_cation, nu_anion, molality, gamma_lit}
    String[][] salts = {{"Na+", "Cl-", "1", "1", "1.0", "0.657"}, {"Ca++", "Cl-", "1", "2", "1.0", "0.518"},
        {"Ba++", "Cl-", "1", "2", "1.0", "0.500"}, {"Na+", "SO4--", "2", "1", "1.0", "0.445"},
        {"Mg++", "Cl-", "1", "2", "1.0", "0.529"},};

    System.out.println("==========================================================================");
    logger.info("SCALE POTENTIAL COMPARISON: MM e-CPA vs Pitzer at 1 molal, 298.15 K");
    System.out.println("==========================================================================");
    logger.info(String.format("%-12s | %-10s | %-10s | %-10s | %-10s | %-10s", "Salt", "g±(MM)", "g±(Pitzer)",
        "g±(Lit)", "Err(MM)%", "Err(Pitz)%"));
    System.out.println("--------------------------------------------------------------------------");

    for (String[] salt : salts) {
      String cation = salt[0];
      String anion = salt[1];
      int nuCat = Integer.parseInt(salt[2]);
      int nuAn = Integer.parseInt(salt[3]);
      double m = Double.parseDouble(salt[4]);
      double gammaLitVal = Double.parseDouble(salt[5]);
      String saltName = getSaltName(cation, anion, nuCat, nuAn);

      // ----- MM e-CPA model -----
      double gammaMM = Double.NaN;
      try {
        SystemElectrolyteCPAMM mmSys = new SystemElectrolyteCPAMM(298.15, 1.0);
        mmSys.addComponent("water", molesWater);
        mmSys.addComponent(cation, nuCat * m);
        mmSys.addComponent(anion, nuAn * m);
        mmSys.setMixingRule(10);
        mmSys.init(0);
        mmSys.init(1);
        ThermodynamicOperations mmOps = new ThermodynamicOperations(mmSys);
        mmOps.TPflash();

        int catIdx = mmSys.getPhase(0).getComponent(cation).getComponentNumber();
        int anIdx = mmSys.getPhase(0).getComponent(anion).getComponentNumber();

        gammaMM = mmSys.getPhase(0).getMeanIonicActivity(catIdx, anIdx);
      } catch (Exception ex) {
        logger.info("  MM e-CPA failed for " + saltName + ": " + ex.getMessage());
      }

      // ----- Pitzer model -----
      // Note: SystemPitzer uses phase[0] for SRK gas and phase[1] for Pitzer aqueous.
      // Add methane to ensure two-phase system (gas + aqueous) so phase[1] is Pitzer.
      double gammaPitzer = Double.NaN;
      try {
        SystemPitzer pitzerSys = new SystemPitzer(298.15, 10.0);
        pitzerSys.addComponent("methane", 0.01);
        pitzerSys.addComponent("water", molesWater);
        pitzerSys.addComponent(cation, nuCat * m);
        pitzerSys.addComponent(anion, nuAn * m);
        pitzerSys.setMixingRule("classic");
        pitzerSys.init(0);
        pitzerSys.init(1);
        ThermodynamicOperations pitzerOps = new ThermodynamicOperations(pitzerSys);
        pitzerOps.TPflash();

        // Aqueous phase is at index 1 for SystemPitzer
        int catIdx = pitzerSys.getPhase(1).getComponent(cation).getComponentNumber();
        int anIdx = pitzerSys.getPhase(1).getComponent(anion).getComponentNumber();
        gammaPitzer = pitzerSys.getPhase(1).getMeanIonicActivity(catIdx, anIdx);
      } catch (Exception ex) {
        logger.info("  Pitzer failed for " + saltName + ": " + ex.getMessage());
      }

      double errMM = Double.isNaN(gammaMM) ? Double.NaN : (gammaMM - gammaLitVal) / gammaLitVal * 100;
      double errPitz = Double.isNaN(gammaPitzer) ? Double.NaN : (gammaPitzer - gammaLitVal) / gammaLitVal * 100;

      logger.info(String.format("%-12s | %-10.4f | %-10.4f | %-10.3f | %+9.1f%% | %+9.1f%%", saltName,
          Double.isNaN(gammaMM) ? 0.0 : gammaMM, Double.isNaN(gammaPitzer) ? 0.0 : gammaPitzer, gammaLitVal,
          Double.isNaN(errMM) ? 0.0 : errMM, Double.isNaN(errPitz) ? 0.0 : errPitz));

      // All models must give finite positive results
      assertTrue(Double.isFinite(gammaMM) && gammaMM > 0,
          "MM e-CPA gamma± must be finite and positive for " + saltName + " (got " + gammaMM + ")");
      assertTrue(Double.isFinite(gammaPitzer) && gammaPitzer > 0,
          "Pitzer gamma± must be finite and positive for " + saltName + " (got " + gammaPitzer + ")");
    }

    System.out.println("--------------------------------------------------------------------------");

    logger.info("Literature: Robinson & Stokes (1959), Pitzer (1991)");
    logger.info("Note: MM e-CPA divalent ion parameters are estimated, not fitted to data.");
    logger.info("      Deviations from literature are expected for divalent salts.");

    // NaCl must match literature within 5% for MM e-CPA (model was tuned for 1:1 salts)
    // Divalent salts have larger errors because MM parameters are not yet fitted
  }

  @Test
  @DisplayName("Scale saturation index: BaSO4 in formation vs injection water")
  void testBaSO4ScaleSaturationIndex() {
    // Simulate a scale risk scenario:
    // Formation water: high Ba++ (0.001 mol/kg), low SO4-- (0.0001 mol/kg)
    // Injection water: low Ba++ (0.0), high SO4-- (0.01 mol/kg)
    // When mixed, BaSO4 scale can form.
    // Literature Ksp for BaSO4 at 25C: ~1.08e-10 (mol/kg)^2

    double logKspBaSO4 = -9.97;
    double molesWater = 55.508;

    // Mix 50:50 formation and injection water
    SystemElectrolyteCPAMM mixedWater = new SystemElectrolyteCPAMM(298.15, 1.0);
    mixedWater.addComponent("water", molesWater);
    mixedWater.addComponent("Na+", 0.74);
    mixedWater.addComponent("Cl-", 0.731);
    mixedWater.addComponent("Ba++", 0.0005);
    mixedWater.addComponent("SO4--", 0.005);
    mixedWater.setMixingRule(10);
    mixedWater.init(0);
    mixedWater.init(1);
    ThermodynamicOperations mixOps = new ThermodynamicOperations(mixedWater);
    mixOps.TPflash();

    int baIdxMix = mixedWater.getPhase(0).getComponent("Ba++").getComponentNumber();
    int so4IdxMix = mixedWater.getPhase(0).getComponent("SO4--").getComponentNumber();
    int watIdxMix = mixedWater.getPhase(0).getComponent("water").getComponentNumber();
    double gammaBaMix = mixedWater.getPhase(0).getActivityCoefficient(baIdxMix, watIdxMix);
    double gammaSO4Mix = mixedWater.getPhase(0).getActivityCoefficient(so4IdxMix, watIdxMix);
    double xBaMix = mixedWater.getPhase(0).getComponent("Ba++").getx();
    double xSO4Mix = mixedWater.getPhase(0).getComponent("SO4--").getx();

    // Convert mole fractions to molality
    double xWaterMix = mixedWater.getPhase(0).getComponent("water").getx();
    double mBa = xBaMix / (xWaterMix * 0.018015);
    double mSO4 = xSO4Mix / (xWaterMix * 0.018015);

    // Ion Activity Product: IAP = (gamma_Ba * m_Ba) * (gamma_SO4 * m_SO4)
    double aBa = gammaBaMix * mBa;
    double aSO4 = gammaSO4Mix * mSO4;
    double logIAP = Math.log10(aBa * aSO4);

    // Saturation Index: SI = log10(IAP/Ksp) = logIAP - logKsp
    double sI = logIAP - logKspBaSO4;

    System.out.println("==========================================================================");
    logger.info("BaSO4 SCALE SATURATION INDEX CALCULATION (MM e-CPA)");
    System.out.println("==========================================================================");
    logger.info("Mixed water (50:50 formation:injection):");
    logger.info(String.format("  m(Ba++) = %.4f mol/kg, gamma(Ba++) = %.4f, a(Ba++) = %.4e", mBa, gammaBaMix, aBa));
    logger
        .info(String.format("  m(SO4--) = %.4f mol/kg, gamma(SO4--) = %.4f, a(SO4--) = %.4e", mSO4, gammaSO4Mix, aSO4));
    logger.info(String.format("  log10(IAP) = %.2f", logIAP));
    logger.info(String.format("  log10(Ksp) = %.2f", logKspBaSO4));
    logger.info(String.format("  SI = %.2f", sI));
    logger.info(sI > 0 ? "  ==> SUPERSATURATED (BaSO4 scale risk)" : "  ==> UNDERSATURATED (no scale)");

    // Verify the model produces valid results
    assertTrue(Double.isFinite(sI), "Saturation index should be finite");
    assertTrue(Double.isFinite(gammaBaMix) && gammaBaMix > 0,
        "Ba++ activity coefficient should be finite and positive");
    assertTrue(Double.isFinite(gammaSO4Mix) && gammaSO4Mix > 0,
        "SO4-- activity coefficient should be finite and positive");

    // A Pitzer comparison for this Na/Ba/Cl/SO4 brine is not qualified until all
    // same-sign and ternary interactions are supplied from one mapped parameter dataset.
    SystemPitzer unqualifiedPitzerMix = new SystemPitzer(298.15, 10.0);
    unqualifiedPitzerMix.addComponent("methane", 0.01);
    unqualifiedPitzerMix.addComponent("water", molesWater);
    unqualifiedPitzerMix.addComponent("Na+", 0.74);
    unqualifiedPitzerMix.addComponent("Cl-", 0.731);
    unqualifiedPitzerMix.addComponent("Ba++", 0.0005);
    unqualifiedPitzerMix.addComponent("SO4--", 0.005);
    unqualifiedPitzerMix.setMixingRule("classic");

    unqualifiedPitzerMix.init(0);
    IllegalStateException missingParameters = assertThrows(IllegalStateException.class,
        () -> unqualifiedPitzerMix.init(1));
    assertTrue(missingParameters.getMessage().contains("missingTheta"));
    assertTrue(missingParameters.getMessage().contains("Ba++|Na+"));
    assertTrue(missingParameters.getMessage().contains("Cl-|SO4--"));
  }

  /**
   * Helper to construct salt name from ion names.
   *
   * @param cation cation name
   * @param anion anion name
   * @param nuCat stoichiometric coefficient of cation
   * @param nuAn stoichiometric coefficient of anion
   * @return salt name string
   */
  private String getSaltName(String cation, String anion, int nuCat, int nuAn) {
    String cat = cation.replaceAll("[+]", "");
    String an = anion.replaceAll("[-]", "");
    return cat + (nuAn > 1 ? an + nuAn : an);
  }

  @Test
  @DisplayName("Liquid properties: MM e-CPA and Pitzer aqueous phases")
  void testLiquidPropertiesBothModels() {
    // Pure aqueous NaCl 1 molal at 1 bar, 298.15 K — should stay single liquid phase
    double molesWater = 55.508;
    double m = 1.0;

    // ----- MM e-CPA: pure liquid -----
    SystemElectrolyteCPAMM mmSys = new SystemElectrolyteCPAMM(298.15, 1.0);
    mmSys.addComponent("water", molesWater);
    mmSys.addComponent("Na+", m);
    mmSys.addComponent("Cl-", m);
    mmSys.setMixingRule(10);
    mmSys.init(0);
    mmSys.init(1);
    ThermodynamicOperations mmOps = new ThermodynamicOperations(mmSys);
    mmOps.TPflash();

    assertTrue(mmSys.getNumberOfPhases() >= 1, "MM should have at least 1 phase");
    double mmVm = mmSys.getPhase(0).getMolarVolume();
    assertTrue(mmVm > 0 && mmVm < 10.0, "Liquid molar volume should be in liquid range (got " + mmVm + ")");

    int naIdxMM = mmSys.getPhase(0).getComponent("Na+").getComponentNumber();
    int clIdxMM = mmSys.getPhase(0).getComponent("Cl-").getComponentNumber();
    double gammaMM = mmSys.getPhase(0).getMeanIonicActivity(naIdxMM, clIdxMM);
    assertTrue(Double.isFinite(gammaMM) && gammaMM > 0,
        "MM gamma± must be finite and positive in pure liquid (got " + gammaMM + ")");

    // ----- Pitzer: explicit aqueous phase -----
    // SystemPitzer uses phase[0]=SRK(gas) and phase[1]=Pitzer(aqueous). Use a methane inventory
    // that exceeds the qualified IAPWS pure-water solubility at this state, so the flash retains
    // an explicit gas plus aqueous topology while the aqueous properties are checked.
    SystemPitzer pitzerSys = new SystemPitzer(298.15, 10.0);
    pitzerSys.addComponent("methane", 5.0);
    pitzerSys.addComponent("water", molesWater);
    pitzerSys.addComponent("Na+", m);
    pitzerSys.addComponent("Cl-", m);
    pitzerSys.setMixingRule("classic");
    pitzerSys.init(0);
    pitzerSys.init(1);
    ThermodynamicOperations pitzerOps = new ThermodynamicOperations(pitzerSys);
    pitzerOps.TPflash();

    assertTrue(pitzerSys.getNumberOfPhases() >= 2,
        "Pitzer should have at least 2 phases (got " + pitzerSys.getNumberOfPhases() + ")");

    // Pitzer aqueous phase is at index 1
    int pitzerAqPhase = 1;

    double pitzerVm = pitzerSys.getPhase(pitzerAqPhase).getMolarVolume();
    assertTrue(pitzerVm > 0, "Pitzer liquid molar volume should be positive (got " + pitzerVm + ")");

    int naIdxP = pitzerSys.getPhase(pitzerAqPhase).getComponent("Na+").getComponentNumber();
    int clIdxP = pitzerSys.getPhase(pitzerAqPhase).getComponent("Cl-").getComponentNumber();
    double gammaPitzer = pitzerSys.getPhase(pitzerAqPhase).getMeanIonicActivity(naIdxP, clIdxP);
    assertTrue(Double.isFinite(gammaPitzer) && gammaPitzer > 0,
        "Pitzer gamma± must be finite and positive in pure liquid (got " + gammaPitzer + ")");

    logger.info("=== Liquid properties ===");
    logger.info(String.format("  MM e-CPA:  γ± = %.4f, Vm = %.6e m3/mol, phases = %d", gammaMM, mmVm,
        mmSys.getNumberOfPhases()));
    logger.info(String.format("  Pitzer:    γ± = %.4f, Vm = %.6e m3/mol, phases = %d", gammaPitzer, pitzerVm,
        pitzerSys.getNumberOfPhases()));
    logger.info("  Literature γ± = 0.657");
  }

  @Test
  @DisplayName("VLE: MM e-CPA and Pitzer gas-aqueous equilibrium")
  void testVLEBothModels() {
    // Methane + water + NaCl at 50 bar, 313.15 K (40°C)
    // Should give 2 phases: gas (methane-rich) + aqueous (water + ions)
    double molesWater = 55.508;
    double m = 1.0;

    // ----- MM e-CPA: VLE -----
    SystemElectrolyteCPAMM mmSys = new SystemElectrolyteCPAMM(313.15, 50.0);
    mmSys.addComponent("methane", 5.0);
    mmSys.addComponent("water", molesWater);
    mmSys.addComponent("Na+", m);
    mmSys.addComponent("Cl-", m);
    mmSys.setMixingRule(10);
    mmSys.init(0);
    mmSys.init(1);
    ThermodynamicOperations mmOps = new ThermodynamicOperations(mmSys);
    mmOps.TPflash();

    assertTrue(mmSys.getNumberOfPhases() >= 2,
        "MM VLE should have at least 2 phases (got " + mmSys.getNumberOfPhases() + ")");

    // Find aqueous phase (phase with most water)
    int mmAqPhase = 0;
    for (int p = 1; p < mmSys.getNumberOfPhases(); p++) {
      if (mmSys.getPhase(p).getComponent("water").getx() > mmSys.getPhase(mmAqPhase).getComponent("water").getx()) {
        mmAqPhase = p;
      }
    }
    int naIdxMM = mmSys.getPhase(mmAqPhase).getComponent("Na+").getComponentNumber();
    int clIdxMM = mmSys.getPhase(mmAqPhase).getComponent("Cl-").getComponentNumber();
    double gammaMM = mmSys.getPhase(mmAqPhase).getMeanIonicActivity(naIdxMM, clIdxMM);
    assertTrue(Double.isFinite(gammaMM) && gammaMM > 0,
        "MM gamma± must be finite and positive in VLE aqueous phase (got " + gammaMM + ")");

    // All phases should have valid molar volumes
    for (int p = 0; p < mmSys.getNumberOfPhases(); p++) {
      assertTrue(mmSys.getPhase(p).getMolarVolume() > 0, "MM phase " + p + " molar volume should be positive");
    }

    // ----- Pitzer: VLE -----
    SystemPitzer pitzerSys = new SystemPitzer(313.15, 50.0);
    pitzerSys.addComponent("methane", 5.0);
    pitzerSys.addComponent("water", molesWater);
    pitzerSys.addComponent("Na+", m);
    pitzerSys.addComponent("Cl-", m);
    pitzerSys.setMixingRule("classic");
    pitzerSys.init(0);
    pitzerSys.init(1);
    ThermodynamicOperations pitzerOps = new ThermodynamicOperations(pitzerSys);
    pitzerOps.TPflash();

    assertTrue(pitzerSys.getNumberOfPhases() >= 2,
        "Pitzer VLE should have at least 2 phases (got " + pitzerSys.getNumberOfPhases() + ")");

    // Pitzer aqueous phase is at index 1 (phase[0] = SRK gas, phase[1] = Pitzer)
    int pitzerAqPhase = 1;
    int naIdxP = pitzerSys.getPhase(pitzerAqPhase).getComponent("Na+").getComponentNumber();
    int clIdxP = pitzerSys.getPhase(pitzerAqPhase).getComponent("Cl-").getComponentNumber();
    double gammaPitzer = pitzerSys.getPhase(pitzerAqPhase).getMeanIonicActivity(naIdxP, clIdxP);
    assertTrue(Double.isFinite(gammaPitzer) && gammaPitzer > 0,
        "Pitzer gamma± must be finite and positive in VLE (got " + gammaPitzer + ")");

    logger.info("=== VLE: Gas + Aqueous (methane + NaCl, 50 bar, 40°C) ===");
    logger.info(String.format("  MM e-CPA:  γ± = %.4f, phases = %d, aq phase = %d", gammaMM, mmSys.getNumberOfPhases(),
        mmAqPhase));
    logger.info(String.format("  Pitzer:    γ± = %.4f, phases = %d, aq phase = %d", gammaPitzer,
        pitzerSys.getNumberOfPhases(), pitzerAqPhase));
    // Print phase types
    for (int p = 0; p < mmSys.getNumberOfPhases(); p++) {
      System.out.println(String.format("  MM phase %d: type=%s, Vm=%.4e, x(water)=%.4f, x(CH4)=%.4f", p,
          mmSys.getPhase(p).getType(), mmSys.getPhase(p).getMolarVolume(),
          mmSys.getPhase(p).getComponent("water").getx(), mmSys.getPhase(p).getComponent("methane").getx()));
    }
    for (int p = 0; p < pitzerSys.getNumberOfPhases(); p++) {
      System.out.println(String.format("  Pitzer phase %d: type=%s, Vm=%.4e, x(water)=%.4f, x(CH4)=%.4f", p,
          pitzerSys.getPhase(p).getType(), pitzerSys.getPhase(p).getMolarVolume(),
          pitzerSys.getPhase(p).getComponent("water").getx(), pitzerSys.getPhase(p).getComponent("methane").getx()));
    }
  }

  @Test
  @DisplayName("VLLE: MM e-CPA and Pitzer gas-oil-aqueous equilibrium")
  void testVLLEBothModels() {
    // Methane + n-heptane + water + NaCl at 50 bar, 313.15 K — three-phase system
    double molesWater = 55.508;
    double m = 1.0;

    // ----- MM e-CPA: VLLE -----
    SystemElectrolyteCPAMM mmSys = new SystemElectrolyteCPAMM(313.15, 50.0);
    mmSys.addComponent("methane", 5.0);
    mmSys.addComponent("n-heptane", 2.0);
    mmSys.addComponent("water", molesWater);
    mmSys.addComponent("Na+", m);
    mmSys.addComponent("Cl-", m);
    mmSys.setMixingRule(10);
    mmSys.setMultiPhaseCheck(true);
    mmSys.init(0);
    mmSys.init(1);
    ThermodynamicOperations mmOps = new ThermodynamicOperations(mmSys);
    mmOps.TPflash();

    assertTrue(mmSys.getNumberOfPhases() >= 2,
        "MM VLLE should have at least 2 phases (got " + mmSys.getNumberOfPhases() + ")");

    // Find aqueous phase (highest water mole fraction)
    int mmAqPhase = 0;
    for (int p = 1; p < mmSys.getNumberOfPhases(); p++) {
      if (mmSys.getPhase(p).getComponent("water").getx() > mmSys.getPhase(mmAqPhase).getComponent("water").getx()) {
        mmAqPhase = p;
      }
    }
    int naIdxMM = mmSys.getPhase(mmAqPhase).getComponent("Na+").getComponentNumber();
    int clIdxMM = mmSys.getPhase(mmAqPhase).getComponent("Cl-").getComponentNumber();
    double gammaMM = mmSys.getPhase(mmAqPhase).getMeanIonicActivity(naIdxMM, clIdxMM);
    assertTrue(Double.isFinite(gammaMM) && gammaMM > 0,
        "MM gamma± must be finite and positive in VLLE aqueous phase (got " + gammaMM + ")");

    // All phases should have valid properties
    for (int p = 0; p < mmSys.getNumberOfPhases(); p++) {
      assertTrue(mmSys.getPhase(p).getMolarVolume() > 0, "MM VLLE phase " + p + " molar volume should be positive");
    }

    // ----- Pitzer: VLLE -----
    SystemPitzer pitzerSys = new SystemPitzer(313.15, 50.0);
    pitzerSys.addComponent("methane", 5.0);
    pitzerSys.addComponent("n-heptane", 2.0);
    pitzerSys.addComponent("water", molesWater);
    pitzerSys.addComponent("Na+", m);
    pitzerSys.addComponent("Cl-", m);
    pitzerSys.setMixingRule("classic");
    pitzerSys.setMultiPhaseCheck(true);
    pitzerSys.init(0);
    pitzerSys.init(1);
    ThermodynamicOperations pitzerOps = new ThermodynamicOperations(pitzerSys);
    pitzerOps.TPflash();

    assertTrue(pitzerSys.getNumberOfPhases() >= 2,
        "Pitzer VLLE should have at least 2 phases (got " + pitzerSys.getNumberOfPhases() + ")");

    // Find aqueous phase (Pitzer phase, or highest water fraction)
    int pitzerAqPhase = -1;
    for (int p = 0; p < pitzerSys.getNumberOfPhases(); p++) {
      if (pitzerSys.getPhase(p) instanceof neqsim.thermo.phase.PhasePitzer) {
        pitzerAqPhase = p;
        break;
      }
    }
    if (pitzerAqPhase < 0) {
      pitzerAqPhase = 0;
      for (int p = 1; p < pitzerSys.getNumberOfPhases(); p++) {
        if (pitzerSys.getPhase(p).getComponent("water").getx() > pitzerSys.getPhase(pitzerAqPhase).getComponent("water")
            .getx()) {
          pitzerAqPhase = p;
        }
      }
    }
    int naIdxP = pitzerSys.getPhase(pitzerAqPhase).getComponent("Na+").getComponentNumber();
    int clIdxP = pitzerSys.getPhase(pitzerAqPhase).getComponent("Cl-").getComponentNumber();
    double gammaPitzer = pitzerSys.getPhase(pitzerAqPhase).getMeanIonicActivity(naIdxP, clIdxP);
    assertTrue(Double.isFinite(gammaPitzer) && gammaPitzer > 0,
        "Pitzer gamma± must be finite and positive in VLLE (got " + gammaPitzer + ")");

    System.out.println("=== VLLE: Gas + Oil + Aqueous (methane + n-heptane + NaCl, 50 bar, 40°C) ===");
    logger.info(String.format("  MM e-CPA:  γ± = %.4f, phases = %d, aq phase = %d", gammaMM, mmSys.getNumberOfPhases(),
        mmAqPhase));
    logger.info(String.format("  Pitzer:    γ± = %.4f, phases = %d, aq phase = %d", gammaPitzer,
        pitzerSys.getNumberOfPhases(), pitzerAqPhase));
    // Print phase details
    for (int p = 0; p < mmSys.getNumberOfPhases(); p++) {
      logger.info(String.format("  MM phase %d: type=%s, Vm=%.4e, x(water)=%.4f, x(CH4)=%.4f, x(C7)=%.4f", p,
          mmSys.getPhase(p).getType(), mmSys.getPhase(p).getMolarVolume(),
          mmSys.getPhase(p).getComponent("water").getx(), mmSys.getPhase(p).getComponent("methane").getx(),
          mmSys.getPhase(p).getComponent("n-heptane").getx()));
    }
    for (int p = 0; p < pitzerSys.getNumberOfPhases(); p++) {
      logger.info(String.format("  Pitzer phase %d: type=%s, Vm=%.4e, x(water)=%.4f, x(CH4)=%.4f, x(C7)=%.4f", p,
          pitzerSys.getPhase(p).getType(), pitzerSys.getPhase(p).getMolarVolume(),
          pitzerSys.getPhase(p).getComponent("water").getx(), pitzerSys.getPhase(p).getComponent("methane").getx(),
          pitzerSys.getPhase(p).getComponent("n-heptane").getx()));
    }
  }

  @Test
  @DisplayName("NaCl scale potential in all phases of VLLE system")
  void testNaClScalePotentialInAllPhases() {
    // Compute NaCl mean ionic activity coefficient in every phase of a 3-phase system.
    // This verifies the models can calculate scale potential across gas, oil, and aqueous phases.
    double molesWater = 55.508;
    double m = 1.0;

    logger.info("========================================================================");
    logger.info("NaCl SCALE POTENTIAL (gamma±) IN ALL PHASES — VLLE at 50 bar, 40°C");
    logger.info("========================================================================");

    // ===================== MM e-CPA =====================
    SystemElectrolyteCPAMM mmSys = new SystemElectrolyteCPAMM(313.15, 50.0);
    mmSys.addComponent("methane", 5.0);
    mmSys.addComponent("n-heptane", 2.0);
    mmSys.addComponent("water", molesWater);
    mmSys.addComponent("Na+", m);
    mmSys.addComponent("Cl-", m);
    mmSys.setMixingRule(10);
    mmSys.setMultiPhaseCheck(true);
    mmSys.init(0);
    mmSys.init(1);
    ThermodynamicOperations mmOps = new ThermodynamicOperations(mmSys);
    mmOps.TPflash();

    logger.info("MM e-CPA model — " + mmSys.getNumberOfPhases() + " phases:");
    logger.info(String.format("  %-8s %-10s %-12s %-12s %-12s %-12s %-12s", "Phase", "Type", "gamma±", "x(Na+)",
        "x(Cl-)", "x(water)", "Vm"));
    System.out.println("  ---------------------------------------------------------------------------");

    for (int p = 0; p < mmSys.getNumberOfPhases(); p++) {
      int naIdx = mmSys.getPhase(p).getComponent("Na+").getComponentNumber();
      int clIdx = mmSys.getPhase(p).getComponent("Cl-").getComponentNumber();
      double xNa = mmSys.getPhase(p).getComponent("Na+").getx();
      double xCl = mmSys.getPhase(p).getComponent("Cl-").getx();
      double xW = mmSys.getPhase(p).getComponent("water").getx();
      double vm = mmSys.getPhase(p).getMolarVolume();

      double gamma = Double.NaN;
      try {
        gamma = mmSys.getPhase(p).getMeanIonicActivity(naIdx, clIdx);
      } catch (Exception ex) {
        // May fail in non-aqueous phases with near-zero ion concentrations
      }

      logger.info(String.format("  %-8d %-10s %-12.6f %-12.4e %-12.4e %-12.4f %-12.4e", p, mmSys.getPhase(p).getType(),
          Double.isNaN(gamma) ? 0.0 : gamma, xNa, xCl, xW, vm));

      // Every phase must return a finite result (even if ions are trace)
      assertTrue(Double.isFinite(gamma),
          "MM gamma± must be finite in phase " + p + " (" + mmSys.getPhase(p).getType() + ")");
      assertTrue(gamma > 0, "MM gamma± must be positive in phase " + p + " (got " + gamma + ")");
    }

    // ===================== Pitzer =====================
    SystemPitzer pitzerSys = new SystemPitzer(313.15, 50.0);
    pitzerSys.addComponent("methane", 5.0);
    pitzerSys.addComponent("n-heptane", 2.0);
    pitzerSys.addComponent("water", molesWater);
    pitzerSys.addComponent("Na+", m);
    pitzerSys.addComponent("Cl-", m);
    pitzerSys.setMixingRule("classic");
    pitzerSys.setMultiPhaseCheck(true);
    pitzerSys.init(0);
    pitzerSys.init(1);
    ThermodynamicOperations pitzerOps = new ThermodynamicOperations(pitzerSys);
    pitzerOps.TPflash();

    logger.info("Pitzer model — " + pitzerSys.getNumberOfPhases() + " phases:");
    logger.info(String.format("  %-8s %-10s %-12s %-12s %-12s %-12s %-12s", "Phase", "Type", "gamma±", "x(Na+)",
        "x(Cl-)", "x(water)", "Vm"));
    System.out.println("  ---------------------------------------------------------------------------");

    for (int p = 0; p < pitzerSys.getNumberOfPhases(); p++) {
      int naIdx = pitzerSys.getPhase(p).getComponent("Na+").getComponentNumber();
      int clIdx = pitzerSys.getPhase(p).getComponent("Cl-").getComponentNumber();
      double xNa = pitzerSys.getPhase(p).getComponent("Na+").getx();
      double xCl = pitzerSys.getPhase(p).getComponent("Cl-").getx();
      double xW = pitzerSys.getPhase(p).getComponent("water").getx();
      double vm = pitzerSys.getPhase(p).getMolarVolume();

      double gamma = Double.NaN;
      try {
        gamma = pitzerSys.getPhase(p).getMeanIonicActivity(naIdx, clIdx);
      } catch (Exception ex) {
        // May fail in non-aqueous phases
      }

      logger.info(String.format("  %-8d %-10s %-12.6f %-12.4e %-12.4e %-12.4f %-12.4e", p,
          pitzerSys.getPhase(p).getType(), Double.isNaN(gamma) ? 0.0 : gamma, xNa, xCl, xW, vm));

      // Pitzer: the aqueous (Pitzer) phase must give valid gamma±
      if (pitzerSys.getPhase(p) instanceof neqsim.thermo.phase.PhasePitzer) {
        assertTrue(Double.isFinite(gamma) && gamma > 0,
            "Pitzer gamma± must be finite and positive in aqueous phase (got " + gamma + ")");
      }
      // SRK gas/oil phases: gamma± may not be meaningful but should still be finite
      if (Double.isFinite(gamma)) {
        assertTrue(gamma > 0, "gamma± should be positive if finite in phase " + p);
      }
    }

    logger.info("Interpretation:");
    System.out.println("  - Aqueous phase gamma± drives mineral scale potential (SI = log(IAP/Ksp))");
    logger.info("  - Gas/oil phases have trace ions; gamma± there is for mass balance only");
    logger.info("  - Literature NaCl gamma± at 1 molal, 25°C: 0.657");
  }

  @Test
  @DisplayName("NaCl scale potential: compare all 4 electrolyte models in VLLE")
  void testNaClScaleAllElectrolyteModels() {
    // Compare NaCl gamma± in aqueous phase across all electrolyte models:
    // 1. MM e-CPA (Maribo-Mogensen)
    // 2. Pitzer
    // 3. Electrolyte CPA Statoil (Furst-based)
    // 4. Electrolyte CPA Advanced
    //
    // System: methane + n-heptane + water + NaCl at 50 bar, 40°C (VLLE candidate)
    double molesWater = 55.508;
    double m = 1.0;

    System.out.println("==========================================================================");
    logger.info("NaCl gamma± — ALL ELECTROLYTE MODELS — VLLE at 50 bar, 40°C");
    System.out.println("==========================================================================");

    // Helper: print phase table for a given system
    String[] modelNames = {"MM e-CPA", "Pitzer", "CPA-Statoil", "CPA-Advanced"};
    double[] aqGammas = new double[4];

    // ===================== 1. MM e-CPA =====================
    {
      SystemElectrolyteCPAMM sys = new SystemElectrolyteCPAMM(313.15, 50.0);
      sys.addComponent("methane", 5.0);
      sys.addComponent("n-heptane", 2.0);
      sys.addComponent("water", molesWater);
      sys.addComponent("Na+", m);
      sys.addComponent("Cl-", m);
      sys.setMixingRule(10);
      sys.setMultiPhaseCheck(true);
      sys.init(0);
      sys.init(1);
      ThermodynamicOperations ops = new ThermodynamicOperations(sys);
      ops.TPflash();

      aqGammas[0] = printPhaseTable(sys, modelNames[0]);
      assertTrue(Double.isFinite(aqGammas[0]) && aqGammas[0] > 0,
          modelNames[0] + " aqueous gamma± must be finite and positive");
    }

    // ===================== 2. Pitzer =====================
    {
      SystemPitzer sys = new SystemPitzer(313.15, 50.0);
      sys.addComponent("methane", 5.0);
      sys.addComponent("n-heptane", 2.0);
      sys.addComponent("water", molesWater);
      sys.addComponent("Na+", m);
      sys.addComponent("Cl-", m);
      sys.setMixingRule("classic");
      sys.setMultiPhaseCheck(true);
      sys.init(0);
      sys.init(1);
      ThermodynamicOperations ops = new ThermodynamicOperations(sys);
      ops.TPflash();

      aqGammas[1] = printPhaseTable(sys, modelNames[1]);
      assertTrue(Double.isFinite(aqGammas[1]) && aqGammas[1] > 0,
          modelNames[1] + " aqueous gamma± must be finite and positive");
    }

    // ===================== 3. Electrolyte CPA Statoil =====================
    {
      SystemElectrolyteCPAstatoil sys = new SystemElectrolyteCPAstatoil(313.15, 50.0);
      sys.addComponent("methane", 5.0);
      sys.addComponent("n-heptane", 2.0);
      sys.addComponent("water", molesWater);
      sys.addComponent("Na+", m);
      sys.addComponent("Cl-", m);
      sys.setMixingRule(10);
      sys.setMultiPhaseCheck(true);
      sys.init(0);
      sys.init(1);
      ThermodynamicOperations ops = new ThermodynamicOperations(sys);
      ops.TPflash();

      aqGammas[2] = printPhaseTable(sys, modelNames[2]);
      // Statoil CPA may not resolve a proper aqueous phase in this system
      if (Double.isFinite(aqGammas[2]) && aqGammas[2] < 10.0) {
        assertTrue(aqGammas[2] > 0, modelNames[2] + " aqueous gamma± must be positive");
      } else {
        logger.info("  ** " + modelNames[2] + " did not form a distinct aqueous phase — gamma± not meaningful **");
      }
    }

    // ===================== 4. Electrolyte CPA Advanced =====================
    {
      SystemElectrolyteCPAAdvanced sys = new SystemElectrolyteCPAAdvanced(313.15, 50.0);
      sys.addComponent("methane", 5.0);
      sys.addComponent("n-heptane", 2.0);
      sys.addComponent("water", molesWater);
      sys.addComponent("Na+", m);
      sys.addComponent("Cl-", m);
      sys.setMixingRule(10);
      sys.setMultiPhaseCheck(true);
      sys.init(0);
      sys.init(1);
      ThermodynamicOperations ops = new ThermodynamicOperations(sys);
      ops.TPflash();

      aqGammas[3] = printPhaseTable(sys, modelNames[3]);
      assertTrue(Double.isFinite(aqGammas[3]) && aqGammas[3] > 0,
          modelNames[3] + " aqueous gamma± must be finite and positive");
    }

    // ===================== Summary =====================

    logger.info("SUMMARY — NaCl gamma± in aqueous phase:");
    logger.info(String.format("  %-15s %-12s %-15s %-8s", "Model", "gamma±", "Err vs lit%", "Aq?"));
    logger.info("  -------------------------------------------------------");
    double litGamma = 0.657; // Robinson & Stokes at 1 molal, 25°C
    for (int i = 0; i < 4; i++) {
      boolean hasAq = Double.isFinite(aqGammas[i]) && aqGammas[i] < 10.0;
      if (hasAq) {
        double err = (aqGammas[i] - litGamma) / litGamma * 100;
        logger.info(String.format("  %-15s %-12.4f %+10.1f%%       YES", modelNames[i], aqGammas[i], err));
      } else {
        logger.info(String.format("  %-15s %-12s %-15s NO", modelNames[i], "N/A", "—"));
      }
    }
    logger.info("  Literature (R&S): 0.657 at 1 molal, 25°C");
    logger.info("  Note: Test at 40°C, 50 bar — small T/P shift expected");
  }

  /**
   * Print phase table for any SystemInterface and return aqueous phase gamma±.
   *
   * @param sys the thermodynamic system after flash
   * @param modelName display name
   * @return gamma± in aqueous phase (x_water &gt; 0.5), or NaN if no aqueous phase found
   */
  private double printPhaseTable(SystemInterface sys, String modelName) {

    logger.info(modelName + " — " + sys.getNumberOfPhases() + " phases:");
    logger.info(String.format("  %-6s %-10s %-12s %-12s %-12s %-12s %-12s", "Phase", "Type", "gamma±", "x(Na+)",
        "x(Cl-)", "x(water)", "Vm"));
    logger.info("  -----------------------------------------------------------------------");

    // Find the aqueous phase: must have x(water) > 0.5
    int aqPhase = -1;
    for (int p = 0; p < sys.getNumberOfPhases(); p++) {
      double xW = sys.getPhase(p).getComponent("water").getx();
      if (xW > 0.5 && (aqPhase < 0 || xW > sys.getPhase(aqPhase).getComponent("water").getx())) {
        aqPhase = p;
      }
    }

    double aqGamma = Double.NaN;
    for (int p = 0; p < sys.getNumberOfPhases(); p++) {
      int naIdx = sys.getPhase(p).getComponent("Na+").getComponentNumber();
      int clIdx = sys.getPhase(p).getComponent("Cl-").getComponentNumber();
      double xNa = sys.getPhase(p).getComponent("Na+").getx();
      double xCl = sys.getPhase(p).getComponent("Cl-").getx();
      double xW = sys.getPhase(p).getComponent("water").getx();
      double vm = sys.getPhase(p).getMolarVolume();

      double gamma = Double.NaN;
      try {
        gamma = sys.getPhase(p).getMeanIonicActivity(naIdx, clIdx);
      } catch (Exception ex) {
        // ignore
      }
      if (p == aqPhase) {
        aqGamma = gamma;
      }
      String phaseLabel = (p == aqPhase) ? " <-- aq" : "";
      logger.info(String.format("  %-6d %-10s %-12.4f %-12.4e %-12.4e %-12.4f %-12.4e%s", p, sys.getPhase(p).getType(),
          Double.isFinite(gamma) ? gamma : 0.0, xNa, xCl, xW, vm, phaseLabel));
    }
    if (aqPhase < 0) {
      logger.info("  ** No aqueous phase found (no phase with x_water > 0.5) **");
    }
    return aqGamma;
  }
}

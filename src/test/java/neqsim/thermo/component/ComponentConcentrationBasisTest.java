package neqsim.thermo.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import neqsim.thermo.phase.PhaseDesmukhMather;
import neqsim.thermo.phase.PhaseElectrolyteCPAstatoil;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePitzer;
import neqsim.thermo.phase.PhaseSrkEos;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks explicit concentration bases independently of density and legacy activity-model dispatch.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ComponentConcentrationBasisTest {
  private static final double WATER_MOLAR_MASS = 0.01801528;
  private static final double NA_MOLAR_MASS = 0.02298977;
  private static final double CL_MOLAR_MASS = 0.035453;
  private static final double CO2_MOLAR_MASS = 0.0440095;

  /**
   * Uses an analytical one-kilogram water inventory, with no physical-property initialization.
   *
   * @param saltMolality NaCl moles per kilogram water
   */
  @ParameterizedTest
  @ValueSource(doubles = {0.0, 1.0, 3.0, 6.0})
  void separatesWaterAndSolutionMass(double saltMolality) {
    PhaseInterface phase = inventory(new PhaseElectrolyteCPAstatoil(), saltMolality);
    ComponentInterface co2 = phase.getComponent("CO2");
    double solutionMass = 1.0 + saltMolality * (NA_MOLAR_MASS + CL_MOLAR_MASS) + 0.1 * CO2_MOLAR_MASS;
    assertEquals(0.1, co2.getMolalityPerKgWater(phase), 1.0e-14);
    assertEquals(0.1 / solutionMass, co2.getMolesPerKgSolution(phase), 1.0e-14);
    assertEquals(saltMolality, phase.getComponent("Na+").getMolalityPerKgWater(phase), 1.0e-13);
  }

  /** Distinguishes water, cosolvent and dissolved salt mass in a mixed divalent brine. */
  @Test
  void mixedSaltAndMegDoNotCountAsWater() {
    PhaseInterface phase = inventory(new PhaseElectrolyteCPAstatoil(), 3.0);
    addInventory(phase, "Ca++", 0.5, 0.040078);
    phase.getComponent("Cl-").addMoles(1.0);
    addInventory(phase, "MEG", 0.5 / 0.06206784, 0.06206784);
    double solutionMass = 1.0 + 3.0 * NA_MOLAR_MASS + 4.0 * CL_MOLAR_MASS + 0.5 * 0.040078 + 0.5 + 0.1 * CO2_MOLAR_MASS;
    assertEquals(0.1, phase.getComponent("CO2").getMolalityPerKgWater(phase), 1.0e-14);
    assertEquals(0.1 / solutionMass, phase.getComponent("CO2").getMolesPerKgSolution(phase), 1.0e-14);
    assertEquals(0.5, phase.getComponent("Ca++").getMolalityPerKgWater(phase), 1.0e-14);
  }

  /** The supplied phase owns both inventories, including when queried with a component from the original clone. */
  @Test
  void followsChangedInventoryAndCloneWithoutCachedFractions() {
    PhaseInterface original = inventory(new PhaseElectrolyteCPAstatoil(), 1.0);
    ComponentInterface originalCo2 = original.getComponent("CO2");
    PhaseInterface clone = original.clone();
    clone.getComponent("water").addMoles(-0.5 / WATER_MOLAR_MASS);
    clone.getComponent("CO2").addMoles(0.1);
    assertEquals(0.4, clone.getComponent("CO2").getMolalityPerKgWater(clone), 1.0e-14);
    assertEquals(0.4, originalCo2.getMolalityPerKgWater(clone), 1.0e-14);
    assertEquals(0.1, originalCo2.getMolalityPerKgWater(original), 1.0e-14);
    assertEquals(0.2 / (0.5 + NA_MOLAR_MASS + CL_MOLAR_MASS + 0.2 * CO2_MOLAR_MASS),
        originalCo2.getMolesPerKgSolution(clone), 1.0e-14);
  }

  /** Invalid and water-free phases have explicit failure semantics, while a zero solute returns zero. */
  @Test
  void rejectsUndefinedBasesAndAllowsZeroSolute() {
    PhaseInterface phase = inventory(new PhaseElectrolyteCPAstatoil(), 0.0);
    ComponentInterface co2 = phase.getComponent("CO2");
    phase.getComponent("CO2").addMoles(-0.1);
    assertEquals(0.0, co2.getMolalityPerKgWater(phase));
    assertEquals(0.0, co2.getMolesPerKgSolution(phase));
    assertThrows(IllegalArgumentException.class, () -> co2.getMolalityPerKgWater(null));
    assertThrows(IllegalArgumentException.class, () -> co2.getMolesPerKgSolution(null));
    phase.getComponent("water").addMoles(-1.0 / WATER_MOLAR_MASS);
    assertThrows(IllegalStateException.class, () -> co2.getMolalityPerKgWater(phase));
    assertThrows(IllegalStateException.class, () -> co2.getMolesPerKgSolution(phase));
    phase.getComponent("water").addMoles(Double.NaN);
    assertThrows(IllegalStateException.class, () -> co2.getMolalityPerKgWater(phase));
    assertThrows(IllegalStateException.class, () -> co2.getMolesPerKgSolution(phase));
    PhaseInterface dry = new PhaseSrkEos();
    addInventory(dry, "methane", 2.0, 0.016043);
    assertThrows(IllegalArgumentException.class, () -> dry.getComponent("methane").getMolalityPerKgWater(dry));
    assertEquals(1.0 / 0.016043, dry.getComponent("methane").getMolesPerKgSolution(dry), 1.0e-12);
    assertThrows(IllegalArgumentException.class, () -> co2.getMolesPerKgSolution(dry));
  }

  /** Pitzer retains water-basis legacy dispatch; mixed-solvent Deshmukh-Mather keeps its own solvent basis. */
  @Test
  void preservesActivityModelStandardStates() {
    PhasePitzer pitzer = (PhasePitzer) inventory(new PhasePitzer(), 3.0);
    addInventory(pitzer, "MEG", 0.5 / 0.06206784, 0.06206784);
    assertEquals(0.1, pitzer.getComponent("CO2").getMolality(pitzer), 1.0e-14);
    assertEquals(0.1, pitzer.getComponent("CO2").getMolalityPerKgWater(pitzer), 1.0e-14);

    PhaseDesmukhMather amine = (PhaseDesmukhMather) inventory(new PhaseDesmukhMather(), 0.0);
    addInventory(amine, "MDEA", 0.5 / 0.119163, 0.119163);
    assertEquals("solvent", amine.getComponent("MDEA").getReferenceStateType());
    assertEquals(1.5, amine.getSolventWeight(), 1.0e-14);
    assertEquals(0.1 / 1.5, amine.getComponent("CO2").getMolality(amine), 1.0e-14);
    assertEquals(0.1, amine.getComponent("CO2").getMolalityPerKgWater(amine), 1.0e-14);
  }

  /**
   * Checks actual electrolyte CPA flashes, water transfer, legacy values, and nearby cloned states.
   *
   * @param saltMoles NaCl moles in the feed
   */
  @ParameterizedTest
  @ValueSource(doubles = {0.0, 1.0, 3.0, 6.0})
  void flashedBrineUsesRemainingWaterAndPreservesLegacyConcentration(double saltMoles) {
    SystemElectrolyteCPAstatoil fluid = new SystemElectrolyteCPAstatoil(323.15, 50.0);
    fluid.addComponent("CO2", 2.0);
    fluid.addComponent("water", 55.508);
    fluid.addComponent("Na+", saltMoles);
    fluid.addComponent("Cl-", saltMoles);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    assertFlashedInventory(fluid);
    SystemInterface clone = fluid.clone();
    clone.setTemperature(333.15);
    new ThermodynamicOperations(clone).TPflash();
    assertFlashedInventory(clone);
    assertEquals(323.15, fluid.getTemperature(), 1.0e-12);
  }

  /** A flashed mixed-salt/MEG phase still uses only its remaining water as solvent mass. */
  @Test
  void flashedMixedSaltAndMegUseRemainingWater() {
    SystemElectrolyteCPAstatoil fluid = new SystemElectrolyteCPAstatoil(323.15, 50.0);
    fluid.addComponent("CO2", 2.0);
    fluid.addComponent("water", 55.508);
    fluid.addComponent("Na+", 1.0);
    fluid.addComponent("Ca++", 0.1);
    fluid.addComponent("Cl-", 1.2);
    fluid.addComponent("MEG", 3.0);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    assertFlashedInventory(fluid);
    PhaseInterface aqueous = fluid.getPhase("aqueous");
    double waterMass = aqueous.getComponent("water").getNumberOfMolesInPhase()
        * aqueous.getComponent("water").getMolarMass();
    assertTrue(aqueous.getComponent("MEG").getNumberOfMolesInPhase() > 2.9);
    assertEquals(0.1 / waterMass, aqueous.getComponent("Ca++").getMolalityPerKgWater(aqueous), 1.0e-9);
  }

  /** Molecular CO2 remains distinct from bicarbonate and carbonate after an ordinary reactive Pitzer flash. */
  @Test
  void reactiveMolecularMolalityDoesNotIncludeBoundCarbon() {
    SystemPitzer fluid = new SystemPitzer(313.15, 50.0);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("CO2", 0.5);
    fluid.addComponent("water", 55.5);
    fluid.addComponent("Na+", 0.5);
    fluid.addComponent("Cl-", 0.5);
    fluid.chemicalReactionInit();
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    PhaseInterface aqueous = fluid.getPhase("aqueous");
    double molecular = aqueous.getComponent("CO2").getMolalityPerKgWater(aqueous);
    double bicarbonate = aqueous.getComponent("HCO3-").getMolalityPerKgWater(aqueous);
    double carbonate = aqueous.getComponent("CO3--").getMolalityPerKgWater(aqueous);
    assertTrue(molecular > 0.0 && bicarbonate > 0.0 && carbonate >= 0.0);
    assertTrue(molecular + bicarbonate + carbonate > molecular);
    assertEquals(aqueous.getComponent("CO2").getMolality(aqueous), molecular, 1.0e-12);
    assertTrue(fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() < 3.0e-6);
    assertTrue(fluid.getChemicalReactionOperations().getNormalizedReactivePhaseChargeResidual() < 1.0e-12);
  }

  /**
   * Checks phase-local masses and a legacy value using the EOS result rather than a feed conversion.
   *
   * @param fluid flashed gas-brine fluid
   */
  private static void assertFlashedInventory(SystemInterface fluid) {
    PhaseInterface aqueous = fluid.getPhase("aqueous");
    ComponentInterface water = aqueous.getComponent("water");
    ComponentInterface co2 = aqueous.getComponent("CO2");
    double waterMoles = water.getNumberOfMolesInPhase();
    double gasWater = fluid.getPhase("gas").getComponent("water").getNumberOfMolesInPhase();
    assertTrue(gasWater > 0.0);
    assertEquals(55.508, waterMoles + gasWater, 1.0e-9);
    double waterMass = waterMoles * water.getMolarMass();
    assertEquals(co2.getNumberOfMolesInPhase() / waterMass, co2.getMolalityPerKgWater(aqueous), 1.0e-12);
    assertTrue(co2.getMolalityPerKgWater(aqueous) > co2.getNumberOfMolesInPhase() / (55.508 * water.getMolarMass()));
    assertEquals(co2.getMolality(aqueous), co2.getMolesPerKgSolution(aqueous), 1.0e-10);
    assertTrue(co2.getMolalityPerKgWater(aqueous) > co2.getMolesPerKgSolution(aqueous));
  }

  /**
   * Builds a non-normalized inventory to prove that explicit mass bases require no property initialization.
   *
   * @param phase model-specific phase to populate
   * @param saltMolality NaCl moles in one kilogram water
   * @return populated phase
   */
  private static PhaseInterface inventory(PhaseInterface phase, double saltMolality) {
    addInventory(phase, "water", 1.0 / WATER_MOLAR_MASS, WATER_MOLAR_MASS);
    addInventory(phase, "CO2", 0.1, CO2_MOLAR_MASS);
    addInventory(phase, "Na+", saltMolality, NA_MOLAR_MASS);
    addInventory(phase, "Cl-", saltMolality, CL_MOLAR_MASS);
    return phase;
  }

  /**
   * Inserts an analytical inventory with an explicit molar mass in kg/mol.
   *
   * @param phase receiving phase
   * @param name component name
   * @param moles component moles
   * @param molarMass molar mass in kg/mol
   */
  private static void addInventory(PhaseInterface phase, String name, double moles, double molarMass) {
    phase.addComponent(name, moles, moles, phase.getNumberOfComponents());
    phase.getComponent(name).setMolarMass(molarMass);
  }
}

package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReaction;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionDataSource;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks the carbonate constants and the pH scale of reactive electrolyte CPA-MM (EvenSol/NeqSim-Colab issue 887).
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ElectrolyteCPAMMCarbonateSpeciationTest extends neqsim.NeqSimTest {
  /** Moles of water in one kilogram, which converts these constants between molality and mole fraction. */
  private static final double WATER_MOLES_PER_KG = 55.508;

  /** Both mole-fraction constants must agree with the independent PHREEQC molality constants of the Pitzer model. */
  @Test
  void carbonateConstantsAgreeWithIndependentMolalityData() {
    for (double temperature : new double[] {273.15, 298.15, 338.15, 363.15}) {
      SystemInterface cpa = carbonDioxideWater(new SystemElectrolyteCPAMM(temperature, 20.0));
      SystemInterface pitzer = carbonDioxideWater(new SystemPitzer(temperature, 20.0));
      for (String name : new String[] {"CO2water", "carbonate"}) {
        double molal = reaction(pitzer, name).getK(pitzer.getPhase(0));
        double moleFraction = reaction(cpa, name).getK(cpa.getPhase(0));
        assertEquals(Math.log10(molal / WATER_MOLES_PER_KG), Math.log10(moleFraction), 0.05, name + " " + temperature);
      }
    }
  }

  /** The carbonate correction must not change the other reactions or the table shared with other models. */
  @Test
  void otherReactionsAndTheSharedTableAreUnchanged() {
    SystemInterface cpaMM = acidGasWater(new SystemElectrolyteCPAMM(298.15, 10.0));
    SystemInterface standard = acidGasWater(new SystemElectrolyteCPAstatoil(298.15, 10.0));
    assertEquals(ChemicalReactionDataSource.CPA_MM, cpaMM.getChemicalReactionOperations().getReactionDataSource());
    assertEquals(ChemicalReactionDataSource.STANDARD, standard.getChemicalReactionOperations().getReactionDataSource());
    for (String name : new String[] {"waterreac", "water-H2S", "water-HS"}) {
      assertArrayEquals(reaction(standard, name).getEquilibriumConstantCoefficients(),
          reaction(cpaMM, name).getEquilibriumConstantCoefficients(), 0.0, name);
    }
    assertArrayEquals(new double[] {253.235548, -12865.665607, -39.440767, 0.0},
        reaction(standard, "CO2water").getEquilibriumConstantCoefficients(), 1.0e-12);
  }

  /** The gas, oil and bicarbonate brine of the issue had 2.2e-4 mol/kg H3O+, where Pitzer gives 2.8e-6 mol/kg. */
  @Test
  void bicarbonateBrineWithGasAndOilIsNoLongerTooAcidic() {
    SystemInterface cpa = gasOilBrine(new SystemElectrolyteCPAMM(338.15, 40.0), 10);
    new ThermodynamicOperations(cpa).reactiveTPflash();
    cpa.init(1);
    SystemInterface pitzer = gasOilBrine(new SystemPitzer(338.15, 40.0), 2);
    new ThermodynamicOperations(pitzer).TPflash();
    pitzer.init(1);

    double ratio = molality(cpa, "H3O+") / molality(pitzer, "H3O+");
    assertTrue(ratio > 0.5 && ratio < 2.0, "H3O+ ratio to Pitzer: " + ratio);
    double carbonateRatio = molality(cpa, "CO3--") / molality(pitzer, "CO3--");
    assertTrue(carbonateRatio > 0.3 && carbonateRatio < 3.0, "CO3-- ratio to Pitzer: " + carbonateRatio);
    assertEquals(0.010, molality(cpa, "HCO3-"), 1.0e-4);
    assertTrue(cpa.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() <= 2.0e-6);
  }

  /** In dilute water the pH follows from pK1 = 6.352 alone, and the default pH is on the molality scale. */
  @Test
  void dilutePhAgreesWithTheFirstDissociationConstant() {
    SystemInterface fluid = carbonDioxideWater(new SystemElectrolyteCPAMM(298.15, 20.0));
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    PhaseInterface aqueous = fluid.getPhase("aqueous");
    double expected = 0.5 * (6.352 - Math.log10(molality(fluid, "CO2")));

    assertEquals(expected, aqueous.getpH(), 0.05);
    assertEquals(aqueous.getpH("molality"), aqueous.getpH(), 1.0e-3);
    assertEquals(aqueous.getpH(), fluid.clone().getPhase("aqueous").getpH(), 1.0e-9);
  }

  /**
   * Adds 1 mmol CO2 to one kilogram of water and initializes the reactions.
   *
   * @param fluid empty electrolyte fluid
   * @return the same fluid with initialized reactions
   */
  private static SystemInterface carbonDioxideWater(SystemInterface fluid) {
    fluid.addComponent("CO2", 0.001);
    fluid.addComponent("water", WATER_MOLES_PER_KG);
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    return fluid;
  }

  /**
   * Adds CO2, H2S and water and initializes the reactions.
   *
   * @param fluid empty electrolyte fluid
   * @return the same fluid with initialized reactions
   */
  private static SystemInterface acidGasWater(SystemInterface fluid) {
    fluid.addComponent("CO2", 0.01);
    fluid.addComponent("H2S", 0.01);
    fluid.addComponent("water", WATER_MOLES_PER_KG);
    fluid.chemicalReactionInit();
    return fluid;
  }

  /**
   * Adds the synthetic gas, oil and brine of the issue and initializes the reactions.
   *
   * @param fluid empty electrolyte fluid
   * @param mixingRule mixing rule number of the model
   * @return the same fluid, ready for a flash
   */
  private static SystemInterface gasOilBrine(SystemInterface fluid, int mixingRule) {
    String[] names = {"methane", "CO2", "ethane", "propane", "n-heptane", "nC10", "water", "Na+", "K+", "Ca++", "Cl-",
        "HCO3-", "SO4--"};
    double[] moles = {8.0, 0.6, 0.6, 0.5, 2.0, 3.0, WATER_MOLES_PER_KG, 0.87, 0.01, 0.055, 0.9794, 0.01, 0.0003};
    for (int index = 0; index < names.length; index++) {
      fluid.addComponent(names[index], moles[index]);
    }
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule(mixingRule);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Finds an active reaction by name.
   *
   * @param fluid fluid with initialized reactions
   * @param name database reaction name
   * @return the active reaction
   */
  private static ChemicalReaction reaction(SystemInterface fluid, String name) {
    return fluid.getChemicalReactionOperations().getReactionList().getReaction(name);
  }

  /**
   * Calculates the molality of a species in the aqueous phase.
   *
   * @param fluid flashed fluid
   * @param name species name
   * @return moles per kilogram of water
   */
  private static double molality(SystemInterface fluid, String name) {
    PhaseInterface aqueous = fluid.getPhase("aqueous");
    return aqueous.getComponent(name).getMolalityPerKgWater(aqueous);
  }
}

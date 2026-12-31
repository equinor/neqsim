package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Concentration scales of activity coefficients and pH.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ActivityCoefficientScaleTest {
  private static final double WATER_MOLES_PER_KG = 55.508;
  private static PhaseInterface pitzerCarbonateBrine;

  /** Solves one reactive Pitzer brine for the pH checks. */
  @BeforeAll
  static void solvePitzerBrine() {
    SystemInterface fluid = new SystemPitzer(343.15, 2.0);
    fluid.addComponent("methane", 8.0);
    fluid.addComponent("CO2", 2.0);
    fluid.addComponent("water", WATER_MOLES_PER_KG);
    fluid.addComponent("Na+", 1.0);
    fluid.addComponent("Ca++", 0.05);
    fluid.addComponent("Cl-", 1.09);
    fluid.addComponent("HCO3-", 0.01);
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule("classic");
    pitzerCarbonateBrine = flashAqueous(fluid);
  }

  /**
   * A dilute ion must have a molal coefficient near the Debye-Hueckel limit, not 1/55.5 of it.
   *
   * @param molality NaCl molality in mol/kg water
   */
  @ParameterizedTest
  @ValueSource(doubles = {0.001, 0.1, 2.0})
  void ionScalesAgreeWithMeanIonicActivity(double molality) {
    for (SystemInterface fluid : new SystemInterface[] {new SystemElectrolyteCPAMM(298.15, 1.01325),
        new SystemElectrolyteCPAstatoil(298.15, 1.01325)}) {
      fluid.addComponent("water", WATER_MOLES_PER_KG);
      fluid.addComponent("Na+", molality);
      fluid.addComponent("Cl-", molality);
      fluid.createDatabase(true);
      fluid.setMixingRule(10);
      PhaseInterface brine = flashAqueous(fluid);
      int sodium = index(brine, "Na+");
      int chloride = index(brine, "Cl-");

      for (String scale : new String[] {"molality", "molarity"}) {
        double meanCoefficient = Math
            .sqrt(brine.getActivityCoefficient(sodium, scale) * brine.getActivityCoefficient(chloride, scale));
        assertEquals(brine.getMolalMeanIonicActivity(sodium, chloride), meanCoefficient, 1.0e-10, scale);
      }
      if (molality < 0.01) {
        assertEquals(0.965, brine.getActivityCoefficient(sodium, "molality"), 0.003);
      }
    }
  }

  /** Water and glycol refer to the pure liquid, and the molal scale must not change their activity. */
  @Test
  void pureLiquidReferenceKeepsTheActivity() {
    SystemInterface fluid = new SystemSrkCPAstatoil(298.15, 1.01325);
    fluid.addComponent("water", 0.7);
    fluid.addComponent("MEG", 0.3);
    fluid.createDatabase(true);
    fluid.setMixingRule(10);
    PhaseInterface solution = flashAqueous(fluid);
    int glycol = index(solution, "MEG");
    double moleFraction = solution.getComponent(glycol).getx();
    double molality = moleFraction / (solution.getComponent("water").getx() * 0.018015);

    assertEquals("solvent", solution.getComponent(glycol).getReferenceStateType());
    assertEquals(moleFraction * solution.getActivityCoefficient(glycol),
        molality * solution.getActivityCoefficient(glycol, "molality"), 1.0e-5);
    assertEquals(solution.getActivityCoefficient(glycol), solution.getActivityCoefficient(glycol, "molefraction"), 0.0);
  }

  /** Without water there is no molality, so the mole fraction coefficient is returned. */
  @Test
  void phaseWithoutWaterKeepsMoleFractionScale() {
    SystemInterface fluid = new SystemSrkCPAstatoil(298.15, 1.01325);
    fluid.addComponent("MEG", 0.5);
    fluid.addComponent("methanol", 0.5);
    fluid.createDatabase(true);
    fluid.setMixingRule(10);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    PhaseInterface liquid = fluid.getPhase(0);

    assertEquals(liquid.getActivityCoefficient(0), liquid.getActivityCoefficient(0, "molality"), 0.0);
  }

  /** Pitzer coefficients are molal already; only the mole fraction scale needs a conversion. */
  @Test
  void pitzerCoefficientIsNativeOnTheMolalScale() {
    PhaseInterface brine = pitzerCarbonateBrine;
    int sodium = index(brine, "Na+");
    int water = index(brine, "water");
    double nativeCoefficient = brine.getActivityCoefficient(sodium);

    assertEquals(nativeCoefficient, brine.getActivityCoefficient(sodium, "molality"), 0.0);
    assertEquals(nativeCoefficient / brine.getComponent(water).getx(),
        brine.getActivityCoefficient(sodium, "molefraction"), 1.0e-14);
    assertEquals(brine.getActivityCoefficient(water), brine.getActivityCoefficient(water, "molefraction"), 0.0);
  }

  /** The default and the molal pH of a Pitzer brine are the pH of its hydronium molality. */
  @Test
  void pitzerPHUsesTheMolalStandardState() {
    PhaseInterface brine = pitzerCarbonateBrine;
    int hydronium = index(brine, "H3O+");
    double waterMass = brine.getComponent("water").getNumberOfMolesInPhase()
        * brine.getComponent("water").getMolarMass();
    double molality = brine.getComponent(hydronium).getNumberOfMolesInPhase() / waterMass;
    double expected = -Math.log10(brine.getActivityCoefficient(hydronium) * molality);

    assertEquals(expected, brine.getpH(), 1.0e-6);
    assertEquals(expected, brine.getpH("molality"), 1.0e-6);
    assertEquals(((PhasePitzer) brine).getPitzerPH(), brine.getpH(), 1.0e-12);
    // PHREEQC with pitzer.dat gives 6.35 at the same CO2 fugacity (EvenSol/NeqSim-Colab#909).
    assertEquals(6.35, brine.getpH(), 0.2);
  }

  /** The documented offset between the default mole fraction pH and the molal pH is log10(55.51). */
  @Tag("slow")
  @Test
  void electrolyteCpaPHScalesDifferByTheWaterMolality() {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(298.15, 1.01325);
    fluid.addComponent("CO2", 1.0);
    fluid.addComponent("water", 10.0);
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule(10);
    PhaseInterface water = flashAqueous(fluid);

    double offset = water.getpH() - water.getpH("molality");
    assertEquals(Math.log10(55.51), offset, 1.0e-3);
    double hydroniumMolality = water.getComponent("H3O+").getx()
        / (water.getComponent("water").getx() * water.getComponent("water").getMolarMass());
    assertTrue(Math.abs(water.getpH("molality") + Math.log10(hydroniumMolality)) < 0.05,
        "the coefficient of H3O+ is near 1 in carbonated water without salt");
  }

  private static PhaseInterface flashAqueous(SystemInterface fluid) {
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    return fluid.getPhase("aqueous");
  }

  private static int index(PhaseInterface phase, String component) {
    return phase.getComponent(component).getComponentNumber();
  }
}

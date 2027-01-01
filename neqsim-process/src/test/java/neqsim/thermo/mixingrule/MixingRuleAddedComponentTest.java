package neqsim.thermo.mixingrule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.phase.PhaseCPAInterface;
import neqsim.thermo.phase.PhaseEosInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPCSAFT;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemUMRCPAEoS;
import neqsim.thermo.system.SystemUMRPRUMCEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.database.NeqSimDataBase;

/**
 * Checks fluids that get a new component after the mixing rule is set and the fluid is flashed (Colab #1114).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class MixingRuleAddedComponentTest extends neqsim.NeqSimTest {
  /** Relative tolerance for two calculations that take the same path with the same parameters. */
  private static final double TOLERANCE = 1.0e-9;

  /**
   * A component added to a flashed fluid, or to its clone, must give the same result as a fluid that had it from the
   * start.
   *
   * @param model equation of state and mixing rule
   * @param cloned true to add the component to a clone of the flashed fluid
   */
  @ParameterizedTest
  @CsvSource({"SRK,false", "SRK,true", "SRK-T,false", "PR,false", "PR,true", "HV-NRTL,false", "HV-NRTL,true",
      "HV-UNIFAC,false", "HV-UNIFAC,true", "WS,false", "WS,true", "UMR-PRU,false", "UMR-PRU,true", "CPA,false",
      "CPA,true", "UMR-CPA,false", "UMR-CPA,true", "PC-SAFT,false", "PC-SAFT,true"})
  void addedComponentGivesSameResultAsNewFluid(String model, boolean cloned) {
    SystemInterface expected = baseFluid(model);
    expected.addComponent("ethane", 0.1);
    setRule(expected, model);
    flash(expected);

    SystemInterface original = baseFluid(model);
    setRule(original, model);
    flash(original);
    SystemInterface changed = cloned ? original.clone() : original;
    changed.addComponent("ethane", 0.1);
    flash(changed);

    assertSameFlash(expected, changed);
    if (cloned) {
      // The source fluid keeps its own components and can still be used.
      assertEquals(expected.getNumberOfComponents() - 1, original.getNumberOfComponents());
      flash(original);
    }
  }

  /** The case of the report: gas and a heavy oil fraction that get ethane and a new total flow rate. */
  @Test
  void reportedRiserFeedCanGetEthane() {
    SystemInterface fluid = new SystemSrkEos(298.15, 2.3);
    fluid.addComponent("nitrogen", 0.088);
    fluid.addComponent("methane", 0.017);
    fluid.addTBPfraction("Oil", 5.32, 0.220, 0.856);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    flash(fluid);

    SystemInterface changed = fluid.clone();
    changed.addComponent("ethane", 0.01);
    changed.setTotalFlowRate(1.174, "kg/sec");
    flash(changed);

    assertEquals(4, changed.getNumberOfComponents());
    assertEquals(1.174, changed.getFlowRate("kg/sec"), 1.0e-9);
    assertEquals(0.01 / 5.435, changed.getComponent("ethane").getz(), 1.0e-12);
    assertMaterialBalanceAndEquilibrium(changed);
  }

  /**
   * The rules for petroleum fractions need the final type of the new component, not the one it has while it is added.
   */
  @Test
  void addedPetroleumFractionGetsItsOwnInteractionWithNitrogenAndCo2() {
    SystemInterface fluid = new SystemSrkEos(298.15, 20.0);
    fluid.addComponent("nitrogen", 0.1);
    fluid.addComponent("CO2", 0.1);
    fluid.setMixingRule("classic");
    flash(fluid);
    fluid.addTBPfraction("Oil", 1.0, 0.220, 0.856);
    flash(fluid);

    EosMixingRulesInterface rule = ((PhaseEosInterface) fluid.getPhase(0)).getEosMixingRule();
    assertEquals(0.08, rule.getBinaryInteractionParameter(0, 2), 0.0);
    assertEquals(0.1, rule.getBinaryInteractionParameter(2, 1), 0.0);
  }

  /** Fitted parameters stay with their components, and a change in a clone does not reach the source fluid. */
  @Test
  void fittedParametersSurviveAndClonesStayIndependent() {
    SystemInterface fluid = baseFluid("SRK");
    fluid.setMixingRule("classic");
    fluid.setBinaryInteractionParameter("nitrogen", "methane", 0.1234);
    flash(fluid);
    EosMixingRulesInterface sourceRule = ((PhaseEosInterface) fluid.getPhase(0)).getEosMixingRule();

    SystemInterface changed = fluid.clone();
    changed.addComponent("CO2", 0.1);
    flash(changed);
    SystemInterface reference = baseFluid("SRK");
    reference.addComponent("CO2", 0.1);
    reference.setMixingRule("classic");
    for (int phase = 0; phase < changed.getNumberOfPhases(); phase++) {
      EosMixingRulesInterface rule = ((PhaseEosInterface) changed.getPhase(phase)).getEosMixingRule();
      assertEquals(0.1234, rule.getBinaryInteractionParameter(0, 1), 0.0);
      assertEquals(0.1234, rule.getBinaryInteractionParameter(1, 0), 0.0);
      double databaseValue = ((PhaseEosInterface) reference.getPhase(0)).getEosMixingRule()
          .getBinaryInteractionParameter(1, 3);
      assertTrue(databaseValue != 0.0);
      assertEquals(databaseValue, rule.getBinaryInteractionParameter(1, 3), 0.0);
    }

    changed.setBinaryInteractionParameter("nitrogen", "methane", 0.2);
    assertSame(sourceRule, ((PhaseEosInterface) fluid.getPhase(0)).getEosMixingRule());
    assertEquals(0.1234, sourceRule.getBinaryInteractionParameter(0, 1), 0.0);
    assertEquals(3, sourceRule.getBinaryInteractionParameters().length);
  }

  /**
   * Selecting a mixing rule on a clone must not replace the parameters of the source fluid.
   *
   * @param model equation of state and mixing rule
   */
  @ParameterizedTest
  @ValueSource(strings = {"SRK", "PR", "CPA"})
  void mixingRuleOfCloneDoesNotReplaceParametersOfSource(String model) {
    SystemInterface source = baseFluid(model);
    setRule(source, model);
    source.setBinaryInteractionParameter(0, 1, 0.1234);
    if ("CPA".equals(model)) {
      for (int phase = 0; phase < source.getMaxNumberOfPhases(); phase++) {
        ((PhaseCPAInterface) source.getPhase(phase)).setCrossAssociationParameters(1, 2, 15000.0, 0.02);
      }
    }
    flash(source);
    double density = source.getDensity("kg/m3");

    SystemInterface copy = source.clone();
    copy.addComponent("CO2", 0.1);
    setRule(copy, model);
    flash(copy);

    EosMixingRulesInterface rule = ((PhaseEosInterface) source.getPhase(0)).getEosMixingRule();
    assertEquals(0.1234, rule.getBinaryInteractionParameter(0, 1), 0.0);
    assertEquals(3, rule.getBinaryInteractionParameters().length);
    flash(source);
    assertEquals(density, source.getDensity("kg/m3"), 1.0e-7 * density);

    // Ethane takes the index that CO2 has in the copy, but it must get its own parameter.
    source.addComponent("ethane", 0.1);
    flash(source);
    SystemInterface reference = baseFluid(model);
    reference.addComponent("ethane", 0.1);
    setRule(reference, model);
    assertEquals(((PhaseEosInterface) reference.getPhase(0)).getEosMixingRule().getBinaryInteractionParameter(0, 3),
        ((PhaseEosInterface) source.getPhase(0)).getEosMixingRule().getBinaryInteractionParameter(0, 3), 0.0);
  }

  /** The example in section 2.5 of docs/thermo/mixing_rules_guide.md. */
  @Test
  void documentedExampleKeepsFittedParameter() {
    SystemInterface fluid = new SystemSrkEos(298.15, 20.0);
    fluid.addComponent("nitrogen", 0.2);
    fluid.addComponent("methane", 0.8);
    fluid.setMixingRule("classic");
    fluid.setBinaryInteractionParameter("nitrogen", "methane", 0.04);
    new ThermodynamicOperations(fluid).TPflash();

    SystemInterface richer = fluid.clone();
    richer.addComponent("ethane", 0.1);
    new ThermodynamicOperations(richer).TPflash();
    richer.initProperties();

    EosMixingRulesInterface rule = ((PhaseEosInterface) richer.getPhase(0)).getEosMixingRule();
    assertEquals(0.04, rule.getBinaryInteractionParameter(0, 1), 0.0);
    assertEquals(0.1 / 1.1, richer.getPhase(0).getComponent("ethane").getx(), 1.0e-12);
  }

  /** Huron-Vidal energy parameters and CPA directional and cross-association parameters are kept too. */
  @Test
  void fittedParametersOfOtherRulesSurvive() {
    SystemInterface huronVidal = baseFluid("HV-NRTL");
    setRule(huronVidal, "HV-NRTL");
    for (int phase = 0; phase < huronVidal.getMaxNumberOfPhases(); phase++) {
      ((HVMixingRulesInterface) ((PhaseEosInterface) huronVidal.getPhase(phase)).getEosMixingRule())
          .setHVDijParameter(0, 1, 2345.0);
    }
    flash(huronVidal);
    double configured = aqueousMethane(huronVidal);
    huronVidal.addComponent("ethane", 1.0e-8);
    flash(huronVidal);
    HVMixingRulesInterface extended = (HVMixingRulesInterface) ((PhaseEosInterface) huronVidal.getPhase(0))
        .getEosMixingRule();
    assertEquals(2345.0, extended.getHVDijParameter(0, 1), 0.0);
    // A trace of ethane must not change the solubility that follows from the fitted value.
    assertEquals(configured, aqueousMethane(huronVidal), 1.0e-5 * configured);

    SystemInterface cpa = baseFluid("CPA");
    cpa.setMixingRule(10);
    for (int phase = 0; phase < cpa.getMaxNumberOfPhases(); phase++) {
      EosMixingRulesInterface rule = ((PhaseEosInterface) cpa.getPhase(phase)).getEosMixingRule();
      rule.setBinaryInteractionParameterij(1, 2, -0.11);
      rule.setBinaryInteractionParameterijT1(1, 2, 0.0021);
      ((PhaseCPAInterface) cpa.getPhase(phase)).setCrossAssociationParameters(1, 2, 15000.0, 0.02);
    }
    flash(cpa);
    configured = aqueousMethane(cpa);
    cpa.addComponent("ethane", 1.0e-8);
    flash(cpa);
    EosMixingRulesInterface rule = ((PhaseEosInterface) cpa.getPhase(0)).getEosMixingRule();
    assertEquals(-0.11, rule.getBinaryInteractionParameterij(1, 2), 0.0);
    assertEquals(0.0021, rule.getBinaryInteractionParameterijT1(1, 2), 0.0);
    assertEquals(configured, aqueousMethane(cpa), 1.0e-5 * configured);
  }

  /** An associating component can be added without an amount and get the amount later. */
  @Test
  void associatingComponentCanStartWithZeroAmount() {
    SystemInterface expected = new SystemSrkCPAstatoil(298.15, 20.0);
    expected.addComponent("methane", 0.3);
    expected.addComponent("water", 0.5);
    expected.addComponent("MEG", 0.2);
    expected.setMixingRule(10);
    flash(expected);

    SystemInterface fluid = new SystemSrkCPAstatoil(298.15, 20.0);
    fluid.addComponent("methane", 0.3);
    fluid.addComponent("water", 0.5);
    fluid.setMixingRule(10);
    flash(fluid);
    fluid.addComponent("MEG", 0.0);
    flash(fluid);
    fluid.addComponent("MEG", 0.2);
    flash(fluid);
    assertSameFlash(expected, fluid);
  }

  /** Without a new component the configured rule object stays in use, so nothing is read again. */
  @Test
  void changedAmountsDoNotRebuildTheRule() {
    SystemInterface fluid = baseFluid("SRK");
    fluid.setMixingRule("classic");
    flash(fluid);
    EosMixingRulesInterface rule = ((PhaseEosInterface) fluid.getPhase(0)).getEosMixingRule();
    fluid.addComponent("methane", 0.2);
    flash(fluid);
    flash(fluid);
    assertSame(rule, ((PhaseEosInterface) fluid.getPhase(0)).getEosMixingRule());

    fluid.addComponent("ethane", 0.1);
    flash(fluid);
    EosMixingRulesInterface extended = ((PhaseEosInterface) fluid.getPhase(0)).getEosMixingRule();
    assertNotSame(rule, extended);
    flash(fluid);
    assertSame(extended, ((PhaseEosInterface) fluid.getPhase(0)).getEosMixingRule());
  }

  /** The rule without interactions reports zero for both parameters, also after another rule was in use. */
  @Test
  void ruleWithoutInteractionsHasZeroParameters() {
    SystemInterface fluid = baseFluid("SRK");
    fluid.setMixingRule("classic");
    fluid.setBinaryInteractionParameter(0, 1, 0.1234);
    fluid.setMixingRule(1);
    fluid.addComponent("ethane", 0.1);
    flash(fluid);
    EosMixingRulesInterface rule = ((PhaseEosInterface) fluid.getPhase(0)).getEosMixingRule();
    assertEquals(0.0, rule.getBinaryInteractionParameter(0, 1), 0.0);
    assertEquals(0.0, rule.getBinaryInteractionParameter(1, 3), 0.0);
    assertEquals(0.0, rule.getBinaryInteractionParameterT1(1, 3), 0.0);
  }

  /** In a standard cubic fluid, a removal before the next flash keeps every value with its own pair. */
  @Test
  void componentCanBeRemovedWhileAnotherIsNew() {
    SystemInterface fluid = baseFluid("SRK");
    fluid.setMixingRule("classic");
    fluid.setBinaryInteractionParameter(1, 2, 0.0567);
    flash(fluid);
    fluid.addComponent("CO2", 0.1);
    fluid.addComponent("ethane", 0.1);
    fluid.removeComponent("nitrogen");
    fluid.removeComponent("ethane");
    flash(fluid);

    EosMixingRulesInterface rule = ((PhaseEosInterface) fluid.getPhase(0)).getEosMixingRule();
    assertEquals(3, rule.getBinaryInteractionParameters().length);
    assertEquals(0.0567, rule.getBinaryInteractionParameter(0, 1), 0.0);
    // CO2 with the petroleum fraction
    assertEquals(0.1, rule.getBinaryInteractionParameter(1, 2), 0.0);
  }

  /** Models that do not compact their parameters on removal must not assign them to the wrong components. */
  @Test
  void lostComponentOrderIsReported() {
    SystemInterface fluid = baseFluid("CPA");
    fluid.setMixingRule(10);
    flash(fluid);
    fluid.removeComponent("methane");
    fluid.addComponent("ethane", 0.1);
    fluid.addComponent("propane", 0.1);
    IllegalStateException failure = assertThrows(IllegalStateException.class, () -> {
      fluid.init(0);
      fluid.init(1);
    });
    assertTrue(failure.getMessage().contains("setMixingRule(...)"));

    fluid.setMixingRule(10);
    flash(fluid);
    assertMaterialBalanceAndEquilibrium(fluid);
  }

  /** The ion parameters depend on all species, so CPA-MM asks for the mixing rule to be set again. */
  @Test
  void electrolyteCpaMmAsksForTheMixingRule() {
    SystemInterface fluid = new SystemElectrolyteCPAMM(298.15, 20.0);
    fluid.addComponent("methane", 0.2);
    fluid.addComponent("water", 1.0);
    fluid.addComponent("Na+", 0.02);
    fluid.addComponent("Cl-", 0.02);
    fluid.setMixingRule(10);
    fluid.init(0);
    fluid.init(1);
    fluid.addComponent("ethane", 0.1);
    fluid.init(0);
    IllegalStateException failure = assertThrows(IllegalStateException.class, () -> fluid.init(1));
    assertTrue(failure.getMessage().contains("setMixingRule(...)"));
  }

  /**
   * Temporary tables do not hold the new component, so its parameters must come from the main table.
   *
   * @param model equation of state and mixing rule
   */
  @ParameterizedTest
  @ValueSource(strings = {"SRK", "CPA"})
  void addedComponentUsesMainTableWhenTemporaryTablesAreOn(String model) {
    SystemInterface expected = baseFluid(model);
    expected.addComponent("methanol", 0.1);
    setRule(expected, model);
    flash(expected);

    boolean previous = NeqSimDataBase.createTemporaryTables();
    NeqSimDataBase.setCreateTemporaryTables(true);
    try {
      SystemInterface fluid = baseFluid(model);
      fluid.createDatabase(true);
      setRule(fluid, model);
      flash(fluid);
      fluid.addComponent("methanol", 0.1);
      flash(fluid);
      assertSameFlash(expected, fluid);
    } finally {
      NeqSimDataBase.setCreateTemporaryTables(previous);
    }
  }

  /**
   * Creates a fluid without ethane. The mixing rule is not set yet.
   *
   * @param model equation of state and mixing rule
   * @return new fluid at 25 °C and 20 bara
   */
  private static SystemInterface baseFluid(String model) {
    double temperature = 298.15;
    double pressure = 20.0;
    SystemInterface fluid;
    switch (model) {
    case "PR":
      fluid = new SystemPrEos(temperature, pressure);
      break;
    case "UMR-PRU":
      fluid = new SystemUMRPRUMCEos(temperature, pressure);
      break;
    case "CPA":
      fluid = new SystemSrkCPAstatoil(temperature, pressure);
      break;
    case "UMR-CPA":
      fluid = new SystemUMRCPAEoS(temperature, pressure);
      break;
    case "PC-SAFT":
      fluid = new SystemPCSAFT(temperature, pressure);
      break;
    default:
      fluid = new SystemSrkEos(temperature, pressure);
      break;
    }
    boolean hydrocarbons = model.startsWith("SRK") || "PR".equals(model) || "PC-SAFT".equals(model);
    if (hydrocarbons) {
      fluid.addComponent("nitrogen", 0.2);
      fluid.addComponent("methane", 0.3);
    } else {
      fluid.addComponent("methane", 0.3);
      fluid.addComponent("water", 0.4);
    }
    if ("CPA".equals(model)) {
      fluid.addComponent("MEG", 0.2);
    } else if (hydrocarbons && !"PC-SAFT".equals(model)) {
      fluid.addTBPfraction("Oil", 1.0, 0.220, 0.856);
    }
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Sets the mixing rule of a test model.
   *
   * @param fluid fluid with its components
   * @param model equation of state and mixing rule
   */
  private static void setRule(SystemInterface fluid, String model) {
    switch (model) {
    case "SRK-T":
      fluid.setMixingRule(8);
      break;
    case "HV-NRTL":
      fluid.setMixingRule(4);
      break;
    case "HV-UNIFAC":
      fluid.setMixingRule("HV", "UNIFAC");
      break;
    case "WS":
      fluid.setMixingRule(5);
      break;
    case "UMR-PRU":
    case "UMR-CPA":
      fluid.setMixingRule("HV", "UNIFAC_UMRPRU");
      break;
    case "CPA":
      fluid.setMixingRule(10);
      break;
    default:
      fluid.setMixingRule("classic");
      break;
    }
  }

  /**
   * Flashes a fluid and calculates all properties.
   *
   * @param fluid fluid to flash
   */
  private static void flash(SystemInterface fluid) {
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
  }

  /**
   * Finds the methane that is dissolved in the aqueous phase.
   *
   * @param fluid flashed fluid with an aqueous phase
   * @return mole fraction of methane
   */
  private static double aqueousMethane(SystemInterface fluid) {
    return fluid.getPhase("aqueous").getComponent("methane").getx();
  }

  /**
   * Compares phases, thermodynamic properties and transport properties of two flashed fluids.
   *
   * @param expected fluid that had all components from the start
   * @param actual fluid that got a component later
   */
  private static void assertSameFlash(SystemInterface expected, SystemInterface actual) {
    assertEquals(expected.getNumberOfPhases(), actual.getNumberOfPhases());
    for (int i = 0; i < expected.getNumberOfPhases(); i++) {
      PhaseInterface expectedPhase = expected.getPhase(i);
      PhaseInterface actualPhase = actual.getPhase(i);
      assertEquals(expectedPhase.getType(), actualPhase.getType());
      assertClose(expected.getBeta(i), actual.getBeta(i));
      assertClose(expectedPhase.getDensity("kg/m3"), actualPhase.getDensity("kg/m3"));
      assertClose(expectedPhase.getEnthalpy(), actualPhase.getEnthalpy());
      assertClose(expectedPhase.getEntropy(), actualPhase.getEntropy());
      assertClose(expectedPhase.getCp(), actualPhase.getCp());
      assertClose(expectedPhase.getViscosity("kg/msec"), actualPhase.getViscosity("kg/msec"));
      assertClose(expectedPhase.getThermalConductivity("W/mK"), actualPhase.getThermalConductivity("W/mK"));
      for (int component = 0; component < expected.getNumberOfComponents(); component++) {
        assertEquals(expectedPhase.getComponent(component).getComponentName(),
            actualPhase.getComponent(component).getComponentName());
        assertClose(expectedPhase.getComponent(component).getx(), actualPhase.getComponent(component).getx());
        assertEquals(expectedPhase.getComponent(component).getLogFugacityCoefficient(),
            actualPhase.getComponent(component).getLogFugacityCoefficient(), 1.0e-7);
      }
    }
  }

  /**
   * Compares two values with a relative tolerance.
   *
   * @param expected expected value
   * @param actual actual value
   */
  private static void assertClose(double expected, double actual) {
    assertTrue(Double.isFinite(actual));
    assertEquals(expected, actual, TOLERANCE * Math.max(1.0e-6, Math.abs(expected)));
  }

  /**
   * Checks that the phases hold the whole feed and that each component has the same fugacity in all phases.
   *
   * @param fluid flashed fluid with two or more phases
   */
  private static void assertMaterialBalanceAndEquilibrium(SystemInterface fluid) {
    assertTrue(fluid.getNumberOfPhases() > 1);
    for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
      double sum = 0.0;
      double firstFugacity = Math.log(fluid.getPhase(0).getComponent(component).getx())
          + fluid.getPhase(0).getComponent(component).getLogFugacityCoefficient();
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        sum += fluid.getBeta(phase) * fluid.getPhase(phase).getComponent(component).getx();
        double fugacity = Math.log(fluid.getPhase(phase).getComponent(component).getx())
            + fluid.getPhase(phase).getComponent(component).getLogFugacityCoefficient();
        assertEquals(firstFugacity, fugacity, 1.0e-6);
      }
      assertEquals(fluid.getPhase(0).getComponent(component).getz(), sum, 1.0e-9);
    }
  }
}

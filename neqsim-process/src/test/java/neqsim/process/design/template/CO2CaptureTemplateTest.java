package neqsim.process.design.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.design.ProcessBasis;
import neqsim.process.design.template.CO2CaptureTemplate.AmineType;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests the solvent composition and the circulation estimate of {@link CO2CaptureTemplate}.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
class CO2CaptureTemplateTest {
  private static final double GAS_RATE_KG_PER_HOUR = 100000.0;

  /**
   * Creates a design basis for 100 t/h of nitrogen with 10 mol% CO2. The fluid is not initialized, as in user scripts.
   *
   * @return design basis
   */
  private static ProcessBasis createBasis() {
    SystemInterface feed = new SystemSrkEos(313.15, 1.5);
    feed.addComponent("nitrogen", 0.9);
    feed.addComponent("CO2", 0.1);
    feed.setMixingRule("classic");
    ProcessBasis basis = new ProcessBasis();
    basis.setFeedFluid(feed);
    basis.setFeedPressure(1.5);
    basis.setFeedFlowRate(GAS_RATE_KG_PER_HOUR);
    return basis;
  }

  /**
   * Gets the lean amine stream of a new process.
   *
   * @param type amine type
   * @param basis design basis
   * @return lean amine stream
   */
  private static Stream createLeanAmine(AmineType type, ProcessBasis basis) {
    return (Stream) new CO2CaptureTemplate(type).create(basis).getUnit("Lean Amine");
  }

  /**
   * Calculates the mass of a component per mole of fluid.
   *
   * @param fluid fluid to read
   * @param name component name
   * @return mass in kg per mole of fluid, or zero when the component is absent
   */
  private static double massOf(SystemInterface fluid, String name) {
    return fluid.hasComponent(name) ? fluid.getComponent(name).getz() * fluid.getComponent(name).getMolarMass() : 0.0;
  }

  /**
   * Calculates the total amine mass fraction of the CO2-free solvent.
   *
   * @param fluid solvent
   * @return amine mass fraction
   */
  private static double amineMassFraction(SystemInterface fluid) {
    double amine = massOf(fluid, "MEA") + massOf(fluid, "DEA") + massOf(fluid, "MDEA") + massOf(fluid, "Piperazine");
    return amine / (amine + massOf(fluid, "water"));
  }

  /**
   * The lean amine stream must hold the requested mass fraction, for dilute and concentrated solvents too.
   *
   * @param type amine type
   */
  @ParameterizedTest
  @EnumSource(AmineType.class)
  void leanAmineHasTheRequestedMassFraction(AmineType type) {
    assertEquals(type.getTypicalConcentration(), amineMassFraction(createLeanAmine(type, createBasis()).getFluid()),
        1e-9);
    for (double requested : new double[] {0.01, 0.45, 0.90}) {
      ProcessBasis basis = createBasis();
      basis.setParameter("amineConcentration", requested);
      SystemInterface solvent = createLeanAmine(type, basis).getFluid();
      assertEquals(requested, amineMassFraction(solvent), 1e-9);
      assertEquals(0.001 / 1.001, solvent.getComponent("CO2").getz(), 1e-9);
    }
  }

  /** The default MDEA+PZ solvent has 35 wt% MDEA and 5 wt% piperazine. */
  @Test
  void promotedMdeaSplitsTheTotalAmineMass() {
    SystemInterface solvent = createLeanAmine(AmineType.MDEA_PZ, createBasis()).getFluid();
    double solventMass = massOf(solvent, "MDEA") + massOf(solvent, "Piperazine") + massOf(solvent, "water");
    assertEquals(0.35, massOf(solvent, "MDEA") / solventMass, 1e-9);
    assertEquals(0.05, massOf(solvent, "Piperazine") / solventMass, 1e-9);
  }

  /**
   * The circulation follows from an independent mole balance on CO2.
   *
   * @param type amine type
   * @param amineMolesPerKilogram moles of amine per kg CO2-free solvent, from handbook molar masses
   */
  @ParameterizedTest
  @CsvSource({"MEA, 4.911", "DEA, 3.329", "MDEA, 3.776", "MDEA_PZ, 3.518"})
  void circulationRemovesTheRequestedCo2(AmineType type, double amineMolesPerKilogram) {
    // 10 mol% CO2 in nitrogen is 14.862 wt%. At 90 % removal, 13375.5 kg/h of CO2 must be absorbed.
    double co2MolesPerHour = 13375.5 / 0.0440095;
    double loadingDifference = 0.9 * type.getMaxRichLoading() - 0.20;
    double expected = co2MolesPerHour / loadingDifference / amineMolesPerKilogram;
    // The tolerance covers the trace of CO2 in the solvent, at most 0.2 % of its mass.
    assertEquals(expected, createLeanAmine(type, createBasis()).getFlowRate("kg/hr"), 0.003 * expected);
  }

  /** The estimate must not depend on whether the feed fluid was initialized before. */
  @Test
  void circulationIsTheSameForAnInitializedFeed() {
    ProcessBasis initialized = createBasis();
    initialized.getFeedFluid().init(0);
    double expected = createLeanAmine(AmineType.MDEA, initialized).getFlowRate("kg/hr");
    assertTrue(expected > 0.0);
    assertEquals(expected, createLeanAmine(AmineType.MDEA, createBasis()).getFlowRate("kg/hr"), 1e-6 * expected);
  }

  /** A feed without CO2 gets the documented fallback of 15 wt% CO2. */
  @Test
  void feedWithoutCo2UsesTheFallbackFraction() {
    ProcessBasis basis = createBasis();
    SystemInterface nitrogen = new SystemSrkEos(313.15, 1.5);
    nitrogen.addComponent("nitrogen", 1.0);
    nitrogen.setMixingRule("classic");
    basis.setFeedFluid(nitrogen);
    double withCo2 = createLeanAmine(AmineType.MDEA, createBasis()).getFlowRate("kg/hr");
    assertEquals(withCo2 * 0.15 / 0.14862, createLeanAmine(AmineType.MDEA, basis).getFlowRate("kg/hr"), 1e-3 * withCo2);
  }

  /**
   * A percentage, zero, a negative number or NaN is refused with the name of the parameter.
   *
   * @param value invalid fraction
   */
  @ParameterizedTest
  @ValueSource(doubles = {45.0, 0.0, -0.3, Double.NaN, Double.POSITIVE_INFINITY})
  void invalidFractionsAreRefused(double value) {
    for (String parameter : new String[] {"amineConcentration", "co2RemovalTarget"}) {
      ProcessBasis basis = createBasis();
      basis.setParameter(parameter, value);
      CO2CaptureTemplate template = new CO2CaptureTemplate();
      IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> template.create(basis));
      assertTrue(error.getMessage().contains(parameter), error.getMessage());
    }
  }

  /** Pure amine has no water and is refused, but complete CO2 removal is a valid target. */
  @Test
  void upperLimitsDiffer() {
    ProcessBasis pureAmine = createBasis();
    pureAmine.setParameter("amineConcentration", 1.0);
    CO2CaptureTemplate template = new CO2CaptureTemplate();
    assertThrows(IllegalArgumentException.class, () -> template.create(pureAmine));

    ProcessBasis completeRemoval = createBasis();
    completeRemoval.setParameter("co2RemovalTarget", 1.0);
    assertTrue(createLeanAmine(AmineType.MDEA, completeRemoval).getFlowRate("kg/hr") > 0.0);
  }

  /** The amine type in the basis is read by name or constant, and an unknown type does not become MDEA. */
  @Test
  void amineTypeIsReadFromTheBasis() {
    for (String name : new String[] {"MDEA+PZ", " mdea_pz "}) {
      ProcessBasis basis = createBasis();
      basis.setParameterString("amineType", name);
      assertTrue(createLeanAmine(AmineType.MEA, basis).getFluid().hasComponent("Piperazine"));
    }
    ProcessBasis unknown = createBasis();
    unknown.setParameterString("amineType", "DGA");
    CO2CaptureTemplate template = new CO2CaptureTemplate();
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> template.create(unknown));
    assertTrue(error.getMessage().contains("DGA"), error.getMessage());
  }

  /**
   * The created process runs for every amine type.
   *
   * @param type amine type
   */
  @ParameterizedTest
  @EnumSource(AmineType.class)
  void createdProcessRuns(AmineType type) {
    ProcessSystem process = new CO2CaptureTemplate(type).create(createBasis());
    process.run();
    Stream leanAmine = (Stream) process.getUnit("Lean Amine");
    assertEquals(type.getTypicalConcentration(), amineMassFraction(leanAmine.getFluid()), 1e-6);
  }

  /** Runs the example of docs/process/design/templates_guide.md. */
  @Test
  void guideExampleRuns() {
    SystemInterface flueGas = new SystemSrkCPAstatoil(273.15 + 40.0, 1.1);
    flueGas.addComponent("nitrogen", 0.73);
    flueGas.addComponent("CO2", 0.12);
    flueGas.addComponent("water", 0.10);
    flueGas.addComponent("oxygen", 0.05);
    flueGas.setMixingRule(10);

    ProcessBasis basis = new ProcessBasis();
    basis.setFeedFluid(flueGas);
    basis.setFeedPressure(1.1);
    basis.setFeedFlowRate(500000.0);
    basis.setParameterString("amineType", "MDEA");
    basis.setParameter("amineConcentration", 0.45);
    basis.setParameter("co2RemovalTarget", 0.90);
    basis.setParameter("absorberStages", 20);

    ProcessSystem capture = new CO2CaptureTemplate(AmineType.MDEA).create(basis);
    capture.run();

    Stream leanAmine = (Stream) capture.getUnit("Lean Amine");
    assertEquals(0.45, amineMassFraction(leanAmine.getFluid()), 1e-6);
    assertTrue(leanAmine.getFlowRate("kg/hr") > 0.0);
  }
}

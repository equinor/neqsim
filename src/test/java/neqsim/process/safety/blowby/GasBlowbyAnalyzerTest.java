package neqsim.process.safety.blowby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Unit tests for {@link GasBlowbyAnalyzer}.
 *
 * @author ESOL
 * @version 1.0
 */
public class GasBlowbyAnalyzerTest {

  /**
   * A large HP-to-LP pressure drop should be choked and produce a finite, positive blowby rate.
   */
  @Test
  void chokedHighPressureDropProducesFiniteRate() {
    GasBlowbyResult result = new GasBlowbyAnalyzer().setUpstreamPressure(150.0, "bara")
        .setUpstreamTemperature(40.0, "C").setDownstreamPressure(10.0, "bara").setRestrictionDiameter(50.0, "mm")
        .setSpecificHeatRatio(1.3).setMolarMass(0.018, "kg/mol").analyze();

    assertTrue(result.isChoked(), "expected choked flow at high pressure drop");
    assertTrue(result.getBlowbyMassRateKgPerHr() > 0.0, "blowby rate should be positive");
    assertTrue(Double.isFinite(result.getBlowbyMassRateKgPerHr()), "blowby rate should be finite");
    assertTrue(result.getBlowbyStdVolRateSm3PerHr() > 0.0, "standard volumetric rate should be positive");
  }

  /**
   * When the downstream pressure is close to the upstream pressure, flow should be subcritical (not choked).
   */
  @Test
  void smallPressureDropIsSubcritical() {
    GasBlowbyResult result = new GasBlowbyAnalyzer().setUpstreamPressure(20.0, "bara").setUpstreamTemperature(25.0, "C")
        .setDownstreamPressure(19.0, "bara").setRestrictionDiameter(25.0, "mm").setSpecificHeatRatio(1.3)
        .setMolarMass(0.018, "kg/mol").analyze();

    assertFalse(result.isChoked(), "expected subcritical flow at small pressure drop");
    assertTrue(result.getBlowbyMassRateKgPerHr() > 0.0, "blowby rate should be positive");
  }

  /**
   * A relief capacity above the blowby rate is adequate; below it is inadequate.
   */
  @Test
  void reliefAdequacyVerdict() {
    GasBlowbyAnalyzer base = new GasBlowbyAnalyzer().setUpstreamPressure(100.0, "bara")
        .setUpstreamTemperature(40.0, "C").setDownstreamPressure(10.0, "bara").setRestrictionDiameter(40.0, "mm")
        .setSpecificHeatRatio(1.3).setMolarMass(0.018, "kg/mol");

    double rate = base.analyze().getBlowbyMassRateKgPerHr();

    GasBlowbyResult adequate = new GasBlowbyAnalyzer().setUpstreamPressure(100.0, "bara")
        .setUpstreamTemperature(40.0, "C").setDownstreamPressure(10.0, "bara").setRestrictionDiameter(40.0, "mm")
        .setSpecificHeatRatio(1.3).setMolarMass(0.018, "kg/mol").setDownstreamReliefCapacity(rate * 1.5, "kg/hr")
        .analyze();
    assertEquals(GasBlowbyAnalyzer.BlowbyVerdict.RELIEF_ADEQUATE, adequate.getVerdict());
    assertTrue(adequate.isReliefAdequate());

    GasBlowbyResult inadequate = new GasBlowbyAnalyzer().setUpstreamPressure(100.0, "bara")
        .setUpstreamTemperature(40.0, "C").setDownstreamPressure(10.0, "bara").setRestrictionDiameter(40.0, "mm")
        .setSpecificHeatRatio(1.3).setMolarMass(0.018, "kg/mol").setDownstreamReliefCapacity(rate * 0.5, "kg/hr")
        .analyze();
    assertEquals(GasBlowbyAnalyzer.BlowbyVerdict.RELIEF_INADEQUATE, inadequate.getVerdict());
    assertFalse(inadequate.isReliefAdequate());
  }

  /**
   * Without relief data the verdict is NO_RELIEF_DATA and the JSON serialises despite a NaN margin.
   */
  @Test
  void noReliefDataSerialisesWithNaNMargin() {
    GasBlowbyResult result = new GasBlowbyAnalyzer().setUpstreamPressure(80.0, "bara").setUpstreamTemperature(30.0, "C")
        .setDownstreamPressure(5.0, "bara").setRestrictionDiameter(30.0, "mm").setSpecificHeatRatio(1.3)
        .setMolarMass(0.018, "kg/mol").analyze();

    assertEquals(GasBlowbyAnalyzer.BlowbyVerdict.NO_RELIEF_DATA, result.getVerdict());
    assertFalse(result.isReliefDataProvided());
    String json = result.toJson();
    assertTrue(json.contains("blowbyMassRateKgPerHr"), "json should contain the blowby rate key");
  }

  /**
   * A NeqSim fluid should supply the specific-heat ratio and molar mass, producing a positive rate.
   */
  @Test
  void fluidDerivesPropertiesAndProducesRate() {
    SystemInterface gas = new SystemSrkEos(273.15 + 40.0, 100.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");

    GasBlowbyResult result = new GasBlowbyAnalyzer().setUpstreamPressure(100.0, "bara")
        .setUpstreamTemperature(40.0, "C").setDownstreamPressure(8.0, "bara").setRestrictionDiameter(40.0, "mm")
        .setGas(gas).analyze();

    assertTrue(result.getSpecificHeatRatio() > 1.0, "derived specific-heat ratio should exceed 1");
    assertTrue(result.getMolarMassKgPerMol() > 0.0, "derived molar mass should be positive");
    assertTrue(result.getBlowbyMassRateKgPerHr() > 0.0, "blowby rate should be positive");
  }

  /**
   * Non-physical configuration (downstream above upstream) is rejected.
   */
  @Test
  void rejectsDownstreamAboveUpstream() {
    GasBlowbyAnalyzer analyzer = new GasBlowbyAnalyzer().setUpstreamPressure(10.0, "bara")
        .setUpstreamTemperature(25.0, "C").setDownstreamPressure(20.0, "bara").setRestrictionDiameter(25.0, "mm")
        .setSpecificHeatRatio(1.3).setMolarMass(0.018, "kg/mol");
    assertThrows(IllegalStateException.class, new org.junit.jupiter.api.function.Executable() {
      @Override
      public void execute() {
        analyzer.analyze();
      }
    });
  }

  /**
   * The whole separator content must give the same rate as its gas phase alone, for lean to heavy feeds.
   *
   * @param methane mole fraction of methane
   * @param propane mole fraction of propane
   * @param decane mole fraction of n-decane
   */
  @ParameterizedTest
  @CsvSource({"0.90, 0.05, 0.05", "0.60, 0.10, 0.30", "0.40, 0.10, 0.50"})
  void separatorContentGivesTheRateOfItsGasPhase(double methane, double propane, double decane) {
    SystemInterface whole = hydrocarbonFluid(methane, propane, decane);
    SystemInterface flashed = whole.clone();
    new ThermodynamicOperations(flashed).TPflash();
    SystemInterface gasOnly = flashed.phaseToSystem(flashed.getPhaseNumberOfPhase(PhaseType.GAS));

    GasBlowbyResult fromWhole = separatorCase(whole).analyze();
    GasBlowbyResult fromGas = separatorCase(gasOnly).analyze();

    assertEquals(fromGas.getBlowbyMassRateKgPerHr(), fromWhole.getBlowbyMassRateKgPerHr(),
        1.0e-6 * fromGas.getBlowbyMassRateKgPerHr());
    assertEquals(fromGas.getBlowbyStdVolRateSm3PerHr(), fromWhole.getBlowbyStdVolRateSm3PerHr(),
        1.0e-6 * fromGas.getBlowbyStdVolRateSm3PerHr());
    assertTrue(fromWhole.getSpecificHeatRatio() > 1.0 && fromWhole.getSpecificHeatRatio() < 2.0,
        "ratio of a gas, was " + fromWhole.getSpecificHeatRatio());
    assertTrue(fromWhole.isChoked(), "70 to 5 bara is choked for a gas");
    assertEquals(GasBlowbyAnalyzer.BlowbyVerdict.RELIEF_ADEQUATE, fromWhole.getVerdict());
    assertEquals(1, fromWhole.getWarnings().size(), "one warning: the liquid is left out");
    assertTrue(fromWhole.getWarnings().get(0).contains("only its gas phase"));
  }

  /**
   * Free water and oil must both be left out. The system property is above 100,000 for this fluid.
   */
  @Test
  void gasOilAndWaterUsesOnlyTheGas() {
    SystemInterface fluid = new SystemSrkEos(313.15, 70.0);
    fluid.addComponent("methane", 0.6);
    fluid.addComponent("propane", 0.1);
    fluid.addComponent("nC10", 0.2);
    fluid.addComponent("water", 0.1);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);

    GasBlowbyResult result = separatorCase(fluid).analyze();

    assertTrue(result.getSpecificHeatRatio() < 2.0, "ratio of a gas, was " + result.getSpecificHeatRatio());
    assertTrue(result.getMolarMassKgPerMol() < 0.020, "molar mass of the gas, was " + result.getMolarMassKgPerMol());
    assertTrue(result.isChoked());
  }

  /**
   * A fluid without gas has no gas blow-by. It must not give a rate, also when only one of the two values is missing.
   */
  @Test
  void liquidWithoutGasIsRefused() {
    SystemInterface liquid = hydrocarbonFluid(0.01, 0.09, 0.90);

    IllegalStateException error = assertThrows(IllegalStateException.class, () -> separatorCase(liquid).analyze());
    assertTrue(error.getMessage().contains("no gas phase"), error.getMessage());
    assertThrows(IllegalStateException.class, () -> separatorCase(liquid).setSpecificHeatRatio(1.3).analyze());
  }

  /**
   * Values given directly take priority over the fluid, and the given fluid is not changed.
   */
  @Test
  void directValuesTakePriorityAndTheFluidIsNotChanged() {
    SystemInterface fluid = hydrocarbonFluid(0.60, 0.10, 0.30);
    fluid.setTemperature(300.0);
    fluid.setPressure(20.0);

    GasBlowbyResult mixed = separatorCase(fluid).setSpecificHeatRatio(1.25).analyze();
    assertEquals(1.25, mixed.getSpecificHeatRatio(), 0.0);
    assertEquals(0.0176, mixed.getMolarMassKgPerMol(), 1.0e-4);

    GasBlowbyResult direct = separatorCase(hydrocarbonFluid(0.01, 0.09, 0.90)).setSpecificHeatRatio(1.25)
        .setMolarMass(18.0, "g/mol").analyze();
    assertEquals(0.018, direct.getMolarMassKgPerMol(), 0.0);

    assertEquals(300.0, fluid.getTemperature(), 0.0);
    assertEquals(20.0, fluid.getPressure(), 0.0);
  }

  /**
   * Creates a fluid of methane, propane and n-decane.
   *
   * @param methane mole fraction of methane
   * @param propane mole fraction of propane
   * @param decane mole fraction of n-decane
   * @return fluid that is not flashed
   */
  private static SystemInterface hydrocarbonFluid(double methane, double propane, double decane) {
    SystemInterface fluid = new SystemSrkEos(313.15, 70.0);
    fluid.addComponent("methane", methane);
    fluid.addComponent("propane", propane);
    fluid.addComponent("nC10", decane);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Creates the separator case: 70 bara and 40 degC, 50 mm opening to 5 bara, relief capacity 100,000 kg/hr.
   *
   * @param fluid fluid in the separator
   * @return analyzer that is ready to run
   */
  private static GasBlowbyAnalyzer separatorCase(SystemInterface fluid) {
    return new GasBlowbyAnalyzer().setGas(fluid).setUpstreamPressure(70.0, "bara").setUpstreamTemperature(40.0, "C")
        .setDownstreamPressure(5.0, "bara").setRestrictionDiameter(50.0, "mm")
        .setDownstreamReliefCapacity(100000.0, "kg/hr");
  }
}

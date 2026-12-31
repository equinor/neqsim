package neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests that a fluid with CO2 as its only component gets the reference viscosity without a model selection.
 *
 * <p>
 * Reference values are from CoolProp 8.2.0, which uses the Span-Wagner density and the correlation of Laesecke and
 * Muzny (2017).
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class CO2DefaultViscosityTest {
  /** Accepted relative difference from CoolProp away from the critical point. */
  private static final double TOLERANCE = 2.0e-3;

  /**
   * The default is the reference viscosity with cubic, CPA and GERG equations, in gas, liquid and dense states.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param expected viscosity in micropascal second
   */
  @ParameterizedTest
  @CsvSource({"220, 1, 11.1066", "250, 20, 147.36927", "283.15, 20, 14.45278", "283.15, 100, 98.16694",
      "283.15, 200, 116.45159", "298.15, 1, 14.9145", "298.15, 100, 74.76103", "298.15, 300, 111.33039",
      "320, 150, 60.40254", "350, 300, 66.33667", "400, 200, 31.36162", "500, 400, 40.35924"})
  void defaultForPureCO2IsTheReference(double temperature, double pressure, double expected) {
    SystemInterface[] fluids = {new SystemSrkEos(temperature, pressure), new SystemPrEos(temperature, pressure),
        new SystemSrkCPAstatoil(temperature, pressure), new SystemGERG2008Eos(temperature, pressure)};
    for (SystemInterface fluid : fluids) {
      flash(fluid, "CO2", 1.0);
      assertInstanceOf(CO2DefaultViscosityMethod.class, fluid.getPhase(0).getPhysicalProperties().getViscosityModel());
      assertEquals(expected, viscosity(fluid, 0), TOLERANCE * expected, fluid.getClass().getSimpleName());
      assertEquals("", fluid.getPhase(0).getPhysicalProperties().getViscosityModelWarning());
    }
  }

  /**
   * Both saturated phases keep their own viscosity, although SRK has another saturation pressure than the reference.
   */
  @Test
  void saturatedPhasesUseTheirOwnDensityRoot() throws Exception {
    SystemInterface fluid = new SystemSrkEos(280.0, 40.0);
    fluid.addComponent("CO2", 1.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    fluid.initProperties();
    assertEquals(2, fluid.getNumberOfPhases());
    assertEquals(15.3555, viscosity(fluid, 0), 0.3);
    assertEquals(88.755, viscosity(fluid, 1), 1.0);
  }

  /**
   * The default calculates corresponding states where the reference correlation has no value, instead of failing or
   * leaving an old number.
   *
   * @param temperature temperature in K outside the range of the correlation
   */
  @ParameterizedTest
  @ValueSource(doubles = {95.0, 2100.0})
  void statesOutsideTheCorrelationUseCorrespondingStates(double temperature) {
    SystemInterface fluid = flash(new SystemSrkEos(300.0, 1.0), "CO2", 1.0);
    fluid.getPhase(0).setTemperature(temperature);
    PhysicalProperties properties = fluid.getPhase(0).getPhysicalProperties();
    double correspondingStates = new PFCTViscosityMethodHeavyOil(properties).calcViscosity();
    assertEquals(correspondingStates, new CO2DefaultViscosityMethod(properties).calcViscosity(), 1.0e-15);
    assertTrue(correspondingStates > 0.0);
  }

  /** A mixture keeps corresponding states, also when the CO2 default was selected before it became a mixture. */
  @Test
  void mixtureKeepsCorrespondingStates() {
    SystemInterface mixture = flash(new SystemSrkEos(283.15, 100.0), "CO2", 0.98, "nitrogen", 0.02);
    PhysicalProperties properties = mixture.getPhase(0).getPhysicalProperties();
    assertFalse(properties.getViscosityModel() instanceof CO2DefaultViscosityMethod);
    double correspondingStates = new PFCTViscosityMethodHeavyOil(properties).calcViscosity();
    assertEquals(correspondingStates, new CO2DefaultViscosityMethod(properties).calcViscosity(), 1.0e-15);
    assertEquals(correspondingStates, mixture.getPhase(0).getViscosity("kg/msec"), 1.0e-15);
  }

  /** A user who selects or tunes the corresponding-states method still gets that method. */
  @Test
  void correspondingStatesCanStillBeSelectedAndTuned() {
    SystemInterface fluid = flash(new SystemSrkEos(283.15, 100.0), "CO2", 1.0);
    PhysicalProperties properties = fluid.getPhase(0).getPhysicalProperties();
    assertTrue(properties.isPFCTViscosityModel());
    double reference = viscosity(fluid, 0);

    properties.setCspViscosityCorrectionFactor(2, 1.1);
    fluid.initProperties();
    double tuned = viscosity(fluid, 0);
    properties.setViscosityModel("PFCT-Heavy-Oil");
    fluid.getPhase(0).initPhysicalProperties();
    double untuned = viscosity(fluid, 0);
    assertEquals(86.11, untuned, 0.05);
    assertTrue(Math.abs(tuned - untuned) > 0.1 && Math.abs(tuned - reference) > 0.1);
  }

  /** A clone follows its own state. */
  @Test
  void cloneUsesItsOwnState() {
    SystemInterface fluid = flash(new SystemSrkEos(298.15, 1.0), "CO2", 1.0);
    double before = viscosity(fluid, 0);
    SystemInterface copy = fluid.clone();
    copy.setPressure(300.0);
    new ThermodynamicOperations(copy).TPflash();
    copy.initProperties();
    fluid.initProperties();
    assertTrue(viscosity(copy, 0) > 5.0 * before);
    assertEquals(before, viscosity(fluid, 0), 1.0e-12);
  }

  /**
   * Adds components, flashes the fluid and calculates its properties.
   *
   * @param fluid empty fluid at the wanted state
   * @param composition component names and mole fractions in turn
   * @return the same fluid
   */
  private static SystemInterface flash(SystemInterface fluid, Object... composition) {
    for (int i = 0; i < composition.length; i += 2) {
      fluid.addComponent((String) composition[i], (Double) composition[i + 1]);
    }
    if (fluid instanceof SystemSrkCPAstatoil) {
      fluid.setMixingRule(10);
    } else if (!(fluid instanceof SystemGERG2008Eos)) {
      fluid.setMixingRule("classic");
    }
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  /**
   * Gives the viscosity of a phase.
   *
   * @param fluid fluid with calculated properties
   * @param phase phase number
   * @return viscosity in micropascal second
   */
  private static double viscosity(SystemInterface fluid, int phase) {
    return fluid.getPhase(phase).getViscosity("cP") * 1.0e3;
  }
}

package neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemLeachmanEos;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.util.leachman.NeqSimLeachman;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests the hydrogen reference viscosity, its use as default, and the warning of the friction theory for hydrogen.
 *
 * <p>
 * Reference values are from CoolProp 8.2.0, which uses the Leachman density and the correlation of Muzny et al. (2013).
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class HydrogenViscosityTest {
  /** Accepted relative difference from CoolProp. */
  private static final double TOLERANCE = 1.0e-4;

  /**
   * Compares the correlation with CoolProp at the same density, from the liquid to hot compressed gas.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara, for information
   * @param density density in kg/m3
   * @param expected viscosity in micropascal second
   */
  @ParameterizedTest
  @CsvSource({"14.5, 1, 76.635572, 24.07109", "20, 10, 72.405150, 14.87868", "33.2, 13, 25.069900, 2.66043",
      "60, 100, 42.924643, 5.76121", "77, 350, 64.076705, 9.85829", "150, 700, 60.499017, 10.70473",
      "273.15, 200, 15.687262, 8.78975", "298.15, 1, 0.081272, 8.90029", "298.15, 900, 46.284824, 11.87285",
      "298.15, 2000, 72.197496, 16.72418", "600, 900, 28.201150, 15.73932", "1000, 1000, 20.434117, 21.66740"})
  void correlationReproducesReference(double temperature, double pressure, double density, double expected) {
    double viscosity = MuznyViscosityMethod.calculateViscosity(temperature, density) * 1.0e6;
    assertEquals(expected, viscosity, TOLERANCE * expected);
  }

  /** The correlation refuses input without physical meaning instead of returning a number. */
  @Test
  void correlationRefusesInvalidInput() {
    assertThrows(IllegalArgumentException.class, () -> MuznyViscosityMethod.calculateViscosity(0.0, 1.0));
    assertThrows(IllegalArgumentException.class, () -> MuznyViscosityMethod.calculateViscosity(Double.NaN, 1.0));
    assertThrows(IllegalArgumentException.class, () -> MuznyViscosityMethod.calculateViscosity(300.0, -1.0));
    assertThrows(IllegalArgumentException.class, () -> MuznyViscosityMethod.calculateViscosity(300.0, Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> MuznyViscosityMethod.calculateViscosity(300.0, 1.0e5));
  }

  /**
   * Pure hydrogen gets the reference viscosity without a model selection, with every equation of state.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param expected viscosity in micropascal second
   */
  @ParameterizedTest
  @CsvSource({"14.5, 1, 24.07109", "20, 10, 14.87868", "33.2, 13, 2.66043", "77, 350, 9.85829", "298.15, 1, 8.90029",
      "298.15, 350, 9.71258", "298.15, 700, 11.05203", "298.15, 900, 11.87285", "600, 900, 15.73932"})
  void defaultForPureHydrogenIsTheReference(double temperature, double pressure, double expected) {
    SystemInterface[] fluids = {new SystemSrkEos(temperature, pressure), new SystemPrEos(temperature, pressure),
        new SystemSrkCPAstatoil(temperature, pressure), new SystemLeachmanEos(temperature, pressure)};
    for (SystemInterface fluid : fluids) {
      flash(fluid, "hydrogen", 1.0);
      assertEquals(expected, viscosity(fluid), TOLERANCE * expected, fluid.getClass().getSimpleName());
    }
  }

  /** Both saturated phases keep their own viscosity when their pressure is not the reference saturation pressure. */
  @Test
  void saturatedPhasesUseTheirOwnDensityRoot() throws Exception {
    SystemInterface fluid = new SystemSrkEos(20.0, 1.0);
    fluid.addComponent("hydrogen", 1.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    fluid.initProperties();
    assertEquals(2, fluid.getNumberOfPhases());
    assertEquals(0.97579, fluid.getPhase("gas").getViscosity("cP") * 1.0e3, 0.01);
    assertEquals(13.9096, fluid.getPhase("oil").getViscosity("cP") * 1.0e3, 0.1);
  }

  /** Muzny_mod was negative for cold compressed hydrogen; it now gives the reference value. */
  @Test
  void modifiedModelIsNotNegativeForColdHydrogen() {
    SystemInterface fluid = flash(new SystemSrkEos(77.0, 350.0), "hydrogen", 1.0);
    select(fluid, "Muzny_mod");
    assertEquals(9.85829, viscosity(fluid), TOLERANCE * 9.85829);
  }

  /**
   * The reference models refuse a mixture. An exception would be caught in the property initialization and leave the
   * viscosity of the previous model, so this has to be an error.
   *
   * @param model viscosity model name
   */
  @ParameterizedTest
  @ValueSource(strings = {"Muzny", "Muzny_mod"})
  void referenceModelsRefuseMixture(String model) {
    SystemInterface fluid = flash(new SystemSrkEos(298.15, 100.0), "hydrogen", 0.2, "methane", 0.8);
    Error refusal = assertThrows(Error.class, () -> select(fluid, model));
    assertTrue(refusal.getMessage().contains("pure hydrogen only"));
  }

  /** The default for pure hydrogen goes back to corresponding states when the phase gets more components. */
  @Test
  void defaultFallsBackWhenPhaseBecomesMixture() {
    SystemInterface mixture = flash(new SystemSrkEos(298.15, 350.0), "hydrogen", 0.2, "methane", 0.8);
    PhysicalProperties properties = mixture.getPhase(0).getPhysicalProperties();
    double correspondingStates = new PFCTViscosityMethodHeavyOil(properties).calcViscosity();
    assertEquals(correspondingStates, new HydrogenDefaultViscosityMethod(properties).calcViscosity(), 1.0e-15);
    assertEquals(correspondingStates, mixture.getPhase(0).getViscosity("kg/msec"), 1.0e-15);
  }

  /** A user who selects or tunes the corresponding-states method still gets that method. */
  @Test
  void correspondingStatesCanStillBeSelectedAndTuned() {
    SystemInterface fluid = flash(new SystemSrkEos(298.15, 900.0), "hydrogen", 1.0);
    PhysicalProperties properties = fluid.getPhase(0).getPhysicalProperties();
    assertInstanceOf(HydrogenDefaultViscosityMethod.class, properties.getViscosityModel());
    assertTrue(properties.isPFCTViscosityModel());
    double reference = viscosity(fluid);

    properties.setCspViscosityCorrectionFactor(2, 1.1);
    fluid.initProperties();
    double tuned = viscosity(fluid);
    select(fluid, "PFCT-Heavy-Oil");
    double untuned = viscosity(fluid);
    assertEquals(10.64, untuned, 0.05);
    assertTrue(Math.abs(tuned - untuned) > 0.1 && Math.abs(tuned - reference) > 0.1);
  }

  /** A clone follows its own state. */
  @Test
  void cloneUsesItsOwnState() {
    SystemInterface fluid = flash(new SystemSrkEos(298.15, 1.0), "hydrogen", 1.0);
    SystemInterface copy = fluid.clone();
    copy.setPressure(900.0);
    new ThermodynamicOperations(copy).TPflash();
    copy.initProperties();
    fluid.initProperties();
    assertEquals(11.87285, viscosity(copy), 2.0e-3);
    assertEquals(8.90029, viscosity(fluid), 2.0e-3);
  }

  /** The density solver returns a root only on the side that was asked for. */
  @Test
  void leachmanDensityStaysOnTheRequestedSide() {
    SystemInterface liquid = flash(new SystemSrkEos(20.0, 10.0), "hydrogen", 1.0);
    NeqSimLeachman leachman = new NeqSimLeachman(liquid.getPhase(0), "normal");
    assertEquals(72.40515, leachman.getDensityOnSideOf(70.0), 1.0e-3);
    assertTrue(Double.isNaN(leachman.getDensityOnSideOf(1.0)), "no gas root at 11 times the saturation pressure");

    SystemInterface gas = flash(new SystemSrkEos(298.15, 700.0), "hydrogen", 1.0);
    leachman = new NeqSimLeachman(gas.getPhase(0), "normal");
    for (double start : new double[] {1.0e-3, 39.0, 80.0, Double.NaN}) {
      assertEquals(39.223309, leachman.getDensityOnSideOf(start), 1.0e-3);
    }
  }

  /** Friction theory reports hydrogen and helium, but not trace amounts or hydrogen sulfide. */
  @Test
  void frictionTheoryReportsLightGases() {
    SystemInterface hydrogen = flash(new SystemSrkEos(298.15, 700.0), "hydrogen", 1.0);
    select(hydrogen, "friction theory");
    assertTrue(viscosity(hydrogen) > 2.0 * 11.05203, "the warning is only needed while the method is this wrong");
    assertTrue(frictionWarning(hydrogen).contains("100 mol%"));
    assertFalse(frictionWarning(flash(new SystemSrkEos(298.15, 100.0), "helium", 1.0)).isEmpty());
    assertFalse(frictionWarning(flash(new SystemSrkEos(298.15, 100.0), "hydrogen", 0.2, "methane", 0.8)).isEmpty());
    assertTrue(frictionWarning(flash(new SystemSrkEos(298.15, 100.0), "hydrogen", 0.02, "methane", 0.98)).isEmpty());
    assertTrue(frictionWarning(flash(new SystemSrkEos(298.15, 50.0), "H2S", 0.2, "methane", 0.8)).isEmpty());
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
    } else if (!(fluid instanceof SystemLeachmanEos)) {
      fluid.setMixingRule("classic");
    }
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  /**
   * Selects a viscosity model for the first phase and calculates the properties again.
   *
   * @param fluid flashed fluid
   * @param model viscosity model name
   */
  private static void select(SystemInterface fluid, String model) {
    fluid.getPhase(0).getPhysicalProperties().setViscosityModel(model);
    fluid.getPhase(0).initPhysicalProperties();
  }

  /**
   * Gives the viscosity of the first phase.
   *
   * @param fluid fluid with calculated properties
   * @return viscosity in micropascal second
   */
  private static double viscosity(SystemInterface fluid) {
    return fluid.getPhase(0).getViscosity("cP") * 1.0e3;
  }

  /**
   * Gives the warning of the friction theory for the first phase.
   *
   * @param fluid flashed fluid
   * @return warning text, or an empty string
   */
  private static String frictionWarning(SystemInterface fluid) {
    return new FrictionTheoryViscosityMethod(fluid.getPhase(0).getPhysicalProperties()).getApplicabilityWarning();
  }
}

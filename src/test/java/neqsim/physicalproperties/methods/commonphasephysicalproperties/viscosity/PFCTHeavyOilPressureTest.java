package neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests how the default liquid viscosity model (PFCT-Heavy-Oil) follows pressure.
 *
 * @author NeqSim
 * @version 1.0
 */
class PFCTHeavyOilPressureTest {

  /**
   * The rise from 5 bara agrees with the reference equations in CoolProp 8.1.0. The old linear correction gave 3.4 for
   * n-decane at 20 °C and 300 bara.
   *
   * @param component component name
   * @param temperature temperature in K
   * @param viscosity5 reference viscosity at 5 bara in cP
   * @param viscosity150 reference viscosity at 150 bara in cP
   * @param viscosity300 reference viscosity at 300 bara in cP
   */
  @ParameterizedTest
  @CsvSource({"nC10, 293.15, 0.9179, 1.0835, 1.2671", "nC12, 293.15, 1.4961, 1.7842, 2.1092",
      "nC12, 313.15, 1.0663, 1.2664, 1.4859"})
  void pressureEffectAgreesWithReferenceForNormalAlkanes(String component, double temperature, double viscosity5,
      double viscosity150, double viscosity300) {
    double base = pureLiquidViscosity(component, temperature, 5.0);
    double ratio150 = pureLiquidViscosity(component, temperature, 150.0) / base;
    double ratio300 = pureLiquidViscosity(component, temperature, 300.0) / base;
    assertEquals(viscosity150 / viscosity5, ratio150, 0.20 * viscosity150 / viscosity5);
    assertEquals(viscosity300 / viscosity5, ratio300, 0.20 * viscosity300 / viscosity5);
  }

  /**
   * The table in {@code docs/physical_properties/viscosity_models.md} is right.
   *
   * @param component component name
   * @param pressure pressure in bara
   * @param viscosity viscosity in the table in cP
   */
  @ParameterizedTest
  @CsvSource({"nC10, 5, 1.220", "nC10, 150, 1.538", "nC10, 300, 1.911", "nC12, 5, 2.456", "nC12, 150, 3.052",
      "nC12, 300, 3.822"})
  void documentedViscositiesAreRight(String component, double pressure, double viscosity) {
    assertEquals(viscosity, pureLiquidViscosity(component, 293.15, pressure), 1.0e-3);
  }

  /** A thick oil has a larger pressure effect than a thin oil, and both stay in the range of other models. */
  @Test
  void thickerOilHasLargerPressureEffect() {
    double lightOil = oilViscosity(LIGHT_OIL, 300.0) / oilViscosity(LIGHT_OIL, 5.0);
    double mediumOil = oilViscosity(MEDIUM_OIL, 300.0) / oilViscosity(MEDIUM_OIL, 5.0);
    assertTrue(lightOil > 1.3 && lightOil < 1.7, "light oil ratio " + lightOil);
    assertTrue(mediumOil > lightOil && mediumOil < 1.9, "medium oil ratio " + mediumOil);
  }

  /** The factor follows the published equation: 1 cP at 1000 psi gauge gives 10^(0.0239 + 0.01638). */
  @Test
  void factorFollowsKouzelEquation() {
    double pressure = 1.01325 + 1000.0 / 14.503774;
    assertEquals(Math.pow(10.0, 0.04028), PFCTViscosityMethodHeavyOil.calcKouzelPressureFactor(1.0e-3, pressure),
        1.0e-9);
  }

  /** At and below atmospheric pressure the viscosity is not changed. */
  @Test
  void factorIsOneAtAndBelowAtmosphericPressure() {
    assertEquals(1.0, PFCTViscosityMethodHeavyOil.calcKouzelPressureFactor(0.05, 1.01325), 0.0);
    assertEquals(1.0, PFCTViscosityMethodHeavyOil.calcKouzelPressureFactor(0.05, 0.1), 0.0);
  }

  /** Bitumen gets the factor of 1000 cP oil, so an extreme viscosity cannot give an extreme or infinite factor. */
  @Test
  void factorIsLimitedForVeryThickOil() {
    double limit = PFCTViscosityMethodHeavyOil.calcKouzelPressureFactor(1.0, 300.0);
    assertEquals(limit, PFCTViscosityMethodHeavyOil.calcKouzelPressureFactor(1.0e4, 300.0), 0.0);
    assertEquals(limit, PFCTViscosityMethodHeavyOil.calcKouzelPressureFactor(Double.POSITIVE_INFINITY, 300.0), 0.0);
    assertTrue(limit > 3.0 && limit < 4.5, "factor " + limit);
  }

  /** The viscosity falls smoothly with temperature where the model changes from heavy oil to corresponding states. */
  @Test
  void viscosityHasNoJumpWhereTheEquationsMeet() {
    double previous = pureLiquidViscosity("nC10", 290.0, 200.0);
    for (double temperature = 290.5; temperature <= 370.0; temperature += 0.5) {
      double viscosity = pureLiquidViscosity("nC10", temperature, 200.0);
      assertTrue(viscosity < previous && viscosity > 0.95 * previous,
          "jump at " + temperature + " K: " + previous + " to " + viscosity);
      previous = viscosity;
    }
  }

  /** Light oil: name, mole fraction, molar mass in kg/mol and density in g/cm3 of each cut. */
  private static final Object[][] LIGHT_OIL = {{"C10", 0.40, 0.134, 0.790}, {"C15", 0.35, 0.206, 0.836},
      {"C22", 0.25, 0.300, 0.875}};

  /** Medium oil, same columns as the light oil. */
  private static final Object[][] MEDIUM_OIL = {{"C12", 0.30, 0.161, 0.810}, {"C20", 0.35, 0.275, 0.866},
      {"C32", 0.35, 0.450, 0.920}};

  /**
   * Calculates the viscosity of a pure liquid with the default model.
   *
   * @param component component name
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return viscosity in cP
   */
  private static double pureLiquidViscosity(String component, double temperature, double pressure) {
    SystemInterface fluid = new SystemSrkEos(temperature, pressure);
    fluid.addComponent(component, 1.0);
    return flashedOilViscosity(fluid);
  }

  /**
   * Calculates the viscosity of an oil made of cuts at 60 °C with the default model.
   *
   * @param cuts name, mole fraction, molar mass and density of each cut
   * @param pressure pressure in bara
   * @return viscosity in cP
   */
  private static double oilViscosity(Object[][] cuts, double pressure) {
    SystemInterface fluid = new SystemSrkEos(333.15, pressure);
    for (Object[] cut : cuts) {
      fluid.addTBPfraction((String) cut[0], (Double) cut[1], (Double) cut[2], (Double) cut[3]);
    }
    return flashedOilViscosity(fluid);
  }

  /**
   * Flashes the fluid and reads the viscosity of the oil phase.
   *
   * @param fluid fluid with its components
   * @return viscosity in cP
   */
  private static double flashedOilViscosity(SystemInterface fluid) {
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid.getPhase("oil").getViscosity("cP");
  }
}

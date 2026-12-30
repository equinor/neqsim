package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import neqsim.thermo.component.ComponentSolid;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Enthalpy, entropy, heat capacity and density of pure solid phases against tabulated phase-change data.
 *
 * @author Even Solbraa
 * @version 1.0.0
 */
class PhaseSolidCaloricPropertiesTest extends neqsim.NeqSimTest {
  /** Half width in K of the temperature interval around the phase change. */
  private static final double HALF_WIDTH = 0.01;

  /**
   * Create one mole of a pure component with solid check.
   *
   * @param model equation of state: SRK, PR or CPA
   * @param name component name
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return fluid before the flash
   */
  private static SystemInterface pure(String model, String name, double temperature, double pressure) {
    SystemInterface fluid;
    if ("CPA".equals(model)) {
      fluid = new SystemSrkCPAstatoil(temperature, pressure);
    } else if ("PR".equals(model)) {
      fluid = new SystemPrEos(temperature, pressure);
    } else {
      fluid = new SystemSrkEos(temperature, pressure);
    }
    fluid.addComponent(name, 1.0);
    if ("CPA".equals(model)) {
      fluid.setMixingRule(10);
    } else {
      fluid.setMixingRule("classic");
    }
    fluid.setSolidPhaseCheck(name);
    return fluid;
  }

  /**
   * Flash a pure component and initialize all properties.
   *
   * @param model equation of state
   * @param name component name
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return flashed fluid
   */
  private static SystemInterface flash(String model, String name, double temperature, double pressure) {
    SystemInterface fluid = pure(model, name, temperature, pressure);
    new ThermodynamicOperations(fluid).TPSolidflash();
    fluid.initProperties();
    return fluid;
  }

  /**
   * Bisect the temperature where the solid disappears.
   *
   * @param model equation of state
   * @param name component name
   * @param low temperature in K with solid
   * @param high temperature in K without solid
   * @param pressure pressure in bara
   * @return phase-change temperature in K
   */
  private static double phaseChange(String model, String name, double low, double high, double pressure) {
    double solid = low;
    double fluid = high;
    for (int i = 0; i < 40; i++) {
      double middle = 0.5 * (solid + fluid);
      if (flash(model, name, middle, pressure).getPhase(0).getType() == PhaseType.SOLID) {
        solid = middle;
      } else {
        fluid = middle;
      }
    }
    return 0.5 * (solid + fluid);
  }

  /**
   * The heat of fusion or sublimation agrees with tables, and the solid and the fluid have the same Gibbs energy.
   *
   * <p>
   * Oliver, Eaton et al. (1948) measured 9.8663 kJ/mol at 278.69 K for benzene (126.3 kJ/kg). See the NIST Chemistry
   * WebBook, CAS 71-43-2, enthalpy of fusion.
   * </p>
   *
   * @param model equation of state
   * @param name component name
   * @param low temperature in K with solid
   * @param high temperature in K without solid
   * @param pressure pressure in bara
   * @param heat reference heat in kJ/kg
   * @param density reference density of the solid in kg/m3
   */
  @ParameterizedTest
  @CsvSource({"SRK, water, 270, 276, 1.01325, 334, 917", "PR, water, 270, 276, 1.01325, 334, 917",
      "CPA, water, 270, 276, 1.01325, 334, 917", "SRK, benzene, 275, 282, 1.01325, 126.3, 1010",
      "SRK, CO2, 190, 200, 1.01325, 571, 1560", "PR, CO2, 190, 200, 1.01325, 571, 1560",
      "SRK, CO2, 210, 220, 20, 205, 1520"})
  void phaseChangeReleasesTheTabulatedHeat(String model, String name, double low, double high, double pressure,
      double heat, double density) {
    double temperature = phaseChange(model, name, low, high, pressure);
    SystemInterface fluid = flash(model, name, temperature + HALF_WIDTH, pressure);
    SystemInterface solid = flash(model, name, temperature - HALF_WIDTH, pressure);
    assertEquals(PhaseType.SOLID, solid.getPhase(0).getType());

    double enthalpyStep = fluid.getEnthalpy("kJ/kg") - solid.getEnthalpy("kJ/kg");
    assertEquals(heat, enthalpyStep, 0.05 * heat);

    // At equilibrium dG = 0, so the heat divided by the temperature is the entropy step.
    double entropyStep = fluid.getEntropy("kJ/kgK") - solid.getEntropy("kJ/kgK");
    assertEquals(enthalpyStep, temperature * entropyStep, 1.0e-3 * heat);

    assertEquals(density, solid.getPhase(0).getDensity("kg/m3"), 0.05 * density);
    assertEquals(solid.getPhase(0).getDensity("kg/m3"), solid.getPhase(0).getDensity(), 1.0e-9 * density);
    assertEquals(solid.getMass("kg") / density, solid.getPhase(0).getVolume("m3"),
        0.05 * solid.getMass("kg") / density);
  }

  /** The heat capacity is the slope of the enthalpy, and T dS = dH along an isobar of the solid. */
  @Test
  void heatCapacityAndEntropyFollowTheEnthalpy() {
    for (String name : new String[] {"CO2", "water", "S8"}) {
      double temperature = "S8".equals(name) ? 350.0 : 190.0;
      SystemInterface below = flash("SRK", name, temperature - 0.5, 2.0);
      SystemInterface middle = flash("SRK", name, temperature, 2.0);
      SystemInterface above = flash("SRK", name, temperature + 0.5, 2.0);
      assertEquals(PhaseType.SOLID, above.getPhase(0).getType(), name);
      double slope = above.getEnthalpy() - below.getEnthalpy();
      assertTrue(slope > 0.0, name);
      assertEquals(slope, middle.getPhase(0).getCp(), 1.0e-3 * slope, name);
      assertEquals(slope, temperature * (above.getEntropy() - below.getEntropy()), 1.0e-3 * slope, name);
    }
  }

  /** Reading the caloric properties does not change the published fugacity coefficient or the temperature. */
  @Test
  void readingPropertiesLeavesTheStateUnchanged() {
    SystemInterface fluid = flash("SRK", "CO2", 190.0, 1.5);
    PhaseInterface solid = fluid.getPhase(0);
    double coefficient = solid.getComponent(0).getFugacityCoefficient();
    double enthalpy = solid.getEnthalpy();
    solid.getEntropy();
    solid.getCp();
    assertEquals(coefficient, solid.getComponent(0).getFugacityCoefficient());
    assertEquals(190.0, solid.getTemperature());
    assertEquals(enthalpy, solid.getEnthalpy());
  }

  /** With the sublimation-pressure reference the heat is the tabulated heat of sublimation, up to the triple point. */
  @Test
  void sublimationReferenceUsesItsOwnHeat() {
    SystemInterface fluid = pure("SRK", "CO2", 190.0, 1.0);
    PhaseInterface solid = fluid.getPhases()[3];
    ComponentSolid component = (ComponentSolid) solid.getComponent(0);
    component.setUseSolidVaporPressure(true);
    // Clausius-Clapeyron assumes an ideal gas, so the comparison is made where the sublimation pressure is low.
    assertEquals(26100.0, heatToIdealGas(solid, component, 150.0), 0.01 * 26100.0);
    // The correlation ends at the triple point. The one-sided stencil there must agree with the one just below.
    double triplePoint = component.getTriplePointTemperature();
    double below = heatToIdealGas(solid, component, triplePoint - 0.2);
    assertEquals(below, heatToIdealGas(solid, component, triplePoint), 0.005 * below);
  }

  /**
   * Calculate the heat from the solid to the ideal gas on the sublimation line.
   *
   * @param solid solid phase, changed to the requested state
   * @param component the only component of the phase
   * @param temperature temperature in K
   * @return heat in J/mol
   */
  private static double heatToIdealGas(PhaseInterface solid, ComponentSolid component, double temperature) {
    solid.setTemperature(temperature);
    solid.setPressure(component.getCCsolidVaporPressure(temperature));
    solid.init(1.0, 1, 1, PhaseType.SOLID, 1.0);
    return -solid.getHresTP() / solid.getNumberOfMolesInPhase();
  }

  /** A component without a usable solid density gets its liquid density as an estimate, never a negative number. */
  @Test
  void missingSolidDensityIsMarkedAndEstimated() {
    SystemInterface hexane = flash("SRK", "n-hexane", 170.0, 1.0);
    ComponentSolid component = (ComponentSolid) hexane.getPhase(0).getComponent(0);
    assertFalse(component.hasSolidDensityData(170.0));
    assertEquals(664.0, hexane.getPhase(0).getDensity("kg/m3"), 1.0);
    assertEquals(component.getMolarMass() / 664.0, component.getMolarVolumeSolid(), 1.0e-6);

    ComponentSolid ice = (ComponentSolid) flash("SRK", "water", 260.0, 1.0).getPhase(0).getComponent(0);
    assertTrue(ice.hasSolidDensityData(260.0));
    assertEquals(918.6, ice.getSolidDensity(260.0), 1.0);

    ComponentSolid sulfur = (ComponentSolid) flash("SRK", "S8", 350.0, 1.0).getPhase(0).getComponent(0);
    assertEquals(2070.0, sulfur.getSolidDensity(350.0), 5.0);

    component.setNormalLiquidDensity(0.0);
    assertTrue(Double.isNaN(component.getSolidDensity(170.0)));
  }

  /** Without a reference fluid the enthalpy is refused and not returned as an ideal gas value. */
  @Test
  void missingReferenceFluidIsReported() {
    PhasePureComponentSolid phase = new PhasePureComponentSolid();
    phase.setTemperature(200.0);
    phase.setPressure(1.0);
    phase.addComponent("CO2", 1.0, 1.0, 0);
    ComponentSolid component = (ComponentSolid) phase.getComponent(0);
    assertThrows(IllegalStateException.class, () -> component.getLogFugacityTemperatureDerivatives(phase));
  }

  /**
   * The wax phase uses the same relation. The difference to the liquid paraffin is the heat of fusion, corrected from
   * the melting point to the actual temperature with the heat capacity difference of the wax model.
   */
  @Test
  void waxReleasesItsHeatOfFusion() {
    double temperature = 310.0;
    double meltingPoint = 323.8;
    double fusionHeat = 54900.0;
    SystemInterface fluid = new SystemSrkEos(temperature, 5.0);
    fluid.addComponent("n-heptane", 0.5);
    fluid.addComponent("nC24", 0.5);
    fluid.setMixingRule("classic");
    fluid.addSolidComplexPhase("wax");
    PhaseInterface wax = fluid.getPhases()[5];
    wax.getComponent("nC24").setWaxFormer(true);
    wax.getComponent("nC24").setTriplePointTemperature(meltingPoint);
    wax.getComponent("nC24").setHeatOfFusion(fusionHeat);
    wax.setTemperature(temperature);
    wax.setPressure(5.0);
    wax.getComponent("n-heptane").setx(0.0);
    wax.getComponent("nC24").setx(1.0);
    wax.init(1.0, 2, 1, PhaseType.WAX, 1.0);

    SystemInterface liquid = new SystemSrkEos(temperature, 5.0);
    liquid.addComponent("nC24", 1.0);
    liquid.setMixingRule("classic");
    new ThermodynamicOperations(liquid).TPflash();
    liquid.init(3);

    // Heat capacity difference of the wax correlation in J/(mol K), with the molar mass in g/mol.
    double molarMass = wax.getComponent("nC24").getMolarMass() * 1000.0;
    double slope = -4.635e-4 * molarMass * 4.184;
    double heatCapacityStep = 0.3033 * molarMass * 4.184 + slope * temperature;
    double ratio = meltingPoint / temperature;
    double expected = fusionHeat - heatCapacityStep * (meltingPoint - temperature)
        + temperature * temperature * slope * (ratio - 1.0 - Math.log(ratio));
    double heat = liquid.getEnthalpy() - wax.getEnthalpy() / wax.getNumberOfMolesInPhase();
    assertEquals(expected, heat, 0.005 * fusionHeat);
  }

  /**
   * Solid Gibbs energy agrees with {@code H - T * S} for both the solid fugacity model and the EOS-properties mode.
   */
  @Test
  void solidGibbsEnergyMatchesEnthalpyMinusTemperatureTimesEntropy() {
    SystemInterface co2Fluid = flash("SRK", "CO2", 190.0, 1.5);
    PhaseSolid co2Solid = (PhaseSolid) co2Fluid.getPhase(0);
    assertEquals(PhaseType.SOLID, co2Solid.getType());

    co2Solid.setUseEosProperties(false);
    double solidGibbsFromHS = co2Solid.getEnthalpy() - co2Solid.getTemperature() * co2Solid.getEntropy();
    assertTrue(Double.isFinite(solidGibbsFromHS));
    assertEquals(solidGibbsFromHS, co2Solid.getGibbsEnergy(), 1.0e-9 * Math.abs(solidGibbsFromHS) + 1.0e-9);

    SystemInterface hexaneFluid = flash("SRK", "n-hexane", 170.0, 1.0);
    PhaseSolid hexaneSolid = (PhaseSolid) hexaneFluid.getPhase(0);
    assertEquals(PhaseType.SOLID, hexaneSolid.getType());

    hexaneSolid.setUseEosProperties(true);
    hexaneSolid.init(hexaneSolid.getNumberOfMolesInPhase(), hexaneSolid.getNumberOfComponents(), 2, PhaseType.SOLID,
        1.0);
    double eosGibbsFromHS = hexaneSolid.getEnthalpy() - hexaneSolid.getTemperature() * hexaneSolid.getEntropy();
    assertTrue(Double.isFinite(eosGibbsFromHS));
    assertEquals(eosGibbsFromHS, hexaneSolid.getGibbsEnergy(), 1.0e-9 * Math.abs(eosGibbsFromHS) + 1.0e-9);
  }
}

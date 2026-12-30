package neqsim.physicalproperties.methods.commonphasephysicalproperties.diffusivity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.diffusivity.DiluteIonTransport.Ion;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Independent limits and balance tests for phase and porous transport. */
class MaxwellStefanFluxTest {
  /**
   * Prepare an EOS phase with composition derivatives.
   *
   * @param temperature kelvin
   * @param pressure bar
   * @param methane methane moles per mole of carbon dioxide
   * @return initialized phase
   */
  private PhaseInterface phase(double temperature, double pressure, double methane) {
    var fluid = new SystemSrkEos(temperature, pressure);
    fluid.addComponent("CO2", 1);
    fluid.addComponent("methane", methane);
    fluid.setMixingRule("classic");
    fluid.init(0);
    fluid.init(3);
    return fluid.getPhase(0);
  }

  /** Check independent binary force and both velocity constraints. */
  @Test
  void eosFlux() {
    var state = phase(320, 65, 0.5);
    var props = state.getPhysicalProperties();
    props.diffusivityCalc = MaxwellStefanDiffusivity.darken(props, 2e-7, 2e-7);
    double[] gradient = {0.1, -0.1};
    double[] molar = MaxwellStefanFlux.fluid(state, gradient, false);
    double[] mass = MaxwellStefanFlux.fluid(state, gradient, true);
    double gamma = state.getReducedThermodynamicFactor(0, 0, 1);
    assertTrue(Math.abs(gamma - 1) > 1e-4);
    assertEquals(-2e-8 * gamma * 1e5 / state.getMolarVolume(), molar[0], 1e-14);
    assertEquals(-molar[0], molar[1], 1e-14);
    assertEquals(0, mass[0] * state.getComponent(0).getMolarMass() + mass[1] * state.getComponent(1).getMolarMass(),
        1e-15);
    assertThrows(IllegalArgumentException.class, () -> MaxwellStefanFlux.fluid(state, new double[] {1, 0}, true));
  }

  /** Trace species recovers the directional limiting coefficient. */
  @Test
  void predictiveLimit() {
    var props = phase(320, 65, 1e-10).getPhysicalProperties();
    double[][] data = {{1e-9, 2e-9}, {3e-9, 4e-9}};
    var model = MaxwellStefanDiffusivity.predictiveDarken(props, data);
    assertEquals(3e-9, model.getMaxwellStefanBinaryDiffusionCoefficient(0, 1), 1e-17);
    var equal = phase(320, 65, 1).getPhysicalProperties();
    model.setPhase(equal);
    double[][] result = model.calcDiffusionCoefficients(0, 0);
    assertEquals((4.0 / 3 + 24.0 / 7) * 0.5e-9, result[0][1], 1e-20);
  }

  /** Reproduce an SRK entropy scaling calculation at a pressure excluded from the fit. */
  @Test
  void entropyScreen() {
    var props = phase(313.45, 90, 1e-8).getPhysicalProperties();
    var model = MaxwellStefanDiffusivity.entropyScaled(props, -2.48613, 0.524175);
    assertEquals(2.5884e-8, model.getMaxwellStefanBinaryDiffusionCoefficient(0, 1), 2e-10);
  }

  /** Unequal pair frictions generate coupled flux even with a zero gradient for one species. */
  @Test
  void vacancyExchange() {
    double[][] pairs = {{0, 1, 2}, {1, 0, 3}, {2, 3, 0}};
    double[] x = {0.2, 0.3, 0.5};
    double[] j = MaxwellStefanFlux.lattice(x, pairs, new double[] {1, 0, -1}, 1);
    assertEquals(0, j[0] + j[1] + j[2], 1e-14);
    assertTrue(Math.abs(j[1]) > 1e-3);
    assertEquals(-1, 0.3 * j[0] - 0.2 * j[1] + (0.5 * j[0] - 0.2 * j[2]) / 2, 1e-14);
    assertEquals(0, 0.2 * j[1] - 0.3 * j[0] + (0.5 * j[1] - 0.3 * j[2]) / 3, 1e-14);
  }

  /** Wall drag recovers a single adsorbate and equal-mass Bosanquet limit. */
  @Test
  void stationaryMatrix() {
    double[] adsorbed = MaxwellStefanFlux.surface(new double[] {1}, new double[1][1], new double[] {2}, 3,
        new double[] {1e-10});
    assertEquals(-6e-10, adsorbed[0], 1e-20);
    double[] j = MaxwellStefanFlux.porousGas(new double[] {0.3, 0.7}, new double[][] {{0, 1e-5}, {1e-5, 0}},
        new double[] {1, -1}, 40, 300, new double[] {0.028, 0.028}, 1e-8, 0.25);
    double knudsen = 2e-8 / 3 * Math.sqrt(8 * 8.314462618 * 300 / (0.028 * Math.PI));
    assertEquals(-10 / (1e5 + 1 / knudsen), j[0], 1e-14);
    assertEquals(-j[0], j[1], 1e-16);
  }

  /** Reference values are directional and missing solutes must be explicit. */
  @Test
  void waterData() {
    assertEquals(1.49e-9, WaterDiffusionData.at298K("methane"));
    assertEquals(1.334e-9, WaterDiffusionData.at298K("Na+"));
    assertThrows(IllegalArgumentException.class, () -> WaterDiffusionData.at298K("unknown"));
  }

  /** Recover Nernst-Hartley salt diffusivity under zero current. */
  @Test
  void saltLimit() {
    Ion[] ions = {Ion.SODIUM, Ion.CHLORIDE};
    double[] j = DiluteIonTransport.flux(ions, new double[] {1, 1}, new double[] {1, 1});
    assertEquals(-2 * 1.334 * 2.032 / (1.334 + 2.032) * 1e-9, j[0], 1e-20);
    assertEquals(j[0], j[1], 1e-20);
    assertThrows(IllegalArgumentException.class,
        () -> DiluteIonTransport.flux(ions, new double[] {1, 2}, new double[] {1, 1}));
  }
}

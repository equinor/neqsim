package neqsim.thermo.phase;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.system.SystemCSPsrkEos;
import neqsim.thermo.system.SystemInterface;

public class PhaseCSPsrkEosTest {
  static PhaseCSPsrkEos p;

  @BeforeEach
  void setUp() {
    p = new PhaseCSPsrkEos();
  }

  @Test
  void testAddcomponent() {
    Assertions.assertEquals(0, p.getNumberOfComponents());

    p.addComponent("ethane", 0, 0, 0);
    Assertions.assertEquals(1, p.getNumberOfComponents());

    p.addComponent("methane", 0, 0, 1);
    Assertions.assertEquals(2, p.getNumberOfComponents());
  }

  /**
   * Exercises the public forced-gas path used in issue 5388.
   *
   * @param temperature gas temperature in kelvin
   * @param pressure absolute pressure in bar
   * @param expectedZ compressibility from the original SRK volume calculation
   */
  @ParameterizedTest
  @CsvSource({"240.0, 50.0, 0.7763733012227019", "158.0, 5.662, 0.915540746445"})
  void richGasInitializesReference(double temperature, double pressure, double expectedZ) {
    SystemInterface fluid = richGas(temperature, pressure);
    Assertions.assertEquals(1, fluid.getNumberOfPhases());
    PhaseCSPsrkEos phase = (PhaseCSPsrkEos) fluid.getPhase(0);
    PhaseSrkEos reference = phase.getRefBWRSPhase();
    Assertions.assertEquals(expectedZ, phase.getZ(), 1e-9);
    Assertions.assertEquals(temperature * phase.getNumberOfMolesInPhase() / phase.getF_scale_mix(),
        reference.getTemperature(), 1e-8);
    double referenceAttraction = ((ComponentEosInterface) reference.getComponent(0)).getaT();
    Assertions.assertEquals(phase.getA(), phase.getF_scale_mix() * phase.getH_scale_mix() * referenceAttraction,
        1e-9 * phase.getA());
    Assertions.assertTrue(Double.isFinite(reference.getF()));
    Assertions.assertTrue(Double.isFinite(phase.getF()));
    Assertions.assertTrue(Double.isFinite(phase.dFdV()));
    Assertions.assertTrue(Double.isFinite(phase.getHresTP()));
    Assertions.assertTrue(Double.isFinite(phase.getSresTP()));
    Assertions.assertTrue(Double.isFinite(phase.getCpres()));
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      double phi = phase.getComponent(i).getFugacityCoefficient();
      Assertions.assertTrue(Double.isFinite(phi) && phi > 0.0);
      ComponentEosInterface component = (ComponentEosInterface) phase.getComponent(i);
      Assertions
          .assertTrue(Double.isFinite(component.dFdN(phase, phase.getNumberOfComponents(), temperature, pressure)));
    }
  }

  /** An independent copy may change temperature without changing the source gas or its fugacities. */
  @Test
  void referenceBelongsToTheClonedPhase() {
    SystemInterface source = richGas(240.0, 50.0);
    PhaseCSPsrkEos original = (PhaseCSPsrkEos) source.getPhase(0);
    double originalF = original.getF();
    SystemInterface copy = source.clone();
    copy.setTemperature(255.0);
    copy.init(1);
    PhaseCSPsrkEos changed = (PhaseCSPsrkEos) copy.getPhase(0);
    Assertions.assertNotSame(original.getRefBWRSPhase(), changed.getRefBWRSPhase());
    Assertions.assertEquals(originalF, original.getF(), 1e-12);
    Assertions.assertNotEquals(originalF, changed.getF());
    double phi = changed.getComponent("methane").getFugacityCoefficient();
    Assertions.assertEquals(richGas(255.0, 50.0).getPhase(0).getComponent("methane").getFugacityCoefficient(), phi,
        1e-10);
  }

  /** A pure methane gas must map to the same temperature, pressure and molar volume. */
  @Test
  void methaneMapsOntoItself() {
    SystemInterface fluid = new SystemCSPsrkEos(240.0, 50.0);
    fluid.addComponent("methane", 2.7);
    fluid.setMixingRule(2);
    fluid.setNumberOfPhases(1);
    fluid.setMaxNumberOfPhases(1);
    fluid.init(0);
    fluid.init(2);
    PhaseCSPsrkEos gas = (PhaseCSPsrkEos) fluid.getPhase(0);
    PhaseSrkEos reference = gas.getRefBWRSPhase();
    Assertions.assertEquals(gas.getTemperature(), reference.getTemperature(), 1e-8);
    Assertions.assertEquals(gas.getPressure(), reference.getPressure(), 1e-8);
    Assertions.assertEquals(gas.getMolarVolume(), reference.getMolarVolume(), 1e-8);
    double moles = gas.getNumberOfMolesInPhase();
    Assertions.assertEquals(reference.getF(), gas.getF() / moles, 1e-10);
    Assertions.assertEquals(reference.getHresTP(), gas.getHresTP() / moles, 1e-7);
    Assertions.assertEquals(reference.getSresTP(), gas.getSresTP() / moles, 1e-9);
    Assertions.assertEquals(reference.getCpres(), gas.getCpres() / moles, 1e-8);
  }

  /** Checks the mixture Helmholtz derivatives on the same volume and mole basis as the mapped reference. */
  @Test
  void mixtureDerivativesFollowMappedHelmholtzEnergy() {
    SystemInterface fluid = richGas(240.0, 50.0);
    PhaseCSPsrkEos phase = (PhaseCSPsrkEos) fluid.getPhase(0);
    double volume = phase.getTotalVolume();
    double dt = 0.02;
    PhaseCSPsrkEos warm = atVolume(fluid.clone(), volume, 240.0 + dt);
    PhaseCSPsrkEos cool = atVolume(fluid.clone(), volume, 240.0 - dt);
    Assertions.assertEquals((warm.getF() - cool.getF()) / (2.0 * dt), phase.dFdT(), 1e-7);
    Assertions.assertEquals((warm.dFdT() - cool.dFdT()) / (2.0 * dt), phase.dFdTdT(), 1e-8);
    Assertions.assertEquals((warm.dFdV() - cool.dFdV()) / (2.0 * dt), phase.dFdTdV(), 1e-9);
    double dv = volume * 1e-4;
    double expandedF = atVolume(fluid.clone(), volume + dv, 240.0).getF();
    double compressedF = atVolume(fluid.clone(), volume - dv, 240.0).getF();
    Assertions.assertEquals((expandedF - compressedF) / (2.0 * dv), phase.dFdV(), 1e-9);
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      String name = phase.getComponent(i).getName();
      double dn = 0.001;
      SystemInterface plus = fluid.clone();
      plus.addComponent(name, dn);
      SystemInterface minus = fluid.clone();
      minus.addComponent(name, -dn);
      double derivative = (atVolume(plus, volume, 240.0).getF() - atVolume(minus, volume, 240.0).getF()) / (2.0 * dn);
      ComponentEosInterface component = (ComponentEosInterface) phase.getComponent(i);
      Assertions.assertEquals(derivative, component.dFdN(phase, phase.getNumberOfComponents(), 240.0, 50.0), 1e-6,
          name);
    }
  }

  /**
   * Recomputes a phase at a fixed total volume for a Helmholtz derivative check.
   *
   * @param fluid independently mutable gas
   * @param volume total volume in internal units
   * @param temperature temperature in kelvin
   * @return the recalculated phase
   */
  private static PhaseCSPsrkEos atVolume(SystemInterface fluid, double volume, double temperature) {
    fluid.setTemperature(temperature);
    fluid.init(0);
    PhaseCSPsrkEos phase = (PhaseCSPsrkEos) fluid.getPhase(0);
    phase.calcMolarVolume(false);
    phase.setMolarVolume(volume / fluid.getTotalNumberOfMoles());
    fluid.init(3);
    return phase;
  }

  /**
   * Initializes the four-component mixture from the field report.
   *
   * @param temperature gas temperature in kelvin
   * @param pressure absolute pressure in bar
   * @return gas initialized through the system API
   */
  private static SystemInterface richGas(double temperature, double pressure) {
    SystemInterface fluid = new SystemCSPsrkEos(temperature, pressure);
    fluid.addComponent("nitrogen", 1.17);
    fluid.addComponent("methane", 94.14);
    fluid.addComponent("ethane", 5.33);
    fluid.addComponent("propane", 1.1);
    fluid.setMixingRule(2);
    fluid.setNumberOfPhases(1);
    fluid.setMaxNumberOfPhases(1);
    fluid.setForcePhaseTypes(true);
    fluid.init(0);
    fluid.setPhaseType(0, PhaseType.GAS);
    fluid.init(3);
    return fluid;
  }
}

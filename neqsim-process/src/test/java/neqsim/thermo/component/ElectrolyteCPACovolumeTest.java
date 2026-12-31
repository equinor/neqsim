package neqsim.thermo.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;

class ElectrolyteCPACovolumeTest {
  private SystemElectrolyteCPAstatoil brine() {
    SystemElectrolyteCPAstatoil system = new SystemElectrolyteCPAstatoil(298.15, 1.0);
    system.addComponent("water", 1.0 / 0.018015);
    system.addComponent("Na+", 1.0);
    system.addComponent("Cl-", 1.0);
    system.setMixingRule(10);
    system.init(0);
    system.setNumberOfPhases(1);
    system.setPhaseType(0, PhaseType.AQUEOUS);
    system.init(1);
    return system;
  }

  @Test
  void ionOverrideSurvivesInitializationUntilExplicitReset() {
    SystemElectrolyteCPAstatoil system = brine();
    PhaseInterface phase = system.getPhase(0);
    double initialDensity = phase.getDensity();
    for (String name : new String[] {"Na+", "Cl-"}) {
      ComponentElectrolyteCPA ion = (ComponentElectrolyteCPA) phase.getComponent(name);
      double original = ion.getb();
      double diameter = ion.getLennardJonesMolecularDiameter();
      ion.setb(1.05 * original);
      system.init(1);
      system.init(1);
      assertEquals(1.05 * original, ion.getb(), 1e-12);
      assertEquals(diameter, ion.getLennardJonesMolecularDiameter(), 1e-12);
      assertNotEquals(initialDensity, phase.getDensity(), 1e-5);
      ion.initFurstParam();
      system.init(1);
      assertEquals(original, ion.getb(), 1e-12);
      assertEquals(initialDensity, phase.getDensity(), 1e-6);
    }
  }

  @Test
  void physicalDensityAndEosDensityUseTheirRespectiveVolumes() {
    SystemElectrolyteCPAstatoil system = brine();
    system.initPhysicalProperties();
    PhaseInterface phase = system.getPhase(0);
    double physical = phase.getDensity("kg/m3");
    assertTrue(physical > 0.0);
    assertEquals(phase.getPhysicalProperties().getDensity(), physical, 1e-8);
    assertEquals(phase.getMolarMass() * 1e5 / phase.getMolarVolume(), phase.getDensity(), 1e-8);
    assertNotEquals(phase.getDensity(), physical, 1e-5);
  }
}

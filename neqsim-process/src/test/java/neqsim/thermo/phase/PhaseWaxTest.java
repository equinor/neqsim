package neqsim.thermo.phase;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

public class PhaseWaxTest {
  static PhaseWax p;

  @BeforeEach
  void setUp() {
    p = new PhaseWax();
  }

  @Test
  void testAddcomponent() {
    Assertions.assertEquals(0, p.getNumberOfComponents());

    p.addComponent("ethane", 0, 0, 0);
    Assertions.assertEquals(1, p.getNumberOfComponents());

    p.addComponent("methane", 0, 0, 1);
    Assertions.assertEquals(2, p.getNumberOfComponents());
  }

  /** Reproduce the characterized oil in EvenSol/NeqSim-Colab#430 without a temporary component database. */
  @Test
  void waxVolumeUsesParaffinSpecificVolumes() {
    SystemInterface fluid = new SystemSrkEos(293.15, 50.0);
    fluid.addComponent("nitrogen", 0.5);
    fluid.addComponent("CO2", 2.5);
    fluid.addComponent("methane", 30.0);
    fluid.addComponent("ethane", 10.0);
    fluid.addComponent("propane", 5.0);
    fluid.addComponent("i-butane", 1.25);
    fluid.addComponent("n-butane", 1.25);
    fluid.addComponent("i-pentane", 0.25);
    fluid.addComponent("n-pentane", 0.25);
    fluid.addComponent("n-hexane", 0.125);
    fluid.addPlusFraction("C7", 50.225, 0.220, 0.840);
    fluid.getCharacterization().characterisePlusFraction();
    fluid.getWaxModel().addTBPWax();
    fluid.addSolidComplexPhase("wax");
    fluid.setMultiphaseWaxCheck(true);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();

    PhaseInterface wax = fluid.getPhase("wax");
    Assertions.assertEquals(0.0188, wax.getBeta(), 0.0001);
    // Independent mass-fraction form of the additive-volume rule. M is in g/mol, density in kg/m3.
    double specificVolume = 0.0;
    for (int i = 0; i < wax.getNumberOfComponents(); i++) {
      double molarMass = wax.getComponent(i).getMolarMass() * 1000.0;
      specificVolume += wax.getWtFrac(i) / (391.5 + 67.5 * Math.log(molarMass));
    }
    Assertions.assertEquals(1.0 / specificVolume, wax.getDensity("kg/m3"), 1.0e-6);
    Assertions.assertEquals(wax.getDensity(), wax.getDensity("kg/m3"), 1.0e-8);
    Assertions.assertEquals(wax.getMass() * specificVolume, wax.getVolume("m3"), 1.0e-12);
    Assertions.assertTrue(Double.isNaN(wax.getViscosity()));
    Assertions.assertTrue(Double.isNaN(wax.getViscosity("cP")));
    double phaseMass = wax.getMass();
    for (String name : new String[] {"gas", "oil"}) {
      PhaseInterface phase = fluid.getPhase(name);
      phaseMass += phase.getMass();
      Assertions.assertTrue(phase.getDensity("kg/m3") > 0.0);
      Assertions.assertTrue(phase.getViscosity("cP") > 0.0);
    }
    Assertions.assertEquals(phaseMass / fluid.getVolume("m3"), fluid.getDensity(), 1.0e-6);
  }
}

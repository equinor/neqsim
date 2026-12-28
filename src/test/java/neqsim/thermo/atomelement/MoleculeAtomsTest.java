package neqsim.thermo.atomelement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Tests of the atom counts that combustion and emission models share.
 *
 * @author ESOL
 * @version 1.0
 */
class MoleculeAtomsTest {
  /**
   * Makes a fluid with one component.
   *
   * @param name component name
   * @return the component
   */
  private static ComponentInterface component(String name) {
    SystemInterface fluid = new SystemSrkEos(298.15, 10.0);
    fluid.addComponent(name, 1.0);
    return fluid.getComponent(0);
  }

  /**
   * Counts the atoms of fuels, inert gases and alcohols.
   *
   * @param name component name
   * @param carbon expected carbon atoms
   * @param hydrogen expected hydrogen atoms
   * @param oxygen expected oxygen atoms
   */
  @ParameterizedTest
  @CsvSource({"methane,1,4,0", "propene,3,6,0", "ethylene,2,4,0", "n-pentane,5,12,0", "i-pentane,5,12,0",
      "2-m-C5,6,14,0", "M-cy-C5,6,12,0", "22-dim-C4,6,14,0", "c-hexane,6,12,0", "nC10,10,22,0", "benzene,6,6,0",
      "toluene,7,8,0", "p-Xylene,8,10,0", "ethylbenzene,8,10,0", "MEG,2,6,2", "methanol,1,4,1", "CO2,1,0,2", "CO,1,0,1",
      "hydrogen,0,2,0", "nitrogen,0,0,0", "water,0,2,1", "argon,0,0,0", "H2S,0,2,0"})
  void countsAtoms(String name, double carbon, double hydrogen, double oxygen) {
    MoleculeAtoms atoms = MoleculeAtoms.of(component(name));
    assertEquals(carbon, atoms.getCarbon(), 1e-12);
    assertEquals(hydrogen, atoms.getHydrogen(), 1e-12);
    assertEquals(oxygen, atoms.getOxygen(), 1e-12);
    assertEquals(carbon, MoleculeAtoms.carbonNumber(component(name)).getAsDouble(), 1e-12);
  }

  /**
   * Finds carbon in molecules that also hold other elements, and none in metals and salts.
   *
   * @param name component name
   * @param carbon expected carbon atoms
   */
  @ParameterizedTest
  @CsvSource({"R134a,2", "R12,1", "mercury,0", "SF6,0", "chlorine,0", "NaCl,0", "para-hydrogen,0"})
  void findsCarbonNextToOtherElements(String name, double carbon) {
    assertNull(MoleculeAtoms.of(component(name)));
    assertEquals(carbon, MoleculeAtoms.carbonNumber(component(name)).getAsDouble(), 1e-12);
  }

  /** A TBP fraction counts as the alkane with the same molar mass, whatever its name is. */
  @Test
  void tbpFractionIsAnAlkane() {
    SystemInterface fluid = new SystemSrkEos(298.15, 10.0);
    fluid.addTBPfraction("C7", 1.0, 0.100204, 0.70);
    fluid.addTBPfraction("heavy end", 1.0, 0.25, 0.85);
    assertEquals(7.0, MoleculeAtoms.of(fluid.getComponent(0)).getCarbon(), 1e-3);
    assertEquals(16.0, MoleculeAtoms.of(fluid.getComponent(0)).getHydrogen(), 1e-3);
    assertEquals((250.0 - 2.01588) / 14.02688, MoleculeAtoms.of(fluid.getComponent(1)).getCarbon(), 1e-9);
  }

  /** A formula that does not fit the molar mass is not trusted, and the carbon is then not known. */
  @Test
  void formulaMustFitTheMolarMass() {
    ComponentInterface component = component("propene");
    component.setComponentName("unknown fuel");
    component.setFormulae("C2H4");
    assertFalse(MoleculeAtoms.carbonNumber(component).isPresent());
    component.setFormulae(null);
    assertFalse(MoleculeAtoms.carbonNumber(component).isPresent());
    component.setComponentName("C3+");
    assertEquals(3.0, MoleculeAtoms.carbonNumber(component).getAsDouble(), 1e-12);
  }

  /** Unknown carbon stops the calculation with the component name, unless the amount can not matter. */
  @Test
  void unknownCarbonIsNotCountedAsZero() {
    SystemInterface fluid = new SystemSrkEos(298.15, 10.0);
    fluid.addComponent("methane", 0.99);
    fluid.addComponent("asphaltene", 0.01);
    fluid.init(0);
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> MoleculeAtoms.carbonPerMole(fluid));
    assertTrue(error.getMessage().contains("asphaltene"), error.getMessage());

    SystemInterface trace = new SystemSrkEos(298.15, 10.0);
    trace.addComponent("methane", 1.0);
    trace.addComponent("asphaltene", 1.0e-10);
    trace.init(0);
    assertEquals(1.0, MoleculeAtoms.carbonPerMole(trace), 1e-6);
  }

  /** Atoms of several molecules add up, and give the oxygen needed to burn them. */
  @Test
  void sumsMolecules() {
    MoleculeAtoms sum = new MoleculeAtoms();
    sum.add(MoleculeAtoms.of(component("methane")), 2.0);
    sum.add(MoleculeAtoms.of(component("CO")), 1.0);
    assertEquals(3.0, sum.getCarbon(), 1e-12);
    assertEquals(2.0 * 2.0 + 0.5, sum.getOxygenDemand(), 1e-12);
    assertFalse(sum.isCarbonMonoxide());
    assertTrue(MoleculeAtoms.of(component("CO")).isCarbonMonoxide());
  }
}

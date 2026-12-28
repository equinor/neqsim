package neqsim.process.equipment.flare;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.standards.gasquality.Standard_ISO6976;
import neqsim.thermo.atomelement.MoleculeAtoms;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Atoms, oxygen demand and heating value of one gas on its way to a flare.
 *
 * <p>
 * Each component is either a fuel or a gas that passes through the flame unchanged. A component is a fuel when its
 * atoms need more oxygen than the molecule already holds: C + H/4 + S - O/2 &gt; 0. Nitrogen, CO2, water, oxygen and
 * noble gases therefore pass through, and add neither heat nor carbon to the fuel.
 * </p>
 *
 * <p>
 * The heating values are the molar values of ISO 6976, the same as {@link Flare} uses. All amounts are for one mole of
 * the whole gas.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class FlareGasCombustion {
  /** Atoms in the fuel components. */
  final MoleculeAtoms fuel = new MoleculeAtoms();
  /** Atoms in the components that do not burn. */
  final MoleculeAtoms passing = new MoleculeAtoms();
  /** Carbon in carbon monoxide in the gas. It is also counted in {@link #fuel}. */
  double carbonInMonoxide = 0.0;
  /** Mass of the fuel components, g. */
  double fuelMass = 0.0;
  /** Mass of the components that do not burn, g. */
  double passingMass = 0.0;
  /** Lower (net) heating value, J. */
  final double lowerHeatingValue;
  /** Higher (gross) heating value, J. */
  final double higherHeatingValue;
  /** Components that may burn, but have no heating value or atoms in the data. */
  final List<String> componentsWithoutData;

  /**
   * Analyses the gas of a stream.
   *
   * @param gas stream to the flare
   */
  FlareGasCombustion(StreamInterface gas) {
    Standard_ISO6976 standard = gas.getISO6976("molar", 0.0, 15.55);
    standard.calculate();
    lowerHeatingValue = standard.getValue("InferiorCalorificValue") * 1000.0;
    higherHeatingValue = standard.getValue("SuperiorCalorificValue") * 1000.0;

    List<String> missing = new ArrayList<>();
    SystemInterface fluid = gas.getThermoSystem();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      ComponentInterface component = fluid.getComponent(i);
      if (component.getz() > 0.0) {
        addComponent(component);
        if (standard.getComponentsWithoutHeatingValue().contains(component.getComponentName())) {
          missing.add(component.getComponentName());
        }
      }
    }
    componentsWithoutData = Collections.unmodifiableList(missing);
  }

  /**
   * Adds one component to the fuel or to the gas that passes through.
   *
   * @param component component with its overall mole fraction
   */
  private void addComponent(ComponentInterface component) {
    double moles = component.getz();
    double molarMass = component.getMolarMass() * 1000.0;
    MoleculeAtoms atoms = MoleculeAtoms.of(component);
    if (atoms != null && atoms.getOxygenDemand() > 0.0) {
      fuel.add(atoms, moles);
      fuelMass += moles * molarMass;
      if (atoms.isCarbonMonoxide()) {
        carbonInMonoxide += moles;
      }
      return;
    }
    passingMass += moles * molarMass;
    if (atoms != null) {
      passing.add(atoms, moles);
    }
  }
}

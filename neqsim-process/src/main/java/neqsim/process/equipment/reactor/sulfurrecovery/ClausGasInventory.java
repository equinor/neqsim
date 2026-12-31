package neqsim.process.equipment.reactor.sulfurrecovery;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.apache.commons.math3.analysis.UnivariateFunction;
import org.apache.commons.math3.analysis.solvers.BrentSolver;
import org.apache.commons.math3.exception.NoBracketingException;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.sulfur.ClausGasSpecies;
import neqsim.thermo.util.sulfur.SulfurThermodynamics;

/**
 * Amounts of all species in a sulfur-recovery gas, and their total enthalpy with heats of formation.
 *
 * <p>
 * The energy balances of the furnace, boiler, converters and condensers use this class. Heats of reaction are not given
 * as separate numbers: they are the difference in enthalpy between the gas before and after the reaction. Elemental
 * sulfur is counted in atoms, and its enthalpy is that of the equilibrium mixture of S2 to S8. A fluid carries the same
 * sulfur as an equivalent amount of S8.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
final class ClausGasInventory {
  /** Reference temperature of the heats of formation [K]. */
  private static final double REFERENCE_TEMPERATURE_K = 298.15;

  /** Highest temperature where a heat-capacity polynomial of the component database is used [K]. */
  private static final double MAXIMUM_DATABASE_CP_TEMPERATURE_K = 1000.0;

  /** Heat capacity for components without one in the database, 4 R [J/(mol K)]. */
  private static final double DEFAULT_HEAT_CAPACITY = 33.3;

  /** Highest temperature in the search for an outlet temperature [K]. */
  private static final double MAXIMUM_TEMPERATURE_K = 4500.0;

  /** Accuracy of a calculated temperature [K]. */
  private static final double TEMPERATURE_TOLERANCE_K = 1.0e-7;

  /** Moles of each species, indexed with {@link ClausGasSpecies#ordinal()}. The place of S2 is not used. */
  private final double[] moles = new double[ClausGasSpecies.values().length];

  /** Atoms in elemental sulfur. */
  private double sulfurAtomMoles;

  /** Components that take no part in the reactions. */
  private final List<ComponentInterface> otherComponents;

  /** Moles of the components that take no part in the reactions. */
  private final double otherMoles;

  /**
   * Reads the overall amounts in a fluid.
   *
   * @param system fluid
   */
  ClausGasInventory(SystemInterface system) {
    double others = 0.0;
    List<ComponentInterface> components = new ArrayList<>();
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      ComponentInterface component = system.getPhase(0).getComponent(i);
      double amount = Math.max(0.0, component.getNumberOfmoles());
      ClausGasSpecies species = findSpecies(component.getComponentName());
      if (species != null) {
        moles[species.ordinal()] = amount;
      } else if ("S8".equals(component.getComponentName())) {
        sulfurAtomMoles = 8.0 * amount;
      } else if (amount > 0.0) {
        components.add(component);
        others += amount;
      }
    }
    otherComponents = Collections.unmodifiableList(components);
    otherMoles = others;
  }

  /**
   * Copies an inventory.
   *
   * @param source inventory to copy
   */
  ClausGasInventory(ClausGasInventory source) {
    System.arraycopy(source.moles, 0, moles, 0, moles.length);
    sulfurAtomMoles = source.sulfurAtomMoles;
    otherComponents = source.otherComponents;
    otherMoles = source.otherMoles;
  }

  /**
   * Finds the species of a component. S2 is left out, because elemental sulfur is counted in atoms.
   *
   * @param componentName name in the component database
   * @return species, or null if the component does not react
   */
  private static ClausGasSpecies findSpecies(String componentName) {
    for (ClausGasSpecies species : ClausGasSpecies.values()) {
      if (species != ClausGasSpecies.S2 && species.getComponentName().equals(componentName)) {
        return species;
      }
    }
    return null;
  }

  /**
   * Returns the amount of a species.
   *
   * @param species species, not S2
   * @return moles
   */
  double get(ClausGasSpecies species) {
    return moles[species.ordinal()];
  }

  /**
   * Adds or removes an amount of a species. The result is never negative.
   *
   * @param species species, not S2
   * @param change change in moles
   */
  void add(ClausGasSpecies species, double change) {
    moles[species.ordinal()] = Math.max(0.0, moles[species.ordinal()] + change);
  }

  /**
   * Returns the atoms in elemental sulfur.
   *
   * @return moles of atoms
   */
  double getSulfurAtomMoles() {
    return sulfurAtomMoles;
  }

  /**
   * Adds or removes elemental sulfur.
   *
   * @param change change in moles of atoms
   */
  void addSulfurAtoms(double change) {
    sulfurAtomMoles = Math.max(0.0, sulfurAtomMoles + change);
  }

  /**
   * Carries out the Claus reaction, 2 H2S + SO2 = 2 H2O + 3 S.
   *
   * @param extent moles of SO2 that react
   */
  void reactClaus(double extent) {
    add(ClausGasSpecies.H2S, -2.0 * extent);
    add(ClausGasSpecies.SO2, -extent);
    add(ClausGasSpecies.WATER, 2.0 * extent);
    addSulfurAtoms(3.0 * extent);
  }

  /**
   * Returns the moles of all species except elemental sulfur.
   *
   * @return moles
   */
  double getNonSulfurMoles() {
    double sum = otherMoles;
    for (double amount : moles) {
      sum += amount;
    }
    return sum;
  }

  /**
   * Returns the components that take no part in the reactions.
   *
   * @return unmodifiable list
   */
  List<ComponentInterface> getOtherComponents() {
    return otherComponents;
  }

  /**
   * Returns the moles of the components that take no part in the reactions.
   *
   * @return moles
   */
  double getOtherMoles() {
    return otherMoles;
  }

  /**
   * Copies the moles of the reacting species.
   *
   * @return moles in the order of {@link ClausGasSpecies#values()}
   */
  double[] getSpeciesMoles() {
    return moles.clone();
  }

  /**
   * Replaces the amounts of the reacting species and of elemental sulfur.
   *
   * @param equilibriumMoles moles in the order of {@link ClausGasSpecies#values()}, with sulfur atoms in the place of
   * S2
   */
  void setEquilibriumMoles(double[] equilibriumMoles) {
    System.arraycopy(equilibriumMoles, 0, moles, 0, moles.length);
    moles[ClausGasSpecies.S2.ordinal()] = 0.0;
    sulfurAtomMoles = equilibriumMoles[ClausGasSpecies.S2.ordinal()];
  }

  /**
   * Writes the amounts back to a fluid that has all species.
   *
   * @param system fluid to change; it must be flashed afterwards
   */
  void applyTo(SystemInterface system) {
    for (ClausGasSpecies species : ClausGasSpecies.values()) {
      if (species != ClausGasSpecies.S2) {
        SulfurProcessUtil.setMoles(system, species.getComponentName(), moles[species.ordinal()]);
      }
    }
    SulfurProcessUtil.setMoles(system, "S8", sulfurAtomMoles / 8.0);
  }

  /**
   * Calculates the total ideal-gas enthalpy, with heats of formation and with sulfur as an equilibrium of S2 to S8.
   *
   * <p>
   * Components that do not react get their heat of formation left out, because it cancels in every balance.
   * </p>
   *
   * @param temperatureK temperature [K]
   * @param pressureBar total pressure [bar]
   * @return enthalpy [J], relative to the elements at 298.15 K
   */
  double enthalpyJ(double temperatureK, double pressureBar) {
    double sum = 0.0;
    for (ClausGasSpecies species : ClausGasSpecies.values()) {
      double amount = moles[species.ordinal()];
      if (amount > 0.0) {
        sum += amount * species.enthalpyJPerMol(temperatureK);
      }
    }
    for (ComponentInterface component : otherComponents) {
      sum += component.getNumberOfmoles() * databaseHeatJPerMol(component, temperatureK);
    }
    double nonSulfurMoles = Math.max(getNonSulfurMoles(), 1.0e-30);
    return sum + SulfurThermodynamics.calculateVapourState(temperatureK, pressureBar, nonSulfurMoles, sulfurAtomMoles)
        .getEnthalpyJ();
  }

  /**
   * Finds the temperature where a gas has a wanted enthalpy.
   *
   * @param enthalpyAtTemperature enthalpy minus the wanted value [J] as a function of temperature [K]; it must increase
   * with temperature
   * @param minimumTemperatureK lowest temperature to try [K]
   * @param equipmentName name for the error message
   * @return temperature [K]
   * @throws IllegalStateException if the energy balance has no solution up to 4500 K
   */
  static double solveTemperature(UnivariateFunction enthalpyAtTemperature, double minimumTemperatureK,
      String equipmentName) {
    try {
      return new BrentSolver(TEMPERATURE_TOLERANCE_K).solve(200, enthalpyAtTemperature, minimumTemperatureK,
          MAXIMUM_TEMPERATURE_K);
    } catch (NoBracketingException ex) {
      throw new IllegalStateException("The energy balance of '" + equipmentName + "' has no solution between "
          + minimumTemperatureK + " and " + MAXIMUM_TEMPERATURE_K + " K", ex);
    }
  }

  /**
   * Integrates the ideal-gas heat capacity of the component database from 298.15 K.
   *
   * <p>
   * The polynomials have degree four, so one Simpson step with four intervals (Boole's rule) is exact. They are not
   * reliable at furnace temperature. The heat capacity is therefore constant above 1000 K.
   * </p>
   *
   * @param component component that does not react
   * @param temperatureK temperature [K]
   * @return enthalpy relative to 298.15 K [J/mol]
   */
  private static double databaseHeatJPerMol(ComponentInterface component, double temperatureK) {
    double end = Math.min(temperatureK, MAXIMUM_DATABASE_CP_TEMPERATURE_K);
    double quarter = 0.25 * (end - REFERENCE_TEMPERATURE_K);
    double integral = quarter * 2.0 / 45.0
        * (7.0 * databaseHeatCapacity(component, REFERENCE_TEMPERATURE_K)
            + 32.0 * databaseHeatCapacity(component, REFERENCE_TEMPERATURE_K + quarter)
            + 12.0 * databaseHeatCapacity(component, REFERENCE_TEMPERATURE_K + 2.0 * quarter)
            + 32.0 * databaseHeatCapacity(component, REFERENCE_TEMPERATURE_K + 3.0 * quarter)
            + 7.0 * databaseHeatCapacity(component, end));
    return integral + databaseHeatCapacity(component, end) * (temperatureK - end);
  }

  /**
   * Reads a heat capacity from the component database.
   *
   * @param component component
   * @param temperatureK temperature [K]
   * @return heat capacity, or 4 R when the database has none [J/(mol K)]
   */
  private static double databaseHeatCapacity(ComponentInterface component, double temperatureK) {
    double heatCapacity = component.getCp0(temperatureK);
    return heatCapacity > 0.0 ? heatCapacity : DEFAULT_HEAT_CAPACITY;
  }
}

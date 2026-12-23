package neqsim.process.equipment.reactor;

import java.util.UUID;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Isothermal gas-phase equilibrium of a carbon, hydrogen, oxygen, nitrogen and sulfur inventory.
 *
 * <p>
 * The equilibrium composition depends only on the amounts of the elements, the temperature and the pressure. The
 * calculation therefore starts from any set of species with the correct element amounts:
 * </p>
 *
 * <ol>
 * <li>Scale the element flows to a fixed reactor size. {@link GibbsReactor} uses absolute amounts for its trace floor
 * and its convergence tolerance, so without scaling a small feed would be solved less accurately than a large one.</li>
 * <li>Distribute the elements over CO, CO2, H2, H2O and, only if oxygen is short, CH4. This start has no free oxygen
 * next to combustible gas, so the solver does not have to burn it.</li>
 * <li>Minimize the Gibbs energy at constant temperature and pressure.</li>
 * <li>Scale the result back to the actual flow.</li>
 * </ol>
 *
 * <p>
 * Solid carbon is not a product species. Nitrogen is inert and sulfur is present as H2S.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class SyngasEquilibrium {
  /** Total atom flow of the scaled calculation in mol/s. */
  private static final double REFERENCE_ATOM_FLOW = 1000.0;

  /** Smallest flow given to a species that is absent from the starting composition, in mol/s. */
  private static final double TRACE_FLOW = 1.0e-20;

  /** Fraction of the Newton step used in each iteration. Convergence takes a few hundred iterations. */
  private static final double COMPOSITION_DAMPING = 0.05;

  /** Largest number of Newton iterations. */
  private static final int MAXIMUM_ITERATIONS = 5000;

  /** Largest accepted relative error of the carbon, hydrogen and oxygen balances. */
  private static final double ELEMENT_TOLERANCE = 1.0e-5;

  /** Seconds per hour. */
  private static final double SECONDS_PER_HOUR = 3600.0;

  /** Carbon in the gas in mol/hr. */
  private final double carbon;
  /** Hydrogen atoms in mol/hr, including those in water. */
  private final double hydrogen;
  /** Oxygen atoms in mol/hr, including those in water. */
  private final double oxygen;
  /** Nitrogen gas in mol/hr. */
  private final double nitrogenGas;
  /** Sulfur in mol/hr. */
  private final double sulfur;
  /** Factor from the scaled calculation (mol/s) to the actual flow (mol/hr). */
  private final double flowScale;

  /**
   * Creates an equilibrium calculation for the given element flows.
   *
   * @param carbon carbon atoms in mol/hr
   * @param hydrogen hydrogen atoms in mol/hr
   * @param oxygen oxygen atoms in mol/hr
   * @param nitrogenGas nitrogen gas (N2) in mol/hr
   * @param sulfur sulfur atoms in mol/hr
   * @throws IllegalArgumentException if a flow is negative or not finite, or if the elements cannot form a gas without
   * solid carbon
   */
  SyngasEquilibrium(double carbon, double hydrogen, double oxygen, double nitrogenGas, double sulfur) {
    for (double flow : new double[] {carbon, hydrogen, oxygen, nitrogenGas, sulfur}) {
      if (!Double.isFinite(flow) || flow < 0.0) {
        throw new IllegalArgumentException("Element flows must be finite and non-negative");
      }
    }
    this.carbon = carbon;
    this.hydrogen = hydrogen;
    this.oxygen = oxygen;
    this.nitrogenGas = nitrogenGas;
    this.sulfur = sulfur;
    this.flowScale = (carbon + hydrogen + oxygen + 2.0 * nitrogenGas + sulfur) / REFERENCE_ATOM_FLOW;
    requireGasProducts();
  }

  /**
   * Checks that all carbon can leave as gas. Methane binds the most hydrogen per carbon and carbon monoxide the least
   * oxygen, so carbon beyond O + H/4 has no gas species to go to.
   */
  private void requireGasProducts() {
    double freeHydrogen = hydrogen - 2.0 * sulfur;
    if (carbon + hydrogen + oxygen <= 0.0 || freeHydrogen < 0.0) {
      throw new IllegalArgumentException("The feed has no carbon, hydrogen and oxygen that can form syngas");
    }
    if (carbon > oxygen + freeHydrogen / 4.0) {
      throw new IllegalArgumentException("Too little oxygen and steam to gasify the converted carbon; solid carbon "
          + "would remain. Increase the equivalence ratio or the steam rate, or lower the carbon conversion");
    }
  }

  /**
   * Solves the equilibrium at the given temperature and pressure.
   *
   * @param name name of the returned stream
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param id calculation identifier
   * @return syngas stream at the actual flow
   * @throws IllegalStateException if the solver does not converge or the element balances do not close
   */
  Stream solve(String name, double temperature, double pressure, UUID id) {
    Stream feed = new Stream(name + " elements", createStartingFluid(temperature, pressure));
    feed.run(id);

    GibbsReactor reactor = new GibbsReactor(name + " Gibbs", feed);
    reactor.setUseAllDatabaseSpecies(false);
    reactor.setDampingComposition(COMPOSITION_DAMPING);
    reactor.setMaxIterations(MAXIMUM_ITERATIONS);
    reactor.setConvergenceTolerance(1.0e-6);
    reactor.setEnergyMode(GibbsReactor.EnergyMode.ISOTHERMAL);
    if (nitrogenGas > 0.0) {
      reactor.setComponentAsInert("nitrogen");
    }
    reactor.run(id);

    SystemInterface products = reactor.getOutletStream().getThermoSystem();
    if (!reactor.hasConverged() || !elementsClose(products)) {
      throw new IllegalStateException("Syngas equilibrium did not converge at " + temperature + " K and " + pressure
          + " bara after " + reactor.getActualIterations() + " iterations");
    }

    Stream syngas = new Stream(name, products.clone());
    syngas.setFlowRate(products.getTotalNumberOfMoles() * flowScale, "mole/hr");
    syngas.run(id);
    return syngas;
  }

  /**
   * Builds the starting fluid with the exact element amounts, scaled to the reference size.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return initialized fluid
   */
  private SystemInterface createStartingFluid(double temperature, double pressure) {
    // Carbon takes oxygen first (CO). Carbon that finds no oxygen becomes methane.
    double carbonMonoxide = Math.min(carbon, oxygen);
    double methane = carbon - carbonMonoxide;
    double hydrogenGas = (hydrogen - 2.0 * sulfur) / 2.0 - 2.0 * methane;

    // Remaining oxygen is bound as water, then as CO2. Only a feed with excess air keeps free oxygen.
    double remainingOxygen = oxygen - carbonMonoxide;
    double water = Math.min(remainingOxygen, hydrogenGas);
    hydrogenGas -= water;
    remainingOxygen -= water;
    double carbonDioxide = Math.min(remainingOxygen, carbonMonoxide);
    carbonMonoxide -= carbonDioxide;
    remainingOxygen -= carbonDioxide;

    SystemInterface fluid = new SystemSrkEos(temperature, pressure);
    addScaled(fluid, "methane", methane);
    addScaled(fluid, "hydrogen", hydrogenGas);
    addScaled(fluid, "CO", carbonMonoxide);
    addScaled(fluid, "CO2", carbonDioxide);
    addScaled(fluid, "water", water);
    addScaled(fluid, "oxygen", remainingOxygen / 2.0);
    if (nitrogenGas > 0.0) {
      addScaled(fluid, "nitrogen", nitrogenGas);
    }
    if (sulfur > 0.0) {
      addScaled(fluid, "H2S", sulfur);
    }
    fluid.setMixingRule("classic");
    fluid.init(0);
    return fluid;
  }

  /**
   * Adds one species at the reference scale.
   *
   * @param fluid fluid to extend
   * @param component component name
   * @param flow actual flow in mol/hr
   */
  private void addScaled(SystemInterface fluid, String component, double flow) {
    fluid.addComponent(component, Math.max(flow / flowScale, TRACE_FLOW), "mole/sec");
  }

  /**
   * Compares the elements in the products with the feed. The solver tolerance limits the last step, not the balance, so
   * the balance is checked separately.
   *
   * @param products product fluid at the reference scale
   * @return true if carbon, hydrogen and oxygen are conserved
   */
  private boolean elementsClose(SystemInterface products) {
    double co = amount(products, "CO");
    double co2 = amount(products, "CO2");
    double methane = amount(products, "methane");
    double water = amount(products, "water");
    double carbonOut = co + co2 + methane;
    double hydrogenOut = 2.0 * (amount(products, "hydrogen") + water + amount(products, "H2S")) + 4.0 * methane;
    double oxygenOut = co + 2.0 * co2 + water + 2.0 * amount(products, "oxygen");
    double largestError = Math.max(Math.abs(carbonOut - carbon / flowScale),
        Math.max(Math.abs(hydrogenOut - hydrogen / flowScale), Math.abs(oxygenOut - oxygen / flowScale)));
    return largestError <= ELEMENT_TOLERANCE * REFERENCE_ATOM_FLOW;
  }

  /**
   * Returns the amount of a component.
   *
   * @param fluid fluid
   * @param component component name
   * @return amount in mol/s, zero if the component is absent
   */
  private static double amount(SystemInterface fluid, String component) {
    return fluid.hasComponent(component) ? fluid.getComponent(component).getNumberOfmoles() : 0.0;
  }

  /**
   * Returns the enthalpy flow of a stream with the elements at 25 C as reference, so that heats of reaction are
   * included.
   *
   * @param stream gas stream
   * @return enthalpy flow in J/hr
   */
  static double formationEnthalpyPerHour(Stream stream) {
    SystemInterface fluid = stream.getThermoSystem().clone();
    fluid.setUseIdealGasEnthalpyOfFormation(true);
    fluid.init(2);
    return fluid.getEnthalpy() * SECONDS_PER_HOUR;
  }
}

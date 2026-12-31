package neqsim.process.equipment.reactor;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Utility methods shared by hydrogen-production reactor screening models.
 *
 * <p>
 * The methods in this class keep component handling and simple syngas metrics consistent across SMR, ATR, and POX unit
 * models. They intentionally avoid route-specific assumptions except for common syngas component names and
 * lower-heating-value constants.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
final class HydrogenProductionUtils {
  /** Molar lower heating value of hydrogen in MJ per normal cubic metre. */
  private static final double H2_LHV_MJ_PER_NM3 = 10.78;

  /** Molar lower heating value of carbon monoxide in MJ per normal cubic metre. */
  private static final double CO_LHV_MJ_PER_NM3 = 12.63;

  /** Molar lower heating value of methane in MJ per normal cubic metre. */
  private static final double CH4_LHV_MJ_PER_NM3 = 35.88;

  /** Small positive mole amount used to seed products for Gibbs calculations. */
  private static final double TRACE_MOLES = 1.0e-20;

  /** Composition damping used by syngas Gibbs screening reactors. */
  private static final double SYNGAS_GIBBS_DAMPING = 1.0e-2;

  /** Convergence tolerance used by syngas Gibbs screening reactors. */
  private static final double SYNGAS_GIBBS_TOLERANCE = 1.0e-5;

  /** Total atom flow in mol/s of the scaled calculation. The Gibbs solver has absolute limits for small amounts. */
  private static final double REFERENCE_ATOM_FLOW = 1000.0;

  /** Start of the search for the adiabatic temperature, in K. */
  private static final double FIRST_ADIABATIC_TEMPERATURE = 1300.0;

  /** Lowest temperature in the search for the adiabatic temperature, in K. */
  private static final double LOWEST_ADIABATIC_TEMPERATURE = 500.0;

  /** Highest temperature in the search for the adiabatic temperature, in K. */
  private static final double HIGHEST_ADIABATIC_TEMPERATURE = 3300.0;

  /** First step in the search for the adiabatic temperature, in K. */
  private static final double ADIABATIC_SEARCH_STEP = 200.0;

  /** Accepted error of the adiabatic temperature in K. */
  private static final double ADIABATIC_TOLERANCE_K = 0.05;

  /** Common syngas species required by the equilibrium and reporting models. */
  private static final String[] SYNGAS_COMPONENTS = {"methane", "water", "oxygen", "hydrogen", "CO", "CO2", "nitrogen"};

  /**
   * Private constructor for utility class.
   */
  private HydrogenProductionUtils() {
  }

  /**
   * Ensures common syngas components exist in a thermodynamic system.
   *
   * @param system thermodynamic system to update
   */
  static void ensureSyngasComponents(SystemInterface system) {
    for (String componentName : SYNGAS_COMPONENTS) {
      ensureComponent(system, componentName);
    }
    system.createDatabase(true);
    system.init(0);
    system.init(3);
  }

  /**
   * Ensures a component exists in a thermodynamic system.
   *
   * @param system thermodynamic system to update
   * @param componentName NeqSim component name
   */
  static void ensureComponent(SystemInterface system, String componentName) {
    if (!system.hasComponent(componentName)) {
      system.addComponent(componentName, TRACE_MOLES, "mole/sec");
    }
  }

  /**
   * Creates a configured Gibbs reactor for syngas equilibrium work.
   *
   * @param name reactor name
   * @param inletStream reactor inlet stream
   * @param energyMode Gibbs reactor energy mode
   * @return configured reactor
   */
  static GibbsReactor createSyngasGibbsReactor(String name, StreamInterface inletStream,
      GibbsReactor.EnergyMode energyMode) {
    GibbsReactor reactor = new GibbsReactor(name, inletStream);
    reactor.setUseAllDatabaseSpecies(false);
    reactor.setDampingComposition(SYNGAS_GIBBS_DAMPING);
    reactor.setMaxIterations(6000);
    reactor.setConvergenceTolerance(SYNGAS_GIBBS_TOLERANCE);
    reactor.setEnergyMode(energyMode);
    if (inletStream.getThermoSystem().hasComponent("nitrogen")) {
      reactor.setComponentAsInert("nitrogen");
    }
    return reactor;
  }

  /**
   * Finds the equilibrium of a feed that reacts without heat exchange. The enthalpy, with the heat of formation, is the
   * same in the feed and in the products.
   *
   * <p>
   * The enthalpy of an equilibrium gas increases with temperature, so there is one solution. It is found with the
   * Illinois method and equilibrium calculations at constant temperature. Those start without free oxygen next to fuel,
   * which makes them reliable also when all oxygen is used.
   * </p>
   *
   * @param name name for messages
   * @param feed feed with temperature, pressure and amounts
   * @param id calculation identifier
   * @return products at the adiabatic temperature, with the amounts of the feed
   * @throws IllegalStateException if the equilibrium or the energy balance has no solution
   */
  static SystemInterface solveAdiabaticEquilibrium(String name, SystemInterface feed, UUID id) {
    double target = formationEnthalpyW(feed);
    double lower = FIRST_ADIABATIC_TEMPERATURE;
    double lowerError = formationEnthalpyW(solveEquilibrium(name, feed, lower, id)) - target;
    double upper = lower;
    double upperError = lowerError;
    while (lowerError > 0.0 || upperError < 0.0) {
      double next = lowerError > 0.0 ? lower - ADIABATIC_SEARCH_STEP : upper + ADIABATIC_SEARCH_STEP;
      if (next < LOWEST_ADIABATIC_TEMPERATURE || next > HIGHEST_ADIABATIC_TEMPERATURE) {
        throw new IllegalStateException(
            name + ": the adiabatic temperature is not between " + LOWEST_ADIABATIC_TEMPERATURE + " and "
                + HIGHEST_ADIABATIC_TEMPERATURE + " K. Check the amount of oxygen and the feed temperature");
      }
      double error = formationEnthalpyW(solveEquilibrium(name, feed, next, id)) - target;
      if (next < lower) {
        upper = lower;
        upperError = lowerError;
        lower = next;
        lowerError = error;
      } else {
        lower = upper;
        lowerError = upperError;
        upper = next;
        upperError = error;
      }
    }
    if (upper == lower) {
      return solveEquilibrium(name, feed, lower, id);
    }
    double tolerance = (upperError - lowerError) / (upper - lower) * ADIABATIC_TOLERANCE_K;
    int previousSide = 0;
    for (int iteration = 0; iteration < 60; iteration++) {
      double temperature = (lower * upperError - upper * lowerError) / (upperError - lowerError);
      SystemInterface products = solveEquilibrium(name, feed, temperature, id);
      double error = formationEnthalpyW(products) - target;
      if (Math.abs(error) <= tolerance) {
        return products;
      }
      int side = error < 0.0 ? -1 : 1;
      if (side < 0) {
        lower = temperature;
        lowerError = error;
        upperError = previousSide == side ? upperError / 2.0 : upperError;
      } else {
        upper = temperature;
        upperError = error;
        lowerError = previousSide == side ? lowerError / 2.0 : lowerError;
      }
      previousSide = side;
    }
    throw new IllegalStateException(name + ": the adiabatic energy balance did not converge");
  }

  /**
   * Calculates the equilibrium of a feed at a given temperature and the pressure of the feed.
   *
   * @param name name for messages
   * @param feed feed with pressure and amounts
   * @param temperatureK temperature in K
   * @param id calculation identifier
   * @return products with the amounts of the feed
   * @throws IllegalStateException if the solver does not converge
   */
  private static SystemInterface solveEquilibrium(String name, SystemInterface feed, double temperatureK, UUID id) {
    SystemInterface start = feed.clone();
    ensureSyngasComponents(start);
    double scale = redistributeElements(name, start);
    start.setTemperature(temperatureK);
    start.init(0);
    Stream scaledFeed = new Stream(name + " elements", start);
    scaledFeed.run(id);
    GibbsReactor reactor = createSyngasGibbsReactor(name + " equilibrium", scaledFeed,
        GibbsReactor.EnergyMode.ISOTHERMAL);
    reactor.setDampingComposition(0.05);
    reactor.run(id);
    SystemInterface products = reactor.getOutletStream().getThermoSystem().clone();
    if (!reactor.hasConverged() || !hasSameElements(start, products)) {
      throw new IllegalStateException(name + ": the syngas equilibrium did not converge at " + temperatureK + " K");
    }
    // The flash of a stream gives one gas phase. An init(0) alone leaves two phases, with a wrong enthalpy.
    Stream result = new Stream(name + " products", products);
    result.setFlowRate(products.getTotalNumberOfMoles() * scale, "mole/sec");
    result.run(id);
    return result.getThermoSystem();
  }

  /**
   * Scales a fluid to a fixed size and binds the free oxygen, without a change of the elements. Carbon takes oxygen
   * first, then hydrogen, and the rest makes carbon dioxide.
   *
   * @param name name for messages
   * @param fluid fluid with all syngas components
   * @return factor from the scaled amounts back to the real ones
   */
  private static double redistributeElements(String name, SystemInterface fluid) {
    double[] atoms = elements(fluid);
    double carbon = atoms[0];
    double hydrogen = atoms[1];
    double oxygen = atoms[2];
    if (!(carbon + hydrogen > 0.0)) {
      throw new IllegalStateException(name + ": the feed has no methane, hydrogen, steam or carbon oxide");
    }
    double carbonMonoxide = Math.min(carbon, oxygen);
    double methane = carbon - carbonMonoxide;
    double hydrogenGas = hydrogen / 2.0 - 2.0 * methane;
    double freeOxygen = oxygen - carbonMonoxide;
    double water = Math.min(freeOxygen, hydrogenGas);
    hydrogenGas -= water;
    freeOxygen -= water;
    double carbonDioxide = Math.min(freeOxygen, carbonMonoxide);
    carbonMonoxide -= carbonDioxide;
    freeOxygen -= carbonDioxide;

    double scale = (carbon + hydrogen + oxygen) / REFERENCE_ATOM_FLOW;
    double[] flows = new double[fluid.getNumberOfComponents()];
    for (int i = 0; i < flows.length; i++) {
      double flow;
      switch (fluid.getComponent(i).getComponentName()) {
      case "methane":
        flow = methane;
        break;
      case "hydrogen":
        flow = hydrogenGas;
        break;
      case "CO":
        flow = carbonMonoxide;
        break;
      case "CO2":
        flow = carbonDioxide;
        break;
      case "water":
        flow = water;
        break;
      case "oxygen":
        flow = freeOxygen / 2.0;
        break;
      default:
        flow = fluid.getComponent(i).getNumberOfmoles();
        break;
      }
      flows[i] = Math.max(flow / scale, TRACE_MOLES);
    }
    fluid.setMolarFlowRates(flows);
    return scale;
  }

  /**
   * Counts the atoms in methane, hydrogen, carbon oxides, water and oxygen.
   *
   * @param fluid fluid with all syngas components
   * @return carbon, hydrogen and oxygen atoms in mol/s
   */
  private static double[] elements(SystemInterface fluid) {
    double methane = getComponentMoles(fluid, "methane");
    double carbonMonoxide = getComponentMoles(fluid, "CO");
    double carbonDioxide = getComponentMoles(fluid, "CO2");
    double water = getComponentMoles(fluid, "water");
    return new double[] {methane + carbonMonoxide + carbonDioxide,
        4.0 * methane + 2.0 * (getComponentMoles(fluid, "hydrogen") + water),
        carbonMonoxide + 2.0 * (carbonDioxide + getComponentMoles(fluid, "oxygen")) + water};
  }

  /**
   * Compares the mass before and after, and the atoms when no other component can take part in the reactions.
   *
   * @param before start of the calculation
   * @param after products
   * @return true when both agree
   */
  private static boolean hasSameElements(SystemInterface before, SystemInterface after) {
    double massBefore = before.getTotalNumberOfMoles() * before.getMolarMass();
    double massAfter = after.getTotalNumberOfMoles() * after.getMolarMass();
    boolean same = Math.abs(massAfter - massBefore) <= 1.0e-5 * massBefore;
    if (before.getNumberOfComponents() == SYNGAS_COMPONENTS.length) {
      double[] first = elements(before);
      double[] second = elements(after);
      for (int i = 0; i < first.length; i++) {
        same &= Math.abs(second[i] - first[i]) <= 1.0e-5 * REFERENCE_ATOM_FLOW;
      }
    }
    return same;
  }

  /**
   * Gets the enthalpy flow with the elements at 25 C as reference, so that heat of reaction is included.
   *
   * @param fluid fluid with flow
   * @return enthalpy flow in W
   */
  static double formationEnthalpyW(SystemInterface fluid) {
    SystemInterface basis = fluid.clone();
    basis.setUseIdealGasEnthalpyOfFormation(true);
    basis.init(3);
    return basis.getEnthalpy();
  }

  /**
   * Gets the amount of a component in a system.
   *
   * @param system thermodynamic system
   * @param componentName component name
   * @return component amount in the stream basis, or zero if absent
   */
  static double getComponentMoles(SystemInterface system, String componentName) {
    try {
      if (system.hasComponent(componentName)) {
        return Math.max(0.0, system.getComponent(componentName).getNumberOfmoles());
      }
    } catch (Exception ex) {
      return 0.0;
    }
    return 0.0;
  }

  /**
   * Gets the mole fraction of a component.
   *
   * @param system thermodynamic system
   * @param componentName component name
   * @return component mole fraction, or zero if absent
   */
  static double getMoleFraction(SystemInterface system, String componentName) {
    try {
      if (system.hasComponent(componentName)) {
        return Math.max(0.0, system.getPhase(0).getComponent(componentName).getz());
      }
    } catch (Exception ex) {
      return 0.0;
    }
    return 0.0;
  }

  /**
   * Calculates methane conversion between two systems.
   *
   * @param inletSystem inlet thermodynamic system
   * @param outletSystem outlet thermodynamic system
   * @return methane conversion fraction between zero and one
   */
  static double calculateMethaneConversion(SystemInterface inletSystem, SystemInterface outletSystem) {
    double methaneIn = getComponentMoles(inletSystem, "methane");
    if (methaneIn <= 0.0) {
      return 0.0;
    }
    double methaneOut = getComponentMoles(outletSystem, "methane");
    return clamp((methaneIn - methaneOut) / methaneIn, 0.0, 1.0);
  }

  /**
   * Calculates the steam-to-carbon ratio for a hydrocarbon reforming feed.
   *
   * @param system thermodynamic system
   * @return water-to-methane molar ratio
   */
  static double calculateSteamToCarbonRatio(SystemInterface system) {
    double methane = getComponentMoles(system, "methane");
    if (methane <= 0.0) {
      return Double.NaN;
    }
    return getComponentMoles(system, "water") / methane;
  }

  /**
   * Calculates the oxygen-to-carbon ratio for an oxygen-blown syngas feed.
   *
   * @param system thermodynamic system
   * @return oxygen-to-methane molar ratio
   */
  static double calculateOxygenToCarbonRatio(SystemInterface system) {
    double methane = getComponentMoles(system, "methane");
    if (methane <= 0.0) {
      return Double.NaN;
    }
    return getComponentMoles(system, "oxygen") / methane;
  }

  /**
   * Estimates dry syngas lower heating value from H2, CO, and CH4 fractions.
   *
   * @param system syngas thermodynamic system
   * @return lower heating value in MJ/Nm3
   */
  static double estimateDrySyngasLhvMjPerNm3(SystemInterface system) {
    double h2 = getMoleFraction(system, "hydrogen");
    double co = getMoleFraction(system, "CO");
    double ch4 = getMoleFraction(system, "methane");
    double water = getMoleFraction(system, "water");
    double dryFactor = Math.max(1.0e-12, 1.0 - water);
    return (h2 * H2_LHV_MJ_PER_NM3 + co * CO_LHV_MJ_PER_NM3 + ch4 * CH4_LHV_MJ_PER_NM3) / dryFactor;
  }

  /**
   * Extracts a compact syngas composition map.
   *
   * @param system thermodynamic system
   * @return ordered component mole-fraction map
   */
  static Map<String, Double> extractSyngasComposition(SystemInterface system) {
    Map<String, Double> composition = new LinkedHashMap<String, Double>();
    for (String componentName : SYNGAS_COMPONENTS) {
      double fraction = getMoleFraction(system, componentName);
      if (fraction > 1.0e-10) {
        composition.put(componentName, fraction);
      }
    }
    return composition;
  }

  /**
   * Bounds a value to a closed interval.
   *
   * @param value value to bound
   * @param minimum lower bound
   * @param maximum upper bound
   * @return bounded value
   */
  static double clamp(double value, double minimum, double maximum) {
    return Math.max(minimum, Math.min(maximum, value));
  }
}

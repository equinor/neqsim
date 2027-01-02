package neqsim.process.safety.overpressure;

import java.util.List;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Package-private immutable set of the fluid properties that relief valve sizing needs for gas, liquid and two-phase
 * flow.
 *
 * <p>
 * The properties belong to the fluid that reaches the relief valve. That is the fluid after the restriction for a leak
 * ({@link #afterRestriction}) and the vapour that boils off for a fire ({@link #boiling}).
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class ReliefPhaseProperties {
  /** Largest accepted change of enthalpy through a restriction in J/kg. */
  private static final double ENTHALPY_TOLERANCE_J_PER_KG = 10.0;
  /** Largest accepted change of entropy in an isentropic pressure change in J/(kg K). */
  private static final double ENTROPY_TOLERANCE_J_PER_KG_K = 0.1;
  /** Width in K of the temperature interval in which the first gas is located. */
  private static final double BOILING_TOLERANCE_K = 0.02;
  /** First step in K when searching for the temperature where gas appears. */
  private static final double FIRST_SEARCH_STEP_K = 2.0;
  /** Number of search steps. Every step is 1.5 times the one before, so that 12 steps cover about 500 K. */
  private static final int MAX_SEARCH_STEPS = 12;
  /** Lowest and highest temperature in K that the search accepts. */
  private static final double[] SEARCH_LIMITS_K = {50.0, 1000.0};

  /** Phase of the relieving stream. */
  final ReliefPhase phase;
  /** Temperature in K. */
  final double temperatureK;
  /** Molar mass in kg/mol. */
  final double molarMassKgPerMol;
  /** Compressibility factor (dimensionless). */
  final double compressibility;
  /** Isentropic exponent of the gas (dimensionless), or NaN for a stream with liquid. */
  final double specificHeatRatio;
  /** Bulk density in kg/m3. */
  final double densityKgPerM3;
  /** Viscosity of the most viscous phase in Pa s. */
  final double viscosityPaS;
  /** Mass fraction of gas (dimensionless). */
  final double gasMassFraction;
  /** Gas density in kg/m3, or NaN without gas. */
  final double gasDensityKgPerM3;
  /** Density of all liquid together in kg/m3, or NaN without liquid. */
  final double liquidDensityKgPerM3;
  /** Heat needed to boil off one kg of gas in J/kg, or NaN when gas and liquid are not both present. */
  final double latentHeatJPerKg;
  /** Heat capacity of all liquid together in J/(kg K), or NaN without liquid. */
  final double liquidHeatCapacityJPerKgK;

  /**
   * Reads the properties of a flashed stream.
   *
   * @param state fluid after a flash, with initialized thermodynamic and physical properties
   */
  private ReliefPhaseProperties(SystemInterface state) {
    double gasMass = 0.0;
    double gasDensity = Double.NaN;
    double liquidMass = 0.0;
    double liquidVolume = 0.0;
    double liquidHeatCapacity = 0.0;
    double highestViscosity = 0.0;
    for (int i = 0; i < state.getNumberOfPhases(); i++) {
      PhaseInterface part = state.getPhase(i);
      double mass = part.getNumberOfMolesInPhase() * part.getMolarMass();
      double density = part.getPhysicalProperties().getDensity();
      highestViscosity = Math.max(highestViscosity, part.getPhysicalProperties().getViscosity());
      if (part.getType() == PhaseType.GAS) {
        gasMass += mass;
        gasDensity = density;
      } else {
        liquidMass += mass;
        liquidVolume += mass / density;
        liquidHeatCapacity += mass * part.getCp("J/kgK");
      }
    }
    boolean hasGas = gasMass > 0.0;
    boolean hasLiquid = liquidMass > 0.0;
    phase = !hasLiquid ? ReliefPhase.VAPOUR : hasGas ? ReliefPhase.TWO_PHASE : ReliefPhase.LIQUID;
    temperatureK = state.getTemperature();
    molarMassKgPerMol = state.getMolarMass("kg/mol");
    compressibility = state.getZ();
    specificHeatRatio = hasLiquid ? Double.NaN
        : isentropicExponent(state.getKappa(), ReliefFluidState.idealHeatCapacityRatio(state));
    gasMassFraction = gasMass / (gasMass + liquidMass);
    gasDensityKgPerM3 = gasDensity;
    liquidDensityKgPerM3 = hasLiquid ? liquidMass / liquidVolume : Double.NaN;
    double gasVolume = hasGas ? gasMass / gasDensity : 0.0;
    densityKgPerM3 = (gasMass + liquidMass) / (gasVolume + liquidVolume);
    viscosityPaS = highestViscosity;
    latentHeatJPerKg = hasGas && hasLiquid ? latentHeatJPerKg(state, state) : Double.NaN;
    liquidHeatCapacityJPerKgK = hasLiquid ? liquidHeatCapacity / liquidMass : Double.NaN;
  }

  /**
   * Returns the real isentropic exponent when the gas nozzle formula can use it, and otherwise the ideal gas ratio.
   * Close to the dew point the real exponent can be below one, where the formula is not defined.
   *
   * @param realExponent isentropic exponent of the real gas
   * @param idealRatio ideal gas ratio of heat capacities
   * @return exponent above one
   */
  private static double isentropicExponent(double realExponent, double idealRatio) {
    return Double.isFinite(realExponent) && realExponent > 1.0 ? realExponent : idealRatio;
  }

  /**
   * Finds the fluid at a given pressure and temperature.
   *
   * @param fluid fluid; not changed
   * @param pressureBara pressure in bara
   * @param temperatureK temperature in K
   * @return properties of the relieving fluid
   */
  static ReliefPhaseProperties at(SystemInterface fluid, double pressureBara, double temperatureK) {
    SystemInterface state = flash(fluid, pressureBara, temperatureK);
    state.initProperties();
    return new ReliefPhaseProperties(state);
  }

  /**
   * Finds the fluid after an isentropic pressure change from its present state (PS flash).
   *
   * @param fluid fluid at the operating pressure and temperature; not changed
   * @param pressureBara relieving pressure in bara
   * @return properties of the relieving fluid
   * @throws IllegalStateException if no state with the same entropy is found
   */
  static ReliefPhaseProperties compressedTo(SystemInterface fluid, double pressureBara) {
    SystemInterface state = flash(fluid, fluid.getPressure("bara"), fluid.getTemperature());
    state.init(2);
    double entropy = state.getEntropy();
    state.setPressure(pressureBara, "bara");
    new ThermodynamicOperations(state).PSflash(entropy);
    state.initProperties();
    if (!(Math.abs(state.getEntropy() - entropy) <= ENTROPY_TOLERANCE_J_PER_KG_K * state.getMass("kg"))) {
      throw new IllegalStateException(
          "the temperature at the relieving pressure was not found. Give the relieving temperature");
    }
    return new ReliefPhaseProperties(state);
  }

  /**
   * Finds the fluid after a restriction. The restriction does no work and has no time to exchange heat, so the enthalpy
   * is the same before and after (PH flash).
   *
   * @param fluid fluid before the restriction; not changed
   * @param inletPressureBara pressure before the restriction in bara
   * @param inletTemperatureK temperature before the restriction in K
   * @param outletPressureBara pressure after the restriction in bara
   * @param warnings list that receives a message when the state cannot be found
   * @return properties after the restriction, or null when they cannot be found
   */
  private static ReliefPhaseProperties afterRestriction(SystemInterface fluid, double inletPressureBara,
      double inletTemperatureK, double outletPressureBara, List<String> warnings) {
    try {
      SystemInterface state = flash(fluid, inletPressureBara, inletTemperatureK);
      state.init(2);
      double enthalpy = state.getEnthalpy();
      state.setPressure(outletPressureBara, "bara");
      new ThermodynamicOperations(state).PHflash(enthalpy);
      state.initProperties();
      if (!(Math.abs(state.getEnthalpy() - enthalpy) <= ENTHALPY_TOLERANCE_J_PER_KG * state.getMass("kg"))) {
        throw new IllegalStateException("enthalpy is not conserved");
      }
      return new ReliefPhaseProperties(state);
    } catch (RuntimeException ex) {
      warnings.add("WARNING: the fluid at " + outletPressureBara + " bara after the restriction was not found ("
          + ex.getMessage() + "); the relief valve cannot be sized from this scenario");
      return null;
    }
  }

  /**
   * Gives a scenario the phase and the properties of the fluid after it has passed a restriction.
   *
   * <p>
   * If the state after the restriction is not found, the scenario is marked as two-phase without the other properties.
   * The sizing then reports missing data, instead of a valve that is sized for gas.
   * </p>
   *
   * @param builder scenario builder
   * @param fluid fluid before the restriction; not changed
   * @param inlet state before the restriction
   * @param inletPressureBara pressure before the restriction in bara
   * @param outletPressureBara pressure after the restriction in bara
   * @param reliefRateKgPerS relief rate; without flow the state before the restriction is kept
   * @param warnings list that receives messages
   */
  static void applyAfterRestriction(ReliefScenario.Builder builder, SystemInterface fluid, ReliefFluidState inlet,
      double inletPressureBara, double outletPressureBara, double reliefRateKgPerS, List<String> warnings) {
    builder.phase(inlet.phase).specificHeatRatio(Double.NaN).densityKgPerM3(inlet.densityKgPerM3);
    if (reliefRateKgPerS <= 0.0) {
      return;
    }
    ReliefPhaseProperties relieved = afterRestriction(fluid, inletPressureBara, inlet.temperatureK, outletPressureBara,
        warnings);
    if (relieved == null) {
      builder.phase(ReliefPhase.TWO_PHASE);
      return;
    }
    relieved.applyTo(builder);
    warnings.add("Phase, temperature and properties are after the restriction, at " + outletPressureBara + " bara");
  }

  /**
   * Finds the vapour that boils off from the liquid in a vessel at the relief pressure.
   *
   * <p>
   * If gas and liquid are already both present at the given temperature, that state is used. If there is only liquid,
   * it is heated until the first gas appears (bubble point). For one component the boiling temperature is found
   * directly from the pressure. A gas mixture says nothing about the liquid in the vessel, so it gives no result.
   * </p>
   *
   * @param fluid vessel content; not changed
   * @param pressureBara relief pressure in bara
   * @param temperatureK start temperature in K
   * @return boiling fluid, or null when gas and liquid cannot exist together
   */
  static BoilingState boiling(SystemInterface fluid, double pressureBara, double temperatureK) {
    try {
      SystemInterface[] pair = fluid.getNumberOfComponents() == 1 ? pureSaturation(fluid, pressureBara)
          : mixtureBoiling(fluid, pressureBara, temperatureK);
      if (pair == null || !hasGas(pair[1]) || !hasLiquid(pair[0])) {
        return null;
      }
      SystemInterface state = pair[1];
      pair[0].init(2);
      state.init(2);
      double latentHeat = latentHeatJPerKg(pair[0], state);
      if (!Double.isFinite(latentHeat) || latentHeat <= 0.0) {
        return null;
      }
      SystemInterface vapour = state.phaseToSystem(state.getPhaseNumberOfPhase(PhaseType.GAS));
      vapour.initProperties();
      return new BoilingState(new ReliefPhaseProperties(vapour), latentHeat);
    } catch (Exception ex) {
      return null;
    }
  }

  /**
   * Finds the boiling point of a single component.
   *
   * @param fluid pure fluid; not changed
   * @param pressureBara pressure in bara
   * @return state that holds the boiling liquid, and state that holds the gas (here the same state)
   * @throws Exception if the pressure is above the critical pressure or the solver fails
   */
  private static SystemInterface[] pureSaturation(SystemInterface fluid, double pressureBara) throws Exception {
    SystemInterface state = fluid.clone();
    state.setPressure(pressureBara, "bara");
    new ThermodynamicOperations(state).bubblePointTemperatureFlash();
    return new SystemInterface[] {state, state};
  }

  /**
   * Heats a liquid mixture until the first gas appears.
   *
   * <p>
   * The search uses the ordinary TP flash. It therefore also works for oil and water together, where a bubble point
   * calculation for one liquid would stop at a temperature that is too low. The step grows until gas is found, and the
   * interval is then halved.
   * </p>
   *
   * @param fluid mixture; not changed
   * @param pressureBara pressure in bara
   * @param startTemperatureK start temperature in K
   * @return state that holds the boiling liquid, and first state with gas; or null when no gas appears
   */
  private static SystemInterface[] mixtureBoiling(SystemInterface fluid, double pressureBara,
      double startTemperatureK) {
    SystemInterface state = flash(fluid, pressureBara, startTemperatureK);
    if (hasGas(state)) {
      return new SystemInterface[] {state, state};
    }
    SystemInterface liquid = state;
    double withoutGas = startTemperatureK;
    double withGas = startTemperatureK;
    double step = FIRST_SEARCH_STEP_K;
    for (int i = 0; i < MAX_SEARCH_STEPS && !hasGas(state); i++) {
      liquid = state;
      withoutGas = withGas;
      withGas = Math.max(SEARCH_LIMITS_K[0], Math.min(SEARCH_LIMITS_K[1], withGas + step));
      state = flash(fluid, pressureBara, withGas);
      step *= 1.5;
    }
    if (!hasGas(state)) {
      return null;
    }
    while (withGas - withoutGas > BOILING_TOLERANCE_K) {
      double middle = 0.5 * (withGas + withoutGas);
      SystemInterface trial = flash(fluid, pressureBara, middle);
      if (hasGas(trial)) {
        withGas = middle;
        state = trial;
      } else {
        withoutGas = middle;
        liquid = trial;
      }
    }
    return new SystemInterface[] {liquid, state};
  }

  /**
   * Flashes a copy of the fluid at a given pressure and temperature.
   *
   * @param fluid fluid; not changed
   * @param pressureBara pressure in bara
   * @param temperatureK temperature in K
   * @return flashed copy
   */
  private static SystemInterface flash(SystemInterface fluid, double pressureBara, double temperatureK) {
    SystemInterface state = fluid.clone();
    state.setPressure(pressureBara, "bara");
    state.setTemperature(temperatureK);
    new ThermodynamicOperations(state).TPflash();
    return state;
  }

  /**
   * Checks if a flashed fluid has gas.
   *
   * @param state flashed fluid
   * @return true with a gas phase
   */
  private static boolean hasGas(SystemInterface state) {
    return state.hasPhaseType(PhaseType.GAS);
  }

  /**
   * Checks if a flashed fluid has a phase other than gas.
   *
   * @param state flashed fluid
   * @return true with an oil, liquid or water phase
   */
  private static boolean hasLiquid(SystemInterface state) {
    return state.getNumberOfPhases() > (hasGas(state) ? 1 : 0);
  }

  /**
   * Calculates the heat needed to boil off one kg of gas at constant temperature and pressure.
   *
   * <p>
   * Gas and liquid have different compositions in a mixture, so the difference between their enthalpies per kg is not
   * the heat of vaporisation. Instead, each component i is moved from the liquid to the gas in the amount y<sub>i</sub>
   * that the gas contains: L = &Sigma; y<sub>i</sub> (h<sub>i,gas</sub> - h<sub>i,liquid</sub>) / &Sigma; y<sub>i</sub>
   * M<sub>i</sub>, with partial molar enthalpies. The ideal gas part is the same in both phases and cancels, so only
   * the residual part from the equation of state is needed. For one component this is equal to the enthalpy difference.
   * With oil and water, a component is taken from the liquid that holds most of it. The water can be gone in the first
   * state with gas, so the liquids are read from the state just before it.
   * </p>
   *
   * @param liquidState flashed fluid with the liquid that boils, with initialized thermodynamic properties
   * @param gasState flashed fluid with the gas at nearly the same temperature, also initialized
   * @return heat of vaporisation in J/kg gas
   */
  private static double latentHeatJPerKg(SystemInterface liquidState, SystemInterface gasState) {
    PhaseInterface gas = gasState.getPhase(PhaseType.GAS);
    double heat = 0.0;
    for (int i = 0; i < gas.getNumberOfComponents(); i++) {
      double y = gas.getComponent(i).getx();
      PhaseInterface source = null;
      for (int j = 0; j < liquidState.getNumberOfPhases(); j++) {
        PhaseInterface candidate = liquidState.getPhase(j);
        if (candidate.getType() != PhaseType.GAS && (source == null || candidate.getComponent(i)
            .getNumberOfMolesInPhase() > source.getComponent(i).getNumberOfMolesInPhase())) {
          source = candidate;
        }
      }
      heat += y * (gas.getComponent(i).getHresTP(gas.getTemperature())
          - source.getComponent(i).getHresTP(source.getTemperature()));
    }
    return heat / gas.getMolarMass();
  }

  /**
   * Copies the properties to a relief scenario.
   *
   * @param builder scenario builder
   */
  void applyTo(ReliefScenario.Builder builder) {
    builder.phase(phase).reliefTemperatureK(temperatureK).molarMassKgPerMol(molarMassKgPerMol)
        .compressibility(compressibility).specificHeatRatio(specificHeatRatio).densityKgPerM3(densityKgPerM3)
        .viscosityPaS(viscosityPaS).gasMassFraction(gasMassFraction).gasDensityKgPerM3(gasDensityKgPerM3)
        .liquidDensityKgPerM3(liquidDensityKgPerM3).latentHeatJPerKg(latentHeatJPerKg)
        .liquidHeatCapacityJPerKgK(liquidHeatCapacityJPerKgK);
  }

  /**
   * Vapour from a boiling liquid, and the heat needed to make it.
   *
   * @author ESOL
   * @version 1.0
   */
  static final class BoilingState {
    /** Properties of the vapour. */
    final ReliefPhaseProperties vapour;
    /** Heat of vaporisation in J per kg vapour. */
    final double latentHeatJPerKg;

    /**
     * Creates the result.
     *
     * @param vapour properties of the vapour
     * @param latentHeatJPerKg heat of vaporisation in J per kg vapour
     */
    private BoilingState(ReliefPhaseProperties vapour, double latentHeatJPerKg) {
      this.vapour = vapour;
      this.latentHeatJPerKg = latentHeatJPerKg;
    }
  }
}

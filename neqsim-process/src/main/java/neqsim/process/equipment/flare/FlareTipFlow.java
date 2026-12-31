package neqsim.process.equipment.flare;

import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Shared isothermal flare-tip flow screening for Flare and FlareStack. The inlet is cloned; an expansion path, upstream
 * header capacity and vendor tip performance are not solved here.
 */
final class FlareTipFlow {
  /** Maximum iterations for the sonic-pressure fixed point. */
  private static final int MAX_SONIC_ITERATIONS = 50;

  /** Relative Mach tolerance for sonic convergence. */
  static final double SONIC_TOLERANCE = 1.0e-8;

  private FlareTipFlow() {
  }

  /**
   * State in the tip opening.
   *
   * @param pressureBar absolute opening pressure in bara
   * @param density bulk flashed density in kg/m3
   * @param velocity velocity in m/s
   * @param mach gas-phase Mach number (NaN when there is no gas)
   * @param gasOnly whether the flashed state is exclusively gas
   */
  record State(double pressureBar, double density, double velocity, double mach, boolean gasOnly) {
  }

  /**
   * Finds the tip state at ambient pressure or the pressure required to screen sonic discharge at the specified mass
   * rate and inlet temperature. This does not establish that upstream pressure is sufficient.
   *
   * @param inlet relief stream fluid
   * @param massFlow positive mass flow in kg/s
   * @param diameter inner tip diameter in m
   * @param ambientPressure ambient pressure in bara
   * @param equipment equipment label for diagnostics
   * @return tip state
   */
  static State calculate(SystemInterface inlet, double massFlow, double diameter, double ambientPressure,
      String equipment) {
    double massFlux = massFlow / (Math.PI * diameter * diameter / 4.0);
    if (!Double.isFinite(massFlux) || massFlux <= 0.0) {
      throw new IllegalArgumentException(equipment + ": positive finite tip mass flux required");
    }
    SystemInterface tipGas = inlet.clone();
    State state = flash(tipGas, ambientPressure, massFlux, equipment);
    if (state.mach() <= 1.0 || Double.isNaN(state.mach())) {
      return state;
    }
    // At fixed mass rate and temperature, velocity falls almost as 1/P. Retain the FlareStack sonic iteration.
    for (int iteration = 0; iteration < MAX_SONIC_ITERATIONS; iteration++) {
      state = flash(tipGas, state.pressureBar() * state.mach(), massFlux, equipment);
      if (Math.abs(state.mach() - 1.0) < SONIC_TOLERANCE) {
        return state;
      }
    }
    throw new IllegalStateException(equipment + ": found no pressure with sonic flow in a tip of " + diameter
        + " m. Check the relief rate and the tip diameter.");
  }

  private static State flash(SystemInterface tipGas, double pressure, double massFlux, String equipment) {
    if (!Double.isFinite(pressure) || pressure <= 0.0) {
      throw new IllegalStateException(equipment + ": invalid calculated tip pressure " + pressure);
    }
    tipGas.setPressure(pressure, "bara");
    new ThermodynamicOperations(tipGas).TPflash();
    // Third-order initialization gives the derivatives required by the gas speed of sound.
    tipGas.init(3);
    tipGas.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    double density = tipGas.getDensity("kg/m3");
    if (!Double.isFinite(density) || density <= 0.0) {
      throw new IllegalStateException(
          equipment + ": no valid gas density in the tip at " + pressure + " bara, got " + density + " kg/m3");
    }
    double velocity = massFlux / density;
    boolean hasGas = tipGas.hasPhaseType("gas");
    double soundSpeed = hasGas ? tipGas.getPhase("gas").getSoundSpeed() : Double.NaN;
    if (!Double.isFinite(velocity) || (hasGas && (!Double.isFinite(soundSpeed) || soundSpeed <= 0.0))) {
      throw new IllegalStateException(equipment + ": invalid tip velocity or gas speed of sound");
    }
    double mach = hasGas ? velocity / soundSpeed : Double.NaN;
    return new State(pressure, density, velocity, mach, hasGas && tipGas.getNumberOfPhases() == 1);
  }
}

package neqsim.thermodynamicoperations.flashops;

import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.system.SystemInterface;

/** Wanted volume and internal energy of a pure fluid, and how far a state is from them. */
final class PureComponentVUSpecification {
  /** Largest relative error in volume and in energy of an accepted state. */
  static final double ACCEPTED_RESIDUAL = 1.0e-7;

  private static final double CRITICAL_IDEAL_PRESSURE_RATIO = 3.0;

  private final double volume;
  private final double internalEnergy;

  /**
   * Create a specification.
   *
   * @param volume total volume in NeqSim internal volume units (1e-5 m3)
   * @param internalEnergy total internal energy in J
   * @throws IllegalArgumentException if the volume is not positive or a value is not finite
   */
  PureComponentVUSpecification(double volume, double internalEnergy) {
    if (!Double.isFinite(volume) || volume <= 0.0) {
      throw new IllegalArgumentException("VU flash needs a finite, positive volume, got " + volume);
    }
    if (!Double.isFinite(internalEnergy)) {
      throw new IllegalArgumentException("VU flash needs a finite internal energy, got " + internalEnergy);
    }
    this.volume = volume;
    this.internalEnergy = internalEnergy;
  }

  double getVolume() {
    return volume;
  }

  double getInternalEnergy() {
    return internalEnergy;
  }

  /**
   * Tell whether the wanted volume is smaller than about the critical volume.
   *
   * <p>
   * At the critical point the ideal gas pressure is three to four times the real pressure for ordinary fluids.
   * </p>
   *
   * @param state pure fluid with the wanted number of moles
   * @return {@code true} for a liquid-like volume, {@code false} for a gas-like one
   */
  boolean isDense(SystemInterface state) {
    return idealGasPressurePerKelvin(state) * state.getPhase(0).getComponent(0).getTC() > CRITICAL_IDEAL_PRESSURE_RATIO
        * state.getPhase(0).getComponent(0).getPC();
  }

  /**
   * Ideal gas pressure at the wanted volume, per kelvin.
   *
   * @param state pure fluid with the wanted number of moles
   * @return pressure divided by temperature in bara/K
   */
  double idealGasPressurePerKelvin(SystemInterface state) {
    return state.getTotalNumberOfMoles() * ThermodynamicConstantsInterface.R / volume;
  }

  /**
   * Largest of the relative volume error and the scaled energy error.
   *
   * <p>
   * The zero point of the energy is arbitrary, so the energy can be close to zero for an ordinary state. The error is
   * therefore scaled by {@code n R T} when that is larger than the energy itself.
   * </p>
   *
   * @param state state to check
   * @return residual, 0 for a perfect match, or positive infinity when the state has no finite volume or energy
   */
  double residual(SystemInterface state) {
    double energyScale = Math.max(Math.abs(internalEnergy),
        state.getTotalNumberOfMoles() * ThermodynamicConstantsInterface.R * state.getTemperature());
    double volumeError = Math.abs(state.getVolume() - volume) / volume;
    double energyError = Math.abs(state.getInternalEnergy() - internalEnergy) / energyScale;
    double residual = Math.max(volumeError, energyError);
    return Double.isFinite(residual) ? residual : Double.POSITIVE_INFINITY;
  }

  boolean isMetBy(SystemInterface state) {
    return state.getPressure() > 0.0 && state.getTemperature() > 0.0 && residual(state) <= ACCEPTED_RESIDUAL;
  }
}

package neqsim.process.equipment.separator;

import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * Density, viscosity and actual volume flow of the gas, oil and water in one flashed fluid.
 *
 * <p>
 * The entrainment model needs these nine numbers from the same state. Phases are found by type and never by index,
 * because phase number 0 is not always the gas. A phase type that is absent has zero density, viscosity and flow. The
 * object is immutable, so it keeps the state from before the carry-over is moved between the phases.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class SeparatorPhaseState {
  /** Fluid that the values were read from; used to see whether the state is still current. */
  private final SystemInterface source;

  /** Gas properties. */
  final PhaseValues gas;

  /** Oil properties. */
  final PhaseValues oil;

  /** Water properties. */
  final PhaseValues water;

  /**
   * Reads the phase values of a flashed fluid.
   *
   * @param system flashed fluid; its physical properties are initialised here
   */
  SeparatorPhaseState(SystemInterface system) {
    system.initPhysicalProperties();
    source = system;
    gas = new PhaseValues(system, PhaseType.GAS);
    oil = new PhaseValues(system, PhaseType.OIL);
    water = new PhaseValues(system, PhaseType.AQUEOUS);
  }

  /**
   * Tells whether this state was read from the given fluid object.
   *
   * @param system fluid to compare with
   * @return true when the values were read from this very object
   */
  boolean isReadFrom(SystemInterface system) {
    return source == system;
  }

  /** Values of all phases of one type. */
  static final class PhaseValues {
    /** Density [kg/m3], 0 when the phase type is absent. */
    final double density;

    /** Dynamic viscosity [Pa.s], 0 when the phase type is absent. */
    final double viscosity;

    /** Actual volume of the phase per time unit of the fluid [m3/s], 0 when the phase type is absent. */
    final double volumeFlow;

    /**
     * Reads one phase type. Density and viscosity come from the first phase of the type. The flow is the sum, because a
     * CO2-rich fluid can have two phases of type oil.
     *
     * @param system fluid with initialised physical properties
     * @param type phase type to read
     */
    PhaseValues(SystemInterface system, PhaseType type) {
      double firstDensity = 0.0;
      double firstViscosity = 0.0;
      double totalFlow = 0.0;
      for (int i = 0; i < system.getNumberOfPhases(); i++) {
        PhaseInterface phase = system.getPhase(i);
        if (phase.getType() != type) {
          continue;
        }
        double phaseDensity = phase.getPhysicalProperties().getDensity();
        if (firstDensity <= 0.0) {
          firstDensity = phaseDensity;
          firstViscosity = phase.getPhysicalProperties().getViscosity();
        }
        if (phaseDensity > 0.0) {
          totalFlow += phase.getNumberOfMolesInPhase() * phase.getMolarMass() / phaseDensity;
        }
      }
      density = firstDensity;
      viscosity = firstViscosity;
      volumeFlow = totalFlow;
    }
  }
}

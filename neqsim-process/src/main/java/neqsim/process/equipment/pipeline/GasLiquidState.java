package neqsim.process.equipment.pipeline;

import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * Properties of the gas and of all liquid together, for flow models that know one gas and one liquid.
 *
 * <p>
 * Oil and water are combined: the volume flows are added, and density and viscosity are weighted by volume. The phases
 * are found by type, not by number, so the result does not depend on their order.
 * </p>
 *
 * @author NeqSim development team
 * @version 1.0
 */
final class GasLiquidState {

  /** Gas density in kg/m3. */
  private double gasDensity = 50.0;
  /** Density of all liquid in kg/m3. */
  private double liquidDensity = 800.0;
  /** Gas viscosity in Pa s. */
  private double gasViscosity = 2.0e-5;
  /** Viscosity of all liquid in Pa s. */
  private double liquidViscosity = 1.0e-3;
  /** Gas flow in m3/s. */
  private double gasFlow = 0.0;
  /** Flow of all liquid in m3/s. */
  private double liquidFlow = 0.0;

  /**
   * Reads the phases of a flashed fluid. A fluid with one phase is read as gas, also when it is a liquid. The density
   * and viscosity are its own, and there is no slip.
   *
   * @param fluid fluid after TPflash and initProperties
   */
  GasLiquidState(SystemInterface fluid) {
    int phases = fluid.getNumberOfPhases();
    double densityTimesFlow = 0.0;
    double viscosityTimesFlow = 0.0;
    for (int i = 0; i < phases; i++) {
      PhaseInterface phase = fluid.getPhase(i);
      double flow = phase.getFlowRate("m3/sec");
      if (phases == 1 || phase.getType() == PhaseType.GAS) {
        gasFlow += flow;
        gasDensity = phase.getDensity("kg/m3");
        gasViscosity = phase.getViscosity("kg/msec");
      } else {
        liquidFlow += flow;
        densityTimesFlow += phase.getDensity("kg/m3") * flow;
        viscosityTimesFlow += phase.getViscosity("kg/msec") * flow;
      }
    }
    if (liquidFlow > 0.0) {
      liquidDensity = densityTimesFlow / liquidFlow;
      liquidViscosity = viscosityTimesFlow / liquidFlow;
    }
  }

  /**
   * Gets the gas density.
   *
   * @return density in kg/m3
   */
  double getGasDensity() {
    return gasDensity;
  }

  /**
   * Gets the density of all liquid.
   *
   * @return density in kg/m3
   */
  double getLiquidDensity() {
    return liquidDensity;
  }

  /**
   * Gets the gas viscosity.
   *
   * @return viscosity in Pa s
   */
  double getGasViscosity() {
    return gasViscosity;
  }

  /**
   * Gets the viscosity of all liquid.
   *
   * @return viscosity in Pa s
   */
  double getLiquidViscosity() {
    return liquidViscosity;
  }

  /**
   * Gets the gas flow.
   *
   * @return flow in m3/s at the conditions of the fluid
   */
  double getGasFlow() {
    return gasFlow;
  }

  /**
   * Gets the flow of all liquid.
   *
   * @return flow in m3/s at the conditions of the fluid
   */
  double getLiquidFlow() {
    return liquidFlow;
  }

  /**
   * Finds the surface tension between gas and liquid for the well correlations.
   *
   * @param fluid flashed fluid with gas and at least one liquid
   * @return surface tension in N/m: the model value for oil (0.02 when it is not available) and 0.072 for water,
   * weighted by volume when both are present
   */
  static double surfaceTension(SystemInterface fluid) {
    double oilFlow = 0.0;
    double oilTension = 0.0;
    if (fluid.hasPhaseType("oil")) {
      oilFlow = fluid.getPhase("oil").getFlowRate("m3/sec");
      oilTension = fluid.getInterphaseProperties().getSurfaceTension(fluid.getPhaseNumberOfPhase("oil"),
          fluid.getPhaseNumberOfPhase("gas"));
      if (!(oilTension >= 1e-6)) { // also when it is not a number
        oilTension = 0.02;
      }
      if (!fluid.hasPhaseType("aqueous")) {
        return oilTension;
      }
    }
    double waterFlow = fluid.hasPhaseType("aqueous") ? fluid.getPhase("aqueous").getFlowRate("m3/sec") : 0.0;
    double total = oilFlow + waterFlow;
    return total > 0.0 ? (oilTension * oilFlow + 0.072 * waterFlow) / total : 0.02;
  }
}

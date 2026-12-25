package neqsim.process.equipment.pipeline;

import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * Pressure drop of several phases that flow together as one well-mixed fluid (homogeneous model).
 *
 * <p>
 * {@link AdiabaticPipe} is a one-phase model. This class is its fallback when the fluid has more than one phase, so
 * that every phase counts in the pressure drop. All phases move at the same velocity. Slip between gas and liquid and
 * the flow regime are left out, so {@link PipeBeggsAndBrills} remains the model to use for gas and liquid.
 * </p>
 *
 * <p>
 * <b>How it works.</b> The phase amounts are kept as they are in the given state. The gas volume is taken as
 * proportional to 1/P and the liquid volume as constant, so one kilogram of mixture has the volume
 * </p>
 *
 * <pre>
 * v(P) = a / P + b
 * </pre>
 *
 * <p>
 * with {@code a} from the gas and {@code b} from the liquids. With the mass flux G, the Darcy friction factor f, the
 * diameter D and the slope s (rise per metre of flow length), the pressure follows
 * </p>
 *
 * <pre>
 * dP/dx = -f G^2 v(P) / (2 D) - g s / v(P)
 * </pre>
 *
 * <p>
 * This is integrated from inlet to outlet with the midpoint rule. It needs no flash or property call along the pipe, so
 * the cost is small compared with one property initialization. With gas only it gives the general flow equation (P1^2 -
 * P2^2 form), and with liquid only the Darcy-Weisbach equation.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class HomogeneousPipeFlow {
  /**
   * Number of integration steps. 200 midpoint steps are within 0.01 % of the exact gas solution at 50 % pressure loss.
   */
  private static final int STEPS = 200;

  /** Mass flow of all phases in kg/s. */
  private final double massFlow;
  /** Gas volume per kilogram of mixture multiplied by pressure, in Pa m3/kg. */
  private final double gasVolumeTimesPressure;
  /** Liquid volume per kilogram of mixture, in m3/kg. */
  private final double liquidVolume;
  /** Volume-weighted viscosity of the phases in kg/(m s), the same rule as in {@link PipeBeggsAndBrills}. */
  private final double viscosity;

  /**
   * Reads the phase amounts and properties from a fluid.
   *
   * @param fluid fluid with initialized physical properties
   */
  HomogeneousPipeFlow(SystemInterface fluid) {
    double totalMass = 0.0;
    double gasFlow = 0.0;
    double liquidFlow = 0.0;
    double viscosityTimesFlow = 0.0;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      PhaseInterface phase = fluid.getPhase(i);
      double phaseMass = phase.getNumberOfMolesInPhase() * phase.getMolarMass();
      double phaseFlow = phaseMass / phase.getPhysicalProperties().getDensity();
      totalMass += phaseMass;
      viscosityTimesFlow += phaseFlow * phase.getPhysicalProperties().getViscosity();
      if (phase.getType() == PhaseType.GAS) {
        gasFlow += phaseFlow;
      } else {
        liquidFlow += phaseFlow;
      }
    }
    massFlow = totalMass;
    gasVolumeTimesPressure = gasFlow / totalMass * fluid.getPressure() * 1.0e5;
    liquidVolume = liquidFlow / totalMass;
    viscosity = viscosityTimesFlow / (gasFlow + liquidFlow);
  }

  /**
   * Gets the mixture velocity.
   *
   * @param pressurePa pressure in Pa
   * @param area pipe cross-section in m2
   * @return velocity in m/s
   */
  double getVelocity(double pressurePa, double area) {
    return massFlow / area * specificVolume(pressurePa);
  }

  /**
   * Gets the Reynolds number of the mixture. It does not change with pressure, because the mass flux is constant.
   *
   * @param diameter inside diameter in m
   * @param area pipe cross-section in m2
   * @return Reynolds number
   */
  double getReynoldsNumber(double diameter, double area) {
    return massFlow / area * diameter / viscosity;
  }

  /**
   * Integrates the pressure from inlet to outlet.
   *
   * @param inletPressurePa inlet pressure in Pa
   * @param frictionFactor Darcy friction factor
   * @param length flow length for friction, including fittings, in m
   * @param diameter inside diameter in m
   * @param area pipe cross-section in m2
   * @param rise outlet elevation minus inlet elevation in m
   * @return outlet pressure in Pa, or NaN when the pipe has no pressure left before the outlet
   */
  double getOutletPressure(double inletPressurePa, double frictionFactor, double length, double diameter, double area,
      double rise) {
    double massFlux = massFlow / area;
    double friction = frictionFactor * length / diameter * massFlux * massFlux / 2.0;
    double gravity = ThermodynamicConstantsInterface.gravity * rise;
    double step = 1.0 / STEPS;
    double pressure = inletPressurePa;
    for (int i = 0; i < STEPS; i++) {
      double midPressure = pressure + 0.5 * step * pressureChange(pressure, friction, gravity);
      if (!(midPressure > 0.0)) {
        return Double.NaN;
      }
      pressure += step * pressureChange(midPressure, friction, gravity);
      if (!(pressure > 0.0)) {
        return Double.NaN;
      }
    }
    return pressure;
  }

  /**
   * Gets the pressure change over the whole pipe for the conditions at one point.
   *
   * @param pressurePa local pressure in Pa
   * @param friction friction loss multiplied by density, in Pa kg/m3
   * @param gravity gravity multiplied by the rise of the pipe, in m2/s2
   * @return pressure change in Pa, negative for a loss
   */
  private double pressureChange(double pressurePa, double friction, double gravity) {
    double volume = specificVolume(pressurePa);
    return -friction * volume - gravity / volume;
  }

  /**
   * Gets the volume of one kilogram of mixture.
   *
   * @param pressurePa pressure in Pa
   * @return specific volume in m3/kg
   */
  private double specificVolume(double pressurePa) {
    return gasVolumeTimesPressure / pressurePa + liquidVolume;
  }
}

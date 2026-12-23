package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import java.io.Serializable;

/**
 * Isothermal phase properties for the semi-implicit two-fluid slugging solver.
 *
 * <p>
 * The solver transports gas, oil and water without mass transfer between them and at one temperature, so every property
 * is a function of pressure only. Pressures are absolute and in Pa. Implementations must return finite, positive
 * densities and viscosities for every pressure the simulation can reach, including a phase that is absent from the
 * fluid.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public interface SluggingFluidProperties extends Serializable {
  /**
   * Gas density.
   *
   * @param pressurePa absolute pressure in Pa
   * @return gas density in kg/m3
   */
  double gasDensity(double pressurePa);

  /**
   * Isothermal pressure derivative of the gas density.
   *
   * @param pressurePa absolute pressure in Pa
   * @return derivative in kg/(m3 Pa)
   */
  double gasDensityPressureDerivative(double pressurePa);

  /**
   * Oil density.
   *
   * @param pressurePa absolute pressure in Pa
   * @return oil density in kg/m3
   */
  double oilDensity(double pressurePa);

  /**
   * Isothermal pressure derivative of the oil density.
   *
   * @param pressurePa absolute pressure in Pa
   * @return derivative in kg/(m3 Pa)
   */
  double oilDensityPressureDerivative(double pressurePa);

  /**
   * Water density.
   *
   * @param pressurePa absolute pressure in Pa
   * @return water density in kg/m3
   */
  double waterDensity(double pressurePa);

  /**
   * Isothermal pressure derivative of the water density.
   *
   * @param pressurePa absolute pressure in Pa
   * @return derivative in kg/(m3 Pa)
   */
  double waterDensityPressureDerivative(double pressurePa);

  /**
   * Gas dynamic viscosity.
   *
   * @param pressurePa absolute pressure in Pa
   * @return viscosity in Pa s
   */
  double gasViscosity(double pressurePa);

  /**
   * Oil dynamic viscosity.
   *
   * @param pressurePa absolute pressure in Pa
   * @return viscosity in Pa s
   */
  double oilViscosity(double pressurePa);

  /**
   * Water dynamic viscosity.
   *
   * @param pressurePa absolute pressure in Pa
   * @return viscosity in Pa s
   */
  double waterViscosity(double pressurePa);

  /**
   * Pressure at which the gas has a given density.
   *
   * <p>
   * The default solves {@link #gasDensity(double)} by Newton iteration from one atmosphere. Implementations with a
   * closed form should override it.
   * </p>
   *
   * @param gasDensityKgM3 gas density in kg/m3
   * @return absolute pressure in Pa
   * @throws IllegalArgumentException if the density is not positive and finite
   * @throws IllegalStateException if the iteration does not converge
   */
  default double pressureAtGasDensity(double gasDensityKgM3) {
    if (!(gasDensityKgM3 > 0.0) || Double.isInfinite(gasDensityKgM3)) {
      throw new IllegalArgumentException("gas density must be positive and finite");
    }
    double pressure = 101325.0;
    for (int iteration = 0; iteration < 100; iteration++) {
      double residual = gasDensity(pressure) - gasDensityKgM3;
      double slope = gasDensityPressureDerivative(pressure);
      if (!(slope > 0.0)) {
        break;
      }
      double next = Math.max(0.2 * pressure, Math.min(5.0 * pressure, pressure - residual / slope));
      if (Math.abs(next - pressure) <= 1.0e-10 * pressure) {
        return next;
      }
      pressure = next;
    }
    throw new IllegalStateException("no pressure found for gas density " + gasDensityKgM3 + " kg/m3");
  }
}

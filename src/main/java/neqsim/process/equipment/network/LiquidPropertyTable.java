package neqsim.process.equipment.network;

import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Isothermal interpolation of homogeneous liquid properties at fixed overall composition.
 *
 * @author NeqSim
 * @version 1.0
 */
final class LiquidPropertyTable {
  /** Immutable pressure grid published as one network setting. */
  static final class Grid implements java.io.Serializable {
    private static final long serialVersionUID = 1L;
    final double minimum;
    final double maximum;
    final int count;

    /**
     * @param minimum lower bound in bara
     * @param maximum upper bound in bara
     * @param count number of samples
     */
    Grid(double minimum, double maximum, int count) {
      if (!Double.isFinite(minimum) || !Double.isFinite(maximum) || minimum <= 0 || maximum <= minimum || count < 2) {
        throw new IllegalArgumentException(
            "Liquid property table requires positive increasing pressures and at least two points");
      }
      this.minimum = minimum;
      this.maximum = maximum;
      this.count = count;
    }
  }

  private final double minimum;
  private final double maximum;
  private final double[] densities;
  private final double[] viscosities;

  /**
   * @param template fluid specifying composition and temperature
   * @param minimum lower pressure in bara
   * @param maximum upper pressure in bara
   * @param count number of flash points
   */
  LiquidPropertyTable(SystemInterface template, double minimum, double maximum, int count) {
    this.minimum = minimum;
    this.maximum = maximum;
    densities = new double[count];
    viscosities = new double[count];
    SystemInterface sample = template.clone();
    ThermodynamicOperations ops = new ThermodynamicOperations(sample);
    for (int i = 0; i < count; i++) {
      double pressure = minimum + (maximum - minimum) * i / (count - 1);
      sample.setPressure(pressure, "bara");
      ops.TPflash();
      sample.initProperties();
      densities[i] = sample.getDensity("kg/m3");
      viscosities[i] = sample.getViscosity("kg/msec");
      if (!LoopedPipeNetwork.isLiquidOnly(sample) || !Double.isFinite(densities[i]) || densities[i] <= 0
          || !Double.isFinite(viscosities[i]) || viscosities[i] <= 0) {
        throw new IllegalStateException("Invalid liquid property sample at " + pressure + " bara");
      }
    }
  }

  /**
   * @param pressure upstream pressure in bara
   * @return interpolated density in kg/m3
   */
  double density(double pressure) {
    return interpolate(densities, pressure);
  }

  /**
   * @param pressure upstream pressure in bara
   * @return interpolated viscosity in Pa s
   */
  double viscosity(double pressure) {
    return interpolate(viscosities, pressure);
  }

  /**
   * @param pressure upstream pressure in bara
   * @return whether the final pressure is within the tabulated domain
   */
  boolean contains(double pressure) {
    return pressure >= minimum && pressure <= maximum;
  }

  /**
   * Hold endpoints during Newton trial steps. The caller checks the accepted pressure separately.
   *
   * @param values samples on the uniform grid
   * @param pressure pressure in bara
   * @return interpolated property
   */
  private double interpolate(double[] values, double pressure) {
    double position = (Math.max(minimum, Math.min(pressure, maximum)) - minimum) / (maximum - minimum)
        * (values.length - 1);
    int i = Math.min((int) position, values.length - 2);
    return values[i] + (position - i) * (values[i + 1] - values[i]);
  }
}

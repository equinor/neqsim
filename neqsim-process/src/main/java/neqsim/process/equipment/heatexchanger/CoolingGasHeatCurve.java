package neqsim.process.equipment.heatexchanger;

import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Heat that a cooling gas can take up from metal of one temperature, limited by its flow and by the heat transfer.
 *
 * <p>
 * The gas flows along the metal and warms up. In a short piece it takes up {@code UA * (metal - gas)}, and its own
 * temperature rises by that heat divided by flow and heat capacity. A small flow is almost as warm as the metal when it
 * leaves, and more area does not help then. A large flow stays cold, and the area is the limit.
 * </p>
 *
 * <p>
 * The heat capacity changes with temperature, and a refrigerant can boil. The heat of the gas is therefore stored at
 * fixed temperatures from its inlet to the warmest metal temperature. Between two of them the heat capacity is
 * constant, and the exponential solution for the gas temperature is exact.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class CoolingGasHeatCurve {
  /** Number of temperature intervals between the gas inlet and the warmest metal. */
  private static final int INTERVALS = 100;

  /** Gas temperatures in degrees Celsius, increasing from the inlet. */
  private final double[] temperatureC;

  /** Heat taken up from the inlet to each temperature in kW, never decreasing. */
  private final double[] heatKW;

  /**
   * Create a curve from known points.
   *
   * @param temperatureC gas temperatures in degrees Celsius, never decreasing and starting at the inlet
   * @param heatKW heat taken up from the inlet in kW, starting at zero
   * @throws IllegalArgumentException if the arrays do not match, are not finite or do not increase
   */
  CoolingGasHeatCurve(double[] temperatureC, double[] heatKW) {
    int points = temperatureC.length;
    if (points < 2 || heatKW.length != points || heatKW[0] != 0.0 || !(heatKW[points - 1] > 0.0)) {
      throw new IllegalArgumentException("A cooling gas needs at least two states and must take up heat");
    }
    for (int point = 0; point < points; point++) {
      boolean finite = Double.isFinite(temperatureC[point]) && Double.isFinite(heatKW[point]);
      boolean increasing = point == 0
          || temperatureC[point] >= temperatureC[point - 1] && heatKW[point] >= heatKW[point - 1];
      if (!finite || !increasing) {
        throw new IllegalArgumentException("The heat of the cooling gas must be finite and increase with temperature");
      }
    }
    this.temperatureC = temperatureC.clone();
    this.heatKW = heatKW.clone();
  }

  /**
   * Calculate the curve of a gas at constant pressure.
   *
   * @param inlet gas at its inlet state; it is not changed
   * @param massFlow mass flow in kg/s
   * @param warmestC warmest metal temperature in degrees Celsius
   * @return heat curve from the inlet temperature to the warmest metal temperature
   * @throws IllegalArgumentException if the flashes do not give a finite, increasing heat
   */
  static CoolingGasHeatCurve of(SystemInterface inlet, double massFlow, double warmestC) {
    double inletC = inlet.getTemperature("C");
    double[] temperature = new double[INTERVALS + 1];
    double[] heat = new double[INTERVALS + 1];
    double inletEnthalpy = 0.0;
    for (int point = 0; point <= INTERVALS; point++) {
      temperature[point] = inletC + (warmestC - inletC) * point / INTERVALS;
      // Every flash starts from the inlet state, so that a phase which was lost at one point can be found at the next.
      SystemInterface fluid = inlet.clone();
      fluid.setTemperature(temperature[point], "C");
      new ThermodynamicOperations(fluid).TPflash();
      fluid.initThermoProperties();
      double enthalpy = fluid.getEnthalpy("kJ/kg");
      if (point == 0) {
        inletEnthalpy = enthalpy;
      }
      heat[point] = massFlow * (enthalpy - inletEnthalpy);
    }
    return new CoolingGasHeatCurve(temperature, heat);
  }

  /**
   * Calculate the gas outlet for metal of one temperature.
   *
   * @param metalC metal temperature in degrees Celsius
   * @param uaKWPerK heat transfer capacity between gas and metal in kW/K
   * @return gas outlet temperature in degrees Celsius and heat taken up in kW
   */
  double[] outletAt(double metalC, double uaKWPerK) {
    double remainingUA = uaKWPerK;
    for (int point = 0; point < temperatureC.length - 1; point++) {
      double difference = metalC - temperatureC[point];
      if (difference <= 0.0) {
        return new double[] {temperatureC[point], heatKW[point]};
      }
      double rise = temperatureC[point + 1] - temperatureC[point];
      double heat = heatKW[point + 1] - heatKW[point];
      if (remainingUA < requiredUA(difference, rise, heat)) {
        // The area ends inside this interval. The difference to the metal falls exponentially with the area.
        double share = rise > 0.0 ? difference / rise * -Math.expm1(-remainingUA * rise / heat)
            : remainingUA * difference / heat;
        return new double[] {temperatureC[point] + share * rise, heatKW[point] + share * heat};
      }
      remainingUA -= requiredUA(difference, rise, heat);
    }
    int last = temperatureC.length - 1;
    return new double[] {temperatureC[last], heatKW[last]};
  }

  /**
   * Heat transfer capacity that takes the gas through one interval.
   *
   * @param difference metal temperature minus gas temperature at the start in kelvin, above zero
   * @param rise temperature rise of the gas in kelvin, zero for a boiling pure fluid
   * @param heat heat taken up in the interval in kW
   * @return required capacity in kW/K, infinite when the gas cannot get as warm as the end of the interval
   */
  private static double requiredUA(double difference, double rise, double heat) {
    if (rise <= 0.0) {
      return heat / difference;
    }
    return rise >= difference ? Double.POSITIVE_INFINITY : -heat / rise * Math.log1p(-rise / difference);
  }
}

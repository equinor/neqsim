package neqsim.process.corrosion;

/**
 * Material performance factor for carbon steel pipelines in hydrogen, after ASME B31.12 Table IX-5A.
 *
 * <p>
 * The factor reduces the allowable stress. It depends on the yield strength and the design pressure, and is linear
 * between the pressures below. The values are from public copies of the table, not from the standard itself: up to 2200
 * psig from Table 5 in the EPRG literature study 221/2020, and the 3000 psig column from Pipe Eng. The columns between
 * them are left out, so a wall from this class is up to about 1 % thicker there. Check the standard before use in
 * design.
 * </p>
 *
 * @author NeqSim development team
 * @version 1.0
 */
public final class HydrogenPerformanceFactor {

  /** Source of the values, for reports. */
  public static final String SOURCE = "ASME B31.12 Table IX-5A, from public copies (EPRG 221/2020 and Pipe Eng)";

  /**
   * Hydrogen content below which no factor is used. It is a choice in NeqSim and not from the standard, which has no
   * reduced effect for blends in this table.
   */
  public static final double LOWEST_HYDROGEN_FRACTION = 0.10;

  /** Highest yield strength of each row in MPa (52, 60, 70 and 80 ksi). */
  private static final double[] YIELD_STRENGTH = {360.0, 415.0, 485.0, 555.0};

  /** Design pressures in psig. The first value also applies below. */
  private static final double[] PRESSURE = {2000.0, 2200.0, 3000.0};

  /** Factor for each yield strength and pressure. */
  private static final double[][] FACTOR = {{1.0, 0.954, 0.780}, {0.874, 0.834, 0.682}, {0.776, 0.742, 0.606},
      {0.694, 0.662, 0.542}};

  /** Private constructor for utility class. */
  private HydrogenPerformanceFactor() {
  }

  /**
   * Finds the factor for a steel and a design pressure.
   *
   * @param yieldStrength specified minimum yield strength in MPa
   * @param designPressure design pressure in bara
   * @return factor; the nearest value in the table when {@link #isInsideTable(double, double)} is false
   */
  public static double calculate(double yieldStrength, double designPressure) {
    int row = 0;
    while (row < YIELD_STRENGTH.length - 1 && yieldStrength > YIELD_STRENGTH[row]) {
      row++;
    }
    double pressure = toGaugePsi(designPressure);
    double[] factors = FACTOR[row];
    if (pressure <= PRESSURE[0]) {
      return factors[0];
    }
    for (int i = 1; i < PRESSURE.length; i++) {
      if (pressure <= PRESSURE[i]) {
        double share = (pressure - PRESSURE[i - 1]) / (PRESSURE[i] - PRESSURE[i - 1]);
        return factors[i - 1] + share * (factors[i] - factors[i - 1]);
      }
    }
    return factors[factors.length - 1];
  }

  /**
   * Tells whether the table covers a steel and a design pressure.
   *
   * @param yieldStrength specified minimum yield strength in MPa
   * @param designPressure design pressure in bara
   * @return true for steel up to 80 ksi and a design pressure up to 3000 psig (208 bara)
   */
  public static boolean isInsideTable(double yieldStrength, double designPressure) {
    return yieldStrength <= YIELD_STRENGTH[YIELD_STRENGTH.length - 1]
        && toGaugePsi(designPressure) <= PRESSURE[PRESSURE.length - 1];
  }

  /**
   * Converts a pressure to the unit of the table.
   *
   * @param pressure pressure in bara
   * @return pressure in psig
   */
  private static double toGaugePsi(double pressure) {
    return (pressure - 1.01325) * 14.503774;
  }
}

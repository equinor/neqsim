package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Isothermal gas, oil and water properties tabulated against pressure from a NeqSim thermodynamic system.
 *
 * <p>
 * The table is built once, by flashing a copy of the fluid at one temperature and at pressures on a geometric grid.
 * Every grid pressure stores the density and viscosity of the gas, the hydrocarbon liquid and the aqueous phase, and
 * the mass fraction of the feed found in each of them. The slugging solver then reads properties from the table, which
 * is fast and has continuous densities with strictly positive pressure derivatives.
 * </p>
 *
 * <p>
 * Interpolation between grid pressures:
 * </p>
 * <ul>
 * <li>Gas density is linear in the logarithms of pressure and density, so an ideal gas is reproduced exactly.</li>
 * <li>Liquid densities and all viscosities are linear in pressure.</li>
 * <li>Feed mass fractions are linear in pressure.</li>
 * </ul>
 *
 * <p>
 * Outside the table the gas density keeps the compressibility factor of the nearest end point, liquid densities
 * continue from the end value with a bulk modulus of 5e9 Pa, and viscosities and mass fractions keep their end values.
 * </p>
 *
 * <p>
 * A phase that is missing at some grid pressures takes its properties from the nearest pressure where it exists; a
 * missing gas is carried there with a constant compressibility factor and a missing liquid with a bulk modulus of 5e9
 * Pa. A phase that is missing at every grid pressure gets default properties: gas is an ideal gas of molar mass 0.020
 * kg/mol with a viscosity of 1.2e-5 Pa s, oil has 800 kg/m3 at one atmosphere and 1.0e-3 Pa s, water has 1000 kg/m3 at
 * one atmosphere and 1.0e-3 Pa s.
 * </p>
 *
 * <p>
 * The solver transports the phases without mass transfer and needs every density to rise with pressure. An equilibrium
 * liquid can become lighter as pressure rises, because it dissolves more gas. Where the flashed densities do not rise
 * by at least the density divided by 5e9 Pa, for a liquid, or by a tenth of the ideal-gas rate, for the gas, the table
 * is replaced by the geometric mean of the smallest rising curve above it and the largest rising curve below it. For a
 * liquid that gets lighter with pressure this curve stays within half of the density loss over the table of the flash
 * results, which is the closest a rising curve can be. {@link #getMaximumDensityAdjustment()} reports how far the table
 * was moved. Keep the table range close to the pressures of the simulation to keep that small.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class TabulatedSluggingFluid implements SluggingFluidProperties {
  private static final long serialVersionUID = 1L;
  private static final Logger logger = LogManager.getLogger(TabulatedSluggingFluid.class);

  /** Index of the gas phase in three-element phase arrays. */
  private static final int GAS = 0;
  /** Index of the oil phase in three-element phase arrays. */
  private static final int OIL = 1;
  /** Index of the water phase in three-element phase arrays. */
  private static final int WATER = 2;

  /** Universal gas constant in J/(mol K). */
  private static final double GAS_CONSTANT = 8.314462618;
  /** Molar mass of the default gas in kg/mol. */
  private static final double DEFAULT_GAS_MOLAR_MASS = 0.020;
  /** Viscosity of the default gas in Pa s. */
  private static final double DEFAULT_GAS_VISCOSITY = 1.2e-5;
  /** Density of the default oil at one atmosphere in kg/m3. */
  private static final double DEFAULT_OIL_DENSITY = 800.0;
  /** Density of the default water at one atmosphere in kg/m3. */
  private static final double DEFAULT_WATER_DENSITY = 1000.0;
  /** Viscosity of the default oil and the default water in Pa s. */
  private static final double DEFAULT_LIQUID_VISCOSITY = 1.0e-3;
  /** Pressure at which the default liquid densities apply, in Pa. */
  private static final double REFERENCE_PRESSURE_PA = 101325.0;
  /** Bulk modulus that sets the smallest liquid compressibility, in Pa. */
  private static final double MAXIMUM_BULK_MODULUS_PA = 5.0e9;
  /** Smallest slope of the logarithm of the gas density against the logarithm of pressure. */
  private static final double MINIMUM_GAS_LOG_SLOPE = 0.1;
  /** Largest table pressure accepted, in Pa. */
  private static final double MAXIMUM_TABLE_PRESSURE_PA = 1.0e9;

  private final double temperatureK;
  private final double[] pressurePa;
  private final double[] logPressure;
  private final double[] logGasDensity;
  private final double[] oilDensityKgM3;
  private final double[] waterDensityKgM3;
  private final double[] gasViscosityPaS;
  private final double[] oilViscosityPaS;
  private final double[] waterViscosityPaS;
  private final double[] gasMassFraction;
  private final double[] oilMassFraction;
  private final double[] waterMassFraction;
  private final boolean gasPresent;
  private final boolean oilPresent;
  private final boolean waterPresent;
  private final double maximumDensityAdjustment;

  /**
   * Create the table from flashed properties.
   *
   * @param temperatureK table temperature in K
   * @param pressurePa grid pressures in Pa, strictly increasing
   * @param density flashed density of each phase at each grid pressure in kg/m3, indexed by phase and grid point; zero
   * or negative where the phase is absent
   * @param viscosity flashed viscosity of each phase at each grid pressure in Pa s, indexed by phase and grid point
   * @param massFraction mass fraction of the feed in each phase at each grid pressure, indexed by phase and grid point
   */
  private TabulatedSluggingFluid(double temperatureK, double[] pressurePa, double[][] density, double[][] viscosity,
      double[][] massFraction) {
    int points = pressurePa.length;
    this.temperatureK = temperatureK;
    this.pressurePa = pressurePa.clone();
    this.logPressure = new double[points];
    for (int k = 0; k < points; k++) {
      logPressure[k] = Math.log(pressurePa[k]);
    }
    boolean[][] present = new boolean[3][points];
    boolean[] anywhere = new boolean[3];
    for (int phase = 0; phase < 3; phase++) {
      for (int k = 0; k < points; k++) {
        present[phase][k] = density[phase][k] > 0.0 && !Double.isInfinite(density[phase][k])
            && viscosity[phase][k] > 0.0 && !Double.isInfinite(viscosity[phase][k]);
        anywhere[phase] = anywhere[phase] || present[phase][k];
      }
    }
    this.gasPresent = anywhere[GAS];
    this.oilPresent = anywhere[OIL];
    this.waterPresent = anywhere[WATER];

    double[] gasLog = new double[points];
    double[] oilLog = new double[points];
    double[] waterLog = new double[points];
    this.gasViscosityPaS = new double[points];
    this.oilViscosityPaS = new double[points];
    this.waterViscosityPaS = new double[points];
    for (int k = 0; k < points; k++) {
      int gasSource = nearestPresent(present[GAS], k);
      if (gasSource < 0) {
        gasLog[k] = Math.log(pressurePa[k] * DEFAULT_GAS_MOLAR_MASS / (GAS_CONSTANT * temperatureK));
        gasViscosityPaS[k] = DEFAULT_GAS_VISCOSITY;
      } else {
        gasLog[k] = Math.log(density[GAS][gasSource] * pressurePa[k] / pressurePa[gasSource]);
        gasViscosityPaS[k] = viscosity[GAS][gasSource];
      }
      int oilSource = nearestPresent(present[OIL], k);
      if (oilSource < 0) {
        oilLog[k] = Math.log(DEFAULT_OIL_DENSITY) + (pressurePa[k] - REFERENCE_PRESSURE_PA) / MAXIMUM_BULK_MODULUS_PA;
        oilViscosityPaS[k] = DEFAULT_LIQUID_VISCOSITY;
      } else {
        oilLog[k] = Math.log(density[OIL][oilSource])
            + (pressurePa[k] - pressurePa[oilSource]) / MAXIMUM_BULK_MODULUS_PA;
        oilViscosityPaS[k] = viscosity[OIL][oilSource];
      }
      int waterSource = nearestPresent(present[WATER], k);
      if (waterSource < 0) {
        waterLog[k] = Math.log(DEFAULT_WATER_DENSITY)
            + (pressurePa[k] - REFERENCE_PRESSURE_PA) / MAXIMUM_BULK_MODULUS_PA;
        waterViscosityPaS[k] = DEFAULT_LIQUID_VISCOSITY;
      } else {
        waterLog[k] = Math.log(density[WATER][waterSource])
            + (pressurePa[k] - pressurePa[waterSource]) / MAXIMUM_BULK_MODULUS_PA;
        waterViscosityPaS[k] = viscosity[WATER][waterSource];
      }
    }

    double[] gasRise = new double[points - 1];
    double[] liquidRise = new double[points - 1];
    for (int k = 0; k < points - 1; k++) {
      gasRise[k] = MINIMUM_GAS_LOG_SLOPE * (logPressure[k + 1] - logPressure[k]);
      liquidRise[k] = -Math.log(1.0 - (pressurePa[k + 1] - pressurePa[k]) / MAXIMUM_BULK_MODULUS_PA);
    }
    double adjustment = enforceRise(gasLog, gasRise, present[GAS]);
    adjustment = Math.max(adjustment, enforceRise(oilLog, liquidRise, present[OIL]));
    adjustment = Math.max(adjustment, enforceRise(waterLog, liquidRise, present[WATER]));
    this.maximumDensityAdjustment = adjustment;
    this.logGasDensity = gasLog;
    this.oilDensityKgM3 = new double[points];
    this.waterDensityKgM3 = new double[points];
    for (int k = 0; k < points; k++) {
      oilDensityKgM3[k] = Math.exp(oilLog[k]);
      waterDensityKgM3[k] = Math.exp(waterLog[k]);
    }

    this.gasMassFraction = new double[points];
    this.oilMassFraction = new double[points];
    this.waterMassFraction = new double[points];
    for (int k = 0; k < points; k++) {
      double gas = present[GAS][k] ? Math.max(0.0, massFraction[GAS][k]) : 0.0;
      double oil = present[OIL][k] ? Math.max(0.0, massFraction[OIL][k]) : 0.0;
      double water = present[WATER][k] ? Math.max(0.0, massFraction[WATER][k]) : 0.0;
      double total = gas + oil + water;
      if (total > 0.0) {
        gasMassFraction[k] = gas / total;
        oilMassFraction[k] = oil / total;
        waterMassFraction[k] = water / total;
      } else {
        gasMassFraction[k] = Double.NaN;
      }
    }
    fillMissingMassFractions();
  }

  /**
   * Tabulate the phase properties of a fluid at one temperature.
   *
   * <p>
   * The fluid is copied; the caller's object is not changed. Each grid pressure gets its own copy, flashed at the table
   * temperature. The fluid must have its mixing rule set, and needs the multiphase check switched on if it can form an
   * aqueous phase next to a hydrocarbon liquid.
   * </p>
   *
   * @param fluid thermodynamic system that gives the composition and the property models
   * @param temperatureK table temperature in K
   * @param minimumPressurePa lowest table pressure in Pa, absolute
   * @param maximumPressurePa highest table pressure in Pa, absolute; at most 1e9 Pa
   * @param numberOfPoints number of grid pressures, at least two
   * @return the table
   * @throws IllegalArgumentException if the fluid is null, the temperature or a pressure is not positive and finite,
   * the pressures are not increasing or exceed the limit, or there are fewer than two points
   * @throws IllegalStateException if the flash fails at every grid pressure
   */
  public static TabulatedSluggingFluid fromFluid(SystemInterface fluid, double temperatureK, double minimumPressurePa,
      double maximumPressurePa, int numberOfPoints) {
    if (fluid == null) {
      throw new IllegalArgumentException("a fluid is required");
    }
    requirePositive(temperatureK, "temperature");
    requirePositive(minimumPressurePa, "minimum pressure");
    requirePositive(maximumPressurePa, "maximum pressure");
    if (!(maximumPressurePa > minimumPressurePa)) {
      throw new IllegalArgumentException("maximum pressure must be above the minimum pressure");
    }
    if (maximumPressurePa > MAXIMUM_TABLE_PRESSURE_PA) {
      throw new IllegalArgumentException("maximum pressure must not exceed " + MAXIMUM_TABLE_PRESSURE_PA + " Pa");
    }
    if (numberOfPoints < 2) {
      throw new IllegalArgumentException("at least two table points are required");
    }
    SystemInterface base = fluid.clone();
    double[] grid = new double[numberOfPoints];
    double ratio = Math.log(maximumPressurePa / minimumPressurePa) / (numberOfPoints - 1);
    for (int k = 0; k < numberOfPoints; k++) {
      grid[k] = minimumPressurePa * Math.exp(ratio * k);
    }
    grid[numberOfPoints - 1] = maximumPressurePa;
    double[][] density = new double[3][numberOfPoints];
    double[][] viscosity = new double[3][numberOfPoints];
    double[][] massFraction = new double[3][numberOfPoints];
    int succeeded = 0;
    for (int k = 0; k < numberOfPoints; k++) {
      if (flashPoint(base, temperatureK, grid[k], k, density, viscosity, massFraction)) {
        succeeded++;
      }
    }
    if (succeeded == 0) {
      throw new IllegalStateException("the flash failed at every table pressure; check the fluid and its mixing rule");
    }
    return new TabulatedSluggingFluid(temperatureK, grid, density, viscosity, massFraction);
  }

  /**
   * Flash a copy of the fluid at one grid pressure and store the phase properties.
   *
   * @param base fluid to copy
   * @param temperatureK temperature in K
   * @param pressurePa absolute pressure in Pa
   * @param point grid index to fill
   * @param density density table to fill, indexed by phase and grid point, in kg/m3
   * @param viscosity viscosity table to fill, indexed by phase and grid point, in Pa s
   * @param massFraction feed mass fraction table to fill, indexed by phase and grid point
   * @return true if the flash gave at least one phase with finite properties
   */
  private static boolean flashPoint(SystemInterface base, double temperatureK, double pressurePa, int point,
      double[][] density, double[][] viscosity, double[][] massFraction) {
    double[] mass = new double[3];
    double[] volume = new double[3];
    double[] viscosityMassSum = new double[3];
    try {
      SystemInterface work = base.clone();
      work.setTemperature(temperatureK);
      work.setPressure(pressurePa / 1.0e5);
      work.init(0);
      ThermodynamicOperations operations = new ThermodynamicOperations(work);
      operations.TPflash();
      work.initProperties();
      for (int phaseIndex = 0; phaseIndex < work.getNumberOfPhases(); phaseIndex++) {
        PhaseInterface phase = work.getPhase(phaseIndex);
        int slot = phaseSlot(phase.getType());
        double phaseMass = phase.getBeta() * phase.getMolarMass();
        double phaseDensity = phase.getDensity("kg/m3");
        double phaseViscosity = phase.getViscosity("kg/msec");
        if (slot < 0 || !(phaseMass > 0.0) || !(phaseDensity > 0.0) || !(phaseViscosity > 0.0)
            || Double.isInfinite(phaseMass) || Double.isInfinite(phaseDensity) || Double.isInfinite(phaseViscosity)) {
          continue;
        }
        mass[slot] += phaseMass;
        volume[slot] += phaseMass / phaseDensity;
        viscosityMassSum[slot] += phaseMass * phaseViscosity;
      }
    } catch (RuntimeException ex) {
      logger.warn("flash failed at {} Pa and {} K; the table point is filled from its neighbours: {}", pressurePa,
          temperatureK, ex.getMessage());
      return false;
    }
    double total = mass[GAS] + mass[OIL] + mass[WATER];
    if (!(total > 0.0)) {
      logger.warn("flash at {} Pa and {} K gave no usable phase; the table point is filled from its neighbours",
          pressurePa, temperatureK);
      return false;
    }
    for (int slot = 0; slot < 3; slot++) {
      if (mass[slot] > 0.0) {
        density[slot][point] = mass[slot] / volume[slot];
        viscosity[slot][point] = viscosityMassSum[slot] / mass[slot];
        massFraction[slot][point] = mass[slot] / total;
      }
    }
    return true;
  }

  /**
   * Map a thermodynamic phase type to gas, oil or water.
   *
   * @param type phase type
   * @return 0 for gas, 1 for a hydrocarbon liquid, 2 for an aqueous phase, -1 for any other phase
   */
  private static int phaseSlot(PhaseType type) {
    if (type == PhaseType.GAS) {
      return GAS;
    }
    if (type == PhaseType.AQUEOUS) {
      return WATER;
    }
    if (type == PhaseType.OIL || type == PhaseType.LIQUID || type == PhaseType.LIQUID_ASPHALTENE) {
      return OIL;
    }
    return -1;
  }

  /**
   * Find the grid point nearest to a given one at which a phase exists.
   *
   * @param present whether the phase exists at each grid point
   * @param point grid point to start from
   * @return index of the nearest grid point with the phase, the lower one on a tie, or -1 if there is none
   */
  private static int nearestPresent(boolean[] present, int point) {
    for (int offset = 0; offset < present.length; offset++) {
      if (point - offset >= 0 && present[point - offset]) {
        return point - offset;
      }
      if (point + offset < present.length && present[point + offset]) {
        return point + offset;
      }
    }
    return -1;
  }

  /**
   * Make a tabulated logarithm of density rise by at least a given amount over every grid interval.
   *
   * <p>
   * The result is the mean of two curves: the smallest curve that is nowhere below the input and rises enough, built
   * from the low-pressure end, and the largest curve that is nowhere above the input and rises enough, built from the
   * high-pressure end. An input that already rises enough is returned unchanged.
   * </p>
   *
   * @param logDensity logarithm of the density at every grid point; replaced by the corrected values
   * @param minimumRise smallest rise of the logarithm of the density over each grid interval
   * @param flashed whether the value at each grid point came from a flash; only those count in the returned change
   * @return largest relative change of a flashed density
   */
  private static double enforceRise(double[] logDensity, double[] minimumRise, boolean[] flashed) {
    int points = logDensity.length;
    double[] above = logDensity.clone();
    double[] below = logDensity.clone();
    for (int k = 1; k < points; k++) {
      above[k] = Math.max(above[k], above[k - 1] + minimumRise[k - 1]);
    }
    for (int k = points - 2; k >= 0; k--) {
      below[k] = Math.min(below[k], below[k + 1] - minimumRise[k]);
    }
    double largest = 0.0;
    for (int k = 0; k < points; k++) {
      double corrected = 0.5 * (above[k] + below[k]);
      if (flashed[k]) {
        largest = Math.max(largest, Math.abs(Math.expm1(corrected - logDensity[k])));
      }
      logDensity[k] = corrected;
    }
    return largest;
  }

  /**
   * Give grid points without a successful flash the mass fractions of the nearest point that has them.
   */
  private void fillMissingMassFractions() {
    int points = pressurePa.length;
    boolean[] known = new boolean[points];
    boolean any = false;
    for (int k = 0; k < points; k++) {
      known[k] = !Double.isNaN(gasMassFraction[k]);
      any = any || known[k];
    }
    for (int k = 0; k < points; k++) {
      if (known[k]) {
        continue;
      }
      int source = nearestPresent(known, k);
      gasMassFraction[k] = any ? gasMassFraction[source] : 1.0;
      oilMassFraction[k] = any ? oilMassFraction[source] : 0.0;
      waterMassFraction[k] = any ? waterMassFraction[source] : 0.0;
    }
  }

  /**
   * Reject a value that is not positive and finite.
   *
   * @param value value to check
   * @param name quantity name for the message
   * @throws IllegalArgumentException if the value is not positive and finite
   */
  private static void requirePositive(double value, String name) {
    if (!(value > 0.0) || Double.isInfinite(value)) {
      throw new IllegalArgumentException(name + " must be positive and finite");
    }
  }

  /**
   * Find the grid interval that holds a value.
   *
   * @param nodes strictly increasing node values
   * @param value value to locate, inside the node range
   * @return index of the lower node of the interval, from zero to the number of nodes minus two
   */
  private static int interval(double[] nodes, double value) {
    int low = 0;
    int high = nodes.length - 1;
    while (high - low > 1) {
      int middle = (low + high) >>> 1;
      if (nodes[middle] <= value) {
        low = middle;
      } else {
        high = middle;
      }
    }
    return low;
  }

  /**
   * Interpolate a tabulated quantity linearly in pressure, holding the end values outside the table.
   *
   * @param values quantity at every grid pressure
   * @param pressure absolute pressure in Pa
   * @return interpolated quantity
   */
  private double linear(double[] values, double pressure) {
    int last = pressurePa.length - 1;
    if (!(pressure > pressurePa[0])) {
      return values[0];
    }
    if (pressure >= pressurePa[last]) {
      return values[last];
    }
    int k = interval(pressurePa, pressure);
    double weight = (pressure - pressurePa[k]) / (pressurePa[k + 1] - pressurePa[k]);
    return values[k] + weight * (values[k + 1] - values[k]);
  }

  /**
   * Liquid density from a table, continued outside it with the smallest liquid compressibility.
   *
   * @param values liquid density at every grid pressure in kg/m3
   * @param pressure absolute pressure in Pa
   * @return density in kg/m3
   */
  private double liquidDensity(double[] values, double pressure) {
    int last = pressurePa.length - 1;
    if (!(pressure > pressurePa[0])) {
      return values[0] * Math.exp((pressure - pressurePa[0]) / MAXIMUM_BULK_MODULUS_PA);
    }
    if (pressure >= pressurePa[last]) {
      return values[last] * Math.exp((pressure - pressurePa[last]) / MAXIMUM_BULK_MODULUS_PA);
    }
    int k = interval(pressurePa, pressure);
    double weight = (pressure - pressurePa[k]) / (pressurePa[k + 1] - pressurePa[k]);
    return values[k] + weight * (values[k + 1] - values[k]);
  }

  /**
   * Pressure derivative of a tabulated liquid density.
   *
   * <p>
   * At a grid pressure the derivative of the interval above it is returned.
   * </p>
   *
   * @param values liquid density at every grid pressure in kg/m3
   * @param pressure absolute pressure in Pa
   * @return derivative in kg/(m3 Pa)
   */
  private double liquidDensityDerivative(double[] values, double pressure) {
    int last = pressurePa.length - 1;
    if (!(pressure >= pressurePa[0]) || pressure >= pressurePa[last]) {
      return liquidDensity(values, pressure) / MAXIMUM_BULK_MODULUS_PA;
    }
    int k = interval(pressurePa, pressure);
    return (values[k + 1] - values[k]) / (pressurePa[k + 1] - pressurePa[k]);
  }

  /** {@inheritDoc} */
  @Override
  public double gasDensity(double pressurePa) {
    int last = this.pressurePa.length - 1;
    if (!(pressurePa > this.pressurePa[0])) {
      return Math.exp(logGasDensity[0]) * pressurePa / this.pressurePa[0];
    }
    if (pressurePa >= this.pressurePa[last]) {
      return Math.exp(logGasDensity[last]) * pressurePa / this.pressurePa[last];
    }
    int k = interval(this.pressurePa, pressurePa);
    double slope = (logGasDensity[k + 1] - logGasDensity[k]) / (logPressure[k + 1] - logPressure[k]);
    return Math.exp(logGasDensity[k] + slope * (Math.log(pressurePa) - logPressure[k]));
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * At a grid pressure the derivative of the interval above it is returned.
   * </p>
   */
  @Override
  public double gasDensityPressureDerivative(double pressurePa) {
    int last = this.pressurePa.length - 1;
    if (!(pressurePa >= this.pressurePa[0])) {
      return Math.exp(logGasDensity[0]) / this.pressurePa[0];
    }
    if (pressurePa >= this.pressurePa[last]) {
      return Math.exp(logGasDensity[last]) / this.pressurePa[last];
    }
    int k = interval(this.pressurePa, pressurePa);
    double slope = (logGasDensity[k + 1] - logGasDensity[k]) / (logPressure[k + 1] - logPressure[k]);
    return slope * Math.exp(logGasDensity[k] + slope * (Math.log(pressurePa) - logPressure[k])) / pressurePa;
  }

  /** {@inheritDoc} */
  @Override
  public double oilDensity(double pressurePa) {
    return liquidDensity(oilDensityKgM3, pressurePa);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * At a grid pressure the derivative of the interval above it is returned.
   * </p>
   */
  @Override
  public double oilDensityPressureDerivative(double pressurePa) {
    return liquidDensityDerivative(oilDensityKgM3, pressurePa);
  }

  /** {@inheritDoc} */
  @Override
  public double waterDensity(double pressurePa) {
    return liquidDensity(waterDensityKgM3, pressurePa);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * At a grid pressure the derivative of the interval above it is returned.
   * </p>
   */
  @Override
  public double waterDensityPressureDerivative(double pressurePa) {
    return liquidDensityDerivative(waterDensityKgM3, pressurePa);
  }

  /** {@inheritDoc} */
  @Override
  public double gasViscosity(double pressurePa) {
    return linear(gasViscosityPaS, pressurePa);
  }

  /** {@inheritDoc} */
  @Override
  public double oilViscosity(double pressurePa) {
    return linear(oilViscosityPaS, pressurePa);
  }

  /** {@inheritDoc} */
  @Override
  public double waterViscosity(double pressurePa) {
    return linear(waterViscosityPaS, pressurePa);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * The tabulated gas density rises strictly with pressure, so the grid interval that brackets the density is found by
   * bisection and the interpolant is inverted in closed form inside it.
   * </p>
   */
  @Override
  public double pressureAtGasDensity(double gasDensityKgM3) {
    if (!(gasDensityKgM3 > 0.0) || Double.isInfinite(gasDensityKgM3)) {
      throw new IllegalArgumentException("gas density must be positive and finite");
    }
    int last = pressurePa.length - 1;
    double logDensity = Math.log(gasDensityKgM3);
    if (logDensity <= logGasDensity[0]) {
      return pressurePa[0] * gasDensityKgM3 / Math.exp(logGasDensity[0]);
    }
    if (logDensity >= logGasDensity[last]) {
      return pressurePa[last] * gasDensityKgM3 / Math.exp(logGasDensity[last]);
    }
    int k = interval(logGasDensity, logDensity);
    double slope = (logGasDensity[k + 1] - logGasDensity[k]) / (logPressure[k + 1] - logPressure[k]);
    double pressure = Math.exp(logPressure[k] + (logDensity - logGasDensity[k]) / slope);
    return Math.max(pressurePa[k], Math.min(pressurePa[k + 1], pressure));
  }

  /**
   * Split of the feed between the phases at one pressure.
   *
   * <p>
   * These are the equilibrium fractions of the tabulated fluid at the table temperature. A flow model without mass
   * transfer can use them to divide a total feed rate into gas, oil and water rates at its inlet pressure.
   * </p>
   *
   * @param pressurePa absolute pressure in Pa
   * @return mass fraction of the feed in the gas, the oil and the water phase; the three sum to one
   */
  public double[] feedPhaseMassFractions(double pressurePa) {
    double gas = Math.max(0.0, linear(gasMassFraction, pressurePa));
    double oil = Math.max(0.0, linear(oilMassFraction, pressurePa));
    double water = Math.max(0.0, linear(waterMassFraction, pressurePa));
    double total = gas + oil + water;
    return new double[] {gas / total, oil / total, water / total};
  }

  /** @return true if the flash found a gas phase at one or more table pressures */
  public boolean isGasPresent() {
    return gasPresent;
  }

  /** @return true if the flash found a hydrocarbon liquid at one or more table pressures */
  public boolean isOilPresent() {
    return oilPresent;
  }

  /** @return true if the flash found an aqueous phase at one or more table pressures */
  public boolean isWaterPresent() {
    return waterPresent;
  }

  /** @return table temperature in K */
  public double getTemperatureK() {
    return temperatureK;
  }

  /** @return lowest table pressure in Pa */
  public double getMinimumPressurePa() {
    return pressurePa[0];
  }

  /** @return highest table pressure in Pa */
  public double getMaximumPressurePa() {
    return pressurePa[pressurePa.length - 1];
  }

  /** @return number of table pressures */
  public int getNumberOfPoints() {
    return pressurePa.length;
  }

  /** @return table pressures in Pa */
  public double[] getTablePressuresPa() {
    return pressurePa.clone();
  }

  /**
   * Largest change made to a tabulated density so that it rises with pressure.
   *
   * @return largest relative difference between a table density and the flashed density it replaced; zero when every
   * flashed density already rose fast enough
   */
  public double getMaximumDensityAdjustment() {
    return maximumDensityAdjustment;
  }
}

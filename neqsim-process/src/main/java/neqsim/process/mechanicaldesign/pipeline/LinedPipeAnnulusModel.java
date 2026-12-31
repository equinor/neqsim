package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.Arrays;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Gas permeation into the annulus of a pipe with a tight-fit thermoplastic liner, and the resulting liner overpressure.
 *
 * <p>
 * Gas dissolves in the liner, diffuses through it and collects in the narrow gap between liner and steel. When the bore
 * is depressurised faster than the gas can diffuse back, the annulus pressure exceeds the bore pressure and may push
 * the liner inwards. The model solves transient radial diffusion in the liner wall with linear (Henry) solubility,
 * coupled to a closed annulus of constant volume. The annulus gas follows the equation of state of the supplied fluid.
 * </p>
 *
 * <p>
 * Permeability and solubility depend strongly on polymer grade, gas, temperature and ageing, so they are required
 * inputs without defaults. The gas is treated as one species. The model is isothermal and one-dimensional, and does not
 * cover leakage past end terminations, flow along the annulus, plasticisation, creep, blistering or the shape of the
 * liner after buckling. It is a screening tool and does not qualify a liner for gas service.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class LinedPipeAnnulusModel implements Serializable {
  private static final long serialVersionUID = 1000L;
  private static final double GAS_CONSTANT = 8.314462618;
  private static final double SECONDS_PER_DAY = 86400.0;
  /** Moles in one normal cubic metre (273.15 K, 1.01325 bara). */
  private static final double MOLES_PER_NORMAL_M3 = 1.01325e5 / (GAS_CONSTANT * 273.15);
  private static final int WALL_CELLS = 50;
  private static final int TABLE_POINTS = 60;
  private static final int RAMP_STEPS = 400;

  private final double temperature;
  private final double innerRadius;
  private final double outerRadius;
  private final double annulusVolume;
  private final double[] tablePressure = new double[TABLE_POINTS];
  private final double[] tableAnnulusGas = new double[TABLE_POINTS];
  private double permeability = Double.NaN;
  private double solubility = Double.NaN;

  /**
   * Creates a model for one temperature.
   *
   * @param gas gas in the bore with its temperature, composition and mixing rule set; it is not changed
   * @param linerOuterDiameter installed outer diameter of the liner, equal to the steel inner diameter, in m
   * @param linerThickness liner wall thickness in m
   * @param annulusGap radial gap between liner and steel in m
   * @param maximumPressure highest pressure to be calculated in bara
   * @throws IllegalArgumentException if a dimension or the pressure is not physically possible
   */
  public LinedPipeAnnulusModel(SystemInterface gas, double linerOuterDiameter, double linerThickness, double annulusGap,
      double maximumPressure) {
    requirePositive(linerOuterDiameter, "linerOuterDiameter");
    requirePositive(linerThickness, "linerThickness");
    requirePositive(annulusGap, "annulusGap");
    if (linerThickness >= 0.5 * linerOuterDiameter) {
      throw new IllegalArgumentException("linerThickness must be smaller than the liner outer radius");
    }
    if (!(maximumPressure > 1.0) || Double.isInfinite(maximumPressure)) {
      throw new IllegalArgumentException("maximumPressure must be finite and above 1 bara");
    }
    temperature = gas.getTemperature();
    outerRadius = 0.5 * linerOuterDiameter;
    innerRadius = outerRadius - linerThickness;
    annulusVolume = Math.PI * annulusGap * (2.0 * outerRadius + annulusGap);
    double lowest = 0.1;
    for (int i = 0; i < TABLE_POINTS; i++) {
      double pressure = lowest * Math.pow(maximumPressure / lowest, i / (TABLE_POINTS - 1.0));
      tablePressure[i] = pressure;
      tableAnnulusGas[i] = annulusVolume * molarDensity(gas, pressure) / MOLES_PER_NORMAL_M3;
    }
  }

  /**
   * Sets the gas permeability of the liner at the model temperature.
   *
   * @param value permeability in cm3(STP) mm/(m2 bar day), with STP at 273.15 K and 1.01325 bara
   */
  public void setPermeability(double value) {
    permeability = requirePositive(value, "permeability");
  }

  /**
   * Sets the gas permeability from a value at another temperature, using an Arrhenius relation.
   *
   * @param referenceValue permeability at the reference temperature in cm3(STP) mm/(m2 bar day)
   * @param referenceTemperature reference temperature in K
   * @param activationEnergy activation energy of permeation in J/mol
   */
  public void setPermeability(double referenceValue, double referenceTemperature, double activationEnergy) {
    requirePositive(referenceTemperature, "referenceTemperature");
    requirePositive(activationEnergy, "activationEnergy");
    setPermeability(requirePositive(referenceValue, "referenceValue")
        * Math.exp(-activationEnergy / GAS_CONSTANT * (1.0 / temperature - 1.0 / referenceTemperature)));
  }

  /**
   * Returns the gas permeability at the model temperature.
   *
   * @return permeability in cm3(STP) mm/(m2 bar day)
   */
  public double getPermeability() {
    return permeability;
  }

  /**
   * Sets the gas solubility of the liner at the model temperature.
   *
   * @param value solubility in cm3(STP) gas per cm3 polymer and bar
   */
  public void setSolubility(double value) {
    solubility = requirePositive(value, "solubility");
  }

  /**
   * Returns the gas solubility at the model temperature.
   *
   * @return solubility in cm3(STP)/(cm3 bar)
   */
  public double getSolubility() {
    return solubility;
  }

  /**
   * Returns the gas held in the annulus.
   *
   * @param pressure annulus pressure in bara
   * @return gas amount per metre of pipe in normal m3/m
   */
  public double getAnnulusGasInventory(double pressure) {
    checkPressure(pressure);
    int i = Arrays.binarySearch(tablePressure, pressure);
    if (i >= 0) {
      return tableAnnulusGas[i];
    }
    int high = Math.min(-i - 1, TABLE_POINTS - 1);
    if (high == 0) {
      return tableAnnulusGas[0] * pressure / tablePressure[0];
    }
    double fraction = (pressure - tablePressure[high - 1]) / (tablePressure[high] - tablePressure[high - 1]);
    return tableAnnulusGas[high - 1] + fraction * (tableAnnulusGas[high] - tableAnnulusGas[high - 1]);
  }

  /**
   * Returns the gas dissolved in a liner wall in equilibrium with a gas pressure.
   *
   * @param pressure gas pressure in bara
   * @return gas amount per metre of pipe in normal m3/m
   */
  public double getWallGasInventory(double pressure) {
    requireTransportData();
    checkPressure(pressure);
    return solubility * Math.PI * (outerRadius * outerRadius - innerRadius * innerRadius) * pressure;
  }

  /**
   * Calculates the annulus pressure for a bore pressure history. The liner wall and the annulus start in equilibrium
   * with the given gas pressure. The bore pressure is linear between the points. Each interval is one implicit time
   * step, so refine the time grid until the result no longer changes.
   *
   * @param time increasing times in days
   * @param borePressure bore gas pressures in bara, one per time
   * @param initialGasPressure initial gas pressure in the liner wall and the annulus in bara
   * @return annulus pressures in bara, one per time
   * @throws IllegalArgumentException if the arrays do not match, the times do not increase or a pressure is out of
   * range
   */
  public double[] calculateAnnulusPressure(double[] time, double[] borePressure, double initialGasPressure) {
    requireTransportData();
    if (time.length != borePressure.length || time.length < 2) {
      throw new IllegalArgumentException("time and borePressure must have the same length of at least 2");
    }
    checkPressure(initialGasPressure);
    for (int i = 0; i < time.length; i++) {
      checkPressure(borePressure[i]);
      if (!Double.isFinite(time[i]) || i > 0 && !(time[i] > time[i - 1])) {
        throw new IllegalArgumentException("time must be finite and increasing");
      }
    }
    double[] state = new double[WALL_CELLS + 1];
    Arrays.fill(state, initialGasPressure);
    double[] annulus = new double[time.length];
    annulus[0] = initialGasPressure;
    for (int i = 1; i < time.length; i++) {
      advance(state, borePressure[i], (time[i] - time[i - 1]) * SECONDS_PER_DAY);
      annulus[i] = state[WALL_CELLS];
    }
    return annulus;
  }

  /**
   * Calculates the highest constant depressurisation rate that keeps the annulus overpressure within a limit. The liner
   * and the annulus are in equilibrium with the initial bore pressure at the start.
   *
   * @param initialPressure initial bore pressure in bara
   * @param finalPressure final bore pressure in bara
   * @param allowableOverpressure allowed annulus pressure minus bore pressure in bar, including any safety factor
   * @return depressurisation rate in bar/day
   * @throws IllegalArgumentException if the pressures are not decreasing or the full pressure drop is within the limit
   */
  public double getMaximumDepressurizationRate(double initialPressure, double finalPressure,
      double allowableOverpressure) {
    requireTransportData();
    checkPressure(initialPressure);
    checkPressure(finalPressure);
    requirePositive(allowableOverpressure, "allowableOverpressure");
    if (!(initialPressure - finalPressure > allowableOverpressure)) {
      throw new IllegalArgumentException(
          "the pressure drop must exceed allowableOverpressure, otherwise the liner sets no rate limit");
    }
    double low = allowableOverpressure / getLag(initialPressure);
    double high = low;
    while (getRampOverpressure(initialPressure, finalPressure, low) > allowableOverpressure) {
      low *= 0.5;
    }
    while (getRampOverpressure(initialPressure, finalPressure, high) <= allowableOverpressure) {
      high *= 2.0;
    }
    while (high - low > 1.0e-4 * high) {
      double rate = 0.5 * (low + high);
      if (getRampOverpressure(initialPressure, finalPressure, rate) > allowableOverpressure) {
        high = rate;
      } else {
        low = rate;
      }
    }
    return low;
  }

  /**
   * Returns the annulus overpressure in a slow, steady depressurisation. This is the exact limit of the diffusion
   * equation when liner and annulus pressure fall at the same rate as the bore pressure.
   *
   * @param rate depressurisation rate in bar/day
   * @param annulusPressure annulus pressure in bara
   * @return annulus pressure minus bore pressure in bar
   */
  public double getQuasiSteadyOverpressure(double rate, double annulusPressure) {
    requireTransportData();
    requirePositive(rate, "rate");
    checkPressure(annulusPressure);
    return rate * getLag(annulusPressure);
  }

  /**
   * Collapse pressure of a liner supported by the steel pipe, Glock (1977): {@code pcr = E / (1 - nu^2) * (t / D)^2.2}.
   *
   * @param elasticModulus modulus of the liner at temperature and load duration in MPa
   * @param poissonRatio Poisson ratio, from 0 and below 0.5
   * @return critical external pressure in bar, without safety factor
   */
  public double getSupportedCollapsePressure(double elasticModulus, double poissonRatio) {
    double ratio = (outerRadius - innerRadius) / (2.0 * outerRadius);
    return planeStrainModulusBar(elasticModulus, poissonRatio) * Math.pow(ratio, 2.2);
  }

  /**
   * Collapse pressure of a long liner without support from the steel pipe: {@code pcr = 2 E / (1 - nu^2) * (t / Dm)^3},
   * with Dm the mean diameter.
   *
   * @param elasticModulus modulus of the liner at temperature and load duration in MPa
   * @param poissonRatio Poisson ratio, from 0 and below 0.5
   * @return critical external pressure in bar, without safety factor
   */
  public double getUnsupportedCollapsePressure(double elasticModulus, double poissonRatio) {
    double ratio = (outerRadius - innerRadius) / (outerRadius + innerRadius);
    return 2.0 * planeStrainModulusBar(elasticModulus, poissonRatio) * Math.pow(ratio, 3.0);
  }

  /**
   * Largest overpressure during a constant depressurisation.
   *
   * @param initialPressure initial pressure in bara
   * @param finalPressure final pressure in bara
   * @param rate depressurisation rate in bar/day
   * @return largest annulus pressure minus bore pressure in bar
   */
  private double getRampOverpressure(double initialPressure, double finalPressure, double rate) {
    double[] time = new double[RAMP_STEPS + 1];
    double[] bore = new double[RAMP_STEPS + 1];
    for (int i = 0; i <= RAMP_STEPS; i++) {
      double fraction = (double) i / RAMP_STEPS;
      bore[i] = initialPressure + fraction * (finalPressure - initialPressure);
      time[i] = fraction * (initialPressure - finalPressure) / rate;
    }
    double[] annulus = calculateAnnulusPressure(time, bore, initialPressure);
    double largest = 0.0;
    for (int i = 0; i <= RAMP_STEPS; i++) {
      largest = Math.max(largest, annulus[i] - bore[i]);
    }
    return largest;
  }

  /**
   * Quasi-steady time lag between bore and annulus pressure.
   *
   * @param pressure annulus pressure in bara
   * @return lag in days
   */
  private double getLag(double pressure) {
    double logarithm = Math.log(outerRadius / innerRadius);
    double wall = solubility * Math.PI
        * (outerRadius * outerRadius * logarithm - 0.5 * (outerRadius * outerRadius - innerRadius * innerRadius));
    return (getAnnulusCapacity(pressure) * logarithm + wall) / (2.0 * Math.PI * permeabilitySi()) / SECONDS_PER_DAY;
  }

  /**
   * Advances the wall and annulus pressures by one implicit step.
   *
   * @param state gas pressures in the wall cells and, last, in the annulus, in bara; updated in place
   * @param borePressure bore pressure at the end of the step in bara
   * @param step time step in s
   */
  private void advance(double[] state, double borePressure, double step) {
    int n = WALL_CELLS;
    double[] lower = new double[n + 1];
    double[] diagonal = new double[n + 1];
    double[] upper = new double[n + 1];
    double[] right = new double[n + 1];
    double width = (outerRadius - innerRadius) / n;
    double factor = 2.0 * Math.PI * permeabilitySi();
    double inner = factor / Math.log((innerRadius + 0.5 * width) / innerRadius);
    diagonal[0] = inner;
    right[0] = inner * borePressure;
    for (int i = 0; i < n; i++) {
      double radius = innerRadius + (i + 0.5) * width;
      double capacity = solubility * 2.0 * Math.PI * radius * width / step;
      double outerPoint = i == n - 1 ? outerRadius : radius + width;
      double conductance = factor / Math.log(outerPoint / radius);
      diagonal[i] += capacity + conductance;
      right[i] += capacity * state[i];
      upper[i] = -conductance;
      lower[i + 1] = -conductance;
      diagonal[i + 1] += conductance;
    }
    double annulusStart = state[n];
    double annulusEnd = annulusStart;
    for (int iteration = 0; iteration < 20; iteration++) {
      double capacity = getMeanAnnulusCapacity(annulusStart, annulusEnd) / step;
      double[] solution = solveTridiagonal(lower, diagonal, upper, right, capacity, capacity * annulusStart);
      double change = Math.abs(solution[n] - annulusEnd);
      annulusEnd = solution[n];
      System.arraycopy(solution, 0, state, 0, n + 1);
      if (change < 1.0e-8 * annulusEnd) {
        return;
      }
    }
    throw new IllegalStateException("annulus pressure did not converge, use a finer time grid");
  }

  /**
   * Solves the tridiagonal step equations with an extra storage term in the last row.
   *
   * @param lower lower diagonal
   * @param diagonal main diagonal
   * @param upper upper diagonal
   * @param right right-hand side
   * @param lastDiagonal addition to the last main diagonal element
   * @param lastRight addition to the last right-hand side element
   * @return solution
   */
  private static double[] solveTridiagonal(double[] lower, double[] diagonal, double[] upper, double[] right,
      double lastDiagonal, double lastRight) {
    int last = diagonal.length - 1;
    double[] d = diagonal.clone();
    double[] x = right.clone();
    d[last] += lastDiagonal;
    x[last] += lastRight;
    for (int i = 1; i <= last; i++) {
      double factor = lower[i] / d[i - 1];
      d[i] -= factor * upper[i - 1];
      x[i] -= factor * x[i - 1];
    }
    x[last] /= d[last];
    for (int i = last - 1; i >= 0; i--) {
      x[i] = (x[i] - upper[i] * x[i + 1]) / d[i];
    }
    return x;
  }

  /**
   * Annulus storage capacity between two pressures, which conserves the gas amount over a step.
   *
   * @param first first pressure in bara
   * @param second second pressure in bara
   * @return capacity in normal m3/(m bar)
   */
  private double getMeanAnnulusCapacity(double first, double second) {
    if (Math.abs(first - second) < 1.0e-6 * first) {
      return getAnnulusCapacity(first);
    }
    return (getAnnulusGasInventory(first) - getAnnulusGasInventory(second)) / (first - second);
  }

  /**
   * Annulus storage capacity at a pressure.
   *
   * @param pressure pressure in bara
   * @return capacity in normal m3/(m bar)
   */
  private double getAnnulusCapacity(double pressure) {
    double high = Math.min(pressure * 1.01, tablePressure[TABLE_POINTS - 1]);
    double low = pressure * 0.99;
    return (getAnnulusGasInventory(high) - getAnnulusGasInventory(low)) / (high - low);
  }

  /**
   * Converts the permeability to consistent units.
   *
   * @return permeability in normal m3 m/(m2 bar s)
   */
  private double permeabilitySi() {
    return permeability * 1.0e-9 / SECONDS_PER_DAY;
  }

  /**
   * Plane-strain modulus.
   *
   * @param elasticModulus modulus in MPa
   * @param poissonRatio Poisson ratio
   * @return plane-strain modulus in bar
   */
  private static double planeStrainModulusBar(double elasticModulus, double poissonRatio) {
    requirePositive(elasticModulus, "elasticModulus");
    if (!(poissonRatio >= 0.0 && poissonRatio < 0.5)) {
      throw new IllegalArgumentException("poissonRatio must be from 0 and below 0.5");
    }
    return 10.0 * elasticModulus / (1.0 - poissonRatio * poissonRatio);
  }

  /**
   * Molar density of the gas at a pressure and its own temperature.
   *
   * @param gas gas; it is not changed
   * @param pressure pressure in bara
   * @return molar density in mol/m3
   */
  private static double molarDensity(SystemInterface gas, double pressure) {
    SystemInterface state = gas.clone();
    state.setPressure(pressure, "bara");
    new ThermodynamicOperations(state).TPflash();
    state.init(1);
    return pressure * 1.0e5 / (state.getZ() * GAS_CONSTANT * state.getTemperature());
  }

  /**
   * Checks that a pressure is within the calculated range.
   *
   * @param pressure pressure in bara
   */
  private void checkPressure(double pressure) {
    if (!(pressure > 0.0 && pressure <= tablePressure[TABLE_POINTS - 1] * (1.0 + 1.0e-9))) {
      throw new IllegalArgumentException(
          "pressure must be above 0 and at most the maximumPressure of the model, was " + pressure);
    }
  }

  /** Checks that permeability and solubility have been set. */
  private void requireTransportData() {
    if (Double.isNaN(permeability) || Double.isNaN(solubility)) {
      throw new IllegalStateException("call setPermeability and setSolubility before calculating");
    }
  }

  /**
   * Checks that an input is finite and positive.
   *
   * @param value value to check
   * @param name input name for the message
   * @return the value
   */
  private static double requirePositive(double value, String name) {
    if (!(value > 0.0) || Double.isInfinite(value)) {
      throw new IllegalArgumentException(name + " must be finite and positive, was " + value);
    }
    return value;
  }
}

package neqsim.process.equipment.pipeline.drying;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Motion of a dewatering pig train driven by gas through a liquid-filled pipe with an elevation profile.
 *
 * <p>
 * Gas is injected at a constant mass rate behind the train. The train pushes the liquid column ahead of it out through
 * the far end against a back pressure. The gas pressure follows from the gas mass and the volume behind the train. The
 * train speed follows from a quasi-steady force balance on the liquid column:
 * </p>
 *
 * <pre>
 * p_gas - p_back - rho g (z_outlet - z_train) - dp_pigs = f rho v^2 (L - x) / (2 D)
 * </pre>
 *
 * <p>
 * with the Haaland friction factor. Where the left side is negative the train stands still while the gas pressure
 * builds. A speed limit represents the choke or pump that controls the discharge; without it the train would run away
 * as the liquid column shortens or runs downhill.
 * </p>
 *
 * <p>
 * Assumptions. Inertia of the liquid and the pigs, the length of the train, the weight of the gas column and pressure
 * waves are left out. The gas behind the train is at one pressure and at the ambient temperature, with a constant
 * compressibility factor taken at the back pressure. Gas does not pass the pigs.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class PigTrainHydraulics implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final double GAS_CONSTANT = 8.314462618;
  private static final double GRAVITY = 9.80665;
  private final double lengthMetres;
  private final double diameterMetres;
  private final double[] elevationMetres;
  private double liquidDensity = 1000.0;
  private double liquidViscosity = 1.5e-3;
  private double roughnessMetres = 4.5e-5;
  private double backPressurePa = 1.0e5;
  private double gasMassRateKgPerSecond = Double.NaN;
  private double pigPressureDropPa = 0.0;
  private double maximumVelocity = 2.0;
  private double launcherVolumeCubicMetres = 1.0;
  private double specificGasConstantTimesTemperature = Double.NaN;

  /**
   * Create a pig-train run.
   *
   * @param lengthMetres pipe length in m, positive
   * @param diameterMetres inner diameter in m, positive
   * @param elevationMetres elevation of the centre of each cell in m, at least two cells
   */
  public PigTrainHydraulics(double lengthMetres, double diameterMetres, double[] elevationMetres) {
    if (!(lengthMetres > 0.0) || !(diameterMetres > 0.0) || elevationMetres == null || elevationMetres.length < 2) {
      throw new IllegalArgumentException("Give a positive length and diameter and at least two elevations");
    }
    this.lengthMetres = lengthMetres;
    this.diameterMetres = diameterMetres;
    this.elevationMetres = elevationMetres.clone();
  }

  /**
   * Set the liquid that fills the pipe.
   *
   * @param densityKgPerCubicMetre density in kg/m3, positive
   * @param viscosityPascalSecond viscosity in Pa s, positive
   */
  public void setLiquid(double densityKgPerCubicMetre, double viscosityPascalSecond) {
    if (!(densityKgPerCubicMetre > 0.0) || !(viscosityPascalSecond > 0.0)) {
      throw new IllegalArgumentException("Liquid density and viscosity must be positive");
    }
    liquidDensity = densityKgPerCubicMetre;
    liquidViscosity = viscosityPascalSecond;
  }

  /**
   * Set the driving gas. Its compressibility factor is taken at its own temperature and the back pressure.
   *
   * @param gas the driving gas, with its mixing rule set and at the ambient temperature
   */
  public void setGas(SystemInterface gas) {
    if (gas == null) {
      throw new IllegalArgumentException("Give the driving gas");
    }
    SystemInterface state = gas.clone();
    state.setPressure(backPressurePa / 1.0e5);
    new ThermodynamicOperations(state).TPflash();
    state.initProperties();
    specificGasConstantTimesTemperature = state.getPhase(0).getZ() * GAS_CONSTANT * state.getTemperature()
        / state.getMolarMass();
  }

  /**
   * Set the pressure the liquid is discharged against at the far end.
   *
   * @param pascal absolute pressure in Pa, positive; set it before the gas
   */
  public void setBackPressure(double pascal) {
    if (!(pascal > 0.0) || Double.isInfinite(pascal)) {
      throw new IllegalArgumentException("Back pressure must be positive and finite");
    }
    backPressurePa = pascal;
  }

  /**
   * Set the gas injection rate.
   *
   * @param kgPerSecond mass rate in kg/s, positive
   */
  public void setGasMassRate(double kgPerSecond) {
    if (!(kgPerSecond > 0.0) || Double.isInfinite(kgPerSecond)) {
      throw new IllegalArgumentException("Gas mass rate must be positive and finite");
    }
    gasMassRateKgPerSecond = kgPerSecond;
  }

  /**
   * Set the pressure difference needed to move the pigs.
   *
   * @param pascal sum of the differential pressures of all pigs of the train in Pa, nonnegative
   */
  public void setPigPressureDrop(double pascal) {
    if (pascal < 0.0 || Double.isNaN(pascal) || Double.isInfinite(pascal)) {
      throw new IllegalArgumentException("Pig pressure drop must be nonnegative and finite");
    }
    pigPressureDropPa = pascal;
  }

  /**
   * Set the speed the discharge control holds the train to.
   *
   * @param metresPerSecond largest train speed in m/s, positive
   */
  public void setMaximumVelocity(double metresPerSecond) {
    if (!(metresPerSecond > 0.0) || Double.isInfinite(metresPerSecond)) {
      throw new IllegalArgumentException("Maximum velocity must be positive and finite");
    }
    maximumVelocity = metresPerSecond;
  }

  /**
   * Set the wall roughness and the gas volume behind the train at launch.
   *
   * @param roughness wall roughness in m, nonnegative
   * @param launcherVolume gas volume behind the train at the start in m3, positive
   */
  public void setRoughnessAndLauncherVolume(double roughness, double launcherVolume) {
    if (roughness < 0.0 || !(launcherVolume > 0.0)) {
      throw new IllegalArgumentException("Roughness must be nonnegative and the launcher volume positive");
    }
    roughnessMetres = roughness;
    launcherVolumeCubicMetres = launcherVolume;
  }

  /**
   * Elevation of the pipe at a position.
   *
   * @param position distance from the inlet in m
   * @return elevation in m, interpolated between the cell centres
   */
  public double elevation(double position) {
    int cells = elevationMetres.length;
    double index = position / lengthMetres * cells - 0.5;
    if (index <= 0.0) {
      return elevationMetres[0];
    }
    if (index >= cells - 1) {
      return elevationMetres[cells - 1];
    }
    int lower = (int) Math.floor(index);
    return elevationMetres[lower] + (index - lower) * (elevationMetres[lower + 1] - elevationMetres[lower]);
  }

  /**
   * Run the train from the inlet to the outlet.
   *
   * @param timeStepSeconds time step in s, positive
   * @param maximumSeconds time after which the run stops if the train has not arrived, positive
   * @return position, speed, pressure and discharge against time
   */
  public Result run(double timeStepSeconds, double maximumSeconds) {
    if (!(timeStepSeconds > 0.0) || !(maximumSeconds > 0.0)) {
      throw new IllegalArgumentException("Time step and maximum time must be positive");
    }
    if (Double.isNaN(gasMassRateKgPerSecond) || Double.isNaN(specificGasConstantTimesTemperature)) {
      throw new IllegalStateException("Set the gas and the gas mass rate");
    }
    double area = Math.PI * diameterMetres * diameterMetres / 4.0;
    double outletElevation = elevationMetres[elevationMetres.length - 1];
    // The launcher starts at the pressure that just balances the liquid column.
    double position = 0.0;
    double startPressure = backPressurePa + liquidDensity * GRAVITY * (outletElevation - elevation(0.0));
    double gasMass = Math.max(startPressure, 1.0e4) * launcherVolumeCubicMetres / specificGasConstantTimesTemperature;
    List<double[]> rows = new ArrayList<double[]>();
    double time = 0.0;
    double velocity = 0.0;
    while (true) {
      double pressure = gasMass * specificGasConstantTimesTemperature / (launcherVolumeCubicMetres + area * position);
      double driving = pressure - backPressurePa - liquidDensity * GRAVITY * (outletElevation - elevation(position))
          - pigPressureDropPa;
      double column = Math.max(lengthMetres - position, diameterMetres);
      velocity = 0.0;
      if (driving > 0.0) {
        double friction = 0.02;
        for (int iteration = 0; iteration < 8; iteration++) {
          velocity = Math.sqrt(2.0 * diameterMetres * driving / (friction * liquidDensity * column));
          double reynolds = Math.max(liquidDensity * velocity * diameterMetres / liquidViscosity, 1.0);
          friction = reynolds < 2300.0 ? 64.0 / reynolds
              : Math.pow(-1.8 * Math.log10(Math.pow(roughnessMetres / diameterMetres / 3.7, 1.11) + 6.9 / reynolds),
                  -2.0);
        }
        velocity = Math.min(velocity, maximumVelocity);
      }
      rows.add(new double[] {time, position, velocity, pressure, velocity * area * liquidDensity, gasMass,
          elevation(position)});
      if (position >= lengthMetres || time >= maximumSeconds) {
        break;
      }
      double step = Math.min(timeStepSeconds, maximumSeconds - time);
      if (velocity > 0.0) {
        step = Math.min(step, (lengthMetres - position) / velocity);
      }
      position = Math.min(lengthMetres, position + velocity * step);
      gasMass += gasMassRateKgPerSecond * step;
      time += step;
    }
    return new Result(rows, lengthMetres);
  }

  /** Time series of a pig-train run. */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1L;
    private final List<double[]> rows;
    private final double length;

    private Result(List<double[]> rows, double length) {
      this.rows = rows;
      this.length = length;
    }

    /** @return time of each row in s */
    public double[] getTimesSeconds() {
      return column(0);
    }

    /** @return distance of the train from the inlet in m */
    public double[] getPositionsMetres() {
      return column(1);
    }

    /** @return train speed in m/s */
    public double[] getVelocitiesMetresPerSecond() {
      return column(2);
    }

    /** @return gas pressure behind the train in Pa */
    public double[] getGasPressuresPa() {
      return column(3);
    }

    /** @return liquid discharged at the outlet in kg/s */
    public double[] getLiquidDischargeKgPerSecond() {
      return column(4);
    }

    /** @return gas mass behind the train in kg */
    public double[] getGasMassesKg() {
      return column(5);
    }

    /** @return elevation of the train in m */
    public double[] getElevationsMetres() {
      return column(6);
    }

    /** @return true when the train reached the outlet within the run */
    public boolean hasArrived() {
      return rows.get(rows.size() - 1)[1] >= length;
    }

    /** @return time the train reached the outlet in s, {@code NaN} if it did not */
    public double getArrivalSeconds() {
      return hasArrived() ? rows.get(rows.size() - 1)[0] : Double.NaN;
    }

    /** @return highest gas pressure behind the train in Pa */
    public double getMaximumGasPressurePa() {
      double highest = 0.0;
      for (double[] row : rows) {
        highest = Math.max(highest, row[3]);
      }
      return highest;
    }

    /**
     * Time at which the train has passed each cell of the pipe.
     *
     * @param cells number of cells along the pipe
     * @return time in s at which the train passes the downstream end of each cell; {@code NaN} for cells it did not
     * reach
     */
    public double[] getExposureTimesSeconds(int cells) {
      double[] times = new double[cells];
      int row = 0;
      for (int cell = 0; cell < cells; cell++) {
        double end = (cell + 1) * length / cells;
        while (row < rows.size() - 1 && rows.get(row + 1)[1] < end) {
          row++;
        }
        if (row >= rows.size() - 1 && rows.get(rows.size() - 1)[1] < end - 1.0e-9) {
          times[cell] = Double.NaN;
          continue;
        }
        double[] before = rows.get(row);
        double[] after = rows.get(Math.min(row + 1, rows.size() - 1));
        double share = after[1] > before[1] ? (end - before[1]) / (after[1] - before[1]) : 1.0;
        times[cell] = before[0] + Math.min(1.0, Math.max(0.0, share)) * (after[0] - before[0]);
      }
      return times;
    }

    private double[] column(int index) {
      double[] values = new double[rows.size()];
      for (int row = 0; row < values.length; row++) {
        values[row] = rows.get(row)[index];
      }
      return values;
    }
  }
}

package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import java.io.Serializable;
import java.util.Arrays;
import java.util.Locale;

/**
 * Time series of the quantities that describe a slugging cycle in a pipeline-riser system.
 *
 * <p>
 * One sample holds the time, the inlet pressure, the riser-base pressure, the liquid and gas mass rates leaving the
 * outlet, the gas mass rate entering the riser, the mean liquid holdup of the riser and of the pipe upstream of it, the
 * length of liquid-filled pipe upstream of the riser base, and the liquid inventory. Samples are appended with
 * {@link #record(TwoFluidSluggingSolver)} during a simulation, or with
 * {@link #add(double, double, double, double, double, double, double, double, double, double)} for measured data, and
 * are evaluated by {@link SluggingCycleAnalysis}.
 * </p>
 *
 * <p>
 * The probe cell is the riser base found by {@link SluggingPipeGeometry#getRiserBaseCell()}. A pipe without a riser
 * uses the cell with the lowest centre instead, and the cells from there to the outlet take the role of the riser.
 * </p>
 *
 * <p>
 * Outlet rates recorded from a solver are means over the interval since the previous sample, taken from the cumulative
 * outlet masses, so the time integral of a recorded rate is the mass that left the pipe. The first sample has no
 * previous sample and holds the rates of the last solver step.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SluggingTimeSeries implements Serializable {
  private static final long serialVersionUID = 1L;

  /** Number of quantities stored per sample. */
  private static final int COLUMNS = 10;
  private static final int TIME = 0;
  private static final int INLET_PRESSURE = 1;
  private static final int RISER_BASE_PRESSURE = 2;
  private static final int OUTLET_LIQUID_RATE = 3;
  private static final int OUTLET_GAS_RATE = 4;
  private static final int RISER_GAS_RATE = 5;
  private static final int RISER_HOLDUP = 6;
  private static final int UPSTREAM_HOLDUP = 7;
  private static final int PENETRATION = 8;
  private static final int LIQUID_INVENTORY = 9;
  /** Number of samples allocated at first. */
  private static final int INITIAL_CAPACITY = 256;

  private final int probeCell;
  private final boolean hasRiser;
  private final double[] cellLengthsM;
  private double[][] data = new double[COLUMNS][INITIAL_CAPACITY];
  private int size;
  private boolean hasPreviousOutletMass;
  private double previousOutletLiquidKg;
  private double previousOutletGasKg;

  /**
   * Create an empty series for a simulation on a given pipe.
   *
   * @param geometry pipe mesh of the solver that will be recorded
   * @throws IllegalArgumentException if the geometry is null
   */
  public SluggingTimeSeries(SluggingPipeGeometry geometry) {
    if (geometry == null) {
      throw new IllegalArgumentException("geometry is required");
    }
    this.cellLengthsM = geometry.getCellLengths();
    int base = geometry.getRiserBaseCell();
    this.hasRiser = base >= 0;
    this.probeCell = hasRiser ? base : lowestCell(geometry);
  }

  /**
   * Create an empty series for measured or externally calculated data.
   *
   * <p>
   * Such a series is filled with
   * {@link #add(double, double, double, double, double, double, double, double, double, double)} and cannot record a
   * solver.
   * </p>
   */
  public SluggingTimeSeries() {
    this.cellLengthsM = new double[0];
    this.hasRiser = false;
    this.probeCell = -1;
  }

  /**
   * Find the cell with the lowest centre.
   *
   * @param geometry pipe mesh
   * @return index of the lowest cell; the first one when several are equally low
   */
  private static int lowestCell(SluggingPipeGeometry geometry) {
    int lowest = 0;
    for (int i = 1; i < geometry.getNumberOfCells(); i++) {
      if (geometry.getCellCentreElevation(i) < geometry.getCellCentreElevation(lowest) - 1.0e-12) {
        lowest = i;
      }
    }
    return lowest;
  }

  /**
   * Append the present state of a solver as one sample.
   *
   * @param solver initialized solver on the pipe this series was created for
   * @throws IllegalArgumentException if the solver is null, has another number of cells, or its time is earlier than
   * the last sample
   * @throws IllegalStateException if the series was created without a geometry
   */
  public void record(TwoFluidSluggingSolver solver) {
    if (probeCell < 0) {
      throw new IllegalStateException("a series without a geometry cannot record a solver");
    }
    if (solver == null) {
      throw new IllegalArgumentException("solver is required");
    }
    int cells = cellLengthsM.length;
    if (solver.getGeometry().getNumberOfCells() != cells) {
      throw new IllegalArgumentException("the solver has " + solver.getGeometry().getNumberOfCells()
          + " cells but the series was created for " + cells);
    }
    double time = solver.getTime();
    double[] holdup = solver.getLiquidHoldupProfile();
    double[] cumulativeOutlet = solver.getCumulativeOutletMassKg();
    double outletLiquidKg = cumulativeOutlet[TwoFluidSluggingSolver.OIL]
        + cumulativeOutlet[TwoFluidSluggingSolver.WATER];
    double outletGasKg = cumulativeOutlet[TwoFluidSluggingSolver.GAS];
    double[] outletRates = solver.getOutletMassRates();
    double liquidRate = outletRates[TwoFluidSluggingSolver.OIL] + outletRates[TwoFluidSluggingSolver.WATER];
    double gasRate = outletRates[TwoFluidSluggingSolver.GAS];
    if (hasPreviousOutletMass && size > 0 && time > data[TIME][size - 1]) {
      double interval = time - data[TIME][size - 1];
      liquidRate = (outletLiquidKg - previousOutletLiquidKg) / interval;
      gasRate = (outletGasKg - previousOutletGasKg) / interval;
    }
    double[] inventory = solver.getPhaseInventoriesKg();
    add(time, solver.getPressure(0), solver.getPressure(probeCell), liquidRate, gasRate,
        solver.getGasMassRateAtFace(Math.max(probeCell, 1)), meanHoldup(holdup, probeCell, cells),
        meanHoldup(holdup, 0, probeCell), solver.getLiquidPenetrationLength(probeCell),
        inventory[TwoFluidSluggingSolver.OIL] + inventory[TwoFluidSluggingSolver.WATER]);
    previousOutletLiquidKg = outletLiquidKg;
    previousOutletGasKg = outletGasKg;
    hasPreviousOutletMass = true;
  }

  /**
   * Length-weighted mean liquid holdup of a run of cells.
   *
   * @param holdup liquid holdup of every cell
   * @param from first cell of the run
   * @param to cell after the last cell of the run
   * @return mean liquid holdup, or NaN for an empty run
   */
  private double meanHoldup(double[] holdup, int from, int to) {
    double length = 0.0;
    double sum = 0.0;
    for (int i = from; i < to; i++) {
      length += cellLengthsM[i];
      sum += holdup[i] * cellLengthsM[i];
    }
    return length > 0.0 ? sum / length : Double.NaN;
  }

  /**
   * Append one sample of measured or externally calculated data.
   *
   * <p>
   * A quantity that was not measured may be given as NaN; {@link SluggingCycleAnalysis} then reports the statistics
   * that depend on it as NaN.
   * </p>
   *
   * @param timeSeconds time in s; not earlier than the last sample
   * @param inletPressurePa inlet pressure in Pa
   * @param riserBasePressurePa riser-base pressure in Pa
   * @param outletLiquidRateKgPerS liquid mass rate leaving the outlet in kg/s
   * @param outletGasRateKgPerS gas mass rate leaving the outlet in kg/s
   * @param riserGasRateKgPerS gas mass rate entering the riser base in kg/s
   * @param riserLiquidHoldup mean liquid holdup of the riser
   * @param upstreamLiquidHoldup mean liquid holdup of the pipe upstream of the riser
   * @param liquidPenetrationM length of liquid-filled pipe upstream of the riser base in m
   * @param liquidInventoryKg liquid mass in the pipe in kg
   * @throws IllegalArgumentException if the time is NaN or earlier than the last sample
   */
  public void add(double timeSeconds, double inletPressurePa, double riserBasePressurePa, double outletLiquidRateKgPerS,
      double outletGasRateKgPerS, double riserGasRateKgPerS, double riserLiquidHoldup, double upstreamLiquidHoldup,
      double liquidPenetrationM, double liquidInventoryKg) {
    if (Double.isNaN(timeSeconds) || size > 0 && timeSeconds < data[TIME][size - 1]) {
      throw new IllegalArgumentException("sample times must not decrease");
    }
    if (size == data[TIME].length) {
      for (int column = 0; column < COLUMNS; column++) {
        data[column] = Arrays.copyOf(data[column], 2 * size);
      }
    }
    data[TIME][size] = timeSeconds;
    data[INLET_PRESSURE][size] = inletPressurePa;
    data[RISER_BASE_PRESSURE][size] = riserBasePressurePa;
    data[OUTLET_LIQUID_RATE][size] = outletLiquidRateKgPerS;
    data[OUTLET_GAS_RATE][size] = outletGasRateKgPerS;
    data[RISER_GAS_RATE][size] = riserGasRateKgPerS;
    data[RISER_HOLDUP][size] = riserLiquidHoldup;
    data[UPSTREAM_HOLDUP][size] = upstreamLiquidHoldup;
    data[PENETRATION][size] = liquidPenetrationM;
    data[LIQUID_INVENTORY][size] = liquidInventoryKg;
    size++;
    hasPreviousOutletMass = false;
  }

  /**
   * Copy one stored quantity.
   *
   * @param column column index
   * @return copy of the samples of that quantity
   */
  private double[] column(int column) {
    return Arrays.copyOf(data[column], size);
  }

  /** @return number of samples */
  public int size() {
    return size;
  }

  /**
   * Cell whose pressure is recorded as the riser-base pressure.
   *
   * @return riser base cell, the lowest cell of a pipe without a riser, or -1 for a series without a geometry
   */
  public int getProbeCell() {
    return probeCell;
  }

  /** @return true if the series was created for a pipe that ends in a riser */
  public boolean hasRiser() {
    return hasRiser;
  }

  /** @return sample times in s */
  public double[] getTimeSeconds() {
    return column(TIME);
  }

  /** @return pressure of the inlet cell in Pa */
  public double[] getInletPressurePa() {
    return column(INLET_PRESSURE);
  }

  /** @return pressure of the riser-base cell in Pa */
  public double[] getRiserBasePressurePa() {
    return column(RISER_BASE_PRESSURE);
  }

  /** @return oil plus water mass rate leaving the outlet in kg/s */
  public double[] getOutletLiquidMassRateKgPerS() {
    return column(OUTLET_LIQUID_RATE);
  }

  /** @return gas mass rate leaving the outlet in kg/s; negative when gas returns from the separator */
  public double[] getOutletGasMassRateKgPerS() {
    return column(OUTLET_GAS_RATE);
  }

  /** @return gas mass rate entering the riser base in kg/s */
  public double[] getRiserGasMassRateKgPerS() {
    return column(RISER_GAS_RATE);
  }

  /** @return mean liquid holdup of the riser cells */
  public double[] getRiserLiquidHoldup() {
    return column(RISER_HOLDUP);
  }

  /** @return mean liquid holdup of the cells upstream of the riser; NaN when there are none */
  public double[] getUpstreamLiquidHoldup() {
    return column(UPSTREAM_HOLDUP);
  }

  /** @return length of liquid-filled pipe directly upstream of the riser base in m */
  public double[] getLiquidPenetrationLengthM() {
    return column(PENETRATION);
  }

  /** @return oil plus water mass in the pipe in kg */
  public double[] getLiquidInventoryKg() {
    return column(LIQUID_INVENTORY);
  }

  /**
   * Write the series as comma-separated text with a header line.
   *
   * @return one line per sample, with the columns time_s, inlet_pressure_Pa, riser_base_pressure_Pa,
   * outlet_liquid_rate_kg_s, outlet_gas_rate_kg_s, riser_gas_rate_kg_s, riser_liquid_holdup, upstream_liquid_holdup,
   * liquid_penetration_m and liquid_inventory_kg
   */
  public String toCsv() {
    StringBuilder text = new StringBuilder(64 * (size + 1));
    text.append("time_s,inlet_pressure_Pa,riser_base_pressure_Pa,outlet_liquid_rate_kg_s,outlet_gas_rate_kg_s,")
        .append("riser_gas_rate_kg_s,riser_liquid_holdup,upstream_liquid_holdup,liquid_penetration_m,")
        .append("liquid_inventory_kg\n");
    for (int i = 0; i < size; i++) {
      text.append(String.format(Locale.ROOT, "%.4f,%.1f,%.1f,%.6g,%.6g,%.6g,%.5f,%.5f,%.4f,%.6g\n", data[TIME][i],
          data[INLET_PRESSURE][i], data[RISER_BASE_PRESSURE][i], data[OUTLET_LIQUID_RATE][i], data[OUTLET_GAS_RATE][i],
          data[RISER_GAS_RATE][i], data[RISER_HOLDUP][i], data[UPSTREAM_HOLDUP][i], data[PENETRATION][i],
          data[LIQUID_INVENTORY][i]));
    }
    return text.toString();
  }
}

package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Slugging study of one pipeline-riser system: a transient simulation, its cycle analysis, and parameter sweeps.
 *
 * <p>
 * The study wraps {@link TwoFluidSluggingSolver}. Describe the pipe with a {@link SluggingPipeGeometry} and the fluids
 * with a {@link SluggingFluidProperties}, set the boundary conditions, and call {@link #run()}. The result holds the
 * {@link SluggingTimeSeries}, the {@link SluggingCycleAnalysis.Result} with the flow type, period, pressure amplitude
 * and surge volume, the numerical quality of the run, and the published screening criteria of
 * {@link SevereSluggingCriteria} evaluated with the simulated pipeline holdup.
 * </p>
 *
 * <pre>
 * SluggingPipeGeometry pipe = SluggingPipeGeometry.flowlineRiser(19.81, -3.0, 14.94, 0.0762, 0.5);
 * SevereSluggingStudy study = new SevereSluggingStudy(pipe, ConstantSluggingFluid.airAndLiquid(298.15, 856.0, 0.02));
 * study.setInletSuperficialVelocities(1.0, 0.5, 0.0, 1.204);
 * study.setOutletPressure(101325.0);
 * study.setUpstreamGasVolume(0.0784);
 * SevereSluggingStudy.Result result = study.run();
 * SluggingType type = result.getAnalysis().getType();
 * double period = result.getAnalysis().getPeriodSeconds();
 * </pre>
 *
 * <p>
 * The sweeps answer the usual mitigation questions: how much topside choking ({@link #runChokeSweep(double[])}) or
 * riser-base gas lift ({@link #runGasLiftSweep(double[])}) removes the cycle, how sensitive the cycle is to the
 * compressible gas volume upstream ({@link #runUpstreamVolumeSweep(double[])}), and where the unstable region lies in
 * the plane of gas and liquid rate ({@link #runFlowMap(double[], double[], double)}). Every sweep point is an
 * independent simulation that starts from the same initial state, and no sweep changes the settings of the study.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SevereSluggingStudy implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final Logger logger = LogManager.getLogger(SevereSluggingStudy.class);

  /** Default simulated time in s. */
  public static final double DEFAULT_SIMULATION_TIME = 600.0;
  /** Default settling time as a fraction of the simulated time. */
  public static final double DEFAULT_SETTLING_FRACTION = 0.4;
  /** Default time between samples in s. */
  public static final double DEFAULT_SAMPLE_INTERVAL = 0.5;
  /** Default liquid holdup of every cell at the start. */
  public static final double DEFAULT_INITIAL_LIQUID_HOLDUP = 0.3;
  /** Smallest number of samples the settled window must hold. */
  private static final int MINIMUM_SETTLED_SAMPLES = 3;

  private final SluggingPipeGeometry geometry;
  private final SluggingFluidProperties fluid;
  private double gasRateKgPerS;
  private double oilRateKgPerS;
  private double waterRateKgPerS;
  private double outletPressurePa = SevereSluggingCriteria.STANDARD_PRESSURE_PA;
  private double upstreamGasVolumeM3;
  private double chokeLossCoefficient;
  private double gasLiftPositionM = Double.NaN;
  private double gasLiftRateKgPerS;
  private double simulationTimeSeconds = DEFAULT_SIMULATION_TIME;
  private double settlingTimeSeconds = Double.NaN;
  private double sampleIntervalSeconds = DEFAULT_SAMPLE_INTERVAL;
  private double initialLiquidHoldup = DEFAULT_INITIAL_LIQUID_HOLDUP;
  private double maximumTimeStepSeconds = Double.NaN;
  private double gasCapVoidFraction = SevereSluggingCriteria.DEFAULT_GAS_CAP_VOID_FRACTION;

  /**
   * Create a study of one pipe and one fluid.
   *
   * @param geometry pipe mesh
   * @param fluid isothermal phase properties
   * @throws IllegalArgumentException if an argument is null
   */
  public SevereSluggingStudy(SluggingPipeGeometry geometry, SluggingFluidProperties fluid) {
    if (geometry == null || fluid == null) {
      throw new IllegalArgumentException("geometry and fluid are required");
    }
    this.geometry = geometry;
    this.fluid = fluid;
  }

  // ------------------------------------------------------------------ configuration

  /**
   * Set the mass rates fed at the inlet.
   *
   * @param gasKgPerS gas mass rate in kg/s
   * @param oilKgPerS oil mass rate in kg/s
   * @param waterKgPerS water mass rate in kg/s
   * @throws IllegalArgumentException if a rate is negative or not finite
   */
  public void setInletMassFlowRates(double gasKgPerS, double oilKgPerS, double waterKgPerS) {
    requireNonNegative(gasKgPerS, "gas rate");
    requireNonNegative(oilKgPerS, "oil rate");
    requireNonNegative(waterKgPerS, "water rate");
    this.gasRateKgPerS = gasKgPerS;
    this.oilRateKgPerS = oilKgPerS;
    this.waterRateKgPerS = waterKgPerS;
  }

  /**
   * Set the inlet rates from superficial velocities, as laboratory data are usually reported.
   *
   * <p>
   * Each mass rate is the superficial velocity times the pipe area times a density: the given standard density for the
   * gas, and the oil and water densities of the fluid at one atmosphere for the liquids.
   * </p>
   *
   * @param gasStandardMPerS gas superficial velocity at standard conditions in m/s
   * @param liquidMPerS liquid (oil plus water) superficial velocity in m/s
   * @param waterCutFraction water volume fraction of the liquid, from zero to one
   * @param standardGasDensityKgM3 gas density at standard conditions in kg/m3
   * @throws IllegalArgumentException if a velocity is negative, the water cut is outside zero to one, or the density is
   * not positive
   */
  public void setInletSuperficialVelocities(double gasStandardMPerS, double liquidMPerS, double waterCutFraction,
      double standardGasDensityKgM3) {
    requireNonNegative(gasStandardMPerS, "gas superficial velocity");
    requireNonNegative(liquidMPerS, "liquid superficial velocity");
    if (!(waterCutFraction >= 0.0 && waterCutFraction <= 1.0)) {
      throw new IllegalArgumentException("water cut must be between zero and one");
    }
    requirePositive(standardGasDensityKgM3, "standard gas density");
    double area = geometry.getArea();
    double standard = SevereSluggingCriteria.STANDARD_PRESSURE_PA;
    setInletMassFlowRates(gasStandardMPerS * area * standardGasDensityKgM3,
        liquidMPerS * (1.0 - waterCutFraction) * area * fluid.oilDensity(standard),
        liquidMPerS * waterCutFraction * area * fluid.waterDensity(standard));
  }

  /**
   * Set the pressure downstream of the outlet, normally the separator pressure.
   *
   * @param pressurePa absolute pressure in Pa
   * @throws IllegalArgumentException if the pressure is not positive and finite
   */
  public void setOutletPressure(double pressurePa) {
    requirePositive(pressurePa, "outlet pressure");
    this.outletPressurePa = pressurePa;
  }

  /**
   * Set the gas volume upstream of the inlet.
   *
   * <p>
   * The volume stands for the compressible gas of an upstream flowline or well, or the buffer tank of a laboratory rig.
   * It is the main parameter that sets the cycle period.
   * </p>
   *
   * @param volumeM3 gas volume in m3; zero for none
   * @throws IllegalArgumentException if the volume is negative or not finite
   */
  public void setUpstreamGasVolume(double volumeM3) {
    requireNonNegative(volumeM3, "upstream gas volume");
    this.upstreamGasVolumeM3 = volumeM3;
  }

  /**
   * Set the loss coefficient of a choke at the outlet.
   *
   * <p>
   * The choke pressure drop is {@code zeta * rho_m * j * |j| / 2} with {@code rho_m} the mixture density and {@code j}
   * the mixture velocity in the pipe. See {@link #chokeLossCoefficientFromJansen(double, double)} for the coefficient
   * used by Jansen et al. (1996).
   * </p>
   *
   * @param lossCoefficient dimensionless loss coefficient based on the pipe area; zero for no choke
   * @throws IllegalArgumentException if the coefficient is negative or not finite
   */
  public void setOutletChokeLossCoefficient(double lossCoefficient) {
    requireNonNegative(lossCoefficient, "choke loss coefficient");
    this.chokeLossCoefficient = lossCoefficient;
  }

  /**
   * Inject lift gas at a position along the pipe.
   *
   * @param positionAlongPipeM distance from the inlet in m of the injection point, which is mapped to the cell that
   * contains it; NaN selects the riser base
   * @param gasKgPerS lift-gas mass rate in kg/s; zero for no gas lift
   * @throws IllegalArgumentException if the position is outside the pipe or the rate is negative or not finite
   */
  public void setGasLift(double positionAlongPipeM, double gasKgPerS) {
    if (!Double.isNaN(positionAlongPipeM)
        && !(positionAlongPipeM >= 0.0 && positionAlongPipeM <= geometry.getTotalLength() * (1.0 + 1.0e-12))) {
      throw new IllegalArgumentException("gas-lift position must be between zero and the pipe length, or NaN");
    }
    requireNonNegative(gasKgPerS, "gas-lift rate");
    this.gasLiftPositionM = positionAlongPipeM;
    this.gasLiftRateKgPerS = gasKgPerS;
  }

  /**
   * Set the simulated time.
   *
   * @param seconds simulated time in s; the default is 600 s
   * @throws IllegalArgumentException if the time is not positive and finite
   */
  public void setSimulationTime(double seconds) {
    requirePositive(seconds, "simulation time");
    this.simulationTimeSeconds = seconds;
  }

  /**
   * Set the time after which the samples are used for the cycle analysis.
   *
   * @param seconds settling time in s; the default is 40 % of the simulated time
   * @throws IllegalArgumentException if the time is negative or not finite
   */
  public void setSettlingTime(double seconds) {
    requireNonNegative(seconds, "settling time");
    this.settlingTimeSeconds = seconds;
  }

  /**
   * Set the time between samples of the time series.
   *
   * @param seconds sample interval in s; the default is 0.5 s
   * @throws IllegalArgumentException if the interval is not positive and finite
   */
  public void setSampleInterval(double seconds) {
    requirePositive(seconds, "sample interval");
    this.sampleIntervalSeconds = seconds;
  }

  /**
   * Set the liquid holdup of every cell at the start of the simulation.
   *
   * @param fraction liquid volume fraction, from zero to one; the default is 0.3
   * @throws IllegalArgumentException if the fraction is outside zero to one
   */
  public void setInitialLiquidHoldup(double fraction) {
    if (!(fraction >= 0.0 && fraction <= 1.0)) {
      throw new IllegalArgumentException("initial liquid holdup must be between zero and one");
    }
    this.initialLiquidHoldup = fraction;
  }

  /**
   * Set the largest time step of the solver.
   *
   * @param seconds largest time step in s; the default of the solver is the shortest cell length divided by 10 m/s
   * @throws IllegalArgumentException if the step is not positive and finite
   */
  public void setMaximumTimeStep(double seconds) {
    requirePositive(seconds, "maximum time step");
    this.maximumTimeStepSeconds = seconds;
  }

  /**
   * Set the void fraction of the gas cap used in the screening criteria of the result.
   *
   * @param fraction void fraction of the gas cap that penetrates the riser, above zero and at most one; the default is
   * {@link SevereSluggingCriteria#DEFAULT_GAS_CAP_VOID_FRACTION}
   * @throws IllegalArgumentException if the fraction is not above zero and at most one
   */
  public void setGasCapVoidFraction(double fraction) {
    if (!(fraction > 0.0 && fraction <= 1.0)) {
      throw new IllegalArgumentException("gas cap void fraction must be above zero and at most one");
    }
    this.gasCapVoidFraction = fraction;
  }

  /**
   * Loss coefficient of this study's choke model for a choke coefficient of Jansen et al. (1996).
   *
   * <p>
   * Jansen, Shoham and Taitel (1996), Int. J. Multiphase Flow 22, 1055-1072, write the choke pressure drop as
   * {@code dp = C * U_LS^2} with the liquid superficial velocity. The solver writes it as
   * {@code dp = zeta * rho_m * j^2 / 2}. The two agree for liquid flowing alone, where {@code j = U_LS} and
   * {@code rho_m = rho_L}, when {@code zeta = 2 C / rho_L}.
   * </p>
   *
   * @param chokeCoefficientPaS2PerM2 Jansen choke coefficient C in Pa s2/m2
   * @param liquidDensityKgM3 liquid density in kg/m3
   * @return dimensionless loss coefficient for {@link #setOutletChokeLossCoefficient(double)}
   * @throws IllegalArgumentException if the coefficient is negative or the density is not positive
   */
  public static double chokeLossCoefficientFromJansen(double chokeCoefficientPaS2PerM2, double liquidDensityKgM3) {
    requireNonNegative(chokeCoefficientPaS2PerM2, "choke coefficient");
    requirePositive(liquidDensityKgM3, "liquid density");
    return 2.0 * chokeCoefficientPaS2PerM2 / liquidDensityKgM3;
  }

  /** @return pipe mesh */
  public SluggingPipeGeometry getGeometry() {
    return geometry;
  }

  /** @return phase properties */
  public SluggingFluidProperties getFluid() {
    return fluid;
  }

  /** @return gas, oil and water mass rate fed at the inlet in kg/s */
  public double[] getInletMassFlowRates() {
    return new double[] {gasRateKgPerS, oilRateKgPerS, waterRateKgPerS};
  }

  /** @return time in s after which the samples are used for the cycle analysis */
  public double getSettlingTime() {
    return Double.isNaN(settlingTimeSeconds) ? DEFAULT_SETTLING_FRACTION * simulationTimeSeconds : settlingTimeSeconds;
  }

  /**
   * Cell that receives the lift gas.
   *
   * @return cell index; the riser base, or the lowest cell of a pipe without a riser, when no position was given
   */
  public int getGasLiftCell() {
    if (Double.isNaN(gasLiftPositionM)) {
      return new SluggingTimeSeries(geometry).getProbeCell();
    }
    double end = 0.0;
    int cells = geometry.getNumberOfCells();
    double tolerance = 1.0e-9 * geometry.getTotalLength();
    for (int i = 0; i < cells; i++) {
      end += geometry.getCellLength(i);
      // a position on a cell face belongs to the downstream cell
      if (gasLiftPositionM < end - tolerance) {
        return i;
      }
    }
    return cells - 1;
  }

  // ------------------------------------------------------------------ simulation

  /**
   * Run the simulation and analyse its settled part.
   *
   * @return time series, cycle analysis, numerical quality and screening criteria
   * @throws IllegalStateException if the settled window would hold fewer than three samples, or the time step of the
   * solver collapses
   */
  public Result run() {
    double settling = getSettlingTime();
    if ((simulationTimeSeconds - settling) / sampleIntervalSeconds < MINIMUM_SETTLED_SAMPLES) {
      throw new IllegalStateException("the settled window from " + settling + " s to " + simulationTimeSeconds
          + " s holds fewer than " + MINIMUM_SETTLED_SAMPLES + " samples of " + sampleIntervalSeconds
          + " s; lengthen the simulation or shorten the settling time or the sample interval");
    }
    TwoFluidSluggingSolver solver = new TwoFluidSluggingSolver(geometry, fluid);
    solver.setInletMassFlowRates(gasRateKgPerS, oilRateKgPerS, waterRateKgPerS);
    solver.setOutletPressure(outletPressurePa);
    solver.setUpstreamGasVolume(upstreamGasVolumeM3);
    solver.setOutletChokeLossCoefficient(chokeLossCoefficient);
    int liftCell = gasLiftRateKgPerS > 0.0 ? getGasLiftCell() : -1;
    solver.setGasLift(liftCell, gasLiftRateKgPerS);
    if (!Double.isNaN(maximumTimeStepSeconds)) {
      solver.setMaximumTimeStep(maximumTimeStepSeconds);
    }
    double oilVolumeRate = oilRateKgPerS / fluid.oilDensity(outletPressurePa);
    double waterVolumeRate = waterRateKgPerS / fluid.waterDensity(outletPressurePa);
    double liquidVolumeRate = oilVolumeRate + waterVolumeRate;
    double waterFraction = liquidVolumeRate > 0.0 ? waterVolumeRate / liquidVolumeRate : 0.0;
    solver.initializeUniform(initialLiquidHoldup, waterFraction);

    SluggingTimeSeries series = new SluggingTimeSeries(geometry);
    long samples = Math.max(1L, Math.round(simulationTimeSeconds / sampleIntervalSeconds));
    for (long k = 1; k <= samples; k++) {
      double target = k == samples ? simulationTimeSeconds : k * sampleIntervalSeconds;
      solver.advance(Math.max(0.0, target - solver.getTime()));
      series.record(solver);
    }

    double liquidDensity = liquidVolumeRate > 0.0 ? (oilRateKgPerS + waterRateKgPerS) / liquidVolumeRate
        : fluid.oilDensity(outletPressurePa);
    double head = liquidDensity * SlugFlowClosures.GRAVITY * referenceHeight(series.getProbeCell());
    Result result = new Result();
    result.analysis = SluggingCycleAnalysis.analyze(series, settling, head, gasRateKgPerS, liquidDensity);
    result.timeSeries = series;
    result.acceptedSteps = solver.getAcceptedSteps();
    result.rejectedSteps = solver.getRejectedSteps();
    result.maximumVolumeError = solver.getMaximumVolumeError();
    result.clippedMassKg = solver.getClippedMassKg();
    result.massBalanceResidualsKg = solver.getMassBalanceResidualsKg();
    result.riserLiquidHeadPa = head;
    result.liquidDensityKgM3 = liquidDensity;
    result.simulatedTimeSeconds = solver.getTime();
    result.finalPressureProfilePa = solver.getPressureProfile();
    result.finalLiquidHoldupProfile = solver.getLiquidHoldupProfile();
    result.inletRatesKgPerS = getInletMassFlowRates();
    result.outletPressurePa = outletPressurePa;
    result.upstreamGasVolumeM3 = upstreamGasVolumeM3;
    result.chokeLossCoefficient = chokeLossCoefficient;
    result.gasLiftRateKgPerS = gasLiftRateKgPerS;
    result.gasLiftCell = liftCell;
    result.numberOfCells = geometry.getNumberOfCells();
    fillScreening(result, series, settling, liquidVolumeRate, liquidDensity);
    if (result.analysis.getType() != SluggingType.STABLE && !result.analysis.isCycleConfirmed()) {
      logger.warn("flow type {} rests on {} completed cycle(s) in {} s; lengthen the simulation to confirm it",
          result.analysis.getType(), result.analysis.getCompletedCycles(), result.analysis.getSettledDurationSeconds());
    }
    logger.debug("slugging study: type {}, period {} s, amplitude {} Pa, {} steps, {} rejected",
        result.analysis.getType(), result.analysis.getPeriodSeconds(), result.analysis.getPressureAmplitudePa(),
        result.acceptedSteps, result.rejectedSteps);
    return result;
  }

  /**
   * Height that scales the pressure amplitude: the rise from the probe cell to the highest point downstream of it.
   *
   * @param probeCell riser base cell, or the lowest cell of a pipe without a riser
   * @return riser height in m; at least one pipe diameter, so a level pipe still has a scale
   */
  private double referenceHeight(int probeCell) {
    double lowest = Math.min(geometry.getFaceElevation(probeCell), geometry.getFaceElevation(probeCell + 1));
    double highest = lowest;
    for (int face = probeCell + 1; face <= geometry.getNumberOfCells(); face++) {
      highest = Math.max(highest, geometry.getFaceElevation(face));
    }
    return Math.max(highest - lowest, geometry.getDiameter());
  }

  /**
   * Evaluate the published screening criteria with the simulated pipeline holdup and store them in the result.
   *
   * <p>
   * The criteria need a pipeline upstream of a riser and both gas and liquid feed; otherwise they are left as NaN.
   * </p>
   *
   * @param result result to fill in
   * @param series recorded time series
   * @param settling time in s from which the samples are used
   * @param liquidVolumeRate liquid volume rate at the outlet pressure in m3/s
   * @param liquidDensity liquid density in kg/m3
   */
  private void fillScreening(Result result, SluggingTimeSeries series, double settling, double liquidVolumeRate,
      double liquidDensity) {
    result.liquidSuperficialVelocityMPerS = liquidVolumeRate / geometry.getArea();
    result.gasSuperficialVelocityStandardMPerS = gasRateKgPerS
        / (fluid.gasDensity(SevereSluggingCriteria.STANDARD_PRESSURE_PA) * geometry.getArea());
    result.meanPipelineGasHoldup = Double.NaN;
    result.boeCriticalLiquidVelocityMPerS = Double.NaN;
    result.potsNumber = Double.NaN;
    result.potsPeriodEstimateSeconds = Double.NaN;
    result.screeningRiserLiquidHoldup = Double.NaN;
    result.stableSeparatorPressurePa = Double.NaN;
    int base = series.getProbeCell();
    if (!series.hasRiser() || base < 1) {
      return;
    }
    double[] time = series.getTimeSeconds();
    double[] upstreamHoldup = series.getUpstreamLiquidHoldup();
    double sum = 0.0;
    int count = 0;
    for (int i = 0; i < time.length; i++) {
      if (time[i] >= settling) {
        sum += 1.0 - upstreamHoldup[i];
        count++;
      }
    }
    double gasHoldup = count > 0 ? sum / count : Double.NaN;
    result.meanPipelineGasHoldup = gasHoldup;
    if (!(gasHoldup > 0.0) || !(liquidVolumeRate > 0.0) || !(gasRateKgPerS > 0.0)) {
      return;
    }
    double area = geometry.getArea();
    double pipelineLength = 0.0;
    for (int i = 0; i < base; i++) {
      pipelineLength += geometry.getCellLength(i);
    }
    double bufferLength = upstreamGasVolumeM3 / area;
    double riserHeight = geometry.getRiserHeight();
    double pipelinePressure = result.analysis.getRiserBasePressureMeanPa();
    double gasVelocity = gasRateKgPerS / (fluid.gasDensity(pipelinePressure) * area);
    double liquidVelocity = result.liquidSuperficialVelocityMPerS;
    result.boeCriticalLiquidVelocityMPerS = SevereSluggingCriteria.boeCriticalLiquidSuperficialVelocity(
        pipelinePressure, liquidDensity, gasHoldup, pipelineLength, bufferLength, gasVelocity);
    result.potsNumber = result.boeCriticalLiquidVelocityMPerS / liquidVelocity;
    result.potsPeriodEstimateSeconds = result.potsNumber > 0.0
        ? SevereSluggingCriteria.potsCyclePeriodEstimate(riserHeight, liquidVelocity, result.potsNumber)
        : Double.NaN;
    double standard = SevereSluggingCriteria.STANDARD_PRESSURE_PA;
    double totalGasStandard = (gasRateKgPerS + gasLiftRateKgPerS) / (fluid.gasDensity(standard) * area);
    result.screeningRiserLiquidHoldup = SevereSluggingCriteria.taitelRiserLiquidHoldup(totalGasStandard, liquidVelocity,
        outletPressurePa, standard, liquidDensity, riserHeight, geometry.getDiameter());
    result.stableSeparatorPressurePa = standard * SevereSluggingCriteria.jansenChokeStableSeparatorPressureRatio(
        liquidDensity, gasHoldup, pipelineLength, bufferLength, gasCapVoidFraction, riserHeight,
        result.screeningRiserLiquidHoldup, 0.5 * chokeLossCoefficient * liquidDensity, liquidVelocity, standard);
  }

  /**
   * Copy the settings of this study.
   *
   * @return independent study with the same pipe, fluid and settings
   */
  private SevereSluggingStudy copy() {
    SevereSluggingStudy other = new SevereSluggingStudy(geometry, fluid);
    other.gasRateKgPerS = gasRateKgPerS;
    other.oilRateKgPerS = oilRateKgPerS;
    other.waterRateKgPerS = waterRateKgPerS;
    other.outletPressurePa = outletPressurePa;
    other.upstreamGasVolumeM3 = upstreamGasVolumeM3;
    other.chokeLossCoefficient = chokeLossCoefficient;
    other.gasLiftPositionM = gasLiftPositionM;
    other.gasLiftRateKgPerS = gasLiftRateKgPerS;
    other.simulationTimeSeconds = simulationTimeSeconds;
    other.settlingTimeSeconds = settlingTimeSeconds;
    other.sampleIntervalSeconds = sampleIntervalSeconds;
    other.initialLiquidHoldup = initialLiquidHoldup;
    other.maximumTimeStepSeconds = maximumTimeStepSeconds;
    other.gasCapVoidFraction = gasCapVoidFraction;
    return other;
  }

  // ------------------------------------------------------------------ sweeps

  /**
   * Run the study for a series of outlet choke loss coefficients.
   *
   * @param lossCoefficients dimensionless loss coefficients, each zero or larger
   * @return one point per coefficient, in the given order
   * @throws IllegalArgumentException if the array is null or a coefficient is negative or not finite
   */
  public List<SweepPoint> runChokeSweep(double[] lossCoefficients) {
    requireValues(lossCoefficients, "choke loss coefficients");
    List<SweepPoint> points = new ArrayList<SweepPoint>(lossCoefficients.length);
    for (double coefficient : lossCoefficients) {
      SevereSluggingStudy study = copy();
      study.setOutletChokeLossCoefficient(coefficient);
      points.add(study.runPoint("outletChokeLossCoefficient", coefficient));
    }
    return points;
  }

  /**
   * Run the study for a series of gas-lift rates.
   *
   * <p>
   * The gas is injected at the position given to {@link #setGasLift(double, double)}, or at the riser base when none
   * was given.
   * </p>
   *
   * @param gasLiftRatesKgPerS lift-gas mass rates in kg/s, each zero or larger
   * @return one point per rate, in the given order
   * @throws IllegalArgumentException if the array is null or a rate is negative or not finite
   */
  public List<SweepPoint> runGasLiftSweep(double[] gasLiftRatesKgPerS) {
    requireValues(gasLiftRatesKgPerS, "gas-lift rates");
    List<SweepPoint> points = new ArrayList<SweepPoint>(gasLiftRatesKgPerS.length);
    for (double rate : gasLiftRatesKgPerS) {
      SevereSluggingStudy study = copy();
      study.setGasLift(gasLiftPositionM, rate);
      points.add(study.runPoint("gasLiftRateKgPerS", rate));
    }
    return points;
  }

  /**
   * Run the study for a series of upstream gas volumes.
   *
   * @param volumesM3 gas volumes upstream of the inlet in m3, each zero or larger
   * @return one point per volume, in the given order
   * @throws IllegalArgumentException if the array is null or a volume is negative or not finite
   */
  public List<SweepPoint> runUpstreamVolumeSweep(double[] volumesM3) {
    requireValues(volumesM3, "upstream gas volumes");
    List<SweepPoint> points = new ArrayList<SweepPoint>(volumesM3.length);
    for (double volume : volumesM3) {
      SevereSluggingStudy study = copy();
      study.setUpstreamGasVolume(volume);
      points.add(study.runPoint("upstreamGasVolumeM3", volume));
    }
    return points;
  }

  /**
   * Run the study for every combination of a set of gas rates and a set of liquid rates.
   *
   * @param gasMassRatesKgPerS inlet gas mass rates in kg/s
   * @param liquidMassRatesKgPerS inlet liquid (oil plus water) mass rates in kg/s
   * @param waterCutMassFraction water mass fraction of the liquid, from zero to one
   * @return one point per combination; the gas rate is the outer loop and the liquid rate the inner loop
   * @throws IllegalArgumentException if an array is null, a rate is negative or not finite, or the water cut is outside
   * zero to one
   */
  public List<FlowMapPoint> runFlowMap(double[] gasMassRatesKgPerS, double[] liquidMassRatesKgPerS,
      double waterCutMassFraction) {
    requireValues(gasMassRatesKgPerS, "gas mass rates");
    requireValues(liquidMassRatesKgPerS, "liquid mass rates");
    if (!(waterCutMassFraction >= 0.0 && waterCutMassFraction <= 1.0)) {
      throw new IllegalArgumentException("water cut must be between zero and one");
    }
    List<FlowMapPoint> points = new ArrayList<FlowMapPoint>(gasMassRatesKgPerS.length * liquidMassRatesKgPerS.length);
    for (double gas : gasMassRatesKgPerS) {
      for (double liquid : liquidMassRatesKgPerS) {
        SevereSluggingStudy study = copy();
        study.setInletMassFlowRates(gas, liquid * (1.0 - waterCutMassFraction), liquid * waterCutMassFraction);
        SweepPoint point = study.runPoint("gasMassRateKgPerS", gas);
        points.add(new FlowMapPoint(gas, liquid, point.getAnalysis(), point.getFailureMessage()));
      }
    }
    return points;
  }

  /**
   * Run this study as one point of a sweep, recording a failure instead of stopping the sweep.
   *
   * @param parameterName name of the swept parameter
   * @param value value of the swept parameter
   * @return point with the cycle analysis, or with the failure message when the simulation could not be completed
   */
  private SweepPoint runPoint(String parameterName, double value) {
    try {
      return new SweepPoint(parameterName, value, run().getAnalysis(), null);
    } catch (IllegalStateException | IllegalArgumentException ex) {
      logger.warn("sweep point {} = {} failed: {}", parameterName, value, ex.getMessage());
      return new SweepPoint(parameterName, value, null, String.valueOf(ex.getMessage()));
    }
  }

  /**
   * Write the points of a sweep as a JSON array.
   *
   * @param points points of a sweep
   * @return pretty-printed JSON array with one object per point
   * @throws IllegalArgumentException if the list is null
   */
  public static String sweepToJson(List<SweepPoint> points) {
    if (points == null) {
      throw new IllegalArgumentException("points are required");
    }
    JsonArray array = new JsonArray();
    for (SweepPoint point : points) {
      array.add(point.toJsonObject());
    }
    return new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(array);
  }

  /**
   * Write the points of a flow map as a JSON array.
   *
   * @param points points of a flow map
   * @return pretty-printed JSON array with one object per point
   * @throws IllegalArgumentException if the list is null
   */
  public static String flowMapToJson(List<FlowMapPoint> points) {
    if (points == null) {
      throw new IllegalArgumentException("points are required");
    }
    JsonArray array = new JsonArray();
    for (FlowMapPoint point : points) {
      array.add(point.toJsonObject());
    }
    return new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(array);
  }

  // ------------------------------------------------------------------ argument checks

  /**
   * Reject a missing array or one with a negative or non-finite value.
   *
   * @param values values to check
   * @param name quantity name for the message
   * @throws IllegalArgumentException if the array is null or a value is negative or not finite
   */
  private static void requireValues(double[] values, String name) {
    if (values == null) {
      throw new IllegalArgumentException(name + " are required");
    }
    for (double value : values) {
      requireNonNegative(value, name);
    }
  }

  /**
   * Reject a value that is negative or not finite.
   *
   * @param value value to check
   * @param name quantity name for the message
   * @throws IllegalArgumentException if the value is negative or not finite
   */
  private static void requireNonNegative(double value, String name) {
    if (!(value >= 0.0) || Double.isInfinite(value)) {
      throw new IllegalArgumentException(name + " must be non-negative and finite");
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

  // ------------------------------------------------------------------ results

  /**
   * Result of one simulation of a {@link SevereSluggingStudy}.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1L;

    private SluggingCycleAnalysis.Result analysis;
    private SluggingTimeSeries timeSeries;
    private long acceptedSteps;
    private long rejectedSteps;
    private double maximumVolumeError;
    private double clippedMassKg;
    private double[] massBalanceResidualsKg;
    private double riserLiquidHeadPa;
    private double liquidDensityKgM3;
    private double simulatedTimeSeconds;
    private double[] finalPressureProfilePa;
    private double[] finalLiquidHoldupProfile;
    private double[] inletRatesKgPerS;
    private double outletPressurePa;
    private double upstreamGasVolumeM3;
    private double chokeLossCoefficient;
    private double gasLiftRateKgPerS;
    private int gasLiftCell;
    private int numberOfCells;
    private double liquidSuperficialVelocityMPerS;
    private double gasSuperficialVelocityStandardMPerS;
    private double meanPipelineGasHoldup;
    private double boeCriticalLiquidVelocityMPerS;
    private double potsNumber;
    private double potsPeriodEstimateSeconds;
    private double screeningRiserLiquidHoldup;
    private double stableSeparatorPressurePa;

    /** Create an empty result that {@link SevereSluggingStudy#run()} fills in. */
    private Result() {
    }

    /** @return cycle statistics and flow type of the settled part of the simulation */
    public SluggingCycleAnalysis.Result getAnalysis() {
      return analysis;
    }

    /** @return recorded time series of the whole simulation */
    public SluggingTimeSeries getTimeSeries() {
      return timeSeries;
    }

    /** @return number of accepted solver steps */
    public long getAcceptedSteps() {
      return acceptedSteps;
    }

    /** @return number of solver steps that were rejected and repeated with a shorter step */
    public long getRejectedSteps() {
      return rejectedSteps;
    }

    /** @return largest deviation of the phase volume fractions of a cell from one, over all steps */
    public double getMaximumVolumeError() {
      return maximumVolumeError;
    }

    /** @return mass added by clipping negative phase masses, in kg; zero in a sound run */
    public double getClippedMassKg() {
      return clippedMassKg;
    }

    /** @return gas, oil and water mass-balance residual of the whole simulation in kg */
    public double[] getMassBalanceResidualsKg() {
      return massBalanceResidualsKg.clone();
    }

    /** @return pressure difference in Pa of a riser full of liquid, which scales the amplitude */
    public double getRiserLiquidHeadPa() {
      return riserLiquidHeadPa;
    }

    /** @return liquid density in kg/m3 used for the riser head and the surge volume */
    public double getLiquidDensityKgM3() {
      return liquidDensityKgM3;
    }

    /** @return simulated time in s */
    public double getSimulatedTimeSeconds() {
      return simulatedTimeSeconds;
    }

    /** @return pressure of every cell at the end of the simulation in Pa */
    public double[] getFinalPressureProfilePa() {
      return finalPressureProfilePa.clone();
    }

    /** @return liquid holdup of every cell at the end of the simulation */
    public double[] getFinalLiquidHoldupProfile() {
      return finalLiquidHoldupProfile.clone();
    }

    /** @return liquid superficial velocity at the outlet pressure in m/s */
    public double getLiquidSuperficialVelocityMPerS() {
      return liquidSuperficialVelocityMPerS;
    }

    /** @return inlet gas superficial velocity at one atmosphere in m/s */
    public double getGasSuperficialVelocityStandardMPerS() {
      return gasSuperficialVelocityStandardMPerS;
    }

    /** @return simulated time-mean gas holdup of the pipe upstream of the riser; NaN without a riser */
    public double getMeanPipelineGasHoldup() {
      return meanPipelineGasHoldup;
    }

    /**
     * Boe (1981) critical liquid velocity for the simulated pipeline holdup.
     *
     * @return liquid superficial velocity in m/s at or above which severe slugging is possible; NaN when the criterion
     * does not apply
     * @see SevereSluggingCriteria#boeCriticalLiquidSuperficialVelocity(double, double, double, double, double, double)
     */
    public double getBoeCriticalLiquidVelocityMPerS() {
      return boeCriticalLiquidVelocityMPerS;
    }

    /**
     * Severe-slugging group of Pots et al. (1987) for the simulated pipeline holdup.
     *
     * @return group; severe slugging is expected below one; NaN when the criterion does not apply
     * @see SevereSluggingCriteria#potsNumber(double, double, double, double, double, double, double)
     */
    public double getPotsNumber() {
      return potsNumber;
    }

    /**
     * Cycle period estimated from the severe-slugging group.
     *
     * @return period in s; NaN when the criterion does not apply
     * @see SevereSluggingCriteria#potsCyclePeriodEstimate(double, double, double)
     */
    public double getPotsPeriodEstimateSeconds() {
      return potsPeriodEstimateSeconds;
    }

    /**
     * Riser liquid holdup in steady flow used for the stability criterion.
     *
     * @return holdup from the closure of Taitel et al. (1990) with the pipeline and lift gas; NaN when the criterion
     * does not apply
     * @see SevereSluggingCriteria#taitelRiserLiquidHoldup(double, double, double, double, double, double, double)
     */
    public double getScreeningRiserLiquidHoldup() {
      return screeningRiserLiquidHoldup;
    }

    /**
     * Smallest separator pressure for stable steady flow by the criterion of Taitel (1986), with the choke term of
     * Jansen et al. (1996) when the study has a choke.
     *
     * @return pressure in Pa; steady flow is predicted stable when the outlet pressure is above it; NaN when the
     * criterion does not apply
     * @see SevereSluggingCriteria#jansenChokeStableSeparatorPressureRatio(double, double, double, double, double,
     * double, double, double, double, double)
     */
    public double getStableSeparatorPressurePa() {
      return stableSeparatorPressurePa;
    }

    /**
     * Write the result, without the time series, as JSON.
     *
     * @return pretty-printed JSON with the members {@code inputs}, {@code analysis}, {@code numerics} and
     * {@code screening}; values that are not finite are null
     */
    public String toJson() {
      JsonObject inputs = new JsonObject();
      inputs.addProperty("gasMassRateKgPerS", inletRatesKgPerS[TwoFluidSluggingSolver.GAS]);
      inputs.addProperty("oilMassRateKgPerS", inletRatesKgPerS[TwoFluidSluggingSolver.OIL]);
      inputs.addProperty("waterMassRateKgPerS", inletRatesKgPerS[TwoFluidSluggingSolver.WATER]);
      inputs.addProperty("outletPressurePa", outletPressurePa);
      inputs.addProperty("upstreamGasVolumeM3", upstreamGasVolumeM3);
      inputs.addProperty("outletChokeLossCoefficient", chokeLossCoefficient);
      inputs.addProperty("gasLiftRateKgPerS", gasLiftRateKgPerS);
      inputs.addProperty("gasLiftCell", gasLiftCell);
      inputs.addProperty("numberOfCells", numberOfCells);
      inputs.addProperty("liquidDensityKgM3", liquidDensityKgM3);
      inputs.addProperty("riserLiquidHeadPa", riserLiquidHeadPa);
      SluggingCycleAnalysis.addNumber(inputs, "liquidSuperficialVelocityMPerS", liquidSuperficialVelocityMPerS);
      SluggingCycleAnalysis.addNumber(inputs, "gasSuperficialVelocityStandardMPerS",
          gasSuperficialVelocityStandardMPerS);

      JsonObject numerics = new JsonObject();
      numerics.addProperty("simulatedTimeSeconds", simulatedTimeSeconds);
      numerics.addProperty("samples", timeSeries.size());
      numerics.addProperty("acceptedSteps", acceptedSteps);
      numerics.addProperty("rejectedSteps", rejectedSteps);
      SluggingCycleAnalysis.addNumber(numerics, "maximumVolumeError", maximumVolumeError);
      SluggingCycleAnalysis.addNumber(numerics, "clippedMassKg", clippedMassKg);
      JsonArray residuals = new JsonArray();
      for (double residual : massBalanceResidualsKg) {
        residuals.add(residual);
      }
      numerics.add("massBalanceResidualsKg", residuals);

      JsonObject screening = new JsonObject();
      SluggingCycleAnalysis.addNumber(screening, "meanPipelineGasHoldup", meanPipelineGasHoldup);
      SluggingCycleAnalysis.addNumber(screening, "boeCriticalLiquidVelocityMPerS", boeCriticalLiquidVelocityMPerS);
      SluggingCycleAnalysis.addNumber(screening, "potsNumber", potsNumber);
      SluggingCycleAnalysis.addNumber(screening, "potsPeriodEstimateSeconds", potsPeriodEstimateSeconds);
      SluggingCycleAnalysis.addNumber(screening, "riserLiquidHoldup", screeningRiserLiquidHoldup);
      SluggingCycleAnalysis.addNumber(screening, "stableSeparatorPressurePa", stableSeparatorPressurePa);

      JsonObject json = new JsonObject();
      json.add("inputs", inputs);
      json.add("analysis", analysis.toJsonObject());
      json.add("numerics", numerics);
      json.add("screening", screening);
      return new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(json);
    }
  }

  /**
   * One point of a one-parameter sweep.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class SweepPoint implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String parameterName;
    private final double parameterValue;
    private final SluggingCycleAnalysis.Result analysis;
    private final String failureMessage;

    /**
     * Create a point.
     *
     * @param parameterName name of the swept parameter
     * @param parameterValue value of the swept parameter
     * @param analysis cycle analysis, or null when the simulation failed
     * @param failureMessage reason for the failure, or null when the simulation succeeded
     */
    private SweepPoint(String parameterName, double parameterValue, SluggingCycleAnalysis.Result analysis,
        String failureMessage) {
      this.parameterName = parameterName;
      this.parameterValue = parameterValue;
      this.analysis = analysis;
      this.failureMessage = failureMessage;
    }

    /** @return name of the swept parameter, with its unit */
    public String getParameterName() {
      return parameterName;
    }

    /** @return value of the swept parameter */
    public double getParameterValue() {
      return parameterValue;
    }

    /** @return cycle analysis of this point, or null when the simulation failed */
    public SluggingCycleAnalysis.Result getAnalysis() {
      return analysis;
    }

    /** @return true when the simulation of this point was completed */
    public boolean isSuccessful() {
      return analysis != null;
    }

    /** @return reason why the simulation failed, or null when it succeeded */
    public String getFailureMessage() {
      return failureMessage;
    }

    /**
     * Build the JSON object of this point.
     *
     * @return JSON object with the parameter and the cycle analysis
     */
    JsonObject toJsonObject() {
      JsonObject json = new JsonObject();
      json.addProperty("parameter", parameterName);
      json.addProperty("value", parameterValue);
      json.add("analysis", analysis == null ? JsonNull.INSTANCE : analysis.toJsonObject());
      json.addProperty("failure", failureMessage);
      return json;
    }
  }

  /**
   * One point of a flow map in the plane of gas and liquid mass rate.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class FlowMapPoint implements Serializable {
    private static final long serialVersionUID = 1L;

    private final double gasMassRateKgPerS;
    private final double liquidMassRateKgPerS;
    private final SluggingCycleAnalysis.Result analysis;
    private final String failureMessage;

    /**
     * Create a point.
     *
     * @param gasMassRateKgPerS inlet gas mass rate in kg/s
     * @param liquidMassRateKgPerS inlet liquid mass rate in kg/s
     * @param analysis cycle analysis, or null when the simulation failed
     * @param failureMessage reason for the failure, or null when the simulation succeeded
     */
    private FlowMapPoint(double gasMassRateKgPerS, double liquidMassRateKgPerS, SluggingCycleAnalysis.Result analysis,
        String failureMessage) {
      this.gasMassRateKgPerS = gasMassRateKgPerS;
      this.liquidMassRateKgPerS = liquidMassRateKgPerS;
      this.analysis = analysis;
      this.failureMessage = failureMessage;
    }

    /** @return inlet gas mass rate in kg/s */
    public double getGasMassRateKgPerS() {
      return gasMassRateKgPerS;
    }

    /** @return inlet liquid (oil plus water) mass rate in kg/s */
    public double getLiquidMassRateKgPerS() {
      return liquidMassRateKgPerS;
    }

    /** @return cycle analysis of this point, or null when the simulation failed */
    public SluggingCycleAnalysis.Result getAnalysis() {
      return analysis;
    }

    /** @return true when the simulation of this point was completed */
    public boolean isSuccessful() {
      return analysis != null;
    }

    /** @return reason why the simulation failed, or null when it succeeded */
    public String getFailureMessage() {
      return failureMessage;
    }

    /**
     * Build the JSON object of this point.
     *
     * @return JSON object with the two rates and the cycle analysis
     */
    JsonObject toJsonObject() {
      JsonObject json = new JsonObject();
      json.addProperty("gasMassRateKgPerS", gasMassRateKgPerS);
      json.addProperty("liquidMassRateKgPerS", liquidMassRateKgPerS);
      json.add("analysis", analysis == null ? JsonNull.INSTANCE : analysis.toJsonObject());
      json.addProperty("failure", failureMessage);
      return json;
    }
  }
}

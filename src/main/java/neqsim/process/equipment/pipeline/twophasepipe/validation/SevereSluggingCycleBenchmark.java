package neqsim.process.equipment.pipeline.twophasepipe.validation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import neqsim.process.equipment.pipeline.TwoFluidBenchmarkMetrics;
import neqsim.process.equipment.pipeline.TwoFluidBenchmarkMetrics.LimitCycleMetrics;
import neqsim.process.equipment.pipeline.twophasepipe.slugging.ConstantSluggingFluid;
import neqsim.process.equipment.pipeline.twophasepipe.slugging.SlugFlowClosures;
import neqsim.process.equipment.pipeline.twophasepipe.slugging.SluggingPipeGeometry;
import neqsim.process.equipment.pipeline.twophasepipe.slugging.TwoFluidSluggingSolver;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingBenchmarkHarness.ConfusionMatrix;
import neqsim.process.equipment.pipeline.twophasepipe.validation.SevereSluggingBenchmarkHarness.FlowMapPoint;

/**
 * Compares severe-slugging cycles of the semi-implicit two-fluid slugging solver with published measurements.
 *
 * <p>
 * The class reads curated laboratory data sets (Tengesdal 2002, Taitel et al. 1990, Jansen et al. 1996, Malekzadeh et
 * al. 2012 and Fabre et al. 1990), runs one operating point with {@link TwoFluidSluggingSolver}, extracts the cycle
 * period, the pressure extremes and the time the riser base is blocked, and aggregates the errors of a set of cases.
 * Facility dimensions and every assumption that the sources do not print are public constants, so a comparison can be
 * reproduced exactly.
 * </p>
 *
 * <p>
 * Cycle detection is the same for a measured trace and a simulated one: an upward crossing of the middle of the signal
 * range with a hysteresis band of 15 percent of the range starts a cycle, the period is the mean interval between
 * crossings, and the pressure maximum and minimum are medians over the complete cycles.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SevereSluggingCycleBenchmark {
  /** Flowline length of the Tengesdal (2002) large facility in m (65 ft). */
  public static final double TENGESDAL_FLOWLINE_LENGTH_M = 19.81;
  /** Riser height of the Tengesdal (2002) large facility in m (49 ft, chapter 4; the abstract prints 14.63 m). */
  public static final double TENGESDAL_RISER_HEIGHT_M = 14.94;
  /** Internal diameter of the Tengesdal (2002) large facility in m (3 in.). */
  public static final double TENGESDAL_DIAMETER_M = 0.0762;
  /** Density of Crystex AF-M oil in kg/m3 (specific gravity 0.856 at 77 F, Table 4-1). */
  public static final double TENGESDAL_OIL_DENSITY_KG_M3 = 856.0;
  /** Assumed oil viscosity in Pa s; the report gives only 18.9 cSt at 40 C, not the value at test temperature. */
  public static final double TENGESDAL_OIL_VISCOSITY_PA_S = 0.020;
  /** Assumed test temperature of the Tengesdal (2002) large facility in K; not reported. */
  public static final double TENGESDAL_TEMPERATURE_K = 298.15;
  /**
   * Gas volume upstream of the Tengesdal flowline in m3. The report does not give it. It was fitted once so that the
   * period of Test 3 is matched (17.19 m of 3 in. pipe) and is held for every other Tengesdal case.
   */
  public static final double TENGESDAL_FITTED_UPSTREAM_GAS_VOLUME_M3 = 0.0784;

  /** Flowline length of the Tulsa rig of Taitel et al. (1990) and Jansen et al. (1996) in m. */
  public static final double TULSA_FLOWLINE_LENGTH_M = 9.1;
  /** Riser height of the Tulsa rig in m. */
  public static final double TULSA_RISER_HEIGHT_M = 3.0;
  /** Internal diameter of the Tulsa rig in m. */
  public static final double TULSA_DIAMETER_M = 0.0254;
  /** Flowline inclination of the Taitel et al. (1990) runs in degrees. */
  public static final double TAITEL_INCLINATION_DEG = -5.0;
  /** Flowline inclination of the Jansen et al. (1996) runs in degrees. */
  public static final double JANSEN_INCLINATION_DEG = -1.0;
  /** Gas buffer of the Jansen et al. (1996) runs as a length of gas-filled pipe in m. */
  public static final double JANSEN_BUFFER_LENGTH_M = 10.0;
  /** Riser-top choke coefficient of Jansen et al. (1996), Table 1, in Pa s2/m2. */
  public static final double JANSEN_CHOKE_COEFFICIENT_PA_S2_M2 = 120000.0;
  /** Lift-gas superficial velocity at standard conditions of Jansen et al. (1996), Table 2, in m/s. */
  public static final double JANSEN_GAS_LIFT_STANDARD_VELOCITY_M_S = 0.091;
  /** Assumed temperature of the Tulsa rig in K; not reported. */
  public static final double TULSA_TEMPERATURE_K = 293.15;

  /** Length of the horizontal part of the Malekzadeh et al. (2012) flowline in m. */
  public static final double MALEKZADEH_HORIZONTAL_LENGTH_M = 65.0;
  /** Length of the downward-inclined part of the Malekzadeh et al. (2012) flowline in m. */
  public static final double MALEKZADEH_INCLINED_LENGTH_M = 35.0;
  /** Inclination of the downward-inclined part of the Malekzadeh et al. (2012) flowline in degrees. */
  public static final double MALEKZADEH_INCLINATION_DEG = -2.54;
  /** Riser height of Malekzadeh et al. (2012) in m. */
  public static final double MALEKZADEH_RISER_HEIGHT_M = 15.5;
  /**
   * Diameter used for the whole Malekzadeh et al. (2012) system in m. The flowline is 50.8 mm and the riser 45 mm; the
   * solver has one diameter, so 50.8 mm is used throughout.
   */
  public static final double MALEKZADEH_DIAMETER_M = 0.0508;
  /** Gas buffer volume of Malekzadeh et al. (2012), chapter 7, in m3. */
  public static final double MALEKZADEH_BUFFER_VOLUME_M3 = 0.250;
  /** Riser-top choke coefficient of Malekzadeh et al. (2012), fully open, in Pa s2/m2. */
  public static final double MALEKZADEH_CHOKE_COEFFICIENT_PA_S2_M2 = 24000.0;
  /** Reference pressure of the Malekzadeh et al. (2012) gas velocities and separator pressure in Pa. */
  public static final double MALEKZADEH_PRESSURE_PA = 1.0e5;
  /** Reference temperature of the Malekzadeh et al. (2012) gas velocities in K (15.56 C). */
  public static final double MALEKZADEH_TEMPERATURE_K = 288.71;

  /** Flowline length of the Fabre et al. (1990) case in m. */
  public static final double FABRE_FLOWLINE_LENGTH_M = 25.0;
  /** Riser height of the Fabre et al. (1990) case in m. */
  public static final double FABRE_RISER_HEIGHT_M = 13.5;
  /** Internal diameter of the Fabre et al. (1990) case in m. */
  public static final double FABRE_DIAMETER_M = 0.053;
  /** Gas density at which the Fabre et al. (1990) gas velocity is expressed, in kg/m3. */
  public static final double FABRE_GAS_DENSITY_KG_M3 = 1.189;

  /** Density of tap water used for the air-water rigs in kg/m3. */
  public static final double WATER_DENSITY_KG_M3 = 998.0;
  /** Viscosity of tap water used for the air-water rigs in Pa s. */
  public static final double WATER_VISCOSITY_PA_S = 1.0e-3;
  /** Density of air at 20 C and one atmosphere in kg/m3, the standard state assumed where the source gives none. */
  public static final double AIR_STANDARD_DENSITY_KG_M3 = 1.204;
  /** One standard atmosphere in Pa. */
  public static final double ATMOSPHERE_PA = 101325.0;
  /** Molar mass of air in kg/mol. */
  public static final double AIR_MOLAR_MASS_KG_MOL = 0.028965;
  /** Universal gas constant in J/(mol K). */
  private static final double GAS_CONSTANT = 8.314462618;
  /** Wall roughness used for the plastic laboratory pipes in m. */
  public static final double SMOOTH_PIPE_ROUGHNESS_M = 1.5e-6;

  /** Swing as a fraction of the riser liquid head above which a predicted cycle counts as cyclic. */
  public static final double DEFAULT_CYCLIC_AMPLITUDE_FRACTION = 0.10;
  /** Swing as a fraction of the riser liquid head above which a predicted cycle counts as severe slugging. */
  public static final double DEFAULT_SEVERE_AMPLITUDE_FRACTION = 0.50;
  /** Part of a simulation that is discarded before the cycle is analysed. */
  public static final double SETTLING_FRACTION = 0.40;
  /** Half width of the cycle-detection hysteresis band as a fraction of the signal range. */
  private static final double HYSTERESIS_FRACTION = 0.15;
  /** Gas rate at the riser base, as a fraction of the inlet gas rate, below which the riser base is blocked. */
  private static final double BLOCKED_GAS_RATE_FRACTION = 0.01;
  /** Liquid holdup of the flowline at the start of a simulation. */
  private static final double INITIAL_FLOWLINE_HOLDUP = 0.3;
  /** Liquid holdup of the riser at the start of a simulation. */
  private static final double INITIAL_RISER_HOLDUP = 0.5;
  /** Smallest number of complete cycles in the settled window for a prediction to count as cyclic. */
  private static final int MINIMUM_CYCLES = 2;

  /** Utility class. */
  private SevereSluggingCycleBenchmark() {
  }

  /** Pressure signal that a source reports and that the cycle statistics are taken from. */
  public enum PressureSignal {
    /** Absolute pressure at the flowline inlet. */
    INLET,
    /** Absolute pressure at the riser base. */
    RISER_BASE,
    /** Pressure at the riser base minus pressure at the riser top, upstream of any choke. */
    RISER_DP
  }

  /** Behaviour observed in an experiment. */
  public enum ObservedBehaviour {
    /** A severe-slugging cycle. */
    CYCLIC,
    /** Between cyclic and steady: unstable oscillations or a transition point of a flow map. */
    TRANSITION,
    /** Steady or stable flow. */
    STEADY,
    /** The source does not classify the point. */
    UNCLASSIFIED
  }

  /** Immutable description of a flowline-riser facility and its fluids. */
  public static final class Facility {
    private final String name;
    private final double[] flowlineLengthsM;
    private final double[] flowlineInclinationsDeg;
    private final double riserHeightM;
    private final double diameterM;
    private final double liquidDensityKgM3;
    private final double liquidViscosityPaS;
    private final double temperatureK;
    private final double gasStandardDensityKgM3;
    private final double separatorPressurePa;
    private final double upstreamGasVolumeM3;
    private final double chokeLossCoefficient;
    private final double gasLiftStandardVelocityMPerS;

    /**
     * Create a facility.
     *
     * @param name facility name
     * @param flowlineLengthsM length of each straight flowline segment in m, from the inlet
     * @param flowlineInclinationsDeg inclination of each flowline segment in degrees; negative is downward
     * @param riserHeightM height of the vertical riser in m
     * @param diameterM internal diameter in m
     * @param liquidDensityKgM3 liquid density in kg/m3
     * @param liquidViscosityPaS liquid viscosity in Pa s
     * @param temperatureK temperature in K
     * @param gasStandardDensityKgM3 gas density at the state the gas superficial velocities refer to, in kg/m3
     * @param separatorPressurePa pressure downstream of the riser top in Pa
     * @param upstreamGasVolumeM3 gas-only volume upstream of the flowline inlet in m3
     * @param chokeLossCoefficient loss coefficient of the riser-top choke based on the pipe area; zero for none
     * @param gasLiftStandardVelocityMPerS superficial velocity of lift gas at the riser base at the standard state in
     * m/s; zero for none
     * @throws IllegalArgumentException if the segment arrays are missing, empty or of different length
     */
    public Facility(String name, double[] flowlineLengthsM, double[] flowlineInclinationsDeg, double riserHeightM,
        double diameterM, double liquidDensityKgM3, double liquidViscosityPaS, double temperatureK,
        double gasStandardDensityKgM3, double separatorPressurePa, double upstreamGasVolumeM3,
        double chokeLossCoefficient, double gasLiftStandardVelocityMPerS) {
      if (flowlineLengthsM == null || flowlineInclinationsDeg == null || flowlineLengthsM.length == 0
          || flowlineLengthsM.length != flowlineInclinationsDeg.length) {
        throw new IllegalArgumentException("flowline segments need matching lengths and inclinations");
      }
      this.name = name;
      this.flowlineLengthsM = flowlineLengthsM.clone();
      this.flowlineInclinationsDeg = flowlineInclinationsDeg.clone();
      this.riserHeightM = riserHeightM;
      this.diameterM = diameterM;
      this.liquidDensityKgM3 = liquidDensityKgM3;
      this.liquidViscosityPaS = liquidViscosityPaS;
      this.temperatureK = temperatureK;
      this.gasStandardDensityKgM3 = gasStandardDensityKgM3;
      this.separatorPressurePa = separatorPressurePa;
      this.upstreamGasVolumeM3 = upstreamGasVolumeM3;
      this.chokeLossCoefficient = chokeLossCoefficient;
      this.gasLiftStandardVelocityMPerS = gasLiftStandardVelocityMPerS;
    }

    /**
     * Tengesdal (2002) large facility: air and Crystex oil, atmospheric separator, fitted upstream gas volume.
     *
     * @param inclinationDeg flowline inclination in degrees; -1, -3 or -5 in the report
     * @return the facility
     */
    public static Facility tengesdal(double inclinationDeg) {
      return new Facility("Tengesdal 2002", new double[] {TENGESDAL_FLOWLINE_LENGTH_M}, new double[] {inclinationDeg},
          TENGESDAL_RISER_HEIGHT_M, TENGESDAL_DIAMETER_M, TENGESDAL_OIL_DENSITY_KG_M3, TENGESDAL_OIL_VISCOSITY_PA_S,
          TENGESDAL_TEMPERATURE_K, AIR_STANDARD_DENSITY_KG_M3, ATMOSPHERE_PA, TENGESDAL_FITTED_UPSTREAM_GAS_VOLUME_M3,
          0.0, 0.0);
    }

    /**
     * Tulsa rig of Taitel et al. (1990): air and water, flowline at -5 degrees, atmospheric separator.
     *
     * @param bufferLengthM gas buffer as a length of gas-filled pipe in m; 1.69, 5.1 or 10 in the paper
     * @return the facility
     */
    public static Facility taitel(double bufferLengthM) {
      return tulsa("Taitel 1990", TAITEL_INCLINATION_DEG, bufferLengthM, 0.0, 0.0);
    }

    /**
     * Tulsa rig of Jansen et al. (1996) with the riser-top choke of Table 1.
     *
     * @return the facility
     */
    public static Facility jansenChoke() {
      return tulsa("Jansen 1996 choke", JANSEN_INCLINATION_DEG, JANSEN_BUFFER_LENGTH_M,
          2.0 * JANSEN_CHOKE_COEFFICIENT_PA_S2_M2 / WATER_DENSITY_KG_M3, 0.0);
    }

    /**
     * Tulsa rig of Jansen et al. (1996) with the riser-base gas lift of Table 2.
     *
     * @return the facility
     */
    public static Facility jansenGasLift() {
      return tulsa("Jansen 1996 gas lift", JANSEN_INCLINATION_DEG, JANSEN_BUFFER_LENGTH_M, 0.0,
          JANSEN_GAS_LIFT_STANDARD_VELOCITY_M_S);
    }

    /**
     * Shell loop of Malekzadeh et al. (2012), chapter 7: air and water, 0.25 m3 buffer, fully open riser-top choke.
     *
     * @return the facility
     */
    public static Facility malekzadeh() {
      double standardDensity = MALEKZADEH_PRESSURE_PA * AIR_MOLAR_MASS_KG_MOL
          / (GAS_CONSTANT * MALEKZADEH_TEMPERATURE_K);
      return new Facility("Malekzadeh 2012",
          new double[] {MALEKZADEH_HORIZONTAL_LENGTH_M, MALEKZADEH_INCLINED_LENGTH_M},
          new double[] {0.0, MALEKZADEH_INCLINATION_DEG}, MALEKZADEH_RISER_HEIGHT_M, MALEKZADEH_DIAMETER_M,
          WATER_DENSITY_KG_M3, WATER_VISCOSITY_PA_S, MALEKZADEH_TEMPERATURE_K, standardDensity, MALEKZADEH_PRESSURE_PA,
          MALEKZADEH_BUFFER_VOLUME_M3, 2.0 * MALEKZADEH_CHOKE_COEFFICIENT_PA_S2_M2 / WATER_DENSITY_KG_M3, 0.0);
    }

    /**
     * Fabre et al. (1990) case as defined by Malekzadeh (2012), Table 6.3: horizontal flowline, air and water.
     *
     * @return the facility
     */
    public static Facility fabre() {
      return new Facility("Fabre 1990", new double[] {FABRE_FLOWLINE_LENGTH_M}, new double[] {0.0},
          FABRE_RISER_HEIGHT_M, FABRE_DIAMETER_M, 1000.0, WATER_VISCOSITY_PA_S, TULSA_TEMPERATURE_K,
          FABRE_GAS_DENSITY_KG_M3, 1.0e5, 0.0, 0.0, 0.0);
    }

    /**
     * Build a Tulsa-rig facility.
     *
     * @param name facility name
     * @param inclinationDeg flowline inclination in degrees
     * @param bufferLengthM gas buffer as a length of gas-filled pipe in m
     * @param chokeLossCoefficient loss coefficient of the riser-top choke
     * @param gasLiftStandardVelocityMPerS lift-gas superficial velocity at the standard state in m/s
     * @return the facility
     */
    private static Facility tulsa(String name, double inclinationDeg, double bufferLengthM, double chokeLossCoefficient,
        double gasLiftStandardVelocityMPerS) {
      double area = 0.25 * Math.PI * TULSA_DIAMETER_M * TULSA_DIAMETER_M;
      return new Facility(name, new double[] {TULSA_FLOWLINE_LENGTH_M}, new double[] {inclinationDeg},
          TULSA_RISER_HEIGHT_M, TULSA_DIAMETER_M, WATER_DENSITY_KG_M3, WATER_VISCOSITY_PA_S, TULSA_TEMPERATURE_K,
          AIR_STANDARD_DENSITY_KG_M3, ATMOSPHERE_PA, bufferLengthM * area, chokeLossCoefficient,
          gasLiftStandardVelocityMPerS);
    }

    /**
     * Get the facility name.
     *
     * @return facility name
     */
    public String getName() {
      return name;
    }

    /**
     * Get the flowline segment lengths.
     *
     * @return length of each flowline segment in m
     */
    public double[] getFlowlineLengthsM() {
      return flowlineLengthsM.clone();
    }

    /**
     * Get the flowline segment inclinations.
     *
     * @return inclination of each flowline segment in degrees
     */
    public double[] getFlowlineInclinationsDeg() {
      return flowlineInclinationsDeg.clone();
    }

    /**
     * Get the riser height.
     *
     * @return riser height in m
     */
    public double getRiserHeightM() {
      return riserHeightM;
    }

    /**
     * Get the internal diameter.
     *
     * @return internal diameter in m
     */
    public double getDiameterM() {
      return diameterM;
    }

    /**
     * Get the flow area.
     *
     * @return flow area in m2
     */
    public double getAreaM2() {
      return 0.25 * Math.PI * diameterM * diameterM;
    }

    /**
     * Get the liquid density.
     *
     * @return liquid density in kg/m3
     */
    public double getLiquidDensityKgM3() {
      return liquidDensityKgM3;
    }

    /**
     * Get the liquid viscosity.
     *
     * @return liquid viscosity in Pa s
     */
    public double getLiquidViscosityPaS() {
      return liquidViscosityPaS;
    }

    /**
     * Get the temperature.
     *
     * @return temperature in K
     */
    public double getTemperatureK() {
      return temperatureK;
    }

    /**
     * Get the gas density at the state the gas superficial velocities refer to.
     *
     * @return gas density in kg/m3
     */
    public double getGasStandardDensityKgM3() {
      return gasStandardDensityKgM3;
    }

    /**
     * Get the separator pressure.
     *
     * @return pressure downstream of the riser top in Pa
     */
    public double getSeparatorPressurePa() {
      return separatorPressurePa;
    }

    /**
     * Get the gas-only volume upstream of the flowline inlet.
     *
     * @return upstream gas volume in m3
     */
    public double getUpstreamGasVolumeM3() {
      return upstreamGasVolumeM3;
    }

    /**
     * Get the loss coefficient of the riser-top choke.
     *
     * @return dimensionless loss coefficient based on the pipe area; zero for none
     */
    public double getChokeLossCoefficient() {
      return chokeLossCoefficient;
    }

    /**
     * Get the lift-gas superficial velocity at the riser base.
     *
     * @return lift-gas superficial velocity at the standard state in m/s; zero for none
     */
    public double getGasLiftStandardVelocityMPerS() {
      return gasLiftStandardVelocityMPerS;
    }

    /**
     * Get the hydrostatic head of a liquid-filled riser.
     *
     * @return liquid density times gravity times riser height in Pa
     */
    public double getRiserLiquidHeadPa() {
      return liquidDensityKgM3 * SlugFlowClosures.GRAVITY * riserHeightM;
    }

    /**
     * Return a copy with another upstream gas volume.
     *
     * @param volumeM3 gas-only volume upstream of the flowline inlet in m3
     * @return the modified facility
     */
    public Facility withUpstreamGasVolume(double volumeM3) {
      return new Facility(name, flowlineLengthsM, flowlineInclinationsDeg, riserHeightM, diameterM, liquidDensityKgM3,
          liquidViscosityPaS, temperatureK, gasStandardDensityKgM3, separatorPressurePa, volumeM3, chokeLossCoefficient,
          gasLiftStandardVelocityMPerS);
    }
  }

  /** Immutable operating point of a facility with the published measurement, where there is one. */
  public static final class CaseDefinition {
    private final String dataSet;
    private final String caseId;
    private final Facility facility;
    private final double liquidSuperficialVelocityMPerS;
    private final double gasStandardSuperficialVelocityMPerS;
    private final ObservedBehaviour observedBehaviour;
    private final PressureSignal pressureSignal;
    private final double measuredPeriodSeconds;
    private final double measuredMaximumPressurePa;
    private final double measuredMinimumPressurePa;
    private final double measuredAmplitudePa;
    private final double referencePeriodSeconds;
    private final double referenceAmplitudePa;
    private final String note;

    /**
     * Create a case.
     *
     * @param dataSet name of the data set
     * @param caseId case identifier within the data set
     * @param facility facility and fluids
     * @param liquidSuperficialVelocityMPerS liquid superficial velocity in m/s
     * @param gasStandardSuperficialVelocityMPerS gas superficial velocity at the facility's standard state in m/s
     * @param observedBehaviour behaviour observed in the experiment
     * @param pressureSignal signal the measured pressures refer to and the cycle is detected on
     * @param measuredPeriodSeconds measured cycle period in s, or NaN
     * @param measuredMaximumPressurePa measured cycle maximum of the signal in Pa, or NaN
     * @param measuredMinimumPressurePa measured cycle minimum of the signal in Pa, or NaN
     * @param measuredAmplitudePa measured swing of the signal in Pa, or NaN
     * @param referencePeriodSeconds period printed in the source for its own model, or NaN
     * @param referenceAmplitudePa swing printed in the source for its own model in Pa, or NaN
     * @param note free text carried into reports
     * @throws IllegalArgumentException if the facility, behaviour or signal is missing or a velocity is not positive
     */
    public CaseDefinition(String dataSet, String caseId, Facility facility, double liquidSuperficialVelocityMPerS,
        double gasStandardSuperficialVelocityMPerS, ObservedBehaviour observedBehaviour, PressureSignal pressureSignal,
        double measuredPeriodSeconds, double measuredMaximumPressurePa, double measuredMinimumPressurePa,
        double measuredAmplitudePa, double referencePeriodSeconds, double referenceAmplitudePa, String note) {
      if (facility == null || observedBehaviour == null || pressureSignal == null) {
        throw new IllegalArgumentException("facility, observed behaviour and pressure signal are required");
      }
      if (!(liquidSuperficialVelocityMPerS > 0.0) || !(gasStandardSuperficialVelocityMPerS > 0.0)
          || Double.isInfinite(liquidSuperficialVelocityMPerS)
          || Double.isInfinite(gasStandardSuperficialVelocityMPerS)) {
        throw new IllegalArgumentException("superficial velocities must be positive and finite");
      }
      this.dataSet = dataSet == null ? "" : dataSet;
      this.caseId = caseId == null ? "" : caseId;
      this.facility = facility;
      this.liquidSuperficialVelocityMPerS = liquidSuperficialVelocityMPerS;
      this.gasStandardSuperficialVelocityMPerS = gasStandardSuperficialVelocityMPerS;
      this.observedBehaviour = observedBehaviour;
      this.pressureSignal = pressureSignal;
      this.measuredPeriodSeconds = measuredPeriodSeconds;
      this.measuredMaximumPressurePa = measuredMaximumPressurePa;
      this.measuredMinimumPressurePa = measuredMinimumPressurePa;
      this.measuredAmplitudePa = measuredAmplitudePa;
      this.referencePeriodSeconds = referencePeriodSeconds;
      this.referenceAmplitudePa = referenceAmplitudePa;
      this.note = note == null ? "" : note;
    }

    /**
     * Get the data set name.
     *
     * @return data set name
     */
    public String getDataSet() {
      return dataSet;
    }

    /**
     * Get the case identifier.
     *
     * @return case identifier
     */
    public String getCaseId() {
      return caseId;
    }

    /**
     * Get the facility.
     *
     * @return facility and fluids
     */
    public Facility getFacility() {
      return facility;
    }

    /**
     * Get the liquid superficial velocity.
     *
     * @return liquid superficial velocity in m/s
     */
    public double getLiquidSuperficialVelocityMPerS() {
      return liquidSuperficialVelocityMPerS;
    }

    /**
     * Get the gas superficial velocity at the standard state.
     *
     * @return gas superficial velocity in m/s
     */
    public double getGasStandardSuperficialVelocityMPerS() {
      return gasStandardSuperficialVelocityMPerS;
    }

    /**
     * Get the observed behaviour.
     *
     * @return behaviour observed in the experiment
     */
    public ObservedBehaviour getObservedBehaviour() {
      return observedBehaviour;
    }

    /**
     * Get the pressure signal of the measurement.
     *
     * @return pressure signal
     */
    public PressureSignal getPressureSignal() {
      return pressureSignal;
    }

    /**
     * Get the measured period.
     *
     * @return measured cycle period in s, or NaN
     */
    public double getMeasuredPeriodSeconds() {
      return measuredPeriodSeconds;
    }

    /**
     * Get the measured cycle maximum.
     *
     * @return measured maximum of the pressure signal in Pa, or NaN
     */
    public double getMeasuredMaximumPressurePa() {
      return measuredMaximumPressurePa;
    }

    /**
     * Get the measured cycle minimum.
     *
     * @return measured minimum of the pressure signal in Pa, or NaN
     */
    public double getMeasuredMinimumPressurePa() {
      return measuredMinimumPressurePa;
    }

    /**
     * Get the measured swing.
     *
     * @return measured swing of the pressure signal in Pa, or NaN
     */
    public double getMeasuredAmplitudePa() {
      return measuredAmplitudePa;
    }

    /**
     * Get the period of the model printed in the source.
     *
     * @return reference-model period in s, or NaN
     */
    public double getReferencePeriodSeconds() {
      return referencePeriodSeconds;
    }

    /**
     * Get the swing of the model printed in the source.
     *
     * @return reference-model swing in Pa, or NaN
     */
    public double getReferenceAmplitudePa() {
      return referenceAmplitudePa;
    }

    /**
     * Get the note.
     *
     * @return free text carried into reports
     */
    public String getNote() {
      return note;
    }
  }

  /** Immutable result of simulating one case. */
  public static final class Prediction {
    private final boolean failed;
    private final String failureMessage;
    private final double simulatedSeconds;
    private final double cellLengthM;
    private final double riserLiquidHeadPa;
    private final PressureSignal pressureSignal;
    private final double periodSeconds;
    private final double periodSpread;
    private final double medianUpcrossingPeriodSeconds;
    private final int completeCycles;
    private final double[] maximumPa;
    private final double[] minimumPa;
    private final double blockedTimeFraction;
    private final double maximumLiquidPenetrationM;
    private final long acceptedSteps;
    private final long rejectedSteps;
    private final double massResidualKg;
    private final double maximumVolumeError;

    /**
     * Create a prediction.
     *
     * @param failed whether the simulation stopped before the requested time
     * @param failureMessage reason for the failure, or an empty string
     * @param simulatedSeconds simulated time reached in s
     * @param cellLengthM target cell length in m
     * @param riserLiquidHeadPa hydrostatic head of a liquid-filled riser in Pa
     * @param pressureSignal signal the cycle was detected on
     * @param periodSeconds mean cycle period in s, or NaN without a complete cycle
     * @param periodSpread range of the cycle periods divided by their mean, or NaN
     * @param medianUpcrossingPeriodSeconds period from median up-crossings, or NaN
     * @param completeCycles number of complete cycles in the settled window
     * @param maximumPa cycle maximum of the inlet, riser-base and riser-difference pressure in Pa
     * @param minimumPa cycle minimum of the inlet, riser-base and riser-difference pressure in Pa
     * @param blockedTimeFraction fraction of the settled window with the riser base blocked for gas
     * @param maximumLiquidPenetrationM longest liquid-filled run upstream of the riser base in m
     * @param acceptedSteps accepted solver steps
     * @param rejectedSteps rejected solver steps
     * @param massResidualKg largest absolute phase mass-balance residual in kg
     * @param maximumVolumeError largest volume error of an accepted step
     */
    private Prediction(boolean failed, String failureMessage, double simulatedSeconds, double cellLengthM,
        double riserLiquidHeadPa, PressureSignal pressureSignal, double periodSeconds, double periodSpread,
        double medianUpcrossingPeriodSeconds, int completeCycles, double[] maximumPa, double[] minimumPa,
        double blockedTimeFraction, double maximumLiquidPenetrationM, long acceptedSteps, long rejectedSteps,
        double massResidualKg, double maximumVolumeError) {
      this.failed = failed;
      this.failureMessage = failureMessage;
      this.simulatedSeconds = simulatedSeconds;
      this.cellLengthM = cellLengthM;
      this.riserLiquidHeadPa = riserLiquidHeadPa;
      this.pressureSignal = pressureSignal;
      this.periodSeconds = periodSeconds;
      this.periodSpread = periodSpread;
      this.medianUpcrossingPeriodSeconds = medianUpcrossingPeriodSeconds;
      this.completeCycles = completeCycles;
      this.maximumPa = maximumPa.clone();
      this.minimumPa = minimumPa.clone();
      this.blockedTimeFraction = blockedTimeFraction;
      this.maximumLiquidPenetrationM = maximumLiquidPenetrationM;
      this.acceptedSteps = acceptedSteps;
      this.rejectedSteps = rejectedSteps;
      this.massResidualKg = massResidualKg;
      this.maximumVolumeError = maximumVolumeError;
    }

    /**
     * Create a prediction from known cycle values, for tests of the aggregation.
     *
     * @param pressureSignal signal the values refer to
     * @param riserLiquidHeadPa hydrostatic head of a liquid-filled riser in Pa
     * @param periodSeconds cycle period in s, or NaN
     * @param completeCycles number of complete cycles
     * @param maximumPressurePa cycle maximum of the signal in Pa
     * @param minimumPressurePa cycle minimum of the signal in Pa
     * @return the prediction, with the same extremes for every pressure signal
     */
    public static Prediction ofCycle(PressureSignal pressureSignal, double riserLiquidHeadPa, double periodSeconds,
        int completeCycles, double maximumPressurePa, double minimumPressurePa) {
      double[] maximum = new double[] {maximumPressurePa, maximumPressurePa, maximumPressurePa};
      double[] minimum = new double[] {minimumPressurePa, minimumPressurePa, minimumPressurePa};
      return new Prediction(false, "", 0.0, 0.0, riserLiquidHeadPa, pressureSignal, periodSeconds, 0.0, periodSeconds,
          completeCycles, maximum, minimum, 0.0, 0.0, 0L, 0L, 0.0, 0.0);
    }

    /**
     * Create the prediction of a simulation that stopped early.
     *
     * @param message reason for the failure
     * @param simulatedSeconds simulated time reached in s
     * @param cellLengthM target cell length in m
     * @param definition simulated case
     * @return the failed prediction
     */
    private static Prediction failure(String message, double simulatedSeconds, double cellLengthM,
        CaseDefinition definition) {
      double[] none = new double[] {Double.NaN, Double.NaN, Double.NaN};
      return new Prediction(true, message == null ? "" : message, simulatedSeconds, cellLengthM,
          definition.getFacility().getRiserLiquidHeadPa(), definition.getPressureSignal(), Double.NaN, Double.NaN,
          Double.NaN, 0, none, none, Double.NaN, Double.NaN, 0L, 0L, Double.NaN, Double.NaN);
    }

    /**
     * Tell whether the simulation stopped before the requested time.
     *
     * @return true if the solver gave up
     */
    public boolean isFailed() {
      return failed;
    }

    /**
     * Get the reason for a failure.
     *
     * @return failure message, or an empty string
     */
    public String getFailureMessage() {
      return failureMessage;
    }

    /**
     * Get the simulated time.
     *
     * @return simulated time reached in s
     */
    public double getSimulatedSeconds() {
      return simulatedSeconds;
    }

    /**
     * Get the target cell length.
     *
     * @return target cell length in m
     */
    public double getCellLengthM() {
      return cellLengthM;
    }

    /**
     * Get the signal the cycle was detected on.
     *
     * @return pressure signal of the case
     */
    public PressureSignal getPressureSignal() {
      return pressureSignal;
    }

    /**
     * Get the cycle period.
     *
     * @return mean interval between cycle starts in the settled window in s, or NaN without a complete cycle
     */
    public double getPeriodSeconds() {
      return periodSeconds;
    }

    /**
     * Get the spread of the cycle periods.
     *
     * @return longest minus shortest cycle divided by the mean period, or NaN without a complete cycle
     */
    public double getPeriodSpread() {
      return periodSpread;
    }

    /**
     * Get the period from median up-crossings.
     *
     * @return median interval between up-crossings of the signal median in s, as given by
     * {@link TwoFluidBenchmarkMetrics#analyzeLimitCycle(double[], double[], double)}, or NaN
     */
    public double getMedianUpcrossingPeriodSeconds() {
      return medianUpcrossingPeriodSeconds;
    }

    /**
     * Get the number of complete cycles.
     *
     * @return complete cycles in the settled window
     */
    public int getCompleteCycles() {
      return completeCycles;
    }

    /**
     * Get the cycle maximum of a pressure signal.
     *
     * @param signal pressure signal
     * @return median of the cycle maxima in Pa, or the maximum of the settled window when there is no complete cycle
     */
    public double getMaximumPressurePa(PressureSignal signal) {
      return maximumPa[signal.ordinal()];
    }

    /**
     * Get the cycle minimum of a pressure signal.
     *
     * @param signal pressure signal
     * @return median of the cycle minima in Pa, or the minimum of the settled window when there is no complete cycle
     */
    public double getMinimumPressurePa(PressureSignal signal) {
      return minimumPa[signal.ordinal()];
    }

    /**
     * Get the swing of a pressure signal.
     *
     * @param signal pressure signal
     * @return cycle maximum minus cycle minimum in Pa
     */
    public double getAmplitudePa(PressureSignal signal) {
      return maximumPa[signal.ordinal()] - minimumPa[signal.ordinal()];
    }

    /**
     * Get the swing of the case's own pressure signal.
     *
     * @return cycle maximum minus cycle minimum in Pa
     */
    public double getAmplitudePa() {
      return getAmplitudePa(pressureSignal);
    }

    /**
     * Get the swing of the case's own pressure signal relative to the riser liquid head.
     *
     * @return swing divided by the hydrostatic head of a liquid-filled riser
     */
    public double getAmplitudeFractionOfRiserHead() {
      return getAmplitudePa() / riserLiquidHeadPa;
    }

    /**
     * Get the fraction of time the riser base is blocked.
     *
     * @return fraction of the settled window in which the gas rate entering the riser is below one percent of the inlet
     * gas rate
     */
    public double getBlockedTimeFraction() {
      return blockedTimeFraction;
    }

    /**
     * Get the longest liquid penetration into the flowline.
     *
     * @return longest liquid-filled run upstream of the riser base in the settled window in m
     */
    public double getMaximumLiquidPenetrationM() {
      return maximumLiquidPenetrationM;
    }

    /**
     * Get the number of accepted steps.
     *
     * @return accepted solver steps
     */
    public long getAcceptedSteps() {
      return acceptedSteps;
    }

    /**
     * Get the number of rejected steps.
     *
     * @return rejected and repeated solver steps
     */
    public long getRejectedSteps() {
      return rejectedSteps;
    }

    /**
     * Get the mass-balance residual.
     *
     * @return largest absolute phase mass-balance residual at the end of the run in kg
     */
    public double getMassResidualKg() {
      return massResidualKg;
    }

    /**
     * Get the largest volume error.
     *
     * @return largest deviation of the phase volume fractions of a cell from one
     */
    public double getMaximumVolumeError() {
      return maximumVolumeError;
    }

    /**
     * Classify the prediction as cyclic or steady.
     *
     * @param amplitudeFractionOfRiserHead smallest swing, as a fraction of the riser liquid head, of a cyclic case
     * @return true if the run completed at least two cycles with at least that swing
     */
    public boolean isCyclic(double amplitudeFractionOfRiserHead) {
      return !failed && completeCycles >= MINIMUM_CYCLES
          && getAmplitudeFractionOfRiserHead() >= amplitudeFractionOfRiserHead;
    }

    /**
     * Whether the pressure swing reaches a fraction of the riser liquid head, whatever the number of completed cycles.
     *
     * <p>
     * Unlike {@link #isCyclic(double)} this also counts a cycle too slow to complete twice in the simulated time.
     * </p>
     *
     * @param amplitudeFractionOfRiserHead smallest swing as a fraction of the riser liquid head
     * @return true if the run completed and its swing over the settled window is at least that large
     */
    public boolean hasSwing(double amplitudeFractionOfRiserHead) {
      return !failed && getAmplitudeFractionOfRiserHead() >= amplitudeFractionOfRiserHead;
    }
  }

  /** Immutable pair of a case and its prediction with the relative errors. */
  public static final class Comparison {
    private final CaseDefinition definition;
    private final Prediction prediction;

    /**
     * Pair a case with its prediction.
     *
     * @param definition published case
     * @param prediction simulated result
     * @throws IllegalArgumentException if an argument is null
     */
    public Comparison(CaseDefinition definition, Prediction prediction) {
      if (definition == null || prediction == null) {
        throw new IllegalArgumentException("case and prediction are required");
      }
      this.definition = definition;
      this.prediction = prediction;
    }

    /**
     * Get the case.
     *
     * @return published case
     */
    public CaseDefinition getDefinition() {
      return definition;
    }

    /**
     * Get the prediction.
     *
     * @return simulated result
     */
    public Prediction getPrediction() {
      return prediction;
    }

    /**
     * Get the relative period error.
     *
     * @return predicted minus measured period divided by the measured period, or NaN if either is missing
     */
    public double getPeriodError() {
      return relativeError(prediction.getPeriodSeconds(), definition.getMeasuredPeriodSeconds());
    }

    /**
     * Get the relative period error of the model printed in the source.
     *
     * @return reference minus measured period divided by the measured period, or NaN if either is missing
     */
    public double getReferencePeriodError() {
      return relativeError(definition.getReferencePeriodSeconds(), definition.getMeasuredPeriodSeconds());
    }

    /**
     * Get the relative swing error.
     *
     * @return predicted minus measured swing divided by the measured swing, or NaN if either is missing
     */
    public double getAmplitudeError() {
      return relativeError(prediction.getAmplitudePa(), definition.getMeasuredAmplitudePa());
    }

    /**
     * Get the relative swing error of the model printed in the source.
     *
     * @return reference minus measured swing divided by the measured swing, or NaN if either is missing
     */
    public double getReferenceAmplitudeError() {
      return relativeError(definition.getReferenceAmplitudePa(), definition.getMeasuredAmplitudePa());
    }

    /**
     * Get the relative error of the cycle maximum.
     *
     * @return predicted minus measured maximum divided by the measured maximum, or NaN if either is missing
     */
    public double getMaximumPressureError() {
      return relativeError(prediction.getMaximumPressurePa(definition.getPressureSignal()),
          definition.getMeasuredMaximumPressurePa());
    }

    /**
     * Get the relative error of the cycle minimum.
     *
     * @return predicted minus measured minimum divided by the measured minimum, or NaN if either is missing
     */
    public double getMinimumPressureError() {
      return relativeError(prediction.getMinimumPressurePa(definition.getPressureSignal()),
          definition.getMeasuredMinimumPressurePa());
    }
  }

  /** Immutable error statistics of one quantity over a set of cases. */
  public static final class ErrorStatistics {
    private final int count;
    private final double meanAbsoluteError;
    private final double bias;
    private final int within20Percent;
    private final int within30Percent;

    /**
     * Create the statistics of a list of relative errors.
     *
     * @param relativeErrors relative errors as fractions; NaN entries are skipped
     */
    public ErrorStatistics(List<Double> relativeErrors) {
      int number = 0;
      double absolute = 0.0;
      double signed = 0.0;
      int within20 = 0;
      int within30 = 0;
      for (Double error : relativeErrors) {
        if (error == null || Double.isNaN(error)) {
          continue;
        }
        number++;
        absolute += Math.abs(error);
        signed += error;
        if (Math.abs(error) <= 0.20 + 1.0e-12) {
          within20++;
        }
        if (Math.abs(error) <= 0.30 + 1.0e-12) {
          within30++;
        }
      }
      this.count = number;
      this.meanAbsoluteError = number == 0 ? Double.NaN : absolute / number;
      this.bias = number == 0 ? Double.NaN : signed / number;
      this.within20Percent = within20;
      this.within30Percent = within30;
    }

    /**
     * Get the number of compared cases.
     *
     * @return number of cases with both values present
     */
    public int getCount() {
      return count;
    }

    /**
     * Get the mean absolute relative error.
     *
     * @return mean absolute relative error as a fraction, or NaN without cases
     */
    public double getMeanAbsoluteError() {
      return meanAbsoluteError;
    }

    /**
     * Get the bias.
     *
     * @return mean signed relative error as a fraction, or NaN without cases
     */
    public double getBias() {
      return bias;
    }

    /**
     * Get the number of cases within 20 percent.
     *
     * @return cases with an absolute relative error of at most 0.20
     */
    public int getWithin20Percent() {
      return within20Percent;
    }

    /**
     * Get the number of cases within 30 percent.
     *
     * @return cases with an absolute relative error of at most 0.30
     */
    public int getWithin30Percent() {
      return within30Percent;
    }

    /**
     * Format the statistics for a report.
     *
     * @return text such as {@code n=12 MAE 5.1 % bias +1.2 % within20 12 within30 12}
     */
    public String toSummary() {
      if (count == 0) {
        return "n=0";
      }
      return String.format(Locale.ROOT, "n=%d MAE %.1f %% bias %+.1f %% within20 %d within30 %d", count,
          100.0 * meanAbsoluteError, 100.0 * bias, within20Percent, within30Percent);
    }
  }

  /** Immutable aggregate of a set of comparisons. */
  public static final class AggregateStatistics {
    private final int caseCount;
    private final int failedCount;
    private final double cyclicAmplitudeFraction;
    private final ErrorStatistics period;
    private final ErrorStatistics periodOnReferenceCases;
    private final ErrorStatistics referencePeriod;
    private final ErrorStatistics amplitude;
    private final ErrorStatistics amplitudeOnReferenceCases;
    private final ErrorStatistics referenceAmplitude;
    private final ErrorStatistics maximumPressure;
    private final ErrorStatistics minimumPressure;
    private final ConfusionMatrix confusionMatrix;

    /**
     * Create the aggregate.
     *
     * @param caseCount number of cases
     * @param failedCount number of simulations that stopped early
     * @param cyclicAmplitudeFraction swing threshold used to classify a prediction as cyclic
     * @param period period errors of cases that are measured and predicted cyclic
     * @param periodOnReferenceCases period errors on the cases for which the source's model also gives a period
     * @param referencePeriod period errors of the source's model on those same cases
     * @param amplitude swing errors of all cases with a measured swing
     * @param amplitudeOnReferenceCases swing errors on the cases for which the source's model also gives a swing
     * @param referenceAmplitude swing errors of the source's model on those same cases
     * @param maximumPressure cycle-maximum errors
     * @param minimumPressure cycle-minimum errors
     * @param confusionMatrix cyclic against steady; cyclic is counted as the positive class
     */
    private AggregateStatistics(int caseCount, int failedCount, double cyclicAmplitudeFraction, ErrorStatistics period,
        ErrorStatistics periodOnReferenceCases, ErrorStatistics referencePeriod, ErrorStatistics amplitude,
        ErrorStatistics amplitudeOnReferenceCases, ErrorStatistics referenceAmplitude, ErrorStatistics maximumPressure,
        ErrorStatistics minimumPressure, ConfusionMatrix confusionMatrix) {
      this.caseCount = caseCount;
      this.failedCount = failedCount;
      this.cyclicAmplitudeFraction = cyclicAmplitudeFraction;
      this.period = period;
      this.periodOnReferenceCases = periodOnReferenceCases;
      this.referencePeriod = referencePeriod;
      this.amplitude = amplitude;
      this.amplitudeOnReferenceCases = amplitudeOnReferenceCases;
      this.referenceAmplitude = referenceAmplitude;
      this.maximumPressure = maximumPressure;
      this.minimumPressure = minimumPressure;
      this.confusionMatrix = confusionMatrix;
    }

    /**
     * Get the number of cases.
     *
     * @return number of cases
     */
    public int getCaseCount() {
      return caseCount;
    }

    /**
     * Get the number of failed simulations.
     *
     * @return simulations that stopped before the requested time
     */
    public int getFailedCount() {
      return failedCount;
    }

    /**
     * Get the swing threshold of the cyclic classification.
     *
     * @return threshold as a fraction of the riser liquid head
     */
    public double getCyclicAmplitudeFraction() {
      return cyclicAmplitudeFraction;
    }

    /**
     * Get the period errors.
     *
     * @return errors over cases that have a measured period and are predicted cyclic
     */
    public ErrorStatistics getPeriod() {
      return period;
    }

    /**
     * Get the period errors on the cases the source's own model covers.
     *
     * @return errors over cases where the measurement, the prediction and the source's model all give a period
     */
    public ErrorStatistics getPeriodOnReferenceCases() {
      return periodOnReferenceCases;
    }

    /**
     * Get the period errors of the source's own model.
     *
     * @return errors of the reference model over the same cases as {@link #getPeriodOnReferenceCases()}
     */
    public ErrorStatistics getReferencePeriod() {
      return referencePeriod;
    }

    /**
     * Get the swing errors.
     *
     * @return errors over all completed cases with a measured swing
     */
    public ErrorStatistics getAmplitude() {
      return amplitude;
    }

    /**
     * Get the swing errors on the cases the source's own model covers.
     *
     * @return errors over cases where the measurement, the prediction and the source's model all give a swing
     */
    public ErrorStatistics getAmplitudeOnReferenceCases() {
      return amplitudeOnReferenceCases;
    }

    /**
     * Get the swing errors of the source's own model.
     *
     * @return errors of the reference model over the same cases as {@link #getAmplitudeOnReferenceCases()}
     */
    public ErrorStatistics getReferenceAmplitude() {
      return referenceAmplitude;
    }

    /**
     * Get the cycle-maximum errors.
     *
     * @return errors over cases that have a measured maximum and are predicted cyclic
     */
    public ErrorStatistics getMaximumPressure() {
      return maximumPressure;
    }

    /**
     * Get the cycle-minimum errors.
     *
     * @return errors over cases that have a measured minimum and are predicted cyclic
     */
    public ErrorStatistics getMinimumPressure() {
      return minimumPressure;
    }

    /**
     * Get the cyclic against steady confusion matrix.
     *
     * @return matrix in which a true positive is a measured cyclic case predicted cyclic; transition and unstable
     * oscillation cases are counted separately and unclassified cases are left out
     */
    public ConfusionMatrix getConfusionMatrix() {
      return confusionMatrix;
    }

    /**
     * Format the aggregate as markdown list items.
     *
     * @return markdown text, one line per quantity that has data
     */
    public String toMarkdown() {
      StringBuilder text = new StringBuilder();
      text.append(String.format(Locale.ROOT, "- cases %d, failed runs %d, cyclic if swing >= %.0f %% of riser head%n",
          caseCount, failedCount, 100.0 * cyclicAmplitudeFraction));
      appendLine(text, "period", period);
      if (referencePeriod.getCount() > 0) {
        appendLine(text, "period on the cases covered by the source's model", periodOnReferenceCases);
        appendLine(text, "period of the source's model on those cases", referencePeriod);
      }
      appendLine(text, "swing", amplitude);
      if (referenceAmplitude.getCount() > 0) {
        appendLine(text, "swing on the cases covered by the source's model", amplitudeOnReferenceCases);
        appendLine(text, "swing of the source's model on those cases", referenceAmplitude);
      }
      appendLine(text, "cycle maximum", maximumPressure);
      appendLine(text, "cycle minimum", minimumPressure);
      if (confusionMatrix.getScoredCount() + confusionMatrix.getTransitionCount() > 0) {
        text.append(String.format(Locale.ROOT,
            "- cyclic/steady: cyclic predicted cyclic %d, cyclic predicted steady %d, steady predicted cyclic %d,"
                + " steady predicted steady %d; transition predicted cyclic %d, transition predicted steady %d%n",
            confusionMatrix.getTruePositive(), confusionMatrix.getFalseNegative(), confusionMatrix.getFalsePositive(),
            confusionMatrix.getTrueNegative(), confusionMatrix.getTransitionPredictedSevere(),
            confusionMatrix.getTransitionPredictedStable()));
      }
      return text.toString();
    }

    /**
     * Append one statistics line when there is data.
     *
     * @param text target text
     * @param label quantity name
     * @param statistics statistics to print
     */
    private static void appendLine(StringBuilder text, String label, ErrorStatistics statistics) {
      if (statistics.getCount() > 0) {
        text.append("- ").append(label).append(": ").append(statistics.toSummary()).append(System.lineSeparator());
      }
    }
  }

  // ------------------------------------------------------------------ readers

  /**
   * Read the Tengesdal (2002) severe-slugging cycles without bypass.
   *
   * @param csvPath path of {@code tengesdal_2002_cycles.csv}
   * @return immutable list of cases with the measured period and inlet-pressure extremes
   * @throws IOException if the file cannot be read
   */
  public static List<CaseDefinition> readTengesdalCycles(Path csvPath) throws IOException {
    Table table = Table.read(csvPath);
    List<CaseDefinition> cases = new ArrayList<CaseDefinition>();
    for (int row = 0; row < table.size(); row++) {
      double maximum = table.number(row, "p_max_pa");
      double minimum = table.number(row, "p_min_pa");
      cases.add(new CaseDefinition("tengesdal_2002_cycles", table.text(row, "case_id"),
          Facility.tengesdal(table.number(row, "inclination_deg")), table.number(row, "vsl_m_s"),
          table.number(row, "vsg_std_m_s"), ObservedBehaviour.CYCLIC, PressureSignal.INLET,
          table.number(row, "period_s"), maximum, minimum, maximum - minimum, Double.NaN, Double.NaN,
          table.text(row, "figure")));
    }
    return Collections.unmodifiableList(cases);
  }

  /**
   * Read the Tengesdal (2002) Table 4-3 inlet-pressure fluctuations without bypass.
   *
   * @param csvPath path of {@code tengesdal_2002_pressure_amplitudes.csv}
   * @return immutable list of cases with the measured swing; the observed behaviour is unclassified
   * @throws IOException if the file cannot be read
   */
  public static List<CaseDefinition> readTengesdalAmplitudes(Path csvPath) throws IOException {
    Table table = Table.read(csvPath);
    List<CaseDefinition> cases = new ArrayList<CaseDefinition>();
    for (int row = 0; row < table.size(); row++) {
      cases.add(new CaseDefinition("tengesdal_2002_table_4_3", table.text(row, "case_id"),
          Facility.tengesdal(table.number(row, "inclination_deg")), table.number(row, "vsl_m_s"),
          table.number(row, "vsg_std_m_s"), ObservedBehaviour.UNCLASSIFIED, PressureSignal.INLET, Double.NaN,
          Double.NaN, Double.NaN, table.number(row, "dp_no_bypass_pa"), Double.NaN, Double.NaN, "Table 4-3"));
    }
    return Collections.unmodifiableList(cases);
  }

  /**
   * Read the Tengesdal (2002) flow-pattern maps at -1, -3 and -5 degrees.
   *
   * @param csvPath path of {@code tengesdal_2002_flow_maps.csv}
   * @return immutable list of cases; severe slugging is cyclic, stable is steady, and rows without a symbol in the
   * figure are unclassified
   * @throws IOException if the file cannot be read
   */
  public static List<CaseDefinition> readTengesdalFlowMaps(Path csvPath) throws IOException {
    Table table = Table.read(csvPath);
    List<CaseDefinition> cases = new ArrayList<CaseDefinition>();
    for (int row = 0; row < table.size(); row++) {
      cases.add(new CaseDefinition(table.text(row, "case"), "run" + table.text(row, "run"),
          Facility.tengesdal(table.number(row, "inclination_deg")), table.number(row, "vsl_m_s"),
          table.number(row, "vsg_std_m_s"), parseBehaviour(table.text(row, "observed_regime")), PressureSignal.INLET,
          Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, table.text(row, "note")));
    }
    return Collections.unmodifiableList(cases);
  }

  /**
   * Read the Taitel et al. (1990) cycle times of Tables 1 to 3.
   *
   * @param csvPath path of {@code taitel_1990_cycle_times.csv}
   * @return immutable list of cases with the measured cycle time and the cycle time of Taitel's own model
   * @throws IOException if the file cannot be read
   */
  public static List<CaseDefinition> readTaitelCycleTimes(Path csvPath) throws IOException {
    Table table = Table.read(csvPath);
    List<CaseDefinition> cases = new ArrayList<CaseDefinition>();
    for (int row = 0; row < table.size(); row++) {
      cases.add(new CaseDefinition("taitel_1990_table_" + table.text(row, "table"), table.text(row, "case_id"),
          Facility.taitel(table.number(row, "buffer_length_m")), table.number(row, "vsl_m_s"),
          table.number(row, "vsg_std_m_s"), parseBehaviour(table.text(row, "observed_regime")),
          PressureSignal.RISER_BASE, table.number(row, "period_s"), Double.NaN, Double.NaN, Double.NaN,
          table.number(row, "model_period_s"), Double.NaN, table.text(row, "observed_type")));
    }
    return Collections.unmodifiableList(cases);
  }

  /**
   * Read the Jansen et al. (1996) Table 1 runs with a riser-top choke.
   *
   * @param csvPath path of {@code jansen_1996_choking.csv}
   * @return immutable list of cases with the measured cycle time and the cycle time of the authors' model
   * @throws IOException if the file cannot be read
   */
  public static List<CaseDefinition> readJansenChoking(Path csvPath) throws IOException {
    return readJansen(csvPath, "jansen_1996_choking", Facility.jansenChoke());
  }

  /**
   * Read the Jansen et al. (1996) Table 2 runs with riser-base gas lift.
   *
   * @param csvPath path of {@code jansen_1996_gas_lift.csv}
   * @return immutable list of cases with the measured cycle time and the cycle time of the authors' model
   * @throws IOException if the file cannot be read
   */
  public static List<CaseDefinition> readJansenGasLift(Path csvPath) throws IOException {
    return readJansen(csvPath, "jansen_1996_gas_lift", Facility.jansenGasLift());
  }

  /**
   * Read one Jansen et al. (1996) table.
   *
   * @param csvPath path of the CSV file
   * @param dataSet data set name
   * @param facility facility of the table
   * @return immutable list of cases
   * @throws IOException if the file cannot be read
   */
  private static List<CaseDefinition> readJansen(Path csvPath, String dataSet, Facility facility) throws IOException {
    Table table = Table.read(csvPath);
    List<CaseDefinition> cases = new ArrayList<CaseDefinition>();
    for (int row = 0; row < table.size(); row++) {
      cases.add(new CaseDefinition(dataSet, table.text(row, "case_id"), facility, table.number(row, "vsl_m_s"),
          table.number(row, "vsg_std_m_s"), parseBehaviour(table.text(row, "observed_regime")),
          PressureSignal.RISER_BASE, table.number(row, "period_s"), Double.NaN, Double.NaN, Double.NaN,
          table.number(row, "model_period_s"), Double.NaN, table.text(row, "observed_type")));
    }
    return Collections.unmodifiableList(cases);
  }

  /**
   * Read Table 7.1 of Malekzadeh et al. (2012).
   *
   * @param csvPath path of {@code malekzadeh_2012_table_7_1.csv}
   * @return immutable list of cases with the measured period and riser pressure difference and the OLGA values printed
   * in the source as the reference model
   * @throws IOException if the file cannot be read
   */
  public static List<CaseDefinition> readMalekzadehTable71(Path csvPath) throws IOException {
    Table table = Table.read(csvPath);
    Facility facility = Facility.malekzadeh();
    List<CaseDefinition> cases = new ArrayList<CaseDefinition>();
    for (int row = 0; row < table.size(); row++) {
      String second = table.text(row, "period_second_s");
      String note = table.text(row, "observed_type") + (second.isEmpty() ? "" : " second period " + second + " s");
      cases.add(new CaseDefinition("malekzadeh_2012_table_7_1", table.text(row, "case_id"), facility,
          table.number(row, "vsl_m_s"), table.number(row, "vsg_std_m_s"),
          parseBehaviour(table.text(row, "observed_regime")), PressureSignal.RISER_DP, table.number(row, "period_s"),
          table.number(row, "riser_dp_max_pa"), table.number(row, "riser_dp_min_pa"),
          table.number(row, "riser_dp_amplitude_pa"), table.number(row, "olga_period_s"),
          table.number(row, "olga_riser_dp_amplitude_pa"), note));
    }
    return Collections.unmodifiableList(cases);
  }

  /**
   * Read the Fabre et al. (1990) case.
   *
   * @param csvPath path of {@code fabre_1990_case.csv}
   * @return immutable list with the single case; the reference model is the drift-flux model of Malekzadeh (2012)
   * @throws IOException if the file cannot be read
   */
  public static List<CaseDefinition> readFabreCase(Path csvPath) throws IOException {
    Table table = Table.read(csvPath);
    List<CaseDefinition> cases = new ArrayList<CaseDefinition>();
    for (int row = 0; row < table.size(); row++) {
      cases.add(new CaseDefinition("fabre_1990", table.text(row, "case_id"), Facility.fabre(),
          table.number(row, "vsl_m_s"), table.number(row, "vsg_std_m_s"), ObservedBehaviour.CYCLIC,
          PressureSignal.RISER_BASE, table.number(row, "period_s"), table.number(row, "p_max_pa"),
          table.number(row, "p_min_pa"), table.number(row, "amplitude_pa"), table.number(row, "model_period_s"),
          table.number(row, "model_amplitude_pa"), "digitized"));
    }
    return Collections.unmodifiableList(cases);
  }

  /**
   * Translate a regime label of a data file.
   *
   * @param label label such as SEVERE_SLUG, CYCLIC, TRANSITION, UNSTABLE_OSCILLATION, STABLE, STEADY or UNCLASSIFIED
   * @return observed behaviour
   * @throws IllegalArgumentException if the label is unknown
   */
  private static ObservedBehaviour parseBehaviour(String label) {
    String upper = label.trim().toUpperCase(Locale.ROOT);
    if ("SEVERE_SLUG".equals(upper) || "CYCLIC".equals(upper)) {
      return ObservedBehaviour.CYCLIC;
    }
    if ("TRANSITION".equals(upper) || "UNSTABLE_OSCILLATION".equals(upper)) {
      return ObservedBehaviour.TRANSITION;
    }
    if ("STABLE".equals(upper) || "STEADY".equals(upper)) {
      return ObservedBehaviour.STEADY;
    }
    if ("UNCLASSIFIED".equals(upper) || upper.isEmpty()) {
      return ObservedBehaviour.UNCLASSIFIED;
    }
    throw new IllegalArgumentException("unknown regime label: " + label);
  }

  /** Comma-separated table with a header row; fields must not contain commas. */
  private static final class Table {
    private final Map<String, Integer> columns;
    private final List<String[]> rows;
    private final String source;

    /**
     * Create a table.
     *
     * @param columns column index by lower-case name
     * @param rows data rows
     * @param source file name for error messages
     */
    private Table(Map<String, Integer> columns, List<String[]> rows, String source) {
      this.columns = columns;
      this.rows = rows;
      this.source = source;
    }

    /**
     * Read a table from a UTF-8 file. Empty lines and lines starting with a hash are skipped.
     *
     * @param csvPath file to read
     * @return the table
     * @throws IOException if the file cannot be read
     * @throws IllegalArgumentException if the file has no header
     */
    private static Table read(Path csvPath) throws IOException {
      List<String> lines = Files.readAllLines(csvPath, StandardCharsets.UTF_8);
      Map<String, Integer> columns = new HashMap<String, Integer>();
      List<String[]> rows = new ArrayList<String[]>();
      boolean headerRead = false;
      for (String line : lines) {
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("#")) {
          continue;
        }
        String[] fields = trimmed.split(",", -1);
        if (!headerRead) {
          for (int i = 0; i < fields.length; i++) {
            columns.put(fields[i].trim().toLowerCase(Locale.ROOT), i);
          }
          headerRead = true;
        } else {
          rows.add(fields);
        }
      }
      if (!headerRead) {
        throw new IllegalArgumentException("no header in " + csvPath);
      }
      return new Table(columns, rows, String.valueOf(csvPath.getFileName()));
    }

    /**
     * Get the number of data rows.
     *
     * @return number of data rows
     */
    private int size() {
      return rows.size();
    }

    /**
     * Get a text field.
     *
     * @param row data row index
     * @param column column name
     * @return trimmed field, or an empty string if the row is shorter than the header
     * @throws IllegalArgumentException if the column does not exist
     */
    private String text(int row, String column) {
      Integer index = columns.get(column);
      if (index == null) {
        throw new IllegalArgumentException("column " + column + " is missing in " + source);
      }
      String[] fields = rows.get(row);
      return index < fields.length ? fields[index].trim() : "";
    }

    /**
     * Get a numeric field.
     *
     * @param row data row index
     * @param column column name
     * @return value, or NaN for an empty field
     * @throws IllegalArgumentException if the column does not exist or the field is not a number
     */
    private double number(int row, String column) {
      String field = text(row, column);
      if (field.isEmpty()) {
        return Double.NaN;
      }
      try {
        return Double.parseDouble(field);
      } catch (NumberFormatException ex) {
        throw new IllegalArgumentException(
            "column " + column + " of data row " + (row + 1) + " in " + source + " is not a number: " + field, ex);
      }
    }
  }

  // ------------------------------------------------------------------ simulation

  /**
   * Build the solver mesh of a facility.
   *
   * @param facility facility
   * @param cellLengthM largest cell length in m
   * @return mesh with every flowline bend and the riser base on a cell face
   */
  public static SluggingPipeGeometry buildGeometry(Facility facility, double cellLengthM) {
    double[] lengths = facility.getFlowlineLengthsM();
    double[] inclinations = facility.getFlowlineInclinationsDeg();
    double[] distance = new double[lengths.length + 2];
    double[] elevation = new double[lengths.length + 2];
    for (int segment = 0; segment < lengths.length; segment++) {
      distance[segment + 1] = distance[segment] + lengths[segment];
      elevation[segment + 1] = elevation[segment] + lengths[segment] * Math.sin(Math.toRadians(inclinations[segment]));
    }
    distance[lengths.length + 1] = distance[lengths.length] + facility.getRiserHeightM();
    elevation[lengths.length + 1] = elevation[lengths.length] + facility.getRiserHeightM();
    return SluggingPipeGeometry.fromProfile(distance, elevation, facility.getDiameterM(), cellLengthM)
        .withRoughness(SMOOTH_PIPE_ROUGHNESS_M);
  }

  /**
   * Create and initialize the solver of a case.
   *
   * <p>
   * The run starts at rest with a liquid holdup of 0.3 in the flowline and 0.5 in the riser and the matching
   * hydrostatic pressure.
   * </p>
   *
   * @param definition case to simulate
   * @param cellLengthM largest cell length in m
   * @return initialized solver
   */
  public static TwoFluidSluggingSolver createSolver(CaseDefinition definition, double cellLengthM) {
    Facility facility = definition.getFacility();
    SluggingPipeGeometry geometry = buildGeometry(facility, cellLengthM);
    ConstantSluggingFluid fluid = ConstantSluggingFluid.airAndLiquid(facility.getTemperatureK(),
        facility.getLiquidDensityKgM3(), facility.getLiquidViscosityPaS());
    TwoFluidSluggingSolver solver = new TwoFluidSluggingSolver(geometry, fluid);
    double area = geometry.getArea();
    double gasRate = definition.getGasStandardSuperficialVelocityMPerS() * area * facility.getGasStandardDensityKgM3();
    double liquidRate = definition.getLiquidSuperficialVelocityMPerS() * area * facility.getLiquidDensityKgM3();
    solver.setInletMassFlowRates(gasRate, liquidRate, 0.0);
    solver.setOutletPressure(facility.getSeparatorPressurePa());
    solver.setUpstreamGasVolume(facility.getUpstreamGasVolumeM3());
    solver.setOutletChokeLossCoefficient(facility.getChokeLossCoefficient());
    int riserBase = geometry.getRiserBaseCell();
    if (facility.getGasLiftStandardVelocityMPerS() > 0.0) {
      solver.setGasLift(riserBase,
          facility.getGasLiftStandardVelocityMPerS() * area * facility.getGasStandardDensityKgM3());
    }
    int cells = geometry.getNumberOfCells();
    double[] startPressure = new double[cells];
    double[] oilHoldup = new double[cells];
    double[] waterHoldup = new double[cells];
    double head = 0.0;
    for (int cell = cells - 1; cell >= 0; cell--) {
      if (cell >= riserBase) {
        head += INITIAL_RISER_HOLDUP * facility.getLiquidDensityKgM3() * SlugFlowClosures.GRAVITY
            * geometry.getCellLength(cell);
      }
      startPressure[cell] = facility.getSeparatorPressurePa() + head;
      oilHoldup[cell] = cell >= riserBase ? INITIAL_RISER_HOLDUP : INITIAL_FLOWLINE_HOLDUP;
    }
    solver.initializeFromProfiles(startPressure, oilHoldup, waterHoldup);
    return solver;
  }

  /**
   * Simulate one case and extract its cycle.
   *
   * <p>
   * The first {@link #SETTLING_FRACTION} of the run is discarded. The cycle is detected on the pressure signal of the
   * case. The riser-base pressure is the pressure of the last flowline cell. The riser-top pressure is the pressure of
   * the last cell minus the liquid head of the upper half of that cell. A solver that gives up is reported as a failed
   * prediction, not as an exception.
   * </p>
   *
   * @param definition case to simulate
   * @param cellLengthM largest cell length in m
   * @param simulatedSeconds simulated time in s
   * @return prediction with the period, the pressure extremes, the blocked-time fraction and the solver statistics
   * @throws IllegalArgumentException if the cell length or the simulated time is not positive and finite
   */
  public static Prediction simulate(CaseDefinition definition, double cellLengthM, double simulatedSeconds) {
    if (!(cellLengthM > 0.0) || !(simulatedSeconds > 0.0) || Double.isInfinite(cellLengthM)
        || Double.isInfinite(simulatedSeconds)) {
      throw new IllegalArgumentException("cell length and simulated time must be positive and finite");
    }
    TwoFluidSluggingSolver solver = createSolver(definition, cellLengthM);
    SluggingPipeGeometry geometry = solver.getGeometry();
    int riserBase = geometry.getRiserBaseCell();
    int lastCell = geometry.getNumberOfCells() - 1;
    double inletGasRate = definition.getGasStandardSuperficialVelocityMPerS() * geometry.getArea()
        * definition.getFacility().getGasStandardDensityKgM3();
    double liquidDensity = definition.getFacility().getLiquidDensityKgM3();
    double sampleInterval = Math.max(0.02, Math.min(0.5, simulatedSeconds / 4000.0));
    int samples = (int) Math.ceil(simulatedSeconds / sampleInterval - 1.0e-9);
    double settledStart = SETTLING_FRACTION * simulatedSeconds;
    List<double[]> settled = new ArrayList<double[]>();
    int blocked = 0;
    double penetration = 0.0;
    try {
      for (int sample = 0; sample < samples; sample++) {
        solver.advance(sampleInterval);
        if (solver.getTime() < settledStart) {
          continue;
        }
        double base = solver.getPressure(riserBase - 1);
        double top = solver.getPressure(lastCell)
            - solver.getLiquidHoldup(lastCell) * liquidDensity * SlugFlowClosures.GRAVITY * 0.5
                * (geometry.getFaceElevation(lastCell + 1) - geometry.getFaceElevation(lastCell));
        settled.add(new double[] {solver.getTime(), solver.getPressure(0), base, base - top});
        if (solver.getGasMassRateAtFace(riserBase) < BLOCKED_GAS_RATE_FRACTION * inletGasRate) {
          blocked++;
        }
        penetration = Math.max(penetration, solver.getLiquidPenetrationLength(riserBase));
      }
    } catch (IllegalStateException ex) {
      return Prediction.failure(ex.getMessage(), solver.getTime(), cellLengthM, definition);
    }
    if (settled.size() < 3) {
      return Prediction.failure("too few samples in the settled window", solver.getTime(), cellLengthM, definition);
    }
    int count = settled.size();
    double[] time = new double[count];
    double[][] signals = new double[PressureSignal.values().length][count];
    for (int i = 0; i < count; i++) {
      double[] row = settled.get(i);
      time[i] = row[0];
      for (int signal = 0; signal < signals.length; signal++) {
        signals[signal][i] = row[signal + 1];
      }
    }
    int[] starts = findCycleStarts(signals[definition.getPressureSignal().ordinal()]);
    int cycles = Math.max(0, starts.length - 1);
    double period = Double.NaN;
    double spread = Double.NaN;
    if (cycles > 0) {
      period = (time[starts[cycles]] - time[starts[0]]) / cycles;
      double shortest = Double.MAX_VALUE;
      double longest = 0.0;
      for (int cycle = 0; cycle < cycles; cycle++) {
        double interval = time[starts[cycle + 1]] - time[starts[cycle]];
        shortest = Math.min(shortest, interval);
        longest = Math.max(longest, interval);
      }
      spread = (longest - shortest) / period;
    }
    double[] maximum = new double[signals.length];
    double[] minimum = new double[signals.length];
    for (int signal = 0; signal < signals.length; signal++) {
      double[] extremes = cycleExtremes(signals[signal], starts);
      maximum[signal] = extremes[0];
      minimum[signal] = extremes[1];
    }
    LimitCycleMetrics metrics = TwoFluidBenchmarkMetrics.analyzeLimitCycle(time,
        signals[definition.getPressureSignal().ordinal()], settledStart);
    double[] residuals = solver.getMassBalanceResidualsKg();
    double residual = Math.max(Math.abs(residuals[0]), Math.max(Math.abs(residuals[1]), Math.abs(residuals[2])));
    return new Prediction(false, "", solver.getTime(), cellLengthM, definition.getFacility().getRiserLiquidHeadPa(),
        definition.getPressureSignal(), period, spread, metrics.getPeriodSeconds(), cycles, maximum, minimum,
        (double) blocked / count, penetration, solver.getAcceptedSteps(), solver.getRejectedSteps(), residual,
        solver.getMaximumVolumeError());
  }

  /**
   * Find the samples at which a cycle starts.
   *
   * <p>
   * A cycle starts where the signal rises above the middle of its range plus 15 percent of the range, after having been
   * below the middle minus 15 percent of the range. The same rule is used for the measured traces.
   * </p>
   *
   * @param signal sampled signal
   * @return indices of the cycle starts, in increasing order; empty for a constant signal
   */
  public static int[] findCycleStarts(double[] signal) {
    double lowest = Double.MAX_VALUE;
    double highest = -Double.MAX_VALUE;
    for (double value : signal) {
      lowest = Math.min(lowest, value);
      highest = Math.max(highest, value);
    }
    double middle = 0.5 * (lowest + highest);
    double band = HYSTERESIS_FRACTION * (highest - lowest);
    List<Integer> starts = new ArrayList<Integer>();
    if (band > 0.0) {
      boolean high = signal[0] > middle;
      for (int i = 1; i < signal.length; i++) {
        if (!high && signal[i] > middle + band) {
          high = true;
          starts.add(i);
        } else if (high && signal[i] < middle - band) {
          high = false;
        }
      }
    }
    int[] result = new int[starts.size()];
    for (int i = 0; i < result.length; i++) {
      result[i] = starts.get(i);
    }
    return result;
  }

  /**
   * Cycle maximum and minimum of a signal.
   *
   * @param signal sampled signal
   * @param starts indices of the cycle starts
   * @return median of the maxima and median of the minima of the complete cycles; the maximum and minimum of the whole
   * signal when there is no complete cycle
   */
  private static double[] cycleExtremes(double[] signal, int[] starts) {
    int cycles = starts.length - 1;
    if (cycles < 1) {
      double lowest = Double.MAX_VALUE;
      double highest = -Double.MAX_VALUE;
      for (double value : signal) {
        lowest = Math.min(lowest, value);
        highest = Math.max(highest, value);
      }
      return new double[] {highest, lowest};
    }
    double[] maxima = new double[cycles];
    double[] minima = new double[cycles];
    for (int cycle = 0; cycle < cycles; cycle++) {
      double lowest = Double.MAX_VALUE;
      double highest = -Double.MAX_VALUE;
      for (int i = starts[cycle]; i < starts[cycle + 1]; i++) {
        lowest = Math.min(lowest, signal[i]);
        highest = Math.max(highest, signal[i]);
      }
      maxima[cycle] = highest;
      minima[cycle] = lowest;
    }
    return new double[] {median(maxima), median(minima)};
  }

  /**
   * Median of an array.
   *
   * @param values values; the array is not modified
   * @return median
   */
  private static double median(double[] values) {
    double[] sorted = values.clone();
    Arrays.sort(sorted);
    int middle = sorted.length / 2;
    return sorted.length % 2 == 1 ? sorted[middle] : 0.5 * (sorted[middle - 1] + sorted[middle]);
  }

  // ------------------------------------------------------------------ aggregation

  /**
   * Relative error of a value.
   *
   * @param value predicted value
   * @param reference measured value
   * @return value minus reference divided by the reference, or NaN if either is NaN or the reference is zero
   */
  public static double relativeError(double value, double reference) {
    if (Double.isNaN(value) || Double.isNaN(reference) || reference == 0.0) {
      return Double.NaN;
    }
    return (value - reference) / reference;
  }

  /**
   * Simulate a list of cases.
   *
   * @param cases cases to simulate
   * @param cellLengthM largest cell length in m
   * @param simulatedSeconds simulated time of each case in s
   * @return one comparison per case, in the same order
   */
  public static List<Comparison> simulateAll(List<CaseDefinition> cases, double cellLengthM, double simulatedSeconds) {
    List<Comparison> comparisons = new ArrayList<Comparison>();
    for (CaseDefinition definition : cases) {
      comparisons.add(new Comparison(definition, simulate(definition, cellLengthM, simulatedSeconds)));
    }
    return comparisons;
  }

  /**
   * Simulated time that covers a number of cycles.
   *
   * @param definition case with a measured period
   * @param cycles number of measured periods to simulate after the settling time
   * @param minimumSeconds shortest simulated time in s
   * @param maximumSeconds longest simulated time in s
   * @return simulated time in s; the longest time when the case has no measured period
   */
  public static double simulatedTimeFor(CaseDefinition definition, double cycles, double minimumSeconds,
      double maximumSeconds) {
    double period = definition.getMeasuredPeriodSeconds();
    if (Double.isNaN(period) || !(period > 0.0)) {
      return maximumSeconds;
    }
    return Math.max(minimumSeconds, Math.min(maximumSeconds, cycles * period / (1.0 - SETTLING_FRACTION)));
  }

  /**
   * Aggregate the errors of a set of comparisons.
   *
   * <p>
   * Period and pressure-extreme errors are taken over the cases that have the measured value and are predicted cyclic.
   * Swing errors are taken over all completed cases with a measured swing. A measured cyclic case that is predicted
   * steady is counted in the confusion matrix, not in the period statistics.
   * </p>
   *
   * @param comparisons comparisons to aggregate
   * @param cyclicAmplitudeFraction smallest swing, as a fraction of the riser liquid head, of a predicted cyclic case
   * @return aggregate statistics
   * @throws IllegalArgumentException if the list is null
   */
  public static AggregateStatistics aggregate(List<Comparison> comparisons, double cyclicAmplitudeFraction) {
    if (comparisons == null) {
      throw new IllegalArgumentException("comparisons are required");
    }
    List<Double> period = new ArrayList<Double>();
    List<Double> periodCommon = new ArrayList<Double>();
    List<Double> referencePeriod = new ArrayList<Double>();
    List<Double> amplitude = new ArrayList<Double>();
    List<Double> amplitudeCommon = new ArrayList<Double>();
    List<Double> referenceAmplitude = new ArrayList<Double>();
    List<Double> maximum = new ArrayList<Double>();
    List<Double> minimum = new ArrayList<Double>();
    int failed = 0;
    for (Comparison comparison : comparisons) {
      Prediction prediction = comparison.getPrediction();
      if (prediction.isFailed()) {
        failed++;
        continue;
      }
      if (prediction.isCyclic(cyclicAmplitudeFraction)) {
        double periodError = comparison.getPeriodError();
        period.add(periodError);
        if (!Double.isNaN(periodError) && !Double.isNaN(comparison.getReferencePeriodError())) {
          periodCommon.add(periodError);
          referencePeriod.add(comparison.getReferencePeriodError());
        }
        maximum.add(comparison.getMaximumPressureError());
        minimum.add(comparison.getMinimumPressureError());
      }
      double amplitudeError = comparison.getAmplitudeError();
      amplitude.add(amplitudeError);
      if (!Double.isNaN(amplitudeError) && !Double.isNaN(comparison.getReferenceAmplitudeError())) {
        amplitudeCommon.add(amplitudeError);
        referenceAmplitude.add(comparison.getReferenceAmplitudeError());
      }
    }
    return new AggregateStatistics(comparisons.size(), failed, cyclicAmplitudeFraction, new ErrorStatistics(period),
        new ErrorStatistics(periodCommon), new ErrorStatistics(referencePeriod), new ErrorStatistics(amplitude),
        new ErrorStatistics(amplitudeCommon), new ErrorStatistics(referenceAmplitude), new ErrorStatistics(maximum),
        new ErrorStatistics(minimum), confusionMatrix(comparisons, cyclicAmplitudeFraction));
  }

  /**
   * Cyclic against steady confusion matrix of a set of comparisons.
   *
   * <p>
   * The matrix is built with
   * {@link SevereSluggingBenchmarkHarness#compare(List, SevereSluggingBenchmarkHarness.Classifier)}: a measured cyclic
   * case is a severe-slug observation, a measured steady case a stable observation, and transition or
   * unstable-oscillation cases are counted separately. Unclassified cases are left out. A failed simulation counts as
   * predicted steady.
   * </p>
   *
   * @param comparisons comparisons to classify
   * @param cyclicAmplitudeFraction smallest swing, as a fraction of the riser liquid head, of a predicted cyclic case
   * @return confusion matrix with cyclic as the positive class
   */
  public static ConfusionMatrix confusionMatrix(List<Comparison> comparisons, final double cyclicAmplitudeFraction) {
    return confusionMatrix(comparisons, cyclicAmplitudeFraction, true);
  }

  /**
   * Severe-slugging against stable confusion matrix of a flow map, scored on the pressure swing alone.
   *
   * <p>
   * A case is predicted severe when its swing over the settled window is at least the given fraction of the riser
   * liquid head, whether or not two cycles completed in the simulated time. Use it for flow maps simulated for one
   * fixed time, where the slowest severe-slugging cycles complete fewer than two periods.
   * </p>
   *
   * @param comparisons comparisons to classify
   * @param severeAmplitudeFraction smallest swing, as a fraction of the riser liquid head, of a predicted severe case
   * @return confusion matrix with severe slugging as the positive class
   */
  public static ConfusionMatrix swingConfusionMatrix(List<Comparison> comparisons, double severeAmplitudeFraction) {
    return confusionMatrix(comparisons, severeAmplitudeFraction, false);
  }

  /**
   * Confusion matrix of a set of comparisons.
   *
   * @param comparisons comparisons to classify
   * @param amplitudeFraction smallest swing, as a fraction of the riser liquid head, of the positive class
   * @param requireCycles whether a positive prediction also needs two completed cycles
   * @return confusion matrix
   */
  private static ConfusionMatrix confusionMatrix(List<Comparison> comparisons, final double amplitudeFraction,
      final boolean requireCycles) {
    List<FlowMapPoint> points = new ArrayList<FlowMapPoint>();
    final List<Comparison> scored = new ArrayList<Comparison>();
    for (Comparison comparison : comparisons) {
      CaseDefinition definition = comparison.getDefinition();
      SevereSluggingBenchmarkHarness.ObservedRegime regime;
      switch (definition.getObservedBehaviour()) {
      case CYCLIC:
        regime = SevereSluggingBenchmarkHarness.ObservedRegime.SEVERE_SLUG;
        break;
      case TRANSITION:
        regime = SevereSluggingBenchmarkHarness.ObservedRegime.TRANSITION;
        break;
      case STEADY:
        regime = SevereSluggingBenchmarkHarness.ObservedRegime.STABLE;
        break;
      default:
        continue;
      }
      points.add(new FlowMapPoint(definition.getCaseId(), scored.size(), definition.getLiquidSuperficialVelocityMPerS(),
          definition.getGasStandardSuperficialVelocityMPerS(), 0.0, 0.0, regime, "", definition.getDataSet()));
      scored.add(comparison);
    }
    return SevereSluggingBenchmarkHarness.compare(points, new SevereSluggingBenchmarkHarness.Classifier() {
      /** {@inheritDoc} */
      @Override
      public SevereSluggingBenchmarkHarness.Prediction classify(FlowMapPoint point) {
        Prediction prediction = scored.get(point.getRunNumber()).getPrediction();
        boolean positive = requireCycles ? prediction.isCyclic(amplitudeFraction)
            : prediction.hasSwing(amplitudeFraction);
        return positive ? SevereSluggingBenchmarkHarness.Prediction.SEVERE_SLUG
            : SevereSluggingBenchmarkHarness.Prediction.STABLE;
      }
    });
  }

  /**
   * Format a set of comparisons as a markdown table with one row per case.
   *
   * @param comparisons comparisons to print
   * @param cyclicAmplitudeFraction smallest swing, as a fraction of the riser liquid head, of a predicted cyclic case
   * @return markdown table; pressures in kPa, missing values as a dash
   */
  public static String toMarkdownTable(List<Comparison> comparisons, double cyclicAmplitudeFraction) {
    StringBuilder text = new StringBuilder();
    String newline = System.lineSeparator();
    text.append("| case | vsl m/s | vsg m/s | observed | T meas s | T pred s | T err % | T ref s | swing meas kPa"
        + " | swing pred kPa | swing err % | max meas kPa | max pred kPa | min meas kPa | min pred kPa | blocked"
        + " | cycles | predicted |").append(newline);
    text.append("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|").append(newline);
    for (Comparison comparison : comparisons) {
      CaseDefinition definition = comparison.getDefinition();
      Prediction prediction = comparison.getPrediction();
      PressureSignal signal = definition.getPressureSignal();
      boolean cyclic = prediction.isCyclic(cyclicAmplitudeFraction);
      String predicted = prediction.isFailed() ? "FAILED at " + number(prediction.getSimulatedSeconds(), 1.0, 1) + " s"
          : cyclic ? "cyclic" : "steady";
      text.append("| ").append(definition.getCaseId());
      text.append(" | ").append(number(definition.getLiquidSuperficialVelocityMPerS(), 1.0, 3));
      text.append(" | ").append(number(definition.getGasStandardSuperficialVelocityMPerS(), 1.0, 3));
      text.append(" | ").append(definition.getObservedBehaviour().name().toLowerCase(Locale.ROOT));
      text.append(" | ").append(number(definition.getMeasuredPeriodSeconds(), 1.0, 1));
      text.append(" | ").append(cyclic ? number(prediction.getPeriodSeconds(), 1.0, 1) : "-");
      text.append(" | ").append(cyclic ? signed(comparison.getPeriodError()) : "-");
      text.append(" | ").append(number(definition.getReferencePeriodSeconds(), 1.0, 1));
      text.append(" | ").append(number(definition.getMeasuredAmplitudePa(), 1.0e-3, 1));
      text.append(" | ").append(number(prediction.getAmplitudePa(), 1.0e-3, 1));
      text.append(" | ").append(signed(comparison.getAmplitudeError()));
      text.append(" | ").append(number(definition.getMeasuredMaximumPressurePa(), 1.0e-3, 1));
      text.append(" | ").append(number(prediction.getMaximumPressurePa(signal), 1.0e-3, 1));
      text.append(" | ").append(number(definition.getMeasuredMinimumPressurePa(), 1.0e-3, 1));
      text.append(" | ").append(number(prediction.getMinimumPressurePa(signal), 1.0e-3, 1));
      text.append(" | ").append(number(prediction.getBlockedTimeFraction(), 1.0, 2));
      text.append(" | ").append(prediction.getCompleteCycles());
      text.append(" | ").append(predicted).append(" |").append(newline);
    }
    return text.toString();
  }

  /**
   * Format a number for a report.
   *
   * @param value value
   * @param scale factor applied before printing
   * @param decimals number of decimals
   * @return formatted value, or a dash for NaN
   */
  private static String number(double value, double scale, int decimals) {
    if (Double.isNaN(value)) {
      return "-";
    }
    return String.format(Locale.ROOT, "%." + decimals + "f", value * scale);
  }

  /**
   * Format a relative error as a signed percentage.
   *
   * @param fraction relative error as a fraction
   * @return signed percentage without decimals, or a dash for NaN
   */
  private static String signed(double fraction) {
    if (Double.isNaN(fraction)) {
      return "-";
    }
    return String.format(Locale.ROOT, "%+.0f", 100.0 * fraction);
  }
}

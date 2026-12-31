package neqsim.process.equipment.compressor;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.mechanicaldesign.valve.ControlValveGasSizing_IEC_60534_2_1;
import neqsim.thermo.system.SystemInterface;

/**
 * Sizes the anti-surge (recycle) valve of a charted {@link Compressor}.
 *
 * <p>
 * The valve must be able to pass the whole compressor flow at the surge line with the discharge blocked. The surge
 * flow, the discharge pressure and the gas density all change with speed, so the largest coefficient is not always
 * needed at the highest speed. This class therefore runs a copy of the compressor at the surge point of every speed
 * line in its chart and sizes the valve for each point with the compressible-flow equation of IEC 60534-2-1 (including
 * choked flow) in {@link ControlValveGasSizing_IEC_60534_2_1}. The compressor itself is not changed.
 * </p>
 *
 * <p>
 * The design coefficient is the largest surge-point coefficient times a capacity factor. The factor gives the valve the
 * reserve that is needed to move the operating point away from surge while the discharge system depressurises. Factors
 * of about 1.8 to 2.2 are common practice; a much larger valve controls poorly at small openings and can drive the
 * compressor into choke.
 * </p>
 *
 * <p>
 * Limits: this is a steady-state sizing at the surge points. It does not replace a dynamic trip study with real piping
 * volumes, valve stroke and rotor rundown.
 * </p>
 *
 * <pre>{@code
 * AntiSurgeValveSizing sizing = new AntiSurgeValveSizing(compressor);
 * sizing.setValveInletTemperature(40.0, "C"); // cold recycle, taken after the aftercooler
 * AntiSurgeValveSizing.Result result = sizing.size();
 * sizing.applyTo(antiSurgeValve);
 * }</pre>
 *
 * @author neqsim
 * @version 1.0
 */
public class AntiSurgeValveSizing implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Lower end of the usual range for installed capacity relative to the surge-point coefficient. */
  public static final double MIN_CAPACITY_FACTOR = 1.8;
  /** Upper end of the usual range for installed capacity relative to the surge-point coefficient. */
  public static final double MAX_CAPACITY_FACTOR = 2.2;

  /** Compressor whose surge points define the recycle-valve requirements. */
  private final Compressor compressor;
  /** Installed valve-capacity multiplier applied to the largest surge-point coefficient. */
  private double capacityFactor = 2.0;
  /** Valve inlet temperature in K; NaN means hot recycle at the compressor discharge temperature. */
  private double valveInletTemperatureK = Double.NaN;
  /** Pressure drop between the compressor discharge and recycle-valve inlet in bar. */
  private double upstreamPressureDrop = 0.0;
  /** Pressure drop between the recycle-valve outlet and compressor suction in bar. */
  private double downstreamPressureDrop = 0.0;
  /** Assumed ratio of valve differential pressure to upstream absolute pressure. */
  private double pressureDropRatioFactor = 0.70;
  /** Maximum valve opening time used to assess the actuation requirement in seconds. */
  private double maximumOpeningTime = 2.0;

  /** Result of the most recent sizing calculation, or null before sizing. */
  private Result result;

  /**
   * Create a sizing calculation.
   *
   * @param compressor compressor with an active chart, a connected inlet stream and a completed run
   */
  public AntiSurgeValveSizing(Compressor compressor) {
    if (compressor == null) {
      throw new IllegalArgumentException("compressor cannot be null");
    }
    this.compressor = compressor;
  }

  /**
   * Size the valve over all speed lines of the compressor chart.
   *
   * @return surge-point requirements and the design coefficient
   */
  public Result size() {
    CompressorChartInterface chart = compressor.getCompressorChart();
    if (chart == null || !chart.isUseCompressorChart() || chart.getSpeeds() == null || chart.getSpeeds().length == 0) {
      throw new IllegalStateException(
          "Compressor " + compressor.getName() + " needs a chart with speed lines to size the anti-surge valve");
    }
    if (compressor.getInletStream() == null) {
      throw new IllegalStateException("Compressor " + compressor.getName() + " has no inlet stream");
    }
    List<SurgePoint> points = new ArrayList<SurgePoint>();
    for (double speed : chart.getSpeeds()) {
      points.add(evaluateSurgePoint(speed, chart.getSurgeFlowAtSpeed(speed)));
    }
    result = new Result(points, capacityFactor);
    return result;
  }

  /**
   * Run a copy of the compressor at a surge point and size the valve for the full compressor flow.
   *
   * @param speed speed in rpm
   * @param surgeFlow surge flow in actual m3/hr at the inlet
   * @return valve requirement at the surge point
   */
  private SurgePoint evaluateSurgePoint(double speed, double surgeFlow) {
    if (!Double.isFinite(surgeFlow) || surgeFlow <= 0.0) {
      throw new IllegalStateException("The chart has no valid surge flow at " + speed + " rpm");
    }
    StreamInterface suction = new Stream("surge point suction", compressor.getInletStream().getFluid().clone());
    suction.setFlowRate(surgeFlow, "m3/hr");
    suction.run();

    Compressor machine = (Compressor) compressor.copy();
    machine.setInletStream(suction);
    machine.setSolveSpeed(false);
    machine.setCalcPressureOut(true);
    machine.getAntiSurge().setActive(false); // the point must stay on the surge line, not on the control line
    machine.setSpeed(speed);
    machine.run();

    SystemInterface gas = machine.getOutletStream().getFluid().clone();
    double inletPressure = gas.getPressure("bara") - upstreamPressureDrop;
    double outletPressure = suction.getPressure("bara") + downstreamPressureDrop;
    if (!(inletPressure > outletPressure)) {
      throw new IllegalStateException("No pressure drop is left for the anti-surge valve at " + speed + " rpm");
    }
    gas.setPressure(inletPressure);
    if (Double.isFinite(valveInletTemperatureK)) {
      gas.setTemperature(valveInletTemperatureK);
    }
    Stream valveInlet = new Stream("surge point valve inlet", gas);
    valveInlet.run();
    valveInlet.getFluid().initProperties();

    ControlValveGasSizing_IEC_60534_2_1 iec = new ControlValveGasSizing_IEC_60534_2_1();
    double massFlow = suction.getFlowRate("kg/hr");
    iec.setFlowConditions(massFlow, inletPressure, outletPressure, valveInlet.getFluid().getDensity("kg/m3"));
    iec.setValveCoefficients(valveInlet.getFluid().getGamma2(), pressureDropRatioFactor, 1.0);
    iec.calcSizing();
    return new SurgePoint(speed, surgeFlow, massFlow, inletPressure, valveInlet.getTemperature("C"), outletPressure,
        iec.isChoked(), iec.getRequiredKv());
  }

  /**
   * Set the design coefficient and its xT on a valve. The valve keeps its opening and travel time.
   *
   * <p>
   * The coefficient is only valid together with the xT it was calculated with. The default xT of a
   * {@link ThrottlingValve} is that of a low-recovery choke, and choked flow through the valve would then be lower than
   * the flow it was sized for.
   * </p>
   *
   * @param valve anti-surge valve
   */
  public void applyTo(ThrottlingValve valve) {
    valve.setKv(getOrCalculateResult().getDesignKv());
    valve.getMechanicalDesign().setxT(pressureDropRatioFactor);
  }

  /**
   * Check an installed anti-surge valve against the surge-point requirement.
   *
   * @param valve installed valve with a coefficient and, for the stroke check, an opening travel time
   * @return findings; empty when the capacity and the stroke time are within the limits
   */
  public List<String> check(ThrottlingValve valve) {
    Result sizing = getOrCalculateResult();
    List<String> findings = new ArrayList<String>();
    double ratio = valve.getKv() / sizing.getSurgeKv();
    if (ratio < 1.0) {
      findings.add(String.format(java.util.Locale.ROOT,
          "Too small: fully open valve passes %.0f %% of the surge flow at %.0f rpm", ratio * 100.0,
          sizing.getGoverningPoint().getSpeed()));
    } else if (ratio < MIN_CAPACITY_FACTOR) {
      findings.add(String.format(java.util.Locale.ROOT,
          "Low reserve: capacity is %.2f times the surge-point requirement, usual minimum is %.1f", ratio,
          MIN_CAPACITY_FACTOR));
    } else if (ratio > MAX_CAPACITY_FACTOR) {
      findings.add(String.format(java.util.Locale.ROOT,
          "Oversized: capacity is %.2f times the surge-point requirement, usual maximum is %.1f", ratio,
          MAX_CAPACITY_FACTOR));
    }
    if (valve.getOpeningTravelTime() > maximumOpeningTime) {
      findings.add(String.format(java.util.Locale.ROOT, "Slow: opening time %.1f s exceeds the limit of %.1f s",
          valve.getOpeningTravelTime(), maximumOpeningTime));
    }
    return findings;
  }

  /**
   * Return the latest result, or calculate it when the valve has not been sized.
   *
   * @return sizing result
   */
  private Result getOrCalculateResult() {
    return result == null ? size() : result;
  }

  /**
   * Set installed capacity relative to the coefficient at the surge point.
   *
   * @param factor capacity factor, at least 1
   */
  public void setCapacityFactor(double factor) {
    if (!Double.isFinite(factor) || factor < 1.0) {
      throw new IllegalArgumentException("Capacity factor must be at least 1");
    }
    capacityFactor = factor;
    result = null;
  }

  /**
   * Set the gas temperature at the valve for a cold recycle taken after a cooler. Without it the valve is sized for hot
   * recycle at the discharge temperature.
   *
   * @param temperature temperature value
   * @param unit "C" or "K"
   */
  public void setValveInletTemperature(double temperature, String unit) {
    if (!"C".equals(unit) && !"K".equals(unit)) {
      throw new IllegalArgumentException("Unsupported temperature unit: " + unit);
    }
    double kelvin = "C".equals(unit) ? temperature + 273.15 : temperature;
    if (!Double.isFinite(kelvin) || kelvin <= 0.0) {
      throw new IllegalArgumentException("Valve inlet temperature must be a positive absolute temperature");
    }
    valveInletTemperatureK = kelvin;
    result = null;
  }

  /**
   * Set pressure losses in the recycle line outside the valve.
   *
   * @param upstream loss from compressor discharge to the valve, for example in the aftercooler, in bar
   * @param downstream loss from the valve to the compressor suction in bar
   */
  public void setLinePressureDrops(double upstream, double downstream) {
    if (!(upstream >= 0.0) || !(downstream >= 0.0) || !Double.isFinite(upstream + downstream)) {
      throw new IllegalArgumentException("Pressure drops must be finite and non-negative");
    }
    upstreamPressureDrop = upstream;
    downstreamPressureDrop = downstream;
    result = null;
  }

  /**
   * Set the pressure drop ratio factor xT of the valve at full opening.
   *
   * @param xt factor between 0 and 1; about 0.7 for globe valves and lower for ball and butterfly valves
   */
  public void setPressureDropRatioFactor(double xt) {
    if (!(xt > 0.0 && xt < 1.0)) {
      throw new IllegalArgumentException("xT must be between 0 and 1");
    }
    pressureDropRatioFactor = xt;
    result = null;
  }

  /**
   * Set the longest acceptable time from closed to fully open.
   *
   * @param seconds time in seconds
   */
  public void setMaximumOpeningTime(double seconds) {
    if (!Double.isFinite(seconds) || seconds <= 0.0) {
      throw new IllegalArgumentException("Opening time must be positive");
    }
    maximumOpeningTime = seconds;
  }

  /** Valve requirement at the surge point of one speed line. */
  public static class SurgePoint implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;
    /** Compressor speed at the evaluated surge point in rpm. */
    private final double speed;
    /** Compressor surge flow at the inlet in cubic metres per hour. */
    private final double surgeFlow;
    /** Compressor mass flow at the surge point in kilograms per hour. */
    private final double massFlow;
    /** Recycle-valve inlet pressure in bara. */
    private final double valveInletPressure;
    /** Recycle-valve inlet temperature in degrees Celsius. */
    private final double valveInletTemperature;
    /** Recycle-valve outlet pressure in bara. */
    private final double valveOutletPressure;
    /** Whether the recycle-valve flow is choked. */
    private final boolean choked;
    /** Required valve coefficient in metric Kv units. */
    private final double requiredKv;

    /**
     * Create a surge point.
     *
     * @param speed speed in rpm
     * @param surgeFlow inlet flow in m3/hr
     * @param massFlow mass flow in kg/hr
     * @param valveInletPressure pressure in bara
     * @param valveInletTemperature temperature in C
     * @param valveOutletPressure pressure in bara
     * @param choked true when valve flow is choked
     * @param requiredKv required Kv in m3/hr
     */
    SurgePoint(double speed, double surgeFlow, double massFlow, double valveInletPressure, double valveInletTemperature,
        double valveOutletPressure, boolean choked, double requiredKv) {
      this.speed = speed;
      this.surgeFlow = surgeFlow;
      this.massFlow = massFlow;
      this.valveInletPressure = valveInletPressure;
      this.valveInletTemperature = valveInletTemperature;
      this.valveOutletPressure = valveOutletPressure;
      this.choked = choked;
      this.requiredKv = requiredKv;
    }

    /**
     * Get compressor speed.
     *
     * @return speed in rpm
     */
    public double getSpeed() {
      return speed;
    }

    /**
     * Get surge flow.
     *
     * @return actual inlet flow in m3/hr
     */
    public double getSurgeFlow() {
      return surgeFlow;
    }

    /**
     * Get valve flow.
     *
     * @return mass flow in kg/hr
     */
    public double getMassFlow() {
      return massFlow;
    }

    /**
     * Get valve inlet pressure.
     *
     * @return pressure in bara
     */
    public double getValveInletPressure() {
      return valveInletPressure;
    }

    /**
     * Get valve inlet temperature.
     *
     * @return temperature in C
     */
    public double getValveInletTemperature() {
      return valveInletTemperature;
    }

    /**
     * Get valve outlet pressure.
     *
     * @return pressure in bara
     */
    public double getValveOutletPressure() {
      return valveOutletPressure;
    }

    /**
     * Check for choked valve flow.
     *
     * @return true when choked
     */
    public boolean isChoked() {
      return choked;
    }

    /**
     * Get the coefficient that passes the surge flow with a fully open valve.
     *
     * @return Kv in m3/hr
     */
    public double getRequiredKv() {
      return requiredKv;
    }
  }

  /** Sizing result over all speed lines. */
  public static class Result implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;
    /** US Cv per metric Kv, as used by {@link ThrottlingValve}. */
    private static final double CV_PER_KV = 1.156;
    /** Evaluated surge-point requirements, one for each speed line. */
    private final List<SurgePoint> points;
    /** Surge point that determines the largest required valve coefficient. */
    private final SurgePoint governingPoint;
    /** Capacity multiplier applied to the governing surge-point requirement. */
    private final double capacityFactor;

    /**
     * Create a result.
     *
     * @param points one point per speed line
     * @param capacityFactor design capacity relative to the surge-point requirement
     */
    Result(List<SurgePoint> points, double capacityFactor) {
      this.points = new ArrayList<SurgePoint>(points);
      this.capacityFactor = capacityFactor;
      SurgePoint largest = points.get(0);
      for (SurgePoint point : points) {
        if (point.getRequiredKv() > largest.getRequiredKv()) {
          largest = point;
        }
      }
      governingPoint = largest;
    }

    /**
     * Get all evaluated surge points.
     *
     * @return unmodifiable list, one per speed line
     */
    public List<SurgePoint> getPoints() {
      return Collections.unmodifiableList(points);
    }

    /**
     * Get the surge point that needs the largest valve.
     *
     * @return governing point
     */
    public SurgePoint getGoverningPoint() {
      return governingPoint;
    }

    /**
     * Get the largest surge-point requirement without capacity factor.
     *
     * @return Kv in m3/hr
     */
    public double getSurgeKv() {
      return governingPoint.getRequiredKv();
    }

    /**
     * Get the design coefficient including capacity factor.
     *
     * @return Kv in m3/hr
     */
    public double getDesignKv() {
      return getSurgeKv() * capacityFactor;
    }

    /**
     * Get the design coefficient including capacity factor.
     *
     * @return US Cv
     */
    public double getDesignCv() {
      return getDesignKv() * CV_PER_KV;
    }
  }
}

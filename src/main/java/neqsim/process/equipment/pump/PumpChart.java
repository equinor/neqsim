package neqsim.process.equipment.pump;

import java.util.ArrayList;
import java.util.Arrays;
import org.apache.commons.math3.analysis.polynomials.PolynomialFunction;
import org.apache.commons.math3.fitting.PolynomialCurveFitter;
import org.apache.commons.math3.fitting.WeightedObservedPoints;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Pump performance curve handler for centrifugal pump simulation.
 *
 * <p>
 * This class manages manufacturer pump curves and provides interpolation/extrapolation of pump performance data. It
 * supports:
 * </p>
 *
 * <h2>Performance Curves</h2>
 * <ul>
 * <li><b>Head vs Flow (H-Q):</b> Pump head at various flow rates</li>
 * <li><b>Efficiency vs Flow (η-Q):</b> Pump efficiency variation</li>
 * <li><b>NPSH vs Flow:</b> Net Positive Suction Head required</li>
 * </ul>
 *
 * <h2>Affinity Laws</h2>
 * <p>
 * Performance scaling with speed using reduced variables:
 * </p>
 * <ul>
 * <li>Reduced flow: Q_red = Q / N</li>
 * <li>Reduced head: H_red = H / N²</li>
 * <li>NPSH scaling: NPSH ∝ N²</li>
 * </ul>
 *
 * <h2>Density Correction</h2>
 * <p>
 * Pump curves are typically measured with water (~998 kg/m³). When pumping different fluids, head is corrected using:
 * H_actual = H_chart × (ρ_chart / ρ_actual)
 * </p>
 * <p>
 * Set reference density via:
 * </p>
 * <ul>
 * <li>5th element of chartConditions array: {@code [refMW, refT, refP, refZ, refDensity]}</li>
 * <li>Direct setter: {@link #setReferenceDensity(double)}</li>
 * </ul>
 *
 * <h2>Operating Status</h2>
 * <p>
 * Monitors for abnormal conditions:
 * </p>
 * <ul>
 * <li><b>Surge:</b> Low flow instability (dH/dQ &gt; 0)</li>
 * <li><b>Stonewall:</b> Maximum flow limit exceeded</li>
 * <li><b>Low Efficiency:</b> Operating far from BEP</li>
 * </ul>
 *
 * <h2>Usage Example</h2>
 *
 * <pre>{@code
 * PumpChart chart = new PumpChart();
 * double[] speed = {1000.0};
 * double[][] flow = {{10, 20, 30, 40, 50}};
 * double[][] head = {{120, 115, 108, 98, 85}};
 * double[][] efficiency = {{65, 75, 82, 80, 72}};
 * double[] conditions = {18.0, 298.15, 1.0, 1.0, 998.0};
 *
 * chart.setCurves(conditions, speed, flow, head, efficiency);
 * chart.setHeadUnit("meter");
 *
 * // Get performance at operating point
 * double headAtPoint = chart.getCorrectedHead(35.0, 1200.0, 850.0);
 * double effAtPoint = chart.getEfficiency(35.0, 1200.0);
 * String status = chart.getOperatingStatus(35.0, 1200.0);
 * }</pre>
 *
 * @author asmund
 * @version $Id: $Id
 * @see Pump
 * @see PumpChartInterface
 */
public class PumpChart implements PumpChartInterface, java.io.Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(PumpChart.class);

  /** Curves stored in the chart. */
  ArrayList<PumpCurve> chartValues = new ArrayList<PumpCurve>();
  /** Surge status flag. */
  boolean isSurge = false;
  /** Maximum speed among the supplied curves. */
  double maxSpeedCurve = 0;
  /** Minimum speed among the supplied curves. */
  double minSpeedCurve = 1e10;
  /** Reference molecular weight supplied with the chart. */
  double refMW;
  /** Unit used for chart head values. */
  private String headUnit = "meter";
  /** Whether chart-based pump calculations are enabled. */
  private boolean usePumpChart = false;
  /** Reference temperature supplied with the chart. */
  double refTemperature;
  /** Reference pressure supplied with the chart. */
  double refPressure;
  /** Reference speed for chart diagnostics. */
  double referenceSpeed = 1000.0;
  /** Reference compressibility factor supplied with the chart. */
  double refZ;
  /** Real-kappa setting exposed by the chart interface. */
  private boolean useRealKappa = false;
  /** Reference conditions supplied with the curves. */
  double[] chartConditions = null;
  /** Observations for fitting reduced head against reduced flow. */
  final WeightedObservedPoints reducedHeadFitter = new WeightedObservedPoints();
  /** Observations reserved for reduced flow fitting. */
  final WeightedObservedPoints reducedFlowFitter = new WeightedObservedPoints();
  /** Observations for the fan-law correction fit. */
  final WeightedObservedPoints fanLawCorrectionFitter = new WeightedObservedPoints();
  /** Observations for fitting efficiency against reduced flow. */
  final WeightedObservedPoints reducedEfficiencyFitter = new WeightedObservedPoints();
  /** Fitted reduced head function. */
  PolynomialFunction reducedHeadFitterFunc = null;
  /** Fitted efficiency function. */
  PolynomialFunction reducedEfficiencyFunc = null;
  /** Fitted fan-law correction function. */
  PolynomialFunction fanLawCorrectionFunc = null;
  /** Speeds of the supplied curves. */
  double[] speed;
  /** Flow points for each speed curve. */
  double[][] flow;
  /** Head points for each speed curve. */
  double[][] head;
  /** Efficiency points for each speed curve. */
  double[][] efficiency;
  /** Flow points divided by their curve speed. */
  double[][] redflow;
  /** Head points divided by the square of their curve speed. */
  double[][] redhead;
  /** Efficiency points expressed against reduced flow. */
  double[][] redEfficiency;
  /** Minimum supplied flow. */
  double minFlow = Double.MAX_VALUE;
  /** Maximum supplied flow. */
  double maxFlow = -Double.MAX_VALUE;
  /** Minimum reduced flow from the supplied curves. */
  double minReducedFlow = Double.MAX_VALUE;
  /** Maximum reduced flow from the supplied curves. */
  double maxReducedFlow = -Double.MAX_VALUE;

  // NPSH curve data
  /** Required NPSH values for each speed and flow point, in meters. */
  double[][] npsh; // NPSH required in meters for each speed and flow point
  /** Required NPSH values divided by speed squared. */
  double[][] redNPSH; // Reduced NPSH: NPSH/(N²)
  /** Observations for fitting reduced NPSH. */
  final WeightedObservedPoints reducedNPSHFitter = new WeightedObservedPoints();
  /** Fitted reduced NPSH function. */
  PolynomialFunction reducedNPSHFunc = null;
  /** Whether an NPSH curve is available. */
  boolean hasNPSHCurve = false;

  // Reference density for density correction (kg/m³)
  // When pump curves are measured with a specific fluid (typically water),
  // head must be corrected for different fluid densities: H_actual = H_chart × (ρ_chart / ρ_actual)
  /** Reference density in kg/m3; a negative value disables correction. */
  private double referenceDensity = -1.0; // Negative means no correction applied

  // Viscosity correction parameters (Hydraulic Institute method)
  // Reference viscosity (typically water at ~20°C: 1.0 cSt)
  /** Reference viscosity in cSt, initially -1 when not specified. */
  private double referenceViscosity = -1.0;
  /** Whether viscosity correction is enabled. */
  private boolean useViscosityCorrection = false;

  // Cached viscosity correction factors
  /** Cached flow correction factor. */
  private double cQ = 1.0; // Flow correction factor
  /** Cached head correction factor. */
  private double cH = 1.0; // Head correction factor
  /** Cached efficiency correction factor. */
  private double cEta = 1.0; // Efficiency correction factor
  /** Viscosity used for the cached correction factors. */
  private double lastViscosity = -1.0; // Last viscosity used for calculation

  /**
   * Constructor for PumpChart.
   */
  public PumpChart() {
  }

  /** {@inheritDoc} */
  @Override
  public void addCurve(double speed, double[] flow, double[] head, double[] efficiency) {
    PumpCurve curve = new PumpCurve(speed, flow, head, efficiency);
    chartValues.add(curve);
  }

  /** {@inheritDoc} */
  @Override
  public void setCurves(double[] chartConditions, double[] speed, double[][] flow, double[][] head,
      double[][] efficiency) {
    this.chartConditions = chartConditions;
    this.speed = speed;
    this.head = head;
    this.efficiency = efficiency;
    this.flow = flow;

    // Parse chartConditions array:
    // [0] = refMW, [1] = refTemperature, [2] = refPressure, [3] = refZ, [4] = referenceDensity
    // Element [4] (referenceDensity) is optional for backward compatibility
    if (chartConditions != null && chartConditions.length >= 4) {
      this.refMW = chartConditions[0];
      this.refTemperature = chartConditions[1];
      this.refPressure = chartConditions[2];
      this.refZ = chartConditions[3];
      if (chartConditions.length >= 5 && chartConditions[4] > 0) {
        this.referenceDensity = chartConditions[4];
        logger.info("Pump chart reference density set to {} kg/m³", referenceDensity);
      }
    }

    this.redhead = new double[head.length][head[0].length];
    this.redEfficiency = new double[efficiency.length][efficiency[0].length];
    this.redflow = new double[flow.length][flow[0].length];

    for (int i = 0; i < speed.length; i++) {
      if (speed[i] > maxSpeedCurve) {
        maxSpeedCurve = speed[i];
      }
      if (speed[i] < minSpeedCurve) {
        minSpeedCurve = speed[i];
      }
      PumpCurve curve = new PumpCurve(speed[i], flow[i], head[i], efficiency[i]);
      chartValues.add(curve);
      for (int j = 0; j < flow[i].length; j++) {
        redflow[i][j] = flow[i][j] / speed[i];
        redEfficiency[i][j] = efficiency[i][j];
        redhead[i][j] = head[i][j] / speed[i] / speed[i];
        reducedHeadFitter.add(redflow[i][j], redhead[i][j]);
        reducedEfficiencyFitter.add(redflow[i][j], redEfficiency[i][j]);
        if (flow[i][j] < minFlow) {
          minFlow = flow[i][j];
        }
        if (flow[i][j] > maxFlow) {
          maxFlow = flow[i][j];
        }
        if (redflow[i][j] < minReducedFlow) {
          minReducedFlow = redflow[i][j];
        }
        if (redflow[i][j] > maxReducedFlow) {
          maxReducedFlow = redflow[i][j];
        }
        if (i > 0 && j < flow[0].length) {
          double flowFanLaw = flow[0][j] * speed[i] / speed[0];
          fanLawCorrectionFitter.add(speed[i] / speed[0], flow[i][j] / flowFanLaw);
        }
      }
    }

    referenceSpeed = (maxSpeedCurve + minSpeedCurve) / 2.0;

    fitReducedCurve();
    setUsePumpChart(true);
  }

  /**
   * Set NPSH (Net Positive Suction Head) required curves for the pump.
   *
   * <p>
   * NPSH required is the minimum suction head needed to prevent cavitation. It varies with flow rate and follows
   * affinity laws: NPSH ∝ N² (where N is speed).
   * </p>
   *
   * <p>
   * The NPSH data should correspond to the same speed and flow points as the performance curves set by setCurves(). If
   * dimensions don't match, an exception is thrown.
   * </p>
   *
   * @param npshRequired 2D array of NPSH required values [speed index][flow index] in meters
   * @throws IllegalArgumentException if dimensions don't match flow/speed arrays
   */
  @Override
  public void setNPSHCurve(double[][] npshRequired) {
    if (speed == null || flow == null) {
      throw new IllegalArgumentException(
          "Must call setCurves() before setNPSHCurve() to establish speed and flow arrays");
    }

    if (npshRequired.length != speed.length) {
      throw new IllegalArgumentException("NPSH array must have same number of speeds (" + npshRequired.length
          + ") as performance curves (" + speed.length + ")");
    }

    for (int i = 0; i < npshRequired.length; i++) {
      if (npshRequired[i].length != flow[i].length) {
        throw new IllegalArgumentException("NPSH array at speed index " + i + " has " + npshRequired[i].length
            + " points but flow array has " + flow[i].length);
      }
    }

    this.npsh = npshRequired;
    this.redNPSH = new double[npsh.length][npsh[0].length];

    // Calculate reduced NPSH: NPSH_red = NPSH / N²
    // This follows affinity law: NPSH scales with speed squared
    for (int i = 0; i < speed.length; i++) {
      for (int j = 0; j < flow[i].length; j++) {
        redNPSH[i][j] = npsh[i][j] / (speed[i] * speed[i]);
        reducedNPSHFitter.add(redflow[i][j], redNPSH[i][j]);
      }
    }

    // Fit polynomial to reduced NPSH data
    fitNPSHCurve();
    hasNPSHCurve = true;
    logger.info("NPSH curve loaded with {} speed points", speed.length);
  }

  /**
   * Fit polynomial function to reduced NPSH data.
   */
  private void fitNPSHCurve() {
    if (reducedNPSHFitter.toList().isEmpty()) {
      logger.warn("No NPSH data points to fit");
      return;
    }
    // Use 2nd order polynomial for NPSH curve (typically increases with flow)
    PolynomialCurveFitter fitter = PolynomialCurveFitter.create(2);
    reducedNPSHFunc = new PolynomialFunction(fitter.fit(reducedNPSHFitter.toList()));
  }

  /**
   * Get NPSH required at specified flow and speed.
   *
   * <p>
   * Uses affinity law scaling: NPSH = NPSH_reduced × N²
   * </p>
   *
   * @param flow flow rate in m³/hr
   * @param speed pump speed in rpm
   * @return NPSH required in meters, or 0.0 if no NPSH curve is available
   */
  @Override
  public double getNPSHRequired(double flow, double speed) {
    if (!hasNPSHCurve || reducedNPSHFunc == null) {
      return 0.0; // No NPSH curve available
    }

    double rFlow = flow / speed;

    // Warn if outside measured range
    if (rFlow < minReducedFlow || rFlow > maxReducedFlow) {
      logger.warn("Flow {} m³/hr at speed {} rpm outside NPSH curve range for interpolation", flow, speed);
    }

    // Get reduced NPSH and scale by speed squared
    double npshReduced = reducedNPSHFunc.value(rFlow);

    // NPSH cannot be negative
    if (npshReduced < 0.0) {
      logger.warn("Calculated reduced NPSH {} is negative at rFlow={}, clamping to 0.01", npshReduced, rFlow);
      npshReduced = 0.01;
    }

    double npshReq = npshReduced * speed * speed;
    return npshReq;
  }

  /**
   * Check if pump chart has NPSH curve data.
   *
   * @return true if NPSH curve is available
   */
  @Override
  public boolean hasNPSHCurve() {
    return hasNPSHCurve;
  }

  /**
   * fitReducedCurve.
   */
  public void fitReducedCurve() {
    PolynomialCurveFitter fitter = PolynomialCurveFitter.create(2);
    reducedHeadFitterFunc = new PolynomialFunction(fitter.fit(reducedHeadFitter.toList()));
    reducedEfficiencyFunc = new PolynomialFunction(fitter.fit(reducedEfficiencyFitter.toList()));
    if (!fanLawCorrectionFitter.toList().isEmpty()) {
      fanLawCorrectionFunc = new PolynomialFunction(fitter.fit(fanLawCorrectionFitter.toList()));
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getHead(double flow, double speed) {
    double rFlow = flow / speed;
    if (rFlow < minReducedFlow) {
      logger.warn("Flow {} m³/hr at speed {} rpm is below pump curve minimum range (rFlow={} < {})", flow, speed,
          String.format("%.4f", rFlow), String.format("%.4f", minReducedFlow));
      // Use minimum reduced flow for extrapolation
      rFlow = minReducedFlow;
    } else if (rFlow > maxReducedFlow) {
      logger.warn("Flow {} m³/hr at speed {} rpm exceeds pump curve maximum range (rFlow={} > {})", flow, speed,
          String.format("%.4f", rFlow), String.format("%.4f", maxReducedFlow));
      // Use maximum reduced flow for extrapolation
      rFlow = maxReducedFlow;
    }
    return reducedHeadFitterFunc.value(rFlow) * speed * speed;
  }

  /** {@inheritDoc} */
  @Override
  public double getEfficiency(double flow, double speed) {
    double rFlow = flow / speed;
    if (rFlow < minReducedFlow) {
      logger.warn("Flow {} m³/hr at speed {} rpm is below pump curve minimum range (rFlow={} < {})", flow, speed,
          String.format("%.4f", rFlow), String.format("%.4f", minReducedFlow));
      // Use minimum reduced flow for extrapolation
      rFlow = minReducedFlow;
    } else if (rFlow > maxReducedFlow) {
      logger.warn("Flow {} m³/hr at speed {} rpm exceeds pump curve maximum range (rFlow={} > {})", flow, speed,
          String.format("%.4f", rFlow), String.format("%.4f", maxReducedFlow));
      // Use maximum reduced flow for extrapolation
      rFlow = maxReducedFlow;
    }
    double efficiency = reducedEfficiencyFunc.value(rFlow);
    // Clamp efficiency to physically reasonable range
    if (efficiency < 0.0) {
      logger.warn("Calculated efficiency {} is negative, clamping to 0.1%", efficiency);
      return 0.1;
    }
    if (efficiency > 100.0) {
      logger.warn("Calculated efficiency {} exceeds 100%, clamping to 99%", efficiency);
      return 99.0;
    }
    return efficiency;
  }

  /** {@inheritDoc} */
  @Override
  public int getSpeed(double flow, double head) {
    int iter = 1;
    double error;
    double derrordspeed;
    double newspeed = referenceSpeed;
    double oldspeed = newspeed + 1.0;
    double olderror = getHead(flow, oldspeed) - head;
    do {
      iter++;
      double newhead = getHead(flow, newspeed);
      error = newhead - head;
      derrordspeed = (error - olderror) / (newspeed - oldspeed);
      if (Math.abs(derrordspeed) < 1e-10) {
        break;
      }
      oldspeed = newspeed;
      olderror = error;
      newspeed -= error / derrordspeed;
    } while (Math.abs(error) > 1e-6 && iter < 20);

    if (Math.abs(error) > 1e-6) {
      double low = minSpeedCurve;
      double high = maxSpeedCurve;
      for (int i = 0; i < 50; i++) {
        newspeed = 0.5 * (low + high);
        double testHead = getHead(flow, newspeed);
        if (testHead > head) {
          high = newspeed;
        } else {
          low = newspeed;
        }
      }
      newspeed = 0.5 * (low + high);
    }

    return (int) Math.round(newspeed);
  }

  /**
   * efficiency.
   *
   * @param flow a double
   * @param speed a double
   * @return a double
   */
  public double efficiency(double flow, double speed) {
    return getEfficiency(flow, speed);
  }

  /**
   * Check the head-curve slope at reference speed (legacy overload).
   *
   * @param flow a double
   * @param head a double
   * @return a boolean
   */
  public boolean checkSurge1(double flow, double head) {
    double rFlow = flow / referenceSpeed;
    double derivative = reducedHeadFitterFunc.polynomialDerivative().value(rFlow);
    // Surge occurs when head increases with flow (positive slope)
    // In a properly operating pump, head should decrease as flow increases (negative slope)
    if (derivative > 0.0) {
      logger.warn("Surge condition detected at flow {} m³/hr: dH/dQ > 0", flow);
      return true;
    }
    return false;
  }

  /**
   * Check for a positive head-curve slope at the requested speed.
   *
   * <p>
   * This reduced-curve diagnostic is not a measured surge boundary. Normalizes flow to reference speed before
   * delegating to the legacy slope-check hook.
   * </p>
   *
   * @param flow actual volumetric flow in m3/hr
   * @param speed pump speed in rpm
   * @return true if the fitted head increases with flow
   */
  public boolean checkSurge2(double flow, double speed) {
    return checkSurge1(flow / speed * referenceSpeed, getHead(flow, speed));
  }

  /**
   * checkStoneWall.
   *
   * @param flow a double
   * @param speed a double
   * @return a boolean
   */
  public boolean checkStoneWall(double flow, double speed) {
    double maximumFlowAtSpeed = maxReducedFlow * speed;
    if (flow > maximumFlowAtSpeed) {
      logger.warn("Stonewall condition detected at flow {} m³/hr (max: {} m³/hr)", flow, maximumFlowAtSpeed);
      return true;
    }
    // Also check if efficiency drops too low at high flow
    double efficiency = getEfficiency(flow, speed);
    if (efficiency < 30.0) { // Less than 30% efficiency
      logger.warn("Very low efficiency ({} %) at flow {} m³/hr indicates stonewall region",
          String.format("%.1f", efficiency), flow);
      return true;
    }
    return false;
  }

  /**
   * Get the best efficiency point (BEP) flow rate.
   *
   * @return flow rate at BEP in m³/hr at reference speed
   */
  @Override
  public double getBestEfficiencyFlowRate() {
    return getBestEfficiencyFlowRate(referenceSpeed);
  }

  /** {@inheritDoc} */
  @Override
  public double getBestEfficiencyFlowRate(double speed) {
    if (speed <= 0.0 || reducedEfficiencyFunc == null) {
      return 0.0;
    }
    // Find maximum efficiency by searching through reduced flow range
    double bestFlow = 0.0;
    double bestEff = 0.0;
    int nPoints = 50;
    for (int i = 0; i <= nPoints; i++) {
      double rFlow = minReducedFlow + (maxReducedFlow - minReducedFlow) * i / nPoints;
      double eff = reducedEfficiencyFunc.value(rFlow);
      if (eff > bestEff) {
        bestEff = eff;
        bestFlow = rFlow * speed;
      }
    }
    return bestFlow;
  }

  /**
   * Calculate pump specific speed at best efficiency point.
   *
   * <p>
   * Ns = N·√Q / H^(3/4) where N is in rpm, Q in m³/s, H in m
   * </p>
   *
   * <p>
   * Used to classify pump type:
   * </p>
   * <ul>
   * <li>Ns &lt; 1000: Radial flow (centrifugal)</li>
   * <li>1000 &lt; Ns &lt; 4000: Mixed flow</li>
   * <li>Ns &gt; 4000: Axial flow</li>
   * </ul>
   *
   * @return specific speed (dimensionless)
   */
  @Override
  public double getSpecificSpeed() {
    if (!headUnit.equals("meter")) {
      logger.warn("Specific speed calculation requires head in meters");
      return 0.0;
    }
    double Q_BEP_m3hr = getBestEfficiencyFlowRate();
    double Q_BEP_m3s = Q_BEP_m3hr / 3600.0;
    double H_BEP = getHead(Q_BEP_m3hr, referenceSpeed);
    return referenceSpeed * Math.sqrt(Q_BEP_m3s) / Math.pow(H_BEP, 0.75);
  }

  /**
   * Check operating status of pump at given flow and speed.
   *
   * <p>
   * Uses requested-speed reduced-flow diagnostics, not an OEM-qualified operating envelope. Does not enforce speed
   * limits or minimum stable flow.
   * </p>
   *
   * @param flow flow rate in m³/hr
   * @param speed pump speed in rpm
   * @return operating status string
   */
  @Override
  public String getOperatingStatus(double flow, double speed) {
    if (checkSurge2(flow, speed)) {
      return "SURGE";
    }
    if (checkStoneWall(flow, speed)) {
      return "STONEWALL";
    }
    double efficiency = getEfficiency(flow, speed);
    double bepFlow = getBestEfficiencyFlowRate(speed);
    double bepEfficiency = getEfficiency(bepFlow, speed);

    if (efficiency < 0.7 * bepEfficiency) {
      return "LOW_EFFICIENCY";
    }
    if (Math.abs(flow - bepFlow) / bepFlow < 0.2) {
      return "OPTIMAL";
    }
    return "NORMAL";
  }

  /** {@inheritDoc} */
  @Override
  public void setReferenceConditions(double refMW, double refTemperature, double refPressure, double refZ) {
    this.refMW = refMW;
    this.refTemperature = refTemperature;
    this.refPressure = refPressure;
    this.refZ = refZ;
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    SystemInterface testFluid = new SystemSrkEos(298.15, 50.0);
    testFluid.addComponent("water", 1.0);
    testFluid.setTemperature(20.0, "C");
    testFluid.setPressure(1.0, "bara");
    testFluid.setTotalFlowRate(1000.0, "kg/hr");

    Stream stream_1 = new Stream("Stream1", testFluid);

    Pump pump1 = new Pump("pump1", stream_1);
    pump1.setOutletPressure(100.0);
    // comp1.getAntiSurge().setActive(true);
    pump1.setSpeed(12918);

    double[] chartConditions = new double[] {0.3, 1.0, 1.0, 1.0};
    // double[] speed = new double[] { 1000.0, 2000.0, 3000.0, 4000.0 };
    // double[][] flow = new double[][] { { 453.2, 600.0, 750.0, 800.0 }, { 453.2,
    // 600.0, 750.0, 800.0
    // }, { 453.2, 600.0, 750.0, 800.0 }, { 453.2, 600.0, 750.0, 800.0 } };
    // double[][] head = new double[][] { { 10000.0, 9000.0, 8000.0, 7500.0 }, {
    // 10000.0, 9000.0, 8000.0, 7500.0 }, { 10000.0, 9000.0, 8000.0, 7500.0 }, {
    // 10000.0, 9000.0, 8000.0, 7500.0 } };
    // double[][] polyEff = new double[][] { {
    // 90.0, 91.0, 89.0, 88.0 }, { 90.0, 91.0, 89.0, 88.0 }, { 90.0, 91.0, 89.0,
    // 88.1 }, { 90.0, 91.0, 89.0, 88.1 } };

    double[] speed = new double[] {12913, 12298, 11683, 11098, 10453, 9224, 8609, 8200};
    double[][] flow = new double[][] {
        {2789.1285, 3174.0375, 3689.2288, 4179.4503, 4570.2768, 4954.7728, 5246.0329, 5661.0331},
        {2571.1753, 2943.7254, 3440.2675, 3837.4448, 4253.0898, 4668.6643, 4997.1926, 5387.4952},
        {2415.3793, 2763.0706, 3141.7095, 3594.7436, 4047.6467, 4494.1889, 4853.7353, 5138.7858},
        {2247.2043, 2799.7342, 3178.3428, 3656.1551, 4102.778, 4394.1591, 4648.3224, 4840.4998},
        {2072.8397, 2463.9483, 2836.4078, 3202.5266, 3599.6333, 3978.0203, 4257.0022, 4517.345},
        {1835.9552, 2208.455, 2618.1322, 2940.8034, 3244.7852, 3530.1279, 3753.3738, 3895.9746},
        {1711.3386, 1965.8848, 2356.9431, 2685.9247, 3008.5154, 3337.2855, 3591.5092},
        {1636.5807, 2002.8708, 2338.0319, 2642.1245, 2896.4894, 3113.6264, 3274.8764, 3411.2977}};
    double[][] head = new double[][] {{80.0375, 78.8934, 76.2142, 71.8678, 67.0062, 60.6061, 53.0499, 39.728},
        {72.2122, 71.8369, 68.9009, 65.8341, 60.7167, 54.702, 47.2749, 35.7471},
        {65.1576, 64.5253, 62.6118, 59.1619, 54.0455, 47.0059, 39.195, 31.6387},
        {58.6154, 56.9627, 54.6647, 50.4462, 44.4322, 38.4144, 32.9084, 28.8109},
        {52.3295, 51.0573, 49.5283, 46.3326, 42.3685, 37.2502, 31.4884, 25.598},
        {40.6578, 39.6416, 37.6008, 34.6603, 30.9503, 27.1116, 23.2713, 20.4546},
        {35.2705, 34.6359, 32.7228, 31.0645, 27.0985, 22.7482, 18.0113},
        {32.192, 31.1756, 29.1329, 26.833, 23.8909, 21.3324, 18.7726, 16.3403},};
    double[][] efficiency = new double[][] {
        {77.2452238409573, 79.4154186459363, 80.737960012489, 80.5229826589649, 79.2210931638144, 75.4719133864634,
            69.6034181197298, 58.7322388482707},
        {77.0107837113504, 79.3069974136389, 80.8941189021135, 80.7190194665918, 79.5313242980328, 75.5912622896367,
            69.6846136362097, 60.0043057990909},
        {77.0043065299874, 79.1690958847856, 80.8038169975675, 80.6543975614197, 78.8532389102705, 73.6664774270613,
            66.2735600426727, 57.671664571658},
        {77.0716623789093, 80.4629750233093, 81.1390811169072, 79.6374242667478, 75.380928428817, 69.5332969549779,
            63.7997587622339, 58.8120614497758},
        {76.9705872525642, 79.8335492585324, 80.9468133671171, 80.5806471927835, 78.0462158225426, 73.0403707523258,
            66.5572286338589, 59.8624822515064},
        {77.5063036680357, 80.2056198362559, 81.0339108025933, 79.6085962687939, 76.3814534404405, 70.8027503005902,
            64.6437367160571, 60.5299349982342},
        {77.8175271586685, 80.065165942218, 81.0631362122632, 79.8955051771299, 76.1983240929369, 69.289982774309,
            60.8567149372229},
        {78.0924334304045, 80.9353551568667, 80.7904437766234, 78.8639325223295, 75.2170936751143, 70.3105081673411,
            65.5507568533569, 61.0391468300337}};

    pump1.getPumpChart().setCurves(chartConditions, speed, flow, head, efficiency);
    pump1.getPumpChart().setHeadUnit("kJ/kg");

    neqsim.process.processmodel.ProcessSystem operations = new neqsim.process.processmodel.ProcessSystem();
    operations.add(stream_1);
    operations.add(pump1);
    operations.run();

    System.out.println("pump power " + pump1.getPower());
  }

  /** {@inheritDoc} */
  @Override
  public boolean isUsePumpChart() {
    return usePumpChart;
  }

  /** {@inheritDoc} */
  @Override
  public void setUsePumpChart(boolean usePumpChart) {
    this.usePumpChart = usePumpChart;
  }

  /** {@inheritDoc} */
  @Override
  public String getHeadUnit() {
    return headUnit;
  }

  /**
   * Get the reference density used for density correction.
   *
   * @return reference density in kg/m³, or -1.0 if not set
   */
  @Override
  public double getReferenceDensity() {
    return referenceDensity;
  }

  /**
   * Set the reference density for density correction.
   *
   * <p>
   * Pump curves are typically measured with water at standard conditions (~998 kg/m³). When pumping fluids with
   * different densities, the head must be corrected:
   * </p>
   * <p>
   * H_actual = H_chart × (ρ_chart / ρ_actual)
   * </p>
   *
   * @param referenceDensity reference fluid density in kg/m³ (use -1.0 to disable correction)
   */
  @Override
  public void setReferenceDensity(double referenceDensity) {
    this.referenceDensity = referenceDensity;
    if (referenceDensity > 0) {
      logger.info("Pump chart reference density set to {} kg/m³", referenceDensity);
    }
  }

  /**
   * Check if density correction is enabled.
   *
   * @return true if reference density is set and correction will be applied
   */
  @Override
  public boolean hasDensityCorrection() {
    return referenceDensity > 0;
  }

  /**
   * Get density-corrected head for a given flow, speed, and actual fluid density.
   *
   * <p>
   * Applies the correction: H_actual = H_chart × (ρ_chart / ρ_actual)
   * </p>
   * <p>
   * If no reference density is set, returns the uncorrected head.
   * </p>
   *
   * @param flow flow rate in m³/hr
   * @param speed pump speed in rpm
   * @param actualDensity actual fluid density in kg/m³
   * @return corrected head in the unit specified by getHeadUnit()
   */
  @Override
  public double getCorrectedHead(double flow, double speed, double actualDensity) {
    double chartHead = getHead(flow, speed);
    if (referenceDensity > 0 && actualDensity > 0) {
      double correctionFactor = referenceDensity / actualDensity;
      if (Math.abs(correctionFactor - 1.0) > 0.01) {
        logger.debug("Applying density correction factor {} (ref={} kg/m³, actual={} kg/m³)",
            String.format("%.4f", correctionFactor), referenceDensity, actualDensity);
      }
      return chartHead * correctionFactor;
    }
    return chartHead;
  }

  // ============= VISCOSITY CORRECTION (Hydraulic Institute Method) =============

  /**
   * Calculate viscosity correction factors using the Hydraulic Institute (HI) method.
   *
   * <p>
   * The HI method provides correction factors for flow, head, and efficiency when pumping viscous fluids. The method is
   * valid for:
   * </p>
   * <ul>
   * <li>Kinematic viscosity: 4 to 4000 cSt</li>
   * <li>Flow rate at BEP: up to ~760 m³/hr</li>
   * <li>Head per stage: up to ~180 m</li>
   * <li>Single-stage and first-stage of multistage pumps</li>
   * </ul>
   *
   * <p>
   * Reference: ANSI/HI 9.6.7-2021 "Effects of Liquid Viscosity on Rotodynamic Pump Performance"
   * </p>
   *
   * @param viscosity kinematic viscosity in cSt (centistokes)
   * @param flowBEP flow at best efficiency point in m³/hr
   * @param headBEP head at best efficiency point in meters
   * @param speed pump speed in rpm
   */
  @Override
  public void calculateViscosityCorrection(double viscosity, double flowBEP, double headBEP, double speed) {
    if (viscosity <= 1.0) {
      // Water-like viscosity, no correction needed
      cQ = 1.0;
      cH = 1.0;
      cEta = 1.0;
      lastViscosity = viscosity;
      return;
    }

    // Parameter B (Hydraulic Institute correlation parameter)
    // B = 26.6 × ν^0.5 × (H_BEP)^0.0625 / (Q_BEP^0.375 × N^0.25)
    // where ν is in cSt, H in ft, Q in gpm, N in rpm
    // Convert units: m³/hr → gpm (×4.40287), m → ft (×3.28084)
    double Q_gpm = flowBEP * 4.40287;
    double H_ft = headBEP * 3.28084;

    if (Q_gpm <= 0 || H_ft <= 0) {
      logger.warn("Invalid BEP parameters for viscosity correction: Q={} m³/hr, H={} m", flowBEP, headBEP);
      cQ = 1.0;
      cH = 1.0;
      cEta = 1.0;
      return;
    }

    double B = 26.6 * Math.pow(viscosity, 0.5) * Math.pow(H_ft, 0.0625)
        / (Math.pow(Q_gpm, 0.375) * Math.pow(speed, 0.25));

    // Calculate correction factors based on B parameter
    // These are empirical correlations from the HI standard
    if (B <= 1.0) {
      // Low B: minimal correction
      cQ = 1.0;
      cH = 1.0;
      cEta = 1.0;
    } else if (B <= 40.0) {
      // Moderate B: use HI correlation curves
      // Cq = 1 - 0.01 × B^0.9 (approximation)
      cQ = Math.max(0.6, 1.0 - 0.01 * Math.pow(B, 0.9));

      // Ch = 1 - 0.008 × B (at BEP, slightly less at other points)
      cH = Math.max(0.7, 1.0 - 0.008 * B);

      // C_eta follows a similar but steeper reduction
      cEta = Math.max(0.4, 1.0 - 0.015 * Math.pow(B, 0.85));
    } else {
      // High B (> 40): significant degradation
      cQ = 0.6;
      cH = 0.7;
      cEta = 0.4;
      logger.warn("Viscosity parameter B={} is very high. Pump may not be suitable for this fluid.",
          String.format("%.1f", B));
    }

    lastViscosity = viscosity;
    useViscosityCorrection = true;

    logger.info("Viscosity correction calculated for {} cSt: Cq={}, Ch={}, Cη={}", String.format("%.1f", viscosity),
        String.format("%.3f", cQ), String.format("%.3f", cH), String.format("%.3f", cEta));
  }

  /**
   * Get the viscosity-corrected flow rate.
   *
   * <p>
   * Q_viscous = Q_water × Cq
   * </p>
   *
   * @param flowWater flow rate from water test in m³/hr
   * @return corrected flow rate in m³/hr
   */
  public double getViscosityCorrectedFlow(double flowWater) {
    if (!useViscosityCorrection) {
      return flowWater;
    }
    return flowWater * cQ;
  }

  /**
   * Get the viscosity-corrected head.
   *
   * <p>
   * H_viscous = H_water × Ch
   * </p>
   *
   * @param headWater head from water test in meters
   * @return corrected head in meters
   */
  public double getViscosityCorrectedHead(double headWater) {
    if (!useViscosityCorrection) {
      return headWater;
    }
    return headWater * cH;
  }

  /**
   * Get the viscosity-corrected efficiency.
   *
   * <p>
   * η_viscous = η_water × Cη
   * </p>
   *
   * @param efficiencyWater efficiency from water test in percent
   * @return corrected efficiency in percent
   */
  public double getViscosityCorrectedEfficiency(double efficiencyWater) {
    if (!useViscosityCorrection) {
      return efficiencyWater;
    }
    return efficiencyWater * cEta;
  }

  /**
   * Get head with both viscosity and density corrections applied.
   *
   * @param flow flow rate in m³/hr
   * @param speed pump speed in rpm
   * @param actualDensity actual fluid density in kg/m³
   * @param actualViscosity actual kinematic viscosity in cSt
   * @return fully corrected head
   */
  @Override
  public double getFullyCorrectedHead(double flow, double speed, double actualDensity, double actualViscosity) {
    // First apply viscosity correction if needed
    if (useViscosityCorrection && actualViscosity > 1.0) {
      // If viscosity changed, recalculate factors
      if (Math.abs(actualViscosity - lastViscosity) > 0.1) {
        double flowBEP = getBestEfficiencyFlowRate();
        double headBEP = getHead(flowBEP, referenceSpeed);
        calculateViscosityCorrection(actualViscosity, flowBEP, headBEP, speed);
      }
      // Adjust flow to equivalent water flow
      double waterEquivalentFlow = flow / cQ;
      double waterHead = getHead(waterEquivalentFlow, speed);
      double viscosityCorrectedHead = waterHead * cH;

      // Then apply density correction
      if (referenceDensity > 0 && actualDensity > 0) {
        return viscosityCorrectedHead * (referenceDensity / actualDensity);
      }
      return viscosityCorrectedHead;
    }

    // No viscosity correction, just density
    return getCorrectedHead(flow, speed, actualDensity);
  }

  /**
   * Get efficiency with viscosity correction applied.
   *
   * @param flow flow rate in m³/hr
   * @param speed pump speed in rpm
   * @param actualViscosity actual kinematic viscosity in cSt
   * @return corrected efficiency in percent
   */
  @Override
  public double getCorrectedEfficiency(double flow, double speed, double actualViscosity) {
    double baseEfficiency = getEfficiency(flow, speed);

    if (useViscosityCorrection && actualViscosity > 1.0) {
      // Recalculate if viscosity changed
      if (Math.abs(actualViscosity - lastViscosity) > 0.1) {
        double flowBEP = getBestEfficiencyFlowRate();
        double headBEP = getHead(flowBEP, referenceSpeed);
        calculateViscosityCorrection(actualViscosity, flowBEP, headBEP, speed);
      }
      return baseEfficiency * cEta;
    }

    return baseEfficiency;
  }

  /**
   * Set the reference viscosity for viscosity correction.
   *
   * @param referenceViscosity reference kinematic viscosity in cSt (typically 1.0 for water)
   */
  @Override
  public void setReferenceViscosity(double referenceViscosity) {
    this.referenceViscosity = referenceViscosity;
    if (referenceViscosity > 0) {
      logger.info("Pump chart reference viscosity set to {} cSt", referenceViscosity);
    }
  }

  /**
   * Get the reference viscosity.
   *
   * @return reference viscosity in cSt
   */
  @Override
  public double getReferenceViscosity() {
    return referenceViscosity;
  }

  /**
   * Enable or disable viscosity correction.
   *
   * @param useViscosityCorrection true to enable viscosity correction
   */
  @Override
  public void setUseViscosityCorrection(boolean useViscosityCorrection) {
    this.useViscosityCorrection = useViscosityCorrection;
  }

  /**
   * Check if viscosity correction is enabled.
   *
   * @return true if viscosity correction is active
   */
  @Override
  public boolean isUseViscosityCorrection() {
    return useViscosityCorrection;
  }

  /**
   * Get the current flow correction factor (Cq).
   *
   * @return flow correction factor
   */
  @Override
  public double getFlowCorrectionFactor() {
    return cQ;
  }

  /**
   * Get the current head correction factor (Ch).
   *
   * @return head correction factor
   */
  @Override
  public double getHeadCorrectionFactor() {
    return cH;
  }

  /**
   * Get the current efficiency correction factor (Cη).
   *
   * @return efficiency correction factor
   */
  @Override
  public double getEfficiencyCorrectionFactor() {
    return cEta;
  }

  /** {@inheritDoc} */
  @Override
  public void setHeadUnit(String headUnit) {
    if (headUnit.equals("meter") || headUnit.equals("kJ/kg")) {
      this.headUnit = headUnit;
    } else {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException(this, "setHeadUnit", "headUnit",
          "does not support value " + headUnit));
    }
    this.headUnit = headUnit;
  }

  /** {@inheritDoc} */
  @Override
  public boolean useRealKappa() {
    return useRealKappa;
  }

  /** {@inheritDoc} */
  @Override
  public void setUseRealKappa(boolean useRealKappa) {
    this.useRealKappa = useRealKappa;
  }

  /** {@inheritDoc} */
  @Override
  public void plot() {
    neqsim.datapresentation.jfreechart.Graph2b graph = new neqsim.datapresentation.jfreechart.Graph2b(flow, head,
        Arrays.stream(speed).mapToObj(String::valueOf).toArray(String[]::new), "head vs flow", "flow", "head");
    graph.setVisible(true);
    neqsim.datapresentation.jfreechart.Graph2b graph2 = new neqsim.datapresentation.jfreechart.Graph2b(flow, efficiency,
        Arrays.stream(speed).mapToObj(String::valueOf).toArray(String[]::new), "eff vs flow", "flow", "eff");
    graph2.setVisible(true);
    neqsim.datapresentation.jfreechart.Graph2b graph3 = new neqsim.datapresentation.jfreechart.Graph2b(redflow, redhead,
        Arrays.stream(speed).mapToObj(String::valueOf).toArray(String[]::new), "red head vs red flow", "red flow",
        "red head");
    graph3.setVisible(true);
    neqsim.datapresentation.jfreechart.Graph2b graph4 = new neqsim.datapresentation.jfreechart.Graph2b(redflow,
        efficiency, Arrays.stream(speed).mapToObj(String::valueOf).toArray(String[]::new), "red eff vs red dflow",
        "red flow", "red eff");
    graph4.setVisible(true);
  }
}

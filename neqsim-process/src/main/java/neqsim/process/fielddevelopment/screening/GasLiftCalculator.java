package neqsim.process.fielddevelopment.screening;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.util.unit.LengthUnit;
import neqsim.util.unit.PressureUnit;
import neqsim.util.unit.TemperatureUnit;

/**
 * Gas lift design and optimization calculator.
 *
 * <p>
 * This class implements comprehensive gas lift calculations for artificial lift screening and design, including:
 * <ul>
 * <li><b>GLR optimization:</b> Optimal gas-liquid ratio for maximum production</li>
 * <li><b>Valve spacing:</b> Unloading and operating valve depths</li>
 * <li><b>Performance curves:</b> Production rate vs. injection rate</li>
 * <li><b>Gas lift power:</b> Energy requirements for gas compression</li>
 * <li><b>Economic screening:</b> Cost vs. benefit analysis</li>
 * </ul>
 *
 * <h2>Gas Lift Theory</h2>
 * <p>
 * Gas lift reduces the hydrostatic head in the production tubing by injecting gas to lighten the fluid column. The
 * pressure balance is:
 * </p>
 * <p>
 * <code>P_reservoir = P_wellhead + ΔP_friction + ΔP_hydrostatic</code>
 * </p>
 * <p>
 * where the hydrostatic term depends on the average mixture density, which decreases with increasing GLR.
 * </p>
 *
 * <h2>Optimal GLR</h2>
 * <p>
 * Production increases with gas injection until friction losses dominate. The optimal GLR represents the economic
 * balance between increased production and compression costs.
 * </p>
 *
 * <h2>Rates</h2>
 * <p>
 * All rates are liquid rates, oil plus water, because the productivity index is a liquid index. Multiply by one minus
 * the water cut for oil. The natural rate is the first point of the performance curve, at the formation gas-oil ratio.
 * </p>
 *
 * <h2>Usage Example</h2>
 *
 * <pre>{@code
 * GasLiftCalculator calc = new GasLiftCalculator();
 * calc.setReservoirPressure(250.0, "bara");
 * calc.setReservoirTemperature(85.0, "C");
 * calc.setWellheadPressure(20.0, "bara");
 * calc.setWellDepth(3000.0, "m");
 * calc.setTubingID(0.1, "m");
 * calc.setProductivityIndex(5.0); // Sm3/day/bar
 * calc.setOilGravity(35.0, "API");
 * calc.setWaterCut(0.3);
 * calc.setFormationGOR(100.0); // Sm3/Sm3
 *
 * GasLiftResult result = calc.calculate();
 * System.out.println("Optimal GLR: " + result.getOptimalGLR() + " Sm3/Sm3");
 * System.out.println("Liquid rate: " + result.getOilRate() + " Sm3/day");
 * System.out.println("Injection rate: " + result.getInjectionRate() + " MSm3/day");
 * System.out.println("Compression power: " + result.getCompressionPower() + " kW");
 * }</pre>
 *
 * @author ESOL
 * @version 1.0
 * @see ArtificialLiftScreener
 */
public class GasLiftCalculator implements Serializable {
  private static final long serialVersionUID = 1000L;

  // Physical constants
  private static final double GRAVITY = 9.81; // m/s²
  private static final double GAS_CONSTANT = 8.314; // J/(mol·K)
  private static final double STANDARD_PRESSURE = 1.01325; // bara
  private static final double STANDARD_TEMPERATURE = 288.15; // K (15°C)
  /** Largest accepted difference between inflow and outflow bottom-hole pressure, bar. */
  private static final double PRESSURE_TOLERANCE = 0.001;
  /** Number of rates tested when the stable operating point is searched. */
  private static final int RATE_SCAN_POINTS = 100;
  /** Drift-flux distribution coefficient. */
  private static final double DISTRIBUTION_COEFFICIENT = 1.2;
  /** Drift velocity of the gas relative to the mixture, m/s. */
  private static final double DRIFT_VELOCITY = 0.35;

  // Well parameters
  private double reservoirPressure = 250.0; // bara
  private double reservoirTemperature = 358.15; // K
  private double wellheadPressure = 20.0; // bara
  private double wellheadTemperature = 313.15; // K
  private double wellDepth = 3000.0; // m (TVD)
  private double tubingID = 0.1; // m
  private double tubingRoughness = 4.5e-5; // m (relative roughness)

  // Reservoir/fluid parameters
  private double productivityIndex = 5.0; // Sm3/day/bar
  private double bubblePointPressure = 180.0; // bara
  private double oilDensityStd = 850.0; // kg/m³ at standard conditions
  private double waterDensity = 1020.0; // kg/m³
  private double gasMolecularWeight = 20.0; // kg/kmol
  private double formationGOR = 100.0; // Sm3/Sm3
  private double waterCut = 0.3; // fraction

  // Gas lift system parameters
  private double injectionPressure = 100.0; // bara (available at surface)
  private double injectionTemperature = 313.15; // K
  private double valveSpacing = 300.0; // m default
  private double valvePressureDrop = 3.0; // bar per valve
  private int maxValves = 8;
  private double compressorEfficiency = 0.75;
  /** Null preserves the 5 bara supply assumption for existing and previously serialized screens. */
  private Double compressorSuctionBara;

  // Calculated results
  private double optimalGLR = 0.0;
  private double maxProductionRate = 0.0;
  private double injectionRateAtOptimal = 0.0;
  private double compressionPower = 0.0;
  private List<ValvePosition> valvePositions = new ArrayList<>();
  private List<PerformancePoint> performanceCurve = new ArrayList<>();

  /**
   * Creates a new gas lift calculator with default parameters.
   */
  public GasLiftCalculator() {
    // Default constructor
  }

  /**
   * Performs complete gas lift calculation.
   *
   * @return gas lift result with all calculated values
   */
  public GasLiftResult calculate() {
    // 1. Calculate natural flow conditions (zero gas lift)
    double naturalFlowRate = calculateProductionAtGLR(formationGOR);

    // 2. Generate performance curve (production vs. GLR)
    generatePerformanceCurve();

    // 3. Find optimal GLR
    findOptimalGLR();

    // 4. Calculate valve positions for unloading
    calculateValvePositions();

    // 5. Calculate compression power
    calculateCompressionPower();

    // Build result
    GasLiftResult result = new GasLiftResult();
    result.naturalFlowRate = naturalFlowRate;
    result.optimalGLR = this.optimalGLR;
    result.oilRateAtOptimal = this.maxProductionRate;
    result.injectionRateAtOptimal = this.injectionRateAtOptimal;
    result.compressionPower = this.compressionPower;
    result.valvePositions = new ArrayList<>(this.valvePositions);
    result.performanceCurve = new ArrayList<>(this.performanceCurve);
    result.liftIncrease = naturalFlowRate > 0 ? (maxProductionRate / naturalFlowRate - 1.0) * 100.0 : Double.MAX_VALUE;
    result.feasible = maxProductionRate > naturalFlowRate && injectionRateAtOptimal > 0;

    return result;
  }

  /**
   * Generates performance curve: production rate vs. total GLR.
   */
  private void generatePerformanceCurve() {
    performanceCurve.clear();

    // Test GLR range from formation GOR to 10x formation GOR
    double minGLR = formationGOR;
    double maxGLR = Math.max(formationGOR * 10, 2000.0);
    int points = 50;

    for (int i = 0; i <= points; i++) {
      double testGLR = minGLR + (maxGLR - minGLR) * i / points;
      double productionRate = calculateProductionAtGLR(testGLR);

      PerformancePoint point = new PerformancePoint();
      point.totalGLR = testGLR;
      point.productionRate = productionRate;
      point.injectionGLR = testGLR - formationGOR;
      point.injectionRate = productionRate * (testGLR - formationGOR) / 1e6; // MSm3/day

      performanceCurve.add(point);
    }
  }

  /**
   * Calculates production rate at a given total GLR.
   *
   * <p>
   * The operating point is where the inflow pressure of the reservoir equals the pressure needed by the tubing. A well
   * can have two such points. The one with the highest rate is stable, so the search starts at the highest rate and
   * goes down.
   * </p>
   *
   * @param totalGLR total gas-liquid ratio (Sm3/Sm3)
   * @return production rate (Sm3/day liquid, oil and water), or zero if the well cannot flow
   */
  private double calculateProductionAtGLR(double totalGLR) {
    double step = productivityIndex * reservoirPressure / RATE_SCAN_POINTS;
    double qMin = -1.0;
    for (int i = RATE_SCAN_POINTS - 1; i >= 0; i--) {
      if (calculatePressureSurplus(i * step, totalGLR) >= 0.0) {
        qMin = i * step;
        break;
      }
    }
    if (qMin < 0.0) {
      return 0.0;
    }

    double qMax = qMin + step;
    double qTest = qMin;
    for (int iter = 0; iter < 60; iter++) {
      qTest = 0.5 * (qMin + qMax);
      double surplus = calculatePressureSurplus(qTest, totalGLR);
      if (Math.abs(surplus) < PRESSURE_TOLERANCE) {
        break;
      }
      if (surplus > 0.0) {
        qMin = qTest;
      } else {
        qMax = qTest;
      }
    }
    return qTest;
  }

  /**
   * Calculates the inflow bottom-hole pressure minus the pressure needed to lift the fluid to the wellhead.
   *
   * @param liquidRate liquid rate (Sm3/day)
   * @param totalGLR total GLR (Sm3/Sm3)
   * @return pressure surplus (bar), positive when the well can produce more
   */
  private double calculatePressureSurplus(double liquidRate, double totalGLR) {
    return reservoirPressure - liquidRate / productivityIndex - calculateBHPfromVLP(liquidRate, totalGLR);
  }

  /**
   * Calculates bottom-hole pressure from VLP (vertical lift performance).
   *
   * <p>
   * Marches down the tubing in 20 segments with a drift-flux holdup and homogeneous-mixture friction.
   * </p>
   *
   * @param liquidRate liquid rate (Sm3/day)
   * @param totalGLR total GLR (Sm3/Sm3)
   * @return bottom-hole pressure (bara)
   */
  private double calculateBHPfromVLP(double liquidRate, double totalGLR) {
    // Discretize well into segments
    int segments = 20;
    double segmentLength = wellDepth / segments;

    double pressure = wellheadPressure;
    double temperature = wellheadTemperature;
    double tempGradient = (reservoirTemperature - wellheadTemperature) / wellDepth;

    for (int i = 0; i < segments; i++) {
      double depth = (i + 0.5) * segmentLength;
      temperature = wellheadTemperature + tempGradient * depth;

      double zFactor = calculateZfactor(pressure, temperature);
      double vsl = superficialLiquidVelocity(liquidRate);
      double vsg = vsl * insituGasLiquidRatio(pressure, temperature, zFactor, totalGLR);
      double liquidHoldup = calculateLiquidHoldup(vsl, vsg);
      double density = calculateMixtureDensity(liquidHoldup, pressure, temperature, zFactor);
      double frictionGradient = calculateFrictionGradient(vsl + vsg, liquidHoldup, density);

      // Pressure increase = hydrostatic + friction
      pressure += (density * GRAVITY + frictionGradient) * segmentLength / 1e5; // bar
    }

    return pressure;
  }

  /**
   * Calculates mixture density at given conditions.
   *
   * @param liquidHoldup liquid holdup (fraction)
   * @param pressure pressure (bara)
   * @param temperature temperature (K)
   * @param zFactor gas compressibility factor
   * @return mixture density (kg/m³)
   */
  private double calculateMixtureDensity(double liquidHoldup, double pressure, double temperature, double zFactor) {
    // Oil density (simplified - no pressure correction)
    double oilDensity = oilDensityStd * (1 - 0.0005 * (temperature - STANDARD_TEMPERATURE));
    double liquidDensity = (1 - waterCut) * oilDensity + waterCut * waterDensity;
    double gasDensity = pressure * 1e5 * gasMolecularWeight / (zFactor * GAS_CONSTANT * temperature * 1000.0);
    return liquidHoldup * liquidDensity + (1 - liquidHoldup) * gasDensity;
  }

  /**
   * Calculates Z-factor using the Hall-Yarborough correlation.
   *
   * @param pressure pressure (bara)
   * @param temperature temperature (K)
   * @return Z-factor
   */
  private double calculateZfactor(double pressure, double temperature) {
    // Simplified: assume pseudo-critical properties for natural gas
    double ppc = 46.0; // bara
    double tpc = 190.0; // K

    double ppr = pressure / ppc;
    double tpr = temperature / tpc;

    if (ppr <= 0.1) {
      return 1.0;
    }
    // Hall-Yarborough: z = 0.06125 ppr t exp(-1.2 (1 - t)^2) / y with t = 1 / tpr
    double t = 1.0 / tpr;
    double z = 0.06125 * ppr * t * Math.exp(-1.2 * (1.0 - t) * (1.0 - t)) / calculateHallYarboroughY(ppr, tpr);
    return Math.max(0.3, Math.min(z, 2.0));
  }

  /**
   * Hall-Yarborough Y function (simplified).
   *
   * @param ppr pseudo-reduced pressure
   * @param tpr pseudo-reduced temperature
   * @return Y parameter
   */
  private double calculateHallYarboroughY(double ppr, double tpr) {
    // Simplified iterative solution
    double t = 1.0 / tpr;
    double y = 0.1;

    for (int i = 0; i < 30; i++) {
      double f = -0.06125 * ppr * t * Math.exp(-1.2 * (1 - t) * (1 - t))
          + (y + y * y + y * y * y - y * y * y * y) / Math.pow(1 - y, 3)
          - (14.76 * t - 9.76 * t * t + 4.58 * t * t * t) * y * y
          + (90.7 * t - 242.2 * t * t + 42.4 * t * t * t) * Math.pow(y, 2.18 + 2.82 * t);

      double df = (1 + 4 * y + 4 * y * y - 4 * y * y * y + y * y * y * y) / Math.pow(1 - y, 4)
          - 2 * (14.76 * t - 9.76 * t * t + 4.58 * t * t * t) * y
          + (2.18 + 2.82 * t) * (90.7 * t - 242.2 * t * t + 42.4 * t * t * t) * Math.pow(y, 1.18 + 2.82 * t);

      if (Math.abs(df) < 1e-10) {
        break;
      }
      double next = Math.max(1.0e-4, Math.min(y - f / df, 0.99));
      boolean converged = Math.abs(next - y) < 1.0e-9;
      y = next;
      if (converged) {
        break;
      }
    }

    return y;
  }

  /**
   * Calculates the superficial liquid velocity in the tubing.
   *
   * @param liquidRate liquid rate (Sm3/day)
   * @return superficial velocity (m/s)
   */
  private double superficialLiquidVelocity(double liquidRate) {
    return liquidRate / 86400.0 / (Math.PI * tubingID * tubingID / 4.0);
  }

  /**
   * Converts a standard gas-liquid ratio to the volume ratio at flowing conditions.
   *
   * @param pressure pressure (bara)
   * @param temperature temperature (K)
   * @param zFactor gas compressibility factor
   * @param totalGLR total GLR (Sm3/Sm3)
   * @return gas volume per liquid volume at flowing conditions
   */
  private static double insituGasLiquidRatio(double pressure, double temperature, double zFactor, double totalGLR) {
    return totalGLR * STANDARD_PRESSURE / pressure * temperature / STANDARD_TEMPERATURE * zFactor;
  }

  /**
   * Calculates liquid holdup with the Zuber-Findlay drift-flux relation.
   *
   * @param vsl superficial liquid velocity (m/s)
   * @param vsg superficial gas velocity (m/s)
   * @return liquid holdup (fraction), 1 without gas
   */
  private static double calculateLiquidHoldup(double vsl, double vsg) {
    return 1.0 - vsg / (DISTRIBUTION_COEFFICIENT * (vsl + vsg) + DRIFT_VELOCITY);
  }

  /**
   * Calculates friction pressure gradient.
   *
   * @param mixtureVelocity sum of the superficial velocities (m/s)
   * @param liquidHoldup liquid holdup (fraction)
   * @param mixtureDensity mixture density (kg/m³)
   * @return friction gradient (Pa/m)
   */
  private double calculateFrictionGradient(double mixtureVelocity, double liquidHoldup, double mixtureDensity) {
    if (mixtureVelocity == 0.0) {
      return 0.0;
    }
    double liquidVisc = 0.001; // Pa·s (1 cP)
    double gasVisc = 0.00002; // Pa·s (0.02 cP)
    double mixVisc = liquidHoldup * liquidVisc + (1 - liquidHoldup) * gasVisc;
    double reynolds = mixtureDensity * mixtureVelocity * tubingID / mixVisc;
    return calculateFrictionFactor(reynolds) * mixtureDensity * mixtureVelocity * mixtureVelocity / (2.0 * tubingID);
  }

  /**
   * Calculates Darcy friction factor using Colebrook-White equation.
   *
   * @param reynolds Reynolds number
   * @return friction factor
   */
  private double calculateFrictionFactor(double reynolds) {
    if (reynolds < 2300) {
      // Laminar flow
      return 64.0 / reynolds;
    }

    // Turbulent flow - Colebrook-White (Haaland approximation)
    double relRoughness = tubingRoughness / tubingID;
    double term1 = Math.pow(relRoughness / 3.7, 1.11);
    double term2 = 6.9 / reynolds;

    double f = Math.pow(-1.8 * Math.log10(term1 + term2), -2);

    return Math.max(0.008, Math.min(f, 0.1));
  }

  /**
   * Finds optimal GLR that maximizes production.
   */
  private void findOptimalGLR() {
    double maxRate = 0.0;
    double optGLR = formationGOR;

    for (PerformancePoint point : performanceCurve) {
      if (point.productionRate > maxRate) {
        maxRate = point.productionRate;
        optGLR = point.totalGLR;
      }
    }

    this.optimalGLR = optGLR;
    this.maxProductionRate = maxRate;
    this.injectionRateAtOptimal = maxRate * (optGLR - formationGOR) / 1e6; // MSm3/day
  }

  /**
   * Calculates valve positions for gas lift unloading.
   *
   * <p>
   * Uses the Timmerman method for unloading valve design:
   * <ul>
   * <li>First valve: Positioned to unload kill fluid</li>
   * <li>Subsequent valves: Spaced for progressive unloading</li>
   * <li>Operating valve: Deepest valve, typically near perforations</li>
   * </ul>
   */
  private void calculateValvePositions() {
    valvePositions.clear();

    // Kill fluid gradient (heavier than production fluid)
    double killFluidDensity = 1200.0; // kg/m³
    double killFluidGradient = killFluidDensity * GRAVITY / 1e5; // bar/m

    // Available injection pressure at surface
    double surfaceInjPressure = injectionPressure;

    // Safety factor for valve setting
    double safetyFactor = 0.9;

    double currentDepth = 0.0;
    int valveNumber = 0;

    while (currentDepth < wellDepth && valveNumber < maxValves) {
      valveNumber++;

      // Calculate valve depth based on available injection pressure
      if (valveNumber == 1) {
        // First valve: unload from static conditions
        double availablePressure = surfaceInjPressure * safetyFactor;

        // Find depth where injection can overcome kill fluid
        double valveDepth = (availablePressure - wellheadPressure) / killFluidGradient;
        valveDepth = Math.min(valveDepth, wellDepth);

        currentDepth = valveDepth;
      } else {
        // Subsequent valves: spaced based on production gradient
        double productionGradient = calculateAverageFluidDensity(formationGOR) * GRAVITY / 1e5;
        double availablePressure = surfaceInjPressure * safetyFactor - valvePressureDrop * (valveNumber - 1);

        double nextValveDepth = currentDepth
            + (availablePressure - wellheadPressure - productionGradient * currentDepth) / productionGradient;

        nextValveDepth = Math.min(nextValveDepth, wellDepth);
        nextValveDepth = Math.max(nextValveDepth, currentDepth + 50); // Min 50m spacing

        currentDepth = nextValveDepth;
      }

      ValvePosition valve = new ValvePosition();
      valve.valveNumber = valveNumber;
      valve.depth = currentDepth;
      valve.openingPressure = surfaceInjPressure * safetyFactor - (valveNumber - 1) * 1.5; // Decrease
      // for
      // each
      // valve
      valve.closingPressure = valve.openingPressure - 0.5;
      valve.isOperatingValve = (currentDepth >= wellDepth * 0.95);

      valvePositions.add(valve);

      if (valve.isOperatingValve) {
        break;
      }
    }
  }

  /**
   * Calculates average fluid density at the optimal liquid rate for gradient estimation.
   *
   * @param glr gas-liquid ratio (Sm3/Sm3)
   * @return average density (kg/m³)
   */
  private double calculateAverageFluidDensity(double glr) {
    double avgPressure = (wellheadPressure + reservoirPressure) / 2.0;
    double avgTemperature = (wellheadTemperature + reservoirTemperature) / 2.0;
    double zFactor = calculateZfactor(avgPressure, avgTemperature);
    double vsl = superficialLiquidVelocity(maxProductionRate);
    double vsg = vsl * insituGasLiquidRatio(avgPressure, avgTemperature, zFactor, glr);
    return calculateMixtureDensity(calculateLiquidHoldup(vsl, vsg), avgPressure, avgTemperature, zFactor);
  }

  /**
   * Estimate single-stage ideal gas compressor power in kW at standard suction temperature. See NASA Glenn,
   * <a href="https://www.grc.nasa.gov/www/k-12/airplane/compth.html">Compressor Thermodynamics</a>, specific work
   * equation. With constant heat capacity ratio k, cp = kR/(k-1). For this screening assumption the inlet pressure
   * times actual volume flow equals the standard pressure times standard volume flow. Suction pressure therefore enters
   * only the pressure ratio.
   */
  private void calculateCompressionPower() {
    double suctionBara = compressorSuctionBara == null ? 5.0 : compressorSuctionBara;
    if (injectionRateAtOptimal <= 0.0 || injectionPressure <= suctionBara) {
      compressionPower = 0.0;
      return;
    }

    double standardFlow = injectionRateAtOptimal * 1e6 / 86400.0; // MSm3/day to Sm3/s
    double standardPressurePa = ThermodynamicConstantsInterface.referencePressure * 1e5;
    double k = 1.3;
    double exponent = (k - 1.0) / k;
    // expm1 retains precision when only a small pressure boost is needed.
    double temperatureRiseRatio = Math.expm1(exponent * Math.log(injectionPressure / suctionBara));
    double isentropicWatts = standardPressurePa * standardFlow * temperatureRiseRatio / exponent;
    compressionPower = isentropicWatts / (compressorEfficiency * 1000.0);
  }

  /**
   * Convert and validate the gas supply pressure for both lift screens.
   *
   * @param pressure suction pressure
   * @param unit pressure unit
   * @return absolute pressure in bar
   * @throws IllegalArgumentException if the absolute pressure is nonpositive or nonfinite
   */
  static double suctionPressureBara(double pressure, String unit) {
    double bara = PressureUnit.convert(pressure, unit, "bara");
    if (!Double.isFinite(bara) || bara <= 0.0) {
      throw new IllegalArgumentException("Compressor suction pressure must be finite and positive in bara");
    }
    return bara;
  }

  /**
   * Set the lift-gas compressor inlet pressure independently of the producing wellhead. Default is 5 bara.
   *
   * @param pressure gas supply pressure
   * @param unit pressure unit
   * @return this for chaining
   * @throws IllegalArgumentException if the absolute pressure is nonpositive or nonfinite
   */
  public GasLiftCalculator setCompressorSuctionPressure(double pressure, String unit) {
    compressorSuctionBara = suctionPressureBara(pressure, unit);
    return this;
  }

  // ===================== Setters =====================

  /**
   * Sets reservoir pressure.
   *
   * @param pressure pressure value
   * @param unit pressure unit ("bara", "psia", etc.)
   * @return this for chaining
   */
  public GasLiftCalculator setReservoirPressure(double pressure, String unit) {
    this.reservoirPressure = PressureUnit.convert(pressure, unit, "bara");
    return this;
  }

  /**
   * Sets reservoir temperature.
   *
   * @param temperature temperature value
   * @param unit temperature unit ("K", "C", "F")
   * @return this for chaining
   */
  public GasLiftCalculator setReservoirTemperature(double temperature, String unit) {
    this.reservoirTemperature = TemperatureUnit.convert(temperature, unit, "K");
    return this;
  }

  /**
   * Sets wellhead pressure.
   *
   * @param pressure pressure value
   * @param unit pressure unit
   * @return this for chaining
   */
  public GasLiftCalculator setWellheadPressure(double pressure, String unit) {
    this.wellheadPressure = PressureUnit.convert(pressure, unit, "bara");
    return this;
  }

  /**
   * Sets well depth (true vertical depth).
   *
   * @param depth depth value
   * @param unit depth unit ("m", "ft")
   * @return this for chaining
   */
  public GasLiftCalculator setWellDepth(double depth, String unit) {
    this.wellDepth = LengthUnit.convert(depth, unit, "m");
    return this;
  }

  /**
   * Sets tubing inner diameter.
   *
   * @param diameter diameter value
   * @param unit diameter unit ("m", "in", "mm")
   * @return this for chaining
   */
  public GasLiftCalculator setTubingID(double diameter, String unit) {
    this.tubingID = LengthUnit.convert(diameter, unit, "m");
    return this;
  }

  /**
   * Sets productivity index.
   *
   * @param pi productivity index (Sm3/day/bar)
   * @return this for chaining
   */
  public GasLiftCalculator setProductivityIndex(double pi) {
    this.productivityIndex = pi;
    return this;
  }

  /**
   * Sets oil gravity.
   *
   * @param gravity gravity value
   * @param unit gravity unit ("API", "SG")
   * @return this for chaining
   */
  public GasLiftCalculator setOilGravity(double gravity, String unit) {
    if ("API".equalsIgnoreCase(unit)) {
      this.oilDensityStd = 141.5 / (gravity + 131.5) * 1000.0; // kg/m³
    } else {
      this.oilDensityStd = gravity * 1000.0; // SG to kg/m³
    }
    return this;
  }

  /**
   * Sets water cut.
   *
   * @param waterCut water cut fraction (0-1)
   * @return this for chaining
   */
  public GasLiftCalculator setWaterCut(double waterCut) {
    this.waterCut = Math.max(0, Math.min(waterCut, 1.0));
    return this;
  }

  /**
   * Sets formation GOR.
   *
   * @param gor formation GOR (Sm3/Sm3)
   * @return this for chaining
   */
  public GasLiftCalculator setFormationGOR(double gor) {
    this.formationGOR = gor;
    return this;
  }

  /**
   * Sets gas lift injection pressure.
   *
   * @param pressure injection pressure value
   * @param unit pressure unit
   * @return this for chaining
   */
  public GasLiftCalculator setInjectionPressure(double pressure, String unit) {
    this.injectionPressure = PressureUnit.convert(pressure, unit, "bara");
    return this;
  }

  /**
   * Sets bubble point pressure.
   *
   * @param pressure bubble point pressure value
   * @param unit pressure unit
   * @return this for chaining
   */
  public GasLiftCalculator setBubblePointPressure(double pressure, String unit) {
    this.bubblePointPressure = PressureUnit.convert(pressure, unit, "bara");
    return this;
  }

  /**
   * Sets compressor efficiency.
   *
   * @param efficiency efficiency (0-1)
   * @return this for chaining
   */
  public GasLiftCalculator setCompressorEfficiency(double efficiency) {
    this.compressorEfficiency = Math.max(0.1, Math.min(efficiency, 1.0));
    return this;
  }

  // ===================== Result Classes =====================

  /**
   * Gas lift calculation result.
   */
  public static class GasLiftResult implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Natural flow rate without gas lift (Sm3/day). */
    public double naturalFlowRate;

    /** Optimal total GLR (Sm3/Sm3). */
    public double optimalGLR;

    /** Liquid production rate (oil plus water) at optimal GLR (Sm3/day). */
    public double oilRateAtOptimal;

    /** Gas injection rate at optimal (MSm3/day). */
    public double injectionRateAtOptimal;

    /** Compression power required (kW). */
    public double compressionPower;

    /** Production increase percentage. */
    public double liftIncrease;

    /** Whether gas lift is feasible. */
    public boolean feasible;

    /** Valve positions. */
    public List<ValvePosition> valvePositions = new ArrayList<>();

    /** Performance curve data. */
    public List<PerformancePoint> performanceCurve = new ArrayList<>();

    /**
     * Gets optimal GLR.
     *
     * @return optimal GLR (Sm3/Sm3)
     */
    public double getOptimalGLR() {
      return optimalGLR;
    }

    /**
     * Gets the liquid rate (oil plus water) at optimal GLR.
     *
     * @return liquid rate (Sm3/day)
     */
    public double getOilRate() {
      return oilRateAtOptimal;
    }

    /**
     * Gets injection rate at optimal GLR.
     *
     * @return injection rate (MSm3/day)
     */
    public double getInjectionRate() {
      return injectionRateAtOptimal;
    }

    /**
     * Gets compression power.
     *
     * @return power (kW)
     */
    public double getCompressionPower() {
      return compressionPower;
    }

    /**
     * Gets number of gas lift valves.
     *
     * @return valve count
     */
    public int getValveCount() {
      return valvePositions.size();
    }

    @Override
    public String toString() {
      StringBuilder sb = new StringBuilder();
      sb.append("Gas Lift Design Result\n");
      sb.append("======================\n");
      sb.append(String.format("Natural flow rate: %.1f Sm3/day%n", naturalFlowRate));
      sb.append(String.format("Optimal GLR: %.1f Sm3/Sm3%n", optimalGLR));
      sb.append(String.format("Liquid rate at optimal: %.1f Sm3/day%n", oilRateAtOptimal));
      sb.append(String.format("Injection rate: %.3f MSm3/day%n", injectionRateAtOptimal));
      sb.append(String.format("Compression power: %.1f kW%n", compressionPower));
      sb.append(String.format("Lift increase: %.1f%%%n", liftIncrease));
      sb.append(String.format("Valve count: %d%n", valvePositions.size()));
      sb.append(String.format("Feasible: %s%n", feasible));
      return sb.toString();
    }
  }

  /**
   * Gas lift valve position.
   */
  public static class ValvePosition implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Valve number (1 = top). */
    public int valveNumber;

    /** Valve depth (m TVD). */
    public double depth;

    /** Opening pressure (bara). */
    public double openingPressure;

    /** Closing pressure (bara). */
    public double closingPressure;

    /** Whether this is the operating valve. */
    public boolean isOperatingValve;

    @Override
    public String toString() {
      return String.format("Valve %d: %.1f m, Open: %.1f bara, Close: %.1f bara%s", valveNumber, depth, openingPressure,
          closingPressure, isOperatingValve ? " [OPERATING]" : "");
    }
  }

  /**
   * Performance curve point.
   */
  public static class PerformancePoint implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Total GLR (Sm3/Sm3). */
    public double totalGLR;

    /** Injection GLR (Sm3/Sm3). */
    public double injectionGLR;

    /** Production rate (Sm3/day). */
    public double productionRate;

    /** Injection rate (MSm3/day). */
    public double injectionRate;
  }
}

package neqsim.process.equipment.powergeneration.gasturbine;

import java.io.Serializable;

/**
 * Part-load and ambient-correction performance map for a gas turbine.
 *
 * <p>
 * The map combines three effects to map ISO rated performance from {@link GasTurbineSpec} to actual site conditions and
 * operating load:
 * </p>
 * <ul>
 * <li><b>Part-load heat rate</b> — a straight fuel line in load (load = actual power / rated power at site conditions):
 * fuel at no load plus a part that follows the load. The default reproduces the classical aeroderivative shape, ~+5 %
 * heat rate at 75 % load, ~+18 % at 50 %, ~+45 % at 30 %, within 2 percentage points.</li>
 * <li><b>Ambient temperature correction</b> — linear loss of available power above 15 °C ISO (~0.7 %/°C for
 * aeroderivatives, ~0.5 %/°C for industrial frames) and a small heat-rate penalty.</li>
 * <li><b>Site pressure / altitude correction</b> — power scales linearly with ambient pressure ratio relative to 1.013
 * bara.</li>
 * </ul>
 *
 * <p>
 * All coefficients can be overridden if vendor maps are available.
 * </p>
 *
 * @author neqsim
 * @version $Id: $Id
 */
public class GasTurbinePerformanceMap implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1L;

  /** ISO reference ambient temperature [K]. */
  public static final double T_ISO_K = 288.15;
  /** ISO reference ambient pressure [bara]. */
  public static final double P_ISO_BARA = 1.01325;

  // Heat rate: HR / HR_iso = idle/x + a0 + a1*x + a2*x^2 with x = load fraction. The defaults only use idle and a0.
  /** Fuel at no load, as a fraction of the fuel at full load. */
  private double idleFuelFraction;
  private double heatRatePolyA0;
  private double heatRatePolyA1;
  private double heatRatePolyA2;

  /** Optional vendor load fractions and relative heat rates, with full load normalized to one. */
  private double[] partLoadFractions;
  private double[] partLoadHeatRateFactors;

  // Ambient correction
  private double powerLossPerKelvin;
  private double heatRateRisePerKelvin;

  // Minimum acceptable load before flame-out / unstable combustion
  private double minLoadFraction = 0.30;

  /** Full-load exhaust temperature rise per kelvin of ambient temperature above ISO [K/K]. */
  private double exhaustTempRisePerKelvin = 0.5;

  /** Optional vendor site-rating table: ambient temperatures [K], ascending. */
  private double[] siteAmbientK = null;
  /** Optional vendor site-rating table: available power as a fraction of ISO rated power. */
  private double[] sitePowerFactor = null;
  /** Optional vendor heat-rate table: ambient temperatures [K], ascending. */
  private double[] siteHeatRateAmbientK = null;
  /** Optional vendor heat-rate table: heat-rate multiplier relative to ISO. */
  private double[] siteHeatRateFactor = null;
  /** Optional vendor exhaust-temperature table: ambient temperatures [K], ascending. */
  private double[] siteExhaustAmbientK = null;
  /** Optional vendor exhaust-temperature table: full-load exhaust temperature [K]. */
  private double[] siteExhaustTemperatureK = null;

  /**
   * Create a default map suitable for a low-emission aeroderivative turbine.
   */
  public GasTurbinePerformanceMap() {
    // Targets: HR/HRiso(1.0)=1.00, HR/HRiso(0.75)=1.05, HR/HRiso(0.50)=1.18, HR/HRiso(0.30)=1.45.
    // 20 % idle fuel gives 1.00, 1.067, 1.20 and 1.467, and fuel that always rises with load.
    setStraightFuelLine(0.20);
    this.powerLossPerKelvin = 0.007;
    this.heatRateRisePerKelvin = 0.0008;
  }

  /**
   * Selects a straight line for the fuel: fuel / full load fuel = idle + (1 - idle) x. Divided by the load x, this
   * gives the relative heat rate idle / x + (1 - idle).
   *
   * @param idle fuel at no load, as a fraction of the fuel at full load
   */
  private void setStraightFuelLine(double idle) {
    this.idleFuelFraction = idle;
    this.heatRatePolyA0 = 1.0 - idle;
    this.heatRatePolyA1 = 0.0;
    this.heatRatePolyA2 = 0.0;
  }

  /**
   * Create a map for an industrial / heavy-frame turbine with flatter part-load curve and lower ambient sensitivity.
   *
   * @return new map instance configured for industrial turbines
   */
  public static GasTurbinePerformanceMap forIndustrial() {
    GasTurbinePerformanceMap m = new GasTurbinePerformanceMap();
    // 14 % idle fuel gives 1.047, 1.14 and 1.21 at 75, 50 and 40 % load.
    m.setStraightFuelLine(0.14);
    m.powerLossPerKelvin = 0.005;
    m.heatRateRisePerKelvin = 0.0006;
    m.minLoadFraction = 0.40;
    return m;
  }

  /**
   * Create a map matching the supplied catalog spec (selects industrial vs aeroderivative defaults).
   *
   * @param spec gas turbine catalog entry
   * @return new map configured for the spec type
   */
  public static GasTurbinePerformanceMap fromSpec(GasTurbineSpec spec) {
    if (spec != null && spec.getType() == GasTurbineSpec.TurbineType.INDUSTRIAL) {
      return forIndustrial();
    }
    return new GasTurbinePerformanceMap();
  }

  /**
   * Maximum continuous power available at the given ambient conditions.
   *
   * @param ratedPowerW ISO rated power [W]
   * @param ambientTemperatureK ambient temperature [K]
   * @param ambientPressureBara ambient pressure [bara]
   * @return site-corrected available power [W]
   */
  public double getAvailablePower(double ratedPowerW, double ambientTemperatureK, double ambientPressureBara) {
    double tFactor = getSitePowerFactor(ambientTemperatureK);
    double pFactor = ambientPressureBara / P_ISO_BARA;
    if (pFactor < 0.5) {
      pFactor = 0.5;
    }
    return ratedPowerW * tFactor * pFactor;
  }

  /**
   * Effective heat rate at a given load fraction and ambient temperature.
   *
   * @param isoHeatRateKJPerKWh ISO heat rate [kJ/kWh]
   * @param loadFraction fraction of site-corrected available power (0–1.1)
   * @param ambientTemperatureK ambient temperature [K]
   * @return effective heat rate [kJ/kWh]
   * @throws IllegalArgumentException if an input is non-positive or non-finite
   */
  public double getHeatRate(double isoHeatRateKJPerKWh, double loadFraction, double ambientTemperatureK) {
    if (!Double.isFinite(loadFraction) || loadFraction <= 0.0 || !Double.isFinite(isoHeatRateKJPerKWh)
        || isoHeatRateKJPerKWh <= 0.0 || !Double.isFinite(ambientTemperatureK) || ambientTemperatureK <= 0.0) {
      throw new IllegalArgumentException(
          "Load, ISO heat rate and absolute ambient temperature must be positive and finite");
    }
    double x = Math.min(1.10, loadFraction);
    double partLoadMultiplier = idleFuelFraction / x + heatRatePolyA0 + heatRatePolyA1 * x + heatRatePolyA2 * x * x;
    if (partLoadHeatRateFactors != null) {
      partLoadMultiplier = interpolate(partLoadFractions, partLoadHeatRateFactors, x, false);
    } else if (partLoadMultiplier < 1.0) {
      // never better than ISO at full load
      partLoadMultiplier = 1.0 - 0.02 * (x - 1.0); // small bonus near rated
      if (partLoadMultiplier < 0.98) {
        partLoadMultiplier = 0.98;
      }
    }
    double tCorr;
    if (siteHeatRateFactor != null) {
      tCorr = interpolate(siteHeatRateAmbientK, siteHeatRateFactor, ambientTemperatureK, true);
    } else {
      tCorr = 1.0 + heatRateRisePerKelvin * (ambientTemperatureK - T_ISO_K);
    }
    if (tCorr < 0.95) {
      tCorr = 0.95;
    }
    return isoHeatRateKJPerKWh * partLoadMultiplier * tCorr;
  }

  /**
   * Installs vendor part-load heat-rate factors, replacing the generic curve.
   *
   * <p>
   * Load is relative to site-available shaft power; factors are relative to the full-load heat rate at that ambient
   * temperature. Ambient corrections still apply separately. Linear interpolation is used, with endpoint clamping. The
   * table must end at load 1 with factor 1, and cover the configured minimum stable load. Input arrays are copied.
   * </p>
   *
   * @param loadFractions ascending fractions in (0, 1], ending at 1
   * @param heatRateFactors positive finite heat-rate factors, ending at 1
   * @throws IllegalArgumentException if the table is invalid or does not cover the stable operating range
   */
  public void setPartLoadHeatRateTable(double[] loadFractions, double[] heatRateFactors) {
    validateTable(loadFractions, heatRateFactors);
    int last = loadFractions.length - 1;
    if (loadFractions[0] <= 0.0 || loadFractions[0] > minLoadFraction || loadFractions[last] != 1.0
        || Math.abs(heatRateFactors[last] - 1.0) > 1.0e-10) {
      throw new IllegalArgumentException("Part-load table must cover minimum stable load and end at load 1, factor 1");
    }
    this.partLoadFractions = loadFractions.clone();
    this.partLoadHeatRateFactors = heatRateFactors.clone();
  }

  /** Removes the vendor part-load table and restores the configured curve. */
  public void clearPartLoadHeatRateTable() {
    this.partLoadFractions = null;
    this.partLoadHeatRateFactors = null;
  }

  /**
   * Temperature-only site-rating factor: available power at the ambient temperature divided by the ISO rated power (no
   * site pressure correction). Uses the vendor table from {@link #setSiteRatingTable(double[], double[])} when set
   * (linear interpolation, end-slope extrapolation), else the linear {@code 1 - powerLossPerKelvin (T - 15 C)} lapse.
   * The factor is floored at 0.5 for the linear lapse and at 0.05 for a vendor table.
   *
   * @param ambientTemperatureK ambient temperature [K]
   * @return available power fraction of the ISO rating (1.0 at 15 C)
   */
  public double getSitePowerFactor(double ambientTemperatureK) {
    if (sitePowerFactor != null) {
      return Math.max(0.05, interpolate(siteAmbientK, sitePowerFactor, ambientTemperatureK, true));
    }
    double tFactor = 1.0 - powerLossPerKelvin * (ambientTemperatureK - T_ISO_K);
    if (tFactor < 0.5) {
      tFactor = 0.5;
    }
    return tFactor;
  }

  /**
   * Install a vendor site-rating table (available power versus ambient temperature). Replaces the linear lapse of
   * {@link #setAmbientCorrection(double, double)} for power.
   *
   * @param ambientK ambient temperatures [K], strictly ascending, at least two points
   * @param powerFactor available power as a fraction of the ISO rated power at each ambient temperature
   * @throws IllegalArgumentException if the arrays are null, differ in length, have fewer than two points or the
   * ambient temperatures are not strictly ascending
   */
  public void setSiteRatingTable(double[] ambientK, double[] powerFactor) {
    validateTable(ambientK, powerFactor);
    this.siteAmbientK = ambientK.clone();
    this.sitePowerFactor = powerFactor.clone();
  }

  /**
   * Install a vendor site-rating table from absolute power points, e.g. "41.4 MW at 5 C and 39.3 MW at 16 C".
   *
   * @param ambientC ambient temperatures [deg C], strictly ascending, at least two points
   * @param powerW available shaft power at each ambient temperature [W]
   * @param isoRatedPowerW ISO rated power of the turbine used to normalise the table [W]
   * @throws IllegalArgumentException if the table is invalid or {@code isoRatedPowerW} is not positive
   */
  public void setSiteRatingFromPowerPoints(double[] ambientC, double[] powerW, double isoRatedPowerW) {
    if (isoRatedPowerW <= 0.0 || ambientC == null || powerW == null) {
      throw new IllegalArgumentException("isoRatedPowerW must be positive and the tables must not be null");
    }
    double[] k = new double[ambientC.length];
    double[] f = new double[powerW.length];
    for (int i = 0; i < ambientC.length; i++) {
      k[i] = ambientC[i] + 273.15;
    }
    for (int i = 0; i < powerW.length; i++) {
      f[i] = powerW[i] / isoRatedPowerW;
    }
    setSiteRatingTable(k, f);
  }

  /**
   * Install a vendor heat-rate-versus-ambient table (multiplier of the ISO heat rate at full load).
   *
   * @param ambientK ambient temperatures [K], strictly ascending, at least two points
   * @param heatRateFactor heat-rate multiplier relative to ISO at each ambient temperature
   * @throws IllegalArgumentException if the table is invalid
   */
  public void setSiteHeatRateTable(double[] ambientK, double[] heatRateFactor) {
    validateTable(ambientK, heatRateFactor);
    this.siteHeatRateAmbientK = ambientK.clone();
    this.siteHeatRateFactor = heatRateFactor.clone();
  }

  /**
   * Install a vendor full-load exhaust-temperature-versus-ambient table.
   *
   * @param ambientK ambient temperatures [K], strictly ascending, at least two points
   * @param exhaustTemperatureK full-load exhaust temperature [K] at each ambient temperature
   * @throws IllegalArgumentException if the table is invalid
   */
  public void setSiteExhaustTemperatureTable(double[] ambientK, double[] exhaustTemperatureK) {
    validateTable(ambientK, exhaustTemperatureK);
    this.siteExhaustAmbientK = ambientK.clone();
    this.siteExhaustTemperatureK = exhaustTemperatureK.clone();
  }

  /**
   * Set the full-load exhaust temperature sensitivity to ambient temperature (used when no vendor exhaust table is
   * set). A gas turbine at constant firing temperature has lower air mass flow on a hot day, so the exhaust gets
   * hotter.
   *
   * @param risePerKelvin exhaust temperature rise per kelvin of ambient temperature [K/K], typically 0.3 to 0.8
   */
  public void setExhaustTemperatureRisePerKelvin(double risePerKelvin) {
    this.exhaustTempRisePerKelvin = risePerKelvin;
  }

  /**
   * Get the ambient power lapse of the linear model.
   *
   * @return fractional power loss per kelvin above ISO
   */
  public double getPowerLossPerKelvin() {
    return powerLossPerKelvin;
  }

  /**
   * Full-load exhaust temperature at the ambient temperature (vendor table, else ISO value plus a linear ambient
   * sensitivity).
   *
   * @param isoExhaustTemperatureK ISO full-load exhaust temperature [K]
   * @param ambientTemperatureK ambient temperature [K]
   * @return full-load exhaust temperature [K]
   */
  public double getFullLoadExhaustTemperature(double isoExhaustTemperatureK, double ambientTemperatureK) {
    if (siteExhaustTemperatureK != null) {
      return interpolate(siteExhaustAmbientK, siteExhaustTemperatureK, ambientTemperatureK, true);
    }
    return isoExhaustTemperatureK + exhaustTempRisePerKelvin * (ambientTemperatureK - T_ISO_K);
  }

  /**
   * Exhaust temperature at a load fraction and ambient temperature: the part-load shape of
   * {@link #getExhaustTemperature(double, double)} applied on top of the ambient-corrected full-load temperature.
   *
   * @param isoExhaustTemperatureK ISO full-load exhaust temperature [K]
   * @param loadFraction load fraction of the site-rated power
   * @param ambientTemperatureK ambient temperature [K]
   * @return exhaust temperature [K]
   */
  public double getExhaustTemperature(double isoExhaustTemperatureK, double loadFraction, double ambientTemperatureK) {
    return getExhaustTemperature(getFullLoadExhaustTemperature(isoExhaustTemperatureK, ambientTemperatureK),
        loadFraction);
  }

  /**
   * Check a site-rating style table.
   *
   * @param x abscissa values, strictly ascending
   * @param y ordinate values
   * @throws IllegalArgumentException if the table is not valid
   */
  private static void validateTable(double[] x, double[] y) {
    if (x == null || y == null || x.length != y.length || x.length < 2) {
      throw new IllegalArgumentException("table needs two arrays of equal length with at least two points");
    }
    for (int i = 0; i < x.length; i++) {
      if (!Double.isFinite(x[i]) || !Double.isFinite(y[i]) || y[i] <= 0.0) {
        throw new IllegalArgumentException("Table coordinates must be finite and ordinates positive");
      }
    }
    for (int i = 1; i < x.length; i++) {
      if (!(x[i] > x[i - 1])) {
        throw new IllegalArgumentException("table abscissa must be strictly ascending");
      }
    }
  }

  /**
   * Piecewise-linear interpolation with end-slope extrapolation.
   *
   * @param x ascending abscissa
   * @param y ordinate
   * @param xq query point
   * @param extrapolate true for linear extrapolation beyond the ends, false to clamp
   * @return interpolated value
   */
  private static double interpolate(double[] x, double[] y, double xq, boolean extrapolate) {
    int n = x.length;
    if (xq <= x[0]) {
      return extrapolate ? y[0] + (y[1] - y[0]) / (x[1] - x[0]) * (xq - x[0]) : y[0];
    }
    if (xq >= x[n - 1]) {
      return extrapolate ? y[n - 1] + (y[n - 1] - y[n - 2]) / (x[n - 1] - x[n - 2]) * (xq - x[n - 1]) : y[n - 1];
    }
    int i = 1;
    while (xq > x[i]) {
      i++;
    }
    return y[i - 1] + (y[i] - y[i - 1]) * (xq - x[i - 1]) / (x[i] - x[i - 1]);
  }

  /**
   * Thermal efficiency at a given load fraction and ambient temperature.
   *
   * @param isoHeatRateKJPerKWh ISO heat rate [kJ/kWh]
   * @param loadFraction load fraction
   * @param ambientTemperatureK ambient temperature [K]
   * @return thermal efficiency (0–1)
   */
  public double getEfficiency(double isoHeatRateKJPerKWh, double loadFraction, double ambientTemperatureK) {
    double hr = getHeatRate(isoHeatRateKJPerKWh, loadFraction, ambientTemperatureK);
    if (hr <= 0.0) {
      return 0.0;
    }
    return 3600.0 / hr;
  }

  /**
   * Exhaust mass flow at the given load fraction (approximately linear with load fraction for aeroderivatives, slightly
   * less than linear for industrial frames).
   *
   * @param ratedExhaustFlowKgPerS ISO exhaust flow [kg/s]
   * @param loadFraction load fraction
   * @return exhaust flow [kg/s]
   */
  public double getExhaustFlow(double ratedExhaustFlowKgPerS, double loadFraction) {
    if (loadFraction <= 0.0) {
      return 0.0;
    }
    double f = 0.5 + 0.5 * Math.min(1.10, loadFraction);
    return ratedExhaustFlowKgPerS * f;
  }

  /**
   * Exhaust temperature at the given load fraction. Exhaust T typically increases as load drops on a two-shaft engine
   * because TET is held constant while air flow drops.
   *
   * @param ratedExhaustTemperatureK ISO exhaust temperature [K]
   * @param loadFraction load fraction
   * @return exhaust temperature [K]
   */
  public double getExhaustTemperature(double ratedExhaustTemperatureK, double loadFraction) {
    double x = Math.max(0.2, Math.min(1.10, loadFraction));
    // Rise of ~30 K from 100 % to 60 %, drop of ~50 K from 60 % to 30 %
    double delta;
    if (x >= 0.6) {
      delta = 30.0 * (1.0 - x) / 0.4;
    } else {
      delta = 30.0 - 80.0 * (0.6 - x) / 0.3;
    }
    return ratedExhaustTemperatureK + delta;
  }

  /**
   * Get minimum stable load fraction.
   *
   * @return minimum load fraction (0–1)
   */
  public double getMinLoadFraction() {
    return minLoadFraction;
  }

  /**
   * Set minimum stable load fraction (engineering judgement / OEM limit).
   *
   * @param minLoadFraction minimum load fraction in (0, 1]
   * @throws IllegalArgumentException if the fraction is invalid or below the vendor table's coverage
   */
  public void setMinLoadFraction(double minLoadFraction) {
    if (!Double.isFinite(minLoadFraction) || minLoadFraction <= 0.0 || minLoadFraction > 1.0) {
      throw new IllegalArgumentException("Minimum stable load must be in (0, 1]");
    }
    if (partLoadFractions != null && minLoadFraction < partLoadFractions[0]) {
      throw new IllegalArgumentException("Vendor part-load table does not cover the requested minimum load");
    }
    this.minLoadFraction = minLoadFraction;
  }

  /**
   * Override the part-load heat rate with a polynomial, a0 + a1*x + a2*x^2. It replaces the straight fuel line. A value
   * below 1 is raised to about 1, so check that the polynomial does not dip below 1 between the points it was fitted
   * to.
   *
   * @param a0 constant term
   * @param a1 linear term
   * @param a2 quadratic term
   */
  public void setHeatRatePolynomial(double a0, double a1, double a2) {
    this.idleFuelFraction = 0.0;
    this.heatRatePolyA0 = a0;
    this.heatRatePolyA1 = a1;
    this.heatRatePolyA2 = a2;
  }

  /**
   * Override the ambient temperature corrections.
   *
   * @param powerLossPerKelvin fraction of rated power lost per K above ISO
   * @param heatRateRisePerKelvin fractional heat-rate rise per K above ISO
   */
  public void setAmbientCorrection(double powerLossPerKelvin, double heatRateRisePerKelvin) {
    this.powerLossPerKelvin = powerLossPerKelvin;
    this.heatRateRisePerKelvin = heatRateRisePerKelvin;
  }
}

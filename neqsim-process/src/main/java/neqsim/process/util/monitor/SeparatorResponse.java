package neqsim.process.util.monitor;

import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.thermo.system.SystemInterface;

/**
 * SeparatorResponse class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class SeparatorResponse extends BaseResponse {
  public Double gasLoadFactor;
  public StreamResponse feed, gas, liquid, oil, water;

  /** Solved outlet phase carryover on a mass basis, excluding dissolved species. */
  public LiquidQuality liquidQuality;

  /**
   * Liquid quality for a three-phase separator, or null.
   *
   * @return liquid quality for a three-phase separator, or null
   */
  public LiquidQuality getLiquidQuality() {
    return liquidQuality;
  }

  /**
   * Liquid outlet phase inventory at separator conditions. This is a model result, not a laboratory discharge test.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  public static class LiquidQuality {
    /** Oil phase mass per million mass units of the produced water stream. */
    public Double oilInWaterPpmMass;
    /** Aqueous phase mass per million mass units of the oil product stream. */
    public Double waterInOilPpmMass;
    /** Water outlet volume divided by both liquid outlet volumes at operating conditions. */
    public Double outletWaterCut;
    /** Interpretation for report consumers. */
    public String basis = "Outlet phase carryover only. Dissolved species excluded. Check entrainment assumptions.";

    /**
     * Oil in water in ppm by mass, or null if unavailable.
     *
     * @return oil in water in ppm by mass, or null if unavailable
     */
    public Double getOilInWaterPpmMass() {
      return oilInWaterPpmMass;
    }

    /**
     * Water in oil in ppm by mass, or null if unavailable.
     *
     * @return water in oil in ppm by mass, or null if unavailable
     */
    public Double getWaterInOilPpmMass() {
      return waterInOilPpmMass;
    }

    /**
     * Water fraction of outlet liquid volume, or null if unavailable.
     *
     * @return water fraction of outlet liquid volume, or null if unavailable
     */
    public Double getOutletWaterCut() {
      return outletWaterCut;
    }

    /**
     * Interpretation of the phase carryover values.
     *
     * @return interpretation of the phase carryover values
     */
    public String getBasis() {
      return basis;
    }

    /**
     * Get a phase inventory on a flowing product.
     *
     * @param fluid product stream fluid
     * @param phase entrained phase
     * @return ppm by mass or null for an unavailable product
     */
    private static Double phasePpm(SystemInterface fluid, String phase) {
      if (fluid == null || !(fluid.getFlowRate("kg/hr") > 0.0)) {
        return null;
      }
      if (!fluid.hasPhaseType(phase)) {
        return 0.0;
      }
      double ppm = 1.0e6 * fluid.getWtFraction(fluid.getPhaseNumberOfPhase(phase));
      return Double.isFinite(ppm) ? ppm : null;
    }

    /**
     * Read current phase split without flashing or changing the product streams.
     *
     * @param separator three-phase separator
     */
    public LiquidQuality(ThreePhaseSeparator separator) {
      SystemInterface oilProduct = separator.getThermoSystem().hasPhaseType("oil")
          ? separator.getOilOutStream().getFluid()
          : null;
      SystemInterface waterProduct = separator.getThermoSystem().hasPhaseType("aqueous")
          ? separator.getWaterOutStream().getFluid()
          : null;
      oilInWaterPpmMass = phasePpm(waterProduct, "oil");
      waterInOilPpmMass = phasePpm(oilProduct, "aqueous");
      double oilRate = oilProduct == null ? 0.0 : oilProduct.getFlowRate("m3/hr");
      double waterRate = waterProduct == null ? 0.0 : waterProduct.getFlowRate("m3/hr");
      double total = oilRate + waterRate;
      if (Double.isFinite(total) && total > 0.0 && oilRate >= 0 && waterRate >= 0) {
        outletWaterCut = waterRate / total;
      }
    }
  }

  // Performance metrics per Equinor TR3500 and API 12J
  public PerformanceMetrics performanceMetrics;

  /**
   * Performance metrics for separator rating studies.
   */
  public static class PerformanceMetrics {
    /** K-value (Souders-Brown factor) at HLL in m/s. */
    public Double kValueAtHLL;
    /** K-value limit per TR3500 in m/s. */
    public Double kValueLimit;
    /** Whether K-value is within limit. */
    public Boolean kValueWithinLimit;

    /** Droplet cut size at HLL in micrometers. */
    public Double dropletCutSizeMicrons;
    /** Droplet cut size limit per TR3500 in micrometers. */
    public Double dropletCutSizeLimit;
    /** Whether droplet cut size is within limit. */
    public Boolean dropletCutSizeWithinLimit;

    /** Inlet nozzle momentum flux in Pa. */
    public Double inletMomentumFluxPa;
    /** Inlet momentum limit in Pa. */
    public Double inletMomentumLimit;
    /** Whether inlet momentum is within limit. */
    public Boolean inletMomentumWithinLimit;

    /** Oil retention time in minutes. */
    public Double oilRetentionTimeMinutes;
    /** Minimum oil retention time per API 12J in minutes. */
    public Double minOilRetentionTime;
    /** Whether oil retention time meets minimum. */
    public Boolean oilRetentionTimeAboveMinimum;

    /** Water retention time in minutes. */
    public Double waterRetentionTimeMinutes;
    /** Minimum water retention time per API 12J in minutes. */
    public Double minWaterRetentionTime;
    /** Whether water retention time meets minimum. */
    public Boolean waterRetentionTimeAboveMinimum;

    /** Whether all performance parameters are within limits. */
    public Boolean allWithinLimits;
  }

  /**
   * Constructor for SeparatorResponse.
   *
   * @param inputSeparator a {@link neqsim.process.equipment.separator.ThreePhaseSeparator} object
   */
  public SeparatorResponse(ThreePhaseSeparator inputSeparator) {
    super(inputSeparator);
    tagName = inputSeparator.getTagName();
    gasLoadFactor = inputSeparator.getGasLoadFactor();

    feed = new StreamResponse(inputSeparator.getFeedStream());
    if (inputSeparator.getThermoSystem().hasPhaseType("aqueous")) {
      water = new StreamResponse(inputSeparator.getWaterOutStream());
    }
    if (inputSeparator.getThermoSystem().hasPhaseType("oil")) {
      oil = new StreamResponse(inputSeparator.getOilOutStream());
    }
    if (inputSeparator.getThermoSystem().hasPhaseType("gas")) {
      gas = new StreamResponse(inputSeparator.getGasOutStream());
    }

    liquidQuality = new LiquidQuality(inputSeparator);
    // Populate performance metrics
    populatePerformanceMetrics(inputSeparator);
  }

  /**
   * Constructor for SeparatorResponse.
   *
   * @param inputSeparator a {@link neqsim.process.equipment.separator.Separator} object
   */
  public SeparatorResponse(Separator inputSeparator) {
    name = inputSeparator.getName();
    gasLoadFactor = inputSeparator.getGasLoadFactor();
    feed = new StreamResponse(inputSeparator.getFeedStream());
    if (inputSeparator.getThermoSystem().hasPhaseType("aqueous")
        || inputSeparator.getThermoSystem().hasPhaseType("liquid")
        || inputSeparator.getThermoSystem().hasPhaseType("oil")) {
      liquid = new StreamResponse(inputSeparator.getLiquidOutStream());
    }
    if (inputSeparator.getThermoSystem().hasPhaseType("gas")) {
      gas = new StreamResponse(inputSeparator.getGasOutStream());
    }

    // Populate performance metrics
    populatePerformanceMetrics(inputSeparator);
  }

  /**
   * Populate performance metrics from separator.
   *
   * @param separator the separator to get metrics from
   */
  private void populatePerformanceMetrics(Separator separator) {
    performanceMetrics = new PerformanceMetrics();

    try {
      // K-value
      performanceMetrics.kValueAtHLL = separator.calcKValueAtHLL();
      performanceMetrics.kValueLimit = Separator.DEFAULT_K_VALUE_LIMIT;
      performanceMetrics.kValueWithinLimit = separator.isKValueWithinLimit();

      // Droplet cut size
      double cutSizeMeters = separator.calcDropletCutSizeAtHLL();
      performanceMetrics.dropletCutSizeMicrons = cutSizeMeters * 1e6;
      performanceMetrics.dropletCutSizeLimit = Separator.DEFAULT_DROPLET_CUTSIZE_LIMIT * 1e6;
      performanceMetrics.dropletCutSizeWithinLimit = separator.isDropletCutSizeWithinLimit();

      // Inlet momentum
      performanceMetrics.inletMomentumFluxPa = separator.calcInletMomentumFlux();
      performanceMetrics.inletMomentumLimit = Separator.DEFAULT_INLET_MOMENTUM_LIMIT;
      performanceMetrics.inletMomentumWithinLimit = separator.isInletMomentumWithinLimit();

      // Oil retention time
      double oilRetention = separator.calcOilRetentionTime();
      performanceMetrics.oilRetentionTimeMinutes = Double.isInfinite(oilRetention) ? null : oilRetention;
      performanceMetrics.minOilRetentionTime = Separator.DEFAULT_MIN_OIL_RETENTION_TIME;
      performanceMetrics.oilRetentionTimeAboveMinimum = separator.isOilRetentionTimeAboveMinimum();

      // Water retention time
      double waterRetention = separator.calcWaterRetentionTime();
      performanceMetrics.waterRetentionTimeMinutes = Double.isInfinite(waterRetention) ? null : waterRetention;
      performanceMetrics.minWaterRetentionTime = Separator.DEFAULT_MIN_WATER_RETENTION_TIME;
      performanceMetrics.waterRetentionTimeAboveMinimum = separator.isWaterRetentionTimeAboveMinimum();

      // Overall status
      performanceMetrics.allWithinLimits = separator.isWithinAllLimits();
    } catch (Exception e) {
      // If any calculation fails, leave metrics as null
    }
  }
}

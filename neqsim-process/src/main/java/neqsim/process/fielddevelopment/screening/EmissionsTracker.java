package neqsim.process.fielddevelopment.screening;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import neqsim.process.fielddevelopment.concept.FieldConcept;
import neqsim.process.fielddevelopment.concept.InfrastructureInput;
import neqsim.process.fielddevelopment.concept.OilEquivalent;
import neqsim.process.fielddevelopment.concept.ReservoirInput;
import neqsim.process.fielddevelopment.facility.BlockConfig;
import neqsim.process.fielddevelopment.facility.BlockType;
import neqsim.process.fielddevelopment.facility.FacilityConfig;
import neqsim.util.constants.PureGasDensity;

/**
 * Emissions tracker for concept-level CO2 intensity estimation.
 *
 * <p>
 * Estimates greenhouse gas emissions based on:
 * <ul>
 * <li>Power consumption (compression, pumping, etc.)</li>
 * <li>Flaring and venting</li>
 * <li>Fugitive emissions</li>
 * <li>CO2 from produced fluids (if vented)</li>
 * </ul>
 *
 * <p>
 * Provides CO2 intensity metrics (kg CO2e per boe) for concept comparison. Production is counted with
 * {@link OilEquivalent}: 1000 Sm3 gas is 6.29 boe, the same as 1 Sm3 oil. For an oil concept the well rate is oil, and
 * the associated gas from the gas-oil ratio is added to the production and is the basis for flaring, fugitive emissions
 * and vented CO2. Volumes in Sm3, at 15 &deg;C and 1 atm, are converted to mass with {@link PureGasDensity}.
 *
 * @author ESOL
 * @version 1.0
 */
public class EmissionsTracker {

  // Emission factors
  private static final double GAS_TURBINE_KG_CO2_PER_MWH = 500.0;
  private static final double GRID_POWER_KG_CO2_PER_MWH = 50.0; // Nordic grid
  private static final double FLARE_EFFICIENCY = 0.98;
  private static final double FLARE_KG_CO2_PER_SM3 = 2.75; // CO2 from CH4 combustion
  private static final double FUGITIVE_PERCENT = 0.01; // 0.01% fugitive emissions (modern facility)
  private static final double METHANE_GWP = 28.0; // IPCC AR5 100-year GWP

  // Power estimates (MW)
  private static final double COMPRESSION_MW_PER_STAGE = 5.0;
  private static final double TEG_REGEN_MW = 1.0;
  private static final double MEG_REGEN_MW = 2.0;
  private static final double CO2_REMOVAL_MW_PER_PERCENT = 1.0;
  private static final double BASE_FACILITY_MW = 2.0;

  /**
   * Creates a new emissions tracker.
   */
  public EmissionsTracker() {
    // Default constructor
  }

  /**
   * Estimates emissions for a concept with facility configuration.
   *
   * @param concept field concept
   * @param facilityConfig facility configuration
   * @return emissions report
   */
  public EmissionsReport estimate(FieldConcept concept, FacilityConfig facilityConfig) {
    EmissionsReport.Builder builder = EmissionsReport.builder();

    // Estimate power consumption
    double totalPowerMW = estimatePowerConsumption(concept, facilityConfig);
    builder.totalPowerMW(totalPowerMW);

    // Determine power source and calculate power emissions
    InfrastructureInput.PowerSupply powerSupply = concept.getInfrastructure() != null
        ? concept.getInfrastructure().getPowerSupply()
        : InfrastructureInput.PowerSupply.GAS_TURBINE;

    double emissionFactor = getEmissionFactor(powerSupply);
    builder.powerSource(powerSupply.name());

    // Annual power emissions (assuming 8000 operating hours)
    double annualPowerEmissionsTonnes = totalPowerMW * 8000.0 * emissionFactor / 1000.0;
    builder.powerEmissionsTonnesPerYear(annualPowerEmissionsTonnes);
    builder.addEmissionSource("power_generation", annualPowerEmissionsTonnes);

    // Estimate flaring emissions
    double flaringEmissions = estimateFlaringEmissions(concept);
    builder.flaringEmissionsTonnesPerYear(flaringEmissions);
    builder.addEmissionSource("flaring", flaringEmissions);

    // Estimate fugitive emissions
    ConceptProduction production = ConceptProduction.of(concept);
    double fugitiveEmissions = estimateFugitiveEmissions(production.getGasSm3PerDay());
    builder.fugitiveEmissionsTonnesPerYear(fugitiveEmissions);
    builder.addEmissionSource("fugitive", fugitiveEmissions);

    // Vented CO2 (if CO2 removal without injection)
    double ventedCO2 = estimateVentedCO2(concept);
    builder.ventedCO2TonnesPerYear(ventedCO2);
    if (ventedCO2 > 0) {
      builder.addEmissionSource("vented_co2", ventedCO2);
    }

    // Total emissions
    double totalEmissions = annualPowerEmissionsTonnes + flaringEmissions + fugitiveEmissions + ventedCO2;
    builder.totalEmissionsTonnesPerYear(totalEmissions);

    // Calculate intensity
    double annualProductionBoe = production.getBoePerYear();
    if (annualProductionBoe > 0) {
      double intensity = totalEmissions * 1000.0 / annualProductionBoe; // kg CO2e per boe
      builder.intensityKgCO2PerBoe(intensity);
    }

    return builder.build();
  }

  /**
   * Quick emissions estimate without detailed facility config.
   *
   * @param concept field concept
   * @return emissions report
   */
  public EmissionsReport quickEstimate(FieldConcept concept) {
    return estimate(concept, null);
  }

  /**
   * Estimates lifecycle emissions from an annual production profile.
   *
   * <p>
   * The calculation scales compression and utility power with production load while keeping a fixed base-load
   * component. Flaring, fugitive emissions, and vented CO2 are calculated from annual gas throughput, so emissions
   * follow decline profiles rather than a single annual screening value.
   * </p>
   *
   * @param concept field concept
   * @param facilityConfig facility configuration
   * @param productionProfile annual production profile in Sm3/year for gas or bbl/year for oil
   * @return lifecycle emissions profile
   */
  public LifecycleEmissionsProfile estimateLifecycle(FieldConcept concept, FacilityConfig facilityConfig,
      Map<Integer, Double> productionProfile) {
    if (productionProfile == null || productionProfile.isEmpty()) {
      return LifecycleEmissionsProfile.empty();
    }

    EmissionsReport baseReport = estimate(concept, facilityConfig);
    boolean gasConcept = isGasConcept(concept);
    double peakProduction = 0.0;
    for (Double value : productionProfile.values()) {
      peakProduction = Math.max(peakProduction, value == null ? 0.0 : value.doubleValue());
    }

    InfrastructureInput.PowerSupply powerSupply = concept.getInfrastructure() != null
        ? concept.getInfrastructure().getPowerSupply()
        : InfrastructureInput.PowerSupply.GAS_TURBINE;
    double emissionFactor = getEmissionFactor(powerSupply);
    List<LifecycleEmissionsProfile.AnnualEmissions> annual = new ArrayList<LifecycleEmissionsProfile.AnnualEmissions>();

    TreeMap<Integer, Double> sortedProfile = new TreeMap<Integer, Double>(productionProfile);
    for (Map.Entry<Integer, Double> entry : sortedProfile.entrySet()) {
      double production = entry.getValue() == null ? 0.0 : entry.getValue().doubleValue();
      double loadFactor = peakProduction > 0.0 ? Math.min(1.0, production / peakProduction) : 0.0;
      double powerMw = baseReport.getTotalPowerMW() * (0.35 + 0.65 * loadFactor);
      double powerEmissionsTonnes = powerMw * 8000.0 * emissionFactor / 1000.0;
      double gasProductionSm3d = getAnnualGasProductionSm3d(concept, production, gasConcept);
      double flaringEmissionsTonnes = gasProductionSm3d * 0.001 * 365.0 * FLARE_EFFICIENCY * FLARE_KG_CO2_PER_SM3
          / 1000.0;
      double fugitiveEmissionsTonnes = estimateFugitiveEmissions(gasProductionSm3d);
      double ventedCo2Tonnes = estimateAnnualVentedCO2(concept, gasProductionSm3d);
      double productionBoe = getAnnualProductionBoe(concept, production, gasConcept);
      annual.add(new LifecycleEmissionsProfile.AnnualEmissions(entry.getKey(), production, productionBoe, loadFactor,
          powerMw, powerSupply.name(), powerEmissionsTonnes, flaringEmissionsTonnes, fugitiveEmissionsTonnes,
          ventedCo2Tonnes));
    }
    return new LifecycleEmissionsProfile(annual);
  }

  private double estimatePowerConsumption(FieldConcept concept, FacilityConfig facilityConfig) {
    double power = BASE_FACILITY_MW;

    if (facilityConfig != null) {
      // Compression
      for (BlockConfig block : facilityConfig.getBlocksOfType(BlockType.COMPRESSION)) {
        int stages = block.getIntParameter("stages", 1);
        power += stages * COMPRESSION_MW_PER_STAGE;
      }

      // TEG dehydration
      if (facilityConfig.hasBlock(BlockType.TEG_DEHYDRATION)) {
        power += TEG_REGEN_MW;
      }

      // MEG regeneration
      if (facilityConfig.hasBlock(BlockType.MEG_REGENERATION)) {
        power += MEG_REGEN_MW;
      }

      // CO2 removal
      if (facilityConfig.hasCo2Removal() && concept.getReservoir() != null) {
        power += concept.getReservoir().getCo2Percent() * CO2_REMOVAL_MW_PER_PERCENT;
      }
    } else {
      // Estimate based on concept alone
      if (concept.needsCO2Removal()) {
        power += 5.0;
      }
      if (concept.needsDehydration()) {
        power += 2.0;
      }
      if (concept.getWells() != null) {
        // Assume ~2 stages compression of the produced gas for most cases
        power += (ConceptProduction.of(concept).getGasSm3PerDay() / 1e6) * 3.0;
      }
    }

    return power;
  }

  private double getEmissionFactor(InfrastructureInput.PowerSupply powerSupply) {
    switch (powerSupply) {
    case POWER_FROM_SHORE:
      return GRID_POWER_KG_CO2_PER_MWH;
    case GAS_TURBINE:
      return GAS_TURBINE_KG_CO2_PER_MWH;
    case COMBINED_CYCLE:
      return GAS_TURBINE_KG_CO2_PER_MWH * 0.7; // More efficient
    case DIESEL:
      return GAS_TURBINE_KG_CO2_PER_MWH * 1.2; // Less efficient
    default:
      return GAS_TURBINE_KG_CO2_PER_MWH;
    }
  }

  /**
   * Estimates emissions from routine flaring and pilot flames.
   *
   * @param concept field concept
   * @return flaring emissions in tonnes CO2 per year
   */
  private double estimateFlaringEmissions(FieldConcept concept) {
    // Assume that 0.1% of the produced gas is flared
    double flaredSm3d = ConceptProduction.of(concept).getGasSm3PerDay() * 0.001;
    double annualFlaredSm3 = flaredSm3d * 365.0;

    return annualFlaredSm3 * FLARE_KG_CO2_PER_SM3 / 1000.0; // tonnes
  }

  private double estimateFugitiveEmissions(double productionSm3d) {
    // Fugitive methane emissions
    double fugitiveSm3d = productionSm3d * FUGITIVE_PERCENT / 100.0;
    double annualFugitiveSm3 = fugitiveSm3d * 365.0;

    double methaneKg = annualFugitiveSm3 * PureGasDensity.METHANE_KG_PER_SM3;
    return methaneKg * METHANE_GWP / 1000.0; // tonnes CO2e
  }

  /**
   * Estimates the CO2 that is removed from the produced gas and vented at the plateau rate.
   *
   * @param concept field concept
   * @return vented CO2 in tonnes per year
   */
  private double estimateVentedCO2(FieldConcept concept) {
    return estimateAnnualVentedCO2(concept, ConceptProduction.of(concept).getGasSm3PerDay());
  }

  /**
   * Checks if a production profile for the concept is given as gas.
   *
   * @param concept field concept
   * @return true for a gas profile in Sm3/year, false for an oil profile in bbl/year
   */
  private boolean isGasConcept(FieldConcept concept) {
    if (concept.getReservoir() == null) {
      return true;
    }
    ReservoirInput.FluidType fluidType = concept.getReservoir().getFluidType();
    return fluidType == ReservoirInput.FluidType.LEAN_GAS || fluidType == ReservoirInput.FluidType.RICH_GAS
        || fluidType == ReservoirInput.FluidType.GAS_CONDENSATE;
  }

  /**
   * Gets the average gas rate for one year of a production profile.
   *
   * @param concept field concept
   * @param annualProduction production in Sm3/year for a gas concept or bbl/year for an oil concept
   * @param gasConcept true for a gas concept
   * @return gas rate in Sm3/d, for an oil concept the associated gas
   */
  private double getAnnualGasProductionSm3d(FieldConcept concept, double annualProduction, boolean gasConcept) {
    if (gasConcept) {
      return annualProduction / 365.0;
    }
    double oilSm3PerYear = OilEquivalent.barrelsToOilSm3(annualProduction);
    return oilSm3PerYear * ConceptProduction.getGasOilRatio(concept.getReservoir()) / 365.0;
  }

  /**
   * Estimates the CO2 that is removed from the produced gas and vented. Without storage, all removed CO2 is vented.
   *
   * @param concept field concept
   * @param gasProductionSm3d gas rate in Sm3/d
   * @return vented CO2 in tonnes per year
   */
  private double estimateAnnualVentedCO2(FieldConcept concept, double gasProductionSm3d) {
    if (concept.getReservoir() == null || !concept.needsCO2Removal()) {
      return 0.0;
    }
    double co2Percent = concept.getReservoir().getCo2Percent();
    double annualCO2Sm3 = gasProductionSm3d * co2Percent / 100.0 * 365.0;
    return annualCO2Sm3 * PureGasDensity.CO2_KG_PER_SM3 / 1000.0;
  }

  /**
   * Converts one year of a production profile to barrels of oil equivalent.
   *
   * @param concept field concept
   * @param annualProduction production in Sm3/year for a gas concept or bbl/year for an oil concept
   * @param gasConcept true for a gas concept
   * @return production in boe/year, for an oil concept with the associated gas
   */
  private double getAnnualProductionBoe(FieldConcept concept, double annualProduction, boolean gasConcept) {
    if (gasConcept) {
      return OilEquivalent.gasSm3ToBoe(annualProduction);
    }
    double gasSm3PerYear = getAnnualGasProductionSm3d(concept, annualProduction, false) * 365.0;
    return annualProduction + OilEquivalent.gasSm3ToBoe(gasSm3PerYear);
  }

  /**
   * Emissions report from screening.
   */
  public static final class EmissionsReport implements Serializable {
    private static final long serialVersionUID = 1000L;

    private final double totalPowerMW;
    private final String powerSource;
    private final double powerEmissionsTonnesPerYear;
    private final double flaringEmissionsTonnesPerYear;
    private final double fugitiveEmissionsTonnesPerYear;
    private final double ventedCO2TonnesPerYear;
    private final double totalEmissionsTonnesPerYear;
    private final double intensityKgCO2PerBoe;
    private final Map<String, Double> emissionSources;

    private EmissionsReport(Builder builder) {
      this.totalPowerMW = builder.totalPowerMW;
      this.powerSource = builder.powerSource;
      this.powerEmissionsTonnesPerYear = builder.powerEmissionsTonnesPerYear;
      this.flaringEmissionsTonnesPerYear = builder.flaringEmissionsTonnesPerYear;
      this.fugitiveEmissionsTonnesPerYear = builder.fugitiveEmissionsTonnesPerYear;
      this.ventedCO2TonnesPerYear = builder.ventedCO2TonnesPerYear;
      this.totalEmissionsTonnesPerYear = builder.totalEmissionsTonnesPerYear;
      this.intensityKgCO2PerBoe = builder.intensityKgCO2PerBoe;
      this.emissionSources = new LinkedHashMap<>(builder.emissionSources);
    }

    public static Builder builder() {
      return new Builder();
    }

    // Getters
    public double getTotalPowerMW() {
      return totalPowerMW;
    }

    public String getPowerSource() {
      return powerSource;
    }

    public double getPowerEmissionsTonnesPerYear() {
      return powerEmissionsTonnesPerYear;
    }

    public double getFlaringEmissionsTonnesPerYear() {
      return flaringEmissionsTonnesPerYear;
    }

    public double getFugitiveEmissionsTonnesPerYear() {
      return fugitiveEmissionsTonnesPerYear;
    }

    public double getVentedCO2TonnesPerYear() {
      return ventedCO2TonnesPerYear;
    }

    public double getTotalEmissionsTonnesPerYear() {
      return totalEmissionsTonnesPerYear;
    }

    public double getIntensityKgCO2PerBoe() {
      return intensityKgCO2PerBoe;
    }

    public Map<String, Double> getEmissionSources() {
      return new LinkedHashMap<>(emissionSources);
    }

    /**
     * Classifies the intensity as low/medium/high.
     *
     * @return intensity classification
     */
    public String getIntensityClass() {
      if (intensityKgCO2PerBoe < 10) {
        return "LOW";
      } else if (intensityKgCO2PerBoe < 25) {
        return "MEDIUM";
      } else {
        return "HIGH";
      }
    }

    /**
     * Gets summary suitable for reporting.
     *
     * @return summary string
     */
    public String getSummary() {
      StringBuilder sb = new StringBuilder();
      sb.append("Emissions Assessment:\n");
      sb.append("  Power: ").append(String.format("%.1f", totalPowerMW)).append(" MW (").append(powerSource)
          .append(")\n");
      sb.append("  Annual emissions: ").append(String.format("%.0f", totalEmissionsTonnesPerYear))
          .append(" tonnes CO2e\n");
      sb.append("    - Power: ").append(String.format("%.0f", powerEmissionsTonnesPerYear)).append(" t\n");
      sb.append("    - Flaring: ").append(String.format("%.0f", flaringEmissionsTonnesPerYear)).append(" t\n");
      sb.append("    - Fugitive: ").append(String.format("%.0f", fugitiveEmissionsTonnesPerYear)).append(" t\n");
      if (ventedCO2TonnesPerYear > 0) {
        sb.append("    - Vented CO2: ").append(String.format("%.0f", ventedCO2TonnesPerYear)).append(" t\n");
      }
      sb.append("  Intensity: ").append(String.format("%.1f", intensityKgCO2PerBoe)).append(" kg CO2e/boe (")
          .append(getIntensityClass()).append(")\n");
      return sb.toString();
    }

    @Override
    public String toString() {
      return String.format("EmissionsReport[%.0f t/yr, %.1f kg/boe (%s)]", totalEmissionsTonnesPerYear,
          intensityKgCO2PerBoe, getIntensityClass());
    }

    /**
     * Builder for EmissionsReport.
     */
    public static final class Builder {
      private double totalPowerMW;
      private String powerSource = "UNKNOWN";
      private double powerEmissionsTonnesPerYear;
      private double flaringEmissionsTonnesPerYear;
      private double fugitiveEmissionsTonnesPerYear;
      private double ventedCO2TonnesPerYear;
      private double totalEmissionsTonnesPerYear;
      private double intensityKgCO2PerBoe;
      private final Map<String, Double> emissionSources = new LinkedHashMap<>();

      public Builder totalPowerMW(double mw) {
        this.totalPowerMW = mw;
        return this;
      }

      public Builder powerSource(String source) {
        this.powerSource = source;
        return this;
      }

      public Builder powerEmissionsTonnesPerYear(double tonnes) {
        this.powerEmissionsTonnesPerYear = tonnes;
        return this;
      }

      public Builder flaringEmissionsTonnesPerYear(double tonnes) {
        this.flaringEmissionsTonnesPerYear = tonnes;
        return this;
      }

      public Builder fugitiveEmissionsTonnesPerYear(double tonnes) {
        this.fugitiveEmissionsTonnesPerYear = tonnes;
        return this;
      }

      public Builder ventedCO2TonnesPerYear(double tonnes) {
        this.ventedCO2TonnesPerYear = tonnes;
        return this;
      }

      public Builder totalEmissionsTonnesPerYear(double tonnes) {
        this.totalEmissionsTonnesPerYear = tonnes;
        return this;
      }

      public Builder intensityKgCO2PerBoe(double intensity) {
        this.intensityKgCO2PerBoe = intensity;
        return this;
      }

      public Builder addEmissionSource(String source, double tonnes) {
        this.emissionSources.put(source, tonnes);
        return this;
      }

      public EmissionsReport build() {
        return new EmissionsReport(this);
      }
    }
  }
}

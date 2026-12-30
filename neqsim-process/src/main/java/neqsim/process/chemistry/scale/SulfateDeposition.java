package neqsim.process.chemistry.scale;

import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import neqsim.pvtsimulation.flowassurance.ScaleBrineActivities;
import neqsim.pvtsimulation.flowassurance.ScalePredictionCalculator;

/**
 * Plug-flow screening of one anhydrous sulfate mineral in a water-filled tube. Supersaturated dissolved ions form
 * suspended solid with a first-order relaxation rate. Suspended solid attaches to the wall with a separate deposition
 * velocity. An optional parallel surface reaction consumes dissolved ions directly at a finite kinetic rate. The
 * solution is analytic over a uniform segment with activity coefficients frozen at its inlet. Re-evaluation at the next
 * segment couples local pressure, temperature and ionic depletion. Each profile represents a fresh parcel on a
 * kg-of-water basis. The brine volume rate and solvent loading are actual operating values.
 *
 * @author ESOL
 * @version 1.0
 */
public final class SulfateDeposition implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final String SULFATE = "SO4--";
  private final ScaleMineral mineral;
  private final ScaleBrineActivities.Model model;
  private final Map<String, Double> feed;
  private final double waterKgPerM3;
  private final double brineFlowM3S;
  private final double formationRatePerS;
  private final double attachmentVelocityMs;
  private final double directGrowthVelocityMs;

  /**
   * Defines a fully mixed, single-liquid-phase transport case.
   *
   * @param mineral BARITE or CELESTITE
   * @param model aqueous electrolyte activity model
   * @param feedMolKg charge-balanced ion molalities on a kg-of-solvent-water basis
   * @param waterKgPerM3 solvent water in each actual cubic metre of brine (kg/m3)
   * @param brineFlowM3S positive operating volumetric flow of brine (m3/s)
   * @param formationRatePerS bulk relaxation rate (1/s)
   * @param attachmentVelocityMs net particle attachment velocity for clean tube wall (m/s)
   */
  public SulfateDeposition(ScaleMineral mineral, ScaleBrineActivities.Model model, Map<String, Double> feedMolKg,
      double waterKgPerM3, double brineFlowM3S, double formationRatePerS, double attachmentVelocityMs) {
    this(mineral, model, feedMolKg, waterKgPerM3, brineFlowM3S, formationRatePerS, attachmentVelocityMs, 0.0);
  }

  /**
   * Configures the competing bulk and direct wall-growth pathways. Direct growth consumes supersaturated dissolved ions
   * according to a surface velocity times the locally available excess concentration.
   *
   * @param mineral BARITE or CELESTITE
   * @param model electrolyte activity model
   * @param feedMolKg charge-balanced ion molalities in mol/kg water
   * @param waterKgPerM3 solvent water per actual cubic metre of brine (kg/m3)
   * @param brineFlowM3S operating brine flow (m3/s)
   * @param formationRatePerS formation of suspended solids (1/s)
   * @param attachmentVelocityMs particle capture at the wall (m/s)
   * @param directGrowthVelocityMs net surface growth from dissolved ions (m/s)
   */
  public SulfateDeposition(ScaleMineral mineral, ScaleBrineActivities.Model model, Map<String, Double> feedMolKg,
      double waterKgPerM3, double brineFlowM3S, double formationRatePerS, double attachmentVelocityMs,
      double directGrowthVelocityMs) {
    if (mineral != ScaleMineral.BARITE && mineral != ScaleMineral.CELESTITE) {
      throw new IllegalArgumentException("Select BARITE or CELESTITE for anhydrous sulfate transport");
    }
    if (!Double.isFinite(waterKgPerM3) || waterKgPerM3 <= 0.0 || !Double.isFinite(brineFlowM3S) || brineFlowM3S <= 0.0
        || !Double.isFinite(formationRatePerS) || formationRatePerS < 0.0 || !Double.isFinite(attachmentVelocityMs)
        || attachmentVelocityMs < 0.0 || !Double.isFinite(directGrowthVelocityMs) || directGrowthVelocityMs < 0.0) {
      throw new IllegalArgumentException("Specify finite positive water loading and flow and nonnegative rates");
    }
    this.mineral = mineral;
    this.model = Objects.requireNonNull(model, "model");
    this.feed = Collections.unmodifiableMap(new LinkedHashMap<String, Double>(feedMolKg));
    this.waterKgPerM3 = waterKgPerM3;
    this.brineFlowM3S = brineFlowM3S;
    this.formationRatePerS = formationRatePerS;
    this.attachmentVelocityMs = attachmentVelocityMs;
    this.directGrowthVelocityMs = directGrowthVelocityMs;
  }

  /**
   * Creates a fresh profile with clear feed and uninhibited attachment.
   *
   * @return material balance to advance from the inlet
   */
  public Profile newProfile() {
    return new Profile(1.0);
  }

  /**
   * Reduces the wall capture and direct growth rates by the specified net inhibitor effectiveness.
   *
   * @param efficiency fraction in [0,1]
   * @return a fresh profile
   */
  Profile newProfile(double efficiency) {
    return new Profile(1.0 - efficiency);
  }

  /**
   * Returns the crystal being tracked in this case.
   *
   * @return mineral identity and solid properties
   */
  public ScaleMineral getMineral() {
    return mineral;
  }

  /**
   * Computes the mass rate of solvent used for scaling parcel-specific inventories to process totals.
   *
   * @return kg water/s
   */
  public double getWaterMassRateKgS() {
    return brineFlowM3S * waterKgPerM3;
  }

  /**
   * Solves the 1:1 salt activity product for the locally available excess. The rationalized small root avoids
   * cancellation near saturation and preserves the limiting-reagent bound.
   *
   * @param metal dissolved metal in mol/kg water
   * @param sulfate dissolved sulfate in mol/kg water
   * @param ratio ion activity product divided by Ksp
   * @return supersaturated excess in mol/kg water
   */
  private static double supersaturatedExcess(double metal, double sulfate, double ratio) {
    if (ratio <= 1.0) {
      return 0.0;
    }
    double product = metal * sulfate;
    double root = Math.hypot(metal - sulfate, 2.0 * Math.sqrt(product / ratio));
    double excess = 2.0 * product * (1.0 - 1.0 / ratio) / (metal + sulfate + root);
    return Math.min(excess, Math.min(metal, sulfate));
  }

  /**
   * Material state along a single traversal of the tube. Wall pickup is irreversible.
   */
  public final class Profile {
    private final Map<String, Double> dissolved = new LinkedHashMap<String, Double>(feed);
    private final double attachmentMs;
    private final double directGrowthMs;
    private double suspended;
    private double wall;
    private double lastWall;
    private double lastSI;
    private String datasetId;
    private List<String> omittedSourceRows = Collections.emptyList();

    /**
     * Starts with feed molalities and no suspended particles.
     *
     * @param wallRateMultiplier fraction of the uninhibited net rates
     */
    private Profile(double wallRateMultiplier) {
      attachmentMs = attachmentVelocityMs * wallRateMultiplier;
      directGrowthMs = directGrowthVelocityMs * wallRateMultiplier;
    }

    /**
     * Advances one physical pipe interval. The local water basis is conserved because both available solids are
     * anhydrous. A zero-length interval evaluates SI and transports the parcel without reaction.
     *
     * @param lengthM interval length (m)
     * @param diameterM clean wetted inside diameter (m)
     * @param temperatureK local brine temperature (K)
     * @param pressureBara local absolute pressure (bar)
     */
    public void advance(double lengthM, double diameterM, double temperatureK, double pressureBara) {
      if (!Double.isFinite(lengthM) || lengthM < 0.0 || !Double.isFinite(diameterM) || diameterM <= 0.0) {
        throw new IllegalArgumentException("Specify finite nonnegative length and positive inside diameter");
      }
      ScaleBrineActivities activities = ScaleBrineActivities.evaluate(model, temperatureK, pressureBara, dissolved);
      String metal = mineral.getCation();
      double metalMol = getDissolvedMolKg(metal);
      double sulfateMol = getDissolvedMolKg(SULFATE);
      ScalePredictionCalculator salts = new ScalePredictionCalculator();
      salts.setTemperatureCelsius(temperatureK - 273.15);
      salts.setPressureBara(pressureBara);
      double ksp = mineral == ScaleMineral.BARITE ? salts.getKspBarite() : salts.getKspCelestite();
      if (!Double.isFinite(ksp) || ksp <= 0.0) {
        throw new IllegalArgumentException("Invalid mineral solubility at the specified state");
      }
      double ratio = activities.getActivity(metal) * activities.getActivity(SULFATE) / ksp;
      if (!Double.isFinite(ratio) || ratio < 0.0) {
        throw new IllegalStateException("Invalid sulfate activity product");
      }
      double excess = supersaturatedExcess(metalMol, sulfateMol, ratio);
      double time = lengthM * Math.PI * diameterM * diameterM / (4.0 * brineFlowM3S);
      double bulk = formationRatePerS * time;
      double direct = 4.0 * directGrowthMs * time / diameterM;
      double consumption = bulk + direct;
      double capture = 4.0 * attachmentMs * time / diameterM;
      if (!Double.isFinite(consumption) || !Double.isFinite(capture)) {
        throw new IllegalArgumentException("Non-finite residence time or dimensionless kinetic rate");
      }
      double consumed = excess * -Math.expm1(-consumption);
      double formed = consumption == 0.0 ? 0.0 : consumed * (bulk / consumption);
      // Integrate the continuously produced particles over their remaining residence time.
      double difference = Math.abs(capture - consumption);
      double survivingNew = excess * (bulk * Math.exp(-Math.min(capture, consumption)))
          * (difference == 0.0 ? 1.0 : -Math.expm1(-difference) / difference);
      double captured = capture == 0.0 ? 0.0 : suspended * -Math.expm1(-capture) + Math.max(0.0, formed - survivingNew);
      captured = Math.min(captured, suspended + formed);
      suspended = suspended + formed - captured;
      lastWall = (consumed - formed) + captured;
      wall += lastWall;
      if (consumed > 0.0) {
        dissolved.put(metal, metalMol - consumed);
        dissolved.put(SULFATE, sulfateMol - consumed);
      }
      lastSI = Math.log10(ratio);
      datasetId = activities.getDatasetId();
      omittedSourceRows = activities.getOmittedSourceRows();
    }

    /**
     * Returns a remaining dissolved concentration.
     *
     * @param name NeqSim ion name
     * @return dissolved mol/kg water, zero for an absent ion
     */
    public double getDissolvedMolKg(String name) {
      return dissolved.getOrDefault(name, 0.0);
    }

    /**
     * Returns the pass-through solid at the end of the last interval.
     *
     * @return suspended formula moles/kg water
     */
    public double getSuspendedMolKg() {
      return suspended;
    }

    /**
     * Returns the solid captured in the last interval.
     *
     * @return deposited formula moles/kg water
     */
    public double getLastWallMolKg() {
      return lastWall;
    }

    /**
     * Returns the mineral saturation index at the entrance of the last interval.
     *
     * @return log10(IAP/Ksp), negative infinity if a reagent is absent
     */
    public double getLastSI() {
      return lastSI;
    }

    /**
     * Reports balances and model evidence at the current location.
     *
     * @return detached map of operating inputs and inventories
     */
    public Map<String, Object> toMap() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      result.put("mineral", mineral.name());
      result.put("formula", mineral.getFormula());
      result.put("densityKgM3", mineral.getDensityKgM3());
      result.put("molarVolumeM3Mol", mineral.getMolarVolumeM3Mol());
      result.put("activityModel", model.name());
      result.put("dataset", datasetId);
      result.put("omittedPitzerSourceRows", omittedSourceRows);
      result.put("feedMolKgWater", feed);
      result.put("dissolvedMolKgWater", Collections.unmodifiableMap(new LinkedHashMap<String, Double>(dissolved)));
      result.put("suspendedMolKgWater", suspended);
      result.put("depositedMolKgWater", wall);
      result.put("waterKgPerM3Brine", waterKgPerM3);
      result.put("brineFlowM3S", brineFlowM3S);
      result.put("formationRatePerS", formationRatePerS);
      result.put("effectiveAttachmentVelocityMs", attachmentMs);
      result.put("effectiveDirectGrowthVelocityMs", directGrowthMs);
      result.put("qualification", "OUT_OF_DOMAIN");
      result.put("calibrationDomain",
          mineral == ScaleMineral.BARITE
              ? "Lu et al. 2020, 316 stainless steel, 5.334 mm ID, 1 molal NaCl, 120 C bath; "
                  + "run 4 wall mass fitted at 240 mL/h, run 3 tested at 720 mL/h. Peak location outside measured band."
              : "No measured celestite wall rate used for calibration");
      result.put("reference", mineral == ScaleMineral.BARITE ? "10.1021/acs.iecr.0c00112; 10.3389/fmats.2023.1198176"
          : "10.1016/0016-7037(87)90007-X (solubility)");
      result.put("assumptions", "Liquid-filled tube, premixed feed, constant operating throughput, "
          + "irreversible suspended-particle capture, compact crystals and activity coefficients frozen per interval");
      return result;
    }
  }
}

package neqsim.process.chemistry.flocculation;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import neqsim.process.chemistry.flocculation.FlocculantProduct.DoseBasis;

/**
 * One measured bottle (jar) test point: a product dose, the test conditions and the measured residual.
 *
 * <p>
 * The campaign identifier names the test series the point belongs to, for example a sampling date and a laboratory. It
 * is what makes a held-out validation independent: validation points have to come from campaigns that did not
 * contribute to the fit.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class BottleTestRecord implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Identifier of the test campaign the point belongs to. */
  private final String campaignId;

  /** Dosed amount of product as delivered. */
  private final double productDose;

  /** Basis of the product dose. */
  private final DoseBasis doseBasis;

  /** Conditions of the test. */
  private final FlocculationConditions conditions;

  /** Measured concentration of dispersed oil or solids after treatment in mg/L. */
  private final double measuredOutletConcentrationMgL;

  /** Reference to the laboratory report or data file the point was read from. */
  private String sourceReference;

  /**
   * Creates a bottle-test point.
   *
   * @param campaignId identifier of the test campaign, not empty
   * @param productDose dosed amount of product as delivered, not negative
   * @param doseBasis basis of the product dose
   * @param conditions complete test conditions
   * @param measuredOutletConcentrationMgL measured concentration after treatment in mg/L, not negative
   * @throws IllegalArgumentException if an argument is missing, incomplete or outside its physical range
   */
  public BottleTestRecord(String campaignId, double productDose, DoseBasis doseBasis, FlocculationConditions conditions,
      double measuredOutletConcentrationMgL) {
    if (campaignId == null || campaignId.trim().isEmpty()) {
      throw new IllegalArgumentException("A bottle-test record needs a campaign identifier");
    }
    if (doseBasis == null) {
      throw new IllegalArgumentException("A bottle-test record needs a dose basis");
    }
    if (!(productDose >= 0.0) || Double.isInfinite(productDose)) {
      throw new IllegalArgumentException("Product dose must be finite and not negative, got " + productDose);
    }
    if (conditions == null) {
      throw new IllegalArgumentException("A bottle-test record needs test conditions");
    }
    FlocculationConditions snapshot = copyConditions(conditions);
    if (!snapshot.getInvalidInputs().isEmpty()) {
      throw new IllegalArgumentException("Bottle-test conditions are incomplete: " + snapshot.getInvalidInputs());
    }
    if (!(measuredOutletConcentrationMgL >= 0.0) || Double.isInfinite(measuredOutletConcentrationMgL)) {
      throw new IllegalArgumentException(
          "Measured outlet concentration must be finite and not negative, got " + measuredOutletConcentrationMgL);
    }
    this.campaignId = campaignId.trim();
    this.productDose = productDose;
    this.doseBasis = doseBasis;
    this.conditions = snapshot;
    this.measuredOutletConcentrationMgL = measuredOutletConcentrationMgL;
  }

  /**
   * Copies the measured conditions so later edits to an operating point cannot change calibration evidence.
   *
   * @param source conditions to copy
   * @return independent conditions with the same input values
   */
  private static FlocculationConditions copyConditions(FlocculationConditions source) {
    return new FlocculationConditions()
        .setWaterChemistry(source.getTemperatureC(), source.getPH(), source.getSalinityMgL())
        .setWaterProperties(source.getWaterDensityKgM3(), source.getWaterViscosityPas())
        .setParticles(source.getInletConcentrationMgL(), source.getParticleDiameterUm(),
            source.getParticleGeometricStdDev(), source.getParticleDensityKgM3())
        .setMixing(source.getVelocityGradientPerS(), source.getMixingTimeS())
        .setSettling(source.getSettlingTimeS(), source.getSettlingDepthM(), source.getSettlingRegime());
  }

  /**
   * Sets the reference to the laboratory report or data file.
   *
   * @param sourceReference document reference
   * @return this record
   */
  public BottleTestRecord setSourceReference(String sourceReference) {
    this.sourceReference = sourceReference;
    return this;
  }

  /**
   * Returns the campaign identifier.
   *
   * @return campaign identifier
   */
  public String getCampaignId() {
    return campaignId;
  }

  /**
   * Returns the product dose.
   *
   * @return dosed amount of product in the unit of the dose basis
   */
  public double getProductDose() {
    return productDose;
  }

  /**
   * Returns the dose basis.
   *
   * @return basis of the product dose
   */
  public DoseBasis getDoseBasis() {
    return doseBasis;
  }

  /**
   * Returns an independent copy of the recorded test conditions.
   *
   * @return conditions of the test
   */
  public FlocculationConditions getConditions() {
    return copyConditions(conditions);
  }

  /**
   * Returns the measured concentration after treatment.
   *
   * @return concentration in mg/L
   */
  public double getMeasuredOutletConcentrationMgL() {
    return measuredOutletConcentrationMgL;
  }

  /**
   * Returns the measured residual fraction.
   *
   * @return measured outlet concentration divided by the inlet concentration
   */
  public double getMeasuredResidualFraction() {
    return measuredOutletConcentrationMgL / conditions.getInletConcentrationMgL();
  }

  /**
   * Returns the source reference.
   *
   * @return document reference, or null when not set
   */
  public String getSourceReference() {
    return sourceReference;
  }

  /**
   * Exports the record.
   *
   * @return ordered map of the record
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("campaignId", campaignId);
    map.put("productDose", Double.valueOf(productDose));
    map.put("doseBasis", doseBasis.name());
    map.put("measuredOutletConcentrationMgL", Double.valueOf(measuredOutletConcentrationMgL));
    map.put("sourceReference", sourceReference);
    map.put("conditions", conditions.toMap());
    return map;
  }
}

package neqsim.process.chemistry.flocculation;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Identity and active-dose conversion for one commercial flocculant product.
 *
 * <p>
 * A flocculant response is specific to the product, and often to the batch. This class therefore carries the evidence
 * that says which product a calibration belongs to (product name, batch, safety data sheet revision) together with the
 * two properties needed to convert a dosed product amount into an active concentration: the active mass fraction and
 * the product density. Nothing has a default value. A calibration is refused while any identity field is missing, see
 * {@link #getMissingIdentityFields()}.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class FlocculantProduct implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /**
   * Chemistry family of the active ingredient. The family is recorded as evidence and is not used to select parameters.
   */
  public enum ChemistryClass {
    /** Cationic polyelectrolyte, for example polyDADMAC or a cationic polyacrylamide. */
    CATIONIC_POLYELECTROLYTE,
    /** Anionic polyelectrolyte, for example a hydrolysed polyacrylamide. */
    ANIONIC_POLYELECTROLYTE,
    /** Non-ionic polymer, for example polyacrylamide or polyethylene oxide. */
    NONIONIC_POLYMER,
    /** Inorganic coagulant, for example an aluminium or iron salt. */
    INORGANIC_COAGULANT,
    /** Formulated blend of several active ingredients. */
    BLEND,
    /** Chemistry family not disclosed by the supplier. */
    UNDISCLOSED;
  }

  /**
   * Basis in which a product dose is stated.
   */
  public enum DoseBasis {
    /** Parts per million by volume: microlitre of product per litre of water. */
    PPM_VOLUME,
    /** Parts per million by mass: milligram of product per kilogram of water. */
    PPM_MASS,
    /** Milligram of product per litre of water. */
    MG_PRODUCT_PER_LITRE;
  }

  /** Commercial product name. */
  private String productName;

  /** Batch or lot identifier of the tested product. */
  private String batchId;

  /** Revision or date of the safety data sheet that states the active content. */
  private String safetyDataSheetRevision;

  /** Chemistry family of the active ingredient. */
  private ChemistryClass chemistryClass;

  /** Active ingredient mass fraction of the product as delivered, 0 to 1. */
  private double activeMassFraction = Double.NaN;

  /** Density of the product as delivered in kg/m3. */
  private double productDensityKgM3 = Double.NaN;

  /**
   * Creates a product without identity. All fields must be set before the product can be used in a calibration.
   */
  public FlocculantProduct() {
  }

  /**
   * Creates a product with a name. The remaining identity fields must be set before calibration.
   *
   * @param productName commercial product name
   */
  public FlocculantProduct(String productName) {
    this.productName = productName;
  }

  /**
   * Sets the commercial product name.
   *
   * @param productName commercial product name
   * @return this product
   */
  public FlocculantProduct setProductName(String productName) {
    this.productName = productName;
    return this;
  }

  /**
   * Sets the batch or lot identifier of the tested product.
   *
   * @param batchId batch or lot identifier
   * @return this product
   */
  public FlocculantProduct setBatchId(String batchId) {
    this.batchId = batchId;
    return this;
  }

  /**
   * Sets the revision or date of the safety data sheet that states the active content.
   *
   * @param revision safety data sheet revision or date
   * @return this product
   */
  public FlocculantProduct setSafetyDataSheetRevision(String revision) {
    this.safetyDataSheetRevision = revision;
    return this;
  }

  /**
   * Sets the chemistry family of the active ingredient.
   *
   * @param chemistryClass chemistry family
   * @return this product
   */
  public FlocculantProduct setChemistryClass(ChemistryClass chemistryClass) {
    this.chemistryClass = chemistryClass;
    return this;
  }

  /**
   * Sets the active ingredient mass fraction of the product as delivered.
   *
   * @param massFraction active mass fraction, larger than 0 and at most 1
   * @return this product
   * @throws IllegalArgumentException if the fraction is not in the range (0, 1]
   */
  public FlocculantProduct setActiveMassFraction(double massFraction) {
    if (!(massFraction > 0.0 && massFraction <= 1.0)) {
      throw new IllegalArgumentException("Active mass fraction must be in (0, 1], got " + massFraction);
    }
    this.activeMassFraction = massFraction;
    return this;
  }

  /**
   * Sets the density of the product as delivered.
   *
   * @param densityKgM3 product density in kg/m3, larger than 0
   * @return this product
   * @throws IllegalArgumentException if the density is not positive and finite
   */
  public FlocculantProduct setProductDensityKgM3(double densityKgM3) {
    if (!(densityKgM3 > 0.0) || Double.isInfinite(densityKgM3)) {
      throw new IllegalArgumentException("Product density must be positive and finite, got " + densityKgM3);
    }
    this.productDensityKgM3 = densityKgM3;
    return this;
  }

  /**
   * Returns the commercial product name.
   *
   * @return product name, or null when not set
   */
  public String getProductName() {
    return productName;
  }

  /**
   * Returns the batch or lot identifier.
   *
   * @return batch identifier, or null when not set
   */
  public String getBatchId() {
    return batchId;
  }

  /**
   * Returns the safety data sheet revision.
   *
   * @return safety data sheet revision, or null when not set
   */
  public String getSafetyDataSheetRevision() {
    return safetyDataSheetRevision;
  }

  /**
   * Returns the chemistry family.
   *
   * @return chemistry family, or null when not set
   */
  public ChemistryClass getChemistryClass() {
    return chemistryClass;
  }

  /**
   * Returns the active mass fraction.
   *
   * @return active mass fraction, or NaN when not set
   */
  public double getActiveMassFraction() {
    return activeMassFraction;
  }

  /**
   * Returns the product density.
   *
   * @return product density in kg/m3, or NaN when not set
   */
  public double getProductDensityKgM3() {
    return productDensityKgM3;
  }

  /**
   * Lists the identity fields that are still missing.
   *
   * @return names of the missing fields, empty when the identity is complete
   */
  public List<String> getMissingIdentityFields() {
    List<String> missing = new ArrayList<String>();
    if (isEmpty(productName)) {
      missing.add("productName");
    }
    if (isEmpty(batchId)) {
      missing.add("batchId");
    }
    if (isEmpty(safetyDataSheetRevision)) {
      missing.add("safetyDataSheetRevision");
    }
    if (chemistryClass == null) {
      missing.add("chemistryClass");
    }
    if (Double.isNaN(activeMassFraction)) {
      missing.add("activeMassFraction");
    }
    if (Double.isNaN(productDensityKgM3)) {
      missing.add("productDensityKgM3");
    }
    return missing;
  }

  /**
   * Tells whether every identity field is set.
   *
   * @return true when the product can be used in a calibration
   */
  public boolean isIdentityComplete() {
    return getMissingIdentityFields().isEmpty();
  }

  /**
   * Converts a product dose into an active concentration in the treated water.
   *
   * <p>
   * A volumetric dose is multiplied by the product density, a mass dose by the water density, and the result by the
   * active mass fraction. One microlitre of product per litre of water with a product density of 1050 kg/m3 and 30 %
   * active content is 0.315 mg of active ingredient per litre.
   * </p>
   *
   * @param productDose dosed amount of product as delivered, in the unit of {@code basis}, not negative
   * @param basis basis of the product dose
   * @param waterDensityKgM3 density of the treated water in kg/m3, used only for {@link DoseBasis#PPM_MASS}
   * @return active concentration in mg of active ingredient per litre of water
   * @throws IllegalArgumentException if the dose is negative or the basis is null
   * @throws IllegalStateException if a property needed for the conversion is not set
   */
  public double toActiveDoseMgL(double productDose, DoseBasis basis, double waterDensityKgM3) {
    if (basis == null) {
      throw new IllegalArgumentException("Dose basis must be given");
    }
    if (!(productDose >= 0.0) || Double.isInfinite(productDose)) {
      throw new IllegalArgumentException("Product dose must be finite and not negative, got " + productDose);
    }
    if (Double.isNaN(activeMassFraction)) {
      throw new IllegalStateException("Active mass fraction of product '" + productName + "' is not set");
    }
    double productMgL;
    switch (basis) {
    case PPM_VOLUME:
      if (Double.isNaN(productDensityKgM3)) {
        throw new IllegalStateException("Density of product '" + productName + "' is not set");
      }
      productMgL = productDose * productDensityKgM3 / 1000.0;
      break;
    case PPM_MASS:
      if (!(waterDensityKgM3 > 0.0)) {
        throw new IllegalArgumentException("Water density must be positive for a mass based dose");
      }
      productMgL = productDose * waterDensityKgM3 / 1000.0;
      break;
    default:
      productMgL = productDose;
      break;
    }
    return productMgL * activeMassFraction;
  }

  /**
   * Returns a key that identifies the product and batch.
   *
   * @return product name and batch identifier joined by a slash
   */
  public String getIdentityKey() {
    return String.valueOf(productName) + "/" + String.valueOf(batchId);
  }

  /**
   * Exports the product identity.
   *
   * @return ordered map of the identity fields
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("productName", productName);
    map.put("batchId", batchId);
    map.put("safetyDataSheetRevision", safetyDataSheetRevision);
    map.put("chemistryClass", chemistryClass == null ? null : chemistryClass.name());
    map.put("activeMassFraction", Double.isNaN(activeMassFraction) ? null : Double.valueOf(activeMassFraction));
    map.put("productDensityKgM3", Double.isNaN(productDensityKgM3) ? null : Double.valueOf(productDensityKgM3));
    map.put("identityComplete", Boolean.valueOf(isIdentityComplete()));
    return map;
  }

  /**
   * Tells whether a text field is unset.
   *
   * @param text text to check
   * @return true when the text is null or only white space
   */
  private static boolean isEmpty(String text) {
    return text == null || text.trim().isEmpty();
  }
}

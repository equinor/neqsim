package neqsim.process.chemistry.scale;

/**
 * Crystal properties for converting molar flux to wall volume. Densities represent compact crystals without voids.
 *
 * @author ESOL
 * @version 1.0
 */
public enum ScaleMineral {
  /** Calcite, preserving the historical 37 cm3/mol kinetic conversion. */
  CALCITE("CaCO3", "Ca++", 0.100087, 0.100087 / 37.0e-6),
  /** Barite density used by Lu et al. (2020), DOI 10.1021/acs.iecr.0c00112. */
  BARITE("BaSO4", "Ba++", 0.23339, 4480.0),
  /** Celestite nominal crystal density, 3.96 g/cm3. */
  CELESTITE("SrSO4", "Sr++", 0.18368, 3960.0);

  private final String formula;
  private final String cation;
  private final double molarMassKgMol;
  private final double densityKgM3;

  /**
   * Describes a mineral formula unit and its compact solid.
   *
   * @param formula formula unit
   * @param cation NeqSim dissolved cation name
   * @param molarMassKgMol kg per mol of formula units
   * @param densityKgM3 crystal density in kg/m3
   */
  ScaleMineral(String formula, String cation, double molarMassKgMol, double densityKgM3) {
    this.formula = formula;
    this.cation = cation;
    this.molarMassKgMol = molarMassKgMol;
    this.densityKgM3 = densityKgM3;
  }

  /**
   * Identifies the deposit.
   *
   * @return mineral formula
   */
  public String getFormula() {
    return formula;
  }

  /**
   * Identifies the metal consumed.
   *
   * @return database component name
   */
  public String getCation() {
    return cation;
  }

  /**
   * Returns the formula mass.
   *
   * @return kg/mol
   */
  public double getMolarMassKgMol() {
    return molarMassKgMol;
  }

  /**
   * Returns the compact-solid density.
   *
   * @return kg/m3
   */
  public double getDensityKgM3() {
    return densityKgM3;
  }

  /**
   * Returns the volume occupied by one mole of deposit.
   *
   * @return m3/mol
   */
  public double getMolarVolumeM3Mol() {
    return molarMassKgMol / densityKgM3;
  }
}

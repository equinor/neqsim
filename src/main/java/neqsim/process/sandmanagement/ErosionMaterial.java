package neqsim.process.sandmanagement;

/**
 * Target materials for the DNV-RP-O501 erosion response model with quartz sand as erosive agent.
 *
 * <p>
 * Values are those of Table 3-2 of DNV-RP-O501 (August 2015, amended September 2025): mass density {@code rho_t}
 * [kg/m3], material coefficient {@code K} [(m/s)^-n], velocity exponent {@code n} and the angle dependency (ductile or
 * brittle) used by the function {@code F(alpha)}.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public enum ErosionMaterial {
  /** Carbon steel. */
  CARBON_STEEL("Carbon steel", 7800.0, 2.0e-9, 2.6, true),
  /** Duplex stainless steel. */
  DUPLEX("Duplex", 7850.0, 2.0e-9, 2.6, true),
  /** Austenitic stainless steel SS316. */
  SS316("SS316", 8000.0, 2.0e-9, 2.6, true),
  /** Inconel (Ni-based alloy). */
  INCONEL("Inconel", 8440.0, 2.0e-9, 2.6, true),
  /** Glass reinforced plastic with epoxy matrix. */
  GRP_EPOXY("GRP/epoxy", 1800.0, 3.0e-10, 3.6, true),
  /** Glass reinforced plastic with vinyl ester matrix. */
  GRP_VINYL_ESTER("GRP/vinyl ester", 1800.0, 6.0e-10, 3.6, true),
  /** High density polyethylene. */
  HDPE("HDPE", 1150.0, 3.5e-9, 2.9, true),
  /** Aluminium. */
  ALUMINIUM("Aluminium", 2700.0, 5.8e-9, 2.3, true),
  /** Tungsten carbide DC-05. */
  TUNGSTEN_CARBIDE_DC05("DC-05 tungsten carbide", 15250.0, 1.1e-10, 2.3, false),
  /** Tungsten carbide CS-10. */
  TUNGSTEN_CARBIDE_CS10("CS-10 tungsten carbide", 14800.0, 3.2e-10, 2.2, false),
  /** Tungsten carbide CR-37. */
  TUNGSTEN_CARBIDE_CR37("CR-37 tungsten carbide", 14600.0, 8.8e-11, 2.5, false),
  /** Aluminium oxide, 95 percent. */
  ALUMINA_95("95% Al2O3", 3700.0, 6.8e-8, 2.0, false),
  /** Aluminium oxide, 99.5 percent. */
  ALUMINA_995("99.5% Al2O3", 3700.0, 9.5e-7, 1.2, false),
  /** Partially stabilised zirconia. */
  PSZ_ZIRCONIA("PSZ zirconia", 5700.0, 4.1e-9, 2.5, false),
  /** Yttria stabilised zirconia ZrO2-Y3. */
  ZRO2_Y3("ZrO2-Y3 zirconia", 6070.0, 4.0e-11, 2.7, false),
  /** Silicon carbide. */
  SIC("SiC", 3100.0, 6.5e-9, 1.9, false),
  /** Silicon nitride. */
  SI3N4("Si3N4", 3200.0, 2.0e-10, 2.0, false),
  /** Titanium diboride. */
  TIB2("TiB2", 4520.0, 9.3e-9, 1.9, false),
  /** Boron carbide. */
  B4C("B4C", 2500.0, 3.0e-8, 0.9, false),
  /** Silicon infiltrated silicon carbide. */
  SISIC("SiSiC", 3100.0, 7.4e-11, 2.7, false);

  private final String label;
  private final double density;
  private final double kFactor;
  private final double exponent;
  private final boolean ductile;

  /**
   * Creates a material entry.
   *
   * @param label human readable name
   * @param density material mass density in kg/m3
   * @param kFactor material coefficient K in (m/s)^-n
   * @param exponent velocity exponent n
   * @param ductile true for ductile angle dependency, false for brittle
   */
  ErosionMaterial(String label, double density, double kFactor, double exponent, boolean ductile) {
    this.label = label;
    this.density = density;
    this.kFactor = kFactor;
    this.exponent = exponent;
    this.ductile = ductile;
  }

  /**
   * Gets the human readable name.
   *
   * @return the material name
   */
  public String getLabel() {
    return label;
  }

  /**
   * Gets the mass density of the target material.
   *
   * @return density in kg/m3
   */
  public double getDensity() {
    return density;
  }

  /**
   * Gets the material coefficient K for quartz sand.
   *
   * @return K in (m/s)^-n
   */
  public double getK() {
    return kFactor;
  }

  /**
   * Gets the velocity exponent n.
   *
   * @return the exponent n
   */
  public double getN() {
    return exponent;
  }

  /**
   * Tells whether the material follows the ductile impact-angle function.
   *
   * @return true for ductile, false for brittle
   */
  public boolean isDuctile() {
    return ductile;
  }
}

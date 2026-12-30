package neqsim.process.mechanicaldesign;

import neqsim.process.equipment.ProcessEquipmentInterface;

/**
 * Preliminary count, dry weight and net envelope for equal parallel packages using a documented project rating.
 * Required and rated capacities share one explicit unit and operating basis. Standby packages add installed weight and
 * footprint. Layout allowances, interconnecting pipework and support steel are outside the package dimensions.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class VendorModuleMechanicalDesign extends EquipmentBoundMechanicalDesign {
  private static final long serialVersionUID = 1L;
  private final String reference;
  private final String capacityUnit;
  private final double ratedCapacity;
  private final double packageLengthM;
  private final double packageWidthM;
  private final double packageHeightM;
  private final double packageDryMassKg;
  private double requiredCapacity;
  private int standbyPackages;
  private int dutyPackages;
  private int installedPackages;

  /**
   * Defines the data for one repeatable package. Use only where parallel operation and even load sharing apply.
   *
   * @param equipment process item represented by the installed packages
   * @param reference source and revision for rated capacity, weight and dimensions
   * @param capacityUnit same physical unit and reference conditions used for the required capacity
   * @param ratedCapacity rated service capacity of one operating package
   * @param lengthM package length in m
   * @param widthM package width in m
   * @param heightM package height in m
   * @param dryMassKg package dry mass in kg
   */
  public VendorModuleMechanicalDesign(ProcessEquipmentInterface equipment, String reference, String capacityUnit,
      double ratedCapacity, double lengthM, double widthM, double heightM, double dryMassKg) {
    super(equipment);
    if (reference == null || reference.trim().isEmpty() || capacityUnit == null || capacityUnit.trim().isEmpty()
        || MechanicalDesignScope.isModelObject(equipment)) {
      throw new IllegalArgumentException("Supply a physical item, a rated package reference and the capacity unit");
    }
    for (double value : new double[] {ratedCapacity, lengthM, widthM, heightM, dryMassKg}) {
      if (!Double.isFinite(value) || value <= 0.0) {
        throw new IllegalArgumentException(
            "Rated capacity, package dimensions and dry mass must be finite and positive");
      }
    }
    this.reference = reference;
    this.capacityUnit = capacityUnit;
    this.ratedCapacity = ratedCapacity;
    this.packageLengthM = lengthM;
    this.packageWidthM = widthM;
    this.packageHeightM = heightM;
    this.packageDryMassKg = dryMassKg;
  }

  /**
   * Sets the project duty, including any desired design allowance, and the number of installed standby packages.
   *
   * @param capacity design load in the rating unit
   * @param standby installed spare packages
   */
  public void setDesignLoad(double capacity, int standby) {
    if (!Double.isFinite(capacity) || capacity <= 0.0 || standby < 0) {
      throw new IllegalArgumentException("A positive design load and a nonnegative spare count are required");
    }
    this.requiredCapacity = capacity;
    this.standbyPackages = standby;
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    double count = Math.ceil(requiredCapacity / ratedCapacity);
    if (count < 1.0 || count > Integer.MAX_VALUE - standbyPackages) {
      throw new IllegalStateException("Supply a positive project design load within the supported package count");
    }
    int installed = (int) count + standbyPackages;
    double dryMass = installed * packageDryMassKg;
    double bankWidth = installed * packageWidthM;
    double envelope = packageLengthM * bankWidth * packageHeightM;
    if (!Double.isFinite(dryMass) || !Double.isFinite(envelope)) {
      throw new IllegalStateException("Installed package weight or dimensions exceed the supported range");
    }
    dutyPackages = (int) count;
    installedPackages = installed;
    setWeightTotal(dryMass);
    setModuleLength(packageLengthM);
    setModuleWidth(bankWidth);
    setModuleHeight(packageHeightM);
    setVolumeTotal(envelope);
  }

  /**
   * Returns the operating count from the most recent sizing.
   *
   * @return number of duty packages
   */
  public int getDutyPackages() {
    return dutyPackages;
  }

  /**
   * Returns the installed operating and standby packages from the latest calculation.
   *
   * @return installed count
   */
  public int getInstalledPackages() {
    return installedPackages;
  }

  /**
   * Returns the rated dry weight of one bare package.
   *
   * @return dry weight per unit in kg
   */
  public double getPackageDryMassKg() {
    return packageDryMassKg;
  }

  /**
   * Describes the commercial package and its engineering load basis.
   *
   * @return duty and standby arrangement, rating and dimensions of one package
   */
  public String getSizeDescription() {
    return String.format(java.util.Locale.ROOT, "%d duty + %d standby; %.4g %s per package; %.3g x %.3g x %.3g m each",
        dutyPackages, installedPackages - dutyPackages, ratedCapacity, capacityUnit, packageLengthM, packageWidthM,
        packageHeightM);
  }

  /**
   * Returns the source of the package sizing data.
   *
   * @return project reference or vendor data sheet revision
   */
  public String getRatingReference() {
    return reference;
  }

  /**
   * Returns the common duty and rating unit.
   *
   * @return unit and reference conditions
   */
  public String getCapacityUnit() {
    return capacityUnit;
  }
}

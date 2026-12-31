package neqsim.process.equipment.absorber;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Rigorous counter-current tray absorber based on the {@link DistillationColumn} MESH solver.
 *
 * <p>
 * The column has no condenser or reboiler. Gas enters tray zero and solvent enters the highest numbered tray. Each tray
 * is an equilibrium stage by default. Overall, per-tray, per-component, and per-tray/per-component Murphree vapor
 * efficiencies can be configured. Component-specific corrections preserve the flashed vapor flow and complement the
 * corrected vapor inventory in the liquid phase, so every component remains conserved on the tray.
 * </p>
 *
 * <p>
 * Tray numbers are zero based from bottom to top. Component-specific efficiencies override the inherited overall or
 * per-tray efficiency for that component. Because independently specified component efficiencies do not generally
 * produce mole fractions summing to one, the corrected vapor composition is normalized and limited by the component
 * inventory available on the tray.
 * </p>
 *
 * @author esolbraa
 * @version $Id: $Id
 */
public class AbsorptionColumn extends DistillationColumn {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Minimum mole quantity used when allocating tray component inventories. */
  private static final double MOLE_TOLERANCE = 1.0e-15;
  /** Default maximum F-factor used for absorber sizing. */
  private static final double DEFAULT_MAX_ALLOWABLE_FS_FACTOR = 3.0;
  /** Default maximum gas-load factor used for absorber sizing. */
  private static final double DEFAULT_MAX_ALLOWABLE_GAS_LOAD_FACTOR = 0.15;
  /** Default liquid density used when sizing has no density basis, in kg/m3. */
  private static final double DEFAULT_LIQUID_DENSITY = 1000.0;
  /** Minimum density difference used to distinguish liquid and gas phases, in kg/m3. */
  private static final double MIN_LIQUID_GAS_DENSITY_DIFFERENCE = 10.0;

  /** Gas feed stream entering the bottom tray. */
  private StreamInterface gasInStream;
  /** Solvent feed stream entering the top tray. */
  private StreamInterface solventInStream;
  /** Component-specific Murphree vapor efficiencies for all trays. */
  private final Map<String, Double> componentMurphreeEfficiencies = new HashMap<>();
  /** Component-specific Murphree vapor efficiencies keyed by tray and component. */
  private final Map<Integer, Map<String, Double>> trayComponentMurphreeEfficiencies = new HashMap<>();
  /** Maximum allowable gas-load factor used by the column. */
  private double maxAllowableGasLoadFactor = DEFAULT_MAX_ALLOWABLE_GAS_LOAD_FACTOR;

  /**
   * Create a counter-current tray absorber without a condenser or reboiler.
   *
   * @param name equipment name
   * @param numberOfTrays number of actual trays, excluding no terminal equilibrium stages
   */
  public AbsorptionColumn(String name, int numberOfTrays) {
    super(name, requirePositiveTrayCount(numberOfTrays), false, false);
    setMaxAllowableFsFactor(DEFAULT_MAX_ALLOWABLE_FS_FACTOR);
  }

  /**
   * Add the gas feed to the bottom tray.
   *
   * @param stream gas feed
   */
  public void addGasInStream(StreamInterface stream) {
    Objects.requireNonNull(stream, "gas inlet stream");
    if (gasInStream != null && gasInStream != stream) {
      throw new IllegalStateException("The gas inlet has already been assigned");
    }
    if (gasInStream == null) {
      gasInStream = stream;
      addFeedStream(stream, 0);
    }
  }

  /**
   * Add the solvent feed to the top tray.
   *
   * @param stream liquid solvent feed
   */
  public void addSolventInStream(StreamInterface stream) {
    Objects.requireNonNull(stream, "solvent inlet stream");
    if (solventInStream != null && solventInStream != stream) {
      throw new IllegalStateException("The solvent inlet has already been assigned");
    }
    if (solventInStream == null) {
      solventInStream = stream;
      addFeedStream(stream, getNumberOfTrays() - 1);
    }
  }

  /**
   * Get the gas feed.
   *
   * @return gas inlet stream, or {@code null} before assignment
   */
  public StreamInterface getGasInStream() {
    return gasInStream;
  }

  /**
   * Get the solvent feed.
   *
   * @return solvent inlet stream, or {@code null} before assignment
   */
  public StreamInterface getSolventInStream() {
    return solventInStream;
  }

  /**
   * Calculates the superficial gas velocity based on the gas outlet stream and the column internal diameter.
   *
   * @return superficial gas velocity in m/s, or 0 if the gas outlet stream or internal diameter are not available
   */
  public double getGasSuperficialVelocity() {
    if (getGasOutStream() == null || getGasOutStream().getThermoSystem() == null) {
      return 0.0;
    }
    double intArea = Math.PI * getInternalDiameter() * getInternalDiameter() / 4.0;
    if (intArea <= 0.0) {
      return 0.0;
    }
    return getGasOutStream().getThermoSystem().getFlowRate("m3/sec") / intArea;
  }

  /**
   * Calculates the Souders-Brown gas load factor (K-factor) for the contactor.
   *
   * <p>
   * The gas load factor is defined as {@code Ks = Vs * sqrt(rho_gas / (rho_liquid - rho_gas))} where {@code Vs} is the
   * superficial gas velocity (m/s), {@code rho_gas} is the gas outlet density (kg/m3) and {@code rho_liquid} is the
   * liquid outlet density (kg/m3). This is the standard entrainment/flooding capacity indicator used across NeqSim
   * separators and scrubbers.
   * </p>
   *
   * @return gas load factor in m/s, or 0 if the gas or liquid outlet streams are not initialized, or if the liquid
   * density does not exceed the gas density
   */
  public double getGasLoadFactor() {
    double vs = getGasSuperficialVelocity();
    if (vs <= 0.0 || getLiquidOutStream() == null || getLiquidOutStream().getThermoSystem() == null) {
      return 0.0;
    }
    getGasOutStream().getThermoSystem().initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    getLiquidOutStream().getThermoSystem().initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    double gasDensity = getGasOutStream().getThermoSystem().getPhase(0).getPhysicalProperties().getDensity();
    double liquidDensity = resolveLiquidDensityForGasLoad(gasDensity,
        getLiquidOutStream().getThermoSystem().getPhase(0).getPhysicalProperties().getDensity());
    if (gasDensity <= 0.0 || Double.isNaN(liquidDensity)) {
      return 0.0;
    }
    return vs * Math.sqrt(gasDensity / (liquidDensity - gasDensity));
  }

  /**
   * Applies the near-dry density fallback used by the gas-load-factor calculations and returns the liquid density to
   * use, or {@link Double#NaN} when the (possibly substituted) liquid density does not exceed the gas density, which
   * would otherwise produce a negative or zero denominator.
   *
   * @param gasDensity gas outlet density in kg/m3
   * @param liquidDensity raw liquid outlet density in kg/m3
   * @return the liquid density to use in kg/m3, or {@link Double#NaN} if unusable
   */
  private static double resolveLiquidDensityForGasLoad(double gasDensity, double liquidDensity) {
    double effectiveLiquidDensity = liquidDensity;
    if (effectiveLiquidDensity - gasDensity < MIN_LIQUID_GAS_DENSITY_DIFFERENCE) {
      effectiveLiquidDensity = DEFAULT_LIQUID_DENSITY;
    }
    if (effectiveLiquidDensity <= gasDensity) {
      return Double.NaN;
    }
    return effectiveLiquidDensity;
  }

  /**
   * Gets the maximum allowable gas load factor (Souders-Brown Ks) used as the design basis for the gas-load-factor
   * capacity constraint.
   *
   * @return maximum allowable gas load factor in m/s
   */
  public double getMaxAllowableGasLoadFactor() {
    return maxAllowableGasLoadFactor;
  }

  /**
   * Sets the maximum allowable gas load factor (Souders-Brown Ks) used as the design basis for the gas-load-factor
   * capacity constraint.
   *
   * <p>
   * Re-initializes the gas-load-factor capacity constraint so the new design value takes effect immediately.
   * </p>
   *
   * @param maxAllowableGasLoadFactor maximum allowable gas load factor in m/s; must be positive
   * @throws IllegalArgumentException if the value is not positive and finite
   */
  public void setMaxAllowableGasLoadFactor(double maxAllowableGasLoadFactor) {
    if (!Double.isFinite(maxAllowableGasLoadFactor) || maxAllowableGasLoadFactor <= 0.0) {
      throw new IllegalArgumentException("maxAllowableGasLoadFactor must be positive and finite");
    }
    this.maxAllowableGasLoadFactor = maxAllowableGasLoadFactor;
    reinitializeGasLoadFactorConstraint();
  }

  /**
   * Calculates the gas load factor utilization as a fraction of the maximum allowable gas load factor.
   *
   * @return utilization ratio (0.0-1.0+); values above 1.0 indicate the design limit is exceeded
   */
  public double getGasLoadFactorUtilization() {
    double maxKs = getMaxAllowableGasLoadFactor();
    if (maxKs <= 0.0) {
      return 0.0;
    }
    return getGasLoadFactor() / maxKs;
  }

  /**
   * Checks whether the current gas load factor is within the design limit.
   *
   * @return true if the gas load factor is within the maximum allowable limit
   */
  public boolean isGasLoadFactorWithinDesignLimit() {
    return getGasLoadFactor() <= getMaxAllowableGasLoadFactor();
  }

  /**
   * Calculates the minimum vessel internal diameter required to keep the gas load factor at or below the maximum
   * allowable value for the current gas and liquid outlet conditions.
   *
   * <p>
   * From {@code Ks = Vs * sqrt(rho_gas / (rho_liquid - rho_gas))} and {@code Vs = Q / A}, the minimum diameter is
   * {@code D_min = sqrt(4 * Q / (pi * Ks_max * sqrt((rho_liquid - rho_gas) / rho_gas)))}.
   * </p>
   *
   * @return minimum internal diameter in metres, or 0 if the gas or liquid outlet streams are not initialized
   */
  public double getMinimumDiameterForGasLoadLimit() {
    if (getGasOutStream() == null || getGasOutStream().getThermoSystem() == null || getLiquidOutStream() == null
        || getLiquidOutStream().getThermoSystem() == null) {
      return 0.0;
    }
    double maxKs = getMaxAllowableGasLoadFactor();
    if (maxKs <= 0.0) {
      return 0.0;
    }
    getGasOutStream().getThermoSystem().initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    getLiquidOutStream().getThermoSystem().initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    double gasFlowM3s = getGasOutStream().getThermoSystem().getFlowRate("m3/sec");
    double gasDensity = getGasOutStream().getThermoSystem().getPhase(0).getPhysicalProperties().getDensity();
    double liquidDensity = resolveLiquidDensityForGasLoad(gasDensity,
        getLiquidOutStream().getThermoSystem().getPhase(0).getPhysicalProperties().getDensity());
    if (gasDensity <= 0.0 || Double.isNaN(liquidDensity)) {
      return 0.0;
    }
    double vsMax = maxKs * Math.sqrt((liquidDensity - gasDensity) / gasDensity);
    if (vsMax <= 0.0) {
      return 0.0;
    }
    return Math.sqrt(4.0 * gasFlowM3s / (Math.PI * vsMax));
  }

  /**
   * Calculates the liquid wetting rate on the column cross-section.
   *
   * @return wetting rate in m3/hr per m2, or 0 if the liquid outlet stream is not initialized
   */
  public double getWettingRate() {
    if (getLiquidOutStream() == null || getLiquidOutStream().getThermoSystem() == null) {
      return 0.0;
    }
    double intArea = Math.PI * getInternalDiameter() * getInternalDiameter() / 4.0;
    if (intArea <= 0.0) {
      return 0.0;
    }
    return getLiquidOutStream().getThermoSystem().getFlowRate("m3/hr") / intArea;
  }

  /**
   * Sets up the default capacity constraints for the absorption column.
   *
   * <p>
   * Adds the inherited Fs-factor constraint (see {@link DistillationColumn#initializeDefaultConstraints()}) plus a
   * gas-load-factor (Souders-Brown Ks) constraint based on {@link #getGasLoadFactor()} and
   * {@link #getMaxAllowableGasLoadFactor()}.
   * </p>
   */
  @Override
  protected void initializeDefaultConstraints() {
    super.initializeDefaultConstraints();
    neqsim.process.equipment.capacity.CapacityConstraint gasLoadConstraint = new neqsim.process.equipment.capacity.CapacityConstraint(
        "gasLoadFactor", "m/s", neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT);
    gasLoadConstraint.setDesignValue(maxAllowableGasLoadFactor);
    gasLoadConstraint.setMaxValue(maxAllowableGasLoadFactor);
    gasLoadConstraint.setSeverity(neqsim.process.equipment.capacity.CapacityConstraint.ConstraintSeverity.SOFT);
    gasLoadConstraint.setDescription("Column gas load factor (Souders-Brown Ks) vs maximum allowable");
    gasLoadConstraint.setDataSource("equipment");
    gasLoadConstraint.setValueSupplier(this::getGasLoadFactor);
    addCapacityConstraint(gasLoadConstraint);
  }

  /**
   * Rebuilds the gas-load-factor capacity constraint so an updated {@link #maxAllowableGasLoadFactor} design value
   * takes effect.
   */
  private void reinitializeGasLoadFactorConstraint() {
    neqsim.process.equipment.capacity.CapacityConstraint existing = getCapacityConstraints().get("gasLoadFactor");
    if (existing != null) {
      existing.setDesignValue(maxAllowableGasLoadFactor);
      existing.setMaxValue(maxAllowableGasLoadFactor);
    } else {
      initializeDefaultConstraints();
    }
  }

  /**
   * Set a component Murphree efficiency used on trays without a component-specific override.
   *
   * @param componentName component name
   * @param efficiency efficiency from 0.0 to 1.0
   */
  public void setComponentMurphreeEfficiency(String componentName, double efficiency) {
    componentMurphreeEfficiencies.put(normalizeComponentName(componentName), validateEfficiency(efficiency));
    setDoInitializion(true);
  }

  /**
   * Set a component Murphree efficiency for one tray.
   *
   * @param trayNumber zero-based tray number from bottom to top
   * @param componentName component name
   * @param efficiency efficiency from 0.0 to 1.0
   */
  public void setComponentMurphreeEfficiency(int trayNumber, String componentName, double efficiency) {
    validateTrayNumber(trayNumber);
    trayComponentMurphreeEfficiencies.computeIfAbsent(trayNumber, key -> new HashMap<>())
        .put(normalizeComponentName(componentName), validateEfficiency(efficiency));
    setDoInitializion(true);
  }

  /**
   * Get the effective Murphree efficiency for a component on a tray.
   *
   * @param trayNumber zero-based tray number from bottom to top
   * @param componentName component name
   * @return effective component efficiency
   */
  public double getComponentMurphreeEfficiency(int trayNumber, String componentName) {
    validateTrayNumber(trayNumber);
    String normalizedName = normalizeComponentName(componentName);
    Map<String, Double> trayEfficiencies = trayComponentMurphreeEfficiencies.get(trayNumber);
    if (trayEfficiencies != null && trayEfficiencies.containsKey(normalizedName)) {
      return trayEfficiencies.get(normalizedName);
    }
    if (componentMurphreeEfficiencies.containsKey(normalizedName)) {
      return componentMurphreeEfficiencies.get(normalizedName);
    }
    return getMurphreeEfficiency(trayNumber);
  }

  /** Clear all component-specific Murphree efficiencies. */
  public void clearComponentMurphreeEfficiencies() {
    componentMurphreeEfficiencies.clear();
    trayComponentMurphreeEfficiencies.clear();
    setDoInitializion(true);
  }

  /** {@inheritDoc} */
  @Override
  protected void applyMurphreeCorrection(int trayIndex) {
    if (trayIndex < 0 || trayIndex >= getNumberOfTrays()) {
      return;
    }

    SystemInterface equilibriumFluid = getTray(trayIndex).getThermoSystem();
    if (equilibriumFluid == null || equilibriumFluid.getNumberOfPhases() < 2) {
      return;
    }

    SystemInterface inletVaporFluid;
    if (trayIndex == 0) {
      if (gasInStream == null || gasInStream.getThermoSystem() == null) {
        return;
      }
      inletVaporFluid = gasInStream.getThermoSystem();
    } else {
      inletVaporFluid = getTray(trayIndex - 1).getThermoSystem();
    }
    if (inletVaporFluid == null || inletVaporFluid.getNumberOfPhases() < 1) {
      return;
    }

    int numberOfComponents = equilibriumFluid.getPhase(0).getNumberOfComponents();
    double[] correctedMoleFraction = new double[numberOfComponents];
    double[] totalComponentMoles = new double[numberOfComponents];
    boolean correctionRequired = false;
    double correctedMoleFractionSum = 0.0;

    for (int componentIndex = 0; componentIndex < numberOfComponents; componentIndex++) {
      String componentName = equilibriumFluid.getPhase(0).getComponent(componentIndex).getName();
      double efficiency = getComponentMurphreeEfficiency(trayIndex, componentName);
      correctionRequired |= efficiency < 1.0 - 1.0e-10;
      double equilibriumMoleFraction = equilibriumFluid.getPhase(0).getComponent(componentIndex).getx();
      ComponentInterface inletComponent = inletVaporFluid.getPhase(0).getComponent(componentName);
      double inletMoleFraction = inletComponent == null ? 0.0 : inletComponent.getx();
      correctedMoleFraction[componentIndex] = Math.max(0.0,
          inletMoleFraction + efficiency * (equilibriumMoleFraction - inletMoleFraction));
      correctedMoleFractionSum += correctedMoleFraction[componentIndex];
      totalComponentMoles[componentIndex] = Math.max(0.0,
          equilibriumFluid.getPhase(0).getComponent(componentIndex).getNumberOfMolesInPhase()
              + equilibriumFluid.getPhase(1).getComponent(componentName).getNumberOfMolesInPhase());
    }
    if (!correctionRequired || correctedMoleFractionSum <= MOLE_TOLERANCE) {
      return;
    }

    for (int componentIndex = 0; componentIndex < numberOfComponents; componentIndex++) {
      correctedMoleFraction[componentIndex] /= correctedMoleFractionSum;
    }

    double vaporMoles = equilibriumFluid.getPhase(0).getNumberOfMolesInPhase();
    double liquidMoles = equilibriumFluid.getPhase(1).getNumberOfMolesInPhase();
    double[] vaporComponentMoles = allocateVaporMoles(correctedMoleFraction, totalComponentMoles, vaporMoles);

    SystemInterface gasSystem = equilibriumFluid.phaseToSystem(0);
    SystemInterface liquidSystem = equilibriumFluid.phaseToSystem(1);
    for (int componentIndex = 0; componentIndex < numberOfComponents; componentIndex++) {
      double gasMoles = vaporComponentMoles[componentIndex];
      double liquidComponentMoles = Math.max(0.0, totalComponentMoles[componentIndex] - gasMoles);
      setComponentInventory(gasSystem, componentIndex, gasMoles, vaporMoles);
      setComponentInventory(liquidSystem, componentIndex, liquidComponentMoles, liquidMoles);
    }
    gasSystem.setTotalNumberOfMoles(vaporMoles);
    liquidSystem.setTotalNumberOfMoles(liquidMoles);
    gasSystem.init(0);
    gasSystem.init(1);
    liquidSystem.init(0);
    liquidSystem.init(1);

    getTray(trayIndex).setCachedGasOutStream(new Stream(getName() + " tray " + trayIndex + " gas", gasSystem));
    getTray(trayIndex).setCachedLiquidOutStream(new Stream(getName() + " tray " + trayIndex + " liquid", liquidSystem));
  }

  /**
   * Allocates vapor moles among components without exceeding their available tray inventories.
   *
   * @param moleFraction normalized vapor mole fractions
   * @param availableMoles available component moles on the tray
   * @param vaporMoles total vapor moles to allocate
   * @return allocated vapor moles for each component
   */
  private static double[] allocateVaporMoles(double[] moleFraction, double[] availableMoles, double vaporMoles) {
    double[] allocatedMoles = new double[moleFraction.length];
    boolean[] fixed = new boolean[moleFraction.length];
    double remainingMoles = vaporMoles;

    for (int iteration = 0; iteration < moleFraction.length && remainingMoles > MOLE_TOLERANCE; iteration++) {
      double remainingWeight = 0.0;
      for (int componentIndex = 0; componentIndex < moleFraction.length; componentIndex++) {
        if (!fixed[componentIndex]) {
          remainingWeight += moleFraction[componentIndex];
        }
      }

      boolean limitedComponentFound = false;
      for (int componentIndex = 0; componentIndex < moleFraction.length; componentIndex++) {
        if (fixed[componentIndex]) {
          continue;
        }
        double trialMoles = remainingWeight > MOLE_TOLERANCE
            ? remainingMoles * moleFraction[componentIndex] / remainingWeight
            : remainingMoles * availableMoles[componentIndex] / sumAvailableMoles(availableMoles, fixed);
        if (trialMoles > availableMoles[componentIndex] + MOLE_TOLERANCE) {
          allocatedMoles[componentIndex] = availableMoles[componentIndex];
          remainingMoles -= allocatedMoles[componentIndex];
          fixed[componentIndex] = true;
          limitedComponentFound = true;
        }
      }

      if (!limitedComponentFound) {
        for (int componentIndex = 0; componentIndex < moleFraction.length; componentIndex++) {
          if (!fixed[componentIndex]) {
            allocatedMoles[componentIndex] = remainingWeight > MOLE_TOLERANCE
                ? remainingMoles * moleFraction[componentIndex] / remainingWeight
                : remainingMoles * availableMoles[componentIndex] / sumAvailableMoles(availableMoles, fixed);
          }
        }
        remainingMoles = 0.0;
      }
    }
    return allocatedMoles;
  }

  /**
   * Sums the available moles for components that have not reached their allocation limit.
   *
   * @param availableMoles available moles for each component
   * @param fixed whether each component has reached its allocation limit
   * @return available moles for unfixed components, floored at the mole tolerance
   */
  private static double sumAvailableMoles(double[] availableMoles, boolean[] fixed) {
    double sum = 0.0;
    for (int componentIndex = 0; componentIndex < availableMoles.length; componentIndex++) {
      if (!fixed[componentIndex]) {
        sum += availableMoles[componentIndex];
      }
    }
    return Math.max(sum, MOLE_TOLERANCE);
  }

  /**
   * Sets a component's composition and mole inventory in a phase.
   *
   * @param system thermodynamic system containing the phase
   * @param componentIndex component index
   * @param componentMoles component inventory, in moles
   * @param phaseMoles total phase inventory, in moles
   */
  private static void setComponentInventory(SystemInterface system, int componentIndex, double componentMoles,
      double phaseMoles) {
    system.getPhase(0).getComponent(componentIndex)
        .setx(phaseMoles > MOLE_TOLERANCE ? componentMoles / phaseMoles : 0.0);
    system.getPhase(0).getComponent(componentIndex).setNumberOfMolesInPhase(componentMoles);
    system.getPhase(0).getComponent(componentIndex).setNumberOfmoles(componentMoles);
  }

  /**
   * Checks that a tray number is within this column's tray range.
   *
   * @param trayNumber zero-based tray number
   * @throws IndexOutOfBoundsException if the tray number is outside the column
   */
  private void validateTrayNumber(int trayNumber) {
    if (trayNumber < 0 || trayNumber >= getNumberOfTrays()) {
      throw new IndexOutOfBoundsException("tray index " + trayNumber + " out of range [0, " + getNumberOfTrays() + ")");
    }
  }

  /**
   * Validates the number of trays configured for an absorber.
   *
   * @param numberOfTrays requested number of trays
   * @return the validated tray count
   * @throws IllegalArgumentException if fewer than one tray is requested
   */
  private static int requirePositiveTrayCount(int numberOfTrays) {
    if (numberOfTrays < 1) {
      throw new IllegalArgumentException("An absorption column requires at least one tray");
    }
    return numberOfTrays;
  }

  /**
   * Validates a Murphree vapor efficiency.
   *
   * @param efficiency efficiency value
   * @return the validated efficiency
   * @throws IllegalArgumentException if the efficiency is non-finite or outside 0.0 to 1.0
   */
  private static double validateEfficiency(double efficiency) {
    if (!Double.isFinite(efficiency) || efficiency < 0.0 || efficiency > 1.0) {
      throw new IllegalArgumentException("Murphree efficiency must be finite and in the range 0.0 to 1.0");
    }
    return efficiency;
  }

  /**
   * Trims and lowercases a component name for use as an efficiency-map key.
   *
   * @param componentName component name to normalize
   * @return normalized component name
   * @throws NullPointerException if the component name is {@code null}
   * @throws IllegalArgumentException if the component name is blank
   */
  private static String normalizeComponentName(String componentName) {
    Objects.requireNonNull(componentName, "component name");
    String normalizedName = componentName.trim().toLowerCase(Locale.ROOT);
    if (normalizedName.isEmpty()) {
      throw new IllegalArgumentException("component name cannot be empty");
    }
    return normalizedName;
  }
}

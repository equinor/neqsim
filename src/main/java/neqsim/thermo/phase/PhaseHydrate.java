/*
 * PhaseHydrate.java
 *
 * Created on 18. august 2001, 12:50
 */

package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentHydrate;
import neqsim.thermo.component.ComponentHydrateGF;
import neqsim.thermo.component.ComponentHydratePVTsim;
import neqsim.thermo.component.ComponentHydratePitzer;
import neqsim.thermo.mixingrule.MixingRuleTypeInterface;
import neqsim.thermo.mixingrule.MixingRulesInterface;
import neqsim.thermo.system.SystemElectrolyteCPA;
import neqsim.thermo.system.SystemElectrolyteCPAAdvanced;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermo.system.SystemSrkCPA;

/**
 * PhaseHydrate class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class PhaseHydrate extends Phase {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  String hydrateModel = "PVTsimHydrateModel";
  /** Immutable candidate at the last fluid evaluation. */
  private StructureHHydrate structureH;

  /**
   * Updates the optional structure-H state after a fluid flash.
   *
   * @param fluid flashed fluid
   * @param gas reference gas phase index
   */
  public void updateStructureH(SystemInterface fluid, int gas) {
    structureH = StructureHHydrate.from(fluid, gas);
  }

  /** @return structure-H candidate at the last fluid evaluation, or null for unsupported feeds */
  public StructureHHydrate getStructureH() {
    return structureH;
  }

  /**
   * Constructor for PhaseHydrate.
   */
  public PhaseHydrate() {
    setType(PhaseType.HYDRATE);
  }

  /**
   * Constructor for PhaseHydrate.
   *
   * @param fluidModel a {@link java.lang.String} object
   */
  public PhaseHydrate(String fluidModel) {
    hydrateModel = hydrateModelForFluidModelName(fluidModel);
  }

  /**
   * Creates a hydrate phase whose cavity model matches the fluid model family of a system.
   *
   * <p>
   * The family is decided from the system class, not from its model name, so every SRK-CPA solver variant (SystemSrkCPA
   * and subclasses such as the FullyImplicit, Reduced, Broyden and Anderson implementations) and every SRK-based
   * electrolyte CPA system use the CPA-fitted {@link ComponentHydrateGF} parameters. The choice of association solver
   * therefore cannot change the hydrate equilibrium. PR-CPA and UMR-CPA keep the PVTsim parameters because the CPA
   * hydrate parameters were regressed with SRK-CPA.
   * </p>
   *
   * @param system fluid system that owns the hydrate phase
   */
  public PhaseHydrate(SystemInterface system) {
    hydrateModel = hydrateModelFor(system);
  }

  /**
   * Selects the hydrate cavity model for a fluid system.
   *
   * @param system fluid system
   * @return {@code "PitzerHydrateModel"}, {@code "CPAHydrateModel"} or {@code "PVTsimHydrateModel"}
   */
  public static String hydrateModelFor(SystemInterface system) {
    if (system instanceof SystemPitzer) {
      return "PitzerHydrateModel";
    }
    if (system instanceof SystemSrkCPA || system instanceof SystemElectrolyteCPAstatoil) {
      return "CPAHydrateModel";
    }
    if (system instanceof SystemElectrolyteCPA || system instanceof SystemElectrolyteCPAAdvanced) {
      return "CPAHydrateModel";
    }
    return hydrateModelForFluidModelName(system == null ? "" : system.getModelName());
  }

  /**
   * Selects the hydrate cavity model from a fluid model name. Prefer {@link #hydrateModelFor} when a system exists.
   *
   * @param fluidModel fluid model name, for example {@code "CPAs-SRK-EOS-statoil-FullyImplicit"}
   * @return {@code "PitzerHydrateModel"}, {@code "CPAHydrateModel"} or {@code "PVTsimHydrateModel"}
   */
  public static String hydrateModelForFluidModelName(String fluidModel) {
    if (fluidModel == null || fluidModel.isEmpty()) {
      return "PVTsimHydrateModel";
    }
    if ("Pitzer-GE-model".equals(fluidModel)) {
      return "PitzerHydrateModel";
    }
    if (fluidModel.startsWith("CPAs-SRK-EOS") || fluidModel.equals("CPA-SRK-EOS")) {
      return "CPAHydrateModel";
    }
    if (fluidModel.startsWith("Electrolyte-CPA")) {
      return "CPAHydrateModel";
    }
    return "PVTsimHydrateModel";
  }

  /**
   * Returns the selected hydrate cavity model.
   *
   * @return {@code "PitzerHydrateModel"}, {@code "CPAHydrateModel"} or {@code "PVTsimHydrateModel"}
   */
  public String getHydrateModel() {
    return hydrateModel;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseHydrate clone() {
    PhaseHydrate clonedPhase = null;
    try {
      clonedPhase = (PhaseHydrate) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseHydrate", ex);
    }

    return clonedPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double molarVolume(double pressure, double temperature, double A, double B, PhaseType pt)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    return 1.0e5 / latticeDensity(temperature, false);
  }

  /** {@inheritDoc} */
  @Override
  public double getMolarVolume() {
    return 1.0e5 / latticeDensity(getTemperature(), false);
  }

  /** {@inheritDoc} */
  @Override
  public double getMolarVolume(String unit) {
    return molarVolumeConversionFactor(unit) / latticeDensity(getTemperature(), false);
  }

  /**
   * Divides the number of moles or mass in an occupied lattice by its volume on a one-mole-of-water basis. At incipient
   * formation the fluid solver uses a pure-water reference composition for the hydrate. The physical guest loading
   * comes from the cavity occupancies, independently of that reference composition.
   *
   * @param temperature lattice temperature in kelvin
   * @param massBasis true for kg per cubic metre, false for moles per cubic metre
   * @return density on the requested basis, or NaN for a phase without host water
   */
  private double latticeDensity(double temperature, boolean massBasis) {
    if (!hasComponent("water")) {
      return Double.NaN;
    }
    ComponentHydrate host = (ComponentHydrate) getComponent("water");
    int structure = host.getHydrateStructure();
    double amount = massBasis ? host.getMolarMass() : 1.0;
    if (structure == 2 && structureH != null) {
      for (int i = 0; i < numberOfComponents; i++) {
        ComponentHydrate guest = (ComponentHydrate) getComponent(i);
        double loading = 0.0;
        for (int cage = 0; cage < 3; cage++) {
          loading += host.getCavprwat(2, cage) * structureH.occupancy(guest.getName(), cage);
        }
        amount += massBasis ? loading * guest.getMolarMass() : loading;
      }
    } else if (structure >= 0) {
      for (int i = 0; i < numberOfComponents; i++) {
        ComponentHydrate guest = (ComponentHydrate) getComponent(i);
        if (guest != host && guest.isHydrateFormer()) {
          double loading = host.getCavprwat(structure, 0) * guest.calcYKI(structure, 0, this)
              + host.getCavprwat(structure, 1) * guest.calcYKI(structure, 1, this);
          amount += massBasis ? loading * guest.getMolarMass() : loading;
        }
      }
    }
    return amount / host.getMolarVolumeHydrate(structure, temperature);
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, molesInPhase, compNumber);
    // componentArray[compNumber] = new ComponentHydrateStatoil(name, moles, molesInPhase,
    // compNumber);
    if (hydrateModel.equals("PitzerHydrateModel")) {
      componentArray[compNumber] = new ComponentHydratePitzer(name, moles, molesInPhase, compNumber);
    } else if (hydrateModel.equals("CPAHydrateModel")) {
      componentArray[compNumber] = new ComponentHydrateGF(name, moles, molesInPhase, compNumber);
      // System.out.println("hydrate model: CPA-EoS hydrate model selected");
    } else {
      componentArray[compNumber] = new ComponentHydratePVTsim(name, moles, molesInPhase, compNumber);
      // System.out.println("hydrate model: standard PVTsim hydrate model selected");
    }
    // componentArray[compNumber] = new ComponentHydrateBallard(name, moles, molesInPhase,
    // compNumber);
    // componentArray[compNumber] = new ComponentHydratePVTsim(name, moles, molesInPhase,
    // compNumber);
  }

  /** {@inheritDoc} */
  @Override
  public void init(double totalNumberOfMoles, int numberOfComponents, int initType, PhaseType pt, double beta) {
    super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);
    setType(PhaseType.HYDRATE);
  }

  /** {@inheritDoc} */
  @Override
  public MixingRulesInterface getMixingRule() {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public void setMixingRuleGEModel(String name) {
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Not relevant for PhaseHydrate
   * </p>
   */
  @Override
  public void resetMixingRule(MixingRuleTypeInterface mr) {
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Not relevant for PhaseHydrate
   * </p>
   */
  @Override
  public void setMixingRule(MixingRuleTypeInterface mr) {
  }

  /**
   * setSolidRefFluidPhase.
   *
   * @param refPhase a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public void setSolidRefFluidPhase(PhaseInterface refPhase) {
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getName().equals("water")) {
        ((ComponentHydrate) componentArray[i]).setSolidRefFluidPhase(refPhase);
      }
    }
  }

  /**
   * Get the stable hydrate structure type.
   *
   * <p>
   * Returns the hydrate structure (1 for Structure I, 2 for Structure II) that is thermodynamically stable at the
   * current conditions. Structure I has small (5^12) and large (5^12 6^2) cavities, while Structure II has small (5^12)
   * and large (5^12 6^4) cavities.
   * </p>
   *
   * @return 1 for Structure I, 2 for Structure II or 3 for Structure H
   */
  public int getStableHydrateStructure() {
    if (hasComponent("water")) {
      ComponentHydrate waterComp = (ComponentHydrate) getComponent("water");
      return waterComp.getHydrateStructure() + 1; // Structure is 0-indexed internally
    }
    return 1; // Default to Structure I
  }

  /**
   * Get the cavity occupancy for a specific component in a specific cavity type.
   *
   * <p>
   * Cavity occupancy (θ) represents the fraction of cavities of a given type that are occupied by a specific guest
   * molecule. Values range from 0 (empty) to 1 (fully occupied).
   * </p>
   *
   * @param componentName the name of the guest component
   * @param structure 1 for sI, 2 for sII, 3 for sH
   * @param cavityType zero-based small/large for sI and sII, small/medium/large for sH
   * @return the cavity occupancy fraction (0 to 1), or 0 if component not found
   */
  public double getCavityOccupancy(String componentName, int structure, int cavityType) {
    if (hasComponent(componentName)) {
      ComponentHydrate comp = (ComponentHydrate) getComponent(componentName);
      return comp.calcYKI(structure - 1, cavityType, this);
    }
    return 0.0;
  }

  /**
   * Get the total cavity occupancy for small cavities.
   *
   * @param structure the hydrate structure (1 for Structure I, 2 for Structure II)
   * @return the total small cavity occupancy (sum of all guest occupancies)
   */
  public double getSmallCavityOccupancy(int structure) {
    if (structure == 3) {
      return structureH == null ? 0.0 : structureH.occupancy("methane", 0);
    }
    double totalOccupancy = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].isHydrateFormer()) {
        totalOccupancy += ((ComponentHydrate) componentArray[i]).calcYKI(structure - 1, 0, this);
      }
    }
    return totalOccupancy;
  }

  /**
   * Get the total cavity occupancy for large cavities.
   *
   * @param structure the hydrate structure (1 for Structure I, 2 for Structure II)
   * @return the total large cavity occupancy (sum of all guest occupancies)
   */
  public double getLargeCavityOccupancy(int structure) {
    if (structure == 3) {
      double total = 0.0;
      for (int i = 0; structureH != null && i < numberOfComponents; i++) {
        total += structureH.occupancy(componentArray[i].getName(), 2);
      }
      return total;
    }
    double totalOccupancy = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].isHydrateFormer()) {
        totalOccupancy += ((ComponentHydrate) componentArray[i]).calcYKI(structure - 1, 1, this);
      }
    }
    return totalOccupancy;
  }

  /**
   * Get the hydration number for the hydrate at current conditions.
   *
   * <p>
   * The hydration number is the ratio of water molecules to guest molecules in the hydrate. It depends on the cavity
   * occupancy and hydrate structure.
   * </p>
   *
   * @return the hydration number (water molecules per guest molecule)
   */
  public double getHydrationNumber() {
    int structure = getStableHydrateStructure();
    double smallOcc = getSmallCavityOccupancy(structure);
    double largeOcc = getLargeCavityOccupancy(structure);

    if (structure == 3 && structureH != null) {
      double guests = 3.0 * smallOcc + 2.0 * structureH.occupancy("methane", 1) + largeOcc;
      return guests > 0.0 ? 34.0 / guests : Double.POSITIVE_INFINITY;
    }
    if (structure == 1) {
      // Structure I: 46 water, 2 small cavities, 6 large cavities per unit cell
      double totalGuests = 2.0 * smallOcc + 6.0 * largeOcc;
      return totalGuests > 0 ? 46.0 / totalGuests : Double.POSITIVE_INFINITY;
    } else {
      // Structure II: 136 water, 16 small cavities, 8 large cavities per unit cell
      double totalGuests = 16.0 * smallOcc + 8.0 * largeOcc;
      return totalGuests > 0 ? 136.0 / totalGuests : Double.POSITIVE_INFINITY;
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getSoundSpeed() {
    // Gas hydrates have ice-like acoustic properties
    // Typical sound speed in gas hydrate: 3600-3900 m/s
    // Using bulk modulus of ~9 GPa and density ~910 kg/m3
    double density = getDensity("kg/m3");
    if (density <= 0 || Double.isNaN(density)) {
      density = 910.0; // Default methane hydrate density
    }
    double bulkModulus = 9.0e9; // Pa (9 GPa for gas hydrate)
    return Math.sqrt(bulkModulus / density);
  }

  /** {@inheritDoc} */
  @Override
  public double getDensity() {
    return latticeDensity(getTemperature(), true);
  }

  /** {@inheritDoc} */
  @Override
  public double getDensity(String unit) {
    switch (unit) {
    case "kg/m3":
      return getDensity();
    case "mol/m3":
      return latticeDensity(getTemperature(), false);
    case "lb/ft3":
      return getDensity() * 0.0624279606;
    default:
      throw new RuntimeException("unit not supported " + unit);
    }
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For gas hydrates, viscosity is not a meaningful property since hydrates are crystalline solids. Returns a very high
   * value to indicate solid behavior (effectively infinite for flow calculations).
   * </p>
   */
  @Override
  public double getViscosity() {
    // Hydrates are crystalline solids - return high viscosity to indicate no flow
    // Using 1e6 Pa.s (= 1e6 kg/m.s = 1e3 kg/(m.ms)) as typical for glacial ice
    return 1.0e6; // kg/(m.s) - very high indicating solid
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For gas hydrates, thermal conductivity is approximately 0.5-0.6 W/(m·K), similar to ice but slightly lower due to
   * the clathrate structure.
   * </p>
   */
  @Override
  public double getThermalConductivity() {
    // Gas hydrate thermal conductivity: ~0.5 W/(m·K)
    // Lower than ice (~2.2 W/m·K) due to cage structure scattering phonons
    return 0.5;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For gas hydrates, the residual enthalpy is approximated as zero since the PVT contribution for incompressible
   * solids is negligible.
   * </p>
   */
  @Override
  public double getHresTP() {
    return 0.0;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For gas hydrates, the residual entropy is approximated as zero since the PVT contribution for incompressible solids
   * is negligible.
   * </p>
   */
  @Override
  public double getSresTP() {
    return 0.0;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For gas hydrates, the residual heat capacity at constant pressure is approximated as zero.
   * </p>
   */
  @Override
  public double getCpres() {
    return 0.0;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For gas hydrates, the residual heat capacity at constant volume is approximated as zero.
   * </p>
   */
  @Override
  public double getCvres() {
    return 0.0;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For gas hydrates, the Joule-Thomson coefficient is approximated as zero since hydrates are nearly incompressible
   * solids.
   * </p>
   */
  @Override
  public double getJouleThomsonCoefficient() {
    return 0.0;
  }
}

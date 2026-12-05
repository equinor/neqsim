package neqsim.thermodynamicoperations.flashops.saturationops;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import neqsim.thermo.phase.PhaseHydrate;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * Immutable numerical and fluid-phase evidence from a hydrate boundary calculation. Numerical convergence and CO2
 * saturation describe the calculated state, not experimental qualification, drilling-fluid applicability, or the amount
 * of hydrate formed.
 */
public final class HydrateEquilibriumDiagnostics implements Serializable {
  private static final long serialVersionUID = 1000L;
  private final boolean converged;

  /** Competing water reference at a hydrate boundary. */
  public enum WaterReference {
    /** Ice Ih supplies the water chemical potential. */
    ICE_IH,
    /** The aqueous phase supplies the water chemical potential. */
    AQUEOUS_WATER,
    /** Water vapor in the gas phase supplies the chemical potential. */
    GAS_WATER,
    /** Another fluid phase supplies the water chemical potential, for example oil. */
    FLUID_WATER,
    /** No verified phase boundary. */
    UNRESOLVED
  }

  private final WaterReference waterReference;
  private final int hydrateStructure;
  private final boolean structureHEvaluated;
  private final double temperature;
  private final double pressure;
  private final double hydrateResidual;
  private final double fluidFugacityResidual;
  private final double componentBalanceResidual;
  private final double chargeResidual;
  private final double minimumCo2TrialDistance;
  private final boolean aqueousPhase;
  private final boolean co2RichPhase;
  private final List<String> phaseTypes;

  /**
   * Captures independent values rather than retaining a mutable thermodynamic system.
   *
   * @param system calculated system
   * @param converged whether the hydrate water-fugacity equation converged
   * @param hydrateResidual dimensionless 1 - hydrate-water fugacity / fluid-water fugacity
   * @param trialDistance minimum vapour/liquid CO2 trial distance for the aqueous feed, or NaN if not assessed
   */
  HydrateEquilibriumDiagnostics(SystemInterface system, boolean converged, double hydrateResidual,
      double trialDistance) {
    this(system, converged, hydrateResidual, trialDistance, false);
  }

  /**
   * Captures independent values rather than retaining a mutable thermodynamic system.
   *
   * @param system calculated system
   * @param converged whether the hydrate water-fugacity equation converged
   * @param hydrateResidual dimensionless 1 - hydrate-water fugacity / reference-water fugacity
   * @param trialDistance minimum vapour/liquid CO2 trial distance for the aqueous feed, or NaN if not assessed
   * @param iceReference whether ice Ih supplies the reference water chemical potential
   */
  HydrateEquilibriumDiagnostics(SystemInterface system, boolean converged, double hydrateResidual, double trialDistance,
      boolean iceReference) {
    if (!converged) {
      waterReference = WaterReference.UNRESOLVED;
      hydrateStructure = 0;
    } else {
      int waterPhase = HydrateFormationTemperatureFlash.findWaterPhaseIndex(system);
      PhaseType referenceType = system.getPhase(waterPhase).getType();
      if (iceReference) {
        waterReference = WaterReference.ICE_IH;
      } else if (referenceType == PhaseType.AQUEOUS) {
        waterReference = WaterReference.AQUEOUS_WATER;
      } else if (referenceType == PhaseType.GAS) {
        waterReference = WaterReference.GAS_WATER;
      } else {
        waterReference = WaterReference.FLUID_WATER;
      }
      hydrateStructure = ((PhaseHydrate) system.getPhases()[4]).getStableHydrateStructure();
    }
    structureHEvaluated = converged && ((PhaseHydrate) system.getPhases()[4]).getStructureH() != null;
    this.converged = converged;
    this.temperature = system.getTemperature();
    this.pressure = system.getPressure();
    this.hydrateResidual = hydrateResidual;
    this.minimumCo2TrialDistance = trialDistance;
    List<String> types = new ArrayList<String>();
    boolean aqueous = false;
    boolean co2 = false;
    double balance = 0.0;
    double charge = 0.0;
    double fugacity = 0.0;
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      PhaseType type = system.getPhase(phase).getType();
      types.add(type.toString());
      aqueous |= type == PhaseType.AQUEOUS;
      co2 |= type != PhaseType.AQUEOUS && system.getBeta(phase) > 1.0e-10 && system.getPhase(phase).hasComponent("CO2")
          && system.getPhase(phase).getComponent("CO2").getx() > 0.5;
      double phaseCharge = 0.0;
      for (int component = 0; component < system.getNumberOfComponents(); component++) {
        phaseCharge += system.getPhase(phase).getComponent(component).getx()
            * system.getPhase(phase).getComponent(component).getIonicCharge();
      }
      charge = Math.max(charge, Math.abs(phaseCharge));
    }
    for (int component = 0; component < system.getNumberOfComponents(); component++) {
      double recovered = 0.0;
      for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
        recovered += system.getBeta(phase) * system.getPhase(phase).getComponent(component).getx();
      }
      balance = Math.max(balance, Math.abs(recovered - system.getPhase(0).getComponent(component).getz()));
      if (system.getNumberOfPhases() == 2 && system.getPhase(0).getComponent(component).getIonicCharge() == 0
          && !system.getPhase(0).getComponent(component).isIsIon()
          && system.getPhase(0).getComponent(component).getz() > 1.0e-30) {
        double ratio = system.getPhase(0).getFugacity(component) / system.getPhase(1).getFugacity(component);
        fugacity = Math.max(fugacity, Math.abs(Math.log(ratio)));
      }
    }
    this.phaseTypes = Collections.unmodifiableList(types);
    this.aqueousPhase = aqueous;
    this.co2RichPhase = co2;
    this.componentBalanceResidual = balance;
    this.chargeResidual = charge;
    this.fluidFugacityResidual = system.getNumberOfPhases() == 2 ? fugacity : Double.NaN;
  }

  /**
   * Identifies the reference used at the verified boundary. This flag does not report a phase amount.
   *
   * @return true if converged on the ice Ih reference
   */
  public boolean isIceReference() {
    return waterReference == WaterReference.ICE_IH;
  }

  /** @return selected water reference, or UNRESOLVED if the calculation did not converge */
  public WaterReference getWaterReference() {
    return waterReference == null ? WaterReference.UNRESOLVED : waterReference;
  }

  /** @return selected cage structure (1 for sI, 2 for sII, 3 for sH), or 0 if unresolved */
  public int getHydrateStructure() {
    return hydrateStructure;
  }

  /** @return true when an sH candidate with fitted guest parameters participated at the verified boundary */
  public boolean wasStructureHEvaluated() {
    return structureHEvaluated;
  }

  /** @return standard lattice label sI, sII or sH, or UNRESOLVED if no lattice was verified */
  public String getHydrateStructureName() {
    switch (hydrateStructure) {
    case 1:
      return "sI";
    case 2:
      return "sII";
    case 3:
      return "sH";
    default:
      return "UNRESOLVED";
    }
  }

  /** @return true when the hydrate water-fugacity equation met its numerical tolerance */
  public boolean isConverged() {
    return converged;
  }

  /** @return calculated temperature in kelvin; consult isConverged before using it */
  public double getTemperature() {
    return temperature;
  }

  /** @return pressure in bara */
  public double getPressure() {
    return pressure;
  }

  /** @return dimensionless hydrate water-fugacity residual */
  public double getHydrateResidual() {
    return hydrateResidual;
  }

  /** @return maximum absolute molecular log-fugacity ratio, or NaN without exactly two fluid phases */
  public double getFluidFugacityResidual() {
    return fluidFugacityResidual;
  }

  /** @return maximum absolute reconstructed overall mole-fraction error */
  public double getComponentBalanceResidual() {
    return componentBalanceResidual;
  }

  /** @return maximum absolute phase charge per mole of phase */
  public double getChargeResidual() {
    return chargeResidual;
  }

  /** @return minimum dimensionless CO2 trial distance of the aqueous feed, or NaN if not assessed */
  public double getMinimumCo2TrialDistance() {
    return minimumCo2TrialDistance;
  }

  /** @return true when an aqueous material phase is present */
  public boolean hasAqueousPhase() {
    return aqueousPhase;
  }

  /** @return true when a material phase other than aqueous has CO2 mole fraction above 0.5 */
  public boolean hasCO2RichPhase() {
    return co2RichPhase;
  }

  /** @return immutable material phase labels, excluding the incipient hydrate reference */
  public List<String> getPhaseTypes() {
    return phaseTypes;
  }

  /**
   * Checks numerical evidence for a saturated CO2/brine boundary.
   *
   * @return true when a converged aqueous/CO2-rich split also closes molecular fugacities and balances
   */
  public boolean isSaturatedCO2Boundary() {
    return converged && aqueousPhase && co2RichPhase && componentBalanceResidual <= 1.0e-9 && chargeResidual <= 1.0e-10
        && fluidFugacityResidual <= 1.0e-8 && Double.isFinite(minimumCo2TrialDistance);
  }
}

package neqsim.process.equipment.pipeline.twophasepipe;

import java.io.Serializable;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Thermodynamic coupling for the two-fluid transient pipe model.
 *
 * <p>
 * Provides interface between the two-fluid hydrodynamic solver and NeqSim's thermodynamic calculations. Handles flash
 * calculations to update phase properties and compositions along the pipeline.
 * </p>
 *
 * <h2>Key Functions</h2>
 * <ul>
 * <li>Update phase densities, viscosities, and enthalpies from P-T flash</li>
 * <li>Aggregate gas, hydrocarbon-liquid, and aqueous-liquid contributions by {@link PhaseType}</li>
 * <li>Calculate conservative phase-resolved mass transfer rates with donor-inventory limits</li>
 * <li>Provide sound speeds for wave propagation</li>
 * <li>Support for both rigorous flash and table interpolation</li>
 * </ul>
 *
 * <h2>Performance Considerations</h2>
 * <p>
 * Flash calculations are computationally expensive. For transient simulations with many time steps and grid cells,
 * consider using {@link FlashTable} for pre-computed property interpolation.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class ThermodynamicCoupling implements Serializable {

  private static final long serialVersionUID = 1L;

  /** Reference fluid system for flash calculations. */
  private SystemInterface referenceFluid;

  /** Thermodynamic operations object. */
  private transient ThermodynamicOperations thermoOps;

  /** Whether to use table interpolation instead of rigorous flash. */
  private boolean useFlashTable = false;

  /** Pre-computed flash table (optional). */
  private FlashTable flashTable;

  /** Minimum pressure for valid flash (Pa). */
  private double minPressure = 1e5;

  /** Maximum pressure for valid flash (Pa). */
  private double maxPressure = 500e5;

  /** Minimum temperature for valid flash (K). */
  private double minTemperature = 200.0;

  /** Maximum temperature for valid flash (K). */
  private double maxTemperature = 500.0;

  /** Flash tolerance for convergence. */
  private double flashTolerance = 1e-6;

  /** Maximum flash iterations. */
  private int maxFlashIterations = 100;

  /**
   * Result container for thermodynamic property update.
   */
  public static class ThermoProperties implements Serializable {
    private static final long serialVersionUID = 1L;

    // Phase fractions
    /** Gas mole fraction. */
    public double gasVaporFraction;

    /** Liquid mole fraction. */
    public double liquidFraction;

    /** Hydrocarbon-liquid mass fraction of total equilibrium liquid. */
    public double oilMassFractionOfLiquid;

    /** Aqueous-liquid mass fraction of total equilibrium liquid. */
    public double aqueousMassFractionOfLiquid;

    // Densities
    /** Gas density (kg/m³). */
    public double gasDensity;

    /** Liquid density (kg/m³). */
    public double liquidDensity;

    // Viscosities
    /** Gas dynamic viscosity (Pa·s). */
    public double gasViscosity;

    /** Liquid dynamic viscosity (Pa·s). */
    public double liquidViscosity;

    // Enthalpies
    /** Gas specific enthalpy (J/kg). */
    public double gasEnthalpy;

    /** Liquid specific enthalpy (J/kg). */
    public double liquidEnthalpy;

    // Sound speeds
    /** Gas sound speed (m/s). */
    public double gasSoundSpeed;

    /** Liquid sound speed (m/s). */
    public double liquidSoundSpeed;

    // A zero density means the flash did not supply this liquid.
    double oilDensity;
    double aqueousDensity;
    double oilSoundSpeed;
    double aqueousSoundSpeed;

    // Surface tension
    /** Gas-liquid surface tension (N/m). */
    public double surfaceTension;

    // Molecular weights
    /** Gas molecular weight (kg/kmol). */
    public double gasMolarMass;

    /** Liquid molecular weight (kg/kmol). */
    public double liquidMolarMass;

    // Compressibility
    /** Gas compressibility factor Z. */
    public double gasCompressibility;

    /** Liquid compressibility factor Z. */
    public double liquidCompressibility;

    // Heat capacities
    /** Gas specific heat at constant pressure Cp (J/(kg·K)). */
    public double gasCp;

    /** Liquid specific heat at constant pressure Cp (J/(kg·K)). */
    public double liquidCp;

    // Thermal conductivity
    /** Gas thermal conductivity (W/(m·K)). */
    public double gasThermalConductivity;

    /** Liquid thermal conductivity (W/(m·K)). */
    public double liquidThermalConductivity;

    /** Flash convergence flag. */
    public boolean converged = true;

    /** Error message if flash failed. */
    public String errorMessage;
  }

  /**
   * Default constructor.
   */
  public ThermodynamicCoupling() {
  }

  /**
   * Constructor with reference fluid.
   *
   * @param referenceFluid Fluid system to use as template for flash calculations
   */
  public ThermodynamicCoupling(SystemInterface referenceFluid) {
    setReferenceFluid(referenceFluid);
  }

  /**
   * Set the reference fluid for thermodynamic calculations.
   *
   * @param fluid Fluid system (will be cloned internally)
   */
  public void setReferenceFluid(SystemInterface fluid) {
    this.referenceFluid = fluid.clone();
    this.thermoOps = new ThermodynamicOperations(this.referenceFluid);
  }

  /**
   * Get the reference fluid.
   *
   * @return Reference fluid system
   */
  public SystemInterface getReferenceFluid() {
    return referenceFluid;
  }

  /**
   * Perform PT flash and extract all thermodynamic properties.
   *
   * @param pressure Pressure (Pa)
   * @param temperature Temperature (K)
   * @return ThermoProperties with all phase properties
   */
  public ThermoProperties flashPT(double pressure, double temperature) {
    ThermoProperties props = new ThermoProperties();

    // Validate inputs
    if (pressure < minPressure || pressure > maxPressure) {
      props.converged = false;
      props.errorMessage = "Pressure " + pressure + " Pa outside valid range";
      return props;
    }
    if (temperature < minTemperature || temperature > maxTemperature) {
      props.converged = false;
      props.errorMessage = "Temperature " + temperature + " K outside valid range";
      return props;
    }

    // Use table if available
    if (useFlashTable && flashTable != null) {
      return flashTable.interpolate(pressure, temperature);
    }

    // Check reference fluid
    if (referenceFluid == null) {
      props.converged = false;
      props.errorMessage = "Reference fluid not set";
      return props;
    }

    try {
      // Clone and set conditions
      SystemInterface fluid = referenceFluid.clone();
      fluid.setPressure(pressure / 1e5); // Convert Pa to bar
      fluid.setTemperature(temperature); // K
      fluid.init(0);

      // Perform flash
      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      ops.TPflash();
      fluid.initProperties();

      props = extractProperties(fluid);

    } catch (Exception e) {
      props.converged = false;
      props.errorMessage = "Flash failed: " + e.getMessage();

      // Set fallback values
      props.gasDensity = 50.0;
      props.liquidDensity = 800.0;
      props.gasViscosity = 1.5e-5;
      props.liquidViscosity = 1e-3;
      props.gasSoundSpeed = 350.0;
      props.liquidSoundSpeed = 1200.0;
      props.surfaceTension = 0.02;
    }

    return props;
  }

  /**
   * Extract phase-aggregated properties by phase identity rather than phase-array position.
   *
   * <p>
   * Hydrocarbon phases of type {@link PhaseType#OIL}, {@link PhaseType#LIQUID}, and {@link PhaseType#LIQUID_ASPHALTENE}
   * are accumulated as oil. All aqueous contributions are accumulated separately. Aggregate liquid transport properties
   * are mass weighted, while the aggregate liquid density is calculated from total liquid mass divided by total liquid
   * volume.
   * </p>
   *
   * @param fluid flashed and property-initialized fluid
   * @return phase-aggregated properties
   */
  ThermoProperties extractProperties(SystemInterface fluid) {
    ThermoProperties props = new ThermoProperties();
    double gasMoles = 0.0;
    double gasMass = 0.0;
    double gasVolume = 0.0;
    double oilMoles = 0.0;
    double oilMass = 0.0;
    double oilVolume = 0.0;
    double aqueousMoles = 0.0;
    double aqueousMass = 0.0;
    double aqueousVolume = 0.0;
    double gasViscosityMassSum = 0.0;
    double gasEnthalpyMassSum = 0.0;
    double gasSoundSpeedMassSum = 0.0;
    double gasCpMassSum = 0.0;
    double gasConductivityMassSum = 0.0;
    double gasCompressibilityMoleSum = 0.0;
    double liquidViscosityMassSum = 0.0;
    double liquidEnthalpyMassSum = 0.0;
    double oilComplianceVolumeSum = 0.0;
    double aqueousComplianceVolumeSum = 0.0;
    double liquidCpMassSum = 0.0;
    double liquidConductivityMassSum = 0.0;
    double liquidCompressibilityMoleSum = 0.0;
    int gasPhaseIndex = -1;
    double surfaceTensionMassSum = 0.0;

    for (int phaseIndex = 0; phaseIndex < fluid.getNumberOfPhases(); phaseIndex++) {
      PhaseInterface phase = fluid.getPhase(phaseIndex);
      PhaseType phaseType = phase.getType();
      double beta = Math.max(0.0, phase.getBeta());
      double molarMass = Math.max(0.0, phase.getMolarMass() * 1000.0);
      double massContribution = beta * molarMass;
      double density = Math.max(phase.getDensity("kg/m3"), 1.0e-12);
      double volumeContribution = massContribution / density;

      if (phaseType == PhaseType.GAS) {
        gasPhaseIndex = phaseIndex;
        gasMoles += beta;
        gasMass += massContribution;
        gasVolume += volumeContribution;
        gasViscosityMassSum += massContribution * phase.getViscosity("kg/msec");
        gasEnthalpyMassSum += massContribution * phase.getEnthalpy("J/kg");
        gasSoundSpeedMassSum += massContribution * phase.getSoundSpeed("m/s");
        gasCpMassSum += massContribution * phase.getCp("J/kgK");
        gasConductivityMassSum += massContribution * phase.getThermalConductivity("W/mK");
        gasCompressibilityMoleSum += beta * phase.getZ();
      } else if (isHydrocarbonLiquid(phaseType) || phaseType == PhaseType.AQUEOUS) {
        double complianceVolume = 0.0;
        if (volumeContribution > 0.0) {
          double soundSpeed = phase.getSoundSpeed("m/s");
          complianceVolume = volumeContribution / (density * soundSpeed * soundSpeed);
        }
        if (phaseType == PhaseType.AQUEOUS) {
          aqueousComplianceVolumeSum += complianceVolume;
          aqueousMoles += beta;
          aqueousMass += massContribution;
          aqueousVolume += volumeContribution;
        } else {
          oilComplianceVolumeSum += complianceVolume;
          oilMoles += beta;
          oilMass += massContribution;
          oilVolume += volumeContribution;
        }
        liquidViscosityMassSum += massContribution * phase.getViscosity("kg/msec");
        liquidEnthalpyMassSum += massContribution * phase.getEnthalpy("J/kg");
        liquidCpMassSum += massContribution * phase.getCp("J/kgK");
        liquidConductivityMassSum += massContribution * phase.getThermalConductivity("W/mK");
        liquidCompressibilityMoleSum += beta * phase.getZ();
      }
    }

    double liquidMoles = oilMoles + aqueousMoles;
    double liquidMass = oilMass + aqueousMass;
    double liquidVolume = oilVolume + aqueousVolume;
    double classifiedMoles = gasMoles + liquidMoles;
    if (classifiedMoles > 0.0) {
      props.gasVaporFraction = gasMoles / classifiedMoles;
      props.liquidFraction = liquidMoles / classifiedMoles;
    }
    if (liquidMass > 0.0) {
      props.oilMassFractionOfLiquid = oilMass / liquidMass;
      props.aqueousMassFractionOfLiquid = aqueousMass / liquidMass;
    }

    if (oilVolume > 0.0) {
      props.oilDensity = oilMass / oilVolume;
      props.oilSoundSpeed = Math.sqrt(oilVolume / (props.oilDensity * oilComplianceVolumeSum));
    }
    if (aqueousVolume > 0.0) {
      props.aqueousDensity = aqueousMass / aqueousVolume;
      props.aqueousSoundSpeed = Math.sqrt(aqueousVolume / (props.aqueousDensity * aqueousComplianceVolumeSum));
    }

    if (gasMass > 0.0 && gasMoles > 0.0 && gasVolume > 0.0) {
      props.gasDensity = gasMass / gasVolume;
      props.gasMolarMass = gasMass / gasMoles;
      props.gasViscosity = gasViscosityMassSum / gasMass;
      props.gasEnthalpy = gasEnthalpyMassSum / gasMass;
      props.gasSoundSpeed = gasSoundSpeedMassSum / gasMass;
      props.gasCp = gasCpMassSum / gasMass;
      props.gasThermalConductivity = gasConductivityMassSum / gasMass;
      props.gasCompressibility = gasCompressibilityMoleSum / gasMoles;
    } else {
      setDefaultGasProperties(props);
    }

    if (liquidMass > 0.0 && liquidMoles > 0.0 && liquidVolume > 0.0) {
      props.liquidDensity = liquidMass / liquidVolume;
      props.liquidMolarMass = liquidMass / liquidMoles;
      props.liquidViscosity = liquidViscosityMassSum / liquidMass;
      props.liquidEnthalpy = liquidEnthalpyMassSum / liquidMass;
      props.liquidSoundSpeed = Math
          .sqrt(liquidVolume / (props.liquidDensity * (oilComplianceVolumeSum + aqueousComplianceVolumeSum)));
      props.liquidCp = liquidCpMassSum / liquidMass;
      props.liquidThermalConductivity = liquidConductivityMassSum / liquidMass;
      props.liquidCompressibility = liquidCompressibilityMoleSum / liquidMoles;
    } else {
      setDefaultLiquidProperties(props);
    }

    if (gasPhaseIndex >= 0 && liquidMass > 0.0) {
      for (int phaseIndex = 0; phaseIndex < fluid.getNumberOfPhases(); phaseIndex++) {
        PhaseInterface phase = fluid.getPhase(phaseIndex);
        if (isHydrocarbonLiquid(phase.getType()) || phase.getType() == PhaseType.AQUEOUS) {
          double phaseMass = Math.max(0.0, phase.getBeta() * phase.getMolarMass() * 1000.0);
          try {
            surfaceTensionMassSum += phaseMass
                * fluid.getInterphaseProperties().getSurfaceTension(gasPhaseIndex, phaseIndex);
          } catch (Exception ignored) {
            surfaceTensionMassSum += phaseMass * 0.02;
          }
        }
      }
      props.surfaceTension = surfaceTensionMassSum / liquidMass;
    } else {
      props.surfaceTension = 0.02;
    }
    props.converged = true;
    return props;
  }

  /**
   * Check whether a NeqSim phase type belongs to the hydrocarbon-liquid inventory.
   *
   * @param phaseType phase identity
   * @return {@code true} for oil-like liquid phase types
   */
  private boolean isHydrocarbonLiquid(PhaseType phaseType) {
    return phaseType == PhaseType.OIL || phaseType == PhaseType.LIQUID || phaseType == PhaseType.LIQUID_ASPHALTENE;
  }

  /**
   * Set finite gas placeholders when no equilibrium gas phase is present.
   *
   * @param props property result to update
   */
  private void setDefaultGasProperties(ThermoProperties props) {
    props.gasDensity = 1.0;
    props.gasViscosity = 1.0e-5;
    props.gasSoundSpeed = 340.0;
    props.gasMolarMass = 20.0;
    props.gasCompressibility = 1.0;
  }

  /**
   * Set finite liquid placeholders when no equilibrium liquid phase is present.
   *
   * @param props property result to update
   */
  private void setDefaultLiquidProperties(ThermoProperties props) {
    props.liquidDensity = 800.0;
    props.liquidViscosity = 1.0e-3;
    props.liquidSoundSpeed = 1200.0;
    props.liquidMolarMass = 100.0;
    props.liquidCompressibility = 0.01;
  }

  /**
   * Perform PH flash (constant pressure and enthalpy) for adiabatic processes.
   *
   * @param pressure Pressure (Pa)
   * @param enthalpy Specific enthalpy (J/kg)
   * @return ThermoProperties with updated temperature and phase properties
   */
  public ThermoProperties flashPH(double pressure, double enthalpy) {
    ThermoProperties props = new ThermoProperties();

    if (referenceFluid == null) {
      props.converged = false;
      props.errorMessage = "Reference fluid not set";
      return props;
    }

    try {
      SystemInterface fluid = referenceFluid.clone();
      fluid.setPressure(pressure / 1e5);
      fluid.init(0);

      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      ops.PHflash(enthalpy * fluid.getTotalNumberOfMoles() * fluid.getMolarMass());
      fluid.initProperties();

      // Get resulting temperature and call PT flash for full properties
      double temperature = fluid.getTemperature();
      props = flashPT(pressure, temperature);

    } catch (Exception e) {
      props.converged = false;
      props.errorMessage = "PH flash failed: " + e.getMessage();
    }

    return props;
  }

  /**
   * Update a TwoFluidSection with thermodynamic properties at its P-T conditions. When both liquids are available,
   * their densities and frozen sound speeds are installed at the transported water cut.
   *
   * @param section Pipe section to update
   */
  public void updateSectionProperties(TwoFluidSection section) {
    ThermoProperties props = flashPT(section.getPressure(), section.getTemperature());

    if (props.converged) {
      section.setGasDensity(props.gasDensity);
      section.setGasViscosity(props.gasViscosity);
      section.setLiquidViscosity(props.liquidViscosity);
      section.setGasSoundSpeed(props.gasSoundSpeed);
      if (props.oilDensity > 0.0) {
        section.setOilDensity(props.oilDensity);
      }
      if (props.aqueousDensity > 0.0) {
        section.setWaterDensity(props.aqueousDensity);
      }
      if (props.oilDensity > 0.0 && props.aqueousDensity > 0.0) {
        double cut = section.getWaterCut();
        section.setLiquidDensity((1.0 - cut) * props.oilDensity + cut * props.aqueousDensity);
        section.setLiquidPhaseSoundSpeeds(props.oilSoundSpeed, props.aqueousSoundSpeed);
      } else {
        section.setLiquidDensity(props.liquidDensity);
        section.setLiquidSoundSpeed(props.liquidSoundSpeed);
      }
      section.setSurfaceTension(props.surfaceTension);
      section.setGasEnthalpy(props.gasEnthalpy);
      section.setLiquidEnthalpy(props.liquidEnthalpy);
    }
  }

  /**
   * Update all sections in an array with thermodynamic properties.
   *
   * @param sections Array of pipe sections
   */
  public void updateAllSections(TwoFluidSection[] sections) {
    for (TwoFluidSection section : sections) {
      updateSectionProperties(section);
    }
  }

  /**
   * Calculate mass transfer rate between phases (evaporation/condensation).
   *
   * <p>
   * Based on departure from equilibrium. Positive = liquid to gas.
   * </p>
   *
   * @param section Current section state
   * @param relaxationTime Mass transfer relaxation time (s)
   * @return Mass transfer rate (kg/(m³·s))
   */
  public double calcMassTransferRate(TwoFluidSection section, double relaxationTime) {
    if (referenceFluid == null) {
      return 0.0;
    }

    try {
      // Get equilibrium holdup at current P-T
      ThermoProperties eqProps = flashPT(section.getPressure(), section.getTemperature());

      if (!eqProps.converged) {
        return 0.0;
      }

      // Calculate equilibrium liquid holdup from vapor fraction
      // Vapor fraction is mole-based, convert to volume-based
      double eqGasVolFrac = eqProps.gasVaporFraction * eqProps.gasMolarMass / eqProps.gasDensity;
      double eqLiqVolFrac = eqProps.liquidFraction * eqProps.liquidMolarMass / eqProps.liquidDensity;
      double totalVolFrac = eqGasVolFrac + eqLiqVolFrac;

      if (totalVolFrac < 1e-10) {
        return 0.0;
      }

      double eqLiquidHoldup = eqLiqVolFrac / totalVolFrac;

      // Departure from equilibrium
      double holdupDeparture = section.getLiquidHoldup() - eqLiquidHoldup;

      // Mass transfer rate = (ρL * departure) / relaxation time
      // Positive departure means excess liquid -> evaporation (positive rate)
      return section.getLiquidDensity() * holdupDeparture / relaxationTime;

    } catch (Exception e) {
      return 0.0;
    }
  }

  /**
   * Calculate a conservative flash-driven gas/liquid mass transfer source per pipe length.
   *
   * <p>
   * Positive values mean evaporation from liquid to gas. The target is the equilibrium liquid inventory from the local
   * PT flash, expressed on the section area. The method returns kg/(m*s), which can be split conservatively into gas,
   * oil, and water equations by the hydrodynamic solver.
   * </p>
   *
   * @param section current pipe section
   * @param relaxationTime relaxation time toward flash equilibrium (s)
   * @return gas mass source per length, kg/(m*s)
   */
  public double calcMassTransferRatePerLength(TwoFluidSection section, double relaxationTime) {
    return calcPhaseMassTransferRatePerLength(section, relaxationTime).getGasSourceKgPerMetreSecond();
  }

  /**
   * Calculate conservative gas, hydrocarbon-liquid, and aqueous-liquid transfer sources.
   *
   * <p>
   * Condensation is split using equilibrium liquid mass contributions from the PT flash. Evaporation is split using the
   * actual donor inventories and each withdrawal is limited by that phase inventory divided by the relaxation time.
   * Consequently an absent oil or water phase cannot evaporate. Positive gas source denotes evaporation and negative
   * gas source denotes condensation.
   * </p>
   * <p>
   * This legacy overload uses the reference-composition equilibrium volume fraction as its target. That no-slip
   * approximation can produce artificial transfer from a hydraulically segregated equilibrium inventory. Use the
   * three-argument overload with a conserved local component state when phase slip must remain at equilibrium.
   * </p>
   *
   * @param section current pipe section
   * @param relaxationTime relaxation time toward flash equilibrium in seconds
   * @return immutable phase-resolved sources in kg/(m s)
   */
  public PhaseMassTransfer calcPhaseMassTransferRatePerLength(TwoFluidSection section, double relaxationTime) {
    if (referenceFluid == null || relaxationTime <= 0.0 || !Double.isFinite(relaxationTime)) {
      return PhaseMassTransfer.zero(false, false, "Reference fluid and a positive relaxation time are required");
    }

    ThermoProperties eqProps = flashPT(section.getPressure(), section.getTemperature());
    if (!eqProps.converged) {
      return PhaseMassTransfer.zero(false, false, eqProps.errorMessage);
    }

    double gasSource = calculateScalarGasSourcePerLength(section, relaxationTime, eqProps);
    return splitGasTransferSource(section, relaxationTime, gasSource, eqProps);
  }

  /**
   * Calculate gas-liquid transfer from the equilibrium of the conserved local component inventory.
   *
   * <p>
   * Hydraulic slip changes the amount of each phase stored in a cell without changing the equilibrium of their
   * compositions. The target must therefore be a phase mass fraction from the local component inventory, rather than
   * the no-slip volume fraction of the inlet fluid. The supplied state must already be flashed at this section's
   * pressure and temperature. The caller retains ownership; this method does not mutate it. Oil/water allocation
   * retains the donor-inventory evaporation and receiving-phase condensation closure of the two-argument method.
   * Hydrocarbon phases of type {@link PhaseType#OIL}, {@link PhaseType#LIQUID}, and {@link PhaseType#LIQUID_ASPHALTENE}
   * belong to the oil inventory, as in component transport.
   * </p>
   *
   * @param section current hydrodynamic section
   * @param relaxationTime positive finite relaxation time in seconds
   * @param localEquilibriumFluid flashed state reconstructed from conserved cell component inventories
   * @return conservative phase sources in kg/(m s)
   * @throws IllegalArgumentException if input state, relaxation time, mass, or phase identity is invalid
   */
  public PhaseMassTransfer calcPhaseMassTransferRatePerLength(TwoFluidSection section, double relaxationTime,
      SystemInterface localEquilibriumFluid) {
    if (section == null || localEquilibriumFluid == null || relaxationTime <= 0.0 || !Double.isFinite(relaxationTime)) {
      throw new IllegalArgumentException(
          "Local phase transfer requires a section, flashed local fluid and positive time");
    }
    double equilibriumMass = 0.0;
    double equilibriumGasMass = 0.0;
    for (int phaseIndex = 0; phaseIndex < localEquilibriumFluid.getNumberOfPhases(); phaseIndex++) {
      PhaseInterface phase = localEquilibriumFluid.getPhase(phaseIndex);
      double mass = phase.getMass();
      if (!Double.isFinite(mass) || mass < 0.0) {
        throw new IllegalArgumentException("Local equilibrium phase mass must be finite and nonnegative");
      }
      if (phase.getType() == PhaseType.GAS) {
        equilibriumGasMass += mass;
      } else if (!isHydrocarbonLiquid(phase.getType()) && phase.getType() != PhaseType.AQUEOUS && mass > 0.0) {
        throw new IllegalArgumentException("Unsupported local equilibrium phase " + phase.getType());
      }
      equilibriumMass += mass;
    }
    if (!(equilibriumMass > 0.0)) {
      throw new IllegalArgumentException("Local equilibrium fluid must contain positive mass");
    }
    double gasMass = Math.max(0.0, section.getGasMassPerLength());
    double liquidMass = Math.max(0.0, section.getOilMassPerLength()) + Math.max(0.0, section.getWaterMassPerLength());
    double targetGasMass = (gasMass + liquidMass) * equilibriumGasMass / equilibriumMass;
    double gasSource = (targetGasMass - gasMass) / relaxationTime;
    gasSource = Math.min(liquidMass / relaxationTime, Math.max(-gasMass / relaxationTime, gasSource));
    return splitGasTransferSource(section, relaxationTime, gasSource, extractProperties(localEquilibriumFluid));
  }

  /** Distribute gas-liquid exchange without evaporating an absent liquid donor. */
  private PhaseMassTransfer splitGasTransferSource(TwoFluidSection section, double relaxationTime, double gasSource,
      ThermoProperties eqProps) {
    if (gasSource < 0.0) {
      double oilFraction = Math.max(0.0, eqProps.oilMassFractionOfLiquid);
      double waterFraction = Math.max(0.0, eqProps.aqueousMassFractionOfLiquid);
      double fractionSum = oilFraction + waterFraction;
      if (fractionSum <= 1.0e-15) {
        return PhaseMassTransfer.zero(true, false,
            "Equilibrium liquid exists but its oil/aqueous identity is unavailable");
      }
      oilFraction /= fractionSum;
      double liquidSource = -gasSource;
      double oilSource = liquidSource * oilFraction;
      double waterSource = -gasSource - oilSource;
      return new PhaseMassTransfer(gasSource, oilSource, waterSource, true, true, null);
    }

    if (gasSource > 0.0) {
      double oilInventory = Math.max(0.0, section.getOilMassPerLength());
      double waterInventory = Math.max(0.0, section.getWaterMassPerLength());
      double liquidInventory = oilInventory + waterInventory;
      if (liquidInventory <= 0.0) {
        return PhaseMassTransfer.zero(true, true, null);
      }
      double oilWithdrawal = Math.min(gasSource * (oilInventory / liquidInventory), oilInventory / relaxationTime);
      // A round-off excess in the first withdrawal must not turn an absent second
      // donor into a negative withdrawal (and thereby create a new liquid phase).
      double waterWithdrawal = Math.min(Math.max(0.0, gasSource - oilWithdrawal), waterInventory / relaxationTime);
      double boundedGasSource = oilWithdrawal + waterWithdrawal;
      double oilSource = -oilWithdrawal;
      double waterSource = -waterWithdrawal;
      return new PhaseMassTransfer(boundedGasSource, oilSource, waterSource, true, true, null);
    }

    return PhaseMassTransfer.zero(true, true, null);
  }

  /**
   * Calculate the legacy aggregate gas source from departure from equilibrium liquid inventory.
   *
   * @param section current pipe section
   * @param relaxationTime relaxation time in seconds
   * @param eqProps equilibrium properties at section pressure and temperature
   * @return aggregate gas source in kg/(m s)
   */
  private double calculateScalarGasSourcePerLength(TwoFluidSection section, double relaxationTime,
      ThermoProperties eqProps) {

    double gasDensity = Math.max(eqProps.gasDensity, 0.1);
    double liquidDensity = Math.max(eqProps.liquidDensity, 100.0);
    double gasMolarMass = Math.max(eqProps.gasMolarMass, 1e-6);
    double liquidMolarMass = Math.max(eqProps.liquidMolarMass, 1e-6);

    double eqGasVolume = Math.max(eqProps.gasVaporFraction, 0.0) * gasMolarMass / gasDensity;
    double eqLiquidVolume = Math.max(eqProps.liquidFraction, 0.0) * liquidMolarMass / liquidDensity;
    double totalEquilibriumVolume = eqGasVolume + eqLiquidVolume;
    if (totalEquilibriumVolume <= 1e-20) {
      return 0.0;
    }

    double equilibriumLiquidHoldup = eqLiquidVolume / totalEquilibriumVolume;
    equilibriumLiquidHoldup = Math.max(0.0, Math.min(1.0, equilibriumLiquidHoldup));

    double currentLiquidMassPerLength = Math.max(0.0, section.getLiquidMassPerLength());
    if (currentLiquidMassPerLength <= 0.0) {
      currentLiquidMassPerLength = Math.max(0.0, section.getOilMassPerLength() + section.getWaterMassPerLength());
    }
    double equilibriumLiquidMassPerLength = equilibriumLiquidHoldup * liquidDensity * section.getArea();

    double source = (currentLiquidMassPerLength - equilibriumLiquidMassPerLength) / relaxationTime;
    source = Math.min(source, currentLiquidMassPerLength / relaxationTime);
    source = Math.max(source, -Math.max(0.0, section.getGasMassPerLength()) / relaxationTime);

    return Double.isFinite(source) ? source : 0.0;
  }

  /**
   * Calculate mixture sound speed for wave propagation.
   *
   * <p>
   * Uses Wood's equation for homogeneous mixture.
   * </p>
   *
   * @param section Pipe section with current state
   * @return Mixture sound speed (m/s)
   */
  public double calcMixtureSoundSpeed(TwoFluidSection section) {
    double liquidFraction = section.getLiquidHoldup();
    double gasSoundSpeed = section.getGasSoundSpeed();
    double liquidSoundSpeed = section.getLiquidSoundSpeed();
    // Preserve the legacy fallback for unavailable sound speeds of present phases only.
    if ((liquidFraction < 1.0 && (!Double.isFinite(gasSoundSpeed) || gasSoundSpeed < 1.0e-10))
        || (liquidFraction > 0.0 && (!Double.isFinite(liquidSoundSpeed) || liquidSoundSpeed < 1.0e-10))) {
      return 300.0;
    }
    return homogeneousSoundSpeed(liquidFraction, section.getGasDensity(), gasSoundSpeed, section.getLiquidDensity(),
        liquidSoundSpeed);
  }

  /**
   * Frozen homogeneous sound speed from volume-additive isentropic compliance (Wood's equation). At a pure-phase limit
   * no properties of the absent phase enter the result.
   *
   * @param secondFraction in-situ volume fraction of the second phase
   * @param rho1 first phase density (kg/m3)
   * @param c1 first phase sound speed (m/s)
   * @param rho2 second phase density (kg/m3)
   * @param c2 second phase sound speed (m/s)
   * @return homogeneous mixture sound speed (m/s)
   */
  public static double homogeneousSoundSpeed(double secondFraction, double rho1, double c1, double rho2, double c2) {
    if (secondFraction == 0.0) {
      return c1;
    }
    if (secondFraction == 1.0) {
      return c2;
    }
    double firstFraction = 1.0 - secondFraction;
    double density = firstFraction * rho1 + secondFraction * rho2;
    double compliance = firstFraction / (rho1 * c1 * c1) + secondFraction / (rho2 * c2 * c2);
    return Math.sqrt(1.0 / (density * compliance));
  }

  /**
   * Enable flash table interpolation for performance.
   *
   * @param table Pre-computed flash table
   */
  public void setFlashTable(FlashTable table) {
    this.flashTable = table;
    this.useFlashTable = (table != null);
  }

  /**
   * Get flash table.
   *
   * @return Current flash table or null
   */
  public FlashTable getFlashTable() {
    return flashTable;
  }

  /**
   * Check if flash table interpolation is enabled.
   *
   * @return True if using table interpolation
   */
  public boolean isUsingFlashTable() {
    return useFlashTable;
  }

  /**
   * Set valid pressure range for flash calculations.
   *
   * @param min Minimum pressure (Pa)
   * @param max Maximum pressure (Pa)
   */
  public void setPressureRange(double min, double max) {
    this.minPressure = min;
    this.maxPressure = max;
  }

  /**
   * Set valid temperature range for flash calculations.
   *
   * @param min Minimum temperature (K)
   * @param max Maximum temperature (K)
   */
  public void setTemperatureRange(double min, double max) {
    this.minTemperature = min;
    this.maxTemperature = max;
  }

  /**
   * Set flash convergence tolerance.
   *
   * @param tolerance Convergence tolerance
   */
  public void setFlashTolerance(double tolerance) {
    this.flashTolerance = tolerance;
  }

  /**
   * Get flash convergence tolerance.
   *
   * @return Current tolerance
   */
  public double getFlashTolerance() {
    return flashTolerance;
  }

  /**
   * Set maximum flash iterations.
   *
   * @param maxIterations Maximum iterations
   */
  public void setMaxFlashIterations(int maxIterations) {
    this.maxFlashIterations = maxIterations;
  }

  /**
   * Get maximum flash iterations.
   *
   * @return Maximum iterations
   */
  public int getMaxFlashIterations() {
    return maxFlashIterations;
  }
}

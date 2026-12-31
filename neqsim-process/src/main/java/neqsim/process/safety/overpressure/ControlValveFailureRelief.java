package neqsim.process.safety.overpressure;

import java.util.ArrayList;
import java.util.List;
import neqsim.thermo.system.SystemInterface;

/**
 * Calculates the relief load from control-valve failure (fail-open) per TR3001 section 4.7.7 (SR-26501) and API STD 521
 * section 4.4.9.
 *
 * <p>
 * TR3001 SR-26501 requires the fail-open case to be evaluated with the upstream pressure at the maximum operating
 * pressure and to account for the possibility that the effective valve capacity (Cv) increases above the nominal value
 * through trim erosion or vibration. This calculator accepts either a valve Cv or an effective flow area.
 * </p>
 *
 * <p>
 * With a Cv, gas and liquid use the flow equations in IEC 60534-2-1. The flow is choked by the pressure drop ratio
 * factor xT for gas and by the pressure recovery factor FL for liquid. The defaults are typical for a globe valve,
 * which has high factors and therefore a high flow. The standard has no equation for gas and liquid together. That case
 * uses an opening that passes the same liquid flow as the valve, and the homogeneous equilibrium model.
 * </p>
 *
 * <p>
 * With an effective area, gas uses the isentropic nozzle formula. Liquid, two-phase flow and dense gas (Z below 0.8)
 * use the homogeneous equilibrium model. For these fluids the scenario has the phase and the properties after the
 * valve. Without a fluid the calculator can only assume gas.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class ControlValveFailureRelief {
  /** Scenario name. */
  private String name = "Control valve failure";
  /** Supplied effective fail-open area in square metres. */
  private double effectiveAreaM2 = Double.NaN;
  /** Valve flow coefficient used when an area is not supplied. */
  private double cv = Double.NaN;
  /** Pressure drop ratio factor xT for gas (dimensionless). */
  private double pressureDropRatioFactor = 0.75;
  /** Liquid pressure recovery factor FL (dimensionless). */
  private double liquidPressureRecoveryFactor = 0.90;
  /** Multiplier for increased valve capacity. */
  private double cvErosionMargin = 1.0;
  /** Upstream pressure in bara. */
  private double upstreamPressureBara = Double.NaN;
  /** Upstream temperature in kelvin. */
  private double upstreamTemperatureK = Double.NaN;
  /** Downstream pressure in bara. */
  private double downstreamPressureBara = Double.NaN;
  /** Nozzle discharge coefficient. */
  private double dischargeCoefficient = 0.85;
  /** Fluid used to evaluate gas properties, when supplied. */
  private SystemInterface fluid = null;
  /** Supplied gas specific heat ratio. */
  private double specificHeatRatio = Double.NaN;
  /** Supplied gas molar mass in kg/mol. */
  private double molarMassKgPerMol = Double.NaN;

  /** Creates a control-valve failure relief calculator. */
  public ControlValveFailureRelief() {
  }

  /**
   * Sets the scenario name.
   *
   * @param name the scenario name
   * @return this calculator for chaining
   */
  public ControlValveFailureRelief setName(String name) {
    this.name = name;
    return this;
  }

  /**
   * Sets the effective fail-open flow area directly.
   *
   * @param effectiveAreaM2 the effective flow area in m^2; must be positive
   * @return this calculator for chaining
   */
  public ControlValveFailureRelief setEffectiveAreaM2(double effectiveAreaM2) {
    this.effectiveAreaM2 = effectiveAreaM2;
    return this;
  }

  /**
   * Sets the valve flow coefficient Cv of the fully open valve. It is used when no explicit area is supplied.
   *
   * @param cv the valve flow coefficient (US gpm/psi^0.5)
   * @return this calculator for chaining
   */
  public ControlValveFailureRelief setCv(double cv) {
    this.cv = cv;
    return this;
  }

  /**
   * Sets the pressure drop ratio factor xT from the valve data sheet. It decides when a gas flow is choked. The default
   * of 0.75 is typical for a globe valve. Ball and butterfly valves have lower values.
   *
   * @param pressureDropRatioFactor xT at full opening (dimensionless); must be positive
   * @return this calculator for chaining
   */
  public ControlValveFailureRelief setPressureDropRatioFactor(double pressureDropRatioFactor) {
    requirePositive("Pressure drop ratio factor xT", pressureDropRatioFactor);
    this.pressureDropRatioFactor = pressureDropRatioFactor;
    return this;
  }

  /**
   * Sets the liquid pressure recovery factor FL from the valve data sheet. It decides when a liquid flow is choked. The
   * default of 0.90 is typical for a globe valve. Ball and butterfly valves have lower values.
   *
   * @param liquidPressureRecoveryFactor FL at full opening (dimensionless); must be positive
   * @return this calculator for chaining
   */
  public ControlValveFailureRelief setLiquidPressureRecoveryFactor(double liquidPressureRecoveryFactor) {
    requirePositive("Liquid pressure recovery factor FL", liquidPressureRecoveryFactor);
    this.liquidPressureRecoveryFactor = liquidPressureRecoveryFactor;
    return this;
  }

  /**
   * Refuses a valve factor that would give a meaningless flow.
   *
   * @param name factor name for the message
   * @param value factor value
   */
  private static void requirePositive(String name, double value) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be a positive number, got " + value);
    }
  }

  /**
   * Sets a multiplier applied to Cv to account for trim erosion or vibration increasing the effective capacity per
   * TR3001 SR-26501. A value of 1.0 applies no margin.
   *
   * @param cvErosionMargin the Cv margin multiplier (dimensionless); must be at least 1
   * @return this calculator for chaining
   */
  public ControlValveFailureRelief setCvErosionMargin(double cvErosionMargin) {
    this.cvErosionMargin = cvErosionMargin;
    return this;
  }

  /**
   * Sets the upstream pressure, normally the maximum operating pressure of the source.
   *
   * @param upstreamPressureBara the upstream pressure in bara; must be positive
   * @return this calculator for chaining
   */
  public ControlValveFailureRelief setUpstreamPressureBara(double upstreamPressureBara) {
    this.upstreamPressureBara = upstreamPressureBara;
    return this;
  }

  /**
   * Sets the upstream temperature.
   *
   * @param upstreamTemperatureC the upstream temperature in degrees Celsius
   * @return this calculator for chaining
   */
  public ControlValveFailureRelief setUpstreamTemperatureC(double upstreamTemperatureC) {
    this.upstreamTemperatureK = upstreamTemperatureC + 273.15;
    return this;
  }

  /**
   * Sets the downstream (protected, low-pressure) pressure.
   *
   * @param downstreamPressureBara the downstream pressure in bara; must be non-negative
   * @return this calculator for chaining
   */
  public ControlValveFailureRelief setDownstreamPressureBara(double downstreamPressureBara) {
    this.downstreamPressureBara = downstreamPressureBara;
    return this;
  }

  /**
   * Sets the discharge coefficient applied to the effective area. It has no effect when the flow is found from Cv.
   *
   * @param dischargeCoefficient the discharge coefficient Cd in (0, 1]
   * @return this calculator for chaining
   */
  public ControlValveFailureRelief setDischargeCoefficient(double dischargeCoefficient) {
    this.dischargeCoefficient = dischargeCoefficient;
    return this;
  }

  /**
   * Sets the upstream fluid used to evaluate the relieving-fluid properties. When supplied it overrides any explicitly
   * set specific-heat ratio and molar mass.
   *
   * @param fluid the NeqSim fluid; not null
   * @return this calculator for chaining
   */
  public ControlValveFailureRelief setFluid(SystemInterface fluid) {
    this.fluid = fluid;
    return this;
  }

  /**
   * Sets the gas specific-heat ratio Cp/Cv to use when no fluid is supplied.
   *
   * @param specificHeatRatio the specific-heat ratio (dimensionless); must be greater than 1
   * @return this calculator for chaining
   */
  public ControlValveFailureRelief setSpecificHeatRatio(double specificHeatRatio) {
    this.specificHeatRatio = specificHeatRatio;
    return this;
  }

  /**
   * Sets the gas molar mass to use when no fluid is supplied.
   *
   * @param molarMassKgPerMol the molar mass in kg/mol; must be positive
   * @return this calculator for chaining
   */
  public ControlValveFailureRelief setMolarMassKgPerMol(double molarMassKgPerMol) {
    this.molarMassKgPerMol = molarMassKgPerMol;
    return this;
  }

  /**
   * Calculates the control-valve failure relief scenario.
   *
   * @return the {@link ReliefScenario} with the fail-open relief rate
   */
  public ReliefScenario calculate() {
    List<String> warnings = new ArrayList<String>();

    double k = !Double.isNaN(specificHeatRatio) ? specificHeatRatio : 1.3;
    double mm = !Double.isNaN(molarMassKgPerMol) ? molarMassKgPerMol : 0.020;
    double z = 1.0;
    double tempK = !Double.isNaN(upstreamTemperatureK) ? upstreamTemperatureK : 288.15;
    ReliefFluidState state = null;
    if (fluid != null && !Double.isNaN(upstreamPressureBara)) {
      state = ReliefFluidState.evaluate(fluid, upstreamPressureBara, tempK, warnings);
      k = state.specificHeatRatio;
      mm = state.molarMassKgPerMol;
      z = state.compressibility;
      tempK = state.temperatureK;
    }

    boolean realFluidFlow = state != null && state.needsRealFluidFlow();
    boolean hasArea = !Double.isNaN(effectiveAreaM2) && effectiveAreaM2 > 0.0;
    boolean hasCv = !Double.isNaN(cv) && cv > 0.0;
    double downstreamPressure = !Double.isNaN(downstreamPressureBara) ? downstreamPressureBara : 1.01325;
    double rate = 0.0;
    if (!hasArea && !hasCv) {
      warnings.add("Neither effective area nor Cv set; relief rate is zero");
    } else if (Double.isNaN(upstreamPressureBara) || upstreamPressureBara <= 0.0) {
      warnings.add("Upstream pressure not set; relief rate is zero");
    } else if (hasArea) {
      warnings.add(String.format("Discharge coefficient Cd = %.2f", dischargeCoefficient));
      rate = realFluidFlow
          ? RestrictionReliefFlow.throughOpening(fluid, state, upstreamPressureBara, downstreamPressure,
              dischargeCoefficient, effectiveAreaM2, warnings)
          : NozzleFlow.gasMassRateKgPerS(dischargeCoefficient, effectiveAreaM2, upstreamPressureBara * 1.0e5,
              downstreamPressure * 1.0e5, tempK, mm, k);
    } else {
      rate = flowFromCv(state, downstreamPressure, tempK, mm, k, warnings);
    }

    ReliefScenario.Builder builder = new ReliefScenario.Builder(name, ReliefCause.CONTROL_VALVE_FAILURE)
        .phase(ReliefPhase.VAPOUR).reliefRateKgPerS(rate).reliefTemperatureK(tempK).molarMassKgPerMol(mm)
        .compressibility(z).specificHeatRatio(k)
        .addAssumption("Fail-open control valve, upstream at maximum operating pressure per TR3001 SR-26501");
    if (realFluidFlow) {
      ReliefPhaseProperties.applyAfterRestriction(builder, fluid, state, upstreamPressureBara, downstreamPressure, rate,
          warnings);
    }
    builder.assumptions(warnings);
    return builder.build();
  }

  /**
   * Calculates the flow through the open valve from its Cv, with the equation for the phase at the inlet.
   *
   * @param state inlet state, or null when no fluid is supplied
   * @param downstreamPressure downstream pressure in bara
   * @param temperatureK upstream temperature in K
   * @param molarMass molar mass in kg/mol
   * @param heatCapacityRatio supplied ratio of heat capacities, used without a fluid
   * @param notes list that receives the method and any warning
   * @return mass flow in kg/s
   */
  private double flowFromCv(ReliefFluidState state, double downstreamPressure, double temperatureK, double molarMass,
      double heatCapacityRatio, List<String> notes) {
    double effectiveCv = cv * cvErosionMargin;
    if (cvErosionMargin > 1.0) {
      notes.add(String.format("Cv increased by erosion/vibration margin %.2f per TR3001 SR-26501", cvErosionMargin));
    }
    if (state == null || state.phase == ReliefPhase.VAPOUR) {
      double density = state != null ? state.densityKgPerM3
          : upstreamPressureBara * 1.0e5 * molarMass / (NozzleFlow.R_GAS * temperatureK);
      double idealRatio = state != null ? state.idealHeatCapacityRatio : heatCapacityRatio;
      notes.add(String.format("Gas flow from Cv with IEC 60534-2-1, xT = %.2f", pressureDropRatioFactor));
      return RestrictionReliefFlow.gasThroughControlValve(effectiveCv, upstreamPressureBara, downstreamPressure,
          density, idealRatio, pressureDropRatioFactor);
    }
    if (state.phase == ReliefPhase.LIQUID) {
      notes.add(String.format("Liquid flow from Cv with IEC 60534-2-1, FL = %.2f", liquidPressureRecoveryFactor));
      return RestrictionReliefFlow.liquidThroughControlValve(fluid, state, effectiveCv, upstreamPressureBara,
          downstreamPressure, liquidPressureRecoveryFactor, notes);
    }
    notes.add("Gas and liquid at the valve inlet: opening with the same liquid flow as the valve (Cv = 38 Cd A_in2)");
    return RestrictionReliefFlow.throughOpening(fluid, state, upstreamPressureBara, downstreamPressure, 1.0,
        RestrictionReliefFlow.equivalentOpeningM2(effectiveCv), notes);
  }
}

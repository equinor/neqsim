/*
 * SolidComponent.java
 *
 * Created on 18. august 2001, 12:45
 */

package neqsim.thermo.component;

import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.util.database.NeqSimDataBase;

/**
 * ComponentSolid class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class ComponentSolid extends ComponentSrk {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Normal water triple-point temperature in kelvin, IAPWS R14-08(2011). */
  private static final double WATER_TRIPLE_TEMPERATURE = 273.16;
  /** Normal water triple-point pressure in pascals, IAPWS R14-08(2011). */
  private static final double WATER_TRIPLE_PRESSURE = 611.657;
  /**
   * Ice-Ih melting-pressure slope in Pa/K at the triple point. Derived from IAPWS R14-08(2011), equation 1.
   */
  private static final double WATER_MELTING_PRESSURE_SLOPE = -WATER_TRIPLE_PRESSURE / WATER_TRIPLE_TEMPERATURE
      * (1195393.37 * 3.0 + 80818.3159 * 25.75 + 3338.26860 * 103.75);
  /** Constant liquid-minus-ice heat capacity of water in J/(mol K) used by the fusion approximation. */
  private static final double WATER_ICE_DELTA_CP = 37.12;

  /**
   * Returns the fugacity of pure ice Ih divided by the fugacity of pure liquid water at the same temperature and
   * pressure.
   *
   * <p>
   * The ratio integrates the fusion Gibbs energy from the triple point (273.16 K, 611.657 Pa) with the heat of fusion,
   * a constant liquid-minus-ice heat capacity of 37.12 J/(mol K) and a constant fusion volume obtained from the
   * triple-point Clapeyron slope of IAPWS R14-08(2011), equation 1. It is not the full IAPWS ice equation of state.
   * Multiplying the ratio by the fugacity of pure liquid water from the fluid model gives the fugacity of ice in that
   * model, which is how {@link #fugcoef2(PhaseInterface)} and the hydrate formation-temperature flash use it, so ice
   * and ice-hydrate equilibria share one ice description. Below the melting temperature the ratio is less than one.
   * </p>
   *
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @param heatOfFusion molar heat of fusion of water at the triple point in J/mol
   * @return dimensionless ratio f(ice) / f(pure liquid water)
   */
  public static double waterIceToLiquidFugacityRatio(double temperature, double pressure, double heatOfFusion) {
    // Clapeyron gives v_ice - v_liquid = -H_fusion / (T_triple * dp_melt/dT).
    // Retain the constant-volume fusion approximation; do not use the missing water solid-density polynomial.
    double fusionVolume = -heatOfFusion / (WATER_TRIPLE_TEMPERATURE * WATER_MELTING_PRESSURE_SLOPE);
    double pressureCorrection = fusionVolume * (pressure * 1.0e5 - WATER_TRIPLE_PRESSURE) / (R * temperature);
    return Math.exp(-heatOfFusion / (R * temperature) * (1.0 - temperature / WATER_TRIPLE_TEMPERATURE)
        + WATER_ICE_DELTA_CP / (R * temperature) * (WATER_TRIPLE_TEMPERATURE - temperature)
        - WATER_ICE_DELTA_CP / R * Math.log(WATER_TRIPLE_TEMPERATURE / temperature) + pressureCorrection);
  }

  double dpdt = 1.0;
  double SolidFug = 0.0;
  double PvapSolid = 0.0;
  double PvapSoliddT = 0.0;
  double solvol = 0.0;
  double soldens = 0.0;
  boolean CCequation = true;
  boolean AntoineSolidequation = true;
  double pureCompFug = 0.0;

  /** Explicit opt-in to the sublimation-pressure reference; the liquid reference remains default. */
  private boolean useSolidVaporPressure = false;

  /** Reference phase containing only this single component, i.e., mixing rules are not relevant. */
  PhaseInterface refPhase = null;

  /**
   * Constructor for ComponentSolid.
   *
   * @param name Name of component.
   * @param moles Total number of moles of component.
   * @param molesInPhase Number of moles in phase.
   * @param compIndex Index number of component in phase object component array.
   */
  public ComponentSolid(String name, double moles, double molesInPhase, int compIndex) {
    super(name, moles, molesInPhase, compIndex);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Publishes a finite exclusion coefficient when solid checking is disabled or for methane, whose freezing equilibrium
   * is not provided by this empirical phase. The liquid-reference route is the default; sublimation pressure is an
   * explicit per-component choice.
   * </p>
   */
  @Override
  public double fugcoef(PhaseInterface phase1) {
    if (!doSolidCheck() || componentName.equals("methane")) {
      fugacityCoefficient = 1e30;
      dfugdt = 0.0;
      dfugdp = 0.0;
      return fugacityCoefficient;
    }
    if (useSolidVaporPressure) {
      return fugcoef(phase1.getTemperature(), phase1.getPressure());
    }
    return fugcoef2(phase1);
  }

  /**
   * Select the sublimation-pressure reference for the phase-based fugacity entry point.
   *
   * <p>
   * The default is false (liquid reference and fusion properties). This option requires positive sublimation data, a
   * configured pure reference phase, and temperature no higher than the triple point. It does not enable solid checking
   * or methane freezing.
   * </p>
   *
   * @param enabled true to use the sublimation-pressure reference
   * @throws IllegalArgumentException if enabled on a specialized solid component with its own model
   */
  public void setUseSolidVaporPressure(boolean enabled) {
    if (enabled && getClass() != ComponentSolid.class) {
      throw new IllegalArgumentException(
          "Sublimation reference selection requires ComponentSolid; specialized solid components use their own model");
    }
    useSolidVaporPressure = enabled;
  }

  /**
   * Return the selected empirical solid reference route.
   *
   * @return true when sublimation pressure is selected
   */
  public boolean isUseSolidVaporPressure() {
    return useSolidVaporPressure;
  }

  /** {@inheritDoc} */
  @Override
  public double logfugcoefdT(PhaseInterface phase) {
    if (useSolidVaporPressure) {
      fugcoef(phase);
      return dfugdt;
    }
    return super.logfugcoefdT(phase);
  }

  /** {@inheritDoc} */
  @Override
  public double logfugcoefdP(PhaseInterface phase) {
    if (useSolidVaporPressure) {
      fugcoef(phase);
      return dfugdp;
    }
    return super.logfugcoefdP(phase);
  }

  /** {@inheritDoc} */
  @Override
  public double[] logfugcoefdN(PhaseInterface phase) {
    if (useSolidVaporPressure) {
      java.util.Arrays.fill(dfugdn, 0.0);
      java.util.Arrays.fill(dfugdx, 0.0);
      return dfugdn;
    }
    return super.logfugcoefdN(phase);
  }

  /** {@inheritDoc} */
  @Override
  public double logfugcoefdNi(PhaseInterface phase, int component) {
    if (useSolidVaporPressure) {
      ensureCompositionDerivativeCapacity(component + 1);
      dfugdn[component] = 0.0;
      dfugdx[component] = 0.0;
      return 0.0;
    }
    return super.logfugcoefdNi(phase, component);
  }

  /**
   * Evaluate the explicit sublimation-pressure solid reference and publish its coefficient.
   *
   * <p>
   * Uses Clausius-Clapeyron when positive heat of sublimation and triple-point pressure are available, otherwise the
   * solid Antoine correlation. Density is in kg/m3; only an entirely absent density polynomial uses the documented 1000
   * kg/m3 screening fallback. This direct correlation call, like {@link #fugcoef2(PhaseInterface)}, does not apply the
   * phase-entry-point solid-check selection.
   * </p>
   *
   * @param temp temperature in K, above zero and no higher than the triple point
   * @param pres absolute pressure in bara, above zero
   * @return dimensionless solid fugacity coefficient
   * @throws IllegalArgumentException if temperature or pressure is outside the supported domain
   * @throws IllegalStateException if reference data or a finite positive coefficient is unavailable
   */
  public double fugcoef(double temp, double pres) {
    if (!Double.isFinite(temp) || temp <= 0.0 || !Double.isFinite(pres) || pres <= 0.0
        || !Double.isFinite(getTriplePointTemperature()) || getTriplePointTemperature() <= 0.0
        || temp > getTriplePointTemperature()) {
      throw new IllegalArgumentException("Solid vapor-pressure reference requires 0 < T <= triple point and P > 0");
    }
    double step = Math.min(1e-4 * temp, 0.01);
    double lower = temp - step;
    double upper = Math.min(temp + step, getTriplePointTemperature());
    double lowerLogPhi = Math.log(solidVaporPressureCoefficient(lower, pres));
    double upperLogPhi = Math.log(solidVaporPressureCoefficient(upper, pres));
    // Restore the reference phase and public coefficient to the requested state after differencing.
    double coefficient = solidVaporPressureCoefficient(temp, pres);
    dfugdt = (upperLogPhi - lowerLogPhi) / (upper - lower);
    dfugdp = solvol * 1e5 / (R * temp) - 1.0 / pres;
    fugacityCoefficient = coefficient;
    SolidFug = coefficient * pres;
    return coefficient;
  }

  /**
   * Evaluate a sublimation reference without changing the published fugacity coefficient.
   *
   * @param temp temperature in K
   * @param pres absolute pressure in bara
   * @return dimensionless coefficient
   */
  private double solidVaporPressureCoefficient(double temp, double pres) {
    if (refPhase == null) {
      throw new IllegalStateException("Solid reference fluid phase is not configured for " + componentName);
    }
    CCequation = Double.isFinite(Hsub) && Hsub > 0.0 && Double.isFinite(triplePointPressure)
        && triplePointPressure > 0.0;
    AntoineSolidequation = Double.isFinite(AntoineASolid) && Math.abs(AntoineASolid) > 1e-6
        && Double.isFinite(AntoineBSolid) && Double.isFinite(AntoineCSolid);
    if (CCequation) {
      PvapSolid = getCCsolidVaporPressure(temp);
    } else if (AntoineSolidequation) {
      PvapSolid = getSolidVaporPressure(temp);
    } else {
      throw new IllegalStateException("No solid vapor-pressure correlation for " + componentName);
    }
    if (!Double.isFinite(PvapSolid) || PvapSolid <= 0.0) {
      throw new IllegalStateException("Invalid solid vapor pressure for " + componentName);
    }
    boolean hasDensity = false;
    for (double coefficient : solidDensityCoefs) {
      hasDensity |= coefficient != 0.0;
    }
    soldens = hasDensity ? getPureComponentSolidDensity(temp) : 1000.0;
    if (!Double.isFinite(soldens) || soldens <= 0.0) {
      throw new IllegalStateException("Invalid solid density for " + componentName);
    }
    solvol = getMolarMass() / soldens;
    refPhase.setTemperature(temp);
    refPhase.setPressure(PvapSolid);
    refPhase.init(refPhase.getNumberOfMolesInPhase(), 1, 1, PhaseType.GAS, 1.0);
    double vaporCoefficient = refPhase.getComponent(0).fugcoef(refPhase);
    double coefficient = PvapSolid / pres * vaporCoefficient * Math.exp(solvol * (pres - PvapSolid) * 1e5 / (R * temp));
    if (!Double.isFinite(coefficient) || coefficient <= 0.0) {
      throw new IllegalStateException("Invalid solid fugacity coefficient for " + componentName);
    }
    return coefficient;
  }

  /**
   * Calculate, set and return fugacity coefficient.
   *
   * <p>
   * For water the fusion-volume correction uses the triple-point Clapeyron slope from IAPWS R14-08(2011), equation 1,
   * with pressure converted from bar to Pa. The existing fusion-enthalpy and constant heat-capacity approximation is
   * retained; this is not the full IAPWS ice equation of state. The pure-liquid reference remains the configured fluid
   * model, including CPA when selected by the caller.
   * </p>
   *
   * @param phase1 a {@link neqsim.thermo.phase.PhaseInterface} object to get fugacity coefficient of.
   * @return Fugacity coefficient
   */
  public double fugcoef2(PhaseInterface phase1) {
    refPhase.setTemperature(phase1.getTemperature());
    refPhase.setPressure(phase1.getPressure());
    try {
      refPhase.init(refPhase.getNumberOfMolesInPhase(), 1, 1, PhaseType.LIQUID, 1.0);
    } catch (Exception ex) {
      logger.error(ex.getMessage());
    }
    refPhase.getComponent(0).fugcoef(refPhase);

    double liquidPhaseFugacity = refPhase.getComponent(0).getFugacityCoefficient() * refPhase.getPressure();

    if (componentName.equals("water")) {
      fugacityCoefficient = liquidPhaseFugacity / phase1.getPressure()
          * waterIceToLiquidFugacityRatio(phase1.getTemperature(), phase1.getPressure(), getHeatOfFusion());
      SolidFug = getx() * phase1.getPressure() * fugacityCoefficient;
      return fugacityCoefficient;
    }

    double tripleTemperature = getTriplePointTemperature();
    // Calculates delta Cp solid-liquid.
    double deltaCpSL = -(getPureComponentCpSolid(tripleTemperature) - getPureComponentCpLiquid(tripleTemperature));

    // Preserve the existing non-water fusion-volume reference.
    double temp = getPureComponentLiquidDensity(tripleTemperature);
    double liqMolVol = temp > 1e-20 ? getMolarMass() / temp : getMolarMass() / refPhase.getDensity();
    temp = getPureComponentSolidDensity(tripleTemperature);
    double solMolVol = temp > 1e-20 ? getMolarMass() / temp : liqMolVol;
    double pressureCorrection = (solMolVol - liqMolVol) * (phase1.getPressure() - 1.0) / (R * phase1.getTemperature());

    fugacityCoefficient = liquidPhaseFugacity / phase1.getPressure()
        * Math.exp(
            -getHeatOfFusion() / (R * phase1.getTemperature()) * (1.0 - phase1.getTemperature() / tripleTemperature)
                + deltaCpSL / (R * phase1.getTemperature()) * (tripleTemperature - phase1.getTemperature())
                - deltaCpSL / R * Math.log(tripleTemperature / phase1.getTemperature()) + pressureCorrection);

    // System.out.println("solidfug " + SolidFug);
    SolidFug = getx() * phase1.getPressure() * fugacityCoefficient;
    return fugacityCoefficient;
  }

  // public double dfugdt(PhaseInterface phase, int numberOfComps, double temp, double pres){
  // if(componentName.equals("water")){
  // // double solvol = 1.0/getPureComponentSolidDensity(getMeltingPointTemperature())*molarMass;
  // double solvol = 1.0/(780*0.92)*getMolarMass();

  // dfugdt =
  // Math.log((getSolidVaporPressuredT(temp)*Math.exp(solvol/(R*temp)*(pres-getSolidVaporPressure(temp))))/pres);
  // }
  // else if(componentName.equals("MEG")){
  // double solvol = 1.0/getPureComponentSolidDensity(getMeltingPointTemperature())*molarMass;
  // dfugdt = Math.log((getSolidVaporPressuredT(temp))/pres);
  // }
  // else if(componentName.equals("S8")){
  // double solvol = 1.0/(1800.0)*getMolarMass();
  // dfugdt =
  // Math.log((getSolidVaporPressuredT(temp)*10*Math.exp(solvol/(R*temp)*(pres-getSolidVaporPressure(temp)*10)))/pres);
  // }

  // else dfugdt=0;
  // return dfugdt;
  // }
  // public double getdpdt() {
  // return dpdt;
  // }
  /**
   * getMolarVolumeSolid.
   *
   * @return a double
   */
  public double getMolarVolumeSolid() {
    return getPureComponentSolidDensity(getMeltingPointTemperature()) / molarMass;
  }

  /**
   * setSolidRefFluidPhase.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public void setSolidRefFluidPhase(PhaseInterface phase) {
    try {
      // if ((!isTBPfraction && !isPlusFraction)
      // || neqsim.util.database.NeqSimDataBase.createTemporaryTables()) {
      refPhase = phase.getClass().getDeclaredConstructor().newInstance();
      refPhase.setTemperature(273.0);
      refPhase.setPressure(1.0);
      try {
        if (NeqSimDataBase.hasComponent(componentName) || NeqSimDataBase.hasTempComponent(componentName)) {
          refPhase.addComponent(componentName, 10.0, 10.0, 0);
        } else {
          refPhase.addComponent("methane", 10.0, 10.0, 0);
          refPhase.getComponent("methane").setComponentName(componentName);
        }
      } catch (Exception ex) {
        logger.error("error occured in setSolidRefFluidPhase ", ex);
        refPhase.addComponent("methane", 10.0, 10.0, 0);
        refPhase.getComponent("methane").setComponentName(componentName);
      }
      // The pure-liquid reference must be the same EOS component as in the fluid. A pseudo component
      // that is not in the (temporary) database is built on a methane template above, so its critical
      // properties are copied from the fluid; for database components this keeps tuned values consistent.
      ComponentInterface fluidComponent = phase.getComponent(componentName);
      ComponentInterface refComponent = refPhase.getComponent(componentName);
      refComponent.setTC(fluidComponent.getTC());
      refComponent.setPC(fluidComponent.getPC());
      refComponent.setMolarMass(fluidComponent.getMolarMass());
      refComponent.setNormalLiquidDensity(fluidComponent.getNormalLiquidDensity());
      refComponent.setAcentricFactor(fluidComponent.getAcentricFactor());
      refComponent.setAttractiveTerm(fluidComponent.getAttractiveTermNumber());
      refPhase.init(refPhase.getNumberOfMolesInPhase(), 1, 0, PhaseType.GAS, 1.0);
      refPhase.setMixingRule(null);
      // }
    } catch (ReflectiveOperationException | RuntimeException ex) {
      logger.error("error occured", ex);
    }
  }

  /**
   * getVolumeCorrection2.
   *
   * @return a double
   */
  public double getVolumeCorrection2() {
    return 0.0;
  }
}

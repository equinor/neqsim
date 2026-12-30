/*
 * SolidComponent.java
 *
 * Created on 18. august 2001, 12:45
 */

package neqsim.thermo.component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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

  double dpdt = 1.0;
  double SolidFug = 0.0;
  double PvapSolid = 0.0;
  double PvapSoliddT = 0.0;
  double solvol = 0.0;
  double soldens = 0.0;
  boolean CCequation = true;
  boolean AntoineSolidequation = true;
  double pureCompFug = 0.0;

  /** Relative temperature step of the difference stencil for the caloric properties. */
  private static final double CALORIC_TEMPERATURE_STEP = 5.0e-4;
  /** Lowest accepted ratio of tabulated solid density to normal liquid density. Ice is the lightest case, 0.92. */
  private static final double MINIMUM_SOLID_LIQUID_DENSITY_RATIO = 0.8;
  /** Highest accepted ratio of tabulated solid density to normal liquid density. */
  private static final double MAXIMUM_SOLID_LIQUID_DENSITY_RATIO = 2.2;

  /** Explicit opt-in to the sublimation-pressure reference; the liquid reference remains default. */
  private boolean useSolidVaporPressure = false;

  /** Components whose missing solid density has been logged, to write one warning and not one per iteration. */
  private static final Set<String> REPORTED_DENSITY_ESTIMATES = ConcurrentHashMap.newKeySet();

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

    boolean water = componentName.equals("water");
    double tripleTemperature = water ? WATER_TRIPLE_TEMPERATURE : getTriplePointTemperature();
    // Calculates delta Cp solid-liquid.
    double deltaCpSL = -(getPureComponentCpSolid(tripleTemperature) - getPureComponentCpLiquid(tripleTemperature));
    if (water) {
      deltaCpSL = 37.12;
    }

    double pressureCorrection;
    if (water) {
      // Clapeyron gives v_ice - v_liquid = -H_fusion / (T_triple * dp_melt/dT).
      // Retain the constant-volume fusion approximation; do not use the missing water solid-density polynomial.
      double fusionVolume = -getHeatOfFusion() / (WATER_TRIPLE_TEMPERATURE * WATER_MELTING_PRESSURE_SLOPE);
      pressureCorrection = fusionVolume * (phase1.getPressure() * 1.0e5 - WATER_TRIPLE_PRESSURE)
          / (R * phase1.getTemperature());
    } else {
      // Preserve the existing non-water fusion-volume reference.
      double temp = getPureComponentLiquidDensity(tripleTemperature);
      double liqMolVol = temp > 1e-20 ? getMolarMass() / temp : getMolarMass() / refPhase.getDensity();
      temp = getPureComponentSolidDensity(tripleTemperature);
      double solMolVol = temp > 1e-20 ? getMolarMass() / temp : liqMolVol;
      pressureCorrection = (solMolVol - liqMolVol) * (phase1.getPressure() - 1.0) / (R * phase1.getTemperature());
    }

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
   * Return the pure solid fugacity coefficient and its temperature derivatives at the state of the solid phase.
   *
   * <p>
   * All caloric properties of the solid follow from this one function, so the heat balance and the freezing or
   * sublimation line always belong to the same model:
   * </p>
   * <ul>
   * <li>residual Gibbs energy: R T ln(phi)</li>
   * <li>residual enthalpy (Gibbs-Helmholtz): -R T^2 dln(phi)/dT</li>
   * <li>residual heat capacity: the temperature derivative of the residual enthalpy</li>
   * </ul>
   *
   * <p>
   * The coefficient is the one of the pure liquid multiplied by the fusion terms. The residual enthalpy is therefore
   * the residual enthalpy of the liquid minus the heat of fusion, and contains the heat of vaporization. The
   * derivatives are central differences, which also cover the wax models and the sublimation-pressure reference. The
   * published fugacity coefficient and the state of the phases are restored before return.
   * </p>
   *
   * @param solidPhase solid phase that holds this component
   * @return ln(phi), dln(phi)/dT in 1/K and d2ln(phi)/dT2 in 1/K2
   * @throws IllegalStateException if the reference fluid is not configured or a coefficient is not finite and positive
   */
  public double[] getLogFugacityTemperatureDerivatives(PhaseInterface solidPhase) {
    if (refPhase == null) {
      throw new IllegalStateException("Solid reference fluid phase is not configured for " + componentName);
    }
    double temperature = solidPhase.getTemperature();
    double step = CALORIC_TEMPERATURE_STEP * temperature;
    double center = temperature;
    if (useSolidVaporPressure) {
      // The sublimation correlation ends at the triple point, so the stencil must stay below it.
      center = Math.min(temperature, getTriplePointTemperature() - step);
    }
    double publishedCoefficient = fugacityCoefficient;
    double publishedTemperatureDerivative = dfugdt;
    double publishedPressureDerivative = dfugdp;
    double publishedSolidFugacity = SolidFug;
    try {
      double lower = solidLogFugacityCoefficient(solidPhase, center - step);
      double upper = solidLogFugacityCoefficient(solidPhase, center + step);
      double middle = solidLogFugacityCoefficient(solidPhase, center);
      // Evaluate the requested temperature last to leave the reference phase in the state of the solid.
      double value = center == temperature ? middle : solidLogFugacityCoefficient(solidPhase, temperature);
      double second = (upper - 2.0 * middle + lower) / (step * step);
      double first = (upper - lower) / (2.0 * step) + second * (temperature - center);
      return new double[] {value, first, second};
    } finally {
      solidPhase.setTemperature(temperature);
      fugacityCoefficient = publishedCoefficient;
      dfugdt = publishedTemperatureDerivative;
      dfugdp = publishedPressureDerivative;
      SolidFug = publishedSolidFugacity;
    }
  }

  /**
   * Evaluate the logarithm of the selected solid fugacity coefficient at a trial temperature.
   *
   * @param solidPhase solid phase that holds this component; its temperature is changed
   * @param trialTemperature temperature in K
   * @return natural logarithm of the fugacity coefficient
   * @throws IllegalStateException if the coefficient is not finite and positive
   */
  private double solidLogFugacityCoefficient(PhaseInterface solidPhase, double trialTemperature) {
    solidPhase.setTemperature(trialTemperature);
    double coefficient = useSolidVaporPressure
        ? solidVaporPressureCoefficient(trialTemperature, solidPhase.getPressure())
        : fugcoef2(solidPhase);
    if (!Double.isFinite(coefficient) || coefficient <= 0.0) {
      throw new IllegalStateException(
          "Invalid solid fugacity coefficient for " + componentName + " at " + trialTemperature + " K");
    }
    return Math.log(coefficient);
  }

  /**
   * Check whether the component database has a usable solid density at a temperature.
   *
   * <p>
   * Several database rows have no solid density, or placeholder coefficients that give for example 100 kg/m3. The
   * tabulated value is used only when it is between 0.8 and 2.2 times the normal liquid density.
   * </p>
   *
   * @param temperature temperature in K
   * @return true if the tabulated solid density can be used, false if {@link #getSolidDensity(double)} is an estimate
   */
  public boolean hasSolidDensityData(double temperature) {
    double tabulated = getPureComponentSolidDensity(temperature);
    if (!Double.isFinite(tabulated) || tabulated <= 0.0) {
      return false;
    }
    double liquid = getNormalLiquidDensity() * 1000.0;
    // Some light components have no normal liquid density to compare with.
    return !(liquid > 0.0) || tabulated > MINIMUM_SOLID_LIQUID_DENSITY_RATIO * liquid
        && tabulated < MAXIMUM_SOLID_LIQUID_DENSITY_RATIO * liquid;
  }

  /**
   * Return the density of the pure solid.
   *
   * <p>
   * Without usable solid data the normal liquid density is returned as an estimate. It is typically 5 to 20 % too low,
   * because most substances contract when they freeze. {@link #hasSolidDensityData(double)} tells which one is used.
   * </p>
   *
   * @param temperature temperature in K
   * @return density in kg/m3, or NaN when neither a solid nor a liquid density is available
   */
  public double getSolidDensity(double temperature) {
    if (hasSolidDensityData(temperature)) {
      return getPureComponentSolidDensity(temperature);
    }
    double liquid = getNormalLiquidDensity() * 1000.0;
    if (REPORTED_DENSITY_ESTIMATES.add(componentName)) {
      logger.warn("No valid solid density for {}; the liquid density {} kg/m3 is used as an estimate", componentName,
          liquid);
    }
    return liquid > 0.0 && Double.isFinite(liquid) ? liquid : Double.NaN;
  }

  /**
   * Return the molar volume of the pure solid at the melting point.
   *
   * @return molar volume in m3/mol, or NaN without density data
   */
  public double getMolarVolumeSolid() {
    return getMolarMass() / getSolidDensity(getMeltingPointTemperature());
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

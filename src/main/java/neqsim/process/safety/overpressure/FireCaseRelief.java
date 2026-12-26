package neqsim.process.safety.overpressure;

import java.util.ArrayList;
import java.util.List;
import neqsim.process.util.fire.ReliefValveSizing;
import neqsim.thermo.system.SystemInterface;

/**
 * Calculates the vapour relief load from an external pool-fire exposure per TR3001 section 4.7.8 (SR-26504) and API STD
 * 521 section 4.4.13 using the API 521 Table 4 wetted-surface heat-input correlation.
 *
 * <p>
 * The fire heat absorption is obtained from {@link ReliefValveSizing#calculateAPI521FireHeatInput(double, boolean,
 * boolean)} as Q = C1 &times; F &times; A<sub>ws</sub><sup>0.82</sup>, where C1 is 21000 BTU/hr&middot;ft<sup>2</sup>
 * with adequate drainage and prompt firefighting and 34500 BTU/hr&middot;ft<sup>2</sup> without. The relief rate is the
 * vapour generation rate Q / h<sub>vap</sub>, where h<sub>vap</sub> is the latent heat of vaporization at the relieving
 * pressure.
 * </p>
 *
 * <p>
 * A latent heat that the user gives is always used. Otherwise it comes from the supplied fluid, which is heated at the
 * relieving pressure until it boils. If the fluid has liquid at the given relieving temperature, the temperature and
 * the vapour properties are those of the vapour that boils off. In a mixture the light components boil off first, so
 * the latent heat and the vapour change during the fire. If the fluid does not boil at the relieving pressure, a low
 * value for pressures near the critical point is used, which gives a high relief rate. Without a fluid the default is
 * 350 kJ/kg.
 * </p>
 *
 * <p>
 * The wetted area may be supplied directly or computed from the vessel diameter and wetted (liquid) height for the
 * shell. API 521 limits the credited wetted area to the portion below an elevation of about 7.6 m (25 ft) above the
 * fire source; that elevation cut-off is the responsibility of the caller when supplying geometry.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class FireCaseRelief {
  /** Default latent heat in J/kg without a fluid, for a light hydrocarbon. */
  private static final double DEFAULT_LATENT_HEAT_J_PER_KG = 350000.0;
  /**
   * Latent heat in J/kg (50 Btu/lb) that API 521 mentions as an approximation near the critical point. It is used when
   * the fluid gives no latent heat, because a low value gives a high and therefore safe relief rate.
   */
  private static final double NEAR_CRITICAL_LATENT_HEAT_J_PER_KG = 115000.0;

  /** Scenario name. */
  private String name = "Pool fire";
  /** Supplied fire-exposed wetted area in square metres. */
  private double wettedAreaM2 = Double.NaN;
  /** Vessel shell diameter in metres. */
  private double vesselDiameterM = Double.NaN;
  /** Wetted shell height in metres. */
  private double wettedHeightM = Double.NaN;
  /** Whether adequate drainage is credited. */
  private boolean hasDrainage;
  /** Whether prompt firefighting is credited. */
  private boolean hasFireFighting;
  /** Latent heat of vaporization in J/kg. */
  private double latentHeatJPerKg = Double.NaN;
  /** Relieving pressure in bara. */
  private double reliefPressureBara = Double.NaN;
  /** Relieving temperature in kelvin. */
  private double reliefTemperatureK = Double.NaN;
  /** Fluid used to evaluate relieving properties, when supplied. */
  private SystemInterface fluid = null;

  /** Creates an external fire relief calculator. */
  public FireCaseRelief() {
  }

  /**
   * Sets the scenario name.
   *
   * @param name the scenario name
   * @return this calculator for chaining
   */
  public FireCaseRelief setName(String name) {
    this.name = name;
    return this;
  }

  /**
   * Sets the fire-exposed wetted surface area directly.
   *
   * @param wettedAreaM2 the wetted area in m^2; must be positive
   * @return this calculator for chaining
   */
  public FireCaseRelief setWettedAreaM2(double wettedAreaM2) {
    this.wettedAreaM2 = wettedAreaM2;
    return this;
  }

  /**
   * Sets the vessel shell diameter used to derive the wetted area from geometry.
   *
   * @param vesselDiameterM the vessel inside diameter in m; must be positive
   * @return this calculator for chaining
   */
  public FireCaseRelief setVesselDiameterM(double vesselDiameterM) {
    this.vesselDiameterM = vesselDiameterM;
    return this;
  }

  /**
   * Sets the liquid-wetted height of the shell used to derive the wetted area from geometry.
   *
   * @param wettedHeightM the wetted shell height in m; must be positive
   * @return this calculator for chaining
   */
  public FireCaseRelief setWettedHeightM(double wettedHeightM) {
    this.wettedHeightM = wettedHeightM;
    return this;
  }

  /**
   * Sets whether adequate drainage and firefighting exist (API 521 21000 vs 34500 BTU/hr&middot;ft^2 basis).
   *
   * @param hasDrainage true if adequate drainage exists
   * @return this calculator for chaining
   */
  public FireCaseRelief setHasDrainage(boolean hasDrainage) {
    this.hasDrainage = hasDrainage;
    return this;
  }

  /**
   * Sets whether firefighting facilities are credited.
   *
   * @param hasFireFighting true if prompt firefighting is credited
   * @return this calculator for chaining
   */
  public FireCaseRelief setHasFireFighting(boolean hasFireFighting) {
    this.hasFireFighting = hasFireFighting;
    return this;
  }

  /**
   * Sets the latent heat of vaporization at the relieving pressure used to convert heat input to vapour rate.
   *
   * @param latentHeatJPerKg the latent heat in J/kg; must be positive
   * @return this calculator for chaining
   */
  public FireCaseRelief setLatentHeatJPerKg(double latentHeatJPerKg) {
    this.latentHeatJPerKg = latentHeatJPerKg;
    return this;
  }

  /**
   * Sets the relieving pressure at which the vapour properties are evaluated.
   *
   * @param reliefPressureBara the relieving pressure in bara; must be positive
   * @return this calculator for chaining
   */
  public FireCaseRelief setReliefPressureBara(double reliefPressureBara) {
    this.reliefPressureBara = reliefPressureBara;
    return this;
  }

  /**
   * Sets the relieving temperature in degrees Celsius.
   *
   * @param reliefTemperatureC the relieving temperature in degrees Celsius
   * @return this calculator for chaining
   */
  public FireCaseRelief setReliefTemperatureC(double reliefTemperatureC) {
    this.reliefTemperatureK = reliefTemperatureC + 273.15;
    return this;
  }

  /**
   * Sets the fluid used to evaluate the relieving vapour properties.
   *
   * @param fluid the NeqSim fluid; not null
   * @return this calculator for chaining
   */
  public FireCaseRelief setFluid(SystemInterface fluid) {
    this.fluid = fluid;
    return this;
  }

  /**
   * Calculates the fire-case vapour relief scenario.
   *
   * @return the {@link ReliefScenario} with the relief rate equal to the fire vapour-generation rate
   */
  public ReliefScenario calculate() {
    List<String> warnings = new ArrayList<String>();
    double area = wettedAreaM2;
    if (Double.isNaN(area) || area <= 0.0) {
      if (!Double.isNaN(vesselDiameterM) && vesselDiameterM > 0.0 && !Double.isNaN(wettedHeightM)
          && wettedHeightM > 0.0) {
        area = Math.PI * vesselDiameterM * wettedHeightM;
        warnings.add("Wetted area derived from shell geometry (pi*D*h) = " + String.format("%.2f", area) + " m2");
      } else {
        warnings.add("Wetted area not set; fire relief rate is zero");
        area = 0.0;
      }
    }

    double heatInputW = area > 0.0 ? ReliefValveSizing.calculateAPI521FireHeatInput(area, hasDrainage, hasFireFighting)
        : 0.0;

    ReliefFluidState givenState = null;
    ReliefPhaseProperties.BoilingState boiling = null;
    if (fluid != null) {
      double pres = !Double.isNaN(reliefPressureBara) ? reliefPressureBara : fluid.getPressure("bara");
      double temp = !Double.isNaN(reliefTemperatureK) ? reliefTemperatureK : fluid.getTemperature();
      givenState = ReliefFluidState.evaluate(fluid, pres, temp, warnings);
      boiling = ReliefPhaseProperties.boiling(fluid, pres, temp);
    }
    double latent = selectLatentHeat(boiling, warnings);

    double reliefRate = heatInputW / latent;

    ReliefScenario.Builder builder = new ReliefScenario.Builder(name, ReliefCause.FIRE).phase(ReliefPhase.VAPOUR)
        .reliefRateKgPerS(reliefRate).latentHeatJPerKg(latent)
        .addAssumption("Fire heat input per API 521 Table 4 (" + (hasDrainage && hasFireFighting ? "21000" : "34500")
            + " BTU/hr/ft^2 basis); relief rate = Q/latent heat");

    if (givenState != null && givenState.phase != ReliefPhase.VAPOUR && boiling != null) {
      boiling.vapour.applyTo(builder);
      builder.latentHeatJPerKg(latent);
      warnings.add(String.format("Vapour properties are those of the first vapour from the boiling fluid, at %.1f C",
          boiling.vapour.temperatureK - 273.15));
    } else if (givenState != null) {
      builder.reliefTemperatureK(givenState.temperatureK).molarMassKgPerMol(givenState.molarMassKgPerMol)
          .compressibility(givenState.compressibility).specificHeatRatio(givenState.specificHeatRatio)
          .densityKgPerM3(givenState.densityKgPerM3);
      if (givenState.phase != ReliefPhase.VAPOUR) {
        // Liquid properties would give a much too small valve. Without Z the study reports missing data instead.
        builder.compressibility(Double.NaN);
        warnings.add("WARNING: the fluid is a liquid that does not boil at the relieving pressure, so the relieving "
            + "vapour is not known and the valve cannot be sized from this scenario");
      }
    } else {
      warnings.add("No fluid supplied; relieving-vapour properties default to light-hydrocarbon values");
      if (!Double.isNaN(reliefTemperatureK)) {
        builder.reliefTemperatureK(reliefTemperatureK);
      }
    }

    builder.assumptions(warnings);
    return builder.build();
  }

  /**
   * Selects the latent heat: the value from the user, the value from the boiling fluid, or a default with a warning.
   *
   * @param boiling boiling fluid at the relieving pressure, or null when it is not found
   * @param warnings list that receives the source of the value
   * @return latent heat in J/kg, always positive
   */
  private double selectLatentHeat(ReliefPhaseProperties.BoilingState boiling, List<String> warnings) {
    if (Double.isFinite(latentHeatJPerKg) && latentHeatJPerKg > 0.0) {
      return latentHeatJPerKg;
    }
    if (boiling != null) {
      warnings.add(String.format("Latent heat %.0f kJ/kg from the boiling fluid at the relieving pressure",
          boiling.latentHeatJPerKg / 1000.0));
      if (boiling.latentHeatJPerKg < NEAR_CRITICAL_LATENT_HEAT_J_PER_KG) {
        warnings.add("WARNING: the relieving pressure is close to the critical pressure; use a dynamic calculation");
      }
      return boiling.latentHeatJPerKg;
    }
    if (fluid != null) {
      warnings.add("WARNING: no boiling liquid found from the fluid at the relieving pressure; using 115 kJ/kg, which "
          + "gives a high relief rate. Set the latent heat, or give the fluid with the vessel liquid");
      return NEAR_CRITICAL_LATENT_HEAT_J_PER_KG;
    }
    warnings.add("Latent heat not set; using default 350 kJ/kg for light hydrocarbon");
    return DEFAULT_LATENT_HEAT_J_PER_KG;
  }
}

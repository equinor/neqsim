package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentSpanWagnerEos;
import neqsim.thermo.util.spanwagner.NeqSimSpanWagner;

/**
 * Phase implementation using the Span-Wagner reference equation for CO2.
 *
 * @author esol
 */
public class PhaseSpanWagnerEos extends PhaseEos {
  private static final long serialVersionUID = 1000;

  private double enthalpy; // J/mol
  private double entropy; // J/molK
  private double gibbsEnergy; // J/mol
  private double cp; // J/molK
  private double cv; // J/molK
  private double internalEnergy; // J/mol
  private double soundSpeed; // m/s
  private double molarDensity; // mol/m3
  private double jouleThomson; // K/Pa
  private double pressureDerivativeTemperature; // Pa/K at constant molar density
  private double pressureDerivativeDensity; // Pa/(mol/m3) at constant temperature

  // Caching state for performance optimization
  private transient double cachedTemperature = Double.NaN;
  private transient double cachedPressure = Double.NaN;
  private transient PhaseType cachedEffectiveType;
  private transient PhaseType cachedPublishedType;
  private transient double cachedZ = Double.NaN;
  private transient double cachedFugacityCoefficient = Double.NaN;
  private transient boolean propertiesCalculated = false;

  /**
   * Constructor for PhaseSpanWagnerEos.
   */
  public PhaseSpanWagnerEos() {
    thermoPropertyModelName = "Span-Wagner";
  }

  /** {@inheritDoc} */
  @Override
  public PhaseSpanWagnerEos clone() {
    return (PhaseSpanWagnerEos) super.clone();
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, molesInPhase, compNumber);
    componentArray[compNumber] = new ComponentSpanWagnerEos(name, moles, molesInPhase, compNumber);
  }

  /**
   * {@inheritDoc}
   *
   * @throws UnsupportedOperationException if fixed-density evaluation is requested
   */
  @Override
  public void setConstantPhaseVolume(boolean constantPhaseVolume) {
    if (constantPhaseVolume) {
      throw new UnsupportedOperationException("Span-Wagner EOS does not support fixed-volume phase initialization");
    }
    super.setConstantPhaseVolume(false);
  }

  /** {@inheritDoc} */
  @Override
  public void init(double totalNumberOfMoles, int numberOfComponents, int initType, PhaseType pt, double beta) {
    // Also reject old serialized phases that were marked constant-volume before this guard existed.
    if (isConstantPhaseVolume()) {
      throw new UnsupportedOperationException("Span-Wagner EOS does not support fixed-volume phase initialization");
    }
    super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);
    if (initType >= 1) {
      // Determine correct phase type before calling Span-Wagner
      // CO2 critical point: Tc = 304.1282 K, Pc = 7.3773 MPa = 73.773 bar
      PhaseType effectiveType = pt;
      boolean inVaporLiquidRange = temperature >= 216.592 && temperature < 304.1282;
      if (temperature < 304.1282) {
        // Compare in the same units as SystemSpanWagnerEos.tryDirectBubblePoint. At the ancillary
        // pressure both roots are needed, including on subsequent property initializations.
        double saturationBara = NeqSimSpanWagner.getSaturationPressure(temperature) / 1.0e5;
        if (pressure > saturationBara) {
          effectiveType = PhaseType.LIQUID;
        } else if (pressure < saturationBara || !inVaporLiquidRange || pt != PhaseType.LIQUID) {
          effectiveType = PhaseType.GAS;
        }
      }

      // PhaseEos.init updates its own Z and component state before this method runs. On a cache
      // hit, restore the coherent Span-Wagner values rather than publishing a mixed state.
      if (propertiesCalculated && !hasStateChanged(effectiveType)) {
        restoreCachedState();
        return;
      }

      double[] props = NeqSimSpanWagner.getProperties(temperature, pressure * 1e5, effectiveType);
      molarDensity = props[0];
      Z = props[1];
      enthalpy = props[2];
      entropy = props[3];
      cp = props[4];
      cv = props[5];
      internalEnergy = props[6];
      gibbsEnergy = props[7];
      soundSpeed = props[8];
      getComponent(0).setFugacityCoefficient(props[9]);
      jouleThomson = props[10];
      double[] pressureDerivatives = NeqSimSpanWagner.getPressureDerivatives(temperature, molarDensity);
      pressureDerivativeTemperature = pressureDerivatives[0];
      pressureDerivativeDensity = pressureDerivatives[1];
      // Retain the density-based label outside the vapor-liquid range.
      if (inVaporLiquidRange) {
        // Saturated vapor can exceed half the critical density near Tc.
        setType(effectiveType);
      } else if (molarDensity > 10624.9 * 0.5) {
        setType(PhaseType.LIQUID);
      } else {
        setType(PhaseType.GAS);
      }

      // Cache current state after successful calculation
      cacheCurrentState(effectiveType);
      restoreCachedState();
    }
  }

  /**
   * Check if any reference-EOS state input has changed since last calculation.
   *
   * @param effectiveType phase selection used for the density solve
   * @return true if state has changed, false if unchanged
   */
  private boolean hasStateChanged(PhaseType effectiveType) {
    // Check temperature
    if (temperature != cachedTemperature) {
      return true;
    }
    // Check pressure
    if (pressure != cachedPressure) {
      return true;
    }
    return effectiveType != cachedEffectiveType;
  }

  /**
   * Cache the current thermodynamic state for change detection.
   *
   * @param effectiveType phase selection used for the density solve
   */
  private void cacheCurrentState(PhaseType effectiveType) {
    cachedTemperature = temperature;
    cachedPressure = pressure;
    cachedEffectiveType = effectiveType;
    cachedPublishedType = getType();
    cachedZ = Z;
    cachedFugacityCoefficient = getComponent(0).getFugacityCoefficient();
    propertiesCalculated = true;
  }

  /** Restore values overwritten by the generic EOS initializer on an unchanged-state cache hit. */
  private void restoreCachedState() {
    // NeqSim's internal volume unit is 1e-5 m3. The generic initializer used the previous
    // density, so publish this volume on cache misses as well as cache hits.
    setMolarVolume(1e5 / molarDensity);
    Z = cachedZ;
    getComponent(0).setFugacityCoefficient(cachedFugacityCoefficient);
    setType(cachedPublishedType);
  }

  /**
   * Invalidate the cached state, forcing recalculation on next init.
   */
  public void invalidateCache() {
    propertiesCalculated = false;
    cachedTemperature = Double.NaN;
    cachedPressure = Double.NaN;
    cachedEffectiveType = null;
    cachedPublishedType = null;
    cachedZ = Double.NaN;
    cachedFugacityCoefficient = Double.NaN;
  }

  /** {@inheritDoc} */
  @Override
  public double getGibbsEnergy() {
    return gibbsEnergy * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getZ() {
    return Z;
  }

  /** {@inheritDoc} */
  @Override
  public double getEnthalpy() {
    return enthalpy * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropy() {
    return entropy * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getInternalEnergy() {
    return internalEnergy * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getCp() {
    return cp * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getCv() {
    return cv * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getSoundSpeed() {
    return soundSpeed;
  }

  /** {@inheritDoc} */
  @Override
  public double getJouleThomsonCoefficient() {
    return jouleThomson * 1e5;
  }

  /**
   * Pressure derivative at constant volume and mole count, from the reference EOS.
   *
   * @return pressure derivative in bar/K
   */
  @Override
  public double getdPdTVn() {
    return pressureDerivativeTemperature / 1e5;
  }

  /**
   * Pressure derivative at constant temperature and mole count, from the reference EOS.
   *
   * @return pressure derivative in bar per internal volume unit (1e-5 m3)
   */
  @Override
  public double getdPdVTn() {
    return -pressureDerivativeDensity * molarDensity * molarDensity / (numberOfMolesInPhase * 1e10);
  }

  /** {@inheritDoc} */
  @Override
  public double getDensity() {
    return molarDensity * getMolarMass();
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns the density calculated directly from Span-Wagner equation of state.
   * </p>
   */
  @Override
  public double getDensity(String unit) {
    double refDensity = molarDensity * getMolarMass(); // density in kg/m3
    double conversionFactor = 1.0;
    switch (unit) {
    case "kg/m3":
      conversionFactor = 1.0;
      break;
    case "mol/m3":
      conversionFactor = 1.0 / getMolarMass();
      break;
    case "lb/ft3":
      conversionFactor = 0.0624279606;
      break;
    default:
      throw new RuntimeException("unit not supported " + unit);
    }
    return refDensity * conversionFactor;
  }

  @Override
  public double molarVolume(double pressure, double temperature, double A, double B, PhaseType pt) {
    return 1.0 / molarDensity * 1e5;
  }
}

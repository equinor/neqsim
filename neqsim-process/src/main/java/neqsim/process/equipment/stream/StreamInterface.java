/*
 * StreamInterface.java
 *
 * Created on 21. august 2001, 22:49
 */

package neqsim.process.equipment.stream;

import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.standards.gasquality.Standard_ISO6976;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.tracer.AqueousTracerState;

/**
 * StreamInterface interface.
 *
 * @author esol
 * @version $Id: $Id
 */
public interface StreamInterface extends ProcessEquipmentInterface {
  /**
   * Supplies a passive aqueous tracer with the conventional kg/hr stream API.
   *
   * @param name tracer identity, independent of EOS species
   * @param kgPerHour nonnegative finite tracer mass flow in kg/hr
   */
  default void setAqueousTracer(String name, double kgPerHour) {
    setAqueousTracer(name, kgPerHour, "kg/hr", "EXPLICIT_STREAM_INPUT:" + getName());
  }

  /**
   * Replaces one tracer's amount and original provenance without modifying EOS composition.
   *
   * @param name nonblank tracer identity
   * @param value nonnegative finite mass flow
   * @param unit kg/s, kg/sec, kg/h, kg/hr, g/s, g/hr, mg/s, mg/hr or lb/hr
   * @param source nonblank measurement or explicit project-assumption reference
   */
  default void setAqueousTracer(String name, double value, String unit, String source) {
    double mass = AqueousTracerReport.toKgPerSecond(value, unit);
    SystemInterface fluid = getFluid();
    if (fluid == null || (mass > 0.0 && fluid.getTotalNumberOfMoles() <= 0.0)) {
      throw new IllegalStateException("A positive tracer requires a nonempty native carrier fluid");
    }
    fluid.setAqueousTracerState(fluid.getAqueousTracerState().with(name, mass, source));
  }

  /**
   * Reads one passive tracer mass flow, returning zero for an absent identity.
   *
   * @param name tracer identity
   * @param unit supported mass-flow unit
   * @return tracer mass flow in the requested unit
   */
  default double getAqueousTracer(String name, String unit) {
    return AqueousTracerReport.fromKgPerSecond(getFluid().getAqueousTracerState().getMassKg(name), unit);
  }

  /**
   * Removes a tracer identity explicitly; zeroing its amount would instead retain its provenance.
   *
   * @param name tracer identity
   */
  default void removeAqueousTracer(String name) {
    getFluid().setAqueousTracerState(getFluid().getAqueousTracerState().without(name));
  }

  /** Removes all passive tracer identities from this native stream material. */
  default void clearAqueousTracers() {
    getFluid().setAqueousTracerState(AqueousTracerState.empty());
  }

  /**
   * Recharacterizes the carrier using a cloned replacement while retaining this stream's tracers.
   *
   * <p>
   * Ordinary setFluid/setThermoSystem adopts the replacement's complete tracer state, including an empty state. This
   * explicitly named operation instead preserves extensive tracer amounts; it does not scale them to the replacement
   * flow or mutate the supplied replacement object.
   * </p>
   *
   * @param replacement replacement EOS carrier fluid, cloned before tracer assignment
   */
  default void replaceFluidPreservingAqueousTracers(SystemInterface replacement) {
    if (replacement == null) {
      throw new IllegalArgumentException("Replacement fluid is required");
    }
    SystemInterface copy = replacement.clone();
    AqueousTracerState retained = getFluid().getAqueousTracerState();
    if (retained.hasPositiveMass() && copy.getTotalNumberOfMoles() <= 0.0) {
      throw new IllegalArgumentException("A positive tracer requires a nonempty replacement carrier");
    }
    copy.setAqueousTracerState(retained);
    setFluid(copy);
  }

  /**
   * Returns concentrations on explicitly named carrier mass bases without assumed PTB conditions.
   *
   * @return immutable aqueous tracer report
   */
  default AqueousTracerReport getAqueousTracerReport() {
    return AqueousTracerReport.capture(this);
  }

  /**
   * Captures concentrations including PTB on an explicitly flashed reference-liquid basis.
   *
   * @param referenceTemperatureK reference temperature in K
   * @param referencePressurePa reference pressure in Pa
   * @return immutable report with reference conditions and denominator labels
   */
  default AqueousTracerReport getAqueousTracerReport(double referenceTemperatureK, double referencePressurePa) {
    return AqueousTracerReport.capture(this, referenceTemperatureK, referencePressurePa);
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem();

  /**
   * setThermoSystem.
   *
   * @param thermoSystem a {@link neqsim.thermo.system.SystemInterface} object
   */
  public void setThermoSystem(SystemInterface thermoSystem);

  /**
   * setFlowRate.
   *
   * @param flowrate a double
   * @param unit a {@link java.lang.String} object
   */
  public void setFlowRate(double flowrate, String unit);

  /** {@inheritDoc} */
  @Override
  public double getPressure();

  /** {@inheritDoc} */
  @Override
  public double getPressure(String unit);

  /**
   * runTPflash.
   */
  public void runTPflash();

  /** {@inheritDoc} */
  @Override
  public double getTemperature(String unit);

  /** {@inheritDoc} */
  @Override
  public double getTemperature();

  /** {@inheritDoc} */
  @Override
  public void setName(String name);

  /**
   * Calculate and return cricondentherm.
   *
   * @param unit a {@link java.lang.String} object
   * @return Calculated cricondentherm in specified unit
   */
  public double CCT(String unit);

  /**
   * Calculate and return cricondenbar.
   *
   * @param unit a {@link java.lang.String} object
   * @return Calculated cricondenbar in specified unit
   */
  public double CCB(String unit);

  /**
   * On ordinary streams Sm3/day is an ideal-gas equivalent, including for liquid feeds. For density-based stock-tank
   * rates see {@link #getStandardLiquidFlowRate(String, String)}. Liquid well boundaries have their own phase-specific
   * convention described by {@link Stream#liquidWellBoundary(String, String)}.
   *
   * @param unit Supported units are kg/sec, kg/min, kg/hr, kg/day, m3/sec, Am3/sec, m3/min, Am3/min, m3/hr, Am3/hr,
   * m3/day, Am3/day, idSm3/sec, idSm3/min, idSm3/hr, idSm3/day, Sm3/sec, Sm3/min, Sm3/hr, Sm3/day, MSm3/day, MSm3/hr,
   * mole/sec, mol/sec, mole/min, mol/min, mole/hr, mol/hr, kmole/sec, kmol/sec, kmole/min, kmol/min, kmole/hr, kmol/hr,
   * kmole/day, kmol/day, lbmole/hr, lbmol/hr, lb/hr, barrel/day, bbl/day, gallons/min
   * @return flow rate in specified unit
   */
  public default double getFlowRate(String unit) {
    return this.getFluid().getFlowRate(unit);
  }

  /**
   * Flash a copy of the entire stream at 15 °C and 1.01325 bara, the reference conditions used by
   * {@link Stream#liquidWellBoundary(String, String)}. Sum the selected liquid mass rates divided by their physical
   * densities. The fluid's phase settings are retained. Enable multiphase checking for free water alongside oil. This
   * is a single equilibrium stage, not a multistage stabilization train.
   *
   * @param phase "oil" for all non-aqueous liquids or "aqueous" for free water
   * @param unit Sm3/sec, Sm3/min, Sm3/hr or Sm3/day
   * @return reference liquid volume per requested interval, zero if the phase is absent
   * @throws IllegalArgumentException for unsupported phases or units
   */
  default double getStandardLiquidFlowRate(String phase, String unit) {
    if (!"oil".equals(phase) && !"aqueous".equals(phase)) {
      throw new IllegalArgumentException("Expected oil or aqueous");
    }
    double seconds = Stream.liquidInterval(unit);
    if (seconds == 0.0) {
      throw new IllegalArgumentException("Expected Sm3/sec, Sm3/min, Sm3/hr or Sm3/day");
    }
    return ReferenceLiquidFlow.volumeRate(getFluid(), 288.15, 101325.0, "aqueous".equals(phase)) * seconds;
  }

  /**
   * Calculates the True Vapor Pressure (TVP) of the stream.
   *
   * @param referenceTemperature a double
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double TVP(double referenceTemperature, String unit);

  /**
   * Calculates EOS bubble-point TVP for the supplied composition at the specified temperature.
   *
   * <p>
   * No water removal or external water-saturation correction is performed. A declared water-contact approximation on an
   * audited dry model adds the full independent water saturation pressure at this same temperature. TVP at 30 degrees
   * Celsius is not interchangeable with VPCR4 or correlated RVPE at 37.8 degrees Celsius. See the
   * <a href="https://equinor.github.io/neqsim/standards/astm_d6377_rvp.html">water-basis guide</a>.
   *
   * @param referenceTemperature reference temperature within the fluid model's validity range
   * @param unit temperature unit, for example "C" or "K"
   * @param returnUnit pressure unit; use an absolute unit such as "bara" or "kPa" for reporting
   * @return bubble-point pressure in the requested unit, with free water the pressure where gas forms beside oil and
   * water; NaN when there is no bubble point
   */
  public double getTVP(double referenceTemperature, String unit, String returnUnit);

  /**
   * Calculates raw VPCR4 (vapor/liquid volume ratio 4:1), not correlated RVPE.
   *
   * <p>
   * Despite the method name, this overload defaults to "VPCR4", not "RVP_ASTM_D6377". It uses the supplied composition
   * without independent water-saturation addition. It is a model value, not a laboratory result.
   *
   * @param referenceTemperature reference temperature, normally 37.8 degrees Celsius
   * @param unit temperature unit, for example "C" or "K"
   * @param returnUnit pressure unit; use an absolute unit such as "bara" or "kPa" for reporting
   * @return raw VPCR4 in the requested unit, NaN when it is not found
   * @see #getRVP(double, String, String, String)
   */
  public double getRVP(double referenceTemperature, String unit, String returnUnit);

  /**
   * Calculates the explicitly selected vapor-pressure result.
   *
   * <p>
   * "RVP_ASTM_D6377" returns 0.834 times VPCR4 on the supplied composition. "VPCR4_no_water" returns raw dry VPCR4, not
   * dry RVPE. "RVP_ASTM_D6377_add_water_saturated" returns 0.834 times the sum of dry VPCR4 and the IAPWS-IF97
   * pure-water saturation pressure, always at 37.8 C (the reference temperature argument is ignored for this label). Do
   * not add the full water pressure to an already correlated RVPE. See the
   * <a href="https://equinor.github.io/neqsim/standards/astm_d6377_rvp.html">water-basis guide</a>.
   *
   * @param referenceTemperature reference temperature, normally 37.8 degrees Celsius
   * @param unit temperature unit, for example "C" or "K"
   * @param returnUnit pressure unit; use an absolute unit such as "bara" or "kPa" for reporting
   * @param rvpMethod legacy method label from Standard_ASTM_D6377.RvpMethod; use its getLabel() value
   * @return selected result in the requested unit, NaN when it is not found
   * @throws IllegalArgumentException if the method label is unknown or null
   * @see neqsim.standards.oilquality.Standard_ASTM_D6377
   */
  public double getRVP(double referenceTemperature, String unit, String returnUnit, String rvpMethod);

  /**
   * setFluid.
   *
   * @param fluid a {@link neqsim.thermo.system.SystemInterface} object
   */
  public void setFluid(SystemInterface fluid);

  /**
   * getMolarRate.
   *
   * @return a double
   */
  public double getMolarRate();

  /**
   * Clone object.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface clone();

  /**
   * Clone object and set a new name.
   *
   * @param name Name of cloned object
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface clone(String name);

  /**
   * flashStream.
   */
  public void flashStream();

  /**
   * getHydrateEquilibriumTemperature.
   *
   * @return a double
   */
  public double getHydrateEquilibriumTemperature();

  /**
   * setThermoSystemFromPhase.
   *
   * @param thermoSystem a {@link neqsim.thermo.system.SystemInterface} object
   * @param phaseTypeName a {@link java.lang.String} object
   */
  public void setThermoSystemFromPhase(SystemInterface thermoSystem, String phaseTypeName);

  /**
   * setEmptyThermoSystem.
   *
   * @param thermoSystem a {@link neqsim.thermo.system.SystemInterface} object
   */
  public void setEmptyThermoSystem(SystemInterface thermoSystem);

  /**
   * setPressure.
   *
   * @param pressure a double
   * @param unit a {@link java.lang.String} object
   */
  public void setPressure(double pressure, String unit);

  /**
   * setTemperature.
   *
   * @param temperature a double
   * @param unit a {@link java.lang.String} object
   */
  public void setTemperature(double temperature, String unit);

  /**
   * GCV.
   *
   * @return a double
   */
  public double GCV();

  /**
   * Gross calorific value of the stream using real-gas ISO 6976:1995.
   *
   * @param unit J, kJ, MJ or kWh per m3, Sm3 (15 C), Nm3 (0 C), kg or mol, for example MJ/Sm3. Legacy volume, mass and
   * molar select J/m3, J/kg and J/mol respectively.
   * @param refTVolume metering reference temperature in degrees Celsius
   * @param refTCombustion combustion reference temperature in degrees Celsius
   * @return gross calorific value in the requested unit
   * @throws IllegalArgumentException for unsupported units or incompatible reference conditions
   */
  public double getGCV(String unit, double refTVolume, double refTCombustion);

  /**
   * Superior Wobbe index using real-gas ISO 6976:1995.
   *
   * @param unit output unit as for {@link #getGCV(String, double, double)}. Use a volume basis for gas
   * interchangeability.
   * @param refTVolume metering reference temperature in degrees Celsius
   * @param refTCombustion combustion reference temperature in degrees Celsius
   * @return superior Wobbe index in the requested unit
   * @throws IllegalArgumentException for unsupported units or incompatible reference conditions
   */
  public double getWI(String unit, double refTVolume, double refTCombustion);

  /**
   * Create a real-gas ISO 6976:1995 calculation on a copy of the fluid.
   *
   * @param unit calculation basis (volume, mass or molar)
   * @param refTVolume metering reference temperature in degrees Celsius
   * @param refTCombustion combustion reference temperature in degrees Celsius
   * @return a Standard_ISO6976
   */
  public Standard_ISO6976 getISO6976(String unit, double refTVolume, double refTCombustion);

  /**
   * Return the ISO 6976:1995 inferior calorific value on the legacy volume basis. The real-gas volume reference is 0 C
   * at reference pressure; combustion is at 15.55 C. This is not a 15 C standard-volume value. For energy rates use a
   * molar calorific value from {@link #getISO6976(String, double, double)} multiplied by molar flow.
   *
   * @return inferior calorific value in J/m3 at 0 C
   */
  public double LCV();

  /**
   * Calculates the onset of hydrocarbon condensation on cooling at the specified pressure.
   *
   * @param temperatureUnit the unit of the temperature to be used (e.g., "C" for Celsius, "K" for Kelvin)
   * @param refpressure the reference pressure at which the dew point is to be calculated
   * @param refPressureUnit the unit of the reference pressure (e.g., "bar", "Pa")
   * @return the hydrocarbon dew point temperature in the specified temperature unit
   * @throws IllegalStateException if a cooling boundary cannot be verified
   * @throws IllegalArgumentException for an invalid pressure or unit
   */
  public double getHydrocarbonDewPoint(String temperatureUnit, double refpressure, String refPressureUnit);
}

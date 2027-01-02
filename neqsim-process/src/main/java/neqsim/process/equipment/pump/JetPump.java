package neqsim.process.equipment.pump;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Hydraulic jet pump (eductor) artificial-lift model.
 *
 * <p>
 * A jet pump has no moving downhole parts: a high-pressure power fluid is accelerated through a nozzle, entrains the
 * produced (suction) fluid in a throat, and the combined stream recovers pressure in a diffuser. This class implements
 * the classic dimensionless performance relationship (Cunningham / Gosline-O'Brien) used by PROSPER and Pipesim to size
 * jet pumps.
 * </p>
 *
 * <p>
 * With area ratio R = A_nozzle / A_throat and operating flow ratio M = q_suction / q_nozzle, the dimensionless head
 * ratio H = (p_d - p_s) / (p_n - p_d) follows
 * </p>
 *
 * <p>
 * H = [2R + (1-2R)(RM/(1-R))&sup2; - (1+K_td)R&sup2;(1+M)&sup2;] / [(1+K_n) - 2R - (1-2R)(RM/(1-R))&sup2; +
 * (1+K_td)R&sup2;(1+M)&sup2;]
 * </p>
 *
 * <p>
 * from which the discharge pressure p_d = (p_s + H&middot;p_n) / (1 + H) and the pump efficiency &eta; = M&middot;H are
 * obtained. With a connected power-fluid stream the actual inlet volumetric rates determine M, and the outlet is an
 * adiabatic mixture of both feeds at the calculated discharge pressure. Without it, the historic pressure-booster
 * screening model is retained: the outlet contains only suction fluid, and the nozzle-flow estimate is not added to the
 * mass balance. Use the explicit two-stream mode for steady-state material and energy accounting.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 * @see Pump
 */
public class JetPump extends Pump {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(JetPump.class);

  /** Nozzle-to-throat area ratio. */
  private double areaRatio = 0.25; // R = A_nozzle / A_throat
  /** Power-fluid pressure in bara. */
  private double powerFluidPressure = 200.0; // bara
  /** Nozzle flow area in m2. */
  private double nozzleArea = 1.0e-4; // m2
  /** Nozzle discharge coefficient used in the flow calculation. */
  private double nozzleDischargeCoeff = 0.97;
  /** Nozzle loss coefficient used in the head-ratio correlation. */
  private double nozzleLossCoeff = 0.03; // K_n
  /** Combined throat and diffuser loss coefficient. */
  private double throatDiffuserLossCoeff = 0.20; // K_td
  /** Suction-to-nozzle volumetric flow ratio. */
  private double operatingFlowRatio = 1.0; // M = q_suction / q_nozzle
  /** Power-fluid density in kg/m3. */
  private double powerFluidDensity = 1000.0; // kg/m3
  /** Optional explicit power-fluid feed for the steady-state two-stream model. */
  private StreamInterface powerFluidStream;

  // Operating state
  /** Most recently calculated dimensionless head ratio. */
  private double headRatio = 0.0;
  /** Most recently calculated discharge pressure in bara. */
  private double dischargePressure = 0.0;
  /** Most recently calculated jet-pump efficiency as a fraction. */
  private double efficiency = 0.0;
  /** Most recently calculated suction volumetric flow in m3/s. */
  private double producedRate = 0.0; // m3/s
  /** Most recent nozzle volumetric flow estimate in m3/s. */
  private double nozzleFlow = 0.0;
  /** Most recent nozzle mass flow estimate in kg/s. */
  private double nozzleMassFlow = 0.0;

  /**
   * Constructor for JetPump.
   *
   * @param name name of jet pump
   */
  public JetPump(String name) {
    super(name);
  }

  /**
   * Constructor for JetPump.
   *
   * @param name name of jet pump
   * @param inletStream suction (produced fluid) inlet stream
   */
  public JetPump(String name, StreamInterface inletStream) {
    super(name, inletStream);
  }

  /**
   * Sets the nozzle-to-throat area ratio R.
   *
   * @param areaRatio area ratio (0 &lt; R &lt; 1)
   */
  public void setAreaRatio(double areaRatio) {
    this.areaRatio = areaRatio;
  }

  /**
   * Sets the power-fluid (nozzle) pressure.
   *
   * @param powerFluidPressureBara power-fluid pressure in bara
   */
  public void setPowerFluidPressure(double powerFluidPressureBara) {
    this.powerFluidPressure = powerFluidPressureBara;
  }

  /**
   * Sets the nozzle flow area.
   *
   * @param nozzleAreaM2 nozzle area in m2
   */
  public void setNozzleArea(double nozzleAreaM2) {
    this.nozzleArea = nozzleAreaM2;
  }

  /**
   * Sets the operating flow ratio M = q_suction / q_nozzle.
   *
   * @param operatingFlowRatio dimensionless flow ratio
   */
  public void setOperatingFlowRatio(double operatingFlowRatio) {
    this.operatingFlowRatio = operatingFlowRatio;
  }

  /**
   * Sets the power-fluid density used for nozzle flow.
   *
   * @param densityKgPerM3 power-fluid density in kg/m3
   */
  public void setPowerFluidDensity(double densityKgPerM3) {
    this.powerFluidDensity = densityKgPerM3;
  }

  /**
   * Connects the explicit power-fluid stream, or clears it to restore the pressure-booster screening mode. The
   * specified stream flow, pressure, temperature and composition are used without imposing a nozzle rate. Both feeds
   * must have positive flow, a common thermodynamic model and consistent mixing rules.
   *
   * @param stream power-fluid feed, or null for legacy screening
   */
  public void setPowerFluidStream(StreamInterface stream) {
    if (stream != null && stream == getInletStream()) {
      throw new IllegalArgumentException("Jet pump suction and power-fluid feeds must be separate streams");
    }
    powerFluidStream = stream;
  }

  /**
   * Returns the connected power-fluid feed.
   *
   * @return stream, or null for the legacy pressure-booster mode
   */
  public StreamInterface getPowerFluidStream() {
    return powerFluidStream;
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getInletStreams() {
    return powerFluidStream == null || getInletStream() == null ? super.getInletStreams()
        : List.of(getInletStream(), powerFluidStream);
  }

  /** {@inheritDoc} */
  @Override
  public double getMassBalance(String unit) {
    return super.getMassBalance(unit) - (powerFluidStream == null ? 0.0 : powerFluidStream.getFlowRate(unit));
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropyProduction(String unit) {
    return super.getEntropyProduction(unit)
        - (powerFluidStream == null ? 0.0 : powerFluidStream.getThermoSystem().getEntropy(unit));
  }

  /** {@inheritDoc} */
  @Override
  public boolean needRecalculation() {
    // The inherited pump cache only tracks the suction feed; never reuse a two-feed result on that basis.
    return powerFluidStream != null || super.needRecalculation();
  }

  /**
   * Returns the most recent Bernoulli nozzle-flow estimate, not a commanded flow of the connected stream.
   *
   * @return volumetric rate in actual m3/s
   */
  public double getNozzleFlow() {
    return nozzleFlow;
  }

  /**
   * Returns the estimated nozzle mass flow, including for pressure-booster screening without a motive stream.
   *
   * @return estimated mass flow in kg/s
   */
  public double getEstimatedPowerFluidMassFlow() {
    return nozzleMassFlow;
  }

  /**
   * Computes the dimensionless head ratio at a given flow ratio.
   *
   * @param m operating flow ratio M = q_suction / q_nozzle
   * @return head ratio H = (p_d - p_s) / (p_n - p_d)
   */
  public double headRatioAt(double m) {
    double r = areaRatio;
    double term = (r * m) / (1.0 - r);
    double termSq = term * term;
    double tail = (1.0 + throatDiffuserLossCoeff) * r * r * (1.0 + m) * (1.0 + m);
    double numerator = 2.0 * r + (1.0 - 2.0 * r) * termSq - tail;
    double denominator = (1.0 + nozzleLossCoeff) - 2.0 * r - (1.0 - 2.0 * r) * termSq + tail;
    if (Math.abs(denominator) < 1.0e-12) {
      return 0.0;
    }
    return numerator / denominator;
  }

  /**
   * Returns the most recent head ratio.
   *
   * @return head ratio
   */
  public double getHeadRatio() {
    return headRatio;
  }

  /**
   * Returns the most recent discharge pressure.
   *
   * @return discharge pressure in bara
   */
  public double getDischargePressure() {
    return dischargePressure;
  }

  /**
   * Returns the most recent jet-pump efficiency.
   *
   * @return efficiency (fraction)
   */
  public double getEfficiency() {
    return efficiency;
  }

  /**
   * Returns the most recent produced (suction) volumetric rate.
   *
   * @param unit "m3/sec" or "m3/day"
   * @return produced rate in the requested unit
   */
  public double getProducedRate(String unit) {
    if ("m3/day".equals(unit)) {
      return producedRate * 86400.0;
    }
    return producedRate;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Computes jet-pump performance from the current configuration. With a connected motive stream, both inlet flows and
   * their total enthalpy are conserved. Otherwise only the historic single-feed pressure boost is calculated.
   * </p>
   */
  @Override
  public void run(UUID id) {
    if (powerFluidStream != null) {
      runWithPowerFluid(id);
      return;
    }
    double suctionPressure = getInletStream().getPressure("bara");
    headRatio = headRatioAt(operatingFlowRatio);
    if (headRatio < 0.0) {
      headRatio = 0.0;
    }
    dischargePressure = (suctionPressure + headRatio * powerFluidPressure) / (1.0 + headRatio);
    if (dischargePressure < suctionPressure) {
      dischargePressure = suctionPressure;
    }
    efficiency = operatingFlowRatio * headRatio;
    // Nozzle (power-fluid) flow from Bernoulli through the nozzle pressure drop.
    double dpNozzle = Math.max(0.0, (powerFluidPressure - suctionPressure) * 1.0e5);
    nozzleFlow = nozzleDischargeCoeff * nozzleArea * Math.sqrt(2.0 * dpNozzle / powerFluidDensity);
    nozzleMassFlow = powerFluidDensity * nozzleFlow;
    producedRate = operatingFlowRatio * nozzleFlow;
    setOutletPressure(dischargePressure, "bara");
    super.run(id);
  }

  /**
   * Calculates a two-feed steady-state jet pump with a supplied motive flow. No shaft work or heat is added: pressure
   * recovery is powered by the motive stream. The nozzle estimate is diagnostic, not a flow constraint.
   *
   * @param id calculation identifier
   */
  private void runWithPowerFluid(UUID id) {
    StreamInterface suction = getInletStream();
    if (suction == null || suction == powerFluidStream || isSetEnergyStream() || powerSet
        || getPumpChart().isUsePumpChart()) {
      throw new IllegalArgumentException(
          "Two-feed jet pump requires separate inlet streams and no shaft-power or pump chart specification");
    }
    SystemInterface suctionFluid = suction.getThermoSystem();
    SystemInterface motiveFluid = powerFluidStream.getThermoSystem();
    if (suctionFluid == null || motiveFluid == null || suctionFluid.getClass() != motiveFluid.getClass()
        || !Objects.equals(suctionFluid.getMixingRuleName(), motiveFluid.getMixingRuleName())) {
      throw new IllegalArgumentException("Jet pump inlets must use the same thermodynamic model and mixing rule");
    }
    suctionFluid.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    motiveFluid.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    double suctionVolume = suction.getFlowRate("m3/sec");
    double motiveVolume = powerFluidStream.getFlowRate("m3/sec");
    double suctionPressure = suction.getPressure("bara");
    double motivePressure = powerFluidStream.getPressure("bara");
    double motiveDensity = motiveFluid.getDensity("kg/m3");
    if (!Double.isFinite(suctionVolume) || suctionVolume <= 0.0 || !Double.isFinite(motiveVolume) || motiveVolume <= 0.0
        || !Double.isFinite(suctionPressure) || suctionPressure <= 0.0 || !Double.isFinite(motivePressure)
        || motivePressure <= suctionPressure || !Double.isFinite(motiveDensity) || motiveDensity <= 0.0
        || !Double.isFinite(areaRatio) || areaRatio <= 0.0 || areaRatio >= 1.0 || !Double.isFinite(nozzleArea)
        || nozzleArea <= 0.0) {
      throw new IllegalArgumentException("Jet pump requires positive inlet flows and a motive pressure above suction");
    }
    double ratio = suctionVolume / motiveVolume;
    double calculatedHead = headRatioAt(ratio);
    if (!Double.isFinite(calculatedHead) || calculatedHead <= 0.0 || ratio * calculatedHead > 1.0) {
      throw new IllegalArgumentException("Jet pump has no positive head at the supplied inlet flow ratio");
    }
    double calculatedPressure = (suctionPressure + calculatedHead * motivePressure) / (1.0 + calculatedHead);
    Mixer mixer = new Mixer(getName() + " motive mixing");
    mixer.addStream(suction);
    mixer.addStream(powerFluidStream);
    mixer.setOutletPressure(calculatedPressure);
    mixer.run(id);
    SystemInterface mixed = mixer.getOutletStream().getThermoSystem();
    double inletMass = suction.getFlowRate("kg/hr") + powerFluidStream.getFlowRate("kg/hr");
    double massError = mixed.getFlowRate("kg/hr") - inletMass;
    if (!Double.isFinite(massError) || Math.abs(massError) > 1.0e-8 * inletMass) {
      throw new IllegalStateException("Jet pump mixing mass balance did not close");
    }
    // Mixer may fall back to a TP flash after a failed PH flash. Do not publish that result as an adiabatic jet pump.
    suctionFluid.init(2);
    motiveFluid.init(2);
    mixed.init(2);
    double suctionEnthalpy = suctionFluid.getEnthalpy();
    double motiveEnthalpy = motiveFluid.getEnthalpy();
    double enthalpyError = mixed.getEnthalpy() - suctionEnthalpy - motiveEnthalpy;
    double enthalpyScale = Math.max(1.0, Math.abs(suctionEnthalpy) + Math.abs(motiveEnthalpy));
    if (!Double.isFinite(enthalpyError) || Math.abs(enthalpyError) > 1.0e-6 * enthalpyScale) {
      throw new IllegalStateException("Jet pump adiabatic mixing enthalpy balance did not close");
    }
    headRatio = calculatedHead;
    dischargePressure = calculatedPressure;
    efficiency = ratio * calculatedHead;
    producedRate = suctionVolume;
    nozzleFlow = nozzleDischargeCoeff * nozzleArea
        * Math.sqrt(2.0 * (motivePressure - suctionPressure) * 1.0e5 / motiveDensity);
    nozzleMassFlow = nozzleFlow * motiveDensity;
    thermoSystem = mixed;
    dH = 0.0;
    getEnergyPort("shaftPower").setDuty(0.0);
    outStream.setThermoSystem(thermoSystem);
    outStream.setCalculationIdentifier(id);
    setCalculationIdentifier(id);
    isActive(true);
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    if (powerFluidStream != null && !getCalculateSteadyState()) {
      throw new UnsupportedOperationException("Two-feed jet pump has only steady-state algebraic qualification");
    }
    super.runTransient(dt, id);
  }
}

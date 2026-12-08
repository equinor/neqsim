/*
 * GasScrubberSimple.java
 *
 * Created on 12. mars 2001, 19:48
 */

package neqsim.process.equipment.separator;

import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.separator.GasScrubberMechanicalDesign;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * GasScrubberSimple class.
 *
 * <p>
 * A simplified gas scrubber model that is a vertical separator designed primarily for removing liquid droplets from gas
 * streams. Unlike standard separators, the key performance metric is the K-value (Souders-Brown factor) rather than
 * liquid retention time.
 * </p>
 *
 * <h2>Capacity Utilization Setup</h2>
 *
 * <p>
 * To get meaningful capacity utilization from {@link #getCapacityUtilization()}, set:
 * </p>
 * <ol>
 * <li>{@link #setInternalDiameter(double)} — scrubber inner diameter [m]</li>
 * <li>{@link #setDesignGasLoadFactor(double)} — design K-factor [m/s], typically 0.04–0.10 for vertical scrubbers</li>
 * </ol>
 *
 * <p>
 * The orientation is automatically set to "vertical" and the design liquid level fraction defaults to 0.1 (10%). For
 * dry gas (no liquid phase), a default liquid density of 1000 kg/m³ is used.
 * </p>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class GasScrubberSimple extends Separator {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(GasScrubberSimple.class);

  /** Gas-phase thermodynamic system. */
  SystemInterface gasSystem;
  /** Water-phase thermodynamic system. */
  SystemInterface waterSystem;
  /** Liquid-phase thermodynamic system. */
  SystemInterface liquidSystem;
  /** Cloned thermodynamic system. */
  SystemInterface thermoSystemCloned;

  /** Scrubber inlet stream. */
  StreamInterface inletStream;
  /** Gas outlet stream. */
  StreamInterface gasOutStream;
  /** Liquid outlet stream. */
  StreamInterface liquidOutStream;

  /**
   * Constructor for GasScrubberSimple.
   *
   * @param name name of scrubber
   */
  public GasScrubberSimple(String name) {
    super(name);
    this.setOrientation("vertical");
    this.setDesignLiquidLevelFraction(0.1);
    // Use only K-value constraint for gas scrubbers
    useGasScrubberConstraints();
  }

  /**
   * Constructor for GasScrubberSimple.
   *
   * @param name a {@link java.lang.String} object
   * @param inletStream a {@link neqsim.process.equipment.stream.Stream} object
   */
  public GasScrubberSimple(String name, StreamInterface inletStream) {
    super(name, inletStream);
    this.setOrientation("vertical");
    this.setDesignLiquidLevelFraction(0.1);
    // Use only K-value constraint for gas scrubbers
    useGasScrubberConstraints();
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    // Preserve existing geometry when re-initializing
    double prevDiameter = getInternalDiameter();
    double prevLength = getSeparatorLength();
    separatorMechanicalDesign = new GasScrubberMechanicalDesign(this);
    if (prevDiameter > 0) {
      separatorMechanicalDesign.setInnerDiameter(prevDiameter);
    }
    if (prevLength > 0) {
      separatorMechanicalDesign.setTantanLength(prevLength);
    }
  }

  /** {@inheritDoc} */
  @Override
  public GasScrubberMechanicalDesign getMechanicalDesign() {
    // Deserialized or otherwise externally-constructed instances can end up with a
    // separatorMechanicalDesign field typed as the base SeparatorMechanicalDesign
    // (e.g. XStream restores the field using the type recorded at save time, which
    // may predate a conversion to GasScrubberSimple). Re-initialize rather than
    // throwing a ClassCastException; initMechanicalDesign() preserves the current
    // diameter and length (read from this equipment, not from the stale design
    // object).
    if (!(separatorMechanicalDesign instanceof GasScrubberMechanicalDesign)) {
      initMechanicalDesign();
    }
    return (GasScrubberMechanicalDesign) separatorMechanicalDesign;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Setter for the field <code>inletStream</code>.
   * </p>
   */
  @Override
  public void setInletStream(StreamInterface inletStream) {
    this.inletStream = inletStream;

    thermoSystem = inletStream.getThermoSystem().clone();
    gasSystem = thermoSystem.phaseToSystem(0);
    gasOutStream = new Stream("gasOutStream", gasSystem);

    thermoSystem = inletStream.getThermoSystem().clone();
    liquidSystem = thermoSystem.phaseToSystem(1);
    liquidOutStream = new Stream("liquidOutStream", liquidSystem);
  }

  /** {@inheritDoc} */
  @Override
  public StreamInterface getLiquidOutStream() {
    return liquidOutStream;
  }

  /** {@inheritDoc} */
  @Override
  public StreamInterface getGasOutStream() {
    return gasOutStream;
  }

  /** {@inheritDoc} */
  @Override
  public StreamInterface getGas() {
    return getGasOutStream();
  }

  /** {@inheritDoc} */
  @Override
  public StreamInterface getLiquid() {
    return getLiquidOutStream();
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    thermoSystem = inletStream.getThermoSystem().clone();
    ThermodynamicOperations thermoOps = new ThermodynamicOperations(thermoSystem);
    thermoOps.TPflashForModel();
    if (separatorSection.size() > 0) {
      calcLiquidCarryoverFraction();
      thermoSystem.addLiquidToGas(getLiquidCarryoverFraction());
    }
    gasSystem = thermoSystem.phaseToSystem(0);
    gasSystem.setNumberOfPhases(1);
    gasSystem.initProperties();
    gasOutStream.setThermoSystem(gasSystem);

    thermoSystem = inletStream.getThermoSystem().clone();
    if (separatorSection.size() > 0) {
      thermoSystem.addGasToLiquid(getGasCarryunderFraction());
      liquidSystem = thermoSystem.phaseToSystem(1);
    }
    liquidSystem.setNumberOfPhases(1);
    liquidSystem.initProperties();
    liquidOutStream.setThermoSystem(liquidSystem);
    setCalculationIdentifier(id);
  }

  /**
   * calcLiquidCarryoverFraction.
   *
   * @return a double
   */
  public double calcLiquidCarryoverFraction() {
    double ktotal = 1.0;

    for (int i = 0; i < separatorSection.size(); i++) {
      ktotal *= (1.0 - separatorSection.get(i).getEfficiency());
    }
    logger.debug("Ktot {}", (1.0 - ktotal));
    double area = getInternalDiameter() * getInternalDiameter() / 4.0 * 3.14;
    double gasVel = thermoSystem.getTotalNumberOfMoles() * thermoSystem.getMolarVolume() / 1e5 / area;
    setLiquidCarryoverFraction(ktotal);
    return gasVel;
  }
}

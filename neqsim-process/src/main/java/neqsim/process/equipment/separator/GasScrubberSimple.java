/*
 * GasScrubberSimple.java
 *
 * Created on 12. mars 2001, 19:48
 */

package neqsim.process.equipment.separator;

import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.separator.GasScrubberMechanicalDesign;
import neqsim.thermo.system.SystemInterface;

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
    super.setInletStream(inletStream);
    this.inletStream = inletStream;
    gasOutStream = super.gasOutStream;
    liquidOutStream = super.liquidOutStream;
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
    restoreScrubberPorts(inletStream, gasOutStream, liquidOutStream);
    super.run(id);
    if (separatorSection.isEmpty() || !isActive() || !thermoSystem2.hasPhaseType("gas")
        || !(thermoSystem2.hasPhaseType("oil") || thermoSystem2.hasPhaseType("aqueous"))) {
      return;
    }
    calcLiquidCarryoverFraction();
    SystemInterface split = thermoSystem2.clone();
    int gas = split.getPhaseNumberOfPhase("gas");
    int oil = split.hasPhaseType("oil") ? split.getPhaseNumberOfPhase("oil") : -1;
    int water = split.hasPhaseType("aqueous") ? split.getPhaseNumberOfPhase("aqueous") : -1;
    int receiver = oil >= 0 ? oil : water;
    for (int i = 0; i < split.getNumberOfComponents(); i++) {
      double underflow = getGasCarryunderFraction() * split.getPhase(gas).getComponent(i).getNumberOfMolesInPhase();
      for (int phase = 0; phase < split.getNumberOfPhases(); phase++) {
        if (phase == oil || phase == water) {
          double transfer = getLiquidCarryoverFraction()
              * split.getPhase(phase).getComponent(i).getNumberOfMolesInPhase();
          if (phase == receiver) {
            transfer -= underflow;
          }
          split.addComponent(i, -transfer, phase);
          split.addComponent(i, transfer, gas);
        }
      }
    }
    split.initBeta();
    split.init_x_y();
    gasOutStream.setThermoSystemFromPhase(split, "gas");
    liquidOutStream.setThermoSystemFromPhase(split, "liquid");
    gasOutStream.getFluid().init(2);
    liquidOutStream.getFluid().init(2);
    invalidateRunCache();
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

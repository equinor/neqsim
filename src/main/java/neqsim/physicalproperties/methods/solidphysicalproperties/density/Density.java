/*
 * Density.java
 *
 * Created on 24. januar 2001, 19:49
 */

package neqsim.physicalproperties.methods.solidphysicalproperties.density;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.methods.methodinterface.DensityInterface;
import neqsim.physicalproperties.methods.solidphysicalproperties.SolidPhysicalPropertyMethod;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.phase.PhaseHydrate;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.PhaseWax;

/**
 * Density class for solids.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class Density extends SolidPhysicalPropertyMethod implements DensityInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Density.class);

  /**
   * Constructor for Density.
   *
   * @param liquidPhase a {@link neqsim.physicalproperties.system.PhysicalProperties} object
   */
  public Density(PhysicalProperties liquidPhase) {
    super(liquidPhase);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public Density clone() {
    Density properties = null;

    try {
      properties = (Density) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of Density", ex);
    }

    return properties;
  }

  /** {@inheritDoc} */
  @Override
  public double calcDensity() {
    PhaseType phaseType = solidPhase.getPhase().getType();

    // These phases have their own volume models. Applying a fluid translation again can make wax volume negative.
    if (phaseType == PhaseType.ASPHALTENE || solidPhase.getPhase() instanceof PhaseHydrate
        || solidPhase.getPhase() instanceof PhaseWax) {
      return solidPhase.getPhase().getDensity();
    }

    // For other solid phases, use the EOS-based calculation.
    double tempVar = 0.0;
    if (solidPhase.getPhase().useVolumeCorrection()) {
      for (int i = 0; i < solidPhase.getPhase().getNumberOfComponents(); i++) {
        tempVar += solidPhase.getPhase().getComponent(i).getx()
            * (solidPhase.getPhase().getComponent(i).getVolumeCorrection()
                + solidPhase.getPhase().getComponent(i).getVolumeCorrectionT()
                    * (solidPhase.getPhase().getTemperature() - 288.15));
      }
    }
    return 1.0 / (solidPhase.getPhase().getMolarVolume() - tempVar) * solidPhase.getPhase().getMolarMass() * 1e5;
  }
}

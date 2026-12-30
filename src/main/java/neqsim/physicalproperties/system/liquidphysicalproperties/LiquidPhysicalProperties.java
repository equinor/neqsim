/*
 * LiquidPhysicalProperties.java
 *
 * Created on 29. oktober 2000, 16:17
 */

package neqsim.physicalproperties.system.liquidphysicalproperties;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity.CO2ConductivityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity.HydrogenConductivityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity.PFCTConductivityMethodMod86;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity.WaterConductivityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.CO2DefaultViscosityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.CO2ViscosityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.HydrogenDefaultViscosityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.PFCTViscosityMethodHeavyOil;
import neqsim.physicalproperties.methods.liquidphysicalproperties.density.Density;
import neqsim.physicalproperties.methods.liquidphysicalproperties.diffusivity.SiddiqiLucasMethod;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseSpanWagnerEos;

/**
 * LiquidPhysicalProperties class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class LiquidPhysicalProperties extends PhysicalProperties {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(LiquidPhysicalProperties.class);

  /**
   * Constructor for LiquidPhysicalProperties.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param binaryDiffusionCoefficientMethod a int
   * @param multicomponentDiffusionMethod a int
   */
  public LiquidPhysicalProperties(PhaseInterface phase, int binaryDiffusionCoefficientMethod,
      int multicomponentDiffusionMethod) {
    super(phase, binaryDiffusionCoefficientMethod, multicomponentDiffusionMethod);
    if (phase instanceof PhaseSpanWagnerEos) {
      conductivityCalc = new CO2ConductivityMethod(this);
      viscosityCalc = new CO2ViscosityMethod(this);
    } else if (phase.getNumberOfComponents() == 1 && "hydrogen".equalsIgnoreCase(phase.getComponent(0).getName())) {
      conductivityCalc = new HydrogenConductivityMethod(this);
      viscosityCalc = new HydrogenDefaultViscosityMethod(this);
    } else if (CO2ViscosityMethod.isPureCarbonDioxide(phase)) {
      conductivityCalc = new PFCTConductivityMethodMod86(this);
      viscosityCalc = new CO2DefaultViscosityMethod(this);
    } else if (phase.getNumberOfComponents() == 1 && "water".equalsIgnoreCase(phase.getComponent(0).getName())) {
      conductivityCalc = new WaterConductivityMethod(this);
      viscosityCalc = new PFCTViscosityMethodHeavyOil(this);
    } else {
      // conductivityCalc = new Conductivity(this);
      conductivityCalc = new PFCTConductivityMethodMod86(this);
      // viscosityCalc = new Viscosity(this);
      // viscosityCalc = new FrictionTheoryViscosityMethod(this);
      // viscosityCalc = new PFCTViscosityMethodMod86(this);
      // viscosityCalc = new LBCViscosityMethod(this);
      viscosityCalc = new PFCTViscosityMethodHeavyOil(this);
    }
    diffusivityCalc = new SiddiqiLucasMethod(this);
    densityCalc = new Density(this);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public LiquidPhysicalProperties clone() {
    LiquidPhysicalProperties properties = null;

    try {
      properties = (LiquidPhysicalProperties) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of LiquidPhysicalProperties", ex);
    }
    return properties;
  }
}

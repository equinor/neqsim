/*
 * GasPhysicalProperties.java
 *
 * Created on 29. oktober 2000, 16:18
 */

package neqsim.physicalproperties.system.gasphysicalproperties;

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
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseSpanWagnerEos;

/**
 * GasPhysicalProperties class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class GasPhysicalProperties extends PhysicalProperties {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(GasPhysicalProperties.class);

  /**
   * Constructor for GasPhysicalProperties.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param binaryDiffusionCoefficientMethod a int
   * @param multicomponentDiffusionMethod a int
   */
  public GasPhysicalProperties(PhaseInterface phase, int binaryDiffusionCoefficientMethod,
      int multicomponentDiffusionMethod) {
    super(phase, binaryDiffusionCoefficientMethod, multicomponentDiffusionMethod);
    if (phase instanceof PhaseSpanWagnerEos) {
      conductivityCalc = new CO2ConductivityMethod(this);
      viscosityCalc = new CO2ViscosityMethod(this);
    } else if (MethanolGasTransport.isPureMethanol(phase)) {
      conductivityCalc = new MethanolGasTransport.Conductivity(this);
      viscosityCalc = new MethanolGasTransport.Viscosity(this);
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
      // conductivityCalc = new ChungConductivityMethod(this);
      conductivityCalc = new PFCTConductivityMethodMod86(this);
      // viscosityCalc = new ChungViscosityMethod(this);
      // viscosityCalc = new FrictionTheoryViscosityMethod(this);
      // viscosityCalc = new PFCTViscosityMethodMod86(this);
      viscosityCalc = new PFCTViscosityMethodHeavyOil(this);
    }

    // viscosityCalc = new LBCViscosityMethod(this);
    diffusivityCalc = new neqsim.physicalproperties.methods.gasphysicalproperties.diffusivity.Diffusivity(this);
    // diffusivityCalc = new WilkeLeeDiffusivity(this);
    densityCalc = new neqsim.physicalproperties.methods.gasphysicalproperties.density.Density(this);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public GasPhysicalProperties clone() {
    GasPhysicalProperties properties = null;

    try {
      properties = (GasPhysicalProperties) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of GasPhysicalProperties", ex);
    }
    return properties;
  }
}

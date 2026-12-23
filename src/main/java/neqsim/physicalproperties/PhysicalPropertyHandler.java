package neqsim.physicalproperties;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.BnsLbcViscosityMethod;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.physicalproperties.system.PhysicalPropertyModel;
import neqsim.physicalproperties.system.commonphasephysicalproperties.DefaultPhysicalProperties;
import neqsim.physicalproperties.system.gasphysicalproperties.GasPhysicalProperties;
import neqsim.physicalproperties.system.liquidphysicalproperties.AminePhysicalProperties;
import neqsim.physicalproperties.system.liquidphysicalproperties.CO2waterPhysicalProperties;
import neqsim.physicalproperties.system.liquidphysicalproperties.GlycolPhysicalProperties;
import neqsim.physicalproperties.system.liquidphysicalproperties.LiquidPhysicalProperties;
import neqsim.physicalproperties.system.liquidphysicalproperties.SaltWaterPhysicalProperties;
import neqsim.physicalproperties.system.liquidphysicalproperties.WaterPhysicalProperties;
import neqsim.physicalproperties.system.solidphysicalproperties.SolidPhysicalProperties;
import neqsim.thermo.phase.PhaseBNS;
import neqsim.thermo.phase.PhaseGERG2008Eos;
import neqsim.thermo.phase.PhaseInterface;

/**
 * PhysicalPropertyHandler class. Containing the physical property functions for all kinds of phasetypes. WAX, HYDRATE,
 * SOLID and SOLIDCOMPLEX are all considered as solid phases.
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class PhysicalPropertyHandler implements Cloneable, java.io.Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(PhysicalPropertyHandler.class);
  /** Water mole fraction above which an unlabelled reference-equation liquid uses the aqueous properties. */
  private static final double WATER_RICH_MOLE_FRACTION = 0.5;

  private PhysicalProperties gasPhysicalProperties = null;
  private PhysicalProperties oilPhysicalProperties = null;
  private PhysicalProperties aqueousPhysicalProperties = null;
  private PhysicalProperties solidPhysicalProperties = null;
  private neqsim.physicalproperties.mixingrule.PhysicalPropertyMixingRule mixingRule = null;

  /**
   * Constructor for PhysicalPropertyHandler.
   */
  public PhysicalPropertyHandler() {
  }

  /**
   * setPhysicalProperties.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param ppm PhysicalPropertyModel enum object
   */
  public void setPhysicalProperties(PhaseInterface phase, PhysicalPropertyModel ppm) {
    switch (ppm) {
    case DEFAULT: // Default
      gasPhysicalProperties = new GasPhysicalProperties(phase, 0, 0);
      oilPhysicalProperties = new LiquidPhysicalProperties(phase, 0, 0);
      aqueousPhysicalProperties = new WaterPhysicalProperties(phase, 0, 0);
      break;
    case WATER: // Water
      gasPhysicalProperties = new GasPhysicalProperties(phase, 0, 0);
      oilPhysicalProperties = new LiquidPhysicalProperties(phase, 0, 0);
      aqueousPhysicalProperties = new WaterPhysicalProperties(phase, 0, 0);
      break;
    case SALT_WATER: // Water
      gasPhysicalProperties = new GasPhysicalProperties(phase, 0, 0);
      oilPhysicalProperties = new LiquidPhysicalProperties(phase, 0, 0);
      aqueousPhysicalProperties = new SaltWaterPhysicalProperties(phase, 0, 0);
      break;
    case GLYCOL: // Glycol
      gasPhysicalProperties = new GasPhysicalProperties(phase, 0, 0);
      oilPhysicalProperties = new LiquidPhysicalProperties(phase, 0, 0);
      aqueousPhysicalProperties = new GlycolPhysicalProperties(phase, 0, 0);
      break;
    case AMINE: // Amine
      gasPhysicalProperties = new GasPhysicalProperties(phase, 0, 0);
      oilPhysicalProperties = new LiquidPhysicalProperties(phase, 0, 0);
      aqueousPhysicalProperties = new AminePhysicalProperties(phase, 0, 0);
      break;
    case CO2WATER:
      gasPhysicalProperties = new GasPhysicalProperties(phase, 0, 0);
      oilPhysicalProperties = new LiquidPhysicalProperties(phase, 0, 0);
      aqueousPhysicalProperties = new CO2waterPhysicalProperties(phase, 0, 0);
      break;
    case BASIC:
      gasPhysicalProperties = new DefaultPhysicalProperties(phase, 0, 0);
      oilPhysicalProperties = new DefaultPhysicalProperties(phase, 0, 0);
      aqueousPhysicalProperties = new DefaultPhysicalProperties(phase, 0, 0);
      break;
    default:
      logger.error("error selecting physical properties model.\n Continue using default model...");
      setPhysicalProperties(phase, PhysicalPropertyModel.DEFAULT);
      break;
    }
    if (phase instanceof PhaseBNS && ppm != PhysicalPropertyModel.BASIC) {
      gasPhysicalProperties.viscosityCalc = new BnsLbcViscosityMethod(gasPhysicalProperties);
      oilPhysicalProperties.viscosityCalc = new BnsLbcViscosityMethod(oilPhysicalProperties);
    }
    solidPhysicalProperties = new SolidPhysicalProperties(phase);
    mixingRule = new neqsim.physicalproperties.mixingrule.PhysicalPropertyMixingRule();
    mixingRule.initMixingRules(phase);
    gasPhysicalProperties.setMixingRule(mixingRule);
    oilPhysicalProperties.setMixingRule(mixingRule);
    aqueousPhysicalProperties.setMixingRule(mixingRule);
  }

  /**
   * Test whether a phase with the general liquid label is a water-rich liquid from a multi-fluid reference equation.
   *
   * <p>
   * Cubic and CPA phases relabel a solved liquid as oil or aqueous. GERG-2008 and EOS-CG phases keep the label
   * {@code LIQUID} for every liquid, so the composition has to select the property family. Other models use
   * {@code LIQUID} only as a temporary label before the phase is solved. They are left out, because a viscosity model
   * that a user selects at that stage is meant for the oil phase.
   * </p>
   *
   * @param phase phase with type {@code LIQUID}
   * @return true if the phase is a GERG-2008 or EOS-CG phase with more than 50 mol% water
   */
  private static boolean isWaterRichReferenceLiquid(PhaseInterface phase) {
    return phase instanceof PhaseGERG2008Eos && phase.hasComponent("water", false)
        && phase.getComponent("water").getx() > WATER_RICH_MOLE_FRACTION;
  }

  /**
   * Get PhysicalProperties for a specific phase type.
   *
   * <p>
   * A liquid from GERG-2008 or EOS-CG has no oil or aqueous label. It uses the aqueous properties when it holds more
   * than 50 mol% water, and otherwise the oil properties.
   * </p>
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a {@link neqsim.physicalproperties.system.PhysicalProperties} object
   */
  public PhysicalProperties getPhysicalProperties(PhaseInterface phase) {
    switch (phase.getType()) {
    case GAS:
      return gasPhysicalProperties;
    case LIQUID:
      return isWaterRichReferenceLiquid(phase) ? aqueousPhysicalProperties : oilPhysicalProperties;
    case OIL:
      return oilPhysicalProperties;
    case AQUEOUS:
      return aqueousPhysicalProperties;
    case WAX:
    case HYDRATE:
    case SOLID:
    case SOLIDCOMPLEX:
    case ASPHALTENE:
      return solidPhysicalProperties;
    default:
      return gasPhysicalProperties;
    }
  }

  /**
   * Bind every configured property family to its owning phase without rebuilding selected models or parameters.
   *
   * <p>
   * Inactive families also need rebinding after a clone. Otherwise a later phase-role change can retain successive
   * source phases through their calculation methods and grow the serialized object graph on every clone.
   * </p>
   *
   * @param phase phase owning all of this handler's property families
   */
  public void setPhase(PhaseInterface phase) {
    if (gasPhysicalProperties != null) {
      gasPhysicalProperties.setPhase(phase);
    }
    if (oilPhysicalProperties != null) {
      oilPhysicalProperties.setPhase(phase);
    }
    if (aqueousPhysicalProperties != null) {
      aqueousPhysicalProperties.setPhase(phase);
    }
    if (solidPhysicalProperties != null) {
      solidPhysicalProperties.setPhase(phase);
    }
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhysicalPropertyHandler clone() {
    PhysicalPropertyHandler clonedHandler = null;

    try {
      clonedHandler = (PhysicalPropertyHandler) super.clone();
    } catch (CloneNotSupportedException ex) {
      throw new AssertionError("Clone failed for PhysicalPropertyHandler", ex);
    }
    try {
      if (gasPhysicalProperties != null) {
        clonedHandler.gasPhysicalProperties = gasPhysicalProperties.clone();
      }
      if (oilPhysicalProperties != null) {
        clonedHandler.oilPhysicalProperties = oilPhysicalProperties.clone();
      }
      if (aqueousPhysicalProperties != null) {
        clonedHandler.aqueousPhysicalProperties = aqueousPhysicalProperties.clone();
      }
      if (solidPhysicalProperties != null) {
        clonedHandler.solidPhysicalProperties = solidPhysicalProperties.clone();
      }
      if (mixingRule != null) {
        clonedHandler.mixingRule = mixingRule.clone();
      }
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
      throw new IllegalStateException("Unable to complete clone of PhysicalPropertyHandler", ex);
    }
    return clonedHandler;
  }
}

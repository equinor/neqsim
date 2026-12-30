/*
 * InterfaceProperties.java
 *
 * Created on 13. august 2001, 13:12
 */

package neqsim.physicalproperties.interfaceproperties;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.interfaceproperties.solidadsorption.AdsorptionInterface;
import neqsim.physicalproperties.interfaceproperties.solidadsorption.BETAdsorption;
import neqsim.physicalproperties.interfaceproperties.solidadsorption.FreundlichAdsorption;
import neqsim.physicalproperties.interfaceproperties.solidadsorption.IsothermType;
import neqsim.physicalproperties.interfaceproperties.solidadsorption.LangmuirAdsorption;
import neqsim.physicalproperties.interfaceproperties.solidadsorption.PotentialTheoryAdsorption;
import neqsim.physicalproperties.interfaceproperties.solidadsorption.SipsAdsorption;
import neqsim.physicalproperties.interfaceproperties.surfacetension.CDFTSurfaceTension;
import neqsim.physicalproperties.interfaceproperties.surfacetension.FirozabadiRamleyInterfaceTension;
import neqsim.physicalproperties.interfaceproperties.surfacetension.GTSurfaceTension;
import neqsim.physicalproperties.interfaceproperties.surfacetension.GTSurfaceTensionSimple;
import neqsim.physicalproperties.interfaceproperties.surfacetension.LGTSurfaceTension;
import neqsim.physicalproperties.interfaceproperties.surfacetension.ParachorSurfaceTension;
import neqsim.physicalproperties.interfaceproperties.surfacetension.SurfaceTension;
import neqsim.physicalproperties.interfaceproperties.surfacetension.SurfaceTensionInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * InterfaceProperties class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class InterfaceProperties implements InterphasePropertiesInterface, java.io.Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(InterfaceProperties.class);

  SystemInterface system;
  SurfaceTensionInterface gasLiquidSurfaceTensionCalc = null;
  SurfaceTensionInterface gasAqueousSurfaceTensionCalc = null;
  SurfaceTensionInterface liquidLiquidSurfaceTensionCalc = null;
  private AdsorptionInterface[] adsorptionCalc;
  double[] surfaceTension;
  int numberOfInterfaces = 1;
  private int interfacialTensionModel = 0;

  /**
   * Constructor for InterfaceProperties.
   */
  public InterfaceProperties() {
  }

  /**
   * Constructor for InterfaceProperties.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public InterfaceProperties(SystemInterface system) {
    numberOfInterfaces = system.getNumberOfPhases() - 1;
    this.system = system;
    // gasLiquidSurfaceTensionCalc = new ParachorSurfaceTension(system);
    // gasAqueousSurfaceTensionCalc = new ParachorSurfaceTension(system);
    // liquidLiquidSurfaceTensionCalc = new
    // FirozabadiRamleyInterfaceTension(system);
  }

  /** {@inheritDoc} */
  @Override
  public InterfaceProperties clone() {
    InterfaceProperties clonedSystem = null;
    try {
      clonedSystem = (InterfaceProperties) super.clone();
    } catch (CloneNotSupportedException ex) {
      throw new AssertionError("Clone failed for InterfaceProperties", ex);
    }
    return clonedSystem;
  }

  /** {@inheritDoc} */
  @Override
  public void init(SystemInterface system) {
    if (this.system != system) {
      gasLiquidSurfaceTensionCalc = copyModel(gasLiquidSurfaceTensionCalc, system);
      gasAqueousSurfaceTensionCalc = copyModel(gasAqueousSurfaceTensionCalc, system);
      liquidLiquidSurfaceTensionCalc = copyModel(liquidLiquidSurfaceTensionCalc, system);
    }
    this.system = system;
    init();
  }

  /**
   * Preserves a selected model's parameters while binding an independent copy to the target fluid.
   *
   * @param model selected model, or null before model initialization
   * @param target fluid whose bulk phases the copy will use
   * @return copied model, or null for an uninitialized slot
   */
  private SurfaceTensionInterface copyModel(SurfaceTensionInterface model, SystemInterface target) {
    return model == null ? null : ((SurfaceTension) model).copyForSystem(target);
  }

  /** {@inheritDoc} */
  @Override
  public void init() {
    numberOfInterfaces = system.getNumberOfPhases() - 1;
    surfaceTension = new double[numberOfInterfaces + 1];
    if (gasLiquidSurfaceTensionCalc == null || gasAqueousSurfaceTensionCalc == null
        || liquidLiquidSurfaceTensionCalc == null) {
      setInterfacialTensionModel(interfacialTensionModel);
    }
    // surfaceTensionCalc[i] = new LGTSurfaceTension(system);
    // surfaceTension[i] = surfaceTensionCalc[i].calcSurfaceTension(i, i
    // + 1);
  }

  /** {@inheritDoc} */
  @Override
  public void initAdsorption() {
    setAdsorptionCalc(new AdsorptionInterface[system.getNumberOfPhases()]);

    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      getAdsorptionCalc()[i] = new PotentialTheoryAdsorption(system);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void initAdsorption(IsothermType type) {
    setAdsorptionCalc(new AdsorptionInterface[system.getNumberOfPhases()]);

    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      getAdsorptionCalc()[i] = createAdsorptionModel(type);
    }
  }

  /**
   * Create an adsorption model instance for the given isotherm type.
   *
   * @param type the isotherm type
   * @return a new adsorption model instance
   */
  private AdsorptionInterface createAdsorptionModel(IsothermType type) {
    switch (type) {
    case LANGMUIR:
    case EXTENDED_LANGMUIR:
      return new LangmuirAdsorption(system);
    case BET:
      return new BETAdsorption(system);
    case FREUNDLICH:
      return new FreundlichAdsorption(system);
    case SIPS:
      return new SipsAdsorption(system);
    case DRA:
    default:
      return new PotentialTheoryAdsorption(system);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setSolidAdsorbentMaterial(String material) {
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      getAdsorptionCalc()[i].setSolidMaterial(material);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void calcAdsorption() {
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      getAdsorptionCalc()[i].calcAdsorption(i);
    }
  }

  /*
   * public double getSurfaceTension(int numb) { if (numb >= numberOfInterfaces) { return 0.0; } else { return
   * surfaceTension[numb]; } }
   */

  /** {@inheritDoc} */
  @Override
  public double getSurfaceTension(int numb1, int numb2) {
    if (system.getNumberOfPhases() < 2) {
      return 0.0;
    }
    if (numb1 < 0 || numb2 < 0 || numb1 >= system.getNumberOfPhases() || numb2 >= system.getNumberOfPhases()
        || numb1 == numb2) {
      throw new IllegalArgumentException("Surface tension requires two distinct active phase indices");
    }
    double tension;
    // Model selection and some implementations (e.g. density differences) require a
    // consistent direction. Phase numbers themselves can change after a flash.
    PhaseType first = system.getPhase(numb1).getType();
    PhaseType second = system.getPhase(numb2).getType();
    if ((second == PhaseType.GAS && (first == PhaseType.OIL || first == PhaseType.AQUEOUS))
        || (second == PhaseType.OIL && first == PhaseType.AQUEOUS) || (first == second && numb1 > numb2)) {
      return getSurfaceTension(numb2, numb1);
    }
    if (first == PhaseType.GAS && second == PhaseType.OIL) {
      tension = gasLiquidSurfaceTensionCalc.calcSurfaceTension(numb1, numb2);
    } else if (first == PhaseType.GAS && second == PhaseType.AQUEOUS) {
      tension = gasAqueousSurfaceTensionCalc.calcSurfaceTension(numb1, numb2);
    } else {
      tension = liquidLiquidSurfaceTensionCalc.calcSurfaceTension(numb1, numb2);
    }
    if (!Double.isFinite(tension) || tension < 0.0) {
      throw new IllegalStateException("Interfacial-tension model returned a non-finite or negative result");
    }
    return tension;
  }

  // TODO: add unit conversion implementation to interfacial tension
  /** {@inheritDoc} */
  @Override
  public double getSurfaceTension(int numb1, int numb2, String unit) {
    double val = getSurfaceTension(numb1, numb2);
    // ...conversion methods
    return val;
  }

  /** {@inheritDoc} */
  @Override
  public SurfaceTensionInterface getSurfaceTensionModel(int i) {
    if (system.getPhase(i).getType() == PhaseType.GAS) {
      return gasLiquidSurfaceTensionCalc;
    } else {
      return gasLiquidSurfaceTensionCalc;
    }
  }

  /** {@inheritDoc} */
  @Override
  public int getInterfacialTensionModel() {
    return interfacialTensionModel;
  }

  /** {@inheritDoc} */
  @Override
  public void setInterfacialTensionModel(String phase1, String phase2, String model) {
    if (gasLiquidSurfaceTensionCalc == null || gasAqueousSurfaceTensionCalc == null
        || liquidLiquidSurfaceTensionCalc == null) {
      setInterfacialTensionModel(interfacialTensionModel);
    }
    SurfaceTensionInterface surfTensModel = null;
    if ("Linear Gradient Theory".equals(model)) {
      surfTensModel = new LGTSurfaceTension(system);
    } else if ("Simple Gradient Theory".equals(model)) {
      surfTensModel = new GTSurfaceTensionSimple(system);
    } else if ("Full Gradient Theory".equals(model)) {
      surfTensModel = new GTSurfaceTension(system);
    } else if ("cDFT".equals(model) || "Classical DFT".equals(model)) {
      surfTensModel = new CDFTSurfaceTension(system);
    } else if ("Firozabadi Ramley".equals(model)) {
      surfTensModel = new FirozabadiRamleyInterfaceTension(system);
    } else if ("Parachor".equals(model) || "Weinaug-Katz".equals(model)) {
      surfTensModel = new ParachorSurfaceTension(system);
    } else {
      surfTensModel = new ParachorSurfaceTension(system);
    }

    if (phase1.equals("gas") && phase2.equals("oil")) {
      gasLiquidSurfaceTensionCalc = surfTensModel;
    } else if (phase1.equals("gas") && phase2.equals("aqueous")) {
      gasAqueousSurfaceTensionCalc = surfTensModel;
    } else if (phase1.equals("oil") && phase2.equals("aqueous")) {
      liquidLiquidSurfaceTensionCalc = surfTensModel;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setInterfacialTensionModel(int interfacialTensionModel) {
    this.interfacialTensionModel = interfacialTensionModel;
    if (interfacialTensionModel == 0) {
      gasLiquidSurfaceTensionCalc = new ParachorSurfaceTension(system);
      gasAqueousSurfaceTensionCalc = new ParachorSurfaceTension(system);
      liquidLiquidSurfaceTensionCalc = new FirozabadiRamleyInterfaceTension(system);
    } else if (interfacialTensionModel == 1) {
      gasLiquidSurfaceTensionCalc = new GTSurfaceTension(system); // Sintef method
      // liquidLiquidSurfaceTensionCalc = new GTSurfaceTension(system); //Sintef
      // method
      gasAqueousSurfaceTensionCalc = new GTSurfaceTensionSimple(system);
      // gasLiquidSurfaceTensionCalc = new GTSurfaceTensionSimple(system);
      liquidLiquidSurfaceTensionCalc = new GTSurfaceTensionSimple(system);
    } else if (interfacialTensionModel == 2) {
      gasLiquidSurfaceTensionCalc = new LGTSurfaceTension(system);
      liquidLiquidSurfaceTensionCalc = new LGTSurfaceTension(system);
      gasAqueousSurfaceTensionCalc = new LGTSurfaceTension(system);
    } else if (interfacialTensionModel == 3) {
      gasLiquidSurfaceTensionCalc = new ParachorSurfaceTension(system);
      gasAqueousSurfaceTensionCalc = new ParachorSurfaceTension(system);
      liquidLiquidSurfaceTensionCalc = new FirozabadiRamleyInterfaceTension(system);
    } else if (interfacialTensionModel == 4) {
      gasLiquidSurfaceTensionCalc = new GTSurfaceTensionSimple(system);
      liquidLiquidSurfaceTensionCalc = new LGTSurfaceTension(system);
      gasAqueousSurfaceTensionCalc = new ParachorSurfaceTension(system);
    } else if (interfacialTensionModel == 5) {
      gasLiquidSurfaceTensionCalc = new ParachorSurfaceTension(system);
      gasAqueousSurfaceTensionCalc = new ParachorSurfaceTension(system);
      liquidLiquidSurfaceTensionCalc = new FirozabadiRamleyInterfaceTension(system);
    } else {
      gasLiquidSurfaceTensionCalc = new ParachorSurfaceTension(system);
      gasAqueousSurfaceTensionCalc = new ParachorSurfaceTension(system);
      liquidLiquidSurfaceTensionCalc = new ParachorSurfaceTension(system);
    }
  }

  /** {@inheritDoc} */
  @Override
  public AdsorptionInterface[] getAdsorptionCalc() {
    return adsorptionCalc;
  }

  /** {@inheritDoc} */
  @Override
  public AdsorptionInterface getAdsorptionCalc(String phaseName) {
    return adsorptionCalc[system.getPhaseNumberOfPhase(phaseName)];
  }

  /** {@inheritDoc} */
  @Override
  public void setAdsorptionCalc(AdsorptionInterface[] adsorptionCalc) {
    this.adsorptionCalc = adsorptionCalc;
  }
}

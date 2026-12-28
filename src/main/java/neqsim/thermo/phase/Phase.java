/*
 * Phase.java
 *
 * Created on 8. april 2000, 23:38
 */

package neqsim.thermo.phase;

import static neqsim.thermo.ThermodynamicModelSettings.phaseFractionMinimumLimit;
import java.util.ArrayList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.netlib.util.doubleW;
import neqsim.physicalproperties.PhysicalPropertyHandler;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.physicalproperties.methods.liquidphysicalproperties.density.Water;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.physicalproperties.system.PhysicalPropertyModel;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.ThermodynamicModelSettings;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.mixingrule.MixingRuleTypeInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.util.exception.InvalidInputException;

/**
 * Abstract Phase class. All Phase classes shall subclass this class.
 *
 * <p>
 * From wiki: A phase is a region of a space (a thermodynamic system), in neqsim named a SystemInterface, throughout
 * which all physical properties of a material are essentially uniform. A SystemInterface can contain a single or
 * multiple PhaseInterface objects.
 *
 * See PhaseType for the types of Phases that NeqSim is aware of. See also StateOfMatter.
 *
 * In NeqSim, there are multiple Phase classes, each representing a specific set of Equations Of State. Phases have
 * corresponding Component classes and System classes to ensure same EoS is used throughout.
 * </p>
 *
 * @author Even Solbraa
 */
public abstract class Phase implements PhaseInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Phase.class);

  /** Inverse molality of pure water, 1/55.51 kg/mol. Converts coefficients that refer to the pure liquid. */
  private static final double INV_WATER_MOLALITY = 1.0 / 55.51;

  public int numberOfComponents = 0;
  public ComponentInterface[] componentArray;
  private transient String[] componentNames = null;

  public boolean calcMolarVolume = true;

  private boolean constantPhaseVolume = false;

  private PhysicalPropertyModel ppm = PhysicalPropertyModel.DEFAULT;
  public PhysicalPropertyHandler physicalPropertyHandler = null;

  protected boolean useVolumeCorrection = true;
  protected double molarVolume = 1.0;
  protected double phaseVolume = 1.0;

  public boolean chemSyst = false;
  protected double diElectricConstant = 0;
  double Z = 1;
  public String thermoPropertyModelName = null;

  /**
   * Mole fraction of this phase of system. <code>beta = numberOfMolesInPhase/numberOfMolesInSystem</code>. NB!
   * numberOfMolesInSystem is not known to the phase.
   */
  double beta = 1.0;

  /**
   * Number of moles in phase. <code>numberOfMolesInPhase = numberOfMolesInSystem*beta</code>. NB! numberOfMolesInSystem
   * is not known to the phase.
   */
  public double numberOfMolesInPhase = 0;

  private int initType = 0;

  /** Guards against recursive lazy re-initialisation from the caloric property getters. */
  private transient boolean caloricInitInProgress = false;

  /** Temperature, pressure, moles and composition checksums at the last init(2) or init(3) call. */
  private transient boolean caloricStamped = false;
  private transient double stampT;
  private transient double stampP;
  private transient double stampN;
  private transient double stampSx;
  private transient double stampSxx;

  protected MixingRuleTypeInterface mixingRuleType;

  /** Temperature of phase. */
  double temperature = 0;

  /** Pressure of phase. */
  double pressure = 0;

  /** Reference phase per component. Relevant for solids and chemicalreactions. */
  protected PhaseInterface[] refPhase = null;
  protected PhaseType pt = PhaseType.GAS;

  /**
   * Constructor for Phase.
   */
  public Phase() {
    componentArray = new ComponentInterface[ThermodynamicModelSettings.MAX_NUMBER_OF_COMPONENTS];
  }

  /** Per-thread nesting depth of thermodynamics-only clone operations. */
  private static final ThreadLocal<int[]> THERMO_ONLY_CLONE_DEPTH = new ThreadLocal<int[]>() {
    /** {@inheritDoc} */
    @Override
    protected int[] initialValue() {
      return new int[1];
    }
  };

  /**
   * Marks the start of a thermodynamics-only clone on the calling thread. Phases cloned until the matching
   * {@link #endThermoOnlyClone()} call do not copy their physical-property models.
   */
  public static void beginThermoOnlyClone() {
    THERMO_ONLY_CLONE_DEPTH.get()[0]++;
  }

  /**
   * Marks the end of a thermodynamics-only clone on the calling thread.
   */
  public static void endThermoOnlyClone() {
    int[] depth = THERMO_ONLY_CLONE_DEPTH.get();
    if (depth[0] > 0) {
      depth[0]--;
    }
  }

  /**
   * Checks whether the calling thread is currently creating a thermodynamics-only clone.
   *
   * @return true if physical-property models shall not be copied
   */
  public static boolean isThermoOnlyCloneActive() {
    return THERMO_ONLY_CLONE_DEPTH.get()[0] > 0;
  }

  /** {@inheritDoc} */
  @Override
  public Phase clone() {
    Phase clonedPhase = null;

    try {
      clonedPhase = (Phase) super.clone();
    } catch (CloneNotSupportedException ex) {
      throw new AssertionError("Clone failed for Phase", ex);
    }

    clonedPhase.componentArray = this.componentArray.clone();
    for (int i = 0; i < numberOfComponents; i++) {
      clonedPhase.componentArray[i] = this.componentArray[i].clone();
    }
    // System.out.println("cloned length: " + componentArray.length);
    if (physicalPropertyHandler != null) {
      if (isThermoOnlyCloneActive()) {
        // Internal work copies used by the flash algorithms never read transport properties. The
        // handler is recreated on demand if physical properties are requested from the copy.
        clonedPhase.physicalPropertyHandler = null;
      } else {
        clonedPhase.physicalPropertyHandler = this.physicalPropertyHandler.clone();
        clonedPhase.physicalPropertyHandler.setPhase(clonedPhase);
      }
    }

    clonedPhase.componentNames = null;

    return clonedPhase;
  }

  /**
   * Increase number of components and add moles to phase.
   *
   * <p>
   * NB! Does not actually add component to componentarray.
   *
   * @param name Name of component to add.
   * @param moles Number of moles of component to add to phase.
   * @param compNumber component number in fluid
   */
  public void addComponent(String name, double moles, int compNumber) {
    if (name == null) {
      // Will fail anyhow creating component with no name
      throw new RuntimeException(new InvalidInputException(this, "addcomponent", "name", "can not be null"));
    }

    if (name.equals("")) {
      throw new RuntimeException(new InvalidInputException(this, "addcomponent", "name", "can not be empty."));
    }

    if (this.hasComponent(name)) {
      // shall use addMoles/addMolesChemreac to adding/subtracting moles for
      // component.
      throw new RuntimeException(new InvalidInputException(this, "addComponent", "name",
          "component with same name already exists in phase. Use addMoles or addMolesChemreac."));
    }

    if (moles < 0) {
      throw new RuntimeException(new InvalidInputException(this, "addComponent", "moles", "can not be negative"));
    }

    if (compNumber < 0 || compNumber >= ThermodynamicModelSettings.MAX_NUMBER_OF_COMPONENTS) {
      throw new RuntimeException(new InvalidInputException(this, "addComponent", "compNumber",
          " must be valid index, i.e., between 0 and " + ThermodynamicModelSettings.MAX_NUMBER_OF_COMPONENTS + "."));
    }

    if (componentArray[compNumber] != null) {
      throw new RuntimeException(
          new InvalidInputException(this, "addComponent", "compNumber", "number is already in use."));
    }

    this.numberOfMolesInPhase += moles;
    this.numberOfComponents++;
    componentNames = null;
  }

  /** {@inheritDoc} */
  @Override
  public void removeComponent(String name, double moles, double molesInPhase) {
    name = ComponentInterface.getComponentNameFromAlias(name);

    ArrayList<ComponentInterface> temp = new ArrayList<ComponentInterface>();

    try {
      for (int i = 0; i < numberOfComponents; i++) {
        if (!componentArray[i].getName().equals(name)) {
          temp.add(this.componentArray[i]);
        }
      }
      // logger.info("length " + temp.size());
      for (int i = 0; i < temp.size(); i++) {
        this.componentArray[i] = temp.get(i);
        this.getComponent(i).setComponentNumber(i);
      }
    } catch (Exception ex) {
      logger.error("not able to remove " + name, ex);
    }

    // componentArray = (ComponentInterface[])temp.toArray();
    componentArray[numberOfComponents - 1] = null;
    numberOfMolesInPhase -= molesInPhase;
    numberOfComponents--;
    componentNames = null;
  }

  /** {@inheritDoc} */
  @Override
  public void setEmptyFluid() {
    numberOfMolesInPhase = 0.0;
    for (int i = 0; i < getNumberOfComponents(); i++) {
      this.getComponent(i).setNumberOfMolesInPhase(0.0);
      this.getComponent(i).setNumberOfmoles(0.0);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void addMoles(int component, double dn) {
    numberOfMolesInPhase += dn;
    componentArray[component].addMoles(dn);
  }

  /** {@inheritDoc} */
  @Override
  public void addMolesChemReac(int component, double dn, double totdn) {
    double numbmoles = numberOfMolesInPhase;
    if (numbmoles < 0.0001) {
      numbmoles = 1;
    }
    double newPhaseMoles = numberOfMolesInPhase + dn;
    double tolerance = 1e-12 * numbmoles;
    if (newPhaseMoles < -tolerance) {
      String msg = "will lead to negative number of moles in phase." + newPhaseMoles;
      /*
       * neqsim.util.exception.InvalidInputException ex = new neqsim.util.exception.InvalidInputException(this,
       * "addMolesChemReac", "dn", msg);
       */
      logger.debug(msg);
      dn = -numberOfMolesInPhase;
      newPhaseMoles = 0;
      // throw new RuntimeException(ex);
    } else if (newPhaseMoles < 0) {
      dn = -numberOfMolesInPhase;
      newPhaseMoles = 0;
    }
    numberOfMolesInPhase = newPhaseMoles;
    componentArray[component].addMolesChemReac(dn, totdn);
  }

  /** {@inheritDoc} */
  @Override
  public void setProperties(PhaseInterface phase) {
    setType(phase.getType());
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      this.getComponent(i).setProperties(phase.getComponent(i));
    }
    this.numberOfMolesInPhase = phase.getNumberOfMolesInPhase();
    this.numberOfComponents = phase.getNumberOfComponents();
    this.setBeta(phase.getBeta());
    this.setTemperature(phase.getTemperature());
    this.setPressure(phase.getPressure());
  }

  /** {@inheritDoc} */
  @Override
  public ComponentInterface[] getcomponentArray() {
    return componentArray;
  }

  /** {@inheritDoc} */
  @Override
  public double getAntoineVaporPressure(double temp) {
    double pres = 0;
    for (int i = 0; i < numberOfComponents; i++) {
      pres += componentArray[i].getx() * componentArray[i].getAntoineVaporPressure(temp);
      // System.out.println(componentArray[i].getAntoineVaporPressure(temp));
    }
    return pres;
  }

  /** {@inheritDoc} */
  @Override
  public double getWtFrac(String componentName) {
    return getWtFrac(getComponent(componentName).getComponentNumber());
  }

  /** {@inheritDoc} */
  @Override
  public double getWtFrac(int component) {
    return getComponent(component).getMolarMass() * getComponent(component).getx() / this.getMolarMass();
  }

  /** {@inheritDoc} */
  @Override
  public double getPseudoCriticalTemperature() {
    double temp = 0;
    for (int i = 0; i < numberOfComponents; i++) {
      temp += componentArray[i].getx() * componentArray[i].getTC();
    }
    return temp;
  }

  /** {@inheritDoc} */
  @Override
  public double getPseudoCriticalPressure() {
    double pres = 0;
    for (int i = 0; i < numberOfComponents; i++) {
      pres += componentArray[i].getx() * componentArray[i].getPC();
    }
    return pres;
  }

  /** {@inheritDoc} */
  @Override
  public void normalize() {
    double sumx = 0;
    for (int i = 0; i < numberOfComponents; i++) {
      sumx += componentArray[i].getx();
    }
    for (int i = 0; i < numberOfComponents; i++) {
      componentArray[i].setx(componentArray[i].getx() / sumx);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setMoleFractions(double[] x) {
    for (int i = 0; i < numberOfComponents; i++) {
      componentArray[i].setx(x[i]);
    }
    normalize();
  }

  /** {@inheritDoc} */
  @Override
  public double getTemperature() {
    return temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double getTemperature(String unit) {
    neqsim.util.unit.TemperatureUnit tempConversion = new neqsim.util.unit.TemperatureUnit(getTemperature(), "K");
    return tempConversion.getValue(unit);
  }

  /** {@inheritDoc} */
  @Override
  public double getPressure() {
    return pressure;
  }

  /** {@inheritDoc} */
  @Override
  public final double getPressure(String unit) {
    neqsim.util.unit.PressureUnit presConversion = new neqsim.util.unit.PressureUnit(getPressure(), "bara");
    return presConversion.getValue(unit);
  }

  /** {@inheritDoc} */
  @Override
  public int getInitType() {
    return initType;
  }

  /** {@inheritDoc} */
  @Override
  public double[] getMolarComposition() {
    double[] comp = new double[getNumberOfComponents()];

    for (int compNumb = 0; compNumb < numberOfComponents; compNumb++) {
      comp[compNumb] = getComponent(compNumb).getx();
    }
    return comp;
  }

  /** {@inheritDoc} */
  @Override
  public double[] getComposition(String unit) {
    double[] comp = new double[getNumberOfComponents()];

    for (int compNumb = 0; compNumb < numberOfComponents; compNumb++) {
      if (unit.equals("molefraction")) {
        comp[compNumb] = getComponent(compNumb).getx();
      }
      if (unit.equals("wtfraction")) {
        comp[compNumb] = getWtFrac(compNumb);
      }
      if (unit.equals("molespersec")) {
        comp[compNumb] = getComponent(compNumb).getNumberOfMolesInPhase();
      }
      if (unit.equals("volumefraction")) {
        ComponentInterface component = getComponent(compNumb);
        comp[compNumb] = component.getNumberOfMolesInPhase() * component.getVoli() / getVolume();
      }
    }
    return comp;
  }

  /** {@inheritDoc} */
  @Override
  public double getMixGibbsEnergy() {
    double gmix = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      gmix += getComponent(i).getx() * Math.log(getComponent(i).getx());
    }
    // todo: is this correct?
    return R * temperature * numberOfMolesInPhase * getExcessGibbsEnergy() * gmix;
  }

  /** {@inheritDoc} */
  @Override
  public double getExcessGibbsEnergy() {
    double GE = 0.0;
    if (refPhase == null) {
      initRefPhases(false);
    }
    for (int i = 0; i < numberOfComponents; i++) {
      GE += getComponent(i).getx() * Math.log(getActivityCoefficient(i));
    }
    return R * temperature * numberOfMolesInPhase * GE;
  }

  /** {@inheritDoc} */
  @Override
  public double getExcessGibbsEnergySymetric() {
    double GE = 0.0;
    if (refPhase == null) {
      initRefPhases(true);
    }
    for (int i = 0; i < numberOfComponents; i++) {
      GE += getComponent(i).getx() * Math.log(getActivityCoefficientSymetric(i));
    }
    return R * temperature * numberOfMolesInPhase * GE;
  }

  /** {@inheritDoc} */
  @Override
  public double getZ() {
    return Z;
  }

  /** {@inheritDoc} */
  @Override
  public double getZvolcorr() {
    return getPressure("Pa") * getMolarMass() / neqsim.thermo.ThermodynamicConstantsInterface.R / temperature
        / getDensity("kg/m3");
  }

  /** {@inheritDoc} */
  @Override
  public void setPressure(double pres) {
    this.pressure = pres;
  }

  /** {@inheritDoc} */
  @Override
  public void setTemperature(double temp) {
    this.temperature = temp;
  }

  /** {@inheritDoc} */
  @Override
  public PhysicalProperties getPhysicalProperties() {
    if (physicalPropertyHandler == null) {
      initPhysicalProperties();
    }
    return physicalPropertyHandler.getPhysicalProperties(this);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * initType used in component.init()
   * </p>
   */
  @Override
  public void init(double totalNumberOfMoles, int numberOfComponents, int initType, PhaseType pt, double beta) {
    if (totalNumberOfMoles < 0) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException(this, "init", "totalNumberOfMoles",
          "must be larger than or equal to zero."));
    }

    this.beta = beta;
    numberOfMolesInPhase = beta * totalNumberOfMoles;
    if (this.pt != pt) {
      setType(pt);
      // setPhysicalProperties(physicalPropertyType);
    }
    this.setInitType(initType);
    this.numberOfComponents = numberOfComponents;
    if (initType >= 2) {
      stampCaloricState();
    }
    for (int i = 0; i < numberOfComponents; i++) {
      // Keep the per-component derivative arrays at the size of this phase so clones stay small.
      componentArray[i].fitCompositionDerivativeArrays(numberOfComponents);
      componentArray[i].init(temperature, pressure, totalNumberOfMoles, beta, initType);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setPpm(PhysicalPropertyModel ppm) {
    this.ppm = ppm;
  }

  /** {@inheritDoc} */
  @Override
  public PhysicalPropertyModel getPhysicalPropertyModel() {
    // todo: still inconsistent
    return this.ppm;
  }

  /** {@inheritDoc} */
  @Override
  public void setPhysicalPropertyModel(PhysicalPropertyModel ppm) {
    setPpm(ppm);
    if (physicalPropertyHandler == null) {
      physicalPropertyHandler = new PhysicalPropertyHandler();
    }
    physicalPropertyHandler.setPhysicalProperties(this, ppm);
  }

  /** {@inheritDoc} */
  @Override
  public void resetPhysicalProperties() {
    physicalPropertyHandler = null;
  }

  /** {@inheritDoc} */
  @Override
  public void initPhysicalProperties() {
    if (physicalPropertyHandler == null) {
      physicalPropertyHandler = new PhysicalPropertyHandler();
    }

    if (physicalPropertyHandler.getPhysicalProperties(this) == null) {
      setPhysicalPropertyModel(ppm);
    }
    getPhysicalProperties().init(this);
  }

  /** {@inheritDoc} */
  @Override
  public void initPhysicalProperties(PhysicalPropertyType ppt) {
    if (physicalPropertyHandler == null) {
      physicalPropertyHandler = new PhysicalPropertyHandler();
    }

    if (physicalPropertyHandler.getPhysicalProperties(this) == null) {
      setPhysicalPropertyModel(ppm);
    }
    getPhysicalProperties().setPhase(this);
    getPhysicalProperties().init(this, ppt);
  }

  /** {@inheritDoc} */
  @Override
  public void setPhysicalProperties(PhysicalPropertyModel ppm) {
    physicalPropertyHandler.setPhysicalProperties(this, ppm);
  }

  /** {@inheritDoc} */
  @Override
  public double geta(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    throw new UnsupportedOperationException("Unimplemented method 'geta'");
  }

  /** {@inheritDoc} */
  @Override
  public double calcA(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    throw new UnsupportedOperationException("Unimplemented method 'calcA'");
  }

  /**
   * calcA.
   *
   * @param comp a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param temperature a double
   * @param pressure a double
   * @param numbcomp a int
   * @return a double
   */
  public double calcA(int comp, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    throw new UnsupportedOperationException("Unimplemented method 'calcA'");
  }

  /** {@inheritDoc} */
  @Override
  public double calcAi(int comp, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    throw new UnsupportedOperationException("Unimplemented method 'calcAi'");
  }

  /** {@inheritDoc} */
  @Override
  public double calcAiT(int comp, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    throw new UnsupportedOperationException("Unimplemented method 'calcAiT'");
  }

  /** {@inheritDoc} */
  @Override
  public double calcAT(int comp, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    throw new UnsupportedOperationException("Unimplemented method 'calcAT'");
  }

  /** {@inheritDoc} */
  @Override
  public double calcAij(int compNumb, int j, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    throw new UnsupportedOperationException("Unimplemented method 'calcAij'");
  }

  /** {@inheritDoc} */
  @Override
  public double getb(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    throw new UnsupportedOperationException("Unimplemented method 'getb'");
  }

  /** {@inheritDoc} */
  @Override
  public double calcB(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    throw new UnsupportedOperationException("Unimplemented method 'calcB'");
  }

  /** {@inheritDoc} */
  @Override
  public double getg() {
    throw new UnsupportedOperationException("Unimplemented method 'getg'");
  }

  /** {@inheritDoc} */
  @Override
  public double calcBij(int compNumb, int j, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    throw new UnsupportedOperationException("Unimplemented method 'calcBij'");
  }

  /** {@inheritDoc} */
  @Override
  public double calcBi(int comp, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    throw new UnsupportedOperationException("Unimplemented method 'calcBi'");
  }

  /** {@inheritDoc} */
  @Override
  public void setAttractiveTerm(int i) {
    for (int k = 0; k < numberOfComponents; k++) {
      componentArray[k].setAttractiveTerm(i);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getMolarVolume() {
    return molarVolume;
  }

  /** {@inheritDoc} */
  @Override
  public double getMolarVolume(String unit) {
    double factor = molarVolumeConversionFactor(unit);
    return getMolarMass() / getDensity("kg/m3") * factor;
  }

  /**
   * Determines the conversion from cubic metres per mole to a requested phase-property unit.
   *
   * @param unit molar volume unit
   * @return multiplier from cubic metres per mole
   */
  protected static double molarVolumeConversionFactor(String unit) {
    switch (unit) {
    case "m3/mol":
      return 1.0;
    case "cm3/mol":
      return 1e6;
    case "litre/mol":
      return 1000.0;
    case "ft3/lbmole":
      return 16018.463373960138;
    default:
      throw new RuntimeException("unit not supported " + unit);
    }
  }

  /** {@inheritDoc} */
  @Override
  public int getNumberOfComponents() {
    return numberOfComponents;
  }

  /** {@inheritDoc} */
  @Override
  public double getA() {
    throw new UnsupportedOperationException("Unimplemented method 'calcAij'");
  }

  /** {@inheritDoc} */
  @Override
  public double getB() {
    throw new UnsupportedOperationException("Unimplemented method 'getB'");
  }

  /**
   * getBi.
   *
   * @return a double
   */
  public double getBi() {
    throw new UnsupportedOperationException("Unimplemented method 'getBi'");
  }

  /** {@inheritDoc} */
  @Override
  public double getAT() {
    throw new UnsupportedOperationException("Unimplemented method 'getAT'");
  }

  /** {@inheritDoc} */
  @Override
  public double getATT() {
    throw new UnsupportedOperationException("Unimplemented method 'getATT'");
  }

  /**
   * getAiT.
   *
   * @return a double
   */
  public double getAiT() {
    throw new UnsupportedOperationException("Unimplemented method 'getAiT'");
  }

  /** {@inheritDoc} */
  @Override
  public PhaseInterface getPhase() {
    return this;
  }

  /** {@inheritDoc} */
  @Override
  public double getNumberOfMolesInPhase() {
    return numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public ComponentInterface[] getComponents() {
    return componentArray;
  }

  /** {@inheritDoc} */
  @Override
  public void setComponentArray(ComponentInterface[] components) {
    this.componentArray = components;
  }

  /** {@inheritDoc} */
  @Override
  public double calcR() {
    double R = ThermodynamicConstantsInterface.R / getMolarMass();

    return R;
  }

  /** {@inheritDoc} */
  @Override
  public double Fn() {
    throw new UnsupportedOperationException("Unimplemented method 'Fn'");
  }

  /** {@inheritDoc} */
  @Override
  public double FT() {
    throw new UnsupportedOperationException("Unimplemented method 'FT'");
  }

  /** {@inheritDoc} */
  @Override
  public double FV() {
    throw new UnsupportedOperationException("Unimplemented method 'FV'");
  }

  /** {@inheritDoc} */
  @Override
  public double FD() {
    throw new UnsupportedOperationException("Unimplemented method 'FD'");
  }

  /** {@inheritDoc} */
  @Override
  public double FB() {
    throw new UnsupportedOperationException("Unimplemented method 'FB'");
  }

  /** {@inheritDoc} */
  @Override
  public double gb() {
    throw new UnsupportedOperationException("Unimplemented method 'gb'");
  }

  /** {@inheritDoc} */
  @Override
  public double fb() {
    throw new UnsupportedOperationException("Unimplemented method 'fb'");
  }

  /** {@inheritDoc} */
  @Override
  public double gV() {
    throw new UnsupportedOperationException("Unimplemented method 'gV'");
  }

  /** {@inheritDoc} */
  @Override
  public double fv() {
    throw new UnsupportedOperationException("Unimplemented method 'fv'");
  }

  /** {@inheritDoc} */
  @Override
  public double FnV() {
    throw new UnsupportedOperationException("Unimplemented method 'FnV'");
  }

  /** {@inheritDoc} */
  @Override
  public double FnB() {
    throw new UnsupportedOperationException("Unimplemented method 'FnB'");
  }

  /** {@inheritDoc} */
  @Override
  public double FTT() {
    throw new UnsupportedOperationException("Unimplemented method 'FTT'");
  }

  /** {@inheritDoc} */
  @Override
  public double FBT() {
    throw new UnsupportedOperationException("Unimplemented method 'FBT'");
  }

  /** {@inheritDoc} */
  @Override
  public double FDT() {
    throw new UnsupportedOperationException("Unimplemented method 'FDT'");
  }

  /** {@inheritDoc} */
  @Override
  public double FBV() {
    throw new UnsupportedOperationException("Unimplemented method 'FBV'");
  }

  /** {@inheritDoc} */
  @Override
  public double FBB() {
    throw new UnsupportedOperationException("Unimplemented method 'FBB'");
  }

  /** {@inheritDoc} */
  @Override
  public double FDV() {
    throw new UnsupportedOperationException("Unimplemented method 'FDV'");
  }

  /** {@inheritDoc} */
  @Override
  public double FBD() {
    throw new UnsupportedOperationException("Unimplemented method 'FBD'");
  }

  /** {@inheritDoc} */
  @Override
  public double FTV() {
    throw new UnsupportedOperationException("Unimplemented method 'FTV'");
  }

  /** {@inheritDoc} */
  @Override
  public double FVV() {
    throw new UnsupportedOperationException("Unimplemented method 'FVV'");
  }

  /** {@inheritDoc} */
  @Override
  public double gVV() {
    throw new UnsupportedOperationException("Unimplemented method 'gVV'");
  }

  /** {@inheritDoc} */
  @Override
  public double gBV() {
    throw new UnsupportedOperationException("Unimplemented method 'gBV'");
  }

  /** {@inheritDoc} */
  @Override
  public double gBB() {
    throw new UnsupportedOperationException("Unimplemented method 'gBB'");
  }

  /** {@inheritDoc} */
  @Override
  public double fVV() {
    throw new UnsupportedOperationException("Unimplemented method 'fVV'");
  }

  /** {@inheritDoc} */
  @Override
  public double fBV() {
    throw new UnsupportedOperationException("Unimplemented method 'fBV'");
  }

  /** {@inheritDoc} */
  @Override
  public double fBB() {
    throw new UnsupportedOperationException("Unimplemented method 'fBB'");
  }

  /** {@inheritDoc} */
  @Override
  public double dFdT() {
    throw new UnsupportedOperationException("Unimplemented method 'dFdT'");
  }

  /** {@inheritDoc} */
  @Override
  public double dFdV() {
    throw new UnsupportedOperationException("Unimplemented method 'dFdV'");
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdV() {
    throw new UnsupportedOperationException("Unimplemented method 'dFdTdV'");
  }

  /** {@inheritDoc} */
  @Override
  public double dFdVdV() {
    throw new UnsupportedOperationException("Unimplemented method 'dFdVdV'");
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdT() {
    throw new UnsupportedOperationException("Unimplemented method 'dFdTdT'");
  }

  /** {@inheritDoc} */
  @Override
  public double getCpres() {
    throw new UnsupportedOperationException("Unimplemented method 'getCpres'");
  }

  /**
   * getCvres.
   *
   * @return a double
   */
  public double getCvres() {
    throw new UnsupportedOperationException("Unimplemented method 'getCvres'");
  }

  /** {@inheritDoc} */
  @Override
  public double getHresTP() {
    throw new UnsupportedOperationException("Unimplemented method 'getHresTP'");
  }

  /**
   * getHresdP.
   *
   * @return a double
   */
  public double getHresdP() {
    throw new UnsupportedOperationException("Unimplemented method 'getHresdP'");
  }

  /** {@inheritDoc} */
  @Override
  public double getGresTP() {
    throw new UnsupportedOperationException("Unimplemented method 'getGresTP'");
  }

  /**
   * getSresTV.
   *
   * @return a double
   */
  public double getSresTV() {
    throw new UnsupportedOperationException("Unimplemented method 'getSresTV'");
  }

  /** {@inheritDoc} */
  @Override
  public double getSresTP() {
    throw new UnsupportedOperationException("Unimplemented method 'getSresTP'");
  }

  /** {@inheritDoc} */
  @Override
  public double getCp0() {
    double tempVar = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      tempVar += componentArray[i].getx() * componentArray[i].getCp0(temperature);
    }
    return tempVar;
  }

  // Integral av Cp0 mhp T
  /**
   * getHID.
   *
   * @return a double
   */
  public double getHID() {
    double tempVar = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      tempVar += componentArray[i].getx() * componentArray[i].getHID(temperature);
    }
    return tempVar;
  }

  /** {@inheritDoc} */
  @Override
  public double getCp() {
    ensureCaloricDerivatives();
    return getCp0() * numberOfMolesInPhase + this.getCpres();
  }

  /**
   * Calculates the heat capacity at constant pressure (Cp) in the specified units. {@inheritDoc}
   */
  @Override
  public double getCp(String unit) {
    // The reference heat capacity (refCp) is the total heat capacity for the phase
    // in J/K.
    double refCp = getCp();

    switch (unit) {
    case "J/K":
      // No conversion needed as the base unit is J/K.
      return refCp;
    case "J/molK":
      // To get molar heat capacity, divide the total heat capacity by the number of
      // moles.
      if (getNumberOfMolesInPhase() == 0) {
        throw new ArithmeticException("Number of moles in phase cannot be zero for J/molK conversion.");
      }
      return refCp / getNumberOfMolesInPhase();
    case "kJ/molK":
      if (getNumberOfMolesInPhase() == 0) {
        throw new ArithmeticException("Number of moles in phase cannot be zero for kJ/molK conversion.");
      }
      return refCp / getNumberOfMolesInPhase() / 1000.0;
    case "J/kgK": {
      // To get specific heat capacity, divide the total heat capacity by the total
      // mass.
      // Total mass = moles in phase * molar mass (in kg/mol).
      double totalMass = getNumberOfMolesInPhase() * getMolarMass();
      if (totalMass == 0) {
        throw new ArithmeticException("Total mass cannot be zero for J/kgK conversion.");
      }
      return refCp / totalMass;
    }
    case "kJ/kgK": {
      // Same as J/kgK, but with an additional conversion from J to kJ.
      double totalMass = getNumberOfMolesInPhase() * getMolarMass();
      if (totalMass == 0) {
        throw new ArithmeticException("Total mass cannot be zero for kJ/kgK conversion.");
      }
      // Divide by total mass for specific heat capacity, and by 1000 for kJ.
      return refCp / totalMass / 1000.0;
    }
    case "btu/lbmole-F": {
      // This conversion is performed from the molar heat capacity (J/molK).
      if (getNumberOfMolesInPhase() == 0) {
        throw new ArithmeticException("Number of moles in phase cannot be zero for btu/lbmole-F conversion.");
      }
      double molarCp = refCp / getNumberOfMolesInPhase(); // Cp in J/molK

      // CORRECTION: The factor 2.39006E-4 is for mass-based units (J/kgK).
      // The correct factor for molar-based units (J/molK) is 0.239006.
      final double J_PER_MOLK_TO_BTU_PER_LBMOLEF = 0.239006;

      return molarCp * J_PER_MOLK_TO_BTU_PER_LBMOLEF;
    }

    default:
      // Throw an exception if the requested unit is not supported.
      throw new IllegalArgumentException("Unit not supported: " + unit);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getCv() {
    ensureCaloricDerivatives();
    return getCp0() * numberOfMolesInPhase - R * numberOfMolesInPhase + getCvres();
  }

  /**
   * Calculates the heat capacity at constant volume (Cv) in the specified units. {@inheritDoc}
   */
  @Override
  public double getCv(String unit) {
    // The reference heat capacity (refCv) is the total heat capacity for the phase
    // in J/K.
    double refCv = getCv();

    switch (unit) {
    case "J/K":
      // No conversion needed as the base unit is J/K.
      return refCv;
    case "J/molK":
      // To get molar heat capacity, divide the total heat capacity by the number of
      // moles.
      if (getNumberOfMolesInPhase() == 0) {
        throw new ArithmeticException("Number of moles in phase cannot be zero for J/molK conversion.");
      }
      return refCv / getNumberOfMolesInPhase();
    case "kJ/molK":
      if (getNumberOfMolesInPhase() == 0) {
        throw new ArithmeticException("Number of moles in phase cannot be zero for kJ/molK conversion.");
      }
      return refCv / getNumberOfMolesInPhase() / 1000.0;
    case "J/kgK": {
      // To get specific heat capacity, divide the total heat capacity by the total
      // mass.
      // Total mass = moles in phase * molar mass (in kg/mol).
      double totalMass = getNumberOfMolesInPhase() * getMolarMass();
      if (totalMass == 0) {
        throw new ArithmeticException("Total mass cannot be zero for J/kgK conversion.");
      }
      return refCv / totalMass;
    }
    case "kJ/kgK": {
      // Same as J/kgK, but with an additional conversion from J to kJ.
      double totalMass = getNumberOfMolesInPhase() * getMolarMass();
      if (totalMass == 0) {
        throw new ArithmeticException("Total mass cannot be zero for kJ/kgK conversion.");
      }
      // Divide by total mass for specific heat capacity, and by 1000 for kJ.
      return refCv / totalMass / 1000.0;
    }
    case "btu/lbmole-F": {
      // This conversion is performed from the molar heat capacity (J/molK).
      if (getNumberOfMolesInPhase() == 0) {
        throw new ArithmeticException("Number of moles in phase cannot be zero for btu/lbmole-F conversion.");
      }
      double molarCv = refCv / getNumberOfMolesInPhase(); // Cv in J/molK

      // CORRECTION: The factor 2.39006E-4 is for mass-based units (J/kgK).
      // The correct factor for molar-based units (J/molK) is 0.239006.
      final double J_PER_MOLK_TO_BTU_PER_LBMOLEF = 0.239006;

      return molarCv * J_PER_MOLK_TO_BTU_PER_LBMOLEF;
    }

    default:
      // Throw an exception if the requested unit is not supported.
      throw new IllegalArgumentException("Unit not supported: " + unit);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getKappa() {
    return getCp() / getCv();
  }

  /** {@inheritDoc} */
  @Override
  public double getGamma() {
    return getCp() / getCv();
  }

  /** {@inheritDoc} */
  @Override
  public double getEnthalpy() {
    ensureCaloricDerivatives();
    return getHID() * numberOfMolesInPhase + this.getHresTP();
  }

  /**
   * Calculates the enthalpy in the specified units. {@inheritDoc}
   */
  @Override
  public double getEnthalpy(String unit) {
    // The reference enthalpy (refEnthalpy) is the total enthalpy for the phase in
    // Joules.
    double refEnthalpy = getEnthalpy();

    switch (unit) {
    case "J":
      // No conversion needed.
      return refEnthalpy;
    case "Btu":
      // 1 J = 0.000947817 Btu
      final double J_TO_BTU = 0.000947817;
      return refEnthalpy * J_TO_BTU;
    case "J/mol":
    case "kJ/kmol": { // Note: J/mol and kJ/kmol are numerically equivalent units.
      if (getNumberOfMolesInPhase() == 0) {
        throw new ArithmeticException("Number of moles in phase cannot be zero for molar enthalpy conversion.");
      }
      return refEnthalpy / getNumberOfMolesInPhase();
    }
    case "J/kg": {
      // To get specific enthalpy, divide total enthalpy by total mass.
      // Total mass = moles in phase * molar mass (in kg/mol).
      double totalMass = getNumberOfMolesInPhase() * getMolarMass();
      if (totalMass == 0) {
        throw new ArithmeticException("Total mass cannot be zero for J/kg conversion.");
      }
      return refEnthalpy / totalMass;
    }
    case "kJ/kg": {
      double totalMass = getNumberOfMolesInPhase() * getMolarMass();
      if (totalMass == 0) {
        throw new ArithmeticException("Total mass cannot be zero for kJ/kg conversion.");
      }
      // Divide by total mass for specific enthalpy, and by 1000 for kJ.
      return refEnthalpy / totalMass / 1000.0;
    }
    case "Btu/lbmol": {
      if (getNumberOfMolesInPhase() == 0) {
        throw new ArithmeticException("Number of moles in phase cannot be zero for Btu/lbmol conversion.");
      }
      double molarEnthalpy = refEnthalpy / getNumberOfMolesInPhase(); // Enthalpy in J/mol
      // 1 J/mol = 0.429923 Btu/lbmol
      final double J_PER_MOL_TO_BTU_PER_LBMOL = 0.429923;
      return molarEnthalpy * J_PER_MOL_TO_BTU_PER_LBMOL;
    }
    default:
      // Use a more specific exception for an invalid argument.
      throw new IllegalArgumentException("Unit not supported: " + unit);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getInternalEnergy() {
    return getEnthalpy() - pressure * getMolarVolume() * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getInternalEnergy(String unit) {
    // The reference internal energy (refInternalEnergy) is the total internal
    // energy for the phase
    // in Joules.
    double refInternalEnergy = getInternalEnergy();

    switch (unit) {
    case "J":
      // No conversion needed.
      return refInternalEnergy;

    case "Btu":
      // 1 J = 0.000947817 Btu
      final double J_TO_BTU = 0.000947817;
      return refInternalEnergy * J_TO_BTU;

    case "J/mol":
    case "kJ/kmol": { // Note: J/mol and kJ/kmol are numerically equivalent units.
      if (getNumberOfMolesInPhase() == 0) {
        throw new ArithmeticException("Number of moles in phase cannot be zero for molar internal energy conversion.");
      }
      return refInternalEnergy / getNumberOfMolesInPhase();
    }

    case "J/kg": {
      // To get specific internal energy, divide total internal energy by total mass.
      // Total mass = moles in phase * molar mass (in kg/mol).
      double totalMass = getNumberOfMolesInPhase() * getMolarMass();
      if (totalMass == 0) {
        throw new ArithmeticException("Total mass cannot be zero for J/kg conversion.");
      }
      return refInternalEnergy / totalMass;
    }

    case "kJ/kg": {
      double totalMass = getNumberOfMolesInPhase() * getMolarMass();
      if (totalMass == 0) {
        throw new ArithmeticException("Total mass cannot be zero for kJ/kg conversion.");
      }
      // Divide by total mass for specific enthalpy, and by 1000 for kJ.
      return refInternalEnergy / totalMass / 1000.0;
    }

    case "Btu/lbmol": {
      if (getNumberOfMolesInPhase() == 0) {
        throw new ArithmeticException("Number of moles in phase cannot be zero for Btu/lbmol conversion.");
      }
      double molarInternalEnergy = refInternalEnergy / getNumberOfMolesInPhase(); // Internal
      // energy in
      // J/mol
      // 1 J/mol = 0.429923 Btu/lbmol
      final double J_PER_MOL_TO_BTU_PER_LBMOL = 0.429923;
      return molarInternalEnergy * J_PER_MOL_TO_BTU_PER_LBMOL;
    }

    default:
      // Use a more specific exception for an invalid argument.
      throw new IllegalArgumentException("Unit not supported: " + unit);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getEnthalpydP() {
    return this.getHresdP();
  }

  /** {@inheritDoc} */
  @Override
  public double getEnthalpydT() {
    return getCp();
  }

  /** {@inheritDoc} */
  @Override
  public void setNumberOfComponents(int numberOfComponents) {
    this.numberOfComponents = numberOfComponents;
  }

  /** {@inheritDoc} */
  @Override
  public final int getNumberOfMolecularComponents() {
    int mol = 0;
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getIonicCharge() == 0) {
        mol++;
      }
    }
    return mol;
  }

  /** {@inheritDoc} */
  @Override
  public final int getNumberOfIonicComponents() {
    int ion = 0;
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getIonicCharge() != 0) {
        ion++;
      }
    }
    return ion;
  }

  /**
   * Calculates the ideal-gas entropy of this phase at its current temperature, pressure, and composition.
   *
   * @return ideal-gas entropy in J/K
   */
  protected final double getIdealGasEntropy() {
    double tempVar = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      tempVar += componentArray[i].getx() * componentArray[i].getIdEntropy(temperature);
    }

    double tempVar2 = 0;
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getx() > 1e-100) {
        tempVar2 += -R * componentArray[i].getx() * Math.log(componentArray[i].getx());
      }
    }

    return tempVar * numberOfMolesInPhase - numberOfMolesInPhase * R * Math.log(pressure / referencePressure)
        + tempVar2 * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropy() {
    ensureCaloricDerivatives();
    return getIdealGasEntropy() + this.getSresTP();
  }

  /**
   * Calculates the entropy in the specified units. {@inheritDoc}
   */
  @Override
  public double getEntropy(String unit) {
    // The reference entropy (refEntropy) is the total entropy for the phase in J/K.
    double refEntropy = getEntropy();

    switch (unit) {
    case "J/K":
      // No conversion needed.
      return refEntropy;

    case "J/molK": {
      // To get molar entropy, divide the total entropy by the number of moles.
      if (getNumberOfMolesInPhase() == 0) {
        throw new ArithmeticException("Number of moles in phase cannot be zero for J/molK conversion.");
      }
      return refEntropy / getNumberOfMolesInPhase();
    }

    case "J/kgK": {
      // To get specific entropy, divide the total entropy by the total mass.
      // Total mass = moles in phase * molar mass (in kg/mol).
      double totalMass = getNumberOfMolesInPhase() * getMolarMass();
      if (totalMass == 0) {
        throw new ArithmeticException("Total mass cannot be zero for J/kgK conversion.");
      }
      return refEntropy / totalMass;
    }

    case "kJ/kgK": {
      double totalMass = getNumberOfMolesInPhase() * getMolarMass();
      if (totalMass == 0) {
        throw new ArithmeticException("Total mass cannot be zero for kJ/kgK conversion.");
      }
      // Divide by total mass for specific entropy, and by 1000 for kJ.
      return refEntropy / totalMass / 1000.0;
    }

    case "btu/lb-F": { // Assuming "lb" is pound-mass and "F" interval is equivalent to Rankine.
      // This conversion is best performed from the specific entropy (J/kgK).
      double totalMass = getNumberOfMolesInPhase() * getMolarMass();
      if (totalMass == 0) {
        throw new ArithmeticException("Total mass cannot be zero for btu/lb-F conversion.");
      }
      double specificEntropySI = refEntropy / totalMass; // Entropy in J/kgK

      // 1 J/kgK = 0.000238846 btu/lbm-R
      final double J_PER_KGK_TO_BTU_PER_LBF = 0.000238846;
      return specificEntropySI * J_PER_KGK_TO_BTU_PER_LBF;
    }

    default:
      // Throw an exception if the requested unit is not supported.
      throw new IllegalArgumentException("Unit not supported: " + unit);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropydP() {
    return getdPdTVn() / getdPdVTn();
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropydT() {
    return getCp() / temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double getViscosity() {
    return getPhysicalProperties().getViscosity();
  }

  /** {@inheritDoc} */
  @Override
  public double getViscosity(String unit) {
    double refViscosity = getViscosity(); // viscosity in kg/msec
    double conversionFactor = 1.0;
    switch (unit) {
    case "Pas":
    case "kg/msec":
      conversionFactor = 1.0;
      break;
    case "cP":
      conversionFactor = 1.0e3;
      break;
    default:
      throw new RuntimeException("unit not supported " + unit);
    }
    return refViscosity * conversionFactor;
  }

  /** {@inheritDoc} */
  @Override
  public double getThermalConductivity() {
    return getPhysicalProperties().getConductivity();
  }

  /** {@inheritDoc} */
  @Override
  public double getThermalConductivity(String unit) {
    double refConductivity = getThermalConductivity(); // conductivity in W/m*K
    double conversionFactor = 1.0;
    switch (unit) {
    case "W/mK":
    case "J/sec-m-K":
      conversionFactor = 1.0;
      break;
    case "W/cmK":
      conversionFactor = 0.01;
      break;
    case "Btu/hr-ft-F":
      conversionFactor = 0.5781759824;
      break;
    default:
      throw new RuntimeException("unit not supported " + unit);
    }
    return refConductivity * conversionFactor;
  }

  /** {@inheritDoc} */
  @Override
  public void initRefPhases(boolean onlyPure) {
    if (refPhase == null) {
      initRefPhases(onlyPure, "water");
    }
  }

  /**
   * initRefPhases.
   *
   * @param onlyPure a boolean
   * @param name a {@link java.lang.String} object
   */
  public void initRefPhases(boolean onlyPure, String name) {
    refPhase = new PhaseInterface[numberOfComponents];
    for (int i = 0; i < numberOfComponents; i++) {
      try {
        refPhase[i] = this.getClass().getDeclaredConstructor().newInstance();
      } catch (Exception ex) {
        logger.error(ex.getMessage(), ex);
      }
      refPhase[i].setTemperature(temperature);
      refPhase[i].setPressure(pressure);
      if (getComponent(i).getReferenceStateType().equals("solvent") || onlyPure) {
        if (getComponent(i).isIsTBPfraction() || getComponent(i).isIsPlusFraction()) {
          refPhase[i].addComponent("default", 10.0, 10.0, 0);
          refPhase[i].getComponent(0).setMolarMass(this.getComponent(i).getMolarMass());
          refPhase[i].getComponent(0).setAcentricFactor(this.getComponent(i).getAcentricFactor());
          refPhase[i].getComponent(0).setTC(this.getComponent(i).getTC());
          refPhase[i].getComponent(0).setPC(this.getComponent(i).getPC());
          refPhase[i].getComponent(0).setComponentType("TBPfraction");
          refPhase[i].getComponent(0).setIsTBPfraction(true);
        } else {
          refPhase[i].addComponent(getComponent(i).getComponentName(), 10.0, 10.0, 0);
        }
        refPhase[i].setAttractiveTerm(this.getComponent(i).getAttractiveTermNumber());
        refPhase[i].setMixingRule(this.getMixingRuleType());
        refPhase[i].setType(this.getType());
        refPhase[i].init(refPhase[i].getNumberOfMolesInPhase(), 1, 0, this.getType(), 1.0);
      } else {
        if (getComponent(i).isIsTBPfraction() || getComponent(i).isIsPlusFraction()) {
          refPhase[i].addComponent("default", 10.0, 10.0, 0);
          refPhase[i].getComponent(0).setMolarMass(this.getComponent(i).getMolarMass());
          refPhase[i].getComponent(0).setAcentricFactor(this.getComponent(i).getAcentricFactor());
          refPhase[i].getComponent(0).setTC(this.getComponent(i).getTC());
          refPhase[i].getComponent(0).setPC(this.getComponent(i).getPC());
          refPhase[i].getComponent(0).setComponentType("TBPfraction");
          refPhase[i].getComponent(0).setIsTBPfraction(true);
        } else {
          refPhase[i].addComponent(getComponent(i).getComponentName(), 1.0e-10, 1.0e-10, 0);
        }
        refPhase[i].addComponent(name, 10.0, 10.0, 1);
        refPhase[i].setAttractiveTerm(this.getComponent(i).getAttractiveTermNumber());
        refPhase[i].setMixingRule(this.getMixingRuleType());
        refPhase[i].init(refPhase[i].getNumberOfMolesInPhase(), 2, 0, this.getType(), 1.0);
      }
    }
  }

  /**
   * getLogPureComponentFugacity.
   *
   * @param k a int
   * @param pure a boolean
   * @return a double
   */
  public double getLogPureComponentFugacity(int k, boolean pure) {
    if (refPhase == null) {
      initRefPhases(pure);
    }
    refPhase[k].setTemperature(temperature);
    refPhase[k].setPressure(pressure);
    refPhase[k].init(refPhase[k].getNumberOfMolesInPhase(), 1, 1, this.getType(), 1.0);
    refPhase[k].getComponent(0).fugcoef(refPhase[k]);
    return refPhase[k].getComponent(0).getLogFugacityCoefficient();
  }

  /** {@inheritDoc} */
  @Override
  public double getLogPureComponentFugacity(int p) {
    return getLogPureComponentFugacity(p, false);
  }

  /** {@inheritDoc} */
  @Override
  public double getPureComponentFugacity(int p) {
    return Math.exp(getLogPureComponentFugacity(p));
  }

  /** {@inheritDoc} */
  @Override
  public double getPureComponentFugacity(int p, boolean pure) {
    return Math.exp(getLogPureComponentFugacity(p, pure));
  }

  /** {@inheritDoc} */
  @Override
  public double getLogInfiniteDiluteFugacity(int k, int p) {
    if (refPhase == null || refPhase.length <= k || refPhase[k] == null || refPhase[k].getNumberOfComponents() < 2) {
      initRefPhases(false, getComponent(p).getName());
    }
    refPhase[k].setTemperature(temperature);
    refPhase[k].setPressure(pressure);
    refPhase[k].init(refPhase[k].getNumberOfMolesInPhase(), 2, 1, this.getType(), 1.0);
    refPhase[k].getComponent(0).fugcoef(refPhase[k]);
    return refPhase[k].getComponent(0).getLogFugacityCoefficient();
  }

  /** {@inheritDoc} */
  @Override
  public double getLogInfiniteDiluteFugacity(int k) {
    PhaseInterface dilphase = this.clone();
    dilphase.addMoles(k, -(1.0 - 1e-10) * dilphase.getComponent(k).getNumberOfMolesInPhase());
    dilphase.getComponent(k).setx(1e-10);
    dilphase.init(dilphase.getNumberOfMolesInPhase(), dilphase.getNumberOfComponents(), 1, dilphase.getType(), 1.0);
    dilphase.getComponent(k).fugcoef(dilphase);
    return dilphase.getComponent(k).getLogFugacityCoefficient();
  }

  /** {@inheritDoc} */
  @Override
  public double getInfiniteDiluteFugacity(int k, int p) {
    return Math.exp(getLogInfiniteDiluteFugacity(k, p));
  }

  /**
   * getInfiniteDiluteFugacity.
   *
   * @param k a int
   * @return a double
   */
  public double getInfiniteDiluteFugacity(int k) {
    return Math.exp(getLogInfiniteDiluteFugacity(k));
  }

  /** {@inheritDoc} */
  @Override
  public double getLogActivityCoefficient(int k, int p) {
    double fug = 0.0;
    double oldFug = getComponent(k).getLogFugacityCoefficient();
    if (getComponent(k).getReferenceStateType().equals("solvent")) {
      fug = getLogPureComponentFugacity(k);
    } else {
      fug = getLogInfiniteDiluteFugacity(k, p);
    }
    return oldFug - fug;
  }

  /** {@inheritDoc} */
  @Override
  public double getActivityCoefficient(int k, int p) {
    double fug = 0.0;
    double oldFug = getComponent(k).getLogFugacityCoefficient();
    if (getComponent(k).getReferenceStateType().equals("solvent")) {
      fug = getLogPureComponentFugacity(k);
    } else {
      fug = getLogInfiniteDiluteFugacity(k, p);
    }
    return Math.exp(oldFug - fug);
  }

  /** {@inheritDoc} */
  @Override
  public double getActivityCoefficient(int k) {
    double fug = 0.0;
    double oldFug = getComponent(k).getLogFugacityCoefficient();
    if (getComponent(k).getReferenceStateType().equals("solvent")) {
      fug = getLogPureComponentFugacity(k);
    } else {
      // Use binary refPhase (component k + solvent) when water is available.
      // The 1-arg getLogInfiniteDiluteFugacity clones the full multicomponent phase
      // and only dilutes component k, leaving counter-ions at their original
      // concentration. For electrolyte systems this gives a wrong reference state
      // (ionic strength is not zero at "infinite dilution"), making the DH
      // contribution too weak.
      int waterIndex = -1;
      if (hasComponent("water")) {
        waterIndex = getComponent("water").getComponentNumber();
      }
      if (waterIndex >= 0) {
        fug = getLogInfiniteDiluteFugacity(k, waterIndex);
      } else {
        fug = getLogInfiniteDiluteFugacity(k);
      }
    }
    return Math.exp(oldFug - fug);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * With {@code m_i = x_i / (x_w M_w)}, the factor between the scales follows from the reference state of the
   * component:
   * </p>
   * <ul>
   * <li>Infinite dilution in water (ions and dissolved gases): both coefficients approach 1 in pure water, so
   * {@code gamma_m = gamma_x x_w}. The factor {@code 1 / M_w} = 55.51 mol/kg belongs to the standard state.</li>
   * <li>Pure liquid (water, glycols, alcohols): the activity itself is kept, {@code gamma_m m_i = gamma_x x_i}, so
   * {@code gamma_m = gamma_x x_w / 55.51}.</li>
   * </ul>
   *
   * <p>
   * The molarity scale uses the molality value. For a solute at infinite dilution the exact ratio is
   * {@code rho_w0 m_i / c_i} with the density of pure water {@code rho_w0}: 1 in dilute water, about 1.02 in 1 mol/kg
   * and 1.13 in 6 mol/kg NaCl at 25 degrees C.
   * </p>
   */
  @Override
  public double getActivityCoefficient(int k, String scale) {
    double moleFractionCoefficient = getActivityCoefficient(k);
    boolean waterMassScale = scale.equalsIgnoreCase("molality") || scale.equalsIgnoreCase("molarity");
    if (!waterMassScale || !hasComponent("water")) {
      return moleFractionCoefficient;
    }
    double xWater = getComponent("water").getx();
    if (xWater < 1e-12) {
      return moleFractionCoefficient;
    }
    boolean pureLiquidReference = getComponent(k).getReferenceStateType().equals("solvent");
    return moleFractionCoefficient * xWater * (pureLiquidReference ? INV_WATER_MOLALITY : 1.0);
  }

  /** {@inheritDoc} */
  @Override
  public double getActivityCoefficientSymetric(int k) {
    if (refPhase == null) {
      initRefPhases(true);
    }
    double fug = 0.0;
    double oldFug = getComponent(k).getLogFugacityCoefficient();
    fug = getLogPureComponentFugacity(k);
    return Math.exp(oldFug - fug);
  }

  /** {@inheritDoc} */
  @Override
  public double getActivityCoefficientUnSymetric(int k) {
    double fug = 0.0;
    double oldFug = getComponent(k).getLogFugacityCoefficient();
    // Use binary refPhase when water is available (see getActivityCoefficient fix)
    int waterIndex = -1;
    if (hasComponent("water")) {
      waterIndex = getComponent("water").getComponentNumber();
    }
    if (waterIndex >= 0) {
      fug = getLogInfiniteDiluteFugacity(k, waterIndex);
    } else {
      fug = getLogInfiniteDiluteFugacity(k);
    }
    return Math.exp(oldFug - fug);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Calculates the mean ionic activity coefficient on the molality scale. NeqSim uses the unsymmetric convention for
   * ions (γ → 1 as x → 0, i.e., infinite dilution reference state). The conversion from unsymmetric mole fraction scale
   * (γ±,x) to molality scale (γ±,m) is:
   * </p>
   *
   * <pre>
   * γ±,m = γ±,x * x_water
   * </pre>
   *
   * <p>
   * This relationship arises because the unsymmetric standard state (infinite dilution) already incorporates the
   * 1/55.51 factor that would appear in the symmetric convention. For the symmetric convention (γ → 1 as x → 1), the
   * full formula would be: γ±,m = γ±,x(sym) * x_water / 55.51
   * </p>
   *
   * <p>
   * Reference: Robinson, R.A. and Stokes, R.H. "Electrolyte Solutions", 2nd ed., Butterworths, London, 1965, Appendix
   * 8.10.
   * </p>
   */
  @Override
  public double getMolalMeanIonicActivity(int comp1, int comp2) {
    int watNumb = 0;
    for (int j = 0; j < this.numberOfComponents; j++) {
      if (getComponent(j).getComponentName().equals("water")) {
        watNumb = j;
        break;
      }
    }

    double xWater = getComponent(watNumb).getx();

    // Get activity coefficients on mole fraction scale, raised to stoichiometric
    // powers
    // For electrolyte C_ν+ A_ν-: γ± = (γ+^ν+ * γ-^ν-)^(1/(ν+ + ν-))
    double nuPlus = Math.abs(getComponent(comp2).getIonicCharge()); // stoichiometric coeff of comp1
    double nuMinus = Math.abs(getComponent(comp1).getIonicCharge()); // stoichiometric coeff of
    // comp2

    double act1 = Math.pow(getActivityCoefficient(comp1, watNumb), nuPlus);
    double act2 = Math.pow(getActivityCoefficient(comp2, watNumb), nuMinus);

    // Mean ionic activity coefficient on mole fraction scale (unsymmetric)
    double gammaPlusMinus_x = Math.pow(act1 * act2, 1.0 / (nuPlus + nuMinus));

    // Convert to molality scale: γ±,m = γ±,x * x_water (for unsymmetric convention)
    return gammaPlusMinus_x * xWater;
  }

  /** {@inheritDoc} */
  @Override
  public double getOsmoticCoefficientOfWater() {
    int watNumb = 0;
    for (int j = 0; j < this.numberOfComponents; j++) {
      if (getComponent(j).getComponentName().equals("water")) {
        watNumb = j;
      }
    }
    return getOsmoticCoefficient(watNumb);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Calculates the osmotic coefficient using the Robinson &amp; Stokes (1965) definition on the molality scale. The
   * formula used is mathematically equivalent to:
   * </p>
   *
   * <pre>
   * φ = -ln(a_w) / (M_w * Σm_i)
   * </pre>
   *
   * <p>
   * but is expressed in terms of mole fractions for computational convenience:
   * </p>
   *
   * <pre>
   * φ = -x_w * ln(a_w) / Σx_i
   * </pre>
   *
   * <p>
   * where a_w is water activity, x_w is water mole fraction, and Σx_i is sum of ion mole fractions.
   * </p>
   */
  @Override
  public double getOsmoticCoefficient(int watNumb) {
    double oldFug = getComponent(watNumb).getFugacityCoefficient();
    double pureFug = getPureComponentFugacity(watNumb);
    double ions = 0.0;
    for (int j = 0; j < this.numberOfComponents; j++) {
      if (getComponent(j).getIonicCharge() != 0) {
        ions += getComponent(j).getx();
      }
    }
    return -Math.log(oldFug * getComponent(watNumb).getx() / pureFug) * getComponent(watNumb).getx() / ions;
  }

  /** {@inheritDoc} */
  @Override
  public double getOsmoticCoefficientOfWaterMolality() {
    int watNumb = -1;
    for (int j = 0; j < this.numberOfComponents; j++) {
      if (getComponent(j).getComponentName().equals("water")) {
        watNumb = j;
        break;
      }
    }
    if (watNumb < 0) {
      return Double.NaN; // No water found
    }

    // Calculate water activity: a_w = x_w * gamma_w = x_w * (phi_w / phi_w_pure)
    double fugCoeff = getComponent(watNumb).getFugacityCoefficient();
    double pureFug = getPureComponentFugacity(watNumb);
    double xWater = getComponent(watNumb).getx();
    double waterActivity = fugCoeff * xWater / pureFug;

    // Calculate sum of ion molalities: m_i = n_i / (n_water * M_water)
    // where M_water is in kg/mol
    double molarMassWater = getComponent(watNumb).getMolarMass(); // kg/mol
    double molesWater = getComponent(watNumb).getNumberOfMolesInPhase();
    double massWaterKg = molesWater * molarMassWater;

    double sumIonMolality = 0.0;
    for (int j = 0; j < this.numberOfComponents; j++) {
      if (getComponent(j).getIonicCharge() != 0) {
        double molesIon = getComponent(j).getNumberOfMolesInPhase();
        sumIonMolality += molesIon / massWaterKg; // mol/kg
      }
    }

    if (sumIonMolality <= 0.0) {
      return 1.0; // Pure water, osmotic coefficient = 1
    }

    // Robinson & Stokes definition: phi = -ln(a_w) / (M_w * sum(m_i))
    return -Math.log(waterActivity) / (molarMassWater * sumIonMolality);
  }

  /** {@inheritDoc} */
  @Override
  public double getMeanIonicActivity(int comp1, int comp2) {
    double act1 = 0.0;
    double act2 = 0.0;
    int watNumb = 0;
    // double vminus = 0.0, vplus = 0.0;

    for (int j = 0; j < this.numberOfComponents; j++) {
      if (getComponent(j).getComponentName().equals("water")) {
        watNumb = j;
      }
    }

    act1 = Math.pow(getActivityCoefficient(comp1, watNumb), Math.abs(getComponent(comp2).getIonicCharge()));
    act2 = Math.pow(getActivityCoefficient(comp2, watNumb), Math.abs(getComponent(comp1).getIonicCharge()));
    return Math.pow(act1 * act2,
        1.0 / (Math.abs(getComponent(comp1).getIonicCharge()) + Math.abs(getComponent(comp2).getIonicCharge())));
  }

  /** {@inheritDoc} */
  @Override
  public double getGibbsEnergy() {
    // Flash and phase-identification code compares Gibbs energies at init level 1; it must not
    // re-initialise the phase through the caloric getters.
    boolean previous = caloricInitInProgress;
    caloricInitInProgress = true;
    try {
      return getEnthalpy() - temperature * getEntropy();
    } finally {
      caloricInitInProgress = previous;
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getHelmholtzEnergy() {
    return getInternalEnergy() - temperature * getEntropy();
  }

  /** {@inheritDoc} */
  @Override
  public final double getMolarMass() {
    double tempVar = 0;
    for (int i = 0; i < numberOfComponents; i++) {
      tempVar += componentArray[i].getx() * componentArray[i].getMolarMass();
    }
    return tempVar;
  }

  /** {@inheritDoc} */
  @Override
  public double getMolarMass(String unit) {
    double refMolarMass = getMolarMass();
    double conversionFactor = 1.0;
    switch (unit) {
    case "kg/mol":
      conversionFactor = 1.0;
      break;
    case "g/mol":
    case "gr/mol":
    case "kg/kmol":
      conversionFactor = 1000.0;
      break;
    case "lbm/lbmol":
      conversionFactor = 1000.0;
      break;
    default:
      throw new RuntimeException("unit not supported " + unit);
    }
    return refMolarMass * conversionFactor;
  }

  /** {@inheritDoc} */
  @Override
  public double getJouleThomsonCoefficient(String unit) {
    double JTcoef = getJouleThomsonCoefficient();
    double conversionFactor = 1.0;
    switch (unit) {
    case "K/bar":
      conversionFactor = 1.0;
      break;
    case "C/bar":
      conversionFactor = 1.0;
      break;
    case "K/Pa":
      conversionFactor = 1.0e-5;
      break;
    case "F/psi":
      conversionFactor = 1.8 * 1.0 / 14.503773773;
      break;
    default:
      throw new RuntimeException("unit not supported " + unit);
    }
    return JTcoef * conversionFactor;
  }

  /** {@inheritDoc} */
  @Override
  public double getJouleThomsonCoefficient() {
    throw new UnsupportedOperationException("Unimplemented method 'getJouleThomsonCoefficient'");
  }

  /** {@inheritDoc} */
  @Override
  public double getDensity() {
    return 1.0 / getMolarVolume() * getMolarMass() * 1.0e5;
  }

  /** {@inheritDoc} */
  @Override
  public double getDensity(String unit) {
    double refDensity = getPhysicalProperties().getDensity(); // density in kg/m3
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

  /** {@inheritDoc} */
  @Override
  public double getWaterDensity(String unit) {
    Water water = new Water(getPhysicalProperties());
    double refDensity = water.calcDensity();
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

  /** {@inheritDoc} */
  @Override
  public double getdPdrho() {
    throw new UnsupportedOperationException("Unimplemented method 'getdPdrho'");
  }

  /** {@inheritDoc} */
  @Override
  public double getdrhodP() {
    throw new UnsupportedOperationException("Unimplemented method 'getdrhodP'");
  }

  /** {@inheritDoc} */
  @Override
  public double getdrhodT() {
    throw new UnsupportedOperationException("Unimplemented method 'getdrhodT'");
  }

  /** {@inheritDoc} */
  @Override
  public double getdrhodN() {
    throw new UnsupportedOperationException("Unimplemented method 'getdrhodN'");
  }

  /** {@inheritDoc} */
  @Override
  public MixingRuleTypeInterface getMixingRuleType() {
    return mixingRuleType;
  }

  /**
   * calcDiElectricConstant.
   *
   * @param temperature a double
   * @return a double
   */
  public double calcDiElectricConstant(double temperature) {
    double tempVar = 0;
    for (int i = 0; i < numberOfComponents; i++) {
      tempVar += componentArray[i].getNumberOfMolesInPhase() * componentArray[i].getDielectricConstant(temperature);
    }
    return tempVar / numberOfMolesInPhase;
  }

  /**
   * calcDiElectricConstantdT.
   *
   * @param temperature a double
   * @return a double
   */
  public double calcDiElectricConstantdT(double temperature) {
    double tempVar = 0;
    for (int i = 0; i < numberOfComponents; i++) {
      tempVar += componentArray[i].getNumberOfMolesInPhase() * componentArray[i].getDielectricConstantdT(temperature);
    }
    return tempVar / numberOfMolesInPhase;
  }

  /**
   * calcDiElectricConstantdTdT.
   *
   * @param temperature a double
   * @return a double
   */
  public double calcDiElectricConstantdTdT(double temperature) {
    double tempVar = 0;
    for (int i = 0; i < numberOfComponents; i++) {
      tempVar += componentArray[i].getNumberOfMolesInPhase() * componentArray[i].getDielectricConstantdTdT(temperature);
    }
    return tempVar / numberOfMolesInPhase;
  }

  /**
   * Getter for the field <code>diElectricConstant</code>.
   *
   * @return a double
   */
  public final double getDielectricConstant() {
    return diElectricConstant;
  }

  /** {@inheritDoc} */
  @Override
  public double getdPdTVn() {
    throw new UnsupportedOperationException("Unimplemented method 'getdPdTVn'");
  }

  /** {@inheritDoc} */
  @Override
  public double getdPdVTn() {
    throw new UnsupportedOperationException("Unimplemented method 'getdPdVTn'");
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Default uses activity-based pH since NeqSim's chemical reaction equilibrium constants are defined on the mole
   * fraction scale.
   * </p>
   */
  @Override
  public double getpH() {
    return getpH("activity");
  }

  /** {@inheritDoc} */
  @Override
  public double getpH(String method) {
    // pH is only meaningful for aqueous phases
    if (!getPhaseTypeName().equals("aqueous")) {
      logger.debug("getpH called on non-aqueous phase ({}), returning NaN", getPhaseTypeName());
      return Double.NaN;
    }
    if (method.equalsIgnoreCase("acidgas")) {
      return getpH_acidGasDissociation();
    }
    if (method.equalsIgnoreCase("molarity")) {
      return getpH_molarity();
    }
    if (method.equalsIgnoreCase("molality")) {
      return getpH_molality();
    }
    if (method.equalsIgnoreCase("activity")) {
    }
    // Default to activity (consistent with mole fraction-based equilibrium
    // constants)
    return getpH_activity();
  }

  /**
   * Calculate pH based on molarity (mol/L) with molarity-scale activity coefficient.
   *
   * @return pH value: -log10(gamma_c * [H3O+]) where [H3O+] is in mol/L
   */
  private double getpH_molarity() {
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getName().equals("H3O+")) {
        initPhysicalProperties();
        double h3oMoles = componentArray[i].getNumberOfMolesInPhase();
        double density = getPhysicalProperties().getDensity(); // kg/m3
        double molarMass = getMolarMass(); // kg/mol
        double volume = numberOfMolesInPhase * molarMass / density; // m3
        double h3oConcentration = h3oMoles / (volume * 1000.0); // mol/L (relative to c° = 1
                                                                // mol/L)
        double gammaMolarity = getActivityCoefficient(i, "molarity");
        double activity = gammaMolarity * h3oConcentration;
        if (activity <= 1e-20) {
          logger.debug("H3O+ molarity activity {} is too small for meaningful pH", activity);
          return Double.NaN;
        }
        double pH = -Math.log10(activity);
        if (pH < -2.0 || pH > 16.0) {
          logger.debug("Calculated molarity pH {} is outside realistic range [-2, 16]", pH);
          return Double.NaN;
        }
        return pH;
      }
    }
    logger.debug("no H3O+ species present; attempting acid-gas dissociation fallback");
    double fallback = tryAcidGasFallback();
    return Double.isFinite(fallback) ? fallback : 7.0;
  }

  /**
   * Calculate pH based on molality (IUPAC standard: mol H3O+ / kg water) with molality-scale activity coefficient.
   *
   * @return pH value: -log10(gamma_m * m_H3O+ / m_standard) where m_standard = 1 mol/kg
   */
  private double getpH_molality() {
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getName().equals("H3O+")) {
        int waterIndex = -1;
        if (hasComponent("water")) {
          waterIndex = getComponent("water").getComponentNumber();
        }
        if (waterIndex < 0) {
          logger.info("no water component for molality pH");
          return 7.0;
        }

        double h3oMoles = componentArray[i].getNumberOfMolesInPhase();
        double waterMoles = getComponent(waterIndex).getNumberOfMolesInPhase();
        double waterMass = waterMoles * getComponent(waterIndex).getMolarMass(); // kg

        double h3oMolality = h3oMoles / waterMass; // mol/kg (relative to m° = 1 mol/kg)
        double gammaMolality = getActivityCoefficient(i, "molality");
        double activity = gammaMolality * h3oMolality;
        if (activity <= 1e-20) {
          logger.debug("H3O+ molality activity {} is too small for meaningful pH", activity);
          return Double.NaN;
        }
        double pH = -Math.log10(activity);
        if (pH < -2.0 || pH > 16.0) {
          logger.debug("Calculated molality pH {} is outside realistic range [-2, 16]", pH);
          return Double.NaN;
        }
        return pH;
      }
    }
    logger.debug("no H3O+ species present; attempting acid-gas dissociation fallback");
    double fallback = tryAcidGasFallback();
    return Double.isFinite(fallback) ? fallback : 7.0;
  }

  /**
   * Activity of H3O+ behind the default pH.
   *
   * <p>
   * This class uses the mole fraction scale, the basis of the default reaction constants. A model with coefficients on
   * another scale must override the method.
   * </p>
   *
   * @param hydronium component index of H3O+
   * @return dimensionless activity of H3O+
   */
  protected double getHydroniumActivity(int hydronium) {
    double gamma = hasComponent("water") ? getActivityCoefficient(hydronium, getComponent("water").getComponentNumber())
        : getActivityCoefficient(hydronium);
    return componentArray[hydronium].getx() * gamma;
  }

  /**
   * Calculate pH from the activity given by {@link #getHydroniumActivity(int)}.
   *
   * @return pH value based on H3O+ activity, or NaN if result is physically unrealistic
   */
  private double getpH_activity() {
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getName().equals("H3O+")) {
        double activity = getHydroniumActivity(i);
        // Check for numerically invalid activity (essentially zero or numerical noise).
        // When the electrolyte reaction solver is unstable (e.g. at low pressure it can
        // yield near-zero or NaN H3O+), fall back to the acid-gas dissociation estimate
        // if dissolved CO2/H2S is present, rather than returning NaN.
        if (activity <= 1e-20) {
          logger.debug("H3O+ activity {} is too small for meaningful pH", activity);
          double fb = tryAcidGasFallback();
          return Double.isFinite(fb) ? fb : Double.NaN;
        }
        double pH = -Math.log10(activity);
        // Clamp to physically realistic range
        if (pH < -2.0 || pH > 16.0) {
          logger.debug("Calculated pH {} is outside realistic range [-2, 16]", pH);
          double fb = tryAcidGasFallback();
          return Double.isFinite(fb) ? fb : Double.NaN;
        }
        return pH;
      }
    }
    logger.debug("no H3O+ species present; attempting acid-gas dissociation fallback");
    double fallback = tryAcidGasFallback();
    return Double.isFinite(fallback) ? fallback : 7.0;
  }

  /**
   * Attempt an acid-gas (carbonic / hydrosulfuric acid) pH estimate.
   *
   * <p>
   * Returns a finite pH only for an aqueous phase that contains water together with dissolved CO2 and/or H2S. In all
   * other cases {@link Double#NaN} is returned so callers preserve their existing behaviour (neutral 7.0 or NaN).
   * </p>
   *
   * @return acid-gas dissociation pH, or {@link Double#NaN} if not applicable
   */
  private double tryAcidGasFallback() {
    boolean acidGasPresent = getPhaseTypeName().equals("aqueous") && hasComponent("water")
        && ((hasComponent("CO2") && getComponent("CO2").getx() > 0.0)
            || (hasComponent("H2S") && getComponent("H2S").getx() > 0.0));
    if (!acidGasPresent) {
      return Double.NaN;
    }
    return getpH_acidGasDissociation();
  }

  /**
   * Estimate the in-situ pH of an acid-gas-loaded aqueous phase from dissolved CO2 and H2S.
   *
   * <p>
   * This is a screening-level electroneutrality estimate for the case where the rigorous electrolyte chemical-reaction
   * equilibrium has not produced explicit H3O+ species (for example an electrolyte-CPA fluid flashed without
   * {@code chemicalReactionInit()}, or a case where the reaction solver is numerically unstable). It uses the
   * first-dissociation equilibria of carbonic and hydrosulfuric acid:
   * </p>
   *
   * <p>
   * CO2(aq) + H2O &#8596; H+ + HCO3-, with constant K1(CO2); and H2S(aq) &#8596; H+ + HS-, with constant K1(H2S).
   * </p>
   *
   * <p>
   * Neglecting the second dissociation steps and assuming charge balance dominated by the bicarbonate/bisulfide
   * conjugate bases, the proton concentration follows [H+] = sqrt(K1(CO2)&middot;C_CO2 + K1(H2S)&middot;C_H2S + Kw),
   * where C are aqueous molar concentrations (mol/L). For CO2-saturated water at ambient conditions this reproduces the
   * textbook value of pH &#8776; 3.9. The estimate ignores alkalinity from other ions (bicarbonate buffering, dissolved
   * salts) and is intended for acid-gas corrosion screening, not buffered-brine speciation.
   * </p>
   *
   * @return estimated pH, or {@link Double#NaN} if it cannot be evaluated
   */
  private double getpH_acidGasDissociation() {
    if (!hasComponent("water")) {
      return Double.NaN;
    }
    double temperature = getTemperature();
    double kw = waterIonProduct(temperature);
    double co2x = (hasComponent("CO2") && getComponent("CO2").getx() > 0.0) ? getComponent("CO2").getx() : 0.0;
    double h2sx = (hasComponent("H2S") && getComponent("H2S").getx() > 0.0) ? getComponent("H2S").getx() : 0.0;
    if (co2x <= 0.0 && h2sx <= 0.0) {
      // Neutral water: pH from the water ion product only.
      return -Math.log10(Math.sqrt(kw));
    }
    initPhysicalProperties();
    double density = getPhysicalProperties().getDensity(); // kg/m3
    double molarMass = getMolarMass(); // kg/mol
    if (!(density > 0.0) || !(molarMass > 0.0)) {
      logger.debug("acid-gas pH fallback: invalid aqueous density {} or molar mass {}", density, molarMass);
      return Double.NaN;
    }
    double totalMolarity = density / molarMass / 1000.0; // mol/L of aqueous solution
    double cCO2 = co2x * totalMolarity;
    double cH2S = h2sx * totalMolarity;
    double ka1CO2 = firstDissociationConstantCO2(temperature);
    double ka1H2S = firstDissociationConstantH2S(temperature);
    double hPlus = Math.sqrt(ka1CO2 * cCO2 + ka1H2S * cH2S + kw);
    if (!(hPlus > 0.0)) {
      return Double.NaN;
    }
    double pH = -Math.log10(hPlus);
    if (pH < -2.0 || pH > 16.0) {
      logger.debug("acid-gas pH fallback {} is outside realistic range [-2, 16]", pH);
      return Double.NaN;
    }
    return pH;
  }

  /** {@inheritDoc} */
  @Override
  public double getpHwithAlkalinity(double alkalinityEqPerLitre) {
    if (!getPhaseTypeName().equals("aqueous")) {
      logger.debug("getpHwithAlkalinity called on non-aqueous phase ({}), returning NaN", getPhaseTypeName());
      return Double.NaN;
    }
    return getpH_carbonateBuffered(alkalinityEqPerLitre);
  }

  /**
   * Estimate the in-situ pH of a carbonate/sulfide aqueous phase that carries a net alkalinity (buffered brine).
   *
   * <p>
   * This extends {@link #getpH_acidGasDissociation()} from the unbuffered acid-gas case to a water that also carries a
   * net alkalinity - for example produced water with bicarbonate hardness, or scrubber water dosed with an alkaline H2S
   * scavenger (a triazine/amine base). Such a base raises the water pH from the acidic acid-gas value into the neutral
   * to alkaline band where carbonate (CaCO3) scaling occurs, which the pure acid-gas estimate cannot reproduce.
   * </p>
   *
   * <p>
   * Charge balance for the carbonic/hydrosulfuric acid system, with alkalinity defined as the net proton-acceptor
   * excess Alk = [HCO3-] + [HS-] + [OH-] - [H+] and the conjugate bases from the first dissociation equilibria, gives
   * Alk = S/[H+] - [H+] with S = K1(CO2)&middot;C_CO2 + K1(H2S)&middot;C_H2S + Kw. Solving the resulting quadratic:
   * [H+] = (-Alk + sqrt(Alk^2 + 4&middot;S))/2. At {@code alkalinity = 0} this reduces exactly to the unbuffered
   * acid-gas estimate [H+] = sqrt(S); a positive alkalinity (net base, e.g. scavenger dosing) raises the pH, and a
   * negative alkalinity (net strong acid, e.g. an acidifying pH regulator such as formic acid) lowers it.
   * </p>
   *
   * <p>
   * This is a screening-level estimate: it uses the flashed CO2/H2S mole fractions as the free-acid concentrations,
   * neglects the second dissociation steps (CO3--, S--) and ion-pairing, and treats alkalinity as an externally
   * supplied equivalent concentration rather than resolving explicit base speciation. Intended for scale/corrosion
   * screening, not rigorous buffered-brine speciation.
   * </p>
   *
   * @param alkalinityEqPerLitre net alkalinity of the aqueous phase [equivalents per litre]; positive for a net base
   * (raises pH), negative for a net strong acid (lowers pH), zero for the unbuffered acid-gas case
   * @return estimated buffered pH, or {@link Double#NaN} if it cannot be evaluated
   */
  private double getpH_carbonateBuffered(double alkalinityEqPerLitre) {
    if (!hasComponent("water")) {
      return Double.NaN;
    }
    double temperature = getTemperature();
    double kw = waterIonProduct(temperature);
    double co2x = (hasComponent("CO2") && getComponent("CO2").getx() > 0.0) ? getComponent("CO2").getx() : 0.0;
    double h2sx = (hasComponent("H2S") && getComponent("H2S").getx() > 0.0) ? getComponent("H2S").getx() : 0.0;
    initPhysicalProperties();
    double density = getPhysicalProperties().getDensity(); // kg/m3
    double molarMass = getMolarMass(); // kg/mol
    if (!(density > 0.0) || !(molarMass > 0.0)) {
      logger.debug("carbonate-buffered pH: invalid aqueous density {} or molar mass {}", density, molarMass);
      return Double.NaN;
    }
    double totalMolarity = density / molarMass / 1000.0; // mol/L of aqueous solution
    double cCO2 = co2x * totalMolarity;
    double cH2S = h2sx * totalMolarity;
    double ka1CO2 = firstDissociationConstantCO2(temperature);
    double ka1H2S = firstDissociationConstantH2S(temperature);
    double s = ka1CO2 * cCO2 + ka1H2S * cH2S + kw; // acid-gas proton source term
    double alk = alkalinityEqPerLitre;
    // Charge balance Alk = S/[H+] - [H+] -> [H+]^2 + Alk*[H+] - S = 0
    double hPlus = 0.5 * (-alk + Math.sqrt(alk * alk + 4.0 * s));
    if (!(hPlus > 0.0)) {
      return Double.NaN;
    }
    double pH = -Math.log10(hPlus);
    if (pH < -2.0 || pH > 16.0) {
      logger.debug("carbonate-buffered pH {} is outside realistic range [-2, 16]", pH);
      return Double.NaN;
    }
    return pH;
  }

  /**
   * First apparent dissociation constant of carbonic acid, K1 for CO2(aq) + H2O &#8596; H+ + HCO3- (molarity scale,
   * mol/L), from the Plummer &amp; Busenberg (1982) correlation valid 0-90 &deg;C.
   *
   * @param temperatureK temperature in Kelvin
   * @return K1(CO2) on the molarity scale (dimensionless relative to 1 mol/L)
   */
  private double firstDissociationConstantCO2(double temperatureK) {
    double t = temperatureK;
    double log10K = -356.3094 - 0.06091964 * t + 21834.37 / t + 126.8339 * Math.log10(t) - 1684915.0 / (t * t);
    return Math.pow(10.0, log10K);
  }

  /**
   * First dissociation constant of hydrosulfuric acid, K1 for H2S(aq) &#8596; H+ + HS- (molarity scale, mol/L),
   * anchored at pK1 = 7.05 at 25 &deg;C with a van't Hoff temperature correction (&Delta;H&deg; &#8776; 22 kJ/mol).
   *
   * @param temperatureK temperature in Kelvin
   * @return K1(H2S) on the molarity scale (dimensionless relative to 1 mol/L)
   */
  private double firstDissociationConstantH2S(double temperatureK) {
    double k25 = Math.pow(10.0, -7.05);
    double dHr = 22000.0; // J/mol
    double r = 8.3145; // J/(mol K)
    return k25 * Math.exp(-dHr / r * (1.0 / temperatureK - 1.0 / 298.15));
  }

  /**
   * Ion product of water, Kw, anchored at 1.0e-14 at 25 &deg;C with a van't Hoff temperature correction (&Delta;H&deg;
   * &#8776; 55.8 kJ/mol).
   *
   * @param temperatureK temperature in Kelvin
   * @return Kw on the molarity scale
   */
  private double waterIonProduct(double temperatureK) {
    double kw25 = 1.0e-14;
    double dHr = 55810.0; // J/mol
    double r = 8.3145; // J/(mol K)
    return kw25 * Math.exp(-dHr / r * (1.0 / temperatureK - 1.0 / 298.15));
  }

  /** {@inheritDoc} */
  @Override
  public ComponentInterface getComponent(int i) {
    return componentArray[i];
  }

  /** {@inheritDoc} */
  @Override
  public ComponentInterface getComponent(String name) {
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getName().equals(name)) {
        return componentArray[i];
      }
    }
    // Only consult the synonym table once an exact database name has failed, so an exact name
    // never pays for the lookup and can never be redirected. A name the resolver considers
    // ambiguous resolves to itself and therefore still fails rather than picking a near match.
    String resolved = ComponentInterface.getComponentNameFromAlias(name);
    if (!resolved.equals(name)) {
      for (int i = 0; i < numberOfComponents; i++) {
        if (componentArray[i].getName().equals(resolved)) {
          return componentArray[i];
        }
      }
    }
    logger.error("could not find component {} in fluid, and it is not a known synonym of any "
        + "component present, returning null", name);
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public String[] getComponentNames() {
    if (componentNames == null) {
      componentNames = new String[numberOfComponents];
      for (int j = 0; j < numberOfComponents; j++) {
        componentNames[j] = componentArray[j].getComponentName();
      }
    }
    return componentNames;
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasComponent(String name, boolean normalized) {
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray != null) {
        if (normalized) {
          if (componentArray[i].getComponentName().equals(ComponentInterface.getComponentNameFromAlias(name))) {
            return true;
          }
        } else {
          if (componentArray[i].getName().equals(name)) {
            return true;
          }
        }
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public neqsim.thermo.phase.PhaseInterface getRefPhase(int index) {
    if (refPhase == null) {
      initRefPhases(false);
    }
    return refPhase[index];
  }

  /** {@inheritDoc} */
  @Override
  public neqsim.thermo.phase.PhaseInterface[] getRefPhase() {
    if (refPhase == null) {
      initRefPhases(false);
    }
    return refPhase;
  }

  /** {@inheritDoc} */
  @Override
  public void setRefPhase(int index, neqsim.thermo.phase.PhaseInterface refPhase) {
    this.refPhase[index] = refPhase;
  }

  /** {@inheritDoc} */
  @Override
  public void setRefPhase(neqsim.thermo.phase.PhaseInterface[] refPhase) {
    this.refPhase = refPhase;
  }

  /** {@inheritDoc} */
  @Override
  public void setParams(PhaseInterface phase, double[][] alpha, double[][] Dij, double[][] DijT, String[][] mixRule,
      double[][] intparam) {
  }

  /** {@inheritDoc} */
  @Override
  public final boolean useVolumeCorrection() {
    return useVolumeCorrection;
  }

  /** {@inheritDoc} */
  @Override
  public void useVolumeCorrection(boolean volcor) {
    useVolumeCorrection = volcor;
  }

  /** {@inheritDoc} */
  @Override
  public double getFugacity(int compNumb) {
    // System.out.println("fugcoef" +
    // this.getComponent(compNumb).getFugacityCoefficient());
    return this.getComponent(compNumb).getx() * this.getComponent(compNumb).getFugacityCoefficient() * pressure;
  }

  /** {@inheritDoc} */
  @Override
  public double getFugacity(String compName) {
    return this.getComponent(compName).getx() * this.getComponent(compName).getFugacityCoefficient() * pressure;
  }

  /**
   * groupTBPfractions.
   *
   * @return an array of type double
   */
  public double[] groupTBPfractions() {
    double[] TPBfrac = new double[20];

    for (int i = 0; i < getNumberOfComponents(); i++) {
      double boilpoint = getComponent(i).getNormalBoilingPoint("C");

      if (boilpoint >= 331.0) {
        TPBfrac[19] += getComponent(i).getx();
      } else if (boilpoint >= 317.0) {
        TPBfrac[18] += getComponent(i).getx();
      } else if (boilpoint >= 303.0) {
        TPBfrac[17] += getComponent(i).getx();
      } else if (boilpoint >= 287.0) {
        TPBfrac[16] += getComponent(i).getx();
      } else if (boilpoint >= 271.1) {
        TPBfrac[15] += getComponent(i).getx();
      } else if (boilpoint >= 253.9) {
        TPBfrac[14] += getComponent(i).getx();
      } else if (boilpoint >= 235.9) {
        TPBfrac[13] += getComponent(i).getx();
      } else if (boilpoint >= 216.8) {
        TPBfrac[12] += getComponent(i).getx();
      } else if (boilpoint >= 196.4) {
        TPBfrac[11] += getComponent(i).getx();
      } else if (boilpoint >= 174.6) {
        TPBfrac[10] += getComponent(i).getx();
      } else if (boilpoint >= 151.3) {
        TPBfrac[9] += getComponent(i).getx();
      } else if (boilpoint >= 126.1) {
        TPBfrac[8] += getComponent(i).getx();
      } else if (boilpoint >= 98.9) {
        TPBfrac[7] += getComponent(i).getx();
      } else if (boilpoint >= 69.2) {
        TPBfrac[6] += getComponent(i).getx();
      }
    }
    return TPBfrac;
  }

  /** {@inheritDoc} */
  @Override
  public final double getBeta() {
    return this.beta;
  }

  /** {@inheritDoc} */
  @Override
  public final void setBeta(double b) {
    if (b < 0) {
      b = phaseFractionMinimumLimit;
    }
    if (b > 1) {
      b = 1.0 - phaseFractionMinimumLimit;
    }
    this.beta = b;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isMixingRuleDefined() {
    if (mixingRuleType == null) {
      return false;
    }
    return true;
  }

  /** {@inheritDoc} */
  @Override
  public final PhaseType getType() {
    return this.pt;
  }

  /** {@inheritDoc} */
  @Override
  public final void setType(PhaseType pt) {
    this.pt = pt;
  }

  /** {@inheritDoc} */
  @Override
  public void setMolarVolume(double molarVolume) {
    this.molarVolume = molarVolume;
  }

  /** {@inheritDoc} */
  @Override
  public void calcMolarVolume(boolean test) {
    this.calcMolarVolume = test;
  }

  /** {@inheritDoc} */
  @Override
  public void setTotalVolume(double volume) {
    phaseVolume = volume;
  }

  /** {@inheritDoc} */
  @Override
  public double getTotalVolume() {
    if (constantPhaseVolume) {
      return phaseVolume;
    }
    return getMolarVolume() * getNumberOfMolesInPhase();
  }

  /** {@inheritDoc} */
  @Override
  public double getVolume() {
    return getTotalVolume();
  }

  /** {@inheritDoc} */
  @Override
  public double getVolume(String unit) {
    double conversionFactor = 1.0;
    switch (unit) {
    case "m3":
      conversionFactor = 1.0;
      break;
    case "litre":
      conversionFactor = 1000.0;
      break;
    default:
      throw new RuntimeException("unit not supported " + unit);
    }
    return conversionFactor * getVolume() / 1.0e5;
  }

  /** {@inheritDoc} */
  @Override
  public double getCorrectedVolume() {
    return getMolarMass() / getPhysicalProperties().getDensity() * getNumberOfMolesInPhase();
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasPlusFraction() {
    for (int i = 0; i < numberOfComponents; i++) {
      if (getComponent(i).isIsPlusFraction()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasTBPFraction() {
    for (int i = 0; i < numberOfComponents; i++) {
      if (getComponent(i).isIsTBPfraction()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isConstantPhaseVolume() {
    return constantPhaseVolume;
  }

  /** {@inheritDoc} */
  @Override
  public void setConstantPhaseVolume(boolean constantPhaseVolume) {
    this.constantPhaseVolume = constantPhaseVolume;
  }

  /** {@inheritDoc} */
  @Override
  public double getMass() {
    return getMolarMass() * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public abstract double getSoundSpeed();

  /** {@inheritDoc} */
  @Override
  public double getSoundSpeed(String unit) {
    double refVel = getSoundSpeed();
    double conversionFactor = 1.0;
    switch (unit) {
    case "m/s":
    case "m/sec":
      conversionFactor = 1.0;
      break;
    case "km/hr":
      conversionFactor = 3.6;
      break;
    case "ft/sec":
      conversionFactor = 3.280839895;
      break;
    default:
      throw new RuntimeException("unit not supported " + unit);
    }
    return refVel * conversionFactor;
  }

  /** {@inheritDoc} */
  @Override
  public ComponentInterface getComponentWithIndex(int index) {
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getIndex() == index) {
        return componentArray[i];
      }
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public double getWtFraction(SystemInterface system) {
    return getBeta() * getMolarMass() / system.getMolarMass();
  }

  /** {@inheritDoc} */
  @Override
  public double getMoleFraction() {
    return beta;
  }

  /** {@inheritDoc} */
  @Override
  public void setInitType(int initType) {
    this.initType = initType;
  }

  /**
   * Makes sure the temperature and pressure derivatives behind the caloric properties belong to the current state.
   *
   * <p>
   * A TP flash leaves the phases at init level 1 (fugacities only). The derivatives that enthalpy, entropy, Cp and Cv
   * are built from are then still those of the last init(2) or init(3) call, which may have been made at another
   * temperature, pressure or composition. Reading a caloric property at that point silently returned a value for the
   * old state (for example an aqueous CPA Cp of 9.1 kJ/kgK instead of 3.9 kJ/kgK). When this phase is at init level 1
   * and holds material, it is re-initialised here at level 2 for its current temperature, pressure, composition and
   * phase fraction, which is what {@code system.init(2)} does for each phase. Init levels 0, 2 and 3 are left as they
   * are.
   * </p>
   */
  protected void ensureCaloricDerivatives() {
    boolean hasMaterial = numberOfMolesInPhase > 0.0 && beta > 0.0;
    boolean finiteState = Double.isFinite(beta) && Double.isFinite(numberOfMolesInPhase);
    if (initType != 1 || caloricInitInProgress || !hasMaterial || !finiteState) {
      return;
    }
    if (caloricStateMatchesStamp()) {
      return;
    }
    caloricInitInProgress = true;
    try {
      init(numberOfMolesInPhase / beta, numberOfComponents, 2, getType(), beta);
    } catch (RuntimeException ex) {
      logger.debug("Lazy init(2) for a caloric property failed, keeping current derivatives: {}", ex.getMessage());
    } finally {
      caloricInitInProgress = false;
    }
  }

  /** Records the state at which the temperature and pressure derivatives are calculated. */
  private void stampCaloricState() {
    double sx = 0.0;
    double sxx = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      double x = componentArray[i].getx();
      sx += x * (i + 1);
      sxx += x * x * (i + 7);
    }
    stampT = temperature;
    stampP = pressure;
    stampN = numberOfMolesInPhase;
    stampSx = sx;
    stampSxx = sxx;
    caloricStamped = true;
  }

  /**
   * Checks whether the phase is still at the state of the last init(2) or init(3) call.
   *
   * @return true if the stored derivatives belong to the current state of the phase
   */
  private boolean caloricStateMatchesStamp() {
    if (!caloricStamped || Double.compare(stampT, temperature) != 0 || Double.compare(stampP, pressure) != 0
        || Double.compare(stampN, numberOfMolesInPhase) != 0) {
      return false;
    }
    double sx = 0.0;
    double sxx = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      double x = componentArray[i].getx();
      sx += x * (i + 1);
      sxx += x * x * (i + 7);
    }
    return Double.compare(stampSx, sx) == 0 && Double.compare(stampSxx, sxx) == 0;
  }

  /** {@inheritDoc} */
  @Override
  public double getWtFractionOfWaxFormingComponents() {
    double wtFrac = 0.0;

    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].isWaxFormer()) {
        wtFrac += componentArray[i].getx() * componentArray[i].getMolarMass() / getMolarMass();
      }
    }
    return wtFrac;
  }

  /** {@inheritDoc} */
  @Override
  public double getDensity_GERG2008() {
    neqsim.thermo.util.gerg.NeqSimGERG2008 test = new neqsim.thermo.util.gerg.NeqSimGERG2008(this);
    return test.getDensity();
  }

  /** {@inheritDoc} */
  @Override
  public double getDensity_EOSCG() {
    neqsim.thermo.util.gerg.NeqSimEOSCG test = new neqsim.thermo.util.gerg.NeqSimEOSCG(this);
    return test.getDensity();
  }

  /** {@inheritDoc} */
  @Override
  public double[] getProperties_GERG2008() {
    neqsim.thermo.util.gerg.NeqSimGERG2008 test = new neqsim.thermo.util.gerg.NeqSimGERG2008(this);
    return test.propertiesGERG();
  }

  /** {@inheritDoc} */
  @Override
  public double[] getProperties_EOSCG() {
    neqsim.thermo.util.gerg.NeqSimEOSCG test = new neqsim.thermo.util.gerg.NeqSimEOSCG(this);
    return test.propertiesEOSCG();
  }

  /** {@inheritDoc} */
  @Override
  public doubleW[] getAlpha0_GERG2008() {
    neqsim.thermo.util.gerg.NeqSimGERG2008 test = new neqsim.thermo.util.gerg.NeqSimGERG2008(this);
    return test.getAlpha0_GERG2008();
  }

  /** {@inheritDoc} */
  @Override
  public doubleW[] getAlpha0_EOSCG() {
    neqsim.thermo.util.gerg.NeqSimEOSCG test = new neqsim.thermo.util.gerg.NeqSimEOSCG(this);
    return test.getAlpha0_EOSCG();
  }

  /** {@inheritDoc} */
  @Override
  public doubleW[][] getAlphares_GERG2008() {
    neqsim.thermo.util.gerg.NeqSimGERG2008 test = new neqsim.thermo.util.gerg.NeqSimGERG2008(this);
    return test.getAlphares_GERG2008();
  }

  /** {@inheritDoc} */
  @Override
  public doubleW[][] getAlphares_EOSCG() {
    neqsim.thermo.util.gerg.NeqSimEOSCG test = new neqsim.thermo.util.gerg.NeqSimEOSCG(this);
    return test.getAlphares_EOSCG();
  }

  /** {@inheritDoc} */
  @Override
  public double getDensity_Vega() {
    neqsim.thermo.util.Vega.NeqSimVega test = new neqsim.thermo.util.Vega.NeqSimVega(this);
    return test.getDensity();
  }

  /** {@inheritDoc} */
  @Override
  public double[] getProperties_Vega() {
    neqsim.thermo.util.Vega.NeqSimVega test = new neqsim.thermo.util.Vega.NeqSimVega(this);
    return test.propertiesVega();
  }

  /** {@inheritDoc} */
  @Override
  public doubleW[] getAlpha0_Vega() {
    neqsim.thermo.util.Vega.NeqSimVega test = new neqsim.thermo.util.Vega.NeqSimVega(this);
    return test.getAlpha0_Vega();
  }

  /** {@inheritDoc} */
  @Override
  public doubleW[][] getAlphares_Vega() {
    neqsim.thermo.util.Vega.NeqSimVega test = new neqsim.thermo.util.Vega.NeqSimVega(this);
    return test.getAlphares_Vega();
  }

  /** {@inheritDoc} */
  @Override
  public double getDensity_Leachman(String hydrogenType) {
    neqsim.thermo.util.leachman.NeqSimLeachman test = new neqsim.thermo.util.leachman.NeqSimLeachman(this,
        hydrogenType);
    return test.getDensity();
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * If no hydrogenType is specified it checks the component name and chooses the correct hydrogen. Checks for other
   * components in the phase and throws an exception if the phase is not pure.
   * </p>
   */
  @Override
  public double getDensity_Leachman() {
    // Check that the phase contains exactly one component
    if (this.getNumberOfComponents() != 1) {
      StringBuilder compNames = new StringBuilder();
      for (int i = 0; i < this.getNumberOfComponents(); i++) {
        compNames.append(this.getComponent(i).getComponentName());
        if (i < this.getNumberOfComponents() - 1) {
          compNames.append(", ");
        }
      }
      throw new IllegalArgumentException(
          "Leachman model only works for pure hydrogen streams. Found components: " + compNames.toString());
    }

    // Retrieve the component name from the current phase
    String compName = this.getComponent(0).getComponentName();

    // Check the component type and choose the correct hydrogen type
    if (compName.equalsIgnoreCase("para-hydrogen")) {
      return getDensity_Leachman("para");
    } else if (compName.equalsIgnoreCase("ortho-hydrogen")) {
      return getDensity_Leachman("ortho");
    } else if (compName.equalsIgnoreCase("hydrogen")) {
      return getDensity_Leachman("normal");
    } else {
      throw new IllegalArgumentException("Leachman model only works for hydrogen. Found: " + compName);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double[] getProperties_Leachman(String hydrogenType) {
    neqsim.thermo.util.leachman.NeqSimLeachman test = new neqsim.thermo.util.leachman.NeqSimLeachman(this,
        hydrogenType);
    return test.propertiesLeachman();
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * If no hydrogentype is specified it checks the component name and chooses the correct hydrogen. Checks for other
   * components in the phase and throws an exception if the phase is not pure.
   * </p>
   */
  @Override
  public double[] getProperties_Leachman() {
    // Check that the phase contains exactly one component
    if (this.getNumberOfComponents() != 1) {
      StringBuilder compNames = new StringBuilder();
      for (int i = 0; i < this.getNumberOfComponents(); i++) {
        compNames.append(this.getComponent(i).getComponentName());
        if (i < this.getNumberOfComponents() - 1) {
          compNames.append(", ");
        }
      }
      throw new IllegalArgumentException(
          "Leachman model only works for pure hydrogen streams. Found components: " + compNames.toString());
    }

    // Retrieve the component name from the current phase
    String compName = this.getComponent(0).getComponentName();

    // Check the component type and choose the correct hydrogen type
    if (compName.equalsIgnoreCase("para-hydrogen")) {
      return getProperties_Leachman("para");
    } else if (compName.equalsIgnoreCase("ortho-hydrogen")) {
      return getProperties_Leachman("ortho");
    } else if (compName.equalsIgnoreCase("hydrogen")) {
      return getProperties_Leachman("normal");
    } else {
      throw new IllegalArgumentException("Leachman model only works for hydrogen. Found: " + compName);
    }
  }

  /** {@inheritDoc} */
  @Override
  public doubleW[] getAlpha0_Leachman(String hydrogenType) {
    neqsim.thermo.util.leachman.NeqSimLeachman test = new neqsim.thermo.util.leachman.NeqSimLeachman(this,
        hydrogenType);
    return test.getAlpha0_Leachman();
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * If no hydrogentype is specified it checks the component name and chooses the correct hydrogen. Checks for other
   * components in the phase and throws an exception if the phase is not pure.
   * </p>
   */
  @Override
  public doubleW[] getAlpha0_Leachman() {
    // Check that the phase contains exactly one component
    if (this.getNumberOfComponents() != 1) {
      StringBuilder compNames = new StringBuilder();
      for (int i = 0; i < this.getNumberOfComponents(); i++) {
        compNames.append(this.getComponent(i).getComponentName());
        if (i < this.getNumberOfComponents() - 1) {
          compNames.append(", ");
        }
      }
      throw new IllegalArgumentException(
          "Leachman model only works for pure hydrogen streams. Found components: " + compNames.toString());
    }

    // Retrieve the component name from the current phase
    String compName = this.getComponent(0).getComponentName();

    // Check the component type and choose the correct hydrogen type
    if (compName.equalsIgnoreCase("para-hydrogen")) {
      return getAlpha0_Leachman("para");
    } else if (compName.equalsIgnoreCase("ortho-hydrogen")) {
      return getAlpha0_Leachman("ortho");
    } else if (compName.equalsIgnoreCase("hydrogen")) {
      return getAlpha0_Leachman("normal");
    } else {
      throw new IllegalArgumentException("Leachman model only works for hydrogen. Found: " + compName);
    }
  }

  /** {@inheritDoc} */
  @Override
  public doubleW[][] getAlphares_Leachman(String hydrogenType) {
    neqsim.thermo.util.leachman.NeqSimLeachman test = new neqsim.thermo.util.leachman.NeqSimLeachman(this,
        hydrogenType);
    return test.getAlphares_Leachman();
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * If no hydrogentype is specified it checks the component name and chooses the correct hydrogen. Checks for other
   * components in the phase and throws an exception if the phase is not pure.
   * </p>
   */
  @Override
  public doubleW[][] getAlphares_Leachman() {
    // Check that the phase contains exactly one component
    if (this.getNumberOfComponents() != 1) {
      StringBuilder compNames = new StringBuilder();
      for (int i = 0; i < this.getNumberOfComponents(); i++) {
        compNames.append(this.getComponent(i).getComponentName());
        if (i < this.getNumberOfComponents() - 1) {
          compNames.append(", ");
        }
      }
      throw new IllegalArgumentException(
          "Leachman model only works for pure hydrogen streams. Found components: " + compNames.toString());
    }

    // Retrieve the component name from the current phase
    String compName = this.getComponent(0).getComponentName();

    // Check the component type and choose the correct hydrogen type
    if (compName.equalsIgnoreCase("para-hydrogen")) {
      return getAlphares_Leachman("para");
    } else if (compName.equalsIgnoreCase("ortho-hydrogen")) {
      return getAlphares_Leachman("ortho");
    } else if (compName.equalsIgnoreCase("hydrogen")) {
      return getAlphares_Leachman("normal");
    } else {
      throw new IllegalArgumentException("Leachman model only works for hydrogen. Found: " + compName);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getDensity_AGA8() {
    neqsim.thermo.util.gerg.NeqSimAGA8Detail test = new neqsim.thermo.util.gerg.NeqSimAGA8Detail(this);
    return test.getDensity();
  }

  /** {@inheritDoc} */
  @Override
  public double getFlowRate(String flowunit) {
    if (flowunit.equals("kg/sec")) {
      return numberOfMolesInPhase * getMolarMass();
    } else if (flowunit.equals("kg/min")) {
      return numberOfMolesInPhase * getMolarMass() * 60.0;
    } else if (flowunit.equals("kg/hr")) {
      return numberOfMolesInPhase * getMolarMass() * 3600.0;
    } else if (flowunit.equals("m3/sec") || flowunit.equals("Am3/sec")) {
      initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      return numberOfMolesInPhase * getMolarMass() / getDensity("kg/m3");
    } else if (flowunit.equals("m3/min") || flowunit.equals("Am3/min")) {
      initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      return numberOfMolesInPhase * getMolarMass() / getDensity("kg/m3") * 60.0;
    } else if (flowunit.equals("m3/hr") || flowunit.equals("Am3/hr")) {
      initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      return numberOfMolesInPhase * getMolarMass() / getDensity("kg/m3") * 3600.0;
    } else if (flowunit.equals("ft3/sec")) {
      initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      return numberOfMolesInPhase * getMolarMass() / getDensity("kg/m3") * Math.pow(3.2808399, 3);
    } else if (flowunit.equals("mole/sec") || flowunit.equals("mol/sec")) {
      return numberOfMolesInPhase;
    } else if (flowunit.equals("mole/min") || flowunit.equals("mol/min")) {
      return numberOfMolesInPhase * 60.0;
    } else if (flowunit.equals("mole/hr") || flowunit.equals("mol/hr")) {
      return numberOfMolesInPhase * 3600.0;
    } else if (flowunit.equals("kmole/sec") || flowunit.equals("kmol/sec")) {
      return numberOfMolesInPhase / 1000.0;
    } else if (flowunit.equals("kmole/min") || flowunit.equals("kmol/min")) {
      return numberOfMolesInPhase * 60.0 / 1000.0;
    } else if (flowunit.equals("kmole/hr") || flowunit.equals("kmol/hr")) {
      return numberOfMolesInPhase * 3600.0 / 1000.0;
    } else if (flowunit.equals("kmole/day") || flowunit.equals("kmol/day")) {
      return numberOfMolesInPhase * 3600.0 * 24.0 / 1000.0;
    } else if (flowunit.equals("Sm3/sec")) {
      return numberOfMolesInPhase * ThermodynamicConstantsInterface.R
          * ThermodynamicConstantsInterface.standardStateTemperature / ThermodynamicConstantsInterface.atm;
    } else if (flowunit.equals("Sm3/hr")) {
      return numberOfMolesInPhase * 3600.0 * ThermodynamicConstantsInterface.R
          * ThermodynamicConstantsInterface.standardStateTemperature / ThermodynamicConstantsInterface.atm;
    } else if (flowunit.equals("Sm3/day")) {
      return numberOfMolesInPhase * 3600.0 * 24.0 * ThermodynamicConstantsInterface.R
          * ThermodynamicConstantsInterface.standardStateTemperature / ThermodynamicConstantsInterface.atm;
    } else if (flowunit.equals("MSm3/day")) {
      return numberOfMolesInPhase * 3600.0 * 24.0 * ThermodynamicConstantsInterface.R
          * ThermodynamicConstantsInterface.standardStateTemperature / ThermodynamicConstantsInterface.atm / 1.0e6;
    } else if (flowunit.equals("lbmole/hr") || flowunit.equals("lbmol/hr")) {
      return numberOfMolesInPhase * 3600.0 / 1000.0 * 2.20462262;
    } else if (flowunit.equals("lb/hr")) {
      return numberOfMolesInPhase * getMolarMass() * 3600.0 * 2.20462262;
    } else if (flowunit.equals("barrel/day") || flowunit.equals("bbl/day")) {
      return numberOfMolesInPhase * getMolarMass() * 3600.0 * 24.0 * 2.20462262 * 0.068;
    } else {
      throw new RuntimeException("failed.. unit: " + flowunit + " not supported. Supported units: kg/sec, kg/min, "
          + "kg/hr, m3/sec, Am3/sec, m3/min, Am3/min, m3/hr, Am3/hr, ft3/sec, Sm3/sec, Sm3/hr, Sm3/day, MSm3/day, "
          + "mole/sec, mol/sec, mole/min, mol/min, mole/hr, mol/hr, kmole/sec, kmol/sec, "
          + "kmole/min, kmol/min, kmole/hr, kmol/hr, kmole/day, kmol/day, lbmole/hr, "
          + "lbmol/hr, lb/hr, barrel/day, bbl/day");
    }
  }

  /**
   * Getter for the field <code>thermoPropertyModelName</code>.
   *
   * @return a {@link java.lang.String} object
   */
  public String getThermoPropertyModelName() {
    return thermoPropertyModelName;
  }

  /** {@inheritDoc} */
  @Override
  public double getCompressibilityX() {
    return getTemperature() / getTotalVolume() * getdPdTVn() / getdPdVTn();
  }

  /** {@inheritDoc} */
  @Override
  public double getCompressibilityY() {
    return getPressure() / getTotalVolume() * 1.0 / getdPdVTn();
  }

  /** {@inheritDoc} */
  @Override
  public double getIsothermalCompressibility() {
    return -1.0 / getTotalVolume() * 1.0 / getdPdVTn();
  }

  /** {@inheritDoc} */
  @Override
  public double getIsobaricThermalExpansivity() {
    return getIsothermalCompressibility() * getdPdTVn();
  }

  /** {@inheritDoc} */
  @Override
  public String getModelName() {
    return thermoPropertyModelName;
  }

  /** {@inheritDoc} */
  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (obj == null || getClass() != obj.getClass()) {
      return false;
    }
    Phase other = (Phase) obj;
    if (numberOfComponents != other.numberOfComponents) {
      return false;
    }
    if (Double.compare(temperature, other.temperature) != 0) {
      return false;
    }
    if (Double.compare(pressure, other.pressure) != 0) {
      return false;
    }
    if (Double.compare(numberOfMolesInPhase, other.numberOfMolesInPhase) != 0) {
      return false;
    }
    if (Double.compare(beta, other.beta) != 0) {
      return false;
    }
    if (pt != other.pt) {
      return false;
    }
    for (ComponentInterface c : this.getComponents()) {
      if (c == null) {
        continue;
      }
      boolean found = false;
      for (int j = 0; j < other.numberOfComponents; j++) {
        if (other.componentArray[j] != null && c.equals(other.componentArray[j])) {
          found = true;
          break;
        }
      }
      if (!found) {
        return false;
      }
    }
    return true;
  }
}

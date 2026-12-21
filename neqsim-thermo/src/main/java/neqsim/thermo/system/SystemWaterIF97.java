package neqsim.thermo.system;

import neqsim.physicalproperties.system.PhysicalPropertyModel;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseHydrate;
import neqsim.thermo.phase.PhasePureComponentSolid;
import neqsim.thermo.phase.PhaseWaterIAPWS;
import neqsim.thermo.util.steam.Iapws_if97;
import neqsim.util.exception.IsNaNException;

/**
 * Thermodynamic system using the IAPWS-IF97 reference model for water.
 *
 * @author esol
 */
public class SystemWaterIF97 extends SystemEos {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /**
   * Default constructor setting 298.15 K and 1.0 bara.
   */
  public SystemWaterIF97() {
    this(298.15, 1.0, false);
  }

  /**
   * Create a system with specified temperature and pressure.
   *
   * @param T temperature in K
   * @param P pressure in bara
   */
  public SystemWaterIF97(double T, double P) {
    this(T, P, false);
  }

  /**
   * Create a system with temperature, pressure and optional solid phase check.
   *
   * @param T a double
   * @param P a double
   * @param checkForSolids a boolean
   */
  public SystemWaterIF97(double T, double P, boolean checkForSolids) {
    super(T, P, checkForSolids);
    modelName = "IAPWS-IF97";

    for (int i = 0; i < numberOfPhases; i++) {
      phaseArray[i] = new PhaseWaterIAPWS();
      phaseArray[i].setTemperature(T);
      phaseArray[i].setPressure(P);
    }

    if (solidPhaseCheck) {
      setNumberOfPhases(5);
      phaseArray[numberOfPhases - 1] = new PhasePureComponentSolid();
      phaseArray[numberOfPhases - 1].setTemperature(T);
      phaseArray[numberOfPhases - 1].setPressure(P);
      phaseArray[numberOfPhases - 1].setRefPhase(phaseArray[1].getRefPhase());
    }

    if (hydrateCheck) {
      phaseArray[numberOfPhases - 1] = new PhaseHydrate();
      phaseArray[numberOfPhases - 1].setTemperature(T);
      phaseArray[numberOfPhases - 1].setPressure(P);
      phaseArray[numberOfPhases - 1].setRefPhase(phaseArray[1].getRefPhase());
    }
    addComponent("water", 1.0);
    setPhysicalPropertyModel(PhysicalPropertyModel.WATER);
    commonInitialization();
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public SystemWaterIF97 clone() {
    SystemWaterIF97 cloned = null;
    try {
      cloned = (SystemWaterIF97) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning of SystemWaterIF97 failed", ex);
      throw new IllegalStateException("Unable to complete clone of SystemWaterIF97", ex);
    }
    return cloned;
  }

  /**
   * Common initialisation of flags.
   */
  public void commonInitialization() {
    setImplementedCompositionDeriativesofFugacity(false);
    setImplementedPressureDeriativesofFugacity(false);
    setImplementedTemperatureDeriativesofFugacity(false);
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String componentName, double moles) {
    componentName = ComponentInterface.getComponentNameFromAlias(componentName);
    if (!"water".equals(componentName)) {
      throw new RuntimeException("SystemWaterIF97 supports only water");
    }
    super.addComponent(componentName, moles);
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(ComponentInterface inComponent) {
    String name = ComponentInterface.getComponentNameFromAlias(inComponent.getComponentName());
    if (!"water".equals(name)) {
      throw new RuntimeException("SystemWaterIF97 supports only water");
    }
    super.addComponent(inComponent);
  }

  /**
   * A fresh pure-water system already has a known molar mass before init(0) populates overall fractions. The PH and PS
   * mass-specific overloads need it to convert their targets to J and J/K.
   *
   * @return molar mass in kg/mol
   */
  @Override
  public double getMolarMass() {
    return getNumberOfComponents() == 1 ? getComponent(0).getMolarMass() : super.getMolarMass();
  }

  /** {@inheritDoc} */
  @Override
  public boolean tryDirectBubblePoint(boolean fixedTemperature) throws IsNaNException {
    if (this instanceof SystemSeawater || getNumberOfComponents() != 1 || !(getPhase(0) instanceof PhaseWaterIAPWS)
        || ((PhaseWaterIAPWS) getPhase(0)).getSalinity() > 0.0) {
      return false;
    }
    // The compact model can initialize saturated liquid in Region 1, but does not implement Region 3.
    double lower = fixedTemperature ? 273.15 : 10.0 * Iapws_if97.psat_t(273.15);
    double upper = fixedTemperature ? 623.15 : 10.0 * Iapws_if97.psat_t(623.15);
    double input = fixedTemperature ? getTemperature() : getPressure();
    if (!Double.isFinite(input) || input < lower || input > upper) {
      throw new IsNaNException("SystemWaterIF97", "tryDirectBubblePoint",
          "IF97 saturated liquid requires " + lower + " to " + upper + (fixedTemperature ? " K" : " bara"));
    }
    if (fixedTemperature) {
      setPressure(10.0 * Iapws_if97.psat_t(input));
    } else {
      // Keep inverse roundoff at either endpoint inside the supported interval.
      setTemperature(Math.max(273.15, Math.min(623.15, Iapws_if97.tsat_p(input / 10.0))));
    }
    init(0);
    setNumberOfPhases(1);
    setBeta(0, 1.0);
    init(3);
    return true;
  }
}

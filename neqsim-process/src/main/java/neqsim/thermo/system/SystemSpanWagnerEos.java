package neqsim.thermo.system;

import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhasePureComponentSolid;
import neqsim.thermo.phase.PhaseSpanWagnerEos;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.util.spanwagner.NeqSimSpanWagner;
import neqsim.util.exception.IsNaNException;

/**
 * Thermodynamic system using the Span-Wagner reference equation for CO2.
 *
 * @author esol
 */
public class SystemSpanWagnerEos extends SystemEos {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for SystemSpanWagnerEos.
   */
  public SystemSpanWagnerEos() {
    this(298.15, 1.0, false);
  }

  /**
   * Constructor for SystemSpanWagnerEos.
   *
   * @param T a double
   * @param P a double
   */
  public SystemSpanWagnerEos(double T, double P) {
    this(T, P, false);
  }

  /**
   * Constructor for SystemSpanWagnerEos.
   *
   * @param T a double
   * @param P a double
   * @param checkForSolids a boolean
   */
  public SystemSpanWagnerEos(double T, double P, boolean checkForSolids) {
    super(T, P, checkForSolids);
    modelName = "Span-Wagner";
    for (int i = 0; i < numberOfPhases; i++) {
      phaseArray[i] = new PhaseSpanWagnerEos();
      phaseArray[i].setTemperature(T);
      phaseArray[i].setPressure(P);
      phaseArray[i].setType(phaseType[i]);
    }
    if (solidPhaseCheck) {
      setNumberOfPhases(4);
      phaseArray[numberOfPhases - 1] = new PhasePureComponentSolid();
      phaseArray[numberOfPhases - 1].setTemperature(T);
      phaseArray[numberOfPhases - 1].setPressure(P);
      phaseArray[numberOfPhases - 1].setRefPhase(phaseArray[1].getRefPhase());
    }
    this.useVolumeCorrection(false);
    addComponent("CO2", 1.0);
    commonInitialization();
  }

  /**
   * Use the same vapor-pressure ancillary as the CO2 phase selector (Span and Wagner, 1996, doi:10.1063/1.555991). The
   * ancillary is an independent fit to the coexistence curve.
   *
   * At fixed pressure invert the same monotonic ancillary, so the returned temperature and pressure select the same two
   * density roots. The independent ancillary is not a separate equal-fugacity solver.
   *
   * @param fixedTemperature true to calculate pressure at specified temperature, false to calculate temperature
   * @return true when the direct saturation relation was used
   * @throws IsNaNException outside the vapor-liquid range or if the two density roots are unresolved
   */
  @Override
  public boolean tryDirectBubblePoint(boolean fixedTemperature) throws IsNaNException {
    if (!fixedTemperature) {
      setTemperature(saturationTemperature(getPressure()));
    }
    double temperature = getTemperature();
    // The ancillary clamps out-of-range input to its end points. A clamped value is not a bubble pressure.
    if (!(temperature >= 216.592 && temperature < 304.1282)) {
      throw new IsNaNException(this, "tryDirectBubblePoint", "CO2 requires 216.592 K <= T < 304.1282 K");
    }
    setPressure(NeqSimSpanWagner.getSaturationPressure(temperature) / 1.0e5);
    init(0);
    setBeta(1.0e-10);
    getPhase(0).getComponent(0).setK(1.0);
    getPhase(1).getComponent(0).setK(1.0);
    init(1);
    PhaseInterface vapor = getPhase(0);
    PhaseInterface liquid = getPhase(1);
    if (!(vapor.getZ() - liquid.getZ() > 1.0e-8 && validSaturationRoot(vapor) && validSaturationRoot(liquid))) {
      throw new IsNaNException(this, "tryDirectBubblePoint", "Could not resolve two Span-Wagner saturation roots");
    }
    return true;
  }

  /**
   * Invert the existing Span-Wagner vapor-pressure ancillary. Both ends are model limits; no saturation state is
   * returned outside the liquid-vapor range.
   *
   * @param pressureBara requested absolute pressure in bar
   * @return saturated temperature in K
   * @throws IsNaNException for pressure outside the saturation range
   */
  private double saturationTemperature(double pressureBara) throws IsNaNException {
    double low = 216.592;
    double high = 304.1282;
    double minPressure = NeqSimSpanWagner.getSaturationPressure(low) / 1.0e5;
    double maxPressure = NeqSimSpanWagner.getSaturationPressure(high) / 1.0e5;
    if (!(pressureBara >= minPressure && pressureBara < maxPressure)) {
      throw new IsNaNException(this, "saturationTemperature", "Pressure is outside the CO2 vapor-liquid range");
    }
    for (int iteration = 0; iteration < 64; iteration++) {
      double middle = 0.5 * (low + high);
      if (middle == low || middle == high) {
        break;
      }
      double pressure = NeqSimSpanWagner.getSaturationPressure(middle) / 1.0e5;
      if (pressure == pressureBara) {
        return middle;
      }
      if (pressure < pressureBara) {
        low = middle;
      } else {
        high = middle;
      }
    }
    // Both roots are selected at the ancillary pressure of the returned temperature.
    double lowError = Math.abs(NeqSimSpanWagner.getSaturationPressure(low) / 1.0e5 - pressureBara);
    double highError = Math.abs(NeqSimSpanWagner.getSaturationPressure(high) / 1.0e5 - pressureBara);
    return lowError <= highError ? low : high;
  }

  /**
   * Require mechanical stability and pressure closure using the Span-Wagner gas constant and the internal molar volume
   * unit of 1e-5 m3/mol, so ZRT/V is in bara.
   *
   * @param phase initialized saturation phase
   * @return whether the density iteration found a physical pressure root
   */
  private boolean validSaturationRoot(PhaseInterface phase) {
    double pressureBara = phase.getZ() * 8.31451 * getTemperature() / phase.getMolarVolume();
    return phase.getZ() > 0.0 && phase.getdPdVTn() < 0.0
        && Math.abs(pressureBara - getPressure()) <= 1.0e-8 * getPressure();
  }

  /** {@inheritDoc} */
  @Override
  public SystemSpanWagnerEos clone() {
    return (SystemSpanWagnerEos) super.clone();
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String componentName, double moles) {
    componentName = ComponentInterface.getComponentNameFromAlias(componentName);
    if (!"CO2".equals(componentName)) {
      throw new RuntimeException("SystemSpanWagnerEos supports only CO2");
    }
    super.addComponent(componentName, moles);
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(ComponentInterface inComponent) {
    String name = ComponentInterface.getComponentNameFromAlias(inComponent.getComponentName());
    if (!"CO2".equals(name)) {
      throw new RuntimeException("SystemSpanWagnerEos supports only CO2");
    }
    super.addComponent(inComponent);
  }

  /**
   * Perform common initialisation tasks.
   */
  public void commonInitialization() {
    setImplementedCompositionDeriativesofFugacity(false);
    setImplementedPressureDeriativesofFugacity(false);
    setImplementedTemperatureDeriativesofFugacity(false);
  }
}

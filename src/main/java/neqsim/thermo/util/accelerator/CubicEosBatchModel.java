package neqsim.thermo.util.accelerator;

import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermInterface;
import neqsim.thermo.mixingrule.EosMixingRuleType;
import neqsim.thermo.phase.PhaseEosInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePrEos;
import neqsim.thermo.phase.PhaseSrkEos;
import neqsim.thermo.system.SystemInterface;

/**
 * Flat-array description of an SRK or PR mixture for the batch kernels in {@link CubicEosKernels}.
 *
 * <p>
 * The parameters are copied from an initialised NeqSim fluid, so the batch kernels use exactly the component constants,
 * alpha-function slopes and binary interaction parameters of that fluid. Only the model the kernels implement is
 * accepted: the SRK or PR equation of state with the classic mixing rule (number 2) and the standard alpha function.
 * Other fluids are rejected with an {@link UnsupportedOperationException}; use the ordinary NeqSim flash for those.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class CubicEosBatchModel {
  /** Temperatures at which the alpha function of the fluid is compared with the kernel formula [K]. */
  private static final double[] PROBE_TEMPERATURES = {180.0, 320.0, 650.0};

  /** The number of components. */
  private final int components;

  /** The component names. */
  private final String[] names;

  /** The mixture parameter array in the {@link CubicEosKernels} layout. */
  private final double[] par;

  /** The binary interaction parameters, row by row. */
  private final double[] kij;

  /** The normalised overall mole fractions of the source fluid. */
  private final double[] feed;

  /** The caloric parameter array in the {@link CubicEosKernels} layout, or null when properties are unsupported. */
  private final double[] cal;

  /** Why phase properties cannot be calculated, or null when they can. */
  private final String propertiesReason;

  /**
   * Create a model from already validated arrays.
   *
   * @param names the component names
   * @param par the mixture parameter array
   * @param kij the binary interaction parameters, row by row
   * @param feed the normalised overall mole fractions
   * @param cal the caloric parameter array, or null when properties are unsupported
   * @param propertiesReason why properties are unsupported, or null
   */
  private CubicEosBatchModel(String[] names, double[] par, double[] kij, double[] feed, double[] cal,
      String propertiesReason) {
    this.components = names.length;
    this.names = names;
    this.par = par;
    this.kij = kij;
    this.feed = feed;
    this.cal = cal;
    this.propertiesReason = propertiesReason;
  }

  /**
   * Integral of the ideal-gas heat capacity polynomial of a component, without integration constant.
   *
   * @param comp the component
   * @param temperature the temperature [K]
   * @return the polynomial part of the ideal-gas enthalpy [J/mol]
   */
  private static double idealEnthalpyPolynomial(ComponentEosInterface comp, double temperature) {
    return temperature * (comp.getCpA() + temperature * (comp.getCpB() / 2.0 + temperature
        * (comp.getCpC() / 3.0 + temperature * (comp.getCpD() / 4.0 + temperature * comp.getCpE() / 5.0))));
  }

  /**
   * Copy the caloric and volume-translation parameters of a fluid.
   *
   * @param phase a phase of the fluid
   * @param cal the array receiving the parameters in the {@link CubicEosKernels} layout
   * @return null when the kernels reproduce the ideal-gas enthalpy of every component, otherwise the reason they do not
   */
  private static String fillCaloricParameters(PhaseInterface phase, double[] cal) {
    int n = phase.getNumberOfComponents();
    boolean volumeCorrection = phase.useVolumeCorrection();
    for (int i = 0; i < n; i++) {
      ComponentEosInterface comp = (ComponentEosInterface) phase.getComponent(i);
      cal[CubicEosKernels.CAL_CPA * n + i] = comp.getCpA();
      cal[CubicEosKernels.CAL_CPB * n + i] = comp.getCpB();
      cal[CubicEosKernels.CAL_CPC * n + i] = comp.getCpC();
      cal[CubicEosKernels.CAL_CPD * n + i] = comp.getCpD();
      cal[CubicEosKernels.CAL_CPE * n + i] = comp.getCpE();
      double reference = comp.getHID(PROBE_TEMPERATURES[1]) - idealEnthalpyPolynomial(comp, PROBE_TEMPERATURES[1]);
      cal[CubicEosKernels.CAL_HREF * n + i] = reference;
      cal[CubicEosKernels.CAL_MOLAR_MASS * n + i] = comp.getMolarMass();
      cal[CubicEosKernels.CAL_VOLUME_SHIFT * n + i] = volumeCorrection ? comp.getVolumeCorrection() : 0.0;
      cal[CubicEosKernels.CAL_VOLUME_SHIFT_T * n + i] = volumeCorrection ? comp.getVolumeCorrectionT() : 0.0;
      for (double temperature : PROBE_TEMPERATURES) {
        double expected = comp.getHID(temperature);
        double actual = reference + idealEnthalpyPolynomial(comp, temperature);
        if (!(Math.abs(actual - expected) <= 1.0e-9 * Math.max(1.0, Math.abs(expected)))) {
          return "component " + comp.getComponentName() + " does not use the polynomial ideal-gas enthalpy";
        }
      }
      if (!(comp.getMolarMass() > 0.0)) {
        return "component " + comp.getComponentName() + " has no molar mass";
      }
    }
    return null;
  }

  /**
   * Explain why a fluid cannot be used with the batch kernels.
   *
   * @param system the fluid to check
   * @return null when the fluid is supported, otherwise the reason it is not
   */
  public static String unsupportedReason(SystemInterface system) {
    if (system == null) {
      return "no fluid given";
    }
    PhaseInterface phase = system.getPhase(0);
    if (phase.getClass() != PhaseSrkEos.class && phase.getClass() != PhasePrEos.class) {
      return "only the SRK and PR equations of state are supported, not " + phase.getClass().getSimpleName();
    }
    if (phase.getMixingRuleType() != EosMixingRuleType.CLASSIC) {
      return "only the classic mixing rule (2) is supported, not " + phase.getMixingRuleType();
    }
    int n = phase.getNumberOfComponents();
    if (n < 1) {
      return "the fluid has no components";
    }
    for (int i = 0; i < n; i++) {
      if (!(phase.getComponent(i) instanceof ComponentEosInterface)) {
        return "component " + phase.getComponent(i).getComponentName() + " is not a cubic EOS component";
      }
      ComponentEosInterface comp = (ComponentEosInterface) phase.getComponent(i);
      AttractiveTermInterface term = comp.getAttractiveTerm();
      double tc = comp.getTC();
      double ac = comp.geta();
      if (!(tc > 0.0 && comp.getPC() > 0.0 && ac > 0.0 && comp.getb() > 0.0)) {
        return "component " + comp.getComponentName() + " has no usable critical properties";
      }
      for (double temperature : PROBE_TEMPERATURES) {
        double alpha = 1.0 + term.getm() * (1.0 - Math.sqrt(temperature / tc));
        double expected = ac * alpha * alpha;
        if (Math.abs(term.aT(temperature) - expected) > 1.0e-9 * Math.abs(expected)) {
          return "component " + comp.getComponentName() + " does not use the standard alpha function";
        }
      }
    }
    return null;
  }

  /**
   * Tell whether a fluid can be used with the batch kernels.
   *
   * @param system the fluid to check
   * @return true when {@link #fromSystem(SystemInterface)} accepts the fluid
   */
  public static boolean isSupported(SystemInterface system) {
    return unsupportedReason(system) == null;
  }

  /**
   * Copy the equation-of-state parameters of a NeqSim fluid.
   *
   * @param system an SRK or PR fluid with the classic mixing rule set
   * @return the batch model of the fluid
   * @throws UnsupportedOperationException if the fluid uses a model the batch kernels do not implement
   */
  public static CubicEosBatchModel fromSystem(SystemInterface system) {
    String reason = unsupportedReason(system);
    if (reason != null) {
      throw new UnsupportedOperationException("Fluid not supported by the batch flash kernels: " + reason);
    }
    PhaseInterface phase = system.getPhase(0);
    int n = phase.getNumberOfComponents();
    String[] names = new String[n];
    double[] par = new double[CubicEosKernels.PAR_BLOCKS * n + 2];
    double[] kij = new double[n * n];
    double[] feed = new double[n];
    double sum = 0.0;
    for (int i = 0; i < n; i++) {
      ComponentEosInterface comp = (ComponentEosInterface) phase.getComponent(i);
      names[i] = comp.getComponentName();
      par[CubicEosKernels.PAR_TC * n + i] = comp.getTC();
      par[CubicEosKernels.PAR_PC * n + i] = comp.getPC();
      par[CubicEosKernels.PAR_OMEGA * n + i] = comp.getAcentricFactor();
      par[CubicEosKernels.PAR_AC * n + i] = comp.geta();
      par[CubicEosKernels.PAR_B * n + i] = comp.getb();
      par[CubicEosKernels.PAR_M * n + i] = comp.getAttractiveTerm().getm();
      feed[i] = Math.max(0.0, comp.getNumberOfmoles());
      sum += feed[i];
      for (int j = 0; j < n; j++) {
        kij[i * n + j] = ((PhaseEosInterface) phase).getEosMixingRule().getBinaryInteractionParameter(i, j);
      }
    }
    for (int i = 0; i < n; i++) {
      feed[i] = sum > 0.0 ? feed[i] / sum : 1.0 / n;
    }
    double[] delta = ((ComponentEosInterface) phase.getComponent(0)).getDeltaEosParameters();
    par[CubicEosKernels.PAR_BLOCKS * n] = delta[0];
    par[CubicEosKernels.PAR_BLOCKS * n + 1] = delta[1];
    double[] cal = new double[CubicEosKernels.CAL_BLOCKS * n];
    String propertiesReason = fillCaloricParameters(phase, cal);
    return new CubicEosBatchModel(names, par, kij, feed, propertiesReason == null ? cal : null, propertiesReason);
  }

  /**
   * Get the number of components.
   *
   * @return the number of components
   */
  public int getNumberOfComponents() {
    return components;
  }

  /**
   * Get the name of a component.
   *
   * @param index the component index
   * @return the component name
   */
  public String getComponentName(int index) {
    return names[index];
  }

  /**
   * Get a copy of the normalised overall mole fractions of the source fluid.
   *
   * @return the feed mole fractions
   */
  public double[] getFeed() {
    return feed.clone();
  }

  /**
   * Get a copy of the mixture parameter array in the {@link CubicEosKernels} layout.
   *
   * @return the parameter array
   */
  public double[] getParameters() {
    return par.clone();
  }

  /**
   * Get a copy of the binary interaction parameters, row by row.
   *
   * @return the interaction parameters
   */
  public double[] getInteractionParameters() {
    return kij.clone();
  }

  /**
   * Tell whether density, enthalpy, heat capacities and speed of sound can be calculated for this fluid.
   *
   * @return true when {@code flashWithProperties} is available
   */
  public boolean supportsProperties() {
    return cal != null;
  }

  /**
   * Explain why phase properties cannot be calculated.
   *
   * @return null when properties are supported, otherwise the reason they are not
   */
  public String getPropertiesUnsupportedReason() {
    return propertiesReason;
  }

  /**
   * Internal access to the caloric parameter array without copying.
   *
   * @return the caloric parameters, or null when properties are unsupported; callers must not modify them
   */
  double[] cal() {
    return cal;
  }

  /**
   * Internal access to the parameter array without copying.
   *
   * @return the parameter array; callers must not modify it
   */
  double[] par() {
    return par;
  }

  /**
   * Internal access to the interaction parameters without copying.
   *
   * @return the interaction parameters; callers must not modify them
   */
  double[] kij() {
    return kij;
  }

  /**
   * Internal access to the feed without copying.
   *
   * @return the feed mole fractions; callers must not modify them
   */
  double[] feed() {
    return feed;
  }
}

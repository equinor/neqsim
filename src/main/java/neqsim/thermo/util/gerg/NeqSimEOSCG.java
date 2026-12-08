package neqsim.thermo.util.gerg;

import java.util.Arrays;
import org.netlib.util.StringW;
import org.netlib.util.doubleW;
import org.netlib.util.intW;
import neqsim.thermo.phase.PhaseGERG2008Eos;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;

/**
 * Wrapper for calling the EOS-CG multi-fluid model using the GERG-2008 API.
 *
 * <p>
 * This class provides a wrapper around the EOS-CG (Equation of State for Combustion Gases) multi-fluid model. The
 * initialised EOS-CG kernels are cached to avoid expensive re-initialization on every call, which significantly
 * improves performance for applications that make repeated property calculations.
 * </p>
 *
 * <p>
 * <b>Thread safety and model ownership.</b> An EOS-CG kernel keeps mutable coefficient caches and the last pressure
 * slope. The cache therefore holds one initialised kernel per thread, and every calculation resolves the kernel on the
 * thread that performs it. Wrappers owned by different threads can run at the same time, for example in
 * {@code ProcessSystem.runParallel()}, and give the same results as serial runs. Each thread that uses EOS-CG holds its
 * own kernel for as long as the thread lives, so long-lived pools keep their kernels.
 * </p>
 *
 * <p>
 * The wrapper itself, its phase and its fluid are not thread-safe: do not share one {@code NeqSimEOSCG} or one fluid
 * between threads; {@code clone()} the fluid per worker instead. A kernel passed explicitly to the package-private
 * constructor is owned by the caller and is not confined to a thread.
 * </p>
 *
 * @author esol
 * @version $Id: $Id
 */
public class NeqSimEOSCG {
  /** Each thread owns the kernel's mutable coefficient caches and pressure slope. */
  private static volatile ThreadLocal<EOSCG> models = ThreadLocal.withInitial(NeqSimEOSCG::createModel);

  double[] normalizedComposition = new double[28 + 1];
  double[] notNormalizedComposition = new double[28 + 1];
  PhaseInterface phase = null;
  private final EOSCG kernelOverride;

  /**
   * Default constructor.
   */
  public NeqSimEOSCG() {
    kernelOverride = null;
  }

  /**
   * Constructor with phase.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public NeqSimEOSCG(PhaseInterface phase) {
    this(phase, null);
  }

  /**
   * Construct a wrapper with an optional explicitly owned kernel.
   *
   * @param phase thermodynamic phase
   * @param kernelOverride explicit kernel, or null to use the worker's default kernel
   */
  NeqSimEOSCG(PhaseInterface phase, EOSCG kernelOverride) {
    this.kernelOverride = kernelOverride;
    setPhase(phase);
  }

  /**
   * Initialize an EOS-CG kernel for a worker.
   *
   * @return initialized kernel
   */
  private static EOSCG createModel() {
    EOSCG model = new EOSCG();
    model.setup();
    return model;
  }

  /**
   * Resolve the kernel for the current worker or the instance override.
   *
   * @return EOS-CG kernel
   */
  private EOSCG kernel() {
    return kernelOverride == null ? models.get() : kernelOverride;
  }

  /**
   * Clear cached EOS-CG kernels.
   *
   * <p>
   * Existing wrappers stay usable: the next calculation on each thread builds and initialises a fresh kernel. A kernel
   * passed explicitly to a wrapper is not affected.
   * </p>
   */
  public static void clearCache() {
    models = ThreadLocal.withInitial(NeqSimEOSCG::createModel);
  }

  public double getMolarDensity(PhaseInterface phase) {
    this.setPhase(phase);
    return getMolarDensity();
  }

  public double getDensity(PhaseInterface phase) {
    this.setPhase(phase);
    return getMolarDensity() * phase.getMolarMass() * 1000.0;
  }

  public double getDensity() {
    return getMolarDensity() * phase.getMolarMass() * 1000.0;
  }

  public double getPressure() {
    return getPressure(getMolarDensity());
  }

  /**
   * Calculate pressure at a specified molar density.
   *
   * @param molarDensityMolPerL molar density in mol/L
   * @return pressure in kPa
   * @throws IllegalArgumentException if the density is not finite and positive
   */
  public double getPressure(double molarDensityMolPerL) {
    if (!Double.isFinite(molarDensityMolPerL) || molarDensityMolPerL <= 0.0) {
      throw new IllegalArgumentException("Molar density must be finite and positive");
    }
    doubleW P = new doubleW(0.0);
    doubleW Z = new doubleW(0.0);
    kernel().pressure(phase.getTemperature(), molarDensityMolPerL, normalizedComposition, P, Z);
    return P.val;
  }

  public double getMolarMass() {
    doubleW mm = new doubleW(0.0);
    kernel().molarMass(normalizedComposition, mm);
    return mm.val / 1.0e3;
  }

  public double getMolarDensity() {
    return getMolarDensity(phase.getType());
  }

  /**
   * Get the molar-density root associated with a requested phase type.
   *
   * @param phaseType phase type selecting the vapor or liquid density root
   * @return molar density in mol/L
   * @throws IllegalStateException if the requested density root cannot be found
   */
  public double getMolarDensity(PhaseType phaseType) {
    boolean liquidRoot = phaseType == PhaseType.LIQUID || phaseType == PhaseType.OIL || phaseType == PhaseType.AQUEOUS;
    int flag = liquidRoot ? 2 : 0;
    intW ierr = new intW(0);
    StringW herr = new StringW("");
    doubleW D = new doubleW(0.0);
    double pressure = phase.getPressure() * 1.0e2;
    EOSCG model = kernel();
    if (liquidRoot) {
      doubleW calculatedPressure = new doubleW(0.0);
      doubleW compressibility = new doubleW(0.0);
      boolean envelope = phase instanceof PhaseGERG2008Eos && ((PhaseGERG2008Eos) phase).isPhaseEnvelopeCalculation();
      double liquidDensity = ReferenceEosLiquidDensitySolver.solve(pressure, density -> {
        model.pressure(phase.getTemperature(), density, normalizedComposition, calculatedPressure, compressibility);
        return calculatedPressure.val;
      }, envelope ? null : model::pressureSlope);
      if (Double.isFinite(liquidDensity)) {
        return liquidDensity;
      }
    }
    model.density(flag, phase.getTemperature(), pressure, normalizedComposition, D, ierr, herr);
    if (ierr.val != 0 || !Double.isFinite(D.val) || D.val <= 0.0) {
      throw new IllegalStateException("EOS-CG density calculation failed for phase type " + phaseType + " at "
          + phase.getTemperature() + " K and " + phase.getPressure() + " bar: " + herr.val);
    }
    return D.val;
  }

  public double[] getProperties(PhaseInterface phase, String[] properties) {
    double[] allProperties = propertiesEOSCG();
    double[] returnProperties = new double[properties.length];

    for (int i = 0; i < properties.length; i++) {
      switch (properties[i]) {
      case "density":
        returnProperties[i] = allProperties[0];
        break;
      case "Cp":
        returnProperties[i] = allProperties[1];
        break;
      case "Cv":
        returnProperties[i] = allProperties[2];
        break;
      case "soundSpeed":
        returnProperties[i] = allProperties[3];
        break;
      default:
        break;
      }
    }
    return returnProperties;
  }

  public double[] propertiesEOSCG() {
    return propertiesEOSCG(getMolarDensity());
  }

  /**
   * Fluid number of a phase component in the EOS-CG kernel.
   *
   * @param component component index in the phase
   * @return fluid number from 1, or 0 for a component that the model has no fluid for
   */
  private int fluidNumber(int component) {
    switch (phase.getComponent(component).getComponentName()) {
    case "methane":
      return 1;
    case "nitrogen":
      return 2;
    case "CO2":
      return 3;
    case "ethane":
      return 4;
    case "propane":
      return 5;
    case "i-butane":
      return 6;
    case "n-butane":
      return 7;
    case "i-pentane":
      return 8;
    case "n-pentane":
      return 9;
    case "n-hexane":
      return 10;
    case "n-heptane":
      return 11;
    case "n-octane":
      return 12;
    case "n-nonane":
      return 13;
    case "nC10":
      return 14;
    case "hydrogen":
      return 15;
    case "oxygen":
      return 16;
    case "CO":
      return 17;
    case "water":
      return 18;
    case "H2S":
      return 19;
    case "helium":
      return 20;
    case "argon":
      return 21;
    case "SO2":
      return 22;
    case "ammonia":
      return 23;
    case "chlorine":
      return 24;
    case "HCl":
    case "hydrochloric acid":
      return 25;
    case "MEA":
      return 26;
    case "DEA":
      return 27;
    case "MDEA":
    case "methyldiethanolamine":
    case "methyl diethanolamine":
      return 28;
    default:
      // Other components are lumped with the normal alkane of the nearest molar mass above propane.
      double molarMass = phase.getComponent(component).getMolarMass();
      if (molarMass > 44.096759796142 / 1000.0 && molarMass < 58.1236991882324 / 1000.0) {
        return 7;
      } else if (molarMass > 58.1236991882324 / 1000.0 && molarMass < 72.15064 / 1000.0) {
        return 8;
      } else if (molarMass > 72.15064 / 1000.0 && molarMass < 86.2 / 1000.0) {
        return 10;
      } else if (molarMass > 86.2 / 1000.0 && molarMass < 100.204498291016 / 1000.0) {
        return 11;
      } else if (molarMass > 100.204498291016 / 1000.0 && molarMass < 107.0 / 1000.0) {
        return 12;
      } else if (molarMass > 107.0 / 1000.0 && molarMass < 121.0 / 1000.0) {
        return 13;
      } else if (molarMass > 121.0 / 1000.0) {
        return 14;
      }
      return 0;
    }
  }

  /**
   * Calculate EOS-CG properties at a specified molar density without solving a pressure-density root.
   *
   * @param molarDensityMolPerL molar density in mol/L
   * @return property vector in the native EOS-CG units
   * @throws IllegalArgumentException if the density is not finite and positive
   */
  public double[] propertiesEOSCG(double molarDensityMolPerL) {
    if (!Double.isFinite(molarDensityMolPerL) || molarDensityMolPerL <= 0.0) {
      throw new IllegalArgumentException("Molar density must be finite and positive");
    }
    doubleW p = new doubleW(0.0);
    doubleW z = new doubleW(0.0);
    doubleW dpdd = new doubleW(0.0);
    doubleW d2pdd2 = new doubleW(0.0);
    doubleW d2pdtd = new doubleW(0.0);
    doubleW dpdt = new doubleW(0.0);
    doubleW u = new doubleW(0.0);
    doubleW h = new doubleW(0.0);
    doubleW s = new doubleW(0.0);
    doubleW cv = new doubleW(0.0);
    doubleW cp = new doubleW(0.0);
    doubleW w = new doubleW(0.0);
    doubleW g = new doubleW(0.0);
    doubleW jt = new doubleW(0.0);
    doubleW kappa = new doubleW(0.0);
    doubleW A = new doubleW(0.0);
    kernel().properties(phase.getTemperature(), molarDensityMolPerL, normalizedComposition, p, z, dpdd, d2pdd2, d2pdtd,
        dpdt, u, h, s, cv, cp, w, g, jt, kappa, A);
    return new double[] {p.val, z.val, dpdd.val, d2pdd2.val, d2pdtd.val, dpdt.val, u.val, h.val, s.val, cv.val, cp.val,
        w.val, g.val, jt.val, kappa.val};
  }

  public void setPhase(PhaseInterface phase) {
    this.phase = phase;
    Arrays.fill(notNormalizedComposition, 0.0);
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      int fluid = fluidNumber(i);
      if (fluid > 0) {
        notNormalizedComposition[fluid] += phase.getComponent(i).getx();
      }
    }
    normalizeComposition();
  }

  /**
   * Analytical derivatives of the residual Helmholtz energy with respect to the mole numbers of the phase components,
   * at constant temperature and volume.
   *
   * @param temperature temperature in K
   * @param molarDensity molar density in mol/L
   * @return derivatives in phase component order, for the mole numbers of the phase
   */
  public MultiFluidResidualDerivatives getResidualDerivatives(double temperature, double molarDensity) {
    int components = phase.getNumberOfComponents();
    int[] fluid = new int[components];
    double[] moles = new double[components];
    double phaseMoles = phase.getNumberOfMolesInPhase();
    if (!(phaseMoles > 0.0)) {
      phaseMoles = 1.0;
    }
    for (int i = 0; i < components; i++) {
      fluid[i] = fluidNumber(i);
      moles[i] = phase.getComponent(i).getx() * phaseMoles;
    }
    return MultiFluidResidualDerivatives.evaluate(kernel().multiFluidKernel(), temperature, molarDensity, fluid, moles);
  }

  public void normalizeComposition() {
    double result = 0;
    for (double value : notNormalizedComposition) {
      result += value;
    }
    if (result < 1.0e-30) {
      Arrays.fill(normalizedComposition, 0.0);
      return;
    }
    for (int k = 0; k < normalizedComposition.length; k++) {
      normalizedComposition[k] = notNormalizedComposition[k] / result;
    }
  }

  public doubleW[] getAlpha0_EOSCG() {
    return getAlpha0_EOSCG(getMolarDensity());
  }

  /**
   * Calculate ideal Helmholtz-energy derivatives at a specified molar density.
   *
   * @param molarDensityMolPerL molar density in mol/L
   * @return ideal Helmholtz-energy derivative vector
   */
  public doubleW[] getAlpha0_EOSCG(double molarDensityMolPerL) {
    double temperature = phase.getTemperature();
    int rows = 4;
    doubleW[] a0 = new doubleW[rows];
    for (int i = 0; i < rows; i++) {
      a0[i] = new doubleW(0.0);
    }
    kernel().alpha0(temperature, molarDensityMolPerL, normalizedComposition, a0);
    return a0;
  }

  public doubleW[][] getAlphares_EOSCG() {
    return getAlphares_EOSCG(getMolarDensity());
  }

  /**
   * Calculate residual Helmholtz-energy derivatives at a specified molar density.
   *
   * @param molarDensityMolPerL molar density in mol/L
   * @return residual Helmholtz-energy derivative matrix
   */
  public doubleW[][] getAlphares_EOSCG(double molarDensityMolPerL) {
    double temperature = phase.getTemperature();

    int rows = 4;
    int cols = 4;
    doubleW[][] ar = new doubleW[rows][cols];
    for (int i = 0; i < rows; i++) {
      for (int j = 0; j < cols; j++) {
        ar[i][j] = new doubleW(0.0);
      }
    }

    kernel().alphar(2, 3, temperature, molarDensityMolPerL, normalizedComposition, ar);
    return ar;
  }

  /**
   * Calculate the dimensionless residual Helmholtz energy at a prescribed molar density.
   *
   * <p>
   * This method is used for constant-volume composition derivatives. The composition is the normalized EOS-CG
   * composition captured from the phase supplied to this wrapper.
   * </p>
   *
   * @param temperature temperature in K
   * @param molarDensity molar density in mol/L
   * @return dimensionless residual Helmholtz energy, {@code alphaR = Ares/(nRT)}
   */
  public double getResidualHelmholtzEnergy(double temperature, double molarDensity) {
    doubleW[][] residualHelmholtz = new doubleW[4][4];
    for (int i = 0; i < residualHelmholtz.length; i++) {
      for (int j = 0; j < residualHelmholtz[i].length; j++) {
        residualHelmholtz[i][j] = new doubleW(0.0);
      }
    }
    kernel().alphar(1, 0, temperature, molarDensity, normalizedComposition, residualHelmholtz);
    return residualHelmholtz[0][0].val;
  }
}

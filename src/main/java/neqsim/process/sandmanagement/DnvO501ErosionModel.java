package neqsim.process.sandmanagement;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * Empirical sand-particle erosion models of DNV-RP-O501 "Managing sand production and erosion" (edition August 2015,
 * amended September 2025).
 *
 * <p>
 * The class implements the erosion response model (Eq. 3.1 to 3.4, 4.1 to 4.5), the bulk mixture properties (Eq. 4.6 to
 * 4.18), the sand-content relations (Eq. 4.19 and 4.20) and the component models for smooth straight pipe (4.5), welded
 * joints (4.6), pipe bends (4.7), blinded tees (4.8), reducers (4.9), intrusive erosion probes (4.10), flexible pipe
 * with interlock carcass (4.11) and the choke gallery (4.12.5). It also gives the class of erosive service of Table
 * 2-1.
 * </p>
 *
 * <p>
 * All models describe plain particle erosion by quartz sand (other agents through Table 5-2), use mixture properties
 * and assume more than 10 pipe diameters of straight upstream pipe. Closely spaced components are handled by the
 * geometry factor {@link #setGeometryFactor(double)} (Table 4-2). The model is a screening tool with an accuracy of
 * about a factor of three; detailed CFD erosion analysis is needed for complex geometry.
 * </p>
 *
 * <pre>
 * {@code
 * DnvO501ErosionModel model = new DnvO501ErosionModel();
 * model.setPipeDiameter(0.1);
 * model.setSuperficialVelocities(5.0, 10.0);
 * model.setLiquidProperties(800.0, 1.0e-3);
 * model.setGasProperties(100.0, 1.5e-5);
 * model.setParticleDiameter(250.0e-6);
 * model.setSandRateTonPerYear(0.1);
 * ErosionResult bend = model.bend(1.5); // 0.014 mm/ton, DNV-RP-O501 Sec. 4.7 example
 * }
 * </pre>
 *
 * @author NeqSim
 * @version 1.0
 */
public class DnvO501ErosionModel implements Serializable {
  private static final long serialVersionUID = 1000L;

  /** Unit conversion from m/s to mm/year (Eq. 4.24). */
  public static final double C_UNIT = 1000.0 * 3600.0 * 24.0 * 365.0;

  private static final double SECONDS_PER_YEAR = 3600.0 * 24.0 * 365.0;
  private static final double STD_PRESSURE_BARA = 1.0;
  private static final double STD_TEMPERATURE_K = 288.9;
  private static final double GAS_CONSTANT = 8314.0;
  private static final double[] CLASS_RELATIVE_POTENTIAL = {1.0, 25.0, 100.0, 500.0, 1500.0, 5000.0};

  private double pipeDiameter = 0.1;
  private double superficialGasVelocity = 0.0;
  private double superficialLiquidVelocity = 0.0;
  private double gasDensity = 100.0;
  private double liquidDensity = 800.0;
  private double gasViscosity = 1.5e-5;
  private double liquidViscosity = 1.0e-3;
  private double particleDiameter = 250.0e-6;
  private double particleDensity = ErosiveAgent.QUARTZ_SAND.getDensity();
  private ErosionMaterial material = ErosionMaterial.CARBON_STEEL;
  private ErosiveAgent agent = ErosiveAgent.QUARTZ_SAND;
  private double kOverride = Double.NaN;
  private double geometryFactor = 1.0;
  private int sandMode = 0;
  private double sandValue = 0.0;

  /**
   * Sets the internal pipe diameter.
   *
   * @param diameterM inner diameter in m
   */
  public void setPipeDiameter(double diameterM) {
    this.pipeDiameter = diameterM;
  }

  /**
   * Sets the superficial velocities of the liquid and gas phase (Eq. 4.7 and 4.8).
   *
   * @param liquidVelocity superficial liquid velocity in m/s
   * @param gasVelocity superficial gas velocity in m/s
   */
  public void setSuperficialVelocities(double liquidVelocity, double gasVelocity) {
    this.superficialLiquidVelocity = liquidVelocity;
    this.superficialGasVelocity = gasVelocity;
  }

  /**
   * Sets the liquid phase properties.
   *
   * @param density liquid density in kg/m3
   * @param viscosity dynamic liquid viscosity in kg/(m s)
   */
  public void setLiquidProperties(double density, double viscosity) {
    this.liquidDensity = density;
    this.liquidViscosity = viscosity;
  }

  /**
   * Sets the gas phase properties.
   *
   * @param density gas density in kg/m3
   * @param viscosity dynamic gas viscosity in kg/(m s)
   */
  public void setGasProperties(double density, double viscosity) {
    this.gasDensity = density;
    this.gasViscosity = viscosity;
  }

  /**
   * Sets the average (d50) particle diameter.
   *
   * @param diameterM particle diameter in m
   */
  public void setParticleDiameter(double diameterM) {
    this.particleDiameter = diameterM;
  }

  /**
   * Sets the particle mass density, overriding the default of the erosive agent.
   *
   * @param density particle density in kg/m3
   */
  public void setParticleDensity(double density) {
    this.particleDensity = density;
  }

  /**
   * Sets the target material.
   *
   * @param material the target material
   */
  public void setMaterial(ErosionMaterial material) {
    this.material = material;
  }

  /**
   * Sets the erosive agent and adopts its typical particle density.
   *
   * @param agent the erosive agent
   */
  public void setErosiveAgent(ErosiveAgent agent) {
    this.agent = agent;
    this.particleDensity = agent.getDensity();
  }

  /**
   * Overrides the material coefficient K, for example from own erosion tests.
   *
   * @param k material coefficient in (m/s)^-n, NaN to use the tabulated value
   */
  public void setMaterialCoefficientOverride(double k) {
    this.kOverride = k;
  }

  /**
   * Sets the geometry factor GF of Table 4-2.
   *
   * @param gf 1 for a single component, 2 for components in one plane closer than 10 D, 3 to 4 for components out of
   * plane
   */
  public void setGeometryFactor(double gf) {
    this.geometryFactor = gf;
  }

  /**
   * Sets the sand rate as mass flow.
   *
   * @param kgPerS sand rate in kg/s
   */
  public void setSandRateKgPerS(double kgPerS) {
    this.sandMode = 0;
    this.sandValue = kgPerS;
  }

  /**
   * Sets the sand rate in grams per second.
   *
   * @param gramPerS sand rate in g/s
   */
  public void setSandRateGramPerS(double gramPerS) {
    setSandRateKgPerS(gramPerS / 1000.0);
  }

  /**
   * Sets the sand rate in tons per year.
   *
   * @param tonPerYear sand rate in ton/year
   */
  public void setSandRateTonPerYear(double tonPerYear) {
    setSandRateKgPerS(tonPerYear * 1000.0 / SECONDS_PER_YEAR);
  }

  /**
   * Sets the sand content as mass concentration (Eq. 4.19), evaluated with the mixture mass flow.
   *
   * @param ppmW sand content in parts per million by weight
   */
  public void setSandConcentrationPpmW(double ppmW) {
    this.sandMode = 1;
    this.sandValue = ppmW;
  }

  /**
   * Sets the sand content as volume concentration (Eq. 4.20), evaluated at line conditions.
   *
   * @param ppmV sand content in parts per million by volume
   */
  public void setSandConcentrationPpmV(double ppmV) {
    this.sandMode = 2;
    this.sandValue = ppmV;
  }

  /**
   * Sets the bulk flow from the black oil model of DNV-RP-O501 Sec. 4.4.2 (Eq. 4.12 to 4.18).
   *
   * @param oilRateSm3PerDay oil rate at standard conditions in Sm3/d
   * @param waterCut water cut in Sm3/Sm3
   * @param gor gas oil ratio in Sm3/Sm3
   * @param pressureBara line pressure in bara
   * @param temperatureK line temperature in K
   * @param oilDensity oil density at standard conditions in kg/m3 (default 800)
   * @param waterDensity water density at standard conditions in kg/m3 (default 1000)
   * @param gasMolarMass gas molecular weight in kg/kmol (default 20)
   * @param gasZ gas compressibility factor at line conditions (default 0.9)
   * @param oilViscosity oil viscosity in kg/(m s)
   * @param waterViscosity water viscosity in kg/(m s)
   * @param gasViscosity gas viscosity in kg/(m s)
   */
  public void setBlackOilFlow(double oilRateSm3PerDay, double waterCut, double gor, double pressureBara,
      double temperatureK, double oilDensity, double waterDensity, double gasMolarMass, double gasZ,
      double oilViscosity, double waterViscosity, double gasViscosity) {
    double wcr = waterCut / (1.0 - waterCut);
    double gasFactor = STD_PRESSURE_BARA * temperatureK * gasZ / (pressureBara * STD_TEMPERATURE_K);
    double area = Math.PI / 4.0 * pipeDiameter * pipeDiameter;
    double qOil = oilRateSm3PerDay / 86400.0;
    this.superficialLiquidVelocity = qOil * (1.0 + wcr) / area;
    this.superficialGasVelocity = qOil * gor * gasFactor / area;
    this.liquidDensity = (oilDensity + wcr * waterDensity) / (1.0 + wcr);
    this.liquidViscosity = (oilViscosity + wcr * waterViscosity) / (1.0 + wcr);
    double gasStdDensity = STD_PRESSURE_BARA * 1.0e5 * gasMolarMass / (GAS_CONSTANT * STD_TEMPERATURE_K);
    this.gasDensity = gasStdDensity / gasFactor;
    this.gasViscosity = gasViscosity;
  }

  /**
   * Sets the bulk flow from a flashed NeqSim fluid using its rigorous phase densities, viscosities and volumetric flow
   * rates. Gas is the gas phase; oil and aqueous phases are combined as liquid with volume-weighted properties. The
   * fluid is cloned and not modified.
   *
   * @param fluid a flashed thermodynamic system with its total flow rate set
   * @param pipeDiameterM inner pipe diameter in m
   */
  public void setFromFluid(SystemInterface fluid, double pipeDiameterM) {
    this.pipeDiameter = pipeDiameterM;
    SystemInterface f = fluid.clone();
    f.initProperties();
    double qGas = 0.0;
    double qLiq = 0.0;
    double qLiqRho = 0.0;
    double qLiqMu = 0.0;
    double gasRho = this.gasDensity;
    double gasMu = this.gasViscosity;
    for (int i = 0; i < f.getNumberOfPhases(); i++) {
      PhaseInterface ph = f.getPhase(i);
      PhaseType t = ph.getType();
      double rho = ph.getDensity("kg/m3");
      double q = ph.getFlowRate("kg/sec") / rho;
      double mu = ph.getViscosity("kg/msec");
      if (t == PhaseType.GAS) {
        qGas += q;
        gasRho = rho;
        gasMu = mu;
      } else if (t == PhaseType.LIQUID || t == PhaseType.OIL || t == PhaseType.AQUEOUS) {
        qLiq += q;
        qLiqRho += q * rho;
        qLiqMu += q * mu;
      }
    }
    double area = Math.PI / 4.0 * pipeDiameterM * pipeDiameterM;
    this.superficialGasVelocity = qGas / area;
    this.superficialLiquidVelocity = qLiq / area;
    this.gasDensity = gasRho;
    this.gasViscosity = gasMu;
    if (qLiq > 0.0) {
      this.liquidDensity = qLiqRho / qLiq;
      this.liquidViscosity = qLiqMu / qLiq;
    }
  }

  /**
   * Gets the mixture velocity (Eq. 4.6).
   *
   * @return velocity in m/s
   */
  public double getMixtureVelocity() {
    return superficialLiquidVelocity + superficialGasVelocity;
  }

  /**
   * Gets the mixture density (Eq. 4.9).
   *
   * @return density in kg/m3
   */
  public double getMixtureDensity() {
    double vm = getMixtureVelocity();
    if (vm <= 0.0) {
      return liquidDensity;
    }
    return (liquidDensity * superficialLiquidVelocity + gasDensity * superficialGasVelocity) / vm;
  }

  /**
   * Gets the mixture dynamic viscosity (Eq. 4.10).
   *
   * @return viscosity in kg/(m s)
   */
  public double getMixtureViscosity() {
    double vm = getMixtureVelocity();
    if (vm <= 0.0) {
      return liquidViscosity;
    }
    return (liquidViscosity * superficialLiquidVelocity + gasViscosity * superficialGasVelocity) / vm;
  }

  /**
   * Gets the sand mass rate according to the selected input basis (Eq. 4.19, 4.20).
   *
   * @return sand rate in kg/s
   */
  public double getSandRateKgPerS() {
    double area = Math.PI / 4.0 * pipeDiameter * pipeDiameter;
    double vm = getMixtureVelocity();
    double rhoM = getMixtureDensity();
    if (sandMode == 1) {
      return rhoM * vm * area * sandValue * 1.0e-6;
    } else if (sandMode == 2) {
      return particleDensity * vm * area * sandValue * 1.0e-6;
    }
    return sandValue;
  }

  /**
   * Gets the sand content as volume concentration at line conditions.
   *
   * @return concentration in ppmV
   */
  public double getSandConcentrationPpmV() {
    double area = Math.PI / 4.0 * pipeDiameter * pipeDiameter;
    double q = getMixtureVelocity() * area;
    return q > 0.0 ? getSandRateKgPerS() / particleDensity / q * 1.0e6 : 0.0;
  }

  /**
   * Evaluates the impact angle function F(alpha) of Eq. 3.3 (ductile) or Eq. 3.4 (brittle).
   *
   * @param alphaRad impact angle in radians, 0 to pi/2
   * @param ductile true for ductile materials such as steel
   * @return F(alpha) between 0 and 1
   */
  public static double impactAngleFunction(double alphaRad, boolean ductile) {
    double a = Math.max(0.0, Math.min(Math.PI / 2.0, alphaRad));
    double f;
    if (ductile) {
      double s = Math.sin(a);
      double base = s + 7.2 * (s - s * s);
      f = 0.6 * Math.pow(Math.max(base, 0.0), 0.6) * (1.0 - Math.exp(-20.0 * a));
    } else {
      f = 2.0 * a / Math.PI;
    }
    return Math.max(0.0, Math.min(1.0, f));
  }

  /**
   * Gets the class of erosive service of a bulk velocity (Table 2-1).
   *
   * @param bulkVelocity pipework bulk flow velocity in m/s
   * @return erosion class from 1 (extremely low) to 6 (extremely high)
   */
  public static int classOfErosiveService(double bulkVelocity) {
    if (bulkVelocity < 5.0) {
      return 1;
    } else if (bulkVelocity < 10.0) {
      return 2;
    } else if (bulkVelocity < 20.0) {
      return 3;
    } else if (bulkVelocity < 30.0) {
      return 4;
    } else if (bulkVelocity < 50.0) {
      return 5;
    }
    return 6;
  }

  /**
   * Gets the relative erosion potential of an erosion class (Table 2-1).
   *
   * @param erosionClass class 1 to 6
   * @return relative erosion potential, 1 for class 1
   */
  public static double relativeErosionPotential(int erosionClass) {
    int idx = Math.max(1, Math.min(6, erosionClass)) - 1;
    return CLASS_RELATIVE_POTENTIAL[idx];
  }

  private double coefficientK() {
    return Double.isNaN(kOverride) ? material.getK() * agent.getRelativeErosion() : kOverride;
  }

  private double particleCorrectionC2() {
    double x = 1.0e6 * particleDiameter / (30.0 * Math.sqrt(getMixtureDensity()));
    return Math.min(x, 1.0);
  }

  private ErosionResult finish(String name, double perKg, double upVelocity, double bulkVelocity) {
    double mp = getSandRateKgPerS();
    ErosionResult r = new ErosionResult(name, perKg * 1.0e6, perKg * mp * C_UNIT, upVelocity, bulkVelocity, mp);
    addRangeWarnings(r);
    return r;
  }

  private void addRangeWarnings(ErosionResult r) {
    check(r, "particle diameter [mm]", particleDiameter * 1000.0, 0.02, 5.0);
    check(r, "particle density [kg/m3]", particleDensity, 2000.0, 3000.0);
    check(r, "pipe diameter [m]", pipeDiameter, 0.01, 1.0);
    check(r, "target density [kg/m3]", material.getDensity(), 1000.0, 16000.0);
    if (superficialLiquidVelocity > 0.0) {
      check(r, "superficial liquid velocity [m/s]", superficialLiquidVelocity, 0.0, 50.0);
      check(r, "liquid density [kg/m3]", liquidDensity, 200.0, 1500.0);
      check(r, "liquid viscosity [kg/ms]", liquidViscosity, 1.0e-5, 1.0e-2);
    }
    if (superficialGasVelocity > 0.0) {
      check(r, "superficial gas velocity [m/s]", superficialGasVelocity, 0.0, 200.0);
      check(r, "gas density [kg/m3]", gasDensity, 1.0, 600.0);
      check(r, "gas viscosity [kg/ms]", gasViscosity, 1.0e-6, 1.0e-4);
    }
    if (r.getSandRateKgPerS() > 0.0) {
      check(r, "particle concentration [ppmV]", getSandConcentrationPpmV(), 0.0, 500.0);
    }
    if (!agent.equals(ErosiveAgent.QUARTZ_SAND) && !material.isDuctile()) {
      r.addWarning("Relative erosion of other agents (Table 5-2) is given for steel targets only");
    }
  }

  private void check(ErosionResult r, String name, double value, double lo, double hi) {
    if (value < lo || value > hi) {
      r.addWarning(String.format("%s = %.4g outside DNV-RP-O501 Table 4-1 range [%.3g, %.3g]", name, value, lo, hi));
    }
  }

  /**
   * Calculates erosion in a smooth straight steel pipe (Sec. 4.5, Eq. 4.21 and 4.22).
   *
   * @return the erosion result
   */
  public ErosionResult straightPipe() {
    double up = getMixtureVelocity();
    double d2 = pipeDiameter * pipeDiameter;
    double rel = 8.0e-10 * Math.pow(up, 2.6) / d2;
    double annual = 2.5e-5 * Math.pow(up, 2.6) / d2 * getSandRateKgPerS();
    ErosionResult r = new ErosionResult("straight pipe", rel, annual, up, up, getSandRateKgPerS());
    addRangeWarnings(r);
    if (!material.isDuctile() || material.getK() != ErosionMaterial.CARBON_STEEL.getK()) {
      r.addWarning("Straight pipe correlation is established for steel pipe only");
    }
    return r;
  }

  /**
   * Calculates erosion on the flow facing side of a welded joint (Sec. 4.6, Eq. 4.23 to 4.26).
   *
   * @param impactAngleDeg particle impact angle between weld and flow in degrees; use 60 when unknown
   * @return the erosion result
   */
  public ErosionResult weldFlowFacing(double impactAngleDeg) {
    double alpha = Math.toRadians(impactAngleDeg);
    double up = getMixtureVelocity();
    double f = impactAngleFunction(alpha, material.isDuctile());
    double at = Math.PI * pipeDiameter * pipeDiameter / (4.0 * Math.sin(alpha));
    double c2 = particleCorrectionC2();
    double perKg = coefficientK() * f * Math.pow(up, material.getN()) / (material.getDensity() * at) * c2;
    ErosionResult r = finish("weld (flow facing)", perKg, up, up);
    r.addDetail("F_alpha", f);
    r.addDetail("C2", c2);
    r.addDetail("At_m2", at);
    return r;
  }

  /**
   * Calculates erosion on the downstream side of a welded joint (Sec. 4.6, Eq. 4.27).
   *
   * @param weldHeightM height of the internal weld reinforcement in m
   * @return the erosion result
   */
  public ErosionResult weldDownstream(double weldHeightM) {
    double up = getMixtureVelocity();
    double mp = getSandRateKgPerS();
    double perKgMmPerYear = 3.3e-2 * (7.5e-4 + weldHeightM) * Math.pow(up, 2.6) / (pipeDiameter * pipeDiameter);
    double annual = perKgMmPerYear * mp;
    double rel = perKgMmPerYear / (C_UNIT / 1.0e6);
    ErosionResult r = new ErosionResult("weld (downstream)", rel, annual, up, up, mp);
    addRangeWarnings(r);
    return r;
  }

  /**
   * Calculates erosion in a pipe bend (Sec. 4.7, Eq. 4.28 to 4.36).
   *
   * @param radiusRatio bend radius of curvature in number of pipe inner diameters (0.5 to 50)
   * @return the erosion result
   */
  public ErosionResult bend(double radiusRatio) {
    ErosionResult r = bendCore("bend", pipeDiameter, radiusRatio, getMixtureVelocity(), 2.5, geometryFactor,
        getMixtureVelocity());
    check(r, "bend radius [number of D]", radiusRatio, 0.5, 50.0);
    return r;
  }

  private ErosionResult bendCore(String name, double d, double radiusRatio, double up, double c1, double gf,
      double bulkVelocity) {
    double alpha = Math.atan(1.0 / Math.sqrt(2.0 * radiusRatio));
    double rhoM = getMixtureDensity();
    double muM = getMixtureViscosity();
    double beta = particleDensity / rhoM;
    double a = rhoM * rhoM * Math.tan(alpha) * up * d / (particleDensity * muM);
    double gammaC = 1.0 / (beta * (1.88 * Math.log(a) - 6.04));
    if (Double.isNaN(gammaC) || gammaC > 0.1 || gammaC <= 0.0) {
      gammaC = 0.1;
    }
    double gamma = particleDiameter / d;
    double g = gamma < gammaC ? gamma / gammaC : 1.0;
    double at = Math.PI * d * d / (4.0 * Math.sin(alpha));
    double f = impactAngleFunction(alpha, material.isDuctile());
    double perKg = coefficientK() * f * Math.pow(up, material.getN()) / (material.getDensity() * at) * g * c1 * gf;
    ErosionResult r = finish(name, perKg, up, bulkVelocity);
    r.addDetail("alpha_deg", Math.toDegrees(alpha));
    r.addDetail("F_alpha", f);
    r.addDetail("A_group", a);
    r.addDetail("gamma_c", gammaC);
    r.addDetail("G", g);
    r.addDetail("C1", c1);
    r.addDetail("GF", gf);
    r.addDetail("At_m2", at);
    return r;
  }

  /**
   * Calculates erosion in a blinded tee (Sec. 4.8, Eq. 4.37 to 4.49).
   *
   * @return the erosion result
   */
  public ErosionResult blindedTee() {
    double vm = getMixtureVelocity();
    double rhoM = getMixtureDensity();
    double muM = getMixtureViscosity();
    double gamma = particleDiameter / pipeDiameter;
    double beta = particleDensity / rhoM;
    double re = vm * pipeDiameter * rhoM / muM;
    double gammaC;
    double c;
    double c1;
    if (beta < 40.0) {
      gammaC = 0.14 / beta;
      c = gamma < gammaC ? 19.0 / Math.log(re) : 0.0;
      c1 = 3.0 / Math.pow(beta, 0.3);
    } else {
      double b = Math.pow(Math.log(re / 10000.0 + 1.0) + 1.0, -0.6) - 1.2;
      gammaC = 0.0035 * Math.pow(beta / 40.0, b);
      c = gamma < gammaC ? 19.0 / Math.log(re) : -0.3 * (1.0 - Math.pow(1.01, 40.0 - beta));
      c1 = 1.0;
    }
    double g = Math.pow(gamma / gammaC, c);
    double at = Math.PI * pipeDiameter * pipeDiameter / 4.0;
    double perKg = coefficientK() * Math.pow(vm, material.getN()) / (material.getDensity() * at) * g * c1
        * geometryFactor;
    ErosionResult r = finish("blinded tee", perKg, vm, vm);
    r.addDetail("Re", re);
    r.addDetail("gamma_c", gammaC);
    r.addDetail("c", c);
    r.addDetail("G", g);
    r.addDetail("C1", c1);
    r.addDetail("GF", geometryFactor);
    r.addDetail("At_m2", at);
    return r;
  }

  /**
   * Calculates erosion in a contracting reducer (Sec. 4.9, Eq. 4.50 to 4.57). The pipe diameter of this model is the
   * upstream diameter D1 and the mixture velocity is the upstream velocity.
   *
   * @param downstreamDiameterM downstream diameter D2 in m
   * @param reducerAngleDeg reducer half angle in degrees, valid range 10 to 80
   * @return the erosion result
   */
  public ErosionResult reducer(double downstreamDiameterM, double reducerAngleDeg) {
    double alpha = Math.toRadians(reducerAngleDeg);
    double d1 = pipeDiameter;
    double d2 = downstreamDiameterM;
    double f = impactAngleFunction(alpha, material.isDuctile());
    double at = Math.PI / (4.0 * Math.sin(alpha)) * (d1 * d1 - d2 * d2);
    double ratio = 1.0 - (d2 / d1) * (d2 / d1);
    double up = getMixtureVelocity() * (d1 / d2) * (d1 / d2);
    double c2 = particleCorrectionC2();
    double perKg = coefficientK() * f * Math.pow(up, material.getN()) / (material.getDensity() * at) * ratio * c2
        * geometryFactor;
    ErosionResult r = finish("reducer", perKg, up, up);
    check(r, "reducer angle [deg]", reducerAngleDeg, 10.0, 80.0);
    r.addDetail("F_alpha", f);
    r.addDetail("A_ratio", ratio);
    r.addDetail("C2", c2);
    r.addDetail("At_m2", at);
    return r;
  }

  /**
   * Calculates the erosion of an intrusive erosion probe element (Sec. 4.10, Eq. 4.58 to 4.62).
   *
   * @param probeAngleDeg probe surface angle to the flow in degrees, valid range 10 to 90
   * @param conservativeF true to set F(alpha)=1 as the standard allows, false to use the curve
   * @return the probe erosion result (loss rates of the probe element)
   */
  public ErosionResult probe(double probeAngleDeg, boolean conservativeF) {
    double up = getMixtureVelocity();
    double perKg = probePerKg(probeAngleDeg, conservativeF);
    ErosionResult r = finish("erosion probe", perKg, up, up);
    check(r, "probe angle [deg]", probeAngleDeg, 10.0, 90.0);
    if (up < 5.0) {
      r.addWarning("Bulk velocity below 5 m/s: probe-based sand quantification is not applicable");
    }
    r.addDetail("F_alpha",
        conservativeF ? 1.0 : impactAngleFunction(Math.toRadians(probeAngleDeg), material.isDuctile()));
    r.addDetail("C2", particleCorrectionC2());
    return r;
  }

  private double probePerKg(double probeAngleDeg, boolean conservativeF) {
    double alpha = Math.toRadians(probeAngleDeg);
    double up = getMixtureVelocity();
    double f = conservativeF ? 1.0 : impactAngleFunction(alpha, material.isDuctile());
    double at = Math.PI / 4.0 * pipeDiameter * pipeDiameter / Math.sin(alpha);
    return coefficientK() * f * Math.pow(up, material.getN()) / (at * material.getDensity()) * particleCorrectionC2();
  }

  /**
   * Quantifies the sand rate from a measured erosion probe rate (Sec. 4.10, Eq. 4.63).
   *
   * @param measuredMmPerYear measured probe thickness loss rate in mm/year
   * @param probeAngleDeg probe surface angle to the flow in degrees
   * @param conservativeF true to use F(alpha)=1
   * @return sand rate in kg/s (multiply by 1000 for g/s)
   */
  public double sandRateFromProbeKgPerS(double measuredMmPerYear, double probeAngleDeg, boolean conservativeF) {
    double perKg = probePerKg(probeAngleDeg, conservativeF);
    return measuredMmPerYear / (perKg * C_UNIT);
  }

  /**
   * Calculates erosion in the bend section of a flexible pipe with interlock carcass (Sec. 4.11). The pipe diameter
   * must be the minimum internal diameter of the carcass; a geometry factor of at least 2 is applied for the leading
   * edge.
   *
   * @param radiusRatio minimum bending radius in operation as number of internal diameters
   * @return the erosion result
   */
  public ErosionResult flexiblePipeBend(double radiusRatio) {
    double gf = Math.max(2.0, geometryFactor);
    ErosionResult r = bendCore("flexible pipe bend", pipeDiameter, radiusRatio, getMixtureVelocity(), 2.5, gf,
        getMixtureVelocity());
    check(r, "bend radius [number of D]", radiusRatio, 0.5, 50.0);
    return r;
  }

  /**
   * Calculates erosion in the gallery of an angle-style choke (Sec. 4.12.5, Table 4-5). Accuracy is not better than a
   * factor of three.
   *
   * @param galleryRadiusM radius of curvature of the gallery in m
   * @param gapM gap between cage and choke body, used as diameter, in m
   * @param effectiveHeightM effective gallery height in m
   * @param actualFlowM3PerS actual volumetric flow through the choke in m3/s
   * @return the erosion result
   */
  public ErosionResult chokeGallery(double galleryRadiusM, double gapM, double effectiveHeightM,
      double actualFlowM3PerS) {
    double galleryArea = 2.0 * effectiveHeightM * gapM;
    double up = 0.75 * actualFlowM3PerS / galleryArea;
    ErosionResult r = bendCore("choke gallery", gapM, galleryRadiusM / gapM, up, 1.25, geometryFactor, up);
    r.addDetail("gallery_area_m2", galleryArea);
    return r;
  }

  /**
   * Screens straight pipe, a 1.5 D bend, a blinded tee and a flow-facing weld in one call.
   *
   * @param bendRadiusRatio bend radius in pipe diameters
   * @return results keyed by component name
   */
  public Map<String, ErosionResult> screen(double bendRadiusRatio) {
    Map<String, ErosionResult> out = new LinkedHashMap<String, ErosionResult>();
    out.put("straight pipe", straightPipe());
    out.put("bend", bend(bendRadiusRatio));
    out.put("blinded tee", blindedTee());
    out.put("weld (flow facing)", weldFlowFacing(60.0));
    return out;
  }
}

package neqsim.process.mechanicaldesign.valve;

import java.util.HashMap;
import java.util.Map;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.equipment.valve.ValveInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * ControlValveSizing_IEC_60534 class.
 *
 * @author esol
 */
public class ControlValveSizing_IEC_60534 extends ControlValveSizing {

  private static final long serialVersionUID = 1L;
  // === IEC 60534 Constants (Units: Q[m^3/h], P[kPa], rho[kg/m^3]) ===
  /** Constant for liquids (flow in m^3/h, pressure in kPa). */
  static final double N1 = 0.1;
  /** Constant for gases (flow in m^3/h, pressure in kPa, T in K @ 0°C ref). */
  static final double N9 = IecControlValveConstants.N9;
  /** Reference density of water [kg/m^3] used in the standard. */
  static final double rho0 = 999.103;
  /** Universal gas constant [J/(mol*K)]. */
  static final double R = 8.314462;
  /** Conversion factor from Kv to Cv. */
  static final double KV_TO_CV_FACTOR = 1.156;
  /** Standard temperature for IEC 60534 gas volumetric flow [K]. */
  static final double T_STD = 273.15;
  /** Standard pressure for IEC 60534 gas volumetric flow [kPa]. */
  static final double P_STD_KPA = 101.325;

  /** Illustrative comparison factor only; not a default or vendor trim selection. */
  private static final double ILLUSTRATIVE_XT = 0.70;

  // === Valve Parameters ===
  double FL = 0.9;
  double Fd = 1.0;
  double D1 = 0.0; // Upstream pipe diameter [m]
  double D2 = 0.0; // Downstream pipe diameter [m]
  double d = 0.0; // Valve diameter [m]

  double FD = 1.0;
  boolean allowLaminar = true;
  boolean fullOutput = true;

  /**
   * isAllowChoked.
   *
   * @return a boolean
   */
  @Override
  public boolean isAllowChoked() {
    return allowChoked;
  }

  /** {@inheritDoc} */
  @Override
  public void setAllowChoked(boolean allowChoked) {
    this.allowChoked = allowChoked;
  }

  /**
   * isAllowLaminar.
   *
   * @return a boolean
   */
  public boolean isAllowLaminar() {
    return allowLaminar;
  }

  /**
   * Setter for the field <code>allowLaminar</code>.
   *
   * @param allowLaminar a boolean
   */
  public void setAllowLaminar(boolean allowLaminar) {
    this.allowLaminar = allowLaminar;
  }

  /**
   * isFullOutput.
   *
   * @return a boolean
   */
  public boolean isFullOutput() {
    return fullOutput;
  }

  /**
   * Setter for the field <code>fullOutput</code>.
   *
   * @param fullOutput a boolean
   */
  public void setFullOutput(boolean fullOutput) {
    this.fullOutput = fullOutput;
  }

  public enum FluidType {
    LIQUID, GAS
  }

  /**
   * Constructor for ControlValveSizing_IEC_60534.
   */
  public ControlValveSizing_IEC_60534() {
    setAllowChoked(true);
  }

  /**
   * Constructor for ControlValveSizing_IEC_60534.
   *
   * @param valveMechanicalDesign a {@link neqsim.process.mechanicaldesign.valve.ValveMechanicalDesign} object
   */
  public ControlValveSizing_IEC_60534(ValveMechanicalDesign valveMechanicalDesign) {
    super(valveMechanicalDesign);
    setAllowChoked(true);
  }

  /**
   * getFL.
   *
   * @return a double
   */
  public double getFL() {
    return FL;
  }

  /**
   * setFL.
   *
   * @param FL a double
   */
  public void setFL(double FL) {
    this.FL = FL;
  }

  /**
   * getFd.
   *
   * @return a double
   */
  public double getFd() {
    return Fd;
  }

  /**
   * setFd.
   *
   * @param Fd a double
   */
  public void setFd(double Fd) {
    this.Fd = Fd;
  }

  /**
   * getD1.
   *
   * @return a double
   */
  public double getD1() {
    return D1;
  }

  /**
   * setD1.
   *
   * @param D1 a double
   */
  public void setD1(double D1) {
    this.D1 = D1;
  }

  /**
   * getD2.
   *
   * @return a double
   */
  public double getD2() {
    return D2;
  }

  /**
   * setD2.
   *
   * @param D2 a double
   */
  public void setD2(double D2) {
    this.D2 = D2;
  }

  /**
   * Getter for the field <code>d</code>.
   *
   * @return a double
   */
  public double getD() {
    return d;
  }

  /**
   * Setter for the field <code>d</code>.
   *
   * @param d a double
   */
  public void setD(double d) {
    this.d = d;
  }

  /** Absolute liquid pressures passed to the IEC scalar methods, in Pa. */
  static final class LiquidPressures {
    final double saturationPa;
    final double criticalPa;

    LiquidPressures(double saturationPa, double criticalPa) {
      this.saturationPa = saturationPa;
      this.criticalPa = criticalPa;
    }
  }

  /**
   * IEC 60534-2-1 uses the vapour pressure at inlet temperature in both FF and the limiting pressure drop. Component
   * correlations and critical pressures are in bara. Reading them requires no flash or inlet mutation.
   *
   * @param fluid solved inlet liquid
   * @return pure-component pressures, or null for mixtures and multi-phase states
   */
  private LiquidPressures pureLiquidPressures(SystemInterface fluid) {
    if (fluid.getNumberOfPhases() != 1 || fluid.getNumberOfComponents() != 1) {
      return null;
    }
    ComponentInterface component = fluid.getPhase(0).getComponent(0);
    double saturation = component.getAntoineVaporPressure(fluid.getTemperature());
    double critical = component.getPC();
    if (isAllowChoked() && (!Double.isFinite(saturation) || saturation <= 0.0 || !Double.isFinite(critical)
        || critical <= 0.0 || saturation > critical)) {
      throw new IllegalArgumentException("IEC liquid choking requires valid vapour and critical pressures for "
          + component.getComponentName() + " at " + fluid.getTemperature() + " K");
    }
    return new LiquidPressures(saturation * 1e5, critical * 1e5);
  }

  /**
   * Use the sizing pressure basis for flow, travel and pressure inversion on pure liquids.
   *
   * @param fluid inlet fluid
   * @return pressure pair for the inverse calculations in Pa
   */
  final LiquidPressures liquidFlowPressures(SystemInterface fluid) {
    LiquidPressures pure = pureLiquidPressures(fluid);
    if (pure != null) {
      return pure;
    }
    // Preserve the legacy mixture path. A single component's vapour pressure cannot represent a mixture.
    return new LiquidPressures(fluid.getPhase(0).getPressure("Pa"),
        fluid.getPhase(0).getPseudoCriticalPressure() * 1e5);
  }

  // === Main API ===
  /** {@inheritDoc} */
  @Override
  public Map<String, Object> calcValveSize(double percentOpening) {
    SystemInterface fluid = ((ThrottlingValve) valveMechanicalDesign.getProcessEquipment()).getInletStream().getFluid();
    if (fluid.hasPhaseType(PhaseType.GAS)) {
      return sizeControlValveGas(fluid.getTemperature(), fluid.getMolarMass("gr/mol"), fluid.getGamma2(), fluid.getZ(),
          getValve().getInletPressure() * 1e5, getValve().getOutletPressure() * 1e5, fluid.getFlowRate("m3/sec"),
          percentOpening);
    }
    LiquidPressures pure = pureLiquidPressures(fluid);
    // Leave the existing mixture sizing inputs unchanged pending a separate mixture pressure model.
    double saturationPa = pure == null ? fluid.getZ() : pure.saturationPa;
    double criticalPa = pure == null ? fluid.getPC() * 1e5 : pure.criticalPa;
    return sizeControlValveLiquid(fluid.getDensity("kg/m3"), saturationPa, criticalPa,
        getValve().getInletPressure() * 1e5, getValve().getOutletPressure() * 1e5, fluid.getFlowRate("m3/sec"),
        percentOpening);
  }

  /**
   * Converts the required effective coefficient to a rated coefficient for equipment sizing. At full travel these
   * coefficients are identical, including for a standalone sizing model.
   *
   * @param effectiveKv required hydraulic coefficient
   * @param percentOpening valve travel in percent
   * @return rated Kv at full travel
   */
  protected double ratedKv(double effectiveKv, double percentOpening) {
    if (percentOpening == 100.0 || valveMechanicalDesign == null) {
      return effectiveKv;
    }
    return effectiveKv / valveMechanicalDesign.getValveCharacterizationMethod().getOpeningFactor(percentOpening);
  }

  /**
   * Warning used by the IEC gas sizing result and its reporting surfaces.
   *
   * @return warning for the inherited default, or null when xT has been supplied
   */
  public String getDefaultXtWarning() {
    return usesLegacyDefaultXt()
        ? "Gas sizing uses the legacy xT of 0.137, not a vendor trim value. "
            + "For example, at pressure-drop ratio 1/3 and Fgamma 0.86, it requires about twice the Kv "
            + "of an illustrative xT of 0.70 with choking enabled. Set the trim-specific xT from vendor data."
        : null;
  }

  /**
   * getValve.
   *
   * @return a {@link neqsim.process.equipment.valve.ValveInterface} object
   */
  public ValveInterface getValve() {
    return (ValveInterface) valveMechanicalDesign.getProcessEquipment();
  }

  /**
   * Sizes a control valve based on the provided parameters.
   *
   * @param type the type of fluid (LIQUID or GAS)
   * @param rhoOrT density for liquid or temperature for gas
   * @param MW molecular weight of the fluid
   * @param mu dynamic viscosity of the fluid
   * @param gammaOrPsat specific heat ratio for gas or saturation pressure for liquid
   * @param ZOrPc compressibility factor for gas or critical pressure for liquid
   * @param P1 upstream pressure
   * @param P2 downstream pressure
   * @param Q flow rate
   * @param D1 upstream pipe diameter
   * @param D2 downstream pipe diameter
   * @param d valve diameter
   * @param FL liquid pressure recovery factor
   * @param Fd valve style modifier
   * @param xTOrNone pressure drop ratio factor for gas
   * @param allowChoked whether to allow choked flow
   * @param allowLaminar whether to allow laminar flow
   * @param fullOutput whether to return full output
   * @param percentOpening Valve opening percentage (0-100)
   * @return a map containing the sizing results
   */
  public Map<String, Object> sizeControlValve(FluidType type, double rhoOrT, double MW, double mu, double gammaOrPsat,
      double ZOrPc, double P1, double P2, double Q, Double D1, Double D2, Double d, double FL, double Fd,
      double xTOrNone, boolean allowChoked, boolean allowLaminar, boolean fullOutput, double percentOpening) {
    // Map<String, Object> result = fullOutput ? new HashMap<>() : null;

    if (type == FluidType.LIQUID) {
      return sizeControlValveLiquid(rhoOrT, gammaOrPsat, ZOrPc, P1, P2, Q, percentOpening);
    } else if (type == FluidType.GAS) {
      return sizeControlValveGas(rhoOrT, MW, gammaOrPsat, ZOrPc, P1, P2, Q, percentOpening);
    } else {
      throw new IllegalArgumentException("Invalid fluid type");
    }
  }

  /**
   * Sizes a control valve for a liquid based on the provided parameters. Aligned with IEC 60534 and 'fluids' library.
   *
   * @param rho Density of the liquid [kg/m^3]
   * @param Psat Saturation pressure of the liquid [Pa]
   * @param Pc Critical pressure of the liquid [Pa]
   * @param P1 Upstream pressure [Pa]
   * @param P2 Downstream pressure [Pa]
   * @param Q Volumetric flow rate [m^3/s]
   * @param percentOpening Valve opening percentage (0-100)
   * @return A map containing the sizing results (Kv, Kv, choked, etc.).
   */
  public Map<String, Object> sizeControlValveLiquid(double rho, double Psat, double Pc, double P1, double P2, double Q,
      double percentOpening) {
    Map<String, Object> ans = new HashMap<>();

    // Convert units to match IEC formulas (Pressure: Pa -> kPa, Flow: m^3/s -> m^3/h)
    double locP1 = P1 / 1000.0;
    double locP2 = P2 / 1000.0;
    double locPsat = Psat / 1000.0;
    double locPc = Pc / 1000.0;
    double Qloc = Q * 3600.0;
    double dP = locP1 - locP2;

    double FF = ffCriticalPressureRatioL(locPsat, locPc);
    boolean choked = isChokedTurbulentL(dP, locP1, locPsat, FF, this.FL);

    double Kv; // The required flow coefficient
    if (choked && isAllowChoked()) {
      // Formula for choked flow
      Kv = Qloc / (N1 * this.FL * Math.sqrt((locP1 - FF * locPsat) * rho0 / rho));
    } else {
      // Formula for non-choked flow
      Kv = Qloc / (N1 * Math.sqrt(dP * rho0 / rho));
    }
    Kv = ratedKv(Kv, percentOpening);

    ans.put("FF", FF);
    ans.put("choked", choked);
    ans.put("Kv", Kv);
    ans.put("Cv", Kv_to_Cv(Kv));

    return ans;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Calculates the flow rate through a control valve based on the valve opening, Kv, and inlet/outlet streams.
   * </p>
   */
  @Override
  public double calculateFlowRateFromValveOpening(double adjustedKv, StreamInterface inletStream,
      StreamInterface outletStream) {
    if (inletStream.getThermoSystem().hasPhaseType(PhaseType.GAS)) {
      return calculateFlowRateFromValveOpeningGas(adjustedKv, inletStream, outletStream);
    } else {
      return calculateFlowRateFromValveOpeningLiquid(adjustedKv, inletStream, outletStream);
    }
  }

  /**
   * calculateFlowRateFromValveOpeningGas.
   *
   * @param adjustedKv a double
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   * @param outletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   * @return a double
   */
  public double calculateFlowRateFromValveOpeningGas(double adjustedKv, StreamInterface inletStream,
      StreamInterface outletStream) {
    return calculateFlowRateFromKvAndValveOpeningGas(adjustedKv, inletStream.getThermoSystem().getTemperature("K"),
        inletStream.getThermoSystem().getMolarMass("gr/mol"), inletStream.getThermoSystem().getViscosity("kg/msec"),
        inletStream.getThermoSystem().getGamma2(), inletStream.getThermoSystem().getZ(), inletStream.getPressure("Pa"),
        outletStream.getPressure("Pa"), FL, xT, allowChoked);
  }

  /**
   * Calculates liquid flow rate from valve opening.
   *
   * @param adjustedKv Max flow coefficient of the valve
   * @param rho Liquid density [kg/m^3]
   * @param Psat Saturation pressure [Pa]
   * @param Pc Critical pressure [Pa]
   * @param P1 Upstream pressure [Pa]
   * @param P2 Downstream pressure [Pa]
   * @return Flow rate [m^3/s]
   */
  public double calculateFlowRateFromValveOpeningLiquid(double adjustedKv, double rho, double Psat, double Pc,
      double P1, double P2) {

    // Use consistent kPa unit system
    double locP1 = P1 / 1000.0;
    double locP2 = P2 / 1000.0;
    double locPsat = Psat / 1000.0;
    double dP = locP1 - locP2;

    double effectiveKv = adjustedKv;

    double FF = ffCriticalPressureRatioL(Psat / 1000.0, Pc / 1000.0);
    boolean choked = isChokedTurbulentL(dP, locP1, locPsat, FF, this.FL);

    double Qloc; // Flow rate in m^3/h
    if (choked && isAllowChoked()) {
      Qloc = N1 * effectiveKv * this.FL * Math.sqrt((locP1 - FF * locPsat) * rho0 / rho);
    } else {
      Qloc = N1 * effectiveKv * Math.sqrt(dP * rho0 / rho);
    }

    return Qloc / 3600.0; // Convert from m^3/h to m^3/s
  }

  /**
   * calculateFlowRateFromValveOpeningLiquid.
   *
   * @param adjustedKv a double
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   * @param outletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   * @return a double
   */
  public double calculateFlowRateFromValveOpeningLiquid(double adjustedKv, StreamInterface inletStream,
      StreamInterface outletStream) {
    LiquidPressures pressures = liquidFlowPressures(inletStream.getThermoSystem());
    return calculateFlowRateFromValveOpeningLiquid(adjustedKv, inletStream.getThermoSystem().getDensity("kg/m3"),
        pressures.saturationPa, pressures.criticalPa, inletStream.getPressure("Pa"), outletStream.getPressure("Pa"));
  }

  /**
   * Calculates required valve opening for a given liquid flow rate.
   *
   * @param Q Desired flow rate [m^3/s]
   * @param Kv Max flow coefficient of the valve
   * @param rho Liquid density [kg/m^3]
   * @param Psat Saturation pressure [Pa]
   * @param Pc Critical pressure [Pa]
   * @param P1 Upstream pressure [Pa]
   * @param P2 Downstream pressure [Pa]
   * @return Required valve opening percentage (0-100).
   */
  public double calculateValveOpeningFromFlowRateLiquid(double Q, double Kv, double rho, double Psat, double Pc,
      double P1, double P2) {
    // Use consistent kPa unit system
    double locP1 = P1 / 1000.0;
    double locP2 = P2 / 1000.0;
    double locPsat = Psat / 1000.0;
    double locPc = Pc / 1000.0;
    double dP = locP1 - locP2;
    double Qloc = Q * 3600.0;

    double FF = ffCriticalPressureRatioL(locPsat, locPc);
    boolean choked = isChokedTurbulentL(dP, locP1, locPsat, FF, this.FL);

    double requiredKv;
    if (choked && isAllowChoked()) {
      requiredKv = Qloc / (N1 * this.FL * Math.sqrt((locP1 - FF * locPsat) * rho0 / rho));
    } else {
      requiredKv = Qloc / (N1 * Math.sqrt(dP * rho0 / rho));
    }

    double valveOpening = (requiredKv / Kv) * 100.0;

    return Math.max(0.0, Math.min(100.0, valveOpening)); // Clamp between 0 and 100
  }

  /**
   * calculateValveOpeningFromFlowRateLiquid.
   *
   * @param Q a double
   * @param Kv a double
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   * @param outletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   * @return a double
   */
  public double calculateValveOpeningFromFlowRateLiquid(double Q, double Kv, StreamInterface inletStream,
      StreamInterface outletStream) {
    LiquidPressures pressures = liquidFlowPressures(inletStream.getThermoSystem());
    return calculateValveOpeningFromFlowRateLiquid(Q, Kv, inletStream.getThermoSystem().getDensity("kg/m3"),
        pressures.saturationPa, pressures.criticalPa, inletStream.getPressure("Pa"), outletStream.getPressure("Pa"));
  }

  /**
   * Finds the outlet pressure for a given flow rate Q and a fixed (actual) Kv in a liquid valve. This is solved
   * iteratively using a bisection search algorithm.
   *
   * @param rho Density of the liquid [kg/m^3]
   * @param Psat Saturation pressure [Pa]
   * @param Pc Critical pressure [Pa]
   * @param mu Dynamic viscosity [Pa.s] - Note: Not used in this turbulent model
   * @param P1 Upstream pressure [Pa]
   * @param Q Flow rate [m^3/s]
   * @param actualKv Effective Kv at the operating opening
   * @param FL Liquid pressure recovery factor
   * @param Fd Valve style modifier
   * @param allowChoked Whether to allow choked flow
   * @param allowLaminar Whether to allow laminar flow
   * @return Outlet pressure P2 [Pa]
   */
  public double findOutletPressureForFixedKvLiquid(double rho, double Psat, double Pc, double mu, double P1, double Q,
      double actualKv, double FL, double Fd, boolean allowChoked, boolean allowLaminar) {
    // --- CORRECTED: The entire bisection search is performed in kilopascals (kPa) ---

    // Set bisection bounds for P2 in kPa.
    double P2_low_kPa = 0.1; // Lower bound, near vacuum [kPa]
    double P2_high_kPa = P1 / 1000.0 - 1e-4; // Upper bound, just below P1 [kPa]
    double P2_mid_kPa = 0.5 * (P2_low_kPa + P2_high_kPa);

    // Convergence settings
    double tolerance = 1e-6; // Relative tolerance
    int maxIter = 50;

    for (int i = 0; i < maxIter; i++) {
      // Convert the midpoint guess from kPa back to Pa for the sizing function call.
      double guessP2_pa = P2_mid_kPa * 1000.0;

      // actualKv already includes the travel characteristic. Compare on an effective-Kv basis.
      Map<String, Object> result = sizeControlValveLiquid(rho, Psat, Pc, P1, guessP2_pa, Q, 100.0);
      double requiredKv = (double) result.get("Kv");

      // Bisection logic
      if (requiredKv < actualKv) {
        // Pressure drop is too high. Increase P2 to reduce the drop.
        P2_low_kPa = P2_mid_kPa;
      } else {
        // Pressure drop is too low. Decrease P2 to increase the drop.
        P2_high_kPa = P2_mid_kPa;
      }

      double oldMid_kPa = P2_mid_kPa;
      P2_mid_kPa = 0.5 * (P2_low_kPa + P2_high_kPa);

      // Check for convergence
      if (Math.abs(P2_mid_kPa - oldMid_kPa) < tolerance) {
        break;
      }
    }

    // Return the final converged guess, converted from kPa back to Pa.
    return P2_mid_kPa * 1000.0;
  }

  // add a general method to find outlet pressure for fixed Kv that work for both gas and liquid

  /**
   * findOutletPressureForFixedKvLiquid.
   *
   * @param actualKv a double
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   * @return a double
   */
  public double findOutletPressureForFixedKvLiquid(double actualKv, StreamInterface inletStream) {
    LiquidPressures pressures = liquidFlowPressures(inletStream.getThermoSystem());
    return findOutletPressureForFixedKvLiquid(inletStream.getThermoSystem().getDensity("kg/m3"), pressures.saturationPa,
        pressures.criticalPa, inletStream.getThermoSystem().getViscosity("kg/msec"), inletStream.getPressure("Pa"),
        inletStream.getFlowRate("m3/sec"), actualKv, FL, FD, allowChoked, allowLaminar);
  }

  /**
   * Sizes a control valve for a gas based on the provided parameters. CORRECTED to include Fgamma, aligning with IEC
   * 60534 and 'fluids' library.
   *
   * @param T Temperature of the gas [K]
   * @param MW Molecular weight of the gas [g/mol]
   * @param gamma Specific heat ratio
   * @param Z Compressibility factor
   * @param P1 Upstream pressure [Pa]
   * @param P2 Downstream pressure [Pa]
   * @param Q Volumetric flow rate at inlet conditions [m^3/s]
   * @param percentOpening Valve opening percentage (0-100)
   * @return sizing results including Kv, Cv, Y, choking ratio and the applied xT basis
   */
  public Map<String, Object> sizeControlValveGas(double T, double MW, double gamma, double Z, double P1, double P2,
      double Q, double percentOpening) {
    Map<String, Object> ans = new HashMap<>();

    // Convert units (Pressure: Pa -> kPa, Flow: m^3/s -> m^3/h)
    double locP1 = P1 / 1000.0;
    double locP2 = P2 / 1000.0;
    double Qloc = Q * 3600.0;

    // IEC 60534-2-1 requires Q at standard conditions (273.15 K, 101.325 kPa)
    // Convert actual volumetric flow to standard volumetric flow
    double Qloc_std = Qloc * (locP1 / P_STD_KPA) * (T_STD / T) / Z;

    double dP = locP1 - locP2;
    double x = dP / locP1;

    // CORRECTED to include Fgamma
    double Fgamma = gamma / 1.40;
    double Y = Math.max(1.0 - x / (3.0 * Fgamma * this.xT), 2.0 / 3.0);
    boolean choked = isChokedTurbulentG(x, Fgamma, this.xT);

    double Kv;
    if (choked && isAllowChoked()) {
      // Choked flow formula per IEC 60534, using standard volumetric flow
      Kv = Qloc_std / (N9 * locP1 * Y) * Math.sqrt(MW * T * Z / (this.xT * Fgamma));
    } else {
      // Non-choked flow formula per IEC 60534, using standard volumetric flow
      Kv = Qloc_std / (N9 * locP1 * Y) * Math.sqrt(MW * T * Z / x);
    }

    Kv = ratedKv(Kv, percentOpening);

    ans.put("choked", choked);
    ans.put("Y", Y);
    ans.put("Fgamma", Fgamma);
    ans.put("xT", this.xT);
    ans.put("chokePressureDropRatio", Fgamma * this.xT);
    boolean xTFromDefault = isXtFromDefault();
    ans.put("xTFromDefault", xTFromDefault);
    ans.put("xTAssumption", xTFromDefault ? "LEGACY_DEFAULT" : "SPECIFIED_FACTOR");
    if (xTFromDefault) {
      ans.put("xTWarning", getDefaultXtWarning());
      // At the same gas state, flow and opening, all common factors cancel in the Kv ratio.
      // Only compare a positive, finite sizing result with the physical choking limit enabled.
      if (isAllowChoked() && x > 0.0 && x < 1.0 && Double.isFinite(Fgamma) && Fgamma > 0.0 && Double.isFinite(Kv)
          && Kv > 0.0) {
        double referenceChokeRatio = Fgamma * ILLUSTRATIVE_XT;
        double referenceY = Math.max(1.0 - x / (3.0 * referenceChokeRatio), 2.0 / 3.0);
        double ratio = referenceY / Y * Math.sqrt(Math.min(x, referenceChokeRatio) / Math.min(x, Fgamma * xT));
        if (Double.isFinite(ratio)) {
          ans.put("xTIllustrativeReference", ILLUSTRATIVE_XT);
          ans.put("xTIllustrativeChokePressureDropRatio", referenceChokeRatio);
          ans.put("KvRatioToIllustrativeXt", ratio);
        }
      }
    }
    ans.put("Kv", Kv);
    ans.put("Cv", Kv_to_Cv(Kv));

    return ans;
  }

  /**
   * Calculates the flow rate for gas based on Kv and valve opening percentage.
   *
   * @param adjustedKv full flow coefficient (at 100% opening)
   * @param T temperature of the gas (K)
   * @param MW molecular weight of the gas (g/mol)
   * @param mu dynamic viscosity of the gas (Pa·s)
   * @param gamma specific heat ratio of the gas
   * @param Z compressibility factor of the gas
   * @param P1 upstream pressure (Pa)
   * @param P2 downstream pressure (Pa)
   * @param FL liquid pressure recovery factor
   * @param xT pressure drop ratio factor for gas
   * @param allowChoked whether to allow choked flow
   * @return the calculated flow rate in m^3/s
   */
  public double calculateFlowRateFromKvAndValveOpeningGas(double adjustedKv, double T, double MW, double mu,
      double gamma, double Z, double P1, double P2, double FL, double xT, boolean allowChoked) {
    // Convert pressures to bar
    double locP1 = P1 / 1000.0;
    double locP2 = P2 / 1000.0;

    // Calculate effective Kv based on valve opening percentage
    double effectiveKv = adjustedKv;
    // Gas properties
    double dP = locP1 - locP2; // Pressure difference (bar)

    // Choked flow check
    double Fgamma = gamma / 1.40;
    double x = dP / locP1;
    double Y = Math.max(1 - x / (3 * Fgamma * xT), 2.0 / 3.0); // Expansion factor
    boolean choked = isChokedTurbulentG(x, Fgamma, xT);

    // IEC 60534 formula yields standard volumetric flow [m^3/h at 273.15 K, 101.325 kPa]
    double Qloc_std;
    if (choked && allowChoked) {
      Qloc_std = effectiveKv * N9 * locP1 * Y / Math.sqrt(MW * T * Z / xT / Fgamma);
    } else {
      Qloc_std = effectiveKv * N9 * locP1 * Y / Math.sqrt(MW * T * Z / x);
    }

    // Convert standard volumetric flow back to actual volumetric flow at (P1, T, Z)
    double Qloc = Qloc_std * (P_STD_KPA / locP1) * (T / T_STD) * Z;

    // Convert flow rate from m^3/h to m^3/s
    return Qloc / 3600.0;
  }

  /**
   * calculateFlowRateFromKvAndValveOpeningGas.
   *
   * @param adjustedKv a double
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   * @param outletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   * @return a double
   */
  public double calculateFlowRateFromKvAndValveOpeningGas(double adjustedKv, StreamInterface inletStream,
      StreamInterface outletStream) {
    return calculateFlowRateFromKvAndValveOpeningGas(adjustedKv, inletStream.getThermoSystem().getTemperature("K"),
        inletStream.getThermoSystem().getMolarMass("g/mol"), inletStream.getThermoSystem().getViscosity("kg/msec"),
        inletStream.getThermoSystem().getGamma2(), inletStream.getThermoSystem().getZ(), inletStream.getPressure("Pa"),
        outletStream.getPressure("Pa"), FL, FD, allowChoked);
  }

  /**
   * Calculates the valve opening percentage for gas based on the flow rate and Kv.
   *
   * @param Q desired flow rate in m^3/s
   * @param Kv full flow coefficient (at 100% opening)
   * @param T temperature of the gas (K)
   * @param MW molecular weight of the gas (g/mol)
   * @param mu dynamic viscosity of the gas (Pa·s)
   * @param gamma specific heat ratio of the gas
   * @param Z compressibility factor of the gas
   * @param P1 upstream pressure (Pa)
   * @param P2 downstream pressure (Pa)
   * @param FL liquid pressure recovery factor
   * @param xT pressure drop ratio factor for gas
   * @param allowChoked whether to allow choked flow
   * @return the valve opening percentage (0 to 100%)
   */
  public double calculateValveOpeningFromFlowRateGas(double Q, double Kv, double T, double MW, double mu, double gamma,
      double Z, double P1, double P2, double FL, double xT, boolean allowChoked) {
    // Convert pressures to bar
    double locP1 = P1 / 1000.0;
    double locP2 = P2 / 1000.0;

    // Convert flow rate from m^3/s to m^3/h
    double Qloc = Q * 3600.0;

    // IEC 60534-2-1 requires Q at standard conditions (273.15 K, 101.325 kPa)
    double Qloc_std = Qloc * (locP1 / P_STD_KPA) * (T_STD / T) / Z;

    // Gas properties
    double dP = locP1 - locP2; // Pressure difference (bar)

    // Choked flow check
    double Fgamma = gamma / 1.40;
    double x = dP / locP1;
    double Y = Math.max(1 - x / (3 * Fgamma * xT), 2.0 / 3.0); // Expansion factor
    boolean choked = isChokedTurbulentG(x, Fgamma, xT);

    // Calculate the effective Kv required for the given flow rate (using standard flow)
    double effectiveKv;
    if (choked && allowChoked) {
      effectiveKv = Qloc_std / (N9 * locP1 * Y) * Math.sqrt(MW * T * Z / xT / Fgamma);
    } else {
      effectiveKv = Qloc_std / (N9 * locP1 * Y) * Math.sqrt(MW * T * Z / x);
    }

    // Calculate valve opening percentage
    double valveOpening = (effectiveKv / Kv) * 100.0;

    // Ensure the valve opening percentage is within valid bounds
    if (valveOpening < 0.0)
      valveOpening = 0.0;
    if (valveOpening > 100.0)
      valveOpening = 100.0;

    return valveOpening;
  }

  /**
   * calculateValveOpeningFromFlowRateGas.
   *
   * @param Q a double
   * @param Kv a double
   * @param valveOpening a double
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   * @param outletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   * @return a double
   */
  public double calculateValveOpeningFromFlowRateGas(double Q, double Kv, double valveOpening,
      StreamInterface inletStream, StreamInterface outletStream) {
    return calculateValveOpeningFromFlowRateGas(Q, Kv, inletStream.getThermoSystem().getTemperature("K"),
        inletStream.getThermoSystem().getMolarMass("g/mol"), inletStream.getThermoSystem().getViscosity("kg/msec"),
        inletStream.getThermoSystem().getGamma2(), inletStream.getThermoSystem().getZ(), inletStream.getPressure("Pa"),
        outletStream.getPressure("Pa"), FL, FD, allowChoked);
  }

  /**
   * Finds the outlet pressure for a given flow rate and a fixed Kv in a gas valve. This is solved iteratively using a
   * bisection search algorithm.
   *
   * @param T Temperature [K]
   * @param MW Molecular Weight [g/mol]
   * @param gamma Specific heat ratio
   * @param Z Compressibility Factor
   * @param P1 Upstream pressure [Pa]
   * @param Q Volumetric flow rate [m^3/s]
   * @param actualKv Effective Kv at the operating opening
   * @return The calculated outlet pressure P2 [Pa] that satisfies the conditions.
   */
  public double findOutletPressureForFixedKvGas(double T, double MW, double gamma, double Z, double P1, double Q,
      double actualKv) {
    // --- CORRECTED: The entire bisection search is performed in Pascals (Pa) ---

    // Set bisection bounds for P2 in Pascals.
    // Lower bound is a small positive pressure, e.g., 1 Pa.
    double P2_low = 1.0;
    // Upper bound is just slightly below the inlet pressure.
    double P2_high = P1 - 1e-4;
    double P2_mid = 0.5 * (P2_low + P2_high);

    // Convergence settings
    double tolerance = 1e-6; // Relative tolerance
    int maxIter = 50;

    for (int i = 0; i < maxIter; i++) {
      // Call sizeControlValveGas with the P2 guess in Pascals. This is correct.
      Map<String, Object> result = sizeControlValveGas(T, MW, gamma, Z, P1, P2_mid, Q, 100);
      double requiredKv = (double) result.get("Kv");

      // Bisection logic (this part was already correct)
      if (requiredKv < actualKv) {
        // Pressure drop is too high. Increase P2 to reduce the drop.
        P2_low = P2_mid;
      } else {
        // Pressure drop is too low. Decrease P2 to increase the drop.
        P2_high = P2_mid;
      }

      double oldMid = P2_mid;
      P2_mid = 0.5 * (P2_low + P2_high);

      // Check for convergence with a check to avoid division by zero
      if (P2_mid > 1e-9 && Math.abs(P2_mid - oldMid) / P2_mid < tolerance) {
        break;
      }
      if (i == maxIter - 1) {
        // Optional: Add a warning if the loop maxes out
        // logger.warn("findOutletPressureForFixedKvGas did not converge within " + maxIter + "
        // iterations.");
      }
    }

    // CORRECTED: Return the final guess of P2, which is already in Pa.
    return P2_mid;
  }

  /**
   * findOutletPressureForFixedKvGas.
   *
   * @param actualKv a double
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   * @return a double
   */
  public double findOutletPressureForFixedKvGas(double actualKv, StreamInterface inletStream) {
    return findOutletPressureForFixedKvGas(inletStream.getThermoSystem().getTemperature("K"),
        inletStream.getThermoSystem().getMolarMass("gr/mol"), inletStream.getThermoSystem().getGamma2(),
        inletStream.getThermoSystem().getZ(), inletStream.getPressure("Pa"), inletStream.getFlowRate("m3/sec"),
        actualKv);
  }

  boolean isChokedTurbulentL(double dP, double P1, double Psat, double FF, double FL) {
    // All pressures must be in consistent units (kPa)
    return dP >= FL * FL * (P1 - FF * Psat);
  }

  boolean isChokedTurbulentG(double x, double Fgamma, double xT) {
    return x >= Fgamma * xT;
  }

  double ffCriticalPressureRatioL(double Psat, double Pc) {
    // All pressures must be in consistent units (kPa)
    return 0.96 - 0.28 * Math.sqrt(Psat / Pc);
  }

  double Kv_to_Cv(double Kv) {
    return Kv * KV_TO_CV_FACTOR;
  }

  double Cv_to_Kv(double Cv) {
    return Cv / KV_TO_CV_FACTOR;
  }

  /**
   * {@inheritDoc}
   * <p>
   * Finds the outlet pressure for a given flow rate and fixed Kv, for both gas and liquid.
   * </p>
   */
  @Override
  public double findOutletPressureForFixedKv(double actualKv, StreamInterface inletStream) {
    if (inletStream.getThermoSystem().hasPhaseType(PhaseType.GAS)) {
      return findOutletPressureForFixedKvGas(actualKv, inletStream);
    } else {
      return findOutletPressureForFixedKvLiquid(actualKv, inletStream);
    }
  }
}

package neqsim.process.safety.overpressure;

import java.util.List;
import java.util.Locale;
import neqsim.process.mechanicaldesign.valve.ControlValveGasSizing_IEC_60534_2_1;
import neqsim.process.mechanicaldesign.valve.IecControlValveConstants;
import neqsim.process.safety.release.HomogeneousEquilibriumReleaseModel;
import neqsim.process.safety.release.ReleaseFlowRequest;
import neqsim.process.safety.release.ReleaseFlowResult;
import neqsim.process.safety.release.ReleaseFlowResult.Diagnostic;
import neqsim.process.safety.release.ReleaseFlowResult.Station;
import neqsim.process.safety.release.ReleaseState;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Package-private flow calculations for a relief load that passes an opening or a control valve, for fluids where the
 * ideal gas nozzle formula cannot be used.
 *
 * <p>
 * An opening uses the homogeneous equilibrium model: constant entropy, gas and liquid at the same speed, and the
 * highest flow over all pressures between inlet and outlet. A liquid that does not boil then gets the ordinary orifice
 * flow. A control valve with a known Cv uses IEC 60534-2-1.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class RestrictionReliefFlow {
  /** Metric flow coefficient for one US flow coefficient, Kv / Cv. */
  private static final double KV_PER_CV = 0.865;
  /** Pa per bar. */
  private static final double PA_PER_BAR = 1.0e5;
  /**
   * Outlet pressures, as a part of the inlet pressure, for new attempts when the model stops. It stops for example when
   * ice or dry ice can form at the real outlet pressure, although the flow is decided at a higher pressure inside the
   * opening.
   */
  private static final double[] RETRY_PRESSURE_RATIOS = {0.25, 0.4, 0.55, 0.7};
  /** Seconds per hour. */
  private static final double SECONDS_PER_HOUR = 3600.0;

  /**
   * Private constructor, because this class only holds static methods.
   */
  private RestrictionReliefFlow() {
  }

  /**
   * Calculates the flow of liquid, of gas and liquid, or of dense gas through a short opening.
   *
   * <p>
   * The equilibrium model gives the pressure in the opening. If a liquid has not started to boil there, the orifice
   * formula is used down to that pressure. It is the same flow, but with the volume-corrected liquid density instead of
   * the density from the equation of state, which is about 5 to 10 % too low with SRK.
   * </p>
   *
   * <p>
   * If the model stops because of the state at the outlet, it is tried again with higher outlet pressures. A choked
   * flow does not depend on the outlet pressure, so a choked result is also right for the real one.
   * </p>
   *
   * <p>
   * If the equilibrium model still fails, the result is the flow without any boiling or expansion, Cd A &radic;(2
   * &rho;<sub>1</sub> &Delta;p). That flow is always the highest possible: the mass flux at pressure p is &radic;(2
   * &int; v dp) / v(p), and v grows when the pressure falls, so the flux is never above &radic;(2 (p<sub>1</sub> - p) /
   * v<sub>1</sub>). A failure therefore gives a load that is too high, with a warning, and never one that is too low.
   * </p>
   *
   * @param fluid fluid before the opening; not changed
   * @param inlet inlet state from the same fluid
   * @param inletPressureBara inlet pressure in bara
   * @param outletPressureBara outlet pressure in bara
   * @param dischargeCoefficient discharge coefficient
   * @param areaM2 total open area in m2
   * @param notes list that receives the method and any warning
   * @return mass flow in kg/s
   */
  static double throughOpening(SystemInterface fluid, ReliefFluidState inlet, double inletPressureBara,
      double outletPressureBara, double dischargeCoefficient, double areaM2, List<String> notes) {
    if (outletPressureBara >= inletPressureBara) {
      notes.add("Outlet pressure is not below the inlet pressure; relief rate is zero");
      return 0.0;
    }
    double withoutBoiling = NozzleFlow.liquidMassRateKgPerS(dischargeCoefficient, areaM2,
        inletPressureBara * PA_PER_BAR, outletPressureBara * PA_PER_BAR, inlet.densityKgPerM3);
    SystemInterface upstream = fluid.clone();
    upstream.setPressure(inletPressureBara, "bara");
    upstream.setTemperature(inlet.temperatureK);
    ReleaseFlowResult result = equilibriumFlow(upstream, outletPressureBara, dischargeCoefficient, areaM2);
    String failure = result == null ? "invalid input" : lastMessage(result);
    for (int i = 0; i < RETRY_PRESSURE_RATIOS.length && !isUsable(result); i++) {
      double raisedOutlet = RETRY_PRESSURE_RATIOS[i] * inletPressureBara;
      if (raisedOutlet > outletPressureBara) {
        ReleaseFlowResult retry = equilibriumFlow(upstream, raisedOutlet, dischargeCoefficient, areaM2);
        // Only a choked flow is independent of the outlet pressure and therefore also valid at the real one.
        result = isUsable(retry) && retry.isChoked() ? retry : result;
      }
    }
    if (!isUsable(result)) {
      notes.add("WARNING: the two-phase flow model failed (" + failure
          + "); using the flow without boiling or expansion in the opening, which is the highest possible value");
      return withoutBoiling;
    }
    notes.add("Flow with the homogeneous equilibrium model for a short opening (gas and liquid at the same speed)");
    notes.add(String.format(Locale.ROOT,
        "Without boiling or expansion in the opening the flow would be %.4g kg/s, which is the highest possible value",
        withoutBoiling));
    ReleaseState throat = result.getStations().get(Station.THROAT_CRITICAL);
    if (inlet.phase == ReliefPhase.LIQUID && throat.getGasMassFraction() < 1.0e-6) {
      return NozzleFlow.liquidMassRateKgPerS(dischargeCoefficient, areaM2, inletPressureBara * PA_PER_BAR,
          throat.getPressurePa(), inlet.densityKgPerM3);
    }
    return result.getMassFlowRateKgS();
  }

  /**
   * Runs the homogeneous equilibrium model for one outlet pressure.
   *
   * @param upstream fluid at inlet conditions; not changed
   * @param outletPressureBara outlet pressure in bara
   * @param dischargeCoefficient discharge coefficient
   * @param areaM2 total open area in m2
   * @return model result, or null when the model does not accept the input
   */
  private static ReleaseFlowResult equilibriumFlow(SystemInterface upstream, double outletPressureBara,
      double dischargeCoefficient, double areaM2) {
    // The request takes one round opening. Only the area has an effect, so all openings are added together.
    double diameter = Math.sqrt(4.0 * areaM2 / Math.PI);
    try {
      return new HomogeneousEquilibriumReleaseModel()
          .calculate(new ReleaseFlowRequest(upstream, diameter, dischargeCoefficient, outletPressureBara * PA_PER_BAR));
    } catch (IllegalArgumentException ex) {
      return null;
    }
  }

  /**
   * Checks if a release calculation has a flow that can be used.
   *
   * @param result model result, or null
   * @return true with a usable flow
   */
  private static boolean isUsable(ReleaseFlowResult result) {
    return result != null && result.isUsable();
  }

  /**
   * Returns the reason for a failed release calculation.
   *
   * @param result failed result
   * @return text of the last diagnostic
   */
  private static String lastMessage(ReleaseFlowResult result) {
    List<Diagnostic> diagnostics = result.getDiagnostics();
    if (diagnostics.isEmpty()) {
      return result.getStatus().toString();
    }
    Diagnostic last = diagnostics.get(diagnostics.size() - 1);
    return last.getCode() + ": " + last.getMessage();
  }

  /**
   * Calculates the gas flow through a control valve with the compressible equation in IEC 60534-2-1.
   *
   * @param cv US flow coefficient
   * @param inletPressureBara inlet pressure in bara
   * @param outletPressureBara outlet pressure in bara
   * @param inletDensityKgPerM3 inlet density in kg/m3
   * @param idealHeatCapacityRatio ideal gas ratio of heat capacities
   * @param xt pressure drop ratio factor of the valve
   * @return mass flow in kg/s
   */
  static double gasThroughControlValve(double cv, double inletPressureBara, double outletPressureBara,
      double inletDensityKgPerM3, double idealHeatCapacityRatio, double xt) {
    if (outletPressureBara >= inletPressureBara) {
      return 0.0;
    }
    // The equation needs a positive outlet pressure. The flow is choked long before this limit.
    double outlet = Math.max(outletPressureBara, 1.0e-6 * inletPressureBara);
    return ControlValveGasSizing_IEC_60534_2_1.massFlowForKv(cv * KV_PER_CV, inletPressureBara, outlet,
        inletDensityKgPerM3, idealHeatCapacityRatio, xt, 1.0) / SECONDS_PER_HOUR;
  }

  /**
   * Calculates the liquid flow through a control valve with the incompressible equation in IEC 60534-2-1.
   *
   * <p>
   * The flow follows the pressure drop until the liquid boils in the valve. The largest useful pressure drop is
   * F<sub>L</sub><sup>2</sup> (p<sub>1</sub> - F<sub>F</sub> p<sub>v</sub>), with F<sub>F</sub> = 0.96 - 0.28
   * &radic;(p<sub>v</sub> / p<sub>c</sub>). Without a vapour pressure the limit is not used, which gives a higher flow.
   * </p>
   *
   * @param fluid liquid before the valve; not changed
   * @param inlet inlet state from the same fluid
   * @param cv US flow coefficient
   * @param inletPressureBara inlet pressure in bara
   * @param outletPressureBara outlet pressure in bara
   * @param fl liquid pressure recovery factor of the valve
   * @param notes list that receives the method and any warning
   * @return mass flow in kg/s
   */
  static double liquidThroughControlValve(SystemInterface fluid, ReliefFluidState inlet, double cv,
      double inletPressureBara, double outletPressureBara, double fl, List<String> notes) {
    double pressureDrop = Math.max(0.0, inletPressureBara - outletPressureBara);
    double vapourPressure = bubblePointPressureBara(fluid, inlet.temperatureK);
    if (Double.isFinite(vapourPressure) && vapourPressure <= inletPressureBara) {
      double criticalPressure = averageCriticalPressureBara(fluid);
      double criticalRatioFactor = 0.96 - 0.28 * Math.sqrt(Math.min(1.0, vapourPressure / criticalPressure));
      double chokedDrop = fl * fl * (inletPressureBara - criticalRatioFactor * vapourPressure);
      if (chokedDrop < pressureDrop) {
        pressureDrop = chokedDrop;
        notes.add(String.format(Locale.ROOT,
            "Liquid flow is choked at a pressure drop of %.3g bar (vapour pressure %.3g bara, FL %.2f)", chokedDrop,
            vapourPressure, fl));
      }
    } else {
      notes.add("WARNING: vapour pressure not found; the flow is not limited by boiling in the valve and can be too "
          + "high");
    }
    return IecControlValveConstants.N6 * cv * KV_PER_CV * Math.sqrt(pressureDrop * inlet.densityKgPerM3)
        / SECONDS_PER_HOUR;
  }

  /**
   * Returns the product Cd A of an opening that passes the same liquid flow as a control valve. It follows from
   * N<sub>6</sub> K<sub>v</sub> &radic;(&Delta;p &rho;) in kg/h and bar being equal to Cd A &radic;(2 &rho; &Delta;p)
   * in SI units, and is the same as Cv = 38 Cd A with A in square inches.
   *
   * @param cv US flow coefficient
   * @return Cd A in m2
   */
  static double equivalentOpeningM2(double cv) {
    return IecControlValveConstants.N6 * cv * KV_PER_CV / SECONDS_PER_HOUR / Math.sqrt(2.0 * PA_PER_BAR);
  }

  /**
   * Finds the pressure where the liquid starts to boil at the inlet temperature.
   *
   * @param fluid liquid; not changed
   * @param temperatureK temperature in K
   * @return bubble point pressure in bara, or NaN when it is not found
   */
  private static double bubblePointPressureBara(SystemInterface fluid, double temperatureK) {
    try {
      SystemInterface state = fluid.clone();
      state.setTemperature(temperatureK);
      state.setPressure(1.01325, "bara");
      new ThermodynamicOperations(state).bubblePointPressureFlash(false);
      double pressure = state.getPressure("bara");
      return pressure > 0.0 ? pressure : Double.NaN;
    } catch (Exception ex) {
      return Double.NaN;
    }
  }

  /**
   * Returns the mole average of the critical pressures, which is the usual estimate for the liquid factor
   * F<sub>F</sub>.
   *
   * @param fluid mixture
   * @return average critical pressure in bara
   */
  private static double averageCriticalPressureBara(SystemInterface fluid) {
    double sum = 0.0;
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      sum += fluid.getPhase(0).getComponent(i).getz() * fluid.getPhase(0).getComponent(i).getPC();
    }
    return sum;
  }
}

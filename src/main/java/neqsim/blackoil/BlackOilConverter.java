package neqsim.blackoil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Converter from a compositional (EOS) NeqSim fluid to a Black-Oil PVT table + stream.
 *
 * <p>
 * Units follow {@link neqsim.blackoil.BlackOilPVTTable}: pressure in bar, Rs in Sm3/Sm3, Rv in Sm3/Sm3, formation
 * volume factors in rm3/Sm3 and <b>viscosities in Pa.s</b>. Multiply viscosity by 1000 when writing a reservoir
 * simulator deck, which expects cP.
 *
 * @author esol
 */
public class BlackOilConverter {
  /** Pressure tolerance in bar of the bubble-point refinement between grid nodes. */
  private static final double BUBBLE_POINT_TOLERANCE_BAR = 0.05;

  /**
   * Result class to hold the output of the conversion.
   */
  public static class Result {
    public BlackOilPVTTable pvt;
    /** Limits of the live-oil/dry-gas approximation, including uncovered single-phase or condensate cases. */
    public neqsim.pvtsimulation.util.BlackOilTableValidator.ValidationResult liveOilValidation;
    public SystemBlackOil blackOilSystem;
    public double rho_o_sc;
    public double rho_g_sc;
    public double rho_w_sc;

    /**
     * Bubble point in bar: the highest pressure at which free gas is present.
     *
     * <p>
     * For an oil the value is refined between the bracketing grid nodes to within 0.05 bar, and a table record is added
     * at that pressure, so Rs above the bubble point is the full solution GOR. For a retrograde gas condensate free gas
     * is present at every pressure, so this degenerates to the top of the pressure grid and carries no meaning; use
     * {@link #saturationPressure} instead.
     */
    public double bubblePoint;

    /**
     * Highest pressure at which two hydrocarbon phases coexist.
     *
     * <p>
     * This is the bubble point of an oil and the dew point of a gas condensate, so it is the quantity to use when the
     * fluid type is not known in advance. NaN when the fluid is single-phase over the whole grid.
     */
    public double saturationPressure;

    /**
     * True when the fluid is single-phase gas at the top of the pressure grid and drops out liquid below the saturation
     * pressure, i.e. a retrograde gas condensate.
     *
     * <p>
     * A retrograde fluid needs a vaporised-oil (PVTG) treatment; a standard black-oil PVTO/PVDG table cannot represent
     * its liquid dropout.
     */
    public boolean retrogradeCondensate;
  }

  /**
   * Convert live oil at 1.01325 bara and 288.15 K stock-tank conditions and require a valid dry-gas export table.
   *
   * @param eosFluid reservoir fluid
   * @param temperatureK reservoir temperature in kelvin
   * @param pressuresBara absolute pressure grid spanning the bubble point
   * @return validated live-oil result
   * @throws IllegalArgumentException for invalid inputs or a failed live-oil validation
   */
  public static Result convertLiveOil(SystemInterface eosFluid, double temperatureK, double[] pressuresBara) {
    Result result = convert(eosFluid, temperatureK, pressuresBara, 1.01325, 288.15);
    if (!result.liveOilValidation.isValid()) {
      throw new IllegalArgumentException(result.liveOilValidation.getReport());
    }
    return result;
  }

  /**
   * Convert an EOS fluid using pressure before temperature for the stock-tank conditions.
   *
   * @param eosFluid a {@link neqsim.thermo.system.SystemInterface} object
   * @param Tref reservoir temperature in kelvin
   * @param pGrid distinct positive absolute pressures in bar
   * @param Pstd standard pressure in bara, typically 1.01325
   * @param Tstd standard temperature in kelvin, typically 288.15
   * @throws IllegalArgumentException for invalid reference conditions or pressure grid
   * @return a {@link neqsim.blackoil.BlackOilConverter.Result} object
   */
  public static Result convert(SystemInterface eosFluid, double Tref, double[] pGrid, double Pstd, double Tstd) {
    Objects.requireNonNull(eosFluid, "eosFluid == null");
    if (pGrid == null || pGrid.length < 2) {
      throw new IllegalArgumentException("pGrid must have >= 2 points");
    }
    if (!(Pstd > 0.0 && Tstd > 0.0 && Tref > 0.0) || !Double.isFinite(Pstd) || !Double.isFinite(Tstd)
        || !Double.isFinite(Tref) || (Pstd > 100.0 && Tstd < 10.0)) {
      throw new IllegalArgumentException("Check reference conditions: pass Pstd in bara BEFORE Tstd in kelvin"
          + " (e.g. 1.01325, 288.15) and Tref in kelvin");
    }
    double[] P = Arrays.stream(pGrid).sorted().toArray();
    for (int i = 0; i < P.length; i++) {
      if (!(P[i] > 0.0) || !Double.isFinite(P[i]) || (i > 0 && P[i] == P[i - 1])) {
        throw new IllegalArgumentException("pGrid requires distinct finite positive pressures in bara");
      }
    }

    StdTotals stdTotals = computeStdTotalsFromWhole(eosFluid, Pstd, Tstd);

    List<BlackOilPVTTable.Record> recs = new ArrayList<>();
    List<PerPressureProps> propsByPressure = new ArrayList<>();
    double bubblePoint = Double.NaN;

    double rho_o_sc = Double.NaN;
    double rho_g_sc = Double.NaN;
    double rho_w_sc = Double.NaN;
    BlackOilPVTTable.Record lastRecWithGas = null;

    for (double p : P) {
      PerPressureProps props = evalAtPressure(eosFluid, Tref, p, Pstd, Tstd);
      propsByPressure.add(props);
      if (!Double.isNaN(props.rho_o_sc)) {
        rho_o_sc = props.rho_o_sc;
      }
      if (!Double.isNaN(props.rho_g_sc)) {
        rho_g_sc = props.rho_g_sc;
      }
      if (!Double.isNaN(props.rho_w_sc)) {
        rho_w_sc = props.rho_w_sc;
      }
      recs.add(new BlackOilPVTTable.Record(p, props.Rs, props.Bo, props.mu_o, props.Bg, props.mu_g, props.Rv, props.Bw,
          props.mu_w));
      if (props.hasFreeGas) {
        lastRecWithGas = recs.get(recs.size() - 1);
      }
    }

    // Reuse the flashes already done above rather than repeating them per pressure.
    for (int i = P.length - 1; i >= 0; i--) {
      if (propsByPressure.get(i).hasFreeGas) {
        bubblePoint = P[i];
        break;
      }
    }
    if (Double.isNaN(bubblePoint)) {
      bubblePoint = P[0];
    }

    double saturationPressure = Double.NaN;
    for (int i = P.length - 1; i >= 0; i--) {
      PerPressureProps props = propsByPressure.get(i);
      if (props.hasFreeGas && props.hasFreeOil) {
        saturationPressure = P[i];
        break;
      }
    }
    PerPressureProps atTop = propsByPressure.get(P.length - 1);
    boolean retrograde = !Double.isNaN(saturationPressure) && atTop.hasFreeGas && !atTop.hasFreeOil;

    // Refine an oil bubble point between the highest two-phase grid node and the next single-phase node, so the
    // saturation pressure and the solution GOR above it are not biased low by up to one grid step.
    int pbIndex = Arrays.binarySearch(P, bubblePoint);
    if (!retrograde && pbIndex >= 0 && pbIndex < P.length - 1 && propsByPressure.get(pbIndex).hasFreeGas
        && propsByPressure.get(pbIndex).hasFreeOil) {
      double refined = refineBubblePoint(eosFluid, Tref, P[pbIndex], P[pbIndex + 1]);
      if (refined > P[pbIndex] + BUBBLE_POINT_TOLERANCE_BAR) {
        PerPressureProps props = evalAtPressure(eosFluid, Tref, refined, Pstd, Tstd);
        if (props.hasFreeGas) {
          BlackOilPVTTable.Record rec = new BlackOilPVTTable.Record(refined, props.Rs, props.Bo, props.mu_o, props.Bg,
              props.mu_g, props.Rv, props.Bw, props.mu_w);
          recs.add(pbIndex + 1, rec);
          lastRecWithGas = rec;
          if (saturationPressure == bubblePoint) {
            saturationPressure = refined;
          }
          bubblePoint = refined;
        }
      }
    }

    double rsAtPb = interpolateRsAt(recs, bubblePoint);
    for (int i = 0; i < recs.size(); i++) {
      BlackOilPVTTable.Record r = recs.get(i);
      if (r.p > bubblePoint) {
        recs.set(i, new BlackOilPVTTable.Record(r.p, rsAtPb, r.Bo, r.mu_o, r.Bg, r.mu_g, r.Rv, r.Bw, r.mu_w));
      }
    }

    if (lastRecWithGas != null) {
      double lastBg = lastRecWithGas.Bg;
      double lastMug = lastRecWithGas.mu_g;
      double lastRv = lastRecWithGas.Rv;
      for (int i = 0; i < recs.size(); i++) {
        BlackOilPVTTable.Record r = recs.get(i);
        if (r.p > bubblePoint) {
          recs.set(i, new BlackOilPVTTable.Record(r.p, r.Rs, r.Bo, r.mu_o, lastBg, lastMug, lastRv, r.Bw, r.mu_w));
        }
      }
    }

    if (Double.isNaN(rho_o_sc) || Double.isNaN(rho_g_sc) || Double.isNaN(rho_w_sc)) {
      if (Double.isNaN(rho_o_sc) && stdTotals.rho_o_sc > 0) {
        rho_o_sc = stdTotals.rho_o_sc;
      }
      if (Double.isNaN(rho_g_sc) && stdTotals.rho_g_sc > 0) {
        rho_g_sc = stdTotals.rho_g_sc;
      }
      if (Double.isNaN(rho_w_sc) && stdTotals.rho_w_sc > 0) {
        rho_w_sc = stdTotals.rho_w_sc;
      }
    }

    BlackOilPVTTable pvt = new BlackOilPVTTable(recs, bubblePoint);
    SystemBlackOil sys = new SystemBlackOil(pvt, rho_o_sc, rho_g_sc, rho_w_sc);
    sys.setStdTotals(stdTotals.O_std, stdTotals.G_std, stdTotals.W_std);
    sys.setPressure(eosFluid.getPressure());
    sys.setTemperature(eosFluid.getTemperature());

    Result out = new Result();
    out.pvt = pvt;
    out.liveOilValidation = pvt.validateLiveOil();
    if (!(rho_o_sc > rho_g_sc && rho_g_sc > 0 && Double.isFinite(rho_o_sc))) {
      out.liveOilValidation.addError("Expected finite positive surface gas density below stock-tank oil density");
    }
    if (retrograde) {
      out.liveOilValidation.addError("Retrograde fluid requires vaporised-oil tables");
    }
    out.blackOilSystem = sys;
    out.rho_o_sc = rho_o_sc;
    out.rho_g_sc = rho_g_sc;
    out.rho_w_sc = rho_w_sc;
    out.bubblePoint = bubblePoint;
    out.saturationPressure = saturationPressure;
    out.retrogradeCondensate = retrograde;
    return out;
  }

  private static class StdTotals {
    double O_std;
    double G_std;
    double W_std;
    double rho_o_sc;
    double rho_g_sc;
    double rho_w_sc;
  }

  /**
   * Bisects the bubble point between a pressure with free gas and a higher pressure without it.
   *
   * @param fluid the compositional fluid
   * @param tRef reservoir temperature in K
   * @param pGas pressure in bar at which free gas and oil coexist
   * @param pSingle higher pressure in bar at which no free gas is present
   * @return the highest pressure in bar found with free gas, within {@link #BUBBLE_POINT_TOLERANCE_BAR}
   */
  private static double refineBubblePoint(SystemInterface fluid, double tRef, double pGas, double pSingle) {
    double lo = pGas;
    double hi = pSingle;
    while (hi - lo > BUBBLE_POINT_TOLERANCE_BAR) {
      double mid = 0.5 * (lo + hi);
      if (hasFreeGasAndOil(fluid, tRef, mid)) {
        lo = mid;
      } else {
        hi = mid;
      }
    }
    return lo;
  }

  /**
   * Checks whether gas and oil coexist after a TP flash.
   *
   * @param fluid the compositional fluid (not modified)
   * @param tRef temperature in K
   * @param p pressure in bar
   * @return true when both a gas and an oil phase are present
   */
  private static boolean hasFreeGasAndOil(SystemInterface fluid, double tRef, double p) {
    SystemInterface f = fluid.clone();
    f.setTemperature(tRef);
    f.setPressure(p);
    new ThermodynamicOperations(f).TPflash();
    return findGasPhase(f) != null && findOilPhase(f) != null;
  }

  private static StdTotals computeStdTotalsFromWhole(SystemInterface fluid, double Pstd, double Tstd) {
    try {
      SystemInterface f = fluid.clone();
      f.setPressure(Pstd);
      f.setTemperature(Tstd);
      ThermodynamicOperations ops = new ThermodynamicOperations(f);
      ops.TPflash();
      f.initProperties();

      StdTotals s = new StdTotals();
      PhaseInterface oil = findOilPhase(f);
      PhaseInterface gas = findGasPhase(f);
      PhaseInterface wat = findWaterPhase(f);

      if (oil != null) {
        double V = phaseVolume(oil);
        s.O_std = V;
        s.rho_o_sc = phaseDensity(oil);
      }
      if (gas != null) {
        double V = phaseVolume(gas);
        s.G_std = V;
        s.rho_g_sc = phaseDensity(gas);
      }
      if (wat != null) {
        double V = phaseVolume(wat);
        s.W_std = V;
        s.rho_w_sc = phaseDensity(wat);
      }
      return s;
    } catch (Exception e) {
      throw new RuntimeException("Failed stock flash of whole fluid: " + e.getMessage(), e);
    }
  }

  private static class PerPressureProps {
    double Rs = 0.0;
    double Bo = 1.0;
    double mu_o = Double.NaN;
    double Bg = Double.NaN;
    double mu_g = Double.NaN;
    double Rv = 0.0;
    double Bw = Double.NaN;
    double mu_w = Double.NaN;
    boolean hasFreeGas = false;
    boolean hasFreeOil = false;
    double rho_o_sc = Double.NaN;
    double rho_g_sc = Double.NaN;
    double rho_w_sc = Double.NaN;
  }

  private static PerPressureProps evalAtPressure(SystemInterface base, double Tref, double p, double Pstd,
      double Tstd) {
    try {
      SystemInterface f = base.clone();
      f.setTemperature(Tref);
      f.setPressure(p);
      ThermodynamicOperations ops = new ThermodynamicOperations(f);
      ops.TPflash();

      PerPressureProps out = new PerPressureProps();

      PhaseInterface oil = findOilPhase(f);
      PhaseInterface gas = findGasPhase(f);
      PhaseInterface wat = findWaterPhase(f);

      if (oil != null) {
        out.hasFreeOil = true;
        SystemInterface oilComp = phaseAsStandaloneSystem(base, oil, Tref, p);
        ThermodynamicOperations oilResOps = new ThermodynamicOperations(oilComp);
        oilResOps.TPflash();
        oilComp.initProperties();
        PhaseInterface oilRes = singleOr(findOilPhase(oilComp), oilComp);
        double V_res_liq = (oilRes != null) ? phaseVolume(oilRes) : totalVolume(oilComp);
        double mu_o = (oilRes != null) ? oilRes.getViscosity() : Double.NaN;

        SystemInterface oilStd = oilComp.clone();
        oilStd.setPressure(Pstd);
        oilStd.setTemperature(Tstd);
        ThermodynamicOperations oilStdOps = new ThermodynamicOperations(oilStd);
        oilStdOps.TPflash();
        oilStd.initProperties();
        PhaseInterface oilStdOil = findOilPhase(oilStd);
        PhaseInterface oilStdGas = findGasPhase(oilStd);

        double V_std_oil = (oilStdOil != null) ? phaseVolume(oilStdOil) : 0.0;
        double V_std_gas = (oilStdGas != null) ? phaseVolume(oilStdGas) : 0.0;

        out.mu_o = mu_o;
        out.Bo = (V_std_oil > 0.0) ? (V_res_liq / V_std_oil) : 1.0;
        out.Rs = (V_std_oil > 0.0) ? (V_std_gas / V_std_oil) : 0.0;

        if (oilStdOil != null) {
          out.rho_o_sc = phaseDensity(oilStdOil);
        }
        if (oilStdGas != null) {
          out.rho_g_sc = phaseDensity(oilStdGas);
        }
      }

      if (gas != null) {
        out.hasFreeGas = true;
        SystemInterface gasComp = phaseAsStandaloneSystem(base, gas, Tref, p);

        ThermodynamicOperations gasResOps = new ThermodynamicOperations(gasComp);
        gasResOps.TPflash();
        gasComp.initProperties();
        PhaseInterface gasRes = singleOr(findGasPhase(gasComp), gasComp);
        double V_res_gas = (gasRes != null) ? phaseVolume(gasRes) : totalVolume(gasComp);
        double mu_g = (gasRes != null) ? gasRes.getViscosity() : Double.NaN;

        SystemInterface gasStd = gasComp.clone();
        gasStd.setPressure(Pstd);
        gasStd.setTemperature(Tstd);
        ThermodynamicOperations gasStdOps = new ThermodynamicOperations(gasStd);
        gasStdOps.TPflash();
        gasStd.initProperties();
        PhaseInterface gasStdGas = findGasPhase(gasStd);
        PhaseInterface gasStdOil = findOilPhase(gasStd);
        double V_std_gas = (gasStdGas != null) ? phaseVolume(gasStdGas) : 0.0;
        double V_std_oil = (gasStdOil != null) ? phaseVolume(gasStdOil) : 0.0;

        out.mu_g = mu_g;
        out.Bg = (V_std_gas > 0.0) ? (V_res_gas / V_std_gas) : out.Bg;
        out.Rv = (V_std_gas > 0.0) ? (V_std_oil / V_std_gas) : 0.0;

        if (gasStdGas != null) {
          out.rho_g_sc = phaseDensity(gasStdGas);
        }
        if (gasStdOil != null && Double.isNaN(out.rho_o_sc)) {
          out.rho_o_sc = phaseDensity(gasStdOil);
        }
      }

      if (wat != null) {
        SystemInterface wRes = phaseAsStandaloneSystem(base, wat, Tref, p);
        ThermodynamicOperations wOps = new ThermodynamicOperations(wRes);
        wOps.TPflash();
        wRes.initProperties();
        PhaseInterface wPhase = findWaterPhase(wRes);
        double rho_w_res = (wPhase != null) ? phaseDensity(wPhase) : Double.NaN;
        double mu_w = (wPhase != null) ? wPhase.getViscosity() : Double.NaN;

        SystemInterface wStd = wRes.clone();
        wStd.setPressure(Pstd);
        wStd.setTemperature(Tstd);
        ThermodynamicOperations wStdOps = new ThermodynamicOperations(wStd);
        wStdOps.TPflash();
        wStd.initProperties();
        PhaseInterface wStdPhase = findWaterPhase(wStd);
        double rho_w_std = (wStdPhase != null) ? phaseDensity(wStdPhase) : Double.NaN;

        if (!Double.isNaN(rho_w_res) && !Double.isNaN(rho_w_std) && rho_w_res > 0) {
          out.Bw = rho_w_std / rho_w_res;
          out.mu_w = mu_w;
          out.rho_w_sc = rho_w_std;
        }
      }

      return out;
    } catch (Exception e) {
      throw new RuntimeException("evalAtPressure failed at P=" + p + ": " + e.getMessage(), e);
    }
  }

  private static double interpolateRsAt(List<BlackOilPVTTable.Record> recs, double p) {
    if (recs.isEmpty()) {
      return 0.0;
    }
    if (p <= recs.get(0).p) {
      return recs.get(0).Rs;
    }
    if (p >= recs.get(recs.size() - 1).p) {
      return recs.get(recs.size() - 1).Rs;
    }
    for (int i = 0; i < recs.size() - 1; i++) {
      BlackOilPVTTable.Record a = recs.get(i);
      BlackOilPVTTable.Record b = recs.get(i + 1);
      if (p >= a.p && p <= b.p) {
        double t = (p - a.p) / (b.p - a.p);
        return a.Rs * (1.0 - t) + b.Rs * t;
      }
    }
    return recs.get(recs.size() - 1).Rs;
  }

  /**
   * Returns the hydrocarbon phases ordered by density when two or more coexist.
   *
   * <p>
   * Near the critical point (for example CO2-rich live oils just below the bubble point) both coexisting hydrocarbon
   * phases can be typed as "oil". The type name then no longer separates them, so density does: the lighter phase is
   * the gas and the denser phase the oil.
   *
   * @param s the flashed system
   * @return a two-element array {lightest, densest}, or null when fewer than two hydrocarbon phases exist
   */
  private static PhaseInterface[] lightAndDenseHydrocarbonPhases(SystemInterface s) {
    PhaseInterface light = null;
    PhaseInterface dense = null;
    int count = 0;
    for (int i = 0; i < s.getNumberOfPhases(); i++) {
      PhaseInterface p = s.getPhase(i);
      if (isMostlyWater(p) || hydrocarbonFraction(p) <= 1e-6) {
        continue;
      }
      count++;
      double rho = rawDensity(p);
      if (light == null || rho < rawDensity(light)) {
        light = p;
      }
      if (dense == null || rho > rawDensity(dense)) {
        dense = p;
      }
    }
    if (count < 2 || light == dense) {
      return null;
    }
    return new PhaseInterface[] {light, dense};
  }

  /**
   * Phase density used only to order coexisting phases. The unit-less accessor is used because it is valid directly
   * after a flash, before {@code initProperties()}.
   *
   * @param p the phase
   * @return density, or 0 if it cannot be evaluated
   */
  private static double rawDensity(PhaseInterface p) {
    try {
      double rho = p.getDensity();
      return Double.isFinite(rho) ? rho : 0.0;
    } catch (Throwable t) {
      return 0.0;
    }
  }

  /**
   * Returns the given phase, or the system's only phase when the lookup found none.
   *
   * <p>
   * A phase taken out of a near-critical two-phase split and re-flashed alone is single-phase, but its type name can be
   * either "gas" or "oil". The single phase is then the one wanted, whatever it is called.
   *
   * @param found the phase found by type, or null
   * @param s the re-flashed standalone system
   * @return the phase to use, or null when the system has more than one phase and none matched
   */
  private static PhaseInterface singleOr(PhaseInterface found, SystemInterface s) {
    if (found != null) {
      return found;
    }
    return s.getNumberOfPhases() == 1 ? s.getPhase(0) : null;
  }

  private static PhaseInterface findOilPhase(SystemInterface s) {
    PhaseInterface[] pair = lightAndDenseHydrocarbonPhases(s);
    if (pair != null) {
      return pair[1];
    }
    for (int i = 0; i < s.getNumberOfPhases(); i++) {
      PhaseInterface p = s.getPhase(i);
      String type = safeTypeName(p);
      if ((type.contains("liquid") || type.equals("oil")) && hydrocarbonFraction(p) > 1e-6 && !isMostlyWater(p)) {
        return p;
      }
    }
    return null;
  }

  private static PhaseInterface findGasPhase(SystemInterface s) {
    PhaseInterface[] pair = lightAndDenseHydrocarbonPhases(s);
    if (pair != null) {
      return pair[0];
    }
    for (int i = 0; i < s.getNumberOfPhases(); i++) {
      PhaseInterface p = s.getPhase(i);
      String type = safeTypeName(p);
      if (type.contains("gas") && hydrocarbonFraction(p) > 1e-6) {
        return p;
      }
    }
    return null;
  }

  private static PhaseInterface findWaterPhase(SystemInterface s) {
    for (int i = 0; i < s.getNumberOfPhases(); i++) {
      PhaseInterface p = s.getPhase(i);
      if (isMostlyWater(p)) {
        return p;
      }
    }
    return null;
  }

  private static String safeTypeName(PhaseInterface p) {
    try {
      return p.getPhaseTypeName().toLowerCase();
    } catch (Throwable t) {
      return "";
    }
  }

  private static boolean isMostlyWater(PhaseInterface p) {
    try {
      if (p.hasComponent("water")) {
        double xw = p.getComponent("water").getx();
        if (xw > 0.8) {
          return true;
        }
      }
    } catch (Throwable ignored) {
    }
    return false;
  }

  private static double hydrocarbonFraction(PhaseInterface p) {
    try {
      double xw = (p.hasComponent("water")) ? p.getComponent("water").getx() : 0.0;
      return Math.max(0.0, 1.0 - xw);
    } catch (Throwable t) {
      return 1.0;
    }
  }

  private static double totalVolume(SystemInterface s) {
    try {
      double V = s.getCorrectedVolume();
      if (V > 0.0 && Double.isFinite(V)) {
        return V;
      }
    } catch (Throwable ignored) {
    }
    return s.getVolume();
  }

  /**
   * Volume-shift corrected phase volume in m3. The uncorrected EOS volume must not be used here: for a fluid with
   * Peneloux volume translation the shift differs between the reservoir and stock-tank compositions, so it does not
   * cancel in the Bo, Bg and Rs ratios.
   *
   * @param p the phase
   * @return the corrected phase volume in m3, or NaN if it cannot be evaluated
   */
  private static double phaseVolume(PhaseInterface p) {
    try {
      double V = p.getCorrectedVolume();
      if (V > 0.0 && Double.isFinite(V)) {
        return V;
      }
    } catch (Throwable ignored) {
    }
    double mass = p.getMass();
    double rho = phaseDensity(p);
    return (rho > 0) ? (mass / rho) : Double.NaN;
  }

  /**
   * Volume-shift corrected mass density of a phase in kg/m3.
   *
   * @param p the phase
   * @return the corrected density in kg/m3, or the uncorrected EOS density if the physical properties are unavailable
   */
  private static double phaseDensity(PhaseInterface p) {
    try {
      double rho = p.getDensity("kg/m3");
      if (rho > 0.0 && Double.isFinite(rho)) {
        return rho;
      }
    } catch (Throwable ignored) {
    }
    return p.getDensity();
  }

  private static SystemInterface phaseAsStandaloneSystem(SystemInterface base, PhaseInterface phase, double T, double P)
      throws Exception {
    SystemInterface sys = base.clone();
    sys.setTemperature(T);
    sys.setPressure(P);
    int nc = sys.getPhase(0).getNumberOfComponents();
    double[] z = new double[nc];
    for (int i = 0; i < nc; i++) {
      String name = sys.getPhase(0).getComponent(i).getComponentName();
      double xi = 0.0;
      try {
        if (phase.getComponent(name) != null) {
          xi = phase.getComponent(name).getx();
        }
      } catch (Throwable ignored) {
      }
      z[i] = Math.max(0.0, xi);
    }
    double sum = Arrays.stream(z).sum();
    if (sum <= 0) {
      throw new IllegalArgumentException("Phase composition empty when building standalone system");
    }
    for (int i = 0; i < z.length; i++) {
      z[i] /= sum;
    }
    // Rebuilding from an emptied fluid clears the stale phase and K-value state left by
    // the parent flash; setMolarComposition() keeps it and the next flash can converge to
    // the trivial single-phase solution, silently reporting Rs = 0 for a live oil.
    sys.setEmptyFluid();
    for (int i = 0; i < nc; i++) {
      sys.addComponent(i, z[i]);
    }
    sys.setTemperature(T);
    sys.setPressure(P);
    return sys;
  }
}

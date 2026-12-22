package neqsim.thermo.system;

import java.util.Map;
import java.util.function.BooleanSupplier;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionConcentrationBasis;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionDataSource;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;

/**
 * Coupled gas and aqueous inventory refinement for the standard CO2, water and MDEA reaction set.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class ReactiveAmineFlash {
  /** Utility class. */
  private ReactiveAmineFlash() {
  }

  /**
   * Restrict the refinement to the qualified reaction basis and an aqueous phase with a gas or vanishing trial.
   *
   * @param fluid ordered TP flash state
   * @return true for the eight-species standard MDEA system
   */
  public static boolean appliesTo(SystemInterface fluid) {
    if (fluid.getClass() != SystemElectrolyteCPAstatoil.class || !fluid.isChemicalSystem()
        || fluid.getChemicalReactionDataSource() != ChemicalReactionDataSource.STANDARD || fluid.getHydrateCheck()
        || fluid.doSolidPhaseCheck() || fluid.isMultiphaseWaxCheck() || fluid.isForcePhaseTypes()
        || fluid.getNumberOfPhases() != 2 || fluid.getPhase(1).getType() != PhaseType.AQUEOUS
        || fluid.getNumberOfComponents() != 8) {
      return false;
    }
    // K = phi(liquid) / phi(gas) assumes equal phase pressures for every projection.
    if (fluid.getPhase(0).getPressure() != fluid.getPhase(1).getPressure()) {
      return false;
    }
    // On a pressure restart the incipient vapor can select a dense root. Only test this extra endpoint
    // for an ordinary flash with a vanishing trial, never for a finite liquid-liquid split.
    if (fluid.getPhase(0).getType() != PhaseType.GAS && (fluid.doMultiPhaseCheck() || fluid.getBeta(0) > 1.0e-10)) {
      return false;
    }
    for (String name : new String[] {"CO2", "water", "MDEA", "MDEA+", "H3O+", "OH-", "HCO3-", "CO3--"}) {
      if (!fluid.hasComponent(name)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Predict the ionic inventory before falling back to full aqueous speciation. The reaction solver changes phase moles
   * only. Rebuilding z from those amounts prevents the next Rachford-Rice step from undoing the reaction. Test the
   * chemical residual on the phase-equilibrated state, including the last projection (issue #5950).
   *
   * @param fluid ordered reactive fluid
   * @param projectPhaseSplit constrained ionic Rachford-Rice solve that checks molecular fugacities and balance
   * @return refined fluid, a stable liquid replacement, or null for an inconclusive dense trial
   */
  public static SystemInterface solve(SystemInterface fluid, BooleanSupplier projectPhaseSplit) {
    if (fluid.getPhase(0).getType() != PhaseType.GAS) {
      return tryStableLiquid(fluid);
    }
    if (fluid.getChemicalReactionConcentrationBasis() == ChemicalReactionConcentrationBasis.MOLE_FRACTION) {
      double[] feed = new double[fluid.getNumberOfComponents()];
      for (int i = 0; i < feed.length; i++) {
        feed[i] = fluid.getPhase(0).getComponent(i).getNumberOfmoles();
      }
      SystemInterface result = tryCoupledPrediction(fluid, projectPhaseSplit);
      if (result != null) {
        return result;
      }
      // A failed prediction is not evidence of phase disappearance. Restart the full alternating solve
      // from the conserved feed. Its first projection rebuilds the phase compositions before speciation.
      setInventory(fluid, feed, feed, 0.0);
    }
    return solveWithSpeciation(fluid, projectPhaseSplit);
  }

  /**
   * Iterate on the inventory at fixed gas and aqueous equilibrium. Only the predictor freezes activities. The
   * projection refreshes both phases and the reaction residuals are evaluated from that same state.
   *
   * @param fluid ordered reactive fluid
   * @param projectPhaseSplit constrained split with fugacity and material balance checks
   * @return a verified endpoint, or null to restart with full aqueous speciation
   */
  private static SystemInterface tryCoupledPrediction(SystemInterface fluid, BooleanSupplier projectPhaseSplit) {
    PhaseInterface gas = fluid.getPhase(0);
    int carbonDioxide = gas.getComponent("CO2").getComponentNumber();
    double[] previous = new double[fluid.getNumberOfComponents()];
    double[] current = new double[previous.length];
    double previousResidual = Double.NaN;
    boolean extrapolated = false;
    for (int step = 0; step < 12; step++) {
      if (!projectPhaseSplit.getAsBoolean()) {
        if (!extrapolated) {
          return tryStableLiquid(fluid);
        }
        // Recheck the unaccelerated inventory before treating a lost gas root as absorption.
        setInventory(fluid, previous, previous, 0.0);
        previousResidual = Double.NaN;
        if (!projectPhaseSplit.getAsBoolean()) {
          return tryStableLiquid(fluid);
        }
      }
      Map<String, Double> residuals = fluid.getChemicalReactionOperations().getReactionLogResiduals();
      if (residuals.size() != 4 || !residuals.containsKey("CO2water") || !residuals.containsKey("waterreac")
          || !residuals.containsKey("carbonate") || !residuals.containsKey("MDEAprot")
          || !(Math.abs(fluid.getChemicalReactionOperations().getReactivePhaseChargeMoles()) <= 1.0e-10)) {
        return null;
      }
      double maximum = 0.0;
      for (double residual : residuals.values()) {
        maximum = Math.max(maximum, Math.abs(residual));
      }
      // Target a tighter residual for the inexpensive prediction. The full solve retains its 2e-6 limit.
      if (maximum <= 1.0e-8) {
        return updateRatios(fluid);
      }
      if (!predictInventory(fluid.getPhase(1), residuals, current)) {
        // The gas reservoir approximation can demand more carbon than is available. Only an independently
        // equilibrated aqueous state that passes the incipient vapor test may terminate the flash here.
        return current[carbonDioxide] <= 0.0 ? tryStableLiquid(fluid) : null;
      }
      double residual = current[carbonDioxide] - gas.getComponent(carbonDioxide).getNumberOfmoles();
      double weight = secantWeight(previous, current, previousResidual, residual);
      setInventory(fluid, current, previous, weight);
      extrapolated = weight != 0.0;
      previousResidual = residual;
      double[] spare = previous;
      previous = current;
      current = spare;
    }
    return null;
  }

  /**
   * Predict the four standard reactions at frozen neutral activities, ion activity coefficients and liquid amount. This
   * reduction is derived here from the signed NeqSim residuals r = ln(Q/K) in ChemicalReaction. No independent
   * equilibrium constants are fitted. If u is the ratio of new to old hydronium moles, CO2water gives bicarbonate
   * multiplied by exp(-r)/u. Carbonate dissociation contributes a second factor of 1/u. Water dissociation scales
   * hydroxide by 1/u, while MDEAprot consumes MDEA+ and produces H3O+, so the positive ions both scale with u.
   *
   * @param liquid phase with the current species totals and projected aqueous composition
   * @param residuals signed log residuals keyed by the standard reaction identifiers
   * @param amounts output species totals in mol
   * @return true for a finite, strictly positive candidate
   */
  private static boolean predictInventory(PhaseInterface liquid, Map<String, Double> residuals, double[] amounts) {
    int hydronium = liquid.getComponent("H3O+").getComponentNumber();
    int hydroxide = liquid.getComponent("OH-").getComponentNumber();
    int bicarbonate = liquid.getComponent("HCO3-").getComponentNumber();
    int carbonate = liquid.getComponent("CO3--").getComponentNumber();
    int protonated = liquid.getComponent("MDEA+").getComponentNumber();
    for (int i = 0; i < amounts.length; i++) {
      amounts[i] = liquid.getComponent(i).getNumberOfmoles();
    }
    double acid = residuals.get("CO2water");
    double mono = amounts[bicarbonate] * Math.exp(-acid);
    double di = amounts[carbonate] * Math.exp(-acid - residuals.get("carbonate"));
    double base = amounts[hydroxide] * Math.exp(-residuals.get("waterreac"));
    double amine = amounts[protonated] * Math.exp(residuals.get("MDEAprot"));
    double scale = chargeScale(amine + amounts[hydronium], mono + base, di);
    double carbonUptake = (mono / scale - amounts[bicarbonate]) + (di / (scale * scale) - amounts[carbonate]);
    double newHydronium = amounts[hydronium] * scale;
    double newHydroxide = base / scale;

    // Conserve inorganic carbon and amine across both phases. Oxygen balance then gives the water change:
    // each carbon converted from CO2 to bicarbonate or carbonate requires one additional oxygen atom.
    amounts[liquid.getComponent("CO2").getComponentNumber()] -= carbonUptake;
    amounts[liquid.getComponent("MDEA").getComponentNumber()] -= amine * scale - amounts[protonated];
    amounts[liquid.getComponent("water").getComponentNumber()] -= carbonUptake + (newHydronium - amounts[hydronium])
        + (newHydroxide - amounts[hydroxide]);
    amounts[protonated] = amine * scale;
    amounts[bicarbonate] = mono / scale;
    amounts[carbonate] = di / (scale * scale);
    amounts[hydronium] = newHydronium;
    amounts[hydroxide] = newHydroxide;
    for (double amount : amounts) {
      if (!(amount > 0.0) || !Double.isFinite(amount)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Solve electroneutrality for the positive hydronium multiplier u. The charge function P u - B/u - 2 C/u^2 is
   * increasing and concave. Each anion term alone gives a lower bound on the root, so Newton steps from the larger
   * bound approach it from below. Reject degenerate or unconverged predictors.
   *
   * @param positive P, unscaled positive ion amounts in mol
   * @param monovalent B, unscaled singly charged anions in mol
   * @param divalent C, unscaled carbonate amount in mol
   * @return dimensionless hydronium multiplier, or NaN if the charge equation cannot be solved
   */
  private static double chargeScale(double positive, double monovalent, double divalent) {
    double u = Math.max(Math.sqrt(monovalent / positive), Math.cbrt(2.0 * divalent / positive));
    for (int i = 0; i < 8; i++) {
      double single = monovalent / u;
      double twice = 2.0 * divalent / (u * u);
      double charge = positive * u - single - twice;
      if (Math.abs(charge) <= 1.0e-14 * positive * u) {
        return u;
      }
      u -= charge / (positive + (single + 2.0 * twice) / u);
    }
    return Double.NaN;
  }

  /**
   * Use full aqueous equilibrium when the reduced equations are unsuitable or fail to converge.
   *
   * @param fluid reactive fluid with its original inventory
   * @param projectPhaseSplit constrained phase equilibrium calculation
   * @return verified coupled endpoint
   */
  private static SystemInterface solveWithSpeciation(SystemInterface fluid, BooleanSupplier projectPhaseSplit) {
    PhaseInterface gas = fluid.getPhase(0);
    PhaseInterface aqueous = fluid.getPhase(1);
    // Rachford and Rice, JPT 4 (1952), 19-20, DOI 10.2118/952327-G. Each inner split holds the
    // current species inventory fixed. Only the reaction step can change overall species amounts.
    double[] previous = new double[fluid.getNumberOfComponents()];
    double[] delta = new double[previous.length];
    for (int step = 0; step < 200; step++) {
      if (!projectPhaseSplit.getAsBoolean()) {
        SystemInterface liquid = tryStableLiquid(fluid);
        if (liquid == null) {
          throw new IllegalStateException("No stable aqueous endpoint or converged gas split for reactive amine flash");
        }
        return liquid;
      }
      if (fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() <= 2.0e-6
          && Math.abs(fluid.getChemicalReactionOperations().getReactivePhaseChargeMoles()) <= 1.0e-10) {
        return updateRatios(fluid);
      }
      if (!fluid.getChemicalReactionOperations().solveChemEq(1, 1)) {
        throw new IllegalStateException("Aqueous speciation failed in coupled amine flash");
      }
      for (int i = 0; i < delta.length; i++) {
        delta[i] = gas.getComponent(i).getNumberOfMolesInPhase() + aqueous.getComponent(i).getNumberOfMolesInPhase()
            - gas.getComponent(i).getNumberOfmoles();
      }
      // Leave three unaccelerated steps between extrapolations to damp faster modes. Extrapolate
      // the entire reaction vector or none of it. Clipping individual ions would violate charge balance.
      double factor = step % 4 == 3 ? extrapolationFactor(previous, delta) : 1.0;
      for (int i = 0; i < delta.length; i++) {
        if (gas.getComponent(i).getNumberOfmoles() + factor * delta[i] <= 0.0) {
          factor = 1.0;
          break;
        }
      }
      double total = 0.0;
      for (int i = 0; i < delta.length; i++) {
        double amount = gas.getComponent(i).getNumberOfmoles() + factor * delta[i];
        gas.getComponent(i).setNumberOfmoles(amount);
        aqueous.getComponent(i).setNumberOfmoles(amount);
        total += amount;
      }
      fluid.setTotalNumberOfMolesRaw(total);
      for (int i = 0; i < delta.length; i++) {
        double fraction = gas.getComponent(i).getNumberOfmoles() / total;
        gas.getComponent(i).setz(fraction);
        aqueous.getComponent(i).setz(fraction);
      }
      fluid.initBeta();
      fluid.normalizeBeta();
      System.arraycopy(delta, 0, previous, 0, delta.length);
    }
    throw new IllegalStateException("Coupled amine flash did not converge");
  }

  /**
   * Publish K values from the accepted phase pair. Ions are confined to the liquid.
   *
   * @param fluid converged two-phase system
   * @return the same system with synchronized equilibrium ratios
   */
  private static SystemInterface updateRatios(SystemInterface fluid) {
    if (fluid.getPhase(0).getType() != PhaseType.GAS || fluid.getPhase(1).getType() != PhaseType.AQUEOUS) {
      throw new IllegalStateException("The projected amine split no longer has gas and aqueous roots");
    }
    // Rebind the aqueous element reference after net gas transfer. The already satisfied reaction
    // and charge tests trigger solveChemEq's initial convergence check without another Newton iteration.
    if (!fluid.getChemicalReactionOperations().solveChemEq(1, 1)) {
      throw new IllegalStateException("Could not verify the projected aqueous equilibrium");
    }
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      ComponentInterface vapor = fluid.getPhase(0).getComponent(i);
      ComponentInterface liquid = fluid.getPhase(1).getComponent(i);
      double ratio = vapor.isIsIon() ? 0.0 : liquid.getFugacityCoefficient() / vapor.getFugacityCoefficient();
      vapor.setK(ratio);
      liquid.setK(ratio);
    }
    return fluid;
  }

  /**
   * Rebuild the molar inventory used by both phases and the next constrained split. Keep the plain reaction output
   * intact so a rejected prediction can be retried without another chemistry solve.
   *
   * @param fluid reactive two-phase system
   * @param current latest species totals in mol
   * @param previous preceding species totals in mol
   * @param weight common dimensionless secant weight, zero for the plain update
   */
  private static void setInventory(SystemInterface fluid, double[] current, double[] previous, double weight) {
    PhaseInterface gas = fluid.getPhase(0);
    PhaseInterface aqueous = fluid.getPhase(1);
    double total = 0.0;
    for (int i = 0; i < current.length; i++) {
      double amount = current[i] + weight * (current[i] - previous[i]);
      gas.getComponent(i).setNumberOfmoles(amount);
      aqueous.getComponent(i).setNumberOfmoles(amount);
      total += amount;
    }
    fluid.setTotalNumberOfMolesRaw(total);
    for (int i = 0; i < current.length; i++) {
      double fraction = gas.getComponent(i).getNumberOfmoles() / total;
      gas.getComponent(i).setz(fraction);
      aqueous.getComponent(i).setz(fraction);
    }
    fluid.initBeta();
    fluid.normalizeBeta();
  }

  /**
   * Check for gas disappearance after absorption. At the incipient vapor composition, y is proportional to x
   * phi(liquid)/phi(gas) for each neutral species. A sum below unity means the liquid is undersaturated. This is the
   * vapor trial of Michelsen, Fluid Phase Equilibria 9 (1982), 1-19, DOI 10.1016/0378-3812(82)85001-2.
   *
   * @param fluid current conserved inventory with a gas trial phase
   * @return equilibrated aqueous fluid if the vapor trial is stable, otherwise null
   */
  private static SystemInterface tryStableLiquid(SystemInterface fluid) {
    SystemInterface liquid = fluid.clone();
    liquid.setForceSinglePhase(PhaseType.AQUEOUS);
    liquid.setBeta(0, 1.0);
    PhaseInterface aqueous = liquid.getPhase(0);
    for (int i = 0; i < liquid.getNumberOfComponents(); i++) {
      aqueous.getComponent(i).setx(fluid.getPhase(0).getComponent(i).getz());
    }
    liquid.init(1);
    liquid.chemicalReactionInit();
    if (!liquid.getChemicalReactionOperations().solveChemEq(0, 0)
        || !liquid.getChemicalReactionOperations().solveChemEq(0, 1)) {
      return null;
    }
    liquid.init(1);
    SystemInterface vaporTrial = fluid.clone();
    PhaseInterface gas = vaporTrial.getPhase(0);
    // A vanishing trial can retain the old liquid composition on a pressure restart. An ideal gas
    // estimate y_i proportional to liquid fugacity initializes the vapor iteration without a fixed seed.
    vaporTrial.setPhaseType(0, PhaseType.GAS);
    double[] trial = new double[fluid.getNumberOfComponents()];
    double initialSum = 0.0;
    for (int i = 0; i < trial.length; i++) {
      trial[i] = gas.getComponent(i).isIsIon() ? 0.0 : aqueous.getFugacity(i);
      initialSum += trial[i];
    }
    if (!(initialSum > 0.0) || !Double.isFinite(initialSum)) {
      return null;
    }
    for (int i = 0; i < trial.length; i++) {
      gas.getComponent(i).setx(trial[i] / initialSum);
    }
    for (int iteration = 0; iteration < 30; iteration++) {
      vaporTrial.init(1, 0);
      double sum = 0.0;
      for (int i = 0; i < trial.length; i++) {
        ComponentInterface component = gas.getComponent(i);
        trial[i] = component.isIsIon() ? 0.0
            : aqueous.getFugacity(i) / (gas.getPressure() * component.getFugacityCoefficient());
        sum += trial[i];
      }
      if (!(sum > 0.0) || !Double.isFinite(sum)) {
        break;
      }
      double change = 0.0;
      for (int i = 0; i < trial.length; i++) {
        change = Math.max(change, Math.abs(trial[i] / sum - gas.getComponent(i).getx()));
        gas.getComponent(i).setx(trial[i] / sum);
      }
      if (change < 1.0e-10) {
        if (gas.getType() == PhaseType.GAS && sum <= 1.0
            && liquid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() <= 2.0e-6
            && Math.abs(liquid.getChemicalReactionOperations().getReactivePhaseChargeMoles()) <= 1.0e-10) {
          return liquid;
        }
        break;
      }
    }
    return null;
  }

  /**
   * Estimate the dominant eigenvalue of the fixed-point iteration from successive species changes. Summing the
   * geometric tail gives 1/(1-lambda). One common multiplier preserves the elemental and charge constraints of the
   * reaction step. Skip noncontracting steps and bound amplification of roundoff in trace ions.
   *
   * @param previous previous species changes in mol
   * @param delta current species changes in mol
   * @return bounded multiplier for the inventory update
   */
  private static double extrapolationFactor(double[] previous, double[] delta) {
    double dot = 0.0;
    double norm = 0.0;
    for (int i = 0; i < delta.length; i++) {
      dot += delta[i] * previous[i];
      norm += previous[i] * previous[i];
    }
    return dot > 0.0 && dot < norm ? Math.min(12.0, norm / (norm - dot)) : 1.0;
  }

  /**
   * Use the molecular CO2 inventory defect as the scalar secant residual for this reaction set. For input n and
   * predicted amounts G(n), let r = G(n)[CO2] - n[CO2] in mol. Solving r + w (r - rPrevious) = 0 gives the weight for
   * G(n) + w (G(n) - G(previous)). This is a NeqSim adaptation for the slow transfer of CO2 between gas and amine. The
   * scalar prediction never replaces the full equilibrium tests.
   *
   * <p>
   * Both outputs have the same elemental totals and charge. A single affine combination preserves these constraints.
   * Limit the step for the entire vector so no trace ion loses more than 90 percent of its current amount. The upper
   * bound limits amplification when successive defects nearly coincide.
   * </p>
   *
   * @param previous previous plain species output in mol
   * @param current latest plain species output in mol
   * @param previousResidual previous molecular CO2 defect in mol, NaN on restart
   * @param residual current molecular CO2 defect in mol
   * @return bounded dimensionless weight or zero when a secant is unavailable
   */
  private static double secantWeight(double[] previous, double[] current, double previousResidual, double residual) {
    double weight = residual / (previousResidual - residual);
    if (!Double.isFinite(weight)) {
      return 0.0;
    }
    weight = Math.max(-0.9, Math.min(15.0, weight));
    for (int i = 0; i < current.length; i++) {
      if (current[i] + weight * (current[i] - previous[i]) < 0.1 * current[i]) {
        weight = 0.9 * current[i] / (previous[i] - current[i]);
      }
    }
    return weight;
  }
}

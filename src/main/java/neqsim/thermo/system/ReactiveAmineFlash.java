package neqsim.thermo.system;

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
   * Restrict the refinement to the qualified reaction basis and an existing gas and aqueous split.
   *
   * @param fluid ordered TP flash state
   * @return true for the eight-species standard MDEA system
   */
  public static boolean appliesTo(SystemInterface fluid) {
    if (fluid.getClass() != SystemElectrolyteCPAstatoil.class || !fluid.isChemicalSystem()
        || fluid.getChemicalReactionDataSource() != ChemicalReactionDataSource.STANDARD || fluid.getHydrateCheck()
        || fluid.doSolidPhaseCheck() || fluid.isMultiphaseWaxCheck() || fluid.isForcePhaseTypes()
        || fluid.getNumberOfPhases() != 2 || fluid.getPhase(0).getType() != PhaseType.GAS
        || fluid.getPhase(1).getType() != PhaseType.AQUEOUS || fluid.getNumberOfComponents() != 8) {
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
   * Alternate fixed-species phase equilibrium and fixed-element aqueous speciation. The reaction solver changes phase
   * moles only. Rebuilding z from those amounts prevents the next Rachford-Rice step from undoing the reaction. Test
   * the chemical residual on the phase-equilibrated state, including the last projection (issue #5950).
   *
   * @param fluid ordered reactive fluid
   * @param projectPhaseSplit constrained ionic Rachford-Rice solve that checks molecular fugacities and balance
   * @return the refined fluid or a stable single-phase replacement if all gas dissolved
   */
  public static SystemInterface solve(SystemInterface fluid, java.util.function.BooleanSupplier projectPhaseSplit) {
    PhaseInterface gas = fluid.getPhase(0);
    PhaseInterface aqueous = fluid.getPhase(1);
    // Rachford and Rice, JPT 4 (1952), 19-20, DOI 10.2118/952327-G. Each inner split holds the
    // current species inventory fixed. Only the reaction step can change overall species amounts.
    double[] previous = new double[fluid.getNumberOfComponents()];
    double[] delta = new double[previous.length];
    for (int step = 0; step < 200; step++) {
      if (!projectPhaseSplit.getAsBoolean()) {
        return stableLiquid(fluid);
      }
      if (fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() <= 2.0e-6
          && Math.abs(fluid.getChemicalReactionOperations().getReactivePhaseChargeMoles()) <= 1.0e-10) {
        for (int i = 0; i < delta.length; i++) {
          ComponentInterface vapor = gas.getComponent(i);
          ComponentInterface liquid = aqueous.getComponent(i);
          double ratio = vapor.isIsIon() ? 0.0 : liquid.getFugacityCoefficient() / vapor.getFugacityCoefficient();
          vapor.setK(ratio);
          liquid.setK(ratio);
        }
        return fluid;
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
   * Check for gas disappearance after absorption. At the incipient vapor composition, y is proportional to x
   * phi(liquid)/phi(gas) for each neutral species. A sum below unity means the liquid is undersaturated. This is the
   * vapor trial of Michelsen, Fluid Phase Equilibria 9 (1982), 1-19, DOI 10.1016/0378-3812(82)85001-2.
   *
   * @param fluid current conserved inventory with a gas trial phase
   * @return equilibrated aqueous fluid if the vapor trial is stable
   */
  private static SystemInterface stableLiquid(SystemInterface fluid) {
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
      throw new IllegalStateException("Single-phase amine speciation failed");
    }
    liquid.init(1);
    SystemInterface vaporTrial = fluid.clone();
    PhaseInterface gas = vaporTrial.getPhase(0);
    double[] trial = new double[fluid.getNumberOfComponents()];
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
        if (sum <= 1.0 && liquid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() <= 2.0e-6) {
          return liquid;
        }
        break;
      }
    }
    throw new IllegalStateException("No stable aqueous endpoint or converged gas split for reactive amine flash");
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
}

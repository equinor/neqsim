/*
 * TSFlash.java
 *
 * Created on 8. mars 2001, 10:56
 */

package neqsim.thermodynamicoperations.flashops;

import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * TSFlash class.
 *
 * @author even solbraa
 * @version $Id: $Id
 */
public class TSFlash extends QfuncFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  double Sspec = 0;
  Flash tpFlash;

  /**
   * Constructor for TSFlash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param Sspec a double
   */
  public TSFlash(SystemInterface system, double Sspec) {
    this.system = system;
    this.tpFlash = new TPflash(system);
    this.Sspec = Sspec;
  }

  /** {@inheritDoc} */
  @Override
  public double calcdQdTT() {
    if (system.getNumberOfPhases() == 1) {
      return -system.getPhase(0).getCp() / system.getTemperature();
    }

    double dQdTT = 0.0;
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      dQdTT -= system.getPhase(i).getCp() / system.getPhase(i).getTemperature();
    }
    return dQdTT;
  }

  /** {@inheritDoc} */
  @Override
  public double calcdQdT() {
    double dQ = -system.getEntropy() + Sspec;
    return dQ;
  }

  /**
   * Calculate the gradient of Q with respect to pressure for TS-flash. For isentropic flash at fixed T, we solve for P
   * such that S(T,P) = Sspec. Q = Sspec - S, so dQ/dP = -dS/dP. By Maxwell relation: (dS/dP)_T = -(dV/dT)_P Therefore:
   * dQ/dP = -(-dV/dT) = dV/dT
   *
   * @return gradient dQ/dP
   */
  public double calcdQdP() {
    // By Maxwell relation: (dS/dP)_T = -(dV/dT)_P
    // Q = Sspec - S, so dQ/dP = -dS/dP = dV/dT
    return system.getdVdTpn();
  }

  /**
   * Calculate the second derivative of Q with respect to pressure for TS-flash. d²Q/dP² = d(dV/dT)/dP This
   * approximation uses finite differencing concept for stability.
   *
   * @return second derivative d²Q/dP²
   */
  public double calcdQdPP() {
    // Use a numerical approximation for the second derivative
    // d²Q/dP² ≈ d(dV/dT)/dP
    // For an ideal gas: dV/dT = nR/P, so d²(dV/dT)/dP² = -nR/P²
    // For real gases, use scaled volume derivative
    double dVdT = system.getdVdTpn();
    double P = system.getPressure();

    // Approximate second derivative based on typical pressure scaling
    // The key insight is that dV/dT scales roughly as 1/P for gases
    if (Math.abs(dVdT) > 1e-20) {
      return -dVdT / P;
    }
    // Fallback using volume derivative for stability
    double dVdP = system.getdVdPtn();
    double T = system.getTemperature();
    return dVdP / T;
  }

  /** {@inheritDoc} */
  @Override
  public double solveQ() {
    double previousP = Double.NaN;
    double previousR = Double.NaN;
    double oppositeP = Double.NaN;
    double residual = Double.NaN;
    for (int i = 0; i <= 200; i++) {
      system.init(3);
      double p = system.getPressure();
      residual = system.getEntropy() - Sspec;
      if (Math.abs(residual) <= entropyTolerance()) {
        return p;
      }
      if (!Double.isFinite(residual) || i == 200) {
        break;
      }
      if (i > 0 && Math.signum(previousR) != Math.signum(residual)) {
        oppositeP = previousP;
      }
      double slope = -system.getdVdTpn();
      double secant = (residual - previousR) / (p - previousP);
      if (Double.isFinite(secant) && secant != 0.0
          && (Double.isFinite(oppositeP) || Math.signum(secant) == Math.signum(slope))) {
        slope = secant;
      }
      double step = -residual / slope;
      double next = p + Math.max(-0.3 * p, Math.min(0.3 * p, step));
      if (Double.isFinite(oppositeP) && !(next > Math.min(p, oppositeP) && next < Math.max(p, oppositeP))) {
        next = p + 0.5 * (oppositeP - p);
      }
      next = Math.max(0.01, Math.min(1000.0, next));
      if (!Double.isFinite(next) || next == p) {
        break;
      }
      previousR = residual;
      previousP = p;
      system.setPressure(next);
      tpFlash.run();
    }
    throw new IllegalStateException(
        "TSflash did not close entropy at " + system.getPressure() + " bara: residual " + residual + " J/K");
  }

  /**
   * Scale the entropy residual by amount and allow roundoff in the target.
   *
   * @return tolerance in J/K
   */
  private double entropyTolerance() {
    return 1e-8 * system.getTotalNumberOfMoles() + 8.0 * Math.ulp(Sspec);
  }

  /**
   * Resolve latent entropy with the vapor fraction at the saturation pressure.
   *
   * @return true when a saturated endpoint or split has been installed
   */
  private boolean tryPureCoexistence() {
    if (system.getNumberOfComponents() != 1 || system.getMaxNumberOfPhases() < 2 || system.isForcePhaseTypes()
        || !system.allowPhaseShift() || system.isChemicalSystem() || system.doSolidPhaseCheck()
        || system.getHydrateCheck() || system.getTemperature() >= system.getPhase(0).getComponent(0).getTC()
        || system.getTemperature() <= system.getPhase(0).getComponent(0).getTriplePointTemperature()) {
      return false;
    }
    // A saturation trial must not disturb the starting state for a single-phase target.
    SystemInterface sat = system.clone();
    sat.setNumberOfPhases(2);
    for (int i = 0; i < sat.getMaxNumberOfPhases(); i++) {
      sat.setPhaseIndex(i, i);
    }
    sat.setPhaseType(0, PhaseType.GAS);
    sat.setPhaseType(1, PhaseType.OIL);
    try {
      new ThermodynamicOperations(sat).bubblePointPressureFlash(false);
      if (sat.getNumberOfPhases() != 2 || !Double.isFinite(sat.getPressure()) || sat.getPressure() <= 0.0) {
        return false;
      }
      sat.init(3);
    } catch (neqsim.util.exception.IsNaNException | RuntimeException e) {
      logger.debug("No pure vapor-liquid saturation point; using pressure iteration", e);
      return false;
    }
    double sl = sat.getPhase(1).getEntropy("J/molK");
    double sv = sat.getPhase(0).getEntropy("J/molK");
    double n = system.getTotalNumberOfMoles();
    double beta = (Sspec / n - sl) / (sv - sl);
    if (Math.abs(Sspec - n * sl) <= entropyTolerance()) {
      beta = 0.0;
    } else if (Math.abs(Sspec - n * sv) <= entropyTolerance()) {
      beta = 1.0;
    }
    if (!Double.isFinite(sl) || !Double.isFinite(sv) || !(sv > sl && beta >= 0.0 && beta <= 1.0)
        || !(sat.getPhase(0).getMolarVolume() > (1.0 + 1e-8) * sat.getPhase(1).getMolarVolume())
        || !(Math.abs(sat.getPhase(0).getComponent(0).getLogFugacityCoefficient()
            - sat.getPhase(1).getComponent(0).getLogFugacityCoefficient()) < 1e-7)) {
      return false;
    }
    system.setPressure(sat.getPressure());
    int count = beta > 0.0 && beta < 1.0 ? 2 : 1;
    system.setNumberOfPhases(count);
    // Keep inactive slots distinct so a later flash can reactivate the vapor phase.
    for (int i = 0; i < system.getMaxNumberOfPhases(); i++) {
      int source = beta == 0.0 && i < 2 ? 1 - i : i;
      system.setPhaseIndex(i, sat.getPhaseIndex(source));
    }
    for (int i = 0; i < count; i++) {
      int source = beta == 0.0 ? 1 : i;
      system.setPhaseType(i, sat.getPhase(source).getType());
      system.getPhase(i).getComponent(0).setx(1.0);
      system.getPhase(i).getComponent(0).setK(1.0);
      system.setBeta(i, count == 1 ? 1.0 : (i == 0 ? beta : 1.0 - beta));
    }
    system.init(3);
    if (!(Math.abs(system.getEntropy() - Sspec) <= entropyTolerance())) {
      throw new IllegalStateException("TSflash saturation split did not close entropy");
    }
    return true;
  }

  /**
   * onPhaseSolve.
   */
  public void onPhaseSolve() {
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    // First TPflash runs COLD (Wilson K) to avoid bias from stale K-values
    // left by a previous unrelated flash. Warm-start is then enabled for the
    // inner TPflash iterations within the outer TS-flash loop — safe because
    // the outer loop converges on P via entropy residual.
    boolean prevWarm = neqsim.thermo.ThermodynamicModelSettings.isUseWarmStartKValues();
    try {
      neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(false);
      if (!Double.isFinite(Sspec) || !Double.isFinite(system.getTotalNumberOfMoles())
          || system.getTotalNumberOfMoles() <= 0.0 || !Double.isFinite(system.getTemperature())
          || system.getTemperature() <= 0.0 || !Double.isFinite(system.getPressure()) || system.getPressure() <= 0.0) {
        throw new IllegalArgumentException(
            "TSflash requires finite entropy and finite positive temperature, pressure and total moles");
      }
      if (tryPureCoexistence()) {
        return;
      }
      tpFlash.run();
      neqsim.thermo.ThermodynamicModelSettings
          .setUseWarmStartKValues(neqsim.thermo.ThermodynamicModelSettings.isInnerFlashWarmStartSafe(system));
      solveQ();
    } finally {
      neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(prevWarm);
    }
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    SystemInterface testSystem = new SystemSrkEos(373.15, 45.551793);

    ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
    testSystem.addComponent("methane", 9.4935);
    testSystem.addComponent("ethane", 5.06499);
    testSystem.addComponent("n-heptane", 0.2);
    testSystem.init(0);
    try {
      testOps.TPflash();
      testSystem.display();

      double Sspec = testSystem.getEntropy("kJ/kgK");
      logger.info("S spec " + Sspec);
      testSystem.setTemperature(293.15);
      testOps.TSflash(Sspec, "kJ/kgK");
      testSystem.display();
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
  }
}

package neqsim.thermodynamicoperations.flashops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Solves a pure two-phase VU state along the saturation line of the supplied model. Used for EOS-CG and for all other
 * equations of state.
 */
final class EOSCGSaturationVUFlash {
  private static final Logger logger = LogManager.getLogger(EOSCGSaturationVUFlash.class);
  private static final int SATURATION_SCAN_INTERVALS = 32;
  private static final int LOCAL_SCAN_INTERVALS = 24;
  private static final int SECOND_SCAN_INTERVALS = 64;
  private static final int MAXIMUM_ROOT_ITERATIONS = 80;
  private static final int MAXIMUM_SECANT_ITERATIONS = 12;
  /** Largest relative change of the pressure in one secant step. */
  private static final double MAXIMUM_SECANT_PRESSURE_CHANGE = 0.3;
  private static final int MAXIMUM_POLISH_STEPS = 3;
  /** Difference between the logarithms of the two fugacity coefficients that counts as equilibrium. */
  private static final double POLISHED_FUGACITY_GAP = 1.0e-12;
  private static final double MAXIMUM_POLISH_TEMPERATURE_CHANGE = 1.0e-4;

  private final SystemInterface system;
  private final double targetVolume;
  private final double targetInternalEnergy;

  /**
   * Create the saturation-line solver.
   *
   * @param system pure-component system
   * @param targetVolume specified volume in NeqSim internal volume units
   * @param targetInternalEnergy specified total internal energy in J
   */
  EOSCGSaturationVUFlash(SystemInterface system, double targetVolume, double targetInternalEnergy) {
    this.system = system;
    this.targetVolume = targetVolume;
    this.targetInternalEnergy = targetInternalEnergy;
  }

  /**
   * Solve and apply a two-phase state satisfying the volume and energy specifications.
   *
   * @return {@code true} when a physical saturation-line solution is found
   */
  boolean solve() {
    if (system.getPhase(0).getNumberOfComponents() != 1) {
      return false;
    }
    double totalMoles = system.getTotalNumberOfMoles();
    if (!Double.isFinite(totalMoles) || totalMoles <= 0.0) {
      return false;
    }

    double targetMolarVolume = targetVolume / totalMoles;
    double targetMolarEnergy = targetInternalEnergy / totalMoles;
    double triplePressureBar = system.getPhase(0).getComponent(0).getTriplePointPressure();
    double criticalPressureBar = system.getPhase(0).getComponent(0).getPC();
    double lowerPressureBar = Math.max(0.01, triplePressureBar + 1.0e-6);
    double upperPressureBar = criticalPressureBar - Math.max(1.0e-6, criticalPressureBar * 1.0e-8);
    if (!(lowerPressureBar < upperPressureBar)) {
      return false;
    }

    Candidate[] bracket = findBracket(lowerPressureBar, upperPressureBar, targetMolarVolume, targetMolarEnergy);
    Candidate solution = bracket == null ? null
        : refineBracket(bracket[0], bracket[1], targetMolarVolume, targetMolarEnergy);
    if (solution == null || !solution.physical) {
      solution = searchAllSignChanges(lowerPressureBar, upperPressureBar, targetMolarVolume, targetMolarEnergy);
    }
    if (solution == null) {
      return false;
    }
    return accept(solution);
  }

  /**
   * Tell whether the wanted state lies between saturated liquid and saturated gas at the pressure of the system.
   *
   * <p>
   * At one pressure the wanted energy gives a vapour fraction. A fraction from 0 to 1 is inside the envelope. So is a
   * wanted volume between the saturated volumes, because a homogeneous fluid can not have it.
   * </p>
   *
   * @return {@code true} inside the envelope, {@code false} outside it or when no saturated state exists at the
   * pressure
   */
  boolean isInsideEnvelopeAtCurrentPressure() {
    double pressure = system.getPressure();
    if (!isBelowCriticalPressure(pressure)) {
      return false;
    }
    double moles = system.getTotalNumberOfMoles();
    double molarVolume = targetVolume / moles;
    Candidate candidate = evaluate(pressure, molarVolume, targetInternalEnergy / moles);
    if (candidate == null) {
      return false;
    }
    double tolerance = PureComponentVUSpecification.ACCEPTED_RESIDUAL * molarVolume;
    return candidate.physical
        || molarVolume > candidate.liquidVolume + tolerance && molarVolume < candidate.gasVolume - tolerance;
  }

  /**
   * Find the boiling state with a secant iteration that starts at the pressure of the system.
   *
   * <p>
   * At every trial pressure the energy gives the vapour fraction, and that fraction gives a volume. The volume varies
   * smoothly with pressure also where the fraction is a little below 0 or above 1. Such trials are used as steps on the
   * way, which is needed when a liquid has just started to boil, but never as an answer.
   * </p>
   *
   * @return {@code true} only for a two-phase solution meeting both specifications
   */
  boolean solveNearCurrentPressure() {
    double moles = system.getTotalNumberOfMoles();
    double volume = targetVolume / moles;
    double energy = targetInternalEnergy / moles;
    Candidate previous = evaluate(system.getPressure(), volume, energy);
    if (previous == null) {
      return false;
    }
    if (withinVolumeTolerance(previous, volume)) {
      return accept(previous);
    }
    // A small change of the pressure gives the first slope of the volume along the saturation line.
    double pressure = previous.pressureBar * (1.0 + Math.copySign(1.0e-5, previous.volumeResidual));
    for (int iteration = 0; iteration < MAXIMUM_SECANT_ITERATIONS && isBelowCriticalPressure(pressure); iteration++) {
      Candidate trial = evaluate(pressure, volume, energy);
      if (trial == null) {
        return false;
      }
      if (withinVolumeTolerance(trial, volume)) {
        return accept(trial);
      }
      double residualChange = trial.volumeResidual - previous.volumeResidual;
      if (residualChange == 0.0) {
        return false;
      }
      double step = -trial.volumeResidual * (trial.pressureBar - previous.pressureBar) / residualChange;
      double largestStep = MAXIMUM_SECANT_PRESSURE_CHANGE * trial.pressureBar;
      pressure = trial.pressureBar + Math.max(-largestStep, Math.min(largestStep, step));
      previous = trial;
    }
    return false;
  }

  private boolean isBelowCriticalPressure(double pressureBar) {
    double triplePressureBar = Math.max(0.0, system.getPhase(0).getComponent(0).getTriplePointPressure());
    return pressureBar > triplePressureBar && pressureBar < system.getPhase(0).getComponent(0).getPC();
  }

  private boolean accept(Candidate solution) {
    apply(solution);
    validateSpecifications();
    return true;
  }

  /**
   * Slower second search along the whole saturation line.
   *
   * <p>
   * The first search takes equal steps in pressure and only trusts trials with a vapour fraction from 0 to 1. That
   * misses solutions close to the triple point, and wet gas or boiling liquid where such a fraction exists only in a
   * narrow pressure range. This search takes equal pressure ratios and follows every change of sign. A solution counts
   * only when its own vapour fraction is from 0 to 1.
   * </p>
   *
   * @param lowerPressureBar lowest pressure in bara
   * @param upperPressureBar highest pressure in bara
   * @param targetMolarVolume wanted molar volume
   * @param targetMolarEnergy wanted molar internal energy
   * @return the solution, or {@code null} when there is none
   */
  private Candidate searchAllSignChanges(double lowerPressureBar, double upperPressureBar, double targetMolarVolume,
      double targetMolarEnergy) {
    double pressureRatio = Math.pow(upperPressureBar / lowerPressureBar, 1.0 / SECOND_SCAN_INTERVALS);
    Candidate previous = null;
    for (int interval = 0; interval <= SECOND_SCAN_INTERVALS; interval++) {
      double pressureBar = Math.min(upperPressureBar, lowerPressureBar * Math.pow(pressureRatio, interval));
      Candidate candidate = evaluate(pressureBar, targetMolarVolume, targetMolarEnergy);
      if (previous != null && candidate != null && residualSignChanged(previous, candidate)) {
        Candidate solution = refineBracket(previous, candidate, targetMolarVolume, targetMolarEnergy);
        if (solution != null && solution.physical) {
          return solution;
        }
      }
      previous = candidate;
    }
    return null;
  }

  private Candidate[] findBracket(double lowerPressureBar, double upperPressureBar, double targetMolarVolume,
      double targetMolarEnergy) {
    Candidate previousCandidate = null;
    double coarsePressureStep = (upperPressureBar - lowerPressureBar) / SATURATION_SCAN_INTERVALS;
    for (int interval = 0; interval <= SATURATION_SCAN_INTERVALS; interval++) {
      double fraction = interval / (double) SATURATION_SCAN_INTERVALS;
      double pressureBar = lowerPressureBar + fraction * (upperPressureBar - lowerPressureBar);
      Candidate candidate = evaluate(pressureBar, targetMolarVolume, targetMolarEnergy);
      if (candidate == null) {
        if (previousCandidate != null) {
          double localUpperPressureBar = Math.min(upperPressureBar, pressureBar + coarsePressureStep);
          Candidate[] localBracket = findLocalBracket(previousCandidate, localUpperPressureBar, targetMolarVolume,
              targetMolarEnergy);
          if (localBracket != null) {
            return localBracket;
          }
          previousCandidate = null;
        }
        continue;
      }
      if (withinVolumeTolerance(candidate, targetMolarVolume)) {
        return new Candidate[] {candidate, candidate};
      }
      if (!candidate.physical) {
        if (previousCandidate != null && residualSignChanged(previousCandidate, candidate)) {
          return new Candidate[] {previousCandidate, candidate};
        }
        previousCandidate = null;
        continue;
      }
      if (previousCandidate != null && residualSignChanged(previousCandidate, candidate)) {
        return new Candidate[] {previousCandidate, candidate};
      }
      previousCandidate = candidate;
    }
    return null;
  }

  private Candidate[] findLocalBracket(Candidate lowerCandidate, double upperPressureBar, double targetMolarVolume,
      double targetMolarEnergy) {
    Candidate previousPhysicalCandidate = lowerCandidate;
    double pressureRange = upperPressureBar - lowerCandidate.pressureBar;
    for (int interval = 1; interval <= LOCAL_SCAN_INTERVALS; interval++) {
      double pressureBar = lowerCandidate.pressureBar + interval / (double) LOCAL_SCAN_INTERVALS * pressureRange;
      Candidate candidate = evaluate(pressureBar, targetMolarVolume, targetMolarEnergy);
      if (candidate == null) {
        continue;
      }
      if (withinVolumeTolerance(candidate, targetMolarVolume)) {
        return new Candidate[] {candidate, candidate};
      }
      if (residualSignChanged(previousPhysicalCandidate, candidate)) {
        return new Candidate[] {previousPhysicalCandidate, candidate};
      }
      if (candidate.physical) {
        previousPhysicalCandidate = candidate;
      }
    }
    return null;
  }

  private Candidate refineBracket(Candidate lowerCandidate, Candidate upperCandidate, double targetMolarVolume,
      double targetMolarEnergy) {
    if (lowerCandidate == upperCandidate) {
      return lowerCandidate;
    }

    Candidate bestPhysicalCandidate = closerPhysicalCandidate(lowerCandidate, upperCandidate);
    for (int iteration = 0; iteration < MAXIMUM_ROOT_ITERATIONS; iteration++) {
      double pressureBar = 0.5 * (lowerCandidate.pressureBar + upperCandidate.pressureBar);
      if (pressureBar == lowerCandidate.pressureBar || pressureBar == upperCandidate.pressureBar) {
        break;
      }
      Candidate candidate = evaluate(pressureBar, targetMolarVolume, targetMolarEnergy);
      if (candidate == null) {
        Candidate lowerBoundary = refineCandidateBoundary(lowerCandidate, pressureBar, targetMolarVolume,
            targetMolarEnergy);
        if (lowerBoundary != lowerCandidate && lowerBoundary.physical
            && residualSignChanged(lowerCandidate, lowerBoundary)) {
          upperCandidate = lowerBoundary;
          bestPhysicalCandidate = lowerBoundary;
          continue;
        }
        Candidate upperBoundary = refineCandidateBoundary(upperCandidate, pressureBar, targetMolarVolume,
            targetMolarEnergy);
        if (upperBoundary != upperCandidate && (upperBoundary.physical || upperCandidate.physical)
            && residualSignChanged(upperBoundary, upperCandidate)) {
          lowerCandidate = upperBoundary;
          if (upperBoundary.physical) {
            bestPhysicalCandidate = upperBoundary;
          }
          continue;
        }
        return null;
      }
      if (candidate.physical) {
        bestPhysicalCandidate = candidate;
      }
      if (candidate.physical && withinVolumeTolerance(candidate, targetMolarVolume)) {
        return candidate;
      }
      if (sameResidualSign(lowerCandidate, candidate)) {
        lowerCandidate = candidate;
      } else {
        upperCandidate = candidate;
      }
    }
    return bestPhysicalCandidate != null && withinVolumeTolerance(bestPhysicalCandidate, targetMolarVolume)
        ? bestPhysicalCandidate
        : null;
  }

  private Candidate refineCandidateBoundary(Candidate validCandidate, double invalidPressureBar,
      double targetMolarVolume, double targetMolarEnergy) {
    Candidate boundaryCandidate = validCandidate;
    double invalidBoundary = invalidPressureBar;
    for (int iteration = 0; iteration < MAXIMUM_ROOT_ITERATIONS; iteration++) {
      double pressureBar = 0.5 * (boundaryCandidate.pressureBar + invalidBoundary);
      if (pressureBar == boundaryCandidate.pressureBar || pressureBar == invalidBoundary) {
        break;
      }
      Candidate candidate = evaluate(pressureBar, targetMolarVolume, targetMolarEnergy);
      if (candidate == null) {
        invalidBoundary = pressureBar;
      } else {
        boundaryCandidate = candidate;
      }
    }
    return boundaryCandidate;
  }

  private Candidate evaluate(double pressureBar, double targetMolarVolume, double targetMolarEnergy) {
    try {
      SystemInterface trialSystem = system.clone();
      saturateAtPressure(trialSystem, pressureBar);
      if (trialSystem.getNumberOfPhases() != 2) {
        return null;
      }
      int gasPhaseIndex = phaseIndex(trialSystem, PhaseType.GAS);
      int liquidPhaseIndex = otherPhaseIndex(trialSystem, gasPhaseIndex);
      PhaseInterface gasPhase = trialSystem.getPhase(gasPhaseIndex);
      PhaseInterface liquidPhase = trialSystem.getPhase(liquidPhaseIndex);
      double gasEnergy = gasPhase.getInternalEnergy("J/mol");
      double liquidEnergy = liquidPhase.getInternalEnergy("J/mol");
      double energyDifference = gasEnergy - liquidEnergy;
      double energyScale = Math.max(Math.max(Math.abs(gasEnergy), Math.abs(liquidEnergy)), 1.0);
      if (!Double.isFinite(energyDifference) || Math.abs(energyDifference) < 1.0e-8 * energyScale) {
        return null;
      }
      double vaporFraction = (targetMolarEnergy - liquidEnergy) / energyDifference;
      if (!Double.isFinite(vaporFraction)) {
        return null;
      }
      boolean physical = vaporFraction >= 0.0 && vaporFraction <= 1.0;
      double molarVolume = vaporFraction * gasPhase.getMolarVolume()
          + (1.0 - vaporFraction) * liquidPhase.getMolarVolume();
      // Far outside the envelope the extrapolated volume can be negative. It is still a useful step for the search.
      if (!Double.isFinite(molarVolume) || physical && molarVolume <= 0.0) {
        return null;
      }
      return new Candidate(pressureBar, vaporFraction, molarVolume - targetMolarVolume, physical,
          liquidPhase.getMolarVolume(), gasPhase.getMolarVolume());
    } catch (Exception exception) {
      logger.debug("Pure-component saturation candidate failed at {} bar", pressureBar, exception);
      return null;
    }
  }

  private void apply(Candidate candidate) {
    try {
      saturateAtPressure(system, candidate.pressureBar);
    } catch (Exception exception) {
      throw new IllegalStateException("Pure-component saturation flash failed at " + candidate.pressureBar + " bar",
          exception);
    }
    int gasPhaseIndex = phaseIndex(system, PhaseType.GAS);
    int liquidPhaseIndex = otherPhaseIndex(system, gasPhaseIndex);
    system.setBeta(gasPhaseIndex, candidate.vaporFraction);
    system.setBeta(liquidPhaseIndex, 1.0 - candidate.vaporFraction);
    system.init(3);
  }

  private void validateSpecifications() {
    double volumeResidual = Math.abs(system.getVolume() - targetVolume) / Math.max(Math.abs(targetVolume), 1.0e-30);
    double energyResidual = Math.abs(system.getInternalEnergy() - targetInternalEnergy)
        / Math.max(Math.abs(targetInternalEnergy), 1.0);
    if (!Double.isFinite(volumeResidual) || !Double.isFinite(energyResidual)
        || volumeResidual > VUflashPureEOSCG.SPECIFICATION_RELATIVE_TOLERANCE
        || energyResidual > VUflashPureEOSCG.SPECIFICATION_RELATIVE_TOLERANCE) {
      throw new IllegalStateException("Pure-component saturation VU flash residual exceeds tolerance: volume="
          + volumeResidual + ", internalEnergy=" + energyResidual + ", targetVolume=" + targetVolume + ", actualVolume="
          + system.getVolume() + ", targetInternalEnergy=" + targetInternalEnergy + ", actualInternalEnergy="
          + system.getInternalEnergy());
    }
  }

  /**
   * Initialize the saturation state at a specified pressure, retaining the direct model roots when available.
   *
   * @param targetSystem fluid used for the trial saturation state
   * @param pressureBar trial absolute pressure in bar
   * @throws Exception if the saturation state cannot be resolved
   */
  private static void saturateAtPressure(SystemInterface targetSystem, double pressureBar) throws Exception {
    targetSystem.setPressure(pressureBar);
    // A direct model saturation relation already selected its two roots. Generic
    // fugacity polishing can move it off that relation and collapse the roots.
    if (targetSystem.tryDirectBubblePoint(false)) {
      targetSystem.init(3);
      return;
    }
    new ThermodynamicOperations(targetSystem).bubblePointTemperatureFlash();
    targetSystem.init(3);
    polishSaturationTemperature(targetSystem);
  }

  /**
   * Remove the last small error in the boiling temperature.
   *
   * <p>
   * The bubble point flash stops at a relative temperature change of about 1e-8. The volume of a mostly liquid state is
   * so sensitive to it that the secant iteration would then see noise instead of a smooth curve. At equilibrium the
   * fugacity coefficients of gas and liquid are equal, and their logarithmic difference changes with temperature by
   * {@code -(Hgas - Hliquid) / (R T^2)}, which gives a Newton step.
   * </p>
   *
   * @param targetSystem system with gas and liquid close to equilibrium. The state is kept when a step does not help.
   */
  private static void polishSaturationTemperature(SystemInterface targetSystem) {
    double fugacityGap = logFugacityGap(targetSystem);
    for (int step = 0; step < MAXIMUM_POLISH_STEPS && Math.abs(fugacityGap) > POLISHED_FUGACITY_GAP; step++) {
      double temperature = targetSystem.getTemperature();
      double heatOfVaporization = targetSystem.getPhase(0).getEnthalpy("J/mol")
          - targetSystem.getPhase(1).getEnthalpy("J/mol");
      double temperatureStep = fugacityGap * ThermodynamicConstantsInterface.R * temperature * temperature
          / heatOfVaporization;
      if (!(Math.abs(temperatureStep) < MAXIMUM_POLISH_TEMPERATURE_CHANGE * temperature)) {
        return;
      }
      targetSystem.setTemperature(temperature + temperatureStep);
      targetSystem.init(3);
      double newFugacityGap = logFugacityGap(targetSystem);
      if (!(Math.abs(newFugacityGap) < Math.abs(fugacityGap))) {
        targetSystem.setTemperature(temperature);
        targetSystem.init(3);
        return;
      }
      fugacityGap = newFugacityGap;
    }
  }

  private static double logFugacityGap(SystemInterface targetSystem) {
    return Math.log(targetSystem.getPhase(0).getComponent(0).getFugacityCoefficient()
        / targetSystem.getPhase(1).getComponent(0).getFugacityCoefficient());
  }

  private static int phaseIndex(SystemInterface targetSystem, PhaseType phaseType) {
    for (int phaseIndex = 0; phaseIndex < targetSystem.getNumberOfPhases(); phaseIndex++) {
      if (targetSystem.getPhase(phaseIndex).getType() == phaseType) {
        return phaseIndex;
      }
    }
    throw new IllegalStateException("Saturation flash is missing phase type " + phaseType);
  }

  private static int otherPhaseIndex(SystemInterface targetSystem, int phaseIndex) {
    for (int candidate = 0; candidate < targetSystem.getNumberOfPhases(); candidate++) {
      if (candidate != phaseIndex) {
        return candidate;
      }
    }
    throw new IllegalStateException("Saturation flash is missing a second phase");
  }

  private static boolean withinVolumeTolerance(Candidate candidate, double targetMolarVolume) {
    return candidate.physical
        && Math.abs(candidate.volumeResidual) <= VUflashPureEOSCG.SPECIFICATION_RELATIVE_TOLERANCE * targetMolarVolume;
  }

  private static boolean residualSignChanged(Candidate first, Candidate second) {
    return !sameResidualSign(first, second);
  }

  private static boolean sameResidualSign(Candidate first, Candidate second) {
    return Math.signum(first.volumeResidual) == Math.signum(second.volumeResidual);
  }

  private static Candidate closerPhysicalCandidate(Candidate first, Candidate second) {
    Candidate best = null;
    if (first.physical) {
      best = first;
    }
    if (second.physical && (best == null || Math.abs(second.volumeResidual) < Math.abs(best.volumeResidual))) {
      best = second;
    }
    return best;
  }

  private static final class Candidate {
    private final double pressureBar;
    private final double vaporFraction;
    private final double volumeResidual;
    private final boolean physical;
    private final double liquidVolume;
    private final double gasVolume;

    private Candidate(double pressureBar, double vaporFraction, double volumeResidual, boolean physical,
        double liquidVolume, double gasVolume) {
      this.pressureBar = pressureBar;
      this.vaporFraction = vaporFraction;
      this.volumeResidual = volumeResidual;
      this.physical = physical;
      this.liquidVolume = liquidVolume;
      this.gasVolume = gasVolume;
    }
  }
}

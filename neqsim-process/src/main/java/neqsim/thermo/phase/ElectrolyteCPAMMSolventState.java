package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentInterface;

/**
 * Exact solvent-permittivity value, temperature derivatives and composition Hessian.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class ElectrolyteCPAMMSolventState {
  /** Temperature used for these derivatives. */
  private final double stateTemperature;
  /** Solvent inventory for direct phase evaluations between initializations. */
  private final double[] amounts;
  /** Solvent permittivity. */
  final double value;
  /** Temperature derivative. */
  final double dT;
  /** Second temperature derivative. */
  final double dTT;
  /** Composition derivatives. */
  final double[] dN;
  /** Composition-temperature derivatives. */
  final double[] dNT;
  /** Composition Hessian. */
  final double[][] dNN;

  /**
   * Builds exact derivatives for the selected dielectric mixing rule.
   *
   * @param phase electrolyte phase
   * @param temperature temperature [K]
   */
  ElectrolyteCPAMMSolventState(PhaseElectrolyteCPAMM phase, double temperature) {
    int count = phase.getNumberOfComponents();
    dN = new double[count];
    dNT = new double[count];
    dNN = new double[count][count];
    stateTemperature = temperature;
    amounts = new double[count];
    int solventCount = 0;
    for (int i = 0; i < count; i++) {
      if (phase.getComponent(i).getIonicCharge() == 0.0) {
        amounts[i] = phase.getComponent(i).getNumberOfMolesInPhase();
        solventCount++;
      }
    }
    if (phase.getDielectricMixingRule() == PhaseElectrolyteCPAMM.DielectricMixingRule.OSTER && solventCount == 2) {
      OsterState state = new OsterState(phase, temperature);
      value = state.value;
      dT = state.dT;
      dTT = state.dTT;
      System.arraycopy(state.dN, 0, dN, 0, count);
      System.arraycopy(state.dNT, 0, dNT, 0, count);
      for (int i = 0; i < count; i++) {
        System.arraycopy(state.dNN[i], 0, dNN[i], 0, count);
      }
      return;
    }

    PhaseElectrolyteCPAMM.DielectricMixingRule rule = phase.getDielectricMixingRule();
    if (rule == PhaseElectrolyteCPAMM.DielectricMixingRule.OSTER) {
      rule = PhaseElectrolyteCPAMM.DielectricMixingRule.VOLUME_AVERAGE;
    }
    double totalWeight = 0.0;
    double transformedSum = 0.0;
    double transformedSumT = 0.0;
    double transformedSumTT = 0.0;
    double[] weight = new double[count];
    double[] transformed = new double[count];
    double[] transformedT = new double[count];
    for (int i = 0; i < count; i++) {
      ComponentInterface component = phase.getComponent(i);
      if (component.getIonicCharge() != 0.0) {
        continue;
      }
      double amount = component.getNumberOfMolesInPhase();
      weight[i] = rule == PhaseElectrolyteCPAMM.DielectricMixingRule.MOLAR_AVERAGE ? 1.0
          : positiveMolarVolume(component);
      double epsilon = component.getDielectricConstant(temperature);
      double epsilonT = component.getDielectricConstantdT(temperature);
      double epsilonTT = component.getDielectricConstantdTdT(temperature);
      if (rule == PhaseElectrolyteCPAMM.DielectricMixingRule.LOOYENGA) {
        transformed[i] = Math.pow(epsilon, 1.0 / 3.0);
        transformedT[i] = epsilonT / (3.0 * Math.pow(epsilon, 2.0 / 3.0));
        transformedSumTT += amount * weight[i] * (epsilonTT / (3.0 * Math.pow(epsilon, 2.0 / 3.0))
            - 2.0 * epsilonT * epsilonT / (9.0 * Math.pow(epsilon, 5.0 / 3.0)));
      } else if (rule == PhaseElectrolyteCPAMM.DielectricMixingRule.LICHTENECKER) {
        if (epsilon <= 0.0) {
          throw new IllegalArgumentException("Lichtenecker mixing requires positive solvent permittivities");
        }
        transformed[i] = Math.log(epsilon);
        transformedT[i] = epsilonT / epsilon;
        transformedSumTT += amount * weight[i] * (epsilonTT / epsilon - epsilonT * epsilonT / (epsilon * epsilon));
      } else {
        transformed[i] = epsilon;
        transformedT[i] = epsilonT;
        transformedSumTT += amount * weight[i] * epsilonTT;
      }
      totalWeight += amount * weight[i];
      transformedSum += amount * weight[i] * transformed[i];
      transformedSumT += amount * weight[i] * transformedT[i];
    }
    if (totalWeight < 1e-50) {
      value = 0.0;
      dT = 0.0;
      dTT = 0.0;
      return;
    }
    double reduced = transformedSum / totalWeight;
    double reducedT = transformedSumT / totalWeight;
    double reducedTT = transformedSumTT / totalWeight;
    double transformFirst = 1.0;
    double transformSecond = 0.0;
    if (rule == PhaseElectrolyteCPAMM.DielectricMixingRule.LOOYENGA) {
      value = reduced * reduced * reduced;
      transformFirst = 3.0 * reduced * reduced;
      transformSecond = 6.0 * reduced;
    } else if (rule == PhaseElectrolyteCPAMM.DielectricMixingRule.LICHTENECKER) {
      value = Math.exp(reduced);
      transformFirst = value;
      transformSecond = value;
    } else {
      value = reduced;
    }
    dT = transformFirst * reducedT;
    dTT = transformSecond * reducedT * reducedT + transformFirst * reducedTT;

    double[] reducedN = new double[count];
    double[] reducedNT = new double[count];
    for (int i = 0; i < count; i++) {
      if (weight[i] == 0.0) {
        continue;
      }
      reducedN[i] = weight[i] * (transformed[i] - reduced) / totalWeight;
      reducedNT[i] = weight[i] * (transformedT[i] - reducedT) / totalWeight;
      dN[i] = transformFirst * reducedN[i];
      dNT[i] = transformSecond * reducedN[i] * reducedT + transformFirst * reducedNT[i];
    }
    for (int i = 0; i < count; i++) {
      for (int j = 0; j < count; j++) {
        double reducedNN = -(weight[i] * reducedN[j] + weight[j] * reducedN[i]) / totalWeight;
        dNN[i][j] = transformSecond * reducedN[i] * reducedN[j] + transformFirst * reducedNN;
      }
    }
  }

  /**
   * Checks the inputs that can change between evaluations at fixed component identities.
   *
   * @param phase phase to check
   * @param temperature requested temperature in kelvin
   * @return true for unchanged solvent amounts and temperature
   */
  boolean matches(PhaseElectrolyteCPAMM phase, double temperature) {
    if (temperature != stateTemperature || amounts.length != phase.getNumberOfComponents()) {
      return false;
    }
    for (int i = 0; i < amounts.length; i++) {
      ComponentInterface component = phase.getComponent(i);
      if (component.getIonicCharge() == 0.0 && component.getNumberOfMolesInPhase() != amounts[i]) {
        return false;
      }
    }
    return true;
  }

  /**
   * Exact binary Oster dielectric state.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class OsterState {
    /** Oster interaction parameter retained from the scalar implementation. */
    private static final double OSTER_INTERACTION = -0.3;
    /** State value. */
    private final double value;
    /** Temperature derivative. */
    private final double dT;
    /** Second temperature derivative. */
    private final double dTT;
    /** Composition derivatives. */
    private final double[] dN;
    /** Composition-temperature derivatives. */
    private final double[] dNT;
    /** Composition Hessian. */
    private final double[][] dNN;

    /**
     * Builds the binary Oster state.
     *
     * @param phase electrolyte phase
     * @param temperature temperature [K]
     */
    private OsterState(PhaseElectrolyteCPAMM phase, double temperature) {
      int count = phase.getNumberOfComponents();
      dN = new double[count];
      dNT = new double[count];
      dNN = new double[count][count];
      int first = -1;
      int second = -1;
      for (int i = 0; i < count; i++) {
        if (phase.getComponent(i).getIonicCharge() == 0.0) {
          if (first < 0) {
            first = i;
          } else {
            second = i;
          }
        }
      }
      // The interaction multiplies a signed contrast. Orient it by identity, never by feed order.
      String left = phase.getComponent(first).getComponentName();
      String right = phase.getComponent(second).getComponentName();
      if ("water".equals(right) || (!"water".equals(left) && left.compareTo(right) > 0)) {
        int temp = first;
        first = second;
        second = temp;
      }
      ComponentInterface a = phase.getComponent(first);
      ComponentInterface b = phase.getComponent(second);
      double weightA = positiveMolarVolume(a);
      double weightB = positiveMolarVolume(b);
      double totalWeight = a.getNumberOfMolesInPhase() * weightA + b.getNumberOfMolesInPhase() * weightB;
      if (totalWeight < 1e-50) {
        value = 0.0;
        dT = 0.0;
        dTT = 0.0;
        return;
      }
      double fraction = a.getNumberOfMolesInPhase() * weightA / totalWeight;
      double epsilonA = a.getDielectricConstant(temperature);
      double epsilonB = b.getDielectricConstant(temperature);
      double epsilonAT = a.getDielectricConstantdT(temperature);
      double epsilonBT = b.getDielectricConstantdT(temperature);
      double epsilonATT = a.getDielectricConstantdTdT(temperature);
      double epsilonBTT = b.getDielectricConstantdTdT(temperature);
      double h = fraction + OSTER_INTERACTION * fraction * (1.0 - fraction);
      double hFirst = 1.0 + OSTER_INTERACTION * (1.0 - 2.0 * fraction);
      double hSecond = -2.0 * OSTER_INTERACTION;
      double difference = epsilonA - epsilonB;
      double differenceT = epsilonAT - epsilonBT;
      value = epsilonB + h * difference;
      dT = epsilonBT + h * differenceT;
      dTT = epsilonBTT + h * (epsilonATT - epsilonBTT);
      double[] fractionN = new double[count];
      fractionN[first] = weightA * (1.0 - fraction) / totalWeight;
      fractionN[second] = -weightB * fraction / totalWeight;
      double[] weights = new double[count];
      weights[first] = weightA;
      weights[second] = weightB;
      for (int i = 0; i < count; i++) {
        dN[i] = hFirst * fractionN[i] * difference;
        dNT[i] = hFirst * fractionN[i] * differenceT;
        for (int j = 0; j < count; j++) {
          double fractionNN = -(weights[i] * fractionN[j] + weights[j] * fractionN[i]) / totalWeight;
          dNN[i][j] = (hSecond * fractionN[i] * fractionN[j] + hFirst * fractionNN) * difference;
        }
      }
    }
  }

  /**
   * Returns a positive solvent weighting volume, preserving the scalar model's fallback.
   *
   * @param component solvent component
   * @return weighting volume
   */
  private static double positiveMolarVolume(ComponentInterface component) {
    double volume = component.getCriticalVolume();
    return volume > 0.0 ? volume : 18.0;
  }
}

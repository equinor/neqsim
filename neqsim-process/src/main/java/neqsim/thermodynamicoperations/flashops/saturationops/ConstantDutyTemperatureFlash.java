package neqsim.thermodynamicoperations.flashops.saturationops;

import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.PTPhaseEnvelopeMichelsen;

/**
 * constantDutyTemperatureFlash class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class ConstantDutyTemperatureFlash extends ConstantDutyFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for constantDutyTemperatureFlash.
   */
  public ConstantDutyTemperatureFlash() {
  }

  /**
   * Constructor for constantDutyTemperatureFlash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public ConstantDutyTemperatureFlash(SystemInterface system) {
    super(system);
  }

  /** Mole fraction at or below which a component is treated as absent. */
  protected static final double TRACE_MOLE_FRACTION = 1e-20;
  /**
   * Largest volume of a liquid, as a multiple of the covolume. In a survey of about 10 000 random mixtures the feed at
   * a liquid-liquid boundary had at most 2.05. The feed at a dew point below the average critical temperature had at
   * least 3.6, also at 99.9 % of the cricondenbar.
   */
  private static final double LARGEST_LIQUID_VOLUME_RATIO = 3.0;
  /**
   * Relative volume difference above which two phases of the same composition are the gas and liquid of an azeotrope.
   */
  private static final double AZEOTROPE_VOLUME_DIFFERENCE = 0.1;

  /**
   * Check whether a system contains water in a non-negligible amount.
   *
   * <p>
   * The dew point saturation flashes seed the incipient liquid as essentially pure water when water is a component of
   * the system. That is the correct start for the aqueous dew point, but a component carrying zero moles must not
   * change the result, so the aqueous seed is only used when water actually has a mole fraction.
   * </p>
   *
   * @param system the system to inspect, not null
   * @return true when water is present with a mole fraction above {@value #TRACE_MOLE_FRACTION}, false otherwise
   */
  protected static boolean hasSignificantWater(SystemInterface system) {
    if (!system.getPhase(0).hasComponent("water")) {
      return false;
    }
    return system.getPhase(0).getComponent("water").getz() > TRACE_MOLE_FRACTION;
  }

  /**
   * Check whether an iteration for a mixture ended with two copies of the feed instead of a gas and a liquid.
   *
   * <p>
   * All K-values are one in that trivial solution, for any temperature. The iteration stops a little before it, so the
   * K-values alone do not separate it from a real point close to the critical point. Nearly equal molar volumes do. The
   * K-values are also one at an azeotrope, which is a real point: gas and liquid have the same composition there, and
   * very different volumes.
   * </p>
   *
   * @param system fluid with both phases initialized
   * @param kValueDeviation sum of the absolute deviations of the K-values from one
   * @return true when the two phases are the same
   */
  protected static boolean isTrivialSolution(SystemInterface system, double kValueDeviation) {
    double volumeDifference = Math.abs(system.getPhase(0).getMolarVolume() / system.getPhase(1).getMolarVolume() - 1.0);
    if (kValueDeviation < 1.0e-3) {
      return !(volumeDifference > AZEOTROPE_VOLUME_DIFFERENCE);
    }
    return kValueDeviation < 0.2 && volumeDifference < 0.02;
  }

  /**
   * Check whether a phase is a liquid, seen from its density and temperature.
   *
   * <p>
   * A feed that is a liquid has no dew point. When it is cooled it can still form a second, heavier liquid, for example
   * methane with CO2 or H2S below about 200 K. That boundary has equal fugacities and a denser new phase, just as a dew
   * point has, so only the feed tells the two apart. Two conditions are needed:
   * </p>
   * <ul>
   * <li>The volume is below {@value #LARGEST_LIQUID_VOLUME_RATIO} times the covolume. At the critical point the ratio
   * is 3.85 for SRK and 3.95 for Peng-Robinson, and a liquid is denser than that.</li>
   * <li>The temperature is below the mole-fraction average of the critical temperatures. A gas above several hundred
   * bara can be as dense as a liquid, and can have a real dew point, but it is warmer.</li>
   * </ul>
   *
   * @param phase initialized phase with the composition of the feed
   * @param temperature temperature in kelvin
   * @return true for a liquid; false for a gas, a warm dense fluid, or a model without a covolume
   */
  static boolean isLiquid(PhaseInterface phase, double temperature) {
    return volumeToCovolumeRatio(phase) < LARGEST_LIQUID_VOLUME_RATIO
        && temperature < phase.getPseudoCriticalTemperature();
  }

  /**
   * Calculate the ratio of the volume of a phase to its covolume, the smallest volume the equation of state allows.
   *
   * @param phase initialized phase
   * @return ratio without unit, or NaN when the model has no covolume
   */
  static double volumeToCovolumeRatio(PhaseInterface phase) {
    double covolume = phase.getB() / phase.getNumberOfMolesInPhase();
    return covolume > 0.0 ? phase.getMolarVolume() / covolume : Double.NaN;
  }

  /**
   * Check whether a fluid can form a water, alcohol or glycol liquid.
   *
   * <p>
   * Such a liquid also separates from a liquid hydrocarbon or liquid CO2, and that boundary is a wanted result. A
   * liquid feed is therefore no reason to refuse it.
   * </p>
   *
   * @param system fluid with initialized feed composition
   * @return true when such a component is present
   */
  static boolean canFormAqueousLiquid(SystemInterface system) {
    PhaseInterface feed = system.getPhase(0);
    for (int i = 0; i < feed.getNumberOfComponents(); i++) {
      ComponentInterface component = feed.getComponent(i);
      if (component.getz() > TRACE_MOLE_FRACTION
          && PTPhaseEnvelopeMichelsen.isAqueousComponent(component.getComponentName())) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    // If you have chemical reactions coupled to T, keep this hook.
    if (system.isChemicalSystem()) {
      system.getChemicalReactionOperations().solveChemEq(0);
    }

    final int maxIter = 300;
    final double tolRel = 1e-10;
    final double damp2P = 0.47; // damping for 2-phase Newton
    final double damp1P = 0.60; // damping for 1-phase (incipient) Newton
    final double maxStep = 20.0; // max |ΔT| per iteration [K]
    final double tiny = 1e-16;

    int iterations = 0;
    double dT = 0.0;

    do {
      iterations++;
      system.init(2);

      final int nc = system.getPhases()[0].getNumberOfComponents();
      double Told = system.getTemperature();

      // ---------- SPECIAL CASE: pure component ----------
      if (nc == 1) {
        // For a pure component at fixed P, saturation condition is: ln(phi^V) - ln(phi^L) = 0
        // Use phase[1] as vapor, phase[0] as liquid (swap if your convention differs).
        double lnphiV = system.getPhases()[1].getComponent(0).getLogFugacityCoefficient();
        double lnphiL = system.getPhases()[0].getComponent(0).getLogFugacityCoefficient();
        double dlnphiVdT = system.getPhases()[1].getComponent(0).getdfugdt();
        double dlnphiLdT = system.getPhases()[0].getComponent(0).getdfugdt();

        double g = (lnphiV - lnphiL);
        double dg = (dlnphiVdT - dlnphiLdT);
        if (Math.abs(dg) < tiny || Double.isNaN(dg)) {
          dg = Math.copySign(tiny, (dg == 0.0 ? 1.0 : dg));
        }

        dT = -damp1P * (g / dg);
        if (Double.isNaN(dT) || Double.isInfinite(dT)) {
          dT = -1.0;
        }
        if (dT > maxStep) {
          dT = maxStep;
        }
        if (dT < -maxStep) {
          dT = -maxStep;
        }

        system.setTemperature(Told + dT);
        continue;
      }

      // ---------- MULTICOMPONENT ----------
      // Build K and dK/dT using fugacity coefficients (match your pressure code's orientation)
      final double[] Ki = new double[nc];
      final double[] dKidt = new double[nc];
      final double[] zi = new double[nc];

      for (int i = 0; i < nc; i++) {
        neqsim.thermo.component.ComponentInterface cL = system.getPhases()[0].getComponent(i); // treat
        // [0]=liq
        neqsim.thermo.component.ComponentInterface cV = system.getPhases()[1].getComponent(i); // treat
        // [1]=vap

        double phiL = cL.getFugacityCoefficient();
        double phiV = cV.getFugacityCoefficient();

        double dlnphiLdT = cL.getdfugdt(); // assumed d(ln phi)/dT
        double dlnphiVdT = cV.getdfugdt();

        // Keep the same K-orientation as your pressure routine: K = phiV / phiL (i.e., y/x)
        Ki[i] = phiV / phiL;
        dKidt[i] = Ki[i] * (dlnphiVdT - dlnphiLdT);
        zi[i] = cV.getz(); // overall z (same on both phases)

        // Store K where your RR/x-y uses it
        cL.setK(Ki[i]);
        cV.setK(Ki[i]);
      }

      // Rachford–Rice endpoint checks to detect if a physical split exists (β in (0,1))
      double f0 = 0.0; // sum z_i (K_i - 1)
      double f1 = -1.0; // sum z_i / K_i - 1
      for (int i = 0; i < nc; i++) {
        f0 += zi[i] * (Ki[i] - 1.0);
        f1 += zi[i] / Ki[i];
      }

      boolean twoPhasePossible = (f0 * f1) < 0.0;

      if (twoPhasePossible) {
        // ---------- Two-phase Newton on Σ(y - x) ----------
        system.calc_x_y_nonorm();

        double funk = 0.0;
        double deriv = 0.0;

        double beta = system.getBeta();
        for (int i = 0; i < nc; i++) {
          neqsim.thermo.component.ComponentInterface cL = system.getPhases()[0].getComponent(i);
          neqsim.thermo.component.ComponentInterface cV = system.getPhases()[1].getComponent(i);

          double K = Ki[i];
          double dKdT = dKidt[i];
          double z = zi[i];

          double denom = 1.0 - beta + beta * K;
          double dxidT = -z * beta * dKdT / (denom * denom);
          double dyidT = dKdT * cV.getx() + K * dxidT; // note: uses x from phase[1] as in
                                                       // your P
          // solver

          funk += cL.getx() - cV.getx(); // match your pressure code sign convention
          deriv += dyidT - dxidT;
        }

        if (Math.abs(deriv) < tiny || Double.isNaN(deriv)) {
          deriv = Math.copySign(tiny, (deriv == 0.0 ? 1.0 : deriv));
        }

        dT = -damp2P * (funk / deriv);
      } else {
        // ---------- Single-phase: move to incipient boundary directly ----------
        // Decide bubble (liquid-like) vs dew (vapor-like)
        boolean bubbleSide;
        if ((f0 < 0.0 && f1 < 0.0) || (f0 > 0.0 && f1 > 0.0)) {
          // both negative -> bubble; both positive -> dew
          bubbleSide = (f0 < 0.0);
        } else {
          // rare numerical ambiguity
          bubbleSide = Math.abs(f0) < Math.abs(f1);
        }

        double g = 0.0;
        double dg = 0.0;
        if (bubbleSide) {
          // Bubble condition: Σ z_i K_i - 1 = 0
          for (int i = 0; i < nc; i++) {
            g += zi[i] * Ki[i];
            dg += zi[i] * dKidt[i];
          }
          g -= 1.0;
        } else {
          // Dew condition: Σ z_i / K_i - 1 = 0
          for (int i = 0; i < nc; i++) {
            g += zi[i] / Ki[i];
            dg += -zi[i] * dKidt[i] / (Ki[i] * Ki[i]);
          }
          g -= 1.0;
        }

        if (Math.abs(dg) < tiny || Double.isNaN(dg)) {
          dg = Math.copySign(tiny, (dg == 0.0 ? 1.0 : dg));
        }
        dT = -damp1P * (g / dg);
      }

      // Step-limit, update, and loop
      if (Double.isNaN(dT) || Double.isInfinite(dT)) {
        dT = -1.0;
      }
      if (dT > maxStep) {
        dT = maxStep;
      }
      if (dT < -maxStep) {
        dT = -maxStep;
      }

      system.setTemperature(Told + dT);

      // If you couple chemistry strongly to T, you may want:
      // if (system.isChemicalSystem()) system.getChemicalReactionOperations().solveChemEq(0);
    } while ((((Math.abs(dT) / Math.max(1.0, system.getTemperature())) > tolRel) && iterations < maxIter)
        || iterations < 3);
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }

  /** {@inheritDoc} */
  @Override
  public org.jfree.chart.JFreeChart getJFreeChart(String name) {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem() {
    return system;
  }
}

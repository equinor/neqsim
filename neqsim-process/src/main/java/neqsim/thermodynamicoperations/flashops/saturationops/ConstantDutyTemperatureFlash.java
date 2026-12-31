package neqsim.thermodynamicoperations.flashops.saturationops;

import neqsim.thermo.system.SystemInterface;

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
   * K-values alone do not separate it from a real point close to the critical point. Nearly equal molar volumes do.
   * </p>
   *
   * @param system fluid with both phases initialized
   * @param kValueDeviation sum of the absolute deviations of the K-values from one
   * @return true when the two phases are the same
   */
  protected static boolean isTrivialSolution(SystemInterface system, double kValueDeviation) {
    if (kValueDeviation < 1.0e-3) {
      return true;
    }
    double volumeRatio = system.getPhase(0).getMolarVolume() / system.getPhase(1).getMolarVolume();
    return kValueDeviation < 0.2 && Math.abs(volumeRatio - 1.0) < 0.02;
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

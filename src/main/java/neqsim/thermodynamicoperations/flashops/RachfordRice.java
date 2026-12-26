/*
 * RachfordRice.java
 *
 * Created on 1.april 2024
 */
package neqsim.thermodynamicoperations.flashops;

import static neqsim.thermo.ThermodynamicModelSettings.phaseFractionMinimumLimit;
import java.io.Serializable;
import java.util.Arrays;
import org.apache.commons.math3.util.MathArrays;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Calculates vapor and liquid fractions from equilibrium ratios and feed composition.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class RachfordRice implements Serializable {
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(RachfordRice.class);
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  private double[] beta = new double[2];
  private static volatile String method = "Nielsen2023"; // alternative use Nielsen2023 or
  // Michelsen2001
  // Work arrays reused across iterations
  private double[] c = new double[0];
  private double[] d = new double[0];

  /**
   * Getter for the field <code>method</code>.
   *
   * @return a {@link java.lang.String} object
   */
  public static String getMethod() {
    return RachfordRice.method;
  }

  /**
   * Setter for the field <code>method</code>.
   *
   * @param method a {@link java.lang.String} object
   */
  public static void setMethod(String method) {
    RachfordRice.method = method;
  }

  /**
   * Store both fractions, keeping the trace phase at the configured limit even at a single-phase endpoint.
   *
   * @param vaporFraction calculated vapor fraction
   * @return bounded vapor fraction
   */
  private double storeBeta(double vaporFraction) {
    if (vaporFraction <= phaseFractionMinimumLimit) {
      beta[0] = phaseFractionMinimumLimit;
      beta[1] = 1.0 - phaseFractionMinimumLimit;
    } else if (vaporFraction >= 1.0 - phaseFractionMinimumLimit) {
      beta[0] = 1.0 - phaseFractionMinimumLimit;
      beta[1] = phaseFractionMinimumLimit;
    } else {
      beta[0] = vaporFraction;
      beta[1] = 1.0 - vaporFraction;
    }
    return beta[0];
  }

  /**
   * calcBeta. For gas liquid systems. Method used is defined in method String variable
   *
   * @param K equilibrium-ratio array; this method does not modify the caller's array
   * @param z an array of type double
   * @return Beta Mole fraction of gas phase
   * @throws neqsim.util.exception.IsNaNException if any.
   * @throws neqsim.util.exception.TooManyIterationsException if any.
   */
  public double calcBeta(double[] K, double[] z)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    if (method.equals("Michelsen2001")) {
      return calcBetaMichelsen2001(K, z);
    } else if (method.equals("Nielsen2023")) {
      return calcBetaNielsen2023(K, z);
    } else {
      return calcBetaMichelsen2001(K, z);
    }
  }

  /**
   * calcBeta. For gas liquid systems. Method based on Michelsen Mollerup, 2001
   *
   * @param K equilibrium-ratio array; this method does not modify the caller's array
   * @param z an array of type double
   * @return Beta Mole fraction of gas phase
   * @throws neqsim.util.exception.IsNaNException if any.
   * @throws neqsim.util.exception.TooManyIterationsException if any.
   */
  public double calcBetaMichelsen2001(double[] K, double[] z)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    int i;
    double midler = 0;
    double minBeta = phaseFractionMinimumLimit;
    double maxBeta = 1.0 - phaseFractionMinimumLimit;
    double g0 = -1.0;
    double g1 = 1.0;

    // Skip ionic components (K < 1e-30) as they don't participate in VLE.
    // Ions stay entirely in the liquid phase and should not affect the
    // Rachford-Rice phase fraction calculation.
    for (i = 0; i < K.length; i++) {
      if (K[i] < 1e-30) {
        continue; // Skip ions
      }
      midler = (K[i] * z[i] - 1.0) / (K[i] - 1.0);
      if ((midler > minBeta) && (K[i] > 1.0)) {
        minBeta = midler;
      }
      midler = (1.0 - z[i]) / (1.0 - K[i]);
      if ((midler < maxBeta) && (K[i] < 1.0)) {
        maxBeta = midler;
      }
      g0 += z[i] * K[i];
      g1 += -z[i] / K[i];
    }

    // logger.debug("Max beta " + maxBeta + " min beta " + minBeta);

    if (g0 < 0) {
      return storeBeta(0.0);
    }
    if (g1 > 0) {
      return storeBeta(1.0);
    }

    double nybeta = (minBeta + maxBeta) / 2.0;
    double gtest = 0.0;
    for (i = 0; i < K.length; i++) {
      if (K[i] < 1e-30) {
        continue; // Skip ions
      }
      gtest += z[i] * (K[i] - 1.0) / (1.0 - nybeta + nybeta * K[i]);
    }

    if (gtest >= 0) {
      minBeta = nybeta;
    } else {
      maxBeta = nybeta;
    }

    if (gtest < 0) {
      double minold = minBeta;
      minBeta = 1.0 - maxBeta;
      maxBeta = 1.0 - minold;
    }

    int iterations = 0;
    int maxIterations = 300;
    double step = 1.0;
    double gbeta = 0.0;
    double deriv = 0.0;
    double betal = 1.0 - nybeta;
    do {
      iterations++;
      if (gtest >= 0) {
        deriv = 0.0;
        gbeta = 0.0;

        for (i = 0; i < K.length; i++) {
          if (K[i] < 1e-30) {
            continue; // Skip ions
          }
          double temp1 = (K[i] - 1.0);
          double temp2 = 1.0 + temp1 * nybeta;
          deriv += -(z[i] * temp1 * temp1) / (temp2 * temp2);
          gbeta += z[i] * (K[i] - 1.0) / (1.0 + (K[i] - 1.0) * nybeta);
        }

        if (gbeta >= 0) {
          minBeta = nybeta;
        } else {
          maxBeta = nybeta;
        }
        nybeta -= (gbeta / deriv);

        if (nybeta > maxBeta) {
          nybeta = maxBeta;
        }
        if (nybeta < minBeta) {
          nybeta = minBeta;
        }
      } else {
        deriv = 0.0;
        gbeta = 0.0;

        for (i = 0; i < K.length; i++) {
          if (K[i] < 1e-30) {
            continue; // Skip ions
          }
          deriv -= (z[i] * (K[i] - 1.0) * (1.0 - K[i])) / Math.pow((betal + (1 - betal) * K[i]), 2);
          gbeta += z[i] * (K[i] - 1.0) / (betal + (-betal + 1.0) * K[i]);
        }

        if (gbeta < 0) {
          minBeta = betal;
        } else {
          maxBeta = betal;
        }

        betal -= (gbeta / deriv);

        if (betal > maxBeta) {
          betal = maxBeta;
        }
        if (betal < minBeta) {
          betal = minBeta;
        }
        nybeta = 1.0 - betal;
      }
      step = gbeta / deriv;
    } while (Math.abs(step) >= 1.0e-11 && iterations < maxIterations);
    nybeta = storeBeta(nybeta);

    if (iterations >= maxIterations) {
      logger.debug("error " + beta[1]);
      logger.debug("gbeta " + gbeta);
      logger.debug("K " + Arrays.toString(K));
      logger.debug("z " + Arrays.toString(z));
      throw new neqsim.util.exception.TooManyIterationsException(new RachfordRice(), "calcBetaMichelsen2001",
          maxIterations);
    }
    if (Double.isNaN(nybeta)) {
      throw new neqsim.util.exception.IsNaNException(new RachfordRice(), "calcBetaMichelsen2001", "beta");
    }
    return nybeta;
  }

  /**
   * Solve the linear equation obtained after clearing two denominators. Ratios equal to one have no residual and drop
   * out. Leave ionic handling and mixtures with more terms to the general solver.
   *
   * @param k equilibrium ratios
   * @param z feed mole fractions
   * @return the unbounded root, or NaN if the general solver is needed
   */
  private static double binaryFraction(double[] k, double[] z) {
    int first = -1;
    int second = -1;
    for (int i = 0; i < k.length; i++) {
      if (k[i] == 1.0) {
        continue;
      }
      if (first < 0) {
        first = i;
      } else if (second < 0) {
        second = i;
      } else {
        return Double.NaN;
      }
    }
    if (second < 0 || k[first] < 1e-30 || k[second] < 1e-30 || z[first] <= 0.0 || z[second] <= 0.0) {
      return Double.NaN;
    }
    double delta0 = k[first] - 1.0;
    double delta1 = k[second] - 1.0;
    double product = delta0 * delta1;
    if (product >= 0.0 || !Double.isFinite(product)) {
      return Double.NaN;
    }
    // Compensate product rounding when the weighted terms nearly cancel.
    double residual = MathArrays.linearCombination(z[first], delta0, z[second], delta1);
    return -residual / ((z[first] + z[second]) * product);
  }

  /**
   * calcBetaNielsen2023. For gas liquid systems. Method based on Avoiding round-off error in the Rachford–Rice
   * equation, Nielsen, Lia, 2023. For two participating components with ratios on opposite sides of unity, the equation
   * is solved directly.
   *
   * @param K equilibrium-ratio array; this method does not modify the caller's array
   * @param z an array of type double
   * @return Beta Mole fraction of gas phase
   * @throws neqsim.util.exception.IsNaNException if any.
   * @throws neqsim.util.exception.TooManyIterationsException if any.
   */
  public double calcBetaNielsen2023(double[] K, double[] z)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    // Subtracting one from sum(z*K) can lose the entire residual near unity.
    double fraction = binaryFraction(K, z);
    if (Double.isFinite(fraction)) {
      return storeBeta(fraction);
    }

    double g0 = -1.0;
    double g1 = 1.0;

    // Skip ionic components (K < 1e-30) as they don't participate in VLE.
    // Ions stay entirely in the liquid phase and should not affect the
    // Rachford-Rice phase fraction calculation.
    for (int i = 0; i < K.length; i++) {
      if (K[i] < 1e-30) {
        continue; // Skip ions
      }
      g0 += z[i] * K[i];
      g1 += -z[i] / K[i];
    }

    if (g0 < 0) {
      return storeBeta(0.0);
    }
    if (g1 > 0) {
      return storeBeta(1.0);
    }

    double V = 0.5;
    double h = 0.0;

    for (int i = 0; i < K.length; i++) {
      if (K[i] < 1e-30) {
        continue; // Skip ions
      }
      h += z[i] * (K[i] - 1.0) / (1.0 + V * (K[i] - 1.0));
    }
    if (c.length != K.length) {
      c = new double[K.length];
      d = new double[K.length];
    }
    double Kmax = 0.0;
    double Kmin = Double.MAX_VALUE;
    for (int i = 0; i < K.length; i++) {
      // A tiny reciprocal of a volatile neutral species must not be classified as an ion.
      if (K[i] < 1e-30) {
        c[i] = 0.0;
        d[i] = 0.0;
        continue;
      }
      double Ki = h > 0.0 ? 1.0 / K[i] : K[i];
      // Keep the bounds based on the unclamped ratios.
      if (Ki > Kmax) {
        Kmax = Ki;
      }
      if (Ki < Kmin) {
        Kmin = Ki;
      }
      if (Ki < 1e-25) {
        Ki = 1e-25;
      } else if (Ki > 1e25) {
        Ki = 1e25;
      }
      double denom = 1.0 - Ki;
      if (Math.abs(denom) < 1e-25) {
        denom = denom < 0 ? -1e-25 : 1e-25;
      }
      c[i] = 1.0 / denom;
    }

    double alphaMin = 1.0 / (1.0 - Kmax);
    double alphaMax = 1.0 / (1.0 - Kmin);
    double alpha = V;
    double a = (alpha - alphaMin) / (alphaMax - alpha);
    double b = 1.0 / (alpha - alphaMin);
    for (int i = 0; i < K.length; i++) {
      if (K[i] >= 1e-30) {
        d[i] = (alphaMin - c[i]) / (alphaMax - alphaMin);
      }
    }

    double hb = 0.0;
    double amax = alpha;
    double bmax = 1e20;
    double amin = 0;
    double bmin = 1.0 / (alphaMax - alphaMin);
    int iter = 0;
    int maxIterations = 300;
    double funk = 0.0;
    double tol = 1e-10;
    do {
      iter++;
      funk = 0.0;
      double funkder = 0.0;
      hb = 0.0;
      double hbder = 0.0;
      for (int i = 0; i < K.length; i++) {
        if (K[i] < 1e-30) {
          continue; // Skip ions
        }
        double denominatorA = d[i] + a * (1.0 + d[i]);
        double denominatorB = 1.0 + b * (alphaMin - c[i]);
        funk -= z[i] * a * (1.0 + a) / denominatorA;
        funkder -= z[i] * (a * a + (1.0 + a) * (1.0 + a) * d[i]) / (denominatorA * denominatorA);
        hb += z[i] * b / denominatorB;
        hbder += z[i] / (denominatorB * denominatorB);
      }
      if (Math.abs(funk) < tol && Math.abs(hb) < tol) {
        break;
      }
      if (funk > 0) {
        amax = a;
      } else {
        amin = a;
      }
      if (hb > 0) {
        bmax = b;
      } else {
        bmin = b;
      }
      a = a - funk / funkder;
      if (a > amax || a < amin) {
        a = (amax + amin) / 2.0;
      }
      b = b - hb / hbder;
      if (b > bmax || b < bmin) {
        b = (bmax + bmin) / 2.0;
      }
    } while (iter < maxIterations);

    V = -((1 / b) / a - alphaMax);

    if (h > 0) {
      V = 1 - V;
    }

    V = storeBeta(V);

    if (Math.abs(funk) >= tol || Math.abs(hb) >= tol) {
      logger.error("Rachford rice did not coverge afer " + maxIterations + " iterations");
      logger.debug("K " + Arrays.toString(K));
      logger.debug("z " + Arrays.toString(z));

      throw new neqsim.util.exception.TooManyIterationsException(new RachfordRice(), "calcBetaNielsen2023",
          maxIterations);
    }
    if (Double.isNaN(V)) {
      throw new neqsim.util.exception.IsNaNException(new RachfordRice(), "calcBetaNielsen2023", "beta");
    }

    return V;
  }

  /**
   * Getter for the field <code>beta</code>.
   *
   * @return an array of type double
   */
  public double[] getBeta() {
    return beta;
  }

  /**
   * calcBetaS.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @return a double
   * @throws neqsim.util.exception.IsNaNException if any.
   * @throws neqsim.util.exception.TooManyIterationsException if any.
   */
  public final double calcBetaS(SystemInterface system)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    ComponentInterface[] compArray = system.getPhase(0).getComponents();

    int i;
    double midler = 0;
    double minBeta = phaseFractionMinimumLimit;
    double maxBeta = 1.0 - phaseFractionMinimumLimit;
    double g0 = -1.0;
    double g1 = 1.0;

    for (i = 0; i < system.getNumberOfComponents(); i++) {
      midler = (compArray[i].getK() * compArray[i].getz() - 1.0) / (compArray[i].getK() - 1.0);
      if ((midler > minBeta) && (compArray[i].getK() > 1.0)) {
        minBeta = midler;
      }
      midler = (1.0 - compArray[i].getz()) / (1.0 - compArray[i].getK());
      if ((midler < maxBeta) && (compArray[i].getK() < 1.0)) {
        maxBeta = midler;
      }
      g0 += compArray[i].getz() * compArray[i].getK();
      g1 += -compArray[i].getz() / compArray[i].getK();
    }

    if (g0 < 0) {
      this.beta[1] = 1.0 - phaseFractionMinimumLimit;
      this.beta[0] = phaseFractionMinimumLimit;
      return this.beta[0];
    }
    if (g1 > 0) {
      this.beta[1] = phaseFractionMinimumLimit;
      this.beta[0] = 1.0 - phaseFractionMinimumLimit;
      return this.beta[0];
    }

    double nybeta = (minBeta + maxBeta) / 2.0;

    double gtest = 0.0;
    for (i = 0; i < system.getNumberOfComponents(); i++) {
      gtest += compArray[i].getz() * (compArray[i].getK() - 1.0) / (1.0 - nybeta + nybeta * compArray[i].getK());
    }

    if (gtest >= 0) {
      minBeta = nybeta;
    } else {
      maxBeta = nybeta;
    }

    if (gtest < 0) {
      double minold = minBeta;
      minBeta = 1.0 - maxBeta;
      maxBeta = 1.0 - minold;
    }

    int iterations = 0;
    int maxIterations = 300;
    double step = 1.0;
    double deriv = 0.0;
    double gbeta = 0.0;
    double betal = 1.0 - nybeta;

    do {
      iterations++;
      if (gtest >= 0) {
        deriv = 0.0;
        gbeta = 0.0;

        for (i = 0; i < system.getNumberOfComponents(); i++) {
          double temp1 = (compArray[i].getK() - 1.0);
          double temp2 = 1.0 + temp1 * nybeta;
          deriv += -(compArray[i].getz() * temp1 * temp1) / (temp2 * temp2);
          gbeta += compArray[i].getz() * (compArray[i].getK() - 1.0) / (1.0 + (compArray[i].getK() - 1.0) * nybeta);
        }

        if (gbeta >= 0) {
          minBeta = nybeta;
        } else {
          maxBeta = nybeta;
        }
        nybeta -= (gbeta / deriv);

        if (nybeta > maxBeta) {
          nybeta = maxBeta;
        }
        if (nybeta < minBeta) {
          nybeta = minBeta;
        }
      } else {
        deriv = 0.0;
        gbeta = 0.0;

        for (i = 0; i < system.getNumberOfComponents(); i++) {
          deriv -= (compArray[i].getz() * (compArray[i].getK() - 1.0) * (1.0 - compArray[i].getK()))
              / Math.pow((betal + (1 - betal) * compArray[i].getK()), 2);
          gbeta += compArray[i].getz() * (compArray[i].getK() - 1.0) / (betal + (-betal + 1.0) * compArray[i].getK());
        }

        if (gbeta < 0) {
          minBeta = betal;
        } else {
          maxBeta = betal;
        }

        betal -= (gbeta / deriv);

        if (betal > maxBeta) {
          betal = maxBeta;
        }
        if (betal < minBeta) {
          betal = minBeta;
        }

        nybeta = 1.0 - betal;
      }
      step = gbeta / deriv;
    } while (Math.abs(step) >= 1.0e-10 && iterations < maxIterations); // &&

    if (nybeta <= phaseFractionMinimumLimit) {
      // this.phase = 1;
      nybeta = phaseFractionMinimumLimit;
    } else if (nybeta >= 1.0 - phaseFractionMinimumLimit) {
      // this.phase = 0;
      nybeta = 1.0 - phaseFractionMinimumLimit;
      // superheated vapour
    } else {
      // this.phase = 2;
    } // two-phase liquid-gas

    this.beta[0] = nybeta;
    this.beta[1] = 1.0 - nybeta;

    if (iterations >= maxIterations) {
      throw new neqsim.util.exception.TooManyIterationsException(this, "calcBetaS", maxIterations);
    }
    if (Double.isNaN(beta[1])) {
      /*
       * for (i = 0; i < numberOfComponents; i++) { System.out.println("K " + compArray[i].getK());
       * System.out.println("z " + compArray[i].getz()); }
       */
      throw new neqsim.util.exception.IsNaNException(this, "calcBetaS", "beta");
    }
    return this.beta[0];
  }
}

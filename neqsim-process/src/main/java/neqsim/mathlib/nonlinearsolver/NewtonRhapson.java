/*
 * newtonRhapson.java
 *
 * Created on 15. juli 2000, 17:43
 */

package neqsim.mathlib.nonlinearsolver;

import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * newtonRhapson class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class NewtonRhapson implements java.io.Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  int order;
  double[] polyConstants;
  double funkVal = 0;

  /** Convergence tolerance. */
  private static final double EPS = 1e-10;

  double derivVal = 0;

  double dubDerivVal = 0;

  private int maxIterations = 500;
  double xNew = 0;

  double xNew2;

  double x = 0;

  /**
   * Constructor for newtonRhapson.
   */
  public NewtonRhapson() {
  }

  /**
   * Setter for the field <code>order</code>.
   *
   * @param o a int
   */
  public void setOrder(int o) {
    order = o;
    polyConstants = new double[order + 1];
  }

  /**
   * setConstants.
   *
   * @param constants an array of type double
   */
  public void setConstants(double[] constants) {
    System.arraycopy(constants, 0, polyConstants, 0, constants.length);
  }

  /**
   * funkValue.
   *
   * @param x a double
   * @return a double
   */
  public double funkValue(double x) {
    funkVal = 0;

    for (int i = 0; i < polyConstants.length; i++) {
      funkVal += polyConstants[i] * Math.pow(x, order - i);
    }
    return funkVal;
  }

  /**
   * derivValue.
   *
   * @param x a double
   * @return a double
   */
  public double derivValue(double x) {
    derivVal = 0;

    for (int i = 0; i < polyConstants.length - 1; i++) {
      derivVal += (order - i) * polyConstants[i] * Math.pow(x, order - 1 - i);
    }

    return derivVal;
  }

  /**
   * Set the maximum number of iterations.
   *
   * @param maxIterations the maximum number of iterations
   */
  public void setMaxIterations(int maxIterations) {
    this.maxIterations = maxIterations;
  }

  /**
   * dubDerivValue.
   *
   * @param x a double
   * @return a double
   */
  public double dubDerivValue(double x) {
    dubDerivVal = 0;

    for (int i = 0; i < polyConstants.length - 2; i++) {
      dubDerivVal += (order - 1 - i) * (order - i) * polyConstants[i] * Math.pow(x, order - 2 - i);
    }

    return dubDerivVal;
  }

  /**
   * solve.
   *
   * @param xin a double
   * @return a double
   */
  public double solve(double xin) {
    int iterations = 0;

    x = xin;
    xNew = x;
    xNew2 = x;

    double residual;
    do {
      iterations++;

      double first = funkValue(xNew);
      double second = xNew == xNew2 ? first : funkValue(xNew2);
      if (Math.abs(first) < Math.abs(second)) {
        x = xNew;
        residual = first;
      } else {
        x = xNew2;
        residual = second;
      }
      double derivative = derivValue(x);
      // With two distinct roots, the lower-residual trial can be the other branch. Preserve the
      // established quadratic root selection unless a stationary root would give a zero over zero step.
      if (residual == 0.0 && derivative == 0.0) {
        return x;
      }
      double curvature = dubDerivValue(x);
      double discriminant = derivative * derivative - 2.0 * residual * curvature;
      if (curvature != 0.0 && discriminant > 0.0) {
        double center = x - derivative / curvature;
        double offset = Math.sqrt(discriminant) / curvature;
        xNew = center + offset;
        xNew2 = center - offset;
      } else {
        xNew = x - residual / derivative;
        xNew2 = xNew;
      }

      if (xNew < -0.99) {
        xNew = -0.99;
        // System.out.println("x++...........");
      }
      if (xNew > 1.5) {
        xNew = 1;
        // System.out.println("x--...........");
      }
    } while (Math.abs(residual) > EPS && iterations <= maxIterations);

    if (iterations == maxIterations) {
      System.out.println("Too many iterations...");
    }
    // System.out.println("iterations in newton-rhapson = " + iterations );

    return xNew;
  }

  /**
   * solve1order.
   *
   * @param xin a double
   * @return a double
   */
  public double solve1order(double xin) {
    int iterations = 0;

    x = xin;
    xNew = x;
    xNew2 = x;

    double residual;
    do {
      iterations++;
      x = xNew;
      residual = funkValue(x);
      if (residual == 0.0) {
        return x;
      }
      xNew = x - residual / derivValue(x);
      xNew2 = xNew;
    } while (Math.abs(residual) > EPS && iterations <= maxIterations);

    if (iterations == maxIterations) {
      System.out.println("Too many iterations...");
    }
    // System.out.println("iterations in newton-rhapson = " + iterations );

    return xNew;
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    NewtonRhapson test = new NewtonRhapson();
    test.setOrder(3);

    double[] constants = new double[] {-0.003058, -0.01806, -0.266, -0.2999};
    test.setConstants(constants);

    System.out.println("val : " + test.funkValue(-0.0));
    System.out.println("val : " + test.dubDerivValue(-0.3));
    System.out.println("val : " + test.derivValue(-0.3));
    // System.out.println("val : " + test.solve(-0.3));
  }
}

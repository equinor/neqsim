package neqsim.process.equipment.subsea;

/**
 * One mooring line of constant weight and fixed length that hangs at rest between an anchor on a flat seabed and a
 * fairlead.
 *
 * <p>
 * The shape follows from the balance of the line. The horizontal force {@code H} is the same everywhere, and the line
 * forms a catenary with parameter {@code a = H / w}, where {@code w} is the weight in water per metre. Two cases occur:
 * </p>
 * <ul>
 * <li>A part of the line rests on the seabed. The hanging part leaves the seabed horizontally, and the anchor sees only
 * the horizontal force.</li>
 * <li>The whole line hangs. It then pulls the anchor upwards too.</li>
 * </ul>
 *
 * <p>
 * Both cases use the same equations. Let {@code h} be the height of the fairlead, {@code s} the hanging length and
 * {@code c = sqrt(s^2 - h^2)}. For every catenary the horizontal distance of the hanging part is
 * {@code x = 2 a asinh(c / (2 a))}. With line on the seabed {@code c = sqrt(2 a h)}. This grows with the force until
 * the whole line hangs, and after that {@code c} is fixed by the length of the line.
 * </p>
 *
 * <p>
 * Stretch, current, seabed friction and dynamics are not included. A line that is almost straight is therefore too
 * stiff here.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class CatenaryMooringLine {
  /** Weight in water [kN/m]. */
  private final double weight;

  /** Height from the seabed to the fairlead [m]. */
  private final double height;

  /** Length from anchor to fairlead [m]. */
  private final double length;

  /** Largest value of c, reached when the whole line hangs [m]. It is also the longest possible distance. */
  private final double maximumChord;

  /**
   * Creates a line.
   *
   * @param weight weight in water [kN/m], above zero
   * @param height height from the seabed to the fairlead [m], above zero
   * @param length length of the line [m]
   * @param maximumChord square root of length squared minus height squared [m]
   */
  private CatenaryMooringLine(double weight, double height, double length, double maximumChord) {
    this.weight = weight;
    this.height = height;
    this.length = length;
    this.maximumChord = maximumChord;
  }

  /**
   * Creates the line that has a given horizontal force when the fairlead is a given distance from the anchor.
   *
   * @param weight weight in water [kN/m], above zero
   * @param height height from the seabed to the fairlead [m], above zero
   * @param force horizontal force [kN], above zero
   * @param distance horizontal distance from anchor to fairlead [m], above zero
   * @return line with the length that fits
   */
  static CatenaryMooringLine forDesignPoint(double weight, double height, double force, double distance) {
    double parameter = force / weight;
    double freeChord = Math.sqrt(2.0 * parameter * height);
    double freeDistance = 2.0 * parameter * asinh(freeChord / (2.0 * parameter));
    if (distance >= freeDistance) {
      double length = Math.hypot(height, freeChord) + distance - freeDistance;
      return new CatenaryMooringLine(weight, height, length, Math.sqrt((length - height) * (length + height)));
    }
    double chord = 2.0 * parameter * Math.sinh(distance / (2.0 * parameter));
    return new CatenaryMooringLine(weight, height, Math.hypot(height, chord), chord);
  }

  /**
   * Get the length of the line.
   *
   * @return length [m]
   */
  double getLength() {
    return length;
  }

  /**
   * Finds c, the square root of hanging length squared minus height squared.
   *
   * @param force horizontal force [kN]
   * @return c [m]
   */
  private double getChord(double force) {
    return Math.min(Math.sqrt(2.0 * force / weight * height), maximumChord);
  }

  /**
   * Checks if the whole line hangs, so that it pulls the anchor upwards.
   *
   * @param force horizontal force [kN]
   * @return true if no part of the line rests on the seabed
   */
  private boolean isFullyLifted(double force) {
    return Math.sqrt(2.0 * force / weight * height) > maximumChord;
  }

  /**
   * Get the length of the hanging part.
   *
   * @param force horizontal force [kN]
   * @return hanging length [m]
   */
  private double getSuspendedLength(double force) {
    return isFullyLifted(force) ? length : Math.hypot(height, getChord(force));
  }

  /**
   * Get the length of the part on the seabed.
   *
   * @param force horizontal force [kN]
   * @return length on the seabed [m], zero when the whole line hangs
   */
  double getSeabedLength(double force) {
    return Math.max(0.0, length - getSuspendedLength(force));
  }

  /**
   * Get the horizontal distance that the hanging part covers.
   *
   * @param force horizontal force [kN]
   * @return distance [m]
   */
  double getSuspendedDistance(double force) {
    if (force <= 0.0) {
      return 0.0; // a slack line hangs straight down
    }
    double parameter = force / weight;
    return 2.0 * parameter * asinh(getChord(force) / (2.0 * parameter));
  }

  /**
   * Get the horizontal distance from anchor to fairlead.
   *
   * @param force horizontal force [kN], zero or more
   * @return distance [m]
   */
  double getDistance(double force) {
    return getSeabedLength(force) + getSuspendedDistance(force);
  }

  /**
   * Finds the horizontal force at a given distance. The force always grows with the distance, so halving the interval
   * between zero and the largest force finds the answer safely.
   *
   * @param distance horizontal distance from anchor to fairlead [m]
   * @param largestForce force that is known to be at least as high as the answer [kN]
   * @return horizontal force [kN], zero when the line is slack
   */
  double getHorizontalForce(double distance, double largestForce) {
    if (distance <= length - height) {
      return 0.0;
    }
    double low = 0.0;
    double high = largestForce;
    for (int i = 0; i < 60 && high - low > 1.0e-10 * largestForce; i++) {
      double middle = 0.5 * (low + high);
      if (getDistance(middle) < distance) {
        low = middle;
      } else {
        high = middle;
      }
    }
    return 0.5 * (low + high);
  }

  /**
   * Get the change in horizontal force per metre the fairlead moves away from the anchor.
   *
   * <p>
   * The derivative of the distance is {@code dx/dH = 2 (asinh(z) - z / sqrt(1 + z^2)) / w} with {@code z = c / (2 a)},
   * both with and without line on the seabed. The two terms are almost equal for a tight line, so the first terms of
   * the series
   * {@code z^3/3 - 3 z^5/10} are used there.
   * </p>
   *
   * @param force horizontal force [kN], above zero
   * @return stiffness [kN/m]
   */
  double getStiffness(double force) {
    double z = getChord(force) * weight / (2.0 * force);
    double difference = z < 0.01 ? z * z * z * (1.0 / 3.0 - 0.3 * z * z) : asinh(z) - z / Math.sqrt(1.0 + z * z);
    return weight / (2.0 * difference);
  }

  /**
   * Get the vertical force at the fairlead. With line on the seabed it is the weight of the hanging part.
   *
   * @param force horizontal force [kN], above zero
   * @return vertical force [kN]
   */
  double getFairleadVerticalForce(double force) {
    if (!isFullyLifted(force)) {
      return weight * getSuspendedLength(force);
    }
    double z = maximumChord * weight / (2.0 * force);
    return 0.5 * weight * (height * Math.sqrt(1.0 + z * z) / z + length);
  }

  /**
   * Get the vertical force that lifts the anchor.
   *
   * @param force horizontal force [kN], above zero
   * @return uplift [kN], zero when a part of the line rests on the seabed
   */
  double getAnchorVerticalForce(double force) {
    return isFullyLifted(force) ? Math.max(0.0, getFairleadVerticalForce(force) - weight * length) : 0.0;
  }

  /**
   * Get the height of the line above the seabed.
   *
   * @param distanceFromLowEnd horizontal distance from the low end of the hanging part [m]
   * @param force horizontal force [kN], above zero
   * @return height [m]
   */
  double getHeight(double distanceFromLowEnd, double force) {
    double parameter = force / weight;
    double lowEndSlope = asinh(getAnchorVerticalForce(force) / force);
    // cosh(p + q) - cosh(p) written as a product, which stays accurate for a tight line
    double half = distanceFromLowEnd / (2.0 * parameter);
    return 2.0 * parameter * Math.sinh(lowEndSlope + half) * Math.sinh(half);
  }

  /**
   * Inverse hyperbolic sine for values of zero or more, accurate also for small values.
   *
   * @param value value, zero or more
   * @return inverse hyperbolic sine
   */
  private static double asinh(double value) {
    return Math.log1p(value + value * value / (1.0 + Math.sqrt(1.0 + value * value)));
  }
}

package neqsim.process.fielddevelopment.subsea;

import java.util.Locale;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.subsea.FlowlineSizeSelector;
import neqsim.thermo.system.SystemInterface;

/**
 * Mean flow velocity in a flowline or riser, compared with a low limit and with the erosional velocity of API RP 14E.
 *
 * <p>
 * The mean velocity is the mass flow divided by the density of the mixture and the inside area. It is calculated at
 * both ends, because the gas expands along the line. No limit is set on the diameter itself: a line is too large or too
 * small only for a given flow, and the velocity shows both.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class SubseaLineVelocity {
  /**
   * Velocity in m/s below which a line is reported as almost stagnant. The friction is then close to zero and the fluid
   * takes the temperature of the sea, so the results no longer say anything about the line.
   */
  public static final double LOW_VELOCITY = 0.1;

  /** The c-factor of API RP 14E for continuous service. */
  private static final double EROSIONAL_C_FACTOR = 100.0;

  private static final double SECONDS_PER_DAY = 86400.0;

  private final String lineName;
  private final double lengthM;
  private final LineEnd inlet;
  private final LineEnd outlet;

  /**
   * Calculates the velocity at both ends of a line that has been run.
   *
   * @param lineName name of the line
   * @param inlet inlet stream
   * @param outlet outlet stream
   * @param diameterM inside diameter in m
   * @param lengthM length in m
   */
  SubseaLineVelocity(String lineName, StreamInterface inlet, StreamInterface outlet, double diameterM, double lengthM) {
    this.lineName = lineName;
    this.lengthM = lengthM;
    double areaM2 = Math.PI * diameterM * diameterM / 4.0;
    this.inlet = LineEnd.of(inlet, areaM2);
    this.outlet = LineEnd.of(outlet, areaM2);
  }

  /**
   * Velocity and erosional limit at one end of a line.
   *
   * @param velocity mean velocity in m/s
   * @param erosionalVelocity API RP 14E limit in m/s
   */
  private record LineEnd(double velocity, double erosionalVelocity) {
    /**
     * Calculates the velocity of a stream in a pipe.
     *
     * @param stream stream at the end of the line
     * @param areaM2 inside area in m2
     * @return velocity and limit
     */
    private static LineEnd of(StreamInterface stream, double areaM2) {
      // A copy keeps the stream unchanged. The volume is solved again, because a unit that only lowers the pressure can
      // leave the volume of its inlet in the outlet fluid.
      SystemInterface fluid = stream.getFluid().clone();
      fluid.init(1);
      fluid.initPhysicalProperties("density");
      double density = fluid.getDensity("kg/m3");
      double velocity = stream.getFlowRate("kg/sec") / (density * areaM2);
      return new LineEnd(velocity, FlowlineSizeSelector.erosionalVelocity(density, EROSIONAL_C_FACTOR));
    }

    /**
     * Compares the velocity with the limit.
     *
     * @return velocity divided by the erosional velocity
     */
    private double utilization() {
      return velocity / erosionalVelocity;
    }
  }

  /**
   * Gets the name of the line.
   *
   * @return name
   */
  public String getLineName() {
    return lineName;
  }

  /**
   * Gets the velocity at the inlet.
   *
   * @return mean velocity in m/s
   */
  public double getInletVelocity() {
    return inlet.velocity();
  }

  /**
   * Gets the velocity at the outlet.
   *
   * @return mean velocity in m/s
   */
  public double getOutletVelocity() {
    return outlet.velocity();
  }

  /**
   * Gets the erosional velocity at the end where the flow is closest to it.
   *
   * @return API RP 14E velocity in m/s with a c-factor of 100
   */
  public double getErosionalVelocity() {
    return governingEnd().erosionalVelocity();
  }

  /**
   * Finds the end where the velocity is closest to, or most above, the erosional velocity.
   *
   * @return governing end
   */
  private LineEnd governingEnd() {
    return outlet.utilization() >= inlet.utilization() ? outlet : inlet;
  }

  /**
   * Tells whether the line is almost stagnant.
   *
   * @return true when the velocity is below {@link #LOW_VELOCITY} at both ends
   */
  public boolean isAlmostStagnant() {
    return Math.max(inlet.velocity(), outlet.velocity()) < LOW_VELOCITY;
  }

  /**
   * Tells whether the velocity is above the erosional velocity.
   *
   * @return true when the limit is exceeded at one of the ends
   */
  public boolean isAboveErosionalVelocity() {
    return governingEnd().utilization() > 1.0;
  }

  /**
   * Explains a velocity outside the normal range.
   *
   * @return warning, or an empty string when the velocity is inside the range
   */
  public String getWarning() {
    if (isAlmostStagnant()) {
      double velocity = Math.max(inlet.velocity(), outlet.velocity());
      return String.format(Locale.ROOT,
          "The velocity in %s is only %.2g m/s, so the fluid needs %,.1f days to pass. Friction is then close to zero, "
              + "and a line with heat loss ends at the seabed temperature. Check the diameter and the rate",
          lineName, velocity, lengthM / velocity / SECONDS_PER_DAY);
    }
    if (isAboveErosionalVelocity()) {
      return String.format(Locale.ROOT,
          "The velocity in %s is %.1f m/s, above the erosional velocity of %.1f m/s (API RP 14E, c = 100). "
              + "Use a larger diameter or a lower rate",
          lineName, governingEnd().velocity(), governingEnd().erosionalVelocity());
    }
    return "";
  }
}

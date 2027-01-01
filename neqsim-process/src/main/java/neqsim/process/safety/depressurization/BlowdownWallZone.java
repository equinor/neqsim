package neqsim.process.safety.depressurization;

import java.util.Arrays;

/**
 * One wall zone of a vessel in blowdown: the metal behind either the vapour or the liquid.
 *
 * <p>
 * The zone is a flat slab with temperature nodes from the inner surface (index 0) to the outer surface. Each node owns
 * the metal around it, so the two surface nodes own half a cell. Heat is conducted between the nodes, exchanged with
 * the vessel contents at the inner surface and supplied by a fire at the outer surface.
 * </p>
 *
 * <p>
 * A time step is solved implicitly (backward Euler, one tridiagonal solve). That is stable for any combination of time
 * step, wall thickness and film coefficient, so a thin wall or a high boiling coefficient needs no sub-steps, and the
 * heat that leaves the metal is exactly the heat handed to the fluid.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class BlowdownWallZone {
  /** Number of nodes. Eleven nodes keep the surface temperature within about 1 % of the analytical slab solution. */
  private static final int NODES = 11;

  /** Wall temperature profile from the inner to the outer surface, in K. */
  private final double[] temperature = new double[NODES];
  /** Conductance between two neighbouring nodes in W/(m²·K). */
  private final double nodeConductance;
  /** Heat capacity of a full cell in J/(m²·K). */
  private final double cellHeatCapacity;
  /** Area of this wall zone in m². */
  private double area;

  /**
   * Creates a zone with a uniform temperature.
   *
   * @param thickness wall thickness in m
   * @param conductivity metal thermal conductivity in W/(m·K)
   * @param heatCapacityPerArea metal heat capacity per wall area in J/(m²·K)
   * @param area initial zone area in m²
   * @param initialTemperature initial temperature in K
   */
  BlowdownWallZone(double thickness, double conductivity, double heatCapacityPerArea, double area,
      double initialTemperature) {
    nodeConductance = conductivity * (NODES - 1) / thickness;
    cellHeatCapacity = heatCapacityPerArea / (NODES - 1);
    this.area = area;
    Arrays.fill(temperature, initialTemperature);
  }

  /**
   * Moves the level between two zones and lets the metal that changes zone take its temperature with it.
   *
   * <p>
   * When the liquid level falls, a strip of wetted metal becomes dry. The dry zone then holds a mixture of its own
   * metal and the strip, so its temperature profile becomes the area-weighted average of the two. The total heat
   * content of the two zones does not change.
   * </p>
   *
   * @param dry zone behind the vapour
   * @param wetted zone behind the liquid
   * @param wettedArea new wetted area in m², from 0 to the total area of the two zones
   */
  static void moveLevel(BlowdownWallZone dry, BlowdownWallZone wetted, double wettedArea) {
    double totalArea = dry.area + wetted.area;
    BlowdownWallZone donor = wettedArea < wetted.area ? wetted : dry;
    BlowdownWallZone receiver = donor == wetted ? dry : wetted;
    double movedArea = Math.abs(wettedArea - wetted.area);
    double receiverArea = receiver.area + movedArea;
    if (movedArea > 0.0 && receiverArea > 0.0) {
      double donorShare = movedArea / receiverArea;
      for (int i = 0; i < NODES; i++) {
        receiver.temperature[i] += donorShare * (donor.temperature[i] - receiver.temperature[i]);
      }
    }
    wetted.area = wettedArea;
    dry.area = totalArea - wettedArea;
  }

  /**
   * Advances the zone one time step.
   *
   * @param timeStep time step in s
   * @param fluidTemperature temperature of the fluid at the inner surface in K
   * @param filmCoefficient inner film coefficient in W/(m²·K); 0 for no heat exchange
   * @param outerFlux heat flux into the outer surface in W/m²; 0 for an adiabatic outside
   * @return heat flow from the metal to the fluid in W, negative when the fluid heats the metal
   */
  double advance(double timeStep, double fluidTemperature, double filmCoefficient, double outerFlux) {
    double storage = cellHeatCapacity / timeStep;
    int last = NODES - 1;
    // Thomas algorithm. Row i: -G T[i-1] + (capacity + conductances) T[i] - G T[i+1] = known heat.
    double[] upper = new double[NODES];
    double[] known = new double[NODES];
    double diagonal = 0.5 * storage + nodeConductance + filmCoefficient;
    upper[0] = -nodeConductance / diagonal;
    known[0] = (0.5 * storage * temperature[0] + filmCoefficient * fluidTemperature) / diagonal;
    for (int i = 1; i < NODES; i++) {
      boolean outerSurface = i == last;
      double nodeStorage = outerSurface ? 0.5 * storage : storage;
      double conductances = outerSurface ? nodeConductance : 2.0 * nodeConductance;
      double heat = nodeStorage * temperature[i] + (outerSurface ? outerFlux : 0.0);
      diagonal = nodeStorage + conductances + nodeConductance * upper[i - 1];
      upper[i] = -nodeConductance / diagonal;
      known[i] = (heat + nodeConductance * known[i - 1]) / diagonal;
    }
    temperature[last] = known[last];
    for (int i = last - 1; i >= 0; i--) {
      temperature[i] = known[i] - upper[i] * temperature[i + 1];
    }
    return filmCoefficient * (temperature[0] - fluidTemperature) * area;
  }

  /**
   * Limits all node temperatures to a range.
   *
   * @param lowest lowest allowed temperature in K
   * @param highest highest allowed temperature in K
   */
  void limitTemperature(double lowest, double highest) {
    for (int i = 0; i < NODES; i++) {
      temperature[i] = Math.max(lowest, Math.min(temperature[i], highest));
    }
  }

  /**
   * Gets the zone area.
   *
   * @return area in m²
   */
  double getArea() {
    return area;
  }

  /**
   * Gets the temperature of the surface that touches the vessel contents.
   *
   * @return inner surface temperature in K
   */
  double getInnerTemperature() {
    return temperature[0];
  }

  /**
   * Gets the temperature of the surface that faces the surroundings.
   *
   * @return outer surface temperature in K
   */
  double getOuterTemperature() {
    return temperature[NODES - 1];
  }

  /**
   * Gets the mean metal temperature through the thickness.
   *
   * @return mean temperature in K; the surface nodes count half because they own half a cell
   */
  double getMeanTemperature() {
    double sum = -0.5 * (temperature[0] + temperature[NODES - 1]);
    for (double nodeTemperature : temperature) {
      sum += nodeTemperature;
    }
    return sum / (NODES - 1);
  }
}

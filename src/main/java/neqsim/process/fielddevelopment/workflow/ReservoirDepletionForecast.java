package neqsim.process.fielddevelopment.workflow;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.equipment.reservoir.SimpleReservoir;
import neqsim.process.equipment.reservoir.WellSystem;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.fielddevelopment.concept.OilEquivalent;

/**
 * Produces a tank reservoir year by year, so that the well rates follow the falling reservoir pressure.
 *
 * <p>
 * The years are split into time steps. Each step does the following:
 * </p>
 * <ol>
 * <li>Every well gets the present reservoir pressure, and its flow rate is solved from inflow and tubing.</li>
 * <li>The rates are set on the producers of the tank.</li>
 * <li>The tank takes out the produced amount and finds its new pressure.</li>
 * </ol>
 *
 * <p>
 * The rate is constant within a step. To keep that error small, a step is at most three months, and takes out at most 2
 * % of the fluid in the tank. The tank counts the gas and oil at standard conditions. All calculations use a copy, so
 * the reservoir and the wells that the user made are not changed.
 * </p>
 *
 * <p>
 * The rate of a well falls slowly towards zero when the reservoir is nearly empty. Such years cost more than they give,
 * so the forecast ends before the first year with less than 1 % of the production in the best year.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 * @see FieldDevelopmentWorkflow
 */
final class ReservoirDepletionForecast {
  private static final double SECONDS_PER_YEAR = 365.25 * 24.0 * 3600.0;

  /** Longest time step in seconds. */
  private static final double LONGEST_STEP = SECONDS_PER_YEAR / 4.0;

  /** Largest part of the fluid in the tank that one step can take out. */
  private static final double LARGEST_STEP_WITHDRAWAL = 0.02;

  /** Production stops when a year gives less than this part of the best year. */
  private static final double SMALLEST_YEAR = 0.01;

  /** Rate of a well that can not flow, in kg/hr. A stream needs some fluid to be calculated. */
  private static final double CLOSED_WELL_RATE = 1.0e-3;

  private final SimpleReservoir tank;
  private final List<WellSystem> wells = new ArrayList<WellSystem>();

  /** The producer in the tank for each well, in the same order as the wells. */
  private final List<StreamInterface> producers = new ArrayList<StreamInterface>();

  private final Map<Integer, Double> gasProfile = new LinkedHashMap<Integer, Double>();
  private final Map<Integer, Double> oilProfile = new LinkedHashMap<Integer, Double>();
  private final List<String> notes = new ArrayList<String>();

  /**
   * Prepares a forecast on a copy of the reservoir and the wells.
   *
   * @param reservoir initialized tank reservoir
   * @param wells wells that produce from the reservoir. When the list is empty, the producers of the reservoir keep the
   * rates that they have
   * @param oilField true to let wells without a producer in the reservoir take from the oil phase
   * @throws IllegalArgumentException if a well has several layers, because one tank has only one pressure
   */
  ReservoirDepletionForecast(SimpleReservoir reservoir, List<WellSystem> wells, boolean oilField) {
    for (WellSystem well : wells) {
      if (well.getLayerFlowRates("Sm3/day").length > 0) {
        throw new IllegalArgumentException("Well " + well.getName()
            + " has several layers with their own pressure. It can not be depleted with one SimpleReservoir.");
      }
    }
    // Copied together, so that a well fed by a producer of the reservoir is still connected to it in the copy
    Object[] copies = (Object[]) copy(new Object[] {reservoir, wells.toArray(new WellSystem[0])});
    this.tank = (SimpleReservoir) copies[0];
    this.wells.addAll(Arrays.asList((WellSystem[]) copies[1]));
    connectWells(oilField);
  }

  /**
   * Finds or makes the producer in the tank for each well.
   *
   * @param oilField true to prefer the oil phase for new producers
   */
  private void connectWells(boolean oilField) {
    List<StreamInterface> existingProducers = tank.getOutletStreams();
    int connected = 0;
    for (WellSystem well : wells) {
      StreamInterface producer = null;
      for (StreamInterface existing : existingProducers) {
        if (existing == well.getInletStream()) {
          producer = existing;
          connected++;
        }
      }
      if (producer == null) {
        boolean takeOil = tank.getReservoirFluid().hasPhaseType("oil")
            && (oilField || !tank.getReservoirFluid().hasPhaseType("gas"));
        String name = "workflow " + well.getName();
        producer = takeOil ? tank.addOilProducer(name) : tank.addGasProducer(name);
      }
      producers.add(producer);
    }
    int withoutWell = existingProducers.size() - connected;
    if (withoutWell > 0) {
      notes.add(withoutWell + " producer(s) of the reservoir have no WellSystem. They keep the rate they were given"
          + " until the reservoir reaches its low pressure limit, and their production is included.");
    }
  }

  /**
   * Produces the reservoir.
   *
   * @param firstYear first production year
   * @param numberOfYears largest number of years
   */
  void run(int firstYear, int numberOfYears) {
    tank.run();
    double bestYear = 0.0;
    for (int year = firstYear; year < firstYear + numberOfYears; year++) {
      double gasBefore = tank.getGasProductionTotal("Sm3");
      double oilBefore = tank.getOilProductionTotal("Sm3");
      String reasonToStop = produceOneYear();
      double gas = tank.getGasProductionTotal("Sm3") - gasBefore;
      double oil = tank.getOilProductionTotal("Sm3") - oilBefore;
      double boe = OilEquivalent.oilSm3ToBarrels(oil) + OilEquivalent.gasSm3ToBoe(gas);
      if (boe < SMALLEST_YEAR * bestYear) {
        notes.add(
            "Production stops at the end of " + (year - 1) + ": the next year gives less than 1 % of the best year.");
        return;
      }
      bestYear = Math.max(bestYear, boe);
      if (gas > 0.0) {
        gasProfile.put(year, gas);
      }
      if (oil > 0.0) {
        oilProfile.put(year, OilEquivalent.oilSm3ToBarrels(oil));
      }
      if (reasonToStop != null) {
        notes.add("Production stops in " + year + ": " + reasonToStop);
        return;
      }
    }
  }

  /**
   * Produces the reservoir for one year.
   *
   * @return why production stopped for good, or null when it can continue
   */
  private String produceOneYear() {
    double secondsLeft = SECONDS_PER_YEAR;
    while (secondsLeft > 0.0) {
      if (!setWellRates()) {
        return String.format("no well can flow at a reservoir pressure of %.0f bara.",
            tank.getReservoirFluid().getPressure("bara"));
      }
      double step = Math.min(secondsLeft, longestStepAtPresentRate());
      tank.runTransient(step);
      if (tank.isLowPressureLimitReached()) {
        return String.format("the reservoir is below its low pressure limit of %.0f bara.",
            tank.getLowPressureLimit("bara"));
      }
      secondsLeft -= step;
    }
    return null;
  }

  /**
   * Solves all wells at the present reservoir pressure and sets the rates in the tank.
   *
   * @return true if at least one well flows, or if there are no wells to solve
   */
  private boolean setWellRates() {
    boolean flows = wells.isEmpty();
    double reservoirPressure = tank.getReservoirFluid().getPressure("bara");
    for (int i = 0; i < wells.size(); i++) {
      WellSystem well = wells.get(i);
      well.setReservoirPressure(reservoirPressure, "bara");
      well.run();
      double rate = well.getOperatingFlowRate("kg/hr");
      if (rate > CLOSED_WELL_RATE) {
        flows = true;
        if (!well.isOperatingPointConverged()) {
          addNoteOnce("Well " + well.getName()
              + " has no exact solution for its flow rate at some pressures. The production is uncertain.");
        }
      } else {
        rate = CLOSED_WELL_RATE;
      }
      producers.get(i).setFlowRate(rate, "kg/hr");
      producers.get(i).run();
    }
    return flows;
  }

  /**
   * Finds the longest step that does not take too much out of the tank.
   *
   * @return time step in seconds
   */
  private double longestStepAtPresentRate() {
    double molesPerSecond = 0.0;
    for (StreamInterface producer : tank.getOutletStreams()) {
      molesPerSecond += producer.getFluid().getTotalNumberOfMoles();
    }
    double molesInTank = tank.getReservoirFluid().getTotalNumberOfMoles();
    return Math.min(LONGEST_STEP, LARGEST_STEP_WITHDRAWAL * molesInTank / molesPerSecond);
  }

  /**
   * Adds a note that is not there already.
   *
   * @param note text of the note
   */
  private void addNoteOnce(String note) {
    if (!notes.contains(note)) {
      notes.add(note);
    }
  }

  /**
   * Makes a deep copy through serialization.
   *
   * @param original serializable object
   * @return copy
   */
  private static Object copy(Object original) {
    try {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
        out.writeObject(original);
      }
      try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
        return in.readObject();
      }
    } catch (IOException | ClassNotFoundException ex) {
      throw new IllegalStateException("Could not copy the reservoir and the wells", ex);
    }
  }

  /**
   * Gets the gas production.
   *
   * @return calendar year and gas in Sm3 per year
   */
  Map<Integer, Double> getGasProfile() {
    return gasProfile;
  }

  /**
   * Gets the oil production.
   *
   * @return calendar year and oil in barrels per year
   */
  Map<Integer, Double> getOilProfile() {
    return oilProfile;
  }

  /**
   * Gets what the user must know about the forecast.
   *
   * @return notes, empty when there is nothing to tell
   */
  List<String> getNotes() {
    return notes;
  }
}

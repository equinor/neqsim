package neqsim.mcp.runners;

import java.util.Arrays;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ESDValve;
import neqsim.process.equipment.valve.BlowdownValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.JsonProcessExporter;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Sampled feed boundary and latching high-pressure trip for a transient process run.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class DynamicBoundaryScenario {
  /** Feed stream whose boundary conditions are scheduled. */
  private StreamInterface feed;
  /** Sample times for the boundary schedule. */
  private double[] times;
  /** Scheduled feed pressures in bara. */
  private double[] pressures;
  /** Scheduled feed mass flows. */
  private double[] flows;
  /** Stream whose pressure is monitored for trip detection. */
  private StreamInterface sensor;
  /** ESD valve controlled by the pressure trip. */
  private ESDValve valve;
  /** Blowdown valve opened after the trip. */
  private BlowdownValve blowdown;
  /** Recorded blowdown-valve opening history. */
  private final JsonArray blowdownOpening = new JsonArray();
  /** Pressure trip setpoint in bara. */
  private double setpoint;
  /** Time when the pressure trip latched, or null if not tripped. */
  private Double tripTime;
  /** Recorded sensor pressure history. */
  private final JsonArray pressureSeries = new JsonArray();
  /** Recorded ESD valve opening history. */
  private final JsonArray openingSeries = new JsonArray();
  /** Recorded scheduled feed pressures. */
  private final JsonArray feedPressures = new JsonArray();
  /** Recorded scheduled feed flows. */
  private final JsonArray feedFlows = new JsonArray();
  /** Recorded actual feed flows. */
  private final JsonArray actualFlows = new JsonArray();
  /** Recorded blowdown flows. */
  private final JsonArray blowdownFlows = new JsonArray();
  /** Largest absolute deviation between scheduled and actual flow. */
  private double largestFlowDeviation;
  /** Time of the preceding sample. */
  private double previousTime;
  /** Accumulated blowdown mass, in kg. */
  private double blowdownMass;
  /** Peak blowdown mass flow, in kg/hr. */
  private double blowdownPeak;
  /** Whether blowdown opened without a nonzero flow. */
  private boolean blowdownWithoutFlow;
  /** Name of the feed valve, when one is configured. */
  private String feedValve;

  /**
   * Resolves scenario references before integrating the first step.
   *
   * @param input dynamic request
   * @param definition process definition containing optional trip configuration
   * @param process initialized flow sheet
   */
  DynamicBoundaryScenario(JsonObject input, JsonObject definition, ProcessSystem process) {
    if (input.has("boundarySchedule")) {
      JsonObject schedule = input.getAsJsonObject("boundarySchedule");
      ProcessEquipmentInterface unit = process.getUnit(schedule.get("stream").getAsString());
      if (!(unit instanceof StreamInterface) || !unit.getInletStreams().isEmpty()) {
        throw new IllegalArgumentException("boundarySchedule.stream must name an independent feed stream");
      }
      feed = (StreamInterface) unit;
      times = numbers(schedule, "time_seconds");
      if (times.length == 0 || times[0] != 0.0) {
        throw new IllegalArgumentException("boundarySchedule.time_seconds must start at zero");
      }
      for (int i = 1; i < times.length; i++) {
        if (times[i] <= times[i - 1]) {
          throw new IllegalArgumentException("boundarySchedule.time_seconds must be strictly increasing");
        }
      }
      pressures = scheduleValues(schedule, "pressure_bara", true);
      flows = scheduleValues(schedule, "massFlow_kg_h", false);
      if (pressures == null && flows == null) {
        throw new IllegalArgumentException("boundarySchedule requires pressure_bara or massFlow_kg_h");
      }
      for (ProcessEquipmentInterface user : process.getUnitOperations()) {
        if (user instanceof ThrottlingValve && ((ThrottlingValve) user).getInletStream() == feed) {
          feedValve = user.getName();
        }
      }
    }
    if (definition.has("highPressureTrip")) {
      JsonObject trip = checkTrip(definition);
      sensor = JsonProcessExporter.indexStreams(process).get(trip.get("stream").getAsString());
      ProcessEquipmentInterface target = process.getUnit(trip.get("esdValve").getAsString());
      setpoint = trip.get("setpoint_bara").getAsDouble();
      if (sensor == null || !(target instanceof ESDValve) || !Double.isFinite(setpoint) || setpoint <= 0) {
        throw new IllegalArgumentException("highPressureTrip requires a stream, positive setpoint_bara and ESDValve");
      }
      valve = (ESDValve) target;
      if (trip.has("blowdownValve")) {
        ProcessEquipmentInterface bdv = process.getUnit(trip.get("blowdownValve").getAsString());
        if (!(bdv instanceof BlowdownValve)) {
          throw new IllegalArgumentException("highPressureTrip.blowdownValve must name a BlowdownValve");
        }
        blowdown = (BlowdownValve) bdv;
      }
    }
  }

  /**
   * Checks the shape of the high-pressure trip.
   *
   * @param definition process definition with a highPressureTrip field
   * @return the trip
   */
  static JsonObject checkTrip(JsonObject definition) {
    String shape = "Give an object, for example "
        + "{\"stream\": \"feed\", \"setpoint_bara\": 63.0, \"esdValve\": \"XV\"}. blowdownValve is optional.";
    JsonObject trip = DynamicInput.object(definition, "highPressureTrip", "highPressureTrip", shape);
    DynamicInput.string(trip, "stream", "highPressureTrip.stream", shape);
    DynamicInput.string(trip, "esdValve", "highPressureTrip.esdValve", shape);
    DynamicInput.number(trip, "setpoint_bara", "highPressureTrip.setpoint_bara", shape);
    if (trip.has("blowdownValve")) {
      DynamicInput.string(trip, "blowdownValve", "highPressureTrip.blowdownValve", shape);
    }
    return trip;
  }

  /**
   * Reads a finite numeric array.
   *
   * @param schedule feed schedule
   * @param key array field
   * @return validated values
   */
  private static double[] numbers(JsonObject schedule, String key) {
    JsonArray array = schedule.getAsJsonArray(key);
    double[] values = new double[array.size()];
    for (int i = 0; i < values.length; i++) {
      values[i] = array.get(i).getAsDouble();
      if (!Double.isFinite(values[i])) {
        throw new IllegalArgumentException("Non-finite boundarySchedule." + key);
      }
    }
    return values;
  }

  /**
   * Checks an optional value series against the schedule time grid.
   *
   * @param schedule schedule object
   * @param key array field
   * @param positive whether zero is excluded
   * @return validated values or null for an unspecified boundary
   */
  private double[] scheduleValues(JsonObject schedule, String key, boolean positive) {
    if (!schedule.has(key)) {
      return null;
    }
    double[] values = numbers(schedule, key);
    if (values.length != times.length) {
      throw new IllegalArgumentException("boundarySchedule." + key + " must match time_seconds");
    }
    for (double value : values) {
      if (value < 0 || (positive && value == 0)) {
        throw new IllegalArgumentException("Invalid boundarySchedule." + key);
      }
    }
    return values;
  }

  /**
   * Interpolates the boundary at a sample time and holds the final value.
   *
   * @param values time-aligned boundary values
   * @param time sample time in seconds
   * @return scheduled value
   */
  private double interpolate(double[] values, double time) {
    int index = Arrays.binarySearch(times, time);
    if (index >= 0) {
      return values[index];
    }
    int upper = -index - 1;
    if (upper == times.length) {
      return values[upper - 1];
    }
    double fraction = (time - times[upper - 1]) / (times[upper] - times[upper - 1]);
    return values[upper - 1] + fraction * (values[upper] - values[upper - 1]);
  }

  /**
   * Applies the next boundary and samples the trip after each accepted interval, including time zero.
   *
   * @param time sample time in seconds
   */
  void sample(double time) {
    if (feed != null) {
      double actual = feed.getFlowRate("kg/hr");
      if (flows != null && actualFlows.size() > 0) {
        double requested = feedFlows.get(feedFlows.size() - 1).getAsDouble();
        double scale = Math.max(requested, 0.01 * Arrays.stream(flows).max().getAsDouble());
        largestFlowDeviation = Math.max(largestFlowDeviation, Math.abs(actual - requested) / Math.max(scale, 1.0e-12));
      }
      if (pressures != null) {
        feed.setPressure(interpolate(pressures, time), "bara");
        feedPressures.add(feed.getPressure("bara"));
      }
      if (flows != null) {
        feed.setFlowRate(interpolate(flows, time), "kg/hr");
        feedFlows.add(feed.getFlowRate("kg/hr"));
      }
      actualFlows.add(actualFlows.size() > 0 ? actual : feed.getFlowRate("kg/hr"));
    }
    if (valve != null) {
      double pressure = sensor.getPressure("bara");
      if (!Double.isFinite(pressure)) {
        throw new IllegalStateException("Non-finite high-pressure trip measurement");
      }
      if (tripTime == null && pressure >= setpoint) {
        tripTime = time;
        valve.trip();
        if (blowdown != null) {
          blowdown.activate();
        }
      }
      if (blowdown != null) {
        double flow = blowdown.getOutletStream().getFlowRate("kg/hr");
        blowdownFlows.add(flow);
        blowdownPeak = Math.max(blowdownPeak, flow);
        blowdownMass += flow * (time - previousTime) / 3600.0;
        blowdownWithoutFlow |= time > previousTime && blowdown.getPercentValveOpening() > 0.0 && flow <= 1.0e-9
            && blowdown.getInletStream().getPressure("bara") > 1.01 * blowdown.getOutletStream().getPressure("bara");
        blowdownOpening.add(blowdown.getPercentValveOpening());
      }
      pressureSeries.add(pressure);
      openingSeries.add(valve.getPercentValveOpening());
    }
    previousTime = time;
  }

  /**
   * Warns when the scheduled feed flow was not used, or when an open blowdown valve had no flow.
   *
   * @param warnings warnings of the run
   */
  void addWarnings(JsonArray warnings) {
    if (largestFlowDeviation > 0.01) {
      warnings.add("boundarySchedule.massFlow_kg_h was not used: the flow of " + feed.getName() + " is decided by "
          + (feedValve == null ? "the equipment after it" : "valve " + feedValve)
          + ", see actualMassFlow_kg_h. Schedule pressure_bara or the valve opening instead, or remove the valve.");
    }
    if (blowdownWithoutFlow) {
      warnings.add("Blowdown valve " + blowdown.getName() + " was open with pressure in front of it, but had no flow. "
          + "Do not use this run for the depressurization or the flare load.");
    }
  }

  /**
   * Records the applied forcing and actual final-element travel alongside the simulation time grid.
   *
   * @param data dynamic result
   */
  void addResults(JsonObject data) {
    if (feed != null) {
      JsonObject boundary = new JsonObject();
      boundary.addProperty("stream", feed.getName());
      if (pressures != null) {
        boundary.add("pressure_bara", feedPressures);
      }
      if (flows != null) {
        boundary.add("massFlow_kg_h", feedFlows);
      }
      boundary.add("actualMassFlow_kg_h", actualFlows);
      data.add("boundarySchedule", boundary);
    }
    if (valve != null) {
      JsonObject trip = new JsonObject();
      trip.addProperty("setpoint_bara", setpoint);
      trip.addProperty("esdValve", valve.getName());
      trip.addProperty("demanded", tripTime != null);
      trip.addProperty("tripTime_seconds", tripTime);
      trip.add("pressure_bara", pressureSeries);
      trip.add("opening_percent", openingSeries);
      if (blowdown != null) {
        trip.addProperty("blowdownValve", blowdown.getName());
        trip.add("blowdownOpening_percent", blowdownOpening);
        trip.add("blowdownFlow_kg_h", blowdownFlows);
        trip.addProperty("blowdownPeakFlow_kg_h", blowdownPeak);
        trip.addProperty("blowdownMass_kg", blowdownMass);
      }
      data.add("highPressureTrip", trip);
    }
  }
}

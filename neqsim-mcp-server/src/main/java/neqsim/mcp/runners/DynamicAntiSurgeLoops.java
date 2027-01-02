package neqsim.mcp.runners;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import neqsim.process.controllerdevice.AntiSurgeController;
import neqsim.process.controllerdevice.ControllerDeviceInterface;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.valve.ControlValve;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.equipment.valve.ValveTravelModel;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Runs the stages of an antiSurgeSystems block as anti-surge loops in a dynamic run.
 *
 * <p>
 * Each stage gets one {@link AntiSurgeController}. In every time step it reads the surge margin of the compressor
 * (actual inlet volume flow divided by the surge flow at the same head, minus one) and gives the recycle valve a target
 * opening. The valve moves towards this target with its stroke time. The margin and the actual opening are recorded for
 * every sample, because a transient cannot be judged without them.
 * </p>
 *
 * <p>
 * A stage without a working loop is kept with the reason, so that a run never looks protected when it is not. The loops
 * are simulation control and not a certified protection function.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class DynamicAntiSurgeLoops {
  /**
   * Margin set point when the stage has no recycleDesign.controlMargin. The same value as in the steady-state check.
   */
  private static final double DEFAULT_CONTROL_MARGIN = 0.10;
  /** Stroke time in seconds of a hot recycle valve without a given value, as in the steady-state check. */
  private static final double DEFAULT_HOT_STROKE = 2.0;
  /** Stroke time in seconds of a cold recycle valve without a given value, as in the steady-state check. */
  private static final double DEFAULT_COLD_STROKE = 6.0;
  /** Opening in percent from which a valve counts as fully open. */
  private static final double FULLY_OPEN = 99.9;
  /** Opening in percent from which a valve counts as open. Rounding can leave a closed valve at 1e-14. */
  private static final double OPEN = 0.1;
  /** Recycle flow in kg/h below which an open valve has no flow. */
  private static final double NO_FLOW = 1.0e-9;
  /** Smallest valve travel in percent opening that counts as a swing. */
  private static final double SWING = 10.0;
  /** Number of swings that a loop may use for one disturbance before the valve is reported as hunting. */
  private static final int ACCEPTED_SWINGS = 6;

  /** Process system whose compressor recycle loops are monitored. */
  private final ProcessSystem process;
  /** Compressor names controlled by a separate automatic surge-margin loop. */
  private final Set<String> controlledElsewhere;
  /** Monitored recycle loops keyed by compressor name. */
  private final Map<String, Loop> loops = new LinkedHashMap<>();
  /** Compressors that could not be protected, keyed by compressor name. */
  private final Map<String, String> unprotected = new LinkedHashMap<>();
  /** Diagnostic notes collected while connecting the loops. */
  private final List<String> notes = new ArrayList<>();

  /**
   * Connects a controller to every stage that was bound in the steady-state solve.
   *
   * @param process solved process, with the controllers of controlPhilosophy already connected
   * @param definition process definition with the antiSurgeSystems block
   * @param binding binding report of the steady-state solve, or null
   * @param controlledElsewhere compressors with an automatic surgeMargin loop in controlPhilosophy, which is kept
   */
  DynamicAntiSurgeLoops(ProcessSystem process, JsonObject definition, JsonObject binding,
      Set<String> controlledElsewhere) {
    this.process = process;
    this.controlledElsewhere = controlledElsewhere;
    if (binding == null || !definition.has("antiSurgeSystems")) {
      return;
    }
    // The solve reports the systems and the stages in the order in which they were given.
    JsonArray systems = definition.getAsJsonArray("antiSurgeSystems");
    JsonArray reports = binding.getAsJsonArray("systems");
    for (int i = 0; i < systems.size(); i++) {
      JsonObject report = reports.get(i).getAsJsonObject();
      if (!report.has("stages")) {
        continue;
      }
      JsonArray stageReports = report.getAsJsonArray("stages");
      for (int j = 0; j < stageReports.size(); j++) {
        // A failed stage has its own error in the binding report.
        JsonObject boundStage = stageReports.get(j).getAsJsonObject();
        if ("bound".equals(boundStage.get("status").getAsString())) {
          connect(systems.get(i).getAsJsonObject().getAsJsonArray("stages").get(j).getAsJsonObject(), boundStage);
        }
      }
    }
  }

  /**
   * Connects the controller of one stage, or keeps the reason why it has none.
   *
   * @param stage stage definition that passed the steady-state check
   * @param boundStage normalized equipment names from the steady-state binding report
   */
  private void connect(JsonObject stage, JsonObject boundStage) {
    String name = boundStage.get("compressor").getAsString();
    if (controlledElsewhere.contains(name)) {
      return;
    }
    if (loops.containsKey(name)) {
      notes.add(name + ": only the first of its stages in antiSurgeSystems controls a valve in a dynamic run");
      return;
    }
    // The cold valve does the normal control. A hot valve is used when it is the only complete recycle path.
    boolean cold = boundStage.has("coldRecycleValve") && boundStage.has("coldRecycle");
    String valveName = boundStage.get(cold ? "coldRecycleValve" : "hotRecycleValve").getAsString();
    ThrottlingValve valve = (ThrottlingValve) process.getUnit(valveName);
    double setPoint = nested(stage, "recycleDesign", "controlMargin", DEFAULT_CONTROL_MARGIN);
    String reason = obstacle(valve, setPoint);
    if (reason != null) {
      unprotected.put(name, reason);
      return;
    }
    if (valve.getTravelModel() == ValveTravelModel.NONE) {
      double stroke = nested(stage, "valveStrokeTimes", cold ? "cold" : "hot",
          cold ? DEFAULT_COLD_STROKE : DEFAULT_HOT_STROKE);
      valve.setTravelModel(ValveTravelModel.LINEAR_RATE_LIMIT);
      valve.setTravelTime(stroke);
    }
    Compressor compressor = (Compressor) process.getUnit(name);
    AntiSurgeController controller = new AntiSurgeController("ASC-" + name, compressor, valve);
    controller.setSurgeMarginSetPoint(setPoint);
    valve.setController(controller);
    loops.put(name, new Loop(compressor, valve, controller));
    if (cold && boundStage.has("hotRecycleValve")
        && process.getUnit(boundStage.get("hotRecycleValve").getAsString()) != valve) {
      notes.add(name + ": the cold recycle valve " + valveName + " controls the surge margin. The hot recycle valve "
          + boundStage.get("hotRecycleValve").getAsString() + " keeps its opening.");
    }
    if (stage.has("speedControl") && stage.get("speedControl").isJsonObject()) {
      notes.add(name + ": speedControl of antiSurgeSystems does not act in a dynamic run. Add a controlPhilosophy loop "
          + "with the compressor as actuator.");
    }
  }

  /**
   * Finds what stops a valve from controlling the recycle flow.
   *
   * @param valve recycle valve
   * @param setPoint surge margin set point
   * @return reason, or null when the loop can work
   */
  private String obstacle(ThrottlingValve valve, double setPoint) {
    if (!(setPoint > 0.0) || Double.isInfinite(setPoint)) {
      return "recycleDesign.controlMargin must be a positive number";
    }
    if (valve.getClass() != ThrottlingValve.class && !(valve instanceof ControlValve)) {
      return valve.getName() + " is a " + valve.getClass().getSimpleName() + " and not a control valve";
    }
    if (valve.getController() != null) {
      return valve.getName() + " already has another controller";
    }
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof Splitter
          && ((Splitter) unit).getTransientSplitMode() == Splitter.TransientSplitMode.PRESCRIBED_SPLIT) {
        Splitter splitter = (Splitter) unit;
        for (int i = 0; i < splitter.getSplitNumber(); i++) {
          if (splitter.getSplitStream(i) == valve.getInletStream()) {
            return splitter.getName() + " prescribes the split, so " + valve.getName() + " cannot set the recycle flow";
          }
        }
      }
    }
    return null;
  }

  /**
   * Reads an optional number from an optional group of a stage.
   *
   * @param stage stage definition
   * @param group name of the group
   * @param key name of the number
   * @param fallback value when the group is missing
   * @return the number
   */
  private static double nested(JsonObject stage, String group, String key, double fallback) {
    return stage.has(group) && stage.get(group).isJsonObject() ? stage.getAsJsonObject(group).get(key).getAsDouble()
        : fallback;
  }

  /**
   * Records the margin and the valve of every loop.
   *
   * @param time simulated time in seconds
   */
  void record(double time) {
    loops.values().forEach(loop -> loop.record(time));
  }

  /**
   * Names the compressors that have surge control in this run.
   *
   * @return compressors with a loop from antiSurgeSystems or from controlPhilosophy
   */
  Set<String> controlled() {
    Set<String> names = new LinkedHashSet<>(controlledElsewhere);
    names.addAll(loops.keySet());
    return names;
  }

  /**
   * Tells whether the block itself controls at least one compressor.
   *
   * @return true with one or more loops
   */
  boolean hasLoops() {
    return !loops.isEmpty();
  }

  /**
   * Gives the reason why a compressor has no loop.
   *
   * @param compressor compressor name
   * @return reason, or null when it is not known here
   */
  String reason(String compressor) {
    return unprotected.get(compressor);
  }

  /**
   * Gives the recorded loops, and warns where the control was not good enough.
   *
   * @param warnings receives the findings
   * @return one entry for each loop
   */
  JsonArray results(JsonArray warnings) {
    notes.forEach(warnings::add);
    JsonArray results = new JsonArray();
    loops.values().forEach(loop -> results.add(loop.result(warnings)));
    return results;
  }

  /** One compressor with its recycle valve and the recorded samples. */
  private static final class Loop {
    /** Compressor protected by the loop. */
    private final Compressor compressor;
    /** Recycle valve actuated by the loop. */
    private final ThrottlingValve valve;
    /** Controller connected to the compressor and recycle valve. */
    private final AntiSurgeController controller;
    /** Recorded surge margins, in sample order. */
    private final JsonArray margins = new JsonArray();
    /** Recorded recycle-valve openings, in sample order. */
    private final JsonArray openings = new JsonArray();
    /** Recorded recycle flows, in sample order. */
    private final JsonArray flows = new JsonArray();
    /** Lowest observed surge margin. */
    private double minimum = Double.POSITIVE_INFINITY;
    /** Time of the lowest observed surge margin. */
    private double minimumTime;
    /** Time when the controller became unavailable, or NaN when it remained available. */
    private double unavailableTime = Double.NaN;
    /** Time when the valve was open without recycle flow, or NaN when not observed. */
    private double noFlowTime = Double.NaN;
    /** Time when the valve entered manual control, or NaN when not observed. */
    private double manualTime = Double.NaN;
    /** Last valve-opening turning point used to detect hunting. */
    private double turningPoint = Double.NaN;
    /** Direction of the latest valve movement. */
    private int direction;
    /** Number of detected valve-opening swings. */
    private int swings;

    /**
     * Keeps the live equipment of one loop.
     *
     * @param compressor protected compressor
     * @param valve recycle valve
     * @param controller connected controller
     */
    private Loop(Compressor compressor, ThrottlingValve valve, AntiSurgeController controller) {
      this.compressor = compressor;
      this.valve = valve;
      this.controller = controller;
    }

    /**
     * Records one sample. The margin is null when the compressor map gives no value.
     *
     * @param time simulated time in seconds
     */
    private void record(double time) {
      double margin = compressor.getDistanceToSurge();
      if (Double.isFinite(margin)) {
        margins.add(margin);
        if (margin < minimum) {
          minimum = margin;
          minimumTime = time;
        }
      } else {
        margins.add(JsonNull.INSTANCE);
        unavailableTime = Double.isNaN(unavailableTime) ? time : unavailableTime;
      }
      if (Double.isNaN(manualTime) && controller.getMode() == ControllerDeviceInterface.ControllerMode.MANUAL) {
        manualTime = time;
      }
      double opening = valve.getPercentValveOpening();
      double flow = valve.getOutletStream().getFlowRate("kg/hr");
      openings.add(opening);
      countSwing(opening);
      flows.add(flow);
      if (opening > OPEN && !(flow > NO_FLOW) && Double.isNaN(noFlowTime)) {
        noFlowTime = time;
      }
    }

    /**
     * Counts how often the valve turns after a travel of at least {@link #SWING}.
     *
     * <p>
     * The turning point follows the valve while it moves on in the same direction. A travel back of at least the limit
     * is a new swing. Small corrections near the set point are therefore not counted.
     * </p>
     *
     * @param opening actual opening in percent
     */
    private void countSwing(double opening) {
      if (Double.isNaN(turningPoint)) {
        turningPoint = opening;
        return;
      }
      double travel = opening - turningPoint;
      if (direction != 0 && travel * direction >= 0.0) {
        turningPoint = opening;
      } else if (Math.abs(travel) >= SWING) {
        direction = travel > 0.0 ? 1 : -1;
        swings++;
        turningPoint = opening;
      }
    }

    /**
     * Writes the settings, the samples and the findings.
     *
     * @param warnings receives the findings
     * @return result of this loop
     */
    private JsonObject result(JsonArray warnings) {
      String name = compressor.getName();
      JsonObject result = new JsonObject();
      result.addProperty("compressor", name);
      result.addProperty("recycleValve", valve.getName());
      result.addProperty("surgeMarginSetPoint", controller.getSurgeMarginSetPoint());
      result.addProperty("proportionalGain_percentPerMargin", controller.getProportionalGain());
      result.addProperty("integralTime_seconds", controller.getIntegralTime());
      result.addProperty("valveCv", valve.getCv());
      if (Double.isFinite(minimum)) {
        result.addProperty("minimumSurgeMargin", minimum);
        result.addProperty("minimumSurgeMarginTime_seconds", minimumTime);
      }
      result.add("surgeMargin", margins);
      result.add("recycleValveOpening_percent", openings);
      result.add("recycleFlow_kg_h", flows);
      if (minimum <= 0.0) {
        warnings.add(String.format(Locale.ROOT,
            "%s was at or below the surge line: the lowest surge margin was %.3f at %s s. The compressor map does not "
                + "describe the flow in surge.",
            name, minimum, minimumTime));
      }
      if (!Double.isNaN(manualTime)) {
        warnings.add(name + ": an event or a trip set " + valve.getName() + " by hand at " + manualTime
            + " s, so there is no surge control after that");
      }
      if (!Double.isNaN(unavailableTime)) {
        warnings.add(name + ": no surge margin from the compressor map at " + unavailableTime + " s");
      }
      if (!Double.isNaN(noFlowTime)) {
        warnings.add(name + ": " + valve.getName() + " was open without recycle flow at " + noFlowTime
            + " s. Check the split, the Cv and the pressure drop over the valve.");
      }
      if (swings > ACCEPTED_SWINGS) {
        warnings.add(name + ": " + valve.getName() + " is hunting. It opened and closed by " + (int) SWING
            + " % or more " + swings + " times, so the surge margin is not a result of stable control. Use a shorter "
            + "timeStep_seconds, for example a quarter of this step.");
      }
      warnWhenTooSmall(warnings);
      return result;
    }

    /**
     * Warns when the run ends with an open valve that does not reach the set point.
     *
     * @param warnings receives the finding
     */
    private void warnWhenTooSmall(JsonArray warnings) {
      JsonElement last = margins.get(margins.size() - 1);
      if (!last.isJsonNull() && last.getAsDouble() < controller.getSurgeMarginSetPoint()
          && valve.getPercentValveOpening() >= FULLY_OPEN) {
        warnings.add(String.format(Locale.ROOT,
            "%s: %s is fully open at the end, and the surge margin %.3f is still below the set point %.3f. Check the Cv "
                + "of the valve, and that the model has a gas volume on the discharge side.",
            compressor.getName(), valve.getName(), last.getAsDouble(), controller.getSurgeMarginSetPoint()));
      }
    }
  }
}

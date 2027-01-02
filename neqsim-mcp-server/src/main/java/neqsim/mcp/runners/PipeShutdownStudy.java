package neqsim.mcp.runners;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;

/**
 * Sample a coupled two-fluid shut-in and restart without resetting the pipe inventory.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
final class PipeShutdownStudy {
  /**
   * A restart pressure this much above the pressure in the shut-in pipe gives a warning. Smaller differences are
   * normal, because the pressure falls a little when the fluid cools.
   */
  private static final double BACKFLOW_PRESSURE_RATIO = 1.01;

  /** Utility class. */
  private PipeShutdownStudy() {
  }

  /**
   * Read a required number.
   *
   * @param input request
   * @param key field
   * @param minimum exclusive lower bound
   * @return finite input
   */
  private static double read(JsonObject input, String key, double minimum) {
    double value = input.has(key) ? input.get(key).getAsDouble() : Double.NaN;
    if (!Double.isFinite(value) || value <= minimum) {
      throw new IllegalArgumentException("Missing or invalid " + key);
    }
    return value;
  }

  /**
   * Run a finite study with a specified wet feed, including any inhibitor in the mole composition.
   *
   * @param input JSON study, checked by {@link ShutInRestartInput}
   * @param fluid configured feed
   * @param warnings list to extend when the restart fills the pipe from the outlet
   * @return time-stamped profiles and first sampled crossings
   */
  static JsonObject run(JsonObject input, SystemInterface fluid, List<String> warnings) {
    int sections = input.get("sections").getAsInt();
    double sample = read(input, "sample_s", 0);
    double shut = read(input, "shutIn_s", 0);
    double restart = read(input, "restart_s", 0);
    double restartPressure = read(input, "restartPressure_bara", 0);
    double restartFlow = read(input, "restart_kg_s", 0);
    double wax = read(input, "wax_C", -273.15);
    Double hydrate = input.has("hydrate_C") ? read(input, "hydrate_C", -273.15) : null;
    if (shut + restart > 86400 || !Double.isFinite(shut + restart)) {
      throw new IllegalArgumentException("Limit total study duration to 86400 seconds");
    }
    double snapshots = 1 + Math.ceil(shut / sample) + Math.ceil(restart / sample);
    if (sections < 3 || sections > 100 || snapshots * sections > (hydrate == null ? 200 : 2000)) {
      throw new IllegalArgumentException(
          "Use 3-100 sections, at most 2000 section samples or 200 with local hydrate flashes");
    }
    fluid.setTemperature(read(input, "temperature_C", -273.15), "C");
    fluid.setPressure(read(input, "pressure_bara", 0), "bara");
    Stream feed = new Stream("wellhead", fluid);
    feed.setFlowRate(read(input, "flow_kg_s", 0), "kg/sec");
    feed.run();
    TwoFluidPipe pipe = new TwoFluidPipe("tieback", feed);
    pipe.setLength(read(input, "length_m", 0));
    pipe.setDiameter(read(input, "internalDiameter_m", 0));
    pipe.setNumberOfSections(sections);
    pipe.setSurfaceTemperature(read(input, "ambientTemperature_C", -273.15), "C");
    pipe.setHeatTransferCoefficient(read(input, "overallUValue_W_m2K", 0));
    double wallThickness = input.has("wallThickness_m") ? read(input, "wallThickness_m", 0) : pipe.getWallThickness();
    double wallDensity = input.has("wallDensity_kg_m3") ? read(input, "wallDensity_kg_m3", 0) : 7850.0;
    double wallHeatCapacity = input.has("wallHeatCapacity_J_kgK") ? read(input, "wallHeatCapacity_J_kgK", 0) : 500.0;
    pipe.setWallProperties(wallThickness, wallDensity, wallHeatCapacity);
    pipe.run();
    if (!pipe.isSteadyStateConverged() || pipe.isSteadyStatePressureFloorLimited()) {
      throw new IllegalStateException("Initial pipe did not converge without a pressure floor");
    }
    JsonObject data = new JsonObject();
    data.addProperty("basis",
        "Coupled TwoFluidPipe transient. First sampled crossings, fixed wax threshold, no deposition kinetics.");
    data.addProperty("hydrateBasis",
        hydrate == null ? "Feed composition at local pressure" : "Specified constant threshold");
    data.add("inputs", input.deepCopy());
    JsonObject wall = new JsonObject();
    wall.addProperty("wallThickness_m", wallThickness);
    wall.addProperty("wallDensity_kg_m3", wallDensity);
    wall.addProperty("wallHeatCapacity_J_kgK", wallHeatCapacity);
    wall.addProperty("thicknessSource", input.has("wallThickness_m") ? "input" : "default");
    data.add("pipeWall", wall);
    JsonArray rows = new JsonArray();
    data.add("history", rows);
    JsonArray crossings = new JsonArray();
    for (int i = 0; i < sections; i++) {
      JsonObject section = new JsonObject();
      section.addProperty("sectionIndex", i);
      crossings.add(section);
    }
    data.add("sectionCrossings", crossings);
    capture(pipe, data, "flowing", 0, hydrate, wax);
    pipe.setEnableCoupledPressureMomentum(true);
    pipe.closeInlet();
    if (input.has("depressurizeTo_bara")) {
      double target = read(input, "depressurizeTo_bara", 0);
      if (target >= pipe.getOutletStream().getPressure("bara")) {
        throw new IllegalArgumentException("Depressurization target must be below initial delivery pressure");
      }
      pipe.openOutlet(target, "bara");
    } else {
      pipe.closeOutlet();
    }
    for (int stage = 0; stage < 2; stage++) {
      if (stage == 1) {
        addBackflowWarning(pipe, restartPressure, warnings);
        pipe.openOutlet(restartPressure, "bara");
        pipe.setInletMassFlow(restartFlow);
        pipe.setInletBoundaryCondition(TwoFluidPipe.BoundaryCondition.CONSTANT_FLOW);
      }
      double duration = stage == 0 ? shut : restart;
      int count = (int) Math.ceil(duration / sample);
      double previous = 0;
      for (int step = 1; step <= count; step++) {
        double time = Math.min(duration, step * sample);
        if (time <= previous) {
          break;
        }
        pipe.runTransient(time - previous, UUID.randomUUID());
        double expected = stage == 0 ? time : shut + time;
        if (Math.abs(pipe.getSimulationTime() - expected) > 1e-7 * Math.max(1, expected)
            || !Double.isFinite(pipe.getSimulationTime()) || !pipe.isCoupledPressureMomentumConverged()) {
          throw new IllegalStateException("Pressure correction failed at stage " + stage + " sample " + step);
        }
        capture(pipe, data, stage == 0 ? "shutIn" : "restart", stage == 0 ? time : shut + time, hydrate, wax);
        previous = time;
      }
    }
    return data;
  }

  /**
   * Warn when the restart pressure is above the pressure in the shut-in pipe. The outlet is an open boundary without a
   * check valve, so the pipe is then filled from downstream until it has the restart pressure.
   *
   * @param pipe pipe at the end of the shut-in
   * @param restartPressure outlet pressure in the restart, in bara
   * @param warnings list to extend
   */
  private static void addBackflowWarning(TwoFluidPipe pipe, double restartPressure, List<String> warnings) {
    double[] pressure = pipe.getPressureProfile();
    double outletPressure = pressure[pressure.length - 1] / 1e5;
    if (restartPressure > BACKFLOW_PRESSURE_RATIO * outletPressure) {
      warnings.add(String.format(Locale.ROOT,
          "restartPressure_bara is %.2f bara, but the shut-in pipe has %.2f bara at the outlet. Fluid flows back into "
              + "the pipe from downstream until the pressures are equal, because the model has no check valve. Use a "
              + "restart pressure at or below the pipe pressure if the outlet valve opens only for forward flow",
          restartPressure, outletPressure));
    }
  }

  /**
   * Store one profile and record the first threshold crossing, including one already present at startup.
   *
   * @param pipe live pipe
   * @param data accumulating result
   * @param stage operating phase
   * @param time elapsed seconds
   * @param hydrate fixed onset in C or null for local equilibrium
   * @param wax wax threshold in C
   */
  private static void capture(TwoFluidPipe pipe, JsonObject data, String stage, double time, Double hydrate,
      double wax) {
    JsonObject row = new JsonObject();
    row.addProperty("time_s", time);
    row.addProperty("stage", stage);
    double[] pressure = pipe.getPressureProfile();
    double[] temperature = pipe.getTemperatureProfile();
    double[] boundary = hydrate == null ? pipe.calculateHydrateProfileC() : null;
    double[] holdup = pipe.getLiquidHoldupProfile();
    JsonArray crossings = data.getAsJsonArray("sectionCrossings");
    if (pressure.length != crossings.size() || temperature.length != pressure.length
        || holdup.length != pressure.length) {
      throw new IllegalStateException("Incomplete shutdown profile at " + time);
    }
    JsonArray cells = new JsonArray();
    for (int i = 0; i < pressure.length; i++) {
      double t = temperature[i] - 273.15;
      if (!(pressure[i] > 0 && temperature[i] > 0) || !Double.isFinite(t + pressure[i])) {
        throw new IllegalStateException("Invalid state at section " + i + " time " + time);
      }
      JsonObject cell = new JsonObject();
      cell.addProperty("pressure_bara", pressure[i] / 1e5);
      cell.addProperty("temperature_C", t);
      if (!(holdup[i] >= 0 && holdup[i] <= 1)) {
        throw new IllegalStateException("Invalid liquid holdup at section " + i + " time " + time);
      }
      cell.addProperty("liquidHoldup", holdup[i]);
      JsonObject section = crossings.get(i).getAsJsonObject();
      double h = hydrate == null ? boundary[i] : hydrate;
      cell.addProperty("hydrateMargin_C", t - h);
      cell.addProperty("waxMargin_C", t - wax);
      for (String key : new String[] {"hydrate", "wax"}) {
        if (cell.get(key + "Margin_C").getAsDouble() > 0 || section.has(key + "Time_s")) {
          continue;
        }
        section.addProperty(key + "Time_s", time);
        section.addProperty(key + "Stage", stage);
        if (!data.has(key + "Crossing")) {
          JsonObject crossing = new JsonObject();
          crossing.addProperty("time_s", time);
          crossing.addProperty("sectionIndex", i);
          data.add(key + "Crossing", crossing);
        }
      }
      cells.add(cell);
    }
    row.add("sections", cells);
    data.getAsJsonArray("history").add(row);
  }
}

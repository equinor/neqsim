package neqsim.mcp.runners;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.pvtsimulation.simulation.ConstantVolumeDepletion;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.util.readwrite.EclipseFluidReadWrite;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

/**
 * Single-bottle Pedersen screening. Only GOR and bubble pressure participate in an optional bounded fit.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class FluidCharacterizationRunner {
  /** Utility class. */
  private FluidCharacterizationRunner() {
  }

  /**
   * Reads a physical input.
   *
   * @param obj data record
   * @param key numeric field
   * @return finite number
   */
  private static double value(JsonObject obj, String key) {
    if (obj == null || !obj.has(key) || !obj.getAsJsonPrimitive(key).isNumber()
        || !Double.isFinite(obj.get(key).getAsDouble()))
      throw new IllegalArgumentException("Missing or invalid " + key);
    return obj.get(key).getAsDouble();
  }

  /**
   * Builds a fresh characterized fluid with a fixed cut count.
   *
   * @param input lab definition
   * @param mass effective plus mass in g/mol
   * @param kij methane to lumped plus interaction
   * @return characterized fluid
   */
  private static SystemInterface build(JsonObject input, double mass, double kij) {
    double t = value(input, "temperatureC") + 273.15;
    int groups = input.get("groups").getAsInt();
    String eos = input.get("eos").getAsString();
    if (!(t > 0 && groups >= 1 && groups <= 40 && groups == value(input, "groups") && mass > 0 && mass <= 605
        && ("PR".equals(eos) || "SRK".equals(eos))))
      throw new IllegalArgumentException("Expected PR or SRK, 1–40 groups, valid temperature and Pedersen mass");
    SystemInterface fluid = "PR".equals(eos) ? new SystemPrEos(t, 200) : new SystemSrkEos(t, 200);
    double total = 0;
    for (java.util.Map.Entry<String, JsonElement> entry : input.getAsJsonObject("componentsMolPct").entrySet()) {
      double amount = value(input.getAsJsonObject("componentsMolPct"), entry.getKey());
      if (amount < 0)
        throw new IllegalArgumentException("Negative mole percentage");
      if (amount > 0)
        fluid.addComponent(entry.getKey(), amount);
      total += amount;
    }
    fluid.getCharacterization().setTBPModel("Pedersen" + eos);
    if (input.has("tbp"))
      for (JsonElement e : input.getAsJsonArray("tbp")) {
        JsonObject cut = e.getAsJsonObject();
        if (value(cut, "molPct") <= 0 || value(cut, "gMol") <= 0 || value(cut, "densityGcm3") <= 0)
          throw new IllegalArgumentException("Invalid TBP cut");
        fluid.addTBPfraction(cut.get("name").getAsString(), value(cut, "molPct"), value(cut, "gMol") / 1000,
            value(cut, "densityGcm3"));
        total += value(cut, "molPct");
      }
    JsonObject plus = input.getAsJsonObject("plus");
    String name = plus.get("name").getAsString().replaceFirst("[+]$", "");
    if (!name.matches("C[0-9]{1,2}") || Integer.parseInt(name.substring(1)) < 6
        || Integer.parseInt(name.substring(1)) + groups > 80 || Math.abs(total + value(plus, "molPct") - 100) > 0.05
        || value(plus, "molPct") <= 0 || value(plus, "densityGcm3") <= 0)
      throw new IllegalArgumentException("Verify plus cut, group count and 100 mol% total");
    int first = fluid.getNumberOfComponents();
    fluid.addPlusFraction(name, value(plus, "molPct"), mass / 1000, value(plus, "densityGcm3"));
    fluid.getCharacterization().setPlusFractionModel("Pedersen");
    fluid.getCharacterization().configureLumping().model("PVTlumpingModel").plusFractionGroups(groups).build();
    fluid.getCharacterization().characterisePlusFraction();
    if (fluid.getNumberOfComponents() != first + groups
        || Math.abs(fluid.getTotalNumberOfMoles() - total - value(plus, "molPct")) > 1e-5)
      throw new IllegalArgumentException("Incomplete Pedersen split");
    fluid.setMixingRule("classic");
    fluid.useVolumeCorrection(true);
    fluid.init(0);
    if (fluid.hasComponent("methane"))
      for (int i = first; i < fluid.getNumberOfComponents(); i++)
        fluid.setBinaryInteractionParameter("methane", fluid.getComponent(i).getComponentName(), kij);
    return fluid;
  }

  /**
   * Evaluates saturated liquid and stock-tank volumes from the same overall feed.
   *
   * @param original oil fluid at reservoir temperature
   * @return single-flash properties
   * @throws Exception when the flash fails
   */
  public static JsonObject singleFlash(SystemInterface original) throws Exception {
    SystemInterface bubble = original.clone();
    new ThermodynamicOperations(bubble).bubblePointPressureFlash(false);
    bubble.initPhysicalProperties();
    SystemInterface stock = original.clone();
    stock.setTemperature(288.15);
    stock.setPressure(1.01325);
    new ThermodynamicOperations(stock).TPflash();
    stock.initPhysicalProperties();
    if (!stock.hasPhaseType("gas") || !stock.hasPhaseType("oil") || stock.getNumberOfPhases() != 2)
      throw new IllegalArgumentException("Expected gas and oil at stock conditions");
    PhaseInterface oil = stock.getPhase("oil");
    PhaseInterface gas = stock.getPhase("gas");
    JsonObject out = new JsonObject();
    out.addProperty("pbBara", bubble.getPressure());
    out.addProperty("gor", gas.getCorrectedVolume() / oil.getCorrectedVolume());
    out.addProperty("bo", bubble.getCorrectedVolume() / oil.getCorrectedVolume());
    out.addProperty("pbDensityKgM3", bubble.getDensity("kg/m3"));
    out.addProperty("stockDensityKgM3", oil.getDensity("kg/m3"));
    out.addProperty("gasGravity", gas.getMolarMass() / 0.028965);
    for (java.util.Map.Entry<String, JsonElement> field : out.entrySet())
      if (!(value(out, field.getKey()) > 0))
        throw new IllegalArgumentException("Invalid flash " + field.getKey());
    for (PhaseInterface phase : new PhaseInterface[] {oil, gas}) {
      JsonObject composition = new JsonObject();
      for (int i = 0; i < phase.getNumberOfComponents(); i++)
        composition.addProperty(phase.getComponent(i).getComponentName(), phase.getComponent(i).getx() * 100);
      out.add(phase == oil ? "oilMolPct" : "gasMolPct", composition);
    }
    return out;
  }

  /**
   * Compares the numeric laboratory measurements to predictions.
   *
   * @param data predicted properties
   * @param lab lab values
   * @return signed percentage errors
   */
  private static JsonObject deviations(JsonObject data, JsonObject lab) {
    JsonObject errors = new JsonObject();
    if (lab != null)
      for (java.util.Map.Entry<String, JsonElement> entry : lab.entrySet()) {
        String key = entry.getKey();
        if (value(lab, key) <= 0)
          throw new IllegalArgumentException("Nonpositive lab value " + key);
        errors.addProperty(key, 100 * (value(data, key) / value(lab, key) - 1));
      }
    return errors;
  }

  /**
   * Characterizes a bottle and optionally solves two bounded residuals with a local finite-difference Jacobian.
   *
   * @param json laboratory data
   * @return results and in-memory E300 file
   * @throws Exception if characterization fails
   */
  public static String run(String json) throws Exception {
    JsonObject in = JsonParser.parseString(json).getAsJsonObject();
    JsonObject lab = in.getAsJsonObject("lab");
    JsonObject fit = in.getAsJsonObject("fit");
    JsonObject plus = in.getAsJsonObject("plus");
    double mass = value(plus, "gMol");
    double kij = in.has("kij") ? value(in, "kij") : 0;
    SystemInterface fluid = build(in, mass, kij);
    JsonObject data;
    com.google.gson.JsonArray warnings = new com.google.gson.JsonArray();
    try {
      data = singleFlash(fluid);
    } catch (IsNaNException ex) {
      if (ex.getCause() != null) {
        throw ex;
      }
      if (fit != null || lab != null || in.has("flashLabMolPct")) {
        throw new IllegalArgumentException("Oil fit and lab comparisons require a resolved bubble point. "
            + "Omit fit, lab and flashLabMolPct for the component split and E300 deck.", ex);
      }
      data = new JsonObject();
      for (String key : new String[] {"pbBara", "gor", "bo", "pbDensityKgM3"}) {
        data.add(key, JsonNull.INSTANCE);
      }
      warnings.add("No bubble point resolved; oil single-flash properties are unavailable.");
      if (fluid.hasComponent("water")) {
        warnings.add("Upper dew refinement is not qualified for water-containing samples.");
      } else {
        ConstantVolumeDepletion depletion = new ConstantVolumeDepletion(fluid.clone());
        depletion.setRefineSaturationConditions(true);
        try {
          depletion.calcSaturationConditions();
          data.addProperty("upperDewBara", depletion.getSaturationPressure());
        } catch (IllegalStateException unavailable) {
          warnings.add("Upper dew point unavailable: " + unavailable.getMessage());
        }
      }
    }
    JsonObject result = new JsonObject();
    result.add("input", in);
    result.add("before", data);
    result.add("beforeErrorPct", deviations(data, lab));
    boolean converged = fit == null;
    if (fit != null) {
      double low = value(fit, "minGmol"), high = value(fit, "maxGmol"), kl = value(fit, "minKij"),
          kh = value(fit, "maxKij");
      if (!(low > 0 && low < high && high <= 605 && kl < kh && mass >= low && mass <= high && kij >= kl && kij <= kh
          && fluid.hasComponent("methane")))
        throw new IllegalArgumentException("Invalid calibration bounds or missing methane");
      for (int i = 0; i <= 10; i++) {
        double g = value(data, "gor"), p = value(data, "pbBara");
        double dg = value(lab, "gor") - g, dp = value(lab, "pbBara") - p;
        if (Math.abs(dg) < 0.01 && Math.abs(dp) < 0.01) {
          converged = true;
          break;
        }
        if (i == 10)
          break;
        double dm = mass < (low + high) / 2 ? Math.min(0.2, high - mass) : -Math.min(0.2, mass - low);
        double dk = kij < (kl + kh) / 2 ? Math.min(0.0005, kh - kij) : -Math.min(0.0005, kij - kl);
        JsonObject m = singleFlash(build(in, mass + dm, kij));
        JsonObject k = singleFlash(build(in, mass, kij + dk));
        double a = (value(m, "gor") - g) / dm, b = (value(k, "gor") - g) / dk;
        double c = (value(m, "pbBara") - p) / dm, d = (value(k, "pbBara") - p) / dk;
        double det = a * d - b * c;
        if (!Double.isFinite(det) || Math.abs(det) < 1e-10)
          break;
        double next = Math.max(low, Math.min(high, mass + (dg * d - dp * b) / det));
        double interaction = Math.max(kl, Math.min(kh, kij + (dp * a - dg * c) / det));
        if (next == mass && interaction == kij)
          break;
        mass = next;
        kij = interaction;
        fluid = build(in, mass, kij);
        data = singleFlash(fluid);
      }
    }
    result.addProperty("status", converged ? "success" : "error");
    if (!converged)
      result.addProperty("error", "Fit did not converge within input bounds");
    result.addProperty("effectiveGmol", mass);
    result.addProperty("methanePlusKij", kij);
    result.add("after", data);
    result.add("afterErrorPct", deviations(data, lab));
    if (data.get("pbBara").isJsonNull()) {
      result.add("qualityGate", ApiEnvelope.qualityGate("warning", "Oil screening unavailable", true));
    }
    if (!plus.has("massSource") || !"measured".equals(plus.get("massSource").getAsString()))
      warnings.add("Assumed plus molar mass");
    if (fit != null)
      warnings.add("Single bottle fit of GOR and Pb only. Effective mass differs from a laboratory measurement.");
    result.add("warnings", warnings);
    JsonObject composition = new JsonObject();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      neqsim.thermo.component.ComponentInterface comp = fluid.getComponent(i);
      JsonObject record = new JsonObject();
      record.addProperty("z", comp.getz());
      record.addProperty("gMol", 1000 * comp.getMolarMass());
      record.addProperty("tcK", comp.getTC());
      record.addProperty("pcBara", comp.getPC());
      record.addProperty("acentricFactor", comp.getAcentricFactor());
      composition.add(comp.getComponentName(), record);
    }
    result.add("characterizedComponents", composition);
    result.addProperty("stockTemperatureC", 15);
    result.addProperty("stockPressureBara", 1.01325);
    if (in.has("flashLabMolPct")) {
      JsonObject errors = new JsonObject();
      for (String key : new String[] {"oilMolPct", "gasMolPct"}) {
        JsonObject observed = in.getAsJsonObject("flashLabMolPct").getAsJsonObject(key);
        if (observed == null)
          continue;
        JsonObject residual = new JsonObject();
        JsonObject predicted = data.getAsJsonObject(key);
        for (java.util.Map.Entry<String, JsonElement> entry : observed.entrySet()) {
          String name = entry.getKey();
          double measured = value(observed, name);
          if (measured < 0 || measured > 100)
            throw new IllegalArgumentException("Invalid flash composition");
          double calculated = 0;
          if (name.equals(plus.get("name").getAsString())) {
            for (int i = fluid.getNumberOfComponents() - in.get("groups").getAsInt(); i < fluid
                .getNumberOfComponents(); i++)
              calculated += value(predicted, fluid.getComponent(i).getComponentName());
          } else {
            calculated = value(predicted, predicted.has(name) ? name : name + "_PC");
          }
          residual.addProperty(name, calculated - measured);
        }
        errors.add(key, residual);
      }
      result.add("flashErrorPercentagePoints", errors);
    }
    result.addProperty("e300", EclipseFluidReadWrite.toE300String(fluid, value(in, "temperatureC")));
    return result.toString();
  }
}

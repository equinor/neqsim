package neqsim.pvtsimulation.flowassurance;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Coupled, fixed-activity-pH aqueous speciation and scale equilibrium for Na-Ca-Mg-Cl-sulfate-carbonate water. Solute
 * activities use the 1 mol/kg water standard, and water uses the pure-liquid standard. The same electrolyte model
 * supplies every aqueous mass action and solid SI. This batch calculation is closed to Ca, Mg, Na, Cl, S and inorganic
 * C, and open to protons. The reported charge imbalance includes both unmatched analytical ions and the implicit
 * acid/base titration. No counterion is added. Hydration water is accounted on the initial litre basis.
 *
 * @author ESOL
 * @version 1.0
 */
public final class ReactiveScaleEquilibrium implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final double HYDRATION_KG_PER_MOL = 0.03603056;
  private static final String CALCITE = "CaCO3";
  private static final String ANHYDRITE = "CaSO4";
  private static final String GYPSUM = "CaSO4.2H2O";

  private final Map<String, Double> initialSpecies;
  private final Map<String, Double> finalSpecies;
  private final Map<String, Double> finalActivities;
  private final Map<String, Double> initialSI;
  private final Map<String, Double> finalSI;
  private final Map<String, Double> solids;
  private final double solventKgPerL;
  private final double waterActivity;
  private final double balanceResidual;
  private final double complementarity;
  private final double chargeResidual;
  private final double massActionResidual;
  private final String datasetId;
  private final List<String> limitations;
  private final int iterations;

  /**
   * Computes mineral equilibrium from dissolved analytical feed. Carbon is a total inorganic carbon inventory;
   * bicarbonate, pCO2 and TDS in the predictor are not additional components of this material balance.
   *
   * @param model aqueous activity backend
   * @param predictor temperature, pressure and analytical calcium, magnesium, sodium and sulfate in mg/L
   * @param pH fixed thermodynamic pH, minus log10(proton activity), between 0 and 14
   * @param solventKgPerL kg solvent in the initial litre of brine
   * @param chlorideMolPerL measured chloride mol/L
   * @param totalInorganicCarbonMolPerL dissolved inorganic carbon mol/L
   * @return equilibrium with initial and final speciation, phase amounts and closure diagnostics
   * @throws IllegalArgumentException for unsupported species or invalid inputs
   * @throws IllegalStateException if an activity or equilibrium iteration fails
   */
  public static ReactiveScaleEquilibrium solve(ScaleBrineActivities.Model model, ScalePredictionCalculator predictor,
      double pH, double solventKgPerL, double chlorideMolPerL, double totalInorganicCarbonMolPerL) {
    if (model == null || predictor == null || !Double.isFinite(pH) || pH < 0 || pH > 14
        || !Double.isFinite(solventKgPerL) || solventKgPerL <= 0.0) {
      throw new IllegalArgumentException("Specify an activity model, pH between 0 and 14, and positive solvent mass");
    }
    if (predictor.getTotalBariumMolPerL() != 0.0 || predictor.getTotalStrontiumMolPerL() != 0.0
        || predictor.getTotalIronMolPerL() != 0.0) {
      throw new IllegalArgumentException(
          "Reactive carbonate screen covers Na, Ca, Mg, Cl, sulfate and inorganic carbon");
    }
    Problem problem = new Problem(model, predictor, pH, solventKgPerL, chlorideMolPerL, totalInorganicCarbonMolPerL);
    State feed = problem.iterate(null, false, 0.0);
    State end = feed;
    if (Collections.max(feed.si.values()) > 1e-9) {
      double share = feed.phaseDifference() >= 0.0 ? 1.0 : 0.0;
      end = problem.iterate(feed, true, share);
      if (end.wrongEndmember(share)) {
        share = 1.0 - share;
        end = problem.iterate(feed, true, share);
        if (end.wrongEndmember(share)) {
          double low = 0.0;
          double high = 1.0;
          for (int step = 0; step < 35 && Math.abs(end.phaseDifference()) > 1e-9; step++) {
            share = 0.5 * (low + high);
            end = problem.iterate(feed, true, share);
            if (end.phaseDifference() > 0.0) {
              low = share;
            } else {
              high = share;
            }
          }
        }
      }
    }
    return new ReactiveScaleEquilibrium(problem, feed, end);
  }

  /**
   * Freezes an equilibrium result and independently recomputes element and complementarity residuals.
   *
   * @param p analytical problem
   * @param feed speciated unprecipitated feed
   * @param end aqueous/solid equilibrium
   */
  private ReactiveScaleEquilibrium(Problem p, State feed, State end) {
    initialSpecies = immutable(feed.species);
    finalSpecies = immutable(end.species);
    initialSI = immutable(feed.si);
    finalSI = immutable(end.si);
    solids = immutable(end.solids);
    Map<String, Double> activities = new LinkedHashMap<>();
    for (String name : finalSpecies.keySet()) {
      activities.put(name, end.activities.getActivity(name));
    }
    finalActivities = immutable(activities);
    solventKgPerL = end.water;
    waterActivity = end.activities.getWaterActivity();
    datasetId = end.activities.getDatasetId();
    chargeResidual = end.activities.getChargeResidualMolKg() * end.water;
    iterations = p.evaluations;
    balanceResidual = p.elementResidual(end);
    double largestTotal = Math.max(Math.max(p.calcium, p.magnesium),
        Math.max(Math.max(p.sodium, p.chloride), Math.max(p.carbon, p.sulfur)));
    if (!Double.isFinite(balanceResidual) || balanceResidual > 1e-11 * Math.max(1.0, largestTotal)) {
      throw new IllegalStateException(
          "Reactive elemental balance failed, maximum residual " + balanceResidual + " mol/L");
    }
    massActionResidual = Math.max(p.massActionResidual(feed), p.massActionResidual(end));
    if (!Double.isFinite(massActionResidual) || massActionResidual > 1e-7) {
      throw new IllegalStateException(
          "Reactive aqueous mass action failed, maximum log10 residual " + massActionResidual);
    }
    double largest = 0.0;
    for (Map.Entry<String, Double> mineral : finalSI.entrySet()) {
      double si = mineral.getValue();
      largest = Math.max(largest, solids.get(mineral.getKey()) > 0.0 ? Math.abs(si) : Math.max(0.0, si));
    }
    if (!Double.isFinite(largest) || largest > 1e-6) {
      throw new IllegalStateException("Reactive mineral complementarity failed, maximum SI residual " + largest);
    }
    complementarity = largest;
    List<String> notes = new ArrayList<>();
    notes.add("Fixed proton activity; charge residual includes analytical imbalance and implicit titration");
    notes.add(
        "Aqueous mass action: USGS PHREEQC 3.9.0-17591 pitzer.dat, Git blob 324f852784be84650b77bd7f07f8316aafd8188b");
    if (p.model == ScaleBrineActivities.Model.PITZER) {
      notes.add("Full Pitzer inter-model checks cover six discrete brines; field mineral amounts lack validation");
    } else if (p.magnesium > 0 && p.sulfur > 0 && p.carbon > 0) {
      notes.add("OUT_OF_DOMAIN: mixed-brine mineral amounts and phase identity unqualified for electrolyte CPA-MM");
    } else {
      notes.add("Electrolyte CPA-MM screening: unqualified field mineral amounts and phase identity");
    }
    if (p.outsideComparisonEnvelope()) {
      notes
          .add("Outside the temperature, pressure, pH or analytical concentration envelope of the six reference feeds");
    }
    notes.add("Aqueous reaction constants at one atmosphere; pressure extrapolation unqualified");
    notes.add("Candidates are calcite, gypsum and anhydrite; Mg carbonate solids and dolomite are excluded");
    if (p.model == ScaleBrineActivities.Model.ELECTROLYTE_CPA && p.magnesium > 0.0) {
      notes.add("Reduced EOS speciation: standard-state data absent for aqueous MgOH+ and MgCO3");
    }
    limitations = Collections.unmodifiableList(notes);
  }

  /**
   * Copies a map for a stable serialized result.
   *
   * @param source measured or calculated values
   * @return immutable snapshot
   */
  private static Map<String, Double> immutable(Map<String, Double> source) {
    return Collections.unmodifiableMap(new LinkedHashMap<>(source));
  }

  /** @return initial aqueous amounts, mol/kg liquid water */
  public Map<String, Double> getInitialSpeciesMolalities() {
    return Collections.unmodifiableMap(initialSpecies);
  }

  /** @return equilibrated aqueous amounts, mol/kg liquid water */
  public Map<String, Double> getSpeciesMolalities() {
    return Collections.unmodifiableMap(finalSpecies);
  }

  /** @return final dimensionless aqueous solute activities */
  public Map<String, Double> getActivities() {
    return Collections.unmodifiableMap(finalActivities);
  }

  /** @return saturation indices in the speciated feed */
  public Map<String, Double> getInitialSaturationIndices() {
    return Collections.unmodifiableMap(initialSI);
  }

  /** @return saturation indices after aqueous/solid equilibration */
  public Map<String, Double> getFinalSaturationIndices() {
    return Collections.unmodifiableMap(finalSI);
  }

  /** @return formula-unit moles of each precipitated solid per initial litre */
  public Map<String, Double> getSolidsMolPerL() {
    return Collections.unmodifiableMap(solids);
  }

  /** @return liquid solvent kg per initial litre */
  public double getResidualSolventKgPerL() {
    return solventKgPerL;
  }

  /** @return final dimensionless liquid water activity */
  public double getWaterActivity() {
    return waterActivity;
  }

  /** @return maximum Ca, Mg, Na, Cl, sulfate S or inorganic C balance residual in mol per initial litre */
  public double getMaximumElementBalanceResidualMolPerL() {
    return balanceResidual;
  }

  /** @return maximum absent-solid inequality or present-solid equality violation in SI units */
  public double getMaximumComplementarityViolation() {
    return complementarity;
  }

  /** @return largest absolute log10 aqueous mass-action residual across feed and final state */
  public double getMaximumMassActionResidual() {
    return massActionResidual;
  }

  /** @return signed charge imbalance in equivalents per initial litre */
  public double getChargeResidualEqPerL() {
    return chargeResidual;
  }

  /** @return selected aqueous parameter dataset identity */
  public String getDatasetId() {
    return datasetId;
  }

  /** @return number of native aqueous coefficient evaluations */
  public int getIterationCount() {
    return iterations;
  }

  /** @return chemical and thermodynamic limits of this calculation */
  public List<String> getLimitations() {
    return Collections.unmodifiableList(limitations);
  }

  /** Analytical totals, equilibrium constants and the convergent speciation/precipitation iteration. */
  private static final class Problem {
    final ScaleBrineActivities.Model model;
    final double temperature, pressure, water, calcium, magnesium, sodium, chloride, sulfur, carbon, proton;
    final double hydroxideK, bicarbonateK, co2K, bisulfateK, magnesiumCarbonateK, magnesiumHydrolysisK;
    final double calciteK, anhydriteK, gypsumK;
    int evaluations;

    /**
     * Loads the temperature expressions from the same pinned USGS pitzer.dat used for activity coefficients.
     *
     * @param model electrolyte backend
     * @param p predictor for selected total ions, conditions and solubility products
     * @param pH thermodynamic pH
     * @param water solvent kg/L
     * @param chloride chloride mol/L
     * @param carbon analytical dissolved inorganic carbon mol/L
     */
    Problem(ScaleBrineActivities.Model model, ScalePredictionCalculator p, double pH, double water, double chloride,
        double carbon) {
      this.model = model;
      this.water = water;
      this.chloride = chloride;
      this.carbon = carbon;
      calcium = p.getTotalCalciumMolPerL();
      magnesium = p.getTotalMagnesiumMolPerL();
      sulfur = p.getTotalSulphateMolPerL();
      sodium = p.getTotalSodiumMolPerL();
      for (double amount : new double[] {chloride, carbon, calcium, magnesium, sulfur, sodium}) {
        if (!Double.isFinite(amount) || amount < 0.0) {
          throw new IllegalArgumentException("Analytical dissolved amounts must be finite and nonnegative");
        }
      }
      temperature = p.getTemperatureKelvin();
      pressure = p.getPressureBara();
      proton = Math.pow(10.0, -pH);
      hydroxideK = k(293.29227, .1360833, -10576.913, -123.73158, 0, -6.996455e-5);
      bicarbonateK = k(107.8975, .03252849, -5151.79, -38.92561, 563713.9, 0);
      co2K = k(464.1965, .09344813, -26986.16, -165.75951, 2248628.9, 0);
      bisulfateK = k(-56.889, .006473, 2307.9, 19.8858, 0, 0);
      boolean includeMg = model == ScaleBrineActivities.Model.PITZER;
      magnesiumCarbonateK = includeMg ? k(-32.225, 0, 1093.486, 12.72433, 0, 0) : 0.0;
      magnesiumHydrolysisK = includeMg
          ? Math.pow(10.0, -11.809) * Math.exp(-15419.0 * 4.184 / 8.314462618 * (1.0 / temperature - 1.0 / 298.15))
          : 0.0;
      calciteK = p.getKspCalcite();
      anhydriteK = p.getKspCalciumSulfateAnhydrite();
      gypsumK = p.getKspGypsum();
    }

    /**
     * Checks the outer bounds of the six published comparison feeds. Matching a coordinate range does not establish
     * that a different mixture has been qualified.
     *
     * @return true when any comparison coordinate is extrapolated
     */
    boolean outsideComparisonEnvelope() {
      return outside(temperature, 298.15, 333.15) || outside(pressure, 1.01325, 50.0)
          || outside(-Math.log10(proton), 7.0, 7.6) || outside(sodium / water, .001, 3.0001)
          || outside(calcium / water, .0002, .287) || outside(magnesium / water, .0001, .186)
          || outside(chloride / water, .0014, 3.256) || outside(sulfur / water, .00005, .09)
          || outside(carbon / water, .0001, .004);
    }

    /**
     * Compares a coordinate with rounded reference limits using a tolerance for unit conversion.
     *
     * @param value input coordinate
     * @param lower rounded lower reference limit
     * @param upper rounded upper reference limit
     * @return true for a value outside these limits
     */
    private static boolean outside(double value, double lower, double upper) {
      return value < lower * (1.0 - 1e-8) || value > upper * (1.0 + 1e-8);
    }

    /**
     * Evaluates a PHREEQC analytical expression for log10(K), using K for temperature.
     *
     * @param a constant
     * @param b coefficient of T
     * @param c coefficient of 1/T
     * @param d coefficient of log10(T)
     * @param e coefficient of 1/T^2
     * @param f coefficient of T^2
     * @return equilibrium constant
     */
    double k(double a, double b, double c, double d, double e, double f) {
      return Math.pow(10.0, a + b * temperature + c / temperature + d * Math.log10(temperature)
          + e / (temperature * temperature) + f * temperature * temperature);
    }

    /**
     * Re-evaluates all activities and complexation until species and gypsum water agree on the same composition.
     *
     * @param seed initial activity estimate, null for ideal starting coefficients
     * @param precipitate allow precipitation
     * @param gypsumFraction fraction of total Ca sulfate precipitation allocated to gypsum
     * @return converged state
     */
    State iterate(State seed, boolean precipitate, double gypsumFraction) {
      double solvent = seed == null ? water : seed.water;
      State previous = seed;
      for (int i = 0; i < 100; i++) {
        ScaleBrineActivities old = previous == null ? null : previous.activities;
        State current = new Distribution(this, old, solvent).solve(precipitate, gypsumFraction);
        current.activities = ScaleBrineActivities.evaluateReactive(model, temperature, pressure, current.species);
        evaluations++;
        current.computeSI(this);
        double nextWater = water - HYDRATION_KG_PER_MOL * current.solids.get(GYPSUM);
        if (nextWater <= 0.0) {
          throw new IllegalArgumentException("Gypsum trial exhausts liquid water in the reactive brine");
        }
        if (previous != null && current.distance(previous) < 1e-9 && Math.abs(nextWater - solvent) < 1e-12 * water) {
          return current;
        }
        previous = current;
        solvent = nextWater;
      }
      throw new IllegalStateException("Reactive scale speciation did not converge in 100 activity evaluations");
    }

    /**
     * Checks fixed pH and all active mass-action equations using the activities at the reported composition.
     *
     * @param state speciated aqueous composition
     * @return largest absolute log10 reaction residual
     */
    double massActionResidual(State state) {
      ScaleBrineActivities a = state.activities;
      double h = a.getActivity("H3O+");
      double aw = a.getWaterActivity();
      double maximum = Math.abs(Math.log10(h / proton));
      maximum = Math.max(maximum, Math.abs(Math.log10(a.getActivity("OH-") * h / (hydroxideK * aw))));
      if (carbon > 0.0) {
        double co3 = a.getActivity("CO3--");
        maximum = Math.max(maximum, Math.abs(Math.log10(a.getActivity("HCO3-") / (bicarbonateK * co3 * h))));
        maximum = Math.max(maximum, Math.abs(Math.log10(a.getActivity("CO2") * aw / (co2K * co3 * h * h))));
      }
      if (sulfur > 0.0) {
        maximum = Math.max(maximum,
            Math.abs(Math.log10(a.getActivity("HSO4-") / (bisulfateK * a.getActivity("SO4--") * h))));
      }
      if (model == ScaleBrineActivities.Model.PITZER && magnesium > 0.0) {
        double mg = a.getActivity("Mg++");
        maximum = Math.max(maximum,
            Math.abs(Math.log10(a.getActivity("MgOH+") * h / (magnesiumHydrolysisK * mg * aw))));
        if (carbon > 0.0) {
          maximum = Math.max(maximum,
              Math.abs(Math.log10(a.getActivity("MgCO3") / (magnesiumCarbonateK * mg * a.getActivity("CO3--")))));
        }
      }
      return maximum;
    }

    /**
     * Independently accounts for aqueous species and eliminated solids.
     *
     * @param end calculated state
     * @return largest conserved-element residual in mol per initial litre
     */
    double elementResidual(State end) {
      Map<String, Double> m = end.species;
      double w = end.water;
      double cSolid = end.solids.get(CALCITE);
      double sSolid = end.solids.get(ANHYDRITE) + end.solids.get(GYPSUM);
      double error = Math.abs(calcium - w * m.get("Ca++") - cSolid - sSolid);
      error = Math.max(error,
          Math.abs(magnesium - w * (m.get("Mg++") + m.getOrDefault("MgOH+", 0.0) + m.getOrDefault("MgCO3", 0.0))));
      error = Math.max(error, Math
          .abs(carbon - w * (m.get("CO2") + m.get("HCO3-") + m.get("CO3--") + m.getOrDefault("MgCO3", 0.0)) - cSolid));
      error = Math.max(error, Math.abs(sulfur - w * (m.get("HSO4-") + m.get("SO4--")) - sSolid));
      return Math.max(error, Math.max(Math.abs(sodium - w * m.get("Na+")), Math.abs(chloride - w * m.get("Cl-"))));
    }
  }

  /** Conditional species ratios at the current water activity and molal activity coefficients. */
  private static final class Distribution {
    final Problem p;
    final double water, carbonateWeight, bicarbRatio, co2Ratio, bisulfateRatio, mgHydrolysis, mgBinding;
    final double carbonateLimit, sulfateLimit, gypsumLimit, protonMolal, hydroxideMolal;
    final double mgTotal, cTotal, sTotal, caTotal;

    /**
     * Converts activity equilibrium constants into conditional mass-action coefficients.
     *
     * @param p problem
     * @param a activity model at the previous composition, or null for ideal starting values
     * @param water current liquid water kg per initial litre
     */
    Distribution(Problem p, ScaleBrineActivities a, double water) {
      this.p = p;
      this.water = water;
      caTotal = p.calcium / water;
      mgTotal = p.magnesium / water;
      cTotal = p.carbon / water;
      sTotal = p.sulfur / water;
      double aw = a == null ? 1 : a.getWaterActivity();
      double gCarbonate = gamma(a, "CO3--");
      double gSulfate = gamma(a, "SO4--");
      double gMg = gamma(a, "Mg++");
      double gCa = gamma(a, "Ca++");
      bicarbRatio = p.bicarbonateK * p.proton * gCarbonate / gamma(a, "HCO3-");
      co2Ratio = p.co2K * p.proton * p.proton * gCarbonate / (aw * gamma(a, "CO2"));
      carbonateWeight = 1.0 + bicarbRatio + co2Ratio;
      bisulfateRatio = p.bisulfateK * p.proton * gSulfate / gamma(a, "HSO4-");
      boolean pairs = p.model == ScaleBrineActivities.Model.PITZER && mgTotal > 0;
      mgHydrolysis = pairs ? p.magnesiumHydrolysisK * gMg * aw / (p.proton * gamma(a, "MgOH+")) : 0.0;
      mgBinding = pairs ? p.magnesiumCarbonateK * gMg * gCarbonate / gamma(a, "MgCO3") : 0.0;
      carbonateLimit = p.calciteK / (gCa * gCarbonate);
      sulfateLimit = p.anhydriteK / (gCa * gSulfate);
      gypsumLimit = p.gypsumK / (gCa * gSulfate * aw * aw);
      protonMolal = p.proton / gamma(a, "H3O+");
      hydroxideMolal = p.hydroxideK * aw / (p.proton * gamma(a, "OH-"));
    }

    /**
     * Supplies a unit initial coefficient where a species is absent; zero pools remain inactive.
     *
     * @param a prior native phase result
     * @param name species identity
     * @return previous molal gamma or 1 at initialisation
     */
    double gamma(ScaleBrineActivities a, String name) {
      return a == null || a.getActivity(name) == 0.0 ? 1.0 : a.getActivityCoefficient(name);
    }

    /**
     * Solves the coupled conditional material balances by bracketing the dissolved calcium. Each trial imposes the
     * solid constraints and acid-base/complex equilibria with the current coefficient set.
     *
     * @param precipitate allow solid formation
     * @param gypsumFraction fraction of calcium sulfate allocated to gypsum
     * @return state with molality-basis aqueous species and initial-litre-basis solids
     */
    State solve(boolean precipitate, double gypsumFraction) {
      double carbonate = freeCarbonate();
      double sulfate = sTotal / (1.0 + bisulfateRatio);
      double ca = caTotal;
      double carbonateSolid = 0.0;
      double sulfateSolid = 0.0;
      double limit = gypsumFraction > 0.0 ? gypsumLimit : sulfateLimit;
      if (precipitate && caTotal > 0 && (caTotal * carbonate > carbonateLimit || caTotal * sulfate > limit)) {
        double low = 0.0;
        double high = caTotal;
        for (int i = 0; i < 75; i++) {
          ca = 0.5 * (low + high);
          carbonateSolid = Math.max(0.0, cTotal - dissolvedCarbon(carbonateLimit / ca));
          sulfateSolid = Math.max(0.0, sTotal - (1.0 + bisulfateRatio) * limit / ca);
          if (ca + carbonateSolid + sulfateSolid > caTotal) {
            high = ca;
          } else {
            low = ca;
          }
        }
        carbonate = Math.min(carbonate, carbonateLimit / ca);
        sulfate = Math.min(sulfate, limit / ca);
      }
      State state = new State(water);
      double mg = mgTotal / (1.0 + mgHydrolysis + mgBinding * carbonate);
      state.species.put("Ca++", ca);
      state.species.put("Mg++", mg);
      state.species.put("Na+", p.sodium / water);
      state.species.put("Cl-", p.chloride / water);
      state.species.put("CO3--", carbonate);
      state.species.put("HCO3-", carbonate * bicarbRatio);
      state.species.put("CO2", carbonate * co2Ratio);
      state.species.put("SO4--", sulfate);
      state.species.put("HSO4-", sulfate * bisulfateRatio);
      state.species.put("H3O+", protonMolal);
      state.species.put("OH-", hydroxideMolal);
      if (p.model == ScaleBrineActivities.Model.PITZER) {
        state.species.put("MgOH+", mg * mgHydrolysis);
        state.species.put("MgCO3", mg * mgBinding * carbonate);
      }
      state.solids.put(CALCITE, carbonateSolid * water);
      state.solids.put(GYPSUM, sulfateSolid * gypsumFraction * water);
      state.solids.put(ANHYDRITE, sulfateSolid * (1.0 - gypsumFraction) * water);
      return state;
    }

    /**
     * Returns the total carbon compatible with a free carbonate trial including MgCO3(aq).
     *
     * @param free free carbonate molality
     * @return total dissolved inorganic carbon in mol/kg water
     */
    double dissolvedCarbon(double free) {
      double bound = mgBinding * free;
      return free * carbonateWeight + mgTotal * (bound / (1.0 + mgHydrolysis + bound));
    }

    /**
     * Solves the carbon mass balance as a stable quadratic root including competition for Mg by hydrolysis.
     *
     * @return free carbonate molality in the unprecipitated aqueous carbon inventory
     */
    double freeCarbonate() {
      if (mgBinding == 0.0 || cTotal == 0.0) {
        return cTotal / carbonateWeight;
      }
      double base = 1.0 + mgHydrolysis;
      double linear = carbonateWeight * base + mgBinding * (mgTotal - cTotal);
      double root = Math.hypot(linear, 2.0 * Math.sqrt(carbonateWeight * mgBinding * base * cTotal));
      return linear >= 0 ? 2.0 * base * cTotal / (root + linear)
          : (root - linear) / (2.0 * carbonateWeight * mgBinding);
    }
  }

  /** One aqueous/solid composition and its thermodynamic evaluation. */
  private static final class State {
    final double water;
    final Map<String, Double> species = new LinkedHashMap<>();
    final Map<String, Double> solids = new LinkedHashMap<>();
    final Map<String, Double> si = new LinkedHashMap<>();
    ScaleBrineActivities activities;

    /** @param water liquid solvent kg per initial litre */
    State(double water) {
      this.water = water;
    }

    /** @param p mineral constants for the specified temperature and pressure */
    void computeSI(Problem p) {
      double ca = activities.getActivity("Ca++");
      double sulfate = activities.getActivity("SO4--");
      double aw = activities.getWaterActivity();
      si.put(CALCITE, Math.log10(ca * activities.getActivity("CO3--") / p.calciteK));
      si.put(ANHYDRITE, Math.log10(ca * sulfate / p.anhydriteK));
      si.put(GYPSUM, Math.log10(ca * sulfate * aw * aw / p.gypsumK));
    }

    /** @return gypsum SI minus anhydrite SI where calcium sulfate can precipitate */
    double phaseDifference() {
      return si.get(GYPSUM) - si.get(ANHYDRITE);
    }

    /**
     * Tests the complementary inequality for the other calcium sulfate endmember.
     *
     * @param share fraction of sulfate solids in gypsum
     * @return true if the trial endmember is metastable and solids exist
     */
    boolean wrongEndmember(double share) {
      return solids.get(GYPSUM) + solids.get(ANHYDRITE) > 0
          && (share == 1.0 ? phaseDifference() < -1e-9 : phaseDifference() > 1e-9);
    }

    /**
     * Measures the relative change in all active aqueous species on successive iterations.
     *
     * @param previous prior iterate
     * @return largest log-ratio change
     */
    double distance(State previous) {
      double maximum = 0.0;
      for (Map.Entry<String, Double> entry : species.entrySet()) {
        double prior = previous.species.getOrDefault(entry.getKey(), 0.0);
        maximum = Math.max(maximum, Math.abs(Math.log((entry.getValue() + 1e-30) / (prior + 1e-30))));
      }
      return maximum;
    }
  }
}

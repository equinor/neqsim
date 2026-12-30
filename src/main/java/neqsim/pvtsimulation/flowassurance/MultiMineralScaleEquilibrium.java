package neqsim.pvtsimulation.flowassurance;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * Simultaneous multi-mineral solid-precipitation equilibrium solver for oilfield brines.
 *
 * <p>
 * Unlike the decoupled per-mineral mass estimate in {@link ScaleMassCalculator} (which applies the {@code 1 - 10^(-SI)}
 * approximation to each salt independently), this class solves the coupled solid/liquid equilibrium where several
 * minerals compete for shared ions. For example barite (BaSO4), celestite (SrSO4) and anhydrite (CaSO4) all draw on the
 * same sulphate pool, and calcite (CaCO3) and siderite (FeCO3) share the carbonate pool; calcite and anhydrite share
 * calcium. The solver precipitates (and, where required, re-dissolves) every mineral until the Gibbs complementarity
 * conditions are met:
 * </p>
 * <ul>
 * <li>each mineral with solid present has saturation index SI = 0 (activity product = Ksp), and</li>
 * <li>each mineral without solid has SI &le; 0 (undersaturated).</li>
 * </ul>
 *
 * <p>
 * This mirrors the behaviour of dedicated scale-prediction tools (OLI ScaleChem, ScaleSoftPitzer, Multiscale) at a
 * screening level: the output is the actual precipitated mass per mineral and the residual (equilibrated) brine
 * composition, not just a saturation index.
 * </p>
 *
 * <p>
 * The legacy screen obtains free-ion pools from the Davies ion-pair calculation in the configured
 * {@link ScalePredictionCalculator}. Davies, B-dot and binary Pitzer select the mineral activity convention for those
 * frozen pools. The opt-in reactive brine calculation uses a single electrolyte model for aqueous equilibria and
 * mineral activities and updates both as the solids change.
 * </p>
 *
 * <p>
 * Usage:
 * </p>
 *
 * <pre>
 * {@code
 * ScalePredictionCalculator predictor = new ScalePredictionCalculator();
 * predictor.setTemperatureCelsius(80.0);
 * predictor.setPressureBara(150.0);
 * predictor.setBariumConcentration(300.0);
 * predictor.setStrontiumConcentration(500.0);
 * predictor.setSulphateConcentration(2000.0);
 * predictor.setCalciumConcentration(2000.0);
 * predictor.setBicarbonateConcentration(500.0);
 * predictor.setTotalDissolvedSolids(120000.0);
 * predictor.enableAutoPH();
 *
 * MultiMineralScaleEquilibrium eq = new MultiMineralScaleEquilibrium(predictor);
 * eq.setActivityModel(MultiMineralScaleEquilibrium.ActivityModel.BDOT);
 * eq.solve();
 * double baso4 = eq.getPrecipitatedMassMgPerL("BaSO4");
 * double total = eq.getTotalScaleMassMgPerL();
 * }
 * </pre>
 *
 * @author ESOL
 * @version 1.0
 */
public class MultiMineralScaleEquilibrium implements Serializable {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Activity-coefficient model used for the coupled equilibrium. */
  public enum ActivityModel {
    /** Davies equation (valid to I &asymp; 0.5 mol/kg). */
    DAVIES,
    /** Extended Debye-Hückel "B-dot" (Helgeson) model (usable to I &asymp; 3 mol/kg). */
    BDOT,
    /** Binary Pitzer model with trace-ion mapping for NaCl-dominated high-salinity brines. */
    PITZER_BINARY
  }

  // Ion index layout for the free-concentration vector.
  private static final int CA = 0;
  private static final int BA = 1;
  private static final int SR = 2;
  private static final int FE = 3;
  private static final int SO4 = 4;
  private static final int CO3 = 5;

  // Molar masses (g/mol).
  private static final double MW_BASO4 = 233.39;
  private static final double MW_SRSO4 = 183.68;
  private static final double MW_CASO4 = 136.14;
  private static final double MW_CACO3 = 100.09;
  private static final double MW_FECO3 = 115.85;

  /** Numerical floor for free-ion molarity. */
  private static final double EPS = 1.0e-18;

  /** Debye-Hückel B parameter (Å⁻¹·(kg/mol)^0.5), weakly temperature dependent (~25 °C value). */
  private static final double DH_B = 0.3283;

  private final ScalePredictionCalculator predictor;
  private ActivityModel activityModel = ActivityModel.DAVIES;

  private ScaleBrineActivities.Model sulfateBrineModel;
  private boolean reactiveBrine;
  private double totalInorganicCarbonMolPerL;
  private transient ReactiveScaleEquilibrium reactiveResult;
  private double initialSolventKgPerL;
  private double chlorideMolPerL;
  private double initialGypsumMolPerL;
  private double initialAnhydriteMolPerL;
  private double finalSolventKgPerL;
  private double finalWaterActivity;
  private String electrolyteDataset;
  private transient List<String> pitzerOmittedSourceRows = Collections.emptyList();

  /**
   * Selects a charge-balanced chloride/sulfate brine calculation with gypsum, anhydrite, barite and celestite sharing
   * the sulfate pool. Analytical Ca, Ba, Sr, Na and sulfate concentrations come from the predictor in mg/L. Set all
   * other analytical ions and CO2 to zero. This option uses explicit solvent and chloride amounts in place of a
   * TDS-derived ionic strength; outputs retain their original-litre basis. Selecting a legacy activity model switches
   * back to the original screen.
   *
   * @param model full aqueous activity backend
   * @param solventKgPerL kg liquid water per initial litre of brine
   * @param chlorideMolPerL measured chloride in mol per initial litre
   * @return this solver
   */
  public MultiMineralScaleEquilibrium setSulfateBrineModel(ScaleBrineActivities.Model model, double solventKgPerL,
      double chlorideMolPerL) {
    if (model == null || !Double.isFinite(solventKgPerL) || solventKgPerL <= 0.0 || !Double.isFinite(chlorideMolPerL)
        || chlorideMolPerL < 0.0) {
      throw new IllegalArgumentException(
          "Specify an electrolyte model, positive solvent mass and nonnegative chloride");
    }
    this.sulfateBrineModel = model;
    this.reactiveBrine = false;
    this.initialSolventKgPerL = solventKgPerL;
    this.chlorideMolPerL = chlorideMolPerL;
    solved = false;
    return this;
  }

  /**
   * Selects coupled aqueous speciation and mineral equilibrium at prescribed hydrogen activity. Set the fixed pH,
   * temperature, pressure and analytical Ca, Mg, Na and sulfate on the predictor. The carbon input here is total
   * dissolved inorganic carbon. It supersedes the legacy bicarbonate and CO2 partial-pressure inputs. All feed
   * concentrations and precipitated amounts refer to an initial litre. The electrolyte model evaluates activities on a
   * kg-solvent-water basis, independently of the legacy TDS and ionic-strength inputs.
   *
   * @param model aqueous electrolyte backend
   * @param solventKgPerL solvent water in kg per initial litre of solution
   * @param chlorideMolPerL analytical chloride in moles per initial litre
   * @param totalCarbonMolPerL total dissolved inorganic carbon in moles per initial litre
   * @return this solver
   */
  public MultiMineralScaleEquilibrium setReactiveBrineModel(ScaleBrineActivities.Model model, double solventKgPerL,
      double chlorideMolPerL, double totalCarbonMolPerL) {
    if (!Double.isFinite(totalCarbonMolPerL) || totalCarbonMolPerL < 0.0) {
      throw new IllegalArgumentException("Total dissolved inorganic carbon must be finite and nonnegative");
    }
    setSulfateBrineModel(model, solventKgPerL, chlorideMolPerL);
    reactiveBrine = true;
    totalInorganicCarbonMolPerL = totalCarbonMolPerL;
    return this;
  }

  /**
   * Returns the initial and final speciation, elemental balances and applicability of the reactive calculation.
   *
   * @return reactive brine equilibrium on its declared concentration bases
   * @throws IllegalStateException if the reactive brine model has not been selected
   */
  public ReactiveScaleEquilibrium getReactiveBrineResult() {
    if (!reactiveBrine) {
      throw new IllegalStateException("Select the reactive brine model to inspect aqueous speciation");
    }
    ensureSolved();
    return reactiveResult;
  }

  /**
   * Includes pre-existing calcium sulfate solids in the conserved inventory for the sulfate-brine model. The
   * per-mineral quantities then report the total solid in the final state.
   *
   * @param gypsumMolPerL initial gypsum moles per initial litre
   * @param anhydriteMolPerL initial anhydrite moles per initial litre
   * @return this solver
   */
  public MultiMineralScaleEquilibrium setInitialCalciumSulfateSolids(double gypsumMolPerL, double anhydriteMolPerL) {
    if (!Double.isFinite(gypsumMolPerL) || gypsumMolPerL < 0.0 || !Double.isFinite(anhydriteMolPerL)
        || anhydriteMolPerL < 0.0) {
      throw new IllegalArgumentException("Initial solid amounts must be finite and nonnegative");
    }
    initialGypsumMolPerL = gypsumMolPerL;
    initialAnhydriteMolPerL = anhydriteMolPerL;
    solved = false;
    return this;
  }

  /** @return residual kg of liquid water per initial litre in electrolyte sulfate mode */
  public double getResidualSolventKgPerL() {
    ensureSolved();
    return sulfateBrineModel == null ? Double.NaN : finalSolventKgPerL;
  }

  /** @return final liquid-water activity on the pure-liquid reference in electrolyte sulfate mode */
  public double getWaterActivity() {
    ensureSolved();
    return sulfateBrineModel == null ? Double.NaN : finalWaterActivity;
  }

  /** Optional user-supplied Pitzer ionic strength in mol/kg water. */
  private double pitzerIonicStrengthMolal = Double.NaN;

  /** Effective ion-size parameter å (Å) for the B-dot model. */
  private double bdotIonSize = 5.0;

  /** Helgeson b-dot term (kg/mol), ~0.041 for NaCl-dominated brine at 25 °C. */
  private double bdotB = 0.041;

  private double waterVolumeLitres = 1.0;
  private int maxIterations = 200000;
  private double relaxation = 0.5;
  private double convergenceThreshold = 1.0e-15;

  private boolean solved = false;
  private int iterationsUsed = 0;
  private boolean iterationLimitReached = false;
  private double maximumComplementarityViolation = Double.NaN;
  private double maximumIonBalanceResidualMolPerL = Double.NaN;
  private double divalentGamma = Double.NaN;
  private final Map<String, MineralResult> results = new LinkedHashMap<String, MineralResult>();
  private final Map<String, Double> residualFreeIons = new LinkedHashMap<String, Double>();
  private final Map<String, Double> activityCoefficients = new LinkedHashMap<String, Double>();

  /**
   * Creates a solver bound to a configured {@link ScalePredictionCalculator}.
   *
   * @param predictor the configured scale prediction calculator (temperature, pressure and ion concentrations already
   * set)
   */
  public MultiMineralScaleEquilibrium(ScalePredictionCalculator predictor) {
    this.predictor = predictor;
  }

  /**
   * Sets the activity-coefficient model.
   *
   * @param model the activity model
   * @return this instance for chaining
   */
  public MultiMineralScaleEquilibrium setActivityModel(ActivityModel model) {
    sulfateBrineModel = null;
    reactiveBrine = false;
    this.activityModel = model;
    this.solved = false;
    return this;
  }

  /**
   * Sets the effective ion-size parameter and b-dot term for the B-dot activity model.
   *
   * @param ionSizeAngstrom effective ion-size parameter å in Ångström
   * @param bDot Helgeson b-dot term in kg/mol
   * @return this instance for chaining
   */
  public MultiMineralScaleEquilibrium setBdotParameters(double ionSizeAngstrom, double bDot) {
    this.bdotIonSize = ionSizeAngstrom;
    this.bdotB = bDot;
    this.solved = false;
    return this;
  }

  /**
   * Overrides the ionic strength used by {@link ActivityModel#PITZER_BINARY}.
   *
   * <p>
   * Without an override, the solver uses analytical sodium as the NaCl background, falling back to TDS expressed as
   * NaCl. Molality and molarity are treated as equal at screening level; supply a density-corrected molality here for
   * concentrated or compressed brines.
   * </p>
   *
   * @param ionicStrengthMolal ionic strength in mol/kg water
   * @return this instance for chaining
   */
  public MultiMineralScaleEquilibrium setPitzerIonicStrengthMolal(double ionicStrengthMolal) {
    if (ionicStrengthMolal < 0.0 || Double.isNaN(ionicStrengthMolal)) {
      throw new IllegalArgumentException("ionicStrengthMolal must be non-negative");
    }
    this.pitzerIonicStrengthMolal = ionicStrengthMolal;
    this.solved = false;
    return this;
  }

  /**
   * Sets the water volume used to report absolute precipitated mass in grams.
   *
   * @param litres water volume in litres
   * @return this instance for chaining
   */
  public MultiMineralScaleEquilibrium setWaterVolume(double litres) {
    this.waterVolumeLitres = litres;
    this.solved = false;
    return this;
  }

  /**
   * Sets solver controls.
   *
   * @param maxIter maximum number of iterations
   * @param relax under-relaxation factor in (0, 1]
   * @param convThreshold precipitation-step convergence threshold in mol/L
   * @return this instance for chaining
   */
  public MultiMineralScaleEquilibrium setSolverControls(int maxIter, double relax, double convThreshold) {
    this.maxIterations = maxIter;
    this.relaxation = relax;
    this.convergenceThreshold = convThreshold;
    this.solved = false;
    return this;
  }

  /**
   * Computes the divalent-ion activity coefficient for the selected model.
   *
   * @param ionicStrength ionic strength in mol/L
   * @return activity coefficient of a divalent ion (charge 2)
   */
  private double divalentActivityCoefficient(double ionicStrength) {
    if (activityModel == ActivityModel.DAVIES) {
      return predictor.getDivalentActivityCoefficient();
    }
    // Extended Debye-Hückel "B-dot" (Helgeson): log10 gamma = -A z² sqrt(I)/(1+a B sqrt(I)) + b-dot I
    double a = predictor.getDebyeHuckelAParameter();
    double sqrtI = Math.sqrt(Math.max(ionicStrength, 0.0));
    double z2 = 4.0;
    double logGamma = -a * z2 * sqrtI / (1.0 + bdotIonSize * DH_B * sqrtI) + bdotB * ionicStrength;
    return Math.pow(10.0, logGamma);
  }

  /**
   * Solves the coupled multi-mineral solid/liquid equilibrium.
   *
   * @return this instance for chaining
   */
  public MultiMineralScaleEquilibrium solve() {
    solved = false;
    results.clear();
    residualFreeIons.clear();
    activityCoefficients.clear();
    iterationsUsed = 0;
    iterationLimitReached = false;
    maximumComplementarityViolation = Double.NaN;
    maximumIonBalanceResidualMolPerL = Double.NaN;

    reactiveResult = null;
    pitzerOmittedSourceRows = Collections.emptyList();
    if (reactiveBrine) {
      return solveReactiveBrine();
    }
    if (sulfateBrineModel != null) {
      return solveSulfateBrine();
    }
    predictor.calculate();
    double ionicStrength = predictor.getIonicStrengthMolPerL();
    double gamma2 = Double.NaN;
    PitzerScaleActivityModel pitzer = null;
    if (activityModel == ActivityModel.PITZER_BINARY) {
      double pitzerI = estimatePitzerIonicStrengthMolal();
      pitzer = new PitzerScaleActivityModel(predictor.getTemperatureKelvin(), pitzerI,
          predictor.getDebyeHuckelAParameter());
      gamma2 = pitzer.getIonActivityCoefficient(PitzerScaleActivityModel.Ion.CALCIUM);
      putPitzerActivityCoefficients(pitzer);
    } else {
      gamma2 = activityModel == ActivityModel.DAVIES ? Math.sqrt(predictor.getActivityProduct("CaSO4"))
          : divalentActivityCoefficient(ionicStrength);
      activityCoefficients.put("divalent", gamma2);
    }
    divalentGamma = gamma2;

    // Free ion vector (mol/L). Ca, SO4, CO3 use ion-pairing-corrected free values; Ba, Sr, Fe use
    // total analytical values (they are not ion-paired in the predictor).
    double[] free = new double[6];
    free[CA] = Math.max(predictor.getFreeCalciumMolPerL(), 0.0);
    free[BA] = Math.max(predictor.getTotalBariumMolPerL(), 0.0);
    free[SR] = Math.max(predictor.getTotalStrontiumMolPerL(), 0.0);
    free[FE] = Math.max(predictor.getTotalIronMolPerL(), 0.0);
    free[SO4] = Math.max(predictor.getFreeSulphateMolPerL(), 0.0);
    free[CO3] = Math.max(predictor.getFreeCarbonateMolPerL(), 0.0);
    double[] initialFree = free.clone();

    // Mineral definitions: {cation index, anion index, Ksp, molar mass, name, formula}.
    List<Mineral> minerals = new ArrayList<Mineral>();
    addMineral(minerals, BA, SO4, predictor.getKspBarite(), MW_BASO4, "BaSO4", "barite", free, activityProduct(pitzer,
        PitzerScaleActivityModel.Ion.BARIUM, PitzerScaleActivityModel.Ion.SULPHATE, commonGamma("BaSO4", gamma2)));
    addMineral(minerals, SR, SO4, predictor.getKspCelestite(), MW_SRSO4, "SrSO4", "celestite", free,
        activityProduct(pitzer, PitzerScaleActivityModel.Ion.STRONTIUM, PitzerScaleActivityModel.Ion.SULPHATE,
            commonGamma("SrSO4", gamma2)));
    addMineral(minerals, CA, SO4, predictor.getKspAnhydrite(), MW_CASO4, "CaSO4", "anhydrite", free,
        activityProduct(pitzer, PitzerScaleActivityModel.Ion.CALCIUM, PitzerScaleActivityModel.Ion.SULPHATE, gamma2));
    addMineral(minerals, CA, CO3, predictor.getKspCalcite(), MW_CACO3, "CaCO3", "calcite", free, activityProduct(pitzer,
        PitzerScaleActivityModel.Ion.CALCIUM, PitzerScaleActivityModel.Ion.CARBONATE, commonGamma("CaCO3", gamma2)));
    addMineral(minerals, FE, CO3, predictor.getKspSiderite(), MW_FECO3, "FeCO3", "siderite", free,
        activityProduct(pitzer, PitzerScaleActivityModel.Ion.FERROUS, PitzerScaleActivityModel.Ion.CARBONATE,
            commonGamma("FeCO3", gamma2)));

    // Record initial (pre-precipitation) saturation indices.
    for (Mineral m : minerals) {
      m.initialSI = saturationIndex(free[m.cation], free[m.anion], m.activityCoefficientProduct, m.ksp);
    }

    // Coupled precipitation / redissolution by greedy coordinate descent: at every iteration the
    // single most-violating mineral (largest precipitation OR redissolution extent) is advanced by a
    // relaxed step. Picking one mineral at a time and allowing under-saturated solids to redissolve
    // makes the scheme converge to the true Gibbs complementarity solution even for stiff shared-ion
    // competition (e.g. barite, celestite and anhydrite drawing on one sulphate pool), which a
    // simultaneous Gauss-Seidel sweep can stall on.
    double convThreshold = convergenceThreshold;
    boolean stoppedBeforeIterationLimit = false;
    for (int iter = 0; iter < maxIterations; iter++) {
      Mineral best = null;
      double bestAbs = 0.0;
      double bestDxi = 0.0;

      for (Mineral m : minerals) {
        double cat = free[m.cation];
        double an = free[m.anion];

        // Equilibrium extent ξ for (cat-ξ)(an-ξ) = Ksp/γ² (signed: ξ<0 means redissolution).
        double kPrime = m.ksp / m.activityCoefficientProduct;
        double b = cat + an;
        double c = cat * an - kPrime;
        double disc = b * b - 4.0 * c;
        if (disc < 0.0) {
          disc = 0.0;
        }
        double xiEq = 0.5 * (b - Math.sqrt(disc));

        double dxi;
        if (xiEq > 0.0) {
          // Precipitation, bounded by the limiting ion.
          dxi = xiEq;
          double cap = Math.min(cat, an) - EPS;
          if (dxi > cap) {
            dxi = Math.max(cap, 0.0);
          }
        } else if (xiEq < 0.0 && m.precipitatedMolL > EPS) {
          // Redissolution, bounded by the solid present.
          dxi = xiEq;
          if (dxi < -m.precipitatedMolL) {
            dxi = -m.precipitatedMolL;
          }
        } else {
          dxi = 0.0;
        }

        if (Math.abs(dxi) > bestAbs) {
          bestAbs = Math.abs(dxi);
          bestDxi = dxi;
          best = m;
        }
      }

      if (best == null || bestAbs < convThreshold) {
        stoppedBeforeIterationLimit = true;
        break;
      }

      double step = relaxation * bestDxi;
      free[best.cation] -= step;
      free[best.anion] -= step;
      best.precipitatedMolL += step;
      if (best.precipitatedMolL < 0.0) {
        best.precipitatedMolL = 0.0;
      }
      if (free[best.cation] < 0.0) {
        free[best.cation] = 0.0;
      }
      if (free[best.anion] < 0.0) {
        free[best.anion] = 0.0;
      }
      iterationsUsed++;
    }
    iterationLimitReached = !stoppedBeforeIterationLimit && iterationsUsed >= maxIterations;

    return storeResults(minerals, free, initialFree);
  }

  private static final String[] METALS = {"Ca++", "Ba++", "Sr++"};
  private static final double GYPSUM_WATER_KG_PER_MOL = 2.0 * 0.01801528;

  /**
   * Solves fixed-pH aqueous and solid equilibria and projects the molal species onto the public per-litre results.
   *
   * @return this solver with the reactive results
   */
  private MultiMineralScaleEquilibrium solveReactiveBrine() {
    if (initialGypsumMolPerL != 0.0 || initialAnhydriteMolPerL != 0.0) {
      throw new IllegalStateException("Reactive brine mode requires an initially dissolved feed");
    }
    reactiveResult = ReactiveScaleEquilibrium.solve(sulfateBrineModel, predictor, predictor.getFixedPH(),
        initialSolventKgPerL, chlorideMolPerL, totalInorganicCarbonMolPerL);
    finalSolventKgPerL = reactiveResult.getResidualSolventKgPerL();
    finalWaterActivity = reactiveResult.getWaterActivity();
    electrolyteDataset = reactiveResult.getDatasetId();
    Map<String, Double> activities = reactiveResult.getActivities();
    for (Map.Entry<String, Double> species : reactiveResult.getSpeciesMolalities().entrySet()) {
      String name = species.getKey();
      double molality = species.getValue();
      residualFreeIons.put(name, molality * finalSolventKgPerL);
      if (molality > 0.0 && activities.containsKey(name)) {
        activityCoefficients.put(name, activities.get(name) / molality);
      }
    }
    divalentGamma = activityCoefficients.getOrDefault("Ca++", Double.NaN);
    putReactiveMineral("CaCO3", "calcite", MW_CACO3, "CO3--");
    putReactiveMineral("CaSO4", "anhydrite", MW_CASO4, "SO4--");
    putReactiveMineral("CaSO4.2H2O", "gypsum", MW_CASO4 + GYPSUM_WATER_KG_PER_MOL * 1000.0, "SO4--");
    maximumComplementarityViolation = reactiveResult.getMaximumComplementarityViolation();
    maximumIonBalanceResidualMolPerL = reactiveResult.getMaximumElementBalanceResidualMolPerL();
    iterationsUsed = reactiveResult.getIterationCount();
    solved = true;
    return this;
  }

  /**
   * Maps a candidate mineral onto the same SI and reporting-volume conventions as the other calculation routes.
   *
   * @param key mineral formula key
   * @param name common mineral name
   * @param molarMass mineral molar mass in g/mol
   * @param anion aqueous sulfate or carbonate component
   */
  private void putReactiveMineral(String key, String name, double molarMass, String anion) {
    MineralResult r = mineralInventory(key, name, reactiveResult.getSolidsMolPerL().get(key), molarMass);
    r.initialSI = reactiveResult.getInitialSaturationIndices().get(key);
    r.finalSI = reactiveResult.getFinalSaturationIndices().get(key);
    r.activityCoefficientProduct = divalentGamma * activityCoefficients.getOrDefault(anion, Double.NaN);
    r.limitingIonExhausted = r.precipitatedMolPerL > EPS
        && Math.min(residualFreeIons.getOrDefault("Ca++", 0.0), residualFreeIons.getOrDefault(anion, 0.0)) <= 10 * EPS;
    results.put(key, r);
  }

  /**
   * Converts a solid inventory on the original-litre basis to the public mass units.
   *
   * @param key formula used as the result key
   * @param mineralName common mineral name
   * @param molesPerLitre precipitated formula-unit moles per initial litre
   * @param molarMass molar mass in grams per mole
   * @return per-mineral reporting record
   */
  private MineralResult mineralInventory(String key, String mineralName, double molesPerLitre, double molarMass) {
    MineralResult result = new MineralResult();
    result.name = key;
    result.formula = mineralName;
    result.precipitatedMolPerL = molesPerLitre;
    result.precipitatedMassMgPerL = molesPerLitre * molarMass * 1000.0;
    result.precipitatedMassGrams = result.precipitatedMassMgPerL / 1000.0 * waterVolumeLitres;
    return result;
  }

  /**
   * Solves the analytical chloride/sulfate inventory with the selected electrolyte model. A bounded fraction of calcium
   * sulfate is tried as gypsum. Both endmembers can coexist only when their activity thresholds coincide.
   *
   * @return this solver with both calcium sulfate candidates and any competing sulfate phases
   */
  private MultiMineralScaleEquilibrium solveSulfateBrine() {
    if (predictor.hasNonSulfateBrineSolutes()) {
      throw new IllegalArgumentException("Electrolyte sulfate mode requires zero bicarbonate, CO2, magnesium and iron");
    }
    if (!(relaxation > 0.0 && relaxation <= 1.0) || !(convergenceThreshold > 0.0) || maxIterations < 1) {
      throw new IllegalArgumentException("Invalid sulfate equilibrium solver controls");
    }
    double[] feed = {predictor.getTotalCalciumMolPerL(), predictor.getTotalBariumMolPerL(),
        predictor.getTotalStrontiumMolPerL(), 0.0, predictor.getTotalSulphateMolPerL(), 0.0};
    ScaleBrineActivities initial = sulfateActivities(feed, initialSolventKgPerL);
    double[] totals = feed.clone();
    totals[CA] += initialGypsumMolPerL + initialAnhydriteMolPerL;
    totals[SO4] += initialGypsumMolPerL + initialAnhydriteMolPerL;
    double[] ksp = {predictor.getKspCalciumSulfateAnhydrite(), predictor.getKspBarite(), predictor.getKspCelestite()};
    double gypsumKsp = predictor.getKspGypsum();
    double fraction = initial.getWaterActivity() * initial.getWaterActivity() * ksp[CA] >= gypsumKsp ? 1.0 : 0.0;
    SulfateState state = sulfateState(feed, totals, ksp, gypsumKsp, fraction);
    double phaseDifference = state.phaseDifference(ksp[CA], gypsumKsp);
    if (totals[CA] > state.dissolved[CA] && (fraction == 1.0 ? phaseDifference < -1e-9 : phaseDifference > 1e-9)) {
      fraction = 1.0 - fraction;
      state = sulfateState(feed, totals, ksp, gypsumKsp, fraction);
      phaseDifference = state.phaseDifference(ksp[CA], gypsumKsp);
      if (fraction == 1.0 ? phaseDifference < -1e-9 : phaseDifference > 1e-9) {
        double low = 0.0;
        double high = 1.0;
        for (int i = 0; i < 36 && Math.abs(phaseDifference) > 1e-9; i++) {
          fraction = (low + high) / 2.0;
          state = sulfateState(feed, totals, ksp, gypsumKsp, fraction);
          phaseDifference = state.phaseDifference(ksp[CA], gypsumKsp);
          if (phaseDifference > 0.0) {
            low = fraction;
          } else {
            high = fraction;
          }
        }
      }
    }
    finalWaterActivity = state.activities.getWaterActivity();
    finalSolventKgPerL = state.waterKg;
    electrolyteDataset = state.activities.getDatasetId();
    if (sulfateBrineModel == ScaleBrineActivities.Model.PITZER) {
      // Initial SI and final inventories can involve different dissolved species.
      Set<String> omitted = new TreeSet<>(initial.getOmittedSourceRows());
      omitted.addAll(state.activities.getOmittedSourceRows());
      pitzerOmittedSourceRows = Collections.unmodifiableList(new ArrayList<>(omitted));
    }
    for (String ion : new String[] {"Ca++", "Ba++", "Sr++", "SO4--", "Na+", "Cl-"}) {
      if (state.activities.getActivity(ion) > 0.0) {
        activityCoefficients.put(ion, state.activities.getActivityCoefficient(ion));
      }
    }
    divalentGamma = activityCoefficients.getOrDefault("Ca++", Double.NaN);
    List<Mineral> minerals = new ArrayList<>();
    addMineral(minerals, CA, SO4, ksp[CA], MW_CASO4, "CaSO4", "anhydrite", totals, 1.0);
    addMineral(minerals, CA, SO4, gypsumKsp, MW_CASO4 + GYPSUM_WATER_KG_PER_MOL * 1000.0, "CaSO4.2H2O", "gypsum",
        totals, 1.0);
    addMineral(minerals, BA, SO4, ksp[BA], MW_BASO4, "BaSO4", "barite", totals, 1.0);
    addMineral(minerals, SR, SO4, ksp[SR], MW_SRSO4, "SrSO4", "celestite", totals, 1.0);
    for (Mineral mineral : minerals) {
      boolean gypsum = "gypsum".equals(mineral.formula);
      String cation = METALS[mineral.cation];
      double initialWater = gypsum ? initial.getWaterActivity() : 1.0;
      mineral.initialSI = Math.log10(
          initial.getActivity(cation) * initial.getActivity("SO4--") * initialWater * initialWater / mineral.ksp);
      mineral.activityCoefficientProduct = state.activities.getActivityCoefficient(cation)
          * state.activities.getActivityCoefficient("SO4--");
      double factor = (gypsum ? finalWaterActivity : 1.0) / finalSolventKgPerL;
      mineral.solventFactor = factor * factor;
      double share = mineral.cation == CA ? (gypsum ? fraction : 1.0 - fraction) : 1.0;
      mineral.precipitatedMolL = (totals[mineral.cation] - state.dissolved[mineral.cation]) * share;
    }
    return storeResults(minerals, state.dissolved, totals);
  }

  /**
   * Updates activities and solvent mass during precipitation. At fixed activities the shared sulfate balance is a
   * monotonic scalar equation. Limiting each dissolved metal by its total imposes the absent-phase inequality.
   *
   * @param feed initial dissolved mol/L
   * @param totals total mol/L including solid inventories
   * @param ksp anhydrous endmember solubility products
   * @param gypsumKsp hydrous calcium sulfate solubility product
   * @param fraction fraction of final calcium sulfate solid as gypsum
   * @return equilibrated dissolved state for the trial assemblage
   */
  private SulfateState sulfateState(double[] feed, double[] totals, double[] ksp, double gypsumKsp, double fraction) {
    double[] dissolved = feed.clone();
    // Dissolve a trace of seed before the first evaluation to define both solute coefficients in pure water.
    double start = Math.min(1e-5, initialGypsumMolPerL + initialAnhydriteMolPerL);
    dissolved[CA] += start;
    dissolved[SO4] += start;
    SulfateState state = new SulfateState(dissolved);
    int limit = Math.min(maxIterations, 256);
    for (int i = 0; i <= limit; i++) {
      state.waterKg = initialSolventKgPerL
          + GYPSUM_WATER_KG_PER_MOL * (initialGypsumMolPerL - fraction * (totals[CA] - dissolved[CA]));
      if (!(state.waterKg > 0.0)) {
        throw new IllegalArgumentException("Trial gypsum inventory exhausts the solvent");
      }
      state.activities = sulfateActivities(dissolved, state.waterKg);
      if (totals[SO4] == 0.0) {
        break;
      }
      double[] limits = ksp.clone();
      if (fraction > 0.0) {
        limits[CA] = gypsumKsp / Math.pow(state.activities.getWaterActivity(), 2);
      }
      for (int metal = 0; metal < METALS.length; metal++) {
        if (totals[metal] > 0.0) {
          limits[metal] *= state.waterKg * state.waterKg / (state.activities.getActivityCoefficient(METALS[metal])
              * state.activities.getActivityCoefficient("SO4--"));
        }
      }
      double sulfate = equilibratedSulfate(totals, limits);
      double[] target = dissolved.clone();
      double maxChange = 0.0;
      for (int metal = 0; metal < METALS.length; metal++) {
        target[metal] = Math.min(totals[metal], limits[metal] / sulfate);
        maxChange = Math.max(maxChange, Math.abs(target[metal] - dissolved[metal]));
      }
      if (maxChange <= convergenceThreshold) {
        // Remove zero stable-phase inventories exactly. Under-relaxation otherwise leaves traces of
        // transient solids behind in an undersaturated brine.
        boolean adjusted = false;
        for (int metal = 0; metal < METALS.length; metal++) {
          if (target[metal] == totals[metal] && dissolved[metal] != totals[metal]) {
            dissolved[SO4] += totals[metal] - dissolved[metal];
            dissolved[metal] = totals[metal];
            adjusted = true;
          }
        }
        if (adjusted) {
          state.waterKg = initialSolventKgPerL
              + GYPSUM_WATER_KG_PER_MOL * (initialGypsumMolPerL - fraction * (totals[CA] - dissolved[CA]));
          state.activities = sulfateActivities(dissolved, state.waterKg);
        }
        break;
      }
      if (i == limit) {
        iterationLimitReached = true;
        break;
      }
      for (int metal = 0; metal < METALS.length; metal++) {
        double step = relaxation * (target[metal] - dissolved[metal]);
        dissolved[metal] += step;
        dissolved[SO4] += step;
      }
      iterationsUsed++;
    }
    return state;
  }

  /**
   * Solves sulfate and all metal balances for the current concentration-product limits.
   *
   * @param totals total metal and sulfate amounts per litre
   * @param limits effective concentration products for the three metals
   * @return residual sulfate in mol per initial litre
   */
  private static double equilibratedSulfate(double[] totals, double[] limits) {
    double low = 0.0;
    double high = totals[SO4];
    for (int i = 0; i < 64; i++) {
      double sulfate = (low + high) * 0.5;
      double balance = sulfate - totals[SO4];
      for (int metal = 0; metal < METALS.length; metal++) {
        balance += Math.max(0.0, totals[metal] - limits[metal] / sulfate);
      }
      if (balance > 0.0) {
        high = sulfate;
      } else {
        low = sulfate;
      }
    }
    return (low + high) * 0.5;
  }

  /**
   * Evaluates the actual liquid model on a consistent solvent-mass basis.
   *
   * @param dissolved current dissolved ion amounts in mol per initial litre
   * @param waterKg kg solvent per initial litre
   * @return molality-standard ion and water activities
   */
  private ScaleBrineActivities sulfateActivities(double[] dissolved, double waterKg) {
    Map<String, Double> ions = new LinkedHashMap<>();
    for (int metal = 0; metal < METALS.length; metal++) {
      ions.put(METALS[metal], dissolved[metal] / waterKg);
    }
    ions.put("SO4--", dissolved[SO4] / waterKg);
    ions.put("Na+", predictor.getTotalSodiumMolPerL() / waterKg);
    ions.put("Cl-", chlorideMolPerL / waterKg);
    return ScaleBrineActivities.evaluate(sulfateBrineModel, predictor.getTemperatureKelvin(),
        predictor.getPressureBara(), ions);
  }

  /** Liquid state at a trial allocation between the two calcium sulfate solids. */
  private static final class SulfateState {
    final double[] dissolved;
    double waterKg;
    ScaleBrineActivities activities;

    /** @param dissolved aqueous molar inventory per initial litre */
    SulfateState(double[] dissolved) {
      this.dissolved = dissolved;
    }

    /**
     * Computes the gypsum SI minus the anhydrite SI even in a calcium-free brine.
     *
     * @param anhydriteKsp anhydrite dissolution constant
     * @param gypsumKsp gypsum dissolution constant
     * @return difference in log10 saturation index
     */
    double phaseDifference(double anhydriteKsp, double gypsumKsp) {
      return Math.log10(anhydriteKsp * Math.pow(activities.getWaterActivity(), 2) / gypsumKsp);
    }
  }

  /**
   * Reports solids, residual aqueous inventories and complementarity on the initial litre basis.
   *
   * @param minerals phase candidates
   * @param free final dissolved moles per litre
   * @param initialFree complete inventory including initial solids, in mol/L
   * @return this solver
   */
  private MultiMineralScaleEquilibrium storeResults(List<Mineral> minerals, double[] free, double[] initialFree) {
    // Store results and evaluate the pure-phase complementarity residual. USGS PHREEQC
    // treats absent equilibrium phases as inequality constraints (SI <= target) and phases
    // present in the stable assemblage as equality constraints (SI = target).
    maximumComplementarityViolation = 0.0;
    for (Mineral m : minerals) {
      double finalSI = saturationIndex(free[m.cation], free[m.anion], m.activityCoefficientProduct * m.solventFactor,
          m.ksp);
      MineralResult r = mineralInventory(m.name, m.formula, m.precipitatedMolL, m.molarMass);
      r.initialSI = m.initialSI;
      r.finalSI = finalSI;
      r.activityCoefficientProduct = m.activityCoefficientProduct;
      r.limitingIonExhausted = (free[m.cation] <= 10.0 * EPS || free[m.anion] <= 10.0 * EPS)
          && m.precipitatedMolL > EPS;
      results.put(m.name, r);

      double violation = m.precipitatedMolL > EPS ? Math.abs(finalSI) : Math.max(finalSI, 0.0);
      if (!Double.isFinite(violation)) {
        violation = Double.POSITIVE_INFINITY;
      }
      maximumComplementarityViolation = Math.max(maximumComplementarityViolation, violation);
    }

    double[] precipitatedByIon = new double[free.length];
    for (Mineral m : minerals) {
      precipitatedByIon[m.cation] += m.precipitatedMolL;
      precipitatedByIon[m.anion] += m.precipitatedMolL;
    }
    maximumIonBalanceResidualMolPerL = 0.0;
    for (int ion = 0; ion < free.length; ion++) {
      double balanceResidual = initialFree[ion] - free[ion] - precipitatedByIon[ion];
      maximumIonBalanceResidualMolPerL = Math.max(maximumIonBalanceResidualMolPerL, Math.abs(balanceResidual));
    }

    residualFreeIons.put("Ca++", free[CA]);
    residualFreeIons.put("Ba++", free[BA]);
    residualFreeIons.put("Sr++", free[SR]);
    residualFreeIons.put("Fe++", free[FE]);
    residualFreeIons.put("SO4--", free[SO4]);
    residualFreeIons.put("CO3--", free[CO3]);

    solved = true;
    return this;
  }

  /**
   * Registers a mineral if both its cation and anion are initially present.
   *
   * @param minerals target list
   * @param cation cation ion index
   * @param anion anion ion index
   * @param ksp solubility product
   * @param molarMass molar mass g/mol
   * @param name short mineral name
   * @param formula common mineral name
   * @param free free-ion vector
   */
  private void addMineral(List<Mineral> minerals, int cation, int anion, double ksp, double molarMass, String name,
      String formula, double[] free, double activityCoefficientProduct) {
    if (free[cation] <= EPS || free[anion] <= EPS || !(ksp > 0.0) || Double.isNaN(ksp)) {
      return;
    }
    Mineral m = new Mineral();
    m.cation = cation;
    m.anion = anion;
    m.ksp = ksp;
    m.molarMass = molarMass;
    m.name = name;
    m.formula = formula;
    m.activityCoefficientProduct = activityCoefficientProduct;
    minerals.add(m);
  }

  /**
   * Gets the mean activity coefficient of the two ions in a mineral.
   *
   * @param mineral formula of the mineral
   * @param gamma coefficient of the selected charge-based model
   * @return coefficient from the predictor for the default model, else the given one
   */
  private double commonGamma(String mineral, double gamma) {
    return activityModel == ActivityModel.DAVIES ? Math.sqrt(predictor.getActivityProduct(mineral)) : gamma;
  }

  private double activityProduct(PitzerScaleActivityModel pitzer, PitzerScaleActivityModel.Ion cation,
      PitzerScaleActivityModel.Ion anion, double commonDivalentGamma) {
    if (pitzer == null) {
      return commonDivalentGamma * commonDivalentGamma;
    }
    return pitzer.getActivityCoefficientProduct(cation, anion);
  }

  private double estimatePitzerIonicStrengthMolal() {
    if (!Double.isNaN(pitzerIonicStrengthMolal)) {
      return pitzerIonicStrengthMolal;
    }
    double sodiumMolPerL = predictor.getTotalSodiumMolPerL();
    if (sodiumMolPerL > 0.0) {
      return sodiumMolPerL;
    }
    return Math.max(0.0, predictor.getTotalDissolvedSolidsMgPerL() / 58440.0);
  }

  private void putPitzerActivityCoefficients(PitzerScaleActivityModel pitzer) {
    activityCoefficients.put("Na+", pitzer.getIonActivityCoefficient(PitzerScaleActivityModel.Ion.SODIUM));
    activityCoefficients.put("Cl-", pitzer.getIonActivityCoefficient(PitzerScaleActivityModel.Ion.CHLORIDE));
    activityCoefficients.put("Ca++", pitzer.getIonActivityCoefficient(PitzerScaleActivityModel.Ion.CALCIUM));
    activityCoefficients.put("Ba++", pitzer.getIonActivityCoefficient(PitzerScaleActivityModel.Ion.BARIUM));
    activityCoefficients.put("Sr++", pitzer.getIonActivityCoefficient(PitzerScaleActivityModel.Ion.STRONTIUM));
    activityCoefficients.put("Fe++", pitzer.getIonActivityCoefficient(PitzerScaleActivityModel.Ion.FERROUS));
    activityCoefficients.put("SO4--", pitzer.getIonActivityCoefficient(PitzerScaleActivityModel.Ion.SULPHATE));
    activityCoefficients.put("CO3--", pitzer.getIonActivityCoefficient(PitzerScaleActivityModel.Ion.CARBONATE));
    activityCoefficients.put("HCO3-", pitzer.getIonActivityCoefficient(PitzerScaleActivityModel.Ion.BICARBONATE));
  }

  /**
   * Computes the saturation index SI = log10(gammaCat gammaAn cCat cAn / Ksp).
   *
   * @param cCat free cation molarity
   * @param cAn free anion molarity
   * @param activityCoefficientProduct cation-anion activity-coefficient product
   * @param ksp solubility product
   * @return saturation index
   */
  private double saturationIndex(double cCat, double cAn, double activityCoefficientProduct, double ksp) {
    double iap = activityCoefficientProduct * Math.max(cCat, EPS) * Math.max(cAn, EPS);
    if (iap <= 0.0 || ksp <= 0.0) {
      return Double.NaN;
    }
    return Math.log10(iap / ksp);
  }

  /**
   * Returns the precipitated mass of a mineral in mg per litre of water.
   *
   * @param mineralName mineral name (e.g. "BaSO4")
   * @return precipitated mass in mg/L, or 0.0 if the mineral did not precipitate
   */
  public double getPrecipitatedMassMgPerL(String mineralName) {
    ensureSolved();
    MineralResult r = results.get(mineralName);
    return r == null ? 0.0 : r.precipitatedMassMgPerL;
  }

  /**
   * Returns the precipitated amount of a mineral in mol per litre of water.
   *
   * @param mineralName mineral name (e.g. "BaSO4")
   * @return precipitated amount in mol/L
   */
  public double getPrecipitatedMolPerL(String mineralName) {
    ensureSolved();
    MineralResult r = results.get(mineralName);
    return r == null ? 0.0 : r.precipitatedMolPerL;
  }

  /**
   * Returns the total precipitated scale mass across all minerals in mg per litre.
   *
   * @return total scale mass in mg/L
   */
  public double getTotalScaleMassMgPerL() {
    ensureSolved();
    double sum = 0.0;
    for (MineralResult r : results.values()) {
      sum += r.precipitatedMassMgPerL;
    }
    return sum;
  }

  /**
   * Returns the residual (equilibrated) free-ion concentration in mol/L.
   *
   * @param ion ion label (Ca++, Ba++, Sr++, Fe++, SO4--, CO3--)
   * @return residual free concentration in mol/L, or NaN if unknown
   */
  public double getResidualFreeIonMolPerL(String ion) {
    ensureSolved();
    Double v = residualFreeIons.get(ion);
    return v == null ? Double.NaN : v.doubleValue();
  }

  /**
   * Returns the per-mineral result map.
   *
   * @return map of mineral name to {@link MineralResult}
   */
  public Map<String, MineralResult> getResults() {
    ensureSolved();
    return results;
  }

  /**
   * Returns whether the equilibrium has been solved.
   *
   * @return true if {@link #solve()} completed
   */
  public boolean isSolved() {
    return solved;
  }

  /**
   * Returns the number of coordinate-descent updates used by the last solve.
   *
   * @return iteration count
   */
  public int getIterationCount() {
    ensureSolved();
    return iterationsUsed;
  }

  /**
   * Returns whether the last solve exhausted the configured iteration limit.
   *
   * <p>
   * This is an algorithmic stop diagnostic. Call {@link #getMaximumComplementarityViolation()} and
   * {@link #getMaximumIonBalanceResidualMolPerL()} to apply case-specific scientific acceptance tolerances.
   * </p>
   *
   * @return true if the solver stopped at {@code maxIterations}
   */
  public boolean hasReachedIterationLimit() {
    ensureSolved();
    return iterationLimitReached;
  }

  /**
   * Returns the maximum pure-phase complementarity violation in saturation-index units.
   *
   * <p>
   * For a mineral with precipitated solid, the violation is {@code abs(SI)}. For an absent solid, it is
   * {@code max(SI, 0)}, so undersaturation is admissible.
   * </p>
   *
   * @return maximum complementarity violation in log10 saturation-index units
   */
  public double getMaximumComplementarityViolation() {
    ensureSolved();
    return maximumComplementarityViolation;
  }

  /**
   * Returns the maximum absolute material-balance residual from precipitation.
   *
   * <p>
   * The legacy screen balances the initial free-ion pools against residual free ions and 1:1 mineral extents. The
   * reactive screen balances each analytical element across its aqueous species and solid phases.
   * </p>
   *
   * @return maximum absolute ion-balance residual in mol/L
   */
  public double getMaximumIonBalanceResidualMolPerL() {
    ensureSolved();
    return maximumIonBalanceResidualMolPerL;
  }

  /**
   * Returns the common divalent coefficient used by Davies/B-dot, or the calcium coefficient for binary Pitzer.
   *
   * @return common divalent or representative calcium activity coefficient, or NaN if not solved
   */
  public double getDivalentActivityCoefficientUsed() {
    ensureSolved();
    return divalentGamma;
  }

  /**
   * Returns the ion activity coefficients used in the last solve.
   *
   * <p>
   * Davies and B-dot return one entry named {@code divalent}; the binary Pitzer model returns coefficients for each
   * supported ion.
   * </p>
   *
   * @return copy of the activity-coefficient map
   */
  public Map<String, Double> getActivityCoefficientsUsed() {
    ensureSolved();
    return new LinkedHashMap<String, Double>(activityCoefficients);
  }

  /**
   * Identifies calculations matching the measured calcium sulfate solubility grid (25, 35, 65 and 85 Celsius, 0, 0.25
   * or 1 molal NaCl, near atmospheric pressure). Intermediate temperatures, unmatched matrices, and dilute unsaturated
   * cases carry no experimental accuracy classification.
   *
   * @return model-specific solubility evidence label
   */
  public String getCalciumSulfateEvidence() {
    ensureSolved();
    if (sulfateBrineModel == null || reactiveBrine || !results.containsKey("CaSO4")) {
      return "NOT_APPLICABLE";
    }
    double temperature = predictor.getTemperatureKelvin() - 273.15;
    double sodium = predictor.getTotalSodiumMolPerL() / finalSolventKgPerL;
    boolean measuredTemperature = temperature == 25.0 || temperature == 35.0 || temperature == 65.0
        || temperature == 85.0;
    boolean measuredSalinity = Math.min(Math.abs(sodium - 0.25), Math.min(sodium, Math.abs(sodium - 1.0))) < 0.001;
    boolean pureNaclMatrix = predictor.getTotalBariumMolPerL() == 0.0 && predictor.getTotalStrontiumMolPerL() == 0.0
        && Math.abs(predictor.getTotalCalciumMolPerL() - predictor.getTotalSulphateMolPerL()) < 1e-10
        && Math.abs(predictor.getTotalSodiumMolPerL() - chlorideMolPerL) < 1e-10;
    if (!measuredTemperature || !measuredSalinity || !pureNaclMatrix || iterationLimitReached
        || maximumComplementarityViolation > 1e-6 || Math.abs(predictor.getPressureBara() - 1.01325) > 0.02
        || results.get("CaSO4").precipitatedMolPerL + results.get("CaSO4.2H2O").precipitatedMolPerL <= EPS) {
      return "OUT_OF_DOMAIN";
    }
    return sulfateBrineModel == ScaleBrineActivities.Model.PITZER ? "PITZER_SOLUBILITY_GRID_MAX_ERROR_5_PERCENT"
        : "EOS_SOLUBILITY_GRID_MAX_ERROR_34_PERCENT";
  }

  /**
   * Reports required PHREEQC source rows omitted by the permissive full-Pitzer sulfate calculation.
   *
   * <p>
   * The list covers the supplied feed and the final aqueous state. Explicit source zeros are excluded. Absence of
   * listed gaps establishes neither parameter accuracy nor experimental qualification.
   * </p>
   *
   * @return immutable, sorted omitted rows, empty if none apply
   */
  public List<String> getPitzerOmittedSourceRows() {
    ensureSolved();
    return pitzerOmittedSourceRows;
  }

  /**
   * Reports the evidence boundary of a full-Pitzer barite or celestite result.
   *
   * @param mineral formula key, for example BaSO4 or SrSO4
   * @return qualification label, or NOT_APPLICABLE for other mineral results and routes
   */
  public String getPitzerSulfateEvidence(String mineral) {
    ensureSolved();
    if (sulfateBrineModel != ScaleBrineActivities.Model.PITZER || reactiveBrine || !results.containsKey(mineral)
        || !("BaSO4".equals(mineral) || "SrSO4".equals(mineral))) {
      return "NOT_APPLICABLE";
    }
    return pitzerOmittedSourceRows.isEmpty() ? "PITZER_BRINE_UNQUALIFIED" : "PITZER_PARAMETER_GAPS_UNQUALIFIED";
  }

  /**
   * Invalidates cached equilibrium and diagnostic state after deserialization.
   *
   * <p>
   * Older serialized objects do not contain the diagnostic fields. Requiring a lazy re-solve prevents their
   * default-zero values from being interpreted as evidence of convergence and also prevents stale cached results after
   * a version transition.
   * </p>
   *
   * @param stream serialized object input
   * @throws IOException if the object cannot be read
   * @throws ClassNotFoundException if a serialized class cannot be resolved
   */
  private void readObject(ObjectInputStream stream) throws IOException, ClassNotFoundException {
    stream.defaultReadObject();
    solved = false;
    iterationsUsed = 0;
    iterationLimitReached = false;
    maximumComplementarityViolation = Double.NaN;
    maximumIonBalanceResidualMolPerL = Double.NaN;
  }

  /**
   * Ensures the equilibrium has been solved, solving lazily if required.
   */
  private void ensureSolved() {
    if (!solved) {
      solve();
    }
  }

  /**
   * Renders absent electrolyte activity products as JSON null. Legacy reports retain their historical encoding.
   *
   * @param value numeric SI or activity coefficient
   * @return value or null for an undefined or infinite electrolyte result
   */
  private Double jsonActivityValue(double value) {
    return sulfateBrineModel != null && !Double.isFinite(value) ? null : Double.valueOf(value);
  }

  /**
   * Returns a JSON report of the coupled equilibrium result.
   *
   * @return JSON string
   */
  public String toJson() {
    ensureSolved();
    Map<String, Object> out = new LinkedHashMap<String, Object>();

    Map<String, Object> conditions = new LinkedHashMap<String, Object>();
    conditions.put("temperature_C", predictor.getTemperatureKelvin() - 273.15);
    conditions.put("pressure_bara", predictor.getPressureBara());
    conditions.put("activityModel", sulfateBrineModel == null ? activityModel.name() : sulfateBrineModel.name());
    if (sulfateBrineModel == null) {
      predictor.describeScreeningSpeciation(conditions);
      conditions.put("ionicStrength_molL", predictor.getIonicStrengthMolPerL());
      conditions.put("mineralActivityConvention",
          activityModel == ActivityModel.DAVIES ? predictor.getActivityModelName() : activityModel.name());
    } else {
      conditions.put("aqueousSpeciation", reactiveBrine ? "REACTIVE_FIXED_PH" : "FREE_CHLORIDE_SULFATE_IONS");
      conditions.put("mineralActivityConvention", electrolyteDataset);
      conditions.put("concentrationBasis", "mol/kg liquid water for activities, mol per initial litre for inventories");
      conditions.put("standardState", "1 mol/kg infinite dilution for solutes, pure liquid for water");
      conditions.put("absentActivityConvention",
          "Zero activity product gives SI of negative infinity, encoded as null");
      conditions.put("electrolyteDataset", electrolyteDataset);
      conditions.put("waterActivity", finalWaterActivity);
      conditions.put("initialSolvent_kgL", initialSolventKgPerL);
      conditions.put("residualSolvent_kgL", finalSolventKgPerL);
      conditions.put("initialGypsum_molL", initialGypsumMolPerL);
      conditions.put("initialAnhydrite_molL", initialAnhydriteMolPerL);
      conditions.put("calciumSulfateEvidence", getCalciumSulfateEvidence());
      if (sulfateBrineModel == ScaleBrineActivities.Model.PITZER && !reactiveBrine) {
        conditions.put("pitzerOmittedSourceRows", getPitzerOmittedSourceRows());
      }
    }
    if (reactiveBrine) {
      conditions.put("fixedActivityPH", predictor.getFixedPH());
      conditions.put("totalInorganicCarbon_molL", totalInorganicCarbonMolPerL);
      conditions.put("analyticalChloride_molL", chlorideMolPerL);
      conditions.put("associationActivityConvention", electrolyteDataset);
      conditions.put("limitations", reactiveResult.getLimitations());
      conditions.put("chargeResidual_eqPerL", reactiveResult.getChargeResidualEqPerL());
      out.put("initialAqueousSpecies_molKgWater", reactiveResult.getInitialSpeciesMolalities());
      out.put("finalAqueousSpecies_molKgWater", reactiveResult.getSpeciesMolalities());
    }
    conditions.put("divalentActivityCoefficient", jsonActivityValue(divalentGamma));
    conditions.put("activityCoefficients", activityCoefficients);
    if (sulfateBrineModel == null && activityModel == ActivityModel.PITZER_BINARY) {
      conditions.put("pitzerIonicStrength_molKg", estimatePitzerIonicStrengthMolal());
      conditions.put("representativeCalciumActivityCoefficient", divalentGamma);
      conditions.put("modelScope",
          "Binary Pitzer trace-ion mapping for NaCl-dominated brines; not full mixed-ion Pitzer");
    }
    conditions.put("waterVolume_L", waterVolumeLitres);
    out.put("conditions", conditions);

    Map<String, Object> mineralMap = new LinkedHashMap<String, Object>();
    List<String> unqualifiedSulfates = new ArrayList<>();
    for (MineralResult r : results.values()) {
      Map<String, Object> e = new LinkedHashMap<String, Object>();
      e.put("formula", r.formula);
      e.put("initialSI", jsonActivityValue(r.initialSI));
      e.put("finalSI", jsonActivityValue(r.finalSI));
      e.put("activityCoefficientProduct", jsonActivityValue(r.activityCoefficientProduct));
      e.put("precipitated_molL", r.precipitatedMolPerL);
      e.put("precipitated_mgL", r.precipitatedMassMgPerL);
      e.put("precipitated_g", r.precipitatedMassGrams);
      e.put("limitingIonExhausted", r.limitingIonExhausted);
      String evidence = getPitzerSulfateEvidence(r.name);
      if (!"NOT_APPLICABLE".equals(evidence)) {
        e.put("pitzerParameterEvidence", evidence);
        unqualifiedSulfates.add(r.name);
      }
      mineralMap.put(r.name, e);
    }
    out.put("minerals", mineralMap);
    if (!unqualifiedSulfates.isEmpty()) {
      String warning = "Full Pitzer " + String.join(", ", unqualifiedSulfates) + " brine results are unqualified.";
      if (!pitzerOmittedSourceRows.isEmpty()) {
        warning += " Missing PHREEQC interaction rows treated as zero: " + String.join("; ", pitzerOmittedSourceRows)
            + ".";
      }
      out.put("warnings", Collections.singletonList(warning));
    }
    out.put("totalScaleMass_mgL", getTotalScaleMassMgPerL());
    out.put("residualFreeIons_molL", residualFreeIons);

    Map<String, Object> diagnostics = new LinkedHashMap<String, Object>();
    diagnostics.put("iterationCount", iterationsUsed);
    diagnostics.put("iterationLimitReached", iterationLimitReached);
    diagnostics.put("maximumComplementarityViolation_SI", maximumComplementarityViolation);
    diagnostics.put("maximumIonBalanceResidual_molL", maximumIonBalanceResidualMolPerL);
    if (reactiveBrine) {
      diagnostics.put("maximumAqueousMassActionResidual_log10", reactiveResult.getMaximumMassActionResidual());
    }
    out.put("diagnostics", diagnostics);

    GsonBuilder builder = new GsonBuilder().setPrettyPrinting();
    Gson gson = sulfateBrineModel == null ? builder.serializeSpecialFloatingPointValues().create()
        : builder.serializeNulls().create();
    return gson.toJson(out);
  }

  /**
   * Internal mineral bookkeeping.
   */
  private static final class Mineral implements Serializable {
    private static final long serialVersionUID = 1000L;
    int cation;
    int anion;
    double ksp;
    double molarMass;
    String name;
    String formula;
    double precipitatedMolL = 0.0;
    double initialSI = Double.NaN;
    double solventFactor = 1.0;
    double activityCoefficientProduct = Double.NaN;
  }

  /**
   * Per-mineral precipitation result.
   */
  public static final class MineralResult implements Serializable {
    private static final long serialVersionUID = 1000L;

    private String name;
    private String formula;
    private double precipitatedMolPerL;
    private double precipitatedMassMgPerL;
    private double precipitatedMassGrams;
    private double initialSI;
    private double finalSI;
    private double activityCoefficientProduct;
    private boolean limitingIonExhausted;

    /**
     * Returns the mineral name.
     *
     * @return mineral name (e.g. "BaSO4")
     */
    public String getName() {
      return name;
    }

    /**
     * Returns the common mineral name.
     *
     * @return common name (e.g. "barite")
     */
    public String getFormula() {
      return formula;
    }

    /**
     * Returns the precipitated amount in mol per litre.
     *
     * @return precipitated amount in mol/L
     */
    public double getPrecipitatedMolPerL() {
      return precipitatedMolPerL;
    }

    /**
     * Returns the precipitated mass in mg per litre.
     *
     * @return precipitated mass in mg/L
     */
    public double getPrecipitatedMassMgPerL() {
      return precipitatedMassMgPerL;
    }

    /**
     * Returns the precipitated mass in grams for the configured water volume.
     *
     * @return precipitated mass in grams
     */
    public double getPrecipitatedMassGrams() {
      return precipitatedMassGrams;
    }

    /**
     * Returns the saturation index before precipitation.
     *
     * @return initial saturation index
     */
    public double getInitialSI() {
      return initialSI;
    }

    /**
     * Returns the saturation index at equilibrium (should be &asymp; 0 when solid is present, or &le; 0 when the
     * mineral did not precipitate).
     *
     * @return final saturation index
     */
    public double getFinalSI() {
      return finalSI;
    }

    /**
     * Returns the cation-anion activity-coefficient product used for this mineral.
     *
     * @return activity-coefficient product
     */
    public double getActivityCoefficientProduct() {
      return activityCoefficientProduct;
    }

    /**
     * Returns whether a limiting ion was effectively exhausted by precipitation.
     *
     * @return true if a shared ion was depleted
     */
    public boolean isLimitingIonExhausted() {
      return limitingIonExhausted;
    }
  }
}

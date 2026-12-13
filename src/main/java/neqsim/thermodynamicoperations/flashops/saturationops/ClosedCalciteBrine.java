package neqsim.thermodynamicoperations.flashops.saturationops;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import neqsim.chemicalreactions.ChemicalReactionOperations;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.util.database.NeqSimDataBase;

/**
 * Single-liquid calcite equilibrium at 298.15 K and 1 bar with a finite solid inventory and no gas exchange.
 * All inventories are moles per initial kilogram of water, not per litre of final solution.
 */
public final class ClosedCalciteBrine {
  /** Optional neutral salt additions on the same water basis as the feed. */
  public enum Salt {
    POTASSIUM_CHLORIDE, MAGNESIUM_CHLORIDE, BARIUM_CHLORIDE, STRONTIUM_CHLORIDE, SODIUM_SULFATE
  }

  private static final double SI_TOLERANCE = 1e-7;
  private final Map<Salt, Double> additions = new EnumMap<>(Salt.class);
  private final Map<String, ScaleSaltEquilibrium> minerals = new LinkedHashMap<>();
  private final double megFraction;
  private final double salt;
  private final double calcium;
  private final double bicarbonate;
  private final double carbonDioxide;
  private final double initialSolid;
  private final State initial;
  private final State endpoint;

  /**
   * Speciate an electroneutral feed and equilibrate it with calcite. Sodium and chloride counterions
   * are included automatically. Positive solid transfer denotes precipitation.
   *
   * @param salt background sodium chloride
   * @param calcium calcium chloride
   * @param bicarbonate sodium bicarbonate
   * @param carbonDioxide initially dissolved carbon dioxide
   * @param initialSolid calcite available for dissolution
   * @throws IllegalArgumentException for invalid inventories
   * @throws IllegalStateException if aqueous or mineral equilibrium cannot be established
   */
  public ClosedCalciteBrine(double salt, double calcium, double bicarbonate, double carbonDioxide, double initialSolid) {
    this(salt, calcium, bicarbonate, carbonDioxide, initialSolid, 0.0, Collections.emptyMap());
  }

  /**
   * Screen a mixed brine with MEG retained. Only calcite can exchange mass with the liquid.
   * Mixed solvent results use water-referenced activities and are not calibrated solubilities.
   *
   * @param salt sodium chloride in mol per initial kg water
   * @param calcium calcium chloride on the same basis
   * @param bicarbonate sodium bicarbonate on the same basis
   * @param carbonDioxide dissolved carbon dioxide on the same basis
   * @param initialSolid available calcite on the same basis
   * @param megFraction initial MEG mass divided by water plus MEG mass, in [0, 1)
   * @param extraSalts neutral salt additions in mol per initial kg water
   */
  public ClosedCalciteBrine(double salt, double calcium, double bicarbonate, double carbonDioxide, double initialSolid,
      double megFraction, Map<Salt, Double> extraSalts) {
    for (double input : new double[] {salt, calcium, bicarbonate, carbonDioxide, initialSolid, megFraction}) {
      if (!Double.isFinite(input) || input < 0.0) {
        throw new IllegalArgumentException("Inventories must be finite and nonnegative");
      }
    }
    if (megFraction >= 1.0 || extraSalts == null) {
      throw new IllegalArgumentException("Expected a salt map and MEG mass fraction below one");
    }
    for (Map.Entry<Salt, Double> entry : extraSalts.entrySet()) {
      Double value = entry.getValue();
      if (entry.getKey() == null || value == null || !Double.isFinite(value) || value < 0.0) {
        throw new IllegalArgumentException("Invalid salt addition: " + entry);
      }
      additions.put(entry.getKey(), value);
    }
    this.megFraction = megFraction;
    if (calcium == 0.0 || bicarbonate == 0.0 || carbonDioxide == 0.0) {
      throw new IllegalArgumentException("Positive calcium, bicarbonate and dissolved carbon dioxide required");
    }
    this.salt = salt;
    this.calcium = calcium;
    this.bicarbonate = bicarbonate;
    this.carbonDioxide = carbonDioxide;
    this.initialSolid = initialSolid;
    try (NeqSimDataBase db = new NeqSimDataBase(); ResultSet rows = db.getResultSet("SELECT * FROM compsalt")) {
      while (rows.next()) {
        ScaleSaltEquilibrium mineral = new ScaleSaltEquilibrium(rows);
        if ("CaCO3".equals(mineral.name) || "BaSO4".equals(mineral.name) || "SrSO4".equals(mineral.name)
            || "CaSO4_G".equals(mineral.name) || "CaSO4_A".equals(mineral.name)) {
          minerals.put(mineral.name, mineral);
        }
      }
    } catch (SQLException ex) {
      throw new IllegalStateException("Cannot read mineral equilibria", ex);
    }
    if (minerals.size() != 5) {
      throw new IllegalStateException("Incomplete calcite and sulfate mineral database");
    }
    initial = speciate(0.0);
    endpoint = equilibrate();
  }

  private State equilibrate() {
    if (Math.abs(initial.si) <= SI_TOLERANCE || (initial.si < 0.0 && initialSolid == 0.0)) {
      return initial;
    }
    double lower = 0.0;
    double upper = 0.0;
    if (initial.si > 0.0) {
      upper = Math.min(calcium, bicarbonate / 2.0);
    } else {
      lower = -Math.min(initialSolid, carbonDioxide + bicarbonate);
      State dissolved = speciate(lower);
      while (dissolved.si < -SI_TOLERANCE && -lower < initialSolid) {
        lower = -Math.min(initialSolid, -2.0 * lower);
        dissolved = speciate(lower);
      }
      if (dissolved.si <= SI_TOLERANCE) {
        return dissolved;
      }
    }
    for (int step = 0; step < 60; step++) {
      double extent = 0.5 * (lower + upper);
      if (extent == lower || extent == upper) {
        break;
      }
      State trial = speciate(extent);
      if (Math.abs(trial.si) <= SI_TOLERANCE) {
        return trial;
      }
      if (trial.si > 0.0) {
        lower = extent;
      } else {
        upper = extent;
      }
    }
    throw new IllegalStateException("Calcite saturation not reached within the available feed inventory");
  }

  private State speciate(double extent) {
    SystemElectrolyteCPAstatoil fluid = new SystemElectrolyteCPAstatoil(298.15, 1.0);
    fluid.setUseMolalCarbonateChemistry(true);
    // Precipitation consumes two bicarbonates and returns one carbon dioxide and one water.
    double formed = Math.max(0.0, extent);
    fluid.addComponent("water", 1.0 / 0.018015 + formed);
    if (megFraction > 0.0) {
      fluid.addComponent("MEG", megFraction / (1.0 - megFraction), "kg/sec");
    }
    double potassium = additions.getOrDefault(Salt.POTASSIUM_CHLORIDE, 0.0);
    double magnesium = additions.getOrDefault(Salt.MAGNESIUM_CHLORIDE, 0.0);
    double barium = additions.getOrDefault(Salt.BARIUM_CHLORIDE, 0.0);
    double strontium = additions.getOrDefault(Salt.STRONTIUM_CHLORIDE, 0.0);
    double sulfate = additions.getOrDefault(Salt.SODIUM_SULFATE, 0.0);
    fluid.addComponent("Na+", salt + bicarbonate + 2.0 * sulfate);
    fluid.addComponent("Cl-", salt + potassium + 2.0 * (calcium + magnesium + barium + strontium));
    addIfPresent(fluid, "K+", potassium);
    addIfPresent(fluid, "Mg++", magnesium);
    addIfPresent(fluid, "Ba++", barium);
    addIfPresent(fluid, "Sr++", strontium);
    addIfPresent(fluid, "SO4--", sulfate);
    fluid.addComponent("Ca++", calcium - extent);
    fluid.addComponent("HCO3-", bicarbonate - 2.0 * formed);
    fluid.addComponent("CO2", carbonDioxide + formed);
    if (extent < 0.0) {
      fluid.addComponent("CO3--", -extent);
    }
    fluid.chemicalReactionInit();
    fluid.setMixingRule(10);
    fluid.init(0);
    fluid.setNumberOfPhases(1);
    fluid.setPhaseType(0, PhaseType.AQUEOUS);
    fluid.init(1);
    ChemicalReactionOperations reactions = fluid.getChemicalReactionOperations();
    if (!reactions.solveChemEq(0, 0) || !reactions.solveChemEq(0, 1)) {
      throw new IllegalStateException("Carbonate speciation failed at calcite extent " + extent);
    }
    fluid.init(1);
    PhaseInterface phase = fluid.getPhase(0);
    double carbon = moles(phase, "CO2") + moles(phase, "HCO3-") + moles(phase, "CO3--");
    double ca = moles(phase, "Ca++");
    if (phase.getType() != PhaseType.AQUEOUS || !(reactions.getMaximumAbsoluteReactionLogResidual() < 1e-5)
        || !(Math.abs(reactions.getNormalizedReactivePhaseChargeResidual()) < 1e-8)
        || !(Math.abs(carbon + extent - bicarbonate - carbonDioxide) < 1e-9)
        || !(Math.abs(ca + extent - calcium) < 1e-9)) {
      throw new IllegalStateException("Unbalanced aqueous state at calcite extent " + extent);
    }
    if (megFraction > 0.0) {
      double mass = moles(phase, "MEG") * phase.getComponent("MEG").getMolarMass();
      if (!(Math.abs(mass / (1.0 + mass) - megFraction) < 1e-9)) {
        throw new IllegalStateException("MEG inventory changed during speciation");
      }
    }
    // Do not use CheckScalePotential: its historical MEG substitution changes the solvent.
    Map<String, Double> indices = new LinkedHashMap<>();
    for (ScaleSaltEquilibrium mineral : minerals.values()) {
      if (mineral.applicable(phase)) {
        double ratio = mineral.saturationRatio(phase, mineral.solubilityProduct(phase));
        if (!(ratio > 0.0) || !Double.isFinite(ratio)) {
          throw new IllegalStateException("Invalid saturation ratio for " + mineral.name);
        }
        indices.put(mineral.name, Math.log10(ratio));
      }
    }
    double pH = phase.getpH();
    if (!indices.containsKey("CaCO3") || !Double.isFinite(pH)) {
      throw new IllegalStateException("Invalid pH or calcite saturation index");
    }
    return new State(pH, indices, extent, ca, carbon);
  }

  private static void addIfPresent(SystemElectrolyteCPAstatoil fluid, String name, double amount) {
    if (amount > 0.0) {
      fluid.addComponent(name, amount);
    }
  }

  private static double moles(PhaseInterface phase, String name) {
    return phase.getComponent(name).getNumberOfMolesInPhase();
  }

  private static final class State {
    final double pH;
    final double si;
    final Map<String, Double> indices;
    final double extent;
    final double calcium;
    final double carbon;

    State(double pH, Map<String, Double> indices, double extent, double calcium, double carbon) {
      this.pH = pH;
      this.indices = Collections.unmodifiableMap(indices);
      this.si = indices.get("CaCO3");
      this.extent = extent;
      this.calcium = calcium;
      this.carbon = carbon;
    }
  }

  /** @return activity-based pH before mineral transfer */
  public double getInitialPH() {
    return initial.pH;
  }

  /** @return activity-based pH after mineral transfer */
  public double getFinalPH() {
    return endpoint.pH;
  }

  /** @return initial base-ten logarithm of the calcite saturation ratio */
  public double getInitialSaturationIndex() {
    return initial.si;
  }

  /** @return final base-ten logarithm of the calcite saturation ratio */
  public double getFinalSaturationIndex() {
    return endpoint.si;
  }

  /** @return initial log10 saturation indices by COMPSALT name, omitting absent ion pairs */
  public Map<String, Double> getInitialSaturationIndices() {
    return initial.indices;
  }

  /** @return log10 saturation indices after calcite exchange, without sulfate precipitation */
  public Map<String, Double> getFinalSaturationIndices() {
    return endpoint.indices;
  }

  /** @return net calcite formed, negative for dissolution, in mol per initial kg water */
  public double getNetCalciteMoles() {
    return endpoint.extent;
  }

  /** @return final solid inventory in mol per initial kg water */
  public double getFinalSolidMoles() {
    return initialSolid + endpoint.extent;
  }

  /** @return final dissolved calcium in mol per initial kg water */
  public double getDissolvedCalciumMoles() {
    return endpoint.calcium;
  }

  /** @return final dissolved inorganic carbon in mol per initial kg water */
  public double getDissolvedCarbonMoles() {
    return endpoint.carbon;
  }
}

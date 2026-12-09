package neqsim.pvtsimulation.flowassurance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.pvtsimulation.flowassurance.ScaleBrineActivities.Model;

/**
 * Fixed-pH inter-model comparison with independent IPhreeqc calculations and two measured brine compositions. Numerical
 * observations and provenance are documented in docs/chemistry/concentrated_brine_speciation.md.
 *
 * @author ESOL
 * @version 1.0
 */
class ReactiveScaleReferenceTest {
  private static final String FIXTURE = "/neqsim/pvtsimulation/flowassurance/reactive_scale_pitzer_reference.csv";

  /** Initial and batch-equilibration results emitted by IPhreeqc for one test brine. */
  static final class Reference {
    final Map<String, Double> feed = new LinkedHashMap<>();
    final Map<String, Double> equilibrium = new LinkedHashMap<>();
  }

  /**
   * Loads the feed and equilibrium rows of one independent calculation.
   *
   * @param name brine identifier
   * @return inputs and external references in mol/kg water (mineral amounts in mol)
   * @throws IOException when the independent fixture cannot be read
   */
  static Reference read(String name) throws IOException {
    Reference data = new Reference();
    try (BufferedReader reader = new BufferedReader(
        new InputStreamReader(Objects.requireNonNull(ReactiveScaleReferenceTest.class.getResourceAsStream(FIXTURE)),
            StandardCharsets.UTF_8))) {
      String[] columns = reader.readLine().split(",");
      String line;
      while ((line = reader.readLine()) != null) {
        String[] row = line.split(",");
        if (row[0].equals(name)) {
          Map<String, Double> stage = row[1].equals("feed") ? data.feed : data.equilibrium;
          for (int i = 2; i < row.length; i++) {
            stage.put(columns[i], Double.parseDouble(row[i]));
          }
        }
      }
    }
    assertTrue(!data.feed.isEmpty() && !data.equilibrium.isEmpty(), name);
    return data;
  }

  /**
   * Routes the aqueous analytical inventory through the public coupled scale screen.
   *
   * @param model activity model for all aqueous equilibria and solid phases
   * @param feed solution composition and state read from the reference fixture
   * @return activity-based aqueous speciation and solid inventories
   */
  static ReactiveScaleEquilibrium solve(Model model, Map<String, Double> feed) {
    ScalePredictionCalculator predictor = new ScalePredictionCalculator();
    predictor.setTemperatureCelsius(feed.get("deg_c"));
    predictor.setPressureBara(feed.get("bara"));
    predictor.setPH(feed.get("ph"));
    predictor.setSodiumConcentration(feed.get("na_in") * 22989.77);
    predictor.setMagnesiumConcentration(feed.get("mg_in") * 24305.0);
    predictor.setCalciumConcentration(feed.get("ca_in") * 40078.0);
    predictor.setSulphateConcentration(feed.get("s_in") * 96060.0);
    return new MultiMineralScaleEquilibrium(predictor)
        .setReactiveBrineModel(model, 1.0, feed.get("cl_in"), feed.get("c_in")).solve().getReactiveBrineResult();
  }

  /**
   * Checks free ions, carbonate complexes, mineral stability and final solids against an independent calculation.
   *
   * @param model activity model
   * @param name solution name in the accompanying IPhreeqc input
   * @throws IOException if the fixture is unavailable
   */
  @ParameterizedTest
  @CsvSource({"PITZER,dilute", "PITZER,saline", "PITZER,concentrated", "PITZER,zhetybai-formation",
      "PITZER,zhetybai-injection", "PITZER,zhetybai-50pct", "ELECTROLYTE_CPA,dilute", "ELECTROLYTE_CPA,saline",
      "ELECTROLYTE_CPA,concentrated", "ELECTROLYTE_CPA,zhetybai-formation", "ELECTROLYTE_CPA,zhetybai-injection",
      "ELECTROLYTE_CPA,zhetybai-50pct"})
  void comparesExternalReference(Model model, String name) throws IOException {
    Reference external = read(name);
    ReactiveScaleEquilibrium result = solve(model, external.feed);
    assertTrue(result.getMaximumElementBalanceResidualMolPerL() < 1.0e-8, name);
    assertTrue(result.getMaximumComplementarityViolation() < 1.0e-6, name);
    assertTrue(result.getMaximumMassActionResidual() < 1.0e-7, name);
    checkInventory(external.feed, result);
    Map<String, Double> initial = result.getInitialSpeciesMolalities();
    Map<String, Double> reference = external.feed;
    // Both datasets treat Ca as a free ion and sulfate association with major cations implicitly.
    assertEquals(reference.get("free_ca"), initial.get("Ca++"), 1e-11);
    assertEquals(reference.get("free_mg"), initial.get("Mg++"), reference.get("mg_in") * .002);
    assertEquals(reference.get("free_sulfate"), initial.get("SO4--"), reference.get("s_in") * .0001);
    if (model == Model.PITZER) {
      double feedTolerance = name.startsWith("zhetybai") ? .06 : .02;
      checkSpeciation(reference, initial, feedTolerance, true);
      checkSpeciation(external.equilibrium, result.getSpeciesMolalities(), .20, true);
      checkSI(reference, result.getInitialSaturationIndices());
      checkSI(external.equilibrium, result.getFinalSaturationIndices());
      Map<String, Double> solid = result.getSolidsMolPerL();
      checkSolid(external.equilibrium.get("calcite_mol"), solid.get("CaCO3"), 0.00025);
      checkSolid(external.equilibrium.get("gypsum_mol"), solid.get("CaSO4.2H2O"), 0.00001);
      checkSolid(external.equilibrium.get("anhydrite_mol"), solid.get("CaSO4"), 0.00001);
      assertEquals(external.equilibrium.get("water_kg"), result.getResidualSolventKgPerL(), 0.00015);
    } else if ("dilute".equals(name)) {
      checkSpeciation(reference, initial, .04, false);
      checkSI(reference, result.getInitialSaturationIndices());
      for (double solid : result.getSolidsMolPerL().values()) {
        assertEquals(0.0, solid, 1e-12);
      }
    } else {
      // Test the limits explicitly: sulfate-solid amounts can differ materially from IPhreeqc above 3 molal.
      assertTrue(result.getLimitations().stream().anyMatch(message -> message.startsWith("OUT_OF_DOMAIN")), name);
      assertTrue(!result.getSpeciesMolalities().containsKey("MgCO3"));
    }
  }

  /**
   * Checks independently computed aqueous amounts on the molal basis (including dilute trace species).
   *
   * @param reference external IPhreeqc row
   * @param species NeqSim free aqueous species
   * @param relative relative species tolerance
   * @param includeMagnesiumPairs true for the complete Pitzer species set
   */
  private static void checkSpeciation(Map<String, Double> reference, Map<String, Double> species, double relative,
      boolean includeMagnesiumPairs) {
    String[] keys = {"free_ca", "free_mg", "free_sulfate", "hso4", "hco3", "co3", "co2", "mgco3", "mgoh"};
    String[] names = {"Ca++", "Mg++", "SO4--", "HSO4-", "HCO3-", "CO3--", "CO2", "MgCO3", "MgOH+"};
    int count = includeMagnesiumPairs ? names.length : names.length - 2;
    for (int i = 0; i < count; i++) {
      double expected = reference.get(keys[i]);
      assertEquals(expected, species.get(names[i]), expected * relative + 1e-14, names[i]);
    }
  }

  /**
   * Compares all three mineral saturation indices, allowing for different native mineral correlations.
   *
   * @param external independent SI from the unmodified mineral database
   * @param actual mineral saturation indices
   */
  private static void checkSI(Map<String, Double> external, Map<String, Double> actual) {
    assertEquals(external.get("si_calcite"), actual.get("CaCO3"), .06);
    // At anhydrite saturation gypsum SI also inherits the between-database anhydrite log K difference.
    double gypsumTolerance = external.get("anhydrite_mol") > 0 ? .15 : .05;
    assertEquals(external.get("si_gypsum"), actual.get("CaSO4.2H2O"), gypsumTolerance);
    assertEquals(external.get("si_anhydrite"), actual.get("CaSO4"), .21);
  }

  /**
   * Requires the external solid assemblage, including exact absence at undersaturation.
   *
   * @param expected independently calculated initial-litre-basis extent
   * @param actual model extent
   * @param absolute floor for near-onset solid amounts in mol per initial litre
   */
  private static void checkSolid(double expected, double actual, double absolute) {
    if (expected == 0.0) {
      assertEquals(0.0, actual, 1e-10);
    } else {
      assertTrue(actual > 0.0);
      assertEquals(expected, actual, Math.max(absolute, .15 * expected));
    }
  }

  /**
   * Reconstructs elemental balances directly from the public water, species and solid outputs.
   *
   * @param feed independently specified initial total amounts (one litre with one kg initial solvent)
   * @param result NeqSim native calculation
   */
  private static void checkInventory(Map<String, Double> feed, ReactiveScaleEquilibrium result) {
    Map<String, Double> m = result.getSpeciesMolalities();
    Map<String, Double> solid = result.getSolidsMolPerL();
    double gypsum = solid.get("CaSO4.2H2O");
    double anhydrite = solid.get("CaSO4");
    double calcite = solid.get("CaCO3");
    double water = result.getResidualSolventKgPerL();
    double mgco3 = m.getOrDefault("MgCO3", 0.0);
    assertEquals(feed.get("ca_in"), water * m.get("Ca++") + calcite + gypsum + anhydrite, 1e-9);
    assertEquals(feed.get("s_in"), water * (m.get("SO4--") + m.get("HSO4-")) + gypsum + anhydrite, 1e-9);
    assertEquals(feed.get("mg_in"), water * (m.get("Mg++") + m.getOrDefault("MgOH+", 0.0) + mgco3), 1e-9);
    assertEquals(feed.get("c_in"), water * (m.get("CO2") + m.get("HCO3-") + m.get("CO3--") + mgco3) + calcite, 1e-9);
    assertEquals(1.0, water + 2.0 * .01801528 * gypsum, 1e-9);
  }
}

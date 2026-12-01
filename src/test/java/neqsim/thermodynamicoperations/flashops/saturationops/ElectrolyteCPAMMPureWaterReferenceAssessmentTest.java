package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * No-fit CPA-MM replay of independent pure-water CO2 solubility and hydrate references.
 *
 * <p>
 * The measured Mousavi-Chapoy-Burgass and Liu solubility rows and the pure-water Dholabhai hydrate rows are
 * reference-execution data. KCl, Table A.24 mixed-brine and saline hydrate states remain unread holdouts. The
 * comparison checks the documented ion-free CPA-MM to SRK-CPA limit; it does not select a parameter, change a
 * dielectric rule or impose a physical passband.
 * </p>
 *
 * @author OpenAI
 * @version 1.0
 */
class ElectrolyteCPAMMPureWaterReferenceAssessmentTest {
  private static final Logger logger = LogManager.getLogger(ElectrolyteCPAMMPureWaterReferenceAssessmentTest.class);
  private static final String MCB_RESOURCE = "/data/chemistry_benchmarks/co2_water_nacl_solubility_mousavi_chapoy_burgass2024.csv";
  private static final String LIU_RESOURCE = "/data/chemistry_benchmarks/co2_water_nacl_solubility_liu2021.csv";
  private static final String DHOLABHAI_RESOURCE = "/data/chemistry_benchmarks/co2_brine_hydrate_dholabhai1993_full.csv";
  private static final String OUTPUT = "target/electrolyte-cpa-mm-pure-water-reference-assessment.csv";
  private static final double WATER_MOLAR_MASS = 0.01801528;
  private static final double CO2_MOLAR_MASS = 0.0440095;
  private static final double CO2_FEED_MOLES = 10.0;
  private static final double WATER_FEED_MOLES = 1.0 / WATER_MOLAR_MASS;

  /** Retains every sourced pure-water state before asserting numerical and parity gates. */
  @Tag("slow")
  @Test
  void pureWaterReferencesReplayWithIonFreeParity() throws Exception {
    List<SolubilityReference> solubility = loadSolubilityReferences();
    List<HydrateReference> hydrate = loadHydrateReferences();
    List<String> rows = new ArrayList<String>();
    rows.add("role,source,point_id,observable_basis,temperature_K,pressure_bara,source_value,"
        + "cpa_mm_value,srk_cpa_value,cpa_mm_source_residual,srk_cpa_source_residual,"
        + "ion_free_parity_residual,cpa_mm_component_balance_residual,"
        + "srk_cpa_component_balance_residual,cpa_mm_molecular_log_fugacity_residual,"
        + "srk_cpa_molecular_log_fugacity_residual,cpa_mm_elapsed_ns,srk_cpa_elapsed_ns,"
        + "cpa_mm_phases,srk_cpa_phases,disposition");
    List<Boolean> gates = new ArrayList<Boolean>();
    try {
      for (SolubilityReference reference : solubility) {
        SolubilityResult cpaMm = calculateSolubility(reference, true);
        SolubilityResult srkCpa = calculateSolubility(reference, false);
        double cpaValue = reference.moleFractionBasis ? cpaMm.molecularMoleFraction : cpaMm.molesPerKgSolution;
        double srkValue = reference.moleFractionBasis ? srkCpa.molecularMoleFraction : srkCpa.molesPerKgSolution;
        double parity = Math.log(cpaValue / srkValue);
        boolean gate = numericalGate(cpaMm) && numericalGate(srkCpa) && Math.abs(parity) <= 1.0e-8;
        gates.add(gate);
        rows.add(String.format(Locale.ROOT,
            "REFERENCE,%s,%s,%s,%.8f,%.8f,%.12g,%.12g,%.12g,%.12g,%.12g,%.12g,"
                + "%.12g,%.12g,%.12g,%.12g,%d,%d,%s,%s,%s",
            reference.source, reference.pointId, reference.basis, reference.temperatureK, reference.pressureBara,
            reference.sourceValue, cpaValue, srkValue, Math.log(cpaValue / reference.sourceValue),
            Math.log(srkValue / reference.sourceValue), parity, cpaMm.componentBalanceResidual,
            srkCpa.componentBalanceResidual, cpaMm.molecularLogFugacityResidual, srkCpa.molecularLogFugacityResidual,
            cpaMm.elapsedNanos, srkCpa.elapsedNanos, cpaMm.phaseTypes, srkCpa.phaseTypes,
            "numerically_assessed_not_physically_qualified"));
      }
      for (HydrateReference reference : hydrate) {
        HydrateResult cpaMm = calculateHydrate(reference, true);
        HydrateResult srkCpa = calculateHydrate(reference, false);
        double parity = cpaMm.temperatureK - srkCpa.temperatureK;
        boolean gate = cpaMm.numericallyAccepted && srkCpa.numericallyAccepted && Math.abs(parity) <= 1.0e-8;
        gates.add(gate);
        rows.add(String.format(Locale.ROOT,
            "REFERENCE,DHOLABHAI_1993,%s,TEMPERATURE_K,%.8f,%.8f,%.12g,%.12g,%.12g,"
                + "%.12g,%.12g,%.12g,%.12g,%.12g,%.12g,%.12g,%d,%d,%s,%s,%s",
            reference.pointId, reference.measuredTemperatureK, reference.pressureBara, reference.measuredTemperatureK,
            cpaMm.temperatureK, srkCpa.temperatureK, cpaMm.temperatureK - reference.measuredTemperatureK,
            srkCpa.temperatureK - reference.measuredTemperatureK, parity, cpaMm.componentBalanceResidual,
            srkCpa.componentBalanceResidual, cpaMm.fluidFugacityResidual, srkCpa.fluidFugacityResidual,
            cpaMm.elapsedNanos, srkCpa.elapsedNanos, cpaMm.phaseTypes, srkCpa.phaseTypes,
            "numerically_assessed_not_physically_qualified"));
      }
    } finally {
      Files.createDirectories(Paths.get("target"));
      Files.write(Paths.get(OUTPUT), rows, StandardCharsets.UTF_8);
      for (String row : rows) {
        logger.info("CPA_MM_PURE_WATER_REFERENCE,{}", row);
      }
    }
    assertEquals(20, solubility.size());
    assertEquals(4, hydrate.size());
    assertEquals(25, rows.size());
    assertEquals(24, gates.size());
    assertTrue(gates.stream().allMatch(Boolean::booleanValue),
        "All rows are retained before numerical/parity rejection; physical accuracy has no passband");
  }

  /** Calculate one fixed-pressure pure-water solubility state. */
  private static SolubilityResult calculateSolubility(SolubilityReference reference, boolean cpaMm) {
    long start = System.nanoTime();
    SystemInterface fluid = createSystem(reference.temperatureK, reference.pressureBara, cpaMm);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    PhaseInterface waterRich = richestPhase(fluid, "water");
    PhaseInterface co2Rich = richestPhase(fluid, "CO2");
    assertTrue(waterRich != co2Rich, reference.pointId + " requires distinct fluid phases");
    double co2Moles = waterRich.getComponent("CO2").getNumberOfMolesInPhase();
    double waterMoles = waterRich.getComponent("water").getNumberOfMolesInPhase();
    double molecularX = co2Moles / (co2Moles + waterMoles);
    double solutionMass = co2Moles * CO2_MOLAR_MASS + waterMoles * WATER_MOLAR_MASS;
    double molPerKgSolution = co2Moles / solutionMass;
    double balance = componentBalanceResidual(fluid);
    double fugacity = molecularFugacityResidual(waterRich, co2Rich);
    return new SolubilityResult(molecularX, molPerKgSolution, balance, fugacity, System.nanoTime() - start,
        phaseTypes(fluid));
  }

  /** Calculate one fixed-pressure pure-water hydrate endpoint. */
  private static HydrateResult calculateHydrate(HydrateReference reference, boolean cpaMm) {
    long start = System.nanoTime();
    SystemInterface fluid = createSystem(283.15, reference.pressureBara, cpaMm);
    fluid.setHydrateCheck(true);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.hydrateFormationTemperature(278.15);
    HydrateEquilibriumDiagnostics diagnostics = ((HydrateFormationTemperatureFlash) operations.getOperation())
        .getDiagnostics();
    // isSaturatedCO2Boundary() deliberately requires the brine-only CO2 trial-distance
    // diagnostic. Ion-free pure water takes the general TPflash branch, so that quantity must
    // remain unassessed (NaN); apply the same phase, conservation and fugacity gates directly.
    boolean accepted = diagnostics.isConverged() && diagnostics.hasAqueousPhase()
        && diagnostics.hasCO2RichPhase() && Double.isNaN(diagnostics.getMinimumCo2TrialDistance())
        && Double.isFinite(fluid.getTemperature()) && diagnostics.getComponentBalanceResidual() <= 1.0e-9
        && diagnostics.getChargeResidual() <= 1.0e-10 && diagnostics.getFluidFugacityResidual() <= 1.0e-8;
    return new HydrateResult(fluid.getTemperature(), diagnostics.getComponentBalanceResidual(),
        diagnostics.getFluidFugacityResidual(), System.nanoTime() - start, phaseTypes(fluid), accepted);
  }

  /** Build the documented ion-free CPA-MM or reference SRK-CPA state. */
  private static SystemInterface createSystem(double temperatureK, double pressureBara, boolean cpaMm) {
    SystemInterface fluid = cpaMm ? new SystemElectrolyteCPAMM(temperatureK, pressureBara)
        : new SystemSrkCPAstatoil(temperatureK, pressureBara);
    fluid.addComponent("CO2", CO2_FEED_MOLES);
    fluid.addComponent("water", WATER_FEED_MOLES);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /** Require finite topology, closure and molecular fugacity equality. */
  private static boolean numericalGate(SolubilityResult result) {
    return Double.isFinite(result.molecularMoleFraction) && result.molecularMoleFraction > 0.0
        && result.molecularMoleFraction < 1.0 && Double.isFinite(result.molesPerKgSolution)
        && result.molesPerKgSolution > 0.0 && result.componentBalanceResidual <= 1.0e-10
        && result.molecularLogFugacityResidual <= 1.0e-8;
  }

  /** Return the phase richest in one named component. */
  private static PhaseInterface richestPhase(SystemInterface fluid, String component) {
    PhaseInterface selected = fluid.getPhase(0);
    for (int phase = 1; phase < fluid.getNumberOfPhases(); phase++) {
      if (fluid.getPhase(phase).getComponent(component).getx() > selected.getComponent(component).getx()) {
        selected = fluid.getPhase(phase);
      }
    }
    return selected;
  }

  /** Maximum relative component inventory residual. */
  private static double componentBalanceResidual(SystemInterface fluid) {
    double residual = 0.0;
    String[] names = {"CO2", "water"};
    double[] feed = {CO2_FEED_MOLES, WATER_FEED_MOLES};
    for (int component = 0; component < names.length; component++) {
      double recovered = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        recovered += fluid.getPhase(phase).getComponent(names[component]).getNumberOfMolesInPhase();
      }
      residual = Math.max(residual, Math.abs(recovered - feed[component]) / Math.max(1.0, feed[component]));
    }
    return residual;
  }

  /** Maximum molecular log-fugacity residual between two fluid phases. */
  private static double molecularFugacityResidual(PhaseInterface first, PhaseInterface second) {
    double residual = 0.0;
    for (String component : new String[] {"CO2", "water"}) {
      double firstValue = first.getComponent(component).getx() * first.getComponent(component).getFugacityCoefficient();
      double secondValue = second.getComponent(component).getx()
          * second.getComponent(component).getFugacityCoefficient();
      residual = Math.max(residual, Math.abs(Math.log(firstValue / secondValue)));
    }
    return residual;
  }

  /** Stable plus-separated phase topology. */
  private static String phaseTypes(SystemInterface fluid) {
    List<String> phases = new ArrayList<String>();
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      phases.add(fluid.getPhase(phase).getType().toString());
    }
    return String.join("+", phases);
  }

  /** Load eight MCB A1 and twelve Liu distilled-water solubility measurements. */
  private static List<SolubilityReference> loadSolubilityReferences() throws Exception {
    List<SolubilityReference> references = new ArrayList<SolubilityReference>();
    try (
        InputStream stream = ElectrolyteCPAMMPureWaterReferenceAssessmentTest.class.getResourceAsStream(MCB_RESOURCE)) {
      assertNotNull(stream, MCB_RESOURCE);
      try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
        String line;
        while ((line = reader.readLine()) != null) {
          if (line.startsWith("point_id") || line.trim().isEmpty()) {
            continue;
          }
          String[] fields = line.split(",", -1);
          if ("A1".equals(fields[1])) {
            references
                .add(new SolubilityReference(fields[0], "MCB_2024_A1", "MOLE_FRACTION", Double.parseDouble(fields[3]),
                    10.0 * Double.parseDouble(fields[4]), 0.01 * Double.parseDouble(fields[5]), true));
          }
        }
      }
    }
    try (
        InputStream stream = ElectrolyteCPAMMPureWaterReferenceAssessmentTest.class.getResourceAsStream(LIU_RESOURCE)) {
      assertNotNull(stream, LIU_RESOURCE);
      try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
        String line;
        while ((line = reader.readLine()) != null) {
          if (line.startsWith("point_id") || line.trim().isEmpty()) {
            continue;
          }
          String[] fields = line.split(",", -1);
          if ("DISTILLED".equals(fields[2])) {
            references.add(new SolubilityReference(fields[0], "LIU_2021_DISTILLED", "MOL_PER_KG_SOLUTION",
                Double.parseDouble(fields[5]), 10.0 * Double.parseDouble(fields[7]), Double.parseDouble(fields[8]),
                false));
          }
        }
      }
    }
    assertEquals(20, references.size());
    return references;
  }

  /** Load only the four Dholabhai pure-water hydrate endpoints. */
  private static List<HydrateReference> loadHydrateReferences() throws Exception {
    List<HydrateReference> references = new ArrayList<HydrateReference>();
    try (InputStream stream = ElectrolyteCPAMMPureWaterReferenceAssessmentTest.class
        .getResourceAsStream(DHOLABHAI_RESOURCE)) {
      assertNotNull(stream, DHOLABHAI_RESOURCE);
      try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
        String line;
        while ((line = reader.readLine()) != null) {
          if (line.startsWith("point_id") || line.trim().isEmpty()) {
            continue;
          }
          String[] fields = line.split(",", -1);
          if ("Pure-water".equals(fields[2])) {
            references.add(
                new HydrateReference(fields[0], Double.parseDouble(fields[7]), 10.0 * Double.parseDouble(fields[8])));
          }
        }
      }
    }
    assertEquals(4, references.size());
    return references;
  }

  /** One source solubility state. */
  private static final class SolubilityReference {
    private final String pointId;
    private final String source;
    private final String basis;
    private final double temperatureK;
    private final double pressureBara;
    private final double sourceValue;
    private final boolean moleFractionBasis;

    private SolubilityReference(String pointId, String source, String basis, double temperatureK, double pressureBara,
        double sourceValue, boolean moleFractionBasis) {
      this.pointId = pointId;
      this.source = source;
      this.basis = basis;
      this.temperatureK = temperatureK;
      this.pressureBara = pressureBara;
      this.sourceValue = sourceValue;
      this.moleFractionBasis = moleFractionBasis;
    }
  }

  /** One source hydrate state. */
  private static final class HydrateReference {
    private final String pointId;
    private final double measuredTemperatureK;
    private final double pressureBara;

    private HydrateReference(String pointId, double measuredTemperatureK, double pressureBara) {
      this.pointId = pointId;
      this.measuredTemperatureK = measuredTemperatureK;
      this.pressureBara = pressureBara;
    }
  }

  /** One solubility calculation. */
  private static final class SolubilityResult {
    private final double molecularMoleFraction;
    private final double molesPerKgSolution;
    private final double componentBalanceResidual;
    private final double molecularLogFugacityResidual;
    private final long elapsedNanos;
    private final String phaseTypes;

    private SolubilityResult(double molecularMoleFraction, double molesPerKgSolution, double componentBalanceResidual,
        double molecularLogFugacityResidual, long elapsedNanos, String phaseTypes) {
      this.molecularMoleFraction = molecularMoleFraction;
      this.molesPerKgSolution = molesPerKgSolution;
      this.componentBalanceResidual = componentBalanceResidual;
      this.molecularLogFugacityResidual = molecularLogFugacityResidual;
      this.elapsedNanos = elapsedNanos;
      this.phaseTypes = phaseTypes;
    }
  }

  /** One hydrate calculation. */
  private static final class HydrateResult {
    private final double temperatureK;
    private final double componentBalanceResidual;
    private final double fluidFugacityResidual;
    private final long elapsedNanos;
    private final String phaseTypes;
    private final boolean numericallyAccepted;

    private HydrateResult(double temperatureK, double componentBalanceResidual, double fluidFugacityResidual,
        long elapsedNanos, String phaseTypes, boolean numericallyAccepted) {
      this.temperatureK = temperatureK;
      this.componentBalanceResidual = componentBalanceResidual;
      this.fluidFugacityResidual = fluidFugacityResidual;
      this.elapsedNanos = elapsedNanos;
      this.phaseTypes = phaseTypes;
      this.numericallyAccepted = numericallyAccepted;
    }
  }
}

package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentHydrate;
import neqsim.thermo.component.IapwsHenryLaw;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePitzer;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Assesses the pure-water CO2 hydrate curve across the fitted Henry lower boundary.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PitzerPureWaterHydrateCurveAssessmentTest {
  private static final double WATER_MOLAR_MASS_KG_PER_MOL = 0.01801528;
  private static final String FIXTURE = "/data/chemistry_benchmarks/co2_water_hydrate_semenov2022.csv";
  private static final String OUTPUT = "target/pitzer-pure-water-hydrate-curve-assessment.csv";

  /**
   * Retains the measured curve and the current model disposition without fitting parameters.
   *
   * @throws Exception if the fixture cannot be read or the assessment cannot be retained
   */
  @Tag("slow")
  @Test
  void pureWaterCurveSeparatesDomainAndInDomainBehavior() throws Exception {
    List<Point> points = loadPoints();
    List<String> rows = new ArrayList<String>();
    rows.add("role,point_id,measured_temperature_K,measured_pressure_MPa,"
        + "reported_co2_fugacity_MPa,expanded_temperature_uncertainty_K,"
        + "expanded_pressure_uncertainty_MPa,measured_henry_status,model_temperature_K,"
        + "temperature_error_K,terminal_residual,water_activity,model_guest_fugacity_MPa,"
        + "model_co2_rich_phase,status,measured_state_water_activity,"
        + "measured_state_model_guest_fugacity_MPa,source_guest_relative_difference,"
        + "measured_state_model_residual,water_activity_log_contribution,"
        + "source_guest_hydrate_residual,guest_fugacity_log_shift,"
        + "hydrate_reference_remainder,decomposition_identity_residual,"
        + "measured_state_co2_rich_phase,guest_phase_equilibrium_residual,"
        + "component_balance_residual_mol,max_phase_composition_sum_residual,"
        + "phase_fraction_sum_residual,bulk_inventory_mutation_residual_mol,active_phase_count");

    int domainLimited = 0;
    int converged = 0;
    for (Point point : points) {
      IapwsHenryLaw.Status measuredStatus = IapwsHenryLaw.assess("CO2", point.temperatureK).getStatus();
      Result result = solve(point.pressureMPa * 10.0, point.pointId);
      assertTrue(result.componentBalanceResidualMol <= 1.0e-10, point.pointId + " component inventory");
      assertTrue(result.maxPhaseCompositionSumResidual <= 1.0e-12,
          point.pointId + " phase composition normalization");
      assertTrue(result.phaseFractionSumResidual <= 1.0e-12, point.pointId + " phase-fraction normalization");
      assertTrue(result.bulkInventoryMutationResidualMol <= 1.0e-10, point.pointId + " bulk inventory mutation");
      boolean challenge = point.role.endsWith("CHALLENGE");
      MeasuredState measured = challenge ? MeasuredState.notApplicable() : evaluateMeasuredState(point);
      if (challenge) {
        IapwsHenryLaw.Status expectedStatus = "HENRY_LOWER_BOUND_CHALLENGE".equals(point.role)
            ? IapwsHenryLaw.Status.GUIDELINE_EXTRAPOLATION
            : IapwsHenryLaw.Status.OUTSIDE_CORRELATION_DOMAIN;
        assertEquals(expectedStatus, measuredStatus, point.pointId);
        assertEquals("NO_BRACKET_IN_FITTED_RANGE", result.status, point.pointId);
        assertTrue(result.bulkInventoryMutationResidualMol <= 1.0e-12,
            point.pointId + " no-bracket exit changed the feed inventory");
        domainLimited++;
      } else {
        assertEquals(IapwsHenryLaw.Status.WITHIN_FITTED_RANGE, measuredStatus, point.pointId);
        assertEquals("CONVERGED", result.status, point.pointId);
        assertTrue(Math.abs(result.terminalResidual) < 1.0e-8, point.pointId);
        assertTrue(Math.abs(measured.sourceGuestRelativeDifference) < 0.01, point.pointId);
        assertTrue(Math.abs(measured.decompositionIdentityResidual) < 1.0e-12, point.pointId);
        assertTrue(Math.abs(measured.guestEquilibriumResidual) < 1.0e-8, point.pointId);
        if ("UPPER_PHASE_BOUNDARY_CONTROL".equals(point.role)) {
          assertTrue("GAS".equals(measured.co2RichPhase) || "OIL".equals(measured.co2RichPhase), point.pointId);
        } else {
          assertEquals("GAS", measured.co2RichPhase, point.pointId);
        }
        converged++;
      }
      rows.add(row(point, measuredStatus, result, measured));
    }

    Files.createDirectories(Paths.get("target"));
    Files.write(Paths.get(OUTPUT), rows, StandardCharsets.UTF_8);
    assertEquals(11, rows.size());
    assertEquals(3, domainLimited);
    assertEquals(7, converged);
  }

  /**
   * Formats one retained assessment row.
   *
   * @param point experimental point
   * @param measuredStatus Henry-reference status at the measured temperature
   * @param result current model result
   * @param measured measured-state contribution partition
   * @return comma-separated retained row
   */
  private static String row(Point point, IapwsHenryLaw.Status measuredStatus, Result result, MeasuredState measured) {
    double error = result.converged ? result.temperatureK - point.temperatureK : Double.NaN;
    return point.role + "," + point.pointId + "," + point.temperatureK + "," + point.pressureMPa + ","
        + point.reportedFugacityMPa + ",0.1,0.02," + measuredStatus + "," + result.temperatureK + "," + error + ","
        + result.terminalResidual + "," + result.waterActivity + "," + result.guestFugacityMPa + ","
        + result.co2RichPhase + "," + result.status + "," + measured.waterActivity + ","
        + measured.modelGuestFugacityMPa + "," + measured.sourceGuestRelativeDifference + "," + measured.modelResidual
        + "," + measured.waterActivityLogContribution + "," + measured.sourceGuestHydrateResidual + ","
        + measured.guestFugacityLogShift + "," + measured.hydrateReferenceRemainder + ","
        + measured.decompositionIdentityResidual + "," + measured.co2RichPhase + ","
        + measured.guestEquilibriumResidual + "," + result.componentBalanceResidualMol + ","
        + result.maxPhaseCompositionSumResidual + "," + result.phaseFractionSumResidual + ","
        + result.bulkInventoryMutationResidualMol + "," + result.activePhaseCount;
  }

  /**
   * Partitions the hydrate residual at one measured in-domain state without fitting the curve.
   *
   * <p>
   * The source GERG fugacity is used only as an alternate hydrate-cage input. The aqueous composition and water
   * activity remain the current Pitzer result. This separates the source-versus-model guest-fugacity effect from the
   * aqueous water-activity term; the remaining source-guest residual stays explicitly assigned to the combined hydrate
   * lattice and pure-water reference.
   * </p>
   *
   * @param point in-domain source point
   * @return measured-state contribution partition
   */
  private static MeasuredState evaluateMeasuredState(Point point) {
    SystemPitzer fluid = createFluid(point.temperatureK, point.pressureMPa * 10.0);
    fluid.setHydrateCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    PhasePitzer aqueous = aqueousPhase(fluid, point.pointId);
    PhaseInterface hydrate = fluid.getPhases()[4];
    hydrate.setTemperature(fluid.getTemperature());
    hydrate.setPressure(fluid.getPressure());
    hydrate.getComponent("water").setx(1.0);

    double modelGuestFugacityBara = aqueous.getFugacity("CO2");
    setCo2ReferenceFugacity(hydrate, modelGuestFugacityBara);
    double modelHydrateWaterFugacity = hydrateWaterFugacity(hydrate, fluid.getPressure());
    double sourceGuestFugacityBara = point.reportedFugacityMPa * 10.0;
    setCo2ReferenceFugacity(hydrate, sourceGuestFugacityBara);
    double sourceHydrateWaterFugacity = hydrateWaterFugacity(hydrate, fluid.getPressure());

    double aqueousWaterFugacity = aqueous.getFugacity("water");
    double pureWaterVaporPressure = aqueous.getComponent("water").getAntoineVaporPressure(point.temperatureK);
    double waterActivity = aqueousWaterFugacity / pureWaterVaporPressure;
    double modelResidual = Math.log(modelHydrateWaterFugacity / aqueousWaterFugacity);
    double sourceGuestResidual = Math.log(sourceHydrateWaterFugacity / aqueousWaterFugacity);
    double waterActivityContribution = -Math.log(waterActivity);
    double guestShift = sourceGuestResidual - modelResidual;
    double hydrateRemainder = Math.log(sourceHydrateWaterFugacity / pureWaterVaporPressure);
    double identity = sourceGuestResidual - waterActivityContribution - hydrateRemainder;
    double relativeGuestDifference = modelGuestFugacityBara / sourceGuestFugacityBara - 1.0;
    PhaseInterface guest = co2RichPhase(fluid, point.pointId + " measured state");
    double guestEquilibriumResidual = Math.log(modelGuestFugacityBara / guest.getFugacity("CO2"));
    for (double value : new double[] {waterActivity, modelGuestFugacityBara, modelResidual, sourceGuestResidual,
        waterActivityContribution, guestShift, hydrateRemainder, identity, relativeGuestDifference,
        guestEquilibriumResidual}) {
      assertTrue(Double.isFinite(value), point.pointId);
    }
    assertTrue(waterActivity > 0.0 && waterActivity <= 1.0, point.pointId);
    return new MeasuredState(waterActivity, modelGuestFugacityBara / 10.0, relativeGuestDifference, modelResidual,
        waterActivityContribution, sourceGuestResidual, guestShift, hydrateRemainder, identity,
        String.valueOf(guest.getType()), guestEquilibriumResidual);
  }

  /**
   * Creates the unchanged pure-water CO2 Pitzer feed.
   *
   * @param temperatureK temperature in kelvin
   * @param pressureBara absolute pressure in bara
   * @return initialized feed
   */
  private static SystemPitzer createFluid(double temperatureK, double pressureBara) {
    SystemPitzer fluid = new SystemPitzer(temperatureK, pressureBara);
    fluid.addComponent("CO2", 10.0);
    fluid.addComponent("water", 1.0 / WATER_MOLAR_MASS_KG_PER_MOL);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Finds the active Pitzer aqueous phase.
   *
   * @param fluid flashed system
   * @param context point identifier for diagnostics
   * @return active aqueous phase
   */
  private static PhasePitzer aqueousPhase(SystemPitzer fluid, String context) {
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      if (fluid.getPhase(phase) instanceof PhasePitzer) {
        return (PhasePitzer) fluid.getPhase(phase);
      }
    }
    throw new AssertionError(context + " requires an aqueous Pitzer phase");
  }

  /**
   * Sets the CO2 cage reference fugacity without changing the aqueous state.
   *
   * @param hydrate incipient hydrate phase
   * @param co2FugacityBara CO2 reference fugacity in bara
   */
  private static void setCo2ReferenceFugacity(PhaseInterface hydrate, double co2FugacityBara) {
    for (int guest = 0; guest < hydrate.getNumberOfComponents(); guest++) {
      double fugacity = "CO2".equalsIgnoreCase(hydrate.getComponent(guest).getComponentName()) ? co2FugacityBara : 0.0;
      for (int component = 0; component < hydrate.getNumberOfComponents(); component++) {
        ((ComponentHydrate) hydrate.getComponent(component)).setRefFug(guest, fugacity);
      }
    }
  }

  /**
   * Evaluates hydrate-water fugacity after the cage reference has been set.
   *
   * @param hydrate incipient hydrate phase
   * @param pressureBara absolute pressure in bara
   * @return hydrate-water fugacity in bara
   */
  private static double hydrateWaterFugacity(PhaseInterface hydrate, double pressureBara) {
    return hydrate.getComponent("water").fugcoef(hydrate) * pressureBara;
  }

  /**
   * Loads the frozen source rows.
   *
   * @return ten pure-water hydrate points
   * @throws Exception if the resource cannot be read
   */
  private static List<Point> loadPoints() throws Exception {
    InputStream stream = PitzerPureWaterHydrateCurveAssessmentTest.class.getResourceAsStream(FIXTURE);
    assertTrue(stream != null, FIXTURE);
    List<Point> points = new ArrayList<Point>();
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line = reader.readLine();
      while ((line = reader.readLine()) != null) {
        String[] fields = line.split(",", -1);
        points.add(new Point(fields[0], Double.parseDouble(fields[1]), Double.parseDouble(fields[2]),
            Double.parseDouble(fields[3]), fields[4]));
      }
    }
    assertEquals(10, points.size());
    return points;
  }

  /**
   * Solves the current Pitzer hydrate temperature at one measured pressure.
   *
   * @param pressureBara measured absolute pressure in bara
   * @param context point identifier for diagnostics
   * @return current model result or the explicit fitted-range disposition
   */
  private static Result solve(double pressureBara, String context) {
    SystemPitzer fluid = createFluid(280.0, pressureBara);
    InventorySnapshot feed = InventorySnapshot.capture(fluid);
    PitzerHydrateFlash operation = new PitzerHydrateFlash(fluid, false);
    try {
      operation.run();
      assertTrue(operation.isConverged(), context);
      PhaseInterface guest = co2RichPhase(fluid, context);
      NumericalClosure closure = NumericalClosure.evaluate(fluid, feed, context);
      return new Result(true, fluid.getTemperature(), operation.getResidual(), operation.getWaterActivity(),
          guest.getFugacity("CO2") / 10.0, String.valueOf(guest.getType()), "CONVERGED", closure);
    } catch (IllegalStateException noBracket) {
      assertTrue(noBracket.getMessage().contains("No Pitzer hydrate equilibrium bracket"), noBracket.getMessage());
      assertTrue(noBracket.getMessage().contains("274.19-323.15 K"), noBracket.getMessage());
      NumericalClosure closure = NumericalClosure.evaluate(fluid, feed, context + " no-bracket");
      return new Result(false, Double.NaN, operation.getResidual(), Double.NaN, Double.NaN, "NOT_APPLICABLE",
          "NO_BRACKET_IN_FITTED_RANGE", closure);
    }
  }

  /**
   * Original bulk component inventory before the hydrate search.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class InventorySnapshot {
    private final double[] componentMoles;

    /**
     * Creates an immutable component inventory.
     *
     * @param componentMoles bulk component amounts in moles
     */
    private InventorySnapshot(double[] componentMoles) {
      this.componentMoles = componentMoles;
    }

    /**
     * Captures the feed inventory without changing phase state.
     *
     * @param fluid hydrate-search feed
     * @return immutable feed inventory
     */
    private static InventorySnapshot capture(SystemPitzer fluid) {
      double[] componentMoles = new double[fluid.getNumberOfComponents()];
      for (int component = 0; component < componentMoles.length; component++) {
        componentMoles[component] = fluid.getComponent(component).getNumberOfmoles();
      }
      return new InventorySnapshot(componentMoles);
    }
  }

  /**
   * Material-balance and phase-normalization diagnostics retained for every solver exit.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class NumericalClosure {
    private final double componentBalanceResidualMol;
    private final double maxPhaseCompositionSumResidual;
    private final double phaseFractionSumResidual;
    private final double bulkInventoryMutationResidualMol;
    private final int activePhaseCount;

    /**
     * Creates one numerical-closure record.
     *
     * @param componentBalanceResidualMol maximum phase-summed component residual in moles
     * @param maxPhaseCompositionSumResidual maximum absolute phase composition-sum residual
     * @param phaseFractionSumResidual absolute active-phase fraction-sum residual
     * @param bulkInventoryMutationResidualMol maximum bulk inventory change in moles
     * @param activePhaseCount active phase count
     */
    private NumericalClosure(double componentBalanceResidualMol, double maxPhaseCompositionSumResidual,
        double phaseFractionSumResidual, double bulkInventoryMutationResidualMol, int activePhaseCount) {
      this.componentBalanceResidualMol = componentBalanceResidualMol;
      this.maxPhaseCompositionSumResidual = maxPhaseCompositionSumResidual;
      this.phaseFractionSumResidual = phaseFractionSumResidual;
      this.bulkInventoryMutationResidualMol = bulkInventoryMutationResidualMol;
      this.activePhaseCount = activePhaseCount;
    }

    /**
     * Evaluates closure without reinitializing or mutating the returned state.
     *
     * @param fluid state returned by the hydrate search
     * @param feed original feed inventory
     * @param context point identifier for diagnostics
     * @return numerical closure evidence
     */
    private static NumericalClosure evaluate(SystemPitzer fluid, InventorySnapshot feed, String context) {
      assertEquals(feed.componentMoles.length, fluid.getNumberOfComponents(), context + " component count");
      double maxComponentResidual = 0.0;
      double maxBulkMutation = 0.0;
      for (int component = 0; component < feed.componentMoles.length; component++) {
        double phaseMoles = 0.0;
        for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
          double amount = fluid.getPhase(phase).getComponent(component).getNumberOfMolesInPhase();
          assertTrue(Double.isFinite(amount) && amount >= -1.0e-14, context + " phase component inventory");
          phaseMoles += amount;
        }
        maxComponentResidual = Math.max(maxComponentResidual,
            Math.abs(phaseMoles - feed.componentMoles[component]));
        double bulkMoles = fluid.getComponent(component).getNumberOfmoles();
        assertTrue(Double.isFinite(bulkMoles), context + " bulk component inventory");
        maxBulkMutation = Math.max(maxBulkMutation, Math.abs(bulkMoles - feed.componentMoles[component]));
      }

      double maxCompositionResidual = 0.0;
      double betaSum = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        double compositionSum = 0.0;
        for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
          double fraction = fluid.getPhase(phase).getComponent(component).getx();
          assertTrue(Double.isFinite(fraction) && fraction >= -1.0e-14, context + " phase composition");
          compositionSum += fraction;
        }
        maxCompositionResidual = Math.max(maxCompositionResidual, Math.abs(compositionSum - 1.0));
        double beta = fluid.getBeta(phase);
        assertTrue(Double.isFinite(beta) && beta >= -1.0e-14, context + " phase fraction");
        betaSum += beta;
      }
      return new NumericalClosure(maxComponentResidual, maxCompositionResidual, Math.abs(betaSum - 1.0),
          maxBulkMutation, fluid.getNumberOfPhases());
    }
  }

  /**
   * Measured-state contribution partition for one supported source point.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class MeasuredState {
    private final double waterActivity;
    private final double modelGuestFugacityMPa;
    private final double sourceGuestRelativeDifference;
    private final double modelResidual;
    private final double waterActivityLogContribution;
    private final double sourceGuestHydrateResidual;
    private final double guestFugacityLogShift;
    private final double hydrateReferenceRemainder;
    private final double decompositionIdentityResidual;
    private final String co2RichPhase;
    private final double guestEquilibriumResidual;

    /**
     * Creates one measured-state contribution partition.
     *
     * @param waterActivity current Pitzer aqueous water activity
     * @param modelGuestFugacityMPa current aqueous CO2 fugacity in MPa
     * @param sourceGuestRelativeDifference relative model-minus-source guest fugacity
     * @param modelResidual current hydrate-to-aqueous water log-fugacity residual
     * @param waterActivityLogContribution negative logarithm of water activity
     * @param sourceGuestHydrateResidual residual after applying the source GERG guest fugacity
     * @param guestFugacityLogShift residual shift from model to source guest fugacity
     * @param hydrateReferenceRemainder source-guest hydrate residual against pure-water vapor pressure
     * @param decompositionIdentityResidual algebraic closure residual
     * @param co2RichPhase CO2-rich fluid phase type
     * @param guestEquilibriumResidual aqueous-to-CO2-rich-phase log-fugacity residual
     */
    private MeasuredState(double waterActivity, double modelGuestFugacityMPa, double sourceGuestRelativeDifference,
        double modelResidual, double waterActivityLogContribution, double sourceGuestHydrateResidual,
        double guestFugacityLogShift, double hydrateReferenceRemainder, double decompositionIdentityResidual,
        String co2RichPhase, double guestEquilibriumResidual) {
      this.waterActivity = waterActivity;
      this.modelGuestFugacityMPa = modelGuestFugacityMPa;
      this.sourceGuestRelativeDifference = sourceGuestRelativeDifference;
      this.modelResidual = modelResidual;
      this.waterActivityLogContribution = waterActivityLogContribution;
      this.sourceGuestHydrateResidual = sourceGuestHydrateResidual;
      this.guestFugacityLogShift = guestFugacityLogShift;
      this.hydrateReferenceRemainder = hydrateReferenceRemainder;
      this.decompositionIdentityResidual = decompositionIdentityResidual;
      this.co2RichPhase = co2RichPhase;
      this.guestEquilibriumResidual = guestEquilibriumResidual;
    }

    /** @return a full-width disposition for points outside the fitted aqueous reference range */
    private static MeasuredState notApplicable() {
      return new MeasuredState(Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN,
          Double.NaN, Double.NaN, "NOT_APPLICABLE", Double.NaN);
    }
  }

  /**
   * Finds the most CO2-rich nonaqueous phase.
   *
   * @param fluid converged Pitzer system
   * @param context point identifier for diagnostics
   * @return CO2-rich gas or liquid phase
   */
  private static PhaseInterface co2RichPhase(SystemPitzer fluid, String context) {
    PhaseInterface selected = null;
    double largestCo2Fraction = -1.0;
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      PhaseInterface candidate = fluid.getPhase(phase);
      if (candidate.hasComponent("CO2") && !(candidate instanceof PhasePitzer)
          && candidate.getComponent("CO2").getx() > largestCo2Fraction) {
        selected = candidate;
        largestCo2Fraction = candidate.getComponent("CO2").getx();
      }
    }
    if (selected == null) {
      throw new AssertionError(context + " requires a CO2-rich guest phase");
    }
    return selected;
  }

  /** Current-model result for one source pressure. */
  private static final class Result {
    private final boolean converged;
    private final double temperatureK;
    private final double terminalResidual;
    private final double waterActivity;
    private final double guestFugacityMPa;
    private final String co2RichPhase;
    private final String status;
    private final double componentBalanceResidualMol;
    private final double maxPhaseCompositionSumResidual;
    private final double phaseFractionSumResidual;
    private final double bulkInventoryMutationResidualMol;
    private final int activePhaseCount;

    /**
     * Creates one retained result.
     *
     * @param converged whether the hydrate solver found a root
     * @param temperatureK model temperature in kelvin
     * @param terminalResidual terminal logarithmic water-fugacity residual
     * @param waterActivity model aqueous water activity
     * @param guestFugacityMPa model CO2-rich-phase fugacity in MPa
     * @param co2RichPhase model CO2-rich phase type
     * @param status solver disposition
     * @param closure component-inventory and phase-normalization evidence
     */
    private Result(boolean converged, double temperatureK, double terminalResidual, double waterActivity,
        double guestFugacityMPa, String co2RichPhase, String status, NumericalClosure closure) {
      this.converged = converged;
      this.temperatureK = temperatureK;
      this.terminalResidual = terminalResidual;
      this.waterActivity = waterActivity;
      this.guestFugacityMPa = guestFugacityMPa;
      this.co2RichPhase = co2RichPhase;
      this.status = status;
      this.componentBalanceResidualMol = closure.componentBalanceResidualMol;
      this.maxPhaseCompositionSumResidual = closure.maxPhaseCompositionSumResidual;
      this.phaseFractionSumResidual = closure.phaseFractionSumResidual;
      this.bulkInventoryMutationResidualMol = closure.bulkInventoryMutationResidualMol;
      this.activePhaseCount = closure.activePhaseCount;
    }
  }

  /** Frozen source point and its predeclared assessment role. */
  private static final class Point {
    private final String pointId;
    private final double temperatureK;
    private final double pressureMPa;
    private final double reportedFugacityMPa;
    private final String role;

    /**
     * Creates one source point.
     *
     * @param pointId source point identifier
     * @param temperatureK measured temperature in kelvin
     * @param pressureMPa measured absolute pressure in MPa
     * @param reportedFugacityMPa source-calculated CO2 fugacity in MPa
     * @param role predeclared assessment role
     */
    private Point(String pointId, double temperatureK, double pressureMPa, double reportedFugacityMPa, String role) {
      this.pointId = pointId;
      this.temperatureK = temperatureK;
      this.pressureMPa = pressureMPa;
      this.reportedFugacityMPa = reportedFugacityMPa;
      this.role = role;
    }
  }
}

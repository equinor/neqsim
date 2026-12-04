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
import neqsim.thermo.component.IapwsHenryLaw;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePitzer;
import neqsim.thermo.system.SystemPitzer;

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
        + "model_co2_rich_phase,status");

    int domainLimited = 0;
    int converged = 0;
    for (Point point : points) {
      IapwsHenryLaw.Status measuredStatus = IapwsHenryLaw.assess("CO2", point.temperatureK).getStatus();
      Result result = solve(point.pressureMPa * 10.0, point.pointId);
      boolean challenge = point.role.endsWith("CHALLENGE");
      if (challenge) {
        IapwsHenryLaw.Status expectedStatus = "HENRY_LOWER_BOUND_CHALLENGE".equals(point.role)
            ? IapwsHenryLaw.Status.GUIDELINE_EXTRAPOLATION
            : IapwsHenryLaw.Status.OUTSIDE_CORRELATION_DOMAIN;
        assertEquals(expectedStatus, measuredStatus, point.pointId);
        assertEquals("NO_BRACKET_IN_FITTED_RANGE", result.status, point.pointId);
        domainLimited++;
      } else {
        assertEquals(IapwsHenryLaw.Status.WITHIN_FITTED_RANGE, measuredStatus, point.pointId);
        assertEquals("CONVERGED", result.status, point.pointId);
        assertTrue(Math.abs(result.terminalResidual) < 1.0e-8, point.pointId);
        converged++;
      }
      rows.add(row(point, measuredStatus, result));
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
   * @return comma-separated retained row
   */
  private static String row(Point point, IapwsHenryLaw.Status measuredStatus, Result result) {
    double error = result.converged ? result.temperatureK - point.temperatureK : Double.NaN;
    return point.role + "," + point.pointId + "," + point.temperatureK + "," + point.pressureMPa + ","
        + point.reportedFugacityMPa + ",0.1,0.02," + measuredStatus + "," + result.temperatureK + "," + error + ","
        + result.terminalResidual + "," + result.waterActivity + "," + result.guestFugacityMPa + ","
        + result.co2RichPhase + "," + result.status;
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
    SystemPitzer fluid = new SystemPitzer(280.0, pressureBara);
    fluid.addComponent("CO2", 10.0);
    fluid.addComponent("water", 1.0 / WATER_MOLAR_MASS_KG_PER_MOL);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    PitzerHydrateFlash operation = new PitzerHydrateFlash(fluid, false);
    try {
      operation.run();
      assertTrue(operation.isConverged(), context);
      PhaseInterface guest = co2RichPhase(fluid, context);
      return new Result(true, fluid.getTemperature(), operation.getResidual(), operation.getWaterActivity(),
          guest.getFugacity("CO2") / 10.0, String.valueOf(guest.getType()), "CONVERGED");
    } catch (IllegalStateException noBracket) {
      assertTrue(noBracket.getMessage().contains("No Pitzer hydrate equilibrium bracket"), noBracket.getMessage());
      assertTrue(noBracket.getMessage().contains("274.19-323.15 K"), noBracket.getMessage());
      return new Result(false, Double.NaN, operation.getResidual(), Double.NaN, Double.NaN, "NOT_APPLICABLE",
          "NO_BRACKET_IN_FITTED_RANGE");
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
     */
    private Result(boolean converged, double temperatureK, double terminalResidual, double waterActivity,
        double guestFugacityMPa, String co2RichPhase, String status) {
      this.converged = converged;
      this.temperatureK = temperatureK;
      this.terminalResidual = terminalResidual;
      this.waterActivity = waterActivity;
      this.guestFugacityMPa = guestFugacityMPa;
      this.co2RichPhase = co2RichPhase;
      this.status = status;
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

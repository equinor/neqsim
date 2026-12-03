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
import neqsim.thermo.system.SystemPitzer;

/**
 * Retains the independently measured CO2-water lower quadruple point as a
 * supercooled-domain holdout.
 */
class PitzerPureWaterFourPhaseReferenceAssessmentTest {
  private static final double WATER_MOLAR_MASS_KG_PER_MOL = 0.01801528;
  private static final String FIXTURE =
      "/data/chemistry_benchmarks/co2_water_four_phase_q1_melnikov2023.csv";
  private static final String OUTPUT =
      "target/pitzer-pure-water-four-phase-reference-assessment.csv";

  @Tag("slow")
  @Test
  void directQ1RunsRemainSeparatedFromTheCurrentPitzerDomain() throws Exception {
    List<Point> points = loadPoints();
    List<String> rows = new ArrayList<String>();
    rows.add(
        "family,run_id,pressure_bara,measured_temperature_K,"
            + "temperature_standard_deviation_K,pressure_standard_deviation_MPa,"
            + "combined_temperature_uncertainty_K,combined_pressure_uncertainty_MPa,"
            + "measured_henry_status,model_temperature_K,terminal_residual,status");

    double temperatureSum = 0.0;
    double pressureSum = 0.0;
    int domainLimited = 0;
    for (Point point : points) {
      temperatureSum += point.temperatureK;
      pressureSum += point.pressureMPa;
      Result result = solve(point.pressureMPa * 10.0);
      IapwsHenryLaw.Status status =
          IapwsHenryLaw.assess("CO2", point.temperatureK).getStatus();
      assertEquals(IapwsHenryLaw.Status.OUTSIDE_CORRELATION_DOMAIN, status);
      assertEquals("NO_BRACKET_IN_FITTED_RANGE", result.status);
      rows.add(
          row(
              "DIRECT_Q1_RUN",
              point.runId,
              point.pressureMPa * 10.0,
              point.temperatureK,
              point.temperatureStandardDeviationK,
              point.pressureStandardDeviationMPa,
              Double.NaN,
              Double.NaN,
              status,
              result));
      domainLimited++;
    }

    double meanTemperature = temperatureSum / points.size();
    double meanPressure = pressureSum / points.size();
    assertEquals(271.60, meanTemperature, 1.0e-12);
    assertEquals(1.044, meanPressure, 5.0e-4);

    Result meanResult = solve(10.44);
    IapwsHenryLaw.Status meanStatus =
        IapwsHenryLaw.assess("CO2", 271.60).getStatus();
    assertEquals(IapwsHenryLaw.Status.OUTSIDE_CORRELATION_DOMAIN, meanStatus);
    assertEquals("NO_BRACKET_IN_FITTED_RANGE", meanResult.status);
    rows.add(
        row(
            "SOURCE_AVERAGE_Q1_HOLDOUT",
            "AVERAGE",
            10.44,
            271.60,
            0.006,
            0.002,
            0.023,
            0.021,
            meanStatus,
            meanResult));
    domainLimited++;

    Files.createDirectories(Paths.get("target"));
    Files.write(Paths.get(OUTPUT), rows, StandardCharsets.UTF_8);
    assertEquals(8, rows.size());
    assertEquals(7, domainLimited);
  }

  private static String row(
      String family,
      String runId,
      double pressureBara,
      double measuredTemperatureK,
      double temperatureStandardDeviationK,
      double pressureStandardDeviationMPa,
      double combinedTemperatureUncertaintyK,
      double combinedPressureUncertaintyMPa,
      IapwsHenryLaw.Status measuredStatus,
      Result result) {
    return family
        + ","
        + runId
        + ","
        + pressureBara
        + ","
        + measuredTemperatureK
        + ","
        + temperatureStandardDeviationK
        + ","
        + pressureStandardDeviationMPa
        + ","
        + combinedTemperatureUncertaintyK
        + ","
        + combinedPressureUncertaintyMPa
        + ","
        + measuredStatus
        + ","
        + result.temperatureK
        + ","
        + result.terminalResidual
        + ","
        + result.status;
  }

  private static List<Point> loadPoints() throws Exception {
    InputStream stream =
        PitzerPureWaterFourPhaseReferenceAssessmentTest.class.getResourceAsStream(
            FIXTURE);
    assertTrue(stream != null, FIXTURE);
    List<Point> points = new ArrayList<Point>();
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line = reader.readLine();
      while ((line = reader.readLine()) != null) {
        String[] fields = line.split(",", -1);
        points.add(
            new Point(
                fields[0],
                Double.parseDouble(fields[1]),
                Double.parseDouble(fields[2]),
                Double.parseDouble(fields[3]),
                Double.parseDouble(fields[4])));
      }
    }
    assertEquals(6, points.size());
    return points;
  }

  private static Result solve(double pressureBara) {
    SystemPitzer fluid = new SystemPitzer(280.0, pressureBara);
    fluid.addComponent("CO2", 10.0);
    fluid.addComponent("water", 1.0 / WATER_MOLAR_MASS_KG_PER_MOL);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    PitzerHydrateFlash operation = new PitzerHydrateFlash(fluid, false);
    try {
      operation.run();
      assertTrue(operation.isConverged());
      return new Result(fluid.getTemperature(), operation.getResidual(), "CONVERGED");
    } catch (IllegalStateException noBracket) {
      assertTrue(
          noBracket.getMessage().contains("No Pitzer hydrate equilibrium bracket"),
          noBracket.getMessage());
      assertTrue(noBracket.getMessage().contains("274.19-323.15 K"), noBracket.getMessage());
      return new Result(
          Double.NaN, operation.getResidual(), "NO_BRACKET_IN_FITTED_RANGE");
    }
  }

  private static final class Result {
    private final double temperatureK;
    private final double terminalResidual;
    private final String status;

    private Result(double temperatureK, double terminalResidual, String status) {
      this.temperatureK = temperatureK;
      this.terminalResidual = terminalResidual;
      this.status = status;
    }
  }

  private static final class Point {
    private final String runId;
    private final double temperatureK;
    private final double pressureMPa;
    private final double temperatureStandardDeviationK;
    private final double pressureStandardDeviationMPa;

    private Point(
        String runId,
        double temperatureK,
        double pressureMPa,
        double temperatureStandardDeviationK,
        double pressureStandardDeviationMPa) {
      this.runId = runId;
      this.temperatureK = temperatureK;
      this.pressureMPa = pressureMPa;
      this.temperatureStandardDeviationK = temperatureStandardDeviationK;
      this.pressureStandardDeviationMPa = pressureStandardDeviationMPa;
    }
  }
}

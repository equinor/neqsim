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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.IapwsHenryLaw;
import neqsim.thermo.system.SystemPitzer;

/** Diagnoses the fitted-domain boundary for the retained Dholabhai K10/K15 hydrate endpoints. */
class PitzerKClHydrateDomainAssessmentTest {
  private static final double WATER_MOLAR_MASS_KG_PER_MOL = 0.01801528;
  private static final double KCL_MOLAR_MASS_KG_PER_MOL = 0.0745513;
  private static final String FIXTURE = "/data/chemistry_benchmarks/co2_kcl_hydrate_dholabhai1993.csv";
  private static final String OUTPUT = "target/pitzer-kcl-hydrate-domain-assessment.csv";

  @Tag("slow")
  @Test
  void lowPressureEndpointsRemainSeparatedFromQualifiedDomain() throws Exception {
    List<Point> points = loadEndpoints();
    List<String> rows = new ArrayList<String>();
    rows.add("family,point_id,salt_weight_percent,pressure_bara,measured_temperature_K,measured_henry_status,"
        + "model_temperature_K,terminal_residual,status");
    int domainLimited = 0;
    int convergedKcl = 0;
    for (Point point : points) {
      Result kcl = solve(point.saltWeightPercent, point.pressureBara);
      IapwsHenryLaw.Status measuredStatus = IapwsHenryLaw.assess("CO2", point.measuredTemperatureK).getStatus();
      rows.add(row("DHOLABHAI_KCL_HOLDOUT", point.id, point.saltWeightPercent, point.pressureBara,
          point.measuredTemperatureK, measuredStatus, kcl));
      if (measuredStatus == IapwsHenryLaw.Status.OUTSIDE_CORRELATION_DOMAIN) {
        assertEquals("NO_BRACKET_IN_FITTED_RANGE", kcl.status);
        domainLimited++;
      } else {
        assertEquals("CONVERGED", kcl.status);
        convergedKcl++;
      }

      Result pureWater = solve(0.0, point.pressureBara);
      rows.add(row("MATCHING_PRESSURE_PURE_WATER_CONTROL", point.id + "-PURE", 0.0, point.pressureBara, Double.NaN,
          null, pureWater));
    }
    Files.createDirectories(Paths.get("target"));
    Files.write(Paths.get(OUTPUT), rows, StandardCharsets.UTF_8);
    assertEquals(9, rows.size());
    assertEquals(2, domainLimited);
    assertEquals(2, convergedKcl);
  }

  private static String row(String family, String id, double saltWeightPercent, double pressureBara,
      double measuredTemperature, IapwsHenryLaw.Status measuredStatus, Result result) {
    return family + "," + id + "," + saltWeightPercent + "," + pressureBara + "," + measuredTemperature + ","
        + (measuredStatus == null ? "NOT_APPLICABLE" : measuredStatus) + "," + result.temperatureK + ","
        + result.terminalResidual + "," + result.status;
  }

  private static List<Point> loadEndpoints() throws Exception {
    InputStream stream = PitzerKClHydrateDomainAssessmentTest.class.getResourceAsStream(FIXTURE);
    assertTrue(stream != null, FIXTURE);
    List<Point> points = new ArrayList<Point>();
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line = reader.readLine();
      while ((line = reader.readLine()) != null) {
        String[] fields = line.split(",", -1);
        if (Boolean.parseBoolean(fields[5])) {
          points.add(new Point(fields[0], Double.parseDouble(fields[1]), 10.0 * Double.parseDouble(fields[2]),
              Double.parseDouble(fields[3])));
        }
      }
    }
    assertEquals(4, points.size());
    return points;
  }

  private static Result solve(double saltWeightPercent, double pressureBara) {
    SystemPitzer fluid = new SystemPitzer(280.0, pressureBara);
    fluid.addComponent("CO2", 10.0);
    fluid.addComponent("water", 1.0 / WATER_MOLAR_MASS_KG_PER_MOL);
    if (saltWeightPercent > 0.0) {
      double molality = saltWeightPercent / (100.0 - saltWeightPercent) / KCL_MOLAR_MASS_KG_PER_MOL;
      fluid.addComponent("K+", molality);
      fluid.addComponent("Cl-", molality);
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    if (saltWeightPercent > 0.0) {
      Map<String, Double> zeta = new LinkedHashMap<String, Double>();
      zeta.put("K+", 0.0);
      fluid.applyPhreeqcCo2ChlorideParameters(zeta);
    }
    PitzerHydrateFlash operation = new PitzerHydrateFlash(fluid, false);
    try {
      operation.run();
      assertTrue(operation.isConverged());
      return new Result(fluid.getTemperature(), operation.getResidual(), "CONVERGED");
    } catch (IllegalStateException noBracket) {
      assertTrue(noBracket.getMessage().contains("No Pitzer hydrate equilibrium bracket"), noBracket.getMessage());
      assertTrue(noBracket.getMessage().contains("274.19-323.15 K"), noBracket.getMessage());
      return new Result(Double.NaN, operation.getResidual(), "NO_BRACKET_IN_FITTED_RANGE");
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
    private final String id;
    private final double saltWeightPercent;
    private final double pressureBara;
    private final double measuredTemperatureK;

    private Point(String id, double saltWeightPercent, double pressureBara, double measuredTemperatureK) {
      this.id = id;
      this.saltWeightPercent = saltWeightPercent;
      this.pressureBara = pressureBara;
      this.measuredTemperatureK = measuredTemperatureK;
    }
  }
}

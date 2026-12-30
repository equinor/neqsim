package neqsim.process.safety.release;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** EOS evolution, conservation, refinement and process integration for transient line packing. */
class RealGasPipeDecompressionTest extends neqsim.NeqSimTest {

  private static SystemInterface gas(double pressureBar) {
    SystemInterface fluid = new SystemSrkEos(300.0, pressureBar);
    fluid.addComponent("methane", 0.88);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("nitrogen", 0.04);
    fluid.setMixingRule("classic");
    return fluid;
  }

  private static RealGasPipeDecompression pipe(int cells) {
    return new RealGasPipeDecompression("real-linepack", gas(80.0), 40.0, 0.15, 1.0, 101325.0, 0.01, cells, 0.35);
  }

  private static RealGasPipeDecompression vesselPipe(double vesselVolumeM3, int cells, double cfl) {
    return new RealGasPipeDecompression("real-vessel-linepack", gas(80.0), 40.0, 0.15, 1.0, 101325.0, 0.01,
        vesselVolumeM3, cells, cfl);
  }

  private static RealGasPipeDecompression heatedPipe(double heatTransferCoefficientWPerM2K, double externalTemperatureK,
      int cells, double cfl) {
    return new RealGasPipeDecompression("real-heated-linepack", gas(80.0), 40.0, 0.15, 1.0, 101325.0, 0.01, 0.20,
        heatTransferCoefficientWPerM2K, externalTemperatureK, cells, cfl);
  }

  private static RealGasPipeDecompression capacitiveWallPipe(int cells, double cfl) {
    RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
        .capacitive(80.0, 35.0, 45000.0, 330.0, 360.0);
    return new RealGasPipeDecompression("real-capacitive-wall-linepack", gas(80.0), 40.0, 0.15, 1.0, 101325.0, 0.01,
        0.20, boundary, cells, cfl);
  }

  private static RealGasPipeDecompression materialWallPipe(int cells, double cfl) {
    RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalLumpedWall(0.15, 0.01, 7850.0, 500.0, 45.0, 80.0, 35.0, 330.0, 360.0);
    return new RealGasPipeDecompression("real-material-wall-linepack", gas(80.0), 40.0, 0.15, 1.0, 101325.0, 0.01, 0.20,
        boundary, cells, cfl);
  }

  private static RealGasPipeDecompression radialWallPipe(int cells, double cfl) {
    RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalTwoNodeWall(0.15, 0.01, 7850.0, 500.0, 45.0, 80.0, 35.0, 330.0, 360.0);
    return new RealGasPipeDecompression("real-radial-wall-linepack", gas(80.0), 40.0, 0.15, 1.0, 101325.0, 0.01, 0.20,
        boundary, cells, cfl);
  }

  private static RealGasPipeDecompression radialWallPipe(int radialNodes, int cells, double cfl) {
    RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalRadialWall(0.15, 0.01, 7850.0, 500.0, 45.0, 80.0, 35.0, 330.0, 360.0, radialNodes);
    return new RealGasPipeDecompression("real-multi-node-radial-wall-linepack", gas(80.0), 40.0, 0.15, 1.0, 101325.0,
        0.01, 0.20, boundary, cells, cfl);
  }

  private static RealGasPipeDecompression predictiveFilmWallPipe(int cells, double cfl) {
    RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalTwoNodeWallWithPredictiveGasFilm(0.005, 0.001, 7850.0, 500.0, 45.0, 35.0, 330.0, 360.0);
    return new RealGasPipeDecompression("real-predictive-film-linepack", gas(20.0), 4.0, 0.005, 1.0, 101325.0, 0.01,
        0.005, boundary, cells, cfl);
  }

  private static RealGasPipeDecompression predictiveAmbientFilmWallPipe(int cells, double cfl) {
    RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalTwoNodeWallWithPredictiveGasAndAmbientFilms(0.005, 0.001, 7850.0, 500.0, 45.0, 1.177, 5.0, 1.846e-5,
            0.0263, 1007.0, 300.0, 330.0, 300.0);
    return new RealGasPipeDecompression("real-predictive-ambient-film-linepack", gas(20.0), 4.0, 0.005, 1.0, 101325.0,
        0.01, 0.005, boundary, cells, cfl);
  }

  private static RealGasPipeDecompression predictiveNaturalConvectionWallPipe(int cells, double cfl) {
    RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalTwoNodeWallWithPredictiveGasAndNaturalConvection(0.005, 0.001, 7850.0, 500.0, 45.0, 1.177, 1.846e-5,
            0.0263, 1007.0, 1.0 / 300.0, 300.0, 330.0, 300.0);
    return new RealGasPipeDecompression("real-predictive-natural-convection-linepack", gas(20.0), 4.0, 0.005, 1.0,
        101325.0, 0.01, 0.005, boundary, cells, cfl);
  }

  private static RealGasPipeDecompression predictiveMixedConvectionWallPipe(int cells, double cfl) {
    RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalTwoNodeWallWithPredictiveGasAndMixedConvection(0.005, 0.001, 7850.0, 500.0, 45.0, 1.177, 5.0,
            1.846e-5, 0.0263, 1007.0, 1.0 / 300.0, 300.0, 330.0, 300.0);
    return new RealGasPipeDecompression("real-predictive-mixed-convection-linepack", gas(20.0), 4.0, 0.005, 1.0,
        101325.0, 0.01, 0.005, boundary, cells, cfl);
  }

  private static RealGasPipeDecompression diffuseGrayRadiationWallPipe(int cells, double cfl) {
    return diffuseGrayRadiationWallPipe(cells, cfl, 1.0, 300.0);
  }

  private static RealGasPipeDecompression diffuseGrayRadiationWallPipe(int cells, double cfl, double viewFactor,
      double surroundingsTemperatureK) {
    RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalTwoNodeWallWithPredictiveGasAndNaturalConvection(0.005, 0.001, 7850.0, 500.0, 45.0, 1.177, 1.846e-5,
            0.0263, 1007.0, 1.0 / 300.0, 300.0, 330.0, 300.0)
        .withDiffuseGrayRadiation(0.8, viewFactor, surroundingsTemperatureK);
    return new RealGasPipeDecompression("real-diffuse-gray-radiation-linepack", gas(20.0), 4.0, 0.005, 1.0, 101325.0,
        0.01, 0.005, boundary, cells, cfl);
  }

  private static RealGasPipeDecompression insulatedWallPipe(int cells, double cfl) {
    RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalTwoNodeWall(0.005, 0.001, 7850.0, 500.0, 45.0, 80.0, 10.0, 330.0, 300.0)
        .withDiffuseGrayRadiation(0.8, 0.35, 315.0).withCylindricalInsulation(0.003, 0.04);
    return new RealGasPipeDecompression("real-insulated-wall-linepack", gas(20.0), 4.0, 0.005, 1.0, 101325.0, 0.01,
        0.005, boundary, cells, cfl);
  }

  private static RealGasPipeDecompression capacitiveInsulatedWallPipe(int cells, double cfl) {
    RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalTwoNodeWall(0.005, 0.001, 7850.0, 500.0, 45.0, 80.0, 10.0, 330.0, 300.0)
        .withDiffuseGrayRadiation(0.8, 0.35, 315.0)
        .withCapacitiveCylindricalInsulation(0.003, 0.04, 120.0, 1000.0, 330.0);
    return new RealGasPipeDecompression("real-capacitive-insulated-wall-linepack", gas(20.0), 4.0, 0.005, 1.0, 101325.0,
        0.01, 0.005, boundary, cells, cfl);
  }

  private static RealGasPipeDecompression radialInsulatedWallPipe(int radialNodes, int cells, double cfl) {
    return radialInsulatedWallPipe(radialNodes, cells, cfl, 0.0);
  }

  private static RealGasPipeDecompression radialInsulatedWallPipe(int radialNodes, int cells, double cfl,
      double contactResistanceM2KPerW) {
    RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalTwoNodeWall(0.005, 0.001, 7850.0, 500.0, 45.0, 80.0, 10.0, 330.0, 300.0)
        .withDiffuseGrayRadiation(0.8, 0.35, 315.0).withRadiallyDiscretizedCylindricalInsulation(0.003, 0.04, 120.0,
            1000.0, 330.0, radialNodes, contactResistanceM2KPerW);
    return new RealGasPipeDecompression("real-radial-insulated-wall-linepack", gas(20.0), 4.0, 0.005, 1.0, 101325.0,
        0.01, 0.005, boundary, cells, cfl);
  }

  private static RealGasPipeDecompression radialGradientInsulatedWallPipe(int radialNodes, int cells, double cfl) {
    RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalTwoNodeWall(0.005, 0.001, 7850.0, 500.0, 45.0, 80.0, 10.0, 360.0, 300.0)
        .withDiffuseGrayRadiation(0.8, 0.35, 315.0)
        .withRadiallyDiscretizedCylindricalInsulation(0.003, 0.04, 120.0, 1000.0, 330.0, radialNodes);
    return new RealGasPipeDecompression("real-radial-gradient-insulated-wall-linepack", gas(20.0), 4.0, 0.005, 1.0,
        101325.0, 0.01, 0.005, boundary, cells, cfl);
  }

  private static RealGasPipeDecompression predictiveInsulatedAmbientWallPipe(int mode, boolean capacitive, int cells,
      double cfl) {
    RealGasPipeDecompression.WallThermalBoundary boundary;
    if (mode == 0) {
      boundary = RealGasPipeDecompression.WallThermalBoundary.cylindricalTwoNodeWallWithPredictiveGasAndAmbientFilms(
          0.005, 0.001, 7850.0, 500.0, 45.0, 1.177, 5.0, 1.846e-5, 0.0263, 1007.0, 300.0, 330.0, 300.0);
    } else if (mode == 1) {
      boundary = RealGasPipeDecompression.WallThermalBoundary
          .cylindricalTwoNodeWallWithPredictiveGasAndNaturalConvection(0.005, 0.001, 7850.0, 500.0, 45.0, 1.177,
              1.846e-5, 0.0263, 1007.0, 1.0 / 300.0, 300.0, 330.0, 300.0);
    } else {
      boundary = RealGasPipeDecompression.WallThermalBoundary.cylindricalTwoNodeWallWithPredictiveGasAndMixedConvection(
          0.005, 0.001, 7850.0, 500.0, 45.0, 1.177, 5.0, 1.846e-5, 0.0263, 1007.0, 1.0 / 300.0, 300.0, 330.0, 300.0);
    }
    boundary = capacitive ? boundary.withCapacitiveCylindricalInsulation(0.003, 0.04, 120.0, 1000.0, 330.0)
        : boundary.withCylindricalInsulation(0.003, 0.04);
    return new RealGasPipeDecompression("real-predictive-insulated-ambient-wall-linepack", gas(20.0), 4.0, 0.005, 1.0,
        101325.0, 0.01, 0.005, boundary, cells, cfl);
  }

  private static double expectedInsulatedForcedCoefficientWPerM2K() {
    double diameterM = 0.013;
    double reynolds = 1.177 * 5.0 * diameterM / 1.846e-5;
    double prandtl = 1007.0 * 1.846e-5 / 0.0263;
    double nusselt = 0.3 + 0.62 * Math.sqrt(reynolds) * Math.pow(prandtl, 1.0 / 3.0)
        / Math.pow(1.0 + Math.pow(0.4 / prandtl, 2.0 / 3.0), 1.0 / 4.0)
        * Math.pow(1.0 + Math.pow(reynolds / 282000.0, 5.0 / 8.0), 4.0 / 5.0);
    return nusselt * 0.0263 / diameterM;
  }

  private static double expectedInsulatedNaturalCoefficientWPerM2K(double surfaceTemperatureK) {
    double diameterM = 0.013;
    double densityKgPerM3 = 1.177;
    double viscosityPaS = 1.846e-5;
    double conductivityWPerMK = 0.0263;
    double heatCapacityJPerKgK = 1007.0;
    double prandtl = heatCapacityJPerKgK * viscosityPaS / conductivityWPerMK;
    double kinematicViscosity = viscosityPaS / densityKgPerM3;
    double thermalDiffusivity = conductivityWPerMK / (densityKgPerM3 * heatCapacityJPerKgK);
    double rayleigh = 9.80665 / 300.0 * Math.abs(surfaceTemperatureK - 300.0) * diameterM * diameterM * diameterM
        / (kinematicViscosity * thermalDiffusivity);
    double nusselt = Math.pow(0.60
        + 0.387 * Math.pow(rayleigh, 1.0 / 6.0) / Math.pow(1.0 + Math.pow(0.559 / prandtl, 9.0 / 16.0), 8.0 / 27.0),
        2.0);
    return nusselt * conductivityWPerMK / diameterM;
  }

  @Test
  void eosStateEvolutionConservesMassEnergyAndComposition() {
    RealGasPipeDecompression pipe = pipe(12);
    double[] composition = pipe.getComponentMassFractions();
    double initialExitTemperature = pipe.getTemperatureProfileK()[11];
    pipe.runTransient(0.02, UUID.randomUUID());
    assertTrue(pipe.getReleasedMassKg() > 0.0);
    assertEquals(pipe.getInitialMassKg(), pipe.getRemainingMassKg() + pipe.getReleasedMassKg(),
        pipe.getInitialMassKg() * 3.0e-10);
    assertEquals(pipe.getInitialEnergyJ(), pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ(),
        Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
    assertArrayEquals(composition, pipe.getComponentMassFractions(), 0.0);
    assertNotEquals(initialExitTemperature, pipe.getTemperatureProfileK()[11], 1.0e-6);
    assertEquals("real-gas-pipe-decompression", pipe.getReleaseResult().getModelId());
    assertTrue(pipe.getReleaseResult().getMassFlowRateKgS() > 0.0);
  }

  /** Counts recovery work on this fluid and its private solver clones. */
  private static final class CountingGas extends SystemSrkEos {
    private static final long serialVersionUID = 1L;
    private final AtomicInteger clones = new AtomicInteger();

    private CountingGas() {
      super(300.0, 20.0);
    }

    @Override
    public CountingGas clone() {
      clones.incrementAndGet();
      return (CountingGas) super.clone();
    }
  }

  @Test
  void committedProfilesAreDefensiveAndReadableWithoutAnotherFlash() {
    CountingGas fluid = new CountingGas();
    fluid.addComponent("methane", 0.88);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("nitrogen", 0.04);
    fluid.setMixingRule("classic");
    RealGasPipeDecompression.WallThermalBoundary wall = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalTwoNodeWallWithPredictiveGasFilm(0.005, 0.001, 7850.0, 500.0, 45.0, 35.0, 330.0, 360.0);
    RealGasPipeDecompression pipe = new RealGasPipeDecompression("profiles", fluid, 4.0, 0.005, 1.0, 101325.0, 0.01,
        0.005, wall, 8, 0.35);
    pipe.runTransient(0.001, UUID.randomUUID());

    int beforeReads = fluid.clones.get();
    double[] pressure = pipe.getPressureProfilePa();
    double[] temperature = pipe.getTemperatureProfileK();
    double[] film = pipe.getInternalGasFilmCoefficientProfileWPerM2K();
    Map<String, String> provenance = pipe.getReleaseProvenance();
    assertEquals(beforeReads, fluid.clones.get());
    assertNotEquals(pressure[0], pressure[pressure.length - 1]);

    // A serialized copy independently recovers the profiles from the committed conservative arrays.
    RealGasPipeDecompression copy = (RealGasPipeDecompression) pipe.copy();
    assertArrayEquals(pressure, copy.getPressureProfilePa(), 0.0);
    assertArrayEquals(temperature, copy.getTemperatureProfileK(), 0.0);
    assertArrayEquals(film, copy.getInternalGasFilmCoefficientProfileWPerM2K(), 0.0);
    assertEquals(provenance, copy.getReleaseProvenance());
    pressure[0] = temperature[0] = film[0] = Double.NaN;
    assertTrue(Double.isFinite(pipe.getPressureProfilePa()[0]));
    assertTrue(Double.isFinite(pipe.getTemperatureProfileK()[0]));
    assertTrue(Double.isFinite(pipe.getInternalGasFilmCoefficientProfileWPerM2K()[0]));
  }

  @Test
  void prescribedOpeningRampIsConservativeAndFailsClosedAfterStart() {
    RealGasPipeDecompression pipe = pipe(12);
    RealGasPipeDecompression.ReleaseOpeningProfile profile = RealGasPipeDecompression.ReleaseOpeningProfile
        .linearRamp(0.02, 0.04);
    pipe.setReleaseOpeningProfile(profile);
    assertEquals(0.0, pipe.getReleaseOpeningFraction(), 0.0);
    assertEquals(0.0, pipe.getReleaseResult().getMassFlowRateKgS(), 0.0);

    pipe.runTransient(0.01, UUID.randomUUID());
    assertEquals(0.0, pipe.getReleasedMassKg(), 0.0);
    assertEquals(0.0, pipe.getReleaseResult().getMassFlowRateKgS(), 0.0);

    pipe.runTransient(0.02, UUID.randomUUID());
    assertEquals(0.25, pipe.getReleaseOpeningFraction(), 1.0e-12);
    assertTrue(pipe.getReleasedMassKg() > 0.0);
    assertTrue(pipe.getReleaseResult().getMassFlowRateKgS() > 0.0);

    pipe.runTransient(0.04, UUID.randomUUID());
    assertEquals(1.0, pipe.getReleaseOpeningFraction(), 0.0);
    assertEquals(pipe.getInitialMassKg(), pipe.getRemainingMassKg() + pipe.getReleasedMassKg(),
        pipe.getInitialMassKg() * 3.0e-10);
    assertEquals(pipe.getInitialEnergyJ(), pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ(),
        Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
    Map<String, String> provenance = pipe.getReleaseProvenance();
    assertEquals("DELAYED_LINEAR_AREA_RAMP", provenance.get("releaseOpeningProfile"));
    assertEquals("1.0", provenance.get("releaseOpeningFraction"));
    assertThrows(IllegalStateException.class,
        () -> pipe.setReleaseOpeningProfile(RealGasPipeDecompression.ReleaseOpeningProfile.instantaneous()));
    assertThrows(IllegalArgumentException.class,
        () -> RealGasPipeDecompression.ReleaseOpeningProfile.linearRamp(-1.0, 0.1));
    assertThrows(IllegalArgumentException.class,
        () -> RealGasPipeDecompression.ReleaseOpeningProfile.linearRamp(0.0, 0.0));
  }

  @Test
  void diluteLimitTracksPerfectGasFiniteVolumeBoundary() {
    SystemInterface dilute = gas(1.3);
    RealGasPipeDecompression real = new RealGasPipeDecompression("real", dilute, 20.0, 0.1, 1.0, 101325.0, 0.0, 12,
        0.35);
    IdealGasPipeDecompression ideal = new IdealGasPipeDecompression("ideal", dilute, 20.0, 0.1, 1.0, 101325.0, 0.0, 12,
        0.35);
    real.runTransient(0.01, UUID.randomUUID());
    ideal.runTransient(0.01, UUID.randomUUID());
    double relativeMassDifference = Math.abs(real.getReleasedMassKg() - ideal.getReleasedMassKg())
        / ideal.getReleasedMassKg();
    assertTrue(relativeMassDifference < 0.04, "dilute mass difference=" + relativeMassDifference);
  }

  @Test
  void spatialRefinementBoundsDischargeAndRetainsFiniteWaveFront() throws Exception {
    double[] released = new double[3];
    double[] closedPressure = new double[3];
    int[] cells = new int[] {8, 12, 16};
    for (int i = 0; i < cells.length; i++) {
      RealGasPipeDecompression pipe = pipe(cells[i]);
      pipe.runTransient(0.02, UUID.randomUUID());
      released[i] = pipe.getReleasedMassKg();
      closedPressure[i] = pipe.getPressureProfilePa()[0];
    }
    StringBuilder receipt = new StringBuilder("cells,released_mass_kg,closed_end_pressure_Pa\n");
    for (int i = 0; i < cells.length; i++) {
      receipt.append(cells[i]).append(',').append(released[i]).append(',').append(closedPressure[i]).append('\n');
    }
    write("source-term-benchmarks", "real-gas-pipe-decompression-refinement.csv", receipt.toString());
    assertTrue(released[0] > released[1] && released[1] > released[2], receipt.toString());
    assertTrue((released[0] - released[2]) / released[2] < 0.06, receipt.toString());
    assertEquals(closedPressure[0], closedPressure[1], closedPressure[0] * 1.0e-10, receipt.toString());
    assertEquals(closedPressure[1], closedPressure[2], closedPressure[1] * 1.0e-10, receipt.toString());
  }

  @Test
  void finiteUpstreamVesselFeedsPipeAndClosesCombinedMassAndEnergy() {
    RealGasPipeDecompression pipe = vesselPipe(0.20, 12, 0.30);
    double initialVesselMass = pipe.getUpstreamVesselMassKg();
    double initialPipeMass = pipe.getRemainingPipeMassKg();
    pipe.runTransient(0.20, UUID.randomUUID());

    assertTrue(pipe.hasFiniteUpstreamVessel());
    assertEquals(0.20, pipe.getUpstreamVesselVolumeM3(), 0.0);
    assertTrue(pipe.getUpstreamVesselMassKg() < initialVesselMass);
    assertTrue(pipe.getRemainingPipeMassKg() < initialPipeMass);
    assertTrue(pipe.getReleasedMassKg() > 0.0);
    assertEquals(pipe.getInitialMassKg(), pipe.getRemainingMassKg() + pipe.getReleasedMassKg(),
        pipe.getInitialMassKg() * 3.0e-10);
    assertEquals(pipe.getInitialEnergyJ(), pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ(),
        Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
    SystemInterface snapshot = pipe.getUpstreamVesselFluid();
    assertNotNull(snapshot);
    double pressure = snapshot.getPressure("Pa");
    snapshot.setPressure(1.0, "bara");
    assertEquals(pressure, pipe.getUpstreamVesselFluid().getPressure("Pa"), pressure * 1.0e-12);
  }

  @Tag("slow")
  @Test
  void upstreamVesselCflRefinementAndNearbyVolumesRemainPhysical() throws Exception {
    double[] cfls = new double[] {0.45, 0.30, 0.20};
    double[] released = new double[cfls.length];
    double[] vesselPressure = new double[cfls.length];
    StringBuilder receipt = new StringBuilder("cfl,released_mass_kg,vessel_pressure_Pa\n");
    for (int i = 0; i < cfls.length; i++) {
      RealGasPipeDecompression pipe = vesselPipe(0.20, 12, cfls[i]);
      pipe.runTransient(0.20, UUID.randomUUID());
      released[i] = pipe.getReleasedMassKg();
      vesselPressure[i] = pipe.getUpstreamVesselFluid().getPressure("Pa");
      receipt.append(cfls[i]).append(',').append(released[i]).append(',').append(vesselPressure[i]).append('\n');
    }
    assertTrue(Math.abs(released[2] - released[1]) < Math.abs(released[1] - released[0]), receipt.toString());
    assertTrue(Math.abs(vesselPressure[2] - vesselPressure[1]) < Math.abs(vesselPressure[1] - vesselPressure[0]),
        receipt.toString());
    write("source-term-benchmarks", "real-gas-vessel-pipe-cfl-refinement.csv", receipt.toString());

    double previousPressure = 0.0;
    for (double volume : new double[] {0.10, 0.20, 0.40}) {
      RealGasPipeDecompression pipe = vesselPipe(volume, 12, 0.30);
      pipe.runTransient(0.20, UUID.randomUUID());
      double pressure = pipe.getUpstreamVesselFluid().getPressure("Pa");
      assertTrue(pressure > previousPressure);
      previousPressure = pressure;
    }
  }

  @Test
  void upstreamVesselFramesAreSchemaValidForBothProcessContainers() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = vesselPipe(0.20, 8, 0.30);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-vessel-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-vessel-linepack");
      } else {
        session = new SourceTermSession("real-vessel-linepack", process);
        session.addInventorySource("rupture", "real-vessel-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.20).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("COUPLED_1D_REAL_GAS_VESSEL_PIPE_DECOMPRESSION", provenance.get("releaseBasis").getAsString());
      assertEquals("RIGID_ADIABATIC_WELL_MIXED_GAS_VESSEL", provenance.get("upstreamBoundary").getAsString());
      assertEquals(0.20, provenance.get("upstreamVesselVolumeM3").getAsDouble(), 0.0);
      write("source-term-contract-fixtures", "real-gas-vessel-pipe-" + useModel + ".json", frame.toJson());
    }
  }

  @Test
  void distributedWallHeatClosesEnergyAndRetainsPhysicalDirection() {
    RealGasPipeDecompression heated = heatedPipe(50.0, 360.0, 12, 0.30);
    RealGasPipeDecompression adiabatic = vesselPipe(0.20, 12, 0.30);
    RealGasPipeDecompression cooled = heatedPipe(50.0, 250.0, 12, 0.30);
    heated.runTransient(0.20, UUID.randomUUID());
    adiabatic.runTransient(0.20, UUID.randomUUID());
    cooled.runTransient(0.20, UUID.randomUUID());

    assertTrue(heated.hasDistributedWallHeatTransfer());
    assertFalse(adiabatic.hasDistributedWallHeatTransfer());
    assertTrue(heated.getCumulativeHeatTransferJ() > 0.0);
    assertTrue(cooled.getCumulativeHeatTransferJ() < 0.0);
    assertTrue(mean(heated.getTemperatureProfileK()) > mean(adiabatic.getTemperatureProfileK()));
    assertTrue(mean(adiabatic.getTemperatureProfileK()) > mean(cooled.getTemperatureProfileK()));
    assertEquals(heated.getInitialEnergyJ() + heated.getCumulativeHeatTransferJ(),
        heated.getRemainingEnergyJ() + heated.getReleasedEnergyJ(), Math.abs(heated.getInitialEnergyJ()) * 3.0e-10);
    assertEquals(cooled.getInitialEnergyJ() + cooled.getCumulativeHeatTransferJ(),
        cooled.getRemainingEnergyJ() + cooled.getReleasedEnergyJ(), Math.abs(cooled.getInitialEnergyJ()) * 3.0e-10);
  }

  @Test
  void distributedWallHeatCflRefinementAndZeroCoefficientIdentity() throws Exception {
    RealGasPipeDecompression legacy = vesselPipe(0.20, 12, 0.30);
    RealGasPipeDecompression explicitAdiabatic = heatedPipe(0.0, 0.0, 12, 0.30);
    UUID legacyId = UUID.randomUUID();
    legacy.runTransient(0.20, legacyId);
    explicitAdiabatic.runTransient(0.20, legacyId);
    assertEquals(legacy.getReleasedMassKg(), explicitAdiabatic.getReleasedMassKg(), 0.0);
    assertEquals(legacy.getReleasedEnergyJ(), explicitAdiabatic.getReleasedEnergyJ(), 0.0);
    assertArrayEquals(legacy.getTemperatureProfileK(), explicitAdiabatic.getTemperatureProfileK(), 0.0);

    double[] cfls = new double[] {0.45, 0.30, 0.20};
    double[] heat = new double[cfls.length];
    double[] meanTemperature = new double[cfls.length];
    StringBuilder receipt = new StringBuilder("cfl,heat_transfer_J,mean_temperature_K\n");
    for (int i = 0; i < cfls.length; i++) {
      RealGasPipeDecompression pipe = heatedPipe(50.0, 360.0, 12, cfls[i]);
      pipe.runTransient(0.20, UUID.randomUUID());
      heat[i] = pipe.getCumulativeHeatTransferJ();
      meanTemperature[i] = mean(pipe.getTemperatureProfileK());
      receipt.append(cfls[i]).append(',').append(heat[i]).append(',').append(meanTemperature[i]).append('\n');
    }
    assertTrue(Math.abs(heat[2] - heat[1]) < Math.abs(heat[1] - heat[0]), receipt.toString());
    assertTrue(Math.abs(meanTemperature[2] - meanTemperature[1]) < Math.abs(meanTemperature[1] - meanTemperature[0]),
        receipt.toString());
    write("source-term-benchmarks", "real-gas-pipe-heat-cfl-refinement.csv", receipt.toString());
  }

  @Test
  void distributedWallHeatFramesAreSchemaValidForBothProcessContainers() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = heatedPipe(50.0, 360.0, 8, 0.30);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-heated-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-heated-linepack");
      } else {
        session = new SourceTermSession("real-heated-linepack", process);
        session.addInventorySource("rupture", "real-heated-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.20).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("CONSTANT_U_FIXED_EXTERNAL_TEMPERATURE", provenance.get("pipeHeatTransferBoundary").getAsString());
      assertEquals(50.0, provenance.get("pipeHeatTransferCoefficientWPerM2K").getAsDouble(), 0.0);
      assertEquals(360.0, provenance.get("pipeExternalTemperatureK").getAsDouble(), 0.0);
      assertTrue(provenance.get("cumulativePipeHeatTransferJ").getAsDouble() > 0.0);
      write("source-term-contract-fixtures", "real-gas-heated-pipe-" + useModel + ".json", frame.toJson());
    }
  }

  @Test
  void finiteCapacitanceWallClosesCombinedEnergyAndRetainsHeatDirections() {
    RealGasPipeDecompression pipe = capacitiveWallPipe(12, 0.30);
    RealGasPipeDecompression adiabatic = vesselPipe(0.20, 12, 0.30);
    double initialWallEnergy = pipe.getWallStoredEnergyJ();
    double initialWallTemperature = mean(pipe.getWallTemperatureProfileK());
    pipe.runTransient(0.20, UUID.randomUUID());
    adiabatic.runTransient(0.20, UUID.randomUUID());

    assertTrue(pipe.hasFiniteWallThermalCapacitance());
    assertTrue(pipe.getCumulativeHeatTransferJ() > 0.0);
    assertTrue(pipe.getCumulativeGasWallHeatTransferJ() > 0.0);
    assertTrue(pipe.getWallStoredEnergyJ() < initialWallEnergy);
    assertTrue(mean(pipe.getTemperatureProfileK()) > mean(adiabatic.getTemperatureProfileK()));
    assertTrue(mean(pipe.getWallTemperatureProfileK()) < initialWallTemperature);
    assertEquals(pipe.getInitialEnergyJ() + pipe.getCumulativeHeatTransferJ(),
        pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ(), Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
  }

  @Test
  void finiteCapacitanceWallCflRefinementIsConvergent() throws Exception {
    double[] cfls = new double[] {0.45, 0.30, 0.20};
    double[] environmentHeat = new double[cfls.length];
    double[] wallTemperature = new double[cfls.length];
    StringBuilder receipt = new StringBuilder("cfl,environment_heat_J,mean_wall_temperature_K\n");
    for (int i = 0; i < cfls.length; i++) {
      RealGasPipeDecompression pipe = capacitiveWallPipe(12, cfls[i]);
      pipe.runTransient(0.20, UUID.randomUUID());
      environmentHeat[i] = pipe.getCumulativeHeatTransferJ();
      wallTemperature[i] = mean(pipe.getWallTemperatureProfileK());
      receipt.append(cfls[i]).append(',').append(environmentHeat[i]).append(',').append(wallTemperature[i])
          .append('\n');
    }
    assertTrue(Math.abs(environmentHeat[2] - environmentHeat[1]) < Math.abs(environmentHeat[1] - environmentHeat[0]),
        receipt.toString());
    assertTrue(Math.abs(wallTemperature[2] - wallTemperature[1]) < Math.abs(wallTemperature[1] - wallTemperature[0]),
        receipt.toString());
    write("source-term-benchmarks", "real-gas-pipe-capacitive-wall-cfl-refinement.csv", receipt.toString());
  }

  @Test
  void finiteCapacitanceWallFramesAreSchemaValidForBothProcessContainers() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = capacitiveWallPipe(8, 0.30);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-capacitive-wall-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-capacitive-wall-linepack");
      } else {
        session = new SourceTermSession("real-capacitive-wall-linepack", process);
        session.addInventorySource("rupture", "real-capacitive-wall-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.20).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("FINITE_CAPACITANCE_WALL_FIXED_ENVIRONMENT",
          provenance.get("pipeHeatTransferBoundary").getAsString());
      assertEquals(45000.0, provenance.get("pipeWallArealHeatCapacityJPerM2K").getAsDouble(), 0.0);
      assertTrue(provenance.get("cumulativePipeGasWallHeatTransferJ").getAsDouble() > 0.0);
      write("source-term-contract-fixtures", "real-gas-capacitive-wall-pipe-" + useModel + ".json", frame.toJson());
    }
  }

  @Test
  void cylindricalMaterialWallDerivesGeometryAndClosesEnergyUnderRefinement() throws Exception {
    double[] cfls = new double[] {0.45, 0.30, 0.20};
    double[] environmentHeat = new double[cfls.length];
    double[] wallTemperature = new double[cfls.length];
    StringBuilder receipt = new StringBuilder("cfl,environment_heat_J,mean_wall_temperature_K,energy_residual_J\n");
    for (int i = 0; i < cfls.length; i++) {
      RealGasPipeDecompression pipe = materialWallPipe(12, cfls[i]);
      Map<String, String> provenance = pipe.getReleaseProvenance();
      assertEquals(0.17, Double.parseDouble(provenance.get("pipeWallOuterDiameterM")), 1.0e-15);
      assertEquals(80.0 * 0.15 / 0.17, Double.parseDouble(provenance.get("pipeHeatTransferCoefficientWPerM2K")),
          1.0e-12);
      assertEquals(7850.0 * 500.0 * (0.17 * 0.17 - 0.15 * 0.15) / (4.0 * 0.17),
          Double.parseDouble(provenance.get("pipeWallArealHeatCapacityJPerM2K")), 1.0e-9);
      assertEquals(80.0 * 0.005 / 45.0, Double.parseDouble(provenance.get("pipeWallLumpedBiotNumber")), 1.0e-15);
      assertEquals(Math.PI * 0.17 * 40.0, Double.parseDouble(provenance.get("pipeExternalAreaM2")), 1.0e-12);

      pipe.runTransient(0.20, UUID.randomUUID());
      environmentHeat[i] = pipe.getCumulativeHeatTransferJ();
      wallTemperature[i] = mean(pipe.getWallTemperatureProfileK());
      double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      receipt.append(cfls[i]).append(',').append(environmentHeat[i]).append(',').append(wallTemperature[i]).append(',')
          .append(residual).append('\n');
    }
    assertTrue(Math.abs(environmentHeat[2] - environmentHeat[1]) < Math.abs(environmentHeat[1] - environmentHeat[0]),
        receipt.toString());
    assertTrue(Math.abs(wallTemperature[2] - wallTemperature[1]) < Math.abs(wallTemperature[1] - wallTemperature[0]),
        receipt.toString());
    write("source-term-benchmarks", "real-gas-pipe-material-wall-cfl-refinement.csv", receipt.toString());
  }

  @Test
  void cylindricalMaterialWallFramesAreSchemaValidForBothProcessContainers() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = materialWallPipe(8, 0.30);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-material-wall-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-material-wall-linepack");
      } else {
        session = new SourceTermSession("real-material-wall-linepack", process);
        session.addInventorySource("rupture", "real-material-wall-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.20).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("CYLINDRICAL_LUMPED_MATERIAL_WALL_FIXED_ENVIRONMENT",
          provenance.get("pipeHeatTransferBoundary").getAsString());
      assertEquals(7850.0, provenance.get("pipeWallDensityKgPerM3").getAsDouble(), 0.0);
      assertEquals(0.1, provenance.get("pipeWallLumpedBiotLimit").getAsDouble(), 0.0);
      assertTrue(provenance.get("pipeWallLumpedBiotNumber").getAsDouble() < 0.1);
      write("source-term-contract-fixtures", "real-gas-material-wall-pipe-" + useModel + ".json", frame.toJson());
    }
  }

  @Test
  void cylindricalTwoNodeWallClosesEnergyAndConvergesWithPhysicalRadialDirection() throws Exception {
    double[] cfls = new double[] {0.45, 0.30, 0.20};
    double[] environmentHeat = new double[cfls.length];
    double[] radialDifference = new double[cfls.length];
    StringBuilder receipt = new StringBuilder(
        "cfl,environment_heat_J,mean_inner_wall_temperature_K,mean_outer_wall_temperature_K,energy_residual_J\n");
    for (int i = 0; i < cfls.length; i++) {
      RealGasPipeDecompression pipe = radialWallPipe(12, cfls[i]);
      Map<String, String> provenance = pipe.getReleaseProvenance();
      double innerRadius = 0.075;
      double outerRadius = 0.085;
      double splitRadius = Math.sqrt((innerRadius * innerRadius + outerRadius * outerRadius) / 2.0);
      double innerNodeRadius = Math.sqrt((innerRadius * innerRadius + splitRadius * splitRadius) / 2.0);
      double outerNodeRadius = Math.sqrt((splitRadius * splitRadius + outerRadius * outerRadius) / 2.0);
      double expectedNodeCapacity = 7850.0 * 500.0 * (splitRadius * splitRadius - innerRadius * innerRadius)
          / (2.0 * outerRadius);
      double expectedConductance = 45.0 / (outerRadius * Math.log(outerNodeRadius / innerNodeRadius));
      assertEquals(2, Integer.parseInt(provenance.get("pipeWallRadialNodes")));
      assertEquals(expectedNodeCapacity,
          Double.parseDouble(provenance.get("pipeWallInnerNodeArealHeatCapacityJPerM2K")), 1.0e-9);
      assertEquals(expectedNodeCapacity,
          Double.parseDouble(provenance.get("pipeWallOuterNodeArealHeatCapacityJPerM2K")), 1.0e-9);
      assertEquals(expectedConductance, Double.parseDouble(provenance.get("pipeWallRadialConductanceWPerM2K")), 1.0e-9);

      pipe.runTransient(0.20, UUID.randomUUID());
      assertTrue(pipe.hasTwoNodeRadialWallConduction());
      double innerTemperature = mean(pipe.getWallTemperatureProfileK());
      double outerTemperature = mean(pipe.getOuterWallTemperatureProfileK());
      assertTrue(outerTemperature > innerTemperature);
      environmentHeat[i] = pipe.getCumulativeHeatTransferJ();
      radialDifference[i] = outerTemperature - innerTemperature;
      double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      receipt.append(cfls[i]).append(',').append(environmentHeat[i]).append(',').append(innerTemperature).append(',')
          .append(outerTemperature).append(',').append(residual).append('\n');
    }
    assertTrue(Math.abs(environmentHeat[2] - environmentHeat[1]) < Math.abs(environmentHeat[1] - environmentHeat[0]),
        receipt.toString());
    assertTrue(
        Math.abs(radialDifference[2] - radialDifference[1]) < Math.abs(radialDifference[1] - radialDifference[0]),
        receipt.toString());
    write("source-term-benchmarks", "real-gas-pipe-two-node-wall-cfl-refinement.csv", receipt.toString());
  }

  @Test
  void cylindricalTwoNodeWallFramesAreSchemaValidForBothProcessContainers() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = radialWallPipe(8, 0.30);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-radial-wall-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-radial-wall-linepack");
      } else {
        session = new SourceTermSession("real-radial-wall-linepack", process);
        session.addInventorySource("rupture", "real-radial-wall-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.20).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("CYLINDRICAL_TWO_NODE_MATERIAL_WALL_FIXED_ENVIRONMENT",
          provenance.get("pipeHeatTransferBoundary").getAsString());
      assertEquals(2, provenance.get("pipeWallRadialNodes").getAsInt());
      assertTrue(provenance.get("pipeMeanOuterWallTemperatureK").getAsDouble() > provenance
          .get("pipeMeanInnerWallTemperatureK").getAsDouble());
      write("source-term-contract-fixtures", "real-gas-radial-wall-pipe-" + useModel + ".json", frame.toJson());
    }
  }

  @Tag("slow")
  @Test
  void multiNodeCylindricalWallClosesGeometryEnergyAndRadialRefinement() throws Exception {
    int radialNodes = 4;
    double innerRadiusM = 0.075;
    double outerRadiusM = 0.085;
    double totalCapacity = 7850.0 * 500.0 * (outerRadiusM * outerRadiusM - innerRadiusM * innerRadiusM)
        / (2.0 * outerRadiusM);
    RealGasPipeDecompression algebra = radialWallPipe(radialNodes, 8, 0.20);
    assertTrue(algebra.hasRadiallyDiscretizedWallConduction());
    assertFalse(algebra.hasTwoNodeRadialWallConduction());
    assertEquals(radialNodes, algebra.getWallRadialNodeCount());
    double[] radii = algebra.getWallRadialNodeRadiiM();
    double[] capacities = algebra.getWallRadialNodeArealHeatCapacitiesJPerM2K();
    double[] conductances = algebra.getWallRadialInterfaceConductancesWPerM2K();
    assertEquals(radialNodes, radii.length);
    assertEquals(radialNodes, capacities.length);
    assertEquals(radialNodes - 1, conductances.length);
    for (int radialNode = 0; radialNode < radialNodes; radialNode++) {
      assertTrue(radii[radialNode] > (radialNode == 0 ? innerRadiusM : radii[radialNode - 1]));
      assertTrue(radii[radialNode] < outerRadiusM);
      assertEquals(totalCapacity / radialNodes, capacities[radialNode], totalCapacity * 1.0e-14);
      if (radialNode > 0) {
        double expectedConductance = 45.0 / (outerRadiusM * Math.log(radii[radialNode] / radii[radialNode - 1]));
        assertEquals(expectedConductance, conductances[radialNode - 1], expectedConductance * 1.0e-14);
      }
    }
    assertEquals(8 * radialNodes, algebra.getWallRadialTemperatureProfileK().length);
    assertEquals(radialNodes, algebra.getWallRadialTemperatureProfileK(0).length);
    assertThrows(IllegalArgumentException.class, () -> algebra.getWallRadialTemperatureProfileK(-1));
    assertThrows(IllegalArgumentException.class, () -> algebra.getWallRadialTemperatureProfileK(8));

    int[] meshes = new int[] {2, 4, 8, 16};
    double[] environmentHeat = new double[meshes.length];
    StringBuilder receipt = new StringBuilder(
        "radial_nodes,environment_heat_J,mean_inner_wall_temperature_K,mean_outer_wall_temperature_K,energy_residual_J\n");
    for (int mesh = 0; mesh < meshes.length; mesh++) {
      RealGasPipeDecompression pipe = radialWallPipe(meshes[mesh], 12, 0.20);
      pipe.runTransient(0.20, UUID.randomUUID());
      double[] firstCell = pipe.getWallRadialTemperatureProfileK(0);
      for (int radialNode = 1; radialNode < firstCell.length; radialNode++) {
        assertTrue(firstCell[radialNode] > firstCell[radialNode - 1]);
      }
      environmentHeat[mesh] = pipe.getCumulativeHeatTransferJ();
      double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      receipt.append(meshes[mesh]).append(',').append(environmentHeat[mesh]).append(',')
          .append(mean(pipe.getWallTemperatureProfileK())).append(',')
          .append(mean(pipe.getOuterWallTemperatureProfileK())).append(',').append(residual).append('\n');
    }
    double fineMeshHeat = environmentHeat[3];
    assertTrue(Math.abs(environmentHeat[2] - fineMeshHeat) < Math.abs(environmentHeat[1] - fineMeshHeat),
        receipt.toString());
    assertTrue(Math.abs(environmentHeat[1] - fineMeshHeat) < Math.abs(environmentHeat[0] - fineMeshHeat),
        receipt.toString());
    assertTrue((environmentHeat[1] - environmentHeat[0]) * (environmentHeat[2] - environmentHeat[1]) > 0.0,
        receipt.toString());
    assertTrue((environmentHeat[2] - environmentHeat[1]) * (environmentHeat[3] - environmentHeat[2]) > 0.0,
        receipt.toString());
    write("source-term-benchmarks", "real-gas-pipe-radial-wall-mesh-refinement.csv", receipt.toString());
  }

  @Test
  void multiNodeCylindricalWallFramesAreSchemaValidForBothProcessContainers() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = radialWallPipe(4, 8, 0.20);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-multi-node-radial-wall-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-multi-node-radial-wall-linepack");
      } else {
        session = new SourceTermSession("real-multi-node-radial-wall-linepack", process);
        session.addInventorySource("rupture", "real-multi-node-radial-wall-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.20).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("CYLINDRICAL_4_NODE_MATERIAL_WALL_FIXED_ENVIRONMENT",
          provenance.get("pipeHeatTransferBoundary").getAsString());
      assertEquals(4, provenance.get("pipeWallRadialNodes").getAsInt());
      assertEquals(4, provenance.get("pipeWallRadialNodeRadiiM").getAsString().split(",").length);
      assertEquals(3, provenance.get("pipeWallRadialInterfaceConductancesWPerM2K").getAsString().split(",").length);
      write("source-term-contract-fixtures", "real-gas-multi-node-radial-wall-pipe-" + useModel + ".json",
          frame.toJson());
    }
  }

  @Test
  void predictiveInternalFilmClosesEnergyAndRetainsRefinementEvidence() throws Exception {
    double[] cfls = new double[] {0.45, 0.30, 0.20};
    double[] environmentHeat = new double[cfls.length];
    double[] meanCoefficient = new double[cfls.length];
    StringBuilder receipt = new StringBuilder(
        "cfl,environment_heat_J,mean_internal_film_W_per_m2_K,energy_residual_J\n");
    for (int i = 0; i < cfls.length; i++) {
      RealGasPipeDecompression pipe = predictiveFilmWallPipe(12, cfls[i]);
      assertTrue(pipe.hasPredictiveInternalGasFilm());
      pipe.runTransient(0.02, UUID.randomUUID());
      double[] coefficients = pipe.getInternalGasFilmCoefficientProfileWPerM2K();
      assertEquals(12, coefficients.length);
      for (double coefficient : coefficients) {
        assertTrue(Double.isFinite(coefficient) && coefficient > 0.0);
      }
      environmentHeat[i] = pipe.getCumulativeHeatTransferJ();
      meanCoefficient[i] = mean(coefficients);
      double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      receipt.append(cfls[i]).append(',').append(environmentHeat[i]).append(',').append(meanCoefficient[i]).append(',')
          .append(residual).append('\n');
    }
    assertTrue(Math.abs(environmentHeat[2] - environmentHeat[1]) <= Math.abs(environmentHeat[1] - environmentHeat[0]),
        receipt.toString());
    double coefficientRange = Math.max(meanCoefficient[0], Math.max(meanCoefficient[1], meanCoefficient[2]))
        - Math.min(meanCoefficient[0], Math.min(meanCoefficient[1], meanCoefficient[2]));
    assertTrue(coefficientRange / meanCoefficient[2] < 0.01, receipt.toString());
    write("source-term-benchmarks", "real-gas-pipe-predictive-internal-film-cfl-refinement.csv", receipt.toString());
  }

  @Test
  void predictiveInternalFilmFramesAreSchemaValidForBothProcessContainers() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = predictiveFilmWallPipe(8, 0.30);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-predictive-film-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-predictive-film-linepack");
      } else {
        session = new SourceTermSession("real-predictive-film-linepack", process);
        session.addInventorySource("rupture", "real-predictive-film-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.01).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("CYLINDRICAL_TWO_NODE_MATERIAL_WALL_PREDICTIVE_INTERNAL_FILM_FIXED_ENVIRONMENT",
          provenance.get("pipeHeatTransferBoundary").getAsString());
      assertEquals("PREDICTED_LOCAL_INNER_AREA", provenance.get("pipeHeatTransferCoefficientMode").getAsString());
      assertTrue(provenance.get("pipeInternalFilmCoefficientMaxWPerM2K").getAsDouble() >= provenance
          .get("pipeInternalFilmCoefficientMinWPerM2K").getAsDouble());
      assertTrue(provenance.get("pipeInternalFilmReynoldsMax").getAsDouble() <= 5.0e6);
      write("source-term-contract-fixtures", "real-gas-predictive-film-pipe-" + useModel + ".json", frame.toJson());
    }
  }

  @Test
  void predictiveAmbientCrossflowClosesEnergyAndRetainsRefinementEvidence() throws Exception {
    double[] cfls = new double[] {0.45, 0.30, 0.20};
    double[] environmentHeat = new double[cfls.length];
    StringBuilder receipt = new StringBuilder(
        "cfl,environment_heat_J,ambient_crossflow_film_W_per_m2_K,energy_residual_J\n");
    for (int i = 0; i < cfls.length; i++) {
      RealGasPipeDecompression pipe = predictiveAmbientFilmWallPipe(12, cfls[i]);
      assertTrue(pipe.hasPredictiveInternalGasFilm());
      assertTrue(pipe.hasPredictiveAmbientCrossflowFilm());
      pipe.runTransient(0.02, UUID.randomUUID());
      environmentHeat[i] = pipe.getCumulativeHeatTransferJ();
      double coefficient = pipe.getAmbientCrossflowCoefficientWPerM2K();
      assertTrue(Double.isFinite(coefficient) && coefficient > 0.0);
      double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      receipt.append(cfls[i]).append(',').append(environmentHeat[i]).append(',').append(coefficient).append(',')
          .append(residual).append('\n');
    }
    assertTrue(Math.abs(environmentHeat[2] - environmentHeat[1]) <= Math.abs(environmentHeat[1] - environmentHeat[0]),
        receipt.toString());
    assertEquals(predictiveAmbientFilmWallPipe(12, 0.30).getAmbientCrossflowCoefficientWPerM2K(),
        predictiveAmbientFilmWallPipe(12, 0.20).getAmbientCrossflowCoefficientWPerM2K(), 0.0);
    write("source-term-benchmarks", "real-gas-pipe-predictive-ambient-film-cfl-refinement.csv", receipt.toString());
  }

  @Test
  void predictiveAmbientCrossflowFramesAreSchemaValidForBothProcessContainers() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = predictiveAmbientFilmWallPipe(8, 0.30);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-predictive-ambient-film-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-predictive-ambient-film-linepack");
      } else {
        session = new SourceTermSession("real-predictive-ambient-film-linepack", process);
        session.addInventorySource("rupture", "real-predictive-ambient-film-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.01).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("CYLINDRICAL_TWO_NODE_MATERIAL_WALL_PREDICTIVE_INTERNAL_AND_AMBIENT_CROSSFLOW_FILMS",
          provenance.get("pipeHeatTransferBoundary").getAsString());
      assertEquals("PREDICTED_FIXED_PROPERTY_AMBIENT_CROSSFLOW_OUTER_AREA",
          provenance.get("pipeEnvironmentHeatTransferCoefficientMode").getAsString());
      assertEquals("CHURCHILL_BERNSTEIN_CIRCULAR_CYLINDER_CROSSFLOW_1977",
          provenance.get("pipeExternalConvectionCorrelation").getAsString());
      assertTrue(provenance.get("pipeAmbientCrossflowReynolds").getAsDouble() <= 1.0e7);
      assertTrue(provenance.get("pipeAmbientCrossflowCoefficientWPerM2K").getAsDouble() > 0.0);
      write("source-term-contract-fixtures", "real-gas-predictive-ambient-film-pipe-" + useModel + ".json",
          frame.toJson());
    }
  }

  @Test
  void predictiveNaturalConvectionClosesEnergyAndRetainsRefinementEvidence() throws Exception {
    double[] cfls = new double[] {0.45, 0.30, 0.20};
    double[] environmentHeat = new double[cfls.length];
    StringBuilder receipt = new StringBuilder(
        "cfl,environment_heat_J,ambient_natural_film_min_W_per_m2_K,ambient_natural_film_max_W_per_m2_K,energy_residual_J\n");
    for (int i = 0; i < cfls.length; i++) {
      RealGasPipeDecompression pipe = predictiveNaturalConvectionWallPipe(12, cfls[i]);
      assertTrue(pipe.hasPredictiveInternalGasFilm());
      assertTrue(pipe.hasPredictiveAmbientNaturalConvectionFilm());
      double initialCoefficient = pipe.getAmbientNaturalConvectionCoefficientProfileWPerM2K()[0];
      pipe.runTransient(0.02, UUID.randomUUID());
      environmentHeat[i] = pipe.getCumulativeHeatTransferJ();
      double[] coefficients = pipe.getAmbientNaturalConvectionCoefficientProfileWPerM2K();
      assertTrue(coefficients.length == 12);
      double minCoefficient = Double.POSITIVE_INFINITY;
      double maxCoefficient = 0.0;
      for (double coefficient : coefficients) {
        assertTrue(Double.isFinite(coefficient) && coefficient > 0.0);
        minCoefficient = Math.min(minCoefficient, coefficient);
        maxCoefficient = Math.max(maxCoefficient, coefficient);
      }
      assertNotEquals(initialCoefficient, coefficients[coefficients.length - 1]);
      double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      receipt.append(cfls[i]).append(',').append(environmentHeat[i]).append(',').append(minCoefficient).append(',')
          .append(maxCoefficient).append(',').append(residual).append('\n');
    }
    assertTrue(Math.abs(environmentHeat[2] - environmentHeat[1]) <= Math.abs(environmentHeat[1] - environmentHeat[0]),
        receipt.toString());
    write("source-term-benchmarks", "real-gas-pipe-predictive-natural-convection-cfl-refinement.csv",
        receipt.toString());
  }

  @Test
  void predictiveNaturalConvectionFramesAreSchemaValidForBothProcessContainers() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = predictiveNaturalConvectionWallPipe(8, 0.30);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-predictive-natural-convection-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-predictive-natural-convection-linepack");
      } else {
        session = new SourceTermSession("real-predictive-natural-convection-linepack", process);
        session.addInventorySource("rupture", "real-predictive-natural-convection-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.01).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("CYLINDRICAL_TWO_NODE_MATERIAL_WALL_PREDICTIVE_INTERNAL_AND_AMBIENT_NATURAL_CONVECTION_FILMS",
          provenance.get("pipeHeatTransferBoundary").getAsString());
      assertEquals("PREDICTED_LOCAL_FIXED_PROPERTY_AMBIENT_NATURAL_CONVECTION_OUTER_AREA",
          provenance.get("pipeEnvironmentHeatTransferCoefficientMode").getAsString());
      assertEquals("CHURCHILL_CHU_HORIZONTAL_CYLINDER_1975",
          provenance.get("pipeExternalConvectionCorrelation").getAsString());
      assertTrue(provenance.get("pipeAmbientNaturalConvectionRayleighMax").getAsDouble() <= 1.0e12);
      assertTrue(provenance.get("pipeAmbientNaturalConvectionCoefficientMinWPerM2K").getAsDouble() > 0.0);
      write("source-term-contract-fixtures", "real-gas-predictive-natural-convection-pipe-" + useModel + ".json",
          frame.toJson());
    }
  }

  @Test
  void predictiveMixedConvectionClosesAlgebraEnergyAndRefinement() throws Exception {
    RealGasPipeDecompression algebra = predictiveMixedConvectionWallPipe(8, 0.30);
    assertTrue(algebra.hasPredictiveAmbientCrossflowFilm());
    assertTrue(algebra.hasPredictiveAmbientNaturalConvectionFilm());
    assertTrue(algebra.hasPredictiveAmbientMixedConvectionFilm());
    double forcedCoefficient = algebra.getAmbientCrossflowCoefficientWPerM2K();
    double naturalCoefficient = algebra.getAmbientNaturalConvectionCoefficientProfileWPerM2K()[0];
    double expectedMixedCoefficient = Math.cbrt(forcedCoefficient * forcedCoefficient * forcedCoefficient
        + naturalCoefficient * naturalCoefficient * naturalCoefficient);
    assertEquals(expectedMixedCoefficient, algebra.getAmbientMixedConvectionCoefficientProfileWPerM2K()[0], 1.0e-12);

    double[] cfls = new double[] {0.45, 0.30, 0.20};
    double[] environmentHeat = new double[cfls.length];
    StringBuilder receipt = new StringBuilder(
        "cfl,environment_heat_J,ambient_mixed_film_min_W_per_m2_K,ambient_mixed_film_max_W_per_m2_K,energy_residual_J\n");
    for (int i = 0; i < cfls.length; i++) {
      RealGasPipeDecompression pipe = predictiveMixedConvectionWallPipe(12, cfls[i]);
      pipe.runTransient(0.02, UUID.randomUUID());
      environmentHeat[i] = pipe.getCumulativeHeatTransferJ();
      double[] coefficients = pipe.getAmbientMixedConvectionCoefficientProfileWPerM2K();
      double minCoefficient = Double.POSITIVE_INFINITY;
      double maxCoefficient = 0.0;
      for (double coefficient : coefficients) {
        assertTrue(Double.isFinite(coefficient) && coefficient > forcedCoefficient);
        minCoefficient = Math.min(minCoefficient, coefficient);
        maxCoefficient = Math.max(maxCoefficient, coefficient);
      }
      double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      receipt.append(cfls[i]).append(',').append(environmentHeat[i]).append(',').append(minCoefficient).append(',')
          .append(maxCoefficient).append(',').append(residual).append('\n');
    }
    assertTrue(Math.abs(environmentHeat[2] - environmentHeat[1]) <= Math.abs(environmentHeat[1] - environmentHeat[0]),
        receipt.toString());
    write("source-term-benchmarks", "real-gas-pipe-predictive-mixed-convection-cfl-refinement.csv", receipt.toString());
  }

  @Test
  void predictiveMixedConvectionFramesAreSchemaValidForBothProcessContainers() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = predictiveMixedConvectionWallPipe(8, 0.30);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-predictive-mixed-convection-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-predictive-mixed-convection-linepack");
      } else {
        session = new SourceTermSession("real-predictive-mixed-convection-linepack", process);
        session.addInventorySource("rupture", "real-predictive-mixed-convection-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.01).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("CYLINDRICAL_TWO_NODE_MATERIAL_WALL_PREDICTIVE_INTERNAL_AND_AMBIENT_MIXED_CONVECTION_FILMS",
          provenance.get("pipeHeatTransferBoundary").getAsString());
      assertEquals("PREDICTED_LOCAL_FIXED_PROPERTY_AMBIENT_ASSISTING_OR_TRANSVERSE_MIXED_CONVECTION_OUTER_AREA",
          provenance.get("pipeEnvironmentHeatTransferCoefficientMode").getAsString());
      assertEquals("CHURCHILL_USAGI_POSITIVE_CUBE_SUM_FORCED_AND_NATURAL_1972",
          provenance.get("pipeAmbientMixedConvectionCombination").getAsString());
      assertEquals(3.0, provenance.get("pipeAmbientMixedConvectionExponent").getAsDouble(), 0.0);
      assertTrue(provenance.get("pipeAmbientMixedConvectionCoefficientMinWPerM2K").getAsDouble() > 0.0);
      write("source-term-contract-fixtures", "real-gas-predictive-mixed-convection-pipe-" + useModel + ".json",
          frame.toJson());
    }
  }

  @Test
  void diffuseGrayRadiationClosesEnergyAndRetainsRefinementEvidence() throws Exception {
    double emissivity = 0.8;
    double sigma = 5.670374419e-8;
    double expectedCoefficient = emissivity * sigma * (300.0 + 330.0) * (300.0 * 300.0 + 330.0 * 330.0);
    double expectedHeatFlux = emissivity * sigma * (Math.pow(300.0, 4) - Math.pow(330.0, 4));
    RealGasPipeDecompression algebra = diffuseGrayRadiationWallPipe(8, 0.30);
    assertTrue(algebra.hasDiffuseGrayRadiation());
    assertEquals(expectedCoefficient, algebra.getDiffuseGrayRadiationCoefficientProfileWPerM2K()[0], 1.0e-12);
    assertEquals(expectedHeatFlux, algebra.getDiffuseGrayRadiationHeatFluxProfileWPerM2()[0], 1.0e-9);

    double[] cfls = new double[] {0.45, 0.30, 0.20};
    double[] environmentHeat = new double[cfls.length];
    StringBuilder receipt = new StringBuilder(
        "cfl,environment_heat_J,radiation_coefficient_min_W_per_m2_K,radiation_coefficient_max_W_per_m2_K,radiation_heat_flux_min_W_per_m2,radiation_heat_flux_max_W_per_m2,energy_residual_J\n");
    for (int i = 0; i < cfls.length; i++) {
      RealGasPipeDecompression pipe = diffuseGrayRadiationWallPipe(12, cfls[i]);
      pipe.runTransient(0.02, UUID.randomUUID());
      environmentHeat[i] = pipe.getCumulativeHeatTransferJ();
      double[] coefficients = pipe.getDiffuseGrayRadiationCoefficientProfileWPerM2K();
      double[] heatFluxes = pipe.getDiffuseGrayRadiationHeatFluxProfileWPerM2();
      double minCoefficient = Double.POSITIVE_INFINITY;
      double maxCoefficient = 0.0;
      double minHeatFlux = Double.POSITIVE_INFINITY;
      double maxHeatFlux = Double.NEGATIVE_INFINITY;
      for (int cell = 0; cell < coefficients.length; cell++) {
        assertTrue(Double.isFinite(coefficients[cell]) && coefficients[cell] > 0.0);
        assertTrue(Double.isFinite(heatFluxes[cell]) && heatFluxes[cell] < 0.0);
        minCoefficient = Math.min(minCoefficient, coefficients[cell]);
        maxCoefficient = Math.max(maxCoefficient, coefficients[cell]);
        minHeatFlux = Math.min(minHeatFlux, heatFluxes[cell]);
        maxHeatFlux = Math.max(maxHeatFlux, heatFluxes[cell]);
      }
      double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      receipt.append(cfls[i]).append(',').append(environmentHeat[i]).append(',').append(minCoefficient).append(',')
          .append(maxCoefficient).append(',').append(minHeatFlux).append(',').append(maxHeatFlux).append(',')
          .append(residual).append('\n');
    }
    assertTrue(Math.abs(environmentHeat[2] - environmentHeat[1]) <= Math.abs(environmentHeat[1] - environmentHeat[0]),
        receipt.toString());
    RealGasPipeDecompression convectionOnly = predictiveNaturalConvectionWallPipe(12, 0.20);
    convectionOnly.runTransient(0.02, UUID.randomUUID());
    assertTrue(environmentHeat[2] < convectionOnly.getCumulativeHeatTransferJ());
    write("source-term-benchmarks", "real-gas-pipe-diffuse-gray-radiation-cfl-refinement.csv", receipt.toString());

    double[] independentEnvironmentHeat = new double[cfls.length];
    StringBuilder independentReceipt = new StringBuilder(
        "cfl,environment_heat_J,view_factor,surroundings_temperature_K,energy_residual_J\n");
    for (int i = 0; i < cfls.length; i++) {
      RealGasPipeDecompression pipe = diffuseGrayRadiationWallPipe(12, cfls[i], 0.35, 315.0);
      pipe.runTransient(0.02, UUID.randomUUID());
      independentEnvironmentHeat[i] = pipe.getCumulativeHeatTransferJ();
      double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      independentReceipt.append(cfls[i]).append(',').append(independentEnvironmentHeat[i]).append(',').append(0.35)
          .append(',').append(315.0).append(',').append(residual).append('\n');
    }
    assertTrue(Math.abs(independentEnvironmentHeat[2] - independentEnvironmentHeat[1]) <= Math
        .abs(independentEnvironmentHeat[1] - independentEnvironmentHeat[0]), independentReceipt.toString());
    write("source-term-benchmarks", "real-gas-pipe-diffuse-gray-scalar-view-factor-cfl-refinement.csv",
        independentReceipt.toString());
  }

  @Test
  void diffuseGrayRadiationFramesAreSchemaValidAndInvalidConfigurationsFailClosed() throws Exception {
    RealGasPipeDecompression.WallThermalBoundary equalTemperatureBoundary = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalTwoNodeWall(0.005, 0.001, 7850.0, 500.0, 45.0, 80.0, 10.0, 300.0, 300.0)
        .withDiffuseGrayRadiation(1.0);
    RealGasPipeDecompression equalTemperature = new RealGasPipeDecompression("equal-temperature-radiation", gas(20.0),
        4.0, 0.005, 1.0, 101325.0, 0.01, 0.005, equalTemperatureBoundary, 8, 0.30);
    assertEquals(0.0, equalTemperature.getDiffuseGrayRadiationHeatFluxProfileWPerM2()[0], 0.0);
    assertTrue(equalTemperature.getDiffuseGrayRadiationCoefficientProfileWPerM2K()[0] > 0.0);
    assertThrows(IllegalArgumentException.class, () -> equalTemperatureBoundary.withDiffuseGrayRadiation(0.0));
    assertThrows(IllegalArgumentException.class, () -> equalTemperatureBoundary.withDiffuseGrayRadiation(1.01));
    assertThrows(IllegalArgumentException.class,
        () -> equalTemperatureBoundary.withDiffuseGrayRadiation(0.8, 0.0, 315.0));
    assertThrows(IllegalArgumentException.class,
        () -> equalTemperatureBoundary.withDiffuseGrayRadiation(0.8, 1.01, 315.0));
    assertThrows(IllegalArgumentException.class,
        () -> equalTemperatureBoundary.withDiffuseGrayRadiation(0.8, 0.35, 0.0));
    assertThrows(IllegalStateException.class, () -> RealGasPipeDecompression.WallThermalBoundary
        .capacitive(80.0, 35.0, 45000.0, 330.0, 300.0).withDiffuseGrayRadiation(0.8));

    double viewFactor = 0.35;
    double surroundingsTemperatureK = 315.0;
    double sigma = 5.670374419e-8;
    double expectedCoefficient = 0.8 * viewFactor * sigma * (surroundingsTemperatureK + 330.0)
        * (surroundingsTemperatureK * surroundingsTemperatureK + 330.0 * 330.0);
    double expectedHeatFlux = 0.8 * viewFactor * sigma * (Math.pow(surroundingsTemperatureK, 4) - Math.pow(330.0, 4));
    RealGasPipeDecompression independentSurroundings = diffuseGrayRadiationWallPipe(8, 0.30, viewFactor,
        surroundingsTemperatureK);
    assertEquals(viewFactor, independentSurroundings.getDiffuseGrayRadiationViewFactor(), 0.0);
    assertEquals(surroundingsTemperatureK, independentSurroundings.getDiffuseGrayRadiationSurroundingsTemperatureK(),
        0.0);
    assertEquals(expectedCoefficient, independentSurroundings.getDiffuseGrayRadiationCoefficientProfileWPerM2K()[0],
        1.0e-12);
    assertEquals(expectedHeatFlux, independentSurroundings.getDiffuseGrayRadiationHeatFluxProfileWPerM2()[0], 1.0e-9);
    RealGasPipeDecompression unitView = diffuseGrayRadiationWallPipe(8, 0.30, 1.0, surroundingsTemperatureK);
    assertEquals(viewFactor, independentSurroundings.getDiffuseGrayRadiationHeatFluxProfileWPerM2()[0]
        / unitView.getDiffuseGrayRadiationHeatFluxProfileWPerM2()[0], 1.0e-12);

    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = diffuseGrayRadiationWallPipe(8, 0.30, viewFactor, surroundingsTemperatureK);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-diffuse-gray-radiation-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-diffuse-gray-radiation-linepack");
      } else {
        session = new SourceTermSession("real-diffuse-gray-radiation-linepack", process);
        session.addInventorySource("rupture", "real-diffuse-gray-radiation-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.01).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals(
          "CYLINDRICAL_TWO_NODE_MATERIAL_WALL_PREDICTIVE_INTERNAL_AND_AMBIENT_NATURAL_CONVECTION_FILMS_PLUS_DIFFUSE_GRAY_RADIATION",
          provenance.get("pipeHeatTransferBoundary").getAsString());
      assertEquals("DIFFUSE_GRAY_LARGE_ISOTHERMAL_SURROUNDINGS_SCALAR_VIEW_FACTOR",
          provenance.get("pipeAmbientRadiationModel").getAsString());
      assertEquals(0.8, provenance.get("pipeAmbientRadiationSurfaceEmissivity").getAsDouble(), 0.0);
      assertEquals(viewFactor, provenance.get("pipeAmbientRadiationViewFactor").getAsDouble(), 0.0);
      assertEquals(surroundingsTemperatureK,
          provenance.get("pipeAmbientRadiationSurroundingsTemperatureK").getAsDouble(), 0.0);
      assertTrue(provenance.get("pipeAmbientRadiationCoefficientMinWPerM2K").getAsDouble() > 0.0);
      assertTrue(provenance.get("pipeAmbientRadiationHeatFluxMaxWPerM2").getAsDouble() < 0.0);
      write("source-term-contract-fixtures", "real-gas-diffuse-gray-radiation-pipe-" + useModel + ".json",
          frame.toJson());
    }
  }

  @Test
  void cylindricalInsulationClosesSurfaceBalanceEnergyAndCflRefinement() throws Exception {
    double wallOuterRadiusM = 0.0035;
    double insulationOuterRadiusM = 0.0065;
    double conductivityWPerMK = 0.04;
    double conductanceWPerM2K = conductivityWPerMK
        / (wallOuterRadiusM * Math.log(insulationOuterRadiusM / wallOuterRadiusM));
    double areaRatio = insulationOuterRadiusM / wallOuterRadiusM;
    double sigma = 5.670374419e-8;
    RealGasPipeDecompression algebra = insulatedWallPipe(8, 0.30);
    assertTrue(algebra.hasCylindricalInsulation());
    assertEquals(0.003, algebra.getCylindricalInsulationThicknessM(), 0.0);
    assertEquals(conductivityWPerMK, algebra.getCylindricalInsulationConductivityWPerMK(), 0.0);
    double surfaceTemperatureK = algebra.getCylindricalInsulationSurfaceTemperatureProfileK()[0];
    double conductionIntoWallWPerM2 = conductanceWPerM2K * (surfaceTemperatureK - 330.0);
    double environmentIntoSurfaceWPerM2 = areaRatio * (10.0 * (300.0 - surfaceTemperatureK)
        + 0.8 * 0.35 * sigma * (Math.pow(315.0, 4) - Math.pow(surfaceTemperatureK, 4)));
    assertEquals(environmentIntoSurfaceWPerM2, conductionIntoWallWPerM2, 1.0e-10);
    double uninsulatedHeatFluxWPerM2 = 10.0 * (300.0 - 330.0)
        + 0.8 * 0.35 * sigma * (Math.pow(315.0, 4) - Math.pow(330.0, 4));
    assertTrue(Math.abs(conductionIntoWallWPerM2) < Math.abs(uninsulatedHeatFluxWPerM2));
    assertTrue(surfaceTemperatureK > 300.0 && surfaceTemperatureK < 330.0);

    assertThrows(IllegalArgumentException.class,
        () -> RealGasPipeDecompression.WallThermalBoundary
            .cylindricalTwoNodeWall(0.005, 0.001, 7850.0, 500.0, 45.0, 80.0, 10.0, 330.0, 300.0)
            .withCylindricalInsulation(0.0, conductivityWPerMK));
    assertThrows(IllegalArgumentException.class,
        () -> RealGasPipeDecompression.WallThermalBoundary
            .cylindricalTwoNodeWall(0.005, 0.001, 7850.0, 500.0, 45.0, 80.0, 10.0, 330.0, 300.0)
            .withCylindricalInsulation(0.003, 0.0));
    assertThrows(IllegalStateException.class, () -> RealGasPipeDecompression.WallThermalBoundary
        .capacitive(80.0, 10.0, 45000.0, 330.0, 300.0).withCylindricalInsulation(0.003, conductivityWPerMK));
    double[] cfls = new double[] {0.45, 0.30, 0.20};
    double[] environmentHeat = new double[cfls.length];
    double[] meanSurfaceTemperature = new double[cfls.length];
    StringBuilder receipt = new StringBuilder(
        "cfl,environment_heat_J,mean_insulation_surface_temperature_K,energy_residual_J\n");
    for (int i = 0; i < cfls.length; i++) {
      RealGasPipeDecompression pipe = insulatedWallPipe(12, cfls[i]);
      pipe.runTransient(0.02, UUID.randomUUID());
      environmentHeat[i] = pipe.getCumulativeHeatTransferJ();
      meanSurfaceTemperature[i] = mean(pipe.getCylindricalInsulationSurfaceTemperatureProfileK());
      double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      receipt.append(cfls[i]).append(',').append(environmentHeat[i]).append(',').append(meanSurfaceTemperature[i])
          .append(',').append(residual).append('\n');
    }
    assertTrue(Math.abs(environmentHeat[2] - environmentHeat[1]) <= Math.abs(environmentHeat[1] - environmentHeat[0]),
        receipt.toString());
    assertTrue(Math.abs(meanSurfaceTemperature[2] - meanSurfaceTemperature[1]) <= Math
        .abs(meanSurfaceTemperature[1] - meanSurfaceTemperature[0]), receipt.toString());
    write("source-term-benchmarks", "real-gas-pipe-cylindrical-insulation-cfl-refinement.csv", receipt.toString());
  }

  @Test
  void cylindricalInsulationFramesAreSchemaValidForBothProcessContainers() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = insulatedWallPipe(8, 0.30);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-insulated-wall-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-insulated-wall-linepack");
      } else {
        session = new SourceTermSession("real-insulated-wall-linepack", process);
        session.addInventorySource("rupture", "real-insulated-wall-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.01).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals(
          "CYLINDRICAL_TWO_NODE_MATERIAL_WALL_FIXED_ENVIRONMENT_PLUS_DIFFUSE_GRAY_RADIATION_THROUGH_MASSLESS_CYLINDRICAL_INSULATION",
          provenance.get("pipeHeatTransferBoundary").getAsString());
      assertEquals("MASSLESS_CONSTANT_PROPERTY_CYLINDRICAL_RESISTANCE",
          provenance.get("pipeInsulationModel").getAsString());
      assertEquals(0.003, provenance.get("pipeInsulationThicknessM").getAsDouble(), 0.0);
      assertEquals(0.04, provenance.get("pipeInsulationConductivityWPerMK").getAsDouble(), 0.0);
      assertEquals(0.013, provenance.get("pipeInsulationOuterDiameterM").getAsDouble(), 1.0e-15);
      assertTrue(provenance.get("pipeInsulationSurfaceTemperatureMinK").getAsDouble() < provenance
          .get("pipeMeanOuterWallTemperatureK").getAsDouble());
      write("source-term-contract-fixtures", "real-gas-insulated-wall-pipe-" + useModel + ".json", frame.toJson());
    }
  }

  @Test
  void capacitiveCylindricalInsulationClosesGeometryEnergyAndCflRefinement() throws Exception {
    double wallOuterRadiusM = 0.0035;
    double insulationOuterRadiusM = 0.0065;
    double insulationNodeRadiusM = Math
        .sqrt(0.5 * (wallOuterRadiusM * wallOuterRadiusM + insulationOuterRadiusM * insulationOuterRadiusM));
    double conductivityWPerMK = 0.04;
    double densityKgPerM3 = 120.0;
    double specificHeatJPerKgK = 1000.0;
    double expectedArealHeatCapacityJPerM2K = densityKgPerM3 * specificHeatJPerKgK
        * (insulationOuterRadiusM * insulationOuterRadiusM - wallOuterRadiusM * wallOuterRadiusM)
        / (2.0 * wallOuterRadiusM);
    double expectedInnerConductanceWPerM2K = conductivityWPerMK
        / (wallOuterRadiusM * Math.log(insulationNodeRadiusM / wallOuterRadiusM));
    double expectedOuterConductanceWPerM2K = conductivityWPerMK
        / (wallOuterRadiusM * Math.log(insulationOuterRadiusM / insulationNodeRadiusM));
    double expectedTotalConductanceWPerM2K = conductivityWPerMK
        / (wallOuterRadiusM * Math.log(insulationOuterRadiusM / wallOuterRadiusM));

    RealGasPipeDecompression algebra = capacitiveInsulatedWallPipe(8, 0.30);
    assertTrue(algebra.hasCylindricalInsulation());
    assertTrue(algebra.hasCapacitiveCylindricalInsulation());
    assertEquals(densityKgPerM3, algebra.getCylindricalInsulationDensityKgPerM3(), 0.0);
    assertEquals(specificHeatJPerKgK, algebra.getCylindricalInsulationSpecificHeatJPerKgK(), 0.0);
    assertEquals(expectedArealHeatCapacityJPerM2K, algebra.getCylindricalInsulationArealHeatCapacityJPerM2K(), 1.0e-12);
    assertEquals(expectedInnerConductanceWPerM2K, algebra.getCylindricalInsulationInnerConductanceWPerM2K(), 1.0e-12);
    assertEquals(expectedOuterConductanceWPerM2K, algebra.getCylindricalInsulationOuterConductanceWPerM2K(), 1.0e-12);
    assertEquals(1.0 / expectedTotalConductanceWPerM2K, 1.0 / algebra.getCylindricalInsulationInnerConductanceWPerM2K()
        + 1.0 / algebra.getCylindricalInsulationOuterConductanceWPerM2K(), 1.0e-15);
    double insulationNodeTemperatureK = algebra.getCylindricalInsulationTemperatureProfileK()[0];
    double surfaceTemperatureK = algebra.getCylindricalInsulationSurfaceTemperatureProfileK()[0];
    double areaRatio = insulationOuterRadiusM / wallOuterRadiusM;
    double sigma = 5.670374419e-8;
    double conductionIntoNodeWPerM2 = expectedOuterConductanceWPerM2K
        * (surfaceTemperatureK - insulationNodeTemperatureK);
    double environmentIntoSurfaceWPerM2 = areaRatio * (10.0 * (300.0 - surfaceTemperatureK)
        + 0.8 * 0.35 * sigma * (Math.pow(315.0, 4) - Math.pow(surfaceTemperatureK, 4)));
    assertEquals(environmentIntoSurfaceWPerM2, conductionIntoNodeWPerM2, 1.0e-10);
    assertTrue(surfaceTemperatureK > 300.0 && surfaceTemperatureK < insulationNodeTemperatureK);
    double expectedStoredEnergyJ = expectedArealHeatCapacityJPerM2K * Math.PI * 0.007 * 4.0 * 330.0;
    assertEquals(expectedStoredEnergyJ, algebra.getCylindricalInsulationStoredEnergyJ(),
        expectedStoredEnergyJ * 1.0e-12);

    assertThrows(IllegalArgumentException.class,
        () -> RealGasPipeDecompression.WallThermalBoundary
            .cylindricalTwoNodeWall(0.005, 0.001, 7850.0, 500.0, 45.0, 80.0, 10.0, 330.0, 300.0)
            .withCapacitiveCylindricalInsulation(0.003, 0.04, 0.0, 1000.0, 330.0));
    assertThrows(IllegalArgumentException.class,
        () -> RealGasPipeDecompression.WallThermalBoundary
            .cylindricalTwoNodeWall(0.005, 0.001, 7850.0, 500.0, 45.0, 80.0, 10.0, 330.0, 300.0)
            .withCapacitiveCylindricalInsulation(0.003, 0.04, 120.0, 0.0, 330.0));
    double[] cfls = new double[] {0.45, 0.30, 0.20};
    double[] environmentHeat = new double[cfls.length];
    double[] meanInsulationTemperature = new double[cfls.length];
    StringBuilder receipt = new StringBuilder(
        "cfl,environment_heat_J,mean_insulation_temperature_K,energy_residual_J\n");
    for (int i = 0; i < cfls.length; i++) {
      RealGasPipeDecompression pipe = capacitiveInsulatedWallPipe(12, cfls[i]);
      double initialInsulationEnergyJ = pipe.getCylindricalInsulationStoredEnergyJ();
      pipe.runTransient(0.02, UUID.randomUUID());
      environmentHeat[i] = pipe.getCumulativeHeatTransferJ();
      meanInsulationTemperature[i] = mean(pipe.getCylindricalInsulationTemperatureProfileK());
      assertTrue(meanInsulationTemperature[i] < 330.0);
      assertTrue(pipe.getCylindricalInsulationStoredEnergyJ() < initialInsulationEnergyJ);
      double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      receipt.append(cfls[i]).append(',').append(environmentHeat[i]).append(',').append(meanInsulationTemperature[i])
          .append(',').append(residual).append('\n');
    }
    assertTrue(Math.abs(environmentHeat[2] - environmentHeat[1]) <= Math.abs(environmentHeat[1] - environmentHeat[0]),
        receipt.toString());
    assertTrue(Math.abs(meanInsulationTemperature[2] - meanInsulationTemperature[1]) <= Math
        .abs(meanInsulationTemperature[1] - meanInsulationTemperature[0]), receipt.toString());
    write("source-term-benchmarks", "real-gas-pipe-capacitive-insulation-cfl-refinement.csv", receipt.toString());
  }

  @Test
  void capacitiveCylindricalInsulationFramesAreSchemaValidForBothProcessContainers() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = capacitiveInsulatedWallPipe(8, 0.30);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-capacitive-insulated-wall-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-capacitive-insulated-wall-linepack");
      } else {
        session = new SourceTermSession("real-capacitive-insulated-wall-linepack", process);
        session.addInventorySource("rupture", "real-capacitive-insulated-wall-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.01).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals(
          "CYLINDRICAL_TWO_NODE_MATERIAL_WALL_FIXED_ENVIRONMENT_PLUS_DIFFUSE_GRAY_RADIATION_THROUGH_ONE_NODE_CAPACITIVE_CYLINDRICAL_INSULATION",
          provenance.get("pipeHeatTransferBoundary").getAsString());
      assertEquals("ONE_NODE_FINITE_CAPACITANCE_CONSTANT_PROPERTY_CYLINDRICAL_INSULATION",
          provenance.get("pipeInsulationModel").getAsString());
      assertEquals(120.0, provenance.get("pipeInsulationDensityKgPerM3").getAsDouble(), 0.0);
      assertEquals(1000.0, provenance.get("pipeInsulationSpecificHeatJPerKgK").getAsDouble(), 0.0);
      assertEquals(330.0, provenance.get("pipeInitialInsulationTemperatureK").getAsDouble(), 0.0);
      assertTrue(provenance.get("pipeInsulationStoredEnergyJ").getAsDouble() > 0.0);
      write("source-term-contract-fixtures", "real-gas-capacitive-insulated-wall-pipe-" + useModel + ".json",
          frame.toJson());
    }
  }

  @Test
  void radialCylindricalInsulationClosesGeometryEnergyAndMeshRefinement() throws Exception {
    int radialNodes = 4;
    double wallOuterRadiusM = 0.0035;
    double insulationOuterRadiusM = 0.0065;
    double conductivityWPerMK = 0.04;
    double densityKgPerM3 = 120.0;
    double specificHeatJPerKgK = 1000.0;
    double totalCapacity = densityKgPerM3 * specificHeatJPerKgK
        * (insulationOuterRadiusM * insulationOuterRadiusM - wallOuterRadiusM * wallOuterRadiusM)
        / (2.0 * wallOuterRadiusM);
    double totalConductance = conductivityWPerMK
        / (wallOuterRadiusM * Math.log(insulationOuterRadiusM / wallOuterRadiusM));

    RealGasPipeDecompression algebra = radialInsulatedWallPipe(radialNodes, 8, 0.20);
    assertEquals(radialNodes, algebra.getCylindricalInsulationRadialNodeCount());
    double[] radii = algebra.getCylindricalInsulationRadialNodeRadiiM();
    double[] capacities = algebra.getCylindricalInsulationRadialNodeArealHeatCapacitiesJPerM2K();
    double[] conductances = algebra.getCylindricalInsulationRadialInterfaceConductancesWPerM2K();
    assertEquals(radialNodes, radii.length);
    assertEquals(radialNodes, capacities.length);
    assertEquals(radialNodes + 1, conductances.length);
    double capacitySum = 0.0;
    for (int node = 0; node < radialNodes; node++) {
      assertTrue(radii[node] > (node == 0 ? wallOuterRadiusM : radii[node - 1]));
      assertTrue(radii[node] < insulationOuterRadiusM);
      assertEquals(totalCapacity / radialNodes, capacities[node], totalCapacity * 1.0e-14);
      capacitySum += capacities[node];
    }
    assertEquals(totalCapacity, capacitySum, totalCapacity * 1.0e-14);
    double seriesResistance = 0.0;
    for (double conductance : conductances) {
      seriesResistance += 1.0 / conductance;
    }
    assertEquals(1.0 / totalConductance, seriesResistance, 1.0e-14);
    assertEquals(8 * radialNodes, algebra.getCylindricalInsulationTemperatureProfileK().length);
    assertEquals(radialNodes, algebra.getCylindricalInsulationRadialTemperatureProfileK(0).length);
    assertThrows(IllegalArgumentException.class, () -> algebra.getCylindricalInsulationRadialTemperatureProfileK(-1));
    assertThrows(IllegalArgumentException.class,
        () -> RealGasPipeDecompression.WallThermalBoundary
            .cylindricalTwoNodeWall(0.005, 0.001, 7850.0, 500.0, 45.0, 80.0, 10.0, 330.0, 300.0)
            .withRadiallyDiscretizedCylindricalInsulation(0.003, 0.04, 120.0, 1000.0, 330.0, 1));

    double expectedStoredEnergyJ = totalCapacity * Math.PI * 0.007 * 4.0 * 330.0;
    assertEquals(expectedStoredEnergyJ, algebra.getCylindricalInsulationStoredEnergyJ(),
        expectedStoredEnergyJ * 1.0e-12);
    algebra.runTransient(0.02, UUID.randomUUID());

    RealGasPipeDecompression gradient = radialGradientInsulatedWallPipe(radialNodes, 8, 0.20);
    gradient.runTransient(0.02, UUID.randomUUID());
    double[] radialTemperature = gradient.getCylindricalInsulationRadialTemperatureProfileK(0);
    for (int node = 1; node < radialTemperature.length; node++) {
      assertTrue(radialTemperature[node - 1] > radialTemperature[node]);
    }
    RealGasPipeDecompression copy = (RealGasPipeDecompression) algebra.copy();
    assertArrayEquals(algebra.getCylindricalInsulationTemperatureProfileK(),
        copy.getCylindricalInsulationTemperatureProfileK(), 0.0);
    assertArrayEquals(radii, copy.getCylindricalInsulationRadialNodeRadiiM(), 0.0);
    assertArrayEquals(capacities, copy.getCylindricalInsulationRadialNodeArealHeatCapacitiesJPerM2K(), 0.0);
    assertArrayEquals(conductances, copy.getCylindricalInsulationRadialInterfaceConductancesWPerM2K(), 0.0);
    double residual = algebra.getRemainingEnergyJ() + algebra.getReleasedEnergyJ() - algebra.getInitialEnergyJ()
        - algebra.getCumulativeHeatTransferJ();
    assertEquals(0.0, residual, Math.abs(algebra.getInitialEnergyJ()) * 3.0e-10);

    int[] meshes = new int[] {2, 4, 8};
    double[] environmentHeat = new double[meshes.length];
    StringBuilder receipt = new StringBuilder("radial_nodes,environment_heat_J,stored_energy_J,energy_residual_J\n");
    for (int i = 0; i < meshes.length; i++) {
      RealGasPipeDecompression pipe = radialInsulatedWallPipe(meshes[i], 12, 0.20);
      pipe.runTransient(0.02, UUID.randomUUID());
      environmentHeat[i] = pipe.getCumulativeHeatTransferJ();
      double energyResidual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, energyResidual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      receipt.append(meshes[i]).append(',').append(environmentHeat[i]).append(',')
          .append(pipe.getCylindricalInsulationStoredEnergyJ()).append(',').append(energyResidual).append('\n');
    }
    assertTrue(Math.abs(environmentHeat[2] - environmentHeat[1]) < Math.abs(environmentHeat[1] - environmentHeat[0]),
        receipt.toString());
    write("source-term-benchmarks", "real-gas-pipe-radial-insulation-mesh-refinement.csv", receipt.toString());
  }

  @Test
  void radialCylindricalInsulationFramesAreSchemaValidForBothProcessContainers() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = radialInsulatedWallPipe(4, 8, 0.20, 0.01);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-radial-insulated-wall-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-radial-insulated-wall-linepack");
      } else {
        session = new SourceTermSession("real-radial-insulated-wall-linepack", process);
        session.addInventorySource("rupture", "real-radial-insulated-wall-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.01).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("4_NODE_FINITE_CAPACITANCE_CONSTANT_PROPERTY_CYLINDRICAL_INSULATION",
          provenance.get("pipeInsulationModel").getAsString());
      assertEquals(4, provenance.get("pipeInsulationRadialNodes").getAsInt());
      assertEquals(0.01, provenance.get("pipeInsulationContactResistanceM2KPerW").getAsDouble(), 0.0);
      assertTrue(provenance.get("pipeHeatTransferBoundary").getAsString()
          .endsWith("_THROUGH_4_NODE_CAPACITIVE_CYLINDRICAL_INSULATION"));
      assertTrue(provenance.get("pipeInsulationStoredEnergyJ").getAsDouble() > 0.0);
      write("source-term-contract-fixtures", "real-gas-radial-insulated-wall-pipe-" + useModel + ".json",
          frame.toJson());
    }
  }

  @Test
  void insulationContactResistanceClosesSeriesGeometryEnergyAndCopy() throws Exception {
    double contactResistanceM2KPerW = 0.01;
    double wallOuterRadiusM = 0.0035;
    double insulationOuterRadiusM = 0.0065;
    double insulationResistanceM2KPerW = wallOuterRadiusM * Math.log(insulationOuterRadiusM / wallOuterRadiusM) / 0.04;
    StringBuilder receipt = new StringBuilder(
        "model,total_resistance_m2_K_per_W,environment_heat_J,energy_residual_J\n");
    for (int model = 0; model < 3; model++) {
      RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
          .cylindricalTwoNodeWall(0.005, 0.001, 7850.0, 500.0, 45.0, 80.0, 10.0, 330.0, 300.0)
          .withDiffuseGrayRadiation(0.8, 0.35, 315.0);
      if (model == 0) {
        boundary = boundary.withCylindricalInsulation(0.003, 0.04, contactResistanceM2KPerW);
      } else if (model == 1) {
        boundary = boundary.withCapacitiveCylindricalInsulation(0.003, 0.04, 120.0, 1000.0, 330.0,
            contactResistanceM2KPerW);
      } else {
        boundary = boundary.withRadiallyDiscretizedCylindricalInsulation(0.003, 0.04, 120.0, 1000.0, 330.0, 4,
            contactResistanceM2KPerW);
      }
      RealGasPipeDecompression pipe = new RealGasPipeDecompression("contact-resistance-" + model, gas(20.0), 4.0, 0.005,
          1.0, 101325.0, 0.01, 0.005, boundary, 8, 0.20);
      assertEquals(contactResistanceM2KPerW, pipe.getCylindricalInsulationContactResistanceM2KPerW(), 0.0);
      assertEquals(contactResistanceM2KPerW + insulationResistanceM2KPerW,
          1.0 / pipe.getCylindricalInsulationConductanceWPerM2K(), 1.0e-14);
      if (model > 0) {
        double seriesResistanceM2KPerW = 0.0;
        for (double conductance : pipe.getCylindricalInsulationRadialInterfaceConductancesWPerM2K()) {
          seriesResistanceM2KPerW += 1.0 / conductance;
        }
        assertEquals(contactResistanceM2KPerW + insulationResistanceM2KPerW, seriesResistanceM2KPerW, 1.0e-14);
      }
      pipe.runTransient(0.02, UUID.randomUUID());
      double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      RealGasPipeDecompression copy = (RealGasPipeDecompression) pipe.copy();
      assertEquals(contactResistanceM2KPerW, copy.getCylindricalInsulationContactResistanceM2KPerW(), 0.0);
      receipt.append(model).append(',').append(contactResistanceM2KPerW + insulationResistanceM2KPerW).append(',')
          .append(pipe.getCumulativeHeatTransferJ()).append(',').append(residual).append('\n');
    }
    double previousConductanceWPerM2K = Double.POSITIVE_INFINITY;
    double previousHeatMagnitudeJ = Double.POSITIVE_INFINITY;
    for (double contactResistance : new double[] {0.0, 0.01, 0.03}) {
      RealGasPipeDecompression.WallThermalBoundary boundary = RealGasPipeDecompression.WallThermalBoundary
          .cylindricalTwoNodeWall(0.005, 0.001, 7850.0, 500.0, 45.0, 80.0, 10.0, 330.0, 300.0)
          .withCylindricalInsulation(0.003, 0.04, contactResistance).withDiffuseGrayRadiation(0.8, 0.35, 315.0);
      RealGasPipeDecompression pipe = new RealGasPipeDecompression("contact-resistance-sweep-" + contactResistance,
          gas(20.0), 4.0, 0.005, 1.0, 101325.0, 0.01, 0.005, boundary, 8, 0.20);
      assertTrue(pipe.getCylindricalInsulationConductanceWPerM2K() < previousConductanceWPerM2K);
      pipe.runTransient(0.02, UUID.randomUUID());
      double heatMagnitudeJ = Math.abs(pipe.getCumulativeHeatTransferJ());
      assertTrue(heatMagnitudeJ < previousHeatMagnitudeJ);
      double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      previousConductanceWPerM2K = pipe.getCylindricalInsulationConductanceWPerM2K();
      previousHeatMagnitudeJ = heatMagnitudeJ;
      receipt.append("massless-").append(contactResistance).append(',')
          .append(contactResistance + insulationResistanceM2KPerW).append(',').append(pipe.getCumulativeHeatTransferJ())
          .append(',').append(residual).append('\n');
    }
    assertThrows(IllegalArgumentException.class,
        () -> RealGasPipeDecompression.WallThermalBoundary
            .cylindricalTwoNodeWall(0.005, 0.001, 7850.0, 500.0, 45.0, 80.0, 10.0, 330.0, 300.0)
            .withCylindricalInsulation(0.003, 0.04, -0.01));
    write("source-term-benchmarks", "real-gas-pipe-insulation-contact-resistance.csv", receipt.toString());
  }

  @Test
  void predictiveAmbientFilmsUseInsulationSurfaceAndDiameterConservatively() {
    double expectedForcedCoefficient = expectedInsulatedForcedCoefficientWPerM2K();
    for (int mode = 0; mode < 3; mode++) {
      for (boolean capacitive : new boolean[] {false, true}) {
        RealGasPipeDecompression pipe = predictiveInsulatedAmbientWallPipe(mode, capacitive, 8, 0.30);
        assertTrue(pipe.hasCylindricalInsulation());
        assertEquals(capacitive, pipe.hasCapacitiveCylindricalInsulation());
        assertEquals(mode != 1, pipe.hasPredictiveAmbientCrossflowFilm());
        assertEquals(mode != 0, pipe.hasPredictiveAmbientNaturalConvectionFilm());
        assertEquals(mode == 2, pipe.hasPredictiveAmbientMixedConvectionFilm());
        if (mode != 1) {
          assertEquals(expectedForcedCoefficient, pipe.getAmbientCrossflowCoefficientWPerM2K(), 1.0e-12);
        }
        double surfaceTemperatureK = pipe.getCylindricalInsulationSurfaceTemperatureProfileK()[0];
        if (mode != 0) {
          assertEquals(expectedInsulatedNaturalCoefficientWPerM2K(surfaceTemperatureK),
              pipe.getAmbientNaturalConvectionCoefficientProfileWPerM2K()[0], 1.0e-12);
        }
        if (mode == 2) {
          double expectedNaturalCoefficient = expectedInsulatedNaturalCoefficientWPerM2K(surfaceTemperatureK);
          double expectedMixedCoefficient = Math
              .cbrt(expectedForcedCoefficient * expectedForcedCoefficient * expectedForcedCoefficient
                  + expectedNaturalCoefficient * expectedNaturalCoefficient * expectedNaturalCoefficient);
          assertEquals(expectedMixedCoefficient, pipe.getAmbientMixedConvectionCoefficientProfileWPerM2K()[0], 1.0e-12);
        }
        pipe.runTransient(0.02, UUID.randomUUID());
        double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
            - pipe.getCumulativeHeatTransferJ();
        assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
        if (mode != 0) {
          surfaceTemperatureK = pipe.getCylindricalInsulationSurfaceTemperatureProfileK()[0];
          assertEquals(expectedInsulatedNaturalCoefficientWPerM2K(surfaceTemperatureK),
              pipe.getAmbientNaturalConvectionCoefficientProfileWPerM2K()[0], 1.0e-12);
        }
      }
    }
  }

  @Test
  void predictiveInsulatedMixedConvectionRetainsRefinementAndProcessFrames() throws Exception {
    double[] cfls = new double[] {0.45, 0.30, 0.20};
    double[] environmentHeat = new double[cfls.length];
    StringBuilder receipt = new StringBuilder(
        "cfl,environment_heat_J,mean_insulation_temperature_K,energy_residual_J\n");
    for (int i = 0; i < cfls.length; i++) {
      RealGasPipeDecompression pipe = predictiveInsulatedAmbientWallPipe(2, true, 12, cfls[i]);
      pipe.runTransient(0.02, UUID.randomUUID());
      environmentHeat[i] = pipe.getCumulativeHeatTransferJ();
      double residual = pipe.getRemainingEnergyJ() + pipe.getReleasedEnergyJ() - pipe.getInitialEnergyJ()
          - pipe.getCumulativeHeatTransferJ();
      assertEquals(0.0, residual, Math.abs(pipe.getInitialEnergyJ()) * 3.0e-10);
      receipt.append(cfls[i]).append(',').append(environmentHeat[i]).append(',')
          .append(mean(pipe.getCylindricalInsulationTemperatureProfileK())).append(',').append(residual).append('\n');
    }
    assertTrue(Math.abs(environmentHeat[2] - environmentHeat[1]) <= Math.abs(environmentHeat[1] - environmentHeat[0]),
        receipt.toString());
    write("source-term-benchmarks", "real-gas-pipe-predictive-insulated-mixed-convection-cfl-refinement.csv",
        receipt.toString());

    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = predictiveInsulatedAmbientWallPipe(2, true, 8, 0.30);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-predictive-insulated-mixed-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-predictive-insulated-ambient-wall-linepack");
      } else {
        session = new SourceTermSession("real-predictive-insulated-mixed-linepack", process);
        session.addInventorySource("rupture", "real-predictive-insulated-ambient-wall-linepack");
      }
      session.runSteadyState();
      SourceTermFrame frame = session.step(0.01).get(0);
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("INSULATION_OUTER_SURFACE", provenance.get("pipeAmbientConvectionSurface").getAsString());
      assertEquals(0.013, provenance.get("pipeAmbientConvectionDiameterM").getAsDouble(), 1.0e-15);
      assertTrue(provenance.get("pipeHeatTransferBoundary").getAsString()
          .endsWith("_THROUGH_ONE_NODE_CAPACITIVE_CYLINDRICAL_INSULATION"));
      write("source-term-contract-fixtures", "real-gas-predictive-insulated-mixed-pipe-" + useModel + ".json",
          frame.toJson());
    }
  }

  @Test
  void documentedDistributedHeatConstructorIsExecutable() {
    SystemInterface fluid = gas(80.0);
    ProcessSystem process = new ProcessSystem();
    RealGasPipeDecompression heatedVesselAndPipe = new RealGasPipeDecompression("heated-vessel-fed-rupture", fluid,
        40.0, 0.15, 1.0, 101325.0, 0.01, 0.20, 25.0, 285.0, 12, 0.30);
    process.add(heatedVesselAndPipe);
    heatedVesselAndPipe.runTransient(0.02, UUID.randomUUID());
    assertTrue(heatedVesselAndPipe.hasDistributedWallHeatTransfer());
    assertTrue(Double.isFinite(heatedVesselAndPipe.getCumulativeHeatTransferJ()));
  }

  @Test
  void legacyClosedEndAndInvalidVesselConfigurationRemainExplicit() {
    RealGasPipeDecompression legacy = pipe(8);
    assertFalse(legacy.hasFiniteUpstreamVessel());
    assertEquals(0.0, legacy.getUpstreamVesselVolumeM3(), 0.0);
    assertEquals(0.0, legacy.getUpstreamVesselMassKg(), 0.0);
    assertThrows(IllegalArgumentException.class, () -> vesselPipe(Double.NaN, 8, 0.30));
    assertThrows(IllegalArgumentException.class, () -> vesselPipe(-0.10, 8, 0.30));
    assertThrows(IllegalArgumentException.class, () -> heatedPipe(-1.0, 300.0, 8, 0.30));
    assertThrows(IllegalArgumentException.class, () -> heatedPipe(50.0, 0.0, 8, 0.30));
    assertThrows(IllegalArgumentException.class, () -> heatedPipe(0.0, 300.0, 8, 0.30));
    assertThrows(IllegalArgumentException.class,
        () -> RealGasPipeDecompression.WallThermalBoundary.capacitive(0.0, 35.0, 45000.0, 330.0, 360.0));
    assertThrows(IllegalArgumentException.class,
        () -> RealGasPipeDecompression.WallThermalBoundary.capacitive(80.0, 35.0, -1.0, 330.0, 360.0));
    assertThrows(IllegalArgumentException.class, () -> RealGasPipeDecompression.WallThermalBoundary
        .cylindricalLumpedWall(0.15, 0.01, 7850.0, 500.0, 0.0, 80.0, 35.0, 330.0, 360.0));
    assertThrows(IllegalArgumentException.class, () -> RealGasPipeDecompression.WallThermalBoundary
        .cylindricalLumpedWall(0.15, 0.02, 7850.0, 500.0, 1.0, 1000.0, 35.0, 330.0, 360.0));
    assertThrows(IllegalArgumentException.class, () -> RealGasPipeDecompression.WallThermalBoundary
        .cylindricalTwoNodeWall(0.15, 0.01, 7850.0, 500.0, 0.0, 80.0, 35.0, 330.0, 360.0));
    assertThrows(IllegalArgumentException.class, () -> RealGasPipeDecompression.WallThermalBoundary
        .cylindricalRadialWall(0.15, 0.01, 7850.0, 500.0, 45.0, 80.0, 35.0, 330.0, 360.0, 1));
    assertThrows(IllegalArgumentException.class, () -> RealGasPipeDecompression.WallThermalBoundary
        .cylindricalRadialWall(0.15, 0.01, 7850.0, 500.0, 45.0, 80.0, 35.0, 330.0, 360.0, 21));
    RealGasPipeDecompression.WallThermalBoundary radial = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalTwoNodeWall(0.15, 0.02, 7850.0, 500.0, 1.0, 1000.0, 35.0, 330.0, 360.0);
    assertNotNull(radial);
    RealGasPipeDecompression.WallThermalBoundary mismatched = RealGasPipeDecompression.WallThermalBoundary
        .cylindricalLumpedWall(0.15, 0.01, 7850.0, 500.0, 45.0, 80.0, 35.0, 330.0, 360.0);
    assertThrows(IllegalArgumentException.class, () -> new RealGasPipeDecompression("mismatched-wall", gas(80.0), 40.0,
        0.16, 1.0, 101325.0, 0.01, 0.20, mismatched, 8, 0.30));
    assertThrows(IllegalArgumentException.class, () -> new RealGasPipeDecompression("mismatched-radial-wall", gas(80.0),
        40.0, 0.16, 1.0, 101325.0, 0.01, 0.20, radial, 8, 0.30));
  }

  @Test
  void bothProcessContainersEmitSchemaValidTransientFrames() throws Exception {
    for (boolean useModel : new boolean[] {false, true}) {
      RealGasPipeDecompression pipe = pipe(8);
      ProcessSystem process = new ProcessSystem();
      process.add(pipe);
      SourceTermSession session;
      if (useModel) {
        ProcessModel model = new ProcessModel();
        model.add("pipeline", process);
        session = new SourceTermSession("real-transient-linepack", model);
        session.addInventorySource("rupture", "pipeline", "real-linepack");
      } else {
        session = new SourceTermSession("real-transient-linepack", process);
        session.addInventorySource("rupture", "real-linepack");
      }
      SourceTermFrame steady = session.runSteadyState().get(0);
      assertTrue(steady.getStatus() == SourceTermFrame.Status.VALID
          || steady.getStatus() == SourceTermFrame.Status.VALID_WITH_WARNINGS, steady.toJson());
      SourceTermFrame frame = session.step(0.01).get(0);
      assertTrue(frame.getStatus() == SourceTermFrame.Status.VALID
          || frame.getStatus() == SourceTermFrame.Status.VALID_WITH_WARNINGS, frame.toJson());
      SourceTermFrame.verifyEnvelope(frame.toJson());
      JsonObject provenance = JsonParser.parseString(frame.toJson()).getAsJsonObject().getAsJsonObject("provenance");
      assertEquals("COUPLED_1D_REAL_GAS_PIPE_DECOMPRESSION_LINE_PACKING", provenance.get("releaseBasis").getAsString());
      assertEquals("EOS_VU_FINITE_VOLUME_LOCAL_LAX_FRIEDRICHS_V1", provenance.get("pipeIntegrator").getAsString());
      write("source-term-contract-fixtures", "real-gas-pipe-decompression-" + useModel + ".json", frame.toJson());
    }
  }

  @Test
  void isolationAndUnsupportedRegimesFailClosedAtomically() {
    RealGasPipeDecompression pipe = pipe(8);
    pipe.runTransient(0.01, UUID.randomUUID());
    pipe.setReleaseEnabled(false);
    double mass = pipe.getRemainingMassKg();
    double released = pipe.getReleasedMassKg();
    pipe.runTransient(0.01, UUID.randomUUID());
    assertEquals(mass, pipe.getRemainingMassKg(), mass * 1.0e-12);
    assertEquals(released, pipe.getReleasedMassKg(), 0.0);
    assertEquals(0.0, pipe.getReleaseResult().getMassFlowRateKgS(), 0.0);
    assertThrows(IllegalArgumentException.class, () -> pipe.runTransient(Double.NaN, UUID.randomUUID()));
    assertEquals(mass, pipe.getRemainingMassKg(), mass * 1.0e-12);
    ReleaseFlowResult stateless = pipe.getReleaseModel().calculate(pipe.getReleaseRequest());
    assertFalse(stateless.isUsable());
    assertEquals(ReleaseFlowResult.Status.UNSUPPORTED, stateless.getStatus());

    SystemInterface wet = new SystemSrkEos(250.0, 50.0);
    wet.addComponent("methane", 0.4);
    wet.addComponent("n-hexane", 0.6);
    wet.setMixingRule("classic");
    assertThrows(RuntimeException.class,
        () -> new RealGasPipeDecompression("wet", wet, 20.0, 0.1, 1.0, 101325.0, 0.01, 8, 0.3));
  }

  private static void write(String directoryName, String filename, String value) throws Exception {
    Path directory = Paths.get("target", directoryName);
    Files.createDirectories(directory);
    Files.write(directory.resolve(filename), value.getBytes(StandardCharsets.UTF_8));
  }

  private static double mean(double[] values) {
    double sum = 0.0;
    for (double value : values) {
      sum += value;
    }
    return sum / values.length;
  }
}

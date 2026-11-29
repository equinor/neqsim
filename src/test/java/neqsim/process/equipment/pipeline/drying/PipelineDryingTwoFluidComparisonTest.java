package neqsim.process.equipment.pipeline.drying;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.TwoFluidComponentConservationReport;
import neqsim.process.equipment.pipeline.TwoFluidComponentConservationReport.Phase;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.pipeline.twophasepipe.NonEquilibriumFilmTransfer;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.TimeIntegrator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * The plug-flow drying model and the two-fluid film route on the same film.
 *
 * <p>
 * A 5 km, 0.3 m line at 5 C holds a uniform film of 41.24 kg of water and 479.45 kg of MEG (92 wt% MEG, 0.1 mm) and is
 * purged with nitrogen holding 20 ppm of water at 10 bara and 0.86 kg/s. {@link TwoFluidPipe} gets the gas-side
 * coefficients that {@link PipelineDryingStudy} calculated.
 * </p>
 */
@Tag("slow")
class PipelineDryingTwoFluidComparisonTest {
  private static final double LENGTH = 5000.0;
  private static final double DIAMETER = 0.3;
  private static final double TEMPERATURE = 278.15;
  private static final double PRESSURE = 10.0;
  private static final double GAS_FLOW = 0.86;
  private static final double WATER_KG = 41.24;
  private static final double MEG_KG = 479.45;
  private static final int CELLS = 10;

  /** Both models send the gas out at the water content in equilibrium with the film, and take the water from it. */
  @Test
  void bothModelsDryTheSameFilmAtTheSameRate() {
    String[] liquid = {"water", "MEG"};
    PipelineDryingStudy study = new PipelineDryingStudy(purgeGas(), liquid, LENGTH, DIAMETER, CELLS);
    double[][] film = new double[CELLS][2];
    for (int cell = 0; cell < CELLS; cell++) {
      film[cell][0] = WATER_KG / LENGTH;
      film[cell][1] = MEG_KG / LENGTH;
    }
    study.setInitialFilm(film);
    study.setGasMassFlow(GAS_FLOW);
    study.setDrainage(false);
    PipelineDryingStudy.Result screening = study.run(3600.0, 600.0);
    double screeningWater = screening.getOutletMoleFractions(0)[1];
    double[] screeningLeft = screening.getRemainingKg(0);
    double screeningRate = (screeningLeft[0] - screeningLeft[screeningLeft.length - 1]) / 3600.0;

    SystemInterface filmLiquid = aqueousFilm();
    double thickness = (WATER_KG + MEG_KG) / LENGTH / filmLiquid.getPhase(0).getDensity("kg/m3") / (Math.PI * DIAMETER);
    assertEquals(1.0e-4, thickness, 0.1e-4);
    double[] holdup = new double[CELLS];
    Arrays.fill(holdup, 1.0 - Math.pow(1.0 - 2.0 * thickness / DIAMETER, 2));

    SystemInterface gas = purgeGas();
    new ThermodynamicOperations(gas).TPflash();
    gas.initProperties();
    Stream inlet = new Stream("dry nitrogen", gas);
    inlet.setFlowRate(GAS_FLOW, "kg/sec");
    inlet.setTemperature(TEMPERATURE, "K");
    inlet.setPressure(PRESSURE + 0.05, "bara");
    inlet.run();
    TwoFluidPipe pipe = new TwoFluidPipe("purged line", inlet);
    pipe.setLength(LENGTH);
    pipe.setDiameter(DIAMETER);
    pipe.setRoughness(45.0e-6);
    pipe.setNumberOfSections(CELLS);
    pipe.setCellFaceElevationProfile(new double[CELLS + 1]);
    pipe.setOutletPressure(PRESSURE, "bara");
    pipe.setEnableSlugTracking(false);
    pipe.setComponentTransportEnabled(true);
    pipe.setIncludeMassTransfer(true);
    pipe.setIncludeEnergyEquation(false);
    pipe.setTimeIntegrationMethod(TimeIntegrator.Method.EULER);
    pipe.setCflNumber(0.4);
    pipe.setMaximumTransientSubsteps(200000);
    pipe.setNonEquilibriumFilmTransfer(new NonEquilibriumFilmTransfer(liquid,
        new double[] {screening.getGasMassTransferCoefficient(0), screening.getGasMassTransferCoefficient(1)}, 1.0));
    pipe.setInitialAqueousFilm(filmLiquid, holdup);
    pipe.setTransactionalTransientEnabled(true);
    pipe.run();

    double carriedOut = 0.0;
    double fromFilm = 0.0;
    for (int interval = 0; interval < 3; interval++) {
      pipe.runTransient(600.0, UUID.randomUUID());
      TwoFluidComponentConservationReport report = pipe.getLastComponentConservationReport();
      assertTrue(report.isConverged(), report.getMessage());
      // The first intervals fill the gas in the line with water; the last one is the steady drying rate.
      carriedOut = (report.getOutletBoundaryMassKg(Phase.GAS, "water")
          - report.getInletBoundaryMassKg(Phase.GAS, "water")) / 600.0;
      fromFilm = -report.getInterphaseTransferKg(Phase.WATER, "water") / 600.0;
    }
    double twoFluidWater = pipe.getOutletComponentMassFraction(Phase.GAS, "water") * 28.0134 / 18.01528;

    assertEquals(199.0e-6, screeningWater, 4.0e-6, "screening: water in the outlet gas");
    assertEquals(screeningWater, twoFluidWater, 0.03 * screeningWater, "water in the outlet gas");
    assertEquals(screeningRate, carriedOut, 0.03 * screeningRate, "water carried out by the gas, kg/s");
    assertEquals(carriedOut, fromFilm, 0.03 * carriedOut, "water leaving the film, kg/s");
    assertEquals(GAS_FLOW, pipe.getGasMassFlowProfile()[CELLS - 1], 0.01 * GAS_FLOW, "purge flow held");
  }

  private static SystemInterface purgeGas() {
    SystemInterface gas = new SystemSrkCPAstatoil(TEMPERATURE, PRESSURE);
    gas.addComponent("nitrogen", 1.0);
    gas.addComponent("water", 20.0e-6);
    gas.addComponent("MEG", 1.0e-10);
    gas.setMixingRule(10);
    gas.setMultiPhaseCheck(true);
    return gas;
  }

  private static SystemInterface aqueousFilm() {
    SystemInterface fluid = new SystemSrkCPAstatoil(TEMPERATURE, PRESSURE);
    fluid.addComponent("nitrogen", 0.0);
    fluid.addComponent("water", WATER_KG / 0.01801528);
    fluid.addComponent("MEG", MEG_KG / 0.0620678);
    fluid.setMixingRule(10);
    fluid.setNumberOfPhases(1);
    fluid.setMaxNumberOfPhases(1);
    fluid.setForcePhaseTypes(true);
    fluid.init(0);
    fluid.setNumberOfPhases(1);
    fluid.setBeta(0, 1.0);
    fluid.setPhaseType(0, PhaseType.AQUEOUS);
    fluid.initProperties();
    return fluid;
  }
}

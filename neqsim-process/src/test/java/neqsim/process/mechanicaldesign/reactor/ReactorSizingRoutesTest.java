package neqsim.process.mechanicaldesign.reactor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.reactor.BiomassGasifier;
import neqsim.process.equipment.reactor.CO2ImpurityKineticReactor;
import neqsim.process.equipment.reactor.CatalyticTubeReformer;
import neqsim.process.equipment.reactor.Fermenter;
import neqsim.process.equipment.reactor.QuenchSection;
import neqsim.process.equipment.reactor.ReformerFurnace;
import neqsim.process.equipment.reactor.StirredTankReactor;
import neqsim.process.equipment.reactor.SulfurOxidationReactor;
import neqsim.process.equipment.reactor.WaterGasShiftReactor;
import neqsim.process.equipment.reactor.sulfurrecovery.ThermalIncinerator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.characterization.BiomassCharacterization;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Reconciles reactor equipment entry points and design-report units with independent sizing identities.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ReactorSizingRoutesTest {
  /**
   * Creates a flowed material stream for sizing.
   *
   * @param temperature inlet temperature in kelvin
   * @return solved gas stream
   */
  private Stream gas(double temperature) {
    SystemSrkEos system = new SystemSrkEos(temperature, 5.0);
    system.addComponent("methane", 1.0);
    system.setMixingRule("classic");
    Stream feed = new Stream("feed", system);
    feed.setFlowRate(100.0, "kg/hr");
    feed.run();
    return feed;
  }

  /** A residence-time specification uses actual inlet volume flow, fill and excludes catalyst. */
  @Test
  void stirredTankAndInheritedFermenterUseSpecifiedProcessBasis() {
    Stream inlet = gas(300.0);
    StirredTankReactor tank = new StirredTankReactor("tank", inlet);
    ReactorMechanicalDesign design = tank.getMechanicalDesign();
    assertThrows(IllegalStateException.class, design::calcDesign);
    tank.setResidenceTime(30.0, "min");
    design.setWorkingFillFraction(0.8);
    tank.initMechanicalDesign();
    assertSame(design, tank.getMechanicalDesign());
    design.calcDesign();
    assertEquals(inlet.getFlowRate("m3/hr") * 0.5 / 0.8, design.getVolumeTotal(), 1.0e-8);
    assertEquals(0.0, design.getCatalystMass(), 0.0);
    assertEquals(0, design.getNumberOfBeds());
    assertTrue(design.getEmptyVesselWeight() > 0.0);
    Fermenter fermenter = new Fermenter("fermenter", inlet);
    fermenter.setVesselVolume(17.0);
    fermenter.getMechanicalDesign().calcDesign();
    assertEquals(17.0, fermenter.getMechanicalDesign().getVolumeTotal(), 1.0e-8);
  }

  /** Fixed-bed space velocity uses the explicitly selected standard feed volume, independent of operating pressure. */
  @Test
  void catalystBedMassUsesDeclaredStandardSpaceVelocity() {
    Stream inlet = gas(400.0);
    WaterGasShiftReactor shift = new WaterGasShiftReactor("shift", inlet);
    ReactorMechanicalDesign design = shift.getMechanicalDesign();
    assertThrows(IllegalStateException.class, design::calcDesign);
    design.setStandardGasHourlySpaceVelocity(2000.0);
    design.setAllowableStressMPa(100.0);
    design.setCatalystBulkDensity(700.0);
    design.calcDesign();
    double volume = inlet.getFlowRate("Sm3/hr") / 2000.0;
    assertEquals(volume, design.getCatalystVolume(), 1.0e-10);
    assertEquals(volume * 700.0, design.getCatalystMass(), 1.0e-8);
    assertTrue(design.toDesignDataJson().contains("reaction_vessel"));
    assertTrue(design.getShellThickness() > 0.0);
    assertThrows(IllegalArgumentException.class, () -> design.setStandardGasHourlySpaceVelocity(Double.NaN));
  }

  /** Fixed tube count, area, metal and the ceiling of the required parallel count use explicit SI units. */
  @Test
  void reactorTubesAndFurnaceAgreeOnTheCoilScope() {
    ReformerFurnace furnace = new ReformerFurnace("furnace");
    furnace.setTubeGeometry(8.0, 0.1, 10);
    TubularReactorMechanicalDesign coil = furnace.getMechanicalDesign();
    assertEquals("", coil.getSizeDescription());
    coil.setTubeStock(10.0, 8000.0);
    coil.calcDesign();
    assertEquals(10.0 * Math.PI * 0.1 * 8.0, coil.getInsideAreaM2(), 1.0e-10);
    assertEquals(10.0 * Math.PI * 0.1 * 0.1 * 8.0 / 4.0, coil.getVolumeTotal(), 1.0e-10);
    assertEquals(10.0 * Math.PI / 4.0 * (0.12 * 0.12 - 0.1 * 0.1) * 8.0 * 8000.0, coil.getWeightTotal(), 1.0e-8);
    assertEquals(11, coil.tubesForRequiredVolume(coil.getVolumeTotal() * 1.05));
    CatalyticTubeReformer tubes = new CatalyticTubeReformer("tubes");
    tubes.setTubeGeometry(8.0, 0.1, 10);
    tubes.getMechanicalDesign().calcDesign();
    assertEquals(coil.getVolumeTotal(), tubes.getMechanicalDesign().getVolumeTotal(), 0.0);
    assertTrue(coil.toDesignDataJson().contains("parallel_reaction_tubes"));
    assertTrue(coil.getSizeDescription().contains("10 tubes"));
    assertTrue(coil.getScopeDescription().contains("package weight"));
    assertThrows(IllegalArgumentException.class, () -> coil.setTubeStock(0.0, 8000.0));
  }

  /** Switching a laboratory model to pipeline residence time makes laboratory tube dimensions unavailable. */
  @Test
  void experimentalTubeNeverMixesPipelineLengthAndLaboratoryDiameter() {
    CO2ImpurityKineticReactor reactor = new CO2ImpurityKineticReactor("test");
    TubularReactorMechanicalDesign design = reactor.getMechanicalDesign();
    assertThrows(IllegalStateException.class, design::calcDesign);
    reactor.setReactorGeometry(5.0, 250.0, 250.0);
    design.calcDesign();
    assertEquals(0.00025, design.getVolumeTotal(), 1.0e-12);
    assertEquals(0.05, design.getInnerDiameter(), 1.0e-12);
    reactor.setReactorLength(300.0);
    assertThrows(IllegalStateException.class, design::calcDesign);
    assertEquals(0.0, design.getVolumeTotal(), 0.0);
  }

  /** Homogeneous reaction sizing uses inlet space time and no packed catalyst. */
  @Test
  void homogeneousReactorUsesSpecifiedSpaceTime() {
    Stream inlet = gas(320.0);
    ReactorMechanicalDesign design = new SulfurOxidationReactor("reaction", inlet).getMechanicalDesign();
    assertThrows(IllegalStateException.class, design::calcDesign);
    design.setInletSpaceTimeSeconds(30.0);
    design.setAllowableStressMPa(150.0);
    design.calcDesign();
    assertEquals(inlet.getFlowRate("m3/hr") / 120.0, design.getVolumeTotal(), 1.0e-10);
    assertEquals(0.0, design.getBedPressureDrop(), 0.0);
  }

  /** Clear chamber volume uses hot product density and the hot volumetric flow after chemical conversion. */
  @Test
  void chamberUsesActualHotFlowFromSolvedIncinerator() {
    ThermalIncinerator incinerator = new ThermalIncinerator("incinerator", gas(350.0));
    ReactionChamberMechanicalDesign chamber = incinerator.getMechanicalDesign();
    chamber.setHotZoneBasis(2.0, 3.0);
    assertThrows(IllegalStateException.class, chamber::calcDesign);
    incinerator.run();
    chamber.calcDesign();
    assertEquals(incinerator.getOutletStream().getFlowRate("m3/hr") * 2.0 / 3600.0, chamber.getVolumeTotal(), 1.0e-10);
    assertEquals(3.0, chamber.getTantanLength() / chamber.getInnerDiameter(), 1.0e-10);
    assertEquals(0.0, chamber.getWeightVessel(), 0.0);
  }

  /** Direct-contact quench coolant requirement closes the heat balance. */
  @Test
  void quenchComputesCoolantRateFromEnthalpyGain() {
    QuenchSection quench = new QuenchSection("quench", gas(650.0));
    quench.setTargetTemperature(340.0);
    QuenchMechanicalDesign design = quench.getMechanicalDesign();
    assertThrows(IllegalStateException.class, design::calcDesign);
    quench.run();
    design.setCoolantEnthalpyRiseKJPerKg(500.0);
    design.calcDesign();
    assertTrue(design.getCoolantMassFlowKgS() > 0.0);
    assertEquals(quench.getHeatRemoved("kW"), design.getCoolantMassFlowKgS() * 500.0, 1.0e-7);
  }

  /** Gasifier active bed dry inventory and bulk volume use the dry feed and the project design basis. */
  @Test
  void solidsBedClosesDryFeedMassAndBulkVolume() {
    BiomassGasifier gasifier = new BiomassGasifier("gasifier");
    SolidsReactorMechanicalDesign design = gasifier.getMechanicalDesign();
    assertThrows(IllegalStateException.class, design::calcDesign);
    gasifier.setBiomass(BiomassCharacterization.library("wood_chips"), 100.0);
    design.setBedBasis(0.5, 250.0, 3.0);
    design.calcDesign();
    assertEquals(50.0, design.getSolidsInventoryKg(), 0.0);
    assertEquals(0.2, design.getVolumeTotal(), 1.0e-10);
    assertEquals(3.0, design.getTantanLength() / design.getInnerDiameter(), 1.0e-10);
  }
}

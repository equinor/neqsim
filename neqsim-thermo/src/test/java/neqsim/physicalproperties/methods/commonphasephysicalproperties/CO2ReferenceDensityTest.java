package neqsim.physicalproperties.methods.commonphasephysicalproperties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemEOSCGEos;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSpanWagnerEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks that the pure-CO2 transport correlations get a reference density with every equation of state, and that a
 * viscosity or conductivity model that does not fit the phase is reported (EvenSol/NeqSim-Colab#938).
 *
 * <p>
 * Reference values are from CoolProp 8 (HEOS), which uses Span-Wagner (1996) for density, Laesecke and Muzny (2017) for
 * viscosity and Huber et al. (2016) for thermal conductivity.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class CO2ReferenceDensityTest {

  /**
   * Creates a flashed pure-CO2 fluid with initialized physical properties.
   *
   * @param eos short name of the equation of state
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return flashed fluid
   */
  private static SystemInterface carbonDioxide(String eos, double temperature, double pressure) {
    SystemInterface fluid;
    switch (eos) {
    case "SRK":
      fluid = new SystemSrkEos(temperature, pressure);
      break;
    case "PR":
      fluid = new SystemPrEos(temperature, pressure);
      break;
    case "CPA":
      fluid = new SystemSrkCPAstatoil(temperature, pressure);
      break;
    case "GERG":
      fluid = new SystemGERG2008Eos(temperature, pressure);
      break;
    default:
      fluid = new SystemEOSCGEos(temperature, pressure);
      break;
    }
    fluid.addComponent("CO2", 1.0);
    fluid.setMixingRule("CPA".equals(eos) ? 10 : 2);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initPhysicalProperties();
    return fluid;
  }

  /**
   * Selects the CO2 reference correlations in a phase and recalculates it.
   *
   * @param phase pure-CO2 phase
   */
  private static void useReferenceCorrelations(PhaseInterface phase) {
    phase.getPhysicalProperties().setViscosityModel("CO2Model");
    phase.getPhysicalProperties().setConductivityModel("CO2Model");
    phase.initPhysicalProperties();
  }

  /**
   * Gas, liquid, dense and supercritical states must not depend on the equation of state of the phase. The conductivity
   * tolerance is the accuracy of the polynomial in NeqSim, not of the density.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param viscosity reference viscosity in cP
   * @param conductivity reference thermal conductivity in W/(m K)
   */
  @ParameterizedTest
  @CsvSource({"283.15, 10, 0.014282, 0.016098", "283.15, 80, 0.093578, 0.10469", "283.15, 100, 0.098167, 0.10815",
      "283.15, 140, 0.10615, 0.11411", "283.15, 200, 0.11645, 0.12160", "250, 400, 0.21082, 0.17043"})
  void transportPropertiesDoNotDependOnTheEquationOfState(double temperature, double pressure, double viscosity,
      double conductivity) {
    for (String eos : new String[] {"SRK", "PR", "CPA", "GERG", "EOS-CG"}) {
      PhaseInterface phase = carbonDioxide(eos, temperature, pressure).getPhase(0);
      useReferenceCorrelations(phase);
      assertEquals(viscosity, phase.getViscosity("cP"), 0.002 * viscosity, eos);
      assertEquals(conductivity, phase.getPhysicalProperties().getConductivity(), 0.02 * conductivity, eos);
      assertEquals("", phase.getPhysicalProperties().getViscosityModelWarning(), eos);
      assertEquals("", phase.getPhysicalProperties().getConductivityModelWarning(), eos);
    }
  }

  /**
   * The SRK and reference saturation pressures differ. Both equilibrium phases must still keep their own root, also
   * when one of them is slightly metastable in the reference equation.
   *
   * @throws Exception if the bubble point is not found
   */
  @Test
  void saturatedPhasesKeepTheirOwnDensityRoot() throws Exception {
    SystemInterface fluid = new SystemSrkEos(283.15, 45.0);
    fluid.addComponent("CO2", 1.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    fluid.init(1);
    double lightest = Double.POSITIVE_INFINITY;
    double densest = 0.0;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      double density = CO2ReferenceDensity.getMassDensity(fluid.getPhase(i));
      lightest = Math.min(lightest, density);
      densest = Math.max(densest, density);
    }
    assertEquals(2, fluid.getNumberOfPhases());
    // CoolProp at saturation and 283.15 K: 135.2 and 861.1 kg/m3.
    assertEquals(135.2, lightest, 7.0);
    assertEquals(861.1, densest, 7.0);
  }

  /** A cubic phase with an unusable density still gives the reference state, whatever its label is. */
  @Test
  void unusablePhaseDensityFallsBackToTheReferenceState() {
    for (double unusable : new double[] {Double.NaN, 0.0, -1.0, Double.POSITIVE_INFINITY}) {
      PhaseInterface phase = carbonDioxide("SRK", 283.15, 100.0).getPhase(0);
      phase.setMolarVolume(unusable);
      assertEquals(920.5, CO2ReferenceDensity.getMassDensity(phase), 1.0, "molar volume " + unusable);
    }
  }

  /** Reference-EOS phases keep the density they were solved with. */
  @Test
  void referencePhasesKeepTheirDensity() {
    PhaseInterface gerg = carbonDioxide("GERG", 283.15, 100.0).getPhase(0);
    assertEquals(gerg.getDensity(), CO2ReferenceDensity.getMassDensity(gerg), 0.0);
    SystemInterface spanWagner = new SystemSpanWagnerEos(283.15, 100.0);
    new ThermodynamicOperations(spanWagner).TPflash();
    PhaseInterface phase = spanWagner.getPhase(0);
    assertEquals(phase.getDensity(), CO2ReferenceDensity.getMassDensity(phase), 0.0);
  }

  /**
   * An unknown name keeps the selected viscosity model and is reported until a known name is selected.
   *
   * @param name unknown model name
   */
  @ParameterizedTest
  @ValueSource(strings = {"no such model", "co2model", ""})
  void unknownViscosityModelIsReported(String name) {
    PhaseInterface phase = carbonDioxide("SRK", 283.15, 100.0).getPhase(0);
    useReferenceCorrelations(phase);
    double before = phase.getViscosity("cP");
    PhysicalProperties properties = phase.getPhysicalProperties();
    properties.setViscosityModel(name);
    phase.initPhysicalProperties();
    assertEquals(before, phase.getViscosity("cP"), 0.0);
    assertTrue(properties.getViscosityModelWarning().contains("'" + name + "'"));
    assertTrue(properties.getViscosityModelWarning().contains("CO2ViscosityMethod"));
    assertEquals(properties.getViscosityModelWarning(), properties.clone().getViscosityModelWarning());
    properties.setViscosityModel("CO2Model");
    assertEquals("", properties.getViscosityModelWarning());
  }

  /** A null name is an unknown name and not a crash, for both properties. */
  @Test
  void nullAndUnknownConductivityNamesAreReported() {
    PhysicalProperties properties = carbonDioxide("SRK", 283.15, 100.0).getPhase(0).getPhysicalProperties();
    properties.setViscosityModel(null);
    assertTrue(properties.getViscosityModelWarning().contains("null"));
    for (String name : new String[] {null, "no such model"}) {
      properties.setConductivityModel(name);
      assertTrue(properties.getConductivityModelWarning().contains("'" + name + "'"));
      assertTrue(properties.getConductivityModelWarning().contains("PFCT"));
    }
    properties.setConductivityModel("PFCT");
    assertEquals("", properties.getConductivityModelWarning());
  }

  /** Friction theory is reported on a multiparameter equation, where it is about half the reference, but not on SRK. */
  @Test
  void frictionTheoryIsReportedOnReferenceEquations() {
    for (String eos : new String[] {"GERG", "EOS-CG", "SRK", "PR"}) {
      PhysicalProperties properties = carbonDioxide(eos, 283.15, 100.0).getPhase(0).getPhysicalProperties();
      properties.setViscosityModel("friction theory");
      boolean cubic = "SRK".equals(eos) || "PR".equals(eos);
      assertEquals(cubic, properties.getViscosityModelWarning().isEmpty(), eos);
    }
  }

  /** The conductivity polynomial is reported above its temperature range. */
  @Test
  void hotCarbonDioxideConductivityIsReported() {
    PhysicalProperties warm = carbonDioxide("SRK", 315.0, 200.0).getPhase(0).getPhysicalProperties();
    warm.setConductivityModel("CO2Model");
    assertEquals("", warm.getConductivityModelWarning());
    PhysicalProperties hot = carbonDioxide("SRK", 400.0, 200.0).getPhase(0).getPhysicalProperties();
    hot.setConductivityModel("CO2Model");
    assertTrue(hot.getConductivityModelWarning().contains("320"));
  }

  /** The pure-CO2 viscosity model is reported for a mixture, because the calculation is refused there. */
  @Test
  void carbonDioxideModelIsReportedForMixtures() {
    SystemInterface mixture = new SystemSrkEos(283.15, 100.0);
    mixture.addComponent("CO2", 0.97);
    mixture.addComponent("nitrogen", 0.03);
    mixture.setMixingRule("classic");
    new ThermodynamicOperations(mixture).TPflash();
    PhysicalProperties properties = mixture.getPhase(0).getPhysicalProperties();
    properties.setViscosityModel("CO2Model");
    assertTrue(properties.getViscosityModelWarning().contains("pure CO2 only"));
  }
}

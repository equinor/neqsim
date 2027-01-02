package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.component.ComponentSAFTVRMie;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSAFTVRMie;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks the composition and volume derivatives of the SAFT-VR Mie Helmholtz energy, and results that depend on them.
 *
 * <p>
 * The sum of the mole derivatives is correct even when the derivatives of the single components are wrong. Each
 * derivative is therefore compared with a difference of the Helmholtz energy itself.
 * </p>
 *
 * @author esol
 * @version 1.0
 */
class MieCompositionDerivativesTest {
  /** Volume unit of NeqSim per m3. */
  private static final double VOLUME_UNIT = 1.0e5;

  /**
   * Creates a single phase at a given molar density.
   *
   * @param temperature temperature in K
   * @param density density in mol/m3
   * @param names component names
   * @param moles moles of each component
   * @return the initialized phase
   */
  private static PhaseSAFTVRMie createPhase(double temperature, double density, String[] names, double[] moles) {
    SystemInterface fluid = new SystemSAFTVRMie(temperature, 50.0);
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], moles[i]);
    }
    fluid.setMixingRule("classic");
    fluid.init(0);
    fluid.setNumberOfPhases(1);
    PhaseSAFTVRMie phase = (PhaseSAFTVRMie) fluid.getPhase(0);
    double total = 0.0;
    for (double amount : moles) {
      total += amount;
    }
    for (int i = 0; i < names.length; i++) {
      phase.getComponent(i).setx(moles[i] / total);
    }
    phase.setConstantPhaseVolume(true);
    phase.calcMolarVolume(false);
    phase.setTemperature(temperature);
    phase.setTotalVolume(total * VOLUME_UNIT / density);
    phase.init(total, names.length, 3, PhaseType.LIQUID, 1.0);
    return phase;
  }

  /**
   * Creates the same phase with other moles of one component at the same total volume.
   *
   * @param base the phase to change
   * @param component component index
   * @param change added moles
   * @return the changed phase
   */
  private static PhaseSAFTVRMie addMoles(PhaseSAFTVRMie base, int component, double change) {
    PhaseSAFTVRMie phase = base.clone();
    double volume = base.getMolarVolume() * base.getNumberOfMolesInPhase();
    ((ComponentSAFTVRMie) phase.getComponent(component))
        .setMolesInPhase(base.getComponent(component).getNumberOfMolesInPhase() + change);
    phase.numberOfMolesInPhase = base.getNumberOfMolesInPhase() + change;
    phase.setConstantPhaseVolume(false);
    phase.setMolarVolume(volume / phase.getNumberOfMolesInPhase());
    phase.volInit();
    return phase;
  }

  /**
   * Returns the mole derivative of the Helmholtz energy.
   *
   * @param phase the phase
   * @param component component index
   * @return the derivative
   */
  private static double moleDerivative(PhaseSAFTVRMie phase, int component) {
    return ((ComponentEosInterface) phase.getComponent(component)).dFdN(phase, phase.getNumberOfComponents(),
        phase.getTemperature(), phase.getPressure());
  }

  /**
   * Returns the phases of the derivative tests, which cover chains, a monomer, association and a trace component.
   *
   * @return the phases
   */
  private static PhaseSAFTVRMie[] testPhases() {
    return new PhaseSAFTVRMie[] {
        createPhase(300.0, 7600.0, new String[] {"nitrogen", "n-hexane"}, new double[] {0.2, 0.8}),
        createPhase(300.0, 6500.0, new String[] {"CO2", "n-hexane", "n-octane"}, new double[] {0.6, 0.6, 0.8}),
        createPhase(330.0, 9000.0, new String[] {"methane", "propane"}, new double[] {0.5, 0.5}),
        createPhase(350.0, 45000.0, new String[] {"water", "CO2"}, new double[] {0.9, 0.1}),
        createPhase(300.0, 50000.0, new String[] {"water", "methane"}, new double[] {1.0, 1.0e-8}),
        createPhase(300.0, 1500.0, new String[] {"methane", "n-hexane"}, new double[] {1.0, 1.0e-12})};
  }

  @Test
  void moleDerivativesAgreeWithTheHelmholtzEnergy() {
    for (PhaseSAFTVRMie phase : testPhases()) {
      for (int i = 0; i < phase.getNumberOfComponents(); i++) {
        double step = 1.0e-3 * phase.getNumberOfMolesInPhase();
        // A trace component can only be increased, so the formula uses states on one side.
        double f0 = phase.getF();
        double f1 = addMoles(phase, i, step).getF();
        double f2 = addMoles(phase, i, 2.0 * step).getF();
        double f3 = addMoles(phase, i, 3.0 * step).getF();
        double f4 = addMoles(phase, i, 4.0 * step).getF();
        double expected = (-25.0 * f0 + 48.0 * f1 - 36.0 * f2 + 16.0 * f3 - 3.0 * f4) / (12.0 * step);
        assertEquals(expected, moleDerivative(phase, i), 1.0e-6 * Math.max(1.0, Math.abs(expected)),
            phase.getComponent(i).getComponentName());
      }
    }
  }

  @Test
  void secondDerivativesAgreeWithTheFirstDerivatives() {
    for (PhaseSAFTVRMie phase : testPhases()) {
      int count = phase.getNumberOfComponents();
      double volume = phase.getMolarVolume() * phase.getNumberOfMolesInPhase();
      for (int i = 0; i < count; i++) {
        double eulerSum = volume * phase.dFdNdV(i);
        double size = Math.abs(eulerSum);
        for (int j = 0; j < count; j++) {
          double step = 1.0e-4 * phase.getNumberOfMolesInPhase();
          double expected = (-3.0 * moleDerivative(phase, i) + 4.0 * moleDerivative(addMoles(phase, j, step), i)
              - moleDerivative(addMoles(phase, j, 2.0 * step), i)) / (2.0 * step);
          double actual = phase.dFdNdN(i, j);
          assertEquals(expected, actual, 1.0e-4 * Math.max(1.0, Math.abs(expected)), "pair " + i + " " + j);
          assertEquals(actual, phase.dFdNdN(j, i), 1.0e-10 * Math.max(1.0, Math.abs(actual)));
          double term = phase.getComponent(j).getNumberOfMolesInPhase() * actual;
          eulerSum += term;
          size += Math.abs(term);
        }
        // dF/dn_i does not change when all moles and the volume are scaled (Euler's theorem).
        double tolerance = phase.getUseASSOC() > 0 ? 1.0e-6 : 1.0e-12;
        assertEquals(0.0, eulerSum, tolerance * size);
      }
    }
  }

  @Test
  void volumeDerivativesAreConsistent() {
    for (PhaseSAFTVRMie phase : testPhases()) {
      double moles = phase.getNumberOfMolesInPhase();
      double step = 1.0e-4 * phase.getMolarVolume();
      PhaseSAFTVRMie[] shifted = {phase.clone(), phase.clone()};
      for (int k = 0; k < 2; k++) {
        shifted[k].setConstantPhaseVolume(false);
        shifted[k].setMolarVolume(phase.getMolarVolume() + (k == 0 ? step : -step));
        shifted[k].volInit();
      }
      double width = 2.0 * step * moles;
      double second = (shifted[0].dFdV() - shifted[1].dFdV()) / width;
      double third = (shifted[0].dFdVdV() - shifted[1].dFdVdV()) / width;
      assertEquals((shifted[0].getF() - shifted[1].getF()) / width, phase.dFdV(), 1.0e-6 * Math.abs(phase.dFdV()));
      assertEquals(second, phase.dFdVdV(), 1.0e-5 * Math.abs(second));
      assertEquals(third, phase.dFdVdVdV(), 1.0e-4 * Math.abs(third));
    }
  }

  @ParameterizedTest
  @CsvSource({"methane,1e-12", "methane,0.62", "n-hexane,1e-12", "n-hexane,0.62"})
  void statesOutsideTheContactValueCorrelationAreFinite(String name, double packing) {
    PhaseSAFTVRMie phase = createPhase(300.0, 1000.0, new String[] {name, "nitrogen"}, new double[] {0.5, 0.5});
    double density = 1000.0 * packing / phase.getNSAFT();
    PhaseSAFTVRMie extreme = createPhase(300.0, density, new String[] {name, "nitrogen"}, new double[] {0.5, 0.5});
    assertEquals(packing, extreme.getNSAFT(), 1.0e-9 * packing);
    assertTrue(Double.isFinite(extreme.getF()));
    assertTrue(Double.isFinite(extreme.dFdNdN(0, 1)));
    assertTrue(Double.isFinite(extreme.dFdVdVdV()));
  }

  /**
   * Compares critical points of pure fluids with those of teqp 0.23.2 (NIST) for the same parameters.
   *
   * @param name component name
   * @param temperature critical temperature of teqp in K
   * @param pressure critical pressure of teqp in bara
   */
  @ParameterizedTest
  @CsvSource({"methane,195.1550,51.320", "propane,375.9945,47.596", "CO2,319.0676,80.458", "n-hexane,515.1222,34.254"})
  void pureCriticalPointsAgreeWithTeqp(String name, double temperature, double pressure) {
    SystemInterface fluid = new SystemSAFTVRMie(300.0, 50.0);
    fluid.addComponent(name, 1.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).criticalPointFlash();
    assertEquals(temperature, fluid.getTemperature(), 1.0e-3);
    assertEquals(pressure, fluid.getPressure(), 1.0e-3 * pressure);
  }

  @Test
  void waterDissolvesARealisticAmountOfMethane() {
    SystemInterface fluid = new SystemSAFTVRMie(298.15, 50.0);
    fluid.addComponent("methane", 0.5);
    fluid.addComponent("water", 0.5);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    assertEquals(2, fluid.getNumberOfPhases());
    // Measured solubility is about 0.001. Without binary parameters only the order of magnitude can be expected.
    double solubility = fluid.getPhase(1).getComponent("methane").getx();
    assertTrue(solubility > 3.0e-4 && solubility < 3.0e-3, "methane in water " + solubility);
  }
}

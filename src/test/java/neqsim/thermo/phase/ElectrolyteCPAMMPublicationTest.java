package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.commons.lang3.SerializationUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.component.ComponentSrkCPAMM;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM.DielectricMixingRule;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM.IonSolventModel;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.util.constants.IonParametersMM;

/**
 * Publication equations, thermodynamic identities and independent density checks for CPA-MM.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ElectrolyteCPAMMPublicationTest {
  /**
   * Creates a homogeneous liquid with fixed amounts. Born energy is independent of volume in this model.
   *
   * @param rule dielectric mixing rule
   * @param t temperature in kelvin
   * @param meg amount of monoethylene glycol in moles
   * @param reverse add water second
   * @return aqueous phase
   */
  private static PhaseElectrolyteCPAMM solvent(DielectricMixingRule rule, double t, double meg, boolean reverse) {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(t, 50.0);
    fluid.setDielectricMixingRule(rule);
    if (reverse) {
      fluid.addComponent("MEG", meg);
    }
    fluid.addComponent("water", 1.0);
    if (!reverse) {
      fluid.addComponent("MEG", meg);
    }
    fluid.addComponent("K+", 0.02);
    fluid.addComponent("Cl-", 0.02);
    fluid.setMixingRule(10);
    fluid.setForceSinglePhase(PhaseType.AQUEOUS);
    fluid.init(3);
    return (PhaseElectrolyteCPAMM) fluid.getPhase(0);
  }

  /**
   * Returns the MEG chemical potential from the Born term alone.
   *
   * @param phase aqueous test phase
   * @return derivative of the reduced Born energy
   */
  private static double bornN(PhaseElectrolyteCPAMM phase) {
    ComponentSrkCPAMM meg = (ComponentSrkCPAMM) phase.getComponent("MEG");
    return meg.dFBorndN(phase, 4, phase.getTemperature(), phase.getPressure());
  }

  /**
   * Compares mixed derivatives with centered differences. The same fractions must apply to both electrostatic terms.
   *
   * @param rule solvent dielectric mixing rule
   */
  @ParameterizedTest
  @EnumSource(DielectricMixingRule.class)
  void bornDerivativesFollowSolventRule(DielectricMixingRule rule) {
    double t = 298.15;
    double h = 1e-5;
    double dt = 0.01;
    PhaseElectrolyteCPAMM phase = solvent(rule, t, 0.2, false);
    PhaseElectrolyteCPAMM reversed = solvent(rule, t, 0.2, true);
    PhaseElectrolyteCPAMM more = solvent(rule, t, 0.2 + h, false);
    PhaseElectrolyteCPAMM less = solvent(rule, t, 0.2 - h, false);
    PhaseElectrolyteCPAMM hot = solvent(rule, t + dt, 0.2, false);
    PhaseElectrolyteCPAMM cold = solvent(rule, t - dt, 0.2, false);
    ComponentSrkCPAMM meg = (ComponentSrkCPAMM) phase.getComponent("MEG");
    assertEquals(phase.getSolventPermittivity(), reversed.getSolventPermittivity(), 1e-12);
    assertEquals(bornN(phase), bornN(reversed), 1e-12);
    assertEquals(phase.FDebyeHuckel(), reversed.FDebyeHuckel(), 1e-10);
    assertEquals((more.FBorn() - less.FBorn()) / (2 * h), bornN(phase), 2e-9);
    assertEquals((bornN(more) - bornN(less)) / (2 * h), meg.dFBorndNdN(1, phase, 4, t, 50), 2e-9);
    assertEquals((bornN(hot) - bornN(cold)) / (2 * dt), meg.dFBorndNdT(phase, 4, t, 50), 2e-11);
    assertEquals((hot.dFBorndT() - cold.dFBorndT()) / (2 * dt), phase.dFBorndTdT(), 2e-11);
    assertEquals((hot.FBornX() - cold.FBornX()) / (2 * dt), phase.FBornXT(), 2e-18);
    assertEquals(0.0, phase.FBornN(), 0.0);
    assertEquals(0.0, phase.FDebyeHuckelN(), 0.0);
  }

  /**
   * Prepares a chloride solution with one kilogram of water.
   *
   * @param ion divalent cation
   * @param na NaCl molality
   * @param m divalent chloride molality
   * @param pressure absolute pressure in bar
   * @param densityFit use the joint fit
   * @return initialized homogeneous liquid
   */
  private static SystemElectrolyteCPAMM brine(String ion, double na, double m, double pressure, boolean densityFit) {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, pressure);
    if (densityFit) {
      fluid.setIonSolventModel(IonSolventModel.HURON_VIDAL_DENSITY);
    }
    fluid.addComponent("water", 1.0 / 0.01801528);
    if (na > 0) {
      fluid.addComponent("Na+", na);
    }
    fluid.addComponent(ion, m);
    fluid.addComponent("Cl-", na + 2 * m);
    fluid.setMixingRule(10);
    fluid.setForceSinglePhase(PhaseType.AQUEOUS);
    fluid.init(3);
    return fluid;
  }

  /** Checks the negative charging integral in Maribo-Mogensen (2014), equations 4.16 and 4.17. */
  @Test
  void chargingIntegralAndPressureUseTheSameDiameters() {
    SystemElectrolyteCPAMM fluid = brine("Ca++", 1.0, 0.7, 50, true);
    fluid.setIonSpecificDebyeHuckel(true);
    fluid.init(3);
    PhaseElectrolyteCPAMM phase = (PhaseElectrolyteCPAMM) fluid.getPhase(0);
    double kappa = phase.getKappa();
    double volume = phase.getMolarVolume() * phase.getNumberOfMolesInPhase() * 1e-5;
    double sum = 0.0;
    double derivative = 0.0;
    double strength = 0.0;
    double euler = 0.0;
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      ComponentInterface c = phase.getComponent(i);
      double weight = c.getNumberOfMolesInPhase() * c.getIonicCharge() * c.getIonicCharge();
      double d = c.getLennardJonesMolecularDiameter() * 1e-10;
      double x = kappa * d;
      sum += weight * (Math.log1p(x) - x + x * x / 2.0) / (d * d * d);
      derivative += weight * kappa * kappa / (1.0 + x);
      strength += weight;
      euler += c.getNumberOfMolesInPhase() * phase.getDebyeHuckelDerivativeN(i);
    }
    double factor = -volume / (4.0 * Math.PI * ThermodynamicConstantsInterface.avagadroNumber * strength);
    assertEquals(factor * sum, phase.FDebyeHuckel(), 1e-11);
    assertEquals(factor * derivative * kappa / (2 * strength), phase.FDebyeHuckelX(), 1e-11);
    assertEquals(phase.FDebyeHuckel(), euler + volume * 1e5 * phase.dFDebyeHuckeldV(), 1e-10);
    assertEquals(50.0, phase.calcPressure(), 1e-5);
    assertTrue(phase.getMolalMeanIonicActivity(1, 3) > 0.0);
    assertTrue(((PhaseElectrolyteCPAMM) phase.getRefPhase(1)).isIonSpecificDebyeHuckel());
    assertEquals(IonSolventModel.HURON_VIDAL_DENSITY,
        ((PhaseElectrolyteCPAMM) phase.getRefPhase(1)).getIonSolventModel());
  }

  /** Checks Qiblawey and Abu-Jdayil (2010) table 1 and Zezin et al. (2014) dataset 1, independent of the fit. */
  @Test
  void densityFitTransfersToMixedSalts() {
    SystemElectrolyteCPAMM mg = brine("Mg++", 1.2439, 2.7076, 1.01, true);
    assertEquals(1206.5, mg.getPhase(0).getDensity(), 6.0, "10.1021/je100111w, density in kg/m3");
    SystemElectrolyteCPAMM ca = brine("Ca++", 0.10014, 3.001, 1.0, true);
    SystemElectrolyteCPAMM water = new SystemElectrolyteCPAMM(298.15, 1.0);
    water.addComponent("water", 1.0 / 0.01801528);
    water.setMixingRule(10);
    water.setForceSinglePhase(PhaseType.AQUEOUS);
    water.init(3);
    assertEquals(231.63, ca.getPhase(0).getDensity() - water.getPhase(0).getDensity(), 21.0,
        "10.1021/je500371u, density increment in kg/m3");
  }

  /** Existing and serialized fluids keep their parameter choice. Unsupported ions fail before changing inventory. */
  @Test
  void parameterSelectionIsLocalAndReversible() {
    SystemElectrolyteCPAMM standard = brine("Mg++", 0, 1, 10, false);
    double density = standard.getPhase(0).getDensity();
    SystemElectrolyteCPAMM trial = SerializationUtils.clone(standard);
    trial.setIonSolventModel(IonSolventModel.HURON_VIDAL_DENSITY);
    trial.init(3);
    assertTrue(trial.getPhase(0).getDensity() > density + 15);
    assertEquals(IonSolventModel.HURON_VIDAL, standard.getIonSolventModel());
    assertEquals(3.749, IonParametersMM.getHuronVidalIonData("Mg++").sigma, 0.0);
    assertEquals(2.4967, IonParametersMM.getHuronVidalIonData("Mg2+", true).sigma, 0.0);
    assertEquals(2.6616, IonParametersMM.getHuronVidalIonData("Ca2+", true).sigma, 0.0);
    assertEquals(density, standard.getPhase(0).getDensity(), 0.0);
    assertThrows(IllegalStateException.class, () -> trial.addComponent("SO4--", 0.001));
    assertEquals(3, trial.getNumberOfComponents());
    trial.setIonSolventModel(IonSolventModel.HURON_VIDAL);
    trial.init(3);
    assertEquals(density, trial.getPhase(0).getDensity(), 1e-7);
  }
}

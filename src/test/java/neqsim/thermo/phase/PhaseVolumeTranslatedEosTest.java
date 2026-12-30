package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.component.ComponentVolumeTranslatedInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEosvolcor;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemSrkEosvolcor;
import neqsim.thermo.system.SystemUMRCPAvolcor;

/**
 * Contract tests for shared volume-translation lifecycle, SRK root solving, clone isolation, and serialization across
 * {@link PhasePrEosvolcor}, {@link PhaseSrkEosvolcor}, and {@link PhaseUMRCPAvolcor}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PhaseVolumeTranslatedEosTest {
  /**
   * Verifies that PR and SRK translated phases close EOS pressure and partial molar volumes on the very first
   * initialization after composition, mole scale, or phase-fraction changes.
   *
   * @param model selector ({@code "PR"} or {@code "SRK"})
   */
  @ParameterizedTest
  @ValueSource(strings = {"PR", "SRK"})
  void translationUsesCurrentPhaseStateOnFirstInitialization(String model) {
    SystemInterface system = "PR".equals(model) ? new SystemPrEosvolcor(300.0, 50.0)
        : new SystemSrkEosvolcor(300.0, 50.0);
    system.addComponent("methane", 0.7);
    system.addComponent("n-butane", 0.3);
    system.setMixingRule("classic");
    system.init(0);

    double[] cTValues = {4.0e-5, 2.5e-5};
    for (int p = 0; p < system.getNumberOfPhases(); p++) {
      for (int c = 0; c < 2; c++) {
        system.getPhase(p).getComponent(c).setVolumeCorrectionT(cTValues[c]);
      }
    }

    PhaseVolumeTranslatedInterface phase = (PhaseVolumeTranslatedInterface) system.getPhase(0);
    for (int level : new int[] {1, 2, 3}) {
      for (double[] state : new double[][] {{1.0, 0.8, 0.7}, {1.0, 0.02, 0.35}, {100.0, 0.8, 0.9}}) {
        phase.getComponent(0).setx(state[2]);
        phase.getComponent(1).setx(1.0 - state[2]);
        phase.init(state[0], 2, level, PhaseType.GAS, state[1]);

        assertEquals(50.0, phase.calcPressure(), 1.0e-7,
            model + " first init level " + level + " must close EOS pressure");

        double expectedC = 0.0;
        double expectedCT = 0.0;
        double partialVolume = 0.0;
        double[] logPhi = new double[2];
        for (int comp = 0; comp < 2; comp++) {
          ComponentVolumeTranslatedInterface translated = (ComponentVolumeTranslatedInterface) phase.getComponent(comp);
          expectedC += translated.getNumberOfMolesInPhase() * translated.getc();
          expectedCT += translated.getNumberOfMolesInPhase() * translated.getcT();
          partialVolume += translated.getx() * translated.getVoli();
          assertEquals(translated.getc(), translated.getCi(), 1.0e-12, "Ci must reflect current phase state");
          if (level >= 2) {
            assertEquals(cTValues[comp], translated.getCiT(), 1.0e-12, "CiT must reflect current phase state");
          }
          if (level >= 3) {
            for (int other = 0; other < 2; other++) {
              assertEquals(0.0, translated.getCij(other), 1.0e-12, "linear translation Cij must be zero");
            }
          }
          logPhi[comp] = Math.log(translated.fugcoef(phase));
        }

        assertEquals(expectedC, phase.getC(), Math.max(1.0e-12, Math.abs(expectedC) * 1.0e-12));
        assertEquals(expectedCT, phase.getCT(), Math.max(1.0e-12, Math.abs(expectedCT) * 1.0e-12));
        double volume = phase.getMolarVolume();
        assertEquals(volume, partialVolume, Math.abs(volume) * 1.0e-9,
            "partial molar volumes must consume current Ci on first initialization");

        // Repeating init must not repair a stale translation.
        phase.init(state[0], 2, level, PhaseType.GAS, state[1]);
        assertEquals(volume, phase.getMolarVolume(), Math.abs(volume) * 1.0e-10);
        for (int comp = 0; comp < 2; comp++) {
          assertEquals(logPhi[comp], Math.log(phase.getComponent(comp).fugcoef(phase)), 1.0e-10);
        }
      }
    }
  }

  /**
   * Verifies that a translated SRK liquid root below the covolume {@code B/n} is solved analytically and remains
   * mechanically stable.
   */
  @Test
  void srkLiquidRootBelowCovolumeRemainsOnTheLiquidBranch() {
    SystemInterface reference = new SystemSrkEos(280.0, 1.0);
    SystemInterface translated = new SystemSrkEosvolcor(280.0, 1.0);
    for (SystemInterface fluid : new SystemInterface[] {reference, translated}) {
      fluid.addComponent("cumene", 1.0);
      for (int phase = 0; phase < fluid.getMaxNumberOfPhases(); phase++) {
        fluid.getPhase(phase).getComponent(0).setRacketZ(0.22);
      }
      fluid.setMixingRule("classic");
      fluid.init(0);
      fluid.setBeta(0.5);
      fluid.init(3);
    }

    PhaseSrkEosvolcor liquid = (PhaseSrkEosvolcor) translated.getPhase(1);
    double volume = liquid.getMolarVolume();
    double covolume = liquid.getB() / liquid.getNumberOfMolesInPhase();
    assertTrue(volume > 0.0 && volume < covolume, "physical translated SRK liquid root lies below B/n");
    assertEquals(reference.getPhase(1).getMolarVolume(), volume + liquid.getc(), 1.0e-7);
    assertEquals(1.0, liquid.calcPressure(), 1.0e-7);
    assertTrue(liquid.dFdVdV() > 0.0, "translated SRK liquid root must be mechanically stable");
  }

  /**
   * Checks that cloned translated phases isolate their derivative caches and scalar translation state from mutations on
   * the clone.
   *
   * @param model selector ({@code "PR"}, {@code "SRK"}, or {@code "UMR-CPA"})
   */
  @ParameterizedTest
  @ValueSource(strings = {"PR", "SRK", "UMR-CPA"})
  void clonedPhaseIsolatesTranslationCaches(String model) {
    SystemInterface system = createTwoComponentSystem(model);
    system.init(3);
    PhaseVolumeTranslatedInterface original = (PhaseVolumeTranslatedInterface) system.getPhase(0);
    double origC = original.getC();
    double origCT = original.getCT();
    double origCi0 = original.calcCi(0, original, 300.0, 50.0, 2);
    double origCi1 = original.calcCi(1, original, 300.0, 50.0, 2);
    double origVol = original.getMolarVolume();

    PhaseVolumeTranslatedInterface clone = (PhaseVolumeTranslatedInterface) original.clone();
    clone.getComponent(0).setx(0.2);
    clone.getComponent(1).setx(0.8);
    clone.getComponent(0).setVolumeCorrection(original.getComponent(0).getVolumeCorrection() + 1.0e-3);
    clone.init(5.0, 2, 3, PhaseType.GAS, 0.5);

    assertEquals(origC, original.getC(), 0.0);
    assertEquals(origCT, original.getCT(), 0.0);
    assertEquals(origCi0, original.calcCi(0, original, 300.0, 50.0, 2), 0.0);
    assertEquals(origCi1, original.calcCi(1, original, 300.0, 50.0, 2), 0.0);
    assertEquals(origVol, original.getMolarVolume(), 0.0);
  }

  /**
   * Checks serialization round-trip preserves translation state and rebuilds transient derivative caches cleanly.
   *
   * @param model selector ({@code "PR"}, {@code "SRK"}, or {@code "UMR-CPA"})
   * @throws Exception if serialization fails
   */
  @ParameterizedTest
  @ValueSource(strings = {"PR", "SRK", "UMR-CPA"})
  void serializationRoundTripPreservesTranslationAndRebuildsCaches(String model) throws Exception {
    SystemInterface system = createTwoComponentSystem(model);
    system.init(3);
    PhaseVolumeTranslatedInterface original = (PhaseVolumeTranslatedInterface) system.getPhase(0);
    double origC = original.getC();
    double origCT = original.getCT();
    double origCi0 = original.calcCi(0, original, 300.0, 50.0, 2);
    double origCiT0 = original.calcCiT(0, original, 300.0, 50.0, 2);
    double origCij01 = original.calcCij(0, 1, original, 300.0, 50.0, 2);
    double origPressure = original.calcPressure();
    double origDfDt = original.dFdT();

    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
      out.writeObject(original);
    }
    PhaseVolumeTranslatedInterface restored;
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      restored = (PhaseVolumeTranslatedInterface) in.readObject();
    }

    assertEquals(origC, restored.getC(), 1.0e-15);
    assertEquals(origCT, restored.getCT(), 1.0e-15);
    assertEquals(origPressure, restored.calcPressure(), 1.0e-12);
    assertEquals(origDfDt, restored.dFdT(), 1.0e-12);
    assertEquals(origCi0, restored.calcCi(0, restored, 300.0, 50.0, 2), 1.0e-15);
    assertEquals(origCiT0, restored.calcCiT(0, restored, 300.0, 50.0, 2), 1.0e-15);
    assertEquals(origCij01, restored.calcCij(0, 1, restored, 300.0, 50.0, 2), 1.0e-15);
  }

  /**
   * Builds a two-component system for the requested translated EOS model.
   *
   * @param model selector ({@code "PR"}, {@code "SRK"}, or {@code "UMR-CPA"})
   * @return configured system ready for initialization
   */
  private static SystemInterface createTwoComponentSystem(String model) {
    SystemInterface system;
    if ("PR".equals(model)) {
      system = new SystemPrEosvolcor(300.0, 50.0);
    } else if ("SRK".equals(model)) {
      system = new SystemSrkEosvolcor(300.0, 50.0);
    } else {
      system = new SystemUMRCPAvolcor(300.0, 50.0);
    }
    system.addComponent("methane", 0.7);
    system.addComponent("ethane", 0.3);
    if ("UMR-CPA".equals(model)) {
      system.setMixingRule("HV", "UNIFAC_UMRPRU");
    } else {
      system.setMixingRule("classic");
    }
    system.init(0);
    if (!"UMR-CPA".equals(model)) {
      for (int p = 0; p < system.getNumberOfPhases(); p++) {
        system.getPhase(p).getComponent(0).setVolumeCorrectionT(3.0e-5);
        system.getPhase(p).getComponent(1).setVolumeCorrectionT(1.5e-5);
      }
    }
    return system;
  }
}

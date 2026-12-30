package neqsim.thermo.phase;

import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.component.ComponentVolumeTranslatedInterface;
import neqsim.util.exception.IsNaNException;
import neqsim.util.exception.TooManyIterationsException;

/**
 * Shared cubic volume-translation primitives, analytical translated volume solver, and derivative cache used by
 * {@link PhasePrEosvolcor}, {@link PhaseSrkEosvolcor}, and {@link PhaseUMRCPAvolcor}.
 *
 * <p>
 * The static methods evaluate the translated cubic Helmholtz primitives and derivatives directly against a
 * {@link PhaseEos} instance without altering untranslated EOS classes. Instances of this class hold only the lazily
 * populated mole-number derivative caches ({@code C_i}, {@code C_iT}, {@code C_ij}) and are owned via a
 * {@code private transient} field on each volume-translated phase so that clones and deserialized instances never share
 * mutable cache arrays.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class CubicVolumeTranslation {
  /** Cached first mole-number derivatives {@code dC/dn_i}. */
  private double[] cachedCi;
  /** Cached cross temperature and mole-number derivatives {@code d^2C/(dn_i dT)}. */
  private double[] cachedCiT;
  /** Cached second mole-number derivatives {@code d^2C/(dn_i dn_j)}. */
  private double[][] cachedCij;

  /**
   * Creates an empty volume-translation derivative cache.
   */
  CubicVolumeTranslation() {
  }

  /**
   * Clears all cached mole-number translation derivatives so they are recomputed for the next phase state.
   */
  void invalidate() {
    cachedCi = null;
    cachedCiT = null;
    cachedCij = null;
  }

  /**
   * Evaluates the extensive mixture volume translation parameter {@code C}.
   *
   * @param owner volume-translated phase supplying pair hooks when subclassed
   * @param phase phase whose component inventory is aggregated
   * @param numbcomp number of components
   * @param useLinearFastPath {@code true} when {@code owner} uses the built-in arithmetic rule {@code (c_i + c_j) / 2}
   * @return extensive mixture volume translation parameter {@code C}
   */
  static double calcC(PhaseVolumeTranslatedInterface owner, PhaseInterface phase, int numbcomp,
      boolean useLinearFastPath) {
    double locC = 0.0;
    ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
    if (useLinearFastPath) {
      double componentMoles = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        double moles = compArray[i].getNumberOfMolesInPhase();
        componentMoles += moles;
        locC += moles * ((ComponentVolumeTranslatedInterface) compArray[i]).getc();
      }
      locC *= componentMoles;
    } else {
      for (int i = 0; i < numbcomp; i++) {
        for (int j = 0; j < numbcomp; j++) {
          locC += compArray[i].getNumberOfMolesInPhase() * compArray[j].getNumberOfMolesInPhase()
              * owner.getcij(compArray[i], compArray[j]);
        }
      }
    }
    return locC / phase.getNumberOfMolesInPhase();
  }

  /**
   * Evaluates the temperature derivative {@code dC/dT} of the extensive mixture volume translation parameter.
   *
   * @param owner volume-translated phase supplying pair hooks when subclassed
   * @param phase phase whose component inventory is aggregated
   * @param numbcomp number of components
   * @param useLinearFastPath {@code true} when {@code owner} uses the built-in arithmetic rule
   * @return temperature derivative {@code dC/dT}
   */
  static double calcCT(PhaseVolumeTranslatedInterface owner, PhaseInterface phase, int numbcomp,
      boolean useLinearFastPath) {
    double locCT = 0.0;
    ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
    if (useLinearFastPath) {
      double componentMoles = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        double moles = compArray[i].getNumberOfMolesInPhase();
        componentMoles += moles;
        locCT += moles * ((ComponentVolumeTranslatedInterface) compArray[i]).getcT();
      }
      return componentMoles * locCT / phase.getNumberOfMolesInPhase();
    }
    for (int i = 0; i < numbcomp; i++) {
      for (int j = 0; j < numbcomp; j++) {
        locCT += compArray[i].getNumberOfMolesInPhase() * compArray[j].getNumberOfMolesInPhase()
            * owner.getcijT(compArray[i], compArray[j]);
      }
    }
    return locCT / phase.getNumberOfMolesInPhase();
  }

  /**
   * Returns the cached first mole-number derivative {@code C_i} for the requested component.
   *
   * @param owner owning volume-translated phase
   * @param compNumb component index
   * @param numbcomp number of components
   * @param useLinearFastPath {@code true} when {@code owner} uses the built-in arithmetic rule
   * @return {@code dC/dn_i}
   */
  double calcCi(PhaseVolumeTranslatedInterface owner, int compNumb, int numbcomp, boolean useLinearFastPath) {
    ensureCiCache(owner, numbcomp, useLinearFastPath);
    return cachedCi[compNumb];
  }

  /**
   * Returns the cached cross temperature and mole-number derivative {@code C_iT} for the requested component.
   *
   * @param owner owning volume-translated phase
   * @param compNumb component index
   * @param numbcomp number of components
   * @param useLinearFastPath {@code true} when {@code owner} uses the built-in arithmetic rule
   * @return {@code d^2C/(dn_i dT)}
   */
  double calcCiT(PhaseVolumeTranslatedInterface owner, int compNumb, int numbcomp, boolean useLinearFastPath) {
    ensureCiTCache(owner, numbcomp, useLinearFastPath);
    return cachedCiT[compNumb];
  }

  /**
   * Returns the cached second mole-number derivative {@code C_ij} for the requested component pair.
   *
   * @param owner owning volume-translated phase
   * @param compNumb first component index
   * @param compNumbj second component index
   * @param numbcomp number of components
   * @param useLinearFastPath {@code true} when {@code owner} uses the built-in arithmetic rule
   * @return {@code d^2C/(dn_i dn_j)}
   */
  double calcCij(PhaseVolumeTranslatedInterface owner, int compNumb, int compNumbj, int numbcomp,
      boolean useLinearFastPath) {
    ensureCijCache(owner, numbcomp, useLinearFastPath);
    return cachedCij[compNumb][compNumbj];
  }

  /**
   * Populates the {@code C_i} cache if absent or smaller than {@code numbcomp}.
   *
   * @param owner owning volume-translated phase
   * @param numbcomp number of components
   * @param useLinearFastPath {@code true} when {@code owner} uses the built-in arithmetic rule
   */
  private void ensureCiCache(PhaseVolumeTranslatedInterface owner, int numbcomp, boolean useLinearFastPath) {
    if (cachedCi != null && cachedCi.length >= numbcomp) {
      return;
    }
    cachedCi = new double[numbcomp];
    ComponentEosInterface[] compArray = (ComponentEosInterface[]) owner.getcomponentArray();
    double totalMolesInPhase = owner.getNumberOfMolesInPhase();
    if (useLinearFastPath) {
      double componentMoles = 0.0;
      double weightedTranslation = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        double moles = compArray[i].getNumberOfMolesInPhase();
        componentMoles += moles;
        weightedTranslation += moles * ((ComponentVolumeTranslatedInterface) compArray[i]).getc();
      }
      for (int i = 0; i < numbcomp; i++) {
        cachedCi[i] = (componentMoles * ((ComponentVolumeTranslatedInterface) compArray[i]).getc() + weightedTranslation
            - owner.getC()) / totalMolesInPhase;
      }
      return;
    }
    for (int i = 0; i < numbcomp; i++) {
      double ciVal = 0.0;
      for (int j = 0; j < numbcomp; j++) {
        ciVal += compArray[j].getNumberOfMolesInPhase() * owner.getcij(compArray[i], compArray[j]);
      }
      cachedCi[i] = (2.0 * ciVal - owner.getC()) / totalMolesInPhase;
    }
  }

  /**
   * Populates the {@code C_iT} cache if absent or smaller than {@code numbcomp}.
   *
   * @param owner owning volume-translated phase
   * @param numbcomp number of components
   * @param useLinearFastPath {@code true} when {@code owner} uses the built-in arithmetic rule
   */
  private void ensureCiTCache(PhaseVolumeTranslatedInterface owner, int numbcomp, boolean useLinearFastPath) {
    if (cachedCiT != null && cachedCiT.length >= numbcomp) {
      return;
    }
    cachedCiT = new double[numbcomp];
    ComponentEosInterface[] compArray = (ComponentEosInterface[]) owner.getcomponentArray();
    double totalMolesInPhase = owner.getNumberOfMolesInPhase();
    if (useLinearFastPath) {
      double componentMoles = 0.0;
      double weightedTranslationT = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        double moles = compArray[i].getNumberOfMolesInPhase();
        componentMoles += moles;
        weightedTranslationT += moles * ((ComponentVolumeTranslatedInterface) compArray[i]).getcT();
      }
      for (int i = 0; i < numbcomp; i++) {
        cachedCiT[i] = (componentMoles * ((ComponentVolumeTranslatedInterface) compArray[i]).getcT()
            + weightedTranslationT - owner.getCT()) / totalMolesInPhase;
      }
      return;
    }
    for (int i = 0; i < numbcomp; i++) {
      double ciTVal = 0.0;
      for (int j = 0; j < numbcomp; j++) {
        ciTVal += compArray[j].getNumberOfMolesInPhase() * owner.getcijT(compArray[i], compArray[j]);
      }
      cachedCiT[i] = (2.0 * ciTVal - owner.getCT()) / totalMolesInPhase;
    }
  }

  /**
   * Populates the {@code C_ij} cache if absent or smaller than {@code numbcomp}.
   *
   * @param owner owning volume-translated phase
   * @param numbcomp number of components
   * @param useLinearFastPath {@code true} when {@code owner} uses the built-in arithmetic rule
   */
  private void ensureCijCache(PhaseVolumeTranslatedInterface owner, int numbcomp, boolean useLinearFastPath) {
    if (cachedCij != null && cachedCij.length >= numbcomp) {
      return;
    }
    cachedCij = new double[numbcomp][numbcomp];
    ensureCiCache(owner, numbcomp, useLinearFastPath);
    ComponentEosInterface[] compArray = (ComponentEosInterface[]) owner.getcomponentArray();
    double totalMolesInPhase = owner.getNumberOfMolesInPhase();
    for (int i = 0; i < numbcomp; i++) {
      for (int j = 0; j < numbcomp; j++) {
        double cij = owner.getcij(compArray[i], compArray[j]);
        // A later component may not have reached Finit yet; use the current phase derivative cache.
        cachedCij[i][j] = (2.0 * cij - cachedCi[i] - cachedCi[j]) / totalMolesInPhase;
      }
    }
  }

  /**
   * Solves the untranslated cubic equation analytically and applies the mixture volume translation.
   *
   * <p>
   * A translated liquid molar volume can be smaller than the co-volume {@code B / n}, so the iterative solver's
   * {@code B / V &lt; 1} bound must not be applied to the translated root.
   * </p>
   *
   * @param phase cubic EOS phase
   * @param pressure pressure in bara
   * @param temperature temperature in K
   * @param pt requested vapor or liquid root
   * @param extensiveC extensive mixture volume translation parameter {@code C}
   * @return translated molar volume in NeqSim internal units
   * @throws IsNaNException if the translated root is non-finite or non-positive
   * @throws TooManyIterationsException if the cubic solver fails
   */
  static double calcMolarVolume(PhaseEos phase, double pressure, double temperature, PhaseType pt, double extensiveC)
      throws IsNaNException, TooManyIterationsException {
    double volume = phase.molarVolumeAnalytical(pressure, temperature, pt) - extensiveC / phase.numberOfMolesInPhase;
    if (!Double.isFinite(volume) || volume <= 0.0) {
      throw new IsNaNException(phase, "molarVolume", "translated molar volume");
    }
    phase.setMolarVolume(volume);
    phase.Z = pressure * volume / (ThermodynamicConstantsInterface.R * temperature);
    return volume;
  }

  /**
   * Evaluates the translated repulsive primitive {@code g = ln(1 - (b - c) / v)}.
   *
   * @param phase cubic EOS phase
   * @param molarC molar volume translation parameter {@code c}
   * @return {@code g}
   */
  static double calcG(PhaseEos phase, double molarC) {
    return Math.log(1.0 - (phase.getb() - molarC) / phase.molarVolume);
  }

  /**
   * Evaluates the translated attractive primitive {@code f}.
   *
   * @param phase cubic EOS phase
   * @param molarC molar volume translation parameter {@code c}
   * @return {@code f}
   */
  static double calcF(PhaseEos phase, double molarC) {
    return 1.0 / (ThermodynamicConstantsInterface.R * phase.getB() * (phase.delta1 - phase.delta2))
        * Math.log((1.0 + (phase.delta1 * phase.getb() + molarC) / phase.molarVolume)
            / (1.0 + (phase.delta2 * phase.getb() + molarC) / phase.molarVolume));
  }

  /**
   * Evaluates {@code dg/dV} with volume translation.
   *
   * @param phase cubic EOS phase
   * @param extensiveC extensive volume translation parameter {@code C}
   * @param molarC molar volume translation parameter {@code c}
   * @return {@code dg/dV}
   */
  static double calcGv(PhaseEos phase, double extensiveC, double molarC) {
    return (phase.getb() - molarC)
        / (phase.molarVolume * (phase.numberOfMolesInPhase * phase.molarVolume + extensiveC - phase.getB()));
  }

  /**
   * Evaluates {@code d^2g/dV^2} with volume translation.
   *
   * @param phase cubic EOS phase
   * @param extensiveC extensive volume translation parameter {@code C}
   * @return {@code d^2g/dV^2}
   */
  static double calcGvv(PhaseEos phase, double extensiveC) {
    double val1 = phase.numberOfMolesInPhase * phase.getMolarVolume();
    double val2 = val1 + extensiveC - phase.getB();
    return -1.0 / (val2 * val2) + 1.0 / (val1 * val1);
  }

  /**
   * Evaluates {@code d^3g/dV^3} with volume translation.
   *
   * @param phase cubic EOS phase
   * @param extensiveC extensive volume translation parameter {@code C}
   * @return {@code d^3g/dV^3}
   */
  static double calcGvvv(PhaseEos phase, double extensiveC) {
    double val1 = phase.numberOfMolesInPhase * phase.getMolarVolume();
    double val2 = val1 + extensiveC - phase.getB();
    return 2.0 / (val2 * val2 * val2) - 2.0 / (val1 * val1 * val1);
  }

  /**
   * Evaluates {@code df/dV} with volume translation.
   *
   * @param phase cubic EOS phase
   * @param extensiveC extensive volume translation parameter {@code C}
   * @return {@code df/dV}
   */
  static double calcFv(PhaseEos phase, double extensiveC) {
    return -1.0 / (ThermodynamicConstantsInterface.R
        * (phase.numberOfMolesInPhase * phase.molarVolume + phase.delta1 * phase.getB() + extensiveC)
        * (phase.numberOfMolesInPhase * phase.molarVolume + phase.delta2 * phase.getB() + extensiveC));
  }

  /**
   * Evaluates {@code d^2f/dV^2} with volume translation.
   *
   * @param phase cubic EOS phase
   * @param extensiveC extensive volume translation parameter {@code C}
   * @return {@code d^2f/dV^2}
   */
  static double calcFvv(PhaseEos phase, double extensiveC) {
    double val1 = phase.numberOfMolesInPhase * phase.molarVolume + phase.delta1 * phase.getB() + extensiveC;
    double val2 = phase.numberOfMolesInPhase * phase.molarVolume + phase.delta2 * phase.getB() + extensiveC;
    return 1.0 / (ThermodynamicConstantsInterface.R * phase.getB() * (phase.delta1 - phase.delta2))
        * (-1.0 / (val1 * val1) + 1.0 / (val2 * val2));
  }

  /**
   * Evaluates {@code d^3f/dV^3} with volume translation.
   *
   * @param phase cubic EOS phase
   * @param extensiveC extensive volume translation parameter {@code C}
   * @return {@code d^3f/dV^3}
   */
  static double calcFvvv(PhaseEos phase, double extensiveC) {
    double val1 = phase.numberOfMolesInPhase * phase.molarVolume + phase.getB() * phase.delta1 + extensiveC;
    double val2 = phase.numberOfMolesInPhase * phase.molarVolume + phase.getB() * phase.delta2 + extensiveC;
    return 1.0 / (ThermodynamicConstantsInterface.R * phase.getB() * (phase.delta1 - phase.delta2))
        * (2.0 / (val1 * val1 * val1) - 2.0 / (val2 * val2 * val2));
  }

  /**
   * Evaluates {@code dg/dB} with volume translation.
   *
   * @param phase cubic EOS phase
   * @param extensiveC extensive volume translation parameter {@code C}
   * @return {@code dg/dB}
   */
  static double calcGb(PhaseEos phase, double extensiveC) {
    return -1.0 / (phase.numberOfMolesInPhase * phase.molarVolume - phase.getB() + extensiveC);
  }

  /**
   * Evaluates {@code df/dB} with volume translation.
   *
   * @param phase cubic EOS phase
   * @param extensiveC extensive volume translation parameter {@code C}
   * @return {@code df/dB}
   */
  static double calcFb(PhaseEos phase, double extensiveC) {
    return -(phase.calcf() + (phase.numberOfMolesInPhase * phase.molarVolume + extensiveC) * phase.fv()) / phase.getB();
  }

  /**
   * Evaluates {@code d^2f/(dB dV)} with volume translation.
   *
   * @param phase cubic EOS phase
   * @param extensiveC extensive volume translation parameter {@code C}
   * @return {@code d^2f/(dB dV)}
   */
  static double calcFbv(PhaseEos phase, double extensiveC) {
    return -(2.0 * phase.fv() + (phase.numberOfMolesInPhase * phase.molarVolume + extensiveC) * phase.fVV())
        / phase.getB();
  }

  /**
   * Evaluates {@code d^2f/dB^2} with volume translation.
   *
   * @param phase cubic EOS phase
   * @param extensiveC extensive volume translation parameter {@code C}
   * @return {@code d^2f/dB^2}
   */
  static double calcFbb(PhaseEos phase, double extensiveC) {
    return -(2.0 * phase.fb() + (phase.numberOfMolesInPhase * phase.molarVolume + extensiveC) * phase.fBV())
        / phase.getB();
  }

  /**
   * Evaluates {@code d^2g/(dB dV)} with volume translation.
   *
   * @param phase cubic EOS phase
   * @param extensiveC extensive volume translation parameter {@code C}
   * @return {@code d^2g/(dB dV)}
   */
  static double calcGbv(PhaseEos phase, double extensiveC) {
    double val = phase.numberOfMolesInPhase * phase.getMolarVolume() - phase.getB() + extensiveC;
    return 1.0 / (val * val);
  }

  /**
   * Evaluates {@code d^2g/dB^2} with volume translation.
   *
   * @param phase cubic EOS phase
   * @param extensiveC extensive volume translation parameter {@code C}
   * @return {@code d^2g/dB^2}
   */
  static double calcGbb(PhaseEos phase, double extensiveC) {
    double val = phase.numberOfMolesInPhase * phase.getMolarVolume() - phase.getB() + extensiveC;
    return -1.0 / (val * val);
  }

  /**
   * Evaluates the cubic contribution to {@code dF/dT} including the translation temperature derivative.
   *
   * @param phase volume-translated phase
   * @return cubic {@code dF/dT}
   */
  static double calcDfDt(PhaseVolumeTranslatedInterface phase) {
    return phase.FT() + phase.FD() * phase.getAT() + phase.FC() * phase.getCT();
  }

  /**
   * Evaluates the cubic contribution to {@code d^2F/(dT dV)} including the translation temperature derivative.
   *
   * @param phase volume-translated phase
   * @return cubic {@code d^2F/(dT dV)}
   */
  static double calcDfDtDv(PhaseVolumeTranslatedInterface phase) {
    return phase.FTV() + phase.FDV() * phase.getAT() + phase.FCV() * phase.getCT();
  }

  /**
   * Evaluates the cubic contribution to {@code d^2F/dT^2} including the translation temperature derivatives.
   *
   * @param phase volume-translated phase
   * @return cubic {@code d^2F/dT^2}
   */
  static double calcDfDtDt(PhaseVolumeTranslatedInterface phase) {
    double ct = phase.getCT();
    return phase.FTT() + 2.0 * phase.FDT() * phase.getAT() + phase.FD() * phase.getATT() + 2.0 * phase.FTC() * ct
        + phase.FCC() * ct * ct + phase.FC() * phase.getCTT() + 2.0 * phase.FCD() * ct * phase.getAT();
  }
}

/*
 * System_SRK_EOS.java
 *
 * Created on 8. april 2000, 23:14
 */

package neqsim.thermo.component;

import neqsim.thermo.ThermodynamicModelSettings;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseVolumeTranslatedInterface;

/**
 * ComponentSrkvolcor class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class ComponentSrkvolcor extends ComponentSrk implements ComponentVolumeTranslatedInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Pure-component volume-translation parameter. */
  private double c;

  /** Temperature derivative of the volume-translation parameter. */
  private double cT;
  // private double calcc;

  /** Component-indexed volume-translation interaction parameters. */
  public double[] Cij = new double[ThermodynamicModelSettings.MAX_NUMBER_OF_COMPONENTS];

  /** Calculated pure-component volume-translation parameter. */
  public double Ci = 0;

  /** Temperature derivative of the calculated pure-component parameter. */
  private double CiT = 0;

  /**
   * Constructor for ComponentSrkvolcor.
   *
   * @param number a int. Not used.
   * @param TC Critical temperature [K]
   * @param PC Critical pressure [bara]
   * @param M Molar mass
   * @param a Acentric factor
   * @param moles Total number of moles of component.
   */
  public ComponentSrkvolcor(int number, double TC, double PC, double M, double a, double moles) {
    super(number, TC, PC, M, a, moles);
  }

  /**
   * calcc.
   *
   * @return a double
   */
  public double calcc() {
    return getVolumeCorrection();
  }

  // derivative of translation with regards to temperature
  /**
   * calccT.
   *
   * @return a double
   */
  public double calccT() {
    return super.getVolumeCorrectionT();
  }

  // second derivative of translation with regards to temperature*temperature
  /**
   * calccTT.
   *
   * @return a double
   */
  public double calccTT() {
    return 0.;
  }

  /**
   * Constructor for ComponentSrkvolcor.
   *
   * @param name Name of component.
   * @param moles Total number of moles of component.
   * @param molesInPhase Number of moles in phase.
   * @param compIndex Index number of component in phase object component array.
   */
  public ComponentSrkvolcor(String name, double moles, double molesInPhase, int compIndex) {
    super(name, moles, molesInPhase, compIndex);
    c = calcc();
    cT = calccT();
  }

  /** {@inheritDoc} */
  @Override
  public void init(double temp, double pres, double totMoles, double beta, int initType) {
    super.init(temp, pres, totMoles, beta, initType);
    c = calcc();
    cT = calccT();
  }

  /** {@inheritDoc} */
  @Override
  public double getVolumeCorrection() {
    return super.getVolumeCorrection();
  }

  /** {@inheritDoc} */
  @Override
  public double getc() {
    return c;
  }

  /** {@inheritDoc} */
  @Override
  public double getcT() {
    return cT;
  }

  // derivative of C with regards to mole fraction
  /** {@inheritDoc} */
  @Override
  public void Finit(PhaseInterface phase, double temp, double pres, double totMoles, double beta,
      int numberOfComponents, int initType) {
    PhaseVolumeTranslatedInterface translated = (PhaseVolumeTranslatedInterface) phase;
    Ci = translated.calcCi(componentNumber, phase, temp, pres, numberOfComponents);
    if (initType >= 2) {
      CiT = translated.calcCiT(componentNumber, phase, temp, pres, numberOfComponents);
    }

    if (initType >= 3) {
      for (int j = 0; j < numberOfComponents; j++) {
        Cij[j] = translated.calcCij(componentNumber, j, phase, temp, pres, numberOfComponents);
      }
    }
    // The inherited partial molar volume evaluates dFdNdV, which consumes the current Ci.
    super.Finit(phase, temp, pres, totMoles, beta, numberOfComponents, initType);
  }

  /** {@inheritDoc} */
  @Override
  public double getCi() {
    return Ci;
  }

  /** {@inheritDoc} */
  @Override
  public double getCiT() {
    return CiT;
  }

  /** {@inheritDoc} */
  @Override
  public double getCij(int j) {
    return Cij[j];
  }

  // depending on the type of the volume translation (T-dependent or not) these sould be properly
  // modified

  // second derivative of C with regards to mole fraction and temperature
  /**
   * getcTT.
   *
   * @return a double
   */
  public double getcTT() {
    return 0;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return phase.Fn() + phase.FB() * getBi() + phase.FD() * getAi()
        + ((PhaseVolumeTranslatedInterface) phase).FC() * getCi();
  }

  /**
   * getFC.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double getFC(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhaseVolumeTranslatedInterface) phase).FC();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    PhaseVolumeTranslatedInterface translated = (PhaseVolumeTranslatedInterface) phase;
    double loc_CT = translated.getCT();
    double loc_FnC = translated.FnC();
    double loc_FBC = translated.FBC();
    double loc_FCD = translated.FCD();
    double loc_FC = translated.FC();
    double loc_FCT = translated.FTC();
    double loc_FCC = translated.FCC();

    return loc_FnC * loc_CT + (phase.FBT() + phase.FBD() * phase.getAT() + loc_FBC * loc_CT) * getBi()
        + (loc_FCD * loc_CT + phase.FDT()) * getAi() + (loc_FCT + loc_FCC * loc_CT + loc_FCD * phase.getAT()) * getCi()
        + phase.FD() * getAiT() + loc_FC * getCiT();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdN(int j, PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    PhaseVolumeTranslatedInterface translated = (PhaseVolumeTranslatedInterface) phase;
    double loc_FnC = translated.FnC();
    double loc_FBC = translated.FBC();
    double loc_FCD = translated.FCD();
    double loc_FC = translated.FC();
    double loc_FCC = translated.FCC();
    ComponentEosInterface[] comp_Array = (ComponentEosInterface[]) phase.getcomponentArray();
    double loc_Cj = ((ComponentVolumeTranslatedInterface) comp_Array[j]).getCi();
    return phase.FnB() * comp_Array[j].getBi() + loc_FnC * loc_Cj
        + (phase.FnB() + phase.FBB() * comp_Array[j].getBi() + loc_FBC * loc_Cj + phase.FBD() * comp_Array[j].getAi())
            * getBi()
        + phase.FB() * getBij(j)
        + (loc_FnC + loc_FCC * loc_Cj + loc_FBC * comp_Array[j].getBi() + loc_FCD * comp_Array[j].getAi()) * getCi()
        + loc_FC * getCij(j) + (loc_FCD * loc_Cj + phase.FBD() * comp_Array[j].getBi()) * getAi()
        + phase.FD() * getAij(j);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double loc_FCV = ((PhaseVolumeTranslatedInterface) phase).FCV();
    return phase.FnV() + phase.FBV() * getBi() + phase.FDV() * getAi() + loc_FCV * getCi();
  }

  // Remember this trick above that professor showed to you...you can call whichever new F
  // expression
  // you need by first specifying the type "PhaseSrkEosvolcor"
}

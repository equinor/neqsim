package neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity;

import neqsim.physicalproperties.methods.commonphasephysicalproperties.PFCTReferencePhase;
import neqsim.physicalproperties.methods.gasphysicalproperties.conductivity.ChungConductivityMethod;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * PFCTConductivityMethodMod86 class extending conductivity for commonphase.
 *
 * @author esol
 * @version Method was revised by Even Solbraa 21.01.2019
 */
public class PFCTConductivityMethodMod86 extends Conductivity {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Thread-local reference system to prevent race conditions when multiple threads calculate conductivity
   * simultaneously. Each thread gets its own instance.
   */
  private static final ThreadLocal<SystemInterface> threadLocalReferenceSystem = new ThreadLocal<SystemInterface>() {
    @Override
    protected SystemInterface initialValue() {
      SystemInterface sys = new SystemSrkEos(273.0, ThermodynamicConstantsInterface.referencePressure);
      sys.addComponent("methane", 10.0);
      sys.init(0);
      return sys;
    }
  };

  /**
   * Gets the thread-local reference system.
   *
   * @return the reference system for the current thread
   */
  private static SystemInterface getReferenceSystem() {
    return threadLocalReferenceSystem.get();
  }

  /**
   * Dilute-gas thermal conductivity coefficients for methane reference fluid. Updated from Friend, Ely, Ingham (1989)
   * JPCRD 18(2), 583-638. lambda0 = sum(GVcoef[k] * T^((k-3)/3)) in mW/(m*K). Valid 91 K to 700 K with improved
   * high-temperature behavior over the original Hanley (1977) coefficients.
   */
  double[] GVcoef = {-2.147621e5, 2.190461e5, -8.618097e4, 1.496099e4, -4.730660e2, -2.331178e2, 3.778439e1, -2.320481,
      5.311764e-2};

  /** Methane temperature [K] up to which the reference equations are used alone. */
  private static final double REFERENCE_LIMIT_START = 400.0;

  /** Methane temperature [K] from which the dilute part comes from the Chung method alone. */
  private static final double REFERENCE_LIMIT_END = 500.0;

  /** Mole fraction of hydrogen from which the dilute part comes from the Chung method alone. */
  private static final double HYDROGEN_LIMIT = 0.1;

  double condRefA = -0.25276292;
  double condRefB = 0.33432859;
  double condRefC = 1.12;
  double condRefF = 168.0;
  double condRefE = 1.0;
  double condRefG = 0.0;

  /**
   * Dense-fluid thermal conductivity coefficients for methane above freezing. From Younglove-Ely (1987) / Friend et al.
   * (1989).
   */
  double[] condRefJ = {-7.04036339907, 12.319512908, -8.8525979933e2, 72.835897919, 0.74421462902, -2.9706914540,
      2.2209758501e3};
  /**
   * Dense-fluid thermal conductivity coefficients for methane near freezing.
   */
  double[] condRefK = {-8.55109, 12.5539, -1020.85, 238.394, 1.31563, -72.5759, 1411.6};
  /** Conductivity above the dilute value in the last evaluation of the reference equation, in W/(m*K). */
  private double referenceExcess = 0.0;
  double PCmix = 0.0;
  double TCmix = 0.0;
  double Mmix = 0.0;

  /**
   * Constructor for PFCTConductivityMethodMod86.
   *
   * @param phase a {@link neqsim.physicalproperties.system.PhysicalProperties} object
   */
  public PFCTConductivityMethodMod86(PhysicalProperties phase) {
    super(phase);
  }

  /** {@inheritDoc} */
  @Override
  public double calcConductivity() {
    SystemInterface referenceSystem = getReferenceSystem();
    double Pc0 = referenceSystem.getPhase(0).getComponent(0).getPC();

    double Tc0 = referenceSystem.getPhase(0).getComponent(0).getTC();
    double M0 = referenceSystem.getPhase(0).getComponent(0).getMolarMass() * 1e3;
    double alfa0 = 1.0;
    double alfaMix = 1.0;
    double tempTC1 = 0.0;
    double tempTC2 = 0.0;
    double tempPC1 = 0.0;
    double tempPC2 = 0.0;
    double Mwtemp = 0.0;

    double Mmtemp = 0.0;
    for (int i = 0; i < phase.getPhase().getNumberOfComponents(); i++) {
      for (int j = 0; j < phase.getPhase().getNumberOfComponents(); j++) {
        double tempVar = phase.getPhase().getComponent(i).getx() * phase.getPhase().getComponent(j).getx()
            * Math.pow(
                Math.pow(phase.getPhase().getComponent(i).getTC() / phase.getPhase().getComponent(i).getPC(), 1.0 / 3.0)
                    + Math.pow(phase.getPhase().getComponent(j).getTC() / phase.getPhase().getComponent(j).getPC(),
                        1.0 / 3.0),
                3.0);
        tempTC1 += tempVar
            * Math.sqrt(phase.getPhase().getComponent(i).getTC() * phase.getPhase().getComponent(j).getTC());
        tempTC2 += tempVar;
        tempPC1 += tempVar
            * Math.sqrt(phase.getPhase().getComponent(i).getTC() * phase.getPhase().getComponent(j).getTC());
        tempPC2 += tempVar;
      }
      Mwtemp += phase.getPhase().getComponent(i).getx()
          * Math.pow(phase.getPhase().getComponent(i).getMolarMass(), 2.0);
      Mmtemp += phase.getPhase().getComponent(i).getx() * phase.getPhase().getComponent(i).getMolarMass();
    }

    PCmix = 8.0 * tempPC1 / (tempPC2 * tempPC2);
    TCmix = tempTC1 / tempTC2;
    Mmix = (Mmtemp + 1.304e-4 * (Math.pow(Mwtemp / Mmtemp, 2.303) - Math.pow(Mmtemp, 2.303))) * 1e3; // phase.getPhase().getMolarMass();
    /*
     * double tempMMix1 = 0.0; double tempMMix2 = 0.0; double tempMMix3 = 0.0; double tempMMix4 = 0.0; for (int i = 0; i
     * < phase.getPhase().getNumberOfComponents(); i++) { for (int j = 0; j < phase.getPhase().getNumberOfComponents();
     * j++) { tempMMix1 = phase.getPhase().getComponent(i).getx() * phase.getPhase().getComponent(j).getx() *
     * Math.sqrt(1.0 / phase.getPhase().getComponent(i).getMolarMass() + 1.0 /
     * phase.getPhase().getComponent(j).getMolarMass()) * Math.pow(phase.getPhase().getComponent(i).getTC() /
     * phase.getPhase().getComponent(j).getTC(), 1.0 / 4.0); tempMMix2 =
     * Math.pow(Math.pow(phase.getPhase().getComponent(i).getTC() / phase.getPhase().getComponent(i).getPC(), 1.0 / 3.0)
     * + Math.pow(phase.getPhase().getComponent(j).getTC() / phase.getPhase().getComponent(j).getPC(), 1.0 / 3.0), 2.0);
     * tempMMix3 += tempMMix1 / tempMMix2; } } tempMMix4 = 1.0 / 16.0 * Math.pow(tempMMix3, -2.0) * Math.pow(TCmix, -1.0
     * / 3.0) * Math.pow(PCmix, 4.0 / 3.0);
     */
    if (Double.isNaN(PCmix) || Double.isNaN(TCmix)) {
      PCmix = 1.0;
      TCmix = 273.15;
    }
    double TOref = phase.getPhase().getTemperature() * referenceSystem.getPhase(0).getComponent(0).getTC() / TCmix;
    referenceSystem.setTemperature(TOref);
    referenceSystem
        .setPressure(phase.getPhase().getPressure() * referenceSystem.getPhase(0).getComponent(0).getPC() / PCmix);
    try {
      referenceSystem.init(1);
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
    double molDens = 1.0 / PFCTReferencePhase.select(phase, referenceSystem).getMolarVolume() * 100.0;
    double critMolDens = 10.1521197;
    double redDens = molDens / critMolDens;

    double[] alphai = new double[phase.getPhase().getNumberOfComponents()];
    for (int i = 0; i < phase.getPhase().getNumberOfComponents(); i++) {
      alphai[i] = 1.0 + 6.004e-4 * Math.pow(redDens, 2.043)
          * Math.pow(phase.getPhase().getComponent(i).getMolarMass() * 1e3, 1.086);
    }
    alfaMix = 0.0;
    alfa0 = 1.0 + 6.004e-4 * Math.pow(redDens, 2.043) * Math.pow(referenceSystem.getMolarMass() * 1e3, 1.086);
    for (int i = 0; i < phase.getPhase().getNumberOfComponents(); i++) {
      for (int j = 0; j < phase.getPhase().getNumberOfComponents(); j++) {
        alfaMix += phase.getPhase().getComponent(i).getx() * phase.getPhase().getComponent(j).getx()
            * Math.sqrt(alphai[i] * alphai[j]);
      }
    }
    if (alfaMix < 1e-10) {
      return 0.0; // this can happen before init is done on system
      // alfaMix= alfaMix*2;
    }

    double T0 = phase.getPhase().getTemperature() * referenceSystem.getPhase(0).getComponent(0).getTC() / TCmix * alfa0
        / alfaMix;
    double P0 = phase.getPhase().getPressure() * referenceSystem.getPhase(0).getComponent(0).getPC() / PCmix * alfa0
        / alfaMix;

    if (Double.isNaN(T0) || Double.isNaN(P0)) {
      P0 = 1.0;
      T0 = 273.15;
    }

    double nstarRef = getRefComponentViscosity(T0, ThermodynamicConstantsInterface.referencePressure);
    double CpID = referenceSystem.getLowestGibbsEnergyPhase().getComponent(0).getCp0(T0);
    double Ffunc = 1.0 + 0.053432 * redDens - 0.030182 * redDens * redDens - 0.029725 * redDens * redDens * redDens;
    double condIntRef = (1.18653 * nstarRef * (CpID - 2.5 * neqsim.thermo.ThermodynamicConstantsInterface.R) * Ffunc)
        / (referenceSystem.getMolarMass()); // *1e3;

    double nstarMix = calcMixLPViscosity();
    double FfuncMix = 1.0 + 0.053432 * redDens - 0.030182 * redDens * redDens - 0.029725 * redDens * redDens * redDens;
    double CpIDmix = phase.getPhase().getCp0();
    double condIntMix = (1.18653 * nstarMix * (CpIDmix - 2.5 * neqsim.thermo.ThermodynamicConstantsInterface.R)
        * FfuncMix) / (Mmix / 1.0e3); // *1e3;

    double refConductivity = getRefComponentConductivity(T0, P0);

    double scale = Math.pow(TCmix / Tc0, -1.0 / 6.0) * Math.pow(PCmix / Pc0, 2.0 / 3.0) * Math.pow(Mmix / M0, -0.5)
        * alfaMix / alfa0;
    conductivity = scale * (refConductivity - condIntRef) + condIntMix;

    double weight = diluteGasWeight(T0);
    if (weight > 0.0) {
      double dilute = new ChungConductivityMethod(phase).calcConductivity();
      double excess = Math.max(0.0, scale * referenceExcess);
      if (dilute > 0.0 && Double.isFinite(dilute + excess)) {
        conductivity = (1.0 - weight) * conductivity + weight * (dilute + excess);
      }
    }
    return conductivity;
  }

  /**
   * Finds how much of the dilute-gas part that is taken from the Chung method. The equations for methane do not hold
   * far above its critical temperature, and light gases such as nitrogen and hydrogen are scaled to such temperatures.
   * Corresponding states with methane also gives too low values for gas with hydrogen.
   *
   * @param referenceTemperature temperature of methane in the corresponding state, in K
   * @return weight between 0 and 1
   */
  private double diluteGasWeight(double referenceTemperature) {
    double hot = limit((referenceTemperature - REFERENCE_LIMIT_START) / (REFERENCE_LIMIT_END - REFERENCE_LIMIT_START));
    double hydrogen = phase.getPhase().hasComponent("hydrogen")
        ? phase.getPhase().getComponent("hydrogen").getx() / HYDROGEN_LIMIT
        : 0.0;
    // Hydrogen dissolved in a liquid has a low scaled temperature, and is not changed.
    return Math.max(hot, limit(hydrogen) * limit((referenceTemperature - 220.0) / 60.0));
  }

  /**
   * Limits a number to the range from 0 to 1.
   *
   * @param value number
   * @return number in the range
   */
  private static double limit(double value) {
    return Math.min(1.0, Math.max(0.0, value));
  }

  /**
   * getRefComponentConductivity.
   *
   * @param temp a double
   * @param pres a double
   * @return a double
   */
  public double getRefComponentConductivity(double temp, double pres) {
    SystemInterface referenceSystem = getReferenceSystem();
    referenceSystem.setTemperature(temp);
    referenceSystem.setPressure(pres);
    referenceSystem.init(1);
    PhaseInterface referencePhase = PFCTReferencePhase.select(phase, referenceSystem);
    double molDens = 1.0 / referencePhase.getMolarVolume() * 100.0; // mol/dm^3
    double critMolDens = 10.15;
    double redMolDens = (molDens - critMolDens) / critMolDens;
    // density in gr/cm^3
    molDens = referencePhase.getDensity() * 1e-3;

    double viscRefO = GVcoef[0] * Math.pow(temp, -1.0) + GVcoef[1] * Math.pow(temp, -2.0 / 3.0)
        + GVcoef[2] * Math.pow(temp, -1.0 / 3.0) + GVcoef[3] + GVcoef[4] * Math.pow(temp, 1.0 / 3.0)
        + GVcoef[5] * Math.pow(temp, 2.0 / 3.0) + GVcoef[6] * temp + GVcoef[7] * Math.pow(temp, 4.0 / 3.0)
        + GVcoef[8] * Math.pow(temp, 5.0 / 3.0);

    double viscRef1 = (condRefA + condRefB * Math.pow(condRefC - Math.log(temp / condRefF), 2.0)) * molDens;

    double temp1 = Math.pow(molDens, 0.1) * (condRefJ[1] + condRefJ[2] / Math.pow(temp, 3.0 / 2.0));
    double temp2 = redMolDens * Math.pow(molDens, 0.5)
        * (condRefJ[4] + condRefJ[5] / temp + condRefJ[6] / Math.pow(temp, 2.0));
    double temp3 = Math.exp(temp1 + temp2);

    double dTfreeze = temp - 90.69;
    double HTAN = Math.tanh(dTfreeze);
    condRefE = (HTAN + 1.0) / 2.0;

    double viscRef2 = condRefE * Math.exp(condRefJ[0] + condRefJ[3] / temp) * (temp3 - 1.0);
    if (Double.isNaN(viscRef2)) {
      viscRef2 = 0.0;
    }
    double temp4 = Math.pow(molDens, 0.1) * (condRefK[1] + condRefK[2] / Math.pow(temp, 3.0 / 2.0));
    double temp5 = redMolDens * Math.pow(molDens, 0.5)
        * (condRefK[4] + condRefK[5] / temp + condRefK[6] / Math.pow(temp, 2.0));
    double temp6 = Math.exp(temp4 + temp5);
    condRefG = (1.0 - HTAN) / 2.0;
    double viscRef3 = condRefG * Math.exp(condRefK[0] + condRefK[3] / temp) * (temp6 - 1.0);
    if (Double.isNaN(viscRef3)) {
      viscRef3 = 0.0;
    }
    referenceExcess = (viscRef1 + viscRef2 + viscRef3) * 1e-3;
    return viscRefO * 1e-3 + referenceExcess;
  }

  /**
   * getRefComponentViscosity.
   *
   * @param temp a double
   * @param pres a double
   * @return a double
   */
  public double getRefComponentViscosity(double temp, double pres) {
    double[] GVcoef = {-2.090975e5, 2.647269e5, -1.472818e5, 4.716740e4, -9.491872e3, 1.219979e3, -9.627993e1, 4.274152,
        -8.141531e-2};
    double visRefE = 1.0;
    double[] viscRefJ = {-1.035060586e1, 1.7571599671e1, -3.0193918656e3, 1.8873011594e2, 4.2903609488e-2,
        1.4529023444e2, 6.1276818706e3};
    // double viscRefK[] = {-9.74602, 18.0834, -4126.66, 44.6055, 0.9676544, 81.8134, 15649.9};

    double molDens = ThermodynamicConstantsInterface.atm / ThermodynamicConstantsInterface.R / temp / 1.0e3;
    double critMolDens = 10.15;
    double redMolDens = (molDens - critMolDens) / critMolDens;
    double viscRefO = GVcoef[0] * Math.pow(temp, -1.0) + GVcoef[1] * Math.pow(temp, -2.0 / 3.0)
        + GVcoef[2] * Math.pow(temp, -1.0 / 3.0) + GVcoef[3] + GVcoef[4] * Math.pow(temp, 1.0 / 3.0)
        + GVcoef[5] * Math.pow(temp, 2.0 / 3.0) + GVcoef[6] * temp + GVcoef[7] * Math.pow(temp, 4.0 / 3.0)
        + GVcoef[8] * Math.pow(temp, 5.0 / 3.0);

    double temp1 = Math.pow(molDens, 0.1) * (viscRefJ[1] + viscRefJ[2] / Math.pow(temp, 3.0 / 2.0));
    double temp2 = redMolDens * Math.pow(molDens, 0.5)
        * (viscRefJ[4] + viscRefJ[5] / temp + viscRefJ[6] / Math.pow(temp, 2.0));
    double temp3 = Math.exp(temp1 + temp2);

    double dTfreeze = temp - 90.69;
    double HTAN = Math.tanh(dTfreeze);
    visRefE = (HTAN + 1.0) / 2.0;

    double viscRef2 = visRefE * Math.exp(viscRefJ[0] + viscRefJ[3] / temp) * (temp3 - 1.0);
    if (Double.isNaN(viscRef2)) {
      viscRef2 = 0.0;
    }
    double refVisc = (viscRefO + viscRef2) / 1.0e7;
    return refVisc;
  }

  /**
   * calcMixLPViscosity.
   *
   * @return a double
   */
  public double calcMixLPViscosity() {
    SystemInterface referenceSystem = getReferenceSystem();
    double Pc0 = referenceSystem.getPhase(0).getComponent(0).getPC();

    double Tc0 = referenceSystem.getPhase(0).getComponent(0).getTC();
    double M0 = referenceSystem.getPhase(0).getComponent(0).getMolarMass() * 1e3;
    // double PCmix = 0.0, TCmix = 0.0, Mmix = 0.0;
    /*
     * for (int i = 0; i < phase.getPhase().getNumberOfComponents(); i++) { for (int j = 0; j <
     * phase.getPhase().getNumberOfComponents(); j++) { double tempVar = phase.getPhase().getComponent(i).getx() *
     * phase.getPhase().getComponent(j).getx() * Math.pow(Math.pow(phase.getPhase().getComponent(i).getTC() /
     * phase.getPhase().getComponent(i).getPC(), 1.0 / 3.0) + Math.pow(phase.getPhase().getComponent(j).getTC() /
     * phase.getPhase().getComponent(j).getPC(), 1.0 / 3.0), 3.0); tempTC1 += tempVar *
     * Math.sqrt(phase.getPhase().getComponent(i).getTC() * phase.getPhase().getComponent(j).getTC()); tempTC2 +=
     * tempVar; tempPC1 += tempVar * Math.sqrt(phase.getPhase().getComponent(i).getTC() *
     * phase.getPhase().getComponent(j).getTC()); tempPC2 += tempVar; } Mwtemp +=
     * phase.getPhase().getComponent(i).getx() * Math.pow(phase.getPhase().getComponent(i).getMolarMass(), 2.0); Mmtemp
     * += phase.getPhase().getComponent(i).getx() * phase.getPhase().getComponent(i).getMolarMass(); }
     *
     * PCmix = 8.0 * tempPC1 / (tempPC2 * tempPC2); TCmix = tempTC1 / tempTC2; Mmix = (Mmtemp + 1.304e-4 *
     * (Math.pow(Mwtemp / Mmtemp, 2.303) - Math.pow(Mmtemp, 2.303))) * 1e3; //phase.getPhase().getMolarMass();
     */
    double redDens = 101325 / ThermodynamicConstantsInterface.R / phase.getPhase().getTemperature() / 1.0e3 / 10.15;
    double alfa0 = 0.0;
    double alfaMix = 0.0;
    double[] alphai = new double[phase.getPhase().getNumberOfComponents()];
    for (int i = 0; i < phase.getPhase().getNumberOfComponents(); i++) {
      alphai[i] = 1.0 + 6.004e-4 * Math.pow(redDens, 2.043)
          * Math.pow(phase.getPhase().getComponent(i).getMolarMass() * 1e3, 1.086);
    }
    alfaMix = 0.0;
    alfa0 = 1.0 + 6.004e-4 * Math.pow(redDens, 2.043) * Math.pow(referenceSystem.getMolarMass() * 1e3, 1.086);
    for (int i = 0; i < phase.getPhase().getNumberOfComponents(); i++) {
      for (int j = 0; j < phase.getPhase().getNumberOfComponents(); j++) {
        alfaMix += phase.getPhase().getComponent(i).getx() * phase.getPhase().getComponent(j).getx()
            * Math.sqrt(alphai[i] * alphai[j]);
      }
    }

    double T0 = phase.getPhase().getTemperature() * referenceSystem.getPhase(0).getComponent(0).getTC() / TCmix
        * alfaMix / alfa0;
    double P0 = ThermodynamicConstantsInterface.referencePressure * referenceSystem.getPhase(0).getComponent(0).getPC()
        / PCmix * alfaMix / alfa0;

    double refVisosity = getRefComponentViscosity(T0, P0);
    double viscosity = refVisosity * Math.pow(TCmix / Tc0, -1.0 / 6.0) * Math.pow(PCmix / Pc0, 2.0 / 3.0)
        * Math.pow(Mmix / M0, 0.5) * alfaMix / alfa0;
    return viscosity;
  }
}

package neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity;

import java.io.IOException;
import java.io.ObjectInputStream;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.PFCTReferencePhase;
import neqsim.physicalproperties.methods.gasphysicalproperties.viscosity.DiluteGasViscosity;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Corresponding states viscosity (Pedersen) with a separate equation for heavy oil. This is the default model for
 * liquids.
 *
 * <p>
 * The fluid is mapped to a methane reference state with temperature {@code T0}. Methane freezes near 91 K, so the
 * mapping is not useful for heavy or cold liquids. The method therefore depends on {@code T0}:
 * </p>
 * <ul>
 * <li>75 K and above: corresponding states with methane, where pressure is part of the reference state.</li>
 * <li>Below 65 K: the heavy oil equation. It gives the viscosity at atmospheric pressure from temperature and molar
 * mass, and the Kouzel equation then corrects it for pressure.</li>
 * <li>65 to 75 K: a linear blend, so the viscosity has no jump.</li>
 * </ul>
 *
 * @author esol
 * @version Method was checked on 2.8.2001 - seems to be correct - Even Solbraa
 */
public class PFCTViscosityMethodHeavyOil extends Viscosity {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(PFCTViscosityMethodHeavyOil.class);

  /** Number of psi in one bar. The Kouzel equation uses pressure in psi. */
  private static final double PSI_PER_BAR = 14.503774;

  /**
   * Highest atmospheric viscosity used in the exponent of the Kouzel equation, in Pa s (1000 cP). The equation is not
   * intended for thicker oils, where its pressure effect would keep growing.
   */
  private static final double MAX_KOUZEL_VISCOSITY = 1.0;

  // SystemInterface referenceSystem = new SystemBWRSEos(273.15,
  // ThermodynamicConstantsInterface.referencePressure);
  SystemInterface referenceSystem = new SystemSrkEos(273.0, ThermodynamicConstantsInterface.referencePressure);

  // todo: is this parameter required?
  int phaseTypeNumb = 1;
  double[] GVcoef = {-2.090975e5, 2.647269e5, -1.472818e5, 4.716740e4, -9.491872e3, 1.219979e3, -9.627993e1, 4.274152,
      -8.141531e-2};
  double visRefA = 1.696985927;

  double visRefB = -0.133372346;

  double visRefC = 1.4;

  double visRefF = 168.0;

  double visRefE = 1.0;

  double visRefG = 0.0;

  double[] viscRefJ = {-1.035060586e1, 1.7571599671e1, -3.0193918656e3, 1.8873011594e2, 4.2903609488e-2, 1.4529023444e2,
      6.1276818706e3};
  double[] viscRefK = {-9.74602, 18.0834, -4126.66, 44.6055, 0.976544, 81.8134, 15649.9};

  /** Number of CSP viscosity correction factors. */
  private static final int CSP_VISCOSITY_CORRECTION_FACTOR_COUNT = 4;

  /** CSP viscosity correction factors for temperature, pressure, molar mass and alpha terms. */
  private double[] cspViscosityCorrectionFactors = {1.0, 1.0, 1.0, 1.0};

  /** True when the warning about the limit of the pressure correction has been given for this fluid. */
  private boolean pressureLimitWarningGiven = false;

  /** Part of the methane viscosity that comes from the density in the last evaluation, in Pa s. */
  private double referencePressureEffect = 0.0;

  /**
   * Constructor for PFCTViscosityMethodHeavyOil.
   *
   * @param phase a {@link neqsim.physicalproperties.system.PhysicalProperties} object
   */
  public PFCTViscosityMethodHeavyOil(PhysicalProperties phase) {
    super(phase);
    if (referenceSystem.getNumberOfMoles() < 1e-10) {
      referenceSystem.addComponent("methane", 10.0);
      referenceSystem.init(0);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double calcViscosity() {
    this.calcPureComponentViscosity();

    double Pc0 = referenceSystem.getPhase(0).getComponent(0).getPC();

    double Tc0 = referenceSystem.getPhase(0).getComponent(0).getTC();
    double M0 = referenceSystem.getPhase(0).getComponent(0).getMolarMass() * 1e3;
    double PCmix = 0.0;
    double TCmix = 0.0;
    double Mmix = 0.0;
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
    if (tempTC2 < 1e-10) {
      return 0.0;
    }
    PCmix = 8.0 * tempPC1 / (tempPC2 * tempPC2);
    TCmix = tempTC1 / tempTC2;
    Mmix = (Mmtemp + 1.304e-4 * (Math.pow(Mwtemp / Mmtemp, 2.303) - Math.pow(Mmtemp, 2.303))) * 1e3; // phase.getPhase().getMolarMass();

    referenceSystem.setTemperature(
        phase.getPhase().getTemperature() * referenceSystem.getPhase(0).getComponent(0).getTC() / TCmix);
    referenceSystem
        .setPressure(phase.getPhase().getPressure() * referenceSystem.getPhase(0).getComponent(0).getPC() / PCmix);
    referenceSystem.init(1);

    double molDens = 1.0 / PFCTReferencePhase.select(phase, referenceSystem).getMolarVolume() * 100.0;
    double critMolDens = 10.15; // 1.0/referenceSystem.getPhase(0).getComponent(0).getCriticalVolume();
    double redDens = molDens / critMolDens;

    alfaMix = 1.0 + 7.378e-3 * Math.pow(redDens, 1.847) * Math.pow(Mmix, 0.5173);
    alfa0 = 1.0 + 7.378e-3 * Math.pow(redDens, 1.847) * Math.pow(referenceSystem.getMolarMass() * 1.0e3, 0.5173);
    // alfa0 = 1.0 + 8.374e-4 * Math.pow(redDens, 4.265);
    // System.out.println("func " + 7.475e-5*Math.pow(16.043, 0.8579));
    double T0 = phase.getPhase().getTemperature() * referenceSystem.getPhase(0).getComponent(0).getTC() / TCmix * alfa0
        / alfaMix;
    double P0 = phase.getPhase().getPressure() * referenceSystem.getPhase(0).getComponent(0).getPC() / PCmix * alfa0
        / alfaMix;
    double refVisosity = 0.0;
    if (T0 < 75.0) {
      double molM = 0.0;
      if (Mwtemp / Mmtemp / Mmtemp <= 1.5) {
        molM = Mmtemp * 1e3;
      } else {
        molM = Mmtemp * Math.pow(Mwtemp / Mmtemp / (1.5 * Mmtemp), 0.5) * 1e3;
      }
      double sign = 1.0;
      if (phase.getPhase().getTemperature() > 564.49) {
        sign = -1.0;
      }
      double termm = -0.07955 - sign * 0.01101 * molM - 371.8 / phase.getPhase().getTemperature()
          + 6.215 * molM / phase.getPhase().getTemperature();
      double HOviscosity = Math.pow(10.0, termm) * 1.0e-3;
      warnOutsidePressureCorrectionRange(HOviscosity, phase.getPhase().getPressure());
      HOviscosity *= calcKouzelPressureFactor(HOviscosity, phase.getPhase().getPressure());

      if (T0 < 65) {
        return HOviscosity;
      }

      refVisosity = getRefComponentViscosity(T0, P0);
      double LOviscosity = calculateCorrespondingStatesViscosity(refVisosity, TCmix, Tc0, PCmix, Pc0, Mmix, M0, alfaMix,
          alfa0);
      return LOviscosity * (1.0 - (75 - T0) / 10.0) + HOviscosity * (75.0 - T0) / 10.0;
    }
    // System.out.println("m/mix " + Mmix/M0);
    // System.out.println("a/amix " + alfaMix/alfa0);
    refVisosity = getRefComponentViscosity(T0, P0);
    double viscosity = calculateCorrespondingStatesViscosity(refVisosity, TCmix, Tc0, PCmix, Pc0, Mmix, M0, alfaMix,
        alfa0);

    double pressureEffect = calculateCorrespondingStatesViscosity(referencePressureEffect, TCmix, Tc0, PCmix, Pc0, Mmix,
        M0, alfaMix, alfa0);
    return DiluteGasViscosity.replaceHotReference(phase.getPhase(), T0, viscosity, pressureEffect);
  }

  /**
   * Calculates how many times the viscosity of a dead oil or heavy liquid rises from atmospheric pressure to the given
   * pressure, with the Kouzel equation from the API Technical Data Book:
   *
   * <pre>
   * log10(mu / mu0) = p / 1000 * (0.0239 + 0.01638 * mu0 ^ 0.278)
   * </pre>
   *
   * <p>
   * Here {@code mu0} is the viscosity at atmospheric pressure in cP and {@code p} is the gauge pressure in psi. The
   * logarithm is linear in pressure, as measured for liquids, and thick oils get a larger factor than thin ones. At and
   * below atmospheric pressure the factor is one. The factor uses at most 1000 cP for {@code mu0}, so it stays finite
   * and moderate for bitumen.
   * </p>
   *
   * @param atmosphericViscosity viscosity at atmospheric pressure in Pa s
   * @param pressure pressure in bara
   * @return viscosity at the given pressure divided by the viscosity at atmospheric pressure
   */
  static double calcKouzelPressureFactor(double atmosphericViscosity, double pressure) {
    double gaugePressurePsi = Math.max(0.0, pressure - ThermodynamicConstantsInterface.referencePressure) * PSI_PER_BAR;
    double viscosityInCentipoise = Math.min(atmosphericViscosity, MAX_KOUZEL_VISCOSITY) * 1.0e3;
    return Math.pow(10.0, gaugePressurePsi / 1000.0 * (0.0239 + 0.01638 * Math.pow(viscosityInCentipoise, 0.278)));
  }

  /**
   * Warns once per model object when the oil is thicker than the range of the pressure correction and the pressure is
   * high enough for the correction to matter.
   *
   * @param atmosphericViscosity viscosity at atmospheric pressure in Pa s
   * @param pressure pressure in bara
   */
  private void warnOutsidePressureCorrectionRange(double atmosphericViscosity, double pressure) {
    // At 10 bara the correction is still below 5 %, so the limit has no practical effect there.
    if (!pressureLimitWarningGiven && atmosphericViscosity > MAX_KOUZEL_VISCOSITY && pressure > 10.0) {
      pressureLimitWarningGiven = true;
      logger.warn(
          "PFCT-Heavy-Oil: the oil has {} cP at atmospheric pressure. The pressure correction is limited to the effect "
              + "for 1000 cP. Use measured data for the viscosity at {} bara.",
          atmosphericViscosity * 1.0e3, pressure);
    }
  }

  /**
   * Calculates the CSP viscosity from the reference component and four correction factors.
   *
   * @param referenceViscosity methane reference viscosity in Pa s
   * @param mixtureCriticalTemperature mixture critical temperature in K
   * @param referenceCriticalTemperature reference critical temperature in K
   * @param mixtureCriticalPressure mixture critical pressure in bara
   * @param referenceCriticalPressure reference critical pressure in bara
   * @param mixtureMolarMass mixture molar mass in g/mol
   * @param referenceMolarMass reference molar mass in g/mol
   * @param mixtureAlpha mixture alpha correction
   * @param referenceAlpha reference alpha correction
   * @return calculated CSP viscosity in Pa s
   */
  private double calculateCorrespondingStatesViscosity(double referenceViscosity, double mixtureCriticalTemperature,
      double referenceCriticalTemperature, double mixtureCriticalPressure, double referenceCriticalPressure,
      double mixtureMolarMass, double referenceMolarMass, double mixtureAlpha, double referenceAlpha) {
    return referenceViscosity
        * Math.pow(mixtureCriticalTemperature / referenceCriticalTemperature,
            -1.0 / 6.0 * cspViscosityCorrectionFactors[0])
        * Math.pow(mixtureCriticalPressure / referenceCriticalPressure, 2.0 / 3.0 * cspViscosityCorrectionFactors[1])
        * Math.pow(mixtureMolarMass / referenceMolarMass, 0.5 * cspViscosityCorrectionFactors[2])
        * Math.pow(mixtureAlpha / referenceAlpha, cspViscosityCorrectionFactors[3]);
  }

  /**
   * Sets the four CSP viscosity correction factors.
   *
   * @param correctionFactors correction factors for temperature, pressure, molar mass and alpha terms
   * @throws IllegalArgumentException if the array does not contain four finite values
   */
  public void setCspViscosityCorrectionFactors(double[] correctionFactors) {
    validateCspViscosityCorrectionFactors(correctionFactors);
    cspViscosityCorrectionFactors = correctionFactors.clone();
  }

  /**
   * Sets one CSP viscosity correction factor.
   *
   * @param index correction factor index, from 0 to 3
   * @param value finite correction factor value
   * @throws IllegalArgumentException if the index is outside 0 to 3 or the value is not finite
   */
  public void setCspViscosityCorrectionFactor(int index, double value) {
    validateCspViscosityCorrectionFactor(index, value);
    cspViscosityCorrectionFactors[index] = value;
  }

  /**
   * Gets the four CSP viscosity correction factors.
   *
   * @return copy of the correction factors for temperature, pressure, molar mass and alpha terms
   */
  public double[] getCspViscosityCorrectionFactors() {
    return cspViscosityCorrectionFactors.clone();
  }

  /**
   * Validates an array of CSP viscosity correction factors.
   *
   * @param correctionFactors correction factors to validate
   * @throws IllegalArgumentException if the array does not contain four finite values
   */
  private void validateCspViscosityCorrectionFactors(double[] correctionFactors) {
    if (correctionFactors == null || correctionFactors.length != CSP_VISCOSITY_CORRECTION_FACTOR_COUNT) {
      throw new IllegalArgumentException("CSP viscosity requires exactly four correction factors");
    }
    for (int i = 0; i < correctionFactors.length; i++) {
      validateCspViscosityCorrectionFactor(i, correctionFactors[i]);
    }
  }

  /**
   * Validates one CSP viscosity correction factor.
   *
   * @param index correction factor index, from 0 to 3
   * @param value correction factor value
   * @throws IllegalArgumentException if the index is outside 0 to 3 or the value is not finite
   */
  private void validateCspViscosityCorrectionFactor(int index, double value) {
    if (index < 0 || index >= CSP_VISCOSITY_CORRECTION_FACTOR_COUNT) {
      throw new IllegalArgumentException("CSP viscosity correction factor index must be 0 to 3");
    }
    if (Double.isNaN(value) || Double.isInfinite(value)) {
      throw new IllegalArgumentException("CSP viscosity correction factor must be finite");
    }
  }

  /**
   * getRefComponentViscosity.
   *
   * @param temp a double
   * @param pres a double
   * @return a double
   */
  public double getRefComponentViscosity(double temp, double pres) {
    referenceSystem.setTemperature(temp);
    // System.out.println("ref temp " + temp);
    referenceSystem.setPressure(pres);
    // System.out.println("ref pres " + pres);
    referenceSystem.init(1);
    // referenceSystem.display();

    PhaseInterface referencePhase = PFCTReferencePhase.select(phase, referenceSystem);
    double molDens = 1.0 / referencePhase.getMolarVolume() * 100.0; // mol/dm^3
    // System.out.println("mol dens " + molDens);
    double critMolDens = 10.15; // 1.0/referenceSystem.getPhase(0).getComponent(0).getCriticalVolume();
    double redMolDens = (molDens - critMolDens) / critMolDens;
    // System.out.println("gv1 " +GVcoef[0]);

    molDens = referencePhase.getDensity() * 1e-3;

    double viscRefO = GVcoef[0] * Math.pow(temp, -1.0) + GVcoef[1] * Math.pow(temp, -2.0 / 3.0)
        + GVcoef[2] * Math.pow(temp, -1.0 / 3.0) + GVcoef[3] + GVcoef[4] * Math.pow(temp, 1.0 / 3.0)
        + GVcoef[5] * Math.pow(temp, 2.0 / 3.0) + GVcoef[6] * temp + GVcoef[7] * Math.pow(temp, 4.0 / 3.0)
        + GVcoef[8] * Math.pow(temp, 5.0 / 3.0);

    // System.out.println("ref visc0 " + viscRefO);
    double viscRef1 = (visRefA + visRefB * Math.pow(visRefC - Math.log(temp / visRefF), 2.0)) * molDens;
    // System.out.println("ref visc1 " + viscRef1);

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

    double temp4 = Math.pow(molDens, 0.1) * (viscRefK[1] + viscRefK[2] / Math.pow(temp, 3.0 / 2.0));
    double temp5 = redMolDens * Math.pow(molDens, 0.5)
        * (viscRefK[4] + viscRefK[5] / temp + viscRefK[6] / Math.pow(temp, 2.0));
    double temp6 = Math.exp(temp4 + temp5);
    visRefG = (1.0 - HTAN) / 2.0;
    double viscRef3 = visRefG * Math.exp(viscRefK[0] + viscRefK[3] / temp) * (temp6 - 1.0);
    if (Double.isNaN(viscRef3)) {
      viscRef3 = 0.0;
    }
    referencePressureEffect = (viscRef1 + viscRef2 + viscRef3) / 1.0e7;
    double refVisc = viscRefO / 1.0e7 + referencePressureEffect;
    return refVisc;
  }

  /**
   * Restores historical unity factors when reading a saved model predating CSP tuning.
   *
   * @param input serialized model state
   * @throws IOException if the state cannot be read
   * @throws ClassNotFoundException if a serialized class is unavailable
   */
  private void readObject(ObjectInputStream input) throws IOException, ClassNotFoundException {
    input.defaultReadObject();
    if (cspViscosityCorrectionFactors == null) {
      cspViscosityCorrectionFactors = new double[] {1.0, 1.0, 1.0, 1.0};
    }
  }

  /** {@inheritDoc} */
  @Override
  public PFCTViscosityMethodHeavyOil clone() {
    PFCTViscosityMethodHeavyOil method = (PFCTViscosityMethodHeavyOil) super.clone();
    // The methane reference is mutated during every viscosity evaluation.
    method.referenceSystem = referenceSystem.clone();
    method.cspViscosityCorrectionFactors = cspViscosityCorrectionFactors.clone();
    return method;
  }
}

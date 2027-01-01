package neqsim.pvtsimulation.util.parameterfitting;

import neqsim.statistics.parameterfitting.nonlinearparameterfitting.LevenbergMarquardtFunction;
import neqsim.thermo.system.SystemInterface;

/**
 * CMEFunction class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class CMEFunction extends LevenbergMarquardtFunction {
  /** Molar mass used to interpret the CCE fluid response. */
  double molarMass = 0.0;

  /** Fluid volume at saturation conditions. */
  double saturationVolume = 0;

  /** Pressure at saturation conditions. */
  double saturationPressure = 0;

  /** Compressibility factor at saturation conditions. */
  double Zsaturation = 0;

  /**
   * Constructor for CMEFunction.
   */
  public CMEFunction() {
    params = new double[3];
  }

  /**
   * calcSaturationConditions.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public void calcSaturationConditions(SystemInterface system) {
    do {
      system.setPressure(system.getPressure() + 10.0);
      thermoOps.TPflash();
    } while (system.getNumberOfPhases() > 1);
    double minPres = system.getPressure() - 10.0;
    double maxPres = system.getPressure();
    do {
      system.setPressure((minPres + maxPres) / 2.0);
      thermoOps.TPflash();
      if (system.getNumberOfPhases() > 1) {
        minPres = system.getPressure();
      } else {
        maxPres = system.getPressure();
      }
    } while (Math.abs(maxPres - minPres) > 1e-5);
    /*
     * try { thermoOps.dewPointPressureFlash(); } catch (Exception ex) { logger.error(ex.getMessage(), ex); }
     */
    system.initPhysicalProperties();
    saturationVolume = system.getCorrectedVolume();
    saturationPressure = system.getPressure();
    Zsaturation = system.getZ();
  }

  /** {@inheritDoc} */
  @Override
  public double calcValue(double[] dependentValues) {
    int plusNumber = 0;
    molarMass = params[0];
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      if (system.getPhase(0).getComponent(i).isIsPlusFraction()) {
        plusNumber = i;
      }
    }
    SystemInterface tempSystem = system.clone();
    tempSystem.resetCharacterisation();
    tempSystem.createDatabase(true);
    tempSystem.setMixingRule(system.getMixingRule());

    tempSystem.getPhase(0).getComponent(plusNumber).setMolarMass(molarMass);
    tempSystem.getPhase(1).getComponent(plusNumber).setMolarMass(molarMass);
    tempSystem.getCharacterization().characterisePlusFraction();
    tempSystem.createDatabase(true);
    tempSystem.setMixingRule(system.getMixingRule());
    tempSystem.init(0);
    tempSystem.init(1);
    thermoOps.setSystem(tempSystem);
    calcSaturationConditions(tempSystem);
    tempSystem.setTemperature(dependentValues[0]);
    tempSystem.setPressure(dependentValues[1]);
    // thermoOps.setSystem(tempSystem);
    thermoOps.TPflash();

    tempSystem.initPhysicalProperties();
    double totalVolume = tempSystem.getCorrectedVolume();
    // system.display();
    return totalVolume / saturationVolume; // %wax
  }

  /** {@inheritDoc} */
  @Override
  public void setFittingParams(int i, double value) {
    params[i] = value;
    int plusNumber = 0;
    for (int ii = 0; ii < system.getPhase(0).getNumberOfComponents(); ii++) {
      if (system.getPhase(0).getComponent(ii).isIsPlusFraction()) {
        plusNumber = ii;
      }
    }
    system.getPhase(0).getComponent(plusNumber).setMolarMass(value);
    system.getPhase(1).getComponent(plusNumber).setMolarMass(value);
    // system.get
  }
}

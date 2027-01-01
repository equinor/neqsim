package neqsim.standards.gasquality;

import neqsim.mathlib.linearalgebra.LinearAlgebraOperations;
import neqsim.mathlib.linearalgebra.OjAlgoLinearAlgebra;
import neqsim.thermo.system.SystemInterface;

/**
 * UK gas interchangeability indices using the existing nitrogen-equivalent calculation. The API returns the propane
 * number as a mole fraction. The ICF equation uses its percentage value.
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class UKspecifications_ICF_SI extends neqsim.standards.Standard {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  private static final LinearAlgebraOperations ALGEBRA = new OjAlgoLinearAlgebra();

  String unit = "-";
  Standard_ISO6976 iso6976 = null;
  double propaneNumber = 0.0;

  /**
   * Constructor for UKspecifications_ICF_SI.
   *
   * @param thermoSystem a {@link neqsim.thermo.system.SystemInterface} object
   */
  public UKspecifications_ICF_SI(SystemInterface thermoSystem) {
    super("UKspecifications_ICF_SI", "UKspecifications_ICF_SI", thermoSystem);
    iso6976 = new Standard_ISO6976(thermoSystem, 15, 15, "volume");
  }

  /** {@inheritDoc} */
  @Override
  public void calculate() {
    iso6976.calculate();
    propaneNumber = calcPropaneNumber();
  }

  /**
   * Returns one of the three dimensionless UK gas-quality results.
   *
   * @param returnParameter PropaneNumber (mol/mol), IncompleteCombustionFactor, or SootIndex
   * @param returnUnit ignored because these results are dimensionless
   * @return the requested value
   * @throws IllegalArgumentException if the result name is unsupported
   */
  @Override
  public double getValue(String returnParameter, String returnUnit) {
    if ("PropaneNumber".equals(returnParameter)) {
      return propaneNumber;
    }
    if ("IncompleteCombustionFactor".equals(returnParameter)) {
      // HSE L80, Schedule 3 Part III: WN in MJ/m3 and PN in percentage points.
      // https://books.hse.gov.uk/gempdf/L80.pdf#page=51
      double wobbeIndex = iso6976.getValue("SuperiorWobbeIndex") / 1000.0;
      double propaneNumberPercent = 100.0 * propaneNumber;
      return (wobbeIndex - 50.73 + 0.03 * propaneNumberPercent) / 1.56;
    }
    if ("SootIndex".equals(returnParameter)) {
      return 0.896 * Math.atan(0.0255 * thermoSystem.getPhase(0).getComponent("propane").getz()
          - 0.0233 * thermoSystem.getPhase(0).getComponent("nitrogen").getz() + 0.617);
    }
    throw new IllegalArgumentException("Unknown UK gas-quality result: " + returnParameter
        + ". Expected PropaneNumber, IncompleteCombustionFactor or SootIndex.");
  }

  /** {@inheritDoc} */
  @Override
  public double getValue(String returnParameter) {
    return getValue(returnParameter, unit);
  }

  /** {@inheritDoc} */
  @Override
  public String getUnit(String returnParameter) {
    return unit;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isOnSpec() {
    return true;
  }

  /**
   * Calculates the propane plus nitrogen mole fraction on the equivalent mixture basis.
   *
   * @return the dimensionless propane number in mol/mol
   * @throws IllegalStateException if the fluid has no hydrocarbon amount for the equivalence calculation
   */
  public double calcPropaneNumber() {
    double hydrocarbonMoles = thermoSystem.getTotalNumberOfMoles() - iso6976.getTotalMolesOfInerts();
    if (!Double.isFinite(hydrocarbonMoles) || hydrocarbonMoles <= 0.0) {
      throw new IllegalStateException("Propane number requires a positive hydrocarbon amount.");
    }

    // Conserve total hydrocarbon moles and carbon when replacing them with methane and propane.
    double[][] carbonBalance = {{1.0, 1.0}, {1.0, 3.0}};
    double[] equivalentHydrocarbons = ALGEBRA.solve(carbonBalance,
        new double[] {hydrocarbonMoles, iso6976.getAverageCarbonNumber() * hydrocarbonMoles});
    double equivalentNitrogenMoles = calcWithNitrogenAsInert();
    return (equivalentHydrocarbons[1] + equivalentNitrogenMoles) / (hydrocarbonMoles + equivalentNitrogenMoles);
  }

  /**
   * Estimates the nitrogen amount that preserves the input gas Wobbe index.
   *
   * @return the equivalent nitrogen amount in moles
   */
  public double calcWithNitrogenAsInert() {
    SystemInterface tempThermo = thermoSystem.clone();
    Standard_ISO6976 localIso6976 = new Standard_ISO6976(tempThermo);

    localIso6976.calculate();
    double targetWI = localIso6976.getValue("SuperiorWobbeIndex");
    if (!localIso6976.getThermoSystem().getPhase(0).hasComponent("nitrogen")) {
      localIso6976.getThermoSystem().addComponent("nitrogen",
          localIso6976.getThermoSystem().getNumberOfMoles() * 1e-50);
      localIso6976 = new Standard_ISO6976(tempThermo);
    }
    localIso6976.removeInertsButNitrogen();

    double newWI = targetWI / 1.01;
    double oldWI = 0.0;
    double initialNitrogenStep = 0.1 * thermoSystem.getTotalNumberOfMoles();
    double dn2 = initialNitrogenStep;
    int iter = 0;
    do {
      iter++;
      double olddn2 = dn2;
      if (iter > 1) {
        dn2 = -(newWI - targetWI) / ((newWI - oldWI) / olddn2);
      }
      oldWI = newWI;

      localIso6976.getThermoSystem().addComponent("nitrogen", dn2);
      localIso6976.getThermoSystem().init_x_y();
      localIso6976.calculate();
      newWI = localIso6976.getValue("SuperiorWobbeIndex");
    } while (Math.abs(targetWI - newWI) > 1e-6 && iter < 100);
    return tempThermo.getPhase(0).getComponent("nitrogen").getNumberOfmoles();
  }
}

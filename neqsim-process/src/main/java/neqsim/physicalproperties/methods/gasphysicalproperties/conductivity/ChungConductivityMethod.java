package neqsim.physicalproperties.methods.gasphysicalproperties.conductivity;

import neqsim.physicalproperties.methods.gasphysicalproperties.viscosity.DiluteGasViscosity;
import neqsim.physicalproperties.system.PhysicalProperties;

/**
 * ChungConductivityMethod class for dilute-gas thermal conductivity using the Chung et al. correlation (1984, 1988).
 *
 * <p>
 * The method takes the dilute-gas viscosity from {@link DiluteGasViscosity} so that it is independent of whatever
 * viscosity model is active on the phase. This avoids the unit-mismatch bug where the PFCT viscosity model returns
 * values in Pa·s while the original code assumed Chung μP units.
 * </p>
 *
 * <p>
 * References:
 * </p>
 * <ul>
 * <li>Chung, T.H., Lee, L.L., Starling, K.E. (1984). Ind. Eng. Chem. Fundam. 23, 8-13.</li>
 * <li>Chung, T.H., Ajlan, M., Lee, L.L., Starling, K.E. (1988). Ind. Eng. Chem. Res. 27, 671-679.</li>
 * <li>Poling, B.E., Prausnitz, J.M., O'Connell, J.P. (2001). The Properties of Gases and Liquids, 5th ed, Chap.
 * 10.</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class ChungConductivityMethod extends Conductivity {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Calculated thermal conductivity of the gas mixture. */
  double conductivity = 0;
  /** Pure-component gas conductivities used in the mixture calculation. */
  public double[] pureComponentConductivity;

  /**
   * Constructor for ChungConductivityMethod.
   *
   * @param gasPhase a {@link neqsim.physicalproperties.system.PhysicalProperties} object
   */
  public ChungConductivityMethod(PhysicalProperties gasPhase) {
    super(gasPhase);
    pureComponentConductivity = new double[gasPhase.getPhase().getNumberOfComponents()];
  }

  /** {@inheritDoc} */
  @Override
  public double calcConductivity() {
    calcPureComponentConductivity();
    double tempVar = 0;
    conductivity = 0;

    for (int i = 0; i < gasPhase.getPhase().getNumberOfComponents(); i++) {
      tempVar = 0;
      for (int j = 0; j < gasPhase.getPhase().getNumberOfComponents(); j++) {
        // Aij from Mason-Saxena method (Wassiljewa equation)
        double Aij = 1.0
            * Math.pow(1.0 + Math.sqrt(pureComponentConductivity[i] / pureComponentConductivity[j]) * Math.pow(
                gasPhase.getPhase().getComponent(i).getMolarMass() / gasPhase.getPhase().getComponent(j).getMolarMass(),
                1.0 / 4.0), 2.0)
            / Math.sqrt(8.0 * (1.0 + gasPhase.getPhase().getComponent(i).getMolarMass()
                / gasPhase.getPhase().getComponent(j).getMolarMass()));
        tempVar += gasPhase.getPhase().getComponent(j).getx() * Aij;
      }
      conductivity += gasPhase.getPhase().getComponent(i).getx() * pureComponentConductivity[i] / tempVar;
    }
    return conductivity;
  }

  /**
   * Calculates pure-component dilute-gas thermal conductivity using the Chung et al. method (eq. 10-3.14 through
   * 10-3.17 in TPoLG 5th ed).
   *
   * <p>
   * λ = 3.75 · (R/M) · η₀ · Ψ
   * </p>
   *
   * <p>
   * where η₀ is the viscosity from {@link DiluteGasViscosity} (not from the phase viscosity model) and Ψ is the Eucken
   * correction factor.
   * </p>
   */
  public void calcPureComponentConductivity() {
    for (int i = 0; i < gasPhase.getPhase().getNumberOfComponents(); i++) {
      double Cv0 = gasPhase.getPhase().getComponent(i).getCv0(gasPhase.getPhase().getTemperature());
      double Mw_kg = gasPhase.getPhase().getComponent(i).getMolarMass(); // kg/mol
      double omega = gasPhase.getPhase().getComponent(i).getAcentricFactor();
      double Tc = gasPhase.getPhase().getComponent(i).getTC();
      double T = gasPhase.getPhase().getTemperature();

      // Eucken correction parameters (eq. 10-3.15, 10-3.16, 10-3.17 TPoLG)
      double alpha = Cv0 / R - 1.5;
      double beta = 0.7862 - 0.7109 * omega + 1.3168 * omega * omega;
      double Z = 2.0 + 10.5 * Math.pow(T / Tc, 2.0);
      double psi = 1.0 + alpha
          * ((0.215 + 0.28288 * alpha - 1.061 * beta + 0.26665 * Z) / (0.6366 + beta * Z + 1.061 * alpha * beta));

      double eta0_Pas = DiluteGasViscosity.ofComponent(gasPhase.getPhase().getComponent(i), T);

      // λ = 3.75 * R * η₀ * Ψ / M [W/(m·K)]
      pureComponentConductivity[i] = 3.75 * R * psi * eta0_Pas / Mw_kg;

      if (pureComponentConductivity[i] < 1e-50) {
        pureComponentConductivity[i] = 1e-50;
      }
    }
  }
}

package neqsim.thermo.util.amines;

/**
 * Activity model for the aqueous amine reaction balances.
 *
 * @author NeqSim
 * @version 1.0
 */
interface AmineActivities {
  /**
   * Updates all active species.
   * 
   * @param logMolality natural logs on the free water basis
   * @return log water activity
   */
  double evaluate(double[] logMolality);

  /**
   * Gets a species amount.
   * 
   * @param species species index
   * @return mol per kg free water
   */
  double molality(int species);

  /**
   * Gets a solute activity coefficient.
   * 
   * @param species species index
   * @return natural log of molal coefficient
   */
  double logGamma(int species);

  /**
   * Gets ionic strength.
   * 
   * @return mol per kg free water
   */
  double ionicStrength();
}

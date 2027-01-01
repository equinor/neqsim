package neqsim.blackoil;

import java.io.Serializable;

/**
 * DTO for Black-Oil flash results at (P,T).
 *
 * @author esol
 * @version 1.0
 */
public final class BlackOilFlashResult implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /**
   * Creates an empty result for a black-oil flash.
   */
  public BlackOilFlashResult() {
  }

  /** Standard-condition oil volume remaining in the liquid phase, in Sm3. */
  public double O_std; // oil remaining at std (after vaporization)

  /** Standard-condition free-gas volume, in Sm3. */
  public double Gf_std; // free gas at std

  /** Standard-condition water volume, in Sm3. */
  public double W_std; // water at std

  /** Oil-phase volume at flash conditions, in m3. */
  public double V_o;

  /** Gas-phase volume at flash conditions, in m3. */
  public double V_g;

  /** Water-phase volume at flash conditions, in m3. */
  public double V_w;

  /** Oil-phase density at flash conditions, in kg/m3. */
  public double rho_o;

  /** Gas-phase density at flash conditions, in kg/m3. */
  public double rho_g;

  /** Water-phase density at flash conditions, in kg/m3. */
  public double rho_w;

  /** Oil-phase viscosity at flash conditions, in Pa s. */
  public double mu_o;

  /** Gas-phase viscosity at flash conditions, in Pa s. */
  public double mu_g;

  /** Water-phase viscosity at flash conditions, in Pa s. */
  public double mu_w;

  /** Solution gas-oil ratio, Rs. */
  public double Rs;

  /** Vaporized oil-gas ratio, Rv. */
  public double Rv;

  /** Oil formation-volume factor, Bo. */
  public double Bo;

  /** Gas formation-volume factor, Bg. */
  public double Bg;

  /** Water formation-volume factor, Bw. */
  public double Bw;
}

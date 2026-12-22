package neqsim.thermo;

import neqsim.util.constants.PhysicalConstants;

/**
 * Legacy constants interface retained for source, binary and serialization compatibility.
 *
 * <p>
 * The declared fields remain compile-time constants backed by {@link PhysicalConstants}. New utilities should use that
 * class directly instead of depending on this thermo interface.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public interface ThermodynamicConstantsInterface extends java.io.Serializable {
  /** Constant <code>R=8.3144621</code>. */
  double R = PhysicalConstants.R;
  /** Constant <code>pi=3.14159265</code>. */
  double pi = PhysicalConstants.pi;
  /** Constant <code>gravity=9.80665</code> [kg/ms^2]. */
  double gravity = PhysicalConstants.gravity;
  /** Constant <code>avagadroNumber=6.023e23</code>. */
  double avagadroNumber = PhysicalConstants.avagadroNumber;
  /** Constant <code>referenceTemperature=273.15</code> [K]. */
  double referenceTemperature = PhysicalConstants.referenceTemperature;
  /** Constant <code>referencePressure=1.01325</code> [bar]. */
  double referencePressure = PhysicalConstants.referencePressure;
  /** Constant <code>atm=101325</code> [Pa]. */
  double atm = PhysicalConstants.atm;
  /** Constant <code>boltzmannConstant=1.38066e-23</code>. */
  double boltzmannConstant = PhysicalConstants.boltzmannConstant;
  /** Constant <code>electronCharge=1.6021917e-19</code>. */
  double electronCharge = PhysicalConstants.electronCharge;
  /** Constant <code>planckConstant=6.626196e-34</code>. */
  double planckConstant = PhysicalConstants.planckConstant;
  /** Constant <code>vacumPermittivity=8.85419e-12</code>. */
  double vacumPermittivity = PhysicalConstants.vacumPermittivity;
  /** Constant <code>faradayConstant=96486.70</code>. */
  double faradayConstant = PhysicalConstants.faradayConstant;
  /** Constant <code>standardStateTemperature=288.15</code> [K]. */
  double standardStateTemperature = PhysicalConstants.standardStateTemperature;
  /** Constant <code>normalStateTemperature=273.15</code> [K]. */
  double normalStateTemperature = PhysicalConstants.normalStateTemperature;
  /** Constant <code>molarMassAir=28.96546</code> [g/mol]. */
  double molarMassAir = PhysicalConstants.molarMassAir;
}

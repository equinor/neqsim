package neqsim.process.corrosion;

import neqsim.pvtsimulation.flowassurance.M506Correlation;

/**
 * Unmitigated CO2 corrosion rate of water-wet carbon steel using NORSOK M-506 Rev. 2 (June 2005), sections 5.2 and 8.1.
 * Supply an in-situ pH and wall shear stress for the wetted surface.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class NorsokM506Rev2 {
  /** Utility class. */
  private NorsokM506Rev2() {
  }

  /**
   * Evaluate the section 8.1 CO2 fugacity correlation (equations 4, 5, 7 and 8).
   *
   * @param temperatureC fluid temperature in degrees Celsius
   * @param totalPressureBara absolute total pressure in bar
   * @param gasCO2MoleFraction CO2 mole fraction in gas
   * @return CO2 fugacity in bar; the rate correlation accepts 0.1 to 10 bar
   * @throws IllegalArgumentException for non-finite or out-of-range inputs
   */
  public static double fugacityBar(double temperatureC, double totalPressureBara, double gasCO2MoleFraction) {
    return M506Correlation.fugacityBar(temperatureC, totalPressureBara, gasCO2MoleFraction);
  }

  /**
   * Calculate the bare-steel rate from the section 5.2 correlation. Intermediate temperatures linearly interpolate the
   * two surrounding rates at the supplied fugacity, shear stress and pH.
   *
   * @param temperatureC fluid temperature (5 to 150 degrees Celsius)
   * @param co2FugacityBar CO2 fugacity in gas (0.1 to 10 bar)
   * @param inSituPH water pH at operating conditions (3.5 to 6.5)
   * @param wallShearStressPa shear at the wetted wall (1 to 150 Pa)
   * @return unmitigated corrosion rate in mm/year
   * @throws IllegalArgumentException for non-finite or out-of-range inputs
   */
  public static double rateMmPerYear(double temperatureC, double co2FugacityBar, double inSituPH,
      double wallShearStressPa) {
    return M506Correlation.rateMmPerYear(temperatureC, co2FugacityBar, inSituPH, wallShearStressPa);
  }
}

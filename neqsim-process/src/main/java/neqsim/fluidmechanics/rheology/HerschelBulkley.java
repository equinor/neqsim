package neqsim.fluidmechanics.rheology;

/**
 * Time-independent Herschel-Bulkley fluid in SI units. Zero yield stress gives a power law. Unit flow index gives a
 * Bingham fluid, or a Newtonian fluid if yield stress is zero.
 *
 * @param yieldStressPa nonnegative yield stress in Pa
 * @param consistency positive consistency in Pa s^n
 * @param flowIndex positive dimensionless exponent n
 * @author NeqSim
 * @version 1.0
 */
public record HerschelBulkley(double yieldStressPa, double consistency, double flowIndex) {
  /**
   * Validates finite material properties.
   *
   * @throws IllegalArgumentException if a property is outside its physical domain
   */
  public HerschelBulkley {
    if (!Double.isFinite(yieldStressPa) || yieldStressPa < 0.0 || !Double.isFinite(consistency) || consistency <= 0.0
        || !Double.isFinite(flowIndex) || flowIndex <= 0.0) {
      throw new IllegalArgumentException("Require finite yield stress >= 0, consistency > 0 and flow index > 0");
    }
  }

  /**
   * Evaluates the signed inverse constitutive law, including the unyielded plug.
   *
   * @param stressPa signed shear stress in Pa
   * @return signed shear rate in inverse seconds
   * @throws IllegalArgumentException for nonfinite stress
   */
  public double shearRate(double stressPa) {
    if (!Double.isFinite(stressPa)) {
      throw new IllegalArgumentException("Shear stress must be finite");
    }
    double excess = Math.abs(stressPa) - yieldStressPa;
    if (excess <= 0.0) {
      return 0.0;
    }
    return Math.copySign(Math.pow(excess / consistency, 1.0 / flowIndex), stressPa);
  }

  /**
   * Computes fully developed laminar flow in a circular pipe with no wall slip. The caller must establish laminar
   * conditions and remove hydrostatic contributions.
   *
   * @param diameterM positive internal diameter in metres
   * @param pressureDropPerMetre signed frictional loss per unit length in Pa/m
   * @return signed volume flow in cubic metres per second, zero below or at yield
   * @throws IllegalArgumentException for invalid diameter or nonfinite gradient or wall stress
   */
  public double laminarPipeFlow(double diameterM, double pressureDropPerMetre) {
    if (!Double.isFinite(diameterM) || diameterM <= 0.0) {
      throw new IllegalArgumentException("Internal diameter must be finite and positive");
    }
    double radius = diameterM * 0.5;
    double wallStress = pressureDropPerMetre * (radius * 0.5);
    double wallRate = shearRate(wallStress);
    if (wallRate == 0.0) {
      return 0.0;
    }
    // Integrate pi*r^2*shearRate over the yielded layer using distance from the plug.
    double plug = yieldStressPa / Math.abs(wallStress);
    double layer = (Math.abs(wallStress) - yieldStressPa) / Math.abs(wallStress);
    double m = 1.0 / flowIndex;
    double integral = plug * plug / (m + 1.0) + 2.0 * plug * layer / (m + 2.0) + layer * layer / (m + 3.0);
    return Math.PI * radius * radius * radius * wallRate * layer * integral;
  }
}

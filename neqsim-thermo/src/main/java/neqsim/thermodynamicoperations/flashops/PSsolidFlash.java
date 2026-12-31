package neqsim.thermodynamicoperations.flashops;

import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.SolidFormationCheck;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Find the temperature and the phases, including one pure solid, at a given pressure and total entropy.
 *
 * <p>
 * This is the isentropic step of expanders and compressors for a fluid that can form ice or dry ice. Most of these
 * steps end where nothing freezes. The ordinary entropy flash is therefore tried first. A component stays in the fluid
 * when its fugacity there is lower than that of its pure solid. If this holds for all selected components, the state is
 * stable. It is then the only answer, because the entropy of the stable state always rises with temperature.
 * </p>
 *
 * <p>
 * Otherwise the search in {@link SolidSpecificationFlash} finds the state with solid.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class PSsolidFlash extends SolidSpecificationFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Accepted entropy error, relative to n R. About 8e-8 J/(mol K), which is the limit of the ordinary flash too. */
  private static final double ENTROPY_TOLERANCE = 1.0e-8;

  /**
   * Constructor for PSsolidFlash.
   *
   * @param system fluid with the solid check on for one component
   * @param entropy specified total entropy in J/K
   */
  public PSsolidFlash(SystemInterface system, double entropy) {
    super(system, entropy, ENTROPY_TOLERANCE);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalArgumentException if the entropy is not finite, or the temperature, pressure or amount is not valid
   * @throws IllegalStateException if no state with the specified entropy is found
   */
  @Override
  public void run() {
    PSFlash.validateInput(system, specification);
    if (!solvedWithoutSolid()) {
      super.run();
    }
  }

  /**
   * Try the ordinary entropy flash and check that nothing would freeze in its answer.
   *
   * @return true when the fluid now has the specified entropy and is stable without a solid
   */
  private boolean solvedWithoutSolid() {
    double startTemperature = system.getTemperature();
    double pressure = system.getPressure();
    try {
      solveFluidsOnly();
      if (nothingFreezes()) {
        system.init(3);
        return true;
      }
    } catch (RuntimeException ex) {
      // The ordinary flash can fail where the fluid is far from stable. The search with solid does not need its answer.
      logger.debug("No fluid state with the specified entropy at {} bara", pressure, ex);
      system.setTemperature(startTemperature);
      system.setPressure(pressure);
    }
    return false;
  }

  /**
   * Compare the fugacity of every selected component with that of its pure solid.
   *
   * @return true when all selected components stay in the fluid; false when one freezes or when it can not be decided
   */
  private boolean nothingFreezes() {
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      ComponentInterface component = system.getPhase(0).getComponent(i);
      // The solid flash does not look for a solid above the triple point temperature either.
      if (component.doSolidCheck() && component.getz() > 0.0
          && system.getTemperature() <= component.getTriplePointTemperature()) {
        double ratio = new SolidFormationCheck.SaturationRatio(system, component.getComponentName()).of(system);
        if (!(ratio < 1.0)) {
          return false;
        }
      }
    }
    return true;
  }

  /** {@inheritDoc} */
  @Override
  String propertyName() {
    return "entropy";
  }

  /** {@inheritDoc} */
  @Override
  String unit() {
    return "J/K";
  }

  /** {@inheritDoc} */
  @Override
  double propertyValue() {
    return system.getEntropy();
  }

  /** {@inheritDoc} */
  @Override
  double temperatureSlope() {
    return system.getCp() / system.getTemperature();
  }

  /** {@inheritDoc} */
  @Override
  double scale(double temperature) {
    return system.getTotalNumberOfMoles() * ThermodynamicConstantsInterface.R;
  }

  /** {@inheritDoc} */
  @Override
  void runFluidFlash(ThermodynamicOperations operations) {
    operations.PSflash(specification);
  }
}

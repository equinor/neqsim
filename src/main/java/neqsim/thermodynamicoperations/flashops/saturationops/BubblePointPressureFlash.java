package neqsim.thermodynamicoperations.flashops.saturationops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * bubblePointPressureFlash class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class BubblePointPressureFlash extends ConstantDutyPressureFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(BubblePointPressureFlash.class);

  /**
   * Constructor for bubblePointPressureFlash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public BubblePointPressureFlash(SystemInterface system) {
    super(system);
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    run(true);
  }

  /**
   * Solve with one bounded restart after a trivial mixture root.
   *
   * @param allowRestart whether to retry from a sub-bubble Wilson estimate
   */
  private void run(boolean allowRestart) {
    setSuperCritical(false);
    if (system.getPhase(0).getNumberOfComponents() == 1) {
      ComponentInterface comp = system.getPhase(0).getComponent(0);
      if (system.getTemperature() >= comp.getTC()) {
        // For SAFT-VR Mie, the model Tc differs from NIST Tc in the database.
        // Only throw if clearly supercritical (well above NIST Tc).
        String modelName = system.getModelName() == null ? "" : system.getModelName();
        if (!modelName.contains("SAFT")) {
          throw new IllegalStateException("System is supercritical");
        }
      }
      double pGuess = comp.getAntoineVaporPressure(system.getTemperature());
      if (Double.isNaN(pGuess) || pGuess <= 0 || pGuess < comp.getTriplePointPressure() || pGuess > comp.getPC()) {
        double tTrip = comp.getTriplePointTemperature();
        double tCrit = comp.getTC();
        double pTrip = comp.getTriplePointPressure();
        double pCrit = comp.getPC();
        double frac = (system.getTemperature() - tTrip) / (tCrit - tTrip);
        pGuess = pTrip + frac * (pCrit - pTrip);
      }
      if (system.getPhase(0).getClass() == neqsim.thermo.phase.PhaseSrkEos.class
          || system.getPhase(0).getClass() == neqsim.thermo.phase.PhasePrEos.class) {
        system.init(0);
        system.init(1);
        pGuess = neqsim.thermo.phase.CubicPureSaturation.pressure((neqsim.thermo.phase.PhaseEos) system.getPhase(0));
      }
      system.setPressure(pGuess);
    }

    int iterations = 0;
    int maxNumberOfIterations = 500;
    double yold = 0;
    double ytotal = 1;
    // double deriv = 0, funk = 0;
    boolean chemSolved = true;
    // logger.info("starting");
    // system.setPressure(1.0);
    system.init(0);
    system.setNumberOfPhases(2);
    system.setBeta(1, 1.0 - 1e-10);
    system.setBeta(0, 1e-10);

    double oldPres = 0;
    double oldChemPres = 1;
    if (system.isChemicalSystem()) {
      system.getChemicalReactionOperations().solveChemEq(1, 0);
      system.getChemicalReactionOperations().solveChemEq(1, 1);
    }

    for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
      system.getPhases()[1].getComponent(i).setx(system.getPhases()[0].getComponent(i).getz());
      if (system.getPhases()[0].getComponent(i).getIonicCharge() != 0) {
        system.getPhases()[0].getComponent(i).setx(1e-40);
      } else {
        system.getPhases()[0].getComponent(i)
            .setx(system.getPhases()[0].getComponent(i).getK() * system.getPhases()[1].getComponent(i).getx());
      }
    }

    ytotal = 0.0;
    for (int i = 0; i < system.getPhases()[0].getNumberOfComponents(); i++) {
      ytotal += system.getPhases()[0].getComponent(i).getx();
    }

    double ktot = 0.0;
    // The vapor sum can reach unity before each component is in fugacity equilibrium.
    double compositionChange = 0.0;
    int chemIter = 0;

    chemLoop: do {
      chemIter++;
      oldChemPres = system.getPressure();
      iterations = 0;
      do {
        iterations++;
        for (int i = 0; i < system.getPhases()[0].getNumberOfComponents(); i++) {
          system.getPhases()[0].getComponent(i).setx(system.getPhases()[0].getComponent(i).getx() / ytotal);
        }
        system.init(3);
        oldPres = system.getPressure();
        ktot = 0.0;
        compositionChange = 0.0;
        for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
          double previousK = system.getPhase(0).getComponent(i).getK();
          int kIter = 0;
          int maxKIter = 100;
          do {
            yold = system.getPhases()[0].getComponent(i).getx();
            if (!Double.isNaN(Math.exp(Math.log(system.getPhases()[1].getComponent(i).getFugacityCoefficient())
                - Math.log(system.getPhases()[0].getComponent(i).getFugacityCoefficient())))) {
              if (system.getPhase(0).getComponent(i).getIonicCharge() != 0
                  || system.getPhase(0).getComponent(i).isIsIon()) {
                system.getPhases()[0].getComponent(i).setK(1e-40);
              } else {
                system.getPhases()[0].getComponent(i)
                    .setK(Math.exp(Math.log(system.getPhases()[1].getComponent(i).getFugacityCoefficient())
                        - Math.log(system.getPhases()[0].getComponent(i).getFugacityCoefficient())));
              }
            }
            system.getPhases()[1].getComponent(i).setK(system.getPhases()[0].getComponent(i).getK());
            system.getPhases()[0].getComponent(i)
                .setx(system.getPhases()[0].getComponent(i).getK() * system.getPhases()[1].getComponent(i).getx());
            // logger.info("y err " +
            // Math.abs(system.getPhases()[0].getComponent(i).getx()-yold));
            kIter++;
          } while (Math.abs(system.getPhases()[0].getComponent(i).getx() - yold) / yold > 1e-8 && kIter < maxKIter);
          if (system.getPhase(0).getComponent(i).getz() > 0.0 && !system.getPhase(0).getComponent(i).isIsIon()) {
            compositionChange = Math.max(compositionChange,
                Math.abs(system.getPhase(0).getComponent(i).getK() / previousK - 1.0));
          }
          ktot += Math.abs(system.getPhases()[1].getComponent(i).getK() - 1.0);
        }
        for (int i = 0; i < system.getPhases()[0].getNumberOfComponents(); i++) {
          if (!Double.isNaN(system.getPhases()[0].getComponent(i).getK())) {
            system.getPhases()[0].getComponent(i)
                .setx(system.getPhases()[0].getComponent(i).getK() * system.getPhases()[1].getComponent(i).getx());
          } else {
            system.init(0);
            logger.error("k err. : nan");
          }
        }

        ytotal = 0.0;
        for (int i = 0; i < system.getPhases()[0].getNumberOfComponents(); i++) {
          ytotal += system.getPhases()[0].getComponent(i).getx();
        }
        // zlogger.info("ytot " + ytotal + " pres " + system.getPressure());

        // system.getPhase(0).normalize();

        if (ytotal > 1.5) {
          ytotal = 1.5;
        }
        if (ytotal < 0.5) {
          ytotal = 0.5;
        }
        // Add dampening to improve convergence, especially near critical point
        double dampingFactor = 0.7;
        double newPressure = system.getPressure() * (1.0 - dampingFactor + dampingFactor * ytotal);
        system.setPressure(newPressure);
        // + 0.5*(ytotal*system.getPressure()-system.getPressure()));
        if (system.getPressure() < 0) {
          system.setPressure(oldChemPres / 2.0);
          continue chemLoop;
        }
        if (system.getPressure() > 5 * oldChemPres) {
          system.setPressure(oldChemPres * 5);
          continue chemLoop;
        }
        // logger.info("iter in bub calc " + iterations + " pres " +
        // system.getPressure()+ " ytot " + ytotal + " chem iter " + chemIter);
      } while (((((Math.abs(ytotal - 1.0)) > 1e-7) || Math.abs(oldPres - system.getPressure()) / oldPres > 1e-6
          || compositionChange > 1e-8) && (iterations < maxNumberOfIterations)) || iterations < 5);

      if (system.isChemicalSystem()) { // && (iterations%3)==0 && iterations<50){
        chemSolved = system.getChemicalReactionOperations().solveChemEq(1, 1);
        system.setBeta(1, 1.0 - 1e-10);
        system.setBeta(0, 1e-10);
      }
      // logger.info("iter in bub calc " + iterations + " pres " +
      // system.getPressure()+ " chem iter " + chemIter);
    } while ((Math.abs(oldChemPres - system.getPressure()) / oldChemPres > 1e-6 || chemIter < 2 || !chemSolved
        || compositionChange > 1e-8) && chemIter < 20);
    // if(system.getPressure()>300) system.setPressure(300.0);
    // logger.info("iter in bub calc " + iterations + " pres " +
    // system.getPressure()+ " chem iter " + chemIter);
    // logger.info("iter " + iterations + " XTOT " +ytotal + " ktot " +ktot);
    system.init(1);
    if (!Double.isFinite(ytotal) || Math.abs(ytotal - 1.0) > 1e-4 || !(compositionChange <= 1e-7)
        || ktot < 1e-3 && system.getPhase(0).getNumberOfComponents() > 1) {
      logger.info("ytot " + Math.abs(ytotal - 1.0));
      setSuperCritical(true);
    }
    if (isSuperCritical() && allowRestart && ktot < 1e-3 && system.getNumberOfComponents() > 1
        && !system.isChemicalSystem()) {
      // Start below the estimated bubble pressure to retain distinct vapor and liquid roots.
      double guess = 0.5 * WilsonSaturationEstimate.bubblePressure(system);
      if (Double.isFinite(guess) && guess > 0.0) {
        system.setPressure(guess);
        run(false);
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }
}

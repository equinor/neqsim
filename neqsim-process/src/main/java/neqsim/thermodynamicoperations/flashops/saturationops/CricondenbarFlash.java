package neqsim.thermodynamicoperations.flashops.saturationops;

import java.util.Arrays;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.mathlib.linearalgebra.EjmlLinearAlgebra;
import neqsim.mathlib.linearalgebra.LinearAlgebraOperations;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.PTPhaseEnvelopeMichelsen;

/**
 * CricondenbarFlash class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class CricondenbarFlash extends ConstantDutyPressureFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger for flash diagnostics. */
  static Logger logger = LogManager.getLogger(ConstantDutyFlash.class);

  /** Linear algebra operations used by the flash solver. */
  private static final LinearAlgebraOperations ALGEBRA = new EjmlLinearAlgebra();

  /** Jacobian matrix for the cricondenbar flash equations. */
  double[][] Jac;

  /** Residual vector for the cricondenbar flash equations. */
  double[] fvec;

  /**
   * Constructor for CricondenbarFlash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public CricondenbarFlash(SystemInterface system) {
    super(system);
    Jac = new double[system.getPhase(0).getNumberOfComponents() + 1][system.getPhase(0).getNumberOfComponents() + 1];
    fvec = new double[system.getPhase(0).getNumberOfComponents() + 1];
  }

  /**
   * calcx.
   *
   * @return a double
   */
  public double calcx() {
    double xtotal = 0;
    for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
      system.getPhases()[0].getComponent(i)
          .setK(Math.exp(system.getPhases()[1].getComponent(i).getLogFugacityCoefficient()
              - system.getPhases()[0].getComponent(i).getLogFugacityCoefficient()));

      system.getPhases()[1].getComponent(i).setK(system.getPhases()[0].getComponent(i).getK());
      system.getPhases()[1].getComponent(i)
          .setx(1.0 / system.getPhases()[0].getComponent(i).getK() * system.getPhases()[1].getComponent(i).getz());
      // ktot += Math.abs(system.getPhases()[1].getComponent(i).getK() - 1.0);
    }
    xtotal = 0.0;
    for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
      xtotal += system.getPhases()[1].getComponent(i).getx();
    }
    return xtotal;
  }

  /**
   * initMoleFraction.
   *
   * @return a double
   */
  public double initMoleFraction() {
    double[] XI = new double[system.getPhase(0).getNumberOfComponents()];
    // double sumX = 0.0;
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      XI[i] = Math.exp(Math.log(system.getPhase(0).getComponent(i).getz())
          + system.getPhase(0).getComponent(i).getLogFugacityCoefficient()
          - system.getPhase(1).getComponent(i).getLogFugacityCoefficient());
      // sumX += XI[i];
    }
    double tempSumXI = 1.0; // sumX;
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      system.getPhase(1).getComponent(i).setx(XI[i] / tempSumXI);
    }
    return tempSumXI;
  }

  /**
   * Calculate the same refined maximum as the primary entry point.
   */
  public void run2() {
    run();
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    ThermodynamicOperations trace = new ThermodynamicOperations(system.clone());
    trace.calcPTphaseEnvelope();
    if (((PTPhaseEnvelopeMichelsen) trace.getOperation()).isAqueousDewLineSeparated()) {
      // The envelope is for the fluid without water, methanol or glycol, so the whole feed is not at equilibrium there.
      double[] cricondenbar = trace.get("cricondenbar");
      if (!Double.isFinite(cricondenbar[1])) {
        throw new IllegalStateException("The envelope has no cricondenbar below the pressure limit");
      }
      system.setTemperature(cricondenbar[0]);
      system.setPressure(cricondenbar[1]);
      return;
    }
    new ThermodynamicOperations(system).calcCricoP(trace.get("cricondenbar"), trace.get("cricondenbarX"),
        trace.get("cricondenbarY"));
  }

  /**
   * Setter for the field <code>fvec</code>.
   */
  public void setfvec() {
    double sumxx = 0;
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      sumxx += system.getPhases()[1].getComponent(i).getx();
      fvec[i] = Math
          .log(system.getPhases()[0].getComponent(i).getFugacityCoefficient()
              * system.getPhases()[0].getComponent(i).getz() * system.getPressure())
          - Math.log(system.getPhases()[1].getComponent(i).getFugacityCoefficient()
              * system.getPhases()[1].getComponent(i).getx() * system.getPressure());
    }
    fvec[system.getPhase(0).getNumberOfComponents()] = 1.0 - sumxx;
    // logger.info("sumx" + sumxx);
  }

  /**
   * setJac.
   */
  public void setJac() {
    for (double[] row : Jac) {
      Arrays.fill(row, 0.0);
    }
    double dij = 0.0;

    double tempJ = 0.0;

    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      for (int j = 0; j < system.getPhase(0).getNumberOfComponents(); j++) {
        dij = i == j ? 1.0 : 0.0; // Kroneckers delta
        tempJ = -dij * 1.0 / system.getPhases()[1].getComponent(i).getx()
            - system.getPhases()[1].getComponent(i).getdfugdx(j);
        Jac[i][j] = tempJ;
      }
    }

    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      Jac[system.getPhase(0).getNumberOfComponents()][i] = -1.0;
    }
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      Jac[i][system.getPhase(0).getNumberOfComponents()] = system.getPhases()[0].getComponent(i).getdfugdp()
          - system.getPhases()[1].getComponent(i).getdfugdp();
    }
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }
}

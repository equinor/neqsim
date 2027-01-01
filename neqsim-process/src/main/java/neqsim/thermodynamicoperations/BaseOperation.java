/*
 * BaseOperation.java
 *
 * Created on 11. august 2001, 20:32
 */

package neqsim.thermodynamicoperations;

import neqsim.thermo.system.SystemInterface;

/**
 * Abstract BaseOperation class.
 *
 * @author esol
 * @version $Id: $Id
 */
public abstract class BaseOperation implements OperationInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Thermodynamic system operated on by this operation. */
  SystemInterface systemThermo = null;

  /**
   * Constructor for BaseOperation.
   */
  public BaseOperation() {
  }

  /** {@inheritDoc} */
  @Override
  public double[] get(String name) {
    return new double[3];
  }

  /** {@inheritDoc} */
  @Override
  public double[] get(String name, double[] defaultValue) {
    double[] result = get(name);
    return result != null ? result : defaultValue;
  }

  /** {@inheritDoc} */
  @Override
  public String[][] getResultTable() {
    return new String[10][3];
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem() {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public org.jfree.chart.JFreeChart getJFreeChart(String name) {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }

  /** {@inheritDoc} */
  @Override
  public double[][] getPoints(int i) {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public void addData(String name, double[][] data) {
  }
}

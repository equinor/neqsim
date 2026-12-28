package neqsim.process.util.monitor;

import neqsim.process.equipment.distillation.DistillationColumn;

/**
 * Report of a solved distillation column. Stage values are listed from the bottom. The reboiler and the condenser count
 * as stages. A value that does not apply, such as the duty of a missing reboiler, is left out.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class DistillationColumnResponse extends BaseResponse {
  public Double massBalanceError;
  /** Heat added in the reboiler in kW. */
  public Double reboilerDuty_kW;
  /** Heat added in the condenser in kW, negative for cooling. */
  public Double condenserDuty_kW;
  /** Temperature in the reboiler in °C. */
  public Double reboilerTemperature_C;
  /** Temperature in the condenser in °C. */
  public Double condenserTemperature_C;
  /** Given reflux ratio, missing when another specification is used. */
  public Double specifiedRefluxRatio;
  /** Given ratio of vapour to bottom product from the reboiler, missing when another specification is used. */
  public Double specifiedBoilupRatio;
  /** Largest energy imbalance of the stages and the column, as a fraction. */
  public Double energyBalanceErrorRelative;
  /** Solver that gave the result. */
  public String solver;
  /** Status of the last solution. */
  public String solverStatus;
  /** Iterations in the last solution. */
  public Integer iterations;
  public Double[] trayTemperature;
  public Double[] trayPressure;
  public int numberOfTrays;
  public Double[] trayVaporFlowRate;
  public Double[] trayLiquidFlowRate;
  public Double[] trayFeedFlow;
  public Double[] trayMassBalance;

  /**
   * Constructor for DistillationColumnResponse.
   *
   * @param column a {@link neqsim.process.equipment.distillation.DistillationColumn} object
   */
  public DistillationColumnResponse(DistillationColumn column) {
    super(column);
    massBalanceError = column.getMassBalanceError();

    numberOfTrays = column.getNumerOfTrays();
    if (column.hasReboiler()) {
      reboilerDuty_kW = column.getReboiler().getDuty("kW");
      reboilerTemperature_C = column.getReboiler().getTemperature() - 273.15;
      specifiedBoilupRatio = column.getReboiler().isRefluxSet() ? column.getReboiler().getRefluxRatio() : null;
    }
    if (column.hasCondenser()) {
      condenserDuty_kW = column.getCondenser().getDuty("kW");
      condenserTemperature_C = column.getCondenser().getTemperature() - 273.15;
      specifiedRefluxRatio = column.getCondenser().isRefluxSet() ? column.getCondenser().getRefluxRatio() : null;
    }
    energyBalanceErrorRelative = column.getEnergyBalanceError();
    solver = String.valueOf(column.getLastSolverTypeUsed());
    solverStatus = String.valueOf(column.getLastSolveStatus());
    iterations = column.getLastIterationCount();
    trayTemperature = new Double[numberOfTrays];
    trayMassBalance = new Double[numberOfTrays];
    trayVaporFlowRate = new Double[numberOfTrays];
    trayLiquidFlowRate = new Double[numberOfTrays];
    trayFeedFlow = new Double[numberOfTrays];
    trayFeedFlow = new Double[numberOfTrays];
    for (int i = 0; i < numberOfTrays; i++) {
      trayFeedFlow[i] = column.getTray(i).getFeedRate("kg/hr");
    }
    for (int i = 0; i < numberOfTrays; i++) {
      trayMassBalance[i] = column.getTray(i).massBalance();
    }
    trayPressure = new Double[numberOfTrays];
    for (int i = 0; i < numberOfTrays; i++) {
      trayTemperature[i] = column.getTray(i).getTemperature() - 273.15;
      trayPressure[i] = column.getTray(i).getPressure("bara");
      trayVaporFlowRate[i] = column.getTray(i).getVaporFlowRate("kg/hr");
      trayLiquidFlowRate[i] = column.getTray(i).getLiquidFlowRate("kg/hr");
    }
  }
}

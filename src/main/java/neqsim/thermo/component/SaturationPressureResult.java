package neqsim.thermo.component;

import java.util.OptionalDouble;

/**
 * Outcome of evaluating a component's liquid-vapour pressure correlation at a specified temperature. The form
 * identifies the equation used by the component, without implying a fitted temperature range.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SaturationPressureResult {
  /** The first applicable outcome, in the evaluation order documented in the component database guide. */
  public enum Status {
    VALUE, INVALID_TEMPERATURE, ION, MISSING_CORRELATION, UNKNOWN_FORM, INVALID_CRITICAL_DATA,
    ABOVE_CRITICAL_TEMPERATURE, NUMERICAL_FAILURE
  }

  private final Status status;
  private final AntoineForm form;
  private final OptionalDouble pressureBar;

  private SaturationPressureResult(Status status, AntoineForm form, OptionalDouble pressureBar) {
    this.status = status;
    this.form = form;
    this.pressureBar = pressureBar;
  }

  /**
   * Evaluate through the component's public correlation after checking its physical domain.
   *
   * @param component component providing the correlation and critical data
   * @param temperature temperature in kelvin
   * @return a value in bara or a specific absence/failure status
   */
  static SaturationPressureResult evaluate(ComponentInterface component, double temperature) {
    AntoineForm form = component.getAntoineForm();
    Status status;
    if (!Double.isFinite(temperature) || temperature <= 0.0) {
      status = Status.INVALID_TEMPERATURE;
    } else if (component.isIsIon() || component.getIonicCharge() != 0.0) {
      status = Status.ION;
    } else if (!component.hasAntoineVaporPressureCorrelation()) {
      status = Status.MISSING_CORRELATION;
    } else if (form == AntoineForm.UNKNOWN_LABEL) {
      status = Status.UNKNOWN_FORM;
    } else if (!Double.isFinite(component.getTC()) || component.getTC() <= 0.0 || !Double.isFinite(component.getPC())
        || component.getPC() <= 0.0) {
      status = Status.INVALID_CRITICAL_DATA;
    } else if (temperature > component.getTC()) {
      status = Status.ABOVE_CRITICAL_TEMPERATURE;
    } else {
      double pressure = component.getAntoineVaporPressure(temperature);
      if (Double.isFinite(pressure) && pressure > 0.0 && pressure <= component.getPC()) {
        return new SaturationPressureResult(Status.VALUE, form, OptionalDouble.of(pressure));
      }
      status = Status.NUMERICAL_FAILURE;
    }
    return new SaturationPressureResult(status, form, OptionalDouble.empty());
  }

  /** @return reason for absence or VALUE when a pressure is present */
  public Status getStatus() {
    return status;
  }

  /** @return selected correlation form or its classification for an unrecognized or missing record */
  public AntoineForm getForm() {
    return form;
  }

  /** @return absolute pressure in bar, present only for VALUE */
  public OptionalDouble getPressureBar() {
    return pressureBar;
  }
}

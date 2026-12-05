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
    /** A valid pressure was calculated. */
    VALUE,
    /** The temperature is non-finite or non-positive. */
    INVALID_TEMPERATURE,
    /** The component is an ion. */
    ION,
    /** No vapor-pressure correlation is available. */
    MISSING_CORRELATION,
    /** The correlation form is unrecognized. */
    UNKNOWN_FORM,
    /** Critical temperature or pressure is non-finite or non-positive. */
    INVALID_CRITICAL_DATA,
    /** The temperature exceeds the critical temperature. */
    ABOVE_CRITICAL_TEMPERATURE,
    /** The calculated pressure is invalid or exceeds the critical pressure. */
    NUMERICAL_FAILURE
  }

  /** Evaluation outcome. */
  private final Status status;
  /** Correlation form reported by the component. */
  private final AntoineForm form;
  /** Calculated pressure in bara, present only for a valid result. */
  private final OptionalDouble pressureBar;

  /**
   * Creates the outcome of a saturation-pressure evaluation.
   *
   * @param status evaluation outcome
   * @param form correlation form reported by the component
   * @param pressureBar calculated pressure in bara when present
   */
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

  /**
   * Returns the evaluation outcome.
   *
   * @return reason for absence or VALUE when a pressure is present
   */
  public Status getStatus() {
    return status;
  }

  /**
   * Returns the correlation form.
   *
   * @return selected correlation form or its classification for an unrecognized or missing record
   */
  public AntoineForm getForm() {
    return form;
  }

  /**
   * Returns the calculated pressure when available.
   *
   * @return absolute pressure in bar, present only for VALUE
   */
  public OptionalDouble getPressureBar() {
    return pressureBar;
  }
}

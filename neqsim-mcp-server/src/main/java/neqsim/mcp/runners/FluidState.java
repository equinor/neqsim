package neqsim.mcp.runners;

import com.google.gson.JsonElement;
import java.util.Set;

/**
 * Reads a temperature or a pressure that is given with a unit, and refuses what it can not read.
 *
 * <p>
 * The conversions are those of {@code runFlash}, so a unit means the same in every tool that uses this class. An
 * unknown unit is an error: reading 60 degC as 60 K, or 1450 psig as 1450 bara, gives a result that looks right for a
 * state that nobody asked for.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class FluidState {
  /**
   * Utility class.
   */
  private FluidState() {
  }

  /**
   * Reads a temperature.
   *
   * @param element number in kelvin, or an object with {@code value} and {@code unit}
   * @return temperature in kelvin
   * @throws IllegalArgumentException if the value is not a finite number or the unit is unknown
   */
  static double temperatureK(JsonElement element) {
    double temperatureK = FlashRunner.parseTemperature(element);
    if (hasOtherFields(element) || !Double.isFinite(temperatureK)) {
      throw new IllegalArgumentException(
          "Invalid temperature value or unit in " + element + ". Use a finite value in K, C, F or R");
    }
    return temperatureK;
  }

  /**
   * Reads a pressure. Both psi and psia denote absolute pressure.
   *
   * @param element number in bara, or an object with {@code value} and {@code unit}
   * @return absolute pressure in bara
   * @throws IllegalArgumentException if the value is not a finite number or the unit is unknown
   */
  static double pressureBara(JsonElement element) {
    double pressureBara = FlashRunner.parsePressure(element);
    if (hasOtherFields(element) || !Double.isFinite(pressureBara)) {
      throw new IllegalArgumentException("Invalid pressure value or unit in " + element
          + ". Use a finite value in bara, barg, Pa, kPa, MPa, psi, psia or atm");
    }
    return pressureBara;
  }

  /**
   * Tells whether an object has more than a value and a unit. With a misspelled {@code unit}, the value would be read
   * in the default unit.
   *
   * @param element number or object
   * @return true when there is a field that is not read
   */
  private static boolean hasOtherFields(JsonElement element) {
    return element.isJsonObject() && !Set.of("value", "unit").containsAll(element.getAsJsonObject().keySet());
  }
}

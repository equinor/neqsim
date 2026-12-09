package neqsim.process.mechanicaldesign;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import neqsim.process.equipment.ProcessEquipmentInterface;

/**
 * Identifies audited numerical models that do not represent separate installed equipment.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
final class MechanicalDesignScope {
  private static final Set<String> MODEL_OBJECTS = loadModelObjects();

  private MechanicalDesignScope() {
  }

  /**
   * Checks the exact class so an unclassified physical subclass is never ignored.
   *
   * @param unit object in the solved process
   * @return whether the audited class has no independent physical mechanical scope
   */
  static boolean isModelObject(ProcessEquipmentInterface unit) {
    return MODEL_OBJECTS.contains(unit.getClass().getName());
  }

  /**
   * Loads the engineering equipment scope. Missing metadata conservatively leaves every unknown class unclassified.
   *
   * @return immutable set of fully qualified class names
   */
  private static Set<String> loadModelObjects() {
    Set<String> classes = new HashSet<String>();
    try (InputStream input = MechanicalDesignScope.class.getResourceAsStream("nonphysical-equipment.txt")) {
      if (input != null) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
          String line;
          while ((line = reader.readLine()) != null) {
            String name = line.trim();
            if (!name.isEmpty() && !name.startsWith("#")) {
              classes.add(name);
            }
          }
        }
      }
    } catch (IOException ex) {
      return Collections.emptySet();
    }
    return Collections.unmodifiableSet(classes);
  }
}

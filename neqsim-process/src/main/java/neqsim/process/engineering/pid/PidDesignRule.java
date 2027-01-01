package neqsim.process.engineering.pid;

import java.util.List;
import neqsim.process.equipment.ProcessEquipmentInterface;

/**
 * Deterministic rule that proposes traceable P&amp;ID elements for supported equipment.
 *
 * @author NeqSim
 * @version 1.0
 */
public interface PidDesignRule {
  /**
   * Returns the stable identifier for this rule.
   *
   * @return rule identifier
   */
  String getId();

  /**
   * Returns the order in which this rule is applied.
   *
   * @return rule order
   */
  int getOrder();

  /**
   * Determines whether this rule supports the supplied equipment.
   *
   * @param equipment process equipment to check
   * @return true if the rule can propose elements for the equipment
   */
  boolean supports(ProcessEquipmentInterface equipment);

  /**
   * Proposes traceable P&amp;ID elements for the supplied equipment.
   *
   * @param context context used to create and trace proposed elements
   * @param equipment process equipment being documented
   * @return proposed P&amp;ID elements
   */
  List<PidElement> propose(PidDesignContext context, ProcessEquipmentInterface equipment);
}

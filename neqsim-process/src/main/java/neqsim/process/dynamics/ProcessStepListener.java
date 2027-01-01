package neqsim.process.dynamics;

/**
 * Equipment that reports over a complete {@code ProcessSystem.runTransient(dt, id)} call.
 *
 * <p>
 * One such call can be divided into many sub-steps, and the equipment then receives one {@code runTransient} call for
 * each of them. These two calls mark the outer step, so the equipment can sum its own balance over all sub-steps.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public interface ProcessStepListener {
  /** Marks the start of an outer process step, before its first sub-step. */
  void processStepStarted();

  /** Marks the end of an outer process step, also when a sub-step failed. */
  void processStepEnded();
}

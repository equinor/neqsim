package neqsim.mcp.runners;

import com.google.gson.JsonObject;
import java.util.List;
import neqsim.mcp.model.ResultProvenance;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.stream.Stream;

/**
 * A calculation over time that starts from the steady state of a two-fluid pipe. {@link PipelineRunner} builds the
 * pipe, solves the steady state and then runs the study.
 *
 * @author Even Solbraa
 * @version 1.0
 */
interface PipelineStudy {
  /**
   * Gets the name of the field with the settings. The results have the same name in the reply.
   *
   * @return field name
   */
  String field();

  /**
   * Checks the feed of the request, and sets its rate when the study gives one.
   *
   * @param feed feed with the fluid of the request, not solved
   * @param flowRateGiven true when the request has a flow rate, which is then set on the feed
   * @throws DynamicInput.InvalidField if the study can not run with this feed
   */
  void prepareFeed(Stream feed, boolean flowRateGiven);

  /**
   * Selects the solver settings. Call before the steady solve.
   *
   * @param pipe configured pipe
   */
  void configure(TwoFluidPipe pipe);

  /**
   * Advances the pipe from its steady state. An early stop keeps the finished part.
   *
   * @param pipe pipe after the steady solve
   * @param requestStart start of the request in epoch milliseconds
   */
  void run(TwoFluidPipe pipe, long requestStart);

  /**
   * Lists the reasons for which the run must not be used as it is.
   *
   * @param pipe pipe at the end of the run
   * @return reasons, empty for a run that passed
   */
  List<String> failures(TwoFluidPipe pipe);

  /**
   * Lists the diagnostics that need a review.
   *
   * @param pipe pipe at the end of the run
   * @return warnings, empty for a clean run
   */
  List<String> warnings(TwoFluidPipe pipe);

  /**
   * Builds the reply block.
   *
   * @param pipe pipe at the end of the run
   * @param fullDetail true when the request asks for all details
   * @return results of the run
   */
  JsonObject results(TwoFluidPipe pipe, boolean fullDetail);

  /**
   * Tells if a next calculation can start from the outlet stream at the end of the run.
   *
   * @return false when the outlet at one moment does not represent the flow
   */
  boolean hasRepresentativeOutlet();

  /**
   * Adds the name, the assumptions and the limitations of the study.
   *
   * @param provenance provenance of the reply
   */
  void describe(ResultProvenance provenance);
}

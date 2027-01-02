package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import neqsim.process.dynamics.TransientStepTransaction;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests identity and lifetime of shared material ports during transient checkpoint collection.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class SharedStreamCheckpointTest extends neqsim.NeqSimTest {
  /**
   * Counts copies of this particular live inlet, excluding copies made from its detached descendants.
   *
   * @author NeqSim development team
   * @version 1.0
   */
  private static final class CountingFluid extends SystemSrkEos {
    private static final long serialVersionUID = 1L;
    private int copies;

    /** Make a single-phase feed with pressure and temperature well away from methane saturation. */
    private CountingFluid() {
      super(313.15, 70.0);
      addComponent("methane", 1.0);
      setMixingRule(2);
    }

    /** {@inheritDoc} */
    @Override
    public SystemSrkEos clone() {
      copies++;
      return super.clone();
    }
  }

  /** A registered feed and the connected pipe must see one detached fluid per transaction. */
  @Test
  void copiesTheLiveInletOncePerTransaction() {
    Stream feed = new Stream("feed", new CountingFluid());
    feed.setFlowRate(6.0, "kg/sec");
    feed.run();
    AdiabaticPipe pipe = new AdiabaticPipe("line", feed);
    pipe.setLength(5000.0);
    pipe.setDiameter(0.2);
    pipe.run();
    ProcessSystem area = new ProcessSystem("area");
    area.add(feed);
    area.add(pipe);
    CountingFluid live = (CountingFluid) feed.getThermoSystem();
    int before = live.copies;
    try (TransientStepTransaction trial = area.beginTransientStepTransaction()) {
      assertEquals(1, live.copies - before);
      feed.setTemperature(320.0, "K");
      trial.commit();
    }
    try (TransientStepTransaction retry = area.beginTransientStepTransaction()) {
      assertEquals(2, live.copies - before);
      feed.setTemperature(330.0, "K");
      retry.rollback();
    }
    assertSame(feed, pipe.getInletStream());
    assertNotSame(live, feed.getThermoSystem());
    assertEquals(320.0, feed.getTemperature(), 1.0e-10);
  }

  /** Equal streams, nested collection, separate workers and ungrouped captures must be isolated. */
  @Test
  void sharesOnlyByIdentityDuringOnePass() {
    Stream feed = new Stream("feed", new CountingFluid());
    Stream twin = new Stream("feed", new CountingFluid());
    Stream.TransientState first = Stream.captureWithSharedStreamStates(() -> {
      Stream.TransientState state = feed.captureTransientState();
      assertNotSame(state, twin.captureTransientState());
      assertNotSame(state, Stream.captureWithSharedStreamStates(feed::captureTransientState));
      assertNotSame(state, CompletableFuture.supplyAsync(feed::captureTransientState).join());
      assertSame(state, feed.captureTransientState());
      return state;
    });
    assertNotSame(first, feed.captureTransientState());
    assertNotSame(first, Stream.captureWithSharedStreamStates(feed::captureTransientState));
  }

  /** A failed capture must not retain earlier port values on the worker that runs the next step. */
  @Test
  void releasesPartialCaptureOnFailure() {
    Stream feed = new Stream("feed", new CountingFluid());
    assertThrows(IllegalStateException.class, () -> Stream.captureWithSharedStreamStates(() -> {
      feed.captureTransientState();
      throw new IllegalStateException("participant capture failed");
    }));
    feed.setTemperature(321.0, "K");
    Stream.TransientState next = feed.captureTransientState();
    feed.setTemperature(330.0, "K");
    feed.restoreTransientState(next);
    assertEquals(321.0, feed.getTemperature(), 1.0e-10);
  }

  /**
   * Serialization retains sharing, while each restore obtains its own live thermodynamic state.
   *
   * @throws IOException if writing or reading checkpoints fails
   * @throws ClassNotFoundException if a serialized type cannot be loaded
   */
  @Test
  void serializedOwnersCanRestoreIndependently() throws IOException, ClassNotFoundException {
    Stream feed = new Stream("feed", new CountingFluid());
    Stream.TransientState[] states = Stream.captureWithSharedStreamStates(
        () -> new Stream.TransientState[] {feed.captureTransientState(), feed.captureTransientState()});
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
      out.writeObject(states);
    }
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      states = (Stream.TransientState[]) in.readObject();
    }
    assertSame(states[0], states[1]);
    feed.restoreTransientState(states[0]);
    Object restored = feed.getThermoSystem();
    feed.setTemperature(330.0, "K");
    feed.restoreTransientState(states[1]);
    assertNotSame(restored, feed.getThermoSystem());
    assertEquals(313.15, feed.getTemperature(), 1.0e-10);
  }
}

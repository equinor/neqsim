package neqsim.process.equipment.reactor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.io.ByteArrayInputStream;
import java.io.ObjectInputStream;
import java.io.ObjectStreamClass;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/** Compatibility checks for class descriptors published before the S8 source paths were shortened. */
class S8LegacyApiTest {
  private static final String PREFIX = "neqsim.process.equipment.reactor."
      + "AqueousHydrogenSulfideOxidationS8StreamApplicationBatchReconciliationCheckpointManifestTransition";
  // ObjectOutputStream fixture from the original class in 6db6939ac727ca0574567d78bcca46625c9bcb79.
  private static final String RECEIPT = "rO0ABXNyAIluZXFzaW0ucHJvY2Vzcy5lcXVpcG1lbnQucmVhY3Rvci5BcXVlb3VzSHlkcm9nZW5TdWxmaWRlT3hpZGF0aW"
      + "9uUzhTdHJlYW1BcHBsaWNhdGlvbkJhdGNoUmVjb25jaWxpYXRpb25DaGVja3BvaW50TWFuaWZlc3RUcmFuc2l0aW9uJFJl"
      + "c3VsdAAAAAAAAAPoAgAKSQAPYWRkZWRFbnRyeUNvdW50SQAYYWRkZWRSZWNvbmNpbGlhdGlvbkNvdW50SQAWYWRkZWRTdH"
      + "JpY3RBcHBlbmRDb3VudEkAE2FkZGVkVW5jaGFuZ2VkQ291bnRaAAxzdHJpY3RBcHBlbmRaAAl1bmNoYW5nZWRMABpjYW5k"
      + "aWRhdGVNYW5pZmVzdERpZ2VzdEhleHQAEkxqYXZhL2xhbmcvU3RyaW5nO0wAEm1hbmlmZXN0SWRlbnRpZmllcnEAfgABTA"
      + "AWcHJpb3JNYW5pZmVzdERpZ2VzdEhleHEAfgABWwAQdHJhbnNpdGlvbkRpZ2VzdHQAAltCeHAAAAAAAAAAAAAAAAAAAAAA"
      + "AAF0AAdkaWdlc3RBdAAHZXhhbXBsZXEAfgAEdXIAAltCrPMX+AYIVOACAAB4cAAAACAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
      + "AAAAAAAAAAAAAAAA==";

  /** Untyped null still selects the published legacy overloads. */
  @Test
  void nullLegacyArgumentsRemainUnambiguous() {
    assertThrows(IllegalArgumentException.class, () -> S8QualifiedTransitionChainCheckpoint.create("id", 0L, null));
    assertThrows(IllegalArgumentException.class,
        () -> S8QualifiedTransitionChainCheckpoint.verify("id", 0L, null, null));
  }

  /** Read a released receipt with the standard Java serialization API and check its recovered values. */
  @Test
  void readsOriginalReceipt() throws Exception {
    try (ObjectInputStream input = new ObjectInputStream(
        new ByteArrayInputStream(Base64.getDecoder().decode(RECEIPT)))) {
      AqueousHydrogenSulfideOxidationS8StreamApplicationBatchReconciliationCheckpointManifestTransition.Result receipt = (AqueousHydrogenSulfideOxidationS8StreamApplicationBatchReconciliationCheckpointManifestTransition.Result) input
          .readObject();
      assertEquals("example", receipt.getManifestIdentifier());
      assertEquals("digestA", receipt.getPriorManifestDigestHex());
      assertEquals(32, receipt.getTransitionDigestBytes().length);
    }
  }

  /** Every wrapper, its serializable result and both terminal bytecode descriptors remain linkable. */
  @Test
  void retainsLegacyDescriptors() throws Exception {
    String name = PREFIX;
    String[] extensions = {"", "Chain", "Transition", "Ledger", "Transition", "Chain", "Checkpoint", "Transition",
        "Chain", "Checkpoint", "Transition", "Chain"};
    for (String extension : extensions) {
      name += extension;
      assertNotNull(Class.forName(name).getField("SCHEMA_IDENTIFIER"));
      assertEquals(1000L, ObjectStreamClass.lookup(Class.forName(name + "$Result")).getSerialVersionUID());
    }
    Class<?> input = Class.forName(name + "$Result");
    Class<?> terminal = S8QualifiedTransitionChainCheckpoint.class;
    Class<?> result = S8QualifiedTransitionChainCheckpoint.Result.class;
    assertEquals(result, terminal.getMethod("create", String.class, long.class, input).getReturnType());
    assertEquals(boolean.class, terminal.getMethod("verify", String.class, long.class, input, result).getReturnType());
  }
}

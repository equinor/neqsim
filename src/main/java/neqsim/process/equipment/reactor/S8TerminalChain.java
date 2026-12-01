package neqsim.process.equipment.reactor;

/**
 * Immutable chain evidence consumed by the terminal checkpoint in both public S8 naming families.
 *
 * @author NeqSim
 * @version 1.0
 */
interface S8TerminalChain {
  /** @return digest algorithm name. */
  String getDigestAlgorithm();

  /** @return versioned canonical encoding identifier. */
  String getSchemaIdentifier();

  /** @return caller-owned checkpoint-transition-chain identity. */
  String getCheckpointTransitionChainCheckpointTransitionChainIdentifier();

  /** @return inherited checkpoint-series identity. */
  String getCheckpointTransitionChainCheckpointIdentifier();

  /** @return inherited transition-chain identity. */
  String getCheckpointTransitionChainIdentifier();

  /** @return inherited ledger identity. */
  String getLedgerIdentifier();

  /** @return inherited chain identity. */
  String getChainIdentifier();

  /** @return inherited manifest identity. */
  String getManifestIdentifier();

  /** @return first prior-ledger digest. */
  String getFirstPriorLedgerDigestHex();

  /** @return final candidate-ledger digest. */
  String getFinalCandidateLedgerDigestHex();

  /** @return first prior chain endpoint. */
  String getFirstPriorChainDigestHex();

  /** @return final candidate chain endpoint. */
  String getFinalCandidateChainDigestHex();

  /** @return first prior manifest endpoint. */
  String getFirstPriorManifestDigestHex();

  /** @return final candidate manifest endpoint. */
  String getFinalCandidateManifestDigestHex();

  /** @return first prior checkpoint sequence. */
  long getFirstPriorCheckpointSequence();

  /** @return final candidate checkpoint sequence. */
  long getFinalCandidateCheckpointSequence();

  /** @return exact aggregate checkpoint-sequence delta. */
  long getTotalSequenceDelta();

  /** @return defensive copy of the first prior checkpoint digest. */
  byte[] getFirstPriorCheckpointDigestBytes();

  /** @return defensive copy of the final candidate checkpoint digest. */
  byte[] getFinalCandidateCheckpointDigestBytes();

  /** @return defensive copy of the first prior transition-chain digest. */
  byte[] getFirstPriorCheckpointTransitionChainDigestBytes();

  /** @return defensive copy of the final candidate transition-chain digest. */
  byte[] getFinalCandidateCheckpointTransitionChainDigestBytes();

  /** @return receipt count. */
  int getTransitionCount();

  /** @return strict-append receipt count. */
  int getStrictAppendReceiptCount();

  /** @return unchanged receipt count. */
  int getUnchangedReceiptCount();

  /** @return aggregate appended transition-ledger receipt count. */
  int getAddedReceiptCount();

  /** @return aggregate appended ledger-receipt count. */
  int getAddedLedgerReceiptCount();

  /** @return aggregate appended underlying transition count. */
  int getAddedTransitionCount();

  /** @return aggregate appended strict-append transition count. */
  int getAddedStrictAppendTransitionCount();

  /** @return aggregate appended unchanged transition count. */
  int getAddedUnchangedTransitionCount();

  /** @return aggregate appended reconciliation count. */
  int getAddedReconciliationCount();

  /** @return aggregate appended represented-entry count. */
  int getAddedEntryCount();

  /** @return aggregate appended strict-append entry count. */
  int getAddedStrictAppendCount();

  /** @return aggregate appended unchanged entry count. */
  int getAddedUnchangedCount();

  /** @return defensive copy of raw chain digest bytes. */
  byte[] getChainDigestBytes();
}

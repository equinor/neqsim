---
title: NeqSim Request for Comments process
description: Review process for major public contracts, architecture, and engineering-governance changes.
---

# NeqSim Request for Comments process

A NeqSim Request for Comments (NRC) records a material design decision before
the implementation makes it expensive to change. Small fixes and additive local
features do not require an NRC.

## When an NRC is required

Use an NRC for the change classes listed in `GOVERNANCE.md`, especially public
contract incompatibilities, schema major versions, canonical identity changes,
and safety or qualification semantics.

For a proposed removal, first verify whether the affected contract has shipped
or was explicitly committed to external consumers. An in-repository module or
configured publishing workflow is not proof of publication. A change to an
unreleased, uncommitted API does not require an NRC solely on public-contract
compatibility grounds; independent NRC triggers listed in `GOVERNANCE.md`
still apply.

## Workflow

1. Create `docs/rfcs/NNNN-short-title.md` from the template below and open a
   pull request. A draft or a proposal-only pull request may be used for early
   review; neither is mandatory.
2. Request the owners of every affected subsystem and the reviewers required by
   [governance](../../GOVERNANCE.md). Record alternatives, compatibility effects,
   validation needs, and the engineering-governance boundary.
3. Resolve material comments. Before merging an accepting pull request into the
   default branch, set its NRC status and index entry to `ACCEPTED` and identify
   the pull request in the decision record. The change is proposed until merge;
   **the merge is the acceptance decision**. Its merge timestamp is the decision
   date and its review history records reviewers. No separate acceptance pull
   request or post-merge status edit is required.
4. An implementation may be reviewed separately or in the accepting pull
   request. Acceptance takes effect with the merge, not before it. In either
   case the implementation must satisfy its applicable independent review,
   compatibility, validation, and release gates; link separate implementation
   pull requests to the NRC.
5. A closed, unmerged proposal is not accepted. Record rejection or supersession
   explicitly as `REJECTED` or `SUPERSEDED`, with the reason and any successor;
   merging that status record does not accept the rejected or superseded NRC.

## Historical proposals

Proposal pull requests merged before this policy did not themselves establish
acceptance under the previous process. Reconcile such a record through an
accepting pull request: identify the original proposal and make the status
`ACCEPTED` on merge of the reconciliation, without attributing acceptance to
the earlier merge. Keep unrecorded independent reviews, release decisions and
qualification evidence explicitly unrecorded. The decision record and index
must distinguish acceptance from implementation progress.

## Required sections

```markdown
# NRC-NNNN: Title

- Status: ACCEPTED (effective when the accepting pull request merges)
- Owners: GitHub handles
- Created: YYYY-MM-DD
- Target release: version or UNPLANNED

## Context and problem
## Decision
## Public contracts affected
## Engineering and safety boundary
## Compatibility and migration
## Validation and qualification evidence
## Alternatives considered
## Rollback strategy
## Decision record
```

For a draft, the status above describes the outcome requested on merge, not a
decision already made. Acceptance records architectural agreement. It does not
establish that implementation is complete, qualify an engineering method,
waive required independent review or release checks, or approve its use on an
asset.

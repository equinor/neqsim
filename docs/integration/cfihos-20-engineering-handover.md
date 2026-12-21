---
title: Controlled CFIHOS 2.0 engineering handover
description: Deterministic staging files, verified RDL mappings, gap registers, and fail-closed readiness evidence for CFIHOS 2.0 handover.
---

See [Engineering Deliverables and Handover](../engineering/deliverables-and-handover) for how CFIHOS staging fits with
the canonical engineering graph, DEXPI exchanges, registers, package validation, approvals, and revision control.

CFIHOS 2.0 was published as a major release in November 2025. It provides Core and
Extended Reference Data Library deliveries, an updated data model and dictionary, implementation
guides, and supporting templates. The standard separates the information requirements, data model,
implementation guidance, RDL, and software requirements used to specify, validate, stage, map, and
transfer project information.

NeqSim implements the controlled staging part of that workflow. It does not bundle CFIHOS RDL
content, invent RDL identifiers, reproduce a Principal information requirements, or claim CFIHOS
conformance. Cfihos20HandoverExporter maps the canonical EngineeringGraph through an explicit
project-owned RDL mapping and produces deterministic CSV and JSON evidence for target-system
transformation by the Principal.

## Required mapping controls

Cfihos20ReferenceDataMapping records:

- whether the project uses the CFIHOS 2.0 Core or Extended RDL;
- a URI for the exact controlled RDL delivery;
- a SHA-256 calculated from the supplied RDL bytes;
- the accountable mapping authority and mapping revision;
- exact tag and equipment class identifiers per canonical node;
- exact property and applicable unit-of-measure identifiers; and
- exact document-type identifiers.

Use `verifiedSource` on the exact delivery bytes. For class-aware staging, configure a project
lookup and approve the revision after the last mapping edit. In the following example, the project
supplies all identifiers, the graph, the delivery file and a `Cfihos20ReferenceDataMapping.Lookup`
named `projectLookup`.

~~~java
Cfihos20ReferenceDataMapping mapping = Cfihos20ReferenceDataMapping
    .builder(Cfihos20ReferenceDataMapping.Edition.CORE)
    .verifiedSource("urn:company:cfihos:2.0:core:project-rev-c", controlledRdlFile)
    .release("project-rev-c")
    .mapNode("equipment:20-vg-001", exactTagClassId, exactEquipmentClassId, processUnit, tagStatus)
    .mapProperty(exactTagClassId, "designPressure", exactPropertyId, exactUomId)
    .mapDocument("20-VG-001-datasheet.pdf", exactDocumentTypeId)
    .approvedBy("Project Information Manager", "MAPPING-REV-C")
    .build();

Cfihos20HandoverExporter.Result result =
    Cfihos20HandoverExporter.exportValidated(graph, mapping, outputDirectory, projectLookup);
if (!result.getReport().isReadyForPrincipalTransformation()) {
  throw new IllegalStateException(result.getReport().getFindings().toString());
}
~~~

## Class-specific staging and external evidence

Properties in this table belong to functional tags. Look them up by **tag class and graph property
name**, even when a separate equipment row realizes the tag. For example, these synthetic records
use different property identifiers for the same graph key.

| Tag class | Graph key | Staged property | Unit | Value |
| --- | --- | --- | --- | ---: |
| A | pressure | P-A | bar | 40 |
| B | pressure | P-B | bar | 40 |

The exporter copies the scalar without conversion. Supply the value in the mapped unit and verify
the pressure basis separately. A dimension match alone cannot distinguish bar from kPa or confirm
a gauge reference. The process unit is a project area or unit identifier, distinct from a unit of
measure. Both process unit and tag status must be nonblank project values. The Principal controls
their allowed vocabulary.

The adapter implements `lookup(id)` against a controlled index. Return an immutable
`Cfihos20ReferenceDataMapping.Entry` with the index's own edition, release and SHA-256 of the
original delivery, the returned ID, kind, lifecycle state, dimension and applicable tag classes.
Resolve inherited applicability in the adapter. Never copy the expected pin from a request to
manufacture a match. Return null for an unknown code. An unavailable index should throw
`IOException`. Only active codes of the requested kind from the same edition, release and
digest pass. Property applicability is checked for each class, including repeated uses of a cached
code. A quantity needs a nonblank unit dimension equal to the property dimension. A text property
without a dimension may omit its unit.

One export caches only lookup facts, including unknown IDs. The assessment counts completed
lookups in `recordCounts.rdlLookups`. The next export consults the adapter again. A lookup outage
stops further calls for that package. Rejected codes and missing fields produce blockers and gap
rows. Review the assessment before consuming any CSV because incomplete packages can still
contain valid rows. A verified digest establishes byte identity only. The project remains
responsible for the index, mapping approval and semantic correctness.

`Cfihos20ClassMappingTest` builds this example using public synthetic identifiers and exercises
changed releases, unavailable lookups, invalid classes and incorrect dimensions. Run it alongside
`Cfihos20HandoverExporterTest` for legacy coverage.

## Staging package

| File | Purpose |
|---|---|
| cfihos-tags.csv | Functional tag identity, description, exact tag class, project, and revision |
| cfihos-equipment.csv | Physical equipment identity, exact equipment class, and realized tag |
| cfihos-properties.csv | Scalar values mapped to exact property and UOM identifiers |
| cfihos-documents.csv | Document identity, type, title, and controlled file reference |
| cfihos-relationships.csv | Canonical graph relationships plus equipment-realizes-tag links |
| cfihos-unmapped.csv | Every unclassified node, document, or optional scalar property |
| cfihos-20-assessment.json | Counts, findings, mapping evidence, file digests, and readiness decision |
| cfihos-20-manifest.json | Ordered inventory and SHA-256 digest for every staged payload |

The legacy `export` call with a global-only mapping retains the
`NEQSIM_CONTROLLED_CFIHOS_2_0_STAGING_V1` layout and its original readiness checks.
Conflicting definitions of one global key now fail immediately. Migrate them to separate tag
classes. Repeating an identical global definition is allowed.

`exportValidated` selects `NEQSIM_CONTROLLED_CFIHOS_2_0_STAGING_V2`. The tag CSV appends
`process_unit` and `tag_status` after `revision`. Manifest and assessment schemas use the v2
suffix. The mapping includes the release and sorted class-specific definitions. Supplying a
release, extended node fields or scoped properties also selects V2 with the old export call.
Without a lookup that call returns an incomplete package. Both layouts are NeqSim staging
formats requiring transformation to the Principal's contracted templates.

## Fail-closed decisions

The assessment is INCOMPLETE when:

- the RDL digest was declared rather than verified from controlled bytes;
- the mapping revision lacks project approval;
- a tag-bearing graph node lacks an exact tag-class mapping;
- physical equipment lacks an exact equipment-class mapping;
- a mapped numeric property lacks an exact unit-of-measure mapping;
- a handover document lacks an exact document-type mapping; or
- the graph contains no transferable tag-like nodes.

In V2, missing release, missing process unit or tag status, edits since approval, unavailable
evidence, stale or invalid codes, unusable property associations and invalid dimensions also
block readiness. A global definition cannot fill a missing class-specific assignment.

Unmapped scalar properties are retained in the gap register as warnings because the Principal
contractual data requirements determine whether each property is required. A production release
must reconcile those warnings against the project requirement matrix; absence of a blocker is not
proof of contractual completeness.

Both JSON files state:

- cfihosConformanceClaim=false;
- principalAcceptanceRequired=true; and
- targetSystemTransformationRequired=true.

These controls prevent a deterministic export from being mistaken for information acceptance,
operational readiness, or construction authorization.

## Process activities and case sheets

Use `Cfihos20HandoverExporter.exportProcess(graph, mapping, outputDirectory, projectLookup,
template, Arrays.asList(normal, turndown), omissions)` to produce the V3 staging profile.
Supply the existing single-area JSON template, two `EngineeringCaseSheet` instances and the
register IDs excluded from the study with reasons. An empty exclusions map is valid. The
exporter calls `SteadyStateIntake.prepareFromGraph` once per unique case. It uses the same
material projection and bindings as engineering intake. It never runs the solver.

The V2 tables retain the shared physical register. V3 adds five UTF-8 tables to the inventory.

| CSV file | Keys and interpretation |
| --- | --- |
| `cfihos-process-cases.csv` | Unique case ID with graph project and revision. |
| `cfihos-activities.csv` | Case ID and runtime name identify one operation or stream object. Its tag ID joins the staged register. A recycle names its tear activity in the same case. |
| `cfihos-streams.csv` | Case ID and first directed edge identify a path. Join both endpoints to activities in that case. Read the source port and ordered edge IDs to trace the route. |
| `cfihos-case-values.csv` | Join by case, activity and input field. Each row preserves the original scalar, source unit, source, revision, assumption flag and approval. |
| `cfihos-case-omissions.csv` | Each excluded tag and reason remains visible within its case. |

For example, the same feed can have a normal flow of 3 kg/sec and a turndown flow of
2.5 kg/sec. Map `case.flowRate[kg/sec]` on the feed's functional tag class. For 40 bara
in one sheet and 4 MPa in another, map both `case.pressure[bara]` and `case.pressure[MPa]`
to the applicable property with their respective exact unit IDs before approval. The
project mapping asserts unit equivalence. The lookup checks class applicability and
dimension. The exporter preserves the submitted number and performs no conversion.
The public recycle and three-phase examples in `CfihosProcessHandoverTest` exercise this workflow.

Only explicit case inputs are staged. Physical quantities require checked property and unit
IDs. Structural choices and solver settings retain their original evidence under `CHOICE`
and `SOLVER`. The manifest declares `processValueBasis=CASE_SHEET_INPUTS`. Template defaults,
calculated stream conditions and convergence evidence are outside this profile.

Duplicate case IDs block the entire batch. A missing route, unstaged owner or invalid
quantity suppresses all five sets of rows for the affected case. Other cases remain available
for inspection, with a blocker in the assessment and gap register. Inspect the manifest for
the authoritative file list and use a fresh output directory for each delivery.

The activity and stream cardinalities are provisional NeqSim conventions. The manifest
records `partnerCardinalitiesVerified=false`. Confirm the target profile, cardinalities and
acceptance evidence with the Principal before making any compliance claim.

## Industrial handover sequence

1. Freeze the CFIHOS 2.0 Core or Extended RDL delivery and calculate its digest.
2. Derive the project information requirement matrix and contract deliverable scope.
3. Approve exact node, property, UOM, and document mappings.
4. Compile the canonical engineering graph and export the staging package.
5. Close every blocker and reconcile every optional-property warning with the requirement matrix.
6. Transform to the Principal templates and validate in the named staging/target system.
7. Record review comments, load receipts, rejected records, accepted revisions, and final handover
   authority outside NeqSim.

Official references: [CFIHOS 2.0 standards and downloads](https://www.jip36-cfihos.org/cfihos-standards/)
and [CFIHOS implementation workflow](https://www.jip36-cfihos.org/how-it-works/).

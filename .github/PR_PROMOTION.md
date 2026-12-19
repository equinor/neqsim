# Lossless fork PR promotion

Prefer opening the upstream PR directly from the fork branch. When promoting an existing fork PR, use the connected GitHub API or the CLI helper below. Inspect the source body for confidential information and ambiguous relative issue references before publication. Preserve the original Markdown; explain upstream issue mappings separately. Review approvals and CI status do not transfer. Keep the source PR open until verification and an explicit decision to close it.

Run the helper with Python 3.11+ and an already authenticated GitHub CLI:

    python .github/promote-pr.py 123
    python .github/promote-pr.py 123 --apply

The default is a preview. Existing open upstream PRs matching the same head repository, branch and base are repaired by appending the original description, not replacing upstream notes. The helper verifies the resulting body. It does not copy comments, labels, approvals or CI checks; link to the source discussion and reapply appropriate metadata separately. Do not run concurrent promotions for the same branch.

Agents using the GitHub connector should follow the same sequence: read source, find matching upstream PR, create or append, read back, verify. Stop on ambiguity or failure.

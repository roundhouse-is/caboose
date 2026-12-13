# Docs rules

`docs/` is an OKF v0.2 bundle. Use the `okf-wiki` skill's rules.

- Every concept page has `type`, `title`, `description` and `status` (`draft`, `stable` or `deprecated`).
- Index files (`index.md`) carry no frontmatter; only the root may carry `okf_version`.
- A page added, renamed or retired updates its parent `index.md` and adds an entry page under `docs/logs/YYYY-MM/` in the same commit. `docs/log.md` stays a static index.
- Never run `okf index` on this bundle. Never hand-edit rendered output.
- Describe the project as it is now. No plans, session notes, task lists or file-by-file inventories; open work is tracked as issues.
- Prefer tables and diagrams to prose. No marketing filler.
- Do not commit hostnames, tailnet domains, device serials, home paths, tokens, emails or internal codenames.

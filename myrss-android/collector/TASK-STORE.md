# Portable collector task

Generic tooling lives in `/home/goverclock/opi-site/rss/collector/` and is covered by the existing 23:45 source backup. Do not put personal collection rules, author lists, article data, media, credentials or runtime state in the site GitHub repository.

The authoritative private store is `/home/goverclock/.local/share/grass-collector/`, accessible only to its Linux owner. Its local Git repository tracks `rules.md`, `config.json`, `START.md` and `README.md`. It has no Git remote. `state/` is excluded from Git. Rule-history bundles in `history/` permit private recovery without exporting `.git` configuration or credentials.

`task_store.py pull` retrieves rules and state over strict host-key-verified, non-interactive SSH. `begin` copies the fetched rules/config into a run directory and fixes the supplied 12-hour window and rule revision. Resume the same directory and timestamp. `ingest` preserves prepared batches, committed receipts, dedupe identities and thread archives from local outputs. `push` defaults to state-only, so completing a run cannot overwrite a rule edit made while it was executing.

Both sync directions compare content manifests, then transfer changed files in an archive (split into batches of at most 256 MiB for a large recovery). Unchanged files need no transfer. Media and batch payloads are immutable and content-addressed. The board rebuilds its index from the union of all stored artifacts; historical state from another computer is retained. Unknown upload outcomes stay unconfirmed, missing media are reported, and files are never marked uploaded just because the task-state backup succeeded.

Run sequence (supply the current host, verified known-hosts path, and optional verified local WLAN bind address):

1. `python task_store.py pull --root outputs/_collector-state --host goverclock@192.168.0.106 --known-hosts PATH`
2. `python task_store.py begin --root outputs/_collector-state --run-dir outputs/RUN --window-end ISO_WITH_OFFSET`
3. Read the run's copied `rules.md` and `config.json`, and the mirror's `state/index.json`; perform the authorized read-only collection and normal grass publication.
4. `python task_store.py ingest --root outputs/_collector-state --outputs outputs`
5. `python task_store.py push --root outputs/_collector-state --host goverclock@192.168.0.106 --known-hosts PATH`

The private mirror belongs in the user's Documents folder, outside a source repository. Keep a current private mirror during the existing nightly backup as well. A different Codex account still needs its own scheduled-task entry, SSH authorization and browser connection. Restore those explicitly using the private `START.md` and config; never copy private SSH keys or API passwords into this store.

The task remains a local desktop collection workflow. Storing its policy on the board does not move logged-in Brave access to the board. If the task rules cannot be fetched and verified, report the failure and retain local results instead of silently using conversational memory.

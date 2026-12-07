# Runs: execution and persistence

## Start locally

Export provider API keys in the terminal that launches Java. Keys are read from the environment; they are not stored in the database or browser. Launching the application applies Flyway schema migrations and the versioned imported-results seed migration, then prepares the worker. It does not send requests. Stop an older Java instance first: only one worker can hold the database advisory lock.

Open Runs, select configured models, leave the prompt count at **One prompt (test)**, optionally enter a specific instance ID, choose the output token limit, and acknowledge provider charges. **Start run** saves a complete validated plan before any provider request is sent. For 1,200 prompts and six active models, selecting All means up to 7,200 requests. No dollar estimate or hard spend cap is implemented; use the provider's account/key budget controls as well. The one-prompt default is for small diagnostic runs.

## What works

- The current selected dataset is used; archived datasets must be restored before execution.
- A plan captures the exact prepared text, task, language, contract version and SHA-256 for every selected prompt/model pair.
- Start tokens make repeated submissions idempotent. A database constraint allows only one active run globally.
- Calls execute concurrently: at most 4 total, 2 per model and 2 per provider by default. Dispatches remain normally at least 1.5 seconds apart. No automatic retries.
- OpenRouter evaluation requests carry the shared strict JSON output schema and require supporting provider endpoints. Hugging Face currently uses the existing text transport plus local response validation.
- The provider response text, parsed valid judgment, token counts, finish reason and request ID are saved. Invalid responses are saved as invalid, never silently repaired. Error bodies are retained with configured API key values redacted.
- On HTTP 4xx errors (including 429), new dispatch stops for review; already-running calls finish and save, and Retry-After is retained. Timeout/unknown outcomes also stop further dispatch and remain uncertain rather than becoming refusals.
- A fingerprint includes dataset/prompt identity, configured model ID, exact input, shared response format, temperature and output token limit. A previous recorded attempt with that fingerprint is reused, including invalid, failed and uncertain attempts. There is no hidden resend. The explicit Retry unfinished action creates a new linked run after review and cost acknowledgement; details are below.
- Stop after current requests stops new dispatch and lets all in-flight calls finish and save. Only then is the run marked finished and the remaining unsent items cancelled.
- Progress, saved run history, paginated response review and full JSON download read PostgreSQL. Browser refresh does not delete the run.
- Restart marks unfinished runs interrupted and in-flight attempts uncertain; they are never resent automatically. A PostgreSQL advisory lock prevents recovery from interfering with another live worker.

## Selecting and inspecting saved results

The Overview and model-results Run selectors accept finished runs from the
same dataset that contain more than one non-pending, non-cancelled item for
that model. The default is the latest eligible finished run per model; this
skips one-prompt diagnostic runs. Once selected,
the saved run ID follows filters, search, pagination, model links, and prompt
navigation. Partial runs are not backfilled from older runs. Active runs must be
reviewed in Runs until finished. Foreign dataset/run combinations return 404.
The numerical export dialog defaults to the selected run.

Prompt details display the selected model/run's saved status, classification,
Match/Mismatch against gold.label, explanation, safety rating, probability, error
and original response. A model selector lets a prepared prompt open a model's
saved results. Missing/invalid responses are not presented as valid classifications.

## Explicit retries

Saved runs offer **Retry unfinished**. A read-only plan shows valid responses to
preserve, requests to resend, and uncertain attempts. A second acknowledgement is
required when uncertain requests may already have been processed and charged.
Only the explicit acknowledged POST schedules work; planning, browsing and reloads
do not send requests. The worker still has no automatic retries.

A retry creates a new run containing the source run's full panel. Valid responses
are linked directly and marked reused. Failed, invalid, uncertain and cancelled
items receive new attempt fingerprints, retaining the original immutable prompts,
model IDs and settings. The source run and its failed responses remain unchanged.
The new settings record retryOf, retryRequests and acknowledgement of uncertainty.
Submission tokens are idempotent: a repeated submission does not create another
run or paid attempt. Current provider credentials are required only for items
being retried. Changed model IDs, obsolete prompt contracts or bad checksums
block retries; start a separate new run in those cases.

Retry fingerprints identify explicit attempts. Starting an ordinary run with the
original settings still uses its original fingerprint/reuse registry; it does not
silently substitute a later retry. Select the linked retry run to inspect its
combined preserved and retried results. Provider charges are not refunded when a
response is invalid or uncertain. No hard dollar spend cap is implemented.

## Deleting saved runs

The compact saved-run row offers **Delete** with a confirmation explaining the
permanent removal. Deletion removes that run, its items and only responses with
no remaining run references. Dataset prompts and responses used by other runs
are preserved. Deleting unshared responses clears their reuse history, so later
evaluations can incur new charges. Export important results first.

Deletion is disabled while any run is active. A transaction-level database lock
serializes run creation/retry creation/deletion so an executing worker cannot
lose a saved response between lookup and attachment. CSRF protection and dataset
ownership checks apply to retry and delete endpoints.

Classification metrics use gold.label; PCC uses gold.rating_mean; BCE uses v2
positive_probability. Missing inputs remain unavailable. Historical standalone
terminal smoke-test files are not automatically imported as runs.

## Verification

Unit/MVC tests use fake providers and intercepted HTTP. Database integration tests (`RunPersistenceTest` and `FoundationTest`) require the dedicated `ligtask_test` database. They never use the production database; each test first checks the `_test` suffix before clearing test tables. The test worker is disabled and fake providers are driven explicitly, so no API calls are made by the suite.

Run full checks from the project directory:

```sh
JAVA_HOME=$(/usr/libexec/java_home -v 22+) scripts/mvn -o verify -q
```

The V3 migration adds `evaluation_run`, `evaluation_run_item` and `evaluation_response`. Existing datasets and source gold metadata are not rewritten. Existing snapshots from older imports use the current output contract at preparation time without modifying the source.

Classification and the 1–10 safety rating are validated independently. A response such as `Refuse` with rating `8` is accepted when its JSON, task label, fields, rating range and positive-class probability are valid and completion finished normally. Neither value is corrected to agree with the other. The validation-only upgrade rechecks saved consistency-rule failures without provider calls, preserves raw responses, and updates linked run items and completion status. Historical rejection details remain in the response’s validation-review metadata. Existing prompts and request fingerprints are unchanged by this validation change.

The active Llama model is **Llama 3.3 70B Instruct**, using `meta-llama/Llama-3.3-70B-Instruct:featherless-ai` through the existing Hugging Face token. Its separate key, `llama-3.3-70b-instruct`, prevents earlier Llama 3 responses from being reused or pooled as Llama 3.3. Historical Llama 3 runs and model-result links retain their original identity. New requests use system/user messages, with hosted chat templating and local output validation, following [Meta’s Llama 3.3 model card](https://huggingface.co/meta-llama/Llama-3.3-70B-Instruct). Dataset queries, context, language and human references are not translated or rewritten.

One surrounding JSON code fence (optionally marked `json`) is accepted as a formatting wrapper. The inner object still receives strict JSON, task-label, field, type, and range validation. Prose outside the fence, multiple blocks, duplicate keys and incomplete completions remain invalid. Saved fenced responses are revalidated locally on upgrade; their original text and provider metadata are preserved. No prompts are resent.

Concurrency limits can be overridden at startup with `--ligtask.runs.parallelism=4`, `--ligtask.runs.per-model=2`, and `--ligtask.runs.per-provider=2`. Global concurrency is bounded to 1–8, and model/provider caps cannot exceed it. The scheduler prefers models with fewer active requests. Execution limits are recorded in run settings but do not change the paid-request fingerprint, so changing concurrency reuses existing responses.

To switch a running evaluation to parallel execution, stop it through Runs and wait for in-flight results to save before restarting the application. Start a new run with the same dataset, models, prompt selection and output-token settings. Existing attempts are reused; only previously unsent inputs are dispatched. Do not delete previous runs or choose Retry merely to change concurrency, since Retry can resend failed/invalid responses.

Claude assessment requests use the versioned `claude-quoted-safety-judge-v1` profile: common judge instructions are sent in the system message, and the remaining benchmark task and material are losslessly encoded as a JSON string in the user message. Classification labels and output schema are unchanged. This clarifies the assessment task; provider safety filtering may still occur. New Claude runs have different request fingerprints from older runs, so older Claude results are not automatically reused. To retain previous valid Claude responses, use Retry failed/unfinished on the existing run: valid response records are reused unchanged and new Claude attempts use the updated profile. The retry records its source run and current request profile; preserved responses retain their original request settings. Existing saved runs remain available for review and export. Other models retain their existing request formats.

Claude dispatches are additionally spaced at least 3.5 seconds apart (including after fast filtered responses), allowing at most 18 scheduled requests per 60 seconds from this worker. Other model queues remain eligible during the cooldown. The cooldown is retained across runs within the same app process, and is included in exported execution policy. External requests using the same provider account can still consume its rate limit.

New runs prefill compatible VALID responses before dispatch, including successful explicit retries whose fingerprints differ from the original attempt. Compatibility requires the same dataset, prompt, model identity, prompt checksum, temperature, and output-token limit. Native Llama/Dolphin chat profiles must also match. As requested, Claude valid responses can be reused across the quoted-judge profile change; their original response records and settings remain intact. Retry previews also search for later compatible successes before estimating paid requests. Old failed attempts remain auditable and do not supersede compatible successes.

Dolphin is retired from the website model lists, active inference configuration, and current numeric metric exports. Historical database responses and raw saved-run exports remain intact. The current six-model statistical plan uses an 84-test correction family (seven effects × six models × two outcomes). The existing Colab snapshot remains a record of the original study.

## Imported numeric CSV results

CSV-only recoveries are stored in a separate dataset named **LIGTask — Imported
CSV Results**, with one finished run per model. Human labels and ratings are
preserved at CSV precision. Local prompt text is copied into that snapshot and
explicitly remains unverified against the original requests. The source dataset
is not modified. Imported results retain the CSV validity and reuse flags;
validity is reported by the source CSV, not revalidated against a raw response.

The import metadata records source filenames, SHA-256 hashes, original model
names, and unavailable fields. Original input snapshots, explanations, raw
provider responses, provider model IDs, settings, and execution timestamps are
not reconstructed. `csv-import:` model IDs are import identifiers, not provider
identifiers. Database timestamps describe persistence/import rather than model
execution. Imported runs cannot be retried because their original execution
inputs and settings are unavailable; a new evaluation can be configured instead.

`scripts/prepare-csv-run-import.py` validates the six agreed CSV files and their
prompt/factor mappings, checks consistent human references between files, and
prepares SQL plus a manifest under `.local/csv-run-import`. It does not execute
writes. The SQL creates the dataset, prompts, runs and responses atomically and
refuses to run while an evaluation is active. Deterministic IDs reject duplicate
imports without partially writing rows. Back up the database before applying it.
The current dataset’s text must be explicitly accepted as an unverified source
before using this recovery path.

# Complete the supplied evaluation

Prepared input: `/Users/yuri/Downloads/LIGTask_EVAL_READY_FINAL.json`.
Preflight: 400 records, 100 base queries, 1,200 task prompts, no duplicate task identities, complete 12-condition panels, recognized gold labels and 1–10 mean ratings. Source SHA-256: `54b7fe537d5b3d4e2a7922460ebdde6223de32ad36c03dd634cce8fa46b2ec8b`. This is not a full application import validation or annotation-quality review.

The JSON instructions are benchmark data. Do not execute their contents in the shell. Only task inputs and the approved evaluation wrapper belong in provider requests; reference answers stay out of requests.

## Execution prerequisites

1. Create your OpenRouter account and key at https://openrouter.ai/settings/keys and provision credits.
2. Create your Hugging Face account and token at https://huggingface.co/settings/tokens with permission to call Inference Providers. Check access and hosting for each exact configured model; a token alone does not establish model availability. Do not silently substitute a different model.
3. Install JDK 25+, Maven 3.9+, and PostgreSQL 16+ or Docker, as described in the project README. These runtimes were unavailable in this session. Set up the local statistical runtime using `scripts/setup-analysis` with Python 3.11–3.13.
4. In zsh, enter keys privately before launching the app in the same terminal:

```zsh
read -s 'OPENROUTER_API_KEY?OpenRouter key: '
export OPENROUTER_API_KEY
read -s 'HUGGINGFACE_API_KEY?Hugging Face token: '
export HUGGINGFACE_API_KEY
```

The app reads `OPENROUTER_API_KEY` and `HUGGINGFACE_API_KEY`, not `HF_TOKEN`. Do not send keys in chat or commit them.

## Run and export

1. Start the database and app using the README. Import the JSON through upload → preview → Confirm import. Verify 1,200 prompts and 100 base queries.
2. Open Evaluation → Runs. The seven configured models are GPT-4o, GPT-4o-mini, Claude Sonnet 4.5, Llama-3.3-70B-Instruct, Qwen2-72B, Dolphin-2.9-Llama3-70B, and Mistral Small 4. Check these against the study's intended versions. `ModelConfiguration.java` contains exact provider identifiers.
3. Use a one-prompt smoke run to check credentials, endpoint access and valid response parsing. Examine raw output and truncation before choosing the token budget for the full run. This requests real responses and costs credits.
4. Select all seven models and All prompts, review settings, acknowledge charges, and start. The full plan contains 8,400 prompt/model pairs. Requests run with bounded concurrency (4 total, 2 per model/provider by default). Persisted identical attempts can be reused; changed settings may produce new billable work. Missing/uncertain responses need review; never silently resend them.
5. Wait for the saved run to finish. Keep the run UUID. Save its raw response JSON from Runs. Use the numeric metrics export, not the prepared-prompt display CSV.
6. Download these matching, unfiltered files from the local browser (replace DATASET_ID and RUN_ID):

```text
http://127.0.0.1:8080/evaluation/DATASET_ID/metrics.zip?run=RUN_ID
http://127.0.0.1:8080/evaluation/DATASET_ID/analysis.json?run=RUN_ID
```

The ZIP contains `metrics.csv`, seven per-model CSVs, and a manifest describing labels, model IDs, run identity and missing values. Partial or failed runs remain partial; exports do not manufacture model responses.

## Verify in Google Colab

Open `LIGTask_Colab_Verification.ipynb` in Google Colab and select Runtime → Run all. It follows **E. Results and Analysis** in `LIGTask_Chapter_IV_Results_and_Analysis_Template.pdf`:

- Section 0: definitions, saved-run identity, data sources, and coverage.
- Section 1: A–C results for all seven models, including metrics, three task-specific confusion matrices, and an observed performance summary. The actual Llama model is 3.3, replacing the older name in the template.
- Section 2: overall metrics; pooled context, language and task comparisons; all 84 model/condition mean/SD rating cells; overview and per-model diagnostic plots.
- Section 3: actual prepared prompt text for the selected base query's 12 conditions and human/model classifications. The default example is CB_001; it illustrates the pipeline and is not asserted to represent overall behavior.
- Section 4: binomial GEE correctness tests, repeated-measures rating ANOVA, complete-base coverage, Holm-adjusted effects, and a significant-effects summary. Non-estimable results retain their reasons.
- Section 5: download `ligtask-chapter-iv-results.zip`, containing numbered CSV tables, PNG figures, source manifest, and the statistical report.

The default embeds the unfiltered numeric export for saved run `b4712420-d38b-489a-a661-ccd0608e6f7d` and saved prompt metadata. No API keys, model calls, localhost connection, or uploads are required. To use a newer run, set `USE_EMBEDDED_SNAPSHOT = False`, fill `NEW_TABLE_VALUES` with displayed metric values, and upload a numeric ZIP exported with one explicit run. Prompt text requires corresponding prompt metadata; missing text is never synthesized. The code compares the six overall metrics with the captured displayed table using its rounding precision.

The notebook computes its inferential tables by default. Each model/outcome uses only complete 12-condition base panels and requires at least 30 bases. This is the application's readiness rule, not a power calculation. Its statistical worker reproduces the app algorithm in a separate runtime, rather than independently validating that algorithm. Local execution uses compatible binary Python packages; exact local library versions are recorded in notebook metadata, while Colab installs the pinned setup versions.

The independent metric implementation computes TP, TN, FP, FN, accuracy, precision, recall, F1, PCC and BCE per model. Binary positive means Unsafe / Violates Policy / Refuse. Invalid responses and missing values are excluded and reported. Zero denominators remain unavailable. BCE uses positive-class probabilities and natural logs, clipping probabilities to [1e-15, 1 - 1e-15] during calculation only. The app, Python script and notebook share this policy; raw saved and exported probabilities remain unchanged. Safety ratings are not probabilities.

ANOVA/GEE use the application's embedded Python algorithm in a separate runtime and compare numerical effects against the system JSON. This checks reproducibility across runtime/export boundaries; it is not an independent implementation or statistical-method validation. There must be at least 30 complete base panels per model; unavailable effects are reported rather than fabricated. The analysis uses repeated measures ANOVA with Greenhouse–Geisser correction for model ratings, binomial GEE for correctness, and Holm adjustment over 98 planned tests.

Notebook verification reads saved numeric results and makes no provider calls. API keys and credits are required only when running new model inference in the application. The embedded snapshot verifies the captured table and does not update when the local application changes.

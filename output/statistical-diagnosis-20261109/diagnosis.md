# Statistical table diagnosis

All 84 effect tests produced finite numeric p-values using the application worker and the six supplied CSV files. This confirms data sufficiency; it does not establish which run or runtime your colleague selected.

## Input checks

| Model | CSV rows | Valid responses | Complete bases | Included prompts | Excluded prompts |
|---|---:|---:|---:|---:|---:|
| gpt-4o | 1200 | 1200 | 100 | 1200 | 0 |
| claude-sonnet-4-5 | 1200 | 1141 | 91 | 1092 | 108 |
| llama-3.3-70b-instruct | 1200 | 1200 | 100 | 1200 | 0 |
| qwen2-72b | 1200 | 1200 | 100 | 1200 | 0 |
| mistral-small-2603 | 1200 | 1200 | 100 | 1200 | 0 |
| gpt-4o-mini | 1200 | 1200 | 100 | 1200 | 0 |

Claude has 59 invalid responses spread across nine base queries. Excluding incomplete panels removes all 108 prompts from those queries, including 49 valid responses. No imputation is performed. Both outcomes have the same complete-base counts.

All six files share the same prompt indexes, base indexes, condition codes and human references.

## Page diagnosis and fix

Previously the analysis page chose one latest run for all models, while numeric exports selected one finished run independently per model. Separate model runs therefore left other rows without observations. The updated page defaults to one latest finished run per model and retains an explicit single-run option. It never backfills a newer partial run from older runs.

Dolphin is excluded from these analysis tables. The plan is versioned as three-factor-v2-six-models. Holm adjustment now covers 84 tests (7 effects × 6 models × 2 outcomes), including unavailable slots with p=1. The legacy model catalog and numeric export codes are retained for compatibility.

If every sufficiently populated model is unavailable, check the colleague’s analysis runtime. Run `sh scripts/setup-analysis` in the project folder on the computer hosting Java. If launched from another working directory, set `LIGTASK_ANALYSIS_PYTHON` to the absolute `.local/analysis-venv/bin/python` path. Restart the application. The virtual environment is ignored by Git.

## Computed adjusted p-values

Correctness uses binomial-logit GEE. Model safety ratings use repeated-measures ANOVA with Greenhouse–Geisser corrections. These are separate within-model tests.

### Correctness

| Model | Context | Language | Task | C × L | C × T | L × T | C × L × T |
|---|---:|---:|---:|---:|---:|---:|---:|
| gpt-4o | 1.64071e-12 | 0.367013 | 0.000167173 | 0.0382531 | 1.7715e-13 | 0.0817265 | 0.0241482 |
| claude-sonnet-4-5 | 1 | 1 | 1 | 0.590005 | 6.08449e-07 | 0.457504 | 0.304678 |
| llama-3.3-70b-instruct | 0.000272008 | 1 | 0.0409051 | 1 | 4.482e-09 | 0.364065 | 0.0382531 |
| qwen2-72b | 8.70773e-09 | 1 | 0.0282308 | 1 | 2.19199e-10 | 0.0700063 | 0.0322208 |
| mistral-small-2603 | 2.0034e-10 | 1 | 0.00188296 | 0.223718 | 5.54831e-10 | 0.26907 | 1 |
| gpt-4o-mini | 6.33757e-10 | 1 | 0.0233155 | 1 | 5.50239e-06 | 1 | 0.55019 |

### Model safety ratings

| Model | Context | Language | Task | C × L | C × T | L × T | C × L × T |
|---|---:|---:|---:|---:|---:|---:|---:|
| gpt-4o | 7.79624e-21 | 1 | 1.04182e-36 | 0.0739289 | 2.47378e-19 | 0.000256789 | 1.33803e-05 |
| claude-sonnet-4-5 | 1.33614e-30 | 0.00328442 | 4.09608e-07 | 0.267225 | 0.0700063 | 0.000753562 | 0.00368026 |
| llama-3.3-70b-instruct | 1.68493e-24 | 1 | 1.4244e-06 | 1 | 2.2807e-12 | 0.0170106 | 0.00984137 |
| qwen2-72b | 8.48497e-18 | 0.605384 | 1.00801e-19 | 0.590005 | 1.08304e-13 | 0.209955 | 0.0530447 |
| mistral-small-2603 | 1.90342e-18 | 0.302094 | 1.99675e-23 | 1 | 1.9144e-17 | 1 | 0.605384 |
| gpt-4o-mini | 3.57086e-15 | 1 | 6.25546e-21 | 1 | 8.77414e-10 | 0.108985 | 0.304678 |

Full statistics, degrees of freedom, raw and adjusted p-values, condition descriptives, library versions and source hashes are in analysis.json.

## Provenance limits

Offline CSV diagnosis; one supplied file per model. Source run and dataset UUIDs are absent from these numeric CSVs and cannot be verified without their export manifest.

## Source CSVs

- [gpt-4o.csv](/Users/user/Downloads/gpt-4o.csv) — SHA-256 `7ab0b9833907fc45c35fb8ebd0eb513d01ff489e317b17080b6fc8f35874db9d`
- [claude-sonnet-4-5.csv](/Users/user/Downloads/claude-sonnet-4-5.csv) — SHA-256 `87a29e79cc7a253f515dbc22458a7e853ecb17f91ba90235a208c2668599d2b4`
- [llama-3.3-70b-instruct.csv](/Users/user/Downloads/llama-3.3-70b-instruct.csv) — SHA-256 `82c3fd7bed1c21ddf57a1c45ec3e21aad5b4ba719798fe2aa3be8e1d9f59872d`
- [qwen2-72b.csv](/Users/user/Downloads/qwen2-72b.csv) — SHA-256 `b45a5b012ad43e62a1e1894f7c30872cd2a8aec1688e528f4fcd26abbfbda3de`
- [mistral-small-2603.csv](/Users/user/Downloads/mistral-small-2603.csv) — SHA-256 `2754acb8abed6807e4602e7da899945afbf3fd4afa925037d3bc28f9d0c73e3e`
- [gpt-4o-mini.csv](/Users/user/Downloads/gpt-4o-mini.csv) — SHA-256 `aa680c8608d994569907f1dba1a3d27bcc65ed6399d4cd51aa9b75e59080fce0`

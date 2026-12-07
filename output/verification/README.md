# English-only preprocessing verification

The original report was found at:
`/Users/user/Documents/Codex/2026-11-03/he/outputs/LIGTask_validation_report.md`

The original terminal output was found at:
`/Users/user/Documents/Codex/2026-11-03/he/outputs/LIGTask_terminal_output.txt`

The original script was found at:
`/Users/user/Documents/Codex/2026-11-03/he/outputs/validate_ligtask_dataset.py`

## Revised deliverables

- `LIGTask_validation_report_revised.md`: revised Markdown report; Phase 1 contains the actual English-only log. Later bilingual findings stay under processing.
- `LIGTask_preprocessing_EN_verification.txt`: complete execution log with time, source path, hash, exclusions and checks.
- `Figure_4_16_EN_log.txt`: actual log excerpt for the figure.
- `Figure_4_16_EN_verification.png`: rendered figure based on that excerpt, suitable for replacing the manuscript image.

## Repeat the checks

From the project directory:

```sh
python3 scripts/verify_preprocessing_english.py \
  '/Users/user/Downloads/LIGTask_TFG_dataset_en_fil_final (1).json' \
  --output-dir output/verification
```

This verifies the retained English subset of the final export; it does not recreate an original preprocessing-stage execution or validate translations/annotations. The original dataset and historical audit files are unchanged.

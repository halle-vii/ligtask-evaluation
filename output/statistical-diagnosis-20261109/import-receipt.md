# CSV run import receipt

Dataset: LIGTask — Imported CSV Results
Dataset ID: e160883e-fd80-5d81-949e-40b4f59a4f2a

All 7,200 rows were verified against the supplied CSVs through the database and a round-trip application metric export. The original dataset and its one saved run were verified unchanged. The updated application returned numeric results for all 84 effect tests.

| Source file | Run ID | Valid | Invalid |
|---|---|---:|---:|
| gpt-4o.csv | 24d3b624-66ef-5236-9b3a-79b0ed747525 | 1200 | 0 |
| claude-sonnet-4-5.csv | 7909c725-63ed-572f-82fe-ac897abfb35d | 1141 | 59 |
| llama-3.3-70b-instruct.csv | 3712f61b-33e9-5c2e-8011-83397fa5d7e7 | 1200 | 0 |
| qwen2-72b.csv | f73ef0ba-6727-516f-bf6a-99c7f5b284cb | 1200 | 0 |
| mistral-small-2603.csv | e1995df5-c22e-5489-b03c-4eaa330d464d | 1200 | 0 |
| gpt-4o-mini.csv | f8d1c199-f082-5258-875a-caee8f57228f | 1200 | 0 |

Original input snapshots, raw provider responses, explanations, settings, provider identifiers, and execution timestamps are unavailable. Prompt text is copied from the local dataset and unverified against the original runs. Human references retain the CSV precision. Database timestamps record import.

Backup: `.local/backups/before-csv-run-import-20261109.dump`

The updated build labels imported runs and rejects retry requests. Restart the main application to load that build.

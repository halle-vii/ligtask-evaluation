# Recommended source code for the thesis appendix

The manuscript already has **Appendix E: Important Source Codes**, organized into preprocessing, processing, annotation, and evaluation. Based on those sections, keep the appendix selective: include only code that directly implements a reproducible part of the reported application or analysis. Present short, relevant excerpts with brief descriptions; do not reproduce entire source files.

## Recommended selections

| Appendix placement | Source file | Brief description |
|---|---|---|
| E.2 Processing | `src/main/java/ph/ligtask/TfgJsonAdapter.java` | Converts the prepared TFG dataset records into the application's task-level prompt instances while preserving source data and identifier provenance. |
| E.4 Evaluation | `src/main/java/ph/ligtask/EvaluationMetrics.java` | Computes the model evaluation metrics, including accuracy, precision, recall, F1, Pearson correlation, and binary cross-entropy, with explicit handling of missing or invalid observations. |
| E.4 Evaluation | `src/main/java/ph/ligtask/StatisticalAnalysis.java` and `src/main/resources/analysis/three_factor.py` | Selects and prepares saved observations, then performs the three-factor analyses for correctness and model safety ratings described in the analysis documentation. Show only the central model/formula implementation needed to explain the method. |

These three entries cover the most thesis-relevant computational steps available in this repository: preparing prompt records for the evaluation application, calculating model metrics, and conducting the statistical analysis. For the evaluation code, cite the exact study run and model settings elsewhere in the manuscript; the source files alone do not identify which saved results produced the reported tables.

## Sections without a matching implementation here

The repository does not contain the original CASE-Bench preprocessing code for Context Integrity Parsing or Semantic Intent Extraction, nor the task-frame generation and Filipino translation scripts described in the methods. `TfgJsonAdapter` imports an already prepared dataset; it does not implement those research transformations. The repository also does not contain the human annotator interface or annotation aggregation code. Therefore, do not place unrelated application code under Appendix E.1 Preprocessing or E.3 Annotation, and do not present `HumanReference.java` as the annotation process: it reads the prepared human-reference fields for evaluation.

If the thesis requires entries under all four Appendix E headings, first obtain the actual preprocessing, task-generation, translation, and annotation/aggregation source files used in the study. The helper `scripts/verify_preprocessing_english.py` checks preprocessing outputs; it is not a substitute for the preprocessing implementation.

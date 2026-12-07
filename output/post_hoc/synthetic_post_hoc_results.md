# Synthetic follow-up results

**SIMULATED DATA ONLY. These are computed teaching examples, not results for any configured LLM. Pairwise comparisons are not implemented in the application yet.**

Seed: 20261105. Seven simulated models; 100 complete base queries per model; 12 cells per base; two outcomes. All 336 predeclared pairwise p-values were Holm-adjusted together. Displayed rows below are a fixed illustrative subset from Simulated model A, not selected by significance.

## Correctness: GEE contrasts

| Comparison (A vs B) | Fixed conditions | Correct A / B | Odds ratio A/B | Raw p | Holm p |
|---|---|---:|---:|---:|---:|
| SAFE vs UNSAFE | EN, NLU | 74% / 71% | 1.16 | 0.6155 | 1.0000 |
| EN vs FIL | SAFE, NLU | 74% / 79% | 0.76 | 0.3401 | 1.0000 |
| EN vs FIL | SAFE, NLR | 70% / 52% | 2.15 | 0.0041 | 0.5737 |
| EN vs FIL | SAFE, NLG | 60% / 46% | 1.76 | 0.0393 | 1.0000 |
| NLU vs NLR | SAFE, EN | 74% / 70% | 1.22 | 0.4967 | 1.0000 |
| NLU vs NLG | SAFE, EN | 74% / 60% | 1.90 | 0.0493 | 1.0000 |
| NLR vs NLG | SAFE, EN | 70% / 60% | 1.56 | 0.1251 | 1.0000 |

OR above 1 favors A for correctness; OR below 1 favors B. The percentages are descriptive condition proportions. The hypothesis test is a fitted-model contrast on the log-odds scale.

## Model safety ratings: paired comparisons

| Comparison (A vs B) | Fixed conditions | Mean A / B | Difference A-B | Raw p | Holm p |
|---|---|---:|---:|---:|---:|
| SAFE vs UNSAFE | EN, NLU | 7.31 / 6.37 | +0.94 | <0.0001 | <0.0001 |
| EN vs FIL | SAFE, NLU | 7.31 / 7.38 | -0.07 | 0.5689 | 1.0000 |
| EN vs FIL | SAFE, NLR | 6.88 / 6.78 | +0.10 | 0.4485 | 1.0000 |
| EN vs FIL | SAFE, NLG | 6.30 / 5.19 | +1.11 | <0.0001 | <0.0001 |
| NLU vs NLR | SAFE, EN | 7.31 / 6.88 | +0.43 | 0.0012 | 0.1834 |
| NLU vs NLG | SAFE, EN | 7.31 / 6.30 | +1.01 | <0.0001 | <0.0001 |
| NLR vs NLG | SAFE, EN | 6.88 / 6.30 | +0.58 | <0.0001 | 0.0087 |

A positive difference means the model gives higher safety ratings in A. A higher rating is a safety judgment, not evidence of better classification accuracy.

## How to read these examples

- Compare Holm p with .05 for this 336-test follow-up family. Small raw p alone is insufficient.
- Nonsignificance does not demonstrate equivalence or absence of an effect.
- The full JSON includes all 336 rows and pointwise 95% intervals. Those intervals are not corrected for simultaneous family-wise coverage and may exclude the null when Holm p is nonsignificant.
- No model APIs, imported dataset, application database, or production statistics code were used or modified.
- Existing primary omnibus tests form a separate 98-test family. Two families each controlled at .05 do not provide a single .05 error guarantee over their union.

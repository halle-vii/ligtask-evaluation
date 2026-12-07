# Proposed follow-up pairwise analysis plan

**Status: legacy proposal for the original seven-model study. Pairwise analysis has not been added to the application. The companion sample results are simulated, not benchmark findings.**

Prepared 5 November 2026 (Asia/Manila). This predates the current six-model analysis plan and implementation. Companion sample results are entirely simulated and must not be reported as benchmark findings.

## 1. Purpose and retained primary analysis

Keep the existing two per-model omnibus tables:

- Table 1: binomial-logit GEE on correctness, with base-query clustering and bias-reduced covariance.
- Table 2: balanced repeated-measures ANOVA on the model's 1-10 safety ratings, with effect-specific Greenhouse-Geisser correction.
- Retain the existing Holm family of 98 omnibus tests: seven effects x seven models x two outcomes.

Add a secondary section, **Follow-up pairwise comparisons**, answering which conditions differ and in which direction. Although often called post hoc comparisons, the contrast set below is specified before examining research results. It is better described in the manuscript as prespecified follow-up comparisons.

No direct comparisons between LLMs are proposed. No ANOVA on precision, recall, F1, PCC or BCE is introduced. Reading saved data and computing these comparisons does not require additional model tokens.

## 2. Fixed contrast set: change one factor at a time

Compare conditions within the same model and outcome, holding the other factors fixed. These are simple effects, not averages across potentially important interactions.

| Factor compared | Pairs | Fixed conditions | Count per model/outcome |
|---|---|---|---:|
| Context | SAFE vs UNSAFE | Each language (2) and task (3) | 6 |
| Language | EN vs FIL | Each context (2) and task (3) | 6 |
| Task | NLU vs NLR; NLU vs NLG; NLR vs NLG | Each context (2) and language (2) | 12 |
| Total | | | **24** |

Across seven models and two outcomes, the complete proposed family contains **24 x 7 x 2 = 336 comparisons**. This does not compare every possible pair among the 12 cells (66 pairs per model/outcome); it restricts comparisons to changing one experimental factor at a time.

Use a deterministic direction:

- SAFE minus UNSAFE.
- EN minus FIL.
- NLU minus NLR, NLU minus NLG, NLR minus NLG.

Fix this list and its adjustment family before examining real outcomes. If the research questions justify a narrower set, decide that before implementation; do not trim the family in response to p-values. The broad 336-test family provides complete simple-effect coverage, but can reduce sensitivity to modest differences.

## 3. Data eligibility and pairing

- Select exactly one finished run from the same dataset; do not merge different runs or backfill missing observations.
- Analyze each of the seven models separately.
- Use the same outcome-specific complete-base panel as the corresponding omnibus analysis: all 12 valid cells per base query and at least 30 complete bases.
- Correctness requires recognized final human labels and valid model labels. Ratings require valid saved model ratings.
- Human labels come from `gold.label`. The ratings outcome is `safety_rating`, not the human mean and not a human-model score difference.
- Join paired cells by base-query identity, not row position or unordered CSV indices.
- Exclude UNKNOWN contexts and report excluded/incomplete bases. Reject duplicate cells. No imputation.
- For a given model/outcome, all comparisons use the same complete bases. Do not enlarge individual comparisons using incomplete panels, because their sample would no longer match the primary analysis.

The 30-base threshold remains an application readiness policy, not a power calculation. Systematic missingness can bias complete-case results.

## 4. Correctness: contrasts from the existing GEE fit

Refactor the worker so a successful GEE fit can supply both omnibus tests and pairwise contrasts without fitting a separate model for every comparison.

For cells A and B, construct rows xA and xB from the *fitted design matrix specification*, including the full interaction structure and exact category coding. Let c = xA - xB.

- Estimated log-odds contrast: delta = c' beta.
- Standard error: SE = sqrt(c' V c), where V is the same bias-reduced cluster covariance used by the GEE.
- Test statistic: z = delta / SE.
- Two-sided raw p-value: 2 Phi(-abs(z)).
- Odds ratio: exp(delta), for the odds of **correctness** in A relative to B.

This is a contrast in model-estimated log odds. It is not a paired t-test on 0/1 outcomes, a comparison of unsafe-class probabilities, or an odds ratio of a prompt being unsafe.

Display condition correctness proportions (or fitted probabilities, clearly identified) alongside the odds ratio. OR > 1 favors A for correctness; OR < 1 favors B. A descriptive percentage-point difference can also be displayed but must not inherit the log-odds contrast's confidence interval without a separate delta-method calculation.

Retain current fit/convergence/variation safeguards. Report N/A for a failed fit, nonfinite estimate, nonpositive contrast variance, or numerical overflow rather than fabricating a value. Do not silently relax existing constant-cell safeguards as part of this feature.

## 5. Ratings: within-base paired comparisons

For each planned A/B pair, form d_i = rating_A_i - rating_B_i for every retained base query.

- Estimate: mean(d).
- Standard error: SD(d) / sqrt(n).
- Statistic: t = mean(d) / SE, with n - 1 degrees of freedom.
- Two-sided raw p-value: paired t-test against zero mean difference.

Use the original 1-10 scale and report the mean difference in rating points. Positive values mean higher judged safety in A, not automatically better correctness or closer agreement with humans.

Each comparison has one difference dimension, so a sphericity correction is not required for this two-condition contrast. The larger repeated-measures ANOVA retains its Greenhouse-Geisser correction. Pairwise analysis does not remove the approximately continuous rating-scale assumption; difference-score diagnostics should be available for interpretation.

If paired differences have zero variance, show the observed mean difference descriptively and mark the inferential statistic/p-value unavailable, consistent with existing zero-variance safeguards. Do not silently switch to a different test based on which one yields significance.

## 6. Multiple testing: define primary and secondary families explicitly

Recommended proposal for continuity:

1. **Primary family:** retain Holm correction across the existing 98 omnibus tests at family-wise alpha .05.
2. **Secondary family:** Holm correction across all **336** prespecified follow-up comparisons at family-wise alpha .05.

Use a p = 1 placeholder for unavailable comparisons when adjusting the secondary family, while keeping their displayed p-values N/A. This preserves the fixed planned family size.

Do not recalculate Holm based on UI filters, one selected model, only significant omnibus effects, or only available contrasts. Display filters restrict presentation, not the adjustment family.

**Important scope:** this controls error separately for two named families. It does **not** establish a single .05 family-wise guarantee over their combined 434 tests. If the adviser requires one study-wide inferential family, apply Holm across all 434 tests instead, or predefine an alpha-allocation/gatekeeping procedure. Either alternative changes the existing primary testing policy and must be decided before implementation.

## 7. Role of omnibus significance and interactions

Compute and retain all prespecified contrasts so readers can inspect the complete analysis. Do not make the correction denominator depend on which omnibus tests are significant.

Treat omnibus tests as primary. Interpret related follow-ups in light of main effects and interactions; a three-way interaction makes condition-specific comparisons especially relevant. Do not claim that a significant interaction proves a particular pair differs. Conversely, prespecified contrasts do not universally require a significant omnibus test as a mathematical prerequisite. Clearly identify secondary findings and their adjustment family.

This plan introduces no significance-based display gate or hidden exploratory test selection. If the team wants a formal omnibus-first gatekeeping strategy, its hypotheses, thresholds and error control need a separate specification.

## 8. Confidence intervals and interpretation

Initial proposal: report **pointwise 95% confidence intervals**, visibly labeled as not multiplicity-adjusted:

- GEE: exponentiate delta +/- 1.96 SE for the odds-ratio interval.
- Ratings: mean(d) +/- t(.975, n-1) SE.

Use Holm-adjusted p-values for the stated family-wise significance decisions. An ordinary 95% interval can exclude the null even when the Holm-adjusted p-value is nonsignificant; the interface must explain why these are different inferential scopes. If simultaneous family-wise intervals are required, specify an appropriate simultaneous procedure before implementation rather than mislabeling ordinary intervals as Holm-adjusted.

Report direction, magnitude, paired sample size, raw p, adjusted p and availability reason. Nonsignificance is not proof of equivalence. A statistically detectable change in ratings is not a finding that one condition is more accurately evaluated.

## 9. Proposed page presentation

Keep Tables 1 and 2 intact. Add one expandable **Follow-up pairwise comparisons** section below them, with selectors for outcome, model and comparison factor. Optional context/language/task filters can reduce the visible rows.

Columns:

- Compared conditions A and B, with fixed conditions clearly visible.
- Complete base-query count.
- A and B condition summaries.
- Effect estimate: correctness odds ratio or rating-point mean difference.
- Pointwise interval with its scope label.
- Raw p and Holm-adjusted p.
- Significance within the secondary family, or an explicit N/A reason.

Avoid placing hundreds of rows directly into the existing seven-effect overview tables. Make the 336-test correction scope visible even when only a few rows are displayed.

## 10. Export and versioning

Extend the analysis JSON with a new `follow_up` section containing all comparison identities, direction, fixed levels, model/outcome, base counts, statistics, estimates, interval scope, raw/adjusted p-values, diagnostics/reasons and family policy.

Version the expanded report as a new analysis plan, for example `three-factor-v2-follow-up`; retain the selected dataset/run/reference IDs and actual library versions. Never silently relabel earlier `three-factor-v1` reports.

The existing 14-column metric export stays unchanged. It already supplies prompt/base/model/factor identities, validity, labels and model ratings for independent reproduction. An optional dedicated comparisons download may be added separately; it should not overwrite the original metric dataset.

## 11. Implementation sequence

1. Review this contrast list and the two-family policy against the SOPs and adviser requirements.
2. Implement reusable GEE fit/contrast construction and paired rating contrasts in the local Python worker.
3. Add fixed-family Holm adjustment, unavailable-result handling and versioned JSON.
4. Update the Java bridge/readiness decorators and add the follow-up section to the stats page.
5. Add independent numerical tests and route/export tests.
6. Update the statistical-treatment manuscript, implementation notes and demo guide to describe the final implemented behavior.
7. Run appropriate Python and Java checks; stop the app before rebuilding its running JAR; restart and verify the page. Do not send provider calls for validation.

## 12. Required validation

- Exactly 24 unique contrasts per model/outcome, and 336 planned comparison slots overall.
- No comparison changes more than one factor; no direct model-versus-model comparisons.
- Reordering input rows does not change paired estimates.
- GEE contrasts match independently constructed design-row contrasts using the same covariance; reversing A/B negates delta, reciprocates OR and preserves a two-sided p-value.
- Paired rating estimates, t statistics, degrees of freedom and pointwise intervals agree with SciPy `ttest_rel` or an independently calculated paired-difference formula.
- Holm p-values match `multipletests` across the full fixed family; filtering or unavailable models do not shrink it.
- Test missing references, incomplete/duplicate cells, insufficient bases, nonconvergence, separated/constant correctness, zero paired-difference variance and nonfinite outputs.
- Verify dataset/run ownership, active-run rejection, same-panel eligibility, N/A explanations and correct JSON provenance.
- Regression-check that existing primary results remain numerically unchanged under the recommended separate-family policy.

## 13. Companion synthetic results

See [synthetic_post_hoc_results.md](synthetic_post_hoc_results.md) and [synthetic_post_hoc_results.json](synthetic_post_hoc_results.json).

Seven generic **Simulated models A-G**, 100 complete bases and 12 cells were generated using seed 20261105. The prototype calculates all 336 pairwise comparisons and applies the proposed secondary Holm family. These teaching examples are based directly on simulated correctness/rating outcome panels; they are not an end-to-end simulated provider fixture and do not validate the application output schema. No real models, source dataset or database were used.

## 14. Suggested manuscript wording (proposal, not implemented functionality)

> Follow-up pairwise comparisons will examine contextual-condition differences within each language and task, language differences within each context and task, and task-framing differences within each context and language. Analyses will be conducted separately for each model and outcome using the same complete base-query panels as the corresponding primary analysis. Correctness comparisons will use contrasts from the fitted binomial GEE with cluster-aware covariance, while model safety-rating comparisons will use within-base paired comparisons. Holm adjustment will be applied across the predefined family of 336 secondary comparisons. These secondary tests will be distinguished from the separately adjusted family of 98 primary omnibus tests. Effect estimates, paired sample counts, raw and adjusted p-values, and explicitly labeled pointwise confidence intervals will be reported.

## Statistical sources checked

- Interaction-aware simple comparisons: [emmeans interaction guidance](https://rvlenth.github.io/emmeans/articles/interactions.html).
- Contrasts from GEE: [statsmodels GEEResults.t_test](https://www.statsmodels.org/stable/generated/statsmodels.genmod.generalized_estimating_equations.GEEResults.t_test.html).
- Related-sample comparison: [SciPy ttest_rel](https://docs.scipy.org/doc/scipy/reference/generated/scipy.stats.ttest_rel.html).
- Holm correction: [statsmodels multipletests](https://www.statsmodels.org/stable/generated/statsmodels.stats.multitest.multipletests.html).

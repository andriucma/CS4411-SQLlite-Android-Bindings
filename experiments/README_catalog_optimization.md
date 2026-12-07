# Experiment 8 — Application optimization and validation

This supplement adds files to the existing `experiments/` folder; it does not replace or edit any Experiment 1–7 data, figures, tables, scripts or documents. Merge its files into the completed Work package. Keep the original Java code and evidence in the repository. The production patch and experiment are already on the catalog-index-optimization branch; this supplement does not apply that patch again.

## Data and method

The three `results/catalog_optimization_*` files are byte-for-byte copies of the supplied Android exports. The benchmark `com.cs4411.medialist.CatalogOptimizationTest#benchmarkBeforeAfter` copies the original bundled catalog twice, adds two production indexes to the AFTER copy, and uses the original reference SQL vs. the production search query builder. The actual bundled asset remains unchanged. The benchmark checks ordered result equality before and during timing. Seven search workloads materialize five selected movie attributes as Movie objects; TOP_80 returns only ordered IDs. Three warmups per workload/configuration follow an initial equivalence check. Ten timed repetitions alternate the before/after order between trials. One pair of database copies is used for all timings. This is not ten independent builds or a complete UI benchmark.

The test environment was Pixel_7_API_36 (Android 16 emulator), SQLite 3.44.3, 9,825 movies. Plans use EXPLAIN QUERY PLAN. Storage sizes are main catalog file lengths after index creation (not full app storage, accounts or posters).

## Reproduce analysis

From the `experiments/` directory, run:

```
python analysis/analyze_catalog_optimization.py
```

Python 3.9+ standard library only. The script validates timing and plan coverage, expected result counts and plan transitions, computes means and sample standard deviations, ratio of mean times, percentage latency reduction and storage overhead. It writes two CSV summaries, three LaTeX tables and a validation log. The functional-test counts are based on the user's reported instrumentation run, not calculated from timing data.

To compile the tables preview with LaTeX installed:

```
pdflatex catalog_preview.tex
pdflatex catalog_preview.tex
```

The preview uses template-style typography/margins; numbering 9–11 is illustrative. In the final report, include individual table files in the relevant subsection (requires booktabs); LaTeX assigns actual numbers.

## Reproduce Android benchmark

From the repository root, with the production optimization merged or checked out and an Android emulator running, execute `powershell -ExecutionPolicy Bypass -File .\experiments\rerun_catalog_optimization.ps1`. It writes fresh exports to a unique timestamped directory under evidence/catalog-optimization/reruns, leaving original measurements untouched. The script has not been tested on Windows. To analyze a new run, copy it to a separate working copy of this supplement first.

The functional suite reported 14 passing tests, zero failures/skips: original 10 backend tests; fresh installation, v1→v3 and v2→v3 migration; one search equivalence test encompassing 19 scenarios. The test output is summarized in `catalog_functional_test_evidence.txt`; this is not a raw JUnit report. Preserve the actual local XML/HTML reports separately. Manual UI regression testing has not been confirmed.

## Report and figure integration

Use `catalog_findings.md` as the technical basis for the new subsection and `report/catalog_tables.tex` (or individual inputs) for tables. The figures are intentionally delegated to Work; see the accompanying Work brief. Do not replace the previously approved figures or change the original results. The combined project will contain eight studies, 943 measurement rows (not independent trials), and 205 recorded query plans.

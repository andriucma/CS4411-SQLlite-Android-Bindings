# CS4411 — SQLite system experiments

This directory contains eight Android SQLite experiments comprising 943 measurement rows, 205 recorded query plans, statistical analysis scripts, and report figures. Raw CSVs were transcribed from the PowerShell output supplied by Maxime; row order and logged numeric precision are preserved. Compare with the original `evidence/experiments/*.csv` in the working repository before committing. This is a companion analysis package, not an application source archive.

## Layout

- `results/`: raw experimental CSV files and metadata logs; do not edit the observations.
- `analysis/analyze_results.py`: validates the expected configurations, checks consistency and regenerates the figures and their LaTeX environments.
- `analysis/tables/`: six generated CSV summary/comparison tables.
- `analysis/validation_output.txt`: captured successful analysis output.
- `figures/`: nine standalone charts as vector PDFs and 450 dpi PNGs.
- `figures/report/`: seven report figures as vector PDFs and 450 dpi PNGs.
- `report/`: the four original booktabs tables and inclusion file, plus updated figure environments with captions and labels.
- `preview.tex` and `preview.pdf`: standalone LaTeX preview and compiled PDF.
- `analysis/publication.py`: figure and LaTeX figure-environment generation.
- `analysis/table_output.py`: original LaTeX statistical table generation.
- `findings.md`: concise methodology, numerical findings and limitations for the report.

## Reproduce the analysis

From the extracted `experiments` directory, with Python 3 installed:

```powershell
python -m pip install -r requirements.txt
python analysis/analyze_results.py
```

The script uses paths relative to its own location. No internet or Android device is needed after dependencies are installed. It checks all 81 unique trial/configuration combinations, storage arithmetic, recorded consistency outcomes and journal timing arithmetic (allowing for rounding). The default run regenerates the graphics and their LaTeX environments. To regenerate the original CSV and LaTeX statistical tables as well, run `python analysis/analyze_results.py --write-tables`.

Timing plots show every elapsed-time trial alongside the mean and one sample standard deviation ($n-1$ denominator). The markers are offset along the category axis so that nearby observations remain visible. Each marker is placed at its measured time on the quantitative axis. Throughput in the CSV summaries is row count divided by mean time in seconds. Speedups divide the mean times. The three trials had identical physical measurements per configuration.


## Reproduce the original measurements

In the repository, retain the four Java instrumented test classes in `app/src/androidTest/java/com/cs4411/medialist/experiments/`. The supplied source ZIP predates these classes, so this package does not duplicate or claim to verify their current contents. Use your actual working branch.

Reported experimental environment: Windows PowerShell, JDK 17, Android SDK API 36, Pixel 7 x86_64 emulator. Start the emulator in Android Studio and check `adb devices`. From the repository root:

```powershell
$experiments = @(
    @{ Class = 'TransactionExperimentTest'; Prefix = 'TXN'; File = 'transaction_performance.csv' },
    @{ Class = 'JournalingExperimentTest'; Prefix = 'JOURNAL'; File = 'journaling_performance.csv' },
    @{ Class = 'ConcurrencyExperimentTest'; Prefix = 'CONCURRENCY'; File = 'concurrency_performance.csv' },
    @{ Class = 'StorageExperimentTest'; Prefix = 'STORAGE'; File = 'storage_performance.csv' }
)
New-Item -ItemType Directory -Force evidence/experiments/rerun | Out-Null
foreach ($e in $experiments) {
    adb logcat -c
    .\gradlew.bat :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=com.cs4411.medialist.experiments.$($e.Class)"
    if ($LASTEXITCODE -ne 0) { throw "Test failed: $($e.Class)" }
    $header = Get-Content "experiments/results/$($e.File)" -TotalCount 1
    $prefix = '^' + $e.Prefix + ','
    $records = @(adb logcat -d -v raw -s SQLiteExperiment:I | Where-Object { $_ -match $prefix } | ForEach-Object { $_ -replace $prefix, '' })
    @($header) + $records | Set-Content "evidence/experiments/rerun/$($e.File)" -Encoding utf8
    Write-Host "$($e.File): $($records.Count) observations"
}
```

Expected counts: 12, 24, 18 and 27. This example assumes this package is extracted to `experiments/` at the repository root. Reruns are written to a separate directory to protect the original evidence. Timing values will vary. To analyze a new run, copy the four rerun files into a separate copy of this package's `results/` folder. The consistency assertions describe the original successful experiment outcomes; if a rerun differs, investigate rather than discarding it.

To run only the original functional tests (without benchmarks):

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=com.cs4411.medialist.database.DatabaseTest"
```

## Figures and tables for the report

| Report PDF | Finding |
| --- | --- |
| `figures/report/fig01_transactions.pdf` | Insertion and commit latency by transaction strategy |
| `figures/report/fig02_journaling.pdf` | DELETE and WAL timings for individual and batched transactions |
| `figures/report/fig03_concurrency.pdf` | Measured latency for readers and competing writers |
| `figures/report/fig04_storage.pdf` | Allocated bytes per inserted row |
| `figures/report/page_allocation.pdf` | Populated database page count |
| `figures/report/fig05_reclamation.pdf` | File space before deletion, after deletion, and after VACUUM for 100,000 initial rows and 4 KiB pages |
| `figures/report/vacuum_runtime.pdf` | VACUUM timings by initial workload and page size |

These figures summarize measured results from Experiments 1–4. Table 3 covers completion before commit and the values observed by each concurrency probe. Table 4 covers space reclamation across all nine configurations. The standalone figures in `figures/` include a database-file-size chart and separate journal-mode charts for individual and batched transactions. Use the PNGs for slides.

### LaTeX integration

1. Upload `figures/report/` and `report/` at the root of the LaTeX project and preserve these paths.
2. Add `\usepackage{graphicx}` and `\usepackage{booktabs}` to the main preamble.
3. Insert `\input{report/figures}` and `\input{report/tables}`, or include individual files from `report/figures/` and `report/tables/` next to the relevant discussion. Refer to existing labels with `\ref{...}`.
4. From the `experiments/` directory, run `latexmk -pdf preview.tex` to compile the A4 preview. With pdfLaTeX alone, run `pdflatex preview.tex` twice to resolve references.

## Extension: query optimization experiments 5–7

The original sections above describe experiments 1–4 and their unchanged figures, tables and reproduction commands. This extension adds the ten original experimental data files (seven CSVs and three metadata logs) in `results/`, for **702 new measurement rows and 189 query plan rows**. Combined with the original 81 observations, the package contains 783 measurement rows across seven experiments.

Run the query plotting workflow from the extracted `experiments` directory:

```bash
python analysis/analyze_query_experiments.py --figures
latexmk -pdf preview.tex
```

The plotting command validates the raw measurements and plans and regenerates only the seven query figures and their LaTeX environments. Each figure is available as a vector PDF and a 450 dpi PNG under `figures/report/`. Without the flag, the analysis command verifies the data and regenerates the eight CSV summaries and four LaTeX tables. Experiment 7 query variability is computed across three independent build means. Each build mean uses three timed executions. `query_findings.md` documents the methods, findings and limitations. `analysis/query_validation_output.txt` records the original validation.

| New figure | Finding |
| --- | --- |
| `query_search_relative` | Mean latency relative to the no-secondary-index baseline for five search workloads |
| `query_search_top80` | Top-80 latency in the original catalog across all six configurations |
| `query_genre_formulations` | EXISTS, JOIN and IN with original indexes and with the reverse genre index |
| `query_scalability_top80` | Top-80 latency across reconstructed catalog sizes and index sets |
| `query_scalability_other` | Relative latency for title substring, year range, Action and combined filters |
| `query_index_storage` | File size by index set at 100,000 initial movies |
| `query_index_timing` | Separate index-creation and additional-insert timings at 100,000 initial movies |

Use `\input{report/query_figures}` and `\input{report/query_tables}`, or place the individual environments next to the relevant discussion. Keep the original `report/figures` and `report/tables` includes for experiments 1–4 and preserve the directory paths when uploading to Overleaf. The combined `preview.pdf` also includes Experiment 8.

The three Java benchmark classes are already in the working branch: `SearchIndexExperimentTest`, `GenreQueryExperimentTest`, `IndexScalabilityExperimentTest`. Do not replace the baseline catalog asset or duplicate Java files into this companion analysis folder. To reproduce the new measurements from the repository root with the emulator running, run `powershell -ExecutionPolicy Bypass -File experiments/rerun_query_experiments.ps1`. This writes only to a new timestamped evidence directory, retaining the original observations. Expected counts are 180/36, 90/18 and 405/27/135 (timings/costs/plans as applicable).

## Extension: application optimization and validation (Experiment 8)

The consolidated package contains **eight experiments, 943 measurement rows and 205 recorded query plans**. Experiment 8 adds 160 SQL timings and 16 plans. Its benchmark compares the original catalog queries with a configuration that combines two secondary indexes and JOIN-based genre filtering. The ten timed repetitions for a configuration come from a single pair of database copies.

From the `experiments/` directory, run:

```bash
python analysis/analyze_catalog_optimization.py
python analysis/catalog_publication.py
latexmk -pdf preview.tex
```

The first command verifies the Experiment 8 inputs and regenerates its shipped CSV summaries, tables and validation log. The plotting command uses the verified summaries and recorded plans and writes only the Experiment 8 figure files and their LaTeX environments, as vector PDFs and 450 dpi PNGs. It also checks that the recorded ACTION plans match the schematic.

| Report figure under `figures/report/` | Finding |
| --- | --- |
| `catalog_latency_reduction` | Change in mean SQL latency across all eight workloads |
| `catalog_storage_tradeoff` | Main catalog file size and its increase after adding both indexes |
| `catalog_action_query_plan` | Schematic of the recorded single-genre ACTION plans, including both sorts |

Use `\input{report/catalog_figures}` and `\input{report/catalog_tables}` for Experiment 8, or place the individual figure and table environments beside the relevant discussion. `preview.pdf` is the combined A4 preview.

See `catalog_findings.md` for interpretation and the following section for Android reproduction details. `catalog_functional_test_evidence.txt` records the supplied 14/14 instrumentation result. Manual UI regression is unconfirmed.

## Experiment 8 - Detailed methodology and reproduction

This supplement adds files to the existing `experiments/` folder; it does not replace or edit any Experiment 1–7 data, figures, tables, scripts or documents. Keep the original Java code and evidence in the repository. The production patch and experiment are already on the catalog-index-optimization branch; this supplement does not apply that patch again.

### Data and method

The three `results/catalog_optimization_*` files are byte-for-byte copies of the supplied Android exports. The benchmark `com.cs4411.medialist.CatalogOptimizationTest#benchmarkBeforeAfter` copies the original bundled catalog twice, adds two production indexes to the AFTER copy, and uses the original reference SQL vs. the production search query builder. The actual bundled asset remains unchanged. The benchmark checks ordered result equality before and during timing. Seven search workloads materialize five selected movie attributes as Movie objects; TOP_80 returns only ordered IDs. Three warmups per workload/configuration follow an initial equivalence check. Ten timed repetitions alternate the before/after order between trials. One pair of database copies is used for all timings. This is not ten independent builds or a complete UI benchmark.

The test environment was Pixel_7_API_36 (Android 16 emulator), SQLite 3.44.3, 9,825 movies. Plans use EXPLAIN QUERY PLAN. Storage sizes are main catalog file lengths after index creation (not full app storage, accounts or posters).

### Reproduce analysis

From the `experiments/` directory, run:

```
python analysis/analyze_catalog_optimization.py
```

Python 3.9+ standard library only. The script validates timing and plan coverage, expected result counts and plan transitions, computes means and sample standard deviations, ratio of mean times, percentage latency reduction and storage overhead. It writes two CSV summaries, three LaTeX tables and a validation log. The functional-test counts are based on the user's reported instrumentation run, not calculated from timing data.

To compile the combined experiments preview with LaTeX installed:

```
pdflatex preview.tex
pdflatex preview.tex
```

The preview uses template-style typography/margins; numbering 9–11 is illustrative. In the final report, include individual table files in the relevant subsection (requires booktabs); LaTeX assigns actual numbers.

### Reproduce Android benchmark

From the repository root, with the production optimization merged or checked out and an Android emulator running, execute `powershell -ExecutionPolicy Bypass -File .\experiments\rerun_catalog_optimization.ps1`. It writes fresh exports to a unique timestamped directory under evidence/catalog-optimization/reruns, leaving original measurements untouched. The script has not been tested on Windows. To analyze a new run, copy it to a separate working copy of this supplement first.

The functional suite reported 14 passing tests, zero failures/skips: original 10 backend tests; fresh installation, v1→v3 and v2→v3 migration; one search equivalence test encompassing 19 scenarios. The test output is summarized in `catalog_functional_test_evidence.txt`; this is not a raw JUnit report. Preserve the actual local XML/HTML reports separately. Manual UI regression testing has not been confirmed.

### Report and figure integration

Use `catalog_findings.md` as the technical basis for the new subsection and `report/catalog_tables.tex` (or individual inputs) for tables. The Experiment 8 figures are located in figures/report/. Do not replace the previously approved figures or change the original results. The combined project will contain eight studies, 943 measurement rows (not independent trials), and 205 recorded query plans.

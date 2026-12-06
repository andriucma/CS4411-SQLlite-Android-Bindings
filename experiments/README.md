# CS4411 — SQLite system experiments

This package contains four Android SQLite benchmark datasets (81 observations), a reproducible statistical analysis, and report-ready figures. Raw CSVs were transcribed from the PowerShell output supplied by Maxime; row order and logged numeric precision are preserved. Compare with the original `evidence/experiments/*.csv` in the working repository before committing. This is a companion analysis package, not an application source archive.

## Layout

- `results/`: four raw CSV files; do not edit the observations.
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

Environment reported in the project conversation: Windows PowerShell, JDK 17, Android SDK API 36, Pixel 7 x86_64 emulator. Start the emulator in Android Studio and check `adb devices`. From the repository root:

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

The report set uses measured results throughout. Table 3 covers completion before commit and the values observed by each concurrency probe. Table 4 covers space reclamation across all nine configurations. The standalone figures in `figures/` include a database-file-size chart and separate journal-mode charts for individual and batched transactions. Use the PNGs for slides.

### LaTeX integration

1. Upload `figures/report/` and `report/` at the root of the LaTeX project and preserve these paths.
2. Add `\usepackage{graphicx}` and `\usepackage{booktabs}` to the main preamble.
3. Insert `\input{report/figures}` and `\input{report/tables}`, or include individual files from `report/figures/` and `report/tables/` next to the relevant discussion. Refer to existing labels with `\ref{...}`.
4. From the `experiments/` directory, run `latexmk -pdf preview.tex` to compile the A4 preview. With pdfLaTeX alone, run `pdflatex preview.tex` twice to resolve references.

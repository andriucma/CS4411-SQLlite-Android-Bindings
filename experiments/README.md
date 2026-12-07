# SQLite experiments

The original measurements and query plans used in the report are in `results/`. Keep these files unchanged. New runs may produce different timings.

## Setup

Use Android Studio with JDK 17 and Android SDK Platform 36. Start a Pixel 7 API 36 emulator and make sure `adb` is available in PowerShell. Run the following commands from the repository root.

```powershell
adb devices
```

## Experiments 1–4

The instrumented tests log CSV records under the `SQLiteExperiment` tag. Run each test separately and export the records with the original CSV header:

```powershell
$ErrorActionPreference = 'Stop'
$out = Join-Path 'evidence/experiments' ('controlled_rerun_' + (Get-Date -Format yyyyMMdd_HHmmss))
New-Item -ItemType Directory -Path $out -Force | Out-Null

$tests = @(
    @{ Class = 'TransactionExperimentTest'; Prefix = 'TXN'; File = 'transaction_performance.csv'; Count = 12 },
    @{ Class = 'JournalingExperimentTest'; Prefix = 'JOURNAL'; File = 'journaling_performance.csv'; Count = 24 },
    @{ Class = 'ConcurrencyExperimentTest'; Prefix = 'CONCURRENCY'; File = 'concurrency_performance.csv'; Count = 18 },
    @{ Class = 'StorageExperimentTest'; Prefix = 'STORAGE'; File = 'storage_performance.csv'; Count = 27 }
)

foreach ($test in $tests) {
    adb logcat -c
    if ($LASTEXITCODE -ne 0) { throw 'Could not clear logcat' }

    .\gradlew.bat :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=com.cs4411.medialist.experiments.$($test.Class)" "-Dorg.gradle.jvmargs=-Xmx4g -XX:MaxMetaspaceSize=1g -Dfile.encoding=UTF-8" --max-workers=4 --console=plain
    if ($LASTEXITCODE -ne 0) { throw "Test failed: $($test.Class)" }

    $logs = @(adb logcat -d -v raw -s SQLiteExperiment:I)
    if ($LASTEXITCODE -ne 0) { throw 'Could not retrieve logcat' }
    $pattern = '^' + $test.Prefix + ','
    $records = @($logs | Where-Object { $_ -match $pattern })
    if ($records.Count -ne $test.Count) { throw "Unexpected record count: $($test.File)" }

    $header = Get-Content (Join-Path 'experiments/results' $test.File) -TotalCount 1
    @($header) + @($records | ForEach-Object { $_ -replace $pattern, '' }) |
        Set-Content (Join-Path $out $test.File) -Encoding utf8
}
```

## Experiments 5–8

From the repository root:

```powershell
.\experiments\rerun_query_experiments.ps1
.\experiments\rerun_catalog_optimization.ps1
```

The scripts save new exports under `evidence/experiments/query_rerun_*` and `evidence/catalog-optimization/reruns/`, respectively, without overwriting the original results.

## Analysis

To regenerate the statistical summaries, tables and experimental figures from the original exports:

```powershell
Set-Location experiments
python -m pip install -r requirements.txt
python analysis/analyze_results.py --write-tables
python analysis/analyze_query_experiments.py
python analysis/analyze_query_experiments.py --figures
python analysis/analyze_catalog_optimization.py
python analysis/catalog_publication.py
```

The generated files are written to `analysis/tables/`, `figures/` and `report/`. To analyze fresh measurements instead, use a separate copy of the experiment directory and replace its corresponding result files with the new exports.

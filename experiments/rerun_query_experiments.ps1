$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')
$dest = Join-Path 'evidence/experiments' ('query_rerun_' + (Get-Date -Format yyyyMMdd_HHmmss))
New-Item -ItemType Directory -Path $dest | Out-Null
$experiments = @(
    @{ Class = 'SearchIndexExperimentTest'; Files = @(@{ Prefix='SEARCH'; Name='search_index_performance.csv'; Count=180 }, @{ Prefix='SEARCHPLAN'; Name='search_index_query_plans.csv'; Count=36 }, @{ Prefix='SEARCHMETA'; Name='search_index_metadata.txt'; Count=4 }) },
    @{ Class = 'GenreQueryExperimentTest'; Files = @(@{ Prefix='GENRE'; Name='genre_query_performance.csv'; Count=90 }, @{ Prefix='GENREPLAN'; Name='genre_query_plans.csv'; Count=18 }, @{ Prefix='GENREMETA'; Name='genre_query_metadata.txt'; Count=5 }) },
    @{ Class = 'IndexScalabilityExperimentTest'; Files = @(@{ Prefix='SCALEQUERY'; Name='index_scalability_queries.csv'; Count=405 }, @{ Prefix='SCALECOST'; Name='index_scalability_costs.csv'; Count=27 }, @{ Prefix='SCALEPLAN'; Name='index_scalability_plans.csv'; Count=135 }, @{ Prefix='SCALEMETA'; Name='index_scalability_metadata.txt'; Count=7 }) }
)
foreach ($e in $experiments) {
    adb logcat -c
    if ($LASTEXITCODE -ne 0) { throw 'Could not clear device logs' }
    .\gradlew.bat :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=com.cs4411.medialist.experiments.$($e.Class)" "-Dorg.gradle.jvmargs=-Xmx4g -XX:MaxMetaspaceSize=1g -Dfile.encoding=UTF-8" --max-workers=4 --console=plain
    if ($LASTEXITCODE -ne 0) { throw "Test failed: $($e.Class)" }
    $logs = @(adb logcat -d -v raw -s SQLiteExperiment:I)
    if ($LASTEXITCODE -ne 0) { throw 'Could not retrieve device logs' }
    foreach ($f in $e.Files) {
        $pattern = '^' + $f.Prefix + ','
        $records = @($logs | Where-Object { $_ -match $pattern })
        if ($records.Count -ne $f.Count) { throw "Unexpected count in $($f.Name): $($records.Count)" }
        $path = Join-Path $dest $f.Name
        if ($f.Name.EndsWith('.csv')) {
            $header = Get-Content (Join-Path 'experiments/results' $f.Name) -TotalCount 1
            @($header) + @($records | ForEach-Object { $_ -replace $pattern, '' }) | Set-Content $path -Encoding utf8
        } else { $records | Set-Content $path -Encoding utf8 }
    }
}
Write-Host "Results saved in $dest"

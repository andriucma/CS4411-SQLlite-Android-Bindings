# Run from repository root; does not overwrite the original exports.
$ErrorActionPreference = 'Stop'
$out = Join-Path 'evidence/catalog-optimization/reruns' (Get-Date -Format 'yyyyMMdd_HHmmss_fff')
New-Item -ItemType Directory -Path $out | Out-Null
adb logcat -c
if ($LASTEXITCODE -ne 0) { throw 'Could not clear logcat; check emulator connection.' }
.\gradlew.bat :app:connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.cs4411.medialist.CatalogOptimizationTest#benchmarkBeforeAfter' '-Dorg.gradle.jvmargs=-Xmx4g -XX:MaxMetaspaceSize=1g -Dfile.encoding=UTF-8' --max-workers=4 --console=plain
if ($LASTEXITCODE -ne 0) { throw 'Android benchmark failed.' }
$logs = adb logcat -d -v raw -s SQLiteExperiment:I
if ($LASTEXITCODE -ne 0) { throw 'Could not retrieve logcat.' }
$results = $logs | Where-Object { $_ -match '^PROD,' } | ForEach-Object { $_ -replace '^PROD,','' }
$plans = $logs | Where-Object { $_ -match '^PRODPLAN,' } | ForEach-Object { $_ -replace '^PRODPLAN,','' }
$meta = $logs | Where-Object { $_ -match '^PRODMETA,' }
@('configuration,workload,trial,elapsed_ms,result_count') + @($results) | Set-Content (Join-Path $out 'catalog_optimization_performance.csv') -Encoding utf8
@('configuration,workload,query_plan') + @($plans) | Set-Content (Join-Path $out 'catalog_optimization_plans.csv') -Encoding utf8
$meta | Set-Content (Join-Path $out 'catalog_optimization_metadata.txt') -Encoding utf8
if (@($results).Count -ne 160 -or @($plans).Count -ne 16 -or @($meta).Count -ne 6) { throw "Incomplete output; inspect $out" }
Write-Host "Collected 160 timings and 16 plans in $out"

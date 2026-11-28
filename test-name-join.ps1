$ErrorActionPreference = 'Stop'
$name = 'namejoin-test-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff')
& "$PSScriptRoot/run-name-join.ps1" -SparkOutput test-fixtures/namejoin -OutputName $name
if ($LASTEXITCODE -ne 0) { throw 'Join execution failed' }
$root = Join-Path $PSScriptRoot "spark-output/$name"
$accepted = @(Get-ChildItem "$root/joined_evidence" -File | Where-Object { $_.Name.StartsWith("part-") } | Get-Content -Encoding UTF8)
$ambiguous = @(Get-ChildItem "$root/ambiguous_candidates" -File | Where-Object { $_.Name.StartsWith("part-") } | Get-Content -Encoding UTF8)
if ($accepted.Count -ne 1 -or -not $accepted[0].StartsWith("b`t")) { throw 'Unexpected accepted joins' }
if ($ambiguous.Count -ne 2 -or @($ambiguous | Where-Object { -not $_.StartsWith("c`t") }).Count -ne 0) { throw 'Ambiguous candidates not audited' }
$conflicts = @(Get-ChildItem "$root/birth_year_conflicts" -File | Where-Object { $_.Name.StartsWith("part-") } | Get-Content -Encoding UTF8)
if ($conflicts.Count -ne 1 -or -not $conflicts[0].StartsWith("g`t")) { throw 'Birth year conflict not audited' }
Write-Output "Spark name join fixture passed: $root"

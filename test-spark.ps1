param([string]$JavaHome = 'C:\Program Files\Amazon Corretto\jdk17.0.14_7')
$ErrorActionPreference = 'Stop'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss-fff'
$fixture = "target/spark-fixture-$stamp"
$name = "smoke-$stamp"
& "$PSScriptRoot/spark/prepare-smoke.ps1" -OutputDirectory $fixture
& "$PSScriptRoot/run-spark.ps1" -CrawlDirectory $fixture -WikiInput "$fixture/wiki.xml" -OutputName $name -JavaHome $JavaHome
& "$PSScriptRoot/spark/check-smoke.ps1" -OutputDirectory "$PSScriptRoot/spark-output/$name"
foreach ($checkClass in @('WikiRegexChecks', 'WikiInputChecks', 'WikiDumpChecks')) {
    & docker run --rm --user 0 --mount "type=bind,source=$PSScriptRoot,target=/work,readonly" musicbrainz-spark:3.5.8-java17 --class $checkClass /work/target/musicbrainz-crawler-1.0.jar
    if ($LASTEXITCODE -ne 0) { throw "$checkClass failed" }
}
Write-Output "All Spark checks passed. Smoke results: spark-output/$name"

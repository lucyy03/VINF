param([string]$JavaHome = 'C:\Program Files\Amazon Corretto\jdk17.0.14_7')
$ErrorActionPreference = 'Stop'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss-fff'
$fixture = "target/spark-fixture-$stamp"
$name = "smoke-$stamp"
& "$PSScriptRoot/spark/prepare-smoke.ps1" -OutputDirectory $fixture
& "$PSScriptRoot/run-spark.ps1" -CrawlDirectory $fixture -WikiInput "$fixture/wiki.xml" -OutputName $name -JavaHome $JavaHome
& "$PSScriptRoot/spark/check-smoke.ps1" -OutputDirectory "$PSScriptRoot/spark-output/$name"
foreach ($checkClass in @('WikiRegexChecks', 'WikiInputChecks', 'WikiXmlChecks')) {
    $jars = '/work/target/spark-runtime/spark-xml_2.12-0.18.0.jar,/work/target/spark-runtime/xmlschema-core-2.3.0.jar,/work/target/spark-runtime/txw2-3.0.2.jar,/work/target/spark-runtime/scala-collection-compat_2.12-2.7.0.jar'
    & docker run --rm --user 0 --mount "type=bind,source=$PSScriptRoot,target=/work,readonly" musicbrainz-spark:3.5.8-java17 --jars $jars --class $checkClass /work/target/musicbrainz-crawler-1.0.jar
    if ($LASTEXITCODE -ne 0) { throw "$checkClass failed" }
}
Write-Output "All Spark checks passed. Smoke results: spark-output/$name"

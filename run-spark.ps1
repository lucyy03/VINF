param(
    [Parameter(Mandatory=$true)][string]$CrawlDirectory,
    [Parameter(Mandatory=$true)][string]$WikiInput,
    [string]$OutputName = ('run-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff')),
    [int]$Partitions = 4,
    [string]$Master = 'local[2]',
    [string]$DriverMemory = '2g',
    [string]$JavaHome = 'C:\Program Files\Amazon Corretto\jdk17.0.14_7',
    [switch]$SkipBuild,
    [switch]$StageCrawl
)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
if ($OutputName -notmatch '^[a-zA-Z0-9_.-]+$' -or $OutputName -in '.', '..') { throw 'OutputName must be a simple directory name' }
if ($Partitions -lt 1) { throw 'Partitions must be positive' }
if ($Master -notmatch '^local\[(\d+|\*)\]$') { throw 'This Docker helper runs locally; use spark-submit and shared storage for a cluster (see SPARK-README.md)' }
function In-Container([string]$InputPath) {
    if ($InputPath.Contains('__SPARK_STAR__') -or $InputPath.Contains('__SPARK_QUESTION__')) { throw 'Reserved path placeholder' }
    $safePath = $InputPath.Replace('*','__SPARK_STAR__').Replace('?','__SPARK_QUESTION__')
    $full = [IO.Path]::GetFullPath((Join-Path $root $safePath))
    $prefix = $root.TrimEnd('\') + '\'
    if (-not $full.StartsWith($prefix, [StringComparison]::OrdinalIgnoreCase)) { throw "Input must be under the project directory: $InputPath" }
    return 'file:///work/' + $full.Substring($prefix.Length).Replace('\','/').Replace('__SPARK_STAR__','*').Replace('__SPARK_QUESTION__','?')
}
$crawl = In-Container $CrawlDirectory
$wiki = In-Container $WikiInput
$outputRoot = Join-Path $root 'spark-output'
[void][IO.Directory]::CreateDirectory($outputRoot)
if (Test-Path -LiteralPath (Join-Path $outputRoot $OutputName)) { throw 'Output already exists; choose a new OutputName' }
Push-Location $root
$previousJavaHome = $env:JAVA_HOME
try {
    if (-not $SkipBuild) {
        if (-not (Test-Path -LiteralPath (Join-Path $JavaHome 'bin/java.exe'))) { throw "Java 17 not found: $JavaHome" }
        $env:JAVA_HOME = $JavaHome
        & mvn -B -ntp '-Dmaven.repo.local=.maven-repository' -Pspark -DskipTests package
        if ($LASTEXITCODE -ne 0) { throw 'Maven build failed' }
    }
    & docker build -t musicbrainz-spark:3.5.8-java17 -f spark/Dockerfile spark
    if ($LASTEXITCODE -ne 0) { throw 'Spark Java 17 image build failed' }
    $extraDocker = @()
    if ($StageCrawl) {
        $archiveName = 'crawl-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff') + '.tar'
        $archive = Join-Path $root "target/$archiveName"
        & tar -cf $archive -C (Join-Path $root $CrawlDirectory) pages.tsv html
        if ($LASTEXITCODE -ne 0) { throw 'Crawl staging archive failed' }
        $extraDocker = @('--env', "MUSICBRAINZ_CRAWL_ARCHIVE=/work/target/$archiveName")
        $crawl = 'file:///tmp/musicbrainz-crawl'
        Write-Output "Staging source: $CrawlDirectory; archive: target/$archiveName"
    }
    & docker run --rm --user 0 --mount "type=bind,source=$root,target=/work,readonly" --mount "type=bind,source=$outputRoot,target=/results" @extraDocker musicbrainz-spark:3.5.8-java17 --master $Master --driver-memory $DriverMemory --conf spark.ui.enabled=false --class MusicBrainzSpark /work/target/musicbrainz-crawler-1.0.jar $crawl $wiki "file:///results/$OutputName" $Partitions
    if ($LASTEXITCODE -ne 0) { throw 'Spark failed. Inspect the log and extraction_audit. Use a new output directory on retry.' }
    Get-Content -LiteralPath (Join-Path $outputRoot "$OutputName/statistics.tsv")
} finally {
    $env:JAVA_HOME = $previousJavaHome
    Pop-Location
}

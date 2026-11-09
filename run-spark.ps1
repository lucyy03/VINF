param(
    [Parameter(Mandatory=$true)][string]$CrawlDirectory,
    [Parameter(Mandatory=$true)][string]$WikiInput,
    [string]$OutputName = ('run-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff')),
    [string]$JavaHome = 'C:\Program Files\Amazon Corretto\jdk17.0.14_7',
    [switch]$SkipBuild,
    [switch]$StageCrawl,
    [string]$CrawlArchive,
    [string]$FullDumpManifest,
    [string]$ApplicationJar = 'target/musicbrainz-crawler-1.0.jar'
)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
if ($OutputName -notmatch '^[a-zA-Z0-9_.-]+$' -or $OutputName -in '.', '..') { throw 'OutputName must be a simple directory name' }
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
        & mvn -B -ntp '-Dmaven.repo.local=.maven-repository' -Pspark -DskipTests package dependency:copy-dependencies '-DincludeScope=runtime' '-DoutputDirectory=target/spark-runtime'
        if ($LASTEXITCODE -ne 0) { throw 'Maven build failed' }
    }
    $imageAvailable = $false
    if ($SkipBuild) {
        $imageId = & docker image ls --quiet musicbrainz-spark:3.5.8-java17
        if ($LASTEXITCODE -ne 0) { throw 'Docker engine is unavailable' }
        $imageAvailable = -not [string]::IsNullOrWhiteSpace(($imageId -join ''))
    }
    if (-not $imageAvailable) {
        & docker build -t musicbrainz-spark:3.5.8-java17 -f spark/Dockerfile spark
        if ($LASTEXITCODE -ne 0) { throw 'Spark Java 17 image build failed' }
    }
    $extraDocker = @()
    if ($StageCrawl) {
        if ($CrawlArchive) {
            $archive = [IO.Path]::GetFullPath((Join-Path $root $CrawlArchive))
            if (-not $archive.StartsWith($root.TrimEnd('\')+'\',[StringComparison]::OrdinalIgnoreCase) -or -not (Test-Path -LiteralPath $archive)) { throw 'Existing crawl archive must be a file inside the workspace' }
            $metadata = ((& tar -xOf $archive pages.tsv) -join "`n")
            if ($LASTEXITCODE -ne 0) { throw 'Cannot inspect crawl archive metadata' }
            $expected = [IO.File]::ReadAllText((Join-Path $root "$CrawlDirectory/pages.tsv")).Replace("`r`n","`n").TrimEnd("`n")
            if ($metadata -ne $expected) { throw 'Archive pages.tsv differs from selected crawl' }
        } else {
            $archiveName = 'crawl-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff') + '.tar'
            $archive = Join-Path $root "target/$archiveName"
            & tar -cf $archive -C (Join-Path $root $CrawlDirectory) pages.tsv html
            if ($LASTEXITCODE -ne 0) { throw 'Crawl staging archive failed' }
        }
        $relativeArchive = $archive.Substring($root.Length+1).Replace('\','/')
        $extraDocker = @('--env', "MUSICBRAINZ_CRAWL_ARCHIVE=/work/$relativeArchive")
        $crawl = 'file:///tmp/musicbrainz-crawl'
        Write-Output "Staging source: $CrawlDirectory; archive: $relativeArchive"
    }
    $xmlJars = @('spark-xml_2.12-0.18.0.jar','xmlschema-core-2.3.0.jar','txw2-3.0.2.jar','scala-collection-compat_2.12-2.7.0.jar')
    foreach ($jar in $xmlJars) { if (-not (Test-Path -LiteralPath (Join-Path $root "target/spark-runtime/$jar"))) { throw "Missing runtime jar: $jar; rerun without -SkipBuild" } }
    $jars = ($xmlJars | ForEach-Object { "/work/target/spark-runtime/$_" }) -join ','
    # Spark master/parallelism/serializer/timezone/resources are defined in Java.
    $fullArguments = @()
    if ($FullDumpManifest) { $fullArguments = @('default','xml',(In-Container $FullDumpManifest)) }
    $application = In-Container $ApplicationJar
    & docker run --rm --user 0 --mount "type=bind,source=$root,target=/work,readonly" --mount "type=bind,source=$outputRoot,target=/results" @extraDocker musicbrainz-spark:3.5.8-java17 --jars $jars --class MusicBrainzSpark $application $crawl $wiki "file:///results/$OutputName" @fullArguments
    if ($LASTEXITCODE -ne 0) { throw 'Spark failed. Inspect the log and extraction_audit. Use a new output directory on retry.' }
    Get-Content -LiteralPath (Join-Path $outputRoot "$OutputName/statistics.tsv")
} finally {
    $env:JAVA_HOME = $previousJavaHome
    Pop-Location
}

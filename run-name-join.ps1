param([Parameter(Mandatory=$true)][string]$SparkOutput, [Parameter(Mandatory=$true)][string]$OutputName)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
if ($OutputName -notmatch '^[A-Za-z0-9_.-]+$' -or $OutputName -in '.', '..') { throw 'OutputName must be a simple directory name' }
$source = [IO.Path]::GetFullPath((Join-Path $root $SparkOutput))
$prefix = $root.TrimEnd('\')+'\'
if (-not $source.StartsWith($prefix, [StringComparison]::OrdinalIgnoreCase)) { throw 'Source must be inside the workspace' }
if (-not (Test-Path (Join-Path $source 'COMPLETE'))) { throw 'Source Spark export is not complete' }
if (Test-Path (Join-Path $root "spark-output/$OutputName")) { throw 'Choose a new output name' }
Push-Location $root
try {
  & mvn -q '-Dmaven.repo.local=.maven-repository' -Pspark -DskipTests package
  if ($LASTEXITCODE -ne 0) { throw 'Maven build failed' }
  $relative = $source.Substring($prefix.Length).Replace('\','/')
  & docker run --rm --user 0 --mount "type=bind,source=$root,target=/work,readonly" --mount "type=bind,source=$root\spark-output,target=/results" musicbrainz-spark:3.5.8-java17 --driver-memory 7g --class WikiNameJoin file:///work/target/musicbrainz-crawler-1.0.jar "file:///work/$relative" "file:///results/$OutputName"
  if ($LASTEXITCODE -ne 0) { throw 'Spark join failed; inspect output and use a new name for retry' }
  Get-Content (Join-Path $root "spark-output/$OutputName/statistics.tsv")
} finally { Pop-Location }

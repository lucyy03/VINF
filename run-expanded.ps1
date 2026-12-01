param(
  [Parameter(Mandatory=$true)][string]$SparkOutput,
  [Parameter(Mandatory=$true)][string]$RunName
)
$ErrorActionPreference = 'Stop'
if ($RunName -notmatch '^[A-Za-z0-9_-]+$') { throw 'RunName must be a simple name' }
$joinName = "$RunName-namejoin"
$joinPath = "spark-output/$joinName"
$indexPath = "lucene-output/$RunName"
Push-Location $PSScriptRoot
try {
  if ((Test-Path -LiteralPath $joinPath) -or (Test-Path -LiteralPath $indexPath)) { throw 'Join or index output already exists; choose a new RunName' }
  & "$PSScriptRoot/run-name-join.ps1" -SparkOutput $SparkOutput -OutputName $joinName
  if (-not (Test-Path -LiteralPath "$joinPath/COMPLETE")) { throw 'Spark name join failed' }
  & "$PSScriptRoot/run-lucene.ps1" build --spark $SparkOutput --inferred $joinPath --include-wiki --index $indexPath
  if (-not (Test-Path -LiteralPath "$indexPath/COMPLETE")) { throw 'Lucene build failed' }
  Write-Output "Completed join: $joinPath"
  Write-Output "Completed index: $indexPath"
} finally { Pop-Location }

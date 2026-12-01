$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

Write-Host '[1/2] Collecting Java sources...'
$files = @(Get-ChildItem -Path 'src\main\java', 'src\test\java' -Recurse -Filter '*.java' |
        Sort-Object FullName |
        ForEach-Object { $_.FullName })
if ($files.Count -eq 0) {
    Write-Host 'No Java sources found.'
    exit 1
}

Write-Host ('[2/2] Compiling {0} files with javac...' -f $files.Count)
if (Test-Path -LiteralPath 'out') {
    Remove-Item -LiteralPath 'out' -Recurse -Force
}
New-Item -ItemType Directory -Path 'out' | Out-Null

& javac -encoding UTF-8 -d out $files
$code = $LASTEXITCODE
if ($code -ne 0) {
    Write-Host ''
    Write-Host 'BUILD FAILED. Fix the compile errors above.'
    exit $code
}
Write-Host ''
Write-Host 'BUILD OK. Classes are in out\'
exit 0

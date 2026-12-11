$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

Write-Host '[1/3] Collecting Java sources...'
$files = @(Get-ChildItem -Path 'src\main\java', 'src\test\java' -Recurse -Filter '*.java' |
        Sort-Object FullName |
        ForEach-Object { $_.FullName })
if ($files.Count -eq 0) {
    Write-Error 'No Java sources found.'
    exit 1
}

# Resolve and check the build target before removing it; never follow a redirected out directory.
$repositoryRoot = [System.IO.Path]::GetFullPath($PSScriptRoot)
$outputPath = [System.IO.Path]::GetFullPath((Join-Path $repositoryRoot 'out'))
if ([System.IO.Path]::GetDirectoryName($outputPath) -ne $repositoryRoot) {
    throw 'Build output must be a direct child of the repository.'
}
if (Test-Path -LiteralPath $outputPath) {
    $outputItem = Get-Item -LiteralPath $outputPath -Force
    if (($outputItem.Attributes -band [System.IO.FileAttributes]::ReparsePoint) -ne 0) {
        throw 'Refusing to remove an out directory that is a link or junction.'
    }
    Remove-Item -LiteralPath $outputPath -Recurse -Force
}
New-Item -ItemType Directory -Path $outputPath | Out-Null

Write-Host ('[2/3] Compiling {0} files for Java 21...' -f $files.Count)
& javac --release 21 -encoding UTF-8 -d $outputPath $files
$code = $LASTEXITCODE
if ($code -ne 0) {
    Write-Host 'BUILD FAILED. Fix the compile errors above.'
    exit $code
}

Write-Host '[3/3] Copying classpath resources...'
$resourcePath = Join-Path $repositoryRoot 'src\main\resources'
if (Test-Path -LiteralPath $resourcePath) {
    Get-ChildItem -LiteralPath $resourcePath -Force | Copy-Item -Destination $outputPath -Recurse -Force
}
Write-Host 'BUILD OK. Classes and resources are in out\'
exit 0